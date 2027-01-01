// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.database.Databases;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testing.RecordedAnswers;
import com.legend.testing.RecordedAnswers.Asked;
import com.legend.testing.RecordedAnswers.Read;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Every query of the use cases that the platform's database answers ({@code com.legend.integration.UseCasesTest}),
 * planned for each other database lite writes SQL for. {@code use-cases/plans/<database>.txt} holds the queries a
 * database refuses: a file, the refusal, the queries. A change that takes a feature from a database adds a line there.
 */
class UseCasesOnEveryDatabaseTest {

    private static final Map<String, Read> READ = new HashMap<>();

    private static Read read(String file) {
        return READ.computeIfAbsent(file, f -> RecordedAnswers.parse("use-cases", f));
    }

    static Stream<DatabaseType> databases() {
        return Databases.relational().stream().filter(t -> t != Databases.PLATFORM);
    }

    @ParameterizedTest
    @MethodSource("databases")
    void refusesWhatIsRecorded(DatabaseType database) {
        String recorded;
        try (InputStream in = getClass().getResourceAsStream("/use-cases/plans/" + database.name() + ".txt")) {
            recorded = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        assertEquals(recorded, refused(database), "use-cases/plans/" + database.name() + ".txt is what "
                + database.name() + " refuses of the use cases that are answered");
    }

    /** The queries {@code database} refuses to plan, a line for each file and refusal. */
    static String refused(DatabaseType database) {
        Map<String, List<String>> refused = new TreeMap<>();
        for (String file : RecordedAnswers.files("use-cases")) {
            String open = null;
            ModelContext ctx = null;
            String broken = null;
            for (Asked a : read(file).asked()) {
                if (a.answer().startsWith("!!") && !a.answer().startsWith("!! DataError: ")) {
                    continue;
                }
                if (!a.model().equals(open)) {
                    open = a.model();
                    ctx = null;
                    broken = null;
                    try {
                        ctx = Compiler.compileModel(read(a.from()).models().get(open).replaceAll(
                                "type:\\s*" + Databases.PLATFORM.name() + ";", "type: " + database.name() + ";"));
                    } catch (RuntimeException e) {
                        broken = said(e);
                    }
                }
                String said = broken;
                if (ctx != null) {
                    try {
                        Compiler.query(ctx, a.query()).executionPlan(a.runtime());
                    } catch (RuntimeException e) {
                        said = said(e);
                    }
                }
                if (said != null) {
                    refused.computeIfAbsent(file + "\t" + said, k -> new ArrayList<>()).add(a.model() + "/" + a.name());
                }
            }
        }
        StringBuilder out = new StringBuilder();
        refused.forEach((why, queries) -> out.append(why).append('\t').append(String.join(" ", queries)).append('\n'));
        return out.toString();
    }

    /** Writes what each database refuses today into the folder given: how {@code use-cases/plans} is recorded. */
    public static void main(String[] args) throws IOException {
        for (DatabaseType database : databases().toList()) {
            Path file = Path.of(args[0], database.name() + ".txt");
            String refused = refused(database);
            if (refused.isEmpty()) {
                Files.deleteIfExists(file);
            } else {
                Files.writeString(file, refused);
            }
        }
    }

    private static String said(RuntimeException e) {
        String said = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).replaceAll("\\s+", " ");
        return said.length() > 100 ? said.substring(0, 100) : said;
    }
}
