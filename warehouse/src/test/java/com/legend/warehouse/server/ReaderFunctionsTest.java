package com.legend.warehouse.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.legend.duckdb.DuckLibrary;
import com.legend.json.Json;
import com.legend.testing.Runfile;
import com.legend.warehouse.server.duck.Collect;
import com.legend.warehouse.server.duck.Conn;
import com.legend.warehouse.server.duck.Database;
import com.legend.warehouse.server.duck.Result;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * DuckDB's own functions, which a reader calls with no grant (Authorizer): each reviewed whenever DuckDB changes.
 * {@code duckdb-functions.txt} beside this class is the list a review admitted, as the warehouse's database reads it
 * ({@link Authorizer#builtins}); a DuckDB that adds or drops a function fails here, naming each, until someone has
 * reviewed it and rewritten the list. DuckDB 2.0.1 added 230 to 1.5.5's: the comparison operators as functions, ICU's
 * collations, JSON, VARIANT and geometry functions, exact decimal arithmetic and table functions (which a reader calls
 * only when granted), and two a reader may not call, {@code setval} and {@code index_key} (2026-12-20, #405).
 *
 * <p>The review: a function a reader may call changes nothing outside the reader's own statement and reads nothing
 * but what that statement was granted. One that sets state (a sequence, the random seed, the log), waits, or reads a
 * setting, a table or an index by a name in its arguments is in {@link Authorizer#DENIED_FUNCTIONS}; so is a macro of
 * DuckDB's whose body calls one of those or reads a relation, which the reader's check never sees (it sees the
 * macro's name). The last two are read here from DuckDB's own parse of each macro, so a new one fails here; and every
 * function a reader may call is called here, over rows and a table the reader may not read, so one that tells of them
 * fails here too.
 */
class ReaderFunctionsTest {

    /** DuckDB marks these as having side effects; the review found each harmless to a reader, and why. */
    private static final Map<String, String> HARMLESS = Map.ofEntries(
            Map.entry("random", "a random number (the seed is setseed's, denied)"),
            Map.entry("gen_random_uuid", "a new UUID"),
            Map.entry("uuid", "a new UUID"),
            Map.entry("uuidv4", "a new UUID"),
            Map.entry("uuidv7", "a new UUID"),
            Map.entry("current_query", "the reader's own statement"),
            Map.entry("current_query_id", "the reader's own query's number"),
            Map.entry("current_transaction_id", "the reader's own transaction's number"),
            Map.entry("current_connection_id", "the reader's own connection's number"),
            Map.entry("error", "raises the reader's own message"),
            Map.entry("vector_type", "how DuckDB holds a value of the reader's own statement"),
            // the warehouse's own, registered on its database (AuthenticatedUser): never folded, so DuckDB calls it
            // a side effect
            Map.entry("authenticated_user", "the reader's own name"));

    /**
     * What one of DuckDB's own macros does, over all its overloads: whether it is a scalar macro (a table macro is a
     * table function, which a reader calls only when granted), the functions it calls and the relations it reads (a
     * table or view, a CTE's name among them, and a table function but a generator), each by name.
     */
    private record Body(boolean scalar, Set<String> calls, Set<String> reads) {
    }

    private static Database db;
    private static Conn conn;

    @BeforeAll
    static void open() throws Exception {
        DuckLibrary.load(Runfile.property("warehouse.duckdb.library"));
        // as the server reads them: its system database, locked down (WarehouseServer)
        db = Database.open(null);
        db.lockDown();
        conn = db.connect(Statements.SERVER);
    }

    @AfterAll
    static void close() throws Exception {
        conn.close();
        db.close();
    }

    @Test
    void duckDbsOwnFunctionsAreTheOnesReviewed() throws Exception {
        Set<String> live = new TreeSet<>(Authorizer.builtins(conn));
        Set<String> reviewed = reviewed();
        if (live.equals(reviewed)) return;
        Map<String, String> what = described();
        StringBuilder m = new StringBuilder("DuckDB's own functions are not the ones reviewed for readers"
                + " (duckdb-functions.txt). Review each new one: a function that sets state, waits, or reads a setting,"
                + " a table or an index named in its arguments goes in Authorizer.DENIED_FUNCTIONS; then write the list"
                + " anew (the whole list is in this test's undeclared outputs, duckdb-functions.txt).");
        for (String n : live) if (!reviewed.contains(n)) m.append("\n  new: ").append(n).append(' ').append(what.get(n));
        for (String n : reviewed) if (!live.contains(n)) m.append("\n  gone: ").append(n);
        String outputs = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR");
        if (outputs != null) Files.write(Path.of(outputs, "duckdb-functions.txt"), live, StandardCharsets.UTF_8);
        fail(m.toString());
    }

    @Test
    void everyFunctionWithASideEffectIsDeniedOrReviewedHarmless() throws Exception {
        Set<String> unreviewed = new TreeSet<>();
        Set<String> withEffects = new TreeSet<>();
        for (List<Json.Node> row : rows("SELECT function_name FROM duckdb_functions() WHERE internal"
                + " GROUP BY function_name HAVING bool_or(has_side_effects)")) {
            String name = Grants.norm(((Json.Str) row.get(0)).value());
            withEffects.add(name);
            if (!Authorizer.DENIED_FUNCTIONS.contains(name) && !HARMLESS.containsKey(name)) unreviewed.add(name);
        }
        assertEquals(Set.of(), unreviewed, "DuckDB says these have side effects: deny each, or say why it is harmless");
        // a name in neither list that DuckDB does not have is a typo, which would deny or admit nothing
        Set<String> live = Authorizer.builtins(conn);
        for (String n : Authorizer.DENIED_FUNCTIONS) assertTrue(live.contains(n), n + " is not one of DuckDB's functions");
        for (String n : HARMLESS.keySet()) assertTrue(withEffects.contains(n), n + " has no side effect DuckDB knows of");
    }

    @Test
    void everyMacroOverADeniedFunctionIsDenied() throws Exception {
        Map<String, Body> macros = macros();
        Map<String, Set<String>> calls = new TreeMap<>();
        for (Map.Entry<String, Body> m : macros.entrySet()) {
            Set<String> denied = new TreeSet<>(m.getValue().calls());
            denied.retainAll(Authorizer.DENIED_FUNCTIONS);
            if (!denied.isEmpty() && !Authorizer.DENIED_FUNCTIONS.contains(m.getKey())) calls.put(m.getKey(), denied);
        }
        // pg_sleep is sleep_ms's macro: the reader's check sees the macro's name, never what it expands to
        assertTrue(macros.get("pg_sleep").calls().contains("sleep_ms"), "pg_sleep's body, read: "
                + macros.get("pg_sleep"));
        assertEquals(Map.of(), calls, "macros calling a denied function, which a reader could call in its place");
    }

    @Test
    void everyScalarMacroThatReadsARelationIsDenied() throws Exception {
        // a scalar macro's body runs with the reader's statement, unchecked: a relation it reads is one the reader was
        // never granted (DuckDB's pg_get_viewdef read any view's text: #405's audit 4, 2026-12-20)
        Map<String, Body> macros = macros();
        Map<String, Set<String>> reading = new TreeMap<>();
        for (Map.Entry<String, Body> m : macros.entrySet()) {
            Body b = m.getValue();
            if (b.scalar() && !b.reads().isEmpty() && !Authorizer.DENIED_FUNCTIONS.contains(m.getKey())) {
                reading.put(m.getKey(), b.reads());
            }
        }
        assertEquals(Set.of("duckdb_views"), macros.get("pg_get_viewdef").reads(), "pg_get_viewdef's body, read");
        assertEquals(Map.of(), reading, "DuckDB's own scalar macros reading a relation the reader's grants never see"
                + " (the check sees a macro's name): deny each in Authorizer.DENIED_FUNCTIONS");
    }

    /**
     * Every function the check lets a reader call, called with each number of arguments it takes: with a column of a view
     * that holds the reader's rows alone, and with the name of a table and the text of a query the reader may not read.
     * None answers, or raises, anything of the hidden rows or of the hidden table's columns. A function is known here by
     * what it does, not by its name.
     */
    @Test
    void noFunctionTellsAReaderOfARowOrATableTheyMayNotRead() throws Exception {
        try (Database system = Database.open(null); Database own = Database.open(null);
                Conn owner = own.connect(Statements.SERVER); Conn carol = own.connect("carol")) {
            for (String sql : List.of(
                    "CREATE SCHEMA desk",
                    "CREATE TABLE hidden AS SELECT CASE i % 2 WHEN 0 THEN 'carol' ELSE 'XSECRETX' END AS TRADER,"
                            + " CASE i % 2 WHEN 0 THEN i ELSE 8675309000000 + i END AS QTY, i AS HIDDENCOL"
                            + " FROM range(100) r(i)",
                    "CREATE VIEW desk.mine AS SELECT TRADER, QTY FROM hidden"
                            + " WHERE TRADER = system.main.authenticated_user()")) {
                owner.execute(sql).close();
            }
            Grants grants = new Grants(system);
            grants.grantSelect(new Grants.Grant("memory", "desk", "", "carol"));
            Authorizer authorizer = new Authorizer(grants, Authorizer.builtins(owner));
            Map<String, String> told = new TreeMap<>();
            int answered = 0;
            // one with optional parameters, or any number of them, takes others than DuckDB lists
            for (List<Json.Node> f : rows("SELECT DISTINCT function_name, unnest(list_append(CASE WHEN len(parameters) > 3"
                    + " OR varargs IS NOT NULL THEN [1, 2, 3] ELSE [] END, len(parameters))) FROM duckdb_functions()"
                    + " WHERE internal AND function_type IN ('scalar', 'macro', 'aggregate')")) {
                String name = text(f.get(0));
                if (!name.matches("[a-z_0-9]+") || !readerMay(authorizer, carol, name)) continue;
                for (String arguments : arguments(Integer.parseInt(text(f.get(1))))) {
                    String sql = "SELECT CAST(" + name + "(" + arguments + ") AS VARCHAR) FROM desk.mine AS x LIMIT 2";
                    String answer;
                    try (Result r = carol.execute(sql)) {
                        answer = Collect.json(r, 2).toString();
                        answered++;
                    } catch (Exception e) {
                        answer = String.valueOf(e.getMessage());
                    }
                    if (answer.contains("XSECRETX") || answer.contains("86753090000")
                            || answer.contains("HIDDENCOL") && !sql.contains("HIDDENCOL")) {
                        told.putIfAbsent(name, sql + " -> " + answer);
                    }
                }
            }
            assertTrue(answered > 2000, "calls that answered: " + answered);
            assertEquals(Map.of(), told, "functions that tell a reader of rows or tables they may not read: deny each in"
                    + " Authorizer.DENIED_FUNCTIONS");
        }
    }

    /** Whether the check lets a reader call {@code name}. */
    private static boolean readerMay(Authorizer authorizer, Conn reader, String name) throws Exception {
        try {
            authorizer.check(reader, "SELECT " + name + "(1)", "memory", "carol");
            return true;
        } catch (Authorizer.Denied e) {
            return false;
        }
    }

    /** {@code n} arguments, each way: the reader's own columns, a hidden table's name, the text of a query of it. */
    private static List<String> arguments(int n) {
        if (n == 0) return List.of("");
        List<String> out = new ArrayList<>();
        for (String first : List.of("x.TRADER", "x.QTY", "[x.TRADER]", "'hidden'", "'SELECT * FROM hidden'")) {
            if (n == 1) out.add(first);
            else for (String rest : List.of("x.TRADER", "1", "true", "'HIDDENCOL'")) {
                out.add(first + (", " + rest).repeat(n - 1));
            }
        }
        return out;
    }

    private static String text(Json.Node n) {
        return n instanceof Json.Str s ? s.value() : String.valueOf(n);
    }

    /**
     * Each of DuckDB's own macros, by DuckDB's own parse of its definition ({@code json_serialize_sql}, as the
     * reader's check reads a statement), with what the macros it calls do: a scalar macro's definition is an
     * expression, parsed as a SELECT of it; a table macro's is a query. A definition DuckDB cannot parse fails here.
     */
    private static Map<String, Body> macros() throws Exception {
        Map<String, Body> direct = new TreeMap<>();
        for (List<Json.Node> row : rows("SELECT function_name, function_type, macro_definition FROM duckdb_functions()"
                + " WHERE internal AND function_type IN ('macro', 'table_macro') AND macro_definition IS NOT NULL")) {
            String name = Grants.norm(((Json.Str) row.get(0)).value());
            boolean scalar = ((Json.Str) row.get(1)).value().equals("macro");
            String definition = ((Json.Str) row.get(2)).value();
            Json.Obj parsed;
            try (Result r = conn.execute("SELECT json_serialize_sql(?::VARCHAR)",
                    scalar ? "SELECT " + definition : definition)) {
                parsed = Json.parseObject(((Json.Str) Collect.json(r, 1).get(0).get(0)).value());
            }
            if (parsed.getBoolOr("error", false)) {
                fail(name + "'s definition does not parse: " + parsed.getStringOr("error_message", "") + "\n  "
                        + definition);
            }
            Body body = direct.computeIfAbsent(name, n -> new Body(scalar, new TreeSet<>(), new TreeSet<>()));
            assertEquals(scalar, body.scalar(), name + " is both a scalar and a table macro");
            walk(parsed.getArr("statements"), body);
        }
        Map<String, Body> out = new TreeMap<>();
        for (Map.Entry<String, Body> m : direct.entrySet()) {
            Body all = new Body(m.getValue().scalar(), new TreeSet<>(), new TreeSet<>());
            through(m.getKey(), direct, new HashSet<>(), all);
            out.put(m.getKey(), all);
        }
        return out;
    }

    /** What {@code name} calls and reads, with what each macro it calls does, into {@code into}. */
    private static void through(String name, Map<String, Body> direct, Set<String> seen, Body into) {
        if (!seen.add(name)) return;
        Body own = direct.get(name);
        into.calls().addAll(own.calls());
        into.reads().addAll(own.reads());
        for (String called : own.calls()) {
            if (direct.containsKey(called)) through(called, direct, seen, into);
        }
    }

    /** What a parsed statement calls and reads, into {@code into}: a call by its function's name (a table function's
     *  too); a table or view, and a table function but a generator ({@link Authorizer#GENERATORS}), by theirs. */
    private static void walk(Json.Node n, Body into) {
        if (n instanceof Json.Arr a) {
            for (Json.Node x : a.items()) walk(x, into);
            return;
        }
        if (!(n instanceof Json.Obj o)) return;
        Map<String, Json.Node> f = o.fields();
        boolean expression = f.containsKey("class");
        if (expression && f.get("function_name") instanceof Json.Str fn) into.calls().add(Grants.norm(fn.value()));
        if (!expression && f.get("type") instanceof Json.Str kind) {
            if (kind.value().equals("BASE_TABLE") && f.get("table_name") instanceof Json.Str table) {
                into.reads().add(Grants.norm(table.value()));
            }
            if (kind.value().equals("TABLE_FUNCTION") && f.get("function") instanceof Json.Obj call
                    && call.get("function_name") instanceof Json.Str fn
                    && !Authorizer.GENERATORS.contains(Grants.norm(fn.value()))) {
                into.reads().add(Grants.norm(fn.value()));
            }
        }
        for (Json.Node v : f.values()) walk(v, into);
    }

    /** The list the last review admitted: one name a line, as {@link Authorizer#builtins} writes them. */
    private static Set<String> reviewed() throws IOException {
        try (InputStream in = ReaderFunctionsTest.class.getResourceAsStream("duckdb-functions.txt")) {
            if (in == null) throw new IOException("duckdb-functions.txt is not beside ReaderFunctionsTest");
            Set<String> out = new TreeSet<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n", -1)) {
                String name = line.strip();   // a checkout that writes CRLF
                if (!name.isEmpty()) out.add(name);
            }
            return out;
        }
    }

    /** Each function's kinds and whether DuckDB says it has side effects, for the failure's message. */
    private static Map<String, String> described() throws Exception {
        Map<String, String> out = new TreeMap<>();
        for (List<Json.Node> row : rows("SELECT function_name, string_agg(DISTINCT function_type, ',' ORDER BY"
                + " function_type), CAST(bool_or(has_side_effects) AS VARCHAR) FROM duckdb_functions() WHERE internal"
                + " GROUP BY function_name")) {
            String effects = row.get(2) instanceof Json.Str s ? s.value() : "unknown";
            out.put(Grants.norm(((Json.Str) row.get(0)).value()),
                    "(" + ((Json.Str) row.get(1)).value() + "; side effects: " + effects + ")");
        }
        return out;
    }

    private static List<List<Json.Node>> rows(String sql) throws Exception {
        try (Result r = conn.execute(sql)) {
            return new ArrayList<>(Collect.json(r, Long.MAX_VALUE));
        }
    }
}
