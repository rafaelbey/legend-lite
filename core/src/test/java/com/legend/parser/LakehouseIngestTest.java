// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.edition.Edition;
import com.legend.error.ModelException;
import com.legend.json.Json;
import com.legend.model.DatabaseDefinition;
import com.legend.model.RelationalDataType;
import com.legend.protocol.ModelComposer;
import com.legend.protocol.ModelReader;
import com.legend.protocol.Multiplicity;
import com.legend.protocol.Protocol;
import com.legend.protocol.ProtocolEmitter;
import com.legend.protocol.SourceInformation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code ###Lakehouse}'s Ingest (docs/DESK_DATA_ROADMAP_2026_10_29.md A1; the declared extension LITE-DESIGN-lakehouse):
 * lite's dialect reads Legend's written form and lite's additions, the engine's refuses the section in its own words,
 * the records go to JSON and back and to text and back unchanged, Legend's own JSON (legend-studio's round-trip
 * fixtures, {@code src/test/resources/lakehouse}) reads and writes back as Legend wrote it, and a store that includes
 * an ingest reads its datasets as tables -- a dataset made by a read of another store's table taking that table's
 * columns -- with the design's checks refused by name.
 */
class LakehouseIngestTest {

    /** Legend's form, as Studio shows it written. */
    private static final String LEGENDS = """
            ###Lakehouse
            Ingest test::IngestDefinition Snapshot<CSV> owner=AppDir(production='297484')
            [
              TEST_TABLE( int_val: Int, varchar_val: Varchar(500) ) pk=[ int_val ];
            ]
            """;

    /** The desk's shapes in upstream's words (docs/DEPLOYMENT_DESIGN_2026_11_14.md §5): a delta from topics, batch
     *  milestoned and appended with a retention, a pull (a snapshot on a schedule), a group, a delete indicator. */
    private static final String DESK = """
            ###Relational
            Database desk::Topics
            (
              Table "tp.trades" (PRINT_ID VARCHAR(64) PRIMARY KEY, SYMBOL VARCHAR(16) NOT NULL, PRICE DOUBLE, QTY INTEGER)
              Table "tp.quotes" (QUOTE_ID VARCHAR(64) PRIMARY KEY, SYMBOL VARCHAR(16) NOT NULL, BID DOUBLE, ASK DOUBLE)
            )
            Database desk::SecMaster
            (
              Table INSTRUMENT_V (INSTRUMENT_ID VARCHAR(64) PRIMARY KEY, NAME VARCHAR(200))
            )

            ###Lakehouse
            Ingest desk::Feed Delta<JSON> owner=AppDir(production='111111', prodParallel='222222')
            [
              MARKET_TRADE( |#>{desk::Topics."tp.trades"}# ) pk=[ PRINT_ID ] writeMode=AppendOnly retention=Last('PT8H');
              MARKET_QUOTE( |#>{desk::Topics."tp.quotes"}# ) pk=[ QUOTE_ID ] writeMode=BatchMilestoned;
              WORLD( item: Varchar(16)[1], state: Varchar(16), detail: Varchar(256) ) pk=[ item ] writeMode=BatchMilestoned;
            ]
            Ingest desk::Reference Snapshot writeMode=BatchMilestoned schedule=Daily('06:00', 'America/New_York')
            [
              INSTRUMENT( |#>{desk::SecMaster.INSTRUMENT_V}# ) pk=[ INSTRUMENT_ID ];
            ]
            Ingest desk::Limits Snapshot datasetGroup=RISK schedule=Every('PT15M')
            [
              RISK_LIMIT( |#>{desk::SecMaster.INSTRUMENT_V}# ) pk=[ INSTRUMENT_ID ] writeMode=BatchMilestoned;
            ]
            Ingest desk::Positions Delta<Parquet>
            [
              POSITION( POSITION_ID: Varchar(200)[1], QUANTITY: Double, OPENED: StrictDate, AT: Timestamp, OPEN: Boolean, COST: Decimal(18, 4) ) pk=[ POSITION_ID ] writeMode=AppendOnly retention=LastRows(200000) privacyClassification=DP10 storageLayoutClusterColumns=[ OPENED ];
            ]
            Ingest desk::Status Delta<JSON> deleteIndicator=DeleteIndicator(deleteField='gone', deleteValues=['true', 'Y'])
            [
              STATUS( name: String[1], at: DateTime, gone: Boolean ) pk=[ name ] writeMode=BatchMilestoned;
            ]

            ###Relational
            Database desk::DB
            (
              include Ingest desk::Feed
              include Ingest desk::Reference
              include Ingest desk::Limits
              include Ingest desk::Positions
            )

            ###Connection
            RelationalDatabaseConnection desk::Conn { store: desk::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime desk::RT { mappings: []; connections: [ desk::DB: [ c: desk::Conn ] ]; }
            """;

    private static List<Protocol.Element> parse(String text) {
        List<Protocol.Element> out = new java.util.ArrayList<>();
        for (Protocol.Element e : PmcdParser.parse(text, GrammarLevel.LEGEND_LITE).model().elements()) {
            if (!(e instanceof Protocol.PSectionIndex)) {
                out.add(e);
            }
        }
        return out;
    }

    private static Protocol.PIngest ingest(String text, String name) {
        for (Protocol.Element e : parse(text)) {
            if (e instanceof Protocol.PIngest i && i.qualifiedName().equals(name)) {
                return i;
            }
        }
        throw new AssertionError("no ingest " + name);
    }

    @Test
    void litesDialectReadsLegendsForm() {
        Protocol.PIngest i = ingest(LEGENDS, "test::IngestDefinition");
        assertEquals(new Protocol.PIngestReadMode("Snapshot", new Protocol.PIngestFormat("CSV"), null), i.readMode());
        assertEquals(new Protocol.PIngestOwner("297484", null), i.owner());
        Protocol.PIngestDataset d = i.datasets().get(0);
        assertEquals("TEST_TABLE", d.name());
        assertEquals(List.of("int_val"), d.primaryKey());
        Protocol.PIngestColumns cols = (Protocol.PIngestColumns) d.source();
        assertEquals(List.of("int_val", "varchar_val"), cols.columns().stream().map(c -> c.name()).toList());
        assertEquals(Multiplicity.range(0, 1), cols.columns().get(0).multiplicity(), "a relation column's [0..1]");
    }

    @Test
    void litesDialectReadsUpstreamsWordsAndLitesAdditions() {
        Protocol.PIngest feed = ingest(DESK, "desk::Feed");
        assertEquals(new Protocol.PIngestReadMode("Delta", new Protocol.PIngestFormat("JSON"), null), feed.readMode());
        assertEquals(null, feed.schedule());
        assertEquals(new Protocol.PIngestOwner("111111", "222222"), feed.owner());
        assertEquals("append_only", feed.datasets().get(0).writeMode());
        assertEquals(new Protocol.PIngestLast("PT8H"), feed.datasets().get(0).retention());
        assertEquals("batch_milestoned", feed.datasets().get(1).writeMode());
        assertTrue(feed.datasets().get(0).source() instanceof Protocol.PIngestFunction);
        Protocol.PIngest reference = ingest(DESK, "desk::Reference");
        assertEquals(new Protocol.PIngestReadMode("Snapshot", null, null), reference.readMode(), "a pull: no format");
        assertEquals(new Protocol.PIngestDaily("06:00", "America/New_York"), reference.schedule());
        assertEquals("batch_milestoned", reference.writeMode());
        Protocol.PIngest limits = ingest(DESK, "desk::Limits");
        assertEquals(new Protocol.PIngestEvery("PT15M"), limits.schedule());
        assertEquals("RISK", limits.datasetGroup());
        Protocol.PIngestDataset position = ingest(DESK, "desk::Positions").datasets().get(0);
        assertEquals(new Protocol.PIngestLastRows(200000), position.retention());
        assertEquals("DP10", position.privacyClassification());
        assertEquals(List.of("OPENED"), position.storageLayoutClusterColumns());
        assertEquals(new Protocol.PIngestReadMode("Delta", new Protocol.PIngestFormat("JSON"),
                new Protocol.PIngestDeleteIndicator("gone", List.of("true", "Y"))), ingest(DESK, "desk::Status").readMode());
    }

    /** An ingest of materialized views alone names no read mode, as legend-studio's fixtures hold one. (Upstream's
     *  views read datasets by the ingest accessor, {@code #I{ingest.dataset}#}, which lite's parser does not read yet:
     *  the views' step, docs/DEPLOYMENT_DESIGN_2026_11_14.md §15.) */
    @Test
    void anIngestOfViewsNamesNoReadMode() {
        Protocol.PIngest views = ingest("###Lakehouse\nIngest v::Views\n[\n  V( |#>{v::DB.T}#->filter(r|$r.X > 0) ) pk=[ X ];\n]\n",
                "v::Views");
        assertEquals(null, views.readMode());
        assertEquals(null, views.schedule());
    }

    private static final String TRIGGERED = """
            ###Lakehouse
            Ingest v::Views autoTrigger=true barrier={latest | $latest->filter(r|!$r.is_new)->size() == 0 && {| true}->eval()}
            [
              V( |#>{v::DB.T}#->filter(r|$r.X > 0) );
            ]
            Ingest v::Fed Delta<CSV> writeMode=AppendOnly autoTrigger=false batchAttributesType=v::BatchInfo
            [
              D( X: Int );
            ]
            """;

    /** Whether an ingest's views follow a load is upstream's field, said either way or not at all. */
    @Test
    void anIngestSaysWhetherItsViewsFollowALoad() {
        assertEquals(true, ingest(TRIGGERED, "v::Views").autoTrigger());
        assertEquals(false, ingest(TRIGGERED, "v::Fed").autoTrigger());
        assertEquals(null, ingest(DESK, "desk::Feed").autoTrigger());
        String json = ProtocolEmitter.emitElement(ingest(TRIGGERED, "v::Views"));
        assertTrue(json.startsWith("{\"_type\":\"ingestDefinition\",\"autoTrigger\":true,\"barrier\":{\"_type\":\"lambda\","), json);
    }

    /** The class of what a batch says of itself is upstream's field, a class's path, resolved as any name is. */
    @Test
    void anIngestNamesTheClassOfItsBatchAttributes() {
        assertEquals("v::BatchInfo", ingest(TRIGGERED, "v::Fed").batchAttributesType());
        assertEquals(null, ingest(TRIGGERED, "v::Views").batchAttributesType());
        String json = ProtocolEmitter.emitElement(ingest(TRIGGERED, "v::Fed"));
        assertTrue(json.startsWith("{\"_type\":\"ingestDefinition\",\"autoTrigger\":false,\"batchAttributesType\":"
                + "\"v::BatchInfo\","), json);
        String model = "###Pure\nClass a::Info { day: StrictDate[1]; }\n###Lakehouse\nimport a::*;\nIngest a::I Delta<CSV>"
                + " writeMode=AppendOnly batchAttributesType=%s [ T( c: Int ); ]\n";
        assertEquals("a::Info", com.legend.Compiler.compileModel(model.formatted("Info")).findIngest("a::I").orElseThrow()
                .ingest().batchAttributesType());
        assertTrue(String.valueOf(assertThrows(RuntimeException.class, () -> com.legend.Compiler.compileModel(
                model.formatted("a::Nowhere"))).getMessage()).contains("a::Nowhere"));
    }

    @Test
    void theEnginesDialectRefusesTheSectionInItsOwnWords() {
        ParseException e = assertThrows(ParseException.class,
                () -> PmcdParser.parse(LEGENDS, GrammarLevel.LEGEND_ENGINE));
        assertTrue(String.valueOf(e.getMessage()).contains("'Lakehouse' is not a known section parser"),
                e.getMessage());
    }

    /** text -> records -> JSON -> records: the same JSON, with spans and without. And text -> records -> text ->
     *  records: the same records, spans aside (compared as their JSON without spans, which the emitter writes whole). */
    @Test
    void theRecordsGoToJsonAndTextAndBack() {
        for (String text : List.of(LEGENDS, DESK, TRIGGERED, WRITTEN, LAID_OUT, SCANNED, OVERWRITTEN, CLEANED)) {
            for (Protocol.Element e : parse(text)) {
                String json = ProtocolEmitter.emitElement(e);
                Protocol.Element read = ModelReader.readElement(json);
                assertEquals(json, ProtocolEmitter.emitElement(read));
                String spanless = SourceInformation.stripAll(json);
                assertEquals(spanless, SourceInformation.stripAll(ProtocolEmitter.emitElement(
                        ModelReader.readElement(spanless))));
                if (e instanceof Protocol.PIngest) {
                    String printed = ModelComposer.element(e);
                    Protocol.Element again = ingest("###Lakehouse\n" + printed + "\n", Protocol.pathOf(e));
                    assertEquals(spanless, SourceInformation.stripAll(ProtocolEmitter.emitElement(again)), printed);
                }
            }
        }
    }

    private static final String WRITTEN = """
            ###Lakehouse
            Ingest test::Written Delta<CSV(dateFormat='dd/MM/yyyy', timestampFormat='yyyy-MM-dd\\'T\\'HH:mm', timeZone='UTC',
              columnOverrides=[ColumnOverride(column='DAY', dateFormat='yyyyMMdd'), ColumnOverride(column='AT',
              timestampFormat='d MMM yyyy', timeZone='Asia/Tokyo'), ColumnOverride(column='ID')])> writeMode=AppendOnly
            [
              TRADES( ID: BigInt, DAY: StrictDate, AT: Timestamp );
            ]
            """;

    /** How a CSV file writes its dates and times: read from its text, and from Legend's JSON, where a setting left out may
     *  be a null. */
    @Test
    void aFormatSaysHowItsFilesWriteDatesAndTimes() {
        Protocol.PIngest written = ingest(WRITTEN, "test::Written");
        Protocol.PIngestFormat format = new Protocol.PIngestFormat("CSV",
                new Protocol.PIngestTimes("dd/MM/yyyy", "yyyy-MM-dd'T'HH:mm", "UTC"),
                List.of(new Protocol.PIngestColumnOverride("DAY", new Protocol.PIngestTimes("yyyyMMdd", null, null)),
                        new Protocol.PIngestColumnOverride("AT", new Protocol.PIngestTimes(null, "d MMM yyyy", "Asia/Tokyo")),
                        new Protocol.PIngestColumnOverride("ID", new Protocol.PIngestTimes(null, null, null))));
        assertEquals(new Protocol.PIngestReadMode("Delta", format, null), written.readMode());
        String json = SourceInformation.stripAll(ProtocolEmitter.emitElement(written));
        String said = "{\"_type\":\"CSV\",\"columnOverrides\":[{\"column\":\"DAY\",\"dateFormat\":\"yyyyMMdd\"},"
                + "{\"column\":\"AT\",\"timeZone\":\"Asia/Tokyo\",\"timestampFormat\":\"d MMM yyyy\"},{\"column\":\"ID\"}],"
                + "\"dateFormat\":\"dd/MM/yyyy\",\"timeZone\":\"UTC\",\"timestampFormat\":\"yyyy-MM-dd'T'HH:mm\"}";
        assertTrue(json.contains(said), json);
        assertEquals(new Protocol.PIngestReadMode("Delta", new Protocol.PIngestFormat("CSV"), null), ((Protocol.PIngest)
                ModelReader.readElement(json.replace(said, "{\"_type\":\"CSV\",\"columnOverrides\":[],\"dateFormat\":null,"
                        + "\"timeZone\":null,\"timestampFormat\":null}"))).readMode());
        for (String unread : List.of("{\"_type\":\"CSV\",\"timeFormat\":\"HH\"}",
                "{\"_type\":\"Parquet\",\"dateFormat\":\"yyyyMMdd\"}",
                "{\"_type\":\"CSV\",\"columnOverrides\":[{\"dateFormat\":\"yyyyMMdd\"}]}",
                "{\"_type\":\"CSV\",\"columnOverrides\":[{\"column\":\"DAY\",\"timeFormat\":\"HH\"}]}")) {
            assertThrows(IllegalArgumentException.class, () -> ModelReader.readElement(json.replace(said, unread)), unread);
        }
        for (String[] wrong : new String[][] {
                {"CSV(timeFormat='HH')", "the CSV setting timeFormat: lite does not read it yet"},
                {"CSV(encoding='UTF-8')", "unknown CSV field 'encoding' (dateFormat, timestampFormat, timeZone, fieldDelimiter,"},
                {"CSV(timeZone='UTC', timeZone='UTC')", "timeZone"},
                {"CSV(columnOverrides=[ColumnOverride(timeZone='UTC')])", "a column override names its column"},
                {"CSV(columnOverrides=[Override(column='DAY')])", "unknown column override 'Override'"},
                {"Parquet(timeZone='UTC')", "unknown Parquet field 'timeZone' (useVectorizedScanner,"}}) {
            String text = "###Lakehouse\nIngest test::I Delta<" + wrong[0] + "> [ T( DAY: StrictDate ); ]\n";
            String message = String.valueOf(assertThrows(ParseException.class, () -> parse(text), text).getMessage());
            assertTrue(message.contains(wrong[1]), wrong[1] + " in: " + message);
        }
    }

    private static final String SCANNED = """
            ###Lakehouse
            Ingest test::Scanned Delta<Parquet(useVectorizedScanner=true, replaceInvalidCharacters=false)> writeMode=AppendOnly
            [
              TRADES( ID: BigInt );
            ]
            """;

    /** What a Parquet format says of its reading, the spec's two settings: read from its text and from Legend's JSON,
     *  where a setting left out may be a null. */
    @Test
    void aParquetFormatSaysHowItIsScanned() {
        Protocol.PIngest written = ingest(SCANNED, "test::Scanned");
        assertEquals(new Protocol.PIngestFormat("Parquet", Protocol.PIngestLayout.UNSAID, new Protocol.PIngestTimes(null, null,
                null), List.of(), new Protocol.PIngestScan(true, false)), java.util.Objects.requireNonNull(
                        written.readMode()).format());
        String json = SourceInformation.stripAll(ProtocolEmitter.emitElement(written));
        String said = "{\"_type\":\"Parquet\",\"replaceInvalidCharacters\":false,\"useVectorizedScanner\":true}";
        assertTrue(json.contains(said), json);
        for (String nothing : List.of("{\"_type\":\"Parquet\"}",
                "{\"_type\":\"Parquet\",\"replaceInvalidCharacters\":null,\"useVectorizedScanner\":null}")) {
            assertEquals(new Protocol.PIngestFormat("Parquet"), java.util.Objects.requireNonNull(((Protocol.PIngest)
                    ModelReader.readElement(json.replace(said, nothing))).readMode()).format(), nothing);
        }
        for (String[] wrong : new String[][] {
                {"Parquet(useVectorizedScanner='yes')", "expected true or false"},
                {"Parquet(useVectorizedScanner=true, useVectorizedScanner=true)", "useVectorizedScanner"},
                {"JSON(useVectorizedScanner=true)", "expected GREATER_THAN"}}) {
            String text = "###Lakehouse\nIngest test::I Delta<" + wrong[0] + "> [ T( ID: BigInt ); ]\n";
            String message = String.valueOf(assertThrows(ParseException.class, () -> parse(text), text).getMessage());
            assertTrue(message.contains(wrong[1]), wrong[1] + " in: " + message);
        }
    }

    private static final String LAID_OUT = """
            ###Lakehouse
            Ingest test::LaidOut Snapshot<CSV(fieldDelimiter='\\t', recordDelimiter='\\n', headerRowsToSkipCount=2, parseHeader=false,
              quoteCharacter='\\'', escapeCharacter='\\\\', replaceInvalidCharacters=false, dateFormat='yyyyMMdd')> writeMode=AppendOnly
            [
              TRADES( ID: BigInt, DAY: StrictDate );
            ]
            """;

    /** How a CSV file is laid out, in the spec's own settings: read from its text and from Legend's JSON, where a setting
     *  left out may be a null; a setting of the spec's that lite does not read yet is refused by its name where it says
     *  something. */
    @Test
    void aFormatSaysHowItsFilesAreLaidOut() {
        Protocol.PIngest written = ingest(LAID_OUT, "test::LaidOut");
        Protocol.PIngestLayout layout = new Protocol.PIngestLayout("\t", "\n", 2L, false, "'", "\\", false);
        assertEquals(new Protocol.PIngestFormat("CSV", layout, new Protocol.PIngestTimes("yyyyMMdd", null, null), List.of()),
                java.util.Objects.requireNonNull(written.readMode()).format());
        String json = SourceInformation.stripAll(ProtocolEmitter.emitElement(written));
        String said = "{\"_type\":\"CSV\",\"dateFormat\":\"yyyyMMdd\",\"escapeCharacter\":\"\\\\\",\"fieldDelimiter\":\"\\t\","
                + "\"headerRowsToSkipCount\":2,\"parseHeader\":false,\"quoteCharacter\":\"'\",\"recordDelimiter\":\"\\n\","
                + "\"replaceInvalidCharacters\":false}";
        assertTrue(json.contains(said), json);
        // as legend-studio's own samples write one: every setting there, those that say nothing null
        String studios = "{\"_type\":\"CSV\",\"fieldDelimiter\":\"|\",\"headerRowsToSkipCount\":0,\"quoteCharacter\":null,"
                + "\"escapeCharacter\":null,\"recordDelimiter\":\"\\n\",\"parseHeader\":false,\"dateFormat\":null,"
                + "\"timeFormat\":null,\"timestampFormat\":null,\"timeZone\":null,\"escapeUnquotedField\":null,"
                + "\"preserveEmptyString\":null,\"replaceInvalidCharacters\":null,\"emptyStringAsNullForNonStringType\":null,"
                + "\"columnOverrides\":[]}";
        assertEquals(new Protocol.PIngestFormat("CSV", new Protocol.PIngestLayout("|", "\n", 0L, false, null, null, null),
                new Protocol.PIngestTimes(null, null, null), List.of()), java.util.Objects.requireNonNull(((Protocol.PIngest)
                        ModelReader.readElement(json.replace(said, studios))).readMode()).format());
        for (String unread : List.of("timeFormat\":\"HH:mm", "escapeUnquotedField\":\"NONE", "preserveEmptyString\":true,\"x\":\"",
                "emptyStringAsNullForNonStringType\":true,\"x\":\"")) {
            String setting = unread.substring(0, unread.indexOf('"'));
            String refused = String.valueOf(assertThrows(IllegalArgumentException.class, () -> ModelReader.readElement(
                    json.replace(said, "{\"_type\":\"CSV\",\"" + unread + "\"}")), unread).getMessage());
            assertTrue(refused.contains("the CSV setting " + setting + ": lite does not read it yet"), refused);
        }
        for (String[] wrong : new String[][] {
                {"CSV(escapeUnquotedField='NONE')", "the CSV setting escapeUnquotedField: lite does not read it yet"},
                {"CSV(preserveEmptyString=true)", "the CSV setting preserveEmptyString: lite does not read it yet"},
                {"CSV(emptyStringAsNullForNonStringType=true)", "the CSV setting emptyStringAsNullForNonStringType: lite does"
                        + " not read it yet"},
                {"CSV(headerRowsToSkipCount=-1)", "expected INTEGER"},
                {"CSV(parseHeader='true')", "expected true or false"},
                {"CSV(fieldDelimiter='|', fieldDelimiter='|')", "fieldDelimiter"},
                {"Parquet(fieldDelimiter='|')", "unknown Parquet field 'fieldDelimiter' (useVectorizedScanner,"}}) {
            String text = "###Lakehouse\nIngest test::I Delta<" + wrong[0] + "> [ T( DAY: StrictDate ); ]\n";
            String message = String.valueOf(assertThrows(ParseException.class, () -> parse(text), text).getMessage());
            assertTrue(message.contains(wrong[1]), wrong[1] + " in: " + message);
        }
    }

    private static final String OVERWRITTEN = """
            ###Lakehouse
            Ingest test::Overwritten Snapshot<CSV> writeMode=BatchMilestoned
            [
              HELD( ID: Varchar(8)[1], DAY: StrictDate[1] ) pk=[ ID, DAY ] preprocessors=[ OverwriteOnSnapshot ] ingestPartitionColumns=[ DAY ];
              COMPARED( ID: Varchar(8)[1] ) pk=[ ID ];
            ]
            """;

    /** Whether a snapshot overwrites is its dataset's own setting, among those upstream calls preprocessors: read from its
     *  text and from Legend's JSON; every other is refused by its name until lite follows it. */
    @Test
    void aDatasetSaysThatItsSnapshotOverwrites() {
        Protocol.PIngest written = ingest(OVERWRITTEN, "test::Overwritten");
        assertEquals(List.of(new Protocol.PIngestOverwriteOnSnapshot()), written.datasets().get(0).preprocessors());
        assertEquals(List.of(), written.datasets().get(1).preprocessors());
        String json = SourceInformation.stripAll(ProtocolEmitter.emitElement(written));
        String said = "\"preprocessors\":[{\"_type\":\"OverwriteOnSnapshot\"}]";
        assertTrue(json.contains(said) && json.contains("\"preprocessors\":[]"), json);
        assertEquals(List.of(), ((Protocol.PIngest) ModelReader.readElement(json.replace(said, "\"preprocessors\":[]")))
                .datasets().get(0).preprocessors());
        for (String other : List.of("IncludeInZOutZTimestamp", "NormaliseUnicode")) {
            String unread = String.valueOf(assertThrows(IllegalArgumentException.class, () -> ModelReader.readElement(
                    json.replace("OverwriteOnSnapshot", other))).getMessage());
            assertTrue(unread.contains(other), unread);
            refused(OVERWRITTEN.replace("###Lakehouse\n", "").replace("OverwriteOnSnapshot", other), other);
        }
    }

    private static final String CLEANED = """
            ###Lakehouse
            Ingest test::Cleaned Delta<CSV> writeMode=BatchMilestoned
            [
              ORDERS( ID: Varchar(8)[1], AMOUNT: BigInt[1], NOTE: String ) pk=[ ID ] preprocessors=[ FilterOutExactDuplicateRecords, TakeMaxVersionFieldRecord(versionField='AMOUNT', requireIncreasingVersion=true), TrimLeadingWhitespace, TrimTrailingWhitespace ];
              LINES( ID: Varchar(8)[1], AMOUNT: BigInt[1] ) pk=[ ID ] preprocessors=[ TakeMaxVersionFieldRecord(versionField='AMOUNT') ];
              BARE( ID: Varchar(8)[1] ) pk=[ ID ] preprocessors=[ TakeMaxVersionFieldRecord ];
            ]
            """;

    /** How a delivery is cleaned is its dataset's own setting too, in upstream's preprocessors: read from its text and from
     *  Legend's JSON, where the one that takes the highest version may leave out its field and whether it must increase,
     *  as legend-studio's own sample does; written back, the field left out stays out. */
    @Test
    void aDatasetSaysHowItsDeliveriesAreCleaned() {
        Protocol.PIngest written = (Protocol.PIngest) parse(CLEANED).stream().filter(Protocol.PIngest.class::isInstance)
                .findFirst().orElseThrow();
        assertEquals(List.of(new Protocol.PIngestFilterOutExactDuplicateRecords(),
                new Protocol.PIngestTakeMaxVersionFieldRecord("AMOUNT", true), new Protocol.PIngestTrimLeadingWhitespace(),
                new Protocol.PIngestTrimTrailingWhitespace()), written.datasets().get(0).preprocessors());
        assertEquals(List.of(new Protocol.PIngestTakeMaxVersionFieldRecord("AMOUNT", false)),
                written.datasets().get(1).preprocessors());
        assertEquals(List.of(new Protocol.PIngestTakeMaxVersionFieldRecord(null, false)),
                written.datasets().get(2).preprocessors());
        String json = SourceInformation.stripAll(ProtocolEmitter.emitElement(written));
        String said = "\"preprocessors\":[{\"_type\":\"FilterOutExactDuplicateRecords\"},{\"_type\":"
                + "\"TakeMaxVersionFieldRecord\",\"requireIncreasingVersion\":true,\"versionField\":\"AMOUNT\"},{\"_type\":"
                + "\"TrimLeadingWhitespace\"},{\"_type\":\"TrimTrailingWhitespace\"}]";
        assertTrue(json.contains(said) && json.contains("[{\"_type\":\"TakeMaxVersionFieldRecord\","
                + "\"requireIncreasingVersion\":false}]"), json);
        // as legend-studio's sample writes one: its field, and no word of increasing
        assertEquals(List.of(new Protocol.PIngestFilterOutExactDuplicateRecords(),
                new Protocol.PIngestTakeMaxVersionFieldRecord("amount", false)), ((Protocol.PIngest) ModelReader.readElement(
                        json.replace(said, "\"preprocessors\":[{\"_type\":\"FilterOutExactDuplicateRecords\"},{\"_type\":"
                                + "\"TakeMaxVersionFieldRecord\",\"versionField\":\"amount\"}]"))).datasets().get(0)
                .preprocessors());
        for (String[] wrong : new String[][] {
                {"TakeMaxVersionFieldRecord(field='AMOUNT')", "unknown TakeMaxVersionFieldRecord field 'field' (versionField,"},
                {"TakeMaxVersionFieldRecord(versionField='AMOUNT', versionField='AMOUNT')", "versionField"},
                {"TakeMaxVersionFieldRecord(requireIncreasingVersion='yes')", "expected true or false"},
                {"FilterOutExactDuplicateRecords()", "expected"},
                {"IncludeInZOutZTimestamp", "the preprocessor IncludeInZOutZTimestamp: lite does not read it yet"},
                {"DropEverything", "unknown preprocessor 'DropEverything' (OverwriteOnSnapshot, FilterOutExactDuplicateRecords,"}}) {
            String text = "###Lakehouse\nIngest test::I Delta<CSV> [ T( ID: BigInt ) preprocessors=[ " + wrong[0] + " ]; ]\n";
            String message = String.valueOf(assertThrows(ParseException.class, () -> parse(text), text).getMessage());
            assertTrue(message.contains(wrong[1]), wrong[1] + " in: " + message);
        }
    }

    /** Legend writes a dataset's partition as the function that reads it, and first wrote its name alone: either is read,
     *  and the function written. */
    @Test
    void aPartitionIsReadByItsFunctionOrByItsName() {
        String json = SourceInformation.stripAll(ProtocolEmitter.emitElement(ingest(OVERWRITTEN, "test::Overwritten")));
        String read = "{\"_type\":\"property\",\"parameters\":[{\"_type\":\"var\",\"name\":\"x\"}],\"property\":\"DAY\"}";
        String partitions = "\"ingestPartitionColumns\":[{\"_type\":\"lambda\",\"body\":[" + read + "],\"parameters\":[{\"_type\":"
                + "\"var\",\"name\":\"x\"}]}]";
        assertTrue(json.contains(partitions), json);
        for (String either : List.of(json, json.replace(partitions, "\"ingestPartitionColumns\":[\"DAY\"]"))) {
            assertEquals(List.of("DAY"), ((Protocol.PIngest) ModelReader.readElement(either)).datasets().get(0)
                    .ingestPartitionColumns());
        }
        String more = "{\"_type\":\"func\",\"function\":\"year\",\"parameters\":[" + read + "]}";
        String unread = String.valueOf(assertThrows(IllegalArgumentException.class, () -> ModelReader.readElement(
                json.replace("[" + read + "]", "[" + more + "]"))).getMessage());
        assertTrue(unread.contains("does more than read a column"), unread);
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = LakehouseIngestTest.class.getResourceAsStream("/lakehouse/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Legend's own JSON (legend-studio's TEST_DATA__IngestIncludeTransitiveRoundtrip): read, and written back as
     *  Legend wrote it, field for field. */
    @Test
    void legendsJsonReadsAndWritesBackAsLegendWroteIt() throws IOException {
        Json.Arr ingests = (Json.Arr) Json.parse(resource("studio-ingests.json"));
        assertEquals(2, ingests.items().size());
        for (Json.Node n : ingests.items()) {
            Protocol.PIngest read = (Protocol.PIngest) ModelReader.readElement(n);
            assertEquals(new Protocol.PIngestReadMode("Delta", new Protocol.PIngestFormat("Parquet"), null), read.readMode());
            assertEquals("batch_milestoned", read.writeMode());
            assertEquals(new Protocol.PIngestOwner("111111", "222222"), read.owner());
            String written = SourceInformation.stripAll(ProtocolEmitter.emitElement(read));
            assertEquals(n, Json.parse(written), written);
        }
        // the minimal one Studio's own test writes by hand says no read mode, as upstream allows (legend-studio's
        // TEST_DATA__IngestDefinitionFlow holds another): read with none, never given one
        Json.Arr minimal = (Json.Arr) Json.parse(resource("studio-ingest-minimal.json"));
        assertEquals(null, ((Protocol.PIngest) ModelReader.readElement(minimal.items().get(0))).readMode());
    }

    @Test
    void theReaderRefusesWhatLiteDoesNotCarryByName() {
        String base = "{\"_type\":\"ingestDefinition\",\"datasets\":[],\"name\":\"I\",\"package\":\"p\","
                + "\"readMode\":{\"_type\":\"Snapshot\",\"format\":{\"_type\":\"CSV\"}}";
        IllegalArgumentException suites = assertThrows(IllegalArgumentException.class,
                () -> ModelReader.readElement(base + ",\"testSuites\":[]}"));
        assertTrue(suites.getMessage().contains("test suites"), suites.getMessage());
        IllegalArgumentException mode = assertThrows(IllegalArgumentException.class,
                () -> ModelReader.readElement(base + ",\"writeMode\":{\"_type\":\"upsert\"}}"));
        assertTrue(mode.getMessage().contains("'upsert'"), mode.getMessage());
        IllegalArgumentException field = assertThrows(IllegalArgumentException.class,
                () -> ModelReader.readElement(base + ",\"somethingNew\":1}"));
        assertTrue(field.getMessage().contains("somethingNew"), field.getMessage());
    }

    /** A duration's seconds may hold one fraction, written whole on both sides of its point. */
    @Test
    void aDurationsSecondsHoldOneFraction() {
        for (String ok : List.of("P1D", "PT15M", "PT8H", "PT1H30M", "PT0.5S", "P1DT0.25S")) {
            assertTrue(com.legend.protocol.IngestWords.isDuration(ok), ok);
        }
        for (String bad : List.of("PT1.2.3S", "PT.5S", "PT5.S", "PT1.5M", "PT", "P", "15M")) {
            assertTrue(!com.legend.protocol.IngestWords.isDuration(bad), bad);
        }
    }

    /** What the text refuses the JSON refuses too: a schedule on a read that is no Snapshot, a dataset declared
     *  twice (each the text's own JSON, one word changed), and an ingest that declares no dataset. */
    @Test
    void theReaderRefusesWhatTheGrammarRefuses() {
        String pull = SourceInformation.stripAll(ProtocolEmitter.emitElement(ingest(DESK, "desk::Limits")));
        assertTrue(pull.contains("\"readMode\":{\"_type\":\"Snapshot\"}"), pull);
        IllegalArgumentException schedule = assertThrows(IllegalArgumentException.class, () -> ModelReader.readElement(
                pull.replace("\"readMode\":{\"_type\":\"Snapshot\"}", "\"readMode\":{\"_type\":\"Delta\"}")));
        assertTrue(schedule.getMessage().contains("an ingest's schedule on a Delta read mode"), schedule.getMessage());
        Protocol.PIngest feed = ingest(DESK, "desk::Feed");
        String first = feed.datasets().get(0).name();
        String second = feed.datasets().get(1).name();
        String json = SourceInformation.stripAll(ProtocolEmitter.emitElement(feed));
        assertTrue(json.contains("\"name\":\"" + second + "\""), json);
        IllegalArgumentException twice = assertThrows(IllegalArgumentException.class, () -> ModelReader.readElement(
                json.replace("\"name\":\"" + second + "\"", "\"name\":\"" + first + "\"")));
        assertTrue(twice.getMessage().contains("dataset '" + first + "' declared twice"), twice.getMessage());
        String empty = SourceInformation.stripAll(ProtocolEmitter.emitElement(new Protocol.PIngest(feed.pkg(),
                feed.name(), feed.stereotypes(), feed.taggedValues(), feed.readMode(), feed.schedule(), feed.owner(),
                feed.datasetGroup(), feed.writeMode(), feed.businessTime(), feed.autoTrigger(), feed.barrier(), feed.batchAttributesType(),
                List.of(), null)));
        assertTrue(empty.contains("\"datasets\":[]"), empty);
        IllegalArgumentException none = assertThrows(IllegalArgumentException.class,
                () -> ModelReader.readElement(empty));
        assertTrue(none.getMessage().contains("an ingest that declares no dataset"), none.getMessage());
    }

    @Test
    void theGrammarRefusesByName() {
        refused("Ingest a::I Weekly<CSV> [ T( c: Int ); ]", "unknown read mode 'Weekly'");
        refused("Ingest a::I Snapshot<Xml> [ T( c: Int ); ]", "unknown format 'Xml'");
        refused("Ingest a::I Snapshot schedule=Every('15 minutes') [ T( c: Int ); ]", "an ISO 8601 duration");
        refused("Ingest a::I autoTrigger=yes [ T( c: Int ); ]", "expected true or false, got yes");
        refused("Ingest a::I barrier=true [ T( c: Int ); ]", "a barrier is a function in braces, {latest | ");
        refused("Ingest a::I Snapshot schedule=Daily('6am', 'America/New_York') [ T( c: Int ); ]", "HH:MM");
        refused("Ingest a::I Snapshot schedule=Daily('06:00', 'Eastern') [ T( c: Int ); ]", "a named zone");
        refused("Ingest a::I Delta<JSON> schedule=Every('PT15M') [ T( c: Int ); ]", "not Snapshot");
        refused("Ingest a::I Snapshot<CSV> deleteIndicator=DeleteIndicator(deleteField='d', deleteValues=['y'])"
                + " [ T( c: Int ); ]", "not Delta");
        refused("Ingest a::I Delta<JSON> deleteIndicator=DeleteIndicator(deleteField='d') [ T( c: Int ); ]",
                "at least one value");
        refused("Ingest a::I Delta<JSON> [ T( c: Int ) writeMode=Upsert; ]", "unknown write mode 'Upsert'");
        refused("Ingest a::I Delta<JSON> [ T( c: Int ); T( d: Int ); ]", "declared twice");
        refused("Ingest a::I Delta<JSON> [ ]", "declares no dataset");
        refused("Ingest a::I Delta<JSON> owner=AppDir(production='12a') [ T( c: Int ); ]", "digits");
        refused("Ingest a::I Delta<JSON> [ T( c: Int ) retention=LastRows(0); ]", "at least one row");
        refused("Ingest a::I Delta<JSON> [ T( c: Int ) pk=[ c ] pk=[ c ]; ]", "pk");
        // lite's retired words, each refused with its replacement
        refused("Ingest a::I Stream [ T( c: Int ); ]", "Stream is retired");
        refused("Ingest a::I Pull<Every('PT15M')> [ T( c: Int ); ]", "Pull<...> is retired");
        refused("Ingest a::I Delta<JSON> [ T( c: Int ) pk=[ c ] writeMode=LatestByKey; ]", "LatestByKey is retired");
    }

    private static void refused(String ingest, String message) {
        ParseException e = assertThrows(ParseException.class,
                () -> PmcdParser.parse("###Lakehouse\n" + ingest + "\n", GrammarLevel.LEGEND_LITE));
        assertTrue(String.valueOf(e.getMessage()).contains(message), ingest + " -> " + e.getMessage());
    }

    /** A store including the ingests reads their datasets as tables: written columns as typed, a read's as the read
     *  table's, the dataset's key as the key, a dataset group as the schema. */
    @Test
    void aStoreIncludingAnIngestReadsItsDatasetsAsTables() {
        ModelContext ctx = Compiler.compileModel(DESK);
        DatabaseDefinition.TableDefinition trade = ctx.findTableDefinition("desk::DB", "MARKET_TRADE").orElseThrow();
        assertEquals(List.of("PRINT_ID", "SYMBOL", "PRICE", "QTY"), trade.columns().stream().map(c -> c.name()).toList());
        assertTrue(trade.columns().get(0).primaryKey());
        assertTrue(trade.columns().get(1).notNull(), "the read table's NOT NULL kept");
        assertEquals(new RelationalDataType.Varchar(16), trade.columns().get(1).dataType());
        // a batch milestoned dataset: upstream's three columns after its own
        DatabaseDefinition.TableDefinition quote = ctx.findTableDefinition("desk::DB", "MARKET_QUOTE").orElseThrow();
        assertEquals(List.of("QUOTE_ID", "SYMBOL", "BID", "ASK", "LAKE_DIGEST", "LAKE_IN_ID", "LAKE_OUT_ID"),
                quote.columns().stream().map(c -> c.name()).toList());
        assertEquals(List.of(new RelationalDataType.Varchar(64), new RelationalDataType.BigInt(),
                new RelationalDataType.BigInt()), quote.columns().subList(4, 7).stream().map(c -> c.dataType()).toList());
        assertTrue(quote.columns().subList(4, 7).stream().allMatch(c -> c.notNull()));
        assertEquals(List.of("QUOTE_ID", "LAKE_IN_ID"), quote.columns().stream().filter(c -> c.primaryKey()).map(c ->
                c.name()).toList(), "the read table's key, with the batch each version of it came in");
        DatabaseDefinition.TableDefinition world = ctx.findTableDefinition("desk::DB", "WORLD").orElseThrow();
        assertTrue(world.columns().get(0).notNull(), "[1] is NOT NULL");
        assertTrue(!world.columns().get(1).notNull(), "[0..1] is nullable");
        DatabaseDefinition.TableDefinition position = ctx.findTableDefinition("desk::DB", "POSITION").orElseThrow();
        assertEquals(List.of(new RelationalDataType.Varchar(200), new RelationalDataType.Double_(),
                        new RelationalDataType.Date_(), new RelationalDataType.Timestamp(), new RelationalDataType.Bit(),
                        new RelationalDataType.Decimal(18, 4)),
                position.columns().stream().map(c -> c.dataType()).toList());
        assertTrue(ctx.findTableDefinition("desk::DB", "RISK.RISK_LIMIT").isPresent(), "a dataset group's schema");
        // the model's layout: no schema recorded for the default one, every table in the flat list
        DatabaseDefinition feed = ctx.findDatabase("desk::Feed").orElseThrow();
        assertEquals(List.of(), feed.schemas());
        assertEquals(List.of("MARKET_TRADE", "MARKET_QUOTE", "WORLD"),
                feed.defaultSchemaTables().stream().map(t -> t.name()).toList());
        DatabaseDefinition limits = ctx.findDatabase("desk::Limits").orElseThrow();
        assertEquals(List.of("RISK"), limits.schemas().stream().map(s -> s.name()).toList());
        assertEquals(List.of(), limits.defaultSchemaTables());

        String sql = Compiler.query(ctx, "|#>{desk::DB.MARKET_TRADE}#->filter(r|$r.SYMBOL == 'AAPL')->select(~[PRICE])")
                .plan("desk::RT").sql();
        assertTrue(sql.contains("MARKET_TRADE") && sql.contains("SYMBOL"), sql);
    }

    @Test
    void theDesignsChecksAreRefusedByName() {
        String topics = """
                ###Relational
                Database t::Topics ( Table T (ID VARCHAR(8) PRIMARY KEY, V DOUBLE) )
                ###Lakehouse
                """;
        modelRefused(topics.replace("PRIMARY KEY", "") + "Ingest t::I Delta<JSON> [ D( |#>{t::Topics.T}# )"
                + " writeMode=BatchMilestoned; ]", "names no key");
        modelRefused(topics + "Ingest t::I Delta<JSON> [ D( |#>{t::Topics.T}# ) writeMode=BatchMilestoned"
                + " retention=Last('PT1H'); ]", "only appended data has");
        modelRefused(topics + "Ingest t::I Snapshot schedule=Every('PT1H') [ D( ID: Varchar(8) ) pk=[ ID ]; ]",
                "a query of the source's store");
        modelRefused(topics + "Ingest t::I Delta<JSON> [ D( |#>{t::Topics.T}# ) pk=[ KEY ]; ]",
                "'KEY' is not one of its columns");
        modelRefused(topics + "Ingest t::I Delta<CSV> [ D( ID: Varchar(8) ) storageLayoutClusterColumns=[ DAY ]; ]",
                "sorted by 'DAY' (storageLayoutClusterColumns), which is not one of its columns");
        modelRefused(topics + "Ingest t::I Delta<CSV> [ D( ID: Varchar(8), DOC: Variant ) pk=[ ID, DOC ]; ]",
                "'s key 'DOC' is a document (Variant), which rows are not told or sorted by");
        modelRefused(topics + "Ingest t::I Delta<CSV> [ D( ID: Varchar(8), DOC: Variant ) ingestPartitionColumns=[ DOC ]; ]",
                "'s partition 'DOC' is a document (Variant), which rows are not told or sorted by");
        modelRefused(topics + "Ingest t::I Delta<CSV> [ D( ID: Varchar(8), DOC: Variant ) storageLayoutClusterColumns=[ DOC ]; ]",
                "sorted by 'DOC' (storageLayoutClusterColumns), which is a document (Variant), which rows are not told");
        modelRefused(topics + "Ingest t::I Delta<CSV> deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['Y',"
                + " 'y']) [ D( ID: BigInt[1], GONE: Variant ) pk=[ ID ] writeMode=BatchMilestoned; ]",
                "'s delete field 'GONE' is a document (Variant), which rows are not told or sorted by");
        modelRefused(topics + "Ingest t::I Delta<JSON> [ D( |#>{t::Topics.NOPE}# ); ]", "does not declare");
        // any other function makes a materialized view, typed where it is read: the model is built, and a view that
        // reads a store's table is refused by name where the model is compiled
        String view = topics + "Ingest t::I Delta<JSON> [ D( |#>{t::Topics.T}#->filter(r|$r.V > 0) ); ]";
        assertTrue(Compiler.compileModel(view).findIngestView("t::I", "D").isPresent());
        assertEquals(List.of("the view t::I.D's function reads the table 'T' of t::Topics, which no ingest makes: a view"
                + " reads datasets, and a dataset read straight from a store's table is a plain read of it,"
                + " |#>{db.table}#"), Compiler.compileErrors(view));
        modelRefused(topics + "Ingest t::I Delta<Parquet> writeMode=BatchMilestonedBusinessTemporal"
                + " [ D( ID: Varchar(8) ) pk=[ ID ]; ]", "does not say where a row's come from");
        modelRefused(topics + "Ingest t::I Delta<JSON> deleteIndicator=DeleteIndicator(deleteField='GONE',"
                + " deleteValues=['true']) [ D( |#>{t::Topics.T}# ) writeMode=BatchMilestoned; ]", "no column 'GONE'");
        modelRefused(topics + "Ingest t::I Delta<JSON> deleteIndicator=DeleteIndicator(deleteField='V',"
                + " deleteValues=['true']) [ D( |#>{t::Topics.T}# ) writeMode=AppendOnly; ]", "not batch milestoned");
        modelRefused(topics + "Ingest t::I Delta<JSON> [ D( ID: Varchar(8)[1], LAKE_IN_ID: BigInt ) pk=[ ID ]"
                + " writeMode=BatchMilestoned; ]", "which its batch milestoning adds");
        modelRefused(topics + "Ingest t::I Delta<JSON> [ D( ID: Integer ); ]", "names no table type");
        modelRefused(topics + "Ingest t::I Delta<JSON> [ D( ID: Varchar(8)[*] ); ]", "more than one value");
    }

    private static final String DATED = """
            ###Lakehouse
            Ingest test::Dated Delta<CSV> writeMode=BatchMilestonedBusinessTemporal businessTemporalField=AS_OF coalesceTimelineMode=CoalesceTimeline
            [
              'THE POSITIONS'( ID: Varchar(8)[1], AS_OF: StrictDate[1], 'THE QTY': Int ) pk=[ ID, AS_OF ];
              RATED( ID: Varchar(8)[1], SINCE: StrictDate[1], UNTIL: Timestamp ) pk=[ ID ] writeMode=BatchMilestonedBusinessTemporal temporalPassThrough=TemporalPassThrough(lakeFrom='SINCE', lakeThru='UNTIL', disableBusinessTimelineValidation=true, infinityDate=%2999-12-31, lakeThruInfinityCutoff='2900-01-01');
              FROM_THEN( ID: Varchar(8)[1], THEN: Timestamp[1] ) pk=[ ID ] businessTemporalField=THEN;
            ]
            """;

    /** What a write mode says of the dates its rows hold for, written, in Legend's JSON, and as a table: two columns after
     *  its batches, a key's row told from its others by the date it starts on. */
    @Test
    void aWriteModeSaysTheDatesItsRowsHoldFor() {
        Protocol.PIngest written = ingest(DATED, "test::Dated");
        String json = SourceInformation.stripAll(ProtocolEmitter.emitElement(written));
        assertTrue(json.contains("\"writeMode\":{\"_type\":\"batch_milestoned_business_temporal\",\"businessTemporalField\":"
                + "\"AS_OF\",\"coalesceTimelineMode\":\"CoalesceTimeline\"}"), json);
        assertTrue(json.contains("\"temporalPassThrough\":{\"disableBusinessTimelineValidation\":true,\"infinityDate\":{"), json);
        assertTrue(json.contains("{\"businessTemporalField\":\"THEN\",\"ingestPartitionColumns\""), json);
        Protocol.PIngest again = (Protocol.PIngest) ModelReader.readElement(json);
        assertEquals(json, SourceInformation.stripAll(ProtocolEmitter.emitElement(again)));
        String text = "###Lakehouse\n" + com.legend.protocol.ModelComposer.element(again) + "\n";
        assertTrue(text.contains("'THE POSITIONS'( ") && text.contains("'THE QTY': "), text);
        assertEquals(json, SourceInformation.stripAll(ProtocolEmitter.emitElement(ingest(text, "test::Dated"))));
        // legend-studio's dataset says its field in its write mode, or beside it
        String inside = json.replace("{\"businessTemporalField\":\"THEN\",", "{").replaceFirst("(\"name\":\"THEN\".*?\"storageLayoutPartitionColumns\":\\[\\])",
                "$1,\"writeMode\":{\"_type\":\"batch_milestoned_business_temporal\",\"businessTemporalField\":\"THEN\"}");
        assertEquals("THEN", java.util.Objects.requireNonNull(((Protocol.PIngest) ModelReader.readElement(inside)).datasets()
                .get(2).businessTime()).field());

        ModelContext ctx = Compiler.compileModel(DATED);
        DatabaseDefinition.TableDefinition table = ctx.findOwnTableDefinition("test::Dated", "THE POSITIONS").orElseThrow();
        assertEquals(List.of("ID", "AS_OF", "THE QTY", "LAKE_DIGEST", "LAKE_IN_ID", "LAKE_OUT_ID", "LAKE_FROM", "LAKE_THRU"),
                table.columns().stream().map(c -> c.name()).toList());
        assertEquals(List.of("ID", "LAKE_IN_ID", "LAKE_FROM"), table.columns().stream().filter(c -> c.primaryKey()).map(c ->
                c.name()).toList(), "a key that names the date is read without it");
        assertEquals(List.of("LAKE_FROM", "LAKE_THRU"), List.of(java.util.Objects.requireNonNull(table.milestoning()).business()
                .from(), table.milestoning().business().thru()));
    }

    @Test
    void whatSaysNoDatesOrSaysThemTwiceIsRefusedByName() {
        String mode = " writeMode=BatchMilestonedBusinessTemporal ";
        String d = "[ D( ID: Varchar(8)[1], AS_OF: StrictDate[1], AT: Timestamp[1], MAYBE: StrictDate, N: Int[1] ) pk=[ ID ]; ]";
        String lake = "###Lakehouse\nIngest t::I Delta<CSV>";
        String both = "temporalPassThrough=TemporalPassThrough(lakeFrom='AS_OF', lakeThru='MAYBE') ";
        modelRefused(lake + mode + d, "does not say where a row's come from");
        modelRefused(lake + mode + "businessTemporalField=AS_OF " + both + d, "says its rows' dates twice");
        modelRefused(lake + mode + "businessTemporalField=NOPE " + d, "'NOPE', which is not one of its columns, and its ingest"
                + " names no class for what a delivery says of itself");
        modelRefused(lake + mode + "businessTemporalField=MAYBE " + d, "'MAYBE', may be empty: write the column [1]");
        modelRefused(lake + mode + "businessTemporalField=N " + d, "'N', which is typed INT: a row's dates are days or times");
        modelRefused(lake + mode + both + "coalesceTimelineMode=CoalesceTimeline " + d, "which are kept as written");
        modelRefused(lake.replace("Delta", "Snapshot") + mode + "businessTemporalField=AT " + d, "a day says its day (StrictDate)");
        modelRefused(lake.replace("Delta", "Snapshot") + mode + both + d, "a file of whole periods is a TemporalSnapshot or a Delta");
        modelRefused(lake.replace("Delta", "TemporalSnapshot") + " writeMode=BatchMilestoned " + d, "is read from a"
                + " TemporalSnapshot, everything true on every day, which only writeMode=BatchMilestonedBusinessTemporal keeps");
        modelRefused(lake + mode + "businessTemporalField=AS_OF " + d.replace("pk=[ ID ]", "pk=[ ID, AS_OF ]"
                + " ingestPartitionColumns=[ AS_OF ]"), "is partitioned by 'AS_OF', the day a row starts");
        modelRefused(lake + mode + "businessTemporalField=AS_OF " + d.replace("N: Int[1]", "LAKE_THRU: Int"),
                "which its batch milestoning adds");
        modelRefused(lake + mode + "businessTemporalField=AS_OF " + d.replace("pk=[ ID ]", "pk=[ AS_OF ]"), "names no key");
        String info = "###Pure\nClass t::Info { day: StrictDate[1]; note: String[1]; some: StrictDate[0..1]; }\n" + lake
                + " batchAttributesType=t::Info" + mode;
        assertTrue(Compiler.compileModel(info + "businessTemporalField=day " + d).findIngest("t::I").isPresent());
        modelRefused(info + "businessTemporalField=nope " + d, "neither a column of a dataset nor a property of t::Info");
        modelRefused(info + "businessTemporalField=note " + d, "a property of t::Info that is no day");
        modelRefused(info + "businessTemporalField=some " + d, "that a delivery may leave out");
        refused("Ingest t::I Delta<CSV> businessTemporalField=AS_OF writeMode=BatchMilestoned [ T( c: Int ); ]", "which only"
                + " writeMode=BatchMilestonedBusinessTemporal keeps");
        refused("Ingest t::I Delta<CSV>" + mode + "temporalPassThrough=TemporalPassThrough(lakeFrom='A') [ T( c: Int ); ]",
                "names the columns that hold a row's two dates");
        refused("Ingest t::I Delta<CSV>" + mode + "coalesceTimelineMode=Yes [ T( c: Int ); ]", "unknown coalesceTimelineMode");
    }

    /** The tag {@code lake::landing.keepAtLeast}: the least share of a table's rows a snapshot leaves, of every dataset or
     *  of the one it names, its profile the model's own; and each way one says nothing lite can hold a load to. */
    @Test
    void anIngestSaysTheLeastShareOfItsRowsASnapshotLeaves() {
        String profile = "###Pure\nProfile lake::landing { tags: [keepAtLeast]; }\n";
        String lakehouse = "###Lakehouse\n";
        String half = "{lake::landing.keepAtLeast = '50%'} ";
        String ingest = half + "t::I Snapshot<CSV> [ D( ID: BigInt[1] ) pk=[ ID ] writeMode=BatchMilestoned; 'THE BREACHES'( ID:"
                + " BigInt[1] ) pk=[ ID ] writeMode=BatchMilestoned; ADDED( ID: BigInt[1] ) writeMode=AppendOnly; ]";
        java.util.function.UnaryOperator<String> said = more -> profile + lakehouse + "Ingest " + ingest.replace("'50%'",
                "'50%'" + more);
        String every = ", lake::landing.keepAtLeast = ";
        var read = Compiler.compileModel(said.apply(every + "'THE BREACHES 0%'")).findIngest("t::I").orElseThrow();
        assertEquals(List.of(50, 0), read.ingest().datasets().stream().limit(2).map(read::keepsAtLeast).toList());
        // Legend's JSON of one says the same, and so does its text again
        Protocol.Element json = ModelReader.readElement(ProtocolEmitter.emitElement(ingest(said.apply(every
                + "'BREACHES 0%'").replace("'THE BREACHES'(", "BREACHES("), "t::I")));
        for (Protocol.Element again : List.of(json, ingest(lakehouse + ModelComposer.element(json) + "\n", "t::I"))) {
            var same = new com.legend.model.IngestDefinition("t::I", (Protocol.PIngest) again);
            assertEquals(List.of(50, 0), same.ingest().datasets().stream().limit(2).map(same::keepsAtLeast).toList());
        }
        // by an import, as any annotation; and an ingest that says none keeps no share
        String imports = "import lake::*;\n";
        var imported = Compiler.compileModel(profile + lakehouse + imports + "Ingest " + ingest.replace("{lake::", "{"))
                .findIngest("t::I").orElseThrow();
        assertEquals(50, imported.keepsAtLeast(imported.ingest().datasets().getFirst()));
        var none = Compiler.compileModel(lakehouse + "Ingest " + ingest.replace(half, "")).findIngest("t::I").orElseThrow();
        assertNull(none.keepsAtLeast(none.ingest().datasets().getFirst()));
        // the profile is the model's, and the tag one of its own
        modelRefused(lakehouse + "Ingest " + ingest, "Can't find the profile 'lake::landing'");
        modelRefused(said.apply("").replace("tags: [keepAtLeast]", "tags: [keepAtleast]"), "Can't find tag 'keepAtLeast'");
        // each of its annotations as a class's, in every edition
        String annotated = "Class t::C { id: Integer[1]; }\n";
        for (Edition edition : Edition.values()) {
            for (String annotation : List.of("<<gone::P.x>> ", "{gone::P.x = ''} ", "<<lake::landing.x>> ",
                    "{lake::landing.x = ''} ")) {
                assertEquals(refusal(profile + annotated.replace("t::C", annotation + "t::C"), edition), refusal(
                        said.apply("").replace(half, annotation), edition), edition + " " + annotation);
            }
        }
        for (String unsaid : List.of("50", "50 %", "101%", "1.5%", "-1%", "05%", "D", "", "half")) {
            modelRefused(said.apply("").replace("'50%'", "'" + unsaid + "'"), "the ingest 't::I' is tagged"
                    + " lake::landing.keepAtLeast = '" + unsaid + "': it is a share of a table's rows, 0% to 100%");
        }
        modelRefused(said.apply(every + "'BREACHES 0%'"), "= 'BREACHES 0%', and has no dataset 'BREACHES'");
        modelRefused(said.apply(every + "'60%'"), "= '60%', and says another share of every dataset");
        modelRefused(said.apply(every + "'D 1%'" + every + "'D 2%'"), "= 'D 2%', and says another share of that dataset");
        modelRefused(said.apply(every + "'ADDED 1%'"), "= 'ADDED 1%', and that dataset is not given whole");
        modelRefused(said.apply("").replace("Snapshot<CSV>", "Delta<CSV>"), "= '50%', and none of its datasets is given whole");
        // of what says only what changed or is new, that its file may have no rows, and nothing else
        var added = Compiler.compileModel(said.apply(every + "'ADDED 0%'")).findIngest("t::I").orElseThrow();
        assertEquals(List.of(50, 50, 0), added.ingest().datasets().stream().map(added::keepsAtLeast).toList());
        for (String may : List.of("0%", "D 0%")) {
            var changes = Compiler.compileModel(said.apply("").replace("'50%'", "'" + may + "'").replace("Snapshot<CSV>",
                    "Delta<CSV>")).findIngest("t::I").orElseThrow();
            assertEquals(0, changes.keepsAtLeast(changes.ingest().datasets().getFirst()));
        }
        modelRefused(said.apply("").replace("'50%'", "'D 1%'").replace("Snapshot<CSV>", "Delta<CSV>"), "of its files 0% alone"
                + " may be said, that they may be empty");
    }

    /** Why {@code edition} refuses {@code model}, which it does, but for where in its text. */
    private static List<String> refusal(String model, Edition edition) {
        List<String> why = Compiler.compileFailures(model, edition).stream().map(e -> String.valueOf(e.getMessage())
                .replaceFirst("^\\[\\d+:\\d+] ", "")).toList();
        assertEquals(1, why.size(), model);
        return why;
    }

    private static void modelRefused(String text, String message) {
        ModelException e = assertThrows(ModelException.class, () -> Compiler.compileModel(text));
        assertTrue(String.valueOf(e.getMessage()).contains(message), text + "\n -> " + e.getMessage());
    }
}
