// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.exec.Sessions;
import com.legend.testbackend.TestBackend;
import com.legend.testcases.CypherAnswers;
import com.legend.testcases.CypherGraph;
import com.legend.testcases.SqlParity;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * A relationship whose table names a node its class's table does not hold: a MATCH finds no pattern over it, and an
 * OPTIONAL MATCH answers its node absent, beside the node of a relationship of the same start that is there.
 */
@ExtendWith(LaneFloor.class)
class CypherDanglingEdgeTest {

    private static final TestBackend PLATFORM = LaneFloor.backend();

    /** People who know people: a relationship that is an association, through a table between. */
    private static final String KNOWS = """
            ###Pure
            Class test::P { name: String[1]; }
            Association test::Knows { knownBy: test::P[*]; knows: test::P[*]; }
            ###Relational
            Database test::DB
            (
                Table P (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
                Table K (SRC INTEGER, DST INTEGER)
                Join Src(K.SRC = P.ID)
                Join Dst(K.DST = P.ID)
            )
            ###Mapping
            Mapping test::M
            (
                test::P: Relational { ~mainTable [test::DB] P name: [test::DB] P.NAME }
                test::Knows: Relational { AssociationMapping (
                    knows: [test::DB]@Src > [test::DB]@Dst, knownBy: [test::DB]@Dst > [test::DB]@Src ) }
            )
            ###Connection
            RelationalDatabaseConnection test::Conn { type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime test::RT { mappings: [ test::M ]; connections: [ test::DB: [ environment: test::Conn ] ]; }
            """.replace("type: DuckDB; specification: DuckDB { }; auth: Test;", PLATFORM.connectionBody());

    private static Sessions.Session session;
    private static String model;

    /** a-b, b-c and b-a, and two relationships to a node that is not there: a's second, c's one. */
    @BeforeAll
    static void seed() throws Exception {
        List<CypherAnswers.GraphNode> nodes = new ArrayList<>();
        for (String name : List.of("a", "b", "c", "d")) {
            nodes.add(new CypherAnswers.GraphNode(nodes.size(), List.of("N"), Map.of("name", "'" + name + "'")));
        }
        CypherGraph.Inferred graph = CypherGraph.infer(new CypherAnswers.Graph(nodes, List.of(
                new CypherAnswers.GraphRel(0, 0, 1, "T", Map.of("w", "1")),
                new CypherAnswers.GraphRel(1, 1, 2, "T", Map.of("w", "2")),
                new CypherAnswers.GraphRel(2, 1, 0, "T", Map.of("w", "3")))));
        model = CypherGraph.model(graph, PLATFORM.connectionBody());
        List<SqlParity.Table> tables = new ArrayList<>();
        for (SqlParity.Table t : graph.tables()) {
            List<List<Object>> rows = new ArrayList<>(t.rows());
            if (t.name().equals("r_t")) {
                rows.add(List.of(3, 0, 9, 4));
                rows.add(List.of(4, 2, 9, 5));
            }
            tables.add(new SqlParity.Table(t.name(), t.columns(), rows));
        }
        session = PLATFORM.openSession();
        SqlParity.seed(PLATFORM, session, tables);
    }

    @AfterAll
    static void close() {
        session.close();
    }

    private static List<String> ask(String cypher) {
        return ask(model, "USE " + CypherGraph.DATASPACE + " " + cypher, CypherGraph.RUNTIME);
    }

    private static List<String> ask(String model, String cypher, String runtime) {
        List<String> rows = new ArrayList<>();
        for (var row : Lean.run(model, "#Cypher{" + cypher + "}#", runtime, session).rows()) {
            List<String> cells = new ArrayList<>();
            for (Object value : row) {
                cells.add(String.valueOf(value));
            }
            rows.add(String.join("|", cells));
        }
        rows.sort(null);
        return rows;
    }

    @Test
    void aMatchFindsThePatternsWhoseNodesAreThere() {
        String match = "MATCH (a:N)-[r:T]->(b:N) ";
        assertEquals(List.of("a|b", "b|a", "b|c"), ask(match + "RETURN a.name AS a, b.name AS b"));
        assertEquals(List.of("a|1", "b|2"), ask(match + "RETURN a.name AS a, count(*) AS n"));
        assertEquals(List.of("1|b", "2|c", "3|a"), ask(match + "RETURN r.w AS w, b.name AS b"));
        assertEquals(List.of("a|b", "b|a", "b|c"), ask(match
                + "RETURN a.name AS a, coalesce(b.name, 'none') AS b"));
        assertEquals(List.of("a|b|a", "a|b|c", "b|a|b"), ask("MATCH (a:N)-[:T]->(b:N)-[:T]->(c:N)"
                + " RETURN a.name AS a, b.name AS b, c.name AS c"));
    }

    @Test
    void anOptionalMatchAnswersTheNodeAbsentOnItsOwnRow() {
        String match = "MATCH (a:N) OPTIONAL MATCH (a)-[r:T]->(b:N) ";
        assertEquals(List.of("a|b", "a|null", "b|a", "b|c", "c|null", "d|null"),
                ask(match + "RETURN a.name AS a, b.name AS b"));
        assertEquals(List.of("a|false", "a|true", "b|false", "b|false", "c|true", "d|true"),
                ask(match + "RETURN a.name AS a, b IS NULL AS gone"));
        assertEquals(List.of("a|1", "b|2", "c|0", "d|0"), ask(match + "RETURN a.name AS a, count(b) AS n"));
        assertEquals(List.of("a|[\"N\"]", "a|null", "b|[\"N\"]", "b|[\"N\"]", "c|null", "d|null"),
                ask(match + "RETURN a.name AS a, labels(b) AS l"));
        // the relationship is there where its node is not
        assertEquals(List.of("a|2", "b|2", "c|1", "d|0"), ask(match + "RETURN a.name AS a, count(r) AS n"));
        assertEquals(List.of("a", "c", "d"), ask(match + "WITH a, b WHERE b IS NULL RETURN a.name AS a"));
    }

    @Test
    void anAssociationToNobodyIsNoNodeOfAnOptionalMatch() {
        SqlParity.seed(PLATFORM, session, List.of(
                new SqlParity.Table("P", List.of(new SqlParity.Column("ID", "INTEGER"),
                        new SqlParity.Column("NAME", "VARCHAR(100)")),
                        List.of(List.of(1, "a"), List.of(2, "b"), List.of(3, "c"))),
                new SqlParity.Table("K", List.of(new SqlParity.Column("SRC", "INTEGER"),
                        new SqlParity.Column("DST", "INTEGER")),
                        List.of(List.of(1, 2), List.of(1, 9), List.of(2, 1)))));
        String match = "MATCH (a:P) OPTIONAL MATCH (a)-[r:knows]->(b:P) ";
        assertEquals(List.of("a|false", "a|true", "b|false", "c|true"),
                ask(KNOWS, match + "RETURN a.name AS a, b IS NULL AS gone", "test::RT"));
        assertEquals(List.of("a|1", "b|1", "c|0"), ask(KNOWS, match + "RETURN a.name AS a, count(b) AS n", "test::RT"));
        assertEquals(List.of("a|knows", "a|null", "b|knows", "c|null"),
                ask(KNOWS, match + "RETURN a.name AS a, type(r) AS t", "test::RT"));
    }
}
