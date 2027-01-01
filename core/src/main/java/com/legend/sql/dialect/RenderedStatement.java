// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;


import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A statement as a dialect renders it for execution with bound values: the SQL text with a {@code ?} placeholder for each
 * bound parameter, and the parameters in placeholder order ({@link SqlDialect#renderStatement}), each with how it is
 * bound (docs/EXECUTION_PLAN_BOUNDARY_2026_10_05.md §9, step 3).
 *
 * @param sql   the statement text, sent as it is: a placeholder is typed by its parameter's declared type when the
 *              statement is written (D1; the type hole the runner wrote into was deleted 2026-11-09, P4)
 * @param binds  one per {@code ?}, in order
 * @param sites the raise sites the render wrote into it, numbered 1..k as written ({@code AnsiSqlRenderer.raiseMessage},
 *               the one place a raise's text is written; phase D's Phase 2, raises as SITES, 2026-11-16): each token
 *               {@code LG#<n>} the text can raise is site {@code n} here, typed at the render, never read back out of
 *               the text
 * @param alone what it is sent beside where it goes alone ({@code SqlDialect.renderAlone}): each setting its request
 *               gives, by name; null where it does not
 * @param named the same rendered again with each value it takes named once ({@code SqlDialect.renderNamed}); null where that
 *               was not asked, or it takes none or one that has no name there
 */
public record RenderedStatement(String sql, List<Bind> binds, List<Region> regions,
        List<com.legend.sql.dialect.RaiseSite> sites, @com.legend.base.Nullable Map<String, String> alone,
        @com.legend.base.Nullable Named named) {

    public RenderedStatement {
        Objects.requireNonNull(sql, "sql");
        binds = List.copyOf(binds);
        regions = List.copyOf(regions);
        sites = List.copyOf(sites);
        for (int i = 0; i < sites.size(); i++) {
            if (sites.get(i).n() != i + 1) {
                throw new IllegalArgumentException("a statement's raise sites are numbered 1..k in order: site "
                        + sites.get(i).n() + " at " + (i + 1));
            }
        }
        Region.check(sql.length(), binds, regions, b -> b.binding() instanceof Binding.Key);
        if (alone != null) {
            alone = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(alone));
            if (!binds.isEmpty() || !regions.isEmpty()) {
                throw new IllegalArgumentException("a statement that goes alone holds every value it reads, and this one is"
                        + " handed " + binds.size() + " and written per key " + regions.size() + " times");
            }
        }
    }

    /** A statement that does not go alone, sent with its {@code ?}s. */
    public RenderedStatement(String sql, List<Bind> binds, List<Region> regions,
            List<com.legend.sql.dialect.RaiseSite> sites) {
        this(sql, binds, regions, sites, null, null);
    }

    /** A statement as a writer wrote it: the sites are added by the render that returns it
     *  ({@code AnsiSqlRenderer.renderStatement}). */
    public RenderedStatement(String sql, List<Bind> binds, List<Region> regions) {
        this(sql, binds, regions, List.of());
    }

    /** A statement with no per-key region. */
    public RenderedStatement(String sql, List<Bind> binds) {
        this(sql, binds, List.of());
    }

    /** This statement with the raise sites its render wrote ({@code AnsiSqlRenderer.collectingRaises}); a statement
     *  given sites twice is refused by name (its numbering is its render's, once). */
    public RenderedStatement raising(List<com.legend.sql.dialect.RaiseSite> written) {
        if (!sites.isEmpty() && !written.isEmpty()) {
            throw new IllegalStateException("a statement's raise sites are numbered by its one render, and this one"
                    + " already holds " + sites.size());
        }
        return new RenderedStatement(sql, binds, regions, sites.isEmpty() ? written : sites, alone, named);
    }

    /** This statement, going alone {@code beside} those settings. */
    RenderedStatement alone(Map<String, String> beside) {
        return new RenderedStatement(sql, binds, regions, sites, beside, named);
    }

    /** This statement, {@code by} name too. */
    RenderedStatement named(@com.legend.base.Nullable Named by) {
        return new RenderedStatement(sql, binds, regions, sites, alone, by);
    }

    /**
     * THE STATEMENT WITH EACH VALUE NAMED ONCE, for what takes one so where Java's driver takes one for every {@code ?}:
     * Python's Postgres driver, by its number, and a request of Snowflake's, by its place in a call. Its per-key regions
     * bind nothing: every key's text is one value, of which each copy reads its own.
     *
     * @param values in the order they are numbered, or handed over: last those that only a region reads
     */
    public record Named(String sql, List<Value> values, List<Region> regions) {
        public Named {
            Objects.requireNonNull(sql, "sql");
            values = List.copyOf(values);
            regions = List.copyOf(regions);
            Region.check(sql.length(), List.of(), regions, b -> false);
        }

        /** One of the values. */
        public sealed interface Value permits Value.Parameter, Value.Keys, Value.Payload {
            /** A declared parameter's: one, or its whole list; {@code perKey} where only a region reads it; {@code typed} where
             *  its type is handed over with it. */
            record Parameter(String name, boolean perKey, boolean typed) implements Value {
                public Parameter {
                    Objects.requireNonNull(name, "name");
                }
            }

            /** The text in one {@code cell} of every key's row, in the keys' order, as one list. */
            record Keys(int cell) implements Value {
            }

            /** The query's own rows, a {@code data:} source's: the plan's value. */
            record Payload(String json) implements Value {
                public Payload {
                    Objects.requireNonNull(json, "json");
                }
            }
        }
    }

    /**
     * A run of the statement written ONCE PER KEY of its plan's keys probe (the probe plan of a dynamic pivot,
     * 2026-10-20, docs/PLAN_PATH_PROGRAM_2026_10_17.md §9): the text {@code [start, end)}, which the runner writes once
     * for each key in the probe's order, {@code lead} before the first copy and {@code separator} between copies, the
     * key's position in the probe written at each of {@code counters} (positions in the statement, within the run),
     * and the {@code bindCount} placeholders from {@code firstBind} bound again in each copy (a key's cell from that
     * key's probe row). With no key the run is not written at all, {@code lead} with it, and {@code empty} stands in
     * its place; a null {@code empty} means the statement has no form without a key, which the runner refuses by name.
     * The runner writes only this text: the dialect wrote every character of it when the plan was made.
     */
    public record Region(int start, int end, String lead, String separator, @com.legend.base.Nullable String empty,
            int firstBind, int bindCount, List<Integer> counters) {
        public Region {
            Objects.requireNonNull(lead, "lead");
            Objects.requireNonNull(separator, "separator");
            counters = List.copyOf(counters);
            if (start < 0 || end < start) {
                throw new IllegalArgumentException("a per-key region [" + start + ", " + end + ")");
            }
            for (int at : counters) {
                if (at < start || at > end) {
                    throw new IllegalArgumentException("a key's position at " + at + " outside its region [" + start
                            + ", " + end + ")");
                }
            }
            if (firstBind < 0 || bindCount < 0) {
                throw new IllegalArgumentException("a per-key region's placeholders from " + firstBind + ", "
                        + bindCount + " of them");
            }
        }

        /** {@code regions} in order within a statement of {@code length}, each one's placeholders among {@code binds},
         *  and every placeholder {@code keyed} says binds a key's cell inside one: a key's cell outside a region has
         *  no key to bind, refused by name. */
        public static <B> void check(int length, List<B> binds, List<Region> regions,
                java.util.function.Predicate<B> keyed) {
            int previousEnd = 0;
            int previousBinds = 0;
            java.util.BitSet inRegion = new java.util.BitSet(binds.size());
            for (Region r : regions) {
                if (r.start() < previousEnd || r.end() > length) {
                    throw new IllegalArgumentException("per-key region [" + r.start() + ", " + r.end() + ") is not after"
                            + " the previous one (" + previousEnd + ") within the statement (" + length + ")");
                }
                if (r.firstBind() < previousBinds || r.firstBind() + r.bindCount() > binds.size()) {
                    throw new IllegalArgumentException("per-key region's placeholders " + r.firstBind() + ".."
                            + (r.firstBind() + r.bindCount()) + " are not after the previous region's (" + previousBinds
                            + ") among the statement's " + binds.size());
                }
                inRegion.set(r.firstBind(), r.firstBind() + r.bindCount());
                previousEnd = r.end();
                previousBinds = r.firstBind() + r.bindCount();
            }
            for (int i = 0; i < binds.size(); i++) {
                if (keyed.test(binds.get(i)) && !inRegion.get(i)) {
                    throw new IllegalArgumentException("placeholder " + (i + 1) + " binds a key's cell outside a per-key"
                            + " region: no key to bind");
                }
            }
        }
    }

    /** What one placeholder binds: a declared parameter's value, as {@code binding} says. */
    public record Bind(String parameter, Binding binding) {
        public Bind {
            Objects.requireNonNull(parameter, "parameter");
            Objects.requireNonNull(binding, "binding");
        }
    }

    /** How a placeholder is bound. */
    public sealed interface Binding permits Binding.One, Binding.Array, Binding.Key, Binding.Source, Binding.Payload {

        /** One value, as the caller's checked value is; an absent one a null of {@code nullType} (a
         *  {@code java.sql.JDBCType}'s name). {@code asText}: set where the placeholder is a date or date-time cast to the
         *  declared type's SQL type, which takes the value as its text (D1, P4). {@code declared}: the parameter's kind
         *  where each database types it by that ({@link com.legend.sql.SqlExpr.PlanParam}), else null. */
        record One(String nullType, @com.legend.base.Nullable AsText asText,
                com.legend.sql.@com.legend.base.Nullable DeclaredKind declared) implements Binding {
            public One {
                Objects.requireNonNull(nullType, "nullType");
            }

            /** A value whose {@code nullType} is its type. */
            public One(String nullType, @com.legend.base.Nullable AsText asText) {
                this(nullType, asText, null);
            }
        }

        /** The parameter's whole list, as one array of {@code elementSqlType} (the target's form of a list);
         *  {@code fraction} the digits of a second its database keeps of a date's or date-time's element, null where it
         *  keeps every digit or the elements are no date (S181). */
        record Array(String elementSqlType, @com.legend.base.Nullable Integer fraction) implements Binding {
            public Array {
                Objects.requireNonNull(elementSqlType, "elementSqlType");
            }
        }

        /** A key's cell (a per-key region's placeholder, {@link Region}): the probe row's {@code cell} of the key the
         *  region's copy is of, bound as text; it names no declared parameter. */
        record Key(int cell) implements Binding {
            public Key {
                if (cell < 0) {
                    throw new IllegalArgumentException("a key's cell " + cell);
                }
            }
        }

        /** A live source's location as its model declares it (a {@code file:} URL), the runner's to bind as the path
         *  it admits (L6, 2026-11-10). */
        record Source(String location) implements Binding {
            public Source {
                Objects.requireNonNull(location, "location");
            }
        }

        /** A {@code data:} payload's one JSON array, bound as its text to the placeholder of a statement that splits it
         *  itself (the dialect's {@code deliver}, 2026-11-11): the plan's value, never written into the statement. */
        record Payload(String json) implements Binding {
            public Payload {
                Objects.requireNonNull(json, "json");
            }
        }
    }

    /** A date or date-time value bound as its TEXT to a placeholder cast to its declared type's SQL type: the drivers
     *  pass no digit finer than a microsecond alike (DuckDB's cuts it, Postgres's rounds it; probes/timestamp-results.txt).
     *  {@code fraction}: the digits of a second the slot keeps, a value of more refused by the statement's own raise,
     *  which the dialect writes around the placeholder (S181, A7, 2026-11-10: never cut); null for all nine. The plan's
     *  binding carries no count: the runner sends every digit. */
    public record AsText(@com.legend.base.Nullable Integer fraction) {
        public AsText {
            if (fraction != null && (fraction < 0 || fraction > 9)) {
                throw new IllegalArgumentException("a second's fraction of " + fraction + " digits");
            }
        }
    }
}
