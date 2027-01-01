// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.AliasPrefix;
import com.legend.sql.OuterReads;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlWith;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** {@link DeployedViews} on DuckDB: a view, and for a function a table macro. Making either is undone with its
 *  transaction. A name is read in any case. A macro says no columns and no types: its columns are those of a
 *  call, and a parameter's type is the one its text, as DuckDB writes it, casts it to. What was there before a deploy, and
 *  what would be after it, stay in variables of its session. */
final class DuckDbDeployedViews extends DeployedViews {

    /** The views and the table macros of the database a session is on: each one's schema, name, comment and kind, and a
     *  macro's parameters and its text. */
    private static final String HELD = "(SELECT schema_name AS s, view_name AS n, comment AS c, 'view' AS k, CAST(NULL AS"
            + " VARCHAR[]) AS takes, CAST(NULL AS VARCHAR) AS written FROM duckdb_views() WHERE NOT internal AND database_name"
            + " = current_database() UNION ALL SELECT schema_name, function_name, comment, 'function', parameters,"
            + " macro_definition FROM duckdb_functions() WHERE function_type = 'table_macro' AND NOT internal AND database_name"
            + " = current_database())";

    /** The query that answers the columns of lite's own macros of the names a deploy makes. */
    private static final String ASKING = "legend_lite_asking";

    /** What there is of the names a deploy makes, before it makes one. */
    private static final String BEFORE = "legend_lite_before";

    /** The columns and the parameters of what a deploy makes, once it is made or tried. */
    private static final String AFTER = "legend_lite_after";

    /** A comment that ends in an access point's mark; its one group is the access point's path. */
    private static final String MARKED = "'\\(access point ([^ ]+), deployed by legend-lite\\)$'";

    DuckDbDeployedViews(DuckDb dialect) {
        super(dialect);
    }

    /** {@inheritDoc} DuckDB has no accounts: whoever opens the file reads it all. */
    @Override
    public boolean ownersRights() {
        return false;
    }

    /** {@inheritDoc} DuckDB gives no code, and has no accounts, so nobody is told that they may not read one. */
    @Override
    List<Refusal> refusals(SqlSource.Deployed read) {
        String what = "Catalog Error: Table " + (read.arguments().isEmpty() ? "" : "Function ") + "with name ";
        List<String> named = read.arguments().isEmpty()
                ? List.of(what + read.name() + " does not exist", what + "\"" + read.schema() + "." + read.name() + "\" does not exist")
                : List.of(what + read.name().toLowerCase(Locale.ROOT) + " does not exist",
                        "Binder Error: Macro " + read.name().toLowerCase(Locale.ROOT) + "() does not support the supplied arguments");
        // a missing column is told of no view, so of every one that is read
        return List.of(new Refusal(RaiseKind.PRODUCT_NOT_DEPLOYED, named), new Refusal(RaiseKind.PRODUCT_NOT_DEPLOYED, List.of(
                "Binder Error: Table \"", "Binder Error: Values list \"", "Binder Error: Referenced column \"")));
    }

    @Override
    public String held(String name) {
        return name;
    }

    @Override
    public List<RenderedStatement> asked(List<Made> made) {
        String m = named(made);
        String column = "CASE WHEN len(list_filter(b.columns, lambda c: c.place > 0 AND NOT list_contains(list_transform(m.columns,"
                + " lambda n: lower(n)), lower(c.n)))) > 0 THEN len(m.columns) + 1 END";
        return List.of(asking(m), sent("SET VARIABLE " + BEFORE + " = (SELECT list({'which': m.which, 'kind': o.k, 'ours':"
                + " ends_with(coalesce(o.c, ''), m.mark), 'takes': o.takes, 'columns': c.columns}) FROM " + there(m)
                + " LEFT JOIN (SELECT which, list({'place': place, 'n': n, 't': t}) AS columns FROM (" + columns(m)
                + ") GROUP BY which) AS c ON c.which = m.which)"),
                raising(() -> refused(its(made), "SELECT which, place FROM (SELECT m.which, CASE WHEN NOT b.ours THEN "
                        + Wrong.TAKEN.place + " WHEN b.kind <> m.kind THEN " + Wrong.KIND.place + " WHEN list_transform(b.takes,"
                        + " lambda p: lower(p)) IS DISTINCT FROM list_transform(m.takes, lambda p: lower(p)) THEN "
                        + Wrong.PARAMETERS.place + " ELSE " + column + " END AS place FROM " + before() + " JOIN " + m
                        + " ON m.which = b.which) WHERE place <> 0", Wrong.TAKEN, Wrong.KIND, Wrong.PARAMETERS)));
    }

    private String named(List<Made> made) {
        return "(VALUES " + rows(made, a -> List.of(literal(heldName(a)), literal(a.kind()), literal(mark(a.path())), a.parameters() == null
                ? "CAST(NULL AS VARCHAR[])" : names(a.parameters().stream().map(SqlDdl.Parameter::name)), names(a.text().answers()
                        .stream()), literal(named(a)))) + ") AS m(which, its, kind, mark, takes, columns, called)";
    }

    /** What there is of {@code m}, as {@code o}. */
    private static String there(String m) {
        return HELD + " AS o JOIN " + m + " ON lower(o.s || '.' || o.n) = lower(m.its)";
    }

    /** The statement that keeps the query of the columns of each macro of lite's own in {@code m}, called with a value of each
     *  parameter's type: DuckDB says a macro's columns of a call alone, and takes no NULL where a function's argument decides
     *  how it is read. Each parameter follows, its place below zero, with its type as DuckDB names it: the text of one read
     *  from a file may name the same type another way. */
    private RenderedStatement asking(String m) {
        String type = type("o.written");
        String given = "CASE WHEN ends_with(" + type + ", '[]') THEN '[]' WHEN " + type + " IN ('VARCHAR', 'DATE') OR"
                + " starts_with(" + type + ", 'TIMESTAMP') THEN '''2000-01-01''' WHEN " + type + " = 'BOOLEAN' THEN 'true' ELSE '1'"
                + " END";
        return sent("SET VARIABLE " + ASKING + " = (SELECT coalesce(string_agg('SELECT ' || m.which || ' AS which, row_number() OVER"
                + " () AS place, column_name AS n, column_type AS t FROM (DESCRIBE SELECT * FROM ' || m.called || '(' ||"
                + " array_to_string(list_transform(o.takes, lambda p: " + given + "), ', ') || '))' ||"
                + " array_to_string(list_transform(o.takes, lambda p, i: coalesce(' UNION ALL SELECT ' || m.which || ', ' || -i ||"
                + " ', NULL, typeof(CAST(NULL AS ' || " + type + " || '))', '')), ''), ' UNION ALL '), "
                + literal("SELECT 0 AS which, 0 AS place, '' AS n, '' AS t WHERE false") + ") FROM " + there(m)
                + " WHERE o.k = 'function' AND ends_with(o.c, m.mark))");
    }

    /** The columns and the parameters of what there is of {@code m}, each by its place, once {@link #asking} is sent. */
    private static String columns(String m) {
        return "SELECT * FROM query(getvariable('" + ASKING + "')) UNION ALL SELECT m.which, o.column_index, o.column_name,"
                + " o.data_type FROM duckdb_columns() AS o JOIN " + m + " ON lower(o.schema_name || '.' || o.table_name) ="
                + " lower(m.its) AND m.kind = 'view' WHERE o.database_name = current_database()";
    }

    private static String before() {
        return "(SELECT unnest(getvariable('" + BEFORE + "'), max_depth := 2)) AS b";
    }

    private String names(Stream<String> names) {
        return "[" + names.map(this::literal).collect(Collectors.joining(", ")) + "]";
    }

    @Override
    String dropped(Made made, @Nullable String called) {
        return "DROP MACRO TABLE " + named(made);
    }

    /** {@inheritDoc} One made again keeps no comment. A database file made before DuckDB 1.4 takes no type on a macro's
     *  parameter, so each is cast where the body reads it ({@link DuckDb#argument}); a macro declares no columns, so the body's
     *  are named again. */
    @Override
    public List<RenderedStatement> making(Made made) {
        return making(made, t -> null);
    }

    /** {@code willBe}: what is written in a table's place, or null where it is read by its name. */
    private List<RenderedStatement> making(Made made, Function<SqlSource.Table, @Nullable String> willBe) {
        return switch (made.text()) {
            case SqlDdl.CreateView view -> List.of(sent("CREATE OR REPLACE VIEW " + named(made) + " " + dialect.keptNames(view
                    .columns()) + " AS " + dialect.keptText(view.body(), List.of(), view.raises(), willBe).sql()), sent("COMMENT ON VIEW "
                            + named(made) + " IS " + literal(view.comment())));
            case SqlDdl.CreateFunction function -> macro(made, namesApart(function), willBe);
        };
    }

    private List<RenderedStatement> macro(Made made, SqlDdl.CreateFunction macro,
            Function<SqlSource.Table, @Nullable String> willBe) {
        return List.of(sent("CREATE OR REPLACE MACRO " + named(made) + dialect.keptNames(macro
                    .parameters().stream().map(SqlDdl.Parameter::name).toList()) + " AS TABLE SELECT * FROM (" + dialect.keptText(
                            macro.body(), macro.parameters(), macro.raises(), willBe).sql() + ") AS " + dialect.delimited("of") + " "
                                    + dialect.keptNames(macro.answers())), sent("COMMENT ON MACRO TABLE " + named(made) + " IS "
                                            + literal(macro.comment())));
    }

    /** {@code macro}, each name its body gives a table or a relation of its own said with the macro's: an argument is read inside
     *  the body, so one that names a row of the statement that calls it would else be of the body's row of that name. */
    private static SqlDdl.CreateFunction namesApart(SqlDdl.CreateFunction macro) {
        String its = macro.schema() + "_" + macro.name() + "_";
        Set<String> aliases = new HashSet<>();
        SqlQuery body = new SqlRewriter() {
            @Override
            protected SqlWith.Cte cte(SqlWith.Cte c) {
                return new SqlWith.Cte(its + c.name(), c.query(), c.materialized());
            }

            @Override
            protected SqlSource source(SqlSource s) {
                aliases.addAll(OuterReads.aliases(s));
                return s instanceof SqlSource.Cte c ? new SqlSource.Cte(its + c.name(), c.alias(), c.outputs()) : s;
            }
        }.rewrite(macro.body());
        UnaryOperator<String> name = alias -> aliases.contains(alias) ? its + alias : alias;
        return new SqlDdl.CreateFunction(macro.schema(), macro.name(), macro.parameters(), macro.returns(), macro.comment(),
                AliasPrefix.renamed(body, name), macro.raises().stream().map(r -> new SqlDdl.Worded(r.kind(), r.operands().stream()
                        .map(o -> AliasPrefix.renamed(o, name)).toList(), r.words())).toList());
    }

    @Override
    public List<RenderedStatement> typesHeld(List<Made> made) {
        return Stream.concat(typesKept(made).stream(), typesAsked(made, List.of()).stream()).toList();
    }

    /** The statements that keep the types of what there is of {@code made}. */
    private List<RenderedStatement> typesKept(List<Made> made) {
        String m = named(made);
        return List.of(asking(m), sent("SET VARIABLE " + AFTER + " = (SELECT list({'which': which, 'place': place, 'n': n, 't': t}) FROM ("
                + columns(m) + "))"));
    }

    @Override
    public String tried(List<Made> made, List<WillBe> tables) {
        var willBe = asTheyWillBe(tables);
        return Stream.of(Stream.of("BEGIN TRANSACTION"), schemas(made).stream().map(s -> "CREATE SCHEMA IF NOT EXISTS " + dialect
                .storedName(s, false)), made.stream().flatMap(m -> making(m, willBe).stream()).map(RenderedStatement::sql), typesKept(
                        made).stream().map(RenderedStatement::sql), Stream.of("ROLLBACK")).flatMap(s -> s).map(s -> s.endsWith(";") ? s
                                : s + ";").collect(Collectors.joining("\n"));
    }

    /** {@inheritDoc} Those that {@link #tried} kept. */
    @Override
    public List<RenderedStatement> typesAsked(List<Made> made, List<WillBe> tables) {
        return List.of(raising(() -> refused(its(made), "SELECT n.which, greatest(n.place, " + Wrong.PARAMETERS.place + ") AS place"
                + " FROM (SELECT unnest(getvariable('" + AFTER + "'), max_depth := 2)) AS n JOIN " + before() + " ON b.which = n.which"
                + " WHERE list_filter(b.columns, lambda c: CASE WHEN n.place < 0 THEN c.place = n.place ELSE c.place > 0 AND lower(c.n)"
                + " = lower(n.n) END)[1].t <> n.t", Wrong.PARAMETERS)));
    }

    /** {@inheritDoc} DuckDB takes a name in any case, quoted or not. */
    @Override
    String place(SqlDdl.CreateTable table) {
        return super.place(table).toLowerCase(Locale.ROOT);
    }

    /** The type that {@code written}, a macro's text, casts its parameter {@code p} to, or no value where it does not read
     *  it; a decimal's is no cast of it. */
    private static String type(String written) {
        String p = "'(?i)\\(\"?' || regexp_escape(p) || '\"? ";
        return "CASE WHEN regexp_matches(" + written + ", " + p + "\\+ CAST\\(0 AS ') THEN 'DECIMAL' ELSE nullif(regexp_extract("
                + written + ", " + p + "AS ([A-Z_ ]+(?:\\[\\])?)\\)', 1), '') END";
    }

    @Override
    public String answer(List<Made> made, List<Unmade> unmade, List<Behind> behind, List<String> schemas,
            List<SqlDdl.CreateTable> tables) {
        List<String> rows = known(made, unmade, behind, c -> c);
        String path = "regexp_extract(o.c, " + MARKED + ", 1)";
        rows.add(row(rows.size(), path, "o.s || '.' || o.n", "'left over ' || o.k", c -> c) + " FROM " + HELD
                + " AS o WHERE lower(o.s) IN (" + lowered(schemas.stream()) + ") AND regexp_matches(o.c, " + MARKED + ") AND "
                + path + " NOT IN (" + paths(made) + ")");
        rows.add(row(rows.size(), "NULL", "t.schema_name || '.' || t.table_name", literal(STRAY), c -> c)
                + " FROM duckdb_tables() AS t WHERE NOT t.internal AND NOT t.temporary AND (" + tables.stream().map(t -> t.quoting()
                        .in()).filter(Objects::nonNull).distinct().map(in -> "t.database_name = " + literal(in.name()) + " AND "
                                + isIn(tables.stream().filter(t -> in.equals(t.quoting().in())), Stream.of()) + " OR ")
                        .collect(Collectors.joining()) + "t.database_name = current_database() AND " + isIn(tables.stream()
                                .filter(t -> t.quoting().in() == null), schemas.stream()) + ")");
        return "SELECT a." + ANSWER.get(0) + ", a." + ANSWER.get(1) + ", a." + ANSWER.get(2) + " FROM ("
                + String.join(" UNION ALL ", rows) + ") AS a ORDER BY a.ord, a." + ANSWER.get(1);
    }

    /** Whether the table {@code t} is in a schema of {@code tables} or of {@code schemas} and is none of {@code tables}. */
    private String isIn(Stream<SqlDdl.CreateTable> tables, Stream<String> schemas) {
        List<SqlDdl.CreateTable> all = tables.toList();
        return "lower(t.schema_name) IN (" + lowered(Stream.concat(schemas, all.stream().map(this::heldSchema)))
                + ") AND lower(t.schema_name || '.' || t.table_name) NOT IN (" + lowered(all.stream().map(this::heldName)) + ")";
    }

    private String lowered(Stream<String> names) {
        return listed(names.map(n -> n.toLowerCase(Locale.ROOT)));
    }
}
