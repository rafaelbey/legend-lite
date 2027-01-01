// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;
import java.util.Objects;

/**
 * THE EXPRESSION DOORS: Pure value specifications -- a query, a lambda, a code block -- read into the sealed
 * {@link ValueSpecification} records, at the {@link GrammarLevel} the caller names (there is no default). The Rust
 * library answers every door (docs/rust-port/PHASE2.md §4 step 3, the switch: {@code rust/lite-front}'s
 * {@code spec_parser.rs} over its lexer, through {@link RustParsers}), its error rethrown here as the class Java's
 * parser raised -- a {@link ParseException} with its line and column. The Java parser it ports was deleted on
 * 2026-11-06 (step 6b); its answers to the front oracle's every question are frozen in
 * {@code rust/oracles/front/}, which {@code //rust/lite-front:front_parser_differential_test} holds the library to.
 *
 * <p>Each door consumes its whole text: anything left after the one expression, or after the code block's last
 * statement, is refused, never truncated.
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

    // ── THE TOKEN ENTRIES ────────────────────────────────────────────────────────────────────────────────────────────
    // A call that carries main's TokenStream comes from inside the layer: main's ElementParser, MappingProtocolParser
    // and section grammars, which stay on the class path (spec's PreludeGenerator, the ide package and the layer's own
    // tests drive them) and hand an element's body over as a slice of the file's tokens. The Rust expression parser
    // reads those tokens as Java lexed them -- their types and offsets, over the stream's whole source
    // (RustParsers.tokenEntry; lite_front::probes::token_entry) -- so no Java of SpecParser's answers under the swap.
    // A stream is a window: an error past its last token is placed at that token's end, as main's cursor places it.
    // THE LISTED DIFFERENCES, each crash-to-error (rust/lite-front/PARITY.md, "The token entries"): a text main's
    // entries answer with a raw JDK exception (an impossible date with a zone: java.time.DateTimeException; rows 6, 8,
    // 9, 83, 84, 86: NumberFormatException, IllegalArgumentException, index exceptions) is the placed ParseException
    // parse(String) gives under the swap.

    public static ValueSpecification parse(com.legend.lexer.TokenStream tokens, GrammarLevel dialect) {
        return RustParsers.provider().tokenEntry("tokenSpec", Objects.requireNonNull(tokens, "tokens"), "", dialect)
                .get(0);
    }

    /**
     * A test's value, the whole of {@code tokens} (main's member at e1ec68ff6f, {@code SpecParser.java:312-394}: the
     * grammar's {@code primitiveValue}; called by main's {@code ElementParser:1785, :1835} and
     * {@code ServiceSectionGrammar:259, :262, :631, :779}, which the product reaches under the swap).
     *
     * <p><b>TEMPORARY (stage R, step R2; ended by the replay, R3):</b> the Rust library has no fifth token entry yet,
     * so the member exists (ruling 65: main links against it; without it the call is a {@code NoSuchMethodError}) and
     * refuses, loudly, in words that name what is missing -- never an answer of another entry's, which would be main's
     * answer only where the value is no {@code primitiveValue}.
     */
    public static ValueSpecification parseTestValue(com.legend.lexer.TokenStream tokens, GrammarLevel dialect) {
        Objects.requireNonNull(tokens, "tokens");
        throw new IllegalStateException("SpecParser.parseTestValue is not replayed yet (stage R, R3): the Rust parser"
                + " has no token entry for a test's value (main's SpecParser.java:312-394, primitiveValue), so a"
                + " function test's or a service test's parameter value cannot be read under"
                + " --//core_rust:swap=//core_rust:parser; main's Java answers it with the flag unset");
    }

    public static List<ValueSpecification> parseCodeBlock(com.legend.lexer.TokenStream tokens, GrammarLevel dialect) {
        return parseCodeBlock(tokens, "", dialect);
    }

    public static List<ValueSpecification> parseCodeBlock(com.legend.lexer.TokenStream tokens, String spanSourceId,
            GrammarLevel dialect) {
        return RustParsers.provider().tokenEntry("tokenBlock", Objects.requireNonNull(tokens, "tokens"), spanSourceId,
                dialect);
    }

    public static List<ValueSpecification> parseInstanceData(com.legend.lexer.TokenStream tokens, String spanSourceId,
            GrammarLevel dialect) {
        return RustParsers.provider().tokenEntry("tokenInstanceData", Objects.requireNonNull(tokens, "tokens"),
                spanSourceId, dialect);
    }
}
