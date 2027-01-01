// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.edition.Edition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An M2M property mapping's value by one rule on every edition (docs/records/m2m-one-pass-2026-12-21.md): its type is
 * the type it maps to or a subtype of it; a narrowing is written explicitly; legend-pure's exact source class for a
 * value handed on to another set, on its edition. Each shape's upstream answers were run on legend-pure 5.99.0 and
 * legend-engine 4.145.0 (the record's table).
 */
class M2mValueRuleByEditionTest {

    private static final String PRIMITIVES = """
            ###Pure
            Class t::S { x: Number[1]; s: String[1]; o: Integer[0..1]; i: Integer[1]; }
            Class t::A { n: Integer[1]; }
            Class t::B { m: Number[1]; }
            ###Mapping
            Mapping t::M
            (
              t::A: Pure { ~src t::S n: $src.x }
            )
            """;

    private static final String CLASSES = """
            ###Pure
            Class t::SrcP { name: String[1]; }
            Class t::SrcE extends t::SrcP { id: Integer[1]; }
            Class t::Other { id: Integer[1]; }
            Class t::Src { p: t::SrcP[1]; q: t::SrcE[1]; o: t::Other[1]; }
            Class t::E { id: Integer[1]; }
            Class t::T { e: t::E[1]; }
            ###Mapping
            Mapping t::M
            (
              *t::T: Pure { ~src t::Src e: $src.p }
              *t::E: Pure { ~src t::SrcE id: 1 }
            )
            """;

    /** Each shape, and whether lite's, legend-engine's and legend-pure's editions refuse it, in that order. */
    private static final Map<String, List<Boolean>> SHAPES = Map.of(
            PRIMITIVES, List.of(true, true, true),                                   // a Number into an Integer
            PRIMITIVES.replace("n: $src.x", "n: $src.s"), List.of(true, true, true), // a String into an Integer
            PRIMITIVES.replace("n: $src.x", "n: $src.o"), List.of(true, true, true), // [0..1] into [1]
            PRIMITIVES.replace("t::A: Pure { ~src t::S n: $src.x }", "t::B: Pure { ~src t::S m: $src.i }"),
                    List.of(false, false, false),                                    // an Integer into a Number
            CLASSES, List.of(true, true, true),                                      // a superclass handed on
            CLASSES.replace("e: $src.p", "e: $src.q").replace("~src t::SrcE id", "~src t::SrcP id"),
                    List.of(false, false, true),                                     // a subclass handed on
            CLASSES.replace("e: $src.p", "e: $src.o"), List.of(true, true, true));   // an unrelated class

    @Test
    @DisplayName("an M2M value is its property's type or a subtype of it on every edition; a narrowing is refused, "
            + "naming the explicit cast; legend-pure's exact source class on its edition")
    void oneRuleByEdition() {
        List<Edition> editions = List.of(Edition.LITE, Edition.ENGINE, Edition.PURE);
        StringBuilder wrong = new StringBuilder();
        for (var shape : SHAPES.entrySet()) {
            for (int e = 0; e < editions.size(); e++) {
                List<String> failures = MappingCheckedAsPureTest.compileRoute(shape.getKey(), editions.get(e));
                if (failures.isEmpty() == shape.getValue().get(e)) {
                    wrong.append(editions.get(e)).append(": ").append(failures).append(" for\n")
                            .append(shape.getKey()).append('\n');
                }
            }
        }
        assertEquals("", wrong.toString());
    }

    @Test
    @DisplayName("a superclass's value handed on to a set of its subclass names the explicit cast")
    void aNarrowingNamesTheCast() {
        String model = CLASSES;
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
            assertTrue(failures.stream().anyMatch(f -> f.contains("->cast(@t::SrcE)")), edition + ": " + failures);
        }
        // and with the cast written, every edition compiles it
        String cast = CLASSES.replace("e: $src.p", "e: $src.p->cast(@t::SrcE)");
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(cast, edition), edition.toString());
        }
    }

    /** A value handed on to the class {@code t::E}, whose sets each case writes at the two comments. */
    private static final String SETS = """
            ###Pure
            Class t::SrcP { name: String[1]; }
            Class t::SrcE extends t::SrcP { id: Integer[1]; }
            Class t::Other { id: Integer[1]; }
            Class t::Src { p: t::SrcP[1]; q: t::SrcE[1]; e: t::E[1]; }
            Class t::E { id: String[1]; }
            Class t::T { e: t::E[1]; }
            ###Mapping
            Mapping t::N
            (
              // included
            )
            Mapping t::M
            (
              include t::N
              *t::T: Pure { ~src t::Src e: $src.p }
              // own
            )
            """;

    private static final String SUB = "  t::E[sub]: Pure { ~src t::SrcE id: 'sub' }\n";
    private static final String SUPER = "  t::E[super]: Pure { ~src t::SrcP id: 'super' }\n";
    private static final String OTHER = "  t::E[other]: Pure { ~src t::Other id: 'other' }\n";
    /** The set of the class's default id ({@code t_E}), each its source class. */
    private static final String OF_P = "  *t::E: Pure { ~src t::SrcP id: 'default' }\n";
    private static final String OF_E = "  *t::E: Pure { ~src t::SrcE id: 'default' }\n";
    private static final String OF_OTHER = "  *t::E: Pure { ~src t::Other id: 'default' }\n";
    private static final String STARRED_P = "  *t::E[starred]: Pure { ~src t::SrcP id: 'starred' }\n";

    private record Sets(String value, String included, String own, boolean refused, boolean refusedByPure) {
        Sets(String value, String own, boolean refused, boolean refusedByPure) {
            this(value, "", own, refused, refusedByPure);
        }

        String model() {
            return SETS.replace("$src.p }", "$src." + value + " }").replace("  // included\n", included)
                    .replace("  // own\n", own);
        }
    }

    /** Each run on legend-pure 5.99.0 and legend-engine 4.145.0, 2026-12-22: legend-pure's verdict; legend-engine's
     *  but for a value of a superclass, a narrowing (register m2m-narrowing-refused). */
    private static final List<Sets> SET_SHAPES = List.of(
            // the set of the class's default id takes it, wherever that set is written and whatever the others are of
            new Sets("p", SUB + OF_P, false, false),
            new Sets("p", OF_P + SUB, false, false),
            new Sets("p", OTHER + OF_P, false, false),
            new Sets("p", OF_P, SUB, false, false),
            new Sets("p", SUB + OF_P, "", false, false),
            new Sets("q", SUB + OF_P, false, true),
            new Sets("p", SUPER + OF_E, true, true),
            new Sets("p", OF_E + SUPER, true, true),
            new Sets("p", SUPER + OF_OTHER, true, true),
            // whether it is starred or not
            new Sets("p", OF_P.replace("*", "") + "  *t::E[starred]: Pure { ~src t::SrcE id: 'starred' }\n", false, false),
            new Sets("p", OF_E.replace("*", "") + STARRED_P, true, true),
            // no set of that id takes it: neither the starred one nor the only one
            new Sets("p", STARRED_P + SUB, true, true),
            new Sets("p", SUB + STARRED_P, true, true),
            new Sets("p", SUPER, true, true),
            new Sets("p", STARRED_P, "", true, true),
            // named by its id
            new Sets("p", "  *t::E[t_E]: Pure { ~src t::SrcP id: 'default' }\n", false, false));

    @Test
    @DisplayName("a value handed on with no set named goes to the set of its class's default id, as both upstreams send "
            + "it: checked against that set's source class, refused where no set has the id")
    void theSetOfTheDefaultIdTakesIt() {
        StringBuilder wrong = new StringBuilder();
        for (Sets shape : SET_SHAPES) {
            for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
                List<String> failures = MappingCheckedAsPureTest.compileRoute(shape.model(), edition);
                if (failures.isEmpty() == (edition == Edition.PURE ? shape.refusedByPure() : shape.refused())) {
                    wrong.append(edition).append(": ").append(failures).append(" for\n").append(shape.model())
                            .append('\n');
                }
            }
        }
        assertEquals("", wrong.toString());
    }

    @Test
    @DisplayName("an object of the property's own class passes as written where no set has the default id, checked too "
            + "in a set lite cannot expand")
    void anObjectOfTheClassPassesWhereNoSetTakesIt() {
        String passed = new Sets("e", STARRED_P, false, true).model();
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(passed, edition), edition.toString());
        }
        String gap = new Sets("p", STARRED_P, true, true).model()
                .replace("Class t::T { e: t::E[1]; }", "Class t::T { e: t::E[1]; names: String[*]; }")
                .replace("e: $src.p }", "e: $src.p, names*: $src.p.name }");
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(gap, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("a value handed on to a merge Operation, a set lite's model does not keep, compiles, as in both upstreams")
    void aSetLiteDoesNotKeepIsItsGap() {
        String merged = SETS.replace("  // own\n", """
                  *t::E: Operation
                  {
                    meta::pure::router::operations::merge_OperationSetImplementation_1__SetImplementation_MANY_([sub, super], {a: t::SrcE[1], b: t::SrcP[1] | $a.name == $b.name})
                  }
                """ + SUB + SUPER);
        for (Edition edition : List.of(Edition.LITE, Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(merged, edition), edition.toString());
        }
    }
}
