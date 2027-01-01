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

/** The most recent, and the previous, day of the week of a day is a day, with no time. */
@ExtendWith(LaneFloor.class)
class DayOfWeekDatesIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class w::Trade { id: Integer[1]; day: StrictDate[0..1]; date: Date[0..1]; }
            ###Relational
            Database w::DB ( Table TRADE ( ID INTEGER PRIMARY KEY, DAY_ DATE ) )
            ###Mapping
            Mapping w::M
            (
               *w::Trade: Relational
               {
                  ~mainTable [w::DB]TRADE
                  id: [w::DB]TRADE.ID, day: [w::DB]TRADE.DAY_, date: [w::DB]TRADE.DAY_
               }
            )
            ###Connection
            RelationalDatabaseConnection w::C { store: w::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime w::RT { mappings: [ w::M ]; connections: [ w::DB: [ c: w::C ] ]; }
            """;

    @Test
    @DisplayName("over a day, whichever its property's type, and over today")
    void aDay() {
        try (Sessions.Session connection = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(connection)) {
            // a Monday, a Wednesday, and none
            tables.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of("TRADE", List.of(
                    List.of("1", "2024-06-03"), List.of("2", "2023-02-01"), Arrays.asList("3", null))));
            for (String property : List.of("day", "date")) {
                assertEquals("[[1, 2024-06-03, 2024-05-27], [2, 2023-01-30, 2023-01-30], [3, null, null]]",
                        rows("$x." + property + "->map(d|$d->mostRecentDayOfWeek(DayOfWeek.Monday)), x|$x." + property
                                + "->map(d|$d->previousDayOfWeek(DayOfWeek.Monday))", connection), property);
            }
            for (String day : List.of("Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")) {
                java.time.DayOfWeek wanted = java.time.DayOfWeek.valueOf(day.toUpperCase(java.util.Locale.ROOT));
                java.time.LocalDate monday = java.time.LocalDate.of(2024, 6, 3);
                java.time.LocalDate wednesday = java.time.LocalDate.of(2023, 2, 1);
                assertEquals("[[1, " + monday.with(java.time.temporal.TemporalAdjusters.previousOrSame(wanted)) + ", "
                                + monday.with(java.time.temporal.TemporalAdjusters.previous(wanted)) + "], [2, "
                                + wednesday.with(java.time.temporal.TemporalAdjusters.previousOrSame(wanted)) + ", "
                                + wednesday.with(java.time.temporal.TemporalAdjusters.previous(wanted)) + "], [3, null, null]]",
                        rows("$x.day->map(d|$d->mostRecentDayOfWeek(DayOfWeek." + day + ")), x|$x.day"
                                + "->map(d|$d->previousDayOfWeek(DayOfWeek." + day + "))", connection), day);
            }
            assertEquals("[[1, 10, 10], [2, 10, 10], [3, 10, 10]]",
                    rows("mostRecentDayOfWeek(DayOfWeek.Friday)->toString()->length(),"
                            + " x|previousDayOfWeek(DayOfWeek.Friday)->toString()->length()", connection));
        }
    }

    private static String rows(String columns, Sessions.Session connection) {
        return Lean.run(MODEL, "|w::Trade.all()->project([x|$x.id, x|" + columns + "], ['id', 'v', 'w'])->sort(asc('id'))",
                "w::RT", connection).rows().toString();
    }
}
