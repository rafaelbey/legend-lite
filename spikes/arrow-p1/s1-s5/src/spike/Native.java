package spike;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Process-level witnesses: which image a symbol is in (dladdr), malloc in use (macOS), RSS (ps), NMT (jcmd's MBean). */
public final class Native {

    /** The JDBC driver's own loader, run: DuckDBNative's static initializer extracts the library and System.loads it. */
    public static SymbolLookup duckdbThroughJdbcLoader() throws Exception {
        Class.forName("org.duckdb.DuckDBNative", true, Native.class.getClassLoader());
        return SymbolLookup.loaderLookup();
    }

    static final MethodHandle DLADDR = Adbc.L.downcallHandle(Adbc.L.defaultLookup().find("dladdr").orElseThrow(),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));

    /** dladdr's answer for {@code address}: the image's file name and its base address. */
    public record Image(String file, long base, String symbol) {
    }

    public static Image image(MemorySegment address) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment info = a.allocate(32, 8);   // Dl_info: dli_fname, dli_fbase, dli_sname, dli_saddr
            int ok = (int) DLADDR.invokeExact(address, info);
            if (ok == 0) return new Image("(dladdr found no image)", 0, null);
            return new Image(CData.text(info.get(ADDRESS, 0)), info.get(ADDRESS, 8).address(),
                    CData.text(info.get(ADDRESS, 16)));
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    static final boolean MAC = System.getProperty("os.name").toLowerCase().contains("mac");
    static final MethodHandle MALLOC_STATS = MAC ? Adbc.L.downcallHandle(
            Adbc.L.defaultLookup().find("malloc_zone_statistics").orElseThrow(),
            FunctionDescriptor.ofVoid(ADDRESS, ADDRESS)) : null;

    /** Bytes malloc holds in use across every zone (macOS malloc_zone_statistics(NULL, ...)); -1 elsewhere. DuckDB on
     *  macOS allocates with the system malloc (its jemalloc is built on Linux only), so this sees DuckDB's buffers. */
    public static long mallocInUse() {
        if (!MAC) return -1;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment s = a.allocate(32, 8);   // blocks_in_use (uint), size_in_use, max_size_in_use, size_allocated
            MALLOC_STATS.invokeExact(MemorySegment.NULL, s);
            return s.get(JAVA_LONG, 8);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** This process's resident set size in KiB, as ps reports it. */
    public static long rssKiB() {
        try {
            Process p = new ProcessBuilder("ps", "-o", "rss=", "-p", Long.toString(ProcessHandle.current().pid()))
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            p.waitFor();
            return Long.parseLong(out);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** NMT's summary (needs -XX:NativeMemoryTracking=summary), or null when tracking is off. */
    public static String nmtSummary() {
        try {
            var server = java.lang.management.ManagementFactory.getPlatformMBeanServer();
            Object out = server.invoke(new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"),
                    "vmNativeMemory", new Object[] {new String[] {"summary"}}, new String[] {String[].class.getName()});
            String s = String.valueOf(out);
            return s.contains("Total:") ? s : null;
        } catch (Exception e) {
            return null;
        }
    }

    static long group(String s, String regex) {
        if (s == null) return -1;
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    /** NMT's total committed KiB, its malloc KiB, and its "Other" category's committed KiB (where the JDK files the
     *  memory an FFM arena allocates). */
    public static long[] nmt() {
        String s = nmtSummary();
        return new long[] {group(s, "Total: reserved=\\d+KB, committed=(\\d+)KB"), group(s, "malloc: (\\d+)KB"),
                group(s, "-\\s+Other \\(reserved=\\d+KB, committed=(\\d+)KB\\)")};
    }
}
