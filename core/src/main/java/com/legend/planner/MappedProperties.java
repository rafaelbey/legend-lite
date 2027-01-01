// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.TypedQuery;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.type.Type;
import com.legend.resolver.StampedCode;
import com.legend.resolver.StoreResolver;

import java.util.List;

/** Which of a class's properties a mapping maps, answered as a query over the class is resolved: what a host asks that
 *  opens a class as a grid, a query of every column it shows. */
public final class MappedProperties {

    private MappedProperties() {
    }

    /** The properties of the class {@code objects} reads ({@code t::Order.all()}) that {@code mapping} maps, its
     *  queries run on {@code runtime}. */
    public static List<String> of(TypedQuery objects, String mapping, String runtime) {
        Type read = objects.resultType().type();
        if (!(read instanceof Type.ClassType cls)) {
            throw new IllegalArgumentException("a class's mapped properties are asked of a query of its objects, and this"
                    + " one answers " + read.typeName());
        }
        ModelContext ctx = objects.context();
        return new StoreResolver(ctx, objects.specs(), StampedCode.NONE,
                (product, dated) -> DataProducts.served(ctx, product, dated, runtime)).mappedProperties(mapping, runtime, cls.fqn());
    }
}
