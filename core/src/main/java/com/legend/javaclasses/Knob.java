// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import com.legend.base.Nullable;
import java.util.List;

/**
 * An option of the Java class generator: its name on a command line and in a properties file, the values it takes
 * (none listed: any text), its value where nothing sets it, and what it decides. The one list the command's help, the
 * page for users and the option parser read.
 */
public enum Knob {
    STYLE("style", "bean", "bean|immutable|record",
            "bean: fields, an empty constructor, getters and setters. immutable: final fields set by one"
            + " constructor. record: a Java record (needs java 17)"),
    JAVA("java", "17", "8|11|17|21", "the Java release the source is written for"),
    INHERITANCE("inheritance", "classes", "classes|interfaces",
            "classes: a class extends its first supertype. interfaces: every class is an interface and an"
            + " implementation, so a class with several supertypes is an instance of each"),
    SEVERAL_SUPERTYPES("several-supertypes", "copy", "copy|refuse",
            "with inheritance=classes, a class with several supertypes: copy the properties of all but the first, or"
            + " refuse the class"),
    SEALED("sealed", "false", "true|false",
            "a type whose subtypes are all generated in its package is sealed, and permits them (needs java 17)"),
    FINAL_CLASSES("final-classes", "false", "true|false", "a class with no subclass in the model is final"),
    IMPL_SUFFIX("impl-suffix", "Impl", "", "the suffix of an implementation's name, where a class is an interface"),
    ACCESSORS("accessors", "auto", "auto|bean|fluent",
            "bean: getName() and isActive(). fluent: name(), as a record has. auto: fluent for a record, bean"
            + " otherwise. A record with bean also has the getters"),
    SETTERS("setters", "void", "void|fluent|none",
            "in a bean: setName returns nothing, returns the object so calls chain, or is not written"),
    WITHERS("withers", "false", "true|false",
            "withName(value) answers a copy with one property changed (immutable and record)"),
    BUILDER("builder", "false", "true|false",
            "a nested Builder: builder(), toBuilder(), a method for each property, add and addAll for a list"),
    ALL_ARGS("all-args-constructor", "false", "true|false", "in a bean: also a constructor taking every property"),
    COPY_CONSTRUCTOR("copy-constructor", "false", "true|false", "in a bean: also a constructor copying another"),
    EQUALS("equals-hashcode", "true", "true|false", "write equals and hashCode"),
    EQUALITY("equality", "keys", "keys|all",
            "keys: where properties carry the stereotype equality.Key, they alone decide equals and hashCode, as"
            + " in Pure. all: every property does"),
    TO_STRING("to-string", "true", "true|false", "write toString"),
    ASSOCIATIONS("associations", "auto", "auto|true|false",
            "write each end of an association as a property of the class it leads from. auto: in a bean only,"
            + " since two immutable objects cannot hold each other. Never part of equals, hashCode or toString"),
    DEFAULTS("default-values", "true", "true|false",
            "a property's default that is a literal starts a bean's field and a builder's"),
    MILESTONING("milestoning", "omit", "omit|fields",
            "fields: a temporal class also holds businessDate, processingDate or both"),
    FIELD_NAMES("field-names", "false", "true|false", "a nested Fields class naming each property as a constant"),
    PURE_PATH("pure-path", "true", "true|false", "a constant PURE_PATH holding the class's path in the model"),
    INTEGER("integer", "Long", "Long|Integer|BigInteger", "the Java type of a Pure Integer, which has no upper bound"),
    FLOAT("float", "Double", "Double|Float|BigDecimal", "the Java type of a Pure Float"),
    DECIMAL("decimal", "BigDecimal", "BigDecimal|Double", "the Java type of a Pure Decimal"),
    NUMBER("number", "Number", "Number|BigDecimal", "the Java type of a Pure Number"),
    DATE_TIME("date-time", "ZonedDateTime", "ZonedDateTime|OffsetDateTime|Instant|LocalDateTime",
            "the Java type of a Pure DateTime"),
    DATE("date", "Temporal", "Temporal|LocalDate|ZonedDateTime|Instant",
            "the Java type of a Pure Date, which holds a day or a date-time"),
    PRIMITIVES("primitives", "false", "true|false",
            "a property of exactly one Integer, Float or Boolean is long, double or boolean"),
    COLLECTIONS("collections", "List", "List|Set|Collection", "the Java type of a property holding several values"),
    OPTIONAL("optional", "none", "none|getters", "getters: the getter of a [0..1] property answers an Optional"),
    VALIDATE("validate", "nulls", "none|nulls|multiplicity",
            "nulls: a [1] property refuses null where it is set. multiplicity: also a list refuses a number of"
            + " values its multiplicity does not allow"),
    NULLABILITY("nullability", "none", "none|jspecify|jetbrains|jakarta|javax|checker|custom",
            "annotations saying which values may be null"),
    NULLABLE_ANNOTATION("nullable-annotation", "", "", "with nullability=custom: the annotation of a value that may be"
            + " null, by its full name"),
    NONNULL_ANNOTATION("nonnull-annotation", "", "", "with nullability=custom: the annotation of a value that may not"),
    BEAN_VALIDATION("bean-validation", "none", "none|jakarta|javax",
            "@NotNull, @Size and @Valid on fields, from each property's multiplicity"),
    JSON("json", "none", "none|jackson|gson|jsonb", "annotations so a JSON library reads and writes the model's names"),
    JSON_INCLUDE("json-include", "always", "always|non-null|non-empty", "with jackson: which values are written"),
    JSON_IGNORE_UNKNOWN("json-ignore-unknown", "false", "true|false",
            "with jackson: a property the class does not have is skipped when reading"),
    JSON_TYPE_PROPERTY("json-type-property", "@type", "",
            "with jackson: the JSON property naming the class of an object whose class has subclasses, by its path"),
    SERIALIZABLE("serializable", "false", "true|false", "the classes implement java.io.Serializable"),
    GENERATED("generated", "none", "none|javax|jakarta",
            "an @Generated annotation on each type (javax: javax.annotation.processing.Generated from java 11,"
            + " javax.annotation.Generated on java 8)"),
    JAVADOC("javadoc", "true", "true|false",
            "comments from the model: doc.doc, the path, stereotypes, tagged values, derived properties, constraints"),
    HEADER("header", "", "", "a comment at the top of each file, such as a licence"),
    INDENT("indent", "4", "2|4|tab", "how a line is indented"),
    PACKAGE_PREFIX("package-prefix", "", "", "a Java package put before each model package (com.acme)"),
    CLASS_PREFIX("class-prefix", "", "", "put before each type's name"),
    CLASS_SUFFIX("class-suffix", "", "", "put after each type's name"),
    ENUM_CONSTANTS("enum-constants", "asIs", "asIs|upperSnake",
            "an enumeration value's Java name: as the model has it, or DARK_BLUE"),
    NAME_CLASH("name-clash", "refuse", "refuse|suffix",
            "two properties that become one Java name: refuse the class, or add _ to the later one"),
    ONLY("only", "", "", "the classes or packages to write, comma separated, with every type their supertypes and"
            + " properties name. An association's end to a class left out is named in Javadoc, not written"),
    EXCLUDE("exclude", "", "", "classes or packages left out, comma separated");

    private final String key;
    private final String byDefault;
    private final List<String> values;
    private final String does;

    Knob(String key, String byDefault, String values, String does) {
        this.key = key;
        this.byDefault = byDefault;
        this.values = values.isEmpty() ? List.of() : List.of(values.split("\\|"));
        this.does = does;
    }

    public String key() {
        return key;
    }

    public String byDefault() {
        return byDefault;
    }

    /** The values it takes; empty where it takes any text. */
    public List<String> choices() {
        return values;
    }

    public String does() {
        return does;
    }

    static @Nullable Knob named(String key) {
        for (Knob knob : values()) {
            if (knob.key.equals(key)) {
                return knob;
            }
        }
        return null;
    }
}
