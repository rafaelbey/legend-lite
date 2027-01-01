# TeaVM's class library, corrected where lite needs it exact

The browser build (`//wasm:planner` and every other `teavm_wasm` target) is TeaVM's compile of lite's Java. TeaVM
cannot compile the JDK's own class library, so it ships its own rewrite, and the conformance test
(`//wasm:conformance_test`, against the JDK) found that rewrite answering differently where lite needs it exact, and
the tab's profile found it answering slowly where the JDK's is constant-time. This package corrects the number
conversions (PARK-23; `docs/WEB_IMAGE_SPIKE_2026_10_10.md`, step 2), the unmodifiable wrappers' lookups
(`docs/build-inventory/program/TEAVM_UNMODIFIABLE_DESIGN_2026_10_11.md`), and a map key set's lookups and
`List.copyOf`'s copies (the WebAssembly planner's profile on `main`,
`docs/records/name-index-speed-2026-12-11/results/wasm/profile-main.txt`), the builder's appends (a large model's
compile in the browser's module, `docs/records/pmcd-json-speed-2026-12-15/`), and `String.equals` (the same compile's
second round, `docs/records/pmcd-json-speed-2026-12-15/`), and the iterators of an `ArrayList` and of an immutable list
(the same check, 2026-12-25). `teavm_wasm`
(`//tools/teavm/defs.bzl`) puts this package's jar first on TeaVM's class path, so these classes are the ones compiled.

## What is here

| File | From | What changed |
|---|---|---|
| `src/.../impl/text/ExactDecimal.java` | new | The decimal `Double.toString`/`Float.toString` write and the value `Double.valueOf`/`Float.valueOf` read, exactly as the Java SE specification says |
| `src/.../java/lang/TAbstractStringBuilder.java` | TeaVM 0.15.0 | `append(float)` and `append(double)` take their digits from `ExactDecimal` (`FloatAnalyzer`/`DoubleAnalyzer` could choose a longer decimal or the other last digit); `append(String)` copies the string's characters at once (`String.getChars`), `append(char)` stores its one character, and `append(TObject)` and `append(boolean)` append their text so, where each went through the general insert a character at a time (lite's own change, 2026-12-15: the builder was a measured share of a large model's compile in the browser's module, `docs/records/pmcd-json-speed-2026-12-15/`); and a character sequence's range appended copies a string's or a builder's characters at once, any other sequence's one by one (lite's own change, 2026-12-20: `String.join` and the composers' appends reached the insert a character at a time, 10% of jsonToGrammar in the browser's module, `docs/records/compiler-perf-2026-12-19/`); and `append(int)` of a number not negative counts its digits and stores them at the end, where it went through the general insert, and `indexOf` of a one-character string is one loop over the array, a start before the first character read as the first, as the JDK reads it (lite's own change, 2026-12-29: a model's JSON written with its positions appends four numbers a position, and its writer looks for one character over the whole text, 19 ms of a 16 MB grammarToJson answer in the browser's module) |
| `src/.../java/lang/TDouble.java` | TeaVM 0.15.0 | `parseDouble` reads through `ExactDecimal` (it kept 19 digits and dropped the rest; `DoubleSynthesizer` could land a unit off; hex floats were refused) |
| `src/.../java/lang/TFloat.java` | TeaVM 0.15.0 | `parseFloat` likewise, rounded once from the text |
| `src/.../java/math/TBigDecimal.java` | TeaVM 0.15.0 | `equals` compares bit lengths first (`0` equalled a large value); `dividePrimitiveLongs`'s half-way test no longer overflows past 2^62; `precision()` and the rounding's digit counts are exact (the string constructor stored a miscounted precision, `-0.000123` counting 7), and `inplaceRound` no longer skips a value its lower-bound estimate undercounts; `doubleValue`/`floatValue` are the nearest value |
| `src/.../java/util/TAbstractMap.java` | TeaVM 0.15.0 | The key set answers `contains`, `remove` and `clear` through the map (`containsKey`, `remove`, `clear`) instead of scanning the entry set's iterator: an unmodifiable map's `keySet().contains`, which the compiler asks of the boot layer's functions once per function of a model, scanned the whole platform each time. TeaVM's own change, released in 0.16.0 (its `TAbstractMap.KeySet`, `teavm-classlib-0.16.0-sources.jar`, SHA-1 `829ee9be2978a835f8b462d6a8ac5efed96a4945`), ported onto 0.15.0's file, `remove`'s answer included (false for a key mapped to null, as TeaVM's) |
| `src/.../java/util/TList.java` | TeaVM 0.15.0 | `copyOf` answers an immutable list (`List.of`'s, `Collections.singletonList`'s and `emptyList`, a `copyOf`'s or `Stream.toList`'s own) as it is, instead of copying it; a null in it is refused, as the copy refuses one. The answer is an equal unmodifiable list either way; only its identity differs from the JDK's, which copies `singletonList`'s, `emptyList`'s and `Stream.toList`'s lists. Lite's records copy every list they are handed, most of them copies already. Lite's own change: TeaVM 0.15.0 to 0.17.1 copy every time. And an empty collection's copy is the one empty list (`List.of()`), as the JDK's is, where a new list and a new zero-length array were made for each: most of the lists a model's records hold are empty (lite's own change, 2026-12-25; on top of the iterators below, 1.075 times faster on legend-engine's door and 1.030 on lite's, 60 interleaved pairs each in Chromium) |
| `src/.../java/util/stream/impl/TDistinctStreamImpl.java` | TeaVM 0.15.0 | `distinct` keeps what it has seen for the whole stream, where each call of `next` began again with nothing: after a `flatMap` or a `concat`, whose elements come in several calls, and before a `flatMap`, which asks for one at a time, every repeat was let through, and a comparison of two relations asked of the tab named each column twice (`validation/ComparisonQuery.java`, 2026-12-27). TeaVM's own change, released in 0.17.0 (`teavm-classlib-0.17.0-sources.jar`, SHA-1 `f124197722b5e8a1a971e3d87ac3ca16981a57dc`), ported onto 0.15.0's file |
| `src/.../java/lang/TString.java` | TeaVM 0.15.0 | `equals` compares the two strings' characters in one loop over their arrays, where it called `charAt` on each side (each checking its index) and `length()` on each pass, and answers false at once for two strings whose hashes are both computed and differ (equal strings have equal hashes; a hash not yet computed reads 0, and a string whose hash is 0 is compared as before). The answer is the same; an equals of two distinct 40-character strings took about 65 ns in the module, and takes about 35 (the record's probe). Lite's own change, 2026-12-16: `String.equals` was 5 to 6% of a large model's compile in the browser's module (`docs/records/pmcd-json-speed-2026-12-15/`), most of it the hash maps' lookups of a name by an equal string read elsewhere; TeaVM 0.15.0 compares through `charAt`. And `join` over an `Iterable` takes each element's text once and copies each once into a result of their exact length, as the JDK's does, where it appended them to a builder of 16 characters that grew by copying; a null element is written "null", as the JDK writes it, where 0.15.0's threw (lite's own change, 2026-12-20: jsonToGrammar's composers join at every level, `docs/records/compiler-perf-2026-12-19/`); and `concat` copies each string's characters at once (`getChars`), where it read them one by one through `charAt` (lite's own change, 2026-12-29: the module's exports join an answer to its status lines so, `planner.Folded`, one copy of a 16 MB answer where the builder made two) |
| `src/.../java/util/TArrayList.java` | TeaVM 0.15.0 | The list gives an iterator of its own, over its array (three fields; an element is read from the array), and answers `isEmpty` from its size. Both came from the general list: an iterator of five fields that asked the list its size as it was made and called the list's `get`, through the list, for every element. The iterator gives the same elements, removes through the list, and refuses what the JDK's `ArrayList` refuses, case for case: a change to the list made past it, at the next element, a list shrunk under a loop included (`hasNext` is "not at the size", as the JDK's, so a shortened list still has a next, which refuses); a removal with no element read; `next` past the end, a `NoSuchElementException`. The general one differed from the JDK in two cases of a list shortened by one near its end. Lite's own change, 2026-12-25: every `for` over a list makes one, and lite's compiler walks lists everywhere; with `TTemplateCollections`' below, the check of a 1,594-element model in the browser's module measured 1.035 times faster on legend-engine's door and 1.052 on lite's (Chromium, 100 interleaved pairs each against `main`) |
| `src/.../java/util/TTemplateCollections.java` | TeaVM 0.15.0 | `ImmutableArrayList` (`List.of` of more than two elements, `List.copyOf`, `Stream.toList`) gives an iterator of its own, over its array (two fields), and answers `isEmpty` itself, for the same reason as `TArrayList`; `next` past the end is a `NoSuchElementException`, and `remove` an `UnsupportedOperationException`, as before. The one- and two-element lists keep the general iterator: their own measured as no faster. Lite's own change, 2026-12-25 |
| `src/.../java/util/TCollections.java` | TeaVM 0.15.0 | `unmodifiableSet` and `unmodifiableMap` answer `contains`, `containsAll`, `isEmpty`, `get`, `containsKey`, `containsValue` and `size` from the wrapped instance, as the JDK's do (0.15.0's overrode `iterator`, `size` and `remove` only, so each lookup scanned through the iterator: the tab's 3.6 s boot and 4 s compile of a 200-class page). TeaVM's own fix, master `5971683cf1` (2026-10-01), released in 0.16.0; ported onto 0.15.0's file |

The eleven TeaVM files are TeaVM 0.15.0's own (`teavm-classlib-0.15.0-sources.jar`, SHA-1
`219bbc2b52db85becfab06140f042c6925a53258`), Apache 2.0: their headers are kept, each carries a notice of what changed,
and `NOTICE` is TeaVM's. The rest of each file is as TeaVM wrote it (one Error Prone check is off for the package, for
TeaVM's `a != a` NaN test).

## Clean room

`ExactDecimal` was written from the Java SE 25 API specification of the four methods, IEEE 754's round-to-nearest-even,
Giulietti, "The Schubfach way to render doubles" (2020, for how the interval that rounds to a value is set out) and
Clinger, "How to read floating point numbers accurately" (PLDI 1990) -- never from OpenJDK's code (GPL 2 with the
Classpath Exception) or any other implementation's. The error messages are the JDK's as observed from outside. Its tests
compare with the JDK's behaviour; their inputs are generated, not taken from OpenJDK's tests.

## How it is held

- `:tests` (JVM): `ExactDecimal` against the JDK -- random bits, every power of two, decimals as people write them,
  random decimals of up to 25 digits, the decimals exactly halfway between neighbours and a hair either side, the
  specification's grammar with its edge cases, `BigDecimal.doubleValue`/`floatValue`; its constant-time route for
  writing (`scaled`, 2026-12-15) against its exact one, value by value, with what it refuses counted (the least
  subnormals alone; 500 million random doubles ran against the JDK without a difference before it landed) -- and the
  corrected `TBigDecimal`
  (plain Java, so it runs on the JVM) against `java.math.BigDecimal`: precision and rounding to a precision, both
  divisions, `equals`, the conversions, at every long extreme and each digit count's edge. Before landing, the same
  comparison ran three times at nine million values per family without a difference
  (`docs/build-inventory/program/evidence/teavm-numbers/`). The corrected `TCollections` wrappers against the JDK's
  contract: a counting set and map, wrapped, answer their lookups right and open no iterator, and still refuse every
  mutation. The corrected `TAbstractMap` key set against the same contract (lookups and removals open no entry
  set; through the unmodifiable wrapper, mutation refused), and `TList.copyOf` (an immutable list answered as it is,
  every other collection copied, a null refused either way), and `distinct` (each element once, after a `flatMap` or a
  `concat` and before a `flatMap`). The builder's appends against the JDK's `StringBuilder`:
  random appends and inserts of strings, characters, objects, booleans and nulls, the text and length after each, and
  ranges of another builder and of another character sequence appended. `String.join` and a string's range appended
  run only compiled: `//wasm:conformance_test`'s `string.join` family holds them to the JDK's. The
  measured effect of the wrappers on the production module is
  `docs/build-inventory/program/evidence/teavm-unmodifiable/` (boot 3,575 to 299 ms; a 200-class page 3,975 to 73 ms).
- `//wasm:conformance_test` (the compiled module): every number family it probes (a double's and a float's text both
  ways, BigDecimal) equal to the JDK; what still differs elsewhere is `//wasm:conformance-known.tsv`, which only
  shrinks. Its `string.equals` family holds the corrected `TString.equals` to the JDK's (`TString` reads its characters
  through TeaVM's intrinsics, so it runs only compiled, never on the JVM): pairs equal and unequal, at every place
  they can differ, of every length to 40, as one string and as two, each with neither, one or both hashes computed.

## Upstream, and when this goes

Each fix is offered to TeaVM under its own licence (TeaVM issue #735 is the double round trip; `TCollections` and
`TAbstractMap` are TeaVM's own changes, already in 0.16.0, and `TDistinctStreamImpl`'s is one in 0.17.0, so each is
deleted at that bump; `TList.copyOf` is lite's own change, not in any TeaVM release (0.17.1 still copies) and not
offered upstream yet (offering it is the user's call),
so it stays at a bump and is re-ported; so do the builder's appends in `TAbstractStringBuilder`, lite's own change too
(whether a later TeaVM appends so was not checked) and not offered upstream yet, and `TString.equals` and
`TString.join`, lite's own changes, likewise not checked against a later TeaVM and not offered upstream yet). When a TeaVM release carries a fix,
its file here is deleted in the same change as the version bump; when none is left, so is the package
and `teavm_wasm`'s `_classlib_fixes`. A TeaVM bump must re-port these files onto the new version's sources first: they
replace TeaVM's classes whole.
