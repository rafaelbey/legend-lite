# 2026-12-11 to 2026-12-12 — The Rust port's stage J, the undo: main's pins back

*Moved word for word from the Rust port's `docs/GATES.md`, its "Recent changes" section, at the port's merge of `main` at `5947f98e7b` (2026-12-16), when main's log layout came in.*

2026-12-11 to 2026-12-12 — stage J of the Rust port, the undo (the owner's rulings 58 to 62: the port changes no Java
behaviour, its crash-to-error fixes kept; lite-front's checks that refuse a text main's parser accepts undone):
parser-equivalence's pins back at main's values -- `FixtureCorpusParityTest.LENIENT_RESIDUE` 0 -> 13 rows,
`JsonModelDoorTest`'s engine corpus 7,084 -> 7,085, `ModelReaderParityTest`'s `MIN_OWN_MATCHED` and
`MIN_OWN_STRIPPED_MATCHED` 37,648 -> 37,739 and `MIN_DOCS_MATCHED` 13,512 -> 13,514, `RoundTripProofTest`'s engine
corpus 6,904/271 -> 6,905/270, `CorpusSweepTest.REFUSAL_ALLOW_TOTAL` 3 -> 4 with `relationMappingSetup.pure`'s row
back in docs/refusal-allowlist.tsv, and `OwnDialectCensusTest`'s ProbeWireShapes.java 2 -> 1 with
ModelNormalizerTest.java's host and pin gone; lite-front's deliberate list 829 -> 677 asks; wasm's
`FROZEN_MODULE_DIFFERS` 66 -> 61 inputs. Each dated beside it and in rust/RETIRED_TESTS.md. Branch
`worktree-rust-port-phase0`.
