# compare_lists.py <build> [db] [-v]: the lists sheet on a build of lite's against Pure's own answers.
import io, json, os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__)) + '/'
BUILD = sys.argv[1]
DBN = sys.argv[2] if len(sys.argv) > 2 and not sys.argv[2].startswith('-') else 'duck'
CELLS = json.load(open(HERE + 'lists.cells.json'))
NAMED = ('NotImplementedException', 'UnsupportedMappingException', 'DialectCapability', 'UnsupportedFeature')


def answers(path, key):
    out = {}
    for l in io.open(path, encoding='utf-8', errors='replace'):
        m = re.match(key + r' = (.*)$', l.rstrip('\n'))
        if m:
            out[m.group(1)] = m.group(2)
    return out


def split(v):
    v = v.strip()
    assert v.startswith('[') and v.endswith(']'), v[:80]
    inner = v[1:-1]
    if not inner:
        return []
    if inner.startswith('['):
        return inner[1:-1].split('], [')
    return inner.split(', ')


def form(v, kind, ordered):
    rows = split(v)
    if kind == 'joined' and not ordered:
        rows = [r.split(', ', 1)[0] + ', ' + ','.join(sorted(r.split(', ', 1)[1].split(','))) if ', ' in r else r for r in rows]
    return rows if (ordered and kind == 'keys') else sorted(rows)


pure = answers(HERE + 'pure.lists.out', r'q_(\w+)')
lite = answers(HERE + 'lite.lists.%s.%s.x' % (BUILD, DBN), r'(\S+)')
verdict = {}; detail = []
for c in CELLS:
    pv = pure.get('%s_%s' % (c['row'], c['way']))
    oracle = None; raised = None
    if pv is not None:
        if pv.startswith('!!'):
            raised = pv[:200]
        else:
            oracle = form(pv, c['kind'], c['ordered'])
    for src in 'TJ':
        key = '%s/%s%s' % (src, c['row'], c['way'])
        lv = lite.get(key)
        if lv is None:
            v = 'missing'
        elif lv.startswith('!!'):
            v = 'named' if lv[3:].split(':')[0].strip() in NAMED else 'ERROR'
            if v == 'named' and raised:
                v = 'named'
        else:
            try:
                mine = form(lv, c['kind'], c['ordered'])
            except Exception as e:
                mine = None
            if mine is None:
                v = 'ERROR'
            elif oracle is None:
                v = '?'
            else:
                v = 'ok' if mine == oracle else 'WRONG'
                if v == 'WRONG' and c['kind'] == 'rows':
                    # the join's rule: the same values, and a row of nothing for each object on the way that lacks one
                    vals = lambda rows: sorted(r for r in rows if not r.endswith(', null'))
                    extra = [r for r in mine if r.endswith(', null')]
                    if vals(mine) == vals(oracle) and all(r.endswith(', null') for r in mine if r not in oracle) \
                            and set(r for r in oracle if r.endswith(', null')) <= set(extra) and c['way'] == 'col':
                        v = 'rule'
        verdict[key] = v
        if v != 'ok':
            detail.append((key, v, c['lite'], (lv or '')[:260], pv[:260] if pv else 'Pure gave no answer'))
json.dump(verdict, open(HERE + 'verdict.lists.%s.%s.json' % (BUILD, DBN), 'w'), indent=0)
count = {}
for v in verdict.values():
    count[v] = count.get(v, 0) + 1
print('lists, %s on %s: ' % (BUILD, DBN) + ', '.join('%s %d' % kv for kv in sorted(count.items())))
WAYS = []
for c in CELLS:
    if c['way'] not in WAYS:
        WAYS.append(c['way'])
MARK = {'ok': '.', 'WRONG': 'X', 'named': 'r', 'ERROR': 'E', '?': '?', 'missing': '-', 'rule': '~'}
print('%-15s %s' % ('', ' '.join('%-7s' % w[:7] for w in WAYS)))
rows = []
for c in CELLS:
    if c['row'] not in rows:
        rows.append(c['row'])
for r in rows:
    line = []
    for w in WAYS:
        t = verdict.get('T/%s%s' % (r, w)); j = verdict.get('J/%s%s' % (r, w))
        line.append('%-7s' % ('' if t is None else MARK[t] + MARK[j]))
    print('%-15s %s' % (r, ' '.join(line)))
print('(each cell: tables, records.  . right   X wrong   r refused by name   E fails otherwise   ~ a row of nothing more than Pure, the join rule   - left out)')
if '-v' in sys.argv:
    for key, v, q, lv, pv in detail:
        print('\n  %s [%s]\n    %s\n    lite: %s\n    Pure: %s' % (key, v, q, lv, pv))
