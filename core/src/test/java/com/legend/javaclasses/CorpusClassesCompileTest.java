// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.integration.StressCorpusText;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Every class and enumeration of the stress corpus, written each way a preset names and compiled. */
class CorpusClassesCompileTest {

    /** The corpus's classes the generator refuses, each for a property whose type has no Java type. */
    private static final String REFUSED = "surface::NavHost,surface::Timed";

    @Test
    void everyCorpusClassCompilesInEveryPreset() throws Exception {
        ModelContext corpus = Compiler.compileModel(StressCorpusText.model());
        Map<String, String> sources = new TreeMap<>(Javac.STUBS);
        int files = 0;
        for (String preset : JavaClassOptions.PRESETS.keySet()) {
            Map<String, String> settings = new LinkedHashMap<>(Map.of("preset", preset, "package-prefix", "p"
                    + preset.replace("-", ""), "exclude", REFUSED));
            Map<String, String> written = JavaClassGenerator.generate(corpus, JavaClassOptions.of(settings));
            files = Math.max(files, written.size());
            System.err.println("CORPUS " + preset + ": " + written.size() + " files");
            assertTrue(written.size() > 2000, preset + "'s files: " + written.size());
            sources.putAll(written);
        }
        List<String> errors = Javac.compile(sources, 17, Files.createTempDirectory("javaclasses-corpus"));
        errors.stream().limit(30).forEach(e -> System.err.println("JAVAC " + e.replace('\n', ' ')));
        assertEquals(List.of(), errors.stream().limit(3).toList(), errors.size() + " errors");
    }
}
