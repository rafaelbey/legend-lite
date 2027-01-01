// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.compiler.element.ModelContext;
import com.legend.model.DatabaseDefinition;
import com.legend.model.IngestDefinition;
import com.legend.protocol.Protocol;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * THE TOPICS A DATABASE'S STREAMS READ (docs/DESK_DATA_ROADMAP_2026_10_29.md B1, the user's go of 2026-11-14): each
 * dataset of an ingest read as a {@code Delta} in a message format ({@code JSON}, {@code Avro}: records, not files;
 * docs/DEPLOYMENT_DESIGN_2026_11_14.md §5, until the deployment's sources say the channel, its step 1) the database
 * reaches through its includes, as the topic its rows arrive on -- the
 * one fact the source side needs (the world's feed writes each table's rows to its topic; the door keeps each topic as
 * its dataset lands) and the one B2's generated program subscribes by. All of it is the model's: the topic is the
 * topic store's table the dataset reads ({@code |#>{tickerplant::Topics."tp.us-equities.trades.v3"}#}), or, for a
 * dataset whose columns are written out, the ingest's own topic -- its path, a dot for each {@code ::}, then the
 * dataset ({@code market.WorldStatus.world}); its columns are the landing table's, in its order, each with the type
 * the table declares it as, the milestoning columns the landing adds left out (a record carries none); a batch
 * milestoned dataset is a compacted topic, keyed by the dataset's key, its deletes marked by the
 * ingest's delete indicator; an appended one keeps its retention. Pulled and filed datasets are not topics (B3). A
 * topic name Kafka cannot take is refused by name.
 */
public final class IngestTopics {

    private IngestTopics() {
    }

    /** Kafka's topic names: letters, digits, dots, underscores and hyphens, at most 249. */
    private static final Pattern TOPIC = Pattern.compile("[A-Za-z0-9._-]{1,249}");

    /** A column of a topic's records: its name, and the type its landing table declares it as. Only a Deephaven
     *  server's road maps that to the Java type a Deephaven column holds it as (DH16: {@code Deephaven.columnJavaType},
     *  refusing a type none holds); a tab's own DuckDB lands every declared type, so a tab's deployment never asks. */
    public record Column(String name, com.legend.sql.SqlDdl.ColumnType type) {
    }

    /**
     * One topic: the landing table it feeds ({@code table}), the store its topic is a table of ({@code store}: the
     * topic store, or the ingest for its own topic -- the store a runtime binds to the topic's brokers), its name, its
     * records' columns, the key a compacted topic keeps each latest record of (empty: an appended topic), and an
     * appended topic's retention -- its latest {@code keepRows} records, or those of the last {@code keepFor} (an ISO
     * 8601 duration) -- null for none.
     */
    public record Topic(String table, String store, String topic, List<Column> columns, List<String> key,
            @com.legend.base.Nullable Long keepRows, @com.legend.base.Nullable String keepFor,
            @com.legend.base.Nullable Protocol.PIngestDeleteIndicator delete, String format) {
        public Topic {
            columns = List.copyOf(columns);
            key = List.copyOf(key);
        }
    }

    /** The topics {@code database}'s streams read, in its includes' order, each dataset's in its ingest's, asked through
     *  the planner's {@code deephaven} door ({@code topics}): what lite's Kafka door serves and the market world's feed
     *  writes (both phase 4's unit 2, docs/designs/2026-12-18-deephaven-landing-phase-4.md); a deployment reads each
     *  ingest's ({@link #ofIngest}). */
    public static List<Topic> of(ModelContext ctx, String database) {
        if (ctx.findDatabase(database).isEmpty()) {
            throw new IllegalArgumentException("the topics of " + database + ": the model declares no such Database");
        }
        List<Topic> topics = new ArrayList<>();
        ArrayDeque<String> next = new ArrayDeque<>(List.of(database));
        Set<String> seen = new HashSet<>();
        while (!next.isEmpty()) {
            String name = next.poll();
            if (!seen.add(name)) {
                continue;
            }
            var ingest = ctx.findIngest(name);
            if (ingest.isPresent()) {
                topics.addAll(ofIngest(ctx, ingest.get()));
                continue;
            }
            ctx.findDatabase(name).ifPresent(db -> next.addAll(db.includes()));
        }
        return topics;
    }

    /** A delivered dataset's file (docs/DEPLOYMENT_DESIGN_2026_11_14.md §11): its landing table, the ingest it is
     *  delivered to (the store a deployment's sources bind to a drop location), its format, its columns as the topics'
     *  are, the key its milestoned versions are kept by (empty: appended), and its ingest's delete indicator. */
    public record DeliveredFile(String table, String store, String format, List<Column> columns, List<String> key,
            @com.legend.base.Nullable Protocol.PIngestDeleteIndicator delete) {
        public DeliveredFile {
            columns = List.copyOf(columns);
            key = List.copyOf(key);
        }
    }

    /** Whether {@code ingest}'s datasets are files delivered to it: a {@code Snapshot} in a file format, no schedule
     *  (a pull's), each dataset's columns written out (the ingest is the contract, §4). A materialized view beside
     *  them is no delivery, and is passed by. */
    public static boolean receivesFiles(ModelContext ctx, IngestDefinition ingest) {
        Protocol.PIngestReadMode read = ingest.ingest().readMode();
        return read != null && read.kind().equals("Snapshot") && read.format() != null && ingest.ingest().schedule() == null
                && ingest.ingest().datasets().stream().filter(d -> !ctx.isView(d)).allMatch(d -> d.source()
                        instanceof Protocol.PIngestColumns);
    }

    /** The files {@code ingest}'s datasets are delivered as, in its order: none when it receives none. */
    public static List<DeliveredFile> filesOf(ModelContext ctx, IngestDefinition ingest) {
        List<DeliveredFile> out = new ArrayList<>();
        if (receivesFiles(ctx, ingest)) {
            Protocol.PIngestReadMode read = java.util.Objects.requireNonNull(ingest.ingest().readMode());
            for (Protocol.PIngestDataset d : ingest.ingest().datasets()) {
                if (ctx.isView(d)) {
                    continue;
                }
                Topic t = topic(ctx, ingest, d);
                out.add(new DeliveredFile(d.name(), ingest.qualifiedName(), java.util.Objects.requireNonNull(read.formatType()),
                        t.columns(), t.key(), read.deleteIndicator()));
            }
        }
        return out;
    }

    /** Whether {@code ingest}'s datasets arrive as records on topics: a {@code Delta} in a message format. */
    public static boolean readsTopics(IngestDefinition ingest) {
        Protocol.PIngestReadMode read = ingest.ingest().readMode();
        return read != null && read.kind().equals("Delta")
                && ("JSON".equals(read.formatType()) || "Avro".equals(read.formatType()));
    }

    /** The topics {@code ingest}'s datasets read, in its order: none when its rows do not arrive on topics. */
    public static List<Topic> ofIngest(ModelContext ctx, IngestDefinition ingest) {
        List<Topic> topics = new ArrayList<>();
        if (readsTopics(ingest)) {
            for (Protocol.PIngestDataset d : ingest.ingest().datasets()) {
                if (!ctx.isView(d)) {
                    topics.add(topic(ctx, ingest, d));
                }
            }
        }
        return topics;
    }

    /** What marks a row of {@code d} deleted as it lands on a live target, or null: refused by name where its field is none
     *  of {@code columns}, the only ones such a landing reads. */
    static Protocol.@com.legend.base.Nullable PIngestDeleteIndicator deletes(IngestDefinition ingest,
            Protocol.PIngestDataset d, List<String> columns) {
        Protocol.PIngestReadMode read = ingest.ingest().readMode();
        Protocol.PIngestDeleteIndicator delete = read == null ? null : read.deleteIndicator();
        if (delete != null && !columns.contains(delete.deleteField())) {
            throw new IllegalArgumentException("the ingest " + ingest.qualifiedName() + "'s dataset " + d.name()
                    + " has no column '" + delete.deleteField() + "', the field its ingest's delete indicator reads, and a"
                    + " live target reads its columns alone: write it as one of them");
        }
        return delete;
    }

    private static Topic topic(ModelContext ctx, IngestDefinition ingest, Protocol.PIngestDataset d) {
        String where = "the ingest " + ingest.qualifiedName() + "'s dataset " + d.name();
        IngestDefinition.TableRead read = IngestDefinition.tableRead(d);
        String name = read != null ? read.table() : ingest.qualifiedName().replace("::", ".") + "." + d.name();
        String store = read != null ? read.database() : ingest.qualifiedName();
        if (!TOPIC.matcher(name).matches()) {
            throw new IllegalArgumentException(where + " reads the topic '" + name + "', which is no Kafka topic's name"
                    + " (letters, digits, '.', '_' and '-', at most 249)");
        }
        DatabaseDefinition.TableDefinition table = ctx.findOwnTableDefinition(ingest.qualifiedName(), d.name())
                .orElseThrow(() -> new IllegalStateException(where + " makes no table"));
        if (ingest.keepsBusinessDates(d)) {
            throw new IllegalArgumentException(where + " " + IngestPlanner.NO_PERIODS);
        }
        String mode = ingest.writeModeOf(d);
        boolean keyed = "batch_milestoned".equals(mode);
        List<DatabaseDefinition.ColumnDefinition> own = table.columns().stream().filter(c -> !keyed
                || !com.legend.protocol.IngestWords.MILESTONES.contains(c.name())).toList();
        List<Column> columns = own.stream().map(c -> new Column(c.name(),
                com.legend.compiler.element.StoreCompiler.declaredType(c.dataType()))).toList();
        if (!keyed && !"append_only".equals(mode)) {
            throw new IllegalArgumentException(where + " lands " + (mode == null ? "by no write mode" : "as " + mode)
                    + ": a topic is appended (AppendOnly) or keyed, each key's versions kept (BatchMilestoned)");
        }
        Long rows = null;
        String duration = null;
        if (d.retention() != null) {
            switch (d.retention()) {
                case Protocol.PIngestLastRows r -> rows = r.rows();
                case Protocol.PIngestLast l -> duration = l.duration();
            }
        }
        Protocol.PIngestReadMode readMode = ingest.ingest().readMode();
        List<String> key = own.stream().filter(DatabaseDefinition.ColumnDefinition::primaryKey)
                .map(DatabaseDefinition.ColumnDefinition::name).toList();
        return new Topic(d.name(), store, name, columns, keyed ? key : List.of(), rows, duration,
                deletes(ingest, d, columns.stream().map(Column::name).toList()),
                readMode == null || readMode.format() == null ? "" : readMode.format().type());
    }
}
