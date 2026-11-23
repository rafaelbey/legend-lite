// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.parser.SpecParser;

/**
 * A class PLANTED in the server's package to parse past the parse doors, for one test alone (C5-J item 1, 2026-11-15):
 * {@code ArchitectureTest.PARSE_BY_THE_DOORS} fails on it, by a call and by a reference. A test class: the rule's real
 * check reads the product's classes, never this one.
 */
public final class PlantedParse {

    private PlantedParse() {
    }

    /** A lambda parsed outside the doors: the defect the rule refuses. */
    public static String parse(String lambda) {
        return SpecParser.lambdaJson(lambda, false);
    }

    // (main's LexesARange and ByReference, a lexed range and Lexer::tokenize, are not here: the Java lexer was
    // deleted on the Rust port, phase 2 step 6b, 2026-11-06; the merge of main at 4dfbb5b76, 2026-11-23)
}
