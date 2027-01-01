package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.compiler.spec.edition.Edition;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.Lean;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** An enumeration's property of a {@code ~groupBy} set: a group is of a code, so two codes of one value are two rows. The
 *  answers are legend-engine 4.145.0's, but of a set grouped by a joined column, whatever it maps, where it fails. */
class EnumerationUnderGroupByTest extends AbstractDatabaseTest {

    private static final String MODEL = """
            ###Pure
            Enum t::Kind { X, Y }
            Class t::T { kind: t::Kind[0..1]; total: Integer[0..1]; n: Integer[1]; top: t::Kind[0..1]; }
            Class t::W { code: String[0..1]; kind: t::Kind[0..1]; again: String[0..1]; other: String[0..1]; total: Integer[0..1]; }
            Class t::Both { code: String[0..1]; other: String[0..1]; }
            Class t::First { other: t::Kind[0..1]; total: Integer[0..1]; }
            Class t::U { kind: t::Kind[0..1]; total: Integer[0..1]; }
            ###Relational
            Database t::DB ( Table T (ID INTEGER PRIMARY KEY, K VARCHAR(5), V INTEGER, P INTEGER) Table P (ID INTEGER PRIMARY KEY, K VARCHAR(5)) Join TP(T.P = P.ID) )
            ###Mapping
            Mapping t::M
            (
              *t::T: Relational { ~groupBy([t::DB]T.K) ~mainTable [t::DB]T
                kind: EnumerationMapping KM: [t::DB]T.K, total: sum([t::DB]T.V), n: count([t::DB]T.ID), top: EnumerationMapping KM: max([t::DB]T.K) }
              *t::W: Relational { ~groupBy([t::DB]T.K) ~mainTable [t::DB]T
                code: [t::DB]T.K, kind: EnumerationMapping KM: [t::DB]T.K, again: [t::DB]T.K,
                other: case(equal([t::DB]T.P, 1), 'one', 'other'),
                total: sum([t::DB]T.V) }
              *t::Both[u]: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(g, plain) }
              t::Both[g]: Relational { ~groupBy([t::DB]T.K) ~mainTable [t::DB]T
                code: [t::DB]T.K, other: case(equal([t::DB]T.P, 1), 'one', 'other') }
              t::Both[plain]: Relational { ~mainTable [t::DB]P code: [t::DB]P.K, other: [t::DB]P.K }
              *t::First: Relational { ~groupBy(substring([t::DB]T.K, 1, 1)) ~mainTable [t::DB]T
                other: EnumerationMapping KM: substring([t::DB]T.K, 1, 1), total: sum([t::DB]T.V) }
              *t::U: Relational { ~groupBy([t::DB]@TP | [t::DB]P.K) ~mainTable [t::DB]T kind: EnumerationMapping KM: [t::DB]@TP | [t::DB]P.K, total: sum([t::DB]T.V) }
              t::Kind: EnumerationMapping KM { X: ['A','B'], Y: ['C'] }
            )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

    @BeforeEach
    void setUp() {
        connection = backend().openSession();
        try (Fixture f = Fixture.on(connection)) {
            f.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of(
                    "T", List.of(
                            List.of("1", "A", "10", "1"),
                            List.of("2", "B", "20", "1"),
                            Arrays.asList("3", "C", null, "2"),
                            Arrays.asList("4", null, "5", null),
                            List.of("5", "A", "1", "2"),
                            List.of("6", "Z", "3", "1")),
                    "P", List.of(
                            List.of("1", "A"),
                            List.of("2", "C"))));
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    /** The rows {@code query} answers, in no order. */
    private String rows(String query) {
        return Lean.run(MODEL, query, "t::RT", connection).rows().stream().map(String::valueOf).sorted().toList()
                .toString();
    }

    @Test
    void aKey() {
        assertEquals("[[X, 11, 2], [X, 20, 1], [Y, null, 1], [null, 3, 1], [null, 5, 1]]",
                rows("t::T.all()->project(~[k: x|$x.kind, t: x|$x.total, n: x|$x.n])"));
        assertEquals("[[11], [20], [3], [5], [null]]",
                rows("t::T.all()->project(~[t: x|$x.total])"));
    }

    @Test
    void filtered() {
        assertEquals("[[X, 11], [X, 20]]",
                rows("t::T.all()->filter(x|$x.kind == t::Kind.X)->project(~[k: x|$x.kind, t: x|$x.total])"));
        assertEquals("[[X, 11], [X, 20]]",
                rows("t::T.all()->filter(x|$x.total > 5)->project(~[k: x|$x.kind, t: x|$x.total])"));
    }

    @Test
    void anAggregate() {
        assertEquals("[[X, X], [X, X], [Y, Y], [null, null], [null, null]]",
                rows("t::T.all()->project(~[k: x|$x.kind, top: x|$x.top])"));
    }

    @Test
    void aJoinedKey() {
        assertEquals("[[X, 33], [Y, 1], [null, 5]]",
                rows("t::U.all()->project(~[k: x|$x.kind, t: x|$x.total])"));
    }

    /** Each line that is the key reads it. */
    @Test
    void severalLinesOfOneKey() {
        assertEquals("[[A, X, A, 11], [B, X, B, 20], [C, Y, C, null], [Z, null, Z, 3], [null, null, null, 5]]",
                rows("t::W.all()->project(~[c: x|$x.code, k: x|$x.kind, a: x|$x.again, t: x|$x.total])"));
        assertEquals("[[X], [X]]", rows("t::W.all()->filter(x|$x.kind == t::Kind.X)->project(~[k: x|$x.kind])"));
    }

    /** A line that is neither the key column nor an aggregate, an expression's too, is refused by every reader of it, on the set and through a union
     *  of it, never read as absent; lite's edition reports it at compile. */
    @Test
    void aLineThatIsNoKey() {
        for (String query : List.of("t::W.all()->project(~[o: x|$x.other])",
                "t::W.all()->filter(x|$x.other->isEmpty())->project(~[c: x|$x.code])",
                "t::W.all()->graphFetch(#{t::W{code,other}}#)->serialize(#{t::W{code,other}}#)",
                "t::First.all()->project(~[o: x|$x.other, t: x|$x.total])",
                "t::Both.all()->project(~[c: x|$x.code, o: x|$x.other])",
                "t::Both.all()->filter(x|$x.other->isEmpty())->project(~[c: x|$x.code])")) {
            RuntimeException refused = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                    () -> rows(query), query);
            org.junit.jupiter.api.Assertions.assertTrue(refused.getMessage().contains("'other'"), refused.getMessage());
        }
        List<?> failures = com.legend.Compiler.compileFailures(MODEL, Edition.LITE);
        assertEquals(3, failures.size(), failures.toString());
        for (Object failure : failures) {
            org.junit.jupiter.api.Assertions.assertTrue(failure.toString().contains("'other'"), failure.toString());
        }
    }
}
