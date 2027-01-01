// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.DialectCapability;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A DEPLOYMENT'S PLAN FOR A DEEPHAVEN SERVER, AS DATA (docs/DEPLOYMENT_DESIGN_2026_11_14.md §9; G4: the plan is data,
 * never code): each table the server lands -- its source (a topic on its brokers, or a delivered file at its URL) and
 * format, its columns with the Java
 * types a Deephaven column holds them as (DH16's), and how it keeps its rows -- for lite's one fixed, versioned loader
 * (phase 4's unit 3, docs/designs/2026-12-18-deephaven-landing-phase-4.md; {@link #VERSION}), which reads it and makes
 * each table. It
 * replaced the generated Groovy startup program (the user, 2026-11-15: "putting groovy code in the plan which does not
 * seem like the right way forward").
 *
 * <p>What Deephaven can land is decided here, the dialect's part: a table name, a column name, a key and a delete
 * field are identifiers; a topic is a Kafka topic's name; the brokers a list of {@code host:port}; the format JSON (an
 * Avro topic is refused by name until production's registry lands); an appended table keeps its latest rows (a ring)
 * or all of them, a span of time refused by name; a milestoned table keeps its current version a key (each key's last
 * record, its milestoning columns filled: §5's live column), its delete indicator's values holding no quote. So the
 * loader never meets a name or a value it would have to check. After its tables, the server's materialized views
 * (docs/designs/2026-12-24-materialized-views-and-availability.md, "The tab and Deephaven"): each the request the
 * planner wrote for the view's function, which the loader sends to its own server at every start; then its data
 * products' access points (docs/designs/2026-12-23-access-points-as-views.md), made as the views are.
 */
public final class DeephavenLoad {

    private DeephavenLoad() {
    }

    /** The loader version a plan is read by: the loader refuses a plan of any other. */
    public static final int VERSION = 3;

    /** What a plan names itself, so the loader refuses any other document. */
    public static final String KIND = "legend.deephaven.load";

    /** A live batch id's partition prefix: {@code partition × 10^12 + offset}, one partition's offsets below it (§5). */
    public static final long PARTITION_PREFIX = 1_000_000_000_000L;

    /** A column of a table: its name and the Java type a Deephaven column holds it as (DH16's). */
    public record Column(String name, String type) {
    }

    /** How a table keeps its rows: an appended table's latest {@code rows} ({@link Rows}) or all of them
     *  ({@link All}); a milestoned table's current version a key ({@link Current}). */
    public sealed interface Keep permits Rows, All, Current {
    }

    /** {@code LastRows(n)}: a ring of n rows. */
    public record Rows(long rows) implements Keep {
    }

    /** {@code all}: every row appended. */
    public record All() implements Keep {
    }

    /** {@code current}: each key's latest record, its milestoning columns filled, its delete indicator's keys gone. */
    public record Current(List<String> key, HostOperation.Milestones milestones,
            HostOperation.@com.legend.base.Nullable DeleteWhen delete) implements Keep {
        public Current {
            key = List.copyOf(key);
        }
    }

    /** Where a table's rows come from: a topic on its brokers, or a delivered file at its URL. */
    public sealed interface Source permits Topic, File {
    }

    /** A topic, read from its beginning on {@code brokers}. */
    public record Topic(String topic, String brokers) implements Source {
    }

    /** A delivered file (docs/DEPLOYMENT_DESIGN_2026_11_14.md §11), read whole at the server's start: its rows the
     *  server's first landing of that delivery. */
    public record File(String url) implements Source {
    }

    /** One table the server lands: its name, where its rows come from and in what format, its columns, how it keeps its
     *  rows. */
    public record Table(String name, Source source, String format, List<Column> columns, Keep keep) {
        public Table {
            columns = List.copyOf(columns);
        }
    }

    /**
     * One materialized view the server makes once its tables are made, and makes again at every start: its name; the
     * request that computes it, the wire's own bytes in base64 as the planner wrote them for the view's function, and
     * the place of each id in them, where the loader writes the number it holds each exported table under, the last
     * the view itself; its columns as the server holds them; the views it reads, each made before it; and, for a view
     * kept by key, the milestoning columns the loader fills as it fills a milestoned table's. One the loader could not
     * make of these is refused by name as it is written, so that the refusal is said of that view alone.
     */
    public record View(String name, String request, List<Integer> ids, List<Column> columns, List<String> reads,
            HostOperation.@com.legend.base.Nullable Milestones milestones) {
        public View {
            ids = List.copyOf(ids);
            columns = List.copyOf(columns);
            reads = List.copyOf(reads);
            String where = "the view " + name;
            answered(name, where);
            int length;
            try {
                length = java.util.Base64.getDecoder().decode(request).length;
            } catch (IllegalArgumentException e) {
                throw new DialectCapability(where + "'s request is not base64");
            }
            if (ids.isEmpty()) {
                throw new DialectCapability(where + "'s request exports no table: its last export is the view");
            }
            for (int at : ids) {
                if (at < 1 || at + 4 > length) {
                    throw new DialectCapability(where + "'s request has no place for an id at " + at);
                }
            }
            for (Column c : columns) {
                answered(c.name(), where + "'s column");
                if (!HELD.contains(c.type())) {
                    throw new DialectCapability(where + ": its column " + c.name() + " is held as " + c.type()
                            + ", which no Deephaven column holds");
                }
            }
            if (milestones != null) {
                for (String n : List.of(milestones.digest(), milestones.batchIn(), milestones.batchOut())) {
                    DeephavenLoad.name(n, where + "'s milestoning column");
                }
            }
        }

        /** {@code name}, refused where the view's own request would answer it under another ({@link
         *  DeephavenBatch#answers}): the server then holds no such name to read back. */
        private static void answered(String name, String where) {
            DeephavenLoad.name(name, where);
            if (!DeephavenBatch.answers(name)) {
                throw unnamed(name, where);
            }
        }
    }

    /** An access point of a data product the deployment deploys that its server makes no table of, and why. */
    public record Unmade(String accessPoint, String why) {
    }

    /** A checked plan: the deployment it renders, its tables in their order, its views, each after the views it reads
     *  (a data product's access points after the materialized ones), and the access points it makes none of, which the
     *  loader says in the server's log. */
    public record Plan(String deployment, List<Table> tables, List<View> views, List<Unmade> unmade) {
        public Plan {
            tables = List.copyOf(tables);
            views = List.copyOf(views);
            unmade = List.copyOf(unmade);
        }

        /** The plan as the loader reads it: maps, lists, strings and numbers (the boundary writes it as JSON). */
        public Map<String, Object> data() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", KIND);
            m.put("version", VERSION);
            m.put("deployment", deployment);
            List<Object> ts = new ArrayList<>();
            for (Table t : tables) {
                ts.add(table(t));
            }
            m.put("tables", ts);
            List<Object> vs = new ArrayList<>();
            for (View v : views) {
                vs.add(view(v));
            }
            m.put("views", vs);
            m.put("unmade", unmade.stream().map(u -> Map.of("accessPoint", u.accessPoint(), "why", u.why())).toList());
            return m;
        }

        private static Map<String, Object> view(View v) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", v.name());
            m.put("request", v.request());
            m.put("ids", v.ids());
            List<Object> cs = new ArrayList<>();
            for (Column c : v.columns()) {
                cs.add(Map.of("name", c.name(), "type", c.type()));
            }
            m.put("columns", cs);
            m.put("reads", v.reads());
            HostOperation.Milestones ms = v.milestones();
            if (ms != null) {
                // a view's rows are made at the server's start: its one batch, as a delivered file's first delivery
                m.put("milestones", milestones(ms, false));
            }
            return m;
        }

        /** A milestoned table's three columns as the loader fills them: a record's batch its partition-prefixed
         *  offset where its rows come {@code fromATopic}, else the first. */
        private static Map<String, Object> milestones(HostOperation.Milestones ms, boolean fromATopic) {
            Map<String, Object> mm = new LinkedHashMap<>();
            mm.put("digest", ms.digest());
            mm.put("batchIn", ms.batchIn());
            mm.put("batchOut", ms.batchOut());
            mm.put("openBatch", ms.openBatch());
            if (fromATopic) {
                mm.put("partitionPrefix", PARTITION_PREFIX);
            } else {
                mm.put("delivery", 1);
            }
            return mm;
        }

        private static Map<String, Object> table(Table t) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", t.name());
            m.put("source", switch (t.source()) {
                case Topic tp -> Map.of("kind", "topic", "topic", tp.topic(), "brokers", tp.brokers());
                case File f -> Map.of("kind", "file", "url", f.url());
            });
            m.put("format", t.format());
            List<Object> cs = new ArrayList<>();
            for (Column c : t.columns()) {
                cs.add(Map.of("name", c.name(), "type", c.type()));
            }
            m.put("columns", cs);
            Map<String, Object> keep = new LinkedHashMap<>();
            switch (t.keep()) {
                case Rows r -> {
                    keep.put("kind", "rows");
                    keep.put("rows", r.rows());
                }
                case All a -> keep.put("kind", "all");
                case Current c -> {
                    keep.put("kind", "current");
                    keep.put("key", c.key());
                    // a record's batch its partition-prefixed offset; a delivered file's, its delivery (the first)
                    keep.put("milestones", milestones(c.milestones(), t.source() instanceof Topic));
                    HostOperation.DeleteWhen d = c.delete();
                    if (d != null) {
                        keep.put("delete", Map.of("field", d.field(), "values", d.values()));
                    }
                }
            }
            m.put("keep", keep);
            return m;
        }
    }

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern TOPIC = Pattern.compile("[A-Za-z0-9._-]{1,249}");
    private static final Pattern SERVERS = Pattern.compile("[A-Za-z0-9._:,-]+");
    private static final Pattern FILE_URL = Pattern.compile("file:/[A-Za-z0-9._/~-]+");

    /** The Java types a topic's JSON is read as (the loader's {@code READ}): a day read as text, made a date there. A
     *  whole number a long and a float a double, never narrower (D14, ruled 2026-12-11: a column's null on Deephaven is
     *  its type's minimum, so lite makes no column that could not hold its store's values). */
    private static final java.util.Set<String> READ = java.util.Set.of("java.lang.String", "java.time.LocalDate",
            "double", "long", "java.lang.Boolean", "java.time.Instant");

    /** {@code tables} and {@code views} checked as what Deephaven lands, as {@code deployment}'s plan, with the access
     *  points it makes none of ({@code unmade}); refused by name where it cannot. */
    public static Plan plan(String deployment, List<Table> tables, List<View> views, List<Unmade> unmade) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Table t : tables) {
            check(t);
            if (!names.add(t.name())) {
                throw new DialectCapability("the table " + t.name() + " is landed twice on one Deephaven server");
            }
        }
        for (View v : views) {
            for (String read : v.reads()) {
                if (!names.contains(read)) {
                    throw new DialectCapability("the view " + v.name() + " reads " + read + ", which the plan makes"
                            + " after it or not at all");
                }
            }
            if (!names.add(v.name())) {
                throw new DialectCapability("the view " + v.name() + " is landed twice on one Deephaven server, or"
                        + " beside a table of its name");
            }
        }
        return new Plan(deployment, tables, views, unmade);
    }

    /** The Java types a view's column is held as: every type a Deephaven column holds a declared column as. */
    private static final java.util.Set<String> HELD = java.util.Set.of("java.lang.String", "java.time.LocalDate",
            "java.time.LocalTime", "double", "long", "java.lang.Boolean", "java.time.Instant", "java.math.BigDecimal");

    private static void check(Table t) {
        String where = switch (t.source()) {
            case Topic tp -> "the table " + t.name() + " (topic " + tp.topic() + ")";
            case File f -> "the table " + t.name() + " (file " + f.url() + ")";
        };
        name(t.name(), where);
        switch (t.source()) {
            case Topic tp -> {
                if (!TOPIC.matcher(tp.topic()).matches()) {
                    throw new DialectCapability(where + ": '" + tp.topic() + "' is no Kafka topic's name");
                }
                if (!SERVERS.matcher(tp.brokers()).matches()) {
                    throw new DialectCapability(where + ": '" + tp.brokers() + "' is no list of brokers (host:port, ...)");
                }
                if (!"JSON".equals(t.format())) {
                    throw new DialectCapability(where + " is read from the " + t.format() + " topic: only a JSON topic"
                            + " is landed on Deephaven yet");
                }
            }
            case File f -> {
                if (!FILE_URL.matcher(f.url()).matches()) {
                    throw new DialectCapability(where + ": '" + f.url() + "' is no file URL a server reads here"
                            + " (file:/..., letters, digits, '.', '_', '-', '~' and '/')");
                }
                if (!"CSV".equals(t.format())) {
                    throw new DialectCapability(where + " is a " + t.format() + " file: only a CSV file is landed on"
                            + " Deephaven yet");
                }
            }
        }
        for (Column c : t.columns()) {
            name(c.name(), where + "'s column");
            if (!READ.contains(c.type())) {
                throw new DialectCapability(where + ": its column " + c.name() + " is held as " + c.type()
                        + ", which no topic is read as yet");
            }
        }
        if (t.keep() instanceof Current c) {
            for (String k : c.key()) {
                name(k, where + "'s key");
            }
            HostOperation.Milestones m = c.milestones();
            for (String n : List.of(m.digest(), m.batchIn(), m.batchOut())) {
                name(n, where + "'s milestoning column");
            }
            HostOperation.DeleteWhen d = c.delete();
            if (d != null) {
                name(d.field(), where + "'s delete indicator");
                for (String v : d.values()) {
                    if (v.indexOf('`') >= 0 || v.indexOf('\'') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\\') >= 0) {
                        throw new DialectCapability(where + ": the delete value '" + v + "' holds a quote");
                    }
                }
            }
        }
        if (t.keep() instanceof Rows r && (r.rows() < 1 || r.rows() > Integer.MAX_VALUE)) {
            throw new DialectCapability(where + " keeps LastRows(" + r.rows() + "): a ring holds 1 to "
                    + Integer.MAX_VALUE + " rows");
        }
    }

    private static void name(String name, String where) {
        if (!IDENTIFIER.matcher(name).matches()) {
            throw unnamed(name, where);
        }
    }

    private static DialectCapability unnamed(String name, String where) {
        return new DialectCapability(where + ": '" + name + "' is no name a Deephaven table or column takes here");
    }
}
