package com.legend.integration;

import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * What legend-lite does NOT yet support, as executable statements rather than comments.
 *
 * <p>Every gap here was found by building the stress corpus, and each was previously
 * recorded only as an exclusion ({@link StressExclusions#EXCLUDED},
 * {@code the stress suites test's fail reasons (runtime binding)}) or as prose in
 * {@code docs/UPSTREAM_FINDINGS.md}. An exclusion tells you a thing is skipped; it does
 * not let you SEE the behaviour, and it does not tell you when the gap closes. This does
 * both: each case asserts the CURRENT behaviour, so implementing support makes the
 * corresponding test fail and forces the exclusion to be revisited.
 *
 * <h2>None of these is a parse failure</h2>
 * legend-lite parses all of them. They fail at model building (type resolution, mapping
 * kind) or later at query lowering. That distinction matters: a parse gap would show up in
 * the parser-equivalence suite, and these do not.
 */
@DisplayName("legend-lite gaps (executable, not commentary)")
class LegendLiteGapTest {

    private String reject(String src) {
        try {
            com.legend.Compiler.compileModel(src);
            return null;
        } catch (Throwable t) {
            Throwable root = t;
            while (root.getCause() != null && root.getCause() != root) root = root.getCause();
            return String.valueOf(root.getMessage()).replaceAll("\\s+", " ");
        }
    }

    private void accepts(String label, String src) {
        assertNull(reject(src), label + " is expected to be ACCEPTED at model build");
    }

    /** A gap of lite's in a mapping is no model error (the normalizer on demand, 2026-12-16; register row S1): the
     *  model compiles, as legend-engine compiles it, and the class is refused when a query needs it, naming the
     *  gap. */
    private void refusedWhenUsed(String label, String fragment, String src, String mapping, String classFqn) {
        assertNull(reject(src), label + " is a gap of lite's, never a model error: the model compiles");
        var model = com.legend.Compiler.compileModel(src);
        String poison = model.mappingPoison(mapping, classFqn).map(com.legend.model.Withheld::reason).orElseGet(
                () -> com.legend.testing.TypedCode.unwritten(model).get(mapping + "$class$" + classFqn));
        assertNotNull(poison, label + " is realized now — the gap has CLOSED. Remove it from "
                + "this test and from the exclusion that skips it.");
        assertTrue(poison.contains(fragment),
                label + " is still refused but with a different message, so the reason for the "
                        + "exclusion may have changed: " + poison);
    }

    /** A gap of lite's in a line of {@code demo::Tgt}'s set is no model error (register row S1): the model compiles,
     *  as legend-engine compiles it, and a query that reads the line's {@code property} is refused, naming the gap;
     *  one that reads the set's others answers. */
    private void refusedWhereRead(String label, String fragment, String src, String property) {
        assertEquals(List.of(), com.legend.Compiler.compileErrors(src),
                label + " is a gap of lite's, never a model error: the model compiles");
        var ctx = com.legend.Compiler.compileModel(src + """
                ###Runtime
                Runtime demo::R
                {
                  mappings: [demo::M];
                  connections: [ ModelStore: [ j: #{ JsonModelConnection { class: demo::Src;
                    url: 'data:application/json,[{"k":"a"}]'; } }# ] ];
                }
                """);
        java.util.function.Consumer<String> fetch = read -> com.legend.Compiler.query(ctx, "|demo::Tgt.all()->graphFetch("
                + "#{demo::Tgt{" + read + "}}#)->serialize(#{demo::Tgt{" + read + "}}#)->from(demo::M, demo::R)")
                .plan("demo::R");
        fetch.accept("k");
        Throwable refused = assertThrows(Throwable.class, () -> fetch.accept(property), label + " is realized now — "
                + "the gap has CLOSED. Remove it from this test and from the exclusion that skips it.");
        assertTrue(refused.getMessage().contains("property '" + property + "' of 'demo::Tgt' is not supported")
                        && refused.getMessage().contains(fragment),
                label + " is still refused but with a different message, so the reason for the "
                        + "exclusion may have changed: " + refused);
    }

    private void rejectsWith(String label, String fragment, String src) {
        String msg = reject(src);
        assertNotNull(msg, label + " now compiles — the gap has CLOSED. Remove it from "
                + "this test and from the exclusion that skips it.");
        assertTrue(msg.contains(fragment),
                label + " still fails but with a different message, so the reason for the "
                        + "exclusion may have changed: " + msg);
    }

    @Test
    @DisplayName("a Measure PARSES; it is the unit-typed property that cannot resolve")
    void measure() {
        // The declaration itself is fine — so calling this a "parse issue" is wrong.
        accepts("a Measure element", """
                Measure demo::Money { *USD: x -> $x; EUR: x -> $x * 1.09; }
                """);
        // The gap is that the unit type is never registered as a resolvable type.
        rejectsWith("a unit-typed property", "Unknown type", """
                Measure demo::Money { *USD: x -> $x; }
                Class demo::T { amount: demo::Money~USD[1]; }
                """);
    }

    @Test
    @DisplayName("an association mapping of an association the model has not is refused, whatever its kind")
    void associationMappingKinds() {
        // Not a gap: lite expands XStore and ModelJoin association mappings. These two map an association the model
        // never declares, which read as "kind not supported" until the record checked the association first, for
        // every kind (the normalizer on demand, 2026-12-16), with the words it refuses a relational one in
        rejectsWith("XStore", "Can't find association 'demo::A_B'", """
                ###Mapping
                Mapping demo::M ( demo::A_B: XStore { x: $this.p == $that.q } )
                """);
        rejectsWith("ModelJoin", "Can't find association 'demo::A_B'", """
                ###Mapping
                Mapping demo::M ( demo::A_B: ModelJoin { {a: demo::A[1], b: demo::B[1]|$a.x == $b.y} } )
                """);
    }

    @Test
    @DisplayName("these compile but fail later, at query lowering — not gaps in the model")
    void acceptedAtModelBuildFailLater() {
        // Recorded so nobody looks for a model-build failure that is not there. Where each
        // one actually fails is asserted by the corpus itself:
        //   orElse                -> docs/UPSTREAM_FINDINGS.md F7 (TypeInference, on use)
        //   isNotEmpty over [0..1] -> F8 (null-strict whitelist, on use)
        accepts("orElse in a derived property", """
                Class demo::T { a: Float[0..1]; b() { $this.a->orElse(0.0) } : Float[1]; }
                """);
        accepts("isNotEmpty in a derived property", """
                Class demo::T { a: Float[0..1]; b() { $this.a->isNotEmpty() } : Boolean[1]; }
                """);
    }

    @Test
    @DisplayName("a ModelChainConnection compiles, and DeclaredChainRuntimeTest runs one")
    void modelChainConnection() {
        accepts("ModelChainConnection", """
                ###Mapping
                Mapping demo::M ()
                ###Connection
                ModelChainConnection demo::C { mappings: [ demo::M ]; }
                """);
    }

    @Test
    @DisplayName("BOOLEAN is rejected here as by legend-engine (F3 — CLOSED on main)")
    void booleanColumnType() {
        // F3 recorded legend-lite as MORE permissive: the stress corpus once shipped 194
        // BOOLEAN columns no other Legend engine could parse. Main's parser closed that
        // gap (the column datatype roster is the engine's), and the corpus was rewritten
        // to BIT before it merged — so the assertion flips: acceptance would be the
        // regression now.
        rejectsWith("BOOLEAN as a column type", "unsupported column datatype: BOOLEAN", """
                ###Relational
                Database demo::DB ( Table T (ID INTEGER PRIMARY KEY, FLAG BOOLEAN) )
                """);
        accepts("BIT, which is the type legend-engine actually defines", """
                ###Relational
                Database demo::DB ( Table T (ID INTEGER PRIMARY KEY, FLAG BIT) )
                """);
    }

    @Test
    @DisplayName("an M2M explosion (prop*:) compiles, and its class is refused when used")
    void m2mExplosion() {
        refusedWhenUsed("an M2M explosion", "M2M explosion", """
                Class demo::Src { k: String[1]; parts: String[*]; }
                Class demo::Tgt { k: String[1]; part: String[0..1]; }
                ###Mapping
                Mapping demo::M ( demo::Tgt: Pure { ~src demo::Src k: $src.k, part*: $src.parts } )
                """, "demo::M", "demo::Tgt");
    }

    @Test
    @DisplayName("an M2M local property colliding with a declared one compiles, and the property is refused where read")
    void m2mLocalPropertyCollision() {
        // legend-engine 4.145.0 compiles it, a local being distinct from the declared property (the record's probe
        // m2m-local-collision.pure, 2026-12-16); lite's binding table cannot hold both
        refusedWhereRead("a colliding local mapping property", "local mapping property", """
                Class demo::Src { k: String[1]; }
                Class demo::Tgt { k: String[1]; localTag: String[0..1]; }
                ###Mapping
                Mapping demo::M ( demo::Tgt: Pure { ~src demo::Src k: $src.k, +localTag: String[0..1]: 'from-m2m' } )
                """, "localTag");
    }

    @Test
    @DisplayName("an M2M complex property passthrough compiles, and a fetch of the object it passes answers it")
    void m2mComplexPropertyPassthrough() {
        // 8115-m2m-gaps.pure's: legend-engine 4.145.0 compiles it (the probe m2m-passthrough.pure) and passes the source
        // object through; the value's type is checked where the set's function is typed
        String src = """
                Class demo::Firm { name: String[1]; }
                Class demo::Src { k: String[1]; firm: demo::Firm[0..1]; }
                Class demo::Tgt { k: String[1]; firm: demo::Firm[0..1]; }
                ###Mapping
                Mapping demo::M ( demo::Tgt: Pure { ~src demo::Src k: $src.k, firm: $src.firm } )
                ###Relational
                Database demo::DB ()
                ###Connection
                RelationalDatabaseConnection demo::C { type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime demo::R
                {
                  mappings: [demo::M];
                  connections: [ demo::DB: [ c: demo::C ], ModelStore: [ j: #{ JsonModelConnection { class: demo::Src;
                    url: 'data:application/json,[{"k":"a","firm":{"name":"F"}}]'; } }# ] ];
                }
                """;
        accepts("a complex property passthrough", src);
        assertEquals(List.of(), com.legend.Compiler.compileErrors(src), "the passthrough's value is its property's type");
        try (var session = com.legend.testing.LaneFloor.backend().openSession()) {
            assertEquals("[{\"k\":\"a\",\"firm\":{\"name\":\"F\"}}]", com.legend.testing.Lean.run(src,
                    "demo::Tgt.all()->graphFetch(#{demo::Tgt{k, firm{name}}}#)->serialize(#{demo::Tgt{k, firm{name}}}#)",
                    "demo::R", session).json());
        }
    }

    @Test
    @DisplayName("a navigation path's type, Path, is not one lite declares (S92)")
    void aNavigationPathsType() {
        rejectsWith("a function returning Path", "Unknown type", """
                Class demo::H { k: String[1]; }
                function demo::p(): meta::pure::metamodel::path::Path<demo::H, String|1>[1] { #/demo::H/k# }
                """);
    }

    @Test
    @DisplayName("a service naming a mapping the model has not is refused -- 94-canonical-services falls with 55")
    void aServiceOfAnExcludedMapping() {
        // not a gap of its own: 94-canonical-services.pure's services run on 55-canonical-store.pure's mappings and
        // runtimes, so they leave with it (the measure case above); a model naming them without 55 is refused, as
        // the engine refuses it (2026-10-21, the reference checks)
        rejectsWith("a service of a missing mapping", "Can't find mapping 'demo::M'", """
                ###Service
                Service demo::S
                {
                  pattern: '/s';
                  documentation: '';
                  execution: Single
                  {
                    query: |1;
                    mapping: demo::M;
                    runtime: demo::R;
                  }
                }
                """);
    }

    @Test
    @DisplayName("every corpus exclusion names a gap this test covers")
    void exclusionsAreAccountedFor() {
        // Guards against an exclusion being added with no executable evidence behind it.
        // 70-surface-store2.pure left 2026-09-27: its precise-primitive gap (Varchar(200))
        // closed when legend-lite's lattice gained legend-pure's precise primitives
        // 94-canonical-services.pure joined 2026-10-21 (aServiceOfAnExcludedMapping): it falls with 55, so it is
        // excluded exactly while 55 is (2026-10-21, the independent audit: nothing tied the two); 74-path-surface.pure
        // the same day (aNavigationPathsType)
        assertEquals(StressExclusions.EXCLUDED.containsKey("55-canonical-store.pure"),
                StressExclusions.EXCLUDED.containsKey("94-canonical-services.pure"),
                "94-canonical-services.pure's services run on 55-canonical-store.pure's mappings: excluded with it");
        Set<String> documented = Set.of("29-money.pure", "55-canonical-store.pure",
                "71-mapping-surface2.pure", "94-canonical-services.pure", "74-path-surface.pure");
        assertEquals(documented, StressExclusions.EXCLUDED.keySet(),
                "StressExclusions.EXCLUDED changed. Every excluded file must have a case in "
                        + "this test showing WHY legend-lite cannot load it — an exclusion "
                        + "without executable evidence is just a comment.");
    }
}
