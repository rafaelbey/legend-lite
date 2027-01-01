"""
The parity rows: the stress corpus on legend-lite, a row a test, and the features counted on those rows
(docs/designs/2026-12-23-parity-program.md).

  bazel run //scripts/corpus:parity                       the scoreboard and the work list, from the committed files
  bazel run //scripts/corpus:parity -- --cause <words>    the rows of one cause
  bazel run //scripts/corpus:parity -- --feature <id>     the rows that reach one feature
  bazel run //scripts/corpus:parity -- --emit             legend-engine's own model tests (EMIT), by cause
  bazel run //scripts/corpus:update_parity                run the corpus and write the files again

parity/stress-rows.tsv holds one line a test: what legend-engine does with it (quarantine.py), what lite does with it
on DuckDB and why, and the features it reaches: every one of executed.py's and stacking.py's, or the class mapping's
choices (classmap.py). Two features one test reaches are a pair. parity/features.tsv holds one line a feature of executed.py, stacking.py, classmap.py and nested.py: whether a test that
passes on legend-engine reaches it, and whether one that lite also gets right does. Both are written by a run of the
corpus (//compatibility/test-runner:stress_verdicts) and pinned: a pull request that moves a row shows the row in its
diff.

parity/emit-rows.tsv is the floor: legend-engine's engine model integration tests at the pin (emit_models.py), a line for
each model's compile and each test, with the features the model's authors tag it with. They are a floor to pass, never
the measure, so they are counted apart.

No count is committed. Every number this prints is counted from the rows.

A ROW MAY LEAVE `same` ONLY ON THE USER'S WORD (AGENTS.md, "Bring to the user": a test whose answer moves). A row that
becomes `same` is the work: update the files with it.

The verdicts:
  same      lite's answer is the calculator's
  wrong     lite answers other rows, or the database raises where there is an answer
  refused   lite says it cannot: the product, the test runner, or a test no runner here starts
The cause of a refusal that names its feature (com.legend.error.CatalogFeature) is the feature's id, as the run wrote it
beside the message. Any other's is read from lite's own message by CAUSES below, until it names one. A cause says what
lite's message says, never what is thought to lie behind it.
"""
from __future__ import annotations

import re
import sys
from collections import Counter, defaultdict
from itertools import combinations
from pathlib import Path

PINNED = Path(__file__).resolve().parent / "parity"
EMIT_HEADER = ["model", "test", "engine", "duckdb", "cause", "features"]
# the models and tests upstream wrote to fail (TestEMITRunner.java, TestEMITTestSuiteBuilder.java)
EMIT_FAILS = {
    ("legend-engine-emit/compile-failure", "compile"),
    ("legend-engine-emit-junit/compile-failure", "compile"),
    ("legend-engine-emit/m2m-mixed", "demo::PersonM2MMapping / fullNameSuite / failing"),
}
# a test of EMIT's own file loader, which refuses it before legend-engine compiles anything (TestEMITModelLoader.java)
EMIT_NOT_COMPILED = {("legend-engine-emit/clash-test", "compile")}
ROWS_HEADER = ["test", "engine", "duckdb", "cause", "features"]
FEATURES_HEADER = ["id", "family", "scope", "name", "engine", "duckdb", "blocked by"]

# lite's message -> (verdict, cause), first match. A message none matches, or one whose pattern names no cause, is
# refused under its own words from the match on, so a new refusal shows as a new cause and never joins an old one.
CAUSES: list[tuple[str, str, str | None]] = [
    # an assertion's own name comes first: the corpus's is matchesOracle, a model's of legend-engine's any
    (r"^(?!execute:|harness:|resolve:|compile:)\w+: \$\S* expected \d+ elements, got \d+", "wrong",
     "a different number of rows"),
    (r"^(?!execute:|harness:|resolve:|compile:)\w+: ", "wrong", "a value differs"),
    # DuckDB's own error, as its driver words every class of it
    (r"^execute: [A-Z][A-Za-z ]* Error: ", "wrong", "the database raises"),
    (r"^refused by name: assertion .* is not judged by this runner", "refused",
     "the test runner: an assertion kind it does not judge"),
    (r"^provisioning spans several stores", "refused", "the test runner: test data for several stores"),
    (r"the suite's document is for a runtime of one JSON connection and no other", "refused",
     "the test runner: a JSON document for a chain of mappings"),
    (r"^multi-execution service", "refused", "the test runner: a multi-execution service"),
    (r"^a mapping's (legacy )?test$", "refused", "the test runner: a mapping's tests"),
    (r"^a function's test$", "refused", "the test runner: a function's tests"),
    (r"data for the store \S+: Relation \(", "refused", "the test runner: test data given as a relation's rows"),
    (r"data for the store \S+: ModelStore \(", "refused",
     "the test runner: test data given as a model store's instances"),
    (r"^compile: .*Unknown type: '[^']*~[^']*'", "refused", "a Measure's unit as a type"),
    (r"^a service's legacy test$", "refused", "the test runner: a service's legacy test"),
    (r"^a persistence's test$", "refused", "persistence, out of the program's scope"),
    (r", a file lite leaves out$", "refused", "a file lite leaves out"),
    (r"^compile: (?:\w+: )?", "refused", None),
    (r"^harness: (?:\w+: )?", "refused", None),
    (r"no class admits the body", "refused", "a service whose query takes a parameter"),
    # a class the mapping could not be read for says why after the dispatch's own words: the reason is the cause
    (r"PropertyMapping 'EnumeratedColumn' for property '[^']*' is not supported under ~groupBy", "refused",
     "an enumeration property under a mapping's ~groupBy"),
    (r"failed to normalize this class: ", "refused", None),
    (r"has 0 mappings binding class .*class-query dispatch needs exactly one", "refused",
     "no mapping of the test runtime binds the class"),
    (r"has \d+ mappings binding class .*class-query dispatch needs exactly one", "refused",
     "several mappings of the runtime bind the class"),
    (r"closing quote and the next comma", "refused", "test data: a quoted CSV cell"),
    (r"^execute: property '[^']*' of class '[^']*' is not mapped in mapping", "refused",
     "a property lite finds no mapping for"),
    (r"^execute: class '[^']*' is not mapped in mapping", "refused", "a class lite finds no mapping for"),
    (r"multi-hop navigation \S+ through an embedded/slot head", "refused",
     "a property two steps past a nested or embedded object"),
    (r"class-typed property '[^']*' used as a whole value is graph output", "refused",
     "a model-to-model object used as a whole value"),
    (r"routed to a non-root mapping set", "refused", "a property lite looks for in another mapping of the class"),
    (r"milestone filter pushdown through TypedGroupBy", "refused", "a mapping's ~groupBy over a milestoned table"),
    (r"union key thread '[^']*' reads column", "refused", "a union of mappings with ~groupBy or ~distinct"),
    (r"names member set '[^']*', which mapping .* do not bind", "refused", "a union that names a set lite does not have"),
    (r"reference names unresolvable even after isolation", "refused", "a column lite loses after a join"),
    (r"expected StrictTime, got String", "refused", "a StrictTime property over a column lite reads as text"),
    (r"does not bind to a connection", "refused", "the query reads a store the test runtime does not bind"),
    (r"an instance literal has no row scope", "refused", "an instance literal with no row scope"),
    (r"^execute: association '[^']*' is not mapped in mapping", "refused", "an association lite finds no mapping for"),
    (r"is an instance of a class: reading an instance as a value", "refused", "an object read as a value"),
    (r"unknown function", "refused", "a function lite does not have"),
    (r"Collection element must have a multiplicity", "refused", "a collection of optional values"),
]
_CAUSES = [(re.compile(rx), v, c) for rx, v, c in CAUSES]


def classify(kind: str, reason: str, feature: str | None = None) -> tuple[str, str]:
    if kind == "pass":
        return "same", ""
    if feature is not None:
        return "refused", feature
    words = reason
    for rx, verdict, cause in _CAUSES:
        m = rx.search(reason)
        if m and cause is not None:
            return verdict, cause
        if m:
            words = reason[m.end():]
            break
    return "refused", "unnamed: " + re.sub(r"\d+", "N", words)[:80].strip()


def read_ledgers(directory: Path) -> list[tuple[str, str, str]]:
    """(test, kind, reason) for every line of the run's four ledgers."""
    out = []
    for kind in ("pass", "fail", "skipped", "notrun"):
        path = directory / f"stress-suites-{kind}.txt"
        for line in path.read_text(encoding="utf-8").splitlines():
            if not line.strip():
                continue
            test, _, reason = line.partition(" :: ")
            out.append((test.strip(), kind, reason.strip()))
    return out


def read_refused(directory: Path) -> dict[str, str]:
    """The feature's id of every test the product refused for one it names."""
    lines = (directory / "stress-suites-refused.txt").read_text(encoding="utf-8").splitlines()
    return dict(line.split("\t") for line in lines)


def testable(test: str) -> str:
    return test.split(" / ")[0]


def slug(name: str) -> str:
    """A feature's id from its name in executed.py or stacking.py: `A2  join chain` -> `a2-join-chain`."""
    return re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")


def family(name: str) -> str:
    code = name.split()[0]
    words = name[len(code):].strip()
    if code == "--":
        return "milestoning" if words == "milestoning" else "store"
    if code == "Q1":
        return "parameters" if words.startswith("parameter") else "query"
    table = {"A": "mapping", "B": "mapping", "C2": "mapping", "C5": "mapping", "D": "store", "E2": "model-to-model",
             "E3": "cross-store", "E4": "mapping", "E5": "relation mapping", "E6": "mapping", "U": "mapping",
             "O9": "store", "S9": "semi-structured", "Q": "query", "Q4": "query", "M3": "milestoning",
             "M5": "model-to-model", "R6": "relation mapping", "C8": "constraints", "T8": "tests", "V8": "service",
             "CM": "class mapping", "NJ": "nested JSON"}
    for key in (code, code[0]):
        if key in table:
            return table[key]
    raise SystemExit(f"parity.py: no family for the feature '{name}': add its code to family()")


def engine_verdict(name: str, quarantine) -> str:
    if name in quarantine.ENGINE_QUARANTINE:
        return quarantine.ENGINE_QUARANTINE[name][0]
    if name in quarantine.HANGS:
        return "hangs"
    if name in quarantine.LITE_ONLY:
        return "not run"
    return "same"


def write(directory: Path, rows_out: Path, features_out: Path) -> None:
    import classmap
    import executed
    import model
    import nested
    import quarantine
    import stacking

    c = model.load()
    specs = executed.all_specs(c)
    engine_bad = set(quarantine.ENGINE_QUARANTINE) | set(quarantine.HANGS)
    constructs = stacking.profile(c, specs, set())
    for name, feats in executed.by_service(c, specs).items():
        constructs[name] |= feats
    mapped = {f"stress::{m.name}": set(classmap.feature_names(m)) for m in classmap.models()} | nested.features()
    constructs.update(mapped)

    refused = read_refused(directory)
    rows = []
    seen = set()
    for test, kind, reason in sorted(read_ledgers(directory)):
        if test in seen:
            raise SystemExit(f"parity.py: the run names {test} twice")
        seen.add(test)
        verdict, cause = classify(kind, reason, refused.get(test))
        name = testable(test)
        feats = " ".join(sorted(slug(f) for f in constructs.get(name, ())))
        rows.append((test, engine_verdict(name, quarantine), verdict, cause, feats))
    _write_tsv(rows_out, "the stress corpus on legend-lite, a row a test", ROWS_HEADER, rows)

    # a testable counts for lite when every one of its tests is the same
    worst: dict[str, str] = {}
    causes: dict[str, set[str]] = defaultdict(set)
    for test, _engine, verdict, cause, _f in rows:
        name = testable(test)
        if verdict != "same":
            worst[name] = "wrong" if "wrong" in (verdict, worst.get(name)) else "refused"
            causes[name].add(cause)
    ran = {testable(r[0]) for r in rows}
    never = ({s.name for s in specs} | set(mapped)) - ran
    if never:
        raise SystemExit(f"parity.py: the run has no row for {len(never)} services the generators emit: "
                         f"{sorted(never)[:5]}")

    def reached(bad: set[str]) -> set[str]:
        """The features a testable outside `bad` reaches: executed.py's, stacking.py's constructs, and
        classmap.py's choices and nested.py's shapes."""
        out = {n for n, ok, _w in executed.report(c, specs, bad) if ok}
        out |= {f for name, feats in mapped.items() if name not in bad for f in feats}
        return out | {f for feats in stacking.profile(c, specs, bad).values() for f in feats}

    untestable = {n for n, ok, _w in executed.report(c, specs, engine_bad) if ok is None}
    names = sorted({n for n, _ok, _w in executed.report(c, specs, engine_bad)}
                   | {f for feats in constructs.values() for f in feats})
    ids = Counter(slug(n) for n in names)
    twice = [i for i, n in ids.items() if n > 1]
    if twice:
        raise SystemExit(f"parity.py: two features share an id: {twice}")

    unknown = sorted(set(refused.values()) - set(ids))
    if unknown:
        raise SystemExit(f"parity.py: a refusal names no feature of the catalog: {unknown} (CatalogFeature.java)")

    on_engine = reached(engine_bad)
    right = reached(engine_bad | set(worst))
    answered = reached(engine_bad | {n for n, v in worst.items() if v == "refused"})
    # what blocks a feature lite does not get right: the causes whose testables, counted as the same, give it back
    blockers: dict[str, list[str]] = defaultdict(list)
    for cause in sorted({x for cs in causes.values() for x in cs}):
        freed = {n for n, cs in causes.items() if cs == {cause}}
        for f in reached(engine_bad | (set(worst) - freed)) - right:
            blockers[f].append(cause)

    features = []
    for name in names:
        if name in untestable:
            engine, duckdb = "cannot be tested", "-"
        elif name not in on_engine:
            engine, duckdb = "no test", "no test"
        else:
            engine = "tested"
            duckdb = "right" if name in right else "wrong" if name in answered else "refused"
        why = "" if duckdb in ("right", "-", "no test") else "; ".join(blockers.get(name, ["several causes"]))
        features.append((slug(name), family(name), "in", name, engine, duckdb, why))
    features.sort()
    _write_tsv(features_out, "the stress corpus's features, a row a feature", FEATURES_HEADER, features)


def write_emit(rows_out: Path, models: Path, verdicts: Path) -> None:
    features = {}
    for line in models.read_text(encoding="utf-8").splitlines():
        cells = line.split("\t")
        features[cells[0]] = cells[3]
    rows = []
    for line in verdicts.read_text(encoding="utf-8").splitlines():
        model, test, kind, reason, feature = line.split("\t")
        verdict, cause = classify(kind, reason, feature or None)
        engine = "same"
        if (model, test) in EMIT_FAILS:
            # a model's compile fails where lite refuses it; a test's assertion, where lite's answer is another
            engine = "fails, as written to"
            failed = kind == "fail" if test == "compile" else verdict == "wrong"
            if failed:
                verdict, cause = "same", ""
            elif kind == "pass":
                verdict, cause = "wrong", "lite passes what is written to fail"
        elif (model, test) in EMIT_NOT_COMPILED:
            engine = "not run"
        rows.append((model, test, engine, verdict, cause, features[model]))
    keys = {r[:2] for r in rows}
    if len(keys) != len(rows) or (EMIT_FAILS | EMIT_NOT_COMPILED) - keys or {r[0] for r in rows} != set(features):
        raise SystemExit("parity.py: a model with no row, a test named twice, or a test named here that is not run")
    _write_tsv(rows_out, "legend-engine's engine model integration tests on legend-lite", EMIT_HEADER, sorted(rows))


def _write_tsv(path: Path, what: str, header: list[str], rows) -> None:
    lines = [f"# {what} (scripts/corpus/parity.py; bazel run //scripts/corpus:update_parity)", "\t".join(header)]
    for row in rows:
        if any("\t" in cell or "\n" in cell for cell in row):
            raise SystemExit(f"parity.py: a cell holds a tab or a line break: {row}")
        lines.append("\t".join(row))
    path.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")


def read_tsv(path: Path, header: list[str]) -> list[dict[str, str]]:
    out = []
    lines = path.read_text(encoding="utf-8").splitlines()
    if lines[1].split("\t") != header:
        raise SystemExit(f"parity.py: {path.name}'s columns are not {header}")
    for line in lines[2:]:
        cells = line.split("\t")
        out.append(dict(zip(header, cells + [""] * (len(header) - len(cells)))))
    return out


def scoreboard(rows: list[dict[str, str]], features: list[dict[str, str]], emit: list[dict[str, str]]) -> list[str]:
    out = []
    scoped = [f for f in features if f["scope"] == "in" and f["duckdb"] != "-"]
    by = Counter(f["duckdb"] for f in scoped)
    # a pair counts when one testable reaches both: on legend-engine when it is not quarantined, in lite when
    # besides every one of its tests is the same
    per: dict[str, list[dict[str, str]]] = defaultdict(list)
    for r in rows:
        per[testable(r["test"])].append(r)
    engine_pairs, lite_pairs = set(), set()
    for name, rs in per.items():
        feats = sorted(set(rs[0]["features"].split()))
        if not feats or rs[0]["engine"] != "same":
            continue
        pairs = set(combinations(feats, 2))
        engine_pairs |= pairs
        if all(r["duckdb"] == "same" for r in rs):
            lite_pairs |= pairs
    out.append(f"features in scope {len(scoped)}: right in lite {by['right']}, refused {by['refused']}, "
               f"wrong {by['wrong']}, no test {by['no test']}; pairs right in lite {len(lite_pairs)} of "
               f"{len(engine_pairs)}")
    verdicts = Counter(r["duckdb"] for r in rows)
    out.append(f"tests {len(rows)}: same {verdicts['same']}, refused {verdicts['refused']}, wrong {verdicts['wrong']}")
    out.append("")
    out.append("THE WORK LIST: the tests lite does not answer the same, by cause")
    causes = Counter((r["duckdb"], r["cause"]) for r in rows if r["duckdb"] != "same")
    also = Counter((r["duckdb"], r["cause"]) for r in rows if r["duckdb"] != "same" and r["engine"] != "same")
    blocked = Counter(c for f in scoped for c in f["blocked by"].split("; ") if c)
    for (verdict, cause), n in sorted(causes.items(), key=lambda kv: (-kv[1], kv[0])):
        notes = []
        if blocked[cause]:
            notes.append(f"blocks {blocked[cause]} features")
        if also[(verdict, cause)]:
            notes.append(f"{also[(verdict, cause)]} where legend-engine differs from the calculator too")
        out.append(f"  {n:5d}  {verdict:8s} {cause}" + (f"   ({'; '.join(notes)})" if notes else ""))
    out.append("")
    out.append("THE FEATURES lite does not get right")
    for f in scoped:
        if f["duckdb"] not in ("right",):
            out.append(f"  {f['duckdb']:8s} {f['family']:16s} {f['name']:44s} {f['blocked by']}")
    out.append("")
    out.append("THE FLOOR: legend-engine's own model tests (-- --emit lists each cause's tests)")
    out += emit_board(emit, False)
    return out


def emit_counts(rows: list[dict[str, str]]) -> str:
    """The floor's counts: the tests in the program's scope, and the models that compile."""
    tests = [r for r in rows if r["test"] != "compile" and "out of the program's scope" not in r["cause"]]
    compiles = [r for r in rows if r["test"] == "compile" and r["engine"] != "not run"]
    by = Counter(r["duckdb"] for r in tests)
    return (f"EMIT: tests {len(tests)}: same {by['same']}, refused {by['refused']}, wrong {by['wrong']}; "
            f"models compiled as legend-engine does {sum(r['duckdb'] == 'same' for r in compiles)} of {len(compiles)}")


def emit_board(rows: list[dict[str, str]], tests: bool) -> list[str]:
    """The floor's causes, and with `tests` each one's tests."""
    out = [emit_counts(rows)]
    per: dict[tuple[str, str], list[dict[str, str]]] = defaultdict(list)
    for r in rows:
        if r["duckdb"] != "same":
            per[(r["duckdb"], r["cause"])].append(r)
    for (verdict, cause), rs in sorted(per.items(), key=lambda kv: (-len(kv[1]), kv[0])):
        out.append(f"  {len(rs):5d}  {verdict:8s} {cause}")
        if tests:
            out += [f"           {r['model']}  {r['test']}" for r in rs]
    return out


def main() -> None:
    args = sys.argv[1:]
    if args and args[0] == "--write-emit":
        write_emit(Path(args[1]), Path(args[2]), Path(args[3]))
        return
    if args and args[0] == "--write":
        # the two files to write, then the run's ledgers (one directory holds them)
        rows_out, features_out = Path(args[1]), Path(args[2])
        directories = {Path(a).parent for a in args[3:]}
        if len(directories) != 1:
            raise SystemExit(f"parity.py: the run's ledgers are in one directory, not {sorted(map(str, directories))}")
        write(directories.pop(), rows_out, features_out)
        return
    rows = read_tsv(PINNED / "stress-rows.tsv", ROWS_HEADER)
    features = read_tsv(PINNED / "features.tsv", FEATURES_HEADER)
    emit = read_tsv(PINNED / "emit-rows.tsv", EMIT_HEADER)
    if args and args[0] == "--emit":
        print("\n".join(emit_board(emit, True)))
        return
    if args and args[0] in ("--cause", "--feature"):
        want = " ".join(args[1:])
        hits = [r for r in rows if (want in r["cause"] if args[0] == "--cause" else want in r["features"].split())]
        for r in hits:
            print("\t".join(r[k] for k in ROWS_HEADER[:4]))
        print(f"\n{len(hits)} rows", file=sys.stderr)
        return
    print("\n".join(scoreboard(rows, features, emit)))


if __name__ == "__main__":
    main()
