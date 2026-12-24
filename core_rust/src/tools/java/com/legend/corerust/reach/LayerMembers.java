// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.reach;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.InnerClassesAttribute;
import java.lang.reflect.AccessFlag;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * THE PUBLIC SURFACE OF A LAYER, READ FROM JARS (the Rust port's gates, bar item 5: stage G's step G5 for the parser,
 * stage S's step S2 for SQL generation): every class of the {@link ReachLayer}'s packages ({@code com.legend.parser.**}
 * and {@code com.legend.lexer.**}; {@code com.legend.sql.dialect}) in the jars named, and for each PUBLIC one (itself
 * and every class it is nested in) its public constructors, methods and fields, compiler-made ones (synthetic, bridge)
 * left out. Read from class FILES -- under a layer's swap a class loaded by one of these names is the overlay's
 * shadow, never main's.
 *
 * <pre>
 *   java -cp reach_agent_deploy.jar com.legend.corerust.reach.LayerMembers [parser|sql] [bodies] JAR...
 * </pre>
 * prints {@link Member#line} for each, sorted: what {@code core_rust/swap/parser/PARSER_ENTRY_POINTS.tsv} and
 * {@code core_rust/swap/sql/SQL_ENTRY_POINTS.tsv} name, row for row (//core_rust:parser_entry_points_test,
 * :sql_entry_points_test). The layer is the parser when none is named. With {@code bodies}, instead: one line per
 * method that has code, of every class of the layer in the jars ({@link #bodies}) -- what a member's body is made of,
 * for the tables' writer.
 */
public final class LayerMembers {

    /** A class ({@code kind} {@code class} when public, {@code internal} when not; {@code name} and
     *  {@code descriptor} {@code -}) or a public member of a public class ({@code constructor}, {@code method},
     *  {@code field}). */
    public record Member(String className, String kind, String name, String descriptor, boolean isStatic) {

        /** {@code class#name+descriptor}: a row's key. */
        public String key() {
            return className + "#" + name + descriptor;
        }

        public String line() {
            return String.join("\t", className, kind, name, descriptor, isStatic ? "static" : "-");
        }
    }

    private LayerMembers() {
    }

    public static void main(String[] args) {
        ReachLayer layer = ReachLayer.PARSER;
        boolean bodies = false;
        List<Path> jars = new ArrayList<>();
        for (String a : args) {
            if (a.equals("parser") || a.equals("sql")) {
                layer = ReachLayer.named(a);
            } else if (a.equals("bodies")) {
                bodies = true;
            } else {
                jars.add(Path.of(a));
            }
        }
        StringBuilder out = new StringBuilder();
        if (bodies) {
            for (String line : bodies(layer, jars)) {
                out.append(line).append('\n');
            }
        } else {
            for (Member m : of(layer, jars)) {
                out.append(m.line()).append('\n');
            }
        }
        System.out.print(out);
    }

    /** The classes of the layer in the jars, by internal name. A class two jars hold is read from the first. */
    private static Map<String, ClassModel> classes(ReachLayer layer, List<Path> jars) {
        Map<String, ClassModel> classes = new TreeMap<>();
        for (Path jar : jars) {
            try (JarFile file = new JarFile(jar.toFile())) {
                for (Enumeration<JarEntry> entries = file.entries(); entries.hasMoreElements();) {
                    JarEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (!name.endsWith(".class") || !layer.holds(name)
                            || name.endsWith("/package-info.class")) {
                        continue;
                    }
                    try (InputStream in = file.getInputStream(entry)) {
                        ClassModel model = ClassFile.of().parse(in.readAllBytes());
                        classes.putIfAbsent(model.thisClass().asInternalName(), model);
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return classes;
    }

    /**
     * WHAT EACH METHOD'S BODY IS MADE OF: for every method with code of every class of the layer in the jars, a line
     * {@code class TAB name TAB descriptor TAB instructions TAB calls}: the count of its instructions, and the methods
     * it invokes, fields it reads or writes and classes it makes of first-party classes ({@code com.legend.**}, its
     * own included), as {@code Owner.member} (binary owner names, sorted, space-separated; {@code -} when none). A method with no
     * code (abstract) has no line. Compiler-made methods are included (a lambda's body is its own line). Each class
     * has a line of its own first, {@code class TAB <class> TAB - TAB 0 TAB superclass}.
     */
    public static List<String> bodies(ReachLayer layer, List<Path> jars) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, ClassModel> e : classes(layer, jars).entrySet()) {
            String self = e.getKey();
            // the class itself: what it extends
            out.add(String.join("\t", self.replace('/', '.'), "<class>", "-", "0", e.getValue().superclass()
                    .map(c -> c.asInternalName().replace('/', '.')).orElse("-")));
            for (MethodModel method : e.getValue().methods()) {
                if (method.code().isEmpty()) {
                    continue;
                }
                int[] count = {0};
                java.util.Set<String> calls = new java.util.TreeSet<>();
                method.code().get().forEach(element -> {
                    if (element instanceof java.lang.classfile.Instruction) {
                        count[0]++;
                    }
                    String owner = null;
                    String member = null;
                    if (element instanceof java.lang.classfile.instruction.InvokeInstruction invoke) {
                        owner = invoke.owner().asInternalName();
                        member = invoke.name().stringValue();
                    } else if (element instanceof java.lang.classfile.instruction.FieldInstruction field) {
                        owner = field.owner().asInternalName();
                        member = field.name().stringValue();
                    } else if (element instanceof java.lang.classfile.instruction.NewObjectInstruction made) {
                        owner = made.className().asInternalName();
                        member = "new";
                    }
                    if (owner != null && owner.startsWith("com/legend/")) {
                        calls.add(owner.replace('/', '.') + "." + member);
                    }
                });
                out.add(String.join("\t", self.replace('/', '.'), method.methodName().stringValue(),
                        method.methodType().stringValue(), Integer.toString(count[0]),
                        calls.isEmpty() ? "-" : String.join(" ", calls)));
            }
        }
        return out;
    }

    /** Sorted by class, then kind, name and descriptor. A class two jars hold is read from the first. */
    public static List<Member> of(ReachLayer layer, List<Path> jars) {
        Map<String, ClassModel> classes = classes(layer, jars);
        Map<String, Member> out = new TreeMap<>();
        for (Map.Entry<String, ClassModel> e : classes.entrySet()) {
            String className = e.getKey().replace('/', '.');
            ClassModel model = e.getValue();
            boolean isPublic = isPublic(e.getKey(), classes);
            Member self = new Member(className, isPublic ? "class" : "internal", "-", "-", false);
            out.put(self.className() + "\t0", self);
            if (!isPublic) {
                continue;
            }
            for (MethodModel method : model.methods()) {
                if (method.flags().has(AccessFlag.PUBLIC) && !method.flags().has(AccessFlag.SYNTHETIC)
                        && !method.flags().has(AccessFlag.BRIDGE) && !method.methodName().equalsString("<clinit>")) {
                    boolean constructor = method.methodName().equalsString("<init>");
                    Member m = new Member(className, constructor ? "constructor" : "method",
                            method.methodName().stringValue(), method.methodType().stringValue(),
                            method.flags().has(AccessFlag.STATIC));
                    out.put(className + "\t" + (constructor ? 1 : 3) + m.name() + m.descriptor(), m);
                }
            }
            for (FieldModel field : model.fields()) {
                if (field.flags().has(AccessFlag.PUBLIC) && !field.flags().has(AccessFlag.SYNTHETIC)) {
                    Member m = new Member(className, "field", field.fieldName().stringValue(),
                            field.fieldType().stringValue(), field.flags().has(AccessFlag.STATIC));
                    out.put(className + "\t2" + m.name() + m.descriptor(), m);
                }
            }
        }
        return List.copyOf(out.values());
    }

    /** Public as source sees it: the class's own flag (a nested class's is its InnerClasses entry: its file's flag
     *  says public for protected too) and every class it is nested in. */
    private static boolean isPublic(String internalName, Map<String, ClassModel> classes) {
        ClassModel model = classes.get(internalName);
        if (model == null) {
            return false;
        }
        Optional<InnerClassesAttribute> inner = model.findAttribute(java.lang.classfile.Attributes.innerClasses());
        if (inner.isPresent()) {
            for (InnerClassInfo info : inner.get().classes()) {
                if (info.innerClass().asInternalName().equals(internalName)) {
                    if (!info.has(AccessFlag.PUBLIC)) {
                        return false;
                    }
                    // a local or anonymous class has no outer class entry and is never public
                    return info.outerClass().isPresent()
                            && isPublic(info.outerClass().get().asInternalName(), classes);
                }
            }
        }
        return model.flags().has(AccessFlag.PUBLIC);
    }
}
