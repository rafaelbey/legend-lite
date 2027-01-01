# compare.py <build> [db]: every cell of the grid on a build of lite's, against Pure's own answer (pure.out) and, for
# the fetched and checked cells, legend-engine's (engine.json). Prints the table and writes verdict.<build>.<db>.json.
# compare.py <build> <db> mixed: the mixed sheet's cells (lite.mixed.<build>.<db>.x), the same people with their orders
# in tables, against the same answers; of a checked fetch its value and defects, its source being another model's.
#   ok      lite's answer is the oracle's
#   WRONG   lite answers, and not what the oracle answers
#   named   lite refuses by name (a NotImplementedException, an unsupported mapping, a dialect's capability)
#   ERROR   lite fails some other way
#   ?       lite answers and no oracle answered
import io, json, os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__)) + '/'
BUILD = sys.argv[1]
DBN = sys.argv[2] if len(sys.argv) > 2 else 'duck'
MIXED = 'mixed' in sys.argv[3:]
CELLS = json.load(open(HERE + 'cells.json'))
NAMED = ('NotImplementedException', 'UnsupportedMappingException', 'DialectCapability', 'UnsupportedFeature')


def answers(path, key=r'(\S+)'):
    out = {}
    if not os.path.exists(path):
        return out
    for l in io.open(path, encoding='utf-8', errors='replace'):
        m = re.match(key + r' = (.*)$', l.rstrip('\n'))
        if m:
            out[m.group(1)] = m.group(2)
    return out


def split(v):
    """The items of a printed list, [a, b] or [[..], [..]]."""
    v = v.strip()
    assert v.startswith('[') and v.endswith(']'), v[:80]
    inner = v[1:-1]
    if not inner:
        return []
    if inner.startswith('['):
        return [x for x in inner[1:-1].split('], [')]
    return inner.split(', ')


def norm(x):
    """A value of JSON with every list in one order."""
    if isinstance(x, dict):
        return {k: norm(v) for k, v in sorted(x.items())}
    if isinstance(x, list):
        return sorted((norm(v) for v in x), key=lambda v: json.dumps(v, sort_keys=True))
    return x


def objects(items):
    return sorted((json.dumps(norm(json.loads(i)), sort_keys=True) for i in items))


def checked(o):
    """What of a checked fetch's object is compared."""
    if MIXED:
        return dict(defects=o.get('defects'), value=o.get('value'))
    return dict(defects=o.get('defects'), value=o.get('value'),
                source=(o.get('source') or {}).get('value'), sourceDefects=(o.get('source') or {}).get('defects'))


def lite_form(v, how, way):
    if how in ('objects', 'engine'):
        rows = split(v)
        objs = []
        for r in rows:
            o = json.loads(r)
            if way == 'checked':
                o = checked(o)
            objs.append(json.dumps(norm(o), sort_keys=True))
        return sorted(objs)
    return sorted(split(v)) if v.strip() != '[]' else []


def pure_form(v, how):
    if how == 'objects':
        return sorted(json.dumps(norm(o), sort_keys=True) for o in json.loads(v))
    return sorted(split(v)) if v.strip() != '[]' else []


pure = answers(HERE + 'pure.out', r'q_(\w+)')
lite = answers(HERE + ('lite.mixed.%s.%s.x' if MIXED else 'lite.%s.%s.x') % (BUILD, DBN))


ENGINE = json.load(open(HERE + 'engine.json'))


def engine(row, way):
    """legend-engine's answer to a fetched cell, in the form lite's is compared in; None where it gave none."""
    got = ENGINE.get((row + way).lower())
    if got is None:
        return None
    objs = []
    for o in got:
        if way == 'checked':
            o = checked(o)
        objs.append(json.dumps(norm(o), sort_keys=True))
    return sorted(objs)


def named(lv):
    kind = lv[3:].split(':')[0].strip()
    return kind in NAMED or (kind == 'MappingResolutionException' and 'roadmap feature' in lv)


verdict = {}
detail = []
differ = []
for c in CELLS['cells']:
    row, way, how = c['row'], c['way'], c['how']
    by_pure = None; said = None
    pv = pure.get('%s_%s' % (c.get('like') or row, way))
    if pv is not None and how != 'engine':
        if pv.startswith('!!'):
            said = 'Pure raises: ' + pv[:160]
        else:
            try:
                by_pure = pure_form(pv, how)
            except Exception as e:
                said = 'unread Pure answer: %s %s' % (e, pv[:100])
    by_engine = engine(row, way)
    # Pure judges; legend-engine where Pure has no answer (a checked fetch)
    ref, who = (by_pure, 'Pure') if by_pure is not None else (by_engine, 'engine')
    if by_pure is not None and by_engine is not None and by_pure != by_engine and way != 'checked':
        differ.append('%s/%s: Pure %s | legend-engine %s' % (row, way, ' '.join(by_pure)[:300], ' '.join(by_engine)[:300]))
    for src in ('X' if MIXED else 'JT'):
        key = '%s%s/%s' % (row, src, way)
        lv = lite.get(key)
        if lv is None and MIXED:
            continue
        if lv is None:
            v = 'missing'
        elif lv.startswith('!!'):
            v = 'named' if named(lv) else 'ERROR'
        else:
            try:
                mine = lite_form(lv, how, way)
            except Exception as e:
                mine = None; v = 'ERROR'; lv = 'unread: %s %s' % (e, lv[:120])
            if mine is not None:
                if ref is None:
                    v = '?'
                elif mine == ref:
                    v = 'ok'
                else:
                    v = 'WRONG'
                    detail.append((key, 'lite:   ' + ' '.join(mine)[:900], '%-7s ' % (who + ':') + ' '.join(ref)[:900]))
        if v in ('ERROR', 'named', '?'):
            detail.append((key + ' [' + v + ']', (lv or '')[:300], said or ''))
        verdict[key] = v
json.dump(verdict, open(HERE + ('verdict.mixed.%s.%s.json' if MIXED else 'verdict.%s.%s.json') % (BUILD, DBN), 'w'), indent=0)
count = {}
for v in verdict.values():
    count[v] = count.get(v, 0) + 1
print('%s on %s: ' % (BUILD, DBN) + ', '.join('%s %d' % kv for kv in sorted(count.items())))
if MIXED:
    if '-v' in sys.argv:
        for d in detail:
            print(); [print('  ' + x) for x in d if x]
    sys.exit(0)
WAYS = []
for c in CELLS['cells']:
    if c['way'] not in WAYS:
        WAYS.append(c['way'])
MARK = {'ok': '.', 'WRONG': 'X', 'named': 'r', 'ERROR': 'E', '?': '?', 'missing': '-'}
print('%-14s %s' % ('', ' '.join('%-8s' % w[:8] for w in WAYS)))
for r in CELLS['rows']:
    line = []
    for w in WAYS:
        j = verdict.get('%sJ/%s' % (r['name'], w)); t = verdict.get('%sT/%s' % (r['name'], w))
        line.append('%-8s' % ('' if j is None else MARK[j] + MARK[t]))
    print('%-14s %s' % (r['name'], ' '.join(line)))
print('(each cell: records, tables.  . right   X wrong   r refused by name   E fails otherwise   ? no oracle)')
if '-v' in sys.argv:
    for d in detail:
        print(); [print('  ' + x) for x in d if x]
    print('\nWhere Pure and legend-engine differ on a fetched cell:')
    [print('  ' + d) for d in differ]
