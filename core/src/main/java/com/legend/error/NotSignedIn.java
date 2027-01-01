// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.error;

/**
 * A REQUEST THAT DID NOT SHOW WHO IS ASKING, where its database is opened as the person who is: no ticket, one that does
 * not hold, or one the server may not use. Nothing was opened. Lite's door answers it kind {@code signIn}: 401, which asks
 * the client for a ticket, or 403 where a good one was sent and another like it would change nothing.
 */
public final class NotSignedIn extends RuntimeException {

    private final boolean known;

    /** {@code known}: whether the request showed who is asking, and only the use of their ticket is missing. */
    public NotSignedIn(String message, boolean known) {
        super(message);
        this.known = known;
    }

    public boolean known() {
        return known;
    }
}
