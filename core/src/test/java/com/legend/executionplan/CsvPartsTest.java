// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.executionplan;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where a CSV file is cut, and that its parts are the file. */
class CsvPartsTest {

    @TempDir
    Path dir;

    /** {@code text}'s parts, cut at the first record's end past {@code size} bytes: together the file, each after the first
     *  with the file's header, whose lines are {@code above}, before it, and each line told by the file's own number. */
    private List<String> cut(String text, DataRef.Csv csv, int above, long size) throws IOException {
        Path file = Files.writeString(dir.resolve("file.csv"), text);
        List<String> lines = text.lines().toList();
        String header = text.lines().limit(above).reduce("", (a, b) -> a + b + "\n");
        List<String> all = new ArrayList<>();
        StringBuilder together = new StringBuilder();
        try (CsvParts parts = CsvParts.of(file, csv, size)) {
            for (CsvParts.Part part : parts.all()) {
                try (InputStream in = parts.open(part)) {
                    all.add(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
                List<String> own = all.getLast().lines().toList();
                for (int i = above; i < own.size(); i++) {
                    assertEquals(lines.get((int) part.after() + i), own.get(i), "line " + (i + 1) + " of " + part);
                }
                assertTrue(all.getLast().startsWith(header), all.getLast());
                assertEquals(parts.all().size() == 1 ? 0 : header.getBytes(StandardCharsets.UTF_8).length, parts.top());
                together.append(together.isEmpty() ? all.getLast() : all.getLast().substring(header.length()));
            }
        }
        assertEquals(text, together.toString());
        return all;
    }

    @Test
    void aFileIsCutBetweenItsRecords() throws IOException {
        DataRef.Csv csv = DataRef.Csv.DEFAULT;
        assertEquals(List.of("ID,N\na,1\n", "ID,N\nb,2\nc,3\n", "ID,N\nd,4\n"), cut("ID,N\na,1\nb,2\nc,3\nd,4\n", csv, 1, 8));
        assertEquals(List.of("ID,N\na,1\n", "ID,N\nb,2\nc,3"), cut("ID,N\na,1\nb,2\nc,3", csv, 1, 8));
        // a line's end, a separator and a quote are of the text of a cell in quotes
        assertEquals(List.of("ID,N\n\"a\nb\",1\n", "ID,N\n\"x\"\"\n,\n\",2\n", "ID,N\nc,3\n"),
                cut("ID,N\n\"a\nb\",1\n\"x\"\"\n,\n\",2\nc,3\n", csv, 1, 6));
        // and a quote is of the text of one that does not begin with it
        assertEquals(List.of("ID,N\na\"b,1\n", "ID,N\nb\"\"c,2\n", "ID,N\n \"c,3\n", "ID,N\nd,4\n"),
                cut("ID,N\na\"b,1\nb\"\"c,2\n \"c,3\nd,4\n", csv, 1, 6));
        assertEquals(List.of("\"I\nD\",N\na,1\n", "\"I\nD\",N\nb,2\n"), cut("\"I\nD\",N\na,1\nb,2\n", csv, 2, 9));
        assertEquals(List.of("ID|N\n'a\nb'|1\n", "ID|N\nb|2\n"), cut("ID|N\n'a\nb'|1\nb|2\n", new DataRef.Csv('|', '\''), 1, 6));
    }

    /** As the file's format lays it out: no header, or lines left out at its top; no quote; and an escape character, after
     *  which a quote is of a cell's text. */
    @Test
    void aFileIsCutAsItIsLaidOut() throws IOException {
        assertEquals(List.of("a|1\nb|2\n", "c|3\nd|4\n"), cut("a|1\nb|2\nc|3\nd|4\n", new DataRef.Csv('|', null, null, false,
                0), 0, 5));
        assertEquals(List.of("made by\nID,N\na,1\n", "made by\nID,N\nb,2\n"), cut("made by\nID,N\na,1\nb,2\n",
                new DataRef.Csv(',', '"', null, false, 2), 2, 4));
        // a line left out ends where its line does, whatever it holds: the database counts lines there
        assertEquals(List.of("it's\nID,N\na,1\n", "it's\nID,N\nb,2\n"), cut("it's\nID,N\na,1\nb,2\n",
                new DataRef.Csv(',', '\'', null, false, 2), 2, 4));
        // a byte-order mark at the file's start is no text of the first cell, whose quote opens it
        assertEquals(List.of("\uFEFF\"a,\",1\n", "b,2\n\"x\ny\",3\n"), cut("\uFEFF\"a,\",1\nb,2\n\"x\ny\",3\n",
                new DataRef.Csv(',', '"', null, false, 0), 0, 9));
        // with no quote, one opens no cell
        assertEquals(List.of("\"a,1\n", "b\",2\n"), cut("\"a,1\nb\",2\n", new DataRef.Csv(',', null, null, false, 0), 0,
                2));
        assertEquals(List.of("\"a\\\"\nb\",1\n", "\"c\\\\\",2\n", "d,3\n"), cut("\"a\\\"\nb\",1\n\"c\\\\\",2\nd,3\n",
                new DataRef.Csv(',', '"', '\\', false, 0), 0, 4));
    }

    /** What the database is to refuse, or read whole, it is given whole. */
    @Test
    void aFileIsNotCutWhereItsRecordsCannotBeTold() throws IOException {
        for (String text : List.of("", "ID,N\n", "ID,N", "ID,N\n\"a,1\nb,2\nc,3\nd,4\n")) {
            assertEquals(List.of(text), cut(text, DataRef.Csv.DEFAULT, 0, 2));
        }
        String another = "ID¦N\næ\"b¦1\nc¦2\n";
        assertEquals(List.of(another), cut(another, new DataRef.Csv('¦', '"'), 0, 2));
    }

    @Test
    void closedItEndsTheReadingOfItsParts() throws IOException {
        try (CsvParts parts = CsvParts.of(Files.writeString(dir.resolve("file.csv"), "ID\n1\n2\n"), DataRef.Csv.DEFAULT, 3);
                InputStream second = parts.open(parts.all().get(1))) {
            assertEquals("ID\n", new String(second.readNBytes(3), StandardCharsets.UTF_8));
            parts.close();
            assertThrows(IOException.class, second::read);
        }
    }
}
