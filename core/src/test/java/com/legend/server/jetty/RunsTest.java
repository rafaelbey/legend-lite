// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server.jetty;

import com.legend.base.RunControl;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HOW OFTEN A STOPPED RUN'S CANCEL IS SENT: again where it may have come too early, once where nothing answered it. */
final class RunsTest {

    /** A cancel sent before its driver began the statement is lost, so it is sent again, five times in all. */
    @Test
    void aCancelIsSentAgainWhileItsStatementStaysOpen() throws Exception {
        CountDownLatch five = new CountDownLatch(5);
        RunControl run = new RunControl();
        try (RunControl.Watch open = run.watch(five::countDown)) {
            Runs.stop(run, RunControl.Reason.DEADLINE);
            assertTrue(five.await(30, TimeUnit.SECONDS), five.getCount() + " cancels never came");
        }
    }

    /** A cancel holds the run's own thread as it ends its statement: one nothing answers is not sent a second time. */
    @Test
    void aCancelNothingAnswersIsSentOnce() throws Exception {
        CountDownLatch gaveUp = new CountDownLatch(1);
        AtomicInteger sent = new AtomicInteger();
        RunControl run = new RunControl();
        try (RunControl.Watch open = run.watch(() -> {
            sent.incrementAndGet();
            Thread.sleep(Runs.ANSWERED.plusMillis(100));
            gaveUp.countDown();
        })) {
            Runs.stop(run, RunControl.Reason.DEADLINE);
            assertTrue(gaveUp.await(30, TimeUnit.SECONDS), "the first cancel never ended");
            // the next would come 50 ms after it
            Thread.sleep(Duration.ofMillis(500));
            assertEquals(1, sent.get());
        }
    }
}
