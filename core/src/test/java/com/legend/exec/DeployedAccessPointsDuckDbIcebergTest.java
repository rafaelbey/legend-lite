// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.base.RunControl;
import com.legend.caller.SignIn;
import com.legend.executionplan.ExecutionPlan;
import com.legend.result.Output;
import com.legend.testbackend.Fixture;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link DeployedAccessPointsDuckDbTest}, the tables the views read in a Polaris catalog of this machine's
 *  ({@link Polaris}): a view is in the DuckDB file, and whoever opens that attaches the catalog by lite's name for it. */
class DeployedAccessPointsDuckDbIcebergTest extends DeployedAccessPointsDuckDbTest {

    static {
        DuckDbExtensions.given();
    }

    private final Map<Db, String> warehouses = new HashMap<>();

    @Override
    Db database() throws Exception {
        Db database = super.database();
        warehouses.put(database, Polaris.warehouse(dir.resolve("lake-" + (warehouses.size() + 1))));
        return database;
    }

    @Override
    String tables() {
        return " as Iceberg(catalog=t::InCatalog, namespace='main')";
    }

    @Override
    String beside(Db database) {
        return Polaris.connection("t::InCatalog", warehouse(database));
    }

    private String warehouse(Db database) {
        return Objects.requireNonNull(warehouses.get(database));
    }

    /** {@inheritDoc} Each ingest has its own, and an ingest of these tests is named after its table. */
    @Override
    String record(Project p, String table) {
        return named(p) + ".main.batch_metadata_t__" + table.toLowerCase(Locale.ROOT) + "s";
    }

    @Override
    String kept(Project p, String table) {
        return named(p) + ".main." + table.toLowerCase(Locale.ROOT);
    }

    /** What the statements of {@code p}'s deployment call its catalog. */
    private static String named(Project p) {
        return '"' + ((ExecutionPlan.Database.Declared) p.target.database()).connection().catalogs().getFirst().name() + '"';
    }

    @Override
    Map<String, String> environment() {
        return Polaris.environment();
    }

    @Override
    void answer(Project p, com.legend.compiler.element.ModelContext model, String deployment, String query,
            Output output) throws IOException {
        Execution.runOnProjectDatabases(Compiler.query(model, query), deployment, null, Map.of(), new SignIn.Environment(
                environment()), output, new RunControl());
    }

    @Override
    Sessions.Session session(Project p) {
        return PlanSessions.shared(new SignIn.Environment(environment())).openToChange(p.target);
    }

    @Override
    void opened(Project p, Fixture reader) {
        String at = Polaris.uri();
        reader.execute("CREATE TEMPORARY SECRET lake (TYPE iceberg, CLIENT_ID '" + Polaris.ID + "', CLIENT_SECRET '"
                + Polaris.SECRET + "', OAUTH2_SERVER_URI '" + at + "/v1/oauth/tokens', OAUTH2_SCOPE 'PRINCIPAL_ROLE:ALL')");
        reader.execute("ATTACH '" + warehouse(p.database) + "' AS " + named(p) + " (TYPE iceberg, SECRET lake, ENDPOINT '" + at
                + "')");
    }

    /** A view, or a function, of several tables reads each as of its ingest's last batch, which it looks up itself whenever it
     *  is read: here the numbers are put back, as they are to whoever reads just before a batch lands. One of a single
     *  table looks nothing up. */
    @Test
    void whatReadsSeveralTablesLooksTheirLastBatchesUp() throws Exception {
        String both = "#I{t::Fills.FILL}#->latest()->select(~[ID, SYMBOL])->join(#I{t::Marks.MARK}#->latest()->select(~[KEY, PRICE]),"
                + " JoinKind.INNER, {f, m|$f.SYMBOL == $m.KEY})->select(~[ID, PRICE])";
        Project p = new Project(database(), "both: LH(|" + both + "), dearer: LH({l: Decimal[1], batch_id: Integer[1]|"
                + both + "->filter(r|($r.PRICE > $l) && ($r.ID < $batch_id))}),"
                + " one: LH(|#I{t::Fills.FILL}#->latest()->select(~[ID, SYMBOL]))");
        String fills = "ID,DESK,SYMBOL,DAY,QTY,PX,FEE,LOT,RATE\n1,A,IBM,,,,,,\n";
        String marks = "NO,KEY,MARKED,PRICE,SECTOR\n1,IBM,,%s,\n";
        p.load("Fills", "FILL", fills);
        p.load("Marks", "MARK", marks.formatted("10"));
        p.deploy();
        String dearer = called(p.deployed("dearer"), "5.0", "9");
        for (String from : List.of(p.deployed("both"), dearer)) {
            assertEquals(List.of("1,10.0000"), p.read(UTC, "ID, PRICE", from), from);
        }
        p.load("Marks", "MARK", marks.formatted("11"));
        p.load("Fills", "FILL", fills + "2,A,IBM,,,,,,\n");
        for (String from : List.of(p.deployed("both"), dearer)) {
            assertEquals(List.of("1,11.0000", "2,11.0000"), p.read(UTC, "ID, PRICE", from), from);
        }
        p.change("UPDATE " + record(p, "MARK").replace("metadata", "lock") + " SET batch_id = 1");
        for (String from : List.of(p.deployed("both"), dearer)) {
            assertEquals(List.of("1,10.0000", "2,10.0000"), p.read(UTC, "ID, PRICE", from), from);
        }
        p.change("UPDATE " + record(p, "FILL").replace("metadata", "lock") + " SET batch_id = 1");
        assertEquals(List.of("1,10.0000"), p.read(UTC, "ID, PRICE", p.deployed("both")));
        assertEquals(List.of("1,10.0000"), p.query("|#P{" + p.point("both") + "}#"));
        assertEquals(List.of("1,IBM", "2,IBM"), p.read(UTC, "ID, SYMBOL", p.deployed("one")));
    }

    @Test
    void aDocumentsTextsAreReadAsJsonWritesThem() throws Exception {
        Project p = new Project(database(), "texts: LH(|#I{t::Ticks.TICK}#->latest()->extend(~[A: r|$r.DATA->toMany(@String)"
                + "->joinStrings('|')])->select(~[SYMBOL, A]))");
        p.load("Ticks", "TICK", "TS,SYMBOL,DATA\n2026-12-22 09:30:00,AB,\"[\"\"caf\\u00e9\"\",\"\"b\\\"\"c\"\"]\"\n");
        p.deploy();
        assertEquals(List.of("AB,caf\u00e9|b\"c"), p.read(UTC, "SYMBOL, A", p.deployed("texts")));
    }
}
