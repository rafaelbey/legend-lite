package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;

import com.legend.testing.Lean;

import org.junit.jupiter.api.*;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for Order/OrderItem mappings with various combinations
 * of scalar columns and JSON-extracted properties.
 * 
 * Tests the expression-based property mapping feature — the engine's
 * semistructured scalar extraction:
 * {@code extractFromSemiStructured(col, 'path', 'SQLTYPE')}.
 */
@DisplayName("JSON Mapping Integration Tests")
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class JsonMappingIntegrationTest {

    private Sessions.Session connection;

    // =========================================================================
    // DATABASE DEFINITIONS
    // =========================================================================

    private static final String DATABASE_SCALAR = """
            ###Relational
            Database store::OrderDB (
                Table T_ORDERS (
                    ID INTEGER PRIMARY KEY,
                    CUSTOMER_NAME VARCHAR(100) NOT NULL,
                    TOTAL DECIMAL(10,2)
                )
                Table T_ORDER_ITEMS (
                    ID INTEGER PRIMARY KEY,
                    ORDER_ID INTEGER NOT NULL,
                    PRODUCT_NAME VARCHAR(100),
                    QUANTITY INTEGER,
                    PRICE DECIMAL(10,2)
                )
            )
            """;

    private static final String DATABASE_ORDER_JSON = """
            ###Relational
            Database store::OrderDB (
                Table T_ORDERS (
                    ID INTEGER PRIMARY KEY,
                    DATA JSON
                )
                Table T_ORDER_ITEMS (
                    ID INTEGER PRIMARY KEY,
                    ORDER_ID INTEGER NOT NULL,
                    PRODUCT_NAME VARCHAR(100),
                    QUANTITY INTEGER,
                    PRICE DECIMAL(10,2)
                )
            )
            """;

    private static final String DATABASE_ITEM_JSON = """
            ###Relational
            Database store::OrderDB (
                Table T_ORDERS (
                    ID INTEGER PRIMARY KEY,
                    CUSTOMER_NAME VARCHAR(100) NOT NULL,
                    TOTAL DECIMAL(10,2)
                )
                Table T_ORDER_ITEMS (
                    ID INTEGER PRIMARY KEY,
                    ORDER_ID INTEGER NOT NULL,
                    DATA JSON
                )
            )
            """;

    private static final String DATABASE_BOTH_JSON = """
            ###Relational
            Database store::OrderDB (
                Table T_ORDERS (
                    ID INTEGER PRIMARY KEY,
                    DATA JSON
                )
                Table T_ORDER_ITEMS (
                    ID INTEGER PRIMARY KEY,
                    ORDER_ID INTEGER NOT NULL,
                    DATA JSON
                )
            )
            """;

    private static final String CONNECTION = """
            ###Connection
            RelationalDatabaseConnection store::TestConnection {
                type: DuckDB;
                specification: DuckDB { };
                auth: Test;
            }
            """;

    private static final String RUNTIME = """
            ###Runtime
            import test::*;
            Runtime test::TestRuntime {
                mappings:
                [
                    model::OrderMapping
                ];
                connections:
                [
                    store::OrderDB:
                    [
                        environment: store::TestConnection
                    ]
                ];
            }
            """;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    // =========================================================================
    // TEST 1: Pure scalar columns (baseline)
    // =========================================================================

    @Nested
    @DisplayName("Scalar Columns Only")
    class ScalarColumnsTests {

        @BeforeEach
        void setupScalarTables() {
            try (Fixture stmt = Fixture.on(connection)) {
                stmt.execute("""
                        CREATE TABLE T_ORDERS (
                            ID INTEGER PRIMARY KEY,
                            CUSTOMER_NAME VARCHAR(100) NOT NULL,
                            TOTAL DECIMAL(10,2)
                        )
                        """);
                stmt.execute("""
                        CREATE TABLE T_ORDER_ITEMS (
                            ID INTEGER PRIMARY KEY,
                            ORDER_ID INTEGER NOT NULL,
                            PRODUCT_NAME VARCHAR(100),
                            QUANTITY INTEGER,
                            PRICE DECIMAL(10,2)
                        )
                        """);
                stmt.execute("INSERT INTO T_ORDERS VALUES (1, 'Alice', 150.00)");
                stmt.execute("INSERT INTO T_ORDERS VALUES (2, 'Bob', 75.50)");
                stmt.execute("INSERT INTO T_ORDER_ITEMS VALUES (1, 1, 'Widget', 2, 50.00)");
                stmt.execute("INSERT INTO T_ORDER_ITEMS VALUES (2, 1, 'Gadget', 1, 50.00)");
                stmt.execute("INSERT INTO T_ORDER_ITEMS VALUES (3, 2, 'Doohickey', 3, 25.17)");
            }
        }

        @Test
        @DisplayName("Order with scalar properties projects correctly")
        void testOrderScalarProjection() {
            String pureModel = """
                    ###Pure
                    import model::*;

                    Class model::Order {
                        id: Integer[1];
                        customerName: String[1];
                        total: Decimal[1];
                    }
                    """ + DATABASE_SCALAR + """
                    ###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        Order: Relational {
                            ~mainTable [OrderDB] T_ORDERS
                            id: [OrderDB] T_ORDERS.ID,
                            customerName: [OrderDB] T_ORDERS.CUSTOMER_NAME,
                            total: [OrderDB] T_ORDERS.TOTAL
                        }
                    )
                    """ + CONNECTION + RUNTIME;

            String query = "model::Order.all()->project([o | $o.id, o | $o.customerName], ['id', 'name'])";
            var result = Lean.run(pureModel, query, "test::TestRuntime", connection);

            assertEquals(2, result.rows().size());
            var row1 = result.rows().stream()
                    .filter(r -> ((Number) r.get(0)).intValue() == 1)
                    .findFirst().orElseThrow();
            assertEquals("Alice", row1.get(1));
        }

        @Test
        @DisplayName("OrderItem with scalar properties projects correctly")
        void testOrderItemScalarProjection() {
            String pureModel = """
                    ###Pure
                    import model::*;

                    Class model::OrderItem {
                        id: Integer[1];
                        orderId: Integer[1];
                        productName: String[1];
                        quantity: Integer[1];
                        price: Decimal[1];
                    }
                    """ + DATABASE_SCALAR + """
                    ###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        OrderItem: Relational {
                            ~mainTable [OrderDB] T_ORDER_ITEMS
                            id: [OrderDB] T_ORDER_ITEMS.ID,
                            orderId: [OrderDB] T_ORDER_ITEMS.ORDER_ID,
                            productName: [OrderDB] T_ORDER_ITEMS.PRODUCT_NAME,
                            quantity: [OrderDB] T_ORDER_ITEMS.QUANTITY,
                            price: [OrderDB] T_ORDER_ITEMS.PRICE
                        }
                    )
                    """ + CONNECTION + RUNTIME;

            String query = "model::OrderItem.all()->project([i | $i.productName, i | $i.quantity], ['product', 'qty'])";
            var result = Lean.run(pureModel, query, "test::TestRuntime", connection);

            assertEquals(3, result.rows().size());
        }
    }

    // =========================================================================
    // TEST 2: Order JSON, Items Scalar
    // =========================================================================

    @Nested
    @DisplayName("Order JSON + Items Scalar")
    class OrderJsonItemsScalarTests {

        @BeforeEach
        void setupTables() {
            try (Fixture stmt = Fixture.on(connection)) {
                stmt.execute("""
                        CREATE TABLE T_ORDERS (
                            ID INTEGER PRIMARY KEY,
                            DATA JSON
                        )
                        """);
                stmt.execute("""
                        CREATE TABLE T_ORDER_ITEMS (
                            ID INTEGER PRIMARY KEY,
                            ORDER_ID INTEGER NOT NULL,
                            PRODUCT_NAME VARCHAR(100),
                            QUANTITY INTEGER,
                            PRICE DECIMAL(10,2)
                        )
                        """);
                stmt.execute("INSERT INTO T_ORDERS VALUES (1, '{\"customerName\": \"Alice\", \"total\": 150.00}')");
                stmt.execute("INSERT INTO T_ORDERS VALUES (2, '{\"customerName\": \"Bob\", \"total\": 75.50}')");
                stmt.execute("INSERT INTO T_ORDER_ITEMS VALUES (1, 1, 'Widget', 2, 50.00)");
                stmt.execute("INSERT INTO T_ORDER_ITEMS VALUES (2, 1, 'Gadget', 1, 50.00)");
            }
        }

        @Test
        @DisplayName("Order with JSON-extracted properties")
        void testOrderJsonProperties() {
            String pureModel = """
                    ###Pure
                    import model::*;

                    Class model::Order {
                        id: Integer[1];
                        customerName: String[1];
                        total: Float[1];
                    }
                    """ + DATABASE_ORDER_JSON + """
                    ###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        Order: Relational {
                            ~mainTable [OrderDB] T_ORDERS
                            id: [OrderDB] T_ORDERS.ID,
                            customerName: extractFromSemiStructured([OrderDB] T_ORDERS.DATA, 'customerName', 'VARCHAR'),
                            total: extractFromSemiStructured([OrderDB] T_ORDERS.DATA, 'total', 'FLOAT')
                        }
                    )
                    """ + CONNECTION + RUNTIME;

            String query = "model::Order.all()->project([o | $o.id, o | $o.customerName, o | $o.total], ['id', 'name', 'total'])";

            var plan = com.legend.Compiler.query(com.legend.Compiler.compileModel(pureModel), query).plan("test::TestRuntime");
            String sql = plan.sql();
            System.out.println("Order JSON SQL: " + sql);

            assertTrue(sql.contains("CAST"), "SQL should contain CAST for JSON extraction");
            assertTrue(sql.contains("customerName") || sql.contains("'customerName'"),
                    "SQL should extract customerName from JSON");

            var result = Lean.run(pureModel, query, "test::TestRuntime", connection);
            assertEquals(2, result.rows().size());

            var aliceRow = result.rows().stream()
                    .filter(r -> ((Number) r.get(0)).intValue() == 1)
                    .findFirst().orElseThrow();
            assertEquals("Alice", aliceRow.get(1));
        }

        @Test
        @DisplayName("Mixed: Order ID scalar + name from JSON")
        void testMixedOrderProperties() {
            String pureModel = """
                    ###Pure
                    import model::*;

                    Class model::Order {
                        id: Integer[1];
                        customerName: String[1];
                    }
                    """ + DATABASE_ORDER_JSON + """
                    ###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        Order: Relational {
                            ~mainTable [OrderDB] T_ORDERS
                            id: [OrderDB] T_ORDERS.ID,
                            customerName: extractFromSemiStructured([OrderDB] T_ORDERS.DATA, 'customerName', 'VARCHAR')
                        }
                    )
                    """ + CONNECTION + RUNTIME;

            String query = "model::Order.all()->filter(o | $o.id == 2)->project([o | $o.customerName], ['name'])";
            var result = Lean.run(pureModel, query, "test::TestRuntime", connection);

            assertEquals(1, result.rows().size());
            assertEquals("Bob", result.rows().get(0).get(0));
        }
    }

    /** What {@code expression}, mapped to a property of {@code pureType}, answers for each order. */
    private java.util.List<Object> mapped(String expression, String pureType) {
        String pureModel = "###Pure\nClass model::Order { id: Integer[1]; value: String[0..1]; }\n"
                .replace("String", pureType) + DATABASE_ORDER_JSON + """
                ###Mapping
                import model::*;
                import store::*;
                Mapping model::OrderMapping (
                    Order: Relational {
                        ~mainTable [OrderDB] T_ORDERS
                        id: [OrderDB] T_ORDERS.ID,
                        value: [OrderDB] T_ORDERS.DATA
                    }
                )
                """.replace("[OrderDB] T_ORDERS.DATA", expression) + CONNECTION + RUNTIME;
        return Lean.run(pureModel, "model::Order.all()->sortBy(o | $o.id)"
                + "->project([o | $o.value], ['value'])", "test::TestRuntime", connection)
                .rows().stream().map(r -> r.get(0)).toList();
    }

    // =========================================================================
    // A path into a JSON column
    // =========================================================================

    @Nested
    @DisplayName("A path into a JSON column")
    class PathTests {

        private static final java.util.Map<String, java.util.List<java.util.List<String>>> ROWS = java.util.Map.of(
                "T_ORDERS", java.util.List.of(
                        java.util.List.of("1", """
                                {"dates": {"trade": "2024-06-03"}, "a.b": "dotted",
                                 "legs": [{"hop": "HP-1", "qty": 7}, {"hop": "HP-2", "qty": 9}],
                                 "grid": [[1, 2], [3, 4]], "desk info": {"book.code": "EQ-NY"}}"""),
                        java.util.List.of("2", "{\"legs\": []}")),
                "T_ORDER_ITEMS", java.util.List.of());

        @BeforeEach
        void setupTables() {
            try (Fixture stmt = Fixture.on(connection)) {
                stmt.seed(com.legend.Compiler.parseModel(DATABASE_ORDER_JSON).elements(), ROWS);
            }
        }

        /** What {@code extractFromSemiStructured(DATA, path, sqlType)} answers for each row, mapped to a property. */
        private java.util.List<Object> extracted(String path, String sqlType, String pureType) {
            return mapped("extractFromSemiStructured([OrderDB] T_ORDERS.DATA, '%s', '%s')".formatted(path, sqlType),
                    pureType);
        }

        @Test
        @DisplayName("reads a member of a member, an element, and an element of an element")
        void readsEachStep() {
            assertEquals(java.util.Arrays.asList("HP-1", null), extracted("legs[0].hop", "VARCHAR", "String"));
            assertEquals(java.util.Arrays.asList("HP-2", null), extracted("legs[1].hop", "VARCHAR", "String"));
            assertEquals(java.util.Arrays.asList(9L, null), extracted("legs[1].qty", "INTEGER", "Integer"));
            assertEquals(java.util.Arrays.asList(2L, null), extracted("grid[0][1]", "INTEGER", "Integer"));
            assertEquals(java.util.Arrays.asList(3L, null), extracted("grid[1][0]", "INTEGER", "Integer"));
            assertEquals(java.util.Arrays.asList("2024-06-03", null), extracted("dates.trade", "VARCHAR", "String"));
        }

        @Test
        @DisplayName("reads a quoted member whole, its dots and spaces with it")
        void readsAQuotedMemberWhole() {
            assertEquals(java.util.Arrays.asList("EQ-NY", null),
                    extracted("[\"desk info\"][\"book.code\"]", "VARCHAR", "String"));
            assertEquals(java.util.Arrays.asList("dotted", null), extracted("[\"a.b\"]", "VARCHAR", "String"));
            assertEquals(java.util.Arrays.asList(null, null), extracted("a.b", "VARCHAR", "String"));
        }

        @Test
        @DisplayName("a JSON null read as text is absent; the word null, a number and a boolean are their text")
        void readsANullAsNothing() {
            String model = DATABASE_ITEM_JSON + CONNECTION
                    + "###Runtime\nRuntime test::R { mappings: []; connections: [ store::OrderDB: [ c: store::TestConnection ] ]; }";
            try (Sessions.Session own = LaneFloor.backend().openSession(); Fixture tables = Fixture.on(own)) {
                tables.seed(com.legend.Compiler.parseModel(DATABASE_ITEM_JSON).elements(), java.util.Map.of("T_ORDERS", java.util.List.of(), "T_ORDER_ITEMS",
                        java.util.List.of(java.util.List.of("1", "1", "{\"v\": null}"),
                                java.util.List.of("2", "1", "{\"v\": \"null\"}"), java.util.List.of("3", "1", "{}"),
                                java.util.List.of("4", "1", "{\"v\": 7}"), java.util.List.of("5", "1", "{\"v\": true}"))));
                assertEquals("[[null, none], [null, null], [null, none], [7, 7], [true, true]]", Lean.run(model,
                        "|#>{store::OrderDB.T_ORDER_ITEMS}#->sort(ascending(~ID))->project(~["
                                + "v: r|$r.DATA->get('v')->to(@String), w: r|$r.DATA->get('v')->to(@String)->coalesce('none')])",
                        "test::R", own).rows().toString());
            }
        }

        @Test
        @DisplayName("refuses a path legend-engine cannot read")
        void refusesAPathItCannotRead() {
            for (String path : java.util.List.of("legs[x]", "legs[0", "legs[0]hop", "legs[-1]")) {
                assertTrue(assertThrows(com.legend.error.NotImplementedException.class,
                        () -> extracted(path, "VARCHAR", "String")).getMessage()
                        .contains("the path '" + path + "' of an extractFromSemiStructured cannot be read"), path);
            }
        }
    }

    // =========================================================================
    // The array functions of a mapping
    // =========================================================================

    @Nested
    @DisplayName("An array function over an array in a JSON column")
    class ArrayTests {

        // orders: legs with an absent, a null and a full member; no leg; no legs; no document; a null among the legs
        private static final java.util.Map<String, java.util.List<java.util.List<String>>> ROWS = java.util.Map.of(
                "T_ORDERS", java.util.List.of(
                        java.util.List.of("1", """
                                {"legs": [{"hop": "HP-2", "qty": 9, "px": 1.5, "tags": ["x", "y"]},
                                          {"hop": "HP-1", "qty": 100, "px": 2.25, "tags": []},
                                          {"hop": null, "tags": null}, {"qty": -3, "tags": ["z"]}],
                                 "nums": [3, 1, 2, 1], "words": ["b", "a"], "days": ["2024-06-03", "2023-01-02"]}"""),
                        java.util.List.of("2", "{\"legs\": [], \"nums\": [], \"words\": [], \"days\": []}"),
                        java.util.List.of("3", "{}"),
                        java.util.Arrays.asList("4", null),
                        java.util.List.of("5", "{\"legs\": [null, {\"hop\": \"HP-1\", \"tags\": [null, \"x\"]}]}")),
                "T_ORDER_ITEMS", java.util.List.of(
                        java.util.Arrays.asList("10", "1", null, null, null),
                        java.util.Arrays.asList("11", "2", null, null, null)));

        @BeforeEach
        void setupTables() {
            try (Fixture stmt = Fixture.on(connection)) {
                stmt.seed(com.legend.Compiler.parseModel(DATABASE_ORDER_JSON).elements(), ROWS);
            }
        }

        private static String array(String path, String type) {
            return "extractFromSemiStructured([OrderDB] T_ORDERS.DATA, '" + path + "', '" + type + "[]')";
        }

        private void answers(Object first, Object overNothing, String expression, String pureType) {
            assertEquals(java.util.Arrays.asList(first, overNothing, overNothing, overNothing),
                    mapped(expression, pureType).subList(0, 4), expression);
        }

        @Test
        @DisplayName("counts, reduces and joins what a wildcard collects: no null, and nothing over no element")
        void overAWildcard() {
            answers("HP-2,HP-1", null, "array_to_string(" + array("legs[*].hop", "VARCHAR") + ", ',')", "String");
            answers("9,100,-3", null, "array_to_string(" + array("legs[*].qty", "INTEGER") + ", ',')", "String");
            answers("HP-1,HP-2", null,
                    "array_to_string(array_sort(" + array("legs[*].hop", "VARCHAR") + "), ',')", "String");
            answers(4L, 0L, "array_size(" + array("legs[*]", "SEMISTRUCTURED") + ")", "Integer");
            answers(100L, null, "array_max(" + array("legs[*].qty", "INTEGER") + ")", "Integer");
            answers(-3L, null, "array_min(" + array("legs[*].qty", "INTEGER") + ")", "Integer");
            answers(106L, null, "array_sum(" + array("legs[*].qty", "INTEGER") + ")", "Integer");
            answers(3.75, null, "array_sum(" + array("legs[*].px", "FLOAT") + ")", "Float");
            answers(true, false, "array_contains(" + array("legs[*].hop", "VARCHAR") + ", 'HP-1')", "Boolean");
            answers(false, false, "array_contains(" + array("legs[*].hop", "VARCHAR") + ", 'HP-7')", "Boolean");
        }

        @Test
        @DisplayName("reads two wildcards as one flat array")
        void overTwoWildcards() {
            answers("x,y,z", null, "array_to_string(" + array("legs[*].tags[*]", "VARCHAR") + ", ',')", "String");
        }

        @Test
        @DisplayName("answers what legend-engine's own models of these functions answer")
        void legendEnginesModels() {
            String nums = array("nums", "INTEGER");
            String words = array("words", "VARCHAR");
            answers("3,1,2,1", null, "array_to_string(" + nums + ", ',')", "String");
            answers("1,1,2,3", null, "array_to_string(array_sort(" + nums + "), ',')", "String");
            answers("1,2,1,3", null, "array_to_string(array_reverse(" + nums + "), ',')", "String");
            answers("1,2,3", null, "array_to_string(array_sort(array_distinct(" + nums + ")), ',')", "String");
            answers("b,a,b,a", null, "array_to_string(array_concatenate(" + words + ", " + words + "), ',')", "String");
            answers("3,1,2,1,9", "9", "array_to_string(array_append(" + nums + ", 9), ',')", "String");
            answers(7L, null, "array_sum(" + nums + ")", "Integer");
            answers(1L, 0L, "array_size(array_filter(" + array("legs", "SEMISTRUCTURED")
                    + ", d | extractFromSemiStructured($d, 'qty', 'INTEGER') > 50))", "Integer");
            answers("HP-2,HP-1", null, "array_to_string(array_transform(" + array("legs", "SEMISTRUCTURED")
                    + ", d | extractFromSemiStructured($d, 'hop', 'VARCHAR')), ',')", "String");
        }

        @Test
        @DisplayName("gives a transform's lambda each document, one with no member among them, and joins dates")
        void transformsDocuments() {
            answers("HP-2,HP-1,none,none", null, "array_to_string(array_transform(" + array("legs", "SEMISTRUCTURED")
                    + ", d | coalesce(extractFromSemiStructured($d, 'hop', 'VARCHAR'), 'none')), ',')", "String");
            answers("2024-06-03,2023-01-02", null, "array_to_string(" + array("days", "DATE") + ", ',')", "String");
        }

        @Test
        @DisplayName("keeps a lambda's parameter apart from a wildcard's inside it")
        void aParameterNamedAsAWildcards() {
            answers("x|y;z", null, "array_to_string(array_transform(" + array("legs", "SEMISTRUCTURED")
                    + ", wc1 | array_to_string(extractFromSemiStructured($wc1, 'tags[*]', 'VARCHAR[]'), '|')), ';')",
                    "String");
        }

        @Test
        @DisplayName("counts a null among an array's documents, as legend-engine does")
        void aNullAmongDocuments() {
            assertEquals(java.util.Arrays.asList(4L, 0L, 0L, 0L, 2L),
                    mapped("array_size(" + array("legs[*]", "SEMISTRUCTURED") + ")", "Integer"));
            assertEquals(java.util.Arrays.asList("HP-2,HP-1", null, null, null, "HP-1"),
                    mapped("array_to_string(" + array("legs[*].hop", "VARCHAR") + ", ',')", "String"));
            // the null stays a document through what thins, reorders, joins or flattens the array (the fifth order's
            // legs, and the tags of its one leg that has some)
            String legs = array("legs", "SEMISTRUCTURED");
            String tags = "array_flatten(array_transform(" + legs
                    + ", d | extractFromSemiStructured($d, 'tags', 'SEMISTRUCTURED[]')))";
            for (var counted : java.util.Map.of(
                    "array_filter(" + legs + ", d | isNull(extractFromSemiStructured($d, 'hop', 'VARCHAR')))", 1L,
                    "array_reverse(" + legs + ")", 2L,
                    "array_concatenate(" + legs + ", " + legs + ")", 4L,
                    tags, 2L,
                    "array_reverse(" + tags + ")", 2L,
                    array("legs[*].tags[*]", "SEMISTRUCTURED"), 2L).entrySet()) {
                assertEquals(counted.getValue(), mapped("array_size(" + counted.getKey() + ")", "Integer").get(4),
                        counted.getKey());
            }
        }

        @Test
        @DisplayName("counts a null among a document's elements through what derives a list from them")
        void aNullAmongElements() {
            String elements = "fromJson('[null,{\"a\":1},null]')->toMany(@Variant)";
            String model = com.legend.testbackend.StorelessRuntime.with("", LaneFloor.backend().type());
            for (var counted : java.util.List.of(
                    java.util.Map.entry("", 3L),
                    java.util.Map.entry("->tail()", 2L),
                    java.util.Map.entry("->init()", 2L),
                    java.util.Map.entry("->reverse()", 3L),
                    java.util.Map.entry("->map(y | $y)", 3L),
                    java.util.Map.entry("->map(y | [$y, $y])", 6L),
                    java.util.Map.entry("->filter(y | $y->get('a')->isEmpty())", 2L),
                    // a function that may answer nothing leaves no element for it
                    java.util.Map.entry("->map(y | $y->get('a'))", 1L))) {
                assertEquals(java.util.List.of(counted.getValue()), Lean.run(model, "|#TDS\n  id\n  1\n#->extend(~v: x | "
                        + elements + counted.getKey() + "->size())", com.legend.testbackend.StorelessRuntime.RUNTIME,
                        connection).rows().stream().map(r -> r.get(1)).toList(), counted.getKey());
            }
        }

        @Test
        @DisplayName("holds no place for a null among a document's values, however the list is derived")
        void aNullAmongValues() {
            String values = "fromJson('[1,null,2]')->toMany(@Integer)";
            String model = com.legend.testbackend.StorelessRuntime.with("", LaneFloor.backend().type());
            for (String holds : java.util.List.of(
                    " == [1, 2]",
                    "->tail() == [2]",
                    "->init() == [1]",
                    "->reverse() == [2, 1]",
                    "->sort() == [1, 2]",
                    "->concatenate([3]) == [1, 2, 3]",
                    "->map(q | [$q, $q]) == [1, 1, 2, 2]",
                    "->filter(q | true) == [1, 2]",
                    "->drop(1) == [2]",
                    // what reads a list by position reads its values, and no place between them
                    "->at(1) == 2",
                    "->indexOf(2) == 1")) {
                assertEquals(java.util.List.of(true), Lean.run(model, "|#TDS\n  id\n  1\n#->extend(~v: x | " + values
                        + holds + ")", com.legend.testbackend.StorelessRuntime.RUNTIME, connection).rows().stream()
                        .map(r -> r.get(1)).toList(), holds);
            }
        }

        @Test
        @DisplayName("reads the same in a view's column, a store's filter and at the end of a join")
        void inAViewAFilterAndAJoin() {
            String model = """
                    ###Pure
                    Class model::Order { id: Integer[1]; hops: String[0..1]; }
                    Class model::Line { id: Integer[1]; order: model::Order[0..1]; hops: String[0..1]; }
                    Class model::Seen { id: Integer[1]; hops: String[0..1]; }
                    ###Relational
                    Database store::OrderDB (
                        Table T_ORDERS (ID INTEGER PRIMARY KEY, DATA JSON)
                        Table T_ORDER_ITEMS (ID INTEGER PRIMARY KEY, ORDER_ID INTEGER NOT NULL,
                            PRODUCT_NAME VARCHAR(100), QUANTITY INTEGER, PRICE DECIMAL(10,2))
                        View V (ID: T_ORDERS.ID PRIMARY KEY,
                            HOPS: array_to_string(extractFromSemiStructured(T_ORDERS.DATA, 'legs[*].hop',
                                'VARCHAR[]'), ','))
                        Filter HasLegs(array_size(extractFromSemiStructured(T_ORDERS.DATA, 'legs[*]',
                            'SEMISTRUCTURED[]')) > 0)
                        Join LineOrder(T_ORDER_ITEMS.ORDER_ID = T_ORDERS.ID)
                    )
                    ###Mapping
                    import store::*;
                    Mapping model::OrderMapping (
                        *model::Order: Relational {
                            ~filter [OrderDB] HasLegs
                            ~mainTable [OrderDB] T_ORDERS
                            id: [OrderDB] T_ORDERS.ID,
                            hops: array_to_string(extractFromSemiStructured([OrderDB] T_ORDERS.DATA, 'legs[*].hop',
                                'VARCHAR[]'), ',')
                        }
                        *model::Line: Relational {
                            ~mainTable [OrderDB] T_ORDER_ITEMS
                            id: [OrderDB] T_ORDER_ITEMS.ID, order: [OrderDB] @LineOrder,
                            hops: [OrderDB] @LineOrder | array_to_string(extractFromSemiStructured(T_ORDERS.DATA,
                                'legs[*].hop', 'VARCHAR[]'), ',')
                        }
                        *model::Seen: Relational { ~mainTable [OrderDB] V id: [OrderDB] V.ID, hops: [OrderDB] V.HOPS }
                    )
                    """ + CONNECTION + RUNTIME;
            assertEquals("[[1, HP-2,HP-1], [5, HP-1]]", rows(model, "model::Order.all()->sortBy(o|$o.id)->project([o|$o.id, o|$o.hops], "
                    + "['id', 'v'])"));
            assertEquals("[[1, HP-2,HP-1], [2, null], [3, null], [4, null], [5, HP-1]]", rows(model,
                    "model::Seen.all()->sortBy(s|$s.id)->project([s|$s.id, s|$s.hops], ['id', 'v'])"));
            assertEquals("[[10, HP-2,HP-1], [11, null]]", rows(model,
                    "model::Line.all()->sortBy(l|$l.id)->project([l|$l.id, l|$l.hops], ['id', 'v'])"));
            assertEquals("[[10, HP-2,HP-1], [11, null]]", rows(model,
                    "model::Line.all()->sortBy(l|$l.id)->project([l|$l.id, l|$l.order.hops], ['id', 'v'])"));
        }

        private String rows(String model, String query) {
            return Lean.run(model, query, "test::TestRuntime", connection).rows().stream()
                    .map(r -> java.util.Arrays.asList(r.get(0), r.get(1))).toList().toString();
        }

        @Test
        @DisplayName("refuses an array read as one value, an array of arrays, and a function that reads a position")
        void refuses() {
            String legs = array("legs", "SEMISTRUCTURED");
            for (String[] refused : new String[][] {
                    {array("legs[*].hop", "VARCHAR"), "answers an array here, where one value is read"},
                    {"array_sort(" + array("nums", "INTEGER") + ")", "answers an array here, where one value is read"},
                    {"array_to_string(array_transform(" + legs + ", x | extractFromSemiStructured($x, 'tags', "
                            + "'VARCHAR[]')), ';')", "answers an array here, where one value is read"},
                    {"array_to_string(array_transform(" + array("legs[*].hop", "VARCHAR") + ", x | coalesce($x, 'none')), ',')",
                            "array_transform over an array of values"},
                    {"array_to_string(array_transform(array_filter(" + array("legs[*].hop", "VARCHAR")
                            + ", x | isNull($x)), y | 'k'), ',')", "array_transform over an array of values"},
                    {"array_to_string(" + array("nums", "BOOLEAN") + ", ',')", "array_to_string over an array of Boolean"},
                    {"array_to_string(" + legs + ", ',')", "array_to_string over an array of documents"},
                    {"array_max(" + array("words", "VARCHAR") + ")", "array_max over an array of String"},
                    {"array_first(" + array("words", "VARCHAR") + ")", "'array_first' is not supported"},
                    {"array_size(" + array("legs[*].hop", "VARCHAR") + ")", "array_size over an array of values"},
                    {"array_position(" + array("words", "VARCHAR") + ", 'a')", "'array_position' is not supported"},
                    {"array_sort(" + legs + ")", "answers an array here, where one value is read"},
                    {"array_size(array_distinct(" + legs + "))", "array_distinct over an array of documents"},
                    {"array_size([OrderDB] T_ORDERS.DATA)", "an array function is supported over an array"}}) {
                String message = assertThrows(com.legend.error.NotImplementedException.class,
                        () -> mapped(refused[0], "String")).getMessage();
                assertTrue(message.contains(refused[1]), refused[0] + ": " + message);
            }
        }
    }

    // =========================================================================
    // TEST 3: Order Scalar, Items JSON
    // =========================================================================

    @Nested
    @DisplayName("Order Scalar + Items JSON")
    class OrderScalarItemsJsonTests {

        @BeforeEach
        void setupTables() {
            try (Fixture stmt = Fixture.on(connection)) {
                stmt.execute("""
                        CREATE TABLE T_ORDERS (
                            ID INTEGER PRIMARY KEY,
                            CUSTOMER_NAME VARCHAR(100) NOT NULL,
                            TOTAL DECIMAL(10,2)
                        )
                        """);
                stmt.execute("""
                        CREATE TABLE T_ORDER_ITEMS (
                            ID INTEGER PRIMARY KEY,
                            ORDER_ID INTEGER NOT NULL,
                            DATA JSON
                        )
                        """);
                stmt.execute("INSERT INTO T_ORDERS VALUES (1, 'Alice', 150.00)");
                stmt.execute(
                        "INSERT INTO T_ORDER_ITEMS VALUES (1, 1, '{\"productName\": \"Widget\", \"quantity\": 2, \"price\": 50.00}')");
                stmt.execute(
                        "INSERT INTO T_ORDER_ITEMS VALUES (2, 1, '{\"productName\": \"Gadget\", \"quantity\": 1, \"price\": 50.00}')");
            }
        }

        @Test
        @DisplayName("OrderItem with JSON-extracted properties")
        void testOrderItemJsonProperties() {
            String pureModel = """
                    ###Pure
                    import model::*;

                    Class model::OrderItem {
                        id: Integer[1];
                        orderId: Integer[1];
                        productName: String[1];
                        quantity: Integer[1];
                        price: Float[1];
                    }
                    """ + DATABASE_ITEM_JSON + """
                    ###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        OrderItem: Relational {
                            ~mainTable [OrderDB] T_ORDER_ITEMS
                            id: [OrderDB] T_ORDER_ITEMS.ID,
                            orderId: [OrderDB] T_ORDER_ITEMS.ORDER_ID,
                            productName: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'productName', 'VARCHAR'),
                            quantity: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'quantity', 'INTEGER'),
                            price: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'price', 'FLOAT')
                        }
                    )
                    """ + CONNECTION + RUNTIME;

            String query = "model::OrderItem.all()->project([i | $i.productName, i | $i.quantity, i | $i.price], ['product', 'qty', 'price'])";

            var plan = com.legend.Compiler.query(com.legend.Compiler.compileModel(pureModel), query).plan("test::TestRuntime");
            String sql = plan.sql();
            System.out.println("OrderItem JSON SQL: " + sql);

            var result = Lean.run(pureModel, query, "test::TestRuntime", connection);
            assertEquals(2, result.rows().size());

            var widgetRow = result.rows().stream()
                    .filter(r -> "Widget".equals(r.get(0)))
                    .findFirst().orElseThrow();
            assertEquals(2, ((Number) widgetRow.get(1)).intValue());
        }

        @Test
        @DisplayName("Filter on scalar column, project JSON properties")
        void testFilterScalarProjectJson() {
            // Note: Filter on JSON-extracted properties requires additional work
            // For now, filter on scalar columns works correctly
            String pureModel = """
                    ###Pure
                    import model::*;

                    Class model::OrderItem {
                        id: Integer[1];
                        orderId: Integer[1];
                        quantity: Integer[1];
                    }
                    """ + DATABASE_ITEM_JSON + """
                    ###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        OrderItem: Relational {
                            ~mainTable [OrderDB] T_ORDER_ITEMS
                            id: [OrderDB] T_ORDER_ITEMS.ID,
                            orderId: [OrderDB] T_ORDER_ITEMS.ORDER_ID,
                            quantity: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'quantity', 'INTEGER')
                        }
                    )
                    """ + CONNECTION + RUNTIME;

            // Filter on scalar orderId, project JSON quantity
            String query = "model::OrderItem.all()->filter(i | $i.orderId == 1)->project([i | $i.id, i | $i.quantity], ['id', 'qty'])";
            var result = Lean.run(pureModel, query, "test::TestRuntime", connection);

            assertEquals(2, result.rows().size());
        }
    }

    // =========================================================================
    // TEST 4: Both Order and Items JSON
    // =========================================================================

    @Nested
    @DisplayName("Both Order and Items JSON")
    class BothJsonTests {

        @BeforeEach
        void setupTables() {
            try (Fixture stmt = Fixture.on(connection)) {
                stmt.execute("""
                        CREATE TABLE T_ORDERS (
                            ID INTEGER PRIMARY KEY,
                            DATA JSON
                        )
                        """);
                stmt.execute("""
                        CREATE TABLE T_ORDER_ITEMS (
                            ID INTEGER PRIMARY KEY,
                            ORDER_ID INTEGER NOT NULL,
                            DATA JSON
                        )
                        """);
                stmt.execute(
                        "INSERT INTO T_ORDERS VALUES (1, '{\"customerName\": \"Alice\", \"status\": \"shipped\"}')");
                stmt.execute(
                        "INSERT INTO T_ORDER_ITEMS VALUES (1, 1, '{\"productName\": \"Widget\", \"quantity\": 2}')");
                stmt.execute(
                        "INSERT INTO T_ORDER_ITEMS VALUES (2, 1, '{\"productName\": \"Gadget\", \"quantity\": 1}')");
            }
        }

        @Test
        @DisplayName("Both Order and OrderItem with JSON-extracted properties")
        void testBothJsonProperties() {
            String pureModel = """
                    ###Pure
                    import model::*;

                    Class model::Order {
                        id: Integer[1];
                        customerName: String[1];
                        status: String[1];
                    }
                    Class model::OrderItem {
                        id: Integer[1];
                        orderId: Integer[1];
                        productName: String[1];
                        quantity: Integer[1];
                    }
                    """ + DATABASE_BOTH_JSON + """
                    ###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        Order: Relational {
                            ~mainTable [OrderDB] T_ORDERS
                            id: [OrderDB] T_ORDERS.ID,
                            customerName: extractFromSemiStructured([OrderDB] T_ORDERS.DATA, 'customerName', 'VARCHAR'),
                            status: extractFromSemiStructured([OrderDB] T_ORDERS.DATA, 'status', 'VARCHAR')
                        }
                        OrderItem: Relational {
                            ~mainTable [OrderDB] T_ORDER_ITEMS
                            id: [OrderDB] T_ORDER_ITEMS.ID,
                            orderId: [OrderDB] T_ORDER_ITEMS.ORDER_ID,
                            productName: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'productName', 'VARCHAR'),
                            quantity: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'quantity', 'INTEGER')
                        }
                    )
                    """ + CONNECTION + RUNTIME;

            // Query orders
            String orderQuery = "model::Order.all()->project([o | $o.customerName, o | $o.status], ['name', 'status'])";
            var orderResult = Lean.run(pureModel, orderQuery, "test::TestRuntime", connection);
            assertEquals(1, orderResult.rows().size());
            assertEquals("Alice", orderResult.rows().get(0).get(0));
            assertEquals("shipped", orderResult.rows().get(0).get(1));

            // Query items
            String itemQuery = "model::OrderItem.all()->project([i | $i.productName, i | $i.quantity], ['product', 'qty'])";
            var itemResult = Lean.run(pureModel, itemQuery, "test::TestRuntime", connection);
            assertEquals(2, itemResult.rows().size());
        }
    }

    // =========================================================================
    // TEST 5: Association with JSON Properties
    // =========================================================================

    @Nested
    @DisplayName("Association with JSON Properties")
    class AssociationWithJsonTests {

        @BeforeEach
        void setupTables() {
            try (Fixture stmt = Fixture.on(connection)) {
                stmt.execute("""
                        CREATE TABLE T_ORDERS (
                            ID INTEGER PRIMARY KEY,
                            DATA JSON
                        )
                        """);
                stmt.execute("""
                        CREATE TABLE T_ORDER_ITEMS (
                            ID INTEGER PRIMARY KEY,
                            ORDER_ID INTEGER NOT NULL,
                            DATA JSON
                        )
                        """);
                // Alice has 2 items
                stmt.execute(
                        "INSERT INTO T_ORDERS VALUES (1, '{\"customerName\": \"Alice\", \"status\": \"shipped\"}')");
                stmt.execute(
                        "INSERT INTO T_ORDER_ITEMS VALUES (1, 1, '{\"productName\": \"Widget\", \"quantity\": 2}')");
                stmt.execute(
                        "INSERT INTO T_ORDER_ITEMS VALUES (2, 1, '{\"productName\": \"Gadget\", \"quantity\": 1}')");
                // Bob has 1 item
                stmt.execute("INSERT INTO T_ORDERS VALUES (2, '{\"customerName\": \"Bob\", \"status\": \"pending\"}')");
                stmt.execute(
                        "INSERT INTO T_ORDER_ITEMS VALUES (3, 2, '{\"productName\": \"Doohickey\", \"quantity\": 5}')");
            }
        }

        @Test
        @DisplayName("Project through association: model::Order.all()->project([o | $o.items.productName])")
        void testProjectThroughAssociation() {
            String pureModel = """
###Pure
                    import model::*;
                    import store::*;

                    Class model::Order {
                        id: Integer[1];
                        customerName: String[1];
                    }
                    Class model::OrderItem {
                        id: Integer[1];
                        orderId: Integer[1];
                        productName: String[1];
                    }
                    Association model::Order_OrderItem {
                        order: Order[1];
                        items: OrderItem[*];
                    }
###Relational
                    Database store::OrderDB (
                        Table T_ORDERS (
                            ID INTEGER PRIMARY KEY,
                            DATA JSON
                        )
                        Table T_ORDER_ITEMS (
                            ID INTEGER PRIMARY KEY,
                            ORDER_ID INTEGER NOT NULL,
                            DATA JSON
                        )
                        Join Order_OrderItem(T_ORDERS.ID = T_ORDER_ITEMS.ORDER_ID)
                    )
###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        Order: Relational {
                            ~mainTable [OrderDB] T_ORDERS
                            id: [OrderDB] T_ORDERS.ID,
                            customerName: extractFromSemiStructured([OrderDB] T_ORDERS.DATA, 'customerName', 'VARCHAR')
                        }
                        OrderItem: Relational {
                            ~mainTable [OrderDB] T_ORDER_ITEMS
                            id: [OrderDB] T_ORDER_ITEMS.ID,
                            orderId: [OrderDB] T_ORDER_ITEMS.ORDER_ID,
                            productName: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'productName', 'VARCHAR')
                        }
                    
                        model::Order_OrderItem: Relational { AssociationMapping ( order: [store::OrderDB]@Order_OrderItem, items: [store::OrderDB]@Order_OrderItem ) }
)
                    """ + CONNECTION + RUNTIME;

            // Project order's customer name and item's product name (via association)
            String query = "model::Order.all()->project([o | $o.customerName, o | $o.items.productName], ['customer', 'product'])";

            var plan = com.legend.Compiler.query(com.legend.Compiler.compileModel(pureModel), query).plan("test::TestRuntime");
            String sql = plan.sql();
            System.out.println("Association + JSON SQL: " + sql);

            // Should have LEFT OUTER JOIN for association navigation
            assertTrue(sql.contains("LEFT OUTER JOIN"), "Should use LEFT OUTER JOIN for association navigation");
            assertTrue(sql.contains("CAST"), "Should have CAST for JSON extraction");

            var result = Lean.run(pureModel, query, "test::TestRuntime", connection);

            // Alice has 2 items, Bob has 1 = 3 rows total
            assertEquals(3, result.rows().size(), "Should have 3 rows (Alice x2, Bob x1)");

            // Verify Alice's items with correct JSON-extracted values
            var aliceRows = result.rows().stream()
                    .filter(r -> "Alice".equals(r.get(0)))
                    .toList();
            assertEquals(2, aliceRows.size(), "Alice should appear twice (has 2 items)");

            // Verify productName was correctly extracted from JSON
            var productNames = aliceRows.stream().map(r -> r.get(1)).toList();
            assertTrue(productNames.contains("Widget"), "Should contain Widget");
            assertTrue(productNames.contains("Gadget"), "Should contain Gadget");
        }

        @Test
        @DisplayName("Filter on scalar association property, project JSON property")
        void testFilterOnAssociationScalarProjectJson() {
            // Note: Filter on JSON-extracted properties in filters requires additional work
            // This test demonstrates filtering on scalar association property while
            // projecting JSON
            String pureModel = """
###Pure
                    import model::*;
                    import store::*;

                    Class model::Order {
                        id: Integer[1];
                        customerName: String[1];
                    }
                    Class model::OrderItem {
                        id: Integer[1];
                        orderId: Integer[1];
                        productName: String[1];
                    }
                    Association model::Order_OrderItem {
                        order: Order[1];
                        items: OrderItem[*];
                    }
###Relational
                    Database store::OrderDB (
                        Table T_ORDERS (
                            ID INTEGER PRIMARY KEY,
                            DATA JSON
                        )
                        Table T_ORDER_ITEMS (
                            ID INTEGER NOT NULL,
                            ORDER_ID INTEGER NOT NULL,
                            DATA JSON
                        )
                        Join Order_OrderItem(T_ORDERS.ID = T_ORDER_ITEMS.ORDER_ID)
                    )
###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        Order: Relational {
                            ~mainTable [OrderDB] T_ORDERS
                            id: [OrderDB] T_ORDERS.ID,
                            customerName: extractFromSemiStructured([OrderDB] T_ORDERS.DATA, 'customerName', 'VARCHAR')
                        }
                        OrderItem: Relational {
                            ~mainTable [OrderDB] T_ORDER_ITEMS
                            id: [OrderDB] T_ORDER_ITEMS.ID,
                            orderId: [OrderDB] T_ORDER_ITEMS.ORDER_ID,
                            productName: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'productName', 'VARCHAR')
                        }
                    
                        model::Order_OrderItem: Relational { AssociationMapping ( order: [store::OrderDB]@Order_OrderItem, items: [store::OrderDB]@Order_OrderItem ) }
)
                    """ + CONNECTION + RUNTIME;

            // Filter on scalar orderId through association, project JSON-extracted
            // properties
            String query = "model::Order.all()->filter(o | $o.items.orderId == 1)->project([o | $o.customerName, o | $o.items.productName], ['customer', 'product'])";

            var plan = com.legend.Compiler.query(com.legend.Compiler.compileModel(pureModel), query).plan("test::TestRuntime");
            String sql = plan.sql();
            System.out.println("Filter Scalar + Project JSON Association SQL: " + sql);

            // Implicit to-many crossing in the filter lowers to a bare LEFT JOIN shared
            // with the projection, predicate in WHERE — engine row semantics (corpus
            // testInNegated golden): one row per matching child; explicit exists()
            // keeps the semi-join.
            assertFalse(sql.contains("EXISTS"), "Implicit crossing should not use EXISTS");
            assertTrue(sql.contains("LEFT OUTER JOIN"), "Should use LEFT OUTER JOIN shared by filter and projection");

            var result = Lean.run(pureModel, query, "test::TestRuntime", connection);

            // Order 1 (Alice) has items with orderId=1, she has 2 items
            assertEquals(2, result.rows().size(), "Should find Alice's 2 items");
            assertTrue(result.rows().stream().allMatch(r -> "Alice".equals(r.get(0))), "All should be Alice");
        }

        @Test
        @DisplayName("Mixed: Filter scalar id, project JSON through association")
        void testMixedScalarFilterAssociationJsonProjection() {
            // Note: Filter on JSON-extracted properties requires additional work
            // This test demonstrates filtering on scalar, projecting JSON via association
            String pureModel = """
###Pure
                    import model::*;
                    import store::*;

                    Class model::Order {
                        id: Integer[1];
                        customerName: String[1];
                    }
                    Class model::OrderItem {
                        id: Integer[1];
                        orderId: Integer[1];
                        productName: String[1];
                        quantity: Integer[1];
                    }
                    Association model::Order_OrderItem {
                        order: Order[1];
                        items: OrderItem[*];
                    }
###Relational
                    Database store::OrderDB (
                        Table T_ORDERS (
                            ID INTEGER PRIMARY KEY,
                            DATA JSON
                        )
                        Table T_ORDER_ITEMS (
                            ID INTEGER PRIMARY KEY,
                            ORDER_ID INTEGER NOT NULL,
                            DATA JSON
                        )
                        Join Order_OrderItem(T_ORDERS.ID = T_ORDER_ITEMS.ORDER_ID)
                    )
###Mapping
                    import model::*;
                    import store::*;
                    Mapping model::OrderMapping (
                        Order: Relational {
                            ~mainTable [OrderDB] T_ORDERS
                            id: [OrderDB] T_ORDERS.ID,
                            customerName: extractFromSemiStructured([OrderDB] T_ORDERS.DATA, 'customerName', 'VARCHAR')
                        }
                        OrderItem: Relational {
                            ~mainTable [OrderDB] T_ORDER_ITEMS
                            id: [OrderDB] T_ORDER_ITEMS.ID,
                            orderId: [OrderDB] T_ORDER_ITEMS.ORDER_ID,
                            productName: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'productName', 'VARCHAR'),
                            quantity: extractFromSemiStructured([OrderDB] T_ORDER_ITEMS.DATA, 'quantity', 'INTEGER')
                        }
                    
                        model::Order_OrderItem: Relational { AssociationMapping ( order: [store::OrderDB]@Order_OrderItem, items: [store::OrderDB]@Order_OrderItem ) }
)
                    """ + CONNECTION + RUNTIME;

            // Filter by scalar id, project JSON via association
            String query = "model::Order.all()->filter(o | $o.id == 1)->project([o | $o.customerName, o | $o.items.productName, o | $o.items.quantity], ['customer', 'product', 'qty'])";

            var plan = com.legend.Compiler.query(com.legend.Compiler.compileModel(pureModel), query).plan("test::TestRuntime");
            String sql = plan.sql();
            System.out.println("Mixed Scalar Filter + JSON Association SQL: " + sql);

            // Should have LEFT OUTER JOIN for projection
            assertTrue(sql.contains("LEFT OUTER JOIN"), "Should use LEFT OUTER JOIN for association projection");
            // Should have CAST for JSON extractions
            assertTrue(sql.contains("CAST"), "Should have CAST for JSON extraction");

            var result = Lean.run(pureModel, query, "test::TestRuntime", connection);

            // Order 1 is Alice's, she has 2 items
            assertEquals(2, result.rows().size(), "Should have 2 rows (Alice's 2 items)");
            assertTrue(result.rows().stream().allMatch(r -> "Alice".equals(r.get(0))), "All results should be Alice");
        }
    }
}
