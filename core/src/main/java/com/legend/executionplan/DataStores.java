// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.executionplan;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * WHERE A RUN'S DATA REFERENCES RESOLVE (docs/DATA_IN_THE_PLAN_2026_11_09.md 2.7, 2026-11-09): a directory per
 * namespace, configured by whoever runs -- data, never a function (the resolver function the planner called until
 * then, {@code PlanningOptions.resources}, is deleted). Planning reads a referenced file through it once, for its
 * digest and size (knowledge); the run reads it again and delivers only bytes whose digest is the plan's. It is not
 * part of any plan: a plan names a reference, and each runner its own stores.
 *
 * @param roots each namespace's directory
 * @param files a host's own files ({@link DataRef.Namespace#HOST}), each by its bytes' SHA-256: a delivered file lies
 *              where its deliverer keeps it, and its plan says what is in it, not where it is
 */
public record DataStores(Map<DataRef.Namespace, Path> roots, Map<String, Path> files) {

    public DataStores {
        EnumMap<DataRef.Namespace, Path> copy = new EnumMap<>(DataRef.Namespace.class);
        roots.forEach((namespace, root) -> copy.put(Objects.requireNonNull(namespace, "namespace"),
                Objects.requireNonNull(root, "root").toAbsolutePath().normalize()));
        roots = Collections.unmodifiableMap(copy);
        files = Collections.unmodifiableMap(new java.util.LinkedHashMap<>(files));
    }

    /** No store: a run whose plan names no data, or refuses each reference by name. */
    public static DataStores none() {
        return new DataStores(Map.of(), Map.of());
    }

    /** The test resources under {@code root}. */
    public static DataStores resources(Path root) {
        return new DataStores(Map.of(DataRef.Namespace.RESOURCE, root), Map.of());
    }

    /** A host's own {@code files}, each by its bytes' SHA-256 ({@link #reference}'s digest). */
    public static DataStores files(Map<String, Path> files) {
        return new DataStores(Map.of(), files);
    }

    /** {@code file} as a plan names it: by its own name, never where it lies, with its bytes' size and digest. */
    public static DataRef reference(Path file, DataRef.Format format) {
        java.security.MessageDigest digest = sha256();
        try (InputStream bytes = new java.security.DigestInputStream(Files.newInputStream(file), digest)) {
            long size = bytes.transferTo(java.io.OutputStream.nullOutputStream());
            return new DataRef(DataRef.Namespace.HOST, String.valueOf(file.getFileName()),
                    java.util.HexFormat.of().formatHex(digest.digest()), size, format);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** How much of a file its first line is looked for in. */
    private static final int FIRST_LINE = 1 << 16;

    /** {@code file}'s first line without its end, which a load names its CSV file's columns by ({@code
     *  planner.DeploymentCommand.DatasetFile#firstLine}); null where it is no text of UTF-8 or has no end in 64 KiB. A quote
     *  that is open where a line ends takes in the line after it: whoever knows the file's format ends its header. */
    public static @com.legend.base.Nullable String firstLine(Path file) {
        try (InputStream bytes = Files.newInputStream(file)) {
            byte[] top = bytes.readNBytes(FIRST_LINE);
            int end = end(top);
            return end == FIRST_LINE ? null : java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(
                    java.nio.ByteBuffer.wrap(top, 0, end)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return null;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Where the first line ends that leaves no quote open, of either kind; or the last one, where each leaves one. */
    private static int end(byte[] top) {
        int last = -1;
        boolean one = false;
        boolean two = false;
        for (int i = 0; i < top.length; i++) {
            one ^= top[i] == '\'';
            two ^= top[i] == '"';
            if (top[i] == '\n' || top[i] == '\r') {
                if (!one && !two) {
                    return i;
                }
                last = i;
            }
        }
        return last < 0 ? top.length : last;
    }

    /**
     * The bytes {@code name} names in {@code namespace}: refused by name where these stores have no store for the
     * namespace ({@link IllegalStateException}) or no file of that name ({@link java.io.FileNotFoundException}, in
     * an {@link UncheckedIOException}).
     */
    public byte[] read(DataRef.Namespace namespace, String name) {
        Path root = roots.get(namespace);
        if (root == null) {
            throw new IllegalStateException("data '" + name + "' in namespace " + namespace + ": this run was given"
                    + " no store for it");
        }
        Path file = root.resolve(DataRef.requireName(name)).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) {
            throw new UncheckedIOException(new java.io.FileNotFoundException("data '" + name + "' in namespace "
                    + namespace + ": no file of that name in its store"));
        }
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code ref}'s bytes, to be read once: a host's own file as it is read, for it may be large; any other's as
     *  {@link #read} reads them. Refused by name where these stores have none. What they are is their reader's to
     *  check. */
    public InputStream open(DataRef ref) {
        if (ref.namespace() != DataRef.Namespace.HOST) {
            return new java.io.ByteArrayInputStream(read(ref.namespace(), ref.name()));
        }
        Path file = files.get(ref.digest());
        if (file == null) {
            throw new IllegalStateException("data '" + ref.name() + "' in namespace " + ref.namespace()
                    + ": this run was given no file of its digest");
        }
        try {
            return Files.newInputStream(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A digest a reference's bytes are fed to, as they pass or whole: a reference names them by it, in lowercase
     *  hex. */
    public static java.security.MessageDigest sha256() {
        try {
            return java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("the JDK has no SHA-256", e);
        }
    }
}
