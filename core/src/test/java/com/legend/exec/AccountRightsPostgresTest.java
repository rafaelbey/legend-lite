// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.base.Nullable;
import com.legend.base.RunControl;
import com.legend.caller.SignIn;
import com.legend.compiler.element.ModelContext;
import com.legend.error.DataError;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.DataStores;
import com.legend.json.Json;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.planner.DeploymentCommand;
import com.legend.planner.DeploymentCommand.DatasetFile;
import com.legend.planner.NeededRights;
import com.legend.result.Output;
import com.legend.sql.dialect.AccountRights;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import com.legend.testing.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE RIGHTS THAT LITE PRINTS, HELD TO A SERVER ({@link NeededRights}): an account for each list, all made with nothing on a
 * database that gives everybody nothing; the printed statements run, each list by whoever it names, and no other; and then a
 * deploy, loads, refreshes and reads, each as its own account. Every one succeeds, and with any one line left out something is
 * refused, so no line is missing and none is too much.
 */
class AccountRightsPostgresTest {

    private static final AtomicInteger WORLDS = new AtomicInteger();

    @TempDir
    @SuppressWarnings("NullAway.Init")
    Path dir;

    private static final String CSV = "<CSV(parseHeader=true, quoteCharacter='\"')> ";

    private static final String KEYED = "( ID: Varchar(8)[1], N: BigInt ) pk=[ ID ]; ";

    private static String view(String name, String reads) {
        return name + "( |" + reads + "->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned; ";
    }

    private static String together(String one, String other) {
        return "#I{" + one + "}#->latest()->select(~[ID, N])->concatenate(#I{" + other + "}#->latest()->select(~[ID, N]))->groupBy("
                + "~[ID], ~[N: r|$r.N : y|$y->sum()])";
    }

    /** Every way that an ingest lands, a view of each kind of table there is to read, and products over them. */
    private static final String DESK = """
            ###Lakehouse
            Ingest t::Log Delta""" + CSV + "writeMode=AppendOnly [ T( ID: Varchar(8)[1], N: BigInt ); ]\n"
            + "Ingest t::Feed Delta" + CSV + "writeMode=BatchMilestoned datasetGroup=feeds [ T" + KEYED + "]\n"
            + "Ingest t::Marks Snapshot" + CSV + "writeMode=BatchMilestoned datasetGroup=feeds batchAttributesType=t::Info [ M"
            + KEYED + "]\n"
            + "Ingest t::Dated Delta" + CSV + "writeMode=BatchMilestonedBusinessTemporal datasetGroup=dated"
            + " businessTemporalField=N [ D( ID: Varchar(8)[1], N: StrictDate[1], QTY: BigInt ) pk=[ ID ]; ]\n"
            + "Ingest t::OfADay Snapshot" + CSV + "writeMode=BatchMilestonedBusinessTemporal datasetGroup=dated"
            + " batchAttributesType=t::Info businessTemporalField=businessDate [ E" + KEYED + "]\n"
            + "Ingest t::Both Delta" + CSV + "writeMode=BatchMilestoned datasetGroup=both [ T" + KEYED
            + view("V", together("t::Both.T", "t::Feed.T")) + "]\n"
            + "Ingest t::Views datasetGroup=views autoTrigger=true barrier={latest | $latest->filter(r | $r.ingest_path == 't::Marks'"
            + " && $r.batch_attributes->to(@t::Info).businessDate->isEmpty())->size() == 0} [ "
            + view("A", together("t::Feed.T", "t::Marks.M"))
            + "NEW( |#I{t::Log.T|incoming}#->select(~[ID, N]) ) writeMode=AppendOnly; "
            + view("OWN", "#I{t::Views.A}#->latest()") + "]\n"
            + "Ingest t::Next datasetGroup=views [ " + view("B", "#I{t::Views.A}#->latest()")
            + view("C", "#P{t::Desk.all}#") + "]\n"
            + """
            Deployment t::On
            { deploys: [ t::Log, t::Feed, t::Marks, t::Dated, t::OfADay, t::Both, t::Views, t::Next, t::Desk, t::Side ];
              history: t::History keep [ appended: all, milestoned: versions ]; }

            ###DataProduct
            DataProduct t::Desk
            { title: 'Desk' accessPoints: [ g ('Its rows') [
              all: LH(|#I{t::Feed.T}#->latest()->select(~[ID, N])),
              of: LH({id: String[1]|#I{t::Feed.T}#->latest()->filter(r|$r.ID == $id)->select(~[ID, N])}),
              mine: LH(|#I{t::Views.A}#->latest()->filter(r|$r.ID == currentUserId())->select(~[ID, N]))
            ] ] }
            DataProduct t::Side
            { title: 'Side' accessPoints: [ g ('Its rows') [
              dated: LH(|#I{t::Dated.D}#->latest()->select(~[ID, QTY]))
            ] ] }

            ###Pure
            Class t::Info { businessDate: StrictDate[1]; }

            ###Relational
            Database t::DB ( )

            ###Connection
            RelationalDatabaseConnection t::History
            { store: t::DB; type: Postgres; specification: Static { name: '%s'; host: '127.0.0.1'; port: %d; };
              auth: UserNamePassword { baseVaultReference: 'ITS_'; userNameVaultReference: 'NAME'; passwordVaultReference: 'PASSWORD'; }; }
            """;

    /** A database of its own that gives everybody nothing, and an account with nothing for each list of {@code model}'s. */
    private final class World implements AutoCloseable {

        final Sessions.Session kept = TestBackends.of(DatabaseType.Postgres).openWorkspaceSession();
        final String name = administrator().texts("SELECT current_database()").getFirst().getFirst();
        final Map<String, String> accounts = new LinkedHashMap<>();
        ModelContext ctx;
        NeededRights needed;

        World(String model) {
            administrator().execute("REVOKE ALL ON DATABASE \"" + name + "\" FROM PUBLIC");
            administrator().execute("REVOKE ALL ON SCHEMA public FROM PUBLIC");
            model(model);
        }

        /** The model from now on, and its lists; an account that is new to them is made. */
        final void model(String model) {
            ctx = Compiler.compileModel(model.formatted(name, EmbeddedPostgres.shared().port()));
            needed = NeededRights.of(ctx, "t::On");
            for (NeededRights.Account a : needed.accounts()) {
                accounts.computeIfAbsent(a.does(), does -> {
                    String role = "rights_" + WORLDS.incrementAndGet();
                    administrator().execute("DROP ROLE IF EXISTS " + role);
                    administrator().execute("CREATE ROLE " + role + " LOGIN PASSWORD 'theirs'");
                    return role;
                });
            }
        }

        /** A role that no list is of. */
        String other() {
            return "rights_of_nobody";
        }

        Fixture administrator() {
            return Fixture.on(kept, DatabaseType.Postgres);
        }

        /** {@code statement}, each place for an account's name taken by it. */
        String named(String statement) {
            for (Map.Entry<String, String> a : accounts.entrySet()) {
                statement = statement.replace("<" + a.getKey() + ">", a.getValue());
            }
            assertFalse(statement.contains("<"), statement);
            return statement;
        }

        /** Each list that whoever {@code by} says gives, run by that account, its lines as {@code told} has them, which may leave
         *  one out. */
        void given(String by, java.util.function.Function<AccountRights.Right, String> told) {
            for (NeededRights.Account a : needed.accounts()) {
                if (a.by().equals(by)) {
                    for (AccountRights.Right r : a.rights()) {
                        String statement = told.apply(r);
                        if (!statement.isEmpty()) {
                            as(by, named(statement));
                        }
                    }
                }
            }
        }

        /** {@code sql}'s rows, asked by the account that {@code does} so, on a session of its own. */
        List<String> as(String does, String sql) {
            if (does.equals(AccountRights.ADMINISTRATOR)) {
                administrator().execute(sql);
                return List.of();
            }
            try (Sessions.Session session = TestBackends.postgresAt("jdbc:postgresql://127.0.0.1:" + EmbeddedPostgres.shared()
                    .port() + "/" + name + "?user=" + accounts.get(does))) {
                Fixture asked = Fixture.on(session, DatabaseType.Postgres);
                if (sql.startsWith("SELECT")) {
                    return asked.texts(sql).stream().map(r -> String.join(",", r)).toList();
                }
                asked.execute(sql);
                return List.of();
            }
        }

        /** {@code asked}, SQL or a query of Pure's that lite runs on the deployment, asked by the account that {@code does} so. */
        void reads(String does, String asked) {
            if (asked.startsWith("SELECT")) {
                as(does, asked);
                return;
            }
            StringWriter answer = new StringWriter();
            try {
                Execution.runOnProjectDatabases(Compiler.query(ctx, asked), "t::On", null, Map.of(), signIn(does), new Output.Csv(
                        answer), new RunControl());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            assertTrue(answer.toString().lines().count() > 1, asked);
        }

        private SignIn signIn(String does) {
            return new SignIn.Environment(Map.of("ITS_NAME", java.util.Objects.requireNonNull(accounts.get(does)), "ITS_PASSWORD",
                    "theirs"));
        }

        /** {@code command} done by the account that {@code does} so, as the server program does it. */
        List<String> run(String does, DeploymentCommand command, Map<String, Path> files) {
            StringWriter said = new StringWriter();
            try {
                Execution.command(ctx, "t::On", command, DataStores.files(files), signIn(does), new Output.Csv(said),
                        new RunControl());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return said.toString().lines().skip(1).toList();
        }

        void deploy() {
            run("deploys t::On", new DeploymentCommand.Deploy(), Map.of());
        }

        /** A delivery of {@code ingest} that has not landed yet, of a row that has and one that has not, by whoever loads it. */
        void load(String ingest) {
            int n = ++delivered;
            String dataset = Map.of("Marks", "M", "Dated", "D", "OfADay", "E").getOrDefault(ingest, "T");
            Path file = dir.resolve(ingest + n + ".csv");
            try {
                Files.writeString(file, ingest.equals("Dated") ? "ID,N,QTY\na,2026-12-24," + n + "\nb" + n + ",2026-12-24,1\n"
                        : "ID,N\na," + n + "\nb" + n + ",1\n");
                DataRef ref = DataStores.reference(file, DataRef.Csv.DEFAULT);
                run((ingest.equals("Both") ? "loads and refreshes t::" : "loads t::") + ingest, new DeploymentCommand.Load("t::"
                        + ingest, Map.of(dataset, List.of(new DatasetFile.Handed(ref))), Map.of(), Set.of(), null, Set.of("Marks", "OfADay")
                                .contains(ingest) ? Json.parseObject("{\"businessDate\": \"2026-12-24\"}") : null), Map.of(ref
                                        .digest(), file));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        void refresh(String ingest, DeploymentCommand.AtItsBarrier barrier) {
            run((ingest.equals("Both") ? "loads and refreshes t::" : "refreshes t::") + ingest, new DeploymentCommand.Refresh("t::"
                    + ingest, Set.of(), null, barrier), Map.of());
        }

        @Override
        public void close() {
            kept.close();
            try (Sessions.Session any = TestBackends.of(DatabaseType.Postgres).openWorkspaceSession()) {
                accounts.values().forEach(role -> Fixture.on(any).execute("DROP ROLE " + role));
                Fixture.on(any).execute("DROP ROLE IF EXISTS " + other());
            }
        }
    }

    private int delivered;

    private static final List<String> FEEDS = List.of("Log", "Feed", "Marks", "Dated", "OfADay", "Both");

    private static final String GIVER = "gives rights on t::On";

    /** What the readers of each product ask, in SQL and of lite, and what whoever builds on it does. */
    private static final Map<String, List<String>> READS = Map.of("t::Desk", List.of("SELECT * FROM t__desk.\"all\"",
            "SELECT * FROM t__desk.of('a')", "SELECT * FROM t__desk.mine", "|#P{t::Desk.all}#", "|#P{t::Desk.of('a')}#",
            "SELECT * FROM t__desk.all_refreshed", "SELECT * FROM t__desk.of_refreshed", "SELECT * FROM t__desk.mine_refreshed",
            "SELECT * FROM t__desk.refreshed", "SELECT * FROM t__desk.refreshed_from"), "t::Side", List.of(
                    "SELECT * FROM t__side.dated", "|#P{t::Side.dated}#->filter(r|$r.QTY > 1)", "SELECT * FROM t__side.dated_refreshed",
                    "SELECT * FROM t__side.refreshed", "SELECT * FROM t__side.refreshed_from"));

    /** Everything that the accounts of the desk are for, each done by its own. */
    private static void everything(World w) {
        FEEDS.forEach(w::load);
        w.refresh("Both", DeploymentCommand.AtItsBarrier.REFUSED);
        w.refresh("Views", DeploymentCommand.AtItsBarrier.WAITS);
        w.refresh("Next", DeploymentCommand.AtItsBarrier.REFUSED);
        FEEDS.forEach(w::load);
        w.refresh("Views", DeploymentCommand.AtItsBarrier.REFUSED);
        w.refresh("Next", DeploymentCommand.AtItsBarrier.REFUSED);
        READS.forEach((product, reads) -> reads.forEach(sql -> w.reads("reads " + product, sql)));
    }

    @Test
    void whoeverHasWhatIsPrintedDoesWhatItIsFor() {
        try (World w = new World(DESK)) {
            for (int again = 0; again < 2; again++) {
                w.given(AccountRights.ADMINISTRATOR, AccountRights.Right::statement);
                w.deploy();
                w.given(GIVER, AccountRights.Right::statement);
                everything(w);
            }
        }
    }

    /** {@code statement} without one of the rights it gives, for each of them: none of it where it gives one alone. */
    private static List<String> lacking(String statement) {
        Matcher several = SEVERAL.matcher(statement);
        if (!several.find()) {
            return List.of("");
        }
        List<String> all = List.of(several.group(1).split(", "));
        return all.stream().map(one -> statement.replace(several.group(1), all.stream().filter(r -> !r.equals(one)).collect(
                Collectors.joining(", ")))).toList();
    }

    private static final Pattern SEVERAL = Pattern.compile("GRANT ([A-Z]+(?:, [A-Z]+)+) ON");

    /** What is needed before the first deploy, each line and each right of it left out in turn, everything after it as printed:
     *  something is refused every time, be it only the giving of a right. */
    @Test
    void noLineBeforeTheFirstDeployIsTooMuch() {
        NeededRights all = NeededRights.of(Compiler.compileModel(DESK.formatted("any", 5432)), "t::On");
        List<String> tooMuch = new ArrayList<>();
        for (NeededRights.Account a : all.accounts().subList(0, 2)) {
            for (int line = 0; line < a.rights().size(); line++) {
                int left = line;
                for (String less : lacking(a.rights().get(line).statement())) {
                    try (World w = new World(DESK)) {
                        AccountRights.Right without = w.needed.accounts().get(all.accounts().indexOf(a)).rights().get(left);
                        w.given(AccountRights.ADMINISTRATOR, r -> r.equals(without) ? less.replace("\"any\"", "any").replace(
                                "DATABASE any", "DATABASE \"" + w.name + "\"") : r.statement());
                        String refused = refused(() -> {
                            w.deploy();
                            w.given(GIVER, AccountRights.Right::statement);
                            everything(w);
                        });
                        if (refused == null) {
                            tooMuch.add(without.statement() + " / " + less);
                        }
                    }
                }
            }
        }
        assertEquals(List.of(), tooMuch);
    }

    /** What is given after it: each right of each line taken from an account that has them all, by whoever gave it, and then
     *  what the account is for is refused, and its database left as it was. */
    @Test
    void noLineAfterItIsTooMuch() {
        try (World w = new World(DESK)) {
            w.given(AccountRights.ADMINISTRATOR, AccountRights.Right::statement);
            w.deploy();
            w.given(GIVER, AccountRights.Right::statement);
            everything(w);
            List<String> tooMuch = new ArrayList<>();
            for (NeededRights.Account a : w.needed.accounts()) {
                if (!a.by().equals(GIVER)) {
                    continue;
                }
                List<Runnable> its = its(w, a.does());
                for (AccountRights.Right r : a.rights()) {
                    for (String right : r.right().split(", ")) {
                        String statement = w.named(r.statement());
                        w.as(GIVER, statement.replaceFirst("GRANT .*? ON ", "REVOKE " + right + " ON ").replace(" TO ", " FROM "));
                        // of what its account does, one at the least
                        if (its.stream().allMatch(does -> refused(does) == null)) {
                            tooMuch.add(a.does() + ": " + right + " of " + r.statement());
                        }
                        w.as(GIVER, statement);
                    }
                }
                its.forEach(Runnable::run);
            }
            assertEquals(List.of(), tooMuch);
        }
    }

    /** What the account that {@code does} so does, each with something new to land. */
    private static List<Runnable> its(World w, String does) {
        if (does.startsWith("reads ")) {
            String product = does.substring("reads ".length());
            return Stream.concat(Stream.<Runnable>of(() -> w.as(does, "SELECT 1")), READS.get(product).stream().map(asked -> () -> w
                    .reads(does, asked))).toList();
        }
        String ingest = does.substring(does.lastIndexOf(':') + 1);
        List<Runnable> all = new ArrayList<>();
        if (does.startsWith("loads")) {
            all.add(() -> w.load(ingest));
        }
        if (does.contains("refreshes")) {
            all.add(() -> {
                w.load("Feed");
                w.refresh(ingest, DeploymentCommand.AtItsBarrier.REFUSED);
            });
        }
        return all;
    }

    /** Why {@code all} is refused, or null where it is not. */
    private static @Nullable String refused(Runnable all) {
        try {
            all.run();
            return null;
        } catch (DataError e) {
            String said = String.valueOf(e.getMessage());
            assertTrue(OF_A_RIGHT.matcher(said).find(), said);
            return said;
        }
    }

    /** How what an account may not do is refused: by the server, which finds no schema to make a table in where the account may
     *  use none, or by lite, which cannot see a table in a schema that the account may not use. */
    private static final Pattern OF_A_RIGHT = Pattern.compile("permission denied|must be owner|no schema has been selected to"
            + " create in|has no table \\w+ yet: deploy|everybody may call each new function");

    /** Whoever lands an ingest can make, change, drop, empty and give nothing that lasts, and read nothing that is not on
     *  their list; whoever reads a product can read no table and nothing else that is deployed; and whoever gives rights makes nothing. */
    @Test
    void whoeverHasWhatIsPrintedCanDoNoMore() {
        try (World w = new World(DESK)) {
            w.given(AccountRights.ADMINISTRATOR, AccountRights.Right::statement);
            w.deploy();
            w.given(GIVER, AccountRights.Right::statement);
            everything(w);
            List<String> tables = w.administrator().texts("SELECT quote_ident(schemaname) || '.' || quote_ident(tablename) FROM"
                    + " pg_tables WHERE schemaname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1").stream().map(
                            List::getFirst).toList();
            List<String> views = w.administrator().texts("SELECT quote_ident(schemaname) || '.' || quote_ident(viewname) FROM"
                    + " pg_views WHERE schemaname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1").stream().map(
                            List::getFirst).toList();
            // each as it is called, of nothing
            List<String> functions = w.administrator().texts("SELECT quote_ident(n.nspname) || '.' || quote_ident(p.proname) || '('"
                    + " || array_to_string(array_fill('NULL'::text, ARRAY[p.pronargs::int]), ', ') || ')' FROM pg_proc p JOIN"
                    + " pg_namespace n ON n.oid = p.pronamespace WHERE p.proowner = '" + w.accounts.get("deploys t::On") + "'::regrole"
                    + " ORDER BY 1").stream().map(List::getFirst).toList();
            assertFalse(functions.isEmpty());
            List<String> schemas = tables.stream().map(t -> t.substring(0, t.indexOf('.'))).distinct().toList();
            assertEquals(5, schemas.size(), schemas.toString());
            w.administrator().execute("CREATE ROLE " + w.other());
            for (NeededRights.Account a : w.needed.accounts().subList(2, w.needed.accounts().size())) {
                String does = a.does();
                String listed = a.rights().stream().map(AccountRights.Right::statement).collect(Collectors.joining("\n"));
                List<String> refused = new ArrayList<>(List.of("CREATE SCHEMA theirs"));
                schemas.forEach(s -> refused.add("CREATE TABLE " + s + ".theirs (id INT)"));
                for (String t : tables) {
                    refused.addAll(List.of("DROP TABLE " + t, "ALTER TABLE " + t + " ADD COLUMN theirs INT", "TRUNCATE " + t,
                            "DELETE FROM " + t));
                }
                for (String t : Stream.concat(tables.stream(), views.stream()).toList()) {
                    if (!listed.contains(" ON " + t + " TO ")) {
                        refused.add("SELECT * FROM " + t);
                    }
                }
                for (String f : functions) {
                    if (!listed.contains(" ON FUNCTION " + f.substring(0, f.indexOf('(') + 1))) {
                        refused.add("SELECT * FROM " + f);
                    }
                }
                if (does.startsWith("reads ")) {
                    tables.forEach(t -> assertTrue(refused.contains("SELECT * FROM " + t), does + " " + t));
                }
                for (String sql : refused) {
                    String said = refused(() -> w.as(does, sql));
                    assertTrue(said != null, does + " did " + sql);
                }
                for (AccountRights.Right r : a.rights()) {
                    // Postgres only warns whoever has a right and may not give it
                    refused(() -> w.as(does, w.named(r.statement().replace("<" + does + ">", w.other()))));
                }
            }
            assertEquals(List.of(List.of("0")), w.administrator().texts("SELECT count(*) FROM pg_shdepend WHERE refobjid = '"
                    + w.other() + "'::regrole"), "nobody has given it a right");
            for (String sql : List.of("CREATE SCHEMA theirs", "CREATE TABLE feeds.theirs (id INT)", "DROP TABLE feeds.t")) {
                assertTrue(refused(() -> w.as(GIVER, sql)) != null, sql);
            }
        }
    }

    /** A deploy that makes something new: what was given stays, and only the new lines have to be given, each when its list
     *  says so. */
    @Test
    void aLaterDeployNeedsItsNewLinesAlone() {
        String later = DESK.replace("t::Desk, t::Side ]", "t::Desk, t::Side, t::More ]").replace("Ingest t::Next ", "Ingest t::More"
                + " Delta" + CSV + "writeMode=AppendOnly datasetGroup=more [ T( ID: Varchar(8)[1], N: BigInt ); ]\nIngest t::Next ")
                .replace("all: LH(", "none: LH(|#I{t::Feed.T}#->latest()->select(~[ID])),\n  all: LH(");
        String first = DESK.replaceFirst("(?m)^ *of: LH.*$", "");
        assertFalse(first.contains("$id"), first);
        try (World w = new World(first)) {
            w.given(AccountRights.ADMINISTRATOR, AccountRights.Right::statement);
            w.deploy();
            w.given(GIVER, AccountRights.Right::statement);
            Set<String> given = statements(w);
            w.model(later);
            Set<String> news = statements(w);
            news.removeAll(given);
            assertEquals(List.of("ALTER DEFAULT PRIVILEGES FOR ROLE <deploys t::On> GRANT EXECUTE ON FUNCTIONS TO <gives rights on"
                    + " t::On> WITH GRANT OPTION", "ALTER DEFAULT PRIVILEGES FOR ROLE <deploys t::On> REVOKE EXECUTE ON FUNCTIONS"
                            + " FROM PUBLIC", "GRANT CONNECT ON DATABASE " + w.name + " TO <loads t::More>", "GRANT TEMPORARY ON"
                                    + " DATABASE " + w.name + " TO <loads t::More>", "GRANT USAGE ON SCHEMA more TO <loads t::More>",
                    "GRANT SELECT, INSERT ON more.t TO <loads t::More>", "GRANT SELECT, INSERT, UPDATE ON more.batch_lock TO"
                            + " <loads t::More>", "GRANT SELECT, INSERT ON more.batch_metadata TO <loads t::More>",
                    "GRANT SELECT ON t__desk.none TO <reads t::Desk>", "GRANT EXECUTE ON FUNCTION t__desk.of(VARCHAR) TO"
                            + " <reads t::Desk>", "GRANT SELECT ON t__desk.none_refreshed TO <reads t::Desk>",
                    "GRANT SELECT ON t__desk.of_refreshed TO <reads t::Desk>"), List.copyOf(news));
            w.given(AccountRights.ADMINISTRATOR, r -> news.contains(r.statement()) ? r.statement() : "");
            w.deploy();
            w.given(GIVER, r -> news.contains(r.statement()) ? r.statement() : "");
            everything(w);
            w.load("More");
            w.as("reads t::Desk", "SELECT * FROM t__desk.none");
        }
    }

    private static Set<String> statements(World w) {
        return w.needed.accounts().stream().flatMap(a -> a.rights().stream()).map(AccountRights.Right::statement).collect(
                Collectors.toCollection(LinkedHashSet::new));
    }
}
