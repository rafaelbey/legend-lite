// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import java.net.URI;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

/** The Java compiler over generated source: what a person's build does with the files. */
final class Javac {

    private Javac() {
    }

    /** The annotations of libraries the tests' class path does not hold, each as its library declares it: its
     *  elements and where it may stand. */
    static final Map<String, String> STUBS = stubs();

    private static Map<String, String> stubs() {
        Map<String, String> out = new java.util.TreeMap<>();
        String both = "@java.lang.annotation.Target({java.lang.annotation.ElementType.METHOD,"
                + " java.lang.annotation.ElementType.FIELD, java.lang.annotation.ElementType.PARAMETER,"
                + " java.lang.annotation.ElementType.LOCAL_VARIABLE, java.lang.annotation.ElementType.TYPE_USE}) ";
        String use = "@java.lang.annotation.Target({java.lang.annotation.ElementType.TYPE_USE,"
                + " java.lang.annotation.ElementType.TYPE_PARAMETER}) ";
        String declared = "@java.lang.annotation.Target({java.lang.annotation.ElementType.METHOD,"
                + " java.lang.annotation.ElementType.FIELD, java.lang.annotation.ElementType.PARAMETER}) ";
        annotation(out, "org.jetbrains.annotations.Nullable", both, "");
        annotation(out, "org.jetbrains.annotations.NotNull", both, "");
        annotation(out, "jakarta.annotation.Nullable", declared, "");
        annotation(out, "jakarta.annotation.Nonnull", declared, "");
        annotation(out, "javax.annotation.Nullable", declared, "");
        annotation(out, "javax.annotation.Nonnull", declared, "");
        annotation(out, "org.checkerframework.checker.nullness.qual.Nullable", use, "");
        annotation(out, "org.jspecify.annotations.Nullable",
                "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) ", "");
        annotation(out, "org.jspecify.annotations.NullMarked", "@java.lang.annotation.Target({"
                + "java.lang.annotation.ElementType.PACKAGE,"
                + " java.lang.annotation.ElementType.TYPE, java.lang.annotation.ElementType.METHOD,"
                + " java.lang.annotation.ElementType.CONSTRUCTOR}) ", "");
        annotation(out, "my.MaybeNull", declared, "");
        annotation(out, "my.NeverNull", declared, "");
        for (String from : List.of("jakarta", "javax")) {
            annotation(out, from + ".validation.constraints.NotNull", declared, "");
            annotation(out, from + ".validation.constraints.Size", declared,
                    "int min() default 0; int max() default Integer.MAX_VALUE;");
            annotation(out, from + ".validation.Valid", both, "");
        }
        annotation(out, "com.google.gson.annotations.SerializedName", declared, "String value();");
        annotation(out, "jakarta.json.bind.annotation.JsonbProperty", declared, "String value() default \"\";");
        annotation(out, "jakarta.json.bind.annotation.JsonbTransient", declared, "");
        annotation(out, "jakarta.json.bind.annotation.JsonbCreator", "", "");
        annotation(out, "jakarta.annotation.Generated", "", "String[] value();");
        return out;
    }

    private static void annotation(Map<String, String> out, String name, String target, String elements) {
        int dot = name.lastIndexOf('.');
        out.put(name.replace('.', '/') + ".java", "package " + name.substring(0, dot) + ";\n" + target
                + "public @interface " + name.substring(dot + 1) + " { " + elements + " }\n");
    }

    /** {@code sources} compiled for {@code release} into {@code out}: the errors, none where it compiles. */
    static List<String> compile(Map<String, String> sources, int release, Path out) throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        List<JavaFileObject> units = new ArrayList<>();
        sources.forEach((path, text) -> units.add(new SimpleJavaFileObject(URI.create("string:///" + path),
                JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return text;
            }
        }));
        Files.createDirectories(out);
        DiagnosticCollector<JavaFileObject> found = new DiagnosticCollector<>();
        List<String> options = List.of("--release", String.valueOf(release), "-d", out.toString(), "-classpath",
                System.getProperty("java.class.path"), "-proc:none", "-nowarn", "-Xlint:-options", "-Xmaxerrs", "40");
        compiler.getTask(null, null, found, options, null, units).call();
        List<String> errors = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> d : found.getDiagnostics()) {
            if (d.getKind() == Diagnostic.Kind.ERROR) {
                errors.add((d.getSource() == null ? "" : d.getSource().getName()) + ":" + d.getLineNumber() + ": "
                        + d.getMessage(null));
            }
        }
        return errors;
    }

    static ClassLoader loader(Path classes) throws Exception {
        return new URLClassLoader(new java.net.URL[] {classes.toUri().toURL()}, Javac.class.getClassLoader());
    }
}
