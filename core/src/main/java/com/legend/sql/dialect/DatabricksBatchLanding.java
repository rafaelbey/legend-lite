// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlUnion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Databricks's {@link BatchLanding}: each file is read where it is, once, into a table of the session's own, and one
 *  {@code MERGE} a table does all a batch does to its rows. Nothing undoes one of its statements when a later one fails
 *  ({@link #notWhole}): what may refuse a batch is asked before the first of them, and its record and its number are
 *  written last. The statements after its tables are made are those a transaction would hold, in its order. */
final class DatabricksBatchLanding extends LandingInOneText {

    /** The text's own names, which no column a dataset may have is read for ({@link #namesItsOwn}): the batch's number,
     *  what a question answers, a file's line that has not its columns' values, and what a {@code MERGE} reads. */
    private static final String OWN = "__";
    private static final String NUMBER = OWN + "n";
    private static final String ASKED = OWN + "asked";
    private static final String LINE = OWN + "line";
    private static final String KEPT = OWN + "kept";
    private static final String CHANGES = OWN + "changes";
    private static final String ADDS = OWN + "adds";

    private static final String DIGITS = "`lite_digits`";

    /** The characters a table's column has in its name only where the table maps names to its files' own. */
    private static final String MAPPED = ".*[ ,;{}()\\n\\t=].*";

    /** The types of a table's columns, which end each in the text of them all: a name may have a comma of its own. */
    private static final String KINDS = "string|bigint|int|smallint|tinyint|float|double|boolean|date|timestamp|variant"
            + "|decimal\\([0-9]{1,2},[0-9]{1,2}\\)";

    DatabricksBatchLanding() {
        super(new InItsText());
    }

    /** The dialect a batch's text is written in. */
    private static final class InItsText extends Databricks {

        /** {@code alias}, a table's in a statement, as one no column hides: a column of its name would be read for it,
         *  whatever its case. */
        private static String own(String alias) {
            return OWN + alias;
        }

        /** A batch's number is a variable of its text ({@link LandingInOneText#NUMBER}), as a file's checksum is. */
        @Override
        protected SqlWriter placeholder(SqlWriter writer, SqlExpr.PlanParam p) {
            return writer.append(p.name().startsWith(OWN) ? p.name() : OWN + p.name());
        }

        @Override
        protected String columnRef(SqlExpr.Column c) {
            return c.table() == null ? super.columnRef(c) : aliasIdent(own(c.table())) + "." + columnName(c);
        }

        @Override
        protected SqlWriter source(SqlWriter writer, SqlSource src, int depth) {
            if (src instanceof SqlSource.Table t && t.alias() != null) {
                return super.source(writer, new SqlSource.Table(t.name(), own(t.alias()), t.outputs(), t.call(),
                        t.storedTypes(), t.quoting()), depth);
            }
            return super.source(writer, src instanceof SqlSource.Subselect sub ? new SqlSource.Subselect(sub.inner(),
                    own(sub.alias()), sub.frameName()) : src, depth);
        }

        /** {@inheritDoc} Whether an ordinary table has a row is asked of its rows as they are: of a constant with a name, it
         *  is refused there ("Data source v2 are not supported in Unity Catalog"). */
        @Override
        protected SqlWriter expr(SqlWriter writer, SqlExpr e, int parentPrec) {
            return super.expr(writer, e instanceof SqlExpr.Exists any && any.subquery() instanceof SqlSelect s
                    && s.groupBy().isEmpty() ? new SqlExpr.Exists(new SqlSelect(List.of(), false, s.from(), s.where(),
                            List.of(), null, null, List.of(), null, null, s.outputs())) : e, parentPrec);
        }

        /** {@inheritDoc} The standard spelling, in no order: a table keeps none. */
        @Override
        protected SqlWriter insertSelect(SqlDml.InsertSelect is) {
            return standardInsertSelect(is.query() instanceof SqlSelect rows ? new SqlDml.InsertSelect(is.schema(),
                    is.table(), is.quoting(), is.columns(), is.quotedColumns(), rows.withOrderBy(List.of())) : is);
        }

        @Override
        protected SqlWriter update(SqlDml.Update u) {
            return standardUpdate(new SqlDml.Update(u.schema(), u.table(), u.quoting(), own(u.alias()), u.storedTypes(),
                    u.assignments(), u.where()));
        }

        @Override
        protected String ddlTableOptions(SqlDdl.CreateTable ct) {
            return mapped(ct.columns());
        }
    }

    /** What a table of {@code columns} is made with. */
    private static String mapped(List<SqlDdl.Column> columns) {
        return columns.stream().anyMatch(c -> c.name().matches(MAPPED))
                ? " TBLPROPERTIES ('delta.columnMapping.mode' = 'name')" : "";
    }

    @Override
    public String defaultSchema() {
        return "default";
    }

    @Override
    public int longestName() {
        return 255;
    }

    /** {@inheritDoc} No: a table is changed by one statement, which a file's own reading is no part of. */
    @Override
    public boolean readsIntoATable() {
        return false;
    }

    @Override
    public boolean countsBefore() {
        return false;
    }

    @Override
    public boolean changesATableAtOnce() {
        return true;
    }

    @Override
    public String notWhole() {
        return "a load there cannot yet be undone when it breaks halfway";
    }

    @Override
    public boolean landsViews() {
        return false;
    }

    /** {@inheritDoc} A column hides a variable of its name. */
    @Override
    public boolean namesItsOwn(String column) {
        return column.startsWith(OWN);
    }

    @Override
    public String noParquet() {
        return "which lite does not land on a Databricks database yet";
    }

    @Override
    public int mostHeaderLines() {
        return 1;
    }

    @Override
    public boolean readsAnEscape() {
        return false;
    }

    /** {@inheritDoc} A file's path, no folder's and no pattern of several. */
    @Override
    public @Nullable String notRead(String address) {
        return address.matches("dbfs:/([^*?{}\\[\\]]*/)?[^/*?{}\\[\\]]+") ? null
                : "a file is named by its path (dbfs:/landing/2026-12-22/fills.csv)";
    }

    /** {@inheritDoc} The table is asked for first: a schema that is not there is refused in Databricks' own words. */
    @Override
    public List<RenderedStatement> enters(@Nullable Needed in, List<Sent> files) {
        if (in == null) {
            return List.of(plain("USE SCHEMA " + dialect.storedName(defaultSchema(), true)));
        }
        return List.of(dialect.collectingRaises(() -> plain("BEGIN DECLARE " + ASKED + " STRING; " + isThere(in) + "SELECT 1; END")),
                plain("USE SCHEMA " + dialect.storedName(Objects.requireNonNull(in.what().table().schema()), in.what().table()
                        .quoting().schema())));
    }

    private static RenderedStatement plain(String text) {
        return new RenderedStatement(text, List.of());
    }

    /** {@inheritDoc} A table can be asked for its columns only once it is there: those before one that is refused are made by
     *  then, and none has been given a column. */
    @Override
    public List<RenderedStatement> making(List<SqlDdl.CreateSchema> schemas, List<Deployed> tables) {
        List<RenderedStatement> all = new ArrayList<>(schemas.stream().map(s -> plain("CREATE SCHEMA IF NOT EXISTS "
                + dialect.storedName(s.schema(), s.quoted()))).toList());
        if (tables.stream().anyMatch(t -> t.table().schema() == null)) {
            all.addAll(enters(null, List.of()));
        }
        all.add(dialect.collectingRaises(() -> plain("BEGIN DECLARE " + ASKED + " STRING; " + tables.stream().map(t -> switch (t) {
            case Deployed.Rows r -> made(r.table()) + asDeclared(r, null);
            case Deployed.Own o -> made(o.table());
            case Deployed.Turns turns -> "CREATE TABLE IF NOT EXISTS " + named(turns.table()) + " AS SELECT 0L AS "
                    + dialect.ddlIdentifier(turns.table().columns().getFirst().name(), false) + "; ";
        }).collect(Collectors.joining()) + tables.stream().map(t -> t instanceof Deployed.Rows r ? grown(r) : "").collect(
                Collectors.joining()) + "END")));
        return all;
    }

    @Override
    public boolean answersAMaking() {
        return false;
    }

    private String asDeclared(Deployed.Rows rows, @Nullable String deployment) {
        SqlDdl.CreateTable table = rows.table();
        return asking(asDeclared(rows, new SqlDdl.CreateTable(null, table.table(), table.quoting(), table.columns(), true),
                deployment).sql());
    }

    /** Each column that {@code rows}' table, there by then, lacks and can be given. */
    private String grown(Deployed.Rows rows) {
        return rows.grows().stream().map(c -> "IF NOT EXISTS (SELECT 1 FROM (" + columnsOf(rows.table()) + ") WHERE name = "
                + literal(c.name().toLowerCase(Locale.ROOT)) + ") THEN ALTER TABLE " + named(rows.table()) + " ADD COLUMNS ("
                + dialect.ddlIdentifier(c.name(), c.declaredQuoted()) + " " + dialect.ddlType(c.type()) + "); END IF; ").collect(
                        Collectors.joining());
    }

    /** {@code needed}'s table asked for, and a dataset's for its model's columns: one that is not there is refused as it is
     *  named. */
    private String there(Needed needed) {
        return isThere(needed) + (needed.what() instanceof Deployed.Rows r ? asDeclared(r, needed.deployment()) : "");
    }

    private String isThere(Needed needed) {
        return "BEGIN DECLARE EXIT HANDLER FOR SQLEXCEPTION SELECT " + undeployed(needed) + "; "
                + asking("SELECT CAST(count(*) AS STRING) FROM " + named(needed.what().table()) + " WHERE FALSE") + "END; ";
    }

    /** {@inheritDoc} Nowhere: it reads a file by its address alone. */
    @Override
    public String place(Sent file) {
        throw new IllegalArgumentException("the file " + file.file().name().only() + " is handed to the load: Databricks reads one"
                + " by its address, and lite sends it none");
    }

    /** {@inheritDoc} The turn is taken last, so that a batch refused leaves its ingest's number as it was: the number is
     *  one past what the turn is yet to change. */
    @Override
    public RenderedStatement whole(Batch batch) {
        return dialect.collectingRaises(() -> new RenderedStatement("BEGIN DECLARE " + NUMBER + " BIGINT; DECLARE " + ASKED
                + " STRING; " + Lane.all(batch.before()).stream().filter(Act.Found.class::isInstance).map(f -> "DECLARE "
                        + ((Act.Found) f).sent().checksum().name() + " STRING; ").collect(Collectors.joining())
                + acts(Lane.all(batch.before())) + "SET " + NUMBER + " = (" + dialect.renderInline(batch.number()) + ") + 1L; "
                + acts(Lane.all(batch.asked()))
                + "IF " + NUMBER + " IS NOT NULL THEN " + landed(batch) + dialect.render(batch.turn()) + " END IF; "
                + dialect.renderInline(batch.answer()) + "; END", List.of()));
    }

    /** What the batch does where it has a number: one statement a table it keeps, then one that records them all. */
    private String landed(Batch batch) {
        Map<String, SqlDdl.CreateTable> kept = new HashMap<>();
        Lane.all(batch.before()).stream().filter(Act.There.class::isInstance).map(t -> ((Act.There) t).needed().what()).filter(
                Deployed.Rows.class::isInstance).map(Deployed::table).forEach(t -> kept.put(t.table(), t));
        StringBuilder all = new StringBuilder();
        SqlDml.Update closes = null;
        for (Act act : Lane.all(batch.landed())) {
            SqlDml rows = act instanceof Act.Changed c ? c.rows() : null;
            if (closes == null && rows instanceof SqlDml.Update u) {
                closes = u;
            } else if (closes != null && rows instanceof SqlDml.InsertSelect i && closes.table().equals(i.table())) {
                all.append(merge(Objects.requireNonNull(kept.get(i.table())), closes, i));
                closes = null;
            } else if (closes == null && rows instanceof SqlDml.InsertSelect i) {
                all.append(dialect.render(i)).append(' ');
            } else {
                throw new IllegalStateException("a batch on Databricks does to a table's rows what one statement does: "
                        + act);
            }
        }
        if (closes != null) {
            throw new IllegalStateException("rows are closed and none are added: " + closes.table());
        }
        return all + batch.recorded().stream().map(r -> dialect.render(r) + " ").collect(Collectors.joining());
    }

    /** The rows {@code closes} ends and those {@code adds} brings, as one statement: each row the table keeps is told by
     *  its key, which the batch it came in is part of. */
    private String merge(SqlDdl.CreateTable table, SqlDml.Update closes, SqlDml.InsertSelect adds) {
        SqlDml.Update.Assignment ends = closes.assignments().getFirst();
        List<String> columns = adds.columns().stream().map(c -> dialect.ddlIdentifier(c, adds.quotedColumns().contains(c)))
                .toList();
        String ended = dialect.ddlIdentifier(ends.column(), false);
        String kept = dialect.ddlIdentifier(InItsText.own(closes.alias()), false);
        SqlSelect added = ((SqlSelect) adds.query()).withOrderBy(List.of());
        return "MERGE INTO " + named(table) + " AS " + KEPT + " USING (SELECT TRUE AS " + ADDS + ", " + OWN + "r.* FROM ("
                + dialect.renderInline(added) + ") AS " + OWN + "r UNION ALL SELECT FALSE, " + columns.stream().map(c ->
                        c.equalsIgnoreCase(ended) ? dialect.newWriter().expr(ends.value(), 0).text() : kept + "." + c)
                        .collect(Collectors.joining(", ")) + " FROM " + named(table) + " AS " + kept + " WHERE "
                + dialect.newWriter().expr(Objects.requireNonNull(closes.where()), 0).text() + ") AS " + CHANGES
                + " ON NOT " + CHANGES + "." + ADDS + table.columns().stream().filter(SqlDdl.Column::primaryKey).map(c -> {
                    String key = dialect.ddlIdentifier(c.name(), c.declaredQuoted());
                    return " AND " + KEPT + "." + key + " = " + CHANGES + "." + key;
                }).collect(Collectors.joining()) + " WHEN MATCHED THEN UPDATE SET " + ended + " = " + CHANGES + "." + ended
                + " WHEN NOT MATCHED THEN INSERT (" + String.join(", ", columns) + ") VALUES (" + columns.stream().map(c ->
                        CHANGES + "." + c).collect(Collectors.joining(", ")) + "); ";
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
            case Act.Together t -> throw new IllegalStateException("several files of a dataset are refused as they are planned");
            case Act.There t -> there(t.needed());
            case Act.Own o -> made(o.table());
            case Act.Asked a -> asking(dialect.renderInline(a.query()));
            case Act.Copied c -> throw new IllegalStateException("Databricks reads no file straight into a table it keeps");
            case Act.Changed c -> throw new IllegalStateException("a table's rows are changed once the batch has a number");
            case Act.Held h -> throw noViews();
            case Act.Waiting w -> throw noViews();
            case Act.Computed c -> throw noViews();
        };
    }

    private static IllegalStateException noViews() {
        return new IllegalStateException("a refresh is not planned for Databricks, where no view lands");
    }

    /** What {@code question} answers, asked for the refusal it may raise. */
    private static String asking(String question) {
        return "SET " + ASKED + " = (" + question + "); ";
    }

    /** {@code table} made where it is missing: only Unity Catalog's tables say a key. */
    private String made(SqlDdl.CreateTable table) {
        return dialect.render(new SqlDdl.CreateTable(table.schema(), table.table(), table.quoting(), table.columns().stream()
                .map(c -> new SqlDdl.Column(c.name(), c.declaredQuoted(), c.type(), c.notNull() || c.primaryKey(), false))
                .toList(), table.temporary(), table.ifNotExists())) + " ";
    }

    /** It has no list to ask: a conversion by a zone it has not is refused. */
    private String known(String zone) {
        return "BEGIN DECLARE EXIT HANDLER FOR SQLEXCEPTION SELECT " + raise(RaiseKind.TIME_ZONE_NOT_KNOWN, zone) + "; SET "
                + ASKED + " = CAST(to_utc_timestamp(TIMESTAMP '2000-01-01 00:00:00', " + literal(zone) + ") AS STRING); END; ";
    }

    /** The checksum of the one file at {@code sent}'s address, or null where that is a folder of several. Where nothing is
     *  there its reader says so itself; and it gives a file of no bytes no row. */
    private String itsChecksum(Sent sent) {
        return "(SELECT CASE WHEN count(*) <= 1 THEN coalesce(max(sha2(content, 256)), sha2('', 256)) END FROM read_files("
                + literal(address(sent)) + ", format => 'binaryFile', schema => 'path STRING, modificationTime TIMESTAMP, length"
                + " BIGINT, content BINARY'))";
    }

    private static String address(Sent sent) {
        return Objects.requireNonNull(sent.at()).url();
    }

    private String found(Sent sent) {
        String held = sent.checksum().name();
        return "SET " + held + " = " + itsChecksum(sent) + "; " + asking("SELECT CASE WHEN " + held + " IS NULL THEN "
                + raise(RaiseKind.FILE_NOT_THERE, sent.file().name()) + " END");
    }

    /** {@code file}, which is a CSV one: no other is planned to land here. */
    private static Delivered.Csv csv(Delivered file) {
        if (file instanceof Delivered.Csv csv) {
            return csv;
        }
        throw new IllegalStateException("its landing reads no file but a CSV one: " + file);
    }

    /** The lines of {@code sent}'s file, its values texts by their places from {@code c1}, and one that has more or fewer
     *  whole in {@link #LINE}. A line ends where a line feed does: told nothing, the reader would land a carriage return
     *  and a line feed inside a value as a line feed. */
    private String lines(Sent sent, boolean pastItsHeader) {
        Layout layout = csv(sent.file()).layout();
        String quote = literal(layout.quote() == null ? "" : String.valueOf(layout.quote()));
        return "read_files(" + literal(address(sent)) + ", format => 'csv', sep => " + literal(String.valueOf(
                layout.delimiter())) + ", quote => " + quote + ", escape => " + quote + ", lineSep => " + literal("\n")
                + ", multiLine => true, header => " + pastItsHeader + ", mode => 'PERMISSIVE', columnNameOfCorruptRecord => "
                + literal(LINE) + ", schema => " + literal(IntStream.rangeClosed(1, sent.columns().size()).mapToObj(i -> "c"
                        + i + " STRING, ").collect(Collectors.joining()) + LINE + " STRING") + ")";
    }

    /** The {@code i}th value of a line of {@code sent}, the last without the carriage return a line may end in. */
    private String cell(Sent sent, int i) {
        return i < sent.columns().size() ? "c" + i : "regexp_replace(c" + i + ", " + literal("\\r\\z") + ", '')";
    }

    /** A file that is read as one has its lines in their order: its header is the first of them. */
    private String header(Sent sent) {
        List<String> names = sent.columns().stream().map(SqlDdl.Column::name).toList();
        return asking("SELECT CASE WHEN count(CASE WHEN " + LINE + " IS NULL AND " + IntStream.rangeClosed(1, names.size())
                .mapToObj(i -> cell(sent, i) + " = " + literal(names.get(i - 1))).collect(Collectors.joining(" AND "))
                + " THEN 1 END) = 1 THEN NULL ELSE " + raise(RaiseKind.FILE_HEADER_DIFFERS, sent.file().name(),
                        String.join(", ", names)) + " END FROM (SELECT * FROM " + lines(sent, false) + " LIMIT 1)");
    }

    /** {@code s}'s rows converted into a table of the session's own, each with its digest where they are compared; and the
     *  batch refused where another file is at the address by now. */
    private String staged(Act.Staged s) {
        Sent sent = s.sent();
        Delivered.Csv file = csv(sent.file());
        Digest compared = s.digest();
        String digest = compared == null ? "" : ", " + md5(compared.of()) + " AS " + name(compared.column());
        List<String> values = new ArrayList<>();
        for (int i = 1; i <= sent.columns().size(); i++) {
            SqlDdl.Column c = sent.columns().get(i - 1);
            String value = value(c, "NULLIF(" + cell(sent, i) + ", '')", file);
            values.add((i > 1 ? value : either(LINE + " IS NULL", value, c, raise(RaiseKind.FILE_ROW_WIDTH_DIFFERS,
                    file.name()))) + " AS " + name(c));
        }
        return (digest.contains(DIGITS) ? "CREATE OR REPLACE TEMPORARY FUNCTION " + DIGITS + "(x DOUBLE) RETURNS STRING LANGUAGE"
                + " PYTHON AS $$ return None if x is None else '%.16e' % (x + 0.0) $$; " : "")
                + "CREATE OR REPLACE TEMPORARY TABLE " + dialect.storedName(sent.as(), false) + mapped(sent.columns())
                + " AS SELECT " + OWN + "v.*"
                + digest + " FROM (SELECT " + String.join(", ", values) + " FROM " + lines(sent, file.layout().named())
                + ") AS " + OWN + "v; " + asking("SELECT CASE WHEN " + itsChecksum(sent) + " IS DISTINCT FROM "
                        + sent.checksum().name() + " THEN " + raise(RaiseKind.FILE_REPLACED, file.name()) + " END");
    }

    /** {@code c}'s value from its text, an empty one none: what its conversion takes that the file should not hold is
     *  refused first, and what it does not take is refused by the file and the column, which its own words name neither
     *  of. */
    private String value(SqlDdl.Column c, String text, Delivered.Csv file) {
        String value = fromText(c, text, file);
        if (value == null) {
            value = switch (c.type()) {
                case SqlDdl.ColumnType.Sized s -> throw new IllegalStateException("a text of a size is checked: " + c.name());
                case SqlDdl.ColumnType.Scaled s -> converted(c, text, file, NUMBER);
                case SqlDdl.ColumnType.Plain p -> switch (p.kind()) {
                    case VARCHAR -> text;
                    case FLOAT, DOUBLE, REAL -> converted(c, text, file, NUMBER);
                    case BIT -> converted(c, text, file, TRUTH);
                    case BIGINT -> whole(c, text, file, Long.MIN_VALUE, Long.MAX_VALUE);
                    case INTEGER -> whole(c, text, file, Integer.MIN_VALUE, Integer.MAX_VALUE);
                    case SMALLINT -> whole(c, text, file, Short.MIN_VALUE, Short.MAX_VALUE);
                    case TINYINT -> whole(c, text, file, Byte.MIN_VALUE, Byte.MAX_VALUE);
                    case JSON -> document(c, text, file);
                    case DATE, TIMESTAMP, TIME, TIMESTAMP_NS, TIMESTAMP_FINEST, OTHER, DISTINCT, ARRAY, OBJECT ->
                            throw new IllegalStateException("no dataset has a column of the type " + p.kind());
                };
            };
        }
        if (writtenAsText(c)) {
            // its reader puts this character where a byte is no UTF-8
            value = either(text + " IS NULL OR NOT contains(" + text + ", " + literal("\uFFFD") + ")", value, c, file,
                    RaiseKind.FILE_DATE_WRITTEN_OTHERWISE, "UTF-8 text");
        }
        return c.primaryKey() || c.notNull() ? either(text + " IS NOT NULL", value, c, file, RaiseKind.FILE_VALUE_MISSING)
                : value;
    }

    private String converted(SqlDdl.Column c, String text, Delivered.Csv file, String words) {
        String as = "cast(" + text + " AS " + dialect.ddlType(c.type()) + ")";
        return either(text + " IS NULL OR try_" + as + " IS NOT NULL", as, c, file, RaiseKind.FILE_DATE_WRITTEN_OTHERWISE,
                words);
    }

    private String whole(SqlDdl.Column c, String text, Delivered.Csv file, long least, long most) {
        // the least of all is written as no literal is: a minus before a number too large to be one
        return either(text + " IS NULL OR " + matches(text, "^ *[+-]?[0-9]+ *$") + " AND try_cast(" + text
                + " AS DECIMAL(38, 0)) BETWEEN " + least + "BD AND " + most + "BD", "cast(" + text + " AS "
                + dialect.ddlType(c.type()) + ")", c, file, RaiseKind.FILE_NUMBER_NOT_WHOLE);
    }

    /** Its reader of documents refuses a space beside one that is no object and no list. */
    private String document(SqlDdl.Column c, String text, Delivered.Csv file) {
        String document = "btrim(" + text + ", " + literal(" \t\r\n") + ")";
        return either(text + " IS NULL OR try_parse_json(" + document + ") IS NOT NULL", "parse_json(" + document + ")", c,
                file, RaiseKind.FILE_DOCUMENT_NOT_KEPT);
    }

    /** {@inheritDoc} An ordinary table has no catalog a query asks: a row it has not says each column's name and type, a
     *  text's size left out. */
    @Override
    String columnsOf(SqlDdl.CreateTable table) {
        if (table.temporary()) {
            return "SELECT col1 AS name, col2 AS type, '' AS keyed, col3 AS place FROM VALUES " + IntStream.range(0,
                    table.columns().size()).mapToObj(i -> "(" + literal(table.columns().get(i).name().toLowerCase(
                            Locale.ROOT)) + ", " + literal(described(table.columns().get(i).type())) + ", " + (i + 1) + ")")
                    .collect(Collectors.joining(", "));
        }
        return "SELECT lower(left(f, length(f) - length(substring_index(f, ':', -1)) - 1)) AS name, substring_index(f, ':',"
                + " -1) AS type, '' AS keyed FROM (SELECT explode(split(substring(d, 8, length(d) - 8), " + literal("(?<=:(?:" + KINDS + ")),")
                + ")) AS f FROM (SELECT typeof(struct(k.*)) AS d FROM (SELECT 1 AS o) LEFT JOIN " + named(table)
                + " AS k ON FALSE))";
    }

    private String described(SqlDdl.ColumnType type) {
        return switch (type) {
            case SqlDdl.ColumnType.Sized s -> "string";
            case SqlDdl.ColumnType.Scaled s -> "decimal(" + s.precision() + "," + s.scale() + ")";
            case SqlDdl.ColumnType.Plain p -> switch (p.kind()) {
                case INTEGER -> "int";
                case REAL -> "float";
                case BIGINT, SMALLINT, TINYINT, FLOAT, DOUBLE, BIT, DATE, TIMESTAMP, VARCHAR, JSON ->
                        dialect.ddlType(p).toLowerCase(Locale.ROOT);
                case TIME, TIMESTAMP_NS, TIMESTAMP_FINEST, OTHER, DISTINCT, ARRAY, OBJECT ->
                        throw new IllegalStateException("no dataset has a column of the type " + p.kind());
            };
        };
    }

    @Override
    String line(List<String> texts) {
        return "concat(" + texts.stream().map(t -> "coalesce(" + t + ", '')").collect(Collectors.joining(", ',', ")) + ")";
    }

    @Override
    String asText(SqlDdl.Column c) {
        return c.type() instanceof SqlDdl.ColumnType.Plain p && p.kind() == SqlDdl.ColumnType.Kind.JSON
                ? "to_json(" + name(c) + ")" : "CAST(" + name(c) + " AS STRING)";
    }

    /** {@inheritDoc} By a function of the session's own: its own formats write a double in fewer digits. */
    @Override
    String digits(String x) {
        return DIGITS + "(" + x + ")";
    }

    /** {@inheritDoc} Its {@code $} is also before a line's end that is the text's last. */
    @Override
    String matches(String text, String pattern) {
        return text + " RLIKE " + literal(pattern.replaceAll("\\$$", "\\\\z"));
    }

    /** {@inheritDoc} It reads a time of day with its seconds alone where an offset follows. */
    @Override
    String iso(String text, boolean day, boolean tells, Delivered file) {
        return day ? "try_cast(" + text + " AS DATE)" : "try_cast(regexp_replace(" + text + ", "
                + literal("([ T][0-9]{2}:[0-9]{2})($|[Z+-])") + ", '$1:00$2') AS TIMESTAMP)";
    }

    /** {@inheritDoc} It takes the first: the offset of a day later, where the clock then shows this time, tells the
     *  second. */
    @Override
    String inUtc(String value, String zone) {
        String first = "to_utc_timestamp(" + value + ", " + zone + ")";
        String later = "to_utc_timestamp(" + value + " + INTERVAL 1 DAY, " + zone + ") - INTERVAL 1 DAY";
        return "CASE WHEN from_utc_timestamp(" + later + ", " + zone + ") = " + value + " THEN greatest(" + first + ", " + later
                + ") ELSE " + first + " END";
    }

    @Override
    String read(String text, List<Field> format, Delivered file) {
        return "try_to_timestamp(" + text + ", " + words(format) + ")";
    }

    @Override
    String write(String value, List<Field> format) {
        return "date_format(" + value + ", " + words(format) + ")";
    }

    @Override
    String bare(String word) {
        return word.substring(0, 1);
    }
}
