package com.legend.warehouse.server;

import com.legend.json.Json;
import com.legend.warehouse.server.duck.Collect;
import com.legend.warehouse.server.duck.Conn;
import com.legend.duckdb.DuckException;
import com.legend.warehouse.server.duck.Result;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a READER may run (owners are not checked): one SELECT, and everything it names from a FROM
 * clause (a table, a view, a table function) or calls (a macro someone deployed) granted to the
 * reader or one of its roles. Allows or denies; never rewrites (docs/SERVER_PROGRAM_2026_09_26.md §3).
 *
 * <p>The database is locked down first ({@code Database#lockDown}: no files, URLs, ATTACH, COPY,
 * extensions), so this check stays small. It reads DuckDB's own parse ({@code json_serialize_sql},
 * which refuses anything but SELECT) and walks it:
 *
 * <ul>
 *   <li>a table or view: granted; an unqualified name inside a CTE's scope is that CTE, scoped as
 *       DuckDB binds it: a CTE's own body does not see its name, but for a recursive CTE's recursive
 *       term (its anchor does not: there the name is whatever it names outside);</li>
 *   <li>a table function: granted, or a harmless generator ({@code range}, {@code generate_series},
 *       {@code unnest}); {@code query} and {@code query_table} never (they reach a table named only
 *       in a string, which no parse shows);</li>
 *   <li>a function call: one of DuckDB's own, but for those {@link #DENIED_FUNCTIONS} names;
 *       anything else (a deployed macro) must be granted. DuckDB's own functions are reviewed whenever
 *       DuckDB changes: ReaderFunctionsTest holds the list a review admitted, and fails on any other;</li>
 *   <li>what a deployed function is given: values ({@link #VALUES}), never a column, but where the function only
 *       computes;</li>
 *   <li>only structural pieces this check knows: anything else ({@code SHOW}, a new kind in a later
 *       DuckDB) is denied, never passed.</li>
 * </ul>
 */
final class Authorizer {

    /** A statement a reader may not run: why. */
    static final class Denied extends Exception {
        final boolean parse;

        Denied(String message, boolean parse) {
            super(message);
            this.parse = parse;
        }
    }

    /** The table functions a reader calls with no grant: they read nothing but their arguments. */
    static final Set<String> GENERATORS = Set.of("range", "generate_series", "unnest");
    private static final Set<String> NEVER = Set.of("query", "query_table");
    /**
     * DuckDB's own functions a reader may not call, though they need no grant: those with an effect beyond the
     * reader's own statement (a sequence's value, the random seed, a pause, the log) and those that read what the
     * reader was not granted, named in their arguments (a setting, a table's index). DuckDB 2.0.1 added
     * {@code setval} and {@code index_key} (2026-12-20, #405); ReaderFunctionsTest holds the review.
     *
     * <p>Among them, DuckDB's own macros that read a relation: the check sees a macro's name, never its body, so what
     * its body reads is never checked against the reader's grants. Four read a catalog table function a reader would
     * need a grant to name, by a number or a name in their arguments: {@code pg_get_viewdef} a view's text
     * ({@code duckdb_views}), {@code pg_get_constraintdef} a constraint's ({@code duckdb_constraints}),
     * {@code format_type} a type's name ({@code duckdb_types}) and {@code get_block_size} a database's block size,
     * so whether it is attached ({@code pragma_database_size}). DuckDB 1.5.5 had all four, admitted until #405's
     * audit 4 (2026-12-20); ReaderFunctionsTest fails on any macro of DuckDB's that reads a relation and is not here.
     *
     * <p>And three that tell what DuckDB knows beyond the reader's rows: {@code stats} and {@code bitstring_agg} a
     * column's smallest and largest value over the whole table behind a view, and {@code json_serialize_plan} the plan
     * of a query given as text, which names the columns of any table and shows whether a condition on them can hold.
     */
    static final Set<String> DENIED_FUNCTIONS = Set.of(
            "sleep_ms", "pg_sleep", "nextval", "currval", "setval", "setseed", "current_setting", "write_log",
            "index_key", "pg_get_viewdef", "pg_get_constraintdef", "format_type", "get_block_size", "stats",
            "bitstring_agg", "json_serialize_plan");
    /**
     * The kinds of expression ({@code "class"}) a value given to a deployed function may be made of: constants, the
     * statement's parameters, and what is computed from them. DuckDB writes what a function is given into the function's
     * own text, so a column named there is one of the function's own tables', of the rows it hides too.
     */
    private static final Set<String> VALUES = Set.of(
            "CONSTANT", "PARAMETER", "CAST", "FUNCTION", "OPERATOR", "COMPARISON", "CONJUNCTION", "BETWEEN", "CASE");
    /**
     * The kinds (a {@code "type"} outside an expression) a reader's SELECT may contain: query nodes,
     * table references, modifiers, sort directions and type details. Anything else is denied.
     */
    private static final Set<String> STRUCTURE = Set.of(
            "SELECT_NODE", "SET_OPERATION_NODE", "RECURSIVE_CTE_NODE", "CTE_NODE",
            "BASE_TABLE", "JOIN", "SUBQUERY", "TABLE_FUNCTION", "EMPTY", "EXPRESSION_LIST", "PIVOT",
            // a LIMIT n% is LEGACY_LIMIT_PERCENT_MODIFIER: DuckDB 2.0.1's name for 1.5's LIMIT_PERCENT_MODIFIER, which it
            // writes because the database keeps DuckDB 1's storage format (DuckDatabase.FIXED_SETTINGS; measured
            // 2026-12-20: without that setting it writes a LIMIT_MODIFIER whose limit_type is PERCENTAGE)
            "ORDER_MODIFIER", "LIMIT_MODIFIER", "LEGACY_LIMIT_PERCENT_MODIFIER", "DISTINCT_MODIFIER",
            // an ORDER BY's direction (in a window, an aggregate, a query)
            "ORDER_DEFAULT", "ASCENDING", "DESCENDING",
            // a type's details (a CAST's DECIMAL(p, s), LIST, STRUCT, ENUM, ...): DuckDB's ExtraTypeInfoType
            "GENERIC_TYPE_INFO", "DECIMAL_TYPE_INFO", "STRING_TYPE_INFO", "LIST_TYPE_INFO", "STRUCT_TYPE_INFO",
            "ENUM_TYPE_INFO", "UNBOUND_TYPE_INFO", "USER_TYPE_INFO", "AGGREGATE_STATE_TYPE_INFO", "ARRAY_TYPE_INFO",
            "ANY_TYPE_INFO", "INTEGER_LITERAL_TYPE_INFO", "TEMPLATE_TYPE_INFO", "GEO_TYPE_INFO");

    private final Grants grants;
    /** DuckDB's own functions (duckdb_functions() where internal): what needs no grant. */
    private final Set<String> builtins;

    Authorizer(Grants grants, Set<String> builtins) {
        this.grants = grants;
        this.builtins = Set.copyOf(builtins);
    }

    /** DuckDB's own function names, read from the database (the same set for every catalog). */
    static Set<String> builtins(Conn conn) throws Exception {
        Set<String> out = new HashSet<>();
        try (Result r = conn.execute("SELECT DISTINCT function_name FROM duckdb_functions() WHERE internal")) {
            for (List<Json.Node> row : Collect.json(r, Long.MAX_VALUE)) out.add(Grants.norm(((Json.Str) row.get(0)).value()));
        }
        return out;
    }

    /** Throws {@link Denied} unless {@code user} may run {@code sql} against {@code catalog}. */
    void check(Conn conn, String sql, String catalog, String user) throws Denied, Exception {
        Json.Obj parsed = parse(conn, sql);
        if (parsed.getBoolOr("error", false)) {
            String m = parsed.getStringOr("error_message", "");
            // DuckDB's kinds: "parser" for SQL it cannot read; "not implemented" for anything but SELECT
            if ("parser".equals(parsed.getStringOr("error_type", ""))) throw new Denied("Parser Error: " + m, true);
            throw new Denied("readers may run a SELECT, and only a SELECT (" + m + ")", false);
        }
        List<Json.Node> statements = parsed.getArr("statements").items();
        if (statements.size() != 1) throw new Denied("readers may run one statement at a time", false);
        new Walk(conn, catalog, grants.principals(user)).node(statements.get(0), Set.of());
    }

    private static Json.Obj parse(Conn conn, String sql) throws Exception {
        try (Result r = conn.execute("SELECT json_serialize_sql(?::VARCHAR)", sql)) {
            return Json.parseObject(((Json.Str) Collect.json(r, 1).get(0).get(0)).value());
        }
    }

    private final class Walk {
        private final Conn conn;
        private final String catalog;
        private final Set<String> principals;

        Walk(Conn conn, String catalog, Set<String> principals) {
            this.conn = conn;
            this.catalog = catalog;
            this.principals = principals;
        }

        void node(Json.Node n, Set<String> ctes) throws Exception {
            if (n instanceof Json.Arr a) {
                for (Json.Node x : a.items()) node(x, ctes);
                return;
            }
            if (!(n instanceof Json.Obj o)) return;
            Map<String, Json.Node> f = o.fields();
            Set<String> scope = ctes;
            Json.Node cteMap = f.get("cte_map");
            if (cteMap instanceof Json.Obj cm && cm.fields().get("map") instanceof Json.Arr entries) {
                // each CTE sees the ones before it, never itself (a recursive one's term sees itself:
                // below); the body sees all
                Set<String> growing = new HashSet<>(ctes);
                for (Json.Node e : entries.items()) {
                    Json.Obj entry = (Json.Obj) e;
                    String name = Grants.norm(((Json.Str) entry.get("key")).value());
                    Set<String> inner = new HashSet<>(growing);
                    inner.remove(name);
                    node(entry.get("value"), inner);
                    growing.add(name);
                }
                scope = growing;
            }
            if (f.get("type") instanceof Json.Str rt && rt.value().equals("RECURSIVE_CTE_NODE")) {
                // Only the recursive term (right) sees the CTE's own name: in the anchor (left, however
                // deep its own unions go) DuckDB binds that name to whatever it names outside.
                if (!(f.get("cte_name") instanceof Json.Str cte)) throw new Denied("an unreadable recursive CTE", false);
                String self = Grants.norm(cte.value());
                Set<String> outside = new HashSet<>(scope);
                outside.remove(self);
                Set<String> inside = new HashSet<>(scope);
                inside.add(self);
                for (Map.Entry<String, Json.Node> e : f.entrySet()) {
                    if (!e.getKey().equals("cte_map")) node(e.getValue(), e.getKey().equals("right") ? inside : outside);
                }
                return;
            }
            boolean expression = f.containsKey("class");
            Json.Node type = f.get("type");
            if (!expression && type instanceof Json.Str t) {
                String kind = t.value();
                if (!STRUCTURE.contains(kind)) throw new Denied("readers' statements may not use " + kind, false);
                if (kind.equals("BASE_TABLE")) table(o, scope);
                if (kind.equals("TABLE_FUNCTION")) tableFunction(o);
            }
            if (expression && f.get("function_name") instanceof Json.Str fn && !o.getBoolOr("is_operator", false)) {
                function(o, fn.value());
            }
            for (Map.Entry<String, Json.Node> e : f.entrySet()) {
                if (!e.getKey().equals("cte_map")) node(e.getValue(), scope);
            }
        }

        private void table(Json.Obj ref, Set<String> ctes) throws Denied {
            String c = text(ref, "catalog_name"), s = text(ref, "schema_name"), name = text(ref, "table_name");
            if (c.isEmpty() && s.isEmpty() && ctes.contains(Grants.norm(name))) return;   // a CTE in scope
            object(c, s, name, "table or view");
        }

        private void tableFunction(Json.Obj ref) throws Denied {
            if (!(ref.get("function") instanceof Json.Obj fn)) throw new Denied("an unreadable table function", false);
            String c = text(fn, "catalog"), s = text(fn, "schema"), name = Grants.norm(text(fn, "function_name"));
            if (NEVER.contains(name)) throw new Denied(name + "() reads a table named in a string: readers may not call it", false);
            if (c.isEmpty() && s.isEmpty() && GENERATORS.contains(name)) return;
            object(c, s, name, "table function");
            if (!values(fn)) throw givenMore(name);
        }

        private void function(Json.Obj call, String fn) throws Exception {
            String name = Grants.norm(fn);
            if (DENIED_FUNCTIONS.contains(name)) throw new Denied("readers may not call " + name + "()", false);
            if (duckDbs(call, name)) return;
            String c = text(call, "catalog"), s = text(call, "schema");
            object(c, s, name, "function");
            if (!values(call) && !computes(s.isEmpty() ? "main" : Grants.norm(s), name)) throw givenMore(name);
        }

        /** Whether {@code name} is one of DuckDB's own functions, or the one that says who is asking. */
        private boolean duckDbs(Json.Obj call, String name) {
            String c = text(call, "catalog");
            return (c.isEmpty() || c.equals("system")) && (builtins.contains(name) || name.equals("authenticated_user"));
        }

        /** Whether a call, and all it is given, is made of {@link #VALUES}. */
        private static boolean values(Json.Node n) {
            if (n instanceof Json.Arr a) return a.items().stream().allMatch(Walk::values);
            if (!(n instanceof Json.Obj o)) return true;
            if (o.fields().get("class") instanceof Json.Str kind && !VALUES.contains(kind.value())) return false;
            return o.fields().values().stream().allMatch(Walk::values);
        }

        private static Denied givenMore(String name) {
            return new Denied(name + "() takes values, not a column or a query: DuckDB would look for them in the"
                    + " function's own tables. A word such as current_date is a column's name too: write current_date()",
                    false);
        }

        /** Whether a deployed function only computes: its text, as DuckDB keeps it, holds no query and calls none but
         *  DuckDB's own functions, so a column it is given is the reader's own. */
        private boolean computes(String schema, String name) throws Exception {
            try (Result r = conn.execute("SELECT macro_definition FROM duckdb_functions() WHERE NOT internal"
                    + " AND function_type = 'macro' AND lower(schema_name) = ? AND lower(function_name) = ?", schema, name)) {
                List<List<Json.Node>> texts = Collect.json(r, Long.MAX_VALUE);
                for (List<Json.Node> text : texts) {
                    if (!(text.get(0) instanceof Json.Str t) || !onlyComputes(parse(conn, "SELECT " + t.value()))) return false;
                }
                return !texts.isEmpty();
            }
        }

        private boolean onlyComputes(Json.Node n) {
            if (n instanceof Json.Arr a) return a.items().stream().allMatch(this::onlyComputes);
            if (!(n instanceof Json.Obj o)) return true;
            Map<String, Json.Node> f = o.fields();
            if (o.getBoolOr("error", false) || f.get("class") instanceof Json.Str kind && kind.value().equals("SUBQUERY")) {
                return false;
            }
            if (f.get("function_name") instanceof Json.Str fn && !o.getBoolOr("is_operator", false)
                    && !duckDbs(o, Grants.norm(fn.value()))) {
                return false;
            }
            return f.values().stream().allMatch(this::onlyComputes);
        }

        /** A named object: granted to one of the reader's principals, or denied. */
        private void object(String c, String s, String name, String what) throws Denied {
            String cat = c.isEmpty() ? catalog : c;
            String schema = s.isEmpty() ? "main" : s;
            if (!grants.canSelect(principals, cat, schema, name)) {
                throw new Denied("no SELECT granted on " + what + " " + cat + "." + schema + "." + name, false);
            }
        }

        private static String text(Json.Obj o, String key) {
            return o.get(key) instanceof Json.Str s ? s.value() : "";
        }
    }
}
