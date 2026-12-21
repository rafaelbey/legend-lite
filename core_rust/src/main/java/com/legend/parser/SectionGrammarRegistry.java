// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * THE SECTION REGISTRY, main's shape (GRAMMAR_EXTENSIBILITY.md / PARSER_DROP_IN_PLAN.md Phase M): {@code ###Name}
 * &rarr; the grammar that owns it. Two halves, as in main, registered in main's order:
 *
 * <ul>
 * <li>THE BUILT-INS are the Rust parser's: every section its walk reads with a grammar of its own, asked of the
 * library ({@link RustParsers#builtInSections}: the name and the grammar's {@code lexable()}, in main's registration
 * order). Each is registered as a {@link BuiltIn} -- main's own stand-in for a section that "parses through the main
 * pipeline, not the SPI" -- because here every built-in section does: the Rust walk reads it, and no Java grammar
 * object exists to hand out. (Main registers its Java grammar objects for most of them; what main's callers ask of
 * the registry is the names and {@code lexable()}.)</li>
 * <li>THE OVERLAYS are the third-party grammars the {@code com.legend.spi.SectionGrammar} SPI registers, found by
 * {@code ServiceLoader}, registered LAST so one claiming a built-in name wins (the engine's own shadowing rule). The
 * model door is told which are registered ({@link #overlays}), hands back each overlay section it meets, and
 * {@link PmcdParser#parse} calls the grammar this registry holds for it.</li>
 * </ul>
 *
 * <p>An unknown section is never skipped in silence: the engine's and lite's dialects refuse it by name, the
 * platform's records it ({@code PmcdParser.Parsed#unclaimed()}).
 */
public final class SectionGrammarRegistry {

    private SectionGrammarRegistry() {
    }

    /** A built-in section: its content is read by the parser's own walk, so its
     *  {@link com.legend.spi.SectionGrammar#parse} surface is never invoked -- calling it is a wiring bug and throws
     *  (main's words). */
    private record BuiltIn(String name, boolean lexable) implements com.legend.spi.SectionGrammar {
        @Override
        public void parse(com.legend.spi.SectionSource src, com.legend.spi.ElementSink out) {
            throw new IllegalStateException("built-in section '" + name
                    + "' parses through the main pipeline, not the SPI");
        }
    }

    /** The ServiceLoader's grammars, loaded once, in order: before {@link #REGISTRY}, whose {@link #build} reads them. */
    private static final java.util.List<com.legend.spi.SectionGrammar> LOADED = java.util.ServiceLoader
            .load(com.legend.spi.SectionGrammar.class).stream().map(java.util.ServiceLoader.Provider::get).toList();

    private static final Map<String, com.legend.spi.SectionGrammar> REGISTRY =
            build();

    private static Map<String, com.legend.spi.SectionGrammar> build() {
        Map<String, com.legend.spi.SectionGrammar> m = new LinkedHashMap<>();
        // the built-ins: the Rust parser's own sections, in main's registration order
        for (RustParsers.BuiltInSection s : RustParsers.provider().builtInSections()) {
            m.put(s.name(), new BuiltIn(s.name(), s.lexable()));
        }
        // the overlays LAST, in the ServiceLoader's order: one claiming a built-in name wins, a later one of the same
        // name wins
        for (com.legend.spi.SectionGrammar g : LOADED) {
            m.put(g.name(), g);
        }
        return java.util.Collections.unmodifiableMap(m);
    }

    /** The overlay grammars the ServiceLoader registered, in order (a later one of the same name wins): what the Rust
     *  model door is told is registered beside its own grammars (docs/rust-port/PHASE2.md, "The model door's
     *  overlays"). */
    public static java.util.List<RustParsers.Overlay> overlays() {
        java.util.List<RustParsers.Overlay> out = new java.util.ArrayList<>();
        for (com.legend.spi.SectionGrammar g : LOADED) {
            out.add(new RustParsers.Overlay(g.name(), g.lexable()));
        }
        return java.util.List.copyOf(out);
    }

    /** The grammar registered for {@code sectionName}, if any. */
    public static Optional<com.legend.spi.SectionGrammar> lookup(String sectionName) {
        return Optional.ofNullable(REGISTRY.get(sectionName));
    }

    /** Every registered section name -- for the lexer-agreement guardrail. */
    public static Map<String, com.legend.spi.SectionGrammar> all() {
        return java.util.Collections.unmodifiableMap(REGISTRY);
    }
}
