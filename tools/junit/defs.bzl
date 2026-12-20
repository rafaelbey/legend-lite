"""junit_test: the ONE way a test target is declared in this repository.

Every JUnit suite runs through tools/junit/JUnitMain (the JUnit Platform Launcher,
speaking Bazel's test protocol: test.xml, --test_filter, sharding, the premature-exit
file) with the same settings, so no target sets them on its own:

  * the engine's test clock, -Duser.timezone=GMT (legend-engine minted its goldens in GMT);
  * counts always printed, and a run that finds no tests FAILS — a PASSED line
    cannot otherwise tell a full suite from an empty one;
  * the upstream source trees, when asked for, as declared inputs with the
    legend.engine.root.rlocation / legend.pure.root.rlocation properties naming the file at each root
    (ProgramPaths.rootOf);
  * ONE number for memory, `memory_mb` (Bazel workplan P1-21): the scheduler's
    `resources:memory:<n>` tag and the JVM's -Xmx<n>m, so Bazel packs tests by what
    each JVM may actually use, and CI and the desk run the same command line (and
    share cache keys). Set from a measured peak plus headroom: each run prints its
    live heap ("[bazel] heap: live peak ...", in use after a FULL collection since 2026-11-10: until then after any,
    which under G1 counted the old generation's garbage). The rule: the live peak plus half again, at least
    512 MB, rounded up to 256 MB; a lane sized otherwise says why beside it.

`select` is selectors in the JUnit console launcher's vocabulary, e.g.
["--select-package=com.legend"] or ["--select-class=com.legend.rcorpus.MinimalCorpusTest"];
JUnitMain lists every one it accepts, and any other argument fails the run.
"""

load("@rules_java//java:defs.bzl", "java_test")
load("//tools/deps:pools.bzl", "check_pool_use")
load("//tools/java:defs.bzl", "LEGEND_JAVACOPTS")

def junit_test(
        name,
        select,
        memory_mb,
        exclude_tags = [],
        upstream = False,
        jvm_flags = [],
        data = [],
        deps = [],
        runtime_deps = [],
        size = "large",
        tags = [],
        **kwargs):
    check_pool_use(name, deps, runtime_deps, data)  # the package may use each Maven pool named (tools/deps/pools.bzl)
    args = select + ["--exclude-tag=" + t for t in exclude_tags] + ["--fail-if-no-tests"]
    # one clock, one locale, one encoding, everywhere: a test's verdict never depends on the host's.
    # The temp directory is set by JUnitMain from TEST_TMPDIR (the Windows Java launcher does not
    # expand environment variables in jvm_flags).
    for flag in jvm_flags:
        if flag.startswith("-Xmx"):
            fail("%s: the heap is memory_mb, not a jvm_flags -Xmx (one number for the JVM and the scheduler)" % name)
    flags = [
        "-Duser.timezone=GMT",
        "-Duser.language=en",
        "-Duser.country=US",
        "-Dfile.encoding=UTF-8",
        # core calls the Rust library through java.lang.foreign (docs/rust-port/PHASE1.md; com.legend.ffi.Lite): every
        # JVM test may, so none warns on its first downcall
        "--enable-native-access=ALL-UNNAMED",
        # G11 (the goals of record, 2026-11-07): every plan the product door makes survives its JSON (Execution.roundTrip)
        "-Dlegend.plan.roundtrip=true",
        "-Xmx%dm" % memory_mb,
    ] + jvm_flags
    inputs = list(data)
    # the replay referee's H2, legend-engine's own (2.1.214), by path and never on the classpath: every test JVM can
    # open the referee (testbackend/EngineH2Referee; the user, 2026-11-05)
    inputs.append("@h2_engine//jar:file")
    flags.append("-Dlegend.referee.h2.rlocation=$(rlocationpath @h2_engine//jar:file)")
    # DuckDB's C library, by path: the product's DuckDB sessions read DuckDB through it (the serving path's step 8,
    # 2026-12-14; JUnitMain resolves the path to the file the product is told), its downcalls allowed (by the
    # --enable-native-access above: one flag with the Rust library's since the Rust port's merge of main at 5947f98e7b,
    # 2026-12-16; a JVM given the flag twice is the same JVM). A test's own JDBC connection to DuckDB is DuckDB's driver
    # with its jar's copy of the library: another engine
    inputs.append("//duckdb:library")
    flags.append("-Dlegend.duckdb.library.rlocation=$(rlocationpath //duckdb:library)")
    if upstream:
        # each tree by the runfiles path of its root's pom.xml; Upstream resolves it through the runfiles
        # library and takes its directory (Bazel workplan P1-04)
        inputs += [
            "@legend_engine_src//:tree",
            "@legend_engine_src//:pom.xml",
            "@legend_pure_src//:tree",
            "@legend_pure_src//:pom.xml",
        ]
        flags += [
            "-Dlegend.engine.root.rlocation=$(rlocationpath @legend_engine_src//:pom.xml)",
            "-Dlegend.pure.root.rlocation=$(rlocationpath @legend_pure_src//:pom.xml)",
        ]
    java_test(
        name = name,
        size = size,
        main_class = "com.legend.tools.junit.JUnitMain",
        use_testrunner = False,
        args = args,
        jvm_flags = flags,
        tags = tags + ["resources:memory:%d" % memory_mb],
        data = inputs,
        deps = deps,
        # THE SWAP (//core_rust): first on the class path (runtime_deps come before deps), the overlay the build flag
        # names; unset, a target with no jar
        runtime_deps = ["//core_rust:swap"] + runtime_deps + ["//tools/junit"],
        # a test's own sources take the shared javacopts too: the locale checks (P3-28) hold in test code
        javacopts = LEGEND_JAVACOPTS + kwargs.pop("javacopts", []),
        **kwargs
    )
