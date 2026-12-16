# 2026-11-06 — The Rust port deletes the Java lexer and parser (phase 2 step 6b)

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-11-06 — The Rust port deletes the Java lexer and parser (phase 2 step 6b): `ArchitectureTest` retires 7a
(`lexerDependsOnNothingButTheJdk`) and 6f (`lexerIsPrivateToTheParser`), its lists lose `lexer` and `ide`, 6i pins
`SpecParser` alone and 7c's surface loses `lexer`; `DialectBoundaryTest.DATABASE_NAME_DECISIONS` empties (the
grammars' 12 + 1 + 1 rows, deleted or re-measured 0); the parse tap's flag, `QuotedSpecParser`'s catch, the deleted
cursors' allowlist rows, `DropInSurfaceTextRuleTest`'s source re-read rows, `ParserBoundaryArchTest`'s
`ModelOrchestrator` and `FrontOracle`, `OwnDialectCensusTest`'s `LexerTest` host leave; `tools/deps/core-layers.txt`
loses `lexer` and `ide`. With the retired tests' 46 own-corpus snippets, parser-equivalence's `own_corpus.matched`
ratchet goes 3009 -> 2943 (a denominator move; diffs 0) and `OwnCorpusConformanceTest`'s ledger loses
`PURE-DIALECT-diagram` (its one row was `LexerTest`'s). Branch `worktree-rust-port-phase0`.
