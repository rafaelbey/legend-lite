// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.error.DataError;
import com.legend.executionplan.CsvAsWritten;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.DataStores;

import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * A FILE'S LOAD, ITS DATA (docs/DATA_IN_THE_PLAN_2026_11_09.md 2.7, 2026-11-09): the reference resolved through the
 * stores the run was given, its bytes read once and never held whole, refused at their end unless their size and digest
 * are the plan's; what the database reads of them is a copy of the runner's own, or the bytes as they pass. The plan
 * runner sends the statements ({@code PlanRunner.seed}: it is the one caller of a session's statements); nothing here
 * touches a session.
 */
final class DataLoads {

    private DataLoads() {
    }

    /** The runner's own copy of verified bytes, deleted when closed: what the database reads is what was verified, at a
     *  short path of the runner's (a store's path may be long: Windows refuses past 260 characters). */
    static final class Staged implements AutoCloseable {
        private final java.nio.file.Path path;

        private Staged(java.nio.file.Path path) {
            this.path = path;
        }

        /** The copy's path, bound to each load statement's {@code ?}. */
        String path() {
            return path.toString();
        }

        @Override
        public void close() {
            try {
                java.nio.file.Files.deleteIfExists(path);
            } catch (java.io.IOException e) {
                // the copy is the runner's scratch: a delete that fails leaves it to the temporary directory's own
                // cleaning, and the load stands
                path.toFile().deleteOnExit();
            }
        }
    }

    /** {@code bytes}, to their end, in a new file of the runner's own: a private temporary file, or a fresh file in
     *  {@code folder}, the one its session's database reads files from (null: none; A2b, 2026-12-10). */
    static Staged stage(InputStream bytes, Sessions.@com.legend.base.Nullable FileFolder folder) {
        try {
            // a private temporary file; inside the folder the session's database reads files from where it names one
            // (Sessions.FileFolder, A2b): a fresh file there (owner-only where POSIX), its absolute path what the database reads
            java.nio.file.Path staged = folder == null ? java.nio.file.Files.createTempFile("legend-load-", ".csv")
                    : java.nio.file.Files.createTempFile(folder.path(), "legend-load-", ".csv");
            Staged copy = new Staged(staged);
            boolean written = false;
            // written into the file just made, so it stays its owner's alone
            try (java.io.OutputStream out = java.nio.file.Files.newOutputStream(staged)) {
                bytes.transferTo(out);
                written = true;
            } finally {
                if (!written) {
                    // a copy half written is deleted, never left behind (A2b's follow-up, 3); the failure goes on
                    copy.close();
                }
            }
            return copy;
        } catch (java.io.IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The bytes {@code file} loads into {@code database}, within its size limit: the model's own text from its load's
     *  bundle ({@code content}), any other file's through {@code stores}, refused once the last of them has been read
     *  unless their size and SHA-256 are the reference's (the design's P6: the plan loads what it was planned against, on
     *  every machine), and at a line that database would read as another ({@link CsvAsWritten#readBy}). */
    static InputStream bytes(com.legend.executionplan.ExecutionPlan.LoadStep.File file,
            com.legend.executionplan.DatabaseType database, java.util.Map<String, String> content, DataStores stores) {
        DataRef ref = file.ref();
        // the bundle's text: checked against its digest where a plan is read (PlanJson.read), or the planner's own
        InputStream bytes = ref.namespace() == DataRef.Namespace.CONTENT
                ? new java.io.ByteArrayInputStream(java.util.Objects.requireNonNull(content.get(ref.digest()),
                        "a load's bundle holds every digest its steps read").getBytes(
                        java.nio.charset.StandardCharsets.UTF_8))
                : opened(ref, stores);
        if (ref.size() > file.sizeLimitMegabytes() * 1024L * 1024L) {
            com.legend.base.DataSize.TooLarge e = com.legend.base.DataSize.refusal(
                    ref.namespace() == DataRef.Namespace.RESOURCE ? "/" + ref.name() : ref.name(), ref.size(),
                    characters(bytes), file.sizeLimitMegabytes());
            // the refusal's record (J25, 2026-11-17; the one error model, 2026-11-21): legend-pure's sentence of it is
            // the edge's
            throw DataError.fileTooLarge(e.path(), e.bytes(), e.characters(), e.limitMegabytes(), e);
        }
        return CsvAsWritten.readBy(database, ref.name(), ref.format(), bytes);
    }

    private static InputStream opened(DataRef ref, DataStores stores) {
        try {
            return new Verified(ref, stores.open(ref));
        } catch (IllegalStateException | UncheckedIOException e) {
            throw new DataError("the plan's data '" + ref.name() + "': " + e.getMessage(), e);
        }
    }

    /** The length of {@code bytes}' UTF-8 text, which is read to its end and closed. */
    private static long characters(InputStream bytes) {
        try (java.io.Reader text = new java.io.InputStreamReader(bytes, java.nio.charset.StandardCharsets.UTF_8)) {
            return text.transferTo(java.io.Writer.nullWriter());
        } catch (java.io.IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A reference's bytes as they pass, refused at their end unless they are the plan's: whoever reads them to the end
     *  has read what was planned. A stopped run reads no further. */
    private static final class Verified extends java.io.FilterInputStream {
        private final DataRef ref;
        private final java.security.MessageDigest digest = DataStores.sha256();
        private long size;
        private boolean ended;

        Verified(DataRef ref, InputStream bytes) {
            super(bytes);
            this.ref = ref;
        }

        @Override
        public int read() throws java.io.IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] into, int from, int length) throws java.io.IOException {
            com.legend.base.RunScope.control().check();
            int read = super.read(into, from, length);
            if (read >= 0) {
                digest.update(into, from, read);
                size += read;
            } else if (!ended) {
                ended = true;
                String actual = java.util.HexFormat.of().formatHex(digest.digest());
                if (size != ref.size() || !actual.equals(ref.digest())) {
                    throw new DataError("the plan's data '" + ref.name() + "' is not the data it was planned against: "
                            + size + " bytes of digest " + actual + ", where the plan names " + ref.size()
                            + " bytes of digest " + ref.digest(), new IllegalStateException(ref.name()));
                }
            }
            return read;
        }
    }
}
