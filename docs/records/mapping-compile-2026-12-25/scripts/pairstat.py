# pairstat.py <raw file>..: B against A over the launches of pair.mjs with RAW=1 (each launch's times put on the scale of its own middle first): the middles, the lower quarters and the
# collector's time, with the standard error of each difference by resampling
import sys,json,random,statistics as st,re
random.seed(7)
def q(v,p): v=sorted(v); i=p*(len(v)-1); k=int(i); return v[k]+(v[min(k+1,len(v)-1)]-v[k])*(i-k)
A=[];B=[];mid=[];gc=[]
for f in sys.argv[1:]:
    ls=open(f).read().split('\n'); head=[l for l in ls if l.startswith('A ')]; raw=[l for l in ls if l.startswith('[[')]
    for h,l in zip(head,raw):
        d=json.loads(l); m=st.median([x for p in d for x in p]); mid.append(m); A+=[p[0]/m for p in d]; B+=[p[1]/m for p in d]
        g=re.search(r'collector A ([\d.]+)\+([\d.]+) \(([\d.]+)\) B ([\d.]+)\+([\d.]+) \(([\d.]+)\)',h)
        if g: gc.append([float(x) for x in g.groups()])
M=st.mean(mid)
per=[]
for f in sys.argv[1:]:
    for l in open(f).read().split('\n'):
        if l.startswith('[['):
            d=json.loads(l); a=q([p[0] for p in d],.5); b=q([p[1] for p in d],.5); per.append((b-a)*100/a)
def diff(p,a,b): return (q(b,p)-q(a,p))*100/q(a,p)
def se(p): 
    r=[diff(p,random.choices(A,k=len(A)),random.choices(B,k=len(B))) for _ in range(600)]; return st.pstdev(r)
print('%d launches, %d compiles each | middle A %.0f B %.0f ms: %+.1f%% (+-%.1f) | lower quarter %+.1f%% (+-%.1f)'%(len(mid),len(A),q(A,.5)*M,q(B,.5)*M,diff(.5,A,B),se(.5),diff(.25,A,B),se(.25)),end='')
print(' | by launch '+' '.join('%+.0f'%x for x in per)+' = %+.1f%% (+-%.1f)'%(st.mean(per),st.stdev(per)/len(per)**.5 if len(per)>1 else 0),end='')
if gc: print(' | collector young A %.1f B %.1f, whole A %.1f B %.1f ms'%tuple(st.mean(g[i] for g in gc) for i in (0,3,1,4)))
else: print()
