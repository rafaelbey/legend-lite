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

/** The server program's {@code load}: its command line, what it prints and the code it ends with. What a batch does is
 *  {@code exec.HistoryLoads}'s. */
class LoadCommandTest {

    @TempDir
    Path dir;

    private Path model;

    /** What one run of the command answered. */
    private record Answer(int code, String out, String err) {
    }

    private static Answer load(Map<String, String> environment, List<String> args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        List<String> line = new ArrayList<>(List.of("load"));
        line.addAll(args);
        assertTrue(LoadCommand.asked(line.toArray(String[]::new)));
        int code = LoadCommand.run(line.toArray(String[]::new), environment, new PrintStream(out, true,
                StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Answer(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private Path file(String name, String text) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }

    @BeforeEach
    void aModelInAFolder() throws IOException {
        model = dir.resolve("model");
        file("model/desk/trades.pure", """
                ###Lakehouse
                Ingest desk::Trades Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=AppendOnly
                [ TRADES( ID: Varchar(20)[1], QTY: BigInt ) pk=[ ID ]; 'Late notes'( ID: Varchar(20)[1] ); ]
                """);
        file("model/history.pure", """
                ###Lakehouse
                Ingest desk::Held Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned
                [ LONG( ID: BigInt[1] ) pk=[ ID ]; SHORT( ID: BigInt[1] ) pk=[ ID ]; ]
                Deployment desk::OnFile { deploys: [ desk::Trades, desk::Held ]; history: desk::File; }
                Deployment desk::OnServer { deploys: [ desk::Trades ]; history: desk::Server; }
                Deployment desk::OnAccount { deploys: [ desk::Trades ]; history: desk::Account; }

                ###Relational
                Database desk::DB ( )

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
                RelationalDatabaseConnection desk::Account
                {
                  store: desk::DB; type: Snowflake;
                  specification: Snowflake { name: 'LAKE'; account: 'acme'; warehouse: 'WH'; region: 'us-east-2'; };
                  auth: SnowflakePublic
                  {
                    publicUserName: 'loader'; privateKeyVaultReference: 'LAKE_KEY'; passPhraseVaultReference: 'LAKE_WORDS';
                  };
                }
                """.formatted(dir.resolve("history.duckdb").toString().replace('\\', '/')));
        file("model/readme.txt", "no model");
    }

    private List<String> args(String deployment, String trades, String notes, String... more) throws IOException {
        List<String> args = new ArrayList<>(List.of("--model", model.toString(), "--deployment", deployment, "--ingest",
                "desk::Trades", "--file", "TRADES=" + file("trades.csv", trades), "--file", "Late notes="
                        + file("late notes.csv", notes)));
        args.addAll(List.of(more));
        return args;
    }

    private void refused(int code, String words, Map<String, String> environment, List<String> args) {
        Answer answer = load(environment, args);
        assertEquals(code, answer.code(), answer.err());
        assertEquals("", answer.out());
        assertTrue(answer.err().startsWith("ERROR: ") && answer.err().contains(words), words + " in: " + answer.err());
    }

    @Test
    void aDeliveryLandsOnceAndSaysSo() throws Exception {
        DeployCommandTest.deployed(model, "desk::OnFile");
        List<String> monday = args("desk::OnFile", "ID,QTY\na,1\nb,2\n", "ID\n", "--may-be-empty", "Late notes");
        String said = "dataset,batch,already_landed,incoming,inserted,updated,terminated\r\n"
                + "Late notes,1,%1$s,0,0,0,0\r\nTRADES,1,%1$s,2,2,0,0\r\n";
        assertEquals(new Answer(LoadCommand.LANDED, said.formatted("false"), ""), load(Map.of(), monday));
        assertEquals(new Answer(LoadCommand.LANDED, said.formatted("true"), ""), load(Map.of(), monday));
        monday.addAll(List.of("--request", "eod"));
        assertEquals(new Answer(LoadCommand.LANDED, said.formatted("false").replace(",1,", ",2,"), ""), load(Map.of(),
                monday));
        refused(LoadCommand.REFUSED, "the request eod has landed with other files", Map.of(), args("desk::OnFile",
                "ID,QTY\nc,3\n", "ID\n", "--request", "eod"));
    }

    /** What a batch says of itself is the command's {@code --attributes}: the same again has landed, another is refused. */
    @Test
    void aDeliverySaysWhatItIs() throws Exception {
        file("model/info.pure", "Class desk::Info { day: StrictDate[1]; }");
        file("model/noted.pure", """
                ###Lakehouse
                Ingest desk::Noted Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=AppendOnly
                    batchAttributesType=desk::Info
                [ NOTED( ID: Varchar(20)[1] ) pk=[ ID ]; ]
                Deployment desk::NotedOnFile { deploys: [ desk::Noted ]; history: desk::File; }
                """);
        DeployCommandTest.deployed(model, "desk::NotedOnFile");
        List<String> noted = List.of("--model", model.toString(), "--deployment", "desk::NotedOnFile", "--ingest",
                "desk::Noted", "--file", "NOTED=" + file("noted.csv", "ID\na\n"));
        String said = "dataset,batch,already_landed,incoming,inserted,updated,terminated\r\nNOTED,1,%s,1,1,0,0\r\n";
        for (String landed : List.of("false", "true")) {
            assertEquals(new Answer(LoadCommand.LANDED, said.formatted(landed), ""), load(Map.of(), and(noted,
                    "--attributes", "{\"day\": \"2026-12-24\"}")));
        }
        refused(LoadCommand.REFUSED, "has landed with other batch attributes", Map.of(), and(noted, "--attributes",
                "{\"day\": \"2026-12-25\"}"));
        refused(LoadCommand.REFUSED, "has landed with other batch attributes", Map.of(), noted);
        refused(LoadCommand.NOT_UNDERSTOOD, "--attributes 2026-12-24 is no JSON", Map.of(), and(noted, "--attributes",
                "2026-12-24"));
        refused(LoadCommand.NOT_UNDERSTOOD, "--attributes [1] is no JSON object", Map.of(), and(noted, "--attributes",
                "[1]"));
    }

    /** A file without a row lands where the command says that its dataset may have none, each by its name. */
    @Test
    void anEmptyFileLandsWhereItMay() throws Exception {
        DeployCommandTest.deployed(model, "desk::OnFile");
        String some = file("some.csv", "ID\n1\n2\n").toString();
        String none = file("none.csv", "ID\n").toString();
        List<String> held = List.of("--model", model.toString(), "--deployment", "desk::OnFile", "--ingest", "desk::Held");
        String said = "dataset,batch,already_landed,incoming,inserted,updated,terminated\r\n";
        assertEquals(new Answer(LoadCommand.LANDED, said + "LONG,1,false,2,2,0,0\r\nSHORT,1,false,2,2,0,0\r\n", ""),
                load(Map.of(), and(held, "--file", "LONG=" + some, "--file", "SHORT=" + some)));
        List<String> empty = and(held, "--file", "LONG=" + none, "--file", "SHORT=" + none);
        refused(LoadCommand.REFUSED, "the file 'none.csv' is empty: say that it may be (--may-be-empty LONG)", Map.of(),
                empty);
        refused(LoadCommand.REFUSED, "the file 'none.csv' is empty: say that it may be (--may-be-empty SHORT)", Map.of(), and(empty, "--may-be-empty", "LONG"));
        refused(LoadCommand.REFUSED, "was told that [WIDE] may be empty", Map.of(), and(empty, "--may-be-empty", "WIDE"));
        assertEquals(new Answer(LoadCommand.LANDED, said + "LONG,2,false,0,0,0,2\r\nSHORT,2,false,0,0,0,2\r\n", ""),
                load(Map.of(), and(empty, "--may-be-empty", "LONG", "--may-be-empty", "SHORT")));
    }

    /** A dataset's files are named one by one, and are one delivery, which has as many rows as the command says. */
    @Test
    void severalFilesAreOneDelivery() throws Exception {
        DeployCommandTest.deployed(model, "desk::OnFile");
        List<String> three = args("desk::OnFile", "ID,QTY\na,1\nb,2\n", "ID\nn\n", "--file", "TRADES=" + file("amer.csv",
                "ID,QTY\nc,3\n"), "--file", "TRADES=" + file("apac.csv", "ID,QTY\nd,4\n"));
        refused(LoadCommand.REFUSED, "the files of TRADES have 4 rows, and 5 were sent", Map.of(), and(three, "--rows",
                "TRADES=5"));
        refused(LoadCommand.NOT_UNDERSTOOD, "--rows says twice how many rows TRADES has", Map.of(), and(three, "--rows",
                "TRADES=4", "--rows", "TRADES=5"));
        assertEquals(new Answer(LoadCommand.LANDED, "dataset,batch,already_landed,incoming,inserted,updated,terminated\r\n"
                + "Late notes,1,false,1,1,0,0\r\nTRADES,1,false,4,4,0,0\r\n", ""), load(Map.of(), and(three, "--rows",
                        "TRADES=4", "--rows", "Late notes=1")));
    }

    /** Files of one name are told apart by as much of their paths as it takes, and by no more. */
    @Test
    void filesOfOneNameAreToldByTheirFolders() {
        Path day = Path.of("home", "me", "eod");
        List<Path> files = List.of(day.resolve("emea").resolve("trades.csv"), day.resolve("amer").resolve("trades.csv"),
                day.resolve("prices.csv"));
        assertEquals(List.of("emea/trades.csv", "amer/trades.csv", "prices.csv"), files.stream().map(LoadCommand.told(files)
                ::get).toList());
        List<Path> deeper = List.of(day.resolve("1").resolve("emea").resolve("t.csv"), day.resolve("2").resolve("emea").resolve(
                "t.csv"), Path.of("t.csv"));
        assertEquals(List.of("1/emea/t.csv", "2/emea/t.csv", "t.csv"), deeper.stream().map(LoadCommand.told(deeper)::get)
                .toList());
    }

    private static List<String> and(List<String> args, String... more) {
        List<String> all = new ArrayList<>(args);
        all.addAll(List.of(more));
        return all;
    }

    @Test
    void whyADeliveryLandsNothing() throws Exception {
        refused(LoadCommand.REFUSED, "desk::Nowhere", Map.of(), args("desk::Nowhere", "ID,QTY\n", "ID\n"));
        List<String> two = List.of("--model", model.toString(), "--deployment", "desk::OnFile", "--ingest",
                "desk::Trades", "--file", "TRADES=" + dir.resolve("gone.csv"));
        refused(LoadCommand.REFUSED, "gone.csv: no such file", Map.of(), two);
        file("gone.csv", "ID,QTY\n");
        refused(LoadCommand.REFUSED, "takes a file, or more, for each dataset the deployment desk::OnFile lands of it", Map.of(), two);
        assertFalse(Files.exists(dir.resolve("history.duckdb")), "no session was opened");
        refused(LoadCommand.REFUSED, "desk::Trades has no table TRADES yet: deploy desk::OnFile first", Map.of(),
                args("desk::OnFile", "ID,QTY\na,1\n", "ID\n"));
        DeployCommandTest.deployed(model, "desk::OnFile");
        refused(LoadCommand.REFUSED, "has no column QTY: say that it may be missing (--may-be-missing QTY)", Map.of(),
                args("desk::OnFile", "ID,PX\na,1\n", "ID\n"));

        List<String> good = args("desk::OnFile", "ID,QTY\n", "ID\n");
        file("model/again.pure", "###Lakehouse\nIngest desk::Trades Delta<CSV> [ T( ID: BigInt ); ]\n");
        refused(LoadCommand.REFUSED, "Duplicated element 'desk::Trades'", Map.of(), good);
        file("model/again.pure", "Class desk::Broken {\n  id Integer[1];\n}\n");
        refused(LoadCommand.REFUSED, "again.pure [2:", Map.of(), good);
        // an ingest's tag is one its profile has, however the model was read before
        file("model/again.pure", "Profile lake::landing { tags: [keepAtLeast]; }\n");
        Path held = dir.resolve("model/history.pure");
        Files.writeString(held, Files.readString(held).replace("Ingest desk::Held", "Ingest {lake::landing.keepAtLeest = '50%'}"
                + " desk::Held"));
        refused(LoadCommand.REFUSED, "Can't find tag 'keepAtLeest' in profile 'lake::landing'", Map.of(), good);
        for (String missing : List.of("nowhere", "empty")) {
            Files.createDirectories(dir.resolve("empty"));
            good.set(1, dir.resolve(missing).toString());
            refused(LoadCommand.REFUSED, "--model " + dir.resolve(missing) + ": no ", Map.of(), good);
        }
    }

    /** A file named by its address is nobody's here to read: the load is planned without it, and refused where it is not one
     *  its database reads by itself, or where the load has no id of its own. */
    @Test
    void aFileIsNamedByItsAddress() {
        List<String> args = List.of("--model", model.toString(), "--deployment", "desk::OnAccount", "--ingest", "desk::Trades",
                "--address", "TRADES=@LANDING/2026-12-22/trades.csv", "--address", "Late notes=s3://bucket/late notes.csv");
        refused(LoadCommand.REFUSED, "the file of TRADES is at @LANDING/2026-12-22/trades.csv, which legend-lite does not read"
                + " itself: the load needs an id of its own (request)", Map.of(), args);
        refused(LoadCommand.REFUSED, "signs in with the environment variable LAKE_KEY, which is not set", Map.of(), and(args,
                "--request", "eod-2026-12-22"));
        List<String> onFile = and(args, "--request", "eod-2026-12-22");
        onFile.set(3, "desk::OnFile");
        refused(LoadCommand.REFUSED, "on a DuckDB database a load reads no file by its address yet", Map.of(), onFile);
    }

    /** The user and the password are the values of the variables the model names; none is set, or one is and no server
     *  answers. */
    @Test
    void theEnvironmentSignsIn() throws Exception {
        List<String> args = args("desk::OnServer", "ID,QTY\n", "ID\n");
        String words = "connection 'desk::Server' signs in with the environment variable ";
        refused(LoadCommand.REFUSED, words + "LAKE_USER, which is not set", Map.of("USER", "someone"), args);
        refused(LoadCommand.REFUSED, words + "LAKE_PASSWORD, which is not set", Map.of("LAKE_USER", "loader",
                "LAKE_PASSWORD", " "), args);
        Answer nobody = load(Map.of("LAKE_USER", "loader", "LAKE_PASSWORD", "its secret"), args);
        assertEquals(LoadCommand.REFUSED, nobody.code());
        assertTrue(nobody.err().contains("127.0.0.1:1"), nobody.err());
        assertFalse(nobody.err().contains("its secret"), nobody.err());
    }

    /** Snowflake's driver is no part of the program, and is asked for by name once the key is there to sign in with. */
    @Test
    void aMissingDriverIsAskedForByName() throws Exception {
        List<String> args = args("desk::OnAccount", "ID,QTY\n", "ID\n");
        refused(LoadCommand.REFUSED, "connection 'desk::Account' signs in with the environment variable LAKE_KEY, which is not"
                + " set", Map.of(), args);
        refused(LoadCommand.REFUSED, "the class path has no JDBC driver for Snowflake: add its jar", Map.of("LAKE_KEY", "k",
                "LAKE_WORDS", "w"), args);
    }

    @Test
    void aWrongCommandLineSaysWhatIsWrong() throws Exception {
        List<String> good = args("desk::OnFile", "ID,QTY\n", "ID\n");
        for (String[] wrong : new String[][] {{"--port", "load takes no --port"}, {"8080", "load takes no 8080"},
                {"--request", "--request names nothing"}}) {
            List<String> args = new ArrayList<>(good);
            args.add(wrong[0]);
            refused(LoadCommand.NOT_UNDERSTOOD, wrong[1], Map.of(), args);
        }
        for (String[] wrong : new String[][] {{"--file", "TRADES", "--file TRADES is no DATASET=PATH"},
                {"--rows", "TRADES=many", "--rows TRADES=many is no DATASET=NUMBER"},
                {"--address", "@LANDING/more.csv", "--address @LANDING/more.csv is no DATASET=ADDRESS"},
                {"--address", "MORE=s3://bucket/more.csv?X-Amz-Signature=x", "a URL with a query string carries its token"},
                {"--deployment", "desk::OnServer", "load takes one --deployment"},
                {"--duckdb-library", "nowhere.so", "--duckdb-library nowhere.so: no such file"}}) {
            List<String> args = new ArrayList<>(good);
            args.addAll(List.of(wrong[0], wrong[1]));
            refused(LoadCommand.NOT_UNDERSTOOD, wrong[2], Map.of(), args);
        }
        for (int i = 0; i < 6; i += 2) {
            List<String> args = new ArrayList<>(good);
            String option = args.remove(i);
            args.remove(i);
            refused(LoadCommand.NOT_UNDERSTOOD, "load needs " + (i == 0 ? "a " : "") + option, Map.of(), args);
        }
        refused(LoadCommand.NOT_UNDERSTOOD, "load needs a --file", Map.of(), good.subList(0, 6));
        Answer help = load(Map.of(), List.of("--help"));
        assertEquals(new Answer(LoadCommand.LANDED, LoadCommand.USAGE + System.lineSeparator(), ""), help);
    }

    @Test
    void aServersCommandLineAsksForNoLoad() {
        for (String line : List.of("", "8080", "--help", "-h", "--query-store load", "8080 --engine load",
                "--duckdb-library lib.so 8080")) {
            assertFalse(LoadCommand.asked(line.isEmpty() ? new String[0] : line.split(" ")), line);
        }
        assertTrue(LoadCommand.asked(new String[] {"--duckdb-library", "lib.so", "load", "--help"}));
    }
}
