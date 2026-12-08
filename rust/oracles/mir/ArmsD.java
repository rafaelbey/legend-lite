// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlWith;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.SqlDialect;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stage D, part D2, helper dialect (mergeD/helpers/dialect/BRIEF.md): the arms main added or changed at 2a35b99442
 * that no dumped call may reach -- inputs main's Java constructors make, written as MirJson (main's plus the port's
 * DDL/DML codec and COMMON's two ifNotExists hunks: the inputs helper's MAIND JARS SNAPSHOT), READ BACK (the text
 * written again must equal it), and answered by a FRESH dialect of main's at 2a35b99442: config null the product's
 * class (made without arguments); {@code {"settings":[[name, value], ...]}} main's {@code new H2(List<Setting>)} (the
 * COMMON contract: H2 alone). Stage C's ArmsC.java adapted (no PureText/HarnessText style; raw gone with main's #153).
 * Ops: {@code query.render}, {@code query.renderStatement}, {@code passed}, {@code ddl.render}, {@code dml.render},
 * {@code facts} (input {@code {}}).
 *
 * <p>Run: {@code java -Xss64m -cp <snapshot cp> ArmsD.java <theme> <out>}.
 */
public final class ArmsD {

    private ArmsD() {
    }

    static final List<String> DIALECTS = List.of("DuckDb", "H2", "Postgres", "SQLite", "Trino", "Databricks",
            "ClickHouse", "BigQuery", "Snowflake", "MariaDb", "MySql", "MongoDb");

    /** legend-engine's H2 settings (main's edge.PureText.ENGINE_CONNECTION_DATA), COMMON's re-key of the upstream H2. */
    static final String ENGINE_H2 = "{\"settings\":[[\"MODE\",\"LEGACY\"],[\"DEFAULT_NULL_ORDERING\",\"HIGH\"]]}";

    private static final List<String> LINES = new ArrayList<>();
    private static final List<String> CRASHES = new ArrayList<>();
    private static final Set<String> SEEN = new HashSet<>();
    private static final Map<String, Integer> PER = new LinkedHashMap<>();
    private static final Json.Config DEEP = new Json.Config(1 << 20);

    public static void main(String[] args) throws IOException {
        switch (args[0]) {
            case "codec" -> codec();
            case "duckdb" -> duckdb();
            case "h2" -> h2();
            case "pg" -> pg();
            case "sf" -> sf();
            default -> throw new IllegalArgumentException(args[0]);
        }
        Files.writeString(Path.of(args[1]), String.join("", LINES), StandardCharsets.UTF_8);
        Files.writeString(Path.of(args[1] + ".crash"), String.join("", CRASHES), StandardCharsets.UTF_8);
        System.out.println(args[0] + ": " + LINES.size() + " lines " + PER + "; JDK crashes " + CRASHES.size());
    }

    // ---- codec: Kind.TIMESTAMP_FINEST in each column shape, CreateSchema.ifNotExists true and false (main's #153:
    // 49c17cc978, 94bae0851c), on every dialect's DDL

    static void codec() {
        SqlDdl.ColumnType finest = new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.TIMESTAMP_FINEST);
        SqlDdl.ColumnType ns = new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.TIMESTAMP_NS);
        SqlDdl.ColumnType ts = new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.TIMESTAMP);
        SqlDdl.ColumnType id = new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.INTEGER);
        for (String schema : java.util.Arrays.asList(null, "S", "select")) {
            for (NameQuoting q : List.of(NameQuoting.BARE, new NameQuoting(true, true), new NameQuoting(false, true))) {
                for (boolean temporary : List.of(false, true)) {
                    for (boolean quoted : List.of(false, true)) {
                        for (boolean notNull : List.of(false, true)) {
                            for (boolean pk : List.of(false, true)) {
                                ddl(new SqlDdl.CreateTable(schema, "T", q, List.of(
                                        new SqlDdl.Column("Ts9", quoted, finest, notNull, pk)), temporary));
                                ddl(new SqlDdl.CreateTable(schema, "T", q, List.of(
                                        new SqlDdl.Column("id", false, id, true, true),
                                        new SqlDdl.Column("Ts9", quoted, finest, notNull, pk),
                                        new SqlDdl.Column("ns", false, ns, false, false),
                                        new SqlDdl.Column("ts", false, ts, false, false)), temporary));
                            }
                        }
                    }
                }
            }
        }
        for (String name : List.of("S1", "s1", "select", "My Schema", "a\"b", "a$$b", "$$")) {
            for (boolean quoted : List.of(false, true)) {
                for (boolean ifNotExists : List.of(true, false)) {
                    ddl(new SqlDdl.CreateSchema(name, quoted, ifNotExists));
                }
                ddl(new SqlDdl.DropSchema(name, quoted));
            }
        }
    }

    // ---- duckdb: main's #150 -- DuckDb.orderByKeys (a key that IS a projection ordered by its name where that name
    // matches exactly one label, case-insensitively; per-key names; unknown labels) and variantElements (the bind-once
    // lambda for a value holding a check of its own, the elements of elements folded, a JSON cast not cast again).
    // Main's DuckDbValidityTest's trees, plus quoting, case-folding and literal keys; on every dialect (the base's
    // orderByKeys hook too).

    static final SqlSource.Values S = new SqlSource.Values(List.of(
            List.of(new SqlExpr.IntLit(1), new SqlExpr.IntLit(2), new SqlExpr.StringLit("B")),
            List.of(new SqlExpr.IntLit(2), new SqlExpr.IntLit(3), new SqlExpr.StringLit("a")),
            List.of(new SqlExpr.IntLit(3), new SqlExpr.IntLit(1), new SqlExpr.StringLit("C"))),
            List.of("a", "c", "Name"), "t", List.of(
                    new OutputCol("a", SqlType.Scalar.INTEGER, false, OutputCol.Origin.DERIVED),
                    new OutputCol("c", SqlType.Scalar.INTEGER, false, OutputCol.Origin.DERIVED),
                    new OutputCol("Name", SqlType.Scalar.VARCHAR, false, OutputCol.Origin.DERIVED)));

    static SqlExpr s(String name) {
        return new SqlExpr.Column("t", name);
    }

    static SqlExpr minusA() {
        return SqlExpr.Call.of(SqlFn.NEGATE, s("a"));
    }

    static SqlSelect.Projection as(SqlExpr e, String alias) {
        return new SqlSelect.Projection(e, alias, null);
    }

    static SqlSelect.Projection star() {
        return new SqlSelect.Projection(new SqlExpr.Star(null), null, null);
    }

    static SqlSelect overS(List<SqlSelect.Projection> ps, SqlExpr key) {
        return SqlSelect.starOf(S).withProjections(ps).withOrderBy(List.of(SqlSelect.SortKey.asc(key)));
    }

    static void q(SqlSelect s) {
        for (String op : List.of("query.render", "query.renderStatement", "passed")) {
            add(op, s, null, DIALECTS);
        }
        add("query.renderStatement", s, ENGINE_H2, List.of("H2"));
    }

    static SqlExpr json(String text) {
        return new SqlExpr.Cast(text == null ? new SqlExpr.NullLit() : new SqlExpr.StringLit(text), SqlType.Scalar.JSON,
                SqlExpr.Reason.DECLARED);
    }

    static SqlExpr storedJ() {
        return new SqlExpr.Column("t", "j", new TypeFact.Typed(SqlType.Scalar.JSON, true), OutputCol.Origin.PHYSICAL);
    }

    static SqlExpr elements(SqlExpr v) {
        return SqlExpr.Call.of(SqlFn.VARIANT_ELEMENTS, v);
    }

    static SqlExpr inK() {
        return SqlExpr.Call.of(SqlFn.VARIANT_GET, storedJ(), new SqlExpr.StringLit("k"));
    }

    static SqlExpr toJson(SqlExpr v) {
        return new SqlExpr.Cast(v, SqlType.Scalar.JSON, SqlExpr.Reason.USER);
    }

    static void duckdb() {
        SqlExpr lower = SqlExpr.Call.of(SqlFn.LOWER, s("Name"));
        SqlExpr minusC = SqlExpr.Call.of(SqlFn.NEGATE, s("c"));
        // the test's trees
        q(overS(List.of(as(minusA(), "neg"), as(s("c"), "c")), minusA()));
        q(overS(List.of(as(minusA(), "C"), as(s("c"), "c")), minusA()));
        q(overS(List.of(as(minusA(), "C"), as(s("c"), "c")), minusA()).withDistinct());
        q(overS(List.of(as(lower, "name"), as(s("Name"), "Name")), lower));
        q(overS(List.of(star(), as(minusA(), "A")), minusA()));
        q(overS(List.of(star(), as(minusA(), "neg")), minusA()));
        q(overS(List.of(as(minusA(), "neg"), as(s("c"), "c")), minusC));
        q(overS(List.of(as(minusA(), "x"), as(minusA(), "y")), minusA()));
        SqlExpr byKey = SqlExpr.Call.of(SqlFn.TIMES, s("c"),
                new SqlExpr.KeyCell(0, new TypeFact.Typed(SqlType.Scalar.INTEGER, false)));
        SqlSelect.Projection perKey = new SqlSelect.Projection(byKey, null,
                new OutputCol("_u0", SqlType.Scalar.INTEGER, true, OutputCol.Origin.PER_KEY));
        q(overS(List.of(as(minusA(), "_pk0__u0"), as(s("c"), "c"), perKey), minusA()));
        q(overS(List.of(as(minusA(), "neg"), as(s("c"), "c"), perKey), minusA()));
        q(overS(List.of(as(minusA(), "_PK1"), as(s("c"), "c"), perKey), minusA()));
        q(overS(List.of(as(minusA(), "_pK1"), as(s("c"), "c"), perKey), minusA()));
        q(overS(List.of(as(minusA(), "_pq"), as(s("c"), "c"), perKey), minusA()));
        q(overS(List.of(as(byKey, "byKey"), as(s("c"), "c"), perKey), byKey));
        SqlSource.Values undeclared = new SqlSource.Values(S.rows(), S.columns(), "t", List.of());
        q(SqlSelect.starOf(undeclared).withProjections(List.of(star(), as(minusA(), "neg")))
                .withOrderBy(List.of(SqlSelect.SortKey.asc(minusA()))));
        q(overS(List.of(new SqlSelect.Projection(minusC, null, null), as(minusA(), "neg")), minusA()));
        // labels a dialect quotes or folds; case beyond ASCII
        for (String alias : List.of("select", "My Col", "a\"b", "A\"B", "Été", "éTÉ", "ß",
                "SS", "k", "K", "K", "x1", "_pk", "_PK", "Name", "NAME", "name", "İ", "i")) {
            q(overS(List.of(as(minusA(), alias), as(s("c"), "c")), minusA()));
            q(overS(List.of(as(minusA(), alias), as(s("c"), "été")), minusA()));
            q(overS(List.of(as(minusA(), alias), as(s("Name"), "Name")), minusA()));
            q(overS(List.of(star(), as(minusA(), alias)), minusA()));
            q(overS(List.of(as(s("c"), "c"), as(minusA(), alias)), minusA()).withDistinct());
        }
        // keys of every kind: a column, literals, DESC and the null orders, several keys, a key read by two
        for (SqlSelect.SortKey k : List.of(SqlSelect.SortKey.asc(s("a")), SqlSelect.SortKey.asc(new SqlExpr.IntLit(1)),
                SqlSelect.SortKey.asc(new SqlExpr.StringLit("x")),
                new SqlSelect.SortKey(minusA(), false, null, null),
                new SqlSelect.SortKey(minusA(), true, SqlSelect.SortKey.NullOrder.NULLS_FIRST, null),
                new SqlSelect.SortKey(minusA(), false, SqlSelect.SortKey.NullOrder.NULLS_LAST, "neg"),
                new SqlSelect.SortKey(lower, true, null, null))) {
            q(SqlSelect.starOf(S).withProjections(List.of(as(minusA(), "neg"), as(lower, "low"), as(s("a"), "a"),
                    as(new SqlExpr.IntLit(1), "one"), as(new SqlExpr.StringLit("x"), "ex"))).withOrderBy(List.of(k)));
        }
        q(SqlSelect.starOf(S).withProjections(List.of(as(minusA(), "neg"), as(lower, "low"), as(minusC, "negc")))
                .withOrderBy(List.of(SqlSelect.SortKey.asc(lower), new SqlSelect.SortKey(minusA(), false, null, null),
                        SqlSelect.SortKey.asc(minusC), SqlSelect.SortKey.asc(s("c")))));
        // the variant check: a column, a navigation, a nested check, elements of elements, a JSON cast
        SqlSource.Values v = new SqlSource.Values(List.of(
                List.of(new SqlExpr.IntLit(1), json("[1, 2]"), new SqlExpr.StringLit("[1, 2]")),
                List.of(new SqlExpr.IntLit(2), json(null), new SqlExpr.NullLit())),
                List.of("id", "j", "s"), "t", List.of());
        SqlSource.Values k = new SqlSource.Values(List.of(
                List.of(new SqlExpr.IntLit(1), json("{\"k\":[1, 2]}"))), List.of("id", "j"), "t", List.of());
        for (SqlSource.Values src : List.of(v, k)) {
            for (SqlExpr e : List.of(elements(storedJ()), elements(inK()), elements(toJson(elements(storedJ()))),
                    elements(toJson(elements(inK()))), elements(elements(storedJ())), elements(elements(inK())),
                    elements(toJson(s("s"))), elements(toJson(toJson(elements(storedJ())))),
                    elements(SqlExpr.Call.of(SqlFn.VARIANT_GET, toJson(elements(storedJ())), new SqlExpr.IntLit(0))),
                    elements(elements(elements(storedJ()))), elements(toJson(elements(toJson(elements(inK()))))))) {
                q(SqlSelect.starOf(src).withProjections(List.of(as(e, "e")))
                        .withOrderBy(List.of(SqlSelect.SortKey.asc(s("id")))));
                q(SqlSelect.starOf(src).withProjections(List.of(as(e, "e"))));
            }
        }
    }

    // ---- h2: main's #153 at 2a35b99442 -- H2's settings are its connection's data (new H2(List<Setting>): the facts'
    // databaseSettings of each list; a query renders as the product's) and JSON_ARRAYAGG's keys written by sortKey (the
    // null order explicit); the list and the other ordered aggregates on every dialect

    static final List<OutputCol> H2COLS = List.of(new OutputCol("a", SqlType.Scalar.BIGINT, true, OutputCol.Origin.PHYSICAL),
            new OutputCol("n", SqlType.Scalar.BIGINT, false, OutputCol.Origin.PHYSICAL),
            new OutputCol("s", SqlType.Scalar.VARCHAR, true, OutputCol.Origin.PHYSICAL),
            new OutputCol("g", SqlType.Scalar.VARCHAR, false, OutputCol.Origin.PHYSICAL));

    static SqlExpr h(String name) {
        return SqlExpr.Column.of("t0", H2COLS, name);
    }

    static String settingsConfig(String... nameValues) {
        StringBuilder b = new StringBuilder("{\"settings\":[");
        for (int i = 0; i < nameValues.length; i += 2) {
            b.append(i > 0 ? "," : "").append('[').append(quote(nameValues[i])).append(',').append(quote(nameValues[i + 1]))
                    .append(']');
        }
        return b.append("]}").toString();
    }

    static void h2() {
        SqlSource t = new SqlSource.Table("t", "t0", H2COLS, false, Map.of(), NameQuoting.BARE);
        List<SqlSelect.SortKey.NullOrder> orders = java.util.Arrays.asList(null, SqlSelect.SortKey.NullOrder.NULLS_FIRST,
                SqlSelect.SortKey.NullOrder.NULLS_LAST);
        List<List<SqlSelect.SortKey>> keyLists = new ArrayList<>();
        for (String k : List.of("a", "n", "s")) {
            for (boolean asc : List.of(true, false)) {
                for (SqlSelect.SortKey.NullOrder no : orders) {
                    keyLists.add(List.of(new SqlSelect.SortKey(h(k), asc, no, null)));
                }
            }
        }
        keyLists.add(List.of(new SqlSelect.SortKey(h("s"), false, null, null),
                new SqlSelect.SortKey(h("a"), true, SqlSelect.SortKey.NullOrder.NULLS_FIRST, null),
                new SqlSelect.SortKey(SqlExpr.Call.of(SqlFn.NEGATE, h("n")), true, null, null)));
        List<String> configs = new ArrayList<>();
        configs.add(null);
        for (List<SqlSelect.SortKey> keys : keyLists) {
            for (String value : List.of("a", "n", "s")) {
                for (SqlAgg.Fn fn : List.of(SqlAgg.Fn.LIST, SqlAgg.Fn.STRING_AGG)) {
                    List<SqlExpr> args = fn == SqlAgg.Fn.STRING_AGG ? List.of(h("s"), new SqlExpr.StringLit(","))
                            : List.of(h(value));
                    if (fn == SqlAgg.Fn.STRING_AGG && !value.equals("s")) {
                        continue;
                    }
                    SqlExpr agg = new SqlAgg.Reducer(fn, args, false, keys);
                    SqlSelect grouped = new SqlSelect(List.of(new SqlSelect.Projection(h("g"), "g", null),
                            new SqlSelect.Projection(agg, "l", null)), false, t, null, List.of(h("g")), null, null,
                            List.of(), null, null, List.of());
                    SqlSelect whole = new SqlSelect(List.of(new SqlSelect.Projection(agg, "l", null)), false, t, null,
                            List.of(), null, null, List.of(), null, null, List.of());
                    for (SqlSelect q : List.of(grouped, whole)) {
                        for (String op : List.of("query.render", "query.renderStatement", "passed")) {
                            add(op, q, null, DIALECTS);
                        }
                        add("query.renderStatement", q, ENGINE_H2, List.of("H2"));
                    }
                }
            }
        }
        // the settings as data: legend-engine's, the product's as a list, and others (a mode, one setting, three, a
        // quote in a value: main writes each as given)
        for (String config : List.of(ENGINE_H2, settingsConfig("MODE", "REGULAR", "DEFAULT_NULL_ORDERING", "LOW"),
                settingsConfig("MODE", "MySQL"), settingsConfig("DEFAULT_NULL_ORDERING", "HIGH"),
                settingsConfig("MODE", "LEGACY", "DEFAULT_NULL_ORDERING", "HIGH", "NON_KEYWORDS", "VALUE"),
                settingsConfig("DEFAULT_NULL_ORDERING", "HIGH", "MODE", "LEGACY"), settingsConfig("MODE", "O'Brien"),
                settingsConfig("", ""), settingsConfig("mé", "ü"))) {
            add("facts", new java.util.LinkedHashMap<String, Object>(), config, List.of("H2"));
            SqlSelect q = new SqlSelect(List.of(new SqlSelect.Projection(h("a"), "a", null)), false, t, null, List.of(),
                    null, null, List.of(new SqlSelect.SortKey(h("a"), true, null, null)), 3L, null, List.of());
            add("query.renderStatement", q, config, List.of("H2"));
            add("query.render", q, config, List.of("H2"));
        }
        add("facts", new java.util.LinkedHashMap<String, Object>(), null, DIALECTS);
    }

    // ---- pg: main's #160 at 2a35b99442 (Postgres) -- MIN/MAX of an instance (a struct, held as jsonb) as an ordered
    // array_agg's first element by its fields in declared order, a NULL last; a windowed MIN/MAX of a value held as jsonb
    // (a Variant, an instance) refused by name; the empty collection under a LIST slot cast to its elements' carrier[].
    // On every dialect (each answers its own way)

    static final SqlType.Struct PT = new SqlType.Struct(List.of(new SqlType.Struct.Field("k", SqlType.Scalar.VARCHAR),
            new SqlType.Struct.Field("i", SqlType.Scalar.BIGINT), new SqlType.Struct.Field("v", SqlType.Scalar.DOUBLE)));
    static final SqlType.Struct NESTED = new SqlType.Struct(List.of(new SqlType.Struct.Field("p", PT),
            new SqlType.Struct.Field("d", SqlType.Scalar.DATE), new SqlType.Struct.Field("b", SqlType.Scalar.BOOLEAN),
            new SqlType.Struct.Field("m", new SqlType.Decimal(18, 2)),
            new SqlType.Struct.Field("xs", new SqlType.Array(SqlType.Scalar.BIGINT))));
    static final List<OutputCol> PGCOLS = List.of(new OutputCol("g", SqlType.Scalar.VARCHAR, false, OutputCol.Origin.PHYSICAL),
            new OutputCol("st", PT, true, OutputCol.Origin.PHYSICAL),
            new OutputCol("nt", NESTED, true, OutputCol.Origin.PHYSICAL),
            new OutputCol("j", SqlType.Scalar.JSON, true, OutputCol.Origin.PHYSICAL),
            new OutputCol("n", SqlType.Scalar.BIGINT, true, OutputCol.Origin.PHYSICAL),
            new OutputCol("b", SqlType.Scalar.BOOLEAN, true, OutputCol.Origin.PHYSICAL));

    static SqlExpr pc(String name) {
        return SqlExpr.Column.of("t0", PGCOLS, name);
    }

    static void pgq(SqlSelect s) {
        for (String op : List.of("query.render", "query.renderStatement", "passed")) {
            add(op, s, null, DIALECTS);
        }
    }

    static void pg() {
        SqlSource t = new SqlSource.Table("t", "t0", PGCOLS, false, Map.of(), NameQuoting.BARE);
        SqlSelect.SortKey byN = new SqlSelect.SortKey(pc("n"), true, null, null);
        for (SqlAgg.Fn fn : List.of(SqlAgg.Fn.MIN, SqlAgg.Fn.MAX)) {
            for (String col : List.of("st", "nt", "j", "n", "b")) {
                for (boolean distinct : List.of(false, true)) {
                    for (List<SqlSelect.SortKey> within : List.of(List.<SqlSelect.SortKey>of(), List.of(byN))) {
                        SqlAgg agg = new SqlAgg.Reducer(fn, List.of(pc(col)), distinct, within);
                        // grouped and whole
                        pgq(new SqlSelect(List.of(new SqlSelect.Projection(pc("g"), "g", null),
                                new SqlSelect.Projection((SqlExpr) agg, "m", null)), false, t, null, List.of(pc("g")), null,
                                null, List.of(), null, null, List.of()));
                        pgq(new SqlSelect(List.of(new SqlSelect.Projection((SqlExpr) agg, "m", null)), false, t, null,
                                List.of(), null, null, List.of(), null, null, List.of()));
                        if (distinct || !within.isEmpty()) {
                            continue;
                        }
                        // windowed: a partition, an order, both
                        for (List<SqlExpr> part : List.of(List.<SqlExpr>of(), List.of(pc("g")))) {
                            for (List<SqlSelect.SortKey> order : List.of(List.<SqlSelect.SortKey>of(), List.of(byN))) {
                                SqlExpr w = new SqlExpr.WindowCall(agg, part, order, null);
                                pgq(new SqlSelect(List.of(new SqlSelect.Projection(pc("g"), "g", null),
                                        new SqlSelect.Projection(w, "m", null)), false, t, null, List.of(), null, null,
                                        List.of(), null, null, List.of()));
                            }
                        }
                    }
                }
            }
        }
        // the empty collection (a NULL of no type, a CASE of NULLs) under a slot of each kind
        SqlExpr caseOfNulls = new SqlExpr.Case(List.of(new SqlExpr.Case.When(
                SqlExpr.Call.of(SqlFn.EQUAL, pc("n"), new SqlExpr.IntLit(1)), new SqlExpr.NullLit())),
                new SqlExpr.NullLit(), SqlExpr.Reason.USER);
        for (SqlExpr e : List.of(new SqlExpr.NullLit(), caseOfNulls)) {
            for (SqlType slot : List.of(new SqlType.Array(SqlType.Scalar.VARCHAR), new SqlType.Array(SqlType.Scalar.BIGINT),
                    new SqlType.Array(SqlType.Scalar.DATE), new SqlType.Array(PT), new SqlType.Array(new SqlType.Decimal(18, 2)),
                    new SqlType.Array(new SqlType.Array(SqlType.Scalar.BIGINT)), new SqlType.Array(SqlType.Scalar.JSON),
                    SqlType.Scalar.VARCHAR, PT, new SqlType.Decimal(10, 3))) {
                pgq(new SqlSelect(List.of(new SqlSelect.Projection(pc("g"), "g", null),
                        new SqlSelect.Projection(e, "l", new OutputCol("l", slot, true, OutputCol.Origin.DERIVED))), false, t,
                        null, List.of(), null, null, List.of(), null, null, List.of()));
                pgq(new SqlSelect(List.of(new SqlSelect.Projection(e, null, new OutputCol("l", slot, true,
                        OutputCol.Origin.DERIVED))), false, t, null, List.of(), null, null, List.of(), null, null, List.of()));
            }
        }
    }

    // ---- sf: main's setup-SQL build at 2a35b99442 (Snowflake's fold) -- CteReadsAsCtes (a bare plain table read that
    // names a CTE of its statement read as that CTE, by SQL's scoping), StarExceptToColumns, a bare name's label folded
    // (SelectMerge/SelectLayers), stored names in each spelling. On every dialect.

    static final List<OutputCol> SFCOLS = List.of(new OutputCol("id", SqlType.Scalar.BIGINT, false, OutputCol.Origin.PHYSICAL),
            new OutputCol("Code", SqlType.Scalar.VARCHAR, true, OutputCol.Origin.PHYSICAL),
            new OutputCol("\"Amt\"", SqlType.Scalar.DOUBLE, true, OutputCol.Origin.PHYSICAL_QUOTED));

    static SqlSource sfTable(String name, String alias, NameQuoting q) {
        return new SqlSource.Table(name, alias, SFCOLS, false, Map.of(), q);
    }

    static SqlSelect starFrom(SqlSource src) {
        return new SqlSelect(List.of(star()), false, src, null, List.of(), null, null, List.of(), null, null, List.of());
    }

    static SqlSelect idsFrom(SqlSource src, String alias) {
        return new SqlSelect(List.of(new SqlSelect.Projection(SqlExpr.Column.of(alias, SFCOLS, "id"), "id", null),
                new SqlSelect.Projection(SqlExpr.Column.of(alias, SFCOLS, "Code"), "Code", null)), false, src, null,
                List.of(), null, null, List.of(), null, null, List.of());
    }

    static void sf() {
        SqlSource base = sfTable("t", "t0", NameQuoting.BARE);
        SqlSelect fromBase = idsFrom(base, "t0");
        for (String cte : List.of("c", "Cx", "__let0", "select")) {
            for (SqlSource read : List.of(sfTable(cte, "r", NameQuoting.BARE), sfTable(cte, "r", new NameQuoting(false, true)),
                    new SqlSource.Table(cte, "r", SFCOLS, true, Map.of(), NameQuoting.BARE),
                    new SqlSource.Table(cte, "r", SFCOLS, false,
                            Map.of("id", new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.BIGINT)), NameQuoting.BARE),
                    sfTable(cte.toUpperCase(java.util.Locale.ROOT), "r", NameQuoting.BARE),
                    sfTable("s." + cte, "r", NameQuoting.BARE))) {
                for (boolean recursive : List.of(false, true)) {
                    // the body reads the CTE; a second CTE reads the first, and the first reads the second
                    pgq0(new SqlWith(List.of(new SqlWith.Cte(cte, fromBase)), idsFrom(read, "r"), recursive));
                    pgq0(new SqlWith(List.of(new SqlWith.Cte(cte, fromBase), new SqlWith.Cte("d", idsFrom(read, "r"))),
                            starFrom(sfTable("d", "dd", NameQuoting.BARE)), recursive));
                    pgq0(new SqlWith(List.of(new SqlWith.Cte("d", idsFrom(read, "r")), new SqlWith.Cte(cte, fromBase)),
                            starFrom(sfTable("d", "dd", NameQuoting.BARE)), recursive));
                    // a read inside a subselect, a join and an EXISTS of the body
                    pgq0(new SqlWith(List.of(new SqlWith.Cte(cte, fromBase)), starFrom(new SqlSource.Subselect(
                            idsFrom(read, "r"), "sq", null)), recursive));
                    pgq0(new SqlWith(List.of(new SqlWith.Cte(cte, fromBase)), starFrom(new SqlSource.Join(base, read,
                            SqlSource.Join.Kind.INNER, SqlExpr.Call.of(SqlFn.EQUAL, SqlExpr.Column.of("t0", SFCOLS, "id"),
                                    SqlExpr.Column.of("r", SFCOLS, "id")))), recursive));
                    pgq0(new SqlWith(List.of(new SqlWith.Cte(cte, fromBase)), fromBase.withWhere(new SqlExpr.Exists(
                            idsFrom(read, "r"))), recursive));
                }
                // a nearer WITH declaring the name again: the body's inner WITH reads its own
                pgq0(new SqlWith(List.of(new SqlWith.Cte(cte, fromBase)), new SqlWith(List.of(new SqlWith.Cte(cte,
                        idsFrom(sfTable("u", "u0", NameQuoting.BARE), "u0"))), idsFrom(read, "r"))));
                // no WITH: a store's table of that name
                pgq0(idsFrom(read, "r"));
            }
        }
        // a star's exclusion, over a table and over a CTE read
        for (List<String> except : List.of(List.of("id"), List.of("Code"), List.of("\"Amt\""), List.of("id", "Code"))) {
            pgq0(new SqlSelect(List.of(new SqlSelect.Projection(new SqlExpr.StarExcept("t0", except), null, null)), false,
                    base, null, List.of(), null, null, List.of(), null, null, List.of()));
            pgq0(new SqlSelect(List.of(new SqlSelect.Projection(new SqlExpr.StarExcept(null, except), null, null)), false,
                    base, null, List.of(), null, null, List.of(), null, null, List.of()));
            pgq0(new SqlWith(List.of(new SqlWith.Cte("c", fromBase)), new SqlSelect(List.of(new SqlSelect.Projection(
                    new SqlExpr.StarExcept("r", except), null, null)), false, sfTable("c", "r", NameQuoting.BARE), null,
                    List.of(), null, null, List.of(), null, null, List.of())));
        }
        longRows();
        // a store write's table and columns, each in its spelling (the fold reaches the DML's names too)
        for (String table : List.of("legend_rows", "Trades", "T")) {
            for (String schema : java.util.Arrays.asList(null, "s", "default")) {
                for (NameQuoting q : List.of(NameQuoting.BARE, new NameQuoting(true, true), new NameQuoting(false, true))) {
                    for (java.util.Set<String> quotedCols : List.of(java.util.Set.<String>of(), java.util.Set.of("Amt"))) {
                        add("dml.render", new com.legend.sql.SqlDml.InsertValues(schema, table, q, List.of("ID", "Amt"),
                                quotedCols, List.of(List.of(new SqlExpr.IntLit(1), new SqlExpr.NullLit()))), null, DIALECTS);
                    }
                    add("dml.render", new com.legend.sql.SqlDml.DeleteAll(schema, table, q), null, DIALECTS);
                }
            }
        }
        // a select over one subselect (SelectMerge) and a chain with a window (SelectLayers): each label as the
        // database labels a bare name
        for (String alias : List.of("id", "ID", "Id", "code", "CODE", "Code", "x")) {
            SqlSelect inner = new SqlSelect(List.of(new SqlSelect.Projection(SqlExpr.Column.of("t0", SFCOLS, "id"), alias,
                    null), new SqlSelect.Projection(SqlExpr.Column.of("t0", SFCOLS, "Code"), "Code", null)), false, base, null,
                    List.of(), null, null, List.of(), null, null, List.of());
            SqlExpr read = new SqlExpr.Column("_d", alias, new TypeFact.Typed(SqlType.Scalar.BIGINT, false),
                    OutputCol.Origin.DERIVED);
            pgq0(new SqlSelect(List.of(new SqlSelect.Projection(read, alias, null)), false, new SqlSource.Subselect(inner,
                    "_d", null), null, List.of(), null, null, List.of(), null, null, List.of()));
            SqlExpr w = new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.SUM, List.of(read), false, List.of()),
                    List.of(), List.of(), null);
            pgq0(new SqlSelect(List.of(new SqlSelect.Projection(read, alias, null), new SqlSelect.Projection(w, "w", null)),
                    false, new SqlSource.Subselect(inner, "_d", null), null, List.of(), null, null, List.of(), null, null,
                    List.of()));
        }
    }

    /** A window of a ROWS frame past Snowflake's 1000 rows (LongRowsFramesAsRanges, its reads above the rows' subselect
     *  derived: main's #153 above()), over the table's stored columns, with a qualify and an order. */
    static void longRows() {
        SqlSource base = sfTable("t", "t0", NameQuoting.BARE);
        SqlExpr id = SqlExpr.Column.of("t0", SFCOLS, "id");
        SqlExpr code = SqlExpr.Column.of("t0", SFCOLS, "Code");
        for (long n : List.of(999L, 249999L)) {
            for (SqlAgg.Fn fn : List.of(SqlAgg.Fn.AVG, SqlAgg.Fn.SUM, SqlAgg.Fn.MEDIAN)) {
                SqlExpr w = new SqlExpr.WindowCall(new SqlAgg.Reducer(fn, List.of(id), false, List.of()), List.of(code),
                        List.of(SqlSelect.SortKey.asc(id)), new SqlExpr.WindowCall.Frame(SqlExpr.WindowCall.Frame.Kind.ROWS,
                                SqlExpr.WindowCall.Frame.Bound.Preceding.of(n),
                                new SqlExpr.WindowCall.Frame.Bound.CurrentRow()));
                SqlSelect s = new SqlSelect(List.of(new SqlSelect.Projection(code, "Code", null),
                        new SqlSelect.Projection(id, "id", null), new SqlSelect.Projection(w, "p", null)), false, base, null,
                        List.of(), null, null, List.of(SqlSelect.SortKey.asc(code)), null, null, List.of());
                pgq0(s);
                pgq0(s.withQualify(SqlExpr.Call.of(SqlFn.GREATER, w, new SqlExpr.IntLit(0))));
            }
        }
    }

    static void pgq0(SqlQuery q) {
        for (String op : List.of("query.render", "query.renderStatement", "passed")) {
            add(op, q, null, DIALECTS);
        }
    }

    static void ddl(SqlDdl d) {
        add("ddl.render", d, null, DIALECTS);
        add("ddl.render", d, ENGINE_H2, List.of("H2"));
    }

    // ---- the lines

    static SqlDialect fresh(String name, String config) {
        if (config != null) {
            if (!name.equals("H2")) {
                throw new IllegalStateException("a settings config on " + name);
            }
            Json.Obj o = (Json.Obj) Json.parse(config, DEEP);
            List<SqlDialect.Setting> settings = new ArrayList<>();
            for (Json.Node n : o.getArr("settings").items()) {
                List<Json.Node> pair = ((Json.Arr) n).items();
                settings.add(new SqlDialect.Setting(((Json.Str) pair.get(0)).value(), ((Json.Str) pair.get(1)).value()));
            }
            return new com.legend.sql.dialect.H2(settings);
        }
        try {
            return (SqlDialect) Class.forName("com.legend.sql.dialect." + name).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(name, e);
        }
    }

    static void add(String op, Object input, String config, List<String> dialects) {
        String mir;
        try {
            mir = mirOf(input);
            input = readBack(input, mir);
        } catch (RuntimeException e) {
            System.out.println("  refused by MirJson: " + op + " " + e);
            return;
        }
        String kind = input instanceof Map<?, ?> ? op : input.getClass().getSimpleName();
        for (String name : dialects) {
            if (!SEEN.add(name + '\u0000' + config + '\u0000' + op + '\u0000' + mir)) {
                continue;
            }
            String out;
            try {
                out = "{\"ok\":" + answerOf(fresh(name, config), op, input) + "}";
            } catch (RuntimeException e) {
                out = "{\"throws\":" + quote(e.getClass().getName()) + ",\"message\":"
                        + quote(String.valueOf(e.getMessage())) + "}";
            }
            String line = "{\"dialect\":" + quote(name) + ",\"config\":" + config + ",\"fresh\":true,\"op\":"
                    + quote(op) + ",\"kind\":" + quote(kind) + ",\"mir\":" + mir + ",\"answer\":" + out + "}\n";
            if (out.startsWith("{\"throws\":\"java.lang.ClassCastException\"")
                    || out.startsWith("{\"throws\":\"java.lang.NullPointerException\"")
                    || out.startsWith("{\"throws\":\"java.lang.IndexOutOfBoundsException\"")
                    || out.startsWith("{\"throws\":\"java.lang.ArrayIndexOutOfBoundsException\"")
                    || out.startsWith("{\"throws\":\"java.lang.StringIndexOutOfBoundsException\"")) {
                CRASHES.add(line);
                continue;
            }
            LINES.add(line);
            PER.merge(name + (config == null ? "" : "*"), 1, Integer::sum);
        }
    }

    static String mirOf(Object input) {
        Object tree = switch (input) {
            case SqlQuery q -> MirJson.query(q);
            case SqlDdl d -> MirJson.ddl(d);
            case com.legend.sql.SqlDml d -> MirJson.dml(d);
            case Map<?, ?> m -> m;
            default -> throw new IllegalStateException("no MirJson for " + input.getClass());
        };
        return Json.toCompact(tree);
    }

    static Object readBack(Object input, String mir) {
        if (input instanceof Map<?, ?>) {
            return input;
        }
        Json.Obj o = (Json.Obj) Json.parse(mir, DEEP);
        Object back = input instanceof SqlDdl ? MirJson.readDdl(o)
                : input instanceof com.legend.sql.SqlDml ? MirJson.readDml(o) : MirJson.readQuery(o);
        if (!mirOf(back).equals(mir)) {
            throw new IllegalStateException("MirJson does not write the read-back tree as it read it");
        }
        if (input instanceof SqlDdl && !back.equals(input)) {
            throw new IllegalStateException("MirJson reads back another DDL: " + back + " for " + input);
        }
        return back;
    }

    static String answerOf(SqlDialect d, String op, Object input) {
        return switch (op) {
            case "query.render" -> quote(d.render((SqlQuery) input));
            case "query.renderStatement" -> statement(d.renderStatement((SqlQuery) input));
            case "passed" -> quote(Json.toCompact(MirJson.query(com.legend.sql.dialect.PassedTrees.passed(d,
                    (SqlQuery) input))));
            case "ddl.render" -> quote(d.render((SqlDdl) input));
            case "dml.render" -> quote(d.render((com.legend.sql.SqlDml) input));
            case "facts" -> quote(factsText(d));
            default -> throw new IllegalStateException(op);
        };
    }

    /** The facts a config may move, as one text Rust's differential writes alike (ArmsC's). */
    static String factsText(SqlDialect d) {
        StringBuilder b = new StringBuilder("databaseSettings=");
        SqlDialect.DatabaseSettings s = d.databaseSettings();
        if (s == null) {
            b.append("null");
        } else {
            b.append("{required=[");
            for (int k = 0; k < s.required().size(); k++) {
                b.append(k > 0 ? ", " : "").append(s.required().get(k).name()).append('=')
                        .append(s.required().get(k).value());
            }
            b.append("], readBack=").append(s.readBack()).append('}');
        }
        b.append("; sessionSetup=").append(d.sessionSetup());
        b.append("; testSessionSetup=").append(d.repeatableSessionSetup());
        return b.toString();
    }

    static String statement(RenderedStatement s) {
        return "{\"sql\":" + quote(s.sql()) + ",\"binds\":" + quote(String.valueOf(s.binds())) + ",\"regions\":"
                + quote(String.valueOf(s.regions())) + ",\"sites\":" + quote(String.valueOf(s.sites())) + "}";
    }

    /** The probes' own quoting ({@code MirDumpProbe.quote}). */
    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.append('"').toString();
    }
}
