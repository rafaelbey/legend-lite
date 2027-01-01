"""random-models.py <seed> <count> <file>: random small models of mappings, about two in three of them right, for two
builds' answers to be compared (compare.sh --random). A model is named by its seed and its place, and depends on them
alone. Each is a class hierarchy with associations, one store of tables and views, one to three mappings that include one
another, and up to four queries ("#Q" lines): every kind of set, over each other's joins, blocks, splices and routes,
under filters whose conditions take joins of their own."""
import random, sys

UNION = 'Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(%s) }'
INHERIT = 'Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }'
PRIMS = ['String', 'String', 'Integer', 'Integer', 'Float', 'StrictDate', 'r::E', 'Number']
COLUMN = {'String': 'S', 'Integer': 'N', 'Float': 'F', 'StrictDate': 'D', 'r::E': 'S', 'Number': 'F'}
NT = 4
NV = 5      # the last view is made at random


class Model:
    def __init__(self, r):
        self.r = r
        self.odd = r.random() < 0.35         # a model that may hold a mistake
        self.classes, self.assocs = [], []
        self.sups, self.own = {}, {}
        self.make_classes()
        self.sets = {}                       # mapping -> list of set records
        self.filters = []
        self.count = 0
        self.ids = set()
        self.inherits = r.choice([0.2, 0.45, 0.8])   # how much of the mapping goes through inheritance sets

    def p(self, x):
        return self.r.random() < x

    def make_classes(self):
        r = self.r
        n = r.randint(3, 6)
        for i in range(n):
            c = 'r::C%d' % i
            self.sups[c] = []
            if i and self.p(0.5):
                self.sups[c] = [r.choice(self.classes)]
                if i > 1 and self.p(0.12):
                    o = r.choice(self.classes)
                    if o not in self.sups[c]:
                        self.sups[c].append(o)
            taken = set(self.visible(c)) if self.sups[c] else set()
            self.own[c] = {}
            for name in r.sample('abcde', r.randint(1, 3)):
                if name in taken and not self.p(0.08):
                    continue
                self.own[c][name] = (r.choice(PRIMS), r.choice(['[1]', '[0..1]', '[0..1]', '[*]' if self.p(0.1) else '[1]']))
            self.classes.append(c)
        for c in self.classes:
            for name in 'xyz':
                if self.p(0.22) and name not in self.visible(c):
                    self.own[c][name] = (r.choice(self.classes), r.choice(['[0..1]', '[0..1]', '[*]', '[1]']))
        pool = list('lmnopqrs')
        for i in range(r.randint(0, 3)):
            a, b = r.choice(self.classes), r.choice(self.classes)
            e1, e2 = pool.pop(), pool.pop()
            above = {k for u in self.sups[b] for k in self.visible(u)}
            if self.p(0.25 if above else 0.05):
                e1 = r.choice(sorted(above)) if above else r.choice('abcde')
                if e1 in self.own[b] or any(x[1] == e1 and x[4] == b for x in self.assocs):
                    continue
            # e1 is a property of b, of class a; e2 a property of a, of class b
            self.assocs.append(('r::A%d' % i, e1, a, e2, b, r.choice(['[0..1]', '[*]', '[1]']), r.choice(['[*]', '[0..1]'])))

    def visible(self, c, seen=None):
        """name -> (type, multiplicity), an own one first, then an association's end, then each super's."""
        seen = seen if seen is not None else set()
        if c in seen:
            return {}
        seen.add(c)
        out = dict(self.own.get(c, {}))
        for _, e1, a, e2, b, m1, m2 in self.assocs:
            if c == b:
                out.setdefault(e1, (a, m1))
            if c == a:
                out.setdefault(e2, (b, m2))
        for s in self.sups[c]:
            for k, v in self.visible(s, seen).items():
                out.setdefault(k, v)
        return out

    def subs(self, c):
        out = []
        for d in self.classes:
            up, todo = set(), [d]
            while todo:
                for s in self.sups[todo.pop()]:
                    if s not in up:
                        up.add(s)
                        todo.append(s)
            if c in up:
                out.append(d)
        return out

    # ---- the text of the classes and the store
    def pure(self):
        t = ['###Pure', 'Enum r::E { X, Y }']
        for c in self.classes:
            t.append('Class %s%s { %s }' % (c, ' extends ' + ', '.join(self.sups[c]) if self.sups[c] else '',
                                            ' '.join('%s: %s%s;' % (k, ty, m) for k, (ty, m) in self.own[c].items())))
        for name, e1, a, e2, b, m1, m2 in self.assocs:
            t.append('Association %s { %s: %s%s; %s: %s%s; }' % (name, e1, a, m1, e2, b, m2))
        for i in range(NT):
            t.append('function r::rel%d(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{r::DB.T%d}# }' % (i, i))
        return '\n'.join(t) + '\n'

    def store(self):
        t = ['###Relational', 'Database r::DB', '(']
        for i in range(NT):
            t.append('  Table T%d (ID INTEGER PRIMARY KEY, S VARCHAR(20)%s, N INTEGER, F DOUBLE, D DATE, K INTEGER, L INTEGER)'
                     % (i, ' PRIMARY KEY' if i == 3 else ''))
        t += ['  View V0 ( ID: T0.ID PRIMARY KEY, S: T0.S, N: T0.N, F: T0.F, D: T0.D, K: T0.K, L: T0.L )',
              '  View V1 ( ID: T1.ID PRIMARY KEY, S: @J_1_2 | T2.S, N: T1.N, F: T1.F, D: T1.D, K: T1.K, L: T1.L )',
              '  View V2 ( ~groupBy (T2.K) ID: T2.K PRIMARY KEY, S: max(T2.S), N: sum(T2.N), F: max(T2.F), D: max(T2.D), K: T2.K, L: max(T2.L) )',
              '  View V3 ( ~filter F3 ~distinct ID: T3.ID, S: T3.S, N: T3.N, F: T3.F, D: T3.D, K: T3.K, L: T3.L )',
              self.view('V4')]
        rel = ['T%d' % i for i in range(NT)] + ['V%d' % i for i in range(NV)]
        for i, a in enumerate(rel):
            for j, b in enumerate(rel):
                if i >= NT and j >= NT:
                    continue
                n = '%s_%s' % (a[1:] if a[0] == 'T' else a, b[1:] if b[0] == 'T' else b)
                right = '{target}' if a == b else b
                t.append('  Join J_%s(%s.K = %s.ID)' % (n, a, right))
                if i < NT and j < NT:
                    t.append('  Join L_%s(%s.L = %s.ID)' % (n, a, right))
                    if a != b:
                        t.append('  Join B_%s(%s.ID = %s.K)' % (n, a, right))
        for i, a in enumerate(rel):
            t.append('  Filter F%s(%s.N > 1)' % (a[1:] if a[0] == 'T' else a, a))
        t += self.filters + [')', 'Database r::DB2 ( include r::DB )']
        return '\n'.join(t) + '\n'

    def condition(self, main, end):
        """a filter of the rows of end, over the rows of main: its name, and the joins its condition takes from main and
        the relation they reach, or None"""
        r = self.r
        name = 'X%d' % len(self.filters)
        text = r.choice(['{0}.N > 1', '{0}.N > 1 and {0}.S is not null', 'coalesce({0}.N, 0) > 1 or {0}.K = 1',
                         "not({0}.S = 'x')"]).format(end)
        own = None
        if self.p(0.7):
            there = r.choice(['T%d' % r.randrange(NT)] * 3 + ['V%d' % r.randrange(NV - 1)])
            own = (self.chain(main, there).split(') ')[-1], there)
            named = there if self.p(0.5) else 'T%d' % r.randrange(NT)     # a table the joins do not end at, one in two
            read = r.choice(['isNotNull({0} | {1}.{2})', 'coalesce({0} | {1}.{2}, 0) > 0', '{0} | {1}.{2} > 1',
                             'equal({0} | plus({1}.{2}, 1), 2)']).format(own[0], named, r.choice(['N', 'K', 'ID']))
            text = read if self.p(0.5) else '%s and %s' % (text, read)
        self.filters.append('  Filter %s(%s)' % (name, text))
        return name, own

    def view(self, name):
        r = self.r
        b = 'T%d' % r.randrange(NT)
        t, own = [], None
        x = r.random()
        if x < 0.7:
            end = b if x < 0.3 else 'T%d' % r.randrange(NT)
            f, own = self.condition(b, end)
            t.append('~filter %s%s' % ('' if x < 0.3 else '[r::DB] %s | [r::DB] ' % self.chain(b, end), f))
        if self.p(0.15):
            t.append('~distinct')
        text = '%s | %s.S' % own if own and self.p(0.75) else r.choice(['%s.S', "concat(%s.S, 'x')"]) % b
        return '  View %s ( %s ID: %s.ID PRIMARY KEY, S: %s, %s )' % (
            name, ' '.join(t), b, text, ', '.join('%s: %s.%s' % (c, b, c) for c in 'NFDKL'))

    # ---- sets
    def short(self, rel):
        return rel[1:] if rel[0] == 'T' else rel

    def chain(self, a, b):
        """a chain of joins from relation a to relation b, or None"""
        r = self.r
        if a[0] == 'V' and b[0] == 'V':
            k = 'T%d' % r.randrange(NT)
            return '@J_%s_%s > @J_%s_%s' % (self.short(a), self.short(k), self.short(k), self.short(b))
        if self.p(0.18):
            k = 'T%d' % r.randrange(NT)
            return '@J_%s_%s > %s' % (self.short(a), self.short(k), self.chain(k, b) if self.p(0.2) else '@J_%s_%s' % (self.short(k), self.short(b)))
        kind = r.choice('JJLB') if a[0] == 'T' and b[0] == 'T' and a != b else 'J'
        how = ''
        if self.p(0.06):
            how = '(INNER) ' if self.p(0.5) else '(LEFT_OUTER) '
        return '%s@%s_%s_%s' % (how, kind, self.short(a), self.short(b)) if not how else '@%s_%s_%s' % (kind, self.short(a), self.short(b))

    def value(self, main, ty, grouped):
        r = self.r
        col = COLUMN.get(ty, 'S')
        if self.odd and self.p(0.05):
            col = r.choice(['NOPE', 'S', 'N', 'D'])
        lead = 'EnumerationMapping em: ' if ty == 'r::E' and not (self.odd and self.p(0.05)) else ''
        x = r.random()
        if grouped and x < 0.6:
            f = 'sum' if col in 'NF' else 'max'
            return lead + '%s([r::DB] %s.%s)' % (f, main, col)
        if x < 0.72:
            return lead + '[r::DB] %s.%s' % (main, col)
        if x < 0.86:
            b = r.choice(['T%d' % r.randrange(NT), 'T%d' % r.randrange(NT), 'V%d' % r.randrange(NV)])
            return lead + '[r::DB] %s | %s.%s' % (self.chain(main, b), b, col)
        if x < 0.97 or not self.odd:
            if col == 'S' and not lead:
                if self.p(0.4):
                    b = 'T%d' % r.randrange(NT)
                    return "concat([r::DB] %s.S, [r::DB] %s | %s.S)" % (main, self.chain(main, b), b)
                return "concat([r::DB] %s.S, 'x')" % main
            if col == 'N':
                return r.choice(['plus([r::DB] %s.N, 1)', 'case(greaterThan([r::DB] %s.N, 1), 1, 0)']) % main
            return lead + '[r::DB] %s.%s' % (main, col)
        return lead + '[r::DB] T%d.%s' % (r.randrange(NT), col)

    def lines(self, c, main, depth, sets, grouped=False, some=0.7):
        r = self.r
        out = []
        for name, (ty, m) in self.visible(c).items():
            if not self.p(some):
                continue
            times = 2 if self.odd and self.p(0.06) else 1
            for _ in range(times):
                if ty not in self.classes:
                    out.append('%s: %s' % (name, self.value(main, ty, grouped)))
                    continue
                family = [ty] + self.subs(ty)
                to = [s for s in sets if s['cls'] in family and s['rel']]
                x = r.random()
                if x < 0.5 and to:
                    if self.routed.setdefault(name, c) != c and not (self.odd and self.p(0.1)):
                        out.append('%s: [r::DB] %s' % (name, self.chain(main, to[0]['rel'])))
                        continue
                    for s in r.sample(to, min(len(to), 1 if self.p(0.55) else r.randint(2, 3))):
                        out.append('%s[%s]: [r::DB] %s' % (name, s['id'], self.chain(main, s['rel'])))
                elif x < 0.66:
                    b = to[0]['rel'] if to else 'T%d' % r.randrange(NT)
                    out.append('%s: [r::DB] %s' % (name, self.chain(main, b)))
                elif x < 0.82 and depth < 2:
                    inner = self.lines(ty, main, depth + 1, sets, grouped, 0.6)
                    if inner:
                        text = '%s( %s )' % (name, ', '.join(inner))
                        if to and self.p(0.25):
                            s = r.choice(to)
                            text += ' Otherwise ( [%s]: [r::DB] %s )' % (s['id'], self.chain(main, s['rel']))
                        out.append(text)
                elif x < 0.9:
                    same = [s for s in sets if s['cls'] in family and s['rel'] == main and s['kind'] == 'rel'
                            and (s['no'] < self.now or self.odd and self.p(0.1))]
                    if same:
                        out.append('%s () Inline[%s]' % (name, r.choice(same)['id']))
                elif self.odd and x < 0.93:
                    out.append('%s[nope]: [r::DB] %s' % (name, self.chain(main, 'T%d' % r.randrange(NT))))
        if depth == 0 and self.p(0.05):
            out.append('+loc%d: String[0..1]: [r::DB] %s.S' % (self.count, main))
        if self.odd and self.p(0.04):
            out.append('nope: [r::DB] %s.S' % main)
        r.shuffle(out)
        return out

    def relational(self, s, sets):
        r = self.r
        main = s['rel']
        self.routed, self.now = {}, s['no']
        t = []
        if self.p(0.13):
            t.append('~filter [r::DB] F%s' % self.short(main))
        elif self.p(0.07):
            b = 'T%d' % r.randrange(NT)
            t.append('~filter [r::DB] %s | [r::DB] F%s' % (self.chain(main, b), self.short(b)))
        taken = []                      # joins the set's filter or its group takes, for a line to take too
        if not t and self.p(0.12):
            end = main if self.p(0.35) else 'T%d' % r.randrange(NT)
            f, own = self.condition(main, end)
            t.append('~filter [r::DB] %s%s' % ('' if end == main else '%s | [r::DB] ' % self.chain(main, end), f))
            taken += [own] if own else []
        if self.p(0.05):
            t.append('~distinct')
        grouped = self.p(0.05)
        if grouped:
            there = 'T%d' % r.randrange(NT) if self.p(0.3) else None
            key = '%s.S' % main
            if there:
                taken.append((self.chain(main, there).split(') ')[-1], there))
                key = '%s | %s.S' % (taken[-1][0], there if self.p(0.6) else main)
            t.append('~groupBy ( [r::DB] %s )' % key)
        if self.p(0.1):
            t.append('~primaryKey ( [r::DB] %s.ID )' % main)
        if self.p(0.85) or not grouped and main[0] == 'V':
            t.append('~mainTable [r::DB] %s' % main)
        body = self.lines(s['cls'], main, 0, sets, grouped, 0.25 if s.get('extends') else 0.75)
        for i, (joins, there) in enumerate(taken):
            if self.p(0.75):
                body.append('+own%d_%d: String[0..1]: [r::DB] %s | %s.S' % (s['no'], i, joins, there))
        return 'Relational { %s %s }' % (' '.join(t), ', '.join(body))

    def mapping(self, name, before, include):
        """the text of a mapping whose sets may name those of {@code before}"""
        r = self.r
        own = []
        mapped = [c for c in self.classes if self.p(0.8)] or self.classes[:1]
        thin = bool(include) and self.p(0.5)     # a mapping of few sets, mostly operations, over an included one's
        if thin:
            mapped = r.sample(self.classes, min(len(self.classes), r.randint(1, 2)))
        for c in mapped:
            subs = self.subs(c)
            if subs and self.p(0.75 if thin else self.inherits):
                own.append(dict(cls=c, id='i%d' % self.count, rel=None, kind='inh', root=True, no=self.count))
                self.count += 1
                if self.p(0.6):
                    continue
            k = r.choice([1, 1, 1, 2, 2, 3])
            made = []
            for _ in range(k):
                kind = 'rel'
                x = r.random()
                if x < 0.08:
                    kind = 'pure'
                elif x < 0.13:
                    kind = 'fn'
                elif x < 0.17:
                    kind = 'agg'
                rel = r.choice(['T%d' % r.randrange(NT)] * 5 + ['V%d' % r.randrange(NV)])
                if kind != 'rel' and rel[0] == 'V':
                    rel = 'T1'
                made.append(dict(cls=c, id='s%d' % self.count, rel=None if kind in ('pure', 'fn') else rel, main=rel, kind=kind, root=False, no=self.count))
                self.count += 1
            if len(made) == 1 and self.p(0.4) and c not in self.ids:
                self.ids.add(c)
                made[0]['default'] = True
                made[0]['id'] = c.replace('::', '_')
            hier = any(o['cls'] == c for o in own)
            members = [s for s in made if s['kind'] == 'rel']
            if len(members) > 1 and self.p(0.5) and not hier:
                own += made
                own.append(dict(cls=c, id='u%d' % self.count, rel=None, kind='union', root=True, no=self.count, members=[s['id'] for s in members]))
                self.count += 1
                continue
            if not hier:
                r.choice(made)['root'] = True
            own += made
        sets = before + own
        for s in own:
            if s['kind'] == 'rel' and self.p(0.12):
                ups = [o for o in sets if o is not s and o['kind'] == 'rel' and (o['cls'] == s['cls'] or s['cls'] in self.subs(o['cls'])) and not o.get('extends')]
                if ups:
                    up = r.choice(ups)
                    s['extends'] = up['id']
                    if self.p(0.8):
                        s['rel'] = s['main'] = up['rel']
        t = ['Mapping %s' % name, '(']
        for i in include:
            t.append('  include mapping %s%s' % (i, '[r::DB -> r::DB2]' if self.p(0.08) else ''))
        for s in own:
            head = '  %s%s%s%s: ' % ('*' if s['root'] else '', s['cls'], '' if s.get('default') else '[%s]' % s['id'],
                                     ' extends [%s]' % s['extends'] if s.get('extends') else '')
            if s['kind'] == 'rel':
                t.append(head + self.relational(s, sets))
            elif s['kind'] == 'inh':
                t.append(head + INHERIT)
            elif s['kind'] == 'union':
                t.append(head + UNION % ', '.join(s['members']))
            elif s['kind'] == 'fn':
                cols = []
                for p, (ty, m) in self.visible(s['cls']).items():
                    if ty in COLUMN and self.p(0.8):
                        cols.append('%s: %s%s' % (p, 'EnumerationMapping em: ' if ty == 'r::E' else '', COLUMN[ty]))
                t.append(head + 'Relation { ~func r::rel%s():Relation<Any>[1] %s }' % (s['main'][1:], ', '.join(cols)))
            elif s['kind'] == 'agg':
                main = s['rel']
                self.routed, self.now = {}, s['no']
                key = [p for p, (ty, m) in self.visible(s['cls']).items() if ty == 'String'] or ['a']
                t.append(head + '''AggregationAware
  { Views: [ ( ~modelOperation: { ~canAggregate true, ~groupByFunctions ( $this.%s ), ~aggregateValues ( ( ~mapFn: $this.%s, ~aggregateFn: $mapped->count() ) ) },
      ~aggregateMapping: Relational { ~mainTable [r::DB] %s %s } ) ],
    ~mainMapping: Relational { ~mainTable [r::DB] %s %s } }''' % (key[0], key[0], main, ', '.join(self.lines(s['cls'], main, 1, sets)),
                                                                main, ', '.join(self.lines(s['cls'], main, 0, sets))))
            else:
                src = r.choice(self.classes)
                there = self.visible(src)
                lines = []
                for p, (ty, m) in self.visible(s['cls']).items():
                    if not self.p(0.8):
                        continue
                    if ty in self.classes:
                        to = [o for o in sets if o['cls'] in [ty] + self.subs(ty) and o['kind'] == 'pure']
                        nav = [q for q, (ty2, m2) in there.items() if ty2 in self.classes]
                        if nav:
                            lines.append('%s%s: $src.%s' % (p, '[%s]' % r.choice(to)['id'] if to and self.p(0.7) else '', r.choice(nav)))
                    else:
                        same = [q for q, (ty2, m2) in there.items() if ty2 == ty]
                        if same:
                            lines.append('%s: $src.%s' % (p, r.choice(same)))
                        elif ty == 'String':
                            lines.append("%s: 'x'" % p)
                t.append(head + 'Pure { ~src %s %s }' % (src, ', '.join(lines)))
        for an, e1, a, e2, b, m1, m2 in self.assocs:
            if not self.p(0.6):
                continue
            sa = [s for s in sets if s['cls'] in [a] + self.subs(a) and s['rel']]
            sb = [s for s in sets if s['cls'] in [b] + self.subs(b) and s['rel']]
            if not sa or not sb:
                continue
            if self.p(0.12):
                x, y = r.choice(sa), r.choice(sb)
                pa = [p for p, (ty, m) in self.visible(a).items() if ty == 'Integer'] or ['a']
                pb = [p for p, (ty, m) in self.visible(b).items() if ty == 'Integer'] or ['a']
                t.append('  %s: XStore { %s[%s, %s]: $this.%s == $that.%s, %s[%s, %s]: $this.%s == $that.%s }' % (
                    an, e1, y['id'], x['id'], pb[0], pa[0], e2, x['id'], y['id'], pa[0], pb[0]))
                continue
            ls = []
            for _ in range(1 if self.p(0.65) else 2):
                x, y = r.choice(sa), r.choice(sb)
                if self.p(0.75):
                    ls.append('%s[%s, %s]: [r::DB] %s' % (e1, y['id'], x['id'], self.chain(y['rel'], x['rel'])))
                    ls.append('%s[%s, %s]: [r::DB] %s' % (e2, x['id'], y['id'], self.chain(x['rel'], y['rel'])))
                else:
                    ls.append('%s: [r::DB] %s' % (e1, self.chain(y['rel'], x['rel'])))
                    ls.append('%s: [r::DB] %s' % (e2, self.chain(x['rel'], y['rel'])))
            if self.p(0.1):
                ls = ls[:1]
            t.append('  %s: Relational { AssociationMapping ( %s ) }' % (an, ', '.join(ls)))
        if not include:
            t.append("  r::E: EnumerationMapping em { X: ['x'], Y: ['y'] }")
        t.append(')')
        self.sets[name] = own
        return '\n'.join(t) + '\n', sets

    def text(self):
        r = self.r
        parts, known, names = [], [], []
        for name in (['r::M0', 'r::M1', 'r::M'] if self.p(0.15) else ['r::M0', 'r::M'] if self.p(0.65) else ['r::M']):
            text, known = self.mapping(name, known, names[-1:])
            names.append(name)
            parts.append(text)
        q = []
        roots = [s['cls'] for s in known if s['root']]
        for c in self.r.sample(roots, min(3, len(roots))):
            vis = self.visible(c)
            cols = ['p%d: x|$x.%s' % (i, n) for i, (n, (ty, m)) in enumerate(vis.items()) if ty not in self.classes][:3]
            k = 0
            for n, (ty, m) in vis.items():
                if ty in self.classes and k < 2:
                    inner = [i for i, (t2, _) in self.visible(ty).items() if t2 not in self.classes]
                    if inner:
                        cols.append('q%d: x|$x.%s.%s' % (k, n, inner[0]))
                        k += 1
            for col in cols:
                q.append('#Q |%s.all()->project(~[%s])->from(r::M, r::RT)' % (c, col))
        conn = ('###Connection\nRelationalDatabaseConnection r::CN { store: r::DB; type: DuckDB; specification: DuckDB { path: \':memory:\'; }; auth: Test; }\n'
                '###Runtime\nRuntime r::RT { mappings: [ r::M ]; connections: [ r::DB: [ c: r::CN ], r::DB2: [ d: r::CN ] ]; }\n')
        return '\n'.join(r.sample(q, min(4, len(q)))) + '\n' + self.pure() + self.store() + '###Mapping\n' + ''.join(parts) + conn


if __name__ == '__main__':
    seed, count, out = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
    with open(out, 'w') as f:
        for i in range(count):
            f.write('=== m%d_%d\n%s' % (seed, i, Model(random.Random(seed * 1000003 + i)).text()))
