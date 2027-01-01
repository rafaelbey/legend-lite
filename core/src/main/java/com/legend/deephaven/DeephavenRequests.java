// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.deephaven;

import com.legend.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A DEEPHAVEN STATEMENT AS THE SERVER READS IT (docs/designs/2026-12-17-deephaven-statement-request.md, signed
 * 2026-12-17, amended 2026-12-18; the Deephaven branch's run-side design of 2026-11-16, §4): the planner's side of the
 * Deephaven road. The
 * dialect writes a query's table operations as their JSON form ({@code DeephavenBatch}), which stays the statement's
 * text; this writes them as the bytes the server reads -- the protocol's binary form, by the one message table
 * ({@link DeephavenMessages}) -- with the places listed where a session writes the numbers only it knows: the id each
 * exported table is held under, a four-byte number in a five-byte ticket ({@link DeephavenWire#exportTicket}), so
 * filling one changes no length the encoder wrote. A session fills those places, sends the bytes as they are, checks
 * the answer against the declared tables (DH16) and reads the rows: it encodes no statement and plans nothing.
 *
 * <p>{@link #of} writes a statement's {@link Statement}, a record of this package that the planner copies into the
 * plan's own ({@code planner.BinaryRequests}; this package reaches no plan type, the WebAssembly planner carries it):
 * its {@code BatchTableRequest}; each table it exports, in order, the last its result, with the place its id is
 * written, the operation it is and, for a store's table read, that table as its store declares it (the check of
 * DH16); each read of a table the sending session holds, made by an earlier statement of the plan (a kept relation let,
 * phase 5: docs/designs/2026-12-18-deephaven-landing-phase-5.md), with the place its number is written and that table's
 * identity; how many operations it holds, each answered once; and its identity, SHA-256 of the bytes with every id
 * place zeroed, followed by the identities of the tables it reads: the name a session holds the made table by. What a
 * session sends around its statements (letting an export go, the ticket that reads one, publishing one) is its
 * driver's own and in no plan (the design's amendment, 2026-12-18): the tab's driver writes them.
 * (On the Deephaven branch until 2026-12-18 this was {@code DeephavenSteps}: it wrote a statement's request and the
 * session's, and the dialect's JSON beside them, as one JSON document that was the statement's text -- a second plan
 * inside the plan, which did not land.)
 * Its first reader is the browser tab's session (engine-client/src/deephaven.ts, deephaven-requests.ts: the landing's
 * phase 2, docs/designs/2026-12-18-deephaven-landing-phase-2.md, unit 4), which fills, sends and checks a statement's
 * request; its driver writes the session's own messages: a result's rows read, a table let go, and, since phase 3's
 * first unit (2026-12-18, the engine and the live reader: docs/designs/2026-12-18-deephaven-landing-phase-3.md), a
 * result published under a shared name for the live reader to open.
 */
public final class DeephavenRequests {

    private DeephavenRequests() {
    }

    /** A statement as the server reads it. */
    public record Statement(byte[] bytes, List<Export> exports, List<Read> reads, int operations, String identity) {
    }

    /** One read of a table the sending session holds, made by an earlier statement of the plan (a kept relation let,
     *  docs/designs/2026-12-18-deephaven-landing-phase-5.md): the place where the session writes the number it holds
     *  that table under, and the identity of the statement that made it. */
    public record Read(int at, String identity) {
    }

    /** One table a statement exports: the place of its id, its operation, and the store's table it reads, if one. */
    public record Export(int at, int op, @com.legend.base.Nullable Table declared) {
    }

    /** A store's table as its store declares it. */
    public record Table(String table, List<Column> columns) {
    }

    /** A declared column: its name in the made table, its name on the server, the Java type the server must hold it as
     *  and the type its store declares. */
    public record Column(String name, String column, String type, String declared) {
    }

    /** The high byte of every placeholder id: the {@code i}-th id place is the ticket {@code e, i & 0xff, i >>> 8, 0,
     *  PLACEHOLDER} (the id little-endian, {@code i} below 65536), which {@link #place} finds exactly once in the bytes
     *  or refuses by name. */
    private static final int PLACEHOLDER = 0x6c;

    /** The high byte of every read's placeholder id, as {@link #PLACEHOLDER} an export's: the {@code k}-th read of a
     *  table the session holds is the ticket {@code e, k & 0xff, k >>> 8, 0, HELD}. */
    private static final int HELD = 0x72;

    /** {@code batch}, the dialect's operations for one statement, as the server reads them. */
    public static Statement of(String batch) {
        // the dialect's own text, each key written once: the shared reader keeps a repeated key's last value, so a key
        // a dialect wrote twice would be sent as its text does not say (PR #366's audit, nit 5, 2026-12-19: only a
        // dialect's defect reaches it, and refusing it is the shared reader's change, for every caller)
        Json.Obj request = Json.parseObject(batch);
        if (!request.has("ops") || !java.util.Set.of("ops", "declared").containsAll(request.fields().keySet())) {
            throw new IllegalArgumentException("a Deephaven batch is its operations and the tables they read, not "
                    + request.fields().keySet());
        }
        List<Json.Obj> ops = new ArrayList<>();
        List<String> held = new ArrayList<>();
        for (Json.Node n : request.getArr("ops").items()) {
            // each operation one request naming no result of its own, and reading only operations before it: refused by
            // name otherwise, as the parser refused them until PR #347 (its audit's should-fix 2, 2026-12-19), so the
            // statement's text and its request say one thing; each read of a table the session holds written as the
            // ticket of a placeholder id of its own (heldRead)
            Json.Obj op = ProtoWire.withReferences("BatchTableRequest.Operation", DeephavenWire.operation(n),
                    ref -> heldRead(ref, held));
            int at = ops.size();
            ProtoWire.references("BatchTableRequest.Operation", op, ref -> before(ref, at));
            ops.add(op);
        }
        if (ops.isEmpty()) {
            throw new IllegalArgumentException("a Deephaven plan with no operations");
        }
        Map<Integer, Json.Obj> declared = new LinkedHashMap<>();
        Json.Arr tables = request.getArrOr("declared", null);
        for (Json.Node n : tables == null ? List.<Json.Node>of() : tables.items()) {
            // a declared table, as each column below, refused by name when it is not an object (PR #366's audit, nit 4,
            // 2026-12-19: until then a ClassCastException, as an operation was until PR #347's)
            if (!(n instanceof Json.Obj d)) {
                throw new IllegalArgumentException("a declared table is its operation, its name and its columns, not "
                        + Json.toCompact(n));
            }
            int op = d.getInt("op");
            if (op < 0 || op >= ops.size() || declared.put(op, d) != null) {
                throw new IllegalArgumentException("a Deephaven batch declares the table of operation " + op
                        + ", which it has not, or twice");
            }
        }
        // each export: every operation that reads a store's table (its answer checked against the declaration), then
        // the last, the statement's result, whether or not it is such a read -- each exported under a placeholder id of
        // its own
        int last = ops.size() - 1;
        List<Integer> exported = new ArrayList<>();
        for (int op : declared.keySet()) {
            if (op != last) {
                exported.add(op);
            }
        }
        exported.add(last);
        List<Json.Node> written = new ArrayList<>(ops);
        for (int i = 0; i < exported.size(); i++) {
            written.set(exported.get(i), DeephavenWire.exported(ops.get(exported.get(i)), placeholder(i)));
        }
        LinkedHashMap<String, Json.Node> fields = new LinkedHashMap<>();
        fields.put("ops", new Json.Arr(written));
        byte[] bytes = ProtoWire.write("BatchTableRequest", new Json.Obj(fields));
        byte[] zeroed = bytes.clone();
        List<Export> exports = new ArrayList<>();
        for (int i = 0; i < exported.size(); i++) {
            int at = place(bytes, placeholder(i), "export " + i + " of the statement");
            java.util.Arrays.fill(zeroed, at, at + 4, (byte) 0);
            Json.Obj d = declared.get(exported.get(i));
            exports.add(new Export(at, exported.get(i), d == null ? null : table(d)));
        }
        List<Read> reads = new ArrayList<>();
        for (int k = 0; k < held.size(); k++) {
            int at = place(bytes, heldPlaceholder(k), "read " + k + " of a held table");
            java.util.Arrays.fill(zeroed, at, at + 4, (byte) 0);
            reads.add(new Read(at, held.get(k)));
        }
        // its identity: the bytes with every place zeroed, followed by the identities of the tables it reads, in the
        // order their places stand in the bytes (the phase 5 design's point 4): two statements over two different
        // held tables never share one, and a statement that reads none is named as before
        java.io.ByteArrayOutputStream named = new java.io.ByteArrayOutputStream();
        named.write(zeroed, 0, zeroed.length);
        for (Read r : reads) {
            byte[] identity = r.identity().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            named.write(identity, 0, identity.length);
        }
        return new Statement(bytes, List.copyOf(exports), List.copyOf(reads), ops.size(),
                com.legend.cache.Hash.of(named.toByteArray()).hex());
    }

    /** {@code ref}, a table reference of an operation: a read of a table the session holds, the dialect's own key
     *  ({@code {"held": identity}}, never the protocol's), as the ticket of a placeholder id of its own, its identity
     *  noted in {@code held} in the order the reads are written; any other reference as it is. One that names no
     *  identity, or anything beside it, is refused by name. */
    private static Json.Obj heldRead(Json.Obj ref, List<String> held) {
        if (!ref.has("held")) {
            return ref;
        }
        if (ref.fields().size() != 1 || !(ref.get("held") instanceof Json.Str identity)
                || !identity.value().matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("a read of a table the session holds names that table's identity, a"
                    + " SHA-256 in hex, and nothing beside it: " + Json.toCompact(ref));
        }
        held.add(identity.value());
        return DeephavenWire.exportReference(heldPlaceholder(held.size() - 1));
    }

    /** The placeholder id of the {@code k}-th read of a held table: positive, its high byte {@link #HELD}. */
    private static int heldPlaceholder(int k) {
        if (k < 0 || k > 0xffff) {
            throw new IllegalArgumentException("a Deephaven statement reads at most 65536 held tables, not " + (k + 1));
        }
        return HELD << 24 | k;
    }

    /** A declared table as the dialect wrote it: its {@code table} and each column's four facts, no other key. */
    private static Table table(Json.Obj d) {
        if (!java.util.Set.of("op", "table", "columns").equals(d.fields().keySet())) {
            throw new IllegalArgumentException("a declared table is its operation, its name and its columns, not "
                    + d.fields().keySet());
        }
        List<Column> columns = new ArrayList<>();
        for (Json.Node n : d.getArr("columns").items()) {
            if (!(n instanceof Json.Obj c)) {
                throw new IllegalArgumentException("a declared column is its name, its column, its type and its"
                        + " declared type, not " + Json.toCompact(n));
            }
            if (!java.util.Set.of("name", "column", "type", "declared").equals(c.fields().keySet())) {
                throw new IllegalArgumentException("a declared column is its name, its column, its type and its"
                        + " declared type, not " + c.fields().keySet());
            }
            columns.add(new Column(c.getString("name"), c.getString("column"), c.getString("type"),
                    c.getString("declared")));
        }
        return new Table(d.getString("table"), List.copyOf(columns));
    }

    /** A table reference {@code ref} of the operation at {@code at}: where it reads an operation by its place in the
     *  batch, an earlier one, or refused by name. */
    private static void before(Json.Obj ref, int at) {
        if (!ref.has("batchOffset")) {
            return;
        }
        if (!(ref.get("batchOffset") instanceof Json.Num n) || !n.isInteger()) {
            throw new IllegalArgumentException("Deephaven operation " + at + " reads by a batch offset that is not a"
                    + " number: " + Json.toCompact(ref));
        }
        long j = n.longValue();
        if (j < 0 || j >= at) {
            throw new IllegalArgumentException("Deephaven operation " + at + " reads operation " + j
                    + ", which is not before it");
        }
    }

    /** The placeholder id of the {@code i}-th id place: positive, its high byte {@link #PLACEHOLDER}. */
    private static int placeholder(int i) {
        if (i < 0 || i > 0xffff) {
            throw new IllegalArgumentException("a Deephaven statement exports at most 65536 tables, not " + (i + 1));
        }
        return PLACEHOLDER << 24 | i;
    }

    /** Where {@code id}'s four bytes stand in {@code bytes}, after its ticket's {@code e}: found exactly once, or
     *  refused by name (a place that could be mistaken is no place). */
    private static int place(byte[] bytes, int id, String what) {
        byte[] ticket = DeephavenWire.exportTicket(id);
        int found = -1;
        for (int i = 0; i + ticket.length <= bytes.length; i++) {
            if (java.util.Arrays.equals(bytes, i, i + ticket.length, ticket, 0, ticket.length)) {
                if (found >= 0) {
                    throw new IllegalStateException(what + "'s place is not one: its ticket stands twice in the bytes");
                }
                found = i + 1;
            }
        }
        if (found < 0) {
            throw new IllegalStateException(what + "'s ticket is not in the bytes written");
        }
        return found;
    }
}
