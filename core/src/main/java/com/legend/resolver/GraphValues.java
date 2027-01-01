// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.base.Nullable;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedGraphFetch;
import com.legend.compiler.spec.typed.TypedGraphTree;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedSerialize;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.compiler.spec.typed.TypedSubst;
import com.legend.error.CatalogFeature;
import com.legend.error.NotImplementedException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * The values a graph's tree and its rules compute, each a function of one object. They are read, planned and rewritten
 * as the columns of a projection of the graph's objects are ({@link #over}), and stand in the tree again as what each
 * came to ({@link #of}).
 */
record GraphValues(List<TypedGraphTree> tree, @Nullable List<TypedGraphTree.Rule> rules) {

    static GraphValues of(TypedSerialize graph) {
        return new GraphValues(graph.tree(), graph.source() instanceof TypedGraphFetch f ? f.rules() : null);
    }

    boolean areNone() {
        return functions().isEmpty();
    }

    /** A projection of {@code objects}, a column a value. */
    TypedProject over(TypedSpec objects) {
        List<TypedFuncCol> columns = new ArrayList<>();
        List<Type.Column> row = new ArrayList<>();
        for (TypedLambda f : functions()) {
            String name = "v" + columns.size();
            ExprType value = f.body().get(f.body().size() - 1).info();
            columns.add(new TypedFuncCol(name, f, null));
            row.add(new Type.Column(name, value.type(), value.multiplicity()));
        }
        return new TypedProject(objects, columns, ExprType.one(new Type.RelationType(row)));
    }

    /** These, each as the column of {@code projection} it is. */
    GraphValues of(TypedProject projection) {
        Iterator<TypedFuncCol> columns = projection.columns().iterator();
        return with(f -> columns.next().fn());
    }

    /** These, each {@code changed}: in the order of {@link #functions}. */
    GraphValues with(UnaryOperator<TypedLambda> changed) {
        return new GraphValues(nodes(tree, changed), rules(rules, changed));
    }

    /** These, what the row itself holds written in place: a list as it is, and an object's nodes as the row's own. */
    GraphValues inPlace() {
        return new GraphValues(tree.stream().map(GraphValues::inPlace).toList(), rules);
    }

    private List<TypedLambda> functions() {
        List<TypedLambda> out = new ArrayList<>();
        with(f -> {
            out.add(f);
            return f;
        });
        return out;
    }

    private static TypedGraphTree inPlace(TypedGraphTree node) {
        TypedLambda f = node.value();
        if (f == null) {
            return node;
        }
        if (GraphEmission.ownObject(f)) {
            return node.holding(f, node.children().stream().map(GraphValues::inPlace).toList(), node.rules());
        }
        if (!(f.body().get(0) instanceof TypedSerialize held)) {
            return node;
        }
        if (!(held.source() instanceof TypedGraphFetch fetch)) {
            return node.holding(new TypedLambda(f.parameters(), List.of(held.source()), ExprType.one(new Type.FunctionType(
                    f.functionType().params(), new Type.Param(held.source().info().type(),
                            f.functionType().result().multiplicity())))), List.of(), null);
        }
        if (!GraphEmission.ownObject(new TypedLambda(f.parameters(), List.of(fetch.source()), f.info()))) {
            throw new NotImplementedException(CatalogFeature.GRAPH_FETCH, "a graph child that is its owner's own"
                    + " object, kept where a condition holds, is not supported yet");
        }
        GraphValues own = of(held).inPlace();
        TypedVariable row = new TypedVariable(f.parameters().get(0),
                ExprType.one(f.functionType().params().get(0).type()));
        return node.holding(new TypedLambda(f.parameters(), List.of(row), f.info()), own.tree(), own.rules());
    }

    private static List<TypedGraphTree> nodes(List<TypedGraphTree> tree, UnaryOperator<TypedLambda> changed) {
        List<TypedGraphTree> out = new ArrayList<>();
        for (TypedGraphTree t : tree) {
            TypedLambda f = t.value();
            if (f == null) {
                out.add(t);
            } else if (GraphEmission.ownObject(f)) {
                List<TypedGraphTree> kids = nodes(t.children(), changed);
                out.add(t.holding(f, kids, rules(t.rules(), changed)));
            } else {
                out.add(t.holding(changed.apply(f), t.children(), t.rules()));
            }
        }
        return out;
    }

    private static @Nullable List<TypedGraphTree.Rule> rules(@Nullable List<TypedGraphTree.Rule> rules,
            UnaryOperator<TypedLambda> changed) {
        if (rules == null) {
            return null;
        }
        List<TypedGraphTree.Rule> out = new ArrayList<>();
        for (TypedGraphTree.Rule r : rules) {
            TypedLambda predicate = changed.apply(r.predicate());
            TypedLambda message = r.message();
            out.add(new TypedGraphTree.Rule(r.id(), r.externalId(), r.level(), r.definer(), predicate,
                    message == null ? null : changed.apply(message)));
        }
        return out;
    }
}
