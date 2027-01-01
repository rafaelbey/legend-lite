// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.ModelBuilder.IndexedJoin;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.model.JoinChainElement;
import com.legend.model.PropertyMapping;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
/**
 * Pipeline state: accumulated AST plus aliases for hops that have
 * been emitted. Each alias corresponds to a sub-row (clean
 * {@code join} slot) or a class-instance slot ({@code legacyNavigate}).
 */
final class Pipeline {
    /** The rows as they are now. */
    private TypedSpec expr;
    /** The rows after each thing made of the table or view they start from, the set's own filter and grouping apart. */
    private final List<Made> made = new java.util.ArrayList<>();
    /** The pipeline of the set this one's extends, whose rows are these while the two are made alike; null where there is
     *  none, and where they part after the rows they start from. */
    private final @com.legend.base.Nullable Pipeline like;
    final Map<String, String> aliasToTargetTable = new LinkedHashMap<>();
    final Set<String> classSlots = new HashSet<>();
    /** The slot of each physical sub-row hop: chains that begin with the same joins share their hops, and a chain is
     *  read back through the joins it takes, however it is spelled ({@link #slotAfter}). */
    final Map<Step, String> slotOfStep = new java.util.HashMap<>();
    /** The chains the expressions over its rows take, as the load step resolved them, by how each is written. */
    private final Map<Written, ResolvedSet.Chain> navigated = new java.util.HashMap<>();
    /** The join of each physical sub-row slot. */
    final Map<String, JoinChainEmission.Joined> joined = new LinkedHashMap<>();
    /** Class-typed navigate slots: property name -> MINTED alias (differs
     * when the property name collides with a physical main-table column
     * — the milestoningmap 'exchange' case). */
    final Map<String, String> navSlotByProp = new LinkedHashMap<>();
    /** The main table's columns the properties' joins start from: a {@code ~distinct} set is distinct by them too. */
    final Set<String> joinKeys = new java.util.LinkedHashSet<>();
    /** The values a {@code ~distinct} set's rows are distinct by: a line's computed value, by the line, in the column
     *  it is computed into beneath the distinct. */
    final Map<PropertyMapping, String> distinctValues = new java.util.IdentityHashMap<>();
    /** What lite cannot write of a line's own part of the pipeline: its value is refused with it. */
    private final Map<PropertyMapping, com.legend.error.UnsupportedMappingException> unwritten =
            new java.util.IdentityHashMap<>(1);
    /** What lite cannot write of a hop an expression takes: what reads past it is refused with it. */
    private final Map<Step, com.legend.error.UnsupportedMappingException> unreached = new java.util.HashMap<>(0);
    /** Nav-slot OWNER class (property name -> owning class FQN): the
     * collision guards fire only across DIFFERENT owners — same-owner
     * same-name routed siblings dedup into one routed navigate
     * (ledger cluster 66). */
    final Map<String, String> navSlotOwner = new LinkedHashMap<>();
    // Physical (non-class) target tables reached by MORE THAN ONE distinct
    // sub-row slot and which are NOT the main table. A bare column ref to
    // such a table (in a filter/expression/groupBy/column PM) cannot
    // identify which sub-row is meant, so it is left unbound in the row
    // scope and a read fails loudly (see columnRead / translateRelOp)
    // instead of silently resolving to an arbitrary sub-row. Pin the
    // intended sub-row with a join-terminal column (| T.COL) instead.
    final Set<String> ambiguousTables = new HashSet<>();
    /** Of a {@code ~groupBy} set, the name each column of the main table that is a key has in the grouped rows, which its
     *  links navigate; null of any other set. */
    final @com.legend.base.Nullable Map<String, String> groupKeys;
    /** Of a {@code ~groupBy} set, the grouped row's column each property reads
     * ({@link GroupBySynthesis#columnsOf}). */
    final Map<String, String> groupedColumns = new LinkedHashMap<>();
    /** Whether this is a view's own pipeline: physical hops only, of no mapping. */
    private final boolean ofView;
    /** The lifted view bodies every hop onto a view reads (E.5, LiftedViews). */
    final LiftedViews views;

    /** A physical hop: the slot it starts from, null for the set's own row, and the join it takes. The join is its
     *  definition itself: two databases may each declare one of the same name, or one that reads alike. */
    record Step(@com.legend.base.Nullable String from, IndexedJoin join) {
        @Override public boolean equals(@com.legend.base.Nullable Object other) {
            return other instanceof Step step && join == step.join && java.util.Objects.equals(from, step.from);
        }

        @Override public int hashCode() {
            return 31 * System.identityHashCode(join) + java.util.Objects.hashCode(from);
        }
    }

    /** A chain as an expression writes it, and the database it is written from. */
    record Written(String db, List<JoinChainElement> hops) {
    }

    /** {@code rows}, and what they are made by: all that decides them but the rows they are made of. {@code alike}:
     *  whether these and all before them are made as those of the set this one's extends. */
    private record Made(Object by, TypedSpec rows, boolean alike) {
    }

    /** The section the pipeline's text is written in: the mapping's, or a view's database's. */
    final SynthesizedNames.Section names;

    /** The table or view its rows start from. */
    final StoreRelation main;

    /** What its rows, and all that reads them, are written with. */
    final BodyBuilder b;

    /** A pipeline of the rows of {@code main}. {@code parent}: the one of the set its set extends; {@code throughout}:
     *  whether what is made of the rows may be that one's too, or only the rows it starts from. */
    Pipeline(BodyBuilder b, LiftedViews views, SynthesizedNames.Section names, StoreRelation main,
            @com.legend.base.Nullable Map<String, String> groupKeys, @com.legend.base.Nullable Pipeline parent,
            boolean throughout) {
        this(b, null, false, views, names, main, groupKeys, parent, throughout);
    }

    private Pipeline(BodyBuilder b, @com.legend.base.Nullable TypedSpec rows, boolean ofView, LiftedViews views,
            SynthesizedNames.Section names, StoreRelation main,
            @com.legend.base.Nullable Map<String, String> groupKeys, @com.legend.base.Nullable Pipeline parent,
            boolean throughout) {
        this.b = b;
        this.groupKeys = groupKeys;
        this.main = main;
        this.ofView = ofView;
        this.views = java.util.Objects.requireNonNull(views, "views");
        this.names = java.util.Objects.requireNonNull(names, "names");
        this.like = throughout ? parent : null;
        this.expr = rows != null ? rows : start(parent);
    }

    /** The rows a set starts from: its parent's where the two start from one table. A view's are made for each set: a
     *  query that reads both writes what they hold in common once, as a WITH, which a small view is not worth. */
    private TypedSpec start(@com.legend.base.Nullable Pipeline parent) {
        From from = new From(main.db(), main.table(), main.view());
        Made theirs = parent != null && parent.made.get(0).by().equals(from) ? parent.made.get(0) : null;
        TypedSpec rows = theirs != null && main.view() == null ? theirs.rows() : main.rows(b, views);
        made.add(new Made(from, rows, theirs != null));
        return rows;
    }

    /** A VIEW's relation pipeline. */
    static Pipeline forView(BodyBuilder b, TypedSpec rows, LiftedViews views, StoreRelation root) {
        return new Pipeline(b, rows, true, views, views.names(root.db()), root, null, null, false);
    }

    /** The table or view a set's rows start from. */
    private record From(String db, String table,
            com.legend.model.DatabaseDefinition.@com.legend.base.Nullable ViewDefinition view) {
    }

    /** The rows as they are now. */
    TypedSpec rows() {
        return expr;
    }

    /** The rows are {@code rows} now, made of these. */
    void rows(TypedSpec rows) {
        expr = rows;
    }

    /**
     * Makes the next rows of these. {@code by} is all that decides them but these, so they are those of the set this
     * one extends while the two sets make the same of the same.
     */
    void make(Object by, java.util.function.Supplier<TypedSpec> rows) {
        int at = made.size();
        Made theirs = like != null && at < like.made.size() && made.get(at - 1).alike()
                && like.made.get(at).by().equals(by) ? like.made.get(at) : null;
        TypedSpec next = theirs != null ? theirs.rows() : rows.get();
        made.add(new Made(by, next, theirs != null));
        expr = next;
    }

    /** Whether the rows are made as those of the set this one extends are, but for the two sets' own filters. */
    boolean madeAlike() {
        return like != null && made.size() == like.made.size() && made.get(made.size() - 1).alike();
    }

    /** An expression over the rows takes {@code chain}, and is translated after this. The chain is not carried for it:
     *  one whose joins no other carries is a gap where the expression reads it. */
    void navigates(ResolvedSet.Chain chain) {
        navigated.merge(written(chain), chain, (one, other) -> one.end() != null ? one : other);
    }

    /** Line {@code pm}'s own part of the pipeline is one lite cannot write. */
    void unwritten(PropertyMapping pm, com.legend.error.UnsupportedMappingException gap) {
        unwritten.putIfAbsent(pm, gap);
    }

    /** What lite could not write of line {@code pm}'s own part of the pipeline; null where it wrote it. */
    @com.legend.base.Nullable com.legend.error.UnsupportedMappingException gapOf(PropertyMapping pm) {
        return unwritten.isEmpty() ? null : unwritten.get(pm);
    }

    /** An expression over the rows takes {@code chain}, whose first hop that has no slot is one lite cannot write. */
    void unreached(ResolvedSet.Chain chain, com.legend.error.UnsupportedMappingException gap) {
        navigates(chain);
        String slot = null;
        for (IndexedJoin join : chain.joins()) {
            Step step = new Step(slot, join);
            slot = slotOfStep.get(step);
            if (slot == null) {
                unreached.putIfAbsent(step, gap);
                return;
            }
        }
    }

    private static Written written(ResolvedSet.Chain chain) {
        return new Written(java.util.Objects.requireNonNull(chain.db(), "a chain over the pipeline's rows"),
                chain.written());
    }

    /** Takes back what was written since the rows were {@code before} and had {@code slots} slots. */
    void withdraw(TypedSpec before, int slots) {
        rows(before);
        for (String slot : List.copyOf(aliasToTargetTable.keySet()).subList(slots, aliasToTargetTable.size())) {
            aliasToTargetTable.remove(slot);
            classSlots.remove(slot);
            joined.remove(slot);
            slotOfStep.values().remove(slot);
        }
    }

    /**
     * The slot of the {@code hops}-th hop of {@code chain}, read back through the joins it takes, so that one chain
     * has one slot however it is spelled (a view leaves its own database out of its expressions, a line names it).
     * A chain that was never carried is loud: read by its name it would bind another chain's slot. One that stops at
     * a hop lite cannot write is refused with that hop's reason.
     */
    String slotAfter(ResolvedSet.Chain chain, int hops) {
        String slot = null;
        for (int at = 0; at < hops; at++) {
            Step step = at < chain.joins().size() ? new Step(slot, chain.joins().get(at)) : null;
            slot = step == null ? null : slotOfStep.get(step);
            if (slot == null) {
                com.legend.error.UnsupportedMappingException gap = step == null ? null : unreached.get(step);
                throw gap != null ? gap : notHoisted(chain.written());
            }
        }
        return java.util.Objects.requireNonNull(slot, "a chain has a hop");
    }

    private static com.legend.error.UnsupportedMappingException notHoisted(List<JoinChainElement> chain) {
        return new com.legend.error.UnsupportedMappingException("join chain " + chain.stream()
                .map(JoinChainElement::joinName).toList()
                + " was never emitted on this pipeline — the expression"
                + " navigates a join that was not hoisted as a slot");
    }


    /**
     * What an expression over one of these rows is written by: it reads the main table from the row, and a table a
     * join carries from the join's slot. As the rows are now: what is joined later is not in its reach.
     */
    java.util.function.Function<TypedSpec, RelOpTranslator> reading() {
        return reading(b);
    }

    private java.util.function.Function<TypedSpec, RelOpTranslator> reading(BodyBuilder b) {
        Map<String, String> slots = slotOfTable();
        return row -> {
            Map<String, TypedSpec> tables = new LinkedHashMap<>();
            tables.put(main.table(), row);
            return new RelOpTranslator(b, tables, slots, null, row, view());
        };
    }

    /** {@link #reading}, of the row {@code row}. */
    RelOpTranslator over(TypedSpec row) {
        return over(b, row);
    }

    /** {@link #over(TypedSpec)}, for the function {@code b} writes: a set's whose rows are these but for its filter. */
    RelOpTranslator over(BodyBuilder b, TypedSpec row) {
        return reading(b).apply(row);
    }

    /** The same of the condition of a filter through joins: {@code found}, the row the last of them found, is
     *  {@code of}'s row, and what the condition calls its target. */
    RelOpTranslator over(TypedSpec row, String of, TypedSpec found) {
        Map<String, TypedSpec> tables = new LinkedHashMap<>();
        tables.put(of, found);
        tables.putIfAbsent(main.table(), row);
        return new RelOpTranslator(b, tables, slotOfTable(), found, row, view());
    }

    /** The slot each joined table is read from by its plain name; one that several joins reach has none, and is
     *  recorded, so a read of it fails and picks no join's row. */
    private Map<String, String> slotOfTable() {
        Map<String, Integer> times = new java.util.HashMap<>();
        aliasToTargetTable.forEach((slot, table) -> {
            if (!classSlots.contains(slot)) {
                times.merge(table, 1, Integer::sum);
            }
        });
        Map<String, String> slots = new LinkedHashMap<>();
        aliasToTargetTable.forEach((slot, table) -> {
            if (classSlots.contains(slot)) {
                return;
            }
            // the main table is the row's, whatever joins reach it again
            if (!table.equals(main.table()) && java.util.Objects.requireNonNull(times.get(table)) > 1) {
                ambiguousTables.add(table);
            } else {
                slots.putIfAbsent(table, slot);
            }
        });
        return slots;
    }

    /** The translator-facing view of this pipeline (seam b). */
    RelOpTranslator.PipelineView view() {
        return new RelOpTranslator.PipelineView() {
            @Override public Set<String> ambiguousTables() {
                return ambiguousTables;
            }
            @Override public boolean hasSlots() {
                return true;
            }
            @Override public RelOpTranslator.Hoisted hoisted(@com.legend.base.Nullable String db,
                    List<JoinChainElement> chain) {
                ResolvedSet.Chain resolved = java.util.Objects.requireNonNull(
                        navigated.get(new Written(db != null ? db : main.db(), chain)),
                        "a chain an expression takes is resolved at load");
                String slot = slotAfter(resolved, chain.size());
                return new RelOpTranslator.Hoisted(slot, java.util.Objects.requireNonNull(
                        aliasToTargetTable.get(slot), "a slot reads a table"), resolved.end());
            }
            @Override public boolean expandsMapping() {
                // a mapping's pipeline carries its ledger; a view's (the lift, E.5) none
                return !ofView;
            }
            @Override public SynthesizedNames.Section names() {
                return names;
            }
        };
    }
}
