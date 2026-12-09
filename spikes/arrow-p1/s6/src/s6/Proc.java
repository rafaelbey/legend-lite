package s6;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * This process, as the operating system sees it: resident memory now and at its peak, CPU time, native threads (Go's
 * included); and as the JVM sees it: NMT's committed total, and the signal handlers it reports (VM.info's "Signal
 * Handlers" section, read in-process through the DiagnosticCommand MBean, so no signal is sent to read it).
 */
public final class Proc {

    static final boolean MAC = System.getProperty("os.name").toLowerCase().contains("mac");
    static final Linker L = Linker.nativeLinker();
    static final MethodHandle GETRUSAGE = L.downcallHandle(L.defaultLookup().find("getrusage").orElseThrow(),
            FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS));
    static final MethodHandle PROC_PIDINFO = MAC ? L.downcallHandle(L.defaultLookup().find("proc_pidinfo").orElseThrow(),
            FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG, ADDRESS, JAVA_INT)) : null;
    static final int PID = (int) ProcessHandle.current().pid();
    static final MethodHandle PROC_PID_RUSAGE = MAC ? L.downcallHandle(
            L.defaultLookup().find("proc_pid_rusage").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS))
            : null;

    /**
     * The kernel's physical footprint in bytes (macOS proc_pid_rusage, RUSAGE_INFO_V0's ri_phys_footprint), or -1
     * elsewhere. Unlike the resident size, it leaves out pages malloc and Go have freed and marked reusable
     * (MADV_FREE_REUSABLE), which macOS goes on counting as resident until it needs them; Activity Monitor's "Memory"
     * is this number.
     */
    public static long footprint() {
        if (!MAC) return -1;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment ri = a.allocate(256, 8);   // struct rusage_info_v0: uuid[16], 6 counters, resident, footprint
            int rc = (int) PROC_PID_RUSAGE.invokeExact(PID, 0, ri);
            if (rc != 0) throw new IllegalStateException("proc_pid_rusage " + rc);
            return ri.get(JAVA_LONG, 72);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    static final MethodHandle MALLOC_STATS = MAC ? L.downcallHandle(
            L.defaultLookup().find("malloc_zone_statistics").orElseThrow(), FunctionDescriptor.ofVoid(ADDRESS, ADDRESS))
            : null;

    /** glibc's mallinfo2(), a struct of ten size_t returned by value; null where the C library has none (musl). */
    static final MethodHandle MALLINFO2 = MAC ? null : L.defaultLookup().find("mallinfo2")
            .map(f -> L.downcallHandle(f, FunctionDescriptor.of(MemoryLayout.structLayout(
                    JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG,
                    JAVA_LONG))))
            .orElse(null);

    /**
     * {bytes malloc holds in use now, its peak}: on macOS across every zone (malloc_zone_statistics(NULL, ...)); on
     * Linux glibc's mallinfo2(), in use = uordblks (arena chunks) + hblkhd (mmapped chunks), and no peak (-1); -1s
     * where neither exists. The Snowflake driver's Arrow buffers are malloc's (it links Arrow Go's mallocator), so this
     * sees them; neither Go's heap nor NMT does.
     */
    public static long[] malloc() {
        if (!MAC) {
            if (MALLINFO2 == null) return new long[] {-1, -1};
            try (Arena a = Arena.ofConfined()) {
                MemorySegment mi = (MemorySegment) MALLINFO2.invokeExact((SegmentAllocator) a);
                return new long[] {mi.get(JAVA_LONG, 7 * 8) + mi.get(JAVA_LONG, 4 * 8), -1};
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        }
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(32, 8);   // blocks_in_use (uint), size_in_use, max_size_in_use, size_allocated
            MALLOC_STATS.invokeExact(MemorySegment.NULL, st);
            return new long[] {st.get(JAVA_LONG, 8), st.get(JAVA_LONG, 16)};
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** getrusage(RUSAGE_SELF): {user CPU ns, system CPU ns, peak RSS bytes}. */
    public static long[] rusage() {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment r = a.allocate(144, 8);   // struct rusage: ru_utime, ru_stime (timeval, 16 each), ru_maxrss
            int rc = (int) GETRUSAGE.invokeExact(0, r);
            if (rc != 0) throw new IllegalStateException("getrusage " + rc);
            long user = r.get(JAVA_LONG, 0) * 1_000_000_000L + r.get(JAVA_INT, 8) * 1_000L;
            long sys = r.get(JAVA_LONG, 16) * 1_000_000_000L + r.get(JAVA_INT, 24) * 1_000L;
            long maxrss = r.get(JAVA_LONG, 32) * (MAC ? 1 : 1024);   // bytes on macOS, KiB on Linux
            return new long[] {user, sys, maxrss};
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** {resident bytes now, native threads now}: proc_pidinfo(PROC_PIDTASKINFO) on macOS, /proc/self/status on Linux. */
    public static long[] now() {
        if (MAC) {
            try (Arena a = Arena.ofConfined()) {
                MemorySegment ti = a.allocate(96, 8);   // struct proc_taskinfo
                int n = (int) PROC_PIDINFO.invokeExact(PID, 4, 0L, ti, 96);
                if (n != 96) throw new IllegalStateException("proc_pidinfo answered " + n);
                return new long[] {ti.get(JAVA_LONG, 8), ti.get(JAVA_INT, 84)};
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        }
        try {
            String s = Files.readString(Path.of("/proc/self/status"));
            return new long[] {field(s, "VmRSS") * 1024, field(s, "Threads")};
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static long field(String s, String name) {
        Matcher m = Pattern.compile("(?m)^" + name + ":\\s+(\\d+)").matcher(s);
        if (!m.find()) throw new IllegalStateException(name);
        return Long.parseLong(m.group(1));
    }

    static String dcmd(String op) {
        try {
            var server = java.lang.management.ManagementFactory.getPlatformMBeanServer();
            return String.valueOf(server.invoke(new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"),
                    op, new Object[] {new String[0]}, new String[] {String[].class.getName()}));
        } catch (Exception e) {
            return "(" + op + " failed: " + e + ")";
        }
    }

    /** VM.info's "Signal Handlers:" section, as the JVM reports it now. */
    public static String signalHandlers() {
        String info = dcmd("vmInfo");
        int at = info.indexOf("Signal Handlers:");
        if (at < 0) return "(VM.info has no Signal Handlers section)";
        int end = info.indexOf("\n\n", at);
        return info.substring(at, end < 0 ? info.length() : end);
    }

    /** NMT's total committed KiB (needs -XX:NativeMemoryTracking=summary), or -1. */
    public static long nmtCommittedKiB() {
        Matcher m = Pattern.compile("Total: reserved=\\d+KB, committed=(\\d+)KB").matcher(dcmd("vmNativeMemory"));
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    public static String mib(long bytes) {
        if (bytes < 0) return "n/a";   // a reading this platform does not have (the footprint off macOS)
        return String.format("%.1f MiB", bytes / 1048576.0);
    }
}
