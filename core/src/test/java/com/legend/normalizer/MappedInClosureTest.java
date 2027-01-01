// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.testing.TypedCode;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.NameResolver;
import com.legend.model.MappingDefinition;
import com.legend.model.NormalizedModel;
import com.legend.model.ParsedModel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B3.3 witness: whether a class is MAPPED is a question about ONE mapping's
 * closure (engine R1), never about the graph. A class another mapping maps
 * is not navigable here; an implicit Operation set of this mapping counts;
 * and the compiled mappings do not depend on the element order.
 */
class MappedInClosureTest {

    private static Map<String, ResolvedMapping> resolve(String src) {
        ParsedModel resolved = NameResolver.resolve(com.legend.testing.Own.model(src));
        ModelBuilder index = ModelBuilder.from(resolved);
        SynthesizedNames names = new SynthesizedNames(resolved);
        return MappingPrePass.run(resolved, index, null, new LiftedViews(resolved, index, names), names);
    }

    private static Set<String> mappedFor(Map<String, ResolvedMapping> pre, String mapping) {
        return MappingLedger.mappedInClosure(pre.get(mapping), pre);
    }

    /** Vehicle is UNMAPPED; the association end targets it while the
     * routed set maps the strict subclass Car — the construction appends an
     * implicit Inheritance set for Vehicle (ImplicitInheritance case a). */
    private static final String IMPLYING = """
            ###Mapping
            Mapping w::Implying (
              *w::Owner : Relational { ~mainTable [w::DB] OWNER name: OWNER.NAME }
              *w::Car[car] : Relational { ~mainTable [w::DB] CAR plate: CAR.PLATE }
              w::OwnerVehicle : Relational { AssociationMapping (
                vehicles[w_Owner, car]: [w::DB] @OwnerCar,
                owner[car, w_Owner]: [w::DB] @OwnerCar ) }
            )
            """;
    private static final String UNRELATED = """
            ###Mapping
            Mapping w::Unrelated (
              *w::Garage : Relational { ~mainTable [w::DB] GARAGE name: GARAGE.NAME }
            )
            """;
    private static final String INCLUDER = """
            ###Mapping
            Mapping w::Includer (
              include w::Unrelated
            )
            """;
    private static final String CLASSES = """
            Class w::Owner { name: String[1]; }
            Class w::Vehicle { plate: String[1]; }
            Class w::Car extends w::Vehicle { doors: Integer[0..1]; }
            Class w::Garage { name: String[1]; }
            Association w::OwnerVehicle { vehicles: w::Vehicle[*]; owner: w::Owner[0..1]; }
            ###Relational
            Database w::DB (
              Table OWNER (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
              Table CAR (ID INTEGER PRIMARY KEY, PLATE VARCHAR(20), OWNER_ID INTEGER)
              Table GARAGE (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
              Join OwnerCar (OWNER.ID = CAR.OWNER_ID)
            )
            """;

    @Test
    @DisplayName("mapped is per closure: own sets, included sets, this mapping's implicit sets; nothing from elsewhere")
    void mappedIsClosureLocal() {
        Map<String, ResolvedMapping> pre = resolve(CLASSES + IMPLYING + UNRELATED + INCLUDER);
        Set<String> implying = mappedFor(pre, "w::Implying");
        assertTrue(implying.contains("w::Vehicle"), "the implied Inheritance set for Vehicle");
        assertTrue(implying.contains("w::Car"));
        assertTrue(implying.contains("w::Owner"));
        assertFalse(implying.contains("w::Garage"), "mapped by an unrelated mapping only");
        Set<String> unrelated = mappedFor(pre, "w::Unrelated");
        assertEquals(Set.of("w::Garage"), unrelated);
        Set<String> includer = mappedFor(pre, "w::Includer");
        assertEquals(Set.of("w::Garage"), includer, "an include brings its sets; nothing else does");
        assertFalse(includer.contains("w::TotallyUnknown"));
    }


    /** The code of every function the mappings of {@code src} are realized as: the thing an order-dependent
     *  synthesis would actually change. */
    private static Map<String, String> functions(String src) {
        ModelContext model = Compiler.buildModel(com.legend.testing.Own.model(src));
        Map<String, String> out = new java.util.TreeMap<>();
        for (String fqn : model.functionFqns()) {
            if (fqn.startsWith("w::") && fqn.contains("$")) {
                out.put(fqn, TypedCode.of(model, fqn));
            }
        }
        return out;
    }

    private static MappingDefinition mapping(NormalizedModel m, String fqn) {
        return m.elements().stream()
                .filter(e -> e instanceof MappingDefinition d && d.qualifiedName().equals(fqn))
                .map(e -> (MappingDefinition) e).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("the compiled mappings are the same in either element order (no order-dependent synthesis)")
    void compiledMappingsIgnoreElementOrder() {
        NormalizedModel a = com.legend.testing.Phases.normalize(
                NameResolver.resolve(com.legend.testing.Own.model(CLASSES + IMPLYING + UNRELATED))).expanded();
        NormalizedModel b = com.legend.testing.Phases.normalize(
                NameResolver.resolve(com.legend.testing.Own.model(CLASSES + UNRELATED + IMPLYING))).expanded();
        // audit 2026-09-15 P5-3: this compared SORTED class FQNs, discarding
        // binding ORDER, set ids, root flags and function FQNs, and never
        // compared the synthesized bodies — the very things an order-
        // dependent synthesis would change. Compare the bindings AS THEY
        // STAND and the lifted functions themselves.
        for (String fqn : new String[] {"w::Implying", "w::Unrelated"}) {
            MappingDefinition ma = mapping(a, fqn);
            MappingDefinition mb = mapping(b, fqn);
            assertEquals(ma.classBindings(), mb.classBindings(),
                    fqn + ": bindings in order, with their set ids, root flags and function FQNs");
            assertEquals(ma.associationBindings(), mb.associationBindings(), fqn);
            assertEquals(ma.facts(), mb.facts(), fqn);
        }
        assertEquals(functions(CLASSES + IMPLYING + UNRELATED), functions(CLASSES + UNRELATED + IMPLYING),
                "every synthesized function body is identical in either element order");

        // and the same for a closure with an INCLUDE — the only mapping that
        // has one was excluded from this test entirely (audit P5-3)
        NormalizedModel c = com.legend.testing.Phases.normalize(
                NameResolver.resolve(com.legend.testing.Own.model(CLASSES + UNRELATED + INCLUDER))).expanded();
        NormalizedModel d = com.legend.testing.Phases.normalize(
                NameResolver.resolve(com.legend.testing.Own.model(CLASSES + INCLUDER + UNRELATED))).expanded();
        for (String fqn : new String[] {"w::Includer", "w::Unrelated"}) {
            assertEquals(mapping(c, fqn).classBindings(), mapping(d, fqn).classBindings(),
                    fqn + ": an included mapping declared AFTER its includer binds the same");
            assertEquals(mapping(c, fqn).facts(), mapping(d, fqn).facts(), fqn);
        }
        assertEquals(functions(CLASSES + UNRELATED + INCLUDER), functions(CLASSES + INCLUDER + UNRELATED),
                "the include closure's synthesized bodies do not depend on element order");
        // the implied set IS a binding of the implying mapping
        assertTrue(mapping(a, "w::Implying").classBindings().stream()
                .anyMatch(cb -> cb.classFqn().equals("w::Vehicle")),
                mapping(a, "w::Implying").classBindings().toString());
    }
}
