# The upstream-fidelity tenet, and the core follows Pure

*Moved word for word from `AGENTS.md` on 2026-12-09 (its lines 98-131 at `ca100650`), when AGENTS.md became a
short briefing and the rulings their own files (the user, 2026-12-09: "What's the right expert industry practice",
then "Yes"). `AGENTS.md` states the rule in brief and links here; this file is the ruling as made. A later ruling is
added below as a dated "Amended" section, or as a new file that names this one.*

**Upstream-fidelity tenet (the user, 2026-10-29; amended 2026-11-19 to the
goal the user ruled ~13:25 for the compatibility program, "Okay agree with
all"; the goal's sentence is the program's wording: Lite follows Pure.
legend-engine's formats are matched, and its answers where they agree with
Pure. The rest is recorded.):** lite follows PURE: a Pure program means
what legend-pure's definition of it says. legend-engine's and
legend-pure's FORMATS (result and error envelopes, printed values) are
matched, at the edge. legend-engine's ANSWERS are matched where they agree
with Pure. Where legend-engine departs from Pure's own definition (a
database's meaning for a Pure function, an older database's behaviour, its
SQL text), lite answers Pure's way, and the departure is POSTED to the user
before it lands (case by case: the expression, upstream's answer, lite's)
and LEDGERED as a row of `docs/SEMANTICS_REGISTER.md`. Both answers, Pure's
and legend-engine's, are READ from the pinned sources or ASKED of the engine
runner (`docs/result-boundary-homework/README.md` §7), never recalled or
guessed. A divergence that is not a row is a defect; a row the user did not
rule is a defect too. People bringing a legend-engine project read the
recorded differences as one page: `docs/DIFFERENCES_FROM_LEGEND_ENGINE.md`.
**Amended 2026-11-22 (the user, "Yes good"; the full wording in
`docs/records/compat-rules-of-record-2026-11-19.md`, last section): the core
follows Pure; compatibility lives at the edge.** The core takes Pure's
meaning whenever there is a choice (a reasoned departure where Pure's answer
is an artifact of its implementation, as a ruled register row). Where
matching Pure would need disproportionate SQL -- a CASE tree per dialect, a
subquery per value, a table function; a cast or one native function per
value is proportionate -- for a rare or cosmetic difference, the core takes
the database's native typed answer and records it (a register row and a
known-quirks table the both-judges runs read, grown only by the user's
word). Never accepted for cost: a verdict that flips on ordinary inputs, data
lost, a NULL where Pure raises. Core presentation is one product spelling
per type (program text by the database's cheapest native expression; returned
typed values by the result writer, which never changes them); upstream's
spellings and legend-engine's departures from Pure belong to the edge.

## Amended 2026-12-24: a difference that is no bug is the edition's

The user, 2026-12-24, in the parity program's coordinating session, told that the program's pull requests change
lite's answer in every edition and not only in the `engine` edition: "Yeah we should fix bugs in engine but otherwise
stick to each editions answers unless it's a bug that doesn't make sense".

Where legend-engine's answer differs from Pure's, the case is still posted to the user before it lands. What the
difference is decides where it lives:

- **A bug of legend-engine's:** lite answers Pure's way in every edition, and the difference is a register row, as
  before.
- **Not a bug:** it is legend-engine's meaning. Code of the `engine` edition keeps legend-engine's answer, held in the
  edition (the type-checker's `compiler.spec.edition`, as [the edition's ruling](six-tenets-and-the-edition.md) says);
  code of the `lite` and `pure` editions keeps Pure's. The difference is a register row all the same, with each
  edition's answer.

Rows ruled before this date stand.

**Signed off:** the user, 2026-12-24: "Okay", their answer in that session to "Do those four lines say what you
meant?", the four lines being: where legend-engine's answer is a bug, lite gives the right answer for everyone; where
it is not a bug, a legend-engine project keeps legend-engine's answer, and lite's own and Pure's code keep Pure's;
either way the difference goes on the written list of differences; decisions made before today stay as they are. That
session saw both answers typed and wrote this line, on the user's "Yes do all" to its doing so.

The first cases put to the user under it, each ruled in its own pull request and not by this sign-off: a `map` over a
value read through a navigation to many that reaches nothing (#524), put as a bug, so Pure's answer in every edition;
a built-in called under a platform package that is not its own (#511), put as no bug, so the `engine` edition
accepts it.
