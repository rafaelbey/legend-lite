// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.executionplan;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** A CSV file cut between its records, for a database that reads many files at once but each on one processor. Every part
 *  after the first begins with a copy of the file's top, which is no row: its header, a record, or the lines it leaves
 *  out, each ended where its line is, as the database counts them. Closed, it ends the reading of all of them. Whoever
 *  sends such a file cuts it so: Java's runner, and Python's through the native library. */
public final class CsvParts implements java.io.Closeable {

    /** The fewest bytes of a file that a part holds, but for the last. */
    private static final long SIZE = 16_000_000;

    /** The file's bytes from {@code from} to {@code to}: the part's line {@code n} is the file's {@code after + n}. */
    public record Part(long from, long to, long after) {
    }

    private final Path file;
    private final byte[] header;
    private final List<Part> all;
    private volatile boolean closed;

    private CsvParts(Path file, byte[] header, List<Part> all) {
        this.file = file;
        this.header = header;
        this.all = List.copyOf(all);
    }

    /** No byte: what stands for a character the format has not. */
    private static final int NONE = 256;

    public static CsvParts of(Path file, DataRef.Csv csv) throws IOException {
        return of(file, csv, SIZE);
    }

    /** {@code file} in parts of at least {@code size} bytes, the last apart. In UTF-8 no byte of a longer character is an
     *  ASCII one: a file whose delimiter, quote or escape is not is one part. */
    static CsvParts of(Path file, DataRef.Csv csv, long size) throws IOException {
        long length = Files.size(file);
        Character quote = csv.quote();
        Character escape = csv.escape();
        if (length <= size || csv.delimiter() > 127 || quote != null && quote > 127 || escape != null && escape > 127) {
            return new CsvParts(file, new byte[0], List.of(new Part(0, length, 0)));
        }
        return quote != null && escape == null && csv.header() ? headed(file, csv.delimiter(), quote, length, size)
                : laidOut(file, csv, length, size);
    }

    /** The parts of a file with a header, whose cells write their quote twice: the plain file, by a loop that looks
     *  for nothing else. */
    private static CsvParts headed(Path file, char delimiter, char quote, long length, long size) throws IOException {
        List<Part> all = new ArrayList<>();
        long at = 0;
        long lines = 0;
        long header = 0;
        long headerLines = 0;
        Part next = new Part(0, length, 0);
        boolean quoted = false;
        boolean plain = false;   // a quote in a cell that did not begin with one is of its text
        byte[] read = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(file)) {
            for (int n = in.read(read); n > 0; n = in.read(read)) {
                for (int i = 0; i < n; i++) {
                    byte b = read[i];
                    at++;
                    if (b == '\n') {
                        lines++;
                    }
                    if (quoted) {
                        quoted = b != quote;   // one doubled closes the cell and opens it again
                    } else if (b == quote) {
                        quoted = !plain;
                    } else if (b != '\n') {
                        plain = b != delimiter;
                    } else {
                        plain = false;
                        if (header == 0) {
                            header = at;
                            headerLines = lines;
                        } else if (at - next.from() >= size && at < length) {
                            all.add(new Part(next.from(), at, next.after()));
                            next = new Part(at, length, lines - headerLines);
                        }
                    }
                }
            }
        }
        all.add(next);
        return cut(file, header, all);
    }

    /** The parts of a file laid out any other way: with no header, lines left out at its top, no quote, or an escape
     *  character, after which a byte is of its cell's text. */
    private static CsvParts laidOut(Path file, DataRef.Csv csv, long length, long size) throws IOException {
        int delimiter = csv.delimiter();
        int quote = csv.quote() == null ? NONE : csv.quote();
        int escape = csv.escape() == null ? NONE : csv.escape();
        List<Part> all = new ArrayList<>();
        long at = 0;
        long lines = 0;
        long header = 0;
        long headerLines = 0;
        int leftOut = csv.skipped();
        boolean headed = !csv.header();
        Part next = new Part(0, length, 0);
        boolean quoted = false;
        boolean escaped = false;
        boolean plain = false;
        byte[] read = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(file)) {
            for (int n = in.read(read); n > 0; n = in.read(read)) {
                int i = 0;
                // a byte-order mark at the file's start is no text of the first value: its database reads past it
                if (at == 0 && n >= 3 && read[0] == (byte) 0xef && read[1] == (byte) 0xbb && read[2] == (byte) 0xbf) {
                    i = 3;
                    at = 3;
                }
                // a line left out ends where its line does, as the database counts them
                for (; i < n && headerLines < leftOut; i++) {
                    at++;
                    if (read[i] == '\n') {
                        lines++;
                        headerLines++;
                        header = at;
                    }
                }
                for (; i < n; i++) {
                    byte b = read[i];
                    at++;
                    if (b == '\n') {
                        lines++;
                    }
                    if (escaped) {
                        escaped = false;
                    } else if (quoted) {
                        escaped = b == escape;
                        quoted = b != quote;
                    } else if (b == quote) {
                        quoted = !plain;
                    } else if (b != '\n') {
                        plain = b != delimiter;
                    } else {
                        plain = false;
                        if (!headed) {
                            headed = true;
                            header = at;
                            headerLines = lines;
                        } else if (at - next.from() >= size && at < length) {
                            all.add(new Part(next.from(), at, next.after()));
                            next = new Part(at, length, lines - headerLines);
                        }
                    }
                }
            }
        }
        all.add(next);
        return cut(file, header, all);
    }

    private static CsvParts cut(Path file, long header, List<Part> all) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return new CsvParts(file, all.size() == 1 ? new byte[0] : in.readNBytes(Math.toIntExact(header)), all);
        }
    }

    public List<Part> all() {
        return all;
    }

    /** How many bytes of the file's top each part after the first begins with. */
    public int top() {
        return header.length;
    }

    /** {@code part} as a file of its own. */
    public InputStream open(Part part) throws IOException {
        InputStream rows = Files.newInputStream(file);
        rows.skipNBytes(part.from());
        return new SequenceInputStream(new ByteArrayInputStream(part.from() == 0 ? new byte[0] : header),
                new FilterInputStream(rows) {
                    private long left = part.to() - part.from();

                    @Override
                    public int read() throws IOException {
                        byte[] one = new byte[1];
                        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
                    }

                    @Override
                    public int read(byte[] into, int from, int most) throws IOException {
                        if (closed) {
                            throw new IOException("the sending of the file was stopped");
                        }
                        int n = left == 0 ? -1 : in.read(into, from, (int) Math.min(most, left));
                        left -= Math.max(n, 0);
                        return n;
                    }
                });
    }

    @Override
    public void close() {
        closed = true;
    }
}
