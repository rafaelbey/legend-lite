// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testexec;

import com.legend.error.AssertFailed;
import com.legend.error.CompileKind;
import com.legend.error.DataError;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.error.NotImplementedException;
import com.legend.error.TypeInferenceException;
import com.legend.sql.DialectCapability;
import com.legend.testexecutionplan.Failure;
import com.legend.testexecutionplan.Failures;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A TEST BODY'S PLANNING FAILURE, BY WHERE UPSTREAM RAISES IT (the user's ruling of 2026-11-21, "D"; the one error
 * model's §4): an error legend-pure raises when the expression runs is planned and raised at its turn; any other --
 * a compile error upstream raises compiling, a refusal, a defect -- refuses the body at planning, the error itself
 * thrown, as a query is refused.
 */
class FailuresAtTheirTurnTest {

    @Test
    void anErrorUpstreamRaisesAtRunIsPlannedAtItsTurn() {
        Failure database = Failures.planned(new DataError("division by zero"), "the test");
        assertEquals(Failure.Kind.DATA, database.kind());
        Failure decided = Failures.planned(new AssertFailed("expected: 1, actual: 2"), "the test");
        assertEquals(Failure.Kind.ASSERT_FAILED, decided.kind());
        // the window frame: legend-engine's rows()/_range() assert, raised when the frame is built (rows.pure)
        Failure frame = Failures.planned(new ModelException(LegendCompileException.Phase.TYPE,
                CompileKind.WINDOW_FRAME_INVERTED, List.of()), "the test");
        assertEquals(Failure.Kind.MODEL, frame.kind());
        assertNotNull(frame.record(), "a code at run rides the plan as its record");
        // a row's cell offset: legend-pure's at() native
        Failure cell = Failures.planned(new TypeInferenceException(CompileKind.ELEMENT_AT_OFFSET, List.of("3", "2")),
                "the test");
        assertEquals(Failure.Kind.TYPE_INFERENCE, cell.kind());
        // framed (a function's body, inlined): the record's own code decides, its frames lite's context
        TypeInferenceException framed = new TypeInferenceException(new com.legend.error.ErrorRecord.Frame(
                com.legend.error.FrameKind.IN_FUNCTION, List.of("a::f")),
                new TypeInferenceException(CompileKind.ELEMENT_AT_OFFSET, List.of("3", "2")));
        assertNotNull(Failures.planned(framed, "the test").record(), "a framed code at run rides the plan");
    }

    @Test
    void theDatabaseJudgesDeclineIsLitesRefusal() {
        // an assert's shape the database judge does not judge (UNJUDGED): legend-pure judges it, so it is lite's own
        // refusal, refused at planning (the BE audit's finding 3, 2026-11-21)
        RuntimeException declined = AssertFailed.unjudged("a json golden that is not a literal",
                "assertJsonStringsEqual: UNJUDGED in database mode");
        assertSame(declined, assertThrows(AssertFailed.class, () -> Failures.planned(declined, "the test")));
    }

    @Test
    void anyOtherErrorRefusesTheBodyAtPlanning() {
        RuntimeException compile = new ModelException(LegendCompileException.Phase.TYPE, CompileKind.MISSING_STORE,
                List.of("a::NoDb"));
        assertSame(compile, assertThrows(ModelException.class, () -> Failures.planned(compile, "the test")),
                "a compile error upstream raises compiling: the error itself, thrown");
        RuntimeException unkinded = new ModelException(LegendCompileException.Phase.LOWER, "no kind yet");
        assertSame(unkinded, assertThrows(ModelException.class, () -> Failures.planned(unkinded, "the test")));
        RuntimeException refusal = new NotImplementedException("class-result mapper ignores its parameter");
        assertSame(refusal, assertThrows(NotImplementedException.class, () -> Failures.planned(refusal, "the test")),
                "a refusal: legend-pure would run it, lite cannot plan it -- refused, reached or not");
        RuntimeException capability = new DialectCapability("LIST_FILTER reached a dialect without a list encoding");
        assertSame(capability, assertThrows(DialectCapability.class, () -> Failures.planned(capability, "the test")));
        // a mapping error, by no class rule: refused at planning until its run-time codes land (the user's option 1 of
        // 2026-11-21, register S393; the BE audit's finding 3)
        RuntimeException unmapped = new com.legend.error.MappingResolutionException(
                "class 'p::B' is not mapped in mapping 'p::M'", "p::B");
        assertSame(unmapped, assertThrows(com.legend.error.MappingResolutionException.class,
                () -> Failures.planned(unmapped, "the test")));
        RuntimeException defect = new IllegalStateException("a defect");
        assertSame(defect, assertThrows(IllegalStateException.class, () -> Failures.planned(defect, "the test")),
                "a defect fails loud");
    }

    @Test
    void theKindsUpstreamRaisesAtRunAreTheCitedOnes() {
        List<CompileKind> atRun = java.util.Arrays.stream(CompileKind.values()).filter(CompileKind::atRun).toList();
        // LEGACY_TDS_COLUMN added 2026-12-20 (a legacy TDS by edition, docs/designs/2026-12-20-legacy-tds-by-edition.md,
        // signed off by the user that day: "Go ahead with both"): legend-engine's TabularDataSet takes each column's
        // name as a String (its tds.pure functions), so a wrong one is raised when the query runs
        // VIEW_TABLE_NOT_JOINED (2026-12-20, views follow the edition, the ruling "check what is asked"): legend-engine
        // 4.145.0 compiles a view whose filter reads a table it does not join and fails every query on it, run that day
        // VIEW_FILTER_TABLE_NOT_ITS_JOINS (2026-12-25, a filter through joins, PR #602): the same of a view whose filter
        // goes through joins and reads another table than the one they end at, run on legend-engine 4.145.0 2026-12-24
        // ENVIRONMENT_* (2026-12-24, an execution environment by key, PR #532's audit): asserts in the bodies of
        // legend-engine's meta::legend::service::get (core_service/service/helperFunctions.pure)
        // DATA_QUALITY_* (2026-12-26, docs/designs/2026-12-24-data-quality-rules.md, PR #699): what legend-engine 4.145.0's
        // compiler takes. Of the first two it says so as it writes the rule's query (dataquality.pure); of the others never:
        // it drops a constraint the class has not, and compares two texts (run on it 2026-12-26)
        // DATA_SPACE_KEY_UNKNOWN (2026-12-30, docs/designs/2026-12-29-teams-use-each-others-models.md): the assert in the body
        // of legend-engine's meta::pure::metamodel::dataSpace::get, a context asked for by a name the data space has not
        assertEquals(List.of(CompileKind.LEGACY_TDS_COLUMN, CompileKind.ELEMENT_AT_OFFSET,
                CompileKind.ENVIRONMENT_KEY_UNKNOWN, CompileKind.ENVIRONMENT_SUBKEY_UNREAD,
                CompileKind.ENVIRONMENT_SUBKEY_UNKNOWN, CompileKind.WINDOW_FRAME_INVERTED,
                CompileKind.TYPE_NOT_SUPPORTED_YET,
                CompileKind.STRICT_DATE_BUCKET_UNIT, CompileKind.VIEW_TABLE_NOT_JOINED,
                CompileKind.VIEW_FILTER_TABLE_NOT_ITS_JOINS, CompileKind.DATA_QUALITY_CONSTRAINT_NESTED,
                CompileKind.DATA_QUALITY_NO_VALIDATION, CompileKind.DATA_QUALITY_CONSTRAINT_MISSING,
                CompileKind.DATA_QUALITY_FILTER, CompileKind.DATA_QUALITY_TYPES_APART,
                CompileKind.DATA_QUALITY_CONTEXT_MISSING, CompileKind.DATA_SPACE_KEY_UNKNOWN), atRun,
                "each read from the pinned sources and cited on its kind: a kind added at run is named here");
    }
}
