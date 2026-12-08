// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package s4;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.zip.CRC32C;

/**
 * Spike S4 (docs/ARROW_DATA_PATH_PLAN_2026_12_06.md, P1): the answer both servers serve, and the counters each server
 * reports. The payload is 515,000,000 bytes (515 MB, decimal: the plan's 10M x 5 Arrow answer) in off-heap memory, a
 * global arena's segment (so every server thread may read it), filled with a xorshift pattern so a client can check
 * the bytes once, untimed. Measure only; nothing here lands.
 */
public final class Payload {
    /** 515 MB, decimal. */
    public static final long SIZE = 515_000_000L;

    private Payload() {}

    /** The payload, allocated off-heap and filled (every page touched). */
    public static ByteBuffer allocate() {
        MemorySegment seg = Arena.global().allocate(SIZE, 4096);
        long x = 0x9E3779B97F4A7C15L;
        long words = SIZE / 8;
        for (long i = 0; i < words; i++) {
            x ^= x << 13;
            x ^= x >>> 7;
            x ^= x << 17;
            seg.set(ValueLayout.JAVA_LONG_UNALIGNED, i * 8, x);
        }
        for (long i = words * 8; i < SIZE; i++) {
            seg.set(ValueLayout.JAVA_BYTE, i, (byte) i);
        }
        return seg.asByteBuffer();
    }

    /** CRC32C of the whole payload (read through a view; the payload's own position is not moved). */
    public static long crc(ByteBuffer payload) {
        CRC32C crc = new CRC32C();
        crc.update(payload.duplicate().clear());
        return crc.getValue();
    }

    /**
     * The server process's counters, one line: process CPU nanoseconds (user + system, every thread: Java's, the
     * GC's, the JIT's), heap bytes allocated by all threads since the JVM started (com.sun.management, terminated
     * threads included), GC count, GC milliseconds, then the live Java threads' CPU and user-mode nanoseconds summed
     * (their difference is those threads' system time: the kernel's share of the writes).
     */
    public static String stats() {
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long gcCount = 0;
        long gcMillis = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, gc.getCollectionCount());
            gcMillis += Math.max(0, gc.getCollectionTime());
        }
        long javaCpu = 0;
        long javaUser = 0;
        for (long id : threads.getAllThreadIds()) {
            long cpu = threads.getThreadCpuTime(id);
            long user = threads.getThreadUserTime(id);
            if (cpu >= 0 && user >= 0) {
                javaCpu += cpu;
                javaUser += user;
            }
        }
        return os.getProcessCpuTime() + " " + threads.getTotalThreadAllocatedBytes() + " " + gcCount + " " + gcMillis
                + " " + javaCpu + " " + javaUser + "\n";
    }

    /** Turns the allocation counter on, and fails if the JVM cannot count. */
    public static void enableCounters() {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        threads.setThreadAllocatedMemoryEnabled(true);
        threads.setThreadCpuTimeEnabled(true);
        if (threads.getTotalThreadAllocatedBytes() < 0 || !threads.isThreadCpuTimeSupported()) {
            throw new IllegalStateException("this JVM does not count allocated bytes");
        }
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        if (os.getProcessCpuTime() < 0) {
            throw new IllegalStateException("this JVM does not report process CPU time");
        }
    }

    /** The info line a client checks against: the size and the checksum. */
    public static String info(ByteBuffer payload) {
        return SIZE + " " + crc(payload) + "\n";
    }
}
