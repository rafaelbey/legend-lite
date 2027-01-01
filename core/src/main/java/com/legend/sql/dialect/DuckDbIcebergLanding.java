// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.NameQuoting;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlQuery;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** DuckDB's {@link BatchLanding} where the tables are Iceberg ones, in a catalog it is told of: a batch is the one its own
 *  file takes, and what differs is how a table is named and made, and in which types. */
final class DuckDbIcebergLanding extends DuckDbBatchLanding {

    private final NameQuoting.Catalog catalog;

    DuckDbIcebergLanding(NameQuoting.Catalog catalog) {
        super(new DuckDb());
        this.catalog = catalog;
    }

    /** The type a table keeps a column of {@code t} in. An Iceberg table has whole numbers of 32 and of 64 bits, and a
     *  document as its text: DuckDB writes no column of the third version of the format, which has one. */
    private static SqlDdl.ColumnType asKept(SqlDdl.ColumnType t) {
        return t instanceof SqlDdl.ColumnType.Plain p ? switch (p.kind()) {
            case SMALLINT, TINYINT -> new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.INTEGER);
            case JSON -> new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.VARCHAR);
            case BIGINT, INTEGER, FLOAT, DOUBLE, REAL, BIT, DATE, TIME, TIMESTAMP, TIMESTAMP_NS, TIMESTAMP_FINEST,
                    VARCHAR, OTHER, DISTINCT, ARRAY, OBJECT -> t;
        } : t;
    }

    /** Whether a table keeps a column of {@code t} as its text, which is read back as what it is. */
    static boolean asItsText(SqlDdl.ColumnType t) {
        return t instanceof SqlDdl.ColumnType.Plain p && p.kind() == SqlDdl.ColumnType.Kind.JSON;
    }

    @Override
    public NameQuoting.Catalog catalog() {
        return catalog;
    }

    @Override
    public String asking(int n, SqlQuery number) {
        return "SET VARIABLE " + DuckDb.asked(n) + " = (" + dialect.renderStatement(number).sql() + ")";
    }

    /** {@inheritDoc} A batch adds a file to each table it changes, and one more that says which rows it took out: DuckDB
     *  leaves a table alone until twenty have gathered. */
    @Override
    public String joining(SqlDdl.CreateTable table) {
        return "SELECT * FROM iceberg_rewrite_data_files(" + literal(named(table)) + ", min_input_files => 20)";
    }

    @Override
    public SqlDdl.CreateTable keeping(SqlDdl.CreateTable table, Set<String> finest) {
        return new SqlDdl.CreateTable(table.schema(), table.table(), table.quoting().within(catalog), table.columns(),
                table.temporary(), table.ifNotExists());
    }

    @Override
    public String defaultSchema() {
        return catalog.schema();
    }

    /** {@inheritDoc} The second version of the format, which every catalog and engine reads. It keeps no key and no
     *  check. */
    @Override
    public String whereMissing(SqlDdl what) {
        return what instanceof SqlDdl.CreateTable t ? "CREATE TABLE IF NOT EXISTS " + named(t) + "(" + columns(t)
                + ") WITH ('format-version' = '2');" : super.whereMissing(what);
    }

    /** {@inheritDoc} {@code table} itself is made before that, by {@link #whereMissing}. */
    @Override
    public List<String> making(SqlDdl.CreateTable table, SqlDdl.CreateTable model, @Nullable OpenRows open) {
        return List.of(modelled(model));
    }

    @Override
    public String modelled(SqlDdl.CreateTable model) {
        return "CREATE OR REPLACE TEMPORARY TABLE " + named(model) + "(" + columns(model) + ");";
    }

    private String columns(SqlDdl.CreateTable table) {
        return table.columns().stream().map(c -> typed(c) + (c.primaryKey() || c.notNull() ? " NOT NULL" : "")).collect(
                Collectors.joining(", "));
    }

    @Override
    String typed(SqlDdl.Column c) {
        return super.typed(new SqlDdl.Column(c.name(), c.declaredQuoted(), asKept(c.type()), c.notNull(), c.primaryKey()));
    }

    @Override
    String kept(SqlDdl.ColumnType type) {
        return dialect.ddlType(asKept(type));
    }

    /** What a question that is asked of a table only where that is there is held in, for the statement after to ask. */
    private static final String ASKS = "legend_lite_asks";

    @Override
    public List<RenderedStatement> whereThere(SqlDdl.CreateTable table, RenderedStatement asks) {
        return List.of(plain("SET VARIABLE " + ASKS + " = CASE WHEN " + isThere(table) + " THEN " + literal(asks.sql())
                + " ELSE 'SELECT NULL' END"), new RenderedStatement("FROM query(getvariable('" + ASKS + "'))", List.of(),
                        List.of(), asks.sites(), null, null));
    }

    @Override
    String isThere(SqlDdl.CreateTable table) {
        return isListed(literal(catalog.name()), literal(table.schema() == null ? catalog.schema() : table.schema()), table);
    }

    /** {@inheritDoc} Its list of every database's columns has none of a catalog's table that no statement has read yet. The
     *  key is the ingest's record's to say. */
    @Override
    String columnsOf(SqlDdl.CreateTable table) {
        return "SELECT lower(column_name) AS name, column_type AS type, '' AS keyed, row_number() OVER () AS place FROM (DESCRIBE "
                + named(table) + ")";
    }
}
