import os,re,sys,collections
root=sys.argv[1]
ster=re.compile(r'<<([^>]*)>>')
fn=re.compile(r'function\s+(<<[^>]*>>\s*)?(\{[^}]*\}\s*)?([\w:$]+)\s*(<[^>]*>)?\s*\(')
pkgcount=collections.Counter(); modcount=collections.Counter(); kinds=collections.Counter()
files=collections.Counter()
tofix=collections.Counter()
for dp,dn,fns in os.walk(root):
    if '/.git' in dp or '/target' in dp: continue
    for f in fns:
        if not f.endswith('.pure'): continue
        p=os.path.join(dp,f)
        try: s=open(p,encoding='utf-8',errors='replace').read()
        except Exception: continue
        rel=os.path.relpath(p,root)
        parts=rel.split(os.sep)
        mod='/'.join(parts[:2]) if len(parts)>2 else parts[0]
        n=0
        for m in re.finditer(r'function\s+<<([^>]*)>>\s*(?:\{[^}]*\}\s*)?([\w:$]+)',s):
            st=[x.strip() for x in m.group(1).split(',')]
            name=m.group(2)
            for x in st: kinds[x]+=1
            if any(x in ('test.Test','meta::pure::profiles::test.Test') for x in st):
                n+=1
                segs=name.split('::')[:-1]
                pkgcount['::'.join(segs[:4])]+=1
                modcount[mod]+=1
                if any('ToFix' in x for x in st): tofix[mod]+=1
        if n: files[mod]+=1
print('== stereotype kinds on functions (top 40)')
for k,v in kinds.most_common(40): print(f'{v:7d}  {k}')
print('\n== test.Test functions by module (top 2 dirs)')
tot=0
for k,v in modcount.most_common(): print(f'{v:7d}  files={files[k]:4d} tofix={tofix[k]:3d}  {k}'); tot+=v
print('TOTAL',tot)
print('\n== test.Test functions by package (first 4 segments), top 70')
for k,v in pkgcount.most_common(70): print(f'{v:7d}  {k}')
