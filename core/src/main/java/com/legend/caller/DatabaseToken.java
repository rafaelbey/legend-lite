// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.caller;

import com.legend.base.Nullable;

/** A TOKEN A PERSON IS SIGNED IN TO A DATABASE WITH: the database, by its type's name, and the token's kind, as that database
 *  names it. A request's, and gone with it. Its text says none of the token; whether it is good is the database's to say. */
public record DatabaseToken(String database, String kind, String token) {

    /** The header of a request that carries one for {@code database}. */
    public static String header(String database) {
        return "X-" + database + "-Token";
    }

    /** The header beside it, that says its kind. */
    public static String kindHeader(String database) {
        return header(database) + "-Type";
    }

    /** {@code said} without the token, wherever it says it. */
    public @Nullable String hiddenIn(@Nullable String said) {
        return said == null ? null : said.replace(token, "(the token)");
    }

    @Override
    public String toString() {
        return "a token for " + database;
    }
}
