# 2026-12-16 — The Rust port: its cut of GATES.md and the pointers it kept

*Moved word for word from the end of the Rust port's `docs/GATES.md` at its merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in: where the entries the port's docs cleanup cut (2026-11) are read from git. The port's last `docs/GATES.md`, with its twenty "Recent changes" lines (now log files of their own): `git show 4f54d1accb:docs/GATES.md`.*

> Cut in the 2026-11 docs cleanup: the Maven-era chain and its log (2026-08-02 to 2026-09-22: `tools/allgates.sh`, the
> root-flag trap, the budget decisions, the batch chain logs, the hand-kept ratchet table, the CI leg, fork policy and
> build-once notes) and about 400 per-landing entries (2026-09-10 to 2026-11-01). Full text:
> `git show de2745351:docs/GATES.md`. Left since for the 20-line limit: the 2026-10-30 java.sql revamp step 3 entry (D69,
> `dfbbcfa5`; `git show e02b2cb0a:docs/GATES.md`), the seam's step B1 entry (D71, `7a6c899e`; `git show
> 9360a3950:docs/GATES.md`), its step B2 entry (D72, `9f44d43c`; `git show bcf60ed8f:docs/GATES.md`), step C's (D73,
> `caa4bb8c2`; `git show ef41660f0:docs/GATES.md`), the 2026-11-01 product path entry (PR #85; `git show
> ff44ee434:docs/GATES.md`), and on 2026-12-08 (stage D) the macOS lane's entry of 2026-11-02 (PR #85) and the Rust
> port's two of 2026-11-05 (phase 1's guards; `ENV_FLAGS`' `LEGEND_PARSE_TAP`): `git show a5ef79d907:docs/GATES.md`;
> on 2026-12-12 (stage J) its third of 2026-11-05 (`ArchitectureTest`'s `FrontRecords` exemptions): `git show
> fdd4493ea0:docs/GATES.md`.
> Kept by pointer at `main`'s merge into the Rust port
> (2026-11-10): `main`'s own per-landing entries of 2026-10-30 to 2026-11-10 (the test-is-the-product
> plan's M0 to M10c, the seam program's S1a to S4a, the walker deletion, the plan-as-data slices, the
> lane sessions' rounds), written after this file's cut in the entry shape the cleanup retired, and its
> table of measurements: `git show c4a39e06d:docs/GATES.md`.
> Kept by pointer at `main`'s merge into the Rust port at `4dfbb5b76` (2026-11-23, the owner's ruling 46, stage A):
> `main`'s own per-landing entries of 2026-11-10 to 2026-11-15 (the total wall's phases A to F, the timeseries
> platform's #81, C4's #101, C5's #105) and its table of measurements, written in the long shape the cleanup
> retired: `git show 4dfbb5b76:docs/GATES.md`.
> Kept by pointer at `main`'s merge into the Rust port at `8d6bc27c5` (2026-11-30, the owner's ruling 46, stage B;
> ruling 48): `main`'s own per-landing entries of 2026-11-15 to 2026-11-30 (#118 to #141: the compatibility program's
> stages A and B, the edge audits, the edition program) and its table of measurements, written in the long shape the
> cleanup retired: `git show 8d6bc27c5:docs/GATES.md`.
> Kept by pointer at `main`'s merge into the Rust port at `2a35b99442` (2026-12-07, the owner's ruling 54, stage D):
> `main`'s own per-landing entries of 2026-11-30 to 2026-12-07 (to #162: the one-edition and one-seam programs' builds,
> the setup-SQL build, PlanStyle's deletion, the judge matrix's deletion), written in the long shape the cleanup
> retired, and its table of measurements: `git show 2a35b99442:docs/GATES.md`. The lane table's rows above are main's.
