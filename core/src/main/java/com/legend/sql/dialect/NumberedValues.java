// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.DeclaredKind;

import java.util.List;

/**
 * EACH VALUE BY ITS NUMBER, as Postgres itself counts them ({@code $1}): what Python's driver takes. Cast to its type, since a
 * driver sends a text as one of no type and a small whole number as a smaller one; a Number's type is its value's, and the
 * driver says it.
 */
final class NumberedValues implements NamedValues.Naming {

    @Override
    public boolean takes(RenderedStatement.Binding binding) {
        return switch (binding) {
            case RenderedStatement.Binding.One one -> true;
            case RenderedStatement.Binding.Array list -> true;
            case RenderedStatement.Binding.Key key -> true;
            case RenderedStatement.Binding.Payload payload -> false;
            case RenderedStatement.Binding.Source source -> false;
        };
    }

    @Override
    public void value(SqlWriter w, int n, RenderedStatement.Binding binding) {
        String type = type(binding);
        if (type == null) {
            w.append("$").append(n + 1);
        } else {
            w.append("CAST($").append(n + 1).append(" AS ").append(type).append(")");
        }
    }

    @Override
    public void key(SqlWriter w, int n) {
        w.append("(CAST($").append(n + 1).append(" AS VARCHAR[]))[1 + ").counter().append("]");
    }

    @Override
    public void statement(SqlWriter w, List<RenderedStatement.Binding> values, SqlWriter.Piece query) {
        w.piece(query);
    }

    private static @Nullable String type(RenderedStatement.Binding binding) {
        return switch (binding) {
            case RenderedStatement.Binding.One one when one.asText() != null -> "VARCHAR";
            case RenderedStatement.Binding.One one when one.declared() == DeclaredKind.NUMBER -> null;
            case RenderedStatement.Binding.One one when one.declared() == DeclaredKind.FLOAT -> "DOUBLE PRECISION";
            case RenderedStatement.Binding.One one -> named(one.nullType());
            case RenderedStatement.Binding.Array list -> named(list.elementSqlType()) + "[]";
            case RenderedStatement.Binding.Key key -> throw new IllegalStateException("a key's text is one of a list: " + key);
            case RenderedStatement.Binding.Payload payload -> throw new IllegalStateException("a payload has no number");
            case RenderedStatement.Binding.Source source -> throw new IllegalStateException("a file's path has no number: " + source);
        };
    }

    /** A type of JDBC's by Postgres's name: a decimal of any digits, a double by its two words. */
    private static String named(String jdbcType) {
        return jdbcType.equals("DOUBLE") ? "DOUBLE PRECISION" : jdbcType.equals("DECIMAL") ? "NUMERIC" : jdbcType;
    }
}
