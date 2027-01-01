# questions.py <folder>: a small fixed set of checked fetches, each asked from JSON (J) and over tables through a chain (T); writes j.pure and args for tools/engine-runner:testable
import json
import sys
P=sys.argv[1]+'/'
PEOPLE=[dict(id=1,first='Ann',last='Lee',age=30,firm=dict(name='Acme',city='Rome'),orders=[dict(item='pen',qty=2),dict(item='ink',qty=1)]),
        dict(id=2,first='Bob',last='Ray',firm=dict(name='Bolt',city='Oslo'),orders=[]),
        dict(id=3,first='Cy',last='Fox',age=12,orders=[dict(item='cup',qty=30)])]
SRC='''Class s::P%s { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; firm: s::F[0..1]; orders: s::O[*]; full() {$this.first + ' ' + $this.last}: String[1]; }
Class s::F { name: String[1]; city: String[1]; }
Class s::O%s { item: String[1]; qty: Integer[1]; }
'''
# name: (rule on s::P, rule on s::O, target classes, target sets, query)
g=lambda t,q='t::P.all()': q+'->graphFetchChecked(#{t::P{%s}}#)->serialize(#{t::P{%s}}#)'%(t,t)
C={
 'plain':('','','Class t::P { k: Integer[1]; v: String[1]; }','*t::P: Pure { ~src s::P k: $src.id, v: $src.first }',g('k,v')),
 'narrow':('','','Class t::P { k: Integer[1]; v: String[1]; }','*t::P: Pure { ~src s::P k: $src.id, v: $src.first }',g('k')),
 'rule':('','','Class t::P [ short: $this.v->length() < 3 ] { k: Integer[1]; v: String[1]; }','*t::P: Pure { ~src s::P k: $src.id, v: $src.first }',g('k')),
 'srcrule':(' [ grown: $this.age->isNotEmpty() && ($this.age->toOne() > 18) ]','','Class t::P { k: Integer[1]; v: String[1]; }','*t::P: Pure { ~src s::P k: $src.id, v: $src.first }',g('k')),
 'setfilter':('','','Class t::P { k: Integer[1]; v: String[1]; }','*t::P: Pure { ~src s::P ~filter $src.last != \'Lee\' k: $src.id, v: $src.first }',g('k')),
 'child':('','','Class t::P { k: Integer[1]; os: t::O[*]; } Class t::O { it: String[1]; q: Integer[1]; }','*t::P: Pure { ~src s::P k: $src.id, os: $src.orders } *t::O: Pure { ~src s::O it: $src.item, q: $src.qty }',g('k,os{it}')),
 'childrule':('',' [ less: $this.qty < 20 ]','Class t::P { k: Integer[1]; os: t::O[*]; } Class t::O [ few: $this.q < 10 ] { it: String[1]; q: Integer[1]; }','*t::P: Pure { ~src s::P k: $src.id, os: $src.orders } *t::O: Pure { ~src s::O it: $src.item, q: $src.qty }',g('k,os{it}')),
 'queryfilter':('','','Class t::P { k: Integer[1]; v: String[1]; }','*t::P: Pure { ~src s::P k: $src.id, v: $src.first }',g('k',"t::P.all()->filter(p|$p.v == 'Bob')")),
 'path':('','','Class t::P { k: Integer[1]; v: String[0..1]; }','*t::P: Pure { ~src s::P k: $src.id, v: $src.firm.name }',g('k,v')),
 'nolinedown':('','','Class t::P { id: Integer[1]; first: String[1]; }','*t::P: Pure { ~src s::P id: $src.id }',g('id,first')),
 'computed':('','','Class t::P { k: Integer[1]; v: String[1]; }','*t::P: Pure { ~src s::P k: $src.id, v: $src.full }',g('k,v')),
 'itself':('','','Class t::P { k: Integer[1]; own: t::Own[1]; } Class t::Own { n: String[1]; }','*t::P: Pure { ~src s::P k: $src.id, own: $src } *t::Own: Pure { ~src s::P n: $src.first }',g('k,own{n}')),
}
W=('','','Class t::P [ short: $this.v->length() < 3 ] { k: Integer[1]; v: String[1]; } Class w::P { a: Integer[1]; b: String[1]; }',None,'w::P.all()->graphFetchChecked(#{w::P{a,b}}#)->serialize(#{w::P{a,b}}#)')
sql=lambda v:'null' if v is None else "\\'%s\\'"%v if isinstance(v,str) else str(v)
def out(v): return v
ddl=['Create Table PE(ID INTEGER, FI VARCHAR(20), LA VARCHAR(20), AGE INTEGER, FN VARCHAR(20))','Create Table FI(NAME VARCHAR(20), CITY VARCHAR(20))','Create Table ORD(PID INTEGER, ITEM VARCHAR(20), QTY INTEGER)']
for p in PEOPLE:
    ddl.append('Insert into PE (ID, FI, LA, AGE, FN) values (%s, %s, %s, %s, %s)'%tuple(map(sql,(p['id'],p['first'],p['last'],p.get('age'),(p.get('firm') or {}).get('name')))))
    if p.get('firm'): ddl.append('Insert into FI (NAME, CITY) values (%s, %s)'%tuple(map(sql,(p['firm']['name'],p['firm']['city']))))
    for o in p['orders']: ddl.append('Insert into ORD (PID, ITEM, QTY) values (%s, %s, %s)'%tuple(map(sql,(p['id'],o['item'],o['qty']))))
DB='''Database DBN
(
  Table PE (ID INTEGER PRIMARY KEY, FI VARCHAR(20) NOT NULL, LA VARCHAR(20) NOT NULL, AGE INTEGER, FN VARCHAR(20))
  Table FI (NAME VARCHAR(20) PRIMARY KEY, CITY VARCHAR(20) NOT NULL)
  Table ORD (PID INTEGER PRIMARY KEY, ITEM VARCHAR(20) PRIMARY KEY, QTY INTEGER NOT NULL)
  Join PF (PE.FN = FI.NAME)
  Join PO (PE.ID = ORD.PID)
)
'''
LOW='''Mapping low::M
(
  *s::P[p]: Relational { ~primaryKey ([DBN]PE.ID) ~mainTable [DBN]PE id: [DBN]PE.ID, first: [DBN]PE.FI, last: [DBN]PE.LA, age: [DBN]PE.AGE, firm[f]: [DBN]@PF, orders[o]: [DBN]@PO }
  *s::F[f]: Relational { ~primaryKey ([DBN]FI.NAME) ~mainTable [DBN]FI name: [DBN]FI.NAME, city: [DBN]FI.CITY }
  *s::O[o]: Relational { ~primaryKey ([DBN]ORD.PID, [DBN]ORD.ITEM) ~mainTable [DBN]ORD item: [DBN]ORD.ITEM, qty: [DBN]ORD.QTY }
)
'''
def packed(text,pk):
    import re
    for k in ('s','t','w','low'): text=re.sub(r'(?<![\w:])%s::'%k,'%s::%s::'%(pk,k),text)
    return text.replace('DBN',pk+'::DB')
pure=[];rel=[];mp=[];conn=[];rt=[];svc=[];args=[]
def add(n,rp,ro,tc,ts,q,two=False):
    for way in 'JT':
        pk=n+way
        pure.append(packed(SRC%(rp,ro)+tc+'\n',pk))
        maps=['t::M']
        if two:
            mp.append(packed('Mapping t::M ( *t::P: Pure { ~src s::P k: $src.id, v: $src.first } )\nMapping w::M ( *w::P: Pure { ~src t::P a: $src.k, b: $src.v + \'!\' } )\n',pk)); maps=['w::M']; chain=['t::M']
        else: mp.append(packed('Mapping t::M ( %s )\n'%ts,pk)); chain=[]
        if way=='T':
            rel.append(packed(DB,pk)); mp.append(packed(LOW,pk)); chain.append('low::M')
            conn.append(packed("RelationalDatabaseConnection t::C { store: DBN; type: H2; specification: LocalH2 { testDataSetupSqls: [%s]; }; auth: DefaultH2; }\n"%', '.join("'%s;'"%d for d in ddl),pk))
        cs=[]
        if chain: cs.append('ch: #{ ModelChainConnection { mappings: [ %s ]; } }#'%', '.join(chain))
        if way=='J': cs.append("j: #{ JsonModelConnection { class: s::P; url: 'data:application/json,%s'; } }#"%json.dumps(PEOPLE,separators=(',',':')))
        rt.append(packed('Runtime t::R { mappings: [ %s ]; connections: [ ModelStore: [ %s ]%s ]; }\n'%(maps[0],', '.join(cs),', DBN: [ c: t::C ]' if way=='T' else ''),pk))
        svc.append(packed('''Service demo::S_%s
{
  pattern: '/demo/%s';
  documentation: 'x';
  execution: Single { query: |%s; mapping: %s; runtime: t::R; }
  testSuites: [ s_%s: { tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[]'; }#; }# ] } ] } ]
}
'''%(pk,pk.lower(),q,maps[0],pk),pk)); args.append('--testable=demo::S_'+pk)
for n,(rp,ro,tc,ts,q) in C.items(): add(n,rp,ro,tc,ts,q)
add('layers',*W,two=True)
open(P+'j.pure','w').write('###Pure\n'+''.join(pure)+'###Relational\n'+''.join(rel)+'###Mapping\n'+''.join(mp)+'###Connection\n'+''.join(conn)+'###Runtime\n'+''.join(rt)+'###Service\n'+''.join(svc))
open(P+'args','w').write(' '.join(args)); print(len(args),'questions')
