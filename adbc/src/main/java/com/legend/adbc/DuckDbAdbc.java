// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.adbc;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * DUCKDB'S ADBC DRIVER, REACHED THROUGH THE FOREIGN FUNCTION API (spike S3 of docs/ARROW_DATA_PATH_PLAN_2026_12_06.md,
 * 2026-12-08; decision 3 PROPOSED): the one module that holds downcalls, their {@code MethodHandle}s and native memory.
 * It stands outside the jars the core's and the system's guards judge, as the warehouse's DuckDB binding does
 * ({@code warehouse/.../server/duck}): {@code ArchitectureTest.REFLECTION_BANNED} keeps {@code java.lang.invoke} out
 * of every judged class, and a downcall is a {@code MethodHandle}. Exec's glue ({@code core/src/main/adbc}, package
 * {@code com.legend.exec}) calls it through plain methods whose types are the JDK's ({@code Path}, {@code int},
 * {@code String}, a record of them): no {@code java.lang.foreign} or {@code java.lang.invoke} type crosses.
 *
 * <p>Measure only: the entry DuckDB's JDBC library exports ({@code duckdb_adbc_init}, its signature from DuckDB's
 * {@code duckdb/common/adbc/adbc-init.hpp}: {@code AdbcStatusCode duckdb_adbc_init(int version, void *driver,
 * struct AdbcError *error)}, {@code AdbcStatusCode} a {@code uint8_t}), called for ADBC 1.1.0 into a zeroed driver
 * table, and the driver released through the table's own {@code release} where it sets one (DuckDB 1.5.6.0's sets
 * none, and leaves {@code StatementSetSubstraitPlan}, slot 28, unset: measured 2026-12-08). The two structs' sizes
 * are ADBC 1.1.0's ({@code adbc.h}): {@code struct AdbcDriver} is two pointers of private data, {@code release} and 55 function
 * pointers (58 pointers); {@code struct AdbcError} is a message pointer, a 32-bit vendor code, five bytes of SQLSTATE,
 * seven of padding, then three pointers ({@code release}, {@code private_data}, {@code private_driver}): 48 bytes.
 */
public final class DuckDbAdbc {

    /** {@code ADBC_VERSION_1_1_0} (adbc.h). */
    static final int ADBC_VERSION_1_1_0 = 1_001_000;

    /** {@code ADBC_STATUS_OK} (adbc.h). */
    public static final int STATUS_OK = 0;

    /** {@code struct AdbcDriver} of ADBC 1.1.0, in pointers: private_data, private_manager, release, then the 55
     *  entry points 1.0.0 (26) and 1.1.0 (29) define. */
    static final int DRIVER_POINTERS = 58;

    /** The index of {@code release} in {@code struct AdbcDriver}. */
    static final int RELEASE = 2;

    /** {@link Init#releaseStatus()} when the driver set no {@code release} in its table (DuckDB 1.5.6.0's does not,
     *  measured 2026-12-08; whether ADBC lets a driver leave it null was not checked). */
    public static final int NO_RELEASE = -1;

    /** {@code struct AdbcError} of ADBC 1.1.0. */
    static final StructLayout ERROR = MemoryLayout.structLayout(
            ADDRESS.withName("message"),
            JAVA_INT.withName("vendor_code"),
            MemoryLayout.sequenceLayout(5, JAVA_BYTE).withName("sqlstate"),
            MemoryLayout.paddingLayout(7),
            ADDRESS.withName("release"),
            ADDRESS.withName("private_data"),
            ADDRESS.withName("private_driver"));

    private DuckDbAdbc() {
    }

    /** What one initialization of the driver answered: its status, how many of the table's 55 entry points it set
     *  and the indexes in {@code struct AdbcDriver} of those it left unset, the status of its release
     *  ({@link #NO_RELEASE} when the table held none), and the error's message (empty when none). */
    public record Init(int status, int entryPoints, List<Integer> unset, int releaseStatus, String message) {
        public Init {
            unset = List.copyOf(unset);
        }
    }

    /** DuckDB's ADBC driver initialized from {@code library} (DuckDB's native library: the JDBC jar's), then
     *  released. The library is loaded once for the process (its global arena), as the JDBC driver loads it. */
    public static Init init(Path library) {
        Linker linker = Linker.nativeLinker();
        SymbolLookup lookup = SymbolLookup.libraryLookup(library, Arena.global());
        MemorySegment entry = lookup.find("duckdb_adbc_init").orElseThrow(() -> new IllegalStateException(
                library + " exports no duckdb_adbc_init"));
        MethodHandle init = linker.downcallHandle(entry, FunctionDescriptor.of(JAVA_BYTE, JAVA_INT, ADDRESS, ADDRESS));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment driver = arena.allocate(ADDRESS.byteSize() * DRIVER_POINTERS, ADDRESS.byteAlignment());
            driver.fill((byte) 0);
            MemorySegment error = arena.allocate(ERROR);
            error.fill((byte) 0);
            int status = Byte.toUnsignedInt((byte) init.invokeExact(ADBC_VERSION_1_1_0, driver, error));
            int set = 0;
            List<Integer> unset = new ArrayList<>();
            for (int i = RELEASE + 1; i < DRIVER_POINTERS; i++) {
                if (driver.getAtIndex(ADDRESS, i).address() != 0) {
                    set++;
                } else {
                    unset.add(i);
                }
            }
            String message = message(error);
            MemorySegment release = driver.getAtIndex(ADDRESS, RELEASE);
            int released = NO_RELEASE;
            if (release.address() != 0) {
                MethodHandle releaseHandle = linker.downcallHandle(release,
                        FunctionDescriptor.of(JAVA_BYTE, ADDRESS, ADDRESS));
                released = Byte.toUnsignedInt((byte) releaseHandle.invokeExact(driver, error));
            }
            return new Init(status, set, unset, released, message);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("duckdb_adbc_init through " + library + ": " + t, t);
        }
    }

    /** The error's message, empty when the driver set none. */
    private static String message(MemorySegment error) {
        MemorySegment text = error.get(ADDRESS, 0);
        return text.address() == 0 ? "" : text.reinterpret(Long.MAX_VALUE).getString(0);
    }
}
