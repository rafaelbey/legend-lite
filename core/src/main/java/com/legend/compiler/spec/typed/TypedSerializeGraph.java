package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;

import java.util.ArrayList;
import java.util.List;

/**
 * The RESOLVED graph-serialize envelope (Phase H output; consumed only by
 * the lowerer) &mdash; a relation {@code source} plus the JSON shape to
 * project over it:
 *
 * <ul>
 *   <li>{@code leaves} &mdash; one {@code (property name, row lambda)} per
 *       scalar leaf of the fetch tree, exactly project-column-shaped; the
 *       envelope keys the {@code json_object} by these names. Column
 *       pruning is BY CONSTRUCTION: only tree leaves appear.</li>
 *   <li>{@code children} &mdash; one nested node per class-typed tree
 *       child. The child's {@code source} is the target class's pipeline
 *       FILTERED by the association condition with the PARENT row variable
 *       free ({@code rowVar}) &mdash; the same correlated shape as the
 *       EXISTS material, resolved through the lowerer's enclosing-scope
 *       channel. A to-many child sets {@code arrayWrap}.</li>
 *   <li>{@code arrayWrap} &mdash; aggregate the per-row objects into ONE
 *       JSON-array value ({@code json_group_array}): the SNAPSHOT root and
 *       every to-many child; a to-one child projects the bare object.</li>
 * </ul>
 *
 * <p>{@code info} stays CLASS-typed (the fetched class collection):
 * {@link com.legend.plan.ResultShape} classifies the root GRAPH, and the
 * executor reads the single {@code result} column as the JSON payload.
 *
 * @param source    the resolved relation pipeline supplying the rows
 * @param rowVar    the row variable the leaves bind and children correlate against
 * @param leaves    scalar leaf projections, fetch-tree order
 * @param nested    nested class-typed children, fetch-tree order
 * @param arrayWrap whether the objects aggregate into one JSON array
 * @param bareValue TO-MANY PRIMITIVE leaf mode: exactly one leaf, and the
 *                  aggregation collects the bare VALUES (a JSON array of
 *                  scalars), never json_object envelopes — the engine's
 *                  {@code otherNames: ["abc","def"]} shape
 * @param info      the fetched class collection's type (GRAPH shape)
 * @param readThroughExecuteValues what the program wrote, carried from
 *                  {@link TypedSerialize#readThroughExecuteValues} by the
 *                  resolver: this graph is the values of an {@code execute(...)}
 *                  call (its root's presentation was the plan style's until
 *                  census C12c, 2026-12-03: lite's array on every
 *                  door, legend-engine's fold printed at the edge)
 */
public record TypedSerializeGraph(TypedSpec source, String rowVar,
                                  List<TypedFuncCol> leaves, List<Child> nested,
                                  boolean arrayWrap, boolean bareValue,
                                  @com.legend.base.Nullable String classFqn,
                                  ExprType info,
                                  boolean inlineChild,
                                  List<SubTypePatch> subTypePatches,
                                  @com.legend.base.Nullable String typeKeyName,
                                  boolean fqTypePath,
                                  @com.legend.base.Nullable List<CheckedConstraint> checkedConstraints,
                                  boolean removeNullKeys,
                                  boolean removeEmptySets,
                                  @com.legend.base.Nullable ObjectReference objectReference,
                                  boolean readThroughExecuteValues)
        implements TypedSpec {

    /** The objects of {@code first}, then those of {@code next}, each written by its own graph ({@link #writers}). */
    public static TypedSerializeGraph inTurn(TypedSerializeGraph first, TypedSerializeGraph next) {
        List<TypedSpec> parts = new ArrayList<>(first.children());
        parts.set(0, new TypedConcatenate(first, next, TypedConcatenate.Of.COLLECTIONS, first.info()));
        return (TypedSerializeGraph) first.withChildren(parts);
    }

    /** The graphs that write this one's objects, in turn: itself, or those it puts together ({@link #inTurn}). */
    public List<TypedSerializeGraph> writers() {
        if (!(source instanceof TypedConcatenate c) || !(c.left() instanceof TypedSerializeGraph first)
                || !(c.right() instanceof TypedSerializeGraph next)) {
            return List.of(this);
        }
        List<TypedSerializeGraph> out = new ArrayList<>(first.writers());
        out.addAll(next.writers());
        return out;
    }

    /** This graph as the values of an {@code execute(...)} call (the
     * resolver's carry of {@link TypedSerialize#readThroughExecuteValues});
     * every other component verbatim. */
    public TypedSerializeGraph readThroughExecute() {
        return readThroughExecuteValues ? this : new TypedSerializeGraph(source,
                rowVar, leaves, nested, arrayWrap, bareValue, classFqn, info,
                inlineChild, subTypePatches, typeKeyName, fqTypePath,
                checkedConstraints, removeNullKeys, removeEmptySets,
                objectReference, true);
    }

    /** This envelope with the array aggregate FORCED — the scalar
     * (snapshot) position needs the whole result as one value; all
     * other components carry over verbatim. */
    public TypedSerializeGraph asArrayWrapped() {
        return arrayWrap ? this : new TypedSerializeGraph(source, rowVar,
                leaves, nested, true, bareValue, classFqn, info,
                inlineChild, subTypePatches, typeKeyName,
                fqTypePath, checkedConstraints, removeNullKeys,
                removeEmptySets, objectReference, readThroughExecuteValues);
    }

    /** This graph where its objects are one at most: the object as it is, and no array of it. */
    public TypedSerializeGraph ofOne() {
        return new TypedSerializeGraph(source, rowVar, leaves, nested, false, bareValue, classFqn,
                new ExprType(info.type(), com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_ONE),
                inlineChild, subTypePatches, typeKeyName, fqTypePath, checkedConstraints, removeNullKeys,
                removeEmptySets, objectReference, readThroughExecuteValues);
    }

    /** This graph, {@code written} its leaves. */
    public TypedSerializeGraph withLeaves(List<TypedFuncCol> written) {
        return new TypedSerializeGraph(source, rowVar, written, nested, arrayWrap, bareValue, classFqn, info,
                inlineChild, subTypePatches, typeKeyName, fqTypePath, checkedConstraints, removeNullKeys,
                removeEmptySets, objectReference, readThroughExecuteValues);
    }

    /** The one object this graph writes of {@code row}, {@code written} its leaves. */
    public TypedSerializeGraph ofItsRow(TypedSpec row, List<TypedFuncCol> written) {
        return new TypedSerializeGraph(row, rowVar, written, nested, false, bareValue, classFqn,
                ExprType.one(info.type()), inlineChild, subTypePatches, typeKeyName, fqTypePath, checkedConstraints,
                removeNullKeys, removeEmptySets, objectReference, readThroughExecuteValues);
    }

    /** The reference each root object is answered with, when the fetch asks for one: the text every one of them starts
     *  with, and the reads of the row's primary key, in the key's order, that name its object. */
    public record ObjectReference(String prefix, List<TypedFuncCol> primaryKey) {
        public ObjectReference {
            primaryKey = List.copyOf(primaryKey);
        }
    }

    /** One class constraint riding a CHECKED envelope: the per-row defect
     * gate. Predicate/message are row lambdas (bindings already inlined);
     * the remaining fields are the defect object's constants. {@code message}
     * is null where the constraint has no {@code ~message}: its defect's words
     * are the one catalog's ({@code ErrorKind.CONSTRAINT_VIOLATED}), written by
     * the lowering (stage B's B2b S3, 2026-11-24). */
    public record CheckedConstraint(String id, @com.legend.base.Nullable String externalId, TypedFuncCol predicate,
            @com.legend.base.Nullable TypedFuncCol message, String level, String definerFqn) {
    }

    public TypedSerializeGraph {
        leaves = List.copyOf(leaves);
        nested = List.copyOf(nested);
        subTypePatches = subTypePatches == null ? List.of()
                : List.copyOf(subTypePatches);
    }

    /** The common shape: no type key, unchecked, nulls kept, no object reference. */
    public TypedSerializeGraph(TypedSpec source, String rowVar,
            List<TypedFuncCol> leaves, List<Child> nested, boolean arrayWrap,
            boolean bareValue, @com.legend.base.Nullable String classFqn, ExprType info,
            boolean inlineChild, List<SubTypePatch> subTypePatches) {
        this(source, rowVar, leaves, nested, arrayWrap, bareValue, classFqn,
                info, inlineChild, subTypePatches, null, false, null, false,
                false, null, false);
    }

    /** A ->subType(@X){...} view: leaves reading the subtype member's
     * carrier columns, rendered as a JSON MERGE PATCH over the envelope —
     * NULL values (non-member rows) drop their keys (RFC 7386). */
    public record SubTypePatch(String subTypeFqn, List<TypedFuncCol> leaves,
            TypedFuncCol member, List<Child> children) {
        public SubTypePatch {
            children = children == null ? List.of() : List.copyOf(children);
        }
    }

    /** Patch-free compat (every pre-subType construction). */
    public TypedSerializeGraph(TypedSpec source, String rowVar,
            List<TypedFuncCol> leaves, List<Child> nested, boolean arrayWrap,
            boolean bareValue, @com.legend.base.Nullable String classFqn, ExprType info,
            boolean inlineChild) {
        this(source, rowVar, leaves, nested, arrayWrap, bareValue, classFqn,
                info, inlineChild, List.of());
    }

    /** Correlated node (the common case — an inline child reads the
     * PARENT row directly: embedded ctor bindings, no join/subquery). */
    public TypedSerializeGraph(TypedSpec source, String rowVar,
            List<TypedFuncCol> leaves, List<Child> nested,
            boolean arrayWrap, boolean bareValue,
            @com.legend.base.Nullable String classFqn,
            ExprType info) {
        this(source, rowVar, leaves, nested, arrayWrap, bareValue,
                classFqn, info, false);
    }

    /** Provenance-free compat (nested children, tests). */
    public TypedSerializeGraph(TypedSpec source, String rowVar,
            List<TypedFuncCol> leaves, List<Child> nested, boolean arrayWrap,
            boolean bareValue, ExprType info) {
        this(source, rowVar, leaves, nested, arrayWrap, bareValue, null, info);
    }

    /** The envelope form: objects keyed by leaves ({@code bareValue} = false). */
    public TypedSerializeGraph(TypedSpec source, String rowVar,
            List<TypedFuncCol> leaves, List<Child> nested, boolean arrayWrap,
            ExprType info) {
        this(source, rowVar, leaves, nested, arrayWrap, false, null, info);
    }

    /** One nested hop: the property name, the child's own envelope, and where the child is written in its owner. */
    public record Child(String property, TypedSerializeGraph node, TypedGraphTree.Place place) {
        public Child(String property, TypedSerializeGraph node) {
            this(property, node, TypedGraphTree.Place.VALUE);
        }
    }

    @Override
    public List<TypedSpec> children() {
        List<TypedSpec> out = new ArrayList<>();
        out.add(source);
        leaves.forEach(l -> out.add(l.fn()));
        nested.forEach(c -> out.add(c.node()));
        subTypePatches.forEach(p -> {
            p.leaves().forEach(l -> out.add(l.fn()));
            out.add(p.member().fn());
            p.children().forEach(c -> out.add(c.node()));
        });
        if (objectReference != null) {
            objectReference.primaryKey().forEach(k -> out.add(k.fn()));
        }
        if (checkedConstraints != null) {
            checkedConstraints.forEach(c -> {
                out.add(c.predicate().fn());
                TypedFuncCol message = c.message();
                if (message != null) {
                    out.add(message.fn());
                }
            });
        }
        return out;
    }

    @Override
    public TypedSpec withChildren(java.util.List<TypedSpec> kids) {
        int i = 1;
        java.util.List<TypedFuncCol> ls = new java.util.ArrayList<>(leaves.size());
        for (TypedFuncCol l : leaves) {
            ls.add(new TypedFuncCol(l.name(), (TypedLambda) kids.get(i++), l.documentation()));
        }
        java.util.List<Child> ns = new java.util.ArrayList<>(nested.size());
        for (Child c : nested) {
            ns.add(new Child(c.property(), (TypedSerializeGraph) kids.get(i++), c.place()));
        }
        java.util.List<SubTypePatch> sps = new java.util.ArrayList<>(subTypePatches.size());
        for (SubTypePatch p : subTypePatches) {
            java.util.List<TypedFuncCol> pl = new java.util.ArrayList<>(p.leaves().size());
            for (TypedFuncCol l : p.leaves()) {
                pl.add(new TypedFuncCol(l.name(), (TypedLambda) kids.get(i++), l.documentation()));
            }
            TypedFuncCol mem = new TypedFuncCol(p.member().name(),
                    (TypedLambda) kids.get(i++), p.member().documentation());
            java.util.List<Child> pc = new java.util.ArrayList<>(p.children().size());
            for (Child c : p.children()) {
                pc.add(new Child(c.property(), (TypedSerializeGraph) kids.get(i++)));
            }
            sps.add(new SubTypePatch(p.subTypeFqn(), pl, mem, pc));
        }
        ObjectReference reference = null;
        if (objectReference != null) {
            java.util.List<TypedFuncCol> pks = new java.util.ArrayList<>(objectReference.primaryKey().size());
            for (TypedFuncCol k : objectReference.primaryKey()) {
                pks.add(new TypedFuncCol(k.name(), (TypedLambda) kids.get(i++), k.documentation()));
            }
            reference = new ObjectReference(objectReference.prefix(), pks);
        }
        java.util.List<CheckedConstraint> ccs = null;
        if (checkedConstraints != null) {
            ccs = new java.util.ArrayList<>(checkedConstraints.size());
            for (CheckedConstraint c : checkedConstraints) {
                TypedFuncCol pr = new TypedFuncCol(c.predicate().name(),
                        (TypedLambda) kids.get(i++), c.predicate().documentation());
                TypedFuncCol message = c.message();
                TypedFuncCol msg = message == null ? null : new TypedFuncCol(message.name(),
                        (TypedLambda) kids.get(i++), message.documentation());
                ccs.add(new CheckedConstraint(c.id(), c.externalId(), pr, msg, c.level(), c.definerFqn()));
            }
        }
        TypedSpec.expectChildren(kids, i, "TypedSerializeGraph");
        return new TypedSerializeGraph(kids.get(0), rowVar, ls, ns, arrayWrap,
                bareValue, classFqn, info, inlineChild, sps, typeKeyName,
                fqTypePath, ccs, removeNullKeys, removeEmptySets,
                reference, readThroughExecuteValues);
    }
    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedSerializeGraph(source, rowVar, leaves, nested, arrayWrap, bareValue, classFqn, info, inlineChild, subTypePatches, typeKeyName, fqTypePath, checkedConstraints, removeNullKeys, removeEmptySets, objectReference, readThroughExecuteValues);
    }
}
