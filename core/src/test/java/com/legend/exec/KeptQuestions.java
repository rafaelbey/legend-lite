// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Questions asked of classes, each kept as a materialized view of its distinct rows that have a value in every column, which
 *  are the view's key. */
final class KeptQuestions {

    private static final Pattern COLUMN = Pattern.compile("(\\w+): x\\|");

    private final List<String> asked = new ArrayList<>();
    private final List<String> columns = new ArrayList<>();

    /** {@code questions}, each a projection of a class with its columns written {@code name: x|...}, asked {@code from} a
     *  mapping and a runtime. */
    KeptQuestions(List<String> questions, String from) {
        for (String question : questions) {
            List<String> names = COLUMN.matcher(question).results().map(m -> m.group(1)).toList();
            columns.add(String.join(", ", names));
            asked.add("|" + question + "->distinct()->filter(r|" + names.stream().map(c -> "$r." + c + "->isNotEmpty()")
                    .collect(Collectors.joining(" && ")) + ")->from(" + from + ")");
        }
    }

    HistoryLoads.Declared declared() {
        StringBuilder views = new StringBuilder("[ ");
        for (int i = 0; i < asked.size(); i++) {
            views.append(name(i)).append("( ").append(asked.get(i)).append(" ) pk=[ ").append(columns.get(i))
                    .append(" ] writeMode=BatchMilestoned; ");
        }
        return new HistoryLoads.Declared("t::Kept", "", views.append("]").toString());
    }

    private static String name(int i) {
        return "V" + (i + 1);
    }

    /** Refreshes the views, and compares each with its question asked now, of the tables that a refresh reads. */
    void holdTheirAnswers(HistoryLoads.Project p) throws Exception {
        p.refresh("t::Kept", IntStream.range(0, asked.size()).mapToObj(KeptQuestions::name)
                .toArray(String[]::new));
        for (int i = 0; i < asked.size(); i++) {
            assertEquals(p.ofItsTables().query(asked.get(i), "t::Deployed").stream().sorted().toList(), held(p, i), asked.get(i));
        }
    }

    /** What the view of the question at {@code i} holds now. */
    List<String> held(HistoryLoads.Project p, int i) throws Exception {
        return p.query("|#I{t::Kept." + name(i) + "}#->latest()->select(~[" + columns.get(i) + "])", "t::Deployed").stream()
                .sorted().toList();
    }
}
