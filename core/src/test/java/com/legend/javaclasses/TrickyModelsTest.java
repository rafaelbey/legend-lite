// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Models whose names and shapes sit where a generator goes wrong: each is written, compiled and used. */
class TrickyModelsTest {

    private static Map<String, String> sources(String model, Map<String, String> settings) {
        return JavaClassGenerator.generate(Zoo.of(model), JavaClassOptions.of(settings));
    }

    private static ClassLoader loaded(String model, Map<String, String> settings) throws Exception {
        Map<String, String> all = new TreeMap<>(Javac.STUBS);
        Map<String, String> written = sources(model, settings);
        all.putAll(written);
        Path out = Files.createTempDirectory("javaclasses-tricky");
        assertEquals(List.of(), Javac.compile(all, 17, out), written.toString());
        return Javac.loader(out);
    }

    private static Object made(ClassLoader loader, String type) throws Exception {
        return loader.loadClass(type).getConstructor().newInstance();
    }

    private static Object call(Object target, String method, Object... args) throws Exception {
        for (var m : target.getClass().getMethods()) {
            if (m.getName().equals(method) && m.getParameterCount() == args.length) {
                try {
                    return m.invoke(target, args);
                } catch (InvocationTargetException raised) {
                    throw (Exception) raised.getCause();
                }
            }
        }
        throw new AssertionError(target.getClass() + " has no " + method + "/" + args.length);
    }

    private static List<String> refused(String model, Map<String, String> settings) {
        return assertThrows(JavaClassGenerator.Refused.class, () -> sources(model, settings)).reasons();
    }

    @Test
    void aClassNamedAsAnotherClasssImplementationIsRefused() {
        String model = "Class a::Thing { x: String[1]; }\nClass a::ThingImpl { y: String[1]; }\n";
        List<String> reasons = refused(model, Map.of("inheritance", "interfaces"));
        assertEquals(List.of("a::ThingImpl: its Java type a.ThingImpl is also written for a::Thing (rename one with"
                + " class-prefix, class-suffix, impl-suffix or a package of its own)"), reasons);
        // a record in a hierarchy is an interface and its implementation too
        assertEquals(List.of("a::ShapeImpl: its Java type a.ShapeImpl is also written for a::Shape (rename one with"
                + " class-prefix, class-suffix, impl-suffix or a package of its own)"),
                refused("Class a::Shape { x: String[1]; }\nClass a::Sq extends a::Shape { y: String[1]; }\n"
                        + "Class a::ShapeImpl { z: String[1]; }\n", Map.of("preset", "record")));
        // with another suffix both are written, and as classes there is nothing to share
        assertEquals(Set.of("a/Thing.java", "a/ThingBase.java", "a/ThingImpl.java", "a/ThingImplBase.java"),
                sources(model, Map.of("inheritance", "interfaces", "impl-suffix", "Base")).keySet());
        assertEquals(Set.of("a/Thing.java", "a/ThingImpl.java"), sources(model, Map.of()).keySet());
        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
                () -> JavaClassOptions.of(Map.of("impl-suffix", "")));
        assertTrue(empty.getMessage().contains("impl-suffix"), empty.getMessage());
    }

    @Test
    void aTypeNamedAsAPackageOrAsAnotherButForCaseIsRefused() {
        List<String> aPackage = refused("Class a::Foo { x: String[1]; }\nClass a::Foo::Bar { y: String[1]; }\n",
                Map.of());
        assertEquals(1, aPackage.size(), aPackage.toString());
        assertTrue(aPackage.get(0).startsWith("a::Foo: its Java type a.Foo is named as the Java package that holds"
                + " a::Foo::Bar"), aPackage.get(0));
        // an implementation is a type written as much as its interface is
        String beside = "Class a::Foo { x: String[1]; }\nClass a::FooImpl::Bar { y: String[1]; }\n";
        String named = "a::Foo: its Java type a.FooImpl is named as the Java package that holds a::FooImpl::Bar (a"
                + " type and a package cannot share a name: give one a package of its own, or the implementations"
                + " another impl-suffix)";
        assertEquals(List.of(named), refused(beside, Map.of("inheritance", "interfaces")));
        assertEquals(List.of(named), refused(beside + "Class a::Sub extends a::Foo { z: String[1]; }\n",
                Map.of("preset", "record")));
        assertEquals(Set.of("a/Foo.java", "a/FooImpl/Bar.java"), sources(beside, Map.of()).keySet());
        assertEquals(4, sources(beside, Map.of("inheritance", "interfaces", "impl-suffix", "Default")).size());
        List<String> byCase = refused("Class a::Foo { x: String[1]; }\nClass a::FOO { y: String[1]; }\n", Map.of());
        assertEquals(1, byCase.size(), byCase.toString());
        assertTrue(byCase.get(0).contains("is also written for"), byCase.get(0));
    }

    @Test
    void aClassBesideAPackageOfItsNameInAnotherCaseIsWritten() throws Exception {
        String model = "Class a::Trade { x: String[1]; }\nClass a::trade::Leg { y: a::Trade[0..1]; }\n";
        assertEquals(Set.of("a/Trade.java", "a/trade/Leg.java"), sources(model, Map.of()).keySet());
        loaded(model, Map.of());
        loaded(model, Map.of("inheritance", "interfaces"));
    }

    @Test
    void aCopyingConstructorCopiesWhateverElseTheSuperclassTakes() throws Exception {
        // the superclass's one property is of the subclass's type, so its constructor of all properties takes one
        String model = "Class p::Parent { child: p::Child[0..1]; }\n"
                + "Class p::Child extends p::Parent { x: String[0..1]; }\n";
        Map<String, String> settings = Map.of("style", "bean", "all-args-constructor", "true", "copy-constructor",
                "true");
        ClassLoader loader = loaded(model, settings);
        Class<?> child = loader.loadClass("p.Child");
        Object held = made(loader, "p.Child");
        Object original = made(loader, "p.Child");
        call(original, "setChild", held);
        call(original, "setX", "x");
        Object copy = child.getConstructor(child).newInstance(original);
        assertTrue(call(copy, "getChild") == held, "the copy holds what the original holds, not the original");
        assertEquals(original, copy);
        // and the constructor of all properties still holds what it is given
        Object given = child.getConstructor(child, String.class).newInstance(original, "y");
        assertTrue(call(given, "getChild") == original);

        // where the two constructors would be one, the class is refused and says which options to change
        List<String> reasons = refused("Class a::Node { next: a::Node[0..1]; }\n"
                + "Class a::Sub extends a::Node { x: String[0..1]; }\n", settings);
        assertEquals(List.of("a::Node: its one property is of its own type, so the constructor that takes every"
                + " property and the one that copies another would be one constructor (turn off"
                + " all-args-constructor or copy-constructor, or exclude the class)"), reasons);
        loaded("Class a::Node { next: a::Node[0..1]; }\n", Map.of("style", "bean", "copy-constructor", "true"));
    }

    @Test
    void aBuildersAddersKeepOneNameDownAHierarchy() throws Exception {
        String model = "Class b::P { tag: String[*]; }\nClass b::C extends b::P { addTag: String[0..1]; }\n";
        for (String style : List.of("bean", "immutable")) {
            ClassLoader loader = loaded(model, Map.of("style", style, "builder", "true"));
            Object builder = loader.loadClass("b.C").getMethod("builder").invoke(null);
            call(builder, "addTag_", "one");
            call(builder, "addTag", "the property");
            Object c = call(builder, "build");
            assertEquals(List.of("one"), call(c, "getTag"), style);
            assertEquals("the property", call(c, "getAddTag"), style);
            // the superclass's builder names its method as the subclass's does
            Object above = loader.loadClass("b.P").getMethod("builder").invoke(null);
            call(above, "addTag_", "one");
            assertEquals(List.of("one"), call(call(above, "build"), "getTag"), style);
        }
    }

    @Test
    void namesMadeUpForTwoMembersNeverMeet() throws Exception {
        // each list's adder would be addTag_ were it named alone; one name over one parameter type is given once
        String same = "Class n::T { tag: String[*]; tag_: String[*]; addTag: String[0..1]; }\n";
        String built = sources(same, Map.of("style", "immutable", "builder", "true")).get("n/T.java");
        assertTrue(built.contains(" addTag_(String value)") && built.contains(" addTag__(String value)"), built);
        loaded(same, Map.of("style", "immutable", "builder", "true"));
        // Java compares parameters without their type arguments: a collection of text and one of numbers are one
        loaded("Class n::T { tag: String[*]; tag_: Integer[*]; addAllTag: String[0..1]; }\n",
                Map.of("style", "immutable", "builder", "true"));
        // letters outside ASCII are letters
        loaded("Class n::T { 'é': String[*]; 'é_': String[*]; 'addÉ': String[0..1]; }\n",
                Map.of("style", "bean", "builder", "true"));
        // a record's getters beside components named as getters
        loaded("Class n::T { x: String[0..1]; x_: String[0..1]; getX: String[0..1]; }\n",
                Map.of("style", "record", "accessors", "bean"));
    }

    @Test
    void classesThatShareNoPropertyNameTheirMembersAlike() throws Exception {
        // two subclasses with a property each of one name, and a third whose property is named as their adder
        String model = """
                Class s::Shape { id: String[1]; }
                Class s::Circle extends s::Shape { name: String[1]; tag: String[*]; }
                Class s::Square extends s::Shape { name: String[1]; tag: String[*]; }
                Class s::Tri extends s::Shape { addTag: String[0..1]; getName: String[0..1]; }
                """;
        ClassLoader records = loaded(model, Map.of("style", "record", "accessors", "bean"));
        for (String type : List.of("s.CircleImpl", "s.SquareImpl")) {
            assertEquals(String.class, records.loadClass(type).getMethod("getName").getReturnType(), type);
        }
        for (String style : List.of("bean", "immutable")) {
            ClassLoader loader = loaded(model, Map.of("style", style, "builder", "true"));
            for (String type : List.of("s.Circle", "s.Square")) {
                Class<?> builder = loader.loadClass(type + "$Builder");
                assertEquals(builder, builder.getMethod("addTag", String.class).getReturnType(), type);
                assertEquals(builder, builder.getMethod("addAllTag", Collection.class).getReturnType(), type);
            }
        }
        // where one class holds both, the made-up name moves aside, in the class above as in the one below
        String below = model + "Class s::Dot extends s::Circle { addTag: String[0..1]; }\n";
        ClassLoader loader = loaded(below, Map.of("style", "immutable", "builder", "true"));
        for (String type : List.of("s.Circle", "s.Dot")) {
            assertEquals(1, java.util.Arrays.stream(loader.loadClass(type + "$Builder").getMethods())
                    .filter(m -> m.getName().equals("addTag_")).map(m -> m.getParameterTypes()[0]).distinct()
                    .count(), type);
        }
        Class<?> square = loader.loadClass("s.Square$Builder");
        assertEquals(square, square.getMethod("addTag", String.class).getReturnType());
    }

    @Test
    void aTypeToldOfOneMemberTwiceKeepsIt() {
        Src file = new Src("p", Set.of(), "    ");
        file.openType("class T");
        file.method("add", List.of("java.util.Collection<? extends String>"));
        file.method("add", List.of("String"));
        file.constructor(List.of("T"));
        file.method("T", List.of("T"));
        assertEquals(List.of(), file.twice(), "a name over other parameter types, and a method named as its type");
        file.method("add", List.of("java.util.Collection<? extends Long>"));
        file.constructor(List.of("T"));
        file.openType("class Inner");
        file.method("add", List.of("String"));
        file.close();
        assertEquals(List.of("add(java.util.Collection)", "a constructor (T)"), file.twice());
        file.open("void body()");
        assertThrows(IllegalStateException.class, () -> file.method("inside", List.of()));
    }

    @Test
    void aPropertyNamedAsThePackageLeavesAnEnumerationsDefaultReadable() throws Exception {
        String model = """
                Enum trade::Status { OPEN, CLOSED }
                Class trade::Fill { trade: String[1]; Status: String[0..1]; state: trade::Status[1] = trade::Status.CLOSED; }
                """;
        for (Map<String, String> settings : List.<Map<String, String>>of(Map.of("style", "bean"),
                Map.of("style", "immutable", "builder", "true"))) {
            ClassLoader loader = loaded(model, settings);
            Object fill = settings.containsKey("builder")
                    ? call(call(call(loader.loadClass("trade.Fill").getMethod("builder").invoke(null), "trade", "t"),
                            "build"), "getState")
                    : call(made(loader, "trade.Fill"), "getState");
            assertEquals("CLOSED", fill.toString(), settings.toString());
        }
    }

    @Test
    void aRecordsGettersStandBesideItsComponents() throws Exception {
        String model = "Class r::G { x: String[0..1]; getX: String[0..1]; flag: Boolean[1]; isFlag: Boolean[1]; }\n"
                + "Class r::Sub extends r::G { getFlag: String[0..1]; }\n";
        for (String inheritance : List.of("classes", "interfaces")) {
            Map<String, String> settings = Map.of("style", "record", "accessors", "bean", "primitives", "true",
                    "inheritance", inheritance);
            loaded(model, settings);
            String g = sources(model, settings).get("r/G.java");
            assertTrue(g.contains(" getX_()") && g.contains(" isFlag_()") && g.contains(" getGetX()"), g);
        }
    }

    @Test
    void keysDeclaredBelowAClassWithNoneDecideEquality() throws Exception {
        String model = """
                Class k::Base { note: String[0..1]; }
                Class k::Keyed extends k::Base { <<equality.Key>> id: Integer[1]; }
                Class k::Leaf extends k::Keyed { more: String[0..1]; }
                """;
        ClassLoader loader = loaded(model, Map.of("style", "bean"));
        for (String type : List.of("k.Keyed", "k.Leaf")) {
            Object one = made(loader, type);
            Object two = made(loader, type);
            call(one, "setId", 7L);
            call(two, "setId", 7L);
            call(one, "setNote", "one");
            call(two, "setNote", "two");
            assertEquals(one, two, type + ": the key is the same, and the superclass's note is no key");
            assertEquals(one.hashCode(), two.hashCode());
            call(two, "setId", 8L);
            assertNotEquals(one, two);
        }
        Object keyed = made(loader, "k.Keyed");
        Object leaf = made(loader, "k.Leaf");
        call(keyed, "setId", 7L);
        call(leaf, "setId", 7L);
        assertNotEquals(keyed, leaf, "two classes are never equal");
        // a class with no key anywhere compares all it holds
        Object base = made(loader, "k.Base");
        Object other = made(loader, "k.Base");
        call(base, "setNote", "one");
        call(other, "setNote", "two");
        assertNotEquals(base, other);
    }

    @Test
    void aSetterThatRefusesAListKeepsTheOneItHad() throws Exception {
        String model = "Class m::Pair { both: Integer[2]; some: String[1..*]; few: String[0..3]; }\n";
        for (String collections : List.of("List", "Collection")) {
            Object pair = made(loaded(model, Map.of("style", "bean", "validate", "multiplicity", "collections",
                    collections)), "m.Pair");
            call(pair, "setBoth", List.of(1L, 2L));
            assertThrows(IllegalArgumentException.class, () -> call(pair, "setBoth", List.of(1L)));
            assertEquals(List.of(1L, 2L), new ArrayList<>((Collection<?>) call(pair, "getBoth")));
            call(pair, "setSome", List.of("a"));
            assertThrows(IllegalArgumentException.class, () -> call(pair, "setSome", List.of()));
            assertEquals(List.of("a"), new ArrayList<>((Collection<?>) call(pair, "getSome")));
            assertThrows(IllegalArgumentException.class, () -> call(pair, "setFew", List.of("a", "b", "c", "d")));
            assertEquals(List.of(), new ArrayList<>((Collection<?>) call(pair, "getFew")));
        }
    }

    /** What a serializer that reads fields does: every field that is not static or transient, and what it holds. */
    private static void walkFields(Object value, IdentityHashMap<Object, Boolean> above) throws Exception {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
            return;
        }
        assertNull(above.put(value, true), "a serializer that reads fields never ends: " + value.getClass());
        if (value instanceof Collection<?> many) {
            for (Object each : many) {
                walkFields(each, above);
            }
        } else {
            for (Field field : value.getClass().getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !Modifier.isTransient(field.getModifiers())) {
                    field.setAccessible(true);
                    walkFields(field.get(value), above);
                }
            }
        }
        above.remove(value);
    }

    @Test
    void anAssociationsBackEndIsLeftOutOfGsonsWalk() throws Exception {
        String model = """
                Class g::Owner { name: String[1]; }
                Class g::Pet { name: String[1]; }
                Association g::Owns { owner: g::Owner[0..1]; pets: g::Pet[*]; }
                """;
        Map<String, String> settings = Map.of("style", "bean", "json", "gson");
        String pet = sources(model, settings).get("g/Pet.java");
        assertTrue(pet.contains("private transient Owner owner;"), pet);
        assertFalse(pet.contains("@SerializedName(\"owner\")"), pet);
        ClassLoader loader = loaded(model, settings);
        Object owner = made(loader, "g.Owner");
        Object rex = made(loader, "g.Pet");
        call(owner, "setName", "Ann");
        call(rex, "setName", "Rex");
        call(owner, "setPets", new ArrayList<>(List.of(rex)));
        call(rex, "setOwner", owner);
        walkFields(owner, new IdentityHashMap<>());
        walkFields(rex, new IdentityHashMap<>());
    }

    @Test
    void anAbstractClassBehindAnInterfaceNamesNoImplementation() throws Exception {
        String model = """
                Class <<typemodifiers.abstract>> j::Alone { x: String[0..1]; }
                Class <<typemodifiers.abstract>> j::Shape { name: String[1]; }
                Class j::Circle extends j::Shape { radius: Float[1]; }
                """;
        Map<String, String> settings = Map.of("inheritance", "interfaces", "json", "jackson");
        Map<String, String> files = sources(model, settings);
        assertEquals(Set.of("j/Alone.java", "j/Circle.java", "j/CircleImpl.java", "j/Shape.java"), files.keySet());
        assertFalse(files.get("j/Alone.java").contains("JsonDeserialize"), files.get("j/Alone.java"));
        loaded(model, settings);
    }

    @Test
    void aLiteralDefaultIsWrittenOrSaidNotToBe() throws Exception {
        // a negative number as a default is Pure's grammar, which lite reads; legend-engine's has none
        String model = """
                Enum d::E { A, B }
                Class d::D
                {
                    a: Integer[1] = %s;
                    c: StrictDate[1] = %%2020-01-31;
                    n: Number[1] = 5;
                    h: Float[1] = %s;
                    e: Decimal[1] = 1D;
                    big: Integer[1] = 3000000000;
                    s: String[1] = 'x';
                    en: d::E[1] = d::E.B;
                    t: DateTime[1] = %%2020-01-01T10:00:00;
                }
                """.formatted("-1", "-2.5");
        ClassLoader loader = loaded(model, Map.of("style", "bean"));
        Object d = made(loader, "d.D");
        assertEquals(-1L, call(d, "getA"));
        assertEquals(java.time.LocalDate.of(2020, 1, 31), call(d, "getC"));
        assertEquals(5L, call(d, "getN"));
        assertEquals(-2.5d, call(d, "getH"));
        assertEquals(new java.math.BigDecimal("1"), call(d, "getE"));
        assertEquals(3000000000L, call(d, "getBig"));
        assertEquals("x", call(d, "getS"));
        assertEquals("B", call(d, "getEn").toString());
        assertNull(call(d, "getT"));
        String written = sources(model, Map.of("style", "bean")).get("d/D.java");
        String note = "The model gives it a default that is not a literal Java can hold here: it is not written.";
        assertEquals(1, written.split(java.util.regex.Pattern.quote(note), -1).length - 1, written);

        // each number's Java type takes the literal it can hold
        Map<String, String> narrow = Map.of("style", "bean", "integer", "Integer", "decimal", "Double", "float",
                "Float", "number", "BigDecimal");
        Object n = made(loaded(model, narrow), "d.D");
        assertEquals(-1, call(n, "getA"));
        assertEquals(new java.math.BigDecimal("5"), call(n, "getN"));
        assertEquals(-2.5f, call(n, "getH"));
        assertEquals(1d, call(n, "getE"));
        assertNull(call(n, "getBig"), "an Integer cannot hold it, so it is not written");
        assertEquals(2, sources(model, narrow).get("d/D.java").split(java.util.regex.Pattern.quote(note), -1).length
                - 1);

        Object wide = made(loaded(model, Map.of("style", "bean", "integer", "BigInteger", "float", "BigDecimal",
                "primitives", "true")), "d.D");
        assertEquals(new java.math.BigInteger("3000000000"), call(wide, "getBig"));
        assertEquals(new java.math.BigDecimal("-2.5"), call(wide, "getH"));
    }

    @Test
    void aDefaultIsWrittenOnlyWhereItsJavaTypeHoldsTheVeryNumber() throws Exception {
        String model = """
                Class x::N
                {
                    exact: Number[1] = 0.12345678901234567890123D;
                    half: Number[1] = 0.5;
                    whole: Number[1] = 7;
                    precise: Decimal[1] = 0.12345678901234567890123D;
                    quarter: Decimal[1] = 0.25D;
                    tenth: Float[1] = 0.1;
                    odd: Float[1] = 16777217.0;
                }
                """;
        Object n = made(loaded(model, Map.of("style", "bean")), "x.N");
        assertEquals(new java.math.BigDecimal("0.12345678901234567890123"), call(n, "getExact"));
        assertEquals(0.5d, call(n, "getHalf"));
        assertEquals(7L, call(n, "getWhole"));
        assertEquals(new java.math.BigDecimal("0.12345678901234567890123"), call(n, "getPrecise"));
        assertEquals(0.1d, call(n, "getTenth"));
        assertEquals(16777217.0d, call(n, "getOdd"));

        // a Double and a Float take a default they can hold, and leave one whose digits they would lose
        Map<String, String> narrow = Map.of("style", "bean", "decimal", "Double", "float", "Float");
        Object m = made(loaded(model, narrow), "x.N");
        assertNull(call(m, "getPrecise"));
        assertEquals(0.25d, call(m, "getQuarter"));
        assertEquals(0.1f, call(m, "getTenth"));
        assertNull(call(m, "getOdd"));
        String written = sources(model, narrow).get("x/N.java");
        String note = "The model gives it a default that is not a literal Java can hold here: it is not written.";
        assertEquals(2, written.split(java.util.regex.Pattern.quote(note), -1).length - 1, written);
    }

    @Test
    void anAssociationToAClassNotWrittenIsSaidOrTakesItsJavaType() throws Exception {
        String model = """
                Class e::Kept { name: String[1]; }
                Class e::Dropped { name: String[1]; }
                Association e::Link { kept: e::Kept[0..1]; dropped: e::Dropped[*]; }
                """;
        for (Map<String, String> leftOut : List.of(Map.of("style", "bean", "exclude", "e::Dropped"),
                Map.of("style", "bean", "only", "e::Kept"))) {
            Map<String, String> files = sources(model, leftOut);
            assertEquals(Set.of("e/Kept.java"), files.keySet());
            String kept = files.get("e/Kept.java");
            assertTrue(kept.contains("The association e::Link's end dropped leads to e::Dropped, which is not"
                    + " written, so it is"), kept);
            assertFalse(kept.contains("getDropped"), kept);
        }
        Map<String, String> mapped = sources(model, Map.of("style", "bean", "type.e::Dropped", "java.lang.Object"));
        assertEquals(Set.of("e/Kept.java"), mapped.keySet());
        assertTrue(mapped.get("e/Kept.java").contains("List<Object> getDropped()"), mapped.get("e/Kept.java"));
        loaded(model, Map.of("style", "bean", "type.e::Dropped", "java.lang.Object"));
    }

    @Test
    void aPropertyNamedAsAnEndItsSupertypeHoldsIsRefused() throws Exception {
        String model = """
                Class h::P { id: String[1]; }
                Class h::Q { id: String[1]; }
                Class h::S extends h::P { q: String[1]; }
                Association h::PQ { p: h::P[0..1]; q: h::Q[0..1]; }
                """;
        String asInterface = "h::S.q: a property of that name hides the end of the association h::PQ that h::P"
                + " holds, and as an interface h::S is also a h::P, whose getter it cannot change (rename the"
                + " property, exclude the class, or set associations=false)";
        assertEquals(List.of(asInterface), refused(model, Map.of("style", "bean", "inheritance", "interfaces")));
        assertEquals(List.of(asInterface), refused(model, Map.of("style", "record", "accessors", "bean",
                "associations", "true")));
        List<String> asClass = refused(model, Map.of("style", "bean"));
        assertEquals(List.of("h::S.q: its Java name 'q' is another property's (set name-clash=suffix, or exclude"
                + " the class)"), asClass);
        // with no end written there is nothing to hide; and a class's own end is hidden as the model hides it
        loaded(model, Map.of("style", "bean", "inheritance", "interfaces", "associations", "false"));
        String own = model.replace("Class h::P { id: String[1]; }", "Class h::P { id: String[1]; q: String[0..1]; }")
                .replace("Class h::S extends h::P { q: String[1]; }", "Class h::S extends h::P { r: String[1]; }");
        loaded(own, Map.of("style", "bean", "inheritance", "interfaces"));
        loaded(own, Map.of("style", "bean"));
    }

    @Test
    void theModelsOwnClassesUnderMetaAreWritten() {
        String model = "Class meta::acme::Thing { x: String[1]; }\nEnum meta::acme::Kind { A }\n"
                + "Class a::Other { y: Integer[1]; }\n";
        assertEquals(Set.of("a/Other.java", "meta/acme/Kind.java", "meta/acme/Thing.java"),
                sources(model, Map.of()).keySet());
    }

    @Test
    void namesTheWriterUsesItselfAreLeftFree() throws Exception {
        String model = """
                Enum c::E { pureName, PURE_PATH, fromPureName, values }
                Class c::P
                {
                    Objects: String[1];
                    String: String[0..1];
                    List: String[*];
                    Collections: Integer[0..1];
                    PURE_PATH: String[0..1];
                    serialVersionUID: Integer[0..1];
                    java: String[0..1];
                }
                Class c::B { tag: String[*]; addTag: String[0..1]; addAllTag: String[0..1]; }
                """;
        for (Map<String, String> settings : List.<Map<String, String>>of(
                Map.of("style", "bean", "all-args-constructor", "true", "copy-constructor", "true", "serializable",
                        "true", "validate", "multiplicity", "builder", "true"),
                Map.of("style", "immutable", "serializable", "true", "collections", "Set", "builder", "true"),
                Map.of("style", "record", "java", "17"),
                Map.of("style", "immutable", "inheritance", "interfaces", "java", "8"))) {
            ClassLoader loader = loaded(model, settings);
            Class<?> e = loader.loadClass("c.E");
            Object named = e.getMethod("fromPureName", String.class).invoke(null, "pureName");
            assertEquals("pureName", call(named, "pureName"), settings.toString());
            assertEquals("c::E", e.getField("PURE_PATH_").get(null));
        }
        ClassLoader loader = loaded(model, Map.of("style", "immutable", "builder", "true"));
        Object builder = loader.loadClass("c.B").getMethod("builder").invoke(null);
        call(builder, "addTag_", "one");
        call(builder, "addTag", "a property of that name");
        Object b = call(builder, "build");
        assertEquals(List.of("one"), call(b, "getTag"));
        assertEquals("a property of that name", call(b, "getAddTag"));
    }

    @Test
    void aTemporalClassBelowATemporalClassRepeatsNoDate() throws Exception {
        String model = """
                Class <<temporal.businesstemporal>> t::A { x: String[1]; }
                Class <<temporal.businesstemporal>> t::B extends t::A { y: String[1]; }
                Class <<temporal.bitemporal>> t::C extends t::A { z: String[1]; }
                """;
        for (String style : List.of("bean", "immutable", "record")) {
            Map<String, String> settings = Map.of("style", style, "milestoning", "fields");
            Map<String, String> files = sources(model, settings);
            assertTrue(files.get("t/A.java").contains("businessDate"), files.get("t/A.java"));
            loaded(model, settings);
        }
        Map<String, String> files = sources(model, Map.of("style", "bean", "milestoning", "fields"));
        assertFalse(files.get("t/B.java").contains("private") && files.get("t/B.java").contains(" businessDate;"),
                files.get("t/B.java"));
        assertTrue(files.get("t/C.java").contains(" processingDate;"), files.get("t/C.java"));
        assertFalse(files.get("t/C.java").contains(" businessDate;"), files.get("t/C.java"));

        // two temporal supertypes bring one date, whichever way the supertypes are written
        String two = """
                Class <<temporal.businesstemporal>> u::A { x: String[1]; }
                Class <<temporal.businesstemporal>> u::B { y: String[1]; }
                Class u::C extends u::A, u::B { z: String[1]; }
                """;
        for (String inheritance : List.of("classes", "interfaces")) {
            ClassLoader loader = loaded(two, Map.of("style", "bean", "milestoning", "fields", "inheritance",
                    inheritance));
            Object c = made(loader, inheritance.equals("classes") ? "u.C" : "u.CImpl");
            long dates = java.util.Arrays.stream(c.getClass().getMethods())
                    .filter(m -> m.getName().equals("getBusinessDate")).count();
            assertEquals(1, dates, inheritance);
        }
    }

    @Test
    void cleaningRemovesAnOldNameBeforeItsNewCaseIsWritten() throws Exception {
        Path folder = Files.createTempDirectory("javaclasses-clean");
        String old = sources("Class a::FOO { x: String[1]; }\n", Map.of()).get("a/FOO.java");
        Map<String, String> renamed = sources("Class a::Foo { x: String[1]; }\n", Map.of());
        JavaClassFiles.write(folder, Map.of("a/FOO.java", old), false, false);
        JavaClassFiles.Outcome outcome = JavaClassFiles.write(folder, renamed, false, true);
        assertEquals(List.of("a/Foo.java"), outcome.written());
        assertEquals(List.of("a/FOO.java"), outcome.removed());
        assertEquals(renamed.get("a/Foo.java"), Files.readString(folder.resolve("a/Foo.java")));
        try (var all = Files.list(folder.resolve("a"))) {
            assertEquals(List.of("Foo.java"), all.map(p -> p.getFileName().toString()).toList());
        }
    }

    @Test
    void aLongHeaderDoesNotHideTheGeneratorsMark() throws Exception {
        Path folder = Files.createTempDirectory("javaclasses-header");
        String header = "line\n".repeat(300);
        String model = "Class a::Foo { x: String[1]; }\n";
        Map<String, String> files = sources(model, Map.of("header", header));
        JavaClassFiles.write(folder, files, false, false);
        JavaClassFiles.Outcome again = JavaClassFiles.write(folder, files, false, true);
        assertEquals(List.of("a/Foo.java"), again.unchanged());
        assertEquals(List.of(), again.removed());
        Files.writeString(folder.resolve("a/Mine.java"), "package a;\nclass Mine { }\n");
        Map<String, String> clash = new TreeMap<>(files);
        clash.put("a/Mine.java", files.get("a/Foo.java"));
        assertThrows(IllegalArgumentException.class, () -> JavaClassFiles.write(folder, clash, false, false));
    }
}
