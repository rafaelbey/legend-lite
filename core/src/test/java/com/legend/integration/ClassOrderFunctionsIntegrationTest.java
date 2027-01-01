// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.legend.error.CatalogFeature;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@code tail}, {@code init}, {@code first}, {@code last} and {@code reverse} of a class's sorted objects are Pure's
 *  (register: order-functions-over-stored-objects). */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ClassOrderFunctionsIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class o::Person { id: Integer[1]; tasks: o::Task[*]; }
            Class o::Task { title: String[1]; }
            ###Relational
            Database o::DB ( Table P (ID INTEGER PRIMARY KEY) Table T (ID INTEGER PRIMARY KEY, PID INTEGER, TITLE VARCHAR(9))
              Join PT(P.ID = T.PID) )
            ###Mapping
            Mapping o::M
            (
              *o::Person: Relational { ~mainTable [o::DB] P id: [o::DB] P.ID, tasks: [o::DB] @PT }
              *o::Task: Relational { ~mainTable [o::DB] T title: [o::DB] T.TITLE }
            )
            ###Connection
            RelationalDatabaseConnection o::C
            {
              store: o::DB; type: H2; auth: DefaultH2;
              specification: LocalH2 { testDataSetupCSV: 'default\\nP\\nID\\n3\\n1\\n4\\n2\\n-\\ndefault\\nT\\nID,PID,TITLE\\n1,1,a\\n2,1,b\\n3,3,c\\n4,4,d\\n5,4,e\\n-'; };
            }
            ###Runtime
            Runtime o::R { mappings: [ o::M ]; connections: [ o::DB: [ c: o::C ] ]; }
            """;

    private static List<String> ids(String query) {
        return firstCells(query + "->project([x|$x.id], ['id'])");
    }

    private static List<String> firstCells(String query) {
        try (Sessions.Session session = LaneFloor.backend().openSession()) {
            return Lean.established(MODEL.replace("type: H2;", "type: " + LaneFloor.backend().type() + ";"),
                    "|o::Person.all()" + query, "o::R", session)
                    .rows().stream().map(r -> String.valueOf(r.get(0))).toList();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "->tail()                               | 2 3 4",
            "->init()                               | 1 2 3",
            "->first()                              | 1",
            "->last()                               | 4",
            "->reverse()                            | 4 3 2 1",
            "->reverse()->init()                    | 4 3 2",
            "->filter(x~$x.id > 1)->init()          | 2 3",
            "->init()->filter(x~$x.id > 1)          | 2 3",
            "->init()->tail()                       | 2 3",
            "->init()->init()                       | 1 2",
            "->init()->last()                       | 3",
            "->filter(x~$x.id > 9)->init()          | ''",
            "->filter(x~$x.id > 9)->tail()          | ''"})
    void overASort(String functions, String ids) {
        assertEquals(ids.isEmpty() ? List.of() : List.of(ids.split(" ")),
                ids("->sortBy(x|$x.id)" + functions.replace('~', '|')));
    }

    /** The objects by parity, each parity by id: 2 4 1 3. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "->reverse()                                  | 3 1 4 2",
            "->tail()                                     | 4 1 3",
            "->init()                                     | 2 4 1",
            "->first()                                    | 2",
            "->last()                                     | 3",
            "->filter(x~$x.id != 4)->init()               | 2 1",
            "->take(3)->last()                            | 1",
            "->take(3)->sortBy(x~$x.id > 9)->reverse()    | 1 4 2",
            "->tail()->init()                             | 4 1"})
    void overTwoSortsTheFirstDecidesAmongEquals(String functions, String ids) {
        assertEquals(List.of(ids.split(" ")),
                ids("->sortBy(x|$x.id)->sortBy(x|$x.id == 1 || $x.id == 3)" + functions.replace('~', '|')));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "->init()                               | 2 4 1",
            "->last()                               | 3",
            "->reverse()                            | 3 1 4 2"})
    void aToOneManyBetweenTwoSortsKeepsTheirOrder(String functions, String ids) {
        assertEquals(List.of(ids.split(" ")),
                ids("->sortBy(x|$x.id)->toOneMany()->sortBy(x|$x.id == 1 || $x.id == 3)" + functions));
    }

    /** The first and the last object have two tasks each: a cut that counted joined rows would keep one of them. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "->tail().tasks.title                   | c d e",
            "->init().tasks.title                   | a b c",
            "->init().tasks->filter(k~$k.title != 'a').title | b c"})
    void theTasksOfTheObjectsLeftAreRead(String functions, String titles) {
        assertEquals(List.of(titles.split(" ")),
                firstCells("->sortBy(x|$x.id)" + functions.replace('~', '|')).stream().sorted().toList());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "->tail()->project([x~$x.id, x~$x.tasks.title], ['id', 't'])                         | PROJECTION",
            "->init()->project([x~$x.id, x~$x.tasks.title], ['id', 't'])                         | PROJECTION",
            "->init()->project([x~$x.id, x~$x.tasks.title->toOne()], ['id', 't'])                | PROJECTION",
            "->tail()->filter(x~$x.id > 2)->project([x~$x.id, x~$x.tasks.title], ['id', 't'])    | PROJECTION",
            "->tail()->map(x~$x.tasks.title)                                                     | PROJECTION",
            "->tail()->filter(x~$x.tasks.title == 'a')->project([x~$x.id], ['id'])               | QUERY_FILTER",
            "->init()->filter(x~$x.tasks->isNotEmpty())->project([x~$x.id], ['id'])              | QUERY_FILTER",
            "->init()->groupBy([x~$x.id], [agg(x~$x.tasks.title, y~$y->count())], ['id', 'c'])   | QUERY_GROUP_BY",
            "->filter(x~$x.tasks.title->isNotEmpty())->init()->project([x~$x.id], ['id'])        | QUERY_FILTER",
            ".tasks->sortBy(k~$k.title)->init()->project([k~$k.title], ['t'])                    | PROJECTION",
            ".tasks->sortBy(k~$k.title)->tail()->project([k~$k.title], ['t'])                    | PROJECTION",
            "->map(x~$x.tasks)->sortBy(k~$k.title)->init()->project([k~$k.title], ['t'])         | PROJECTION"})
    void aCutOfRowsThatAreNoObjectEachIsRefused(String functions, CatalogFeature feature) {
        assertEquals(feature, NotImplementedException.featureOf(assertThrows(NotImplementedException.class,
                () -> firstCells("->sortBy(x|$x.id)" + functions.replace('~', '|')))));
    }

    @Test
    void theLastOfNoOrderIsRefused() {
        assertThrows(NotImplementedException.class, () -> ids("->init()"));
    }
}
