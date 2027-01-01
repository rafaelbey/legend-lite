// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.testbackend.Fixture;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code orElse(maybe, dflt)}: legend-engine's
 * {@code meta::pure::functions::lang::orElse<T>(maybe:T[0..1], dflt:T[1]):T[1]}
 * ({@code core/pure/corefunctions/langExtension.pure:25}, whose body is {@code coalesce($maybe, $dflt)}), on the
 * engine's registry by bare name. It is how a model discharges an optional value before arithmetic, so a model's
 * derived properties call it; until 2026-12-19 lite declared no such function and a model that used it anywhere did
 * not compile ({@code docs/UPSTREAM_FINDINGS.md}, F7).
 */
class OrElseTest extends AbstractDatabaseTest {

    /** F7's model: a derived property over two optional values, each discharged by {@code orElse}. Compiled here,
     *  never run: {@link #PLACE} is the model a query runs. */
    private static final String TRADE = """
            Class demo::Trade
            {
              commission: Float[0..1];
              fees: Float[0..1];
              netCost() { $this.commission->orElse(0.0) + $this.fees->orElse(0.0) } : Float[1];
            }
            """;

    /** A class over the shared fixture's address table ({@link #PERSON_DATABASE}), whose derived property discharges
     *  an optional property mapped through a join: the age of the person whose primary address it is. Of the
     *  fixture's four addresses, 456 Oak Ave is nobody's primary address, so its value is empty. Its runtime binds
     *  the lane's connection ({@link #getConnectionDefinition()}). */
    private static final String PLACE = """
            ###Pure
            Class demo::Place
            {
              street: String[1];
              primaryResidentAge: Integer[0..1];
              residentAgeOrZero() { $this.primaryResidentAge->orElse(0) } : Integer[1];
            }
            ###Mapping
            Mapping demo::PlaceMapping
            (
              *demo::Place: Relational
              {
                ~mainTable [store::PersonDatabase] T_ADDRESS
                street: [store::PersonDatabase] T_ADDRESS.STREET,
                primaryResidentAge: [store::PersonDatabase] @Person_PrimaryAddress | T_PERSON.AGE_VAL
              }
            )
            ###Runtime
            Runtime demo::PlaceRuntime
            {
              mappings: [demo::PlaceMapping];
              connections: [ store::PersonDatabase: [ c0: store::TestConnection ] ];
            }
            """;

    @BeforeEach
    void setUp() {
        connection = backend().openSession();
        try (var stmt = Fixture.on(connection)) {
            for (String sql : backend().sessionSetUp()) {
                stmt.execute(sql);
            }
        }
        setupDatabase();
    }

    @AfterEach
    void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }

    // upstream's own test, core/pure/corefunctions/tests/langExtension.pure:16-21, one assert a test

    @Test
    @DisplayName("['A']->orElse('B') is 'A'")
    void aValueIsItself() {
        var result = Lean.run(getCompletePureModelWithRuntime(), "|['A']->orElse('B')", "test::TestRuntime",
                connection);
        assertEquals("A", result.rows().get(0).get(0).toString());
    }

    @Test
    @DisplayName("[]->cast(@String)->orElse('B') is 'B'")
    void anEmptyStringIsTheDefault() {
        var result = Lean.run(getCompletePureModelWithRuntime(), "|[]->cast(@String)->orElse('B')",
                "test::TestRuntime", connection);
        assertEquals("B", result.rows().get(0).get(0).toString());
    }

    @Test
    @DisplayName("[]->cast(@Integer)->orElse(1) is 1")
    void anEmptyIntegerIsTheDefault() {
        var result = Lean.run(getCompletePureModelWithRuntime(), "|[]->cast(@Integer)->orElse(1)",
                "test::TestRuntime", connection);
        assertEquals(1L, ((Number) result.rows().get(0).get(0)).longValue());
    }

    @Test
    @DisplayName("a model whose derived property calls orElse compiles: the check of every body finds no failure")
    void aDerivedPropertyThatCallsItCompiles() {
        assertEquals(List.of(), Compiler.compileFailures(TRADE, Edition.LITE).stream()
                .map(RuntimeException::getMessage).toList());
    }

    @Test
    @DisplayName("over a relation's columns, each empty value reads as its default, row by row")
    void eachEmptyValueReadsAsItsDefaultRowByRow() {
        var result = Lean.run(getCompletePureModelWithRuntime(),
                "|#TDS\n  id:Integer, commission:Float, fees:Float\n  1, 1.5, 0.25\n  2, null, 0.5\n  3, null, null\n#"
                        + "->extend(~net: r|$r.commission->orElse(0.0) + $r.fees->orElse(0.0))"
                        + "->select(~[id, net])->sort(~id->ascending())",
                "test::TestRuntime", connection);
        assertEquals(List.of("1|1.75", "2|0.5", "3|0.0"), result.rows().stream()
                .map(row -> ((Number) row.get(0)).longValue() + "|" + ((Number) row.get(1)).doubleValue()).toList());
    }

    @Test
    @DisplayName("a mapped class's derived property reads an empty value as its default, and a value as itself")
    void aMappedDerivedPropertyReadsAnEmptyValueAsItsDefault() {
        var result = Lean.run(PERSON_DATABASE + "\n" + PLACE + getConnectionDefinition(),
                "|demo::Place.all()->project(~[street: p|$p.street, age: p|$p.residentAgeOrZero()])"
                        + "->sort(~street->ascending())",
                "demo::PlaceRuntime", connection);
        assertEquals(List.of("123 Main St|30", "456 Oak Ave|0", "789 Main Rd|28", "999 Pine Lane|45"),
                result.rows().stream().map(row -> row.get(0) + "|" + ((Number) row.get(1)).longValue()).toList());
    }
}
