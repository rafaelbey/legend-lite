package com.legend.compiler.spec;

import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.edition.Edition;
import com.legend.model.FunctionDefinition;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * RECORD (docs/records/mapping-compile-2026-12-25): what one build of the compiler answers, as files another build's
 * are compared with ({@code compare.sh}). {@code Fingerprint <out folder> <model>...}: for each model
 * {@code typed-<model>.txt}, a digest of each generated function's typed body, and {@code failures-<model>.txt},
 * every failure at every edition; then the probes' answers. Built by {@code compare.sh} alone, never by the
 * repository's build.
 */
public final class Fingerprint {

    private Fingerprint() {
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        for (int i = 1; i < args.length; i++) {
            String name = Path.of(args[i]).getFileName().toString().replace(".pure", "");
            String text = Files.readString(Path.of(args[i]));
            typed(text, out.resolve("typed-" + name + ".txt"));
            failures(text, out.resolve("failures-" + name + ".txt"));
        }
        printed(out.resolve("probe-relational-sets.txt"), RelationalSetProbe::answers);
        printed(out.resolve("probe-relation-sets.txt"), RelationSetProbe::answers);
        printed(out.resolve("probe-routes.txt"), RouteProbe::answers);
        printed(out.resolve("probe-associations.txt"), AssociationProbe::answers);
    }

    private static void printed(Path file, java.util.function.Consumer<PrintStream> answers) throws Exception {
        try (PrintStream to = new PrintStream(Files.newOutputStream(file), false, StandardCharsets.UTF_8)) {
            answers.accept(to);
        }
    }

    /** Every generated function of {@code text}, typed: its name and a digest of its typed body, one a line. */
    private static void typed(String text, Path file) throws Exception {
        Files.writeString(file, typed(com.legend.Compiler.compileModel(text), ""));
    }

    private static StringBuilder typed(com.legend.compiler.element.ModelContext model, String of) throws Exception {
        List<String> names = new ArrayList<>(model.functionFqns());
        names.removeIf(name -> !name.startsWith(of));
        Collections.sort(names);
        StringBuilder all = new StringBuilder();
        for (String name : names) {
            int at = 0;
            for (TypedFunction fn : model.findFunction(name)) {
                if (fn.definition() instanceof FunctionDefinition d && d.synthesizedFrom() != null) {
                    // a compiler of its own: a function already typed for another is not read back
                    all.append(name).append('#').append(at++).append('\t')
                            .append(digest(body(new SpecCompiler(model), fn))).append('\n');
                }
            }
        }
        return all;
    }

    /** What a build that keeps going past an element's failure writes of {@code text}: each element it walls, what
     *  each of {@code mappings} says of itself (its bindings and its facts, what it withholds and why among them),
     *  and each generated function's typed body, of the elements whose names start with {@code of}. */
    static void functions(String text, String of, List<String> mappings, PrintStream to) {
        try {
            com.legend.Compiler.BuiltModule built =
                    com.legend.Compiler.buildModule(com.legend.Compiler.parseModel(text));
            built.walls().forEach((element, why) -> to.println("  walled " + element + ": " + why));
            for (String mapping : mappings) {
                var written = built.context().findMapping(mapping);
                if (written.isPresent()) {
                    Shown shown = new Shown();
                    shown.show(written.get());
                    to.println("  " + mapping + " " + shown.text.toString().replace('\n', ' '));
                }
            }
            typed(built.context(), of).toString().lines().forEach(line -> to.println("  " + line));
        } catch (Exception | StackOverflowError e) {
            to.println("  tolerant: " + said(e));
        }
    }

    private static String body(SpecCompiler compiler, TypedFunction fn) {
        try {
            Shown shown = new Shown();
            shown.show(compiler.compile(fn).body());
            return shown.text.toString();
        } catch (RuntimeException | StackOverflowError e) {
            return "RAISED " + said(e);
        }
    }

    /** A typed body's length and digest; one that raised as it reads. */
    private static String digest(String text) throws Exception {
        if (text.startsWith("RAISED ")) {
            return text;
        }
        byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        return text.length() + ":" + HexFormat.of().formatHex(d, 0, 8);
    }

    private static void failures(String text, Path file) throws Exception {
        StringBuilder all = new StringBuilder();
        for (Edition edition : Edition.values()) {
            List<RuntimeException> found = com.legend.Compiler.compileFailures(text, edition);
            all.append(edition).append(": ").append(found.size()).append(" failures\n");
            for (RuntimeException e : found) {
                all.append("  ").append(said(e)).append('\n');
            }
        }
        Files.writeString(file, all);
    }

    static String said(Throwable e) {
        return e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).replace('\n', ' ');
    }

    /** What {@code text} answers when it is checked at every edition and when it is built strictly. */
    static void answer(String text, PrintStream to) {
        for (Edition edition : Edition.values()) {
            try {
                List<RuntimeException> found = com.legend.Compiler.compileFailures(text, edition);
                to.println("  " + edition + ": " + found.size() + " failures");
                found.forEach(e -> to.println("    " + said(e)));
            } catch (RuntimeException | StackOverflowError e) {
                to.println("  " + edition + ": THREW " + said(e));
            }
        }
        try {
            com.legend.Compiler.compileModel(text);
            to.println("  strict: ok");
        } catch (RuntimeException | StackOverflowError e) {
            to.println("  strict: " + said(e));
        }
    }

    /** A typed body as text: every component of every record, an identity by the order it is met in. */
    private static final class Shown {
        private final IdentityHashMap<Object, Integer> ids = new IdentityHashMap<>();
        private final StringBuilder text = new StringBuilder();

        private void id(Object o) {
            text.append("id#").append(ids.computeIfAbsent(o, k -> ids.size()));
        }

        private void show(Object o) {
            switch (o) {
                case null -> text.append("null");
                case String s -> text.append('\'').append(s).append('\'');
                case Optional<?> held -> {
                    text.append(held.isPresent() ? "Some(" : "None");
                    if (held.isPresent()) {
                        show(held.get());
                        text.append(')');
                    }
                }
                case List<?> list -> {
                    text.append('[');
                    list.forEach(x -> {
                        show(x);
                        text.append(", ");
                    });
                    text.append(']');
                }
                case TypedFunction f -> text.append("fn:").append(f.qualifiedName()).append('/')
                        .append(f.parameters().size());
                case Type t -> text.append("T:").append(t.typeName());
                case Map<?, ?> map -> {
                    text.append('{');
                    map.forEach((k, v) -> {
                        text.append(k).append('=');
                        show(v);
                        text.append(", ");
                    });
                    text.append('}');
                }
                case Record r -> record(r);
                case Enum<?> e -> text.append(e);
                case Number n -> text.append(n);
                case Boolean b -> text.append(b);
                default -> {
                    if (o.getClass() == Object.class) {
                        id(o);
                    } else {
                        String said = String.valueOf(o);
                        text.append(o.getClass().getSimpleName()).append(':').append(said.contains("@") ? "?" : said);
                    }
                }
            }
        }

        private void record(Record r) {
            text.append(r.getClass().getSimpleName()).append('(');
            for (var component : r.getClass().getRecordComponents()) {
                try {
                    component.getAccessor().setAccessible(true);
                    text.append(component.getName()).append('=');
                    Object value = component.getAccessor().invoke(r);
                    if (component.getName().equals("origin") && value != null) {
                        id(value);
                    } else {
                        show(value);
                    }
                    text.append(", ");
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
            text.append(')');
        }
    }
}
