# features-judge.py <features.json> <the answers ask.sh gave to features.q>: how many of the 188 are right, and each that is not
import json,re,sys,collections
E=json.load(open(sys.argv[1])); A={m[1]:m[2] for m in (re.match(r'(?:P )?(\S+/\S+) = (.*)',l.rstrip('\n')) for l in open(sys.argv[2])) if m}
s=lambda x:'null' if x is None else 'true' if x is True else 'false' if x is False else str(x)
def norm(o):
    if isinstance(o,dict): return {k:norm(v) for k,v in o.items() if v is not None and v!=[]}
    return [norm(x) for x in o] if isinstance(o,list) else o
def ok(a,k,v):
    if a.startswith('!!') or a=='none': return 'refused'
    if k=='see': return 'right' if v in a else 'WRONG'
    if k=='rows': return 'right' if sorted('['+', '.join(s(x) for x in r)+']' for r in v)==sorted(re.findall(r'\[[^\[\]]*\]',a)) else 'WRONG'
    got=[r[0] for r in json.loads(a)]
    if len(got)==1 and isinstance(got[0],list): got=got[0]
    f=lambda l:[json.dumps(norm(x),sort_keys=True) for x in l]
    g,w=f(got),f(v); return 'right' if (g==w if k=='json!' else sorted(g)==sorted(w)) else 'WRONG'
n=collections.Counter()
for q,(_,_,_,src,_,(k,v)) in E.items():
    r=ok(A.get(q,'none'),k,v); n['tables' if src=='T' else 'JSON',r]+=1
    if r!='right': print(q,r,A.get(q,'none')[:200])
print(dict(n))
