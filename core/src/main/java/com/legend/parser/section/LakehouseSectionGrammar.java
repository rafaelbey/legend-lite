// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser.section;

import com.legend.lexer.TokenType;
import com.legend.parser.TokenStreamCursor;
import com.legend.protocol.Protocol;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * THE {@code ###Lakehouse} grammar: the {@code Ingest} element (docs/DEEPHAVEN_TABLES_AND_SOURCES_2026_10_29.md §3a),
 * a declared lite extension (docs/OWN_CORPUS_DECISIONS.md LITE-DESIGN-lakehouse). Legend's own grammar is closed --
 * legend-engine's public history never held it -- so the form Studio shows written is kept exactly,
 *
 * <pre>
 * Ingest test::IngestDefinition Snapshot&lt;CSV&gt; owner=AppDir(production='297484')
 * [
 *   TEST_TABLE( int_val: Int, varchar_val: Varchar(500) ) pk=[ int_val ];
 * ]
 * </pre>
 *
 * and every other field is spelled by that form's conventions, {@code key=value} on the header and each dataset, the
 * key the wire's field name: {@code datasetGroup=}, {@code writeMode=}, {@code deleteIndicator=}, {@code autoTrigger=},
 * {@code barrier=}, {@code batchAttributesType=}, {@code retention=}, {@code privacyClassification=} and the partition and cluster column lists. The read modes and formats are Legend's
 * ({@code Snapshot}, {@code Delta}; {@code CSV}, {@code Parquet}, {@code JSON}, {@code Avro}); an ingest of materialized
 * views alone writes none, as legend-studio's fixtures hold one. Lite's additions (docs/DEPLOYMENT_DESIGN_2026_11_14.md
 * §5): a pull's {@code schedule=}, a dataset's {@code retention}, and a dataset made by a read of another store's table
 * ({@code |#>{db.table}#}). Lite's retired words ({@code Stream}, {@code Pull<...>}, {@code LatestByKey}) are refused
 * by name with their replacements.
 *
 * <p>The engine's dialect never reaches here: it refuses the section as unknown, in its own words
 * ({@code PmcdParser}). The SPI's re-lex does (at the engine's dialect), and is refused the same way.
 */
public final class LakehouseSectionGrammar implements ElementwiseSectionGrammar {

    /** The one stateless instance the registry hands out. */
    public static final LakehouseSectionGrammar INSTANCE = new LakehouseSectionGrammar();

    private LakehouseSectionGrammar() {
    }

    @Override
    public String name() {
        return "Lakehouse";
    }

    @Override
    public String qualifiedNameOf(Protocol.Element e) {
        return Protocol.pathOf(e);
    }

    @Override
    public Protocol.Element parseOne(TokenStreamCursor c) {
        if (c.dialect().refusesLiteExtensions()) {
            throw c.error("'Lakehouse' is not a known section parser");
        }
        if (!c.isIdentifierToken(c.peek())) {
            throw c.error("unsupported ###Lakehouse element: " + c.safeText());
        }
        return switch (c.safeText()) {
            case "Ingest" -> parseIngest(c);
            case "Deployment" -> parseDeployment(c);
            default -> throw c.error("unsupported ###Lakehouse element: " + c.safeText() + " (Ingest, Deployment)");
        };
    }

    /**
     * {@code Deployment qn { deploys: [ ... ]; sources: [ conn: [ store, ... ], ... ]; live: conn keep [ ... ];
     * history: conn keep [ ... ]; }} -- lite's (docs/DEPLOYMENT_DESIGN_2026_11_14.md §8): every field once, the
     * deployed elements, {@code [ ]} for a deployment that queries alone run on, and a target required.
     */
    private static Protocol.PDeployment parseDeployment(TokenStreamCursor c) {
        SectionParse.Head h = SectionParse.head(c, "Deployment");
        c.expect(TokenType.BRACE_OPEN);
        List<String> deploys = null;
        List<Protocol.PDeploymentSource> sources = List.of();
        Protocol.PDeploymentTarget live = null;
        Protocol.PDeploymentTarget history = null;
        Set<String> seen = new HashSet<>();
        while (c.peek() != TokenType.BRACE_CLOSE) {
            String key = c.parseIdentifier();
            TokenStreamCursor.once(seen, key, c);
            c.expect(TokenType.COLON);
            switch (key) {
                case "deploys" -> deploys = pathList(c);
                case "sources" -> {
                    c.expect(TokenType.BRACKET_OPEN);
                    List<Protocol.PDeploymentSource> out = new ArrayList<>();
                    while (c.peek() != TokenType.BRACKET_CLOSE) {
                        String connection = c.parseQualifiedName();
                        c.expect(TokenType.COLON);
                        out.add(new Protocol.PDeploymentSource(connection, pathList(c)));
                        if (c.peek() != TokenType.BRACKET_CLOSE) {
                            c.expect(TokenType.COMMA);
                        }
                    }
                    c.expect(TokenType.BRACKET_CLOSE);
                    sources = List.copyOf(out);
                }
                case "live" -> live = parseTarget(c);
                case "history" -> history = parseTarget(c);
                default -> throw c.error("unknown Deployment field '" + key + "' (deploys, sources, live, history)");
            }
            c.expect(TokenType.SEMI_COLON);
        }
        c.expect(TokenType.BRACE_CLOSE);
        if (deploys == null) {
            throw c.error("the deployment '" + h.name() + "' does not say what it deploys (deploys: [ ... ];, or"
                    + " deploys: [ ]; for one that queries alone run on)");
        }
        if (live == null && history == null) {
            throw c.error("the deployment '" + h.name() + "' names no target (live: ..., history: ...)");
        }
        return new Protocol.PDeployment(h.pkg(), h.name(), h.dec().stereotypes(), h.dec().taggedValues(), deploys,
                sources, live, history, c.spanOf(h.declStart(), c.pos() - 1));
    }

    /** {@code [ a::B, c::D ]}. */
    private static List<String> pathList(TokenStreamCursor c) {
        c.expect(TokenType.BRACKET_OPEN);
        List<String> out = new ArrayList<>();
        while (c.peek() != TokenType.BRACKET_CLOSE) {
            out.add(c.parseQualifiedName());
            if (c.peek() != TokenType.BRACKET_CLOSE) {
                c.expect(TokenType.COMMA);
            }
        }
        c.expect(TokenType.BRACKET_CLOSE);
        return List.copyOf(out);
    }

    /** {@code conn as Iceberg(catalog=c, namespace='n') keep [ scope: rule, ... ]}: how its tables are kept is optional (the
     *  database's own way), so is the catalog they are in (the database's own), and so is the keep list (an engine that
     *  keeps all it is sent). */
    private static Protocol.PDeploymentTarget parseTarget(TokenStreamCursor c) {
        String connection = c.parseQualifiedName();
        Protocol.PTableFormat format = null;
        Protocol.PTableCatalog catalog = null;
        if (c.isIdentifierToken(c.peek()) && "as".equals(c.safeText())) {
            c.advance();
            String word = c.parseIdentifier();
            format = Protocol.PTableFormat.of(word);
            if (format == null) {
                throw c.error("unknown table format '" + word + "' (Iceberg)");
            }
            if (c.peek() == TokenType.PAREN_OPEN) {
                catalog = parseCatalog(c, word);
            }
        }
        List<Protocol.PKeep> keep = new ArrayList<>();
        if (c.isIdentifierToken(c.peek()) && "keep".equals(c.safeText())) {
            c.advance();
            c.expect(TokenType.BRACKET_OPEN);
            Set<String> scopes = new HashSet<>();
            while (c.peek() != TokenType.BRACKET_CLOSE) {
                String scope = c.parseIdentifier();
                if (!scopes.add(scope)) {
                    throw c.error("the keep scope '" + scope + "' is given twice");
                }
                c.expect(TokenType.COLON);
                keep.add(new Protocol.PKeep(scope, parseKeepRule(c)));
                if (c.peek() != TokenType.BRACKET_CLOSE) {
                    c.expect(TokenType.COMMA);
                }
            }
            c.expect(TokenType.BRACKET_CLOSE);
        }
        return new Protocol.PDeploymentTarget(connection, format, catalog, keep);
    }

    /** {@code (catalog=a::Lake, namespace='desk')}, after the {@code format}: both, once each, in either order. */
    private static Protocol.PTableCatalog parseCatalog(TokenStreamCursor c, String format) {
        c.expect(TokenType.PAREN_OPEN);
        String connection = null;
        String namespace = null;
        Set<String> seen = new HashSet<>();
        while (c.peek() != TokenType.PAREN_CLOSE) {
            String key = c.parseIdentifier();
            TokenStreamCursor.once(seen, key, c);
            c.expect(TokenType.EQUAL);
            switch (key) {
                case "catalog" -> connection = c.parseQualifiedName();
                case "namespace" -> namespace = SectionParse.stringValue(c);
                default -> throw c.error("unknown " + format + " setting '" + key + "' (catalog, namespace)");
            }
            if (c.peek() != TokenType.PAREN_CLOSE) {
                c.expect(TokenType.COMMA);
            }
        }
        c.expect(TokenType.PAREN_CLOSE);
        if (connection == null || namespace == null || namespace.strip().isEmpty()) {
            throw c.error(format + "(...) says the catalog its tables are in and the namespace of it: (catalog=a::Catalog,"
                    + " namespace='desk')");
        }
        return new Protocol.PTableCatalog(connection, namespace);
    }

    /** {@code LastRows(n)}, {@code Last('PT8H')}, {@code all}, {@code current}, {@code versions}. */
    private static Protocol.PKeepRule parseKeepRule(TokenStreamCursor c) {
        String kind = c.parseIdentifier();
        return switch (kind) {
            case "all" -> new Protocol.PKeepAll();
            case "current" -> new Protocol.PKeepCurrent();
            case "versions" -> new Protocol.PKeepVersions();
            case "LastRows" -> {
                c.expect(TokenType.PAREN_OPEN);
                long rows = c.consumeLong();
                if (rows <= 0) {
                    throw c.error("a keep holds at least one row, not " + rows);
                }
                c.expect(TokenType.PAREN_CLOSE);
                yield new Protocol.PKeepRows(rows);
            }
            case "Last" -> {
                c.expect(TokenType.PAREN_OPEN);
                String d = duration(c, "a keep");
                c.expect(TokenType.PAREN_CLOSE);
                yield new Protocol.PKeepFor(d);
            }
            default -> throw c.error("unknown keep '" + kind + "' (LastRows(n), Last('PT8H'), all, current, versions)");
        };
    }

    /** {@code Ingest qn [<read mode>] [key=value ...] [ <datasets> ]}. */
    private static Protocol.PIngest parseIngest(TokenStreamCursor c) {
        SectionParse.Head h = SectionParse.head(c, "Ingest");
        // a read mode is a word not followed by '=' (a header field is); none for an ingest of views alone
        String kind = null;
        Protocol.PIngestFormat format = null;
        if (c.peek() != TokenType.BRACKET_OPEN && c.peek(1) != TokenType.EQUAL) {
            kind = c.parseIdentifier();
            String retired = com.legend.protocol.IngestWords.RETIRED_READ_MODES.get(kind);
            if (retired != null) {
                throw c.error(retired);
            }
            if (!com.legend.protocol.IngestWords.READ_MODES.contains(kind)) {
                throw c.error("unknown read mode '" + kind + "' (Snapshot, Delta, TemporalSnapshot)");
            }
            if (c.match(TokenType.LESS_THAN)) {
                format = parseFormat(c);
                c.expect(TokenType.GREATER_THAN);
            }
        }
        Protocol.PIngestDeleteIndicator deleteIndicator = null;
        Protocol.PIngestSchedule schedule = null;
        Protocol.PIngestOwner owner = null;
        String datasetGroup = null;
        String writeMode = null;
        Protocol.PIngestBusinessTime time = null;
        Boolean autoTrigger = null;
        com.legend.protocol.spec.LambdaFunction barrier = null;
        String batchAttributesType = null;
        Set<String> seen = new HashSet<>();
        while (c.peek() != TokenType.BRACKET_OPEN) {
            String key = c.parseIdentifier();
            TokenStreamCursor.once(seen, key, c);
            c.expect(TokenType.EQUAL);
            switch (key) {
                case "owner" -> owner = parseOwner(c);
                case "datasetGroup" -> datasetGroup = c.parseIdentifier();
                case "writeMode" -> writeMode = parseWriteMode(c);
                case "businessTemporalField", "temporalPassThrough", "coalesceTimelineMode" ->
                    time = businessTime(time, key, c);
                case "deleteIndicator" -> deleteIndicator = parseDeleteIndicator(c);
                case "schedule" -> schedule = parseSchedule(c);
                case "autoTrigger" -> autoTrigger = SectionParse.booleanValue(c);
                case "barrier" -> barrier = parseBarrier(c);
                case "batchAttributesType" -> batchAttributesType = c.parseQualifiedName();
                default -> throw c.error("unknown Ingest field '" + key
                        + "' (owner, datasetGroup, writeMode, businessTemporalField, temporalPassThrough,"
                        + " coalesceTimelineMode, deleteIndicator, schedule, autoTrigger,"
                        + " barrier, batchAttributesType)");
            }
        }
        if (time != null && !com.legend.protocol.IngestWords.BUSINESS_TEMPORAL.equals(writeMode)) {
            throw c.error("the ingest '" + h.name() + "' says the dates its rows hold for, which only"
                    + " writeMode=BatchMilestonedBusinessTemporal keeps");
        }
        if (deleteIndicator != null && !"Delta".equals(kind)) {
            throw c.error("a delete indicator marks a delta's deletes: the ingest '" + h.name() + "' is "
                    + (kind == null ? "no read" : kind) + ", not Delta");
        }
        if (schedule != null && !"Snapshot".equals(kind)) {
            throw c.error("a pull's schedule runs a query for the whole set each time: the ingest '" + h.name()
                    + "' is " + (kind == null ? "no read" : kind) + ", not Snapshot");
        }
        Protocol.PIngestReadMode readMode = kind == null ? null
                : new Protocol.PIngestReadMode(kind, format, deleteIndicator);
        c.expect(TokenType.BRACKET_OPEN);
        List<Protocol.PIngestDataset> datasets = new ArrayList<>();
        Set<String> names = new HashSet<>();
        while (c.peek() != TokenType.BRACKET_CLOSE) {
            Protocol.PIngestDataset d = parseDataset(c);
            if (!names.add(d.name())) {
                throw c.error("the dataset '" + d.name() + "' is declared twice");
            }
            datasets.add(d);
        }
        c.expect(TokenType.BRACKET_CLOSE);
        if (datasets.isEmpty()) {
            throw c.error("the ingest '" + h.name() + "' declares no dataset");
        }
        return new Protocol.PIngest(h.pkg(), h.name(), h.dec().stereotypes(), h.dec().taggedValues(), readMode,
                schedule, owner, datasetGroup, writeMode, time, autoTrigger, barrier, batchAttributesType, datasets,
                c.spanOf(h.declStart(), c.pos() - 1));
    }

    /** {@code {latest | $latest->filter(r|!$r.is_new)->size() == 0}}. */
    private static com.legend.protocol.spec.LambdaFunction parseBarrier(TokenStreamCursor c) {
        int from = c.pos();
        if (c.peek() == TokenType.BRACE_OPEN) {
            int depth = 0;
            do {
                if (c.atEnd()) {
                    throw c.error("the barrier's function is not closed");
                }
                depth += c.peek() == TokenType.BRACE_OPEN ? 1 : c.peek() == TokenType.BRACE_CLOSE ? -1 : 0;
                c.advance();
            } while (depth > 0);
            if (com.legend.parser.SpecParser.parse(c.tokens().slice(from, c.pos()), c.dialect())
                    instanceof com.legend.protocol.spec.LambdaFunction barrier) {
                return barrier;
            }
        }
        throw c.error("a barrier is a function in braces, {latest | <true where the views are to be refreshed>}");
    }

    /** {@code CSV}, or {@code CSV(fieldDelimiter='|', headerRowsToSkipCount=0, dateFormat='dd/MM/yyyy',
     *  columnOverrides=[ColumnOverride(column='AT', timeZone='Asia/Tokyo')])}. */
    private static Protocol.PIngestFormat parseFormat(TokenStreamCursor c) {
        String type = c.parseIdentifier();
        if (!com.legend.protocol.IngestWords.FORMATS.contains(type)) {
            throw c.error("unknown format '" + type + "' (CSV, Parquet, JSON, Avro)");
        }
        if (type.equals("Parquet") && c.peek() == TokenType.PAREN_OPEN) {
            return new Protocol.PIngestFormat(type, Protocol.PIngestLayout.UNSAID, new Protocol.PIngestTimes(null, null,
                    null), List.of(), parseScan(c));
        }
        if (!type.equals("CSV") || c.peek() != TokenType.PAREN_OPEN) {
            return new Protocol.PIngestFormat(type);
        }
        List<Protocol.PIngestColumnOverride> overrides = new ArrayList<>();
        java.util.Map<String, Object> layout = new java.util.HashMap<>();
        Protocol.PIngestTimes times = parseTimes(c, type, com.legend.protocol.IngestWords.CSV_SETTINGS, key -> {
            switch (key) {
                case "fieldDelimiter", "recordDelimiter", "quoteCharacter", "escapeCharacter" ->
                        layout.put(key, SectionParse.stringValue(c));
                case "parseHeader", "replaceInvalidCharacters" -> layout.put(key, SectionParse.booleanValue(c));
                case "headerRowsToSkipCount" -> layout.put(key, c.consumeLong());
                case "columnOverrides" -> {
                    c.expect(TokenType.BRACKET_OPEN);
                    while (c.peek() != TokenType.BRACKET_CLOSE) {
                        String kind = c.parseIdentifier();
                        if (!kind.equals("ColumnOverride")) {
                            throw c.error("unknown column override '" + kind + "' (ColumnOverride)");
                        }
                        List<String> column = new ArrayList<>();
                        Protocol.PIngestTimes its = parseTimes(c, kind, List.of("column"), k -> {
                            if (k.equals("column")) {
                                column.add(SectionParse.stringValue(c));
                            }
                            return k.equals("column");
                        });
                        if (column.isEmpty()) {
                            throw c.error("a column override names its column (column='...')");
                        }
                        overrides.add(new Protocol.PIngestColumnOverride(column.getFirst(), its));
                        if (c.peek() != TokenType.BRACKET_CLOSE) {
                            c.expect(TokenType.COMMA);
                        }
                    }
                    c.expect(TokenType.BRACKET_CLOSE);
                }
                default -> {
                    if (com.legend.protocol.IngestWords.CSV_SETTINGS_UNREAD.contains(key)) {
                        throw c.error("the CSV setting " + key + ": lite does not read it yet");
                    }
                    return false;
                }
            }
            return true;
        });
        return new Protocol.PIngestFormat(type, new Protocol.PIngestLayout((String) layout.get("fieldDelimiter"),
                (String) layout.get("recordDelimiter"), (Long) layout.get("headerRowsToSkipCount"),
                (Boolean) layout.get("parseHeader"), (String) layout.get("quoteCharacter"),
                (String) layout.get("escapeCharacter"), (Boolean) layout.get("replaceInvalidCharacters")), times, overrides);
    }

    /** {@code (useVectorizedScanner=true, replaceInvalidCharacters=false)}. */
    private static Protocol.PIngestScan parseScan(TokenStreamCursor c) {
        Boolean vectorized = null;
        Boolean replace = null;
        Set<String> seen = new HashSet<>();
        c.expect(TokenType.PAREN_OPEN);
        while (c.peek() != TokenType.PAREN_CLOSE) {
            String key = c.parseIdentifier();
            TokenStreamCursor.once(seen, key, c);
            c.expect(TokenType.EQUAL);
            switch (key) {
                case "useVectorizedScanner" -> vectorized = SectionParse.booleanValue(c);
                case "replaceInvalidCharacters" -> replace = SectionParse.booleanValue(c);
                default -> throw c.error("unknown Parquet field '" + key + "' (useVectorizedScanner,"
                        + " replaceInvalidCharacters)");
            }
            if (c.peek() != TokenType.PAREN_CLOSE) {
                c.expect(TokenType.COMMA);
            }
        }
        c.expect(TokenType.PAREN_CLOSE);
        return new Protocol.PIngestScan(vectorized, replace);
    }

    /** {@code (dateFormat='...', timestampFormat='...', timeZone='...')}, and the fields {@code of} has {@code besides},
     *  each of which {@code read} reads the value of, and says whether it has. */
    private static Protocol.PIngestTimes parseTimes(TokenStreamCursor c, String of, List<String> besides,
            java.util.function.Predicate<String> read) {
        String dateFormat = null;
        String timestampFormat = null;
        String timeZone = null;
        Set<String> seen = new HashSet<>();
        c.expect(TokenType.PAREN_OPEN);
        while (c.peek() != TokenType.PAREN_CLOSE) {
            String key = c.parseIdentifier();
            TokenStreamCursor.once(seen, key, c);
            c.expect(TokenType.EQUAL);
            switch (key) {
                case "dateFormat" -> dateFormat = SectionParse.stringValue(c);
                case "timestampFormat" -> timestampFormat = SectionParse.stringValue(c);
                case "timeZone" -> timeZone = SectionParse.stringValue(c);
                default -> {
                    if (!read.test(key)) {
                        throw c.error("unknown " + of + " field '" + key + "' (dateFormat, timestampFormat, timeZone, "
                                + String.join(", ", besides) + ")");
                    }
                }
            }
            if (c.peek() != TokenType.PAREN_CLOSE) {
                c.expect(TokenType.COMMA);
            }
        }
        c.expect(TokenType.PAREN_CLOSE);
        return new Protocol.PIngestTimes(dateFormat, timestampFormat, timeZone);
    }

    /** {@code DeleteIndicator(deleteField='DELETED', deleteValues=['true', 'Y'])}. */
    private static Protocol.PIngestDeleteIndicator parseDeleteIndicator(TokenStreamCursor c) {
        String kind = c.parseIdentifier();
        if (!kind.equals("DeleteIndicator")) {
            throw c.error("unknown delete indicator '" + kind + "' (DeleteIndicator)");
        }
        c.expect(TokenType.PAREN_OPEN);
        String field = null;
        List<String> values = null;
        Set<String> seen = new HashSet<>();
        while (c.peek() != TokenType.PAREN_CLOSE) {
            String key = c.parseIdentifier();
            TokenStreamCursor.once(seen, key, c);
            c.expect(TokenType.EQUAL);
            switch (key) {
                case "deleteField" -> field = SectionParse.stringValue(c);
                case "deleteValues" -> {
                    c.expect(TokenType.BRACKET_OPEN);
                    values = new ArrayList<>();
                    while (c.peek() != TokenType.BRACKET_CLOSE) {
                        values.add(SectionParse.stringValue(c));
                        if (c.peek() != TokenType.BRACKET_CLOSE) {
                            c.expect(TokenType.COMMA);
                        }
                    }
                    c.expect(TokenType.BRACKET_CLOSE);
                }
                default -> throw c.error("unknown DeleteIndicator field '" + key + "' (deleteField, deleteValues)");
            }
            if (c.peek() != TokenType.PAREN_CLOSE) {
                c.expect(TokenType.COMMA);
            }
        }
        c.expect(TokenType.PAREN_CLOSE);
        if (field == null || values == null || values.isEmpty()) {
            throw c.error("a delete indicator names its field and at least one value (deleteField='...',"
                    + " deleteValues=['...'])");
        }
        return new Protocol.PIngestDeleteIndicator(field, values);
    }

    /** {@code Daily('06:00', 'America/New_York')} or {@code Every('PT15M')}. */
    private static Protocol.PIngestSchedule parseSchedule(TokenStreamCursor c) {
        String schedule = c.parseIdentifier();
        c.expect(TokenType.PAREN_OPEN);
        Protocol.PIngestSchedule s = switch (schedule) {
            case "Daily" -> {
                String time = SectionParse.stringValue(c);
                if (!com.legend.protocol.IngestWords.isTimeOfDay(time)) {
                    throw c.error("a pull's time of day is HH:MM, not '" + time + "'");
                }
                c.expect(TokenType.COMMA);
                String zone = SectionParse.stringValue(c);
                if (!com.legend.protocol.IngestWords.isZone(zone)) {
                    throw c.error("a pull's time zone is a named zone (America/New_York, UTC), not '" + zone + "'");
                }
                yield new Protocol.PIngestDaily(time, zone);
            }
            case "Every" -> new Protocol.PIngestEvery(duration(c, "a pull's interval"));
            default -> throw c.error("unknown pull schedule '" + schedule + "' (Daily, Every)");
        };
        c.expect(TokenType.PAREN_CLOSE);
        return s;
    }

    /** {@code AppDir(production='111111', prodParallel='222222')}. */
    private static Protocol.PIngestOwner parseOwner(TokenStreamCursor c) {
        String kind = c.parseIdentifier();
        if (!kind.equals("AppDir")) {
            throw c.error("unknown owner '" + kind + "' (AppDir)");
        }
        c.expect(TokenType.PAREN_OPEN);
        String production = null;
        String prodParallel = null;
        Set<String> seen = new HashSet<>();
        while (c.peek() != TokenType.PAREN_CLOSE) {
            String key = c.parseIdentifier();
            TokenStreamCursor.once(seen, key, c);
            c.expect(TokenType.EQUAL);
            String id = SectionParse.stringValue(c);
            if (!com.legend.protocol.IngestWords.isAppDirId(id)) {
                throw c.error("an application directory id is digits, not '" + id + "'");
            }
            switch (key) {
                case "production" -> production = id;
                case "prodParallel" -> prodParallel = id;
                default -> throw c.error("unknown AppDir field '" + key + "' (production, prodParallel)");
            }
            if (c.peek() != TokenType.PAREN_CLOSE) {
                c.expect(TokenType.COMMA);
            }
        }
        c.expect(TokenType.PAREN_CLOSE);
        if (production == null) {
            throw c.error("an AppDir owner names its production deployment");
        }
        return new Protocol.PIngestOwner(production, prodParallel);
    }

    /** What is written of the dates a row holds for, beside its write mode: {@code before}, and the field {@code key}. */
    private static Protocol.PIngestBusinessTime businessTime(Protocol.@com.legend.base.Nullable PIngestBusinessTime before,
            String key, TokenStreamCursor c) {
        Protocol.PIngestBusinessTime all = before != null ? before : new Protocol.PIngestBusinessTime(null, null, null);
        return switch (key) {
            case "businessTemporalField" ->
                new Protocol.PIngestBusinessTime(c.parseIdentifier(), all.passThrough(), all.coalesceTimelineMode());
            case "temporalPassThrough" ->
                new Protocol.PIngestBusinessTime(all.field(), parsePassThrough(c), all.coalesceTimelineMode());
            default -> {
                String mode = c.parseIdentifier();
                if (!com.legend.protocol.IngestWords.COALESCE_MODES.contains(mode)) {
                    throw c.error("unknown coalesceTimelineMode '" + mode + "' ("
                            + String.join(", ", com.legend.protocol.IngestWords.COALESCE_MODES) + ")");
                }
                yield new Protocol.PIngestBusinessTime(all.field(), all.passThrough(), mode);
            }
        };
    }

    /** {@code TemporalPassThrough(lakeFrom='VALID_FROM', lakeThru='VALID_THRU', infinityDate=%9999-12-31)}. */
    private static Protocol.PIngestPassThrough parsePassThrough(TokenStreamCursor c) {
        String kind = c.parseIdentifier();
        if (!kind.equals("TemporalPassThrough")) {
            throw c.error("unknown temporalPassThrough '" + kind + "' (TemporalPassThrough)");
        }
        String from = null;
        String thru = null;
        boolean unchecked = false;
        com.legend.protocol.spec.ValueSpecification infinity = null;
        String cutoff = null;
        Set<String> seen = new HashSet<>();
        c.expect(TokenType.PAREN_OPEN);
        while (c.peek() != TokenType.PAREN_CLOSE) {
            String key = c.parseIdentifier();
            TokenStreamCursor.once(seen, key, c);
            c.expect(TokenType.EQUAL);
            switch (key) {
                case "lakeFrom" -> from = SectionParse.stringValue(c);
                case "lakeThru" -> thru = SectionParse.stringValue(c);
                case "disableBusinessTimelineValidation" -> unchecked = SectionParse.booleanValue(c);
                case "infinityDate" -> {
                    int at = c.pos();
                    c.advance();
                    infinity = com.legend.parser.SpecParser.parse(c.tokens().slice(at, c.pos()), c.dialect());
                }
                case "lakeThruInfinityCutoff" -> cutoff = SectionParse.stringValue(c);
                default -> throw c.error("unknown TemporalPassThrough field '" + key + "' (lakeFrom, lakeThru,"
                        + " disableBusinessTimelineValidation, infinityDate, lakeThruInfinityCutoff)");
            }
            if (c.peek() != TokenType.PAREN_CLOSE) {
                c.expect(TokenType.COMMA);
            }
        }
        c.expect(TokenType.PAREN_CLOSE);
        if (from == null || thru == null) {
            throw c.error("a temporalPassThrough names the columns that hold a row's two dates (lakeFrom='...',"
                    + " lakeThru='...')");
        }
        return new Protocol.PIngestPassThrough(from, thru, unchecked, infinity, cutoff);
    }

    private static String parseWriteMode(TokenStreamCursor c) {
        String word = c.parseIdentifier();
        if (word.equals("LatestByKey")) {
            throw c.error(com.legend.protocol.IngestWords.RETIRED_LATEST_BY_KEY);
        }
        String wire = com.legend.protocol.IngestWords.writeModeWire(word);
        if (wire == null) {
            throw c.error("unknown write mode '" + word + "' (AppendOnly, BatchMilestoned, BatchMilestonedBusinessTemporal)");
        }
        return wire;
    }

    /** {@code NAME( col: Type, ... ) key=value ... ;} or {@code NAME( |<lambda> ) key=value ... ;}. */
    private static Protocol.PIngestDataset parseDataset(TokenStreamCursor c) {
        int start = c.pos();
        String name = c.parseIdentifier();
        if (c.peek() != TokenType.PAREN_OPEN) {
            throw c.error("expected '(' after the dataset name '" + name + "'");
        }
        Protocol.PIngestSource source;
        if (c.peek(1) == TokenType.PIPE) {
            c.advance();                                // '('
            int from = c.pos();
            int depth = 0;
            while (!(c.peek() == TokenType.PAREN_CLOSE && depth == 0)) {
                if (c.atEnd()) {
                    throw c.error("the dataset '" + name + "''s function is not closed");
                }
                switch (c.peek()) {
                    case PAREN_OPEN, BRACE_OPEN, BRACKET_OPEN -> depth++;
                    case PAREN_CLOSE, BRACE_CLOSE, BRACKET_CLOSE -> depth--;
                    default -> { }
                }
                c.advance();
            }
            var spec = com.legend.parser.SpecParser.parse(c.tokens().slice(from, c.pos()), c.dialect());
            if (!(spec instanceof com.legend.protocol.spec.LambdaFunction lambda)) {
                throw c.error("the dataset '" + name + "''s source is a lambda, |<expression>");
            }
            c.expect(TokenType.PAREN_CLOSE);
            source = new Protocol.PIngestFunction(lambda);
        } else {
            com.legend.protocol.TypeExpression t = c.parseType();
            if (!(t instanceof com.legend.protocol.TypeExpression.RelationType rt) || rt.columns().isEmpty()) {
                throw c.error("the dataset '" + name + "' declares no column");
            }
            Set<String> cols = new HashSet<>();
            for (var col : rt.columns()) {
                if (!cols.add(col.name())) {
                    throw c.error("the dataset '" + name + "' declares the column '" + col.name() + "' twice");
                }
            }
            source = new Protocol.PIngestColumns(rt.columns());
        }
        List<String> pk = List.of();
        String writeMode = null;
        Protocol.PIngestBusinessTime time = null;
        Protocol.PIngestRetention retention = null;
        String privacy = null;
        List<String> ingestPartitions = List.of();
        List<String> storagePartitions = List.of();
        List<String> storageClusters = List.of();
        List<Protocol.PIngestPreprocessor> preprocessors = List.of();
        Set<String> seen = new HashSet<>();
        while (c.peek() != TokenType.SEMI_COLON) {
            String key = c.parseIdentifier();
            TokenStreamCursor.once(seen, key, c);
            c.expect(TokenType.EQUAL);
            switch (key) {
                case "pk" -> pk = columnList(c);
                case "writeMode" -> writeMode = parseWriteMode(c);
                case "businessTemporalField", "temporalPassThrough", "coalesceTimelineMode" ->
                    time = businessTime(time, key, c);
                case "retention" -> retention = parseRetention(c);
                case "privacyClassification" -> privacy = c.parseIdentifier();
                case "ingestPartitionColumns" -> ingestPartitions = columnList(c);
                case "storageLayoutPartitionColumns" -> storagePartitions = columnList(c);
                case "storageLayoutClusterColumns" -> storageClusters = columnList(c);
                case "preprocessors" -> preprocessors = parsePreprocessors(c);
                default -> throw c.error("unknown dataset field '" + key + "' (pk, writeMode, businessTemporalField,"
                        + " temporalPassThrough, coalesceTimelineMode, retention,"
                        + " privacyClassification, ingestPartitionColumns, storageLayoutPartitionColumns,"
                        + " storageLayoutClusterColumns, preprocessors)");
            }
        }
        c.expect(TokenType.SEMI_COLON);
        if (time != null && (time.passThrough() != null || time.coalesceTimelineMode() != null)
                && !com.legend.protocol.IngestWords.BUSINESS_TEMPORAL.equals(writeMode)) {
            throw c.error("the dataset '" + name + "' says how the dates its rows hold for are kept"
                    + " (temporalPassThrough, coalesceTimelineMode), which is said beside its own"
                    + " writeMode=BatchMilestonedBusinessTemporal");
        }
        return new Protocol.PIngestDataset(name, pk, source, writeMode, time, retention, privacy, ingestPartitions,
                storagePartitions, storageClusters, preprocessors, c.spanOf(start, c.pos() - 1));
    }

    /** {@code [ OverwriteOnSnapshot, TakeMaxVersionFieldRecord(versionField='V', requireIncreasingVersion=true) ]}. */
    private static List<Protocol.PIngestPreprocessor> parsePreprocessors(TokenStreamCursor c) {
        List<Protocol.PIngestPreprocessor> out = new ArrayList<>();
        c.expect(TokenType.BRACKET_OPEN);
        while (c.peek() != TokenType.BRACKET_CLOSE) {
            String word = c.parseIdentifier();
            out.add(switch (word) {
                case com.legend.protocol.IngestWords.OVERWRITE_ON_SNAPSHOT -> new Protocol.PIngestOverwriteOnSnapshot();
                case com.legend.protocol.IngestWords.FILTER_OUT_EXACT_DUPLICATE_RECORDS ->
                        new Protocol.PIngestFilterOutExactDuplicateRecords();
                case com.legend.protocol.IngestWords.TAKE_MAX_VERSION_FIELD_RECORD -> parseTakeMaxVersion(c);
                case com.legend.protocol.IngestWords.TRIM_LEADING_WHITESPACE -> new Protocol.PIngestTrimLeadingWhitespace();
                case com.legend.protocol.IngestWords.TRIM_TRAILING_WHITESPACE -> new Protocol.PIngestTrimTrailingWhitespace();
                case com.legend.protocol.IngestWords.PREPROCESSOR_UNREAD ->
                        throw c.error("the preprocessor " + word + ": lite does not read it yet");
                default -> throw c.error("unknown preprocessor '" + word + "' (" + String.join(", ",
                        com.legend.protocol.IngestWords.PREPROCESSORS) + ")");
            });
            if (c.peek() != TokenType.BRACKET_CLOSE) {
                c.expect(TokenType.COMMA);
            }
        }
        c.expect(TokenType.BRACKET_CLOSE);
        return List.copyOf(out);
    }

    /** What follows {@code TakeMaxVersionFieldRecord}: nothing, or {@code (versionField='V', requireIncreasingVersion=true)}. */
    private static Protocol.PIngestTakeMaxVersionFieldRecord parseTakeMaxVersion(TokenStreamCursor c) {
        String field = null;
        boolean increasing = false;
        if (c.peek() == TokenType.PAREN_OPEN) {
            Set<String> seen = new HashSet<>();
            c.expect(TokenType.PAREN_OPEN);
            while (c.peek() != TokenType.PAREN_CLOSE) {
                String key = c.parseIdentifier();
                TokenStreamCursor.once(seen, key, c);
                c.expect(TokenType.EQUAL);
                switch (key) {
                    case "versionField" -> field = SectionParse.stringValue(c);
                    case "requireIncreasingVersion" -> increasing = SectionParse.booleanValue(c);
                    default -> throw c.error("unknown " + com.legend.protocol.IngestWords.TAKE_MAX_VERSION_FIELD_RECORD
                            + " field '" + key + "' (versionField, requireIncreasingVersion)");
                }
                if (c.peek() != TokenType.PAREN_CLOSE) {
                    c.expect(TokenType.COMMA);
                }
            }
            c.expect(TokenType.PAREN_CLOSE);
        }
        return new Protocol.PIngestTakeMaxVersionFieldRecord(field, increasing);
    }

    /** {@code [ a, b ]}. */
    private static List<String> columnList(TokenStreamCursor c) {
        c.expect(TokenType.BRACKET_OPEN);
        List<String> out = new ArrayList<>();
        while (c.peek() != TokenType.BRACKET_CLOSE) {
            out.add(c.parseIdentifier());
            if (c.peek() != TokenType.BRACKET_CLOSE) {
                c.expect(TokenType.COMMA);
            }
        }
        c.expect(TokenType.BRACKET_CLOSE);
        return List.copyOf(out);
    }

    /** {@code Last('PT8H')} or {@code LastRows(200000)}. */
    private static Protocol.PIngestRetention parseRetention(TokenStreamCursor c) {
        String kind = c.parseIdentifier();
        c.expect(TokenType.PAREN_OPEN);
        Protocol.PIngestRetention r = switch (kind) {
            case "Last" -> new Protocol.PIngestLast(duration(c, "a retention"));
            case "LastRows" -> {
                long rows = c.consumeLong();
                if (rows <= 0) {
                    throw c.error("a retention keeps at least one row, not " + rows);
                }
                yield new Protocol.PIngestLastRows(rows);
            }
            default -> throw c.error("unknown retention '" + kind + "' (Last, LastRows)");
        };
        c.expect(TokenType.PAREN_CLOSE);
        return r;
    }

    private static String duration(TokenStreamCursor c, String what) {
        String d = SectionParse.stringValue(c);
        if (!com.legend.protocol.IngestWords.isDuration(d)) {
            throw c.error(what + " is an ISO 8601 duration (PT15M, PT8H, P1D), not '" + d + "'");
        }
        return d;
    }
}
