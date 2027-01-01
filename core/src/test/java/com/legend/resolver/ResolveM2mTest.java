package com.legend.resolver;

import com.legend.testing.Lean;

import com.legend.testbackend.TestBackends;
import com.legend.Compiler;
import com.legend.compiler.NameResolver;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.exec.Sessions;
import com.legend.lowering.Lowerer;
import com.legend.parser.SpecParser;
import com.legend.testbackend.Fixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * H5 (scalar slice) &mdash; MODEL-TO-MODEL mappings compose by
 * β-transitivity: {@code Person: Pure { ~src RawPerson ... }} substitutes
 * its {@code $src.prop} reads with RawPerson's own (relational) bindings,
 * so the composed {@link ClassSource} sits directly over the store and
 * NOTHING downstream knows M2M existed. One flat SELECT stays the pin.
 */
class ResolveM2mTest {

    private static final String MODEL = """
            Class m::RawPerson { firstName: String[1]; lastName: String[1]; age: Integer[1]; }
            Class m::Person { fullName: String[1]; age: Integer[1]; }
            ###Relational
            Database s::DB (
              Table R (FIRST VARCHAR(50), LAST VARCHAR(50), AGE INTEGER)
            )
            ###Mapping
            Mapping m::M (
              *m::RawPerson: Relational { ~mainTable [s::DB] R
                firstName: R.FIRST, lastName: R.LAST, age: R.AGE }
              *m::Person: Pure { ~src m::RawPerson
                fullName: $src.firstName + ' ' + $src.lastName,
                age: $src.age }
            )
            ###Connection
            RelationalDatabaseConnection s::DBDuckDB { store: s::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime m::RT { mappings: [m::M]; connections: [ s::DB: [ c0: s::DBDuckDB ] ]; }
            """;

    private static Sessions.Session conn;

    @BeforeAll
    static void setUp() {
        conn = TestBackends.platform().openSession();
        try (Fixture st = Fixture.on(conn)) {
            st.execute("CREATE TABLE R (FIRST VARCHAR, LAST VARCHAR, AGE INTEGER)");
            st.execute("INSERT INTO R VALUES ('Ann', 'Ash', 30), ('Bob', 'Bay', 40)");
        }
    }

    @AfterAll
    static void tearDown() {
        conn.close();
    }

    private static String sqlOf(String query) {
        return ResolvedSql.of(MODEL, query, "m::RT");
    }

    private List<String> exec(String sql) {
        List<String> rows = new ArrayList<>();
        try (Fixture st = Fixture.on(conn); Fixture.Read rs = st.read(sql)) {
            int n = rs.columns().size();
            while (rs.next()) {
                StringBuilder b = new StringBuilder();
                for (int i = 1; i <= n; i++) {
                    if (i > 1) {
                        b.append("|");
                    }
                    b.append(rs.value(i));
                }
                rows.add(b.toString());
            }
        }
        return rows;
    }

    private static int count(String sql, String kw) {
        int c = 0;
        for (int i = sql.indexOf(kw); i >= 0; i = sql.indexOf(kw, i + kw.length())) c++;
        return c;
    }

    @Test
    @DisplayName("H5-1: M2M project — composed bindings, ONE flat SELECT over the store")
    void m2mProject() {
        String sql = sqlOf("m::Person.all()->project(~[full: p|$p.fullName, age: p|$p.age])");
        assertEquals(1, count(sql, "SELECT"),
                "β-composition leaves an ordinary relational pipeline:\n" + sql);
        assertEquals(0, count(sql, "JOIN"), sql);
        assertEquals(List.of("Ann Ash|30", "Bob Bay|40"),
                exec(sql).stream().sorted().toList());
    }

    @Test
    @DisplayName("H5-2: M2M filter on a composed binding — still one SELECT")
    void m2mFilter() {
        String sql = sqlOf("m::Person.all()->filter(p|$p.age > 35)"
                + "->project(~[full: p|$p.fullName])");
        assertEquals(1, count(sql, "SELECT"), sql);
        assertEquals(List.of("Bob Bay"), exec(sql));
    }

    @Test
    @DisplayName("H5-3: M2M bare root — the implicit serialize composes too")
    void m2mImplicitSerialize() {
        Lean.Result r = Lean.run(MODEL, "m::Person.all()", "m::RT", conn);
        assertEquals(com.legend.executionplan.ExecutionPlan.TdsResult.Shape.OBJECTS, r.shape());
        String json = r.json();
        assertTrue(json.contains("\"fullName\":\"Ann Ash\"")
                && json.contains("\"age\":40"), json);
    }

    @Test
    @DisplayName("H5-5: M2M with an instance-space ~filter — composes into the pipeline")
    void m2mFilteredMapping() {
        String model = MODEL.replace("*m::Person: Pure { ~src m::RawPerson",
                "*m::Person: Pure { ~src m::RawPerson ~filter $src.age > 35");
        var ctx = Compiler.compileModel(model);
        SpecCompiler specs = new SpecCompiler(ctx);
        List<TypedSpec> body = specs.typeQueryBody(NameResolver.resolveQuery(
                com.legend.testing.Own.spec("m::Person.all()->project(~[full: p|$p.fullName])")));
        List<TypedSpec> resolved = new StoreResolver(ctx, specs).resolve(body, "m::RT");
        String sql = TestBackends.platform().dialect().render(new Lowerer(com.legend.lowering.PlatformRegistrations.catalogTable()).lower(resolved));
        assertEquals(1, count(sql, "SELECT"), sql);
        assertEquals(List.of("Bob Bay"), exec(sql),
                "the mapping's ~filter composes through the upstream bindings");
    }

    @Test
    @DisplayName("H5-6: one M2M class, two runtimes, two stores — no memo poisoning (audit F1)")
    void m2mMemoIsContextKeyed() {
        String model = """
                Class m::Raw { name: String[1]; }
                Class m::Person { label: String[1]; }
                ###Relational
                Database s::DB (
                  Table A (NAME VARCHAR(50))
                  Table B (NAME VARCHAR(50))
                )
                ###Mapping
                Mapping m::BaseA ( *m::Raw: Relational { ~mainTable [s::DB] A name: A.NAME } )
                Mapping m::BaseB ( *m::Raw: Relational { ~mainTable [s::DB] B name: B.NAME } )
                Mapping m::M2M ( *m::Person: Pure { ~src m::Raw label: $src.name } )
                ###Connection
                RelationalDatabaseConnection s::DBDuckDB { store: s::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime m::RT1 { mappings: [m::M2M, m::BaseA]; connections: [ s::DB: [ c0: s::DBDuckDB ] ]; }
                Runtime m::RT2 { mappings: [m::M2M, m::BaseB]; connections: [ s::DB: [ c0: s::DBDuckDB ] ]; }
                """;
        try (Sessions.Session c = TestBackends.platform().openSession()) {
            try (Fixture st = Fixture.on(c)) {
                st.execute("CREATE TABLE A (NAME VARCHAR)");
                st.execute("INSERT INTO A VALUES ('fromA')");
                st.execute("CREATE TABLE B (NAME VARCHAR)");
                st.execute("INSERT INTO B VALUES ('fromB')");
            }
            var ctx = Compiler.compileModel(model);
            SpecCompiler specs = new SpecCompiler(ctx);
            StoreResolver one = new StoreResolver(ctx, specs);
            String q = "m::Person.all()->project(~[l: p|$p.label])";
            var b1 = specs.typeQueryBody(NameResolver.resolveQuery(com.legend.testing.Own.spec(q)));
            String sql1 = TestBackends.platform().dialect().render(new Lowerer(com.legend.lowering.PlatformRegistrations.catalogTable()).lower(one.resolve(b1, "m::RT1")));
            var b2 = specs.typeQueryBody(NameResolver.resolveQuery(com.legend.testing.Own.spec(q)));
            String sql2 = TestBackends.platform().dialect().render(new Lowerer(com.legend.lowering.PlatformRegistrations.catalogTable()).lower(one.resolve(b2, "m::RT2")));
            assertTrue(sql1.contains("FROM A"), sql1);
            assertTrue(sql2.contains("FROM B"),
                    "the SAME resolver instance under a different runtime must"
                            + " re-compose, never serve the memoized store: " + sql2);
        }
    }

    @Test
    @DisplayName("H5-7: a lambda's parameter in a transform is its own, whatever the source's row is called")
    void aTransformsLambdaParameterIsItsOwn() {
        String model = MODEL.replace("fullName: $src.firstName + ' ' + $src.lastName,",
                "fullName: [$src.firstName]->map(row|$row + $src.lastName)->toOne(),");
        String sql = ResolvedSql.of(model, "m::Person.all()->project(~[f: p|$p.fullName])", "m::RT");
        assertEquals(List.of("AnnAsh", "BobBay"), exec(sql).stream().sorted().toList(), sql);
    }

    @Test
    @DisplayName("a model-to-model set is read under a mapping where no runtime is named")
    void aSetIsReadWhereNoRuntimeIsNamed() {
        var ctx = Compiler.compileModel(MODEL);
        SpecCompiler specs = new SpecCompiler(ctx);
        List<TypedSpec> body = specs.typeQueryBody(NameResolver.resolveQuery(
                com.legend.testing.Own.spec("m::Person.all()->project(~[f: p|$p.fullName])")));
        String sql = TestBackends.platform().dialect().render(
                new Lowerer(com.legend.lowering.PlatformRegistrations.catalogTable())
                        .lower(new StoreResolver(ctx, specs).resolve(body, null, "m::M")));
        assertEquals(List.of("Ann Ash", "Bob Bay"), exec(sql).stream().sorted().toList(), sql);
    }

    @Test
    @DisplayName("H5-4: association navigation from an M2M source is LOUD (H5b)")
    void m2mAssociationNavigationIsLoud() {
        String badModel = MODEL.replace("age: $src.age }",
                "age: $src.age, extra: $src.boss.age }")
                .replace("Class m::RawPerson { firstName: String[1]; lastName: String[1]; age: Integer[1]; }",
                        "Class m::RawPerson { firstName: String[1]; lastName: String[1]; age: Integer[1]; }\n"
                        + "            Association m::B { boss: m::RawPerson[1]; reports: m::RawPerson[*]; }");
        // shape probe only: composing must refuse loudly, not emit silent SQL
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> {
            var ctx = Compiler.compileModel(badModel
                    .replace("age: Integer[1]; }", "age: Integer[1]; extra: Integer[1]; }"));
            SpecCompiler specs = new SpecCompiler(ctx);
            List<TypedSpec> body = specs.typeQueryBody(NameResolver.resolveQuery(
                    com.legend.testing.Own.spec("m::Person.all()->project(~[e: p|$p.extra])")));
            new StoreResolver(ctx, specs).resolve(body, "m::RT");
        });
    }
}
