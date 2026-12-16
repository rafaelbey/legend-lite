"""legend_java_library: every first-party java_library, with the null gate built in (Bazel workplan P1-20).

One place for what each library's javac gets, so a module cannot drift from the others: NullAway's plugin and flags
(//tools/nullaway) unless the target opts out, and LEGEND_JAVACOPTS, the options every first-party library shares
(where P3-28 turns on Error Prone's locale checks). Private by default: a library is visible outside its package
only when its BUILD file says to whom. Both macros check that the package may use every Maven pool its
dependencies name (tools/deps/pools.bzl, Bazel workplan P1-25).
"""

load("@rules_java//java:defs.bzl", "java_binary", "java_library")
load("//tools/deps:pools.bzl", "check_pool_use")
load("//tools/nullaway:defs.bzl", "NULLAWAY_OPTS", "NULLAWAY_PLUGIN")

# The javac options every first-party library shares, null gate or not.
# Error Prone on every first-party library and binary (Bazel workplan P3-28): a case mapping or a format with no
# locale does not compile (the machine's locale would decide it; Locale.ROOT says so).
LEGEND_JAVACOPTS = [
    "-Xep:StringCaseLocaleUsage:ERROR",
    "-Xep:DefaultLocale:ERROR",
]

def legend_java_library(name, nullaway = True, visibility = ["//visibility:private"], javacopts = [], plugins = [], **kwargs):
    """A java_library with the repository's javac options and, unless `nullaway = False`, the null gate.

    Args:
        name: the target.
        nullaway: False for a library not yet written to the null discipline; its BUILD file says why.
        visibility: private unless given.
        javacopts: added after the shared options.
        plugins: added after NullAway's.
        **kwargs: everything else java_library takes.
    """
    check_pool_use(name, kwargs.get("deps", []), kwargs.get("runtime_deps", []), kwargs.get("exports", []))
    java_library(
        name = name,
        # after NullAway's options, whose -XepDisableAllChecks would otherwise switch the shared checks off
        javacopts = (NULLAWAY_OPTS if nullaway else []) + LEGEND_JAVACOPTS + javacopts,
        plugins = ([NULLAWAY_PLUGIN] if nullaway else []) + plugins,
        visibility = visibility,
        **kwargs
    )

def legend_java_binary(name, javacopts = [], data = [], jvm_flags = [], **kwargs):
    """A java_binary with the repository's javac options and the Maven pool check (no null gate: a binary's own
    sources are a main class; its libraries carry the gate), and DuckDB's library.

    DuckDB's C library rides every binary by path, as it rides every junit_test (tools/junit/defs.bzl): a binary that
    reaches the product's DuckDB reads it through that file, which no jar carries (the serving path's step 8,
    2026-12-14). `bazel run` starts a binary in its runfiles' main folder, where the file's root path names it.

    Args:
        name: the target.
        javacopts: added after the shared options.
        data: the binary's data; DuckDB's library is added.
        jvm_flags: after the library's property and the downcalls' permission.
        **kwargs: everything else java_binary takes.
    """
    check_pool_use(name, kwargs.get("deps", []), kwargs.get("runtime_deps", []))
    java_binary(
        name = name,
        javacopts = LEGEND_JAVACOPTS + javacopts,
        data = data + ([] if "//duckdb:library" in data else ["//duckdb:library"]),
        jvm_flags = [
            "-Dlegend.duckdb.library=$(rootpath //duckdb:library)",
            "--enable-native-access=ALL-UNNAMED",
        ] + jvm_flags,
        **kwargs
    )
