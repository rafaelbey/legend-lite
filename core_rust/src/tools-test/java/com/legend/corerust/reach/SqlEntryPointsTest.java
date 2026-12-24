// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;

/**
 * THE ENTRY-POINT TABLE IS MAIN'S SQL GENERATION LAYER, MEMBER FOR MEMBER (the Rust port's stage S, step S2, bar
 * item 5; docs/rust-port/SQL_ENTRY_POINTS.md): {@code core_rust/swap/sql/SQL_ENTRY_POINTS.tsv} names every public
 * class of {@code com.legend.sql.dialect} in //core's own jar and every public constructor, method and field of it --
 * read here from the jar's class files ({@link LayerMembers}), so a merge of main that adds, removes or changes one
 * is red until the table says what answers it -- and {@code SQL_REACH.tsv} names every class of the layer. A row that
 * claims a Rust twin names a member the overlay's jars really have under main's name and descriptor (its own, one a
 * shadow inherits from the shadow it extends, or -- for the renderer base -- one every dialect shadow declares);
 * every method of {@code SqlDialect} is declared by each of the twelve dialect shadows and by
 * {@code com.legend.ffi.RustDialect}, the dialect behind them, so none of main's defaults answers on the swapped path; and no class of //core outside the layer links a class of it that is neither a shadow nor
 * a shared type, or a member of a shadowed class the overlay does not answer.
 */
class SqlEntryPointsTest {

    private static final String PACKAGE = "com.legend.sql.dialect.";
    private static final String BASE = PACKAGE + "AnsiSqlRenderer";
    private static final String DIALECT = PACKAGE + "SqlDialect";
    private static final Set<String> DISPOSITIONS = Set.of("twin", "shared", "out-of-scope");
    private static final Set<String> REACH = Set.of("shadow", "shared", "generator", "test-direct", "loaded-only",
            "not-loaded");

    private static List<String[]> rows(String property) throws IOException {
        return LayerTables.rows(property);
    }

    /** The overlay's classes of the layer's package: each one's public members, and what it extends. */
    private record Overlay(Set<String> members, Set<String> classes, Map<String, String> extended) {

        static Overlay read() throws IOException {
            List<Path> jars = LayerTables.jars("sql.overlay_jars");
            Set<String> members = new TreeSet<>();
            Set<String> classes = new TreeSet<>();
            for (LayerMembers.Member m : LayerMembers.of(ReachLayer.SQL, jars)) {
                members.add(m.line());
                classes.add(m.className());
            }
            Map<String, String> extended = new TreeMap<>();
            for (String line : LayerMembers.bodies(ReachLayer.SQL, jars)) {
                String[] f = line.split("\t", -1);
                if (f[1].equals("<class>")) {
                    extended.put(f[0], f[4]);
                }
            }
            return new Overlay(members, classes, extended);
        }

        /** The class and the overlay's classes it extends, nearest first. */
        List<String> line(String className) {
            List<String> out = new ArrayList<>();
            for (String c = className; c != null && classes.contains(c); c = extended.get(c)) {
                out.add(c);
            }
            return out;
        }

        /** True when the class, or an overlay class it extends, declares the member. */
        boolean answers(String className, String kind, String name, String descriptor, String isStatic) {
            for (String c : kind.equals("method") ? line(className) : List.of(className)) {
                if (members.contains(String.join("\t", c, kind, name, descriptor, isStatic))) {
                    return true;
                }
            }
            return false;
        }

        /** The dialect shadows: the overlay's classes that extend its renderer base. */
        Set<String> dialects() {
            Set<String> out = new TreeSet<>();
            for (String c : classes) {
                if (!c.equals(BASE) && line(c).contains(BASE)) {
                    out.add(c);
                }
            }
            return out;
        }
    }

    @Test
    void theTableNamesEveryPublicMemberOfMainsLayerAndNoOther() throws IOException {
        LayerTables.namesEveryPublicMemberAndNoOther(ReachLayer.SQL, "sql.mains_jars", "sql.entry_points", 800,
                DISPOSITIONS, "SQL generation layer", "docs/rust-port/SQL_ENTRY_POINTS.md");
    }

    @Test
    void everyTwinIsAMemberOfTheOverlay() throws IOException {
        Overlay overlay = Overlay.read();
        Set<String> dialects = overlay.dialects();
        assertEquals(12, dialects.size(), "the dialect shadows: " + dialects);
        List<String> missing = new ArrayList<>();
        int twins = 0;
        for (String[] row : rows("sql.entry_points")) {
            if (!row[5].equals("twin")) {
                continue;
            }
            twins++;
            boolean has = overlay.answers(row[0], row[1], row[2], row[3], row[4]);
            if (!has && row[0].equals(BASE) && row[1].equals("method")) {
                // SqlDialect's method, abstract in the overlay's base: every dialect shadow declares it
                has = true;
                for (String d : dialects) {
                    has &= overlay.answers(d, row[1], row[2], row[3], row[4]);
                }
            }
            if (!has) {
                missing.add(LayerTables.key(row));
            }
        }
        assertTrue(twins > 150, "the table claims " + twins + " twins");
        assertEquals("", String.join("\n", missing), "twins the overlay's jars do not have under main's name and"
                + " descriptor (its own, an extended shadow's, or every dialect shadow's)");
    }

    /** The public instance methods ({@code name + descriptor}) {@code com.legend.ffi.RustDialect} itself declares:
     *  the dialect behind every shadow (what {@code RustDialects.provider().dialect} makes), read from its class
     *  file in the overlay's jars. */
    private static Set<String> rustDialectMethods() throws IOException {
        for (Path jar : LayerTables.jars("sql.overlay_jars")) {
            try (JarFile file = new JarFile(jar.toFile())) {
                JarEntry entry = file.getJarEntry("com/legend/ffi/RustDialect.class");
                if (entry == null) {
                    continue;
                }
                Set<String> out = new TreeSet<>();
                try (InputStream in = file.getInputStream(entry)) {
                    for (java.lang.classfile.MethodModel m : ClassFile.of().parse(in.readAllBytes()).methods()) {
                        if (m.flags().has(java.lang.reflect.AccessFlag.PUBLIC)
                                && !m.flags().has(java.lang.reflect.AccessFlag.STATIC)
                                && !m.flags().has(java.lang.reflect.AccessFlag.ABSTRACT)) {
                            out.add(m.methodName().stringValue() + m.methodType().stringValue());
                        }
                    }
                }
                return out;
            }
        }
        throw new AssertionError("com.legend.ffi.RustDialect is in none of the overlay's jars");
    }

    @Test
    void everyMethodOfSqlDialectIsDeclaredByEveryDialectShadow() throws IOException {
        Overlay overlay = Overlay.read();
        Set<String> dialects = overlay.dialects();
        Set<String> rust = rustDialectMethods();
        List<String> defaulted = new ArrayList<>();
        int methods = 0;
        for (LayerMembers.Member m : LayerMembers.of(ReachLayer.SQL, LayerTables.jars("sql.mains_jars"))) {
            if (m.className().equals(DIALECT) && m.kind().equals("method") && !m.isStatic()) {
                methods++;
                // the dialect behind the shadows: a method it left to the interface would be main's default (Java)
                // answering THROUGH a shadow
                if (!rust.contains(m.name() + m.descriptor())) {
                    defaulted.add("com.legend.ffi.RustDialect does not declare " + m.name() + m.descriptor());
                }
                for (String d : dialects) {
                    if (!overlay.answers(d, "method", m.name(), m.descriptor(), "-")) {
                        defaulted.add(d + " does not declare " + m.name() + m.descriptor());
                    }
                }
            }
        }
        assertTrue(methods > 40, "main's SqlDialect was not read: " + methods + " methods");
        assertEquals("", String.join("\n", defaulted), "methods of main's SqlDialect a dialect shadow, or the Rust"
                + " dialect behind the shadows, leaves to the interface: main's default (Java) would answer on the"
                + " swapped path, or nothing would");
        System.out.println("SqlEntryPointsTest: " + methods + " methods of main's SqlDialect, each declared by each of"
                + " the " + dialects.size() + " dialect shadows (its own or an extended shadow's) and by"
                + " com.legend.ffi.RustDialect, the dialect behind them");
    }

    @Test
    void theReachTableNamesEveryClassOfMainsLayer() throws IOException {
        Map<String, String> inJars = new TreeMap<>();
        for (LayerMembers.Member m : LayerMembers.of(ReachLayer.SQL, LayerTables.jars("sql.mains_jars"))) {
            if (m.kind().equals("class") || m.kind().equals("internal")) {
                inJars.put(m.className(), m.kind().equals("class") ? "public" : "internal");
            }
        }
        Overlay overlay = Overlay.read();
        Map<String, String> inTable = new TreeMap<>();
        Set<String> shared = new TreeSet<>();
        for (String[] row : rows("sql.reach")) {
            inTable.put(row[0], row[1]);
            assertTrue(REACH.contains(row[2]), "no such reach: " + String.join(" ", row));
            // a shadow is exactly a class the overlay has under main's name
            assertEquals(overlay.classes().contains(row[0]), row[2].equals("shadow"), "shadow or not: " + row[0]);
            if (row[2].equals("shared")) {
                shared.add(row[0]);
            }
        }
        assertEquals(inJars, inTable, "the reach table and the classes of main's SQL generation layer");
        // a member is `shared` only when its class is one of the hand-off's own types, and every public member of
        // such a class is `shared` or says why not (its body runs main's unshadowed SQL Java: main's tests' alone)
        for (String[] row : rows("sql.entry_points")) {
            if (row[5].equals("shared")) {
                assertTrue(shared.contains(row[0]), "shared, of a class that is not: " + LayerTables.key(row));
            } else if (shared.contains(row[0])) {
                assertTrue(row[5].equals("out-of-scope") && row[6].contains("calls main's unshadowed "),
                        "a shared type's member that is not shared, without its reason: " + LayerTables.key(row));
            }
        }
    }

    private static String layerClass(String internalName) {
        // an array's class entry is its descriptor
        String name = internalName.replaceFirst("^\\[+L", "").replaceFirst(";$", "");
        return ReachLayer.SQL.holds(name) ? name.replace('/', '.') : null;
    }

    /**
     * Read from the class files of //core's jars: a class outside the layer whose constant pool names a class of the
     * layer names a SHARED type, or a SHADOWED class -- and of a shadowed class only members the table gives a twin
     * (the overlay answers them; any other would be a NoSuchMethodError or main's Java under the swap). A class that
     * names an unshadowed class of the layer with logic is a product path past the Rust renderer: red. (Its reach is
     * //core's jars: product code of other Bazel packages -- test-runner's testplan.BodyDriver, which calls
     * SharedRelationsInPlace -- is covered by the census at each re-measurement and by the reach run.)
     */
    @Test
    void coreLinksOnlySharedTypesAndTwinsOfMainsSqlJava() throws IOException {
        Map<String, String> reach = new TreeMap<>();
        for (String[] row : rows("sql.reach")) {
            reach.put(row[0], row[2]);
        }
        Set<String> twins = new TreeSet<>();
        for (String[] row : rows("sql.entry_points")) {
            if (row[5].equals("twin")) {
                twins.add(row[0] + "#" + row[2] + row[3]);
            }
        }
        List<String> strangers = new ArrayList<>();
        Set<String> linked = new TreeSet<>();
        int classes = 0;
        for (Path jar : LayerTables.jars("sql.mains_jars")) {
            try (JarFile file = new JarFile(jar.toFile())) {
                for (JarEntry entry : Collections.list(file.entries())) {
                    if (!entry.getName().endsWith(".class")
                            || layerClass(entry.getName().substring(0, entry.getName().length() - 6)) != null) {
                        continue;
                    }
                    ClassModel model;
                    try (InputStream in = file.getInputStream(entry)) {
                        model = ClassFile.of().parse(in.readAllBytes());
                    }
                    classes++;
                    String user = model.thisClass().asInternalName().replace('/', '.');
                    for (PoolEntry e : model.constantPool()) {
                        String owner;
                        String member = null;
                        if (e instanceof MemberRefEntry m) {
                            owner = layerClass(m.owner().asInternalName());
                            member = m.name().stringValue() + m.type().stringValue();
                        } else if (e instanceof ClassEntry c) {
                            owner = layerClass(c.asInternalName());
                        } else {
                            continue;
                        }
                        if (owner == null) {
                            continue;
                        }
                        String at = reach.get(owner);
                        if ("shared".equals(at)) {
                            continue;
                        }
                        if ("shadow".equals(at) && (member == null || twins.contains(owner + "#" + member))) {
                            if (member != null) {
                                linked.add(owner + "#" + member);
                            }
                            continue;
                        }
                        strangers.add(user + " -> " + owner + (member == null ? "" : "#" + member) + " (" + at + "; "
                                + jar.getFileName() + ")");
                    }
                }
            }
        }
        assertTrue(classes > 1_000, "//core's jars were not read: " + classes + " classes outside the layer");
        assertEquals("", String.join("\n", strangers), "classes of //core outside com.legend.sql.dialect whose"
                + " constant pool names main's SQL Java past the overlay (a class that is neither a shadow nor a"
                + " shared type, or a member of a shadowed class with no twin)");
        assertTrue(!linked.isEmpty(), "//core links no member of a shadowed class: the jars were not read");
        System.out.println("SqlEntryPointsTest: " + classes + " classes of //core's jars outside the layer read; they"
                + " link " + linked.size() + " members of shadowed classes, each a twin, and beyond them shared types"
                + " only");
    }
}
