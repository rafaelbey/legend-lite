// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The server program's {@code check}: its command line, what it prints and the code it ends with. What breaks a rule is
 *  {@code planner.RuleCheckTest}'s, and each runner's answer the shared cases'
 *  (engine-client/test/fixtures/deployment-cases.json). */
class CheckCommandTest {

    private static final String COUNTS = "rule,breaks\r\n";
    private static final String CLEAN = COUNTS + "quantityIsPositive,0\r\neveryTradeHasADesk,0\r\n";

    @TempDir
    Path dir;

    private Path model;

    /** What one run of a command answered. */
    private record Answer(int code, String out, String err) {
    }

    private static Answer check(List<String> args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        List<String> line = new ArrayList<>(List.of("check"));
        line.addAll(args);
        assertTrue(CheckCommand.asked(line.toArray(String[]::new)));
        assertFalse(LoadCommand.asked(line.toArray(String[]::new)) || RefreshCommand.asked(line.toArray(String[]::new)));
        int code = CheckCommand.run(line.toArray(String[]::new), Map.of(), new PrintStream(out, true,
                StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Answer(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    @BeforeEach
    void aModelInAFolder() throws IOException {
        model = Files.createDirectory(dir.resolve("model"));
        Files.writeString(model.resolve("trades.pure"), """
                ###Lakehouse
                Ingest desk::Trades Snapshot<CSV(parseHeader=true)> writeMode=BatchMilestoned
                [ TRADES( ID: Int, QTY: Int, DESK: Varchar(20) ) pk=[ ID ]; ]
                Deployment desk::OnFile { deploys: [ desk::Trades, desk::Shown ]; history: desk::File; }
                Deployment desk::OnServer { deploys: [ desk::Trades, desk::Shown ]; history: desk::Server; }

                ###DataProduct
                DataProduct desk::Shown
                {
                  title: 'Shown'
                  accessPoints: [ tables ('Its tables') [ trades ('As they are now'): LH(|#I{desk::Trades.TRADES}#->latest()) ] ]
                }

                ###DataQualityValidation
                DataQualityRelationValidation desk::TradeRules
                {
                  query: |#I{desk::Trades.TRADES}#->latest()->select(~[ID, QTY, DESK]);
                  validations: [
                    { name: 'quantityIsPositive'; assertion: row|$row.QTY > 0; type: ROW_LEVEL; },
                    { name: 'everyTradeHasADesk'; assertion: rel|$rel->rowsWithEmptyColumn(~DESK)->assertRelationEmpty(~[ID]); }
                  ];
                }
                DataQualityRelationComparison desk::SinceTheFirst
                {
                  source: |#I{desk::Trades.TRADES}#->forVectorJSON('{"desk__Trades": {"batchId": 1}}');
                  target: |#P{desk::Shown.trades}#;
                  keys: [ID];
                  columnsToCompare: [QTY, DESK];
                  strategy: MD5Hash;
                }
                DataQualityRelationValidation desk::OfARuntime
                {
                  query: |#>{desk::DB.BOOK}#->from(desk::RT);
                  validations: [ { name: 'a "book", named'; assertion: row|$row.NAME->isNotEmpty(); type: ROW_LEVEL; } ];
                }
                DataQualityRelationValidation desk::Misspelt
                {
                  query: |#>{desk::DB.BOOK}#->from(desk::RT);
                  validations: [ { name: 'named'; assertion: row|$row.NOM->isNotEmpty(); type: ROW_LEVEL; } ];
                }

                ###Pure
                function desk::trades(): meta::pure::metamodel::relation::Relation<Any>[1] { #I{desk::Trades.TRADES}#->latest() }
                """);
        Files.writeString(model.resolve("classes.pure"), """
                ###Pure
                Class desk::Trade [ quantityIsPositive: $this.qty > 0, hasADesk: $this.desk->isNotEmpty() ]
                { id: Integer[1]; qty: Integer[1]; desk: String[0..1]; }

                ###Mapping
                Mapping desk::OfTrades
                ( *desk::Trade: Relation { ~func desk::trades():Relation<Any>[1] id: ID, qty: QTY, desk: DESK } )

                ###DataQualityValidation
                DataQualityValidation desk::TradeObjects
                {
                  context: fromMappingAndRuntime(desk::OfTrades, desk::OnFile);
                  validationTree: $[ desk::Trade<quantityIsPositive, hasADesk>{ id } ]$;
                }
                DataQualityValidation desk::AnyTrade
                {
                  context: fromMappingAndRuntime(desk::OfTrades, desk::OnFile);
                  validationTree: $[ desk::Trade{ id } ]$;
                }
                """);
        Files.writeString(model.resolve("databases.pure"), """
                ###Relational
                Database desk::DB ( Table BOOK ( ID INTEGER PRIMARY KEY, NAME VARCHAR(20) ) )

                ###Connection
                RelationalDatabaseConnection desk::File
                {
                  store: desk::DB; type: DuckDB; specification: DuckDB { path: '%s'; }; auth: Test;
                }
                RelationalDatabaseConnection desk::Server
                {
                  store: desk::DB; type: Postgres; specification: Static { name: 'lake'; host: '127.0.0.1'; port: 1; };
                  auth: UserNamePassword
                  {
                    baseVaultReference: 'LAKE_'; userNameVaultReference: 'USER'; passwordVaultReference: 'PASSWORD';
                  };
                }
                RelationalDatabaseConnection desk::Memory
                {
                  store: desk::DB; type: DuckDB; specification: DuckDB { }; auth: Test;
                }

                ###Runtime
                Runtime desk::RT { mappings: []; connections: [ desk::DB: [ c: desk::Memory ] ]; }

                ###Data
                Data desk::Books { Relational #{ default.BOOK: 'ID,NAME\\n1,spot\\n2,---null---\\n'; }# }
                """.formatted(dir.resolve("history.duckdb").toString().replace('\\', '/')));
    }

    private List<String> args(String... more) {
        List<String> args = new ArrayList<>(List.of("--model", model.toString()));
        args.addAll(List.of(more));
        return args;
    }

    private void refused(int code, String words, List<String> args) {
        Answer answer = check(args);
        assertEquals(code, answer.code(), answer.err());
        assertEquals("", answer.out());
        assertTrue(answer.err().startsWith("ERROR: ") && answer.err().contains(words), words + " in: " + answer.err());
    }

    private void load(String rows) throws IOException {
        Path trades = Files.writeString(dir.resolve("trades.csv"), "ID,QTY,DESK\n" + rows);
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(said, true, StandardCharsets.UTF_8);
        assertEquals(LoadCommand.LANDED, LoadCommand.run(new String[] {"load", "--model", model.toString(), "--deployment",
            "desk::OnFile", "--ingest", "desk::Trades", "--file", "TRADES=" + trades}, Map.of(), out, out), said.toString(
                    StandardCharsets.UTF_8));
    }

    /** The design page's example: what breaks each validation, then the rows, and a code of 1; once a load has put them
     *  right, none and a code of 0. */
    @Test
    void aCheckCountsWhatBreaksEachValidationAndPrintsTheRowsAskedFor() throws Exception {
        DeployCommandTest.deployed(model, "desk::OnFile");
        load("1,10,RATES\n2,-5,FX\n3,7,\n4,0,RATES\n6,,FX\n");
        List<String> rule = args("--rule", "desk::TradeRules", "--deployment", "desk::OnFile");
        String counts = COUNTS + "quantityIsPositive,3\r\neveryTradeHasADesk,1\r\n";
        assertEquals(new Answer(CheckCommand.BROKEN, counts, ""), check(rule));
        List<String> rows = new ArrayList<>(rule);
        rows.addAll(List.of("--rows", "10"));
        Answer shown = check(rows);
        assertEquals(CheckCommand.BROKEN, shown.code(), shown.err());
        String head = counts + "\r\nDESK,DQ_LOGICAL_DEFECT_ID,DQ_RULE_NAME,ID,QTY\r\n";
        assertTrue(shown.out().startsWith(head), shown.out());
        // which rows are shown first is the database's choice
        assertEquals(List.of(",8797b2b01a8f8ae32893bb5786d83909,everyTradeHasADesk,3,",
                "FX,351613850f42230bed1801f0d8e5f5f4,quantityIsPositive,6,",
                "FX,fbe89212b7177108a8ab3e46a6be2a4d,quantityIsPositive,2,-5",
                "RATES,dfc0bbd03f80815da888344f53c8c8a2,quantityIsPositive,4,0"),
                shown.out().substring(head.length()).lines().sorted().toList());
        rows.set(rows.size() - 1, "1");
        assertEquals(head.lines().count() + 2, check(rows).out().lines().count(), "a row for each validation, and every count");

        load("1,10,RATES\n2,5,FX\n");
        assertEquals(new Answer(CheckCommand.CLEAN, CLEAN, ""), check(rule));
        assertEquals(new Answer(CheckCommand.CLEAN, CLEAN + "\r\nDESK,DQ_LOGICAL_DEFECT_ID,DQ_RULE_NAME,ID,QTY\r\n", ""),
                check(rows));
    }

    /** A comparison counts by its own name, and prints what it holds of each side: what a batch changed of the first, here of
     *  a dataset as it was against a data product's access point. */
    @Test
    void aComparisonPrintsWhatEachSideHolds() throws Exception {
        DeployCommandTest.deployed(model, "desk::OnFile");
        load("1,10,RATES\n2,-5,FX\n3,7,\n");
        List<String> rule = args("--rule", "desk::SinceTheFirst", "--deployment", "desk::OnFile");
        assertEquals(new Answer(CheckCommand.CLEAN, COUNTS + "SinceTheFirst,0\r\n", ""), check(rule));
        load("1,10,RATES\n2,5,FX\n4,1,FX\n");
        assertEquals(new Answer(CheckCommand.BROKEN, COUNTS + "SinceTheFirst,3\r\n", ""), check(rule));
        rule.addAll(List.of("--rows", "10"));
        Answer shown = check(rule);
        assertEquals(CheckCommand.BROKEN, shown.code(), shown.err());
        String head = COUNTS + "SinceTheFirst,3\r\n\r\nDIGEST_SOURCE,DIGEST_TARGET,ID_SOURCE,ID_TARGET,ROWS_SOURCE,ROWS_TARGET,"
                + "QTY_SOURCE,QTY_TARGET,DESK_SOURCE,DESK_TARGET,DQ_RULE_NAME,DQ_LOGICAL_DEFECT_ID\r\n";
        assertTrue(shown.out().startsWith(head), shown.out());
        assertEquals(List.of("#,#,2,2,1,1,-5,5,FX,FX,SinceTheFirst,#", "#,,3,,1,0,7,,,,SinceTheFirst,#",
                ",#,,4,0,1,,1,,FX,SinceTheFirst,#"), shown.out().substring(head.length()).replaceAll("[0-9a-f]{32}", "#").lines()
                        .sorted().toList());
    }

    /** A rule on a class: how many objects break each constraint it names, then those objects, one a line, as JSON. Its
     *  class is mapped over the dataset, so the deployment is where it says it runs. */
    @Test
    void aRuleOnAClassPrintsTheObjectsThatBreakIt() throws Exception {
        DeployCommandTest.deployed(model, "desk::OnFile");
        load("1,10,RATES\n2,-5,\n3,7,\n6,,FX\n");
        List<String> rule = args("--rule", "desk::TradeObjects");
        List<String> rows = new ArrayList<>(rule);
        rows.addAll(List.of("--rows", "10"));
        String counts = COUNTS + "quantityIsPositive,2\r\nhasADesk,2\r\n";
        assertEquals(new Answer(CheckCommand.BROKEN, counts, ""), check(rule));
        Answer shown = check(rows);
        assertEquals(CheckCommand.BROKEN, shown.code(), shown.err());
        assertTrue(shown.out().startsWith(counts + "\r\n{"), shown.out());
        String defect = "{\"id\":\"%s\",\"externalId\":null,\"message\":\"%s\",\"enforcementLevel\":\"Error\",\"ruleType\":"
                + "\"ClassConstraint\",\"ruleDefinerPath\":\"desk::Trade\",\"path\":[]}";
        String positive = defect.formatted("quantityIsPositive", "Constraint :[quantityIsPositive] violated in the Class Trade");
        String desk = defect.formatted("hasADesk", "Constraint :[hasADesk] violated in the Class Trade");
        assertEquals(List.of("{\"defects\":[" + desk + "],\"value\":{\"id\":3,\"desk\":null,\"qty\":7}}",
                "{\"defects\":[" + positive + "," + desk + "],\"value\":{\"id\":2,\"desk\":null,\"qty\":-5}}",
                "{\"defects\":[" + defect.formatted("quantityIsPositive", "Unable to evaluate constraint [quantityIsPositive]: data"
                        + " not available - check your mappings") + "],\"value\":{\"id\":6,\"desk\":\"FX\",\"qty\":null}}"),
                shown.out().substring(counts.length() + 2).lines().sorted().toList());

        load("1,10,RATES\n2,5,FX\n");
        String clean = COUNTS + "quantityIsPositive,0\r\nhasADesk,0\r\n";
        assertEquals(new Answer(CheckCommand.CLEAN, clean, ""), check(rule));
        assertEquals(new Answer(CheckCommand.CLEAN, clean + "\r\n", ""), check(rows));
        // one that names no constraint would never have a break
        refused(CheckCommand.BROKEN, "names no constraint", args("--rule", "desk::AnyTrade"));
        refused(CheckCommand.BROKEN, "names no constraint", args("--rule", "desk::AnyTrade", "--rows", "10"));
    }

    /** A rule whose query says where it runs is given no deployment; its database is made as the server makes it. */
    @Test
    void aRuleThatSaysWhereItRunsIsCheckedThere() {
        assertEquals(new Answer(CheckCommand.BROKEN, COUNTS + "\"a \"\"book\"\", named\",1\r\n", ""), check(args("--rule",
                "desk::OfARuntime")));
        refused(CheckCommand.BROKEN, "runs on 'desk::RT', as it says itself, and 'desk::OnFile' was named too",
                args("--rule", "desk::OfARuntime", "--deployment", "desk::OnFile"));
    }

    @Test
    void whyACheckAnswersNothing() {
        List<String> rule = args("--rule", "desk::TradeRules", "--deployment", "desk::OnFile");
        refused(CheckCommand.BROKEN, "history.duckdb does not exist", rule);
        assertFalse(Files.exists(dir.resolve("history.duckdb")), "a check makes no database");
        refused(CheckCommand.BROKEN, "names no place to run", args("--rule", "desk::TradeRules"));
        refused(CheckCommand.BROKEN, "the model has no deployment 'desk::Nowhere'", args("--rule", "desk::TradeRules",
                "--deployment", "desk::Nowhere"));
        refused(CheckCommand.BROKEN, "Can't find data quality rule 'desk::Nothing'", args("--rule", "desk::Nothing"));
        refused(CheckCommand.BROKEN, "NOM", args("--rule", "desk::Misspelt"));
        // the user and the password are the values of the variables the model names
        refused(CheckCommand.BROKEN, "connection 'desk::Server' signs in with the environment variable LAKE_USER, which is not"
                + " set", args("--rule", "desk::TradeRules", "--deployment", "desk::OnServer"));
    }

    @Test
    void aWrongCommandLineSaysWhatIsWrong() {
        for (String[] wrong : new String[][] {{"check takes no --ingest", "--ingest", "desk::Trades"},
                {"check takes no 8080", "8080"}, {"--rows names nothing", "--rows"}, {"--rows ten is no number of rows", "--rows",
                    "ten"}, {"--rows 0 is no number of rows", "--rows", "0"}, {"check takes one --rule", "--rule",
                        "desk::OfARuntime"}}) {
            List<String> args = args("--rule", "desk::TradeRules");
            args.addAll(List.of(wrong).subList(1, wrong.length));
            refused(CheckCommand.NOT_UNDERSTOOD, wrong[0], args);
        }
        refused(CheckCommand.NOT_UNDERSTOOD, "check needs a --model", List.of("--rule", "desk::TradeRules"));
        refused(CheckCommand.NOT_UNDERSTOOD, "check needs --rule", args());
        assertEquals(new Answer(CheckCommand.CLEAN, CheckCommand.USAGE + System.lineSeparator(), ""), check(List.of("--help")));
    }

    @Test
    void aServersCommandLineAsksForNoCheck() {
        for (String line : List.of("", "8080", "--help", "--query-store check", "8080 --engine check",
                "load --model m --deployment check")) {
            assertFalse(CheckCommand.asked(line.isEmpty() ? new String[0] : line.split(" ")), line);
        }
    }
}
