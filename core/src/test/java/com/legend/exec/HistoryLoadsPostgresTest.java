// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.RunControl;
import com.legend.error.DataError;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import com.legend.testing.EmbeddedPostgres;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link HistoryLoads} on a Postgres server, which is sent each file's bytes. */
class HistoryLoadsPostgresTest extends HistoryLoads {

    private final List<Sessions.Session> databases = new ArrayList<>();

    @Override
    DatabaseType type() {
        return DatabaseType.Postgres;
    }

    @Override
    boolean saysAWidth(String said, int line) {
        return said.contains("COPY __read, line " + line + ": ");
    }

    /** The connection names no user, so its driver signs in as the account this test runs as: the server's own, which
     *  the target's {@code user.name} says. */
    @Override
    Db database() {
        databases.add(TestBackends.postgresToDeployOn());
        return new Db("type: Postgres; specification: Static { name: '" + server().texts("SELECT current_database()")
                .getFirst().getFirst() + "'; host: '127.0.0.1'; port: " + EmbeddedPostgres.shared().port()
                + "; }; auth: Test;", null);
    }

    /** {@inheritDoc} A role that may write to every table a deploy made, and may make none. */
    @Override
    Db loading(Db database) {
        role("its_loader");
        return database.body().contains("auth: Test;") ? as("LOADER", database) : database;
    }

    @Override
    void deployed(Project p) {
        for (List<String> schema : server().texts("SELECT nspname FROM pg_namespace WHERE nspname !~ '^pg_' AND nspname <>"
                + " 'information_schema'")) {
            granted("SELECT, INSERT, UPDATE", schema.getFirst(), "its_loader");
        }
    }

    /** {@code who} may do {@code what} with every table there is by now in {@code schema}. */
    private void granted(String what, String schema, String who) {
        server().execute("GRANT USAGE ON SCHEMA \"" + schema + "\" TO " + who);
        server().execute("GRANT " + what + " ON ALL TABLES IN SCHEMA \"" + schema + "\" TO " + who);
    }

    @Test
    void whoeverMayMakeNoTableLandsInThoseThatStand() throws Exception {
        aWriterLandsInTheTablesThatStand(this::toAWriter);
    }

    @Test
    void whoeverMayMakeNoTableWaitsAtABarrier() throws Exception {
        new Views().aWriterWaitsAtABarrier(this::toAWriter);
    }

    /** A role of their own, who signs in with a password. */
    private Db toAWriter(Project p) {
        role("its_writer");
        MAY.forEach((group, what) -> granted(what, group.isEmpty() ? "public" : group, "its_writer"));
        return as("WRITER", p.database);
    }

    private void role(String name) {
        // the whole server's, so another test's may be there
        if (server().texts("SELECT 1 FROM pg_roles WHERE rolname = '" + name + "'").isEmpty()) {
            server().execute("CREATE ROLE " + name + " LOGIN PASSWORD 'theirs'");
        }
    }

    /** {@code database} as the role that {@code who} names in {@link #environment} signs in to it. */
    private static Db as(String who, Db database) {
        return new Db(database.body().replace("auth: Test;", "auth: UserNamePassword { baseVaultReference: 'ITS_';"
                + " userNameVaultReference: '" + who + "'; passwordVaultReference: 'PASSWORD'; };"), null);
    }

    @Override
    Map<String, String> environment() {
        return Map.of("ITS_LOADER", "its_loader", "ITS_WRITER", "its_writer", "ITS_PASSWORD", "theirs");
    }

    private Fixture server() {
        return Fixture.on(databases.getLast());
    }

    @AfterEach
    void drop() {
        databases.forEach(Sessions.Session::close);
    }

    /** {@inheritDoc} Its session takes the table's lock in a transaction it leaves open: an insert waits for it. */
    @Override
    AutoCloseable holding(Project p, String table) {
        Sessions.Session session = session(p, true);
        Fixture.on(session, type()).execute(asked("BEGIN; LOCK TABLE " + table + " IN SHARE MODE"));
        return () -> {
            Fixture.on(session, type()).execute("ROLLBACK");
            session.close();
        };
    }

    @Override
    boolean waiting(Project p) {
        return !p.rows("SELECT 1 FROM pg_locks WHERE NOT granted").isEmpty();
    }

    @Override
    void landed(int loads) {
        assertEquals(6, loads, "each waited for the one before it");
    }

    @Override
    boolean readsPastAByteOrderMark() {
        return false;
    }

    @Override
    boolean keepsADocumentsText() {
        return false;
    }

    @Override
    boolean takesALooseDocument() {
        return false;
    }

    @Test
    void itsReaderRefusesTheReadersOwn() throws Exception {
        for (String file : READERS_OWN.keySet()) {
            if (file.startsWith("\uFEFF")) {
                assertEquals(READERS_OWN.get(file), readersOwn(file), "its first line is left out, its mark with it");
                continue;
            }
            String said = String.valueOf(assertThrows(DataError.class, () -> readersOwn(file), file).getMessage());
            assertTrue(said.startsWith("the file 'T-"), said);
        }
        String said = String.valueOf(assertThrows(DataError.class, () -> readersOwn("ID\na\nb\n\\.\nc\n")).getMessage());
        assertTrue(said.contains("line 4 is only \\."), said);
    }

    /** Its JSON is the standard's alone: each file of the JSON readers' own is refused by its name, and a line with a
     *  name twice, its own or one inside a member, of which its document would keep the last. It keeps a number by its
     *  digits, however it is written. */
    @Test
    void itsReaderRefusesTheJsonReadersOwn() throws Exception {
        for (String file : JSON_READERS_OWN.keySet()) {
            String said = String.valueOf(assertThrows(DataError.class, () -> jsonReadersOwn(file), file).getMessage());
            assertTrue(said.startsWith("the file 'T-"), said);
        }
        for (String file : Stream.concat(JSON_NAMES_TWICE.stream(), Stream.of(JSON_NAME_TWICE_WITHIN)).toList()) {
            String said = String.valueOf(assertThrows(DataError.class, () -> jsonReadersOwn(file), file).getMessage());
            assertTrue(said.startsWith("the file 'T-") && withoutItsRow(said).contains(": one of its lines is not one JSON object, or has a"
                    + " name twice"), said);
        }
        assertEquals(List.of("a,10000000000000000"), jsonReadersOwn(JSON_EXPONENT));
        for (String file : Stream.concat(Stream.of(JSON_FRACTION, JSON_FRACTION_WITH_EXPONENT), JSON_TINY.stream()).toList()) {
            String said = String.valueOf(assertThrows(DataError.class, () -> jsonReadersOwn(file), file).getMessage());
            assertTrue(withoutItsRow(said).contains(": a value in its column N is not a whole number the column holds"), said);
        }
        for (var file : JSON_DECIMALS_NO_DOUBLE_KEEPS.entrySet()) {
            assertEquals(List.of(file.getValue()), jsonDecimals(file.getKey()), file.getKey());
        }
        // no text of its holds the character of code nothing
        String said = String.valueOf(assertThrows(DataError.class, () -> jsonReadersOwn(JSON_NOTHING_IN_A_TEXT)).getMessage());
        assertTrue(said.startsWith("the file 'T-") && withoutItsRow(said).contains(": one of its lines is not one JSON object"), said);
    }

    /** Its reader always has a quote: of a file that has none it is told a character no text holds, and a file that does
     *  hold it is refused. */
    @Test
    void aFileWithNoQuoteHoldsNoneToItsReader() throws Exception {
        Project p = new Project(database(), "t::One", "CSV(headerRowsToSkipCount=0)", "[ T( NAME: String ); ]");
        String said = String.valueOf(assertThrows(DataError.class, () -> p.load(null, "T", "a\n\u0001b\n")).getMessage());
        assertTrue(said.startsWith("the file 'T-") && said.contains("line 2 holds the character U+0001"), said);
        assertEquals(List.of(), p.everything());
        p.load(null, "T", "\"a\nb\"\n");
        assertEquals(List.of("\"a", "b\""), p.rows("SELECT name FROM t ORDER BY 1"));
    }

    /** A decimal that is no number, which a Postgres column would keep and no query could answer. */
    @Test
    void aDecimalThatIsNoNumberIsRefused() {
        Project p = new Project(database(), "t::One", "[ T( PX: Decimal(10,2) ); ]");
        assertTrue(String.valueOf(assertThrows(DataError.class, () -> p.load(null, "T", "PX\n1.5\nNaN\n")).getMessage())
                .startsWith("the file 'T-"));
        assertEquals(List.of(), p.everything());
    }

    /** A table that keeps every version has an index of its current rows alone, made with it and once; an appended one's
     *  rows are all current, and it has none. */
    @Test
    void currentRowsHaveAnIndexOfTheirOwn() throws Exception {
        Db database = database();
        Project p = new Project(database, "t::Snap", "Snapshot<" + HEADED + "> writeMode=BatchMilestoned",
                "[ T( ID: BigInt[1], 'Free Text': Varchar(9)[1] ) pk=[ ID, 'Free Text' ]; ]", "");
        p.load(null, "T", "ID,Free Text\n1,a\n");
        p.load(null, "T", "ID,Free Text\n2,a\n");
        new Project(database, "t::One", "[ APPENDED( ID: BigInt ); ]").load(null, "APPENDED", "ID\n1\n");
        assertEquals(List.of("CREATE INDEX \"t_id_free text_idx\" ON public.t USING btree (id, \"free text\") WHERE"
                + " (lake_out_id = 999999999)", "CREATE UNIQUE INDEX t_pkey ON public.t USING btree (id, \"free text\","
                + " lake_in_id)"), p.rows("SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' AND tablename IN"
                        + " ('t', 'appended') ORDER BY 1"));
    }

    /** The load signs in as the user, and with the password, its environment holds by the names the connection gives them:
     *  a server that asks for a password refuses another one, and what lands is that user's. */
    @Test
    void aLoadSignsInAsItsEnvironmentSays() throws Exception {
        Db open = database();
        for (String made : List.of("CREATE ROLE loader LOGIN PASSWORD 'its secret'",
                "GRANT CREATE ON SCHEMA public TO loader")) {
            server().execute(made);
        }
        Path rules = Path.of(server().texts("SHOW hba_file").getFirst().getFirst());
        Files.writeString(rules, "host all loader 127.0.0.1/32 scram-sha-256\n" + Files.readString(rules));
        List<List<String>> read = server().texts("SELECT pg_conf_load_time()");
        server().texts("SELECT pg_reload_conf()");
        while (server().texts("SELECT pg_conf_load_time()").equals(read)) {
            Thread.onSpinWait();
        }
        Project theirs = new Project(new Db(open.body().replace("auth: Test;", "auth: UserNamePassword { baseVaultReference:"
                + " 'LAKE_'; userNameVaultReference: 'USER'; passwordVaultReference: 'PASSWORD'; };"), null), "t::One",
                "[ T( ID: BigInt ); ]");
        Map<String, String> signsIn = Map.of("LAKE_USER", "loader", "LAKE_PASSWORD", "its secret");
        new Planned(com.legend.planner.AccessPointPlanner.deploy(theirs.ctx, "t::Deployed"), Map.of(), signsIn).run(
                new RunControl());
        Planned load = theirs.undeployed().planned(null, "T", "ID\n1\n");
        Project p = new Project(open, "t::One", "[ T( ID: BigInt ); ]");
        String said = String.valueOf(assertThrows(DataError.class, () -> load.run(new RunControl(), Map.of("LAKE_USER",
                "loader", "LAKE_PASSWORD", "another"))).getMessage());
        assertTrue(said.contains("password authentication failed for user \"loader\""), said);
        assertEquals(List.of(), p.everything());
        assertEquals(List.of("T,1,false,1,1,0,0"), load.run(new RunControl(), signsIn));
        assertEquals(List.of("batch_lock,loader", "batch_metadata,loader", "t,loader"), p.rows("SELECT tablename, tableowner"
                + " FROM pg_tables WHERE schemaname = 'public' ORDER BY 1"));
    }

    /** A run stopped while the server is reading its file's bytes: the copy is cancelled, nothing is left, and the
     *  connection is lent again with nothing of the load's on it. */
    @Test
    void aLoadStoppedWhileItsFileIsSentLeavesNothing() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt, NAME: String ); ]");
        StringBuilder rows = new StringBuilder("ID,NAME\n");
        for (int i = 0; i < 1_000_000; i++) {
            rows.append(i).append(",a name long enough to take a while\n");
        }
        Planned load = p.planned(null, "T", rows.toString());
        RunControl control = new RunControl();
        CompletableFuture<List<String>> running = CompletableFuture.supplyAsync(() -> {
            try {
                return load.run(control);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        while (!running.isDone() && server().texts("SELECT datname FROM pg_stat_progress_copy WHERE bytes_processed > 0")
                .isEmpty()) {
            Thread.onSpinWait();
        }
        control.stop(RunControl.Reason.GONE);
        assertInstanceOf(RunControl.Stopped.class, assertThrows(ExecutionException.class, () -> running.get(20,
                TimeUnit.SECONDS)).getCause());
        assertEquals(List.of(), p.everything());
        assertEquals(List.of("0,ISO, MDY"), p.rows("SELECT count(*), current_setting('datestyle') FROM pg_class WHERE"
                + " relnamespace = pg_my_temp_schema()"));
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", "ID,NAME\n1,\n"));
    }

    @Nested
    @Tag("milestoned")
    class BusinessDates extends HistoryBusinessDates {
        BusinessDates() {
            super(HistoryLoadsPostgresTest.this);
        }
    }

    @Nested
    @Tag("made-up")
    class MadeUp extends HistoryMadeUp {
        MadeUp() {
            super(HistoryLoadsPostgresTest.this, 40);
        }
    }

    @Nested
    @Tag("desk")
    class Desk extends HistoryDesk {
        Desk() {
            super(HistoryLoadsPostgresTest.this, 20);
        }
    }
}
