# RECORD (docs/records/mapping-compile-2026-12-25): the trading text of the benchmark; S is the work folder.
# The trading model with the tables its Lakehouse section makes written out as plain tables: one text every compiler reads.
import re
S='/tmp/claude-0/s/042001204567/scratchpad/'
t=open(S+'hand/work/trading.pure').read(); L=t.split('\n')
i=next(k for k,l in enumerate(L) if l.strip()=='###Lakehouse'); j=next(k for k in range(i+1,len(L)) if re.match(r'\s*###\w+',L[k]))
sec='\n'.join(L[i+1:j])
def table(db,name):
    at=t.index('Database '+db+'\n'); k=t.index('Table "'+name+'" (',at)+len('Table "'+name+'" ('); d=1; e=k
    while d: d+={'(':1,')':-1}.get(t[e],0); e+=1
    return t[k:e-1].strip()
TYPES={'double':'DOUBLE','boolean':'BIT','strictdate':'DATE','timestamp':'TIMESTAMP','datetime':'TIMESTAMP','integer':'INTEGER','int':'INTEGER','bigint':'BIGINT'}
def written(cols):
    out=[]
    for c in re.split(r',\s*(?![^()]*\))',cols):
        n,ty=[x.strip() for x in c.split(':',1)]; must=ty.endswith('[1]'); ty=re.sub(r'\[.*\]$','',ty)
        out.append(n+' '+(ty.upper() if '(' in ty else TYPES[ty.lower()])+(' NOT NULL' if must else ''))
    return ', '.join(out)
tables=[]
for m in re.finditer(r'^Ingest\s+(\S+)([^\n]*)\n\[\n(.*?)^\]',sec,re.M|re.S):
    default='BatchMilestoned' if 'BatchMilestoned' in m.group(2) else ''
    for l in m.group(3).split('\n'):
        l=l.strip()
        if not l or l.startswith('//'): continue
        n=re.match(r'(\w+)\(',l).group(1); q=re.search(r'#>\{([\w:]+)\."([^"]+)"\}#',l)
        if q: cols=table(q.group(1),q.group(2))
        else:
            k=l.index('(')+1; d=1; e=k
            while d: d+={'(':1,')':-1}.get(l[e],0); e+=1
            cols=written(l[k:e-1])
        if 'BatchMilestoned' in l or default: cols+=', LAKE_DIGEST VARCHAR(64) NOT NULL, LAKE_IN_ID BIGINT NOT NULL, LAKE_OUT_ID BIGINT NOT NULL'
        tables.append('    Table '+n+' ('+cols+')')
out=L[:i]+['']*(j-i)+L[j:]
at=[k for k,l in enumerate(out) if l.strip().startswith('include Ingest ')]
for k in at: out[k]=''
# after the last include of the database's body
last=at[-1]; k=last
while not re.match(r'\s*(Table|Schema|Join|Filter|View)\b',out[k]):
    k+=1
out[k:k]=tables
open(S+'s6/bench/trading.pure','w').write('\n'.join(out)); print(len(tables),'tables written;',len(t),'->',len('\n'.join(out)),'bytes')
# a service's (or a mapping's) test suites that read a ###Data element this file has not: blanked, their lines kept
t='\n'.join(out); defined=set(re.findall(r'^\s*(?:Class|Enum|Data|Profile|Association|Database|Mapping|Runtime|RelationalDatabaseConnection|Service)\s+(?:<<.*?>>\s*)?(?:\{[^}]*\}\s*)?([\w:]+)',t,re.M))
gone=0; pos=0
while True:
    m=re.compile(r'testSuites\s*:\s*\[').search(t,pos)
    if not m: break
    d=1; e=m.end()
    while d:
        c=t[e]
        if c=="'":
            e+=1
            while t[e]!="'": e+=2 if t[e]=='\\' else 1
        elif t.startswith('//',e): e=t.index('\n',e)
        else: d+={'[':1,']':-1}.get(c,0)
        e+=1
    body=t[m.start():e]; refs=re.findall(r'Reference\s*#\{\s*([\w:]+)\s*\}#',body)+re.findall(r'^\s*([\w]+(?:::\w+)+)\s*;\s*$',body,re.M)
    if refs and any(r not in defined for r in refs):
        t=t[:m.start()]+re.sub(r'[^\n]','',body)+t[e:]; gone+=1; pos=m.start()
    else: pos=e
print(gone,'test suites blanked (their data is not in the file)')
open(S+'s6/bench/trading.pure','w').write(t)
