// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

/**
 * A PLACED REFUSAL UNDER THE SWAP THAT NO CATCH OF MAIN'S MAY TURN INTO AN ANSWER (stage R, step R3;
 * docs/rust-port/PHASE3_SHIM_DESIGN.md ruling 73). An {@code Error}, as main's own
 * {@code com.legend.base.RunScope.Refused} is and for its reason: main's production Java has catches of
 * {@code NotImplementedException} and of {@code RuntimeException} that give a value in the exception's place
 * ({@code HistoryPlanner.viewAsks} returns null and the compile check of a deployed view reports nothing; the
 * resolver falls back to another route), and under the swap that value would be an answer main does not give, with
 * no error. Thrown only by {@link LiteSwapRefusal} for the areas it marks; the message is the one wording with the
 * census token.
 *
 * <p>What it costs, knowingly (the swap is temporary and never a production state): the doors that report a
 * refusal by its class ({@code LiteV1Api}, the server's commands) do not take it either, so there the process ends
 * with this error and its text, not with the door's own answer.
 */
public final class LiteSwapRefused extends Error {

    private static final long serialVersionUID = 1L;

    /** The refusal, with {@link LiteSwapRefusal}'s wording as its message. */
    public LiteSwapRefused(String message) {
        super(message);
    }
}
