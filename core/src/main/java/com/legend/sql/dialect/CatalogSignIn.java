// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import java.util.List;

/** The statements that sign a session of a database in to a catalog its tables are in: the one of {@code ways} that its
 *  runner has the values of, those bound, and then {@code attach}. */
public record CatalogSignIn(List<Way> ways, String attach) {

    /** One way to say who signs in: a {@code statement}, and what each {@code ?} of it stands for, in order. */
    public record Way(String statement, List<Value> values) {
    }

    public enum Value { ID, SECRET, TOKEN }
}
