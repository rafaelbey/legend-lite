// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend;

import com.legend.testing.SourceFiles;
import com.legend.testing.Runfile;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

/**
 * THE ORDER RULING, PINNED (user, 2026-09-20): product SQL carries NO
 * ordering the query did not ask for — general queries are never slowed
 * down for tests that lean on H2's insertion order. The emulation of that
 * order (the {@code StableScanOrder} pass threading a scan ordinal through
 * frames, positional reads and order-sensitive string joins) is a
 * TEST-LANE FEATURE: it exists, it is never dropped, and it is switched on
 * ONLY by the corpus lanes' build flags (spec/corpus.bzl) through
 * {@code legend.exec.engineScanOrder}.
 *
 * <p>Three pins, each an exact set so a drift in either direction is loud:
 * <ol>
 *   <li>the scan-order key ({@code SqlExpr.RowOrder}) is minted in exactly
 *       the files that own it — the key owner, the test-lane pass, and the
 *       explode-to-union rewrite that keys its legs (plus the two rewrites
 *       that re-spell an existing key: pivot unqualifying, alias prefixing);</li>
 *   <li>the test-lane pass is installed in exactly one place, behind the
 *       switch, and the switch is READ once in product and SET nowhere in
 *       product;</li>
 *   <li>the always-on assert-boundary order ({@code ScanOrder.stabilize})
 *       is applied from exactly the test-lane pass and the assert canon
 *       wrap — never from a product render path.</li>
 * </ol>
 */
@Tag("guardrail")
class TestLaneOrderGuardrailTest {

    private static final Pattern ROW_ORDER_MINT =
            Pattern.compile("new (?:com\\.legend\\.sql\\.)?SqlExpr\\.RowOrder\\(");
    private static final Pattern PASS_INSTALL = Pattern.compile("new StableScanOrder\\(\\)");
    private static final Pattern SWITCH_READ = Pattern.compile(
            "Boolean\\.getBoolean\\(\"legend\\.exec\\.engineScanOrder\"\\)");
    private static final Pattern SWITCH_LITERAL = Pattern.compile("legend\\.exec\\.engineScanOrder");
    private static final Pattern STABILIZE = Pattern.compile("ScanOrder\\.stabilize\\(");

    @Test
    void rowOrderIsMintedOnlyByItsOwners() throws IOException {
        assertEquals(new TreeSet<>(List.of(
                // AliasPrefix re-spells an EXISTING key under the frame's alias prefix
                // (never adds one); UnqualifyPivotArgs likewise re-spells
                "com/legend/sql/AliasPrefix.java",
                // 2026-10-18, the plan path program's step 1b (docs/PLAN_PATH_PROGRAM_2026_10_17.md §3): MirJson.readExpr rebuilds a RowOrder the planner wrote into the plan's typed
                // tree (read back exactly); it adds no scan order of its own
                "com/legend/executionplan/MirJson.java",
                // LateralExplodeToUnion.java left 2026-11-03 (docs/rust-port/PHASE1.md §4 step 4; rust/RETIRED_TESTS.md):
                // H2 and the engine text, its last users, are the Rust library's, which keys the explode's legs
                // (rust/lite-dialect/src/h2_passes.rs)
                // UnqualifyPivotArgs.java left 2026-11-04 (rust/RETIRED_TESTS.md): DuckDB and Databricks, its users, are
                // the Rust library's (rust/lite-dialect/src/passes.rs re-spells the key as Java did)
                // StableScanOrder.java left 2026-11-04 (the last switch; rust/RETIRED_TESTS.md): the pass is the Rust
                // library's (rust/lite-dialect/src/scan_order.rs); the Java class keeps only its count (in the
                // compatibility edge since main's W6, com/legend/edge/StableScanOrder.java, merged 2026-11-30)
                "com/legend/sql/ScanOrder.java")),
                filesMatching(ROW_ORDER_MINT),
                "SqlExpr.RowOrder is minted outside its owners: a product path is adding a"
                + " scan order the query did not ask for (user ruling 2026-09-20) — the"
                + " emulation belongs to the test-lane pass only");
    }

    @Test
    void emulationIsInstalledOnlyBehindTheSwitch() throws IOException {
        // main's W6 (2026-11-16, merged 2026-11-30): the edge's DuckDB installs it, legend-engine's scan order being
        // compatibility. On the port the edge's dialects are the Rust library's in its upstream style (the owner's
        // ruling 48; stage B's style replay, 2026-11-30): the switch is read where main reads it, the edge's
        // PureText.java -- which hands it to the library in the edge DuckDB's spec at each call -- and no Java source
        // installs the pass: the library's DuckDB installs it (rust/lite-dialect/src/passes.rs, duckdb_passes) behind
        // the switch, which only its upstream style reads (src/upstream.rs). (2026-11-03 to 2026-11-30 the Rust dialect's
        // shim, ffi/RustDialect.java, read it for every dialect.)
        assertEquals(new TreeSet<>(),
                filesMatching(PASS_INSTALL), "StableScanOrder is installed in Java again: DuckDB's pass list is Rust's");
        assertEquals(new TreeSet<>(List.of("com/legend/edge/PureText.java")),
                filesMatching(SWITCH_LITERAL),
                "legend.exec.engineScanOrder is named outside the edge's DuckDB: only the corpus lanes'"
                + " build flags (spec/corpus.bzl) set it, only the edge's DuckDB reads it");
        String duck = Files.readString(Runfile.property("core.duckdb_dialect"));
        assertEquals(1, count(SWITCH_READ, duck), "the switch is read exactly once");
        assertEquals(0, count(Pattern.compile("setProperty\\(\"legend\\.exec\\.engineScanOrder\""), duck),
                "product never sets the switch");
        String passes = Files.readString(Runfile.property("core.duckdb_passes"));
        assertEquals(1, count(Pattern.compile("StableScanOrder::new\\(\\)"), passes),
                "the pass is installed exactly once");
        assertEquals(true, passes.replaceAll("\\s+", " ").contains(
                "if engine_scan_order { ps.push(Box::new(StableScanOrder::new())); }"),
                "the pass must be installed INSIDE the switch's if-block — never unconditionally");
        // the switch is the upstream style's alone: the library reads it only as that style's field
        String style = Files.readString(Runfile.property("core.upstream_rs")).replaceAll("\\s+", " ");
        assertEquals(true, style.contains("matches!( style(d), Style::Upstream { engine_scan_order: true } )"),
                "the scan order is read outside the upstream style: the product's DuckDB runs none (main's W6)");
    }

    @Test
    void assertBoundaryOrderAppliedOnlyFromTheTestSurfaces() throws IOException {
        assertEquals(new TreeSet<>(List.of(
                // 2026-10-18 (the plan path program's step 6, both judges on plans): the judges' canon-ordered side,
                // the assert's own wrap over a plan -- a judge's path, no product render
                // (the driver's until slice 5, 2026-11-09: the test's planner's since)
                "com/legend/testplan/JudgePlans.java",
                // StableScanOrder.java left 2026-11-04 (the last switch; rust/RETIRED_TESTS.md): the test-lane pass is
                // the Rust library's (rust/lite-dialect/src/scan_order.rs stabilizes there)
                "com/legend/lowering/CanonicalRenderSql.java")),
                filesMatching(STABILIZE),
                "ScanOrder.stabilize is applied from a new site: the assert canon wrap and the"
                + " test-lane pass are the only two — a product render path must not order");
    }

    private static TreeSet<String> filesMatching(Pattern p) throws IOException {
        TreeSet<String> out = new TreeSet<>();
        String root = "core/src/main/java";
        for (Path f : mainSources()) {
            if (p.matcher(Files.readString(f)).find()) {
                out.add(SourceFiles.rel(root, f).substring(1));
            }
        }
        return out;
    }

    private static int count(Pattern p, String text) {
        int n = 0;
        Matcher m = p.matcher(text);
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static List<Path> mainSources() throws IOException {
        try (Stream<Path> s = SourceFiles.under("core/src/main/java").stream()) {
            List<Path> out = s.filter(f -> f.toString().endsWith(".java")).toList();
            GuardCoverage.assertFloor("TestLaneOrderGuardrailTest", out.size(), 498);
            return out;
        }
    }
}
