# The feature check of model to model: every feature, basic to advanced, asked from tables and from a JSON document, as columns
# and as nested JSON. The right answers are worked out here from the rows, apart from lite; legend-engine 4.145.0 gave the same
# to each nested JSON question over JSON it can run (2026-12-26). `python3 features.py <folder>` writes the questions
# (features.q, the form of core's worked answers) and the answers (features.json).
import json, os, sys
P = os.path.join(sys.argv[1] if len(sys.argv) > 1 else '.', '')
F={1:('Acme','Rome'),2:('Bolt','Oslo')}
O={11:(1,'pen',2,1.5),12:(1,'ink',1,4.0),13:(3,'cup',3,2.0),14:(4,'pen',1,1.5)}
PS=[(1,'Ann','Lee',30,'O','1990-01-02',1,None),(2,'Bob','Ray',None,'C',None,1,1),(3,'Cy','Fox',50,'O','1970-05-06',2,1),(4,'Di','Kay',41,'C','1985-07-08',None,2)]
ords=lambda p:[(i,)+o[1:] for i,o in sorted(O.items()) if o[0]==p[0]]
firm=lambda p:F.get(p[6])
def jp(p,deep=True):
    d={'id':p[0],'first':p[1],'last':p[2],'st':p[4],'orders':[{'id':o[0],'item':o[1],'qty':o[2],'price':o[3]} for o in ords(p)]}
    if p[3] is not None: d['age']=p[3]
    if p[5]: d['dob']=p[5]
    if p[6]: d['firm']={'id':p[6],'name':F[p[6]][0],'city':F[p[6]][1]}
    if deep and p[7]: d['boss']=jp(next(q for q in PS if q[0]==p[7]),False)
    return d
SCLS="""Class s::Person { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; st: String[1]; dob: StrictDate[0..1]; firm: s::Firm[0..1]; orders: s::Order[*]; boss: s::Person[0..1]; full() {$this.first + ' ' + $this.last}: String[1]; }
Class s::Firm { id: Integer[1]; name: String[1]; city: String[1]; }
Class s::Order { id: Integer[1]; item: String[1]; qty: Integer[1]; price: Float[1]; }
"""
REL="""  *s::Person[sp]: Relational { ~mainTable [t::DB]P id: [t::DB]P.ID, first: [t::DB]P.FNM, last: [t::DB]P.LNM, age: [t::DB]P.AGE, st: [t::DB]P.ST, dob: [t::DB]P.DOB, firm: [t::DB]@PF, orders: [t::DB]@PO, boss: [t::DB]@PB }
  *s::Firm[sf]: Relational { ~mainTable [t::DB]F id: [t::DB]F.ID, name: [t::DB]F.NM, city: [t::DB]F.CITY }
  *s::Order[so]: Relational { ~mainTable [t::DB]O id: [t::DB]O.ID, item: [t::DB]O.ITEM, qty: [t::DB]O.QTY, price: [t::DB]O.PRICE }
"""
DB="""###Relational
Database t::DB
(
  Table P (ID INTEGER PRIMARY KEY, FNM VARCHAR(20) NOT NULL, LNM VARCHAR(20) NOT NULL, AGE INTEGER, ST VARCHAR(5) NOT NULL, DOB DATE, FIRM INTEGER, BOSS INTEGER)
  Table F (ID INTEGER PRIMARY KEY, NM VARCHAR(20) NOT NULL, CITY VARCHAR(20) NOT NULL)
  Table O (ID INTEGER PRIMARY KEY, PID INTEGER, ITEM VARCHAR(20) NOT NULL, QTY INTEGER NOT NULL, PRICE DOUBLE NOT NULL)
  Join PF(P.FIRM = F.ID)
  Join PO(P.ID = O.PID)
  Join PB(P.BOSS = {target}.ID)
)
"""
c=lambda x:'null' if x is None else str(x)
SEED=''.join('P|'+'|'.join(map(c,p))+'\n' for p in PS)+''.join(f"F|{k}|{'|'.join(v)}\n" for k,v in F.items())+''.join(f"O|{k}|{'|'.join(map(str,v))}\n" for k,v in O.items())
JS=json.dumps([jp(p) for p in PS],separators=(',',':'))
CON="###Connection\nRelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }\n"
RUN={'T':"###Runtime\nRuntime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }\n",
     'J':"###Runtime\nRuntime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ], ModelStore: [ json: #{ JsonModelConnection { class: s::Person; url: 'data:application/json,"+JS+"'; } }# ] ]; }\n"}
L=[]   # (group, id, shown, classes, mapping, [(kind, query, expected)])
KV="t::P.all()->project([x|$x.k, x|$x.v],['k','v'])->sort(['k','v'])"
G=lambda t:f"t::P.all()->graphFetch(#{{t::P{{{t}}}}}#)->serialize(#{{t::P{{{t}}}}}#)"
def line(g,i,show,ty,expr,val,flt='',extra='',cls='',ps=None,pre='',order=True):
    ps=ps or PS; many=ty.endswith('[*]'); cl=f"Class t::P {{ k: Integer[1]; v: {ty}; }}\n{cls}"
    m=f"  *t::P: Pure {{ ~src s::Person {flt}k: $src.id, v: {pre}{expr} }}\n{extra}"
    rows=[(p[0],v) for p in ps for v in ((val(p) or [None]) if many else [val(p)])]
    L.append((g,i,show,cl,m,[('t',KV,('rows',rows)),('g',G('k,v'),('json',[{'k':p[0],'v':val(p)} for p in ps]))]))
A='1 plain values'
line(A,'rename','rename a property','String[1]','$src.first',lambda p:p[1])
line(A,'text','join text','String[1]',"$src.first + ' ' + $src.last",lambda p:p[1]+' '+p[2])
line(A,'math','arithmetic','Integer[1]','($src.id * 10) + 1',lambda p:p[0]*10+1)
line(A,'const','a constant','String[1]',"'x'",lambda p:'x')
line(A,'ifelse','if / else','String[1]',"if($src.st == 'O', |'open', |'closed')",lambda p:'open' if p[4]=='O' else 'closed')
line(A,'optional','a value that may be missing','Integer[0..1]','$src.age',lambda p:p[3])
line(A,'fallback','a default where it is missing','Integer[1]','if($src.age->isEmpty(), |0, |$src.age->toOne())',lambda p:p[3] or 0)
line(A,'date','a date','StrictDate[0..1]','$src.dob',lambda p:p[5])
line(A,'enum','an enumeration mapping','t::St[1]','$src.st',lambda p:'OPEN' if p[4]=='O' else 'CLOSED',cls="Enum t::St { OPEN, CLOSED }\n",extra="  t::St: EnumerationMapping E { OPEN: 'O', CLOSED: 'C' }\n",pre='EnumerationMapping E: ')
line(A,'srccomp',"the source's computed property",'String[1]','$src.full()',lambda p:p[1]+' '+p[2])
line(A,'func','a function of your own','String[1]','s::nice($src.first)',lambda p:'Mr '+p[1],cls="function s::nice(x: String[1]): String[1] { 'Mr ' + $x }\n")
line(A,'mfilter',"the mapping's ~filter",'String[1]','$src.first',lambda p:p[1],flt="~filter $src.st == 'O' ",ps=[p for p in PS if p[4]=='O'])
L.append((A,'tgtcomp',"the target's computed property","Class t::P { k: Integer[1]; a: String[1]; b: String[1]; v() {$this.a + '-' + $this.b}: String[1]; }\n","  *t::P: Pure { ~src s::Person k: $src.id, a: $src.first, b: $src.last }\n",[('t',KV.replace('$x.v','$x.v()'),('rows',[(p[0],p[1]+'-'+p[2]) for p in PS])),('g',G('k,v()'),('json?',[{'k':p[0],'v()':p[1]+'-'+p[2]} for p in PS]))]))
B='2 objects'
FC="Class t::F { nm: String[1]; }\n"; FM="  *t::F: Pure { ~src s::Firm nm: $src.name }\n"
OC="Class t::O { i: Integer[1]; it: String[1]; q: Integer[1]; }\n"; OM="  *t::O: Pure { ~src s::Order i: $src.id, it: $src.item, q: $src.qty }\n"
def obj(g,i,show,ty,expr,read,tree,tval,gval,cls,maps,flt=''):
    rows=[(p[0],v) for p in PS for v in (tval(p) or [None])]
    L.append((g,i,show,f"Class t::P {{ k: Integer[1]; o: {ty}; }}\n{cls}",f"  *t::P: Pure {{ ~src s::Person {flt}k: $src.id, o: {expr} }}\n{maps}",[('t',KV.replace('$x.v',read),('rows',rows)),('g',G(f'k,o{{{tree}}}'),('json',[{'k':p[0],'o':gval(p)} for p in PS]))]))
oj=lambda os:[{'i':o[0],'it':o[1],'q':o[2]} for o in os]
obj(B,'one','one object','t::F[0..1]','$src.firm','$x.o.nm','nm',lambda p:[firm(p)[0]] if firm(p) else [],lambda p:{'nm':firm(p)[0]} if firm(p) else None,FC,FM)
obj(B,'list','a list of objects','t::O[*]','$src.orders','$x.o.it','i,it,q',lambda p:[o[1] for o in ords(p)],lambda p:oj(ords(p)),OC,OM)
line(B,'through','a value read through an object','String[0..1]','$src.firm.city',lambda p:firm(p)[1] if firm(p) else None)
line(B,'values','a list of plain values','String[*]','$src.orders.item',lambda p:[o[1] for o in ords(p)])
line(B,'count','how many there are','Integer[1]','$src.orders->size()',lambda p:len(ords(p)))
line(B,'sum','a sum over them','Integer[0..1]','$src.orders.qty->sum()',lambda p:sum(o[2] for o in ords(p)))
line(B,'joined','their text joined','String[0..1]',"$src.orders->sortBy(o|$o.id).item->joinStrings(',')",lambda p:','.join(o[1] for o in ords(p)))
line(B,'exists','whether one of them …','Boolean[1]','$src.orders->exists(o|$o.qty > 1)',lambda p:any(o[2]>1 for o in ords(p)))
obj(B,'some','some of them','t::O[*]','$src.orders->filter(o|$o.qty > 1)','$x.o.it','i,it,q',lambda p:[o[1] for o in ords(p) if o[2]>1],lambda p:oj(o for o in ords(p) if o[2]>1),OC,OM)
obj(B,'first','the first of them','t::O[0..1]','$src.orders->sortBy(o|$o.qty)->first()','$x.o.it','i,it,q',lambda p:[o[1] for o in sorted(ords(p),key=lambda o:o[2])[:1]],lambda p:next(iter(oj(sorted(ords(p),key=lambda o:o[2])[:1])),None),OC,OM)
obj(B,'self',"the row's own object as another",'t::N[1]','$src','$x.o.a','a,b',lambda p:[p[1]],lambda p:{'a':p[1],'b':p[2]},"Class t::N { a: String[1]; b: String[1]; }\n","  *t::N: Pure { ~src s::Person a: $src.first, b: $src.last }\n")
obj(B,'new','an object made in the line','t::F[1]',"^t::F(nm = $src.first)",'$x.o.nm','nm',lambda p:[p[1]],lambda p:{'nm':p[1]},FC,'')
nm={p[0]:p[1] for p in PS}
L.append((B,'same','an object of the same class (boss)',"Class t::P { k: Integer[1]; n: String[1]; o: t::P[0..1]; }\n","  *t::P: Pure { ~src s::Person k: $src.id, n: $src.first, o: $src.boss }\n",[('t',KV.replace('$x.v','$x.o.n'),('rows',[(p[0],nm.get(p[7])) for p in PS])),('g',G('k,o{n}'),('json',[{'k':p[0],'o':{'n':nm[p[7]]} if p[7] else None} for p in PS]))]))
Q='3 queries'
QC="Class t::P { k: Integer[1]; n: String[1]; s: String[1]; f: t::F[0..1]; os: t::O[*]; }\n"+FC+OC; QM="  *t::P: Pure { ~src s::Person k: $src.id, n: $src.first, s: $src.st, f: $src.firm, os: $src.orders }\n"+FM+OM
KS="->project([x|$x.k],['k'])->sort('k')"
def ask(i,show,q,rows=None,js=None,order=False): L.append((Q,i,show,QC,QM,[('t' if rows is not None else 'g',q,('rows',rows) if rows is not None else ('json!' if order else 'json',js))]))
ask('qfilter','filter on a value',"t::P.all()->filter(x|$x.n == 'Cy')"+KS,[(3,)])
ask('qthrough','filter through an object',"t::P.all()->filter(x|$x.f.nm == 'Acme')"+KS,[(1,),(2,)])
ask('qexists','filter: one of a list …',"t::P.all()->filter(x|$x.os->exists(o|$o.it == 'pen'))"+KS,[(1,),(4,)])
ask('qempty','filter: a list is empty',"t::P.all()->filter(x|$x.os->isEmpty())"+KS,[(2,)])
ask('qtop','sort and take',"t::P.all()->project([x|$x.k, x|$x.n],['k','n'])->sort(desc('n'))->take(2)",[(4,'Di'),(3,'Cy')])
ask('qcut','take of objects, then columns',"t::P.all()->sortBy(x|$x.k)->take(2)->project([x|$x.k, x|$x.f.nm],['k','n'])",[(1,'Acme'),(2,'Acme')])
ask('qgroup','group by',"t::P.all()->groupBy([x|$x.s],[agg(x|$x.k, y|$y->sum())],['s','n'])->sort('s')",[('C',6),('O',4)])
ask('qgrouplist','group by over a list',"t::P.all()->groupBy([x|$x.s],[agg(x|$x.os.q, y|$y->sum())],['s','n'])->sort('s')",[('C',1),('O',6)])
ask('qdistinct','distinct rows',"t::P.all()->project([x|$x.s],['s'])->distinct()->sort('s')",[('C',),('O',)])
ask('qcount','count of objects',"t::P.all()->size()",[(4,)])
ask('qrelation','columns the new way (~[…])',"t::P.all()->project(~[k: x|$x.k, n: x|$x.f.nm])->sort(~k->ascending())",[(p[0],firm(p)[0] if firm(p) else None) for p in PS])
full=lambda p:{'k':p[0],'f':{'nm':firm(p)[0]} if firm(p) else None,'os':oj(ords(p))}
ask('gall','nested JSON, two kinds of child',G('k,f{nm},os{i,it,q}'),js=[full(p) for p in PS])
ask('gfilter','nested JSON after a filter',G('k,f{nm},os{i,it,q}').replace('all()','all()->filter(x|$x.f.nm == \'Acme\')',1),js=[full(p) for p in PS if p[6]==1])
ask('gcut','nested JSON after sort and take',G('k,f{nm},os{i,it,q}').replace('all()','all()->sortByReversed(x|$x.k)->take(2)',1),js=[full(p) for p in reversed(PS[2:])],order=True)
S='4 bigger mappings'
def big(i,show,cls,maps,qs): L.append((S,i,show,cls,maps,qs))
big('chain','a mapping over a mapping',"Class u::P { k: Integer[1]; n: String[1]; os: u::O[*]; }\nClass u::O { i: Integer[1]; it: String[1]; }\nClass t::P { k: Integer[1]; v: String[1]; os: t::O[*]; }\nClass t::O { it: String[1]; }\n",
 "  *u::P: Pure { ~src s::Person k: $src.id, n: $src.first + '!', os: $src.orders }\n  *u::O: Pure { ~src s::Order i: $src.id, it: $src.item }\n  *t::P: Pure { ~src u::P k: $src.k, v: $src.n + '?', os: $src.os }\n  *t::O: Pure { ~src u::O it: $src.it + '.' }\n",
 [('t',KV,('rows',[(p[0],p[1]+'!?') for p in PS])),('t',KV.replace('$x.v','$x.os.it'),('rows',[(p[0],v) for p in PS for v in ([o[1]+'.' for o in ords(p)] or [None])])),('g',G('k,v,os{it}'),('json',[{'k':p[0],'v':p[1]+'!?','os':[{'it':o[1]+'.'} for o in ords(p)]} for p in PS]))])
big('byid','a line names one of two sets',"Class t::P { k: Integer[1]; o: t::F[0..1]; }\n"+FC,"  *t::P: Pure { ~src s::Person k: $src.id, o[b]: $src.firm }\n  *t::F[a]: Pure { ~src s::Firm nm: $src.name }\n  t::F[b]: Pure { ~src s::Firm nm: $src.city }\n",
 [('t',KV.replace('$x.v','$x.o.nm'),('rows',[(p[0],firm(p)[1] if firm(p) else None) for p in PS])),('g',G('k,o{nm}'),('json',[{'k':p[0],'o':{'nm':firm(p)[1]} if firm(p) else None} for p in PS]))])
big('assoc','an association of the target',"Class t::P { k: Integer[1]; }\n"+OC+"Association t::PO { who: t::P[0..1]; os: t::O[*]; }\n","  *t::P: Pure { ~src s::Person k: $src.id, os: $src.orders }\n"+OM,
 [('t',KV.replace('$x.v','$x.os.it'),('rows',[(p[0],v) for p in PS for v in ([o[1] for o in ords(p)] or [None])])),('g',G('k,os{it}'),('json',[{'k':p[0],'os':[{'it':o[1]} for o in ords(p)]} for p in PS]))])
big('union','one class merged from two sets',"Class t::P { k: Integer[1]; v: String[1]; os: t::O[*]; }\n"+OC,"  *t::P: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(a, b) }\n  t::P[a]: Pure { ~src s::Person ~filter $src.st == 'O' k: $src.id, v: 'o' + $src.first, os: $src.orders }\n  t::P[b]: Pure { ~src s::Person ~filter $src.st == 'C' k: $src.id, v: 'c' + $src.first, os: $src.orders }\n"+OM,
 [('t',KV,('rows',[(p[0],p[4].lower()+p[1]) for p in PS])),('t',KV.replace('$x.v','$x.os.it'),('rows',[(p[0],v) for p in PS for v in ([o[1] for o in ords(p)] or [None])])),('g',G('k,v,os{it}'),('json',[{'k':p[0],'v':p[4].lower()+p[1],'os':[{'it':o[1]} for o in ords(p)]} for p in PS]))])
big('xstore','a link between two mapped classes',"Class t::P { k: Integer[1]; }\nClass t::W { w: Integer[1]; wn: String[1]; }\nAssociation t::PW { p: t::P[*]; w: t::W[0..1]; }\n","  *t::P[p]: Pure { ~src s::Person +j: Integer[1]: $src.id, k: $src.id }\n  *t::W[w]: Pure { ~src s::Person ~filter $src.st == 'O' w: $src.id, wn: $src.first }\n  t::PW: XStore { p[w, p]: $this.w == $that.j, w[p, w]: $this.j == $that.w }\n",
 [('t',KV.replace('$x.v','$x.w.wn'),('rows',[(p[0],p[1] if p[4]=='O' else None) for p in PS])),('g',G('k,w{wn}'),('json',[{'k':p[0],'w':{'wn':p[1]} if p[4]=='O' else None} for p in PS]))])
C='5 the rest'
def rest(i,show,cls,maps,qs): L.append((C,i,show,cls,maps,qs))
rest('checked','a checked fetch: broken rules reported',"Class t::P [ short: $this.v->length() < 3 ] { k: Integer[1]; v: String[1]; }\n","  *t::P: Pure { ~src s::Person k: $src.id, v: $src.first }\n",[('g',"t::P.all()->graphFetchChecked(#{t::P{k,v}}#)->serialize(#{t::P{k,v}}#)",('see',"\"id\":\"short\""))])
rest('checkedchild',"the same for a child's rules","Class t::P { k: Integer[1]; os: t::O[*]; }\nClass t::O [ few: $this.q < 3 ] { it: String[1]; q: Integer[1]; }\n","  *t::P: Pure { ~src s::Person k: $src.id, os: $src.orders }\n  *t::O: Pure { ~src s::Order it: $src.item, q: $src.qty }\n",[('g',"t::P.all()->graphFetchChecked(#{t::P{k,os{it,q}}}#)->serialize(#{t::P{k,os{it,q}}}#)",('see',"\"id\":\"few\""))])
two=lambda p:[o[1] for o in ords(p)]+([firm(p)[0]] if firm(p) else [])
rest('lines','a list of objects filled by several lines',"Class t::P { k: Integer[1]; os: t::O[*]; }\nClass t::O { it: String[1]; }\n","  *t::P: Pure { ~src s::Person k: $src.id, os[o1]: $src.orders, os[o2]: $src.firm }\n  *t::O: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(o1, o2) }\n  t::O[o1]: Pure { ~src s::Order it: $src.item }\n  t::O[o2]: Pure { ~src s::Firm it: $src.name }\n",[('t',KV.replace('$x.v','$x.os.it'),('rows',[(p[0],v) for p in PS for v in (two(p) or [None])])),('g',G('k,os{it}'),('json',[{'k':p[0],'os':[{'it':v} for v in two(p)]} for p in PS]))])
rest('explode','one object a list item (v*)',"Class t::P { k: Integer[1]; v: String[1]; }\n","  *t::P: Pure { ~src s::Person k*: $src.orders.id, v*: $src.orders.item }\n",[('t',KV,('rows',[(i,o[1]) for i,o in O.items()])),('g',G('k,v'),('json',[{'k':i,'v':o[1]} for i,o in O.items()]))])
rest('merge','two objects merged into one',"Class t::P { k: Integer[1]; v: String[0..1]; w: String[0..1]; }\n","  *t::P: Operation { meta::pure::router::operations::merge_OperationSetImplementation_1__SetImplementation_MANY_([a, b], {a: s::Person[1], b: s::Person[1] | $a.id == $b.id}) }\n  t::P[a]: Pure { ~src s::Person k: $src.id, v: $src.first }\n  t::P[b]: Pure { ~src s::Person w: $src.last }\n",[('t',KV,('rows',[(p[0],p[1]) for p in PS])),('g',G('k,v,w'),('json',[{'k':p[0],'v':p[1],'w':p[2]} for p in PS]))])
D='6 what no line says'
def more(i,show,cls,maps,qs): L.append((D,i,show,cls,maps,qs))
more('unlined',"a property with no line: the source's of the same name","Class t::P { k: Integer[1]; first: String[1]; age: Integer[0..1]; }\n","  *t::P: Pure { ~src s::Person k: $src.id }\n",[('t',"t::P.all()->project([x|$x.k, x|$x.first, x|$x.age],['k','f','a'])->sort(['k'])",('rows',[(p[0],p[1],p[3]) for p in PS])),('g',G('k,first,age'),('json',[{'k':p[0],'first':p[1],'age':p[3]} for p in PS]))])
more('unlinedchild',"the same in a list's objects","Class t::P { k: Integer[1]; o: t::O[*]; }\nClass t::O { i: Integer[1]; item: String[1]; }\n","  *t::P: Pure { ~src s::Person k: $src.id, o: $src.orders }\n  *t::O: Pure { ~src s::Order i: $src.id }\n",[('t',KV.replace('$x.v','$x.o.item'),('rows',[(p[0],v) for p in PS for v in ([o[1] for o in ords(p)] or [None])])),('g',G('k,o{i,item}'),('json',[{'k':p[0],'o':[{'i':o[0],'item':o[1]} for o in ords(p)]} for p in PS]))])
more('handed','an object handed on, its class not mapped',"Class t::P { k: Integer[1]; f: s::Firm[0..1]; }\n","  *t::P: Pure { ~src s::Person k: $src.id, f: $src.firm }\n",[('t',KV.replace('$x.v','$x.f.name'),('rows',[(p[0],firm(p)[0] if firm(p) else None) for p in PS])),('g',G('k,f{name,city}'),('json',[{'k':p[0],'f':{'name':firm(p)[0],'city':firm(p)[1]} if firm(p) else None} for p in PS]))])
more('handedlist','a list handed on',"Class t::P { k: Integer[1]; os: s::Order[*]; }\n","  *t::P: Pure { ~src s::Person k: $src.id, os: $src.orders }\n",[('t',KV.replace('$x.v','$x.os.item'),('rows',[(p[0],v) for p in PS for v in ([o[1] for o in ords(p)] or [None])])),('g',G('k,os{id,item}'),('json',[{'k':p[0],'os':[{'id':o[0],'item':o[1]} for o in ords(p)]} for p in PS]))])
out=[]; exp={}
for g,i,show,cls,maps,qs in L:
    for s in 'TJ':
        m=i+s
        if s=='T': out.append(f'@@seed {m}\n{SEED}')
        funcs=''.join(l+'\n' for l in cls.split('\n') if l.startswith('function')); cl=''.join(l+'\n' for l in cls.split('\n') if l and not l.startswith('function'))
        out.append(f"@@model {m}\n###Pure\n{SCLS}{cl}{funcs}{DB}###Mapping\nMapping t::M\n(\n{REL if s=='T' else ''}{maps})\n{CON}{RUN[s]}")
        for n,(k,q,e) in enumerate(qs): out.append(f"@@q {m} {k}{n} t::RT\n{q}\n"); exp[f'{m}/{k}{n}']=(g,i,show,s,k,e)
# over tables a sum and a column of joined text are null for nothing, as legend-engine's SQL has them (docs/UPSTREAM_FINDINGS.md, F82)
for i, none in (('sum', 0), ('joined', '')):
    for q in [q for q in exp if q.startswith(i + 'T/') and q != 'joinedT/g1']:
        g, i2, show, src, k, (how, rows) = exp[q]
        null = lambda v: None if v == none else v
        exp[q] = (g, i2, show, src, k, (how, [tuple(map(null, r)) if how == 'rows' else {n: null(v) for n, v in r.items()} for r in rows]))
open(P+'features.q','w').write(''.join(out)); json.dump(exp,open(P+'features.json','w')); print(len(L),'features,',len(exp),'questions')
