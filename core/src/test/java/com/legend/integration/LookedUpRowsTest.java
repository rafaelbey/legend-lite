// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A table's row found by a key of another's: for a column, as an object inside an object, and for a computed property. It
 * makes tables, so of the warehouses Snowflake alone runs it, in a schema of its own.
 */
class LookedUpRowsTest extends AbstractDatabaseTest {

    /** The join a person's primary address is found by. */
    private String primary = "Person_PrimaryAddress";

    @BeforeEach
    void setUp() {
        connection = backend().inProcess() ? backend().openSession() : backend().openWorkspaceSession();
        setupDatabase();
    }

    @AfterEach
    void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }

    /** The shared model, its Person with a property read from the address it points to. */
    @Override
    protected String getCompletePureModelWithRuntime() {
        return super.getCompletePureModelWithRuntime().replaceFirst("age: Integer\\[1];",
                "$0 city() { \\$this.primaryAddress.city->toOne() }: String[1];")
                .replace("[store::PersonDatabase]@Person_PrimaryAddress", "[store::PersonDatabase]@" + primary);
    }

    private List<Object> firstCells(String query) {
        return executeRelation(query).rows().stream().map(List::getFirst).toList();
    }

    @Test
    void aColumnReadsItsValue() {
        String city = "#>{store::PersonDatabase.T_ADDRESS}#->filter(a|$a.ID == $p.PRIMARY_ADDR_ID && ($a.CITY != 'Detroit'))"
                + "->map(a|$a.CITY)->toOne()";
        assertEquals(Arrays.asList("New York", "Chicago", null), firstCells("|#>{store::PersonDatabase.T_PERSON}#->extend(~city: p|"
                + city + ")->sort(ascending(~ID))->select(~city)"));
    }

    /** John has two addresses, which is nothing to a lookup with no row to compare one with. */
    @Test
    void aKeyWithNoRowToCompareItWithIsNotLookedUp() {
        String addresses = "#>{store::PersonDatabase.T_ADDRESS}#->filter(";
        String own = addresses + "a|$a.PERSON_ID == $p.ID)->map(a|$a.CITY)->toOne()";
        String street = addresses + "b|($b.CITY == 'Miami') && ($b.CITY == " + own + "))->map(b|$b.STREET)->toOne()";
        assertEquals(Arrays.asList(null, null, null), firstCells("|#>{store::PersonDatabase.T_PERSON}#->extend(~street: p|" + street
                + ")->select(~street)"));
    }

    @Test
    void anObjectInsideAnotherIsIt() {
        String tree = "#{model::Person{firstName, primaryAddress{city}}}#";
        assertEquals(List.of("{\"firstName\":\"Bob\",\"primaryAddress\":{\"city\":\"Detroit\"}}",
                "{\"firstName\":\"Jane\",\"primaryAddress\":{\"city\":\"Chicago\"}}",
                "{\"firstName\":\"John\",\"primaryAddress\":{\"city\":\"New York\"}}"),
                firstCells("|model::Person.all()->sortBy(p|$p.firstName)->graphFetch(" + tree + ")->serialize(" + tree + ")"));
    }

    @Test
    void twoRowsForOneObjectAreRefused() {
        primary = "Person_Address";   // John has two addresses
        String tree = "#{model::Person{firstName, primaryAddress{city}}}#";
        assertThrows(RuntimeException.class, () -> firstCells("|model::Person.all()->graphFetch(" + tree + ")->serialize(" + tree + ")"));
    }

    @Test
    void aComputedPropertyReadsIt() {
        String tree = "#{model::Person{city(), firstName}}#";
        assertEquals(List.of("{\"city()\":\"Detroit\",\"firstName\":\"Bob\"}", "{\"city()\":\"Chicago\",\"firstName\":\"Jane\"}",
                "{\"city()\":\"New York\",\"firstName\":\"John\"}"),
                firstCells("|model::Person.all()->sortBy(p|$p.firstName)->graphFetch(" + tree + ")->serialize(" + tree + ")"));
    }
}
