// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.base.Nullable;
import com.legend.compiler.element.ModelContext;
import com.legend.model.IngestDefinition;
import com.legend.protocol.IngestWords;
import com.legend.protocol.Protocol;
import com.legend.setup.Ddl;
import com.legend.sql.DateFmt;
import com.legend.sql.SqlDdl;
import com.legend.sql.dialect.BatchLanding;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * HOW AN INGEST'S CSV FILES WRITE THEIR DATES AND TIMES, as its format says it ({@code dateFormat},
 * {@code timestampFormat} and {@code timeZone}, of every column or of one): Java's letters, read into the parts each
 * database has its own words for. A format that does not say one date, or that says it by a letter lite does not read, is
 * refused by name.
 */
final class WrittenTimes {

    /** What a run of letters says, in the order each needs the one before it; the half of the day goes with the hour. */
    private enum Of { YEAR, MONTH, DAY, HOUR, MINUTE, SECOND, FRACTION, HALF_DAY }

    /** A run of letters: what it says, and its field. */
    private record Letters(Of of, BatchLanding.Field field) {
    }

    private static final Map<String, Letters> LETTERS = letters();
    private static final int NANOSECONDS = 9;
    private static final int MICROSECONDS = 6;

    private WrittenTimes() {
    }

    private static Map<String, Letters> letters() {
        Map<String, Letters> read = new LinkedHashMap<>();
        read.put("yyyy", padded(Of.YEAR, DateFmt.Part.YEAR4));
        read.put("MM", padded(Of.MONTH, DateFmt.Part.MONTH2));
        read.put("M", bare(Of.MONTH, DateFmt.Part.MONTH2));
        read.put("MMM", padded(Of.MONTH, DateFmt.Part.MONTH_ABBREV));
        read.put("MMMM", padded(Of.MONTH, DateFmt.Part.MONTH_NAME));
        read.put("dd", padded(Of.DAY, DateFmt.Part.DAY2));
        read.put("d", bare(Of.DAY, DateFmt.Part.DAY2));
        read.put("HH", padded(Of.HOUR, DateFmt.Part.HOUR2));
        read.put("H", bare(Of.HOUR, DateFmt.Part.HOUR2));
        read.put("hh", padded(Of.HOUR, DateFmt.Part.HOUR12));
        read.put("h", bare(Of.HOUR, DateFmt.Part.HOUR12));
        read.put("a", padded(Of.HALF_DAY, DateFmt.Part.AMPM));
        read.put("mm", padded(Of.MINUTE, DateFmt.Part.MIN2));
        read.put("ss", padded(Of.SECOND, DateFmt.Part.SEC2));
        read.put("SSS", padded(Of.FRACTION, DateFmt.Part.SUBSEC_MIN));
        read.put("SSSSSS", padded(Of.FRACTION, DateFmt.Part.SUBSEC_MICRO));
        read.put("SSSSSSSSS", padded(Of.FRACTION, DateFmt.Part.SUBSEC_NANO));
        return Collections.unmodifiableMap(read);
    }

    private static Letters padded(Of of, DateFmt.Part part) {
        return new Letters(of, new BatchLanding.Field(part, false));
    }

    private static Letters bare(Of of, DateFmt.Part part) {
        return new Letters(of, new BatchLanding.Field(part, true));
    }

    /** Whether {@code ingest}'s format says anything of its dates and times. */
    static boolean said(IngestDefinition ingest) {
        Protocol.PIngestFormat format = format(ingest);
        return format != null && format.saysTimes();
    }

    private static Protocol.@Nullable PIngestFormat format(IngestDefinition ingest) {
        Protocol.PIngestReadMode read = ingest.ingest().readMode();
        return read == null ? null : read.format();
    }

    /** How the files of {@code ingest} write each date and time column of {@code table}, by the column's name: as its
     *  override says, else as the format says of every column, else as ISO 8601 does, in UTC; and which times {@code on},
     *  where the table is, keeps in it. */
    static Map<String, BatchLanding.Written> of(IngestDefinition ingest, SqlDdl.CreateTable table,
            BatchLanding on) {
        Protocol.PIngestFormat format = Objects.requireNonNull(format(ingest));
        Map<String, BatchLanding.Written> written = new LinkedHashMap<>();
        for (SqlDdl.Column c : table.columns()) {
            boolean day = kind(c) == SqlDdl.ColumnType.Kind.DATE;
            if (!day && !time(c)) {
                continue;
            }
            Protocol.PIngestTimes its = format.timesOf(c.name());
            String words = day ? its.dateFormat() : its.timestampFormat();
            String zone = day ? null : its.timeZone();
            String said = words != null ? words : day ? "yyyy-MM-dd"
                    : "yyyy-MM-dd HH:mm:ss, with at most " + word(on.secondDigits(c)) + " digits of a second";
            written.put(c.name(), new BatchLanding.Written(day ? said : said + on.yearsKept(c), words == null ? null
                    : fields(words, day), zone));
        }
        return written;
    }

    /** The time zones the format of {@code ingest} names, each once. */
    static List<String> zones(IngestDefinition ingest) {
        Protocol.PIngestFormat format = Objects.requireNonNull(format(ingest));
        List<String> zones = new ArrayList<>();
        Stream.concat(Stream.of(format.times()), format.columnOverrides().stream().map(
                Protocol.PIngestColumnOverride::times)).forEach(t -> {
                    if (t.timeZone() != null && !zones.contains(t.timeZone())) {
                        zones.add(t.timeZone());
                    }
                });
        return zones;
    }

    /** Whether {@code c} holds times. */
    static boolean time(SqlDdl.Column c) {
        return kind(c) == SqlDdl.ColumnType.Kind.TIMESTAMP || kind(c) == SqlDdl.ColumnType.Kind.TIMESTAMP_NS;
    }

    static SqlDdl.ColumnType.Kind kind(SqlDdl.Column c) {
        return c.type() instanceof SqlDdl.ColumnType.Plain p ? p.kind() : SqlDdl.ColumnType.Kind.OTHER;
    }

    /** Refuses what {@code ingest}'s format says of its dates and times where lite cannot follow it, or where its database's
     *  times, which keep {@code digits} digits of a second, cannot hold it. */
    static void check(ModelContext ctx, IngestDefinition ingest, int digits) {
        Protocol.PIngestFormat format = format(ingest);
        if (format == null || !said(ingest)) {
            return;
        }
        check(format.times(), digits);
        // a materialized view's columns are its function's, which no file's format writes
        List<SqlDdl.Column> columns = ingest.ingest().datasets().stream().filter(d -> !ctx.isView(d)).flatMap(d ->
                Ddl.createTable(ctx.findOwnTableDefinition(ingest.qualifiedName(), d.name()).orElseThrow(), null).columns()
                        .stream()).toList();
        Set<String> overridden = new HashSet<>();
        for (Protocol.PIngestColumnOverride o : format.columnOverrides()) {
            check(o.times(), digits);
            String of = "its columnOverrides name the column " + o.column();
            List<SqlDdl.ColumnType.Kind> kinds = columns.stream().filter(c -> c.name().equals(o.column()))
                    .map(WrittenTimes::kind).toList();
            if (kinds.isEmpty()) {
                throw new IllegalArgumentException(of + ", which no dataset has");
            }
            if (!overridden.add(o.column())) {
                throw new IllegalArgumentException(of + " twice");
            }
            if (o.times().dateFormat() != null && !kinds.contains(SqlDdl.ColumnType.Kind.DATE)) {
                throw new IllegalArgumentException(of + " with a dateFormat, and it holds no StrictDate");
            }
            if ((o.times().timestampFormat() != null || o.times().timeZone() != null)
                    && !kinds.contains(SqlDdl.ColumnType.Kind.TIMESTAMP)) {
                throw new IllegalArgumentException(of + " with a timestampFormat or a timeZone, and it holds no Timestamp");
            }
        }
    }

    private static void check(Protocol.PIngestTimes times, int digits) {
        if (times.dateFormat() != null) {
            fields(times.dateFormat(), true);
        }
        if (times.timestampFormat() != null) {
            boolean nanoseconds = fields(times.timestampFormat(), false).stream().anyMatch(f -> f.part()
                    == DateFmt.Part.SUBSEC_NANO);
            if (nanoseconds && digits < NANOSECONDS) {
                throw refused(times.timestampFormat(), false, "says nine digits of a second, and its history target keeps "
                        + word(digits));
            }
        }
        if (times.timeZone() != null && !IngestWords.isZone(times.timeZone())) {
            throw new IllegalArgumentException("its timeZone '" + times.timeZone() + "' is neither UTC nor a region's name"
                    + " (America/New_York): what an abbreviation means differs from one database to another");
        }
    }

    /** {@code words} read: the fields of a date, and of a time after them unless {@code day}, with the text between. */
    private static List<BatchLanding.Field> fields(String words, boolean day) {
        List<BatchLanding.Field> fields = new ArrayList<>();
        Map<Of, Letters> said = new EnumMap<>(Of.class);
        boolean afterBare = false;
        for (int i = 0, end; i < words.length(); i = end) {
            char ch = words.charAt(i);
            end = i + 1;
            if (ch == '\'' || " /-.:,_".indexOf(ch) >= 0) {
                String text = String.valueOf(ch);
                if (ch == '\'') {
                    end = words.indexOf(ch, i + 1) + 1;
                    text = end == 0 ? "" : words.substring(i + 1, end - 1);
                    if (!text.matches("[A-Za-z]+")) {
                        throw refused(words, day, "has a quote that is not closed, or holds more than letters");
                    }
                }
                fields.add(new BatchLanding.Field(new DateFmt.Text(text), false));
                afterBare = false;
                continue;
            }
            while (end < words.length() && words.charAt(end) == ch) {
                end++;
            }
            String run = words.substring(i, end);
            Letters letters = LETTERS.get(run);
            if (letters == null) {
                throw refused(words, day, "says '" + run + "', and lite reads " + String.join(", ", LETTERS.keySet())
                        + ", separators, and letters in quotes");
            }
            if (said.putIfAbsent(letters.of(), letters) != null) {
                throw refused(words, day, "says its " + word(letters.of()) + " twice");
            }
            if (afterBare && letters.field().part() != DateFmt.Part.MONTH_ABBREV
                    && letters.field().part() != DateFmt.Part.MONTH_NAME && letters.of() != Of.HALF_DAY) {
                throw refused(words, day, "has a number right after one with no leading zero, so one text could be two"
                        + " dates");
            }
            afterBare = letters.field().bare();
            fields.add(letters.field());
        }
        Of missing = null;
        for (Of of : Of.values()) {
            if (of == Of.HALF_DAY) {
                Letters hour = said.get(Of.HOUR);
                if (said.containsKey(of) != (hour != null && hour.field().part() == DateFmt.Part.HOUR12)) {
                    throw refused(words, day, "does not say an hour of twelve (h, hh) and its half of the day (a) together");
                }
            } else if (!said.containsKey(of)) {
                missing = missing == null ? of : missing;
            } else if (missing != null) {
                throw refused(words, day, "says a " + word(of) + " and no " + word(missing));
            } else if (day && of.compareTo(Of.DAY) > 0) {
                throw refused(words, day, "says a time of day, and a StrictDate has none");
            }
        }
        if (missing != null && missing.compareTo(Of.DAY) <= 0) {
            throw refused(words, day, "says no " + word(missing));
        }
        return fields;
    }

    private static String word(int digits) {
        return digits == NANOSECONDS ? "nine" : digits == MICROSECONDS ? "six" : String.valueOf(digits);
    }

    private static String word(Of of) {
        return of.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static IllegalArgumentException refused(String words, boolean day, String why) {
        return new IllegalArgumentException("its " + (day ? "dateFormat" : "timestampFormat") + " '" + words + "' " + why);
    }
}
