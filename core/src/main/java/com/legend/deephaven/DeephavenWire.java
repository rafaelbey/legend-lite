// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.deephaven;

import com.legend.json.Json;

import java.util.Base64;
import java.util.LinkedHashMap;

/**
 * The pieces of a Deephaven statement that only its sender knows (docs/DEEPHAVEN_PLAN_2026_10_22.md DH11, DH21): an
 * operation's result exported under an id of the sending session, and that export's ticket. It sends nothing: how the
 * bytes travel is the sender's.
 *
 * <p>The plan's statement request ({@link DeephavenRequests}) is its one reader: it writes each with a placeholder id
 * and lists the place, so a session fills its own id in and encodes no statement. The functions that built and checked
 * a whole send here on the Deephaven branch ({@code batch}, {@code keys}, {@code send}, {@code stored},
 * {@code created}, {@code made}, and the reader of an Arrow schema) had no caller but their tests once the plan
 * carried the request's bytes, and are gone (2026-12-18, docs/designs/2026-12-18-deephaven-landing-phase-2.md, answer
 * 3), as are the three that wrote a session's own messages (the ticket a read of an export's rows names, the requests
 * that publish and release an export): those are the driver's, in no plan
 * (docs/designs/2026-12-17-deephaven-statement-request.md, amended 2026-12-18).
 */
public final class DeephavenWire {

    private DeephavenWire() {
    }

    /** {@code n} as one Deephaven operation: an object of exactly one key, the operation's name, whose body is a
     *  message that names no result of its own (the sender's) -- each refused by name, so the statement's readable text
     *  and its bytes say one thing, never a key dropped or a result written over (the parser's refusals until PR #347,
     *  restored on its audit's should-fix 2, 2026-12-19; invariant 4). */
    static Json.Obj operation(Json.Node n) {
        if (!(n instanceof Json.Obj op) || op.fields().size() != 1
                || !(op.fields().values().iterator().next() instanceof Json.Obj body)) {
            throw new IllegalArgumentException("a Deephaven operation is one request, not " + Json.toCompact(n));
        }
        if (body.has("resultId")) {
            throw new IllegalArgumentException("a Deephaven plan names no result of its own: its sender does");
        }
        return op;
    }

    /** {@code op}, one operation ({@link #operation}), with its result exported as {@code exportId}. */
    static Json.Obj exported(Json.Obj op, int exportId) {
        String name = operation(op).fields().keySet().iterator().next();
        LinkedHashMap<String, Json.Node> body = new LinkedHashMap<>(op.getObj(name).fields());
        body.put("resultId", ticket(exportTicket(exportId)));
        LinkedHashMap<String, Json.Node> wrapped = new LinkedHashMap<>();
        wrapped.put(name, new Json.Obj(body));
        return new Json.Obj(wrapped);
    }

    /** A table reference to the export {@code exportId}: its ticket ({@link #exportTicket}), as a statement reads a
     *  table its sending session holds (a kept relation let's, {@link DeephavenRequests}). */
    static Json.Obj exportReference(int exportId) {
        LinkedHashMap<String, Json.Node> r = new LinkedHashMap<>();
        r.put("ticket", ticket(exportTicket(exportId)));
        return new Json.Obj(r);
    }

    /** An export's ticket: {@code e} and the id, a 32-bit little-endian number the sending session chose. */
    static byte[] exportTicket(int exportId) {
        if (exportId <= 0) {
            throw new IllegalArgumentException("a Deephaven export id is positive, not " + exportId);
        }
        return new byte[] {'e', (byte) exportId, (byte) (exportId >>> 8), (byte) (exportId >>> 16),
                (byte) (exportId >>> 24)};
    }

    private static Json.Obj ticket(byte[] bytes) {
        LinkedHashMap<String, Json.Node> t = new LinkedHashMap<>();
        t.put("ticket", new Json.Str(Base64.getEncoder().encodeToString(bytes)));
        return new Json.Obj(t);
    }
}
