// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.DateFmt;
import com.legend.sql.NameQuoting;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Snowflake's {@link BatchLanding}: each file is sent to a stage of the session's own, and one {@code COPY} reads it from
 *  there, checks each of its values and writes it. A {@code COPY} takes only some functions, and no query but over its
 *  file: what a value's checks are written with. */
class SnowflakeBatchLanding extends LandingInOneText {

    private static final String DIGITS = "\"lite_digits\"";

    private static final String MAKE_DIGITS = "CREATE OR REPLACE TEMPORARY FUNCTION " + DIGITS + "(X DOUBLE) RETURNS VARCHAR"
            + " LANGUAGE JAVASCRIPT STRICT IMMUTABLE AS $$ " + DIGITS_IN_JAVASCRIPT + " $$; ";

    SnowflakeBatchLanding() {
        super(new Snowflake() {
            /** A batch's number is a variable of its text ({@link LandingInOneText#NUMBER}). */
            @Override
            protected SqlWriter placeholder(SqlWriter writer, SqlExpr.PlanParam p) {
                return writer.append(":" + p.name());
            }
        });
    }

    @Override
    public String defaultSchema() {
        return SCHEMA;
    }

    /** The schema of a table whose name says none. */
    static final String SCHEMA = "PUBLIC";

    @Override
    public boolean readsIntoATable() {
        return true;
    }

    @Override
    public boolean countsBefore() {
        return false;
    }

    @Override
    public boolean changesATableAtOnce() {
        return false;
    }

    @Override
    public boolean keepsBusinessDates() {
        return true;
    }

    @Override
    public boolean landsViews() {
        return true;
    }

    /** {@inheritDoc} None: its text names the batch's number as no column can be named. */
    @Override
    public boolean namesItsOwn(String column) {
        return false;
    }

    /** {@inheritDoc} It refuses a name of more characters. */
    @Override
    public int longestName() {
        return 255;
    }

    @Override
    public int mostHeaderLines() {
        return Integer.MAX_VALUE;
    }

    @Override
    public @Nullable String noParquet() {
        return null;
    }

    @Override
    public boolean takesAway() {
        return true;
    }

    @Override
    public boolean readsJson() {
        return true;
    }

    @Override
    public boolean cleansADelivery() {
        return true;
    }

    @Override
    public boolean readsByName() {
        return true;
    }

    @Override
    String whitespace() {
        return "' \\t\\n\\r'";
    }

    /** The session's name for a Parquet file's format, where a format is asked for by a name. */
    private static final String PARQUET_NAMED = "\"lite_parquet\"";

    /** How a Parquet file is read: a time by what its file says it is, not as the number it is kept as; bytes its file
     *  does not say are a text as bytes, never taken for one; and by the reader its ingest names, where it names one. */
    private static String parquet(Delivered.Parquet file) {
        return "TYPE = PARQUET USE_LOGICAL_TYPE = TRUE BINARY_AS_TEXT = FALSE" + (file.vectorized() == null ? ""
                : " USE_VECTORIZED_SCANNER = " + (file.vectorized() ? "TRUE" : "FALSE"));
    }

    /** The stage each table has of its own, by the name of its table and of that one's schema. */
    private static final String STAGE_OF_A_TABLE = "@((\"[^\"]*\"|[^\"./]+)\\.)*%.*";

    /** {@inheritDoc} A path on a stage, which somebody with the rights made once and granted, or an address of S3's, of
     *  which the session reads a public one alone; and a file's, no folder's. */
    @Override
    public @Nullable String notRead(String address) {
        String named = "a file is named by its path on a stage (@LANDING/2026-12-22/fills.csv) or by a public address of S3's"
                + " (s3://bucket/2026-12-22/fills.csv)";
        return address.matches(STAGE_OF_A_TABLE) ? "a table's own stage is read into that table alone: " + named
                : address.matches("(@|s3://)[^/]+/(.*/)?[^/]+") ? null : named;
    }

    /** {@inheritDoc} A table that is there describes itself, and a schema that is there is entered: the session is in it after
     *  this. */
    @Override
    public String whereMissing(SqlDdl what) {
        if (what instanceof SqlDdl.CreateSchema s) {
            String name = dialect.storedName(s.schema(), s.quoted());
            return unless("USE SCHEMA " + name, "CREATE SCHEMA IF NOT EXISTS " + name + "; USE SCHEMA " + name + "; ");
        }
        return laid((SqlDdl.CreateTable) what, "");
    }

    /** The statement that describes {@code table}, one a load keeps: it fails where the table is not there. */
    String describes(SqlDdl.CreateTable table) {
        return described(table);
    }

    /** {@code table}, one a load keeps, described, or, where it is missing, {@code otherwise} done. */
    String described(SqlDdl.CreateTable table, String otherwise) {
        return unless(describes(table), undescribed(table, otherwise));
    }

    /** What is done where {@code table} could not be described: {@code otherwise}, which is for one that is missing. */
    String undescribed(SqlDdl.CreateTable table, String otherwise) {
        return otherwise;
    }

    /** The statement that makes {@code table}, one a load keeps, laid as {@code sorted} says, a clause of its making. */
    String making(SqlDdl.CreateTable table, String sorted) {
        return statement(dialect.render(table)) + sorted + "; ";
    }

    /** The statement that adds {@code columns} to {@code table}, but for any that it has. */
    String adding(SqlDdl.CreateTable table, List<SqlDdl.Column> columns) {
        return adding("ALTER TABLE ", dialect, table, columns);
    }

    /** {@link #adding}, as {@code alters} begins it and {@code types} writes a column's type. */
    final String adding(String alters, AnsiSqlRenderer types, SqlDdl.CreateTable table, List<SqlDdl.Column> columns) {
        return alters + named(table) + " ADD COLUMN " + columns.stream().map(c -> "IF NOT EXISTS " + dialect.ddlIdentifier(
                c.name(), c.declaredQuoted()) + " " + types.ddlType(c.type())).collect(Collectors.joining(", ")) + "; ";
    }

    private String described(SqlDdl.CreateTable table) {
        return "DESC TABLE " + named(table);
    }

    /** {@code making}, where {@code there} fails: it asks for what is made, which is not there yet. */
    private static String unless(String there, String making) {
        return "BEGIN " + there + "; EXCEPTION WHEN OTHER THEN " + making + "END; ";
    }

    /** Lite's own folder in the storage that each user has and nobody else reads. */
    private static final String OWN_FOLDER = "legend-lite";

    /** The most bytes that one value may have. A request with one more is not refused: it runs until its time is up. */
    private static final long LONGEST_TEXT = 134_217_728;

    /** The fewest that a value is written as a file with: of fewer it says that it wrote them, and there is no file. */
    private static final int SHORTEST_TEXT = 2;

    @Override
    public @Nullable String notPut(long size) {
        return size > LONGEST_TEXT ? "has " + size + " bytes, and Snowflake takes " + LONGEST_TEXT + " (128 MB) at most as a text"
                : size < SHORTEST_TEXT ? "has " + size + (size == 1 ? " byte" : " bytes") + ", and Snowflake writes no file of"
                        + " a text of fewer than " + SHORTEST_TEXT : null;
    }

    /** {@inheritDoc} Written with nothing put before it, in it or after it; and called nearly as its person calls it, since
     *  the server's own refusals name it. */
    @Override
    public Put put(String folder, String named) {
        String its = "@~/" + OWN_FOLDER + "/" + folder + "/";
        String at = its + named.substring(named.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9 ._()-]", "_");
        return new Put(new HostOperation.Location.Url(at), "COPY INTO " + literal(at) + " FROM (SELECT ?)"
                + " FILE_FORMAT = (TYPE = CSV COMPRESSION = NONE FIELD_DELIMITER = NONE RECORD_DELIMITER = NONE ESCAPE = NONE"
                + " ESCAPE_UNENCLOSED_FIELD = NONE FIELD_OPTIONALLY_ENCLOSED_BY = NONE NULL_IF = () EMPTY_FIELD_AS_NULL ="
                + " FALSE) SINGLE = TRUE OVERWRITE = TRUE MAX_FILE_SIZE = 1073741824", "REMOVE " + literal(its));
    }

    /** What earlier loads left in lite's own folder, taken away once it is a day old: a page that is closed as it sends a
     *  file takes nothing away. What else its user keeps in that storage is not listed. */
    private String cleared() {
        return "BEGIN LIST " + literal("@~/" + OWN_FOLDER + "/") + "; LET old CURSOR FOR SELECT \"name\" AS name FROM TABLE("
                + "RESULT_SCAN(LAST_QUERY_ID())) WHERE TO_TIMESTAMP_TZ(\"last_modified\", 'DY, DD MON YYYY HH24:MI:SS TZD') <"
                + " DATEADD(DAY, -1, CURRENT_TIMESTAMP()); FOR f IN old DO LET away VARCHAR := " + literal("REMOVE '@~/")
                + " || REPLACE(f.name, " + literal("'") + ", " + literal("\\'") + ") || " + literal("'")
                + "; EXECUTE IMMEDIATE :away; END FOR; EXCEPTION WHEN OTHER THEN NULL; END";
    }

    @Override
    public List<RenderedStatement> enters(@Nullable Needed in, List<Sent> files) {
        String made = files.stream().map(Sent::file).filter(Delivered.Parquet.class::isInstance).findFirst().map(f ->
                "CREATE OR REPLACE TEMPORARY FILE FORMAT " + PARQUET_NAMED + " " + parquet((Delivered.Parquet) f) + "; ")
                .orElse("") + files.stream().filter(f -> f.file() instanceof Delivered.Json).findFirst().map(f ->
                        "CREATE OR REPLACE TEMPORARY FILE FORMAT " + LINES_NAMED + " TYPE = CSV" + compressed(f) + " FIELD_DELIMITER = NONE"
                                + " EMPTY_FIELD_AS_NULL = FALSE NULL_IF = () SKIP_BLANK_LINES = FALSE; ").orElse("")
                + files.stream().map(this::made).distinct().collect(Collectors.joining());
        RenderedStatement enters = dialect.collectingRaises(() -> new RenderedStatement("BEGIN " + (in == null ? usesTheDefault()
                : unless(uses(in.what().table()), "SELECT " + undeployed(in) + "; ")) + made + "END", List.of()));
        return files.stream().anyMatch(f -> f.at() != null && f.at().url().startsWith("@~/" + OWN_FOLDER + "/"))
                ? List.of(new RenderedStatement(cleared(), List.of()), enters) : List.of(enters);
    }

    private String usesTheDefault() {
        return "USE SCHEMA " + dialect.storedName(defaultSchema(), true) + "; ";
    }

    private String uses(SqlDdl.CreateTable table) {
        return "USE SCHEMA " + dialect.storedName(Objects.requireNonNull(table.schema()), table.quoting().schema());
    }

    private String where(List<Deployed> tables) {
        return tables.stream().anyMatch(t -> t.table().schema() == null) ? usesTheDefault() : "";
    }

    @Override
    public List<RenderedStatement> asking(List<Deployed> tables) {
        return List.of(dialect.collectingRaises(() -> new RenderedStatement("BEGIN " + where(tables) + tables.stream().filter(
                Deployed.Rows.class::isInstance).map(Deployed.Rows.class::cast).map(r -> described(r.table(), asDescribed(r.table()))
                        + asDeclared(r, null)).collect(Collectors.joining()) + "END", List.of())));
    }

    /** {@inheritDoc} A table whose name says no schema is made where the session is. */
    @Override
    public List<RenderedStatement> making(List<SqlDdl.CreateSchema> schemas, List<Deployed> tables) {
        return List.of(dialect.collectingRaises(() -> new RenderedStatement("BEGIN " + schemas.stream().map(
                this::whereMissing).collect(Collectors.joining()) + where(tables) + tables.stream().map(t -> switch (t) {
                    case Deployed.Rows r when !r.grows().isEmpty() -> grown(r);
                    case Deployed.Rows r -> laid(r.table(), clustered(r.sorted()));
                    case Deployed.Own o -> laid(o.table(), "");
                    case Deployed.Turns turns -> unless(described(turns.table()), made(statement(dialect.render(turns.table()))
                            + " AS SELECT 0"));
                }).collect(Collectors.joining()) + "END", List.of())));
    }

    /** {@inheritDoc} A block answers one row. */
    @Override
    public boolean answersAMaking() {
        return true;
    }

    private String laid(SqlDdl.CreateTable table, String sorted) {
        return described(table, making(table, sorted));
    }

    /** {@code rows}' table made where it is missing, and else given each column that it lacks: its description is read a row at
     *  a time, since a query of it costs more than the description. */
    private String grown(Deployed.Rows rows) {
        SqlDdl.CreateTable table = rows.table();
        List<SqlDdl.Column> grows = rows.grows();
        return "BEGIN LET ask VARCHAR := " + literal(describes(table)) + "; LET found RESULTSET; LET lacks INTEGER := "
                + grows.size() + "; " + unless("found := (EXECUTE IMMEDIATE :ask)", undescribed(table, making(table, clustered(
                        rows.sorted())) + "lacks := 0; ")) + "IF (lacks > 0) THEN LET held CURSOR FOR found; FOR c IN held DO IF"
                + " (ARRAY_CONTAINS(c.\"name\"::VARIANT, [" + grows.stream().map(c -> literal(held(c))).collect(Collectors.joining(
                        ", ")) + "])) THEN lacks := lacks - 1; END IF; END FOR; IF (lacks > 0) THEN " + adding(table, grows)
                + "END IF; END IF; END; ";
    }

    private String clustered(List<Part> sorted) {
        return sorted.isEmpty() ? "" : " CLUSTER BY (" + sorted.stream().map(p -> {
            String column = dialect.ddlIdentifier(p.column().name(), p.column().declaredQuoted());
            return p.day() ? "CAST(" + column + " AS DATE)" : column;
        }).collect(Collectors.joining(", ")) + ")";
    }

    /** The statement whose rows are what describing {@code table} would answer, were it there as its model declares it. */
    private String asDescribed(SqlDdl.CreateTable table) {
        return "SELECT column1 AS \"name\", column2 AS \"type\", column3 AS \"primary key\" FROM VALUES " + table.columns().stream()
                .map(c -> "(" + literal(held(c)) + ", " + literal(described(c.type())) + ", '" + (c.primaryKey() ? "Y" : "N")
                        + "')").collect(Collectors.joining(", ")) + "; ";
    }

    /** {@code rows}' table, just described, asked for its model's columns. */
    private String asDeclared(Deployed.Rows rows, @Nullable String deployment) {
        SqlDdl.CreateTable table = rows.table();
        return asDeclared(rows, new SqlDdl.CreateTable(null, table.table(), NameQuoting.BARE, table.columns(), true), deployment)
                .sql() + "; ";
    }

    /** {@code needed}'s table described, the batch refused where it is not there or has another's columns. */
    private String there(Needed needed) {
        SqlDdl.CreateTable table = needed.what().table();
        String refused = "SELECT " + undeployed(needed) + "; ";
        return switch (needed.what()) {
            case Deployed.Rows r -> described(table, refused) + asDeclared(r, needed.deployment());
            case Deployed.Own o -> described(table, refused);
            case Deployed.Turns t -> unless(described(table), refused);
        };
    }

    /** What the session makes for {@code sent}, by its name there: the stage its bytes are sent to; or, for a file that is
     *  read where it is, a stage over its folder where its address names none, and the format its header is asked in, which
     *  a question of a stage takes by a name alone. */
    private String made(Sent sent) {
        HostOperation.Location.Url at = sent.at();
        if (at == null) {
            return "CREATE TEMPORARY STAGE " + stage(sent) + " FILE_FORMAT = (" + format(sent, 0) + "); ";
        }
        return (onAStage(at) ? "" : "CREATE TEMPORARY STAGE " + stage(sent) + " URL = " + literal(at.url().substring(0,
                nameAt(at))) + "; ") + (!(sent.file() instanceof Delivered.Parquet) ? "CREATE TEMPORARY FILE FORMAT " + stage(sent) + " " + format(sent, 0) + "; " : "");
    }

    private static boolean onAStage(HostOperation.Location.Url at) {
        return at.url().startsWith("@");
    }

    /** Where the file's own name begins in its address. */
    private static int nameAt(HostOperation.Location.Url at) {
        return at.url().lastIndexOf('/') + 1;
    }

    /** {@inheritDoc} A file that is read where it is lies in a stage's folder. */
    @Override
    public String place(Sent file) {
        HostOperation.Location.Url at = file.at();
        return at == null ? "@" + stage(file) + (file.place() == null ? "" : "/" + file.place()) : onAStage(at) ? at.url().substring(0, nameAt(at)) : "@" + stage(file) + "/";
    }

    private String stage(Sent file) {
        // a dataset's files are sent to one, each to a folder of its own; one that is read where it is has its own
        return dialect.storedName(file.as() + (file.place() == null || file.at() == null ? "" : "_" + file.place()), false);
    }

    /** Where every read of {@code sent} finds it, and no other whose folder's name begins as its own does. */
    private String folder(Sent sent) {
        return place(sent) + (sent.at() == null && sent.place() != null ? "/" : "");
    }

    /** The name in its {@link #place} of a file that is read where it is. A path is to the database the start of a name, so
     *  that {@code trades.csv} is {@code trades.csv_old} too: every read of the file says which it is, by this or by its
     *  checksum. */
    private static String name(HostOperation.Location.Url at) {
        return at.url().substring(nameAt(at));
    }

    /** What lite sends is sent in parts of its own, each deflated; what another sent for it, as the bytes it has read. */
    private static String compressed(Sent sent) {
        return " COMPRESSION = " + (sent.at() == null ? "DEFLATE" : sent.own() ? "NONE" : "AUTO");
    }

    /** How many lines of {@code sent} its reader leaves out: it counts a file's lines, whatever quotes they end in. */
    private static long top(Sent sent) {
        return sent.file() instanceof Delivered.Csv csv ? headerLines(csv, csv.names(sent.columns())) : 0;
    }

    /** How the file is written, its first {@code header} lines left out: an empty cell is an empty text, so that a value
     *  its line does not have is told from it, as NULL. */
    private String format(Sent sent, long header) {
        String compressed = compressed(sent);
        if (sent.file() instanceof Delivered.Parquet parquet) {
            return parquet(parquet);
        }
        if (sent.file() instanceof Delivered.Json) {
            return "TYPE = JSON" + compressed;
        }
        Layout layout = ((Delivered.Csv) sent.file()).layout();
        return "TYPE = CSV" + compressed + " FIELD_DELIMITER = " + literal(String.valueOf(layout.delimiter()))
                + " FIELD_OPTIONALLY_ENCLOSED_BY = " + (layout.quote() == null ? "NONE" : literal(String.valueOf(
                        layout.quote()))) + (layout.escape() == null ? "" : " ESCAPE = " + literal(String.valueOf(
                                layout.escape()))) + " ESCAPE_UNENCLOSED_FIELD = NONE"
                + " EMPTY_FIELD_AS_NULL = FALSE NULL_IF = () SKIP_BLANK_LINES = FALSE SKIP_HEADER = " + header;
    }

    /** {@inheritDoc} Whatever in it fails, its one handler undoes the transaction and lets the refusal through: what its
     *  other lanes were doing is ended and undone with it. */
    @Override
    public RenderedStatement whole(Batch batch) {
        List<Sent> found = Lane.all(batch.before()).stream().filter(Act.Found.class::isInstance).map(f -> ((Act.Found) f).sent())
                .toList();
        String gone = found.stream().filter(Sent::own).map(this::gone).collect(Collectors.joining());
        // the names that a lane's text cannot read, being a text of its own, and the type of each
        Map<String, String> names = new LinkedHashMap<>();
        names.put("n", "INTEGER");
        batch.held().forEach(h -> names.put(h.as().name(), h.as().type() instanceof TypeFact.Typed t
                && t.type() == SqlType.Scalar.TIMESTAMP ? "TIMESTAMP_NTZ" : "INTEGER"));
        found.forEach(s -> names.put(s.checksum().name(), "VARCHAR"));
        return dialect.collectingRaises(() -> {
            String before = lanes("before", batch.before(), names);
            String after = "BEGIN TRANSACTION; "
                    + dialect.render(batch.turn()) + " " + batch.held().stream().map(this::held).collect(Collectors.joining())
                    + "n := (" + dialect.renderInline(batch.number()) + "); "
                    + lanes("asked", batch.asked(), names)
                    + "IF (n IS NOT NULL) THEN " + lanes("landed", batch.landed(), names) + batch.recorded().stream().map(r ->
                            dialect.render(r) + " ").collect(Collectors.joining()) + "COMMIT; ELSE ROLLBACK; END IF; " + gone
                    + "answer := (" + dialect.renderInline(batch.answer()) + "); RETURN TABLE(answer);"
                    + " EXCEPTION WHEN OTHER THEN ROLLBACK; " + gone + "RAISE; END";
            return new RenderedStatement("DECLARE " + names.entrySet().stream().map(n -> n.getKey() + " " + n.getValue() + "; ")
                    .collect(Collectors.joining()) + "answer RESULTSET; BEGIN " + ((before + after).contains(DIGITS) ? MAKE_DIGITS : "")
                    + before + after, List.of());
        });
    }

    /** The most lanes at once: an ordinary warehouse has as many statements wait beyond these. */
    private static final int AT_ONCE = 8;

    /** {@code lanes}, each a block of its own that the server runs beside the others. They are waited for in their order,
     *  so that of two that are refused the first is told, whichever failed sooner. One alone needs no block, and what finds
     *  a file holds its checksum in a name of the batch's. */
    private String lanes(String named, List<Lane> lanes, Map<String, String> names) {
        if (lanes.size() == 1) {
            return acts(lanes.getFirst().acts());
        }
        StringBuilder all = new StringBuilder();
        int ended = 0;
        for (int i = 0; i < lanes.size(); i++) {
            Lane lane = lanes.get(i);
            int until = Math.max(ended, finds(lane) ? i : Math.max(lane.after(), i + 1 - AT_ONCE));
            all.append(awaited(named, lanes, ended, until));
            ended = until;
            String text = acts(lane.acts());
            if (finds(lane)) {
                all.append(text);
                continue;
            }
            String its = named + i;
            String passed = names.entrySet().stream().filter(n -> Pattern.compile(":" + Pattern.quote(n.getKey()) + "\\b").matcher(
                    text).find()).map(n -> passed(n.getKey(), n.getValue())).collect(Collectors.joining());
            all.append("LET ").append(its).append("_text VARCHAR := ").append(passed.isEmpty() ? "" : "'DECLARE ' || " + passed)
                    .append(literal("BEGIN " + text + "END")).append("; LET ")
                    .append(its).append(" RESULTSET := ASYNC (EXECUTE IMMEDIATE :").append(its).append("_text); ");
        }
        return all.append(awaited(named, lanes, ended, lanes.size())).toString();
    }

    private static boolean finds(Lane lane) {
        return lane.acts().stream().anyMatch(Act.Found.class::isInstance);
    }

    private static String awaited(String named, List<Lane> lanes, int from, int to) {
        return IntStream.range(from, to).filter(i -> !finds(lanes.get(i))).mapToObj(i -> "AWAIT " + named + i + "; ").collect(
                Collectors.joining());
    }

    /** What declares {@code name} in a lane's text with the value that it has as the lane begins. */
    private String passed(String name, String type) {
        String value = type.equals("TIMESTAMP_NTZ") ? "TO_VARCHAR(:" + name + ", 'YYYY-MM-DD HH24:MI:SS.FF9')"
                : "TO_VARCHAR(:" + name + ")";
        String quote = literal("'");
        return literal(name + " " + type + " DEFAULT ") + " || COALESCE(" + (type.equals("INTEGER") ? value
                : quote + " || " + value + " || " + quote) + ", 'NULL') || '; ' || ";
    }

    /** {@code sent} taken away: it, and no other whose name begins as its own does. Where the session may not delete there
     *  it stays, and what was landed stands. */
    private String gone(Sent sent) {
        String name = name(Objects.requireNonNull(sent.at()));
        return "BEGIN REMOVE " + literal(place(sent) + name) + " PATTERN = " + literal(".*" + name.replaceAll("[^A-Za-z0-9_-]",
                ".")) + "; EXCEPTION WHEN OTHER THEN NULL; END; ";
    }

    private String held(Act.Held h) {
        String reads = h.as().name() + " := (" + dialect.renderInline(h.read()) + "); ";
        return h.where() == null ? reads : "IF (" + h.where().name() + " = 1) THEN " + reads + "ELSE " + h.as().name()
                + " := 0; END IF; ";
    }

    /** {@code making} a table, where another deploy may be making it too: that one's is as good, and the server
     *  tells of it by an error (90015, "already exists, statement succeeded"). */
    static String made(String making) {
        return "BEGIN " + making + "; EXCEPTION WHEN OTHER THEN IF (SQLCODE <> 90015) THEN RAISE; END IF; END; ";
    }

    private String acts(List<Act> acts) {
        return acts.stream().map(this::act).collect(Collectors.joining());
    }

    private String act(Act act) {
        return switch (act) {
            case Act.Zones z -> z.zones().stream().map(this::known).collect(Collectors.joining());
            case Act.Found f -> found(f.sent());
            case Act.Header h -> header(h.sent());
            case Act.Staged s -> staged(s);
            case Act.Together t -> together(t);
            case Act.Copied c -> copy(c.sent(), named(c.table()), c.sent().columns(), c.beside());
            case Act.There t -> there(t.needed());
            case Act.Own o -> dialect.render(o.table()) + " ";
            case Act.Changed c -> dialect.render(c.rows()) + " ";
            case Act.Asked a -> dialect.renderInline(a.query()) + "; ";
            case Act.Held h -> throw new IllegalStateException("what a batch holds is read as its turn begins");
            case Act.Waiting w -> waiting(w);
            case Act.Computed c -> computed(c);
        };
    }

    /** The table a view's rows wait in, with its digest's column, which is worked out as the rows are put there. */
    private String waiting(Act.Waiting w) {
        Digest compared = w.digest();
        return dialect.render(
                compared == null ? w.staged() : w.staged().with(new SqlDdl.Column(compared.column().name(), true,
                        compared.column().type(), false, false))) + " ";
    }

    /** {@inheritDoc} And one its column holds: every size of whole number is the same column there, which keeps one
     *  of any. */
    @Override
    String keeps(String kept, SqlDdl.Column c) {
        String same = super.keeps(kept, c);
        if (!(c.type() instanceof SqlDdl.ColumnType.Plain p)) {
            return same;
        }
        return switch (p.kind()) {
            case BIGINT -> same + inSize(kept, Long.MIN_VALUE, Long.MAX_VALUE);
            case INTEGER -> same + inSize(kept, Integer.MIN_VALUE, Integer.MAX_VALUE);
            case SMALLINT -> same + inSize(kept, Short.MIN_VALUE, Short.MAX_VALUE);
            case TINYINT -> same + inSize(kept, Byte.MIN_VALUE, Byte.MAX_VALUE);
            case VARCHAR, FLOAT, DOUBLE, REAL, BIT, DATE, TIMESTAMP, JSON, TIME, TIMESTAMP_NS, TIMESTAMP_FINEST, OTHER,
                    DISTINCT, ARRAY, OBJECT -> same;
        };
    }

    private static String inSize(String number, long least, long most) {
        return " AND (" + number + " IS NULL OR " + number + " BETWEEN " + least + " AND " + most + ")";
    }

    /** A view's rows, each column by its place in its function's statement. */
    private String computed(Act.Computed c) {
        List<String> into = new ArrayList<>(c.columns().stream().map(col -> dialect.ddlIdentifier(col.name(),
                col.declaredQuoted())).toList());
        String rows = "SELECT " + c.columns().stream().map(col -> keptAs(col, c.view()) + " AS " + name(col)).collect(
                Collectors.joining(", ")) + " FROM (" + dialect.renderInline(c.rows()) + ") AS f (" + c.columns().stream()
                        .map(this::name).collect(Collectors.joining(", ")) + ")";
        List<String> more = new ArrayList<>();
        Digest compared = c.digest();
        if (compared != null) {
            into.add(name(compared.column()));
            more.add(md5(compared.of()));
        }
        for (SqlSelect.Projection b : c.beside()) {
            into.add(dialect.ddlIdentifier(Objects.requireNonNull(b.outputName()), false));
            more.add(dialect.newWriter().expr(b.expr(), 0).text());
        }
        return "INSERT INTO " + named(c.into()) + " (" + String.join(", ", into) + ") " + (more.isEmpty() ? rows
                : "SELECT r.*, " + String.join(", ", more) + " FROM (" + rows + ") r") + "; ";
    }

    /** A statement's text as it is written, without its end. */
    static String statement(String text) {
        return text.substring(0, text.length() - 1);
    }

    /** It has no list to ask: a conversion by a zone it has not is refused. */
    private String known(String zone) {
        return "BEGIN SELECT CONVERT_TIMEZONE(" + literal(zone) + ", 'UTC', TIMESTAMP '2000-01-01 00:00:00'); EXCEPTION WHEN"
                + " OTHER THEN SELECT " + raise(RaiseKind.TIME_ZONE_NOT_KNOWN, zone) + "; END; ";
    }

    /** The types its reader finds a Parquet file's column of this kind to have, as a pattern. */
    private static String types(Held held) {
        return switch (held) {
            case WHOLE -> "NUMBER\\([0-9]+, 0\\)";
            case FLOATING -> "REAL";
            case DECIMAL -> "NUMBER\\([0-9]+, [0-9]+\\)";
            case TRUTH -> "BOOLEAN";
            case DAY -> "DATE";
            case TIME -> "TIMESTAMP_(NTZ|LTZ|TZ)";
            case TEXT -> "TEXT";
        };
    }

    /** The files at {@code sent}'s address listed: it, and any other whose name begins as its own does. */
    private String listed(Sent sent) {
        return "LIST " + literal(place(sent) + name(Objects.requireNonNull(sent.at()))) + "; ";
    }

    /** The checksum of the one file at {@code sent}'s address, of those {@link #listed} just before: where it is there, its
     *  name is the shortest of them, and has nothing before it where it lies at the root of the user's own stage. */
    private String itsChecksum(Sent sent) {
        String name = name(Objects.requireNonNull(sent.at()));
        return "(SELECT \"md5\" FROM TABLE(RESULT_SCAN(:SQLID)) WHERE \"name\" = " + literal(name)
                + " OR ENDSWITH(\"name\", " + literal("/" + name) + ") ORDER BY LENGTH(\"name\") LIMIT 1)";
    }

    private String found(Sent sent) {
        String held = sent.checksum().name();
        return listed(sent) + held + " := " + itsChecksum(sent) + "; SELECT CASE WHEN :" + held + " IS NULL THEN "
                + raise(RaiseKind.FILE_NOT_THERE, sent.file().name()) + " END; ";
    }

    /** {@code sent}, its rows read, refused where another file is at its address by now, which may have no rows. */
    private String stillFound(Sent sent) {
        return listed(sent) + "SELECT CASE WHEN " + itsChecksum(sent) + " IS DISTINCT FROM :" + sent.checksum().name()
                + " THEN " + raise(RaiseKind.FILE_REPLACED, sent.file().name()) + " END; ";
    }

    /** A CSV file's first line is its columns' names in their order: one sent in parts has its header in each. A
     *  Parquet file has its dataset's columns by their names, in any order, each of what its column holds. */
    private String header(Sent sent) {
        HostOperation.Location.Url at = sent.at();
        if (sent.file() instanceof Delivered.Json json) {
            return members(json, sent.columns(), "1", at == null ? place(sent) : located(sent));
        }
        if (sent.file() instanceof Delivered.Parquet parquet) {
            // of a file that is cut short, or is none, it answers no column at all
            StringBuilder check = new StringBuilder("SELECT CASE WHEN COUNT(*) = 0 THEN ").append(raise(RaiseKind.FILE_NOT_WHOLE,
                    sent.file().name()));
            for (SqlDdl.Column c : sent.columns()) {
                Held held = Held.of(c);
                String has = "COUNT(CASE WHEN COLUMN_NAME = " + literal(c.name()) + " THEN 1 END) = 0";
                String lacks = lacks(parquet, c);
                if (lacks != null) {
                    check.append(" WHEN ").append(has).append(" THEN ").append(lacks);
                }
                check.append(" WHEN NOT ").append(has).append(" AND COUNT(CASE WHEN COLUMN_NAME = ").append(literal(c.name())).append(" AND REGEXP_LIKE(TYPE, ")
                        .append(literal(types(held))).append(") THEN 1 END) = 0 THEN ")
                        .append(raise(RaiseKind.FILE_NOT_AS_DECLARED, sent.file().name(), c.name(), held.words));
            }
            String schema = " FROM TABLE(INFER_SCHEMA(LOCATION => " + literal(folder(sent)) + (at == null ? "" : ", FILES => ("
                    + literal(name(at)) + ")") + ", FILE_FORMAT => " + literal(PARQUET_NAMED) + "))";
            return check.append(" ELSE NULL END").append(schema).append("; INSERT INTO ").append(named(parquet.unread().table()))
                    .append(" SELECT COLUMN_NAME, ").append(parquet.unread().place()).append(", ORDER_ID").append(schema).append(
                            " WHERE COLUMN_NAME NOT IN (").append(sent.columns().stream().map(c -> literal(c.name())).collect(
                                    Collectors.joining(", "))).append("); ").toString();
        }
        List<String> names = ((Delivered.Csv) sent.file()).names(sent.columns());
        return "SELECT CASE WHEN COUNT(CASE WHEN " + IntStream.range(0, names.size()).mapToObj(i -> "$" + (i + 1) + " = "
                + literal(names.get(i))).collect(Collectors.joining(" AND ")) + " AND $" + (names.size() + 1)
                + " IS NULL THEN 1 END) = 1 THEN NULL ELSE " + raise(RaiseKind.FILE_HEADER_DIFFERS, sent.file().name(),
                        String.join(", ", names)) + " END FROM (SELECT " + IntStream.rangeClosed(1, names.size() + 1)
                                .mapToObj(i -> "$" + i).collect(Collectors.joining(", ")) + " FROM " + (at == null
                                        ? place(sent) : literal(place(sent) + name(at)) + " (FILE_FORMAT => " + literal(
                                                stage(sent)) + ")") + " WHERE METADATA$FILE_ROW_NUMBER = 1"
                + (at == null ? "" : " AND METADATA$FILE_CONTENT_KEY = :" + sent.checksum().name()) + " LIMIT 1); ";
    }

    /** The lines of {@code sent}, a file that is read where it is. */
    private String located(Sent sent) {
        return literal(place(sent) + name(Objects.requireNonNull(sent.at()))) + " (FILE_FORMAT => " + literal(stage(sent)) + ")";
    }

    /** What tells which JSON files name the field that marks a row deleted on no line, and refuses {@code file}, or the first of
     *  several, {@code which} says of each line which it is of, of which no
     *  line has a member of one of {@code columns}' names. */
    private String members(Delivered.Json file, List<SqlDdl.Column> columns, String which, String from) {
        List<String> named = new ArrayList<>();
        StringBuilder lacking = new StringBuilder();
        String row = dialect.ddlIdentifier("r", true);
        for (SqlDdl.Column c : columns) {
            String lacks = lacks(file, c);
            if (lacks != null) {
                // a member that is null is named, and a count of members leaves it out
                named.add("COUNT(CASE WHEN $1:" + dialect.delimited(c.name()) + " IS NOT NULL THEN 1 END) AS C" + named.size());
                lacking.append(" WHEN ").append(row).append(".C").append(named.size() - 1).append(" = 0 THEN ").append(lacks);
            }
        }
        Deleted deleted = file.deleted();
        String unnamed = deleted == null || deleted.unnamed() == null ? "" : "INSERT INTO " + named(deleted.unnamed().table())
                + " SELECT " + literal(deleted.field()) + ", " + which + ", 0 FROM " + from + " WHERE TYPEOF($1) = 'OBJECT' GROUP BY"
                + " 2 HAVING COUNT(CASE WHEN $1:" + dialect.delimited(deleted.field()) + " IS NOT NULL THEN 1 END) = 0; ";
        if (named.isEmpty()) {
            return unnamed;
        }
        return unnamed + "SELECT CASE" + lacking + " END FROM (SELECT " + which + " AS \"__file\", " + String.join(", ", named) + " FROM "
                + from + " WHERE TYPEOF($1) = 'OBJECT'" + (deleted == null ? "" : " AND COALESCE(CAST($1:" + dialect.delimited(deleted.field()) + " AS VARCHAR)"
                        + " NOT IN (" + deleted.values().stream().map(this::literal).collect(Collectors.joining(", ")) + "), TRUE)")
                + " GROUP BY 1) " + row + " ORDER BY " + row + ".\"__file\"; ";
    }

    /** A {@code COPY} runs no function of the session's own, so the digest is worked out where the rows are read. */
    private String staged(Act.Staged s) {
        Digest compared = s.digest();
        SqlDdl.CreateTable rows = new SqlDdl.CreateTable(null, s.sent().as() + (compared == null ? "" : "_rows"),
                NameQuoting.BARE, s.sent().columns().stream().map(c -> new SqlDdl.Column(c.name(), true, c.type(),
                        c.primaryKey() || c.notNull(), false)).toList(), true);
        String read = dialect.render(rows) + " " + copy(s.sent(), named(rows), rows.columns(), List.of());
        if (compared == null) {
            return read;
        }
        String digest = md5(compared.of());
        return read + "CREATE TEMPORARY VIEW "
                + dialect.storedName(s.sent().as(), false) + " AS SELECT r.*, " + digest + " AS "
                + name(compared.column()) + " FROM " + named(rows) + " r; ";
    }

    /** The rows of {@code sent} into {@code table}'s {@code columns}, each value converted as its column holds it, and
     *  {@code beside}. A row with a value too many or too few is refused as its first value is read. {@code FORCE}: it leaves
     *  out a file it has read into the table before, which may be sent again on purpose. */
    private String copy(Sent sent, String table, List<SqlDdl.Column> columns, List<SqlSelect.Projection> beside) {
        List<String> into = new ArrayList<>(columns.stream().map(c -> dialect.ddlIdentifier(c.name(), c.declaredQuoted()))
                .toList());
        List<String> values = values(sent.file(), columns, "$");
        for (SqlSelect.Projection b : beside) {
            into.add(dialect.ddlIdentifier(Objects.requireNonNull(b.outputName()), false));
            values.add(dialect.newWriter().expr(b.expr(), 0).text());
        }
        HostOperation.Location.Url at = sent.at();
        return told("COPY INTO " + table + " (" + String.join(", ", into) + ") FROM (SELECT " + String.join(", ", values) + " FROM "
                + (at == null ? place(sent) + ")" : literal(place(sent)) + ") FILES = (" + literal(name(at)) + ")")
                + " FILE_FORMAT = (" + format(sent, top(sent))
                + ") ON_ERROR = ABORT_STATEMENT FORCE = TRUE; ", asked(List.of(sent), sent.file(), true)) + (at == null ? ""
                        : stillFound(sent));
    }

    /** What a row of {@code file} has for each of {@code columns}, converted: its cells are {@code cell} and their places. */
    private List<String> values(Delivered file, List<SqlDdl.Column> columns, String cell) {
        List<String> values = new ArrayList<>();
        // a COPY's own table refuses a value that is not there; only a query says which row's
        boolean must = isByRow(file);
        for (int i = 1; i <= columns.size(); i++) {
            SqlDdl.Column c = columns.get(i - 1);
            switch (file) {
                case Delivered.Parquet parquet -> {
                    String its = cell + "1:" + dialect.delimited(c.name());
                    String value = held(c, its, parquet);
                    values.add(must ? must(c, its, value, parquet) : value);
                }
                case Delivered.Json json -> {
                    String value = member(c, cell + "1:" + dialect.delimited(c.name()), json);
                    values.add(i > 1 ? value : "CASE WHEN TYPEOF(" + cell + "1) <> 'OBJECT' THEN " + typed(raise(
                            RaiseKind.FILE_LINE_NOT_AN_OBJECT, json.name()), c) + " ELSE " + value + " END");
                }
                case Delivered.Csv csv -> {
                    int its = csv.cell(c, columns);
                    String text = trimmed(c, "NULLIF(" + cell + (its + 1) + ", '')", csv);
                    String value = its < 0 ? typed("NULL", c) : must ? must(c, text, value(c, text, csv), csv) : value(c, text,
                            csv);
                    int width = csv.names(columns).size();
                    values.add(i > 1 ? value : either(cell + width + " IS NOT NULL AND " + cell + (width + 1) + " IS NULL",
                            value, c, raise(RaiseKind.FILE_ROW_WIDTH_DIFFERS, csv.name())));
                }
            }
        }
        return values;
    }

    /** A dataset's files read by one {@code COPY} for each place they are at, which reads them side by side and converts as it
     *  reads. */
    private String together(Act.Together t) {
        Digest compared = t.digest();
        SqlDdl.CreateTable rows = compared == null ? t.rows() : new SqlDdl.CreateTable(null, t.rows().table() + "_rows",
                NameQuoting.BARE, t.rows().columns().stream().filter(c -> !c.name().equals(compared.column().name())).toList(),
                true);
        Sent first = t.files().getFirst();
        List<SqlDdl.Column> columns = first.columns();
        // one statement reads files that lie in one place and have their cells in one order
        Map<List<Object>, List<Sent>> places = t.files().stream().collect(Collectors.groupingBy(s -> List.of(s.at() == null ? ""
                : place(s) + (s.own() ? " own" : ""), s.file() instanceof Delivered.Csv csv ? csv.names(columns) : List.of()),
                LinkedHashMap::new, Collectors.toList()));
        String into = "COPY INTO " + named(rows) + " (" + columns.stream().map(this::name).collect(Collectors.joining(", "))
                + ", " + dialect.ddlIdentifier(t.which(), true) + ") ";
        StringBuilder sql = new StringBuilder(dialect.render(rows)).append(" ");
        if (t.file() instanceof Delivered.Csv csv && csv.layout().named()) {
            places.values().forEach(there -> sql.append(headers(t, there)));
        }
        if (t.file() instanceof Delivered.Json json) {
            for (List<Sent> there : places.values()) {
                if (there.getFirst().at() == null) {
                    sql.append(members(json, columns, which(there), "@" + stage(there.getFirst())));
                } else {
                    there.forEach(s -> sql.append(members(json, columns, String.valueOf(s.place()), located(s))));
                }
            }
        }
        sql.append(told(places.values().stream().map(there -> into + "FROM (SELECT " + String.join(", ", values(there.getFirst()
                .file(), columns, "$")) + ", " + which(there) + read(t, there)).collect(Collectors.joining()), places
                        .values().stream().map(there -> asked(there, t.file(), all(t, there))).collect(Collectors.joining())));
        t.files().stream().filter(s -> s.at() != null).map(this::stillFound).forEach(sql::append);
        if (compared == null) {
            return sql.toString();
        }
        String digest = md5(compared.of());
        return sql + "CREATE TEMPORARY VIEW " + named(t.rows())
                + " AS SELECT r.*, " + digest + " AS " + name(compared.column()) + " FROM " + named(rows) + " r; ";
    }

    /** {@code copies}; and where one of them fails, what is wrong {@code asked} again, by queries that say which row of which
     *  file it is: of a {@code COPY} that asks both of a row, nothing is told. Where they find nothing that lite refuses,
     *  what the {@code COPY} was refused with stands. */
    private static String told(String copies, String asked) {
        return "BEGIN " + copies + "EXCEPTION WHEN OTHER THEN BEGIN " + asked + "EXCEPTION WHEN OTHER THEN IF (CONTAINS(SQLERRM, '"
                + RaiseKind.TOKEN + "')) THEN RAISE; END IF; END; RAISE; END; ";
    }

    /** {@inheritDoc} Its reader of JSON takes one value after another, whatever lines they are on. */
    @Override
    Told told(Delivered file) {
        return file instanceof Delivered.Json ? Told.EITHER : super.told(file);
    }

    /** What refuses the first value that is found, of {@code files} called {@code as}, that its column does not hold: those
     *  that were sent are read together, and any other by itself. {@code all}: whether they are all that lie at their place. */
    private String asked(List<Sent> files, Delivered as, boolean all) {
        Sent one = files.getFirst();
        List<SqlDdl.Column> columns = one.columns();
        List<String> values = values(byRow(one.file().named(as.name())), columns, dialect.ddlIdentifier("r", true) + ".C");
        String asks = "SELECT " + values.stream().map(v -> "COUNT(" + v + ")").collect(Collectors.joining(", ")) + " FROM (";
        if (one.at() == null) {
            String pattern = all ? "" : "PATTERN => " + literal(folders(files));
            return asks + placed(one, one.place() == null ? "1" : which(files), "@" + stage(one), pattern, "") + ") "
                    + dialect.ddlIdentifier("r", true) + "; ";
        }
        return files.stream().map(s -> asks + placed(s, s.place() == null ? "1" : String.valueOf(s.place()), literal(place(s) + name(
                Objects.requireNonNull(s.at()))), "", "METADATA$FILE_CONTENT_KEY = :" + s.checksum().name()) + ") "
                        + dialect.ddlIdentifier("r", true) + "; ").collect(Collectors.joining());
    }

    /** The cells of {@code sent}'s rows as they are written, and of the others' that lie {@code from} there too, each with
     *  {@code which} file it is of and where in it. */
    private String placed(Sent sent, String which, String from, String pattern, String only) {
        String n = "METADATA$FILE_ROW_NUMBER";
        String filed = " AS " + dialect.ddlIdentifier("__file", true) + ", ";
        String line = " AS " + dialect.ddlIdentifier(LINE, true);
        String row = n + " AS " + dialect.ddlIdentifier(ROW, true);
        String read = " FROM " + from + reading(sent.file() instanceof Delivered.Parquet ? PARQUET_NAMED : sent.at() == null ? null
                : stage(sent), pattern);
        String where = only.isEmpty() ? "" : " WHERE " + only;
        return switch (sent.file()) {
            case Delivered.Parquet parquet -> "SELECT $1 AS C1, " + which + filed + row + read + where;
            // a line of the file for each of its values, and none more: then a value's place is its line
            case Delivered.Json json -> "SELECT $1 AS C1, " + which + filed + "CASE WHEN COUNT(*) OVER () = (SELECT COUNT(*) FROM "
                    + from + reading(LINES_NAMED, pattern) + where + ") THEN " + n + " END" + line + ", " + row + read + where;
            case Delivered.Csv csv -> {
                List<String> names = csv.names(sent.columns());
                int cells = names.size() + 1;
                String breaks = IntStream.rangeClosed(1, cells).mapToObj(i -> "COALESCE(REGEXP_COUNT($" + i + ", '\\n'), 0)").collect(
                        Collectors.joining(" + "));
                yield "SELECT " + IntStream.rangeClosed(1, cells).mapToObj(i -> "$" + i + " AS C" + i).collect(Collectors.joining(
                        ", ")) + ", " + which + filed + n + " + " + (headerLines(csv, names) - csv.layout().header()) + (sent.at() != null
                                ? "" : " + COALESCE(TO_NUMBER(REGEXP_SUBSTR(METADATA$FILENAME, " + literal(AFTER + "([0-9]+)$")
                                        + ", 1, 1, 'e')), 0)") + " + COALESCE(SUM(" + breaks + ") OVER (PARTITION BY METADATA$FILENAME ORDER"
                        + " BY " + n + " ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING), 0)" + line + read + " WHERE " + n + " > "
                        + csv.layout().header() + (only.isEmpty() ? "" : " AND " + only);
            }
        };
    }

    /** How a query of a stage's files is told {@code format}, a name, or none where the stage says it, and {@code pattern}. */
    private String reading(@Nullable String format, String pattern) {
        String options = Stream.of(format == null ? "" : "FILE_FORMAT => " + literal(format), pattern).filter(o -> !o.isEmpty())
                .collect(Collectors.joining(", "));
        return options.isEmpty() ? "" : " (" + options + ")";
    }

    /** What stands in the name of a file's part before how many of the file's lines its own come after
     *  ({@code exec.SnowflakeCells}, and Python's runner). */
    private static final String AFTER = "-after-line-";

    /** The session's format by which a JSON file is a text a line. */
    private static final String LINES_NAMED = "\"__lines\"";

    /** The end of a {@code COPY} of the files that lie {@code there}, but their headers. */
    private String read(Act.Together t, List<Sent> there) {
        Sent one = there.getFirst();
        return " FROM " + (one.at() == null ? "@" + stage(one) + ")" + (all(t, there) ? "" : " PATTERN = " + literal(folders(
                there))) : literal(place(one)) + ") FILES = (" + there.stream().map(
                s -> literal(name(Objects.requireNonNull(s.at())))).collect(Collectors.joining(", ")) + ")")
                + " FILE_FORMAT = (" + format(one, top(one)) + ") ON_ERROR = ABORT_STATEMENT FORCE = TRUE; ";
    }

    /** Whether {@code there} are all the files that are sent to their dataset's stage. */
    private static boolean all(Act.Together t, List<Sent> there) {
        return there.size() == t.files().stream().filter(s -> s.at() == null).count();
    }

    /** The folders of {@code there}, files sent to their dataset's stage, as a pattern of a path. */
    private static String folders(List<Sent> there) {
        return "(.*/)?(" + there.stream().map(s -> String.valueOf(s.place())).collect(Collectors.joining("|")) + ")/[^/]*";
    }

    /** Which of the files that lie {@code there} a row is from, by its place among its dataset's. */
    private String which(List<Sent> there) {
        return there.getFirst().at() == null ? "CAST(SPLIT_PART(METADATA$FILENAME, '/', 1) AS INTEGER)"
                : "CASE SPLIT_PART(METADATA$FILENAME, '/', -1)" + there.stream().map(s -> " WHEN " + literal(name(Objects
                        .requireNonNull(s.at()))) + " THEN " + s.place()).collect(Collectors.joining()) + " END";
    }

    /** The first of the files that lie {@code there} whose first line is not its columns' names refused: one that is sent in
     *  parts has them in each. */
    private String headers(Act.Together t, List<Sent> there) {
        Sent one = there.getFirst();
        List<String> names = ((Delivered.Csv) one.file()).names(one.columns());
        String from = one.at() == null ? line(names, which(there)) + "@" + stage(one) + (all(t, there) ? "" : " (PATTERN => "
                + literal(folders(there)) + ")") + " WHERE METADATA$FILE_ROW_NUMBER = 1"
                : there.stream().map(s -> line(names, String.valueOf(s.place())) + literal(place(s) + name(Objects.requireNonNull(
                        s.at()))) + " (FILE_FORMAT => " + literal(stage(s)) + ") WHERE METADATA$FILE_ROW_NUMBER = 1 AND"
                        + " METADATA$FILE_CONTENT_KEY = :" + s.checksum().name()).collect(Collectors.joining(" UNION ALL "));
        String row = dialect.ddlIdentifier("r", true);
        return "SELECT CASE WHEN " + row + ".\"__file\" IS NOT NULL THEN " + raise(RaiseKind.FILE_HEADER_DIFFERS, t.file().name(),
                String.join(", ", names)) + " END FROM (SELECT MIN(CASE WHEN h.named THEN NULL ELSE h.which END) AS \"__file\""
                + " FROM (" + from + ") h) " + row + "; ";
    }

    private String line(List<String> names, String which) {
        return "SELECT " + which + " AS which, COALESCE(" + IntStream.range(0, names.size()).mapToObj(i -> "$" + (i + 1) + " = "
                + literal(names.get(i))).collect(Collectors.joining(" AND ")) + " AND $" + (names.size() + 1)
                + " IS NULL, FALSE) AS named FROM ";
    }

    /** {@code cell}, a Parquet file's value, as {@code c}'s: a text no longer than its column, a whole number within its
     *  column's size, a date and a time within the years every database keeps, a time that says its zone in UTC, and any
     *  other as UTC's. A text that is empty is no document: its own conversion would take it for none. A value its row
     *  has not is asked of what it converts to: in a row read whole, one reader leaves it out and the other writes it
     *  there as a null that is no NULL. */
    private String held(SqlDdl.Column c, String cell, Delivered.Parquet file) {
        String text = trimmed(c, "CAST(" + cell + " AS VARCHAR)", file);
        return switch (c.type()) {
            case SqlDdl.ColumnType.Sized s -> holding(text, "LENGTH(" + text + ") <= " + s.size(), c, file,
                    RaiseKind.FILE_TEXT_TOO_LONG, String.valueOf(s.size()));
            case SqlDdl.ColumnType.Scaled s -> converted(c, cell);
            case SqlDdl.ColumnType.Plain p -> switch (p.kind()) {
                case VARCHAR -> text;
                case FLOAT, DOUBLE, REAL, BIT -> converted(c, cell);
                case JSON -> either(text + " IS NULL OR CHECK_JSON(" + text + ") IS NULL AND LTRIM(" + text + ", "
                        + whitespace() + ") <> ''", "PARSE_JSON(" + text + ")", c, file,
                        RaiseKind.FILE_DATE_WRITTEN_OTHERWISE, DOCUMENT);
                case BIGINT -> within(c, cell, file, Long.MIN_VALUE, Long.MAX_VALUE);
                case INTEGER -> within(c, cell, file, Integer.MIN_VALUE, Integer.MAX_VALUE);
                case SMALLINT -> within(c, cell, file, Short.MIN_VALUE, Short.MAX_VALUE);
                case TINYINT -> within(c, cell, file, Byte.MIN_VALUE, Byte.MAX_VALUE);
                case DATE -> holding(converted(c, cell), converted(c, cell) + " BETWEEN DATE '0001-01-01' AND DATE"
                        + " '9999-12-31'", c, file, RaiseKind.FILE_DATE_WRITTEN_OTHERWISE, "a date of the years 1 to 9999");
                case TIMESTAMP, TIMESTAMP_NS -> {
                    String time = "CASE WHEN TYPEOF(" + cell + ") = 'TIMESTAMP_NTZ' THEN CAST(" + cell + " AS TIMESTAMP_NTZ)"
                            + " ELSE CAST(CONVERT_TIMEZONE('UTC', CAST(" + cell + " AS TIMESTAMP_TZ)) AS TIMESTAMP_NTZ) END";
                    yield holding(time, holdsTime(c, time), c, file, RaiseKind.FILE_DATE_WRITTEN_OTHERWISE, times(c));
                }
                case TIME, TIMESTAMP_FINEST, OTHER, DISTINCT, ARRAY, OBJECT ->
                        throw new IllegalStateException("no dataset has a column of the type " + p.kind());
            };
        };
    }

    /** The times {@code c} keeps, in words. */
    String times(SqlDdl.Column c) {
        return "a time of the years 1 to 9999";
    }

    /** The kinds its reader finds a JSON file's number to be: a whole one, one with digits past its point, and one
     *  written with an exponent or of more digits than it keeps. */
    private static final String NUMBERS = " IN ('INTEGER', 'DECIMAL', 'DOUBLE')";

    /** {@code cell}, a JSON file's member, as {@code c}'s value. Its reader keeps a number with digits past its point by
     *  those digits; one written with an exponent, or of more digits than it keeps, is a double to it, its digits gone.
     *  So a decimal is a number the reader kept by its digits, and a double is refused; a whole number is one too where
     *  the double is whole and holds it exactly; and a number no double holds is one that has no end, refused. A text
     *  that writes a number is read as its reader reads that number out of quotes, and then is held as one; a
     *  decimal's is converted of the text itself, which has every digit. */
    private String member(SqlDdl.Column c, String cell, Delivered.Json file) {
        String kind = "TYPEOF(" + cell + ")";
        String none = cell + " IS NULL OR IS_NULL_VALUE(" + cell + ")";
        String text = "CAST(" + cell + " AS VARCHAR)";
        if (writtenAsText(c)) {
            return member(c, file, none, kind + " = 'VARCHAR'", ofText(c, text, file));
        }
        String quoted = kind + " = 'VARCHAR' AND " + matches(text, JSON_NUMBER);
        if (c.type() instanceof SqlDdl.ColumnType.Scaled) {
            return member(c, file, none, kind + " IN ('INTEGER', 'DECIMAL')", converted(c, cell), quoted, converted(c, text));
        }
        String inQuotes = quoted + " AND ";
        // it asks both sides of a condition, so a text that is no JSON must be read as nothing
        String read = "TRY_PARSE_JSON(" + text + ")";
        return switch (((SqlDdl.ColumnType.Plain) c.type()).kind()) {
            case BIGINT -> whole(c, cell, read, inQuotes, file, none, Long.MIN_VALUE, Long.MAX_VALUE);
            case INTEGER -> whole(c, cell, read, inQuotes, file, none, Integer.MIN_VALUE, Integer.MAX_VALUE);
            case SMALLINT -> whole(c, cell, read, inQuotes, file, none, Short.MIN_VALUE, Short.MAX_VALUE);
            case TINYINT -> whole(c, cell, read, inQuotes, file, none, Byte.MIN_VALUE, Byte.MAX_VALUE);
            case FLOAT, DOUBLE, REAL -> member(c, file, none, finite(cell), converted(c, cell), inQuotes + finite(read),
                    converted(c, read));
            case BIT -> member(c, file, none, kind + " = 'BOOLEAN'", converted(c, cell), kind + " = 'VARCHAR' AND " + text
                    + " IN ('true', 'false')", text + " = 'true'");
            case JSON -> member(c, file, none, "TRUE", cell);
            case DATE, TIMESTAMP, VARCHAR, TIME, TIMESTAMP_NS, TIMESTAMP_FINEST, OTHER, DISTINCT, ARRAY, OBJECT ->
                    throw new IllegalStateException("no member is read as " + ((SqlDdl.ColumnType.Plain) c.type()).kind());
        };
    }

    /** Whether {@code number}, of a JSON file, is one a double holds. */
    private static String finite(String number) {
        return "CASE WHEN TYPEOF(" + number + ")" + NUMBERS + " THEN ABS(CAST(" + number
                + " AS DOUBLE)) <= 1.7976931348623157e308 ELSE FALSE END";
    }

    /** {@code cell}, a JSON file's member, as {@code c}'s whole number: itself, or what it writes where it is a text
     *  ({@code read}, {@code inQuotes}). */
    private String whole(SqlDdl.Column c, String cell, String read, String inQuotes, Delivered.Json file, String none,
            long least, long most) {
        return member(c, file, none, wholeWithin(cell, least, most), wholeOf(c, cell), inQuotes + wholeWithin(read, least,
                most), wholeOf(c, read));
    }

    private static String wholeWithin(String number, long least, long most) {
        String floating = "CAST(" + number + " AS DOUBLE)";
        return "CASE TYPEOF(" + number + ") WHEN 'INTEGER' THEN CAST(" + number + " AS NUMBER(38, 0)) BETWEEN " + least
                + " AND " + most + " WHEN 'DOUBLE' THEN " + floating + " = TRUNC(" + floating + ") AND ABS(" + floating
                + ") < 9007199254740992 AND " + floating + " BETWEEN " + least + " AND " + most + " ELSE FALSE END";
    }

    private String wholeOf(SqlDdl.Column c, String number) {
        return "CASE TYPEOF(" + number + ") WHEN 'DOUBLE' THEN CAST(CAST(" + number + " AS DOUBLE) AS "
                + dialect.ddlType(c.type()) + ") ELSE " + converted(c, number) + " END";
    }

    private String within(SqlDdl.Column c, String cell, Delivered file, long least, long most) {
        String number = converted(c, cell);
        return holding(number, number + " BETWEEN " + least + " AND " + most, c, file, RaiseKind.FILE_NUMBER_NOT_WHOLE);
    }

    /** {@code value} where it is none or {@code holds}, else the refusal by {@code kind}. */
    private String holding(String value, String holds, SqlDdl.Column c, Delivered file, RaiseKind kind, String... facts) {
        return either(value + " IS NULL OR " + holds, value, c, file, kind, facts);
    }

    /** {@code text} as {@code c}'s value: what its conversion takes that the file should not hold is refused first. */
    private String value(SqlDdl.Column c, String text, Delivered.Csv file) {
        return switch (c.type()) {
            case SqlDdl.ColumnType.Sized s -> !isByRow(file) ? text : either(text + " IS NULL OR LENGTH(" + text + ") <= "
                    + s.size(), text, c, file, RaiseKind.FILE_TEXT_TOO_LONG, String.valueOf(s.size()));
            case SqlDdl.ColumnType.Scaled s -> converted(c, text, file, BatchLanding.NUMBER);
            case SqlDdl.ColumnType.Plain p -> switch (p.kind()) {
                case VARCHAR -> text;
                case FLOAT, DOUBLE, REAL -> converted(c, text, file, BatchLanding.NUMBER);
                case BIT -> converted(c, text, file, TRUTH);
                case DATE, TIMESTAMP, TIMESTAMP_NS -> dated(c, text, file);
                case BIGINT -> whole(c, text, file, Long.MIN_VALUE, Long.MAX_VALUE);
                case INTEGER -> whole(c, text, file, Integer.MIN_VALUE, Integer.MAX_VALUE);
                case SMALLINT -> whole(c, text, file, Short.MIN_VALUE, Short.MAX_VALUE);
                case TINYINT -> whole(c, text, file, Byte.MIN_VALUE, Byte.MAX_VALUE);
                case JSON -> "PARSE_JSON(" + text + ")";
                case TIME, TIMESTAMP_FINEST, OTHER, DISTINCT, ARRAY, OBJECT ->
                        throw new IllegalStateException("no dataset has a column of the type " + p.kind());
            };
        };
    }

    /** {@link #converted(SqlDdl.Column, String)}, which refuses a text that is no value by words of the database's own; by
     *  lite's, where the row is told, which a query alone does: a {@code COPY} has no conversion that refuses nothing. */
    private String converted(SqlDdl.Column c, String text, Delivered.Csv file, String words) {
        return !isByRow(file) ? converted(c, text) : either(text + " IS NULL OR TRY_CAST(" + text + " AS "
                + dialect.ddlType(c.type()) + ") IS NOT NULL", converted(c, text), c, file, RaiseKind.FILE_DATE_WRITTEN_OTHERWISE,
                words);
    }

    private String converted(SqlDdl.Column c, String text) {
        return "CAST(" + text + " AS " + dialect.ddlType(c.type()) + ")";
    }

    /** A number with a fraction would be rounded, and every size of whole number is the same column there. */
    private String whole(SqlDdl.Column c, String text, Delivered.Csv file, long least, long most) {
        String number = converted(c, text);
        String empty = text + " IS NULL OR ";
        // one inside the other: in one condition they end a COPY into a table with a cluster key in the server's internal error
        return either(empty + matches(text, "^ *[+-]?[0-9]+ *$"), either(empty + number + " BETWEEN " + least + " AND " + most,
                number, c, file, RaiseKind.FILE_NUMBER_NOT_WHOLE), c, file, RaiseKind.FILE_NUMBER_NOT_WHOLE);
    }

    /** {@code c}'s name as the database holds it. */
    private static String held(SqlDdl.Column c) {
        return c.declaredQuoted() ? c.name() : c.name().toUpperCase(Locale.ROOT);
    }

    /** {@inheritDoc} A table it keeps is the one the statement before described: its catalog's view takes seconds to
     *  answer. */
    @Override
    String columnsOf(SqlDdl.CreateTable table) {
        if (!table.temporary()) {
            return "SELECT \"name\" AS name, \"type\" AS type, " + describedKey() + " AS keyed FROM TABLE(RESULT_SCAN(:SQLID))";
        }
        return "SELECT column1 AS name, column2 AS type, column3 AS keyed, column4 AS place FROM VALUES " + IntStream.range(0,
                table.columns().size()).mapToObj(i -> {
                    SqlDdl.Column c = table.columns().get(i);
                    return "(" + literal(held(c)) + ", " + literal(described(c.type())) + ", " + literal(described(c.primaryKey())) + ", "
                            + (i + 1) + ")";
                }).collect(Collectors.joining(", "));
    }

    /** Whether a column is of its table's key, of the table's description: not read, so a table is held to its columns alone. */
    String describedKey() {
        return "''";
    }

    /** What {@link #describedKey} gives of a column that is {@code keyed}, or is not. */
    String described(boolean keyed) {
        return "";
    }

    @Override
    final String kept(SqlDdl.ColumnType type) {
        return described(type);
    }

    /** {@code type} as the database describes a column of it. */
    String described(SqlDdl.ColumnType type) {
        return switch (type) {
            case SqlDdl.ColumnType.Sized s -> "VARCHAR(" + s.size() + ")";
            case SqlDdl.ColumnType.Scaled s -> "NUMBER(" + s.precision() + "," + s.scale() + ")";
            case SqlDdl.ColumnType.Plain p -> switch (p.kind()) {
                case VARCHAR -> "VARCHAR(16777216)";
                case BIGINT, INTEGER, SMALLINT, TINYINT -> "NUMBER(38,0)";
                case FLOAT, DOUBLE, REAL -> "FLOAT";
                case BIT -> "BOOLEAN";
                case DATE -> "DATE";
                case TIMESTAMP -> "TIMESTAMP_NTZ(9)";
                case JSON -> "VARIANT";
                case TIME, TIMESTAMP_NS, TIMESTAMP_FINEST, OTHER, DISTINCT, ARRAY, OBJECT ->
                        throw new IllegalStateException("no dataset has a column of the type " + p.kind());
            };
        };
    }

    @Override
    String line(List<String> texts) {
        return "CONCAT(" + texts.stream().map(t -> "NVL(" + t + ", '')").collect(Collectors.joining(", ',', ")) + ")";
    }

    @Override
    String asText(SqlDdl.Column c) {
        return switch (c.type()) {
            case SqlDdl.ColumnType.Plain p when p.kind() == SqlDdl.ColumnType.Kind.DATE ->
                    "TO_CHAR(" + name(c) + ", 'YYYY-MM-DD')";
            case SqlDdl.ColumnType.Plain p when p.kind() == SqlDdl.ColumnType.Kind.TIMESTAMP
                    || p.kind() == SqlDdl.ColumnType.Kind.TIMESTAMP_NS ->
                    "RTRIM(RTRIM(TO_CHAR(" + name(c) + ", 'YYYY-MM-DD HH24:MI:SS.FF9'), '0'), '.')";
            case SqlDdl.ColumnType.Plain p when p.kind() == SqlDdl.ColumnType.Kind.JSON -> "TO_JSON(" + name(c) + ")";
            case SqlDdl.ColumnType.Plain p -> super.asText(c);
            case SqlDdl.ColumnType.Sized s -> super.asText(c);
            case SqlDdl.ColumnType.Scaled s -> super.asText(c);
        };
    }

    /** {@inheritDoc} By a function of the session's own: its own formats write a double in fewer digits, or round one already
     *  rounded. */
    @Override
    String digits(String x) {
        return DIGITS + "(" + x + ")";
    }

    /** {@inheritDoc} A {@code COPY} takes no {@code REGEXP_LIKE}. */
    @Override
    String matches(String text, String pattern) {
        return "REGEXP_SUBSTR(" + text + ", " + literal(pattern) + ") = " + text;
    }

    /** {@inheritDoc} A {@code COPY} takes no {@code LOWER}. */
    @Override
    String inAnyCase(String a, String b) {
        return a + " ILIKE REPLACE(" + b + ", '_', " + literal("\\_") + ") ESCAPE " + literal("\\");
    }

    /** {@inheritDoc} It reads an offset's minutes after a colon alone, and an offset of hours alone after some times only. */
    @Override
    String iso(String text, boolean day, boolean tells, Delivered file) {
        if (day) {
            return converting(file) + "DATE(" + text + ", 'YYYY-MM-DD')";
        }
        if (!tells) {
            return converting(file) + "TIMESTAMP_NTZ(" + text + ", 'AUTO')";
        }
        String hours = "REGEXP_REPLACE(" + text + ", '(:[0-9.]+[+-][0-9]{2})$', " + literal("\\1:00") + ")";
        String offset = "REGEXP_REPLACE(" + hours + ", '(:[0-9.]+[+-][0-9]{2})([0-9]{2})$', " + literal("\\1:\\2") + ")";
        return "CAST(CONVERT_TIMEZONE('UTC', " + converting(file) + "TIMESTAMP_TZ(" + offset + ", 'AUTO')) AS TIMESTAMP_NTZ)";
    }

    /** How its conversions of a text of {@code file} begin: a {@code COPY} takes none that is NULL where the text is no value. */
    private static String converting(Delivered file) {
        return isByRow(file) ? "TRY_TO_" : "TO_";
    }

    /** {@inheritDoc} It takes the first. Fourteen hours on, any change of the clock near this time is past: the time with the
     *  offset the zone has then is the second, where the clock does show this time at it. */
    @Override
    String inUtc(String value, String zone) {
        String digits = "YYYY-MM-DD HH24:MI:SS.FF9";
        String first = "CONVERT_TIMEZONE(" + zone + ", 'UTC', " + value + ")";
        String on = "TO_TIMESTAMP_TZ(TO_CHAR(" + first + ", '" + digits + "') || ' -14:00', '" + digits + " TZH:TZM')";
        String then = "CAST(CONVERT_TIMEZONE('UTC', TO_TIMESTAMP_TZ(TO_CHAR(" + value + ", '" + digits + "') || TO_CHAR("
                + "CONVERT_TIMEZONE(" + zone + ", " + on + "), ' TZH:TZM'), '" + digits + " TZH:TZM')) AS TIMESTAMP_NTZ)";
        return "CASE WHEN CONVERT_TIMEZONE('UTC', " + zone + ", " + then + ") = " + value + " THEN " + then + " ELSE " + first
                + " END";
    }

    @Override
    String read(String text, List<Field> format, Delivered file) {
        return converting(file) + "TIMESTAMP_NTZ(" + text + ", " + words(format) + ")";
    }

    /** {@inheritDoc} It writes every number with its leading zeros: one without is written by itself. */
    @Override
    String write(String value, List<Field> format) {
        List<String> parts = new ArrayList<>();
        List<Field> run = new ArrayList<>();
        for (Field f : format) {
            if (f.bare()) {
                write(value, run, parts);
                parts.add("CAST(CAST(TO_CHAR(" + value + ", " + words(List.of(f)) + ") AS INTEGER) AS VARCHAR)");
            } else {
                run.add(f);
            }
        }
        write(value, run, parts);
        return "(" + String.join(" || ", parts) + ")";
    }

    private void write(String value, List<Field> run, List<String> parts) {
        if (!run.isEmpty()) {
            parts.add(run.stream().allMatch(f -> f.part() instanceof DateFmt.Text) ? literal(run.stream().map(f ->
                    ((DateFmt.Text) f.part()).s()).collect(Collectors.joining()))
                    : "TO_CHAR(" + value + ", " + words(run) + ")");
            run.clear();
        }
    }

    /** {@inheritDoc} The same: it reads one with or without them. */
    @Override
    String bare(String word) {
        return word;
    }
}
