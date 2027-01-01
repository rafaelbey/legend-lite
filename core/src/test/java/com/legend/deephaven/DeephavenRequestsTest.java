// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.deephaven;

import com.legend.json.Json;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A Deephaven statement's request (docs/designs/2026-12-17-deephaven-statement-request.md): what a session sends is
 *  the planner's bytes, only the listed places filled. */
class DeephavenRequestsTest {

    /** A read of a store's table, a filter and a sort: the read declared (DH16), the sort the result. */
    private static final String BATCH = "{\"ops\": ["
            + "{\"view\": {\"sourceId\": {\"ticket\": {\"ticket\": \"cy90cmFkZXM=\"}}, \"columnSpecs\": [\"t0__id = id\","
            + " \"t0__desk = desk\"]}}, "
            + "{\"unstructuredFilter\": {\"sourceId\": {\"batchOffset\": 0}, \"filters\": [\"t0__desk == `FX`\"]}}, "
            + "{\"sort\": {\"sourceId\": {\"batchOffset\": 1}, \"sorts\": [{\"columnName\": \"t0__id\", \"direction\":"
            + " \"ASCENDING\"}]}}], "
            + "\"declared\": [{\"op\": 0, \"table\": \"trades\", \"columns\": [{\"name\": \"t0__id\", \"column\": \"id\","
            + " \"type\": \"int\", \"declared\": \"INTEGER\"}, {\"name\": \"t0__desk\", \"column\": \"desk\", \"type\":"
            + " \"java.lang.String\", \"declared\": \"VARCHAR(16)\"}]}]}";

    /** {@code bytes} with each place of {@code at} filled with the id beside it, little-endian, as a runtime fills it. */
    private static byte[] filled(byte[] bytes, int[] at, int[] ids) {
        byte[] out = bytes.clone();
        for (int i = 0; i < at.length; i++) {
            for (int b = 0; b < 4; b++) {
                out[at[i] + b] = (byte) (ids[i] >>> (8 * b));
            }
        }
        return out;
    }

    @Test
    void aRequestFilledWithItsIdsIsTheBatchEncodedWithThoseIds() {
        DeephavenRequests.Statement statement = DeephavenRequests.of(BATCH);
        List<DeephavenRequests.Export> exports = statement.exports();
        // the store's read (checked against its declaration) and the result, in that order
        assertEquals(2, exports.size());
        DeephavenRequests.Export read = exports.get(0);
        DeephavenRequests.Export result = exports.get(1);
        assertEquals(0, read.op());
        assertEquals("trades", read.declared().table());
        assertEquals(List.of(new DeephavenRequests.Column("t0__id", "id", "int", "INTEGER"),
                new DeephavenRequests.Column("t0__desk", "desk", "java.lang.String", "VARCHAR(16)")),
                read.declared().columns());
        assertEquals(2, result.op());
        assertNull(result.declared());
        assertEquals(3, statement.operations());
        byte[] sent = filled(statement.bytes(), new int[] {read.at(), result.at()}, new int[] {7, 8});
        // the same operations encoded directly, the read exported as 7 and the result as 8
        Json.Obj batch = Json.parseObject(BATCH);
        List<Json.Node> ops = new ArrayList<>(batch.getArr("ops").items());
        ops.set(0, DeephavenWire.exported((Json.Obj) ops.get(0), 7));
        ops.set(2, DeephavenWire.exported((Json.Obj) ops.get(2), 8));
        LinkedHashMap<String, Json.Node> fields = new LinkedHashMap<>();
        fields.put("ops", new Json.Arr(ops));
        assertArrayEquals(ProtoWire.write("BatchTableRequest", new Json.Obj(fields)), sent);
    }

    /** A statement that is one read of a store's table: the read is the result, exported once, last, and declared. */
    @Test
    void aStatementThatIsOneReadExportsItOnce_declared() {
        String read = BATCH.substring(0, BATCH.indexOf(", {\"unstructuredFilter\"")) + "], "
                + BATCH.substring(BATCH.indexOf("\"declared\""));
        DeephavenRequests.Statement statement = DeephavenRequests.of(read);
        assertEquals(1, statement.operations());
        assertEquals(1, statement.exports().size());
        assertEquals(0, statement.exports().get(0).op());
        assertEquals("trades", statement.exports().get(0).declared().table());
    }

    @Test
    void aRequestsIdentityIsItsBytesWithTheirPlacesZeroed_theSameForTheSameBatch() {
        DeephavenRequests.Statement a = DeephavenRequests.of(BATCH);
        DeephavenRequests.Statement b = DeephavenRequests.of(BATCH);
        assertEquals(a.identity(), b.identity());
        assertEquals(64, a.identity().length());
        // whatever ids a session writes, the identity is the planner's: the bytes with their places zeroed
        byte[] zeroed = filled(a.bytes(), a.exports().stream().mapToInt(DeephavenRequests.Export::at).toArray(),
                new int[a.exports().size()]);
        assertEquals(com.legend.cache.Hash.of(zeroed).hex(), a.identity());
        assertNotEquals(a.identity(), DeephavenRequests.of(BATCH.replace("`FX`", "`EQ`")).identity());
    }

    // A READ OF A TABLE THE SESSION HOLDS (docs/designs/2026-12-18-deephaven-landing-phase-5.md, its first unit): a
    // kept relation let's table, made by an earlier step of the plan, read by the place the session writes its number in

    /** A held table's identity, as the statement that made it is named: a SHA-256 in hex. */
    private static final String HELD = "ab".repeat(32);

    /** A read of the table the session holds as {@link #HELD}, the dialect's own key, and a sort over it. */
    private static final String OVER_HELD = "{\"ops\": ["
            + "{\"view\": {\"sourceId\": {\"held\": \"" + HELD + "\"}, \"columnSpecs\": [\"t0__id = id\"]}}, "
            + "{\"sort\": {\"sourceId\": {\"batchOffset\": 0}, \"sorts\": [{\"columnName\": \"t0__id\","
            + " \"direction\": \"ASCENDING\"}]}}]}";

    @Test
    void aReadOfAHeldTableIsAPlaceTheSessionWritesItsNumberIn() {
        DeephavenRequests.Statement statement = DeephavenRequests.of(OVER_HELD);
        // the result exported, alone: a held table is no store's read, checked when it was made
        assertEquals(1, statement.exports().size());
        assertEquals(1, statement.reads().size());
        DeephavenRequests.Read read = statement.reads().get(0);
        assertEquals(HELD, read.identity());
        byte[] sent = filled(statement.bytes(), new int[] {read.at(), statement.exports().get(0).at()},
                new int[] {5, 8});
        // the same operations encoded directly: the held table read by the ticket of the session's export 5, the result
        // exported as 8
        Json.Obj batch = Json.parseObject(OVER_HELD.replace("{\"held\": \"" + HELD + "\"}",
                Json.toCompact(DeephavenWire.exportReference(5))));
        List<Json.Node> ops = new ArrayList<>(batch.getArr("ops").items());
        ops.set(1, DeephavenWire.exported((Json.Obj) ops.get(1), 8));
        LinkedHashMap<String, Json.Node> fields = new LinkedHashMap<>();
        fields.put("ops", new Json.Arr(ops));
        assertArrayEquals(ProtoWire.write("BatchTableRequest", new Json.Obj(fields)), sent);
    }

    /** One reader over two held tables: the same bytes, two statements -- its identity is its bytes with every place
     *  zeroed, followed by the identities of the tables it reads (the design's point 4). */
    @Test
    void aStatementIsNamedByTheHeldTablesItReads() {
        DeephavenRequests.Statement a = DeephavenRequests.of(OVER_HELD);
        DeephavenRequests.Statement b = DeephavenRequests.of(OVER_HELD.replace(HELD, "cd".repeat(32)));
        assertArrayEquals(a.bytes(), b.bytes());
        assertNotEquals(a.identity(), b.identity());
        byte[] zeroed = filled(a.bytes(), new int[] {a.reads().get(0).at(), a.exports().get(0).at()}, new int[2]);
        java.io.ByteArrayOutputStream named = new java.io.ByteArrayOutputStream();
        named.writeBytes(zeroed);
        named.writeBytes(HELD.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(com.legend.cache.Hash.of(named.toByteArray()).hex(), a.identity());
        // a statement that reads none is named as before: its bytes, places zeroed
        assertTrue(DeephavenRequests.of(BATCH).reads().isEmpty());
    }

    /** A read of a held table that names no identity, or anything beside it: refused by name, never sent. */
    @Test
    void aHeldReadNamingNoIdentityIsRefusedByName() {
        for (String held : List.of("{\"held\": \"abc\"}", "{\"held\": 7}",
                "{\"held\": \"" + HELD + "\", \"batchOffset\": 0}")) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> DeephavenRequests.of(OVER_HELD.replace("{\"held\": \"" + HELD + "\"}", held)));
            assertTrue(refused.getMessage().contains("a read of a table the session holds names that table's"
                    + " identity"), refused.getMessage());
        }
    }

    @Test
    void aBatchThatIsNotOneIsRefusedByName() {
        assertThrows(IllegalArgumentException.class, () -> DeephavenRequests.of("{\"ops\": []}"));
        assertThrows(IllegalArgumentException.class, () -> DeephavenRequests.of("{\"ops\": [], \"other\": 1}"));
    }

    // AN OPERATION THE TEXT AND THE REQUEST WOULD SAY DIFFERENTLY (PR #347's audit, should-fix 2, 2026-12-19: its
    // probe's four cases): refused by name, as the parser refused them until #347, never dropped, written over or
    // encoded -- the statement's text is its readable form, and its request must be those operations

    /** {@link #BATCH}'s result, the sort. */
    private static final String SORT = "{\"sort\": {\"sourceId\": {\"batchOffset\": 1}, \"sorts\": [{\"columnName\":"
            + " \"t0__id\", \"direction\": \"ASCENDING\"}]}}";

    /** {@link #BATCH}'s filter, its second operation. */
    private static final String FILTER = "{\"unstructuredFilter\": {\"sourceId\": {\"batchOffset\": 0}, \"filters\":"
            + " [\"t0__desk == `FX`\"]}}";

    /** {@link #BATCH} with {@code from} written as {@code to}, refused by name for {@code why}. */
    private static void refused(String from, String to, String why) {
        assertTrue(BATCH.contains(from), from);
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> DeephavenRequests.of(BATCH.replace(from, to)));
        assertTrue(refused.getMessage().contains(why), refused.getMessage());
    }

    /** An operation with a second key beside its own: its request was the batch's without it. */
    @Test
    void anOperationOfTwoKeysIsRefusedByName() {
        refused(SORT, SORT.substring(0, SORT.length() - 1)
                + ", \"head\": {\"sourceId\": {\"batchOffset\": 1}, \"numRows\": 5}}",
                "a Deephaven operation is one request");
    }

    /** An operation that names its own result: its request wrote the session's place over it. */
    @Test
    void anOperationNamingItsOwnResultIsRefusedByName() {
        refused("{\"sort\": {\"sourceId\"", "{\"sort\": {\"resultId\": {\"ticket\": \"ZQEAAAA=\"}, \"sourceId\"",
                "a Deephaven plan names no result of its own: its sender does");
    }

    /** An operation that reads a later one: its request was encoded as written. */
    @Test
    void anOperationReadingALaterOneIsRefusedByName() {
        refused(FILTER, FILTER.replace("{\"batchOffset\": 0}", "{\"batchOffset\": 2}"),
                "Deephaven operation 1 reads operation 2, which is not before it");
    }

    /** An operation that is not an object: until now a ClassCastException. */
    @Test
    void anOperationThatIsNotAnObjectIsRefusedByName() {
        refused(FILTER, "7", "a Deephaven operation is one request, not 7");
    }

    /** A declared table, or one of its columns, that is not an object: until PR #366's audit (nit 4, 2026-12-19) a
     *  ClassCastException. */
    @Test
    void aDeclaredTableOrColumnThatIsNotAnObjectIsRefusedByName() {
        String declared = BATCH.substring(BATCH.indexOf("{\"op\": 0"), BATCH.length() - 2);
        refused(declared, "7", "a declared table is its operation, its name and its columns, not 7");
        String column = "{\"name\": \"t0__id\", \"column\": \"id\", \"type\": \"int\", \"declared\": \"INTEGER\"}";
        refused(column, "\"t0__id\"", "a declared column is its name, its column, its type and its declared type, not"
                + " \"t0__id\"");
    }
}
