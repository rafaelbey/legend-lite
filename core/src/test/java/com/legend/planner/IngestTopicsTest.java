// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.sql.SqlDdl;
import com.legend.sql.dialect.Deephaven;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE TOPICS A DATABASE'S STREAMS READ (docs/DESK_DATA_ROADMAP_2026_10_29.md B1): each Stream dataset the database
 * reaches through its includes is a topic named as the topic store's table it reads, or the ingest's own for columns
 * written out; its columns the landing table's with their declared types (a Deephaven server's road maps them to the
 * Java types its columns hold); keyed when it lands latest by key, its retention kept when appended. A pull is no
 * topic; a name Kafka cannot take is refused by name.
 */
class IngestTopicsTest {

    private static final String MODEL = """
            ###Relational
            Database t::Topics
            (
                Table "tp.trades.v1" (ID VARCHAR(20) PRIMARY KEY, AT TIMESTAMP, PX DOUBLE, N INTEGER, ODD BIT, DAY DATE)
                Table "tp.quotes.v1" (SYM VARCHAR(8) PRIMARY KEY, BID DOUBLE)
            )
            Database t::Master
            (
                Table NAMES_V (SYM VARCHAR(8) PRIMARY KEY, NAME VARCHAR(40))
            )

            ###Lakehouse
            Ingest t::Feed Delta<JSON>
            [
              TRADES( |#>{t::Topics."tp.trades.v1"}# ) writeMode=AppendOnly retention=LastRows(500);
              QUOTES( |#>{t::Topics."tp.quotes.v1"}# ) writeMode=BatchMilestoned;
            ]
            Ingest t::Status Delta<JSON>
            [
              status( item: Varchar(16)[1], state: Varchar(16)[1] ) pk=[ item ] writeMode=BatchMilestoned;
            ]
            Ingest t::Names Snapshot writeMode=BatchMilestoned schedule=Daily('06:00', 'America/New_York')
            [
              NAMES( |#>{t::Master.NAMES_V}# ) pk=[ SYM ];
            ]

            ###Relational
            Database t::DB
            (
              include Ingest t::Feed
              include Ingest t::Status
              include Ingest t::Names
            )
            """;

    @Test
    void eachStreamDatasetIsATopicAndAPullIsNone() {
        List<IngestTopics.Topic> topics = IngestTopics.of(com.legend.Compiler.compileModel(MODEL), "t::DB");
        assertEquals(List.of("tp.trades.v1", "tp.quotes.v1", "t.Status.status"),
                topics.stream().map(IngestTopics.Topic::topic).toList());
        IngestTopics.Topic trades = topics.get(0);
        assertEquals("TRADES", trades.table());
        assertEquals("t::Topics", trades.store(), "the topic store its brokers are bound to");
        assertEquals("t::Status", topics.get(2).store(), "the ingest's own topic: the ingest");
        assertEquals(List.of(new IngestTopics.Column("ID", new SqlDdl.ColumnType.Sized("VARCHAR", 20)),
                new IngestTopics.Column("AT", new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.TIMESTAMP)),
                new IngestTopics.Column("PX", new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.DOUBLE)),
                new IngestTopics.Column("N", new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.INTEGER)),
                new IngestTopics.Column("ODD", new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.BIT)),
                new IngestTopics.Column("DAY", new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.DATE))),
                trades.columns(), "each column as its landing table declares it");
        // on a Deephaven server's road, the Java type its column holds: a whole number a long, whatever the store's
        // width (plan D14, ruled 2026-12-11: "simplify to long and double"; the store's INTEGER was an int until then)
        assertEquals(List.of("java.lang.String", "java.time.Instant", "double", "long", "java.lang.Boolean",
                "java.time.LocalDate"), trades.columns().stream()
                        .map(c -> Deephaven.columnJavaType(c.type(), "TRADES." + c.name())).toList());
        assertEquals(List.of(), trades.key(), "appended: no key a topic keeps the latest of");
        assertEquals(500L, trades.keepRows());
        IngestTopics.Topic quotes = topics.get(1);
        assertEquals(List.of("SYM"), quotes.key(), "batch milestoned: a compacted topic, by the read table's key");
        assertEquals(null, quotes.keepRows());
        assertEquals(List.of("item"), topics.get(2).key());
        assertEquals(List.of("item", "state"), topics.get(2).columns().stream().map(IngestTopics.Column::name).toList(),
                "a record carries no milestoning column");
    }

    @Test
    void whatNoTopicCanBringIsRefusedByName() {
        var refused = assertThrows(IllegalArgumentException.class, () -> IngestTopics.of(com.legend.Compiler
                .compileModel(MODEL.replace("\"tp.quotes.v1\"", "\"tp quotes\"")), "t::DB"));
        assertTrue(refused.getMessage().contains("reads the topic 'tp quotes', which is no Kafka topic's name"),
                refused.getMessage());
        var beside = assertThrows(IllegalArgumentException.class, () -> IngestTopics.of(com.legend.Compiler
                .compileModel(MODEL.replace("Ingest t::Status Delta<JSON>", "Ingest t::Status Delta<JSON>"
                        + " deleteIndicator=DeleteIndicator(deleteField='op', deleteValues=['D'])")), "t::DB"));
        assertTrue(beside.getMessage().contains("the ingest t::Status's dataset status has no column 'op', the field its"
                + " ingest's delete indicator reads, and a live target reads its columns alone"), beside.getMessage());
        var none = assertThrows(IllegalArgumentException.class,
                () -> IngestTopics.of(com.legend.Compiler.compileModel(MODEL), "t::Nope"));
        assertTrue(none.getMessage().contains("declares no such Database"), none.getMessage());
    }
}
