// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.error.LegendError;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.sql.DialectCapability;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import com.legend.testing.RecordedAnswers;
import com.legend.testing.RecordedAnswers.Answer;
import com.legend.testing.RecordedAnswers.Asked;
import com.legend.testing.RecordedAnswers.Read;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * What lite answers today to the queries a user would write and to every query a review has asked, whether the answer
 * is right, wrong or a refusal: a change that moves one is seen here before a reviewer finds it. The files of
 * {@code use-cases/} are {@link RecordedAnswers}', each with the whole answer of every lane's database, so a lane has
 * no floor line here. {@code KNOWN.txt} lists every answer that is none, that an oracle judged wrong, or that is not
 * what the platform's database answers; an answer leaves that list by becoming the right one.
 */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class UseCasesTest {

    private static final List<String> FILES = RecordedAnswers.files("use-cases");

    private static final Map<String, Read> READ = new LinkedHashMap<>();
    private static final Lean.Held HELD = new Lean.Held();
    private static String open;
    private static Sessions.Session session;

    private static Read read(String file) {
        return READ.computeIfAbsent(file, f -> RecordedAnswers.parse("use-cases", f));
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

    @ParameterizedTest(name = "{0}")
    @MethodSource("asked")
    void answers(Asked a) {
        String model = read(a.from()).models().get(a.model());
        String said;
        try {
            Stream<String> rows = HELD.run(model, a.query(), a.runtime(), sessionOf(a)).rows().stream()
                    .map(Object::toString);
            said = (a.inOrder() ? rows : rows.sorted()).collect(Collectors.joining("\n"));
        } catch (com.legend.error.DataError raised) {
            said = "!! DataError: " + statement(String.valueOf(raised.getMessage()).replaceAll("\\s+", " "));
        } catch (RuntimeException refused) {
            said = (itsOwn(refused) ? "!! " : BROKE) + refused.getClass().getSimpleName() + ": "
                    + String.valueOf(refused.getMessage()).replaceAll("\\s+", " ");
        }
        assertEquals(a.on(LaneFloor.lane()).text(), said, () -> a + ": " + a.query());
    }

    /** What an answer starts with where lite failed with an error that is none of its own. */
    private static final String BROKE = "!!! ";

    /** {@code e} is lite's own word that it does not do what was asked. */
    private static boolean itsOwn(RuntimeException e) {
        return e instanceof LegendError || e instanceof NotImplementedException || e instanceof DialectCapability;
    }

    /** {@code message} without the statement a database refused, its name and its size: they change with its text. */
    private static String statement(String message) {
        return message.replaceAll("payload [0-9a-f]+ \\(\\d+ characters\\)", "payload")
                .replaceAll("( LINE \\d+:|; SQL statement:).*$", "").strip();
    }

    @Test
    void theKnownListIsWhatTheFilesSay() {
        String known = FILES.stream().flatMap(f -> read(f).asked().stream()).flatMap(UseCasesTest::known)
                .collect(Collectors.joining("\n"));
        String listed;
        try (InputStream in = UseCasesTest.class.getResourceAsStream("/use-cases/KNOWN.txt")) {
            listed = new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        assertEquals(listed, known, "use-cases/KNOWN.txt is each answer known not to be right, as the files record it");
    }

    /** The known list's lines of {@code a}: its answer's, then each lane's own. */
    private static Stream<String> known(Asked a) {
        Answer platform = a.on(null);
        Stream<String> lanes = a.lanes().entrySet().stream().map(l -> {
            String kind = kind(l.getValue());
            // an answer no one judged wrong, where the platform's database answers otherwise: one of the two is wrong
            return kind == null && !platform.text().startsWith("!!") ? line(a + " on " + l.getKey(), "differs",
                    l.getValue().text().replace('\n', ' ')) : line(a + " on " + l.getKey(), kind, why(l.getValue()));
        });
        return Stream.concat(Stream.of(line(a.toString(), kind(platform), why(platform))), lanes)
                .filter(Objects::nonNull);
    }

    private static String kind(Answer said) {
        return said.wrong() != null ? "wrong" : said.text().startsWith("!! DataError: ") ? "fails inside"
                : said.text().startsWith(BROKE) ? "breaks" : said.text().startsWith("!! ") ? "refused" : null;
    }

    private static String why(Answer said) {
        return said.wrong() != null ? said.wrong() : said.text().replaceFirst("^!+ ", "");
    }

    private static String line(String what, String kind, String why) {
        return kind == null ? null : what + "\t" + kind + "\t" + (why.length() > 110 ? why.substring(0, 110) : why);
    }
}
