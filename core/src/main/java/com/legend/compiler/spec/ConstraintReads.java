// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.compiler.spec;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedMatchRuntime;
import com.legend.compiler.spec.typed.TypedMilestonedAccess;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** The properties a class's constraints read of an object, as a tree: {@code $this.lines->exists(l|$l.qty > 0)} reads
 *  {@code lines {qty}} (legend-engine's {@code scanProperties}). */
public final class ConstraintReads {

    private final TreeMap<String, ConstraintReads> children = new TreeMap<>();
    private final Set<String> dated = new TreeSet<>();
    private final TreeMap<String, Set<String>> readAs = new TreeMap<>();
    private final Held held;

    /** What holds an object that is read. Of a JSON record's object, what an arm of a {@code match} reads of the
     *  object it is handed is read of it, as its source shows it; a table's row is read without. */
    public interface Held {

        boolean aRecord();

        /** What holds the objects that {@code property} of this one leads to, read of it as {@code as}: null where
         *  the read tells no class. */
        Held behind(String property, @com.legend.base.Nullable String as);
    }

    private static final Held A_ROW = new Held() {
        @Override public boolean aRecord() {
            return false;
        }

        @Override public Held behind(String property, @com.legend.base.Nullable String as) {
            return this;
        }
    };

    public ConstraintReads() {
        this(A_ROW);
    }

    private ConstraintReads(Held held) {
        this.held = held;
    }

    /** The reads of an object that {@code held} holds. */
    public static ConstraintReads heldBy(Held held) {
        return new ConstraintReads(held);
    }

    public Map<String, ConstraintReads> children() {
        return children;
    }

    /** The classes {@code property} was read of an object as: its own, or one it was cast to or matched as. None where
     *  no read told one. */
    public Set<String> readAs(String property) {
        return readAs.getOrDefault(property, Set.of());
    }

    private ConstraintReads read(String property, Type of) {
        return Type.asClassType(of) instanceof Type.ClassType c ? childAs(property, c.fqn()) : child(property);
    }

    /** The reads of {@code property}, read of this object as {@code classFqn}. */
    public ConstraintReads childAs(String property, String classFqn) {
        readAs.computeIfAbsent(property, k -> new TreeSet<>()).add(classFqn);
        return children.computeIfAbsent(property, k -> new ConstraintReads(held.behind(k, classFqn)));
    }

    /** Whether {@code property} is read at a date of its own: {@code $this.lines(%2024-01-01)}. */
    public boolean dated(String property) {
        return dated.contains(property);
    }

    public ConstraintReads child(String property) {
        return children.computeIfAbsent(property, k -> new ConstraintReads(held.behind(k, null)));
    }

    public ConstraintReads childOrNone(String property) {
        return children.getOrDefault(property, new ConstraintReads());
    }

    public void add(ConstraintReads more) {
        dated.addAll(more.dated);
        more.readAs.forEach((k, v) -> readAs.computeIfAbsent(k, n -> new TreeSet<>()).addAll(v));
        more.children.forEach((k, v) -> child(k).add(v));
    }

    public ConstraintReads copy() {
        ConstraintReads out = new ConstraintReads();
        out.add(this);
        return out;
    }

    /** These reads, each property read as the properties that lead to it, which {@code steps} tells of its name. */
    public ConstraintReads byProperties(java.util.function.Function<String, List<String>> steps) {
        ConstraintReads out = new ConstraintReads();
        children.forEach((name, below) -> {
            ConstraintReads at = out;
            List<String> path = steps.apply(name);
            // the object itself is at no step: no property tells a class of it
            if (!path.isEmpty() && !readAs(name).isEmpty()) {
                out.readAs.computeIfAbsent(path.get(0), n -> new TreeSet<>()).addAll(readAs(name));
            }
            for (int i = 0; i < path.size(); i++) {
                if (i == path.size() - 1 && dated.contains(name)) {
                    at.dated.add(path.get(i));
                }
                at = at.child(path.get(i));
            }
            at.add(below.byProperties(steps));
        });
        return out;
    }

    public boolean contains(ConstraintReads need) {
        return need.children.entrySet().stream().allMatch(e -> {
            ConstraintReads here = children.get(e.getKey());
            return here != null && here.contains(e.getValue());
        });
    }

    /** The properties read, each by the names that lead to it: {@code lines, qty} for the {@code qty} of each line. One that
     *  goes on to others is on their way alone. */
    public List<List<String>> paths() {
        List<List<String>> out = new ArrayList<>();
        children.forEach((property, below) -> {
            List<List<String>> on = below.paths();
            (on.isEmpty() ? List.of(List.<String>of()) : on).forEach(rest -> {
                List<String> path = new ArrayList<>(List.of(property));
                path.addAll(rest);
                out.add(path);
            });
        });
        return out;
    }

    /** What {@code functions}, each of {@code $this}, read of it. */
    public static ConstraintReads of(List<CompiledFunction> functions) {
        ConstraintReads out = new ConstraintReads();
        for (CompiledFunction fn : functions) {
            collect(fn.body().get(fn.body().size() - 1),
                    Map.of(fn.signature().parameters().get(0).name(), List.of(out)));
        }
        return out;
    }

    /** What {@code values}, each worked out of the object {@code self}, read of it. */
    public static ConstraintReads of(String self, List<TypedSpec> values) {
        ConstraintReads out = new ConstraintReads();
        values.forEach(v -> collect(v, Map.of(self, List.of(out))));
        return out;
    }

    /** Record in each of {@code of} what {@code value} reads of the object {@code self}, which they tell of, and answer
     *  the objects that the value may be. */
    public static List<ConstraintReads> read(String self, TypedSpec value, List<ConstraintReads> of) {
        return collect(value, Map.of(self, of));
    }

    /** Record what {@code n} reads, and answer the objects it may be. */
    private static List<ConstraintReads> collect(TypedSpec n, Map<String, List<ConstraintReads>> env) {
        switch (n) {
            case TypedVariable v -> {
                return env.getOrDefault(v.name(), List.of());
            }
            case TypedPropertyAccess pa -> {
                return collect(pa.source(), env).stream().map(o -> o.read(pa.property(), pa.source().info().type()))
                        .toList();
            }
            case TypedMilestonedAccess ma -> {
                List<ConstraintReads> from = collect(ma.source(), env);
                from.forEach(o -> o.dated.add(ma.property()));
                ma.dates().forEach(d -> collect(d, env));
                return from.stream().map(o -> o.child(ma.property())).toList();
            }
            case TypedMatchRuntime m -> {
                List<ConstraintReads> matched = collect(m.input(), env);
                // of a table's row an arm is read as any other part: what it reads of its object is not asked for
                if (matched.stream().anyMatch(o -> o.held.aRecord())) {
                    m.dynamicArms().ifPresent(arms -> collect(arms, env));
                    List<ConstraintReads> passed = m.extra().map(x -> collect(x, env)).orElse(List.of());
                    Map<String, List<ConstraintReads>> inner = new HashMap<>(env);
                    m.extraParam().ifPresent(name -> inner.put(name, passed));
                    List<ConstraintReads> results = new ArrayList<>();
                    for (TypedMatchRuntime.Arm arm : m.arms()) {
                        Map<String, List<ConstraintReads>> of = new HashMap<>(inner);
                        of.put(arm.param(), matched);
                        results.addAll(collect(arm.body(), of));
                    }
                    return Type.asClassType(m.info().type()) instanceof Type.ClassType ? results : List.of();
                }
            }
            default -> {
            }
        }
        List<ConstraintReads> objects = new ArrayList<>();
        for (TypedSpec c : n.children()) {
            if (!(c instanceof TypedLambda)) {
                objects.addAll(collect(c, env));
            }
        }
        List<ConstraintReads> results = new ArrayList<>();
        for (TypedSpec c : n.children()) {
            if (c instanceof TypedLambda l) {
                Map<String, List<ConstraintReads>> inner = new HashMap<>(env);
                l.parameters().forEach(p -> inner.put(p, objects));
                for (TypedSpec b : l.body()) {
                    List<ConstraintReads> r = collect(b, inner);
                    if (l.parameters().isEmpty() || n instanceof TypedMap) {
                        results.addAll(r);
                    }
                }
            }
        }
        if (!(Type.asClassType(n.info().type()) instanceof Type.ClassType)) {
            return List.of();
        }
        if (!(n instanceof TypedMap)) {
            results.addAll(objects);
        }
        return results;
    }

    /** The class {@code property} of {@code classFqn} goes to, null where it goes to none. */
    public static @com.legend.base.Nullable String targetOf(String classFqn, String property, ModelContext ctx) {
        return ctx.findProperty(classFqn, property)
                .map(p -> Type.asClassType(p.type()) instanceof Type.ClassType c ? c.fqn() : null).orElse(null);
    }
}
