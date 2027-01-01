// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.Compiler;
import com.legend.TypedQuery;
import com.legend.compiler.element.ModelContext;
import com.legend.executionplan.ExecutionPlan;
import com.legend.planner.HostPlans;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A QUERY'S PLAN AS A HOST TAKES IT ({@link HostPlans}): a statement with each value named once, on Postgres and DuckDB by its
 * number, on Snowflake by its name in a call, and nowhere else; and a session told what Java's driver says of itself. That each
 * database reads it so is asked of the databases, by Python and by a page ({@code test_queries_postgres.py}, {@code
 * plan-runner.test.ts}, {@code snowflake-live.test.ts}).
 */
class NamedValuesTest {

    private static final ModelContext MODEL = Compiler.compileModel("""
            ###Relational
            Database t::DB ( Table T ( ID BIGINT PRIMARY KEY, S VARCHAR(20), DAY DATE, P DECIMAL(18, 4), F DOUBLE, "a$$'b" BIT ) )
            ###Mapping
            Mapping t::M ( )
            ###Connection
            RelationalDatabaseConnection t::P { store: t::DB; type: Postgres; specification: Static { name: 'd'; host: 'h'; port: 1; };
              auth: Test; }
            RelationalDatabaseConnection t::Seeded { store: t::DB; type: Postgres;
              specification: LocalH2 { testDataSetupCSV: 'default\\nT\\nID,S,DAY,P,F,a$$\\'b\\n1,a,2026-12-10,1,1,true\\n'; }; auth: DefaultH2; }
            RelationalDatabaseConnection t::S { store: t::DB; type: Snowflake;
              specification: Snowflake { name: 'lake'; account: 'acme'; warehouse: 'wh'; region: 'us-east-2'; };
              auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; }; }
            RelationalDatabaseConnection t::D { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::Postgres { mappings: [ t::M ]; connections: [ t::DB: [ db: t::P ] ]; }
            ###Runtime
            Runtime t::PostgresWithData { mappings: [ t::M ]; connections: [ t::DB: [ db: t::Seeded ] ]; }
            ###Runtime
            Runtime t::Snowflake { mappings: [ t::M ]; connections: [ t::DB: [ db: t::S ] ]; }
            ###Runtime
            Runtime t::DuckDB { mappings: [ t::M ]; connections: [ t::DB: [ db: t::D ] ]; }
            """);

    /** A value of each type, beside a text and a name that hold what a value's place is written with, and quotes. */
    private static final String EACH = """
            {n: Integer[1], s: String[1], d: Decimal[1], f: Float[1], b: Boolean[1], day: StrictDate[1], at: DateTime[0..1]
            |#>{t::DB.T}#->filter(r|($r.ID > $n) && ($r.S->toOne() == ($s + 'it\\'s a ? of $1, \\\\ and :V0')) && ($r.P->toOne() < $d)
              && ($r.F->toOne() < $f) && ($r.'a$$\\'b'->toOne() == $b) && ($r.DAY->toOne() == $day))
            ->extend(~[n: r|$n, at: r|$at])->select(~[n, at])}""";
    private static final String PIVOT = """
            {n: Integer[1]|#>{t::DB.T}#->filter(r|$r.ID > $n)->select(~[S, ID, DAY])
            ->pivot(~[DAY], ~['it\\'s': r|$r.ID + $n : y|$y->sum(), n: r|$r.ID : y|$y->count()])}""";
    private static final String NUMBER = "{x: Number[1]|#>{t::DB.T}#->select(~ID)->filter(r|$r.ID > $x)}";

    private static List<ExecutionPlan.Sql> planned(String query, String on) {
        return statements(handed(query, on));
    }

    private static ExecutionPlan handed(String query, String on) {
        TypedQuery typed = Compiler.query(MODEL, query);
        return HostPlans.of(typed.executionPlan("t::" + on), typed, "t::" + on);
    }

    private static List<ExecutionPlan.Sql> statements(ExecutionPlan plan) {
        return switch (plan.root()) {
            case ExecutionPlan.Keyed k -> List.of(k.keys(), k.body());
            case ExecutionPlan.TdsResult t -> List.of(t.sql());
            case ExecutionPlan.Sequence s -> s.steps().stream().map(step -> switch (step) {
                case ExecutionPlan.Update u -> u.sql();
                case ExecutionPlan.TdsResult t -> t.sql();
                case ExecutionPlan.Node other -> throw new AssertionError(other);
            }).toList();
            case ExecutionPlan.Node other -> throw new AssertionError(other);
        };
    }

    private static ExecutionPlan.Named named(ExecutionPlan.Sql sql) {
        return Objects.requireNonNull(sql.named(), sql.statement());
    }

    private static ExecutionPlan.Named.Value parameter(String name) {
        return new ExecutionPlan.Named.Value.Parameter(name, false, false);
    }

    private static ExecutionPlan.Named.Value perKey(String name) {
        return new ExecutionPlan.Named.Value.Parameter(name, true, false);
    }

    @Test
    void eachIsThereOnceByItsNumberOrInACall() {
        ExecutionPlan.Named body = named(planned("""
                {n: Integer[1]|#>{t::DB.T}#->filter(r|$r.ID > $n)->select(~[S, ID])->pivot(~[S], ~[n: r|$r.ID : y|$y->count()])}""",
                "Postgres").getLast());
        assertEquals(List.of(parameter("n"), new ExecutionPlan.Named.Value.Keys(0)), body.values());
        assertEquals("""
                SELECT COUNT(CASE WHEN "t0".s = (CAST($2 AS VARCHAR[]))[1 + #] THEN "t0".id END) AS "_pk#__u0"
                FROM t AS "t0"
                WHERE "t0".id > CAST($1 AS BIGINT)""", marked(body.statement(), body.regions()));
        ExecutionPlan.Named call = named(planned("""
                {n: Integer[1], s: String[1], d: Decimal[1]|#>{t::DB.T}#->select(~[ID, S, P])
                ->filter(r|($r.ID > $n) && ($r.S->toOne() != $s) && ($s != 'it\\'s \\\\') && ($r.P->toOne() < $d))->select(~ID)}""", "Snowflake").getFirst());
        assertEquals(List.of(parameter("n"), parameter("s"), parameter("d")), call.values());
        assertEquals("""
                WITH lite AS PROCEDURE (V0 NUMBER(38,0), V1 VARCHAR, V2 VARCHAR) RETURNS TABLE () LANGUAGE SQL AS '
                BEGIN
                %s;
                LET D2 INTEGER := COALESCE(LENGTH(SPLIT_PART(V2, ''.'', 2)), 0);
                LET answer RESULTSET := (
                SELECT "t0"."ID" AS "ID"
                FROM "T" AS "t0"
                WHERE "t0"."ID" > :V0 AND ("t0"."S" IS DISTINCT FROM :V1) AND (:V1 IS DISTINCT FROM ''it''''s \\\\\\\\'') AND "t0"."P" < TO_NUMBER(:V2, 38, :D2)
                );
                RETURN TABLE(answer);
                END' CALL lite(TO_NUMBER(?, 38, 0), ?, ?)""".formatted(new Snowflake().sessionSetup().getFirst().replace("'", "''")), call.statement());
    }

    /** What only a pivot's columns read comes last, and says so: where there is no key, nothing in the text says its number. */
    @Test
    void whatOnlyAKeysCopyReadsComesLast() {
        String query = """
                {s: String[1], n: Integer[1], x: Integer[1]|#>{t::DB.T}#->select(~[S, ID, DAY])
                ->pivot(~[S], ~[n: r|if($r.S == $s, |$r.ID + $n, |$x) : y|$y->sum()])->filter(r|$r.DAY->isEmpty() || ($n > 1))}""";
        for (String on : List.of("Postgres", "Snowflake", "DuckDB")) {
            ExecutionPlan.Named body = named(planned(query, on).getLast());
            assertEquals(List.of(parameter("n")), body.values().subList(0, 1), on);
            assertEquals(java.util.Set.of(perKey("s"), perKey("x"),
                    new ExecutionPlan.Named.Value.Keys(0)), java.util.Set.copyOf(body.values().subList(1, 4)), on);
        }
    }

    /** A page's DuckDB reads each of its text: a Decimal and a Number with the type that comes with it, a list and the keys as
     *  the lists they are, and a text as it is. */
    @Test
    void onDuckDbEachIsReadOfItsText() {
        ExecutionPlan.Named each = named(planned("""
                {n: Integer[1], s: String[1], d: Decimal[1], f: Float[1], l: Integer[*]|#>{t::DB.T}#
                ->filter(r|($r.ID > $n) && ($r.S->toOne() == $s) && ($r.P->toOne() < $d) && ($r.F->toOne() < $f) && $r.ID->in($l))
                ->select(~ID)}""", "DuckDB").getFirst());
        assertEquals("""
                SELECT t0.ID AS ID
                FROM T AS t0
                WHERE t0.ID > CAST($1 AS BIGINT) AND t0.S = $2 AND t0.P < from_json_strict($3 -> 0, $3 -> 1) AND t0.F < CAST($4 AS DOUBLE) AND coalesce(t0.ID = ANY(CAST($5 AS BIGINT[])), FALSE)""",
                each.statement());
        assertEquals(List.of(parameter("n"), parameter("s"), new ExecutionPlan.Named.Value.Parameter("d", false, true), parameter("f"),
                parameter("l")), each.values());
        ExecutionPlan.Named body = named(planned("""
                {x: Number[1]|#>{t::DB.T}#->filter(r|$r.ID > $x)->select(~[S, ID])->pivot(~[S], ~[n: r|$r.ID : y|$y->count()])}""",
                "DuckDB").getLast());
        assertEquals("""
                SELECT COUNT(CASE WHEN t0.S = (CAST($2 AS VARCHAR[]))[1 + #] THEN t0.ID END) AS "_pk#__u0"
                FROM T AS t0
                WHERE t0.ID > from_json_strict($1 -> 0, $1 -> 1)""", marked(body.statement(), body.regions()));
        assertEquals(List.of(new ExecutionPlan.Named.Value.Parameter("x", false, true), new ExecutionPlan.Named.Value.Keys(0)), body.values());
        // one that a cast names the columns of says its keys, in both of its texts: DuckDB finds none where a value is handed over
        ExecutionPlan.Sql cast = planned("""
                {n: Integer[1]|#>{t::DB.T}#->filter(r|$r.ID > $n)->select(~[S, ID])->pivot(~[S], ~[n: r|$r.ID : y|$y->count()])
                ->cast(@meta::pure::metamodel::relation::Relation<('a__|__n':Integer)>)}""", "DuckDB").getFirst();
        for (String text : List.of(cast.statement(), named(cast).statement())) {
            assertTrue(text.contains("AS t1 ON \"S\" IN ('a') USING COUNT(ID)"), text);
        }
    }

    /** A write's values on the one database whose page writes; its count is a value like another. */
    @Test
    void aProgramsStepsNameTheirsToo() {
        String write = "{n: Integer[1]|#>{t::DB.T}#->filter(r|$r.ID > $n)->write(#>{t::DB.T}#)}";
        List<ExecutionPlan.Sql> steps = planned(write, "DuckDB");
        assertEquals(steps.getFirst().statement().replace("?", "CAST($1 AS BIGINT)"), named(steps.getFirst()).statement());
        assertEquals(List.of(parameter("n")), named(steps.getFirst()).values());
        assertEquals("SELECT CAST($1 AS BIGINT) AS value", named(steps.getLast()).statement());
        assertEquals(List.of(parameter(ExecutionPlan.COUNT)), named(steps.getLast()).values());
        assertNull(planned("|#>{t::DB.T}#->write(#>{t::DB.T}#)", "DuckDB").getFirst().named());
        assertNull(planned(write, "Postgres").getFirst().named());
    }

    /** The rows that a query has itself are its plan's value: on DuckDB one beside the others, where there are any. */
    @Test
    void aQuerysOwnRowsAreNamedBesideWhatItIsHanded() {
        String rows = "sourceUrl('data:application/json,[{\"ID\": 1, \"S\": \"a, b\"}]')->extend(~[ID: r|cast(get($r.data, 'ID'), @Integer)])->select(~[ID])";
        ExecutionPlan.Sql both = planned("{n: Integer[1]|" + rows + "->filter(r|$r.ID > $n)}", "DuckDB").getFirst();
        assertEquals(java.util.Set.of(parameter("n"), new ExecutionPlan.Named.Value.Payload(both.content().keySet().iterator().next())),
                java.util.Set.copyOf(named(both).values()));
        assertNull(planned("|" + rows, "DuckDB").getFirst().named());
        assertNull(planned("{n: Integer[1]|" + rows + "->filter(r|$r.ID > $n)}", "Postgres").getFirst().named());
    }

    @Test
    void aStatementThatTakesNoneNamesNone() {
        assertNull(planned("|#>{t::DB.T}#->select(~ID)", "Postgres").getFirst().named());
        assertNull(planned("|#>{t::DB.T}#->select(~ID)", "DuckDB").getFirst().named());
        // a Number's type is its value's: Postgres's driver says it, and a call cannot
        assertEquals("""
                SELECT "t0".id AS "ID"
                FROM t AS "t0"
                WHERE "t0".id > $1""", named(planned(NUMBER, "Postgres").getFirst()).statement());
        assertNull(planned(NUMBER, "Snowflake").getFirst().named());
    }

    /** What Java's driver tells a session of Postgres, a host's is told by its plan; Java's own plan leaves it to the driver. */
    @Test
    void aSessionIsToldHowAValueIsWrittenAsText() {
        for (String query : List.of(NUMBER, PIVOT)) {
            ExecutionPlan ours = Compiler.query(MODEL, query).executionPlan("t::Postgres");
            for (ExecutionPlan.Sql sql : statements(ours)) {
                assertEquals(List.of("SET TimeZone='UTC'"), sql.target().session());
                assertNull(sql.named());
            }
            for (ExecutionPlan.Sql sql : planned(query, "Postgres")) {
                assertEquals(List.of("SET TimeZone='UTC'", "SET DateStyle='ISO'", "SET extra_float_digits=3"), sql.target().session());
            }
        }
        // so is the one that its data is loaded in
        for (ExecutionPlan.Sql sql : planned("|#>{t::DB.T}#->select(~ID)", "PostgresWithData")) {
            assertEquals(List.of("SET TimeZone='UTC'", "SET DateStyle='ISO'", "SET extra_float_digits=3"), sql.target().session());
            assertEquals(List.of(sql.target().bare()), sql.target().loads().stream().map(ExecutionPlan.Load::target).toList());
        }
        for (String on : List.of("DuckDB", "Snowflake")) {
            String query = "|#>{t::DB.T}#->select(~ID)";
            assertEquals(Compiler.query(MODEL, query).executionPlan("t::" + on), handed(query, on), on);
        }
    }

    /** Each name taken back to its {@code ?}, the named text is the statement's own, a copy's places too. */
    @Test
    void theTwoTextsAreOne() {
        for (String query : List.of(EACH, PIVOT)) {
            for (ExecutionPlan.Sql sql : planned(query, "Postgres")) {
                ExecutionPlan.Named by = named(sql);
                assertEquals(marked(sql.statement(), sql.regions()), marked(by.statement(), by.regions())
                        .replaceAll("\\(CAST\\(\\$\\d+ AS VARCHAR\\[]\\)\\)\\[1 \\+ #]|CAST\\(\\$\\d+ AS [A-Z ]+\\)", "?"));
                assertEquals(by.values().stream().distinct().toList(), by.values(), "each once");
            }
            for (ExecutionPlan.Sql sql : planned(query, "DuckDB")) {
                ExecutionPlan.Named by = named(sql);
                assertEquals(marked(sql.statement(), sql.regions()), marked(by.statement(), by.regions())
                        .replaceAll("\\(CAST\\(\\$\\d+ AS VARCHAR\\[]\\)\\)\\[1 \\+ #]|CAST\\(\\$\\d+ AS (?!VARCHAR)[A-Z ]+\\)"
                                + "|from_json_strict\\(\\$\\d+ -> 0, \\$\\d+ -> 1\\)|\\$[2-9]", "?"));
                assertEquals(by.values().stream().distinct().toList(), by.values(), "each once");
            }
            for (ExecutionPlan.Sql sql : planned(query, "Snowflake")) {
                ExecutionPlan.Named by = named(sql);
                String call = marked(by.statement(), by.regions());
                String inside = call.substring(call.indexOf("RESULTSET := (\n") + 15, call.lastIndexOf("\n);\nRETURN TABLE"));
                assertEquals(marked(sql.statement(), sql.regions()), inside.replaceAll("TO_NUMBER\\(:V\\d+, 38, :D\\d+\\)|:V\\d+\\[#]::VARCHAR|(?<!and ):V\\d+", "?")
                        .replace("''", "'").replace("\\\\", "\\"));
                assertEquals(by.values().size(), call.substring(call.lastIndexOf("END'")).chars().filter(c -> c == '?').count());
            }
        }
    }

    /** {@code text} with {@code #} at each place where a copy of a region writes its key's position. */
    private static String marked(String text, List<ExecutionPlan.Region> regions) {
        StringBuilder out = new StringBuilder(text);
        regions.stream().flatMap(r -> r.counters().stream()).sorted(Comparator.reverseOrder()).forEach(at -> out.insert(at, "#"));
        return out.toString();
    }
}
