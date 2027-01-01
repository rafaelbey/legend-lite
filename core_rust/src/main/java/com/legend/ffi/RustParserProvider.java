// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.json.Json;
import com.legend.parser.GrammarLevel;
import com.legend.parser.ParseException;
import com.legend.parser.RustParsers;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;
import java.util.List;

/**
 * The parser's doors over the Rust library ({@code lite_front}; docs/rust-port/PHASE2.md §3): the door, the dialect
 * and the text crossing as a JSON string (every surrogate a {@code \\uXXXX} escape, so a lone one survives the UTF-8
 * C string); the answer {@code A} and the records in the lossless codec, read by {@link FrontReader}, or {@code E} and
 * the error Java's parser raises, rethrown as its class with its message, a {@link ParseException} with its line and
 * column. The engine-JSON doors ({@code lite_front_engine}, step 5) answer legend-engine's JSON itself, which the Rust
 * emitter writes. Found by {@code com.legend.parser.RustParsers.provider()} through this library's META-INF/services.
 */
public final class RustParserProvider implements RustParsers {

    @Override
    public ValueSpecification spec(String text, GrammarLevel dialect) {
        return FrontReader.spec(answered("spec", dialect, text), ANSWER_START);
    }

    @Override
    public LambdaFunction lambda(String text, GrammarLevel dialect) {
        return FrontReader.lambda(answered("lambda", dialect, text), ANSWER_START);
    }

    @Override
    public List<ValueSpecification> block(String text, GrammarLevel dialect) {
        return FrontReader.block(answered("block", dialect, text), ANSWER_START);
    }

    @Override
    public @com.legend.base.Nullable String document(String text, boolean sourceInformation, List<Overlay> overlays) {
        return engine("document", sourceInformation, grammars(overlays), text);
    }

    @Override
    public String lambdaJson(String text, boolean sourceInformation) {
        return java.util.Objects.requireNonNull(engine("lambdaJson", sourceInformation, "[]", text),
                "lite_front_engine answered the overlay path at the lambda door");
    }

    /**
     * An engine-JSON door's answer ({@code lite_front_engine}): the JSON -- as UTF-8 text, or, when it holds a lone
     * surrogate, as a JSON string literal read back here -- or the error thrown, or {@code null} for the overlay path.
     */
    private static @com.legend.base.Nullable String engine(String door, boolean sourceInformation, String overlays,
            String text) {
        String answer = Lite.shared().frontEngine(door, sourceInformation, overlays, jsonString(text));
        if (answer.startsWith("A\n")) {
            return answer.substring(2);
        }
        if (answer.startsWith("U\n")) {
            return ((Json.Str) Json.parse(answer.substring(2))).value();
        }
        if (answer.startsWith("E\n")) {
            throw raised((Json.Obj) Json.parse(answer.substring(2)));
        }
        if (answer.equals("O\n")) {
            return null;
        }
        throw new IllegalStateException("lite_front_engine answered neither A, U, E nor O: "
                + answer.substring(0, Math.min(80, answer.length())));
    }

    /** The registered overlay grammars as the Rust library takes them: {@code [["Toy",false],...]}. */
    private static String grammars(List<Overlay> overlays) {
        StringBuilder grammars = new StringBuilder("[");
        for (Overlay o : overlays) {
            if (grammars.length() > 1) {
                grammars.append(',');
            }
            grammars.append('[').append(jsonString(o.name())).append(',').append(o.lexable()).append(']');
        }
        return grammars.append(']').toString();
    }

    @Override
    public ModelAnswer model(String text, GrammarLevel dialect, List<Overlay> overlays) {
        String answer = Lite.shared().frontModel(dialect.name(), grammars(overlays), jsonString(text));
        // A\n<sections>\n<records> or E\n<sections>\n<error>: the sections' JSON is one line
        int lineEnd = answer.indexOf('\n', 2);
        if (!(answer.startsWith("A\n") || answer.startsWith("E\n")) || lineEnd < 0) {
            throw new IllegalStateException("lite_front_model answered neither A nor E: "
                    + answer.substring(0, Math.min(80, answer.length())));
        }
        List<OverlaySection> sections = new java.util.ArrayList<>();
        for (Json.Node s : ((Json.Arr) Json.parse(answer.substring(2, lineEnd))).items()) {
            List<Json.Node> f = ((Json.Arr) s).items();
            sections.add(new OverlaySection(((Json.Str) f.get(0)).value(), integer(f.get(1)), integer(f.get(2)),
                    integer(f.get(3)), integer(f.get(4)), integer(f.get(5))));
        }
        return answer.charAt(0) == 'A'
                ? new ModelAnswer(FrontReader.pmcd(answer, lineEnd + 1, text), null, List.copyOf(sections))
                : new ModelAnswer(null, raised((Json.Obj) Json.parse(answer.substring(lineEnd + 1))),
                        List.copyOf(sections));
    }

    private static int integer(Json.Node n) {
        return Math.toIntExact(((Json.Num) n).longValue());
    }

    // the parity harness's probes (docs/rust-port/PHASE2.md §4 step 6a): lite_front's doors of the same names
    // (rust/lite-front/src/probes.rs), their answer JSON read here

    @Override
    public List<SectionHeader> sectionHeaders(String text, GrammarLevel dialect) {
        // the lexer's headers do not depend on the dialect: the door is passed one, and does not read it
        List<SectionHeader> out = new java.util.ArrayList<>();
        for (Json.Node h : ((Json.Arr) Json.parse(call("sectionHeaders", dialect, text))).items()) {
            List<Json.Node> f = ((Json.Arr) h).items();
            out.add(new SectionHeader(((Json.Str) f.get(0)).value(), integer(f.get(1))));
        }
        return List.copyOf(out);
    }

    @Override
    public int elementSites(String text, GrammarLevel dialect) {
        return Integer.parseInt(call("elementSites", dialect, text));
    }

    @Override
    public List<DatabaseSite> databaseSites(String text, GrammarLevel dialect) {
        List<DatabaseSite> out = new java.util.ArrayList<>();
        for (Json.Node d : ((Json.Arr) Json.parse(call("databaseSites", dialect, text))).items()) {
            List<Json.Node> f = ((Json.Arr) d).items();
            out.add(new DatabaseSite(((Json.Str) f.get(0)).value(), ((Json.Str) f.get(1)).value()));
        }
        return List.copyOf(out);
    }

    @Override
    public List<String> knownSections(GrammarLevel dialect) {
        // the sections are the parser's, whatever the dialect and the text: the door is passed both, and reads neither
        List<String> out = new java.util.ArrayList<>();
        for (Json.Node s : ((Json.Arr) Json.parse(call("knownSections", dialect, ""))).items()) {
            out.add(((Json.Str) s).value());
        }
        return List.copyOf(out);
    }

    @Override
    public List<DeclarationExtent> declarationExtents(String text, GrammarLevel dialect) {
        List<DeclarationExtent> out = new java.util.ArrayList<>();
        for (Json.Node d : ((Json.Arr) Json.parse(call("declarationExtents", dialect, text))).items()) {
            List<Json.Node> f = ((Json.Arr) d).items();
            out.add(new DeclarationExtent(((Json.Str) f.get(0)).value(), integer(f.get(1)), integer(f.get(2))));
        }
        return List.copyOf(out);
    }

    // what main's callers ask of the shadows beyond the doors (stage G, step G5): lite_front's doors `sections`,
    // `builtInSections`, `tokenTypes` and the three token entries

    @Override
    public ModelSections sections(String text, GrammarLevel dialect) {
        // A\n<[[path or null, ...], ...]>\n<records>
        String answer = answered("sections", dialect, text);
        int lineEnd = answer.indexOf('\n', ANSWER_START);
        if (lineEnd < 0) {
            throw new IllegalStateException("lite_front's sections door answered no records");
        }
        List<List<String>> paths = new java.util.ArrayList<>();
        for (Json.Node section : ((Json.Arr) Json.parse(answer.substring(ANSWER_START, lineEnd))).items()) {
            List<String> of = new java.util.ArrayList<>();
            for (Json.Node path : ((Json.Arr) section).items()) {
                of.add(path instanceof Json.Str s ? s.value() : null);
            }
            paths.add(java.util.Collections.unmodifiableList(of));
        }
        return new ModelSections(FrontReader.pmcd(answer, lineEnd + 1, text), List.copyOf(paths));
    }

    @Override
    public List<BuiltInSection> builtInSections() {
        // the sections are the parser's, whatever the dialect and the text: the door is passed both, and reads neither
        List<BuiltInSection> out = new java.util.ArrayList<>();
        for (Json.Node s : ((Json.Arr) Json.parse(call("builtInSections", GrammarLevel.LEGEND_ENGINE, ""))).items()) {
            List<Json.Node> f = ((Json.Arr) s).items();
            out.add(new BuiltInSection(((Json.Str) f.get(0)).value(), ((Json.Bool) f.get(1)).value()));
        }
        return List.copyOf(out);
    }

    /** Java's token types are the Rust lexer's, ordinal for ordinal: held once, before the first ordinal is packed. */
    private static final class TokenTypes {
        private TokenTypes() {
        }

        static final boolean SAME = same();

        private static boolean same() {
            List<String> rust = new java.util.ArrayList<>();
            for (Json.Node n : ((Json.Arr) Json.parse(call("tokenTypes", GrammarLevel.LEGEND_ENGINE, ""))).items()) {
                rust.add(((Json.Str) n).value());
            }
            List<String> mains = java.util.Arrays.stream(com.legend.lexer.TokenType.values()).map(Enum::name).toList();
            if (!rust.equals(mains)) {
                throw new IllegalStateException("main's TokenType and the Rust lexer's differ (regenerate the Rust"
                        + " lexer's table): Java " + mains + ", Rust " + rust);
            }
            return true;
        }
    }

    @Override
    public List<ValueSpecification> tokenEntry(String entry, com.legend.lexer.TokenStream tokens, String spanSourceId,
            GrammarLevel dialect) {
        if (!TokenTypes.SAME) {
            throw new IllegalStateException("unreachable");
        }
        // the stream, packed (lite_front::probes::unpack_tokens): a header line of decimals -- the count, the span
        // source id's length, the stream's line shift, each token's type ordinal, start and end -- then the span
        // source id and the whole source.
        // The line shift (main at e1ec68ff6f, TokenStream.lexRange(from, to, linesUp): every position reported that
        // many lines above its place -- an aggregate's lambda, MappingProtocolParser.parseAggLambda) is a private
        // field of main's stream; lineOf(0) is the source's first line less the shift, so 1 - lineOf(0) is the shift.
        int n = tokens.count();
        String source = tokens.source();
        int linesUp = 1 - tokens.lineOf(0);
        StringBuilder packed = new StringBuilder(source.length() + spanSourceId.length() + 24 + 12 * n);
        packed.append(n).append(' ').append(spanSourceId.length()).append(' ').append(linesUp);
        for (int i = 0; i < n; i++) {
            packed.append(' ').append(tokens.type(i).ordinal()).append(' ').append(tokens.start(i)).append(' ')
                    .append(tokens.end(i));
        }
        packed.append('\n').append(spanSourceId).append(source);
        return FrontReader.block(answered(entry, dialect, packed.toString()), ANSWER_START);
    }

    /** A probe's answer: its JSON text, or the error thrown. */
    private static String call(String door, GrammarLevel dialect, String text) {
        return answered(door, dialect, text).substring(ANSWER_START);
    }

    /** Where the answer proper starts, past its {@code A\n}. */
    private static final int ANSWER_START = 2;

    /** One door's answer, whole (a records door reads it from {@link #ANSWER_START} where it lies), or the error
     *  thrown. */
    private static String answered(String door, GrammarLevel dialect, String text) {
        String answer = Lite.shared().front(door, dialect.name(), jsonString(text));
        if (answer.startsWith("A\n")) {
            return answer;
        }
        if (answer.startsWith("E\n")) {
            throw raised((Json.Obj) Json.parse(answer.substring(2)));
        }
        throw new IllegalStateException("lite_front answered neither A nor E: "
                + answer.substring(0, Math.min(80, answer.length())));
    }

    /**
     * The error Java's parser raises, as the Rust library names it: its class, with its message -- a
     * {@link ParseException} with the errors the model door read after it ({@code rest}, the user's ruling 23 of
     * 2026-11-11), each one a ParseException of its own. An error the library raised as a catalog kind carries its
     * record ({@link #recorded}).
     */
    static RuntimeException raised(Json.Obj e) {
        String cls = ((Json.Str) e.get("class")).value();
        String message = e.get("message") instanceof Json.Str s ? s.value() : null;
        // the tap on the placed refusals (ruling 73): a parser refusal crosses here, as the class the library names
        LiteSwapTrace.seen(cls, message);
        if (e.has("code")) {
            return recorded(cls, e, message);
        }
        return switch (cls) {
            // the parser writes every ParseException's message: one without is not the parser's answer
            case "com.legend.parser.ParseException" -> withFurther(new ParseException(
                    java.util.Objects.requireNonNull(message, "the Rust parser raised a ParseException with no message"),
                    (int) ((Json.Num) e.get("line")).longValue(), (int) ((Json.Num) e.get("column")).longValue()), e);
            // a refusal IN FLIGHT (lite_front::doors::JavaError's REFUSED) -- what Java's parser answers with a raw
            // JDK exception. NO DOOR ANSWERS ONE: every door places it as the ParseException it is, the token entries
            // too since the coordinator's call 3 on the parser gate (2026-12-21; PARITY row 3). Should one cross, it
            // is no ParseException (main's callers recover from that class): its place and words, as an
            // IllegalArgumentException
            case "lite.front.Refused", "lite.front.RefusedAtSection" -> new IllegalArgumentException(
                    e.getOr("line", null) instanceof Json.Num line && line.longValue() > 0
                            && !cls.equals("lite.front.RefusedAtSection")
                            ? "[" + line.longValue() + ":" + ((Json.Num) e.get("column")).longValue() + "] " + message
                            : message);
            case "java.lang.IllegalStateException" -> new IllegalStateException(message);
            case "java.lang.IllegalArgumentException" -> new IllegalArgumentException(message);
            case "java.lang.UnsupportedOperationException" -> new UnsupportedOperationException(message);
            case "java.lang.IndexOutOfBoundsException" -> new IndexOutOfBoundsException(message);
            case "java.lang.StringIndexOutOfBoundsException" -> new StringIndexOutOfBoundsException(message);
            // the emitter's guards (Objects.requireNonNull, its message null in the one-argument form; the unchecked casts)
            // for what no text reaches (rust/lite-front/PARITY.md, "What the rulings left")
            case "java.lang.NullPointerException" -> new NullPointerException(message);
            case "java.lang.ClassCastException" -> new ClassCastException(message);
            default -> new IllegalStateException("the Rust parser raised a " + cls + ", which the shim has no class"
                    + " for: " + message);
        };
    }

    /**
     * AN ERROR WITH ITS RECORD (the owner's ruling 48, 2026-11-30: "the FFI's error contract carries the record, its
     * code and operands"): the library's error JSON with {@code code} (the code's family and name,
     * {@code ErrorCode.qualified}), {@code values}, and {@code phase}, {@code element} and {@code position} where it has
     * them, rebuilt as main's Java builds it -- the class's record constructor over {@code new ErrorRecord(code, values,
     * position, [])} (a Rust record passes through no frame), its message the record's sentence. The library's own
     * message must be that sentence: Rust's catalog (rust/lite-error) and Java's word the record alike, or the error is
     * refused by name. A class with no record constructor (a {@link ParseException}: main's carries none) is refused by
     * name.
     */
    static RuntimeException recorded(String cls, Json.Obj e, @com.legend.base.Nullable String message) {
        com.legend.error.ErrorCode code = com.legend.error.ErrorCode.named(((Json.Str) e.get("code")).value());
        List<String> values = ((Json.Arr) e.get("values")).items().stream().map(v -> ((Json.Str) v).value()).toList();
        com.legend.error.ErrorRecord record = new com.legend.error.ErrorRecord(code, values,
                e.getStringOr("position", null), List.of());
        String element = e.getStringOr("element", null);
        com.legend.error.LegendCompileException.Phase phase = e.getOr("phase", null) instanceof Json.Str p
                ? com.legend.error.LegendCompileException.Phase.valueOf(p.value()) : null;
        RuntimeException out = switch (cls) {
            case "com.legend.error.ModelException" -> new com.legend.error.ModelException(
                    java.util.Objects.requireNonNull(phase, "a ModelException's phase"), record, element);
            case "com.legend.error.MappingResolutionException" ->
                    new com.legend.error.MappingResolutionException(record, element);
            case "com.legend.error.ResolutionException" -> new com.legend.error.ResolutionException(record);
            case "com.legend.error.TypeInferenceException" -> new com.legend.error.TypeInferenceException(record);
            case "com.legend.error.SchemaInvariantException" -> new com.legend.error.SchemaInvariantException(record);
            case "com.legend.error.IslandSyntaxException" -> new com.legend.error.IslandSyntaxException(record);
            default -> throw new IllegalStateException("the Rust library raised a " + cls + " with a record ("
                    + code.qualified() + "), which main's Java builds no " + cls + " from: " + message);
        };
        if (phase != null && out instanceof com.legend.error.LegendCompileException c && c.phase() != phase) {
            throw new IllegalStateException("the Rust library raised a " + cls + " at " + phase + ", which Java raises at "
                    + c.phase());
        }
        if (!java.util.Objects.equals(out.getMessage(), message)) {
            throw new IllegalStateException("the Rust library's sentence of " + code.qualified() + " " + values
                    + " is not the catalog's: '" + message + "' where Java says '" + out.getMessage() + "'");
        }
        return out;
    }

    /**
     * {@code first} with the errors after it that the model door lists (ruling 23: several parse errors). Main's
     * ParseException holds one error (its {@code further()} was the port's hunk, gone with main's Java back, stage O
     * step O3), so the others ride as its SUPPRESSED exceptions ({@link Throwable#getSuppressed}), in their order:
     * main's Java reads the first and nothing else, and a caller that wants them all finds them there.
     */
    private static ParseException withFurther(ParseException first, Json.Obj e) {
        for (ParseException p : further(e)) {
            first.addSuppressed(p);
        }
        return first;
    }

    /** The errors after the first that the model door lists ({@code rest}, absent when there is none). */
    private static List<ParseException> further(Json.Obj e) {
        if (!(e.getOr("rest", null) instanceof Json.Arr rest)) {
            return List.of();
        }
        List<ParseException> out = new java.util.ArrayList<>();
        for (Json.Node r : rest.items()) {
            if (raised((Json.Obj) r) instanceof ParseException p) {
                out.add(p);
            }
        }
        return out;
    }

    /** {@code text} as a JSON string literal: {@code "} and {@code \}, the controls and every surrogate escaped. */
    static String jsonString(String text) {
        StringBuilder out = new StringBuilder(text.length() + 16).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c < 0x20 || Character.isSurrogate(c)) {
                String hex = Integer.toHexString(c);
                out.append("\\u").append("0000", hex.length(), 4).append(hex);
            } else {
                out.append(c);
            }
        }
        return out.append('"').toString();
    }
}
