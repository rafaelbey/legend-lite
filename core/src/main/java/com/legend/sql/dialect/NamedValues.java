// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * THE VALUES THAT A STATEMENT TAKES, EACH ONCE, AND THE NAME ITS TEXT HAS FOR EACH (docs/designs/
 * 2026-12-26-query-from-anywhere.md): what a {@link SqlWriter} writes at each place of one, where the statement's first text
 * has a {@code ?}. A render with it is the same render, of the same query.
 */
final class NamedValues {

    /** How a dialect names them. */
    interface Naming {
        /** Whether a value that is bound so can be handed over by a name. */
        boolean takes(RenderedStatement.Binding binding);

        /** Whether the type of a value that is bound so is its own to say, and is handed over with it. */
        default boolean typed(RenderedStatement.Binding binding) {
            return false;
        }

        /** Writes a place of the value numbered {@code n}, from 0, which is bound as {@code binding} says. */
        void value(SqlWriter w, int n, RenderedStatement.Binding binding);

        /** Writes the place of a key's text in a copy of a per-key region: the copy's own among those of every key, which are
         *  the value numbered {@code n}. */
        void key(SqlWriter w, int n);

        /** Writes the statement that takes {@code values}: {@code query}, and what stands about it. */
        void statement(SqlWriter w, List<RenderedStatement.Binding> values, SqlWriter.Piece query);
    }

    private final Naming naming;
    /** In the order they are named: last those that only a per-key region reads, the keys' among them, since nothing reads one
     *  where there is no key, and it can be left out. */
    private final List<RenderedStatement.Bind> values;
    /** How many of them are read whatever the keys are. */
    private final int always;

    private NamedValues(Naming naming, List<RenderedStatement.Bind> values, int always) {
        this.naming = naming;
        this.values = values;
        this.always = always;
    }

    /** Those of {@code statement}; null where it takes none but its own rows, or one that {@code naming} cannot name. */
    static @Nullable NamedValues of(RenderedStatement statement, Naming naming) {
        List<RenderedStatement.Bind> binds = statement.binds();
        // a set: a page's build finds what is twice in two streams joined within each of them alone
        Set<RenderedStatement.Bind> values = new LinkedHashSet<>();
        IntStream.range(0, binds.size()).filter(i -> statement.regions().stream()
                .noneMatch(r -> i >= r.firstBind() && i < r.firstBind() + r.bindCount())).mapToObj(binds::get).forEach(values::add);
        int always = values.size();
        values.addAll(binds);
        return values.stream().allMatch(v -> v.binding() instanceof RenderedStatement.Binding.Payload)
                || values.stream().anyMatch(v -> !naming.takes(v.binding())) ? null
                : new NamedValues(naming, List.copyOf(values), always);
    }

    private static boolean keys(RenderedStatement.Bind bind) {
        return bind.binding() instanceof RenderedStatement.Binding.Key;
    }

    /** Writes a place of {@code bind}'s value. */
    void write(SqlWriter w, RenderedStatement.Bind bind) {
        int n = values.indexOf(bind);
        if (n < 0) {
            throw new IllegalStateException("a statement rendered again takes a value that it did not take: " + bind);
        }
        if (keys(bind)) {
            naming.key(w, n);
        } else {
            naming.value(w, n, bind.binding());
        }
    }

    /** {@code query} written into {@code w}, a writer with these names, as the statement that takes them. */
    RenderedStatement.Named statement(SqlWriter w, SqlWriter.Piece query) {
        naming.statement(w, values.stream().map(RenderedStatement.Bind::binding).toList(), query);
        RenderedStatement written = w.statement();
        return new RenderedStatement.Named(written.sql(), IntStream.range(0, values.size()).mapToObj(this::handed).toList(), written.regions());
    }

    /** What the value numbered {@code n} is. */
    private RenderedStatement.Named.Value handed(int n) {
        RenderedStatement.Bind bind = values.get(n);
        return switch (bind.binding()) {
            case RenderedStatement.Binding.Key key -> new RenderedStatement.Named.Value.Keys(key.cell());
            case RenderedStatement.Binding.Payload rows -> new RenderedStatement.Named.Value.Payload(rows.json());
            case RenderedStatement.Binding.One one -> new RenderedStatement.Named.Value.Parameter(bind.parameter(), n >= always, naming.typed(one));
            case RenderedStatement.Binding.Array list -> new RenderedStatement.Named.Value.Parameter(bind.parameter(), n >= always, naming.typed(list));
            case RenderedStatement.Binding.Source source -> throw new IllegalStateException("a file's path has no name: " + source);
        };
    }
}
