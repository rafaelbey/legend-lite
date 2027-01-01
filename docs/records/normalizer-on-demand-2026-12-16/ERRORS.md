# Spike 1: where each error of the expansion goes (2026-12-16)

The design (`docs/designs/2026-12-16-normalizer-on-demand.md`) says the expansion raises no model error. This page lists
every error the expansion raises on `main` at `5947f98e` and where it goes in step 1.

The expansion is `MappingNormalizer.normalizeMapping` and what it calls: the class, association and aggregate
synthesis, `JoinChainEmission`, `RelOpTranslator`, `UnionSynthesis`, `XStorePureEnds`, `ViewRelation`,
`GroupBySynthesis`, `ModelJoinNesting`, `RelationReads`. Already eager, and unchanged: the pre-pass
(`MappingPrePass`, `MappingValidation`, `MappingClosures`, `ImplicitInheritance`), `StoreSubstitutionRewrite`,
`LiftedViews`, and the clean-sheet door's bindings (`MappingNormalizer` 551, 583, 605, 659, 665, 671).

legend-engine's answers come from 4.145.0's compile through `//tools/engine-runner:testable`, on the probe models in
[probes/](probes/).

## Into the record: name checks (21)

They are checked before anything is expanded, on every route, as today, now without the expansion.
- Unknown class: `MappingNormalizer` 875, 1589, 2123; `JoinChainEmission` 191.
- Unknown set id: `MappingNormalizer` 2202.
- Unknown filter: `MappingNormalizer` 2284, 2314; `JoinChainEmission` 947; `ViewRelation` 148.
- Unknown enumeration mapping, or a value its enumeration lacks: `MappingNormalizer` 2457, 2478.
- Unknown association, or an XStore line matching neither end: `AssociationSynthesis` 415; `MappingNormalizer` 1000;
  `XStorePureEnds` 189.
- Unknown join: `AssociationSynthesis` 598, 641; `JoinChainEmission` 356, 533; `UnionSynthesis` 854. legend-engine
  refuses too: "Can't find join".
- Unknown main table: `JoinChainEmission` 995.
- An M2M class property whose class is not mapped: `MappingNormalizer` 1224. legend-engine refuses too: "Can't find class
  mapping".
- **New: unknown column.** Today only typing the class function finds it; legend-engine refuses: "Can't find column".

## Into the record: structure checks (20)

- Cycles: `MappingNormalizer` 2238; `UnionSynthesis` 224.
- Empty or missing parts: `MappingNormalizer` 981; `XStorePureEnds` 216; `AssociationSynthesis` 422, 633;
  `MappingNormalizer` 2502.
- Kinds and ambiguity: `MappingNormalizer` 858, 882, 2131, 2208, 2227, 2445; `JoinChainEmission` 197.
- The main table's inference (legend-engine's own `CompileKind` errors): `MappingNormalizer` 1430, 1454, 1460.
- A self-join with no `{target}`: `MappingNormalizer` 2702. legend-engine refuses too: "The system can only find one
  table in the join".
- `{target}` outside a join: `RelOpTranslator` 240.
- One check where lite is stricter than legend-engine (legend-engine compiles it), kept as today: a union member set of
  an unrelated class (`UnionSynthesis` 459).

## To plan time: lite's gaps, today raised as model errors (13)

These become "lite cannot run this yet" (`NotImplementedException`), raised when a query needs the shape. A model with
one of them stops failing every compile.
- An M2M class mapping with no `~src` (`MappingNormalizer` 1150). legend-engine compiles it; the code's own comment
  says so.
- What its own text calls a roadmap feature: an M2M explosion and an M2M enumeration transformer (`MappingNormalizer`
  1185, 1195). legend-engine compiles both (probes `m2m-explosion.pure`, `m2m-enum-transform.pure`, run after step 1a).
- Shapes the translation cannot write:
  - an unhandled source value (`MappingNormalizer` 2494);
  - a join navigation inside a join condition, or one with no pipeline (`MappingNormalizer` 2731; `RelOpTranslator`
    95, 630);
  - an unsupported SQL type or literal (`RelOpTranslator` 192, 690);
  - a property routed under two owners (`UnionSynthesis` 267).
- A column reached by two join paths (`RelOpTranslator` 209). It depends on the expansion's own slots; it goes to plan
  time unless a corpus test shows legend-engine refuses it at compile.
- An expression reading a table it never joins (`RelOpTranslator` 110, 232). legend-engine compiles such a model (the
  probe [expression-unjoined-table.pure](probes/expression-unjoined-table.pure)), so it is a gap of lite's, not a
  stricter check. The view lift (E.5) keeps its own error for the same shape in a view.

## Gaps already "not supported yet" (about 45)

They stay so, raised at plan time. Today a class mapping's gap fails no compile already: it poisons the class. **An
association mapping's gap fails a strict compile today**, and stops doing so:
- `AssociationSynthesis` 410, 432, 666;
- the XStore and ModelJoin association arms (`MappingNormalizer` 1028, 1074, 1083; `XStorePureEnds` 164, 227;
  `ModelJoinNesting`).

## Bugs (13)

They stay internal errors (`IllegalStateException`), never model errors: the F7.8 "never fired" assertions and their
kind.

One is raised as a model error today. `AssociationSynthesis` 690 says a multi-hop association "should have been handled
by per-end injection", which is a bug, not a model error.

## Found in step 1, beyond the census

- Into the record:
  - every join of an association mapping's every line (legend-engine binds each one; the predicate reads the first
    line's alone), and the columns of `~groupBy`, `~primaryKey` and a navigation's terminal (the audit of PR #323, M2
    and M3: they were checked only by typing the class function, or, a primary key's, never);
  - an M2M binding naming no property of its class (`M2mRouteGuards.m2mBindingKey`), a name check;
  - an undeclared association on an XStore or ModelJoin association mapping. It fell through the kind dispatch to
    "Association mapping kind Cross/ModelJoin not supported" (`AssociationSynthesis` 404-412). The record refuses it for
    every kind, before the dispatch, in the pre-pass's words for a Relational one: "Can't find association".
- To plan time: an M2M local property (`+p`) colliding with a declared one (`M2mRouteGuards.localField`).
  legend-engine 4.145.0 compiles it (the engine runner, 2026-12-16).
- Kept a model error, though legend-engine compiles one of its shapes: "targets unmapped class" (`MappingNormalizer`
  1224, now the record's). legend-engine compiles a passthrough of the property's own class (`firm: $src.firm`, probe
  `m2m-passthrough.pure`) and refuses a value of another type (`inner: $src`, "Can't find class mapping", probe
  `m2m-unmapped-target.pure`). Telling the two apart needs the value's type, which step 2 checks in place; until then
  the record refuses both, as `main` did. Register row `m2m-passthrough-refused-at-build` records the difference (the
  user, 2026-12-16).
- Gaps now, no longer model errors (the audits of PR #323, M1, 2026-12-17):
  - `MappingNormalizer.determineTargetTable`, a join landing on no table but its source. A declared join that names
    one table and no `{target}`, none, or more than two is the database's error, as legend-engine has it
    (`HelperRelationalBuilder.processDatabaseJoinSecondPass`), refused when the database is checked
    (`ModelIntegrity.checkJoinTables`, phase F), used or not. So in a mapping only lite's view resolution leaves such a
    landing (a join between a view and the table the view reads: `JoinChainEmission.plainClassViewCond`), a gap,
    refused when a query needs it; legend-engine compiles the model. `main` refused it at compile, lite's mistake. The
    view lift keeps its model error.
  - `MappingNormalizer.mainTableDefOf`, "No ~mainTable for class": the record refuses, in legend-pure's words, a
    relational set with no main table to name or infer and no set to extend where neither legend-engine nor
    legend-pure finds a table (`MappingNormalizer.upstreamsFindNoTable`: no column read directly, outside a join
    navigation); `main` refused it at compile only where an XStore end needed it, and otherwise when a query used the
    set. A set left with none is one the record does not refuse whose table lite's inference does not find (an
    enumerated expression's column, a column written with no database, a shape the record's reading is not certain
    of), a gap. `JoinChainEmission.plainClassViewCond` asks `mainTableOrNull`
    instead of catching the error.
- Still model errors raised inside the expansion, none of them met by a strict build:
  - `ModelBuilder.viewMainTable`: a join condition naming a malformed view, in a tolerant build. A strict build stops at
    the view's lift first.
  - A walled view's error, rethrown by `LiftedViews.body` when a set reads the view, in a tolerant build.
- A bug assertion a user's text reaches, kept an internal error as the census rules for the F7.8 assertions:
  `AssociationSynthesis#1` (`injectMultiHopAssociationPMs`), an included mapping's association mapping naming an
  association the model lacks. A strict build rejects the included mapping's own error first ("Can't find
  association"): the record runs once every mapping is pre-passed. A module build walls the included mapping, then
  fails on the including one, as on `main`: now in the record, which reads the expansion's view, not in the
  expansion.

## The answers this predicts will move in step 1

- Models with one of the 13 lite gaps above, or an association gap, stop failing every compile. Their queries are
  refused instead.
- A model with an unknown column is refused on every route.
- On a model with several errors, which one a route reports first can change.

Nothing else should move. The corpus decides.
