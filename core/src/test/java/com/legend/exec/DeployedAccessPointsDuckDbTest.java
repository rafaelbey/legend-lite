// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link DeployedAccessPoints} on a DuckDB file: a function is a table macro. A reader is in a schema of its own that
 *  holds a table named as the access points' own. */
class DeployedAccessPointsDuckDbTest extends DeployedAccessPoints {

    private int databases;
    private final java.util.Map<String, Path> paths = new java.util.HashMap<>();

    @Override
    DatabaseType type() {
        return DatabaseType.DuckDB;
    }

    /** {@inheritDoc} A file has no accounts, and nobody to keep its tables from. */
    @Override
    boolean datedClassesReadWhatIsDeployed() {
        return false;
    }

    /** {@inheritDoc} No statement of DuckDB's makes a view of a text that the database works out. */
    @Override
    boolean keepsPlaces() {
        return false;
    }

    @Override
    Db database() throws Exception {
        Path file = dir.resolve("deployed-" + ++databases + ".duckdb");
        String body = "type: DuckDB; specification: DuckDB { path: '" + file.toString().replace('\\', '/') + "'; }; auth: Test;";
        paths.put(body, file);
        return new Db(body, "t", null);
    }

    @Override
    List<String> read(Project p, String zone, String sql) {
        return read(p, java.util.Map.of("TimeZone", "'" + zone + "'", "schema", "'elsewhere'"), sql);
    }

    /** {@code sql}'s rows read by a connection of its own, which has each of {@code set} and a table of its own named as
     *  the access points' is. */
    private List<String> read(Project p, java.util.Map<String, String> set, String sql) {
        Sessions.releaseKeptFiles();
        try (Sessions.Session reader = TestBackends.platformFileSession(paths.get(p.database.body()))) {
            Fixture asked = Fixture.on(reader, DatabaseType.DuckDB);
            opened(p, asked);
            asked.execute("CREATE SCHEMA IF NOT EXISTS elsewhere");
            asked.execute("CREATE TABLE IF NOT EXISTS elsewhere.TRADE (ID BIGINT)");
            set.forEach((name, value) -> asked.execute("SET " + name + " = " + value));
            return asked.texts(sql).stream().map(r -> String.join(",", r)).toList();
        }
    }

    /** What a {@code reader} of {@code p}'s file does before it reads: nothing. */
    void opened(Project p, Fixture reader) {
    }

    @Override
    String named(String name, String value) {
        return name + " := " + value;
    }

    @Override
    String list(String... values) {
        return "[" + String.join(", ", values) + "]";
    }

    @Override
    String emptyList() {
        return "[]";
    }

    @Override
    String unmarked(String name) {
        return "COMMENT ON MACRO TABLE " + name + " IS NULL";
    }

    /** {@inheritDoc} A DuckDB file's reader is whatever program opens it. Its own sort says its direction and where no
     *  value goes, as its settings would otherwise. */
    @Override
    List<String> readAsAStranger(Project p, String zone, List<String> columns, String from) {
        return read(p, strangers(zone), "SELECT " + String.join(", ", columns) + " FROM " + from + " ORDER BY 1 ASC NULLS LAST");
    }

    /** {@inheritDoc} What a DuckDB reader has without asking: its machine's time zone and calendar, and the schema it
     *  works in. */
    @Override
    java.util.Map<String, String> strangers(String zone) {
        java.util.Map<String, String> set = new java.util.LinkedHashMap<>();
        set.put("TimeZone", "'" + zone + "'");
        set.put("Calendar", "'japanese'");
        set.put("schema", "'elsewhere'");
        set.put("search_path", "'elsewhere'");
        return set;
    }

    /** A text read as a date, with a time, a zone or neither, is to every reader what lite's own read has; a function's
     *  argument too. */
    @org.junit.jupiter.api.Test
    void aTextReadAsADateIsOneMomentToEveryReader() throws Exception {
        String read = "->filter(x|$x.DAY->isNotEmpty())->extend(~[T: x|$x.DAY->toOne()->toString()])"
                + "->extend(~[A: x|parseDate($x.T)->toString(), B: x|parseDate($x.T + 'T10:11:12.5')->toString(),"
                + " C: x|parseDate($x.T + 'T10:11:12+05:00')->toString()])";
        Project p = new Project(database(), "dated: LH(|" + FILL + read + "->select(~[ID, A, B, C])), since: LH(t: String[1]|"
                + FILL + "->filter(x|$x.DAY->isNotEmpty())->filter(x|$x.DAY->toOne() >= parseDate($t))->select(~[ID]))");
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        List<String> lites = inOrder(p.query("|#P{" + p.point("dated") + "}#"));
        List<String> since = List.of("5", "6", "8");
        org.junit.jupiter.api.Assertions.assertTrue(lites.getFirst().startsWith("1,2026-12-01 00:00:00,2026-12-01 10:11:12.5,"),
                lites.getFirst());
        org.junit.jupiter.api.Assertions.assertEquals(since, inOrder(p.query("|#P{" + p.point("since") + "('2026-12-03')}#")));
        for (String zone : ZONES) {
            org.junit.jupiter.api.Assertions.assertEquals(lites, inOrder(readAsAStranger(p, zone, List.of("ID", "A", "B", "C"),
                    p.deployed("dated"))), zone);
            org.junit.jupiter.api.Assertions.assertEquals(since, inOrder(readAsAStranger(p, zone, List.of("ID"), called(
                    p.deployed("since"), "'2026-12-03'"))), zone);
        }
        String none = String.valueOf(org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.DataError.class, () ->
                p.read(UTC, "ID", called(p.deployed("since"), "CAST(NULL AS VARCHAR)"))).getMessage());
        org.junit.jupiter.api.Assertions.assertTrue(none.contains("no value is given for t, which takes one"), none);
    }

    /** A sort inside a view's text, a window's, an as-of join's, a percentile's or a page's, is lite's for a reader whose
     *  session sorts the other way and puts no value first. */
    @org.junit.jupiter.api.Test
    void theSortsInsideATextAreLitesWhateverOrderItsReaderHas() throws Exception {
        Project p = new Project(database(), points());
        loadPoints(p, "TS,SYMBOL,DATA\n2026-12-22 09:30:00,AB,\n");
        p.deploy();
        for (String point : shapes().keySet()) {
            org.junit.jupiter.api.Assertions.assertEquals(inOrder(p.query("|#P{" + p.point(point) + "}#")), inOrder(read(p,
                    java.util.Map.of("default_order", "'DESC'", "default_null_order", "'NULLS_FIRST_ON_ASC_LAST_ON_DESC'"),
                    "SELECT ROW_TEXT FROM " + p.deployed(point))), point);
        }
    }

    /** What the text of a view or a macro of {@code p} calls {@code table}, an ingest's. */
    String kept(Project p, String table) {
        return "\"main\".\"" + table + '"';
    }

    /** A macro as an earlier lite made it: its text calls its rows as the statement that asks calls its own. */
    private String made(Project p, String called, String where) {
        return "CREATE OR REPLACE MACRO t__Desk." + called + " AS TABLE SELECT * FROM (SELECT t0.ID AS ID FROM " + kept(p, "FILL") + " AS t0 WHERE"
                + " t0.LAKE_OUT_ID = 999999999 AND " + where + ") AS \"of\" (ID)";
    }

    private static String given(String name, String type) {
        return "CASE WHEN CAST(" + name + " AS " + type + ") IS NULL THEN error(chr(31) || ('no value is given for " + name
                + ", which takes one') || chr(31)) ELSE CAST(" + name + " AS " + type + ") END";
    }

    /** A window's value that a filter gives to a function is refused by name: beside the call it would be worked out over one
     *  row. Given as a column of its own first, it is right. */
    @Test
    void aWindowsValueThatAFilterGivesAFunctionIsRefused() throws Exception {
        Db database = database();
        String section = "###Pure\n";
        Project p = new Project(database, "rows: LH(|" + FILL + "->select(~[ID, DESK])), up_to: LH(most: Integer[1]|" + FILL
                + "->filter(x|$x.ID <= $most)->select(~[ID]))", null, model -> model.replace(section, section + "function "
                        + database.own() + "::upTo(most: Integer[1]): Integer[1] { #P{t::Desk.up_to($most)}#->size() }\n"));
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        // desk A has 1 to 4, B 5 to 8 and C 9: the last of a row's desk is 4, 8 or 9, and so many rows are up to it
        String last = "|#P{t::Desk.rows}#->extend(over(~DESK), ~[LAST: {p,w,r|$r.ID}:y|$y->max()])";
        assertEquals(List.of("5", "6", "7", "8", "9"), inOrder(p.query(last + "->extend(~[N: x|t::upTo($x.LAST->toOne())])"
                + "->filter(x|$x.N > 7)->select(~[ID])")));
        String refused = String.valueOf(org.junit.jupiter.api.Assertions.assertThrows(com.legend.sql.DialectCapability.class, () ->
                p.query(last + "->filter(x|t::upTo($x.LAST->toOne()) > 7)")).getMessage());
        org.junit.jupiter.api.Assertions.assertTrue(refused.contains("t::Desk.up_to") && refused.contains("a column of its own"),
                refused);
    }

    /** A function given values of the row beside it answers for that row, by what an earlier lite deployed too: nobody has to
     *  deploy again to be told right. */
    @Test
    void aMacroOfAnEarlierLiteIsGivenTheValuesOfTheRowBesideIt() throws Exception {
        Db database = database();
        String section = "###Pure\n";
        String of = "function " + database.own();
        Project p = new Project(database, "rows: LH(|" + FILL + "->select(~[ID, DESK])), up_to: LH(most: Integer[1]|" + FILL
                + "->filter(x|$x.ID <= $most)->select(~[ID])), of: LH({desk: String[1], least: Integer[1]|" + FILL
                + "->filter(x|($x.DESK == $desk) && ($x.ID >= $least))->select(~[ID])})", null, model -> model.replace(section, section + of
                        + "::upTo(most: Integer[1]): Integer[1] { #P{t::Desk.up_to($most)}#->size() }\n" + of
                        + "::of(desk: String[1], least: Integer[1]): Integer[1] { #P{t::Desk.of($desk, $least)}#->size() }\n"));
        p.load("Fills", "FILL", FILLS);
        p.deploy();
        // desk A has 1 to 4, B 5 to 8 and C 9
        List<String> left = List.of("1,4", "2,3", "3,2", "4,1", "5,4", "6,3", "7,2", "8,1", "9,1");
        String each = "#P{t::Desk.rows}#";
        List<String> same = java.util.stream.IntStream.rangeClosed(1, 9).mapToObj(n -> n + "," + n).toList();
        List<String> ones = java.util.stream.IntStream.rangeClosed(1, 9).mapToObj(n -> n + ",1").toList();
        List<String> all = java.util.stream.IntStream.rangeClosed(1, 9).mapToObj(n -> n + ",9").toList();
        Map<String, List<String>> asked = new java.util.LinkedHashMap<>();
        asked.put("t::upTo($x.ID->toOne())", same);
        asked.put("t::of($x.DESK->toOne(), $x.ID->toOne())", left);
        asked.put("t::upTo(t::of($x.DESK->toOne(), $x.ID->toOne()))", left);
        asked.put("t::of($x.DESK->toOne(), t::upTo($x.ID->toOne()))", left);
        // DuckDB writes no macro into its own argument
        asked.put("t::upTo(t::upTo($x.ID->toOne()))", same);
        asked.put("t::upTo(t::of($x.DESK->toOne(), t::upTo(t::upTo($x.ID->toOne()))))", left);
        // a query whose own columns no name stands before
        asked.put("t::upTo(" + each + "->select(~[ID])->sort()->size())", all);
        asked.put("t::upTo(" + each + "->filter(y|$y.ID <= $x.ID)->pivot(~DESK, ['A', 'B'], ~c: y|$y.ID : z|$z->sum())->size())", ones);
        for (boolean earlier : new boolean[] {false, true}) {
            if (earlier) {
                p.change(made(p, "up_to(most)", "t0.ID <= " + given("most", "BIGINT")), made(p, "of(desk, least)", "t0.DESK = " + given("desk",
                        "VARCHAR") + " AND t0.ID >= " + given("least", "BIGINT")));
                // by the names those texts hold, as a statement that did not set its own apart would ask
                assertEquals(java.util.Collections.nCopies(9, "9"), p.read(UTC, "(SELECT COUNT(*) FROM t__Desk.up_to(t0.ID))", "t__Desk.rows AS t0"));
            }
            assertEquals(List.of("3"), p.query("|t::upTo(t::upTo(3))"));
            assertEquals(List.of("8", "9"), inOrder(p.query("|#P{t::Desk.rows}#->filter(x|t::upTo(t::upTo($x.ID->toOne())) > 7)->select(~[ID])")));
            for (Map.Entry<String, List<String>> one : asked.entrySet()) {
                assertEquals(one.getValue(), inOrder(p.query("|#P{t::Desk.rows}#->extend(~[N: x|" + one.getKey()
                        + "])->select(~[ID, N])")), one.getKey() + (earlier ? " of an earlier lite's" : ""));
                assertEquals(one.getValue(), inOrder(p.query("|let rows = #P{t::Desk.rows}#->filter(x|$x.ID > 0)->limit(100);"
                        + " $rows->join($rows->select(~[ID])->rename(~ID, ~K), JoinKind.INNER, {x, k|$x.ID == $k.K})->extend(~[N: x|"
                        + one.getKey() + "])->select(~[ID, N]);")), one.getKey() + " of a named query's rows");
            }
        }
    }
}
