// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.executionplan;

import com.legend.error.DataError;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** What a CSV file's bytes are refused at as they pass, and that those that pass are the file's. */
class CsvAsWrittenTest {

    private static final DataRef.Csv ESCAPED = new DataRef.Csv(',', '"', '\\', false, 0);
    private static final DataRef.Csv BARE = new DataRef.Csv('|', null, null, false, 0);

    /** What reading {@code text} to its end says: nothing where it passes whole. */
    private static String read(DataRef.Csv csv, boolean strict, byte[] text) throws IOException {
        InputStream bytes = new ByteArrayInputStream(text);
        try (InputStream in = strict ? CsvAsWritten.strict("f.csv", csv, '\u0001', bytes) : CsvAsWritten.escapes("f.csv", csv,
                bytes)) {
            assertEquals(Arrays.toString(text), Arrays.toString(in.readAllBytes()));
            return "";
        } catch (DataError refused) {
            return String.valueOf(refused.getMessage());
        }
    }

    private static String read(DataRef.Csv csv, boolean strict, String text) throws IOException {
        return read(csv, strict, text.getBytes(StandardCharsets.UTF_8));
    }

    /** What a strict reader that makes every line's end a line feed says of {@code text}. */
    private static String lineFeeds(DataRef.Csv csv, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        try (InputStream in = CsvAsWritten.lineFeeds("f.csv", csv, new ByteArrayInputStream(bytes))) {
            assertEquals(Arrays.toString(bytes), Arrays.toString(in.readAllBytes()));
            return "";
        } catch (DataError refused) {
            return String.valueOf(refused.getMessage());
        }
    }

    /** Where every reader reads a file alike there is nothing to refuse: one with no escape character and no line left
     *  out, whatever its header holds, which its database's own reader reads. */
    @Test
    void aFileEveryReaderReadsAlikeIsReadAsItIs() {
        InputStream bytes = InputStream.nullInputStream();
        assertSame(bytes, CsvAsWritten.escapes("f.csv", DataRef.Csv.DEFAULT, bytes));
        assertSame(bytes, CsvAsWritten.escapes("f.csv", BARE, bytes));
        assertSame(bytes, CsvAsWritten.escapes("f.csv", new DataRef.Csv(',', '"', null, false, 0), bytes));
    }

    /** A line left out ends where its line does to one reader, where its quotes close to another, and where a value in
     *  quotes does to a third: it holds no line's end but its own, and a quote in it opens a value and closes it. What
     *  else it holds is its own, and the rows after it are checked as rows. */
    @Test
    void aLineLeftOutEndsWhereEveryReaderEndsIt() throws IOException {
        DataRef.Csv two = new DataRef.Csv(',', '"', null, false, 2);
        DataRef.Csv escaped = new DataRef.Csv(',', '"', '\\', false, 1);
        String misplaced = " is left out, and has a quote that does not open a value at the value's start or close it at"
                + " its end: the databases do not end such a line at the same place";
        String inQuotes = " is left out, and has a line's end inside quotes: one database ends the line there, and another"
                + " where the quotes close";
        String returned = " is left out, and has a carriage return that no line feed follows: one database reads on past"
                + " it, and another takes it for a line's end";
        for (boolean strict : new boolean[] {false, true}) {
            assertEquals("", read(two, strict, "\"made by\",\"a \"\"b\"\"\"\r\nany, width\n\"x\ny\",1\n"));
            assertEquals("", read(two, strict, "one line alone"));
            assertEquals("", read(two, strict, "one line\r"));
            assertEquals("", read(escaped, strict, "\"C:\\temp\",\"a\\\"b\",c\\d,\"e\\\\\"\n\"x\\\\\",1\n"));
            Map<String, String> refused = new LinkedHashMap<>();
            refused.put("made by\n\"Report\nx,1\n", "line 2" + inQuotes);
            refused.put("\"Rep\rort\",z\nmade by\nx,1\n", "line 1" + inQuotes);
            refused.put("Rep\rort\nmade by\nx,1\n", "line 1" + returned);
            refused.put("made by\r\r\nby\nx,1\n", "line 1" + returned);
            refused.put("Rep\"ort\nfor March\nx,1\n", "line 1" + misplaced);
            refused.put("made by\n \"a\"\nx,1\n", "line 2" + misplaced);
            refused.put("made by\n\"a\"b\"c\"\nx,1\n", "line 2" + misplaced);
            refused.put("made by\n\"a\" ,b\nx,1\n", "line 2" + misplaced);
            for (Map.Entry<String, String> file : refused.entrySet()) {
                assertEquals("the file 'f.csv': " + file.getValue(), read(two, strict, file.getKey()), file.getKey());
            }
            assertEquals("the file 'f.csv': line 1" + inQuotes, read(escaped, strict, "\"a\\\nx,1\n"));
            assertEquals("the file 'f.csv': line 1" + misplaced, read(escaped, strict, "\"a\"\"b\"\nx,1\n"));
            assertEquals("the file 'f.csv': line 2 has its escape character before a character that is neither a quote nor"
                    + " itself: one database keeps the escape character there, and another drops it",
                    read(escaped, strict, "\"C:\\temp\"\n\"C:\\temp\",1\n"));
        }
        // past the lines left out, a reader that is not strict reads a quote as every other does
        assertEquals("", read(two, false, "a\nb\nRep\"ort,\"c\" d\n"));
        assertEquals("the file 'f.csv': line 3 has a quote inside a value that is not in quotes: the value is written in"
                + " quotes, and the quote twice", read(two, true, "a\nb\nRep\"ort\n"));
        // what a strict reader alone takes otherwise, in a line left out as in a row
        DataRef.Csv bare = new DataRef.Csv('|', null, null, false, 1);
        assertEquals("", read(bare, false, "made\u0001by \"\na|b\n"));
        assertEquals("the file 'f.csv': line 1 holds the character U+0001, which its database's reader takes for a quote, in"
                + " a file whose format names none", read(bare, true, "made\u0001by\na|b\n"));
        assertEquals("the file 'f.csv': line 1 is only \\., which would end the file there", read(bare, true, "\\.\r\na|b\n"));
        assertEquals("the file 'f.csv': line 1" + returned, read(bare, false, "made\rby\na|b\n"));
    }

    /** A byte-order mark at the file's start: a strict reader takes it for text, so it is refused where the first line is
     *  a row, left to that reader's own check of a header it reads, and of no account in a line left out; to the other
     *  readers it is no part of the first value. In a line left out one of those takes it for text too, and the first
     *  value's quotes with it: between them that value holds nothing the reader would end it at. */
    @Test
    void aByteOrderMarkIsTextToOneReaderAndNoneToAnother() throws IOException {
        String starts = "the file 'f.csv': line 1 starts with a byte-order mark, which its database's reader takes for text"
                + " of the first value, where another reads past it";
        assertEquals(starts, read(new DataRef.Csv(',', '"', null, false, 0), true, "\uFEFFx,1\n"));
        assertEquals(starts, read(BARE, true, "\uFEFF"));
        assertEquals("", read(BARE, true, "x|\uFEFF1\n\uFEFFy|2\n"));
        assertEquals("", read(BARE, true, new byte[] {(byte) 0xef, (byte) 0xbb, 'x', '|', '1', '\n'}));
        assertEquals("", read(DataRef.Csv.DEFAULT, true, "\uFEFFA,B\nx,1\n"));
        DataRef.Csv one = new DataRef.Csv(',', '"', null, false, 1);
        for (boolean strict : new boolean[] {false, true}) {
            assertEquals("", read(one, strict, "\uFEFFany, title\n\"x\",1\n"));
            assertEquals("", read(one, strict, "\uFEFF\n\"x\",1\n"));
            assertEquals("", read(one, strict, "\uFEFF\"A\",\"B, C\"\nx,1\n"));
            assertEquals("", read(one, strict, "\uFEFF\"\"\r\n\"x\",1\n"));
            for (String first : List.of("\",\"", "\"a,\",b", "\"a,b\"", "\"a\"\"b\"")) {
                assertEquals("the file 'f.csv': line 1 is left out, and its first value, after the file's byte-order mark,"
                        + " holds between its quotes the character that parts values, an escape character or a quote: one"
                        + " database takes the mark for text of that value, and its quotes for text with it",
                        read(one, strict, "\uFEFF" + first + "\nx,1\n"), first);
            }
        }
        assertEquals("the file 'f.csv': line 1 is left out, and its first value, after the file's byte-order mark, holds"
                + " between its quotes the character that parts values, an escape character or a quote: one database takes"
                + " the mark for text of that value, and its quotes for text with it",
                read(new DataRef.Csv(',', '"', '\\', false, 1), false, "\uFEFF\"a\\\"b\"\nx,1\n"));
        // to a reader that reads past it, the first value begins after it: its quote opens it, and its escapes are checked
        assertEquals("", read(ESCAPED, false, "\uFEFF\"a\\\"b\",1\n"));
        assertEquals("the file 'f.csv': line 1 has its escape character before a character that is neither a quote nor"
                + " itself: one database keeps the escape character there, and another drops it",
                read(ESCAPED, false, "\uFEFF\"a\\xb\",1\n"));
        // the other strict reader takes the mark for text too, and does not stop at a line that is only \.
        DataRef.Csv quoted = new DataRef.Csv(',', '"', null, false, 0);
        assertEquals(starts, lineFeeds(quoted, "\uFEFF\"a\",1\n"));
        assertEquals("", lineFeeds(DataRef.Csv.DEFAULT, "\uFEFFA,B\nx,1\n"));
        assertEquals("", lineFeeds(one, "\uFEFFany, title\n\"x\",1\n"));
        assertEquals("", lineFeeds(quoted, "a,1\n\\.\nx,\uFEFF2\n"));
    }

    /** A reader that makes every line's end a line feed lands a carriage return inside a value in quotes as one, and
     *  takes one that no line feed follows for a line's end: both are refused. Where a value in quotes begins is not
     *  left to that reader, which opens one after a blank of its own choosing: it is strict, so a quote stands only at
     *  a value's start, at its end, or twice inside it. A carriage return before a line's line feed is that line's end
     *  to every reader. */
    @Test
    void aCarriageReturnIsOnlyOfALinesEndToAReaderThatWritesLineFeeds() throws IOException {
        DataRef.Csv quoted = new DataRef.Csv(',', '"', null, false, 0);
        String inside = "has a carriage return inside a value in quotes: its database's reader lands a line feed there, where"
                + " another lands what is written";
        String alone = "has a carriage return that no line feed follows: its database's reader takes it for a line's end,"
                + " where another reads on past it";
        String misplaced = "has a quote inside a value that is not in quotes: the value is written in quotes, and the quote"
                + " twice";
        String after = "has text after a value's closing quote: the whole value is written in quotes, and a quote in it twice";
        assertEquals("the file 'f.csv': line 1 " + inside, lineFeeds(quoted, "1,\"c\r\nd\"\r\n2,b\r\n"));
        assertEquals("the file 'f.csv': line 2 " + inside, lineFeeds(quoted, "1,a\n2,\"c\rd\"\n"));
        assertEquals("the file 'f.csv': line 1 " + inside, lineFeeds(quoted, "\"a\"\"\r\",1\n"));
        assertEquals("the file 'f.csv': line 1 " + alone, lineFeeds(quoted, "1,a\r2,b\n"));
        assertEquals("the file 'f.csv': line 2 " + alone, lineFeeds(quoted, "1,a\n2,b\r"));
        assertEquals("the file 'f.csv': line 1 " + alone, lineFeeds(BARE, "a\rb|1\n"));
        // a blank before a value's opening quote, which that reader reads past: a space, a tab, a vertical tab, a form
        // feed, with a carriage return in the value or none
        for (String blank : List.of(" ", "  ", "\t", "\u000b", "\f", "\u00a0")) {
            assertEquals("the file 'f.csv': line 1 " + misplaced, lineFeeds(quoted, "1," + blank + "\"c\r\nd\"\n"), blank);
            assertEquals("the file 'f.csv': line 1 " + misplaced, lineFeeds(quoted, "1," + blank + "\"a\"\n"), blank);
        }
        assertEquals("the file 'f.csv': line 1 " + misplaced, lineFeeds(quoted, "1,d\"e\n"));
        assertEquals("the file 'f.csv': line 1 " + after, lineFeeds(quoted, "\"a\" ,1\n"));
        assertEquals("the file 'f.csv': line 1 " + after, lineFeeds(quoted, "\"a\"b,1\n"));
        assertEquals("", lineFeeds(quoted, "1,a\r\n2,\"b\nc\"\r\n3,\"d\"\"e\"\r\n4, f g\t\r\n\"\",\r\n"));
        assertEquals("", lineFeeds(BARE, "a\"b|1\r\nc|2\r\n"));
        // the other readers land what is written: nothing is asked of their files
        byte[] bytes = "1,\"c\r\nd\"\r\n".getBytes(StandardCharsets.UTF_8);
        ByteArrayInputStream in = new ByteArrayInputStream(bytes);
        assertSame(in, CsvAsWritten.escapes("f.csv", quoted, in));
    }

    /** An escape character stands before a quote or itself, inside a value in quotes; outside one it is a character. */
    @Test
    void anEscapeCharacterIsReadAlikeOrRefused() throws IOException {
        for (boolean strict : new boolean[] {false, true}) {
            assertEquals("", read(ESCAPED, strict, "\"a\\\"b\",\"c\\\\\"\nd\\e,\\\n\"f\n\\\"g\",h\n"));
            assertEquals("the file 'f.csv': line 2 has its escape character before a character that is neither a quote nor"
                    + " itself: one database keeps the escape character there, and another drops it",
                    read(ESCAPED, strict, "a,b\n\"c\\nd\"\n"));
            assertEquals("the file 'f.csv': line 1 has a quote written twice inside a value: where the format names an escape"
                    + " character, the quote is written after it", read(ESCAPED, strict, "\"a\"\"b\"\n"));
        }
        // what one reader alone takes for other rows is that reader's to refuse
        assertEquals("", read(ESCAPED, false, "a\"b,\"c\" d\n\\.\n"));
        assertEquals("the file 'f.csv': line 1 has a quote inside a value that is not in quotes: the value is written in"
                + " quotes, and the quote after the escape character", read(ESCAPED, true, "a\"b\n"));
        assertEquals("the file 'f.csv': line 1 has text after a value's closing quote: the whole value is written in quotes,"
                + " and a quote in it after the escape character", read(ESCAPED, true, "\"c\" d\n"));
    }

    /** A strict reader of a file with no quote is told a character for one: the file holds none of it, and any other byte
     *  is the file's. */
    @Test
    void aFileWithNoQuoteHoldsNoneToAStrictReader() throws IOException {
        assertEquals("", read(BARE, true, "\"a|b\"c\n\"|\n"));
        assertEquals("", read(BARE, true, new byte[] {'a', (byte) 0xff, '|', (byte) 0xc3, (byte) 0xa9, '\n'}));
        assertEquals("the file 'f.csv': line 2 holds the character U+0001, which its database's reader takes for a quote, in"
                + " a file whose format names none", read(BARE, true, "a|b\nc|\u0001\n"));
        assertEquals("the file 'f.csv': line 2 is only \\., which would end the file there", read(BARE, true, "a|b\n\\.\n"));
        // the character that parts a file's values is its own: the reader is told another
        assertEquals("", readTold(new DataRef.Csv('\u0001', null, null, false, 0), '\u0002', "a\u0001b\n"));
        assertEquals("the file 'f.csv': line 1 holds the character U+0002, which its database's reader takes for a quote, in"
                + " a file whose format names none", readTold(new DataRef.Csv('\u0001', null, null, false, 0), '\u0002',
                        "a\u0001\u0002\n"));
    }

    /** A row of another width than the header is told by the line it begins on, as an editor counts lines, whatever they end in. */
    @Test
    void aRowOfAnotherWidthIsToldByItsLine() throws IOException {
        DataRef.Csv headed = new DataRef.Csv(',', '"', null, true, 0);
        for (String end : List.of("\n", "\r\n")) {
            String good = "A,B" + end + "1,\"x\ny,z\"" + end + "2," + end;
            assertEquals("", read(headed, true, good));
            assertEquals("", read(headed, true, good + "3,\"\""));
            for (String row : List.of("3", "3,4,5", "", "\"3\n,\"")) {
                assertEquals("the file 'f.csv', line 5: it has more values than the header, or fewer", read(headed, true, good + row + end
                        + "4,4" + end));
            }
            assertEquals("the file 'f.csv', line 5: it has more values than the header, or fewer", read(headed, true, good + "3,4,"));
        }
        assertEquals("the file 'f.csv', line 4: it has more values than the header, or fewer", read(headed, true, "A,B\r1,2\r3,4\r5\r"));
        // a quote that nothing closes is its reader's to say
        assertEquals("", read(headed, true, "A,B\n1,\"2\n3,4\n"));
        // with no header its reader alone knows how many a row has
        assertEquals("", read(new DataRef.Csv(',', '"', null, false, 0), true, "1\n1,2\n"));
    }

    private static String readTold(DataRef.Csv csv, char noQuote, String text) throws IOException {
        try (InputStream in = CsvAsWritten.strict("f.csv", csv, noQuote, new ByteArrayInputStream(text.getBytes(
                StandardCharsets.UTF_8)))) {
            in.readAllBytes();
            return "";
        } catch (DataError refused) {
            return String.valueOf(refused.getMessage());
        }
    }
}
