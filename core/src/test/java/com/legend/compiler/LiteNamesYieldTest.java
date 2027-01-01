// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler;

import com.legend.exec.Sessions;
import com.legend.testbackend.TestBackends;
import com.legend.testing.Lean;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A name lite invented yields to a FUNCTION the caller's scope already sees
 * (docs/designs/2026-12-18-lite-names-yield.md; the user, 2026-12-18: "6 - fix"). Upstream has no
 * {@code hasSameElements}, so a program that holds its own and calls it through an import means its own there; in lite
 * the caller's own package is a tier too, and the same holds for it. The user's function answers {@code false} for
 * two lists lite's answers {@code true} for, so the answer says which function ran.
 *
 * <p>Before the change lite's native took the call wherever the two fitted it equally well and were not written the
 * same letter for letter (the review of PR #337): each case says whether it is one of those. A class, an enumeration,
 * a store or a profile of the name is no function and takes no call: beside one, the bare name is lite's, as before.
 *
 * <p>The lakehouse's {@code latest} yields the same way: legend-studio calls it, and no open source declares it.
 */
class LiteNamesYieldTest {

    private static final String MODEL = """
            ###Relational
            Database local::DB ( Table t ( id INTEGER PRIMARY KEY ) )
            ###Connection
            RelationalDatabaseConnection local::Conn
            { type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime local::RT
            { mappings: []; connections: [ local::DB: [ c1: local::Conn ] ]; }
            """;

    private static List<List<Object>> run(String pure, String query) throws Exception {
        try (Sessions.Session c = TestBackends.platform().openSession()) {
            return Lean.run(pure + MODEL, query, "local::RT", c).rows();
        }
    }

    private static final List<List<Object>> THE_USERS = List.of(List.of(false));
    private static final List<List<Object>> LITES = List.of(List.of(true));

    @Test
    void aBareCallIsLitesWhereTheScopeHoldsNoFunctionOfTheName() throws Exception {
        String pure = """
                ###Pure
                function app::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        assertEquals(LITES, run(pure, "|app::caller()"));
    }

    /** Each model is written whole (never joined from pieces), so the parser sweep reads every one. The first two
     *  fit the call exactly as lite's does and are not written as lite's is (its parameters are {@code left} and
     *  {@code right}, its answer {@code Boolean[1]}): lite's native took both before. The third fits the call more
     *  closely than lite's and was the user's before too; it is pinned so it stays. */
    @Test
    void aBareCallIsTheUsersFunctionOfItsOwnPackageWhateverItsSignature() throws Exception {
        // lite's own types under other parameter names
        String otherNames = """
                ###Pure
                function app::hasSameElements(a:Any[*], b:Any[*]):Boolean[1] { false }
                function app::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        // lite's own parameters, another multiplicity of the answer
        String otherAnswer = """
                ###Pure
                function app::hasSameElements(left:Any[*], right:Any[*]):Boolean[0..1] { false }
                function app::caller():Boolean[0..1] { hasSameElements([1, 2], [2, 1]) }
                """;
        // the call's own types: a closer fit than lite's
        String integers = """
                ###Pure
                function app::hasSameElements(a:Integer[*], b:Integer[*]):Boolean[1] { false }
                function app::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        assertEquals(THE_USERS, run(otherNames, "|app::caller()"), "other parameter names");
        assertEquals(THE_USERS, run(otherAnswer, "|app::caller()"), "another multiplicity of the answer");
        assertEquals(THE_USERS, run(integers, "|app::caller()"), "Integer");
    }

    /** A case upstream compiles as written (its bare call's packages are the imports' and Root, with no tier for the
     *  caller's own package; the class beside an imported function, below, is the other); lite's native took it
     *  before. */
    @Test
    void aBareCallIsTheUsersFunctionThroughAnImport() throws Exception {
        String pure = """
                ###Pure
                import app::*;
                function app::hasSameElements(a:Any[*], b:Any[*]):Boolean[1] { false }
                function other::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        assertEquals(THE_USERS, run(pure, "|other::caller()"));
    }

    /** Before, lite's native fitted the call and answered it. */
    @Test
    void aUsersFunctionThatDoesNotFitTheCallIsATypeErrorNeverLites() {
        String pure = """
                ###Pure
                function app::hasSameElements(a:String[1]):Boolean[1] { false }
                function app::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        var e = assertThrows(com.legend.error.LegendCompileException.class, () -> run(pure, "|app::caller()"));
        // the user's function is the one refusing
        assertTrue(String.valueOf(e.getMessage()).contains("app::hasSameElements"), e.getMessage());
    }

    @Test
    void litesFunctionIsCalledByItsFullNameFromSuchAScope() throws Exception {
        String pure = """
                ###Pure
                function app::hasSameElements(a:Any[*], b:Any[*]):Boolean[1] { false }
                function app::caller():Boolean[1] { meta::legend::lite::hasSameElements([1, 2], [2, 1]) }
                """;
        assertEquals(LITES, run(pure, "|app::caller()"));
    }

    /** An element of the name that is no function takes no call: the bare name is lite's beside it, as it was
     *  before the change (the review of PR #352: the first form of the fix refused each of these as an unknown
     *  function). */
    @Test
    void aBareCallIsLitesBesideAnElementOfTheNameThatIsNoFunction() throws Exception {
        String aClass = """
                ###Pure
                Class app::hasSameElements { x: Integer[1]; }
                function app::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        String anEnumerationThroughAnImport = """
                ###Pure
                import other::*;
                Enum other::hasSameElements { A, B }
                function app::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        String aProfile = """
                ###Pure
                Profile app::hasSameElements { stereotypes: [a]; }
                function app::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        String aStore = """
                ###Relational
                Database app::hasSameElements ( Table u ( id INTEGER PRIMARY KEY ) )
                ###Pure
                function app::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        assertEquals(LITES, run(aClass, "|app::caller()"), "a class");
        assertEquals(LITES, run(anEnumerationThroughAnImport, "|app::caller()"), "an enumeration, imported");
        assertEquals(LITES, run(aProfile, "|app::caller()"), "a profile");
        assertEquals(LITES, run(aStore, "|app::caller()"), "a store");
    }

    /** The lakehouse's {@code latest} keeps the two rows whose LAKE_OUT_ID is 999999999; the users' functions of the
     *  name answer their own. */
    @Test
    void aBareLatestIsTheUsersFunctionOfTheNameWhereTheScopeHoldsOne() throws Exception {
        String none = """
                ###Pure
                function app::caller():Integer[1] { #TDS{ID,LAKE_OUT_ID\n1,2\n2,999999999\n3,999999999}#->latest()->size() }
                """;
        String ofRelations = """
                ###Pure
                function app::latest(r:meta::pure::metamodel::relation::Relation<(ID:Integer,LAKE_OUT_ID:Integer)>[1]):meta::pure::metamodel::relation::Relation<(ID:Integer,LAKE_OUT_ID:Integer)>[1] { $r->limit(1) }
                function app::caller():Integer[1] { #TDS{ID,LAKE_OUT_ID\n1,2\n2,999999999\n3,999999999}#->latest()->size() }
                """;
        String ofNumbersThroughAnImport = """
                ###Pure
                import app::*;
                function app::latest(x:Integer[*]):Integer[1] { $x->max()->toOne() }
                function other::caller():Integer[1] { [1, 9, 3]->latest() }
                """;
        String byItsFullName = """
                ###Pure
                function app::latest(x:Integer[*]):Integer[1] { $x->max()->toOne() }
                function app::caller():Integer[1] { #TDS{ID,LAKE_OUT_ID\n1,2\n2,999999999\n3,999999999}#->meta::external::catalog::dataProduct::transformation::latest()->size() }
                """;
        assertEquals(List.of(List.of(2L)), run(none, "|app::caller()"));
        assertEquals(List.of(List.of(1L)), run(ofRelations, "|app::caller()"));
        assertEquals(List.of(List.of(9L)), run(ofNumbersThroughAnImport, "|other::caller()"));
        assertEquals(List.of(List.of(2L)), run(byItsFullName, "|app::caller()"));
    }

    /** The lakehouse's {@code forVectorJSON} reads a relation's datasets as of a batch, and a relation that reads none
     *  as it is; a user's function of the name answers its own. */
    @Test
    void aBareForVectorJSONIsTheUsersFunctionOfTheNameWhereTheScopeHoldsOne() throws Exception {
        String none = """
                ###Pure
                function app::caller():Integer[1] { #TDS{ID\n1\n2}#->forVectorJSON('{"a__B": {"batchId": 3}}')->size() }
                """;
        String ofTexts = """
                ###Pure
                function app::forVectorJSON(x:String[1], vector:String[1]):String[1] { $x + $vector }
                function app::caller():String[1] { 'a'->forVectorJSON('b') }
                """;
        String byItsFullName = """
                ###Pure
                function app::forVectorJSON(x:String[1], vector:String[1]):String[1] { $x + $vector }
                function app::caller():Integer[1] { #TDS{ID\n1\n2}#->meta::lakehouse::forVectorJSON('{}')->size() }
                """;
        assertEquals(List.of(List.of(2L)), run(none, "|app::caller()"));
        assertEquals(List.of(List.of("ab")), run(ofTexts, "|app::caller()"));
        assertEquals(List.of(List.of(2L)), run(byItsFullName, "|app::caller()"));
    }

    /** A class of the name in the caller's package and a function of the name through an import: the function's, as
     *  upstream answers (it looks for functions alone, in the imported packages and Root). */
    @Test
    void aFunctionOfTheNameTakesTheCallBesideAClassOfTheName() throws Exception {
        String pure = """
                ###Pure
                import other::*;
                Class app::hasSameElements { x: Integer[1]; }
                function other::hasSameElements(a:Any[*], b:Any[*]):Boolean[1] { false }
                function app::caller():Boolean[1] { hasSameElements([1, 2], [2, 1]) }
                """;
        assertEquals(THE_USERS, run(pure, "|app::caller()"));
    }
}
