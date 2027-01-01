// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The index answers exactly what building {@code pkg + "::" + name} and asking the set answers (the resolver's tiers
 * before 2026-12-11): every lookup of an indexed universe, a probed one and a mix, over awkward names (colons at the
 * separator, a qualified name, a package ending in a colon, a name in two layers), against that naive answer. A
 * qualified name is answered from the index too (2026-12-15), tried over random spellings of colons and segments.
 */
class NameUniverseTest {

    private static final List<String> PACKAGES = List.of(
            "meta::pure::functions::collection", "meta::pure::functions::relation", "meta::pure::metamodel::type",
            "my::app", "my::app::model", "a", "a:", "", "my", CoreImports.SEQUENCE.get(0),
            CoreImports.SEQUENCE.get(CoreImports.SEQUENCE.size() - 1));
    private static final List<String> NAMES = List.of(
            "map", "filter", "Person", "x", ":x", "::x", "x:", "b::x", "app::x", "", ":", "Integer");

    /** The resolver's tiers as they were: one built candidate per package, asked of the set. */
    private static List<String> naiveSpelled(Set<String> set, List<String> pkgs, String name) {
        List<String> out = new ArrayList<>();
        for (String pkg : pkgs) {
            String c = pkg + "::" + name;
            if (set.contains(c) && !out.contains(c)) {
                out.add(c);
            }
        }
        return out;
    }

    private static Set<String> members(long seed) {
        Random r = new Random(seed);
        Set<String> out = new LinkedHashSet<>();
        for (String pkg : PACKAGES) {
            for (String name : NAMES) {
                if (r.nextInt(3) == 0) {
                    out.add(pkg + "::" + name);
                }
            }
        }
        // names with no package, and names some package spelling could never reach
        out.add("map");
        out.add("Person");
        out.add("a:::x");
        return out;
    }

    private static void sameAsNaive(NameUniverse u, Set<String> all) {
        sameAsNaive(u, all, PACKAGES, NAMES,
                List.of("my::app", "a:", "meta::pure::functions::relation", "my::app"));
    }

    private static void sameAsNaive(NameUniverse u, Set<String> all, List<String> packages, List<String> names,
            List<String> wildcards) {
        for (String name : names) {
            for (String pkg : packages) {
                String naive = all.contains(pkg + "::" + name) ? pkg + "::" + name : null;
                assertEquals(naive, u.spelled(pkg, name), pkg + " / " + name);
            }
            List<String> out = new ArrayList<>();
            u.addSpelled(out, wildcards, name);
            assertEquals(naiveSpelled(all, wildcards, name), out, "wildcards / " + name);
            List<String> naiveCore = naiveSpelled(all, CoreImports.SEQUENCE, name);
            List<String> core = new ArrayList<>();
            u.addCore(core, name);
            assertEquals(naiveCore, core, "core / " + name);
            assertEquals(naiveCore.isEmpty() ? null : naiveCore.get(0), u.firstCore(name), "first core / " + name);
            List<String> naiveAll = naiveSpelled(all, packages, name);
            assertEquals(naiveAll.isEmpty() ? null : naiveAll.get(0), u.firstSpelled(packages, name),
                    "first / " + name);
            List<String> every = new ArrayList<>();
            u.addSpelled(every, packages, name);
            assertEquals(naiveAll, every, "every / " + name);
            // what out already holds is not added twice
            List<String> held = new ArrayList<>(naiveCore);
            u.addCore(held, name);
            assertEquals(naiveCore, held, "core again / " + name);
        }
        for (String m : all) {
            assertTrue(u.contains(m), m);
        }
        assertFalse(u.contains("no::such::name"));
    }

    @Test
    void anIndexedUniverseAnswersAsTheNaiveProbe() {
        for (long seed = 0; seed < 20; seed++) {
            Set<String> all = members(seed);
            sameAsNaive(NameUniverse.indexed(Collections.unmodifiableSet(all)), all);
        }
    }

    @Test
    void aProbedAndAMixedUniverseAnswerAsTheNaiveProbe() {
        for (long seed = 0; seed < 20; seed++) {
            Set<String> left = members(seed);
            Set<String> right = members(seed + 100);
            Set<String> all = new LinkedHashSet<>(left);
            all.addAll(right);
            sameAsNaive(NameUniverse.of(all), all);
            NameUniverse l = NameUniverse.indexed(Collections.unmodifiableSet(left));
            sameAsNaive(NameUniverse.union(l, NameUniverse.indexed(Collections.unmodifiableSet(right))), all);
            sameAsNaive(NameUniverse.union(l, NameUniverse.of(right)), all);
        }
    }

    /** Random spellings of segments and colons (a separator, a lone colon, three in a row), as packages and names
     *  alike, and members built of them: a qualified name meets packages that end in a colon and names that start
     *  with one, each answered from the index as the naive probe answers. */
    @Test
    void qualifiedNamesAnswerAsTheNaiveProbe() {
        String[] parts = {"a", "b", "x", ":", "::", ":::", "::"};
        Random r = new Random(7);
        for (int round = 0; round < 400; round++) {
            List<String> packages = new ArrayList<>(List.of(CoreImports.SEQUENCE.get(0), CoreImports.SEQUENCE.get(3)));
            List<String> names = new ArrayList<>(List.of("b::x", "::x"));
            for (int i = 0; i < 6; i++) {
                packages.add(spelling(r, parts));
                names.add(spelling(r, parts));
            }
            Set<String> left = new LinkedHashSet<>();
            Set<String> right = new LinkedHashSet<>();
            for (String pkg : packages) {
                for (String name : names) {
                    int pick = r.nextInt(4);
                    if (pick == 0) {
                        left.add(pkg + "::" + name);
                    } else if (pick == 1) {
                        right.add(pkg + "::" + name);
                    }
                }
            }
            for (int i = 0; i < 4; i++) {
                left.add(spelling(r, parts));
            }
            Set<String> all = new LinkedHashSet<>(left);
            all.addAll(right);
            List<String> wildcards = List.of(packages.get(2), packages.get(5), packages.get(2));
            sameAsNaive(NameUniverse.indexed(Collections.unmodifiableSet(all)), all, packages, names, wildcards);
            sameAsNaive(NameUniverse.union(NameUniverse.indexed(Collections.unmodifiableSet(left)),
                    NameUniverse.indexed(Collections.unmodifiableSet(right))), all, packages, names, wildcards);
            sameAsNaive(NameUniverse.union(NameUniverse.indexed(Collections.unmodifiableSet(left)),
                    NameUniverse.of(right)), all, packages, names, wildcards);
        }
    }

    private static String spelling(Random r, String[] parts) {
        StringBuilder b = new StringBuilder();
        for (int i = 1 + r.nextInt(4); i > 0; i--) {
            b.append(parts[r.nextInt(parts.length)]);
        }
        return b.toString();
    }

    @Test
    void aSetHeldByTheCallerStaysLive() {
        Set<String> live = new LinkedHashSet<>();
        NameUniverse view = NameUniverse.of(live);
        assertEquals(null, view.spelled("my::app", "x"));
        live.add("my::app::x");
        assertEquals("my::app::x", view.spelled("my::app", "x"));
        assertFalse(NameUniverse.EMPTY.contains("my::app::x"));
        assertEquals(null, NameUniverse.EMPTY.firstCore("map"));
    }

    /** Whether a member is a function: yes where a layer made with its names' kinds, indexed or probed, says so,
     *  whatever layer comes first; otherwise refused, naming the name, where a layer made without them holds it (no
     *  answer is guessed: a class in a layer that knows kinds is still refused beside a kindless layer holding it); a
     *  name no layer holds is no function (PR #352's second audit, its nit: no test asked until then). */
    @Test
    void whetherANameIsAFunctionIsAnsweredOnlyByALayerThatKnowsItsKinds() {
        NameUniverse indexed = NameUniverse.indexed(Set.of("app::ema", "app::Person"), Set.of("app::ema"));
        NameUniverse probed = NameUniverse.of(Set.of("lib::ema", "lib::Desk"), "lib::ema"::equals);
        NameUniverse kindless = NameUniverse.of(Set.of("old::ema", "app::Person"));
        NameUniverse all = NameUniverse.union(kindless, indexed, probed);
        assertTrue(all.isFunction("app::ema"));
        assertTrue(all.isFunction("lib::ema"));
        assertFalse(probed.isFunction("lib::Desk"));
        assertFalse(all.isFunction("nowhere::ema"));
        // a function in a layer that knows outranks a kindless layer holding the same name; a class there does not
        assertTrue(NameUniverse.union(NameUniverse.of(Set.of("app::ema")), indexed).isFunction("app::ema"));
        IllegalStateException person = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> all.isFunction("app::Person"));
        assertTrue(person.getMessage().contains("'app::Person'"), person.getMessage());
        IllegalStateException old = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> all.isFunction("old::ema"));
        assertTrue(old.getMessage().contains("names given without their kinds"), old.getMessage());
    }
}
