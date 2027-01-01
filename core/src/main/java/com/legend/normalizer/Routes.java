// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.model.ClassMapping;
import com.legend.model.SetId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Where a relational set's routed properties go ({@code prop[setId]}), told from the lines a query reads when the set
 * is resolved. A property in neither map needs no route: its one line goes to a set of its class, whose id the
 * navigation carries, or each of its lines goes to its class's root set.
 *
 * @param several the properties navigated through routes, each route into the function of the set it goes to
 * @param dropped the properties the set's function leaves out, each with why: a line names a set lite cannot tell.
 *                A query that reads one is refused
 * @param gaps    the properties lite cannot route, each with why: one routed under two classes, or one whose class is
 *                mapped by an inheritance set some member of which lite cannot stack
 * @param refusal an Inline splice that returns to itself
 */
record Routes(Map<String, Several> several, Map<String, String> dropped, Map<String, String> gaps,
        @Nullable String refusal) {

    static final Routes NONE = new Routes(Map.of(), Map.of(), Map.of(), null);

    /** The {@link Route#member} of a route to the root or only set of its property's class. */
    private static final int ROOT = -1;
    /** The {@link Route#member} of a route to any other set that is no member. */
    private static final int OTHER = -2;

    /** A line of a routed property: the set it names, and its chain. */
    record Way(String setId, ResolvedSet.Chain chain) {
    }

    /** One route. {@code member}: the place of its set among the members of the operation set that maps its
     *  property's class, negative where it is none of them. {@code to}: the set, null where the member it stands
     *  for is a set lite cannot tell. */
    record Route(int member, String setId, ResolvedSet.Chain chain, @Nullable NamedSet to) {
    }

    /** The routes of one property. {@code parted}: whether two that go to members reach their last hop by different
     *  joins, so that each route joins its own chain and none is joined for them all. */
    record Several(List<Route> routes, boolean parted) {
    }

    /**
     * The routes of the lines {@code named}, by property. {@code unnamed}: the lines of the same properties that
     * name no set. {@code targets}: the class each property holds, where the model has it. {@code twoClasses}: the
     * properties routed under two classes, each with why it is not routed.
     */
    static Routes of(Map<String, List<Way>> named, Map<String, List<ResolvedSet.Chain>> unnamed,
            Map<String, String> targets, Map<String, String> twoClasses, ResolvedMapping md, ModelBuilder model) {
        Map<String, Several> several = new LinkedHashMap<>();
        Map<String, String> dropped = new LinkedHashMap<>();
        Map<String, String> gaps = new LinkedHashMap<>(twoClasses);
        for (Map.Entry<String, List<Way>> routed : named.entrySet()) {
            String property = routed.getKey();
            if (twoClasses.containsKey(property)) {
                continue;
            }
            String target = targets.get(property);
            ClassMapping.Union union = md.unionOf(target);
            ClassMapping.Inheritance hierarchy = target == null || union != null ? null : md.inheritanceOf(target);
            List<String> members = union == null ? null : union.memberSetIds();
            if (hierarchy != null) {
                UnionSynthesis.Members found = md.members(hierarchy, model);
                if (found.gap() != null) {
                    gaps.put(property, found.gap());
                    continue;
                }
                members = found.ids();
            }
            List<ResolvedSet.Chain> without = unnamed.getOrDefault(property, List.of());
            List<Way> lines = lines(routed.getValue(), without, target, md);
            if (lines.size() == 1 && without.isEmpty()
                    && md.set(lines.get(0).setId()) instanceof ClassMapping only && only.className().equals(target)) {
                continue;
            }
            List<Route> routes = new ArrayList<>(lines.size());
            String unknown = routes(lines, members, target, routes, md, model);
            if (unknown != null) {
                dropped.put(property, unknown);
            } else if (!routes.stream().allMatch(route -> route.member() == ROOT)) {
                several.put(property, new Several(routes, parted(routes)));
            }
        }
        return several.isEmpty() && dropped.isEmpty() && gaps.isEmpty() ? NONE
                : new Routes(several, dropped, gaps, null);
    }

    /** {@code named} and, each with the set it goes to, the property's lines that name none: the one of its class's
     *  default id; else, beside a line to a subclass's set (in a set an Inline line splices, each of whose lines is
     *  read), its class's root. They route nothing where there is neither. */
    private static List<Way> lines(List<Way> named, List<ResolvedSet.Chain> unnamed, @Nullable String target,
            ResolvedMapping md) {
        if (unnamed.isEmpty() || target == null) {
            return named;
        }
        String to = SetId.defaultFor(target);
        if (md.set(to) == null) {
            ClassMapping root = md.root(target);
            if (root == null || named.stream().noneMatch(line -> md.set(line.setId()) instanceof ClassMapping set
                    && !set.className().equals(target))) {
                return named;
            }
            to = ResolvedMapping.idOf(root);
        }
        List<Way> lines = new ArrayList<>(named);
        for (ResolvedSet.Chain chain : unnamed) {
            lines.add(new Way(to, chain));
        }
        return lines;
    }

    /**
     * The routes of one property's {@code lines} into {@code routes}, or why a line's set cannot be told.
     * {@code members}: the ids of the members of the operation set that maps {@code target}, the property's class;
     * null where none does. Several sets named of a class so mapped are resolved to its members, as both upstreams'
     * routers do: a set that extends a member stands for it, and one that is no member is reached by no query, so it
     * is a route only where no other is.
     */
    private static @Nullable String routes(List<Way> lines, @Nullable List<String> members, @Nullable String target,
            List<Route> routes, ResolvedMapping md, ModelBuilder model) {
        List<Route> unreached = new ArrayList<>(0);
        boolean oneSet = lines.stream().map(Way::setId).distinct().count() == 1;
        for (Way line : lines) {
            String id = line.setId();
            NamedSet to = NamedSet.of(id, md, model);
            if (to == null) {
                return untold(id, model);
            }
            int member = members == null ? -1 : md.memberOrdinal(members, id);
            if (member >= 0) {
                routes.add(new Route(member, id, line.chain(), to));
            } else if (members != null && !oneSet) {
                int extended = md.extendedMember(members, id);
                if (extended >= 0) {
                    String standsFor = members.get(extended);
                    routes.add(new Route(extended, standsFor, line.chain(), NamedSet.of(standsFor, md, model)));
                } else {
                    unreached.add(new Route(OTHER, id, line.chain(), to));
                }
            } else {
                boolean root = to.set() instanceof ClassMapping.Relational && md.set(id) != null
                        && md.isRootOrSole(to.set()) && (oneSet || to.set().className().equals(target));
                routes.add(new Route(root ? ROOT : OTHER, id, line.chain(), to));
            }
        }
        if (routes.isEmpty()) {
            routes.addAll(unreached);
        }
        return null;
    }

    private static String untold(String setId, ModelBuilder model) {
        List<ModelBuilder.LegacySet> sets = model.legacySetsWithId(setId);
        return sets.size() > 1 ? "an AMBIGUOUS mapping set '" + setId + "' (not visible through the includes; defined by "
                + sets.stream().map(set -> set.defining().qualifiedName()).toList() + ")"
                : "unknown mapping set '" + setId + "'";
    }

    private static boolean parted(List<Route> routes) {
        ResolvedSet.Chain first = null;
        for (Route route : routes) {
            if (route.member() < 0) {
                continue;
            }
            if (first == null) {
                first = route.chain();
            } else if (!first.meets(route.chain())) {
                return true;
            }
        }
        return false;
    }
}
