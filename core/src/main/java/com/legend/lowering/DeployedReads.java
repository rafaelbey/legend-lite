// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedDeployedRead;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.lowering.Resolvers.ColumnResolver;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.List;

/** A read of what is deployed for a data product's access point ({@link TypedDeployedRead}), as the source of a select. */
final class DeployedReads {

    private DeployedReads() {
    }

    /** {@code read}'s view, or its function called with the read's values. {@code outer}: the rows around it, which a
     *  value may read. */
    static SqlSource.Deployed source(Lowerer lo, TypedDeployedRead read, List<ColumnResolver> outer) {
        ColumnResolver around = (v, name) -> {
            for (ColumnResolver row : outer) {
                if (Resolvers.Resolution.attempt(() -> lo.correlated(() -> row.resolve(v, name)))
                        instanceof Resolvers.Resolution.Resolved found) {
                    return found.expr();
                }
            }
            if (outer.isEmpty()) {
                throw new IllegalStateException("a value of " + read.accessPoint() + " reads the column " + name
                        + ", which no row around it has");
            }
            // a row around it may hold the column where its select cannot write it in place (a group's, a window's):
            // the boundary that made the row isolates its select and asks again, and refuses by name where none has it
            throw new Resolvers.UnfoldableRef(name == null ? "<whole variable>" : name, true);
        };
        List<SqlSource.Deployed.Argument> arguments = new ArrayList<>();
        for (int i = 0; i < read.values().size(); i++) {
            SqlType taken = read.taken().get(i);
            arguments.add(new SqlSource.Deployed.Argument(value(lo, read.values().get(i), taken, around), taken));
        }
        return new SqlSource.Deployed(read.accessPoint(), read.deployment(), read.schema(), read.name(),
                read.asksItsReader(), arguments, lo.nextAlias(), read.columns());
    }

    private static SqlExpr value(Lowerer lo, TypedSpec value, SqlType taken, ColumnResolver around) {
        if (taken instanceof SqlType.Array) {
            return value instanceof TypedCollection listed ? new SqlExpr.ArrayLit(listed.elements().stream().map(e ->
                    lo.scalar(e, around)).toList(), new TypeFact.Typed(taken))
                    : PureSql.asList(lo.scalar(value, around), !(value.info().multiplicity() instanceof Multiplicity.Bounded b
                            && Integer.valueOf(1).equals(b.upper())));
        }
        return value instanceof TypedCollection none && none.elements().isEmpty() ? new SqlExpr.NullLit()
                : lo.scalar(value, around);
    }
}
