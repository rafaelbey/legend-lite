// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.error;

import java.time.Duration;

/**
 * A REQUEST THAT FOUND ITS KEPT DATABASE IN ANOTHER REQUEST'S USE, and waited for it as long as the server allows
 * (the serving path's D13; docs/records/serving-path-2026-12-11/PLAN.md, step 6): nothing ran for it, and the client
 * may ask again after {@link #retryAfter}. Lite's door answers it 503, kind {@code busy}, with {@code Retry-After},
 * from the layer that bounds a wait (the serving path's phase 3, keeping); before it no caller of {@code exec.Wait}
 * passes a bound, so none is thrown.
 */
public final class Busy extends RuntimeException {

    private final Duration retryAfter;

    public Busy(String message, Duration retryAfter) {
        super(message);
        this.retryAfter = retryAfter;
    }

    /** How long the client may wait before it asks again: the wait it was given, which a retry sooner would not
     *  shorten. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
