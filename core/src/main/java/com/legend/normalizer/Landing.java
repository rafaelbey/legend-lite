// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.ModelBuilder.IndexedJoin;
import com.legend.model.ClassMapping;
import com.legend.model.DatabaseDefinition;
import com.legend.model.RelationalOperation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * One hop of a join chain that meets a view, as the load step found it. {@code start}: the view the hop starts from,
 * null for a table. {@code views}: of each table the join's condition names ({@link IndexedJoin#tables}), the view it
 * is, null for a table. {@code meets}: whether this hop starts from a view or its join reads one. {@code spelled}: the
 * condition, a view's columns as the view declares them. {@code place}: where the hop lands, or why lite lands it
 * nowhere. {@code ofItsClass}: where the last hop of a chain to a class lands instead, where the view it ends on only
 * renames columns of the table the class's rows are read from; null elsewhere.
 */
record Landing(DatabaseDefinition.@Nullable ViewDefinition start, DatabaseDefinition.@Nullable ViewDefinition[] views,
        boolean meets, RelationalOperation spelled, Found<Place> place, @Nullable Found<Place> ofItsClass) {

    /** Where a hop lands: on {@code table}, the view {@code view} where it is one, by the condition {@code on}. */
    record Place(RelationalOperation on, String table, DatabaseDefinition.@Nullable ViewDefinition view) {
    }

    /** The view {@code table} is, one {@code join}, this hop's, names, else the one the hop starts from; null for a
     *  table. */
    DatabaseDefinition.@Nullable ViewDefinition view(IndexedJoin join, String table) {
        int at = join.tables().indexOf(table);
        return at < 0 ? start : views[at];
    }

    /** Where hop {@code at} of {@code chain}, one that meets no view, lands from the table {@code reached}: where its
     *  join says. {@code property}: the property the chain is a line of, for a gap's words. */
    static Place byItsJoin(ResolvedSet.Chain chain, int at, @Nullable String reached, @Nullable String property,
            @Nullable ResolvedMapping md) {
        IndexedJoin join = readable(chain, at);
        return new Place(join.on(), target(join.on(), chain, at, reached, property, md), null);
    }

    /** The join of hop {@code at} of {@code chain}; one that navigates another join is a gap of lite's. */
    private static IndexedJoin readable(ResolvedSet.Chain chain, int at) {
        IndexedJoin join = chain.joins().get(at);
        if (join.navigates()) {
            throw RelOpTranslator.gap("JoinNavigation inside expression");
        }
        return join;
    }

    /** Each hop of {@code chain} from the table {@code from}; null where none meets a view. */
    static @Nullable List<Landing> of(ResolvedSet.Chain chain, String from, @Nullable String property,
            @Nullable ResolvedMapping md, ModelBuilder model, LiftedViews lifted) {
        if (!mayMeetAView(chain, from, model)) {
            return null;
        }
        List<Landing> out = new ArrayList<>(chain.joins().size());
        boolean met = false;
        String reached = from;
        for (int at = 0; at < chain.joins().size(); at++) {
            Landing hop = hop(chain, at, reached, out, property, md, model, lifted);
            out.add(hop);
            met |= hop.meets();
            Place place = hop.place().value();
            reached = place == null ? null : place.table();
        }
        return met ? out : null;
    }

    /** Whether a table {@code chain} names is spelled as some database's view is. */
    private static boolean mayMeetAView(ResolvedSet.Chain chain, String from, ModelBuilder model) {
        if (model.mayNameAView(from)) {
            return true;
        }
        List<IndexedJoin> joins = chain.joins();
        for (int at = 0, n = joins.size(); at < n; at++) {
            if (mayReadAView(joins.get(at), model)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a table {@code join} names is spelled as some database's view is. */
    static boolean mayReadAView(IndexedJoin join, ModelBuilder model) {
        List<String> tables = join.tables();
        for (int i = 0, n = tables.size(); i < n; i++) {
            String table = tables.get(i);
            String canonical = MappingNormalizer.canonicalTable(table);
            if (model.mayNameAView(table) || !canonical.equals(table) && model.mayNameAView(canonical)) {
                return true;
            }
        }
        return false;
    }

    /** Hop {@code at}; {@code before}: those before it. {@code reached}: the table they reach, null where one of
     *  them lands nowhere, and so does this. */
    private static Landing hop(ResolvedSet.Chain chain, int at, @Nullable String reached, List<Landing> before,
            @Nullable String property, @Nullable ResolvedMapping md, ModelBuilder model, LiftedViews lifted) {
        String db = chain.db(at);
        IndexedJoin join = chain.joins().get(at);
        DatabaseDefinition.ViewDefinition start = reached == null ? null
                : model.findView(db, reached).orElseGet(MissProbe::miss);
        boolean meets = start != null;
        DatabaseDefinition.@Nullable ViewDefinition[] views =
                new DatabaseDefinition.ViewDefinition[join.tables().size()];
        for (int i = 0; i < views.length; i++) {
            views[i] = model.findView(db, join.tables().get(i)).orElseGet(MissProbe::miss);
            meets |= views[i] != null;
        }
        RelationalOperation spelled = ViewRelation.declaredSpelling(join.on(), db, model);
        return new Landing(start, views, meets || readsAView(join.on(), db, model), spelled,
                reached == null ? before.get(at - 1).place()
                : Found.of(() -> place(spelled, chain, at, reached, property, md, model, lifted)), null);
    }

    private static Place place(RelationalOperation spelled, ResolvedSet.Chain chain, int at, String reached,
            @Nullable String property, @Nullable ResolvedMapping md, ModelBuilder model, LiftedViews lifted) {
        String only = readable(chain, at).beside(reached);
        if (only != null) {
            // a SOLE other relation that is a view is the join's TARGET: its rows are the view's, never substituted
            Optional<DatabaseDefinition.ViewDefinition> view = model.findView(chain.db(at), only);
            if (view.isPresent()) {
                return new Place(spelled, only, view.get());
            }
        }
        return onItsTables(spelled, chain, at, reached, property, md, model, lifted);
    }

    /** The hop by the condition {@code on}, the views it starts from (plain ones) read as the tables they read. One
     *  it lands on stays as it is named, so the landing is known for a view's here too. */
    private static Place onItsTables(RelationalOperation on, ResolvedSet.Chain chain, int at, String reached,
            @Nullable String property, @Nullable ResolvedMapping md, ModelBuilder model, LiftedViews lifted) {
        String db = chain.db(at);
        RelationalOperation read = MappingNormalizer.resolveViewRefsInJoin(on, db, reached, model, lifted, md, null);
        String table = target(read, chain, at, reached, property, md);
        return new Place(read, table, model.findView(db, table).orElseGet(MissProbe::miss));
    }

    /** The table hop {@code at}, whose condition is read as {@code on}, leads to from {@code reached}: where its join
     *  says, for the condition as the join has it. */
    private static String target(RelationalOperation on, ResolvedSet.Chain chain, int at, @Nullable String reached,
            @Nullable String property, @Nullable ResolvedMapping md) {
        IndexedJoin join = chain.joins().get(at);
        String table = on == join.on() ? join.landsOn(reached) : null;
        return table != null ? table
                : MappingNormalizer.determineTargetTable(on, reached, chain.written().get(at).joinName(),
                        property == null ? "<nested>" : property, at + 1, ViewRelation.owner(md, chain.db(at)));
    }

    /** This hop, the last of {@code chain}, which reaches {@code reached} before it and goes to the class
     *  {@code target}. */
    Landing to(String target, ResolvedSet.Chain chain, String reached, String property, ResolvedMapping md,
            ModelBuilder model) {
        int at = chain.joins().size() - 1;
        Found<Place> landed = Found.of(() -> {
            String only = readable(chain, at).beside(reached);
            if (only == null) {
                return null;
            }
            Optional<DatabaseDefinition.ViewDefinition> view = model.findView(chain.db(at), only);
            RelationalOperation on = view.isPresent()
                    ? onTheClassesTable(spelled, only, view.get(), target, chain.db(at), model, md) : null;
            return on == null ? null : onItsTables(on, chain, at, reached, property, md, model, md.views());
        });
        return landed.value() == null && landed.failure() == null ? this
                : new Landing(start, views, meets, spelled, place, landed);
    }

    /**
     * {@code on}, the columns of the view {@code named} read as the columns of the table the rows of the class
     * {@code target} are read from, where the view only renames them: a navigation to a class reads the class's rows.
     * Null where the hop lands on the view: one that filters, groups, is distinct or navigates a join, one of another
     * table, and a class that is not read from one plain set of a table, its milestoning aside, whose own rules speak
     * the view's row.
     */
    private static @Nullable RelationalOperation onTheClassesTable(RelationalOperation on, String named,
            DatabaseDefinition.ViewDefinition view, String target, String db, ModelBuilder model, ResolvedMapping md) {
        if (view.filter() != null || view.distinct() || GroupBySynthesis.groups(view)) {
            return null;
        }
        for (DatabaseDefinition.ViewDefinition.ViewColumnMapping vc : view.columnMappings()) {
            if (vc.expression().navigatesJoin()) {
                return null;
            }
        }
        String table = md.views().mainTable(view);
        ClassMapping.Relational read = md.readFrom(target);
        if (read == null || !table.equals(java.util.Objects.requireNonNull(md.mainNameOf(read)).table())) {
            return null;
        }
        List<ClassMapping.Relational> sets = md.relationalSets(target);
        if (sets.size() != 1 || !sets.get(0).groupBy().isEmpty() || sets.get(0).distinct()
                || MilestoningFacts.isTemporal(target, model)) {
            return null;
        }
        return MappingNormalizer.resolveViewRefsInJoin(on, db, table, model, md.views(), md, named);
    }

    private static boolean readsAView(RelationalOperation condition, String joinDb, ModelBuilder model) {
        for (RelationalOperation op : condition.descendants()) {
            if (op instanceof RelationalOperation.ColumnRef cr) {
                String db = cr.databaseName() != null && !cr.databaseName().isEmpty() ? cr.databaseName() : joinDb;
                if (isView(db, cr.table(), model) || !db.equals(joinDb) && isView(joinDb, cr.table(), model)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isView(String db, String table, ModelBuilder model) {
        String canonical = MappingNormalizer.canonicalTable(table);
        return model.findView(db, table).isPresent()
                || !canonical.equals(table) && model.findView(db, canonical).isPresent();
    }
}
