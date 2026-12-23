// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlType;

import java.util.List;
import java.util.Map;

/**
 * DuckDB's dialect -- since 2026-11-03 the Rust library's (docs/rust-port/PHASE1.md, the DuckDB switch;
 * rust/lite-dialect): every method is the Rust dialect's ({@link RustDialects#dialect}), which renders every statement
 * of the golden dump exactly as this class's Java did. The class keeps its name for those who make one
 * ({@code new DuckDb()}), and its tables -- {@link #LEXICON}, {@link #CATALOG_TYPES}, {@link #CATALOG_REFUSED} -- as the
 * library answers them.
 */
public class DuckDb extends AnsiSqlRenderer {

    private static final String NAME = "DuckDb";

    /** DuckDB's quote character and the words it will not take unquoted. */
    public static final Lexicon LEXICON = RustDialects.provider().lexicon(NAME);

    /** Every canonical DuckDB type a Database declares, and how, in the library's order. */
    public static final Map<String, CatalogType> CATALOG_TYPES = RustDialects.provider().catalogTypes(NAME);

    /** The canonical DuckDB types a Database refuses, each with its reason. */
    public static final Map<String, String> CATALOG_REFUSED = RustDialects.provider().catalogRefused(NAME);

    private final SqlDialect rust = RustDialects.provider().dialect(NAME);

    /** Whether DuckDB reads a column stored as {@code t} through its stored read ({@link StoredReads}' question). */
    public boolean readsStored(SqlDdl.ColumnType t) {
        return RustDialects.provider().readsStored(NAME, t);
    }

    /** An outer join's ON without the IS NOT NULL tests a comparison beside them already makes (main's protected
     *  {@code DuckDb.joinCondition}, which its same-package test asks directly): the library's answer
     *  (rust/lite-dialect src/duckdb.rs {@code join_condition}), {@code on} itself where the library keeps it. */
    protected com.legend.sql.SqlExpr joinCondition(com.legend.sql.SqlSource.Join.Kind kind,
            com.legend.sql.SqlExpr on) {
        return RustDialects.provider().duckDbJoinCondition(kind, on);
    }

    @Override
    SqlDialect delegate() {
        return rust;
    }

    @Override
    public String render(SqlQuery query) {
        return rust.render(query);
    }

    @Override
    public String renderInline(SqlQuery query) {
        return rust.renderInline(query);
    }

    @Override
    public RenderedStatement renderStatement(SqlQuery query) {
        return rust.renderStatement(query);
    }

    @Override
    public List<String> sessionSetup() {
        return rust.sessionSetup();
    }

    @Override
    public List<String> repeatableSessionSetup() {
        return rust.repeatableSessionSetup();
    }

    @Override
    public com.legend.sql.SqlExpr.FloatLit.Kind floatLiteralKind() {
        return rust.floatLiteralKind();
    }

    @Override
    public int timestampColumnDigits() {
        return rust.timestampColumnDigits();
    }

    @Override
    public int finestTimestampDigits() {
        return rust.finestTimestampDigits();
    }

    @Override
    public @Nullable RaiseReadBack raiseReadBack() {
        return rust.raiseReadBack();
    }

    @Override
    public @Nullable DatabaseSettings databaseSettings() {
        return rust.databaseSettings();
    }

    @Override
    public com.legend.sql.SqlSource deliver(DataPayload payload) {
        return rust.deliver(payload);
    }

    @Override
    public String physicalName(String name) {
        return rust.physicalName(name);
    }

    @Override
    public String storedName(String name, boolean declaredQuoted) {
        return rust.storedName(name, declaredQuoted);
    }

    @Override
    public boolean writesEachReadOfAWithAgain() {
        return rust.writesEachReadOfAWithAgain();
    }

    @Override
    public boolean stagesSharedRelations() {
        return rust.stagesSharedRelations();
    }

    @Override
    public CsvLoad csvLoad(SqlDml.LoadCsv load) {
        return rust.csvLoad(load);
    }

    @Override
    public @Nullable Savepoint failureSavepoint() {
        return rust.failureSavepoint();
    }

    @Override
    public int statementCharacterBudget() {
        return rust.statementCharacterBudget();
    }

    @Override
    public int unionMemberBudget() {
        return rust.unionMemberBudget();
    }

    @Override
    public boolean relational() {
        return rust.relational();
    }

    @Override
    public boolean inProcess() {
        return rust.inProcess();
    }

    @Override
    public boolean dropsStagedTablesWithTheirTransaction() {
        return rust.dropsStagedTablesWithTheirTransaction();
    }

    @Override
    public String wireTypeName(@Nullable String driverTypeName) {
        return rust.wireTypeName(driverTypeName);
    }

    @Override
    public @Nullable String typingWireName(@Nullable String driverTypeName) {
        return rust.typingWireName(driverTypeName);
    }

    @Override
    public boolean deliversOwn(SqlType label, String wire) {
        return rust.deliversOwn(label, wire);
    }

    @Override
    public KeysSnapshot keysSnapshot() {
        return rust.keysSnapshot();
    }

    @Override
    public @Nullable Integer resultColumnLimit() {
        return rust.resultColumnLimit();
    }

    @Override
    public boolean needsStaticPivot() {
        return rust.needsStaticPivot();
    }

    @Override
    public @Nullable String inMemoryPath() {
        return rust.inMemoryPath();
    }

    @Override
    public HostOperations hostOperations() {
        return rust.hostOperations();
    }

    @Override
    public String script(List<String> statements) {
        return rust.script(statements);
    }

    @Override
    public @Nullable String scriptAbort() {
        return rust.scriptAbort();
    }

    @Override
    public String render(SqlDdl ddl) {
        return rust.render(ddl);
    }

    @Override
    public String render(SqlDml dml) {
        return rust.render(dml);
    }

    @Override
    public RenderedStatement renderStatement(SqlDml dml) {
        return rust.renderStatement(dml);
    }

    @Override
    public String insertColumnName(String name, boolean declaredQuoted) {
        return rust.insertColumnName(name, declaredQuoted);
    }

    @Override
    public CatalogType catalogType(CatalogModel.Column column) {
        return rust.catalogType(column);
    }

    @Override
    public String catalogColumnsQuery(String schema, String table) {
        return rust.catalogColumnsQuery(schema, table);
    }

    @Override
    public boolean bareNameReaches(String catalogName) {
        return rust.bareNameReaches(catalogName);
    }

    @Override
    public String copySelectList(List<CatalogModel.Conversion> conversions) {
        return rust.copySelectList(conversions);
    }
}
