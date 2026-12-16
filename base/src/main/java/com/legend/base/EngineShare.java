// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.base;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * HOW MANY WAYS THE IN-PROCESS DATABASES' MEMORY IS SHARED (the serving path's step 6, a budget per engine): a server's
 * queries at once ({@code --max-queries}), set once where it starts, so the engines that run at once take no more
 * memory together than one would alone; none (0) until a host sets it, each engine then taking the database's own
 * default (a test, a tool). Read where an in-process database is opened ({@code exec.DuckDbConnector}). A setting of
 * the process, as its heap is: it changes no value an answer holds, only how much memory a database may use before it
 * spills; a query the database cannot spill past its share is refused (measured 2026-12-13: a count of distinct
 * strings past 64 MiB).
 */
public final class EngineShare {

    private EngineShare() {
    }

    /** The ways shared; 0: not shared. */
    private static final AtomicInteger WAYS = new AtomicInteger();

    /** The ways the in-process databases' memory is shared from now on (0: not shared), and the ways it replaces. */
    public static int set(int ways) {
        if (ways < 0) {
            throw new IllegalArgumentException("the in-process databases' memory is shared no fewer than 0 ways: " + ways);
        }
        return WAYS.getAndSet(ways);
    }

    /** The ways the in-process databases' memory is shared; 0: not shared. */
    public static int ways() {
        return WAYS.get();
    }
}
