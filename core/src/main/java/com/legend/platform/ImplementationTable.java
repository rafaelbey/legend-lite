// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.platform;
import com.legend.model.FunctionId;

import com.legend.builtin.NativeFn;
import com.legend.model.ClassMember;
import com.legend.model.Function;
import com.legend.model.FunctionDefinition;
import com.legend.model.NativeFunctionDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * WHAT EXECUTES EVERY DECLARATION: one {@link Implementation} per
 * {@link FunctionId} of a {@link DeclarationTable}, total by construction
 * (platform architecture untangle, step 2).
 *
 * <p>Built ONLY from explicit {@link Registrations}, each read exactly: a
 * lowering registry's key is matched to the catalog definition that generated
 * it (whole key, never parsed); a family member's overloads ARE definitions; a
 * form, a wall, a walled body and a subsumed program name exact FQNs, and apply
 * to every declaration there. A declaration no registration names takes the
 * default of its kind — {@code Unimplemented} when it is a native; when it has a
 * body, {@code Body}, unless the catalog declares a function at its FQN or the
 * platform implements one there in its own Pure ({@link Implementation.PlatformPure},
 * by id): then it is a version of a function the platform declares, with no row of
 * its own, and is {@link Implementation.Reason#NO_ROW refused} — upstream's body is
 * the spec, never the platform's implementation — unless a decision names its id
 * ({@code Registrations.upstreamBodies}, {@code refusedVersions}). This table is the one authority (build rebuild
 * Phase 3): the compiler's by-name suppressions (the PCT rule, the platform-owned
 * list) are gone, and every declaration at an FQN is a candidate.
 *
 * <p>A registration that names nothing the table declares is DANGLING; two
 * registrations that cannot both hold (a refusal and an implementation on one
 * id, two forms on one id) are CONFLICTS. Both are reported, never resolved
 * silently.
 *
 * <p>A table is built whole ({@link #build}): a value, as the lowering's table over the catalog alone is. A model's
 * table is answered when asked ({@link #asked}): its row for an id is the whole table's, decided for that id the first
 * time it is asked and kept. Both decide a row by one rule ({@link #decide}) from the registrations' rules ({@link
 * Rules}, derived when a table is made: 0.08 ms); a compile asks about the few bodies its calls reach (72 of the
 * 3,096 a 1,570-element model's table holds, all 72 the model's own), where the whole table cost a request 6 to 11 ms
 * (2026-12-20, {@code docs/designs/2026-12-20-function-tables-on-demand.md}). What only the whole table answers ({@link
 * #rows}, {@link #dangling}, {@link #conflicts}, {@link #memberWalls}) builds it, once.
 */
public abstract sealed class ImplementationTable permits ImplementationTable.Whole, ImplementationTable.Asked {

    private ImplementationTable() {
    }

    /**
     * THE REGISTRATIONS' RULES, by id and by name, derived once a table: what {@link #decide} reads for
     * a declaration, whichever table asks. A form, a wall, a walled body and a subsumed program name an FQN and apply
     * to every declaration there; a lowering key, a family's overload, a refused version, the platform's own Pure and
     * an upstream body name an id.
     */
    private static final class Rules {
        final Registrations from;
        final Map<FunctionId, Set<Implementation.Position>> positions = new java.util.HashMap<>();
        final Map<FunctionId, Set<Class<? extends NativeFn.Member>>> families = new java.util.HashMap<>();
        /** each FQN's form: the last registered there (two forms on one declaration are a conflict, reported by
         *  {@link #build}) */
        final Map<String, CoreFn> forms = new java.util.HashMap<>();
        /** each FQN's refusal: a walled native's, then a walled body's, then a subsumed program's, the later kept */
        final Map<String, Implementation.Refused> refusedAt = new java.util.HashMap<>();
        final Map<FunctionId, Implementation.Refused> refusedVersions = new java.util.HashMap<>();
        /** the FQNs the catalog declares a function at */
        final Set<String> catalogFqns = new java.util.HashSet<>();

        Rules(Registrations r) {
            from = r;
            for (var e : r.loweringKeys().entrySet()) {
                for (FunctionId id : e.getValue()) {
                    positions.computeIfAbsent(id, k -> EnumSet.noneOf(Implementation.Position.class)).add(e.getKey());
                }
            }
            for (var family : r.families().entrySet()) {
                for (NativeFunctionDefinition o : family.getValue()) {
                    families.computeIfAbsent(FunctionId.of(o), k -> new LinkedHashSet<>()).add(family.getKey());
                }
            }
            for (var e : r.forms().entrySet()) {
                for (String fqn : e.getValue()) {
                    forms.put(fqn, e.getKey());
                }
            }
            for (var e : r.walledNatives().entrySet()) {
                refusedAt.put(e.getKey(), new Implementation.Refused(Implementation.Reason.CANNOT_IMPLEMENT, e.getValue()));
            }
            for (var wall : r.walledBodies().entrySet()) {
                refusedAt.put(wall.getKey(), new Implementation.Refused(reason(wall.getValue()), wall.getValue().why()));
            }
            for (String fqn : r.subsumed()) {
                refusedAt.put(fqn, new Implementation.Refused(Implementation.Reason.MOOT,
                        "subsumed: its value is never needed on this platform"));
            }
            for (var e : r.refusedVersions().entrySet()) {
                refusedVersions.put(e.getKey(), new Implementation.Refused(reason(e.getValue()), e.getValue().why()));
            }
            for (NativeFunctionDefinition n : r.catalog()) {
                catalogFqns.add(n.qualifiedName());
            }
        }

        private static Implementation.Reason reason(WalledBodies.Wall wall) {
            return switch (wall.kind()) {
                case ENGINE_MACHINERY -> Implementation.Reason.ENGINE_MACHINERY;
                case CANNOT_IMPLEMENT -> Implementation.Reason.CANNOT_IMPLEMENT;
            };
        }
    }

    /** The table over {@code declarations}, from {@code registrations}. */
    public static ImplementationTable build(DeclarationTable declarations, Registrations registrations) {
        return wholeOf(declarations, new Rules(registrations));
    }

    /** The table over {@code declarations}, from {@code registrations}, each row the whole table's, decided when it is
     *  asked. */
    public static ImplementationTable asked(DeclarationTable declarations, Registrations registrations) {
        return new Asked(declarations, new Rules(registrations));
    }

    private static Whole wholeOf(DeclarationTable declarations, Rules rules) {
        Registrations registrations = rules.from;
        List<String> dangling = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();
        List<String> memberWalls = new ArrayList<>();

        // the lowering registers by identity (execution plan step 2): a key is
        // a declaration's id, matched whole against the declaration table
        for (var e : registrations.loweringKeys().entrySet()) {
            for (FunctionId id : e.getValue()) {
                if (declarations.get(id) == null) {
                    dangling.add(e.getKey() + " " + id);
                }
            }
        }

        // the implementer families: each member's overloads ARE definitions
        for (var family : registrations.families().entrySet()) {
            for (NativeFunctionDefinition o : family.getValue()) {
                FunctionId id = FunctionId.of(o);
                if (declarations.get(id) == null) {
                    dangling.add(family.getKey().getSimpleName() + " " + id);
                }
            }
        }

        // the language forms: every overload at each FQN a form owns; two forms on one declaration a conflict
        Map<FunctionId, CoreFn> forms = new LinkedHashMap<>();
        for (var e : registrations.forms().entrySet()) {
            for (String fqn : e.getValue()) {
                List<Function> at = declarations.at(fqn);
                if (at.isEmpty()) {
                    dangling.add("CoreFn." + e.getKey().name() + " " + fqn);
                }
                for (Function f : at) {
                    CoreFn prior = forms.put(FunctionId.of(f), e.getKey());
                    if (prior != null && prior != e.getKey()) {
                        conflicts.add(FunctionId.of(f) + ": forms " + prior + " and " + e.getKey());
                    }
                }
            }
        }

        // the refusals: a name that declares nothing is dangling; a walled CLASS MEMBER body (a lifted derived
        // property or constraint), not a function declaration, is reported apart
        for (String fqn : registrations.walledNatives().keySet()) {
            if (declarations.at(fqn).isEmpty()) {
                dangling.add("walled native " + fqn);
            }
        }
        for (String fqn : registrations.walledBodies().keySet()) {
            if (declarations.at(fqn).isEmpty()) {
                memberWalls.add(fqn);
            }
        }
        for (String fqn : registrations.subsumed()) {
            if (declarations.at(fqn).isEmpty()) {
                dangling.add("subsumed " + fqn);
            }
        }

        // the platform's own Pure: an id the table does not declare is dangling
        for (FunctionId id : registrations.platformPure()) {
            if (declarations.get(id) == null) {
                dangling.add("platform's own Pure " + id);
            }
        }
        Set<String> platformPureFqns = platformPureFqns(declarations, registrations);
        // the decisions on the other versions at those names, by id
        for (FunctionId id : registrations.upstreamBodies().keySet()) {
            if (!(declarations.get(id) instanceof FunctionDefinition)) {
                dangling.add("upstream body " + id);
            }
        }
        for (FunctionId id : registrations.refusedVersions().keySet()) {
            if (declarations.get(id) == null) {
                dangling.add("refused version " + id);
            }
        }

        // one row per declaration
        Map<FunctionId, Implementation> rows = new LinkedHashMap<>();
        for (FunctionId id : declarations.ids()) {
            rows.put(id, decide(id, java.util.Objects.requireNonNull(declarations.get(id)), rules, platformPureFqns,
                    conflicts));
        }
        return new Whole(Collections.unmodifiableMap(rows), List.copyOf(dangling), List.copyOf(conflicts),
                List.copyOf(memberWalls));
    }

    /** The names {@code declarations}' functions of the platform's own Pure sit at: with the catalog's names (the
     *  rules'), where a version of a function the platform declares sits. */
    private static Set<String> platformPureFqns(DeclarationTable declarations, Registrations registrations) {
        Set<String> out = new java.util.HashSet<>();
        for (FunctionId id : registrations.platformPure()) {
            Function f = declarations.get(id);
            if (f != null) {
                out.add(f.qualifiedName());
            }
        }
        return Collections.unmodifiableSet(out);
    }

    /**
     * THE ROW of the declared {@code id} (its declaration {@code decl}), from the registrations' rules: a form, else a
     * refusal, else the platform's own Pure, else a registered implementation, else an upstream body decided, else the
     * default of its kind. Where two registrations cannot both hold, the conflict is reported into {@code conflicts}
     * (a whole table's), and the row is the first that applies. Both tables decide by this, whole or asked.
     */
    private static Implementation decide(FunctionId id, Function decl, Rules rules, Set<String> platformPureFqns,
            @com.legend.base.Nullable List<String> conflicts) {
        Set<Implementation.Position> ps = rules.positions.getOrDefault(id, Set.of());
        Set<Class<? extends NativeFn.Member>> fs = rules.families.getOrDefault(id, Set.of());
        // the class members a family implements: a lifted derived-property declaration whose PROVENANCE names a
        // registered member, after the families its id is an overload of
        if (decl instanceof FunctionDefinition fd && fd.synthesizedFrom() != null
                && fd.synthesizedFrom().hat() == com.legend.model.SynthHat.PROP) {
            ClassMember member = new ClassMember(fd.synthesizedFrom().ownerFqn(), fd.synthesizedFrom().memberName());
            for (var family : rules.from.members().entrySet()) {
                if (family.getValue().contains(member)) {
                    Set<Class<? extends NativeFn.Member>> with = new LinkedHashSet<>(fs);
                    with.add(family.getKey());
                    fs = with;
                }
            }
        }
        CoreFn form = rules.forms.get(decl.qualifiedName());
        Implementation.Refused refusal = rules.refusedVersions.get(id);
        if (refusal == null) {
            refusal = rules.refusedAt.get(decl.qualifiedName());
        }
        boolean implemented = !ps.isEmpty() || !fs.isEmpty();
        boolean ownPure = rules.from.platformPure().contains(id);
        boolean decidedBody = rules.from.upstreamBodies().containsKey(id) && decl instanceof FunctionDefinition;
        if (form != null) {
            if (conflicts != null && refusal != null) {
                conflicts.add(id + ": form " + form + " and a refusal (" + refusal.reason() + ")");
            }
            if (conflicts != null && (ownPure || decidedBody)) {
                conflicts.add(id + ": form " + form + " and " + (ownPure ? "the platform's own Pure" : "an upstream body"));
            }
            return new Implementation.Form(form, ps, fs);
        }
        if (refusal != null) {
            if (conflicts != null && implemented) {
                conflicts.add(id + ": refused (" + refusal.reason() + ") and implemented " + ps + " " + fs);
            }
            if (conflicts != null && (ownPure || decidedBody)) {
                conflicts.add(id + ": refused (" + refusal.reason() + ") and "
                        + (ownPure ? "the platform's own Pure" : "an upstream body"));
            }
            return refusal;
        }
        if (ownPure) {
            if (conflicts != null && (implemented || decidedBody)) {
                conflicts.add(id + ": the platform's own Pure and " + (implemented ? "implemented " + ps + " " + fs
                        : "an upstream body"));
            }
            return new Implementation.PlatformPure();
        }
        if (implemented) {
            if (conflicts != null && decidedBody) {
                conflicts.add(id + ": implemented " + ps + " " + fs + " and an upstream body");
            }
            return new Implementation.Intrinsic(ps, fs);
        }
        if (decidedBody) {
            return new Implementation.Body();
        }
        if (decl instanceof FunctionDefinition fd) {
            return rules.catalogFqns.contains(fd.qualifiedName()) || platformPureFqns.contains(fd.qualifiedName())
                    ? new Implementation.Refused(Implementation.Reason.NO_ROW,
                            "the version " + id.qualified() + " of a function the platform declares has no row"
                                    + " of its own (upstream's body is the spec, not this platform's implementation)")
                    : new Implementation.Body();
        }
        return new Implementation.Unimplemented();
    }

    /** The implementation of the declaration {@code id}, or null if the table does not declare it. */
    public abstract @com.legend.base.Nullable Implementation of(FunctionId id);

    /** The row for {@code declaration}, or — for one outside this table — the
     *  default of its kind: {@code Body} for a body, {@code Unimplemented} for a
     *  native. A lowering with no model behind it meets such declarations. */
    public Implementation rowOf(Function declaration) {
        Implementation row = of(FunctionId.of(declaration));
        if (row != null) {
            return row;
        }
        return declaration instanceof FunctionDefinition ? new Implementation.Body()
                : new Implementation.Unimplemented();
    }

    /** Whether the platform runs {@code declaration} by its own rule or form
     *  (never by the declaration's body); false for null or an undeclared one. */
    public boolean runsByRule(com.legend.model.@com.legend.base.Nullable Function declaration) {
        return declaration != null && Implementation.byRule(of(FunctionId.of(declaration)));
    }

    /** Every row, in declaration order. */
    public abstract Map<FunctionId, Implementation> rows();

    /** Registrations naming nothing the table declares. */
    public abstract List<String> dangling();

    /** Registrations that cannot both hold. */
    public abstract List<String> conflicts();

    /** Walled class-member bodies (lifted derived properties, constraints): walls that are not function rows. */
    public abstract List<String> memberWalls();

    /** A table built whole: every declared id's row, and what its registrations name that nothing declares. */
    private static final class Whole extends ImplementationTable {

        private final Map<FunctionId, Implementation> rows;
        private final List<String> dangling;
        private final List<String> conflicts;
        private final List<String> memberWalls;

        private Whole(Map<FunctionId, Implementation> rows, List<String> dangling, List<String> conflicts,
                List<String> memberWalls) {
            this.rows = rows;
            this.dangling = dangling;
            this.conflicts = conflicts;
            this.memberWalls = memberWalls;
        }

        @Override
        public @com.legend.base.Nullable Implementation of(FunctionId id) {
            return rows.get(id);
        }

        @Override
        public Map<FunctionId, Implementation> rows() {
            return rows;
        }

        @Override
        public List<String> dangling() {
            return dangling;
        }

        @Override
        public List<String> conflicts() {
            return conflicts;
        }

        @Override
        public List<String> memberWalls() {
            return memberWalls;
        }
    }

    /** A table answered when asked: each id's row decided the first time it is asked, as the whole table over the same
     *  declarations decides it. */
    private static final class Asked extends ImplementationTable {

        private final DeclarationTable declarations;
        private final Rules rules;
        /** the names this table's functions of the platform's own Pure sit at, worked out when it is made */
        private final Set<String> platformPureFqns;
        /** each id asked, its row (empty: the table does not declare it) */
        private final Map<FunctionId, java.util.Optional<Implementation>> rows =
                new java.util.concurrent.ConcurrentHashMap<>();
        /** the whole table, built the first time a whole view is asked */
        private volatile @com.legend.base.Nullable Whole whole;

        private Asked(DeclarationTable declarations, Rules rules) {
            this.declarations = declarations;
            this.rules = rules;
            this.platformPureFqns = platformPureFqns(declarations, rules.from);
        }

        @Override
        public @com.legend.base.Nullable Implementation of(FunctionId id) {
            java.util.Optional<Implementation> row = rows.get(id);
            if (row == null) {
                Function decl = declarations.get(id);
                row = java.util.Optional.ofNullable(decl == null ? null
                        : decide(id, decl, rules, platformPureFqns, null));
                rows.putIfAbsent(id, row);
            }
            return row.orElse(null);
        }

        @Override
        public Map<FunctionId, Implementation> rows() {
            return whole().rows();
        }

        @Override
        public List<String> dangling() {
            return whole().dangling();
        }

        @Override
        public List<String> conflicts() {
            return whole().conflicts();
        }

        @Override
        public List<String> memberWalls() {
            return whole().memberWalls();
        }

        private Whole whole() {
            Whole w = whole;
            if (w == null) {
                w = wholeOf(declarations, rules);
                whole = w;
            }
            return w;
        }
    }
}
