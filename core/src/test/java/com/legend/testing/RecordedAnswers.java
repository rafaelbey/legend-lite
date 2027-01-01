// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testing;

import com.legend.Compiler;
import com.legend.base.Nullable;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A file of queries, each with the answer recorded for it: models ({@code @@model <name>}), the rows of their tables
 * ({@code @@seed <name>}: a table, then a row's cells, {@code |} between them), and queries
 * ({@code @@q <model> <name> <runtime>}, then the value of each date the query is given, {@code <parameter>=<date>})
 * each with its answer ({@code @@a}): its rows, a line each, sorted as text, or as they come ({@code @@a in order}).
 * {@code @@wrong <why>} after an answer says the answer recorded is known not to be the right one.
 * {@code @@on <lane>} after a query's answer is the answer of that lane's database, where it is not that one, and may
 * have a {@code @@wrong} of its own. The queries after {@code @@from <file>} are asked of the models of that file.
 */
public final class RecordedAnswers {

    private RecordedAnswers() {}

    /** {@code wrong}: why the answer is not the right one; null where it is, is a refusal, or no one judged it. */
    public record Answer(String text, @Nullable String wrong) {}

    /** {@code from}: the file that has the model. {@code answer}, {@code wrong}: the platform's database's.
     *  {@code lanes}: the answer of each lane whose database answers otherwise. */
    public record Asked(String file, String from, String model, String name, String runtime, Map<String, LocalDate> dates,
            String query, String answer, boolean inOrder, @Nullable String wrong, Map<String, Answer> lanes) {

        /** The answer recorded for {@code lane}'s database; null names the platform's. */
        public Answer on(@Nullable String lane) {
            Answer own = lane == null ? null : lanes.get(lane);
            return own != null ? own : new Answer(answer, wrong);
        }

        @Override
        public String toString() {
            return file + ": " + model + "/" + name;
        }
    }

    public record Read(Map<String, String> models, Map<String, Map<String, List<List<String>>>> seeds, List<Asked> asked) {}

    /** The files of {@code folder}, in the order its {@code FILES.txt} lists them. */
    public static List<String> files(String folder) {
        try (InputStream in = RecordedAnswers.class.getResourceAsStream("/" + folder + "/FILES.txt")) {
            return new String(Objects.requireNonNull(in, folder + "/FILES.txt").readAllBytes(), StandardCharsets.UTF_8)
                    .lines().filter(l -> !l.isBlank()).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Read parse(String folder, String file) {
        Map<String, String> models = new LinkedHashMap<>();
        Map<String, Map<String, List<List<String>>>> seeds = new LinkedHashMap<>();
        List<Asked> asked = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        try (InputStream in = RecordedAnswers.class.getResourceAsStream("/" + folder + "/" + file + ".txt")) {
            new BufferedReader(new InputStreamReader(Objects.requireNonNull(in, file), StandardCharsets.UTF_8)).lines()
                    .forEach(lines::add);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        lines.add("@@end");
        String from = file;
        String[] head = null;
        String[] query = null;
        String text = null;
        String lane = null;
        StringBuilder body = new StringBuilder();
        for (String line : lines) {
            if (!line.startsWith("@@")) {
                body.append(line).append('\n');
                continue;
            }
            if (head != null) {
                switch (head[0]) {
                    case "model" -> models.put(head[1], body.toString());
                    case "seed" -> seeds.put(head[1], rows(body.toString()));
                    case "q" -> {
                        query = head;
                        text = body.toString().trim();
                    }
                    case "from" -> from = head[1];
                    case "a" -> {
                        asked.add(new Asked(file, from, Objects.requireNonNull(query)[1], query[2], query[3],
                                dates(query), text, body.toString().trim(), head.length > 1, null, new LinkedHashMap<>()));
                        lane = null;
                    }
                    case "on" -> {
                        lane = head[1];
                        asked.get(asked.size() - 1).lanes().put(lane, new Answer(body.toString().trim(), null));
                    }
                    case "wrong" -> {
                        String why = String.join(" ", List.of(head).subList(1, head.length));
                        Asked a = asked.get(asked.size() - 1);
                        if (lane != null) {
                            a.lanes().put(lane, new Answer(a.lanes().get(lane).text(), why));
                        } else {
                            asked.set(asked.size() - 1, new Asked(a.file(), a.from(), a.model(), a.name(), a.runtime(),
                                    a.dates(), a.query(), a.answer(), a.inOrder(), why, a.lanes()));
                        }
                    }
                    default -> throw new IllegalStateException(file + ": @@" + head[0]);
                }
            }
            body.setLength(0);
            head = line.substring(2).split(" +");
        }
        return new Read(models, seeds, asked);
    }

    /** The tables of {@code model} made and filled in {@code session}. */
    public static void seed(Sessions.Session session, Read read, String model) {
        Map<String, List<List<String>>> rows = read.seeds().get(model);
        if (rows != null) {
            String text = read.models().get(model);
            String store = text.substring(text.indexOf("###Relational"));
            int end = store.indexOf("###", 5);
            try (Fixture f = Fixture.on(session)) {
                f.seed(Compiler.parseModel(end < 0 ? store : store.substring(0, end)).elements(), rows);
            }
        }
    }

    private static Map<String, LocalDate> dates(String[] query) {
        Map<String, LocalDate> dates = new LinkedHashMap<>();
        for (int i = 4; i < query.length; i++) {
            String[] given = query[i].split("=");
            dates.put(given[0], LocalDate.parse(given[1]));
        }
        return dates;
    }

    private static Map<String, List<List<String>>> rows(String text) {
        Map<String, List<List<String>>> rows = new LinkedHashMap<>();
        for (String row : text.split("\n")) {
            if (row.isBlank()) {
                continue;
            }
            String[] cells = row.split("\\|", -1);
            List<List<String>> of = rows.computeIfAbsent(cells[0].trim(), k -> new ArrayList<>());
            if (cells.length > 1) {
                List<String> values = new ArrayList<>();
                for (int i = 1; i < cells.length; i++) {
                    String c = cells[i].trim();
                    values.add(c.equals("null") ? null : c);
                }
                of.add(values);
            }
        }
        return rows;
    }
}
