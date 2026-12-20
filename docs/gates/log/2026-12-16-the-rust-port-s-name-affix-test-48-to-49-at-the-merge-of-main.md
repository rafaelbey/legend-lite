# 2026-12-16 — The Rust port's NAME_AFFIX_TEST 48 -> 49, at the merge of main at 5947f98e7b

*The Rust port (branch `worktree-rust-port-phase0`), its merge of `main` at `5947f98e7b` (stage E; the owner's rulings 53 and 58 to 62; `docs/rust-port/PHASE3.md`, its entry). One file a moved pin, as `docs/GATES.md` asks.*

- **What moved.** `core/src/test/java/com/legend/IdentityGuardrailTest.java`'s `NAME_AFFIX_TEST` pin, 48 -> 49, with its
  dated note. main's own pin is 55.
- **Why.** main's #319 (`af5f871383`) adds one name-affix site, `compiler/NameUniverse.java`'s
  `p.startsWith("::", pkg.length())`, and the merge keeps main's Java (ruling 58). The pin is a merged-tree count since
  the merge of main at `4dfbb5b76` (ruling 46's precedent: 55 -> 48 there, main's sites and the port's together). The
  coordinator's call C18 (the survey, `port-scratch/mainsyncE/FINDINGS_TAIL.md` section 6), accepted with the merge
  2026-12-16 as a rise: IdentityGuardrailTest is not among the exact pins of rulings 52 and 54.
- **Measured.** On the merged tree: 49 by the compatibility guard's run, which also reads test-runner's
  `testplan/VerdictRoutes.java`; 48 by core's run. The first setting, 48, was corrected to 49 when that run failed.
- **Commit.** `cf6b8993d8` (the merge); a dated row in `rust/RETIRED_TESTS.md`.
