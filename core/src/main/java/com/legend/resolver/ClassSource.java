package com.legend.resolver;

import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedSpec;
import java.util.Map;
/**
 * The resolver's view of one (mapping, class) pair &mdash; the synthesized
 * mapping body split at its {@code map(row|^Class(...))} terminal:
 *
 * <pre>
 *   tableReference -&gt; [joinslots] -&gt; [~filter] -&gt; [~groupBy/~distinct]   = pipeline
 *   map(row | ^Class(prop = expr, ...))                                  = rowVar + bindings
 * </pre>
 *
 * The binding table is the map-terminal invariant's currency: every
 * relation-returning consumer resolves {@code $p.prop} to
 * {@code bindings.get(prop)} (a typed expression over {@link #rowVar},
 * {@code toOne} wrappers explicit per H1's emission), and the terminal
 * itself never survives into relation-shaped output.
 *
 * <p>IMMUTABLE and memoized per (mapping, class) &mdash; shared node objects
 * are safe (typed records are immutable; the lowerer allocates aliases per
 * occurrence); only {@link #rowVar}-bearing expressions are freshened per
 * instantiation by the substitution engine.
 *
 * @param mappingFqn the mapping this extraction was resolved against
 * @param classFqn   the mapped class
 * @param setId      the set's effective id ({@code SetId}), or null for a source no binding gives (a JSON frame)
 * @param pipeline   the relation pipeline (body minus the map terminal) —
 *                   mapping ~filter / joinslots / groupBy / distinct intact
 * @param rowVar     the map lambda's row parameter name
 * @param bindings   property name &rarr; the {@code ^Class} value expression
 *                   (LinkedHashMap: declaration order is load-bearing); a
 *                   {@code TypedRefusal} for a property that cannot be read
 * @param rowType    the pipeline's output row schema
 * @param over       the source a model-to-model set is composed over, its
 *                   source class's; null for a set that reads its own rows
 * @param merged     whether any of its rows are a merge operation's, its own, those of the source it is composed
 *                   over or those a navigation re-roots it on: a graph fetch of them, which would make one object of
 *                   those the merge matches, is refused
 * @param context    what it was read in: the mapping and runtime, the chain,
 *                   the JSON connections, and the constructed tree whose
 *                   instances it reads as inline rows. Every navigation
 *                   target, subtype cast and association join fetched FOR
 *                   this source is read in it too: read outside it, a target
 *                   would come from other data than its source does
 */
public record ClassSource(
        String mappingFqn,
        String classFqn,
        @com.legend.base.Nullable String setId,
        TypedSpec pipeline,
        String rowVar,
        Map<String, TypedSpec> bindings,
        Type.RelationType rowType,
        @com.legend.base.Nullable ClassSource over,
        String composedPrefix,
        @com.legend.base.Nullable String castGate,
        boolean merged,
        StoreResolver.Context context) {

    /** The setId of a resolver-built UNION source (an operation-set union
     * synthesized here over its members, or a concatenated-navigation
     * union head). */
    public static final String UNION_SET_ID = "union";


    public ClassSource {
        bindings = new RowReads(bindings, rowVar, rowType, composedPrefix);
    }

    /** The chain was ->cast(@gate) over a PARTIAL-membership row: reads
     * of the gate class's own properties route through the row's subtype
     * columns, witness-gated (the value-position cast rule); rows that
     * do not conform were made to RAISE by the chain's gate filter. */
    public ClassSource withCastGate(@com.legend.base.Nullable String gate) {
        return new ClassSource(mappingFqn, classFqn, setId, pipeline, rowVar,
                bindings, rowType, over, composedPrefix, gate, merged, context);
    }

    ClassSource(String mappingFqn, String classFqn,
            @com.legend.base.Nullable String setId, TypedSpec pipeline,
            String rowVar, Map<String, TypedSpec> bindings,
            Type.RelationType rowType,
            @com.legend.base.Nullable ClassSource over, boolean merged, StoreResolver.Context context) {
        this(mappingFqn, classFqn, setId, pipeline, rowVar, bindings,
                rowType, over, "", null, merged, context);
    }

    /** This source's objects, read off {@code rows}. */
    ClassSource withRows(TypedSpec rows) {
        return new ClassSource(mappingFqn, classFqn, setId, rows, rowVar, bindings,
                Type.requireRelationSchema(rows.info().type()), over, composedPrefix, castGate, merged, context);
    }

    /** The rows of this source as those of objects of {@code cls} that have the properties {@code lines} does: an object
     *  that a row holds for its owner. */
    ClassSource withLines(String cls, Map<String, TypedSpec> lines) {
        return new ClassSource(mappingFqn, cls, setId, pipeline, rowVar, lines, rowType, over, composedPrefix, null,
                merged, context);
    }

    /** This source, some of whose rows are a merge operation's. */
    ClassSource asMerged() {
        return new ClassSource(mappingFqn, classFqn, setId, pipeline, rowVar,
                bindings, rowType, over, composedPrefix, castGate, true, context);
    }

    /** A FLATTENED (re-rooted) source: this class's own physical columns
     * ride the composed row under {@code prefix} — a chained association
     * hop's column-space condition re-points its parent reads through it
     * (the depth leg, 2026-09-02). Empty on a root source. */
    public ClassSource withComposedPrefix(String prefix) {
        return new ClassSource(mappingFqn, classFqn, setId, pipeline, rowVar,
                bindings, rowType, over, prefix, castGate, merged, context);
    }

    /** A source composed over no other (relational sets, synthesized
     * unions) — consumers requiring source identity fall back to
     * structural checks (audit 24 F4). */
    ClassSource(String mappingFqn, String classFqn,
            @com.legend.base.Nullable String setId,
            TypedSpec pipeline, String rowVar,
            Map<String, TypedSpec> bindings, Type.RelationType rowType,
            boolean merged, StoreResolver.Context context) {
        this(mappingFqn, classFqn, setId, pipeline, rowVar, bindings,
                rowType, null, merged, context);
    }

    /** The mapping that {@code step}, a navigate step of this source's pipeline, finds its target in: that of the
     *  innermost source holding the step, for a composed source keeps the steps of the one it is over. */
    String mappingOf(com.legend.compiler.spec.typed.TypedNavigate step) {
        return over != null && Pipelines.outerNavSteps(over.pipeline()).values().stream()
                .anyMatch(s -> s.alias().equals(step.alias()) && s.target().equals(step.target()))
                ? over.mappingOf(step) : mappingFqn;
    }

    /** The mapping that {@code sourceClass}, the class of a source this one is composed over, is read in. */
    String mappingOfSource(String sourceClass) {
        if (over == null) {
            throw new IllegalStateException("resolver bug: '" + classFqn + "' in '" + mappingFqn
                    + "' is composed over no source of class '" + sourceClass + "'");
        }
        return over.classFqn().equals(sourceClass) ? over.mappingFqn() : over.mappingOfSource(sourceClass);
    }

    /** Refuses what reads {@code path} where this set's line for it is one lite cannot read, an embedded object's
     *  among them: nothing else by the property's name answers for the line. A block with a join for what it does not
     *  map is left to its reader, which takes the block's lines or the join. */
    void refuseUnreadable(java.util.List<String> path) {
        TypedSpec line = bindings.get(SyntheticHeads.realHead(path.get(0)));
        for (int hop = 1; line != null; hop++) {
            line = Pipelines.unwrapToOne(line);
            if (line instanceof com.legend.compiler.spec.typed.TypedRefusal refused) {
                throw refused.atUse();
            }
            line = hop < path.size() && line instanceof com.legend.compiler.spec.typed.TypedNewInstance block
                    ? block.properties().get(SyntheticHeads.realHead(path.get(hop))) : null;
        }
    }
}
