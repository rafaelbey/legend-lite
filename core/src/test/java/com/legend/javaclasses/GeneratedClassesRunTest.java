// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** The generated classes compiled, loaded and used as a person's code would use them. */
class GeneratedClassesRunTest {

    private static ClassLoader loaded(Map<String, String> settings) throws Exception {
        Map<String, String> sources = new TreeMap<>(Javac.STUBS);
        sources.putAll(Zoo.generate(settings));
        var out = Files.createTempDirectory("javaclasses-run");
        assertEquals(List.of(), Javac.compile(sources, 17, out));
        return Javac.loader(out);
    }

    private static Object call(Object target, String method, Object... args) throws Exception {
        for (var m : target.getClass().getMethods()) {
            if (m.getName().equals(method) && m.getParameterCount() == args.length) {
                try {
                    m.setAccessible(true);
                    return m.invoke(target, args);
                } catch (InvocationTargetException raised) {
                    throw (Exception) raised.getCause();
                }
            }
        }
        throw new AssertionError(target.getClass() + " has no " + method + "/" + args.length);
    }

    private static Object callStatic(Class<?> type, String method, Object... args) throws Exception {
        for (var m : type.getMethods()) {
            if (m.getName().equals(method) && m.getParameterCount() == args.length
                    && Modifier.isStatic(m.getModifiers())) {
                try {
                    return m.invoke(null, args);
                } catch (InvocationTargetException raised) {
                    throw (Exception) raised.getCause();
                }
            }
        }
        throw new AssertionError(type + " has no static " + method);
    }

    @Test
    void aBeanIsSetReadComparedAndPrinted() throws Exception {
        ClassLoader zoo = loaded(Map.of());
        Class<?> toyType = zoo.loadClass("zoo.Toy");
        Object toy = toyType.getConstructor().newInstance();
        call(toy, "setLabel", "ball");
        call(toy, "setSqueaks", true);
        Object same = toyType.getConstructor().newInstance();
        call(same, "setLabel", "ball");
        call(same, "setSqueaks", true);
        assertEquals(toy, same);
        assertEquals(toy.hashCode(), same.hashCode());
        assertEquals("Toy{squeaks=true, label=ball}", toy.toString());
        assertEquals("Fields{x=null}", zoo.loadClass("zoo.Fields").getConstructor().newInstance().toString());
        call(same, "setLabel", "bone");
        assertNotEquals(toy, same);
        // a [1] property refuses null where it is set, naming the property
        NullPointerException refused = assertThrows(NullPointerException.class, () -> call(toy, "setLabel",
                new Object[] {null}));
        assertEquals("label", refused.getMessage());
        // a list is never null, and a default that is a literal starts the field
        Object dog = zoo.loadClass("zoo.Dog").getConstructor().newInstance();
        assertEquals(List.of(), call(dog, "getTags"));
        assertEquals(4L, call(dog, "getLegs"));
        assertEquals(true, call(dog, "getGood"));
        assertEquals("RED", call(dog, "getKind").toString());
        call(dog, "setTags", new Object[] {null});
        assertEquals(List.of(), call(dog, "getTags"));
        // an association's two ends hold each other, and neither equals, hashCode nor toString follows them
        Object named = zoo.loadClass("zoo.Named").getConstructor().newInstance();
        call(toy, "setOwner", named);
        call(named, "setPets", new java.util.ArrayList<>(List.of(toy)));
        assertEquals("Toy{squeaks=true, label=ball}", toy.toString());
        assertEquals(toy.hashCode(), toy.hashCode());
        // the class with two supertypes extends the first and holds the second's property itself
        assertEquals(zoo.loadClass("zoo.Animal"), zoo.loadClass("zoo.Dog").getSuperclass());
        call(dog, "setLabel", "rex");
        assertEquals("rex", call(dog, "getLabel"));
        assertTrue(Modifier.isAbstract(zoo.loadClass("zoo.Animal").getModifiers()));
        assertEquals("zoo::Dog", zoo.loadClass("zoo.Dog").getField("PURE_PATH").get(null));
    }

    @Test
    void equalityIsByTheModelsKeysWhereItHasThem() throws Exception {
        ClassLoader zoo = loaded(Map.of());
        Class<?> puppy = zoo.loadClass("zoo.Puppy");
        Object one = puppy.getConstructor().newInstance();
        Object other = puppy.getConstructor().newInstance();
        call(one, "setId", 7L);
        call(other, "setId", 7L);
        call(one, "setName", "a");
        call(other, "setName", "b");
        assertEquals(one, other, "Animal's key, id, decides");
        call(other, "setId", 8L);
        assertNotEquals(one, other);
        ClassLoader all = loaded(Map.of("equality", "all"));
        Object first = all.loadClass("zoo.Puppy").getConstructor().newInstance();
        Object second = all.loadClass("zoo.Puppy").getConstructor().newInstance();
        call(first, "setId", 7L);
        call(second, "setId", 7L);
        call(first, "setName", "a");
        call(second, "setName", "b");
        assertNotEquals(first, second);
    }

    @Test
    void anImmutableClassIsBuiltCopiedAndChecked() throws Exception {
        Map<String, String> settings = new LinkedHashMap<>(Map.of("preset", "immutable", "validate", "multiplicity",
                "optional", "getters", "field-names", "true", "final-classes", "true"));
        ClassLoader zoo = loaded(settings);
        Class<?> toyType = zoo.loadClass("zoo.Toy");
        Object toy = call(call(callStatic(toyType, "builder"), "label", "ball"), "build");
        assertEquals("ball", call(toy, "getLabel"));
        assertEquals(Optional.empty(), call(toy, "getSqueaks"));
        Object squeaky = call(toy, "withSqueaks", true);
        assertEquals(Optional.of(true), call(squeaky, "getSqueaks"));
        assertEquals(Optional.empty(), call(toy, "getSqueaks"), "the first is unchanged");
        assertEquals(squeaky, call(call(squeaky, "toBuilder"), "build"));
        assertTrue(Modifier.isFinal(toyType.getModifiers()));
        assertEquals("label", zoo.loadClass("zoo.Toy$Fields").getField("LABEL").get(null));
        // a required value never given is refused when the object is built, by its name
        NullPointerException missing = assertThrows(NullPointerException.class,
                () -> call(callStatic(toyType, "builder"), "build"));
        assertEquals("label", missing.getMessage());
        // a subclass's builder sets inherited properties and still answers the subclass's builder
        Class<?> puppyType = zoo.loadClass("zoo.Puppy");
        Object builder = callStatic(puppyType, "builder");
        for (Object[] step : new Object[][] {{"id", 1L}, {"name", "rex"}, {"weight", 2.5d}, {"ageWeeks", 9L},
                {"addToys", toy}, {"addPair", 1L}, {"addPair", 2L}, {"addTags", "x"}}) {
            builder = call(builder, (String) step[0], step[1]);
            assertEquals("zoo.Puppy$Builder", builder.getClass().getName());
        }
        Object puppy = call(builder, "build");
        assertEquals("zoo.Puppy", puppy.getClass().getName());
        assertEquals(9L, call(puppy, "getAgeWeeks"));
        assertEquals(4L, call(puppy, "getLegs"), "the model's default");
        assertEquals("zoo.Puppy", call(puppy, "withName", "max").getClass().getName());
        // a list handed in is copied, and what the object holds cannot be changed
        List<?> tags = (List<?>) call(puppy, "getTags");
        assertThrows(UnsupportedOperationException.class, () -> ((List<Object>) tags).add("y"));
        // a list with a number of values its multiplicity refuses is refused, in words
        Object two = call(call(puppy, "toBuilder"), "addPair", 3L);
        IllegalArgumentException wrong = assertThrows(IllegalArgumentException.class, () -> call(two, "build"));
        assertEquals("pair: expected [2] values, got 3", wrong.getMessage());
    }

    @Test
    void recordsAndInterfacesKeepEverySupertype() throws Exception {
        ClassLoader zoo = loaded(Map.of("preset", "record", "sealed", "true", "java", "17"));
        Class<?> dog = zoo.loadClass("zoo.Dog");
        Class<?> dogImpl = zoo.loadClass("zoo.DogImpl");
        assertTrue(dog.isInterface() && dog.isSealed());
        assertTrue(dogImpl.isRecord());
        assertTrue(zoo.loadClass("zoo.Animal").isAssignableFrom(dogImpl), "its first supertype");
        assertTrue(zoo.loadClass("zoo.Named").isAssignableFrom(dogImpl), "and its second");
        assertTrue(zoo.loadClass("zoo.Toy").isRecord(), "a class in no hierarchy is a record alone");
        Object toy = call(call(callStatic(zoo.loadClass("zoo.Toy"), "builder"), "label", "ball"), "build");
        assertEquals("ball", call(toy, "label"));
        assertThrows(AssertionError.class, () -> call(toy, "getLabel"), "a record's accessors are its own alone");
        assertEquals(toy, call(call(toy, "toBuilder"), "build"));
        assertFalse(toy.equals(call(toy, "withLabel", "bone")));
    }

    @Test
    void anEnumerationKeepsTheModelsNames() throws Exception {
        ClassLoader zoo = loaded(Map.of("enum-constants", "upperSnake"));
        Class<?> color = zoo.loadClass("zoo.Color");
        List<String> names = java.util.Arrays.stream(color.getEnumConstants()).map(Object::toString).toList();
        assertEquals(List.of("RED", "DARK_BLUE", "CLASS"), names);
        Object blue = callStatic(color, "fromPureName", "dark blue");
        assertEquals("DARK_BLUE", blue.toString());
        assertEquals("dark blue", call(blue, "pureName"));
        IllegalArgumentException none = assertThrows(IllegalArgumentException.class,
                () -> callStatic(color, "fromPureName", "green"));
        assertTrue(none.getCause() == null && none.getMessage() != null);
    }

    @Test
    void whatCannotBeWrittenIsRefusedByName() {
        String model = """
                Class a::Holder { rows: meta::pure::metamodel::relation::Relation<(x:Integer)>[1]; n: String[1]; N: String[1]; }
                Class Rootless { n: String[1]; }
                """;
        JavaClassGenerator.Refused refused = assertThrows(JavaClassGenerator.Refused.class,
                () -> JavaClassGenerator.generate(Zoo.of(model), JavaClassOptions.defaults()));
        assertEquals(3, refused.reasons().size(), refused.getMessage());
        assertTrue(refused.reasons().get(0).startsWith("Rootless: it is in the model's root package"));
        assertTrue(refused.reasons().get(1).startsWith("a::Holder.N: its Java name 'N' is another property's"),
                refused.reasons().get(1));
        assertTrue(refused.reasons().get(2).startsWith("a::Holder.rows: its type"), refused.reasons().get(2));
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> JavaClassOptions.of(Map.of("stile", "bean")));
        assertEquals("no option named 'stile'", unknown.getMessage());
        IllegalArgumentException value = assertThrows(IllegalArgumentException.class,
                () -> JavaClassOptions.of(Map.of("style", "pojo")));
        assertEquals("option 'style' is one of [bean, immutable, record], not 'pojo'", value.getMessage());
    }

    @Test
    void packagesAndTypesAreGivenByName() {
        Map<String, String> files = Zoo.generate(Map.of("package-prefix", "com.acme", "package.other", "org.toys",
                "type.zoo::Color", "com.acme.palette.Colour", "type.DateTime", "java.time.Instant"));
        assertTrue(files.containsKey("com/acme/zoo/Dog.java") && files.containsKey("org/toys/Toy.java"),
                files.keySet().toString());
        assertFalse(files.containsKey("com/acme/zoo/Color.java"), "a class given a Java type is not written");
        String dog = files.get("com/acme/zoo/Dog.java");
        assertTrue(dog.contains("import com.acme.palette.Colour;") && dog.contains("private Instant seen;"), dog);
        // the same model and options write the same bytes
        assertEquals(files, Zoo.generate(Map.of("package-prefix", "com.acme", "package.other", "org.toys",
                "type.zoo::Color", "com.acme.palette.Colour", "type.DateTime", "java.time.Instant")));
    }
}
