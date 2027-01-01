// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.DeclaredKind;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * A QUERY AND ITS VALUES AS THE ONE STATEMENT OF A REQUEST (docs/designs/2026-12-26-query-from-anywhere.md, which quotes
 * Snowflake's pages on each step): a request of its SQL API takes values beside one statement alone, and its session, whose
 * settings the query needs, is its own. So the statement calls a procedure with them, one that has no name in the account and
 * leaves nothing there: it sets its session up, and answers the rows of the query, which reads each value by its name. Each is
 * handed over as its text and read by a format, before the settings are there; a key's text is one of an array. A Decimal's is
 * read in the query, with as many digits after its point as it has: those of a type written here would be every one's.
 */
final class SnowflakeCall implements NamedValues.Naming {

    /** A value as the procedure takes it: its type, and how that is read of its text. */
    private record Argument(String type, String read) {
    }

    private static final Argument TEXT = new Argument("VARCHAR", "?");
    private static final Argument WHOLE = new Argument("NUMBER(38,0)", "TO_NUMBER(?, 38, 0)");
    private static final Argument DOUBLE = new Argument("FLOAT", "TO_DOUBLE(?)");
    private static final Argument KEYS = new Argument("ARRAY", "PARSE_JSON(?)");
    private static final Map<String, Argument> BY_TYPE = Map.of("VARCHAR", TEXT, "BIGINT", WHOLE, "INTEGER", WHOLE, "DOUBLE", DOUBLE,
            "BOOLEAN", new Argument("BOOLEAN", "TO_BOOLEAN(?)"), "DATE", new Argument("DATE", "TO_DATE(?, 'YYYY-MM-DD')"));

    private final List<String> setup;
    private final UnaryOperator<String> quoting;

    /** Of a session that {@code setup} sets up, a text written within another as {@code quoting} writes it. */
    SnowflakeCall(List<String> setup, UnaryOperator<String> quoting) {
        this.setup = setup;
        this.quoting = quoting;
    }

    @Override
    public boolean takes(RenderedStatement.Binding binding) {
        return argument(binding) != null;
    }

    @Override
    public void value(SqlWriter w, int n, RenderedStatement.Binding binding) {
        if (decimal(binding)) {
            w.append("TO_NUMBER(:V").append(n).append(", 38, :D").append(n).append(")");
        } else {
            w.append(":V").append(n);
        }
    }

    @Override
    public void key(SqlWriter w, int n) {
        w.append(":V").append(n).append("[").counter().append("]::VARCHAR");
    }

    @Override
    public void statement(SqlWriter w, List<RenderedStatement.Binding> values, SqlWriter.Piece query) {
        List<Argument> arguments = values.stream().map(SnowflakeCall::argument).map(Objects::requireNonNull).toList();
        String first = Stream.concat(setup.stream(), IntStream.range(0, values.size()).filter(n -> decimal(values.get(n)))
                .mapToObj(n -> "LET D" + n + " INTEGER := COALESCE(LENGTH(SPLIT_PART(V" + n + ", '.', 2)), 0)")).collect(Collectors.joining(";\n"));
        w.append("WITH lite AS PROCEDURE (").append(IntStream.range(0, arguments.size())
                        .mapToObj(n -> "V" + n + " " + arguments.get(n).type()).collect(Collectors.joining(", ")))
                .append(") RETURNS TABLE () LANGUAGE SQL AS '\n")
                .within(quoting, in -> in.append("BEGIN\n").append(first).append(";\nLET answer RESULTSET := (\n")
                        .piece(query).append("\n);\nRETURN TABLE(answer);\nEND"))
                .append("' CALL lite(").append(arguments.stream().map(Argument::read).collect(Collectors.joining(", "))).append(")");
    }

    private static boolean decimal(RenderedStatement.Binding binding) {
        return binding instanceof RenderedStatement.Binding.One one && one.declared() == DeclaredKind.DECIMAL;
    }

    /** Null where a value's type is its own to say, as a Number's is, or it is more than one. */
    private static @Nullable Argument argument(RenderedStatement.Binding binding) {
        return switch (binding) {
            case RenderedStatement.Binding.Key key -> KEYS;
            case RenderedStatement.Binding.One one when one.asText() != null || decimal(one) -> TEXT;
            case RenderedStatement.Binding.One one when one.declared() == DeclaredKind.FLOAT -> DOUBLE;
            case RenderedStatement.Binding.One one -> one.declared() == null ? BY_TYPE.get(one.nullType()) : null;
            case RenderedStatement.Binding.Array list -> null;
            case RenderedStatement.Binding.Payload payload -> null;
            case RenderedStatement.Binding.Source source -> null;
        };
    }
}
