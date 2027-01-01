// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.Nullable;
import com.legend.base.RunScope;
import com.legend.executionplan.CsvParts;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.PlannedSql;
import net.snowflake.client.api.connection.SnowflakeConnection;
import net.snowflake.client.api.connection.UploadStreamConfig;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.Deflater;
import java.util.zip.DeflaterInputStream;

/** Snowflake's driver sends a file's bytes to a stage by a call of its own. Its cells are JDBC's, JSON among them as its
 *  text. */
public final class SnowflakeCells implements DriverCells {

    @Override
    public @Nullable String jsonText(Object cell) {
        return null;
    }

    /** {@inheritDoc} The driver is given by whoever runs on Snowflake: its classes are asked for on its sessions alone. */
    @Override
    public @Nullable Copying copying(Connection c) throws SQLException {
        return SnowflakeConnector.INSTANCE.jdbcProduct().equals(c.getMetaData().getDatabaseProductName())
                ? new Upload(c) : null;
    }

    /** A file sent in parts, several at a time: a warehouse reads as many files at once as it has processors. */
    private static final class Upload implements Copying {

        private static final int AT_ONCE = 8;

        /** The most bytes of a file that is left to go by itself: beside others, a larger one's copy fills the disk. */
        private static final long SMALL = 16_000_000;

        private final Connection c;
        private volatile @Nullable Sending sending;
        private volatile boolean cancelled;

        Upload(Connection c) {
            this.c = c;
        }

        /** What is on its way, each part read on a thread that is no run's: from {@code copy}, read whole on the run's own.
         *  {@code reading}: what ends the parts where it is closed. */
        private record Sending(DataLoads.Staged copy, Closeable reading, ExecutorService threads, List<Future<Void>> parts) {
        }

        /** {@inheritDoc} The statement is the stage. A file that is no CSV's is not cut, and is sent as it is: it is
         *  compressed in itself. */
        @Override
        public void send(PlannedSql statement, DataRef file, InputStream bytes) throws SQLException, IOException {
            DataLoads.Staged copy = DataLoads.stage(bytes, null);
            ExecutorService threads = Executors.newFixedThreadPool(AT_ONCE);
            try {
                Path path = Path.of(copy.path());
                if (file.format() instanceof DataRef.Csv csv) {
                    CsvParts parts = CsvParts.of(path, csv);
                    begun(copy, parts, threads, parts.all().stream().map(p -> (Callable<Void>) () -> send(statement.text(), parts,
                            p, name(file, p))).toList());
                } else {
                    InputStream whole = Files.newInputStream(path);
                    begun(copy, whole, threads, List.of(() -> {
                        c.unwrap(SnowflakeConnection.class).uploadStream(statement.text(), name(file, new CsvParts.Part(0, 0, 0)),
                                whole, UploadStreamConfig.builder().setCompressData(false).build());
                        return null;
                    }));
                }
            } finally {
                if (sending == null) {
                    threads.shutdown();
                    copy.close();
                }
            }
            if (file.size() > SMALL) {
                ended();
            }
        }

        private void begun(DataLoads.Staged copy, Closeable reading, ExecutorService threads, List<Callable<Void>> parts)
                throws IOException {
            List<Future<Void>> sent = new ArrayList<>();
            sending = new Sending(copy, reading, threads, sent);
            if (cancelled) {
                cancel();   // it came while there was nothing to end
            }
            parts.forEach(part -> sent.add(threads.submit(part)));
        }

        @Override
        public void ended() throws SQLException, IOException {
            Sending its = sending;
            if (its == null) {
                return;
            }
            // left where a cancel finds it until its parts have ended
            try (DataLoads.Staged copy = its.copy(); ExecutorService threads = its.threads(); Closeable reading = its.reading()) {
                // the others end where one failed, as what they read is closed
                for (Future<Void> part : its.parts()) {
                    part.get();
                }
            } catch (ExecutionException e) {
                throw failed(e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("the sending of a file was interrupted", e);
            } finally {
                sending = null;
            }
        }

        /** Compressed as it is read: the driver's own compressing is slower than most lines are. */
        private @Nullable Void send(String stage, CsvParts parts, CsvParts.Part part, String name) throws SQLException,
                IOException {
            Deflater fast = new Deflater(Deflater.BEST_SPEED);
            try (InputStream sent = new DeflaterInputStream(parts.open(part), fast, 1 << 16)) {
                c.unwrap(SnowflakeConnection.class).uploadStream(stage, name, sent, UploadStreamConfig.builder()
                        .setCompressData(false).build());
            } finally {
                fast.end();
            }
            return null;
        }

        /** What the database calls a part of {@code file} where it refuses a line of it. */
        private static String name(DataRef file, CsvParts.Part part) {
            return file.name().replaceAll("[^A-Za-z0-9._-]", "_")
                    + (part.after() == 0 ? "" : "-after-line-" + part.after());
        }

        private static IOException failed(@Nullable Throwable cause) throws SQLException, IOException {
            if (cause instanceof SQLException e) {
                throw e;
            }
            return cause instanceof IOException e ? e : new IOException("a part of a file was not sent", cause);
        }

        /** {@inheritDoc} The driver has no call that ends an upload: its reading ends it. */
        @Override
        public void cancel() throws IOException {
            cancelled = true;
            Sending its = sending;
            if (its != null) {
                its.reading().close();
            }
        }
    }
}
