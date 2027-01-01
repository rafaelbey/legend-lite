// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.legend.error.TypeInferenceException;
import com.legend.exec.Sessions;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@code tdsContains} in a class's filter: the answers are legend-engine's. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class TdsContainsIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class d::Person { id: Integer[1]; name: String[0..1]; boss: d::Person[0..1]; }
            ###Relational
            Database d::DB ( Table P (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), BOSS INTEGER) Join Boss(P.BOSS = {target}.ID) )
            ###Mapping
            Mapping d::M
            (
              *d::Person: Relational { ~mainTable [d::DB] P id: [d::DB] P.ID, name: [d::DB] P.NAME, boss: [d::DB] @Boss }
            )
            ###Connection
            RelationalDatabaseConnection d::C
            {
              store: d::DB; type: H2; auth: DefaultH2;
              specification: LocalH2 { testDataSetupCSV: 'default\\nP\\nID,NAME,BOSS\\n1,Ann,\\n2,Bob,1\\n3,Cy,1\\n4,,3\\n-'; };
            }
            ###Runtime
            Runtime d::R { mappings: [ d::M ]; connections: [ d::DB: [ c: d::C ] ]; }
            """;

    /** The persons {@code condition} keeps; in it {@code P2} is the persons whose id is above 2, and {@code ~} a bar. */
    private static List<String> ids(String condition) {
        try (Sessions.Session session = LaneFloor.backend().openSession()) {
            return Lean.established(MODEL.replace("type: H2;", "type: " + LaneFloor.backend().type() + ";"),
                    "|d::Person.all()->filter(x|" + condition.replace('~', '|').replaceAll("P(\\d)", "d::Person.all()->filter(p|\\$p.id > $1)")
                            + ")->project([x|$x.id], ['id'])", "d::R", session)
                    .rows().stream().map(r -> String.valueOf(r.get(0))).sorted().toList();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "$x->tdsContains(x~$x.id, P2->project([p~$p.id], ['i']))                                          | 3 4",
            "$x->tdsContains(q~$q.id, P2->project([p~$p.id], ['i']))                                          | 3 4",
            "!$x->tdsContains(q~$q.id, P2->project([p~$p.id], ['i']))                                         | 1 2",
            "$x.id == 1 ~~ $x->tdsContains(q~$q.id, P3->project([p~$p.id], ['i']))                            | 1 4",
            "$x->tdsContains([a~$a.id, b~$b.name], P1->project([p~$p.id, p~$p.name], ['i', 'n']))             | 2 3 4",
            "$x->tdsContains([a~$a.id, b~$b.id], P1->project([p~$p.id, p~$p.id - 1], ['i', 'j']))             | ''",
            "$x->tdsContains(q~$q.name, P0->project([p~$p.name], ['n']))                                      | 1 2 3 4",
            "$x->tdsContains(q~$q.name, P2->project([p~$p.name], ['n']))                                      | 3 4",
            "$x->tdsContains(q~$q.boss.name, P0->project([p~$p.name], ['n']))                                 | 1 2 3 4",
            "$x.boss->toOne()->tdsContains(q~$q.id, P2->project([p~$p.id], ['i']))                            | 4",
            "$x->tdsContains([a~if($a.id > 2, ~'big', ~'small')], P3->project([p~'big'], ['n']))              | 3 4",
            "$x->tdsContains(q~$q.id, P0->filter(y~$y->tdsContains(r~$r.id, P2->project([p~$p.id], ['i'])))->project([p~$p.id], ['i'])) | 3 4",
            "$x.id == P0->filter(y~$y->tdsContains(y~$y.id, P3->project([p~$p.id], ['i'])))->toOne().id                 | 4",
            "P0->filter(y~$y->tdsContains(y~$y.id, P3->project([p~$p.id], ['i'])))->isNotEmpty()                         | 1 2 3 4"})
    void aRowHoldsTheObjectsValues(String condition, String ids) {
        assertEquals(ids.isEmpty() ? List.of() : List.of(ids.split(" ")), ids(condition));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "$x->tdsContains([q~$q.id], ['k'], P2->project([p~$p.id], ['i']), {a,b~$a.getInteger('k') < $b.getInteger('i')}) | 1 2 3",
            "$x->tdsContains([q~$q.id, r~$r.name], ['k', 'm'], P2->project([p~$p.id, p~$p.name], ['i', 'n']), {a,b~$a.getInteger('k') == $b.getInteger('i') && $a.getString('m') == $b.getString('n')}) | 3 4",
            "$x->tdsContains([a~$a.id], ['k'], P2->project([p~$p.id, p~$p.name], ['i', 'n']), {a,b~$a.getInteger('k') == $b.getInteger('i')}) | 3 4"})
    void anOperationOfTheTwoRowsHolds(String condition, String ids) {
        assertEquals(List.of(ids.split(" ")), ids(condition));
    }

    /** A query-level let, whose value the resolver has read before the statement that uses it. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "$y->tdsContains(y~$y.id, P3->project([p~$p.id], ['i']))",
            "$y->tdsContains([q~$q.id], ['k'], P3->project([p~$p.id], ['i']), {a,b~$a.getInteger('k') == $b.getInteger('i')})"})
    void inALetsValue(String condition) {
        try (Sessions.Session session = LaneFloor.backend().openSession()) {
            assertEquals(List.of("[4]"), Lean.established(MODEL.replace("type: H2;", "type: " + LaneFloor.backend().type() + ";"),
                    "{|let b = d::Person.all()->filter(y|" + condition.replace('~', '|').replace("P3", "d::Person.all()->filter(p|$p.id > 3)")
                            + ")->toOne(); d::Person.all()->filter(x|$x.id == $b.id)->project([x|$x.id], ['id']);}", "d::R", session)
                    .rows().stream().map(String::valueOf).toList());
        }
    }

    @Test
    void aFunctionForEachColumn() {
        assertEquals("Number of functions doesn't match TDS columns, Functions number: 1, TDSColumns number: 2",
                assertThrows(TypeInferenceException.class,
                        () -> ids("$x->tdsContains(q~$q.id, P0->project([p~$p.id, p~$p.name], ['i', 'n']))")).getMessage());
    }
}
