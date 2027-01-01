// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.executionplan;

import com.legend.error.DataError;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** A Parquet file's bytes, unchanged, refused at their end where the file is cut short or is none: what says its columns is
 *  written last, and each database has words of its own for a file without it. */
final class WholeParquet extends FilterInputStream {

    /** How many bytes the file's mark is, at its start and its end. */
    private static final int MARK = 4;

    private final String name;
    private final byte[] first = new byte[MARK];
    /** The last bytes so far: how long what says the columns is, and the mark. */
    private final byte[] last = new byte[2 * MARK];
    private long size;

    WholeParquet(String name, InputStream bytes) {
        super(bytes);
        this.name = name;
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] into, int from, int length) throws IOException {
        int read = super.read(into, from, length);
        if (read < 0) {
            if (!whole()) {
                throw new DataError("the file '" + name + "' is not a whole Parquet file");
            }
            return read;
        }
        for (int i = 0; i < read && size + i < MARK; i++) {
            first[(int) size + i] = into[from + i];
        }
        int kept = Math.min(read, last.length);
        System.arraycopy(last, kept, last, 0, last.length - kept);
        System.arraycopy(into, from + read - kept, last, last.length - kept, kept);
        size += read;
        return read;
    }

    private boolean whole() {
        long columns = 0;
        for (int i = MARK - 1; i >= 0; i--) {
            columns = columns << 8 | last[i] & 0xff;
        }
        String mark = new String(first, StandardCharsets.ISO_8859_1);
        // PARE: its columns are encrypted, which is the database's to refuse
        return (mark.equals("PAR1") || mark.equals("PARE")) && mark.equals(new String(last, MARK, MARK,
                StandardCharsets.ISO_8859_1)) && columns + 3L * MARK <= size;
    }
}
