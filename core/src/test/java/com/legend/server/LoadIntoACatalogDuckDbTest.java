// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.exec.DuckDbExtensions;
import com.legend.exec.Polaris;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The server program's {@code load} into Iceberg tables of a catalog, by DuckDB. What a batch does there is
 *  {@code exec.HistoryLoadsDuckDbIcebergTest}'s. */
class LoadIntoACatalogDuckDbTest {

    static {
        DuckDbExtensions.given();
    }

    private static final Map<String, String> SIGNS_IN = Map.of("LAKE_ID", Polaris.ID, "LAKE_SECRET", Polaris.SECRET);

    @TempDir
    Path dir;

    /** One of the files in {@code folder} is left with a first column no reader can read. A load reads only which batch each
     *  row came in; the joining reads the rows whole. */
    private static void spoilTheFirstColumn(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder);
                RandomAccessFile file = new RandomAccessFile(files.filter(f -> f.toString().endsWith(".parquet")).sorted()
                        .findFirst().orElseThrow().toFile(), "rw")) {
            byte[] noPage = new byte[16];
            Arrays.fill(noPage, (byte) 0xFF);
            file.seek("PAR1".length());
            file.write(noPage);
        }
    }

    /** A load whose table's files cannot be joined after has landed all the same: it says so, and why. */
    @Test
    void aLoadWhoseFilesCannotBeJoinedHasLandedAndSaysSo() throws Exception {
        Path lake = dir.resolve("lake");
        Path model = Files.writeString(dir.resolve("model.pure"), """
                ###Lakehouse
                Ingest desk::Trades Delta<CSV(parseHeader=true)> writeMode=AppendOnly [ TRADES( ID: BigInt ); ]
                Deployment desk::InALake
                {
                  deploys: [ desk::Trades ]; history: desk::Duck as Iceberg(catalog=desk::Lake, namespace='desk');
                }
                ###Relational
                Database desk::DB ( )
                ###Connection
                RelationalDatabaseConnection desk::Duck
                {
                  store: desk::DB; type: DuckDB; specification: DuckDB { path: '%s'; }; auth: Test;
                }
                RelationalDatabaseConnection desk::Lake
                {
                  store: desk::DB; type: Iceberg; specification: Iceberg { uri: '%s'; warehouse: '%s'; };
                  auth: UserNamePassword { userNameVaultReference: 'LAKE_ID'; passwordVaultReference: 'LAKE_SECRET'; };
                }
                """.formatted(dir.resolve("desk.duckdb").toString().replace('\\', '/'), Polaris.uri(), Polaris.warehouse(lake)));
        ByteArrayOutputStream making = new ByteArrayOutputStream();
        assertEquals(DeployCommand.DEPLOYED, DeployCommand.run(new String[] { "deploy", "--model", model.toString(), "--deployment",
            "desk::InALake" }, SIGNS_IN, new PrintStream(making, true, StandardCharsets.UTF_8), new PrintStream(making, true,
                    StandardCharsets.UTF_8)), making.toString(StandardCharsets.UTF_8));
        for (int batch = 1; batch <= 20; batch++) {
            if (batch == 20) {
                spoilTheFirstColumn(lake.resolve("desk/trades/data"));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            String[] load = { "load", "--model", model.toString(), "--deployment", "desk::InALake", "--ingest", "desk::Trades",
                "--file", "TRADES=" + Files.writeString(dir.resolve("trades.csv"), "ID\n" + batch + "\n") };
            int code = LoadCommand.run(load, SIGNS_IN, new PrintStream(out,
                    true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
            String said = err.toString(StandardCharsets.UTF_8);
            assertEquals(LoadCommand.LANDED, code, said);
            assertEquals(List.of("dataset,batch,already_landed,incoming,inserted,updated,terminated", "TRADES," + batch
                    + ",false,1,1,0,0"), out.toString(StandardCharsets.UTF_8).lines().toList());
            assertTrue(batch < 20 ? said.isEmpty() : said.startsWith("WARNING: the small files of the table TRADES"
                    + " are not compacted: ") && said.lines().count() == 1, batch + ": " + said);
        }
    }
}
