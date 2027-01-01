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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code convertTimeZone(time, zone, format)} in a query: the instant's wall time in the zone, as the format writes it. */
@ExtendWith(LaneFloor.class)
class ConvertTimeZoneIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class z::Event { id: Integer[1]; at: DateTime[0..1]; newYork: String[0..1]; tokyo: String[0..1]; }
            Class z::Visit { id: Integer[1]; local: String[0..1]; }
            ###Relational
            Database z::DB
            (
               Table EVENT ( ID INTEGER PRIMARY KEY, AT_ TIMESTAMP )
               Table VISIT ( ID INTEGER PRIMARY KEY, AT_ TIMESTAMP, TZ VARCHAR(40) )
            )
            ###Mapping
            Mapping z::M
            (
               *z::Event: Relational
               {
                  ~mainTable [z::DB]EVENT
                  id: [z::DB]EVENT.ID,
                  at: [z::DB]EVENT.AT_,
                  newYork: convertTimeZone([z::DB]EVENT.AT_, 'America/New_York', 'yyyy-MM-dd HH:mm:ssZ'),
                  tokyo: convertTimeZone([z::DB]EVENT.AT_, 'Asia/Tokyo', 'yyyy-MM-dd HH:mm:ss')
               }
               *z::Visit: Relational
               {
                  ~mainTable [z::DB]VISIT
                  id: [z::DB]VISIT.ID,
                  local: convertTimeZone([z::DB]VISIT.AT_, [z::DB]VISIT.TZ, 'yyyy-MM-dd HH:mm:ssZ')
               }
            )
            ###Connection
            RelationalDatabaseConnection z::C { store: z::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime z::RT { mappings: [ z::M ]; connections: [ z::DB: [ c: z::C ] ]; }
            """;

    // events: a summer instant, a winter one, none; visits: a time and a zone, no zone, no time, neither
    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "EVENT", List.of(List.of("1", "2024-06-03T19:15:00"), List.of("2", "2023-01-31T01:02:03"),
                    Arrays.asList("3", null)),
            "VISIT", List.of(List.of("1", "2024-06-03T19:15:00", "Asia/Tokyo"),
                    Arrays.asList("2", "2024-06-03T19:15:00", null), Arrays.asList("3", null, "Asia/Tokyo"),
                    Arrays.asList("4", null, null)));

    @Test
    @DisplayName("a summer and a winter instant, each side of UTC, projected and in a filter")
    void legendEnginesAnswers() {
        try (Sessions.Session connection = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(connection)) {
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), ROWS);
            assertEquals("[[1, 2024-06-03 15:15:00], [2, 2023-01-30 20:02:03], [3, null]]",
                    zoned("America/New_York", "yyyy-MM-dd HH:mm:ss", connection));
            assertEquals("[[1, 2024-06-04 04:15:00], [2, 2023-01-31 10:02:03], [3, null]]",
                    zoned("Asia/Tokyo", "yyyy-MM-dd HH:mm:ss", connection));
            assertEquals("[[1, 04/06/2024], [2, 31/01/2023], [3, null]]", zoned("Asia/Tokyo", "dd/MM/yyyy", connection));
            // the twelve-hour clock, unpadded and padded, and quoted text
            assertEquals("[[1, 3:15PM], [2, 8:02PM], [3, null]]", zoned("America/New_York", "h:mma", connection));
            assertEquals("[[1, 03:15 at 2024], [2, 08:02 at 2023], [3, null]]",
                    zoned("America/New_York", "hh:mm \"at\" yyyy", connection));
            assertEquals("[[1, 2024-06-03T15:15:00-0400], [2, 2023-01-30T20:02:03-0500], [3, null]]",
                    zoned("America/New_York", "yyyy-MM-dd\"T\"HH:mm:ssZ", connection));
            assertEquals("[[1, 2024-06-03T15:15:00], [2, 2023-01-30T20:02:03], [3, null]]",
                    zoned("America/New_York", "yyyy-MM-ddTHH:mm:ss", connection));
            assertEquals("[[1]]", rows("filter(x|$x.at->isNotEmpty() && ($x.at->toOne()"
                    + "->convertTimeZone('Asia/Tokyo', 'yyyy-MM-dd') == '2024-06-04'))->project([x|$x.id], ['id'])", connection));
        }
    }

    @Test
    @DisplayName("no time, or no zone, answers nothing: mapped to a property, the zone a column's, and in a format")
    void anAbsentTimeOrZone() {
        try (Sessions.Session connection = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(connection)) {
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), ROWS);
            assertEquals("[[1, 2024-06-03 15:15:00-0400, 2024-06-04 04:15:00],"
                    + " [2, 2023-01-30 20:02:03-0500, 2023-01-31 10:02:03], [3, null, null]]",
                    rows("project([x|$x.id, x|$x.newYork, x|$x.tokyo], ['id', 'ny', 'tokyo'])->sort(asc('id'))", connection));
            // the zone is a column's too: no zone, or no time, and nothing is answered
            assertEquals("[[1, 2024-06-04 04:15:00+0900], [2, null], [3, null], [4, null]]", Lean.run(MODEL,
                    "|z::Visit.all()->project([x|$x.id, x|$x.local], ['id', 'local'])->sort(asc('id'))", "z::RT",
                    connection).rows().toString());
            assertEquals("[[1, 2024-06-03 15:15:00-0400], [2, 2023-01-30 20:02:03-0500], [3, null]]", rows(
                    "project([x|$x.id, x|format('%t{[America/New_York]yyyy-MM-dd HH:mm:ssZ}', $x.at)], ['id', 'v'])"
                            + "->sort(asc('id'))", connection));
        }
    }

    @Test
    @DisplayName("what the format's reader does not write is refused, never written as itself")
    void anUnreadLetter() {
        try (Sessions.Session connection = LaneFloor.backend().openSession()) {
            for (var asked : Map.of("dd/MM/yy", "token 'y'", "ss.SSSSSS", "token 'S'", "HH:mmX", "and no X").entrySet()) {
                RuntimeException refused = assertThrows(RuntimeException.class,
                        () -> zoned("Asia/Tokyo", asked.getKey(), connection), asked.getKey());
                assertTrue(refused.getMessage().contains(asked.getValue()), refused.getMessage());
            }
        }
    }

    private static String zoned(String zone, String format, Sessions.Session connection) {
        return rows("project([x|$x.id, x|$x.at->map(t|$t->convertTimeZone('" + zone + "', '" + format
                + "'))], ['id', 'v'])->sort(asc('id'))", connection);
    }

    private static String rows(String query, Sessions.Session connection) {
        return Lean.run(MODEL, "|z::Event.all()->" + query, "z::RT", connection).rows().toString();
    }
}
