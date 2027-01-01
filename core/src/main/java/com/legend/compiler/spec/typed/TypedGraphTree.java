package com.legend.compiler.spec.typed;

import java.util.List;
import java.util.Objects;

/**
 * One node of a checked graph-fetch tree {@code #{Class{a, b{c}}}#}: a property
 * (validated against its owner class) and its sub-tree. A component of
 * {@link TypedGraphFetch} / {@link TypedSerialize} &mdash; not a {@link TypedSpec}.
 *
 * @param property the property name at this level
 * @param children the nested sub-tree, empty for a leaf
 */
public record TypedGraphTree(String property, List<TypedGraphTree> children,
        @com.legend.base.Nullable String alias, List<TypedSpec> args, boolean sweep,
        @com.legend.base.Nullable String subTypeFqn, @com.legend.base.Nullable TypedLambda value,
        @com.legend.base.Nullable String valueClass, @com.legend.base.Nullable List<Rule> rules,
        Place place) {

    /** Where the objects of a node are written in the object that holds them. */
    public enum Place {
        /** In its value, under the node's key. */
        VALUE,
        /** Nowhere: a checked fetch reached them for a constraint, so their defects are answered and their value is
         *  not. */
        DEFECTS,
        /** Beside its value, as what the object was made from: a checked object's source. A node of a class under
         *  its object's own that is placed here is a source's: what was read of the object as that class, and no view
         *  of the class that a fetch's tree asks. */
        SOURCE
    }

    /** A constraint the objects of a node are checked by, where the resolver has written it over the object the
     *  node's rows are read from: {@code predicate} and {@code message} are of that object. */
    public record Rule(String id, @com.legend.base.Nullable String externalId, String level, String definer,
            TypedLambda predicate, @com.legend.base.Nullable TypedLambda message) {}

    /** A node whose value is an expression over its owner's instance. */
    public static TypedGraphTree of(String key, TypedLambda value, @com.legend.base.Nullable String valueClass,
            List<TypedGraphTree> children) {
        return new TypedGraphTree(key, children, key, List.of(), false, null, value, valueClass, null, Place.VALUE);
    }

    /** This node with the class its objects are written as, the rules they are checked by, and where they are
     *  written. */
    public TypedGraphTree written(@com.legend.base.Nullable String as, @com.legend.base.Nullable List<Rule> by,
            Place at) {
        return new TypedGraphTree(property, children, alias, args, sweep, subTypeFqn, value, as, by, at);
    }

    /** This node holding {@code of}, with {@code nodes} below it and checked by {@code by}. */
    public TypedGraphTree holding(TypedLambda of, List<TypedGraphTree> nodes, @com.legend.base.Nullable List<Rule> by) {
        return new TypedGraphTree(property, nodes, alias, args, sweep, subTypeFqn, of, valueClass, by, place);
    }

    public TypedGraphTree(String property, List<TypedGraphTree> children,
            @com.legend.base.Nullable String alias, List<TypedSpec> args, boolean sweep,
            @com.legend.base.Nullable String subTypeFqn) {
        this(property, children, alias, args, sweep, subTypeFqn, null, null, null, Place.VALUE);
    }

    // no "qualified" mark: whether `prop()` or `prop` was written is on no wire, and nothing may read it
    // (leg 8 step 2, with the Compiler Rewrite line)
    public TypedGraphTree {
        Objects.requireNonNull(property, "property");
        Objects.requireNonNull(place, "place");
        children = List.copyOf(children);
        args = args == null ? List.of() : List.copyOf(args);
    }

    /** Non-subType node (every pre-subType shape). */
    public TypedGraphTree(String property, List<TypedGraphTree> children,
            @com.legend.base.Nullable String alias, List<TypedSpec> args, boolean sweep) {
        this(property, children, alias, args, sweep, null);
    }

    /** Non-sweep node with alias and call args (the pre-sweep shape). */
    public TypedGraphTree(String property, List<TypedGraphTree> children,
            @com.legend.base.Nullable String alias, List<TypedSpec> args) {
        this(property, children, alias, args, false, null);
    }

    /** Aliased node without call args. */
    public TypedGraphTree(String property, List<TypedGraphTree> children,
            @com.legend.base.Nullable String alias) {
        this(property, children, alias, List.of(), false, null);
    }

    /** Un-aliased node (the common spelling). */
    public TypedGraphTree(String property, List<TypedGraphTree> children) {
        this(property, children, null, List.of(), false, null);
    }
}
