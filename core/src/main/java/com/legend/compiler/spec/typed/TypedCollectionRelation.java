package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;

import java.util.List;

/**
 * {@code relation::variant::flatten(collection, ~col)} &mdash; a scalar or
 * variant COLLECTION materialized as a ONE-COLUMN relation (real
 * flatten.pure). Lowers to {@code SELECT UNNEST(value) AS col}, or to
 * the list's elements with their places.
 *
 * @param value  the collection expression (scalar position)
 * @param column the single output column's name
 * @param place  the name of a second column holding each value's place in the collection; null for none
 * @param info   the {@code Relation<(col:T)>} schema, {@code place} an Integer beside it
 */
public record TypedCollectionRelation(TypedSpec value, String column, @com.legend.base.Nullable String place,
        ExprType info) implements TypedSpec {

    @Override
    public List<TypedSpec> children() {
        return List.of(value);
    }

    @Override
    public TypedSpec withChildren(java.util.List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, 1, "TypedCollectionRelation");
        return new TypedCollectionRelation(kids.get(0), column, place, info);
    }
    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedCollectionRelation(value, column, place, info);
    }
}
