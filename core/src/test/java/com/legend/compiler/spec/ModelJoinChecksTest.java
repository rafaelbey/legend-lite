// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.model.MappingExpansion;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A MODEL JOIN'S CONDITION IS TYPED ONCE, over an object of each of its ends' classes, by the function its association is
 * written as: the compile check takes that typing, and types the condition besides for the sets of another class or of
 * other properties of their own alone ({@link ModelJoinChecks}).
 */
class ModelJoinChecksTest {

    private static final String CONDITION = "$staff.firmId == $firm.id";

    /** {@code key} is the mapping's own, declared one over a column that may hold none. */
    private static final String MODEL = """
            Class m::Firm { id: Integer[1]; region: String[0..1]; rate: Decimal[0..1]; }
            Class m::Person { name: String[0..1]; firmId: Integer[0..1]; code: String[1]; sure: Boolean[0..1]; maybe: Boolean[0..1]; }
            Association m::PF { firm: m::Firm[0..1]; staff: m::Person[*]; }
            function m::same(a: Integer[1], b: Integer[1]): Boolean[1] { $a == $b }
            function m::people(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{m::DB.PERSON}# }
            ###Relational
            Database m::DB
            (
              Table FIRM (ID INTEGER PRIMARY KEY, REGION VARCHAR(10), RATE DECIMAL(10, 2))
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(10), FIRM_ID INTEGER, CODE VARCHAR(10) NOT NULL, SURE BIT NOT NULL, MAYBE BIT)
            )
            ###Mapping
            Mapping m::M
            (
              *m::Firm[f]: Relational
              {
                ~mainTable [m::DB] FIRM
                id: [m::DB] FIRM.ID,
                region: [m::DB] FIRM.REGION,
                rate: [m::DB] FIRM.RATE
              }
              *m::Person[p]: Relation
              {
                ~func m::people():Relation<Any>[1]
                name: NAME,
                firmId: FIRM_ID,
                code: CODE,
                sure: SURE,
                maybe: MAYBE,
                +key: Integer[1]: FIRM_ID
              }
              m::PF: ModelJoin
              {
                {firm: m::Firm[1], staff: m::Person[1] | $staff.firmId == $firm.id}
              }
            )
            """;

    @Test
    void aConditionIsWhatItIsOfTheEndsClasses() {
        for (String condition : List.of(CONDITION, "$staff.key == $firm.id", "$staff.key > $firm.id",
                "$staff.code == $firm.region && ($firm.rate > 1D)", "$staff.firmId->in([1, 2]) || $staff.name == 'x'",
                "[1, 2]->exists(x|$x == $firm.id)", "m::same($staff.key, $firm.id)")) {
            assertEquals(List.of(), failures(condition), condition);
        }
        for (Map.Entry<String, String> refusal : Map.of(
                "m::same($staff.code, $firm.id)", "in call to 'm::same', argument 1: expected Integer, got String",
                "m::same($staff.firmId, $firm.id)",
                "in call to 'm::same', argument 1: multiplicity [0..1] is not compatible with [1]",
                "$staff.sure", "ModelJoin property mapping function should return 'Boolean[1]'",
                "$staff.nope == $firm.id", "class m::Person has no property 'nope'",
                // the names of the function's own parameters are no names of the condition's
                "$a.id == $firm.id", "unbound variable '$a'").entrySet()) {
            assertEquals(List.of(refusal.getValue()), failures(refusal.getKey()), refusal.getKey());
        }
        assertTrue(failures("$staff.name == $firm.id").get(0).startsWith("== compares String with Integer"));
    }

    @Test
    void theSetsAConditionReadsAlikeAreAskedOnce() {
        String key = "$staff.key == $firm.id";
        assertEquals(List.of(), join(MODEL).programs());
        assertEquals(List.of(), join(withAnotherSet("+key: Integer[0..1]: FIRM_ID")).programs());
        assertEquals(List.of(), join(withAnotherSet("+key: Integer[1]: FIRM_ID").replace(CONDITION, key)).programs());
        MappingExpansion.ModelJoinTyping apart =
                join(withAnotherSet("+key: Integer[0..1]: FIRM_ID").replace(CONDITION, key));
        assertTrue(apart.itself());
        assertEquals(1, apart.programs().size());
    }

    /** Of two mappings of one association, each is held to the rule. */
    @Test
    void eachMappingOfAnAssociationIsAsked() {
        String join = MODEL.substring(MODEL.indexOf("m::PF: ModelJoin"), MODEL.lastIndexOf(")"));
        String wrong = join.replace("$staff.firmId", "$staff.nope");
        for (String two : List.of(join + wrong, wrong + join)) {
            assertEquals(List.of("class m::Person has no property 'nope'"), Compiler.compileFailures(
                    MODEL.replace(join, two), Edition.LITE).stream().map(RuntimeException::getMessage).toList());
        }
    }

    /** The model with a second set of {@code m::Person}, of the one line {@code line}. */
    private static String withAnotherSet(String line) {
        String set = "*m::Person[p]: Relation\n";
        assertTrue(MODEL.contains(set));
        return MODEL.replace(set, "m::Person[q]: Relation { ~func m::people():Relation<Any>[1] " + line + " }\n  " + set);
    }

    private static MappingExpansion.ModelJoinTyping join(String model) {
        return Compiler.compileModel(model).index().orElseThrow().records().stream()
                .filter(record -> record.mappingFqn().equals("m::M")).findFirst().orElseThrow().modelJoins().get(0);
    }

    private static List<String> failures(String condition) {
        return Compiler.compileFailures(MODEL.replace(CONDITION, condition), Edition.LITE).stream()
                .map(RuntimeException::getMessage).toList();
    }
}
