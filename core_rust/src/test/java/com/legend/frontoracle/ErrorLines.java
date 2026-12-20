// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.frontoracle;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * AN ERROR LINE'S RECORD (the Rust port's merge of main at 8d6bc27c5, 2026-11-30; the owner's ruling 48: "the frozen
 * error lines gain the code and its values, so every differential checks the record against main's Java"), for the
 * names, normalizer and element oracles' tools (NameAnswers, NormalizerAnswers, ElementAnswers): the suffix each error
 * line gains, and the measurement that the lines gained it and nothing else.
 */
final class ErrorLines {

    private ErrorLines() {
    }

    /** The records met, by code (and, for a MISSING, its noun), over the run: printed at its end, never hashed. */
    static final TreeMap<String, Long> RECORDS = new TreeMap<>();

    /**
     * The suffix an error line gains: {@code TAB @-} where the error carries no record (a site with a text of its own,
     * a JDK exception), else {@code TAB @} and the record as JSON --
     * {@code {"code":<family.name>,"values":[...],"position":<null or text>,"frames":<count>}}. Its position and its
     * frames are written although nothing D, E or F raises has either, so one that had any would differ from Rust's
     * (whose records hold no frame). Strings as {@link RecordCodec#string} writes them.
     */
    static String suffix(Throwable e) {
        com.legend.error.ErrorRecord r = e instanceof com.legend.error.LegendError le ? le.record() : null;
        if (r == null) {
            return "\t@-";
        }
        RECORDS.merge(r.code().qualified() + (r.code() == com.legend.error.CompileKind.MISSING && !r.values().isEmpty()
                ? "[" + r.values().get(0) + "]" : ""), 1L, Long::sum);
        StringBuilder sb = new StringBuilder("\t@{\"code\":");
        RecordCodec.string(sb, r.code().qualified());
        sb.append(",\"values\":[");
        List<String> values = r.values();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            RecordCodec.string(sb, values.get(i));
        }
        sb.append("],\"position\":");
        if (r.position() == null) {
            sb.append("null");
        } else {
            RecordCodec.string(sb, r.position());
        }
        return sb.append(",\"frames\":").append(r.frames().size()).append('}').toString();
    }

    /** A suffix {@link #suffix} writes, exactly (a JSON string of {@link RecordCodec#string}'s holds no raw quote,
     *  backslash or control character). */
    private static final Pattern SUFFIX = Pattern.compile(
            "\t@(?:-|\\{\"code\":\"[^\"\\\\]*\",\"values\":\\[(?:\"(?:[^\"\\\\]|\\\\.)*\"(?:,\"(?:[^\"\\\\]|\\\\.)*\")*)?"
            + "\\],\"position\":(?:null|\"(?:[^\"\\\\]|\\\\.)*\"),\"frames\":\\d+\\})");

    /** {@code form} without its records' suffixes: the form as the oracles froze it before ruling 48's records. */
    static String withoutRecords(String form) {
        return form.indexOf("\t@") < 0 ? form : SUFFIX.matcher(form).replaceAll("");
    }

    /** {@code --legacy FILE}: each form whose suffixes change it, {@code hash TAB hash-without-them}, so one run proves
     *  the error lines gained the record and nothing else (every other form hashes the same both ways). */
    private static BufferedWriter legacy;

    static void openLegacy(Path file) throws IOException {
        legacy = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
    }

    /** Closes {@code --legacy}'s file and prints the records met. */
    static void close(String tool) throws IOException {
        if (legacy != null) {
            legacy.close();
            legacy = null;
        }
        RECORDS.forEach((k, v) -> System.out.printf("[%s] record %s\t%d%n", tool, k, v));
    }

    /** Notes {@code form}'s hash without its suffixes, where they change it ({@link #openLegacy}). */
    static void noteLegacy(MessageDigest md, String form, String hash) {
        if (legacy == null) {
            return;
        }
        String old = withoutRecords(form);
        if (!old.equals(form)) {
            try {
                legacy.write(hash + "\t" + HexFormat.of().formatHex(md.digest(old.getBytes(StandardCharsets.UTF_16LE)))
                        + "\n");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
