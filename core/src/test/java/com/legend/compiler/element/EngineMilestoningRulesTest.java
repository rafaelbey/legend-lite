// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.element;

import com.legend.Compiler;
import com.legend.error.CompileKind;
import com.legend.error.ModelException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A TABLE'S MILESTONING NAMES COLUMNS THE TABLE DECLARES, as both upstream compilers hold it
 * ({@code ModelIntegrity.checkDatabase}; legend-engine's {@code testMissingColumnOnMilestoning}). Each clause below
 * went through legend-engine 4.145.0 and legend-pure 5.99.0 on 2026-12-20, written on a table with these columns
 * ({@code docs/records/normalizer-on-demand-2026-12-16/probes/engine-compile-tests/milestoning-columns.tsv}): what
 * both compile compiles here, and what both refuse is refused here, in legend-engine's sentence, naming the column
 * the engine names: the first missing one as written, a clause's columns in the clause's own order. Until 2026-12-20
 * lite compiled every one, reading a milestoning name as a column whether its table declared it or not.
 */
class EngineMilestoningRulesTest {

    /** A model both upstreams compile; each probe is it with another milestoning written on one of its tables. */
    private static final String MODEL = """
            ###Relational
            Database app::db
            (
                Table personTable
                (
                   milestoning(
                      business(BUS_FROM = FROM_Z, BUS_THRU = THRU_Z)
                   )
                   ID INT PRIMARY KEY,
                   FROM_Z DATE,
                   THRU_Z DATE,
                   IN_Z TIMESTAMP,
                   OUT_Z TIMESTAMP,
                   SNAP DATE,
                   "QUOTED_FROM" DATE,
                   NAME VARCHAR(20)
                )
                Table other
                (
                   ID INT PRIMARY KEY,
                   OTHER_FROM DATE
                )
                Schema S
                (
                   Table inSchema
                   (
                      milestoning(
                         processing(PROCESSING_IN = IN_Z, PROCESSING_OUT = OUT_Z)
                      )
                      ID INT PRIMARY KEY,
                      IN_Z TIMESTAMP,
                      OUT_Z TIMESTAMP
                   )
                )
            )
            """;

    private static final String ON_THE_TABLE = "business(BUS_FROM = FROM_Z, BUS_THRU = THRU_Z)";
    private static final String IN_THE_SCHEMA = "processing(PROCESSING_IN = IN_Z, PROCESSING_OUT = OUT_Z)";

    /** The model with {@code clauses} as {@code personTable}'s milestoning. */
    private static String table(String clauses) {
        assertTrue(MODEL.contains(ON_THE_TABLE), "the model has no " + ON_THE_TABLE);
        return MODEL.replace(ON_THE_TABLE, clauses);
    }

    /** One milestoning as written, and the column both upstream compilers refuse it for (none where they compile). */
    record Probe(String name, String clauses, @com.legend.base.Nullable String missing) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static Probe compiles(String name, String clauses) {
        return new Probe(name, clauses, null);
    }

    private static Probe refused(String name, String clauses, String missing) {
        return new Probe(name, clauses, missing);
    }

    static List<Probe> probes() {
        return List.of(
                compiles("a business range", "business(BUS_FROM = FROM_Z, BUS_THRU = THRU_Z)"),
                refused("its from missing", "business(BUS_FROM = nope, BUS_THRU = THRU_Z)", "nope"),
                refused("its thru missing", "business(BUS_FROM = FROM_Z, BUS_THRU = nope)", "nope"),
                refused("both missing: the from first", "business(BUS_FROM = nopeFrom, BUS_THRU = nopeThru)",
                        "nopeFrom"),
                refused("a processing range's in missing", "processing(PROCESSING_IN = nope, PROCESSING_OUT = OUT_Z)",
                        "nope"),
                refused("its out missing", "processing(PROCESSING_IN = IN_Z, PROCESSING_OUT = nope)", "nope"),
                refused("a business snapshot's date missing", "business(BUS_SNAPSHOT_DATE = nope)", "nope"),
                refused("a processing snapshot's date missing", "processing(PROCESSING_SNAPSHOT_DATE = nope)",
                        "nope"),
                compiles("a business snapshot", "business(BUS_SNAPSHOT_DATE = SNAP)"),
                refused("the second clause's column missing",
                        "processing(PROCESSING_IN = IN_Z, PROCESSING_OUT = OUT_Z),\n"
                                + "business(BUS_FROM = nope, BUS_THRU = THRU_Z)", "nope"),
                refused("both clauses' missing, processing written first: its in",
                        "processing(PROCESSING_IN = nopeIn, PROCESSING_OUT = OUT_Z),\n"
                                + "business(BUS_FROM = nopeFrom, BUS_THRU = THRU_Z)", "nopeIn"),
                refused("both clauses' missing, business written first: its from",
                        "business(BUS_FROM = nopeFrom, BUS_THRU = THRU_Z),\n"
                                + "processing(PROCESSING_IN = nopeIn, PROCESSING_OUT = OUT_Z)", "nopeFrom"),
                refused("a column written in another case", "business(BUS_FROM = from_z, BUS_THRU = THRU_Z)",
                        "from_z"),
                compiles("a column that is no date: a VARCHAR", "business(BUS_FROM = NAME, BUS_THRU = THRU_Z)"),
                compiles("a column that is no date: an INT", "business(BUS_FROM = ID, BUS_THRU = THRU_Z)"),
                refused("a dimension written twice, the first clause's column missing",
                        "business(BUS_FROM = nope, BUS_THRU = THRU_Z),\n"
                                + "business(BUS_FROM = FROM_Z, BUS_THRU = THRU_Z)", "nope"),
                refused("a dimension written twice, the second clause's column missing",
                        "business(BUS_FROM = FROM_Z, BUS_THRU = THRU_Z),\n"
                                + "business(BUS_FROM = nope, BUS_THRU = THRU_Z)", "nope"),
                compiles("an infinity date",
                        "business(BUS_FROM = FROM_Z, BUS_THRU = THRU_Z, INFINITY_DATE = %9999-12-31T00:00:00.0000)"),
                refused("an inclusive thru missing",
                        "business(BUS_FROM = FROM_Z, BUS_THRU = nope, THRU_IS_INCLUSIVE = true)", "nope"),
                refused("another table's column", "business(BUS_FROM = OTHER_FROM, BUS_THRU = THRU_Z)",
                        "OTHER_FROM"),
                compiles("one column for both ends", "business(BUS_FROM = FROM_Z, BUS_THRU = FROM_Z)"),
                refused("a column declared in quotes: a clause names a bare identifier, and the declaration keeps "
                        + "its quotes", "business(BUS_FROM = QUOTED_FROM, BUS_THRU = THRU_Z)", "QUOTED_FROM"));
    }

    private static void judge(@com.legend.base.Nullable String missing, String model, String name) {
        if (missing == null) {
            assertDoesNotThrow(() -> Compiler.compileModel(model), name);
            return;
        }
        ModelException e = assertThrows(ModelException.class, () -> Compiler.compileModel(model), name);
        assertEquals(CompileKind.MILESTONING_COLUMN_MISSING, e.kind(), e.getMessage());
        assertEquals(List.of(missing), e.operands(), e.getMessage());
        assertTrue(e.getMessage().contains("Milestone column '" + missing + "' not found on table definition"),
                e.getMessage());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("probes")
    @DisplayName("a table's milestoning")
    void aTablesMilestoning(Probe probe) {
        judge(probe.missing(), table(probe.clauses()), probe.name());
    }

    @Test
    @DisplayName("a table in a schema is held to the same rule")
    void aTableInASchema() {
        assertTrue(MODEL.contains(IN_THE_SCHEMA), "the model has no " + IN_THE_SCHEMA);
        judge("nope", MODEL.replace(IN_THE_SCHEMA, "processing(PROCESSING_IN = nope, PROCESSING_OUT = OUT_Z)"),
                "in a schema");
    }

    @Test
    @DisplayName("a join that reads a milestoning name its table does not declare is refused for the table's "
            + "milestoning: a milestoning name is no column of its own")
    void aMilestoningNameIsNoColumnOfItsOwn() {
        String model = table("business(BUS_FROM = nope, BUS_THRU = THRU_Z)")
                .replace("    Schema S", "    Join J(personTable.nope = other.ID)\n    Schema S");
        judge("nope", model, "a join on the undeclared name");
    }
}
