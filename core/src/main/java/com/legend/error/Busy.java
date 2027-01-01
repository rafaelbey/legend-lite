// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.error;

/**
 * A REQUEST THAT FOUND ITS KEPT DATABASE IN ANOTHER REQUEST'S USE, and waited for it as long as the server allows
 * (the serving path's D13; docs/records/serving-path-2026-12-11/PLAN.md, step 6): nothing ran for it, and the client
 * may ask again. Lite's door answers it 503, kind {@code busy}, with a {@code Retry-After} of its own
 * ({@code LiteV1Api}), never the wait: a client that has waited is not told to wait as long again.
 */
public final class Busy extends RuntimeException {

    public Busy(String message) {
        super(message);
    }
}
