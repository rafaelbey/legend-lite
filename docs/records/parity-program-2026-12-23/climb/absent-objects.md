# What legend-engine answers of an object that is not there

legend-engine 4.145.0, run on 2026-12-25 through `tools/engine-runner`, on H2. `S` holds `(1, x, 5)`, `(2, y, null)`, `(3, z, 5)` and
`(4, x, 9)`; `O` holds `(1, 5, p)`, `(2, null, q)` and `(5, 9, r)`: the objects 2 and 4 lead to no `o`, and 2 to no `os`. `own` and `owns` lead to a class
whose `tag` is computed (`$src.nm + '!'`), `sm` and `sms` to one whose `tag` is passed on.

| query | legend-engine |
|---|---|
| `t::T.all()->project([t\|$t.n, t\|$t.own.tag],['k','v'])` | `[[1, "r!"], [2, "!"], [3, "r!"], [4, "!"]]` |
| `t::T.all().own->project([x\|$x.i, x\|$x.tag],['a','b'])` | `[[5, "r!"], [null, "!"], [5, "r!"], [null, "!"]]` |
| `t::T.all().own->groupBy([x\|$x.tag],[agg(x\|$x.i,y\|$y->sum())],['a','b'])` | `[["!", null], ["r!", 10]]` |
| `t::T.all().own->project([x\|$x.i, x\|$x.tag],['a','b'])->sort(asc('a'))` | `[[5, "r!"], [5, "r!"], [null, "!"], [null, "!"]]` |
| `t::T.all().own->filter(x\|$x.tag->startsWith('p'))->project([x\|$x.i, x\|$x.tag],['a','b'])` | `[]` |
| `t::T.all()->project([t\|$t.n, t\|$t.owns.tag],['k','v'])` | `[[1, "p!"], [2, "!"], [3, "p!"], [4, "r!"]]` |
| `t::T.all().owns->project([x\|$x.i, x\|$x.tag],['a','b'])` | `[[1, "p!"], [null, "!"], [1, "p!"], [5, "r!"]]` |
| `t::T.all().owns->groupBy([x\|$x.tag],[agg(x\|$x.i,y\|$y->sum())],['a','b'])` | `[["!", null], ["p!", 2], ["r!", 5]]` |
| `t::T.all()->project([t\|$t.n, t\|$t.sm.tag],['k','v'])` | `[[1, "r"], [2, null], [3, "r"], [4, null]]` |
| `t::T.all().sm->groupBy([x\|$x.tag],[agg(x\|$x.i,y\|$y->sum())],['a','b'])` | `[[null, null], ["r", 10]]` |
| `t::T.all()->project([t\|$t.n, t\|$t.sms.tag],['k','v'])` | `[[1, "p"], [2, null], [3, "p"], [4, "r"]]` |
| `t::S.all()->project([t\|$t.k, t\|$t.o.nm],['k','v'])` | `[[1, "r"], [2, null], [3, "r"], [4, null]]` |
| `t::S.all()->project([t\|$t.k, t\|$t.o.nm->toOne() + '?'],['k','v'])` | `[[1, "r?"], [2, "?"], [3, "r?"], [4, "?"]]` |

The model:

```pure
###Pure
Class t::S { k: Integer[1]; name: String[1]; key: Integer[0..1]; o: t::O[0..1]; os: t::O[*]; }
Class t::O { id: Integer[1]; ref: Integer[0..1]; nm: String[1]; }
Class t::Own { i: Integer[1]; tag: String[1]; }
Class t::Same { i: Integer[1]; tag: String[1]; }
Class t::T { n: Integer[1]; label: String[1]; o: t::O[0..1]; os: t::O[*]; own: t::Own[0..1]; owns: t::Own[*]; sm: t::Same[0..1]; sms: t::Same[*]; }
###Relational
Database t::DB
(
  Table S (K INTEGER PRIMARY KEY, NAME VARCHAR(20) NOT NULL, KY INTEGER)
  Table O (ID INTEGER PRIMARY KEY, REF INTEGER, NM VARCHAR(20) NOT NULL)
  Join OS(O.REF = S.KY)
  Join SO(O.ID = S.KY)
)
###Mapping
Mapping t::Low
(
  *t::S[s]: Relational { ~mainTable [t::DB]S k: [t::DB]S.K, name: [t::DB]S.NAME, key: [t::DB]S.KY, o[o]: [t::DB]@SO, os[o]: [t::DB]@OS }
  *t::O[o]: Relational { ~mainTable [t::DB]O id: [t::DB]O.ID, ref: [t::DB]O.REF, nm: [t::DB]O.NM }
)
Mapping t::Up
(
  *t::O[ob]: Pure { ~src t::O id: $src.id, ref: $src.ref, nm: $src.nm }
  *t::Own[own]: Pure { ~src t::O i: $src.id, tag: $src.nm + '!' }
  *t::Same[sm]: Pure { ~src t::O i: $src.id, tag: $src.nm }
  *t::T[t]: Pure { ~src t::S n: $src.k, label: $src.name, o[ob]: $src.o, os[ob]: $src.os, own[own]: $src.o, owns[own]: $src.os, sm[sm]: $src.o, sms[sm]: $src.os }
)
###Connection
ModelChainConnection t::Chain { mappings: [ t::Low ]; }
RelationalDatabaseConnection t::C { store: t::DB; type: H2; specification: LocalH2 { testDataSetupSqls: ['Drop table if exists S;', 'Create Table S(K INTEGER, NAME VARCHAR(20), KY INTEGER);', 'Insert into S (K, NAME, KY) values (1, \'x\', 5);', 'Insert into S (K, NAME, KY) values (2, \'y\', null);', 'Insert into S (K, NAME, KY) values (3, \'z\', 5);', 'Insert into S (K, NAME, KY) values (4, \'x\', 9);', 'Drop table if exists O;', 'Create Table O(ID INTEGER, REF INTEGER, NM VARCHAR(20));', 'Insert into O (ID, REF, NM) values (1, 5, \'p\');', 'Insert into O (ID, REF, NM) values (2, null, \'q\');', 'Insert into O (ID, REF, NM) values (5, 9, \'r\');']; }; auth: DefaultH2; }
###Runtime
Runtime t::R { mappings: [ t::Up ]; connections: [ ModelStore: [ m: t::Chain ], t::DB: [ c: t::C ] ]; }
Runtime t::RL { mappings: [ t::Low ]; connections: [ t::DB: [ c: t::C ] ]; }
```

## An object its own set's filter leaves out

The same day, the same runner. `S` holds `(1, b)` and `(2, f)`; `T` maps `e: $src`, and the set of `E` keeps the row named
`b`:

```pure
*t::T: Pure { ~src t::Down k: $src.k, e: $src }
*t::E: Pure { ~src t::Up ~filter $src.name == 'b' id: 'own:' + $src.name }
```

| query | legend-engine |
|---|---|
| `t::T.all()->project([x\|$x.k, x\|$x.e.id], ['k', 'id'])` | `[{"k": 1, "id": "own:b"}]` |
| `t::T.all()->filter(x\|$x.e.id == 'own:f')->project([x\|$x.k], ['k'])` | `[]` |
| `t::T.all()->graphFetch(#{t::T{k,e{id}}}#)->serialize(#{t::T{k,e{id}}}#)` | `[{"k": 1, "e": {"id": "own:b"}}, {"k": 2, "e": null}]` |

## An object a line builds

The same day, the same runner. `Calls` is mapped from `Src`, whose three objects have the ids 1, 2 and 3:

```pure
*f::Calls: Pure { ~src f::Src made: ^f::Part(name = $src.id->toString()) }
```

| query | legend-engine |
|---|---|
| `f::Calls.all()->project([x\|$x.made.name], ['v'])` | fails while it plans: `Execution error at (resource:/core/store/m2m/chain.pure line:194 column:154), "Cannot cast a collection of size 0 to multiplicity [1]"` |
| `f::Calls.all()->graphFetch(#{f::Calls{made{name}}}#)->serialize(#{f::Calls{made{name}}}#)` | fails while it runs: `java.lang.ClassCastException: class _pure.internal.f.Part_Impl cannot be cast to class org.finos.legend.engine.plan.dependencies.domain.dataQuality.Constrained` |
