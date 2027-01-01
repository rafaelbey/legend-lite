// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.DateFmt;
import com.legend.sql.NameQuoting;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** BigQuery's {@link BatchLanding}: each file is loaded, by a job of the session's own, into a table there whose columns
 *  are texts, its header one of its rows, and a statement converts them. A text takes as long as its statements, each
 *  change of a table a second, so it has few; and it is billed for what its statements read, so each says of a table it
 *  keeps what it can leave alone. */
final class BigQueryBatchLanding extends LandingInOneText {

    private static final String DIGITS = "`lite_digits`";

    /** The text's own names, which no column a dataset may have is read for ({@link #namesItsOwn}): the batch's number,
     *  whether a table is missing, what a question answers, what a refusal said, and what its files' rows are among. */
    private static final String OWN = "__";
    private static final String NUMBER = OWN + "n";
    private static final String ASKED = OWN + "asked";
    private static final String SAID = OWN + "said";
    private static final String AMONG = OWN + "among";

    /** The most values a list of them is worked out of, and the most bytes that all a text's lists hold together, each
     *  value counted as its text and what BigQuery keeps beside it: a variable of a text holds a megabyte, of which this
     *  is half. */
    private static final int LISTED = 2000;
    private static final int LISTED_ROOM = 512 * 1024;
    private static final int LISTED_BESIDE = 64;

    private final InItsText text;

    BigQueryBatchLanding() {
        this(new InItsText());
    }

    private BigQueryBatchLanding(InItsText text) {
        super(text);
        this.text = text;
    }

    /** The dialect a batch's text is written in. */
    private static final class InItsText extends BigQuery {

        /** What the text works out once of its files' rows, each a member of {@link #AMONG} by its place from 1. */
        private final List<Worked> among = new ArrayList<>();

        /** One of them: a value by itself, or, where {@code from} is given, the list of the values that has of it. */
        private record Worked(String value, @Nullable String from) {
        }

        /** The columns of each table of the session's own that holds a file's rows, by its name. */
        private final Map<String, List<SqlDdl.Column>> staged = new HashMap<>();

        /** The rows of a file that the query being written reads, innermost last: the name they are read by, and their
         *  columns. */
        private final Deque<Map.Entry<String, List<SqlDdl.Column>>> reading = new ArrayDeque<>();

        /** The words, in any case, that every database here reads as true and as false. */
        private static final List<String> TRUE = List.of("true", "t", "yes", "y", "1");
        private static final List<String> FALSE = List.of("false", "f", "no", "n", "0");

        /** {@code text} as a value of {@code c}'s type by BigQuery's own conversion, but where that reads fewer texts than
         *  the other databases, or says less: a number is rounded to its column's scale, which a cast does not name, and
         *  true and false are the words all of them read. */
        String converted(SqlDdl.Column c, String text) {
            String as = " AS " + unsized(c) + ")";
            return switch (c.type()) {
                case SqlDdl.ColumnType.Scaled s -> "CAST(ROUND(CAST(" + text + " AS BIGNUMERIC), " + s.scale() + ")" + as;
                case SqlDdl.ColumnType.Plain p when p.kind() == SqlDdl.ColumnType.Kind.BIT -> "CASE WHEN " + among(text, TRUE)
                        + " THEN TRUE WHEN " + among(text, FALSE) + " THEN FALSE ELSE CAST(" + text + as + " END";
                case SqlDdl.ColumnType.Plain p -> "CAST(" + text + as;
                case SqlDdl.ColumnType.Sized s -> text;
            };
        }

        private String among(String text, List<String> words) {
            return "LOWER(" + text + ") IN (" + words.stream().map(this::stringLit).collect(Collectors.joining(", ")) + ")";
        }

        /** {@code c}'s type without the size a column has, which a cast does not take. */
        String unsized(SqlDdl.Column c) {
            String type = ddlType(c.type());
            int size = type.indexOf('(');
            return size < 0 ? type : type.substring(0, size);
        }

        /** A batch's number is a variable of its text ({@link LandingInOneText#NUMBER}). */
        @Override
        protected SqlWriter placeholder(SqlWriter writer, SqlExpr.PlanParam p) {
            return writer.append(NUMBER);
        }

        /** {@inheritDoc} The standard spelling, in no order: a table sorts what is written to it by its own key, and
         *  an order of all a file's rows is worked out in one place. */
        @Override
        protected SqlWriter insertSelect(SqlDml.InsertSelect is) {
            return standardInsertSelect(is.query() instanceof SqlSelect rows ? new SqlDml.InsertSelect(is.schema(),
                    is.table(), is.quoting(), is.columns(), is.quotedColumns(), rows.withOrderBy(List.of())) : is);
        }

        /** {@inheritDoc} The standard spelling: every one says which rows. */
        @Override
        protected SqlWriter update(SqlDml.Update u) {
            return standardUpdate(new SqlDml.Update(u.schema(), u.table(), u.quoting(), own(u.alias()), u.storedTypes(),
                    u.assignments(), u.where() == null ? new SqlExpr.BoolLit(true) : u.where()));
        }

        /** {@code alias}, a table's in a statement, as one no column hides: a column of its name would be read for it,
         *  whatever its case. */
        private static String own(String alias) {
            return OWN + alias;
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
            if (src instanceof SqlSource.Subselect sub) {
                return super.source(writer, new SqlSource.Subselect(sub.inner(), own(sub.alias()), sub.frameName()), depth);
            }
            return super.source(writer, src, depth);
        }

        /** {@inheritDoc} What it says of a file's rows, it says knowing their columns. */
        @Override
        protected SqlWriter query(SqlWriter writer, SqlQuery q, int depth) {
            Map.Entry<String, List<SqlDdl.Column>> rows = q instanceof SqlSelect select ? rowsIn(select.from()) : null;
            if (rows == null) {
                return super.query(writer, q, depth);
            }
            reading.addLast(rows);
            try {
                return super.query(writer, q, depth);
            } finally {
                reading.removeLast();
            }
        }

        /** The file's rows that {@code from} reads, or null. */
        private Map.@Nullable Entry<String, List<SqlDdl.Column>> rowsIn(@Nullable SqlSource from) {
            if (from instanceof SqlSource.Table t && staged.containsKey(t.name())) {
                return Map.entry(t.alias(), Objects.requireNonNull(staged.get(t.name())));
            }
            if (from instanceof SqlSource.Join j) {
                Map.Entry<String, List<SqlDdl.Column>> left = rowsIn(j.left());
                return left != null ? left : rowsIn(j.right());
            }
            return null;
        }

        @Override
        protected SqlWriter expr(SqlWriter writer, SqlExpr e, int parentPrec) {
            if (e instanceof SqlExpr.InSubquery in) {
                return among(writer, in);
            }
            if (e instanceof SqlExpr.Call is && is.fn() == SqlFn.EQUAL && is.args().size() == 2
                    && is.args().get(0) instanceof SqlExpr.Column of && is.args().get(1) instanceof SqlExpr.StringLit said) {
                SqlDdl.Column column = ofAFile(of);
                if (column != null) {
                    return writer.append(columnRef(of) + " = " + converted(column, stringLit(said.value())));
                }
            }
            return super.expr(writer, e, parentPrec);
        }

        /** The column of a file's rows that {@code of} names, where it is no text: BigQuery compares a text with none
         *  but a text, so one its model writes is read as a file's own would be. */
        private SqlDdl.@Nullable Column ofAFile(SqlExpr.Column of) {
            Map.Entry<String, List<SqlDdl.Column>> rows = reading.peekLast();
            if (rows == null || !rows.getKey().equals(of.table())) {
                return null;
            }
            return rows.getValue().stream().filter(c -> c.name().equals(of.name()) && !(c.type() instanceof
                    SqlDdl.ColumnType.Sized) && !(c.type() instanceof SqlDdl.ColumnType.Plain p && p.kind()
                            == SqlDdl.ColumnType.Kind.VARCHAR)).findFirst().orElse(null);
        }

        /** A kept row's value is among those a file has of it, which another condition beside this one says already: here
         *  by what the text has worked out before, since BigQuery leaves the rest of a table unread only for a value it
         *  knows as the statement begins. A time's day by the first and the last of them, where a table lies by the time;
         *  any other by their list, or by nothing where they are too many to list: which is said apart, since a list
         *  that is none is read back as one of no values. */
        private SqlWriter among(SqlWriter writer, SqlExpr.InSubquery in) {
            SqlSelect rows = (SqlSelect) in.subquery();
            String from = source(newWriter(), rows.from(), 0).text();
            SqlExpr theirs = rows.projections().getFirst().expr();
            if (in.value() instanceof SqlExpr.Cast day && theirs instanceof SqlExpr.Cast its) {
                String time = newWriter().expr(its.value(), 0).text();
                String first = member(new Worked("(SELECT DATETIME_TRUNC(MIN(" + time + "), DAY) FROM " + from + ")", null));
                String last = member(new Worked("(SELECT DATETIME(DATE(MAX(" + time + ")), TIME '23:59:59.999999') FROM "
                        + from + ")", null));
                return writer.expr(day.value(), 5).append(" BETWEEN " + first + " AND " + last);
            }
            String theirOwn = member(new Worked(newWriter().expr(theirs, 0).text(), from));
            return writer.append("(" + theirOwn + ".many OR ").expr(in.value(), 5).append(" IN UNNEST(" + theirOwn
                    + ".few))");
        }

        /** The member of {@link #AMONG} that {@code worked} is. */
        private String member(Worked worked) {
            if (!among.contains(worked)) {
                among.add(worked);
            }
            return AMONG + ".a" + (among.indexOf(worked) + 1);
        }

        /** The statement that works out what the text's statements say their rows are among, or nothing. Its lists share
         *  the room one variable has: a list is worked out where its values are few and fit its share, and is said to be
         *  too many where not, so that no file is refused for what a statement is told of it. */
        String worked() {
            long lists = among.stream().filter(w -> w.from() != null).count();
            return among.isEmpty() ? "" : "DECLARE " + AMONG + " DEFAULT (SELECT AS STRUCT " + IntStream.range(0,
                    among.size()).mapToObj(i -> worked(among.get(i), lists) + " AS a" + (i + 1)).collect(
                            Collectors.joining(", ")) + "); ";
        }

        private static String worked(Worked w, long lists) {
            if (w.from() == null) {
                return w.value();
            }
            String few = "COUNT(DISTINCT " + w.value() + ") <= " + LISTED + " AND COUNT(DISTINCT " + w.value()
                    + ") * (COALESCE(MAX(BYTE_LENGTH(CAST(" + w.value() + " AS STRING))), 0) + " + LISTED_BESIDE + ") <= "
                    + LISTED_ROOM / lists;
            return "(SELECT AS STRUCT NOT (" + few + ") AS many, IF(" + few + ", ARRAY_AGG(DISTINCT " + w.value()
                    + " IGNORE NULLS), NULL) AS few FROM " + w.from() + ")";
        }
    }

    /** {@inheritDoc} Its connection's dataset. */
    @Override
    public boolean readsAtADate() {
        return false;
    }

    @Override
    public @Nullable String defaultSchema() {
        return null;
    }

    /** {@inheritDoc} It refuses a column's name of more characters. */
    @Override
    public int longestName() {
        return 300;
    }

    /** {@inheritDoc} No: a job that loads a file converts a value its own way, and none says which batch a row came in. */
    @Override
    public boolean readsIntoATable() {
        return false;
    }

    /** {@inheritDoc} Yes: to look for what it wrote the database may read all its table keeps. */
    @Override
    public boolean countsBefore() {
        return true;
    }

    @Override
    public @Nullable String noParquet() {
        return "which lite does not land on a BigQuery project yet";
    }

    @Override
    public boolean changesATableAtOnce() {
        return false;
    }

    @Override
    public boolean landsViews() {
        return false;
    }

    private static IllegalStateException noViews() {
        return new IllegalStateException("a refresh is not planned for BigQuery, where no view lands");
    }

    /** {@code file}, which is a CSV one: no other is planned to land here. */
    private static Delivered.Csv csv(Delivered file) {
        if (file instanceof Delivered.Csv csv) {
            return csv;
        }
        throw new IllegalStateException("its landing reads no file but a CSV one: " + file);
    }

    /** {@inheritDoc} Any number: its loader is told how many. */
    @Override
    public int mostHeaderLines() {
        return Integer.MAX_VALUE;
    }

    /** {@inheritDoc} No: its loader has no such setting. */
    @Override
    public boolean readsAnEscape() {
        return false;
    }

    /** {@inheritDoc} A column hides a variable of its name, and a table's name in a statement. */
    @Override
    public boolean namesItsOwn(String column) {
        return column.startsWith(OWN);
    }

    /** {@inheritDoc} A session runs, for good, where its first statement does: one that makes a table of its own, which
     *  is made where the connection's dataset is, and no text of several, which runs in the United States whatever it
     *  names. */
    @Override
    public List<RenderedStatement> enters(@Nullable Needed in, List<Sent> files) {
        if (files.isEmpty()) {
            return List.of(here());
        }
        RenderedStatement first = plain(dialect.render(read(files.getFirst())));
        return files.size() == 1 ? List.of(first) : List.of(first, plain(files.stream().skip(1).map(f -> dialect.render(
                read(f))).collect(Collectors.joining(" "))));
    }

    /** A statement whose one use is to say where the session runs. */
    private RenderedStatement here() {
        return plain(dialect.render(new SqlDdl.CreateTable(null, OWN + "here", NameQuoting.BARE, List.of(new SqlDdl.Column("c",
                false, new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.BIGINT), false, false)), true)));
    }

    private static RenderedStatement plain(String text) {
        return new RenderedStatement(text, List.of());
    }

    /** {@inheritDoc} The first says where the session runs, as {@link #enters} does: a dataset made after it is made there
     *  too. A table is made only where the catalog has none, since BigQuery counts a making of one that is there among the
     *  few changes it lets a table have in ten seconds. */
    @Override
    public List<RenderedStatement> making(List<SqlDdl.CreateSchema> schemas, List<Deployed> tables) {
        List<RenderedStatement> all = new ArrayList<>(List.of(here()));
        if (!schemas.isEmpty()) {
            all.add(plain(schemas.stream().map(s -> "CREATE SCHEMA IF NOT EXISTS " + dialect.storedName(s.schema(), s.quoted())
                    + ";").collect(Collectors.joining(" "))));
        }
        all.add(dialect.collectingRaises(() -> plain("BEGIN DECLARE " + ASKED + " INT64; SET " + ASKED + " = (SELECT CASE "
                + tables.stream().filter(Deployed.Rows.class::isInstance).map(t -> "WHEN " + differs((Deployed.Rows) t, null)
                        + " THEN 1").collect(Collectors.joining(" "))
                + " END); " + tables.stream().map(t -> "IF " + isMissing(t.table()) + " THEN " + made(t) + (t instanceof Deployed
                        .Rows r ? grown(r) : "") + "END IF; ").collect(Collectors.joining()) + "END")));
        return all;
    }

    @Override
    public boolean answersAMaking() {
        return false;
    }

    private String made(Deployed table) {
        return switch (table) {
            case Deployed.Rows r -> statement(dialect.render(r.table())) + lying(r) + "; ";
            case Deployed.Own o -> dialect.render(o.table()) + " ";
            case Deployed.Turns t -> statement(dialect.render(t.table())) + " AS SELECT 0 AS " + name(t.table().columns()
                    .getFirst()) + "; ";
        };
    }

    /** What follows the making of {@code rows}' table, for one that is there and lacks a column it can be given: BigQuery counts
     *  such a change among a table's few as well. */
    private String grown(Deployed.Rows rows) {
        List<SqlDdl.Column> grows = rows.grows();
        return grows.isEmpty() ? "" : "ELSEIF (SELECT COUNT(*) FROM (" + columnsOf(rows.table()) + ") WHERE name IN (" + grows.stream()
                .map(c -> literal(c.name().toLowerCase(Locale.ROOT))).collect(Collectors.joining(", ")) + ")) < " + grows.size()
                + " THEN ALTER TABLE " + named(rows.table()) + " " + grows.stream().map(c -> "ADD COLUMN IF NOT EXISTS "
                        + dialect.ddlIdentifier(c.name(), c.declaredQuoted()) + " " + dialect.ddlType(c.type())).collect(
                                Collectors.joining(", ")) + "; ";
    }

    /** False, or a raise where {@code rows}' table is there and is not as its model declares it ({@link #asDeclared}). */
    private String differs(Deployed.Rows rows, @Nullable String deployment) {
        return "IF(" + isMissing(rows.table()) + ", FALSE, (" + asDeclared(rows, new SqlDdl.CreateTable(null, rows.table()
                .table(), NameQuoting.BARE, rows.table().columns(), true), deployment).sql() + ") IS NOT NULL)";
    }

    /** {@inheritDoc} The table's name, among the session's own. */
    @Override
    public String place(Sent file) {
        return read(file).table();
    }

    /** The table of the session's own that {@code sent}'s file is loaded into: its columns, each a text. */
    private static SqlDdl.CreateTable read(Sent sent) {
        return new SqlDdl.CreateTable(null, sent.as() + "_read", NameQuoting.BARE, sent.columns().stream().map(c ->
                new SqlDdl.Column(c.name(), true, new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.VARCHAR), false, false))
                .toList(), true);
    }

    /** {@inheritDoc} What it asks before its transaction is one question. Its one handler undoes the transaction and says
     *  again what refused it: a rollback where none is open, or none is left, is a refusal of its own, which would be said in
     *  its place. */
    @Override
    public RenderedStatement whole(Batch batch) {
        return dialect.collectingRaises(() -> {
            String before = before(batch);
            String number = dialect.renderInline(batch.number());
            String asked = acts(Lane.all(batch.asked()));
            String landed = acts(Lane.all(batch.landed())) + batch.recorded().stream().map(dialect::render).collect(
                    Collectors.joining(" "));
            String answer = dialect.renderInline(batch.answer());
            return new RenderedStatement("BEGIN DECLARE " + NUMBER + ", " + ASKED + " INT64; DECLARE " + SAID + " STRING; " + before
                    + "BEGIN " + text.worked()
                    + "BEGIN BEGIN TRANSACTION; " + dialect.render(batch.turn()) + " SET " + NUMBER
                    + " = (" + number + "); " + asked + "IF " + NUMBER + " IS NOT NULL THEN " + landed
                    + "COMMIT TRANSACTION; ELSE ROLLBACK TRANSACTION; END IF; EXCEPTION WHEN ERROR THEN SET " + SAID
                    + " = @@error.message; BEGIN ROLLBACK TRANSACTION; EXCEPTION WHEN ERROR THEN END; RAISE USING MESSAGE = "
                    + SAID + "; END; " + answer + "; END; END", List.of());
        });
    }

    /** What the batch does before its transaction: its checks of the catalog and of the files' headers as one question; and
     *  each file's rows converted. */
    private String before(Batch batch) {
        List<String> refused = new ArrayList<>();
        List<String> declared = new ArrayList<>();
        List<Act> rest = new ArrayList<>();
        for (Act act : Lane.all(batch.before())) {
            switch (act) {
                case Act.Zones z -> z.zones().forEach(zone -> refused.add("WHEN SAFE.DATETIME(TIMESTAMP '2000-01-01"
                        + " 00:00:00+00', " + literal(zone) + ") IS NULL THEN " + raise(RaiseKind.TIME_ZONE_NOT_KNOWN, zone)));
                case Act.Header h -> refused.add("WHEN (SELECT COUNTIF(" + header(h.sent()) + ") FROM "
                        + named(read(h.sent())) + ") <> 1 THEN " + raise(RaiseKind.FILE_HEADER_DIFFERS, h.sent().file().name(),
                                h.sent().columns().stream().map(SqlDdl.Column::name).collect(Collectors.joining(", "))));
                case Act.There t -> {
                    refused.add("WHEN " + isMissing(t.needed().what().table()) + " THEN " + undeployed(t.needed()));
                    if (t.needed().what() instanceof Deployed.Rows r) {
                        declared.add(differs(r, t.needed().deployment()));
                    }
                }
                case Act.Own o -> rest.add(o);
                case Act.Staged s -> rest.add(s);
                case Act.Together t -> throw new IllegalStateException("several files of a dataset are refused as they are planned");
                case Act.Asked a -> rest.add(a);
                case Act.Copied c -> rest.add(c);
                case Act.Found f -> throw new IllegalStateException("no load reads a file where it is on BigQuery");
                case Act.Changed c -> rest.add(c);
                case Act.Held h -> throw noViews();
                case Act.Waiting w -> throw noViews();
                case Act.Computed c -> throw noViews();
            }
        }
        // every one is asked: a list's members are all worked out
        String asked = "SET " + ASKED + " = (SELECT CASE " + String.join(" ", refused) + " WHEN (SELECT LOGICAL_OR(" + OWN
                + "m) FROM UNNEST([" + String.join(", ", declared) + "]) AS " + OWN + "m) THEN 1 END); ";
        return Lane.all(batch.before()).stream().filter(Act.There.class::isInstance).map(t -> ((Act.There) t).needed()).filter(n ->
                n.what().table().schema() != null).findFirst().map(n -> namedWhereNoDataset(asked, n)).orElse(asked) + acts(rest);
    }

    /** {@code asked}, which reads the catalog of {@code needed}'s dataset. BigQuery refuses that itself where there is no such
     *  dataset: then no table of the batch is there, and {@code needed}'s is named. */
    private String namedWhereNoDataset(String asked, Needed needed) {
        return "BEGIN " + asked + "EXCEPTION WHEN ERROR THEN SET " + SAID + " = @@error.message; IF STARTS_WITH(" + SAID
                + ", 'Not found: Dataset ') THEN SET " + ASKED + " = " + undeployed(needed) + "; END IF; RAISE USING MESSAGE = "
                + SAID + "; END; ";
    }

    /** Whether the catalog has no table named as {@code table} is. */
    private String isMissing(SqlDdl.CreateTable table) {
        return "NOT EXISTS (" + columnsOf(table) + ")";
    }

    /** What {@code k}'s table lies by: what its model says, a time's day as the time; else, where it keeps a key's every
     *  version, when each ended, so that the current ones lie together. Four columns at the most. */
    private String lying(Deployed.Rows k) {
        List<SqlDdl.Column> by = !k.sorted().isEmpty() ? k.sorted().stream().map(Part::column).toList()
                : k.open() != null ? List.of(k.open().closedBy()) : List.of();
        return by.isEmpty() ? "" : " CLUSTER BY " + by.stream().limit(4).map(c -> dialect.ddlIdentifier(c.name(),
                c.declaredQuoted())).collect(Collectors.joining(", "));
    }

    /** {@code acts}, each a statement, but what is asked one after another, which is one: the value of a variable, since
     *  the driver takes a text that answers rows once, which are the batch's. */
    private String acts(List<Act> acts) {
        StringBuilder all = new StringBuilder();
        List<String> asked = new ArrayList<>();
        for (Act act : acts) {
            if (act instanceof Act.Asked a) {
                asked.add("WHEN (" + dialect.renderInline(a.query()) + ") IS NOT NULL THEN 1");
                continue;
            }
            all.append(oneQuestion(asked)).append(switch (act) {
                case Act.Staged s -> staged(s);
                case Act.Together t -> throw new IllegalStateException("several files of a dataset are refused as they are planned");
                case Act.Changed c -> dialect.render(c.rows()) + " ";
                case Act.Copied c -> throw new IllegalStateException("BigQuery reads no file straight into a table it keeps");
                case Act.Zones z -> throw new IllegalStateException("a zone is asked for before a batch's transaction");
                case Act.Header h -> throw new IllegalStateException("a header is asked for before a batch's transaction");
                case Act.Found f -> throw new IllegalStateException("no load reads a file where it is on BigQuery");
                case Act.There t -> throw new IllegalStateException("a table is asked for before a batch's transaction");
                case Act.Own o -> dialect.render(o.table()) + " ";
                case Act.Asked a -> throw new IllegalStateException("asked above");
                case Act.Held h -> throw noViews();
                case Act.Waiting w -> throw noViews();
                case Act.Computed c -> throw noViews();
            });
        }
        return all.append(oneQuestion(asked)).toString();
    }

    /** The one statement that asks each of {@code asked}, in order, which it empties. */
    private static String oneQuestion(List<String> asked) {
        if (asked.isEmpty()) {
            return "";
        }
        String all = "SET " + ASKED + " = (SELECT CASE " + String.join(" ", asked) + " END); ";
        asked.clear();
        return all;
    }

    /** A statement's text as it is written, without its end. */
    private static String statement(String text) {
        return text.substring(0, text.length() - 1);
    }

    /** The row of a file's texts that is its header: a load tells no line's number. */
    private String header(Sent sent) {
        return sent.columns().stream().map(c -> name(c) + " = " + literal(c.name())).collect(Collectors.joining(" AND "));
    }

    /** {@code s}'s rows converted into a table of the session's own, each with its digest where they are compared: made
     *  again where the text is sent again. What BigQuery refuses of a row in its own words is said of its file. */
    private String staged(Act.Staged s) {
        Sent sent = s.sent();
        Digest compared = s.digest();
        List<SqlDdl.Column> columns = sent.columns();
        text.staged.put(sent.as(), columns);
        String digest = compared == null ? null : md5(compared.of());
        Delivered.Csv file = csv(sent.file());
        String values = columns.stream().map(c -> value(c, file) + " AS " + name(c)).collect(Collectors.joining(", "));
        return (digest != null && digest.contains(DIGITS) ? "CREATE OR REPLACE TEMP FUNCTION " + DIGITS + "(X FLOAT64) RETURNS"
                + " STRING LANGUAGE js AS " + literal("if (X === null) return null; " + DIGITS_IN_JAVASCRIPT) + "; " : "")
                + "BEGIN CREATE OR REPLACE TEMP TABLE " + dialect.storedName(sent.as(), false) + " ("
                + (compared == null ? columns.stream() : Stream.concat(columns.stream(), Stream.of(compared.column())))
                        .map(c -> name(c) + " " + dialect.ddlType(c.type()) + (c.primaryKey() || c.notNull() ? " NOT NULL"
                                : "")).collect(Collectors.joining(", "))
                + ") AS SELECT " + OWN + "v.*" + (digest == null ? "" : ", " + digest)
                + " FROM (SELECT " + values + " FROM " + named(read(sent)) + (file.layout().named()
                        ? " WHERE NOT COALESCE(" + header(sent) + ", FALSE)" : "") + ") AS " + OWN + "v; EXCEPTION WHEN ERROR THEN IF STRPOS(@@error.message, CHR(31)) > 0 THEN RAISE;"
                + " ELSE RAISE USING MESSAGE = CONCAT(" + literal("the file '" + sent.file().name().only() + "': ")
                + ", @@error.message); END IF; END; ";
    }

    /** {@code c}'s value from its text, an empty one none: what its conversion takes that the file should not hold is
     *  refused first. */
    private String value(SqlDdl.Column c, Delivered.Csv file) {
        String text = "NULLIF(" + name(c) + ", '')";
        String checked = fromText(c, text, file);
        if (checked != null) {
            return checked;
        }
        return switch (c.type()) {
            case SqlDdl.ColumnType.Sized s -> text;
            case SqlDdl.ColumnType.Scaled s -> this.text.converted(c, text);
            case SqlDdl.ColumnType.Plain p -> switch (p.kind()) {
                case VARCHAR -> text;
                case FLOAT, DOUBLE, REAL, BIT -> this.text.converted(c, text);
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

    /** Its conversion also takes a number written in hexadecimal, and every size of whole number is the same column. */
    private String whole(SqlDdl.Column c, String text, Delivered.Csv file, long least, long most) {
        return either(text + " IS NULL OR " + matches(text, "^ *[+-]?[0-9]+ *$") + " AND SAFE_CAST(" + text
                + " AS INT64) BETWEEN " + least + " AND " + most, "CAST(" + text + " AS INT64)", c, file,
                RaiseKind.FILE_NUMBER_NOT_WHOLE);
    }

    /** It keeps a document's number as a whole number or a double, and reads none it would have to round. What it does
     *  not read it refuses without saying which column it is in. */
    private String document(SqlDdl.Column c, String text, Delivered.Csv file) {
        String read = "PARSE_JSON(" + text + ")";
        return either(text + " IS NULL OR SAFE." + read + " IS NOT NULL", read, c, file, RaiseKind.FILE_DOCUMENT_NOT_KEPT);
    }

    /** {@inheritDoc} By way of a text: raised where a time is wanted, it is another error than its own. No text is cast
     *  to a document. */
    @Override
    String typed(String raise, SqlDdl.Column c) {
        String said = "CAST(" + raise + " AS STRING)";
        return text.unsized(c).equals("JSON") ? "PARSE_JSON(" + said + ")" : "CAST(" + said + " AS " + text.unsized(c) + ")";
    }

    /** {@inheritDoc} A dataset may be made to hold one table whichever way its name is spelled: the one spelled as this
     *  is, where there is one. No key is marked, so a table is held to its columns alone here. */
    @Override
    String columnsOf(SqlDdl.CreateTable table) {
        if (table.temporary()) {
            List<SqlDdl.Column> columns = table.columns();
            return "SELECT c.name, c.type, '' AS keyed, c.place FROM UNNEST([" + IntStream.range(0, columns.size()).mapToObj(i -> "STRUCT("
                    + literal(columns.get(i).name().toLowerCase(Locale.ROOT)) + " AS name, "
                    + literal(dialect.ddlType(columns.get(i).type())) + " AS type, " + (i + 1) + " AS place)")
                    .collect(Collectors.joining(", ")) + "]) AS c";
        }
        return "SELECT LOWER(column_name) AS name, data_type AS type, '' AS keyed, ordinal_position AS place FROM " + (table.schema() == null
                ? "" : dialect.storedName(table.schema(), table.quoting().schema()) + ".")
                + "INFORMATION_SCHEMA.COLUMNS WHERE LOWER(table_name) = LOWER(" + literal(table.table())
                + ") QUALIFY RANK() OVER (ORDER BY table_name = " + literal(table.table()) + " DESC) = 1";
    }

    @Override
    String md5(String text) {
        return "TO_HEX(MD5(" + text + "))";
    }

    @Override
    String line(List<String> texts) {
        return "ARRAY_TO_STRING([" + String.join(", ", texts) + "], ',', '')";
    }

    /** {@inheritDoc} A number of a scale with every digit of it, and a document with its members in one order. */
    @Override
    String asText(SqlDdl.Column c) {
        return switch (c.type()) {
            case SqlDdl.ColumnType.Scaled s -> "FORMAT('%." + s.scale() + "f', " + name(c) + ")";
            case SqlDdl.ColumnType.Plain p when p.kind() == SqlDdl.ColumnType.Kind.TIMESTAMP -> "RTRIM(RTRIM(CAST(" + name(c)
                    + " AS STRING FORMAT 'YYYY-MM-DD HH24:MI:SS.FF6'), '0'), '.')";
            // a document that says null is one, and no value is none
            case SqlDdl.ColumnType.Plain p when p.kind() == SqlDdl.ColumnType.Kind.JSON -> "IF(" + name(c)
                    + " IS NULL, NULL, TO_JSON_STRING(" + name(c) + "))";
            case SqlDdl.ColumnType.Plain p -> "CAST(" + name(c) + " AS STRING)";
            case SqlDdl.ColumnType.Sized s -> name(c);
        };
    }

    /** {@inheritDoc} By a function of the session's own: its own formats round a double's seventeenth digit wrongly. */
    @Override
    String digits(String x) {
        return DIGITS + "(" + x + ")";
    }

    @Override
    String matches(String text, String pattern) {
        return "REGEXP_CONTAINS(" + text + ", " + literal(pattern) + ")";
    }

    @Override
    String time(String written) {
        return "DATETIME '" + written + "'";
    }

    /** {@inheritDoc} It reads seconds always, six digits after them at most, and an offset's minutes after a colon alone. */
    @Override
    String iso(String text, boolean day, boolean tells, Delivered file) {
        if (day) {
            return "SAFE_CAST(" + text + " AS DATE)";
        }
        String told = replaced(replaced(text, "([ T][0-9]{2}:[0-9]{2})($|[Z+-])", "\\1:00\\2"), "([.][0-9]{6})0+", "\\1");
        return tells ? "DATETIME(SAFE_CAST(" + replaced(told, "([+-][0-9]{2})([0-9]{2})$", "\\1:\\2") + " AS TIMESTAMP))"
                : "SAFE_CAST(" + told + " AS DATETIME)";
    }

    private String replaced(String text, String pattern, String by) {
        return "REGEXP_REPLACE(" + text + ", " + literal(pattern) + ", " + literal(by) + ")";
    }

    /** {@inheritDoc} It takes the first: the offset of a day later, where the clock then shows this time, tells the
     *  second. */
    @Override
    String inUtc(String value, String zone) {
        String first = "DATETIME(SAFE.TIMESTAMP(" + value + ", " + zone + "))";
        String later = "SAFE.DATETIME_SUB(DATETIME(SAFE.TIMESTAMP(SAFE.DATETIME_ADD(" + value + ", INTERVAL 1 DAY), " + zone
                + ")), INTERVAL 1 DAY)";
        return "CASE WHEN DATETIME(SAFE.TIMESTAMP(" + later + "), " + zone + ") = " + value + " THEN GREATEST(" + first + ", "
                + later + ") ELSE " + first + " END";
    }

    /** {@inheritDoc} The half of the day it reads with points alone. */
    @Override
    String read(String text, List<Field> format, Delivered file) {
        boolean halves = format.stream().anyMatch(f -> f.part() == DateFmt.Part.AMPM);
        return "SAFE_CAST(" + (halves ? replaced(text, "(?i)([AP])M", "\\1.M.") : text) + " AS DATETIME FORMAT "
                + words(format, "A.M.") + ")";
    }

    /** {@inheritDoc} It writes every number with its leading zeros: one without is written by itself. */
    @Override
    String write(String value, List<Field> format) {
        List<String> parts = new ArrayList<>();
        List<Field> run = new ArrayList<>();
        for (Field f : format) {
            if (f.bare()) {
                write(value, run, parts);
                parts.add(replaced(written(value, List.of(f)), "^0", ""));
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
                    ((DateFmt.Text) f.part()).s()).collect(Collectors.joining())) : written(value, run));
            run.clear();
        }
    }

    private String written(String value, List<Field> format) {
        return "CAST(" + value + " AS STRING FORMAT " + words(format, "AM") + ")";
    }

    /** {@code format} in the words its casts take, the half of the day as {@code half}. */
    private String words(List<Field> format, String half) {
        return literal(format.stream().map(f -> switch (f.part()) {
            case DateFmt.Text t -> "\"" + t.s() + "\"";
            case DateFmt.Part p -> switch (p) {
                case YEAR4 -> "YYYY";
                case MONTH2 -> "MM";
                case MONTH_ABBREV -> "MON";
                case MONTH_NAME -> "MONTH";
                case DAY2 -> "DD";
                case HOUR2 -> "HH24";
                case HOUR12 -> "HH12";
                case AMPM -> half;
                case MIN2 -> "MI";
                case SEC2 -> "SS";
                case SUBSEC_MIN -> "FF3";
                case SUBSEC_MICRO -> "FF6";
                case SUBSEC_NANO, WEEKDAY_NAME, HOUR12_NOPAD ->
                        throw new IllegalStateException("no file's format has the field " + p);
            };
        }).collect(Collectors.joining()));
    }

    /** {@inheritDoc} The same: it reads one with or without them. */
    @Override
    String bare(String word) {
        return word;
    }
}
