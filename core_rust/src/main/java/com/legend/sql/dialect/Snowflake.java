// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlType;

import java.util.List;

/**
 * The Snowflake EXECUTION dialect -- since 2026-11-04 the Rust library's (docs/rust-port/PHASE1.md §4 step 6; rust/lite-dialect
 * src/snowflake.rs): every method is the Rust dialect's ({@link RustDialects#dialect}), which renders every input of the
 * golden oracles -- every function and aggregate arm it decides among them, rendered by this class's Java
 * (rust/oracles/mir/dialect-arms.jsonl.zst) -- exactly as this class's Java did. A statement's fresh names start from 0 at each render (the user's ruling, 2026-11-03). The class keeps its
 * name for those who make one ({@code new Snowflake()}), and their refusals name it.
 */
public class Snowflake extends AnsiSqlRenderer {

    private static final String NAME = "Snowflake";

    private final SqlDialect rust = RustDialects.provider().dialect(NAME);

    @Override
    SqlDialect delegate() {
        return rust;
    }

    // ---- what main's un-shadowed SnowflakeLoneStatements.keptBy asks of this class (main's e1ec68ff6f; stage R, T4):
    // the library's answers. The statement that goes alone is decided and written by the library (renderAlone, the
    // seam's query.renderAlone); main's predicate is run by its own test alone (SnowflakeLoneStatementsTest), over the
    // library's tree after the passes.

    /** A table's name as a query reads it (main's protected member; the seam's {@code tableName}). */
    protected String tableName(String name, com.legend.sql.NameQuoting quoting) {
        return RustDialects.provider().tableName(NAME, name, quoting);
    }

    /** A column's name as a query reads it (main's protected member; the seam's {@code snowflake.columnName}). */
    protected String columnName(com.legend.sql.SqlExpr.Column c) {
        return RustDialects.provider().snowflakeColumnName(c);
    }

    /** Whether a date-time's text is one this dialect writes with its format (main's package-private static). */
    static boolean plainDateTime(String iso) {
        return RustDialects.provider().snowflakePlain(true, iso);
    }

    /** Whether a date's text is one this dialect writes with its format (main's package-private static). */
    static boolean plainDate(String iso) {
        return RustDialects.provider().snowflakePlain(false, iso);
    }

    // ---- THE MEMBERS MAIN'S CLASS OVERRIDES SINCE e1ec68ff6f THAT THE RUST LIBRARY HAS NOT (stage R, step R2; the
    // owner's rulings 71 and 72): each a placed refusal under the swap, on exactly the pairs main overrides

    /** How this database lands a batch in tables that keep their history. REFUSED UNDER THE SWAP, placed (area {@code landing}, the owner's ruling 71; stage R): main's
     *  class overrides it since e1ec68ff6f and the Rust library has none. */
    @Override
    public BatchLanding batchLanding() {
        throw refusedUnderTheSwap("Snowflake.batchLanding()", com.legend.ffi.LiteSwapRefusal.Area.LANDING);
    }

    /** {@link #batchLanding} in Iceberg tables. REFUSED UNDER THE SWAP, placed (area {@code landing}, the owner's ruling 71; stage R): main's
     *  class overrides it since e1ec68ff6f and the Rust library has none. */
    @Override
    public BatchLanding icebergLanding() {
        throw refusedUnderTheSwap("Snowflake.icebergLanding()", com.legend.ffi.LiteSwapRefusal.Area.LANDING);
    }

    /** How this database keeps the views and functions lite deploys on it. REFUSED UNDER THE SWAP, placed (area {@code deployed-views}, the owner's ruling 71; stage R): main's
     *  class overrides it since e1ec68ff6f and the Rust library has none. */
    @Override
    public DeployedViews deployedViews() {
        throw refusedUnderTheSwap("Snowflake.deployedViews()", com.legend.ffi.LiteSwapRefusal.Area.DEPLOYED_VIEWS);
    }

    /** This dialect for a statement that is a deployed function's body. REFUSED UNDER THE SWAP, placed (area {@code deployed-views}, the owner's ruling 71; stage R): main's
     *  class overrides it since e1ec68ff6f and the Rust library has none. */
    @Override
    public SqlDialect ofAFunction() {
        throw refusedUnderTheSwap("Snowflake.ofAFunction()", com.legend.ffi.LiteSwapRefusal.Area.DEPLOYED_VIEWS);
    }

    /** What right each account needs on this database. REFUSED UNDER THE SWAP, placed (area {@code account-rights}, the owner's ruling 72; stage R): main's
     *  class overrides it since e1ec68ff6f and the Rust library has none. */
    @Override
    public AccountRights accountRights() {
        throw refusedUnderTheSwap("Snowflake.accountRights()", com.legend.ffi.LiteSwapRefusal.Area.ACCOUNT_RIGHTS);
    }

    /** A query rendered again with each value it takes named once, for a host plan. REFUSED UNDER THE SWAP, placed (area {@code named-rendering}, the owner's ruling 72; stage R): main's
     *  class overrides it since e1ec68ff6f and the Rust library has none. */
    @Override
    public RenderedStatement renderNamed(SqlQuery query) {
        throw refusedUnderTheSwap("Snowflake.renderNamed(SqlQuery)", com.legend.ffi.LiteSwapRefusal.Area.NAMED_RENDERING);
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
