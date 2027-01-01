// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.DateFmt;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Postgres's {@link BatchLanding}: the file's bytes are sent to its reader ({@code COPY}), whose {@code HEADER match}
 *  is Postgres 15's. */
final class PostgresBatchLanding extends LandingInSteps {

    /** What sets lite's locks apart from any other program's in the database. */
    private static final long LOCKS = 7417001;

    PostgresBatchLanding(Postgres dialect) {
        super(dialect);
    }

    /** {@inheritDoc} Held to the transaction's end. */
    @Override
    public List<String> locks(String ingest) {
        return List.of("SELECT pg_advisory_xact_lock(hashtextextended(" + literal(ingest) + ", " + LOCKS + "))");
    }

    /** {@inheritDoc} One for the whole database: Postgres refuses one of two transactions that make the same table at once,
     *  {@code IF NOT EXISTS} or not. */
    @Override
    public List<String> locksADeploy() {
        return List.of("SELECT pg_advisory_xact_lock(" + LOCKS + ")");
    }

    @Override
    String isThere(SqlDdl.CreateTable table) {
        return "(" + there(table) + " IS NOT NULL)";
    }

    /** {@inheritDoc} The current rows have an index of their own: among many versions they are few. It is made on
     *  {@code model}, which {@code table} is made like: a statement of its own would lock {@code table} at every deploy,
     *  the index there already or not. */
    @Override
    public List<String> making(SqlDdl.CreateTable table, SqlDdl.CreateTable model, @Nullable OpenRows open) {
        List<String> all = new ArrayList<>(List.of(modelled(model)));
        if (open != null) {
            SqlDdl.Column until = open.until();
            all.add("CREATE INDEX ON " + named(model) + " ("
                    + Stream.concat(until == null ? Stream.<SqlDdl.Column>empty() : Stream.of(until), open.key().stream())
                    .map(this::declared).collect(Collectors.joining(", ")) + ") WHERE " + declared(open.closedBy()) + " = "
                    + open.never());
            if (until != null) {
                // few of the rows with no end are current, which it takes for as many as in any others otherwise
                all.add("CREATE STATISTICS (mcv) ON " + declared(open.closedBy()) + ", " + declared(until) + " FROM "
                        + named(model));
            }
        }
        all.add(unless(there(table), "CREATE TABLE " + named(table) + " (LIKE " + named(model) + " INCLUDING ALL);"));
        return List.copyOf(all);
    }

    /** {@inheritDoc} One statement, which changes nothing and waits for nobody where no table lacks any: an ingest's batches
     *  read its tables only once they hold its lock ({@link #locks}), so one that waits for that sees the column. */
    @Override
    public List<String> growing(List<String> ingests, List<Deployed.Rows> tables) {
        List<Deployed.Rows> able = tables.stream().filter(t -> !t.grows().isEmpty()).toList();
        if (able.isEmpty()) {
            return List.of();
        }
        String asks = able.stream().map(t -> "(" + literal(named(t.table())) + ", ARRAY[" + t.grows().stream().map(c -> literal(
                c.declaredQuoted() ? c.name() : c.name().toLowerCase(Locale.ROOT))).collect(Collectors.joining(", ")) + "])")
                .collect(Collectors.joining(", "));
        return List.of("DO " + literal("DECLARE lacking TEXT[] := ARRAY(SELECT t FROM (VALUES " + asks + ") a(t, columns) WHERE"
                + " EXISTS (SELECT 1 FROM unnest(columns) c WHERE NOT EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid ="
                + " to_regclass(t) AND attname = c AND NOT attisdropped))); BEGIN IF cardinality(lacking) > 0 THEN "
                + ingests.stream().sorted().flatMap(i -> locks(i).stream()).map(l -> l.replaceFirst("SELECT", "PERFORM") + "; ")
                        .collect(Collectors.joining())
                + able.stream().map(t -> "IF " + literal(named(t.table())) + " = ANY (lacking) THEN ALTER TABLE " + named(
                        t.table()) + " " + t.grows().stream().map(c -> "ADD COLUMN IF NOT EXISTS " + typed(c)).collect(
                                Collectors.joining(", ")) + "; END IF; ").collect(Collectors.joining())
                + "END IF; END"));
    }

    /** {@inheritDoc} It guesses how many rows a new table of the session's own has until it is told to count them. */
    @Override
    public List<String> counted(SqlDdl.CreateTable temporary) {
        return List.of("ANALYZE " + named(temporary));
    }

    @Override
    public String whereMissing(SqlDdl what) {
        return unless(what instanceof SqlDdl.CreateSchema s ? "to_regnamespace(" + literal(dialect.storedName(s.schema(),
                s.quoted())) + ")" : there((SqlDdl.CreateTable) what), dialect.render(what));
    }

    private String there(SqlDdl.CreateTable table) {
        return "to_regclass(" + literal(named(table)) + ")";
    }

    private String unless(String there, String making) {
        return "DO " + literal("BEGIN IF " + there + " IS NULL THEN " + making + " END IF; END");
    }

    /** {@inheritDoc} Its key is added once it is filled, as a file's is. */
    @Override
    public List<RenderedStatement> staged(SqlDdl.CreateTable staged, @Nullable Digest digest, SqlDdl.CreateTable rows,
            String view) {
        List<SqlDdl.Column> columns = staged.columns();
        List<RenderedStatement> all = new ArrayList<>(List.of(plain("CREATE TEMPORARY TABLE " + named(staged) + " ("
                + (digest == null ? columns.stream() : Stream.concat(columns.stream(), Stream.of(digest.column()))).map(c ->
                        name(c) + " " + dialect.ddlType(c.type())).collect(Collectors.joining(", ")) + ")"),
                dialect.collectingRaises(() -> plain("INSERT INTO " + named(staged) + " SELECT v.*" + (digest == null ? ""
                        : ", " + md5(digest.of())) + " FROM (" + typed(staged, rows, view) + " OFFSET 0) v"))));
        String key = columns.stream().filter(SqlDdl.Column::primaryKey).map(this::name).collect(Collectors.joining(", "));
        if (!key.isEmpty()) {
            all.add(plain("ALTER TABLE " + named(staged) + " ADD PRIMARY KEY (" + key + ")"));
        }
        return List.copyOf(all);
    }

    private String declared(SqlDdl.Column c) {
        return dialect.ddlIdentifier(c.name(), c.declaredQuoted());
    }

    @Override
    public String defaultSchema() {
        return "public";
    }

    /** {@inheritDoc} Postgres's own limit, {@code NAMEDATALEN} less its end mark. */
    @Override
    public int longestName() {
        return 63;
    }

    @Override
    String columnsOf(SqlDdl.CreateTable table) {
        return "SELECT CAST(attname AS TEXT) AS name, format_type(atttypid, atttypmod) AS type, CASE WHEN EXISTS (SELECT 1"
                + " FROM pg_index k WHERE k.indrelid = attrelid AND k.indisprimary AND attnum = ANY (k.indkey)) THEN 'key' ELSE"
                + " '' END AS keyed, attnum AS place FROM pg_attribute WHERE attrelid = to_regclass(" + literal(named(table))
                + ") AND attnum > 0 AND NOT attisdropped";
    }

    @Override
    public @Nullable String noParquet() {
        return "which a Postgres database's own reader does not read";
    }

    @Override
    public boolean keepsBusinessDates() {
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
        return "E' \\t\\n\\r'";
    }

    /** {@inheritDoc} Its {@code COPY} leaves out one, until version 18. */
    @Override
    public int mostHeaderLines() {
        return 1;
    }

    /** The file as it is written: each value that is not yet its column's type, a text. */
    private static final String READ = "__read";

    /** The column of {@link #READ} that numbers its rows, as they are copied. */
    private static String numbered(Delivered file) {
        return isByRow(file) ? ", " + ROW + " BIGINT GENERATED ALWAYS AS IDENTITY" : "";
    }

    /** {@link #READ}'s rows, texts, each with the line it begins on: no line of the file is passed by. */
    private static String byLine(Delivered.Csv file, List<SqlDdl.Column> columns, List<String> cells) {
        String breaks = cells.stream().map(c -> "coalesce(length(" + c + ") - length(replace(" + c + ", chr(10), '')), 0)").collect(
                Collectors.joining(" + "));
        return "(SELECT *, " + headerLines(file, file.names(columns)) + " + " + ROW + " + coalesce(sum(" + breaks + ") OVER (ORDER BY "
                + ROW + " ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING), 0) AS " + LINE + " FROM " + READ + ") r";
    }

    /** {@code c}'s number or truth of the text {@code file} has for it: its {@code COPY} refuses one that is none in words of
     *  its own. */
    private String number(SqlDdl.Column c, Delivered.Csv file) {
        String type = dialect.ddlType(c.type());
        String value = "CAST(" + name(c) + " AS " + type + ")";
        String holds = "CASE WHEN " + name(c) + " IS NULL THEN true WHEN pg_input_is_valid(" + name(c) + ", " + literal(type)
                + ") THEN " + (c.type() instanceof SqlDdl.ColumnType.Scaled ? value + " <> 'NaN'" : "true") + " ELSE false END";
        boolean whole = c.type() instanceof SqlDdl.ColumnType.Plain p && switch (p.kind()) {
            case BIGINT, INTEGER, SMALLINT, TINYINT -> true;
            case VARCHAR, FLOAT, DOUBLE, REAL, BIT, DATE, TIMESTAMP, JSON, TIME, TIMESTAMP_NS, TIMESTAMP_FINEST, OTHER, DISTINCT,
                    ARRAY, OBJECT -> false;
        };
        return whole ? either(holds, value, c, file, RaiseKind.FILE_NUMBER_NOT_WHOLE) : either(holds, value, c, file,
                RaiseKind.FILE_DATE_WRITTEN_OTHERWISE, words(c));
    }

    /** What its {@code COPY}, which always has a quote, is told the quote is where a file has none: a character no text
     *  file holds but as the one that parts its values, and a file that does hold it is refused as its bytes are sent
     *  ({@code exec.PostgresCells}, which works it out the same way). */
    private static char noQuote(char delimiter) {
        return delimiter == '\u0001' ? '\u0002' : '\u0001';
    }

    /** {@inheritDoc} The file is copied into a table of its own, its columns written as the header must write them, and
     *  its rows are converted into {@code staged} from there, whose key is made last: a key is of what the table keeps,
     *  and one pass is quicker than a row at a time. {@code OFFSET 0} keeps Postgres from working a conversion out again for
     *  the digest. A decimal column would keep {@code NaN}, which no reader of it can answer: refused. */
    @Override
    public Staging staging(SqlDdl.CreateTable staged, @Nullable Digest digest, Delivered delivered) {
        if (delivered instanceof Delivered.Json json) {
            return json(staged, digest, json);
        }
        if (!(delivered instanceof Delivered.Csv file)) {
            throw new IllegalStateException("its reader reads no file but a CSV one and a JSON one: " + delivered);
        }
        List<SqlDdl.Column> columns = staged.columns();
        List<String> read = new ArrayList<>();
        Reading.FromTheSession reading = dialect.collectingSites(() -> {
            List<String> values = new ArrayList<>();
            List<String> cells = file.cells(columns).stream().map(n -> dialect.ddlIdentifier(n, true)).toList();
            cells.forEach(n -> read.add(n + " TEXT"));
            for (SqlDdl.Column c : columns) {
                int place = file.cell(c, columns);
                if (place < 0) {
                    values.add(none(c));
                    continue;
                }
                String cell = trimmed(c, name(c), file);
                String value = fromText(c, cell, file);
                if (value == null && isByRow(file) && !isText(c)) {
                    value = number(c, file);
                }
                read.set(place, name(c) + " " + (value != null ? "TEXT" : dialect.ddlType(c.type()))
                        + (value == null && c.type() instanceof SqlDdl.ColumnType.Scaled ? " CHECK (" + name(c) + " <> 'NaN')" : "")
                        + (isByRow(file) ? "" : dialect.ddlNullability(c.primaryKey() || c.notNull())));
                values.add((isByRow(file) ? must(c, cell, value == null ? cell : value, file) : value == null ? cell : value)
                        + " AS " + name(c));
            }
            List<String> then = new ArrayList<>(List.of("INSERT INTO " + named(staged) + " SELECT v.*"
                    + (digest == null ? "" : ", " + md5(digest.of())) + " FROM (SELECT " + String.join(", ", values)
                    + " FROM " + (isByRow(file) ? byLine(file, columns, cells) : READ) + " OFFSET 0) v"));
            String key = columns.stream().filter(SqlDdl.Column::primaryKey).map(this::name)
                    .collect(Collectors.joining(", "));
            if (!key.isEmpty()) {
                then.add("ALTER TABLE " + named(staged) + " ADD PRIMARY KEY (" + key + ")");
            }
            then.add("DROP TABLE " + READ);
            Layout layout = file.layout();
            return new Reading.FromTheSession("COPY " + READ + " (" + String.join(", ", cells) + ") FROM STDIN WITH (FORMAT csv,"
                    + " HEADER " + (layout.named()
                    ? file.header() == null ? "match" : "true" : layout.header() == 1 ? "true" : "false") + ", DELIMITER "
                    + literal(String.valueOf(layout.delimiter())) + ", QUOTE " + literal(String.valueOf(layout.quote() == null
                            ? noQuote(layout.delimiter()) : layout.quote())) + (layout.escape() == null ? "" : ", ESCAPE "
                                    + literal(String.valueOf(layout.escape()))) + ", FORCE_NULL ("
                    + String.join(", ", cells) + "))", then, List.of());
        }, (made, sites) -> new Reading.FromTheSession(made.statement(), made.then(), sites));
        return new Staging(List.of("CREATE TEMPORARY TABLE " + READ + " (" + String.join(", ", read) + numbered(file) + ")",
                "CREATE TEMPORARY TABLE " + named(staged) + " (" + (digest == null ? columns.stream()
                        : Stream.concat(columns.stream(), Stream.of(digest.column()))).map(c -> name(c) + " "
                                + dialect.ddlType(c.type())).collect(Collectors.joining(", ")) + ")"), reading);
    }

    /** A JSON file's lines are copied whole into a table of their own, and its rows are made from there by its JSON
     *  functions: of a line that is no JSON nothing is asked but that. A member is read as its text, a number's as it
     *  is written and a text's as what it holds, so a text that writes a number is converted as that number is. Its
     *  document keeps the last of two members of one name, so a line with an object that has one is refused: the text
     *  is asked, in one more reading of it. */
    private Staging json(SqlDdl.CreateTable staged, @Nullable Digest digest, Delivered.Json file) {
        List<SqlDdl.Column> columns = staged.columns();
        Reading.FromTheSession reading = dialect.collectingSites(() -> {
            List<String> values = new ArrayList<>();
            for (SqlDdl.Column c : columns) {
                String member = "j -> " + literal(c.name());
                String kind = "jsonb_typeof(" + member + ")";
                String text = "j ->> " + literal(c.name());
                String none = kind + " IS NULL OR " + kind + " = 'null'";
                String type = dialect.ddlType(c.type());
                String number = "CASE " + kind + " WHEN 'number' THEN true WHEN 'string' THEN " + matches(text, JSON_NUMBER)
                        + " ELSE false END";
                String value;
                if (writtenAsText(c)) {
                    value = member(c, file, none, kind + " = 'string'", ofText(c, text, file));
                } else if (c.type() instanceof SqlDdl.ColumnType.Scaled) {
                    value = member(c, file, none, number, "CAST(" + text + " AS " + type + ")");
                } else {
                    value = switch (((SqlDdl.ColumnType.Plain) c.type()).kind()) {
                        case BIGINT -> whole(c, file, none, number, text, Long.MIN_VALUE, Long.MAX_VALUE);
                        case INTEGER -> whole(c, file, none, number, text, Integer.MIN_VALUE, Integer.MAX_VALUE);
                        case SMALLINT -> whole(c, file, none, number, text, Short.MIN_VALUE, Short.MAX_VALUE);
                        case TINYINT -> whole(c, file, none, number, text, Byte.MIN_VALUE, Byte.MAX_VALUE);
                        case FLOAT, DOUBLE, REAL -> member(c, file, none, number, "CAST(" + text + " AS " + type + ")");
                        case BIT -> member(c, file, none, "CASE " + kind + " WHEN 'boolean' THEN true WHEN 'string' THEN "
                                + text + " IN ('true', 'false') ELSE false END", "CAST(" + text + " AS " + type + ")");
                        case JSON -> member(c, file, none, "true", "CAST(" + member + " AS " + type + ")");
                        case DATE, TIMESTAMP, VARCHAR, TIME, TIMESTAMP_NS, TIMESTAMP_FINEST, OTHER, DISTINCT, ARRAY, OBJECT ->
                                throw new IllegalStateException("no member is read as " + type);
                    };
                }
                if (values.isEmpty()) {
                    value = "CASE WHEN j IS NULL OR line IS NOT JSON OBJECT WITH UNIQUE KEYS THEN " + typed(raise(
                            RaiseKind.FILE_LINE_NOT_AN_OBJECT, file.name()), c) + " ELSE " + value + " END";
                }
                values.add(value + " AS " + name(c));
            }
            List<String> then = new ArrayList<>(List.of(named(columns, file)));
            Deleted deleted = file.deleted();
            if (deleted != null && deleted.unnamed() != null) {
                then.add("INSERT INTO " + named(deleted.unnamed().table()) + " SELECT " + literal(deleted.field()) + ", "
                        + deleted.unnamed().place() + ", 0 WHERE EXISTS (" + OBJECTS + ") AND NOT EXISTS (" + OBJECTS
                        + " AND jsonb_exists(j, " + literal(deleted.field()) + "))");
            }
            then.add("INSERT INTO " + named(staged) + " SELECT v.*"
                    + (digest == null ? "" : ", " + md5(digest.of())) + " FROM (SELECT " + String.join(", ", values)
                    + " FROM (SELECT line, " + (isByRow(file) ? ROW + " AS " + LINE + ", " : "") + "CASE WHEN pg_input_is_valid(line, 'jsonb') THEN CAST(line AS JSONB) END AS j FROM "
                    + READ + " WHERE line ~ '[^ \\t\\r\\n]' OFFSET 0) r OFFSET 0) v");
            String key = columns.stream().filter(SqlDdl.Column::primaryKey).map(this::name)
                    .collect(Collectors.joining(", "));
            if (!key.isEmpty()) {
                then.add("ALTER TABLE " + named(staged) + " ADD PRIMARY KEY (" + key + ")");
            }
            then.add("DROP TABLE " + READ);
            return new Reading.FromTheSession("COPY " + READ + " (line) FROM STDIN WITH (FORMAT csv, HEADER false, DELIMITER "
                    + literal(String.valueOf(LINES.delimiter())) + ", QUOTE " + literal(String.valueOf(noQuote(
                            LINES.delimiter()))) + ")", then, List.of());
        }, (made, sites) -> new Reading.FromTheSession(made.statement(), made.then(), sites));
        return new Staging(List.of("CREATE TEMPORARY TABLE " + READ + " (line TEXT" + numbered(file) + ")",
                "CREATE TEMPORARY TABLE " + named(staged) + " (" + Stream.concat(columns.stream().map(c -> name(c) + " "
                        + dialect.ddlType(c.type()) + dialect.ddlNullability(c.primaryKey() || c.notNull())),
                        digest == null ? Stream.of() : Stream.of(name(digest.column()) + " " + dialect.ddlType(
                                digest.column().type()))).collect(Collectors.joining(", ")) + ")"), reading);
    }

    /** The lines of a JSON file that are objects, each as {@code j}. */
    private static final String OBJECTS = "SELECT 1 FROM (SELECT CASE WHEN pg_input_is_valid(line, 'jsonb') THEN CAST(line AS"
            + " JSONB) END AS j FROM " + READ + " OFFSET 0) r WHERE jsonb_typeof(j) = 'object'";

    /** What refuses a JSON {@code file} of which no line has a member of one of {@code columns}' names: each is looked for
     *  until a line has it, the first as a rule. */
    private String named(List<SqlDdl.Column> columns, Delivered.Json file) {
        String lines = OBJECTS;
        Deleted deleted = file.deleted();
        if (deleted != null) {
            lines += " AND coalesce(j ->> " + literal(deleted.field()) + " NOT IN (" + deleted.values().stream().map(
                    this::literal).collect(Collectors.joining(", ")) + "), true)";
        }
        StringBuilder named = new StringBuilder("SELECT CASE WHEN NOT EXISTS (").append(lines).append(") THEN NULL");
        for (SqlDdl.Column c : columns) {
            String lacks = lacks(file, c);
            if (lacks != null) {
                named.append(" WHEN NOT EXISTS (").append(lines).append(" AND jsonb_exists(j, ").append(literal(c.name()))
                        .append(")) THEN ").append(lacks);
            }
        }
        return named.append(" END").toString();
    }

    /** A JSON file's number as {@code c}'s whole one, where its {@code text} {@code writes} one: its value whole, however
     *  it is written, and of the column's size. */
    private String whole(SqlDdl.Column c, Delivered.Json file, String none, String writes, String text, long least,
            long most) {
        String number = "CAST(" + text + " AS NUMERIC)";
        return member(c, file, none, "CASE WHEN " + writes + " THEN " + number + " = trunc(" + number + ") AND " + number
                + " BETWEEN " + least + " AND " + most + " ELSE false END", "CAST(" + number + " AS "
                        + dialect.ddlType(c.type()) + ")");
    }

    @Override
    String line(List<String> texts) {
        return "array_to_string(ARRAY[" + String.join(", ", texts) + "], ',', '')";
    }

    /** {@inheritDoc} Its {@code to_char} writes a sign or a space first, and the three that are no number all alike. */
    @Override
    String digits(String x) {
        return "CASE " + x + " WHEN 'NaN' THEN 'nan' WHEN 'Infinity' THEN 'inf' WHEN '-Infinity' THEN '-inf' ELSE"
                + " ltrim(to_char(" + x + " + 0, '9.9999999999999999EEEE')) END";
    }

    @Override
    String matches(String text, String pattern) {
        return text + " ~ '" + pattern + "'";
    }

    @Override
    String read(String text, List<Field> format, Delivered file) {
        return "(to_timestamp(" + text + ", " + words(format) + ") AT TIME ZONE 'UTC')";
    }

    /** {@inheritDoc} Whether it can read a text it is asked of its own form of one alone, so a text in a file's format is put in
     *  that form. */
    @Override
    @Nullable String converts(String text, boolean day, @Nullable List<Field> format, Delivered file) {
        if (!isByRow(file)) {
            return null;
        }
        if (format == null) {
            return "pg_input_is_valid(" + text + ", " + (day ? "'date'" : "'timestamptz'") + ")";
        }
        StringBuilder form = new StringBuilder("^");
        Map<DateFmt, Integer> places = new HashMap<>();
        for (Field f : format) {
            form.append(form(f));
            if (!(f.part() instanceof DateFmt.Text)) {
                places.put(f.part(), places.size() + 1);
            }
        }
        String month = place(places, DateFmt.Part.MONTH2, DateFmt.Part.MONTH_ABBREV, DateFmt.Part.MONTH_NAME);
        String hour = place(places, DateFmt.Part.HOUR2, DateFmt.Part.HOUR12);
        String minute = place(places, DateFmt.Part.MIN2);
        String second = place(places, DateFmt.Part.SEC2);
        String part = place(places, DateFmt.Part.SUBSEC_MIN, DateFmt.Part.SUBSEC_MICRO, DateFmt.Part.SUBSEC_NANO);
        String half = place(places, DateFmt.Part.AMPM);
        String its = place(places, DateFmt.Part.YEAR4) + "-" + month + "-" + place(places, DateFmt.Part.DAY2)
                + (hour.isEmpty() ? "" : " " + hour + ":" + (minute.isEmpty() ? "00" : minute) + (second.isEmpty() ? "" : ":"
                        + second) + (part.isEmpty() ? "" : "." + part) + (half.isEmpty() ? "" : " " + half));
        String pattern = literal(form.append("$").toString());
        return text + " ~* " + pattern + " AND pg_input_is_valid(regexp_replace(" + text + ", " + pattern + ", " + literal(its)
                + ", 'i'), 'timestamp')";
    }

    /** Where a pattern finds the one of {@code parts} a format has, as its replacement writes it; nothing where it has none. */
    private static String place(Map<DateFmt, Integer> places, DateFmt.Part... parts) {
        return Stream.of(parts).filter(places::containsKey).map(p -> "\\" + places.get(p)).collect(Collectors.joining());
    }

    /** The pattern of the texts {@code f} writes, in capitals or not. */
    private static String form(Field f) {
        String zero = f.bare() ? "" : "0";
        return switch (f.part()) {
            case DateFmt.Text t -> t.s().replace(".", "[.]");
            case DateFmt.Part p -> switch (p) {
                case YEAR4 -> "([0-9]{4})";
                case MONTH2 -> "(" + zero + "[1-9]|1[0-2])";
                case DAY2 -> "(" + zero + "[1-9]|[12][0-9]|3[01])";
                case HOUR2 -> "(" + zero + "[0-9]|1[0-9]|2[0-3])";
                case HOUR12 -> "(" + zero + "[1-9]|1[0-2])";
                case MIN2, SEC2 -> "([0-5][0-9])";
                case SUBSEC_MIN -> "([0-9]{3})";
                case SUBSEC_MICRO -> "([0-9]{6})";
                case SUBSEC_NANO -> "([0-9]{9})";
                case MONTH_ABBREV -> "(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)";
                case MONTH_NAME -> "(January|February|March|April|May|June|July|August|September|October|November|December)";
                case AMPM -> "([AP]M)";
                case WEEKDAY_NAME, HOUR12_NOPAD -> throw new IllegalStateException("no file's format says a " + p);
            };
        };
    }

    @Override
    String write(String value, List<Field> format) {
        return "to_char(" + value + ", " + words(format) + ")";
    }

    @Override
    String bare(String word) {
        return "FM" + word;
    }
}
