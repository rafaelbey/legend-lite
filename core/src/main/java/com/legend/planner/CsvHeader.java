// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.sql.dialect.BatchLanding;

import java.util.ArrayList;
import java.util.List;

/** A CSV file's header, taken apart into its columns' names as every database's reader of the file does. */
final class CsvHeader {

    private CsvHeader() {
    }

    /** The names {@code line}, up to where a line of it ends outside quotes, gives the cells of a file laid out as {@code layout} says. What a reader would refuse, a quote
     *  that nothing closes say, is a name that no column has. */
    static List<String> names(String line, BatchLanding.Layout layout) {
        List<String> names = new ArrayList<>();
        String text = line.startsWith("\uFEFF") ? line.substring(1) : line;
        StringBuilder name = new StringBuilder();
        // an escape that is the quote is the quote written twice
        Character escape = layout.escape() == layout.quote() ? null : layout.escape();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean more = i + 1 < text.length();
            if (quoted && escape != null && c == escape && more) {
                name.append(text.charAt(++i));
            } else if (layout.quote() != null && c == layout.quote()) {
                if (quoted && escape == null && more && text.charAt(i + 1) == c) {
                    name.append(c);
                    i++;
                } else if (quoted || name.isEmpty()) {
                    quoted = !quoted;
                } else {
                    name.append(c);
                }
            } else if (!quoted && (c == '\n' || c == '\r')) {
                break;
            } else if (!quoted && c == layout.delimiter()) {
                names.add(name.toString());
                name.setLength(0);
            } else {
                name.append(c);
            }
        }
        names.add(name.toString());
        return names;
    }
}
