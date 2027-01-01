// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlType;

import java.util.List;

/**
 * A data product's access point read as a deployment deploys it: its view, or, where it takes parameters, its function
 * called with the read's values (docs/designs/2026-12-29-lite-reads-a-product-as-it-is-deployed.md). It stands where
 * Phase G&frac12; met a {@link TypedAccessPointRead} of it, whose function it never holds: a reader with a right on the
 * view alone is asked for none on what the function reads.
 *
 * @param accessPoint the access point's path, {@code product.accessPoint}
 * @param deployment  the deployment that deploys it, which the read runs on
 * @param schema      the schema it is deployed in, a bare name
 * @param name        the view's or the function's name there, a bare one
 * @param asksItsReader whether its text asks who reads it, which a statement over it does not show
 * @param dates       the dates that a class over its rows may be asked with
 * @param taken       the type each of the function's parameters was made with, in their order; none for a view
 * @param values      a value for each of them
 * @param columns     its columns, as the deploy says them
 * @param info        the access point's relation type
 */
public record TypedDeployedRead(String accessPoint, String deployment, String schema, String name, boolean asksItsReader,
        Dates dates, List<SqlType> taken, List<TypedSpec> values, List<OutputCol> columns, ExprType info) implements TypedSpec {

    /** The dates that a class over what is read may be asked with, its rows being those the access point gives. */
    public enum Dates {
        /** None. */
        NONE,
        /** {@code %latest}: they are those its datasets have as they are known now. */
        LATEST,
        /** Any: the read says that the access point is read, and no statement is planned over it. */
        ANY
    }

    public TypedDeployedRead {
        taken = List.copyOf(taken);
        values = List.copyOf(values);
        columns = List.copyOf(columns);
        if (taken.size() != values.size()) {
            throw new IllegalArgumentException(accessPoint + " takes " + taken.size() + " values, and is given "
                    + values.size());
        }
    }

    @Override
    public List<TypedSpec> children() {
        return values;
    }

    @Override
    public TypedSpec withChildren(List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, values.size(), "TypedDeployedRead");
        return new TypedDeployedRead(accessPoint, deployment, schema, name, asksItsReader, dates, taken, kids, columns, info);
    }

    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedDeployedRead(accessPoint, deployment, schema, name, asksItsReader, dates, taken, values, columns, info);
    }
}
