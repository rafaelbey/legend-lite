# A name lite invented yields to a user's own function (2026-12-18)

**Signed off:** the user, 2026-12-18: "6 - fix" (asked: "A user's own function named `ema`. Lite's version can take
the call instead of the user's; the same is true today of lite's ten other invented names on `main`. Fix that first in
its own small pull request (three lines, already probed, needs a one-page design from you), or land `ema` now with the
limit written down? Recommended: fix first."); and, after the first audit, the user, 2026-12-18: "Name fix do it"
(asked: "May I resume the name fix on pull request 352, narrowed so lite's own extra functions (like `ema`) give way
only when your model has a function of the same name?").

## The problem

Lite adds ten functions of its own to Pure's bare names, in the package `meta::legend::lite::` (`hasSameElements`,
`navigate` and the rest: `Pure.LITE_SURFACE`; `ema` is the eleventh, with PR #337). A program may call them by their
bare names.

A user's program may hold a function of the same name. Upstream ships none of them as a platform function, so in
legend-pure and legend-engine a bare call that reaches the user's function through an import is the user's.
(legend-engine's core has a `merge` of its own, in a package its programs import; lite ships no copy of it. Upstream
has no tier for the caller's own package, where lite has one; the same holds for it.) In lite it is not always:

- a bare call's candidates are the functions the caller's scope sees (its package, its imports) **and** the platform's
  functions of that name, pooled (`NameResolver.decide`: "the platform prelude JOINS the union rather than being
  shadowed"). That pooling is right for upstream's own platform names, where upstream pools too;
- between a user's function and a native that fit the call equally well, the native wins unless the two signatures are
  the same letter for letter (`InferenceKernel.resolveOverload`, the native-over-module tie-break). A closer fit
  outranks the native before any tie-break.

Shown by run (the review of PR #337, 2026-12-18): on `main` a user's `app::hasSameElements(a:Any[*], b:Any[*]):
Boolean[1] { false }` called bare answers `true`, lite's answer. With PR #337's `ema` and a user's
`app::ema(values:Number[*], alpha:Float[1]):Float[0..1]` in scope, a bare `ema([1.0, 2.0], 0.5)` is lite's native and
is refused; in a window it answers lite's fold, 9.5, where the user's function answers 10.0. A program upstream
compiles means something else in lite: the upstream-fidelity tenet's defect, with no register row.

## The rulings it rests on

The upstream-fidelity tenet (`docs/decisions/upstream-fidelity-tenet.md`): a program means what legend-pure says, and
a divergence that is not a row is a defect. This removes one; it adds no row and changes no ruling.

## The approach

**A name lite invented never joins a function the caller's scope already sees.** In `NameResolver.decide`, where the
platform's tiers are merged into a bare call whose own tiers (the package, the imports, the core group) found a
function, a tier in `meta::legend::lite::` is left out: one `if`. The `if` must tell a function from a class of the
same name. A bare call's tiers match an element of any kind, where legend-pure pools functions alone
(`function_getFunctionsForName`), and the `if` alone also gave way to a class, an enumeration, a store or a profile of
the name (the first audit's finding). So the resolver's lists of names, which held names only, also say which of their
names are functions:

- `NameUniverse`: a layer of names carries its function names, and `isFunction(name)` answers from them. A list made
  without them (a plain set of names) refuses the question, naming the name, rather than guess; every list the
  resolver reads with the platform's tiers on is made with them (the entries that took a plain set are gone, the
  second audit's S1).
- `ModelContext.isFunction(fqn)`: a compiled model's answer, for the universe a query is resolved in.
- The places that build those lists pass their function names: the library and boot layers (`Compiler`), a model's
  own elements (`NameResolver.knownFqns`), the normalizer's (`SynthesizedNames`), a query's (`Compiler.resolveNames`),
  the PCT runner's (`ChannelB`) and the prelude generator's.

The resolution is otherwise as it was: no new tier, and no new rule of precedence. What it means for a call:

- a bare call with no function of that name in scope is lite's, as today;
- a bare call with a function of that name in scope is that function, whatever its signature: if its signature does
  not fit the call, that is the type error upstream gives;
- a bare call beside a class, an enumeration, a store or a profile of that name, and no function of it, is lite's, as
  today;
- lite's function is still reachable from such a scope by its full name (`meta::legend::lite::hasSameElements(...)`);
- an import of lite's own package (`import meta::legend::lite::*;`) makes lite's function one of the scope's own: it
  and the user's function are then both candidates and their signatures pick (a tie goes to lite's native, as for any
  native), as today;
- upstream's own platform names pool as they do today (upstream pools them).

## What it will not do

- Change the native-over-module tie-break (it stays for upstream's names, where a module copy of a platform function
  ties with its native).
- Rename any of lite's functions.
- Change any program that holds no function named as one of lite's: only a program that both declares (or imports) a
  function with one of lite's names and calls that name bare changes, and it changes to upstream's meaning.
- Call a user's function in the root package bare. Upstream adds Root to every bare call's packages; lite has never
  called a root-package function bare (a difference older than this page, so lite's function keeps a bare call a
  user's root-package function of its name would take upstream). A follow-up of its own: lite calls such a function
  bare as upstream does, or the difference gets a register row, on the user's word.

## The proof

- `compiler/LiteNamesYieldTest`, run on DuckDB, where the user's function answers `false` for two lists lite's answers
  `true` for: the user's own package under two signatures that fit the call as well as lite's does (lite's answer
  before) and one that fits it better (the user's before too, kept so); through an import (a case upstream
  compiles as written, as is the class beside an imported function, below; lite's before); a signature that does not fit (a compile error naming the user's function,
  never lite's answer); lite's by its full name from the same scope; a scope with no such function (lite's, as before);
  a class, an enumeration, a store and a profile of the name (lite's, as before); and a class of the name beside an
  imported function of it (the function's).
- The same cases for `ema`, with PR #337.
- The draft PR's CI: the corpus, the PCT suites and the stress suites, which hold every program that could depend on
  the pooling. One answer moves, for the better: the reference lane's
  `meta::relational::functions::pureToSqlQuery::mergeSQLQueryData_...`, whose body calls its own package's `merge`
  bare (`pureToSQLQuery.pure`), which lite's `merge` took before, now compiles (the lane re-blessed, with its
  `docs/gates/log/` entry).

## Tier and landing

Tier 2 (`core/`, `docs/designs/`). Two PRs: #352, the fix, its test, this page, the re-blessed reference lane with its
gates log entry, and the parser sweep's counts for the new test; then #361, its second audit's findings. Nothing but
the per-push lanes is needed. PR #337 (`ema`) lands after #352, with the same cases for `ema`.

**Amended (2026-12-19), by PR #352's follow-up after its second audit, on the user's word of 2026-12-18 ("Name fix do
it", which approved the narrowing to functions this records):** the approach above now says what was added (the
function names in the resolver's lists, `ModelContext.isFunction`, and the refusal of a list made without them), where
it said "One `if`" and "No new mechanism" (the audit's S2); the entries that took a plain set of names are removed and
their callers pass function names (S1); and the cases upstream compiles as written, and an import of lite's own
package, are stated (its nits). The meaning is unchanged.
