// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend;

import java.util.HashMap;
import java.util.Map;

/**
 * THE TESTS THAT STILL HOLD JDBC, OVER THE WHOLE SYSTEM: the core's {@link TestsHoldSessionsCensusTest} counts the
 * core's, PCT's and the corpus's test trees (its target declares them); the test runner's and compatibility's are
 * counted here, as every guard row that names their files is (step 9's S6, 2026-11-30). This subclass adds their
 * pins and inherits the check, run by compatibility's guard target over the system's sources.
 */
class SystemTestsHoldSessionsCensusTest extends TestsHoldSessionsCensusTest {

    /** The test runner's and compatibility's test files that still hold JDBC. Only falls. Measured 2026-12-15 with
     *  the first move: the test runner's 31 to 8, compatibility's 35 to 10; the second (the tests that opened the
     *  platform's engine by its JDBC URL): 7 and 9; the third (a case's own transaction): 6 and 9; the
     *  delivery fixtures' family, a session where the fixtures handed out a connection: 6 and 6; the Pure API's
     *  host rows read through the session: 6 and 5; the ninth move (a frame's table made through the fixture, a
     *  storeless run on the platform's session; the assert-error test and the Postgres delivery matrix): 4 and 3;
     *  the tenth move (the program helpers' transition overloads gone, Program and EdgeProgram): 3 and 2. With the
     *  lists named (phase 4.4, 2026-12-15) the pins count what is outside them: the test runner's 2 and
     *  compatibility's 2, the four that record what was sent through a JDBC proxy (ExecuteInDbProbeCountTest,
     *  LadderRender; GeneratedTestDataProgramTest, BodyRouterParityTest), which wait on exec's record of a run.
     *  2026-12-15, the thirteenth move: 0 and 0. The four hold a session and the list of what was sent on it; the
     *  recording is the test backend's ({@code TestSessions.recording}), the driver's connection recorded there
     *  until exec keeps a record of a run itself.
     *  2026-12-15, the audit of PR #314 (M1): the count also reads a connection, or an opener of one, handed to the
     *  product without its type named, which it had missed. Measured so: the test runner's 0 to 3 ({@code Program},
     *  {@code JudgesOnPlansTest}, {@code EqualityMeasure}: a fresh session a run from a backend's JDBC opener) and
     *  compatibility's 0 to 1 ({@code GeneratedTestDataProgramTest}: a seeded, recorded opener, its seed sent on the
     *  driver's statement). {@code ServiceSessions} opens its session from the backend in the same change. The four
     *  move where exec's opener answers a session, not a connection (phase 6, PR #316).
     *  2026-12-15, phase 6 (PR #316): they moved. Exec's opener answers a session, each of the four hands the product
     *  one its backend opened, and the count no longer reads those calls: 3 to 0 and 1 to 0. */
    private static final Map<String, Integer> HOLDING = Map.of(
            "test-runner/src/test", 0,
            "compatibility/test-runner/src/test", 0);

    /** The test runner's file among the JDBC implementation's own tests (the core's list,
     *  TestsHoldSessionsCensusTest.IMPLEMENTATION): the proof that each statement sent on the wire is the plan's
     *  text, read where the driver is handed it. */
    private static final java.util.Set<String> IMPLEMENTATION = java.util.Set.of(
            "test-runner/src/test/java/com/legend/planner/SentStatementsAreThePlansTest.java");

    /** Compatibility's file among the referees (the core's list, TestsHoldSessionsCensusTest.REFEREES, a heading not
     *  yet the user's): the stub of the SQL replay referee's SPI, the golden replayed on the body's own database by
     *  its driver. Named 2026-12-15 (the thirteenth move): BodyRouterParityTest's own class until then, in its own
     *  file so that the test itself holds a session alone. */
    private static final java.util.Set<String> REFEREES = java.util.Set.of(
            "compatibility/test-runner/src/test/java/com/legend/testplan/StubReferee.java");

    @Override
    java.util.Set<String> named() {
        java.util.Set<String> all = new java.util.TreeSet<>(super.named());
        all.addAll(IMPLEMENTATION);
        all.addAll(REFEREES);
        return all;
    }

    @Override
    Map<String, Integer> holding() {
        Map<String, Integer> all = new HashMap<>(super.holding());
        all.putAll(HOLDING);
        return all;
    }
}
