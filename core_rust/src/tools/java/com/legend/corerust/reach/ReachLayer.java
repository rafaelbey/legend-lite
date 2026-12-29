// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.reach;

import java.util.List;
import java.util.Set;

/**
 * A LAYER OF MAIN'S JAVA THAT THE OVERLAY SWAPS (the Rust port's gates, bar item 5): the packages its classes are in,
 * the jars of //core that hold them, the names the overlay shadows that tell a swapped class path from main's, and the
 * values of the flag {@code //core_rust:swap} under which the layer is swapped. The agent, the member reader, the two
 * tests of each layer and the tables' writer (core_rust/swap/entry_points.py: the same facts, in its {@code LAYERS})
 * take one of these; nothing else says what a layer is.
 */
public enum ReachLayer {

    /** Main's parser layer: {@code com.legend.parser.**}, {@code com.legend.lexer.**} (stage G, step G5). */
    PARSER("parser", List.of("com.legend.parser.", "com.legend.lexer."),
            Set.of("core/libparser.jar", "core/liblexer.jar"), "com/legend/parser/",
            List.of("PmcdParser", "SpecParser", "SectionGrammarRegistry", "RustParsers"),
            Set.of("parser", "parser_token_probe", "every_layer")),

    /** Main's SQL generation layer: {@code com.legend.sql.dialect} (stage S, step S2). */
    SQL("sql", List.of("com.legend.sql.dialect."), Set.of("core/libsql_dialect.jar"), "com/legend/sql/dialect/",
            List.of("AnsiSqlRenderer", "DuckDb", "DdlSpelling", "SharedRelationsInPlace", "CatalogModel",
                    "RustDialects"),
            Set.of("sql", "every_layer"));

    private final String flagName;
    private final List<String> packages;
    private final List<String> internalPackages;
    private final Set<String> mainsJars;
    private final String sentinelPackage;
    private final List<String> sentinels;
    private final Set<String> swappedBy;

    ReachLayer(String flagName, List<String> packages, Set<String> mainsJars, String sentinelPackage,
            List<String> sentinels, Set<String> swappedBy) {
        this.flagName = flagName;
        this.packages = packages;
        this.internalPackages = packages.stream().map(p -> p.replace('.', '/')).toList();
        this.mainsJars = mainsJars;
        this.sentinelPackage = sentinelPackage;
        this.sentinels = sentinels;
        this.swappedBy = swappedBy;
    }

    /** The layer's name as the flag and the scripts say it: {@code parser}, {@code sql}. */
    public String flagName() {
        return flagName;
    }

    /** The layer named so, or an exception naming the layers there are. */
    public static ReachLayer named(String flagName) {
        for (ReachLayer layer : values()) {
            if (layer.flagName.equals(flagName)) {
                return layer;
            }
        }
        throw new IllegalArgumentException("no such layer: " + flagName + " (parser, sql)");
    }

    /** True for a class of the layer's packages, by its binary name or its internal one (a class file's path too). */
    public boolean holds(String internalOrBinaryName) {
        for (int i = 0; i < packages.size(); i++) {
            if (internalOrBinaryName.startsWith(packages.get(i))
                    || internalOrBinaryName.startsWith(internalPackages.get(i))) {
                return true;
            }
        }
        return false;
    }

    /** The layer whose packages hold the class, or null. */
    static ReachLayer of(String internalOrBinaryName) {
        if (!internalOrBinaryName.startsWith("com")) {
            return null;
        }
        for (ReachLayer layer : values()) {
            if (layer.holds(internalOrBinaryName)) {
                return layer;
            }
        }
        return null;
    }

    /** Main's layer is the classes of the packages in THESE jars of //core ({@code <package directory>/<jar>}): never
     *  the overlay's shadows of the same names, never a test's class in those packages. */
    public boolean isMainsJar(String jar) {
        return mainsJars.contains(jar);
    }

    /** The package (a resource path) and simple names of classes the overlay shadows or brings: where the first of
     *  each comes from on a class path says whether a JVM is swapped (a report's {@code # first} lines). */
    String sentinelPackage() {
        return sentinelPackage;
    }

    List<String> sentinels() {
        return sentinels;
    }

    /** True when the flag's value ({@code //core_rust:swap}'s target name: {@code none} when unset) swaps this
     *  layer. */
    public boolean swappedUnder(String swap) {
        return swappedBy.contains(swap);
    }
}
