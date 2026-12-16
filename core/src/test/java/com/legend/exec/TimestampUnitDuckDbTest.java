// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.ExecutionPlan;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.result.Batch;
import com.legend.result.ResultSink;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testbackend.TestSessions;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A TIMESTAMP COLUMN'S UNIT IS ITS DATABASE'S OWN (the serving path's ruling D20, 2026-12-15: "why can't we return
 * the defined column - like micro if defined or nano if nano?"). A query's run on DuckDB tells its sink, with the
 * columns and before any row, the unit each timestamp column is held in -- a microsecond for a TIMESTAMP, a nanosecond
 * for a TIMESTAMP_NS -- and the cells are the instants the database holds, a year past a nanosecond count's reach
 * among them. An answer of no rows tells the same units: a writer of typed columns (Arrow) names them in its schema,
 * which must not depend on whether a row came.
 */
final class TimestampUnitDuckDbTest {

    private static final TestBackend DUCKDB = TestBackends.of(DatabaseType.DuckDB);

    private static final String MODEL = """
            Class t::Row { id: Integer[1]; us: DateTime[0..1]; ns: DateTime[0..1]; }
            ###Relational
            Database t::DB ( Table T (ID INTEGER PRIMARY KEY, US TIMESTAMP, NS TIMESTAMP_NS) )
            ###Mapping
            Mapping t::M ( *t::Row: Relational { ~mainTable [t::DB] T id: T.ID, us: T.US, ns: T.NS } )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; %s }
            ###Runtime
            Runtime t::RT { mappings: [t::M]; connections: [ t::DB: [ c0: t::C ] ]; }
            """.formatted(DUCKDB.connectionBody());

    /** The table's rows, as a seed the plan's own load writes ({@code setup.CsvSeed}): a row of each column's finest
     *  digits, a row of nulls, and a year a nanosecond count cannot reach. */
    private static final String SEED = "default\nT\nID,US,NS\n"
            + "1,2024-01-02 03:04:05.123456,2024-01-02 03:04:05.123456789\n2,---null---,---null---\n"
            + "3,3000-01-01 00:00:00,---null---\n";

    private static final String ROWS = "|t::Row.all()->project(~[id: r|$r.id, us: r|$r.us, ns: r|$r.ns])";

    /** The id holds no timestamp, and says a nanosecond nobody reads. */
    private static final List<Batch.Unit> UNITS = List.of(Batch.Unit.NANOSECOND, Batch.Unit.MICROSECOND,
            Batch.Unit.NANOSECOND);

    @Test
    void eachTimestampColumnIsToldInItsDatabasesUnit() throws Exception {
        Told told = run(ROWS + "->sort(~id->ascending())");
        assertEquals(List.of("id", "us", "ns"), told.names);
        assertEquals(UNITS, told.units);
        // a cell read back is the carrier, an instant at nine digits whatever unit holds it
        assertEquals(List.of(
                List.of("1", "2024-01-02T03:04:05.123456000", "2024-01-02T03:04:05.123456789"),
                List.of("2", "null", "null"),
                List.of("3", "3000-01-01T00:00:00.000000000", "null")), told.rows);
    }

    @Test
    void anAnswerOfNoRowsTellsTheSameUnits() throws Exception {
        Told told = run(ROWS + "->filter(r|$r.id < 0)");
        assertEquals(UNITS, told.units);
        assertEquals(List.of(), told.rows);
        assertEquals(0, told.batches, "a batch of no row is handed to no sink");
    }

    /** DuckDB's four timestamp types, each its own unit; any other type names none, and its cells are carriers. */
    @Test
    void duckDbNamesAUnitForEachOfItsTimestampTypes() {
        assertEquals(Batch.Unit.SECOND, DuckDbConnector.INSTANCE.timestampUnit("TIMESTAMP_S"));
        assertEquals(Batch.Unit.MILLISECOND, DuckDbConnector.INSTANCE.timestampUnit("TIMESTAMP_MS"));
        assertEquals(Batch.Unit.MICROSECOND, DuckDbConnector.INSTANCE.timestampUnit("TIMESTAMP"));
        assertEquals(Batch.Unit.NANOSECOND, DuckDbConnector.INSTANCE.timestampUnit("TIMESTAMP_NS"));
        assertNull(DuckDbConnector.INSTANCE.timestampUnit("TIMESTAMP WITH TIME ZONE"));
        assertNull(DuckDbConnector.INSTANCE.timestampUnit("DATE"));
    }

    private static Told run(String query) throws Exception {
        var ctx = com.legend.Compiler.compileModel(MODEL);
        Told told = new Told();
        try (Sessions.Session c = DUCKDB.openSession()) {
            com.legend.testbackend.Fixture seed = com.legend.testbackend.Fixture.on(c);
            for (String sql : com.legend.setup.CsvSeed.sqls(SEED, "t::DB", ctx, DUCKDB.dialect())) {
                seed.execute(sql);
            }
            com.legend.Execution.run(com.legend.Compiler.query(ctx, query), "t::RT",
                    SessionSource.given(c), PlanSessions.of(c),
                    ProductRun.Establish.AS_GIVEN, new com.legend.result.Output.Rows(told));
        }
        return told;
    }

    /** What a sink is told: the columns' names and units, and each cell's text. */
    private static final class Told implements ResultSink {
        private final List<String> names = new ArrayList<>();
        private final List<Batch.Unit> units = new ArrayList<>();
        private final List<List<String>> rows = new ArrayList<>();
        private int batches;

        @Override
        public void columns(List<ExecutionPlan.Column> columns, List<Batch.Unit> units) {
            columns.forEach(c -> names.add(c.name()));
            this.units.addAll(units);
        }

        @Override
        public void batch(Batch batch) {
            batches++;
            for (int r = 0; r < batch.size(); r++) {
                List<String> row = new ArrayList<>();
                for (int i = 0; i < batch.width(); i++) {
                    row.add(String.valueOf(batch.get(r, i)));
                }
                rows.add(row);
            }
        }

        @Override
        public void end() {
        }
    }
}
