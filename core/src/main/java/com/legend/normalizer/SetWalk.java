// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.builtin.Pure;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.DatabaseDefinition;
import com.legend.model.EnumerationMapping;
import com.legend.model.FilterMapping;
import com.legend.model.PoisonKey;
import com.legend.model.PropertyMapping;
import com.legend.model.RelationalOperation;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.normalizer.JoinChainEmission.FromTable;
import com.legend.protocol.TypeExpression;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.legend.normalizer.MappingReferences.*;

/**
 * One relational set, walked once: every name its lines read is resolved, every line decided, and what the model
 * refuses is refused. With a pipeline the set's function is built as the walk goes; with none the walk only decides.
 */
final class SetWalk {
    /** The set as it was resolved: with every line it writes where the walk only decides, with the lines it
     *  reads where it builds ({@link ResolvedSet#read}). */
    private final ResolvedSet tree;
    /** {@link #tree}'s set. */
    private final ClassMapping.Relational rcm;
    private final @com.legend.base.Nullable StoreRelation main;
    private final ResolvedMapping md;
    private final Set<String> mapped;
    /** The set's main relation as the pipeline names it (canonical), and its database. */
    private final @com.legend.base.Nullable String mainTable;
    private final @com.legend.base.Nullable String mainDb;
    /** The sets being spliced, outermost first: none but under an Inline line. */
    private final Set<String> splicing = new LinkedHashSet<>(0);

    /** The pipeline the walk writes the set's function into; none while it only decides. */
    private final @com.legend.base.Nullable Pipeline p;
    /** The set this one extends as it was written, whose parts are this one's where the two make the same of the same;
     *  null where there is none. */
    private final @com.legend.base.Nullable Written parent;

    /**
     * A set as its walk wrote it, for the sets that extend it. {@code tree}: the set as the walk read it; {@code p}:
     * what its rows were made by; {@code unfiltered}: its rows before its own filter; {@code given}: what each line was
     * written as, null of one left out; {@code instances}: what holds that. {@code whole}: whether a set that reads as
     * this one is this one but for its class and its filter ({@link #reads}).
     */
    record Written(ResolvedSet tree, Pipeline p, TypedSpec unfiltered,
            List<BodyBuilder.@com.legend.base.Nullable Field> given, BodyBuilder.Instances instances, boolean whole) {

        /** Whether {@code set}, which extends this one, is this one but for its class and its filter: the load step
         *  held it to no rule but its filter's then ({@link MappingReferences}). */
        boolean reads(ResolvedSet set) {
            return whole && !linesDecideRows(set.set()) && !filteredThroughJoins(set) && set.readsAs(tree);
        }

        /** The function of {@code set}, which {@link #reads} as this one, written with {@code b}. */
        TypedSpec of(ResolvedSet set, BodyBuilder b, ResolvedMapping md, Set<String> mapped) {
            new SetWalk(set, md, mapped).decideFilter();
            ResolvedSet.Condition own = set.condition();
            TypedSpec rows = own == null ? unfiltered
                    : b.filter(unfiltered, "row", row -> p.over(b, row).translate(own.read().found()));
            return b.set(set.set().className(), rows, "row", instances);
        }
    }

    /**
     * The main table of {@code rcm}: the one it writes, whose database and relation the model holds, else the one
     * its lines' columns name (the inference's own refusals: none named by one table's columns, two databases).
     * None to name or infer and no set to extend, where neither upstream finds a table, is legend-pure's and
     * legend-engine's refusal at compile, in legend-pure's words; otherwise null is a gap of lite's inference:
     * nothing is built of the set, and its names are checked still. {@code frame}: the set's, which found what
     * its columns name.
     */
    static @com.legend.base.Nullable StoreRelation mainTableOf(ClassMapping.Relational rcm, SetFrame frame,
            ModelBuilder model) {
        StoreRelation main = frame.mainOrRefusal();
        if (rcm.mainTable() != null) {
            if (main != null && main.missing() != null) {
                MappingReferences.mainTable(main.named(), model);
            }
            return main;
        }
        if (main == null && rcm.extendsSetId() == null && MappingNormalizer.upstreamsFindNoTable(rcm)) {
            throw new ModelException(LegendCompileException.Phase.NORMALIZE, CompileKind.MAIN_TABLE_UNNAMED,
                    List.of(com.legend.protocol.Protocol.splitFqn(rcm.className())[1], "[]"));
        }
        return main;
    }

    /** A walk that only decides. */
    SetWalk(ResolvedSet tree, ResolvedMapping md, Set<String> mapped) {
        this.tree = tree;
        this.rcm = tree.set();
        this.main = tree.main();
        this.md = md;
        this.mapped = mapped;
        this.mainTable = main == null ? null : main.table();
        this.mainDb = main == null ? null : main.db();
        this.p = null;
        this.parent = null;
    }

    /** A walk that decides and builds the set's function as it goes. {@code resolved}: the set as the mapping's
     *  record resolved it, its main table written, and read through its frame where that is a view. */
    SetWalk(BodyBuilder b, ResolvedSet resolved, ResolvedMapping md, Set<String> mapped) {
        this.tree = resolved.read();
        this.rcm = tree.set();
        this.main = java.util.Objects.requireNonNull(tree.main(), "relational set without ~mainTable");
        this.md = md;
        this.mapped = mapped;
        this.mainTable = main.table();
        this.mainDb = main.db();
        Written extended = b.before() instanceof Written of ? of : null;
        // the lines of a grouped or a distinct set decide its rows too: it has only the first of its parent's
        this.parent = extended == null || linesDecideRows(rcm) || linesDecideRows(extended.tree().set()) ? null
                : extended;
        this.p = new Pipeline(b, md.views(), md.names(), main,
                rcm.groupBy().isEmpty() ? null : GroupBySynthesis.groupedKeyColumnNames(rcm, mainTable),
                extended == null ? null : extended.p(), parent != null);
    }

    /** Whether the filter of {@code set} joins its rows to others, or is none the store has. */
    private static boolean filteredThroughJoins(ResolvedSet set) {
        ResolvedSet.Condition condition = set.condition();
        return set.set().filter() != null && (!(set.set().filter() instanceof FilterMapping.Direct) || condition == null
                || !condition.joins().isEmpty());
    }

    private static boolean linesDecideRows(ClassMapping.Relational set) {
        return set.distinct() || !set.groupBy().isEmpty();
    }

    /** {@code chain}, of a set whose main table is {@code main}, each hop held to read the table the chain has reached,
     *  the first the set's ({@link MappingReferences#filterJoinFromItsTable},
     *  {@link MappingReferences#associationChainsFromTheirTables}). */
    static void fromItsTable(ResolvedSet.Chain chain, @com.legend.base.Nullable String property,
            @com.legend.base.Nullable StoreRelation main, ResolvedMapping md, ModelBuilder model) {
        JoinChainEmission.walkChain(null, main == null ? chain : chain.from(main, property, md, model, md.views()),
                property, null, main == null ? null : main.table(), md, FromTable.YES);
    }

    /**
     * The walk, in the order the set's function is written: an (INNER) filter's source, the routes, the lines'
     * own chains, the navigations inside expressions, the filter, the grouping, each line's value. Every step
     * decides first (a name found, a rule held, a refusal raised) and then, with a ledger, writes its part of the
     * pipeline. The set.
     */
    Written run() {
        innerSource();
        return java.util.Objects.requireNonNull(passes(routes()));
    }

    /** The walk where it only decides. */
    void decide() {
        innerSource();
        passes(routes());
    }

    /** The filter's steps alone, deciding: of a set that reads, but for its filter, as a set held to every rule. */
    void decideFilter() {
        innerSource();
        filter();
    }

    private void innerSource() {
        // an (INNER) ~filter's row-exploding source comes first: its chain from the main table, its filter, its main
        // table. The engine swaps the main table for a subselect that joins the filter's chain,
        // applies the condition and projects every base column under its own name: one row a matching child
        if (rcm.filter() instanceof FilterMapping.JoinMediated inner && inner.inner()) {
            ResolvedSet.Chain through = java.util.Objects.requireNonNull(tree.throughFilter());
            JoinChainEmission.walkChain(null, through, null, null, mainTable, md, FromTable.YES);
            filterFound(inner);
            if (main != null && tree.innerMainMissing()) {
                throw refused(innerMainTableNotFound(main.named().table(), main.db(), rcm.className(),
                        md.qualifiedName()));
            }
            if (p != null) {
                // the main relation: a table, or a VIEW's frame (the engine's
                // ViewSelectSQLQuery — the filter chain departs from the view's row)
                p.make(inner, () -> JoinChainEmission.rowsKept(
                        new Pipeline(p.b, p.views, p.names, p.main, null, null, false), inner, through, tree.kept(),
                        md));
            }
        }
    }

    /** The passes after the routes; the set where the walk builds, null where it only decides. */
    private @com.legend.base.Nullable Written passes(ResolvedSet.Routed routes) {
        // pass 1: the lines' own chains. On a ~groupBy set only a value's are joined under the grouping: a class's
        // line navigates the grouped rows, on the group's key columns, and lite writes no other kind
        boolean grouped = !rcm.groupBy().isEmpty();
        List<PropertyMapping> pms = rcm.propertyMappings();
        for (int i = 0; i < pms.size(); i++) {
            structural(pms.get(i), tree.lines().get(i), rcm.className(), tree.declared(), i,
                    grouped && GroupBySynthesis.pmAsRelationalOp(pms.get(i)) == null ? null : p, routes);
        }
        // the lines' own joins: a ~distinct set is distinct by their keys and reads their slots
        Set<String> joinKeys = p == null ? Set.of() : new LinkedHashSet<>(p.joinKeys);
        Set<String> lineSlots = p == null ? Set.of() : new LinkedHashSet<>(p.aliasToTargetTable.keySet());
        // pass 2: the navigations in expressions and terminals, ~groupBy keys, a direct ~filter's condition.
        // A property mapping's are from the table, as legend-pure refuses them otherwise; a ~groupBy key's it
        // compiles (the probe g1, 2026-12-18); a store filter's are not probed, and keep main's answer
        for (ResolvedSet.Chain chain : tree.inLines().carried()) {
            try {
                navigation(chain, FromTable.YES);
            } catch (UnsupportedMappingException gap) {
                if (p == null || rcm.distinct() || grouped) {
                    throw gap;
                }
                p.unreached(chain, gap);
            }
        }
        if (p != null) {
            tree.inLines().apart().forEach(p::navigates);
        }
        for (ResolvedSet.Chain key : tree.inKeys()) {
            navigation(key, FromTable.NO);
        }
        TypedSpec unfiltered = p == null ? null : p.rows();
        filter();
        return grouped(routes, joinKeys, lineSlots, unfiltered);
    }

    /** The ~filter: the navigations inside a direct one's condition, a join-mediated one's chain, then the filter
     *  itself, found and, with a pipeline, applied. */
    private void filter() {
        ResolvedSet.Condition condition = tree.condition();
        if (condition != null) {
            for (ResolvedSet.Chain chain : condition.joins()) {
                navigation(chain, FromTable.NO);
            }
        }
        // pass 3: a join-mediated ~filter's chain. That it starts at the set's table is legend-pure's rule
        // alone (legend-engine compiles the probe j1): an edition's check, filterJoinFromItsTable
        if (rcm.filter() instanceof FilterMapping.JoinMediated jm && !jm.inner()) {
            JoinChainEmission.walkChain(p, java.util.Objects.requireNonNull(tree.throughFilter()), null,
                    null, mainTable, md, FromTable.NO);
        }
        // the ~filter; a direct one's condition is translated with no join target
        ResolvedSet.Direct direct = tree.direct();
        if (rcm.filter() instanceof FilterMapping.Direct d && direct != null) {
            if (condition == null) {
                throw refused(filterNotFound(d.filter().name(), direct.db(), rcm.className(), md.qualifiedName()));
            }
            RelationalOperation read = condition.read().value();
            if (read != null) {
                noTarget(read);
            }
            if (p != null) {
                p.rows(MappingNormalizer.applyDirectFilter(p.rows(), p, condition.read().found()));
            }
        }
        if (rcm.filter() instanceof FilterMapping.JoinMediated jm && !jm.inner()) {
            filterFound(jm);
            if (p != null) {
                ResolvedSet.Chain through = java.util.Objects.requireNonNull(tree.throughFilter());
                p.rows(p.b.filter(p.rows(), "row", row -> JoinChainEmission.filterThroughJoins(p, jm, through,
                        tree.kept(), row)));
            }
        }
    }

    /** The grouping, then each line's value. {@code unfiltered}: the rows before the filter, null where the walk only
     *  decides. */
    private @com.legend.base.Nullable Written grouped(ResolvedSet.Routed routes, Set<String> joinKeys,
            Set<String> lineSlots, @com.legend.base.Nullable TypedSpec unfiltered) {
        boolean grouped = !rcm.groupBy().isEmpty();
        List<PropertyMapping> pms = rcm.propertyMappings();
        if (grouped) {
            // ~groupBy: the keys and the aggregates' selectors are translated with no join target; the
            // properties read the grouped row, an enumeration's through its mapping
            for (RelationalOperation key : rcm.groupBy()) {
                noTarget(key);
            }
            for (int i = 0; i < pms.size(); i++) {
                PropertyMapping pm = pms.get(i);
                if (GroupBySynthesis.isAggregatePm(pm)
                        && GroupBySynthesis.pmAsRelationalOp(pm) instanceof RelationalOperation.FunctionCall fc
                        && fc.args().size() == 1) {
                    noTarget(fc.args().get(0));
                }
                if (enumerated(pm)) {
                    value(pm, tree.lines().get(i), tree.stored(i), rcm.className(), tree.declared(), i,
                            null);
                }
            }
            if (p != null) {
                p.rows(GroupBySynthesis.applyGroupBy(p, rcm, md, this::unwritten));
                // the class's lines that waited navigate the grouped relation: a join's condition reads the set's
                // columns by the names they have there (one that is no group's key is a gap: a grouped set cannot be
                // navigated on what is not a key)
                for (int i = 0; i < pms.size(); i++) {
                    if (!(pms.get(i) instanceof PropertyMapping.Join j)) {
                        continue;
                    }
                    TypedSpec groups = p.rows();
                    int slots = p.aliasToTargetTable.size();
                    try {
                        if (j.joins().size() != 1) {
                            throw new UnsupportedMappingException("multi-hop Join PM '" + j.propertyName()
                                    + "' on a ~groupBy class is not supported yet; mapping=" + md.qualifiedName());
                        }
                        chains(j, tree.lines().get(i), rcm.className(), tree.declared(), i, p, routes);
                    } catch (UnsupportedMappingException gap) {
                        p.withdraw(groups, slots);
                        unwritten(j, gap);
                    }
                }
            }
        }
        if (p == null || unfiltered == null) {
            lines(null, new BodyBuilder.Field[0], grouped);
            return null;
        }
        String table = java.util.Objects.requireNonNull(mainTable);
        // an association's line from this set is its line too, written in the association's mapping
        for (ModelBuilder.IndexedJoin join : tree.associated()) {
            JoinChainEmission.collectColumnsOf(table, join.on(), joinKeys);
        }
        MappingNormalizer.applyDistinct(p, rcm, joinKeys, lineSlots, tree.lines(), md);
        BodyBuilder.@com.legend.base.Nullable Field[] given = new BodyBuilder.Field[pms.size()];
        BodyBuilder.Instances made = p.b.set(rcm.className(), p.rows(), "row",
                row -> lines(new Writing(row, p.over(row), table, p), given, grouped));
        return new Written(tree, p, unfiltered, java.util.Arrays.asList(given), made,
                p.main.view() == null && !linesDecideRows(rcm) && !filteredThroughJoins(tree) && noneMakesAnInstance()
                        && made.asWritten());
    }

    private boolean noneMakesAnInstance() {
        List<PropertyMapping> pms = rcm.propertyMappings();
        for (int i = 0; i < pms.size(); i++) {
            if (makesAnInstance(pms.get(i), tree.lines().get(i))) {
                return false;
            }
        }
        return true;
    }

    /** Each line's value, decided and, with {@code w}, written as the field the instance holds, which {@code given} has
     *  by the line. A dropped route has no
     *  field, and a line lite does not read through its Binding is left out of the instance: a query that reads either
     *  is refused. Either has one where lite cannot write its part of the pipeline: the refusal, with the reason. */
    private BodyBuilder.Lines lines(@com.legend.base.Nullable Writing w,
            BodyBuilder.@com.legend.base.Nullable Field[] given, boolean grouped) {
        List<PropertyMapping> pms = rcm.propertyMappings();
        Map<String, BodyBuilder.Field> fields = new LinkedHashMap<>();
        Map<String, BodyBuilder.Field> again = Map.of();
        Declared declared = tree.declared();
        for (int i = 0; i < pms.size(); i++) {
            PropertyMapping pm = pms.get(i);
            boolean leftOut = w != null && (tree.routes().dropped().containsKey(pm.propertyName())
                    || MappingNormalizer.notReadThroughItsBinding(pm, tree.lines().get(i), rcm.className(),
                            declared, grouped));
            Writing into = w != null && (!leftOut || w.pipeline().gapOf(pm) != null) ? w : null;
            BodyBuilder.Field field = into == null ? null : inherited(pm, i, into.pipeline());
            if (field == null && !(grouped && into == null)) {
                field = bound(pm, tree.lines().get(i), tree.stored(i), rcm.className(), declared, i, into, grouped);
            }
            if (field != null && w != null) {
                given[i] = field;
                again = MappingNormalizer.putField(fields, again, pms, pm, field, declared, i);
            }
        }
        return new BodyBuilder.Lines(fields.values(), again.values());
    }

    /** What the set this one extends gives the property of line {@code at}, {@code pm}: the same line read from rows made
     *  alike, for a property the two classes have in common. Null where it is written here: one that differs, and one
     *  that makes an instance, each set's own. */
    private BodyBuilder.@com.legend.base.Nullable Field inherited(PropertyMapping pm, int at, Pipeline p) {
        Declared declared = tree.declared();
        if (parent == null || !p.madeAlike() || declared == null || p.gapOf(pm) != null
                || makesAnInstance(pm, tree.lines().get(at))) {
            return null;
        }
        // its lines stand in their order, before the set's own
        List<PropertyMapping> lines = parent.tree().set().propertyMappings();
        for (int there = at; there < lines.size(); there++) {
            if (lines.get(there) == pm) {
                BodyBuilder.Field line = parent.given().get(there);
                Declared theirs = parent.tree().declared();
                return line == null || theirs == null || !declared.inherits(at, theirs, there) ? null
                        : parent.instances().held(line);
            }
        }
        return null;
    }

    private static boolean makesAnInstance(PropertyMapping pm, ResolvedSet.Line line) {
        return line.document() != null || switch (pm) {
            case PropertyMapping.Embedded ignored -> true;
            case PropertyMapping.OtherwiseEmbedded ignored -> true;
            case PropertyMapping.InlineEmbedded ignored -> true;
            case PropertyMapping.LocalProperty local -> makesAnInstance(local.body(), line.subs().get(0));
            case PropertyMapping.Column ignored -> false;
            case PropertyMapping.EnumeratedColumn ignored -> false;
            case PropertyMapping.Expression ignored -> false;
            case PropertyMapping.EnumeratedExpression ignored -> false;
            case PropertyMapping.JoinTerminalColumn ignored -> false;
            case PropertyMapping.Join ignored -> false;
        };
    }

    /** The filter a ~filter through joins names is one of its database; one that names no database to look in (the
     *  chain has none and the set no main table) is a gap the pipeline meets first. */
    private void filterFound(FilterMapping.JoinMediated jm) {
        ResolvedSet.Direct found = tree.joined();
        if (found != null && found.filter() == null) {
            throw refused(filterNotFound(jm.filter().name(), found.db(), rcm.className(), md.qualifiedName()));
        }
    }

    /** A join navigation inside an expression, walked from the set's table. */
    private void navigation(ResolvedSet.Chain chain, FromTable held) {
        JoinChainEmission.walkChain(p, chain, null, null, mainTable, md, held);
        if (p != null) {
            p.navigates(chain);
        }
    }

    /**
     * The routed joins ({@code prop[setId]}) of the lines the set writes, as its resolution gathered them: an Inline
     * splice that returns to itself is refused here.
     */
    private ResolvedSet.Routed routes() {
        ResolvedSet.Routed written = tree.routed();
        if (p == null) {
            if (written.refusal() != null) {
                throw refused(written.refusal());
            }
            return written;
        }
        Routes read = tree.routes();
        if (read.refusal() != null) {
            throw refused(read.refusal());
        }
        return written;
    }

    /** Where the chain of {@code line}, a line of {@code property}, which holds {@code held}, goes. */
    private JoinChainEmission.Navigated navigated(String property, ResolvedSet.Line line,
            @com.legend.base.Nullable Held held) {
        String gap = tree.routes().gaps().get(property);
        if (gap != null) {
            throw new UnsupportedMappingException(gap);
        }
        return new JoinChainEmission.Navigated(held == null ? null : held.cls(), line.pin(),
                tree.routes().several().get(property));
    }

    /** A line's part of pass 1 ({@link #chains}). What lite cannot write of it, its property is refused with. */
    private void structural(PropertyMapping pm, ResolvedSet.Line line, String owner,
            @com.legend.base.Nullable Declared declared, int at,
            @com.legend.base.Nullable Pipeline p, ResolvedSet.Routed routes) {
        try {
            chains(pm, line, owner, declared, at, p, routes);
        } catch (UnsupportedMappingException gap) {
            unwritten(pm, gap);
        }
    }

    /** Lite cannot write {@code pm}: its property is refused with {@code gap}, where a query reads it. But the rows of
     *  a {@code ~distinct} set are told apart by what its lines read, and a group's aggregates are of the rows the joins
     *  under the grouping make, whichever line takes them: without such a line, the others' values are not known. */
    private void unwritten(PropertyMapping pm, UnsupportedMappingException gap) {
        if (p == null || rcm.distinct() || !rcm.groupBy().isEmpty() && joinsUnderAGrouping(pm)) {
            throw gap;
        }
        p.unwritten(pm, gap);
    }

    /** Whether {@code pm}, a line of a {@code ~groupBy} set, takes a join under the grouping. A class's line navigates
     *  the grouped rows instead; the lines an Inline takes in are another set's, and are not asked. */
    private static boolean joinsUnderAGrouping(PropertyMapping pm) {
        return switch (pm) {
            case PropertyMapping.JoinTerminalColumn ignored -> true;
            case PropertyMapping.InlineEmbedded ignored -> true;
            case PropertyMapping.Expression line -> line.expression().navigatesJoin();
            case PropertyMapping.EnumeratedExpression line -> line.expression().navigatesJoin();
            case PropertyMapping.LocalProperty local -> joinsUnderAGrouping(local.body());
            case PropertyMapping.Embedded block ->
                    block.propertyMappings().stream().anyMatch(SetWalk::joinsUnderAGrouping);
            case PropertyMapping.OtherwiseEmbedded block ->
                    block.embedded().stream().anyMatch(SetWalk::joinsUnderAGrouping);
            case PropertyMapping.Column ignored -> false;
            case PropertyMapping.EnumeratedColumn ignored -> false;
            case PropertyMapping.Join ignored -> false;
        };
    }

    /**
     * Pass 1: the chains a line carries of itself, descending where an embedded block's lines and a spliced set's
     * do. A chain is held to legend-pure's rule that each hop reads the table the chain has reached, but a routed
     * property's, which lands where its routes say, in the pipeline alone; a line the set does not read routes its
     * property all the same. One the classification dropped writes nothing; that an association's line starts at the
     * set's table is legend-pure's rule alone, an edition's check
     * ({@link MappingReferences#associationChainsFromTheirTables}).
     * {@code pm} is line {@code at} of a run of lines of {@code owner}; {@code declared}: what {@code owner}
     * declares of them, null where the model has no such class.
     */
    private void chains(PropertyMapping pm, ResolvedSet.Line line, String owner,
            @com.legend.base.Nullable Declared declared, int at,
            @com.legend.base.Nullable Pipeline p, ResolvedSet.Routed routes) {
        switch (pm) {
            case PropertyMapping.Join j -> {
                Pipeline into = p != null && tree.routes().dropped().containsKey(j.propertyName()) ? null : p;
                JoinChainEmission.walkChain(into, java.util.Objects.requireNonNull(line.chain()), j.propertyName(),
                        into == null ? null : navigated(j.propertyName(), line, held(declared, at)),
                        mainTable, md, routes.properties().contains(j.propertyName()) ? FromTable.NO
                                : FromTable.BUT_AN_ASSOCIATIONS);
            }
            case PropertyMapping.JoinTerminalColumn jtc -> JoinChainEmission.walkChain(p,
                    java.util.Objects.requireNonNull(line.chain()), null, null, mainTable, md, FromTable.YES);
            case PropertyMapping.LocalProperty lp -> structural(lp.body(), line.subs().get(0), owner,
                    declared == null ? null : declared.block(at), 0, p, routes);
            case PropertyMapping.OtherwiseEmbedded oe -> otherwise(line, oe, owner, declared, at, p, routes);
            case PropertyMapping.Embedded emb -> {
                // the block's lines share the set's row, so their chains are the set's own; they map the
                // embedded class's properties
                if (declared != null && declared.type(at) instanceof TypeExpression.NameRef inner) {
                    Declared block = declared.block(at);
                    for (int i = 0; i < line.subs().size(); i++) {
                        PropertyMapping sub = emb.propertyMappings().get(i);
                        subLine(sub, line.subs().get(i), inner.name(), block, i, "Embedded", "; distinct"
                                + " same-named class-typed joins across embedded levels are a roadmap feature.", p,
                                routes);
                    }
                }
            }
            case PropertyMapping.InlineEmbedded ie -> {
                // the spliced set's lines map its own class's properties (a subclass of the declared one)
                ResolvedSet.Splice spliced = java.util.Objects.requireNonNull(line.splice());
                ClassMapping.Relational referenced = spliced.own();
                if (referenced != null && type(declared, at) instanceof TypeExpression.NameRef
                        && splicing.add(ie.setId())) {
                    Declared splice = spliced.declared();
                    for (int i = 0; i < line.subs().size(); i++) {
                        PropertyMapping sub = referenced.propertyMappings().get(i);
                        subLine(sub, line.subs().get(i), referenced.className(), splice, i, "Inline-embedded", ".",
                                p, routes);
                    }
                    splicing.remove(ie.setId());
                }
            }
            default -> {
                // a column, an enumeration's, an expression: the navigations inside them are pass 2's
            }
        }
    }

    /** What line {@code at}'s property is declared to hold; null where its class declares no property of the
     *  name, or the model has no such class. */
    private static @com.legend.base.Nullable TypeExpression type(@com.legend.base.Nullable Declared declared,
            int at) {
        return declared == null ? null : declared.type(at);
    }

    /** What line {@code at}'s property holds; null where the model has no class of the line's. */
    private static @com.legend.base.Nullable Held held(@com.legend.base.Nullable Declared declared, int at) {
        return declared == null ? null : declared.held(at);
    }

    /** Line {@code at} of an embedded block or of a spliced set, whose lines map {@code inner}. A navigation's slot is
     *  its property's name, so one the pipeline holds already for another class's property is a gap of lite's.
     *  {@code line}: what is resolved of it. */
    private void subLine(PropertyMapping sub, ResolvedSet.Line line, String inner,
            @com.legend.base.Nullable Declared declared, int at, String kind, String rest,
            @com.legend.base.Nullable Pipeline p, ResolvedSet.Routed routes) {
        if (p != null) {
            if (sub instanceof PropertyMapping.Join j && p.aliasToTargetTable.containsKey(j.propertyName())
                    && !line.unbound() && !inner.equals(p.navSlotOwner.get(j.propertyName()))) {
                unwritten(sub, new UnsupportedMappingException(kind + " sub-PM '" + j.propertyName()
                        + "' collides with an existing pipeline slot of the same name" + rest + " Mapping="
                        + md.qualifiedName()));
                return;
            }
            JoinChainEmission.recordNavSlotOwner(p, sub, inner, held(declared, at));
        }
        structural(sub, line, inner, declared, at, p, routes);
    }

    /** An Otherwise-embedded line: its fallback's chain, a navigation the pipeline writes under the property's
     *  name (the terminal reads it beside the partial instance), then the partial's own lines. */
    private void otherwise(ResolvedSet.Line line, PropertyMapping.OtherwiseEmbedded oe, String owner,
            @com.legend.base.Nullable Declared declared, int at,
            @com.legend.base.Nullable Pipeline p, ResolvedSet.Routed routes) {
        if (!(oe.fallback() instanceof PropertyMapping.Join)) {
            if (p != null) {
                throw new UnsupportedMappingException("OtherwiseEmbedded PM '" + oe.propertyName() + "' fallback kind "
                        + oe.fallback().getClass().getSimpleName() + " not supported (Join only). Mapping="
                        + md.qualifiedName());
            }
            return;     // a gap of lite's: nothing is built past it, and this line is decided no further
        }
        if (declared == null) {
            throw refused(otherwiseUnknownOwner(oe.propertyName(), owner, md.qualifiedName()));
        }
        if (!(declared.type(at) instanceof TypeExpression.NameRef nr)) {
            throw refused(otherwiseNonClass(oe.propertyName(), md.qualifiedName()));
        }
        boolean targetMapped = mapped.contains(nr.name());
        if (p != null && !targetMapped) {
            throw new UnsupportedMappingException("OtherwiseEmbedded PM '" + oe.propertyName() + "' target class '"
                    + nr.name() + "' is not mapped; mapping=" + md.qualifiedName());
        }
        // the fallback's set is a pin the navigation carries (a route into that set's function); an unmapped
        // target is a gap met before the chain, whose joins are names still
        JoinChainEmission.walkChain(p, java.util.Objects.requireNonNull(line.chain()), oe.propertyName(),
                p == null ? null : navigated(oe.propertyName(), line, declared.held(at)), mainTable, md,
                routes.properties().contains(oe.propertyName()) || !targetMapped ? FromTable.NO : FromTable.YES);
        Declared block = declared.block(at);
        for (int i = 0; i < line.subs().size(); i++) {
            PropertyMapping sub = oe.embedded().get(i);
            subLine(sub, line.subs().get(i), nr.name(), block, i, "Otherwise-embedded", ".", p, routes);
        }
    }

    /** What a line's value is written with: the row the instance is made from, what an expression over it is written by,
     *  the table a column that names none reads, the pipeline. */
    private record Writing(TypedSpec row, RelOpTranslator over, String defaultTable, Pipeline pipeline) {
    }

    private static boolean enumerated(PropertyMapping pm) {
        return pm instanceof PropertyMapping.EnumeratedColumn || pm instanceof PropertyMapping.EnumeratedExpression
                || pm instanceof PropertyMapping.JoinTerminalColumn jtc && jtc.enumMapped();
    }

    /** A line's field: its value ({@link #value}, or a {@code ~groupBy} set's, {@link #groupedValue}), or its
     *  property's refusal where lite cannot write that. Null where the walk only decides this line. */
    private BodyBuilder.@com.legend.base.Nullable Field bound(PropertyMapping pm, ResolvedSet.Line line,
            DatabaseDefinition.@com.legend.base.Nullable RelationColumn stored, String owner,
            @com.legend.base.Nullable Declared declared, int at, @com.legend.base.Nullable Writing w,
            boolean grouped) {
        if (w == null) {
            value(pm, line, stored, owner, declared, at, null);
            return null;
        }
        return w.pipeline().b.field(pm.propertyName(), pm instanceof PropertyMapping.LocalProperty,
                declared == null ? null : declared.stored(at), () -> java.util.Objects.requireNonNull(
                        grouped ? groupedValue(pm, line, owner, declared, at, w)
                                : value(pm, line, stored, owner, declared, at, w), "a line that is written"));
    }

    /** What lite could not write of {@code pm}'s part of the pipeline, raised where its value is written. */
    private static void requireWritten(PropertyMapping pm, @com.legend.base.Nullable Writing w) {
        UnsupportedMappingException gap = w == null ? null : w.pipeline().gapOf(pm);
        if (gap != null) {
            throw gap;
        }
    }

    /**
     * One line's value: what it reads is decided (no {@code {target}} outside a join, an enumeration's mapping
     * found, an embedded block's class, a spliced set) and, with {@code w}, written, read through its Binding where it
     * has one. Null where the walk only decides this line.
     * {@code pm} is line {@code at} of a run of lines of {@code owner}, {@code line} what is resolved of it and
     * {@code stored} the column it reads; {@code declared}: what {@code owner} declares of the lines, null where
     * the model has no such class.
     */
    private @com.legend.base.Nullable TypedSpec value(PropertyMapping pm, ResolvedSet.Line line,
            DatabaseDefinition.@com.legend.base.Nullable RelationColumn stored, String owner,
            @com.legend.base.Nullable Declared declared, int at,
            @com.legend.base.Nullable Writing w) {
        requireWritten(pm, w);
        TypedSpec read = read(pm, line, stored, owner, declared, at, w);
        return read == null || w == null ? null : throughBinding(read, line, owner, declared, w);
    }

    private static TypedSpec throughBinding(TypedSpec read, ResolvedSet.Line line, String owner,
            @com.legend.base.Nullable Declared declared, Writing w) {
        BoundDocument.Shape document = MappingNormalizer.document(line, owner, declared);
        return document == null ? read : BoundDocument.instance(w.pipeline().b, document, read);
    }

    /** A line of a {@code ~groupBy} set: the grouped row's column of its name (a navigation's slot), which holds
     *  an enumeration's code, decoded here. A line that is neither a key nor an aggregate has no column: it reads
     *  one of its own name, which the typer refuses on it. */
    private TypedSpec groupedValue(PropertyMapping pm, ResolvedSet.Line line, String owner,
            @com.legend.base.Nullable Declared declared, int at, Writing w) {
        requireWritten(pm, w);
        TypedSpec read = w.pipeline().b.read(w.row(),
                w.pipeline().groupedColumns.getOrDefault(pm.propertyName(), pm.propertyName()));
        return throughBinding(!enumerated(pm) ? read : decoded(enumeration(line), pm, owner, read, w), line, owner,
                declared, w);
    }

    /** {@code read}, a store's code, as the enumeration mapping {@code em} of line {@code pm} gives it. */
    private TypedSpec decoded(@com.legend.base.Nullable EnumerationMapping em, PropertyMapping pm, String owner,
            TypedSpec read, Writing w) {
        if (em == null) {
            throw new IllegalStateException("an enum-mapped property '" + pm.propertyName() + "' of a class the model"
                    + " lacks, '" + owner + "'; mapping=" + md.qualifiedName());
        }
        return MappingNormalizer.decode(w.pipeline().b, em, read, null);
    }

    /** The enumeration mapping an enumerated line is read through, as the set's resolution found it: the one of
     *  the id, or for an anonymous reference the one of the property's declared enumeration. An anonymous
     *  reference under an owner the model lacks is no refusal of this rule's: null while the walk only decides,
     *  and a bug where it builds. */
    private @com.legend.base.Nullable EnumerationMapping enumeration(ResolvedSet.Line line) {
        MappingNormalizer.EnumDecode decode = line.decode();
        if (decode == null) {
            return null;
        }
        if (decode.refusal() != null) {
            throw refused(decode.refusal());
        }
        return decode.mapping();
    }

    /** Whether line {@code at}'s property is declared a Boolean. */
    private static boolean truth(@com.legend.base.Nullable Declared declared, int at) {
        ClassDefinition.PropertyDefinition stored = declared == null ? null : declared.stored(at);
        return MappingNormalizer.truth(stored);
    }

    private @com.legend.base.Nullable TypedSpec read(PropertyMapping pm, ResolvedSet.Line line,
            DatabaseDefinition.@com.legend.base.Nullable RelationColumn stored, String owner,
            @com.legend.base.Nullable Declared declared, int at,
            @com.legend.base.Nullable Writing w) {
        return switch (pm) {
            case PropertyMapping.EnumeratedExpression ee -> {
                noTarget(ee.expression());
                EnumerationMapping em = enumeration(line);
                yield w == null ? null : decoded(em, pm, owner, MappingNormalizer.storeValue(pm, w.row(), w.pipeline(),
                        () -> w.over().value(ee.expression())), w);
            }
            case PropertyMapping.Column col -> w == null ? null : DeclaredCoercions.coerceColumnToDeclared(
                    w.pipeline().b, w.over().columnRead(col.table(), col.column(), w.defaultTable()),
                    held(declared, at), stored, md.views());
            case PropertyMapping.EnumeratedColumn ec -> {
                EnumerationMapping em = enumeration(line);
                yield w == null ? null : decoded(em, pm, owner,
                        w.over().columnRead(ec.table(), ec.column(), w.defaultTable()), w);
            }
            case PropertyMapping.Expression e -> {
                noTarget(e.expression());
                yield w == null ? null : DeclaredCoercions.coerceToDeclaredNumeric(w.pipeline().b,
                        MappingNormalizer.storeValue(pm, w.row(), w.pipeline(),
                                () -> w.over().value(e.expression())), held(declared, at));
            }
            case PropertyMapping.Join j -> {
                if (w == null) {
                    yield null;
                }
                // a class's line reads its navigation's slot, any other its last hop's sub-row
                Held held = held(declared, at);
                yield w.pipeline().b.read(w.row(), held != null && held.cls() != null
                        ? JoinChainEmission.navSlotFor(w.pipeline(), j.propertyName())
                        : JoinChainEmission.slotFor(w.pipeline(), java.util.Objects.requireNonNull(line.chain())));
            }
            case PropertyMapping.JoinTerminalColumn jtc -> {
                RelationalOperation terminal = jtc.terminalColumn();
                noTarget(terminal);
                EnumerationMapping em = jtc.enumMapped() ? enumeration(line) : null;
                if (w == null) {
                    yield null;
                }
                BodyBuilder b = w.pipeline().b;
                String alias = JoinChainEmission.slotFor(w.pipeline(), java.util.Objects.requireNonNull(line.chain()));
                TypedSpec read = w.over().with(java.util.Objects.requireNonNull(
                        w.pipeline().aliasToTargetTable.get(alias)), b.read(w.row(), alias))
                        .value(truth(declared, at) ? RelOpTranslator.truths(terminal) : terminal);
                // read as the declared property with no cast (an Integer property over a DOUBLE column gives
                // the engine's rows, the raw doubles); wrapped only where the kinds truly differ
                yield jtc.enumMapped() ? decoded(em, pm, owner, read, w)
                        : terminal instanceof RelationalOperation.ColumnRef
                                ? DeclaredCoercions.declaredAssertion(b, read, held(declared, at), stored) : read;
            }
            case PropertyMapping.LocalProperty lp -> value(lp.body(), line.subs().get(0), line.stored(0), owner,
                    declared == null ? null : declared.block(at), 0, w);
            case PropertyMapping.Embedded emb -> embedded(emb.propertyName(), emb.propertyMappings(), line, owner,
                    declared, at, null, null, w);
            case PropertyMapping.InlineEmbedded ie -> inline(ie, line, owner, declared, at, w);
            case PropertyMapping.OtherwiseEmbedded oe -> {
                // the partial instance beside the fallback's navigation, which pass 1 wrote under the property's
                // name
                TypedSpec partial = embedded(oe.propertyName(), oe.embedded(), line, owner, declared, at,
                        null, null, w);
                yield partial == null || w == null ? null : w.pipeline().b.exact(Pure.Lite.OTHERWISE, partial,
                        w.pipeline().b.read(w.row(), oe.propertyName()));
            }
        };
    }

    /** An embedded block's instance: its lines {@code subs}, resolved as {@code lines}, map the properties of the
     *  class the property holds, or of {@code innerOverride}, the class of a spliced set (a subclass of the
     *  declared one, whose own properties the declared class lacks), which declares of them what {@code spliced}
     *  holds. Its lines' chains are the set's own (pass 1). The property is line {@code at}'s of a run of lines of
     *  {@code owner}, of which {@code owner} declares {@code declared}. */
    private @com.legend.base.Nullable TypedSpec embedded(String property, List<PropertyMapping> subs,
            ResolvedSet.Line holder, String owner, @com.legend.base.Nullable Declared declared, int at,
            @com.legend.base.Nullable String innerOverride, @com.legend.base.Nullable Declared spliced,
            @com.legend.base.Nullable Writing w) {
        if (declared == null) {
            throw refused(embeddedUnknownOwner(property, owner, md.qualifiedName()));
        }
        String inner = innerOverride != null ? innerOverride
                : declared.type(at) instanceof TypeExpression.NameRef nr ? nr.name() : null;
        if (inner == null) {
            throw refused(embeddedNonClass(property, owner, md.qualifiedName()));
        }
        Declared block = innerOverride != null ? spliced : declared.block(at);
        Map<String, BodyBuilder.Field> fields = new LinkedHashMap<>();
        Map<String, BodyBuilder.Field> again = Map.of();
        for (int i = 0; i < subs.size(); i++) {
            PropertyMapping sub = subs.get(i);
            Writing into = w != null && !MappingNormalizer.notReadThroughItsBinding(sub, holder.subs().get(i),
                    inner, block, false) ? w : null;
            // a navigation reads the slot pass 1 wrote; to a class no set maps there is no instance to read
            if (into != null && sub instanceof PropertyMapping.Join j && holder.subs().get(i).unbound()) {
                into.pipeline().unwritten(j, new UnsupportedMappingException("Embedded sub-PM '"
                        + j.propertyName() + "' on '" + property + "' is a class-typed Join to an UNMAPPED target"
                        + " class \u2014 no instance to bind. Mapping=" + md.qualifiedName()));
            }
            BodyBuilder.Field field = bound(sub, holder.subs().get(i), holder.stored(i), inner, block, i, into, false);
            if (field != null) {
                again = MappingNormalizer.putField(fields, again, subs, sub, field, block, i);
            }
        }
        return w == null ? null : w.pipeline().b.instance(inner, fields.values(), again.values());
    }

    /** An Inline splice's instance: the set the line's resolution found, exactly one across the include closure
     *  and of the declared class or a subclass, never splicing itself: an Inline reference is the one way an
     *  embedded block can return to itself, told by set id. */
    private @com.legend.base.Nullable TypedSpec inline(PropertyMapping.InlineEmbedded ie, ResolvedSet.Line line,
            String owner, @com.legend.base.Nullable Declared declared, int at,
            @com.legend.base.Nullable Writing w) {
        ResolvedSet.Splice splice = java.util.Objects.requireNonNull(line.splice());
        if (splice.refusal() != null) {
            throw refused(splice.refusal());
        }
        ClassMapping.Relational referenced = java.util.Objects.requireNonNull(splice.read());
        if (!splicing.add(ie.setId())) {
            throw refused(inlineCycle(ie.setId(), ie.propertyName(), owner, splicing, md.qualifiedName()));
        }
        try {
            return embedded(ie.propertyName(), referenced.propertyMappings(), line, owner, declared, at,
                    referenced.className(), splice.declared(), w);
        } finally {
            splicing.remove(ie.setId());
        }
    }

    /** A relational operation translated with no join target (RelOpTranslator.translate): no {@code {target}}
     *  in it, a join navigation's terminal included. */
    private void noTarget(RelationalOperation op) {
        for (RelationalOperation o : op.descendants()) {
            if (o instanceof RelationalOperation.TargetColumnRef t) {
                throw refused(targetOutsideJoin(t.column()));
            }
        }
    }
}
