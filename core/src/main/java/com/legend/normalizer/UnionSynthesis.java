// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.BodyBuilder;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.builtin.Pure;
import com.legend.compiler.ModelBuilder;
import com.legend.error.UnsupportedMappingException;
import com.legend.protocol.TypeExpression;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.DatabaseDefinition;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.PropertyMapping;
import com.legend.model.RelationalOperation;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** An operation set's function, a union's or an inheritance's, and the member sets it stacks. */
final class UnionSynthesis {

    private UnionSynthesis() {}

    /** THE STACK (legacy routes as composition, design §9/§11): an
     * operation's function is its members' functions concatenated —
     * {@code m1() -> concatenate(m2()) -> …} in member order, nothing else.
     * The query side builds the union from the arms (ClassSources' stack
     * builder); the normalizer publishes nothing about them. */
    private static TypedSpec stackBody(BodyBuilder b, List<NamedSet> members) {
        TypedSpec out = null;
        for (NamedSet m : members) {
            TypedSpec call = b.function(m.function());
            out = out == null ? call : b.concatenate(out, call);
        }
        return java.util.Objects.requireNonNull(out, "an operation with no members");
    }

    static String routedUnderTwoOwners(String prop, String prior, String ownerCls, String mapping) {
        return "property '" + prop + "' is routed under two owners, '" + prior
                + "' and '" + ownerCls + "', in one class mapping; routes are keyed"
                + " by property name; mapping=" + mapping;
    }

    /** The class line {@code at}'s property is declared to hold, where the model has it; else null. */
    static @com.legend.base.Nullable String classOf(@com.legend.base.Nullable Declared declared, int at) {
        return declared != null && declared.type(at) instanceof TypeExpression.NameRef ? declared.held(at).cls()
                : null;
    }

    /** Whether {@code line} goes to the root set of {@code target}: the set it names, else the one of the default id,
     *  else, where the mapping has none, the root itself. */
    static boolean toRootOf(ResolvedMapping md, String target, PropertyMapping.Join line) {
        ClassMapping set = md.set(line.targetSetId() != null ? line.targetSetId()
                : com.legend.model.SetId.defaultFor(target));
        return set == null ? line.targetSetId() == null && md.root(target) != null
                : set.className().equals(target) && md.isRootOrSole(set);
    }

    /**
     * The member sets of {@code u}, resolved by set id across includes: each maps the operation's class or a
     * subclass (a stray id landing on an unrelated class with coincidental property names would union unrelated
     * rows), which is refused. A member the expansion cannot stack yet (a Pure set's mixed-kind union, a missing
     * set) is a gap of lite's, and ends the members found.
     */
    static Members membersOf(ResolvedMapping md, ClassMapping.Union u, ModelBuilder model) {
        List<NamedSet> members = new ArrayList<>(u.memberSetIds().size());
        for (String setId : u.memberSetIds()) {
            ClassMapping member = md.set(setId);
            if (!(member instanceof ClassMapping.Relational) && !(member instanceof ClassMapping.RelationFunction)) {
                if (member instanceof ClassMapping.Pure) {
                    // a Pure member's relation exists only at resolve time: the member list is kept for the
                    // resolver's arms, and the class's function withheld (docs/XSTORE_LEG.md, route b)
                    return Members.gap("Operation union member set '" + setId + "' of class '"
                          + u.className() + "' is a Pure (M2M) set \u2014 the mixed-kind"
                          + " union extent synthesizes at the resolver; mapping="
                          + md.qualifiedName(), true);
                }
                return Members.gap("Operation union member set '" + setId + "' of class '"
                      + u.className() + "' is " + (member == null ? "missing"
                              : "not a Relational or Relation(~func) set")
                      + "; mapping=" + md.qualifiedName(), false);
            }
            if (!model.knowledge().isSubtype(member.className(), u.className())) {
                throw MappingReferences.refused(MappingReferences.unionMemberUnrelated(setId,
                        member.className(), u.className(), md.qualifiedName()));
            }
            members.add(NamedSet.seen(member, md, model));
        }
        return Members.of(members);
    }

    /**
     * The member sets of an operation set as its mapping sees them, found where the mapping's record is written
     * and read where its function and the routes to it are. {@code gap}: why lite cannot stack them yet, the
     * members as far as they were found; {@code mixed}: the member it stops at is a Pure set.
     */
    record Members(List<NamedSet> sets, List<String> ids, @com.legend.base.Nullable String gap, boolean mixed)
            implements Resolved {

        static Members of(List<NamedSet> sets) {
            List<String> ids = new ArrayList<>(sets.size());
            for (NamedSet set : sets) {
                ids.add(set.id());
            }
            return new Members(List.copyOf(sets), ids, null, false);
        }

        static Members gap(String gap, boolean mixed) {
            return new Members(List.of(), List.of(), gap, mixed);
        }

        /** The members, each of which can be stacked; lite's gap where one cannot. */
        List<NamedSet> stacked() {
            if (gap != null) {
                throw new UnsupportedMappingException(gap);
            }
            return sets;
        }
    }

    /**
     * An Operation UNION class mapping: the extent is UNION ALL of the
     * member sets. Each member synthesizes its own pipeline+fields; the
     * SHARED SCALAR properties (declared type not a model class) project to
     * property-named columns, the projections concatenate, and one map
     * terminal reads the aligned row. Properties outside the shared set are
     * absent from the binding table — demanding one is loud downstream.
     */
    static TypedSpec synthUnion(BodyBuilder b, ResolvedMapping md, ClassMapping.Union u) {
        if (u.memberSetIds().isEmpty()) {
            throw new UnsupportedMappingException(
                    "Operation union with no member sets; class="
                  + u.className() + ", mapping=" + md.qualifiedName());
        }
        return stackBody(b, md.members(u).stacked());
    }

    /** What the resolver asks of {@code u}'s class: its sets where one of them is Pure, and its rows' keys. */
    static void recordFacts(ResolvedMapping md, ClassMapping.Union u, MappingLedger ledger) {
        Members found = md.members(u);
        if (u.memberSetIds().isEmpty()) {
            return;
        }
        if (found.mixed() && md.isRootOrSole(u)) {
            ledger.mixedUnions.put(u.className(), List.copyOf(u.memberSetIds()));
        }
        if (found.gap() == null) {
            recordKeyThreads(u.className(), found.sets(), md.views(), ledger);
        }
    }

    /** What the resolver asks of {@code ih}'s class: its rows' keys. The rows of one member have its own. */
    static void recordFacts(ResolvedMapping md, ClassMapping.Inheritance ih, MappingLedger ledger) {
        List<NamedSet> members = md.members(ih).sets();
        if (members.size() > 1) {
            recordKeyThreads(ih.className(), members, md.views(), ledger);
        }
    }

    /**
     * Inheritance Operation: the extent is the UNION of every Relational
     * set mapped for the class's SUBCLASSES (transitively; nested
     * union/inheritance operations expand to their concrete members).
     * Queries on the base class can only touch base-class-typed properties,
     * so the shared-property projection over the base owner is exactly the
     * engine's router semantics.
     */
    static TypedSpec synthInheritance(BodyBuilder b, ResolvedMapping md,
            ClassMapping.Inheritance ih, Set<String> mapped) {
        // ENGINE ALGORITHM (router_operations.pure getMappedLeafTypes) —
        // the ordered member enumeration is SHARED with route
        // classification (inheritanceMembers): ordinal alignment by
        // construction.
        List<NamedSet> members = md.members(ih).stacked();
        if (members.isEmpty()) {
            throw new UnsupportedMappingException(
                    "inheritance Operation for '" + ih.className()
                    + "' finds no mapped subclass sets; mapping="
                    + md.qualifiedName());
        }
        if (members.size() == 1) {
            // the sole member's own synthesis is the class's function (no
            // stack); the binding names the one arm
            return MappingNormalizer.synthRelational(b, md, (ClassMapping.Relational) members.get(0).set(), mapped);
        }
        // a SINGLE-TABLE hierarchy (every member over one bare table) is
        // the same stack: the builder reads the arms' shared table and
        // scans it once (StackBuilder.collapsedTable) — no policy here
        return stackBody(b, members);
    }

    /** The member sets of the inheritance operation {@code ih} as {@code md} sees them, or lite's gap. */
    static Members membersOf(ResolvedMapping md, ClassMapping.Inheritance ih, ModelBuilder model) {
        try {
            return Members.of(inheritanceMembers(md, ih, model).stream().map(set -> NamedSet.seen(set, md, model))
                    .toList());
        } catch (UnsupportedMappingException gap) {
            return Members.gap(String.valueOf(gap.getMessage()), false);
        }
    }

    /**
     * The ORDERED member Relational sets of an inheritance op — ONE
     * enumeration shared by {@link #synthInheritance} (concatenate thread
     * order) and route classification (ordinal computation), so the
     * ordinals align BY CONSTRUCTION (misalignment = silently wrong rows).
     */
    private static List<ClassMapping.Relational> inheritanceMembers(
            ResolvedMapping md, ClassMapping.Inheritance ih,
            ModelBuilder model) {
        LinkedHashSet<ClassMapping> chosen = new LinkedHashSet<>();
        collectInheritanceMembers(md, ih.className(), model, chosen);
        List<ClassMapping.Relational> members = new ArrayList<>();
        for (ClassMapping cm : chosen) {
            switch (cm) {
                case ClassMapping.Relational mr -> members.add(mr);
                case ClassMapping.Union u2 -> {
                    for (String setId : u2.memberSetIds()) {
                        if (md.set(setId) instanceof ClassMapping.Relational mr2) {
                            members.add(mr2);
                        } else {
                            throw new UnsupportedMappingException(
                                    "inheritance member union set '" + setId
                                    + "' is not a Relational set; mapping="
                                    + md.qualifiedName());
                        }
                    }
                }
                default -> throw new UnsupportedMappingException(
                        "inheritance Operation member for '" + cm.className()
                        + "' is a " + cm.getClass().getSimpleName()
                        + " mapping — not supported yet; mapping="
                        + md.qualifiedName());
            }
        }
        return members;
    }

    /** The engine's leaf-most-root member selection for an inheritance op. */
    static void collectInheritanceMembers(ResolvedMapping md,
            String base, ModelBuilder model, Set<ClassMapping> chosen) {
        // the strict subtree of base, the model's classes in the model's order and then the natives (a mapped
        // metaclass's subclasses): the order the rosters pin the members in
        java.util.Set<String> subtree = model.knowledge().subtree(base);
        List<String> subs = new ArrayList<>(subtree.size());
        model.classesInOrder(subtree).forEach(subs::add);
        if (subs.size() < subtree.size()) {     // the others are natives
            for (ClassDefinition nc : com.legend.builtin.Pure.allNativeClasses()) {
                if (subtree.contains(nc.qualifiedName()) && !subs.contains(nc.qualifiedName())) {
                    subs.add(nc.qualifiedName());
                }
            }
        }
        // a leaf has no subclass at all (every subclass of a member of the
        // subtree is itself in the subtree)
        List<String> leaves = subs.stream()
                .filter(c -> model.knowledge().directSubtypes(c).isEmpty())
                .toList();
        for (String leaf : leaves) {
            // nearest mapped ancestor at or above the leaf, STRICTLY below base
            ArrayDeque<String> level = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            level.add(leaf);
            outer:
            while (!level.isEmpty()) {
                int n = level.size();
                for (int i = 0; i < n; i++) {
                    String c = level.poll();
                    if (!seen.add(c) || c.equals(base)) {
                        continue;
                    }
                    // STRICTLY BELOW base means inside base's subtree: a
                    // multiple-inheritance leaf (EmbeddedSetImplementation
                    // extends InstanceSetImplementation, PropertyMapping)
                    // also climbs its OTHER parent chain, which leaves the
                    // subtree and, meeting another inheritance-mapped
                    // class, recursed back here forever (the generated
                    // prelude's mapping shapes exposed it, 2026-09-04)
                    if (!subtree.contains(c)) {
                        continue;
                    }
                    ClassMapping cm = md.root(c);
                    if (cm != null) {
                        if (cm instanceof ClassMapping.Inheritance) {
                            collectInheritanceMembers(md, c, model, chosen);
                        } else {
                            chosen.add(cm);
                        }
                        break outer;
                    }
                    ClassDefinition cd = model.knowledge().hierarchyClass(c).orElseThrow(() -> new IllegalStateException("F7.8: class unresolved at UnionSynthesis#3 (this default NEVER fired on the corpus census; a miss here is a real model gap): " + c));
                    if (cd != null) {
                        for (TypeExpression sup : cd.superClasses()) {
                            if (sup instanceof TypeExpression.NameRef nr) {
                                level.add(nr.name());
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * THE TABLE KEY OF A SINGLE-TABLE HIERARCHY IS SHARED: a member's key
     * column that is its main table's sole PRIMARY KEY spells
     * {@code <col>__pk} for EVERY member (never member-suffixed) — the
     * merged scan projects it ONCE, ungated (a primary key names at most
     * its own row, whatever the row's kind), so a routed navigation's
     * per-member disjuncts collapse to one plain equality the database
     * can index (H2 rescanned a CASE-gated, OR-joined UNION extent per
     * outer row — ten typeInference tests at 9–18s, 2026-09-02).
     */
    static final String TABLE_KEY_SUFFIX = "__pk";

    /**
     * PER-ARM inbound mid steps (push-into-arm, engine
     * unionOfViews2/JoinSequenceInProperty behavior): the route's chain
     * walked from the TARGET member's table BACK through the mids (all
     * hops but the FIRST, reversed), each joined inside the member
     * thread. The first hop's condition reads the last mid's row.
     */
    static Arm inboundArm(Pipeline p, ResolvedSet.Chain chain,
            String prop, StoreRelation member, ResolvedMapping md) {
        TypedSpec rows = member.rows(p.b, p.views);
        RelOpTranslator.PipelineView outside = RelOpTranslator.PipelineView.outside(true, md.names());
        String prevTable = member.table();
        DatabaseDefinition.ViewDefinition prevView = member.view();
        String prevAlias = null;
        for (int h = chain.written().size() - 1; h >= 1; h--) {
            ModelBuilder.IndexedJoin joined = chain.join(h);
            Landing landing = chain.landing(h);
            String join = chain.written().get(h).joinName();
            String back = joined.landsOn(prevTable);
            String midTgt = back != null ? back : MappingNormalizer.determineTargetTable(joined.on(), prevTable, join,
                    prop, h, md.qualifiedName());
            DatabaseDefinition.ViewDefinition midView = midTgt.equals(prevTable) ? prevView
                    : landing == null ? null : landing.view(joined, midTgt);
            JoinChainEmission.Joined hop = new JoinChainEmission.Joined(join, joined.on(), prevTable, prevAlias, midTgt,
                    outside);
            String midAlias = "nl__" + prop + "__inb__" + join;
            rows = p.b.join(rows, midAlias, null, midView != null ? p.views.rows(p.b, midView)
                    : p.b.table(java.util.Objects.requireNonNull(chain.db(h)), midTgt), (s, t) -> hop.on(p.b, s, t));
            prevTable = midTgt;
            prevView = midView;
            prevAlias = midAlias;
        }
        return new Arm(rows, prevTable, java.util.Objects.requireNonNull(prevAlias, "a chain of several hops"));
    }

    /** {@code rows}: the member's, with every table between beside them; {@code alias}: the slot the first hop lands
     *  on, of {@code table}. */
    record Arm(TypedSpec rows, String table, String alias) {
    }

    /**
     * The union's OWN shared table keys (B3.1: decided from the members
     * alone, no inbound scan): members over ONE main table whose sole
     * PRIMARY KEY the threads project once, ungated, as
     * {@code <col>__pk_<table>} (TABLE_KEY_SUFFIX) — the row identity a
     * cast re-root joins on (CastReRoot) and the plain indexable key of a
     * single-table hierarchy. (db, canonical table, key) &rarr; the first
     * member over it.
     */
    private static Map<List<String>, Integer> ownSharedKeys(List<NamedSet> members) {
        Map<List<String>, List<Integer>> byTable = new LinkedHashMap<>();
        for (int o = 0; o < members.size(); o++) {
            StoreRelation main = members.get(o).main();
            List<String> key = main == null ? List.of() : main.primaryKey();
            // a composite key stays member-suffixed
            if (main != null && key.size() == 1) {
                byTable.computeIfAbsent(List.of(main.db(), main.table(), key.get(0)), k -> new ArrayList<>()).add(o);
            }
        }
        Map<List<String>, Integer> out = new LinkedHashMap<>();
        for (var en : byTable.entrySet()) {
            if (en.getValue().size() > 1) {
                out.put(en.getKey(), en.getValue().get(0));
            }
        }
        return out;
    }

    /** The PRE-PASSED records of the closure: a set that extends another
     * navigates with the routes it INHERITED, and names its keys by its
     * own id (the navigator side reads the flattened record too). */
    static List<LegacyMappingDefinition> prePassedClosure(ResolvedMapping md,
            Map<String, ResolvedMapping> resolved) {
        List<LegacyMappingDefinition> records = new ArrayList<>();
        for (LegacyMappingDefinition m : md.closure()) {
            ResolvedMapping r = resolved.get(m.qualifiedName());
            records.add(r != null ? r.raw() : m);
        }
        return records;
    }

    /**
     * IMPORT DATA FLOW (engine {@code pureToSQLQuery_union.pure:140–150},
     * {@code resolvePrimaryKey} helperFunctions.pure:439–454): every member thread
     * projects its set's PRIMARY KEY — the declared {@code ~primaryKey}
     * columns of the main table, else the table's PRIMARY KEY — as
     * {@code <col>_<ordinal>} (NULL in the other members' threads), the
     * union's row identity across members (a SHARED table key is projected
     * once as {@code <col>__pk_<table>} and is not doubled here). The
     * {@code (name, kind)} facts are recorded on the ledger; the stack
     * builder projects the threads from them and the execute option
     * surfaces them as result columns ({@code ModelContext.unionKeyThreads}).
     */
    private static void recordKeyThreads(String className, List<NamedSet> members, LiftedViews views,
            MappingLedger ledger) {
        Map<List<String>, Integer> sharedKeys = ownSharedKeys(members);
        List<com.legend.model.KeyThread> threads = new ArrayList<>();
        for (int o = 0; o < members.size(); o++) {
            StoreRelation main = members.get(o).main();
            if (main == null || !(members.get(o).set() instanceof ClassMapping.Relational mr)) {
                continue;   // a Relation(~func) member has no key table
            }
            for (String col : memberPrimaryKey(mr, main)) {
                if (sharedKeys.containsKey(List.of(main.db(), main.table(), col))) {
                    continue;
                }
                threads.add(new com.legend.model.KeyThread(col + "_" + o, main.kind(col, views), col, o));
            }
        }
        // the SHARED table keys ride the same fact (ordinal -1): the stack
        // builder projects them once per member over the keyed table
        for (var sk : sharedKeys.entrySet()) {
            String db = sk.getKey().get(0);
            String table = sk.getKey().get(1);
            String col = sk.getKey().get(2);
            StoreRelation keyed = java.util.Objects.requireNonNull(members.get(sk.getValue()).main());
            threads.add(new com.legend.model.KeyThread(sharedKeyName(table, col), keyed.kind(col, views), col, -1, db,
                    table));
        }
        ledger.unionKeyThreads.put(className, List.copyOf(threads));
    }

    /** A member set's primary key on its MAIN table: the declared
     * {@code ~primaryKey} plain column refs of that table, else the table's
     * PRIMARY KEY columns in declaration order (engine resolvePrimaryKey). */
    private static List<String> memberPrimaryKey(ClassMapping.Relational mr, StoreRelation main) {
        List<String> declared = new ArrayList<>();
        for (RelationalOperation op : mr.primaryKey()) {
            if (op instanceof RelationalOperation.ColumnRef cr
                    && MappingNormalizer.canonicalTable(cr.table()).equals(main.table())) {
                declared.add(cr.column());
            }
        }
        return declared.isEmpty() ? main.primaryKey() : declared;
    }

    /** The projected name of a shared table key: {@code <col>__pk_<table>}
     * (the table disambiguates two hierarchies whose keys share a name). */
    static String sharedKeyName(String table, String col) {
        return col + TABLE_KEY_SUFFIX + "_" + table.replaceAll("[^A-Za-z0-9_]", "_");
    }

}
