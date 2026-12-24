// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * What the entry-point tests of every layer share (bar item 5; {@link ParserEntryPointsTest},
 * {@link SqlEntryPointsTest}): the tables' and the jar lists' readers, and THE check -- a layer's table names every
 * public class and member of main's layer in //core's jars, and no other.
 */
final class LayerTables {

    private LayerTables() {
    }

    /** The jars a {@code package_jars} file lists (runfiles paths from the workspace's own folder, where a test
     *  starts), named by a system property. */
    static List<Path> jars(String property) throws IOException {
        List<Path> jars = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(System.getProperty(property)), StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                jars.add(Path.of(line));
            }
        }
        return jars;
    }

    /** A table's rows (its {@code #} lines left out), the file named by a system property. */
    static List<String[]> rows(String property) throws IOException {
        List<String[]> rows = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(System.getProperty(property)), StandardCharsets.UTF_8)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                rows.add(line.split("\t", -1));
            }
        }
        return rows;
    }

    /** A row's member: class, kind, name, descriptor, static -- {@link LayerMembers.Member#line}. */
    static String key(String[] row) {
        return String.join("\t", row[0], row[1], row[2], row[3], row[4]);
    }

    /**
     * The table names every public class and member of main's layer (read from the jars' class files) once, each with
     * a known disposition and a twin or a reason, and names none main's layer does not have: a merge of main that
     * adds, removes or changes one is red until the table places it.
     */
    static void namesEveryPublicMemberAndNoOther(ReachLayer layer, String jarsProperty, String tableProperty,
            int atLeast, Set<String> dispositions, String what, String doc) throws IOException {
        Set<String> inJars = new TreeSet<>();
        for (LayerMembers.Member m : LayerMembers.of(layer, jars(jarsProperty))) {
            if (!m.kind().equals("internal")) {
                inJars.add(m.line());
            }
        }
        assertTrue(inJars.size() > atLeast, "main's layer was not read: " + inJars.size()
                + " public classes and members");
        Set<String> inTable = new TreeSet<>();
        for (String[] row : rows(tableProperty)) {
            assertTrue(inTable.add(key(row)), "the table names a member twice: " + key(row));
            assertTrue(dispositions.contains(row[5]), "no such disposition: " + String.join(" ", row));
            assertTrue(!row[6].isBlank() && !row[6].contains("?"), "a row with no twin and no reason: " + key(row));
        }
        Set<String> unnamed = new TreeSet<>(inJars);
        unnamed.removeAll(inTable);
        Set<String> gone = new TreeSet<>(inTable);
        gone.removeAll(inJars);
        assertEquals("", String.join("\n", unnamed), "public members of main's " + what + " the table does not name"
                + " (give each a Rust twin or list it out of scope: " + doc + ")");
        assertEquals("", String.join("\n", gone), "the table names members main's " + what + " no longer has");
    }
}
