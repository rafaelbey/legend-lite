// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.compiler.element.type.Type;
import com.legend.testing.TypedCode;
import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WHAT THE NAMES IN A MAPPING'S TEXT ARE WRITTEN AS, site by site: a function its relational text names is the one its
 * section's imports give it, a platform function the platform's, a type its own. A name nothing gives a meaning is
 * refused where the function that reads it is compiled.
 */
class WrittenNamesTest {

    private static final String STORE = """
            ###Relational
            Database m::DB ( Table T (ID INT PRIMARY KEY, N INT, AMOUNT DECIMAL(18, 4), PAYLOAD JSON) )
            """;

    /** The code of {@code function} of {@code model}, compiled. */
    private static String written(String model, String function) {
        return TypedCode.of(Compiler.buildModel(com.legend.testing.Own.model(model)), function);
    }

    /** What a compile of {@code model} says of {@code function}. */
    private static String refused(String model, String function) {
        return Compiler.compileFailures(model, com.legend.compiler.spec.edition.Edition.LITE).stream()
                .map(e -> String.valueOf(e.getMessage())).filter(m -> m.contains("in function '" + function + "'"))
                .findFirst().orElseThrow();
    }

    @Test
    void aFunctionTheMappingsTextNamesIsTheOneItsSectionImports() {
        String text = written("""
                ###Pure
                Class m::P { n: Integer[1]; }
                function f::twice(x: Integer[1]): Integer[1] { $x * 2 }
                """ + STORE + """
                ###Mapping
                import f::*;
                Mapping m::M ( m::P: Relational { ~mainTable [m::DB] T  n: twice([m::DB] T.N) } )
                """, "m::M$class$m::P");

        assertTrue(text.contains("f::twice("), text);
    }

    @Test
    void aFunctionNoSectionImportsStaysThePlatformsOrNobodys() {
        String refused = refused("""
                ###Pure
                Class m::P { n: Integer[1]; }
                function f::twice(x: Integer[1]): Integer[1] { $x * 2 }
                """ + STORE + """
                ###Mapping
                Mapping m::M ( m::P: Relational { ~mainTable [m::DB] T  n: twice([m::DB] T.N) } )
                """, "m::M$class$m::P");

        assertTrue(refused.contains("unknown function 'twice'"), refused);
    }

    @Test
    void aPlatformFunctionTheMappingsTextNamesCarriesThePlatformsNames() {
        String text = written("""
                ###Pure
                Class m::P { n: Integer[1]; }
                """ + STORE + """
                ###Mapping
                Mapping m::M ( m::P: Relational { ~mainTable [m::DB] T  n: get([m::DB] T.PAYLOAD, 'n') } )
                """, "m::M$class$m::P");

        assertTrue(text.contains("get("), text);
    }

    private static final String READS_THE_VIEW = """
            ###Pure
            Class m::P { n: Integer[1]; }
            function f::twice(x: Integer[1]): Integer[1] { $x * 2 }
            ###Mapping
            import f::*;
            Mapping m::M ( m::P: Relational { ~mainTable [m::DB] V  n: [m::DB] V.n } )
            """;

    private static final String VIEW_OVER_A_PLATFORM_FUNCTION = """
            ###Relational
            Database m::DB
            (
              Table T (ID INT PRIMARY KEY, N INT, PAYLOAD JSON)
              View V ( id: T.ID PRIMARY KEY, n: get(T.PAYLOAD, 'n') )
            )
            """;

    private static final String VIEW_OVER_A_FUNCTION_OF_THE_MODEL = """
            ###Relational
            Database m::DB
            (
              Table T (ID INT PRIMARY KEY, N INT, PAYLOAD JSON)
              View V ( id: T.ID PRIMARY KEY, n: twice(T.N) )
            )
            """;

    @Test
    void aPlatformFunctionAViewsTextNamesCarriesThePlatformsNames() {
        String text = written(READS_THE_VIEW + VIEW_OVER_A_PLATFORM_FUNCTION, "m::DB$view$V");

        assertTrue(text.contains("get("), text);
    }

    /** A database's section imports nothing, so a view's text is one text whichever mapping reads it. */
    @Test
    void aViewsTextIsResolvedInItsDatabasesSection_neverInTheReadingMappings() {
        for (String function : List.of("m::DB$view$V", "m::M$class$m::P")) {
            String refused = refused(READS_THE_VIEW + VIEW_OVER_A_FUNCTION_OF_THE_MODEL, function);
            assertTrue(refused.contains("unknown function 'twice'"), refused);
        }
    }

    /** Two faults in one line: the function is named first, so its refusal is the one reported. */
    @Test
    void anUnsupportedDatabaseFunctionIsRefusedBeforeItsArgumentsAreRead() {
        ModelContext ctx = Compiler.compileModel("""
                ###Pure
                Class m::P { n: String[1]; }
                """ + STORE + """
                ###Mapping
                Mapping m::M
                (
                  m::P: Relational
                  {
                    ~mainTable [m::DB] T
                    n: array_first(extractFromSemiStructured([m::DB] T.PAYLOAD, 'legs[*].hop'))
                  }
                )
                ###Connection
                RelationalDatabaseConnection m::Conn
                {
                  store: m::DB;
                  type: DuckDB;
                  specification: DuckDB { };
                  auth: Test;
                }
                ###Runtime
                Runtime m::RT
                {
                  mappings: [m::M];
                  connections: [ m::DB: [ c0: m::Conn ] ];
                }
                """);

        RuntimeException refused = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> Compiler.query(ctx, "|m::P.all()->project(~[n: p|$p.n])->from(m::M, m::RT)").plan("m::RT"));
        assertTrue(String.valueOf(refused.getMessage()).contains("engine dynafunction 'array_first' is not supported"),
                refused::toString);
    }

    @Test
    void aColumnOfAnotherKindIsReadAsItsPropertysDeclaredType() {
        ModelContext ctx = Compiler.buildModel(com.legend.testing.Own.model("""
                ###Pure
                Class m::P { amount: Float[1]; }
                """ + STORE + """
                ###Mapping
                Mapping m::M ( m::P: Relational { ~mainTable [m::DB] T  amount: [m::DB] T.AMOUNT } )
                """));

        TypedMap set = (TypedMap) new SpecCompiler(ctx).compile(ctx.findFunction("m::M$class$m::P").iterator().next())
                .body().get(0);
        TypedSpec amount = java.util.Objects.requireNonNull(
                ((TypedNewInstance) set.mapper().body().get(0)).properties().get("amount"));
        assertEquals(Type.Primitive.FLOAT, amount.info().type());
        assertTrue(TypedCode.of(amount).contains("typeAsDeclared($row.AMOUNT)"), TypedCode.of(amount));
    }
}
