// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * The Rust compiler library from the JVM (docs/rust-port/ROADMAP.md, "The shim"): rust/lite-ffi's exports called
 * through java.lang.foreign, as the warehouse calls DuckDB's (warehouse/.../server/duck/Duck.java). An argument goes
 * as UTF-8 text; an answer comes back as UTF-8 text the library allocated, read and freed at once:
 * {@code OK\n<answer>} is returned as its answer, {@code ERR\n<kind>\n<phase>\n<line:col>\n<message>} thrown as a
 * {@link LiteRefusal}. Phase 0 binds the contract alone -- the version, the echo and the two probes; each later phase
 * moves core's entry points onto it.
 *
 * <p>The handles are called with {@code invokeExact}, which runs in a GraalVM native image too: libcompiler calls this
 * class from inside its image (//native:compiler), where a {@code MethodHandleProxies} interface cannot be made
 * (measured 2026-11-02: "no method in" every proxied interface). {@code invokeExact} declares {@code Throwable}, so
 * every call goes through {@link #guarded}, the one place it is caught. The JVM, and the image, must allow native
 * access ({@code --enable-native-access=ALL-UNNAMED}); an image also declares each descriptor below as a downcall
 * (native/src/main/resources/META-INF/native-image/com.legend/native/reachability-metadata.json).
 */
public final class Lite {

    private static final Linker LINKER = Linker.nativeLinker();

    static final FunctionDescriptor NULLARY = FunctionDescriptor.of(ADDRESS);
    static final FunctionDescriptor UNARY = FunctionDescriptor.of(ADDRESS, ADDRESS);
    static final FunctionDescriptor REFUSAL_PROBE =
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS);
    static final FunctionDescriptor FREE = FunctionDescriptor.ofVoid(ADDRESS);
    static final FunctionDescriptor COUNT = FunctionDescriptor.of(JAVA_LONG);
    static final FunctionDescriptor TERNARY = FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS);
    static final FunctionDescriptor QUATERNARY = FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS);

    /** The library's file under Bazel's runfiles, and its name on this platform. */
    private static final String RUNFILES_DIR = "_main/rust/lite-ffi/";

    /** The library inside a jar that carries it (//rust/lite-ffi:lite_ffi_jar_resource, a resource of //core:ffi). */
    private static final String JAR_DIR = "/rust/lite-ffi/jar/";

    private final MethodHandle dialect;
    private final MethodHandle front;
    private final MethodHandle frontModel;
    private final MethodHandle frontEngine;
    private final MethodHandle version;
    private final MethodHandle echo;
    private final MethodHandle probeRefusal;
    private final MethodHandle probePanic;
    private final MethodHandle probeRecord;
    private final MethodHandle answerLimit;
    private final MethodHandle free;
    private final MethodHandle unfreed;

    private Lite(SymbolLookup library) {
        dialect = downcall(library, "lite_dialect", TERNARY);
        front = downcall(library, "lite_front", TERNARY);
        frontModel = downcall(library, "lite_front_model", TERNARY);
        frontEngine = downcall(library, "lite_front_engine", QUATERNARY);
        version =downcall(library, "lite_version", NULLARY);
        echo = downcall(library, "lite_echo", UNARY);
        probeRefusal = downcall(library, "lite_probe_refusal", REFUSAL_PROBE);
        probePanic = downcall(library, "lite_probe_panic", UNARY);
        probeRecord = downcall(library, "lite_probe_record", UNARY);
        answerLimit = downcall(library, "lite_answer_limit", UNARY);
        free = downcall(library, "lite_free", FREE);
        unfreed = downcall(library, "lite_unfreed", COUNT);
    }

    /** The library at {@code path}, loaded for the life of the process. */
    public static Lite load(Path path) {
        return new Lite(SymbolLookup.libraryLookup(path, Arena.global()));
    }

    /**
     * The process's library, found once ({@link #locate}). A library that cannot be found or loaded is that failure,
     * thrown again with its own message at every call -- never the class initialiser's {@code ExceptionInInitializerError}
     * with no message, and the bare {@code NoClassDefFoundError} of every call after it, which a parse at class load
     * would otherwise leave as the only words a user sees.
     */
    public static Lite shared() {
        if (Shared.FAILURE != null) {
            throw new IllegalStateException(Shared.FAILURE.getMessage(), Shared.FAILURE);
        }
        return java.util.Objects.requireNonNull(Shared.LITE);
    }

    /** The library or the failure to load it, decided once: the initialiser itself never throws. */
    private static final class Shared {
        static final @com.legend.base.Nullable Lite LITE;
        static final @com.legend.base.Nullable RuntimeException FAILURE;

        static {
            Lite lite = null;
            RuntimeException failure = null;
            try {
                lite = load(locate());
            } catch (IllegalStateException | IllegalArgumentException | java.io.UncheckedIOException e) {
                // not found or no such symbol (locate, downcall); not loadable (SymbolLookup.libraryLookup); the jar's
                // copy not written out
                failure = e;
            }
            LITE = lite;
            FAILURE = failure;
        }
    }

    /**
     * Where the library is: the system property {@code legend.lite.library} (a launcher, a build action or a host that
     * loads this code as a library names it: java_run, libcompiler from its environment), else Bazel's runfiles tree
     * ({@code RUNFILES_DIR}, {@code JAVA_RUNFILES}, {@code TEST_SRCDIR}), where //core:ffi's data puts it, else the
     * copy //core:ffi's jar carries ({@code java -jar} of the self-contained server jar), written out. Windows builds
     * with runfiles trees too (.bazelrc's {@code --enable_runfiles}).
     */
    static Path locate() {
        String file = fileName();
        String named = System.getProperty("legend.lite.library");
        if (named != null && !named.isEmpty()) {
            return Path.of(named);
        }
        java.util.List<String> tried = new java.util.ArrayList<>();
        for (String variable : new String[] {"RUNFILES_DIR", "JAVA_RUNFILES", "TEST_SRCDIR"}) {
            String root = System.getenv(variable);
            if (root != null && !root.isEmpty()) {
                Path candidate = Path.of(root, RUNFILES_DIR + file);
                if (java.nio.file.Files.isRegularFile(candidate)) {
                    return candidate;
                }
                tried.add(candidate.toString());
            }
        }
        // a self-contained jar (//core:server_deploy.jar, run as java -jar) carries the library its build made, as the
        // DuckDB driver beside it carries its own: written out once per build of it, under the user's cache
        try (java.io.InputStream bundled = Lite.class.getResourceAsStream(JAR_DIR + file)) {
            if (bundled != null) {
                return writtenOut(bundled.readAllBytes(), file, System.getProperty("user.home", ""));
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("the Rust library this jar carries could not be written out", e);
        }
        throw new IllegalStateException("the Rust library (" + file + ") is not found: set -Dlegend.lite.library, run"
                + " under Bazel with //core:ffi's data in the runfiles (looked in " + tried + "), or run a jar that"
                + " carries it");
    }

    /**
     * The jar's library on disk, at {@code <home>/.cache/legend-lite/lib/<sha256 of its bytes>/<file>}: reused only when
     * the file there hashes to its name, else written through a temp file in that directory and an atomic move, so two
     * JVMs starting together do not race. When that directory cannot be written (a read-only home in a container),
     * and only then, the library goes to a process-private temp file, deleted when the process exits.
     */
    static Path writtenOut(byte[] library, String file, String home) throws java.io.IOException {
        String name = sha256(library);
        try {
            Path directory = Path.of(home, ".cache", "legend-lite", "lib", name);
            Path target = directory.resolve(file);
            if (holds(target, name)) {
                return target;
            }
            java.nio.file.Files.createDirectories(directory);
            Path temp = java.nio.file.Files.createTempFile(directory, "lite_ffi", ".part");
            try {
                java.nio.file.Files.write(temp, library);
                java.nio.file.Files.move(temp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.io.IOException e) {
                // the other JVM's move may have won (Windows refuses to replace a loaded file): its file is as good
                if (!holds(target, name)) {
                    throw e;
                }
            } finally {
                java.nio.file.Files.deleteIfExists(temp);
            }
            return target;
        } catch (java.io.IOException | java.nio.file.InvalidPathException | SecurityException unwritable) {
            Path written = java.nio.file.Files.createTempFile("lite_ffi", file.substring(file.lastIndexOf('.')));
            written.toFile().deleteOnExit();
            java.nio.file.Files.write(written, library);
            return written;
        }
    }

    private static boolean holds(Path target, String name) throws java.io.IOException {
        return java.nio.file.Files.isRegularFile(target) && name.equals(sha256(java.nio.file.Files.readAllBytes(target)));
    }

    private static String sha256(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("the JDK guarantees SHA-256", e);
        }
    }

    /** The library's file name on this platform: what Bazel builds, and what a package ships beside libcompiler. */
    public static String fileName() {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        return os.contains("win") ? "lite_ffi.dll" : os.contains("mac") ? "liblite_ffi.dylib" : "liblite_ffi.so";
    }

    /**
     * A dialect's operation, answered by the Rust library ({@code lite_dialect}; rust/lite-dialect/SEAM.md): the
     * dialect named by {@code spec}, the operation {@code op} over {@code args}, each JSON; the answer's JSON text, or
     * its refusal thrown as a {@link LiteRefusal}. A refusal whose message holds a NUL crosses the C boundary escaped
     * under the phase {@link #NUL_ESCAPED} (SEAM.md section 5); it is thrown here with the message whole and no phase.
     */
    public String dialect(String spec, String op, String args) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment s = utf8(arena, spec);
            MemorySegment o = utf8(arena, op);
            MemorySegment a = utf8(arena, args);
            return answer(take(guarded(() -> (MemorySegment) dialect.invokeExact(s, o, a))));
        } catch (LiteRefusal refusal) {
            if (NUL_ESCAPED.equals(refusal.phase())) {
                throw new LiteRefusal(refusal.kind(), null, 0, 0, nulUnescaped(String.valueOf(refusal.getMessage())));
            }
            throw refusal;
        }
    }

    /**
     * An answer the library still holds ({@link #dialectAnswer}): its UTF-8 text is the bytes {@link #from} to
     * {@link #to} of {@link #bytes} (after its {@code OK\n}, before its NUL), the library's own allocation until
     * {@link #close}, which frees it -- once, on the thread that asked.
     */
    public final class Answer implements AutoCloseable {
        private final MemorySegment answer;
        private final long length;
        private boolean freed;

        private Answer(MemorySegment answer, long length) {
            this.answer = answer;
            this.length = length;
        }

        /** The answer's bytes, {@code OK\n} first, without its NUL. */
        public MemorySegment bytes() {
            return answer.reinterpret(length);
        }

        /** Where the answer's text starts in {@link #bytes}. */
        public long from() {
            return 3;
        }

        /** Where the answer's text ends in {@link #bytes}. */
        public long to() {
            return length;
        }

        @Override
        public void close() {
            if (!freed) {
                freed = true;
                guarded(() -> {
                    free.invokeExact(answer);
                    return answer;
                });
            }
        }
    }

    /**
     * {@link #dialect(String, String, String)}, the answer LEFT IN THE LIBRARY'S OWN MEMORY for its caller to read
     * and never made a {@code String} whole (stage S, step S4): the caller reads {@link Answer#bytes} and closes the
     * answer, which frees it. An answer made a {@code String} first is held by the JVM once more than what is read
     * from it -- MEASURED (docs/rust-port/SQL_FUZZ.md round 12): the swapped product ended in {@code Java heap space}
     * one nesting level before main's Java at -Xmx512m and -Xmx4096m. When this returns, nothing of the request is
     * held either: {@code args} is this frame's alone, and its native copy is freed with the call's arena. A refusal
     * is thrown as that method throws it, its answer freed. No downcall of its own: {@code lite_dialect} and
     * {@code lite_free} as before.
     */
    public Answer dialectAnswer(String spec, String op, String args) {
        try {
            MemorySegment answer;
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment s = utf8(arena, spec);
                MemorySegment o = utf8(arena, op);
                MemorySegment a = utf8(arena, args);
                answer = guarded(() -> (MemorySegment) dialect.invokeExact(s, o, a));
            }
            return held(answer);
        } catch (LiteRefusal refusal) {
            if (NUL_ESCAPED.equals(refusal.phase())) {
                throw new LiteRefusal(refusal.kind(), null, 0, 0, nulUnescaped(String.valueOf(refusal.getMessage())));
            }
            throw refusal;
        }
    }

    /** An {@code OK\n...} answer, held; one that is not is taken as text ({@link #answer}: its refusal thrown) and
     *  freed. */
    private Answer held(MemorySegment answer) {
        if (answer.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("the Rust library answered null");
        }
        boolean held = false;
        try {
            MemorySegment unbounded = answer.reinterpret(Long.MAX_VALUE);
            long length = length(unbounded);
            if (length >= 3 && unbounded.get(JAVA_BYTE, 0) == 'O' && unbounded.get(JAVA_BYTE, 1) == 'K'
                    && unbounded.get(JAVA_BYTE, 2) == '\n') {
                Answer ok = new Answer(answer, length);
                held = true;
                return ok;
            }
            // a refusal (ERR\n...), short: as text, thrown
            throw new IllegalStateException("not an answer of the Rust library: " + answer(unbounded.getString(0)));
        } finally {
            if (!held) {
                guarded(() -> {
                    free.invokeExact(answer);
                    return answer;
                });
            }
        }
    }

    /** The bytes of the NUL-terminated text at {@code text} before its NUL (C's {@code strlen}; the library hands no
     *  length, and a downcall of libc's would be one more descriptor for an image to declare): byte by byte to an
     *  address that is a multiple of eight, then eight at a time -- an aligned word never crosses a page, so nothing
     *  past the NUL's own word is touched. */
    static long length(MemorySegment text) {
        long address = text.address();
        long i = 0;
        while (((address + i) & 7) != 0) {
            if (text.get(JAVA_BYTE, i) == 0) {
                return i;
            }
            i++;
        }
        while (true) {
            long word = text.get(JAVA_LONG, i);
            // some byte of the word is zero (the classic test: a byte's high bit set by the borrow, not by itself)
            if (((word - 0x0101010101010101L) & ~word & 0x8080808080808080L) != 0) {
                break;
            }
            i += 8;
        }
        while (text.get(JAVA_BYTE, i) != 0) {
            i++;
        }
        return i;
    }

    /** The phase of a dialect's refusal whose message held a NUL: its text is escaped (lite-ffi's
     *  {@code dialect_refusal}: every {@code \} written {@code \\}, every NUL written {@code \0}). */
    static final String NUL_ESCAPED = "NUL_ESCAPED";

    /** A {@link #NUL_ESCAPED} message as the dialect wrote it: the escape undone. */
    static String nulUnescaped(String escaped) {
        StringBuilder whole = new StringBuilder(escaped.length());
        for (int i = 0; i < escaped.length(); i++) {
            char c = escaped.charAt(i);
            if (c != '\\') {
                whole.append(c);
                continue;
            }
            char next = i + 1 < escaped.length() ? escaped.charAt(i + 1) : 'x';
            if (next != '\\' && next != '0') {
                throw new IllegalStateException("not a NUL_ESCAPED message of the Rust library: " + escaped);
            }
            whole.append(next == '0' ? '\0' : '\\');
            i++;
        }
        return whole.toString();
    }

    /**
     * A parser door answered by the Rust library ({@code lite_front}; docs/rust-port/PHASE2.md §3): the door
     * ({@code spec}, {@code lambda}, {@code block}, or one of the parity harness's probes, step 6a:
     * {@code sectionHeaders}, {@code elementSites}, {@code databaseSites}, {@code knownSections}; or the prelude
     * generator's, step 6b: {@code declarationExtents}), the dialect's Java
     * name, and the text as a JSON string literal; the answer, {@code A\n<records>} (a probe's JSON) or
     * {@code E\n<the error>}, or a refusal thrown as a {@link LiteRefusal}.
     */
    public String front(String door, String dialectName, String textJson) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment d = utf8(arena, door);
            MemorySegment n = utf8(arena, dialectName);
            MemorySegment t = utf8(arena, textJson);
            return answer(take(guarded(() -> (MemorySegment) front.invokeExact(d, n, t))));
        }
    }

    /**
     * The model door answered by the Rust library ({@code lite_front_model}; docs/rust-port/PHASE2.md, "The model
     * door's overlays"): the dialect's Java name, the registered overlay grammars as JSON ({@code [["Toy",false]]}),
     * and the text as a JSON string literal; the answer, {@code A\n<sections>\n<records>} or
     * {@code E\n<sections>\n<the error>}, or a refusal thrown as a {@link LiteRefusal}.
     */
    public String frontModel(String dialectName, String overlaysJson, String textJson) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment n = utf8(arena, dialectName);
            MemorySegment o = utf8(arena, overlaysJson);
            MemorySegment t = utf8(arena, textJson);
            return answer(take(guarded(() -> (MemorySegment) frontModel.invokeExact(n, o, t))));
        }
    }

    /**
     * An engine-JSON door answered by the Rust library ({@code lite_front_engine}; docs/rust-port/PHASE2.md §4 step 5):
     * the door ({@code document} or {@code lambdaJson}), the source-information switch ({@code true} or
     * {@code false}), the registered overlay grammars as JSON (the document door's), and the text as a JSON string
     * literal; the answer, {@code A\n<json>}, {@code U\n<json as a JSON string literal>} (a lone surrogate in it),
     * {@code E\n<the error>} or {@code O\n} (the overlay path), or a refusal thrown as a {@link LiteRefusal}.
     */
    public String frontEngine(String door, boolean sourceInformation, String overlaysJson, String textJson) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment d = utf8(arena, door);
            MemorySegment s = utf8(arena, Boolean.toString(sourceInformation));
            MemorySegment o = utf8(arena, overlaysJson);
            MemorySegment t = utf8(arena, textJson);
            return answer(take(guarded(() -> (MemorySegment) frontEngine.invokeExact(d, s, o, t))));
        }
    }

    private static MethodHandle downcall(SymbolLookup library, String name, FunctionDescriptor descriptor) {
        MemorySegment symbol = library.find(name)
                .orElseThrow(() -> new IllegalStateException("the Rust library has no " + name));
        return LINKER.downcallHandle(symbol, descriptor);
    }

    /** The library's version. */
    public String version() {
        return answer(take(guarded(() -> (MemorySegment) version.invokeExact())));
    }

    /** {@code text}, through the library and back. */
    public String echo(String text) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment t = utf8(arena, text);
            return answer(take(guarded(() -> (MemorySegment) echo.invokeExact(t))));
        }
    }

    /** Phase 0's probe of the refusal path: always throws the {@link LiteRefusal} it describes. */
    public String probeRefusal(String kind, String phase, int line, int column, String message) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment k = utf8(arena, kind);
            MemorySegment p = utf8(arena, phase);
            MemorySegment m = utf8(arena, message);
            return answer(take(guarded(() -> (MemorySegment) probeRefusal.invokeExact(k, p, line, column, m))));
        }
    }

    /** Phase 0's probe of the panic path: the library panics, and answers it as an {@code INTERNAL} refusal. */
    public String probePanic(String message) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment m = utf8(arena, message);
            return answer(take(guarded(() -> (MemorySegment) probePanic.invokeExact(m))));
        }
    }

    /** The probe of the error contract's record (the owner's ruling 48, 2026-11-30): {@code spec}, a JSON object
     *  ({@code class}, {@code phase}, {@code element}, {@code code}, {@code values}), raised by the library as
     *  rust/lite-error builds it; the answer {@code E\n<the error>}, the error's JSON with its record (code, values),
     *  which {@code RustParserProvider.recorded} rebuilds as main's Java builds it. */
    public String probeRecord(String spec) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment s = utf8(arena, spec);
            return answer(take(guarded(() -> (MemorySegment) probeRecord.invokeExact(s))));
        }
    }

    /**
     * The largest answer the library hands this JVM ({@code lite_answer_limit}), read ({@code ""}) or lowered
     * ({@code "<any>,<wide>"}, bytes): the limits in force before the call, in that form. The library's own limits are
     * this JVM's -- {@code Integer.MAX_VALUE - 8} bytes for any answer ({@link #take}'s {@code getString} refuses a
     * longer one), and under {@code Integer.MAX_VALUE >> 1} bytes for an answer with a character above U+00FF (a
     * UTF-16 {@code String}) -- and a parser door whose answer would pass them refuses the text instead: a
     * {@code ParseException} at the text's start, "answer too large" (the owner's ruling of 2026-12-22,
     * docs/rust-port/PARSER_FUZZ.md). A test lowers them to hold that refusal without a 2 GiB answer, and puts back
     * what this returned; they are the process's.
     */
    public String answerLimit(String limits) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment l = utf8(arena, limits);
            return answer(take(guarded(() -> (MemorySegment) answerLimit.invokeExact(l))));
        }
    }

    /** The answers the library handed out and were not yet freed: 0 between calls. */
    public long unfreed() {
        return guarded(() -> (long) unfreed.invokeExact());
    }

    /** {@code text} as a NUL-terminated UTF-8 string. Text holding a NUL cannot be one, and is refused. */
    private static MemorySegment utf8(Arena arena, String text) {
        if (text.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("text for the Rust library holds a NUL character");
        }
        return arena.allocateFrom(text);
    }

    /** An answer's text, the answer freed. */
    private String take(MemorySegment answer) {
        if (answer.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("the Rust library answered null");
        }
        try {
            return answer.reinterpret(Long.MAX_VALUE).getString(0);
        } finally {
            // freed also when the text cannot be taken (the heap: an OutOfMemoryError). The library hands no answer
            // longer than a String holds (answerLimit: a parser door refuses such a text, placed), so getString's
            // IllegalArgumentException "String too large" is not reached. A void downcall through the one guarded
            // site; the value it hands back is unused
            guarded(() -> {
                free.invokeExact(answer);
                return answer;
            });
        }
    }

    /** A downcall: {@code invokeExact}, which declares {@code Throwable}. */
    @FunctionalInterface
    private interface Downcall<T> {
        T call() throws Throwable;
    }

    /**
     * Runs a downcall. The one broad catch of this class (ErrorShapeGuardrailTest's pin): {@code invokeExact} declares
     * {@code Throwable}, and a downcall raises none of its own -- a RuntimeException or an Error (a link failure, the
     * heap) is rethrown unchanged, anything else wrapped; never swallowed, never a value.
     */
    private static <T> T guarded(Downcall<T> downcall) {
        try {
            return downcall.call();
        } catch (Throwable t) {
            if (t instanceof RuntimeException r) {
                throw r;
            }
            if (t instanceof Error e) {
                throw e;
            }
            throw new IllegalStateException("calling the Rust library", t);
        }
    }

    /** A folded answer's text, or its refusal thrown. */
    static String answer(String folded) {
        if (folded.startsWith("OK\n")) {
            return folded.substring(3);
        }
        String[] parts = folded.split("\n", 5);
        if (!parts[0].equals("ERR") || parts.length < 5) {
            throw new IllegalStateException("not an answer of the Rust library: " + folded);
        }
        int line = 0;
        int column = 0;
        if (!parts[3].equals("-")) {
            int colon = parts[3].indexOf(':');
            line = Integer.parseInt(parts[3].substring(0, colon));
            column = Integer.parseInt(parts[3].substring(colon + 1));
        }
        throw new LiteRefusal(parts[1], parts[2].equals("-") ? null : parts[2], line, column, parts[4]);
    }
}
