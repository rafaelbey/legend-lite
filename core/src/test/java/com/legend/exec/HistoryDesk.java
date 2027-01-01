// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.json.Json;
import com.legend.result.Output;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A desk's whole pipeline on the history target {@link HistoryLoads} runs on: feeds, views over views, a barrier, tables of
 *  business dates and classes together, each answer held to SQL written by hand over the same tables, or to the same rule
 *  worked out in Java. */
abstract class HistoryDesk {

    private static final String OPEN = "lake_out_id = 999999999";
    private static final String DATED = " writeMode=BatchMilestonedBusinessTemporal";

    private final HistoryLoads on;
    /** How many random deliveries follow a case's written ones: none where each is a wait for a database far away. */
    private final int more;

    HistoryDesk(HistoryLoads on, int more) {
        this.on = on;
        this.more = more;
    }

    // ---- the pipeline

    private static HistoryLoads.Declared changes(String name, String datasets) {
        return new HistoryLoads.Declared(name, "Delta<" + HistoryLoads.HEADED + "> deleteIndicator=DeleteIndicator(deleteField="
                + "'GONE', deleteValues=['Y']) writeMode=BatchMilestoned", datasets);
    }

    private static HistoryLoads.Declared files(String name, String datasets) {
        return new HistoryLoads.Declared(name, "Snapshot<" + HistoryLoads.HEADED + "> writeMode=BatchMilestoned", datasets);
    }

    private static HistoryLoads.Declared views(String name, String views) {
        return new HistoryLoads.Declared(name, "autoTrigger=true", views);
    }

    /** Trades as they change; whole files of what a symbol and a currency are, of who sits where, and of a day's prices; and
     *  four ingests of views, each over what the one before it made. */
    private static final List<HistoryLoads.Declared> PIPELINE = List.of(
            changes("t::Trades", """
                    [ TRADE( ID: Varchar(8)[1], TRADER: Varchar(8)[1], SYMBOL: Varchar(8)[1], DAY: StrictDate[1], QTY: BigInt[1],
                             PX: Decimal(12,2)[1] ) pk=[ ID ]; ]"""),
            files("t::Ref", """
                    [ REF( SYMBOL: Varchar(8)[1], CCY: Varchar(3)[1], SECTOR: Varchar(8) ) pk=[ SYMBOL ];
                      FX( CCY: Varchar(3)[1], RATE: Decimal(8,2)[1] ) pk=[ CCY ]; ]"""),
            files("t::Org", "[ ORG( TRADER: Varchar(8)[1], DESK: Varchar(8)[1] ) pk=[ TRADER ]; ]"),
            files("t::Prices", """
                    [ PRICE( DAY: StrictDate[1], SYMBOL: Varchar(8)[1], CLOSE: Decimal(12,2)[1] ) pk=[ DAY, SYMBOL ]
                      ingestPartitionColumns=[ DAY ]; ]"""),
            views("t::Enriched", """
                    [ ENRICHED( |#I{t::Trades.TRADE}#->latest()->select(~[ID, TRADER, SYMBOL, DAY, QTY, PX])
                        ->join(#I{t::Ref.REF}#->latest()->select(~[SYMBOL, CCY, SECTOR])->rename(~SYMBOL, ~R_SYMBOL),
                               JoinKind.LEFT, {t, r|$t.SYMBOL == $r.R_SYMBOL})
                        ->join(#I{t::Ref.FX}#->latest()->select(~[CCY, RATE])->rename(~CCY, ~F_CCY),
                               JoinKind.LEFT, {t, f|$t.CCY == $f.F_CCY})
                        ->extend(~[USD: r|($r.QTY * $r.PX) * if($r.RATE->isEmpty(), |1D, |$r.RATE->toOne()),
                                   SECT: r|if($r.SECTOR->isEmpty(), |'NONE', |$r.SECTOR->toOne())])
                        ->select(~[ID, TRADER, SYMBOL, DAY, QTY, SECT, USD]) ) pk=[ ID ] writeMode=BatchMilestoned; ]"""),
            views("t::Desks", """
                    [ BY_DESK( |#I{t::Enriched.ENRICHED}#->latest()
                        ->join(#I{t::Org.ORG}#->latest()->select(~[TRADER, DESK])->rename(~TRADER, ~O_TRADER), JoinKind.INNER,
                               {e, o|$e.TRADER == $o.O_TRADER})
                        ->groupBy(~[DESK, SECT], ~[TRADES: r|$r.ID : y|$y->count(), USD: r|$r.USD : y|$y->sum(),
                                                   BIGGEST: r|$r.USD : y|$y->max()])
                      ) pk=[ DESK, SECT ] writeMode=BatchMilestoned;
                      RUNNING( |#I{t::Enriched.ENRICHED}#->latest()
                        ->extend(over(~TRADER, [~DAY->ascending(), ~ID->ascending()]), ~SO_FAR:{p,w,r|$r.USD}:y|$y->sum())
                        ->extend(over(~TRADER, [~USD->descending(), ~ID->ascending()]), ~PLACE:{p,w,r|$p->rowNumber($r)})
                        ->select(~[ID, TRADER, SO_FAR, PLACE]) ) pk=[ ID ] writeMode=BatchMilestoned;
                      TOP( |#I{t::Enriched.ENRICHED}#->latest()
                        ->join(#I{t::Org.ORG}#->latest()->select(~[TRADER, DESK])->rename(~TRADER, ~O_TRADER), JoinKind.INNER,
                               {e, o|$e.TRADER == $o.O_TRADER})
                        ->groupBy(~[DESK, SYMBOL], ~[USD: r|$r.USD : y|$y->sum()])
                        ->extend(over(~DESK, [~USD->descending(), ~SYMBOL->ascending()]), ~N:{p,w,r|$p->rowNumber($r)})
                        ->filter(r|$r.N <= 3) ) pk=[ DESK, SYMBOL ] writeMode=BatchMilestoned; ]"""),
            views("t::Marked", """
                    [ MARKED( |#I{t::Enriched.ENRICHED}#->latest()->select(~[DAY, SYMBOL, QTY])
                        ->join(#I{t::Prices.PRICE}#->latest()->select(~[DAY, SYMBOL, CLOSE])->rename(~DAY, ~P_DAY)
                                 ->rename(~SYMBOL, ~P_SYMBOL),
                               JoinKind.INNER, {e, p|$e.DAY == $p.P_DAY && $e.SYMBOL == $p.P_SYMBOL})
                        ->extend(~[MV: r|$r.QTY * $r.CLOSE])->groupBy(~[DAY, SYMBOL], ~[MV: r|$r.MV : y|$y->sum()])
                      ) pk=[ DAY, SYMBOL ] writeMode=BatchMilestoned; ]"""),
            views("t::Board", """
                    [ BOARD( |#I{t::Desks.BY_DESK}#->latest()
                        ->groupBy(~[DESK], ~[USD: r|$r.USD : y|$y->sum(), TRADES: r|$r.TRADES : y|$y->sum()])
                        ->join(#I{t::Desks.TOP}#->latest()->groupBy(~[DESK], ~[TOP_USD: r|$r.USD : y|$y->sum()])
                                 ->rename(~DESK, ~T_DESK), JoinKind.LEFT, {a, b|$a.DESK == $b.T_DESK})
                        ->select(~[DESK, USD, TRADES, TOP_USD]) ) pk=[ DESK ] writeMode=BatchMilestoned; ]"""));

    private static final String ENRICHED = """
            SELECT t.id, t.trader, t.symbol, t.day, t.qty, COALESCE(r.sector, 'NONE') AS sect,
                   t.qty * t.px * COALESCE(f.rate, 1) AS usd
            FROM trade t LEFT JOIN ref r ON r.symbol = t.symbol AND r.lake_out_id = 999999999
                         LEFT JOIN fx f ON f.ccy = r.ccy AND f.lake_out_id = 999999999
            WHERE t.lake_out_id = 999999999""";
    private static final String OF_A_DESK = "SELECT e.*, o.desk FROM (" + ENRICHED + ") e JOIN org o ON o.trader = e.trader AND"
            + " o." + OPEN;
    private static final String TOP = "SELECT desk, symbol, usd, n FROM (SELECT desk, symbol, usd, ROW_NUMBER() OVER (PARTITION"
            + " BY desk ORDER BY usd DESC, symbol) AS n FROM (SELECT desk, symbol, SUM(usd) AS usd FROM (" + OF_A_DESK
            + ") d GROUP BY desk, symbol) s) x WHERE n <= 3";

    /** Each view: its columns, and its rows by hand from the feeds' own tables. */
    private static final Map<String, List<String>> BY_HAND = Map.of(
            "enriched", List.of("id, trader, symbol, day, qty, sect, usd", ENRICHED),
            "by_desk", List.of("desk, sect, trades, usd, biggest", "SELECT desk, sect, COUNT(*), SUM(usd), MAX(usd) FROM ("
                    + OF_A_DESK + ") d GROUP BY desk, sect"),
            "running", List.of("id, trader, so_far, place", "SELECT id, trader, SUM(usd) OVER (PARTITION BY trader ORDER BY day,"
                    + " id), ROW_NUMBER() OVER (PARTITION BY trader ORDER BY usd DESC, id) FROM (" + ENRICHED + ") e"),
            "top", List.of("desk, symbol, usd, n", TOP),
            "marked", List.of("day, symbol, mv", "SELECT t.day, t.symbol, SUM(t.qty * p.close) FROM trade t JOIN price p ON p.day"
                    + " = t.day AND p.symbol = t.symbol AND p." + OPEN + " WHERE t." + OPEN + " GROUP BY t.day, t.symbol"),
            "board", List.of("desk, usd, trades, top_usd", "SELECT a.desk, a.usd, a.trades, b.usd FROM (SELECT desk, SUM(usd) AS"
                    + " usd, COUNT(*) AS trades FROM (" + OF_A_DESK + ") d GROUP BY desk) a LEFT JOIN (SELECT desk, SUM(usd) AS"
                    + " usd FROM (" + TOP + ") t GROUP BY desk) b ON b.desk = a.desk"));

    /** Whichever feed a delivery is of, after it every view that follows, over however many others, holds what SQL by hand
     *  answers from the feeds' tables; and each batch of each view is still there to read as it was. */
    @Test
    void everyViewHoldsWhatSqlByHandAnswers() throws Exception {
        HistoryLoads.Project p = on.new Project(on.database(), PIPELINE, "");
        Random random = new Random(1);
        Map<String, TreeMap<String, List<String>>> kept = new TreeMap<>();
        feedAll(p, random);
        String fed = "t::Trades";
        for (int step = 0; step <= 3 + more; step++) {
            if (step > 0) {
                fed = List.of("t::Ref", "t::Trades", "t::Org", "t::Prices", "t::Trades").get(step % 5);
                switch (fed) {
                    case "t::Ref" -> p.loadOf(fed, "REF", symbols(random), "FX", rates(random));
                    case "t::Org" -> p.loadOf(fed, "ORG", desks(random));
                    case "t::Prices" -> p.loadOf(fed, "PRICE", prices(random, 1 + random.nextInt(5)));
                    default -> p.loadOf(fed, "TRADE", trades(random, 90, 7, 5));
                }
            }
            List<String> said = HistoryViews.followed(p, fed);
            Map<String, String> batches = new HashMap<>();
            for (String line : p.rows("SELECT table_name, MAX(table_batch_id) FROM batch_metadata GROUP BY table_name")) {
                batches.put(line.substring(0, line.lastIndexOf(',')), line.substring(line.lastIndexOf(',') + 1));
            }
            for (var view : BY_HAND.entrySet()) {
                List<String> now = p.rows("SELECT " + view.getValue().getFirst() + " FROM " + view.getKey() + " WHERE " + OPEN);
                same(p.rows(view.getValue().getLast()), now, view.getKey() + " after delivery " + step + " of " + fed + ", "
                        + said);
                kept.computeIfAbsent(view.getKey(), v -> new TreeMap<>()).put(batches.get(on.cell(p.recorded(view.getKey()))),
                        now);
            }
        }
        for (var view : kept.entrySet()) {
            for (var batch : view.getValue().entrySet()) {
                same(batch.getValue(), p.rows("SELECT " + BY_HAND.get(view.getKey()).getFirst() + " FROM " + view.getKey()
                        + " WHERE lake_in_id <= " + batch.getKey() + " AND lake_out_id >= " + batch.getKey()), view.getKey()
                                + " as of its batch " + batch.getKey());
            }
        }
    }

    private static void feedAll(HistoryLoads.Project p, Random random) throws Exception {
        p.loadOf("t::Trades", "TRADE", trades(random, 60, 1, 0));
        p.loadOf("t::Ref", "REF", symbols(random), "FX", rates(random));
        p.loadOf("t::Org", "ORG", desks(random));
        p.loadOf("t::Prices", "PRICE", prices(random, 1, 2, 3, 4));
    }

    /** One in {@code said} of the trades up to {@code all}, and one in {@code gone} of those a delete; none where it is 0. */
    private static String trades(Random random, int all, int said, int gone) {
        StringBuilder rows = new StringBuilder("ID,TRADER,SYMBOL,DAY,QTY,PX,GONE\n");
        for (int id = 0; id < all; id++) {
            if (random.nextInt(said) == 0) {
                rows.append("t").append(id).append(",tr").append(random.nextInt(6)).append(",s").append(random.nextInt(9))
                        .append(",2026-12-0").append(1 + random.nextInt(5)).append(",").append(1 + random.nextInt(500))
                        .append(",").append(cents(random)).append(gone > 0 && random.nextInt(gone) == 0 ? ",Y\n" : ",N\n");
            }
        }
        return rows.toString();
    }

    /** What each symbol is: one in eight unknown, and one in six of those known of no sector. */
    private static String symbols(Random random) {
        StringBuilder rows = new StringBuilder("SYMBOL,CCY,SECTOR\ns99,USD,TECH\n");
        for (int s = 0; s < 9; s++) {
            if (random.nextInt(8) > 0) {
                rows.append("s").append(s).append(",").append(List.of("USD", "EUR", "GBP").get(random.nextInt(3))).append(",")
                        .append(random.nextInt(6) == 0 ? "" : List.of("TECH", "BANK", "OIL").get(random.nextInt(3))).append("\n");
            }
        }
        return rows.toString();
    }

    private static String rates(Random random) {
        return "CCY,RATE\nUSD,1.00\nEUR,1." + (10 + random.nextInt(20)) + "\n" + (random.nextInt(4) == 0 ? "" : "GBP,1."
                + (20 + random.nextInt(30)) + "\n");
    }

    private static String desks(Random random) {
        StringBuilder rows = new StringBuilder("TRADER,DESK\n");
        for (int t = 0; t < 6; t++) {
            if (t == 0 || random.nextInt(7) > 0) {
                rows.append("tr").append(t).append(",").append(List.of("FX", "RATES", "EQ").get(random.nextInt(3))).append("\n");
            }
        }
        return rows.toString();
    }

    private static String prices(Random random, int... days) {
        StringBuilder rows = new StringBuilder("DAY,SYMBOL,CLOSE\n");
        for (int day : days) {
            for (int s = 0; s < 9; s++) {
                if (random.nextInt(6) > 0) {
                    rows.append("2026-12-0").append(day).append(",s").append(s).append(",").append(cents(random)).append("\n");
                }
            }
        }
        return rows.toString();
    }

    private static String cents(Random random) {
        return random.nextInt(200) + "." + (10 + random.nextInt(89));
    }

    // ---- a barrier of many rules, and one behind it

    /** What a delivery says of itself. */
    private record Said(String feed, int day, String region, @com.legend.base.Nullable Boolean last,
            @com.legend.base.Nullable Integer rows) {

        String document() {
            return "{\"businessDate\": \"" + LocalDate.of(2026, 12, day) + "\", \"region\": \"" + region + "\""
                    + (last == null ? "" : ", \"final\": " + last) + (rows == null ? "" : ", \"rows\": " + rows) + "}";
        }
    }

    private static final String INFO = "###Pure\nClass t::Info { businessDate: StrictDate[1]; region: String[1];"
            + " final: Boolean[0..1]; rows: Integer[0..1]; }\n";
    private static final String NEWEST = "$latest->extend(~[DAY: r|$r.batch_attributes->to(@t::Info).businessDate,"
            + " REGION: r|$r.batch_attributes->to(@t::Info).region, FINAL: r|$r.batch_attributes->to(@t::Info).final,"
            + " ROWS: r|$r.batch_attributes->to(@t::Info).rows])";

    /** Trades and positions both new, final and of one day; and prices of that day or a later one, or a fallback that is new and
     *  has a hundred rows; and nothing held back by its region. {@link #holds} is the same rule. */
    private static final String RULE = """
            {latest | [N]->filter(r|$r.ingest_path->in(['t::Trades', 't::Positions']) && $r.is_new && ($r.FINAL == true))
                     ->size() == 2
              && ([N]->filter(r|$r.ingest_path->in(['t::Trades', 't::Positions']))->distinct(~[DAY])->size() == 1)
              && (([N]->filter(r|$r.ingest_path == 't::Prices')->join([N]->filter(r|$r.ingest_path == 't::Trades')->select(~[DAY])
                     ->rename(~DAY, ~T_DAY), JoinKind.INNER, {p, t|$p.DAY >= $t.T_DAY})->size() == 1)
                || ([N]->filter(r|($r.ingest_path == 't::Fallback') && $r.is_new && ($r.ROWS >= 100))->size() == 1))
              && !([N]->filter(r|$r.REGION == 'HOLD')->size() > 0)}""".replace("[N]", NEWEST);

    private static boolean holds(Map<String, Said> newest, TreeSet<String> isNew) {
        Said trades = newest.get("Trades");
        Said positions = newest.get("Positions");
        Said prices = newest.get("Prices");
        Said fallback = newest.get("Fallback");
        return isNew.contains("Trades") && Boolean.TRUE.equals(trades.last()) && isNew.contains("Positions")
                && Boolean.TRUE.equals(positions.last()) && trades.day() == positions.day()
                && (prices != null && prices.day() >= trades.day()
                        || isNew.contains("Fallback") && fallback.rows() != null && fallback.rows() >= 100)
                && newest.values().stream().noneMatch(s -> s.region().equals("HOLD"));
    }

    /** A barrier of and, or and not over what four feeds say of their newest batches holds its views back for each reason it
     *  has, and lets them land by each of its two ways; and one behind it waits for them and for a feed of its own. */
    @Test
    void aBarrierOfManyRulesHoldsBackOrLetsLand() throws Exception {
        List<String> feeds = List.of("Trades", "Positions", "Prices", "Fallback");
        List<HistoryLoads.Declared> all = new ArrayList<>();
        for (String feed : feeds) {
            all.add(new HistoryLoads.Declared("t::" + feed, "Snapshot<" + HistoryLoads.HEADED + "> writeMode=BatchMilestoned"
                    + " batchAttributesType=t::Info", "datasetGroup=" + feed.toLowerCase(java.util.Locale.ROOT)
                            + " [ T( ID: Varchar(4)[1], N: BigInt ) pk=[ ID ]; ]"));
        }
        all.add(new HistoryLoads.Declared("t::Views", "autoTrigger=true barrier=" + RULE, HistoryViews.waiting("A",
                feeds.toArray(String[]::new))));
        all.add(new HistoryLoads.Declared("t::Report",
                "autoTrigger=true barrier={latest|$latest->filter(r|!$r.is_new)->size() == 0}",
                "[ R( |#I{t::Views.A}#->latest()->select(~[ID, N])->concatenate(#I{t::Fallback.T}#->latest()->extend(~K: r|'x'"
                        + " + $r.ID->toOne())->select(~[K, N])->rename(~K, ~ID)) ) pk=[ ID ] writeMode=BatchMilestoned; ]"));
        List<Said> deliveries = new ArrayList<>(List.of(
                new Said("Trades", 21, "EU", true, null), // no positions yet
                new Said("Positions", 21, "US", true, null), // no prices, and no fallback
                new Said("Prices", 20, "EU", null, null), // of the day before
                new Said("Prices", 21, "EU", null, null), // LANDS, by its prices
                new Said("Trades", 22, "EU", true, null), // positions not new
                new Said("Positions", 22, "EU", false, null), // not final
                new Said("Positions", 22, "EU", true, null), // the prices are of the day before
                new Said("Fallback", 22, "EU", null, 99), // too few rows; the report has the views and a fallback
                new Said("Fallback", 22, "HOLD", null, 100), // held back by its region
                new Said("Fallback", 22, "EU", null, 100))); // LANDS, by its fallback, and the report after it
        int written = deliveries.size();
        Random random = new Random(1);
        for (int i = 0; i < 3 * more; i++) {
            deliveries.add(new Said(feeds.get(random.nextInt(4)), random.nextInt(4) == 0 ? 22 : 21,
                    random.nextInt(30) == 0 ? "HOLD" : "EU", random.nextInt(9) == 0 ? null : random.nextInt(9) > 0,
                    random.nextInt(5) == 0 ? null : random.nextInt(200)));
        }
        HistoryLoads.Project p = on.new Project(on.database(), all, INFO);
        Map<String, Said> newest = new HashMap<>();
        TreeSet<String> isNew = new TreeSet<>();
        TreeSet<String> newToTheReport = new TreeSet<>();
        List<Integer> landed = new ArrayList<>();
        List<Integer> reported = new ArrayList<>();
        for (int i = 1; i <= deliveries.size(); i++) {
            Said said = deliveries.get(i - 1);
            p.saying("t::" + said.feed(), said.document(), "delivery-" + i, "ID,N\n" + said.feed().substring(0, 2) + "," + i
                    + "\n");
            newest.put(said.feed(), said);
            isNew.add(said.feed());
            if (said.feed().equals("Fallback")) {
                newToTheReport.add("Fallback");
            }
            boolean lands = holds(newest, isNew);
            List<String> answered = HistoryViews.followed(p, "t::" + said.feed());
            String why = "delivery " + i + ", " + said + ", said " + answered;
            assertEquals(lands, answered.stream().anyMatch(l -> l.startsWith("t::Views: A,")), why);
            if (lands) {
                landed.add(i);
                isNew.clear();
                newToTheReport.add("Views");
            } else {
                assertEquals(4, answered.stream().filter(l -> l.startsWith("t::Views: t::")).count(), "each feed waited for, "
                        + why);
            }
            boolean reports = newToTheReport.size() == 2;
            assertEquals(reports, answered.stream().anyMatch(l -> l.startsWith("t::Report: R,") && l.contains(",false,")), why);
            if (reports) {
                reported.add(i);
                newToTheReport.clear();
            }
        }
        assertEquals(List.of(4, 10), landed.stream().filter(i -> i <= written).toList());
        assertEquals(List.of(8, 10), reported.stream().filter(i -> i <= written).toList());
    }

    // ---- two tables of business dates joined in a view that keeps them

    /** Positions valued at each day's price, both told as they change and in no order of days: the view of their join says of
     *  every day what the two said of it. */
    @Test
    void aJoinOfTwoTimelinesSaysOfEveryDayWhatTheTwoSay() throws Exception {
        String news = "Delta<" + HistoryLoads.HEADED + "> businessTemporalField=AS_OF deleteIndicator=DeleteIndicator("
                + "deleteField='GONE', deleteValues=['Y'])" + DATED;
        HistoryLoads.Project p = on.new Project(on.database(), List.of(
                new HistoryLoads.Declared("t::Positions", news, "[ POSITION( ID: Varchar(8)[1], AS_OF: StrictDate[1],"
                        + " SYMBOL: Varchar(4), QTY: BigInt ) pk=[ ID ]; ]"),
                new HistoryLoads.Declared("t::Prices", news, "[ PRICE( SYMBOL: Varchar(4)[1], AS_OF: StrictDate[1], PX: BigInt )"
                        + " pk=[ SYMBOL ]; ]"),
                new HistoryLoads.Declared("t::Valued", "autoTrigger=true" + DATED, """
                        [ VALUED( |#I{t::Positions.POSITION}#->latest()
                            ->project(~[ID: x|$x.ID, SYMBOL: x|$x.SYMBOL, QTY: x|$x.QTY, FROM: x|$x.LAKE_FROM,
                                        THRU: x|$x.LAKE_THRU])
                            ->join(#I{t::Prices.PRICE}#->latest()
                                     ->project(~[P_SYMBOL: x|$x.SYMBOL, PX: x|$x.PX, P_FROM: x|$x.LAKE_FROM,
                                                 P_THRU: x|$x.LAKE_THRU]),
                                   JoinKind.INNER, {a, b|($a.SYMBOL == $b.P_SYMBOL) && ($a.FROM < $b.P_THRU)
                                                         && ($b.P_FROM < $a.THRU)})
                            ->extend(~[SINCE: r|if($r.FROM > $r.P_FROM, |$r.FROM, |$r.P_FROM),
                                       UNTIL: r|if($r.THRU < $r.P_THRU, |$r.THRU, |$r.P_THRU),
                                       MV: r|$r.QTY->toOne() * $r.PX->toOne()])
                            ->select(~[ID, SINCE, UNTIL, SYMBOL, MV]) ) pk=[ ID ]
                          temporalPassThrough=TemporalPassThrough(lakeFrom='SINCE', lakeThru='UNTIL')""" + DATED + "; ]")), "");
        Random random = new Random(1);
        Map<String, TreeMap<Integer, String>> positions = new TreeMap<>();
        Map<String, TreeMap<Integer, String>> prices = new TreeMap<>();
        for (int step = 0; step < 4 + more; step++) {
            boolean ofPositions = step % 2 == 0;
            StringBuilder file = new StringBuilder(ofPositions ? "ID,AS_OF,SYMBOL,QTY,GONE\n" : "SYMBOL,AS_OF,PX,GONE\n");
            TreeSet<String> said = new TreeSet<>();
            for (int i = 0; i < 5; i++) {
                String key = ofPositions ? "p" + random.nextInt(6) : "s" + random.nextInt(3);
                int day = 1 + random.nextInt(12);
                if (said.add(key + "@" + day)) {
                    boolean gone = random.nextInt(6) == 0;
                    String value = (ofPositions ? "s" + random.nextInt(3) + "," : "") + (1 + random.nextInt(9));
                    file.append(key).append(",").append(LocalDate.of(2026, 12, day)).append(",").append(value)
                            .append(gone ? ",Y\n" : ",N\n");
                    // what is said of a key on a day holds until the next day something is said of it
                    (ofPositions ? positions : prices).computeIfAbsent(key, k -> new TreeMap<>()).put(day, gone ? "" : value);
                }
            }
            p.loadOf(ofPositions ? "t::Positions" : "t::Prices", ofPositions ? "POSITION" : "PRICE", file.toString());
            if (step == 0) {
                continue;
            }
            HistoryViews.followed(p, ofPositions ? "t::Positions" : "t::Prices");
            for (int day = 1; day <= 13; day++) {
                List<String> expected = new ArrayList<>();
                for (var position : positions.entrySet()) {
                    String held = on(position.getValue(), day);
                    String px = held.isEmpty() ? "" : on(prices.getOrDefault(held.split(",")[0], new TreeMap<>()), day);
                    if (!px.isEmpty()) {
                        expected.add(position.getKey() + "," + held.split(",")[0] + "," + Integer.parseInt(held.split(",")[1])
                                * Integer.parseInt(px));
                    }
                }
                same(expected, p.query("|#I{t::Valued.VALUED}#->asOf(%" + LocalDate.of(2026, 12, day)
                        + ")->select(~[ID, SYMBOL, MV])").stream().skip(1).toList(), "on day " + day + " after delivery " + step);
            }
        }
    }

    /** What {@code timeline} says of {@code day}; nothing where it says nothing, or that its key is gone. */
    private static String on(TreeMap<Integer, String> timeline, int day) {
        var said = timeline.floorEntry(day);
        return said == null ? "" : said.getValue();
    }

    // ---- classes over the desk's tables and views

    /** The desk's classes, each marked to be asked as of a date: links three deep, a class of two kinds, and two over views. */
    private static final String CLASSES = """
            ###Pure
            Class <<temporal.processingtemporal>> t::Trade
            {
              id: String[1]; day: StrictDate[1]; qty: Integer[1]; px: Decimal[1];
              rate() { if($this.instrument.currency.rate->isEmpty(), |1D, |$this.instrument.currency.rate->toOne()) }: Decimal[1];
              usd() { ($this.qty * $this.px) * $this.rate() }: Number[1];
            }
            Class <<temporal.processingtemporal>> t::Instrument { symbol: String[1]; sector: String[0..1]; }
            Class <<temporal.processingtemporal>> t::Tech extends t::Instrument { }
            Class <<temporal.processingtemporal>> t::Other extends t::Instrument { }
            Class <<temporal.processingtemporal>> t::Currency { code: String[1]; rate: Decimal[1]; }
            Class <<temporal.processingtemporal>> t::Person { name: String[1]; desk: String[1]; }
            Class <<temporal.processingtemporal>> t::Close { close: Decimal[1]; }
            Class t::Top { desk: String[1]; symbol: String[1]; usd: Number[0..1]; n: Integer[1]; }
            Class t::Placed { id: String[1]; soFar: Number[0..1]; place: Integer[1]; }
            Association t::TradeInstrument { instrument: t::Instrument[0..1]; trades: t::Trade[*]; }
            Association t::InstrumentCurrency { currency: t::Currency[0..1]; instruments: t::Instrument[*]; }
            Association t::TradePerson { person: t::Person[0..1]; booked: t::Trade[*]; }
            Association t::TradeClose { closed: t::Close[0..1]; of: t::Trade[*]; }
            function t::top(): meta::pure::metamodel::relation::Relation<Any>[1] { #I{t::Desks.TOP}#->latest() }
            function t::running(): meta::pure::metamodel::relation::Relation<Any>[1] { #I{t::Desks.RUNNING}#->latest() }
            ###Relational
            Database t::Lake
            (
              include Ingest t::Trades include Ingest t::Ref include Ingest t::Org include Ingest t::Prices
              Join TradeInstrument([S]TRADE.SYMBOL = [S]REF.SYMBOL)
              Join InstrumentCurrency([S]REF.CCY = [S]FX.CCY)
              Join TradePerson([S]TRADE.TRADER = [S]ORG.TRADER)
              Join TradeClose([S]TRADE.DAY = [S]PRICE.DAY and [S]TRADE.SYMBOL = [S]PRICE.SYMBOL)
              Filter IsTech([S]REF.SECTOR = 'TECH')
              Filter IsNotTech([S]REF.SECTOR is null or [S]REF.SECTOR <> 'TECH')
            )
            ###Mapping
            Mapping t::Model
            (
              *t::Trade[trade]: Relational { ~mainTable [t::Lake][S]TRADE id: [t::Lake][S]TRADE.ID, day: [t::Lake][S]TRADE.DAY,
                qty: [t::Lake][S]TRADE.QTY, px: [t::Lake][S]TRADE.PX }
              *t::Instrument[instrument]: Operation
                { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }
              t::Tech[tech]: Relational { ~filter [t::Lake]IsTech ~mainTable [t::Lake][S]REF symbol: [t::Lake][S]REF.SYMBOL,
                sector: [t::Lake][S]REF.SECTOR }
              t::Other[other]: Relational { ~filter [t::Lake]IsNotTech ~mainTable [t::Lake][S]REF symbol: [t::Lake][S]REF.SYMBOL,
                sector: [t::Lake][S]REF.SECTOR }
              *t::Currency[currency]: Relational { ~mainTable [t::Lake][S]FX code: [t::Lake][S]FX.CCY, rate: [t::Lake][S]FX.RATE }
              *t::Person[person]: Relational { ~mainTable [t::Lake][S]ORG name: [t::Lake][S]ORG.TRADER,
                desk: [t::Lake][S]ORG.DESK }
              *t::Close[close]: Relational { ~mainTable [t::Lake][S]PRICE close: [t::Lake][S]PRICE.CLOSE }
              *t::Top[top]: Relation { ~func t::top():Relation<Any>[1] desk: DESK, symbol: SYMBOL, usd: USD, n: N }
              *t::Placed[placed]: Relation { ~func t::running():Relation<Any>[1] id: ID, soFar: SO_FAR, place: PLACE }
              t::TradeInstrument: Relational { AssociationMapping (
                instrument[trade, tech]: [t::Lake]@TradeInstrument, instrument[trade, other]: [t::Lake]@TradeInstrument,
                trades[tech, trade]: [t::Lake]@TradeInstrument, trades[other, trade]: [t::Lake]@TradeInstrument ) }
              t::InstrumentCurrency: Relational { AssociationMapping (
                currency[tech, currency]: [t::Lake]@InstrumentCurrency, currency[other, currency]: [t::Lake]@InstrumentCurrency,
                instruments[currency, tech]: [t::Lake]@InstrumentCurrency,
                instruments[currency, other]: [t::Lake]@InstrumentCurrency ) }
              t::TradePerson: Relational { AssociationMapping (
                person[trade, person]: [t::Lake]@TradePerson, booked[person, trade]: [t::Lake]@TradePerson ) }
              t::TradeClose: Relational { AssociationMapping (
                closed[trade, close]: [t::Lake]@TradeClose, of[close, trade]: [t::Lake]@TradeClose ) }
            )
            ###Runtime
            Runtime t::RT { mappings: [ t::Model ]; connections: [ t::Lake: [ c: t::History ] ]; }
            """;

    private static final String TREE = "#{t::Person{name, desk, booked{id, qty, instrument{symbol, currency{code, rate}}}}}#";

    /** Each question asked of the classes, and SQL by hand for its rows: {@code [t]} each trade with all it links to, and a
     *  table's name in brackets its current rows. */
    private static final Map<String, String> ASKED = asked();

    private static Map<String, String> asked() {
        Map<String, String> all = new LinkedHashMap<>();
        all.put("t::Trade.all(%latest)->project(~[id: x|$x.id, sector: x|$x.instrument.sector,"
                + " code: x|$x.instrument.currency.code, desk: x|$x.person.desk, close: x|$x.closed.close, usd: x|$x.usd()])",
                "SELECT t.id, r.sector, f.ccy, o.desk, p.close, [usd] FROM [t]");
        all.put("t::Trade.all(%latest)->filter(x|$x.instrument.currency.rate > 1.15D && $x.person.desk == 'FX')"
                + "->project(~[id: x|$x.id, rate: x|$x.instrument.currency.rate])",
                "SELECT t.id, f.rate FROM [t] WHERE f.rate > 1.15 AND o.desk = 'FX'");
        all.put("t::Trade.all(%latest)->project(~[desk: x|$x.person.desk, sector: x|$x.instrument.sector, usd: x|$x.usd()])"
                + "->groupBy(~[desk, sector], ~[total: x|$x.usd : y|$y->sum(), most: x|$x.usd : y|$y->max(),"
                + " n: x|$x.usd : y|$y->count()])",
                "SELECT o.desk, r.sector, SUM([usd]), MAX([usd]), COUNT(*) FROM [t] GROUP BY o.desk, r.sector");
        all.put("t::Person.all(%latest)->filter(p|$p.booked->exists(t|$t.qty > 350 && $t.instrument.sector == 'TECH'))"
                + "->project(~[name: p|$p.name, desk: p|$p.desk])",
                "SELECT o.trader, o.desk FROM [org] o WHERE EXISTS (SELECT 1 FROM [trade] t JOIN [ref] r ON r.symbol = t.symbol"
                        + " WHERE t.trader = o.trader AND t.qty > 350 AND r.sector = 'TECH')");
        all.put("t::Person.all(%latest)->filter(p|!$p.booked->exists(t|$t.instrument.sector == 'OIL'))"
                + "->project(~[name: p|$p.name])",
                "SELECT o.trader FROM [org] o WHERE NOT EXISTS (SELECT 1 FROM [trade] t JOIN [ref] r ON r.symbol = t.symbol"
                        + " WHERE t.trader = o.trader AND r.sector = 'OIL')");
        all.put("t::Person.all(%latest)->project(~[name: p|$p.name, n: p|$p.booked->size(), qty: p|$p.booked.qty->sum(),"
                + " most: p|$p.booked.qty->max()])",
                "SELECT o.trader, COUNT(t.id), COALESCE(SUM(t.qty), 0), MAX(t.qty) FROM [org] o LEFT JOIN [trade] t ON t.trader ="
                        + " o.trader GROUP BY o.trader");
        all.put("t::Person.all(%latest)->project(~[name: p|$p.name, id: p|$p.booked.id, symbol: p|$p.booked.instrument.symbol])",
                "SELECT o.trader, t.id, r.symbol FROM [org] o LEFT JOIN [trade] t ON t.trader = o.trader LEFT JOIN [ref] r ON"
                        + " r.symbol = t.symbol");
        all.put("t::Instrument.all(%latest)->project(~[symbol: x|$x.symbol, sector: x|$x.sector, code: x|$x.currency.code])",
                "SELECT r.symbol, r.sector, f.ccy FROM [ref] r LEFT JOIN [fx] f ON f.ccy = r.ccy");
        all.put("t::Tech.all(%latest)->project(~[symbol: x|$x.symbol, code: x|$x.currency.code])",
                "SELECT r.symbol, f.ccy FROM [ref] r LEFT JOIN [fx] f ON f.ccy = r.ccy WHERE r.sector = 'TECH'");
        all.put("t::Top.all()->filter(x|$x.n == 1)->project(~[desk: x|$x.desk, symbol: x|$x.symbol, usd: x|$x.usd])",
                "SELECT desk, symbol, usd FROM (" + TOP + ") z WHERE n = 1");
        all.put("t::Trade.all(%latest)->project(~[id: x|$x.id, desk: x|$x.person.desk, usd: x|$x.usd()])"
                + "->filter(r|$r.desk->isNotEmpty())->extend(over(~desk, [~usd->descending(), ~id->ascending()]),"
                + " ~n:{p,w,r|$p->rowNumber($r)})->filter(r|$r.n <= 3)",
                "SELECT id, desk, usd, n FROM (SELECT t.id, o.desk, [usd] AS usd, ROW_NUMBER() OVER (PARTITION BY o.desk ORDER BY"
                        + " [usd] DESC, t.id) AS n FROM [t] WHERE o.desk IS NOT NULL) z WHERE n <= 3");
        all.put("t::Trade.all(%latest)->project(~[id: x|$x.id, desk: x|$x.person.desk])->join(t::Placed.all()"
                + "->project(~[of: x|$x.id, place: x|$x.place, soFar: x|$x.soFar]), JoinKind.INNER, {a, b|$a.id == $b.of})"
                + "->filter(r|$r.place <= 2)->select(~[id, desk, place, soFar])",
                "SELECT t.id, o.desk, v.place, v.so_far FROM [t] JOIN [running] v ON v.id = t.id WHERE v.place <= 2");
        all.replaceAll((asked, byHand) -> current(byHand));
        return all;
    }

    private static String current(String byHand) {
        String sql = byHand.replace("[usd]", "t.qty * t.px * COALESCE(f.rate, 1)").replace("[t]", "[trade] t LEFT JOIN [ref] r ON"
                + " r.symbol = t.symbol LEFT JOIN [fx] f ON f.ccy = r.ccy LEFT JOIN [org] o ON o.trader = t.trader LEFT JOIN"
                + " [price] p ON p.day = t.day AND p.symbol = t.symbol");
        for (String table : List.of("trade", "ref", "fx", "org", "price", "running")) {
            sql = sql.replace("[" + table + "]", "(SELECT * FROM " + table + " WHERE " + OPEN + ")");
        }
        return sql;
    }

    /** The desk's classes asked for what is current, over tables that keep every version of a row: links and what is computed
     *  through them, totals, exists, a class of two kinds, classes over views, and a tree four deep. */
    @Test
    void theDesksClassesAnswerWhatSqlByHandAnswers() throws Exception {
        HistoryLoads.Db database = on.database();
        HistoryLoads.Project p = on.new Project(database, PIPELINE, CLASSES.replace("[S]", database.own() == null ? ""
                : database.own() + "."));
        Random random = new Random(7);
        for (int step = 0; step < 2 + more / 10; step++) {
            feedAll(p, random);
            if (step > 0) {
                p.loadOf("t::Trades", "TRADE", trades(random, 60, 3, 5));
            }
            p.refresh("t::Enriched");
            p.refresh("t::Desks");
            for (var asked : ASKED.entrySet()) {
                same(p.rows(asked.getValue()), p.query("|" + asked.getKey() + "->from(t::Model, t::RT)").stream().skip(1)
                        .toList(), asked.getKey() + " after step " + step);
            }
            StringWriter tree = new StringWriter();
            on.answer(p, "|t::Person.all(%latest)->graphFetch(" + TREE + ")->serialize(" + TREE + ")->from(t::Model, t::RT)",
                    "t::Deployed", new Output.JsonRows(tree));
            same(p.rows(current("SELECT o.trader, o.desk, t.id, t.qty, r.symbol, f.ccy, f.rate FROM [org] o LEFT JOIN [trade] t"
                    + " ON t.trader = o.trader LEFT JOIN [ref] r ON r.symbol = t.symbol LEFT JOIN [fx] f ON f.ccy = r.ccy")),
                    leaves(Json.parse(tree.toString())), "the tree after step " + step);
        }
    }

    /** The key of each of {@link #ASKED}'s rows, in its order. */
    private static final List<List<String>> KEYS = List.of(List.of("id"), List.of("id"), List.of("desk", "sector"),
            List.of("name"), List.of("name"), List.of("name"), List.of("name", "id"), List.of("symbol"), List.of("symbol"),
            List.of("desk", "symbol"), List.of("id"), List.of("id"));

    /** The same questions, each kept as a materialized view of the rows that have a whole key: after each delivery every view
     *  holds what SQL by hand answers from the feeds' tables, and each batch of it is still there to read as it was. */
    @Test
    void theDesksQuestionsOfItsClassesAreKeptAsViews() throws Exception {
        StringBuilder views = new StringBuilder("[ ");
        Map<String, String> byHand = new LinkedHashMap<>();
        int n = 0;
        for (var asked : ASKED.entrySet()) {
            List<String> key = KEYS.get(n++);
            views.append("Q").append(n).append("( |").append(asked.getKey()).append("->filter(r|").append(String.join(" && ",
                    key.stream().map(k -> "$r." + k + "->isNotEmpty()").toList())).append(")->from(t::Model, t::RT) ) pk=[ ")
                    .append(String.join(", ", key)).append(" ] writeMode=BatchMilestoned; ");
            byHand.put("q" + n, "SELECT * FROM (" + asked.getValue() + ") a WHERE " + String.join(" AND ", key.stream().map(k ->
                    ("name".equals(k) ? "trader" : k) + " IS NOT NULL").toList()));
        }
        List<HistoryLoads.Declared> pipeline = new ArrayList<>(PIPELINE);
        pipeline.add(views("t::OfClasses", views.append("]").toString()));
        HistoryLoads.Db database = on.database();
        HistoryLoads.Project p = on.new Project(database, pipeline, CLASSES.replace("[S]", database.own() == null ? ""
                : database.own() + "."));
        Random random = new Random(3);
        Map<String, TreeMap<String, List<String>>> kept = new TreeMap<>();
        for (int step = 0; step < 3 + more / 5; step++) {
            if (step == 0) {
                feedAll(p, random);
            } else {
                p.loadOf("t::Trades", "TRADE", trades(random, 90, 7, 5));
                p.loadOf("t::Ref", "REF", symbols(random), "FX", rates(random));
                p.loadOf("t::Org", "ORG", desks(random));
            }
            p.refresh("t::Enriched");
            p.refresh("t::Desks");
            List<String> said = p.refresh("t::OfClasses", byHand.keySet().stream().map(v -> v.toUpperCase(Locale.ROOT))
                    .toArray(String[]::new));
            for (var view : byHand.entrySet()) {
                List<String> now = p.rows("SELECT * FROM " + view.getKey() + " WHERE " + OPEN).stream().map(row -> row
                        .replaceFirst("(,[^,]*){3}$", "")).toList();
                same(p.rows(view.getValue()), now, view.getKey() + " after step " + step + ", " + said);
                kept.computeIfAbsent(view.getKey(), v -> new TreeMap<>()).put(String.valueOf(step + 1), now);
            }
        }
        for (var view : kept.entrySet()) {
            for (var batch : view.getValue().entrySet()) {
                same(batch.getValue(), p.rows("SELECT * FROM " + view.getKey() + " WHERE lake_in_id <= " + batch.getKey()
                        + " AND lake_out_id >= " + batch.getKey()).stream().map(row -> row.replaceFirst("(,[^,]*){3}$", ""))
                        .toList(), view.getKey() + " as of its batch " + batch.getKey());
            }
        }
    }

    /** A tree of people as rows, one for each trade: a person with none, a trade of no instrument and one of no currency have
     *  a row too. */
    private static List<String> leaves(Json.Node people) {
        List<String> rows = new ArrayList<>();
        for (Json.Node person : people instanceof Json.Arr many ? many.items() : List.of(people)) {
            List<Json.Node> booked = ((Json.Arr) under(person, "booked")).items();
            for (Json.Node trade : booked.isEmpty() ? List.of(Json.Null.INSTANCE) : booked) {
                Json.Node instrument = under(trade, "instrument");
                Json.Node currency = under(instrument, "currency");
                rows.add(String.join(",", List.of(text(under(person, "name")), text(under(person, "desk")),
                        text(under(trade, "id")), text(under(trade, "qty")), text(under(instrument, "symbol")),
                        text(under(currency, "code")), text(under(currency, "rate")))));
            }
        }
        return rows;
    }

    private static Json.Node under(Json.Node node, String name) {
        Json.Node member = node instanceof Json.Obj object ? object.fields().get(name) : null;
        return member == null ? Json.Null.INSTANCE : member;
    }

    private static String text(Json.Node value) {
        return switch (value) {
            case Json.Str s -> s.value();
            case Json.Num n -> n.isInteger() ? String.valueOf(n.longValue()) : String.valueOf(n.doubleValue());
            default -> "";
        };
    }

    // ---- two answers compared

    /** {@code said} holds the rows of {@code byHand}, each as often, in whatever order. */
    private static void same(List<String> byHand, List<String> said, String of) {
        List<String> lacks = new ArrayList<>(byHand.stream().map(HistoryDesk::plainly).toList());
        List<String> besides = new ArrayList<>(said.stream().map(HistoryDesk::plainly).toList());
        for (String row : List.copyOf(lacks)) {
            if (besides.remove(row)) {
                lacks.remove(row);
            }
        }
        assertEquals("lacks [] and has besides []", "lacks " + lacks + " and has besides " + besides, of);
    }

    /** {@code row} with each number written one way: 1.50 as 1.5. */
    private static String plainly(String row) {
        List<String> cells = new ArrayList<>();
        for (String cell : row.split(",", -1)) {
            cells.add(cell.equals("null") ? "" : cell.matches("-?\\d+(\\.\\d+)?") ? new BigDecimal(cell).setScale(4,
                    RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() : cell);
        }
        return String.join(",", cells);
    }
}
