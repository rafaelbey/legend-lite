// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.database.Databases;
import com.legend.error.NotImplementedException;
import com.legend.ffi.LiteSwapRefusal;
import com.legend.ffi.LiteSwapRefused;
import com.legend.executionplan.SeamMirJson;
import com.legend.json.Json;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TargetFacts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE SQL LAYER'S SHADOWS AT MAIN e1ec68ff6f (stage R, step R2), on a target of its own so that it builds whatever
 * the state of the other tests' library, the layer first on its class path: main's two new facts ({@code hasErf},
 * {@code landingSessionSetup}) answered by the Rust library for each of the twelve; THE PLACED REFUSALS of the SQL
 * selection (the owner's rulings 71 and 72: {@code deephaven}, {@code landing}, {@code deployed-views},
 * {@code account-rights}, {@code deployed-read}, {@code named-rendering}) arriving in the class of their area (ruling
 * 73: {@link LiteSwapRefused} or main's own {@link NotImplementedException}) with the census token, on exactly the (dialect, member) pairs main overrides --
 * every other pair still main's default; and the LOUD TEMPORARIES that step R3's replay ends, each an error that names
 * what is missing.
 */
class SqlResyncShadowTest {

    private static final List<OutputCol> COLUMNS = List.of(new OutputCol("n", SqlType.Scalar.BIGINT, true));

    private static SqlQuery from(SqlSource source) {
        return new SqlSelect(List.of(new SqlSelect.Projection(SqlExpr.Column.of("t0", COLUMNS, "n"), "v", null)),
                false, source, null, List.of(), null, null, List.of(), null, null, List.of());
    }

    private static SqlQuery overATable() {
        return from(new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE));
    }

    private static Map<String, SqlDialect> twelve() {
        Map<String, SqlDialect> d = new LinkedHashMap<>();
        d.put("BigQuery", new BigQuery());
        d.put("ClickHouse", new ClickHouse());
        d.put("Databricks", new Databricks());
        d.put("DuckDb", new DuckDb());
        d.put("H2", new H2());
        d.put("MariaDb", new MariaDb());
        d.put("MongoDb", new MongoDb());
        d.put("MySql", new MySql());
        d.put("Postgres", new Postgres());
        d.put("SQLite", new SQLite());
        d.put("Snowflake", new Snowflake());
        d.put("Trino", new Trino());
        return d;
    }

    /** The class each area's refusal is thrown in (ruling 73): landing the JDK's UnsupportedOperationException (none of
     *  the four types {@code HistoryPlanner.viewAsks} turns into a value, and a {@code RuntimeException} the doors
     *  still answer with its words); deployed-views {@link LiteSwapRefused}, an {@code Error} (a {@code catch
     *  (RuntimeException)} of main's stands on its paths); the others main's own {@link NotImplementedException}. */
    private static final Map<String, Class<? extends Throwable>> THROWN_AS = Map.of(
            "landing", UnsupportedOperationException.class, "deployed-views", LiteSwapRefused.class);

    private static Class<? extends Throwable> thrownAs(String area) {
        return THROWN_AS.getOrDefault(area, NotImplementedException.class);
    }

    /** The one wording (stageR/helpers2/COMMON.md), its census token byte-exact, thrown in its area's class. */
    private static Throwable refused(String area, int ruling, Executable asked, String about) {
        Class<? extends Throwable> as = thrownAs(area);
        Throwable e = assertThrows(as, asked, about);
        String m = String.valueOf(e.getMessage());
        assertTrue(m.contains(" is not in the Rust SQL layer yet: refused under the swap [" + area
                + "] (--//core_rust:swap; ruling " + ruling + "); main's Java answers it with the flag unset"),
                about + ": " + m);
        return e;
    }

    @Test
    void theAreasWithACatchOnTheirPathsAreThrownPastIt() {
        for (LiteSwapRefusal.Area area : LiteSwapRefusal.Area.values()) {
            assertEquals(thrownAs(area.token()), area.thrown().as(), area.token());
            assertEquals(thrownAs(area.token()) == LiteSwapRefused.class, area.pastEveryCatch(), area.token());
            Throwable e = assertThrows(Throwable.class, () -> {
                throw LiteSwapRefusal.of("x", area);
            });
            assertEquals(thrownAs(area.token()), e.getClass());
            // what the Rust reader refuses crosses the seam into the same class
            Throwable crossed = assertThrows(Throwable.class, () -> {
                RuntimeException placed = LiteSwapRefusal.crossing(e.getMessage());
                throw placed == null ? new AssertionError("no token") : placed;
            });
            assertEquals(e.getClass(), crossed.getClass(), area.token());
            assertEquals(e.getMessage(), crossed.getMessage());
        }
        assertEquals(null, LiteSwapRefusal.crossing("an ordinary refusal"));
        // an Error: neither of the catches main's droppers use takes it
        assertFalse(RuntimeException.class.isAssignableFrom(LiteSwapRefused.class));
        assertTrue(Error.class.isAssignableFrom(LiteSwapRefused.class));
        // landing's class: none of the four types HistoryPlanner.viewAsks (:899) catches and answers null for
        for (Class<?> taken : List.of(com.legend.error.LegendCompileException.class, NotImplementedException.class,
                IllegalArgumentException.class, IllegalStateException.class)) {
            assertFalse(taken.isAssignableFrom(UnsupportedOperationException.class), taken.getName());
        }
    }

    // ---- the two facts main added

    @Test
    void hasErfIsMainsForEachOfTheTwelveAndFactsComposesIt() {
        Set<String> write = Set.of("ClickHouse", "Postgres", "Trino");
        twelve().forEach((name, dialect) -> {
            assertEquals(write.contains(name), dialect.hasErf(), name);
            // main's default, left as it is on every shadow: what the planner tells the lowering
            assertEquals(new TargetFacts(dialect.floatLiteralKind(), write.contains(name)), dialect.facts(), name);
        });
    }

    @Test
    void landingSessionSetupIsPostgressTwoStatementsAndNoneElsewhere() {
        twelve().forEach((name, dialect) -> assertEquals(name.equals("Postgres")
                ? List.of("SET DateStyle='ISO'", "SET extra_float_digits=3") : List.of(),
                dialect.landingSessionSetup(), name));
    }

    // ---- deephaven

    @Test
    void mainsDeephavenIsRefusedWhereItIsMade() {
        refused("deephaven", 71, Deephaven::new, "new Deephaven()");
        refused("deephaven", 71, () -> Databases.dialect(DatabaseType.Deephaven), "Databases.dialect(Deephaven)");
        NotImplementedException e = assertThrows(NotImplementedException.class, Deephaven::new);
        assertTrue(e.getMessage().startsWith("the dialect com.legend.sql.dialect.Deephaven, which main's Java renderer"
                + " base renders"), e.getMessage());
        // every other database type is answered or refused as main answers or refuses it: none by this refusal
        for (DatabaseType type : DatabaseType.values()) {
            if (type == DatabaseType.Deephaven) {
                continue;
            }
            try {
                Databases.dialect(type);
            } catch (NotImplementedException mains) {
                assertFalse(String.valueOf(mains.getMessage()).contains("refused under the swap"), type.toString());
            }
        }
    }

    @Test
    void aTableTheSessionHoldsIsRefusedByTheLibrarysReader() {
        SqlQuery held = from(new SqlSource.Held("i", "t0", COLUMNS));
        refused("deephaven", 71, () -> new DuckDb().render(held), "render(held)");
        refused("deephaven", 71, () -> new Postgres().renderStatement(held), "renderStatement(held)");
    }

    // ---- the members main overrides: refused on exactly those pairs, main's default elsewhere

    private record Member(String name, String area, int ruling, Set<String> overriddenBy,
            Function<SqlDialect, Object> ask, Function<SqlDialect, Object> mainsDefault) {
    }

    private static List<Member> members() {
        SqlQuery query = overATable();
        SqlDml write = new SqlDml.DeleteAll(null, "t", NameQuoting.BARE);
        Function<SqlDialect, Object> none = d -> null;
        return List.of(
                new Member("batchLanding()", "landing", 71,
                        Set.of("BigQuery", "Databricks", "DuckDb", "Postgres", "Snowflake"),
                        SqlDialect::batchLanding, none),
                new Member("icebergLanding()", "landing", 71, Set.of("Snowflake"), SqlDialect::icebergLanding, none),
                new Member("landingInACatalog()", "landing", 71, Set.of("DuckDb"), SqlDialect::landingInACatalog,
                        none),
                new Member("signsIn(..)", "landing", 71, Set.of("DuckDb"), d -> d.signsIn("lake", "uri", "w"), none),
                new Member("deployedViews()", "deployed-views", 71, Set.of("DuckDb", "Postgres", "Snowflake"),
                        SqlDialect::deployedViews, none),
                new Member("ofAFunction()", "deployed-views", 71, Set.of("DuckDb", "Postgres", "Snowflake"),
                        SqlDialect::ofAFunction, d -> d),
                new Member("hasAccounts()", "account-rights", 72, Set.of("DuckDb"), SqlDialect::hasAccounts,
                        d -> true),
                new Member("accountRights()", "account-rights", 72, Set.of("Postgres", "Snowflake"),
                        SqlDialect::accountRights, none),
                new Member("renderNamed(SqlQuery)", "named-rendering", 72, Set.of("DuckDb", "Postgres", "Snowflake"),
                        d -> d.renderNamed(query), none),
                new Member("renderNamed(SqlDml)", "named-rendering", 72, Set.of("DuckDb"),
                        d -> d.renderNamed(write), none),
                // Deephaven's three facts (no shadow of the twelve overrides one): main's default on every dialect
                new Member("keepsRelationLets()", "deephaven", 71, Set.of(), SqlDialect::keepsRelationLets,
                        d -> false),
                new Member("tablesMadeAtStartup()", "deephaven", 71, Set.of(), SqlDialect::tablesMadeAtStartup,
                        d -> false),
                new Member("writesTableOperations()", "deephaven", 71, Set.of(), SqlDialect::writesTableOperations,
                        d -> false));
    }

    @Test
    void eachPairMainOverridesIsRefusedAndEveryOtherPairIsMainsDefault() {
        int refusedPairs = 0;
        int defaults = 0;
        for (Member member : members()) {
            for (Map.Entry<String, SqlDialect> d : twelve().entrySet()) {
                String about = d.getKey() + "." + member.name();
                SqlDialect dialect = d.getValue();
                if (member.overriddenBy().contains(d.getKey())) {
                    Throwable e = refused(member.area(), member.ruling(), () -> member.ask().apply(dialect), about);
                    assertTrue(String.valueOf(e.getMessage()).startsWith(d.getKey() + "."), about + ": " + e.getMessage());
                    refusedPairs++;
                } else {
                    Object mains = member.mainsDefault().apply(dialect);
                    Object answered = member.ask().apply(dialect);
                    if (mains == dialect) {
                        assertSame(mains, answered, about);
                    } else {
                        assertEquals(mains, answered, about);
                    }
                    defaults++;
                }
            }
        }
        // 5 + 1 + 1 + 1 + 3 + 3 + 1 + 2 + 3 + 1 (+ 0 + 0 + 0) pairs of main's, of 13 members over 12 dialects: with
        // facts() above, the fourteen defaults of e1ec68ff6f the shadows' base and RustDialect write out (no default of
        // the interface answers through the swap: //core_rust:sql_entry_points_test holds the declarations)
        assertEquals(21, refusedPairs);
        assertEquals(13 * 12 - 21, defaults);
        // the brief's own example, spelled out
        assertNull(new H2(List.of()).batchLanding());
        assertNull(new H2().deployedViews());
    }

    // ---- deployed views: what is outside a constructor

    @Test
    void theDeployedViewsQuestionAndTheirKeptTextsAreRefused() {
        SqlQuery body = overATable();
        refused("deployed-views", 71, () -> AnsiSqlRenderer.asksItsReader(body), "AnsiSqlRenderer.asksItsReader");
        SqlDdl.CreateView view = new SqlDdl.CreateView("s", "v", List.of("v"), "c", body, List.of());
        refused("deployed-views", 71,
                () -> DeployedViews.askingTheirReader(List.of(new DeployedViews.Made("p", view, false))),
                "DeployedViews.askingTheirReader");
        // none made, none asked: main's own code, which meets no refused member
        assertEquals(List.of(), DeployedViews.askingTheirReader(List.of()));
        // a kept text through render(SqlDdl): the seam's writer refuses it before the library is asked
        SqlDdl.CreateFunction function = new SqlDdl.CreateFunction("s", "f", List.of(), List.of(), "c", body,
                List.of());
        for (SqlDialect dialect : twelve().values()) {
            refused("deployed-views", 71, () -> dialect.render(view), "render(CreateView)");
            refused("deployed-views", 71, () -> dialect.render(function), "render(CreateFunction)");
        }
        refused("deployed-views", 71, () -> SeamMirJson.ddl(view), "SeamMirJson.ddl(CreateView)");
    }

    // ---- deployed read

    @Test
    void aReadOfADeployedSourceIsRefusedByTheLibrarysReader() {
        SqlQuery deployed = from(new SqlSource.Deployed("a::P.ap", "a::D", "s", "v", false, List.of(), "t0", COLUMNS));
        for (Map.Entry<String, SqlDialect> d : twelve().entrySet()) {
            SqlDialect dialect = d.getValue();
            refused("deployed-read", 72, () -> dialect.render(deployed), d.getKey() + ".render");
            refused("deployed-read", 72, () -> dialect.renderInline(deployed), d.getKey() + ".renderInline");
            refused("deployed-read", 72, () -> dialect.renderStatement(deployed), d.getKey() + ".renderStatement");
        }
    }

    // ---- the loud temporaries (step R3's replay ends each)

    private static void notReplayed(Class<? extends RuntimeException> type, String what, Executable asked) {
        RuntimeException e = assertThrows(type, asked, what);
        assertEquals(what + " is not replayed yet (stage R, R3)", e.getMessage());
    }

    /** main's {@code renderAlone} of e1ec68ff6f (stage R, T4; the owner's ruling 72: ported): the library's answer for
     *  each of the twelve -- Snowflake's the statement written to go alone, its request's one setting beside it, where
     *  nothing keeps it; every other dialect's, and a Snowflake statement kept, the statement of a run. */
    @Test
    void aStatementThatGoesAloneIsTheLibrarysForEachOfTheTwelve() {
        List<OutputCol> day = List.of(new OutputCol("DAY", SqlType.Scalar.DATE, true, OutputCol.Origin.PHYSICAL));
        SqlSource trades = new SqlSource.Table("TRADES", "t0", day, false, Map.of(), NameQuoting.BARE);
        Function<SqlExpr, SqlQuery> where = condition -> new SqlSelect(List.of(new SqlSelect.Projection(
                new SqlExpr.IntLit(1), "one", new OutputCol("one", SqlType.Scalar.BIGINT, false))), false, trades,
                condition, List.of(), null, null, List.of(), null, null, List.of());
        SqlExpr column = SqlExpr.Column.of("t0", day, "DAY");
        SqlQuery goes = where.apply(SqlExpr.Call.of(com.legend.sql.SqlFn.EQUAL, column,
                new SqlExpr.DateLit("2026-12-10")));
        SqlQuery kept = where.apply(SqlExpr.Call.of(com.legend.sql.SqlFn.EQUAL, column,
                new SqlExpr.StringLit("2026-12-10")));
        twelve().forEach((name, dialect) -> {
            RenderedStatement alone = dialect.renderAlone(goes);
            if (name.equals("Snowflake")) {
                assertEquals(Map.of("TIMEZONE", "UTC"), alone.alone(), name);
                assertTrue(alone.sql().contains("= TO_DATE('2026-12-10', 'YYYY-MM-DD')"), alone.sql());
                assertTrue(dialect.renderStatement(goes).sql().contains("= DATE '2026-12-10'"), name);
                assertTrue(dialect.renderInline(goes).contains("= DATE '2026-12-10'"), name);
            } else {
                assertNull(alone.alone(), name);
                assertEquals(dialect.renderStatement(goes), alone, name);
            }
            assertNull(alone.named(), name);
            RenderedStatement asItWas = dialect.renderAlone(kept);
            assertNull(asItWas.alone(), name);
            assertEquals(dialect.renderStatement(kept), asItWas, name);
        });
    }

    /** Main's components of e1ec68ff6f on the output seam (stage R, T5): a placeholder's binding carries its
     *  parameter's declared kind ({@code Binding.One.declared}; null where it has none), a raise site what its
     *  operands are among and the database's codes (empty: the library writes neither yet), a statement no name. */
    @Test
    void theOutputSeamFillsTheComponentsOfMainsTip() {
        java.util.function.BiFunction<SqlExpr, String, SqlQuery> select = (value, label) -> new SqlSelect(List.of(
                new SqlSelect.Projection(value, label, new OutputCol(label, SqlType.Scalar.BIGINT, true))), false,
                new SqlSource.Dual(), null, List.of(), null, null, List.of(), null, null, List.of());
        SqlExpr declared = new SqlExpr.PlanParam("n", SqlExpr.PlanParam.ValueType.OTHER, false,
                new com.legend.sql.TypeFact.Unknown(), com.legend.sql.DeclaredKind.NUMBER);
        SqlExpr typed = new SqlExpr.PlanParam("m", SqlExpr.PlanParam.ValueType.OTHER, false,
                new com.legend.sql.TypeFact.Typed(SqlType.Scalar.BIGINT, false), null);
        SqlDialect duck = new DuckDb();
        RenderedStatement one = duck.renderStatement(select.apply(declared, "x"));
        assertEquals(new RenderedStatement.Binding.One("DECIMAL", null, com.legend.sql.DeclaredKind.NUMBER),
                one.binds().getFirst().binding());
        RenderedStatement other = duck.renderStatement(select.apply(typed, "x"));
        assertEquals(new RenderedStatement.Binding.One("BIGINT", null, null), other.binds().getFirst().binding());
        assertNull(one.alone());
        assertNull(one.named());
        // a raise's site: its operands, nothing they are among, no code of the database's
        SqlQuery raising = select.apply(SqlExpr.Call.of(com.legend.sql.SqlFn.ERROR, new SqlExpr.RaiseText(
                RaiseKind.DIVIDE_BY_ZERO, List.of())), "x");
        RaiseSite site = duck.renderStatement(raising).sites().getFirst();
        assertEquals(new RaiseSite(1, RaiseKind.DIVIDE_BY_ZERO, List.of(), Map.of(), List.of()), site);
    }

    /** Main's seven host operations of e1ec68ff6f are the library's statements (stage R, step R3: they were loud
     *  temporaries of step R2): DuckDB's, each as main's {@code DuckDbHostOperations} writes it (the texts below are
     *  main's own, read from its source at the tip); a database with no host operations refuses each by its name. */
    @Test
    void theSevenHostOperationsOfMainsTipAreTheLibrarys() {
        HostOperations host = new DuckDb().hostOperations();
        HostOperation.Name t = HostOperation.Name.of("t");
        HostOperation.Source.Relation from = new HostOperation.Source.Relation(HostOperation.Name.of("l"));
        List<HostOperation.Column> columns = List.of(new HostOperation.Column("k", "k"),
                new HostOperation.Column("v", "w"));
        HostOperation.Milestones milestones = new HostOperation.Milestones("d", "i", "o", 999999999L);
        String latest = "(SELECT *, row_number() OVER (PARTITION BY \"k\" ORDER BY rowid DESC) AS \"__latest\" FROM"
                + " \"l\")";
        String insert = "INSERT OR REPLACE INTO \"t\" (k, v, d, i, o) SELECT \"k\", \"w\", sha256(CAST(ROW(\"k\", \"w\")"
                + " AS VARCHAR)), (SELECT coalesce(max(i), 0) + 1 FROM \"t\"), 999999999 FROM " + latest
                + " WHERE \"__latest\" = 1";
        String inPartitions = "EXISTS (SELECT 1 FROM \"l\" AS \"p\" WHERE \"t\".p IS NOT DISTINCT FROM \"p\".\"p\")";

        assertEquals(List.of("DELETE FROM \"t\""),
                host.statements(new HostOperation.Clear(t, new HostOperation.Whole(List.of()), from)));
        assertEquals(List.of("DELETE FROM \"t\" WHERE " + inPartitions),
                host.statements(new HostOperation.Clear(t, new HostOperation.Whole(List.of("p")), from)));
        // an upsert: alone; with a delete indicator; of a whole set; of a partition's whole set with an indicator
        assertEquals(List.of(insert),
                host.statements(new HostOperation.Upsert(t, columns, List.of("k"), from, milestones, null, null)));
        HostOperation.DeleteWhen delete = new HostOperation.DeleteWhen("f", List.of("D", "it's"));
        String marked = "CAST(\"f\" AS VARCHAR) IN ('D', 'it''s')";
        String markedL = "CAST(\"l\".\"f\" AS VARCHAR) IN ('D', 'it''s')";
        assertEquals(List.of(insert + " AND NOT coalesce(" + marked + ", false)",
                "DELETE FROM \"t\" WHERE EXISTS (SELECT 1 FROM " + latest + " AS \"l\" WHERE \"l\".\"__latest\" = 1 AND "
                        + markedL + " AND \"t\".k = \"l\".\"k\")"),
                host.statements(new HostOperation.Upsert(t, columns, List.of("k"), from, milestones, delete, null)));
        assertEquals(List.of(insert, "DELETE FROM \"t\" WHERE NOT EXISTS (SELECT 1 FROM " + latest
                + " AS \"l\" WHERE \"l\".\"__latest\" = 1 AND \"t\".k = \"l\".\"k\")"),
                host.statements(new HostOperation.Upsert(t, columns, List.of("k"), from, milestones, null,
                        new HostOperation.Whole(List.of()))));
        assertEquals(List.of(insert + " AND NOT coalesce(" + marked + ", false)",
                "DELETE FROM \"t\" WHERE " + inPartitions + " AND NOT EXISTS (SELECT 1 FROM " + latest
                        + " AS \"l\" WHERE \"l\".\"__latest\" = 1 AND NOT coalesce(" + markedL
                        + ", false) AND \"t\".k = \"l\".\"k\")"),
                host.statements(new HostOperation.Upsert(t, columns, List.of("k"), from, milestones, delete,
                        new HostOperation.Whole(List.of("p")))));
        assertEquals(List.of("DELETE FROM \"t\" WHERE rowid < (SELECT rowid FROM \"t\" ORDER BY rowid DESC LIMIT 1"
                + " OFFSET 9)"), host.statements(new HostOperation.Bound(t, 10)));
        // a host's own database: the three steps are the ones its own members answer
        assertEquals(host.openDatabase("db"),
                host.statements(new HostOperation.OwnDatabase(HostOperation.OwnDatabase.Step.OPEN, "db")));
        assertEquals(host.useDatabase("db"),
                host.statements(new HostOperation.OwnDatabase(HostOperation.OwnDatabase.Step.USE, "db")));
        assertEquals(host.closeDatabase("db"),
                host.statements(new HostOperation.OwnDatabase(HostOperation.OwnDatabase.Step.CLOSE, "db")));
        assertEquals(List.of("SET disabled_optimizers = 'projection_pullup'"),
                host.statements(new HostOperation.DatabaseSetup()));
        assertEquals(List.of("SELECT count(*) AS n FROM duckdb_settings() WHERE name = 'disabled_optimizers' AND"
                + " list_contains(string_split(value, ','), 'projection_pullup')"),
                host.statements(new HostOperation.DatabaseSetupHeld()));
        assertEquals(List.of("SELECT database_name AS name, type, path, options['endpoint'] AS endpoint FROM"
                + " duckdb_databases()"), host.statements(new HostOperation.AttachedDatabases()));
        // a database whose host operations are not written refuses each by its record's name, as main's does
        HostOperations none = new Postgres().hostOperations();
        for (HostOperation operation : List.of(new HostOperation.Bound(t, 10), new HostOperation.DatabaseSetup(),
                new HostOperation.Clear(t, new HostOperation.Whole(List.of()), from))) {
            RuntimeException e = assertThrows(RuntimeException.class, () -> none.statements(operation));
            assertTrue(String.valueOf(e.getMessage()).contains("a host's " + operation.getClass().getSimpleName()
                    + " on "), e.getMessage());
        }
        // an operation the library had is answered as before
        assertEquals(1, host.statements(new HostOperation.Count(from)).size());
    }

    /** The four keys main's MirJson (and the seam's DDL codec) write since e1ec68ff6f (stage R, step R3; they were
     *  loud temporaries of step R2): a table made only where there is none is the library's statement; a catalog beside
     *  the connection's own database -- a name's quoting {@code in}, a schema's {@code in} -- is built by the landing of
     *  a batch in a catalog alone and refused with it ({@code landing}, ruling 71); a raise's {@code among} reaches
     *  the library's renderer, which does not write it yet (a refusal that names it, the base renderer's to close). */
    @Test
    void theKeysOfMainsTipAreTheLibrarysOrRefusedWithTheLanding() {
        SqlDialect duck = new DuckDb();
        NameQuoting inACatalog = new NameQuoting(false, false, new NameQuoting.Catalog("lake", "main"));
        List<SqlDdl.Column> columns = List.of(new SqlDdl.Column("a", false,
                new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.BIGINT), false, false));

        // a table made only where there is none: written when set, and the statement says it (main's
        // `ct.ifNotExists() ? "if not exists " : ""`; BigQuery's in capitals)
        SqlDdl.CreateTable ifNotExists = new SqlDdl.CreateTable(null, "t", NameQuoting.BARE, columns, false, true);
        SqlDdl.CreateTable plain = new SqlDdl.CreateTable(null, "t", NameQuoting.BARE, columns);
        assertEquals(duck.render(plain).replace("Create Table ", "Create Table if not exists "),
                duck.render(ifNotExists));
        assertTrue(duck.render(ifNotExists).startsWith("Create Table if not exists "), duck.render(ifNotExists));
        assertTrue(new SQLite().render(ifNotExists).startsWith("Create Table if not exists "));
        assertTrue(new BigQuery().render(ifNotExists).startsWith("CREATE TABLE IF NOT EXISTS "));
        SqlDdl.CreateSchema in = new SqlDdl.CreateSchema("s", false, true, new NameQuoting.Catalog("lake", "main"));
        refused("landing", 71, () -> duck.render(in), "render(createSchema in a catalog)");
        // ... and unset they are written as they always were: the same statements as before
        assertEquals("{\"_type\":\"createTable\",\"schema\":null,\"table\":\"t\",\"quoting\":{\"schema\":false,"
                + "\"table\":false},\"columns\":[{\"name\":\"a\",\"declaredQuoted\":false,\"type\":{\"_type\":\"plain\","
                + "\"kind\":\"BIGINT\"},\"notNull\":false,\"primaryKey\":false}],\"temporary\":false}",
                Json.toCompact(SeamMirJson.ddl(plain)));
        assertEquals("{\"_type\":\"createSchema\",\"schema\":\"s\",\"quoted\":false}",
                Json.toCompact(SeamMirJson.ddl(new SqlDdl.CreateSchema("s", false))));
        assertTrue(duck.render(plain).toUpperCase(java.util.Locale.ROOT).contains("CREATE TABLE"));
        assertTrue(duck.render(new SqlDdl.CreateSchema("s", false)).toUpperCase(java.util.Locale.ROOT)
                .contains("CREATE SCHEMA"));
        // the codec reads back what it writes, the new components and a quoting's catalog among them
        for (SqlDdl d : List.of(ifNotExists, in, plain, new SqlDdl.DropTable(null, "t", inACatalog))) {
            assertEquals(d, SeamMirJson.readDdl((Json.Obj) Json.parse(Json.toCompact(SeamMirJson.ddl(d)))));
        }

        // a quoting's catalog (main's MirJson writes it): a table read, a statement's target
        refused("landing", 71, () -> duck.render(from(new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(),
                inACatalog))), "render(a table in a catalog)");
        refused("landing", 71, () -> duck.render(new SqlDdl.DropTable(null, "t", inACatalog)),
                "render(dropTable in a catalog)");
        refused("landing", 71, () -> duck.render(new SqlDml.DeleteAll(null, "t", inACatalog)),
                "render(deleteAll in a catalog)");

        // a raise's texts an operand is among (main's MirJson writes them when there are any)
        SqlExpr among = new SqlExpr.RaiseText(RaiseKind.USER_FAIL, List.of(new SqlExpr.StringLit("x")),
                Map.of(0, List.of("a", "b")));
        SqlQuery raising = new SqlSelect(List.of(new SqlSelect.Projection(among, "v", null)), false,
                new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE), null, List.of(), null,
                null, List.of(), null, null, List.of());
        notReplayed(IllegalArgumentException.class, "raiseText.among", () -> duck.renderStatement(raising));
        // ... and with none the raise is written, as it always was
        SqlQuery without = new SqlSelect(List.of(new SqlSelect.Projection(SqlExpr.Call.of(com.legend.sql.SqlFn.ERROR,
                new SqlExpr.RaiseText(RaiseKind.USER_FAIL, List.of(new SqlExpr.StringLit("x")))), "v", null)), false,
                new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE), null, List.of(), null,
                null, List.of(), null, null, List.of());
        assertFalse(duck.renderStatement(without).sql().isEmpty());
    }

    /** Main's names of e1ec68ff6f (stage R, step R3: five functions, the aggregate EMA, 62 raise kinds) are the
     *  library's: each is read by its name and answered as main's own arm of that dialect answers it. What a pass of
     *  main's writes first (its {@code JsonDateTime}, DuckDB's fold of an ordered window's EMA) is a loud temporary
     *  that names it. */
    @Test
    void theNamesOfMainsTipAreTheLibrarys() {
        java.util.function.Function<SqlExpr, SqlQuery> select = value -> new SqlSelect(List.of(
                new SqlSelect.Projection(value, "v", null)), false, new SqlSource.Dual(), null, List.of(), null, null,
                List.of(), null, null, List.of());
        SqlExpr x = new SqlExpr.FloatLit(0.5);
        com.legend.sql.SqlFn erf = com.legend.sql.SqlFn.ERF;
        // ERF: written by the three that say so (hasErf), a renderer's bug anywhere else (the lowering's formula)
        assertTrue(new Postgres().hasErf() && new ClickHouse().hasErf() && new Trino().hasErf() && !new DuckDb().hasErf());
        assertTrue(new Postgres().render(select.apply(SqlExpr.Call.of(erf, x))).contains("erf("));
        assertTrue(new ClickHouse().render(select.apply(SqlExpr.Call.of(erf, x))).contains("erf(toFloat64("));
        assertTrue(new Trino().render(select.apply(SqlExpr.Call.of(erf, x))).contains("(2 * normal_cdf(0,"
                + " 0.7071067811865475, "));
        IllegalStateException bug = assertThrows(IllegalStateException.class,
                () -> new DuckDb().render(select.apply(SqlExpr.Call.of(erf, x))));
        assertEquals("renderer bug: ERF is expanded before any dialect reads it", bug.getMessage());
        // CLOCK: beside NOW, but on Postgres, whose NOW is when its transaction began
        for (SqlDialect d : twelve().values()) {
            String now = d.render(select.apply(SqlExpr.Call.of(com.legend.sql.SqlFn.NOW)));
            String clock = d.render(select.apply(SqlExpr.Call.of(com.legend.sql.SqlFn.CLOCK)));
            if (d instanceof Postgres) {
                assertTrue(clock.contains("(clock_timestamp() AT TIME ZONE 'UTC')"), clock);
            } else {
                assertEquals(now, clock, d.getClass().getSimpleName());
            }
        }
        // ASKED_BEFORE: the connection's variable of that number on DuckDB, main's own refusal on any other
        SqlQuery asked = select.apply(SqlExpr.Call.of(com.legend.sql.SqlFn.ASKED_BEFORE, new SqlExpr.IntLit(1)));
        assertTrue(new DuckDb().render(asked).contains("CAST(getvariable('lite_asked_1') AS BIGINT)"));
        assertEquals("a question that reads what the statement before it asked is written for DuckDB's Iceberg tables"
                + " alone so far", assertThrows(com.legend.sql.DialectCapability.class,
                        () -> new Postgres().render(asked)).getMessage());
        // LIST_HOLDS_OTHER: a function's list, in a statement that is no function's
        assertTrue(assertThrows(com.legend.sql.DialectCapability.class, () -> new DuckDb().render(select.apply(
                SqlExpr.Call.of(com.legend.sql.SqlFn.LIST_HOLDS_OTHER, x)))).getMessage().startsWith(
                        "whether a given list holds another value, in a statement that is no function's, reached "));
        // JSON_DATE_TIME: main's base renderer expands it in a pass of its own, not replayed yet
        notReplayed(IllegalArgumentException.class, "SqlFn.JSON_DATE_TIME (the base renderer's pass"
                + " dialect.JsonDateTime)", () -> new DuckDb().render(select.apply(SqlExpr.Call.of(
                        com.legend.sql.SqlFn.JSON_DATE_TIME, new SqlExpr.StringLit("2026-01-01T00:00:00Z")))));
        // EMA: no spelling but DuckDB's, whose fold of an ordered window is not replayed yet
        SqlExpr ema = new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.EMA, List.of(x, x), false, List.of());
        assertEquals("aggregate EMA reached Postgres: no spelling yet", assertThrows(
                com.legend.sql.DialectCapability.class, () -> new Postgres().render(select.apply(ema))).getMessage());
        notReplayed(IllegalArgumentException.class, "AggFn.EMA on DuckDb (DuckDb.windowCall's fold of an ordered"
                + " window)", () -> new DuckDb().render(select.apply(ema)));
        // a raise of a new kind is a site of its statement by its name; one that counts is not written yet
        RenderedStatement raised = new DuckDb().renderStatement(select.apply(SqlExpr.Call.of(
                com.legend.sql.SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.PARAMETER_OF_TOO_FEW,
                        List.of(new SqlExpr.StringLit("p"))))));
        assertEquals(List.of(RaiseKind.PARAMETER_OF_TOO_FEW), raised.sites().stream().map(RaiseSite::kind).toList());
        notReplayed(IllegalArgumentException.class, "RaiseKind.FILES_ROWS_DIFFER's counts (sent(site))",
                () -> new DuckDb().renderStatement(select.apply(SqlExpr.Call.of(com.legend.sql.SqlFn.ERROR,
                        new SqlExpr.RaiseText(RaiseKind.FILES_ROWS_DIFFER, List.of(new SqlExpr.IntLit(3)))))));
    }
}
