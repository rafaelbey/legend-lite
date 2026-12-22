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
 * THE PUBLIC SURFACE OF A PARSER LAYER, READ FROM JARS (the Rust port's stage G, step G5, bar item 5): every class of
 * {@code com.legend.parser.**} and {@code com.legend.lexer.**} in the jars named, and for each PUBLIC one (itself and
 * every class it is nested in) its public constructors, methods and fields, compiler-made ones (synthetic, bridge)
 * left out. Read from class FILES -- under the parser's swap a class loaded by one of these names is the overlay's
 * shadow, never main's.
 *
 * <pre>
 *   java -cp reach_agent_deploy.jar com.legend.corerust.reach.LayerMembers core/libparser.jar core/liblexer.jar
 * </pre>
 * prints {@link Member#line} for each, sorted: what {@code docs/rust-port/PARSER_ENTRY_POINTS.tsv} names, row for row
 * (//core_rust:parser_entry_points_test).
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
        List<Path> jars = new ArrayList<>();
        for (String a : args) {
            jars.add(Path.of(a));
        }
        StringBuilder out = new StringBuilder();
        for (Member m : of(jars)) {
            out.append(m.line()).append('\n');
        }
        System.out.print(out);
    }

    /** Sorted by class, then kind, name and descriptor. A class two jars hold is read from the first. */
    public static List<Member> of(List<Path> jars) {
        Map<String, ClassModel> classes = new TreeMap<>();
        for (Path jar : jars) {
            try (JarFile file = new JarFile(jar.toFile())) {
                for (Enumeration<JarEntry> entries = file.entries(); entries.hasMoreElements();) {
                    JarEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (!name.endsWith(".class") || !ReachLog.inLayerPackages(name)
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
