// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.legend.error.DataError;
import com.legend.exec.Sessions;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code toOneMany()} on stored objects, or on what a query reads off them, answers what the query without it does, as
 *  legend-engine's does; on values the query wrote it is checked. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ToOneManyIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class t::Person { id: Integer[1]; name: String[0..1]; tasks: t::Task[*]; titles() { $this.tasks.title->toOneMany() }: String[1..*]; }
            Class t::Task { title: String[0..1]; pri: Integer[1]; }
            ###Relational
            Database t::DB ( Table P (ID INTEGER PRIMARY KEY, NAME VARCHAR(20)) Table T (ID INTEGER PRIMARY KEY, PID INTEGER, TITLE VARCHAR(20), PRI INTEGER)
              Join PT(P.ID = T.PID) )
            ###Mapping
            Mapping t::M
            (
              *t::Person: Relational { ~mainTable [t::DB] P id: [t::DB] P.ID, name: [t::DB] P.NAME, tasks: [t::DB] @PT }
              *t::Task: Relational { ~mainTable [t::DB] T title: [t::DB] T.TITLE, pri: [t::DB] T.PRI }
            )
            ###Connection
            RelationalDatabaseConnection t::C
            {
              store: t::DB; type: H2; auth: DefaultH2;
              specification: LocalH2 { testDataSetupCSV: 'default\\nP\\nID,NAME\\n1,Ann\\n2,Bob\\n3,\\n-\\ndefault\\nT\\nID,PID,TITLE,PRI\\n1,1,a,3\\n2,1,b,1\\n3,3,c,2\\n-'; };
            }
            ###Runtime
            Runtime t::R { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

    private static List<String> rows(String query) {
        try (Sessions.Session session = LaneFloor.backend().openSession()) {
            return Lean.established(MODEL.replace("type: H2;", "type: " + LaneFloor.backend().type() + ";"), query, "t::R", session)
                    .rows().stream().map(String::valueOf).sorted().toList();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "$x.tasks.title->toOneMany()                   | [1, a];[1, b];[2, null];[3, c]",
            "$x.tasks->toOneMany().title                   | [1, a];[1, b];[2, null];[3, c]",
            "$x.tasks->map(k~$k.title)->toOneMany()        | [1, a];[1, b];[2, null];[3, c]",
            "$x.titles()                                   | [1, a];[1, b];[2, null];[3, c]",
            "$x.tasks->filter(k~$k.pri > 1).title->toOneMany() | [1, a];[2, null];[3, c]",
            "if($x.id == 1, ~$x.name, ~$x.name)->toOneMany() | [1, Ann];[2, Bob];[3, null]",
            "$x.name->toOneMany()                          | [1, Ann];[2, Bob];[3, null]",
            "$x.titles()->toOneMany()                      | [1, a];[1, b];[2, null];[3, c]",
            "$x.tasks->toOneMany()->toOneMany().title->toOneMany()->toOneMany() | [1, a];[1, b];[2, null];[3, c]"})
    void aPropertysValuesAreTheirRows(String read, String rows) {
        assertEquals(List.of(rows.split(";")),
                rows("|t::Person.all()->project([x|$x.id, x|" + read.replace('~', '|') + "], ['id', 'v'])"));
    }

    @Test
    void theObjectsThemselves() {
        assertEquals(List.of("[1]", "[2]", "[3]"), rows("|t::Person.all()->toOneMany()->project([x|$x.id], ['id'])"));
        assertEquals(List.of("[1]", "[3]"),
                rows("|t::Person.all()->filter(x|$x.tasks->isNotEmpty())->toOneMany()->project([x|$x.id], ['id'])"));
    }

    /** A call that hands its values on to a function stays as written: the function reads the list it makes. */
    @ParameterizedTest
    @ValueSource(strings = {"$x.tasks.title->toOneMany()->exists(t|$t == 'a')",
            "$x.tasks.title->toOneMany()->map(t|$t->toUpper())->exists(t|$t == 'A')"})
    void aCallAFunctionReadsStays(String condition) {
        assertEquals(List.of("[1]"), rows("|t::Person.all()->filter(x|" + condition + ")->project([x|$x.id], ['id'])"));
    }

    @Test
    void aGroupsKeyAndAnAggregatesValues() {
        assertEquals(List.of("[a, 1]", "[b, 1]", "[c, 3]", "[null, 2]"),
                rows("|t::Person.all()->groupBy([x|$x.tasks.title->toOneMany()], [agg(x|$x.id, y|$y->sum())], ['t', 's'])"));
        assertEquals(List.of("[Ann, 2]", "[Bob, 0]", "[null, 1]"),
                rows("|t::Person.all()->groupBy([x|$x.name], [agg(x|$x.tasks.title->toOneMany(), y|$y->count())], ['n', 'c'])"));
    }

    @Test
    void valuesTheQueryWroteAreChecked() {
        assertRaises("[]->cast(@String)->toOneMany()");
    }

    @Test
    void writtenValuesChosenByAStoredOneAreChecked() {
        assertRaises("if($x.id == 1, |['p', 'q'], |[])->toOneMany()");
    }

    @Test
    void valuesAMapWritesAreChecked() {
        assertRaises("$x->map(k|if($k.id == 1, |['p', 'q'], |[]))->toOneMany()");
    }

    private static void assertRaises(String written) {
        assertThrows(DataError.class, () -> rows("|t::Person.all()->project([x|$x.id, x|" + written + "], ['id', 'v'])"));
    }
}
