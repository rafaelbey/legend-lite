# wrapcol.py <in> <out>: every single object that a JSON document in a table's column holds is written as a list of one (the document itself stays)
import sys,json
src,out=sys.argv[1:3]; n=0
class Num(str): pass
def wrap(v):
    if isinstance(v,dict): return {k:([wrap(x)] if isinstance(x,dict) else wrap(x)) for k,x in v.items()}
    if isinstance(v,list): return [wrap(x) for x in v]
    return v
def dumps(v):
    if isinstance(v,dict): return '{'+','.join(json.dumps(k,ensure_ascii=False)+':'+dumps(x) for k,x in v.items())+'}'
    if isinstance(v,list): return '['+','.join(dumps(x) for x in v)+']'
    return str(v) if isinstance(v,Num) else json.dumps(v,ensure_ascii=False)
L=[]; seed=False
for l in open(src):
    if l.startswith('@@'): seed=l.startswith('@@seed')
    elif seed and '|{' in l:
        i=l.index('|{')+1; j=l.rstrip('\n'); 
        w=dumps(wrap(json.loads(j[i:],parse_float=Num,parse_int=Num)))
        if w!=j[i:]: n+=1
        l=j[:i]+w+'\n'
    L.append(l)
open(out,'w').write(''.join(L)); print('rows changed',n)
