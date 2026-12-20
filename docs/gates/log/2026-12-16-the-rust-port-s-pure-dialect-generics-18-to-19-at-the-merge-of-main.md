# 2026-12-16 — The Rust port's PURE-DIALECT-generics 18 -> 19, at the merge of main at 5947f98e7b

*The Rust port (branch `worktree-rust-port-phase0`), its merge of `main` at `5947f98e7b` (stage E; the owner's rulings 53 and 58 to 62; `docs/rust-port/PHASE3.md`, its entry). One file a moved pin, as `docs/GATES.md` asks.*

- **What moved.** `parser-equivalence/src/test/java/com/legend/equivalence/OwnCorpusConformanceTest.java`'s
  `PURE-DIALECT-generics` row, main's 18 -> 19 (the signatures 28), with its dated note.
- **Why.** main's 18 and the port's one, ExtensionGrammarRefusalsTest's model, which the reference grammar rejects by
  design (the owner's ruling 42; an error fix kept by rulings 59 to 61), as at every merge since `8d6bc27c5`. Carried,
  accepted by the coordinator with the merge, 2026-12-16 (call 2).
- **Measured.** By //parser-equivalence:parser_parity on the merged tree, set from a placeholder
  (`port-scratch/mergeE/TEMPORARIES.md`, row 4).
- **Commit.** `cf6b8993d8` (the merge).
