import sys
# mkcol.py: the feature check's JSON questions with each person's record held in a table's column ("C" models): the class mapped in Pure
# is over s::Row { doc: s::Person[1] }, its document read through a JSON binding
import json,re
t=open(sys.argv[1]).read(); parts=[p for p in re.split(r'(?=^@@)',t,flags=re.M) if p.startswith('@@')]
out=[]; n=0; roots=[]
for p in parts:
    h,b=p.split('\n',1); w=h[2:].split()
    if w[0]=='model' and w[1].endswith('J'):
        name=w[1][:-1]+'C'
        data=json.loads(re.search(r"url: 'data:application/json,(.*?)'; }",b,re.S)[1])
        i=b.index('###Mapping'); j=b.index('###Connection'); m=b[i:j]
        root=re.findall(r'(?m)^\s*(\*?[ut]::P(?:\[\w+\])?)\s*:\s*Pure\s*\{\s*~src s::Person\b',m)
        def conv(x):
            body=x[2]
            return x[1]+'~src s::Row'+re.sub(r'\$src(?!\w)','$src.doc',body)
        m2=re.sub(r'(?ms)^(\s*\*?[ut]::P(?:\[\w+\])?\s*:\s*Pure\s*\{\s*)~src s::Person\b(.*?)(?=^\s*\*?\w+::\w+(?:\[\w+\])?\s*:|^\))',conv,m)
        roots.append((name,len(root)))
        k=m2.rindex(')')
        m2=m2[:k]+"  *s::Row[sr]: Relational { ~mainTable [t::DB]D id: [t::DB]D.ID, doc: Binding s::Json : [t::DB]D.DOC }\n"+m2[k:]
        pure=b[:i]; r=pure.index('###Relational')
        pure=pure[:r].rstrip()+"\nClass s::Row { id: Integer[1]; doc: s::Person[1]; }\n###ExternalFormat\nBinding s::Json { contentType: 'application/json'; modelIncludes: [ s ]; }\n###Relational\nDatabase t::DB ( Table D (ID INTEGER PRIMARY KEY, DOC SEMISTRUCTURED) )\n"
        body=pure+m2+"###Connection\nRelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }\n###Runtime\nRuntime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }\n"
        out.append(f'@@seed {name}\n'+''.join(f"D|{d['id']}|{json.dumps(d,separators=(',',':'))}\n" for d in data)+f'@@model {name}\n{body}')
    if w[0]=='q' and w[1].endswith('J'): out.append(f'@@q {w[1][:-1]}C {w[2]} {w[3]}\n{b}'); n+=1
open(sys.argv[2],'w').write(''.join(out)); print(n,'questions',len(roots),'models; no root set:',[r for r,c in roots if not c],'several:',[r for r,c in roots if c>1])
