# The semantics register: every deliberate difference from legend-pure and legend-engine

Created 2026-09-29 by plan rev H2 (rule 0b.13, `docs/EXECUTION_PLAN_2026_09_26.md`). Lite matches legend-pure's
observable outcomes (accept/reject and error class, the chosen declaration where it changes lowering or result type, the
result type and multiplicity) and legend-engine's rows. Where it deliberately does not, or where it matches the outcome
with a different representation, the difference is a row here. A difference that is not a row is a defect. **Since
2026-10-29 (the user's upstream-fidelity tenet, AGENTS.md): lite does exactly what legend-pure and legend-engine do
wherever possible; a divergence is taken only where exactness is too expensive, is posted to the user before it lands
(the expression, upstream's answer, lite's), and is recorded here with the user's ruling.** (Amended 2026-11-19 in
AGENTS.md to the goal the user ruled ~13:25 for the compatibility program, "Okay agree with all": lite follows Pure;
legend-engine's formats are matched, and its answers where they agree with Pure; the rest is recorded here. The amended
tenet is the one that holds.) A row nobody ruled is a
defect.

Rules for the register: one row per difference; each row names the evidence (file:line in lite and in the pinned trees
`$(bazel info output_base)/external/+http_archive+legend_{pure,engine}_src`), who decided it and when, and the owner item
if it is expected to change. The reference lane (`spec/src/test/resources/reference-lane/reasons.tsv`, from W1.1b), the
engine-input lane (W1.13) and the dialect divergence register (W5.0) will cite rows by id. A row is removed only when the difference is.

## Kinds

- **outcome**: lite's observable result differs on purpose.
- **representation**: the outcome is the same; lite's IR or text differs (the lanes normalise it).
- **scope**: lite does not offer the feature; the request fails with a clear error.
- **pending**: suspected; being reproduced or ruled; not yet a decision.

## Rows: one file a row, `docs/register/` (since 2026-12-09)

Each row is a file of its own: the 304 rows numbered until 2026-12-09 are `docs/register/S<n>.md` (S1 to S486, with the
gaps the renumberings and removals left), each its row word for word under the table's header, so a citation of `S139`
is `docs/register/S139.md`. They were moved by a script and checked line for line against the old table; nothing was
edited. The split is the user's (2026-12-09, on what makes concurrent contributions painful: "gates.md and semantic
register could clash all the time"): every change appended to one table and took "the next S-number", and two branches
taking the same number forced the three renumberings below.

**The Rust port's rows** (S1000 to S1166 and S1300 to S1399, with gaps: 208 rows) became `docs/register/S<n>.md`
files the same way at the port's merge of `main` at `5947f98e7b` (2026-12-16; the owner's ruling of that day), each its
row word for word under the table's header, so no citation moved; the five rows of main's that the port amended (S2,
S5, S48, S130, S134) carry the amendments in their files. Numbered port rows end at S1166: a new port row is a slug
file, as main's are.

- **A new row is a new file with NO number**: `docs/register/<slug>.md`, its name a few words of what differs
  (`decimal-sum-precision.md`), and its id that name. Two branches never take the same id by counting; two that choose one
  name meet as a conflict git names (both added the file), never silently. Its first line is `# <slug>`, then the table's
  header and its one row, with the columns above (the id column holding the slug).
- **Citing a row**: `S139` for the numbered ones, the slug for the new ones (`register: decimal-sum-precision`).
- **A row is removed** only when the difference is: delete its file, with the change that removes the difference.
- **What is next** (the user, 2026-12-09): every row revalidated one by one in a session of its own, and reshaped as a
  comparison of five answers -- upstream Pure, upstream legend-engine, lite's pure edition, lite's engine edition, lite's
  own -- in topic folders (`docs/records/ci-clean-sheet-2026-12-07/CONTRIBUTING-FRICTION.md`).

**The typer census's divergences, 2026-11-16 (rows S1012 to S1061; `port-scratch/gcensus/REPORT.md` §10.3's R1-R55, the
typer slice's stage 1b; ruling 29's third policy, ruling 42: measured first).** Each row is ported exactly and given the
engine's answer, read or run, for the owner to rule. Its reach was measured by a hit counter at each site
(`port-scratch/typer1b/research/sitemap/sites.tsv`): over TypedAnswers' asks at `fbc8f01e9` (rust/oracles/typed, the
model asks with G over every body and the query asks with G, G-half and programFacts), and over the full probe R206
(every lane, the plan oracle's doors included), where a row of several sites gives its keys as a range, the largest site's
**2026-11-30 (stage B, ruling 48): S127 as amended on main (2026-11-27) is taken** -- two exact numbers equal by value, an exact number and a Float never, comparing them where both types are known a compile error, a literal read as the other side's type where nothing is lost; R28 follows main's amended row, and ASK 3's (c) is re-planned on it after stage B. to their sum. Not new rows: R11, R19, R25 and R28 are main's S5, S2, S129 and S127 as the Java bug-fix session corrected
them on java_bugFixes_next `a6bbae779` (not on this branch): S2's preval runs only for a NormalizeRequiredFunction call
(`router_routing.pure:206`), so the engine plans a plain projection's `'a' + 'b'` as `concat('a', 'b')`, and lite folds
inside an expanded NormalizeRequiredFunction body (`Overloads.inlineNormalized`) and a static `.columns->map`
(`TdsDesugars`), not in a plain projection; S5's lite wraps a [0..1] receiver of a qualified or zero-argument derived
property in `trustOne` (`Typer.applyFunction`, `Typer.accessProperty`, and `Overloads.derivedShadow`), where the engine
automaps any non-PureOne receiver through `map` (`HelperValueSpecificationBuilder.java:284-316`), the [0..1] result
multiplicity being legend-pure HEAD's `map.pure`, not the pinned version's; S127's `LiteralUnroll.nativeFold` (about
:595-599) checks one kind there -- `neverEqual` refuses a match when one side is an enumeration -- but this branch's
LiteralUnroll has no `neverEqual`, and its `in` fold (:585-589) no kind check at all; S129's refusal is
`UserCallInliner.readOnce`, a binding read more than once or under a lambda, `now()` not covered, only `random()` run on
the engine. R55, the merge refusal's HashSet order, is S1010 (fixed by stage 1a).

The renumberings, kept for the citations they explain:

**Renamed 2026-12-10, at main's merge (8348b1f9) into the Deephaven branch (`claude/deephaven-3-browser`).** The branch
had taken S400 to S411 for its rows (agreed 2026-11-14: "the Deephaven line takes S400 to S499"); main gave S400 to S405
to rows of its own from 2026-11-22. The branch's twelve rows are slug files now, per the rule above:
S400 `ema-moving-average`, S401 `lakehouse-ingest-grammar`, S402 `ingest-read-modes`, S403 `ingest-function-dataset`,
S404 `batch-milestoned-columns`, S405 `ingest-column-types`, S406 `batch-milestoned-digest`, S407 `deployment-element`,
S408 `data-product-shape`, S409 `drop-location-connection`, S410 `simulated-source-connection`, S411 `check-on-connect`.
On `main` (2026-12-18, the Deephaven line landing in units: docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md) ten of the
twelve are files of `docs/register/`; `ema-moving-average` came with its own unit (#337, 2026-12-19) and
`check-on-connect` with phase 4 (2026-12-19), its row a file of `docs/register/` since the same day: all twelve are.
A commit or document of the Deephaven branch before 2026-12-10 that names one of those numbers means the slug (before
2026-11-14, `ema` was S112, and S105 before 2026-10-27; the ingest's rows were S113 to S117). Every citation in the tree
was renamed with this note; main's own S400 to S405 keep their numbers.

**Renumbered 2026-10-27, at main's merge into the timeseries branch (PR #77).** Main had given S104 to S111 to
the plan path's rows (above); the timeseries branch's S104 of 2026-10-26 (functions generic over relations) is S112
now, and every citation on the branch's side follows (a PR #77 description or commit of 2026-10-26 or 2026-10-27
that names S104 for functions generic over relations means S112).


**Renumbered 2026-11-28, at the program branch's merge into step 8's branch (the edition program; `claude/compat-b3-nufdlk`
into `claude/edition-step8`).** Both branches had given S428 and S429 to rows of their own: the program branch's (equal
numbers of different types in a sort and in `max` and `min`; a Float literal in a Decimal's arithmetic) keep them, and
step 8's two rows take the next free numbers: S428 (a Float's text at the compatibility doors) is S436, S429 (a
DateTime's text at the compatibility doors) is S437. Step 8's code, its records under
`docs/records/edition-homework/step8/` and `DIFFERENCES_FROM_LEGEND_ENGINE.md` (its items 23 and 24 there are 29 and
30) cite the new numbers; the handoff and the three outside audits of step 8
(`docs/records/edition-homework/audits/step8-*.md`) are other authors' records and keep the old ones, so in those four
files S428 and S429 mean S436 and S437.

**Renumbered again 2026-11-28, at step 7's landing (step 6B's slice 7 on the program branch, merged into step 8's
branch at `ec4e388b`).** The program branch gave S434 (a milestoning snapshot fetched with a date built to the hour)
and S435 (the memberships over a mapped date-time column) to rows of its own, which keep them. Step 8's six rows move
up by two: a Float's text at the compatibility doors is S436, a DateTime's text S437, and the four of decision D8
(`length` and `indexOf` past U+FFFF, `replace` with an empty search text, `indexOf` past the integer range, a Float
held in an integer column) are S438 to S441. Step 8's code and its records cite the new numbers, except
`STEP-8-PLAN-respecified-2026-11-28.md` (it describes this renumbering by the old numbers) and the two outside audits
of the scratch drafts under `clean-sheet-2026-11-28/` (they cite a scratch branch's own numbering). In
`DIFFERENCES_FROM_LEGEND_ENGINE.md` step 8's two items are 30 and 31.

**Renumbered a third time 2026-11-30, at the merge of the edition program's pull request (#141, branch
`claude/modest-galileo-h6swr4` at `8a2c6641`) into step 8's branch.** The pull request gave S436 to `eq` of two Pairs,
Lists or maps built apart; step 8's six rows move up by one: a Float's text at the compatibility doors is S437, a
DateTime's text S438, and the four of decision D8 (`length` and `indexOf` past U+FFFF, `replace` with an empty search
text, `indexOf` with a start past the end, a Float held in an integer column) are S439 to S442. Step 8's code, this
register, `DIFFERENCES_FROM_LEGEND_ENGINE.md` and step 8's burn-down list cite the new numbers; step 8's records
written before 2026-11-30 (under `docs/records/edition-homework/step8/`) are left as written: in them S436 to S441
mean S437 to S442.

**Renumbered 2026-10-30, at main's merge into the timeseries platform branch (PR #81's review).** Main and the
branch had each given S115 to a row of its own: main's (a Variant cell's wire text) keeps S115, which main's code and
GATES cite; the branch's (an enumeration's value equals its name's string) is S128 then (S143 from 2026-11-06, S169 since 2026-11-09, below). A commit or a
document of 2026-10-28 on the timeseries platform branch that names S115 for that row means that row.

**S169 (the branch's S128 until 2026-11-06, S143 until 2026-11-09) retired 2026-10-30, the same day, by the user's ruling ("false, matching"), the difference gone.** It had read:
legend-pure's `equal` of an enumeration's value and a string, or of two enumerations' values named alike, is false;
lite's was true (the database compared the value's name, S6). Now a SPELLED comparison of an enumeration's value with
another kind's value is false, as legend-pure's (`EqualityUtilities.equal:99-107`, interpreted; `CompiledSupport.equal`,
compiled: a `PureEnum` equals only itself), through `==`, `!=`, `in`, `contains` and `indexOf`, in a query and in a
body's static fold alike (`LiteralUnroll.neverEqual`, `StaticFold.staticEquals`;
`UserFunctionIntegrationTest$FoldOfABody.anEnumerationAgainstAString`). A column or parameter of an enumeration's type
compared with a string stays the database's: legend-engine's SQL compares the stored value with the string
(`pureToSQLQuery.pure` `processEquals`, :8363-8462, which converts only an enumeration's literal through its mapping,
`enumToStoreValue`, :8561; its test `testTdsProjectWithEnumToStringEqualityComparison`, `testEnumerationMapping.pure`
:432-446, pins `"root".type = 'FTE'`), and lite's `EnumSourceValues` compares the same way. Upstream answers both; lite
follows each where it answers.
Recorded gap (the narrow review of f9e74256, 2026-11-23; the same before it): an enumeration reached through a side
typed `Any` that also holds values of other kinds is carried by its name, so `if(true, |t::E.A, |true) == 'A'` is true
in the product's `==` and both judges pass the matching `assertEquals` (legend-pure: false); a String cast to `Any`
against an enumeration (`assertEquals(t::E.A, 'A'->cast(@Any))`) passes the host judge while the product's `==` says
false, and the database judge fails it with a record that reads `expected "A" (String), got "A" (String)`. The open
"Any keeps its own type" work and the "one equality" work close them.

**Renumbered 2026-11-06, at main's merge (#83, #89) into the timeseries branch (PR #81).** Main and the branch had
each given S128 to S134 to rows of their own. Main's keep their numbers, which main's code and GATES cite; the
branch's rows are S144 to S149 now (S129 -> S144, S130 -> S145, S131 -> S146, S132 -> S147, S133 -> S148, S134 ->
S149), and the branch's retired S128 (an enumeration's value against a string, above) is S143 (S129's row and the
retired S128 are S170 and S169 since 2026-11-09, below). A commit, a PR text or
a document of the timeseries branch dated before 2026-11-06 that names S128 to S134 means the branch's row; every
citation in the tree was renumbered with this note.
**Renumbered 2026-11-09, at main's merge (#92) into the timeseries branch (PR #81).** Main gave S143 and S144 to rows of
its own (the test data generator's scope; `assertJsonStringsEqual`'s grammar), which the branch had given too: its
retired S143 (an enumeration's value against a string, above) and its S144 (a window frame's offsets computed by the
database). Main's keep their numbers, which main's code, GATES and the corpus rosters cite; the branch's are S169 (the
retired one) and S170. A commit, a PR text or a document of the timeseries branch dated before 2026-11-09 that names
S143 or S144 means the branch's row; every citation in the tree was renumbered with this note.

**Numbering blocks, 2026-11-09 (agreed with the timeseries line, PR #81):** the timeseries line's rows keep S145 to
S170 as its branch numbered them, and take S200 to S299 for new rows; the plan-as-data line takes S171 to S199. The
two rows the plan-as-data line first numbered S145 and S146 (PR #94) are S171 and S172; the two it numbered S147 and
S148 on claude/total-wall (D-a, D-c) are S173 and S174. **2026-11-12:** the plan-as-data block (S171-S199) is full;
the total-wall line takes S300 to S399 for new rows (S300-S303 the generator's and synthesize's). **2026-11-10 (the owner's
ruling 15, `docs/rust-port/PHASE3_SHIM_DESIGN.md` §10):** the Rust port's line takes S300 to S499. Its rows first
numbered S128 to S196 on its branch are S300 to S368 (renumbered on the branch before `main` was merged into it at
`c4a39e06d`, below). **2026-11-16 (the owner's ruling, replacing that of 2026-11-15):** S300 to S399 are the port's so far; S400 to S999 are left to upstream (its Deephaven line holds S400-S499, its bug-fix branches java_bugFixes* hold S500-S599); S1000 and up are the port's (the element slice's first, S1000 to S1004; S1005 the qualified call under an import). **2026-11-23 (the owner's ruling 46, `docs/rust-port/PHASE3_SHIM_DESIGN.md` §10):** the port's rows S300 to S399 are S1300 to S1399 (below); S300 to S999 are upstream's, main's own S300 to S399 among them, and main's numbers stay main's on every merge; the port's new rows stay S1000 and up, outside S1300 to S1399. **2026-11-30 (stage B of ruling 46, the merge of main at `8d6bc27c5`; the owner's ruling 48):** main now numbers its own rows up to S436 (since `4dfbb5b76` it added S361-S370, S380-S402, S405 and S420-S436), and S400-S402, S405 and S420-S436 are inside the S400-S499 block this note assigns to the Deephaven line; main's numbers stay main's, none collides with a port row, and the port's new rows stay S1091 and up. **2026-12-01 (stage B's rows):** S1094, S1095, S1097, S1105 and S1113 are stage B's; S1091-S1093, S1096, S1098-S1104, S1106-S1112 and S1114-S1130 were its helpers' reserved blocks and stay unused; the port's next new row is S1131. **2026-12-07 (stage C, the merge of main at
`f9d7c7c530`; the owner's ruling 51):** main's rows now reach S455 (S437-S455, step 8's parts A and B), all inside the
S400-S499 block; main's numbers stay main's, none collides with a port row; stage C wrote no new port row, and the
port's next new row is still S1131. **2026-12-08 (stage D, the merge of main at `2a35b99442`; the owner's ruling
53):** main's rows now reach S486 (S456-S463, S465-S478 and S484-S486; S464 and S479-S483 not in main's register at
the pin), all inside the S400-S499 block; main's numbers stay main's, none collides with a port row; stage D wrote no
new port row, and the port's next new row is still S1131. **2026-12-09 (the typer slice's stage 1d):** S1131 is its row
(ruling 56's residue at legend-engine's edition); the port's next new row is S1132. **2026-12-10 (ruling 57):**
S1132 is StaticFold's kept `indexOf` and `substring` defects; the port's next new row is S1133. **2026-12-12 (stage J, the undo; the owner's rulings 59 and 60):** S1133 to S1166 are its rows (the bugs kept as main has them, S1133 to S1141; the differences from legend-engine its undo left unrecorded, S1142 to S1156; the error-only differences it kept, S1157 to S1166); the port's next new row is S1167. **2026-12-20 (stage E, the merge of main at `5947f98e7b`):** no S1167 was taken: numbered port rows end at S1166 ("The Rust port's rows", above), and the port's first slug row is `synthesized-body-unresolved-name-names-its-owner` (ModelNormalizer's kept error-only hunk).

**Renumbered 2026-11-23, before main's merge at `4dfbb5b76` into the Rust port's branch (the owner's ruling 46,
`docs/rust-port/PHASE3_SHIM_DESIGN.md` §10; stage A).** The port's rows S300 to S399 are S1300 to S1399 now, the same
last two digits (S300 → S1300, ..., S376 → S1376, ..., S399 → S1399: S(300+k) → S(1300+k)), and every citation on the
branch's side follows, renumbered before the merge so that none is mixed with main's own S300 to S307, S342, S343 and
S360 (at `4dfbb5b76`; more at its tip). A commit, PR or document of the port's branch before 2026-11-23 that names
S300 to S399 means S1300 to S1399; the java_bugFixes* branches' S521 is S1376. The 2026-11-10 note below is history:
its "S300 to S368" are today's S1300 to S1368, and the block notes above name S300 to S399 as the port's until
2026-11-23.

**Renumbered 2026-11-10, before main's merge into the Rust port's branch (the owner's ruling 15,
`docs/rust-port/PHASE3_SHIM_DESIGN.md` §10: the port's rows take S300 to S499; since the owner's ruling of 2026-11-16,
S300 to S399 are the port's so far; S400 to S999 are left to upstream (its Deephaven line holds S400-S499, its bug-fix branches java_bugFixes* hold S500-S599); S1000 and up are the port's (the element slice's first, S1000 to S1004; S1005 the qualified call under an import); 2026-11-30: main's own rows now reach S436, S400-S402, S405 and S420-S436 inside S400-S499, the port's new rows S1091 and up (the block note above)).** The port's rows S128 to S196 of
2026-11-09 and 2026-11-10 (the parser's refusals, rulings 4 to 21 of `docs/rust-port/PHASE2.md` §6) are S300 to S368
now, in order (S128 → S1300, ..., S196 → S1368: S(128+k) → S(300+k)), and every citation on the branch's side follows,
renumbered before the merge so that none is mixed with main's own S128 to S144, S171 and S172 (a commit, PR or document
of the port's branch before 2026-11-10 that names S128 to S196 means S300 to S368).

**Renumbered 2026-10-28, at main's merge into the result boundary branch (S1.0 of
`docs/RESULT_BOUNDARY_START_HERE.md`).** Main had given S112 to S114 to the timeseries line's rows (above); the
result boundary branch's S112 to S114 of 2026-10-28 (a Variant cell's digits, `toVariant()` of an empty value, the
negative zero) are S115 to S117 now, in order, and every citation on the branch's side follows (a GATES entry, a
commit or a document of 2026-10-28 before the merge that names S112, S113 or S114 for one of those three means S115,
S116 or S117).

**Renumbered again 2026-10-26, at main's second merge into the plan path branch.** Main had given S97 to S103
to the writes line's rows (above); the branch's S97 to S104 of 2026-10-22 are S104 to S111 now, in order
(S97 → S104, S98 → S105, S99 → S106, S100 → S107, S101 → S108, S102 → S109, S103 → S110, S104 → S111), and
every citation on the branch's side follows (a citation of S97 to S103 in the writes line's code, documents and
GATES entries means main's rows). The 2026-10-22 note below is history: its "S97 to S104" are today's S104 to S111.

**Renumbered 2026-10-22, at main's merge into the plan path branch.** The branch's rows S76 to S80 and S83 to S85
(2026-10-18 to 2026-10-20) took numbers main had given its own rows (S76 to S88, the Neo4j line; S89 to S96, the
compiler): they are S97 to S104 now, in order (S76 → S97, S77 → S98, S78 → S99, S79 → S100, S80 → S101, S83 → S102,
S84 → S103, S85 → S104), and the code and documents that cite them were renumbered with them. The branch's S81 and S82
(a class collection meeting at an ancestor, a type value's name; 2026-10-20) were retired by its own audit before the
merge, the difference gone (docs/PLAN_PATH_PROGRAM_2026_10_17.md §9); an older entry of GATES or IN_FLIGHT that names
them means those rows, not main's S81 and S82.

**A lite harness policy retired, 2026-11-17 (C5 step C, C-2's corpus fix; the orchestrator's ruling (a), read against the
pinned sources):** "an expected 'TDSNull' text equals an actual NULL cell" (the old harness's `wireEquals`, then
`testexec.PureAsserts`' adjudicated wire policy) is gone. Upstream has no such leniency: legend-pure 5.99.0's
`assertEquals` is `assert(equal($expected, $actual), ...)` (platform/pure/essential/tests/assertEquals.pure), and
legend-engine 4.145.0's `meta::pure::tds::TDSNull` is a class whose instances equal only one another
(`<<equality.Key>> key:Nil[0]`, core/pure/tds/tds.pure:127-135), so a String never equals one. A golden's null cell is
written `^TDSNull()`, which the compiler types as a null cell (TypedNullCell); a written 'TDSNull' is a text, as in the
edge corpus, whose actual cells hold legend-engine's printed 'TDSNull'. Not a divergence: a row would name one.
