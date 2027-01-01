// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.builtin;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The engine surface by bare name, read from the generated registry (untangle 4b.0). */
class EngineHandlersTest {

    /** {@code from} is an engine handler: a query names it bare, with no import. */
    @Test
    void fromIsAnEngineHandlerQualifyingToTheMappingPackage() {
        assertTrue(EngineHandlers.fqnsOf("from").contains("meta::pure::mapping::from"),
                String.valueOf(EngineHandlers.fqnsOf("from")));
        assertTrue(EngineHandlers.idsOf("from").contains(
                "meta::pure::mapping::from_FunctionDefinition_1__Runtime_1__T_m_"));
    }

    /** {@code map} denotes the collection map among the packages the engine registers it for. */
    @Test
    void mapDenotesTheCollectionMap() {
        assertTrue(EngineHandlers.fqnsOf("map").contains("meta::pure::functions::collection::map"));
    }

    /** A direct {@code register("id", "name", …)} entry (not an {@code h(…)} group) is read too. */
    @Test
    void theDirectRegistrationFormIsRead() {
        assertTrue(EngineHandlers.fqnsOf("not").contains("meta::pure::functions::boolean::not"));
        assertTrue(EngineHandlers.fqnsOf("equal").contains("meta::pure::functions::boolean::equal"));
    }

    /** A name the engine does not register is nobody's on this tier. */
    @Test
    void anUnregisteredNameIsEmpty() {
        assertEquals(List.of(), EngineHandlers.fqnsOf("noSuchEngineFunction"));
    }

    /** The platform's own surface rides as the declared extension. */
    @Test
    void theLiteSurfaceIsRegistered() {
        assertTrue(EngineHandlers.fqnsOf("joinWithPrefix").stream().allMatch(f -> f.startsWith(Pure.Lite.PKG)));
        assertTrue(!EngineHandlers.fqnsOf("joinWithPrefix").isEmpty());
    }

    /** The registry is read WHOLE (audit 2026-09-25: a stale or half-read registry must not pass): every row of the
     *  generated engine-handlers.tsv -- upstream's (name, id, source) rows, parsed here on its own -- is a name and an
     *  id the API reports, and each id is either one the platform declares (its name then has an FQN) or one it does
     *  not (in undeclaredIds, a Handlers.java row, or undeclaredExtensionIds, a compiler extension's). The names the
     *  file does not hold are the platform's own surface. Computed from the file,
     *  not pinned by hand (Bazel workplan P2-16): the file is //core:update_generated's, so only a bump moves it. */
    @Test
    void theApiReportsEveryRowOfTheRegistry() throws java.io.IOException {
        java.util.Map<String, java.util.Set<String>> ids = new java.util.TreeMap<>();
        java.util.Set<String> extensionIds = new java.util.HashSet<>();
        try (java.io.InputStream in = EngineHandlers.class.getResourceAsStream("/com/legend/builtin/engine-handlers.tsv")) {
            for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                if (line.isBlank() || line.startsWith("#") || line.startsWith("name\t")) {   // comments; the column header
                    continue;
                }
                String[] c = line.split("\t", -1);
                assertEquals(3, c.length, "a row is a name, an id and the file that registers it: " + line);
                ids.computeIfAbsent(c[0], k -> new java.util.TreeSet<>()).add(c[1]);
                if (!c[2].equals("Handlers")) {
                    extensionIds.add(c[1]);
                }
            }
        }
        assertTrue(ids.size() > 300, "engine-handlers.tsv lists " + ids.size() + " names: the registry is not being read");
        java.util.Set<String> onlyFile = new java.util.TreeSet<>(ids.keySet());
        onlyFile.removeAll(EngineHandlers.names());
        assertEquals(java.util.Set.of(), onlyFile, "names in the file, not the API");
        java.util.Set<String> onlyApi = new java.util.TreeSet<>(EngineHandlers.names());
        onlyApi.removeAll(ids.keySet());
        assertTrue(Pure.LITE_SURFACE.containsAll(onlyApi), "names in the API beyond the file are the platform's own"
                + " surface: " + onlyApi);
        java.util.Set<String> undeclared = new java.util.HashSet<>(EngineHandlers.undeclaredIds());
        java.util.Set<String> undeclaredByExtensions = new java.util.HashSet<>(EngineHandlers.undeclaredExtensionIds());
        assertTrue(extensionIds.containsAll(undeclaredByExtensions) && java.util.Collections.disjoint(
                extensionIds, undeclared), "each undeclared id is counted in its own source's census");
        undeclared.addAll(undeclaredByExtensions);
        for (String name : ids.keySet()) {
            assertTrue(EngineHandlers.idsOf(name).containsAll(ids.get(name)), "ids of " + name);
            if (!Pure.LITE_SURFACE.contains(name)) {
                assertEquals(ids.get(name), new java.util.TreeSet<>(EngineHandlers.idsOf(name)), "ids of " + name);
            }
            for (String id : ids.get(name)) {
                assertTrue(undeclared.contains(id) || !EngineHandlers.fqnsOf(name).isEmpty(),
                        id + " is neither declared (an FQN under " + name + ") nor in undeclaredIds or"
                                + " undeclaredExtensionIds");
            }
        }
    }

    /** Every row's arity reads off its id by legend-pure's FunctionDescriptor grammar ({@code EngineHandlers.arityOf}:
     *  a type named {@code _Window} or {@code _Range}, a range multiplicity, no parameter at all), and where the
     *  platform declares the id, the arity is its declaration's parameters' count: the reading {@code undeclaredAt}
     *  answers a call by is checked against every declared overload, 2026-12-21 (PR #407's second audit, its
     *  must-fix A). */
    @Test
    void everyRowsArityIsItsDeclarations() throws java.io.IOException {
        java.util.Map<String, Integer> declared = new java.util.HashMap<>();
        for (com.legend.model.NativeFunctionDefinition n : Pure.all()) {
            declared.put(com.legend.model.SignatureMangle.mangle(n), n.parameters().size());
        }
        for (com.legend.model.PackageableElement el : Prelude.elements()) {
            if (el instanceof com.legend.model.Function f) {
                declared.putIfAbsent(com.legend.model.SignatureMangle.mangle(f), f.parameters().size());
            }
        }
        int checked = 0;
        try (java.io.InputStream in = EngineHandlers.class.getResourceAsStream("/com/legend/builtin/engine-handlers.tsv")) {
            for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                if (line.isBlank() || line.startsWith("#") || line.startsWith("name\t")) {
                    continue;
                }
                String[] c = line.split("\t", -1);
                int arity = EngineHandlers.arityOf(c[0], c[1]);
                Integer declaredArity = declared.get(c[1]);
                if (declaredArity != null) {
                    assertEquals(declaredArity.intValue(), arity, c[1]);
                    checked++;
                }
            }
        }
        assertTrue(checked > 500, "the platform declares " + checked + " of the registry's ids: too few to check by");
        String substringAfter = "meta::pure::functions::string::substringAfter_String_1__String_1__String_1_";
        assertEquals(List.of(substringAfter), ids(EngineHandlers.undeclaredAt(
                "meta::pure::functions::string::substringAfter", 2)));
        assertEquals(List.of(substringAfter), ids(EngineHandlers.undeclaredAt("substringAfter", 2)));
        assertEquals(List.of(), EngineHandlers.undeclaredAt("substringAfter", 3), "no overload of that arity");
        assertEquals(List.of(), EngineHandlers.undeclaredAt("my::substringAfter", 2), "another package's name");
        // each parameter as the id writes it: its type's simple name and its multiplicity's bounds (PR #407's third
        // audit, A': the overload a call's arguments fit is told by them)
        EngineHandlers.Undeclared after = EngineHandlers.undeclaredAt("substringAfter", 2).get(0);
        assertEquals(List.of(new EngineHandlers.Parameter("String", 1, 1, false),
                new EngineHandlers.Parameter("String", 1, 1, false)), after.parameters());
        EngineHandlers.Undeclared isAfterDay = EngineHandlers.undeclaredAt("isAfterDay", 2).stream()
                .filter(u -> u.id().equals("meta::pure::functions::date::isAfterDay_Date_$0_1$__Date_1__Boolean_1_"))
                .findFirst().orElseThrow();
        assertEquals(List.of(new EngineHandlers.Parameter("Date", 0, 1, false),
                new EngineHandlers.Parameter("Date", 1, 1, false)), isAfterDay.parameters());
        EngineHandlers.Undeclared toJson = EngineHandlers.undeclaredAt("toJSON", 2).get(0);
        assertEquals(List.of(new EngineHandlers.Parameter("T", 0, null, false),
                new EngineHandlers.Parameter("LambdaFunction", 0, null, false)), toJson.parameters());
        EngineHandlers.Undeclared with = EngineHandlers.undeclaredAt("with", 2).stream()
                .filter(u -> u.id().equals("meta::pure::mapping::with_T_m__Runtime_1__T_m_")).findFirst().orElseThrow();
        assertEquals(new EngineHandlers.Parameter("T", 0, null, true), with.parameters().get(0), "a multiplicity "
                + "parameter takes any");
    }

    private static List<String> ids(List<EngineHandlers.Undeclared> overloads) {
        return overloads.stream().map(EngineHandlers.Undeclared::id).toList();
    }

    /** The surface by function id names exactly the surface's bare names, and every id has a declaration: a broken
     *  entry would vanish from the surface. */
    @Test
    void theSurfaceIsDeclaredByFunctionId() {
        assertEquals(Pure.LITE_SURFACE, Pure.liteSurfaceFunctions().keySet(),
                "Pure.liteSurfaceFunctions names exactly Pure.LITE_SURFACE");
        assertEquals(List.of(), EngineHandlers.unmatchedSurface(), "surface function ids no declaration carries");
        // each name's group is that name's lite overloads: a name paired with the wrong AT_ group fails here
        Pure.liteSurfaceFunctions().forEach((name, group) -> group.forEach(id -> assertTrue(
                id.qualified().startsWith(Pure.Lite.PKG + name + "_"), name + " is paired with " + id)));
    }
}
