// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.compiler.spec.typed.TypedRefusal;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mapping's record (the normalizer on demand, step 1: docs/designs/2026-12-16-normalizer-on-demand.md): the
 * reference and structure checks the expansion raised from inside now run in the pre-pass (MappingReferences), a
 * strict build rejecting the first, a module build poisoning the set or the association mapping; a model error the
 * expansion used to raise for a shape lite cannot write yet is a gap, refused when a query needs it.
 */
class MappingRecordTest {

    private static final String MODEL = """
            Class w::Person { name: String[1]; age: Integer[0..1]; }
            Class w::Firm { legal: String[1]; }
            Association w::Emp { firm: w::Firm[0..1]; staff: w::Person[*]; }
            ###Relational
            Database w::DB (
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), AGE INTEGER, FIRM_ID INTEGER)
              Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(100))
              Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)
            )
            ###Mapping
            Mapping w::M (
              *w::Person : Relational { ~mainTable [w::DB] PERSON name: %s, age: [w::DB] PERSON.AGE }
              *w::Firm : Relational { ~mainTable [w::DB] FIRM legal: [w::DB] FIRM.LEGAL }
              w::Emp : Relational { AssociationMapping ( firm: [w::DB]@%s, staff: [w::DB]@PersonFirm ) }
            )
            """;

    private static final String NO_ASSOCIATION = """
            Class w::C { x: Integer[1]; }
            Class w::D { y: Integer[1]; }
            ###Relational
            Database w::DB ( Table T (X INTEGER) Table U (Y INTEGER) Join J (T.X = U.Y) )
            ###Mapping
            Mapping w::M ( include w::I  w::C : Relational { ~mainTable [w::DB] T x: [w::DB] T.X } )
            Mapping w::I (
              w::D : Relational { ~mainTable [w::DB] U y: [w::DB] U.Y }
              w::NoAssoc : Relational { AssociationMapping ( c: [w::DB]@J, d: [w::DB]@J ) }
            )
            """;

    private static String model(String name, String join) {
        return MODEL.formatted(name, join);
    }

    /** The one refusal in the function of {@code w::Person}'s set, as a query that reads its {@code property} has it. */
    private static String refused(String text, String property) {
        ModelContext ctx = Compiler.compileModel(text);
        SpecCompiler compiler = new SpecCompiler(ctx);
        List<TypedRefusal> refusals = compiler.refusals(compiler.compile(
                ctx.findFunction("w::M$class$w::Person").iterator().next()));
        assertEquals(List.of(property), refusals.stream().map(TypedRefusal::property).toList());
        return refusals.get(0).atUse().getMessage();
    }

    private static Compiler.BuiltModule module(String text) {
        return Compiler.buildModule(Compiler.parseSources(List.of(new Compiler.ModelSource("m.pure", text))).model());
    }

    @Test
    @DisplayName("a column its table does not declare: strict rejects, module poisons the set")
    void unknownColumn() {
        String text = model("[w::DB] PERSON.NAMEX", "PersonFirm");
        ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(text));
        assertEquals(LegendCompileException.Phase.MODEL, strict.phase());
        // legend-engine's words, a typed record (CompileKind.MISSING), placed at the mapping
        assertTrue(strict.getMessage().contains("Can't find column 'NAMEX'"), strict.getMessage());
        assertEquals("w::M", strict.element());
        Compiler.BuiltModule module = module(text);
        String poison = module.context().mappingPoison("w::M", "w::Person").orElseThrow().reason();
        assertTrue(poison.contains("Can't find column 'NAMEX'"), poison);
        assertTrue(module.context().mappingPoison("w::M", "w::Firm").isEmpty());
        assertTrue(module.context().mappingAssociationPoison("w::M", "w::Emp").isEmpty());
    }

    @Test
    @DisplayName("an association mapping's unknown join: strict rejects, module poisons the association alone")
    void unknownAssociationJoin() {
        String text = model("[w::DB] PERSON.NAME", "PersonFirmX");
        ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(text));
        assertTrue(strict.getMessage().contains("AssociationMapping join 'PersonFirmX' not found in db 'w::DB';"
                + " association='w::Emp', mapping=w::M"), strict.getMessage());
        Compiler.BuiltModule module = module(text);
        String poison = module.context().mappingAssociationPoison("w::M", "w::Emp").orElseThrow().reason();
        assertTrue(poison.contains("PersonFirmX"), poison);
        assertTrue(module.context().mappingPoison("w::M", "w::Person").isEmpty());
        assertTrue(module.context().mappingPoison("w::M", "w::Firm").isEmpty());
    }

    @Test
    @DisplayName("a strict build rejects the sets' errors, then the associations', then the columns'")
    void strictOrder() {
        // an unknown column (Person) and an association's unknown join: the join's error, as before the record
        ModelException strict = assertThrows(ModelException.class,
                () -> Compiler.compileModel(model("[w::DB] PERSON.NAMEX", "PersonFirmX")));
        assertTrue(strict.getMessage().contains("PersonFirmX"), strict.getMessage());
    }

    @Test
    @DisplayName("the record runs once every mapping is pre-passed: an include's own error is rejected first")
    void includedMappingsOwnErrorFirst() {
        // the including mapping first: its record reads the include closure, whose association mapping names an
        // association the model lacks; the include's pre-pass refuses that, before any mapping's record
        ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(NO_ASSOCIATION));
        assertEquals(LegendCompileException.Phase.MAPPING, strict.phase());
        assertEquals("w::I", strict.element());
        assertTrue(strict.getMessage().contains("Can't find association 'w::NoAssoc'"), strict.getMessage());
    }

    @Test
    @DisplayName("an included association mapping of an undeclared association fails its own mapping alone")
    void includedUndeclaredAssociation() {
        Compiler.BuiltModule module = module(NO_ASSOCIATION);
        assertEquals(java.util.Map.of("w::I", "Can't find association 'w::NoAssoc'"), module.walls());
        assertTrue(module.context().mappingPoison("w::M", "w::C").isEmpty());
    }

    @Test
    @DisplayName("an XStore association mapping of an undeclared association is the model's error, not a gap")
    void undeclaredXStoreAssociation() {
        String text = """
                ###Mapping
                Mapping w::M ( w::A_B: XStore { x: $this.p == $that.q } )
                """;
        ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(text));
        assertEquals(LegendCompileException.Phase.MAPPING, strict.phase());
        assertTrue(strict.getMessage().contains("Can't find association 'w::A_B'"), strict.getMessage());
        String poison = module(text).context().mappingAssociationPoison("w::M", "w::A_B").orElseThrow().reason();
        assertTrue(poison.contains("Can't find association 'w::A_B'"), poison);
    }

    @Test
    @DisplayName("every line of an association mapping binds its joins: an unknown join on the second line is refused")
    void unknownJoinOnAnAssociationsSecondLine() {
        // the audit of PR #323, M2: the predicate reads the first line alone; legend-engine binds every line's join
        String text = MODEL.formatted("[w::DB] PERSON.NAME", "PersonFirm").replace(
                "staff: [w::DB]@PersonFirm", "staff: [w::DB]@NoSuchJoin");
        ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(text));
        assertTrue(strict.getMessage().contains("AssociationMapping join 'NoSuchJoin' not found in db 'w::DB'"),
                strict.getMessage());
    }

    @Test
    @DisplayName("a column read by ~primaryKey, ~groupBy or behind a join is checked, as a property mapping's")
    void unknownColumnsInTheClausesAndBehindAJoin() {
        // the audit of PR #323, M3: these were found only by typing the class function on the compile route, or (a
        // primary key's) never; legend-engine resolves each one ("Can't find column")
        String primaryKey = model("[w::DB] PERSON.NAME", "PersonFirm").replace(
                "~mainTable [w::DB] PERSON name:", "~primaryKey ([w::DB] PERSON.NOPE) ~mainTable [w::DB] PERSON name:");
        String groupBy = model("[w::DB] PERSON.NAME", "PersonFirm").replace(
                "~mainTable [w::DB] PERSON name:", "~groupBy ([w::DB] PERSON.NOPE) ~mainTable [w::DB] PERSON name:");
        String behindAJoin = model("concat([w::DB] PERSON.NAME, [w::DB] @PersonFirm | FIRM.NOPE)", "PersonFirm");
        for (String text : List.of(primaryKey, groupBy, behindAJoin)) {
            ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(text), text);
            assertTrue(strict.getMessage().contains("Can't find column 'NOPE'"), strict.getMessage());
        }
    }

    /** A store with a schema, a view and an included database, and a mapping that includes another: the main table
     *  tests' model, each case replacing the Person set's {@code ~mainTable} and its name's column, or the included
     *  mapping's Firm {@code ~mainTable} (a whole model, which the reference parser reads too). */
    private static final String STORES = """
            Class w::Person { name: String[1]; }
            Class w::Staff extends w::Person { }
            Class w::Firm { legal: String[1]; }
            ###Relational
            Database w::Base (
              Schema HR ( Table STAFF (ID INTEGER PRIMARY KEY, NAME VARCHAR(100)) )
              Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(100))
            )
            Database w::DB (
              include w::Base
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
              Schema S ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(100)) )
              View PersonView (id: PERSON.ID PRIMARY KEY, name: PERSON.NAME)
            )
            ###Mapping
            Mapping w::Inc ( *w::Firm[f] : Relational { ~mainTable [w::DB] FIRM legal: [w::DB] FIRM.LEGAL } )
            Mapping w::M (
              include w::Inc
              *w::Person[p] : Relational { ~mainTable [w::DB] PERSON name: [w::DB] PERSON.NAME }
              w::Staff[s] extends [p] : Relational { name: [w::DB] PERSON.NAME }
            )
            """;

    private static String stores(String personMain, String personName, String firmMain) {
        return STORES.replace("~mainTable [w::DB] PERSON name: [w::DB] PERSON.NAME }",
                        "~mainTable " + personMain + " name: " + personName + " }")
                .replace("~mainTable [w::DB] FIRM legal:", "~mainTable " + firmMain + " legal:");
    }

    @Test
    @DisplayName("a ~mainTable naming a table, a view or a database the store lacks: strict rejects, module poisons the set")
    void unknownMainTable() {
        // research R2's reference probes main-table, view-main and main-db (2026-12-17): legend-engine 4.145.0 refuses
        // each when it compiles the mapping ("Can't find table 'PERSONX' in schema 'default' and database 'DB'", the
        // same for a view's name, "Can't find database 'w::NoSuchDB'"); until 2026-12-17 only typing the class
        // function found them, on the compile route alone
        for (String[] c : List.of(
                new String[] {"[w::DB] PERSONX", "Can't find table 'PERSONX'"},
                new String[] {"[w::DB] PersonViewX", "Can't find table 'PersonViewX'"},
                new String[] {"[w::DB] S.PERSON", "Can't find table 'S.PERSON'"},
                new String[] {"[w::NoSuchDB] PERSON", "Can't find database 'w::NoSuchDB'"})) {
            String text = stores(c[0], "[w::DB] PERSON.NAME", "[w::DB] FIRM");
            ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(text), c[0]);
            assertEquals(LegendCompileException.Phase.MODEL, strict.phase());
            assertTrue(strict.getMessage().contains(c[1]), strict.getMessage());
            assertEquals("w::M", strict.element());
            Compiler.BuiltModule module = module(text);
            String poison = module.context().mappingPoison("w::M", "w::Person").orElseThrow().reason();
            assertTrue(poison.contains(c[1]), poison);
            assertTrue(module.context().mappingPoison("w::M", "w::Firm").isEmpty(), c[0]);
            assertTrue(module.context().mappingPoison("w::Inc", "w::Firm").isEmpty(), c[0]);
        }
        // in an included mapping: refused in the mapping that writes it
        String included = stores("[w::DB] PERSON", "[w::DB] PERSON.NAME", "[w::DB] FIRMX");
        ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(included));
        assertTrue(strict.getMessage().contains("Can't find table 'FIRMX'"), strict.getMessage());
        String poison = module(included).context().mappingPoison("w::Inc", "w::Firm").orElseThrow().reason();
        assertTrue(poison.contains("Can't find table 'FIRMX'"), poison);
    }

    @Test
    @DisplayName("a ~mainTable the store declares is not refused: a schema's table, a view, an included database's")
    void knownMainTables() {
        // the set's own table, a named schema's, a view, an included database's (top level and a schema's), and a set
        // that extends another and names none (w::Staff): each compiles, as on main
        Compiler.compileModel(stores("[w::DB] PERSON", "[w::DB] PERSON.NAME", "[w::DB] FIRM"));
        Compiler.compileModel(stores("[w::DB] S.T", "[w::DB] S.T.NAME", "[w::DB] FIRM"));
        Compiler.compileModel(stores("[w::DB] PersonView", "[w::DB] PersonView.name", "[w::DB] FIRM"));
        Compiler.compileModel(stores("[w::DB] HR.STAFF", "[w::DB] HR.STAFF.NAME", "[w::DB] FIRM"));
        Compiler.compileModel(stores("[w::Base] HR.STAFF", "[w::Base] HR.STAFF.NAME", "[w::DB] FIRM"));
    }

    @Test
    @DisplayName("an M2M set's ~src is the typer's: an unknown class is refused on the compile route, platform types compile")
    void m2mSourceClassIsTheTypers() {
        // ~src is $src's type in the user's code, resolved as the typer resolves any type, platform types included:
        // legend-engine's ClassMappingFirstPassBuilder resolves it with context.resolveType, which falls back to the
        // Pure system graph (the first audit of PR #332, M1: a record check by class and element missed Any and Pair,
        // which main and legend-engine compile). Typing the set's function refuses an unknown one on the compile
        // route, where an M2M set's function is typed (docs/records/normalizer-on-demand-2026-12-16/STEP2.md)
        String text = """
                Class w::Src { name: String[1]; }
                Class w::Tgt { name: String[1]; }
                ###Mapping
                Mapping w::M (
                  *w::Tgt : Pure { ~src w::NoSuchClass name: 'x' }
                )
                """;
        Compiler.compileModel(text);
        List<RuntimeException> failures = Compiler.compileFailures(text,
                com.legend.compiler.spec.edition.Edition.LITE);
        assertEquals(1, failures.size(), failures.toString());
        assertTrue(String.valueOf(failures.get(0).getMessage()).contains("w::NoSuchClass"),
                failures.get(0).getMessage());
        for (String platform : List.of("meta::pure::metamodel::type::Any", "Any",
                "meta::pure::functions::collection::Pair", "w::Src")) {
            String model = text.replace("~src w::NoSuchClass", "~src " + platform);
            Compiler.compileModel(model);
            assertEquals(List.of(), Compiler.compileFailures(model, com.legend.compiler.spec.edition.Edition.LITE),
                    platform);
        }
    }

    @Test
    @DisplayName("a set with no main table to name or infer: refused at compile where both upstreams refuse it, else a gap")
    void aSetWithNoMainTable() {
        // the second audit of PR #323, M1(b): legend-pure (RelationalInstanceSetImplementationProcessor) and
        // legend-engine (RelationalCompilerExtension) refuse it when they compile the mapping; main compiled it and
        // refused the set when a query used it
        String text = """
                Enum w::Kind { A, B }
                Class w::Person { name: String[1]; kind: w::Kind[0..1]; }
                Class w::Firm { legal: String[1]; }
                Association w::Emp { firm: w::Firm[0..1]; staff: w::Person[*]; }
                ###Relational
                Database w::DB (
                  Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), FIRM_ID INTEGER)
                  Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(100))
                  Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)
                )
                ###Mapping
                Mapping w::M (
                  w::Kind : EnumerationMapping KM { A: 'a', B: 'b' }
                  *w::Person : Relational { %s }
                  *w::Firm : Relational { ~mainTable [w::DB] FIRM legal: [w::DB] FIRM.LEGAL }
                )
                """;
        for (String set : List.of("firm: [w::DB] @PersonFirm", "")) {
            ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(text.formatted(set)),
                    set);
            assertTrue(strict.getMessage().contains("Can't find the main table for class 'Person'. Please specify a"
                    + " main table using the ~mainTable directive."), strict.getMessage());
            assertEquals("w::M", strict.element());
        }
        Compiler.compileModel(text.formatted("~mainTable [w::DB] PERSON firm: [w::DB] @PersonFirm"));
        Compiler.compileModel(text.formatted("name: [w::DB] PERSON.NAME, firm: [w::DB] @PersonFirm"));
        // a column an enumerated expression reads directly: legend-engine counts it and compiles the model (the third
        // audit of PR #323, M1, run on the engine), where legend-pure's reading clears it at the navigation; lite's
        // inference does not read it, so the set is a gap of lite's, as on main, and nothing is refused
        String gap = text.formatted("kind: EnumerationMapping KM: concat([w::DB] PERSON.NAME, [w::DB]"
                + " @PersonFirm | FIRM.LEGAL)");
        Compiler.compileModel(gap);
        // and the set is refused when a query reads the class (the fourth audit of PR #323, nit 3)
        String reason = com.legend.testing.TypedCode.unwritten(module(gap).context()).get("w::M$class$w::Person");
        assertTrue(reason != null
                && reason.contains("Relational mapping without ~mainTable or an inferable column binding"), reason);
    }

    @Test
    @DisplayName("a join between a view and the table it reads is a gap of lite's: the model compiles, the property is refused")
    void aJoinToAViewOfItsOwnTable() {
        // the second audit of PR #323, M1(a): legend-engine compiles the model; lite's view resolution leaves the
        // join's condition reading PERSON alone, which main refused at compile as the model's error
        String text = """
                Class w::Person { name: String[1]; manager: w::Person[0..1]; }
                ###Relational
                Database w::DB (
                  Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), MGR_ID INTEGER)
                  View PersonView (id: PERSON.ID PRIMARY KEY, name: PERSON.NAME)
                  Join PersonToView(PERSON.MGR_ID = PersonView.id)
                )
                ###Mapping
                Mapping w::M (
                  *w::Person : Relational { ~mainTable [w::DB] PERSON name: [w::DB] PERSON.NAME,
                                            manager: [w::DB] @PersonToView }
                )
                """;
        Compiler.compileModel(text);
        String refused = refused(text, "manager");
        assertTrue(refused.contains("Join 'PersonToView' reads no table other than its source 'PERSON'"), refused);
    }

    @Test
    @DisplayName("an expression reading a table it never joins is a gap of lite's: the model compiles, the property is refused")
    void expressionReadingAnUnjoinedTable() {
        // legend-engine 4.145.0 compiles such a model (the record's probe expression-unjoined-table.pure)
        String text = model("concat([w::DB] PERSON.NAME, [w::DB] FIRM.LEGAL)", "PersonFirm");
        Compiler.compileModel(text);
        String refused = refused(text, "name");
        assertTrue(refused.contains("ColumnRef references table 'FIRM' not in scope"), refused);
    }
}
