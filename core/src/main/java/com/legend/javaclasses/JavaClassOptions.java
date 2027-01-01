// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a run of the generator was asked for: a value for every {@link Knob}, the Java package of each model package
 * that has one of its own ({@code package.<model package>}), and the Java type of each model type that has one of its
 * own ({@code type.<model type>}).
 */
public final class JavaClassOptions {

    /** Named sets of options, each a starting point that a setting beside it overrides. */
    public static final Map<String, Map<String, String>> PRESETS = presets();

    private final Map<Knob, String> values;
    private final Map<String, String> packages;
    private final Map<String, String> types;

    private JavaClassOptions(Map<Knob, String> values, Map<String, String> packages, Map<String, String> types) {
        this.values = values;
        this.packages = packages;
        this.types = types;
    }

    public static JavaClassOptions defaults() {
        return of(Map.of());
    }

    /**
     * The options {@code settings} state, by each knob's key, {@code preset}, {@code package.<model package>} and
     * {@code type.<model type>}; every other knob at its default. A key or value the generator does not know, and a
     * combination it cannot write, is refused in words that name it.
     */
    public static JavaClassOptions of(Map<String, String> settings) {
        Map<String, String> stated = new LinkedHashMap<>();
        Map<String, String> beside = new LinkedHashMap<>(settings);
        String preset = beside.remove("preset");
        if (preset != null) {
            Map<String, String> named = PRESETS.get(preset);
            if (named == null) {
                throw new IllegalArgumentException("no preset named '" + preset + "': one of " + PRESETS.keySet());
            }
            stated.putAll(named);
        }
        stated.putAll(beside);
        Map<Knob, String> values = new EnumMap<>(Knob.class);
        for (Knob knob : Knob.values()) {
            values.put(knob, knob.byDefault());
        }
        Map<String, String> packages = new TreeMap<>();
        Map<String, String> types = new TreeMap<>();
        stated.forEach((key, value) -> {
            if (key.startsWith("package.")) {
                packages.put(key.substring("package.".length()), value);
            } else if (key.startsWith("type.")) {
                types.put(key.substring("type.".length()), value);
            } else {
                values.put(known(key, value), value);
            }
        });
        JavaClassOptions options = new JavaClassOptions(values, packages, types);
        options.checkTogether();
        return options;
    }

    private static Knob known(String key, String value) {
        Knob knob = Knob.named(key);
        if (knob == null) {
            throw new IllegalArgumentException("no option named '" + key + "'");
        }
        if (!knob.choices().isEmpty() && !knob.choices().contains(value)) {
            throw new IllegalArgumentException("option '" + key + "' is one of " + knob.choices() + ", not '" + value
                    + "'");
        }
        return knob;
    }

    private void checkTogether() {
        if (is(Knob.STYLE, "record") && java() < 17) {
            throw new IllegalArgumentException("style=record needs java=17 or later, not java=" + java());
        }
        if (on(Knob.SEALED) && java() < 17) {
            throw new IllegalArgumentException("sealed=true needs java=17 or later, not java=" + java());
        }
        if (is(Knob.STYLE, "record") && is(Knob.OPTIONAL, "getters")) {
            throw new IllegalArgumentException("optional=getters cannot be had with style=record: a record's accessor"
                    + " answers its component");
        }
        if (get(Knob.IMPL_SUFFIX).isEmpty()) {
            throw new IllegalArgumentException("impl-suffix cannot be empty: an implementation needs a name of its"
                    + " own");
        }
        if (is(Knob.NULLABILITY, "custom") && get(Knob.NULLABLE_ANNOTATION).isEmpty()) {
            throw new IllegalArgumentException("nullability=custom needs nullable-annotation");
        }
        if (is(Knob.STYLE, "bean") && is(Knob.SETTERS, "none") && !on(Knob.ALL_ARGS)) {
            throw new IllegalArgumentException("a bean with setters=none needs all-args-constructor=true: nothing"
                    + " else could set a property");
        }
    }

    public String get(Knob knob) {
        return java.util.Objects.requireNonNull(values.get(knob));
    }

    public boolean is(Knob knob, String value) {
        return get(knob).equals(value);
    }

    public boolean on(Knob knob) {
        return is(knob, "true");
    }

    public int java() {
        return Integer.parseInt(get(Knob.JAVA));
    }

    /** The Java package each model package was given, by the model package. */
    public Map<String, String> packages() {
        return packages;
    }

    /** The Java type each model type was given, by the model type: a primitive's name or a class's path. */
    public Map<String, String> types() {
        return types;
    }

    /** Every setting as {@link #of} reads it back, the defaults included. */
    public Map<String, String> settings() {
        Map<String, String> out = new LinkedHashMap<>();
        values.forEach((knob, value) -> out.put(knob.key(), value));
        packages.forEach((model, java) -> out.put("package." + model, java));
        types.forEach((model, java) -> out.put("type." + model, java));
        return out;
    }

    /** The options as a command's help lists them. */
    public static String help() {
        StringBuilder out = new StringBuilder();
        for (Knob knob : Knob.values()) {
            out.append("  --").append(knob.key()).append(' ')
                    .append(knob.choices().isEmpty() ? "TEXT" : String.join("|", knob.choices()));
            if (!knob.byDefault().isEmpty()) {
                out.append("   (").append(knob.byDefault()).append(')');
            }
            out.append("\n        ").append(knob.does()).append('\n');
        }
        out.append("  --package.MODEL_PACKAGE JAVA_PACKAGE\n        the Java package of one model package and those"
                + " inside it\n");
        out.append("  --type.MODEL_TYPE JAVA_TYPE\n        the Java type of one model type (a primitive's name, or a"
                + " class's path: that class is then not written)\n");
        out.append("  --preset ").append(String.join("|", PRESETS.keySet()))
                .append("\n        a named set of options; an option beside it overrides its own\n");
        return out.toString();
    }

    private static Map<String, Map<String, String>> presets() {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        out.put("bean", Map.of());
        out.put("immutable", Map.of("style", "immutable", "builder", "true", "withers", "true"));
        out.put("record", Map.of("style", "record", "builder", "true", "withers", "true"));
        out.put("jackson", Map.of("style", "immutable", "builder", "true", "json", "jackson",
                "json-include", "non-null"));
        out.put("strict", Map.of("style", "immutable", "builder", "true", "withers", "true",
                "validate", "multiplicity", "nullability", "jspecify", "final-classes", "true"));
        out.put("legend-engine", Map.of("integer", "Integer", "float", "Float", "associations", "false",
                "equality", "all", "validate", "none"));
        return java.util.Collections.unmodifiableMap(out);
    }

    /** The presets' names and settings, for a page that lists them. */
    public static List<String> presetLines() {
        return PRESETS.entrySet().stream()
                .map(e -> e.getKey() + ": " + new TreeMap<>(e.getValue())).toList();
    }
}
