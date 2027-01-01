// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.platform;
import com.legend.model.FunctionId;

import com.legend.model.Function;
import com.legend.model.FunctionDefinition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * EVERY FUNCTION DECLARATION the platform knows, one per {@link FunctionId}
 * (platform architecture untangle, step 2). Its sources are the standard
 * library declared upstream, the catalog, and the platform's own modules; the
 * table does not care which, only that one id is one declaration.
 *
 * <p>The same id met twice is the same entity. The catalog restates upstream's
 * declarations id for id (CatalogUpstreamDiffTest pins DIVERGENT at zero), so a
 * catalog native and upstream's declaration of that id are one declaration:
 * the one WITH a body is kept, since it is the upstream reference and the
 * signature is identical. Two DIFFERENT bodies under one id cannot both be kept:
 * the first is, and the id is reported in {@link #duplicates()} — upstream
 * refuses a duplicate definition at compile; here the model builder still
 * admits one (a harness loading the prelude's copy beside upstream's original),
 * so the table reports rather than refuses, and a census pins the count.
 *
 * <p>A table is built whole from its declarations ({@link #of}): a value, as the catalog's is ({@link #catalog}, built
 * once a process). A model's table is answered when asked ({@link #asked}), over the catalog's table and the model's
 * declarations: each answer -- one id's declaration, one name's overloads -- is that of the whole table over the
 * catalog's declarations, one per id (the catalog declares each id once), then the model's, worked out for that id or
 * name the first time it is asked and kept. A compile asks a model's table about the few functions its bodies call (72
 * of the 3,096 a 1,570-element model's table holds: 1,028 the catalog's, 2,068 the model's and the platform's Pure),
 * and the whole table cost a request 6 to 11 ms (2026-12-20, {@code docs/designs/2026-12-20-function-tables-on-demand.md}).
 * What only the whole table answers ({@link #ids}, {@link #size}, {@link #duplicates}) builds it, once.
 */
public abstract sealed class DeclarationTable permits DeclarationTable.Whole, DeclarationTable.Asked {

    /** Where a table answered when asked ({@link #asked}) finds the model's declarations, each in the order the whole
     *  table would meet them. */
    public interface Source {

        /** The model's declarations with exactly this id, in the order the model met them. */
        List<? extends Function> withId(FunctionId id);

        /** The model's declarations at {@code fqn}, in the order the model met them. */
        List<? extends Function> at(String fqn);

        /** Every declaration of the model, in the order it met them. */
        List<? extends Function> all();
    }

    private DeclarationTable() {
    }

    /** The catalog's table, built once a process (the holder idiom: at its first use). */
    private static final class Catalog {
        static final DeclarationTable TABLE = of(com.legend.builtin.Pure.all());
    }

    /** The table over {@code declarations}, merged by id. */
    public static DeclarationTable of(Collection<? extends Function> declarations) {
        return wholeOf(declarations);
    }

    /** The catalog's table ({@code Pure.all()}), built once a process. */
    public static DeclarationTable catalog() {
        return Catalog.TABLE;
    }

    /** The table over {@code catalog}'s declarations, one per id in its order, then {@code model}'s: each answer the
     *  whole table's, worked out when it is asked. */
    public static DeclarationTable asked(DeclarationTable catalog, Source model) {
        return new Asked(catalog, model);
    }

    /** The declaration with exactly this id, or null. */
    public abstract @com.legend.base.Nullable Function get(FunctionId id);

    /** Every declaration at {@code fqn} (its overloads), in insertion order. */
    public abstract List<Function> at(String fqn);

    /** Ids declared by two different bodies (the first kept). */
    public abstract List<String> duplicates();

    /** Every id, in insertion order. */
    public abstract Set<FunctionId> ids();

    public int size() {
        return ids().size();
    }

    /** The table's declarations, one per id, in the order met. */
    abstract Collection<Function> declarations();

    private static Whole wholeOf(Collection<? extends Function> declarations) {
        Map<FunctionId, Function> byId = new LinkedHashMap<>();
        List<String> duplicates = new ArrayList<>();
        for (Function f : declarations) {
            FunctionId id = FunctionId.of(f);
            Function prior = byId.get(id);
            if (prior != null && duplicate(prior, f)) {
                duplicates.add(id.qualified());
            }
            byId.put(id, kept(prior, f));
        }
        Map<String, List<Function>> fqns = new LinkedHashMap<>();
        for (Function f : byId.values()) {
            fqns.computeIfAbsent(f.qualifiedName(), k -> new ArrayList<>()).add(f);
        }
        fqns.replaceAll((k, v) -> List.copyOf(v));
        return new Whole(Collections.unmodifiableMap(byId), Collections.unmodifiableMap(fqns), List.copyOf(duplicates));
    }

    /** Whether {@code f}, met after {@code prior} under one id, is a second, different body: the first is kept, and
     *  the id reported. */
    private static boolean duplicate(Function prior, Function f) {
        return f instanceof FunctionDefinition && prior instanceof FunctionDefinition && !f.equals(prior);
    }

    /** The declaration an id keeps once {@code f} is met after {@code prior} (null: none before): the first, unless
     *  {@code f} is a body and {@code prior} a native -- the bodied declaration is upstream's reference. */
    private static Function kept(com.legend.model.@com.legend.base.Nullable Function prior, Function f) {
        if (prior == null) {
            return f;
        }
        if (duplicate(prior, f)) {
            return prior;
        }
        return f instanceof FunctionDefinition ? f : prior;
    }

    /** A table built whole: every id's declaration in the order met, every name's in the same order, the duplicates. */
    private static final class Whole extends DeclarationTable {

        private final Map<FunctionId, Function> byId;
        private final Map<String, List<Function>> byFqn;
        private final List<String> duplicates;

        private Whole(Map<FunctionId, Function> byId, Map<String, List<Function>> byFqn, List<String> duplicates) {
            this.byId = byId;
            this.byFqn = byFqn;
            this.duplicates = duplicates;
        }

        @Override
        public @com.legend.base.Nullable Function get(FunctionId id) {
            return byId.get(id);
        }

        @Override
        public List<Function> at(String fqn) {
            return byFqn.getOrDefault(fqn, List.of());
        }

        @Override
        public List<String> duplicates() {
            return duplicates;
        }

        @Override
        public Set<FunctionId> ids() {
            return byId.keySet();
        }

        @Override
        Collection<Function> declarations() {
            return byId.values();
        }
    }

    /** A table answered when asked: each id's and each name's answer worked out the first time it is asked, as the
     *  whole table over the catalog's declarations, one per id (its kept ones: a catalog's own duplicates, which the
     *  natives' catalog has none of, are not met again), then the model's, answers it. */
    private static final class Asked extends DeclarationTable {

        private final DeclarationTable catalog;
        private final Source model;
        /** each id asked, its declaration (empty: none) */
        private final Map<FunctionId, Optional<Function>> byId = new ConcurrentHashMap<>();
        /** each name asked, its declarations */
        private final Map<String, List<Function>> byFqn = new ConcurrentHashMap<>();
        /** the whole table, built the first time a whole view is asked */
        private volatile @com.legend.base.Nullable Whole whole;

        private Asked(DeclarationTable catalog, Source model) {
            this.catalog = catalog;
            this.model = model;
        }

        @Override
        public @com.legend.base.Nullable Function get(FunctionId id) {
            Optional<Function> asked = byId.get(id);
            if (asked == null) {
                // the id's declarations as the whole table meets them: the catalog's first, then the model's in order
                Function kept = catalog.get(id);
                for (Function f : model.withId(id)) {
                    kept = kept(kept, f);
                }
                asked = Optional.ofNullable(kept);
                byId.putIfAbsent(id, asked);
            }
            return asked.orElse(null);
        }

        @Override
        public List<Function> at(String fqn) {
            List<Function> asked = byFqn.get(fqn);
            if (asked == null) {
                // the whole table's order at a name: its ids in the order first met (the catalog's, then the
                // model's), each id's kept declaration
                List<Function> out = new ArrayList<>();
                Set<FunctionId> seen = new HashSet<>();
                for (Function n : catalog.at(fqn)) {
                    keep(FunctionId.of(n), seen, out);
                }
                for (Function f : model.at(fqn)) {
                    keep(FunctionId.of(f), seen, out);
                }
                asked = List.copyOf(out);
                byFqn.putIfAbsent(fqn, asked);
            }
            return asked;
        }

        private void keep(FunctionId id, Set<FunctionId> seen, List<Function> out) {
            if (seen.add(id)) {
                Function d = get(id);
                if (d != null) {
                    out.add(d);
                }
            }
        }

        @Override
        public List<String> duplicates() {
            return whole().duplicates();
        }

        @Override
        public Set<FunctionId> ids() {
            return whole().ids();
        }

        @Override
        Collection<Function> declarations() {
            return whole().declarations();
        }

        private Whole whole() {
            Whole w = whole;
            if (w == null) {
                List<Function> all = new ArrayList<>(catalog.declarations());
                all.addAll(model.all());
                w = wholeOf(all);
                whole = w;
            }
            return w;
        }
    }
}
