// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.probe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Where a JVM loads each class of the overlay from (the Rust port's stage O, step O2): for every line of
 * //core_rust:overlay_classes ({@code layers TAB class TAB the overlay's jar}), the class's code source as
 * {@code <package directory>/<jar>} ({@code core_rust/libparser_doors.jar}, {@code core/libparser.jar}), or
 * {@code absent} when no jar on the class path holds it. No class is initialised (the Rust library is never loaded).
 */
public final class OverlayProbe {

    /** One class of the overlay: the layers whose swap carries it, its name, the overlay's jar that holds it. */
    public record Row(List<String> layers, String className, String overlayJar) {
    }

    private OverlayProbe() {
    }

    public static List<Row> rows(Path classes) throws IOException {
        List<Row> rows = new ArrayList<>();
        for (String line : Files.readAllLines(classes, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                String[] f = line.split("\t");
                rows.add(new Row(List.of(f[0].split(",")), f[1], f[2]));
            }
        }
        return rows;
    }

    /** {@code class=<where it was loaded from>}, a line per row. */
    public static String report(List<Row> rows) {
        StringBuilder out = new StringBuilder();
        for (Row row : rows) {
            out.append(row.className()).append('=').append(source(row.className())).append('\n');
        }
        return out.toString();
    }

    /** What {@link #report} must say when the build flag names the overlay target {@code swap}: a class of a swapped
     *  layer comes from the overlay's jar; {@code null} for a class that must come from anywhere else (core's own jar,
     *  or no jar at all). */
    public static List<String> expected(List<Row> rows, String swap) {
        List<String> out = new ArrayList<>();
        for (Row row : rows) {
            boolean swapped = swap.equals("every_layer") || row.layers().contains(swap);
            out.add(swapped ? row.className() + "=core_rust/" + row.overlayJar() : null);
        }
        return out;
    }

    private static String source(String className) {
        Class<?> c;
        try {
            c = Class.forName(className, false, OverlayProbe.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            return "absent";
        }
        String path = c.getProtectionDomain().getCodeSource().getLocation().getPath();
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        int jar = path.lastIndexOf('/');
        int dir = path.lastIndexOf('/', jar - 1);
        return path.substring(dir + 1);
    }
}
