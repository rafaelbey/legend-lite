// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.DeclaredKind;

import java.util.List;

/**
 * EACH VALUE BY ITS NUMBER ({@code $1}), READ OF ITS TEXT: what a page's own DuckDB takes. A value reaches it through JSON, a
 * number as a double and any other as a text; so each is handed over as its text, and read as its type here. How many digits a
 * Decimal has, and what a Number is, the value says: it comes with its type, the one that Java's driver gives it, as a JSON
 * array of the two. A list is the text of one as DuckDB itself reads it, and so are the keys: JSON's functions are a file that a
 * page fetches when it first needs them.
 */
final class DuckDbValues implements NamedValues.Naming {

    @Override
    public boolean takes(RenderedStatement.Binding binding) {
        return !(binding instanceof RenderedStatement.Binding.Source);
    }

    @Override
    public boolean typed(RenderedStatement.Binding binding) {
        return binding instanceof RenderedStatement.Binding.One one
                && (one.declared() == DeclaredKind.DECIMAL || one.declared() == DeclaredKind.NUMBER);
    }

    @Override
    public void value(SqlWriter w, int n, RenderedStatement.Binding binding) {
        String place = "$" + (n + 1);
        switch (binding) {
            case RenderedStatement.Binding.One one when typed(one) ->
                    w.append("from_json_strict(").append(place).append(" -> 0, ").append(place).append(" -> 1)");
            case RenderedStatement.Binding.One one when one.asText() != null || one.nullType().equals("VARCHAR") -> w.append(place);
            case RenderedStatement.Binding.One one -> w.append("CAST(").append(place).append(" AS ")
                    .append(one.declared() == DeclaredKind.FLOAT ? "DOUBLE" : one.nullType()).append(")");
            case RenderedStatement.Binding.Array list -> w.append("CAST(").append(place).append(" AS ").append(list.elementSqlType()).append("[])");
            case RenderedStatement.Binding.Payload rows -> w.append(place);
            case RenderedStatement.Binding.Key key -> throw new IllegalStateException("a key's text is one of a list: " + key);
            case RenderedStatement.Binding.Source source -> throw new IllegalStateException("a file's path has no number: " + source);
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
}
