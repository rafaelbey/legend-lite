# judge.py <answers over a column> <answers of features.q>: the column's answers against the same questions' over a JSON document
import re,sys
def read(f): return {(m[1],m[2]):m[3] for m in (re.match(r'(?:P )?(\S+)/(\S+) = (.*)',l.rstrip('\n')) for l in open(f)) if m}
c,j=read(sys.argv[1]),read(sys.argv[2]); same=0; out=[]
for (m,q),a in c.items():
    e=j.get((m[:-1]+'J',q),'!! not asked')
    if a==e and not a.startswith('!!'): same+=1; continue
    out.append(('refused, as over a document' if a.startswith('!!') and e.startswith('!!') else 'REFUSED' if a.startswith('!!') else 'DIFFERS',m[:-1],q,a,e))
for k,m,q,a,e in sorted(out): print(f'{k} {m}/{q}: {a[:200]}\n      document: {e[:200]}')
print('same',same,'of',len(c))
