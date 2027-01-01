// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.duckdb.DuckDatabase;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A BUDGET PER ENGINE (the serving path's step 6): an in-process DuckDB opened with its share of the machine's memory
 * where the server shares it ({@code --max-queries} ways), the database's own default where nothing does (a test), and
 * a folder of its own to spill to, so a load past its memory spills and does not fail (measured 2026-12-13: with no
 * folder, "Out of Memory Error").
 */
class DuckDbEngineBudgetTest {

    private static String setting(Sessions.Session s, String name) {
        return Fixture.on(s, DatabaseType.DuckDB).texts("SELECT current_setting('" + name + "')").get(0).get(0);
    }

    /** The memory DuckDB says it takes where it is opened with {@code limit} (null: its own default). */
    private static String memoryOf(@com.legend.base.Nullable String limit) throws Exception {
        DuckDbSessions.library();
        try (DuckDatabase d = DuckDatabase.memory(limit == null ? java.util.Map.of()
                : java.util.Map.of("memory_limit", limit));
                Sessions.Session s = DuckDbSessions.owned(d.connect())) {
            return setting(s, "memory_limit");
        }
    }

    /** A private instance, as the connector opens one. */
    private static Sessions.Session opened() throws Exception {
        return DuckDbConnector.INSTANCE.privateSession(null);
    }

    @Test
    void anEngineTakesItsShare_orTheDatabasesOwnWhereNothingShares() throws Exception {
        int was = com.legend.base.EngineShare.ways();
        Path spills = Path.of(System.getProperty("java.io.tmpdir"), "legend-lite-duckdb");
        try {
            com.legend.base.EngineShare.set(0);
            try (Sessions.Session alone = opened(); Sessions.Session other = opened()) {
                assertEquals(memoryOf(null), setting(alone, "memory_limit"), "nothing shared: the database's own");
                assertTrue(Path.of(setting(alone, "temp_directory")).startsWith(spills), setting(alone, "temp_directory"));
                assertNotEquals(setting(alone, "temp_directory"), setting(other, "temp_directory"),
                        "each engine spills to a folder of its own");
            }
            com.legend.base.EngineShare.set(4);
            long share = DuckDbConnector.engineMemory();
            assertTrue(share > 0);
            try (Sessions.Session shared = opened()) {
                assertEquals(memoryOf(share + "B"), setting(shared, "memory_limit"), "a quarter of the budget");
                assertNotEquals(memoryOf(null), setting(shared, "memory_limit"));
            }
        } finally {
            com.legend.base.EngineShare.set(was);
        }
    }

    @Test
    void aLoadPastItsShareSpills_andItsFolderGoesWithIt() throws Exception {
        int was = com.legend.base.EngineShare.ways();
        try {
            // a share of about 64 MiB: the machine's budget, 64 MiB a way
            com.legend.base.EngineShare.set(0);
            long machine = ((com.sun.management.OperatingSystemMXBean)
                    java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize();
            com.legend.base.EngineShare.set((int) (machine / 5 * 4 / (64L << 20)));
            String folder;
            try (Sessions.Session c = opened()) {
                Fixture s = Fixture.on(c, DatabaseType.DuckDB);
                folder = setting(c, "temp_directory");
                // some 400 MB of text: six times the share
                s.execute("CREATE TABLE big AS SELECT i, md5(CAST(i AS VARCHAR)) AS n FROM range(12000000) t(i)");
                assertEquals("12000000", s.texts("SELECT count(*) FROM big").get(0).get(0),
                        "the load spilled, and is whole");
                assertTrue(Files.isDirectory(Path.of(folder)), "it spilled to its folder");
            }
            assertFalse(Files.exists(Path.of(folder)), "the folder goes with its engine");
        } finally {
            com.legend.base.EngineShare.set(was);
        }
    }
}
