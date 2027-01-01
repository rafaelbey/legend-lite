// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.DataRef;
import com.legend.executionplan.PlannedSql;
import net.snowflake.client.api.connection.SnowflakeConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A file on its way to Snowflake ends where its run is told to stop: the driver has no call that ends an upload, so what it
 *  reads ends it. On a stand-in of the driver, which holds its reading until the test says. */
@Timeout(60)
class SnowflakeUploadTest {

    private static final PlannedSql STAGE = PlannedSql.fromPlan("@~/stage");
    private static final byte[] ROWS = "ID,N\n1,2\n".repeat(20_000).getBytes(StandardCharsets.UTF_8);

    private final CountDownLatch reading = new CountDownLatch(1);
    private final CountDownLatch goOn = new CountDownLatch(1);
    private final AtomicInteger whole = new AtomicInteger();
    private final ExecutorService run = Executors.newSingleThreadExecutor();

    @AfterEach
    void end() {
        goOn.countDown();
        run.shutdownNow();
    }

    /** The driver's session: an upload begins to read, waits for the test, and reads on to the end. */
    private DriverCells.Copying copying() throws Exception {
        ClassLoader loader = getClass().getClassLoader();
        Object driver = Proxy.newProxyInstance(loader, new Class<?>[] {SnowflakeConnection.class}, (self, method, args) -> {
            assertEquals("uploadStream", method.getName());
            InputStream bytes = (InputStream) args[2];
            reading.countDown();
            goOn.await();
            bytes.transferTo(OutputStream.nullOutputStream());
            whole.incrementAndGet();
            return null;
        });
        Object of = Proxy.newProxyInstance(loader, new Class<?>[] {DatabaseMetaData.class}, (self, method, args) -> "Snowflake");
        return DriverCells.copyingOn((Connection) Proxy.newProxyInstance(loader, new Class<?>[] {Connection.class},
                (self, method, args) -> switch (method.getName()) {
                    case "getMetaData" -> of;
                    case "isWrapperFor" -> false;   // another driver's cells ask whether it is theirs
                    default -> driver;
                }));
    }

    private static DataRef file(long size, DataRef.Format format) {
        return new DataRef(DataRef.Namespace.HOST, "trades.csv", "0".repeat(64), size, format);
    }

    /** A large file is waited for as it is sent, a small one later: either wait ends. */
    @Test
    void aStopWhileAFileIsWaitedForEndsIt() throws Exception {
        for (DataRef.Format format : new DataRef.Format[] {DataRef.Csv.DEFAULT, DataRef.Parquet.PARQUET}) {
            for (long size : new long[] {20_000_000, 100}) {
                SnowflakeUploadTest one = new SnowflakeUploadTest();
                try {
                    one.stoppedWhileItWaits(file(size, format));
                } finally {
                    one.end();
                }
            }
        }
    }

    private void stoppedWhileItWaits(DataRef file) throws Exception {
        DriverCells.Copying copying = copying();
        Future<Void> sent = run.submit(() -> {
            copying.send(STAGE, file, new ByteArrayInputStream(ROWS));
            copying.ended();
            return null;
        });
        reading.await();
        while (!waits()) {
            Thread.onSpinWait();
        }
        copying.cancel();
        goOn.countDown();
        assertInstanceOf(IOException.class, assertThrows(ExecutionException.class, sent::get).getCause());
        assertEquals(0, whole.get());
        copying.ended();   // nothing is left of it
    }

    /** Whether a run waits for a part of its file. */
    private static boolean waits() {
        return Thread.getAllStackTraces().values().stream().anyMatch(at -> Arrays.stream(at).anyMatch(f -> f.getMethodName()
                .equals("ended") && f.getClassName().endsWith("SnowflakeCells$Upload")));
    }

    /** A stop that comes while the file is still being copied, when there is nothing to end yet. */
    @Test
    void aStopBeforeItsPartsBeganEndsThem() throws Exception {
        DriverCells.Copying copying = copying();
        goOn.countDown();
        InputStream stoppedAsItIsCopied = new FilterInputStream(new ByteArrayInputStream(ROWS)) {
            @Override
            public int read(byte[] into, int from, int most) throws IOException {
                try {
                    copying.cancel();
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
                return super.read(into, from, most);
            }
        };
        assertThrows(IOException.class, () -> copying.send(STAGE, file(20_000_000, DataRef.Csv.DEFAULT), stoppedAsItIsCopied));
        assertEquals(0, whole.get());
    }

    @Test
    void aFileNobodyStopsIsSentWhole() throws Exception {
        DriverCells.Copying copying = copying();
        goOn.countDown();
        copying.send(STAGE, file(100, DataRef.Csv.DEFAULT), new ByteArrayInputStream(ROWS));
        copying.ended();
        assertEquals(1, whole.get());
    }
}
