"""random-gaps.py <seed> <count> <file>: random-models.py's small models with lines lite does not support (a column read
through `chr`, which legend-engine's mappings have; a link by a join whose condition calls it; in a quarter of the models
a filter or a view's column too), each with queries that read a property or two: a column, a link looked through, counted,
filtered on. `compare.sh --gaps` asks two builds of them."""
import importlib.util, os, random, re, sys

spec = importlib.util.spec_from_file_location(
    'models', os.path.join(os.path.dirname(os.path.abspath(__file__)), 'random-models.py'))
models = importlib.util.module_from_spec(spec)
spec.loader.exec_module(models)

PLAIN = ['|{c}.all()->project(~[v: x|$x.{n}])']
WITH_OTHER = ['|{c}.all()->filter(x|$x.{n}->isEmpty())->project(~[v: x|$x.{m}])',
              "|{c}.all()->groupBy([x|$x.{n}], [agg(x|$x.{m}, y|$y->count())], ['a', 'b'])"]
LINK = ['|{c}.all()->project(~[v: x|$x.{n}.{i}])',
        '|{c}.all()->project(~[v: x|$x.{n}->isEmpty()])',
        '|{c}.all()->project(~[v: x|$x.{n}->size()])',
        '|{c}.all()->project(~[v: x|$x.{n}->filter(f|$f.{i}->isNotEmpty()).{i}])',
        '|{c}.all().{n}->project(~[v: f|$f.{i}])']
LINK_WITH_OTHER = ['|{c}.all()->filter(x|$x.{n}->isEmpty())->project(~[v: x|$x.{m}])',
                   '|{c}.all()->filter(x|$x.{n}->exists(f|$f.{i}->isNotEmpty()))->project(~[v: x|$x.{m}])',
                   '|{c}.all()->filter(x|$x.{n}.{i}->isEmpty())->project(~[v: x|$x.{m}])',
                   '|{c}.all()->graphFetch(#{ {c} { {m}, {n} { {i} } } }#)->serialize(#{ {c} { {m}, {n} { {i} } } }#)']


class Gapped(models.Model):

    def text(self):
        """the model and its queries, or None where it took no unsupported line"""
        whole = super().text()
        store, mapping = whole[whole.index('###Pure'):].split('###Mapping\n')
        g = self.r
        rate, rows_too = g.choice([0.03, 0.08, 0.2]), g.random() < 0.25
        kept, joins, filters, taken = [], set(), set(), []

        def keep(m):
            kept.append(m.group(0))
            return '\x04%d\x05' % (len(kept) - 1)

        def some(changed):
            def one(m):
                if g.random() >= rate:
                    return m.group(0)
                taken.append(m)
                return changed(m)
            return one

        if not rows_too:        # what makes a set's rows stays as it is
            mapping = '\n'.join(re.sub('.+', keep, line) if '~distinct' in line else line for line in mapping.split('\n'))
            mapping = re.sub(r'~filter (\[r::DB\] )?(@\S+( > @\S+)* \| \[r::DB\] )?\w+|~groupBy \( .*? \)', keep, mapping)
        mapping = re.sub(r'(\[r::DB\] |\| )([TV]\d)\.[SN]\b', some(lambda m:
            ('chr(%s%s.N)' if m.group(1)[0] == '[' else '%schr(%s.N)') % (m.group(1), m.group(2))), mapping)
        mapping = re.sub(r'@([JLB]_\w+_\w+)', some(lambda m: joins.add(m.group(1)) or '@O' + m.group(1)), mapping)
        mapping = re.sub(r'~filter \[r::DB\] F(\w+)', some(lambda m: filters.add(m.group(1))
            or '~filter [r::DB] G' + m.group(1)), mapping)
        while '\x04' in mapping:
            mapping = re.sub('\x04(\\d+)\x05', lambda m: kept[int(m.group(1))], mapping)
        if rows_too:
            store = re.sub(r'(  View V\d \( (?:~filter [^:]*?)?ID: \S+ PRIMARY KEY, S: (?:@\w+ \| )?)(T\d)\.S\b',
                           some(lambda m: '%schr(%s.N)' % m.groups()), store)
        if not taken:
            return None
        made = []
        for name in sorted(joins):
            condition = re.search(r'  Join %s\((.*)\)\n' % name, store).group(1)
            made.append("  Join O%s(%s and chr(%s.N) = 'x')\n" % (name, condition, condition.split('.')[0]))
        for name in sorted(filters):
            made.append("  Filter G%s(chr(%s.N) = 'x')\n" % (name, name if name[0] == 'V' else 'T' + name))
        store = store.replace(')\nDatabase r::DB2', ''.join(made) + ')\nDatabase r::DB2')
        return ''.join('#Q %s->from(r::M, r::RT)\n' % q for q in self.queries()) + store + '###Mapping\n' + mapping

    def queries(self):
        g, asked = self.r, []
        roots = sorted({s['cls'] for own in self.sets.values() for s in own if s['root']})
        for c in g.sample(roots, min(3, len(roots))):
            plain = [n for n, (ty, _) in self.visible(c).items() if ty not in self.classes]
            forms = []
            for n, (ty, _) in self.visible(c).items():
                link = ty in self.classes
                inner = [i for i, (t, _) in self.visible(ty).items() if t not in self.classes] if link else ['']
                if inner:
                    names = {'{c}': c, '{n}': n, '{i}': g.choice(inner), '{m}': g.choice(plain) if plain else None}
                    for form in (LINK if link else PLAIN) + (LINK_WITH_OTHER if link else WITH_OTHER) * bool(plain):
                        for name, value in names.items():
                            form = form.replace(name, value or '')
                        forms.append(form)
            asked += g.sample(forms, min(6, len(forms)))
        return asked


if __name__ == '__main__':
    seed, count, out = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
    with open(out, 'w') as f:
        for i in range(count):
            text = Gapped(random.Random(seed * 1000003 + i)).text()
            if text:
                f.write('=== g%d_%d\n%s' % (seed, i, text))
