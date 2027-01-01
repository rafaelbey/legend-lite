// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A mapped function answers nothing where one of its columns holds nothing, as legend-engine's SQL does. */
@ExtendWith(LaneFloor.class)
class AbsentArgumentIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class a::R
            {
               id: Integer[1];
               text: String[0..1];
               from: Integer[0..1];
               decoded: String[0..1];
               tail: String[0..1];
               part: String[0..1];
               after: String[0..1];
               left: Integer[0..1];
               right: Integer[0..1];
            }
            ###Relational
            Database a::DB ( Table T ( ID INTEGER PRIMARY KEY, S VARCHAR(20), N BIGINT, I INTEGER ) )
            ###Mapping
            Mapping a::M
            (
               *a::R: Relational
               {
                  ~mainTable [a::DB]T
                  id: [a::DB]T.ID,
                  text: [a::DB]T.S,
                  from: [a::DB]T.N,
                  decoded: decodeBase64([a::DB]T.S),
                  tail: substring([a::DB]T.S, [a::DB]T.N),
                  part: substring([a::DB]T.S, [a::DB]T.N, 2),
                  after: substring(concat([a::DB]T.S, 'hello'), length([a::DB]T.S)),
                  left: bitShiftLeft([a::DB]T.I, [a::DB]T.N),
                  right: bitShiftRight([a::DB]T.I, [a::DB]T.N)
               }
            )
            ###Connection
            RelationalDatabaseConnection a::C { store: a::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime a::RT { mappings: [ a::M ]; connections: [ a::DB: [ c: a::C ] ]; }
            """;

    /** Pure's own substring, from a 64-bit start. */
    static final String PURE_SUBSTRING = "text->map(t|$r.from->map(f|$t->substring($f)))";

    private static String column(String property) {
        return columns(LaneFloor.backend(), property).get(0);
    }

    /** What each of {@code properties} answers over the four rows. */
    static List<String> columns(com.legend.testbackend.TestBackend backend, String... properties) {
        String model = MODEL.replace("type: DuckDB; specification: DuckDB { }; auth: Test;", backend.connectionBody());
        try (Sessions.Session connection = backend.openSession(); Fixture tables = Fixture.on(connection)) {
            tables.seed(com.legend.Compiler.parseModel(model).elements(), Map.of("T", List.of(
                    List.of("1", "YWxwaGE=", "3", "8"), List.of("2", "YWI", "0", "8"),
                    Arrays.asList("3", null, "1", null), Arrays.asList("4", "YWxwaGE=", null, "8"))));
            return Arrays.stream(properties).map(property -> Lean.run(model, "|a::R.all()->sortBy(r|$r.id)->project(~[v: r|$r."
                    + property + "])", "a::RT", connection).rows().stream().map(r -> r.get(0)).toList().toString()).toList();
        }
    }

    @Test
    @DisplayName("decodeBase64 of nothing is nothing, and text without its padding is read")
    void decodeBase64() {
        assertEquals("[alpha, ab, null, alpha]", column("decoded"));
    }

    @Test
    @DisplayName("substring from no position is nothing")
    void substring() {
        assertEquals("[xwaGE=, YWI, null, null]", column("tail"));
        assertEquals("[xw, YW, null, null]", column("part"));
        assertEquals("[=hello, Ihello, null, =hello]", column("after"));
        assertEquals("[waGE=, YWI, null, null]", column(PURE_SUBSTRING));
    }

    @Test
    @DisplayName("a shift by no count is nothing")
    void shift() {
        assertEquals("[64, 8, null, null]", column("left"));
        assertEquals("[1, 8, null, null]", column("right"));
    }
}
