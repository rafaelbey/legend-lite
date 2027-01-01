# Check what is asked: a query checks what it reaches, a compile checks everything

**Signed off:** the user, 2026-12-20: "Go ahead with both", answering "Should I go ahead with the principle for lite and
the corrected TDS design?"

*Ruled by the user, 2026-12-20: "Go ahead with both", answering "Should I go ahead with the principle for lite and the
corrected TDS design?". The question came from the user, that day: "we have to think through what we actually want
lite to do with mappings overall ... is it the same as every other function that only gets compiled when used? And
then we have like a lint/warning mode that does full compile to give users all the errors? I think we have to have a
coherent principle and story and tenet so we don't keep making different decisions on each thing - what should we do
in lite mode for everything?". `AGENTS.md` states the rule in brief and links here; a later ruling is added below as
a dated "Amended" section.*

**The rule.** A query checks only what it reaches; a compile checks everything. The edition decides what counts as an
error at compile, never when checking happens. It is the north star (`docs/TENETS.md`: eager about knowledge, lazy
about work) for every element kind alike, so no kind gets a timing decision of its own.

| | Running a query, a service or a test | Compiling the model |
|---|---|---|
| What is checked | only what the run reaches | every element: functions, mappings, views, services, tests, data |
| `engine` | lite refuses, there, anything it cannot run correctly | legend-engine's checks |
| `pure` | the same | legend-pure's checks |
| `lite` | the same | every check lite has: both upstreams' rules, and every body typed in full |

What it means:

- **Functions:** a compile types every function body, in every edition, as legend-engine and legend-pure do; a query
  types only what it reaches. "Compiled when used" is the query's half.
- **Mappings:** the compile check by edition (`docs/designs/2026-12-16-normalizer-on-demand.md`, amended 2026-12-18)
  is this rule: lite's edition types every mapping at compile, the others check what their upstream checks, and
  every edition refuses a query that reaches a mapping it cannot run.
- **Views:** the same. A view's own errors are compile errors in lite's edition. In the others, an error its upstream
  finds only when a query runs is refused at the first query that reads the view: a view whose filter reads a table
  the view does not join compiles in legend-engine 4.145.0, and every query on it fails there ("T2 not found in
  unionBase, root, subselect", run 2026-12-20), so lite's edition refuses it at compile and the others at its first
  query.
- **Lite's own gaps** (valid Pure lite cannot run yet) fail no compile in any edition: the query that reaches one is
  refused, naming what is not supported.
- **No lint mode:** lite's edition's compile is the full check. Another edition's users may later be shown lite's
  findings as warnings, its check run on request; never on every compile, which would cost the full check's time.

**Why not a lazy compile in lite's edition with a lint beside it:** it would make lite's edition looser than
legend-engine's, which checks every function body at compile; and lite's edition is a compiled language: a model
that compiles holds no error waiting for its first query. Running is already lazy, so queries stay fast; only a
compile pays for the full check, when every error is wanted.
