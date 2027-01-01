// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend;

import com.legend.testing.SourceFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ERROR-SHAPE GUARDRAILS — the Phase-2b lock on the try/catch/finally
 * review, upgraded per NULL_GATE_VERIFICATION G4: broad catches are
 * pinned at EXACT per-file counts (shrink-only, the
 * ObservabilityGuardrailTest shape), the broad-type pattern matches
 * multi-catch in any position, and the two §6.5 rules that were missing
 * (catch-that-returns-a-value, {@code endsWith} on FQN strings) are
 * pinned. Known residual OUTSIDE these rules' static reach:
 * the old runner's {@code unknownTypePull} (deleted) regexed an exception message
 * through a local — retired by the deferred unknown-element
 * rebucketing (typed exception from the resolver), tracked there.
 */
@Tag("guardrail")
class ErrorShapeGuardrailTest {

    /**
     * Broad-catch census at review time — EXACT counts per file, each a
     * reviewed, documented boundary (module drop-and-wall, or-null
     * probes, harness advisory paths). Shrink-only: a new broad catch
     * anywhere, including in these files, fails until reviewed.
     */
    private static final Map<String, Integer> BROAD_CATCH_COUNTS = Map.ofEntries(
            // F3.1b (2026-08-16): isValidJson delegates the VARIANT gate
            // to the platform reader; ANY parse failure means not-JSON —
            // a designed total catch (the reader throws ISE/SIOOBE/NFE
            // on garbage and the set is the reader's business, not the
            // gate's)
            Map.entry("TdsChecker.java", 1),
            // 0 -> 1 (2026-11-11, the B checkpoint's correctness audit, C8): a run's catalog turns end in one loop
            // (SystemDatabase.endTurns) that releases EVERY turn whatever a turn's end throws, marks the catalog
            // broken where it failed, and rethrows the first failure with the later ones suppressed -- a release that
            // never rescues (catching DataError alone left the turns after any other failure locked)
            Map.entry("SystemDatabase.java", 1),
            Map.entry("ClassSources.java", 1),
            // Compiler.java's 2 -> SpecCompiler.java (2026-12-18, the fourth audit of PR #336, M1: the compile
            // check's driver is the type-checker's, SpecCompiler.checkEveryBody, so that the edition's say never
            // leaves it). The same two catches, the same boundary: the check never throws, and walls a body's
            // signature and its typing whatever they raise. Moved, none added; Compiler.java holds none now
            Map.entry("SpecCompiler.java", 2),
            Map.entry("FunctionCompiler.java", 1),
            // (HandleStore.java's 2, the D5 carrier's tunnel: gone 2026-12-13 with the class, PR #276's step 6 -- the
            // one keeper, exec.Keeper, keeps the in-memory databases it kept, with no carrier and no broad catch; the
            // process's pool, exec.ConnectionPool, since 2026-12-20, docs/designs/2026-12-20-commons-pool.md)
            // step 3 (reviewed 2026-10-09, docs/EXECUTION_PLAN_BOUNDARY_2026_10_05.md §9; the audit's S5): the runner's
            // shared sessions close a connection whose setup failed, whatever the failure, and rethrow it as it is, a
            // failed close suppressed on it -- a narrowed list would leak the connection on the next kind
            Map.entry("PlanSessions.java", 1),
            // the dynamic pivot's probe plan (reviewed 2026-10-20, docs/PLAN_PATH_PROGRAM_2026_10_17.md §9): a keyed
            // plan's snapshot sets the session back whatever the work's failure (rolled back, its isolation and
            // auto-commit restored, a failed restore suppressed on it) and rethrows it as it is -- the
            // PlanSessions.java shape; a narrowed list would leave a shared session in an open transaction
            Map.entry("JdbcStatements.java", 1),
            // 0 -> 2 (2026-12-14, the serving path's step 8, PR #276): JdbcStatements' shape, twice, in its twin over
            // DuckDB's C library -- a script's own transaction (inTransaction) and a keyed plan's snapshot each roll back
            // whatever the work's failure, a failed rollback suppressed on it, and rethrow it as it is; a narrowed list
            // would leave a shared session in an open transaction
            Map.entry("DuckDbStatements.java", 2),
            // 4 = the derived/implicit-child PROBE-AND-FALLBACK set
            // (reviewed): navHeadRelation's assoc probe, hopJoin's
            // assoc-vs-slot probe, inlineDerivedCalls' compilable-callee
            // probe, implicitLeaves' child-source probe — each falls back
            // to the next resolution route, never swallows a verdict
            Map.entry("GraphEmission.java", 4),
            // 5 = the HTTP request boundary (reviewed): each handler's
            // catch converts ANY failure into a JSON error response and
            // keeps the server alive — LSP handler, execute, executeSql,
            // diagram (whose response-write fallback is the 5th)
            // 5 -> 6 (2026-09-23, /engine/plan from datacube/dual-plane): a plan
            // call's non-honest failure is a BUG, logged whole and answered
            // "internal": letting it escape dropped the TCP connection and the
            // client saw a socket error with no message
            // 6 -> 5 (2026-09-27, upstream pure/v1 API): /engine/plan deleted with its
            // handler; its bug-vs-honest split moved to LiteV1Api (below)
            // 5 -> 4 (2026-09-29, plan W0.1): /engine/sql deleted with its handler
            Map.entry("LegendHttpServer.java", 4),
            // 1 = the pure/v1 call boundary (2026-09-27): one catch for every upstream
            // call; a non-honest failure is a BUG, logged whole and answered 500 in the
            // engine's error shape, the split /engine/plan's handler made before it
            Map.entry("LiteV1Api.java", 1),
            // 0 -> 1 each (2026-12-25, materialized views' step 3, the trigger, PR #646; its review's two must-fixes),
            // reviewed. CommandRun: a run of several commands, each one's failure its own whatever it is -- named with
            // why, and the rest run, as the page's runner and Python's do; a narrowed list left the run at the first
            // view that lite's SQL refuses with an IllegalStateException. AutoTrigger: what a view reads, asked beside
            // the plan of a load -- whatever its typing raises is its own refresh's to say, never that load's, so the
            // names in its text say whether that refresh is gone on to, and nothing is swallowed. That catch moved to
            // DataProducts 2026-12-27 (AutoTrigger 1 -> 0, DataProducts 0 -> 1, materialized views and data products over
            // classes): a data product's access point is asked the same beside a deployment's plan, by the same function
            Map.entry("CommandRun.java", 1),
            Map.entry("DataProducts.java", 1),
            // 1 = the pure/v1 call boundary's engine half (2026-11-17, lite's API v1 J18): legend-engine's envelope
            // and its catch moved byte for byte from LiteV1Api to the edge; LiteV1Api's one catch above is now lite's
            // own boundary, answering {kind, message, where?, raise?} (a bug logged whole, kind internal, 500)
            Map.entry("EngineEnvelope.java", 1),
            // 2 = the LSP protocol boundary (reviewed): dispatch converts
            // failures to JSON-RPC error responses; rebuild converts a
            // compile crash into published diagnostics
            Map.entry("PureLspServer.java", 2),
            Map.entry("ScanRelations.java", 1),
            // the seedability trial-lowering probe — broad by design,
            // reviewed 2026-08-21 (see the catch-site comment)
            Map.entry("SeedableLets.java", 1),
            // 2026-11-08, the plan-as-data design's step 3 (docs/PLAN_AS_DATA_2026_11_07.md 2.8): the host side read that fails is handed to the judges as the failure of that verdict's sides,
            // moved with the verdict steps from the runner (PlanRunner, 1 -> 0) to the test run (TestRun, 0 -> 1);
            // 2026-11-08, the slice 1 audit (docs/PLAN_AS_DATA_2026_11_07.md section 10): the open program's guarded work -- its failure, a runtime one or an I/O
            // one, handed to the caller once the savepoint is rolled back to (TestRun 1 -> 0, ProgramRunner 0 -> 2:
            // the work without a savepoint and with one); a savepoint statement's own failure is the program's
            Map.entry("ProgramRunner.java", 2),
            // 2026-11-11, the A delta audit's note 11 (docs/DATA_DELIVERY_DESIGN_2026_11_10.md §3 rule 2): a file load's
            // reading undoes what it set on the session (H2's path variable) on every exit, its failure of any kind
            // rethrown with an undo's failure kept beside it -- nothing swallowed
            Map.entry("PlanRunner.java", 1),
            // contract program (2026-08-23): the wire census's
            // INSTRUMENT-ISOLATION catch — measurement must never throw
            // into execution (the Dual.alias lesson); an unreadable
            // ResultSetMetaData is a counted unknown, never a failure
            // (SqlTypeCensus.java 1 -> deleted 2026-11-09, the full audit: the census had no feeder; with its static
            // state, the class went)
            // 0 -> 1 (2026-10-18, the writes design's leg 2, reviewed): Executor.inTransaction's rollback -- any
            // failure of the work (a RuntimeException or an Error) rolls the transaction back and restores
            // autocommit, a failure of either suppressed into it, and is RETHROWN unchanged; never a swallow, never
            // a value. A finally cannot attach the rollback's own failure to the work's (and may not throw).
            // Executor.java's one (the rollback below) moved to Sessions.java with inTransaction, 2026-10-27 (the result
            // boundary program's phase 5, the legacy executor deleted): the same catch, rethrown unchanged
            Map.entry("Sessions.java", 1),
            // 0 -> 3 (2026-12-20, docs/designs/2026-12-20-commons-pool.md: Commons
            // Pool in exec, one pool for every process): the library's borrowObject declares Exception (the unchecked
            // rethrown as they are, the rest wrapped; nothing checked comes from the factory); its invalidateObject
            // declares Exception, dropped on a give-back; and a kind's close, whose failure, checked or not, is dropped,
            // since a give-back never fails the request, whose answer is produced by then. No value is made. (Still 3,
            // 2026-12-21, the Fable review's must-fix 1: a place is given back, never dropped, so the give-back's
            // catch is returnObject's, one helper the cap's close shares; the cap's borrow is refused as Busy.)
            Map.entry("ConnectionPool.java", 3),
            Map.entry("StaticFold.java", 1),
            // 3 -> 4 (2026-08-28 V7 batch 1): the dual channel's decline
            // tunnel — a production-route probe failure becomes a COUNTED
            // per-form decline (CanonicalDivergence.v7Declined), never a
            // swallow and never a verdict (the host verdict of record is
            // computed before the probe runs); the V2/V6 tunnel idiom
            // 4 -> 5 (slice 3 equality half, reviewed): evalSideText's
            // counted-decline boundary — the F2.3 catch inherited from
            // the deleted ExecCallFinder.sideSqlText, same discipline
            // (every failure lands in the RefereeVerify decline census)
            Map.entry("QuotedSpecParser.java", 1),
            // Typer.java's one catch moved with the overload machinery (2026-09-29, plan W1.6)
            Map.entry("Overloads.java", 1),
            Map.entry("ValidateDesugar.java", 2));

    /** Broad type ANYWHERE in the catch parameter — multi-catch included
     * (the first version anchored it first and missed a
     * {@code catch (SQLException | RuntimeException)}). */
    private static final Pattern BROAD_CATCH = Pattern.compile(
            "catch \\(([^)]*)\\)");

    private static final Pattern BROAD_TYPE = Pattern.compile(
            "\\b(?:RuntimeException|Exception|Throwable)\\b");

    /** Designed catch-return sentinels at review time: harness
     * Unsupported buckets, UnfoldableRef isolation, overflow to
     * BigInteger, join-side search. Shrink-only. */
    // re-pinned 2026-08-16 F1.2: harness left src/main (was 20).
    // 13→15 (2026-08-22 V11): the single-query canon's decline tunnel
    // adds two catch-returns (wrapped→bare, bare→fold) — each IS the
    // designed sentinel this guardrail asks for: caught failure →
    // counted rider decline + derived fallback value, never a silent
    // rescue. (prepCanon/runCanon's dead catches returned null and were
    // never in this count.)
    // 15→17 (2026-09-11, batch 7a): the product's test runner turns a
    // platform failure at resolve/typing time into the test's own FAIL
    // result carrying the platform's whole message — the designed sentinel
    // of a test runner (a failing test must never abort the run); the
    // harness had the same two catches before it moved into the product.
    // 31 -> 34 (2026-11-14, merged main 3a217086a (#81): re-measured on the merged tree -- D's 31 (D1.0b's
    // TestDataRoutes at the edge) with #81's three (protocol/ts/TsShow), each a caught failure answered as a value)
    // 34 -> 35 (2026-11-16, W8 of docs/records/d-plan-2026-11-16.md): SavedQueries.answer's refusal arm, the store's designed
    // sentinel as before, now worded by the route (words.apply(r)) -- its return shorter than the matcher's 80 characters,
    // so counted; no new catch
    // 32 -> 33 (2026-12-24, the mapping compile's step 1, docs/designs/2026-12-23-mapping-compile.md):
    // SpecCompiler.checkSet -- a set that extends another asks for its parent's typed function, and where the parent's
    // function raises, the set is typed whole from its own code, as every set was before the step. A designed site: the
    // parent's error stays the parent's, reported where the parent is checked, and the set meets a line it inherits in
    // its own words. It goes with step 2, which builds the set from its parent's typed set and deletes checkSet
    // 33 -> 34 (2026-12-26, the mapping compile's plan, docs/records/mapping-compile-2026-12-25/PLAN.md, items 1.1 to
    // 1.8, the single walk of a relational set, pull request 628): SetWalk.routedAsWritten -- the routes of a set with
    // every line it writes; where collecting them meets a gap of lite's, the walk answers the routes found so far and
    // that the set's chains are held to no rule. The check's walk took the same gap as its answer before the step, by
    // a bare return this count does not read (MappingReferences' walk of a set's routes, deleted with the copy): no
    // new failure is caught, and the gap is raised where the set's function is written, as it was. Found late: the
    // system's guard runs in the target the one-seam scoreboard had already turned red
    // 34 -> 35 (2026-12-26, the same plan, items 1.9 to 1.15, a mapping's names resolved once at load,
    // docs/designs/2026-12-25-a-mapping-is-resolved-once-at-load.md, pull request 633): SetWalk.routedAsWritten went
    // with the walk's second collection of a set's routes (-1). Two sites keep what the load step met beside what it
    // found, to be raised where it is read; each was caught before the step too, and answered by a bare return or
    // raised at once. ResolvedSet.lacks -- the rule of an array operation a set's line breaks is kept as the set's
    // first missing column is, and raised after the set's other rules, in the order the check raised them (+1).
    // UnionSynthesis.membersOf -- a gap of lite's in an inheritance set's members is kept as the members' answer
    // and raised by every reader that stacks them (Members.stacked), as each asking raised it before (+1)
    // 35 -> 36 (2026-12-26, the same plan, item 1.15's step 4, a Relation set and a bound document resolved once at
    // load): Found.of -- what only the writing of a set's function read of the model (a line's stored property, the
    // shape of a document read through a JSON Binding, a bound line's enumeration mapping) is found at load, and a
    // model error or a gap of lite's met finding it is kept beside it and raised by Found.get where the writing
    // reads it. The load step raises nothing the writing alone raised, and nothing is answered in the failure's
    // place; any other exception is not caught
    // 36 -> 37 (2026-12-27, the same plan, item 2.1b, a mapping's functions written through one set of operations, pull
    // request 739): BodyBuilder.field -- a property whose line lite does not support is written as its refusal, raised
    // by what reads the property (item 2.1a's rule). No new failure is caught: SetWalk.bound caught it before, its
    // return longer than the matcher's 80 characters, so not counted; and a model-to-model line's enumeration
    // mapping lite cannot decode, written as the same refusal in place before, is raised and comes here
    private static final int CATCH_RETURNS_VALUE = 37;   // 33 -> 32 (2026-11-17, J9 of the edge audit: the two stores' catches became one, SavedQueries.served, which both answers route through).  35 -> 33 (2026-11-17, (b) of the orchestrator's order: the fused agreement path deleted: AgreementArm.databaseOutcome's two arms went with it). 30 -> 31 (2026-11-12, phase D's D1.0b, the orchestrator's ruling: pure/v1's upstream routes to the edge): upstream's error node for a test-data root no identifier names left the product's answer (PureV1Api.answer lost that branch) for the edge's own wrapper, edge.TestDataRoutes.answer, whose catch hands the Unseeded failure to the edge's answer of it -- the designed sentinel, re-answered as upstream answers it; nothing is swallowed. 29 -> 30 (2026-11-08, the slice 1 audit (docs/PLAN_AS_DATA_2026_11_07.md section 10)): OpenProgram.guarded's two catches return the caller's handling of the guarded work's failure (Failed), the designed sentinel that keeps a savepoint statement's failure the program's; nothing is swallowed. 28 -> 29 (2026-11-05, the deep audit's runtime wall): VerdictBatch.planAhead's catch returns the dialect's refusal of a statement planned ahead as the designed sentinel Ahead.refused, raised (and counted UNJUDGED) where the root loop reaches it -- as executeOne raised it before, now planned before the run; nothing is swallowed. 27 -> 28 (2026-11-04, the assert bar): VerdictBatch.messaged's catch returns the error reading a failing root's caller's message as that root's failure -- upstream evaluates the message only where the assert fails, and its evaluation's error is the test's; nothing is swallowed. 26 -> 27 (2026-11-04, the assert bar): HostSides.planChecked's catch returns the check planned without its caller's message, the message's planning failure carried as the designed sentinel HostJudgment.Messaged#unplanned and raised where the assert fails (upstream evaluates the message only there); nothing is swallowed. 24 -> 26 (2026-10-18, the plan path program's step 6, docs/PLAN_PATH_PROGRAM_2026_10_17.md §6): AgreementArm.databaseOutcome's two arms ARE the designed sentinel of the agreement gate -- the database judge's outcome as data (Failed with its assert failure, Errored with its statement's failure), compared with the host's verdict of record and re-raised naming both when they differ; nothing is swallowed. 22 -> 24 (2026-10-13, docs/ONE_PLATFORM_PROGRAM_2026_10_12.md B6's review): SavedQueries.answer's and SavedCubes.answer's 500 arm -- the store's designed sentinel, as PureV1Api.answer's arms are: the engine's error JSON for a failure, naming it. Both stores answered so before; the arm's return was then longer than this matcher's 80 characters, and one helper (SavedQueries.failed, the fields in the engine's order) made it short enough to be counted. 23 -> 22 (2026-10-12, the independent review of neema2/legend-lite#30): Executor.fetch's catch that kept a Timestamp for every driver is gone -- a dialect states its driver delivers no java.time (DatabaseConnector.decoding().javaTime), any other refusal fails. 22 -> 23 (2026-10-12, the rebase of the cloud-backends branch onto main, which took 22 with Protocol.java's own site: Executor.fetch's BC-faithful re-fetch as java.time is an upgrade of a cell the driver already delivered; Snowflake's driver refuses that re-fetch with a plain SQLException, and the cell keeps the Timestamp already read -- the read itself never fails into a value); 17 -> 19 (2026-09-16: ServiceTestRunner's resolve/execute FAIL sentinels, the PureTestRunner pair's twins); 19 -> 21 (2026-09-27: PureV1Api.answer's two arms ARE the designed sentinel of an HTTP API -- the engine's error JSON, 400 for an honest failure, 500 for a logged bug); 21 -> 22 (2026-09-27, E8: its third arm, a malformed request or the database refusing -- the engine's measured 500 with no errorType)

    /** {@code endsWith("::…")} identification sites — the suffix-match
     * idiom exact-FQN doctrine retires; may only shrink. */
    private static final int ENDS_WITH_FQN = 18;   // re-pinned 2026-08-16 F1.2: harness left src/main (was 23)

    // F1.7 (Charter C2.4): a `default -> "<literal>"` in a type/name
    // mapping switch silently LOSES the unmatched kind — the exact
    // defect audit 15 removed from Executor.pureOfSqlType and PCT
    // reintroduced. Shrink-only; a new site must throw instead.
    private static final int DEFAULT_LITERAL_FALLBACKS = 5;

    @Test
    void noReturnOrThrowInsideFinally() throws IOException {
        List<String> bad = new ArrayList<>();
        for (Path p : mainSources()) {
            String src = Files.readString(p);
            Matcher m = Pattern.compile("\\} finally \\{").matcher(src);
            while (m.find()) {
                String body = blockAfter(src, m.end());
                if (Pattern.compile("\\breturn\\b|\\bthrow\\b")
                        .matcher(body).find()) {
                    bad.add(p.getFileName() + ":" + lineOf(src, m.start()));
                }
            }
        }
        assertTrue(bad.isEmpty(),
                "finally block contains return/throw (swallows in-flight"
                + " exceptions) — restructure: " + bad);
    }

    /** {@code BROAD_CATCH_COUNTS}, as this run reads it: the core's (compatibility's guard target adds the test runner's and
     *  compatibility's rows: step 9's S6, count 8, 2026-11-30). */
    Map<String, Integer> broadCatchCounts() {
        return BROAD_CATCH_COUNTS;
    }

    @Test
    void broadCatchCountsPinnedPerFile() throws IOException {
        Map<String, Integer> found = new HashMap<>();
        Map<String, List<Integer>> where = new HashMap<>();
        for (Path p : mainSources()) {
            String src = Files.readString(p);
            Matcher m = BROAD_CATCH.matcher(src);
            while (m.find()) {
                if (BROAD_TYPE.matcher(m.group(1)).find()) {
                    String f = p.getFileName().toString();
                    found.merge(f, 1, Integer::sum);
                    where.computeIfAbsent(f, k -> new ArrayList<>())
                            .add(lineOf(src, m.start()));
                }
            }
        }
        List<String> bad = new ArrayList<>();
        found.forEach((f, n) -> {
            int allowed = broadCatchCounts().getOrDefault(f, 0);
            if (n > allowed) {
                bad.add(f + " has " + n + " broad catches (pinned at "
                        + allowed + ") at lines " + where.get(f));
            }
        });
        assertTrue(bad.isEmpty(),
                "broad catches grew — catch the specific exception, or"
                + " review + document the site and re-pin: " + bad);
    }

    /** A catch that RETURNS a value silently converts a failure into an
     * answer — the population was reviewed (all designed sentinels) and
     * is pinned; growth means a new site needs the same review. */
    @Test
    void catchThatReturnsValueOnlyShrinks() throws IOException {
        int n = 0;
        List<String> where = new ArrayList<>();
        Set<String> sentinels = Set.of("null", "Optional.empty()",
                "false", "true");
        for (Path p : mainSources()) {
            String src = Files.readString(p);
            Matcher m = Pattern.compile("catch \\([^)]+\\) \\{").matcher(src);
            while (m.find()) {
                String body = blockAfter(src, m.end());
                Matcher r = Pattern.compile("\\breturn ([^;]{1,80});")
                        .matcher(body);
                while (r.find()) {
                    if (!sentinels.contains(r.group(1).strip())) {
                        n++;
                        where.add(p.getFileName() + ":"
                                + lineOf(src, m.start()));
                        break;
                    }
                }
            }
        }
        assertTrue(n <= CATCH_RETURNS_VALUE,
                "catch-that-returns-a-value grew to " + n + " (pinned at "
                + CATCH_RETURNS_VALUE + ") — a caught failure must become"
                + " a designed sentinel or rethrow: " + where);
    }

    /** Identify elements by EXACT FQN, never suffix match. */
    /** F1.11: the reflection ENTRY SPELLINGS the ArchUnit package rule
     *  cannot see (calls on java.lang.Class/ClassLoader carry no
     *  java.lang.reflect dependency until the result is USED). Zero in
     *  production; stays zero. */
    @Test
    void reflectionSpellingsStayAtZero() throws IOException {
        List<String> bad = new ArrayList<>();
        Pattern p1 = Pattern.compile("Class\\.forName\\(|\\.setAccessible\\("
                + "|getDeclaredMethod\\(|getDeclaredField\\("
                + "|getDeclaredConstructor\\(|loadClass\\("
                // PX.1: subprocess escape — the remaining way to compute
                // outside every dependency rule (zero uses; stays zero)
                + "|new ProcessBuilder|Runtime\\.getRuntime\\(\\)\\.exec");
        for (Path p : mainSources()) {
            String src = Files.readString(p);
            Matcher m = p1.matcher(src);
            while (m.find()) {
                bad.add(p.getFileName() + ":" + lineOf(src, m.start()));
            }
        }
        assertTrue(bad.isEmpty(),
                "reflection entry spellings in production: " + bad
                + " — reflection bypasses every dependency rule and is"
                + " banned (F1.11)");
    }

    /** Tier-2 audit adjudication (2026-08-18, ADVERSARIAL_TENET_AUDIT
     * probe 9): the rule's SCOPE is defaults that fabricate a DATA
     * VALUE — string literals and numeric literals standing in for a
     * cell/type/count. Measured and ruled OUT of scope: {@code default
     * -> false/true} (22 sites — predicate methods, where the default
     * IS the total answer for unmatched kinds) and {@code default ->
     * null} (59 sites — the not-found idiom the null-policy decision
     * procedure governs; e.g. GridReads' "not a shape this compiler
     * owns" contract). Numeric fabricators measured ZERO and pin
     * there. */
    @Test
    void defaultLiteralFallbacksOnlyShrink() throws IOException {
        int n = 0;
        int numeric = 0;
        for (Path p : mainSources()) {
            String src = Files.readString(p);
            Matcher m = Pattern.compile("default -> \"").matcher(src);
            while (m.find()) {
                n++;
            }
            Matcher num = Pattern.compile(
                    "default -> \\d[\\dxXlLfF_.]*[,;)]").matcher(src);
            while (num.find()) {
                numeric++;
            }
        }
        assertTrue(n <= DEFAULT_LITERAL_FALLBACKS,
                "type-losing default->literal sites grew to " + n
                + " (pinned at " + DEFAULT_LITERAL_FALLBACKS
                + ") — an unmatched kind must THROW, never become a"
                + " plausible literal (Charter C2.4)");
        assertTrue(numeric == 0,
                "default->NUMERIC fabricators appeared (" + numeric
                + ", pinned at 0) — an unmatched kind must THROW, never"
                + " become a plausible number (Charter C2.4)");
    }

    @Test
    void fqnSuffixMatchingOnlyShrinks() throws IOException {
        int n = 0;
        for (Path p : mainSources()) {
            Matcher m = Pattern.compile("\\.endsWith\\(\"::")
                    .matcher(Files.readString(p));
            while (m.find()) {
                n++;
            }
        }
        assertTrue(n <= ENDS_WITH_FQN,
                "endsWith-on-FQN sites grew to " + n + " (pinned at "
                + ENDS_WITH_FQN + ") — identify by exact FQN");
    }

    /** The refusals that name no feature of the parity catalog ({@code error.CatalogFeature}), in this guard's sources:
     *  shrink-only (step 3 of docs/designs/2026-12-23-parity-program.md: the refused rows group by the feature a refusal
     *  names, so a new one names its own). First measured 2026-12-24. */
    int refusalsWithoutAFeature() {
        return REFUSALS_WITHOUT_A_FEATURE;
    }

    // 602 -> 599 (2026-12-24, PR #541, the parity program's corpus of a query's own runtime): the three refusals of an
    // execution environment read otherwise than by name and a written key name theirs, EXECUTION_ENVIRONMENT
    // 599 -> 595 (2026-12-24, the Lakehouse's refusals name a part of the Lakehouse, error.LakehouseFeature: the parity
    // page's amendment of the same day, on the user's word): the four that do, of reads, of reading the past and of
    // materialized views, leave the count, which was 596 and is 592
    private static final int REFUSALS_WITHOUT_A_FEATURE = 595;

    private static final Pattern REFUSAL = Pattern.compile("new (?:com\\.legend\\.error\\.)?NotImplementedException\\("
            + "(?!\\s*(?:(?:Catalog|Lakehouse)Feature\\.[A-Z0-9_]+|(?:\\w+\\.)?feature(?:\\(\\))?),)");

    @Test
    void refusalsWithoutAFeatureOnlyShrink() throws IOException {
        int n = 0;
        for (Path p : mainSources()) {
            Matcher m = REFUSAL.matcher(Files.readString(p));
            while (m.find()) {
                n++;
            }
        }
        assertTrue(n <= refusalsWithoutAFeature(), "refusals that name no feature grew to " + n + " (pinned at "
                + refusalsWithoutAFeature() + "): a new one names its own (error.CatalogFeature, an id of"
                + " scripts/corpus/parity/features.tsv; of the Lakehouse, error.LakehouseFeature)");
    }

    /** Dispatching on exception MESSAGE TEXT couples control flow to
     * wording. Zero in core AND engine sources; stays zero. */
    @Test
    void noControlFlowOnExceptionMessageText() throws IOException {
        List<String> bad = new ArrayList<>();
        Pattern p1 = Pattern.compile(
                "getMessage\\(\\)\\s*\\.\\s*(contains|matches|startsWith|endsWith|equals)\\(");
        for (Path p : allSources()) {
            String src = Files.readString(p);
            Matcher m = p1.matcher(src);
            while (m.find()) {
                bad.add(p.getFileName() + ":" + lineOf(src, m.start()));
            }
        }
        assertTrue(bad.isEmpty(),
                "control flow inspects exception message text — use a typed"
                + " exception or a field instead: " + bad);
    }

    /** A catch body with NO statements and NO comment is an undocumented
     * swallow ({@code {}} and {@code { ; }} alike). */
    @Test
    void noUndocumentedEmptyCatch() throws IOException {
        List<String> bad = new ArrayList<>();
        Pattern empty = Pattern.compile(
                "catch \\([^)]+\\)\\s*\\{[\\s;]*\\}");
        for (Path p : mainSources()) {
            String src = Files.readString(p);
            Matcher m = empty.matcher(src);
            while (m.find()) {
                bad.add(p.getFileName() + ":" + lineOf(src, m.start()));
            }
        }
        assertTrue(bad.isEmpty(),
                "empty catch without a policy comment — document why the"
                + " swallow is safe: " + bad);
    }

    private static String blockAfter(String src, int open) {
        int i = open;
        int depth = 1;
        StringBuilder body = new StringBuilder();
        while (i < src.length() && depth > 0) {
            char c = src.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
            }
            body.append(c);
            i++;
        }
        return body.toString();
    }

    private static List<Path> mainSources() throws IOException {
        // core's main sources: src/main/java and the DuckDB-only src/main/duckdb (Bazel workplan P3-27, CT-N10)
        String root = "core/src/main/java";
        try (Stream<Path> s = SourceFiles.underWithMoved(root, "core/src/main/duckdb",
                // the test machinery's main sources outside core/src/main are scanned too (2026-11-30, step 9's S0,
                // the PR #141 audit's finding 9: a file that moves out of core/src/main stays under this guard)
                "core/src/edge_harness/java").stream()) {
            List<Path> out = s.filter(p -> p.toString().endsWith(".java"))
                    .toList();
            GuardCoverage.assertFloor(/* 499->498: HostEval DELETED, Phase 1 batch 2 */ "ErrorShapeGuardrailTest",
                    out.size(), 498);
            return out;
        }
    }

    /** Core main. The engine module this once also walked was deleted on
     * 2026-08-11; its walk stayed behind as an `if (Files.isDirectory(...))`
     * that skipped silently for six weeks — a guard over nothing, removed
     * rather than carried into the Bazel build. */
    private static List<Path> allSources() throws IOException {
        return new ArrayList<>(mainSources());
    }

    private static int lineOf(String src, int offset) {
        return (int) src.chars().limit(offset).filter(c -> c == '\n').count() + 1;
    }
}
