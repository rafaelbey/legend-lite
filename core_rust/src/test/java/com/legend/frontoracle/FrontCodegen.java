// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.frontoracle;

import com.legend.parser.PmcdParser;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * THE RECORDS IN RUST (Rust port phase 2, step 3: docs/rust-port/PHASE2.md §3): the protocol records the parser's
 * doors return, read by reflection (test code: the product bans it) and written as Rust -- a struct per record, its
 * components in canonical order; an enum per sealed parent over its permitted subtypes; an enum per Java enum -- with
 * the writer of the lossless codec ({@link RecordCodec}'s form, byte for byte: a type tag only where the declared type
 * does not fix the runtime class). A component is {@code Option} exactly where its source says
 * {@code @Nullable}: the protocol and the parser are NullAway-checked, so an unannotated component is never null. The
 * annotation has CLASS retention, so it is read from the records' source, which the generator is given.
 *
 * <p>The source tree is {@code Arc} (2026-11-11; docs/rust-port/PHASE3_DESIGN.md §6, ruling 1): a record that is a
 * {@link ValueSpecification} node ({@link #family}) is held as {@code Arc<R>} wherever a slot or a sealed parent holds
 * it, and its list components are {@code Arc<[T]>}, so that phase 3's rewrites alias an unchanged node or list as
 * Java's do and compare it by identity. Every other record is held as {@code Box<R>}, its lists {@code Vec<T>}. The
 * writers read through references, so the codec's bytes are the same either way.
 *
 * <pre>a java_run: FrontCodegen OUT_RS CORE_MAIN_DIR  (CORE_MAIN_DIR: core/src/main/java/com/legend)</pre>
 */
public final class FrontCodegen {

    /** A Rust type's spelling, and how the writer writes a value of it. */
    private record RustType(String spelling, String write) {
    }

    private final Path main;
    /** The test sources' {@code com/legend} directory (the element mode's: ElementAnswers' records are test code). */
    private Path test;
    private final Map<Class<?>, String> names = new HashMap<>();
    private final Map<String, Class<?>> byName = new HashMap<>();
    private final Map<Class<?>, Map<String, Boolean>> nullable = new HashMap<>();
    /** Per record, the list components whose ELEMENTS may be null ({@code List<@Nullable X>} in the source). */
    private final Map<Class<?>, Map<String, Boolean>> nullableElements = new HashMap<>();
    private final Map<Path, String> sources = new HashMap<>();
    private final List<Class<?>> records = new ArrayList<>();
    private final List<Class<?>> sealedTypes = new ArrayList<>();
    private final List<Class<?>> enums = new ArrayList<>();

    private FrontCodegen(Path main) {
        this.main = main;
    }

    /** {@code rust OUT MAIN}: the Rust records and writer; {@code java OUT MAIN}: the Java reader; {@code model OUT
     *  MAIN}: the model's records in Rust (2026-11-12, {@link #model}); {@code element OUT MAIN TEST}: the element
     *  differential's mirrors of ElementAnswers' records in Rust (2026-11-15, {@link #element}; TEST the test
     *  sources' {@code com/legend} directory, where ElementAnswers is). The schema of TypedAnswers' canonical text,
     *  read from the typed records ({@link #typed}, 2026-11-16; this method's {@code typed OUT MAIN} mode until
     *  2026-12-02), is written by the test runner's {@code //test-runner:typed_facts_line} ({@code schema OUT}), which
     *  hands it the K line's record class. */
    public static void main(String[] args) throws Exception {
        FrontCodegen g = new FrontCodegen(Path.of(args[2]));
        g.discover(List.of(PmcdParser.Parsed.class, ValueSpecification.class, LambdaFunction.class));
        String out = switch (args[0]) {
            case "rust" -> g.rust();
            case "java" -> g.java();
            case "model" -> g.model();
            case "element" -> g.element(Path.of(args[3]));
            default -> throw new IllegalArgumentException("a mode is rust, java, model or element, not " + args[0]
                    + " (the typed schema is //test-runner:typed_facts_line's: schema OUT)");
        };
        Files.writeString(Path.of(args[1]), out, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ the classes reached

    private void discover(List<Class<?>> roots) {
        List<Class<?>> sealed = sealedTypes;
        Deque<Type> todo = new ArrayDeque<>(roots);
        Set<Class<?>> done = new HashSet<>();
        while (!todo.isEmpty()) {
            Type t = todo.pop();
            if (t instanceof ParameterizedType p) {
                for (Type a : p.getActualTypeArguments()) {
                    todo.push(a);
                }
                continue;
            }
            if (!(t instanceof Class<?> c) || !done.add(c)) {
                continue;
            }
            if (c.isRecord()) {
                records.add(c);
                for (RecordComponent rc : RecordCodec.coded(c)) {
                    todo.push(rc.getGenericType());
                }
            } else if (c.isSealed()) {
                sealed.add(c);
                for (Class<?> s : c.getPermittedSubclasses()) {
                    todo.push(s);
                }
            } else if (c.isEnum()) {
                enums.add(c);
            }
        }
        for (List<Class<?>> l : List.of(records, sealed, enums)) {
            l.sort(java.util.Comparator.comparing(RecordCodec::tag));
            for (Class<?> c : l) {
                String n = rustName(c);
                Class<?> before = byName.putIfAbsent(n, c);
                if (before != null) {
                    throw new IllegalStateException("two classes map to the Rust name " + n + ": " + before + ", " + c);
                }
                names.put(c, n);
            }
        }
    }

    private String rust() throws Exception {
        StringBuilder out = new StringBuilder();
        out.append("""
                // GENERATED by //core:front_records_rs (core/src/test/java/com/legend/frontoracle/FrontCodegen.java)
                // from the protocol records the parser's doors return -- do not edit; regenerate with
                // `bazel run //rust/lite-front:update_generated`. A struct per record, its components in canonical
                // order (`Option` exactly where the record's source says @Nullable); an enum per sealed parent and per
                // Java enum; the lossless codec's writer, byte for byte the JVM's (RecordCodec). A ValueSpecification
                // node is held as `Arc`, its lists `Arc<[T]>` (the source tree, docs/rust-port/PHASE3_DESIGN.md §6
                // ruling 1); every other record as `Box`, its lists `Vec`.

                #![allow(clippy::all, non_camel_case_types, unused_variables)]

                use std::sync::Arc;

                use crate::codec::{Codec, Writer};
                use crate::jtypes::{BigDecimal, JStr, JValue};

                """);
        for (Class<?> c : records) {
            record(out, c);
        }
        for (Class<?> c : sealedTypes) {
            sealed(out, c);
        }
        for (Class<?> c : enums) {
            enumeration(out, c);
        }
        deepDrop(out);
        return out.toString();
    }

    // ------------------------------------------------------------------ the drop of a deep tree

    /** A Rust type name in a spelling. */
    private static final java.util.regex.Pattern RUST_NAME = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /**
     * The records' drop, without recursion (stage G, G5 item 4; docs/rust-port/PARSER_FUZZ.md). The parser reads a
     * chain of operators in a loop and builds a tree as deep as the chain is long; the drop glue the compiler derives
     * recurses once per level, and a chain of some millions overflowed the stack -- an abort where main's Java
     * answers. So every record on a CYCLE of the records' types (it can hold, at some depth, a record of its own
     * type) gets a {@code Drop} that hands the components through which the cycle runs to a per-thread list
     * ({@code crate::deep_drop}) in place of dropping them where it stands; the list's loop drops them one by one,
     * each handing over its own. What the glue then recurses through is bounded by the types, not by the value: a
     * list, an {@code Option}, and a sealed parent held by value (replaced by a hollow value of the parent: a record
     * of it that holds nothing) are handed over; a record held by value or as {@code Box}/{@code Arc} is not (its own
     * {@code Drop} hands over what it holds, and a chain of such holds alone is no cycle: Rust refuses the type).
     * Only the components that reach the record's own cycle are handed over: what leaves the cycle meets the next
     * cycle's records, each with its own {@code Drop}. A component that holds nothing (an empty list, a parent whose
     * record is off the cycle) is dropped where it stands, so a leaf pays a few compares.
     *
     * A shape this does not know (a map of cyclic records on a node, a boxed parent) is refused, not guessed at.
     */
    private void deepDrop(StringBuilder out) throws Exception {
        // the types' graph, over the spellings the structs and enums above were written with
        Map<String, List<String[]>> members = new java.util.TreeMap<>();
        for (Class<?> c : records) {
            Map<String, Boolean> nulls = nullability(c);
            List<String[]> fields = new ArrayList<>();
            for (RecordComponent rc : RecordCodec.coded(c)) {
                String t = componentType(c, rc, "v").spelling();
                fields.add(new String[] {field(rc.getName()), nulls.get(rc.getName()) ? "Option<" + t + ">" : t});
            }
            members.put(names.get(c), fields);
        }
        Set<String> parents = new java.util.TreeSet<>();
        for (Class<?> c : sealedTypes) {
            List<String[]> variants = new ArrayList<>();
            for (Class<?> s : c.getPermittedSubclasses()) {
                variants.add(new String[] {names.get(s), s.isRecord() ? held(s) : names.get(s)});
            }
            members.put(names.get(c), variants);
            parents.add(names.get(c));
        }
        Map<String, Set<String>> reach = new HashMap<>();
        for (String n : members.keySet()) {
            Set<String> seen = new java.util.TreeSet<>();
            Deque<String> todo = new ArrayDeque<>(List.of(n));
            while (!todo.isEmpty()) {
                for (String[] m : members.get(todo.pop())) {
                    for (String r : mentioned(m[1], members.keySet())) {
                        if (seen.add(r)) {
                            todo.push(r);
                        }
                    }
                }
            }
            reach.put(n, seen);
        }
        // a type's cycle: the types it reaches that reach it (empty when it is on none)
        java.util.function.Function<String, Set<String>> cycle = n -> {
            Set<String> own = new java.util.TreeSet<>();
            for (String r : reach.get(n)) {
                if (reach.get(r).contains(n)) {
                    own.add(r);
                }
            }
            return own;
        };
        Map<String, Integer> handed = new LinkedHashMap<>();
        Set<String> hollowed = new java.util.TreeSet<>();
        Set<String> shallowAsked = new java.util.TreeSet<>();
        StringBuilder drops = new StringBuilder();
        for (Class<?> c : records) {
            String name = names.get(c);
            Set<String> own = cycle.apply(name);
            if (own.isEmpty()) {
                continue;
            }
            List<String> tests = new ArrayList<>();
            List<String> hands = new ArrayList<>();
            for (String[] m : members.get(name)) {
                String f = "self." + m[0];
                String t = m[1];
                if (java.util.Collections.disjoint(mentioned(t, members.keySet()), own)) {
                    continue;
                }
                boolean optional = t.startsWith("Option<");
                String inner = optional ? t.substring("Option<".length(), t.length() - 1) : t;
                String test;
                String hand;
                if (parents.contains(inner)) {
                    (optional ? shallowAsked : hollowed).add(inner);
                    test = optional ? f + ".as_ref().is_some_and(|v| !v.shallow())" : "!" + f + ".shallow()";
                    hand = optional ? f + ".take()" : "std::mem::replace(&mut " + f + ", " + inner + "::hollow())";
                } else if (inner.startsWith("Vec<") || inner.startsWith("Arc<[")) {
                    test = optional ? f + ".as_ref().is_some_and(|v| !v.is_empty())" : "!" + f + ".is_empty()";
                    hand = optional ? f + ".take()" : "std::mem::take(&mut " + f + ")";
                } else if (members.containsKey(inner) && !parents.contains(inner)
                        || (inner.startsWith("Box<") || inner.startsWith("Arc<"))
                                && members.containsKey(inner.substring(4, inner.length() - 1))
                                && !parents.contains(inner.substring(4, inner.length() - 1))) {
                    if (!optional) {
                        continue; // a record held whole: its own Drop hands over what it holds
                    }
                    test = f + ".is_some()";
                    hand = f + ".take()";
                } else {
                    throw new IllegalStateException(name + "." + m[0] + ": " + t + " reaches the record's own type in a"
                            + " shape the deep drop has no rule for (FrontCodegen.deepDrop)");
                }
                Integer k = handed.get(inner);
                if (k == null) {
                    k = handed.size();
                    handed.put(inner, k);
                }
                tests.add(test);
                hands.add(optional
                        ? "            if " + test + " { if let Some(v) = " + hand + " { later.push(Deferred::D" + k
                                + "(v)); } }\n"
                        : "            if " + test + " { later.push(Deferred::D" + k + "(" + hand + ")); }\n");
            }
            if (tests.isEmpty()) {
                continue;
            }
            drops.append("impl Drop for ").append(name).append(" {\n    fn drop(&mut self) {\n");
            drops.append("        if !(").append(String.join("\n            || ", tests)).append(")\n        {\n")
                    .append("            return;\n        }\n");
            drops.append("        if crate::deep_drop::roomy() {\n            return;\n        }\n");
            drops.append("        crate::deep_drop::hand_over(|later| {\n");
            hands.forEach(drops::append);
            drops.append("        });\n    }\n}\n\n");
        }
        out.append("""
                // ---- the drop of a deep tree (FrontCodegen.deepDrop): no recursion per level of the VALUE. A record on a
                // cycle of the records' types hands the components the cycle runs through to `crate::deep_drop`'s
                // per-thread list, whose loop drops them one by one.

                /// What a record on a cycle hands over to be dropped later (`crate::deep_drop`): held to be dropped,
                /// never read.
                #[allow(dead_code)]
                pub(crate) enum Deferred {
                """);
        handed.forEach((t, k) -> out.append("    D").append(k).append("(").append(t).append("),\n"));
        out.append("}\n\n");
        for (Class<?> c : sealedTypes) {
            String name = names.get(c);
            Set<String> own = cycle.apply(name);
            if (!hollowed.contains(name) && !shallowAsked.contains(name)) {
                continue;
            }
            List<String> deep = new ArrayList<>();
            for (String[] v : members.get(name)) {
                if (!java.util.Collections.disjoint(mentioned(v[1], members.keySet()), own)) {
                    deep.add(name + "::" + v[0] + "(_)");
                }
            }
            out.append("impl ").append(name).append(" {\n");
            out.append("    /// Whether its record is off the parent's cycle of types: dropped where it stands.\n");
            out.append("    #[inline]\n    fn shallow(&self) -> bool {\n        !matches!(\n            self,\n            ")
                    .append(String.join("\n                | ", deep)).append("\n        )\n    }\n");
            if (hollowed.contains(name)) {
                hollow(out, c, own);
            }
            out.append("}\n\n");
        }
        out.append(drops);
    }

    /** The records a record's components can hold, at any depth, by class (the sealed parents' records included). */
    private final Map<Class<?>, Set<Class<?>>> held = new HashMap<>();

    /** Whether a record is on a cycle of the records' types: it can hold, at some depth, a record of its own type. */
    private boolean onCycle(Class<?> record) {
        return holds(record).contains(record);
    }

    private Set<Class<?>> holds(Class<?> record) {
        Set<Class<?>> known = held.get(record);
        if (known != null) {
            return known;
        }
        Set<Class<?>> seen = new HashSet<>();
        Deque<Type> todo = new ArrayDeque<>();
        for (RecordComponent rc : RecordCodec.coded(record)) {
            todo.push(rc.getGenericType());
        }
        while (!todo.isEmpty()) {
            Type t = todo.pop();
            if (t instanceof ParameterizedType p) {
                for (Type a : p.getActualTypeArguments()) {
                    todo.push(a);
                }
            } else if (t instanceof Class<?> c && seen.add(c)) {
                if (c.isRecord()) {
                    for (RecordComponent rc : RecordCodec.coded(c)) {
                        todo.push(rc.getGenericType());
                    }
                } else if (c.isSealed()) {
                    for (Class<?> s : c.getPermittedSubclasses()) {
                        todo.push(s);
                    }
                }
            }
        }
        held.put(record, seen);
        return seen;
    }

    /** The type names of {@code known} a spelling mentions. */
    private static Set<String> mentioned(String spelling, Set<String> known) {
        Set<String> out = new java.util.TreeSet<>();
        java.util.regex.Matcher m = RUST_NAME.matcher(spelling);
        while (m.find()) {
            if (known.contains(m.group())) {
                out.add(m.group());
            }
        }
        return out;
    }

    /**
     * A sealed parent's hollow value: what stands in a record's by-value slot once its value was handed over to be
     * dropped later. The parent's record off its cycle with the fewest components, every one of them empty (an
     * {@code Option} none, a list empty, a string empty, a number zero); a record of no component boxed allocates
     * nothing, and a shared ({@code Arc}) one is made once per thread and cloned.
     */
    private void hollow(StringBuilder out, Class<?> parent, Set<String> own) throws Exception {
        Class<?> best = null;
        String bestFields = null;
        for (Class<?> s : parent.getPermittedSubclasses()) {
            if (!s.isRecord() || own.contains(names.get(s))) {
                continue;
            }
            Map<String, Boolean> nulls = nullability(s);
            StringBuilder fields = new StringBuilder();
            boolean plain = true;
            for (RecordComponent rc : RecordCodec.coded(s)) {
                String t = componentType(s, rc, "v").spelling();
                String empty;
                if (nulls.get(rc.getName())) {
                    empty = "None";
                } else if (t.startsWith("Vec<")) {
                    empty = "Vec::new()";
                } else if (t.startsWith("Arc<[")) {
                    empty = "Arc::default()";
                } else if (t.equals("JStr")) {
                    empty = "JStr::default()";
                } else if (t.equals("i32") || t.equals("i64")) {
                    empty = "0";
                } else if (t.equals("bool")) {
                    empty = "false";
                } else {
                    plain = false;
                    break;
                }
                fields.append(fields.isEmpty() ? " " : ", ").append(field(rc.getName())).append(": ").append(empty);
            }
            if (plain && (best == null || RecordCodec.coded(s).length < RecordCodec.coded(best).length)) {
                best = s;
                bestFields = fields + (fields.isEmpty() ? "" : " ");
            }
        }
        String name = names.get(parent);
        if (best == null) {
            throw new IllegalStateException(name + " has no record off its cycle whose components are all empty-able:"
                    + " rule its hollow value (FrontCodegen.hollow)");
        }
        String record = names.get(best);
        String made = name + "::" + record + "(" + (family(best) ? "Arc" : "Box") + "::new(" + record + " {" + bestFields
                + "}))";
        out.append("\n    /// A value that holds nothing, for a slot whose value was handed over (`crate::deep_drop`).\n");
        if (family(best)) {
            out.append("    fn hollow() -> ").append(name).append(" {\n");
            out.append("        thread_local! {\n            static HOLLOW: ").append(name).append(" = ").append(made)
                    .append(";\n        }\n");
            out.append("        HOLLOW.try_with(Clone::clone).unwrap_or_else(|_| ").append(made).append(")\n    }\n");
        } else {
            out.append("    #[inline]\n    fn hollow() -> ").append(name).append(" {\n        ").append(made)
                    .append("\n    }\n");
        }
    }

    // ------------------------------------------------------------------ the Java reader

    /**
     * The codec's reader in Java (com.legend.ffi.FrontRecords), a streaming one: the answer's text pulled through
     * {@code FrontRead.Cursor} in the order the writers write it, no tree built. A method per record calling its
     * canonical constructor with each component read as its declared type, in canonical order -- Java evaluates the
     * arguments left to right, which is the order the codec writes the keys ({@code null} where the codec wrote null,
     * only where the component is {@code @Nullable}); {@code tagged} when a sealed parent's reader has read the
     * record's brace and tag, so its first key follows a comma. A method per sealed parent reading the tag, which the
     * codec writes first, and dispatching on it over every record beneath it (the codec tags the record, never a
     * parent); the leaves through {@code FrontRead}. No reflection: the product bans it
     * (ArchitectureTest.reflectionIsBannedInProduction), so the reader is generated, never reflective.
     */
    private String java() throws Exception {
        StringBuilder out = new StringBuilder();
        out.append("""
                // GENERATED by //core:front_records_java (core/src/test/java/com/legend/frontoracle/FrontCodegen.java)
                // from the protocol records the parser's doors return -- do not edit; regenerate with
                // `bazel run //core:update_generated`.

                package com.legend.ffi;

                /**
                 * The lossless record codec's reader (docs/rust-port/PHASE2.md §3): the Rust parser's answer read into
                 * the protocol records the Java parser builds, streamed -- the answer's text pulled through a
                 * {@link FrontRead.Cursor} in the order the writers write it, no tree of it built. A reader per record,
                 * its canonical constructor fed each component as its declared type, each key in canonical order (a key
                 * missing or out of order refused); a reader per sealed parent, by the record's tag, written first; the
                 * leaves through {@link FrontRead}. Generated (FrontCodegen), never reflective.
                 */
                final class FrontRecords {

                    private FrontRecords() {
                    }

                """);
        for (Class<?> c : records) {
            if (READER_OMITS.contains(c)) {
                continue;
            }
            if (!java.lang.reflect.Modifier.isPublic(c.getModifiers())) {
                throw new IllegalStateException(c.getName() + " is not public: the reader cannot build it");
            }
            Map<String, Boolean> nulls = nullability(c);
            String name = names.get(c);
            out.append("    static ").append(c.getCanonicalName()).append(" read").append(name)
                    .append("(FrontRead.Cursor r, boolean tagged) {\n");
            out.append("        if (!tagged) {\n            FrontRead.open(r);\n        }\n");
            out.append("        return FrontRead.close(r, \"").append(name).append("\", new ")
                    .append(c.getCanonicalName()).append("(");
            RecordComponent[] comps = c.getRecordComponents();
            if (comps.length == 0) {
                out.append("));\n    }\n\n");
                continue;
            }
            out.append("\n");
            // the key as the writers write it is after a comma, but for the first WRITTEN component after an
            // untagged brace; a derived component (RecordCodec.derived) has no key: it is computed, not read
            int written = 0;
            for (int i = 0; i < comps.length; i++) {
                RecordComponent rc = comps[i];
                if (RecordCodec.derived(c, rc.getName())) {
                    out.append("                ").append(derivedRead(c, rc))
                            .append(i + 1 < comps.length ? ",\n" : "));\n");
                    continue;
                }
                // each component read through FrontRead.component, so a refusal names its record and component
                String helper = nulls.get(rc.getName()) ? "nullableComponent" : "component";
                String value = javaRead(rc.getGenericType(), "c", 0);
                if (unannotatedNullElements(c, rc.getName())) {
                    value = "FrontRead.unannotated(FrontRead.nullableList(c, x0 -> "
                            + javaRead(listElement(rc), "x0", 1) + "))";
                } else if (nullableElements(c).get(rc.getName())) {
                    value = "FrontRead.nullableList(c, x0 -> " + javaRead(listElement(rc), "x0", 1) + ")";
                    // the witness says the elements are nullable: NullAway infers the type argument without it
                    // a type annotation on a qualified name sits before its simple name (java.lang.@A String)
                    String element = ((Class<?>) listElement(rc)).getCanonicalName();
                    int dot = element.lastIndexOf('.');
                    helper = "<java.util.List<" + element.substring(0, dot + 1) + "@com.legend.base.Nullable "
                            + element.substring(dot + 1) + ">>" + helper;
                }
                helper = "FrontRead." + helper;
                // the key as the writers write it: after a comma, but for the first after an untagged brace
                String key = jsonLiteral(rc.getName()) + ":";
                String keyRead = written++ == 0
                        ? "tagged ? " + javaString("," + key) + " : " + javaString(key)
                        : javaString("," + key);
                String read = helper + "(r, \"" + name + "." + rc.getName() + "\", " + keyRead + ", c -> " + value
                        + ")";
                out.append("                ").append(read).append(i + 1 < comps.length ? ",\n" : "));\n");
            }
            out.append("    }\n\n");
        }
        for (Class<?> c : sealedTypes) {
            out.append("    static ").append(c.getCanonicalName()).append(" read").append(names.get(c))
                    .append("(FrontRead.Cursor r) {\n");
            out.append("        String tag = FrontRead.tag(r);\n        return switch (tag) {\n");
            for (Class<?> leaf : leaves(c)) {
                out.append("            case \"").append(RecordCodec.tag(leaf)).append("\" -> read")
                        .append(names.get(leaf)).append("(r, true);\n");
            }
            out.append("            default -> throw new IllegalArgumentException(\"no ")
                    .append(RecordCodec.tag(c)).append(" is tagged \" + tag);\n        };\n    }\n\n");
        }
        out.append("}\n");
        return out.toString();
    }

    /** The Java expression that COMPUTES a derived component ({@link RecordCodec#derived}) where the reader builds
     *  its record: nothing of the answer is read for it. One today: {@code PmcdParser.Parsed.lineStart}, from the text
     *  the cursor was opened with ({@code FrontRead.lineStart}). */
    private static String derivedRead(Class<?> record, RecordComponent rc) {
        if (record.getName().equals("com.legend.parser.PmcdParser$Parsed") && rc.getName().equals("lineStart")
                && rc.getType() == java.util.function.IntUnaryOperator.class) {
            return "FrontRead.lineStart(r)";
        }
        throw new IllegalStateException(record.getName() + "." + rc.getName() + " is derived, and the reader has no"
                + " rule that computes it");
    }

    /**
     * The records the reader never builds: the overlay seam's opaque record, which only {@code OverlayElementSink}
     * mints (AGENTS.md invariant 12, ArchitectureTest.opaqueRecordIsLockedToTheOverlaySeam). Rust never answers one:
     * it hands an overlay section back raw and Java's overlay grammar mints its record (docs/rust-port/PHASE2.md §3).
     */
    private static final Set<Class<?>> READER_OMITS = Set.of(com.legend.protocol.Protocol.POpaqueElement.class);

    /** The records beneath a sealed parent, through nested sealed parents, in tag order. */
    private static List<Class<?>> leaves(Class<?> sealed) {
        Map<String, Class<?>> out = new TreeMap<>();
        Deque<Class<?>> todo = new ArrayDeque<>(List.of(sealed.getPermittedSubclasses()));
        while (!todo.isEmpty()) {
            Class<?> c = todo.pop();
            if (READER_OMITS.contains(c)) {
                continue;
            }
            if (c.isRecord()) {
                out.put(RecordCodec.tag(c), c);
            } else if (c.isSealed()) {
                todo.addAll(List.of(c.getPermittedSubclasses()));
            } else {
                throw new IllegalStateException(c.getName() + " under " + sealed.getName() + " is neither");
            }
        }
        return List.copyOf(out.values());
    }

    /** The Java expression reading a node {@code n} (an expression) as declared type {@code t}. */
    private String javaRead(Type t, String n, int depth) {
        // each nested lambda's parameter its own name: Java refuses one that shadows an enclosing lambda's
        String x = "x" + depth;
        String k = "k" + depth;
        String v = "v" + depth;
        if (t instanceof ParameterizedType p) {
            Class<?> raw = (Class<?>) p.getRawType();
            Type[] a = p.getActualTypeArguments();
            if (raw == List.class) {
                return "FrontRead.list(" + n + ", " + x + " -> " + javaRead(a[0], x, depth + 1) + ")";
            }
            if ((raw == Map.class || raw == LinkedHashMap.class) && a[0] == String.class) {
                return "FrontRead.map(" + n + ", " + v + " -> " + javaRead(a[1], v, depth + 1) + ")";
            }
            if (raw == Map.Entry.class) {
                return "FrontRead.entry(" + n + ", " + k + " -> " + javaRead(a[0], k, depth + 1) + ", " + v + " -> "
                        + javaRead(a[1], v, depth + 1) + ")";
            }
            throw new IllegalArgumentException("no Java reader rule for " + t.getTypeName());
        }
        Class<?> c = (Class<?>) t;
        if (c == int.class || c == Integer.class) {
            return "FrontRead.integer(" + n + ")";
        }
        if (c == long.class || c == Long.class) {
            return "FrontRead.longValue(" + n + ")";
        }
        if (c == boolean.class || c == Boolean.class) {
            return "FrontRead.bool(" + n + ")";
        }
        if (c == double.class || c == Double.class) {
            return "FrontRead.doubleValue(" + n + ")";
        }
        if (c == String.class) {
            return "FrontRead.string(" + n + ")";
        }
        if (c == java.math.BigDecimal.class) {
            return "FrontRead.decimal(" + n + ")";
        }
        if (c == Number.class) {
            return "FrontRead.number(" + n + ")";
        }
        if (c == Object.class) {
            return "FrontRead.value(" + n + ")";
        }
        if (c.isRecord()) {
            // a slot declared as the record fixes its class: the codec writes no tag
            return "read" + names.get(c) + "(" + n + ", false)";
        }
        if (c.isSealed()) {
            return "read" + names.get(c) + "(" + n + ")";
        }
        if (c.isEnum()) {
            return c.getCanonicalName() + ".valueOf(FrontRead.string(" + n + "))";
        }
        throw new IllegalArgumentException("no Java reader rule for " + c.getName());
    }

    /** {@code protocol.Protocol$PClass} is {@code PClass}; another nested name joins its parts
     *  ({@code TypeExpression$NameRef}: {@code TypeExpressionNameRef}). */
    private static String rustName(Class<?> c) {
        String tag = RecordCodec.tag(c);
        String binary = tag.substring(tag.lastIndexOf('.') + 1);
        String[] parts = binary.split("\\$");
        if (tag.startsWith("protocol.Protocol$")) {
            return String.join("", java.util.Arrays.copyOfRange(parts, 1, parts.length));
        }
        return String.join("", parts);
    }

    // ------------------------------------------------------------------ records

    private void record(StringBuilder out, Class<?> c) throws Exception {
        String name = names.get(c);
        Map<String, Boolean> nulls = nullability(c);
        RecordComponent[] comps = RecordCodec.coded(c);
        out.append("/// `").append(c.getName()).append("`\n");
        out.append("#[derive(Clone, Debug, PartialEq)]\npub struct ").append(name).append(" {\n");
        List<RustType> types = new ArrayList<>();
        for (RecordComponent rc : comps) {
            RustType t = componentType(c, rc, "self." + field(rc.getName()));
            boolean n = nulls.get(rc.getName());
            if (n) {
                t = new RustType("Option<" + t.spelling() + ">", null);
            }
            types.add(t);
            out.append("    pub ").append(field(rc.getName())).append(": ").append(t.spelling()).append(",\n");
        }
        out.append("}\n\n");
        // the writer: {"@":tag, ...} where the declared type does not fix the class (exact false)
        out.append("impl Codec for ").append(name).append(" {\n");
        out.append("    fn write(&self, w: &mut Writer, exact: bool) {\n");
        if (onCycle(c)) {
            // a tree as deep as a chain is long (the parser reads a chain in a loop) is written on as many stacks as
            // it needs: docs/rust-port/PARSER_FUZZ.md
            out.append("        if w.low() { return w.on_more_stack(|w| self.write(w, exact)); }\n");
        }
        out.append("        w.raw(\"{\");\n");
        String tagLit = jsonLiteral(RecordCodec.tag(c));
        if (comps.length == 0) {
            out.append("        if !exact { w.raw(\"\\\"@\\\":\"); w.raw(").append(rustString(tagLit)).append("); }\n");
        } else {
            out.append("        if !exact { w.raw(\"\\\"@\\\":\"); w.raw(").append(rustString(tagLit))
                    .append("); w.raw(\",\"); }\n");
        }
        for (int i = 0; i < comps.length; i++) {
            RecordComponent rc = comps[i];
            String key = (i > 0 ? "," : "") + jsonLiteral(rc.getName()) + ":";
            out.append("        w.raw(").append(rustString(key)).append(");\n");
            String access = "self." + field(rc.getName());
            if (nulls.get(rc.getName())) {
                RustType inner = componentType(c, rc, "v");
                out.append("        match &").append(access).append(" { None => w.raw(\"null\"), Some(v) => { ")
                        .append(inner.write()).append(" } }\n");
            } else {
                RustType t = componentType(c, rc, "v");
                out.append("        { let v = &").append(access).append("; ").append(t.write()).append(" }\n");
            }
        }
        out.append("        w.raw(\"}\");\n    }\n}\n\n");
    }

    /** A component's Rust type: its declared type's, but a list whose elements its source says may be null is a
     *  {@code Vec<Option<_>>} ({@code Arc<[Option<_>]>} on a {@link #family} record), each null element written
     *  {@code null}. */
    private RustType componentType(Class<?> owner, RecordComponent rc, String v) throws Exception {
        boolean shared = family(owner);
        if (!nullableElements(owner).get(rc.getName())) {
            return type(rc.getGenericType(), v, shared);
        }
        RustType e = type(listElement(rc), "x", shared);
        return new RustType(list(shared, "Option<" + e.spelling() + ">"),
                "{ w.raw(\"[\"); for (i, x) in " + v + ".iter().enumerate() { if i > 0 { w.raw(\",\"); } "
                        + "match x { None => w.raw(\"null\"), Some(x) => { " + e.write() + " } } } w.raw(\"]\"); }");
    }

    /** The element type of a list component (element nullability is only a list's). */
    private static Type listElement(RecordComponent rc) {
        if (rc.getGenericType() instanceof ParameterizedType p && p.getRawType() == List.class) {
            return p.getActualTypeArguments()[0];
        }
        throw new IllegalStateException(rc + ": only a list's elements may be marked @Nullable");
    }

    /**
     * The source tree's records (docs/rust-port/PHASE3_DESIGN.md §6, ruling 1): every record that is a
     * {@link ValueSpecification} node -- the sealed parent's records, and those of its nested parents
     * ({@code ColumnInstance}, {@code TypeAnnotation}). Held as {@code Arc<R>}, their lists {@code Arc<[T]>}. A record
     * a node holds that is not itself a node ({@code KeyExpression}, {@code GraphFetchLiteral.Node}, a GraphQL
     * island's records, {@code SourceInfo}, ...) stays {@code Box}, its lists {@code Vec}.
     */
    private static boolean family(Class<?> c) {
        return c.isRecord() && ValueSpecification.class.isAssignableFrom(c);
    }

    /** A list of {@code element}: {@code Arc<[_]>} on a {@link #family} record, else {@code Vec<_>}. */
    private static String list(boolean shared, String element) {
        return shared ? "Arc<[" + element + "]>" : "Vec<" + element + ">";
    }

    /**
     * A declared Java type in Rust, and the statement that writes {@code v} (an expression of a reference to it).
     * {@code shared}: the type is a component of a {@link #family} record, whose lists are {@code Arc<[T]>}.
     */
    private RustType type(Type t, String v, boolean shared) {
        if (t instanceof ParameterizedType p) {
            Class<?> raw = (Class<?>) p.getRawType();
            Type[] a = p.getActualTypeArguments();
            if (raw == List.class) {
                RustType e = type(a[0], "x", shared);
                return new RustType(list(shared, e.spelling()),
                        "{ w.raw(\"[\"); for (i, x) in " + v + ".iter().enumerate() { if i > 0 { w.raw(\",\"); } "
                                + e.write() + " } w.raw(\"]\"); }");
            }
            if (shared) {
                // a node's map or entry has no shape ruled yet: a decision, not a silent Vec
                throw new IllegalStateException("a ValueSpecification node holds a " + t.getTypeName()
                        + ": rule its shared shape (docs/rust-port/PHASE3_DESIGN.md §6, ruling 1)");
            }
            if (raw == Map.class || raw == LinkedHashMap.class) {
                RustType k = type(a[0], "k", false);
                RustType val = type(a[1], "x", false);
                if (a[0] == String.class) {
                    return new RustType("Vec<(" + k.spelling() + ", " + val.spelling() + ")>",
                            "{ w.raw(\"{\"); for (i, (k, x)) in " + v + ".iter().enumerate() { if i > 0 { w.raw(\",\"); } "
                                    + "w.string(k); w.raw(\":\"); " + val.write() + " } w.raw(\"}\"); }");
                }
                return new RustType("Vec<(" + k.spelling() + ", " + val.spelling() + ")>",
                        "{ w.raw(\"[\"); for (i, (k, x)) in " + v + ".iter().enumerate() { if i > 0 { w.raw(\",\"); } "
                                + "w.raw(\"[\"); " + k.write() + " w.raw(\",\"); " + val.write() + " w.raw(\"]\"); } "
                                + "w.raw(\"]\"); }");
            }
            if (raw == Map.Entry.class) {
                RustType k = type(a[0], "ek", false);
                RustType val = type(a[1], "ev", false);
                return new RustType("(" + k.spelling() + ", " + val.spelling() + ")",
                        "{ let ek = &" + v + ".0; let ev = &" + v + ".1; w.raw(\"[\"); " + k.write() + " w.raw(\",\"); "
                                + val.write() + " w.raw(\"]\"); }");
            }
            throw new IllegalArgumentException("no Rust rule for " + t.getTypeName());
        }
        Class<?> c = (Class<?>) t;
        if (c == int.class || c == Integer.class) {
            return new RustType("i32", "w.int(i64::from(*" + v + "));");
        }
        if (c == long.class || c == Long.class) {
            return new RustType("i64", "w.int(*" + v + ");");
        }
        if (c == boolean.class || c == Boolean.class) {
            return new RustType("bool", "w.boolean(*" + v + ");");
        }
        if (c == double.class || c == Double.class) {
            return new RustType("f64", "w.double(*" + v + ");");
        }
        if (c == String.class) {
            return new RustType("JStr", "w.string(" + v + ");");
        }
        if (c == java.math.BigDecimal.class) {
            return new RustType("BigDecimal", "w.decimal(" + v + ");");
        }
        if (c == Number.class || c == Object.class) {
            // a leaf in an open slot: always tagged by its runtime class
            return new RustType("JValue", "w.value(" + v + ");");
        }
        if (c.isRecord()) {
            return new RustType(held(c), v + ".write(w, true);");
        }
        if (c.isSealed() || c.isEnum()) {
            return new RustType(names.get(c), v + ".write(w, true);");
        }
        throw new IllegalArgumentException("no Rust rule for " + c.getName());
    }

    /** A record as a slot or a sealed parent holds it: {@code Arc<R>} for a {@link #family} record, else
     *  {@code Box<R>}. */
    private String held(Class<?> record) {
        return (family(record) ? "Arc<" : "Box<") + names.get(record) + ">";
    }

    private static final Set<String> KEYWORDS = Set.of("as", "async", "await", "box", "break", "const", "continue",
            "crate", "dyn", "else", "enum", "extern", "false", "fn", "for", "if", "impl", "in", "let", "loop", "match",
            "mod", "move", "mut", "pub", "ref", "return", "self", "static", "struct", "super", "trait", "true", "type",
            "unsafe", "use", "where", "while", "yield", "abstract", "become", "do", "final", "macro", "override",
            "priv", "try", "typeof", "unsized", "virtual", "gen");

    /** A component's Rust field: snake case, a keyword raw ({@code r#type}). */
    private static String field(String javaName) {
        String snake = javaName.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
        return KEYWORDS.contains(snake) ? "r#" + snake : snake;
    }

    // ------------------------------------------------------------------ sealed parents and enums

    private void sealed(StringBuilder out, Class<?> c) {
        String name = names.get(c);
        out.append("/// `").append(c.getName()).append("` (sealed)\n");
        out.append("#[derive(Clone, Debug, PartialEq)]\npub enum ").append(name).append(" {\n");
        for (Class<?> s : c.getPermittedSubclasses()) {
            String sn = names.get(s);
            out.append("    ").append(sn).append("(").append(s.isRecord() ? held(s) : sn).append("),\n");
        }
        out.append("}\n\n");
        // a value in a slot declared as this parent is never exact: each record writes its tag
        out.append("impl Codec for ").append(name).append(" {\n");
        out.append("    fn write(&self, w: &mut Writer, _exact: bool) {\n        match self {\n");
        for (Class<?> s : c.getPermittedSubclasses()) {
            out.append("            ").append(name).append("::").append(names.get(s)).append("(x) => x.write(w, false),\n");
        }
        out.append("        }\n    }\n}\n\n");
    }

    private void enumeration(StringBuilder out, Class<?> c) {
        String name = names.get(c);
        out.append("/// `").append(c.getName()).append("` (enum)\n");
        out.append("#[derive(Clone, Copy, Debug, PartialEq, Eq)]\npub enum ").append(name).append(" {\n");
        for (Object k : c.getEnumConstants()) {
            out.append("    ").append(((Enum<?>) k).name()).append(",\n");
        }
        out.append("}\n\n");
        out.append("impl Codec for ").append(name).append(" {\n");
        out.append("    fn write(&self, w: &mut Writer, _exact: bool) {\n        w.raw(match self {\n");
        for (Object k : c.getEnumConstants()) {
            String n = ((Enum<?>) k).name();
            out.append("            ").append(name).append("::").append(n).append(" => ")
                    .append(rustString(jsonLiteral(n))).append(",\n");
        }
        out.append("        });\n    }\n}\n\n");
    }

    // ------------------------------------------------------------------ nullability, from the source

    /** Each component of {@code c}: whether its record header in the source annotates it {@code @Nullable}. */
    private Map<String, Boolean> nullability(Class<?> c) throws Exception {
        Map<String, Boolean> known = nullable.get(c);
        if (known != null) {
            return known;
        }
        Class<?> top = c;
        while (top.getEnclosingClass() != null) {
            top = top.getEnclosingClass();
        }
        String rel = top.getName().substring("com.legend.".length()).replace('.', '/') + ".java";
        Path file = main.resolve(rel);
        if (!Files.exists(file) && test != null) {
            // a record of the test sources (the element mode's ElementAnswers)
            file = test.resolve(rel);
        }
        String src = sources.computeIfAbsent(file, f -> {
            try {
                return Files.readString(f, StandardCharsets.UTF_8);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        String simple = c.getSimpleName();
        Matcher m = Pattern.compile("\\brecord\\s+" + Pattern.quote(simple) + "\\s*(<[^>]*>)?\\s*\\(").matcher(src);
        if (!m.find()) {
            throw new IllegalStateException("no record header for " + c.getName() + " in " + file);
        }
        int open = m.end() - 1;
        if (m.find()) {
            throw new IllegalStateException("two record headers named " + simple + " in " + file);
        }
        List<String> params = parameters(src, open);
        RecordComponent[] comps = c.getRecordComponents();
        if (params.size() != comps.length) {
            throw new IllegalStateException(c.getName() + ": the header lists " + params.size()
                    + " components, reflection " + comps.length);
        }
        Map<String, Boolean> result = new TreeMap<>();
        Map<String, Boolean> elements = new TreeMap<>();
        for (int i = 0; i < comps.length; i++) {
            String p = params.get(i).strip();
            String[] words = p.split("[^A-Za-z0-9_$]+");
            String last = words[words.length - 1];
            if (!last.equals(comps[i].getName())) {
                throw new IllegalStateException(c.getName() + ": header component " + i + " is '" + p
                        + "', reflection's " + comps[i].getName());
            }
            int angle = p.indexOf('<');
            String head = angle < 0 ? p : p.substring(0, angle);
            String inside = angle < 0 ? "" : p.substring(angle);
            result.put(last, head.contains("Nullable"));
            elements.put(last, inside.contains("Nullable") || unannotatedNullElements(c, last));
        }
        nullable.put(c, result);
        nullableElements.put(c, elements);
        return result;
    }

    /**
     * The list components whose elements ARE null at run time though main's source does not say so (stage O step O3,
     * 2026-12-20: the source is main's, never edited by the port): {@code Protocol.PSection.elements} holds a null
     * for an element with no path, in main's parser and in the Rust one. The codec carries the null either way; the
     * Java reader hands the list to main's constructor through {@code FrontRead.unannotated}.
     */
    private static final Map<String, java.util.Set<String>> UNANNOTATED_NULL_ELEMENTS =
            Map.of("com.legend.protocol.Protocol$PSection", java.util.Set.of("elements"));

    private static boolean unannotatedNullElements(Class<?> c, String component) {
        return UNANNOTATED_NULL_ELEMENTS.getOrDefault(c.getName(), java.util.Set.of()).contains(component);
    }

    /** Each list component of {@code c}: whether its source marks the ELEMENT type {@code @Nullable}. */
    private Map<String, Boolean> nullableElements(Class<?> c) throws Exception {
        nullability(c);
        return nullableElements.get(c);
    }

    /** The comma-separated parameters of the header whose '(' is at {@code open}, comments dropped. */
    private static List<String> parameters(String src, int open) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int angle = 0;
        StringBuilder cur = new StringBuilder();
        for (int i = open + 1; i < src.length(); i++) {
            char ch = src.charAt(i);
            if (ch == '/' && i + 1 < src.length() && src.charAt(i + 1) == '/') {
                while (i < src.length() && src.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            if (ch == '/' && i + 1 < src.length() && src.charAt(i + 1) == '*') {
                i = src.indexOf("*/", i + 2) + 1;
                continue;
            }
            if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                if (depth == 0) {
                    if (!cur.toString().isBlank()) {
                        out.add(cur.toString());
                    }
                    return out;
                }
                depth--;
            } else if (ch == '<') {
                angle++;
            } else if (ch == '>') {
                angle--;
            } else if (ch == ',' && depth == 0 && angle == 0) {
                out.add(cur.toString());
                cur.setLength(0);
                continue;
            }
            cur.append(ch);
        }
        throw new IllegalStateException("unterminated record header");
    }

    // ------------------------------------------------------------------ the model's records (model mode)

    /*
     * THE MODEL'S RECORDS IN RUST (2026-11-12, docs/rust-port/PHASE3.md slice 1b; PHASE3_DESIGN.md §6 ruling 1): the
     * records of com.legend.model the compiler's model is made of -- every record, sealed interface and enum reached
     * from ParsedModel, NormalizedModel, Function, FunctionId and ClassMember -- for rust/lite-model, with the same
     * codec's writer, so the model differential's canonical text (RecordCodec's form) is written by both sides from
     * one schema. The model tier is Arc: a model record is held as Arc<R> wherever a slot or a sealed parent holds it,
     * a list as Arc<[T]>, a map as Arc<[(K, V)]> in its iteration order (every map the model's records hold is a
     * LinkedHashMap's view or a one-entry Map.of). A protocol record the model holds is spelled as rust/lite-front
     * holds it (p::, an Arc for a ValueSpecification node, a Box otherwise); the walk stops there. Equality is the
     * record's: no model record writes its own equals (2026-11-12, searched), so every one derives PartialEq, and Eq and
     * Hash where every component has them.
     *
     * THE RULES ADDED AT MAIN e1ec68ff6f (stage R, step R2, 2027-01-01: the floor the replay of step R3 stands on).
     * (1) AN ENUM IS AN ENUM, whatever its package: a Java enum the model holds that is neither the model's nor one
     * the protocol's records reach (com.legend.error.CatalogFeature, held by model.Withheld; main's layer file has
     * `model -> error` since PR #384) is written in this file beside the model's own enums, by reflection, so the diff
     * test holds its constants to main's and rust/lite-model gains no crate edge. Only what the codec writes travels
     * (name, ordinal, values): CatalogFeature.id() has no twin here. R3 may re-home it in rust/lite-error when it
     * replays the catalog; this rule then spells it there.
     * (2) A SET is an array in its iteration order, as a list is (RecordCodec writes it so): the one the model holds,
     * MappingDefinition.NormalizationFacts.withheld, is Set.of() or an unmodifiable LinkedHashSet (its compact
     * constructor).
     * (3) AN OPEN INTERFACE -- a model interface that is neither sealed nor a record, so its implementors are not the
     * model's to list: they are behaviour another layer supplies -- is NOT GENERATED. The file spells it
     * `crate::open::<Name>`, a type rust/lite-model writes by hand (src/open.rs), and the walk stops there (nothing
     * its methods answer is reached through it: MappingExpansion's nested records are not in the file unless a
     * record holds one). It is named HERE, one by one ({@link #MODEL_OPEN}): a new open interface stops the generator
     * until it is ruled. The two at e1ec68ff6f: model.MappingExpansion (NormalizedModel.expansions and .records: the
     * normalizer on demand) and model.FunctionBody.Generated (the non-sealed arm of the sealed FunctionBody: a body
     * the type-checker writes). It writes itself through the codec as a sealed slot's value does (its tag first:
     * the declared type does not fix the runtime class); RecordCodec has no rule for an implementor that is not a
     * record and throws, which is what the hand-written type must do until it is one. An open slot derives neither
     * Eq nor Hash.
     * Every type with no rule is reported in ONE run ({@link #modelProblems}), not the first alone.
     */

    private final List<Class<?>> modelRecords = new ArrayList<>();
    private final List<Class<?>> modelSealed = new ArrayList<>();
    private final List<Class<?>> modelEnums = new ArrayList<>();
    /** The open interfaces reached (rule 3), each one of {@link #MODEL_OPEN}. */
    private final List<Class<?>> modelOpen = new ArrayList<>();
    private final Map<Class<?>, String> modelNames = new HashMap<>();
    private final Map<Class<?>, Boolean> modelHashable = new HashMap<>();
    /** What the model holds that no rule covers: every one, reported together. */
    private final List<String> modelProblems = new ArrayList<>();

    /** The model's open interfaces that rust/lite-model writes by hand (rule 3), by binary name. */
    private static final Set<String> MODEL_OPEN = Set.of(
            "com.legend.model.MappingExpansion",
            "com.legend.model.FunctionBody$Generated");

    private static boolean isModel(Class<?> c) {
        return c.getName().startsWith("com.legend.model.");
    }

    private String model() throws Exception {
        discoverModel(List.of(com.legend.model.ParsedModel.class, com.legend.model.NormalizedModel.class,
                com.legend.model.Function.class, com.legend.model.FunctionId.class,
                com.legend.model.ClassMember.class));
        hashability();
        // every component's rule, asked once before a line is written: a type with none joins the list
        for (Class<?> c : modelRecords) {
            for (RecordComponent rc : c.getRecordComponents()) {
                try {
                    modelComponentType(c, rc, "v");
                } catch (IllegalArgumentException e) {
                    modelProblems.add(c.getName() + "." + rc.getName() + ": " + e.getMessage());
                }
            }
        }
        requireNoModelProblems();
        StringBuilder out = new StringBuilder();
        out.append("""
                // GENERATED by //core_rust:model_records_rs (core_rust/src/test/java/com/legend/frontoracle/FrontCodegen.java,
                // its model mode) from the model's records (com.legend.model) -- do not edit; regenerate with
                // `bazel run //rust/lite-model:update_generated`. A struct per record, its components in canonical order
                // (`Option` exactly where the record's source says @Nullable); an enum per sealed parent and per Java
                // enum; the lossless codec's writer, byte for byte the JVM's (RecordCodec). The model tier is `Arc`
                // (docs/rust-port/PHASE3_DESIGN.md §6 ruling 1): a model record held as `Arc<R>`, a list `Arc<[T]>`, a set
                // `Arc<[T]>` and a map `Arc<[(K, V)]>` in their iteration order; a protocol record as rust/lite-front
                // holds it; an enum of another package the model holds (com.legend.error.CatalogFeature) beside the
                // model's own; an OPEN interface of the model (neither sealed nor a record: MappingExpansion,
                // FunctionBody.Generated) as `crate::open::<Name>`, written by hand in src/open.rs.

                #![allow(clippy::all, non_camel_case_types, unused_variables, unused_imports)]

                use std::sync::Arc;

                use lite_front::codec::{Codec, Writer};
                use lite_front::jtypes::{BigDecimal, JStr, JValue};
                use lite_front::records as p;

                """);
        for (Class<?> c : modelRecords) {
            modelRecord(out, c);
        }
        for (Class<?> c : modelSealed) {
            modelSealedType(out, c);
        }
        for (Class<?> c : modelEnums) {
            modelEnumeration(out, c);
        }
        return out.toString();
    }

    private void discoverModel(List<Class<?>> roots) {
        Deque<Type> todo = new ArrayDeque<>(roots);
        Set<Class<?>> done = new HashSet<>();
        while (!todo.isEmpty()) {
            Type t = todo.pop();
            if (t instanceof ParameterizedType p) {
                for (Type a : p.getActualTypeArguments()) {
                    todo.push(a);
                }
                continue;
            }
            if (!(t instanceof Class<?> c) || !done.add(c)) {
                continue;
            }
            if (!isModel(c)) {
                if (c.isEnum() && !names.containsKey(c)) {
                    // rule 1: an enum is an enum, whatever its package
                    modelEnums.add(c);
                } else if ((c.isRecord() || c.isSealed()) && !names.containsKey(c)) {
                    modelProblems.add("the model holds " + c.getName()
                            + ", which the protocol's records do not reach: rust/lite-front has no type for it");
                }
                continue;
            }
            if (c.isRecord()) {
                modelRecords.add(c);
                for (RecordComponent rc : c.getRecordComponents()) {
                    todo.push(rc.getGenericType());
                }
            } else if (c.isSealed()) {
                modelSealed.add(c);
                for (Class<?> s : c.getPermittedSubclasses()) {
                    todo.push(s);
                }
            } else if (c.isEnum()) {
                modelEnums.add(c);
            } else if (MODEL_OPEN.contains(c.getName())) {
                // rule 3: an open interface is hand-written, and the walk stops at it
                modelOpen.add(c);
            } else {
                modelProblems.add("the model holds " + c.getName()
                        + ", neither a record, a sealed interface nor an enum, and not one of the open interfaces"
                        + " rust/lite-model writes by hand (MODEL_OPEN)");
            }
        }
        for (String open : MODEL_OPEN) {
            if (modelOpen.stream().noneMatch(c -> c.getName().equals(open))) {
                modelProblems.add("MODEL_OPEN names " + open + ", which the model no longer holds as an open"
                        + " interface: drop the row (and rust/lite-model/src/open.rs's type)");
            }
        }
        Map<String, Class<?>> byModelName = new HashMap<>();
        for (List<Class<?>> l : List.of(modelRecords, modelSealed, modelEnums, modelOpen)) {
            l.sort(java.util.Comparator.comparing(RecordCodec::tag));
            for (Class<?> c : l) {
                String n = rustName(c);
                Class<?> before = byModelName.putIfAbsent(n, c);
                if (before != null) {
                    throw new IllegalStateException("two classes map to the Rust name " + n + ": " + before + ", " + c);
                }
                modelNames.put(c, n);
            }
        }
    }

    /** Every type of the model with no rule, in one refusal. */
    private void requireNoModelProblems() {
        if (!modelProblems.isEmpty()) {
            throw new IllegalStateException(modelProblems.size() + " type(s) of the model have no rule:\n  "
                    + String.join("\n  ", modelProblems));
        }
    }

    /** Which model types can derive {@code Eq} and {@code Hash}: every component a leaf that has them, or a model
     *  type that does (a fixpoint, the types being recursive); a protocol type never does (lite-front derives
     *  {@code PartialEq} alone), nor a {@code double} or an open slot. */
    private void hashability() {
        for (Class<?> c : modelNames.keySet()) {
            // an open slot has neither Eq nor Hash
            modelHashable.put(c, !modelOpen.contains(c));
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Class<?> c : modelNames.keySet()) {
                if (!modelHashable.get(c)) {
                    continue;
                }
                boolean ok = true;
                if (c.isRecord()) {
                    for (RecordComponent rc : c.getRecordComponents()) {
                        ok &= hashable(rc.getGenericType());
                    }
                } else if (c.isSealed()) {
                    for (Class<?> s : c.getPermittedSubclasses()) {
                        ok &= hashable(s);
                    }
                }
                if (!ok) {
                    modelHashable.put(c, false);
                    changed = true;
                }
            }
        }
    }

    private boolean hashable(Type t) {
        if (t instanceof ParameterizedType p) {
            boolean ok = true;
            for (Type a : p.getActualTypeArguments()) {
                ok &= hashable(a);
            }
            return ok;
        }
        Class<?> c = (Class<?>) t;
        if (c == int.class || c == Integer.class || c == long.class || c == Long.class || c == boolean.class
                || c == Boolean.class || c == String.class || c == java.math.BigDecimal.class) {
            return true;
        }
        if (modelNames.containsKey(c)) {
            return modelHashable.get(c);
        }
        return false;
    }

    private void modelRecord(StringBuilder out, Class<?> c) throws Exception {
        String name = modelNames.get(c);
        Map<String, Boolean> nulls = nullability(c);
        RecordComponent[] comps = c.getRecordComponents();
        out.append("/// `").append(c.getName()).append("`\n");
        out.append(modelHashable.get(c) ? "#[derive(Clone, Debug, PartialEq, Eq, Hash)]\n" : "#[derive(Clone, Debug, PartialEq)]\n");
        out.append("pub struct ").append(name).append(" {\n");
        for (RecordComponent rc : comps) {
            RustType t = modelComponentType(c, rc, "v");
            String spelling = nulls.get(rc.getName()) ? "Option<" + t.spelling() + ">" : t.spelling();
            out.append("    pub ").append(field(rc.getName())).append(": ").append(spelling).append(",\n");
        }
        out.append("}\n\n");
        out.append("impl Codec for ").append(name).append(" {\n");
        out.append("    fn write(&self, w: &mut Writer, exact: bool) {\n");
        if (onCycle(c)) {
            // a tree as deep as a chain is long (the parser reads a chain in a loop) is written on as many stacks as
            // it needs: docs/rust-port/PARSER_FUZZ.md
            out.append("        if w.low() { return w.on_more_stack(|w| self.write(w, exact)); }\n");
        }
        out.append("        w.raw(\"{\");\n");
        String tagLit = jsonLiteral(RecordCodec.tag(c));
        if (comps.length == 0) {
            out.append("        if !exact { w.raw(\"\\\"@\\\":\"); w.raw(").append(rustString(tagLit)).append("); }\n");
        } else {
            out.append("        if !exact { w.raw(\"\\\"@\\\":\"); w.raw(").append(rustString(tagLit))
                    .append("); w.raw(\",\"); }\n");
        }
        for (int i = 0; i < comps.length; i++) {
            RecordComponent rc = comps[i];
            String key = (i > 0 ? "," : "") + jsonLiteral(rc.getName()) + ":";
            out.append("        w.raw(").append(rustString(key)).append(");\n");
            String access = "self." + field(rc.getName());
            RustType t = modelComponentType(c, rc, "v");
            if (nulls.get(rc.getName())) {
                out.append("        match &").append(access).append(" { None => w.raw(\"null\"), Some(v) => { ")
                        .append(t.write()).append(" } }\n");
            } else {
                out.append("        { let v = &").append(access).append("; ").append(t.write()).append(" }\n");
            }
        }
        out.append("        w.raw(\"}\");\n    }\n}\n\n");
    }

    /** A model record's component in Rust: its declared type's ({@link #modelType}), a list whose elements its
     *  source says may be null an {@code Arc<[Option<_>]>}. */
    private RustType modelComponentType(Class<?> owner, RecordComponent rc, String v) throws Exception {
        if (!nullableElements(owner).get(rc.getName())) {
            return modelType(rc.getGenericType(), v);
        }
        RustType e = modelType(listElement(rc), "x");
        return new RustType("Arc<[Option<" + e.spelling() + ">]>",
                "{ w.raw(\"[\"); for (i, x) in " + v + ".iter().enumerate() { if i > 0 { w.raw(\",\"); } "
                        + "match x { None => w.raw(\"null\"), Some(x) => { " + e.write() + " } } } w.raw(\"]\"); }");
    }

    /** A declared Java type of a model record's component in Rust, and the statement that writes {@code v}. */
    private RustType modelType(Type t, String v) {
        if (t instanceof ParameterizedType p) {
            Class<?> raw = (Class<?>) p.getRawType();
            Type[] a = p.getActualTypeArguments();
            if (raw == List.class || raw == Set.class) {
                // (rule 2: a set in its iteration order, as the codec writes it)
                RustType e = modelType(a[0], "x");
                return new RustType("Arc<[" + e.spelling() + "]>",
                        "{ w.raw(\"[\"); for (i, x) in " + v + ".iter().enumerate() { if i > 0 { w.raw(\",\"); } "
                                + e.write() + " } w.raw(\"]\"); }");
            }
            if (raw == Map.class || raw == LinkedHashMap.class) {
                RustType k = modelType(a[0], "k");
                RustType val = modelType(a[1], "x");
                String spelling = "Arc<[(" + k.spelling() + ", " + val.spelling() + ")]>";
                if (a[0] == String.class) {
                    return new RustType(spelling,
                            "{ w.raw(\"{\"); for (i, (k, x)) in " + v + ".iter().enumerate() { if i > 0 { w.raw(\",\"); } "
                                    + "w.string(k); w.raw(\":\"); " + val.write() + " } w.raw(\"}\"); }");
                }
                return new RustType(spelling,
                        "{ w.raw(\"[\"); for (i, (k, x)) in " + v + ".iter().enumerate() { if i > 0 { w.raw(\",\"); } "
                                + "w.raw(\"[\"); " + k.write() + " w.raw(\",\"); " + val.write() + " w.raw(\"]\"); } "
                                + "w.raw(\"]\"); }");
            }
            throw new IllegalArgumentException("no Rust rule for a model component of " + t.getTypeName());
        }
        Class<?> c = (Class<?>) t;
        if (c == int.class || c == Integer.class) {
            return new RustType("i32", "w.int(i64::from(*" + v + "));");
        }
        if (c == long.class || c == Long.class) {
            return new RustType("i64", "w.int(*" + v + ");");
        }
        if (c == boolean.class || c == Boolean.class) {
            return new RustType("bool", "w.boolean(*" + v + ");");
        }
        if (c == double.class || c == Double.class) {
            return new RustType("f64", "w.double(*" + v + ");");
        }
        if (c == String.class) {
            return new RustType("JStr", "w.string(" + v + ");");
        }
        if (c == java.math.BigDecimal.class) {
            return new RustType("BigDecimal", "w.decimal(" + v + ");");
        }
        if (c == Number.class || c == Object.class) {
            return new RustType("JValue", "w.value(" + v + ");");
        }
        if (modelNames.containsKey(c)) {
            if (c.isRecord()) {
                return new RustType("Arc<" + modelNames.get(c) + ">", v + ".write(w, true);");
            }
            if (c.isSealed() || c.isEnum()) {
                return new RustType(modelNames.get(c), v + ".write(w, true);");
            }
            // rule 3: an open interface's slot never fixes the runtime class, so its value writes its tag
            return new RustType(OPEN + modelNames.get(c), v + ".write(w, false);");
        } else if (names.containsKey(c)) {
            if (c.isRecord()) {
                // a derived property definition is SHARED (2026-11-15, the normalizer batch, item 10): the knowledge
                // layer's association adoption appends the very definition to its owner and the normalizer checks it by
                // identity (ModelNormalizer.requireQualifiedPropertiesAdopted's `d == dp`), so it is an Arc, as a
                // ValueSpecification node is
                boolean shared = family(c) || c == com.legend.protocol.DerivedPropertyDefinition.class;
                return new RustType((shared ? "Arc<p::" : "Box<p::") + names.get(c) + ">", v + ".write(w, true);");
            }
            return new RustType("p::" + names.get(c), v + ".write(w, true);");
        }
        throw new IllegalArgumentException("no Rust rule for a model component of " + c.getName());
    }

    /** Where rust/lite-model's hand-written open interfaces are (rule 3). */
    private static final String OPEN = "crate::open::";

    private void modelSealedType(StringBuilder out, Class<?> c) {
        String name = modelNames.get(c);
        out.append("/// `").append(c.getName()).append("` (sealed)\n");
        out.append(modelHashable.get(c) ? "#[derive(Clone, Debug, PartialEq, Eq, Hash)]\n" : "#[derive(Clone, Debug, PartialEq)]\n");
        out.append("pub enum ").append(name).append(" {\n");
        for (Class<?> s : c.getPermittedSubclasses()) {
            String sn = modelNames.get(s);
            String held = s.isRecord() ? "Arc<" + sn + ">" : modelOpen.contains(s) ? OPEN + sn : sn;
            out.append("    ").append(sn).append("(").append(held).append("),\n");
        }
        out.append("}\n\n");
        out.append("impl Codec for ").append(name).append(" {\n");
        out.append("    fn write(&self, w: &mut Writer, _exact: bool) {\n        match self {\n");
        for (Class<?> s : c.getPermittedSubclasses()) {
            out.append("            ").append(name).append("::").append(modelNames.get(s)).append("(x) => x.write(w, false),\n");
        }
        out.append("        }\n    }\n}\n\n");
    }

    private void modelEnumeration(StringBuilder out, Class<?> c) {
        String name = modelNames.get(c);
        out.append("/// `").append(c.getName()).append("` (enum)\n");
        out.append("#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]\npub enum ").append(name).append(" {\n");
        for (Object k : c.getEnumConstants()) {
            out.append("    ").append(((Enum<?>) k).name()).append(",\n");
        }
        out.append("}\n\n");
        out.append("impl Codec for ").append(name).append(" {\n");
        out.append("    fn write(&self, w: &mut Writer, _exact: bool) {\n        w.raw(match self {\n");
        for (Object k : c.getEnumConstants()) {
            String n = ((Enum<?>) k).name();
            out.append("            ").append(name).append("::").append(n).append(" => ")
                    .append(rustString(jsonLiteral(n))).append(",\n");
        }
        out.append("        });\n    }\n}\n\n");
        // Java's values(), name(), ordinal() and valueOf(name), which the model's code calls
        Object[] constants = c.getEnumConstants();
        out.append("impl ").append(name).append(" {\n");
        out.append("    /// Java's `values()`, in declaration order.\n");
        out.append("    pub const VALUES: [").append(name).append("; ").append(constants.length).append("] = [");
        for (int i = 0; i < constants.length; i++) {
            out.append(i > 0 ? ", " : "").append(name).append("::").append(((Enum<?>) constants[i]).name());
        }
        out.append("];\n\n");
        out.append("    /// Java's `name()`.\n    pub fn name(self) -> &'static str {\n        match self {\n");
        for (Object k : constants) {
            String n = ((Enum<?>) k).name();
            out.append("            ").append(name).append("::").append(n).append(" => ").append(rustString(n))
                    .append(",\n");
        }
        out.append("        }\n    }\n\n");
        out.append("    /// Java's `ordinal()`.\n    pub fn ordinal(self) -> i32 {\n        self as i32\n    }\n\n");
        out.append("    /// Java's `valueOf(name)`: `None` where it throws.\n");
        out.append("    pub fn value_of(name: &[u16]) -> Option<").append(name).append("> {\n");
        out.append("        ").append(name).append("::VALUES.into_iter().find(|v| v.name().encode_utf16().eq(name.iter().copied()))\n");
        out.append("    }\n}\n\n");
    }

    // ------------------------------------------------------------------ ElementAnswers' records (element mode)

    /*
     * THE ELEMENT DIFFERENTIAL'S RECORDS IN RUST (2026-11-15, docs/rust-port/PHASE3.md, the element slice, step 5): Rust
     * mirrors of what ElementAnswers writes with the record codec -- its projections (ClassView, ConstraintView,
     * FunctionView) and the records they hold that are neither the model's nor the protocol's: compiler.element's
     * Property (Stored, Derived), TypedEnum, TypedParameter and TypedConstraint.EnforcementLevel, and the
     * compiler.element.type family (Type and its records and enums, Param, Column, Op; Multiplicity's) -- with the same
     * codec's writer, so rust/lite-element's differential writes ElementAnswers' text byte for byte from one schema
     * (rust/lite-element/tests/support/oracle_records.rs). A model record they hold is spelled as rust/lite-model holds
     * it (lite_model::, an Arc), a protocol record as rust/lite-front does (p::); the walk stops there. A mirror record
     * is held as Box<R>, a list as Vec<T>, an Optional as Option<T>. An enum honours its slot's exactness, as the codec
     * does (RecordCodec.value's leaf): its bare name where the slot declares the enum, {"@":tag,"$":name} where it does
     * not -- Type.Primitive in a Type slot. The classes are found by name, never linked: ElementAnswers is test code
     * (core_tests_lib, which depends on this generator's library) and compiler.element is not among this library's deps,
     * so the rule's run supplies both on its classpath.
     */

    private final List<Class<?>> elementRecords = new ArrayList<>();
    private final List<Class<?>> elementSealed = new ArrayList<>();
    private final List<Class<?>> elementEnums = new ArrayList<>();
    private final Map<Class<?>, String> elementNames = new HashMap<>();

    /** The element mode's roots, by binary name. */
    private static final List<String> ELEMENT_ROOTS = List.of(
            "com.legend.frontoracle.ElementAnswers$ClassView",
            "com.legend.frontoracle.ElementAnswers$ConstraintView",
            "com.legend.frontoracle.ElementAnswers$FunctionView",
            "com.legend.compiler.element.Property",
            "com.legend.compiler.element.TypedEnum",
            "com.legend.compiler.element.TypedParameter",
            "com.legend.compiler.element.type.Type",
            "com.legend.compiler.element.type.Multiplicity");

    private String element(Path testSources) throws Exception {
        this.test = testSources;
        // the model's Rust names, which a mirror spells a model record by
        discoverModel(List.of(com.legend.model.ParsedModel.class, com.legend.model.NormalizedModel.class,
                com.legend.model.Function.class, com.legend.model.FunctionId.class,
                com.legend.model.ClassMember.class));
        requireNoModelProblems();
        List<Type> roots = new ArrayList<>();
        for (String n : ELEMENT_ROOTS) {
            // initialize false: a projection's class is read, its outer class (ElementAnswers, which boots the
            // compiler in its static initializer) never run
            roots.add(Class.forName(n, false, FrontCodegen.class.getClassLoader()));
        }
        discoverElement(roots);
        StringBuilder out = new StringBuilder();
        out.append("""
                // GENERATED by //core:element_records_rs (core/src/test/java/com/legend/frontoracle/FrontCodegen.java, its
                // element mode) from ElementAnswers' projections and the compiler.element records they hold -- do not edit;
                // regenerate with `bazel run //rust/lite-element:update_generated`. A struct per record, its components in
                // canonical order (`Option` exactly where the record's source says @Nullable, and for an Optional); an enum
                // per sealed parent and per Java enum; the lossless codec's writer, byte for byte the JVM's (RecordCodec),
                // an enum written as its slot declares it (a bare name, or tagged where a sealed parent holds it). A mirror
                // record is held as `Box<R>`, a list as `Vec<T>`; a model record as rust/lite-model holds it, a protocol
                // record as rust/lite-front does.

                #![allow(clippy::all, non_camel_case_types, unused_variables, unused_imports, dead_code)]

                use std::sync::Arc;

                use lite_front::codec::{Codec, Writer};
                use lite_front::jtypes::{BigDecimal, JStr, JValue};
                use lite_front::records as p;

                """);
        for (Class<?> c : elementRecords) {
            elementRecord(out, c);
        }
        for (Class<?> c : elementSealed) {
            elementSealedType(out, c);
        }
        for (Class<?> c : elementEnums) {
            elementEnumeration(out, c);
        }
        return out.toString();
    }

    private void discoverElement(List<Type> roots) {
        Deque<Type> todo = new ArrayDeque<>(roots);
        Set<Class<?>> done = new HashSet<>();
        while (!todo.isEmpty()) {
            Type t = todo.pop();
            if (t instanceof ParameterizedType p) {
                for (Type a : p.getActualTypeArguments()) {
                    todo.push(a);
                }
                continue;
            }
            if (!(t instanceof Class<?> c) || !done.add(c)) {
                continue;
            }
            if (isModel(c)) {
                if ((c.isRecord() || c.isSealed() || c.isEnum()) && !modelNames.containsKey(c)) {
                    throw new IllegalStateException("ElementAnswers holds " + c.getName()
                            + ", which the model's records do not reach: rust/lite-model has no type for it");
                }
                continue;
            }
            if (names.containsKey(c)) {
                // a protocol record: rust/lite-front's
                continue;
            }
            if (!c.getName().startsWith("com.legend.")) {
                // a leaf or a container: the writer's rules (elementType)
                continue;
            }
            if (c.isRecord()) {
                elementRecords.add(c);
                for (RecordComponent rc : c.getRecordComponents()) {
                    todo.push(rc.getGenericType());
                }
            } else if (c.isSealed()) {
                elementSealed.add(c);
                for (Class<?> s : c.getPermittedSubclasses()) {
                    todo.push(s);
                }
            } else if (c.isEnum()) {
                elementEnums.add(c);
            } else {
                throw new IllegalStateException("ElementAnswers holds " + c.getName()
                        + ", neither a record, a sealed interface nor an enum");
            }
        }
        Map<String, Class<?>> byElementName = new HashMap<>();
        for (List<Class<?>> l : List.of(elementRecords, elementSealed, elementEnums)) {
            l.sort(java.util.Comparator.comparing(RecordCodec::tag));
            for (Class<?> c : l) {
                String n = elementName(c);
                Class<?> before = byElementName.putIfAbsent(n, c);
                if (before != null) {
                    throw new IllegalStateException("two classes map to the Rust name " + n + ": " + before + ", " + c);
                }
                elementNames.put(c, n);
            }
        }
    }

    /** A mirror's Rust name: ElementAnswers' projections by their own ({@code ClassView}), every other as
     *  {@link #rustName} names it ({@code Type$Primitive}: {@code TypePrimitive}). */
    private static String elementName(Class<?> c) {
        String tag = RecordCodec.tag(c);
        String projections = "frontoracle.ElementAnswers$";
        return tag.startsWith(projections) ? tag.substring(projections.length()).replace("$", "") : rustName(c);
    }

    private void elementRecord(StringBuilder out, Class<?> c) throws Exception {
        String name = elementNames.get(c);
        Map<String, Boolean> nulls = nullability(c);
        RecordComponent[] comps = c.getRecordComponents();
        out.append("/// `").append(c.getName()).append("`\n");
        out.append("#[derive(Clone, Debug, PartialEq)]\npub struct ").append(name).append(" {\n");
        for (RecordComponent rc : comps) {
            if (nullableElements(c).get(rc.getName())) {
                throw new IllegalStateException(c.getName() + "." + rc.getName()
                        + ": a list of nullable elements has no element-mode rule");
            }
            RustType t = elementType(rc.getGenericType(), "v");
            String spelling = nulls.get(rc.getName()) ? "Option<" + t.spelling() + ">" : t.spelling();
            out.append("    pub ").append(field(rc.getName())).append(": ").append(spelling).append(",\n");
        }
        out.append("}\n\n");
        out.append("impl Codec for ").append(name).append(" {\n");
        out.append("    fn write(&self, w: &mut Writer, exact: bool) {\n");
        if (onCycle(c)) {
            // a tree as deep as a chain is long (the parser reads a chain in a loop) is written on as many stacks as
            // it needs: docs/rust-port/PARSER_FUZZ.md
            out.append("        if w.low() { return w.on_more_stack(|w| self.write(w, exact)); }\n");
        }
        out.append("        w.raw(\"{\");\n");
        String tagLit = jsonLiteral(RecordCodec.tag(c));
        if (comps.length == 0) {
            out.append("        if !exact { w.raw(\"\\\"@\\\":\"); w.raw(").append(rustString(tagLit)).append("); }\n");
        } else {
            out.append("        if !exact { w.raw(\"\\\"@\\\":\"); w.raw(").append(rustString(tagLit))
                    .append("); w.raw(\",\"); }\n");
        }
        for (int i = 0; i < comps.length; i++) {
            RecordComponent rc = comps[i];
            String key = (i > 0 ? "," : "") + jsonLiteral(rc.getName()) + ":";
            out.append("        w.raw(").append(rustString(key)).append(");\n");
            String access = "self." + field(rc.getName());
            RustType t = elementType(rc.getGenericType(), "v");
            if (nulls.get(rc.getName())) {
                out.append("        match &").append(access).append(" { None => w.raw(\"null\"), Some(v) => { ")
                        .append(t.write()).append(" } }\n");
            } else {
                out.append("        { let v = &").append(access).append("; ").append(t.write()).append(" }\n");
            }
        }
        out.append("        w.raw(\"}\");\n    }\n}\n\n");
    }

    /** A declared Java type of a mirror's component in Rust, and the statement that writes {@code v} (an expression of
     *  a reference to it). */
    private RustType elementType(Type t, String v) {
        if (t instanceof ParameterizedType p) {
            Class<?> raw = (Class<?>) p.getRawType();
            Type[] a = p.getActualTypeArguments();
            if (raw == List.class) {
                RustType e = elementType(a[0], "x");
                return new RustType("Vec<" + e.spelling() + ">",
                        "{ w.raw(\"[\"); for (i, x) in " + v + ".iter().enumerate() { if i > 0 { w.raw(\",\"); } "
                                + e.write() + " } w.raw(\"]\"); }");
            }
            if (raw == java.util.Optional.class) {
                // RecordCodec: the value as its argument's type, or null
                RustType e = elementType(a[0], "o");
                return new RustType("Option<" + e.spelling() + ">",
                        "match " + v + " { None => w.raw(\"null\"), Some(o) => { " + e.write() + " } }");
            }
            throw new IllegalArgumentException("no element-mode rule for " + t.getTypeName());
        }
        Class<?> c = (Class<?>) t;
        if (c == int.class || c == Integer.class) {
            return new RustType("i32", "w.int(i64::from(*" + v + "));");
        }
        if (c == long.class || c == Long.class) {
            return new RustType("i64", "w.int(*" + v + ");");
        }
        if (c == boolean.class || c == Boolean.class) {
            return new RustType("bool", "w.boolean(*" + v + ");");
        }
        if (c == String.class) {
            return new RustType("JStr", "w.string(" + v + ");");
        }
        if (isModel(c)) {
            if (c.isRecord()) {
                return new RustType("Arc<lite_model::" + modelNames.get(c) + ">", v + ".write(w, true);");
            }
            return new RustType("lite_model::" + modelNames.get(c), v + ".write(w, true);");
        }
        if (names.containsKey(c)) {
            if (c.isRecord()) {
                boolean shared = family(c) || c == com.legend.protocol.DerivedPropertyDefinition.class;
                return new RustType((shared ? "Arc<p::" : "Box<p::") + names.get(c) + ">", v + ".write(w, true);");
            }
            return new RustType("p::" + names.get(c), v + ".write(w, true);");
        }
        if (elementNames.containsKey(c)) {
            if (c.isRecord()) {
                return new RustType("Box<" + elementNames.get(c) + ">", v + ".write(w, true);");
            }
            return new RustType(elementNames.get(c), v + ".write(w, true);");
        }
        throw new IllegalArgumentException("no element-mode rule for " + c.getName());
    }

    private void elementSealedType(StringBuilder out, Class<?> c) {
        String name = elementNames.get(c);
        out.append("/// `").append(c.getName()).append("` (sealed)\n");
        out.append("#[derive(Clone, Debug, PartialEq)]\npub enum ").append(name).append(" {\n");
        for (Class<?> s : c.getPermittedSubclasses()) {
            String sn = elementNames.get(s);
            out.append("    ").append(sn).append("(").append(s.isRecord() ? "Box<" + sn + ">" : sn).append("),\n");
        }
        out.append("}\n\n");
        // a value in a slot declared as this parent is never exact: each record writes its tag, each enum its tagged leaf
        out.append("impl Codec for ").append(name).append(" {\n");
        out.append("    fn write(&self, w: &mut Writer, _exact: bool) {\n        match self {\n");
        for (Class<?> s : c.getPermittedSubclasses()) {
            out.append("            ").append(name).append("::").append(elementNames.get(s))
                    .append("(x) => x.write(w, false),\n");
        }
        out.append("        }\n    }\n}\n\n");
    }

    private void elementEnumeration(StringBuilder out, Class<?> c) {
        String name = elementNames.get(c);
        Object[] constants = c.getEnumConstants();
        out.append("/// `").append(c.getName()).append("` (enum)\n");
        out.append("#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]\npub enum ").append(name).append(" {\n");
        for (Object k : constants) {
            out.append("    ").append(((Enum<?>) k).name()).append(",\n");
        }
        out.append("}\n\n");
        // RecordCodec's leaf: the name where the slot declares the enum, else {"@":tag,"$":name}
        out.append("impl Codec for ").append(name).append(" {\n");
        out.append("    fn write(&self, w: &mut Writer, exact: bool) {\n");
        out.append("        let name = match self {\n");
        for (Object k : constants) {
            String n = ((Enum<?>) k).name();
            out.append("            ").append(name).append("::").append(n).append(" => ")
                    .append(rustString(jsonLiteral(n))).append(",\n");
        }
        out.append("        };\n");
        out.append("        if exact { w.raw(name); return; }\n");
        out.append("        w.raw(\"{\\\"@\\\":\"); w.raw(").append(rustString(jsonLiteral(RecordCodec.tag(c))))
                .append("); w.raw(\",\\\"$\\\":\"); w.raw(name); w.raw(\"}\");\n");
        out.append("    }\n}\n\n");
        out.append("impl ").append(name).append(" {\n");
        out.append("    /// Java's `values()`, in declaration order.\n");
        out.append("    pub const VALUES: [").append(name).append("; ").append(constants.length).append("] = [");
        for (int i = 0; i < constants.length; i++) {
            out.append(i > 0 ? ", " : "").append(name).append("::").append(((Enum<?>) constants[i]).name());
        }
        out.append("];\n\n");
        out.append("    /// Java's `name()`.\n    pub fn name(self) -> &'static str {\n        match self {\n");
        for (Object k : constants) {
            String n = ((Enum<?>) k).name();
            out.append("            ").append(name).append("::").append(n).append(" => ").append(rustString(n))
                    .append(",\n");
        }
        out.append("        }\n    }\n\n");
        out.append("    /// Java's `valueOf(name)`: `None` where it throws.\n");
        out.append("    pub fn value_of(name: &str) -> Option<").append(name).append("> {\n");
        out.append("        ").append(name).append("::VALUES.into_iter().find(|v| v.name() == name)\n");
        out.append("    }\n}\n\n");
    }

    // ------------------------------------------------------------------ TypedAnswers' records (typed mode)

    /**
     * THE TYPER'S CANONICAL TEXT, ITS SCHEMA (2026-11-16, docs/rust-port/PHASE3.md, the typer slice's stage 1b; the G
     * census §14.3, the owner's ruling 42): every record type TypedAnswers writes -- the typed tree's (TypedSpec and its
     * records), the result type's, a query's parameters', ProgramFacts' and ElementAnswers' FunctionView, as each is
     * reachable through record components and sealed parents -- its components in canonical order with their declared
     * types (RecordCodec's schema), read from the Java records by name (compiler.spec is not among this library's
     * deps), and the rules TypedAnswers' codec adds to the record codec's form, so the Rust differential's writer
     * (rust/lite-spec's, with the port) is held to one schema. A component typed {@code SourceInfo} is not written; a
     * {@code TypedFunction} is its FunctionView; {@code origin} components are labels. {@code facts}, the K line's
     * record, is the caller's ({@code TypedAnswers.schema}, from {@code //test-runner:typed_facts_line}: the test
     * runner's {@code testplan.ProgramFacts}; 2026-12-02, asked by name until then), fourth among the roots as before.
     */
    static String typed(Class<?> facts) throws Exception {
        List<Type> roots = new ArrayList<>();
        for (String n : List.of("com.legend.compiler.spec.typed.TypedSpec",
                "com.legend.compiler.element.type.ExprType", "com.legend.planner.QueryParameters$Declared")) {
            roots.add(Class.forName(n, false, FrontCodegen.class.getClassLoader()));
        }
        // the K line's record, the caller's: testplan.ProgramFacts, the test runner's since main's step 9, c013ece326
        // (planner.ProgramFacts until the merge of main at f9d7c7c530, 2026-12-02)
        roots.add(java.util.Objects.requireNonNull(facts, "the K line's record class"));
        roots.add(Class.forName("com.legend.frontoracle.ElementAnswers$FunctionView", false,
                FrontCodegen.class.getClassLoader()));
        return """
                # GENERATED by FrontCodegen's typed mode (core/src/test/java/com/legend/frontoracle/FrontCodegen.java) from
                # the typed records -- do not edit. The schema of TypedAnswers' canonical text: the record codec's form
                # (RecordCodec) with these rules (TypedAnswers' header):
                #   sharing  a TypedSpec met again in one line: {"@ref":"n<k>"}, its first visit leading with "@id":"n<k>"
                #   origins  Evaluation.origin, Evaluation.Site.origin, TypedUserCall.origin: "p:<place>" in the ask's own
                #            source tree, "v<k>" a source node outside it, "o<k>" a synthesized token (first met)
                #   callees  a compiler.element.TypedFunction is its frontoracle.ElementAnswers$FunctionView
                #   relations  a Type$RelationType equal to one met earlier in the line: {"@rel":"r<k>"}, its first visit
                #            leading with "@relid":"r<k>" (Java's record equality; k by first visit)
                #   maps and sets  sorted by key (Java's String order of the key's spelling)
                #   positions  a component typed com.legend.protocol.SourceInfo is not written
                #   no rule  compiler.spec.typed.TypedFrameRef and any class the schema leaves open: the run fails
                """ + RecordCodec.schema(roots);
    }

    // ------------------------------------------------------------------ literals

    private static String jsonLiteral(String s) {
        StringBuilder b = new StringBuilder();
        RecordCodec.string(b, s);
        return b.toString();
    }

    /** A Rust string literal of {@code s}. */
    private static String rustString(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** A Java string literal of {@code s}, which holds only printable ASCII (a JSON key: a component's name). */
    private static String javaString(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < 0x20 || s.charAt(i) > 0x7e) {
                throw new IllegalStateException("a key the generator does not spell in Java: " + s);
            }
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
