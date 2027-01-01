What only a mapping in Pure does: each shape asked of lite.
@@model NewItsClassMapped
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::O(n = $src.first) } *ask::O: Pure { ~src ask::O n: $src.n } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewItsClassMapped fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model NewItsClassNotMapped
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::O(n = $src.first) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewItsClassNotMapped fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model NewItsClassMappedFromAnother
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; } Class ask::Raw { r: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::Raw(r = $src.first) } *ask::O: Pure { ~src ask::Raw n: $src.r + '!' } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewItsClassMappedFromAnother fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model NewOnlyForSome
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: if($src.age->isEmpty(), |[], |^ask::O(n = $src.first)) } *ask::O: Pure { ~src ask::O n: $src.n } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewOnlyForSome fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model NewAListOfThem
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; l: ask::O[*]; } Class ask::O { n: String[1]; q: Integer[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, l: $src.orders->map(x|^ask::O(n = $x.item, q = $x.qty * 2)) } *ask::O: Pure { ~src ask::O n: $src.n, q: $src.q } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewAListOfThem fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, l{n, q}}}#)->serialize(#{ask::T{k, l{n, q}}}#)
@@model NewAListWrittenOut
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; l: ask::O[*]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, l: [^ask::O(n = $src.first), ^ask::O(n = $src.last)] } *ask::O: Pure { ~src ask::O n: $src.n } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewAListWrittenOut fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, l{n}}}#)->serialize(#{ask::T{k, l{n}}}#)
@@model NewInsideANew
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; in: ask::I[1]; } Class ask::I { v: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::O(n = $src.first, in = ^ask::I(v = $src.last)) } *ask::O: Pure { ~src ask::O n: $src.n, in: $src.in } *ask::I: Pure { ~src ask::I v: $src.v } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewInsideANew fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n, in{v}}}}#)->serialize(#{ask::T{k, o{n, in{v}}}}#)
@@model NewHoldsASourceObject
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; f: ask::F[0..1]; } Class ask::F { nm: String[1]; } Class ask::Mid { n: String[1]; f: ask::SF[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::Mid(n = $src.first, f = $src.firm) } *ask::O: Pure { ~src ask::Mid n: $src.n, f: $src.f } *ask::F: Pure { ~src ask::SF nm: $src.name } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewHoldsASourceObject fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n, f{nm}}}}#)->serialize(#{ask::T{k, o{n, f{nm}}}}#)
@@model NewByAFunction
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; }
function ask::mk(s: ask::S[1]): ask::O[1] { ^ask::O(n = $s.first + ' ' + $s.last) }
###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ask::mk($src) } *ask::O: Pure { ~src ask::O n: $src.n } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewByAFunction fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model NewACopyChanged
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; f: ask::F[0..1]; } Class ask::F { nm: String[1]; c: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, f: $src.firm->map(x|^$x(city = 'moved')) } *ask::F: Pure { ~src ask::SF nm: $src.name, c: $src.city } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewACopyChanged fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, f{nm, c}}}#)->serialize(#{ask::T{k, f{nm, c}}}#)
@@model NewReadAtOnce
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[1]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: ^ask::O(n = $src.first).n } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewReadAtOnce fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model NewAsTheSetSource
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; os: ask::O[*]; } Class ask::O { n: String[1]; q: Integer[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, os: $src.orders } *ask::O: Pure { ~src ask::SO n: ^ask::SO(id = 0, item = $src.item + '?', qty = 1).item, q: $src.qty } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewAsTheSetSource fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, os{n, q}}}#)->serialize(#{ask::T{k, os{n, q}}}#)
@@model FnOfTheSource
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }
function ask::label(s: ask::S[1]): String[1] { $s.first + ' (' + $s.orders->size()->toString() + ')' }
###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: ask::label($src) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q FnOfTheSource fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model FnOfSeveralStatements
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }
function ask::label2(s: ask::S[1]): String[1] { let n = $s.orders->size(); let w = if($n > 1, |'many', |'few'); $s.first + ':' + $w; }
###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: ask::label2($src) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q FnOfSeveralStatements fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model FnThatCallsItself
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: Integer[0..1]; }
function ask::fact(n: Integer[1]): Integer[1] { if($n <= 1, |1, |$n * ask::fact($n - 1)) }
###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: ask::fact($src.id) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q FnThatCallsItself fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model FnGivenAFunction
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }
function ask::twice(f: Function<{String[1]->String[1]}>[1], s: String[1]): String[1] { $f->eval($f->eval($s)) }
###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: ask::twice({x: String[1]|$x + '!'}, $src.first) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q FnGivenAFunction fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model Fold
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: Integer[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: $src.orders->fold({o, a|$a + $o.qty}, 0) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q Fold fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model MatchAValue
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: $src.age->match([a: Integer[1]|if($a > 18, |'adult', |'minor'), a: Integer[0]|'unknown']) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q MatchAValue fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model AMapLookedUp
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: newMap([pair('Ann', 'A'), pair('Bob', 'B')])->get($src.first) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q AMapLookedUp fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model SortedFirstOfAList
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: $src.orders->sortBy(o|$o.qty)->first().item } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q SortedFirstOfAList fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model AListFilteredAndJoined
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: $src.orders->filter(o|$o.qty > 1)->map(o|$o.item)->joinStrings('+') } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q AListFilteredAndJoined fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model AListAtAPlace
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: if($src.orders->size() > 1, |$src.orders->at(1).item, |[]) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q AListAtAPlace fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model AListMadeUniqueAndSorted
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; vs: String[*]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, vs: $src.tags->concatenate($src.tags)->removeDuplicates()->sort()->reverse() } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q AListMadeUniqueAndSorted fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, vs}}#)->serialize(#{ask::T{k, vs}}#)
@@model TextSplitAndFormat
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: format('%s-%d', [$src.first->toUpper()->substring(0, 2), $src.id]) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q TextSplitAndFormat fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model ADateWorkedOn
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: StrictDate[0..1]; y: Integer[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: $src.joined->adjust(1, DurationUnit.MONTHS)->cast(@StrictDate), y: $src.joined->year() } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q ADateWorkedOn fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v, y}}#)->serialize(#{ask::T{k, v, y}}#)
@@model AnEnumerationToTextAndBack
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[1]; e: ask::Kind[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: $src.kind->toString(), e: extractEnumValue(ask::Kind, if($src.id == 1, |'GUEST', |'STAFF')) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q AnEnumerationToTextAndBack fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v, e}}#)->serialize(#{ask::T{k, v, e}}#)
@@model ObjectWithNoLine
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { id: Integer[1]; firm: ask::SF[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S id: $src.id } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q ObjectWithNoLine fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{id, firm{name}}}#)->serialize(#{ask::T{id, firm{name}}}#)
@@model ObjectHandedOnItsClassNotMapped
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; f: ask::SF[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, f: $src.firm } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q ObjectHandedOnItsClassNotMapped fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, f{name}}}#)->serialize(#{ask::T{k, f{name}}}#)
@@model ObjectsChosenByAFilter
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; os: ask::O[*]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, os: $src.orders->filter(o|$o.qty > 1) } *ask::O: Pure { ~src ask::SO n: $src.item } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q ObjectsChosenByAFilter fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, os{n}}}#)->serialize(#{ask::T{k, os{n}}}#)
@@model ObjectChosenByAnIf
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: if($src.id == 1, |$src.orders->at(0), |$src.orders->filter(x|$x.qty > 20)->first()) } *ask::O: Pure { ~src ask::SO n: $src.item } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q ObjectChosenByAnIf fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model ObjectsSortedAndCut
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; os: ask::O[*]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, os: $src.orders->sortBy(o|$o.item)->take(1) } *ask::O: Pure { ~src ask::SO n: $src.item } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q ObjectsSortedAndCut fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, os{n}}}#)->serialize(#{ask::T{k, os{n}}}#)
@@model ObjectsFromAFunction
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; os: ask::O[*]; } Class ask::O { n: String[1]; }
function ask::big(s: ask::S[1]): ask::SO[*] { $s.orders->filter(o|$o.qty > 1) }
###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, os: ask::big($src) } *ask::O: Pure { ~src ask::SO n: $src.item } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q ObjectsFromAFunction fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, os{n}}}#)->serialize(#{ask::T{k, os{n}}}#)
@@model NewValueComputed
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::O(n = $src.first + ' ' + $src.last) } *ask::O: Pure { ~src ask::O n: $src.n } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewValueComputed fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model NewValueConstant
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::O(n = 'fixed') } *ask::O: Pure { ~src ask::O n: $src.n } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewValueConstant fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model NewValueByAFunction
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::O(n = $src.first->toUpper()) } *ask::O: Pure { ~src ask::O n: $src.n } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewValueByAFunction fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model NewValueANumberWorkedOut
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { q: Integer[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::O(q = $src.id * 10 + $src.orders->size()) } *ask::O: Pure { ~src ask::O q: $src.q } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewValueANumberWorkedOut fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{q}}}#)->serialize(#{ask::T{k, o{q}}}#)
@@model NewThenItsSetWorksOnIt
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::O(n = $src.last) } *ask::O: Pure { ~src ask::O n: $src.n + '?' } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewThenItsSetWorksOnIt fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model NewWithAListInside
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; its: ask::I[*]; } Class ask::I { v: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::O(n = $src.first, its = $src.orders->map(x|^ask::I(v = $x.item))) } *ask::O: Pure { ~src ask::O n: $src.n, its: $src.its } *ask::I: Pure { ~src ask::I v: $src.v } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewWithAListInside fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n, its{v}}}}#)->serialize(#{ask::T{k, o{n, its{v}}}}#)
@@model NewOfASubclass
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; o: ask::O[0..1]; } Class ask::O { n: String[1]; } Class ask::Big extends ask::O { more: String[1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, o: ^ask::Big(n = $src.first, more = $src.last) } *ask::O: Pure { ~src ask::O n: $src.n } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q NewOfASubclass fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, o{n}}}#)->serialize(#{ask::T{k, o{n}}}#)
@@model LetInsideALambda
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: $src.orders->map(o|let d = $o.qty * 2; $o.item + ':' + $d->toString();)->joinStrings(',') } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q LetInsideALambda fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model AnIfBetweenTwoFunctions
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }
function ask::young(s: ask::S[1]): String[1] { 'no age: ' + $s.first } function ask::old(s: ask::S[1]): String[1] { $s.first + ' is ' + $s.age->toOne()->toString() }
###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: if($src.age->isEmpty(), |ask::young($src), |ask::old($src)) } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q AnIfBetweenTwoFunctions fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
@@model AValueThroughTwoObjects
###Pure
Enum ask::Kind { STAFF, GUEST }
Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; kind: ask::Kind[1]; joined: StrictDate[1]; tags: String[*]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; }
Class ask::T { k: Integer[1]; v: String[0..1]; }

###Mapping
Mapping ask::M ( *ask::T: Pure { ~src ask::S k: $src.id, v: $src.firm->map(f|$f.name + ' in ' + $f.city)->first() } )
###Relational
Database ask::DB ()
###Connection
RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
###Runtime
Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","age":30,"kind":"STAFF","joined":"2020-01-15","tags":["x","y"],"firm":{"name":"Acme","city":"Rome"},"orders":[{"id":11,"item":"pen","qty":2},{"id":12,"item":"ink","qty":1}]},{"id":2,"first":"Bob","last":"Ray","kind":"GUEST","joined":"2021-06-30","tags":[],"orders":[]},{"id":3,"first":"Cy","last":"Fox","age":12,"kind":"STAFF","joined":"2019-03-01","tags":["z"],"firm":{"name":"Bolt","city":"Oslo"},"orders":[{"id":31,"item":"cup","qty":30}]}]'; } }# ] ]; }
@@q AValueThroughTwoObjects fetch ask::RT
ask::T.all()->graphFetch(#{ask::T{k, v}}#)->serialize(#{ask::T{k, v}}#)
