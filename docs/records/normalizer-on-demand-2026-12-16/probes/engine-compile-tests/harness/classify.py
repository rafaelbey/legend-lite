# SCRATCH: joins the engine's and lite's verdicts per case.
import json, os, sys, collections
D = '<scratch>/engtests-cases'
def rd(n, ext):
    p = os.path.join(D, '%04d.%s' % (n, ext))
    return open(p, encoding='utf-8').read() if os.path.exists(p) else None
def lite(raw):
    if raw is None: return ('NONE', '')
    status, _, body = raw.partition('\n')
    if status == 'CRASH': return ('CRASH', body.split('\n')[0])
    try:
        j = json.loads(body)
    except Exception:
        return (status, body[:300])
    msg = j.get('message', '') if isinstance(j, dict) else ''
    et = j.get('errorType', '') if isinstance(j, dict) else ''
    if status == '200': return ('OK', msg if msg != 'OK' else '')
    return ('ERROR' if et in ('COMPILATION',) else ('PARSE' if et == 'PARSER' else 'ERROR:' + str(et)), msg)
rows = []
n = 1
while rd(n, 'meta') is not None:
    cls, method, idx, kind, exp, verdict = rd(n, 'meta').split('\t')
    eng = rd(n, 'engine'); ev, _, em = eng.partition('\n')
    lt = lite(rd(n, 'lite-text')); lj = lite(rd(n, 'lite-json'))
    rows.append(dict(n=n, cls=cls, method=method, idx=idx, exp=exp, expected=rd(n, 'expected'), ev=ev, em=em,
                     warn=rd(n, 'engine-warnings'), lt=lt, lj=lj, jsonerr=rd(n, 'json-error')))
    n += 1
def klass(r):
    e_ok = r['ev'] == 'OK'
    l = r['lt'][0]
    if l == 'CRASH': return 'LITE CRASHES'
    if l.startswith('PARSE'): return 'engine accepts, LITE CANNOT PARSE' if e_ok else 'engine refuses, lite cannot parse'
    l_ok = l == 'OK'
    if e_ok and l_ok: return 'both accept'
    if not e_ok and not l_ok: return 'both refuse'
    if not e_ok and l_ok: return 'ENGINE REFUSES, LITE ACCEPTS'
    return 'ENGINE ACCEPTS, LITE REFUSES'
for r in rows: r['klass'] = klass(r)
if __name__ == '__main__':
    c = collections.Counter((r['cls'].replace('CompilationFromGrammar', ''), r['klass']) for r in rows)
    for k in sorted(c): print(c[k], k)
    print('text vs json verdict differs:', sum(1 for r in rows if r['lj'][0] != 'NONE' and r['lj'][0] != r['lt'][0]))
    print('lite statuses', collections.Counter(r['lt'][0] for r in rows), collections.Counter(r['lj'][0] for r in rows))
    # the engine's message starts with the expected
    bad = [r for r in rows if r['exp'] == 'expects-error' and not r['em'].startswith(r['expected'])]
    print('engine message does not start with the expected:', len(bad))
    for r in bad[:5]: print('  ', r['n'], r['method'], '|', r['expected'][:120], '|', r['em'][:120])
