// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.door.ModelFromText;
import com.legend.model.AuthenticationSpec;
import com.legend.model.ConnectionDefinition;
import com.legend.model.ConnectionSpecification;
import com.legend.protocol.ModelReader;
import com.legend.protocol.ProtocolEmitter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Kafka connection (docs/DEEPHAVEN_TABLES_AND_SOURCES_2026_10_29.md §4.6, the desk roadmap's B2): {@code type: Kafka}
 * and the {@code Kafka} specification -- a topic store's brokers, its records' format, an Avro topic's schema registry
 * -- a DECLARED lite extension, as SQLite's is. lite's dialect reads it; legend-engine's refuses each word by name;
 * its JSON is lite's own; no query runs on it, so no dialect exists for it, said by name.
 *
 * <p>Its two siblings likewise (docs/DEPLOYMENT_DESIGN_2026_11_14.md §9, §11): a drop location ({@code Files}) and a
 * simulated source ({@code Simulated}). That a source's type and its specification go together is the database
 * registry's to say, where a runtime's connections are read (the planner's {@code SourceConnectionsInARuntimeTest}):
 * the model language carries both and decides nothing by either. SQLite's JSON is lite's own too
 * (docs/ONE_CONNECTION_DESK_2026_10_28.md D1).
 */
class KafkaConnectionTest {

    private static String connection(String type, String specification) {
        return "###Connection\n"
                + "RelationalDatabaseConnection demo::TickerPlant\n"
                + "{\n"
                + "  store: tickerplant::Topics;\n"
                + "  type: " + type + ";\n"
                + "  specification: " + specification + ";\n"
                + "  auth: Test;\n"
                + "}\n";
    }

    private static final String SPEC = "Kafka { bootstrapServers: '127.0.0.1:19092'; }";
    private static final String TEXT = connection("Kafka", SPEC);

    private static void refusedNaming(String text, GrammarLevel dialect, String message) {
        ParseException e = assertThrows(ParseException.class, () -> ModelFromText.parse(text, dialect));
        assertTrue(String.valueOf(e.getMessage()).contains(message), e.getMessage());
    }

    @Test
    void litesDialectReadsTheConnection() {
        ConnectionDefinition c = (ConnectionDefinition) ModelFromText.parse(TEXT, GrammarLevel.LEGEND_LITE).elements()
                .get(0);
        assertEquals(new ConnectionDefinition("demo::TickerPlant", "tickerplant::Topics",
                ConnectionDefinition.DatabaseType.Kafka,
                new ConnectionSpecification.Kafka("127.0.0.1:19092", null),
                new AuthenticationSpec.TestAuth()), c);
        ConnectionDefinition avro = (ConnectionDefinition) ModelFromText.parse(connection("Kafka",
                "Kafka { bootstrapServers: 'k1:9093,k2:9093'; schemaRegistry: 'https://schemas'; }"),
                GrammarLevel.LEGEND_LITE).elements().get(0);
        assertEquals(new ConnectionSpecification.Kafka("k1:9093,k2:9093", "https://schemas"),
                avro.specification());
    }

    @Test
    void theEnginesDialectRefusesEachWord() {
        refusedNaming(TEXT, GrammarLevel.LEGEND_ENGINE, "Unknown database type 'Kafka'");
        refusedNaming(connection("Postgres", SPEC), GrammarLevel.LEGEND_ENGINE, "unsupported datasource specification: Kafka");
    }

    @Test
    void theBrokersAreRequired_aFormatIsTheReadModesAndAnyOtherKeyRefusedByName() {
        refusedNaming(connection("Kafka", "Kafka { }"), GrammarLevel.LEGEND_LITE, "Kafka needs bootstrapServers");
        refusedNaming(connection("Kafka", "Kafka { bootstrapServers: 'k:9092'; format: Json; }"), GrammarLevel.LEGEND_LITE,
                "a topic's format is its ingest's read mode's");
        refusedNaming(connection("Kafka", "Kafka { bootstrapServers: 'k:9092'; topic: 'x'; }"),
                GrammarLevel.LEGEND_LITE, "unknown Kafka key: topic");
    }

    @Test
    void itsJsonIsLitesOwn_readBackTheSame() {
        String bare = PmcdParser.parseDocument(TEXT, false, GrammarLevel.LEGEND_LITE);
        assertTrue(bare.contains("{\"_type\":\"kafka\",\"bootstrapServers\":\"127.0.0.1:19092\"}"),
                bare);
        String json = PmcdParser.parseDocument(TEXT, true, GrammarLevel.LEGEND_LITE);
        assertEquals(json, ProtocolEmitter.emit(ModelReader.read(
                com.legend.json.Json.parse(json, new com.legend.json.Json.Config(4096)))));
        // legend-engine's jsonToGrammar refusing it by name is the edge's (main's K2, 2026-11-18): PureV1ApiTest
    }

    private static final String FILES = "Files { location: 'file:///drop/positions/'; }";
    private static final String SIMULATED = "Simulated { world: 'market'; }";

    @Test
    void aDropLocationAndASimulatedSource_litesDialectReadsEach() {
        ConnectionDefinition files = (ConnectionDefinition) ModelFromText.parse(connection("Files", FILES),
                GrammarLevel.LEGEND_LITE).elements().get(0);
        assertEquals(ConnectionDefinition.DatabaseType.Files, files.databaseType());
        assertEquals(new ConnectionSpecification.Files("file:///drop/positions/"), files.specification());
        ConnectionDefinition simulated = (ConnectionDefinition) ModelFromText.parse(connection("Simulated", SIMULATED),
                GrammarLevel.LEGEND_LITE).elements().get(0);
        assertEquals(ConnectionDefinition.DatabaseType.Simulated, simulated.databaseType());
        assertEquals(new ConnectionSpecification.Simulated("market"), simulated.specification());
    }

    @Test
    void aDropLocationAndASimulatedSource_theEnginesDialectRefusesEachWord() {
        refusedNaming(connection("Files", FILES), GrammarLevel.LEGEND_ENGINE, "Unknown database type 'Files'");
        refusedNaming(connection("Postgres", FILES), GrammarLevel.LEGEND_ENGINE,
                "unsupported datasource specification: Files");
        refusedNaming(connection("Simulated", SIMULATED), GrammarLevel.LEGEND_ENGINE,
                "Unknown database type 'Simulated'");
        refusedNaming(connection("Postgres", SIMULATED), GrammarLevel.LEGEND_ENGINE,
                "unsupported datasource specification: Simulated");
    }

    @Test
    void aDropLocationAndASimulatedSource_theirJsonIsLitesOwn_readBackTheSame() {
        String files = PmcdParser.parseDocument(connection("Files", FILES), false, GrammarLevel.LEGEND_LITE);
        assertTrue(files.contains("{\"_type\":\"files\",\"location\":\"file:///drop/positions/\"}"), files);
        String simulated = PmcdParser.parseDocument(connection("Simulated", SIMULATED), false,
                GrammarLevel.LEGEND_LITE);
        assertTrue(simulated.contains("{\"_type\":\"simulated\",\"world\":\"market\"}"), simulated);
        for (String text : new String[] {connection("Files", FILES), connection("Simulated", SIMULATED)}) {
            String json = PmcdParser.parseDocument(text, true, GrammarLevel.LEGEND_LITE);
            assertEquals(json, ProtocolEmitter.emit(ModelReader.read(
                    com.legend.json.Json.parse(json, new com.legend.json.Json.Config(4096)))));
        }
    }

    private static final String ICEBERG = "Iceberg { uri: 'https://catalog.example.com/api/catalog'; warehouse: 'desk'; }";

    /** A catalog of Iceberg tables: another connection of lite's own that no query runs on. */
    @Test
    void aCatalogOfIcebergTables() {
        String text = connection("Iceberg", ICEBERG);
        ConnectionDefinition c = (ConnectionDefinition) ModelFromText.parse(text, GrammarLevel.LEGEND_LITE).elements().get(0);
        assertEquals(ConnectionDefinition.DatabaseType.Iceberg, c.databaseType());
        assertEquals(new ConnectionSpecification.Iceberg("https://catalog.example.com/api/catalog", "desk"),
                c.specification());
        refusedNaming(text, GrammarLevel.LEGEND_ENGINE, "Unknown database type 'Iceberg'");
        refusedNaming(connection("Postgres", ICEBERG), GrammarLevel.LEGEND_ENGINE,
                "unsupported datasource specification: Iceberg");
        refusedNaming(connection("Iceberg", "Iceberg { uri: 'https://c'; }"), GrammarLevel.LEGEND_LITE,
                "Iceberg needs a uri and a warehouse");
        refusedNaming(connection("Iceberg", "Iceberg { bucket: 's3://b'; }"), GrammarLevel.LEGEND_LITE,
                "unknown Iceberg key: bucket");
        assertTrue(PmcdParser.parseDocument(text, false, GrammarLevel.LEGEND_LITE).contains("{\"_type\":\"iceberg\","
                + "\"uri\":\"https://catalog.example.com/api/catalog\",\"warehouse\":\"desk\"}"));
        String json = PmcdParser.parseDocument(text, true, GrammarLevel.LEGEND_LITE);
        assertEquals(json, ProtocolEmitter.emit(ModelReader.read(com.legend.json.Json.parse(json,
                new com.legend.json.Json.Config(4096)))));
        for (String[] apart : new String[][] {{"Iceberg", FILES}, {"DuckDB", ICEBERG}}) {
            ConnectionDefinition of = (ConnectionDefinition) ModelFromText.parse(connection(apart[0], apart[1]),
                    GrammarLevel.LEGEND_LITE).elements().get(0);
            assertThrows(com.legend.error.ModelException.class,
                    () -> com.legend.database.Databases.requireItsSpecification(of), apart[0]);
        }
        var none = assertThrows(com.legend.error.NotImplementedException.class,
                () -> com.legend.database.Databases.dialect(ConnectionDefinition.DatabaseType.Iceberg));
        assertTrue(none.getMessage().contains("an Iceberg connection is a catalog of tables: no query runs on it"),
                none.getMessage());
    }

    /** SQLite's datasource likewise (docs/ONE_CONNECTION_DESK_2026_10_28.md D1). */
    @Test
    void sqlitesJsonIsLitesOwnToo() {
        String text = connection("SQLite", "SQLite { path: 'books.db'; }");
        String json = PmcdParser.parseDocument(text, false, GrammarLevel.LEGEND_LITE);
        assertTrue(json.contains("{\"_type\":\"sqlite\",\"path\":\"books.db\"}"), json);
        assertEquals(PmcdParser.parseDocument(text, true, GrammarLevel.LEGEND_LITE),
                ProtocolEmitter.emit(ModelReader.read(com.legend.json.Json.parse(
                        PmcdParser.parseDocument(text, true, GrammarLevel.LEGEND_LITE),
                        new com.legend.json.Json.Config(4096)))));
    }

    @Test
    void noQueryRunsOnIt() {
        var none = assertThrows(com.legend.error.NotImplementedException.class,
                () -> com.legend.database.Databases.dialect(ConnectionDefinition.DatabaseType.Kafka));
        assertTrue(none.getMessage().contains("a Kafka connection is a topic store's brokers: no query runs on it"),
                none.getMessage());
    }
}
