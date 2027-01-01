// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** A class's properties its mapping maps ({@link MappedProperties}), whatever the mapping's shape: a query reads each
 *  one listed, and is refused every other as unmapped. */
class MappedPropertiesTest {

    private static final String MODEL = """
            ###Pure
            Class t::Party { name: String[1]; country: String[0..1]; }
            Class t::Desk extends t::Party { head: String[0..1]; floor: Integer[0..1]; site: t::Site[0..1]; }
            Class t::Site { city: String[1]; }
            Class t::Label
            {
              text: String[1]; note: String[0..1]; from: String[0..1]; loud: String[0..1]; made: String[0..1];
            }

            ###Relational
            Database t::DB
            (
              Table DESKS (NAME VARCHAR(20) PRIMARY KEY, COUNTRY VARCHAR(2), HEAD VARCHAR(20), CITY VARCHAR(20))
              Table FIRMS (NAME VARCHAR(20) PRIMARY KEY)
            )

            ###Mapping
            Mapping t::Desks
            (
              *t::Desk[desk] extends [named]: Relational { head: [t::DB] DESKS.HEAD, site ( city: [t::DB] DESKS.CITY ) }
              t::Desk[named]: Relational { ~mainTable [t::DB] DESKS name: DESKS.NAME }
            )
            Mapping t::Union
            (
              *t::Party[both]: Operation
              {
                meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(desks, firms)
              }
              t::Party[desks]: Relational { ~mainTable [t::DB] DESKS name: DESKS.NAME }
              t::Party[firms]: Relational { ~mainTable [t::DB] FIRMS name: FIRMS.NAME }
            )
            Mapping t::Labels
            (
              include t::Desks
              *t::Label: Pure
              {
                ~src t::Desk
                text: $src.name,
                from: $src.country,
                loud: $src.country->toOne() + '!',
                made: ^t::Desk(name = $src.name, head = $src.head).head
              }
            )

            ###Connection
            RelationalDatabaseConnection t::Conn { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime t::RT
            {
              mappings: [ t::Desks, t::Labels ];
              connections: [ t::DB: [ c: t::Conn ] ];
            }
            """;

    private static final ModelContext CTX = Compiler.compileModel(MODEL);

    private static String read(String mapping, String cls, String property) {
        try {
            Compiler.query(CTX, "|" + cls + ".all()->project(~[p: x|$x." + property + "])->from(" + mapping
                    + ", t::RT)").executionPlan("t::RT");
            return "read";
        } catch (RuntimeException e) {
            return String.valueOf(e.getMessage()).contains("property '" + property + "' of class '" + cls
                    + "' has no binding in mapping '" + mapping + "'") ? "unmapped" : e.getMessage();
        }
    }

    /** What the listing says of each property of {@code cls}, beside what a query that reads it is told. */
    private static void listed(String mapping, String cls, List<String> mapped, String... properties) {
        List<String> listed = MappedProperties.of(Compiler.query(CTX, "|" + cls + ".all()"), mapping, "t::RT");
        Map<String, String> said = new TreeMap<>();
        Map<String, String> read = new TreeMap<>();
        for (String p : properties) {
            said.put(p, listed.contains(p) ? "read" : "unmapped");
            read.put(p, read(mapping, cls, p));
        }
        assertEquals(read, said, mapping);
        assertEquals(mapped, listed.stream().sorted().toList(), mapping);
    }

    @Test
    void theListedPropertiesAreTheOnesAQueryReads() {
        listed("t::Desks", "t::Desk", List.of("head", "name", "site"), "name", "country", "head", "floor");
        listed("t::Union", "t::Party", List.of("name"), "name", "country");
        // a class made of another: one of its properties passes on one the other leaves unmapped
        listed("t::Labels", "t::Label", List.of("made", "text"), "text", "made", "from");
        // a property with no line is not listed, and a query that reads it reads nothing
        assertEquals("read", read("t::Labels", "t::Label", "note"));
    }

    /** {@code loud}'s transform computes with a property its source's mapping leaves out: a query that reads it is
     *  refused, so it is not listed. */
    @Test
    void aPropertyWhoseReadIsRefusedIsNotListed() {
        String refusal = read("t::Labels", "t::Label", "loud");
        assertTrue(refusal.contains("property 'loud' of 't::Label' is not supported"), refusal);
        assertEquals(List.of("made", "text"), MappedProperties.of(Compiler.query(CTX, "|t::Label.all()"), "t::Labels",
                "t::RT").stream().sorted().toList());
    }

    @Test
    void aClassTheMappingDoesNotMapIsRefusedByName() {
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> MappedProperties.of(Compiler.query(CTX, "|t::Label.all()"), "t::Desks", "t::RT"));
        assertTrue(String.valueOf(e.getMessage()).contains("t::Label"), e.getMessage());
    }

    @Test
    void aQueryThatAnswersNoObjectsIsRefusedByName() {
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> MappedProperties.of(Compiler.query(CTX, "|t::Desk.all()->size()"), "t::Desks", "t::RT"));
        assertTrue(String.valueOf(e.getMessage()).contains("a query of its objects"), e.getMessage());
    }
}
