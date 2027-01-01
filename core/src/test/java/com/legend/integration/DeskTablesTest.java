// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.model.DatabaseDefinition;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * THE DESK'S TABLES, AS THE TRADING STORE OFFERS THEM (docs/DESK_DATA_ROADMAP_2026_10_29.md A2): the twenty tables the
 * trading desk reads, each column's name, type, key and NOT NULL as {@code store::DB} reaches it, held to a snapshot
 * of that shape ({@code desk-tables.tsv}): the desk's tables as its ingests land them, each batch milestoned one with
 * its three LAKE_ columns. It is not the shape {@code main}'s hand-written tables had before the ingests: they had no
 * LAKE_ columns, nor a quote's sizes, an option's instrument or an order's trader and book, and three of the twenty
 * were not there. A change to the ingests or to the tables they read that changes what the desk reads fails here,
 * naming the table; a change that is meant takes a new snapshot, which this test writes beside its outputs.
 */
class DeskTablesTest {

    /** The tables the desk reads: the twenty datasets of the nine ingests in 29-desk-sources.pure. */
    static final List<String> TABLES = List.of("EXCHANGE", "SECTOR", "INSTRUMENT", "EQUITY", "MARKET_QUOTE",
            "MARKET_TRADE", "NEWS_STORY", "BUSINESS_UNIT", "TRADER", "BOOK", "DESK", "OPTION", "POSITION", "RISK_LIMIT",
            "COUNTERPARTY", "TRADE_ORDER", "EXECUTION", "ORDER_ROUTE", "FX_RATE", "RFQ");

    /** Each table's columns as the store offers them: one line a column, {@code TABLE COLUMN TYPE key notNull}. */
    static String offered(ModelContext ctx) {
        StringBuilder b = new StringBuilder();
        for (String table : TABLES) {
            DatabaseDefinition.TableDefinition t = ctx.findTableDefinition("store::DB", table).orElseThrow(
                    () -> new AssertionError("store::DB offers no table " + table));
            for (DatabaseDefinition.ColumnDefinition c : t.columns()) {
                b.append(table).append('\t').append(c.name()).append('\t').append(c.dataType()).append('\t')
                        .append(c.primaryKey() ? "key" : "-").append('\t').append(c.notNull() ? "not-null" : "-")
                        .append('\n');
            }
        }
        return b.toString();
    }

    @Test
    void theStoreOffersTheDesksTablesAsBefore() throws Exception {
        String snapshot;
        try (InputStream in = DeskTablesTest.class.getResourceAsStream("/desk-tables.tsv")) {
            snapshot = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String offered = offered(Compiler.compileModel(StressCorpus.model()));
        // what it offers, beside the test's outputs: the snapshot to take when a change of the tables is meant
        java.nio.file.Files.createDirectories(com.legend.testing.TestOutputs.dir());
        java.nio.file.Files.writeString(com.legend.testing.TestOutputs.file("desk-tables.tsv"), offered);
        assertEquals(snapshot, offered);
    }
}
