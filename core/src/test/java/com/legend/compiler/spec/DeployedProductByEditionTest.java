// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.error.NotImplementedException;
import com.legend.error.TypeInferenceException;
import com.legend.planner.AccessPointPlanner;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What is wrong with a data product itself is an error at compile once a deployment deploys it, in lite's edition; a model
 * of another edition compiles, and its deploy refuses the same in the same words. A query may still have what a product may
 * not.
 */
class DeployedProductByEditionTest {

    private static final String ROWS = "#I{t::Trades.TRADE}#->latest()";
    private static final String PIVOT = ROWS + "->select(~[ID, VENUE, QTY])->pivot(~VENUE, %s~Q: x|$x.QTY : y|$y->sum())";
    private static final String TWO = ROWS + "->select(~[ID])->extend(~[id: t|$t.ID])";

    private static final String OPEN = "the access point t::Desk.p has columns that only its rows can name, and the deployment"
            + " t::On deploys it: write the values of its pivot";
    private static final String ONE_NAME = "the access point t::Desk.p has two columns that are one name to a database, ID and"
            + " id, and the deployment t::On deploys it: give one of them another name";

    /** The model whose access point is {@code point} over a function {@code t::wide} of {@code body}; deployed by t::On where
     *  {@code deployed}. */
    private static String model(String point, String body, boolean deployed) {
        return """
                ###Lakehouse
                Ingest t::Trades Snapshot<CSV> writeMode=BatchMilestoned
                [ TRADE( ID: BigInt[1], VENUE: Varchar(8), QTY: Double ) pk=[ ID ]; ]
                Deployment t::On { deploys: [ t::Trades%s ]; history: t::History keep [ appended: all, milestoned: versions ]; }
                ###DataProduct
                DataProduct t::Desk { title: 'Desk' accessPoints: [ tables ('Its tables') [ p: LH(|%s) ] ] }
                ###Pure
                function t::wide(): meta::pure::metamodel::relation::Relation<Any>[1] { %s }
                ###Relational
                Database t::DB ( )
                ###Connection
                RelationalDatabaseConnection t::History { store: t::DB; type: DuckDB; specification: DuckDB { path: '/tmp/x.duckdb'; };
                  auth: Test; }
                """.formatted(deployed ? ", t::Desk" : "", point, body);
    }

    private static List<String> errors(String model, Edition edition) {
        return Compiler.compileFailures(model, edition).stream().map(e -> String.valueOf(e.getMessage())).toList();
    }

    /** {@code model}, of an access point that no database can keep: refused by a compile in lite's edition alone, and by a
     *  deploy. */
    private static void refused(String model, String words) {
        for (Edition edition : Edition.values()) {
            List<String> found = errors(model, edition);
            assertEquals(edition == Edition.LITE ? 1 : 0, found.size(), edition + ": " + found);
            assertTrue(edition != Edition.LITE || found.getFirst().contains(words), found.toString());
        }
        String said = String.valueOf(assertThrows(TypeInferenceException.class, () -> AccessPointPlanner.deploy(
                Compiler.compileModel(model), "t::On")).getMessage());
        assertTrue(said.contains(words), said);
    }

    @Test
    void whatNoDatabaseCanKeepIsAnErrorOnceItIsDeployed() {
        String open = PIVOT.formatted("");
        assertAll(() -> refused(model(open, ROWS, true), OPEN), () -> refused(model(TWO, ROWS, true), ONE_NAME),
                // through a function that says nothing of its columns
                () -> refused(model("t::wide()", open, true), OPEN), () -> refused(model("t::wide()", TWO, true), ONE_NAME));
    }

    /** No more than that is refused: not where no deployment deploys it, nor a pivot of written values, nor a function whose
     *  columns are its own to say. */
    @Test
    void whatADatabaseCanKeepCompiles() {
        String open = PIVOT.formatted("");
        for (String model : List.of(model(open, ROWS, false), model(TWO, ROWS, false), model(PIVOT.formatted("['XLON', 'XPAR'], "),
                ROWS, true), model("t::wide()", ROWS, true))) {
            for (Edition edition : Edition.values()) {
                assertEquals(List.of(), errors(model, edition), edition + ": " + model);
            }
        }
        assertTrue(Compiler.query(Compiler.compileModel(model(ROWS, ROWS, true)), "|" + open).plan("t::On").sql().contains(
                "SELECT"));
    }

    /** One whose function says nothing of its columns is read by those it is deployed with. */
    @Test
    void whatAFunctionLeavesUnsaidIsReadAsItIsDeployed() {
        String model = model("t::wide()", ROWS + "->select(~[ID, VENUE])", true);
        for (String type : List.of("type: DuckDB; specification: DuckDB { path: '/tmp/x.duckdb'; }",
                "type: Postgres; specification: Static { name: 'd'; host: 'h'; port: 1; }",
                "type: Snowflake; specification: Snowflake { name: 'D'; account: 'a'; warehouse: 'w'; region: 'r'; }")) {
            String on = model.replaceFirst("(?s)type: DuckDB;.*?};", type + ";");
            String sql = String.valueOf(Compiler.query(Compiler.compileModel(on), "|#P{t::Desk.p}#").plan("t::On").sql())
                    .replace("\"", "").replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
            assertEquals("select t0.id as id, t0.venue as venue from t__desk.p as t0", sql, type);
        }
    }

    /** What lite does not tell yet of a product is no error of its model's: its deploy says it, and what to write. */
    @Test
    void whatLiteDoesNotTellIsTheDeploysToSay() {
        for (String more : List.of("->limit(10)", "->filter(r|true)", "->concatenate(t::wide())")) {
            String model = model("t::wide()" + more, ROWS + "->select(~[ID, VENUE, QTY])", true);
            assertEquals(List.of(), errors(model, Edition.LITE), more);
            String said = String.valueOf(assertThrows(NotImplementedException.class, () -> AccessPointPlanner.deploy(
                    Compiler.compileModel(model), "t::On"), more).getMessage());
            assertTrue(said.contains("the access point t::Desk.p is not deployed on DuckDB: it does more with the rows of a function"
                    + " that says of them only Relation<Any>, and lite does not tell their columns there so far. Have that function"
                    + " say them, as in Relation<(ID: Integer[1])>[1]"), said);
            AccessPointPlanner.deploy(Compiler.compileModel(model.replace("Relation<Any>", "Relation<(ID: Integer[1], VENUE:"
                    + " String[0..1], QTY: Float[0..1])>")), "t::On");
        }
    }

    /** One that answers no table is refused whether it is deployed or not, since no query could read it. */
    @Test
    void whatAnswersNoTableIsRefused() {
        refused(model("1 + 1", ROWS, true), "in the access point 't::Desk.p': its function returns Integer, not a relation");
        assertEquals(1, errors(model("1 + 1", ROWS, false), Edition.LITE).size());
    }
}
