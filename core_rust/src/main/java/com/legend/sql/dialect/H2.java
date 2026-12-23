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
 * The H2 EXECUTION dialect -- since 2026-11-03 the Rust library's (docs/rust-port/PHASE1.md §4 step 4; rust/lite-dialect
 * src/h2.rs): every method is the Rust dialect's ({@link RustDialects#dialect}), which renders every H2 input of the
 * golden oracles exactly as this class's Java did. Its contract is unchanged: EXECUTABLE SQL for lite's ONE H2, 2.5.252
 * (since `main`'s 2026-11-05: the {@code H2Modern} profile, chosen by the connected server's version, went with the
 * 2.1.214 jar, register S141; merged into the port 2026-11-10), every spelling probed against the real jar, anything H2
 * cannot express a loud wall. The class keeps its name for those who make one ({@code new H2()}).
 */
public class H2 extends AnsiSqlRenderer {

    /** THE PRODUCT'S H2 SETTINGS (the audit's J22, RULED by the user 2026-11-17): H2's own defaults, declared
     *  ({@code MODE=REGULAR}, {@code DEFAULT_NULL_ORDERING=LOW}: what a bare 2.5.252 database answers, measured). A
     *  database's settings are its connection's data (main's one-edition program, L6, 2026-12-03; #161 carries them as
     *  {@code model.ConnectionData}); legend-engine's are the data its door's H2 is made with,
     *  {@code edge.PureText.dialect}. Main's constant, taken by the port at stage D (2026-12-07, the owner's ruling 54:
     *  the Rust upstream style is deleted and H2's settings are connection data). */
    public static final List<Setting> PRODUCT_SETTINGS = List.of(new Setting("MODE", "REGULAR"),
            new Setting("DEFAULT_NULL_ORDERING", "LOW"));

    /** H2's session statement, the engine's non-keywords set on every connection (main's public constant): the
     *  library's product H2's {@code sessionSetup} (rust/lite-dialect src/h2.rs), unmodifiable as main's is. */
    public static final List<String> SESSION_SETUP = List.copyOf(RustDialects.provider().dialect("H2")
            .sessionSetup());

    /** H2 2.5.252's own keywords that the engine's list leaves bare (main's package-private constant, which
     *  {@code H2KeywordsTest} reads): the library's set (src/h2.rs {@code FREED_BY_THE_ENGINE}). */
    static final java.util.Set<String> FREED_BY_THE_ENGINE = RustDialects.provider().h2FreedByTheEngine();

    /** {@code required} with the statement answering each of them the database does NOT have (main's public static
     *  method; the owner's ruling 65: a public member a caller links against is the shadow's to carry): the library's
     *  (src/h2.rs {@code database_settings}). */
    public static DatabaseSettings settings(List<Setting> required) {
        return RustDialects.provider().h2Settings(required);
    }

    private final SqlDialect rust;

    /** The product's H2 ({@link #PRODUCT_SETTINGS}). */
    public H2() {
        this(PRODUCT_SETTINGS);
    }

    /** H2 on a database with {@code settings}: the connection's data, which the door that admits the query states
     *  (main's P8 of the one-edition proof, 2026-12-02, and L6, 2026-12-03; ruling 54). */
    public H2(List<Setting> settings) {
        this.rust = rustFor(java.util.Objects.requireNonNull(settings, "settings"));
    }

    /** The library's H2 made with {@code settings}, which travel as the seam spec's data ({@code "settings"}, each
     *  {@code [name, value]}: stage D's replay, D2, 2026-12-08, the owner's ruling 54 -- until then a bridge answered
     *  the product's list and legend-engine's by the library's two H2s and refused any other). The product's own list is
     *  the library's product H2, made with none, as the frozen answers key it (config null). The library makes its
     *  {@code databaseSettings} of the list as main's {@code H2.settings(required)} does; an empty list it refuses with
     *  main's sentence, at the first call. */
    private static SqlDialect rustFor(List<Setting> settings) {
        if (settings.equals(PRODUCT_SETTINGS)) {
            return RustDialects.provider().dialect("H2");
        }
        List<List<String>> data = settings.stream().map(s -> List.of(s.name(), s.value())).toList();
        return RustDialects.provider().dialect("H2", () -> java.util.Map.of("settings", data));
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
