// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.ModelBuilder.IndexedJoin;
import com.legend.error.ModelException;
import com.legend.model.ClassMapping;
import com.legend.model.DatabaseDefinition;
import com.legend.model.FilterMapping;
import com.legend.model.FilterPointer;
import com.legend.model.JoinChainElement;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.PropertyMapping;
import com.legend.model.RelationalOperation;
import com.legend.protocol.TypeExpression;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A relational set with the names its lines read resolved: what each name names, found once and kept beside the
 * set's lines. The set's rules are held against it and the set's function is written from it. A name the model
 * lacks is kept as its refusal, raised where the walk of the set reaches it.
 */
final class ResolvedSet implements Resolved {

    /**
     * A join chain as {@code written}, and the join each hop names: {@code joins}, in order, every hop's unless one
     * could not be found. {@code db}: the database the join of a hop that names none is looked for in, null where
     * there is none to look in. {@code refusal} says why the next hop's join is not found (its database lacks it);
     * it is null where every one is, and where the chain has no database to look in (the set has no main table).
     * {@code landings}: where each hop lands, of a chain that meets a view on its way from the set's table; null for
     * one that meets none, whose hops land by their joins alone. {@code end}: what it ends at, where an expression
     * reads another table's column at its end; null otherwise.
     */
    record Chain(@Nullable String db, List<JoinChainElement> written, List<IndexedJoin> joins,
            @Nullable ModelException refusal, @Nullable List<Landing> landings, @Nullable StoreRelation end) {
        /** The database hop {@code at}'s join is found in. */
        String db(int at) {
            String own = written.get(at).databaseName();
            return own != null ? own : java.util.Objects.requireNonNull(db, "a join is found in a database");
        }

        /** The join hop {@code at} names, or the refusal of one that could not be found. */
        IndexedJoin join(int at) {
            if (at < joins.size()) {
                return joins.get(at);
            }
            throw java.util.Objects.requireNonNull(refusal, "a chain with a database to look in");
        }

        /** Where hop {@code at} lands, null where the chain meets no view. */
        @Nullable Landing landing(int at) {
            return landings == null ? null : landings.get(at);
        }

        /** The views its hops land on. */
        List<DatabaseDefinition.ViewDefinition> views() {
            List<DatabaseDefinition.ViewDefinition> views = new ArrayList<>(0);
            for (Landing landing : landings == null ? List.<Landing>of() : landings) {
                Landing.Place place = landing.place().value();
                if (place != null && place.view() != null) {
                    views.add(place.view());
                }
            }
            return views;
        }

        /** This chain from {@code start}: where its hops land, where it meets a view. {@code property}: the one it is a
         *  line of. */
        Chain from(StoreRelation start, @Nullable String property, @Nullable ResolvedMapping md, ModelBuilder model,
                LiftedViews views) {
            List<Landing> found = landings != null ? landings
                    : Landing.of(this, start.table(), property, md, model, views);
            return found == landings ? this : new Chain(db, written, joins, refusal, found, end);
        }

        /** This chain, a line of {@code property} from {@code start}, which goes to the class {@code target}. */
        Chain to(@Nullable String target, StoreRelation start, String property, ResolvedMapping md,
                ModelBuilder model) {
            int last = written.size() - 1;
            if (target == null || landings == null || landings.size() <= last) {
                return this;
            }
            String reached = start.table();
            if (last > 0) {
                Landing.Place before = landings.get(last - 1).place().value();
                if (before == null) {
                    return this;
                }
                reached = before.table();
            }
            Landing own = landings.get(last);
            Landing landed = own.to(target, this, reached, property, md, model);
            if (landed == own) {
                return this;
            }
            List<Landing> all = new ArrayList<>(landings);
            all.set(last, landed);
            return new Chain(db, written, joins, refusal, all, end);
        }

        /** This chain from {@code start}, what it ends at found where {@code read} there reads another table's column;
         *  a set over a view reads its base table's columns as the view's. */
        Chain ending(RelationalOperation read, StoreRelation start, ModelBuilder model) {
            String at = endFrom(start.table());
            if (at == null || start.view() == null && !readsAnother(read, at)) {
                return this;
            }
            String in = java.util.Objects.requireNonNull(db(joins.size() - 1), "a chain whose joins are found");
            return new Chain(db, written, joins, refusal, landings,
                    StoreRelation.of(new LegacyMappingDefinition.TableReference(in, at), model));
        }

        private static boolean readsAnother(RelationalOperation read, String table) {
            if (read instanceof RelationalOperation.ColumnRef cr) {
                return !cr.table().equals(table);
            }
            for (RelationalOperation part : read.children()) {
                if (readsAnother(part, table)) {
                    return true;
                }
            }
            return false;
        }

        /** The table the chain ends at, {@code start} the one it starts from; null where a hop's join is not found or
         *  lite lands one nowhere. */
        @Nullable String endFrom(String start) {
            if (joins.size() < written.size()) {
                return null;
            }
            if (landings != null) {
                Landing.Place last = landings.get(landings.size() - 1).place().value();
                return last == null ? null : last.table();
            }
            String reached = start;
            for (int at = 0; reached != null && at < joins.size(); at++) {
                reached = joins.get(at).landsOn(reached);
            }
            return reached;
        }

        /** Whether this chain and {@code other} reach their last hop by the same joins. */
        boolean meets(Chain other) {
            int last = written.size() - 1;
            if (last != other.written.size() - 1) {
                return false;
            }
            for (int i = 0; i < last; i++) {
                if (i >= joins.size() || i >= other.joins.size() || joins.get(i) != other.joins.get(i)) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * The set a join line names ({@code prop[setId]}). {@code landing}: that set's class, where no set of the
     * property's own class has a table and the set's class is below it: the navigation is of its rows, unless the
     * property has several routes.
     */
    record Pin(String setId, @Nullable String landing) {
    }

    /**
     * What is resolved of one line. {@code chain}: the chain the line itself carries (a join's, a join's terminal
     * column's, an Otherwise block's fallback's). {@code pin}: the set that chain goes to, where the line names one.
     * {@code subs}: the same of the lines under it, one for each it holds: a block's, a spliced set's, a
     * mapping-local property's body. {@code decode}: the enumeration mapping an enumerated line is read through, or
     * why it has none; null for any other line, and for a reference by the property's type under a class the model
     * lacks. {@code splice}: the set an Inline line splices.
     * {@code unread}: a join to a subclass's set, beside a line of its property that goes to the root set of the
     * property's class: no query reads it (R-target, docs/LEG2_STACK_AUDIT_2026_09_14.md). {@code unbound}: a join
     * of a block's to a class that no set maps, nor one of any class below it: there is no instance to bind.
     * {@code stored}: the
     * column each line it holds reads ({@link ResolvedSet#stored}), null where it holds none. {@code document}:
     * what is read of the line through its JSON Binding, null for a line of none.
     */
    record Line(@Nullable Chain chain, @Nullable Pin pin, List<Line> subs,
            MappingNormalizer.@Nullable EnumDecode decode, @Nullable Splice splice, boolean unread, boolean unbound,
            DatabaseDefinition.@Nullable RelationColumn @Nullable [] stored,
            @Nullable Found<BoundDocument.Shape> document) {
        /** A line that carries no chain and holds no line: a column's, an expression's. */
        static final Line PLAIN = new Line(null, null, List.of(), null, null, false, false, null, null);

        Line(@Nullable Chain chain, List<Line> subs, MappingNormalizer.@Nullable EnumDecode decode,
                @Nullable Splice splice) {
            this(chain, null, subs, decode, splice, false, false, null, null);
        }

        /** This line holding {@code read} of the lines it holds, each reading its column of {@code stored}. */
        Line reading(List<Line> read, DatabaseDefinition.@Nullable RelationColumn @Nullable [] stored) {
            return new Line(chain, pin, read, decode, splice, unread, unbound, stored, document);
        }

        /** This line read through its JSON Binding as {@code document}. */
        Line readThrough(Found<BoundDocument.Shape> document) {
            return new Line(chain, pin, subs, decode, splice, unread, unbound, stored, document);
        }

        /** The column line {@code at} of the lines this one holds reads ({@link ResolvedSet#stored}). */
        DatabaseDefinition.@Nullable RelationColumn stored(int at) {
            return stored == null ? null : stored[at];
        }

        /** The column each line this one holds reads: of a line that holds some. */
        DatabaseDefinition.@Nullable RelationColumn[] columns() {
            return java.util.Objects.requireNonNull(stored, "a line that holds lines");
        }
    }

    /**
     * The set an Inline line splices. {@code own}: the first of the mapping's own relational sets of the id, whose
     * lines' chains are written with the line's set's. {@code read}: the one relational set of the id across the
     * mapping and those it includes, whose lines the instance is read through; null where there is none, or
     * several. {@code declared}: what the class of {@code read}, else of {@code own}, declares of its lines; null
     * where there is neither, or the model has no such class. {@code refusal}: why the line is refused: no set of
     * the id, several, or one of a class the property does not hold; a splice that returns to itself is the
     * walk's to refuse.
     */
    record Splice(ClassMapping.@Nullable Relational own, ClassMapping.@Nullable Relational read,
            @Nullable Declared declared, @Nullable String refusal) {
    }

    /**
     * The chains the lines' expressions take, in the order the lines hold them: {@code carried}, those the set's rows
     * carry; {@code apart}, those of an included mapping's set an Inline line splices, for which no join is written.
     */
    record Taken(List<Chain> carried, List<Chain> apart) {
        private static final Taken NONE = new Taken(List.of(), List.of());
    }

    /**
     * What the routed joins ({@code prop[setId]}) of the lines a set writes say of its chains: they are gathered down
     * its blocks and the sets its Inline lines splice from the mapping's own, each line under the class that holds
     * it. {@code properties}: the routed ones; the fallback of an Otherwise block routes its property.
     * {@code twoClasses}: whether one is routed under two classes, a gap of lite's (routes are keyed by property
     * name). {@code refusal}: an Inline splice that returns to itself.
     * {@code top}: the class the set's own lines were gathered under; {@code under}: the classes the lines below
     * them were.
     */
    record Routed(Set<String> properties, boolean twoClasses, @Nullable String refusal, String top,
            Set<String> under) {
        /** Of lines that route nothing. */
        static final Routed NONE = new Routed(Set.of(), false, null, "", Set.of());

        /** Whether the same lines gathered for a set of the class {@code cls} are these: the class a set's own
         *  lines are gathered under is told from the classes below it by name alone, so they are unless one
         *  below has either set's name. */
        boolean of(String cls) {
            return !twoClasses && refusal == null && !under.contains(top) && !under.contains(cls);
        }
    }

    /** A direct {@code ~filter}: the database it is looked up in, and the filter, null where the database lacks
     *  it. */
    record Direct(String db, DatabaseDefinition.@Nullable FilterDefinition filter) {
    }

    /** A {@code ~filter}'s condition as its rows are read ({@link MappingNormalizer#directCondition}, a direct one's;
     *  {@link #kept}, one's through joins), and the joins it takes. {@code read} has no value where the condition
     *  cannot be read, and where the set has no main table: a direct one's joins are then those of the condition as
     *  it is written. */
    record Condition(Found<RelationalOperation> read, List<Chain> joins) {
    }

    private final ClassMapping.Relational set;
    private final @Nullable StoreRelation main;
    private final List<Line> lines;
    private final @Nullable Declared declared;
    private final Taken inLines;
    private final List<Chain> inKeys;
    private final @Nullable Direct direct;
    private final @Nullable Condition condition;
    private final @Nullable Chain throughFilter;
    private final @Nullable Direct joined;
    private final @Nullable Condition kept;
    private final boolean innerMainMissing;
    private final Routed routed;
    private final Routes routes;
    private final boolean anyUnread;
    private final @Nullable ModelException lacks;
    private final DatabaseDefinition.@Nullable RelationColumn[] stored;
    private final List<IndexedJoin> associated;

    private ResolvedSet(ClassMapping.Relational set, @Nullable StoreRelation main, List<Line> lines,
            @Nullable Declared declared, Taken inLines, List<Chain> inKeys, @Nullable Direct direct,
            @Nullable Condition condition, @Nullable Chain throughFilter, @Nullable Direct joined,
            @Nullable Condition kept, boolean innerMainMissing, Routed routed, Routes routes,
            boolean anyUnread, @Nullable ModelException lacks,
            DatabaseDefinition.@Nullable RelationColumn[] stored,
            List<IndexedJoin> associated) {
        this.set = set;
        this.main = main;
        this.lines = lines;
        this.declared = declared;
        this.inLines = inLines;
        this.inKeys = inKeys;
        this.direct = direct;
        this.condition = condition;
        this.throughFilter = throughFilter;
        this.joined = joined;
        this.kept = kept;
        this.innerMainMissing = innerMainMissing;
        this.routed = routed;
        this.routes = routes;
        this.anyUnread = anyUnread;
        this.lacks = lacks;
        this.stored = stored;
        this.associated = associated;
    }

    ClassMapping.Relational set() {
        return set;
    }

    /** The first column the set reads that its store lacks, or operation of its that breaks legend-engine's rules
     *  of an array operation, as its refusal: its lines' in order, a block's in their place, then its grouping
     *  keys', then its primary key's. A spliced set's columns are that set's. Null where there is none. */
    @Nullable ModelException lacks() {
        return lacks;
    }

    /** The column line {@code at} of the set reads, as the set's resolution found it: a column line's, in a view
     *  of its table's name, else in the table; a join's terminal column's, where it is one column of a table.
     *  Null for any other line, and for a column the store lacks. */
    DatabaseDefinition.@Nullable RelationColumn stored(int at) {
        return stored[at];
    }

    /** Of a {@code ~distinct} set, the join each association's line from it starts with: the set is distinct by the
     *  columns they start from, as by its own lines'. */
    List<IndexedJoin> associated() {
        return associated;
    }

    /** The set's main table: the one it writes, else the one its lines' columns name, else null. */
    @Nullable StoreRelation main() {
        return main;
    }

    /** The view the set's main table is, whose frame the set is read through; null where it is a table. */
    DatabaseDefinition.@Nullable ViewDefinition view() {
        return main == null ? null : main.view();
    }

    /** What is resolved of the set's lines, one for each of {@link #set}'s, in order. */
    List<Line> lines() {
        return lines;
    }

    /** What the set's class declares of each of {@link #set}'s lines; null where the model has no such class. */
    @Nullable Declared declared() {
        return declared;
    }

    /**
     * Whether this set reads, but for its filter, as {@code parent}, the set it extends: the two hold the same
     * lines, resolved alike, over one table and under one grouping, and their classes declare the lines'
     * properties alike. A rule of the walk reads nothing else of a set, so one held of {@code parent} holds of
     * this set.
     */
    boolean readsAs(ResolvedSet parent) {
        return lines == parent.lines && inLines == parent.inLines
                && StoreRelation.alike(main, parent.main)
                && set.groupBy().equals(parent.set.groupBy())
                && declared != null && parent.declared != null && declared.alike(parent.declared);
    }

    /** The join navigations inside the lines' expressions. */
    Taken inLines() {
        return inLines;
    }

    /** The join navigations inside the {@code ~groupBy} keys. */
    List<Chain> inKeys() {
        return inKeys;
    }

    /** The set's direct {@code ~filter}; null where it has none, or no database to look in. */
    @Nullable Direct direct() {
        return direct;
    }

    /** The direct filter's condition, null where there is no such filter. */
    @Nullable Condition condition() {
        return condition;
    }

    /** The chain of a {@code ~filter} through joins. */
    @Nullable Chain throughFilter() {
        return throughFilter;
    }

    /** The filter a {@code ~filter} through joins names; null where the set has none, or it names no database to
     *  look in (the chain has none and the set no main table). */
    @Nullable Direct joined() {
        return joined;
    }

    /** The condition of a filter through joins, each column on the table it is of; null where there is no such
     *  filter, or lite lands its joins nowhere. */
    @Nullable Condition kept() {
        return kept;
    }

    /** Whether the set's filter is an {@code (INNER)} one and its main table is no table and no view of its
     *  database. */
    boolean innerMainMissing() {
        return innerMainMissing;
    }

    /** The routed joins of every line the set writes: a line it does not read still routes its property. */
    Routed routed() {
        return routed;
    }

    /** Where the routed properties go, of the lines the set reads. */
    Routes routes() {
        return routes;
    }

    /** This set over {@code same}: the same lines, the set as another step holds it (its main table written). */
    ResolvedSet over(ClassMapping.Relational same) {
        if (same == set) {
            return this;
        }
        if (same.propertyMappings() != set.propertyMappings()) {
            throw new IllegalStateException("set '" + ResolvedMapping.idOf(same) + "' of " + same.className()
                    + " is not the set that was resolved");
        }
        return new ResolvedSet(same, main, lines, declared, inLines, inKeys, direct, condition, throughFilter, joined,
                kept, innerMainMissing, routed, routes, anyUnread, lacks, stored, associated);
    }

    /**
     * This set, whose main table is {@code frame}'s view, read through that frame: its columns' and its expressions'
     * lines, its grouping's and its primary key's operations name the view's declared columns. No join changes, so
     * what was found of each line holds, but the column a column's line reads. A join departs from the view by name,
     * its condition translated against the frame's row.
     */
    ResolvedSet through(ViewRelation.Frame frame) {
        Framed read = through(set.propertyMappings(), lines, stored, frame);
        ClassMapping.Relational over = new ClassMapping.Relational(set.className(), set.setId(), set.extendsSetId(),
                set.root(), set.mainTable(), set.filter(), set.distinct(), frame.read(set.groupBy()),
                frame.read(set.primaryKey()), read.pms(), set.propertyTargetSets(), set.aggregation());
        return new ResolvedSet(over, main, read.lines(), declared, inLines, inKeys, direct, condition, throughFilter,
                joined, kept, innerMainMissing, routed, routes, anyUnread, lacks, read.stored(), associated);
    }

    /** The lines of a block read through a view's frame: what is resolved of each, and the column each reads. */
    private record Framed(List<PropertyMapping> pms, List<Line> lines,
            DatabaseDefinition.@Nullable RelationColumn[] stored) {
    }

    private static Framed through(List<PropertyMapping> pms, List<Line> lines,
            DatabaseDefinition.@Nullable RelationColumn[] stored, ViewRelation.Frame frame) {
        List<PropertyMapping> out = new ArrayList<>(pms.size());
        List<Line> read = new ArrayList<>(pms.size());
        DatabaseDefinition.@Nullable RelationColumn[] columns = stored.clone();
        for (int i = 0; i < pms.size(); i++) {
            PropertyMapping pm = pms.get(i);
            Line line = lines.get(i);
            switch (pm) {
                case PropertyMapping.Column col -> {
                    var carried = frame.carrying(col.table(), col.column());
                    if (carried != null) {
                        columns[i] = carried;
                        pm = new PropertyMapping.Column(col.propertyName(), col.database(),
                                frame.spelled(col.table()), carried.name(), col.binding());
                    }
                }
                case PropertyMapping.EnumeratedColumn col -> {
                    var carried = frame.carrying(col.table(), col.column());
                    if (carried != null) {
                        columns[i] = carried;
                        pm = new PropertyMapping.EnumeratedColumn(col.propertyName(), col.enumMappingId(),
                                col.database(), frame.spelled(col.table()), carried.name());
                    }
                }
                case PropertyMapping.Expression ex -> pm = new PropertyMapping.Expression(ex.propertyName(),
                        frame.read(ex.expression()), ex.binding());
                case PropertyMapping.LocalProperty lp -> {
                    Framed body = through(List.of(lp.body()), line.subs(), line.columns(), frame);
                    pm = new PropertyMapping.LocalProperty(lp.propertyName(), lp.type(), lp.multiplicity(),
                            body.pms().get(0));
                    line = line.reading(body.lines(), body.stored());
                }
                case PropertyMapping.Embedded em -> {
                    Framed block = through(em.propertyMappings(), line.subs(), line.columns(), frame);
                    pm = new PropertyMapping.Embedded(em.propertyName(), block.pms(), frame.read(em.primaryKey()));
                    line = line.reading(block.lines(), block.stored());
                }
                default -> { }
            }
            out.add(pm);
            read.add(line);
        }
        return new Framed(out, read, columns);
    }

    /** This set reading the lines it reads and no other: itself where it reads each line it writes. Every stage
     *  of the set's synthesis sees what is left and nothing else. */
    ResolvedSet read() {
        Read read = anyUnread ? read(set.propertyMappings(), lines, declared, stored) : null;
        if (read == null) {
            return this;
        }
        ClassMapping.Relational reads = new ClassMapping.Relational(set.className(), set.setId(),
                set.extendsSetId(), set.root(), set.mainTable(), set.filter(), set.distinct(), set.groupBy(),
                set.primaryKey(), read.pms(), set.propertyTargetSets(), set.aggregation());
        return new ResolvedSet(reads, main, read.lines(), read.declared(), inLines, inKeys, direct, condition,
                throughFilter, joined, kept, innerMainMissing, routed, routes, false, lacks,
                java.util.Objects.requireNonNull(read.stored()), associated);
    }

    /** The lines of a block that are read: what is resolved of each, what their class declares of them, and the
     *  column each reads. */
    private record Read(List<PropertyMapping> pms, List<Line> lines, @Nullable Declared declared,
            DatabaseDefinition.@Nullable RelationColumn @Nullable [] stored) {
    }

    /** One block's lines, the set's own or an embedded property's: null where each is read, else the ones that
     *  are. {@code lines}: what is resolved of each; {@code declared}: what their class declares of them;
     *  {@code stored}: the column each reads. */
    private static @Nullable Read read(List<PropertyMapping> pms, List<Line> lines, @Nullable Declared declared,
            DatabaseDefinition.@Nullable RelationColumn @Nullable [] stored) {
        List<PropertyMapping> out = new ArrayList<>(pms.size());
        List<Line> read = new ArrayList<>(pms.size());
        List<@Nullable Declared> blocks = new ArrayList<>(pms.size());
        int[] kept = new int[pms.size()];
        boolean all = true;
        for (int i = 0; i < pms.size(); i++) {
            PropertyMapping pm = pms.get(i);
            Line line = lines.get(i);
            if (line.unread()) {
                all = false;
                continue;
            }
            Declared block = declared == null ? null : declared.block(i);
            if (block != null
                    && (pm instanceof PropertyMapping.Embedded || pm instanceof PropertyMapping.OtherwiseEmbedded)) {
                List<PropertyMapping> inside = pm instanceof PropertyMapping.Embedded e ? e.propertyMappings()
                        : ((PropertyMapping.OtherwiseEmbedded) pm).embedded();
                Read inner = read(inside, line.subs(), block, line.stored());
                if (inner != null) {
                    all = false;
                    pm = switch (pm) {
                        case PropertyMapping.Embedded e -> new PropertyMapping.Embedded(e.propertyName(), inner.pms(),
                                e.primaryKey());
                        case PropertyMapping.OtherwiseEmbedded oe -> new PropertyMapping.OtherwiseEmbedded(
                                oe.propertyName(), inner.pms(), oe.fallbackSetId(), oe.fallback());
                        default -> throw new IllegalStateException("a line that is no block holds lines: " + pm);
                    };
                    line = line.reading(inner.lines(), inner.stored());
                    block = inner.declared();
                }
            }
            kept[out.size()] = i;
            out.add(pm);
            read.add(line);
            blocks.add(block);
        }
        if (all) {
            return null;
        }
        DatabaseDefinition.@Nullable RelationColumn @Nullable [] columns = stored == null ? null
                : new DatabaseDefinition.RelationColumn[out.size()];
        for (int i = 0; stored != null && columns != null && i < columns.length; i++) {
            columns[i] = stored[kept[i]];
        }
        return new Read(out, read, declared == null ? null
                : declared.select(java.util.Arrays.copyOf(kept, out.size()), out, blocks), columns);
    }

    /** {@code set} of {@code md} resolved, its main table {@code main}. {@code parent}: the set it extends, as it
     *  was resolved, where that is known: a set that writes no line of its own holds its parent's lines, and where
     *  it looks in its parent's database and its class declares their properties as its parent's does, they
     *  resolve as its parent's did, their columns found as its parent's were. {@code through}: the chain of the
     *  filter it reads through joins, as its frame found it ({@link SetFrame#throughFilter}). {@code mapped}: the classes
     *  the mapping and those it includes map. */
    static ResolvedSet of(ClassMapping.Relational set, @Nullable StoreRelation main,
            @Nullable Chain through, ResolvedMapping md, ModelBuilder model, Set<String> mapped,
            @Nullable ResolvedSet parent) {
        Resolver resolver = new Resolver(main, md, model, mapped);
        Declared own = md.declared(set, model);
        if (parent != null && sameLines(set.propertyMappings(), parent.set.propertyMappings())
                && StoreRelation.alike(main, parent.main)
                && (own == null ? parent.declared == null : parent.declared != null && own.alike(parent.declared))
                && parent.routed.of(set.className()) && parent.lacks == null) {
            return resolver.resolve(set, parent.lines, own, parent.inLines, parent.routed, parent.routes,
                    parent.anyUnread, null, parent.stored, through);
        }
        List<Chain> inLines = new ArrayList<>(0);
        Gathered read = new Gathered(md.qualifiedName());
        DatabaseDefinition.@Nullable RelationColumn[] stored =
                new DatabaseDefinition.RelationColumn[set.propertyMappings().size()];
        List<Line> lines = resolver.lines(set.propertyMappings(), read,
                new In(own, set.className(), false, false, inLines, stored));
        Gathered written = read.apart;
        return resolver.resolve(set, lines, own, inLines.isEmpty() && resolver.apart.isEmpty() ? Taken.NONE
                        : new Taken(inLines, resolver.apart),
                (written == null ? read : written).routed(set.className()), read.routes(md, model),
                written != null, read.missing, stored, through);
    }

    /** Whether {@code lines} are {@code others}, line for line the same objects. */
    static boolean sameLines(List<PropertyMapping> lines, List<PropertyMapping> others) {
        if (lines.size() != others.size()) {
            return false;
        }
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i) != others.get(i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * One chain of {@code md}, resolved: each hop's join in the hop's database (its own, else the chain's, else that
     * of {@code from}). {@code property}: the property the chain is a line of, for the refusal's words. {@code from}:
     * what the chain starts from, null where that is not known here ({@link Chain#from}).
     */
    static Chain chain(List<JoinChainElement> hops, @Nullable String chainDb, @Nullable String property,
            @Nullable StoreRelation from, @Nullable ResolvedMapping md, ModelBuilder model, LiftedViews views) {
        String db = chainDb != null ? chainDb : from == null ? null : from.db();
        IndexedJoin[] joins = new IndexedJoin[hops.size()];
        int found = 0;
        ModelException refusal = null;
        while (found < joins.length) {
            JoinChainElement hop = hops.get(found);
            String in = hop.databaseName() != null ? hop.databaseName() : db;
            if (in == null) {
                break;      // a gap the pipeline meets first
            }
            IndexedJoin join = model.indexedJoin(in, hop.joinName());
            if (join == null) {
                // the view lift's chain (no mapping) names its store: the view's record refuses a join the view
                // itself navigates, so what is refused here is one inside a database filter's condition
                refusal = MappingReferences.refused("Join '" + hop.joinName() + "' not found in db '" + in + "'; PM='"
                        + property + "', " + ViewRelation.owner(md, in));
                break;
            }
            joins[found++] = join;
        }
        Chain chain = new Chain(db, hops, found < joins.length ? java.util.Arrays.asList(joins).subList(0, found)
                : found == 1 ? List.of(joins[0]) : List.of(joins), refusal, null, null);
        return from == null ? chain : chain.from(from, property, md, model, views);
    }

    /** The chain {@code nav}, a navigation in an expression over the rows of {@code from}, takes, and what it ends at
     *  where the expression reads another table's column there. */
    static Chain chain(RelationalOperation.JoinNavigation nav, @Nullable String property, @Nullable StoreRelation from,
            @Nullable ResolvedMapping md, ModelBuilder model, LiftedViews views) {
        Chain chain = chain(nav.chain(), nav.databaseName(), property, from, md, model, views);
        return from == null || nav.terminal() == null ? chain : chain.ending(nav.terminal(), from, model);
    }

    /** The chains {@code op}, an expression over the rows of {@code from}, takes, in order, put in {@code into}:
     *  {@code property} is the one a refusal of theirs names, if any. */
    static void navigations(RelationalOperation op, @Nullable String property, @Nullable StoreRelation from,
            @Nullable ResolvedMapping md, ModelBuilder model, LiftedViews views, List<Chain> into) {
        JoinChainEmission.eachNavigation(op, nav -> into.add(chain(nav, property, from, md, model, views)));
    }

    /** The condition of {@code filter}, of the database {@code db}, over the rows the chain {@code through} finds from
     *  {@code main}, each column on the table it is of; null where lite lands the chain nowhere. {@code set}: the
     *  mapping whose class the filter is of, null where it is a view's. */
    static @Nullable Condition kept(DatabaseDefinition.FilterDefinition filter, String db, Chain through,
            StoreRelation main, @Nullable ResolvedMapping set, ModelBuilder model, LiftedViews views) {
        String end = through.endFrom(main.table());
        if (end == null) {
            return null;
        }
        Found<RelationalOperation> read = Found.of(() -> ViewRelation.onItsTables(
                JoinChainEmission.nullSafe(filter.condition(), db, model), end, main.db(), main.table(), set, model));
        List<Chain> joins = new ArrayList<>(0);
        if (read.value() != null) {
            navigations(read.value(), null, main, set, model, views, joins);
        }
        return new Condition(read, joins);
    }

    /**
     * The routed joins of one set's lines as its lines are resolved, gathered line by line, a block's and a
     * spliced set's lines in their place, and nothing more once they are refused. A line no query reads
     * routes its property in the set as written alone: from the first such line the set as written is gathered
     * apart.
     */
    private static final class Gathered {
        private final String mapping;
        /** A routed property's lines, in order: one is an immutable list, several a list that grows. */
        private final Map<String, List<Routes.Way>> byProperty = new java.util.LinkedHashMap<>();
        /** The class a routed property is routed under: one for each, the first. */
        private final Map<String, String> owners = new java.util.HashMap<>();
        /** The class a routed property holds, where the model has it. */
        private final Map<String, String> targets = new java.util.HashMap<>();
        private final List<Unnamed> unnamed = new ArrayList<>();
        private final Set<String> under = new HashSet<>();
        /** The properties routed under two classes, each with the refusal of what reads it. */
        private final Map<String, String> twoClasses = new java.util.HashMap<>(0);
        private @Nullable String refusal;
        /** The routes of every line the set writes, where a line of its is not read. */
        private @Nullable Gathered apart;
        /** The first column a line reads that its store lacks, or rule of an array operation a line breaks. */
        private @Nullable ModelException missing;

        Gathered(String mapping) {
            this.mapping = mapping;
        }

        /** A line no query reads is met: what is gathered from here is gathered of the set as written too. */
        void unread() {
            if (apart == null) {
                Gathered copy = new Gathered(mapping);
                byProperty.forEach((property, lines) -> copy.byProperty.put(property,
                        lines.size() == 1 ? lines : new ArrayList<>(lines)));
                copy.owners.putAll(owners);
                copy.targets.putAll(targets);
                copy.unnamed.addAll(unnamed);
                copy.under.addAll(under);
                copy.twoClasses.putAll(twoClasses);
                copy.refusal = refusal;
                apart = copy;
            }
        }

        /** A routed line of the class {@code owner}, of a property that holds {@code target}. */
        void routed(String property, Routes.Way line, String owner, @Nullable String target, boolean read) {
            if (apart != null) {
                apart.routed(property, line, owner, target, true);
            }
            if (!read || refusal != null) {
                return;
            }
            byProperty.merge(property, List.of(line), (lines, one) -> {
                List<Routes.Way> all = lines.size() == 1 ? new ArrayList<>(lines) : lines;
                all.addAll(one);
                return all;
            });
            String prior = owners.putIfAbsent(property, owner);
            if (prior == null) {
                if (target != null) {
                    targets.put(property, target);
                }
            } else if (!prior.equals(owner)) {
                twoClasses.putIfAbsent(property,
                        UnionSynthesis.routedUnderTwoOwners(property, prior, owner, mapping));
            }
        }

        void unnamed(Unnamed line) {
            if (apart != null) {
                apart.unnamed(line);
            }
            if (refusal == null) {
                unnamed.add(line);
            }
        }

        /** {@code cls}, a class lines below the set's own are gathered under. */
        String under(String cls) {
            if (apart != null) {
                apart.under(cls);
            }
            under.add(cls);
            return cls;
        }

        /** An Inline splice returns to itself. */
        void refuse(String cycle) {
            if (apart != null) {
                apart.refuse(cycle);
            }
            if (refusal == null) {
                refusal = cycle;
            }
        }

        /** What was gathered, of a set of the class {@code top}. */
        Routed routed(String top) {
            // what is kept lives as long as the model: the properties alone, and nothing where there is none
            return byProperty.isEmpty() && refusal == null ? Routed.NONE
                    : new Routed(new HashSet<>(byProperty.keySet()), !twoClasses.isEmpty(), refusal, top,
                            under.isEmpty() ? Set.of() : under);
        }

        /** Where the gathered lines go: a line that names no set beside the lines of its property that name one,
         *  under the class it is routed under. */
        Routes routes(ResolvedMapping md, ModelBuilder model) {
            if (refusal != null) {
                return new Routes(Map.of(), Map.of(), Map.of(), refusal);
            }
            if (byProperty.isEmpty()) {
                return Routes.NONE;
            }
            Map<String, List<Chain>> without = new java.util.HashMap<>();
            for (Unnamed line : unnamed) {
                if (line.owner().equals(owners.get(line.property()))) {
                    without.computeIfAbsent(line.property(), k -> new ArrayList<>(1)).add(line.chain());
                }
            }
            return Routes.of(byProperty, without, targets, twoClasses, md, model);
        }

        /** A line of {@code property}, of the class {@code owner}, that names no set. */
        record Unnamed(String property, Chain chain, String owner) {
        }
    }

    /**
     * The block whose lines are in hand: the set's own, an embedded block's, a spliced set's. {@code declared}:
     * what their class declares of them, null where the model has no such class. {@code owner}: the class they
     * are routed under; null where their routes are not gathered: under a block of no class the model has, in a
     * set an included mapping holds. {@code spliced}: whether they are a spliced set's, each of them read;
     * {@code inside}: whether they are an embedded block's.
     * {@code inLines}: where the navigations inside them are kept. {@code main}: the set's main table as a column
     * of it is found, null where it has none. {@code stored}: where the column each of them reads is kept, by the
     * line's place.
     */
    private record In(@Nullable Declared declared, @Nullable String owner, boolean spliced, boolean inside,
            List<Chain> inLines, DatabaseDefinition.@Nullable RelationColumn[] stored) {
        /** The lines a line of this block holds, routed under {@code owner}, their columns kept in {@code stored}. */
        In holding(@Nullable Declared block, @Nullable String owner, boolean inside,
                DatabaseDefinition.@Nullable RelationColumn[] stored) {
            return new In(block, owner, spliced, inside, inLines, stored);
        }
    }

    /** The resolution of one set. */
    private static final class Resolver {
        /** The set's main table, null where it has none; its database. */
        private final @Nullable StoreRelation main;
        private final @Nullable String mainDb;
        private final ResolvedMapping md;
        private final ModelBuilder model;
        /** The classes the mapping and those it includes map. */
        private final Set<String> mapped;
        /** The sets being spliced, outermost first: none but under an Inline line. */
        private final Set<String> splicing = new java.util.LinkedHashSet<>(0);
        /** The chains the expressions of an included mapping's spliced set take ({@link Taken#apart}). */
        private final List<Chain> apart = new ArrayList<>(0);

        Resolver(@Nullable StoreRelation main, ResolvedMapping md, ModelBuilder model, Set<String> mapped) {
            this.main = main;
            this.mainDb = main == null ? null : main.db();
            this.md = md;
            this.model = model;
            this.mapped = mapped;
        }

        ResolvedSet resolve(ClassMapping.Relational set, List<Line> lines, @Nullable Declared declared,
                Taken inLines, Routed routed, Routes routes, boolean anyUnread,
                @Nullable ModelException missing, DatabaseDefinition.@Nullable RelationColumn[] stored,
                @Nullable Chain through) {
            List<Chain> inKeys = set.groupBy().isEmpty() ? List.of() : new ArrayList<>();
            for (RelationalOperation key : set.groupBy()) {
                navigations(key, inKeys);
            }
            ModelException columns = missing;
            for (int i = 0; columns == null && i < set.groupBy().size(); i++) {
                columns = lacks(set.groupBy().get(i), mainDb);
            }
            for (int i = 0; columns == null && i < set.primaryKey().size(); i++) {
                columns = lacks(set.primaryKey().get(i), mainDb);
            }
            Direct direct = null;
            Condition condition = null;
            Chain throughFilter = null;
            Direct joined = null;
            Condition kept = null;
            boolean innerMainMissing = false;
            if (set.filter() instanceof FilterMapping.Direct d) {
                String db = switch (d.filter()) {
                    case FilterPointer.Cross c -> c.db();
                    case FilterPointer.Local l -> mainDb;
                };
                if (db != null) {
                    Optional<DatabaseDefinition.FilterDefinition> filter = model.findFilter(db, d.filter().name());
                    direct = new Direct(db, filter.isPresent() ? filter.get() : null);
                    if (filter.isPresent()) {
                        condition = condition(filter.get(), db);
                    }
                }
            } else if (set.filter() instanceof FilterMapping.JoinMediated jm) {
                throughFilter = java.util.Objects.requireNonNull(through, "the chain its frame found");
                String db = switch (jm.filter()) {
                    case FilterPointer.Cross c -> c.db();
                    case FilterPointer.Local l -> jm.sourceDb();
                };
                if (db != null) {
                    Optional<DatabaseDefinition.FilterDefinition> filter = model.findFilter(db, jm.filter().name());
                    joined = new Direct(db, filter.isPresent() ? filter.get() : null);
                    kept = filter.isEmpty() || main == null ? null
                            : ResolvedSet.kept(filter.get(), db, throughFilter, main, md, model, md.views());
                }
                innerMainMissing = jm.inner() && main != null && main.missing() != null;
            }
            return new ResolvedSet(set, main, lines, declared, inLines, inKeys, direct, condition, throughFilter,
                    joined, kept, innerMainMissing, routed, routes, anyUnread, columns, stored,
                    set.distinct() ? md.associationLines().joinsFrom(ResolvedMapping.idOf(set), md, model)
                            : List.of());
        }

        /** The condition of the filter {@code filter} of {@code db}, direct in a set over {@code main}. */
        private Condition condition(DatabaseDefinition.FilterDefinition filter, String db) {
            StoreRelation from = main;
            Found<RelationalOperation> read = from == null ? Found.is(null)
                    : Found.of(() -> MappingNormalizer.directCondition(filter, db, from.db(), from.table(), md, model));
            RelationalOperation condition = read.value();
            List<Chain> joins = new ArrayList<>();
            navigations(condition != null ? condition : filter.condition(), joins);
            return new Condition(read, joins.isEmpty() ? List.of() : joins);
        }

        /** {@code table} of {@code db}: the set's main table, found once for all its lines, or another a line names. */
        private StoreRelation relation(String db, String table) {
            return main != null && main.is(db, table) ? main
                    : StoreRelation.of(new LegacyMappingDefinition.TableReference(db, table), model);
        }

        /** What {@code column} of {@code table} in {@code db} lacks. */
        private @Nullable ModelException lacks(String db, String table, String column) {
            StoreRelation of = relation(db, table);
            return of.column(column) != null ? null : of.lacks(column);
        }

        /** The first column {@code op} reads that its store lacks (a join navigation's terminal among them, read
         *  in the navigation's database or the operation's), else the rule of an array operation it breaks.
         *  {@code db}: where a column written without a database is read, null where there is none. */
        private @Nullable ModelException lacks(RelationalOperation op, @Nullable String db) {
            ModelException column = lacksColumn(op, db);
            if (column != null) {
                return column;
            }
            try {
                com.legend.compiler.RelationalArrayRules.check(op, db, model);
            } catch (ModelException rule) {
                return rule;
            }
            return null;
        }

        private @Nullable ModelException lacksColumn(RelationalOperation op, @Nullable String db) {
            if (op instanceof RelationalOperation.ColumnRef cr) {
                String in = cr.databaseName() != null && !cr.databaseName().isEmpty() ? cr.databaseName() : db;
                return in == null ? null : lacks(in, cr.table(), cr.column());
            }
            if (op instanceof RelationalOperation.JoinNavigation nav) {
                return nav.terminal() == null ? null : lacksColumn(nav.terminal(),
                        nav.databaseName() != null && !nav.databaseName().isEmpty() ? nav.databaseName() : db);
            }
            for (RelationalOperation child : op.children()) {
                ModelException column = lacksColumn(child, db);
                if (column != null) {
                    return column;
                }
            }
            return null;
        }

        /** Line {@code at}'s column, found and kept; the first the store lacks is the set's refusal where the line
         *  is the set's own. */
        private void column(String db, String table, String column, int at, Gathered routes, In in) {
            StoreRelation of = relation(db, table);
            DatabaseDefinition.RelationColumn found = of.column(column);
            in.stored()[at] = found;
            if (found == null && routes.missing == null && !in.spliced()) {
                routes.missing = of.lacks(column);
            }
        }

        /**
         * Line {@code at}'s terminal column, where it is one column: found once, for the set's check of its
         * columns (in the column's database where it writes one, else the line's) and for the line's value, which
         * is asserted as its property's type against a table's column of the name.
         */
        private void terminal(RelationalOperation.ColumnRef cr, @Nullable String db, int at, Gathered routes, In in) {
            boolean written = cr.databaseName() != null && !cr.databaseName().isEmpty();
            String looked = written ? cr.databaseName() : db;
            if (looked == null) {
                return;
            }
            StoreRelation of = relation(looked, cr.table());
            DatabaseDefinition.RelationColumn found = of.column(cr.column());
            if (found == null && routes.missing == null && !in.spliced()) {
                routes.missing = of.lacks(cr.column());
            }
            if (cr.databaseName() == null || written) {
                // the value's assertion reads a table's column alone: beside a view of the name, the table's
                in.stored()[at] = of.view() == null ? found : of.tableColumn(cr.column());
            }
        }

        /** A line's operation ({@link #column}). */
        private void operation(RelationalOperation op, @Nullable String db, Gathered routes, In in) {
            if (routes.missing == null && !in.spliced()) {
                routes.missing = lacks(op, db);
            }
        }

        private Chain chain(List<JoinChainElement> hops, @Nullable String chainDb, @Nullable String property) {
            return ResolvedSet.chain(hops, chainDb, property, main, md, model, md.views());
        }

        /** The chain of a line of {@code property}, which goes to the rows of the set {@code pin} lands on, else of the
         *  class line {@code at}'s property holds. */
        private Chain chain(PropertyMapping.Join j, String property, @Nullable Pin pin, In in, int at) {
            Chain chain = chain(j.joins(), j.database(), property);
            if (main == null || chain.landings() == null) {
                return chain;
            }
            String held = in.declared() == null ? null : in.declared().held(at).cls();
            return chain.to(held != null && pin != null && pin.landing() != null ? pin.landing() : held, main,
                    property, md, model);
        }

        private void navigations(RelationalOperation op, List<Chain> into) {
            ResolvedSet.navigations(op, null, main, md, model, md.views(), into);
        }

        /** What is resolved of each of {@code pms}, the lines of the block {@code in}, in order; their routes
         *  gathered into {@code routes} as they are met. */
        List<Line> lines(List<PropertyMapping> pms, Gathered routes, In in) {
            List<Line> out = null;
            for (int i = 0; i < pms.size(); i++) {
                Line line = line(pms.get(i), pms, i, routes, in);
                if (out == null && line != Line.PLAIN) {
                    out = new ArrayList<>(pms.size());
                    for (int before = 0; before < i; before++) {
                        out.add(Line.PLAIN);
                    }
                }
                if (out != null) {
                    out.add(line);
                }
            }
            return out != null ? out : java.util.Collections.nCopies(pms.size(), Line.PLAIN);
        }

        /** {@code among}: the lines of the block {@code pm} is line {@code at} of. */
        private Line line(PropertyMapping pm, List<PropertyMapping> among, int at, Gathered routes, In in) {
            Line line = written(pm, among, at, routes, in);
            String binding = pm.binding();
            if (binding == null || !model.isJsonBinding(binding)) {
                return line;
            }
            Declared declared = in.declared();
            return line.readThrough(Found.of(
                    () -> declared == null ? null : BoundDocument.shape(declared.stored(at), model)));
        }

        /** {@link #line} but for the line's Binding. */
        private Line written(PropertyMapping pm, List<PropertyMapping> among, int at, Gathered routes, In in) {
            Declared declared = in.declared();
            return switch (pm) {
                case PropertyMapping.Column c -> {
                    column(c.database(), c.table(), c.column(), at, routes, in);
                    yield Line.PLAIN;
                }
                case PropertyMapping.EnumeratedColumn c -> {
                    column(c.database(), c.table(), c.column(), at, routes, in);
                    yield new Line(null, List.of(), decode(c.propertyName(), c.enumMappingId(), declared, at), null);
                }
                case PropertyMapping.Expression e -> {
                    navigations(e.expression(), in.inLines());
                    operation(e.expression(), mainDb, routes, in);
                    yield Line.PLAIN;
                }
                case PropertyMapping.EnumeratedExpression e -> {
                    navigations(e.expression(), in.inLines());
                    operation(e.expression(), mainDb, routes, in);
                    yield new Line(null, List.of(), decode(e.propertyName(), e.enumMappingId(), declared, at),
                            null);
                }
                case PropertyMapping.Join j -> join(j, among, at, routes, in);
                case PropertyMapping.JoinTerminalColumn jtc -> {
                    Chain own = chain(jtc.joins(), jtc.database(), null);
                    navigations(jtc.terminalColumn(), in.inLines());
                    if (jtc.terminalColumn() instanceof RelationalOperation.ColumnRef cr) {
                        terminal(cr, jtc.database(), at, routes, in);
                    } else {
                        operation(jtc.terminalColumn(), jtc.database(), routes, in);
                    }
                    yield new Line(own, List.of(), jtc.enumMapped()
                            ? decode(jtc.propertyName(), jtc.enumMappingId(), declared, at) : null, null);
                }
                // the body is a line of its set's class, and the one line of its property
                case PropertyMapping.LocalProperty lp -> {
                    DatabaseDefinition.@Nullable RelationColumn[] stored = new DatabaseDefinition.RelationColumn[1];
                    yield new Line(null, null, List.of(line(lp.body(), List.of(), 0, routes,
                            in.holding(declared == null ? null : declared.block(at), in.owner(), false, stored))),
                            null, null, false, false, stored, null);
                }
                case PropertyMapping.Embedded emb -> block(null, null, emb.propertyMappings(), at, routes, in);
                case PropertyMapping.OtherwiseEmbedded oe -> {
                    Chain fallback = null;
                    Pin pin = null;
                    if (oe.fallback() instanceof PropertyMapping.Join fj) {
                        // the fallback is a route of the block's property, to the set it or the block names
                        pin = pin(fj.targetSetId() != null ? fj.targetSetId() : oe.fallbackSetId(), declared, at);
                        fallback = chain(fj, oe.propertyName(), pin, in, at);
                        if (in.owner() != null) {
                            routes.routed(oe.propertyName(), new Routes.Way(pin.setId(), fallback), in.owner(),
                                    UnionSynthesis.classOf(declared, at), true);
                        }
                    }
                    yield block(fallback, pin, oe.embedded(), at, routes, in);
                }
                case PropertyMapping.InlineEmbedded ie -> inline(ie, at, routes, in);
            };
        }

        /** A join line: its chain; whether a query reads it; its route, or that it names no set. */
        private Line join(PropertyMapping.Join j, List<PropertyMapping> among, int at, Gathered routes, In in) {
            Pin pin = j.targetSetId() == null ? null : pin(j.targetSetId(), in.declared(), at);
            Chain chain = chain(j, j.propertyName(), pin, in, at);
            if (pin == null) {
                if (in.owner() != null) {
                    routes.unnamed(new Gathered.Unnamed(j.propertyName(), chain, in.owner()));
                }
                return new Line(chain, null, List.of(), null, null, false, unbound(in, at), null, null);
            }
            String target = UnionSynthesis.classOf(in.declared(), at);
            boolean unread = !in.spliced() && target != null && unread(j, target, among);
            if (unread) {
                routes.unread();
            }
            if (in.owner() != null) {
                routes.routed(j.propertyName(), new Routes.Way(pin.setId(), chain), in.owner(), target, !unread);
            }
            return new Line(chain, pin, List.of(), null, null, unread,
                    unbound(in, at), null, null);
        }

        /** Whether line {@code at}, a join, is a block's and goes to a class no set maps, nor one of a class below
         *  it. */
        private boolean unbound(In in, int at) {
            if (!in.inside() && !in.spliced()) {
                return false;
            }
            TypeExpression type = in.declared() == null ? null : in.declared().type(at);
            String held = type == null ? null : TypeExpression.rawClassName(type);
            return held == null || !mapped.contains(held) && !hasMappedSubclass(held, mapped, model);
        }

        private static boolean hasMappedSubclass(String cls, Set<String> mapped, ModelBuilder model) {
            for (String below : model.knowledge().subtree(cls)) {
                if (mapped.contains(below) && model.findClass(below).isPresent()) {
                    return true;
                }
            }
            return false;
        }

        /** The set {@code setId} that line {@code at} names. {@code declared}: what the class of the line declares. */
        private Pin pin(String setId, @Nullable Declared declared, int at) {
            ClassMapping named = md.set(setId);
            TypeExpression type = declared == null ? null : declared.type(at);
            if (named == null || declared == null || type == null
                    || named.className().equals(TypeExpression.rawClassName(type))) {
                return new Pin(setId, null);
            }
            String target = declared.held(at).cls();
            return new Pin(setId, target != null && model.knowledge().isSubtype(named.className(), target)
                    && md.readFrom(target) == null ? named.className() : null);
        }

        /** Whether {@code j}, a line of a property of the class {@code target}, goes to a subclass's set beside a
         *  line of the property that goes to the root set of {@code target}. */
        private boolean unread(PropertyMapping.Join j, String target, List<PropertyMapping> among) {
            if (!(md.set(j.targetSetId()) instanceof ClassMapping named) || named.className().equals(target)
                    || md.unionOf(target) != null || md.inheritanceOf(target) != null) {
                return false;
            }
            for (PropertyMapping other : among) {
                if (other instanceof PropertyMapping.Join line && line.propertyName().equals(j.propertyName())
                        && UnionSynthesis.toRootOf(md, target, line)) {
                    return true;
                }
            }
            return false;
        }

        /** The block at line {@code at}, the lines it holds resolved: their routes gathered under the class the
         *  block's property holds, where the model has it. {@code chain}: the chain the block's line carries, and
         *  {@code pin} the set it goes to. */
        private Line block(@Nullable Chain chain, @Nullable Pin pin, List<PropertyMapping> inside, int at,
                Gathered routes, In in) {
            Declared declared = in.declared();
            Declared block = declared == null ? null : declared.block(at);
            String owner = in.owner() != null && declared != null && block != null
                    && declared.type(at) instanceof TypeExpression.NameRef held ? routes.under(held.name()) : null;
            DatabaseDefinition.@Nullable RelationColumn[] stored = new DatabaseDefinition.RelationColumn[inside.size()];
            return new Line(chain, pin, lines(inside, routes, in.holding(block, owner, true, stored)), null, null,
                    false, false, stored, null);
        }

        /** The enumeration mapping an enumerated line of {@code property} is read through: the one of the id, or
         *  for a reference that writes none the one of the property's declared enumeration, which a class the
         *  model lacks has none of. */
        private MappingNormalizer.@Nullable EnumDecode decode(String property, @Nullable String mappingId,
                @Nullable Declared declared, int at) {
            if (mappingId == null && declared == null) {
                return null;
            }
            return MappingNormalizer.enumDecode(property, mappingId, md, declared == null ? null : declared.type(at),
                    model);
        }

        /** An Inline line: the set it splices, exactly one across the include closure (legend-engine asserts it,
         *  "Found too many or not enough matches"), of the declared class or a subclass. */
        private Line inline(PropertyMapping.InlineEmbedded ie, int at, Gathered routes, In in) {
            Declared declared = in.declared();
            ClassMapping.Relational own = ownRelational(ie.setId());
            List<ClassMapping.Relational> matches = new ArrayList<>(1);
            for (LegacyMappingDefinition m : md.closure()) {
                for (ClassMapping cm : m.classMappings()) {
                    if (cm instanceof ClassMapping.Relational r
                            && java.util.Objects.equals(ResolvedMapping.idOf(r), ie.setId())) {
                        matches.add(r);
                    }
                }
            }
            ClassMapping.Relational read = matches.size() == 1 ? matches.get(0) : null;
            String refusal = null;
            if (matches.isEmpty()) {
                refusal = MappingReferences.inlineUnknownSet(ie.propertyName(), ie.setId(), md.qualifiedName());
            } else if (read == null) {
                refusal = MappingReferences.inlineAmbiguousSet(ie.propertyName(), ie.setId(), matches.size(),
                        matches.stream().map(ClassMapping::className).distinct().toList(), md.qualifiedName());
            } else if (declared != null && declared.type(at) instanceof TypeExpression.NameRef dn
                    && !model.knowledge().isSubtype(read.className(), dn.name())) {
                refusal = MappingReferences.inlineNotSubtype(ie.propertyName(), ie.setId(), read.className(),
                        dn.name(), md.qualifiedName());
            }
            ClassMapping.Relational of = read != null ? read : own;
            Declared splice = of == null ? null : md.declared(of, model);
            // a splice that returns to itself holds no lines: the walk refuses it before it reads them, and its
            // routes are refused here. An included mapping's set is read off the row with no chain of its own
            // written: its expressions' navigations are kept apart, and its routes nowhere
            List<Line> subs = List.of();
            DatabaseDefinition.@Nullable RelationColumn @Nullable [] stored = null;
            if (of != null && splicing.add(ie.setId())) {
                DatabaseDefinition.@Nullable RelationColumn[] spliced =
                        new DatabaseDefinition.RelationColumn[of.propertyMappings().size()];
                subs = lines(of.propertyMappings(), routes, new In(splice,
                        in.owner() != null && own != null ? routes.under(own.className()) : null, true, true,
                        own != null ? in.inLines() : apart, spliced));
                stored = spliced;
                splicing.remove(ie.setId());
            } else if (of != null && in.owner() != null) {
                routes.refuse(MappingReferences.inlineCycle(ie.setId(), ie.propertyName(), in.owner(),
                        splicing, md.qualifiedName()));
            }
            return new Line(null, null, subs, null, new Splice(own, read, splice, refusal), false, false, stored,
                    null);
        }

        /** The first of this mapping's own Relational sets with id {@code setId}. */
        private ClassMapping.@Nullable Relational ownRelational(String setId) {
            for (ClassMapping cm : md.classMappings()) {
                if (cm instanceof ClassMapping.Relational r && java.util.Objects.equals(ResolvedMapping.idOf(r), setId)) {
                    return r;
                }
            }
            return null;
        }
    }
}
