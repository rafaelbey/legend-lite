// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.MilestoningStrategy;
import com.legend.compiler.element.Temporal;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.ConstraintReads;
import com.legend.compiler.spec.DatedReads;
import com.legend.compiler.spec.typed.TypedCDate;
import com.legend.compiler.spec.typed.TypedCLatestDate;
import com.legend.compiler.spec.typed.TypedConcatenate;
import com.legend.compiler.spec.typed.TypedDistinct;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedJoin;
import com.legend.compiler.spec.typed.TypedJoinSlot;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedMilestonedAccess;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSelect;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.CatalogFeature;
import com.legend.error.MappingResolutionException;
import com.legend.error.NotImplementedException;
import com.legend.values.PureDateLiteral;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
/**
 * THE per-resolution temporal machinery: the root fetch's
 * {@link TemporalContext}, the chain-keyed property-function specs, the
 * ONE propagation rule ({@link #contextAt}) and the stamp emitters. One
 * construction site (the op-chain phase), immutable after
 * {@link #withSpecs} — the mutable-field smear this replaces was the
 * recurring audit bug seam.
 */
final class TemporalFrame {

    /** The temporal STAMP's lambda row var — the typed-HIR provenance
     * marker: a TypedFilter whose predicate binds
     * this var was added by the temporal stamp and MAY relocate onto a
     * join condition (memory milestoning-onclause-seam); no other filter
     * producer uses it. */
    static final String STAMP_ROW_VAR = "ms_row";

    /** Generated milestone-date KEYS in the milestone-columns map — ONE
     * spelling for the producer (milestoneColumnsOf) and the consumers
     * (Substitution generated-date reads, GraphEmission generatedDateLeaf).
     * Audit 23 contract consolidation. */
    static final String GEN_BUSINESS_DATE = "genBusinessDate";
    static final String GEN_PROCESSING_DATE = "genProcessingDate";

    private final ModelContext ctx;
    private final ClassSources sources;
    private final TemporalContext root;
    private final TemporalContext own;

    /** The ROOT query context date for a strategy axis — the serialize
     * envelope spells it in milestoned qualified-property KEYS
     * ({@code synonyms(2023-10-15T00:00:00+0000)}). Null when the axis
     * carries no context date. */
    com.legend.compiler.spec.typed.@com.legend.base.Nullable TypedSpec rootContextDate(
            boolean business) {
        return business ? root.business() : root.processing();
    }

    /** The spec a PLAIN (context-propagated) access to a milestoned
     * target would carry — the date splitter reserves the BASE join
     * identity for it, so an EXPLICIT date equal to the context shares
     * the propagated join and every other date mints its own head
     * (engine merge-by-identity;
     * testMilestoneDatePropogationThru*IsIndenpendent...). Null for
     * bitemporal targets (the pair's ordering rides other machinery)
     * and when the root context lacks the strategy's date. */
    @com.legend.base.Nullable TemporalSpec contextSpec(
            @com.legend.base.Nullable String targetClassFqn) {
        MilestoningStrategy strat = targetClassFqn == null ? null
                : temporalStrategy(targetClassFqn);
        if (strat != MilestoningStrategy.BUSINESS
                && strat != MilestoningStrategy.PROCESSING) {
            return null;
        }
        com.legend.compiler.spec.typed.TypedSpec d = root.dateFor(strat);
        return d == null ? null : new TemporalSpec(List.of(d), false, strat);
    }
    private final Map<String, TemporalSpec> specs;
    /** Query-body {@code let} bindings (name &rarr; bound value), shared
     * BY REFERENCE with the resolver — a variable-spelled milestoning date
     * ({@code let d = %2015-10-16; Product.all($d)}) resolves through it
     * (engine resolveMilestoningDateParams' inScopeVars arm, M:648-651). */
    private final Map<String, TypedSpec> letEnv;
    /** What is joined onto this scope's rows at its dates already, by prefix. */
    private final Set<Optional<String>> settled;

    TemporalFrame(ModelContext ctx, ClassSources sources,
            TemporalContext root, Map<String, TemporalSpec> specs) {
        this(ctx, sources, root, specs, Map.of());
    }

    TemporalFrame(ModelContext ctx, ClassSources sources,
            TemporalContext root, Map<String, TemporalSpec> specs,
            Map<String, TypedSpec> letEnv) {
        this(ctx, sources, root, root, specs, letEnv, Set.of());
    }

    private TemporalFrame(ModelContext ctx, ClassSources sources,
            TemporalContext root, TemporalContext own, Map<String, TemporalSpec> specs,
            Map<String, TypedSpec> letEnv, Set<Optional<String>> settled) {
        this.ctx = ctx;
        this.sources = sources;
        this.root = root;
        this.own = own;
        this.specs = specs;
        this.letEnv = letEnv;
        this.settled = settled;
    }

    /** The frame with the demand scan's chain-keyed specs attached. */
    TemporalFrame withSpecs(Map<String, TemporalSpec> byChain) {
        return new TemporalFrame(ctx, sources, root, own, byChain, letEnv, settled);
    }

    /** This frame, what is joined onto the rows under {@code prefixes} at its dates already. */
    TemporalFrame settling(Set<Optional<String>> prefixes) {
        Set<Optional<String>> all = new LinkedHashSet<>(settled);
        all.addAll(prefixes);
        return new TemporalFrame(ctx, sources, root, own, specs, letEnv, all);
    }

    /** This frame, what {@code widened} has joined onto {@code rows} at its dates already. */
    TemporalFrame settling(TypedSpec rows, TypedSpec widened) {
        Set<Optional<String>> added = joinedOnto(widened);
        added.removeAll(joinedOnto(rows));
        return settling(added);
    }

    Set<Optional<String>> settled() {
        return settled;
    }

    /** The dates of a query that has gone on over {@code hop} to the objects of a {@code classFqn}. */
    TemporalFrame goneOn(String hop, String classFqn) {
        TemporalFrame there = nestedFrame(classFqn, hop);
        return new TemporalFrame(ctx, sources, there.root, specs.containsKey(hop) ? there.own : own, there.specs, letEnv,
                settled);
    }

    /** The prefixes of what is joined onto {@code rows}. */
    static Set<Optional<String>> joinedOnto(TypedSpec rows) {
        Set<Optional<String>> out = new LinkedHashSet<>();
        joinedOnto(rows, out);
        return out;
    }

    private static void joinedOnto(TypedSpec rows, Set<Optional<String>> out) {
        switch (rows) {
            case TypedJoin j -> {
                out.add(j.prefix());
                joinedOnto(j.left(), out);
            }
            case TypedJoinSlot slot -> joinedOnto(slot.source(), out);
            case com.legend.compiler.spec.typed.TypedNavigate step -> joinedOnto(step.source(), out);
            default -> rows.children().stream().filter(c -> Type.relationSchema(c.info().type()) != null)
                    .forEach(c -> joinedOnto(c, out));
        }
    }

    /**
     * ROOT context derivation per the {@code all(...)} arity — the engine's
     * {@code getMilestoningContextForAll} (M:830-844): 0 dates = none
     * (sweep = allVersions); 1 date + temporal strategy = POINT; 2 dates =
     * bitemporal both-slots, else RANGE (the {@code getAll(C, start, end)}
     * / {@code allVersionsInRange} spellings). Dates normalize through the
     * let env and context reads first.
     */
    static TemporalFrame rootFrame(ModelContext ctx, ClassSources sources,
            Map<String, TypedSpec> letEnv, List<TypedSpec> dates,
            boolean versionSweep, String classFqn) {
        TemporalFrame seed = new TemporalFrame(ctx, sources,
                TemporalContext.NONE, Map.of(), letEnv);
        List<TypedSpec> nd = seed.normalizeContextDates(dates);
        MilestoningStrategy strat = seed.temporalStrategy(classFqn);
        TemporalContext rc = TemporalContext.NONE;
        if (versionSweep) {
            rc = nd.size() == 2
                    ? TemporalContext.range(strat, nd.get(0), nd.get(1))
                    : TemporalContext.NONE;
        } else if (nd.size() == 2 && strat == MilestoningStrategy.BITEMPORAL) {
            rc = TemporalContext.bitemporal(nd.get(0), nd.get(1));
        } else if (nd.size() == 2) {
            rc = TemporalContext.range(strat, nd.get(0), nd.get(1));
        } else if (nd.size() == 1 && strat != null) {
            rc = TemporalContext.single(strat, nd.get(0));
        }
        return new TemporalFrame(ctx, sources, rc, Map.of(), letEnv);
    }

    /** The frame of a scope that hangs off a hop (an exists' or a filter's cursor, a fetched object): the dates its
     * tables take are its query's, and what the hops further in state is keyed from there. */
    TemporalFrame nestedFrame(String hopClassFqn, String chainPrefix) {
        TemporalFrame nested = new TemporalFrame(ctx, sources, behind(chainPrefix, hopClassFqn),
                contextAt(chainPrefix, hopClassFqn, handedDown(chainPrefix)), Map.of(), letEnv, Set.of());
        Map<String, TemporalSpec> local = new LinkedHashMap<>();
        specs.forEach((chain, spec) -> {
            if (chain.startsWith(chainPrefix + ".")) {
                // $this.businessDate inside the hop's qualifier is the hop's own date
                local.put(chain.substring(chainPrefix.length() + 1), new TemporalSpec(
                        nested.normalizeContextDates(spec.dates()), spec.sweep(), spec.dimension()));
            }
        });
        return nested.withSpecs(local);
    }

    /** The dates in force at the hop {@code chain}, whatever they date: those it states, else those of the nearest hop
     * above it that states any, else the query's. A class takes its own of them ({@link TemporalContext#of}). */
    private TemporalContext inForceAt(String chain) {
        return inForce(specs.get(chain), handedDown(chain));
    }

    /** The dates in force at the objects {@code of}, by the same rule. */
    private TemporalContext inForceAt(TypedSpec of) {
        if (of instanceof com.legend.compiler.spec.typed.TypedMap m && m.mapper().body().size() == 1) {
            return inForceAt(Questions.applied(m.mapper(), m.source()));
        }
        TypedSpec from = Questions.stepFrom(of);
        if (from == null && of.anyNode(n -> n instanceof TypedGetAll
                || n instanceof TypedMilestonedAccess dated && !dated.dates().isEmpty())) {
            throw new NotImplementedException(CatalogFeature.DATED_NAVIGATION, "the date of an object that no path from"
                    + " a row leads to is not supported yet");
        }
        TemporalContext above = from == null ? root : inForceAt(from);
        return of instanceof TypedMilestonedAccess ma ? inForce(statedBy(ma), above) : above;
    }

    private static TemporalContext inForce(@com.legend.base.Nullable TemporalSpec stated, TemporalContext above) {
        if (stated == null || stated.dates().isEmpty() || stated.dimension() == null) {
            return above;
        }
        if (stated.dates().size() == 2) {
            return stated.dimension() == MilestoningStrategy.BITEMPORAL && !stated.sweep()
                    ? TemporalContext.bitemporal(stated.dates().get(0), stated.dates().get(1))
                    : TemporalContext.range(stated.dimension(), stated.dates().get(0), stated.dates().get(1));
        }
        return stated.dimension() == MilestoningStrategy.PROCESSING
                ? new TemporalContext(stated.dates().get(0), above.business(), null, null, null)
                : new TemporalContext(above.processing(), stated.dates().get(0), null, null, null);
    }

    /** The dates the hop {@code chain} has from above it. */
    TemporalContext handedDown(String chain) {
        int up = chain.lastIndexOf('.');
        return up < 0 ? root : inForceAt(chain.substring(0, up));
    }

    /** The dates of the tables joined behind the hop {@code chain}: the hop's own, or the query's where it goes to a
     * class without dates or to every version of one. */
    TemporalContext behind(String chain, String classFqn) {
        TemporalSpec stated = specs.get(chain);
        MilestoningStrategy strategy = temporalStrategy(classFqn);
        return strategy == null || stated != null && stated.dates().isEmpty() ? root : inForceAt(chain).of(strategy);
    }

    /** The dates of the tables an object embedded in another at {@code chain} reads: its own, or those of the object it is
     * in ({@code tables}) where its class has none, or every version of it is read. */
    TemporalContext embeddedTables(String chain, String classFqn, TemporalContext tables) {
        TemporalSpec stated = specs.get(chain);
        return temporalStrategy(classFqn) == null || stated != null && stated.dates().isEmpty() ? tables
                : behind(chain, classFqn);
    }

    /** The dates of a table the hop {@code chain} goes through before its target: those it states, else its owner's. */
    TemporalContext onTheWay(String chain, String classFqn, TemporalContext owner) {
        TemporalSpec stated = specs.get(chain);
        if (stated == null || temporalStrategy(classFqn) == null) {
            return owner;
        }
        TemporalContext dates = stated.dates().isEmpty() || stated.sweep() ? TemporalContext.NONE : inForceAt(chain);
        if (dates.isEmpty() || dates.isRange()) {
            throw new NotImplementedException("navigation '" + chain + "' to several versions, through a table of its own: "
                    + "not supported yet");
        }
        return dates;
    }

    TemporalContext root() {
        return root;
    }

    /** The dates of the object this scope hangs off: none where its class has none, or every version of it is read. */
    TemporalContext own() {
        return own;
    }

    /** This frame for an object that a computed property answers: legend-engine's fetch gives its lists whole. */
    TemporalFrame ofComputedObject() {
        return new TemporalFrame(ctx, sources, root, TemporalContext.NONE, specs, letEnv, settled);
    }

    @com.legend.base.Nullable TemporalSpec spec(String chainKey) {
        return specs.get(chainKey);
    }

    boolean hasSpecs() {
        return !specs.isEmpty();
    }

    /**
     * Temporal fetch {@code Class.all(%date)}: filter the materialized
     * pipeline by the main table's milestoning columns for the CLASS's
     * temporal dimension (engine {@code milestoningCanSupportTemporalStrategy}
     * — a processing-temporal class on a bi-temporal table must filter the
     * PROCESSING columns, never whichever block happens to be declared
     * first). Range form {@code from <= d AND thru > d} flips to
     * {@code from < d AND thru >= d} under the block's inclusivity flag;
     * {@code %latest} selects {@code thru = INFINITY_DATE}, which the
     * engine REQUIRES the table to declare (milestoning.pure
     * getInfinityDate assert) — never a hardcoded constant.
     */
    /**
     * Stamp a pipe by its ROOT TABLE's OWN milestoning blocks against the
     * context — one filter per dimension the table supports AND the
     * context carries (engine applyMilestoningFilters: the table's own
     * milestoning meets the ambient date; cross-dimension = no filter).
     * The one rule for PHYSICAL join targets and chained-PM mid tables.
     */
    TypedSpec stampByOwnBlocks(TypedSpec pipe, TemporalContext c,
            String label) {
        if (c.isEmpty()) {
            return pipe;
        }
        TypedSpec out = pipe;
        for (MilestoningStrategy dim : List.of(MilestoningStrategy.PROCESSING,
                MilestoningStrategy.BUSINESS)) {
            if (!tableHasBlock(out, dim)) {
                continue;
            }
            TypedSpec dimDate = c.dateFor(dim);
            if (c.rangeAppliesTo(dim)) {
                out = rangeScanPipe(out,
                        java.util.Objects.requireNonNull(c.rangeStart(), "c.rangeStart()"),
                        java.util.Objects.requireNonNull(c.rangeEnd(), "c.rangeEnd()"), dim);
            } else if (dimDate != null) {
                // an OUTER-ROW context date ($o.orderDate) cannot stamp
                // in-pipe (the read is out of scope) — the DEFERRED
                // sub-window on the head's join ON covers these targets
                // (stampForClassOrDefer registered it); skipping here is
                // the same window, not a dropped filter
                // OUTER-ROW reads (own-column, nav-read, or wrapped —
                // adjust($o...)) cannot stamp in-pipe; the join-ON
                // composition owns their window (#32)
                if (singleVarChain(dimDate) != null) {
                    requireOneDate(out, dim);
                    continue;
                }
                out = milestonedPipeByStrategy(out, dimDate, dim, label);
            }
        }
        return out;
    }

    /**
     * Stamp a hop TARGET pipeline by its CLASS's temporality against the
     * context: bi-temporal takes both dimensions (a partial pair is loud —
     * the engine compile-rejects), single-dimension takes its own date or
     * range, cross-dimension takes nothing.
     */
    TypedSpec stampForClass(TypedSpec pipe, TemporalContext c,
            String classFqn) {
        MilestoningStrategy strat = temporalStrategy(classFqn);
        if (c.isEmpty() || strat == null) {
            return pipe;
        }
        if (strat == MilestoningStrategy.BITEMPORAL) {
            if (c.processing() != null && c.business() != null) {
                return milestonedPipeByStrategy(
                        milestonedPipeByStrategy(pipe, c.processing(),
                                MilestoningStrategy.PROCESSING, classFqn),
                        c.business(), MilestoningStrategy.BUSINESS, classFqn);
            }
            if (c.processing() != null || c.business() != null) {
                throw new MappingResolutionException("navigation to"
                        + " bi-temporal class '" + classFqn + "' requires"
                        + " processing and business dates", classFqn);
            }
            return pipe;
        }
        if (c.rangeAppliesTo(strat)) {
            return rangeMilestonedPipe(pipe,
                    java.util.Objects.requireNonNull(c.rangeStart(), "c.rangeStart()"),
                    java.util.Objects.requireNonNull(c.rangeEnd(), "c.rangeEnd()"),
                    classFqn);
        }
        TypedSpec d = c.dateFor(strat);
        return d == null ? pipe
                : milestonedPipeByStrategy(pipe, d, strat, classFqn);
    }

    /** OUTER-dated PROPAGATED sub-hops: subChain -> [fromCol, thruCol,
     * inclusive] — {@link #stampForClassOrDefer} DEFERS (an in-pipe stamp
     * would read the outer date var out of scope) and the head's join-ON
     * composition consumes ({@link #withDeferredOuterSubWindows}, both
     * routes; idempotent). Per-resolution frame lifecycle. */
    private final Map<String, String[]> deferredOuterSubWindows =
            new java.util.LinkedHashMap<>();
    /** The deferred entry's raw DATE EXPRESSION (same keys) — the window
     * composition re-applies its wrappers (adjust etc.) over the outer
     * column read (#32 part 2). */
    private final Map<String, TypedSpec> deferredOuterSubDates =
            new java.util.LinkedHashMap<>();
    /** Heads whose outer-dated window RODE THE JOIN ON (the
     * applyJoinTemporalFilters composition) — the frame-WHERE channel
     * ({@link #applyOuterNavDateFilters}) must skip them: a WHERE copy
     * of the same window kills the LEFT semantics (W40: the id=1
     * NULL-classification row must survive). */
    private final java.util.Set<String> onWindowedHeads =
            new java.util.LinkedHashSet<>();

    /**
     * {@link #stampForClass} EXCEPT when the context's single-dimension
     * date is an OUTER-ROW read ({@code $o.orderDate} inherited through
     * the head's spec): stamping in-pipe would embed an out-of-scope
     * read — DEFER; the head's join-ON windows the sub's prefixed
     * columns against the outer date (engine: the depth-2 hop's ON reads
     * "root".orderDate too). Underivable shapes fall back to the stamp
     * (its loud wall beats a silent version fan).
     */
    TypedSpec stampForClassOrDefer(TypedSpec pipe, TemporalContext c,
            String classFqn, String chain) {
        MilestoningStrategy strat = temporalStrategy(classFqn);
        TypedSpec stratDate = strat == null ? null : c.dateFor(strat);
        if (strat != null && strat != MilestoningStrategy.BITEMPORAL && !c.isEmpty()
                && !c.rangeAppliesTo(strat) && chain != null && stratDate != null
                && outerRead(stratDate) != null
                && deferWindow(chain, strat, pipe, stratDate)) {
            return pipe;
        }
        // BITEMPORAL: per-dimension — the LITERAL dimension stamps
        // in-pipe, the OUTER-read dimension defers ITS window
        if (strat == MilestoningStrategy.BITEMPORAL && !c.isEmpty() && chain != null
                && c.processing() != null && c.business() != null) {
            boolean pOuter = outerRead(c.processing()) != null;
            boolean bOuter = outerRead(c.business()) != null;
            if (pOuter || bOuter) {
                TypedSpec out = pipe;
                if (pOuter) {
                    if (!deferWindow(chain, MilestoningStrategy.PROCESSING, pipe,
                            c.processing())) {
                        return stampForClass(pipe, c, classFqn);
                    }
                } else {
                    out = milestonedPipeByStrategy(out, c.processing(),
                            MilestoningStrategy.PROCESSING, classFqn);
                }
                if (bOuter) {
                    if (!deferWindow(chain, MilestoningStrategy.BUSINESS, pipe,
                            c.business())) {
                        return stampForClass(pipe, c, classFqn);
                    }
                } else {
                    out = milestonedPipeByStrategy(out, c.business(),
                            MilestoningStrategy.BUSINESS, classFqn);
                }
                return out;
            }
        }
        return stampForClass(pipe, c, classFqn);
    }

    /** The property name of an outer-row date read ({@code $o.orderDate},
     * toOne-wrapped or bare) — or the COMPOSED column candidate of a
     * NAV-READ date ({@code $o.orderDetails.settlementDate} &rarr;
     * {@code orderDetails_settlementDate}, #32: the sunk navigate step
     * exposes it on the head's left row; a wrong candidate dies loud at
     * the window's column lookup, never silently). Null otherwise. */
    private @com.legend.base.Nullable String outerRead(TypedSpec d) {
        List<String> ch = singleVarChain(d);
        return ch == null ? null : String.join("_", ch);
    }

    /** The SINGLE var-rooted property chain inside a date expression —
     * the expr may WRAP the read (adjust($o.orderDetails.settlementDate,
     * -1, DAYS)); exactly one chain of 1-2 hops = the outer read, else
     * null (a two-chain date has no single window column). */
    static @com.legend.base.Nullable List<String> singleVarChain(TypedSpec d) {
        if (d == null) {
            return null;
        }
        List<List<String>> chains = new ArrayList<>();
        collectVarChains(unwrapToOne(d), chains);
        return chains.size() == 1 && chains.get(0).size() <= 2
                ? chains.get(0) : null;
    }

    private static void collectVarChains(TypedSpec n,
            List<List<String>> out) {
        TypedSpec n0 = unwrapToOne(n);
        List<String> path = new ArrayList<>();
        TypedSpec cur = n0;
        while (cur instanceof TypedPropertyAccess pa) {
            path.add(0, pa.property());
            cur = unwrapToOne(pa.source());
        }
        if (!path.isEmpty()
                && cur instanceof com.legend.compiler.spec.typed.TypedVariable) {
            out.add(path);
            return;
        }
        for (TypedSpec c : n0.children()) {
            collectVarChains(c, out);
        }
    }

    /** The spec date EXPRESSION with its inner outer-row read replaced
     * by {@code colRead} — wrappers (adjust etc.) survive, so the window
     * compares against the TRANSFORMED date (engine: dateadd on the
     * join ON). Null when the date IS the bare read (no wrapper). */
    private static @com.legend.base.Nullable TypedSpec wrapOuterDate(TypedSpec specDate,
            TypedSpec colRead) {
        TypedSpec d0 = unwrapToOne(specDate);
        if (d0 instanceof TypedPropertyAccess) {
            return null;
        }
        if (d0 instanceof TypedNativeCall c) {
            List<TypedSpec> args = new ArrayList<>();
            boolean changed = false;
            for (TypedSpec a : c.args()) {
                TypedSpec a0 = unwrapToOne(a);
                if (a0 instanceof TypedPropertyAccess
                        && singleVarChain(a0) != null) {
                    args.add(colRead);
                    changed = true;
                } else {
                    TypedSpec inner = wrapOuterDate(a, colRead);
                    args.add(inner == null ? a : inner);
                    changed |= inner != null;
                }
            }
            return changed ? c.withChildren(args)
                    : null;
        }
        return null;
    }

    /** Register the deferred window for one dimension; false when the
     * sub table's block is underivable (caller keeps the loud stamp). */
    private boolean deferWindow(String chain, MilestoningStrategy strat, TypedSpec pipe,
            TypedSpec date) {
        requireOneDate(pipe, strat);
        var rt0 = rootTable(pipe);
        var ms0 = rt0 == null ? null
                : DatedReads.dates(ctx, rt0)
                        .orElse(null);
        String f0 = null;
        String t0 = null;
        boolean inc0 = false;
        if (strat == MilestoningStrategy.BUSINESS && ms0 != null
                && ms0.business() != null
                && ms0.business().snapshotDate() == null) {
            f0 = ms0.business().from();
            t0 = ms0.business().thru();
            inc0 = ms0.business().thruIsInclusive();
        } else if (strat == MilestoningStrategy.PROCESSING && ms0 != null
                && ms0.processing() != null
                && ms0.processing().snapshotDate() == null) {
            f0 = ms0.processing().in();
            t0 = ms0.processing().out();
            inc0 = ms0.processing().outIsInclusive();
        }
        if (f0 == null || t0 == null) {
            return false;
        }
        deferredOuterSubWindows.put(chain + "#" + strat,
                new String[]{f0, t0, String.valueOf(inc0),
                        outerRead(date) == null ? "" : outerRead(date)});
        deferredOuterSubDates.put(chain + "#" + strat, date);
        return true;
    }

    /** AND the DEFERRED sub-hop windows for {@code chainHead} onto the
     * head's join condition: each deferred outer-dated sub-hop's prefixed
     * milestone columns window against the SAME outer date (idempotent —
     * entries stay for sibling head identities). */
    /** FLATTEN rung (#81): deferred outer-dated SUB-hops leave the head
     * composite and join as TOP-LEVEL siblings — the engine's flat shape
     * (testBusinessDateMilestoning.pure:598). Composing the sub window
     * into the HEAD's ON is row-wrong: a present-but-failing sub row must
     * null ONLY the sub columns (LEFT sibling does that), never kill the
     * head match. Returns null when a sub-join is not liftable off the
     * composite's spine (caller falls back to guarded composition). */
    private @com.legend.base.Nullable TypedSpec hoistDeferredOuterSubJoins(TypedJoin j,
            TypedSpec processedLeft, String chainHead, String outerCol,
            String navClass) {
        Type.RelationType rRow = Type.requireRelationSchema(j.right().info().type());
        Map<String, List<String[]>> byPfx = new LinkedHashMap<>();
        Map<String, List<String>> byPfxKeys = new LinkedHashMap<>();
        for (var de : deferredOuterSubWindows.entrySet()) {
            if (!de.getKey().startsWith(chainHead + ".")) {
                continue;
            }
            String subProp = de.getKey().substring(chainHead.length() + 1);
            if (subProp.indexOf('#') >= 0) {
                subProp = subProp.substring(0, subProp.indexOf('#'));
            }
            String[] w = de.getValue();
            String pfx = null;
            for (String cand : new String[]{subProp + "_", subProp + "_nav_"}) {
                final String probe = cand + w[0];
                if (rRow.columns().stream()
                        .anyMatch(x -> x.name().equalsIgnoreCase(probe))) {
                    pfx = cand;
                    break;
                }
            }
            if (pfx == null) {
                return null;
            }
            byPfx.computeIfAbsent(pfx, k -> new ArrayList<>()).add(w);
            byPfxKeys.computeIfAbsent(pfx, k -> new ArrayList<>())
                    .add(de.getKey());
        }
        if (byPfx.isEmpty()) {
            return null;
        }
        // detach each sub-join off the composite spine (joins above it
        // would need a column-subtraction rebuild — not liftable yet)
        TypedSpec stripped = j.right();
        List<TypedJoin> subJoins = new ArrayList<>();
        for (String pfx : byPfx.keySet()) {
            TypedJoin[] found = new TypedJoin[1];
            stripped = detachSpineJoin(stripped, pfx, found);
            if (stripped == null) {
                return null;
            }
            subJoins.add(found[0]);
        }
        // the head join's prefix renames its right side, so the composed
        // read names are <headPfx><subPfx><col> — the sibling reproduces
        // them with the composed prefix and re-points the sub condition's
        // head-side reads under the head prefix
        String headPfx = j.prefix().orElse("");
        List<String> pfxs = new ArrayList<>(byPfx.keySet());
        Type.RelationType origRow = Type.requireRelationSchema(j.info().type());
        List<Type.Column> headCols = new ArrayList<>();
        for (Type.Column c : origRow.columns()) {
            boolean subCol = pfxs.stream()
                    .anyMatch(p -> c.name().startsWith(headPfx + p));
            if (!subCol) {
                headCols.add(c);
            }
        }
        TemporalSpec headSpec = specs.get(chainHead);
        TypedSpec headDate = headSpec != null && headSpec.dates().size() == 1
                ? headSpec.dates().get(0) : null;
        TypedSpec out = new TypedJoin(processedLeft, stripped, j.kind(),
                outerDatedCond(j.condition(), j.left(), stripped, navClass,
                        outerCol, headDate),
                j.prefix(), j.frameName(),
                new ExprType(Type.relation(new Type.RelationType(headCols)),
                        Multiplicity.Bounded.ONE),
                j.userCondition() /* rebuild */);
        for (int i = 0; i < pfxs.size(); i++) {
            String pfx = pfxs.get(i);
            TypedJoin sj = subJoins.get(i);
            // head-side reads of the sub condition re-point under the head
            // prefix (they read composite-row names the head join renamed);
            // the target side is the raw sub pipe, names unchanged
            TypedLambda c = sj.condition();
            if (!headPfx.isEmpty()) {
                String sv = c.parameters().get(0);
                ExprType lInfo = new ExprType(
                        Type.requireRelationSchema(out.info().type()),
                        Multiplicity.Bounded.ONE);
                List<TypedSpec> body = new ArrayList<>();
                for (TypedSpec b : c.body()) {
                    body.add(Pipelines.prefixColumns(b, sv, headPfx,
                            v -> new TypedVariable(sv, lInfo)));
                }
                c = new TypedLambda(c.parameters(), body, c.info());
            }
            var ws = java.util.Objects.requireNonNull(
                    byPfx.get(pfx));
            for (int k = 0; k < ws.size(); k++) {
                String[] w = ws.get(k);
                String entryOuter = w.length > 3 && !w[3].isEmpty()
                        ? w[3] : outerCol;
                c = outerDatedWindowCond(c, out, sj.right(), w[0], w[1],
                        Boolean.parseBoolean(w[2]), entryOuter, navClass,
                        /*nullTolerant*/ false, deferredOuterSubDates.get(
                                java.util.Objects.requireNonNull(byPfxKeys.get(pfx)).get(k)));
            }
            Type.RelationType prev = Type.requireRelationSchema(out.info().type());
            List<Type.Column> cols = new ArrayList<>(prev.columns());
            for (Type.Column sc : (Type.requireRelationSchema(sj.right().info().type())).columns()) {
                String nm = headPfx + pfx + sc.name();
                Type.Column oc = origRow.columns().stream()
                        .filter(x -> x.name().equalsIgnoreCase(nm))
                        .findFirst().orElse(null);
                cols.add(oc != null ? oc
                        : new Type.Column(nm, sc.type(), sc.multiplicity()));
            }
            out = new TypedJoin(out, sj.right(), sj.kind(), c,
                    java.util.Optional.of(headPfx + pfx), sj.frameName(),
                    new ExprType(Type.relation(new Type.RelationType(cols)),
                            Multiplicity.Bounded.ONE),
                sj.userCondition() /* rebuild */);
        }
        return out;
    }

    /** The composite minus the spine join carrying {@code pfx} (returned
     * through {@code found}); filters above it rebuild, a JOIN above it
     * returns null (that shape needs column subtraction — fallback). */
    private static @com.legend.base.Nullable TypedSpec detachSpineJoin(TypedSpec pipe, String pfx,
            TypedJoin[] found) {
        if (pipe instanceof TypedJoin sj) {
            if (sj.prefix().isPresent() && sj.prefix().orElseThrow().equals(pfx)) {
                found[0] = sj;
                return sj.left();
            }
            return null;
        }
        if (pipe instanceof TypedFilter f) {
            TypedSpec src = detachSpineJoin(f.source(), pfx, found);
            return src == null ? null
                    : new TypedFilter(src, f.predicate(), src.info(),
                            f.stamp());
        }
        return null;
    }

    TypedLambda withDeferredOuterSubWindows(TypedLambda cond, TypedSpec left,
            TypedSpec right, String chainHead, String outerCol,
            String navClass) {
        for (var de : deferredOuterSubWindows.entrySet()) {
            if (!de.getKey().startsWith(chainHead + ".")) {
                continue;
            }
            String subProp = de.getKey().substring(chainHead.length() + 1);
            // per-dimension entries key '<chain>#<strategy>' (bitemp split)
            if (subProp.indexOf('#') >= 0) {
                subProp = subProp.substring(0, subProp.indexOf('#'));
            }
            String[] w = de.getValue();
            // the entry's own outer column (a bitemp dimension's date can
            // differ from the head's) wins over the head's odc
            String entryOuter = w.length > 3 && !w[3].isEmpty() ? w[3] : outerCol;
            Type.RelationType rRow = Type.requireRelationSchema(right.info().type());
            String pfx = null;
            for (String cand : new String[]{subProp + "_", subProp + "_nav_"}) {
                final String probe = cand + w[0];
                if (rRow.columns().stream()
                        .anyMatch(x -> x.name().equalsIgnoreCase(probe))) {
                    pfx = cand;
                    break;
                }
            }
            if (pfx == null) {
                throw new com.legend.error.NotImplementedException(
                        "outer-dated propagated sub-hop '" + de.getKey()
                        + "': its milestone columns are not on the head's"
                        + " join target row — the deferred window cannot"
                        + " compose (would fan versions silently)");
            }
            cond = outerDatedWindowCond(cond, left, right, pfx + w[0],
                    pfx + w[1], Boolean.parseBoolean(w[2]), entryOuter,
                    navClass, /*nullTolerant*/ true,
                    deferredOuterSubDates.get(de.getKey()));
        }
        return cond;
    }

    /** {@code rows}, those of the versions that {@code g} fetches: every one, its range of dates, each of its dates, or the
     *  one in force at them. One that asks for none of these is of a class that keeps no dates, or of rows that were read at
     *  their dates before ({@link TypedGetAll#atItsDates}, {@link QuestionPlanner}). */
    TypedSpec fetched(TypedSpec rows, TypedGetAll g) {
        List<TypedSpec> dates = g.milestoning();
        if (dates.isEmpty()) {
            MilestoningStrategy strategy = temporalStrategy(g.classFqn());
            if (strategy == null || !g.versionSweep()) {
                return rows;
            }
            // every version of a class with a business date alone: every period known now
            return strategy == MilestoningStrategy.BUSINESS ? settled(rows, strategy, g.classFqn())
                    : DatedReads.everyVersion(ctx, rows);
        }
        if (g.forEachDate()) {
            return forEachDatePipe(rows, dates.get(0), g.classFqn());
        }
        if (dates.size() == 1) {
            return milestonedPipe(rows, dates.get(0), g.classFqn());
        }
        // two dates: the processing and the business one of a class with both, else a range
        return !g.versionSweep() && temporalStrategy(g.classFqn()) == MilestoningStrategy.BITEMPORAL
                ? milestonedPipeByStrategy(
                        milestonedPipeByStrategy(rows, dates.get(0), MilestoningStrategy.PROCESSING, g.classFqn()),
                        dates.get(1), MilestoningStrategy.BUSINESS, g.classFqn())
                : rangeMilestonedPipe(rows, dates.get(0), dates.get(1), g.classFqn());
    }

    TypedSpec milestonedPipe(TypedSpec pipe, TypedSpec date, String classFqn) {
        MilestoningStrategy strategy = temporalStrategy(classFqn);
        if (strategy == null) {
            throw new MappingResolutionException("milestoned fetch of '" + classFqn
                    + "': the class declares no temporal stereotype", classFqn);
        }
        return milestonedPipeByStrategy(pipe, date, strategy, classFqn);
    }

    /**
     * The temporal point filter for a pipeline whose ROOT TABLE carries a
     * milestoning block for {@code strategy} — shared by class fetches
     * (strategy from the class stereotype) and PHYSICAL join targets
     * (strategy from the QUERY's temporal context: the engine filters
     * EVERY milestoned table alias in the generated query).
     */
    /** The PARENT COLUMN a spec's single date reads ({@code
     * $o.orderDate->toOne()} &rarr; {@code orderDate}'s physical column
     * via the parent binding) — null when the spec is absent, multi-date,
     * sweep, or not an outer-row read. */
    private @com.legend.base.Nullable String outerColumnDate(
            @com.legend.base.Nullable TemporalSpec spec, ClassSource cs) {
        if (spec == null || spec.sweep() || spec.dates().size() != 1) {
            return null;
        }
        return outerReadColumn(spec.dates().get(0), cs);
    }

    /** Join-walk overload: the NAV-READ date arm probes the JOIN's actual
     * left row (materialized — the ClassSource row still holds raw
     * slots), so a date living on an already-joined row resolves to its
     * composed column and rides the ordinary outer-date calculus. */
    private @com.legend.base.Nullable String outerColumnDate(
            @com.legend.base.Nullable TemporalSpec spec, ClassSource cs,
            Type.RelationType leftRow) {
        String own = outerColumnDate(spec, cs);
        if (own != null || spec == null || spec.sweep()
                || spec.dates().size() != 1) {
            return own;
        }
        List<String> ch = singleVarChain(spec.dates().get(0));
        if (ch != null && ch.size() == 2) {
            for (String cand : new String[]{
                    cs.composedPrefix() + ch.get(0) + "_" + ch.get(1),
                    cs.composedPrefix() + ch.get(0) + "_nav_" + ch.get(1)}) {
                if (leftRow.columns().stream()
                        .anyMatch(c -> c.name().equalsIgnoreCase(cand))) {
                    return cand;
                }
            }
            if (System.getenv("LEGEND_LITE_NAVDATE_TRACE") != null) {
                System.err.println("[navdate] left row lacks composed column "
                        + String.join(".", ch) + ": "
                        + leftRow.columns().stream()
                                .map(Type.Column::name).toList());
            }
        }
        return null;
    }

    /** [processing, business] dates in force at a bi-temporal hop, null where one is missing: an owner without dates
     * hands none down, and only the two the hop states serve it. */
    private @com.legend.base.Nullable List<TypedSpec> biTemporalDatesFor(String head, ClassSource parent) {
        TemporalSpec stated = specs.get(head);
        if (temporalStrategy(parent.classFqn()) == null && (stated == null || stated.dates().size() != 2)) {
            return null;
        }
        TemporalContext own = inForceAt(head).of(MilestoningStrategy.BITEMPORAL);
        return own.processing() == null || own.business() == null ? null : List.of(own.processing(), own.business());
    }

    /** BITEMPORAL outer-dated compose: BOTH dimension windows AND into the
     * join condition, each date an outer-col read or a literal (engine
     * testBiTemporalDateMilestoning:279; mixed variants :276-277). Null
     * when the head is not bitemporal-with-an-outer-date. */
    @com.legend.base.Nullable TypedLambda outerBiDatedJoinCond(TypedLambda cond, TypedSpec left,
            TypedSpec right, ClassSource parent, ClassSource target,
            String head) {
        if (temporalStrategy(target.classFqn()) != MilestoningStrategy.BITEMPORAL) {
            return null;
        }
        // dates a hop above states are no columns of this owner: their windows wait for that hop's join
        List<TypedSpec> dates = specs.containsKey(head) || !head.contains(".") ? biTemporalDatesFor(head, parent) : null;
        if (dates == null) {
            return null;
        }
        String pCol = outerReadColumn(dates.get(0), parent);
        String bCol = outerReadColumn(dates.get(1), parent);
        if (pCol == null && bCol == null) {
            return null;   // both literal: the stamped path serves it
        }
        requireOneDate(right, MilestoningStrategy.BITEMPORAL);
        TypedTableReference rt = rootTable(right);
        var ms = rt == null ? null
                : DatedReads.dates(ctx, rt).orElse(null);
        // a dataset's rows are at their processing date already: one for all of them, whatever each asks of its business
        boolean known = ms != null && ms.batches() != null;
        if (known && pCol != null) {
            throw DatedReads.manyDates(java.util.Objects.requireNonNull(rt));
        }
        if (ms == null || !known && ms.processing() == null || ms.business() == null
                || !known && java.util.Objects.requireNonNull(ms.processing()).snapshotDate() != null
                || ms.business().snapshotDate() != null) {
            throw new com.legend.error.NotImplementedException(
                    "outer-row bitemporal date: target table "
                    + (rt == null ? "?" : "'" + rt.table() + "'")
                    + " lacks plain processing+business blocks");
        }
        String sv = cond.parameters().get(0);
        String tv = cond.parameters().get(1);
        Type.RelationType lRow = Type.requireRelationSchema(left.info().type());
        Type.RelationType rRow = Type.requireRelationSchema(right.info().type());
        java.util.function.BiFunction<String, String, TypedSpec> col =
                (var vn, var name) -> {
                    Type.RelationType row = vn.equals(sv) ? lRow : rRow;
                    Type.Column c = row.columns().stream()
                            .filter(x -> x.name().equalsIgnoreCase(name))
                            .findFirst().orElseThrow(() ->
                                    new MappingResolutionException(
                                            "bitemporal window column '" + name
                                            + "' is not on the join row",
                                            target.classFqn()));
                    return new TypedPropertyAccess(new com.legend.compiler
                            .spec.typed.TypedVariable(vn, new ExprType(row,
                                    Multiplicity.Bounded.ONE)),
                            c.name(), new ExprType(c.type(), Multiplicity.Bounded.ONE));
                };
        java.util.function.BiFunction<String, TypedSpec, TypedSpec> dexpr =
                (var outerCol, var literal) -> outerCol != null
                        ? col.apply(sv, outerCol) : unwrapToOne(literal);
        ExprType boolT = new ExprType(Type.Primitive.BOOLEAN,
                Multiplicity.Bounded.ONE);
        TypedSpec win = bCol == null && unwrapToOne(dates.get(1)) instanceof TypedCLatestDate
                ? withNoEnd(col.apply(tv, ms.business().thru()), ms.business().infinityDate(), java.util.Objects.requireNonNull(rt),
                        target.classFqn(), boolT)
                : windowPair(col.apply(tv, ms.business().from()), col.apply(tv, ms.business().thru()), dexpr.apply(bCol,
                        dates.get(1)), ms.business().thruIsInclusive(), boolT);
        var processing = known ? null : ms.processing();
        if (processing != null) {
            win = cmpCall("meta::pure::functions::boolean::and", pCol == null && unwrapToOne(dates.get(0))
                    instanceof TypedCLatestDate ? withNoEnd(col.apply(tv, processing.out()), processing.infinityDate(),
                            java.util.Objects.requireNonNull(rt), target.classFqn(), boolT) : windowPair(col.apply(tv,
                                    processing.in()), col.apply(tv, processing.out()), dexpr.apply(pCol, dates.get(0)),
                                    processing.outIsInclusive(), boolT), win, boolT);
        }
        TypedSpec merged = cmpCall("meta::pure::functions::boolean::and",
                cond.body().get(cond.body().size() - 1), win, boolT);
        return new TypedLambda(cond.parameters(), List.of(merged),
                cond.info());
    }

    /** Window dates print through the engine's LEGACY channel (uppercase
     * dateadd units — {@code Pure.Lite.ADJUST_TEMPORAL} javadoc): every
     * adjust call inside the date expression swaps to the channel-marked
     * twin (same shape, same execution; only the golden spelling moves). */
    private TypedSpec stampTemporalAdjust(TypedSpec d) {
        TypedSpec r = d.mapChildren(this::stampTemporalAdjust);
        if (r instanceof TypedNativeCall c && "meta::pure::functions::date::adjust"
                .equals(c.callee().qualifiedName())) {
            var fns = ctx.findFunction(
                    com.legend.builtin.Pure.Lite.ADJUST_TEMPORAL);
            if (fns.size() == 1) {
                return new TypedNativeCall(fns.get(0), c.args(), c.info());
            }
        }
        return r;
    }

    /** {@code %latest}: the row whose end {@code thru} is the date its {@code table} writes for none. */
    private TypedSpec withNoEnd(TypedSpec thru, @com.legend.base.Nullable String infinity, TypedTableReference table,
            String classFqn, ExprType boolT) {
        if (infinity == null) {
            // engine: getInfinityDate asserts the declaration; a constant of ours would answer no rows for a table
            // milestoned with another
            throw new MappingResolutionException("%latest usage for temporal fetch of '" + classFqn + "' requires table '"
                    + table.table() + "' to specify a milestoning 'INFINITY_DATE'", classFqn);
        }
        // written both ways in the corpus, %9999-12-31 and 9999-12-31
        return cmpCall("meta::pure::functions::boolean::equal", thru, new TypedCDate(PureDateLiteral.parse(
                infinity.startsWith("%") ? infinity.substring(1) : infinity), new ExprType(Type.Primitive.DATE_TIME,
                        Multiplicity.Bounded.ONE)), boolT);
    }

    /** {@code from <= d AND thru > d} (inclusive flips the pair). */
    private TypedSpec windowPair(TypedSpec fromRead, TypedSpec thruRead,
            TypedSpec d, boolean inclusive, ExprType boolT) {
        return inclusive
                ? cmpCall("meta::pure::functions::boolean::and",
                        dateCmpCall("meta::pure::functions::boolean::lessThan",
                                fromRead, d, boolT),
                        dateCmpCall("meta::pure::functions::boolean::"
                                + "greaterThanEqual", thruRead, d, boolT),
                        boolT)
                : cmpCall("meta::pure::functions::boolean::and",
                        dateCmpCall("meta::pure::functions::boolean::"
                                + "lessThanEqual", fromRead, d, boolT),
                        dateCmpCall("meta::pure::functions::boolean::"
                                + "greaterThan", thruRead, d, boolT), boolT);
    }

    /** ONE date expression's source-row physical column ({@code
     * $o.orderDate->toOne()} &rarr; the parent binding's column), or null
     * when the date is not a direct outer-row read. */
    private @com.legend.base.Nullable String outerReadColumn(TypedSpec d, ClassSource cs) {
        d = unwrapToOne(d);
        // NAV-READ date (#32): $o.<hop1>.<leaf> — the date lives on a
        // JOINED row; usable when the parent's materialized row already
        // carries the composed column (the hop1 join was demanded), same
        // outer-date calculus from there (engine: the frame exposes the
        // date column and every window reads it)
        if (d instanceof TypedPropertyAccess pa2
                && unwrapToOne(pa2.source()) instanceof TypedPropertyAccess pb2
                && pb2.source() instanceof
                        com.legend.compiler.spec.typed.TypedVariable) {
            for (String cand : new String[]{
                    cs.composedPrefix() + pb2.property() + "_" + pa2.property(),
                    cs.composedPrefix() + pb2.property() + "_nav_" + pa2.property()}) {
                if (cs.rowType().columns().stream()
                        .anyMatch(c -> c.name().equalsIgnoreCase(cand))) {
                    return cand;
                }
            }
            if (System.getenv("LEGEND_LITE_NAVDATE_TRACE") != null) {
                System.err.println("[navdate] no composed column for "
                        + pb2.property() + "." + pa2.property() + " on row: "
                        + cs.rowType().columns().stream()
                                .map(Type.Column::name).toList());
            }
            return null;
        }
        if (!(d instanceof TypedPropertyAccess pa)
                || !(pa.source() instanceof
                        com.legend.compiler.spec.typed.TypedVariable)) {
            return null;
        }
        TypedSpec b = cs.bindings().get(pa.property());
        b = b == null ? null : unwrapToOne(b);
        if (b instanceof TypedPropertyAccess pb
                && pb.source() instanceof
                        com.legend.compiler.spec.typed.TypedVariable) {
            return pb.property();
        }
        // FOR-EACH-DATE: a generated-date hop arg reads THE DATES
        // COLUMN on the source row (the per-row calendar date IS the
        // hop's context — temporalDateProjectionQuery's qualified
        // chains pick the version live AT that date)
        if ((pa.property().equals("businessDate")
                        || pa.property().equals("processingDate"))
                && b == null && forEachDateColumn != null) {
            return forEachDateColumn;
        }
        // VERSION SWEEP: a GENERATED-date hop arg ($this.businessDate
        // under allVersions/allVersionsInRange — the root context has no
        // point date, or normalizeContextDate would have replaced the
        // read) means each version row's OWN validity start — the
        // engine's golden joins on parent.from_z (testTemporalRangeQuery:
        // classificationTypeStr over allVersionsInRange).
        if ((pa.property().equals("businessDate")
                        || pa.property().equals("processingDate"))
                && b == null
                && root.dateFor(temporalStrategy(cs.classFqn())) == null) {
            TypedTableReference rt = rootTable(cs.pipeline());
            var ms = rt == null ? null
                    : DatedReads.dates(ctx, rt)
                            .orElse(null);
            if (pa.property().equals("businessDate") && ms != null
                    && ms.business() != null
                    && ms.business().snapshotDate() == null) {
                return ms.business().from();
            }
            if (pa.property().equals("processingDate") && ms != null
                    && ms.processing() != null
                    && ms.processing().snapshotDate() == null) {
                return ms.processing().in();
            }
        }
        return null;
    }

    /** The chain-spec date's SOURCE-ROW physical column for {@code head},
     * or null when the spec is absent / not an outer-row read — the
     * callers' switch between pipe-stamping and join-composition. */
    @com.legend.base.Nullable String outerDateColumn(String head, ClassSource parent) {
        return outerColumnDate(specs.get(head), parent);
    }

    /** FORM-2 outer date: {@code $o.<nav>.<leaf>->toOne()} — the date reads
     * a column of ANOTHER nav on the outer frame (engine golden
     * testBusinessDateMilestoning:569: window in the outer WHERE reading
     * orderdetailstable_0.settlementDate). Null when not that shape. */
    record OuterNavDate(String navHead, String leafColumn) {
    }

    @com.legend.base.Nullable OuterNavDate outerNavDate(String head, ClassSource cs) {
        TemporalSpec spec = specs.get(head);
        if (spec == null || spec.sweep() || spec.dates().size() != 1) {
            return null;
        }
        TypedSpec d = unwrapToOne(spec.dates().get(0));
        if (!(d instanceof TypedPropertyAccess leaf)
                || !(leaf.source() instanceof TypedPropertyAccess nav)
                || !(nav.source()
                        instanceof com.legend.compiler.spec.typed.TypedVariable)) {
            return null;
        }
        TypedSpec navB = cs.bindings().get(nav.property());
        if (navB == null) {
            return null;
        }
        var navSteps = Pipelines.navSteps(cs.pipeline());
        String alias = InnerDemand.navSlotAlias(navB, cs.rowVar(),
                navSteps.keySet());
        if (alias == null
                || !(java.util.Objects.requireNonNull(navSteps.get(alias)).target()
                        instanceof com.legend.compiler.spec.typed.TypedGetAll g)) {
            return null;
        }
        TypedSpec lb = sources.navTarget(cs, g.classFqn(), navSteps.get(alias), nav.property())
                .bindings().get(leaf.property());
        lb = lb == null ? null : unwrapToOne(lb);
        return lb instanceof TypedPropertyAccess pb
                && pb.source()
                        instanceof com.legend.compiler.spec.typed.TypedVariable
                ? new OuterNavDate(nav.property(), pb.property()) : null;
    }

    private static TypedSpec unwrapToOne(TypedSpec d) {
        return d instanceof com.legend.compiler.spec.typed.TypedNativeCall c
                && c.args().size() == 1
                && com.legend.builtin.Pure.isToOneCall(c.callee().qualifiedName())
                ? c.args().get(0) : d;
    }

    /** The TARGET class of a nav-slot head on the outer pipeline. */
    private @com.legend.base.Nullable String hopNavClass(String head, ClassSource cs) {
        TypedSpec b = cs.bindings().get(head);
        var navSteps = Pipelines.navSteps(cs.pipeline());
        String alias = b == null ? null
                : InnerDemand.navSlotAlias(b, cs.rowVar(), navSteps.keySet());
        return alias != null && java.util.Objects.requireNonNull(navSteps.get(alias)).target()
                instanceof com.legend.compiler.spec.typed.TypedGetAll g
                ? g.classFqn() : null;
    }

    /** The materialized prefix of a nav-slot head on the outer frame. */
    private @com.legend.base.Nullable String prefixOf(String head, ClassSource cs,
            Map<String, String> slotPrefixes) {
        TypedSpec b = cs.bindings().get(head);
        String alias = b == null ? null
                : InnerDemand.navSlotAlias(b, cs.rowVar(),
                        Pipelines.navSteps(cs.pipeline()).keySet());
        return alias == null ? null : slotPrefixes.get(alias);
    }

    /** Apply every head's form-2 window onto the JOINED outer frame:
     * {@code <hopPfx>from <= <navPfx>leaf AND <hopPfx>thru > <navPfx>leaf}
     * (inclusive flag flips per the table block). Identity when no head
     * carries an outer-nav date; LOUD when the frame lacks a needed
     * column — never a silently dropped window. */
    Pipelines.Materialized applyOuterNavDateFilters(ClassSource cs,
            Pipelines.Materialized m,
            Map<String, AssociationJoins.AssocJoin> joinsByChain) {
        TypedSpec out = applyOuterNavDateFilters(cs, m.pipeline(),
                joinsByChain, m.slotPrefixes());
        return out == m.pipeline() ? m
                : new Pipelines.Materialized(out, m.slotPrefixes(),
                        m.stripped());
    }

    private TypedSpec applyOuterNavDateFilters(ClassSource cs, TypedSpec frame,
            Map<String, AssociationJoins.AssocJoin> joinsByChain,
            Map<String, String> slotPrefixes) {
        TypedSpec out = frame;
        // Every spec'd head, whatever route materialized it (assoc join OR
        // nav slot) — a route not covered here would SILENTLY drop the
        // window, the one unshippable failure mode (loud below instead).
        for (String head : specs.keySet()) {
            OuterNavDate odn = outerNavDate(head, cs);
            if (odn == null) {
                continue;
            }
            // the join-ON channel already windowed this head — a WHERE
            // copy over the joined frame would drop the head's LEFT NULL
            // rows (W40: engine keeps [1|<null>]); the two channels are
            // EXCLUSIVE per head
            if (onWindowedHeads.contains(head)) {
                continue;
            }
            // SYNTHETIC identities (product#d0, the lifted-head suffix) key
            // the SPEC and their OWN join; bindings speak the REAL
            // property. NEVER fall back to another identity's join — the
            // window would bind to the wrong-dated frame (twoDatesOneChain).
            String real = SyntheticHeads.realHead(head);
            AssociationJoins.AssocJoin aj = joinsByChain.get(head);
            String hopClass = aj != null ? aj.target().classFqn()
                    : hopNavClass(real, cs);
            String hopPfx = aj != null ? aj.prefix()
                    : prefixOf(real, cs, slotPrefixes);
            if (hopClass == null || hopPfx == null) {
                throw new com.legend.error.NotImplementedException(
                        "outer-nav milestoning date: dated hop '" + head
                        + "' has no materialized join on the outer frame");
            }
            TypedSpec hopRows = aj != null ? aj.targetPipeline()
                    : sources.stepTarget(cs, hopClass, ClassSources.stepOf(cs, real)).pipeline();
            requireOneDate(hopRows, temporalStrategy(hopClass));
            TypedTableReference rt = rootTable(hopRows);
            var ms = rt == null ? null
                    : DatedReads.dates(ctx, rt)
                            .orElse(null);
            MilestoningStrategy strat = temporalStrategy(hopClass);
            String fromCol;
            String thruCol;
            boolean inclusive;
            if (strat == MilestoningStrategy.BUSINESS && ms != null
                    && ms.business() != null
                    && ms.business().snapshotDate() == null) {
                fromCol = ms.business().from();
                thruCol = ms.business().thru();
                inclusive = ms.business().thruIsInclusive();
            } else if (strat == MilestoningStrategy.PROCESSING && ms != null
                    && ms.processing() != null
                    && ms.processing().snapshotDate() == null) {
                fromCol = ms.processing().in();
                thruCol = ms.processing().out();
                inclusive = ms.processing().outIsInclusive();
            } else {
                throw new com.legend.error.NotImplementedException(
                        "outer-nav milestoning date over a "
                        + (strat == null ? "non-temporal" : strat)
                        + " target ('" + hopClass
                        + "') is not supported yet");
            }
            // read through the SAME materialization the demand produced:
            // an assoc-route join for the nav wins over the slot prefix —
            // a second read-side join would fan the rows out.
            AssociationJoins.AssocJoin navAj = joinsByChain.get(odn.navHead());
            String navPfx = navAj != null ? navAj.prefix()
                    : prefixOf(odn.navHead(), cs, slotPrefixes);
            if (navPfx == null) {
                throw new com.legend.error.NotImplementedException(
                        "outer-nav milestoning date: nav '" + odn.navHead()
                        + "' is not materialized on the outer frame");
            }
            Type.RelationType row = Type.requireRelationSchema(out.info().type());
            String rv = "_odw";
            java.util.function.Function<String, TypedSpec> read = name -> {
                Type.Column c = row.columns().stream()
                        .filter(x -> x.name().equalsIgnoreCase(name))
                        .findFirst().orElseThrow(() ->
                                new com.legend.error.NotImplementedException(
                                        "outer-nav milestoning window column '"
                                        + name + "' is not on the outer frame"));
                return new TypedPropertyAccess(new com.legend.compiler.spec
                        .typed.TypedVariable(rv, new ExprType(row,
                                Multiplicity.Bounded.ONE)),
                        c.name(), new ExprType(c.type(), c.multiplicity()));
            };
            TypedSpec dateRead = read.apply(navPfx + odn.leafColumn());
            ExprType boolT = new ExprType(Type.Primitive.BOOLEAN,
                    Multiplicity.Bounded.ONE);
            TypedSpec win = inclusive
                    ? cmpCall("meta::pure::functions::boolean::and",
                            dateCmpCall("meta::pure::functions::boolean::lessThan",
                                    read.apply(hopPfx + fromCol),
                                    dateRead, boolT),
                            dateCmpCall("meta::pure::functions::boolean::"
                                    + "greaterThanEqual",
                                    read.apply(hopPfx + thruCol),
                                    dateRead, boolT), boolT)
                    : cmpCall("meta::pure::functions::boolean::and",
                            dateCmpCall("meta::pure::functions::boolean::"
                                    + "lessThanEqual",
                                    read.apply(hopPfx + fromCol),
                                    dateRead, boolT),
                            dateCmpCall("meta::pure::functions::boolean::"
                                    + "greaterThan",
                                    read.apply(hopPfx + thruCol),
                                    dateRead, boolT), boolT);
            TypedLambda pred = new TypedLambda(List.of(rv), List.of(win),
                    new ExprType(new Type.FunctionType(
                            List.of(new Type.Param(row,
                                    Multiplicity.Bounded.ONE)),
                            new Type.Param(Type.Primitive.BOOLEAN,
                                    Multiplicity.Bounded.ONE)),
                            Multiplicity.Bounded.ONE));
            out = new com.legend.compiler.spec.typed.TypedFilter(out, pred,
                    out.info(), com.legend.compiler.spec.typed.TypedFilter.Stamp.NONE /* temporal window */);
        }
        return out;
    }

    /** {@code cond}, by which {@code rows}, {@code of}'s objects with what is joined to them, are joined to the hop
     * {@code chain}'s {@code target}, at the hop's date where that is read off an object another step leads to. */
    TypedLambda atAnotherStepsDate(TypedLambda cond, String chain, ClassSource of, TypedSpec rows, TypedSpec target,
            String targetClass) {
        if (outerDateColumn(chain, of) != null || outerNavDate(chain, of) == null) {
            return cond;
        }
        String date = outerColumnDate(specs.get(chain), of, Type.requireRelationSchema(rows.info().type()));
        if (date == null) {
            throw outOfReach(chain);
        }
        return outerDatedJoinCond(cond, rows, target, targetClass, date);
    }

    /** The join condition AND'd with the target's temporal window read
     * against the SOURCE row's date column (the outer-dated channel).
     * Plain single-date business/processing only — snapshot and
     * bi-temporal outer dates keep their walls. */
    TypedLambda outerDatedJoinCond(TypedLambda cond, TypedSpec left,
            TypedSpec right, String navClass, String outerCol) {
        return outerDatedCond(cond, left, right, navClass, outerCol);
    }

    private TypedLambda outerDatedCond(TypedLambda cond, TypedSpec left,
            TypedSpec right, String navClass, String outerCol) {
        return outerDatedCond(cond, left, right, navClass, outerCol, null);
    }

    private TypedLambda outerDatedCond(TypedLambda cond, TypedSpec left,
            TypedSpec right, String navClass, String outerCol,
            @com.legend.base.Nullable TypedSpec specDate) {
        MilestoningStrategy strat = temporalStrategy(navClass);
        requireOneDate(right, strat);
        TypedTableReference rt = rootTable(right);
        var ms = rt == null ? null
                : DatedReads.dates(ctx, rt).orElse(null);
        String fromCol;
        String thruCol;
        boolean inclusive;
        if (strat == MilestoningStrategy.BUSINESS && ms != null
                && ms.business() != null
                && ms.business().snapshotDate() == null) {
            fromCol = ms.business().from();
            thruCol = ms.business().thru();
            inclusive = ms.business().thruIsInclusive();
        } else if (strat == MilestoningStrategy.PROCESSING && ms != null
                && ms.processing() != null
                && ms.processing().snapshotDate() == null) {
            fromCol = ms.processing().in();
            thruCol = ms.processing().out();
            inclusive = ms.processing().outIsInclusive();
        } else {
            throw new com.legend.error.NotImplementedException(
                    "outer-row milestoning date over a "
                    + (strat == null ? "non-temporal" : strat)
                    + " target ('" + navClass + "') — only plain business/"
                    + "processing windows compose into the join yet");
        }
        if (fromCol == null || thruCol == null) {
            throw new com.legend.error.NotImplementedException(
                    "outer-row milestoning date: target table '"
                    + java.util.Objects.requireNonNull(rt).table() + "' has no FROM/THRU pair");
        }
        return outerDatedWindowCond(cond, left, right, fromCol, thruCol,
                inclusive, outerCol, navClass, false, specDate);
    }

    /** The window {@code r.<from> <= l.<outerCol> AND r.<thru> > l.<outerCol>}
     * ANDed onto {@code cond} — the column names are given VERBATIM (the
     * head passes raw table columns; a deferred SUB-hop passes its
     * composed prefixed spellings). */
    private TypedLambda outerDatedWindowCond(TypedLambda cond, TypedSpec left,
            TypedSpec right, String fromCol, String thruCol,
            boolean inclusive, String outerCol, String navClass,
            boolean nullTolerant) {
        return outerDatedWindowCond(cond, left, right, fromCol, thruCol,
                inclusive, outerCol, navClass, nullTolerant, null);
    }

    private TypedLambda outerDatedWindowCond(TypedLambda cond, TypedSpec left,
            TypedSpec right, String fromCol, String thruCol,
            boolean inclusive, String outerCol, String navClass,
            boolean nullTolerant, @com.legend.base.Nullable TypedSpec specDate) {
        String sv = cond.parameters().get(0);
        String tv = cond.parameters().get(1);
        Type.RelationType lRow = Type.requireRelationSchema(left.info().type());
        Type.RelationType rRow = Type.requireRelationSchema(right.info().type());
        Function<String, TypedSpec> rcol = name -> {
            Type.Column c = rRow.columns().stream()
                    .filter(x -> x.name().equalsIgnoreCase(name)).findFirst()
                    .orElseThrow(() -> new MappingResolutionException(
                            "milestoning column '" + name + "' is not on"
                            + " the join target row", navClass));
            return new TypedPropertyAccess(new TypedVariable(tv,
                    new ExprType(rRow, Multiplicity.Bounded.ONE)),
                    c.name(), new ExprType(c.type(), c.multiplicity()));
        };
        Type.Column lc = lRow.columns().stream()
                .filter(x -> x.name().equalsIgnoreCase(outerCol)).findFirst()
                .orElseThrow(() -> new MappingResolutionException(
                        "outer milestoning date column '" + outerCol
                        + "' is not on the join source row", navClass));
        TypedSpec dExpr = new TypedPropertyAccess(new TypedVariable(sv,
                new ExprType(lRow, Multiplicity.Bounded.ONE)),
                lc.name(), new ExprType(lc.type(), lc.multiplicity()));
        if (specDate != null) {
            TypedSpec wrapped = wrapOuterDate(specDate, dExpr);
            if (wrapped != null) {
                dExpr = wrapped;
            }
        }
        ExprType boolT = new ExprType(Type.Primitive.BOOLEAN,
                Multiplicity.Bounded.ONE);
        TypedSpec win = inclusive
                ? cmpCall("meta::pure::functions::boolean::and",
                        dateCmpCall("meta::pure::functions::boolean::lessThan",
                                rcol.apply(java.util.Objects.requireNonNull(fromCol)), dExpr, boolT),
                        dateCmpCall("meta::pure::functions::boolean::"
                                + "greaterThanEqual",
                                rcol.apply(java.util.Objects.requireNonNull(thruCol)), dExpr, boolT), boolT)
                : cmpCall("meta::pure::functions::boolean::and",
                        dateCmpCall("meta::pure::functions::boolean::"
                                + "lessThanEqual",
                                rcol.apply(java.util.Objects.requireNonNull(fromCol)), dExpr, boolT),
                        dateCmpCall("meta::pure::functions::boolean::"
                                + "greaterThan",
                                rcol.apply(java.util.Objects.requireNonNull(thruCol)), dExpr, boolT), boolT);
        if (nullTolerant) {
            // a DEFERRED sub-hop window rides the HEAD's LEFT-join ON —
            // an ABSENT sub row (its milestone column NULL) must not kill
            // the whole match (engine: the window sits on the sub's OWN
            // join, only the sub columns NULL out). Residual divergence:
            // a PRESENT sub row failing its window drops the head match
            // where the engine keeps head + NULL sub — closing that needs
            // flat joins (the sub window on its own ON with the outer
            // date in scope), the flatten rung.
            var isEmptyFn = ctx.findFunction(
                    "meta::pure::functions::collection::isEmpty").stream()
                    .filter(f -> f.parameters().size() == 1)
                    .findFirst().orElseThrow(() -> new IllegalStateException(
                            "resolver bug: no 1-arg isEmpty"));
            TypedSpec absent = new TypedNativeCall(isEmptyFn,
                    List.of(rcol.apply(java.util.Objects.requireNonNull(fromCol))), boolT);
            win = cmpCall("meta::pure::functions::boolean::or", win, absent,
                    boolT);
        }
        if (nullTolerant) {
            // a DEFERRED sub-hop window rides the HEAD's LEFT-join ON —
            // an ABSENT sub row (its milestone column NULL) must not kill
            // the whole match (engine: the window sits on the sub's OWN
            // join, only the sub columns NULL out). Residual divergence:
            // a PRESENT sub row failing its window drops the head match
            // where the engine keeps head + NULL sub — closing that needs
            // flat joins (the sub window on its own ON with the outer
            // date in scope), the flatten rung.
            var isEmptyFn = ctx.findFunction(
                    "meta::pure::functions::collection::isEmpty").stream()
                    .filter(f -> f.parameters().size() == 1)
                    .findFirst().orElseThrow(() -> new IllegalStateException(
                            "resolver bug: no 1-arg isEmpty"));
            TypedSpec absent = new TypedNativeCall(isEmptyFn,
                    List.of(rcol.apply(java.util.Objects.requireNonNull(fromCol))), boolT);
            win = cmpCall("meta::pure::functions::boolean::or", win, absent,
                    boolT);
        }
        TypedSpec merged = cmpCall("meta::pure::functions::boolean::and",
                cond.body().get(cond.body().size() - 1), win, boolT);
        return new TypedLambda(cond.parameters(), List.of(merged),
                cond.info());
    }

    TypedSpec milestonedPipeByStrategy(TypedSpec pipe, TypedSpec date,
            MilestoningStrategy strategy, String classFqn) {
        if (System.getenv("LEGEND_LITE_STAMP_TRACE") != null) {
            TypedSpec d0 = unwrapToOne(date);
            if (d0 instanceof com.legend.compiler.spec.typed.TypedVariable bv) {
                System.err.println("[stamp] BYSTRAT BARE-VAR date $"
                        + bv.name() + " cls=" + classFqn + " letEnv="
                        + letEnv.keySet());
            }
            if (d0 instanceof TypedPropertyAccess p0
                    && p0.source() instanceof
                            com.legend.compiler.spec.typed.TypedVariable v0) {
                System.err.println("[stamp] BYSTRAT OUTER-READ date $"
                        + v0.name() + "." + p0.property() + " cls=" + classFqn);
            } else if (d0 instanceof TypedPropertyAccess p0
                    && unwrapToOne(p0.source())
                            instanceof TypedPropertyAccess p1
                    && p1.source() instanceof
                            com.legend.compiler.spec.typed.TypedVariable v1) {
                System.err.println("[stamp] BYSTRAT NAV-READ date $"
                        + v1.name() + "." + p1.property() + "."
                        + p0.property() + " cls=" + classFqn);
            }
        }
        pipe = settled(pipe, strategy, classFqn);
        boolean now = strategy == MilestoningStrategy.PROCESSING && date instanceof TypedCLatestDate;
        TypedTableReference dataset = DatedReads.asked(ctx, pipe, now);
        if (strategy == MilestoningStrategy.PROCESSING && (dataset != null || DatedReads.ofAProduct(pipe))) {
            return DatedReads.known(ctx, pipe, date, table -> milestonedPipeByStrategy(table, date, strategy, classFqn));
        }
        // HYBRID union (across-tables milestoning): each member filters by
        // ITS OWN table's block for this dimension — deriving capability
        // from the first member's table silently unfiltered every OTHER
        // dimension's members (the hybrid trio's 18v12: processing arms
        // in_z/out_z and processing-snapshotDate never stamped)
        if (Pipelines.containsConcatenate(pipe)) {
            final TypedSpec fdate = date;
            return replaceScan(pipe, sc -> tableHasBlock(sc, strategy)
                    ? milestonedPipeByStrategy(sc, fdate, strategy, classFqn)
                    : sc);
        }
        TypedTableReference root = rootTable(pipe);
        var ms = root == null ? null
                : DatedReads.dates(ctx, root).orElse(null);
        return stampWithBlock(pipe, date, strategy, classFqn, root, ms);
    }

    /** The window/snapshot stamp with the milestoning BLOCK supplied —
     *  the for-each-date pipe passes the BASE pipe's block (rootTable on
     *  the joined pipe would find the DATES side and silently skip). */
    private TypedSpec stampWithBlock(TypedSpec pipe, TypedSpec date,
            MilestoningStrategy strategy, String classFqn,
            @com.legend.base.Nullable TypedTableReference root,
            com.legend.model.DatabaseDefinition.TableDefinition
                    .@com.legend.base.Nullable Milestoning ms) {
        String fromCol;
        String thruCol;
        String snapCol;
        boolean inclusive;
        String infinity;
        if (strategy == MilestoningStrategy.BUSINESS) {
            var b = ms == null ? null : ms.business();
            if (b == null) {
                // CAPABILITY TOLERANCE (engine relationalElementCanSupport-
                // Strategy + testLatestIgnoredForNonMilestonedMapped
                // goldens): a table that cannot support the strategy is
                // silently UNFILTERED, never an error
                return pipe;
            }
            fromCol = b.from();
            thruCol = b.thru();
            snapCol = b.snapshotDate();
            inclusive = b.thruIsInclusive();
            infinity = b.infinityDate();
        } else if (strategy == MilestoningStrategy.PROCESSING) {
            var p = ms == null ? null : ms.processing();
            if (p == null) {
                return pipe;   // capability tolerance — see above
            }
            fromCol = p.in();
            thruCol = p.out();
            snapCol = p.snapshotDate();
            inclusive = p.outIsInclusive();
            infinity = p.infinityDate();
        } else {
            throw new MappingResolutionException("bi-temporal class fetch of '"
                    + classFqn + "' is not supported yet", classFqn);
        }
        if (snapCol == null && fromCol == null && thruCol == null) {
            return pipe;   // capability tolerance (ABSENT block) — see above
        }
        if (snapCol == null && (fromCol == null || thruCol == null)) {
            // audit 23 #75: a HALF-declared milestoning block (FROM
            // without THRU or vice versa) is malformed, not absent — the
            // engine's capability tolerance covers absent blocks only;
            // returning unfiltered here served EVERY version silently
            throw new MappingResolutionException("milestoning block of '"
                    + classFqn + "' declares only one of FROM/THRU — a"
                    + " half-declared block cannot filter versions",
                    classFqn);
        }
        // non-literal dates (let-bound vars the inliner kept, adjust()
        // expressions) embed as scalar SQL expressions; an unresolvable
        // variable stays loud at the lowerer ("no row scope")
        // VIEW-backed pipes: the view row does not carry the milestone
        // columns — the engine filters every TABLE ALIAS, so the filter
        // pushes down to the internal scan (whose row has them)
        if (!pipeRowHasMilestoneCols(pipe, fromCol, thruCol, snapCol)
                && root != null
                && pipeRowHasMilestoneCols(root, fromCol, thruCol, snapCol)) {
            // TOLERANT per-scan wrap: a PARTIALLY milestoned union filters
            // only its milestoned members (engine: per-table-alias filters)
            final TypedSpec fdate = date;
            // tolerant: only members whose table declares THIS dimension's
            // block filter (a partially milestoned union keeps its other
            // members raw — audit 10 dropped the over-broad disjunct that
            // admitted other-dimension tables into a throwing path)
            return replaceScan(pipe, sc -> tableHasBlock(sc, strategy)
                    ? milestonedPipeByStrategy(sc, fdate, strategy, classFqn)
                    : sc);
        }
        Type.RelationType row = Type.requireRelationSchema(pipe.info().type());
        String v = STAMP_ROW_VAR;
        ExprType rowT =
                new ExprType(row,
                        Multiplicity.Bounded.ONE);
        Function<String, TypedSpec> col = name -> {
            Type.Column c = row.columns().stream()
                    .filter(x -> x.name().equalsIgnoreCase(name)).findFirst()
                    .orElseThrow(() -> new MappingResolutionException(
                            "milestoning column '" + name + "' is not on the"
                                    + " pipeline row of '" + classFqn + "'", classFqn));
            // MACHINE columns window UNGUARDED (h2New plan goldens) —
            // [1] keeps comparison-site null guards out of stamps
            return new TypedPropertyAccess(
                    new TypedVariable(v, rowT),
                    c.name(), new ExprType(
                            c.type(), Multiplicity.Bounded.ONE));
        };
        ExprType boolT =
                new ExprType(
                        Type.Primitive.BOOLEAN,
                        Multiplicity.Bounded.ONE);
        TypedSpec cond;
        if (snapCol != null) {
            // SNAPSHOT milestoning: the fetch date selects its snapshot rows.
            // A DATETIME param TRUNCATES to the date (engine golden:
            // `snapshotDate = cast(truncate(ts) as date)`).
            if (date instanceof TypedCLatestDate) {
                throw new MappingResolutionException("%latest over a SNAPSHOT-"
                        + "milestoned table is not supported yet", classFqn);
            }
            TypedSpec snapDate = date;
            boolean snapColIsDate = row.columns().stream()
                    .filter(x -> x.name().equalsIgnoreCase(snapCol)).findFirst()
                    .map(x -> x.type() == Type
                            .Primitive.STRICT_DATE)
                    .orElse(true);
            if (snapColIsDate
                    && date instanceof TypedCDate cd
                    && !(cd.value()
                            instanceof PureDateLiteral.StrictDate)) {
                // STRUCTURAL day truncation — substring surgery on the
                // spelling mis-truncated non-4-digit years (T1.2)
                PureDateLiteral.StrictDate day = cd.value().strictDatePart();
                if (day != null) {
                    snapDate = new TypedCDate(day,
                            new ExprType(
                                    Type
                                            .Primitive.STRICT_DATE,
                                    com.legend.compiler.element.type
                                            .Multiplicity.Bounded.ONE));
                } else {
                    // audit 23 #75: a PARTIAL date (%2015, %2015-04) has
                    // no snapshot-day truncation — comparing it raw
                    // against the DATE column silently matches nothing
                    throw new MappingResolutionException("snapshot fetch"
                            + " date '" + cd.value().canonicalText()
                            + "' has no day component —"
                            + " a full date is required", classFqn);
                }
            } else if (snapColIsDate
                    && !(date instanceof TypedCDate)) {
                // NON-LITERAL datetime param against a DATE column: wrap in
                // datePart (engine golden: snapshotDate = cast(truncate(ts)
                // as date)) — a raw timestamp equality silently matches
                // nothing
                // the strict [1] overload (audit slice 2 registered the
                // real [0..1] sibling; this synth site's operand is [1])
                var dpFns = ctx.findFunction("meta::pure::functions::date::datePart")
                        .stream()
                        .filter(f2 -> f2.parameters().size() == 1
                                && f2.parameters().get(0).multiplicity()
                                        .equals(com.legend.compiler.element
                                                .type.Multiplicity.Bounded.ONE))
                        .toList();
                if (dpFns.size() != 1) {
                    throw new IllegalStateException("resolver bug: datePart"
                            + " resolves to " + dpFns.size() + " overloads —"
                            + " the raw timestamp equality would silently"
                            + " match nothing");
                }
                {
                    snapDate = new TypedNativeCall(dpFns.get(0),
                            List.of(date),
                            new ExprType(
                                    Type
                                            .Primitive.STRICT_DATE,
                                    com.legend.compiler.element.type
                                            .Multiplicity.Bounded.ONE));
                }
            }
            cond = cmpCall("meta::pure::functions::boolean::equal",
                    col.apply(snapCol), snapDate, boolT);
        } else if (date instanceof TypedCLatestDate) {
            cond = withNoEnd(col.apply(java.util.Objects.requireNonNull(thruCol, "thruCol")), infinity,
                    java.util.Objects.requireNonNull(root), classFqn, boolT);
        } else if (inclusive) {
            // THRU/OUT_IS_INCLUSIVE=true: engine flips both boundary
            // operators — from < d AND thru >= d
            cond = cmpCall("meta::pure::functions::boolean::and",
                    dateCmpCall("meta::pure::functions::boolean::lessThan",
                            col.apply(java.util.Objects.requireNonNull(fromCol)), date, boolT),
                    dateCmpCall("meta::pure::functions::boolean::greaterThanEqual",
                            col.apply(java.util.Objects.requireNonNull(thruCol)), date, boolT),
                    boolT);
        } else {
            cond = cmpCall("meta::pure::functions::boolean::and",
                    dateCmpCall("meta::pure::functions::boolean::lessThanEqual",
                            col.apply(java.util.Objects.requireNonNull(fromCol)), date, boolT),
                    dateCmpCall("meta::pure::functions::boolean::greaterThan",
                            col.apply(java.util.Objects.requireNonNull(thruCol)), date, boolT),
                    boolT);
        }
        TypedLambda pred = new TypedLambda(List.of(v),
                List.of(cond),
                new ExprType(
                        new Type.FunctionType(
                                List.of(new Type.Param(row,
                                        Multiplicity.Bounded.ONE)),
                                new Type.Param(
                                        Type.Primitive.BOOLEAN,
                                        Multiplicity.Bounded.ONE)),
                        Multiplicity.Bounded.ONE));
        return new TypedFilter(pipe, pred, pipe.info(), TypedFilter.Stamp.NONE /* milestoning filter */);
    }

    /** The rows of the hop {@code chain}, by the dates in force there: the tables joined behind it for {@code reads}, the
     * values taken off them by path, each class it goes on to by that hop's own ({@code aliases}: a step's alias by the
     * property that asked for it), and its own table. */
    TypedSpec targetAt(ClassSource parent, ClassSource target, String chain, Pipelines.Materialized rows,
            java.util.Collection<List<String>> reads, Map<String, String> aliases) {
        return temporalTargetPipe(parent, target, chain, behindAt(target, chain, rows, reads, aliases));
    }

    /** {@link #targetAt}, but for its own table, which the join to it dates. */
    TypedSpec behindAt(ClassSource target, String chain, Pipelines.Materialized rows,
            java.util.Collection<List<String>> reads, Map<String, String> aliases) {
        return applyJoinTemporalFilters(rows.pipeline(), target, JoinDates.of(this, target, chain,
                behind(chain, target.classFqn()), reads, inverted(aliases), rows.slotPrefixes()));
    }

    private static Map<String, String> inverted(Map<String, String> aliasByProperty) {
        Map<String, String> out = new LinkedHashMap<>();
        aliasByProperty.forEach((property, alias) -> out.putIfAbsent(alias, property));
        return out;
    }

    TypedSpec targetAt(ClassSource parent, ClassSource target, String chain, TypedSpec rows, JoinDates dates) {
        return temporalTargetPipe(parent, target, chain, applyJoinTemporalFilters(rows, target, dates));
    }

    /**
     * ENGINE RULE: every milestoned TABLE alias in the generated query gets
     * the temporal filter for the query's temporal context — including
     * PHYSICAL joinslot targets (join PMs like {@code @Product_Classification}
     * feeding a scalar/enum read) and demanded navigate targets, which are
     * not class pipelines and so never pass temporalTargetPipe. Applied to
     * the MATERIALIZED pipeline before the association joins append (those
     * targets are class-filtered separately — no double filter).
     */
    TypedSpec applyJoinTemporalFilters(TypedSpec n, ClassSource cs, JoinDates dates) {
        // no dates for the plain tables: CLASS-typed navigate targets may
        // still carry EXPLICIT property-function dates (specs) — those apply
        // (a non-temporal root navigating $p.firm(%d) filters firm's
        // versions; audit: the lifted union navigate joined unfiltered)
        if (dates.tables().isEmpty() && dates.joined().isEmpty()
                && (dates.hops().isEmpty() || specs.isEmpty())) {
            return n;
        }
        return switch (n) {
            case TypedJoin j when dated(j) -> j;
            case TypedJoin j when dates.settled().contains(j.prefix()) -> {
                if (j.prefix().isPresent() && joinedOnto(j.left()).contains(j.prefix())) {
                    throw new NotImplementedException(CatalogFeature.DATED_NAVIGATION, "two navigations of one query,"
                            + " each joined as '" + j.prefix().get() + "', over tables with versions are not supported yet");
                }
                yield new TypedJoin(applyJoinTemporalFilters(j.left(), cs, dates), j.right(), j.kind(), j.condition(),
                        j.prefix(), j.frameName(), j.info(), j.userCondition());
            }
            case TypedJoin j -> {
                TypedSpec right = j.right();
                JoinDates.Hop hop = j.prefix().map(dates.hops()::get).orElse(null);
                TypedSpec filtered;
                if (hop != null) {
                    // CLASS-typed navigate target: governed by the TARGET
                    // CLASS's temporality (a non-temporal class mapped to a
                    // temporal table gets NO filter — corpus
                    // testMilestoningFiltersNotPropogated... golden)
                    String navClass = hop.classFqn();
                    String chainHead = hop.chain();
                    // OUTER-ROW date ($o.product($o.orderDate)): the
                    // temporal predicate composes into the JOIN ON — both
                    // rows in scope (engine golden: on (fk=id and from_z
                    // <= root.orderDate and thru_z > root.orderDate));
                    // filtering the target pipe would read the outer var
                    // out of scope (task #32)
                    // BITEMPORAL nav head with an OUTER-ROW dimension:
                    // BOTH windows compose into the head's ON (the
                    // association channel's outerBiDatedJoinCond — same
                    // rule for nav heads; the single-date outerCol gate
                    // below returns null for 2-date specs, and the head's
                    // deferred windows previously DROPPED silently —
                    // wrong rows, engine testBiTemporalDateMilestoning
                    // :279 result1 carries all four windows on the ON,
                    // :291 result4 the mixed literal+outer pair).
                    ClassSource navTarget =
                            sources.stepTarget(cs, navClass, ClassSources.stepOf(cs, hop.alias()));
                    TypedSpec settled = settled(right, temporalStrategy(navClass), navClass);
                    if (settled != right) {
                        right = settled;
                        j = new TypedJoin(j.left(), right, j.kind(), j.condition(), j.prefix(), j.frameName(), j.info(),
                                j.userCondition());
                    }
                    if (navTarget != null && temporalStrategy(navClass)
                            == MilestoningStrategy.BITEMPORAL) {
                        TypedSpec biRight = temporalTargetPipe(cs, navTarget,
                                chainHead, right);
                        TypedLambda bi = outerBiDatedJoinCond(j.condition(),
                                j.left(), biRight, cs, navTarget, chainHead);
                        if (bi != null) {
                            yield new TypedJoin(applyJoinTemporalFilters(
                                    j.left(), cs, dates),
                                    biRight, j.kind(), bi, j.prefix(),
                                    j.frameName(), j.info(),
                j.userCondition() /* rebuild */);
                        }
                    }
                    String outerCol = outerColumnDate(specs.get(chainHead), cs,
                            Type.requireRelationSchema(j.left().info().type()));
                    if (outerCol != null) {
                        onWindowedHeads.add(chainHead);
                        TypedSpec processedLeft = applyJoinTemporalFilters(
                                j.left(), cs, dates);
                        TypedSpec hoisted = hoistDeferredOuterSubJoins(j,
                                processedLeft, chainHead, outerCol, navClass);
                        if (hoisted != null) {
                            yield hoisted;
                        }
                        TemporalSpec chSpec = specs.get(chainHead);
                        yield new TypedJoin(processedLeft,
                                right, j.kind(),
                                withDeferredOuterSubWindows(
                                        outerDatedCond(j.condition(), j.left(),
                                                right, navClass, outerCol,
                                                chSpec != null && chSpec
                                                        .dates().size() == 1
                                                        ? chSpec.dates().get(0)
                                                        : null),
                                        j.left(), right, chainHead, outerCol,
                                        navClass),
                                j.prefix(), j.frameName(), j.info(),
                j.userCondition() /* rebuild */);
                    }
                    filtered = temporalTargetPipe(cs,
                            sources.stepTarget(cs, navClass, ClassSources.stepOf(cs, hop.alias())),
                            chainHead, right);
                } else {
                    // PHYSICAL joinslot target: every milestoned table alias
                    // in the query filters by the ambient context (per its
                    // OWN blocks — cross-dimension takes nothing)
                    filtered = stampByOwnBlocks(right, dates.at(j.prefix()), "join target");
                    if (dates.chain() != null && j.prefix().isPresent()) {
                        deferOuterSlotWindows(right, dates.at(j.prefix()), dates.chain(), j.prefix().get());
                    }
                }
                yield new TypedJoin(
                        applyJoinTemporalFilters(j.left(), cs, dates),
                        filtered, j.kind(), j.condition(), j.prefix(),
                        j.frameName(), j.info(),
                j.userCondition() /* rebuild */);
            }
            case TypedFilter f -> new TypedFilter(
                    applyJoinTemporalFilters(f.source(), cs, dates),
                    f.predicate(), f.info(), f.stamp());
            case TypedDistinct d ->
                    new TypedDistinct(
                            applyJoinTemporalFilters(d.source(), cs, dates),
                            d.columns(), d.info());
            case TypedSpec op when FlattenOps.cuts(op) || op instanceof com.legend.compiler.spec.typed.TypedSortBy -> {
                List<TypedSpec> of = new ArrayList<>(op.children());
                of.set(0, applyJoinTemporalFilters(of.get(0), cs, dates));
                yield op.withChildren(of);
            }
            case TypedSelect sel -> new TypedSelect(
                    applyJoinTemporalFilters(sel.source(), cs, dates),
                    sel.columns(), sel.info());
            case TypedProject pr -> new TypedProject(
                    applyJoinTemporalFilters(pr.source(), cs, dates),
                    pr.columns(), pr.info());
            case com.legend.compiler.spec.typed.TypedGroupBy g -> new com.legend.compiler.spec.typed.TypedGroupBy(
                    applyJoinTemporalFilters(g.source(), cs, dates),
                    g.keys(), g.aggs(), g.info());
            case TypedConcatenate cc ->
                    new TypedConcatenate(
                            applyJoinTemporalFilters(cc.left(), cs, dates),
                            applyJoinTemporalFilters(cc.right(), cs, dates),
                            cc.of(), cc.info());
            default -> {
                // LOUD on unrecognized shapes carrying joins (audit 10): a
                // silently skipped milestoned join target fans out versions
                if (containsJoinToMilestoned(n, dates.settled())) {
                    throw new MappingResolutionException("temporal join-target"
                            + " filtering through "
                            + n.getClass().getSimpleName()
                            + " is not supported yet", "");
                }
                yield n;
            }
        };
    }

    /** The pipe's root table declares a milestoning block. */
    boolean isMilestoned(TypedSpec pipe) {
        return tableHasBlock(pipe, MilestoningStrategy.PROCESSING) || tableHasBlock(pipe, MilestoningStrategy.BUSINESS);
    }

    /** The pipe's root table declares a milestoning block for {@code strategy}. */
    boolean tableHasBlock(TypedSpec pipe, MilestoningStrategy strategy) {
        TypedTableReference root = rootTable(pipe);
        var ms = root == null ? null
                : DatedReads.dates(ctx, root).orElse(null);
        if (ms == null) {
            return false;
        }
        return strategy == MilestoningStrategy.BUSINESS ? ms.business() != null
                : strategy == MilestoningStrategy.PROCESSING && (ms.processing() != null || ms.batches() != null);
    }

    /** Refuses the rows {@code pipe} where they are a dataset's, asked at a processing date each row it is joined to gives,
     *  or at a business date it does not keep. */
    private void requireOneDate(TypedSpec pipe, @com.legend.base.Nullable MilestoningStrategy strategy) {
        TypedTableReference dataset = strategy == null ? null : DatedReads.asked(ctx, pipe, false);
        if (dataset == null) {
            return;
        }
        if (strategy == MilestoningStrategy.PROCESSING) {
            throw DatedReads.manyDates(dataset);
        }
        if (!DatedReads.keepsBusinessDates(ctx, dataset)) {
            throw DatedReads.keepsNoBusinessDate(dataset, dataset.table());
        }
    }

    /** {@code pipe}, asked at a business date: a dataset's rows as known now, where no date says as known when. */
    private TypedSpec settled(TypedSpec pipe, @com.legend.base.Nullable MilestoningStrategy strategy, String classFqn) {
        TypedTableReference dataset = strategy == null || strategy == MilestoningStrategy.PROCESSING ? null
                : DatedReads.asked(ctx, pipe, false);
        if (dataset != null && !DatedReads.keepsBusinessDates(ctx, dataset)) {
            throw DatedReads.keepsNoBusinessDate(dataset, classFqn);
        }
        return strategy == MilestoningStrategy.BUSINESS ? DatedReads.settled(ctx, pipe) : pipe;
    }

    /** The pipe's TOP row carries the milestone columns the block needs. */
    private static boolean pipeRowHasMilestoneCols(TypedSpec pipe,
            @com.legend.base.Nullable String fromCol,
            @com.legend.base.Nullable String thruCol, @com.legend.base.Nullable String snapCol) {
        Type.RelationType row = Type.relationSchema(pipe.info().type());
        if (row == null || grouped(pipe)) {
            return false;
        }
        Predicate<String> has = name -> name != null
                && row.columns().stream()
                        .anyMatch(c -> c.name().equalsIgnoreCase(name));
        return snapCol != null ? has.test(snapCol)
                : has.test(fromCol) && has.test(thruCol);
    }

    /** Whether {@code pipe} groups its scan's rows: a column of the groups may bear a milestoning column's name, and is
     *  an aggregate all the same. */
    private static boolean grouped(TypedSpec pipe) {
        TypedSpec at = pipe;
        while (!(at instanceof com.legend.compiler.spec.typed.TypedGroupBy)) {
            if (at instanceof TypedConcatenate || at.children().isEmpty()) {
                return false;
            }
            at = at.children().get(0);
        }
        return true;
    }

    /** Rebuild {@code pipe} with its deepest LEFT-spine scan wrapped. */
    static TypedSpec replaceScan(TypedSpec pipe,
            UnaryOperator<TypedSpec> wrap) {
        return switch (pipe) {
            case TypedTableReference t -> wrap.apply(t);
            case TypedFilter f -> new TypedFilter(replaceScan(f.source(), wrap),
                    f.predicate(), f.info(), f.stamp());
            case TypedSelect sel -> new TypedSelect(replaceScan(sel.source(), wrap),
                    sel.columns(), sel.info());
            case TypedDistinct d ->
                    new TypedDistinct(
                            replaceScan(d.source(), wrap), d.columns(), d.info());
            case TypedProject pr -> new TypedProject(replaceScan(pr.source(), wrap),
                    pr.columns(), pr.info());
            // the values a ~distinct set is distinct by, computed over the versions the date selects
            case com.legend.compiler.spec.typed.TypedExtend e ->
                    new com.legend.compiler.spec.typed.TypedExtend(
                            replaceScan(e.source(), wrap), e.columns(), e.info());
            // a grouped set: the versions the date selects are what it groups
            case com.legend.compiler.spec.typed.TypedGroupBy g ->
                    new com.legend.compiler.spec.typed.TypedGroupBy(
                            replaceScan(g.source(), wrap), g.keys(), g.aggs(), g.info());
            case TypedJoin j ->
                    new TypedJoin(
                            replaceScan(j.left(), wrap),
                            j.right() instanceof com.legend.compiler.spec.typed
                                    .TypedTableReference rt
                                    ? wrap.apply(rt) : j.right(),
                            j.kind(), j.condition(), j.prefix(),
                            j.frameName(), j.info(),
                j.userCondition() /* rebuild */);
            case TypedJoinSlot js ->
                    new TypedJoinSlot(
                            replaceScan(js.source(), wrap), js.alias(), js.target(),
                            js.condition(), js.frameName(), js.info());
            // a VIEW is its body: the milestoned table inside it scans
            // under the query's temporal context (the engine applies the
            // milestoning filters INSIDE the view's select)
            case com.legend.compiler.spec.typed.TypedViewRelation v ->
                    new com.legend.compiler.spec.typed.TypedViewRelation(
                            v.view(), replaceScan(v.body(), wrap), v.info());
            // an access point's read: inlined at G½, never here
            case com.legend.compiler.spec.typed.TypedAccessPointRead read -> throw read.escaped();
            // a UNION pipeline: the temporal filter applies to EACH member
            // (every table alias filters — engine rule, per member scan)
            case TypedConcatenate c ->
                    new TypedConcatenate(
                            replaceScan(c.left(), wrap),
                            replaceScan(c.right(), wrap), c.of(), c.info());
            default -> throw new MappingResolutionException(
                    "milestone filter pushdown through "
                            + pipe.getClass().getSimpleName()
                            + " is not supported yet", "");
        };
    }

    /**
     * {@code Class.allVersionsInRange(start, end)}: versions whose validity
     * window OVERLAPS the range — engine getTemporalMilestoneRangeFilter:
     * inclusive-thru blocks use {@code from < end AND thru >= start}, else
     * {@code from <= end AND thru > start}; snapshot milestoning selects
     * {@code start <= snap AND snap <= end}. %latest is not a valid range
     * bound (the engine asserts).
     */
    TypedSpec rangeMilestonedPipe(TypedSpec pipe, TypedSpec start,
            TypedSpec end, String classFqn) {
        MilestoningStrategy strategy = temporalStrategy(classFqn);
        if (strategy == null) {
            throw new MappingResolutionException("allVersionsInRange of '" + classFqn
                    + "': the class declares no temporal stereotype", classFqn);
        }
        return rangeScanPipe(pipe, start, end, strategy, classFqn);
    }

    /** The range filter over a pipe by an EXPLICIT strategy (raw slot-target
     * scans under a range context — audit 13 F3). */
    TypedSpec rangeScanPipe(TypedSpec pipe, TypedSpec start,
            TypedSpec end, MilestoningStrategy strategy) {
        return rangeScanPipe(pipe, start, end, strategy, "join target");
    }

    TypedSpec rangeScanPipe(TypedSpec pipe, TypedSpec start,
            TypedSpec end, MilestoningStrategy strategy, String classFqn) {
        pipe = settled(pipe, strategy, classFqn);
        TypedTableReference dataset = DatedReads.asked(ctx, pipe, false);
        if (dataset != null && strategy == MilestoningStrategy.PROCESSING) {
            if (start instanceof TypedCLatestDate || end instanceof TypedCLatestDate) {
                throw new MappingResolutionException("%latest is not a valid parameter for allVersionsInRange", classFqn);
            }
            return DatedReads.knownBetween(ctx, pipe, start, end, table -> rangeScanPipe(table, start, end, strategy,
                    classFqn));
        }
        TypedTableReference root = rootTable(pipe);
        var ms = root == null ? null
                : DatedReads.dates(ctx, root).orElse(null);
        String fromCol;
        String thruCol;
        String snapCol;
        boolean inclusive;
        if (strategy == MilestoningStrategy.BUSINESS) {
            var b = ms == null ? null : ms.business();
            if (b == null) {
                return pipe;   // capability tolerance (engine gating)
            }
            fromCol = b.from();
            thruCol = b.thru();
            snapCol = b.snapshotDate();
            inclusive = b.thruIsInclusive();
        } else if (strategy == MilestoningStrategy.PROCESSING) {
            var pr = ms == null ? null : ms.processing();
            if (pr == null) {
                return pipe;   // capability tolerance (engine gating)
            }
            fromCol = pr.in();
            thruCol = pr.out();
            snapCol = pr.snapshotDate();
            inclusive = pr.outIsInclusive();
        } else {
            throw new MappingResolutionException("bi-temporal allVersionsInRange"
                    + " of '" + classFqn + "' is not supported yet", classFqn);
        }
        if (start instanceof TypedCLatestDate
                || end instanceof TypedCLatestDate) {
            // engine: '%latest not a valid parameter for allVersionsInRange'
            throw new MappingResolutionException("%latest is not a valid"
                    + " parameter for allVersionsInRange", classFqn);
        }
        // RELATION-kind (~func) pipes project class properties only — the
        // milestone columns live on the TABLE row, so the range filter
        // pushes down to the internal scan (same rule as the fetch-date
        // path: the engine filters every table alias)
        if (!pipeRowHasMilestoneCols(pipe, fromCol, thruCol, snapCol)
                && root != null
                && pipeRowHasMilestoneCols(root, fromCol, thruCol, snapCol)) {
            return replaceScan(pipe, sc -> tableHasBlock(sc, strategy)
                    ? rangeScanPipe(sc, start, end, strategy, classFqn)
                    : sc);
        }
        Type.RelationType row =
                Type.requireRelationSchema(pipe.info().type());
        String v = STAMP_ROW_VAR;
        ExprType rowT =
                new ExprType(row,
                        Multiplicity.Bounded.ONE);
        Function<String, TypedSpec> col = name -> {
            Type.Column c = row.columns().stream()
                    .filter(x -> x.name().equalsIgnoreCase(name)).findFirst()
                    .orElseThrow(() -> new MappingResolutionException(
                            "milestoning column '" + name + "' is not on the"
                                    + " pipeline row of '" + classFqn + "'", classFqn));
            // MACHINE columns window UNGUARDED (h2New plan goldens) —
            // [1] keeps comparison-site null guards out of stamps
            return new TypedPropertyAccess(
                    new TypedVariable(v, rowT),
                    c.name(), new ExprType(
                            c.type(), Multiplicity.Bounded.ONE));
        };
        ExprType boolT =
                new ExprType(
                        Type.Primitive.BOOLEAN,
                        Multiplicity.Bounded.ONE);
        TypedSpec cond;
        if (snapCol != null) {
            cond = cmpCall("meta::pure::functions::boolean::and",
                    dateCmpCall("meta::pure::functions::boolean::greaterThanEqual",
                            col.apply(snapCol), start, boolT),
                    dateCmpCall("meta::pure::functions::boolean::lessThanEqual",
                            col.apply(snapCol), end, boolT),
                    boolT);
        } else if (inclusive) {
            cond = cmpCall("meta::pure::functions::boolean::and",
                    dateCmpCall("meta::pure::functions::boolean::lessThan",
                            col.apply(java.util.Objects.requireNonNull(fromCol)), end, boolT),
                    dateCmpCall("meta::pure::functions::boolean::greaterThanEqual",
                            col.apply(java.util.Objects.requireNonNull(thruCol)), start, boolT),
                    boolT);
        } else {
            cond = cmpCall("meta::pure::functions::boolean::and",
                    dateCmpCall("meta::pure::functions::boolean::lessThanEqual",
                            col.apply(java.util.Objects.requireNonNull(fromCol)), end, boolT),
                    dateCmpCall("meta::pure::functions::boolean::greaterThan",
                            col.apply(java.util.Objects.requireNonNull(thruCol)), start, boolT),
                    boolT);
        }
        TypedLambda pred = new TypedLambda(List.of(v),
                List.of(cond),
                new ExprType(
                        new Type.FunctionType(
                                List.of(new com.legend.compiler.element
                                        .type.Type.Param(row,
                                        com.legend.compiler.element.type
                                                .Multiplicity.Bounded.ONE)),
                                new Type.Param(
                                        Type
                                                .Primitive.BOOLEAN,
                                        com.legend.compiler.element.type
                                                .Multiplicity.Bounded.ONE)),
                        Multiplicity.Bounded.ONE));
        return new TypedFilter(pipe, pred, pipe.info(), TypedFilter.Stamp.NONE /* milestoning filter */);
    }

    /**
     * The class's temporal stereotype ({@code <<businesstemporal>>}
     * etc., inherited through superclasses), or {@code null} for a
     * non-temporal class. Drives which milestoning block filters the fetch
     * — engine {@code milestoningCanSupportTemporalStrategy}.
     */
    @com.legend.base.Nullable MilestoningStrategy temporalStrategy(String classFqn) {
        return Temporal.strategyOf(ctx, classFqn);
    }

    /** The LEFTMOST physical table of a materialized pipeline. */
    private static @com.legend.base.Nullable TypedTableReference rootTable(TypedSpec n) {
        if (n instanceof TypedTableReference tr) {
            return tr;
        }
        for (TypedSpec c : n.children()) {
            TypedTableReference r = rootTable(c);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    /** The dates {@code lambda} states, by the chain of each hop, and the hops it reads without one, by theirs, with the
     * class each goes to. */
    void collectTemporalSpecs(TypedLambda lambda,
            Map<String, TemporalSpec> out, Map<String, String> undated) {
        hops(lambda, (chain, hop) -> {
            if (chain == null) {
                throw new NotImplementedException("milestoned property access '"
                        + ((TypedMilestonedAccess) hop).property() + "' on a NESTED navigation is not"
                        + " supported yet");
            }
            if (!(hop instanceof TypedMilestonedAccess ma)) {
                undated.put(chain, java.util.Objects.requireNonNull(classOf(hop)));
                return;
            }
            // specs key by the FULL CHAIN prefix (engine: one milestoning
            // context per cursor, an explicit property-function date builds
            // a NEW context for ITS hop — MIL:846-868). A 1-hop access keys
            // by the bare property (chain of one).
            state(chain, statedBy(ma), out);
        });
    }

    /** {@link #collectTemporalSpecs} of what a fetch's {@code tree} reads off its object's own row: the objects embedded
     * in it, {@code bindings} the mapping of the {@code classFqn} it is a tree of. */
    void collectEmbeddedSpecs(String classFqn, Map<String, TypedSpec> bindings,
            List<com.legend.compiler.spec.typed.TypedGraphTree> tree, String prefix,
            Map<String, TemporalSpec> out, Map<String, String> undated) {
        for (com.legend.compiler.spec.typed.TypedGraphTree node : tree) {
            var embedded = Substitution.embeddedPartialOf(bindings.get(node.property()));
            if (embedded != null) {
                String chain = prefix + node.property();
                Map<String, TemporalSpec> own = statedBy(classFqn, node);
                own.values().forEach(spec -> state(chain, spec, out));
                if (own.isEmpty()) {
                    undated.put(chain, embedded.classFqn());
                }
                collectEmbeddedSpecs(embedded.classFqn(), embedded.properties(), node.children(), chain + ".", out,
                        undated);
            }
        }
    }

    /** These dates, and those a fetch's {@code tree} states of what is embedded in {@code object}, the hop {@code
     * chain}'s. */
    TemporalFrame withEmbedded(String chain, ClassSource object,
            List<com.legend.compiler.spec.typed.TypedGraphTree> tree) {
        Map<String, TemporalSpec> stated = new LinkedHashMap<>(specs);
        Map<String, String> undated = new LinkedHashMap<>();
        collectEmbeddedSpecs(object.classFqn(), object.bindings(), tree, chain + ".", stated, undated);
        requireOneDateAHop(stated, undated);
        return withSpecs(stated);
    }

    static void state(String chain, TemporalSpec spec, Map<String, TemporalSpec> out) {
        TemporalSpec prior = out.putIfAbsent(chain, spec);
        if (prior != null && !prior.equals(spec)) {
            throw twoDates(chain);
        }
    }

    /** Refuses a hop read at a date it states and, elsewhere in the query, at another it is handed: one join would serve
     * both. */
    void requireOneDateAHop(Map<String, TemporalSpec> stated, Map<String, String> undated) {
        TemporalFrame dated = withSpecs(stated);
        undated.forEach((chain, classFqn) -> {
            MilestoningStrategy strategy = temporalStrategy(classFqn);
            if (strategy != null && stated.get(chain) instanceof TemporalSpec own
                    && (own.dates().isEmpty()
                            || !dated.inForceAt(chain).of(strategy).equals(dated.handedDown(chain).of(strategy)))) {
                throw twoDates(chain);
            }
        });
    }

    static NotImplementedException twoDates(String chain) {
        return new NotImplementedException("navigation '" + shown(chain)
                + "' with two different milestoning dates in one query"
                + " is not supported yet");
    }

    private static String shown(String chain) {
        return String.join(".",
                java.util.Arrays.stream(chain.split("\\.")).map(SyntheticHeads::displayName).toList());
    }

    /** Refuses what {@code of}, a function of {@code at}'s objects, reads behind a step that is joined at a date worked
     * out of a row: the join to it is made of two rows, and neither need be the one the date is on. */
    void requireDatesInReach(ClassSource at, TypedLambda of) {
        of.body().forEach(b -> requireDatesInReach(at, b, of.parameters().get(0), List.of()));
    }

    private void requireDatesInReach(ClassSource at, TypedSpec n, String object, List<String> before) {
        if (n instanceof TypedMilestonedAccess dated
                && normalizeContextDates(dated.dates()).stream().anyMatch(TemporalFrame::isOfARow)) {
            List<String> path = Substitution.pathOf(dated, object);
            if (path != null && isBehindAJoin(at, joined(before, path))) {
                throw outOfReach(String.join(".", joined(before, path)));
            }
        }
        if (n instanceof TypedLambda l && l.parameters().contains(object)) {
            return;
        }
        // the function of a step's objects reads them, and may read the object the step is of
        List<String> to = n instanceof com.legend.compiler.spec.typed.TypedMap m
                ? Substitution.pathOf(m.source(), object) : null;
        for (TypedSpec c : Questions.readBy(n)) {
            if (to != null && c instanceof TypedLambda l && l.parameters().size() == 1) {
                l.body().forEach(b -> requireDatesInReach(at, b, l.parameters().get(0), joined(before, to)));
            }
            requireDatesInReach(at, c, object, before);
        }
    }

    private static List<String> joined(List<String> path, List<String> on) {
        List<String> all = new ArrayList<>(path);
        all.addAll(on);
        return all;
    }

    /** Whether one of the steps before the last of {@code path}, from {@code at}'s objects, leads to rows of its own, and
     * is not kept in the row before it. */
    private static boolean isBehindAJoin(ClassSource at, List<String> path) {
        Map<String, TypedSpec> values = at.bindings();
        for (String step : path.subList(0, path.size() - 1)) {
            var kept = Substitution.embeddedPartialOf(values.get(SyntheticHeads.realHead(step)));
            if (kept == null) {
                return true;
            }
            values = kept.properties();
        }
        return false;
    }

    /** Whether {@code date} is worked out of what a row holds, and not of what the query is given. */
    private static boolean isOfARow(TypedSpec date) {
        List<List<String>> reads = new ArrayList<>();
        collectVarChains(date, reads);
        return !reads.isEmpty();
    }

    /** Refuses {@code asked} where what it was {@code resolved} to reads a row nothing around it gives: that of a date,
     * which the rows it is asked of are not joined by. */
    static void requireDatesInReach(TypedSpec asked, TypedSpec resolved, java.util.Set<String> given) {
        List<String> dated = new ArrayList<>();
        asked.eachNode(n -> {
            if (n instanceof TypedMilestonedAccess ma && ma.dates().stream().anyMatch(TemporalFrame::isOfARow)) {
                dated.add(ma.property());
            }
        });
        if (!dated.isEmpty()) {
            var read = com.legend.compiler.spec.typed.FreeVars.of(resolved);
            read.removeAll(com.legend.compiler.spec.typed.FreeVars.of(asked));
            read.removeAll(given);
            if (!read.isEmpty()) {
                throw outOfReach(dated.get(0));
            }
        }
    }

    static NotImplementedException outOfReach(String chain) {
        return new NotImplementedException(CatalogFeature.DATED_NAVIGATION, "navigation '" + shown(chain)
                + "', at a date worked out of a row that its join cannot read, is not supported yet");
    }

    /** What {@link #hops} gives each hop to: null for the chain of a dated one it cannot tie to the lambda's parameter. */
    interface HopVisitor {
        void hop(@com.legend.base.Nullable String chain, TypedSpec hop);
    }

    /** Every hop {@code lambda} reads to a class, dated or not, by its chain. An INNER collection lambda's hops
     * (exists($f.employees, e|$e.classification(%d)...) / ->filter / ->map / ->project) belong to the INNER cursor and key
     * under the composed chain (employees.classification), exactly the spelling the sub-materialization's spec lookups
     * consume. */
    static void hops(TypedLambda lambda, HopVisitor visitor) {
        for (TypedSpec b : lambda.body()) {
            hops(b, lambda.parameters().get(0), "", visitor);
        }
    }

    private static void hops(TypedSpec n, String userVar, String prefix, HopVisitor visitor) {
        if (n instanceof TypedMilestonedAccess || n instanceof TypedPropertyAccess && classOf(n) != null) {
            List<String> path = Substitution.pathOf(n, userVar);
            if (path != null || n instanceof TypedMilestonedAccess) {
                visitor.hop(path == null ? null : prefix + String.join(".", path), n);
            }
        }
        if (n instanceof TypedLambda l && l.parameters().contains(userVar)) {
            return;
        }
        TypedSpec over = switch (n) {
            case TypedNativeCall nc when nc.args().size() > 1 -> nc.args().get(0);
            case com.legend.compiler.spec.typed.TypedFilter tf -> tf.source();
            case com.legend.compiler.spec.typed.TypedProject tp -> InnerDemand.instanceProjectSource(tp);
            // qualifier AUTO-MAP spelling (map($o.product(...), v_qam|$v_qam.classification(...)))
            case com.legend.compiler.spec.typed.TypedMap tm -> tm.source();
            default -> null;
        };
        List<String> cursor = over == null ? null : Substitution.pathOf(over, userVar);
        for (TypedSpec c : Questions.readBy(n)) {
            if (cursor != null && c instanceof TypedLambda l && l.parameters().size() == 1) {
                for (TypedSpec b : l.body()) {
                    hops(b, l.parameters().get(0), prefix + String.join(".", cursor) + ".", visitor);
                }
            } else {
                hops(c, userVar, prefix, visitor);
            }
        }
    }

    /** The temporal arguments a milestoned property function supplied for a
     * navigation head ({@code product(%d)} / sweep / range spellings), and
     * what they date: null where the property goes to a class without dates. */
    record TemporalSpec(List<TypedSpec> dates, boolean sweep,
            @com.legend.base.Nullable MilestoningStrategy dimension) {}

    TemporalSpec statedBy(TypedMilestonedAccess access) {
        return stated(access.dates(), access.sweep(), classOf(access.source()), classOf(access));
    }

    /** {@code dates}, stated on a property that goes from {@code ownerFqn} to {@code targetFqn}. */
    TemporalSpec stated(List<TypedSpec> dates, boolean sweep, @com.legend.base.Nullable String ownerFqn,
            @com.legend.base.Nullable String targetFqn) {
        MilestoningStrategy dimension = targetFqn == null ? null : temporalStrategy(targetFqn);
        if (dimension == MilestoningStrategy.BITEMPORAL && dates.size() == 1) {
            // the one date of a class with two is what its owner lacks; an owner with both hands its processing date down
            dimension = ownerFqn != null && temporalStrategy(ownerFqn) == MilestoningStrategy.BUSINESS
                    ? MilestoningStrategy.PROCESSING : MilestoningStrategy.BUSINESS;
        }
        return new TemporalSpec(normalizeContextDates(dates), sweep, dimension);
    }

    static @com.legend.base.Nullable String classOf(TypedSpec n) {
        return Type.asClassType(n.info().type()) instanceof Type.ClassType c ? c.fqn() : null;
    }

    /** The dates {@code node}, an object of an {@code ownerFqn}'s a fetch reads, states for itself, by its property: a
     * date ({@code product(%2015-08-20){...}}), or every version ({@code productAllVersions{...}}). A qualifier's
     * arguments ({@code nameWithTitle('Mr')}) are none. */
    Map<String, TemporalSpec> statedBy(String ownerFqn, com.legend.compiler.spec.typed.TypedGraphTree node) {
        return node.sweep() || !node.args().isEmpty() && node.args().size() <= 2
                        && node.args().stream().allMatch(TemporalFrame::isDateTyped)
                ? Map.of(node.property(), stated(node.sweep() ? List.of() : node.args(), node.sweep(), ownerFqn,
                        ConstraintReads.targetOf(ownerFqn, node.property(), ctx)))
                : Map.of();
    }

    private static boolean isDateTyped(com.legend.compiler.spec.typed.TypedSpec a) {
        return a.info().type() instanceof Type.Primitive p
                && p.family() == Type.Primitive.Family.TEMPORAL;
    }

    /**
     * A temporal TARGET's pipeline filtered by its milestoning columns —
     * explicit spec (property-function dates) wins; else the dates in force
     * at its owner; else LOUD (the engine compiles this to an error too).
     */
    TypedSpec temporalTargetPipe(ClassSource parent, ClassSource target,
            String head, TypedSpec pipe) {
        MilestoningStrategy strat = temporalStrategy(target.classFqn());
        if (strat == null) {
            return pipe;
        }
        TemporalSpec spec = specs.get(head);
        if (spec != null && spec.sweep() && spec.dates().isEmpty()) {
            return DatedReads.everyVersion(ctx, pipe);   // propAllVersions(): the RAW extent, any dimension
        }
        if (strat == MilestoningStrategy.BITEMPORAL) {
            List<TypedSpec> dates = biTemporalDatesFor(head, parent);
            if (dates == null) {
                throw new MappingResolutionException("navigation '" + head
                        + "' to bi-temporal class '" + target.classFqn()
                        + "' requires processing and business dates",
                        target.classFqn());
            }
            if (singleVarChain(dates.get(0)) != null
                    || singleVarChain(dates.get(1)) != null) {
                // any OUTER-ROW dimension date (rooted at ANY outer var,
                // not just the immediate parent's bindings): per-dimension
                // split — outer dims DEFER (composed at the head's join
                // ON / hoisted sibling), literal dims stamp in-pipe
                // (engine testBiTemporalDateInjectionFromVarReference:
                // mixed literal+outer keeps the literal in the sub's
                // WHERE and the outer pair on the ON).
                return stampForClassOrDefer(pipe,
                        TemporalContext.bitemporal(dates.get(0),
                                dates.get(1)),
                        target.classFqn(), head);
            }
            return milestonedPipeByStrategy(
                    milestonedPipeByStrategy(pipe, dates.get(0),
                            MilestoningStrategy.PROCESSING, target.classFqn()),
                    dates.get(1), MilestoningStrategy.BUSINESS, target.classFqn());
        }
        if (spec != null) {
            if (spec.sweep()) {
                return rangeMilestonedPipe(pipe, spec.dates().get(0),
                        spec.dates().get(1), target.classFqn());
            }
            if (outerColumnDate(spec, parent) != null
                    || outerNavDate(head, parent) != null) {
                // OUTER-ROW date ($o.product($o.orderDate)): stamping the
                // target pipe would read $o out of scope — the caller
                // composes the window into the JOIN condition (form 1,
                // outerDatedJoinCond) or the outer frame's WHERE (form 2,
                // applyOuterNavDateFilters; engine :568/:569).
                return settled(pipe, strat, target.classFqn());
            }
            return milestonedPipe(pipe, spec.dates().get(0), target.classFqn());
        }
        // HANDED DOWN: the target takes its own dimension of the dates in
        // force at its owner, where the owner has dates to hand down (engine:
        // getMilestoningContextForQualifiedProperty builds a NEW context
        // at the dated hop that flows onward).
        TemporalContext own = temporalStrategy(parent.classFqn()) == null
                ? TemporalContext.NONE : inForceAt(head).of(strat);
        TypedSpec date = own.dateFor(strat);
        if (date != null) {
            return milestonedPipe(pipe, date, target.classFqn());
        }
        if (own.rangeAppliesTo(strat)) {
            return rangeMilestonedPipe(pipe,
                    java.util.Objects.requireNonNull(own.rangeStart(), "own.rangeStart()"),
                    java.util.Objects.requireNonNull(own.rangeEnd(), "own.rangeEnd()"),
                    target.classFqn());
        }
        throw new MappingResolutionException("navigation '" + head
                + "' to temporal class '" + target.classFqn() + "' requires a"
                + " milestoning date (property function argument, or a"
                + " propagated temporal context through temporal parents)",
                target.classFqn());
    }

    /** The hop's effective single-dimension date context: its chain-keyed
     * spec (non-sweep), else the propagated root context. Null = none. */
    /**
     * THE context in force at a hop (engine: one milestoning context per
     * cursor). Resolution order: the hop's chain-keyed SPEC (an explicit
     * property-function date builds a NEW context for its hop — MIL:
     * 846-868); else DIMENSION-PROJECTED inheritance from the parent hop
     * (audit 13: propagation fills a single-date target only from the
     * SAME stereotype, and a non-temporal target — which cannot carry a
     * context — clears it: the NotPropogated goldens); else the ROOT
     * context for HEAD hops only (audit 13 F5: the root date leaked
     * through non-temporal intermediates).
     */
    TemporalContext contextAt(@com.legend.base.Nullable String chainPrefix,
            String targetClassFqn, @com.legend.base.Nullable TemporalContext inherited) {
        MilestoningStrategy targetStrat = temporalStrategy(targetClassFqn);
        TemporalSpec stated = chainPrefix == null ? null : specs.get(chainPrefix);
        if (stated != null) {
            return stated.dates().isEmpty() ? TemporalContext.NONE
                    : inForceAt(java.util.Objects.requireNonNull(chainPrefix)).of(targetStrat);
        }
        TemporalContext own = inherited == null ? TemporalContext.NONE : inherited.of(targetStrat);
        return own.isEmpty() && chainPrefix != null && !chainPrefix.contains(".") ? root.of(targetStrat) : own;
    }

    /**
     * Filter joins whose RIGHT is a RAW milestoned table scan supporting
     * the context's OWN dimension by the hop context. Audit 13: (a) only
     * the matching dimension filters — a business date must never stamp
     * processing columns (engine relationalElementCanSupportStrategy:
     * unsupporting tables stay UNFILTERED); (b) only raw scans — a
     * composite right (a sub-nav pipeline) already carries ITS hop's
     * filter, double-stamping voided explicitly-dated sub-hops; (c) a
     * 2-date single-dimension context RANGE-filters (root .all(d1,d2)).
     *
     * <p>The navigations among them are left, each at its own date
     * already. An OUTER-READ context date cannot stamp a slot target
     * in-pipe ({@link #stampByOwnBlocks} skips it): its window is deferred
     * to the head's join-ON, which composes it over the slot's prefixed
     * milestone columns (the physical-slot form of
     * {@link #stampForClassOrDefer}).
     */
    TypedSpec filterMilestonedJoinTargets(TypedSpec n, JoinDates dates) {
        if (n instanceof TypedJoin j && dated(j)) {
            return j;
        }
        if (n instanceof TypedJoin j) {
            TypedSpec right = j.right();
            if (right instanceof TypedTableReference && j.prefix().filter(dates.hops()::containsKey).isEmpty()) {
                right = stampByOwnBlocks(right, dates.at(j.prefix()), "nested join target");
                if (dates.chain() != null && j.prefix().isPresent()) {
                    deferOuterSlotWindows(j.right(), dates.at(j.prefix()), dates.chain(), j.prefix().orElseThrow());
                }
            }
            return new TypedJoin(
                    filterMilestonedJoinTargets(j.left(), dates),
                    right, j.kind(), j.condition(), j.prefix(),
                    j.frameName(), j.info(),
                j.userCondition() /* rebuild */);
        }
        // SLOT form of the same rule (the view-propagation golden): an
        // UNEXPANDED slot's raw table target stamps by its own blocks —
        // the STAMP filter rides the slot and relocates onto the join
        // ON at expansion (onFormRelocate), landing the engine's
        // per-table-alias condition inside the view frame
        if (n instanceof com.legend.compiler.spec.typed.TypedJoinSlot js
                && js.target() instanceof TypedTableReference) {
            TypedSpec st = stampByOwnBlocks(js.target(), dates.tables(),
                    "slot join target");
            if (dates.chain() != null) {
                deferOuterSlotWindows(js.target(), dates.tables(), dates.chain(),
                        js.alias() + "_");
            }
            TypedSpec source = filterMilestonedJoinTargets(js.source(), dates);
            return st == js.target() && source == js.source() ? js
                    : new com.legend.compiler.spec.typed.TypedJoinSlot(
                            source, js.alias(), st, js.condition(), js.frameName(),
                            js.info());
        }
        // generic descent: slots nest under filters/maps in the pipe
        java.util.List<TypedSpec> kids = n.children();
        java.util.List<TypedSpec> mapped = new ArrayList<>(kids.size());
        boolean changed = false;
        for (TypedSpec k : kids) {
            TypedSpec m = filterMilestonedJoinTargets(k, dates);
            changed |= m != k;
            mapped.add(m);
        }
        return changed ? n.withChildren(mapped) : n;
    }

    /** Register deferred windows for a converted SLOT's raw table target
     * whose own-dimension context date is an OUTER read — mirrors the
     * {@link #stampByOwnBlocks} skip exactly: every dimension it skips
     * for out-of-scope reads defers here instead of dropping. */
    private void deferOuterSlotWindows(TypedSpec target, TemporalContext c,
            String chainPrefix, String prefix) {
        if (c.isEmpty()) {
            return;
        }
        String alias = prefix.endsWith("_")
                ? prefix.substring(0, prefix.length() - 1) : prefix;
        for (MilestoningStrategy dim : List.of(MilestoningStrategy.PROCESSING,
                MilestoningStrategy.BUSINESS)) {
            if (!tableHasBlock(target, dim) || c.rangeAppliesTo(dim)) {
                continue;
            }
            TypedSpec dimDate = c.dateFor(dim);
            if (dimDate != null && singleVarChain(dimDate) != null) {
                deferWindow(chainPrefix + "." + alias, dim, target, dimDate);
            }
        }
    }

    /** Any table scan in the pipeline carrying a SNAPSHOT milestoning block. */
    boolean hasSnapshotScan(TypedSpec pipeline) {
        if (pipeline instanceof TypedTableReference tr) {
            var ms = DatedReads.dates(ctx, tr).orElse(null);
            return ms != null
                    && ((ms.business() != null && ms.business().snapshotDate() != null)
                        || (ms.processing() != null
                                && ms.processing().snapshotDate() != null));
        }
        for (TypedSpec c : pipeline.children()) {
            if (hasSnapshotScan(c)) {
                return true;
            }
        }
        return false;
    }

    /** The for-each-date DATES column on the joined row — when set, the
     *  generated businessDate/processingDate reads THIS column (the
     *  engine projects the calendar date per row), overriding the
     *  table-derived sweep column. */
    private @com.legend.base.Nullable String forEachDateColumn;

    /** The for-each-date DATES column, or null outside that mode. */
    @com.legend.base.Nullable String forEachDateColumn() {
        return forEachDateColumn;
    }

    /** The generated milestone-struct leaf -> physical column map for the
     * pipe's root table, by the class's temporal dimension. */
    Map<String, String> milestoneColumnsOf(TypedSpec pipe, String classFqn) {
        MilestoningStrategy strat = temporalStrategy(classFqn);
        TypedTableReference root = rootTable(pipe);
        // a product's rows as they are deployed are of its datasets, which keep batches and no times
        var ms = strat == null ? null : DatedReads.ofAProduct(pipe) ? com.legend.model.IngestDefinition.KEPT_BY_BATCH
                : root == null ? null : DatedReads.dates(ctx, root).orElse(null);
        if (ms == null) {
            if (forEachDateColumn != null && strat != null) {
                return Map.of(strat == MilestoningStrategy.PROCESSING
                        ? GEN_PROCESSING_DATE : GEN_BUSINESS_DATE,
                        forEachDateColumn);
            }
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        if (forEachDateColumn != null && strat != null) {
            out.put(strat == MilestoningStrategy.PROCESSING
                    ? GEN_PROCESSING_DATE : GEN_BUSINESS_DATE,
                    forEachDateColumn);
        }
        if (strat != MilestoningStrategy.PROCESSING && ms.business() != null) {
            var b = ms.business();
            if (b.from() != null) {
                out.put("from", b.from());
            }
            if (b.thru() != null) {
                out.put("thru", b.thru());
            }
            if (b.snapshotDate() != null) {
                out.put("snapshotDate", b.snapshotDate());
            }
            // the GENERATED businessDate under a version sweep: the
            // INCLUSIVE endpoint is the date at which .all(d) returns the
            // version (engine allVersions goldens: THRU_IS_INCLUSIVE
            // reads thru_z)
            String gen = b.snapshotDate() != null ? b.snapshotDate()
                    : b.thruIsInclusive() ? b.thru() : b.from();
            if (gen != null) {
                out.putIfAbsent(GEN_BUSINESS_DATE, gen);
            }
        }
        if (ms.batches() != null) {
            // each is refused where it is read (Substitution.milestoneColumnRead)
            for (String time : List.of("in", "out", GEN_PROCESSING_DATE)) {
                out.put(time, DatedReads.NO_TIME);
            }
            for (String time : List.of("from", "thru")) {
                out.putIfAbsent(time, DatedReads.NO_TIME);
            }
        }
        if (strat != MilestoningStrategy.BUSINESS && ms.processing() != null) {
            var pr = ms.processing();
            if (pr.in() != null) {
                out.putIfAbsent("in", pr.in());
                out.putIfAbsent("from", pr.in());
            }
            if (pr.out() != null) {
                out.putIfAbsent("out", pr.out());
                out.putIfAbsent("thru", pr.out());
            }
            if (pr.snapshotDate() != null) {
                out.putIfAbsent("snapshotDate", pr.snapshotDate());
            }
            String gen = pr.snapshotDate() != null ? pr.snapshotDate()
                    : pr.outIsInclusive() ? pr.out() : pr.in();
            if (gen != null) {
                out.put(GEN_PROCESSING_DATE, gen);
            }
        }
        return out;
    }

    /** A DATE argument spelled as a temporal-context read
     * ({@code $this.businessDate} in a milestoned qualified property, or
     * any instance's businessDate/processingDate) IS the date in force at that
     * instance — normalize to it so the literal-only filters apply. */
    List<TypedSpec> normalizeContextDates(List<TypedSpec> dates) {
        List<TypedSpec> out = new ArrayList<>(dates.size());
        for (TypedSpec d : dates) {
            out.add(normalizeContextDate(d));
        }
        return out;
    }

    TypedSpec normalizeContextDate(TypedSpec d) {
        // let-bound variable date ($d after `let d = %2015-10-16`) —
        // resolve through the query-body env, transitively; a toOne wrap
        // around a resolvable variable drops with it. Unresolvable
        // variables pass through (downstream walls stay the honest
        // failure — never a silent guess).
        if (d instanceof com.legend.compiler.spec.typed.TypedVariable v) {
            TypedSpec bound = letEnv.get(v.name());
            if (bound != null) {
                return normalizeContextDate(bound);
            }
        }
        if (d instanceof com.legend.compiler.spec.typed.TypedNativeCall c
                && c.args().size() == 1
                && com.legend.builtin.Pure.isToOneCall(c.callee().qualifiedName())
                && c.args().get(0)
                        instanceof com.legend.compiler.spec.typed.TypedVariable iv
                && letEnv.containsKey(iv.name())) {
            return normalizeContextDate(letEnv.get(iv.name()));
        }
        if (d instanceof TypedPropertyAccess pa
                && (pa.property().equals("businessDate")
                        || pa.property().equals("processingDate"))
                // ONLY the GENERATED property on a temporal receiver — an
                // ordinary user property legally named businessDate must
                // not be rewritten (audit 10)
                && Type.asClassType(pa.source().info().type())
                        instanceof Type.ClassType rc
                && temporalStrategy(rc.fqn()) != null
                ) {
            TemporalContext at = inForceAt(pa.source());
            TypedSpec ctxD = pa.property().equals("businessDate")
                    ? at.business() : at.processing();
            if (ctxD != null) {
                return ctxD;
            }
        }
        // COMPUTED date ($this.businessDate->adjust(1, DAYS)): the context
        // read normalizes INSIDE the computation and the computation itself
        // rides to SQL (engine golden: dateadd(DAY, 1, '<ctx-date>')).
        if (d instanceof com.legend.compiler.spec.typed.TypedNativeCall call) {
            List<TypedSpec> na = new ArrayList<>(call.args().size());
            boolean changed = false;
            for (TypedSpec a : call.args()) {
                TypedSpec r = normalizeContextDate(a);
                changed |= r != a;
                na.add(r);
            }
            if (changed) {
                return new com.legend.compiler.spec.typed.TypedNativeCall(
                        call.callee(), na, call.info(), null);
            }
        }
        return d;
    }

    /** Explicit per-head property-function dates for the substitution. */
    Map<String, List<TypedSpec>> headTemporalDates() {
        Map<String, List<TypedSpec>> out =
                new LinkedHashMap<>();
        for (var e : specs.entrySet()) {
            if (!e.getValue().dates().isEmpty()) {
                out.put(e.getKey(), e.getValue().dates());
            }
        }
        return out;
    }

    /** Whether {@code join} is one a function makes of a dataset's rows: a part of the rows its class is mapped to, all of
     *  which are read at the class's own date ({@link DatedReads}), and no table the mapping joins to them. */
    private boolean dated(TypedJoin join) {
        return join.userCondition() && DatedReads.dataset(ctx, join) != null;
    }

    private boolean containsJoinToMilestoned(TypedSpec n, Set<Optional<String>> settled) {
        if (n instanceof TypedJoin j && dated(j)) {
            return false;
        }
        if (n instanceof TypedJoin j && settled.contains(j.prefix())) {
            return containsJoinToMilestoned(j.left(), settled);
        }
        if (n instanceof TypedJoin j
                && (tableHasBlock(j.right(), MilestoningStrategy.BUSINESS)
                        || tableHasBlock(j.right(), MilestoningStrategy.PROCESSING))) {
            return true;
        }
        for (TypedSpec c : n.children()) {
            if (containsJoinToMilestoned(c, settled)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The SOLE 2-arg overload of {@code fqn} ({@code and}/{@code equal}) —
     * loud if the catalog ever gains a second one, so a reorder can never
     * silently stamp a different signature.
     */
    /** The FOR-EACH-DATE extent (engine getAllForEachDate,
     *  golden testGetAllForEachDate.pure:85): the resolved DATES relation
     *  cross-joins the class extent and the milestoning window stamps the
     *  JOINED row, its date operand reading the dates COLUMN off the same
     *  stamp row var — {@code from <= d.date and thru > d.date} per date.
     *  The block comes from the BASE pipe's root table (rootTable on the
     *  joined pipe would find the DATES side and silently skip); the
     *  generated businessDate registers as the dates column
     *  ({@link #milestoneColumnsOf}). */
    TypedSpec forEachDatePipe(TypedSpec base, TypedSpec datesRel,
            String classFqn) {
        MilestoningStrategy strategy = temporalStrategy(classFqn);
        if (strategy == null) {
            throw new MappingResolutionException("getAllForEachDate of '"
                    + classFqn + "': the class declares no temporal"
                    + " stereotype", classFqn);
        }
        if (strategy == MilestoningStrategy.BITEMPORAL) {
            throw new MappingResolutionException("getAllForEachDate of the"
                    + " bi-temporal class '" + classFqn
                    + "' is not supported yet", classFqn);
        }
        if (!(Type.relationSchema(datesRel.info().type()) instanceof Type.RelationType dRow)
                || dRow.columns().size() != 1) {
            throw new MappingResolutionException("getAllForEachDate of '"
                    + classFqn + "': the dates argument must resolve to a"
                    + " ONE-column relation", classFqn);
        }
        requireOneDate(base, strategy);
        base = settled(base, strategy, classFqn);
        Type.Column dCol = dRow.columns().get(0);
        Type.RelationType bRow = Type.requireRelationSchema(base.info().type());
        java.util.List<Type.Column> joinedCols =
                new java.util.ArrayList<>(dRow.columns());
        joinedCols.addAll(bRow.columns());
        Type.RelationType joinedRow = new Type.RelationType(joinedCols);
        var one = Multiplicity.Bounded.ONE;
        ExprType boolT = new ExprType(Type.Primitive.BOOLEAN, one);
        TypedLambda onTrue = new TypedLambda(
                java.util.List.of("_fed_d", "_fed_p"),
                java.util.List.of(
                        new com.legend.compiler.spec.typed.TypedCBoolean(
                                true, boolT)),
                new ExprType(new Type.FunctionType(
                        java.util.List.of(new Type.Param(dRow, one),
                                new Type.Param(bRow, one)),
                        new Type.Param(Type.Primitive.BOOLEAN, one)), one));
        var kind = new com.legend.compiler.spec.typed.TypedEnumValue(
                "meta::pure::functions::relation::JoinKind", "LEFT",
                new ExprType(new Type.EnumType(
                        "meta::pure::functions::relation::JoinKind"), one));
        TypedSpec joined = new com.legend.compiler.spec.typed.TypedJoin(
                datesRel, base, kind, onTrue, java.util.Optional.empty(),
                null, new ExprType(joinedRow,
                        Multiplicity.Bounded.ZERO_MANY),
                false /* stamp-join synth */);
        TypedSpec dateRead = new TypedPropertyAccess(
                new com.legend.compiler.spec.typed.TypedVariable(
                        STAMP_ROW_VAR, new ExprType(joinedRow, one)),
                dCol.name(), new ExprType(dCol.type(), one));
        TypedTableReference baseRoot = rootTable(base);
        var baseMs = baseRoot == null ? null
                : DatedReads.dates(ctx, baseRoot)
                        .orElse(null);
        if (baseMs == null) {
            throw new MappingResolutionException("getAllForEachDate of '"
                    + classFqn + "': the mapped table declares no"
                    + " milestoning block", classFqn);
        }
        forEachDateColumn = dCol.name();
        return stampWithBlock(joined, dateRead, strategy, classFqn,
                baseRoot, baseMs);
    }

    private TypedSpec cmpCall(String fqn, TypedSpec a, TypedSpec b,
            ExprType out) {
        var fns = ctx.findFunction(fqn).stream()
                .filter(f -> f.parameters().size() == 2)
                .toList();
        if (fns.size() != 1) {
            throw new IllegalStateException("resolver bug: expected exactly"
                    + " one 2-arg overload of " + fqn + ", found " + fns.size());
        }
        return new TypedNativeCall(fns.get(0),
                List.of(a, b), out);
    }

    /**
     * The Date×Date comparison overload of {@code fqn} — pinned by
     * parameter TYPE, never catalog order (the comparison family carries
     * Date, Number, String and Boolean overloads).
     */
    private TypedSpec dateCmpCall(String fqn, TypedSpec a, TypedSpec b,
            ExprType out) {
        // every temporal window comparison passes here — the single
        // stamping choke for the date operand's print channel
        b = stampTemporalAdjust(b);
        var fn = ctx.findFunction(fqn).stream()
                .filter(f -> f.parameters().size() == 2
                        && f.parameters().stream().allMatch(p ->
                                Type.Primitive.DATE
                                        .equals(p.type())))
                .findFirst().orElseThrow(() -> new IllegalStateException(
                        "resolver bug: no Date,Date overload of " + fqn));
        return new TypedNativeCall(fn,
                List.of(a, b), out);
    }
}
