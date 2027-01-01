// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler;

import com.legend.Compiler;
import com.legend.TypedQuery;
import com.legend.compiler.element.PureModelContext;
import com.legend.database.Databases;
import com.legend.model.MappingDefinition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The normalizer on demand, step 1 (docs/designs/2026-12-16-normalizer-on-demand.md): a legacy mapping's record is
 * checked when the model is built, and its expansion (its compiled binding table and realizing functions) runs at the
 * first lookup that needs it, once. Typing a query expands no mapping (the type routes: lambdaReturnType,
 * lambdaRelationType); planning one expands the mappings it reads; the compile check of every body expands none (the
 * design's amendment of 2026-12-18: it checks a mapping as legend-pure does, typing the functions written in the
 * user's Pure, as functions no index holds, and none written in the relational language).
 */
class ExpansionOnDemandTest {

    private static final String MODEL = """
            ###Pure
            Class w::Person { name: String[1]; }
            Class w::Firm { legalName: String[1]; }
            ###Relational
            Database w::DB (
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
              Table FIRM (ID INTEGER PRIMARY KEY, LEGAL_NAME VARCHAR(100))
            )
            ###Mapping
            Mapping w::PersonMapping ( w::Person: Relational { ~mainTable [w::DB] PERSON name: PERSON.NAME } )
            Mapping w::FirmMapping ( w::Firm: Relational { ~mainTable [w::DB] FIRM legalName: FIRM.LEGAL_NAME } )
            ###Connection
            RelationalDatabaseConnection w::Conn
            {
                store: w::DB;
                type: %s;
                specification: LocalH2 { };
                auth: DefaultH2;
            }
            ###Runtime
            Runtime w::PersonRT { mappings: [w::PersonMapping]; connections: [ w::DB: [ c1: w::Conn ] ]; }
            Runtime w::FirmRT { mappings: [w::FirmMapping]; connections: [ w::DB: [ c1: w::Conn ] ]; }
            """.formatted(Databases.PLATFORM.name());

    private static PureModelContext compiled() {
        return (PureModelContext) Compiler.compileModel(MODEL);
    }

    @Test
    @DisplayName("building the model expands no mapping, and typing a query expands none")
    void typingAQueryExpandsNoMapping() {
        PureModelContext ctx = compiled();
        assertEquals(Set.of(), ctx.expandedMappings(), "building the model expanded a mapping");
        // a query's type, as lambdaReturnType and lambdaRelationType read it
        TypedQuery q = Compiler.query(ctx, "|w::Person.all()->project(~[name: p|$p.name])");
        q.resultType();
        // a query naming its mapping: the typer asks that the name is a mapping, which needs no binding table
        Compiler.query(ctx, "|w::Person.all()->project(~[name: p|$p.name])->from(w::PersonMapping, w::PersonRT)")
                .resultType();
        assertEquals(Set.of(), ctx.expandedMappings(), "typing a query expanded a mapping");
        assertTrue(ctx.hasMapping("w::FirmMapping"));
        assertEquals(Set.of(), ctx.expandedMappings(), "asking that a name is a mapping expanded it");
    }

    @Test
    @DisplayName("planning a query expands the mapping it reads, once, and no other")
    void planningAQueryExpandsOnlyTheMappingItReads() {
        PureModelContext ctx = compiled();
        Compiler.query(ctx, "|w::Person.all()->project(~[name: p|$p.name])").plan("w::PersonRT");
        assertEquals(List.of("w::PersonMapping"), List.copyOf(ctx.expandedMappings()));
        MappingDefinition first = ctx.findMapping("w::PersonMapping").orElseThrow();
        Compiler.query(ctx, "|w::Person.all()->project(~[name: p|$p.name])").plan("w::PersonRT");
        assertSame(first, ctx.findMapping("w::PersonMapping").orElseThrow(), "the expansion ran again");
        assertEquals(List.of("w::PersonMapping"), List.copyOf(ctx.expandedMappings()));
    }

    @Test
    @DisplayName("what the record is asked for a compile check expands nothing; lite's own check expands every mapping")
    void theCompileCheckExpandsAMappingInLitesEditionAlone() {
        // the normalizer on demand (the design's amendment of 2026-12-18, the compile check by edition): the
        // record's two answers to a compile check, its functions written in the user's Pure and its refusal under
        // legend-pure's structure rules, expand no mapping and hand out no relational set's function. That is all
        // legend-pure's and legend-engine's edition ask of it (MappingCheckedByEditionTest runs their checks: the
        // edge's test, whose rows those editions are). Lite's own check types every function, as before the
        // amendment: every mapping expands
        PureModelContext ctx = compiled();
        ctx.index().orElseThrow().records().forEach(record -> {
            assertEquals(List.of(), record.functionsOfPure(), record.mappingFqn());
            assertEquals(null, record.structure(), record.mappingFqn());
        });
        assertEquals(Set.of(), ctx.expandedMappings());
        assertEquals(java.util.Map.of(), Compiler.compileAllBodies(ctx));
        assertEquals(Set.of("w::PersonMapping", "w::FirmMapping"), ctx.expandedMappings());
    }

    @Test
    @DisplayName("the compile check types an M2M set's function and no relational set's, by the set's kind alone")
    void theCompileCheckTypesTheUsersPureAlone() {
        // (the swap's texts start no element, so the reference parser reads the model above and nothing else:
        // parser equivalence's own corpus)
        PureModelContext ctx = (PureModelContext) Compiler.compileModel(MODEL.replace(
                "legalName: FIRM.LEGAL_NAME } )",
                "legalName: FIRM.LEGAL_NAME } *w::Person[m2m]: Pure { ~src w::Firm name: $src.legalName } )"));
        List<String> typed = new java.util.ArrayList<>();
        ctx.index().orElseThrow().records().forEach(record ->
                record.functionsOfPure().forEach(f -> typed.add(f.qualifiedName())));
        assertEquals(List.of("w::FirmMapping$class$w::Person"), typed);
        assertEquals(Set.of(), ctx.expandedMappings());
    }

    private static List<String> compileRoute(String model) {
        return Compiler.compileFailures(model, com.legend.compiler.spec.edition.Edition.LITE).stream()
                .map(e -> String.valueOf(e.getMessage())).toList();
    }

    @Test
    @DisplayName("the compile check types a clean-sheet mapping's code: the user's Pure, lifted into the model")
    void theCompileCheckTypesACleanSheetMappingsCode() {
        // a clean-sheet mapping has no record and no expansion: its inline functions are the user's own Pure, in
        // the model since it was normalized, and the compile check types them as it types any function (the
        // audit of PR #336, 2026-12-18: leaving out every mapping's functions left these typed nowhere)
        String legacy = "( w::Person: Relational { ~mainTable [w::DB] PERSON name: PERSON.NAME } )";
        String cleanSheet = "( *w::Person: Relational { #>{w::DB.PERSON}#->map(r | ^w::Person(name = %s)) }"
                + " *w::Firm: Relational { #>{w::DB.FIRM}#->map(r | ^w::Firm(legalName ="
                + " $r.LEGAL_NAME->meta::legend::lite::trustOne())) }"
                + " w::PersonFirm: AssociationMapping { {f, p | $f.%s == $p.name} } )";
        String model = MODEL.replace("legalName: String[1]; }",
                "legalName: String[1]; } Association w::PersonFirm { firm: w::Firm[0..1]; staff: w::Person[*]; }");
        String name = "$r.NAME->meta::legend::lite::trustOne()";
        assertEquals(List.of(), compileRoute(model.replace(legacy, cleanSheet.formatted(name, "legalName"))));
        // a column the table lacks, a value of another type than the property's, a function nobody declares; and
        // in the association's condition a property the class lacks
        for (String value : List.of("$r.NOPE->meta::legend::lite::trustOne()",
                "$r.ID->meta::legend::lite::trustOne()", "$r.NAME->w::noSuchFunction()")) {
            assertEquals(1, compileRoute(model.replace(legacy, cleanSheet.formatted(value, "legalName"))).size(),
                    value);
        }
        assertEquals(1, compileRoute(model.replace(legacy, cleanSheet.formatted(name, "nope"))).size());
    }
}
