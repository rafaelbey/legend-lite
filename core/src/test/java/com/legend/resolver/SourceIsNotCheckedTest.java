// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A checked fetch writes the source of each object as a fetch that is not checked writes an object: the constraints
 * of the source's class, and of the classes it leads to, are not read. So a model with such a constraint and the
 * model without it give the same SQL, whatever the constraint reads: a join to many that would repeat the row, a line
 * or a function lite does not read, a value that may not be there.
 *
 * <p>The source is written over its object's row, so it reads no rows of its own: rows cut before the fetch are read
 * once, as with no source.
 */
class SourceIsNotCheckedTest {

    private static final String TABLES = """
            ###Pure
            Class s::P {
              id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; firm: s::F[0..1]; orders: s::O[*];
              full() {$this.first + ' ' + $this.last}: String[1];
            }
            Class s::F { name: String[1]; city: String[1]; }
            Class s::O { item: String[1]; qty: Integer[1]; }
            Class m::P { i: Integer[1]; n: String[1]; }
            Class t::P { k: Integer[1]; c: String[0..1]; os: t::O[*]; }
            Class t::O { it: String[1]; q: Integer[1]; }
            ###Relational
            Database t::DB
            (
              Table PE (ID INTEGER PRIMARY KEY, FI VARCHAR(20) NOT NULL, LA VARCHAR(20) NOT NULL, AGE INTEGER,
                        FN VARCHAR(20))
              Table FI (NAME VARCHAR(20) PRIMARY KEY, CITY VARCHAR(20) NOT NULL)
              Table ORD (PID INTEGER PRIMARY KEY, ITEM VARCHAR(20) PRIMARY KEY, QTY INTEGER NOT NULL)
              Join PF (PE.FN = FI.NAME)
              Join PO (PE.ID = ORD.PID)
            )
            ###Mapping
            Mapping t::M
            (
              *t::P: Pure { ~src s::P k: $src.id, c: $src.firm.city, os: $src.orders }
              *t::O: Pure { ~src s::O it: $src.item, q: $src.qty }
              *s::P[p]: Relational
              {
                ~primaryKey ([t::DB]PE.ID) ~mainTable [t::DB]PE
                id: [t::DB]PE.ID, first: [t::DB]PE.FI, last: [t::DB]PE.LA, age: [t::DB]PE.AGE,
                firm[f]: [t::DB]@PF, orders[o]: [t::DB]@PO
              }
              *s::F[f]: Relational
              {
                ~primaryKey ([t::DB]FI.NAME) ~mainTable [t::DB]FI name: [t::DB]FI.NAME, city: [t::DB]FI.CITY
              }
              *s::O[o]: Relational
              {
                ~primaryKey ([t::DB]ORD.PID, [t::DB]ORD.ITEM) ~mainTable [t::DB]ORD
                item: [t::DB]ORD.ITEM, qty: [t::DB]ORD.QTY
              }
            )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

    private static final String RECORDS = """
            ###Pure
            Class s::P {
              id: Integer[1]; first: String[1]; last: String[1]; age: Integer[0..1]; firm: s::F[0..1]; orders: s::O[*];
              full() {$this.first + ' ' + $this.last}: String[1];
            }
            Class s::F { name: String[1]; city: String[1]; }
            Class s::O { item: String[1]; qty: Integer[1]; }
            Class t::P { k: Integer[1]; c: String[0..1]; os: t::O[*]; }
            Class t::O { it: String[1]; q: Integer[1]; }
            ###Relational
            Database t::DB ()
            ###Mapping
            Mapping t::M
            (
              *t::P: Pure { ~src s::P k: $src.id, c: $src.firm.city, os: $src.orders }
              *t::O: Pure { ~src s::O it: $src.item, q: $src.qty }
            )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT
            {
              mappings: [ t::M ];
              connections: [ t::DB: [ c: t::C ], ModelStore: [ json: #{ JsonModelConnection { class: s::P;
                url: 'data:application/json,[{"id":1,"first":"Ann","last":"Lee","orders":[{"item":"pen","qty":2}]}]';
              } }# ] ];
            }
            """;

    /** The class {@code t::P} made of {@code m::P}, which the mapping makes of {@code s::P}. */
    private static final String LAYERS = changed(changed(TABLES,
            "  *t::P: Pure { ~src s::P k: $src.id, c: $src.firm.city, os: $src.orders }\n",
            "  *t::P: Pure { ~src m::P k: $src.i }\n  *m::P: Pure { ~src s::P i: $src.id, n: $src.last }\n"),
            "  *t::O: Pure { ~src s::O it: $src.item, q: $src.qty }\n", "");

    private static final String ONE = "t::P.all()->graphFetchChecked(#{t::P{k}}#)->serialize(#{t::P{k}}#)";
    private static final String ALL =
            "t::P.all()->graphFetchChecked(#{t::P{k,c,os{it}}}#)->serialize(#{t::P{k,c,os{it}}}#)";

    private static final List<String> OF_P = List.of(
            "$this.toString() != 'a'",
            "$this.firm.city->isNotEmpty()",
            "$this.orders->size() < 1",
            "$this.orders.qty->sum() > 1",
            "$this.full()->length() > 1",
            "$this.age->toOne() > 1",
            "[$this]->isDistinct(#{s::P{id}}#)",
            "^s::F(name='a', city='b').name == 'a'");

    private static final List<String> OF_O = List.of(
            "$this.toString() != 'a'",
            "$this.qty > 1",
            "$this.item->parseInteger() > 1");

    private static final List<String> OF_F = List.of(
            "$this.toString() != 'a'",
            "$this.city->length() > 100");

    private static final List<String> OF_THE_LAYER_BETWEEN = List.of(
            "$this.toString() != 'a'",
            "$this.n->length() > 1");

    private static final String FIRST = "t::P.all()->limit(1)->graphFetchChecked(#{t::P{k}}#)->serialize(#{t::P{k}}#)";
    private static final String REST = "t::P.all()->drop(1)->graphFetchChecked(#{t::P{k}}#)->serialize(#{t::P{k}}#)";

    /** A relation the statement reads twice, bound once at its head: the fetches here read none twice. */
    private static final Pattern READ_TWICE = Pattern.compile("__let\\d");

    @Test
    void theRowsCutBeforeTheFetchAreReadOnce() {
        for (String[] asked : new String[][] {{TABLES, FIRST}, {TABLES, REST}, {RECORDS, FIRST}, {RECORDS, REST},
                {LAYERS, FIRST}}) {
            String sql = sql(asked[0], asked[1]);
            assertTrue(sql.contains("'source'"), () -> "the fetch writes no source: " + sql);
            assertFalse(READ_TWICE.matcher(sql).find(), () -> "the cut rows are bound as if read twice: " + sql);
        }
    }

    private static String with(String model, String cls, String constraint) {
        String head = "Class " + cls + " {";
        assertTrue(model.contains(head), cls);
        return model.replace(head, "Class " + cls + " [ x: " + constraint + " ] {");
    }

    private static String changed(String model, String from, String to) {
        assertTrue(model.contains(from), from);
        return model.replace(from, to);
    }

    private static void add(List<Arguments> to, String name, String model, String cls, List<String> constraints,
            List<String> queries) {
        for (String c : constraints) {
            to.add(Arguments.of(name + ", " + cls + " [ " + c + " ]", model, with(model, cls, c), queries));
        }
    }

    static Stream<Arguments> constraints() {
        List<Arguments> out = new ArrayList<>();
        List<String> both = List.of(ONE, ALL);
        for (String[] m : new String[][] {{"rows", TABLES}, {"records", RECORDS}}) {
            add(out, m[0], m[1], "s::P", OF_P, both);
            add(out, m[0], m[1], "s::O", OF_O, both);
            add(out, m[0], m[1], "s::F", OF_F, both);
        }
        add(out, "two layers", LAYERS, "s::P", OF_P, List.of(ONE));
        add(out, "two layers", LAYERS, "m::P", OF_THE_LAYER_BETWEEN, List.of(ONE));
        String noQualified = changed(TABLES, "  full() {$this.first + ' ' + $this.last}: String[1];\n", "");
        add(out, "a value behind a join to many", changed(TABLES, "age: [t::DB]PE.AGE", "age: [t::DB]@PO | ORD.QTY"),
                "s::P", List.of("$this.age->isNotEmpty()"), both);
        add(out, "a line lite does not read", changed(noQualified, "last: [t::DB]PE.LA", "last: foo([t::DB]PE.LA)"),
                "s::P", List.of("$this.last->length() > 0"), both);
        add(out, "a property with no line", changed(noQualified, "last: [t::DB]PE.LA, ", ""),
                "s::P", List.of("$this.last->length() > 0"), both);
        return out.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("constraints")
    void aConstraintOfTheSourcesClassChangesNothing(String name, String without, String with, List<String> queries) {
        for (String query : queries) {
            String sql = sql(without, query);
            assertTrue(sql.contains("'source'"), () -> "the fetch writes no source: " + sql);
            assertEquals(sql, sql(with, query), query);
        }
    }

    /** The statement of {@code query}, with what it is sent beside its text: a connection's records are. */
    private static String sql(String model, String query) {
        var statement = ResolvedSql.statement(model, query + "->from(t::M, t::RT)");
        return statement.sql() + "\n" + statement.binds();
    }
}
