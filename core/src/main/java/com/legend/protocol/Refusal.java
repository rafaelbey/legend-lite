// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;

/**
 * A refusal of the protocol JSON a reader reads ({@link Fields}) that names no place yet: a check over values already
 * read, a record's own rule. It never leaves the readers: the rule reading the innermost object places it there
 * ({@link Fields#read}), as every other refusal is placed where it is raised, a plain {@link IllegalArgumentException}
 * (the doors name an error by its class, {@code IllegalArgumentException} for a refusal of the JSON, as main's did;
 * the second audit of PR #322's must-fix 3, 2026-12-16).
 */
final class Refusal extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    Refusal(String message) {
        super(message);
    }

    /** This refusal, placed at {@code offset} of the cursor's text (none when the JSON is no text's), where it was
     *  raised. */
    IllegalArgumentException at(JsonCursor c, int offset) {
        String p = c.place(offset);
        IllegalArgumentException placed = new IllegalArgumentException(getMessage() + (p == null ? "" : ", at " + p));
        placed.setStackTrace(getStackTrace());
        return placed;
    }
}
