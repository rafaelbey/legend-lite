package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.RelationalKinds;

import com.legend.model.NormalizedModel;
import com.legend.protocol.Multiplicity;
import com.legend.model.ParsedModel;
import com.legend.protocol.TypeExpression;
import com.legend.model.FunctionDefinition;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingDefinition;
import com.legend.protocol.Realization;
import com.legend.model.PackageableElement;
import com.legend.model.SynthHat;
import com.legend.builtin.Pure;
import com.legend.compiler.ModelBuilder;
import com.legend.testing.TypedCode;
import com.legend.compiler.element.ModelContext;
import com.legend.protocol.spec.ColSpec;
import com.legend.protocol.spec.ColSpecArray;
import com.legend.protocol.spec.KeyExpression;
import com.legend.protocol.spec.NewInstance;
import com.legend.protocol.spec.NewInstanceCast;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Phase E.1 MappingNormalizer tests &mdash; Increment 1.
 *
 * <p>Coverage in this increment:
 * <ul>
 *   <li>Foundation: passthrough of non-Mapping elements, empty mappings,
 *       synth FQN convention, return type shape.</li>
 *   <li>M2M (Pure) with all-primitive bindings, no filter, no class-typed
 *       properties.</li>
 *   <li>Relational with Column PMs only, no filter, no joins, no distinct,
 *       no groupBy.</li>
 * </ul>
 * Subsequent increments add filters, joins/associates, embedded/inline
 * embedded, class-typed materialization, distinct/groupBy, etc.
 */
@DisplayName("MappingNormalizer — Phase E.1 (Increment 1)")
class MappingNormalizerTest {

    // ====================================================================
    // 1 & 2 — Foundation
    // ====================================================================

    @Test
    void passthroughForNonMappingElements() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firstName: String[1]; }");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        assertEquals(1, normalized.elements().size());
        assertSame(parsed.elements().get(0), normalized.elements().get(0),
                "Non-Mapping elements should be referentially identical (not rebuilt)");
    }

    @Test
    void preNormalize_noLiftedFunctions_postNormalize_oneFnPerClassMapping() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::Firm   { legalName: String[1]; } "
                        + "Class model::RawPerson { name: String[1]; } "
                        + "Class model::RawFirm   { legalName: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Pure { ~src model::RawPerson name: $src.name } "
                        + "  *model::Firm:   Pure { ~src model::RawFirm   legalName: $src.legalName } "
                        + ")");
        // Pre-normalize: the parsed model carries no lifted functions at all.
        long preLifted = parsed.elements().stream()
                .filter(e -> e instanceof FunctionDefinition fd && fd.isSynthesized())
                .count();
        assertEquals(0, preLifted, "Pre-normalize: no lifted functions in the model");

        NormalizedModel normalized = normalizeViaPipeline(parsed);
        List<FunctionDefinition> lifted = liftedFunctions(normalized);
        assertEquals(2, lifted.size(),
                "Post-normalize: one lifted fn per ClassMapping, preserving declaration order");
        assertEquals("my::M$class$model::Person", lifted.get(0).qualifiedName());
        assertEquals("my::M$class$model::Firm",   lifted.get(1).qualifiedName());
        assertEquals(List.of("""
                model::RawPerson.all()
                ->map({src|^model::Person(name = $src.name)})""", """
                model::RawFirm.all()
                ->map({src|^model::Firm(legalName = $src.legalName)})"""), written(parsed));
    }

    // ====================================================================
    // M3 — canonical binding table (surface -> canonical rewrite)
    // ====================================================================

    @Test
    @DisplayName("M3: legacy mapping rewrites to a canonical binding table; bindings point at the lifted FQNs")
    void legacyRewritesToCanonicalBindingTable() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::Firm   { legalName: String[1]; } "
                        + "Class model::RawPerson { name: String[1]; } "
                        + "Class model::RawFirm   { legalName: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person:    Pure { ~src model::RawPerson name: $src.name } "
                        + "   model::Firm:      Pure { ~src model::RawFirm   legalName: $src.legalName } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        var md = canonicalMapping(normalized, "my::M");

        assertEquals(2, md.classBindings().size(), "one binding per class mapping, in order");
        var personBinding = md.classBindings().get(0);
        assertEquals("model::Person", personBinding.classFqn());
        assertInstanceOf(com.legend.model.MappingDefinition.ClassBinding.Pure.class, personBinding);
        assertTrue(personBinding.root(), "leading * marks the binding root");
        assertEquals("my::M$class$model::Person", personBinding.functionFqn(),
                "binding references the lifted function by its exact FQN");

        var firmBinding = md.classBindings().get(1);
        assertEquals("model::Firm", firmBinding.classFqn());
        assertFalse(firmBinding.root(), "no * => not root");

        // The binding's functionFqn must resolve to an actually-lifted function
        // — binding and lifted function agree by construction.
        for (var b : md.classBindings()) {
            assertTrue(liftedFunctions(normalized).stream()
                            .anyMatch(f -> f.qualifiedName().equals(b.functionFqn())),
                    "every class binding points at a present lifted function: " + b.functionFqn());
        }
    }

    @Test
    @DisplayName("M3: no LegacyMappingDefinition survives into the NormalizedModel (§7.4 guard)")
    void noLegacyMappingSurvivesPhaseE() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::RawPerson { name: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Pure { ~src model::RawPerson name: $src.name } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        for (PackageableElement el : normalized.elements()) {
            assertFalse(el instanceof LegacyMappingDefinition,
                    "the legacy surface tree must not flow past Phase E — only the "
                  + "canonical binding table does (CLEAN_SHEET_INVERSION §1.5)");
        }
        // And the canonical form IS present.
        assertEquals(1, normalized.elements().stream()
                .filter(e -> e instanceof com.legend.model.MappingDefinition)
                .count(), "exactly the canonical MappingDefinition is carried forward");
    }

    @Test
    @DisplayName("M3: a single-hop association mapping produces an association binding")
    void associationBindingProduced() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Firm   { id: Integer[1]; } "
                        + "Class model::Person { firmId: Integer[1]; } "
                        + "Association model::Person_Firm { "
                        + "  firm: model::Firm[1]; person: model::Person[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_FIRM   (ID INTEGER) "
                        + "  Table T_PERSON (FIRM_ID INTEGER) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Firm: Relational { ~mainTable [db::DB] T_FIRM  id: T_FIRM.ID } "
                        + "  *model::Person: Relational { ~mainTable [db::DB] T_PERSON  firmId: T_PERSON.FIRM_ID } "
                        + "  model::Person_Firm: Relational { AssociationMapping ( "
                        + "    firm: [db::DB] @Person_Firm "
                        + "  ) } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        var md = canonicalMapping(normalized, "my::M");
        assertEquals(1, md.associationBindings().size());
        var ab = md.associationBindings().get(0);
        assertEquals("model::Person_Firm", ab.associationFqn());
        assertEquals("my::M$assoc$model::Person_Firm", ab.predicateFunctionFqn());
        assertTrue(liftedFunctions(normalized).stream()
                        .anyMatch(f -> f.qualifiedName().equals(ab.predicateFunctionFqn())),
                "association binding points at the lifted predicate function");
    }

    @Test
    @DisplayName("M4: a clean-sheet mapping passes through Phase E unchanged (no lift, no legacy)")
    void cleanSheetMappingPassesThroughNormalizeUnchanged() {
        // A function-form mapping parses straight to the canonical binding
        // table (Door 1); its realizing functions are user-authored, so the
        // normalizer lifts NOTHING and the binding table flows through verbatim.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "function acme::funcs::personMapping(): model::Person[*] "
                        + "  { model::Person.all() } "
                        + "\n###Mapping\nMapping acme::M ( "
                        + "  *model::Person: Pure { acme::funcs::personMapping } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);

        // No lifted (synthesized) mapping functions — the user wrote the body.
        assertTrue(liftedFunctions(normalized).isEmpty(),
                "clean-sheet mappings lift nothing; the function is user-authored");
        // The canonical binding table is carried forward, binding intact.
        var md = canonicalMapping(normalized, "acme::M");
        assertEquals(1, md.classBindings().size());
        assertEquals("model::Person", md.classBindings().get(0).classFqn());
        assertEquals("acme::funcs::personMapping",
                md.classBindings().get(0).functionFqn(),
                "binding still references the user function by FQN");
        // No legacy surface tree anywhere.
        for (PackageableElement el : normalized.elements()) {
            assertFalse(el instanceof LegacyMappingDefinition);
        }
    }

    @Test
    @DisplayName("M5: an inline class binding is lambda-lifted to a function; the binding becomes a Ref")
    void cleanSheetInlineClassBindingIsLifted() {
        // Door 3: the body is an inline pipeline (NOT a named function). Phase E
        // lambda-lifts it to <mapping>$class$<classFqn>(): Class[*] and rewrites
        // the binding to a function ref.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase acme::DB "
                        + "( Table T_PERSON (NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping acme::M ( "
                        + "  *model::Person: Relational { #>{acme::DB.T_PERSON}#"
                        + " -> map(r | ^model::Person(name ="
                        + " $r.NAME->meta::legend::lite::trustOne())) } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);

        // The inline body WAS lifted into exactly one function.
        List<FunctionDefinition> lifted = liftedFunctions(normalized);
        assertEquals(1, lifted.size(), "the inline body is lifted to one function");
        FunctionDefinition fn = lifted.get(0);
        assertEquals("acme::M$class$model::Person", fn.qualifiedName());
        assertTrue(fn.parameters().isEmpty(), "a class realizing fn is param-less");
        assertEquals("model::Person",
                ((TypeExpression.NameRef) fn.returnType()).name());
        assertEquals(Multiplicity.Concrete.ZERO_MANY, fn.returnMultiplicity(),
                "returns Class[*]");
        assertEquals(SynthHat.CLASS, fn.synthesizedFrom().hat());

        // The binding now points at the lifted function (no Inline survives).
        var md = canonicalMapping(normalized, "acme::M");
        var b = md.classBindings().get(0);
        assertEquals("acme::M$class$model::Person", b.functionFqn(),
                "no inline realization survives Phase E — the compiled"
                        + " binding carries the lifted function's FQN");
    }

    @Test
    @DisplayName("M5: an inline association lambda lifts to a 2-param Boolean predicate typed from the ends")
    void cleanSheetInlineAssociationIsLifted() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firmId: Integer[1]; } "
                        + "Class model::Firm { id: Integer[1]; } "
                        + "Association model::Person_Firm { "
                        + "  firm: model::Firm[1]; person: model::Person[1]; } "
                        + "\n###Mapping\nMapping acme::M ( "
                        + "  model::Person_Firm: AssociationMapping { {p, f | $p.firmId == $f.id} } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);

        FunctionDefinition fn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().equals("acme::M$assoc$model::Person_Firm"))
                .findFirst().orElseThrow();
        assertEquals(2, fn.parameters().size(), "predicate takes (source, target)");
        // Param names come from the user's lambda; types from the association ends.
        assertEquals("p", fn.parameters().get(0).name());
        assertEquals("model::Firm",
                ((TypeExpression.NameRef) fn.parameters().get(0).type()).name(),
                "param type from association end1 (Firm)");
        assertEquals("f", fn.parameters().get(1).name());
        assertEquals("model::Person",
                ((TypeExpression.NameRef) fn.parameters().get(1).type()).name(),
                "param type from association end2 (Person)");
        assertEquals("meta::pure::metamodel::type::Boolean", ((TypeExpression.NameRef) fn.returnType()).name());
        assertEquals(SynthHat.ASSOC, fn.synthesizedFrom().hat());

        var md = canonicalMapping(normalized, "acme::M");
        assertEquals("acme::M$assoc$model::Person_Firm",
                md.associationBindings().get(0).predicateFunctionFqn());
    }

    @Test
    @DisplayName("M5: inline works for Pure (M2M) bindings too — same lift, kind-agnostic")
    void cleanSheetInlinePureBindingIsLifted() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::RawPerson { name: String[1]; } "
                        + "\n###Mapping\nMapping acme::M ( "
                        + "  *model::Person: Pure { model::RawPerson.all() } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);
        assertEquals("acme::M$class$model::Person", fn.qualifiedName());
        assertEquals(Multiplicity.Concrete.ZERO_MANY, fn.returnMultiplicity());
        // The kind tag stays PURE on the binding; the lift didn't inspect it.
        var b = canonicalMapping(normalized, "acme::M").classBindings().get(0);
        assertInstanceOf(MappingDefinition.ClassBinding.Pure.class, b);
        assertEquals("acme::M$class$model::Person", b.functionFqn());
    }

    @Test
    @DisplayName("M5: §7.4 guard — no inline realization survives a NormalizedModel")
    void noInlineRealizationSurvivesPhaseE() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase acme::DB "
                        + "( Table T_PERSON (NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping acme::M ( "
                        + "  *model::Person: Relational { #>{acme::DB.T_PERSON}#"
                        + " -> map(r | ^model::Person(name ="
                        + " $r.NAME->meta::legend::lite::trustOne())) } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        // §7.4 is now a TYPE guarantee: compiled bindings carry function
        // FQNs only (no Realization union exists post-E). Assert the FQNs
        // resolve to lifted/user functions.
        for (PackageableElement el : normalized.elements()) {
            if (el instanceof MappingDefinition cmd) {
                for (var b : cmd.classBindings()) {
                    assertFalse(b.functionFqn().isEmpty(),
                            "class binding carries a function FQN post-E");
                }
                for (var b : cmd.associationBindings()) {
                    assertFalse(b.predicateFunctionFqn().isEmpty(),
                            "association binding carries a predicate FQN post-E");
                }
            }
        }
    }

    // ====================================================================
    // M2M
    // ====================================================================

    @Test
    @DisplayName("m2mSimpleBindings_producesGetAllThenMap")
    void m2mSimpleBindings_producesGetAllThenMap() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { fullName: String[1]; age: Integer[1]; } "
                        + "Class model::RawPerson { firstName: String[1]; lastName: String[1]; age: Integer[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Pure { "
                        + "    ~src model::RawPerson "
                        + "    fullName: $src.firstName + ' ' + $src.lastName, "
                        + "    age: $src.age "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        // FQN: my::M$Person
        assertEquals("my::M$class$model::Person", fn.qualifiedName());

        // Return type: model::Person [*]
        assertEquals(new TypeExpression.NameRef("model::Person"), fn.returnType());
        assertEquals(Multiplicity.Concrete.ZERO_MANY, fn.returnMultiplicity());

        assertWritten(parsed, fn, """
                model::RawPerson.all()
                ->map({src|^model::Person(fullName = plus([$src.firstName, ' ', $src.lastName]), age = $src.age)})""");
    }

    // ====================================================================
    // Relational
    // ====================================================================

    @Test
    @DisplayName("simpleColumnsPM_producesTableRefThenMap")
    void simpleColumnsPM_producesTableRefThenMap() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firstName: String[1]; lastName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (FIRST VARCHAR(50), LAST VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firstName: T_PERSON.FIRST, "
                        + "    lastName:  T_PERSON.LAST "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        // FQN + return type
        assertEquals("my::M$class$model::Person", fn.qualifiedName());
        assertEquals(new TypeExpression.NameRef("model::Person"), fn.returnType());
        assertEquals(Multiplicity.Concrete.ZERO_MANY, fn.returnMultiplicity());

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->map({row|^model::Person(firstName = trustOne($row.FIRST), lastName = trustOne($row.LAST))})""");
    }

    // ====================================================================
    // FQN / return-type convention
    // ====================================================================

    @Test
    @DisplayName("synthFunctionFqnFollowsConvention")
    void synthFunctionFqnFollowsConvention() {
        // Class FQN model::Person + mapping FQN pkg::M::PersonMap should
        // produce lifted fn pkg::M::PersonMap$class$model::Person: the full
        // mapping FQN, the $class$ hat segment, and the FULL class FQN (not
        // its simple name — the encoding is injective so distinct classes
        // never collide; docs/CLEAN_SHEET_INVERSION.md §3, SynthFqn.mappingClass).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::RawPerson { name: String[1]; } "
                        + "\n###Mapping\nMapping pkg::M::PersonMap ( "
                        + "  *model::Person: Pure { "
                        + "    ~src model::RawPerson "
                        + "    name: $src.name "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);
        assertEquals("pkg::M::PersonMap$class$model::Person", fn.qualifiedName(),
                "lifted FQN is <mapping>$class$<full classFqn>");
        assertEquals(SynthHat.CLASS, fn.synthesizedFrom().hat());
        // The hat enum is the SINGLE source of truth for both the provenance
        // tag and the FQN segment — they cannot drift. Pin it: the FQN's middle
        // segment IS hat.segment().
        assertTrue(fn.qualifiedName().contains(
                        "$" + fn.synthesizedFrom().hat().segment() + "$"),
                "the lifted FQN's $-segment must equal the provenance hat's segment() "
                        + "(one source of truth — SynthHat)");
    }

    // ====================================================================
    // Increment 2 - M2M filter
    // ====================================================================

    @Test
    @DisplayName("m2mWithFilter_wrapsGetAllWithFilter")
    void m2mWithFilter_wrapsGetAllWithFilter() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::ActivePerson { name: String[1]; } "
                        + "Class model::RawPerson { name: String[1]; isActive: Boolean[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::ActivePerson: Pure { "
                        + "    ~src model::RawPerson "
                        + "    ~filter $src.isActive == true "
                        + "    name: $src.name "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                model::RawPerson.all()
                ->filter({src|equal($src.isActive, true)})
                ->map({src|^model::ActivePerson(name = $src.name)})""");
    }

    // ====================================================================
    // Increment 2 - Relational Direct filter
    // ====================================================================

    @Test
    @DisplayName("relationalDirectFilter_wrapsTableRefWithFilter")
    void relationalDirectFilter_wrapsTableRefWithFilter() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), IS_ACTIVE BIT) "
                        + "  Filter ActiveOnly( T_PERSON.IS_ACTIVE = 1 ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~filter [db::DB] ActiveOnly "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->filter({row|equal(trustOne($row.IS_ACTIVE), 1)})
                ->map({row|^model::Person(name = trustOne($row.NAME))})""");
    }

    @Test
    void relationalFilter_unknownDatabaseThrows() {
        // ~filter [other::DB] ActiveOnly  - the cross-db filter pointer
        // references a database that isn't in the model. Phase E should
        // throw clearly.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~filter [other::DB] MissingFilter "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME "
                        + "  } "
                        + ")");
        String exMsg = poisonReasons(parsed);
        assertTrue(exMsg.contains("other::DB"),
                () -> "Expected unknown-db error to name the missing db; got: " + exMsg);
    }

    @Test
    void relationalFilter_unknownFilterNameThrows() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~filter [db::DB] NonexistentFilter "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME "
                        + "  } "
                        + ")");
        String exMsg = poisonReasons(parsed);
        assertTrue(exMsg.contains("NonexistentFilter"),
                () -> "Expected missing-filter error to name the filter; got: " + exMsg);
    }

    // ====================================================================
    // Increment 2 - Class-typed M2M materialization
    // ====================================================================

    @Test
    @DisplayName("m2mClassTypedBinding_emitsNewInstanceCast")
    void m2mClassTypedBinding_emitsNewInstanceCast() {
        // Post-rewrite (R3): a class-typed M2M binding does NOT inline
        // the sibling mapping's body with `map(d | ^Inner(...))`. Instead
        // it emits `^DeptInfo($src.department)` — a positional
        // {@link NewInstanceCast} carrying the FQN of the target class.
        // Sibling materialization is owned by DeptInfo's own synth fn;
        // the lowerer dispatches by FQN. This decouples M2M-class binding
        // emission from the sibling's shape and removes a recursion path.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::DeptInfo { name: String[1]; location: String[1]; } "
                        + "Class model::Department { name: String[1]; location: String[1]; } "
                        + "Class model::Employee { firstName: String[1]; department: model::Department[*]; } "
                        + "Class model::StaffWithDept { fullName: String[1]; department: model::DeptInfo[*]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::StaffWithDept: Pure { "
                        + "    ~src model::Employee "
                        + "    fullName: $src.firstName, "
                        + "    department: $src.department "
                        + "  } "
                        + "  model::DeptInfo: Pure { "
                        + "    ~src model::Department "
                        + "    name: $src.name, "
                        + "    location: $src.location "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);

        // Find the StaffWithDept synth fn (not DeptInfo's).
        FunctionDefinition swdFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::StaffWithDept"))
                .findFirst().orElseThrow();

        assertWritten(parsed, swdFn, """
                model::Employee.all()
                ->map({src|^model::StaffWithDept(fullName = $src.firstName, \
                department = ^model::DeptInfo($src.department))})""");
    }

    @Test
    void m2mClassTypedBinding_unmappedTargetOfAnotherTypeIsRefusedWhereTyped() {
        // department: $src.department -- target type model::DeptInfo, NO ClassMapping for DeptInfo anywhere, and the
        // value a model::Department. Until the normalizer on demand's 2026-12-18 the record refused every class-typed
        // binding to a class no set maps ("targets unmapped class"), a passthrough of the property's own class
        // included, which legend-engine compiles. Since then the value passes as written and its type is checked where
        // the set's code is typed: this one, of another class, is refused there, in the typer's words; nothing is
        // poisoned when the model is built
        String text = "Class model::DeptInfo { name: String[1]; } "
                + "Class model::Department { name: String[1]; } "
                + "Class model::Employee { department: model::Department[*]; } "
                + "Class model::StaffWithDept { department: model::DeptInfo[*]; } "
                + "\n###Mapping\nMapping my::M ( "
                + "  *model::StaffWithDept: Pure { "
                + "    ~src model::Employee "
                + "    department: $src.department "
                + "  } "
                + ")";
        assertEquals("", poisonReasons(com.legend.testing.Own.model(text)));
        java.util.List<String> failures = com.legend.Compiler.compileErrors(text);
        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).contains(
                "property 'department' of 'model::StaffWithDept': expected model::DeptInfo, got model::Department"),
                failures.toString());
    }

    @Test
    void m2mClassTypedBinding_mutualReferenceLowersToCasts() {
        // Two M2M classes whose class-typed bindings reference each other:
        //   A.b: $src.b  (b: model::B[1])
        //   B.a: $src.a  (a: model::A[1])
        // Post-R3, neither side recursively materializes the other; both
        // emit `^B($src.b)` / `^A($src.a)` (NewInstanceCast). Dispatch is
        // by FQN at lower time, so structural mutual reference no longer
        // recurses through synth and no cycle exception is thrown.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::A { b: model::B[1]; } "
                        + "Class model::B { a: model::A[1]; } "
                        + "Class model::SrcA { b: model::SrcB[1]; } "
                        + "Class model::SrcB { a: model::SrcA[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::A: Pure { ~src model::SrcA b: $src.b } "
                        + "  *model::B: Pure { ~src model::SrcB a: $src.a } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        List<FunctionDefinition> lifted = liftedFunctions(normalized);
        assertEquals(2, lifted.size(),
                "Both A and B get their own synth fn; mutual reference does not recurse");

        assertEquals(List.of("""
                model::SrcA.all()
                ->map({src|^model::A(b = ^model::B($src.b))})""", """
                model::SrcB.all()
                ->map({src|^model::B(a = ^model::A($src.a))})"""), written(parsed));
    }

    @Test
    void m2mFunctionCallBody_passesThroughVerbatim() {
        // A non-trivial expression body (function call) must be preserved
        // referentially in the KeyExpression value -- the normalizer must
        // not rebuild parsed M2M ValueSpecs for primitive bindings.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { fullName: String[1]; } "
                        + "Class model::RawPerson { firstName: String[1]; lastName: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Pure { "
                        + "    ~src model::RawPerson "
                        + "    fullName: $src.firstName + ' ' + $src.lastName "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);
        var pcm = (com.legend.model.ClassMapping.Pure)
                firstMapping(parsed).classMappings().get(0);
        var pb = pcm.propertyBindings().get(0);

        assertWritten(parsed, fn, """
                model::RawPerson.all()
                ->map({src|^model::Person(fullName = plus([$src.firstName, ' ', $src.lastName]))})""");
    }

    // ====================================================================
    // Increment 3 - Relational join associate chains (multi-hop)
    // ====================================================================

    @Test
    @DisplayName("singleHopJoinTerminalColumn_emitsOneJoin")
    void singleHopJoinTerminalColumn_emitsOneJoin() {
        // Post-R3: chain prelude emits per-hop `join(~alias: tableRef, {s,t|...})`,
        // not the old `associate(...)` form. A single-hop JoinTerminalColumn
        // PM yields one `join` between the main `tableReference` and the
        // terminal `map` lambda.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firmName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmName: [db::DB] @Person_Firm | T_FIRM.LEGAL_NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::Person(firmName = trustOne($row.Person_Firm.LEGAL_NAME))})""");
    }

    @Test
    @DisplayName("multiHopJoinTerminalColumn_emitsJoinPerHopWithChainedSourcePaths")
    void multiHopJoinTerminalColumn_emitsJoinPerHopWithChainedSourcePaths() {
        // 2-hop: orgName: @Person_Firm > @Firm_Org | T_ORG.NAME
        // After hop 1, $s sees T_PERSON cols at top and Person_Firm as a
        // sub-row for T_FIRM. So hop 2's condition T_FIRM.ORG_ID = T_ORG.ID
        // becomes $s.Person_Firm.ORG_ID == $t.ID.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { orgName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, ORG_ID INTEGER) "
                        + "  Table T_ORG    (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Org   ( T_FIRM.ORG_ID   = T_ORG.ID  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    orgName: [db::DB] @Person_Firm > @Firm_Org | T_ORG.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->join(Person_Firm__Firm_Org: #>{db::DB.T_ORG}#, {s, t|equal($s.Person_Firm.ORG_ID, $t.ID)})
                ->map({row|^model::Person(orgName = trustOne($row.Person_Firm__Firm_Org.NAME))})""");
    }

    @Test
    @DisplayName("selfJoinViaTargetColumnRef_targetTableEqualsSourceTable")
    void selfJoinViaTargetColumnRef_targetTableEqualsSourceTable() {
        // Person joined to Person via MANAGER_ID using {target} marker.
        // The condition T_PERSON.MGR_ID = {target}.ID is a self-join.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { managerId: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, MGR_ID INTEGER) "
                        + "  Join Person_Manager( T_PERSON.MGR_ID = {target}.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    managerId: [db::DB] @Person_Manager | T_PERSON.ID "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Manager: #>{db::DB.T_PERSON}#, {s, t|equal($s.MGR_ID, $t.ID)})
                ->map({row|^model::Person(managerId = trustOne($row.Person_Manager.ID))})""");
    }

    // ====================================================================
    // Increment 4 - Class-typed Relational Join PM materialization
    // ====================================================================

    @Test
    @DisplayName("relationalJoinPM_classTyped_mapped_emitsLegacyNavigateStep")
    void relationalJoinPM_classTyped_mapped_emitsLegacyNavigateStep() {
        // Person.firm (class-typed model::Firm[1]) with Firm MAPPED:
        // emits a pipeline `legacyNavigate(~firm: getAll(Firm), {s,t | <cond>})`
        // step (symmetric to clean-sheet navigate, doc §5.4.3). The
        // physical-column join condition lives verbatim in the lambda.
        // The terminal map reads $row.firm — no +propFk lift, no
        // top-level legacyAssociate.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Firm   { legalName: String[1]; revenue: Integer[1]; } "
                        + "Class model::Person { name: String[1]; firm: model::Firm[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, NAME VARCHAR(50), FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50), REVENUE INTEGER) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    firm: [db::DB] @Person_Firm "
                        + "  } "
                        + "  model::Firm: Relational { "
                        + "    ~mainTable [db::DB] T_FIRM "
                        + "    legalName: T_FIRM.LEGAL_NAME, "
                        + "    revenue:   T_FIRM.REVENUE "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);

        // Find the Person synth fn (not Firm's).
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->navigate(firm: model::Firm.all(), {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::Person(name = trustOne($row.NAME), firm = trustOne($row.firm))})""");
    }

    // [DELETED 2026-05-17] Five tests asserting throws on inner-mapping
    // mismatches (missing sibling, mainTable mismatch, M2M sibling, inner
    // Join PM, inner filter). The redesign no longer walks sibling
    // mappings for class-typed Join PMs — Firm's own synth function owns
    // Firm-shaped construction. None of these conditions throw any more.
    // See progress.txt "MappingNormalizer Phase-E Inc 4 redesign".

    // ====================================================================
    // Increment 4 - Embedded PMs (inline sub-properties read from main table)
    // ====================================================================

    @Test
    @DisplayName("embeddedPM_materializesInnerClassFromOuterTableScope")
    void embeddedPM_materializesInnerClassFromOuterTableScope() {
        // firm ( legalName: T_PERSON.FIRM_NAME, employeeCount: T_PERSON.FIRM_COUNT )
        // produces:
        // firm = ^model::Firm(
        //   legalName     = $row.FIRM_NAME,
        //   employeeCount = $row.FIRM_COUNT)
        // Sub-PMs read from OUTER mainTable (no associate emitted).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Firm   { legalName: String[1]; employeeCount: Integer[1]; } "
                        + "Class model::Person { name: String[1]; firm: model::Firm[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), FIRM_NAME VARCHAR(50), FIRM_COUNT INTEGER) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    firm ( "
                        + "      legalName:     T_PERSON.FIRM_NAME, "
                        + "      employeeCount: T_PERSON.FIRM_COUNT "
                        + "    ) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->map({row|^model::Person(name = trustOne($row.NAME), \
                firm = ^model::Firm(legalName = trustOne($row.FIRM_NAME), \
                employeeCount = trustOne($row.FIRM_COUNT)))})""");
    }

    @Test
    void embeddedPM_innerJoinSubPM_throws() {
        // firm ( legalName: T_PERSON.FIRM_NAME, owner: @Person_Other )
        // The Embedded contains a Join PM sub-PM, which would need a
        // hoisted associate -- not yet supported in value-position embeds.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Other  { name: String[1]; } "
                        + "Class model::Firm   { legalName: String[1]; owner: model::Other[1]; } "
                        + "Class model::Person { firm: model::Firm[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (FIRM_NAME VARCHAR(50), OTHER_ID INTEGER) "
                        + "  Table T_OTHER  (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Other( T_PERSON.OTHER_ID = T_OTHER.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firm ( "
                        + "      legalName: T_PERSON.FIRM_NAME, "
                        + "      owner: [db::DB] @Person_Other "
                        + "    ) "
                        + "  } "
                        + ")");
        String exMsg = unsupported(parsed);
        assertTrue(exMsg.contains("Embedded sub-PM"),
                () -> "Expected nested-Join-in-Embedded error; got: " + exMsg);
    }

    @Test
    @DisplayName("inlineEmbeddedPM_splicesSiblingMappingsPMs")
    void inlineEmbeddedPM_splicesSiblingMappingsPMs() {
        // broker() Inline[broker_set]   - splice Broker[broker_set]'s PMs
        // as if they were sub-PMs of an Embedded named "broker".
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Broker { name: String[1]; license: String[1]; } "
                        + "Class model::Person { broker: model::Broker[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (BROKER_NAME VARCHAR(50), BROKER_LICENSE VARCHAR(50)) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    broker() Inline[broker_set] "
                        + "  } "
                        + "  model::Broker[broker_set]: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name:    T_PERSON.BROKER_NAME, "
                        + "    license: T_PERSON.BROKER_LICENSE "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->map({row|^model::Person(broker = ^model::Broker(name = trustOne($row.BROKER_NAME), \
                license = trustOne($row.BROKER_LICENSE)))})""");
    }

    @Test
    void inlineEmbeddedPM_unknownSetId_throws() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Broker { name: String[1]; } "
                        + "Class model::Person { broker: model::Broker[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    broker() Inline[no_such_set] "
                        + "  } "
                        + ")");
        String exMsg = poisonReasons(parsed);
        assertTrue(exMsg.contains("no_such_set"),
                () -> "Expected unknown-setId error; got: " + exMsg);
    }

    // ====================================================================
    // Increment 4 - JoinMediated filter
    // ====================================================================

    @Test
    @DisplayName("joinMediatedFilter_sharesJoinAliasWithPMs")
    void joinMediatedFilter_sharesJoinAliasWithPMs() {
        // Position 2: a JoinMediated filter's chain is named by the join
        // name (Person_Firm), the SAME alias a PM using @Person_Firm
        // would emit. The chain join is shared. No reserved __filter
        // prefix.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, IS_ACTIVE BIT) "
                        + "  Filter ActiveFirms( T_FIRM.IS_ACTIVE = 1 ) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~filter [db::DB] @Person_Firm | [db::DB] ActiveFirms "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->filter({row|equal(trustOne($row.Person_Firm.IS_ACTIVE), 1)})
                ->map({row|^model::Person(name = trustOne($row.NAME))})""");
    }

    // ====================================================================
    // Increment 4 - distinct, EnumeratedColumn, LocalProperty, OtherwiseEmbedded
    // ====================================================================

    @Test
    @DisplayName("distinct_appendsDistinctBeforeMap")
    void distinct_appendsDistinctBeforeMap() {
        // ~distinct deduplicates the joined rowset BEFORE materialization,
        // not the class collection AFTER. Pipeline: tableRef -> distinct -> map.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~distinct "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->select([NAME])
                ->distinct([NAME])
                ->map({row|^model::Person(name = trustOne($row.NAME))})""");
    }

    @Test
    @DisplayName("P0-4: ~distinct over join reads only dedups by the slots, never the raw row")
    void distinctOverJoinReadsOnlyDedupsBySlots() {
        // audit 2026-09-15 P0-4 (proven by probe): both properties are
        // join-terminal reads; the old third branch emitted distinct(<row>)
        // over the physical row, whose unique ID made the dedup a no-op.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::P { firmName: String[1]; firmCity: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table PT (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER) "
                        + "  Table FT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50), CITY VARCHAR(50)) "
                        + "  Join P_F (PT.FIRM_ID = FT.ID) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::P: Relational { "
                        + "    ~distinct "
                        + "    ~mainTable [db::DB] PT "
                        + "    firmName: [db::DB] @P_F | FT.NAME, "
                        + "    firmCity: [db::DB] @P_F | FT.CITY "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.PT}#
                ->join(P_F: #>{db::DB.FT}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->distinct([FIRM_ID, P_F])
                ->map({row|^model::P(firmName = trustOne($row.P_F.NAME), firmCity = trustOne($row.P_F.CITY))})""");
    }

    @Test
    @DisplayName("P0-4: ~distinct over an embedded block dedups by the block's main-table columns")
    void distinctOverEmbeddedBlockDedupsByItsColumns() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Addr { city: String[1]; } "
                        + "Class model::P { name: String[1]; addr: model::Addr[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table PT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50), CITY VARCHAR(50)) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::P: Relational { "
                        + "    ~distinct "
                        + "    ~mainTable [db::DB] PT "
                        + "    name: PT.NAME, "
                        + "    addr ( city: PT.CITY ) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.PT}#
                ->select([NAME, CITY])
                ->distinct([NAME, CITY])
                ->map({row|^model::P(name = trustOne($row.NAME), addr = ^model::Addr(city = trustOne($row.CITY)))})""");
    }

    @Test
    @DisplayName("P0-6 adjudicated: a hop declared (INNER) is ISOLATED by the engine — the parent row shape is LEFT")
    void innerHopIsIsolatedNeverAParentFilter() {
        // Audit 2026-09-15 P0-6 claimed a per-hop (INNER) "keeps parent rows
        // the engine drops". Measured against the engine's own fixtures
        // (testInnerJoinIsolationAtRoot / AtChild, testChainedInnerJoinsMerge,
        // the sqlQueryMerging family): the engine isolates a property
        // mapping's chain in the property's own subquery, so an INNER hop
        // never drops the parent — a LEFT+filter realization LOST 22 DuckDB
        // rows (docs/GATES.md, audit fix A4). The pipeline is therefore the
        // SAME with and without the annotation, on purpose.
        String shared =
                "Class model::P { orgName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table PT (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER) "
                        + "  Table FT (ID INTEGER PRIMARY KEY, ORG_ID INTEGER) "
                        + "  Table OT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + "  Join P_F (PT.FIRM_ID = FT.ID) "
                        + "  Join F_O (FT.ORG_ID = OT.ID) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::P: Relational { "
                        + "    ~mainTable [db::DB] PT "
                        + "    orgName: [db::DB] @P_F > JOINTYPE @F_O | OT.NAME "
                        + "  } "
                        + ")";
        assertEquals(written(com.legend.testing.Own.model(shared.replace("JOINTYPE ", ""))),
                written(com.legend.testing.Own.model(shared.replace("JOINTYPE", "(INNER)"))),
                "an (INNER) hop is isolated in the property's own subquery: no parent-row filter");
    }

    @Test
    @DisplayName("P0-6 adjudicated: a class-typed hop declared (INNER) is the ordinary by-demand navigate")
    void innerClassTypedHopStaysByDemand() {
        // 38 corpus PMs carry this shape (`employees: (INNER) @Firm_Person`)
        // and are EXACT under the by-demand navigate: the engine's isolation
        // of the property's join keeps the parent row.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::P { name: String[1]; org: model::O[1]; } "
                        + "Class model::O { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table PT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50), FIRM_ID INTEGER) "
                        + "  Table FT (ID INTEGER PRIMARY KEY, ORG_ID INTEGER) "
                        + "  Table OT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + "  Join P_F (PT.FIRM_ID = FT.ID) "
                        + "  Join F_O (FT.ORG_ID = OT.ID) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::P: Relational { ~mainTable [db::DB] PT name: PT.NAME, "
                        + "    org: [db::DB] @P_F > (INNER) @F_O } "
                        + "  *model::O: Relational { ~mainTable [db::DB] OT name: OT.NAME } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        assertTrue(poisonsOf(normalized).isEmpty(), () -> "no poison: " + poisonsOf(normalized));
        FunctionDefinition fn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::P")).findFirst().orElseThrow();

        assertWritten(parsed, fn, """
                #>{db::DB.PT}#
                ->join(P_F: #>{db::DB.FT}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->navigate(org: model::O.all(), {s, t|equal($s.P_F.ORG_ID, $t.ID)})
                ->map({row|^model::P(name = trustOne($row.NAME), org = trustOne($row.org))})""");
    }

    @Test
    @DisplayName("P0-7: a class-typed property never dedups onto a physical slot of the same name")
    void classHopMintsPastAPhysicalSlotOfTheSameName() {
        // audit 2026-09-15 P0-7: the join-terminal chain `@firm` claims the
        // physical slot "firm"; the class-typed property `firm` used to take
        // the dedup `continue` (no navigate) and the constructor bound the
        // physical sub-row where a Firm instance belongs.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::P { firmName: String[1]; firm: model::F[1]; } "
                        + "Class model::F { legalName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table PT (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER) "
                        + "  Table FT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + "  Join firm (PT.FIRM_ID = FT.ID) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::P: Relational { ~mainTable [db::DB] PT "
                        + "    firmName: [db::DB] @firm | FT.NAME, "
                        + "    firm: [db::DB] @firm } "
                        + "  *model::F: Relational { ~mainTable [db::DB] FT legalName: FT.NAME } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = normalized.elements().stream()
                .filter(e -> e instanceof FunctionDefinition f
                        && f.qualifiedName().equals("my::M$class$model::P"))
                .map(FunctionDefinition.class::cast).findFirst().orElseThrow();

        assertWritten(parsed, fn, """
                #>{db::DB.PT}#
                ->join(firm: #>{db::DB.FT}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->navigate(firm_: model::F.all(), {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::P(firmName = trustOne($row.firm.NAME), firm = trustOne($row.firm_))})""");
    }

    @Test
    @DisplayName("P0-3: a self-referential M2M class-typed property is legal — no false cycle")
    void selfReferentialM2mPropertyCompiles() {
        // audit 2026-09-15 P0-3: the old guard added the OWNING class to its
        // stack and the value never recursed, so `Person.manager: Person`
        // was rejected as a cycle and failed a STRICT build.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; manager: model::Person[0..1]; } "
                        + "Class model::Src { name: String[1]; manager: model::Src[0..1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Pure { ~src model::Src name: $src.name, manager: $src.manager } "
                        + ")");
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> normalizeStrict(parsed));
        assertTrue(poisonsOf(normalizeViaPipeline(parsed)).isEmpty());
    }

    @Test
    @DisplayName("P0-3: a cyclic Inline embedded splice is loud, never a StackOverflowError")
    void cyclicInlineEmbeddedIsLoud() {
        // set a splices set b which splices set a: the old class-keyed
        // guard was handed a fresh set by every caller and never fired.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::A { name: String[1]; b: model::B[1]; } "
                        + "Class model::B { name: String[1]; a: model::A[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T (A_NAME VARCHAR(50), B_NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  model::A[a]: Relational { ~mainTable [db::DB] T name: T.A_NAME, b() Inline[b] } "
                        + "  model::B[b]: Relational { ~mainTable [db::DB] T name: T.B_NAME, a() Inline[a] } "
                        + ")");
        com.legend.error.ModelException ex = org.junit.jupiter.api.Assertions.assertThrows(
                com.legend.error.ModelException.class, () -> normalizeStrict(parsed));
        assertTrue(ex.getMessage().contains("Cycle materializing Inline embedded set"),
                () -> "Expected the inline cycle to be named; got: " + ex.getMessage());
        // a MODULE build walls the mapping in the pre-pass (the route
        // collector meets the cycle first) with the reason recorded
        java.util.Map<String, String> walls = new java.util.LinkedHashMap<>();
        MappingNormalizer.normalize(parsed, ModelBuilder.from(
                new com.legend.model.ParsedModel(parsed.elements(), parsed.imports())), walls);
        String walled = String.join(" ;; ", walls.values());
        assertTrue(walled.contains("Cycle materializing Inline embedded set"),
                () -> "Expected the module build to wall the mapping with the cycle; got: " + walled);
    }

    @Test
    @DisplayName("enumeratedColumn_inlinesEnumerationMappingAsIfChain")
    void enumeratedColumn_inlinesEnumerationMappingAsIfChain() {
        // Position 2 redesign: EnumeratedColumn is inline-expanded to a
        // nested if/equal chain reading $row.<COL> with each source value
        // tested in turn. No 'enumValue' native; the lookup is structural.
        // Shape for two-value enum with one source per value:
        //   if(equal($row.STATUS, 'A'), {| app::Status.Active},
        //   if(equal($row.STATUS, 'I'), {| app::Status.Inactive},
        //   {| []}))
        ParsedModel parsed = com.legend.testing.Own.model(
                "Enum app::Status { Active, Inactive } "
                        + "Class model::Person { status: app::Status[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (STATUS VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    status: EnumerationMapping StatusMapping : T_PERSON.STATUS "
                        + "  } "
                        + "  app::Status: EnumerationMapping StatusMapping { "
                        + "    Active:   'A', "
                        + "    Inactive: 'I' "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->map({row|^model::Person(status = trustOne(if(equal($row.STATUS, 'A'), app::Status.Active, \
                if(equal($row.STATUS, 'I'), app::Status.Inactive, []))))})""");
    }

    @Test
    @DisplayName("localProperty_wrappingColumn_behavesLikeColumn")
    void localProperty_wrappingColumn_behavesLikeColumn() {
        // +localTag: String[1]: T_PERSON.TAG produces the same value
        // expression as a Column PM (just with a different name + declared
        // type, which is parser-level metadata).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (NAME VARCHAR(50), EXTRA VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    +localTag: String[1]: T_PERSON.EXTRA "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->map({row|^model::Person(name = trustOne($row.NAME), localTag = $row.EXTRA)})""");
    }

    @Test
    @DisplayName("localProperty_wrappingExpression_behavesLikeExpression")
    void localProperty_wrappingExpression_behavesLikeExpression() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (NAME VARCHAR(50), A VARCHAR(50), B VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    +computed: String[1]: concat(T_PERSON.A, ' ', T_PERSON.B) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->map({row|^model::Person(name = trustOne($row.NAME), \
                computed = plus([trustOne($row.A->cast(@String)), trustOne(' '->cast(@String)), \
                trustOne($row.B->cast(@String))]))})""");
    }

    // ====================================================================
    // R4.5 — OtherwiseEmbedded co-named-slot dispatch-merge
    //
    // Inline-cached sub-properties live on the parent's row (partial
    // ^Inner constructor field co-named with the slot). The fallback's
    // FK lifts to a +<prop>Fk +local and a top-level legacyAssociate
    // naming the SAME property slot. The lowerer treats the co-named
    // contributions as dispatch-merge (D3 / R4.5).
    // ====================================================================

    @Test
    @DisplayName("otherwiseEmbedded_inlineAndJoinedProperties (R4.5 main case)")
    void otherwiseEmbedded_inlineAndJoinedProperties() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Firm   { legalName: String[1]; } "
                        + "Class model::Person { name: String[1]; firm: model::Firm[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), FIRM_ID INTEGER, FIRM_NAME VARCHAR(50)) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Firm[firm_set1]: Relational { "
                        + "    ~mainTable [db::DB] T_FIRM "
                        + "    legalName: T_FIRM.LEGAL_NAME "
                        + "  } "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    firm ( "
                        + "      legalName: T_PERSON.FIRM_NAME "
                        + "    ) Otherwise ([firm_set1]: [db::DB] @Person_Firm) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->navigate(firm: model::Firm.all(), {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::Person(name = trustOne($row.NAME), \
                firm = otherwise(^model::Firm(legalName = trustOne($row.FIRM_NAME)), $row.firm))})""");
    }

    @Test
    @DisplayName("otherwiseEmbedded_unmappedTargetClassThrows (R4.5)")
    void otherwiseEmbedded_unmappedTargetClassThrows() {
        // model::Firm is referenced by the OE PM but is NOT itself mapped
        // in this LegacyMappingDefinition. Lifting the fallback to a class-level
        // association requires Firm to have a class mapping (so Firm.all()
        // can be resolved).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Firm   { legalName: String[1]; } "
                        + "Class model::Person { name: String[1]; firm: model::Firm[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), FIRM_ID INTEGER, FIRM_NAME VARCHAR(50)) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    firm ( "
                        + "      legalName: T_PERSON.FIRM_NAME "
                        + "    ) Otherwise ([firm_set1]: [db::DB] @Person_Firm) "
                        + "  } "
                        + ")");
        String reason = unsupported(parsed);
        assertTrue(reason.contains("model::Firm"),
                () -> "Expected the line's gap naming the unmapped target class; got: " + reason);
    }

    @Test
    @DisplayName("otherwiseEmbedded_multiHopFallbackSupported (R4.5)")
    void otherwiseEmbedded_multiHopFallbackSupported() {
        // Multi-hop OE fallback chains are supported by the unified
        // emitJoinChain path: the intermediate hop is emitted as a clean
        // join() step and the final hop as a legacyNavigate(~firm). The
        // terminal map composes otherwise(^Firm(<inline>), $row.firm).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Org    { name: String[1]; } "
                        + "Class model::Firm   { org: model::Org[1]; legalName: String[1]; } "
                        + "Class model::Person { name: String[1]; firm: model::Firm[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), FIRM_ID INTEGER, FIRM_NAME VARCHAR(50)) "
                        + "  Table T_FIRM   (ID INTEGER, ORG_ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Table T_ORG    (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Org  ( T_FIRM.ORG_ID = T_ORG.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Firm[firm_set1]: Relational { "
                        + "    ~mainTable [db::DB] T_FIRM "
                        + "    legalName: T_FIRM.LEGAL_NAME "
                        + "  } "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    firm ( "
                        + "      legalName: T_PERSON.FIRM_NAME "
                        + "    ) Otherwise ([firm_set1]: [db::DB] @Person_Firm > @Firm_Org) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->navigate(firm: model::Firm.all(), {s, t|equal($s.Person_Firm.ORG_ID, $t.ID)})
                ->map({row|^model::Person(name = trustOne($row.NAME), \
                firm = otherwise(^model::Firm(legalName = trustOne($row.FIRM_NAME)), $row.firm))})""");
    }

    @Test
    @DisplayName("joinTypeAnnotation_acceptedAndProducesSameASTAsNoAnnotation")
    void joinTypeAnnotation_acceptedAndProducesSameASTAsNoAnnotation() {
        // Property-mapping joins ALWAYS lower to LEFT OUTER JOIN -- a Person
        // with no matching firm should still appear with firmName = null,
        // not drop out. So the parser's (OUTER) annotation is informational
        // (captured for engine grammar fidelity) but the normalizer's AST
        // doesn't differentiate. Two mappings differing ONLY in an (OUTER)
        // annotation produce structurally-equal synth bodies. Engine admits
        // exactly INNER | OUTER (RelationalParseTreeWalker:101) -- the
        // (LEFT) this fixture once used is engine-refused, and now refuses
        // here too (see joinTypeAnnotation_unknownTypeRefuses).
        String shared =
                "Class model::Person { orgName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, ORG_ID INTEGER) "
                        + "  Table T_ORG    (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Org   ( T_FIRM.ORG_ID   = T_ORG.ID  ) "
                        + ") ";
        String mappingWithoutAnnotation =
                "\n###Mapping\nMapping a::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    orgName: [db::DB] @Person_Firm > @Firm_Org | T_ORG.NAME "
                        + "  } "
                        + ")";
        String mappingWithOuterAnnotation =
                "\n###Mapping\nMapping a::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    orgName: [db::DB] @Person_Firm > (OUTER) @Firm_Org | T_ORG.NAME "
                        + "  } "
                        + ")";

        assertEquals(written(com.legend.testing.Own.model(shared + mappingWithoutAnnotation)),
                written(com.legend.testing.Own.model(shared + mappingWithOuterAnnotation)),
                "(OUTER) annotation must not affect the synth function -- "
                        + "join type is a Phase H concern, defaults to LEFT OUTER");
        // and the engine-refused spelling refuses HERE too, in engine's words
        String mappingWithLeftAnnotation = mappingWithOuterAnnotation.replace("(OUTER)", "(LEFT)");
        var ex = org.junit.jupiter.api.Assertions.assertThrows(com.legend.parser.ParseException.class,
                () -> com.legend.testing.Own.model(shared + mappingWithLeftAnnotation));
        assertTrue(ex.getMessage().contains("Unsupported join type 'LEFT'"));
    }

    @Test
    void unknownJoinName_throws() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firmName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmName: [db::DB] @Nonexistent | T_FIRM.LEGAL_NAME "
                        + "  } "
                        + ")");
        String exMsg = poisonReasons(parsed);
        assertTrue(exMsg.contains("Nonexistent"),
                () -> "Expected error to name the missing join; got: " + exMsg);
    }

    @Test
    void joinAndExpressionPM_ExpressionCanReferenceJoinedTable() {
        // After a join PM puts T_FIRM in scope as $row.firmName_h1, a
        // later Expression PM can reference T_FIRM columns -- the
        // tableScope tracks the alias across PMs in declaration order.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firmName: String[1]; firmIdStr: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmName: [db::DB] @Person_Firm | T_FIRM.LEGAL_NAME, "
                        + "    firmIdStr: concat(T_FIRM.ID, '') "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::Person(firmName = trustOne($row.Person_Firm.LEGAL_NAME), \
                firmIdStr = trustOne(plus([trustOne($row.Person_Firm.ID->cast(@String)), \
                trustOne(''->cast(@String))])))})""");
    }

    // ====================================================================
    // Increment 3 - Hardening (multi-PM interactions, deeper chains,
    // declaration-order preservation, idempotence on Relational)
    // ====================================================================

    @Test
    @DisplayName("threeHopChain_pinsScopeWalkingAtDepth3")
    void threeHopChain_pinsScopeWalkingAtDepth3() {
        // Person -> Firm -> Org -> Country | T_COUNTRY.NAME
        // Hop 3's source side must reach hop 2's target via the hop-2 alias.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { countryName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON  (ID INTEGER, FIRM_ID INTEGER) "
                        + "  Table T_FIRM    (ID INTEGER, ORG_ID INTEGER) "
                        + "  Table T_ORG     (ID INTEGER, COUNTRY_ID INTEGER) "
                        + "  Table T_COUNTRY (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm ( T_PERSON.FIRM_ID    = T_FIRM.ID ) "
                        + "  Join Firm_Org    ( T_FIRM.ORG_ID       = T_ORG.ID  ) "
                        + "  Join Org_Country ( T_ORG.COUNTRY_ID    = T_COUNTRY.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    countryName: [db::DB] @Person_Firm > @Firm_Org > @Org_Country | T_COUNTRY.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->join(Person_Firm__Firm_Org: #>{db::DB.T_ORG}#, {s, t|equal($s.Person_Firm.ORG_ID, $t.ID)})
                ->join(Person_Firm__Firm_Org__Org_Country: #>{db::DB.T_COUNTRY}#, {s, \
                t|equal($s.Person_Firm__Firm_Org.COUNTRY_ID, $t.ID)})
                ->map({row|^model::Person(countryName = trustOne($row.Person_Firm__Firm_Org__Org_Country.NAME))})""");
    }

    @Test
    @DisplayName("multiPMMixedKinds_preservesDeclarationOrderInProjectKeys")
    void multiPMMixedKinds_preservesDeclarationOrderInProjectKeys() {
        // Deliberately mix PM kinds and put a Column PM BEFORE the Join PM
        // it depends on. The normalizer's two-pass design (joins first,
        // then project) means the Column PM still resolves -- AND the
        // project keys preserve source declaration order.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { "
                        + "  firmIdStr: String[1]; "
                        + "  fullName: String[1]; "
                        + "  firmName: String[1]; "
                        + "  age: Integer[1]; "
                        + "} "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRST VARCHAR(50), LAST VARCHAR(50), AGE INTEGER, FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmIdStr: concat(T_FIRM.ID, ''), "
                        + "    fullName:  concat(T_PERSON.FIRST, ' ', T_PERSON.LAST), "
                        + "    firmName:  [db::DB] @Person_Firm | T_FIRM.LEGAL_NAME, "
                        + "    age:       T_PERSON.AGE "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::Person(firmIdStr = trustOne(plus([trustOne($row.Person_Firm.ID->cast(@String)), \
                trustOne(''->cast(@String))])), fullName = trustOne(plus([trustOne($row.FIRST->cast(@String)), \
                trustOne(' '->cast(@String)), trustOne($row.LAST->cast(@String))])), \
                firmName = trustOne($row.Person_Firm.LEGAL_NAME), age = trustOne($row.AGE))})""");
    }

    @Test
    @DisplayName("filterPlusJoin_joinsBeforeFilter")
    void filterPlusJoin_joinsBeforeFilter() {
        // Direct filter + a Join PM. Pipeline:
        //   tableReference -> join -> filter -> map
        // Joins are emitted first so they can be shared between PMs
        // and a JoinMediated filter. A Direct filter (no joins) runs
        // AFTER the joins; since it only references the main table,
        // ordering vs. joins is semantically equivalent here.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firmName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER, IS_ACTIVE BIT) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Filter ActiveOnly( T_PERSON.IS_ACTIVE = 1 ) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~filter [db::DB] ActiveOnly "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmName: [db::DB] @Person_Firm | T_FIRM.LEGAL_NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->filter({row|equal(trustOne($row.IS_ACTIVE), 1)})
                ->map({row|^model::Person(firmName = trustOne($row.Person_Firm.LEGAL_NAME))})""");
    }

    @Test
    @DisplayName("twoJoinPMsThroughSameJoin_shareSingleJoin")
    void twoJoinPMsThroughSameJoin_shareSingleJoin() {
        // Aliases are derived from the join name, not the PM name. Two
        // PMs going through the same join (Person_Firm) share ONE join
        // (aliased "Person_Firm") and read different columns from the
        // shared sub-row.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firmName: String[1]; firmId: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmName: [db::DB] @Person_Firm | T_FIRM.LEGAL_NAME, "
                        + "    firmId:   [db::DB] @Person_Firm | T_FIRM.ID "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::Person(firmName = trustOne($row.Person_Firm.LEGAL_NAME), \
                firmId = trustOne($row.Person_Firm.ID))})""");
    }

    @Test
    @DisplayName("expressionPMSpanningTwoJoinedTables_bothAliasesResolve")
    void expressionPMSpanningTwoJoinedTables_bothAliasesResolve() {
        // After joins to T_FIRM (firmName PM) and T_DEPT (deptName PM),
        // an Expression PM can reference BOTH tables in a single call.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firmName: String[1]; deptName: String[1]; combo: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER, DEPT_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Table T_DEPT   (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Person_Dept( T_PERSON.DEPT_ID = T_DEPT.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmName: [db::DB] @Person_Firm | T_FIRM.NAME, "
                        + "    deptName: [db::DB] @Person_Dept | T_DEPT.NAME, "
                        + "    combo:    concat(T_FIRM.NAME, ' / ', T_DEPT.NAME) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->join(Person_Dept: #>{db::DB.T_DEPT}#, {s, t|equal($s.DEPT_ID, $t.ID)})
                ->map({row|^model::Person(firmName = trustOne($row.Person_Firm.NAME), \
                deptName = trustOne($row.Person_Dept.NAME), \
                combo = trustOne(plus([trustOne($row.Person_Firm.NAME->cast(@String)), \
                trustOne(' / '->cast(@String)), trustOne($row.Person_Dept.NAME->cast(@String))])))})""");
    }

    @Test
    @DisplayName("relationalNormalizeIsIdempotent")
    void relationalNormalizeIsIdempotent() {
        // The Relational path has more moving parts than M2M: chain
        // emission threads scope mutably across hops, the two-pass
        // structure walks PMs twice, and tableScope is a fresh
        // LinkedHashMap per mapping. Verify all of this is idempotent.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firmName: String[1]; orgName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER, IS_ACTIVE BIT) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50), ORG_ID INTEGER) "
                        + "  Table T_ORG    (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Filter ActiveOnly( T_PERSON.IS_ACTIVE = 1 ) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Org   ( T_FIRM.ORG_ID   = T_ORG.ID  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~filter [db::DB] ActiveOnly "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmName: [db::DB] @Person_Firm | T_FIRM.LEGAL_NAME, "
                        + "    orgName:  [db::DB] @Person_Firm > @Firm_Org | T_ORG.NAME "
                        + "  } "
                        + ")");
        // Post-inversion normalize() cannot be re-applied (it returns a
        // NormalizedModel it does not accept — the re-normalization footgun
        // is gone at the type level), so the surviving property is
        // determinism: two independent passes over the same parsed input
        // produce structurally-equal lifted functions.
        assertEquals(written(parsed), written(parsed), "Two passes over a Relational mapping with filter + multi-hop "
                + "joins must yield equal synth functions");
    }

    // ====================================================================
    // Idempotence
    // ====================================================================

    @Test
    void normalizeIsIdempotent() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::RawPerson { name: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Pure { "
                        + "    ~src model::RawPerson "
                        + "    name: $src.name "
                        + "  } "
                        + ")");
        // normalize() is deterministic: two independent passes over the same
        // parsed input yield structurally-equal lifted functions. (It can no
        // longer be re-applied to its own output — NormalizedModel is not an
        // accepted input — so this replaces the old re-normalize idempotence.)
        assertEquals(written(parsed), written(parsed));
    }

    // ====================================================================
    // Catalog consistency: every native NAME the normalizer emits must
    // resolve in Pure.all() — except `new`, which is a parse-time `^Class`
    // desugar handled by a dedicated checker (NewChecker), not a catalog
    // native (its arg is a structured NewInstance binding map, so it is
    // never positionally overload-resolved; see docs/MAPPING_LEGACY_TO_FUNCTION.md
    // and the NewChecker discussion). This is the guard that originally
    // surfaced the distinctBy / otherwise registration gaps.
    // ====================================================================

    @Test
    @DisplayName("allEmittedNativesResolveInCatalog")
    void allEmittedNativesResolveInCatalog() {
        // A corpus spanning every MappingNormalizer emission path. Each
        // source is copied from a proven, self-contained test above so it
        // is guaranteed to parse + normalize.
        List<String> models = List.of(
                // M2M (Pure) with ~filter: getAll, filter, map, new, equal.
                "Class model::ActivePerson { name: String[1]; } "
                        + "Class model::RawPerson { name: String[1]; isActive: Boolean[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::ActivePerson: Pure { "
                        + "    ~src model::RawPerson "
                        + "    ~filter $src.isActive == true "
                        + "    name: $src.name "
                        + "  } "
                        + ")",
                // Relational ~distinct: tableReference, distinct, map, new.
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~distinct "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME "
                        + "  } "
                        + ")",
                // EnumerationMapping inline: if, equal, map, new.
                "Enum app::Status { Active, Inactive } "
                        + "Class model::Person { status: app::Status[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (STATUS VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    status: EnumerationMapping StatusMapping : T_PERSON.STATUS "
                        + "  } "
                        + "  app::Status: EnumerationMapping StatusMapping { "
                        + "    Active:   'A', "
                        + "    Inactive: 'I' "
                        + "  } "
                        + ")",
                // ~groupBy with aggregate: groupBy, sum, map, new, tableReference.
                "Class model::P { k: String[1]; total: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T (K VARCHAR(10), QTY INTEGER) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::P: Relational { "
                        + "    ~groupBy([db::DB] T.K) "
                        + "    ~mainTable [db::DB] T "
                        + "    k:     T.K, "
                        + "    total: sum(T.QTY) "
                        + "  } "
                        + ")",
                // Relational AssociationMapping: legacyAssocPredicate.
                "Class model::Firm   { id: Integer[1]; } "
                        + "Class model::Person { firmId: Integer[1]; } "
                        + "Association model::Person_Firm { "
                        + "  firm: model::Firm[1]; person: model::Person[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_FIRM   (ID INTEGER) "
                        + "  Table T_PERSON (FIRM_ID INTEGER) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Firm: Relational { ~mainTable [db::DB] T_FIRM  id: T_FIRM.ID } "
                        + "  *model::Person: Relational { ~mainTable [db::DB] T_PERSON  firmId: T_PERSON.FIRM_ID } "
                        + "  model::Person_Firm: Relational { AssociationMapping ( "
                        + "    firm: [db::DB] @Person_Firm "
                        + "  ) } "
                        + ")",
                // Multi-hop OtherwiseEmbedded: join, legacyNavigate, otherwise, new.
                "Class model::Org    { name: String[1]; } "
                        + "Class model::Firm   { org: model::Org[1]; legalName: String[1]; } "
                        + "Class model::Person { name: String[1]; firm: model::Firm[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), FIRM_ID INTEGER, FIRM_NAME VARCHAR(50)) "
                        + "  Table T_FIRM   (ID INTEGER, ORG_ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Table T_ORG    (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Org  ( T_FIRM.ORG_ID = T_ORG.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Firm[firm_set1]: Relational { "
                        + "    ~mainTable [db::DB] T_FIRM "
                        + "    legalName: T_FIRM.LEGAL_NAME "
                        + "  } "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    firm ( "
                        + "      legalName: T_PERSON.FIRM_NAME "
                        + "    ) Otherwise ([firm_set1]: [db::DB] @Person_Firm > @Firm_Org) "
                        + "  } "
                        + ")");

        // a function whose code names nothing the catalog has does not compile
        String all = models.stream().flatMap(src -> written(com.legend.testing.Own.model(src))
                .stream()).collect(Collectors.joining("\n"));
        // and the models do take each path: a step of its kind stands in one of them
        for (String step : List.of("->map(", "^", "#>{", ".all()", "->filter(", "->join(", "->navigate(", "->groupBy(",
                "->distinct(", "if(", "equal(", "sum(")) {
            assertTrue(all.contains(step), () -> "no function has a '" + step + "':\n" + all);
        }
    }

    // ====================================================================
    // Helpers
    // ====================================================================

    private static LegacyMappingDefinition firstMapping(ParsedModel pm) {
        for (PackageableElement el : pm.elements()) {
            if (el instanceof LegacyMappingDefinition md) {
                return md;
            }
        }
        fail("no LegacyMappingDefinition in model");
        throw new AssertionError("unreachable");
    }

    /** The canonical (binding-table) MappingDefinition for {@code fqn} in the normalized model. */
    private static com.legend.model.MappingDefinition canonicalMapping(
            NormalizedModel m, String fqn) {
        for (PackageableElement el : m.elements()) {
            if (el instanceof com.legend.model.MappingDefinition md
                    && md.qualifiedName().equals(fqn)) {
                return md;
            }
        }
        throw new AssertionError("no canonical MappingDefinition '" + fqn + "' in normalized model");
    }

    /**
     * Run Phase E.1 exactly as production does: invoke the single
     * {@link MappingNormalizer#normalize(ParsedModel, ModelBuilder)} method with
     * a real {@code ModelBuilder.from(new com.legend.model.ParsedModel(parsed.elements(), parsed.imports()))} resolution index &mdash; the same
     * two calls the {@code ModelNormalizer} / {@code Compiler} orchestrator makes.
     * This is call-site glue, not a second implementation: there is exactly one
     * {@code normalize} code path, and tests and prod both go through it.
     */

    /**
     * Per-class fault isolation (relational-corpus work): a class mapping
     * that fails to normalize POISONS its binding instead of sinking the
     * mapping; the reason is recorded and raised at use. These pins assert
     * the recorded reasons.
     */
    private static String poisonReasons(ParsedModel parsed) {
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        List<String> reasons = new ArrayList<>(poisonsOf(normalized).values());
        reasons.addAll(TypedCode.unwritten(Compiler.buildModule(parsed).context()).values());
        return String.join(" ;; ", reasons);
    }

    /** The functions of the sets that hold a line lite cannot write, each with the reason in its line's place. */
    private static String unsupported(ParsedModel parsed) {
        return written(parsed).stream().filter(code -> code.contains("<not supported: "))
                .collect(Collectors.joining(" ;; "));
    }

    /** {@code fn}, a function a mapping of {@code parsed} is realized as, is {@code code} once compiled. */
    private static void assertWritten(ParsedModel parsed, FunctionDefinition fn, String code) {
        assertEquals(code, TypedCode.of(Compiler.buildModule(parsed).context(), fn.qualifiedName()));
    }

    /** {@link #assertWritten(ParsedModel, FunctionDefinition, String)} of the function whose name ends in
     *  {@code name}. */
    private static void assertWritten(ParsedModel parsed, String name, String code) {
        assertWritten(parsed, liftedFunctions(normalizeViaPipeline(parsed)).stream()
                .filter(fn -> fn.qualifiedName().endsWith(name)).findFirst().orElseThrow(), code);
    }

    /** The functions the mappings of {@code parsed} are realized as, compiled. */
    private static List<String> written(ParsedModel parsed) {
        ModelContext model = Compiler.buildModule(parsed).context();
        return liftedFunctions(normalizeViaPipeline(parsed)).stream()
                .map(fn -> TypedCode.of(model, fn.qualifiedName())).toList();
    }

    /** Every compiled mapping's stamped poisons, keyed {@code mapping::key}
     * (T4.1 step 2: the facts ride the artifact, not the index). */
    static java.util.Map<String, String> poisonsOf(NormalizedModel normalized) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        for (var el : normalized.elements()) {
            if (el instanceof MappingDefinition md) {
                md.facts().poisons().forEach((k, v) -> out.put(md.qualifiedName() + "::" + k, v.reason()));
            }
        }
        return out;
    }

    /** A STRICT normalization: the first user-model error throws. */
    private static NormalizedModel normalizeStrict(ParsedModel parsed) {
        return MappingNormalizer.normalize(parsed, ModelBuilder.from(new com.legend.model.ParsedModel(parsed.elements(), parsed.imports())));
    }

    /** A MODULE (tolerant) normalization: user-model errors poison the
     * set instead of throwing, so the recorded reasons are observable —
     * a STRICT build rejects them (T4.1 step 6, §6's line;
     * ValidationLineTest witnesses both). */
    private static NormalizedModel normalizeViaPipeline(ParsedModel parsed) {
        return MappingNormalizer.normalize(parsed, ModelBuilder.from(new com.legend.model.ParsedModel(parsed.elements(), parsed.imports())),
                new java.util.LinkedHashMap<>());
    }

    /**
     * The mapping realizing functions Phase E lifted into the element list
     * (hats {@code "class"} / {@code "assoc"}), in element order. Post-inversion
     * these are ordinary top-level {@link FunctionDefinition}s, not stored on
     * the {@link LegacyMappingDefinition} (docs/CLEAN_SHEET_INVERSION.md §1). Replaces
     * the old {@code firstMapping(...).mappingFunctions()} accessor.
     */
    private static List<FunctionDefinition> liftedFunctions(NormalizedModel m) {
        List<FunctionDefinition> out = new ArrayList<>();
        for (PackageableElement el : m.elements()) {
            if (el instanceof FunctionDefinition fd && fd.isSynthesized()
                    && (fd.synthesizedFrom().hat() == SynthHat.CLASS
                        || fd.synthesizedFrom().hat() == SynthHat.ASSOC)) {
                out.add(fd);
            }
        }
        return out;
    }


    private static FunctionDefinition soleSynth(NormalizedModel m) {
        List<FunctionDefinition> fns = liftedFunctions(m);
        assertEquals(1, fns.size(), "expected exactly one synth fn");
        return fns.get(0);
    }

    /**
     * Flattens the left-assoc {@code plus(plus(a,b),c)} chain the normalizer
     * emits for the variadic {@code concat} dynafunction (which has no
     * pure-function counterpart; real pure spells concatenation with plus)
     * back into its {@code n} argument list.
     */
    // ====================================================================
    // R4.3 — Multi-column AND-of-equality FK lift (composite keys)
    //
    // A class-typed Join PM whose last hop has a composite-key join
    // condition `T.A == T2.A && T.B == T2.B` lifts to N +<prop>Fk_<col>
    // +local fields on the outer ctor + one legacyAssociate whose
    // predicate is the AND of $p.<fk_i> == $t.<tgt_i> terms. OR / non-
    // equality / mixed-side conjuncts reject with a clear diagnostic.
    // ====================================================================

    @Test
    @DisplayName("joinPmCompositeKeyTwoColumns (R4.3)")
    void joinPmCompositeKeyTwoColumns() {
        // Composite-key FK: Person -> Address via (REGION, ADDR_ID).
        // Last hop: T_PERSON.REGION == T_ADDR.REGION && T_PERSON.ADDR_ID == T_ADDR.ID.
        // Expected lift:
        //   +addressFk_REGION  = $row.REGION
        //   +addressFk_ADDR_ID = $row.ADDR_ID
        //   legacyAssociate(~address: Address.all(),
        //       {p,t | and(equal($p.addressFk_REGION,  $t.REGION),
        //                  equal($p.addressFk_ADDR_ID, $t.ID))})
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Address { region: String[1]; } "
                        + "Class model::Person  { address: model::Address[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (REGION VARCHAR(10), ADDR_ID INTEGER) "
                        + "  Table T_ADDR   (REGION VARCHAR(10), ID INTEGER) "
                        + "  Join Person_Addr( T_PERSON.REGION = T_ADDR.REGION and T_PERSON.ADDR_ID = T_ADDR.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    address: [db::DB] @Person_Addr "
                        + "  } "
                        + "  model::Address: Relational { "
                        + "    ~mainTable [db::DB] T_ADDR "
                        + "    region: T_ADDR.REGION "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->navigate(address: model::Address.all(), {s, t|and(equal($s.REGION, $t.REGION), equal($s.ADDR_ID, \
                $t.ID))})
                ->map({row|^model::Person(address = trustOne($row.address))})""");
    }

    @Test
    @DisplayName("joinPmCompositeKeyThreeColumns (R4.3)")
    void joinPmCompositeKeyThreeColumns() {
        // Three-conjunct composite key. Pins that the AND-walker is
        // properly recursive (the parser left-associates 'and', so this
        // produces and(and(a, b), c) — the walker must descend both
        // sides).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Target { ka: Integer[1]; } "
                        + "Class model::Source { tgt: model::Target[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_SRC (A INTEGER, B INTEGER, C INTEGER) "
                        + "  Table T_TGT (A INTEGER, B INTEGER, C INTEGER) "
                        + "  Join S_T( T_SRC.A = T_TGT.A and T_SRC.B = T_TGT.B and T_SRC.C = T_TGT.C ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Source: Relational { "
                        + "    ~mainTable [db::DB] T_SRC "
                        + "    tgt: [db::DB] @S_T "
                        + "  } "
                        + "  model::Target: Relational { "
                        + "    ~mainTable [db::DB] T_TGT "
                        + "    ka: T_TGT.A "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition srcFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Source"))
                .findFirst().orElseThrow();

        assertWritten(parsed, srcFn, """
                #>{db::DB.T_SRC}#
                ->navigate(tgt: model::Target.all(), {s, t|and(equal($s.A, $t.A), and(equal($s.B, $t.B), \
                equal($s.C, $t.C)))})
                ->map({row|^model::Source(tgt = trustOne($row.tgt))})""");
    }

    @Test
    @DisplayName("joinPmOrConjunctLifts (predicate rewriter)")
    void joinPmOrConjunctLifts() {
        // OR-shaped join condition. The predicate rewriter walks
        // structurally — every source ColumnRef becomes a +local and
        // gets replaced with $p.<localName>, every target ColumnRef
        // becomes $t.<col>, and the OR is reconstructed verbatim. The
        // multiplicity contract (declared [1]) is enforced at runtime
        // by the lowerer's cardinality fence, NOT statically here.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Target { id: Integer[1]; } "
                        + "Class model::Source { tgt: model::Target[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_SRC (A INTEGER, B INTEGER) "
                        + "  Table T_TGT (A INTEGER, B INTEGER, ID INTEGER) "
                        + "  Join S_T( T_SRC.A = T_TGT.A or T_SRC.B = T_TGT.B ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Source: Relational { "
                        + "    ~mainTable [db::DB] T_SRC "
                        + "    tgt: [db::DB] @S_T "
                        + "  } "
                        + "  model::Target: Relational { "
                        + "    ~mainTable [db::DB] T_TGT "
                        + "    id: T_TGT.ID "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition srcFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Source"))
                .findFirst().orElseThrow();

        assertWritten(parsed, srcFn, """
                #>{db::DB.T_SRC}#
                ->navigate(tgt: model::Target.all(), {s, t|or(equal($s.A, $t.A), equal($s.B, $t.B))})
                ->map({row|^model::Source(tgt = trustOne($row.tgt))})""");
    }

    @Test
    @DisplayName("joinPmNonEqualityConjunctLifts (predicate rewriter)")
    void joinPmNonEqualityConjunctLifts() {
        // Non-equality conjunct in an AND. The predicate rewriter
        // preserves the operator; the only requirement is side-
        // separability of column references, which is satisfied here
        // (T_SRC.* on left side of each conjunct, T_TGT.* on right).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Target { id: Integer[1]; } "
                        + "Class model::Source { tgt: model::Target[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_SRC (A INTEGER, B INTEGER) "
                        + "  Table T_TGT (A INTEGER, B INTEGER, ID INTEGER) "
                        + "  Join S_T( T_SRC.A = T_TGT.A and T_SRC.B < T_TGT.B ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Source: Relational { "
                        + "    ~mainTable [db::DB] T_SRC "
                        + "    tgt: [db::DB] @S_T "
                        + "  } "
                        + "  model::Target: Relational { "
                        + "    ~mainTable [db::DB] T_TGT "
                        + "    id: T_TGT.ID "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition srcFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Source"))
                .findFirst().orElseThrow();

        assertWritten(parsed, srcFn, """
                #>{db::DB.T_SRC}#
                ->navigate(tgt: model::Target.all(), {s, t|and(equal($s.A, $t.A), lessThan($s.B, $t.B))})
                ->map({row|^model::Source(tgt = trustOne($row.tgt))})""");
    }

    @Test
    @DisplayName("joinPmIsNullConjunctLifts (predicate rewriter)")
    void joinPmIsNullConjunctLifts() {
        // isNull on a TARGET column: pure-target conjunct, becomes
        // isNull($t.DELETED_AT) in the predicate with no +local needed.
        // Combined with an equality FK that DOES generate a +local.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Target { id: Integer[1]; } "
                        + "Class model::Source { active: model::Target[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_SRC (TGT_ID INTEGER) "
                        + "  Table T_TGT (ID INTEGER, DELETED_AT INTEGER) "
                        + "  Join S_T( T_SRC.TGT_ID = T_TGT.ID and T_TGT.DELETED_AT is null ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Source: Relational { "
                        + "    ~mainTable [db::DB] T_SRC "
                        + "    active: [db::DB] @S_T "
                        + "  } "
                        + "  model::Target: Relational { "
                        + "    ~mainTable [db::DB] T_TGT "
                        + "    id: T_TGT.ID "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition srcFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Source"))
                .findFirst().orElseThrow();

        assertWritten(parsed, srcFn, """
                #>{db::DB.T_SRC}#
                ->navigate(active: model::Target.all(), {s, t|and(equal($s.TGT_ID, $t.ID), isEmpty($t.DELETED_AT))})
                ->map({row|^model::Source(active = trustOne($row.active))})""");
    }

    @Test
    @DisplayName("joinPmFunctionCallOnSourceSide (predicate rewriter)")
    void joinPmFunctionCallOnSourceSide() {
        // Function call wrapping source columns: toUpper(T_SRC.NAME) == T_TGT.NAME.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Target { id: Integer[1]; } "
                        + "Class model::Source { tgt: model::Target[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_SRC (NAME VARCHAR(50)) "
                        + "  Table T_TGT (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join S_T( toUpper(T_SRC.NAME) = T_TGT.NAME ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Source: Relational { "
                        + "    ~mainTable [db::DB] T_SRC "
                        + "    tgt: [db::DB] @S_T "
                        + "  } "
                        + "  model::Target: Relational { "
                        + "    ~mainTable [db::DB] T_TGT "
                        + "    id: T_TGT.ID "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition srcFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Source"))
                .findFirst().orElseThrow();

        assertWritten(parsed, srcFn, """
                #>{db::DB.T_SRC}#
                ->navigate(tgt: model::Target.all(), {s, t|equal(toUpper(trustOne($s.NAME)), $t.NAME)})
                ->map({row|^model::Source(tgt = trustOne($row.tgt))})""");
    }

    @Test
    @DisplayName("joinPmMixedSideFunctionRewrites (predicate rewriter)")
    void joinPmMixedSideFunctionRewrites() {
        // A function call whose args mix source AND target columns:
        // equal(plus(T_SRC.A, T_TGT.B), 5). The rewriter handles this
        // by replacing EACH ColumnRef individually — T_SRC.A becomes
        // $p.tgtFk_A, T_TGT.B becomes $t.B, and the plus/equal wrappers
        // are preserved. (Engine handles this natively; we are at parity.)
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Target { id: Integer[1]; } "
                        + "Class model::Source { tgt: model::Target[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_SRC (A INTEGER) "
                        + "  Table T_TGT (B INTEGER, ID INTEGER) "
                        + "  Join S_T( plus(T_SRC.A, T_TGT.B) = 5 ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Source: Relational { "
                        + "    ~mainTable [db::DB] T_SRC "
                        + "    tgt: [db::DB] @S_T "
                        + "  } "
                        + "  model::Target: Relational { "
                        + "    ~mainTable [db::DB] T_TGT "
                        + "    id: T_TGT.ID "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition srcFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Source"))
                .findFirst().orElseThrow();

        assertWritten(parsed, srcFn, """
                #>{db::DB.T_SRC}#
                ->navigate(tgt: model::Target.all(), {s, t|equal(plus([trustOne($s.A), trustOne($t.B)]), 5)})
                ->map({row|^model::Source(tgt = trustOne($row.tgt))})""");
    }

    @Test
    @DisplayName("joinPmThirdTableRejected (chain build catches multi-table joins)")
    void joinPmThirdTableRejected() {
        // ColumnRef referencing a table that is NEITHER source nor
        // target. Caught at chain-build time by determineTargetTable,
        // BEFORE the predicate rewriter runs. The rewriter has its own
        // defensive check ("neither the source nor the target") for any
        // such ColumnRef that reaches it, but in practice
        // determineTargetTable rejects multi-table joins first.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Target { id: Integer[1]; } "
                        + "Class model::Source { tgt: model::Target[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_SRC (A INTEGER) "
                        + "  Table T_TGT (A INTEGER, ID INTEGER) "
                        + "  Table T_OTHER (X INTEGER) "
                        + "  Join S_T( T_SRC.A = T_TGT.A and T_OTHER.X = 1 ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Source: Relational { "
                        + "    ~mainTable [db::DB] T_SRC "
                        + "    tgt: [db::DB] @S_T "
                        + "  } "
                        + "  model::Target: Relational { "
                        + "    ~mainTable [db::DB] T_TGT "
                        + "    id: T_TGT.ID "
                        + "  } "
                        + ")");
        String exMsg = unsupported(parsed);
        assertTrue(exMsg.contains("T_OTHER"),
                () -> "Diagnostic must name the offending table; got: " + exMsg);
        assertTrue(exMsg.contains("multi-table"),
                () -> "Diagnostic explains the multi-table join rejection; got: " + exMsg);
    }

    // ====================================================================
    // R4.2 — Multi-hop class-typed Join PM (L3 lifting)
    //
    // A class-typed Join PM with chain length > 1 lifts to exactly one
    // legacyAssociate, just like single-hop. The only difference: the
    // +<prop>Fk source column is read from the SECOND-TO-LAST hop's
    // sub-row (`$row.<allButLast>.<srcCol>`), not from $row directly.
    // The FK is extracted from the LAST hop's join condition.
    // ====================================================================

    @Test
    @DisplayName("joinPmTwoHopMappedClass (R4.2)")
    void joinPmTwoHopMappedClass() {
        // org: [db] @Person_Firm > @Firm_Org   (Org is mapped)
        // Last hop's condition is T_FIRM.ORG_ID == T_ORG.ID, so the
        // source-side column ORG_ID lives on the FIRM sub-row at
        // $row.Person_Firm; +orgFk = $row.Person_Firm.ORG_ID.
        // Predicate: $p.orgFk == $t.ID.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Org    { name: String[1]; } "
                        + "Class model::Person { name: String[1]; org: model::Org[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, NAME VARCHAR(50), FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, ORG_ID INTEGER) "
                        + "  Table T_ORG    (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Org   ( T_FIRM.ORG_ID    = T_ORG.ID  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    org:  [db::DB] @Person_Firm > @Firm_Org "
                        + "  } "
                        + "  model::Org: Relational { "
                        + "    ~mainTable [db::DB] T_ORG "
                        + "    name: T_ORG.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->navigate(org: model::Org.all(), {s, t|equal($s.Person_Firm.ORG_ID, $t.ID)})
                ->map({row|^model::Person(name = trustOne($row.NAME), org = trustOne($row.org))})""");
    }

    @Test
    @DisplayName("joinPmThreeHopMappedClass (R4.2)")
    void joinPmThreeHopMappedClass() {
        // Three-hop chain: division reachable via Person -> Firm -> Org -> Div.
        // Last hop's condition: T_ORG.DIV_ID == T_DIV.ID.
        // Source-side sub-row at second-to-last alias `Person_Firm__Firm_Org`.
        // +divisionFk = $row.Person_Firm__Firm_Org.DIV_ID.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Division { name: String[1]; } "
                        + "Class model::Person   { division: model::Division[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, ORG_ID INTEGER) "
                        + "  Table T_ORG    (ID INTEGER, DIV_ID INTEGER) "
                        + "  Table T_DIV    (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Org   ( T_FIRM.ORG_ID    = T_ORG.ID  ) "
                        + "  Join Org_Div    ( T_ORG.DIV_ID     = T_DIV.ID  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    division: [db::DB] @Person_Firm > @Firm_Org > @Org_Div "
                        + "  } "
                        + "  model::Division: Relational { "
                        + "    ~mainTable [db::DB] T_DIV "
                        + "    name: T_DIV.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->join(Person_Firm__Firm_Org: #>{db::DB.T_ORG}#, {s, t|equal($s.Person_Firm.ORG_ID, $t.ID)})
                ->navigate(division: model::Division.all(), {s, t|equal($s.Person_Firm__Firm_Org.DIV_ID, $t.ID)})
                ->map({row|^model::Person(division = trustOne($row.division))})""");
    }

    @Test
    @DisplayName("joinPmMultiHopMissingPreludeEntryDiagnostic (R4.2)")
    void joinPmMultiHopMissingPreludeEntryDiagnostic() {
        // Synthetic regression guard: a multi-hop chain whose prefix
        // alias is somehow missing from the prelude must produce a clear
        // error (the chain dedup is the only mechanism preventing this,
        // so if a refactor breaks emitChain's idempotence assumption we
        // get a loud failure here). We trigger this by constructing a
        // valid multi-hop chain (so the test exercises the multi-hop
        // path) and verify that the prelude entry IS present — proving
        // the success path establishes the invariant the diagnostic
        // guards against.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Org    { name: String[1]; } "
                        + "Class model::Person { org: model::Org[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, ORG_ID INTEGER) "
                        + "  Table T_ORG    (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Org   ( T_FIRM.ORG_ID    = T_ORG.ID  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    org: [db::DB] @Person_Firm > @Firm_Org "
                        + "  } "
                        + "  model::Org: Relational { "
                        + "    ~mainTable [db::DB] T_ORG "
                        + "    name: T_ORG.NAME "
                        + "  } "
                        + ")");
        // No exception thrown — the success path proves both prefix and
        // full-chain alias are present in the prelude.
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->navigate(org: model::Org.all(), {s, t|equal($s.Person_Firm.ORG_ID, $t.ID)})
                ->map({row|^model::Person(org = trustOne($row.org))})""");
    }

    @Test
    @DisplayName("joinPmMultiHopWithIntermediateSelfJoin (R4.2)")
    void joinPmMultiHopWithIntermediateSelfJoin() {
        // Intermediate hop is a self-join (T_NODE -> T_NODE via PARENT_ID).
        // Path: Person -> Firm via Person_Firm; Firm -> Firm via Firm_Parent (self).
        // The FK extraction must still use the LAST hop's condition,
        // which is a self-join: T_FIRM.PARENT_ID == {target}.ID.
        // Source side: T_FIRM (via $row.Person_Firm); column = PARENT_ID.
        // Target side: {target}.ID → column = ID.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Firm   { name: String[1]; } "
                        + "Class model::Person { parentFirm: model::Firm[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, PARENT_ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Parent( T_FIRM.PARENT_ID = {target}.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    parentFirm: [db::DB] @Person_Firm > @Firm_Parent "
                        + "  } "
                        + "  model::Firm: Relational { "
                        + "    ~mainTable [db::DB] T_FIRM "
                        + "    name: T_FIRM.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->navigate(parentFirm: model::Firm.all(), {s, t|equal($s.Person_Firm.PARENT_ID, $t.ID)})
                ->map({row|^model::Person(parentFirm = trustOne($row.parentFirm))})""");
    }

    // ====================================================================
    // R4.4 — Parallel JoinNavigation chains in PM bodies
    //
    // RelationalOperation.JoinNavigation can appear anywhere inside an
    // Expression PM body, LocalProperty wrapper, filter condition, or
    // groupBy key. emitAllJoins' Pass 2 walks every such RelationalOp
    // and hoists each unique chain into the prelude before `map(...)`.
    // The body then translates JoinNavigation by computing the alias
    // and recursively translating the terminal in the prelude-augmented
    // table scope, so the chain target table resolves through
    // $row.<alias>.<col>. emitChain dedupes shared chains.
    // ====================================================================

    @Test
    @DisplayName("expressionPmTwoIndependentChains (R4.4)")
    void expressionPmTwoIndependentChains() {
        // `concat([DB] @Person_Firm | T_FIRM.NAME, ' - ',
        //         [DB] @Person_Addr | T_ADDR.STREET)`
        // — two independent JoinNavigation chains in one Expression PM
        // body. Each chain must hoist a separate join() in the prelude;
        // the project lambda references both via $row.<alias>.<col>.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { displayName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER, ADDR_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Table T_ADDR   (ID INTEGER, STREET VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Person_Addr( T_PERSON.ADDR_ID = T_ADDR.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    displayName: concat([db::DB] @Person_Firm | T_FIRM.NAME, "
                        + "                        ' - ', "
                        + "                        [db::DB] @Person_Addr | T_ADDR.STREET) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->join(Person_Addr: #>{db::DB.T_ADDR}#, {s, t|equal($s.ADDR_ID, $t.ID)})
                ->map({row|^model::Person(displayName = trustOne(plus([trustOne($row.Person_Firm.NAME->cast(@String)), trustOne(' - '->cast(@String)), trustOne($row.Person_Addr.STREET->cast(@String))])))})""");
    }

    @Test
    @DisplayName("expressionPmChainPlusInlineColumn (R4.4)")
    void expressionPmChainPlusInlineColumn() {
        // One chain + a main-table column ref in the SAME expression.
        // The chain hoists one join; the main column resolves through
        // $row directly. Pins coexistence of joined-row and main-row
        // reads in a single body.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { line: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER, NAME VARCHAR(50)) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    line: concat(T_PERSON.NAME, '@', "
                        + "                 [db::DB] @Person_Firm | T_FIRM.LEGAL_NAME) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::Person(line = trustOne(plus([trustOne($row.NAME->cast(@String)), \
                trustOne('@'->cast(@String)), trustOne($row.Person_Firm.LEGAL_NAME->cast(@String))])))})""");
    }

    @Test
    @DisplayName("filterConditionWithJoinNavigation (R4.4)")
    void filterConditionWithJoinNavigation() {
        // Direct filter condition contains a JoinNavigation:
        //   Filter ActiveFirms( [db]@Person_Firm | T_FIRM.IS_ACTIVE = 1 )
        // The chain must hoist BEFORE the filter; the filter's
        // condition lambda references $row.Person_Firm.IS_ACTIVE.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER, NAME VARCHAR(50)) "
                        + "  Table T_FIRM   (ID INTEGER, IS_ACTIVE INTEGER) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Filter ActiveFirms( [db::DB] @Person_Firm | T_FIRM.IS_ACTIVE = 1 ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~filter [db::DB] ActiveFirms "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->filter({row|equal(trustOne($row.Person_Firm.IS_ACTIVE), 1)})
                ->map({row|^model::Person(name = trustOne($row.NAME))})""");
    }

    @Test
    @DisplayName("expressionPmChainSharedWithStructuralJtcDeduped (R4.4)")
    void expressionPmChainSharedWithStructuralJtcDeduped() {
        // One PM is a JTC `firmName: @Person_Firm | T_FIRM.NAME`, another
        // is an Expression `tagLine: concat(@Person_Firm | T_FIRM.NAME, '!')`.
        // Both reference the SAME Person_Firm chain. emitChain must
        // dedupe via aliasToTargetTable — exactly one join in the prelude.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { firmName: String[1]; tagLine: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmName: [db::DB] @Person_Firm | T_FIRM.NAME, "
                        + "    tagLine:  concat([db::DB] @Person_Firm | T_FIRM.NAME, '!') "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::Person(firmName = trustOne($row.Person_Firm.NAME), \
                tagLine = trustOne(plus([trustOne($row.Person_Firm.NAME->cast(@String)), \
                trustOne('!'->cast(@String))])))})""");
    }

    @Test
    @DisplayName("localPropertyBodyWithJoinNavigation (R4.4)")
    void localPropertyBodyWithJoinNavigation() {
        // A +local property whose body is an Expression containing a
        // JoinNavigation must hoist the chain. The LocalProperty arm of
        // collectJoinNavigationsInPMs is the only thing standing between
        // "works" and "throws"; without it the visitor silently skips
        // the wrapped body and translateRelOp later throws.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ID INTEGER, FIRM_ID INTEGER, NAME VARCHAR(50)) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name: T_PERSON.NAME, "
                        + "    +displayFirm: String[1]: concat([db::DB] @Person_Firm | T_FIRM.LEGAL_NAME, '*') "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->map({row|^model::Person(name = trustOne($row.NAME), \
                displayFirm = plus([trustOne($row.Person_Firm.LEGAL_NAME->cast(@String)), \
                trustOne('*'->cast(@String))]))})""");
    }

    @Test
    @DisplayName("multiHopJoinNavigationInExpression (R4.4)")
    void multiHopJoinNavigationInExpression() {
        // Nested expressions can carry MULTI-HOP JoinNavigation chains:
        //   concat([db] @Person_Firm > @Firm_Org | T_ORG.NAME, '!')
        // The hoisted chain must be a chained prelude (two joins, with
        // hop 2's source side reaching hop 1's target through the hop-1
        // alias) — same invariant pinned by threeHopChain for structural
        // JTCs, but here the chain is nested inside a function call body.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { tagline: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (FIRM_ID INTEGER, ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, ORG_ID INTEGER) "
                        + "  Table T_ORG    (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  Join Firm_Org   ( T_FIRM.ORG_ID    = T_ORG.ID  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    tagline: concat([db::DB] @Person_Firm > @Firm_Org | T_ORG.NAME, '!') "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->join(Person_Firm__Firm_Org: #>{db::DB.T_ORG}#, {s, t|equal($s.Person_Firm.ORG_ID, $t.ID)})
                ->map({row|^model::Person(tagline = trustOne(plus([trustOne($row.Person_Firm__Firm_Org.NAME->cast(@String)), trustOne('!'->cast(@String))])))})""");
    }

    @Test
    @DisplayName("groupByKeyWithJoinNavigation (R4.4)")
    void groupByKeyWithJoinNavigation() {
        // ~groupBy([DB] @Person_Firm | T_FIRM.NAME) — a groupBy key
        // is itself a JoinNavigation. The chain must hoist before
        // groupBy; the key ColSpec's value lambda reads
        // $row.Person_Firm.NAME.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Bucket { firmName: String[1]; count: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (FIRM_ID INTEGER, ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Bucket: Relational { "
                        + "    ~groupBy([db::DB] @Person_Firm | T_FIRM.NAME) "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    firmName: [db::DB] @Person_Firm | T_FIRM.NAME, "
                        + "    count:    count(T_PERSON.ID) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->groupBy([firmName: {row|$row.Person_Firm.NAME}], [count: {row|$row.ID}: {vals|count($vals)}])
                ->map({row|^model::Bucket(firmName = trustOne($row.firmName), count = trustOne($row.count))})""");
    }

    // ====================================================================
    // R4.1 — `~groupBy` consumes declared keys verbatim
    //
    // The mapping's `~groupBy(...)` is the authoritative key list.
    // Keys are emitted into the `groupBy` call's first ColSpecArray
    // verbatim; non-agg PMs whose body matches a key adopt the PM's
    // name on that key; aggregate-shaped PMs emit one agg-spec each;
    // per-row formulas outside the keys are rejected.
    // ====================================================================

    @Test
    @DisplayName("groupByExplicitKeysVerbatimFromMapping (R4.1)")
    void groupByExplicitKeysVerbatimFromMapping() {
        // Two declared keys + one aggregate. The emitted groupBy must
        // carry exactly two keys in declaration order, even though the
        // class has three properties total.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Position { acctNum: String[1]; gsn: String[1]; quantity: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_TRADE (ACC_NUM VARCHAR(50), GSN VARCHAR(50), QTY INTEGER) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Position: Relational { "
                        + "    ~groupBy([db::DB] T_TRADE.ACC_NUM, [db::DB] T_TRADE.GSN) "
                        + "    ~mainTable [db::DB] T_TRADE "
                        + "    acctNum:  T_TRADE.ACC_NUM, "
                        + "    gsn:      T_TRADE.GSN, "
                        + "    quantity: sum(T_TRADE.QTY) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_TRADE}#
                ->groupBy([acctNum: {row|$row.ACC_NUM}, gsn: {row|$row.GSN}], \
                [quantity: {row|$row.QTY}: {vals|sum($vals)}])
                ->map({row|^model::Position(acctNum = trustOne($row.acctNum), gsn = trustOne($row.gsn), \
                quantity = trustOne($row.quantity))})""");
    }

    @Test
    @DisplayName("groupByKeyNotExposedAsPm (R4.1 identity-only key)")
    void groupByKeyNotExposedAsPm() {
        // ~groupBy(ACC_NUM, PRODUCT_ID, GSN) — but only acctNum and gsn
        // are exposed as PMs; PRODUCT_ID is identity-only. Engine groups
        // by it for entity identity but never projects it. Core's
        // emission must carry it in the groupBy keys with a synth name
        // (`k<i>__PRODUCT_ID`) and NOT in the terminal constructor.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Position { acctNum: String[1]; gsn: String[1]; quantity: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_TRADE (ACC_NUM VARCHAR(50), PRODUCT_ID INTEGER, GSN VARCHAR(50), QTY INTEGER) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Position: Relational { "
                        + "    ~groupBy([db::DB] T_TRADE.ACC_NUM, [db::DB] T_TRADE.PRODUCT_ID, [db::DB] T_TRADE.GSN) "
                        + "    ~mainTable [db::DB] T_TRADE "
                        + "    acctNum:  T_TRADE.ACC_NUM, "
                        + "    gsn:      T_TRADE.GSN, "
                        + "    quantity: sum(T_TRADE.QTY) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_TRADE}#
                ->groupBy([acctNum: {row|$row.ACC_NUM}, k1__PRODUCT_ID: {row|$row.PRODUCT_ID}, \
                gsn: {row|$row.GSN}], [quantity: {row|$row.QTY}: {vals|sum($vals)}])
                ->map({row|^model::Position(acctNum = trustOne($row.acctNum), gsn = trustOne($row.gsn), \
                quantity = trustOne($row.quantity))})""");
    }

    @Test
    @DisplayName("groupByAggregatePmSplitsIntoSelectorAndAggregator (R4.1)")
    void groupByAggregatePmSplitsIntoSelectorAndAggregator() {
        // sum(QTY) splits into a selector lambda (row | $row.QTY) and an
        // aggregator lambda (vals | $vals -> sum()) on the ColSpec.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::P { k: String[1]; total: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T (K VARCHAR(10), QTY INTEGER) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::P: Relational { "
                        + "    ~groupBy([db::DB] T.K) "
                        + "    ~mainTable [db::DB] T "
                        + "    k:     T.K, "
                        + "    total: sum(T.QTY) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T}#
                ->groupBy([k: {row|$row.K}], [total: {row|$row.QTY}: {vals|sum($vals)}])
                ->map({row|^model::P(k = trustOne($row.k), total = trustOne($row.total))})""");
    }

    @Test
    @DisplayName("groupByPerRowFormulaOutsideKeyWithheld (R4.1, stage-1 withhold)")
    void groupByPerRowFormulaOutsideKeyRejected() {
        // PM `extra: T.K + '_x'` is a per-row formula, neither an
        // aggregate nor a declared groupBy key. The engine's compiler
        // ACCEPTS such a mapping (the extends/primaryKey corpus fixtures
        // map `id` beside ~groupBy(aName)); only a query reading the
        // property fails, on the database. The normalizer WITHHOLDS the
        // property (the Join-PM rule) and keeps the set — no poison.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::P { k: String[1]; extra: String[1]; total: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T (K VARCHAR(10), QTY INTEGER) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::P: Relational { "
                        + "    ~groupBy([db::DB] T.K) "
                        + "    ~mainTable [db::DB] T "
                        + "    k:     T.K, "
                        + "    extra: concat(T.K, '_x'), "
                        + "    total: sum(T.QTY) "
                        + "  } "
                        + ")");
        String exMsg = poisonReasons(parsed);
        assertTrue(exMsg.isEmpty(),
                () -> "the set must compile with the orphan PM withheld; got: " + exMsg);
    }

    @Test
    @DisplayName("groupByConstructorReadsRowByPmName (R4.1)")
    void groupByConstructorReadsRowByPmName() {
        // The terminal ^Class(...) reads each property as $row.<pmName>,
        // NOT as $row.<originalColumn>. The key ColSpec was aliased to
        // the PM name in applyGroupBy precisely so this dispatch works.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::P { k: String[1]; total: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T (K VARCHAR(10), QTY INTEGER) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::P: Relational { "
                        + "    ~groupBy([db::DB] T.K) "
                        + "    ~mainTable [db::DB] T "
                        + "    k:     T.K, "
                        + "    total: sum(T.QTY) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T}#
                ->groupBy([k: {row|$row.K}], [total: {row|$row.QTY}: {vals|sum($vals)}])
                ->map({row|^model::P(k = trustOne($row.k), total = trustOne($row.total))})""");
    }

    // ====================================================================
    // R2 — mapped-class index validation
    //
    // The normalizer builds a Set<String> of every class FQN that has a
    // ClassMapping somewhere in the model. Building this set ALSO enforces
    // the design's multi-set-id deferral: within ONE LegacyMappingDefinition, the
    // same class FQN must not appear in two ClassMappings.
    // ====================================================================

    @Test
    @DisplayName("R2: duplicate ClassMapping within one LegacyMappingDefinition is rejected")
    void duplicateClassMappingWithinOneMappingIsRejected() {
        // Two M2M ClassMappings, both targeting model::Person, in a single
        // LegacyMappingDefinition. Differ only by setId (one default, one named).
        // The deferred multi-set-id path should trip the index-build check.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::SrcA { name: String[1]; } "
                        + "Class model::SrcB { name: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Pure { ~src model::SrcA name: $src.name } "
                        + "  *model::Person[alt]: Pure { ~src model::SrcB name: $src.name } "
                        + ")");
        com.legend.error.ModelException ex = org.junit.jupiter.api.Assertions.assertThrows(
                com.legend.error.ModelException.class,
                () -> normalizeViaPipeline(parsed));
        // two roots: upstream's sentence since 2026-12-19 (legend-engine's MappingCompilerExtension), lite's own
        // words until then ("contains multiple ClassMappings")
        org.junit.jupiter.api.Assertions.assertEquals(com.legend.error.CompileKind.CLASS_MAPPING_ROOTS, ex.kind(),
                ex.getMessage());
        assertTrue(ex.getMessage().contains("'model::Person' is mapped by 2 set implementations and has 2 roots."),
                ex::getMessage);
    }

    /** Two tables of two databases name no main table: legend-pure's and legend-engine's first check is the tables',
     *  then the databases' (RelationalInstanceSetImplementationProcessor, RelationalCompilerExtension), the class its
     *  name (the BE audit 3's M5, 2026-11-21: lite checked the databases first and printed the class's path). */
    @Test
    void twoTablesOfTwoDatabasesNameNoMainTable_asUpstreamChecksTablesFirst() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class m::P { a: String[1]; b: String[1]; } "
                        + "\n###Relational\nDatabase s::DB1 ( Table T1 (A VARCHAR(10)) ) "
                        + "Database s::DB2 ( Table T2 (B VARCHAR(10)) ) "
                        + "\n###Mapping\nMapping s::M ( m::P : Relational { a: [s::DB1]T1.A, b: [s::DB2]T2.B } )");
        // the main table is inferred where a query reads the class (lazy work): asked here directly
        var rcm = (com.legend.model.ClassMapping.Relational) firstMapping(parsed).classMappings().get(0);
        com.legend.error.ModelException ex = java.util.Objects.requireNonNull(
                MappingNormalizer.mainTableByColumns(rcm, null).refusal());
        assertTrue(ex.getMessage().contains("Can't find the main table for class 'P'. Please specify a main table"
                + " using the ~mainTable directive."), ex.getMessage());
    }

    /** One table's name under two databases that each declare it is TWO tables, so no main table, as legend-pure's
     *  processor counts table objects; one table a database includes from another is ONE table under two databases,
     *  upstream's inconsistent definitions (the BE audit 5's M4(a), 2026-11-21: lite said the second for both). */
    @Test
    void oneTablesNameUnderTwoDatabases_isTwoTablesOrOne_asUpstreamCountsTables() {
        String cls = "Class m::P { a: String[1]; b: String[1]; } ";
        String map = "\n###Mapping\nMapping s::M ( m::P : Relational { a: [s::DB1]T.A, b: [s::DB2]T.B } )";
        ParsedModel two = com.legend.testing.Own.model(cls + "\n###Relational\nDatabase s::DB1 ( Table T (A VARCHAR(10),"
                + " B VARCHAR(10)) ) Database s::DB2 ( Table T (A VARCHAR(10), B VARCHAR(10)) ) " + map);
        ParsedModel one = com.legend.testing.Own.model(cls + "\n###Relational\nDatabase s::DB1 ( Table T (A VARCHAR(10),"
                + " B VARCHAR(10)) ) Database s::DB2 ( include s::DB1 ) " + map);
        for (var c : List.of(java.util.Map.entry(two, "Please specify a main table using the ~mainTable directive."),
                java.util.Map.entry(one, "Inconsistent database definitions for the mapping"))) {
            var rcm = (com.legend.model.ClassMapping.Relational) firstMapping(c.getKey()).classMappings().get(0);
            ModelBuilder model = ModelBuilder.from(new com.legend.model.ParsedModel(c.getKey().elements(),
                    c.getKey().imports()));
            com.legend.error.ModelException ex = java.util.Objects.requireNonNull(
                    MappingNormalizer.mainTableByColumns(rcm, model).refusal());
            assertTrue(ex.getMessage().contains("Can't find the main table for class 'P'. " + c.getValue()),
                    ex.getMessage());
        }
    }

    /** Audit 2026-09-15 P0-1 (proven by probe): the validation verdict was
     * keyed by the ClassMapping OBJECT, and the multi-hop association
     * injection rebuilds the sets it injects into — so an invalid set with
     * a two-hop association on it lost its verdict and was BOUND anyway. */
    private static ParsedModel invalidSetWithTwoHopAssociation() {
        return com.legend.testing.Own.model(
                "Class model::P { name: String[1]; } "
                        + "Class model::A { id: Integer[1]; } "
                        + "Class model::F { legalName: String[1]; } "
                        + "Association model::PF { persons: model::P[*]; firm: model::F[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table PT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50), A_ID INTEGER) "
                        + "  Table AT (ID INTEGER PRIMARY KEY, F_ID INTEGER) "
                        + "  Table FT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + "  Join P_A (PT.A_ID = AT.ID) "
                        + "  Join A_F (AT.F_ID = FT.ID) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  model::P: Relational { ~mainTable [db::DB] PT name: PT.NAME, nope: PT.NAME } "
                        + "  model::F: Relational { ~mainTable [db::DB] FT legalName: FT.NAME } "
                        + "  model::PF: Relational { AssociationMapping ( "
                        + "    firm: [db::DB] @P_A > @A_F, "
                        + "    persons: [db::DB] @A_F > @P_A "
                        + "  ) } "
                        + ")");
    }

    @Test
    @DisplayName("P0-1: an invalid set keeps its verdict across the multi-hop injection (module build poisons, never binds)")
    void invalidSetStaysWalledAcrossMultiHopInjection() {
        NormalizedModel normalized = normalizeViaPipeline(invalidSetWithTwoHopAssociation());
        String reasons = String.join(" ;; ", poisonsOf(normalized).values());
        assertTrue(reasons.contains("'nope'") && reasons.contains("[P, Any]"),
                () -> "Expected model::P's recorded reason to survive the injection; got: " + reasons);
        var md = canonicalMapping(normalized, "my::M");
        assertTrue(md.classBindings().stream().noneMatch(cb -> cb.classFqn().equals("model::P")),
                "an invalid set is withheld from the binding table");
        assertTrue(md.classBindings().stream().anyMatch(cb -> cb.classFqn().equals("model::F")),
                "the valid sibling set still binds");
    }

    @Test
    @DisplayName("P0-2: a strict build rejects the FIRST invalid set in declaration order, run after run")
    void strictBuildRejectsTheFirstInvalidSetInDeclarationOrder() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::P { name: String[1]; } "
                        + "Class model::F { legalName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table PT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + "  Table FT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  model::P: Relational { ~mainTable [db::DB] PT name: PT.NAME, nopeP: PT.NAME } "
                        + "  model::F: Relational { ~mainTable [db::DB] FT legalName: FT.NAME, nopeF: FT.NAME } "
                        + ")");
        for (int run = 0; run < 5; run++) {
            com.legend.error.ModelException ex = org.junit.jupiter.api.Assertions.assertThrows(
                    com.legend.error.ModelException.class, () -> normalizeStrict(parsed));
            assertTrue(ex.getMessage().contains("'nopeP'"),
                    () -> "Expected the first declared invalid set (model::P) every run; got: " + ex.getMessage());
        }
        // and a module build records BOTH, by set
        String reasons = String.join(" ;; ", poisonsOf(normalizeViaPipeline(parsed)).values());
        assertTrue(reasons.contains("'nopeP'") && reasons.contains("'nopeF'"),
                () -> "Expected both recorded reasons; got: " + reasons);
    }

    @Test
    @DisplayName("P2-2: root-ness is judged in the OWNING mapping's scope, so a route to an included sole set is the un-routed navigation")
    void rootnessIsJudgedInTheOwningScope() {
        // audit 2026-09-15 P2-2: the route's set was resolved THROUGH the
        // include closure while sole-ness was counted over the QUERYING
        // mapping's own sets — an included class with one unmarked set
        // counted zero, so the route classified as a pinned single instead
        // of the class's root. One owner now: ResolvedMapping.isRootOrSole.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::C { name: String[1]; } "
                        + "Class model::Firm { legalName: String[1]; members: model::C[*]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table CT (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER, NAME VARCHAR(50)) "
                        + "  Table FT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + "  Join F_C (FT.ID = CT.FIRM_ID) "
                        + ") "
                        + "\n###Mapping\nMapping inc::I ( "
                        + "  model::C[c1]: Relational { ~mainTable [db::DB] CT name: CT.NAME } "
                        + ") "
                        + "Mapping my::M ( include inc::I "
                        + "  *model::Firm: Relational { ~mainTable [db::DB] FT "
                        + "    legalName: FT.NAME, members[c1]: [db::DB] @F_C } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        assertTrue(poisonsOf(normalized).isEmpty(), () -> "poisons: " + poisonsOf(normalized));
        FunctionDefinition firm = normalized.elements().stream()
                .filter(e -> e instanceof FunctionDefinition f
                        && f.qualifiedName().equals("my::M$class$model::Firm"))
                .map(FunctionDefinition.class::cast).findFirst().orElseThrow();

        assertWritten(parsed, firm, """
                #>{db::DB.FT}#
                ->navigate(members: model::C.all(), {s, t|equal($s.ID, $t.FIRM_ID)})
                ->map({row|^model::Firm(legalName = trustOne($row.NAME), members = $row.members)})""");
    }

    @Test
    @DisplayName("P5-4: ~groupBy stage 2 — a class-typed Join PM navigates AFTER the aggregation")
    void groupByStageTwoNavigatesAboveTheAggregation() {
        // audit 2026-09-15 P5-4: every ~groupBy fixture was a flat single
        // table with no Join PM, and the near-miss used a JoinTerminalColumn
        // (which the stage-2 loop skips) — the whole deferred-navigate block
        // could be deleted and the suite stayed green.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Rep { name: String[1]; } "
                        + "Class model::Sale { region: String[1]; total: Integer[1]; "
                        + "                    rep: model::Rep[0..1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_SALE (REGION VARCHAR(50), AMOUNT INTEGER, REP_ID INTEGER) "
                        + "  Table T_REP (ID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + "  Join S_R (T_SALE.REP_ID = T_REP.ID) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Sale: Relational { "
                        + "    ~groupBy([db::DB] T_SALE.REGION, [db::DB] T_SALE.REP_ID) "
                        + "    ~mainTable [db::DB] T_SALE "
                        + "    region: T_SALE.REGION, "
                        + "    total: sum([db::DB] T_SALE.AMOUNT), "
                        + "    rep: [db::DB] @S_R "
                        + "  } "
                        + "  *model::Rep: Relational { ~mainTable [db::DB] T_REP name: T_REP.NAME } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        assertTrue(poisonsOf(normalized).isEmpty(), () -> "poisons: " + poisonsOf(normalized));
        FunctionDefinition fn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Sale")).findFirst().orElseThrow();

        assertWritten(parsed, fn, """
                #>{db::DB.T_SALE}#
                ->groupBy([region: {row|$row.REGION}, k1__REP_ID: {row|$row.REP_ID}], \
                [total: {row|$row.AMOUNT}: {vals|sum($vals)}])
                ->navigate(rep: model::Rep.all(), {s, t|equal($s.k1__REP_ID, $t.ID)})
                ->map({row|^model::Sale(region = trustOne($row.region), total = trustOne($row.total), \
                rep = $row.rep)})""");
    }

    @Test
    @DisplayName("P5-4: an (INNER) mapping ~filter row-explodes through a projected subselect")
    void innerMappingFilterRowExplodes() {
        // audit 2026-09-15 P5-4: the only (INNER) filter in the suite was a
        // grammar round-trip that never reached the normalizer.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Firm { legalName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table FT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + "  Table PT (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER, ACTIVE INTEGER) "
                        + "  Join F_P (FT.ID = PT.FIRM_ID) "
                        + "  Filter ActivePerson ( PT.ACTIVE = 1 ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Firm: Relational { "
                        + "    ~filter [db::DB] (INNER) @F_P | [db::DB] ActivePerson "
                        + "    ~mainTable [db::DB] FT "
                        + "    legalName: FT.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.FT}#
                ->join(F_P: #>{db::DB.PT}#, {s, t|equal($s.ID, $t.FIRM_ID)})
                ->filter({irow|equal(trustOne($irow.F_P.ACTIVE), 1)})
                ->project([ID: {vd|$vd.ID}, NAME: {vd|$vd.NAME}])
                ->map({row|^model::Firm(legalName = trustOne($row.NAME))})""");
    }

    @Test
    @DisplayName("an (INNER) ~filter a null passes keeps its join's condition; one a null fails needs none")
    void innerMappingFilterKeepsToTheRowsItsJoinFinds() {
        for (Map.Entry<String, String> filter : Map.of("isNull(PT.ACTIVE)", "and", "PT.ACTIVE is null", "and",
                "coalesce(PT.ACTIVE, 1) = 1", "and", "PT.ACTIVE = 1 or PT.ID is null", "and", "PT.ACTIVE = 1", "equal",
                "PT.ACTIVE <> 1", "notEqualAnsi", "PT.ACTIVE = 1 or PT.ID = 2", "or").entrySet()) {
            ParsedModel parsed = com.legend.testing.Own.model("""
                    Class model::Firm { legalName: String[1]; }
                    ###Relational
                    Database db::DB
                    (
                        Table FT (ID INTEGER PRIMARY KEY, NAME VARCHAR(50))
                        Table PT (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER, ACTIVE INTEGER)
                        Join F_P (FT.ID = PT.FIRM_ID)
                        Filter Kept (PT.ACTIVE = 1)
                    )
                    ###Mapping
                    Mapping my::M
                    (
                        *model::Firm: Relational
                        {
                            ~filter [db::DB] (INNER) @F_P | [db::DB] Kept
                            ~mainTable [db::DB] FT
                            legalName: FT.NAME
                        }
                    )
                    """.replace("PT.ACTIVE = 1", filter.getKey()));

            String kept = written(parsed).get(0).lines()
                    .filter(step -> step.startsWith("->filter(")).findFirst().orElseThrow();
            assertTrue(kept.startsWith("->filter({irow|" + filter.getValue() + "("), kept);
        }
    }

    @Test
    @DisplayName("P5-4: a union's key threads are named <column>_<ordinal>, one per member")
    void unionKeyThreadsAreNamedByOrdinal() {
        // audit 2026-09-15 P5-4: unionKeyThreads had ZERO assertions; the
        // name appeared in test sources only inside a comment.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table P1 (PID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + "  Table P2 (QID INTEGER PRIMARY KEY, NAME VARCHAR(50)) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  model::Person[p1]: Relational { ~mainTable [db::DB] P1 name: P1.NAME } "
                        + "  model::Person[p2]: Relational { ~mainTable [db::DB] P2 name: P2.NAME } "
                        + "  *model::Person: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(p1, p2) } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        var md = canonicalMapping(normalized, "my::M");
        List<com.legend.model.KeyThread> threads =
                md.facts().unionKeyThreads().get("model::Person");
        assertTrue(threads != null && !threads.isEmpty(), "the union stamps its key threads");
        assertEquals(List.of("PID_0", "QID_1"),
                threads.stream().map(com.legend.model.KeyThread::name).toList(),
                "each member's primary key threads as <column>_<member ordinal> (the engine's"
                        + " _N key-column suffix)");
        assertEquals(List.of(0, 1),
                threads.stream().map(com.legend.model.KeyThread::ordinal).toList());
        assertEquals(List.of("PID", "QID"),
                threads.stream().map(com.legend.model.KeyThread::column).toList());
    }

    @Test
    @DisplayName("M4: one property name routed under two owners is refused where read, never first-owner-wins")
    void routedPropertyUnderTwoOwnersIsRefusedWhereRead() {
        // Firm routes `employees` at the top (owner Firm) AND inside the
        // embedded `address` block (owner Address, whose class also has an
        // `employees` property). The class mapping's routes are keyed by
        // property name, so the collector cannot hold both owners: the
        // model compiles, and each owner's property is lite's gap.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person  { name: String[1]; } "
                        + "Class model::Address { street: String[1]; employees: model::Person[*]; } "
                        + "Class model::Firm    { legalName: String[1]; employees: model::Person[*];"
                        + "                        address: model::Address[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(50), STREET VARCHAR(50)) "
                        + "  Table T_PERSON (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Firm_Person (T_FIRM.ID = T_PERSON.FIRM_ID) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  model::Person[p1]: Relational { ~mainTable [db::DB] T_PERSON name: T_PERSON.NAME } "
                        + "  model::Person[p2]: Relational { ~mainTable [db::DB] T_PERSON name: T_PERSON.NAME } "
                        + "  *model::Person: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(p1, p2) } "
                        + "  *model::Firm: Relational { "
                        + "    ~mainTable [db::DB] T_FIRM "
                        + "    legalName: T_FIRM.NAME, "
                        + "    employees[p1]: [db::DB]@Firm_Person, "
                        + "    address ( "
                        + "      street: T_FIRM.STREET, "
                        + "      employees[p2]: [db::DB]@Firm_Person "
                        + "    ) "
                        + "  } "
                        + ")");
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> normalizeStrict(parsed));
        String reason = unsupported(parsed);
        assertEquals(3, reason.split("'employees' is routed under two owners", -1).length,
                () -> "Expected the two-owner fact on both properties; got: " + reason);
        assertTrue(reason.contains("model::Firm") && reason.contains("model::Address"),
                () -> "Expected both owners named; got: " + reason);
    }

    @Test
    @DisplayName("R2: same class mapped in two distinct LegacyMappingDefinitions is allowed")
    void sameClassInTwoMappingsIsAllowed() {
        // Each LegacyMappingDefinition is its own setId namespace; mapping the
        // same class from two LegacyMappingDefinitions is a legitimate setup
        // (e.g. test vs prod). The R2 index is a Set, idempotent on union.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::SrcA { name: String[1]; } "
                        + "Class model::SrcB { name: String[1]; } "
                        + "\n###Mapping\nMapping my::MA ( "
                        + "  *model::Person: Pure { ~src model::SrcA name: $src.name } "
                        + ") "
                        + "Mapping my::MB ( "
                        + "  *model::Person: Pure { ~src model::SrcB name: $src.name } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        // Both mappings get a synth; nothing thrown. Each lifts a distinct
        // FQN, both ordinary top-level elements.
        List<FunctionDefinition> lifted = liftedFunctions(normalized);
        assertEquals(2, lifted.size(),
                "Both LegacyMappingDefinitions should produce one synth each");
        assertEquals(java.util.Set.of("my::MA$class$model::Person", "my::MB$class$model::Person"),
                lifted.stream().map(FunctionDefinition::qualifiedName)
                        .collect(Collectors.toSet()));
    }

    @Test
    @DisplayName("same simple name, different packages, one mapping: lifted FQNs do NOT collide")
    void sameSimpleNameDifferentPackagesDoNotCollide() {
        // The lifted FQN embeds the FULL class FQN, so a::Person and b::Person
        // mapped in the SAME mapping lift to distinct functions. A simple-name
        // scheme (<mapping>$class$Person) would collapse both to one FQN and
        // silently drop a mapping from findFunction — the injectivity bug the
        // full-FQN encoding rules out by construction (CLEAN_SHEET_INVERSION §3).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class a::Person { name: String[1]; } "
                        + "Class b::Person { name: String[1]; } "
                        + "Class src::RawA { name: String[1]; } "
                        + "Class src::RawB { name: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *a::Person: Pure { ~src src::RawA name: $src.name } "
                        + "  *b::Person: Pure { ~src src::RawB name: $src.name } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        List<FunctionDefinition> lifted = liftedFunctions(normalized);
        assertEquals(java.util.Set.of("my::M$class$a::Person", "my::M$class$b::Person"),
                lifted.stream().map(FunctionDefinition::qualifiedName)
                        .collect(Collectors.toSet()),
                "two same-simple-name classes must lift to distinct, non-colliding FQNs");
        // Both resolve independently through the one findFunction index.
        ModelBuilder mb = ModelBuilder.from(new com.legend.model.ParsedModel(normalized.elements(), normalized.imports()));
        assertEquals(1, mb.findFunction("my::M$class$a::Person").size());
        assertEquals(1, mb.findFunction("my::M$class$b::Person").size());
    }

    // ====================================================================
    // AssociationMapping → legacyAssocPredicate  —  doc §5.6.1
    //
    // A Relational AssociationMapping synthesizes one
    // (A[1], B[1]) -> Boolean[1] predicate function whose body wraps the
    // join condition in legacyAssocPredicate(a, b, {srcRow, tgtRow|cond}).
    // ====================================================================

    @Test
    @DisplayName("associationMapping_singleHop_emitsLegacyAssocPredicate")
    void associationMapping_singleHop_emitsLegacyAssocPredicate() {
        // Association ends: firm -> model::Firm (end1 = classA),
        //                   person -> model::Person (end2 = classB).
        // classA's main table (T_FIRM) is the predicate's source row; the
        // join's other table (T_PERSON) is the target row.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Firm   { id: Integer[1]; } "
                        + "Class model::Person { firmId: Integer[1]; } "
                        + "Association model::Person_Firm { "
                        + "  firm: model::Firm[1]; person: model::Person[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_FIRM   (ID INTEGER) "
                        + "  Table T_PERSON (FIRM_ID INTEGER) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Firm: Relational { ~mainTable [db::DB] T_FIRM  id: T_FIRM.ID } "
                        + "  *model::Person: Relational { ~mainTable [db::DB] T_PERSON  firmId: T_PERSON.FIRM_ID } "
                        + "  model::Person_Firm: Relational { AssociationMapping ( "
                        + "    firm: [db::DB] @Person_Firm "
                        + "  ) } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition assocFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person_Firm"))
                .findFirst().orElseThrow();

        // Signature: (a: model::Firm[1], b: model::Person[1]) -> Boolean[1].
        assertEquals(2, assocFn.parameters().size());
        assertEquals("a", assocFn.parameters().get(0).name());
        assertEquals("model::Firm",
                ((com.legend.protocol.TypeExpression.NameRef) assocFn.parameters().get(0).type()).name());
        assertEquals("b", assocFn.parameters().get(1).name());
        assertEquals("model::Person",
                ((com.legend.protocol.TypeExpression.NameRef) assocFn.parameters().get(1).type()).name());
        assertEquals("meta::pure::metamodel::type::Boolean",
                ((com.legend.protocol.TypeExpression.NameRef) assocFn.returnType()).name());

        assertWritten(parsed, assocFn, """
                legacyAssocPredicate($a, $b, #>{db::DB.T_FIRM}#, #>{db::DB.T_PERSON}#, {srcRow, \
                tgtRow|equal($tgtRow.FIRM_ID, $srcRow.ID)})""");
    }

    // ====================================================================
    // ~primaryKey is parsed but NOT lowered  —  doc §5.3.6
    // ====================================================================

    @Test
    @DisplayName("primaryKey_isParsedButNotLowered")
    void primaryKey_isParsedButNotLowered() {
        // ~primaryKey is object-identity metadata in the engine (used at
        // graph-fetch time, never as a row-level DISTINCT in the query;
        // HelperRelationalBuilder.processRelationalPrimaryKey). lite has no
        // graph-fetch consumer yet, so it is parsed but produces no pipeline
        // step: the body is just tableReference -> map, with no distinct /
        // distinctBy between source and map.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Trade { acct: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_TRADE (ACC_NUM VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Trade: Relational { "
                        + "    ~primaryKey([db::DB] T_TRADE.ACC_NUM) "
                        + "    ~mainTable [db::DB] T_TRADE "
                        + "    acct: T_TRADE.ACC_NUM "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        // ~primaryKey is still parsed onto the ClassMapping.
        var rcm = (com.legend.model.ClassMapping.Relational)
                firstMapping(parsed).classMappings().get(0);
        assertEquals(1, rcm.primaryKey().size(),
                "~primaryKey is parsed onto the ClassMapping");

        assertWritten(parsed, fn, """
                #>{db::DB.T_TRADE}#
                ->map({row|^model::Trade(acct = trustOne($row.ACC_NUM))})""");
    }

    // ====================================================================
    // M2M ~src chain cycle detection  —  doc §5.5
    // ====================================================================

    @Test
    @DisplayName("m2mSrcChainCycle_rejected")
    void m2mSrcChainCycle_rejected() {
        // A.~src = B and B.~src = A forms a circular source chain; the
        // normalizer's DFS must reject it with a clear diagnostic.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::A { x: String[1]; } "
                        + "Class model::B { x: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::A: Pure { ~src model::B  x: $src.x } "
                        + "  *model::B: Pure { ~src model::A  x: $src.x } "
                        + ")");
        com.legend.error.ModelException ex = org.junit.jupiter.api.Assertions.assertThrows(
                com.legend.error.ModelException.class,
                () -> normalizeStrict(parsed));
        assertTrue(String.valueOf(ex.getMessage()).contains("Circular M2M"),
                () -> "Expected circular-M2M diagnostic; got: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("model::A") && ex.getMessage().contains("model::B"),
                () -> "Expected both classes named in the cycle; got: " + ex.getMessage());
    }

    // ====================================================================
    // PM-name validation  —  a PM must target a declared property
    // ====================================================================

    @Test
    @DisplayName("pmName_notDeclaredOnClass_rejected")
    void pmName_notDeclaredOnClass_rejected() {
        // PM 'bogus' has no corresponding property on model::Person. The
        // normalizer rejects it (a +local would be exempt; this is not one).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (NAME VARCHAR(50), AGE INTEGER) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    name:  T_PERSON.NAME, "
                        + "    bogus: T_PERSON.AGE "
                        + "  } "
                        + ")");
        String exMsg = poisonReasons(parsed);
        assertTrue(exMsg.contains("bogus"),
                () -> "Expected error to name the offending PM; got: " + exMsg);
        assertTrue(exMsg.contains("Can't find property 'bogus' in [Person, Any]"),
                () -> "Expected legend-engine's sentence for a property the class does not have; got: " + exMsg);
    }

    // ====================================================================
    // View-backed mapping  —  doc §5.3.7
    //
    // A ~mainTable that resolves to a View expands as a macro: PMs that
    // reference view columns are rewritten to the underlying physical
    // expression, and view-level ~filter/~distinct/~groupBy layer onto
    // the pipeline.
    // ====================================================================

    @Test
    @DisplayName("viewBackedMapping_rewritesColumnsAndMergesViewDistinct")
    void viewBackedMapping_rewritesColumnsAndMergesViewDistinct() {
        // ~mainTable resolves to View V_PERSON. The PM `name: V_PERSON.pname`
        // rewrites through the view's column mapping (pname -> T_PERSON.NAME),
        // and the view-level ~distinct layers a distinct() into the pipeline.
        // Engine parity: the source is the view's inferred underlying physical
        // table (T_PERSON), not the view name.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50)) "
                        + "  View V_PERSON ( ~distinct  pname: T_PERSON.NAME ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] V_PERSON "
                        + "    name: V_PERSON.pname "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->project([pname: {vr|$vr.NAME}])
                ->distinct([pname])
                ->map({row|^model::Person(name = trustOne($row.pname))})""");
    }

    @Test
    @DisplayName("viewWithMultipleRootTables_throws")
    void viewWithMultipleRootTables_throws() {
        // A view whose columns name two different tables has no single root: refused in the upstream compilers'
        // sentence, the view's record's (ViewRecord; until 2026-12-20 lite's own words, "a view must resolve to a
        // single root table").
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Mix { a: String[1]; b: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_A (X VARCHAR(50)) "
                        + "  Table T_B (Y VARCHAR(50)) "
                        + "  View V_MIX ( a: T_A.X, b: T_B.Y ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Mix: Relational { "
                        + "    ~mainTable [db::DB] V_MIX "
                        + "    a: V_MIX.a, "
                        + "    b: V_MIX.b "
                        + "  } "
                        + ")");
        String exMsg = poisonReasons(parsed);
        assertTrue(exMsg.contains("View: V_MIX contains multiple main tables: [T_A,T_B]"),
                () -> "Expected a multi-root-table diagnostic naming V_MIX; got: "
                        + exMsg);
    }

    @Test
    @DisplayName("viewWithOnlyJoinBackedColumns_infersRootFromJoin")
    void viewWithOnlyJoinBackedColumns_infersRootFromJoin() {
        // Every view column navigates a join — the view's root is the
        // FIRST join's OTHER side (the table the chain departs FROM):
        // @Person_Firm connects T_PERSON to the terminal T_FIRM, so the
        // root is T_PERSON (engine inferMainTable; the corpus
        // PersonViewWithDistinct shape). The mapping normalizes cleanly.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::J { fname: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  View V_ALLJOIN ( fname: @Person_Firm | T_FIRM.LEGAL_NAME ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::J: Relational { "
                        + "    ~mainTable [db::DB] V_ALLJOIN "
                        + "    fname: V_ALLJOIN.fname "
                        + "  } "
                        + ")");
        String exMsg = poisonReasons(parsed);
        assertTrue(exMsg.isEmpty(),
                () -> "Expected the join-only view to normalize (root inferred"
                        + " from the join's other side); got: " + exMsg);
    }

    @Test
    @DisplayName("viewColumnBackedByJoin_rewritesToJoinTerminalColumn")
    void viewColumnBackedByJoin_rewritesToJoinTerminalColumn() {
        // A view column whose expression is a JoinNavigation with a column
        // terminal (@Person_Firm | T_FIRM.LEGAL_NAME) rewrites a referencing
        // PM into a JoinTerminalColumn: the pipeline emits a join() step over
        // the inferred root table (T_PERSON), and the property reads the
        // terminal column off the joined sub-row.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; firmName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, LEGAL_NAME VARCHAR(50)) "
                        + "  Join Person_Firm( T_PERSON.FIRM_ID = T_FIRM.ID ) "
                        + "  View V_PERSON ( "
                        + "    pname:     T_PERSON.NAME, "
                        + "    pfirmName: @Person_Firm | T_FIRM.LEGAL_NAME "
                        + "  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] V_PERSON "
                        + "    name:     V_PERSON.pname, "
                        + "    firmName: V_PERSON.pfirmName "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Firm: #>{db::DB.T_FIRM}#, {s, t|equal($s.FIRM_ID, $t.ID)})
                ->project([pname: {vr|$vr.NAME}, pfirmName: {vr|$vr.Person_Firm.LEGAL_NAME}])
                ->map({row|^model::Person(name = trustOne($row.pname), firmName = trustOne($row.pfirmName))})""");
    }

    @Test
    @DisplayName("viewFilterAndMappingFilterAndDistinct_allThreeSurvive")
    void viewFilterAndMappingFilterAndDistinct_allThreeSurvive() {
        // AUDIT_2026_07 §16 probe — REFUTED and pinned: ~distinct wraps the
        // SOURCE pipeline (pre-map row dedup), not the map terminal, so the
        // both-filters layering composes with it. Sequencing: view filter ->
        // distinct (the view's contract) -> mapping filter -> map.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; age: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), AGE INTEGER, ACTIVE INTEGER) "
                        + "  Filter ActiveFilter ( T_PERSON.ACTIVE = 1 ) "
                        + "  Filter AdultFilter  ( T_PERSON.AGE > 18 ) "
                        + "  View V_PERSON ( "
                        + "    ~filter [db::DB] ActiveFilter "
                        + "    ~distinct "
                        + "    pname: T_PERSON.NAME, "
                        + "    page:  T_PERSON.AGE "
                        + "  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~filter [db::DB] AdultFilter "
                        + "    ~mainTable [db::DB] V_PERSON "
                        + "    name: V_PERSON.pname, "
                        + "    age:  V_PERSON.page "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->filter({vr|equal(trustOne($vr.ACTIVE), 1)})
                ->project([pname: {vr|$vr.NAME}, page: {vr|$vr.AGE}])
                ->distinct([pname, page])
                ->filter({row|greaterThan(trustOne($row.page), 18)})
                ->map({row|^model::Person(name = trustOne($row.pname), age = trustOne($row.page))})""");
    }

    @Test
    @DisplayName("mapping ~filter over a grouped class pipeline lands BELOW the groupBy (WHERE, not HAVING)")
    void viewFilterAndMappingFilterAndGroupBy_filterBelowAggregation() {
        // Audit 18 finding 6: the engine evaluates the view filter AND the
        // mapping filter both in WHERE position, BEFORE aggregation.
        // Layering the mapping filter over the grouped relation silently
        // turned WHERE amount > 10 into HAVING sum(amount) > 10 whenever a
        // grouped column kept the filtered physical name.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Sale { region: String[1]; amount: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_SALE (REGION VARCHAR(50), AMOUNT INTEGER, ACTIVE INTEGER) "
                        + "  Filter ActiveFilter ( T_SALE.ACTIVE = 1 ) "
                        + "  Filter BigFilter    ( T_SALE.AMOUNT > 10 ) "
                        + "  View V_SALE ( "
                        + "    ~filter [db::DB] ActiveFilter "
                        + "    vregion: T_SALE.REGION, "
                        + "    vamount: T_SALE.AMOUNT "
                        + "  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Sale: Relational { "
                        + "    ~filter [db::DB] BigFilter "
                        + "    ~groupBy([db::DB] T_SALE.REGION) "
                        + "    ~mainTable [db::DB] V_SALE "
                        + "    region: V_SALE.vregion, "
                        + "    amount: sum(T_SALE.AMOUNT) "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_SALE}#
                ->filter({vr|equal(trustOne($vr.ACTIVE), 1)})
                ->project([vregion: {vr|$vr.REGION}, vamount: {vr|$vr.AMOUNT}])
                ->filter({row|greaterThan(trustOne($row.vamount), 10)})
                ->groupBy([region: {row|$row.vregion}], [amount: {row|$row.vamount}: {vals|sum($vals)}])
                ->map({row|^model::Sale(region = trustOne($row.region), amount = trustOne($row.amount))})""");
    }

    @Test
    @DisplayName("viewFilterAndMappingFilter_layerBothFilters")
    void viewFilterAndMappingFilter_layerBothFilters() {
        // A view carries its own ~filter AND the class mapping adds another
        // ~filter. Both must survive: the engine sequences the view filter
        // first, then the mapping filter, over the physical table rows. The
        // pipeline therefore nests two filter() steps over tableReference.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; age: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (NAME VARCHAR(50), AGE INTEGER, ACTIVE INTEGER) "
                        + "  Filter ActiveFilter ( T_PERSON.ACTIVE = 1 ) "
                        + "  Filter AdultFilter  ( T_PERSON.AGE > 18 ) "
                        + "  View V_PERSON ( "
                        + "    ~filter [db::DB] ActiveFilter "
                        + "    pname: T_PERSON.NAME, "
                        + "    page:  T_PERSON.AGE "
                        + "  ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~filter [db::DB] AdultFilter "
                        + "    ~mainTable [db::DB] V_PERSON "
                        + "    name: V_PERSON.pname, "
                        + "    age:  V_PERSON.page "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->filter({vr|equal(trustOne($vr.ACTIVE), 1)})
                ->project([pname: {vr|$vr.NAME}, page: {vr|$vr.AGE}])
                ->filter({row|greaterThan(trustOne($row.page), 18)})
                ->map({row|^model::Person(name = trustOne($row.pname), age = trustOne($row.page))})""");
    }

    @Test
    @DisplayName("viewGroupBy_layersGroupByStep")
    void viewGroupBy_layersGroupByStep() {
        // A view-level ~groupBy is merged into the effective mapping and
        // emitted as a groupBy() pipeline step over the inferred root table.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::G { k: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T (K VARCHAR(10), V VARCHAR(10)) "
                        + "  View V_G ( ~groupBy([db::DB] T.K)  vk: T.K ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::G: Relational { "
                        + "    ~mainTable [db::DB] V_G "
                        + "    k: V_G.vk "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T}#
                ->groupBy([vk: {vr|$vr.K}], [])
                ->map({row|^model::G(k = trustOne($row.vk))})""");
    }

    @Test
    @DisplayName("chainAliasCollision_singleJoinNamedLikeChainPrefix")
    void chainAliasCollision_singleJoinNamedLikeChainPrefix() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { endName: String[1]; otherName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_ROOT  (MID_ID INTEGER, OTHER_ID INTEGER) "
                        + "  Table T_MID   (ID INTEGER, END_ID INTEGER) "
                        + "  Table T_END   (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Table T_OTHER (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join A    ( T_ROOT.MID_ID = T_MID.ID ) "
                        + "  Join B    ( T_MID.END_ID = T_END.ID ) "
                        + "  Join A__B ( T_ROOT.OTHER_ID = T_OTHER.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_ROOT "
                        + "    endName:   [db::DB] @A > @B | T_END.NAME, "
                        + "    otherName: [db::DB] @A__B | T_OTHER.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);
        Set<String> tables = new TreeSet<>();

        assertWritten(parsed, fn, """
                #>{db::DB.T_ROOT}#
                ->join(A: #>{db::DB.T_MID}#, {s, t|equal($s.MID_ID, $t.ID)})
                ->join(A__B: #>{db::DB.T_END}#, {s, t|equal($s.A.END_ID, $t.ID)})
                ->join(A__B__2: #>{db::DB.T_OTHER}#, {s, t|equal($s.OTHER_ID, $t.ID)})
                ->map({row|^model::Person(endName = trustOne($row.A__B.NAME), \
                otherName = trustOne($row.A__B__2.NAME))})""");
    }

    // ====================================================================
    // Multi-hop AssociationMapping → per-end navigation (Option A).
    //
    // A (A,B)->Boolean predicate cannot bind the intermediate physical row
    // of a join chain. Instead the multi-hop end is injected as a class-typed
    // Join PM on its owning class and flows through the same emitJoinChain
    // machinery as a class-typed property mapping: intermediate hops become
    // join() steps, the final hop a legacyNavigate(~prop). No standalone
    // predicate function is emitted. See docs/MAPPING_LEGACY_TO_FUNCTION.md §5.6.1b.
    // ====================================================================

    @Test
    @DisplayName("multiHopAssociation_injectedAsPerEndNavigation")
    void multiHopAssociation_injectedAsPerEndNavigation() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::City   { name: String[1]; } "
                        + "Class model::Person { x: Integer[1]; } "
                        + "Association model::Person_City { "
                        + "  person: model::Person[1]; city: model::City[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (ADDR_ID INTEGER) "
                        + "  Table T_ADDR   (ID INTEGER, CITY_ID INTEGER) "
                        + "  Table T_CITY   (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_Address( T_PERSON.ADDR_ID = T_ADDR.ID ) "
                        + "  Join Address_City( T_ADDR.CITY_ID = T_CITY.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::City:   Relational { ~mainTable [db::DB] T_CITY    name: T_CITY.NAME } "
                        + "  *model::Person: Relational { ~mainTable [db::DB] T_PERSON  x: T_PERSON.ADDR_ID } "
                        + "  model::Person_City: Relational { AssociationMapping ( "
                        + "    city: [db::DB] @Person_Address > @Address_City "
                        + "  ) } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);

        // The `city` end is owned by Person (the opposite end's target), so it
        // is injected into Person's realizing function as a class-typed Join.
        FunctionDefinition personFn = liftedFunctions(normalized).stream()
                .filter(f -> f.qualifiedName().endsWith("::Person"))
                .findFirst().orElseThrow();

        assertWritten(parsed, personFn, """
                #>{db::DB.T_PERSON}#
                ->join(Person_Address: #>{db::DB.T_ADDR}#, {s, t|equal($s.ADDR_ID, $t.ID)})
                ->navigate(city: model::City.all(), {s, t|equal($s.Person_Address.CITY_ID, $t.ID)})
                ->map({row|^model::Person(x = trustOne($row.ADDR_ID), city = $row.city)})""");
    }

    // ====================================================================
    // Inherited-property resolution (L1)
    //
    // A PM may target a property declared on a SUPERCLASS; validation and
    // type resolution must walk the generalization chain.
    // ====================================================================

    @Test
    @DisplayName("inheritedProperty_isAcceptedByValidation")
    void inheritedProperty_isAcceptedByValidation() {
        // model::Person extends model::Base; the `id` PM targets the
        // inherited property. Pre-fix this threw "not declared".
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Base { id: Integer[1]; } "
                        + "Class model::Person extends model::Base { name: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T_PERSON (ID INTEGER, NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    id:   T_PERSON.ID, "
                        + "    name: T_PERSON.NAME "
                        + "  } "
                        + ")");
        NormalizedModel normalized = normalizeViaPipeline(parsed);
        FunctionDefinition fn = soleSynth(normalized);

        assertWritten(parsed, fn, """
                #>{db::DB.T_PERSON}#
                ->map({row|^model::Person(id = trustOne($row.ID), name = trustOne($row.NAME))})""");
    }

    // ====================================================================
    // extends [parentSetId]  —  doc §5.2.3
    //
    // A child Relational binding absorbs the parent set's property mappings
    // (resolved by setId), child overriding on property-name conflict;
    // multi-level extends resolves recursively. The parent's ~mainTable is
    // NOT auto-copied (the child declares its own).
    // ====================================================================

    @Test
    @DisplayName("extends_mergesInheritedPropertyMappings")
    void extends_mergesInheritedPropertyMappings() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::Employee extends model::Person { salary: Integer[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T (NAME VARCHAR(50), SAL INTEGER) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  model::Person[person]: Relational { "
                        + "    ~mainTable [db::DB] T  name: T.NAME "
                        + "  } "
                        + "  *model::Employee[emp] extends [person]: Relational { "
                        + "    ~mainTable [db::DB] T  salary: T.SAL "
                        + "  } "
                        + ")");

        assertWritten(parsed, "::Employee", """
                #>{db::DB.T}#
                ->map({row|^model::Employee(name = trustOne($row.NAME), salary = trustOne($row.SAL))})""");
    }

    @Test
    @DisplayName("extends_childOverridesParentOnPropertyNameConflict")
    void extends_childOverridesParentOnPropertyNameConflict() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { name: String[1]; } "
                        + "Class model::Employee extends model::Person { } "
                        + "\n###Relational\nDatabase db::DB ( Table T (NAME VARCHAR(50), FULL_NAME VARCHAR(50)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  model::Person[person]: Relational { "
                        + "    ~mainTable [db::DB] T  name: T.NAME "
                        + "  } "
                        + "  *model::Employee[emp] extends [person]: Relational { "
                        + "    ~mainTable [db::DB] T  name: T.FULL_NAME "
                        + "  } "
                        + ")");

        assertWritten(parsed, "::Employee", """
                #>{db::DB.T}#
                ->map({row|^model::Employee(name = trustOne($row.FULL_NAME))})""");
    }

    @Test
    @DisplayName("extends_multiLevelResolvesRecursively")
    void extends_multiLevelResolvesRecursively() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::A { pa: String[1]; } "
                        + "Class model::B extends model::A { pb: String[1]; } "
                        + "Class model::C extends model::B { pc: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T (PA VARCHAR(9), PB VARCHAR(9), PC VARCHAR(9)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  model::A[a]: Relational { ~mainTable [db::DB] T  pa: T.PA } "
                        + "  model::B[b] extends [a]: Relational { ~mainTable [db::DB] T  pb: T.PB } "
                        + "  *model::C[c] extends [b]: Relational { ~mainTable [db::DB] T  pc: T.PC } "
                        + ")");

        assertWritten(parsed, "::C", """
                #>{db::DB.T}#
                ->map({row|^model::C(pa = trustOne($row.PA), pb = trustOne($row.PB), pc = trustOne($row.PC))})""");
    }

    @Test
    @DisplayName("extends_unknownParentSetIdThrows")
    void extends_unknownParentSetIdThrows() {
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Employee { x: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( Table T (X VARCHAR(9)) ) "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Employee[emp] extends [nope]: Relational { "
                        + "    ~mainTable [db::DB] T  x: T.X "
                        + "  } "
                        + ")");
        com.legend.error.ModelException ex = org.junit.jupiter.api.Assertions.assertThrows(
                com.legend.error.ModelException.class,
                () -> normalizeStrict(parsed));
        assertTrue(String.valueOf(ex.getMessage()).contains("nope"),
                () -> "Expected the unknown parent set id to be named; got: " + ex.getMessage());
    }

    // ====================================================================
    // Physical-table-name row-scope clash
    //
    // The row scope is keyed by physical table name. When a join chain
    // reaches the SAME non-main table through more than one path, two
    // distinct sub-rows share that table name. A join-terminal column pins
    // its own sub-row (and still resolves), but a BARE column reference to
    // that table is irreducibly ambiguous and must fail loudly rather than
    // silently resolve to an arbitrary sub-row (AGENTS.md invariant 4).
    // ====================================================================

    @Test
    @DisplayName("sameTableTwoJoins_terminalColumnsPinTheirOwnSubRow")
    void sameTableTwoJoins_terminalColumnsPinTheirOwnSubRow() {
        // Two FKs to T_FIRM => two sub-rows of the same table. Each
        // join-terminal column reads from its own slot; no ambiguity.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { primaryFirmName: String[1]; secondaryFirmName: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (PRIMARY_FIRM_ID INTEGER, SECONDARY_FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_PrimaryFirm  ( T_PERSON.PRIMARY_FIRM_ID   = T_FIRM.ID ) "
                        + "  Join Person_SecondaryFirm( T_PERSON.SECONDARY_FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    primaryFirmName:   [db::DB] @Person_PrimaryFirm   | T_FIRM.NAME, "
                        + "    secondaryFirmName: [db::DB] @Person_SecondaryFirm | T_FIRM.NAME "
                        + "  } "
                        + ")");

        assertWritten(parsed, "::Person",
                """
                #>{db::DB.T_PERSON}#
                ->join(Person_PrimaryFirm: #>{db::DB.T_FIRM}#, {s, t|equal($s.PRIMARY_FIRM_ID, $t.ID)})
                ->join(Person_SecondaryFirm: #>{db::DB.T_FIRM}#, {s, t|equal($s.SECONDARY_FIRM_ID, $t.ID)})
                ->map({row|^model::Person(primaryFirmName = trustOne($row.Person_PrimaryFirm.NAME), \
                secondaryFirmName = trustOne($row.Person_SecondaryFirm.NAME))})""");
    }

    @Test
    @DisplayName("sameTableTwoJoins_bareColumnRefIsAmbiguousAndThrows")
    void sameTableTwoJoins_bareColumnRefIsAmbiguousAndThrows() {
        // Same two-FK shape, but a third PM reads T_FIRM.NAME by bare table
        // name. The chain reaches T_FIRM via two paths, so the bare ref
        // cannot identify which firm — must fail loudly with guidance.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::Person { "
                        + "  primaryFirmName: String[1]; secondaryFirmName: String[1]; label: String[1]; } "
                        + "\n###Relational\nDatabase db::DB ( "
                        + "  Table T_PERSON (PRIMARY_FIRM_ID INTEGER, SECONDARY_FIRM_ID INTEGER) "
                        + "  Table T_FIRM   (ID INTEGER, NAME VARCHAR(50)) "
                        + "  Join Person_PrimaryFirm  ( T_PERSON.PRIMARY_FIRM_ID   = T_FIRM.ID ) "
                        + "  Join Person_SecondaryFirm( T_PERSON.SECONDARY_FIRM_ID = T_FIRM.ID ) "
                        + ") "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::Person: Relational { "
                        + "    ~mainTable [db::DB] T_PERSON "
                        + "    primaryFirmName:   [db::DB] @Person_PrimaryFirm   | T_FIRM.NAME, "
                        + "    secondaryFirmName: [db::DB] @Person_SecondaryFirm | T_FIRM.NAME, "
                        + "    label: T_FIRM.NAME "
                        + "  } "
                        + ")");
        String exMsg = unsupported(parsed);
        assertTrue(exMsg.contains("Ambiguous") && exMsg.contains("T_FIRM"),
                () -> "Expected an ambiguous-table diagnostic naming T_FIRM; got: " + exMsg);
    }

    // ====================================================================
    // Audit 21a — recorded M2M mappingLine heads are honored or poisoned
    // by DESIGN (never dropped, never loud-by-accident)
    // ====================================================================

    @Test
    @DisplayName("m2mLocalProperty_poisonsAccurately_evenOnNameCollision")
    void m2mLocalProperty_poisonsAccurately_evenOnNameCollision() {
        // '+name' collides with a REAL declared property. Before audit 21a
        // the local head was dropped at parse and the binding silently
        // RETARGETED the class property (the engine keeps locals distinct).
        // Now: designed poison, checked BEFORE declaration lookup.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::T { name: String[1]; } "
                        + "Class model::S { x: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::T: Pure { ~src model::S "
                        + "    +name: String[1]: $src.x "
                        + "  } "
                        + ")");
        String reason = unsupported(parsed);
        assertTrue(reason.contains("local mapping property"),
                () -> "Expected the designed local-property wall; got: " + reason);
    }

    @Test
    @DisplayName("m2mExplosion_poisonsAccurately_evenWhenMultiplicityWouldPass")
    void m2mExplosion_poisonsAccurately_evenWhenMultiplicityWouldPass() {
        // 'name*' over a [1]-shaped expression: before audit 21a the marker
        // was dropped and this compiled SILENTLY (the corpus site was loud
        // only via a [*]-into-[1] multiplicity accident). Now: designed
        // poison naming the real feature gap.
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::T { name: String[1]; } "
                        + "Class model::S { x: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::T: Pure { ~src model::S "
                        + "    name*: $src.x "
                        + "  } "
                        + ")");
        String reason = poisonReasons(parsed);
        assertTrue(reason.contains("explosion"),
                () -> "Expected the designed explosion wall; got: " + reason);
    }

    @Test
    @DisplayName("m2mSetRoute_nonRootSet_ridesTheCast: the set a line names goes with its value, starred or not")
    void m2mSetRoute_nonRootSet_ridesTheCast() {
        String model = "Class model::T { u: model::U[1]; } "
                + "Class model::U { c: String[1]; } "
                + "Class model::S { x: String[1]; s: model::S[1]; } "
                + "\n###Mapping\nMapping my::M ( "
                + "  *model::T: Pure { ~src model::S "
                + "    u[u2]: $src.s "
                + "  } "
                + "  *model::U[u1]: Pure { ~src model::S c: $src.x } "
                + "   model::U[u2]: Pure { ~src model::S c: $src.x } "
                + ")";
        assertEquals(java.util.List.of(), com.legend.Compiler.compileErrors(model));
        // a set the mapping does not write is refused, in legend-engine's words
        java.util.List<String> missing = com.legend.Compiler.compileErrors(model.replace("u[u2]", "u[nope]"));
        assertEquals(1, missing.size(), missing.toString());
        assertTrue(missing.get(0).contains("Can't find class mapping 'nope' in mapping 'my::M'"), missing.toString());
    }

    @Test
    @DisplayName("m2mSetRoute_soleOrRootSet_isBenign (root-routing == honoring)")
    void m2mSetRoute_soleOrRootSet_isBenign() {
        // 'u[u1]' where u1 is U's ONLY set: root-routing is identical to
        // honoring the route — no poison, the synth proceeds (the corpus's
        // trader[trader_set] shape).
        ParsedModel parsed = com.legend.testing.Own.model(
                "Class model::T { u: model::U[1]; } "
                        + "Class model::U { c: String[1]; } "
                        + "Class model::S { x: String[1]; } "
                        + "\n###Mapping\nMapping my::M ( "
                        + "  *model::T: Pure { ~src model::S "
                        + "    u[u1]: $src.x "
                        + "  } "
                        + "  *model::U[u1]: Pure { ~src model::S c: $src.x } "
                        + ")");
        java.util.Map<String, String> poisons = poisonsOf(normalizeViaPipeline(parsed));
        assertTrue(poisons.isEmpty(),
                () -> "Sole-set route must be benign; poisons: " + poisons);
    }

    @Test
    void pureKindOfIsExhaustive() {
        // remediation T1.5: null previously meant BOTH "column not found"
        // and "variant unmapped" — coercion silently skipped. Every
        // variant now names a kind; null is column-not-found ONLY.
        var t = com.legend.model.RelationalDataType.class;
        for (Class<?> v : t.getPermittedSubclasses()) {
            Object inst = instantiate(v);
            org.junit.jupiter.api.Assertions.assertNotNull(
                    RelationalKinds.pureKindOf(
                            (com.legend.model.RelationalDataType) inst),
                    v.getSimpleName() + " must name a pure kind");
        }
        org.junit.jupiter.api.Assertions.assertEquals("Byte",
                RelationalKinds.pureKindOf(
                        new com.legend.model.RelationalDataType.Binary(10)));
        org.junit.jupiter.api.Assertions.assertEquals("Variant",
                RelationalKinds.pureKindOf(
                        new com.legend.model.RelationalDataType.SemiStructured()));
    }

    private static Object instantiate(Class<?> v) {
        try {
            for (var c : v.getConstructors()) {
                Object[] args = new Object[c.getParameterCount()];
                var ps = c.getParameterTypes();
                for (int i = 0; i < args.length; i++) {
                    args[i] = ps[i] == int.class ? 1
                            : ps[i] == com.legend.model.RelationalDataType.class
                                    ? new com.legend.model.RelationalDataType.Integer_()
                                    : null;
                }
                return c.newInstance(args);
            }
        } catch (Exception e) {
            throw new RuntimeException(v + ": " + e, e);
        }
        throw new IllegalStateException("no ctor: " + v);
    }
}
