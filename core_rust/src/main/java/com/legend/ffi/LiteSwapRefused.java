// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

/**
 * A PLACED REFUSAL UNDER THE SWAP THAT NO CATCH OF MAIN'S MAY TAKE (stage R, step R3;
 * docs/rust-port/PHASE3_SHIM_DESIGN.md ruling 73: "one class in core_rust", for an area where no class of the JDK's
 * escapes every catch). An {@code Error}, as main's own {@code com.legend.base.RunScope.Refused} is and for its
 * reason: main's production Java has catches of {@code NotImplementedException} and of {@code RuntimeException}
 * that put something else in the exception's place. Thrown only by {@link LiteSwapRefusal}, for the areas it marks
 * {@link LiteSwapRefusal.Thrown#PAST_EVERY_CATCH}: today deployed-views alone, where a read of an access point stands
 * under {@code UserCallInliner:1049}, {@code PlanAllocations:363} (NotImplementedException) and
 * {@code GraphEmission:1511}, {@code ClassSources:1786} (RuntimeException): driven in
 * {@code SwapRefusalReadPathsTest}. The message is the one wording with the census token.
 *
 * <p>What it costs, knowingly (the swap is temporary and never a production state): the doors that report a
 * refusal by its class ({@code LiteV1Api}, the server's commands) do not take it either, so there the process ends
 * with this error and its text, not with the door's own answer; an HTTP route ends with no answer at all
 * (measured for landing while it was thrown in this class; landing is the JDK's UnsupportedOperationException now).
 */
public final class LiteSwapRefused extends Error {

    private static final long serialVersionUID = 1L;

    /** The refusal, with {@link LiteSwapRefusal}'s wording as its message. */
    public LiteSwapRefused(String message) {
        super(message);
    }
}
