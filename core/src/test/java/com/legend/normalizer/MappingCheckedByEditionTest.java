// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.element.PureModelContext;
import com.legend.compiler.spec.edition.Edition;
import com.legend.normalizer.MappingCheckedAsPureTest.Probe;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE COMPILE CHECK BY EDITION (the normalizer on demand, {@code docs/designs/2026-12-16-normalizer-on-demand.md},
 * amended 2026-12-18; the user that day: "Agreed on all, including lite query time refusal in engine mode"): a
 * mapping compiled in legend-engine's edition is checked as legend-engine's compiler checks it, in legend-pure's as
 * legend-pure's ({@code EditionRules.mappingChecks}); neither types a relational mapping, and what lite's typer
 * refuses there is refused when a query first reads it. Lite's own edition, which types the mapping besides, is
 * {@link MappingCheckedAsPureTest}'s. An edge's test: the two upstream editions are installed with the edge.
 *
 * <p>The probes are that test's: one clean model and one mistake a copy, each run through legend-pure 5.99.0's own
 * compiler and legend-engine 4.145.0's on 2026-12-18
 * ({@code docs/records/normalizer-on-demand-2026-12-16/FOLLOW_PURE.md}).
 */
class MappingCheckedByEditionTest {

    /** What legend-engine's compiler compiles though legend-pure's refuses it, as run: legend-pure's structure rules
     *  for a relational mapping, which legend-engine does not make. Of the probes, no other verdict of the two
     *  differs. */
    private static final Set<String> ENGINE_COMPILES_WHAT_PURE_REFUSES = Set.of(
            "t4_class_to_column", "t5_primitive_to_join", "m5_m2m_filter_not_boolean", "s2_property_twice",
            "r1_class_to_join_column", "r2_chain_wrong_target", "r3_enum_property_no_enum_mapping",
            "r7_target_set_wrong_class", "a2_association_not_connected", "a3_association_unknown_set",
            "a5_association_and_class_both", "a6_association_to_column", "a7_association_wrong_target_table",
            "s6_main_table_with_extends", "d4_routed_twice_one_set", "d5_unrouted_then_default_id",
            "d7_embedded_twice", "d9_extends_own_line_twice", "j1_filter_chain_not_from_table");

    private static boolean engineRefuses(Probe probe) {
        return probe.pureRefuses() && !ENGINE_COMPILES_WHAT_PURE_REFUSES.contains(probe.id());
    }

    /** Where lite compiles, in legend-engine's edition, what legend-engine refuses: the rest of its structure
     *  rules, fidelity's to settle (the plan's step 3). A probe leaves when lite refuses it. */
    private static final Set<String> LOOSER_THAN_ENGINE = Set.of(
            // 2026-12-19: r5 (an enumeration mapping's mixed source values), s4 (two sets and no root) and s8 (an
            // enumeration mapping id taken twice) left: the model's errors now, as both upstream compilers refuse them
            // and a4 (an association mapping's line of a property the association does not have), the same day
            "k1_routed_join_not_from_table", "d11_embedded_with_id_then_join_same_id");

    /** Where lite refuses, in legend-engine's edition, what legend-engine compiles: an M2M set's filter that is no
     *  Boolean, the user's Pure, which every edition types (legend-pure refuses it too). */
    private static final Set<String> STRICTER_THAN_ENGINE = Set.of("m5_m2m_filter_not_boolean");

    @Test
    @DisplayName("the clean model compiles in each upstream edition")
    void theCleanModelCompiles() {
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(MappingCheckedAsPureTest.MODEL, Edition.PURE));
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(MappingCheckedAsPureTest.MODEL, Edition.ENGINE));
    }

    @Test
    @DisplayName("legend-pure's edition: its names and structure rules, in lite's words, and no type of a relational set")
    void legendPuresEditionChecksAsLegendPure() {
        assertEquals(List.of(), MappingCheckedAsPureTest.verdicts(Edition.PURE,
                probe -> MappingCheckedAsPureTest.expected(probe, false)));
        // against legend-pure's own verdict: lite is looser where named, and nowhere stricter
        Set<String> looser = new TreeSet<>();
        for (Probe probe : MappingCheckedAsPureTest.PROBES) {
            boolean lite = MappingCheckedAsPureTest.expected(probe, false) != null;
            if (probe.pureRefuses() != lite) {
                assertTrue(probe.pureRefuses(), probe.id() + ": lite refuses what legend-pure compiles");
                looser.add(probe.id());
            }
        }
        assertEquals(new TreeSet<>(MappingCheckedAsPureTest.LOOSER_THAN_PURE), looser);
    }

    @Test
    @DisplayName("legend-engine's edition: what legend-engine refuses, but the named gaps, and no rule of legend-pure's alone")
    void legendEnginesEditionChecksAsLegendEngine() {
        Set<String> looser = new TreeSet<>();
        Set<String> stricter = new TreeSet<>();
        for (Probe probe : MappingCheckedAsPureTest.PROBES) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(probe.model(), Edition.ENGINE);
            if (!failures.isEmpty()) {
                // what it refuses, it refuses once and in the words every edition says
                assertEquals(1, failures.size(), probe.id() + ": " + failures);
                assertTrue(probe.liteRefusal() != null && failures.get(0).contains(probe.liteRefusal()),
                        probe.id() + ": " + failures);
            }
            if (engineRefuses(probe) && failures.isEmpty()) {
                looser.add(probe.id());
            } else if (!engineRefuses(probe) && !failures.isEmpty()) {
                stricter.add(probe.id());
            }
        }
        assertEquals(new TreeSet<>(LOOSER_THAN_ENGINE), looser);
        assertEquals(new TreeSet<>(STRICTER_THAN_ENGINE), stricter);
    }

    /** An AggregationAware mapping: the main set, and one view with a set of its own ({@link #VIEW_LINE}: the
     *  view's line for {@code bookId}). */
    private static final String VIEWS = """
            ###Pure
            Class a::Trade { bookId: Integer[0..1]; notional: Float[0..1]; }

            ###Relational
            Database a::Db
            (
              Table TRADE (ID INTEGER PRIMARY KEY, BOOK_ID INTEGER, NOTIONAL FLOAT)
              Table TRADE_BY_BOOK (BOOK_ID INTEGER PRIMARY KEY, NOTIONAL FLOAT)
            )

            ###Mapping
            Mapping a::M
            (
              *a::Trade: AggregationAware
              {
                Views:
                [
                  (
                    ~modelOperation:
                    {
                      ~canAggregate true,
                      ~groupByFunctions
                      (
                        $this.bookId
                      ),
                      ~aggregateValues
                      (
                        ( ~mapFn: $this.notional, ~aggregateFn: $mapped->sum() )
                      )
                    },
                    ~aggregateMapping: Relational
                    {
                      ~mainTable [a::Db] TRADE_BY_BOOK
                      bookId: [a::Db] TRADE_BY_BOOK.BOOK_ID,
                      notional: [a::Db] TRADE_BY_BOOK.NOTIONAL
                    }
                  )
                ],
                ~mainMapping: Relational
                {
                  ~mainTable [a::Db] TRADE
                  bookId: [a::Db] TRADE.BOOK_ID,
                  notional: [a::Db] TRADE.NOTIONAL
                }
              }
            )
            """;

    private static final String VIEW_LINE = "bookId: [a::Db] TRADE_BY_BOOK.BOOK_ID";

    @Test
    @DisplayName("legend-pure's structure rules reach the set of an AggregationAware view")
    void theStructureRulesReachAViewsSet() {
        // the fourth audit of PR #336, S2: with the rules out of the model's build, a view's set was checked by no
        // edition (lite's told it in the typer's words). The view's set as its main set: legend-pure's and lite's
        // editions refuse a property mapped twice there, in the rule's words; legend-engine's compiles it
        String clean = VIEWS;
        String twice = VIEWS.replace(VIEW_LINE, VIEW_LINE + ",\n          " + VIEW_LINE);
        assertTrue(!twice.equals(clean), "the view's line is in the model");
        for (Edition edition : List.of(Edition.ENGINE, Edition.PURE, Edition.LITE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(clean, edition), edition + ", clean");
        }
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(twice, Edition.ENGINE));
        for (Edition edition : List.of(Edition.PURE, Edition.LITE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(twice, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("Duplicate mappings found for the property 'bookId'"),
                    edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("an upstream edition's compile check expands no mapping; lite's own expands every one")
    void anUpstreamEditionsCompileCheckExpandsNoMapping() {
        // the branch that is the compile route's speed at legend-engine's door: the type-checker's check, run in
        // each edition over one model built once for each (SpecCompiler.checkEveryBody; no layer of the boot's is
        // left out here, which only types more)
        for (Edition edition : List.of(Edition.ENGINE, Edition.PURE)) {
            PureModelContext ctx = (PureModelContext) Compiler.compileModel(MappingCheckedAsPureTest.MODEL);
            new com.legend.compiler.spec.SpecCompiler(ctx, edition).checkEveryBody(Set.of(),
                    com.legend.compiler.NameUniverse.indexed(Set.of()), (deployment, view) -> null);
            assertEquals(Set.of(), ctx.expandedMappings(), edition + " expanded a mapping");
        }
        PureModelContext ctx = (PureModelContext) Compiler.compileModel(MappingCheckedAsPureTest.MODEL);
        new com.legend.compiler.spec.SpecCompiler(ctx, Edition.LITE).checkEveryBody(Set.of(),
                com.legend.compiler.NameUniverse.indexed(Set.of()), (deployment, view) -> null);
        assertTrue(ctx.expandedMappings().containsAll(Set.of("w::M", "w::M2")),
                "lite's check expanded " + ctx.expandedMappings());
    }

    @Test
    @DisplayName("neither upstream edition types a relational set: what lite's own check refuses there compiles")
    void neitherUpstreamEditionTypesARelationalSet() {
        for (String id : MappingCheckedAsPureTest.LITES_TYPES.keySet()) {
            String model = MappingCheckedAsPureTest.probe(id).model();
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.PURE), id);
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE), id);
        }
        // a property of a class read through a Binding: legend-engine compiles it, and lite reads through none yet
        for (String value : List.of("[b::DB] PERSON.PROFILE_JSON", "[b::DB] @PersonFirm | FIRM.PROFILE_JSON")) {
            String model = MappingCheckedAsPureTest.BINDING_MODEL.replace("[b::DB] PERSON.PROFILE_JSON\n",
                    value + "\n");
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE), value);
        }
    }

    /** The type-checker's words for a property a set's function binds twice. */
    private static String twoMappings(String property, String owner) {
        return "property '" + property + "' of '" + owner + "' has two mappings, and a property takes one";
    }

    private static final String JOIN_A = "[w::DB] @PersonFirm";
    private static final String JOIN_B = "[w::DB] @PersonFirmByAge";

    /** The person's set of the clean model, and the firm's. */
    private static final String PERSON_SET = """
              *w::Person: Relational
              {
                ~filter [w::DB] Adults
                ~mainTable [w::DB] PERSON
                name: [w::DB] PERSON.NAME,
                age: [w::DB] PERSON.AGE,
                born: [w::DB] PERSON.BORN,
                kind: EnumerationMapping KM: [w::DB] PERSON.K,
                firm: [w::DB] @PersonFirm
              }
            """;
    private static final String FIRM_SET = """
              *w::Firm: Relational
              {
                ~mainTable [w::DB] FIRM
                legal: [w::DB] FIRM.LEGAL
              }
            """;

    /** A set of the firm's: its head, and its lines after its legal. */
    private static String firmSet(String head, String... more) {
        return "  " + head + ": Relational\n  {\n    ~mainTable [w::DB] FIRM\n    "
                + String.join(",\n    ", Stream.concat(
                        Stream.of("legal: [w::DB] FIRM.LEGAL"), Arrays.stream(more))
                        .toList()) + "\n  }\n";
    }

    private static final String UNION_OF_F1_F2 = "  *w::Firm: Operation { meta::pure::router::operations::"
            + "union_OperationSetImplementation_1__SetImplementation_MANY_(f1, f2) }\n";

    /** The firm's root set and a second one, {@code f2}. */
    private static final String TWO_FIRM_SETS = firmSet("*w::Firm") + firmSet("w::Firm[f2]");

    /** The firm mapped by a union of two sets, {@code f1} and {@code f2}. */
    private static final String FIRM_UNION = UNION_OF_F1_F2 + firmSet("w::Firm[f1]") + firmSet("w::Firm[f2]");

    /** The clean model with a second join, the person's set and the firm's sets as given. */
    private static String placed(String personSets, String firmSets) {
        String model = MappingCheckedAsPureTest.MODEL;
        String join = "  Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)\n";
        assertTrue(model.contains(join) && model.contains(PERSON_SET) && model.contains(FIRM_SET), "the clean model");
        return model.replace(join, join + "  Join PersonFirmByAge(PERSON.AGE = FIRM.ID)\n")
                .replace(PERSON_SET, personSets).replace(FIRM_SET, firmSets);
    }

    /** The person's one set, its firm mapped by {@code firmLines}. */
    private static String person(String... firmLines) {
        return PERSON_SET.replace("    firm: [w::DB] @PersonFirm\n", "    " + String.join(",\n    ", firmLines) + "\n");
    }

    /** The person's root set extending another: the parent's lines for the firm, and the child's own lines. */
    private static String extended(List<String> parentFirmLines, List<String> childLines) {
        return person(parentFirmLines.toArray(String[]::new)).replace("*w::Person:", "w::Person[p0]:")
                + "  *w::Person[c0] extends [p0]: Relational\n  {\n    " + String.join(",\n    ", childLines) + "\n  }\n";
    }

    /**
     * A CLASS'S PROPERTY JOINED TWICE TO ONE SET, the two lines side by side: legend-pure refuses each mapping
     * ("Duplicate mappings found for the property 'firm'"). Legend-engine 4.145.0 compiles each, and what a query
     * that reads the firm then answers goes by where the lines stand (each run on H2, 2026-12-18:
     * {@code docs/records/normalizer-on-demand-2026-12-16/probes/mapped-twice/RESULTS.md}): the last line's join
     * alone; either join's rows; no firm; the firm once; an error.
     */
    private static final Map<String, String> MAPPED_TWICE = mappedTwice();

    private static Map<String, String> mappedTwice() {
        Map<String, String> placements = new LinkedHashMap<>();
        placements.put("two joins, no set named", placed(person("firm: " + JOIN_A, "firm: " + JOIN_B), TWO_FIRM_SETS));
        placements.put("one join twice, no set named",
                placed(person("firm: " + JOIN_A, "firm: " + JOIN_A), TWO_FIRM_SETS));
        placements.put("two joins to the root set by its id",
                placed(person("firm[w_Firm]: " + JOIN_A, "firm[w_Firm]: " + JOIN_B), TWO_FIRM_SETS));
        placements.put("a join, then another to the root set by its id",
                placed(person("firm: " + JOIN_A, "firm[w_Firm]: " + JOIN_B), TWO_FIRM_SETS));
        placements.put("two joins to a set that is not the root",
                placed(person("firm[f2]: " + JOIN_A, "firm[f2]: " + JOIN_B), TWO_FIRM_SETS));
        placements.put("two joins to one member of a union",
                placed(person("firm[f1]: " + JOIN_A, "firm[f1]: " + JOIN_B, "firm[f2]: " + JOIN_A), FIRM_UNION));
        placements.put("one join twice to one member of a union",
                placed(person("firm[f1]: " + JOIN_A, "firm[f1]: " + JOIN_A, "firm[f2]: " + JOIN_A), FIRM_UNION));
        placements.put("two joins, no set named, to a class mapped by a union",
                placed(person("firm: " + JOIN_A, "firm: " + JOIN_B), FIRM_UNION));
        placements.put("two joins in the set a root set extends",
                placed(extended(List.of("firm: " + JOIN_A, "firm: " + JOIN_B), List.of("age: [w::DB] PERSON.AGE")),
                        TWO_FIRM_SETS));
        placements.put("two joins in a set that extends another",
                placed(extended(List.of("firm: " + JOIN_A), List.of("firm: " + JOIN_A, "firm: " + JOIN_B)),
                        TWO_FIRM_SETS));
        return placements;
    }

    /** The same two lines with a line to another set between them: legend-pure 5.99.0 COMPILES each (its count
     *  goes by the line of the property just before; run 2026-12-19), and legend-engine reads each as it reads the
     *  two side by side. */
    private static final Map<String, String> MAPPED_TWICE_A_LINE_BETWEEN = Map.of(
            "one join twice to one member of a union, a line to the other member between",
            placed(person("firm[f1]: " + JOIN_A, "firm[f2]: " + JOIN_A, "firm[f1]: " + JOIN_A), FIRM_UNION),
            "two joins to one member of a union, a line to the other member between",
            placed(person("firm[f1]: " + JOIN_A, "firm[f2]: " + JOIN_A, "firm[f1]: " + JOIN_B), FIRM_UNION),
            "two joins, no set named, a line to another set between",
            placed(person("firm: " + JOIN_A, "firm[f2]: " + JOIN_A, "firm: " + JOIN_B), TWO_FIRM_SETS));

    private static final String AGES = "|w::Person.all()->project(~[age: p|$p.age])->from(w::M, w::RT)";
    private static final String NAMES = "|w::Person.all()->project(~[name: p|$p.name])->from(w::M, w::RT)";
    private static final String FIRMS = "|w::Firm.all()->project(~[legal: f|$f.legal])->from(w::M, w::RT)";
    private static final String LEGALS = "|w::Person.all()->project(~[legal: p|$p.firm.legal])->from(w::M, w::RT)";

    private static void assertRefused(String at, String model, List<String> readings, String words) {
        PureModelContext ctx = (PureModelContext) Compiler.compileModel(model);
        for (String reading : readings) {
            RuntimeException refusal = assertThrows(RuntimeException.class,
                    () -> Compiler.query(ctx, reading).plan("w::RT"), at + ": " + reading);
            assertTrue(String.valueOf(refusal.getMessage()).contains(words),
                    at + ": " + reading + ": " + refusal.getMessage());
        }
    }

    private static void assertAnswers(String at, String model, List<String> queries) {
        PureModelContext ctx = (PureModelContext) Compiler.compileModel(model);
        for (String query : queries) {
            try {
                Compiler.query(ctx, query).plan("w::RT");
            } catch (RuntimeException e) {
                throw new AssertionError(at + ": " + query + ": " + e.getMessage(), e);
            }
        }
    }

    @Test
    @DisplayName("A KNOWN FAULT, pinned: a class's property joined twice to one set is answered by one line or the other, as before this change")
    void aClassPropertyMappedTwiceIsStillAnswered() {
        // NOT WHAT EITHER UPSTREAM ANSWERS, and no part of this change. Lite reads the first line's join where
        // legend-engine reads the last's, the last's in a set that extends another, and both lines' rows where
        // the lines name a set that is not the root, a union's member among them (the record's section 12: 28
        // models on legend-pure, legend-engine and main). Three ways
        // of refusing it were built in PR #336 and each failed an audit: a navigation is read through its join's
        // slot and its routes besides its binding, and lite has no refusal on a property that every one of those
        // readers raises (the design's step 4). What stands: the compile check tells it wherever legend-pure's
        // own count does (lite's and legend-pure's editions), and the first query answers as on main (that it
        // plans is what this test shows; the rows against main's are the record's, section 12). This test leaves,
        // with its placements, when the change that refuses the read lands
        MAPPED_TWICE.forEach((placement, model) -> {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE), placement);
            for (Edition edition : List.of(Edition.PURE, Edition.LITE)) {
                List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
                assertEquals(1, failures.size(), placement + ", " + edition + ": " + failures);
                assertTrue(failures.get(0).contains("Duplicate mappings found for the property 'firm'"),
                        placement + ", " + edition + ": " + failures);
            }
            assertAnswers(placement, model, List.of(AGES, LEGALS, FIRMS));
        });
        // a line to another set between the two: legend-pure compiles these, so every edition does
        MAPPED_TWICE_A_LINE_BETWEEN.forEach((placement, model) -> {
            for (Edition edition : Edition.values()) {
                assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition),
                        placement + ", " + edition);
            }
            assertAnswers(placement, model, List.of(AGES, LEGALS, FIRMS));
        });
        // a set that extends another, its parent's line and its own to one set (one naming the set's id): both
        // upstreams read the child's line, lite the parent's
        String inherited = placed(extended(List.of("firm: " + JOIN_A), List.of("firm[w_Firm]: " + JOIN_B)),
                TWO_FIRM_SETS);
        for (Edition edition : Edition.values()) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(inherited, edition), String.valueOf(edition));
        }
        assertAnswers("the parent's line and the child's", inherited, List.of(AGES, LEGALS, FIRMS));
        // a property embedded twice: legend-pure refuses the mapping; legend-engine answers a projection through
        // it and fails a graph of it (the probe d7); lite reads the last embedded line
        String embeddedTwice = placed(person("firm ( legal: [w::DB] PERSON.NAME )",
                "firm ( legal: [w::DB] PERSON.BORN_TEXT )"), FIRM_SET);
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(embeddedTwice, Edition.ENGINE));
        assertEquals(1, MappingCheckedAsPureTest.compileRoute(embeddedTwice, Edition.PURE).size());
        assertAnswers("embedded twice", embeddedTwice, List.of(AGES, LEGALS, FIRMS));
    }

    @Test
    @DisplayName("a set that extends another: its own one line for a property replaces its parent's two, and answers")
    void aChildsOneLineReplacesItsParentsTwo() {
        // legend-engine reads a set's own lines for a property before its parent's (run 2026-12-18: the child's
        // join's rows); legend-pure refuses the mapping for the parent's two lines
        String model = placed(extended(List.of("firm: " + JOIN_A, "firm: " + JOIN_B), List.of("firm: " + JOIN_A)),
                TWO_FIRM_SETS);
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE));
        assertEquals(1, MappingCheckedAsPureTest.compileRoute(model, Edition.PURE).size());
        assertAnswers("the child's one line", model, List.of(AGES, LEGALS, FIRMS));
    }

    @Test
    @DisplayName("a data type's property with two lines is refused where a query reads it, whichever lines they are and wherever they stand")
    void aDataTypesPropertyWithTwoLinesIsRefusedWhereReadWhateverTheLines() {
        // lite's own question at the first query, not legend-pure's count: a data type's property is read through
        // its binding alone, so no one of two lines is its value. Each kind of line a set can write for it, in
        // every pair and both orders; side by side, and with the set's other lines between them
        List<String> kinds = List.of("[w::DB] PERSON.NAME", "[w::DB] PERSON.BORN_TEXT",
                "concat([w::DB] PERSON.NAME, 'x')", "[w::DB] @PersonFirm | FIRM.LEGAL", "[w::DB] @PersonFirm");
        String first = "    name: [w::DB] PERSON.NAME,\n";
        String last = "    firm: [w::DB] @PersonFirm\n";
        assertTrue(PERSON_SET.contains(first) && PERSON_SET.contains(last), "the person's lines");
        for (String one : kinds) {
            for (String other : kinds) {
                String sideBySide = PERSON_SET.replace(first, "    name: " + one + ",\n    name: " + other + ",\n");
                String apart = PERSON_SET.replace(first, "    name: " + one + ",\n")
                        .replace(last, last.stripTrailing() + ",\n    name: " + other + "\n");
                for (String sets : List.of(sideBySide, apart)) {
                    String at = one + " and " + other + (sets.equals(apart) ? ", apart" : "");
                    String model = placed(sets, FIRM_SET);
                    assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE), at);
                    assertRefused(at, model, List.of(NAMES), twoMappings("name", "w::Person"));
                    assertAnswers(at, model, List.of(AGES, FIRMS));
                }
            }
        }
        // through a set that extends another: the parent's two lines are the child's, and the child's own one
        // line replaces them (legend-engine: "Found 2 property mappings" for the first, the child's line for the
        // second; run 2026-12-18)
        String two = "name: [w::DB] PERSON.NAME,\n    name: [w::DB] PERSON.BORN_TEXT";
        String parent = PERSON_SET.replace("*w::Person:", "w::Person[p0]:")
                .replace("name: [w::DB] PERSON.NAME", two);
        assertTrue(parent.contains(two), "the parent's two lines");
        String inherits = placed(parent + "  *w::Person[c0] extends [p0]: Relational\n  {\n"
                + "    age: [w::DB] PERSON.AGE\n  }\n", FIRM_SET);
        assertRefused("the parent's two lines", inherits, List.of(NAMES), twoMappings("name", "w::Person"));
        assertAnswers("the parent's two lines", inherits, List.of(AGES));
        String replaces = placed(parent + "  *w::Person[c0] extends [p0]: Relational\n  {\n"
                + "    name: [w::DB] PERSON.NAME\n  }\n", FIRM_SET);
        assertAnswers("the child's one line", replaces, List.of(NAMES, AGES));
    }

    @Test
    @DisplayName("a grouped set that writes one property on two of its lines is refused as a compile error, and its child's own one line answers")
    void aGroupedSetsTwoLinesAreRefusedAndItsChildsOneLineAnswers() {
        String name = "name: [w::DB] PERSON.NAME";
        String sum = "age: sum([w::DB] PERSON.AGE)";
        Map<List<String>, String> twice = Map.of(
                List.of(name, sum, "age: max([w::DB] PERSON.AGE)"), "duplicate column 'age' in ~[…]",
                List.of(name, "name: max([w::DB] PERSON.NAME)", sum), "the column 'name' already exists");
        twice.forEach((lines, words) -> {
            String at = String.join(" and ", lines);
            String grouped = "Relational\n  {\n    ~groupBy([w::DB] PERSON.NAME)\n    ~mainTable [w::DB] PERSON\n    "
                    + String.join(",\n    ", lines) + "\n  }\n";
            String alone = placed("  *w::Person: " + grouped, FIRM_SET);
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(alone, Edition.ENGINE), at);
            assertRefused(at, alone, List.of(NAMES, AGES), "in function 'w::M$class$w::Person': " + words);
            // each child's own line replaces both its parent wrote for that property
            assertAnswers(at, placed("  w::Person[p0]: " + grouped + "  *w::Person[c0] extends [p0]: Relational\n  {\n    "
                    + (words.contains("'age'") ? sum : name) + "\n  }\n", FIRM_SET), List.of(NAMES, AGES));
        });
    }

    /** The clean model with the firm's address a class of its own, on a table of its own, and joins to it from the
     *  person's table (for a firm embedded in the person's row) and from the firm's. */
    private static String withAddress(String personSets, String firmSets) {
        String model = MappingCheckedAsPureTest.MODEL;
        String firm = "Class w::Firm { legal: String[0..1]; }\n";
        String table = "  Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(200))\n";
        String join = "  Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)\n";
        assertTrue(model.contains(firm) && model.contains(table) && model.contains(join)
                && model.contains(PERSON_SET) && model.contains(FIRM_SET), "the clean model");
        return model
                .replace(firm, "Class w::Addr { city: String[0..1]; }\n"
                        + "Class w::Firm { legal: String[0..1]; addr: w::Addr[0..1]; }\n")
                .replace(table, "  Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(200), ADDR_ID INTEGER)\n"
                        + "  Table ADDR (ID INTEGER PRIMARY KEY, CITY VARCHAR(200))\n")
                .replace(join, join + "  Join PersonAddr(PERSON.FIRM_ID = ADDR.ID)\n"
                        + "  Join PersonAddrByAge(PERSON.AGE = ADDR.ID)\n"
                        + "  Join FirmAddr(FIRM.ADDR_ID = ADDR.ID)\n  Join FirmAddrById(FIRM.ID = ADDR.ID)\n")
                .replace(PERSON_SET, personSets)
                .replace(FIRM_SET, firmSets + "  *w::Addr: Relational\n  {\n    ~mainTable [w::DB] ADDR\n"
                        + "    city: [w::DB] ADDR.CITY\n  }\n");
    }

    private static final String CITIES = "|w::Person.all()->project(~[city: p|$p.firm.addr.city])->from(w::M, w::RT)";
    private static final String GRAPH_OF_CITIES = "|w::Person.all()->graphFetch(#{w::Person{name, firm{legal,"
            + " addr{city}}}}#)->serialize(#{w::Person{name, firm{legal, addr{city}}}}#)->from(w::M, w::RT)";

    @Test
    @DisplayName("A KNOWN FAULT, pinned: a class's property joined twice inside an embedded mapping, or in a union's member reached through routes, is answered too")
    void aClassPropertyMappedTwiceBeyondItsOwnSetIsStillAnswered() {
        // the placements beyond the person's own lines (the seventh audit of PR #336, S1): the probes' e1 and e2,
        // and the fifth audit's shapes, a union's member that joins its address twice, reached through the person's
        // routes to the members and through an association's own mapping. What this shows is that each plans;
        // that what it plans is main's SQL is the record's cell-by-cell run and the seventh audit's comparison
        // (section 12). It leaves with aClassPropertyMappedTwiceIsStillAnswered
        String legal = "legal: [w::DB] PERSON.NAME";
        String addr = "addr: [w::DB] @PersonAddr";
        for (String second : List.of("addr: [w::DB] @PersonAddrByAge", addr)) {
            String model = withAddress(person("firm ( " + legal + ", " + addr + ", " + second + " )"), FIRM_SET);
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE), second);
            List<String> pure = MappingCheckedAsPureTest.compileRoute(model, Edition.PURE);
            assertEquals(1, pure.size(), second + ": " + pure);
            assertTrue(pure.get(0).contains("Duplicate mappings found for the property 'addr' in the embedded"
                    + " mapping for 'firm'"), pure.get(0));
            assertAnswers(second, model, List.of(CITIES, GRAPH_OF_CITIES, LEGALS, AGES, FIRMS));
        }
        String routed = person("firm[f1]: " + JOIN_A, "firm[f2]: " + JOIN_A);
        String firmAddr = "addr: [w::DB] @FirmAddr";
        List<String> throughTheMembers = List.of(CITIES, LEGALS, GRAPH_OF_CITIES, FIRMS, AGES);
        String clean = withAddress(routed,
                UNION_OF_F1_F2 + firmSet("w::Firm[f1]", firmAddr) + firmSet("w::Firm[f2]", firmAddr));
        for (Edition edition : Edition.values()) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(clean, edition), String.valueOf(edition));
        }
        assertAnswers("the clean model", clean, throughTheMembers);
        Map<String, String> members = new LinkedHashMap<>();
        members.put("two joins", firmSet("w::Firm[f1]", firmAddr, "addr: [w::DB] @FirmAddrById"));
        members.put("one join twice", firmSet("w::Firm[f1]", firmAddr, firmAddr));
        members.put("embedded twice", firmSet("w::Firm[f1]", "addr ( city: [w::DB] FIRM.LEGAL )",
                "addr ( city: [w::DB] FIRM.LEGAL )"));
        members.forEach((how, f1) -> {
            String model = withAddress(routed, UNION_OF_F1_F2 + f1 + firmSet("w::Firm[f2]", firmAddr));
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE), how);
            assertEquals(1, MappingCheckedAsPureTest.compileRoute(model, Edition.PURE).size(), how);
            assertAnswers(how, model, throughTheMembers);
        });
        // the same members reached by an association's own mapping, a line to each
        String association = "  w::PersonFirm: Relational\n  {\n    AssociationMapping\n    (\n"
                + "      firm[w_Person, f1]: " + JOIN_A + ",\n      firm[w_Person, f2]: " + JOIN_A + "\n    )\n  }\n";
        String unmapped = PERSON_SET.replace(",\n    firm: [w::DB] @PersonFirm\n", "\n");
        assertTrue(!unmapped.equals(PERSON_SET), "the person's set without its firm");
        String byAssociation = withAddress(unmapped, UNION_OF_F1_F2
                + firmSet("w::Firm[f1]", firmAddr, "addr: [w::DB] @FirmAddrById") + firmSet("w::Firm[f2]", firmAddr)
                + association);
        assertAnswers("by an association mapping", byAssociation, List.of(CITIES, LEGALS, GRAPH_OF_CITIES, AGES));
    }

    @Test
    @DisplayName("the read back from the firm, which a line of the person's does not map, is refused whether the person's set has one line for its firm or two")
    void theReadBackFromTheFirmIsRefusedWithOneLineOrTwo() {
        // a line of the person's does not map the association's other direction: legend-engine refuses the read
        // ("The system can't find a mapping for the property 'w::Firm.staff'", the probes), and so does lite, on
        // main too, with one line and with two in either order (each run on main, 2026-12-19). The forward read
        // goes by the first line's join (aClassPropertyMappedTwiceIsStillAnswered). The fifth audit of PR #336
        // (its S5) reported a model of its own where main plans the first line's join for this read: not this one
        String staff = "|w::Firm.all()->project(~[n: f|$f.staff.name])->from(w::M, w::RT)";
        for (List<String> lines : List.of(List.of("firm: " + JOIN_A), List.of("firm: " + JOIN_A, "firm: " + JOIN_B),
                List.of("firm: " + JOIN_B, "firm: " + JOIN_A))) {
            String model = placed(person(lines.toArray(String[]::new)), FIRM_SET);
            assertRefused(String.valueOf(lines), model, List.of(staff),
                    "association 'w::PersonFirm' is not mapped in mapping 'w::M'");
            assertAnswers(String.valueOf(lines), model, List.of(LEGALS, FIRMS));
        }
    }

    @Test
    @DisplayName("a data type's property with two lines inside an embedded mapping: refused where read, and the embedded mapping's other properties answer")
    void aDataTypesPropertyMappedTwiceInAnEmbeddedMapping() {
        // legend-engine 4.145.0: "Found 2 property mappings found for: "legal" in "w_Person_firm"" for a query
        // that reads the legal, and the address through the join answers (run 2026-12-18, probe e3)
        String legal = "legal: [w::DB] PERSON.NAME";
        String addr = "addr: [w::DB] @PersonAddr";
        String clean = withAddress(person("firm ( " + legal + ", " + addr + " )"), FIRM_SET);
        for (Edition edition : Edition.values()) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(clean, edition), String.valueOf(edition));
        }
        assertAnswers("the clean model", clean, List.of(LEGALS, CITIES, AGES));
        String model = withAddress(person("firm ( " + legal + ", legal: [w::DB] PERSON.BORN_TEXT, " + addr + " )"),
                FIRM_SET);
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE));
        assertEquals(1, MappingCheckedAsPureTest.compileRoute(model, Edition.PURE).size());
        assertAnswers("the embedded legal", model, List.of(AGES, CITIES));
        assertRefused("the embedded legal", model, List.of(LEGALS), twoMappings("legal", "w::Firm"));
    }

    @Test
    @DisplayName("a data type's property mapped by two lines: compiled as legend-engine compiles it, refused where a query reads it, as legend-engine refuses it")
    void aPropertyMappedByTwoLinesIsRefusedWhereAQueryReadsIt() {
        // legend-engine 4.145.0 compiles the mapping, answers a query that does not read the property, and refuses
        // one that reads it ("Found 2 property mappings found for: \"legal\"": a data type's property has one
        // mapping a set, core/pure/router/store/builder.pure; run 2026-12-18, the record's section 11). lite
        // answered such a query with the last line until that day. The set's function binds the property twice,
        // and the typer refuses it where a query reads it, in a projection as in a graph
        String model = MappingCheckedAsPureTest.probe("s2_property_twice").model();
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE));
        assertEquals(1, MappingCheckedAsPureTest.compileRoute(model, Edition.PURE).size());
        assertAnswers("s2", model, List.of(AGES));
        assertRefused("s2", model, List.of(
                "|w::Person.all()->project(~[legal: p|$p.firm.legal])->from(w::M, w::RT)",
                "|w::Firm.all()->project(~[legal: f|$f.legal])->from(w::M, w::RT)",
                "|w::Firm.all()->graphFetch(#{w::Firm{legal}}#)->serialize(#{w::Firm{legal}}#)->from(w::M, w::RT)"),
                twoMappings("legal", "w::Firm"));
    }

    @Test
    @DisplayName("an association line whose chain does not start at its source set's table: legend-pure's rule alone")
    void anAssociationChainFromAnotherTableIsLegendPuresRule() {
        // legend-engine's testAssociationAndComplexPropertyCompilerErrors: legend-pure refuses the mapping
        // (RelationalAssociationImplementationValidator); legend-engine records a warning ("the join ... does not
        // contain the source table") and compiles it. The staff line's chain starts at OTHER, not at the firm's FIRM
        String model = MappingCheckedAsPureTest.MODEL.replace("""
                  *w::Firm: Relational
                  {
                    ~mainTable [w::DB] FIRM
                    legal: [w::DB] FIRM.LEGAL
                  }
                """, """
                  *w::Firm: Relational
                  {
                    ~mainTable [w::DB] FIRM
                    legal: [w::DB] FIRM.LEGAL
                  }
                  w::PersonFirm: Relational
                  {
                    AssociationMapping
                    (
                      staff: [w::DB] @Other > @PersonFirm
                    )
                  }
                """);
        assertTrue(model.contains("@Other > @PersonFirm"), "the model holds the line");
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE));
        for (Edition edition : List.of(Edition.PURE, Edition.LITE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("the join 'Other' does not join the table 'FIRM'"),
                    edition + ": " + failures);
        }
        // on legend-engine's edition a query that reads the line is refused, in the rule's words, and no other
        assertAnswers("staff", model, List.of(AGES, FIRMS));
        assertRefused("staff", model,
                List.of("|w::Firm.all()->project(~[n: f|$f.staff.name])->from(w::M, w::RT)"),
                "the join 'Other' does not join the table 'FIRM', which its chain has reached; PM='staff'");
    }

    @Test
    @DisplayName("a property of many values mapped by two lines is refused where a query reads it, as one that takes one value is")
    void aPropertyOfManyValuesMappedByTwoLinesIsRefusedWhereAQueryReadsIt() {
        // two values would fit a property of many, and neither upstream reads both (legend-pure refuses the
        // mapping, legend-engine a query that reads the property): bound twice, so refused on the property, and a
        // query that does not read it answers (the whole set was refused until the mapped-twice rule was one)
        String line = "name: [w::DB] PERSON.NAME,\n";
        String model = MappingCheckedAsPureTest.MODEL.replace(line,
                line + "    nicks: [w::DB] PERSON.NAME,\n    nicks: [w::DB] PERSON.NAME,\n");
        assertTrue(model.contains("nicks: [w::DB] PERSON.NAME"), "the model holds the two lines");
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE));
        assertEquals(1, MappingCheckedAsPureTest.compileRoute(model, Edition.PURE).size());
        assertAnswers("nicks", model, List.of(FIRMS, AGES));
        assertRefused("nicks", model,
                List.of("|w::Person.all()->project(~[nicks: p|$p.nicks])->from(w::M, w::RT)"),
                twoMappings("nicks", "w::Person"));
    }
}
