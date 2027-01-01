// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.protocol.Protocol;
import com.legend.protocol.ProtocolEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * THE MODEL DOORS: a model's text in, its records out -- every element in section order, then the
 * {@code __internal__::SectionIndex} the engine appends, exactly as {@code PureGrammarParser.parseModel} builds it --
 * or the engine's full PMCD JSON ({@code {"_type":"data","elements":[...]}}), at the {@link GrammarLevel} the caller names.
 *
 * <p>The Rust library answers every door (docs/rust-port/PHASE2.md §4 steps 4 and 5: {@code rust/lite-front}'s
 * {@code model_parser.rs}, the section walk, and its section grammars over its lexer, through {@link RustParsers}):
 * the engine's section walk and import scoping at every dialect, engine-strict throughout at the engine's, an
 * unregistered section refused in the engine's own words; section spans in the engine's buffer coordinates (it
 * parses {@code "\n###Pure\n" + code}, PureGrammarParser.DEFAULT_SECTION_BEGIN). Java calls the overlay grammars
 * back ({@link SectionGrammarRegistry}'s ServiceLoader half) and splices their opaque elements ({@link #parse}). The
 * Java parser it ports was deleted on 2026-11-06 (step 6b); its answers to the front oracle's every question are
 * frozen in {@code rust/oracles/front/}, which {@code //rust/lite-front}'s differentials hold the library to.
 */
public final class PmcdParser {

    private PmcdParser() {
    }

    /** THE level the drop-in surface ({@link #parseDocument}, {@link #parseModel}) exists for, named once. */
    private static final GrammarLevel LEVEL = GrammarLevel.LEGEND_ENGINE;

    /**
     * A text parsed at a dialect: its records (every element in section order, then the section index), the
     * sections no grammar claims, which the platform dialect records instead of refusing (the engine's and lite's
     * refuse them by name), and where each line of the text starts (a line's offset, -1 for a line the text has
     * not). Main's shape at e1ec68ff6f (stage R; ruling 65: {@code door.ModelFromText} reads {@code lineStart()}).
     * {@code lineStart} is a function of the text alone: the Rust answer does not carry it, the shim's reader
     * computes it from the text this class handed over ({@code FrontRead.lineStart}), as main's {@code
     * TokenStream.lineStart} over the whole text's lex.
     */
    public record Parsed(Protocol.PureModelContextData model, List<UnclaimedSection> unclaimed,
            java.util.function.IntUnaryOperator lineStart) {
    }

    /** A {@code ###} section no registered grammar claims, recorded and counted (the platform dialect), never
     *  silently skipped. */
    public record UnclaimedSection(String name, int startOffset, int endOffset) {
    }

    /** One parsed element (main's shape): the path the section index lists (functions their mangled path, as the
     *  engine; null where the engine's walkers register null), the record's class, and the record. */
    public record DocElement(@com.legend.base.Nullable String path, Class<? extends Protocol.Element> kind,
            Protocol.Element element) {

        /** One parsed element. */
        static DocElement of(@com.legend.base.Nullable String path, Protocol.Element element) {
            return new DocElement(path, element.getClass(), element);
        }

        /** Its wire JSON, emitted from the record when asked. */
        public String json() {
            return ProtocolEmitter.emitElement(element);
        }
    }

    /** One document section with its parsed elements and imports (main's shape). */
    public record DocSection(String parserName, List<DocElement> elements, List<String> imports,
            com.legend.protocol.SourceInfo span) {
    }

    /** The reference refuses residue after a section name (main's public check, over main's lexer's own record: no
     *  parse, so it is the same lines here). */
    public static void requireCleanHeader(com.legend.lexer.TokenStream.SectionHeader h) {
        if (h.residueToken() != null) {
            throw new ParseException("Unexpected token '" + h.residueToken() + "'", h.residueLine(), h.residueCol());
        }
    }

    /**
     * The ordered section list with parsed elements, at the engine's dialect -- the assembly {@link #parseDocument}
     * serializes, which //parser-equivalence reads its sections through. The Rust walk's answer
     * ({@code lite_front::probes::sections}, through {@link RustParsers#sections}): the model door's records and
     * each section's element paths, cut back here into main's sections -- a section's name, imports and span are its
     * entry's in the section index (main builds that entry from the same three), its elements the next of the flat
     * records, as many as it has paths. At the engine's dialect an unknown section is refused before any overlay
     * grammar is consulted, so there is nothing to splice.
     */
    public static List<DocSection> parseSections(String source) {
        Objects.requireNonNull(source, "source");
        RustParsers.ModelSections answer = RustParsers.provider().sections(source, LEVEL);
        List<Protocol.Element> elements = answer.parsed().model().elements();
        Protocol.PSectionIndex index = (Protocol.PSectionIndex) elements.get(elements.size() - 1);
        if (index.sections().size() != answer.paths().size()) {
            throw new IllegalStateException("the Rust sections door answered " + answer.paths().size()
                    + " sections' paths for a section index of " + index.sections().size());
        }
        List<DocSection> out = new ArrayList<>();
        int next = 0;
        for (int i = 0; i < index.sections().size(); i++) {
            Protocol.PSection s = index.sections().get(i);
            List<DocElement> of = new ArrayList<>();
            for (String path : answer.paths().get(i)) {
                of.add(DocElement.of(path, elements.get(next++)));
            }
            out.add(new DocSection(s.parserName(), of, s.imports(),
                    Objects.requireNonNull(s.sourceInformation(), "a section's span")));
        }
        if (next != elements.size() - 1) {
            throw new IllegalStateException("the Rust sections door's paths name " + next + " elements of "
                    + (elements.size() - 1));
        }
        return out;
    }

    /** Parse {@code source} into the engine's full PMCD JSON: the records of {@link #parseModel}, emitted. */
    public static String parseDocument(String source) {
        return parseDocument(source, true);
    }

    /**
     * Text to JSON for a model (the conversion legend-engine's {@code grammarToJson/model} makes, its
     * {@code returnSourceInformation} the second argument): {@link #parseDocument}, without any source
     * information when it is off -- every span, the named ones ({@code classSourceInformation}, ...) included, as the
     * engine's parser then records none (its span builder answers null; CorpusSweepTest's claim 1c).
     *
     * <p>The Rust library's answer (docs/rust-port/PHASE2.md §4 step 5): its parser and its emitter, in one call --
     * held to the Java parser's and emitter's frozen answer, cut by {@code SourceInformation.withoutSpans}, on every
     * model text of the front oracle (//rust/lite-front:front_engine_differential_test). <b>The overlay path</b>: when
     * the walk meets a section of a registered overlay grammar, Rust answers nothing and this method answers as Java
     * does -- {@link ProtocolEmitter} over {@link #parse}'s records, which call the overlay grammars, let one's
     * exception win, and splice their opaque elements in element order, where the emitter refuses the first lite-only
     * one. Rust never makes an opaque element. At the engine's dialect the walk refuses an unknown section before any
     * overlay grammar is consulted, so no text takes this path today; it is Java's answer by construction, not a
     * fallback.
     *
     * <p>Without source information, EVERY span goes (main's J35 of the edge audit, 2026-11-18, merged 2026-11-30 at
     * {@code 8d6bc27c5}: {@code SourceInformation.stripAll} over the answer with its spans, main's form; legend-engine's
     * five kept spans are the edge's, {@code edge.EngineSpans}), where until the merge the library's own answer without
     * them kept legend-engine's.
     */
    public static String parseDocument(String source, boolean sourceInformation) {
        Objects.requireNonNull(source, "source");
        String json = RustParsers.provider().document(source, true, SectionGrammarRegistry.overlays());
        if (json == null) {
            json = ProtocolEmitter.emit(parse(source, LEVEL).model());
        }
        return sourceInformation ? json : com.legend.protocol.SourceInformation.stripAll(json);
    }

    /** {@code source}'s protocol JSON parsed at {@code dialect} (main's J21 of the edge audit, 2026-11-17, merged
     *  2026-11-30 at {@code 8d6bc27c5}: the product's door, {@code door.Parse.documentJson}, parses at legend-lite's one
     *  grammar; the level-less entries are legend-engine's, the edge's door's alone): main's form, {@link #parse}'s
     *  records -- the Rust library's, at that level -- emitted, every span stripped without source information. */
    public static String parseDocument(String source, boolean sourceInformation, GrammarLevel dialect) {
        String json = ProtocolEmitter.emit(parse(source, dialect).model());
        return sourceInformation ? json : com.legend.protocol.SourceInformation.stripAll(json);
    }

    /** The elements of {@code source} at {@code dialect} as a JSON array, their spans in it (main's
     *  {@code ProtocolEmitter.emitElements}, which is not shadowed): of the kinds in {@code kinds} alone, or every one
     *  where it is null. Main's member at e1ec68ff6f (stage R; ruling 65: {@code door.Parse.elementsJson} calls it):
     *  main's form, {@link #parse}'s records -- the Rust library's -- emitted by main's emitter. Main's third
     *  argument is the room its writer starts with (a count of its own lex's tokens: an allocation hint, no part of
     *  the answer); there is no Java lex here, so the writer starts with none and grows. */
    public static String parseElements(String source, GrammarLevel dialect,
            @com.legend.base.Nullable java.util.Set<String> kinds) {
        return ProtocolEmitter.emitElements(parse(source, dialect).model().elements(), kinds, 0);
    }

    /**
     * Parse {@code source} into the typed protocol records (text to records, the protocol program's parse
     * leg): every element in section order, then the section index the engine appends.
     */
    public static Protocol.PureModelContextData parseModel(String source) {
        return parse(source, LEVEL).model();
    }

    /**
     * THE ONE PARSER (docs/PROTOCOL_PROGRAM_2026_10_05.md, leg 8): {@code source} at {@code dialect} into its records --
     * the engine's section walk and import scoping for every dialect (imports bound to their section), the dialect
     * deciding only what is accepted: the engine's exactly; lite's adds its declared extensions ({@code Primitive});
     * the platform's (lite's own Pure: the prelude, the system metamodel, the test harness) accepts any declaration in
     * its built-in sections, native declarations, and records an unclaimed section where the others refuse it. The
     * compiler builds from these records through its one door ({@code ModelFromProtocol}).
     *
     * <p>The Rust parser's answer (docs/rust-port/PHASE2.md §4 step 4, held to the Java parser's frozen answer to every
     * question of the front oracle by //rust/lite-front:front_parser_differential_test), its error this package's:
     * each overlay grammar called here on the section Rust names, in section order, and its elements spliced where
     * Java's walk put them -- through {@link OverlayElementSink}, the one producer of an opaque element. An overlay
     * grammar's exception wins over the parser's own error, as in Java's walk, which called it first.
     */
    public static Parsed parse(String source, GrammarLevel dialect) {
        Objects.requireNonNull(source, "source");
        RustParsers.ModelAnswer answer = RustParsers.provider().model(source, dialect,
                SectionGrammarRegistry.overlays());
        List<List<Protocol.Element>> called = new ArrayList<>();
        for (RustParsers.OverlaySection o : answer.overlays()) {
            com.legend.spi.SectionGrammar g = SectionGrammarRegistry.lookup(o.name()).orElseThrow(
                    () -> new IllegalStateException("the Rust parser met an overlay section '" + o.name()
                            + "' no grammar is registered for"));
            List<Protocol.Element> opaque = new ArrayList<>();
            g.parse(new com.legend.spi.SectionSource(o.name(), source.substring(o.startOffset(), o.endOffset()),
                    o.startOffset(), o.endOffset(), o.startLine()), new OverlayElementSink(o.name(), opaque));
            called.add(opaque);
        }
        RuntimeException raised = answer.raised();
        if (raised != null) {
            throw raised;
        }
        Parsed parsed = Objects.requireNonNull(answer.parsed(), "the Rust model door answered neither records nor"
                + " an error");
        if (called.isEmpty()) {
            return parsed;
        }
        List<Protocol.Element> elements = new ArrayList<>(parsed.model().elements());
        // the section index is the answer's last element; every overlay's elements go before it
        Protocol.PSectionIndex index = (Protocol.PSectionIndex) elements.remove(elements.size() - 1);
        List<Protocol.PSection> sections = new ArrayList<>(index.sections());
        // last-first, so each section's element index is still the one Rust gave
        for (int k = called.size() - 1; k >= 0; k--) {
            RustParsers.OverlaySection o = answer.overlays().get(k);
            List<Protocol.Element> opaque = called.get(k);
            Protocol.PSection s = sections.get(o.sectionIndex());
            List<String> paths = new ArrayList<>(s.elements());
            for (Protocol.Element e : opaque) {
                String path = Protocol.pathOf(e);
                if (!paths.contains(path)) {
                    paths.add(path);
                }
            }
            sections.set(o.sectionIndex(), new Protocol.PSection(s.importAware(), s.parserName(), paths, s.imports(),
                    s.sourceInformation()));
            elements.addAll(o.elementIndex(), opaque);
        }
        elements.add(new Protocol.PSectionIndex(index.pkg(), index.name(), sections));
        return new Parsed(new Protocol.PureModelContextData(elements, parsed.model().serializer(),
                parsed.model().origin()), parsed.unclaimed(), parsed.lineStart());
    }
}
