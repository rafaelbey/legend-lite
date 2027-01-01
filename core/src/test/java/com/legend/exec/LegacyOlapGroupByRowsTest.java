// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.testbackend.StorelessRuntime;
import com.legend.testbackend.TestBackend;
import com.legend.testing.Lean;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Upstream's olapGroupBy forms lite rewrites (PR #407; its first audit, S2): the rows, on each in-process database. A
 * window of the whole TDS counts every row in it; a rank over a partition sorted by a column ranks within the
 * partition: the SQL window functions both lite and legend-engine write ({@code COUNT(*) OVER ()},
 * {@code RANK() OVER (PARTITION BY ... ORDER BY ...)}). The rows are the query's own instances, no table's.
 */
class LegacyOlapGroupByRowsTest {

    private static final String MODEL = "Class t::P { name: String[1]; age: Integer[1]; }";

    private static final String TDS = "|[^t::P(name='a', age=30), ^t::P(name='a', age=20), ^t::P(name='b', age=40)]"
            + "->project([p|$p.name, p|$p.age], ['name', 'age'])";

    /** The rows, as name, age and the olap column, ordered by name then age. */
    private static List<List<Object>> rows(Sessions.Session conn, TestBackend backend, String olap) {
        List<List<Object>> rows = new ArrayList<>(Lean.run(StorelessRuntime.with(MODEL, backend.type()), TDS + olap,
                StorelessRuntime.RUNTIME, conn).rows());
        rows.sort(Comparator.comparing((List<Object> r) -> String.valueOf(r.get(0)))
                .thenComparingLong(r -> ((Number) r.get(1)).longValue()));
        return rows.stream().map(r -> List.<Object>of(String.valueOf(r.get(0)), ((Number) r.get(1)).longValue(),
                ((Number) r.get(2)).longValue())).toList();
    }

    @ParameterizedTest(name = "{0}: a whole TDS's count, a partition's rank")
    @MethodSource("com.legend.testbackend.TestBackends#inProcess")
    void theRows(TestBackend backend) throws Exception {
        try (Sessions.Session conn = backend.openSession()) {
            assertEquals(List.of(List.of("a", 20L, 3L), List.of("a", 30L, 3L), List.of("b", 40L, 3L)),
                    rows(conn, backend, "->olapGroupBy(y|$y->count(), 'c')"), backend + ": the whole TDS");
            assertEquals(List.of(List.of("a", 20L, 1L), List.of("a", 30L, 2L), List.of("b", 40L, 1L)),
                    rows(conn, backend, "->olapGroupBy(['name'], asc('age'), y|$y->rank(), 'c')"),
                    backend + ": a partition's rank");
        }
    }
}
