// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Every value of every option, in each style and each way of writing supertypes, generates source the Java compiler
 * accepts at the release it was written for. Each combination is written under a package of its own, so one run of the
 * compiler takes all of a release's.
 */
class EveryOptionCompilesTest {

    /** The settings that make a value of a text option worth compiling. */
    private static final Map<Knob, List<String>> TEXTS = Map.of(
            Knob.IMPL_SUFFIX, List.of("Default"), Knob.CLASS_PREFIX, List.of("X"), Knob.CLASS_SUFFIX, List.of("Dto"),
            Knob.HEADER, List.of("A licence.\nTwo lines */ of it."), Knob.JSON_TYPE_PROPERTY, List.of("kind"),
            Knob.ONLY, List.of("zoo::Puppy,other"), Knob.EXCLUDE, List.of("other,zoo::Object"));

    /** The same for the model of hard names, whose classes the two that choose classes name. */
    private static final Map<Knob, List<String>> HARD_TEXTS = texts(Map.of(
            Knob.ONLY, List.of("hard::MoreTags,hard::Uses"), Knob.EXCLUDE, List.of("hard::Empty,hard::One")));

    private static Map<Knob, List<String>> texts(Map<Knob, List<String>> others) {
        Map<Knob, List<String>> out = new LinkedHashMap<>(TEXTS);
        out.putAll(others);
        return out;
    }

    static List<Map<String, String>> combinations() {
        return combinations(TEXTS);
    }

    static List<Map<String, String>> combinations(Map<Knob, List<String>> texts) {
        List<Map<String, String>> out = new ArrayList<>();
        for (String style : List.of("bean", "immutable", "record")) {
            for (String inheritance : List.of("classes", "interfaces")) {
                Map<String, String> base = new LinkedHashMap<>();
                base.put("style", style);
                base.put("inheritance", inheritance);
                out.add(base);
                for (Knob knob : Knob.values()) {
                    List<String> values = knob.choices().isEmpty() ? texts.getOrDefault(knob, List.of())
                            : knob.choices();
                    for (String value : values) {
                        if (knob != Knob.STYLE && knob != Knob.INHERITANCE && !value.equals(knob.byDefault())) {
                            Map<String, String> one = new LinkedHashMap<>(base);
                            one.put(knob.key(), value);
                            if (knob == Knob.JSON_TYPE_PROPERTY) {
                                one.put("json", "jackson");
                            }
                            if (knob == Knob.NULLABILITY && value.equals("custom")) {
                                one.put("nullable-annotation", "my.MaybeNull");
                                one.put("nonnull-annotation", "my.NeverNull");
                            }
                            out.add(one);
                        }
                    }
                }
                for (String java : List.of("11", "17", "21")) {
                    for (String json : List.of("none", "jackson")) {
                        Map<String, String> all = new LinkedHashMap<>(base);
                        all.putAll(Map.of("java", java, "json", json, "builder", "true", "withers", "true",
                                "field-names", "true", "validate", "multiplicity", "nullability", "jspecify",
                                "serializable", "true", "primitives", "true", "final-classes", "true"));
                        all.putAll(Map.of("bean-validation", "jakarta", "generated", "javax",
                                "all-args-constructor", "true", "copy-constructor", "true", "setters", "fluent",
                                "accessors", "fluent", "associations", "true", "milestoning", "fields",
                                "sealed", java.equals("11") ? "false" : "true", "collections", "Set"));
                        out.add(all);
                        Map<String, String> other = new LinkedHashMap<>(all);
                        other.putAll(Map.of("optional", "getters", "accessors", "bean", "collections", "List",
                                "nullability", "checker", "equality", "all", "name-clash", "suffix"));
                        out.add(other);
                    }
                }
            }
        }
        return out;
    }

    @Test
    void everyValueOfEveryOptionCompiles() throws Exception {
        compiles(Zoo.model(), combinations());
    }

    @Test
    void everyValueOfEveryOptionCompilesOverTheHardNames() throws Exception {
        compiles(Zoo.of(Zoo.HARD), combinations(HARD_TEXTS));
    }

    private static void compiles(com.legend.compiler.element.ModelContext model, List<Map<String, String>> combinations)
            throws Exception {
        Map<Integer, Map<String, String>> byRelease = new TreeMap<>();
        Map<String, Map<String, String>> asked = new TreeMap<>();
        List<String> refused = new ArrayList<>();
        int number = 0;
        for (Map<String, String> settings : combinations) {
            Map<String, String> named = new LinkedHashMap<>(settings);
            String under = "c" + number++;
            named.put("package-prefix", under);
            JavaClassOptions options;
            try {
                options = JavaClassOptions.of(named);
            } catch (IllegalArgumentException cannot) {
                refused.add(settings + ": " + cannot.getMessage());
                continue;
            }
            Map<String, String> written;
            try {
                written = JavaClassGenerator.generate(model, options);
            } catch (JavaClassGenerator.Refused cannot) {
                refused.add(settings + ": " + cannot.getMessage());
                continue;
            }
            asked.put(under, settings);
            byRelease.computeIfAbsent(options.java(), r -> new TreeMap<>(Javac.STUBS)).putAll(written);
        }
        // what cannot be had together is refused where the options are read, in words: a record before Java 17 or
        // with an Optional getter, a sealed type before Java 17, a bean nothing could set
        assertTrue(refused.stream().allMatch(r -> r.contains("needs java=17") || r.contains("optional=getters")
                || r.contains("setters=none") || r.contains(": it has 2 supertypes (several-supertypes=refuse)")),
                refused.toString());
        assertTrue(asked.size() > 400, "combinations compiled: " + asked.size());
        Path out = Files.createTempDirectory("javaclasses");
        for (Map.Entry<Integer, Map<String, String>> release : byRelease.entrySet()) {
            List<String> errors = Javac.compile(release.getValue(), release.getKey(), out.resolve("r" + release.getKey()));
            errors.stream().limit(40).forEach(e -> System.err.println("JAVAC " + e.replace('\n', ' ')));
            List<String> told = errors.stream().limit(3).map(e -> {
                String under = e.substring(e.indexOf("c"), e.indexOf('/', e.indexOf("c")));
                return e + "\n      with " + asked.get(under);
            }).toList();
            assertEquals(List.of(), told, "java " + release.getKey() + ": " + errors.size() + " errors");
        }
    }
}
