package com.legend.compiler.element;

import com.legend.builtin.Pure;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.model.NormalizedModel;
import com.legend.model.ParsedModel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("PureModelContext — manifest classification + lazy materialization")
class PureModelContextTest {

    private static final String STRING = Type.Primitive.STRING.qualifiedName();
    private static final String INTEGER = Type.Primitive.INTEGER.qualifiedName();
    private static final String NUMBER = Type.Primitive.NUMBER.qualifiedName();

    /** Type references are written FQN (post-NameResolver form) to isolate this unit. */
    private static PureModelContext fixture() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Address { street: " + STRING + "[1]; }\n"
              + "Class model::Person {\n"
              + "  name: " + STRING + "[1];\n"
              + "  age: " + INTEGER + "[1];\n"
              + "  home: model::Address[0..1];\n"
              + "}\n"
              + "Enum model::Color { RED, GREEN }\n");
        return com.legend.testing.Phases.context(asNormalized(parsed));
    }

    /**
     * Treat already-final elements as a {@link NormalizedModel} without running
     * Phase E. These are Phase-F unit fixtures: the elements are written in
     * post-NameResolver FQN form with no body sites to lift, so normalization
     * would be a no-op &mdash; this adapter isolates {@code PureModelContext}
     * from the earlier phases while satisfying the Phase-F type gate.
     */
    private static NormalizedModel asNormalized(ParsedModel parsed) {
        return new NormalizedModel(parsed.elements(), parsed.imports());
    }

    // ====================================================================
    // findType — the kind manifest (Knowledge)
    // ====================================================================

    @Test
    @DisplayName("classifies user class, user enum, primitives, and native enum")
    void findTypeClassifiesEveryKind() {
        PureModelContext ctx = fixture();

        assertInstanceOf(Type.ClassType.class, ctx.findType("model::Person").orElseThrow());
        assertInstanceOf(Type.EnumType.class, ctx.findType("model::Color").orElseThrow());

        assertSame(Type.Primitive.STRING, ctx.findType(STRING).orElseThrow());
        assertSame(Type.Primitive.INTEGER, ctx.findType(INTEGER).orElseThrow());

        // Native enum from the bootstrap Pure CATALOG (not user-declared).
        // This fixture bypasses the boot layer, so a generated prelude enum
        // (Month lives in prelude.pure since SYSTEM_PRELUDE_DESIGN §10) is
        // not visible here — a hand enum of the catalog is the witness.
        assertInstanceOf(Type.EnumType.class,
                ctx.findType("meta::pure::functions::date::DateTimeFormat").orElseThrow());
    }

    @Test
    @DisplayName("an unknown FQN is not classified (empty), never guessed")
    void findTypeUnknownIsEmpty() {
        assertTrue(fixture().findType("model::DoesNotExist").isEmpty());
    }

    // ====================================================================
    // Lazy structure materialization (Work)
    // ====================================================================

    @Test
    @DisplayName("class properties materialize with uniformly kinded types")
    void findClassMaterializesProperties() {
        TypedClass person = fixture().findClass("model::Person").orElseThrow();

        assertEquals(3, person.properties().size());

        Property name = person.properties().get(0);
        assertEquals("name", name.name());
        assertSame(Type.Primitive.STRING, name.type());
        assertEquals(Multiplicity.Bounded.ONE, name.multiplicity());

        Property home = person.properties().get(2);
        assertEquals("home", home.name());
        assertInstanceOf(Type.ClassType.class, home.type());
        assertEquals("model::Address", ((Type.ClassType) home.type()).fqn());
        assertEquals(Multiplicity.Bounded.ZERO_ONE, home.multiplicity());
    }

    @Test
    @DisplayName("findClass is memoized — repeated lookups return the same instance")
    void findClassMemoized() {
        PureModelContext ctx = fixture();
        assertSame(ctx.findClass("model::Person").orElseThrow(),
                   ctx.findClass("model::Person").orElseThrow());
    }

    @Test
    @DisplayName("a table is typed once, through an include too, its facts in declaration order")
    void findTableTypesATableOnce() {
        var ctx = com.legend.Compiler.compileModel("""
                ###Relational
                Database store::Base
                (
                  Schema S
                  (
                    Table T (ID INTEGER PRIMARY KEY, "odd name" VARCHAR(10), AMOUNT DECIMAL(10, 2) NOT NULL)
                  )
                  Table U (ID INTEGER)
                )
                Database store::DB
                (
                  include store::Base
                )
                """);
        TypedTable t = ctx.findTable("store::Base", "S.T").orElseThrow();
        assertSame(t, ctx.findTable("store::Base", "S.T").orElseThrow());
        assertSame(t, ctx.findTable("store::DB", "S.T").orElseThrow());
        assertEquals(List.of("ID", "odd name", "AMOUNT"),
                t.rows().columns().stream().map(com.legend.compiler.element.type.Type.Column::name).toList());
        assertEquals(List.of("odd name"), List.copyOf(t.quotedColumns()));
        assertEquals(List.of("ID", "odd name", "AMOUNT"), List.copyOf(t.storedTypes().keySet()));
        assertEquals(List.of("ID"), t.key());
        assertTrue(ctx.findTable("store::DB", "U").isPresent());
        assertTrue(ctx.findTable("store::DB", "S.Missing").isEmpty());
    }

    @Test
    @DisplayName("enum materializes to its ordered values")
    void findEnumMaterializesValues() {
        TypedEnum color = fixture().findEnum("model::Color").orElseThrow();
        assertEquals(List.of("RED", "GREEN"), color.values());
    }

    @Test
    @DisplayName("findProperty walks the class then its supertypes")
    void findPropertyResolvesOnClass() {
        Property home = fixture().findProperty("model::Person", "home").orElseThrow();
        assertEquals("home", home.name());
        assertInstanceOf(Type.ClassType.class, home.type());
    }

    @Test
    @DisplayName("a property is found on the class, then up its supertypes, the nearer first")
    void findPropertyReadsTheClassThenItsSupertypes() {
        var ctx = com.legend.Compiler.compileModel("""
                Class model::Named { name: String[1]; code: String[1]; }
                Class model::Aged { age: Integer[1]; }
                Class model::Person extends model::Named, model::Aged { nick: String[0..1]; }
                """);
        assertEquals("nick", ctx.findProperty("model::Person", "nick").orElseThrow().name());
        assertSame(ctx.findProperty("model::Named", "code").orElseThrow(),
                ctx.findProperty("model::Person", "code").orElseThrow());
        assertSame(ctx.findProperty("model::Aged", "age").orElseThrow(),
                ctx.findProperty("model::Person", "age").orElseThrow());
        assertTrue(ctx.findProperty("model::Person", "missing").isEmpty());
        assertTrue(ctx.findProperty("model::Aged", "name").isEmpty());
        assertTrue(ctx.findProperty("model::Missing", "name").isEmpty());
    }

    // ====================================================================
    // Subtyping via the bootstrap native lattice
    // ====================================================================

    @Test
    @DisplayName("isSubtype walks native class superclass chains (Integer < Number)")
    void isSubtypeWalksNativeLattice() {
        PureModelContext ctx = fixture();
        assertTrue(ctx.isSubtype(INTEGER, NUMBER));
        // Any is a prelude MODULE class (batch 163): the lattice question needs
        // a context that carries the boot layer — the front door, not this
        // class's boot-layer-bypassing fixture
        PureModelContext booted = (PureModelContext) com.legend.Compiler.buildModel(
                com.legend.testing.Own.model("Class model::X { x: " + INTEGER + "[1]; }\n"));
        assertTrue(booted.isSubtype(INTEGER, com.legend.compiler.element.type.PlatformTypes.ANY));
    }

    // ====================================================================
    // No fallback (AGENTS.md invariant 4)
    // ====================================================================

    @Test
    @DisplayName("a property referencing an unknown type fails EAGERLY at construction")
    void unknownPropertyTypeThrows() {
        // F.a is eager + whole-model: the dangling reference fails compileModel
        // itself — an invalid model never becomes a queryable context, even if
        // nothing ever demands the bad class (pipeline stage-failure finding).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Bad { x: not::a::RealType[1]; }");
        com.legend.error.ModelException ex = assertThrows(com.legend.error.ModelException.class,
                () -> com.legend.testing.Phases.context(asNormalized(parsed)));
        assertTrue(String.valueOf(ex.getMessage()).contains("Unknown type"));
        assertTrue(ex.getMessage().contains("not::a::RealType"));
    }

    // ====================================================================
    // F.a — binding integrity (a bound function must exist)
    // ====================================================================

    @Test
    @DisplayName("F.a: a Door-4 derived property bound to a missing function fails, naming the site")
    void derivedPropertyBoundToMissingFunctionThrows() {
        // ModelIntegrity is eager: the dangling realizer fails compileModel itself.
        com.legend.error.ModelException ex = assertThrows(com.legend.error.ModelException.class,
                () -> com.legend.Compiler.compileModel(
                        "Class model::Person { name: String[1]; "
                      + "  fullName() { model::funcs::missing }: String[1]; }"));
        assertTrue(String.valueOf(ex.getMessage()).contains("binds to unknown function"),
                () -> "got: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("derived property 'fullName' of model::Person"),
                () -> "error names the user-facing site, not the $-FQN; got: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("model::funcs::missing"),
                () -> "error names the missing function; got: " + ex.getMessage());
    }

    @Test
    @DisplayName("F.a: a Door-4 constraint bound to a missing predicate fails")
    void constraintBoundToMissingFunctionThrows() {
        com.legend.error.ModelException ex = assertThrows(com.legend.error.ModelException.class,
                () -> com.legend.Compiler.compileModel(
                        "Class model::Person [adult: model::funcs::missingPredicate] { age: Integer[1]; }"));
        assertTrue(String.valueOf(ex.getMessage()).contains("binds to unknown function")
                        && ex.getMessage().contains("constraint 'adult' of model::Person"),
                () -> "got: " + ex.getMessage());
    }

    @Test
    @DisplayName("F.a: a Door-4 binding to a PRESENT function compiles, pointing at the user fn")
    void derivedPropertyBoundToPresentFunctionCompiles() {
        var ctx = com.legend.Compiler.compileModel(
                "Class model::Person { firstName: String[1]; "
              + "  fullName() { model::funcs::fullName }: String[1]; } "
              + "function model::funcs::fullName(p: model::Person[1]): String[1] { $p.firstName }");
        var person = ctx.findClass("model::Person").orElseThrow();   // does not throw
        var fullName = person.properties().stream()
                .filter(p -> p instanceof com.legend.compiler.element.Property.Derived d
                        && d.name().equals("fullName"))
                .map(p -> (com.legend.compiler.element.Property.Derived) p)
                .findFirst().orElseThrow();
        assertEquals("model::funcs::fullName", fullName.bodyFunctionFqn());
    }

    @Test
    @DisplayName("F.a: a sugar derived property compiles — its lifted $prop$ function is present")
    void sugarDerivedPropertyPassesIntegrity() {
        var ctx = com.legend.Compiler.compileModel(
                "Class model::Person { name: String[1]; "
              + "  greeting() { $this.name }: String[1]; }");
        // The lifted model::Person$prop$greeting exists, so integrity passes.
        assertTrue(ctx.findClass("model::Person").isPresent());
    }

    // ====================================================================
    // F.b — mapping binding integrity
    // ====================================================================

    @Test
    @DisplayName("F.b: a clean-sheet mapping bound to a missing function fails at build")
    void mappingClassBindingToMissingFunctionThrows() {
        // compileModel builds the context (and validates mappings) eagerly.
        com.legend.error.ModelException ex = assertThrows(com.legend.error.ModelException.class,
                () -> com.legend.Compiler.compileModel(
                        "Class model::Person { name: String[1]; } "
                      + "\n###Mapping\nMapping my::M ( *model::Person: Pure { my::funcs::missing } )"));
        assertTrue(String.valueOf(ex.getMessage()).contains("class binding for 'model::Person'")
                        && ex.getMessage().contains("unknown function"),
                () -> "got: " + ex.getMessage());
    }

    @Test
    @DisplayName("F.b: a valid clean-sheet mapping compiles (bound function present)")
    void validCleanSheetMappingCompiles() {
        var ctx = com.legend.Compiler.compileModel(
                "Class model::Person { name: String[1]; } "
              + "function my::funcs::personMapping(): model::Person[*] { model::Person.all() } "
              + "\n###Mapping\nMapping my::M ( *model::Person: Pure { my::funcs::personMapping } )");
        // No throw at build; the class still resolves.
        assertTrue(ctx.findClass("model::Person").isPresent());
    }

    @Test
    @DisplayName("F.b: a legacy mapping passes integrity — its lifted $class$ function is present")
    void legacyMappingPassesIntegrity() {
        var ctx = com.legend.Compiler.compileModel(
                "Class model::Person { name: String[1]; } "
              + "Class model::RawPerson { name: String[1]; } "
              + "\n###Mapping\nMapping my::M ( *model::Person: Pure { ~src model::RawPerson name: $src.name } )");
        // The lifted my::M$class$model::Person exists, so build doesn't throw.
        assertTrue(ctx.findClass("model::Person").isPresent());
    }

    // ====================================================================
    // F.c — structural signature-shape checks (no subtyping; that is G)
    // ====================================================================

    @Test
    @DisplayName("F.c: a constraint bound to a non-Boolean function fails")
    void constraintBoundToNonBooleanFunctionThrows() {
        com.legend.error.ModelException ex = assertThrows(com.legend.error.ModelException.class,
                () -> com.legend.Compiler.compileModel(
                        "Class model::Person { age: Integer[1]; } "
                      + "function my::funcs::wrong(p: model::Person[1]): String[1] { 'x' } "
                      + "Class model::P2 [adult: my::funcs::wrong] { x: Integer[1]; }"));
        assertTrue(String.valueOf(ex.getMessage()).contains("constraint 'adult' of model::P2")
                        && ex.getMessage().contains("returning Boolean[1]"),
                () -> "got: " + ex.getMessage());
    }

    @Test
    @DisplayName("F.c: a clean-sheet mapping bound to a non-Class[*] function fails")
    void mappingBoundToNonClassManyFunctionThrows() {
        com.legend.error.ModelException ex = assertThrows(com.legend.error.ModelException.class,
                () -> com.legend.Compiler.compileModel(
                        "Class model::Person { name: String[1]; } "
                      + "function my::funcs::notAClass(): String[1] { 'x' } "
                      + "\n###Mapping\nMapping my::M ( *model::Person: Pure { my::funcs::notAClass } )"));
        assertTrue(String.valueOf(ex.getMessage()).contains("class binding for 'model::Person'")
                        && ex.getMessage().contains("(): Class[*]"),
                () -> "got: " + ex.getMessage());
    }

    @Test
    @DisplayName("F.c: a well-shaped Door-4 constraint compiles")
    void wellShapedConstraintCompiles() {
        var ctx = com.legend.Compiler.compileModel(
                "Class model::Person { age: Integer[1]; } "
              + "function my::funcs::isAdult(p: model::Person[1]): Boolean[1] { true } "
              + "Class model::P2 [adult: my::funcs::isAdult] { x: Integer[1]; }");
        assertTrue(ctx.findClass("model::P2").isPresent());   // does not throw
    }

    // ====================================================================
    // classifierInstances — the virtual metamodel graph source
    // (METAMODEL_STORE_HANDOFF.md §3)
    // ====================================================================

    @Test
    @DisplayName("classifierInstances(Class) = user classes ∪ native classes, sorted by FQN")
    void classifierInstancesClassExtent() {
        PureModelContext ctx = fixture();
        List<String> extent = ctx.classifierInstances(
                com.legend.compiler.element.type.PlatformTypes.CLASS_METACLASS);
        assertTrue(extent.contains("model::Person") && extent.contains("model::Address"),
                () -> "user classes missing from the Class extent");
        // a CATALOG class: this fixture bypasses the boot layer, so the
        // generated module's classes (Class itself, since batch 162) are not
        // in its extent — Any is the catalog witness (see findTypeClassifiesEveryKind)
        assertTrue(extent.contains(Pure.INTEGER.qualifiedName()),
                () -> "native classes missing from the Class extent");
        assertEquals(extent.stream().sorted().toList(), extent,
                "deterministic order: sorted by FQN");
    }

    @Test
    @DisplayName("classifierInstances(Enumeration) includes user and native enums")
    void classifierInstancesEnumExtent() {
        List<String> extent = fixture().classifierInstances(
                com.legend.compiler.element.type.PlatformTypes.ENUMERATION);
        assertTrue(extent.contains("model::Color"),
                "user enum missing from the Enumeration extent");
        // a CATALOG enum: the fixture bypasses the boot layer (see findTypeClassifiesEveryKind)
        assertTrue(extent.contains("meta::pure::functions::date::DateTimeFormat"),
                "native enum missing from the Enumeration extent");
    }

    @Test
    @DisplayName("an untracked classifier answers null (the store lane owns it); a tracked-but-empty one answers []")
    void classifierInstancesUntrackedIsNull() {
        PureModelContext ctx = fixture();
        // a user class is NOT a tracked classifier — null, never []
        assertSame(null, ctx.classifierInstances("model::Person"));
        // Association IS tracked; the fixture declares none — honest empty
        assertEquals(List.of(), ctx.classifierInstances(
                "meta::pure::metamodel::relationship::Association"));
    }
}
