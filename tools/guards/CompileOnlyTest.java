package com.legend.tools.guards;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.testing.Runfile;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * THE BUILD IS ONLY COMPILES (docs/BUILD_REBUILD_DESIGN_2026_10_05.md, step 1). The build targets (//:java, //:web,
 * //:wasm, //:native) may perform only compiles and the file plumbing compiles need. A generator, a test, a
 * measurement or a validation that becomes part of one of them fails here, naming the target. The report lists every
 * action each build target's closure registers, by rule kind and mnemonic (compile_only.bzl, action_kinds_report).
 *
 * <p>An action that runs a program (it has a command line, as Bazel records) must match its tier's allowlist of
 * (rule kind, mnemonic) PAIRS. One that runs no program (Bazel writes the file, link or tree itself) is plumbing
 * from any rule. A target names its own mnemonic, so the pair includes the rule kind: an honest rule cannot hide
 * behind a mnemonic, and a java_run calling itself "Javac" fails. The rule kind is the name a rule is exported under,
 * so this catches mistakes, not a rule exported under an allowlisted name. A pair joins only as a compile or as
 * plumbing, with its reason. Some pairs appear only on Linux or Windows (CppLink, DefParser, JavaLauncherMaker): CI
 * runs this test on all three.
 *
 * <p>The fixture tier (tools/guards/BUILD.bazel) is what no build target may reach: a genrule, a java_run, a java_run
 * calling itself "Javac", and a target with a validation. The test expects exactly those flagged, so an upgrade of
 * Bazel or its rules that blinds the report fails here.
 */
class CompileOnlyTest {

    /** What every tier that compiles Java does for its libraries. */
    private static final Map<String, String> JAVA_LIBRARY = Map.of(
            "java_library Javac", "compiles Java",
            "java_library Turbine", "a library's header jar, what its dependents compile against",
            "java_library JavaSourceJar", "a library's source jar, registered beside its compile",
            "java_library JavaResourceJar", "a library's resources, packed into its jar");

    /** Tier -> "rule kind mnemonic" -> why it belongs in a build. Only actions that run a program are listed. */
    private static final Map<String, Map<String, String>> ALLOWED = Map.of(
            "java", with(JAVA_LIBRARY, Map.of(
                    "java_import JavaIjar", "Bazel's interface jar of a product jar (http_jar, tools/deps/jars.bzl)",
                    "java_binary Javac", "a binary's own class jar (empty: the servers have no sources)",
                    "java_binary JavaSourceJar", "a binary's source jar, registered beside its compile",
                    // a binary's packaging: registered, never built by //:java, which takes only the classpath jars
                    "java_binary JavaDeployJar", "the deploy jar: registered, never built by //:java",
                    "java_binary JavaSingleJar", "the single-jar step: registered, never built by //:java",
                    "java_binary JavaLauncherMaker", "the Windows launcher: registered, never built by //:java",
                    // 2026-11-03 (docs/rust-port/PHASE1.md, the DuckDB switch; rust/RETIRED_TESTS.md): //core:ffi
                    // carries the Rust compiler library as data, so the product compiles Rust
                    "rust_library Rustc", "compiles a crate of the Rust compiler library (rust/)",
                    "rust_cdylib_library Rustc", "compiles the Rust compiler library, liblite_ffi, that //core:ffi"
                            + " loads")),
            "wasm", with(JAVA_LIBRARY, Map.of(
                    "jvm_import CreateCompileJar", "rules_jvm_external's compile-only copy of a TeaVM jar",
                    "_teavm_wasm TeaVM", "compiles Java to WebAssembly")),
            "native", with(JAVA_LIBRARY, Map.of(
                    "_native_image NativeImage",
                    "compiles the database server to a native executable, and the compiler to a native library",
                    "jvm_import CreateCompileJar", "rules_jvm_external's compile-only copy of a jar the compiler's"
                            + " native library compiles against: GraalVM's native-image API, and TeaVM's, which"
                            + " //wasm:boundary names",
                    "cc_library CppCompile", "compiles zlib, which the native image links",
                    "cc_library CppArchive", "archives zlib for the image (libz.a)",
                    "cc_library CppLink", "zlib's shared library: registered on Linux and Windows, unused",
                    "cc_library DefParser", "zlib's DLL export list: registered on Windows (MSVC), unused",
                    // 2026-11-03 (docs/rust-port/PHASE1.md, the DuckDB switch): the compiler's native library calls
                    // the Rust compiler library through //core:ffi, which carries it as data
                    "rust_library Rustc", "compiles a crate of the Rust compiler library (rust/)",
                    "rust_cdylib_library Rustc", "compiles the Rust compiler library, liblite_ffi, that //core:ffi"
                            + " loads")),
            "web", Map.of(
                    "_esbuild_bundle Esbuild", "esbuild's native binary bundles TypeScript (tools/js/esbuild.bzl)",
                    "_copy_to_bin CopyFile", "a source file copied into the output tree for esbuild",
                    "js_library CopyFile", "a source file copied into the output tree",
                    "npm_package_store_internal NpmPackageExtract", "an npm package unpacked from its tarball"),
            // an honest compile beside the fixtures is not flagged
            "fixture", Map.of(
                    "java_library Javac", "the fixtures' empty library",
                    "java_library JavaSourceJar", "the fixtures' empty library"));

    /**
     * Tier -> the compile it must show, so an empty or broken report cannot pass. No "wasm" since 2026-11-03 (the Rust
     * port's phase 1, docs/rust-port/PHASE1.md §5, reviewed): //:wasm's two modules are FROZEN files TeaVM built
     * last, so the tier registers no action at all -- nothing to show and, with ALLOWED's "wasm" kept, nothing that
     * could hide; the Rust wasm32 build brings its signature back.
     */
    private static final Map<String, String> SIGNATURE = Map.of(
            "java", "java_library Javac",
            "web", "_esbuild_bundle Esbuild",
            "native", "_native_image NativeImage");

    /**
     * Tier -> a tool its walk must stop at, as an exec-configuration target. If the walk goes through it instead,
     * Bazel's naming of exec configurations changed. NullAway is every first-party library's javac plugin. No "wasm"
     * since 2026-11-03: its frozen modules compile nothing, so its walk reaches no javac plugin (SIGNATURE's reason).
     */
    private static final Map<String, String> SKIPS = Map.of(
            "java", "//tools/nullaway:nullaway",
            "native", "//tools/nullaway:nullaway");

    /**
     * A product target a walk may also meet as an exec-configuration tool, with its reason. 2026-11-03
     * (docs/rust-port/PHASE1.md, the DuckDB switch; rust/RETIRED_TESTS.md): java_run (tools/java_run/defs.bzl) loads
     * the Rust compiler library into the program it runs at build time, so it is built for the exec platform there;
     * the product's own build of it (//core:ffi's data) is walked like any other, its Rustc pairs in ALLOWED.
     */
    private static final Set<String> PRODUCT_TOOLS = Set.of("//rust/lite-ffi:lite_ffi");

    /**
     * The first-party targets outside {@code //tools} that an action takes as a tool, each with its reason: a file a
     * build program loads on the machine it runs on, built by no first-party compile. A closed list: anything else
     * the walk skips outside {@code //tools} is the product taken for a tool.
     */
    private static final Map<String, String> PRODUCT_FILES_AS_TOOLS = Map.of(
            // 2026-12-15, the serving path's phase 6 (PR #316): the product reads DuckDB through its C library, so a
            // _java_run program that reaches the product's DuckDB loads the library for the machine the action runs
            // on, as it runs on that machine's Java runtime (tools/java_run/defs.bzl, _duckdb_library)
            "//duckdb:library", "DuckDB's C library, a file out of DuckDB's own jar (jar_entry): no compile of ours");

    /** The fixture tier's targets, and the pair each must be flagged for. */
    private static final Map<String, String> FIXTURES = Map.of(
            "//tools/guards:compile_only_fixture_genrule", "genrule Genrule",
            "//tools/guards:compile_only_fixture_generator", "_java_run JavaRun",
            "//tools/guards:compile_only_fixture_impostor", "_java_run Javac",
            "//tools/guards:compile_only_fixture_validated", "compile_only_validated_fixture Validation");

    private static Map<String, String> with(Map<String, String> a, Map<String, String> b) {
        Map<String, String> all = new TreeMap<>(a);
        all.putAll(b);
        return all;
    }

    /** The report, by tier: the pairs it shows, the offenders (pair -> targets), the exec targets it skipped. */
    private static final class Report {
        final List<String> lines;
        final Map<String, Set<String>> seen = new TreeMap<>();
        final Map<String, Map<String, Set<String>>> offenders = new TreeMap<>();
        final Map<String, Set<String>> skipped = new TreeMap<>();

        Report() throws IOException {
            lines = Files.readAllLines(Runfile.of(System.getenv("BUILD_ACTION_KINDS")));
            for (String line : lines) {
                if (line.isBlank()) continue;
                String[] f = line.split("\t");
                if (f[1].equals("#exec-skipped")) {
                    skipped.computeIfAbsent(f[0], k -> new TreeSet<>()).add(label(f[2]));
                    continue;
                }
                String pair = f[2] + " " + f[1];
                seen.computeIfAbsent(f[0], k -> new TreeSet<>()).add(pair);
                // an action with no command line runs no program (Bazel writes the file, link or tree itself):
                // plumbing from any rule, on any platform. Bazel records this (the report's last column); a mnemonic
                // cannot fake it. A validation line carries no such column: it always runs a program.
                boolean runsProgram = f.length < 5 || !f[4].equals("none");
                if (runsProgram && !ALLOWED.getOrDefault(f[0], Map.of()).containsKey(pair)) {
                    offenders.computeIfAbsent(f[0], k -> new TreeMap<>())
                            .computeIfAbsent(pair, k -> new TreeSet<>()).add(label(f[3]));
                }
            }
        }

        String whole() {
            return "\nthe whole report:\n" + String.join("\n", lines);
        }

        /** "@@//a:b" -> "//a:b": the main repository's labels as BUILD files write them. */
        private static String label(String s) {
            return s.startsWith("@@//") ? s.substring(2) : s;
        }
    }

    @Test
    void theBuildTargetsOnlyCompile() throws IOException {
        Report report = new Report();
        List<String> problems = new ArrayList<>();
        SKIPS.forEach((tier, tool) -> {
            if (!report.skipped.getOrDefault(tier, Set.of()).contains(tool)) {
                problems.add(tier + " did not stop at the tool " + tool + ": the exec test no longer matches");
            }
        });
        // the walk must never take the product for a tool: every first-party target it skipped is under //tools, or
        // is one of the named files a build program loads (PRODUCT_FILES_AS_TOOLS)
        report.skipped.forEach((tier, labels) -> labels.stream()
                .filter(l -> l.startsWith("//") && !l.startsWith("//tools/") && !PRODUCT_TOOLS.contains(l)
                        && !PRODUCT_FILES_AS_TOOLS.containsKey(l))
                .forEach(l -> problems.add(tier + " skipped " + l + " as an exec-configuration tool")));
        // NO NODE IN THE BUILD: esbuild runs natively (tools/js/esbuild.bzl). A js_binary is Node's launcher, so any
        // rule of that kind in a build target means Node is back. Node run as some allowlisted kind's exec tool would
        // not show here, but an unlisted kind is an offender anyway.
        report.seen.forEach((tier, pairs) -> pairs.stream().filter(p -> p.startsWith("js_binary "))
                .forEach(p -> problems.add(tier + " runs Node: " + p)));
        // a java_binary is walked only to its runtime classpath (compile_only.bzl), which is what //:java takes; in
        // another tier its data and launcher would go unchecked
        report.seen.forEach((tier, pairs) -> pairs.stream()
                .filter(p -> p.startsWith("java_binary ") && !tier.equals("java") && !tier.equals("fixture"))
                .forEach(p -> problems.add(tier + " has a java_binary: " + p)));
        SIGNATURE.forEach((tier, pair) -> {
            if (!report.seen.getOrDefault(tier, Set.of()).contains(pair)) problems.add(tier + " shows no " + pair);
        });
        assertTrue(problems.isEmpty(), "the report is not looking at the build: " + problems + report.whole());
        Map<String, Map<String, Set<String>>> offenders = new TreeMap<>(report.offenders);
        offenders.remove("fixture");
        assertEquals(Map.of(), offenders,
                "the build targets perform actions that are not compiles (move them to a generator, test or check)"
                        + report.whole());
    }

    @Test
    void theFixturesAreFlaggedExactly() throws IOException {
        Report report = new Report();
        Map<String, Set<String>> expected = new TreeMap<>();
        FIXTURES.forEach((target, pair) -> expected.computeIfAbsent(pair, k -> new TreeSet<>()).add(target));
        assertEquals(expected, report.offenders.getOrDefault("fixture", Map.of()),
                "the guard no longer flags exactly what it exists to catch (did a Bazel or rules upgrade change what "
                        + "the report sees?)" + report.whole());
    }
}
