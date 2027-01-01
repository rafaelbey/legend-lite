import re,statistics
import os
B=os.path.join(os.path.dirname(os.path.abspath(__file__)),'results')+'/'
d={}
for line in open(B+'p2-jvm-routes.txt'):
    m=re.match(r'^(\w+) ([AB]) \w+ warm median (\d+) ms, min (\d+) ms',line)
    if m: d.setdefault(m.group(1),{}).setdefault(m.group(2),[]).append((int(m.group(3)),int(m.group(4))))
for r,v in d.items():
    a=[x[0] for x in v.get('A',[])]; b=[x[0] for x in v.get('B',[])]
    am=[x[1] for x in v.get('A',[])]; bm=[x[1] for x in v.get('B',[])]
    if a and b:
        print(f"{r:8s} main7 {statistics.median(a):6.1f} ms {a}  swap {statistics.median(b):6.1f} ms {b}  ratio {statistics.median(a)/statistics.median(b):.3f}   fastest {min(am)} / {min(bm)}")
