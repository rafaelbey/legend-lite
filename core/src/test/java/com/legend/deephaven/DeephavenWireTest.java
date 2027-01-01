// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.deephaven;

import com.legend.Compiler;
import com.legend.json.Json;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Deephaven's wire (docs/DEEPHAVEN_PLAN_2026_10_22.md DH11, DH22): a plan's batch encodes to the bytes protobuf's
 * own library writes for it; a field with a zigzag or a negative number is written as protobuf writes it; what the
 * target writes for DataCube's shapes encodes and reads back; a store's table is declared to the session that reads
 * it; and what the table does not hold is refused by name.
 */
class DeephavenWireTest {

    private static final HexFormat HEX = HexFormat.of();

    private record Vector(String query, String plan, String hex) {
    }

    private static List<Vector> vectors() throws IOException {
        String text;
        try (InputStream in = Objects.requireNonNull(
                DeephavenWireTest.class.getResourceAsStream("/deephaven/wire-vectors.txt"))) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<Vector> out = new ArrayList<>();
        String query = null;
        String plan = null;
        for (String line : text.split("\n")) {
            if (line.startsWith("QUERY ")) {
                query = line.substring(6);
            } else if (line.startsWith("PLAN ")) {
                plan = line.substring(5);
            } else if (line.startsWith("HEX ")) {
                out.add(new Vector(Objects.requireNonNull(query), Objects.requireNonNull(plan), line.substring(4)));
            }
        }
        return out;
    }

    @Test
    void aPlanEncodesToTheBytesProtobufsOwnLibraryWrites() throws IOException {
        List<Vector> vectors = vectors();
        assertEquals(4, vectors.size());
        for (Vector v : vectors) {
            assertEquals(v.hex(), HEX.formatHex(batch(v.plan(), 7)), v.query());
        }
    }

    /** {@code plan}'s operations as one request, its last operation's result exported as {@code exportId}: what the
     *  vectors' bytes were written from by protobuf's own library (a sender that exports the result alone). The plan's
     *  own request, which also exports each store table it reads, is {@link DeephavenRequests}'s. */
    private static byte[] batch(String plan, int exportId) {
        List<Json.Node> ops = new ArrayList<>(Json.parseObject(plan).getArr("ops").items());
        ops.set(ops.size() - 1, DeephavenWire.exported((Json.Obj) ops.get(ops.size() - 1), exportId));
        LinkedHashMap<String, Json.Node> fields = new LinkedHashMap<>();
        fields.put("ops", new Json.Arr(ops));
        return ProtoWire.write("BatchTableRequest", new Json.Obj(fields));
    }

    @Test
    void zigzagAndNegativeNumbersAreWrittenAsProtobufWritesThem() {
        // a table reference's offset is a sint32 (the browser check's first failure): 1 is 2 on the wire, and 0 is
        // written, a oneof's member having presence
        assertEquals("1002", hex("TableReference", "{\"batchOffset\": 1}"));
        assertEquals("1000", hex("TableReference", "{\"batchOffset\": 0}"));
        // a sint64, given as the JSON form's string
        assertEquals("1002", hex("EmptyTableRequest", "{\"size\": \"1\"}"));
        assertEquals("10fe07", hex("EmptyTableRequest", "{\"size\": \"511\"}"));
        // an enum at -1 is its 64-bit two's complement, ten bytes
        assertEquals("0a0178" + "18ffffffffffffffffff01",
                hex("SortDescriptor", "{\"columnName\": \"x\", \"direction\": \"DESCENDING\"}"));
        // a field without presence at its default is left out
        assertEquals("", hex("AggregateRequest", "{\"preserveEmpty\": false, \"groupByColumns\": []}"));
    }

    /** DH16, decided strict (the user, 2026-10-29): the target writes each store table a plan reads as its store
     *  declares it, and the plan's request hands the export that reads one its declaration, the store's type and the
     *  type the server must hold it as both said. Checking the server's answer against it is a session's. */
    @Test
    void aStoresTableIsDeclaredToTheSessionThatReadsIt() {
        String plan = plan("#>{risk::Ref.trades}#->select(~[id, qty, pnl, desk])");
        assertTrue(plan.contains("\"declared\": [{\"op\": 0, \"table\": \"trades\", \"columns\": [{\"name\": \"t0__id\","
                + " \"column\": \"id\", \"type\": \"long\", \"declared\": \"INTEGER\"}"), plan);
        assertTrue(plan.contains("{\"name\": \"t0__qty\", \"column\": \"qty\", \"type\": \"long\", \"declared\":"
                + " \"BIGINT\"}"), plan);
        assertTrue(plan.contains("{\"name\": \"t0__desk\", \"column\": \"desk\", \"type\": \"java.lang.String\","
                + " \"declared\": \"VARCHAR(16)\"}"), plan);
        DeephavenRequests.Statement request = DeephavenRequests.of(plan);
        DeephavenRequests.Table trades = request.exports().get(0).declared();
        assertEquals("trades", Objects.requireNonNull(trades).table());
        // a store's INTEGER is a long on Deephaven (the register's row deephaven-null-is-a-value)
        assertEquals(new DeephavenRequests.Column("t0__id", "id", "long", "INTEGER"), trades.columns().get(0));
        for (int i = 1; i < request.exports().size(); i++) {
            assertEquals(null, request.exports().get(i).declared(), "only a store table's read is declared");
        }
        // the declarations are the session's to check by, never the server's to read: the bytes hold none of them
        assertFalse(new String(request.bytes(), StandardCharsets.ISO_8859_1).contains("VARCHAR"));
    }

    /** What the target writes for DataCube's shapes on a Deephaven runtime encodes, and reads back to the same bytes. */
    @Test
    void whatTheTargetWritesEncodesAndReadsBack() {
        String model = """
                ###Relational
                Database risk::Ref
                (
                  Table trades (id INTEGER PRIMARY KEY, region VARCHAR(16), country VARCHAR(16), desk VARCHAR(16),
                                year INTEGER, qty BIGINT, notional DOUBLE, pnl DOUBLE, instrument VARCHAR(16))
                  Table instrument (iid VARCHAR(16) PRIMARY KEY, sector VARCHAR(16), ccy VARCHAR(3) NOT NULL)
                )
                ###Connection
                RelationalDatabaseConnection risk::Conn
                {
                  store: risk::Ref;
                  type: DuckDB;
                  specification: DuckDB { };
                  auth: Test;
                }
                ###Runtime
                Runtime risk::RT
                {
                  mappings: [];
                  connections: [ risk::Ref: [ c: risk::Conn ] ];
                }
                """;
        // the connection made a Deephaven one here, so the text the own-corpus census harvests is the engine's grammar
        // (lite's Deephaven words are parser/DeephavenConnectionTest's to hold)
        String deephaven = model.replace("type: DuckDB;\n  specification: DuckDB { };\n  auth: Test;",
                "type: Deephaven;\n  specification: Deephaven { host: 'localhost'; port: 8443; useTls: true; };\n"
                        + "  auth: PreSharedKey { keyVaultReference: 'deephaven.psk'; };");
        assertTrue(deephaven.contains("type: Deephaven;"), deephaven);
        var ctx = Compiler.compileModel(deephaven);
        List<String> queries = List.of(
                "#>{risk::Ref.trades}#->groupBy(~[region, country], ~['2023__|__total':x|if($x.year == 2023,"
                        + " |$x.notional, |[]):y|$y->sum(), total:x|$x.notional:y|$y->sum()])"
                        + "->sort([~region->ascending(), ~country->ascending()])",
                "#>{risk::Ref.trades}#->extend(~[__root__:x|'[ROOT]'])->groupBy(~[__root__], ~[total:x|$x.notional:y|"
                        + "$y->sum(), n:x|$x.id:y|$y->count()])",
                "#>{risk::Ref.trades}#->groupBy(~[desk], ~[s:x|$x.pnl:y|$y->stdDevSample(), m:x|$x.pnl:y|$y->median(),"
                        + " v:x|$x.pnl:y|$y->varianceSample()])->sort(~desk->ascending())",
                "#>{risk::Ref.trades}#->join(#>{risk::Ref.instrument}#, meta::pure::functions::relation::JoinKind.INNER,"
                        + " {a, b | $a.instrument == $b.iid})->select(~[iid, sector, id, qty])->sort([~id->ascending()])",
                "#>{risk::Ref.trades}#->select(~[id, pnl])->sort([~pnl->ascending(), ~id->ascending()])->slice(5, 15)",
                "#>{risk::Ref.trades}#->filter(x|$x.qty > 1000000000)->groupBy(~[], ~[t:x|$x.notional:y|$y->sum()])",
                "#>{risk::Ref.trades}#->select(~[region, desk])->distinct()"
                        + "->sort([~region->ascending(), ~desk->descending()])",
                "#>{risk::Ref.trades}#->select(~[id, region])->concatenate(#>{risk::Ref.trades}#->select(~[id, region]))");
        for (String query : queries) {
            // the statement's text is the dialect's batch, as it wrote it (the readable form beside the request)
            String plan = Compiler.query(ctx, query).plan("risk::RT").sql();
            byte[] bytes = DeephavenRequests.of(plan).bytes();
            Json.Obj read = ProtoRead.read("BatchTableRequest", bytes);
            assertArrayEquals(bytes, ProtoWire.write("BatchTableRequest", read), query);
            assertTrue(Json.toCompact(read).contains("\"resultId\""), query);
        }
    }

    private static String plan(String query) {
        String model = """
                ###Relational
                Database risk::Ref
                (
                  Table trades (id INTEGER PRIMARY KEY, desk VARCHAR(16), qty BIGINT, pnl DOUBLE, instrument VARCHAR(16))
                  Table instrument (iid VARCHAR(16) PRIMARY KEY, sector VARCHAR(16), ccy VARCHAR(3) NOT NULL)
                )
                ###Connection
                RelationalDatabaseConnection risk::Conn
                {
                  store: risk::Ref;
                  type: DuckDB;
                  specification: DuckDB { };
                  auth: Test;
                }
                ###Runtime
                Runtime risk::RT
                {
                  mappings: [];
                  connections: [ risk::Ref: [ c: risk::Conn ] ];
                }
                """.replace("type: DuckDB;\n  specification: DuckDB { };\n  auth: Test;",
                "type: Deephaven;\n  specification: Deephaven { host: 'localhost'; port: 8443; useTls: true; };\n"
                        + "  auth: PreSharedKey { keyVaultReference: 'deephaven.psk'; };");
        return Compiler.query(Compiler.compileModel(model), query).plan("risk::RT").sql();
    }

    @Test
    void whatTheTableDoesNotHoldIsRefusedByName() {
        IllegalArgumentException key = assertThrows(IllegalArgumentException.class,
                () -> batch("{\"ops\": [{\"timeTable\": {\"periodString\": \"PT1S\"}}]}", 1));
        assertTrue(key.getMessage().contains("no field 'timeTable'"), key.getMessage());
        IllegalArgumentException kind = assertThrows(IllegalArgumentException.class,
                () -> ProtoWire.write("SortDescriptor", Json.parseObject("{\"columnName\": 3}")));
        assertTrue(kind.getMessage().contains("SortDescriptor.columnName is a STRING"), kind.getMessage());
        IllegalArgumentException value = assertThrows(IllegalArgumentException.class, () -> ProtoWire.write(
                "SortDescriptor", Json.parseObject("{\"direction\": \"SIDEWAYS\"}")));
        assertTrue(value.getMessage().contains("has no value 'SIDEWAYS'"), value.getMessage());
        assertFalse(DeephavenMessages.all().isEmpty());
    }

    private static String hex(String type, String json) {
        return HEX.formatHex(ProtoWire.write(type, Json.parseObject(json)));
    }
}
