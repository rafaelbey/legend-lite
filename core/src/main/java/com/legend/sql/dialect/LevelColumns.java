// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlUnion;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A source's columns as a database compiles them that writes a subquery's columns into every place that reads them,
 * level after level (Snowflake): by {@linkplain LevelReads#key name}, and one the source does not list.
 */
record LevelColumns(Map<String, Column> named, Column other) {

    /** Past any size that matters: a chain of levels left as they are doubles at each one. */
    private static final long MOST = 1L << 40;

    /** A column: its {@code size} in nodes, every level below written into it; the {@code sources} it is worked out
     *  from; and the levels a filter on it passes on its way to a table ({@code filtered}, by alias), null where it
     *  reaches none. */
    record Column(long size, Set<Object> sources, @Nullable Set<String> filtered) {

        boolean several() {
            return sources.size() > 1;
        }

        /** This column where {@code source} is one of its own, and {@code filters} says whether a filter goes on. */
        private Column of(Object source, boolean filters) {
            return new Column(size, Set.of(source), filters && !several() ? filtered : null);
        }

        private Column with(Column c) {
            return new Column(Math.min(MOST, size + c.size), union(sources, c.sources),
                    filtered == null || c.filtered == null ? null : union(filtered, c.filtered));
        }
    }

    /** A source that is written into no reader; {@code table}: whether a filter on its columns reads less of it. */
    static LevelColumns own(boolean table) {
        return new LevelColumns(Map.of(), new Column(1, Set.of(new Object()), table ? Set.of() : null));
    }

    /** A select's. Its groups, its windows, its distinct rows or a limit make it a source of its own, and a filter then
     *  goes on only where it keeps or drops each group, and each window's rows, whole. */
    static LevelColumns of(SqlSelect s, Map<String, LevelColumns> from) {
        List<SqlExpr.WindowCall> windows = new ArrayList<>();
        s.projections().forEach(p -> windows(p.expr(), windows));
        if (s.qualify() != null) {
            windows(s.qualify(), windows);
        }
        boolean limited = s.limit() != null || s.offset() != null || LevelsListed.oneRow(s);
        boolean own = limited || s.distinct() || !s.groupBy().isEmpty() || !windows.isEmpty();
        Object id = new Object();
        Map<String, Column> out = new LinkedHashMap<>();
        for (SqlSelect.Projection p : s.projections()) {
            if (p.outputName() instanceof String name) {
                Column c = column(p.expr(), from);
                out.put(LevelReads.key(name), !own ? c : c.of(id, !limited
                        && (s.groupBy().isEmpty() || s.groupBy().contains(p.expr()))
                        && windows.stream().allMatch(w -> w.partitionBy().contains(p.expr()))));
            }
        }
        return new LevelColumns(out, own(false).other());
    }

    /** A union's, by position: as large as its {@code branches}' together, under the first one's names. */
    static LevelColumns of(SqlUnion u, List<LevelColumns> branches) {
        Object id = new Object();
        Map<String, Column> out = new LinkedHashMap<>(branches.getFirst().named());
        out.replaceAll((name, c) -> c.of(id, u.all()));
        for (LevelColumns b : branches.subList(1, branches.size())) {
            Iterator<Column> columns = b.named().values().iterator();
            out.replaceAll((name, c) -> columns.hasNext() ? c.with(columns.next().of(id, u.all())) : c);
        }
        return new LevelColumns(out, own(false).other());
    }

    /** The lists {@code marker} explodes, as columns: an element comes from what its list does. */
    static LevelColumns exploded(SqlSelect marker, Map<String, LevelColumns> from) {
        Map<String, Column> out = new LinkedHashMap<>();
        LevelColumns own = own(false);
        for (SqlSelect.Projection p : marker.projections()) {
            Set<Object> sources = column(p.expr(), from).sources();
            out.put(LevelReads.key(ExplosionMarkers.markerColumn(p)),
                    new Column(1, sources.isEmpty() ? own.other().sources() : sources, null));
        }
        return new LevelColumns(out, own.other());
    }

    /** What {@code e} is, each column it reads of {@code from} as the database writes it there. */
    static Column column(SqlExpr e, Map<String, LevelColumns> from) {
        if (e instanceof SqlExpr.Column c) {
            LevelColumns source = c.table() == null ? null : from.get(c.table());
            return source == null ? new Column(1, Set.of(), null)
                    : source.named().getOrDefault(LevelReads.key(c.name()), source.other());
        }
        Column out = e instanceof SqlExpr.ScalarSubquery ? own(false).other() : new Column(1, Set.of(), Set.of());
        for (SqlExpr child : e.children()) {
            out = out.with(column(child, from));
        }
        return out;
    }

    /** These, read through the level {@code alias}. */
    LevelColumns through(String alias) {
        Map<String, Column> out = new LinkedHashMap<>(named);
        out.replaceAll((name, c) -> c.filtered() == null ? c
                : new Column(c.size(), c.sources(), union(c.filtered(), Set.of(alias))));
        return new LevelColumns(out, other);
    }

    /** The nodes that being written into every read of them adds, {@code times} how often each is read. */
    long added(Map<String, Integer> times) {
        long added = 0;
        for (Map.Entry<String, Column> c : named.entrySet()) {
            added = Math.min(MOST, added
                    + Math.max(0, times.getOrDefault(c.getKey(), 0) - 1) * (c.getValue().size() - 1));
        }
        return added;
    }

    private static void windows(SqlExpr e, List<SqlExpr.WindowCall> into) {
        if (e instanceof SqlExpr.WindowCall w) {
            into.add(w);
        }
        e.children().forEach(c -> windows(c, into));
    }

    private static <T> Set<T> union(Set<T> a, Set<T> b) {
        if (a.containsAll(b)) {
            return a;
        }
        Set<T> out = new HashSet<>(a);
        out.addAll(b);
        return out;
    }
}
