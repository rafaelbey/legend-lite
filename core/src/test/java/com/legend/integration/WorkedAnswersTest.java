// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.exec.Sessions;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import com.legend.testing.RecordedAnswers;
import com.legend.testing.RecordedAnswers.Asked;
import com.legend.testing.RecordedAnswers.Read;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Queries whose answers were worked out from the rows by Pure's rules, apart from any run. Each file of
 * {@code worked-answers/} holds models ({@code @@model <name>}), the rows of their tables ({@code @@seed <name>}: a
 * table, then a row's cells, {@code |} between them), and queries ({@code @@q <model> <name> <runtime>}, then the value
 * of each date the query is given, {@code <parameter>=<date>}) each with its answer ({@code @@a}): its rows, a line each,
 * sorted as text, or as they come ({@code @@a in order}). Over tables a sum and a join of no values are no value, as
 * legend-engine's SQL answers them; over a JSON document they are {@code 0} and the empty text, as in Pure. The files
 * {@code mapped-*} ask classes mapped in Pure, over classes over tables, and {@code json-*} those over a JSON document.
 * The queries after {@code @@from <file>} are asked of the models of that file.
 *
 * <p>A lane's floor names a query by its place in {@link #FILES}' order ({@code answers[#N]}), so a new query goes at
 * the end of the last file, or in a new file after it.
 */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class WorkedAnswersTest {

    private static final List<String> FILES = List.of("other-objects", "inside-a-list", "list-functions",
            "through-tables", "groups-and-quoted-names", "one-value", "dated-steps", "one-at-most", "cuts", "two-dates",
            "mapped-keys", "mapped-dated", "mapped-chains", "mapped-lists", "mapped-kinds", "mapped-more",
            "mapped-unmapped", "mapped-once-refused", "mapped-computed", "mapped-read-on", "mapped-computed-lists",
            "kept-row", "mapped-names", "behind-a-step", "mapped-fetched", "mapped-unions", "mapped-links",
            "mapped-filters", "mapped-unlined", "mapped-left-out", "mapped-features", "mapped-ways",
            "mapped-unsupported", "mapped-truths", "json-objects", "json-lists", "json-ways", "json-functions",
            "fetched-behind", "json-column", "first-of-a-list", "table-column", "first-read-through",
            "relation-column", "mapped-checked", "sides-in-order", "mapped-made", "read-again", "made-values",
            "mapped-subtypes", "checked-subtype-sources");

    private static final Map<String, Read> READ = new LinkedHashMap<>();
    private static String open;
    private static Sessions.Session session;

    private static Read read(String file) {
        return READ.computeIfAbsent(file, f -> RecordedAnswers.parse("worked-answers", f));
    }

    static Stream<Arguments> asked() {
        return FILES.stream().flatMap(f -> read(f).asked().stream()).map(Arguments::of);
    }

    /** One database a model: its tables are made and filled when its first query is asked. */
    private static Sessions.Session sessionOf(Asked a) {
        String key = a.from() + "/" + a.model();
        if (!key.equals(open)) {
            close();
            session = LaneFloor.backend().openSession();
            open = key;
            RecordedAnswers.seed(session, read(a.from()), a.model());
        }
        return session;
    }

    @AfterAll
    static void close() {
        if (session != null) {
            session.close();
            session = null;
            open = null;
        }
    }

    /** A line lite does not write yet fails no compile, in any kind of set. */
    @Test
    void anUnsupportedLineFailsNoCompile() {
        read("mapped-unsupported").models().values().forEach(model -> assertEquals(List.of(),
                Compiler.compileFailures(model, Edition.LITE)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("asked")
    void answers(Asked a) {
        String model = read(a.from()).models().get(a.model());
        String said;
        try {
            Stream<String> rows = Lean.run(model, a.query(), a.runtime(), sessionOf(a), a.dates()).rows().stream()
                    .map(Object::toString);
            said = (a.inOrder() ? rows : rows.sorted()).collect(Collectors.joining("\n"));
        } catch (com.legend.error.DataError raised) {
            said = "!! DataError: " + String.valueOf(raised.getMessage()).replaceAll("\\s+", " ");
        } catch (RuntimeException refused) {
            said = "!! " + refused.getClass().getSimpleName() + ": "
                    + String.valueOf(refused.getMessage()).replaceAll("\\s+", " ");
        }
        // a lane's floor holds a failure by the start of its message: what was said, before the query
        String told = said;
        assertEquals(a.answer(), said, () -> a + " answers " + (told.length() > 90 ? told.substring(0, 90) : told)
                + " to " + a.query());
    }
}
