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
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * THE ENTRY-POINT TABLE IS MAIN'S PARSER LAYER, MEMBER FOR MEMBER (the Rust port's stage G, step G5, bar item 5;
 * docs/rust-port/PARSER_ENTRY_POINTS.md): {@code core_rust/swap/parser/PARSER_ENTRY_POINTS.tsv} names every public
 * class of {@code com.legend.parser.**} / {@code com.legend.lexer.**} in //core's own jars and every public
 * constructor, method and field of it -- read here from the jars' class files ({@link LayerMembers}), so a merge of
 * main that adds, removes or changes one is red until the table says what answers it -- and
 * {@code PARSER_REACH.tsv} names every class of the layer. A row that claims a Rust twin names a member the overlay's
 * jars really have, under main's name and descriptor.
 */
class ParserEntryPointsTest {

    private static final Set<String> DISPOSITIONS = Set.of("twin", "shared", "out-of-scope", "OPEN");
    private static final Set<String> REACH = Set.of("shadow", "shared", "PRODUCT", "generator", "test-direct",
            "loaded-only", "not-loaded");

    private static List<Path> jars(String property) throws IOException {
        List<Path> jars = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(System.getProperty(property)), StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                // a runfiles path from the workspace's own folder, where a test starts
                jars.add(Path.of(line));
            }
        }
        return jars;
    }

    private static List<String[]> rows(String property) throws IOException {
        List<String[]> rows = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(System.getProperty(property)), StandardCharsets.UTF_8)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                rows.add(line.split("\t", -1));
            }
        }
        return rows;
    }

    private static String key(String[] row) {
        return String.join("\t", row[0], row[1], row[2], row[3], row[4]);
    }

    @Test
    void theTableNamesEveryPublicMemberOfMainsLayerAndNoOther() throws IOException {
        Set<String> inJars = new TreeSet<>();
        for (LayerMembers.Member m : LayerMembers.of(jars("parser.mains_jars"))) {
            if (!m.kind().equals("internal")) {
                inJars.add(m.line());
            }
        }
        assertTrue(inJars.size() > 400, "main's layer was not read: " + inJars.size() + " public classes and members");
        Set<String> inTable = new TreeSet<>();
        for (String[] row : rows("parser.entry_points")) {
            assertTrue(inTable.add(key(row)), "the table names a member twice: " + key(row));
            assertTrue(DISPOSITIONS.contains(row[5]), "no such disposition: " + String.join(" ", row));
            assertTrue(!row[6].isBlank() && !row[6].contains("?"), "a row with no twin and no reason: " + key(row));
        }
        Set<String> unnamed = new TreeSet<>(inJars);
        unnamed.removeAll(inTable);
        Set<String> gone = new TreeSet<>(inTable);
        gone.removeAll(inJars);
        assertEquals("", String.join("\n", unnamed), "public members of main's parser layer the table does not name"
                + " (give each a Rust twin or list it out of scope: docs/rust-port/PARSER_ENTRY_POINTS.md)");
        assertEquals("", String.join("\n", gone), "the table names members main's parser layer no longer has");
    }

    @Test
    void everyTwinIsAMemberOfTheOverlay() throws IOException {
        Set<String> overlay = new TreeSet<>();
        for (LayerMembers.Member m : LayerMembers.of(jars("parser.overlay_jars"))) {
            overlay.add(m.line());
        }
        List<String> missing = new ArrayList<>();
        int twins = 0;
        for (String[] row : rows("parser.entry_points")) {
            if (row[5].equals("twin")) {
                twins++;
                if (!overlay.contains(key(row))) {
                    missing.add(key(row));
                }
            }
        }
        assertTrue(twins > 0, "the table claims no twin at all");
        assertEquals("", String.join("\n", missing), "twins the overlay's jars do not have under main's name and"
                + " descriptor");
    }

    @Test
    void theReachTableNamesEveryClassOfMainsLayer() throws IOException {
        Map<String, String> inJars = new TreeMap<>();
        for (LayerMembers.Member m : LayerMembers.of(jars("parser.mains_jars"))) {
            if (m.kind().equals("class") || m.kind().equals("internal")) {
                inJars.put(m.className(), m.kind().equals("class") ? "public" : "internal");
            }
        }
        Set<String> overlay = new TreeSet<>();
        for (LayerMembers.Member m : LayerMembers.of(jars("parser.overlay_jars"))) {
            overlay.add(m.className());
        }
        Map<String, String> inTable = new TreeMap<>();
        Set<String> shared = new TreeSet<>();
        for (String[] row : rows("parser.reach")) {
            inTable.put(row[0], row[1]);
            assertTrue(REACH.contains(row[2]), "no such reach: " + String.join(" ", row));
            // a shadow is exactly a class the overlay has under main's name
            assertEquals(overlay.contains(row[0]), row[2].equals("shadow"), "shadow or not: " + row[0]);
            if (row[2].equals("shared")) {
                shared.add(row[0]);
            }
        }
        assertEquals(inJars, inTable, "the reach table and the classes of main's parser layer");
        // a member is `shared` only when its class is one of the hand-off's own types; a member of such a class
        // that is not `shared` says why (its body runs main's parser Java) and is main's tests' alone
        for (String[] row : rows("parser.entry_points")) {
            if (row[5].equals("shared")) {
                assertTrue(shared.contains(row[0]), "shared, of a class that is not: " + key(row));
            } else if (shared.contains(row[0]) && !row[5].equals("twin")) {
                assertTrue(row[5].equals("out-of-scope") && row[6].startsWith("test-direct: its body calls main's"),
                        "a shared type's member that is not shared, without its reason: " + key(row));
            }
        }
    }
}
