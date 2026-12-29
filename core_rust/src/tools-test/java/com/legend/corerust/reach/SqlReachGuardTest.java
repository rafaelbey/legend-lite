// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.legend.Compiler;
import com.legend.database.Databases;
import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.model.RelationalDataType;
import com.legend.setup.Ddl;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlQuery;
import com.legend.sql.dialect.CatalogModel;
import com.legend.sql.dialect.DdlSpelling;
import com.legend.sql.dialect.SharedRelationsInPlace;
import com.legend.sql.dialect.SqlDialect;
import com.legend.sql.dialect.WireNames;
import com.legend.testbackend.StorelessRuntime;
import com.legend.testing.Runfile;
import java.io.BufferedReader;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * THE REACH GUARD OF SQL GENERATION (the Rust port's stage S, step S2, bar item 5;
 * docs/rust-port/SQL_ENTRY_POINTS.md): under {@code --//core_rust:swap=//core_rust:sql} the product's SQL-rendering
 * paths reach NO class of main's {@code com.legend.sql.dialect} but the shared types. The test runs under the reach
 * agent ({@link ReachAgent}), which records every class of the package this JVM defines from main's jar
 * ({@code core/libsql_dialect.jar}) and every entry into one, with its caller:
 *
 * <ol>
 * <li>THE DOORS, as main's product code reaches the layer: a fixed sample of the MIR oracle's queries
 *     (//rust/oracles:mir_dump: every statement main's SQL-rendering suites render, read back by main's
 *     {@code MirJson}) rendered by every database's dialect as {@code database.Databases} gives it ({@code render} and
 *     {@code renderStatement}); every no-argument method of {@code SqlDialect} asked of each of those dialects;
 *     {@code SharedRelationsInPlace.all().rewriteRoot} (test-runner's {@code testplan.BodyDriver}'s call) over the
 *     same queries; {@code setup.Ddl.dataTypeToSqlText} and {@code DdlSpelling.engineText}; {@code CatalogModel}'s
 *     Database writer and {@code copyConversions} over every database's dialect; and a model compiled and
 *     a query planned ({@code Compiler.query(...).executionPlan}). After it, every class of the layer this JVM holds
 *     must be one of the table's {@code shared} classes ({@code SQL_REACH.tsv}: the exact list) -- the classes with
 *     the shadows' names never appear, being the overlay's -- and NO method of main's {@code SqlDialect} itself (its
 *     defaults: Java answers) may have been entered: every one is answered by a shadow, and through it by Rust.</li>
 * <li>NOT VACUOUS: one deliberate call into main's Java from this test ({@code WireNames.fold}, which nothing
 *     shadows) must be in the record, with this class as its origin.</li>
 * </ol>
 * With the flag unset (and under any layer that does not swap SQL generation) main's Java renderer answers: the test
 * says so, holds only that the agent saw it answer, and passes.
 */
class SqlReachGuardTest {

    private static final String BASE = "com.legend.sql.dialect.AnsiSqlRenderer";
    private static final String DIALECT = "com.legend.sql.dialect.SqlDialect";
    /** One query in this many is asked. */
    private static final int SAMPLE = 4;
    /** The queries asked where SQL generation is not swapped: main's Java renderer answers under the agent, slowly. */
    private static final int UNSWAPPED_QUERIES = 6;

    private static Map<String, String> reachTable() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (String[] f : LayerTables.rows("sql.reach")) {
            out.put(f[0], f[2]);
        }
        return out;
    }

    private static void quietly(Runnable door) {
        try {
            door.run();
        } catch (RuntimeException | StackOverflowError refused) {
            // a question the door refuses is still a question it was asked
        }
    }

    /** The oracle line's statement as main's MirJson reads it, or null where it does not. */
    private static SqlQuery read(String line) {
        try {
            return MirJson.readQuery((Json.Obj) ((Json.Obj) Json.parse(line)).get("mir"));
        } catch (RuntimeException unread) {
            return null;
        }
    }

    private static Set<String> held() {
        return new TreeSet<>(ReachLog.layerClasses(ReachLayer.SQL).keySet());
    }

    /** For each class, the first event that reached it from outside the layer: its origin and four frames. */
    private static String evidence(Set<String> classes) {
        StringBuilder out = new StringBuilder();
        Set<String> said = new TreeSet<>();
        for (ReachLog.Event e : ReachLog.events(ReachLayer.SQL)) {
            if (classes.contains(e.className()) && (e.kind().equals("load") || e.direct())
                    && said.add(e.className())) {
                String[] frames = e.stack().split(" < ");
                out.append("\n  ").append(e.className()).append(": ").append(e.kind()).append(' ')
                        .append(e.member()).append(" from ").append(e.origin()).append(" (").append(e.originJar())
                        .append("): ").append(String.join(" < ", List.of(frames).subList(0, Math.min(4, frames.length))));
            }
        }
        return out.toString();
    }

    @Test
    void underTheSwapNoProductPathReachesMainsSqlJava() throws IOException {
        String swap = Files.readString(Path.of(System.getProperty("core_rust.guard.swap"))).trim();
        boolean flagSwaps = ReachLayer.SQL.swappedUnder(swap);
        assertTrue(ReachLog.active() && ReachLog.records(ReachLayer.SQL),
                "the reach agent is not in this JVM (-javaagent), or does not record this layer: the guard would see"
                        + " nothing");
        Map<String, String> table = reachTable();
        List<DatabaseType> databases = Databases.implemented();

        // 1. THE DOORS
        int queries = 0;
        int asked = 0;
        int renders = 0;
        try (BufferedReader in = Files.newBufferedReader(Runfile.property("mir.dump"), StandardCharsets.UTF_8)) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                if (!line.contains("\"op\":\"query.render")) {
                    continue;
                }
                if (!flagSwaps && asked >= UNSWAPPED_QUERIES) {
                    break;
                }
                if (queries++ % SAMPLE != 0) {
                    continue;
                }
                SqlQuery query = read(line);
                if (query == null) {
                    continue;
                }
                asked++;
                for (DatabaseType database : databases) {
                    // a dialect is new for each use, as the planner takes it
                    quietly(() -> Databases.dialect(database).render(query));
                    quietly(() -> Databases.dialect(database).renderStatement(query));
                    renders += 2;
                }
                quietly(() -> SharedRelationsInPlace.all().rewriteRoot(query));
            }
        }
        assertTrue(!flagSwaps || asked > 2_000 && databases.size() >= 12, "the sample is too small to mean anything: "
                + asked + " queries on " + databases.size() + " databases");
        int facts = 0;
        for (DatabaseType database : databases) {
            SqlDialect dialect = Databases.dialect(database);
            for (Method method : SqlDialect.class.getMethods()) {
                if (method.getParameterCount() == 0 && !Modifier.isStatic(method.getModifiers())) {
                    try {
                        method.invoke(dialect);
                        facts++;
                    } catch (InvocationTargetException refused) {
                        facts++;
                    } catch (IllegalAccessException e) {
                        throw new AssertionError(e);
                    }
                }
            }
        }
        // CatalogModel's Database writer (stage S step S4, the coordinator's call 4): what planner.Boundary's three
        // catalog entry points call, asked of every database's dialect (main's class wrote dialect-dependent text
        // here; under the swap the overlay's shadow answers by the seam)
        List<CatalogModel.Column> catalogRows = List.of(
                new CatalogModel.Column("id", "BIGINT", "BIGINT", null, null, true),
                new CatalogModel.Column("Name", "VARCHAR", "VARCHAR", null, null, false));
        for (DatabaseType database : databases) {
            quietly(() -> CatalogModel.database("t::DB", "s", "T", catalogRows, Databases.dialect(database), true));
            quietly(() -> CatalogModel.database("t::DB", List.of(new CatalogModel.Table(null, "T", catalogRows,
                    false)), Databases.dialect(database)));
            quietly(() -> CatalogModel.copyConversions(catalogRows, Databases.dialect(database)));
        }
        String bigint = Ddl.dataTypeToSqlText(new RelationalDataType.BigInt());
        String sized = DdlSpelling.engineText(new SqlDdl.ColumnType.Sized("VARCHAR", 20));
        assertTrue(!bigint.isBlank() && !sized.isBlank(), "no DDL type text");
        String planned = Compiler.query(Compiler.compileModel(StorelessRuntime.with("", Databases.PLATFORM)),
                "|[3, 1, 2]->meta::pure::functions::collection::sort()->meta::pure::functions::collection::at(0)")
                .executionPlan(StorelessRuntime.RUNTIME).answerSql().statement();
        assertTrue(!planned.isBlank(), "no plan");
        Set<String> afterDoors = held();
        List<ReachLog.Event> upToDoors = ReachLog.events(ReachLayer.SQL);
        Set<String> shared = new TreeSet<>();
        table.forEach((name, reach) -> {
            if (reach.equals("shared")) {
                shared.add(name);
            }
        });
        Set<String> beyond = new TreeSet<>(afterDoors);
        beyond.removeAll(shared);
        if (flagSwaps && !beyond.isEmpty()) {
            fail("under the swap the product's SQL paths reached main's SQL Java -- " + beyond.size() + " classes"
                    + " that are not the hand-off's own types (SQL_REACH.tsv's `shared`):" + evidence(beyond));
        }

        // 2. NOT VACUOUS
        WireNames.fold("INT4");
        boolean seen = false;
        for (ReachLog.Event e : ReachLog.events(ReachLayer.SQL)) {
            seen |= e.kind().equals("enter") && e.className().equals("com.legend.sql.dialect.WireNames")
                    && e.origin().equals(SqlReachGuardTest.class.getName());
        }
        assertTrue(seen, "the agent did not record this test's own call into main's WireNames: its record is empty"
                + " or main's layer is no longer core/libsql_dialect.jar (ReachLayer.SQL)");
        assertEquals(List.of(), ReachLog.failures(), "classes the agent could not instrument");
        String undeclared = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR");
        if (undeclared != null) {
            ReachLog.dump(Path.of(undeclared));   // for core_rust/swap/reach_report.py
        }

        boolean swapped = !afterDoors.contains(BASE);
        System.out.println("SqlReachGuardTest: flag //core_rust:swap = " + swap + "; " + asked + " queries of "
                + queries + " on " + databases.size() + " databases (" + renders + " renders), " + facts
                + " no-argument SqlDialect methods asked; layer classes held after the doors " + afterDoors.size());
        if (!flagSwaps) {
            assertTrue(!swapped, "the flag names no SQL layer, yet main's AnsiSqlRenderer did not answer the doors");
            System.out.println("SqlReachGuardTest: SQL generation is NOT swapped in this build: main's Java renderer"
                    + " answered (the guard holds nothing here; it holds under --//core_rust:swap=//core_rust:sql)");
            return;
        }
        assertTrue(swapped, "the flag swaps SQL generation, yet main's AnsiSqlRenderer was loaded");

        // main's SqlDialect itself: none of its own methods (the defaults) ran
        StringBuilder defaults = new StringBuilder();
        Set<String> entered = new TreeSet<>();
        for (ReachLog.Event e : upToDoors) {
            if (!e.kind().equals("enter")) {
                continue;
            }
            if (e.className().equals(DIALECT)) {
                defaults.append("\n  ").append(e.member()).append(e.direct() ? " directly from " : " through the layer from ")
                        .append(e.origin()).append(" (").append(e.originJar()).append("): ").append(e.stack());
            }
            if (e.direct()) {
                entered.add(e.className() + "#" + e.member());
            }
        }
        if (!defaults.isEmpty()) {
            fail("under the swap a default of main's SqlDialect (Java) answered -- the shadow or the Rust dialect"
                    + " behind it leaves the method to the interface:" + defaults);
        }
        System.out.println("SqlReachGuardTest: under the swap the doors hold " + afterDoors.size() + " classes of"
                + " main's layer, every one a shared type; " + entered.size() + " of their methods entered from"
                + " outside the layer; 0 methods of SqlDialect itself");
    }
}
