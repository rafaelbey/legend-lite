package com.legend.duckdb;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.testing.Runfile;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The binding against DuckDB's library (the serving path's step 8, 8c): every column kind core reads, each bind core
 * makes, a streamed answer read chunk by chunk, a script, a failure before and after the first chunk, an interrupt
 * from another thread, and two openings of one file sharing one engine.
 */
class DuckRoundTripTest {

    @BeforeAll
    static void load() {
        Duck.load(Runfile.property("legend.duckdb.library.rlocation"));
    }

    private static List<List<Object>> rows(DuckResult result) throws DuckException {
        List<List<Object>> out = new ArrayList<>();
        List<DuckResult.Column> columns = result.columns();
        for (DuckChunk next; (next = result.next()) != null; ) {
            try (DuckChunk chunk = next) {
                for (int r = 0; r < chunk.size(); r++) {
                    List<Object> row = new ArrayList<>();
                    for (int c = 0; c < columns.size(); c++) {
                        DuckVector v = chunk.vector(c);
                        row.add(v.valid(r) ? read(v, columns.get(c).type(), r) : "NULL");
                    }
                    out.add(row);
                }
            }
        }
        return out;
    }

    private static Object read(DuckVector v, DuckType t, int r) {
        return switch (t.id()) {
            case Duck.BOOLEAN -> v.getBoolean(r);
            case Duck.INTEGER, Duck.DATE -> v.getInt(r);
            case Duck.BIGINT, Duck.TIMESTAMP -> v.getLong(r);
            case Duck.DOUBLE -> v.getDouble(r);
            case Duck.VARCHAR -> v.getString(r);
            case Duck.BLOB -> new String(v.getBytes(r), java.nio.charset.StandardCharsets.UTF_8);
            case Duck.HUGEINT_T -> v.getUpper(r) + ":" + Long.toUnsignedString(v.getLower(r));
            case Duck.DECIMAL_T -> switch (t.internal()) {
                case Duck.SMALLINT -> BigDecimal.valueOf(v.getShort(r), t.scale());
                case Duck.INTEGER -> BigDecimal.valueOf(v.getInt(r), t.scale());
                case Duck.BIGINT -> BigDecimal.valueOf(v.getLong(r), t.scale());
                default -> throw new AssertionError("a wide decimal: " + t.sqlName());
            };
            case Duck.LIST -> {
                List<Object> items = new ArrayList<>();
                DuckVector child = v.listChild();
                long at = v.listOffset(r);
                for (long i = 0; i < v.listLength(r); i++) {
                    items.add(read(child, t.element(), (int) (at + i)));
                }
                yield items;
            }
            case Duck.STRUCT -> {
                List<Object> fields = new ArrayList<>();
                for (int f = 0; f < t.fields().size(); f++) {
                    fields.add(read(v.structChild(f), t.fields().get(f).type(), r));
                }
                yield fields;
            }
            default -> throw new AssertionError("not read here: " + t.sqlName());
        };
    }

    @Test
    void columnKindsAndValues() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect();
                DuckStatement s = c.prepare("SELECT 1::INTEGER AS i, 9007199254740993::BIGINT AS b, 2.5::DOUBLE AS d,"
                        + " 'short' AS t, 'a string longer than twelve bytes' AS long_text, NULL::VARCHAR AS n,"
                        + " true AS yes, DATE '1970-01-02' AS day, TIMESTAMP '1970-01-01 00:00:01' AS ts,"
                        + " (2::HUGEINT << 64) + 3 AS huge, [1, 2, 3] AS list, {'x': 1, 'y': 'z'} AS s,"
                        + " 'bytes'::BLOB AS blob, 12.30::DECIMAL(5,2) AS dec, '{\"a\":1}'::JSON AS json")) {
            List<DuckResult.Column> described = s.columns();
            assertEquals(15, described.size());
            try (DuckResult r = s.execute()) {
                assertTrue(r.answersRows());
                List<String> types = r.columns().stream().map(col -> col.type().sqlName()).toList();
                assertEquals(List.of("INTEGER", "BIGINT", "DOUBLE", "VARCHAR", "VARCHAR", "VARCHAR", "BOOLEAN", "DATE",
                        "TIMESTAMP", "HUGEINT", "INTEGER[]", "STRUCT(x INTEGER, y VARCHAR)", "BLOB", "DECIMAL(5,2)",
                        "JSON"), types);
                assertEquals(described.stream().map(col -> col.type().sqlName()).toList(), types);
                assertTrue(r.columns().get(14).type().json());
                assertEquals(List.of(List.of(1, 9007199254740993L, 2.5, "short", "a string longer than twelve bytes",
                        "NULL", true, 1, 1_000_000L, "2:3", List.of(1, 2, 3), List.of(1, "z"), "bytes",
                        new BigDecimal("12.30"), "{\"a\":1}")), rows(r));
            }
        }
    }

    /**
     * A text is bound by its length in bytes, so one holding U+0000 arrives whole. The binding by a C string
     * ended it at that character and said nothing (the audit of PR #316, 2026-12-15).
     */
    @Test
    void aTextParameterHoldingANulCharacterArrivesWhole() throws Exception {
        String nul = String.valueOf((char) 0);
        String text = "ab" + nul + "cd";
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect();
                DuckStatement s = c.prepare("SELECT ?::VARCHAR, length(?::VARCHAR), ?::VARCHAR, ?::VARCHAR")) {
            s.bindText(1, text);
            s.bindText(2, text);
            s.bindText(3, "");
            s.bindText(4, nul);
            try (DuckResult r = s.execute()) {
                DuckChunk chunk = r.next();
                assertNotNull(chunk);
                try (chunk) {
                    assertEquals(text, chunk.vector(0).getString(0));
                    assertEquals(5L, chunk.vector(1).getLong(0));
                    assertTrue(chunk.vector(2).valid(0));
                    assertEquals("", chunk.vector(2).getString(0));
                    assertEquals(nul, chunk.vector(3).getString(0));
                }
                assertNull(r.next());
            }
        }
    }

    /**
     * DuckDB's C API takes a statement's text, a setting and a path as C strings, which end at U+0000: a text
     * holding that character is refused by name, never sent cut short ({@code SELECT 1<U+0000> + 1} ran as
     * {@code SELECT 1} until 2026-12-15, the sibling of the bound text above). The product's own SQL holds none:
     * the dialect writes a text constant's U+0000 as {@code chr(0)}.
     */
    @Test
    void aStatementASettingOrAPathHoldingANulCharacterIsRefusedByName() throws Exception {
        String nul = String.valueOf((char) 0);
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect()) {
            for (String sql : List.of("SELECT 1" + nul + " + 1", "SELECT 'ab" + nul + "cd'",
                    "SELECT 1; SELECT 2" + nul, nul, "SELECT 7 AS \"a" + nul + "b\"")) {
                DuckException refused = assertThrows(DuckException.class, () -> c.prepare(sql).close());
                assertTrue(refused.getMessage().contains("the statement's text holds the character U+0000"),
                        refused.getMessage());
            }
            // the connection is as it was, and the character itself is no stranger to a statement
            try (DuckStatement s = c.prepare("SELECT 'ab' || chr(0) || 'cd', 1 + 1"); DuckResult r = s.execute()) {
                DuckChunk chunk = r.next();
                assertNotNull(chunk);
                try (chunk) {
                    assertEquals("ab" + nul + "cd", chunk.vector(0).getString(0));
                    assertEquals(2, chunk.vector(1).getInt(0));
                }
            }
        }
        DuckException setting = assertThrows(DuckException.class,
                () -> DuckDatabase.memory(Map.of("threads", "1" + nul + "6")).close());
        assertTrue(setting.getMessage().contains("the setting threads holds the character U+0000"),
                setting.getMessage());
        DuckException name = assertThrows(DuckException.class,
                () -> DuckDatabase.memory(Map.of("thr" + nul + "eads", "1")).close());
        assertTrue(name.getMessage().contains("a setting's name holds the character U+0000"), name.getMessage());
        DuckException path = assertThrows(DuckException.class,
                () -> DuckDatabase.file("/tmp/a" + nul + "b.duckdb", Map.of()).close());
        assertTrue(path.getMessage().contains("the database's path holds the character U+0000"), path.getMessage());
    }

    @Test
    void bindsEveryKindCoreSends() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect();
                DuckStatement s = c.prepare("SELECT ?::BIGINT, ?::DOUBLE, ?::VARCHAR, ?::BOOLEAN, ?::DATE,"
                        + " ?::TIMESTAMP, ?::DECIMAL(20,4), ?::VARCHAR, ?::BIGINT[], ?::VARCHAR[], ?::BLOB, ?::FLOAT")) {
            assertEquals(12, s.parameterCount());
            s.bindLong(1, Long.MIN_VALUE);
            s.bindDouble(2, -0.5);
            s.bindText(3, "héllo");
            s.bindBoolean(4, false);
            s.bindDate(5, -1);
            s.bindTimestamp(6, 1_500_000L);
            s.bindDecimal(7, new BigDecimal("-12345678901234.5678"));
            s.bindNull(8);
            s.bindList(9, Duck.BIGINT, List.of(1L, 2L));
            s.bindList(10, Duck.VARCHAR, List.of("a", "b"));
            s.bindBlob(11, new byte[] {1, 2});
            s.bindFloat(12, 1.5f);
            try (DuckResult r = s.execute()) {
                DuckChunk chunk = r.next();
                assertNotNull(chunk);
                try (chunk) {
                    assertEquals(Long.MIN_VALUE, chunk.vector(0).getLong(0));
                    assertEquals(-0.5, chunk.vector(1).getDouble(0));
                    assertEquals("héllo", chunk.vector(2).getString(0));
                    assertFalse(chunk.vector(3).getBoolean(0));
                    assertEquals(-1, chunk.vector(4).getInt(0));
                    assertEquals(1_500_000L, chunk.vector(5).getLong(0));
                    // DECIMAL(20,4) is a hugeint: the unscaled value in two halves
                    DuckVector dec = chunk.vector(6);
                    assertEquals(new BigDecimal("-12345678901234.5678").unscaledValue(),
                            java.math.BigInteger.valueOf(dec.getUpper(0)).shiftLeft(64)
                                    .add(new java.math.BigInteger(Long.toUnsignedString(dec.getLower(0)))));
                    assertFalse(chunk.vector(7).valid(0));
                    DuckVector longs = chunk.vector(8);
                    assertEquals(2, longs.listLength(0));
                    assertEquals(2L, longs.listChild().getLong((int) longs.listOffset(0) + 1));
                    DuckVector texts = chunk.vector(9);
                    assertEquals("b", texts.listChild().getString((int) texts.listOffset(0) + 1));
                    assertArrayEquals(new byte[] {1, 2}, chunk.vector(10).getBytes(0));
                    assertEquals(1.5f, chunk.vector(11).getFloat(0));
                }
                assertNull(r.next());
            }
        }
    }

    @Test
    void aStreamedAnswerIsReadChunkByChunkAndHoldsItsConnection() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect();
                DuckStatement s = c.prepare("SELECT range AS n FROM range(100000)")) {
            long total = 0;
            int chunks = 0;
            try (DuckResult r = s.stream()) {
                assertThrows(IllegalStateException.class, () -> c.prepare("SELECT 1"),
                        "one result at a time on a connection");
                for (DuckChunk next; (next = r.next()) != null; ) {
                    try (DuckChunk chunk = next) {
                        chunks++;
                        DuckVector v = chunk.vector(0);
                        for (int i = 0; i < chunk.size(); i++) {
                            total += v.getLong(i);
                        }
                    }
                }
            }
            assertEquals(99_999L * 100_000L / 2, total);
            assertTrue(chunks > 1, "streamed in chunks: " + chunks);
            assertTrue(c.run("SELECT 1"), "the connection is free once the stream is closed");
        }
    }

    @Test
    void aScriptRunsItsStatementsAndAnswersTheLast() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect()) {
            try (DuckStatement s = c.prepare("CREATE TABLE t(a INTEGER); INSERT INTO t VALUES (1), (2);"
                    + " SELECT count(*)::BIGINT FROM t"); DuckResult r = s.execute()) {
                assertEquals(List.of(List.of(2L)), rows(r));
            }
            try (DuckStatement s = c.prepare("UPDATE t SET a = a + 1"); DuckResult r = s.execute()) {
                assertFalse(r.answersRows());
                assertEquals(2, r.rowsChanged());
            }
        }
    }

    @Test
    void failuresBeforeAndAfterTheFirstChunk() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect()) {
            DuckException parse = assertThrows(DuckException.class, () -> c.prepare("SELEC 1"));
            assertTrue(parse.parse(), parse.getMessage());
            DuckException bind = assertThrows(DuckException.class, () -> c.prepare("SELECT nope FROM range(1)"));
            assertTrue(bind.bind(), bind.getMessage());
            // a cast that fails on the 5,000,000th row: after rows were read, when the chunks end
            try (DuckStatement s = c.prepare("SELECT CASE WHEN range < 5000000 THEN '1' ELSE 'x' END::INTEGER"
                    + " FROM range(10000000)"); DuckResult r = s.stream()) {
                DuckException late = assertThrows(DuckException.class, () -> {
                    for (DuckChunk chunk; (chunk = r.next()) != null; ) {
                        chunk.close();
                    }
                });
                assertTrue(late.getMessage().contains("Conversion Error") || late.getMessage().contains("convert"),
                        late.getMessage());
            }
            assertTrue(c.run("SELECT 1"), "the connection is usable after a failure");
        }
    }

    @Test
    void anInterruptFromAnotherThreadStopsTheStatement() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of("threads", "1")); DuckConnection c = db.connect();
                DuckStatement s = c.prepare("SELECT count(*) FROM range(10000000000) a")) {
            CompletableFuture<Void> stop = CompletableFuture.runAsync(() -> {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                c.interrupt();
            });
            DuckException e = assertThrows(DuckException.class, () -> {
                try (DuckResult r = s.execute()) {
                    r.next();
                }
            });
            assertTrue(e.interrupted(), e.getMessage());
            stop.get(10, TimeUnit.SECONDS);
            assertTrue(c.run("SELECT 1"), "the connection is usable after an interrupt");
        }
    }

    private static void drain(DuckResult r) throws DuckException {
        for (DuckChunk chunk; (chunk = r.next()) != null; ) {
            chunk.close();
        }
    }

    /** A streamed statement a part of which fails on another thread fails as itself. DuckDB's streamed answer then
     *  sometimes holds "Interrupted!" in place of the failure ({@link DuckStatement#failureOfStreamedRun}: 68 of
     *  1,500 such runs under load, 2026-12-15); the binding answers the statement's own failure every time, here
     *  under the load of busy threads, which is when DuckDB does it. */
    @Test
    void aStreamedStatementThatFailsOnAnotherThreadFailsAsItself() throws Exception {
        java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean(true);
        for (int i = 0; i < 8; i++) {
            Thread load = new Thread(() -> {
                long x = 0;
                while (busy.get()) {
                    x += System.nanoTime() % 7;
                }
            });
            load.setDaemon(true);
            load.start();
        }
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect()) {
            for (int k = 0; k < 200; k++) {
                try (DuckStatement s = c.prepare("SELECT CASE WHEN range < 500000 THEN '1' ELSE 'x' END::INTEGER"
                        + " FROM range(1000000)"); DuckResult r = s.stream()) {
                    DuckException late = assertThrows(DuckException.class, () -> drain(r));
                    assertTrue(late.getMessage().startsWith("Conversion Error"), late.getMessage());
                    assertFalse(late.interrupted(), late.getMessage());
                }
            }
            assertTrue(c.run("SELECT 1"), "the connection is usable after the failures");
        } finally {
            busy.set(false);
        }
    }

    /** What the binding answers for an interrupt of a streamed run no caller asked for
     *  ({@link DuckStatement#failureOfStreamedRun}): a SELECT outside a transaction is run again whole and its
     *  failure is the statement's; one that answers the second time, one inside a transaction and one that writes
     *  fail by name, and neither of the last two is sent again. */
    @Test
    void anInterruptNoCallerAskedForIsTheStatementsOwnFailureWhereItCanBeAsked() throws Exception {
        DuckException interrupt = new DuckException(Duck.ERROR_INTERRUPT, "INTERRUPT Error: Interrupted!");
        String unnamed = "DuckDB ended the statement because a part of it failed on another thread, and its streamed"
                + " answer holds no message for that failure, only: INTERRUPT Error: Interrupted!";
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect()) {
            c.run("CREATE TABLE t(v VARCHAR)");
            c.run("INSERT INTO t VALUES ('1')");
            List<String> sent = new ArrayList<>();
            c.whenSent(sent::add);
            try (DuckStatement s = c.prepare("SELECT v::INTEGER FROM t")) {
                DuckResult first = s.stream();
                drain(first);
                // it answers the second time: what failed is not known
                DuckException none = s.failureOfStreamedRun(first, interrupt);
                assertEquals(unnamed, none.getMessage());
                assertEquals(0, none.kind());
                assertFalse(c.streaming(), "the streamed answer is closed before the statement runs again");
                assertEquals(2, sent.size(), "run streamed, then whole");
                // it fails the second time: that failure is the statement's
                c.run("INSERT INTO t VALUES ('x')");
                DuckException own = s.failureOfStreamedRun(first, interrupt);
                assertTrue(own.getMessage().startsWith("Conversion Error"), own.getMessage());
                // inside a transaction of the connection's: not run again
                c.setAutoCommit(false);
                c.run("SELECT 1");
                sent.clear();
                assertEquals(unnamed, s.failureOfStreamedRun(first, interrupt).getMessage());
                assertEquals(0, sent.size(), "not run again");
                c.rollback();
                c.setAutoCommit(true);
                // inside a transaction a statement's text began, which DuckDB ended for a failure: it answers only
                // that it has ended
                c.run("BEGIN");
                assertThrows(DuckException.class, () -> c.run("SELECT v::INTEGER FROM t"));
                DuckException ended = assertThrows(DuckException.class, () -> c.run("SELECT 1"));
                assertEquals(Duck.ERROR_TRANSACTION, ended.kind(), ended.getMessage());
                assertEquals(unnamed, s.failureOfStreamedRun(first, interrupt).getMessage());
                c.run("ROLLBACK");
            }
            // a statement that writes is not sent again
            c.run("DELETE FROM t");
            sent.clear();
            try (DuckStatement w = c.prepare("INSERT INTO t VALUES ('2') RETURNING v")) {
                DuckResult wrote = w.stream();
                drain(wrote);
                assertEquals(unnamed, w.failureOfStreamedRun(wrote, interrupt).getMessage());
                wrote.close();
                assertEquals(1, sent.size(), "run streamed, and not again");
            }
            try (DuckStatement n = c.prepare("SELECT count(*)::BIGINT FROM t"); DuckResult r = n.execute()) {
                assertEquals(List.of(List.of(1L)), rows(r));
            }
        }
    }

    /** An interrupt a caller asked for stops a streamed statement as interrupted: it is not run again. */
    @Test
    void anInterruptACallerAskedForStopsAStreamedStatementAsInterrupted() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect();
                DuckStatement s = c.prepare("SELECT count(*) FROM range(10000000000) a")) {
            List<String> sent = new ArrayList<>();
            c.whenSent(sent::add);
            CompletableFuture<Void> stop = CompletableFuture.runAsync(() -> {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                c.interrupt();
            });
            DuckException e = assertThrows(DuckException.class, () -> {
                try (DuckResult r = s.stream()) {
                    drain(r);
                }
            });
            assertTrue(e.interrupted(), e.getMessage());
            stop.get(10, TimeUnit.SECONDS);
            assertEquals(1, sent.size(), "run once");
            assertTrue(c.run("SELECT 1"), "the connection is usable after an interrupt");
        }
    }

    @Test
    void transactionsAreJdbcsShape() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect();
                DuckConnection other = db.connect()) {
            c.run("CREATE TABLE t(a INTEGER)");
            assertTrue(c.autoCommit());
            assertThrows(DuckException.class, c::commit, "no caller's transaction in auto-commit");
            c.setAutoCommit(false);
            c.run("INSERT INTO t VALUES (1)");
            assertEquals(List.of(List.of(0L)), count(other), "uncommitted: another connection sees nothing");
            c.rollback();
            assertEquals(List.of(List.of(0L)), count(c), "rolled back");
            c.run("INSERT INTO t VALUES (2)");
            c.commit();
            assertEquals(List.of(List.of(1L)), count(other), "committed");
            // a failed statement aborts the transaction; the rollback ends it and the connection goes on
            assertThrows(DuckException.class, () -> c.run("INSERT INTO t VALUES ('x')"));
            c.rollback();
            c.run("INSERT INTO t VALUES (3)");
            c.setAutoCommit(true);
            assertEquals(List.of(List.of(2L)), count(other), "turning auto-commit on commits the open transaction");
        }
    }

    private static List<List<Object>> count(DuckConnection c) throws DuckException {
        try (DuckStatement s = c.prepare("SELECT count(*)::BIGINT FROM t"); DuckResult r = s.execute()) {
            return rows(r);
        }
    }

    @Test
    void anInterruptOfAnIdleConnectionStopsNothingAfter() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect()) {
            c.interrupt();
            assertTrue(c.run("SELECT 1"), "a stop that came while nothing ran stops no later statement");
        }
    }

    @Test
    void twoOpeningsOfOneFileShareOneEngine() throws Exception {
        Path dir = Files.createTempDirectory("duck");
        String file = dir.resolve("one.duckdb").toString();
        try (DuckDatabase a = DuckDatabase.file(file, Map.of()); DuckDatabase b = DuckDatabase.file(file, Map.of());
                DuckConnection ca = a.connect(); DuckConnection cb = b.connect()) {
            ca.run("CREATE TABLE t AS SELECT 42 AS a");
            try (DuckStatement s = cb.prepare("SELECT a::BIGINT FROM t"); DuckResult r = s.execute()) {
                assertEquals(List.of(List.of(42L)), rows(r));
            }
        }
    }

    @Test
    void aClosedConnectionRefusesByName() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of())) {
            DuckConnection c = db.connect();
            c.close();
            c.close();
            DuckException e = assertThrows(DuckException.class, () -> c.prepare("SELECT 1"));
            assertTrue(e.getMessage().contains("closed"), e.getMessage());
        }
    }
}
