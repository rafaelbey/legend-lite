// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;
import java.util.Objects;

/**
 * THE TOKEN ENTRIES' DIFFERENTIAL: {@link SpecParser} as the parser layer's shadow has it
 * ({@code src/main/java/com/legend/parser/SpecParser.java}), with its four entries over a caller's token stream
 * answered by MAIN'S JAVA ({@code JavaSpecParser}: main's SpecParser generated under that name,
 * {@code //core_rust:java_spec_parser}) while the Rust parser is asked the same call and the two are compared. Carried
 * by {@code //core_rust:parser_token_probe}, a value of the swap flag that puts this class ahead of the layer's:
 *
 * <pre>
 *   bazel test //... --keep_going --//core_rust:swap=//core_rust:parser_token_probe
 *   python3 core_rust/swap/token_probe_report.py /tmp/core_rust-token-probe
 * </pre>
 *
 * <p>Every JVM that makes a token-entry call (a test's, a build action's) writes, when it ends,
 * {@code counts-<pid>-<nanos>.tsv} into the probe's directory ({@code -Dcore_rust.token_probe.dir}, default
 * {@code /tmp/core_rust-token-probe}): per entry and first caller outside the layer, the calls, those where both
 * answer the same value, those where both raise the same error (class and message), and the rest; and, as they
 * happen, each of the rest into {@code diffs-<pid>-<nanos>.txt} with the text and both answers. The report script
 * sums them; a call where one side answers and the other does not, or both answer and the answers differ, is an
 * ANSWER difference (the port's stop condition), an error's class or words an error-only one, to be listed.
 * Under this value of the flag {@code //core_rust:overlay_wins_test} and {@code //tools/guards:compile_only_test}
 * are red (the first knows no layer of this name; the second meets the twin's generator): it is a measurement, not
 * a run of record.
 */
public final class SpecParser {

    private SpecParser() {
    }

    /** {@code source} as a single expression (one program line: an expression or a {@code let}) at
     *  {@code dialect}. */
    public static ValueSpecification parse(String source, GrammarLevel dialect) {
        return RustParsers.provider().spec(Objects.requireNonNull(source, "source"), dialect);
    }

    /** A lambda's text as upstream {@code grammarToJson/lambda} reads it, at the caller's level (the product's
     *  grammar, or legend-engine's where the edge parses its protocol: J21, 2026-11-17): text that is not a lambda
     *  becomes a parameterless one spanning all its tokens, as legend-engine wraps it. The level-less door is
     *  legend-engine's. */
    public static LambdaFunction parseLambda(String source) {
        return parseLambda(source, GrammarLevel.LEGEND_ENGINE);
    }

    /** {@link #parseLambda(String)} at {@code dialect} (main's J21 of the edge audit, 2026-11-17, merged 2026-11-30 at
     *  {@code 8d6bc27c5}): the product's door parses at legend-lite's one grammar. The Rust library's lambda door at that
     *  level ({@code lite_front::doors::lambda_at}; stage B's replay of the front, ruling 48's B2). */
    public static LambdaFunction parseLambda(String source, GrammarLevel dialect) {
        return RustParsers.provider().lambda(Objects.requireNonNull(source, "source"),
                Objects.requireNonNull(dialect, "dialect"));
    }

    /** {@link #lambdaJson(String, boolean)} at {@code dialect}: the product's door parses at legend-lite's one grammar
     *  (main's J21, 2026-11-17; merged 2026-11-30): main's form, {@link #parseLambda(String, GrammarLevel)} emitted,
     *  every span stripped without source information. */
    public static String lambdaJson(String source, boolean sourceInformation, GrammarLevel dialect) {
        String json = com.legend.protocol.ProtocolEmitter.emitLambda(parseLambda(source, dialect));
        return sourceInformation ? json : com.legend.protocol.SourceInformation.stripAll(json);
    }

    /**
     * Text to JSON for a lambda (the conversion legend-engine's {@code grammarToJson/lambda} makes, its
     * {@code returnSourceInformation} the second argument): {@link #parseLambda}, emitted, without any source
     * information when it is off -- every span, the named ones included, as the engine's parser then records none.
     *
     * <p>The Rust library's parser and emitter in one call (docs/rust-port/PHASE2.md §4 step 5), held to the Java
     * parser's and emitter's frozen answer on every lambda of the front oracle
     * ({@code //rust/lite-front:front_engine_differential_test}).
     */
    public static String lambdaJson(String source, boolean sourceInformation) {
        // without source information every span goes (main's J35, 2026-11-18, merged 2026-11-30: stripAll over the
        // answer with its spans; legend-engine's kept spans are the edge's, edge.EngineSpans)
        String json = RustParsers.provider().lambdaJson(Objects.requireNonNull(source, "source"), true);
        return sourceInformation ? json : com.legend.protocol.SourceInformation.stripAll(json);
    }

    /**
     * A multi-statement code block: a {@code ;}-separated sequence of statements, each one program line (an
     * expression or a {@code let}). The block's value is its last statement's; the parser returns the sequence
     * and decides nothing about it.
     */
    public static List<ValueSpecification> parseCodeBlock(String source, GrammarLevel dialect) {
        return RustParsers.provider().block(source, dialect);
    }

    // ── THE TOKEN ENTRIES, PROBED: Java's twin answers, Rust is asked too, and each call is counted by its first caller
    // outside the layer and compared.

    private static final String PROBE_DIR = System.getProperty("core_rust.token_probe.dir", "/tmp/core_rust-token-probe");
    private static final java.util.concurrent.ConcurrentHashMap<String, long[]> COUNTS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong JAVA_NS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong RUST_NS = new java.util.concurrent.atomic.AtomicLong();
    private static final String RUN = ProcessHandle.current().pid() + "-" + System.nanoTime();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            StringBuilder b = new StringBuilder();
            COUNTS.forEach((k, v) -> b.append(k).append('\t').append(v[0]).append('\t').append(v[1]).append('\t')
                    .append(v[2]).append('\t').append(v[3]).append('\n'));
            b.append("#ns\t").append(JAVA_NS.get()).append('\t').append(RUST_NS.get()).append('\n');
            b.append("#cmd\t").append(System.getProperty("sun.java.command", "?").replace('\n', ' ')).append('\n');
            b.append("#source\t").append(String.valueOf(SpecParser.class.getProtectionDomain().getCodeSource()
                    .getLocation())).append('\n');
            b.append("#target\t").append(String.valueOf(System.getenv("TEST_TARGET"))).append('\n');
            write("counts-" + RUN + ".tsv", b.toString(), false);
        }));
    }

    private static synchronized void write(String name, String text, boolean append) {
        try {
            java.nio.file.Path dir = java.nio.file.Path.of(PROBE_DIR);
            java.nio.file.Files.createDirectories(dir);
            if (append) {
                java.nio.file.Files.writeString(dir.resolve(name), text, java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.APPEND);
            } else {
                java.nio.file.Files.writeString(dir.resolve(name), text);
            }
        } catch (java.io.IOException e) {
            System.err.println("SHADOWS-PROBE cannot write " + name + ": " + e);
        }
    }

    private static String caller() {
        return StackWalker.getInstance().walk(frames -> frames.map(StackWalker.StackFrame::getClassName)
                .filter(c -> !c.startsWith("com.legend.parser.") && !c.startsWith("com.legend.lexer.")
                        || c.endsWith("Test") || c.contains("Test$"))
                .findFirst().orElse("?"));
    }

    private static String show(Object o) {
        if (o instanceof Throwable t) {
            return "THROW " + t.getClass().getName() + ": " + t.getMessage();
        }
        return "VALUE " + o;
    }

    @SuppressWarnings("unchecked")
    private static <T> T probed(String entry, com.legend.lexer.TokenStream tokens, String span, GrammarLevel dialect,
            java.util.function.Supplier<Object> twin) {
        Object j;
        long t0 = System.nanoTime();
        try {
            j = twin.get();
        } catch (Throwable t) {
            j = t;
        }
        long t1 = System.nanoTime();
        Object r;
        try {
            List<ValueSpecification> vs = RustParsers.provider().tokenEntry(entry, tokens, span, dialect);
            r = entry.equals("tokenSpec") ? vs.get(0) : vs;
        } catch (Throwable t) {
            r = t;
        }
        long t2 = System.nanoTime();
        JAVA_NS.addAndGet(t1 - t0);
        RUST_NS.addAndGet(t2 - t1);
        // 0 calls, 1 same value, 2 same error (class and message), 3 different
        long[] c = COUNTS.computeIfAbsent(entry + "\t" + caller(), k -> new long[4]);
        synchronized (c) {
            c[0]++;
            boolean jt = j instanceof Throwable;
            boolean rt = r instanceof Throwable;
            if (!jt && !rt && j.equals(r)) {
                c[1]++;
            } else if (jt && rt && j.getClass() == r.getClass()
                    && java.util.Objects.equals(((Throwable) j).getMessage(), ((Throwable) r).getMessage())) {
                c[2]++;
            } else {
                c[3]++;
                String kind = jt && rt ? "ERROR-DIFF" : jt != rt ? "ANSWER-VS-ERROR" : "ANSWER-DIFF";
                // a null stream is a call too (both sides raise; the words differ): written, not dereferenced
                int n = tokens == null ? 0 : tokens.count();
                String text = tokens == null ? "<null stream>"
                        : n == 0 ? "" : tokens.source().substring(tokens.start(0), tokens.end(n - 1));
                write("diffs-" + RUN + ".txt", kind + "\t" + entry + "\t" + dialect + "\t" + caller() + "\n  TEXT "
                        + text.replace("\n", "\\n") + "\n  JAVA " + show(j).replace("\n", "\\n") + "\n  RUST "
                        + show(r).replace("\n", "\\n") + "\n", true);
            }
        }
        if (j instanceof RuntimeException e) {
            throw e;
        }
        if (j instanceof Error e) {
            throw e;
        }
        return (T) j;
    }

    public static ValueSpecification parse(com.legend.lexer.TokenStream tokens, GrammarLevel dialect) {
        return probed("tokenSpec", tokens, "", dialect, () -> JavaSpecParser.parse(tokens, dialect));
    }

    /** A test's value (main's member at e1ec68ff6f). TEMPORARY (stage R, step R2; ended by R3): the Rust library has
     *  no token entry for it yet, so there is nothing to compare -- main's Java (the twin) answers, and the call is
     *  counted as made and NOT compared (the entry {@code tokenTestValue-UNPROBED}, all four counts but the first
     *  zero), so the report shows how many calls the missing entry would have answered. */
    public static ValueSpecification parseTestValue(com.legend.lexer.TokenStream tokens, GrammarLevel dialect) {
        long[] c = COUNTS.computeIfAbsent("tokenTestValue-UNPROBED\t" + caller(), k -> new long[4]);
        synchronized (c) {
            c[0]++;
        }
        return JavaSpecParser.parseTestValue(tokens, dialect);
    }

    public static List<ValueSpecification> parseCodeBlock(com.legend.lexer.TokenStream tokens, GrammarLevel dialect) {
        return probed("tokenBlock", tokens, "", dialect, () -> JavaSpecParser.parseCodeBlock(tokens, dialect));
    }

    public static List<ValueSpecification> parseCodeBlock(com.legend.lexer.TokenStream tokens, String spanSourceId,
            GrammarLevel dialect) {
        return probed("tokenBlock", tokens, spanSourceId, dialect,
                () -> JavaSpecParser.parseCodeBlock(tokens, spanSourceId, dialect));
    }

    public static List<ValueSpecification> parseInstanceData(com.legend.lexer.TokenStream tokens, String spanSourceId,
            GrammarLevel dialect) {
        return probed("tokenInstanceData", tokens, spanSourceId, dialect,
                () -> JavaSpecParser.parseInstanceData(tokens, spanSourceId, dialect));
    }
}
