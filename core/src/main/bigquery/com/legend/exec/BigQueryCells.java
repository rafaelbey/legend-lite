// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.google.cloud.bigquery.BigQuery;
import com.google.cloud.bigquery.BigQueryError;
import com.google.cloud.bigquery.BigQueryException;
import com.google.cloud.bigquery.BigQueryOptions;
import com.google.cloud.bigquery.CsvOptions;
import com.google.cloud.bigquery.Dataset;
import com.google.cloud.bigquery.DatasetId;
import com.google.cloud.bigquery.FormatOptions;
import com.google.cloud.bigquery.Job;
import com.google.cloud.bigquery.JobId;
import com.google.cloud.bigquery.TableDataWriteChannel;
import com.google.cloud.bigquery.TableId;
import com.google.cloud.bigquery.WriteChannelConfiguration;
import com.google.cloud.bigquery.jdbc.BigQueryConnection;
import com.legend.base.Nullable;
import com.legend.base.RunScope;
import com.legend.error.DataError;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.PlannedSql;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.channels.WritableByteChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;

/** BigQuery's driver sends no file: the client it is built on does, as a load job of the driver's session. Its cells are
 *  JDBC's, JSON among them as its text. */
public final class BigQueryCells implements DriverCells {

    @Override
    public @Nullable String jsonText(Object cell) {
        return null;
    }

    /** {@inheritDoc} The driver is given by whoever runs on BigQuery: its classes are asked for on its sessions alone. */
    @Override
    public @Nullable Copying copying(Connection c) throws SQLException {
        return BigQueryConnector.INSTANCE.jdbcProduct().equals(c.getMetaData().getDatabaseProductName()) ? new Upload(c)
                : null;
    }

    /** A file sent as a load job. It holds no type of the driver's: a class of this program is read without it. */
    private static final class Upload implements Copying {

        private static final Duration ASKED_EVERY = Duration.ofMillis(200);

        private final Connection c;
        private volatile @Nullable Runnable ending;

        Upload(Connection c) {
            this.c = c;
        }

        /** {@inheritDoc} The statement is the name of a table of the session's own, whose columns are texts: a load
         *  converts none. */
        @Override
        public void send(PlannedSql statement, DataRef file, InputStream bytes) throws SQLException, IOException {
            BigQueryConnection session = c.unwrap(BigQueryConnection.class);
            BigQuery client = BigQueryOptions.newBuilder().setProjectId(session.getCatalog()).build().getService();
            DataRef.Csv csv = (DataRef.Csv) file.format();
            // named as the type its taker names, by a cast: a value taken as a wider type of the driver's has both
            // read as its class is, and a class of this program is read without the driver
            Object written = CsvOptions.newBuilder().setFieldDelimiter(String.valueOf(csv.delimiter()))
                    .setQuote(csv.quote() == null ? "" : String.valueOf(csv.quote())).setSkipLeadingRows(csv.skipped())
                    .setAllowQuotedNewLines(true).setPreserveAsciiControlCharacters(true)
                    .setEncoding(StandardCharsets.UTF_8).build();
            WriteChannelConfiguration into = WriteChannelConfiguration.newBuilder(TableId.of("_SESSION", statement.text()))
                    .setFormatOptions((FormatOptions) written)
                    .setConnectionProperties(List.of(session.getSessionInfoConnectionProperty())).build();
            try {
                TableDataWriteChannel job = client.writer(JobId.newBuilder().setRandomJob().setLocation(place(client,
                        session)).build(), into);
                write(bytes, job, file.name());
                // its bytes all sent, the job begins: one that failed before leaves none
                job.close();
                Job load = job.getJob();
                if (load != null) {
                    await(client, load);
                }
            } catch (RuntimeException e) {
                // no catch names the driver's own: a class with one is not read without the driver
                if (e instanceof BigQueryException) {
                    throw new SQLException(e.getMessage(), e);
                }
                throw e;
            }
        }

        /** Where the session runs, which its load says too: its dataset's part of the world. */
        private static @Nullable String place(BigQuery client, BigQueryConnection session) {
            Dataset dataset = client.getDataset(DatasetId.of(session.getDefaultDataset().getDataset()));
            return dataset == null ? null : dataset.getLocation();
        }

        /** The job's end, asked for five times a second: its own wait asks after a second, and a small file is loaded in
         *  less. The run's stop ends the asking. */
        private void await(BigQuery client, Job load) throws SQLException {
            JobId id = load.getJobId();
            ending = () -> client.cancel(id);
            while (!load.isDone()) {
                Wait.pause(ASKED_EVERY, RunScope.control());
            }
            Job done = load.reload();
            if (done == null) {
                throw new SQLException("the load job is gone");
            }
            BigQueryError refused = done.getStatus().getError();
            if (refused != null) {
                throw new SQLException(refused.getMessage());
            }
        }

        @Override
        public void cancel() {
            Runnable end = ending;
            if (end != null) {
                end.run();
            }
        }
    }

    /** {@code bytes}, to their end, to {@code job}; the file {@code name} refused where they are not UTF-8: BigQuery writes
     *  another letter where it cannot read one. */
    private static void write(InputStream bytes, WritableByteChannel job, String name) throws IOException {
        InputStream sent = new FilterInputStream(bytes) {
            @Override
            public int read(byte[] into, int from, int length) throws IOException {
                RunScope.control().check();
                int read = super.read(into, from, length);
                if (read > 0) {
                    for (ByteBuffer b = ByteBuffer.wrap(into, from, read); b.hasRemaining();) {
                        job.write(b);
                    }
                }
                return read;
            }
        };
        try (Reader letters = new InputStreamReader(sent, StandardCharsets.UTF_8.newDecoder())) {
            letters.transferTo(Writer.nullWriter());
        } catch (CharacterCodingException e) {
            throw new DataError("the file '" + name + "' is not written in UTF-8");
        }
    }
}
