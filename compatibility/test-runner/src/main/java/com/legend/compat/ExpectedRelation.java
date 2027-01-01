// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compat;

import com.legend.protocol.Protocol;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The table a test's {@code Relation #{ ... }#} assertion expects, as the JSON tree the answer reads back to: legend-engine
 * reads it into JSON and compares that ({@code RelationResultHelper.relationElementToJson}). Its cells are text, read by
 * the answer's column types where the query answers a Relation, and by what each looks like where it does not.
 */
final class ExpectedRelation {

    /** A cell in quotes as a CSV writes it, a quote inside doubled. */
    private static final Pattern QUOTED = Pattern.compile("\"([^\"]|\"\")*\"");

    private ExpectedRelation() {
    }

    /** {@code expected}'s rows, each an object by column; {@code types}: the answer's columns' types by name, null where
     *  the answer is no Relation. */
    static List<Map<String, Object>> rows(Protocol.PRelationElement expected,
            @com.legend.base.Nullable Map<String, String> types) {
        List<String> names = expected.columns().stream().map(ExpectedRelation::unquoted).toList();
        List<Map<String, Object>> out = new ArrayList<>();
        // a blank line is a row of nulls; the last one, which the closing ; stands on, is none
        List<List<String>> written = expected.rows();
        int last = written.size() - 1;
        if (last >= 0 && written.get(last).size() == 1 && written.get(last).get(0).isEmpty()) {
            written = written.subList(0, last);
        }
        for (List<String> row : written) {
            Map<String, Object> cells = new LinkedHashMap<>();
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                // a column the answer has not is text, a cell the row leaves out is null
                cells.put(name, cell(i < row.size() ? unquoted(row.get(i)) : "",
                        types == null ? null : types.getOrDefault(name, "String")));
            }
            out.add(cells);
        }
        return out;
    }

    private static @com.legend.base.Nullable Object cell(String text, @com.legend.base.Nullable String type) {
        if (text.isEmpty() || text.equalsIgnoreCase("null")) {
            return null;
        }
        if (type == null) {
            return guessed(text);
        }
        int digits = type.indexOf('(');
        // a text its column's type does not read stays text, and so differs from every value of that type
        return switch (digits < 0 ? type : type.substring(0, digits)) {
            case "Integer" -> read(text, text.trim(), Long::valueOf);
            case "Float" -> read(text, text.trim(), Double::valueOf);
            case "Decimal" -> read(text, text.trim(), BigDecimal::new);
            case "Number" -> read(text, text.trim(), Long::valueOf, BigDecimal::new);
            case "Boolean" -> bool(text, text.trim());
            case "String", "Date", "StrictDate", "DateTime", "LatestDate", "StrictTime", "Byte" -> text;
            default -> guessed(text);
        };
    }

    private static Object guessed(String text) {
        Object number = read(text, text, Long::valueOf, Double::valueOf);
        return number instanceof String ? bool(text, text) : number;
    }

    /** {@code number} as the first of {@code readers} that takes it reads it, else {@code text}: Java's own number texts,
     *  as legend-engine reads a cell. */
    @SafeVarargs
    private static Object read(String text, String number, Function<String, Object>... readers) {
        for (Function<String, Object> reader : readers) {
            try {
                return reader.apply(number);
            } catch (NumberFormatException e) {
                // the next one's, or no number
            }
        }
        return text;
    }

    private static Object bool(String text, String bool) {
        return bool.equalsIgnoreCase("true") ? Boolean.TRUE : bool.equalsIgnoreCase("false") ? Boolean.FALSE : text;
    }

    /** A cell as the CSV reader reads it: one in quotes is what they hold, a doubled quote one. Where the reader looks
     *  past the cell, at a backslash or a quote that does not close with it, the cell is refused by name. */
    private static String unquoted(String cell) {
        if (cell.indexOf('\\') >= 0 || cell.startsWith("\"") && !QUOTED.matcher(cell).matches()) {
            throw new IllegalArgumentException("the cell " + cell + ", with a backslash or an open quote, is not judged"
                    + " by this runner");
        }
        return cell.startsWith("\"") ? cell.substring(1, cell.length() - 1).replace("\"\"", "\"") : cell;
    }
}
