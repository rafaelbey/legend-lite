// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol.spec;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A data product's access point read as a relation, {@code #P{product.accessPoint}#}, or
 * {@code #P{product.accessPoint(%2026-12-22, 'C1')}#} where its function takes parameters
 * (docs/designs/2026-12-18-querying-data-products.md, item 1). The wire shape is legend-studio's
 * ({@code V1_DataProductAccessor}, read at {@code d0dd7ee}): a {@code classInstance} of type {@code P} whose value
 * holds {@code path}, the product's full name then the access point's id, and {@code parameters}, each value's text
 * ({@link com.legend.protocol.AccessPointValues}). The pinned legend-engine 4.145.0 reads no such accessor (register:
 * data-product-shape).
 *
 * <p>The compiler types it as the access point's function, typed when a query first reads it, the rest of the query
 * composed on its relation ({@code compiler.spec.AccessPointReads}).
 *
 * @param product     the product's name as written; its full name once the name resolver has run
 * @param accessPoint the access point's id, in any of the product's groups
 * @param values      a value for each of its function's parameters, in their order: read as one of the forms {@link
 *                    com.legend.protocol.AccessPointValues} names, any expression once a let is inlined into it
 * @param pos         the whole literal's span
 */
public record DataProductAccessor(String product, String accessPoint, List<ValueSpecification> values,
        @com.legend.base.Nullable com.legend.protocol.SourceInfo pos) implements ValueSpecification {

    public DataProductAccessor {
        Objects.requireNonNull(product, "product");
        Objects.requireNonNull(accessPoint, "accessPoint");
        values = List.copyOf(values);
    }

    /** A read of an access point with its own function's {@code parameters} for values, {@code {day: StrictDate[1]|
     *  #P{product.accessPoint($day)}#}}: what a compile types of an access point, so it finds what a query's read
     *  would. A parameter with no type is left out of the lambda's, and is refused as the function is typed. */
    public static LambdaFunction withItsOwnParameters(String product, String accessPoint, List<Variable> parameters) {
        List<ValueSpecification> values = new ArrayList<>();
        parameters.forEach(p -> values.add(new Variable(p.name())));
        return new LambdaFunction(parameters.stream().filter(p -> p.type() != null).toList(),
                List.of(new DataProductAccessor(product, accessPoint, values, null)), null);
    }

    /** This read with the product's name {@code fullName} (the name resolver's rewrite). */
    public DataProductAccessor withProduct(String fullName) {
        return fullName.equals(product) ? this : new DataProductAccessor(fullName, accessPoint, values, pos);
    }

    /** This read with {@code values} in place of its own. */
    public DataProductAccessor withValues(List<ValueSpecification> values) {
        return new DataProductAccessor(product, accessPoint, values, pos);
    }

    /** Position is excluded from equality, as on every value specification ({@code ValueSpecEqualityTest}). */
    @Override
    public boolean equals(Object o) {
        return o instanceof DataProductAccessor other && product.equals(other.product())
                && accessPoint.equals(other.accessPoint()) && values.equals(other.values());
    }

    @Override
    public int hashCode() {
        return Objects.hash(product, accessPoint, values);
    }
}
