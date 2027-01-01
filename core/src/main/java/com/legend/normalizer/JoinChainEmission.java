// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.builtin.DynaFn;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.ModelBuilder.IndexedJoin;
import com.legend.error.CatalogFeature;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.ClassMapping;
import com.legend.model.DatabaseDefinition;
import com.legend.model.FilterMapping;
import com.legend.model.JoinChainElement;
import com.legend.model.PropertyMapping;
import com.legend.model.RelationalOperation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
/**
 * Join-chain hop emission (Pass 1 structural, Pass 2 nested JoinNav): slot minting, path dedup, chain walking. Split from MappingNormalizer (the Doors split).
 */
final class JoinChainEmission {

    private JoinChainEmission() {}

    /** Whether each hop of a chain is held to legend-pure's rule that its join reads the table the chain has reached.
     *  {@code BUT_AN_ASSOCIATIONS}: it is, unless an association's mapping writes the line, which has a check of its
     *  own ({@link MappingReferences#associationChainsFromTheirTables}). */
    enum FromTable { YES, NO, BUT_AN_ASSOCIATIONS }

    /**
     * Where a property mapping's chain goes, for the navigation written where it ends at a class. {@code target}: the
     * class the line's property holds, null where it holds none. {@code pin}: the set the line names, null where it
     * names none. {@code several}: the property's routes, null where it needs none.
     */
    record Navigated(@com.legend.base.Nullable String target, ResolvedSet.@com.legend.base.Nullable Pin pin,
            Routes.@com.legend.base.Nullable Several several) {
    }

    /**
     * One join chain, walked once: a hop the chain could not resolve is refused where the walk reaches it. Where
     * {@code fromTable} says, each hop is held to legend-pure's rule that its join reads the table the chain has
     * reached, while the chain runs through tables only: a property mapping's own chain (its validator,
     * {@code JoinTreeNodeValidation}), one inside a function and a class mapping's filter's (its processor,
     * {@code RelationalOperationElementProcessor.findAliasForJoinTreeNode}); not a {@code ~groupBy} key's. With a
     * pipeline, each hop is landed and written into it, the last a navigation where the chain ends at a class
     * ({@code navigated}, null where it ends at a table); with none the walk only decides, and a gap of lite's ends
     * the rule for this chain, never the walk.
     */
    static void walkChain(@com.legend.base.Nullable Pipeline pipeline, ResolvedSet.Chain chain,
            @com.legend.base.Nullable String propName, @com.legend.base.Nullable Navigated navigated,
            @com.legend.base.Nullable String mainTable, @com.legend.base.Nullable ResolvedMapping md,
            FromTable fromTable) {
        String targetClassFqn = null;
        ResolvedSet.Pin pin = navigated == null ? null : navigated.pin();
        Routes.Several several = navigated == null ? null : navigated.several();
        List<JoinChainElement> hops = chain.written();
        // the hops the pipeline carries: all of them; the first alone where the property's routes part before their
        // last, each joining the rest of its chain inside itself
        int carried = hops.size();
        if (navigated != null) {
            // a class-typed property ALWAYS ends in a navigate (legacy routes
            // as composition, §11 A15): its target resolves under the QUERIED
            // mapping at demand — a class no closure maps is loud there, never
            // a dropped PM or a physical sub-row
            targetClassFqn = navigated.target();
            if (targetClassFqn != null && pin != null && pin.landing() != null
                    && (several == null || several.routes().size() == 1)) {
                // the navigation's rows are the named set's own, through no route
                targetClassFqn = pin.landing();
                several = null;
            } else if (targetClassFqn != null && several != null && several.parted()) {
                carried = Math.min(1, carried);
            }
        }
        int lastIdx = carried - 1;
        List<String> prefixPath = pipeline == null ? List.of() : new ArrayList<>();
        String prevAlias = null;
        String prevTable = mainTable;
        boolean held = fromTable != FromTable.NO && mainTable != null;
        RelationalOperation link = null;
        for (int i = 0; i < hops.size(); i++) {
            if (i == chain.joins().size()) {
                if (chain.refusal() != null) {
                    throw chain.refusal();
                }
                return;     // no database to look in: the set has no main table, a gap the pipeline meets first
            }
            JoinChainElement hop = hops.get(i);
            String hopDb = chain.db(i);
            IndexedJoin join = chain.joins().get(i);
            Landing landing = chain.landing(i);
            Pipeline building = i < carried ? pipeline : null;
            if (held) {
                String reached = Objects.requireNonNull(prevTable, "a held chain has reached a table");
                if (landing != null && landing.meets() || join.navigates()) {
                    held = false;       // the pipeline resolves the view, or the join the condition navigates
                } else if (!join.tables().contains(reached)) {
                    ResolvedMapping of = Objects.requireNonNull(md, "a held chain is a mapping's");
                    if (fromTable == FromTable.YES || !of.associationLines().write(propName, hops)) {
                        throw MappingReferences.refused(MappingReferences.joinNotFromTable(hop.joinName(), reached,
                                propName, of.qualifiedName()));
                    }
                    held = false;
                } else if (building == null && !join.target()) {
                    String other = join.beside(reached);
                    if (other == null) {
                        held = false;   // a gap of lite's: the join reads its one table alone, or several others
                    } else {
                        prevTable = other;
                    }
                }
            }
            if (building == null) {
                continue;
            }
            Pipeline p = building;
            prefixPath.add(hop.joinName());
            boolean isLastHop = i == lastIdx;
            boolean emitNavigate = isLastHop && targetClassFqn != null;

            // Dedup. A physical sub-row hop is the join it takes from the slot
            // it starts from. Class-instance hops dedup on the property name, since
            // their slot is the property, not a flattened chain.
            Pipeline.Step step = emitNavigate ? null : new Pipeline.Step(prevAlias, join);
            String navAlias = emitNavigate
                    ? mintNavSlotAlias(p, Objects.requireNonNull(propName, "nav hop needs propName")) : null;
            // A hop's declared join type ({@code > (INNER) @J}) is read by
            // NOTHING here, on purpose: the engine ISOLATES a property
            // mapping's chain in the property's own subquery, so an INNER hop
            // never drops the parent row — it only shapes the property's
            // value (engine testInnerJoinIsolationAtRoot / AtChild, the
            // join-isolation family; a LEFT+filter realization LOST 22
            // DuckDB rows: audit fix A4, docs/GATES.md 2026-09-15). The
            // parent-level LEFT is therefore the engine's row shape, and the
            // only INNER that changes rows is the mapping ~filter's
            // (filterThroughJoins).
            if (emitNavigate) {
                if (p.aliasToTargetTable.containsKey(navAlias)) {
                    prevTable = p.aliasToTargetTable.get(navAlias);
                    prevAlias = navAlias;
                    continue;
                }
            } else {
                String existing = p.slotOfStep.get(step);
                if (existing != null) {
                    prevTable = p.aliasToTargetTable.get(existing);
                    prevAlias = existing;
                    continue;
                }
            }
            // The slot name read back in generated Pure ($row.<slot>). For a
            // class hop it is the property name; for a physical hop it is the
            // human-readable "__"-joined path, disambiguated only if that name
            // would clash with a different slot.
            String slotAlias = emitNavigate ? navAlias : uniqueSlotName(p, prefixPath);

            Landing.Place place = landing == null ? Landing.byItsJoin(chain, i, prevTable, propName, md)
                    : (emitNavigate && several == null && landing.ofItsClass() != null ? landing.ofItsClass()
                            : landing.place()).found();
            RelationalOperation joinCond = place.on();
            if (prevAlias == null) {
                collectColumnsOf(p.main.table(), joinCond, p.joinKeys);
            }
            if (p.groupKeys != null && propName != null) {
                if (!emitNavigate || several != null) {
                    throw GroupBySynthesis.notOneLink(propName, Objects.requireNonNull(md));
                }
                GroupBySynthesis.requireKeys(joinCond, p.main.table(), p.groupKeys, propName,
                        Objects.requireNonNull(md));
                link = joinCond;
                joinCond = GroupBySynthesis.overKeys(joinCond, p.main.table(), p.groupKeys);
            }
            String targetTable = place.table();

            Joined joined = new Joined(hop.joinName(), joinCond, prevTable, prevAlias, targetTable,
                    RelOpTranslator.PipelineView.outside(md != null, p.names));
            String slot = Objects.requireNonNull(slotAlias, "slotAlias");
            Routes.Several ways = several;
            if (emitNavigate) {
                String target = Objects.requireNonNull(targetClassFqn);
                String set = pin == null || com.legend.model.SetId.isDefault(pin.setId(), target) ? null : pin.setId();
                p.make(new Hop(slot, target, ways != null ? ways : set, joined.on(), joined.fromTable(),
                        joined.fromAlias(), targetTable, hopDb, place.view()), () -> ways != null
                        ? p.b.navigate(p.rows(), slot, target, routes(p, ways, propName, joined.fromTable(),
                                joined.fromAlias(), Objects.requireNonNull(md)))
                        : p.b.navigate(p.rows(), slot, target, rows(p, hopDb, place),
                                (row, found) -> joined.on(p.b, row, found), set));
                p.classSlots.add(slot);
            } else {
                p.make(new Hop(slot, null, null, joined.on(), joined.fromTable(), joined.fromAlias(), targetTable, hopDb,
                        place.view()), () -> p.b.join(p.rows(), slot, place.view() == null ? null : targetTable,
                                rows(p, hopDb, place), (row, found) -> joined.on(p.b, row, found)));
                p.slotOfStep.put(step, slot);
                p.joined.put(slot, joined);
            }
            p.aliasToTargetTable.put(slot, targetTable);
            prevTable = targetTable;
            prevAlias = slot;
        }
        if (pipeline != null && pipeline.groupKeys != null && propName != null && link == null) {
            throw GroupBySynthesis.notOneLink(propName, Objects.requireNonNull(md));
        }
    }

    /** All that decides what a hop makes of the rows before it: its slot; the class a link goes to and, where it names
     *  one, the set or the routes; its condition, the table it leaves and the slot that is in, and where it lands. */
    private record Hop(String slot, @com.legend.base.Nullable String target, @com.legend.base.Nullable Object to,
            RelationalOperation on, @com.legend.base.Nullable String fromTable,
            @com.legend.base.Nullable String fromSlot, String table, @com.legend.base.Nullable String db,
            DatabaseDefinition.@com.legend.base.Nullable ViewDefinition view) {
    }

    /** The rows a hop of {@code db} lands on. */
    private static TypedSpec rows(Pipeline p, String db, Landing.Place place) {
        return place.view() != null ? p.views.rows(p.b, place.view()) : p.b.table(db, place.table());
    }

    /** One physical hop's join: from the table it leaves, in the row itself or in the sub-row {@code fromAlias}, to
     *  {@code toTable}. */
    record Joined(String joinName, RelationalOperation on, @com.legend.base.Nullable String fromTable,
            @com.legend.base.Nullable String fromAlias, String toTable, RelOpTranslator.PipelineView view) {

        /** The join's own condition, between {@code row} and the {@code target} it looks for. */
        TypedSpec on(BodyBuilder b, TypedSpec row, TypedSpec target) {
            return condition(b, row, target, null);
        }

        /** Whether {@code row} found its {@code target}. */
        TypedSpec found(BodyBuilder b, TypedSpec row, TypedSpec target) {
            return condition(b, row, target, row);
        }

        private TypedSpec condition(BodyBuilder b, TypedSpec row, TypedSpec target,
                @com.legend.base.Nullable TypedSpec rowBind) {
            Map<String, TypedSpec> scope = new LinkedHashMap<>();
            scope.put(fromTable, fromAlias == null ? row : b.read(row, fromAlias));
            if (!toTable.equals(fromTable)) {
                scope.put(toTable, target);
            }
            return new RelOpTranslator(b, scope, target, rowBind, view).translate(on);
        }

        boolean readsWhatItLeaves(RelationalOperation op) {
            return op instanceof RelationalOperation.ColumnRef c
                    && MappingNormalizer.canonicalTable(c.table()).equals(fromTable);
        }

        boolean readsWhatItFinds(RelationalOperation op) {
            return op instanceof RelationalOperation.TargetColumnRef
                    || op instanceof RelationalOperation.ColumnRef && !readsWhatItLeaves(op);
        }
    }

    /** A filter's condition, an {@code =} of two columns of {@code db} that may each be null true of two nulls:
     *  legend-engine's {@code isEqualsFromFilter} (dbExtension.pure). */
    static RelationalOperation nullSafe(RelationalOperation condition, @com.legend.base.Nullable String db,
            ModelBuilder model) {
        RelationalOperation op = condition.mapChildren(o -> nullSafe(o, db, model));
        return op instanceof RelationalOperation.Comparison c && c.op() == com.legend.model.ComparisonOp.EQ
                && mayBeNull(c.left(), db, model) && mayBeNull(c.right(), db, model)
                ? new RelationalOperation.FunctionCall(DynaFn.NULL_SAFE_EQUAL.dynaName(), List.of(c.left(), c.right()))
                : op;
    }

    /** Whether {@code op} is a column its table does not declare {@code NOT NULL}; a view declares none. */
    private static boolean mayBeNull(RelationalOperation op, @com.legend.base.Nullable String db, ModelBuilder model) {
        return op instanceof RelationalOperation.ColumnRef c && model.knowledge()
                .column(c.databaseName() == null || c.databaseName().isEmpty() ? db : c.databaseName(),
                        MappingNormalizer.canonicalTable(c.table()), c.column())
                .filter(column -> column.primaryKey() || column.notNull()).isEmpty();
    }

    /** {@code filter}'s condition over the rows of its joins, kept to the rows its leading {@code (INNER)} joins find
     *  a match for. The joins are left ones, so a condition that needs a join's row already is. A table the condition
     *  names is the one the joins end at, where that one has its plain name (as legend-engine reads it: a chain may
     *  come back to the main table, or to a table the main view reads), before any other. {@code through}: the
     *  filter's chain, which {@code p} carries; {@code kept}: the condition read so ({@link ResolvedSet#kept}). */
    static TypedSpec filterThroughJoins(Pipeline p, FilterMapping.JoinMediated filter, ResolvedSet.Chain through,
            ResolvedSet.@com.legend.base.Nullable Condition kept, TypedSpec row) {
        Objects.requireNonNull(kept, "the condition of a chain that lands").joins().forEach(p::navigates);
        RelationalOperation condition = kept.read().found();
        List<JoinChainElement> joins = filter.joins();
        String terminal = p.slotAfter(through, joins.size());
        String table = Objects.requireNonNull(p.aliasToTargetTable.get(terminal));
        TypedSpec out = p.over(row, table, p.b.read(row, terminal)).translate(condition);
        boolean found = needs(condition, op -> op instanceof RelationalOperation.TargetColumnRef
                || op instanceof RelationalOperation.ColumnRef c
                        && MappingNormalizer.canonicalTable(c.table()).equals(table));
        for (int i = joins.size() - 1; i >= 0; i--) {
            String slot = p.slotAfter(through, i + 1);
            Joined join = Objects.requireNonNull(p.joined.get(slot));
            if (!found && isInner(filter, i)) {
                // legend-engine nests an (INNER) join under the outer one before it: no row there finds both or neither
                if (java.util.stream.IntStream.range(0, i).anyMatch(before -> !isInner(filter, before))) {
                    throw notHeldToItsJoin(filter, join, "after an outer one");
                }
                if (!needs(join.on(), join::readsWhatItFinds)) {
                    throw notHeldToItsJoin(filter, join, "whose condition may hold of a row it does not find");
                }
                out = p.b.call("and", out, join.found(p.b, row, p.b.read(row, slot)));
                found = true;
            }
            found = found && needs(join.on(), join::readsWhatItLeaves);
        }
        return out;
    }

    private static boolean isInner(FilterMapping.JoinMediated filter, int join) {
        return join == 0 ? filter.inner()
                : filter.joins().get(join).joinType() == com.legend.model.JoinType.INNER;
    }

    private static UnsupportedMappingException notHeldToItsJoin(FilterMapping.JoinMediated filter, Joined join,
            String which) {
        return new UnsupportedMappingException(CatalogFeature.FILTER_VIA_JOIN, "~filter '" + filter.filter().name()
                + "', which a null passes, through (INNER) join '" + join.joinName() + "', " + which + ", is not supported yet");
    }

    /** Whether {@code condition} cannot hold where the row whose columns {@code reads} knows is missing, each of them
     *  null. */
    private static boolean needs(RelationalOperation condition,
            java.util.function.Predicate<RelationalOperation> reads) {
        return switch (condition) {
            case RelationalOperation.BooleanOp b when b.op() == com.legend.model.LogicalOp.AND ->
                    needs(b.left(), reads) || needs(b.right(), reads);
            case RelationalOperation.BooleanOp b -> needs(b.left(), reads) && needs(b.right(), reads);
            case RelationalOperation.Comparison c -> nullOf(c.left(), reads) || nullOf(c.right(), reads);
            case RelationalOperation.IsNotNull n -> nullOf(n.operand(), reads);
            case RelationalOperation.Group g -> needs(g.inner(), reads);
            default -> nullOf(condition, reads);
        };
    }

    /** Whether {@code value} is null where that row is missing. */
    private static boolean nullOf(RelationalOperation value, java.util.function.Predicate<RelationalOperation> reads) {
        return switch (value) {
            case RelationalOperation.Group g -> nullOf(g.inner(), reads);
            case RelationalOperation.FunctionCall f -> DynaFn.of(f.name()).filter(NULL_OF_NULL::contains).isPresent()
                    && f.args().stream().anyMatch(a -> nullOf(a, reads));
            default -> reads.test(value);
        };
    }

    /** Functions known to answer null where an argument is one. A filter that needs any other keeps its join's
     *  condition too, which is never wrong. */
    private static final Set<DynaFn> NULL_OF_NULL = Set.of(DynaFn.ABS, DynaFn.ENDS_WITH, DynaFn.LEFT,
            DynaFn.LENGTH, DynaFn.LTRIM, DynaFn.MINUS, DynaFn.RIGHT, DynaFn.RTRIM, DynaFn.STARTS_WITH, DynaFn.SUBSTRING,
            DynaFn.TIMES, DynaFn.TO_LOWER, DynaFn.TO_UPPER, DynaFn.TRIM);

    /** The minted navigate slot of a class-typed property. A miss is LOUD:
     * every class-typed join PM mints its slot in pass 1, so a miss means
     * the property's navigate was never emitted — the old
     * {@code getOrDefault(prop, prop)} read bound the physical sub-row of a
     * same-named chain instead (audit 2026-09-15 P0-7). */
    static String navSlotFor(Pipeline p, String propName) {
        String slot = p.navSlotByProp.get(propName);
        if (slot == null) {
            throw new UnsupportedMappingException("class-typed property '" + propName
                    + "' has no navigate slot on this pipeline — its join was never emitted");
        }
        return slot;
    }

    /**
     * The ROUTE LIST of a routed navigation (legacy routes as composition,
     * docs/LEGACY_ROUTES_AS_COMPOSITION_2026_09_13.md §5, §11): per route,
     * {@code route(<target set's function>, <rows>, {s,t|cond})}. A
     * single-hop route and a shared-prefix chain's last hop read the
     * target set's table at the navigator's landing (the prefix's physical
     * slots are already on the pipeline); a PER-ARM chain joins its mids
     * onto the set's table INSIDE the route (walked back from the set,
     * {@link UnionSynthesis#inboundArmSteps}) and its condition is the
     * chain's FIRST hop over (navigator row, the landing mid). A route to
     * the class's ROOT set beside member routes targets the class extent.
     * The set's function is named by the mapping that DEFINES the set: a
     * plain function reference, resolved under the queried mapping.
     */
    private static List<BodyBuilder.Route> routes(Pipeline p, Routes.Several several,
            @com.legend.base.Nullable String propName, @com.legend.base.Nullable String prevTable,
            @com.legend.base.Nullable String prevAlias, ResolvedMapping md) {
        String mainTable = p.main.table();
        List<BodyBuilder.Route> out = new ArrayList<>(several.routes().size());
        RelOpTranslator.PipelineView outside = RelOpTranslator.PipelineView.outside(true, p.names);
        for (Routes.Route route : several.routes()) {
            ResolvedSet.Chain chain = route.chain();
            NamedSet to = route.to();
            // a ROUTE INTO A ~func MEMBER (A13): the route's rows are the
            // function's rows, its key a column of them (the join names the
            // relation the function reads); a chain pushed into such an arm
            // has no table to root at — loud
            Found<ResolvedRelation.Rows> function = to == null ? null : to.rows();
            if (to == null || function == null && !(to.set() instanceof ClassMapping.Relational)) {
                throw new UnsupportedMappingException("route '" + propName + "[" + route.setId()
                        + "]' targets a set that is not Relational; mapping=" + md.qualifiedName());
            }
            StoreRelation memberMain = to.main();
            if (function == null && memberMain == null) {
                throw new UnsupportedMappingException("route '" + propName + "[" + route.setId()
                        + "]' targets a set with no main table; mapping=" + md.qualifiedName());
            }
            int last = chain.written().size() - 1;
            boolean inArm = several.parted() && last > 0;
            if (inArm && function != null) {
                throw new UnsupportedMappingException("route '" + propName + "[" + route.setId()
                        + "]' pushes a chain into a ~func member; mapping=" + md.qualifiedName());
            }
            int at = inArm ? 0 : last;
            IndexedJoin join = chain.join(at);
            Landing land = chain.landing(at);
            RelationalOperation on = land == null ? join.on() : land.spelled();
            String db = chain.db(at);
            if (inArm || prevAlias == null) {
                collectColumnsOf(mainTable, join.on(), p.joinKeys);   // each route starts from the set's table
            }
            // a ROOT route beside others names the root set's own function
            // (its class-level function); the queried mapping resolves it
            if (inArm) {
                UnionSynthesis.Arm arm = UnionSynthesis.inboundArm(p, chain, Objects.requireNonNull(propName),
                        Objects.requireNonNull(memberMain), md);
                out.add(new BodyBuilder.Route(to.function(), arm.rows(), (s, t) -> {
                    Map<String, TypedSpec> scope = new LinkedHashMap<>();
                    scope.put(mainTable, s);
                    scope.put(arm.table(), p.b.read(t, arm.alias()));
                    return new RelOpTranslator(p.b, scope, t, null, outside).translate(on);
                }));
            } else {
                String rPrev = java.util.Objects.requireNonNull(prevTable);
                if (join.navigates()) {
                    throw RelOpTranslator.gap("JoinNavigation inside expression");
                }
                String only = land == null ? null : join.beside(rPrev);
                String tgt = land != null && only != null && land.view(join, only) != null ? only
                        : join.landsOn(rPrev);
                if (tgt == null) {
                    tgt = MappingNormalizer.determineTargetTable(join.on(), rPrev, chain.written().get(at).joinName(),
                            propName, last + 1, md.qualifiedName());
                }
                DatabaseDefinition.ViewDefinition view = land == null ? null : land.view(join, tgt);
                Joined joined = new Joined(chain.written().get(at).joinName(), on, rPrev, prevAlias, tgt, outside);
                out.add(new BodyBuilder.Route(to.function(), function != null ? function.found().read(p.b)
                        : view != null ? p.views.rows(p.b, view) : p.b.table(db, tgt), (s, t) -> joined.on(p.b, s, t)));
            }
        }
        return out;
    }

    /** Record which class OWNS a class-typed sub-PM's nav slot (keyed by
     * property name — the slot alias space) so the collision guards can
     * distinguish a same-owner routed SIBLING (dedups into one routed
     * navigate) from a genuine cross-level clash (ledger cluster 66). */
    static void recordNavSlotOwner(Pipeline p, PropertyMapping sub,
            String ownerCls, @com.legend.base.Nullable Held held) {
        if (sub instanceof PropertyMapping.Join j && held != null && held.cls() != null) {
            p.navSlotOwner.putIfAbsent(j.propertyName(), ownerCls);
        }
    }

    /**
     * The navigate-slot alias for a class-typed join PM: the property name,
     * MINTED PAST any physical main-table column of the same name (the slot
     * pseudo-column and the physical column share one relation row — the
     * checker rightly rejects the duplicate). Deterministic and recorded so
     * the binding read uses the same name.
     */
    static String mintNavSlotAlias(Pipeline p, String propName) {
        String known = p.navSlotByProp.get(propName);
        if (known != null) {
            return known;
        }
        // a slot named after the platform's RELATION accessors (`columns`,
        // `rows`) would read as the accessor on the row var — mint clear.
        // The column test ignores case: the slot and the column share one
        // SQL row, where an unquoted `mid` and `MID` are the same name.
        boolean collides = p.main.tableHas(propName)
                || propName.equals("columns")
                || propName.equals(com.legend.compiler.element.type.PlatformTypes.ROWS_MARKER);
        String alias = collides ? propName + "_nav" : propName;
        // ALWAYS minted past every slot already on the pipeline: a physical
        // chain whose single join is literally named like the property
        // claimed that slot first (audit 2026-09-15 P0-7 — the loop ran
        // only on the column-collision branch, so the class hop dedup'd
        // onto the physical sub-row and no navigate was emitted)
        while (p.aliasToTargetTable.containsKey(alias)) {
            alias = alias + "_";
        }
        p.navSlotByProp.put(propName, alias);
        return alias;
    }


    /**
     * Pick the slot identifier for a freshly-emitted physical sub-row hop.
     * The default is the human-readable {@code "__"}-joined path. If a
     * <em>different</em> path already produced that exact name (a genuine
     * collision — e.g. chain {@code [A, B]} vs a single join named
     * {@code "A__B"}, or two databases' joins of one name), a deterministic
     * suffix is appended until the name is free. {@link Pipeline#slotOfStep},
     * not this name, is the dedup identity; readers recover the name via
     * {@link #slotFor}.
     */
    static String uniqueSlotName(Pipeline p, List<String> path) {
        String base = String.join("__", path);
        if (!p.aliasToTargetTable.containsKey(base)) return base;
        int n = 2;
        String candidate;
        do {
            candidate = base + "__" + n++;
        } while (p.aliasToTargetTable.containsKey(candidate));
        return candidate;
    }

    /** The slot a physical chain was emitted under, read back through the joins it takes. */
    static String slotFor(Pipeline p, ResolvedSet.Chain chain) {
        return p.slotAfter(chain, chain.written().size());
    }

    static void collectColumnsOf(String table, RelationalOperation op, Set<String> out) {
        if (op instanceof RelationalOperation.ColumnRef c && MappingNormalizer.canonicalTable(c.table()).equals(table)) {
            out.add(c.column());
        }
        op.children().forEach(child -> collectColumnsOf(table, child, out));
    }

    /** Each join navigation in {@code op}, an outer one before those in what it reads, is given to {@code met}. */
    static void eachNavigation(RelationalOperation op,
            java.util.function.Consumer<RelationalOperation.JoinNavigation> met) {
        switch (op) {
            case RelationalOperation.JoinNavigation jn -> {
                met.accept(jn);
                if (jn.terminal() != null) {
                    eachNavigation(jn.terminal(), met);
                }
            }
            case RelationalOperation.FunctionCall fc -> fc.args().forEach(a -> eachNavigation(a, met));
            case RelationalOperation.Comparison cmp -> {
                eachNavigation(cmp.left(), met);
                eachNavigation(cmp.right(), met);
            }
            case RelationalOperation.BooleanOp bo -> {
                eachNavigation(bo.left(), met);
                eachNavigation(bo.right(), met);
            }
            case RelationalOperation.IsNull n -> eachNavigation(n.operand(), met);
            case RelationalOperation.IsNotNull n -> eachNavigation(n.operand(), met);
            case RelationalOperation.Group g -> eachNavigation(g.inner(), met);
            case RelationalOperation.ArrayLiteral a -> a.elements().forEach(e -> eachNavigation(e, met));
            case RelationalOperation.Lambda lam -> eachNavigation(lam.body(), met);
            case RelationalOperation.LambdaParam ignored -> { }
            case RelationalOperation.ColumnRef ignored -> { }
            case RelationalOperation.TargetColumnRef ignored -> { }
            case RelationalOperation.Literal ignored -> { }
        }
    }

    /**
     * The (INNER)-typed mapping ~filter as a ROW-EXPLODING source relation:
     * {@code project(filter(main-table + filter join chain, cond),
     * [every base column under its original name])}. Duplicate parent rows
     * (one per matching chain terminal row) survive the projection — the
     * engine's getRelationalElementWithInnerJoin shape. The chain emits as
     * pipeline joins, the condition kept to the rows they found
     * ({@link #filterThroughJoins}).
     *
     * <p>That is the rows an {@code (INNER)} filter keeps of the main table {@code p} starts from, each once for every
     * row its joins find, with the table's own columns alone: a join a column writes is another join. {@code through}
     * and {@code kept}: the filter's chain, and its condition over the rows that finds.
     */
    static TypedSpec rowsKept(Pipeline p, FilterMapping.JoinMediated filter, ResolvedSet.Chain through,
            ResolvedSet.@com.legend.base.Nullable Condition kept,
            @com.legend.base.Nullable ResolvedMapping md) {
        walkChain(p, through, null, null, p.main.table(), md, FromTable.NO);
        TypedSpec rows = p.b.filter(p.rows(), "irow", row -> filterThroughJoins(p, filter, through, kept, row));
        // every base column under its original name: a table's columns, or
        // a view's declared columns (the frame's row)
        return p.b.project(rows, "vd", row -> p.main.columns().stream()
                .map(name -> new BodyBuilder.Column(name, p.b.read(row, name))).toList());
    }
}
