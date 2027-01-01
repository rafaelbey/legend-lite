@@seed col
D|1|a|{"id":1,"first":"Ann","last":"Lee","age":30,"tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]}|{"name":"Zed","city":"Bonn"}|7
D|2|null|{"id":2,"first":"Bob","last":"Ray","tags":[],"firm":{"name":"Bolt","city":"Oslo"},"orders":[]}|null|8
D|3|c|{"id":3,"first":"Cy","last":"Fox","age":12,"orders":[{"id":13,"item":"cup","qty":30}]}|{"name":"Yak","city":"Nice"}|null
D|4|d|null|{"name":"Xen","city":"Kiel"}|7
E|7|{"name":"Seven","city":"Lyon"}
E|8|null
F|1|{"id":1,"first":"Ann","last":"Lee","orders":[{"id":11,"item":"pen","qty":2}]}
@@model col
###Pure
Class s::Person { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; tags: String[*]; firm: s::Firm[0..1]; orders: s::Order[*]; full() {$this.first + ' ' + $this.last}: String[1]; }
Class s::Firm { name: String[1]; city: String[1]; }
Class s::Order { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class s::Row { id: Integer[1]; note: String[0..1]; doc: s::Person[0..1]; other: s::Firm[0..1]; more: s::More[0..1]; }
Class s::More { k: Integer[1]; at: s::Firm[0..1]; }
Class s::Bare { doc: s::Person[0..1]; }
Class t::Beside { k: Integer[1]; n: String[0..1]; v: String[0..1]; a: Integer[0..1]; }
Class t::Whole { k: Integer[1]; p: t::Pers[0..1]; }
Class t::Pers { fn: String[1]; c: String[0..1]; os: t::Ord[*]; ts: String[*]; }
Class t::Ord { it: String[1]; q: Integer[1]; }
Class t::Two { k: Integer[1]; a: String[0..1]; b: String[0..1]; fa: t::Fi[0..1]; fb: t::Fi[0..1]; }
Class t::Fi { nm: String[1]; }
Class t::Joined { k: Integer[1]; v: String[0..1]; f: t::Fi[0..1]; }
Class t::Kept { k: Integer[1]; v: String[1]; }
Class t::Lists { k: Integer[1]; n: Integer[1]; s: Integer[1]; e: Boolean[1]; i: String[1]; }
Class t::Up { a: Integer[1]; b: String[0..1]; f: t::UpFi[0..1]; }
Class t::UpFi { x: String[1]; }
Class t::Mid { k: Integer[1]; v: String[0..1]; fi: t::Fi[0..1]; }
Class t::Root { fn: String[1]; os: t::Ord[*]; }
Class t::BareP { v: String[0..1]; }
Class t::BareO { os: t::Ord[*]; }
###ExternalFormat
Binding s::Json { contentType: 'application/json'; modelIncludes: [ s ]; }
###Relational
Database t::DB
(
  Table D (ID INTEGER PRIMARY KEY, NOTE VARCHAR(20), DOC SEMISTRUCTURED, DOC2 SEMISTRUCTURED, EK INTEGER)
  Table E (K INTEGER PRIMARY KEY, DOC SEMISTRUCTURED)
  Table F (N INTEGER, DOC SEMISTRUCTURED)
  Join DE (D.EK = E.K)
)
###Mapping
Mapping t::M
(
  *s::Row[sr]: Relational { ~mainTable [t::DB]D id: [t::DB]D.ID, note: [t::DB]D.NOTE, doc: Binding s::Json : [t::DB]D.DOC, other: Binding s::Json : [t::DB]D.DOC2, more[sm]: [t::DB]@DE }
  *s::More[sm]: Relational { ~mainTable [t::DB]E k: [t::DB]E.K, at: Binding s::Json : [t::DB]E.DOC }
  *s::Bare[sb]: Relational { ~mainTable [t::DB]F doc: Binding s::Json : [t::DB]F.DOC }
  *t::Beside: Pure { ~src s::Row k: $src.id, n: $src.note, v: $src.doc.first, a: $src.doc.age }
  *t::Whole: Pure { ~src s::Row k: $src.id, p: $src.doc }
  *t::Pers: Pure { ~src s::Person fn: $src.first, c: $src.firm.city, os: $src.orders, ts: $src.tags }
  *t::Ord: Pure { ~src s::Order it: $src.item, q: $src.qty }
  *t::Two: Pure { ~src s::Row k: $src.id, a: $src.doc.firm.name, b: $src.other.name, fa: $src.doc.firm, fb: $src.other }
  *t::Fi: Pure { ~src s::Firm nm: $src.name }
  *t::Joined: Pure { ~src s::Row k: $src.id, v: $src.more.at.name, f: $src.more.at }
  *t::Kept: Pure { ~src s::Row ~filter $src.doc.age > 20 k: $src.id, v: $src.doc.first->toOne() }
  *t::Lists: Pure { ~src s::Row k: $src.id, n: $src.doc.orders->size(), s: $src.doc.orders.qty->sum(), e: $src.doc.orders->exists(o|$o.qty > 1), i: $src.doc.orders.item->joinStrings(',') }
  *t::Mid: Pure { ~src s::Row k: $src.id, v: $src.doc.first, fi: $src.doc.firm }
  *t::Up: Pure { ~src t::Mid a: $src.k, b: $src.v, f: $src.fi }
  *t::UpFi: Pure { ~src t::Fi x: $src.nm }
  *t::BareP: Pure { ~src s::Bare v: $src.doc.first }
  *t::BareO: Pure { ~src s::Bare os: $src.doc.orders }
)
###Connection
RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
@@q col beside_t t::RT
t::Beside.all()->project([x|$x.k, x|$x.n, x|$x.v, x|$x.a],['k','n','v','a'])->sort(['k'])
@@q col beside_g t::RT
t::Beside.all()->graphFetch(#{t::Beside{k,n,v,a}}#)->serialize(#{t::Beside{k,n,v,a}}#)
@@q col beside_f t::RT
t::Beside.all()->filter(x|$x.v == 'Cy' || ($x.n == 'a'))->project([x|$x.k, x|$x.v],['k','v'])->sort(['k'])
@@q col whole_t t::RT
t::Whole.all()->project([x|$x.k, x|$x.p.fn, x|$x.p.c],['k','fn','c'])->sort(['k'])
@@q col whole_g t::RT
t::Whole.all()->graphFetch(#{t::Whole{k,p{fn,c,os{it,q},ts}}}#)->serialize(#{t::Whole{k,p{fn,c,os{it,q},ts}}}#)
@@q col whole_os t::RT
t::Whole.all()->project([x|$x.k, x|$x.p.os.it],['k','it'])->sort(['k','it'])
@@q col whole_e t::RT
t::Whole.all()->filter(x|$x.p.os->exists(o|$o.q > 1))->project([x|$x.k],['k'])->sort(['k'])
@@q col whole_n t::RT
t::Whole.all()->project([x|$x.k, x|$x.p.os->size()],['k','n'])->sort(['k'])
@@q col two_t t::RT
t::Two.all()->project([x|$x.k, x|$x.a, x|$x.b, x|$x.fa.nm, x|$x.fb.nm],['k','a','b','fa','fb'])->sort(['k'])
@@q col two_g t::RT
t::Two.all()->graphFetch(#{t::Two{k,a,b,fa{nm},fb{nm}}}#)->serialize(#{t::Two{k,a,b,fa{nm},fb{nm}}}#)
@@q col joined_t t::RT
t::Joined.all()->project([x|$x.k, x|$x.v, x|$x.f.nm],['k','v','f'])->sort(['k'])
@@q col joined_g t::RT
t::Joined.all()->graphFetch(#{t::Joined{k,v,f{nm}}}#)->serialize(#{t::Joined{k,v,f{nm}}}#)
@@q col kept_t t::RT
t::Kept.all()->project([x|$x.k, x|$x.v],['k','v'])->sort(['k'])
@@q col kept_g t::RT
t::Kept.all()->graphFetch(#{t::Kept{k,v}}#)->serialize(#{t::Kept{k,v}}#)
@@q col lists_t t::RT
t::Lists.all()->project([x|$x.k, x|$x.n, x|$x.s, x|$x.e, x|$x.i],['k','n','s','e','i'])->sort(['k'])
@@q col lists_g t::RT
t::Lists.all()->graphFetch(#{t::Lists{k,n,s,e,i}}#)->serialize(#{t::Lists{k,n,s,e,i}}#)
@@q col up_t t::RT
t::Up.all()->project([x|$x.a, x|$x.b, x|$x.f.x],['a','b','x'])->sort(['a'])
@@q col up_g t::RT
t::Up.all()->graphFetch(#{t::Up{a,b,f{x}}}#)->serialize(#{t::Up{a,b,f{x}}}#)
@@q col bare_t t::RT
t::BareP.all()->project([x|$x.v],['v'])
@@q col bare_g t::RT
t::BareO.all()->graphFetch(#{t::BareO{os{it}}}#)->serialize(#{t::BareO{os{it}}}#)
@@q col straight_t t::RT
s::Row.all()->project([x|$x.id, x|$x.doc.first, x|$x.doc.firm.name, x|$x.other.name],['id','f','n','o'])->sort(['id'])
