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

    private static final Set<String> DISPOSITIONS = Set.of("twin", "shared", "out-of-scope");
    private static final Set<String> REACH = Set.of("shadow", "shared", "ide-server-stage", "generator", "test-direct",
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

    private static String layerClass(String internalName) {
        // an array's class entry is its descriptor
        String name = internalName.replaceFirst("^\\[+L", "").replaceFirst(";$", "");
        return name.startsWith("com/legend/parser/") || name.startsWith("com/legend/lexer/")
                ? name.replace('/', '.') : null;
    }

    /**
     * OUT OF SCOPE: IDE, SERVER STAGE (ruling 64; the coordinator, 2026-12-22). Read from the class files of //core's
     * jars: a class outside the layer whose constant pool names a class of the layer that is neither a shadow nor
     * one of the hand-off's own types must be a class of {@code com.legend.ide}, and what the package names --
     * (its class, the layer's class, the member) -- is EXACTLY {@code PARSER_IDE_REACH.tsv}'s {@code link} rows.
     * A product class of another package linking main's parser Java is red; so is a new member, or a new class of
     * the package, and a row nothing links any more.
     */
    @Test
    void onlyComLegendIdeLinksMainsParserJavaAndExactlyTheListedMembers() throws IOException {
        Map<String, String> reach = new TreeMap<>();
        for (String[] row : rows("parser.reach")) {
            reach.put(row[0], row[2]);
        }
        Set<String> links = new TreeSet<>();
        List<String> strangers = new ArrayList<>();
        int classes = 0;
        for (Path jar : jars("parser.mains_jars")) {
            try (java.util.jar.JarFile file = new java.util.jar.JarFile(jar.toFile())) {
                for (java.util.jar.JarEntry entry : java.util.Collections.list(file.entries())) {
                    if (!entry.getName().endsWith(".class") || layerClass(
                            entry.getName().substring(0, entry.getName().length() - 6)) != null) {
                        continue;
                    }
                    java.lang.classfile.ClassModel model;
                    try (java.io.InputStream in = file.getInputStream(entry)) {
                        model = java.lang.classfile.ClassFile.of().parse(in.readAllBytes());
                    }
                    classes++;
                    String user = model.thisClass().asInternalName().replace('/', '.');
                    for (java.lang.classfile.constantpool.PoolEntry e : model.constantPool()) {
                        String owner;
                        String member = "-";
                        String descriptor = "-";
                        if (e instanceof java.lang.classfile.constantpool.MemberRefEntry m) {
                            owner = layerClass(m.owner().asInternalName());
                            member = m.name().stringValue();
                            descriptor = m.type().stringValue();
                        } else if (e instanceof java.lang.classfile.constantpool.ClassEntry c) {
                            owner = layerClass(c.asInternalName());
                        } else {
                            continue;
                        }
                        if (owner == null) {
                            continue;
                        }
                        String at = reach.get(owner);
                        if (at == null || at.equals("shared") || at.equals("shadow")) {
                            continue;
                        }
                        String link = String.join("\t", user, "link", owner, member, descriptor, at);
                        if (user.startsWith("com.legend.ide.")) {
                            links.add(link);
                        } else {
                            strangers.add(link + "\t(" + jar.getFileName() + ")");
                        }
                    }
                }
            }
        }
        assertTrue(classes > 1_000, "//core's jars were not read: " + classes + " classes outside the layer");
        assertEquals("", String.join("\n", strangers), "classes of main's product code outside com.legend.ide whose"
                + " constant pool names main's parser Java (a class that is neither a shadow nor shared): under the"
                + " swap that is a path past the Rust parser. Only com.legend.ide is out of scope (ruling 64)");
        Set<String> listed = new TreeSet<>();
        Set<String> named = new TreeSet<>();
        for (String[] row : rows("parser.ide_reach")) {
            assertTrue(row[1].equals("link") || row[1].equals("enter"), "how: " + String.join(" ", row));
            assertTrue(row[0].startsWith("com.legend.ide."), "the list is com.legend.ide's: " + String.join(" ", row));
            assertEquals(reach.get(row[2]), row[5], "the class's reach: " + String.join(" ", row));
            assertTrue(row[5].equals("ide-server-stage") || row[1].equals("enter") && row[5].equals("shared"),
                    "com.legend.ide reaches a class that is not listed for it: " + String.join(" ", row));
            if (row[1].equals("link")) {
                listed.add(String.join("\t", row));
            }
            named.add(row[2]);
            named.add(row[2] + "\t" + row[3] + "\t" + row[4]);
        }
        assertEquals(String.join("\n", listed), String.join("\n", links), "PARSER_IDE_REACH.tsv's `link` rows and"
                + " what com.legend.ide's class files name of main's parser Java (ruling 64: the list is exact)");
        // table A: a row is out of scope for the ide package exactly when the list names it
        int ideRows = 0;
        for (String[] row : rows("parser.entry_points")) {
            boolean inList = named.contains(row[1].equals("class") ? row[0] : row[0] + "\t" + row[2] + "\t" + row[3]);
            boolean ide = row[5].equals("out-of-scope") && row[6].startsWith("ide, server stage: ");
            ideRows += ide ? 1 : 0;
            if ("ide-server-stage".equals(reach.get(row[0]))) {
                assertEquals(inList, ide, "out of scope for com.legend.ide, or not: " + key(row));
            } else {
                assertTrue(!ide, "ide, server stage, of a class the package does not reach: " + key(row));
            }
        }
        assertTrue(ideRows > 0, "no row is out of scope for the ide package, yet the list has rows");
        System.out.println("ParserEntryPointsTest: " + classes + " classes of //core's jars outside the layer read; "
                + links.size() + " links from com.legend.ide to main's parser Java, exactly the list's; 0 from a class"
                + " of any other package; " + ideRows + " rows of the table out of scope for the package");
    }
}
