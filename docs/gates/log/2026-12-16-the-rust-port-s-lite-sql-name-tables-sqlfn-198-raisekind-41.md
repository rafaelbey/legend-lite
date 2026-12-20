# 2026-12-16 — The Rust port's lite-sql name tables: SqlFn 198, RaiseKind 41

*The Rust port (branch `worktree-rust-port-phase0`), its merge of `main` at `5947f98e7b` (stage E; the owner's rulings 53 and 58 to 62; `docs/rust-port/PHASE3.md`, its entry). One file a moved pin, as `docs/GATES.md` asks.*

- **What moved.** `rust/lite-sql/src/tests.rs`'s `every_name_table_is_javas`: `SqlFn`'s count 197 -> 198 and `RaiseKind`'s
  40 -> 41, each with a dated comment; `the_functions_their_sets_and_the_raise_kinds_are_mains`'s main tables gain
  `NULLIF` after `COALESCE` and `LOG_OUT_OF_DOMAIN` after `INVERSE_TRIG_OUT_OF_DOMAIN`; `MAIN_RAISING` and
  `MAIN_MAY_SKIP` unchanged.
- **Why.** main's #250 (`SqlFn.NULLIF`) and #268 (`RaiseKind.LOG_OUT_OF_DOMAIN`, `01156627f9`), merged at
  `5947f98e7b`, in main's declaration places; the Rust codec follows them (ruling 58: the Rust replays main's Java).
- **Measured.** The codec's MIR round trip over every committed MIR line, 0 failures; lite-sql's tests pass.
- **Commit.** `c4d6c0ddcb` (stage E's E2, the dialect helper's theme 1); its row in `rust/RETIRED_TESTS.md` (`b4202da4fe`).
