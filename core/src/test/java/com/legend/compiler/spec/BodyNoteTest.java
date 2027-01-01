// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The compile check walks a function's body for legend-engine's two rules only where the one walk of the typed body
 * found a node for them ({@link BodyNote}): a body that holds such a node is still refused by its rule, and one that
 * holds none compiles.
 */
class BodyNoteTest {

    private static List<String> errors(String model) {
        return Compiler.compileFailures(model, Edition.LITE).stream().map(Throwable::getMessage).toList();
    }

    @Test
    @DisplayName("a value compared with a relation's column of another type is refused")
    void quantifiedComparisonOverARelationOfAnotherType() {
        assertEquals(List.of("in(..., Relation) expects the value and the relation column to be of the same type,"
                + " got Integer and (name:String)"), errors("""
                Class a::X
                {
                  id: Integer[1];
                }

                function a::among(x: a::X[1]): Boolean[1]
                {
                  $x.id->in(#>{a::A.tb}#->select(~[name]))
                }

                ###Relational
                Database a::A
                (
                  Table tb
                  (
                    id INTEGER PRIMARY KEY,
                    name VARCHAR(200)
                  )
                )
                """));
    }

    @Test
    @DisplayName("a value compared with a relation's column of its own type compiles")
    void quantifiedComparisonOverARelationOfTheSameType() {
        assertEquals(List.of(), errors("""
                Class a::X
                {
                  id: Integer[1];
                }

                function a::among(x: a::X[1]): Boolean[1]
                {
                  $x.id->in(#>{a::A.tb}#->select(~[id]))
                }

                ###Relational
                Database a::A
                (
                  Table tb
                  (
                    id INTEGER PRIMARY KEY,
                    name VARCHAR(200)
                  )
                )
                """));
    }

    @Test
    @DisplayName("a milestoned association end read with no date in a function's body is refused")
    void milestonedEndReadWithNoDate() {
        assertEquals(List.of("The property 'employer' is milestoned with stereotypes: [ businesstemporal ] and requires"
                + " date parameters: [ businessDate ]"), errors("""
                Class <<meta::pure::profiles::temporal.businesstemporal>> test::Firm_milestoned
                {
                  id: Integer[1];
                  legalOwner: test::Person[1];
                }

                Class test::Person
                {
                }

                Association test::Firm_Person
                {
                  employees: test::Person[*];
                  employer: test::Firm_milestoned[1];
                }

                function test::owner(src: test::Firm_milestoned[1]): Integer[1]
                {
                  $src.legalOwner.employer.id
                }
                """));
    }
}
