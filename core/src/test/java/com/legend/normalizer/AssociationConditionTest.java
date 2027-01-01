// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.Env;
import com.legend.compiler.spec.edition.Edition;
import com.legend.error.NotImplementedException;
import com.legend.protocol.spec.CInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE CONDITION OF AN ASSOCIATION, written over an object of each of its two classes ({@link AssociationConditions}): a
 * property is what its set binds it to, never a column that has its name; an object is itself wherever the condition
 * names it; and the two lines of a cross-store association state one condition or are refused.
 */
class AssociationConditionTest {

    /** Two sets over tables, where {@code id} of {@code m::F} is bound to {@code OTHER} and the table has an
     *  {@code id} of its own. {@code name}: how {@code m::P}'s name is bound. */
    private static String model(String name, String association) {
        return """
                ###Pure
                Class m::P { name: String[0..1]; fk: Integer[0..1]; id: Integer[0..1]; }
                Class m::F { legal: String[0..1]; id: Integer[0..1]; }
                Association m::A { firm: m::F[0..1]; staff: m::P[*]; }
                ###Relational
                Database m::DB
                (
                  Table P (ID INTEGER PRIMARY KEY, NAME VARCHAR(10), FK INTEGER)
                  Table F (id INTEGER PRIMARY KEY, LEGAL VARCHAR(10), OTHER INTEGER)
                )
                ###Mapping
                Mapping m::M
                (
                  *m::P[p]: Relational { ~mainTable [m::DB] P  name: [m::DB] P.NAME, fk: [m::DB] P.FK, id: [m::DB] P.ID }
                  *m::F[f]: Relational { ~mainTable [m::DB] F  legal: [m::DB] F.LEGAL, id: [m::DB] F.OTHER }
                  m::A: XStore { firm[p, f]: $this.fk == $that.id }
                )
                ###Connection
                RelationalDatabaseConnection m::Conn { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime m::RT { mappings: [m::M]; connections: [ m::DB: [ c0: m::Conn ] ]; }
                """.replace("[m::DB] P.NAME", name).replace("XStore { firm[p, f]: $this.fk == $that.id }", association);
    }

    private static List<String> refusals(String name, String association) {
        return Compiler.compileFailures(model(name, association), Edition.LITE).stream()
                .map(RuntimeException::getMessage).toList();
    }

    private static final String COLUMN = "[m::DB] P.NAME";

    /** A line that is no column. */
    private static final String EXPRESSION = "concat([m::DB] P.NAME, 'x')";

    private static final List<String> OVER_AN_INSTANCE = List.of("$this.fk == $that->map(x|$x.id)",
            "$this.fk == $that->toOne().id", "$that->isNotEmpty() && $this.fk == $that.id");

    @Test
    void anInstanceIsItselfHoweverItsSetIsMapped() {
        for (String name : List.of(COLUMN, EXPRESSION)) {
            for (String condition : OVER_AN_INSTANCE) {
                assertEquals(List.of(), refusals(name, "XStore { firm[p, f]: " + condition + " }"), condition);
            }
            assertEquals(List.of(), refusals(name,
                    "ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.fk == $firm->map(x|$x.id)} }"));
        }
    }

    /** A condition's hop reads the end of another association, whatever its class is mapped from. */
    @Test
    void aHopReadsTheEndOfAnotherAssociation() {
        String hop = "ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.%s.id == $firm.id} }";
        assertEquals(List.of("class m::P has no property 'nope'"), refusals(COLUMN, hop.formatted("nope")));
        String led = "Class m::B { id: Integer[1]; }\nAssociation m::Led { boss: m::B[0..1]; led: m::P[*]; }\n";
        String toInstances = model(COLUMN, hop.formatted("boss"))
                .replace("Association m::A", led + "Association m::A")
                .replace("  m::A: ModelJoin", "  *m::B[b]: Pure { ~src m::F  id: $src.id->toOne() }\n"
                        + "  m::Led: ModelJoin { {boss: m::B[1], led: m::P[1] | $led.fk == $boss.id} }\n  m::A: ModelJoin");
        assertEquals(List.of(), Compiler.compileFailures(toInstances, Edition.LITE));
        String plan = planOf(toInstances);
        assertTrue(plan.contains("OTHER"), plan);
    }

    /** A model join is asked over the sets of its ends' classes and of the classes below them, the mapping's own before
     *  an included mapping's. */
    @Test
    void aModelJoinIsAskedOverTheSetsBelowItsEnds() {
        String model = """
                Class m::Top { id: Integer[1]; fk: Integer[1]; }
                Class m::Mid extends m::Top { }
                Class m::Low extends m::Mid { }
                Class m::F { id: Integer[1]; }
                Association m::A { firm: m::F[0..1]; staff: m::Top[*]; }
                ###Relational
                Database m::DB ( Table T (ID INTEGER PRIMARY KEY, FK INTEGER) )
                ###Mapping
                Mapping m::Included ( m::Mid[mid]: Relational { id: [m::DB] T.ID, fk: [m::DB] T.FK } )
                Mapping m::M
                (
                  include mapping m::Included
                  m::Low[low]: Relational { id: [m::DB] T.ID, fk: [m::DB] T.FK }
                  m::F[f]: Relational { id: [m::DB] T.ID }
                  m::A: ModelJoin { {firm: m::F[1], staff: m::Top[1] | $staff.fk == $firm.id} }
                )
                """;
        assertEquals(List.of(), Compiler.compileFailures(model, Edition.LITE));
        assertEquals(List.of("class m::Low has no property 'nope'"),
                Compiler.compileFailures(model.replace("$staff.fk", "$staff.nope"), Edition.LITE).stream()
                        .map(RuntimeException::getMessage).toList());
    }

    /** A model join's end is its class's first set, the mapping's own before an included mapping's. */
    @Test
    void aModelJoinReadsTheMappingsOwnSetBeforeAnIncludedOnes() {
        String plan = planOf("""
                ###Pure
                Class m::P { fk: Integer[0..1]; }
                Class m::F { legal: String[0..1]; id: Integer[0..1]; }
                Association m::A { firm: m::F[0..1]; staff: m::P[*]; }
                function m::included(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{m::DB.INCLUDED}# }
                function m::own(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{m::DB.OWN}# }
                ###Relational
                Database m::DB
                (
                  Table P (ID INTEGER PRIMARY KEY, FK INTEGER)
                  Table INCLUDED (THEIRS INTEGER PRIMARY KEY, LEGAL VARCHAR(10))
                  Table OWN (OURS INTEGER PRIMARY KEY, LEGAL VARCHAR(10))
                )
                ###Mapping
                Mapping m::Included ( *m::F[included]: Relation { ~func m::included():Relation<Any>[1] legal: LEGAL, id: THEIRS } )
                Mapping m::M
                (
                  include mapping m::Included
                  m::F[own]: Relation { ~func m::own():Relation<Any>[1] legal: LEGAL, id: OURS }
                  *m::P[p]: Relational { ~mainTable [m::DB] P  fk: [m::DB] P.FK }
                  m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.fk == $firm.id} }
                )
                ###Connection
                RelationalDatabaseConnection m::Conn { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime m::RT { mappings: [m::M]; connections: [ m::DB: [ c0: m::Conn ] ]; }
                """);
        assertTrue(plan.contains("FK = t1.OURS"), plan);
    }

    @Test
    void aNameTheConditionBindsIsNeverOneOfItsRows() {
        for (String own : List.of("srcRow", "tgtRow", "x")) {
            String condition = "$this.name->toOne()->map(" + own + "|$" + own + " == $that.legal)";
            assertEquals(List.of(), refusals(COLUMN, "XStore { firm[p, f]: " + condition + " }"), condition);
            assertEquals(List.of(), refusals(EXPRESSION, "XStore { firm[p, f]: " + condition + " }"), condition);
        }
    }

    /** Conditions that bind {@code k}, over {@code $L}'s row and {@code $R}'s: read where it is bound and under a
     *  binder inside it, never read, and beside a let that carries a row's column to where it is bound. */
    private static final List<String> BINDING = List.of(
            "$L.fk == $R.id && [1, 2]->exists(k|$k == $L.id)",
            "$L.fk == $R.id && [1, 2]->exists(k|$k == $R.id && [3, 4]->exists(x|$x == $L.id && $k == $x))",
            "$L.fk == $R.id && [1, 2]->exists(k|$L.id == 2 && $R.id == 3)",
            "$R.legal->toOne()->map(k|let x = $k; $x == $R.legal && $L.fk == $R.id;)",
            "if($L.fk == 1, |let k = 2; $k == $L.fk && $k == $R.id;, |$L.fk == $R.id)",
            "if($L.fk == 1, |let k = 2; $L.fk == 3 && $R.id == 4;, |$L.fk == $R.id)",
            "if($L.fk == 1, |let x = $L.fk->toOne(); [1, 2]->exists(k|$k == $x);, |$L.fk == $R.id)",
            "if($L.fk == 1, |let x = $R.id; let y = $x; [1, 2]->exists(k|$k == $y && $x == $L.fk);, |$L.fk == $R.id)",
            "if($L.fk == 1, |let x = $L.fk->toOne(); [^m::P(fk = 1), ^m::P(fk = 2)]->exists(k|$k.fk == $x);, "
                    + "|$L.fk == $R.id)",
            "if($L.fk == 1, |let x = $R.id->toOne(); [^m::P(fk = 1), ^m::P(fk = 2)]->exists(k|$k.fk == $x);, "
                    + "|$L.fk == $R.id)");

    /** The names of a condition's own variables are no part of what it answers. */
    @Test
    void aConditionAnswersTheSameWhateverItNamesItsVariables() {
        for (String binding : BINDING) {
            for (String association : List.of(
                    "XStore { firm[p, f]: " + binding.replace("$L", "$this").replace("$R", "$that") + " }",
                    "ModelJoin { {firm: m::F[1], staff: m::P[1] | "
                            + binding.replace("$L", "$staff").replace("$R", "$firm") + "} }")) {
                for (String line : List.of(COLUMN, EXPRESSION)) {
                    String plan = plan(line, association);
                    for (String own : List.of("srcRow", "tgtRow", "_mj0", "a")) {
                        String named = association.replace("let k ", "let " + own + " ").replace("$k", "$" + own)
                                .replace("(k|", "(" + own + "|");
                        assertEquals(named(plan, "k"), named(plan(line, named), own), named);
                    }
                }
            }
        }
    }

    /** A model whose condition reads what binds {@code k} outside it: a property's body, by itself and beside a
     *  let, and a line of the set. */
    private static final String BOUND_OUTSIDE = """
            ###Pure
            Class m::X { name: String[0..1]; fk: Integer[0..1]; }
            Class m::P
            {
              name: String[0..1];
              fk: Integer[0..1];
              near() { if([1, 2]->exists(k|$k == $this.fk), |1, |2) }: Integer[1];
              nearer()
              {
                if($this.fk == 1, |let x = $this.fk->toOne(); if([1, 2]->exists(k|$k == $x), |1, |2);, |3)
              }: Integer[1];
            }
            Class m::F { legal: String[0..1]; id: Integer[0..1]; }
            Association m::A { firm: m::F[0..1]; staff: m::P[*]; }
            function m::rows(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{m::DB.P}# }
            ###Relational
            Database m::DB
            (
              Table P (ID INTEGER PRIMARY KEY, NAME VARCHAR(10), FK INTEGER)
              Table F (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(10))
            )
            ###Mapping
            Mapping m::M
            (
              *m::X[x]: Relational { ~mainTable [m::DB] P  name: [m::DB] P.NAME, fk: [m::DB] P.FK }
              *m::P[p]: Pure { ~src m::X  name: $src.name, fk: if([1, 2]->exists(k|$k == $src.fk), |1, |2) }
              *m::F[f]: Relational { ~mainTable [m::DB] F  legal: [m::DB] F.LEGAL, id: [m::DB] F.ID }
              m::A: XStore { firm[p, f]: $this.fk == $that.id }
            )
            ###Connection
            RelationalDatabaseConnection m::Conn { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime m::RT { mappings: [m::M]; connections: [ m::DB: [ c0: m::Conn ] ]; }
            """;

    /** Nor is a name that a property's body or a line of its set binds. */
    @Test
    void aConditionAnswersTheSameWhateverIsBoundInWhatItReads() {
        String instances = "Pure { ~src m::X  name: $src.name, fk: if([1, 2]->exists(k|$k == $src.fk), |1, |2) }";
        for (String set : List.of(instances,
                "Relational { ~mainTable [m::DB] P  name: concat([m::DB] P.NAME, 'x'), fk: [m::DB] P.FK }",
                "Relational { ~mainTable [m::DB] P  name: [m::DB] P.NAME, fk: [m::DB] P.FK }",
                "Relation { ~func m::rows__Relation_1_  name: NAME, fk: if([1, 2]->exists(k|$k == $src.FK), |1, |2) }")) {
            for (String read : List.of("$this.fk", "$this.near()", "$this.nearer()")) {
                String model = BOUND_OUTSIDE.replace(instances, set).replace("$this.fk == $that", read + " == $that");
                String plan = planOf(model);
                for (String own : List.of("srcRow", "tgtRow", "_mj0", "a")) {
                    assertEquals(named(plan, "k"),
                            named(planOf(model.replace("$k", "$" + own).replace("(k|", "(" + own + "|")), own),
                            read + " over " + set + ", for " + own);
                }
            }
        }
    }

    /** {@code plan} without the name {@code own} of a function's parameter. */
    private static String named(String plan, String own) {
        return plan.replaceAll("(?<![\\w.])" + own + "(?!\\w)", "its own");
    }

    @Test
    void aRowsNameForItselfIsBoundOnce() {
        ExprType row = ExprType.one(Type.Primitive.INTEGER);
        Env scope = Env.empty().with("srcRow'", row).with("srcRow", row);
        for (Executable again : List.<Executable>of(() -> scope.with("srcRow'", row),
                () -> scope.withLet("srcRow'", row, new CInteger(2L)),
                () -> scope.withDeferred("srcRow'", new CInteger(2L)))) {
            String refused = String.valueOf(assertThrows(NotImplementedException.class, again).getMessage());
            assertTrue(refused.contains("a variable named \"srcRow'\""), refused);
        }
    }

    @Test
    void aFunctionsParameterHidesTheInstanceItIsNamedAs() {
        List<String> refusals = refusals(COLUMN,
                "XStore { firm[p, f]: $this.fk == $that.id && [1, 2]->exists(that|$that == $that.id) }");
        assertEquals(1, refusals.size(), String.valueOf(refusals));
        assertTrue(refusals.get(0).contains("cannot access 'id' on Integer"), String.valueOf(refusals));
        String shape = "XStore { firm[p, f]: $this.fk == $that.id && [^m::P(fk = 1)]->exists(%s|$%s.fk == $that.id) }";
        assertEquals(named(plan(shape.formatted("k", "k")), "k"),
                named(plan(shape.formatted("this", "this")), "this"));
    }

    @Test
    void twoLinesOfOneConditionAgree() {
        String first = "$this.fk == $that.id && $this.name == $that.legal";
        String alone = plan("XStore { firm[p, f]: " + first + " }");
        for (String second : List.of("$this.id == $that.fk && $this.legal == $that.name",
                "$that.fk == $this.id && $that.name == $this.legal",
                "$this.legal == $that.name && $that.fk == $this.id")) {
            assertEquals(alone, plan("XStore { firm[p, f]: " + first + ", staff[f, p]: " + second + " }"), second);
        }
    }

    @Test
    void twoLinesOfTwoConditionsAreRefused() {
        for (String second : List.of("$this.id < $that.fk", "$this.id == $that.fk + 1",
                "$this.id == $that.fk || $this.legal == $that.name", "$this.legal == $that.name")) {
            String association = "XStore { firm[p, f]: $this.fk == $that.id, staff[f, p]: " + second + " }";
            RuntimeException refused = assertThrows(RuntimeException.class, () -> plan(association), second);
            assertTrue(String.valueOf(refused.getMessage()).contains("has direction-specific conditions"),
                    second + " -> " + refused);
        }
    }

    /** The plan of a query that crosses the association, whose condition reads columns. */
    private static String plan(String association) {
        return plan(COLUMN, association);
    }

    private static String plan(String name, String association) {
        return planOf(model(name, association));
    }

    private static String planOf(String model) {
        return String.valueOf(Compiler.query(Compiler.compileModel(model),
                "|m::P.all()->project(~[l: p|$p.firm.legal])->from(m::M, m::RT)").plan("m::RT").sql());
    }
}
