# 2026-12-20 — The Rust port's lite-front and lite-types floors re-measured at 5947f98e7b, unmoved

*The Rust port (branch `worktree-rust-port-phase0`), its merge of `main` at `5947f98e7b` (stage E; the owner's rulings 53 and 58 to 62; `docs/rust-port/PHASE3.md`, its entry). One file a moved pin, as `docs/GATES.md` asks.*

- **What was re-measured.** lite-front's six floors (`rust/lite-front/tests/{block,spec,lambda,pmcd,document,lambdaJson}-floor.txt`)
  and lite-types' `FLOOR` (`rust/lite-types/tests/type_differential.rs`), each over the committed oracles at the E3 head,
  a dated line added and no value moved: block 80, spec 22,226 (22,222 identical, 4 listed), lambda 46,999 (46,986,
  13), pmcd 87,630 (87,135, 495), document 29,210 (29,045, 165), lambdaJson 901; the lexer's 52,261 texts, 0 differ;
  types 34,773.
- **Why.** The front re-asked of main's Java at `5947f98e7b` and the catalog and type facts at the E3 head answered as
  committed: the front, error and types oracles confirmed unchanged (a dated CONFIRMED section in each MANIFEST, no data
  file rewritten). No pin moved; logged because the floors were re-measured and dated.
- **Commit.** `b1a2973804`; its row in `rust/RETIRED_TESTS.md` (`e35aa545cf`).
