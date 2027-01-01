// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.executionplan;

import com.legend.error.DataError;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * A CSV FILE'S BYTES, UNCHANGED, refused at what one database's reader takes, without an error, for other rows than
 * another's. Whoever runs a plan passes a file's bytes through this on their way to its database ({@link #readBy}): Java's
 * runner, and through the browser's module and the native library a page's and Python's.
 *
 * <p>A byte-order mark at the file's start, which one reader reads past and another takes for text of the first value:
 * refused for that one where the first line is a row, and no part of that line to the rest; in a line left out, where one
 * of the rest takes it for text too, the first value's quotes hold nothing that reader would end the value at.
 * In a line at the file's top that is left out: a line's end but its own, or a quote that does not open a value
 * at the value's start and close it at its end, since each reader ends such a line, and so begins the rows, at a byte of
 * its own. In a file whose format names an escape character: one written before a character that is neither the quote nor
 * itself, which one reader keeps and another drops, and a quote written twice inside a value, which each reads its own
 * way. And, for a reader that is {@code strict}: a quote that neither opens a value at its start nor closes it at its
 * end, and text after a closing one, which such a reader reads in a way of its own (one drops the quote, and with it
 * the line's end where the next such quote is on a later line; another opens a value at it after a blank). For one that
 * stops reading at a line that is only {@code \.}: that line. For one that is told a quote of a file that has none:
 * that character. And for one that makes every line's end a line feed: a carriage return inside a value in quotes,
 * which it lands as a line feed, and one that no line feed follows, which it takes for a line's end.
 *
 * <p>The reader that stops at such a line refuses a row of another width itself, and counts its line otherwise than an editor
 * does where a value has a line's end of another kind: such a row of a file with a header is refused here, by its line.
 */
public final class CsvAsWritten extends FilterInputStream {

    /** A database's own reader of CSV, by what it takes otherwise than the rest ({@link DatabaseType#csvReader}). */
    enum Reader { AS_THE_REST, ENDS_AT_A_DOT, LINE_FEEDS }

    /** Where a byte is: at a value's start, in a value written bare, in one in quotes, past an escape character in one,
     *  or past a quote in one, which closes it or is the first of two. */
    private enum In { START, BARE, QUOTES, ESCAPED, CLOSED }

    /** No byte: what stands for a character the format has not. */
    private static final int NONE = 256;

    /** How many bytes UTF-8's byte-order mark is. */
    private static final int MARK = 3;

    private final String name;
    private final int delimiter;
    private final int quote;
    private final int escape;
    /** Whether the reader reads only a file written by the rule as every reader does: a value whole in quotes or bare,
     *  and no byte-order mark, which it takes for text. */
    private final boolean strict;
    /** Whether the reader stops reading at a line that is only {@code \.}. */
    private final boolean stops;
    /** Whether the reader makes every line's end a line feed: a carriage return inside a value in quotes too, alone or
     *  before a line feed, and one outside quotes is a line's end to it whatever follows. */
    private final boolean lineFeeds;
    /** Whether the quote is one the file's format has not, and its reader is told. */
    private final boolean never;
    /** Whether a row is checked at all: readers that are not strict read every row alike, but where the format names
     *  an escape character. */
    private final boolean rows;
    private In in = In.START;
    private long line = 1;
    /** How much of {@code \.} this line is so far; -1 where it is something else. */
    private int end;
    /** The lines at the file's top that are left out, and are still to come. */
    private int top;
    /** Whether the byte before this one, in a line left out, was a carriage return: a line feed is to follow it. */
    private boolean returned;
    /** Whether the file's first line is a header its reader reads. */
    private final boolean headed;
    /** How many of the file's first bytes are a byte-order mark's so far; -1 once they are known to be one or not. */
    private int mark;
    /** Whether this byte is of the first value after a byte-order mark, in a line left out, and that value in quotes. */
    private boolean marked;
    /** Of a reader that stops: how many values the header has, once it is read. */
    private int width;
    /** How many of this row's values have ended, and the line it begins on, or 0 before its first byte. */
    private int values;
    private long began;
    /** Whether the byte before this one was a carriage return that ended a row: a line feed after it is of the same end. */
    private boolean ended;

    private CsvAsWritten(String name, DataRef.Csv csv, InputStream bytes, boolean strict, boolean stops,
            boolean lineFeeds, int noQuote) {
        super(bytes);
        this.name = name;
        this.delimiter = csv.delimiter();
        this.quote = csv.quote() == null ? noQuote : csv.quote();
        this.escape = csv.escape() == null ? NONE : csv.escape();
        this.strict = strict;
        this.stops = stops;
        this.lineFeeds = lineFeeds;
        this.never = csv.quote() == null && noQuote != NONE;
        this.rows = strict || escape != NONE;
        this.top = csv.skipped();
        this.headed = csv.header();
    }

    /** {@code bytes}, those of the file {@code name} in {@code format}, refused where {@code database}'s own reader takes a
     *  line, without an error, for another than it is: as they are where it reads every line as the other databases do, and
     *  of a JSON file; and those of a Parquet file refused where they are not a whole one. */
    public static InputStream readBy(DatabaseType database, String name, DataRef.Format format, InputStream bytes) {
        return switch (format) {
            case DataRef.Csv csv -> switch (database.csvReader) {
                case ENDS_AT_A_DOT -> strict(name, csv, noQuote(csv.delimiter()), bytes);
                case LINE_FEEDS -> lineFeeds(name, csv, bytes);
                case AS_THE_REST -> escapes(name, csv, bytes);
            };
            case DataRef.Json json -> bytes;
            case DataRef.DetectedCsv detected -> bytes;
            case DataRef.Statements statements -> bytes;
            case DataRef.Parquet parquet -> new WholeParquet(name, bytes);
        };
    }

    /** What the reader that ends at a dot is told is the quote of a file that has none ({@code sql.dialect}'s landing
     *  there, which works it out the same way). */
    private static char noQuote(char delimiter) {
        return delimiter == '\u0001' ? '\u0002' : '\u0001';
    }

    /** {@code bytes}, the file {@code name}'s, refused where a line left out at its top, or its escape character, is read
     *  by one database otherwise than by another: as they are, where its format has neither. */
    static InputStream escapes(String name, DataRef.Csv csv, InputStream bytes) {
        return csv.escape() == null && csv.skipped() == 0 ? bytes
                : new CsvAsWritten(name, csv, bytes, false, false, false, NONE);
    }

    /** {@code bytes}, the file {@code name}'s, for a strict reader that makes every line's end a line feed: refused
     *  too where the file holds a carriage return that is not, with the line feed after it, a line's end outside quotes,
     *  which that reader would land as another text or take for another line without an error. */
    static InputStream lineFeeds(String name, DataRef.Csv csv, InputStream bytes) {
        return new CsvAsWritten(name, csv, bytes, true, false, true, NONE);
    }

    /** {@code bytes}, the file {@code name}'s, for a strict reader that stops at a line that is only {@code \.}, and
     *  is told that {@code noQuote} is the quote of a file that has none. */
    static InputStream strict(String name, DataRef.Csv csv, char noQuote, InputStream bytes) {
        return new CsvAsWritten(name, csv, bytes, true, true, false, noQuote);
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] into, int from, int length) throws IOException {
        int read = super.read(into, from, length);
        if (read < 0 && lineFeeds && returned && top == 0) {
            returned = false;
            throw alone();
        }
        if (read < 0 && began > 0 && in != In.QUOTES && in != In.ESCAPED) {
            ends();
        }
        int to = from + read;
        int i = from;
        while (i < to && mark >= 0) {
            first(into[i++]);
        }
        while (i < to && top > 0) {
            leftOut(into[i++]);
        }
        if (rows) {
            for (; i < to; i++) {
                pass(into[i]);
            }
        }
        return read;
    }

    /** One of the file's first three bytes. A byte-order mark there is read past by one reader, so it is no part of the
     *  first value; another takes it for text, which changes no row where the first line is left out, makes a header it
     *  reads another header, which it refuses itself, and is refused here where the line is a row. */
    private void first(byte b) {
        if (b == marks(mark)) {
            if (++mark < MARK) {
                return;
            }
            mark = -1;
            marked = top > 0;
            if (!strict || top > 0) {
                return;
            }
            if (!headed) {
                throw refused("starts with a byte-order mark, which its database's reader takes for text of the first"
                        + " value, where another reads past it");
            }
            for (int k = 0; k < MARK; k++) {
                pass(marks(k));
            }
            return;
        }
        int held = mark;
        mark = -1;
        for (int k = 0; k < held; k++) {
            next(marks(k));
        }
        next(b);
    }

    /** The byte at {@code place} of UTF-8's byte-order mark, EF BB BF. */
    private static byte marks(int place) {
        return (byte) (place == 0 ? 0xef : place == 1 ? 0xbb : 0xbf);
    }

    private void next(byte b) {
        if (top > 0) {
            leftOut(b);
        } else if (rows) {
            pass(b);
        }
    }

    /** A byte of a line at the file's top that is left out. The line holds no line's end but its own, and a quote in it
     *  opens a value at the value's start and closes it at its end: a reader that counts lines, one that counts quotes
     *  and one that reads values then all end it at its end, whatever else it holds. */
    private void leftOut(byte b) {
        if (marked) {
            // the first value after a byte-order mark: one reader takes the mark for text of the value, and the value's
            // quotes for text with it, so what parts values ends the value there, whatever its quotes hold
            if (in == In.START) {
                marked = b == quote && !never;
            } else if (in == In.QUOTES ? b == delimiter || b == escape : b == quote) {
                throw refused("is left out, and its first value, after the file's byte-order mark, holds between its"
                        + " quotes the character that parts values, an escape character or a quote: one database takes"
                        + " the mark for text of that value, and its quotes for text with it");
            } else if (in == In.CLOSED) {
                marked = false;
            }
        }
        if (returned && b != '\n') {
            throw refused("is left out, and has a carriage return that no line feed follows: one database reads on past"
                    + " it, and another takes it for a line's end");
        }
        returned = b == '\r';
        if (in == In.QUOTES || in == In.ESCAPED) {
            if (b == '\n' || b == '\r') {
                throw refused("is left out, and has a line's end inside quotes: one database ends the line there, and"
                        + " another where the quotes close");
            }
            in = in == In.ESCAPED ? In.QUOTES : b == quote ? In.CLOSED : b == escape ? In.ESCAPED : In.QUOTES;
        } else if (b == quote) {
            if (never) {
                throw noQuote();
            }
            if (in == In.BARE || in == In.CLOSED && escape != NONE) {
                throw misplaced();
            }
            in = In.QUOTES;
            end = -1;
        } else if (b == '\n' || b == '\r') {
            if (stops && end == 2) {
                throw refused("is only \\., which would end the file there");
            }
            in = In.START;
            end = 0;
            if (b == '\n') {
                line++;
                top--;
            }
        } else {
            if (in == In.CLOSED && b != delimiter) {
                throw misplaced();
            }
            in = b == delimiter ? In.START : In.BARE;
            end = end == 0 && b == '\\' ? 1 : end == 1 && b == '.' ? 2 : -1;
        }
    }

    private DataError misplaced() {
        return refused("is left out, and has a quote that does not open a value at the value's start or close it at its"
                + " end: the databases do not end such a line at the same place");
    }

    private DataError noQuote() {
        return refused("holds the character U+" + String.format(java.util.Locale.ROOT, "%04X", quote) + ", which its"
                + " database's reader takes for a quote, in a file whose format names none");
    }

    /** A byte of a row, to a reader that stops: whether the row has as many values as the header, where the byte ends it.
     *  {@code inside}: whether it is inside quotes; {@code its}: its line. */
    private void counted(byte b, boolean inside, long its) {
        if (began == 0) {
            values = 0;
            began = its;
        }
        if (inside) {
            return;
        }
        if (b == '\n' || b == '\r') {
            ends();
        } else if (b == delimiter) {
            values++;
        }
    }

    private void ends() {
        int its = values + 1;
        if (width == 0) {
            width = its;
        } else if (its != width) {
            throw new DataError("the file '" + name + "', line " + began + ": it has more values than the header, or fewer");
        }
        began = 0;
    }

    private void pass(byte b) {
        In was = in;
        long its = line;
        if (lineFeeds) {
            if (returned && b != '\n') {
                throw alone();
            }
            if (b == '\r' && in == In.QUOTES) {
                throw refused("has a carriage return inside a value in quotes: its database's reader lands a line feed"
                        + " there, where another lands what is written");
            }
            returned = b == '\r';
        }
        if (in == In.QUOTES) {
            if (b == quote) {
                in = In.CLOSED;
                end = -1;
            } else if (b == escape) {
                in = In.ESCAPED;
            }
        } else if (in == In.ESCAPED) {
            if (b != quote && b != escape) {
                throw refused("has its escape character before a character that is neither a quote nor itself: one"
                        + " database keeps the escape character there, and another drops it");
            }
            in = In.QUOTES;
        } else if (b == quote) {
            quoteOutsideQuotes();
        } else if (b == '\n' || b == '\r') {
            if (stops && end == 2) {
                throw refused("is only \\., which would end the file there" + (never ? "" : ": it is written in quotes"));
            }
            in = In.START;
            end = 0;
        } else {
            if (in == In.CLOSED && strict && b != delimiter) {
                throw refused("has text after a value's closing quote: the whole value is written in quotes, and a"
                        + " quote in it " + (escape == NONE ? "twice" : "after the escape character"));
            }
            in = b == delimiter ? In.START : In.BARE;
            end = end == 0 && b == '\\' ? 1 : end == 1 && b == '.' ? 2 : -1;
        }
        boolean inside = was == In.QUOTES || was == In.ESCAPED;
        boolean fed = ended && b == '\n';
        ended = b == '\r' && !inside && !lineFeeds;
        if (fed) {
            return;
        }
        // a line ends where a row does, whichever character ends it, or at a line feed inside a value
        if (b == '\n' || ended) {
            line++;
        }
        if (stops && headed) {
            counted(b, inside, its);
        }
    }

    /** A quote where no value in quotes is open: it opens one, or is the second of two, or is of a bare value's text. */
    private void quoteOutsideQuotes() {
        if (never) {
            throw noQuote();
        }
        if (in == In.BARE) {
            if (strict) {
                throw refused("has a quote inside a value that is not in quotes: the value is written in quotes, and"
                        + " the quote " + (escape == NONE ? "twice" : "after the escape character"));
            }
        } else if (in == In.CLOSED && escape != NONE) {
            throw refused("has a quote written twice inside a value: where the format names an escape character, the"
                    + " quote is written after it");
        } else {
            in = In.QUOTES;
        }
        end = -1;
    }

    private DataError alone() {
        return refused("has a carriage return that no line feed follows: its database's reader takes it for a line's"
                + " end, where another reads on past it");
    }

    private DataError refused(String why) {
        return new DataError("the file '" + name + "': line " + line + " " + why);
    }
}
