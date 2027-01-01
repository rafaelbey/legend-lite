// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The {@code ~filter} of a class mapping or a view through joins: an {@code (INNER)} join drops a row it finds no match
 *  for, an {@code (OUTER)} or untyped one keeps it, its columns null for the filter to judge. The answers are
 *  legend-engine's, but where it cannot group (register: grouped-filter-through-an-outer-join) and where the filter's own
 *  condition takes a join, a query legend-engine refuses. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class FilterThroughJoinsTest {

    private static final String MODEL = """
            ###Pure
            Class model::Order { id: Integer[1]; alloc: Integer[0..1]; }

            ###Relational
            Database store::DB
            (
                Table ORDERS (ID INTEGER PRIMARY KEY, ALLOC INTEGER, SPARE INTEGER)
                Table ALLOC (ID INTEGER, ACCOUNT INTEGER, STATE VARCHAR(10), ONE INTEGER NOT NULL, TWO INTEGER NOT NULL)
                Table ACCOUNT (ID INTEGER, LABEL VARCHAR(20), OTHER VARCHAR(20))
                Join Alloc(ORDERS.ALLOC = ALLOC.ID)
                Join Account(ALLOC.ACCOUNT = ACCOUNT.ID)
                Join Either(ORDERS.ALLOC = ALLOC.ID or ORDERS.SPARE = ALLOC.ID)
                Join After(ORDERS.ALLOC < ALLOC.ID)
                Join Spare(ORDERS.SPARE = {target}.ID)
                Filter NoAccount(ALLOC.ACCOUNT is null)
                Filter NoLabel(ACCOUNT.LABEL is null)
                Filter Labelled(ACCOUNT.LABEL is not null)
                Filter Shut(ALLOC.STATE <> 'open')
                Filter NotOpen(notEqual(ALLOC.STATE, 'open'))
                Filter NotLong(coalesce(length(ALLOC.STATE), 0) < 5)
                Filter NotIsOpen(not(ALLOC.STATE = 'open'))
                Filter Alike(ACCOUNT.LABEL = ACCOUNT.OTHER)
                Filter Numbered(ALLOC.ONE = ALLOC.TWO)
                Filter Late(ORDERS.ALLOC > 15)
                Filter Joined(@Alloc | ORDERS.ID = 10)
            )

            ###Mapping
            Mapping model::Orders
            (
                *model::Order: Relational
                {
                    ~filter [store::DB] NoAccount
                    ~mainTable [store::DB] ORDERS
                    id: [store::DB] ORDERS.ID
                }
            )

            ###Connection
            RelationalDatabaseConnection store::Connection
            {
                type: DuckDB;
                specification: DuckDB { };
                auth: Test;
            }

            ###Runtime
            Runtime test::RT { mappings: [ model::Orders ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            """;

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture stmt = Fixture.on(connection)) {
            stmt.seed(Compiler.parseModel(MODEL).elements(), Map.of(
                    "ORDERS", List.of(Fixture.cells(1, 10, 2), Fixture.cells(2, 20, 1), Fixture.cells(3, 30, null),
                            Fixture.cells(4, null, null), Fixture.cells(5, 50, null), Fixture.cells(6, 60, null)),
                    "ALLOC", List.of(Fixture.cells(10, 100, "open", 1, 2), Fixture.cells(20, null, "shut", 1, 2),
                            Fixture.cells(50, 500, null, 1, 2), Fixture.cells(60, 600, "shut", 1, 2),
                            Fixture.cells(null, null, null, 1, 2)),
                    "ACCOUNT", List.of(Fixture.cells(100, "Prime", "Main"), Fixture.cells(500, null, null),
                            Fixture.cells(null, null, null))));
        }
    }

    @AfterEach
    void tearDown() {
        connection.close();
    }

    /** The orders {@code filter} keeps: a class mapping's, and a view's the same. */
    private String orders(String filter) {
        String kept = rows(MODEL.replace("~filter [store::DB] NoAccount", "~filter " + filter), "id: o | $o.id");
        assertEquals(kept, rows(mappedView("~filter " + filter + " id: ORDERS.ID PRIMARY KEY"), "id: o | $o.id"));
        return kept;
    }

    /** The class mapped to a view of these columns, {@code alloc} the last of them. */
    private static String mappedView(String view) {
        String last = view.contains("alloc:") ? "alloc" : "id";
        return MODEL.replace("    Filter Late(", "    View KEPT ( " + view + " )\n                Filter Late(")
                .replace("~filter [store::DB] NoAccount", "")
                .replace("~mainTable [store::DB] ORDERS", "~mainTable [store::DB] KEPT")
                .replace("id: [store::DB] ORDERS.ID",
                        "id: [store::DB] KEPT.id, alloc: [store::DB] KEPT." + last);
    }

    private String rows(String model, String columns) {
        return Lean.run(model, "model::Order.all()->project(~[" + columns + "])", "test::RT", connection)
                .rows().stream().map(String::valueOf).sorted().toList().toString();
    }

    private String viewRows(String view) {
        return rows(mappedView(view), "id: o | $o.id, alloc: o | $o.alloc");
    }

    private static String through(String first, String second, String filter) {
        return "[store::DB] " + first + " @Alloc" + (second == null ? "" : " > " + second + " [store::DB] @Account")
                + " | [store::DB] " + filter;
    }

    @Test
    void aFilterANullPassesIsHeldToTheRowsAnInnerJoinFinds() {
        assertEquals("[[2]]", orders(through("(INNER)", null, "NoAccount")));
        assertEquals("[[2], [3], [4]]", orders(through("(OUTER)", null, "NoAccount")));
        assertEquals("[[2], [3], [4]]", orders(through("", null, "NoAccount")));
    }

    @Test
    void eachJoinOfAChainKeepsToItsOwnType() {
        assertEquals("[[5]]", orders(through("(INNER)", "(INNER)", "NoLabel")));
        for (String last : List.of("(OUTER)", "")) {
            assertEquals("[[2], [5], [6]]", orders(through("(INNER)", last, "NoLabel")));
            assertEquals("[[2], [3], [4], [5], [6]]", orders(through("(OUTER)", last, "NoLabel")));
            assertEquals("[[2], [3], [4], [5], [6]]", orders(through("", last, "NoLabel")));
        }
        for (String first : List.of("(INNER)", "(OUTER)", "")) {
            for (String last : List.of("(INNER)", "(OUTER)", "")) {
                assertEquals("[[1]]", orders(through(first, last, "Labelled")));
            }
        }
    }

    /** legend-engine nests such a join under the outer one: an order with two allocations, one of them with an account,
     *  has that one's row alone. */
    @Test
    void anInnerJoinAfterAnOuterOneIsRefusedWhereANullPasses() {
        for (String first : List.of("(OUTER)", "")) {
            RuntimeException e = assertThrows(RuntimeException.class,
                    () -> orders(through(first, "(INNER)", "NoLabel")));
            assertTrue(e.getMessage().contains("~filter 'NoLabel', which a null passes, through (INNER) join 'Account',"
                    + " after an outer one, is not supported yet"), e.getMessage());
        }
    }

    /** A store's comparison matches nothing of a null, but its {@code =} of two columns is true of two. */
    @Test
    void twoNullColumnsAreEqualToAFilter() {
        for (String type : List.of("(INNER)", "(OUTER)", "")) {
            assertEquals("[[2], [6]]", orders(through(type, null, "Shut")));
            assertEquals("[[2], [6]]", orders(through(type, null, "NotOpen")));
            assertEquals("[]", orders(through(type, null, "Numbered")));
        }
        assertEquals("[[5]]", orders(through("(INNER)", "(INNER)", "Alike")));
        assertEquals("[[2], [5], [6]]", orders(through("(INNER)", "", "Alike")));
        assertEquals("[[2], [3], [4], [5], [6]]", orders(through("(OUTER)", "", "Alike")));
    }

    @Test
    void aFunctionMayAnswerOfANull() {
        assertEquals("[[1], [2], [5], [6]]", orders(through("(INNER)", null, "NotLong")));
        assertEquals("[[1], [2], [3], [4], [5], [6]]", orders(through("(OUTER)", null, "NotLong")));
        assertEquals("[[2], [5], [6]]", orders(through("(INNER)", null, "NotIsOpen")));
        assertEquals("[[2], [3], [4], [5], [6]]", orders(through("(OUTER)", null, "NotIsOpen")));
    }

    /** The filter's table is the one its joins end at, the main table's other row here. */
    @Test
    void aJoinOfATableToItselfFiltersOnTheRowItFinds() {
        for (String type : List.of("(INNER)", "(OUTER)", "")) {
            assertEquals("[[1]]", orders("[store::DB] " + type + " @Spare | [store::DB] Late"));
        }
    }

    /** So where the main table is a view that reads the table the joins end at: the condition is on that table's row. */
    @Test
    void aClassOfAViewFiltersOnTheRowItsJoinFinds() {
        for (String type : List.of("(INNER) ", "(OUTER) ", "")) {
            String model = MODEL.replace("    Filter Late(", "    View V ( key: ORDERS.ID PRIMARY KEY, a: ORDERS.ALLOC,"
                            + " spare: ORDERS.SPARE )\n    Join Kept(V.spare = ORDERS.ID)\n    Join Alike(V.spare = {target}.key)"
                            + "\n    Filter LateView(V.a > 15)\n    Filter Late(")
                    .replace("~mainTable [store::DB] ORDERS", "~mainTable [store::DB] V")
                    .replace("id: [store::DB] ORDERS.ID", "id: [store::DB] V.key");
            for (String filter : List.of("@Kept | [store::DB] Late", "@Alike | [store::DB] LateView")) {
                assertEquals("[[1]]", rows(model.replace("~filter [store::DB] NoAccount",
                        "~filter [store::DB] " + type + filter), "id: o | $o.id"), type + filter);
            }
            assertEquals("[[2], [5], [6]]", rows(model.replace("Filter NoAccount(ALLOC.ACCOUNT is null)",
                    "Join ToAlloc(V.a = ALLOC.ID)\n    Filter NoAccount(ORDERS.ALLOC > 15 and ALLOC.ID > 0)")
                    .replace("~filter [store::DB] NoAccount", "~filter [store::DB] " + type + "@ToAlloc | [store::DB] NoAccount"),
                    "id: o | $o.id"), type + "the main row's column by the view's table");
        }
    }

    /** A view whose table is another database's, which its own does not include, is lite's gap: only what reads it meets
     *  it. */
    @Test
    void aViewOfAnotherDatabasesTableFailsNoOtherQuery() {
        for (String type : List.of("(INNER) ", "(OUTER) ", "")) {
            String model = MODEL.replace("~filter [store::DB] NoAccount", "") + """
                    ###Relational
                    Database store::Other
                    (
                        View W ( ~filter [store::DB] (INNER) @Alloc | [store::DB] Shut id: [store::DB] ORDERS.ID PRIMARY KEY )
                    )
                    """.replace("(INNER) ", type);
            assertEquals("[[1], [2], [3], [4], [5], [6]]", rows(model, "id: o | $o.id"), type);
            RuntimeException read = assertThrows(NotImplementedException.class,
                    () -> Lean.run(model, "#>{store::Other.W}#->select(~[id])", "test::RT", connection), type);
            assertTrue(read.getMessage().contains("the view 'W' of store::Other"), read.getMessage());
        }
    }

    /** An order is there once for each row its filter's join keeps. A view's column by the same join reads that row; an
     *  (INNER) filter comes first, so the column's join is another. */
    @Test
    void aViewsColumnSharesTheJoinOfItsFilter() {
        String columns = " @After | [store::DB] Shut id: ORDERS.ID PRIMARY KEY, alloc: @After | ALLOC.ID";
        assertEquals("[[1, 20], [1, 60], [2, 60], [3, 60], [5, 60]]", viewRows("~filter [store::DB]" + columns));
        assertEquals("[[1, 20], [1, 20], [1, 50], [1, 50], [1, 60], [1, 60], [2, 50], [2, 60], [3, 50], [3, 60],"
                + " [5, 60]]", viewRows("~filter [store::DB] (INNER)" + columns));
    }

    @Test
    void aViewGroupsAndMakesDistinctTheRowsItsFilterKeeps() {
        for (String type : List.of(" (INNER)", "")) {
            String filter = "~filter [store::DB]" + type + " @After | [store::DB] Shut ";
            assertEquals("[[10, 2], [20, 1], [30, 1], [50, 1]]", viewRows(filter
                    + "~groupBy (ORDERS.ALLOC) id: ORDERS.ALLOC PRIMARY KEY, alloc: count(ORDERS.ID)"));
            assertEquals("[[1, 10], [2, 20], [3, 30], [5, 50]]", viewRows(filter
                    + "~distinct id: ORDERS.ID PRIMARY KEY, alloc: ORDERS.ALLOC"));
        }
    }

    @Test
    void aClassGroupsTheRowsItsFilterKeeps() {
        for (String type : List.of("(INNER) ", "(OUTER) ", "")) {
            String grouped = MODEL.replace("~filter [store::DB] NoAccount",
                            "~filter [store::DB] " + type + "@Spare | [store::DB] Late ~groupBy([store::DB] ORDERS.SPARE)")
                    .replace("id: [store::DB] ORDERS.ID",
                            "id: [store::DB] ORDERS.SPARE, alloc: [store::DB] sum(ORDERS.ALLOC)");
            assertEquals("[[2, 10]]", rows(grouped, "id: o | $o.id, alloc: o | $o.alloc"), type);
        }
    }

    /** A condition takes a join of its own, one a column takes too or begins with, and names another table's column at
     *  its end: the table there has a column of the name, and the condition reads it. */
    @Test
    void aConditionReadsTheRowOfAJoinAColumnTakes() {
        for (String type : List.of("(OUTER) ", "")) {
            String filter = "~filter [store::DB] " + type + "@Spare | [store::DB] Joined";
            for (String column : List.of("@Alloc | ALLOC.ACCOUNT", "@Alloc > @Account | ACCOUNT.ID")) {
                assertEquals("[[1, 100]]", rows(MODEL.replace("~filter [store::DB] NoAccount", filter)
                        .replace("id: [store::DB] ORDERS.ID", "id: [store::DB] ORDERS.ID, alloc: [store::DB] " + column),
                        "id: o | $o.id, alloc: o | $o.alloc"), type + column);
                assertEquals("[[1, 100]]", viewRows(filter + " id: ORDERS.ID PRIMARY KEY, alloc: " + column), type + column);
            }
        }
    }

    /** So of the joins the filter itself goes through. */
    @Test
    void aConditionReadsTheRowOfItsFiltersFirstJoin() {
        for (String type : List.of("(INNER)", "(OUTER)", "")) {
            assertEquals("[[1]]", orders(through(type, null, "Joined")), type);
            assertEquals("[[1]]", orders(through(type, type, "Joined")), type);
        }
    }

    /** A join on either of two columns, neither of them the other row's where it is null. */
    @Test
    void aNullIsNoMatchOfAJoinsOwnCondition() {
        assertEquals("[[2]]", orders("[store::DB] (INNER) @Either | [store::DB] NoAccount"));
        assertEquals("[[2], [3], [4]]", orders("[store::DB] (OUTER) @Either | [store::DB] NoAccount"));
    }
}
