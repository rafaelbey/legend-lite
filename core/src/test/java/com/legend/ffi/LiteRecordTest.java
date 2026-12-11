// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.error.CompileKind;
import com.legend.error.ErrorRecord;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.error.TypeInferenceException;
import com.legend.json.Json;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE ERROR CONTRACT CARRIES THE RECORD (the owner's ruling 48, 2026-11-30: "the FFI's error contract carries the
 * record, its code and operands"): an error rust/lite-error builds as a catalog kind crosses the library as its JSON
 * with its code and values, and the shim's decoder ({@code RustParserProvider.recorded}) rebuilds the exception main's
 * Java builds -- its class, phase, element, record and message the same. Against the library Bazel builds, through its
 * probe ({@code lite_probe_record}).
 */
class LiteRecordTest {

    private static final Lite LITE = Lite.load(library());

    private static Path library() {
        List<Path> outputs = Runfile.envList("LEGEND_FFI_LIBRARY");
        return outputs.stream()
                .filter(p -> p.toString().endsWith(".dylib") || p.toString().endsWith(".so")
                        || p.toString().endsWith(".dll"))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("no shared library among " + outputs));
    }

    /** The probe's error, decoded by the shim. */
    private static RuntimeException crossed(String spec) {
        String answer = LITE.probeRecord(spec);
        assertTrue(answer.startsWith("E\n"), answer);
        return RustParserProvider.raised((Json.Obj) Json.parse(answer.substring(2)));
    }

    private static void sameAs(LegendCompileException java, RuntimeException crossed) {
        assertEquals(java.getClass(), crossed.getClass());
        LegendCompileException c = (LegendCompileException) crossed;
        assertEquals(java.phase(), c.phase());
        assertEquals(java.element(), c.element());
        assertEquals(java.record(), c.record());
        assertEquals(java.getMessage(), c.getMessage());
        assertEquals(java.kind(), c.kind());
        assertEquals(java.operands(), c.operands());
    }

    @Test
    void aModelExceptionsRecordCrossesAsJavaBuildsIt() {
        sameAs(new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.MISSING_CLASS_MAPPING,
                        List.of("gone", "m::Top"), "m::Top"),
                crossed("{\"class\":\"com.legend.error.ModelException\",\"phase\":\"MAPPING\",\"element\":\"m::Top\","
                        + "\"code\":\"compile.MISSING_CLASS_MAPPING\",\"values\":[\"gone\",\"m::Top\"]}"));
        // no element; values a sentence does not print, quotes, a line break and a lone surrogate kept unit for unit
        sameAs(new ModelException(LegendCompileException.Phase.NORMALIZE, CompileKind.MAIN_TABLE_UNNAMED,
                        List.of("P\"q\nr\ud800", "[T1, T2]")),
                crossed("{\"class\":\"com.legend.error.ModelException\",\"phase\":\"NORMALIZE\",\"element\":null,"
                        + "\"code\":\"compile.MAIN_TABLE_UNNAMED\",\"values\":[\"P\\\"q\\nr\\ud800\",\"[T1, T2]\"]}"));
        // the port's own kinds (CompileKind's marked block) cross the same way
        sameAs(new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.MISSING_CLASS_MAPPING_ID,
                        List.of("w_F")),
                crossed("{\"class\":\"com.legend.error.ModelException\",\"phase\":\"MAPPING\",\"element\":null,"
                        + "\"code\":\"compile.MISSING_CLASS_MAPPING_ID\",\"values\":[\"w_F\"]}"));
    }

    @Test
    void aTypeInferenceExceptionsRecordCrosses() {
        sameAs(new TypeInferenceException(CompileKind.MISSING, List.of("database", "a::Db")),
                crossed("{\"class\":\"com.legend.error.TypeInferenceException\",\"phase\":\"TYPE\",\"element\":null,"
                        + "\"code\":\"compile.MISSING\",\"values\":[\"database\",\"a::Db\"]}"));
    }

    @Test
    void aSentenceTheCatalogsDoNotShareIsRefusedByName() {
        Json.Obj doctored = (Json.Obj) Json.parse("{\"class\":\"com.legend.error.ModelException\",\"phase\":\"MODEL\","
                + "\"message\":\"Can't find mapping  'm::M'\",\"code\":\"compile.MISSING\","
                + "\"values\":[\"mapping\",\"m::M\"]}");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> RustParserProvider.raised(doctored));
        assertTrue(e.getMessage().contains("is not the catalog's"), e.getMessage());
        // a class main's Java builds no record into
        Json.Obj parse = (Json.Obj) Json.parse("{\"class\":\"com.legend.parser.ParseException\",\"message\":\"x\","
                + "\"line\":1,\"column\":1,\"code\":\"compile.MISSING\",\"values\":[\"type\",\"x\"]}");
        assertThrows(IllegalStateException.class, () -> RustParserProvider.raised(parse));
    }

    @Test
    void aRecordIsTheSameRecordJavaBuilds() {
        RuntimeException e = crossed("{\"class\":\"com.legend.error.ModelException\",\"phase\":\"MODEL\","
                + "\"element\":\"a::B\",\"code\":\"compile.DUPLICATE_ELEMENT\",\"values\":[\"a::B\"]}");
        assertEquals(ErrorRecord.of(CompileKind.DUPLICATE_ELEMENT, List.of("a::B")),
                ((LegendCompileException) e).record());
        assertEquals(0, LITE.unfreed());
    }
}
