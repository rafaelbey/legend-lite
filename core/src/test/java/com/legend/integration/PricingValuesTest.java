// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.testbackend.TestBackend;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pricing library over the trades of {@code pricing/book.csv}: each is worth what QuantLib says, and gains what QuantLib
 *  says for a basis point on each point of each curve; a script froze its answers beside them ({@code pricing/quantlib.py}).
 *  A trade that cannot be valued ({@code pricing/refused.csv}) is refused, its reason named. Under a scenario a book is worth what
 *  its trades are, each priced on the curves the scenario moves. */
class PricingValuesTest extends AbstractDatabaseTest {

    /** A value may be out by 1e-10 of its notional, and the notionals are 10 million. */
    private static final double TOLERANCE = 1e-3;
    /** The largest delta is about 10,000, and what QuantLib's are out by is less than 1e-7. */
    private static final double DELTA_TOLERANCE = 1e-6;
    /** Rounding, over a book of a thousand million. */
    private static final double SCENARIO_TOLERANCE = 1e-5;
    /** The book and the currency whose one cashflow was paid before every market's day. */
    private static final String ALL_PAID = "RATES|CHF";

    private static final String VALUATIONS = "#>{risk_core::Store.RSK_VALUATION}#";
    private static final String TRADES = "#>{trade_capture::Store.TC_TRADE}#";
    private static final String AT_NOON = VALUATIONS + "->filter(v|$v.VALUATION_ID == 'NOON')";
    private static final String SETS = "#>{risk_core::Store.RSK_SCENARIO_SET}#";
    private static final String CONTRACTS = "#>{pricing::Store.PR_TERMS}#->select(~[INSTRUMENT_ID])";

    private static final Lean.Held MODELS = new Lean.Held();

    /** A session on a database that holds a seed. */
    private static final class Book implements AutoCloseable {
        private final Sessions.Session session;
        private final String model;

        Book(String seed) throws Exception {
            this(seed, true);
        }

        /** Where its tables are not keyed, a row can be there twice, as on a database that declares keys and enforces none. */
        Book(String seed, boolean keyed) throws Exception {
            TestBackend backend = LaneFloor.backend();
            // a server's session has no place of its own for the seed's tables
            session = backend.inProcess() ? backend.openSession() : backend.openWorkspaceSession();
            String made = model(backend, seed);
            model = keyed ? made : made.replaceAll("( [A-Z]+(\\(\\d+\\))?) PRIMARY KEY", "$1 NOT NULL");
            MODELS.run(model, "|#>{core_calendar::Store.CC_CALENDAR}#->size()", "pricing::SeededRuntime", session);
        }

        /** The book with every calendar's days, from one to another, as the library works them out. */
        Book withDays(String first, String last) {
            MODELS.run(model, "|pricing::calendarDays(" + first + ", " + last + ")->write(#>{pricing::Store.PR_CALENDAR_DAY}#)",
                    "pricing::KeptRuntime", session);
            return this;
        }

        /** The answer's rows, sorted, each cell's text joined by a bar. */
        List<String> rows(String query) {
            return MODELS.run(model, query, "pricing::KeptRuntime", session).rows().stream()
                    .map(r -> r.stream().map(String::valueOf).collect(Collectors.joining("|"))).sorted().toList();
        }

        /** What each payout and payment is worth, by its valuation, model, trade and name. */
        Map<String, Double> values(String valuations, String trades, String curves) {
            return numbers("pricing::values", valuations, trades, curves);
        }

        /** The answer's rows, each number by the rest of its row. */
        Map<String, Double> numbers(String function, String valuations, String trades, String curves) {
            Map<String, Double> out = new TreeMap<>();
            for (String r : rows("|" + function + "(" + valuations + ", " + trades + ", '" + curves + "')")) {
                int value = r.lastIndexOf('|');
                assertNull(out.put(r.substring(0, value), Double.valueOf(r.substring(value + 1))), r + " is there twice");
            }
            return out;
        }

        /** What {@code pricing::results} says of one measure, its rows as that measure's own function has them. */
        Map<String, Double> measured(String measure, String valuations, String trades, String curves) {
            Map<String, Double> out = new TreeMap<>();
            numbers("pricing::results", valuations, trades, curves).forEach((row, value) -> {
                if (row.contains("|" + measure + "|")) {
                    out.put(row.replace("|" + measure + "|", "|"), value);
                }
            });
            return out;
        }

        @Override
        public void close() throws Exception {
            session.close();
        }
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = PricingValuesTest.class.getResourceAsStream("/pricing/" + name)) {
            return new String(Objects.requireNonNull(in, name).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The project, with a runtime that loads {@code seed} first and one that takes the database as it is. */
    private static String model(TestBackend backend, String seed) throws IOException {
        StringBuilder model = new StringBuilder();
        for (Path p : Runfile.envList("PRICING_PROJECT_FILES")) {
            model.append(Files.readString(p)).append('\n');
        }
        for (Map.Entry<String, String> data : Map.of("Seeded", "testDataSetupCSV: '" + seed.replace("\n", "\\n") + "';", "Kept", "").entrySet()) {
            model.append("""
                    ###Connection
                    RelationalDatabaseConnection pricing::%1$sConn
                    {
                       store: pricing::Store;
                       type: %2$s;
                       specification: LocalH2 { %3$s };
                       auth: DefaultH2;
                    }
                    ###Runtime
                    Runtime pricing::%1$sRuntime
                    {
                       mappings: [ pricing::Mapping ];
                       connections: [ pricing::Store: [ environment: pricing::%1$sConn ] ];
                    }
                    """.formatted(data.getKey(), backend.type(), data.getValue()));
        }
        return model.toString();
    }

    /** A seed's tables, each its schema, its name, its columns and its rows. */
    private static Map<String, List<String>> tables(String seed) {
        Map<String, List<String>> tables = new LinkedHashMap<>();
        for (String block : seed.split("\n-\n")) {
            List<String> lines = block.strip().lines().toList();
            tables.put(lines.get(1), new ArrayList<>(lines));
        }
        return tables;
    }

    private static String seed(Map<String, List<String>> tables) {
        return tables.values().stream().map(t -> String.join("\n", t) + "\n-\n").collect(Collectors.joining());
    }

    /** One seed with another's rows added to its tables. */
    private static String with(String seed, String more) {
        Map<String, List<String>> tables = tables(seed);
        tables(more).forEach((name, rows) -> {
            List<String> held = tables.computeIfAbsent(name, t -> new ArrayList<>(rows.subList(0, 3)));
            assertEquals(held.get(2), rows.get(2), name + "'s columns");
            held.addAll(rows.subList(3, rows.size()));
        });
        return seed(tables);
    }

    private static Map<String, Double> quantLib(Predicate<String> asked) throws IOException {
        return quantLib("quantlib.csv", asked);
    }

    private static Map<String, Double> quantLib(String file, Predicate<String> asked) throws IOException {
        Map<String, Double> out = new TreeMap<>();
        resource(file).lines().skip(1).map(l -> l.replace(',', '|')).filter(asked).forEach(l -> {
            int value = l.lastIndexOf('|');
            out.put(l.substring(0, value), Double.valueOf(l.substring(value + 1)));
        });
        return out;
    }

    private static void assertWorth(Map<String, Double> expected, Map<String, Double> found) {
        assertEquals(String.join("\n", expected.keySet()), String.join("\n", found.keySet()), "the payouts and payments valued");
        assertEquals("", expected.entrySet().stream().filter(e -> !(Math.abs(e.getValue() - found.get(e.getKey())) <= TOLERANCE))
                .map(e -> e.getKey() + ": QuantLib " + e.getValue() + ", lite " + found.get(e.getKey())).collect(Collectors.joining("\n")));
    }

    /** A point that a trade does not move with has no row, or rounding's. */
    private static void assertGains(Map<String, Double> expected, Map<String, Double> found) {
        assertEquals("", Stream.concat(expected.keySet().stream(), found.keySet().stream()).distinct().sorted()
                .filter(k -> !(Math.abs(expected.getOrDefault(k, 0.0) - found.getOrDefault(k, 0.0)) <= DELTA_TOLERANCE))
                .map(k -> k + ": QuantLib " + expected.get(k) + ", lite " + found.get(k)).collect(Collectors.joining("\n")));
    }

    @Test
    void theBookIsWorthWhatQuantLibSays() throws Exception {
        try (Book book = new Book(resource("book.csv")).withDays("%2025-06-01", "%2037-06-30")) {
            Map<String, Double> found = book.values(VALUATIONS, TRADES, "MAIN");
            // struck at its curves' own rate, a trade is worth nothing
            for (String par : List.of("At its par rate", "FRA at its forward", "Deposit at the curves rate")) {
                assertEquals(0, found.keySet().stream().filter(k -> k.startsWith("NOON|MAIN|" + par + "|")).mapToDouble(found::get).sum(), TOLERANCE, par);
            }
            // the other model has curves for one market, which two of the valuations read
            found.putAll(book.values(VALUATIONS + "->filter(v|$v.MARKET_ID == 'NOON')", TRADES, "OTHER"));
            assertWorth(quantLib(l -> true), found);
        }
    }

    @Test
    void theBookGainsWhatQuantLibSaysForABasisPointOnEachPoint() throws Exception {
        String other = VALUATIONS + "->filter(v|$v.MARKET_ID == 'NOON')";
        try (Book book = new Book(resource("book.csv")).withDays("%2025-06-01", "%2037-06-30")) {
            Map<String, Double> found = book.numbers("pricing::deltas", VALUATIONS, TRADES, "MAIN");
            found.putAll(book.numbers("pricing::deltas", other, TRADES, "OTHER"));
            assertGains(quantLib("quantlib-deltas.csv", l -> true), found);
            // one run gives both, and the same
            assertGains(book.numbers("pricing::deltas", other, TRADES, "OTHER"), book.measured("DELTA", other, TRADES, "OTHER"));
            assertWorth(quantLib(l -> l.contains("|OTHER|")), book.measured("VALUE", other, TRADES, "OTHER"));
        }
    }

    /** Two small swaps under way, one on a term rate and with a payment, one on an overnight rate, each alone and over the days it
     *  needs: little enough for a database that copies a shared step into each of its readers. */
    @Test
    void aSmallSwapIsWorthTheSameOnEveryDatabase() throws Exception {
        assertSmallSwap("Small EURIBOR swap", "%2026-10-10, %2027-04-20");
        assertSmallSwap("Small SOFR swap", "%2026-12-01, %2027-01-15");
    }

    private static void assertSmallSwap(String name, String days) throws Exception {
        Map<String, List<String>> tables = tables(resource("book.csv"));
        tables.forEach((table, rows) -> {
            if (table.startsWith("TC_TRADE") || table.startsWith("PR_TERMS") || table.startsWith("PR_PAYOUT") || table.startsWith("PR_RATE")) {
                rows.subList(3, rows.size()).removeIf(r -> !r.startsWith(name + ","));
            }
        });
        // the days as rows of the seed: a query cannot write to every database yet
        try (Book book = new Book(seed(tables))) {
            book.rows("|pricing::calendarDays(" + days + ")").forEach(r -> tables.get("PR_CALENDAR_DAY")
                    .add(r.replace("|true|", "|1|").replace("|false|", "|0|").replace('|', ',')));
        }
        try (Book book = new Book(seed(tables))) {
            assertWorth(quantLib(l -> l.startsWith("NOON|MAIN|" + name + "|")), book.values(AT_NOON, TRADES, "MAIN"));
            assertPaid(resource("quantlib-cashflows.csv").lines().filter(l -> l.startsWith("NOON," + name + ",")).toList(), book.rows("|pricing::cashflows(" + AT_NOON + ", " + CONTRACTS + ")"));
        }
    }

    /** What each contract still pays, cashflow by cashflow, against QuantLib's schedule of it: every day, and every part of a year.  A
     *  later valuation pays what NOON's does after its own day, but for a contract whose terms were corrected since, which the file has. */
    @Test
    void aContractStillPaysWhatQuantLibSaysOnTheDaysItSays() throws Exception {
        List<String> kept = resource("quantlib-cashflows.csv").lines().skip(1).toList();
        Map<String, String> days = Map.of("NOON", "2026-12-21", "EVENING", "2026-12-21", "SEPTEMBER", "2027-09-20");
        List<String> expected = new ArrayList<>();
        days.forEach((at, day) -> {
            List<String> own = kept.stream().filter(l -> l.startsWith(at + ",")).toList();
            Set<String> corrected = own.stream().map(l -> l.split(",")[1]).collect(Collectors.toSet());
            expected.addAll(own);
            if (!at.equals("NOON")) {
                kept.stream().filter(l -> l.startsWith("NOON,")).filter(l -> !corrected.contains(l.split(",")[1]) && l.split(",")[13].compareTo(day) > 0).forEach(l -> expected.add(at + l.substring(4)));
            }
        });
        try (Book book = new Book(resource("book.csv")).withDays("%2025-06-01", "%2037-06-30")) {
            // asked together, as one query's valuations are
            assertPaid(expected, book.rows("|pricing::cashflows(" + in(VALUATIONS, "VALUATION_ID", List.copyOf(days.keySet())) + ", " + CONTRACTS + ")"));
        }
    }

    /** A contract's fixed and term-rate cashflows, booked back as another system's would be, are worth what its payouts are: a known
     *  amount's too, one whose eve is a closed day, and a leg of no notional's. */
    @Test
    void aContractsCashflowsBookedBackAreWorthWhatItsPayoutsAre() throws Exception {
        List<String> names = List.of("Small EURIBOR swap", "Short first period", "Rolls on third Wednesdays", "Fixes 5 days before", "Paid on a Monday");
        Map<String, List<String>> tables = tables(resource("book.csv"));
        try (Book book = new Book(resource("book.csv")).withDays("%2025-06-01", "%2037-06-30")) {
            for (String row : book.rows("|pricing::cashflows(" + AT_NOON + ", " + in(CONTRACTS, "INSTRUMENT_ID", names) + ")")) {
                String[] cells = row.split("\\|", -1);
                cells[1] += " again";
                tables.get("PR_CASHFLOW").add(Arrays.stream(cells).skip(1).map(c -> c.equals("null") ? "" : c).collect(Collectors.joining(",")));
            }
        }
        // each again as a contract of those cashflows alone, held and paid for as the first is
        for (String name : names) {
            long booked = tables.get("PR_CASHFLOW").stream().filter(r -> r.startsWith(name + " again,")).count();
            tables.forEach((table, rows) -> {
                if (table.startsWith("TC_TRADE") || table.equals("PR_TERMS")) {
                    for (String row : List.copyOf(rows.subList(3, rows.size()))) {
                        if (row.startsWith(name + ",")) {
                            String[] cells = Arrays.stream(row.split(",", -1)).map(c -> c.equals(name) ? name + " again" : c).toArray(String[]::new);
                            if (table.equals("PR_TERMS")) {
                                cells[6] = String.valueOf(booked);
                            }
                            rows.add(String.join(",", cells));
                        }
                    }
                }
            });
        }
        try (Book book = new Book(seed(tables)).withDays("%2025-06-01", "%2037-06-30")) {
            Map<String, Double> found = book.values(AT_NOON, in(TRADES, "TRADE_ID", Stream.concat(names.stream(), names.stream().map(n -> n + " again")).toList()), "MAIN");
            List<String> payouts = found.keySet().stream().filter(k -> k.contains("|PAYOUT|") && !k.contains(" again|")).toList();
            assertEquals(9, payouts.size(), "the payouts booked back");
            for (String payout : payouts) {
                String again = payout.replaceFirst("\\|PAYOUT\\|", " again|PAYOUT|");
                assertEquals(found.get(payout), found.getOrDefault(again, Double.NaN), TOLERANCE, again);
            }
        }
    }

    /** Cashflows as the library gives them against the file's: the same rows, every cell the same, and a number to 12 places. */
    private static void assertPaid(List<String> expected, List<String> found) {
        Map<String, String[]> want = new TreeMap<>();
        expected.forEach(l -> want.put(String.join("|", Arrays.copyOf(l.split(",", -1), 5)), l.split(",", -1)));
        Map<String, String[]> got = new TreeMap<>();
        found.forEach(r -> assertNull(got.put(String.join("|", Arrays.copyOf(r.split("\\|", -1), 5)), r.split("\\|", -1)), r + " is there twice"));
        assertEquals(String.join("\n", want.keySet()), String.join("\n", got.keySet()), "the cashflows still to be paid");
        List<String> wrong = new ArrayList<>();
        want.forEach((key, cells) -> {
            for (int i = 5; i < cells.length; i++) {
                // an empty cell of the file is no value at all
                String kept = cells[i].isEmpty() ? "null" : cells[i];
                String lite = got.get(key)[i];
                boolean isText = i < 14 || kept.equals("null") || lite.equals("null");
                if (!(isText ? kept.equals(lite) : Math.abs(Double.parseDouble(kept) - Double.parseDouble(lite)) <= 1e-12)) {
                    wrong.add(key + ", cell " + i + ": QuantLib " + kept + ", lite " + lite);
                }
            }
        });
        assertEquals(List.of(), wrong);
    }

    /** What is wrong with a trade or its contract is said once, and what is wrong with a payout names it. */
    private static final String REFUSED = """
            A calendar filled in two parts|FIXED|DUPLICATE_KEY|RESTARTED has a day twice, or two open days with one number
            A calendar with a day lost|FIXED|MISSING_CALENDAR_DAY|GAPPED leaves out a day
            A calendar with a day twice|FIXED|DUPLICATE_KEY|DOUBLED has a day twice, or two open days with one number
            A calendar with no days|FIXED|MISSING_CALENDAR_DAY|TOKYO has no days
            A calendar with one day lost and one twice|FIXED|MISSING_CALENDAR_DAY|MUDDLED leaves out a day
            A cashflow not counted|A cashflow not counted|MISSING_TERMS|A cashflow not counted counts 1 rows and has 2
            A cashflow twice|A cashflow twice|DUPLICATE_KEY|A cashflow twice has a cashflow twice
            A contract of no rows|A contract of no rows|MISSING_TERMS|A contract of no rows counts 0 rows and has 0
            A convention not known|FIXED|INVALID_PAYOUT|a business-day convention is not on the list, or its payment lag is below 0
            A currency with no curve|FIXED|MISSING_DISCOUNT_BINDING|the model has no curve for CHF under EUR_ESTR
            A currency with two curves|FIXED|DUPLICATE_KEY|the model has two curves for SEK under EUR_ESTR
            A day count not known|FIXED|INVALID_PAYOUT|its day count, ACT_364, is not on the list
            A direction not known|FIXED|INVALID_PAYOUT|its direction is neither 1 nor -1, or its amount is below 0
            A fee lost and one corrected but not closed|A fee lost and one corrected but not closed|DUPLICATE_KEY|it has a payment twice
            A fee lost and one twice|A fee lost and one twice|DUPLICATE_KEY|it has a payment twice
            A fee lost|A fee lost|MISSING_PAYMENT|it counts 1 payments and has 0
            A fee not counted|A fee not counted|MISSING_PAYMENT|it counts 0 payments and has 1
            A fixing missing|FLOATING|MISSING_FIXING|EUR-EURIBOR-3M on 2026-10-06
            A fixing there twice today|FLOATING|DUPLICATE_KEY|EUR-SPLIT has two fixings on 2026-12-21
            A fixing there twice|FLOATING|DUPLICATE_KEY|EUR-SPLIT has two fixings on 2026-10-06
            A kind not known|FIXED|INVALID_PAYOUT|its kind, OPTION, is not on the list
            A leg lost and a paid one twice|AMOUNT|DUPLICATE_KEY|it is there twice, or its terms are
            A leg lost and one twice|FIXED|DUPLICATE_KEY|it is there twice, or its terms are
            A leg lost and terms twice|A leg lost and terms twice|MISSING_TERMS|A leg lost and terms twice counts 2 rows and has 1
            A leg lost|A leg lost|MISSING_TERMS|A leg lost counts 2 rows and has 1
            A leg twice|A leg twice|MISSING_TERMS|A leg twice counts 1 rows and has 2
            A lookback|FLOATING|UNPRICED_TERMS|its overnight rate has a lookback with no shift, or a lock-out
            A method not known|FLOATING|INVALID_PAYOUT|its overnight method is not on the list: DOUBLED
            A payment no curve reaches|FEE|INVALID_TRADE|it is due after 2173, which no curve reaches
            A payment with no curve|FEE|MISSING_DISCOUNT_BINDING|the model has no curve for CHF under EUR_ESTR
            A price and no payment|A price and no payment|MISSING_PAYMENT|it has a price and no payment
            A quantity below zero|A quantity below zero|INVALID_TRADE|its quantity is below 0
            A shift before its calendar|FLOATING|MISSING_CALENDAR_DAY|a calendar does not reach a day it needs
            A shift over no days|FLOATING|INVALID_PAYOUT|its shift leaves a period no days to read its rate over
            A side not known|A side not known|INVALID_TRADE|its side is not one trade-capture knows
            A status not known|A status not known|INVALID_TRADE|its status is not one trade-capture knows
            A term the tables do not hold|A term the tables do not hold|UNPRICED_TERMS|A term the tables do not hold has a term the tables do not hold
            A timing not known|FIXED|INVALID_PAYOUT|its timing is not on the list: PERIOD_MIDDLE
            An Australian FRA|FLOATING|UNPRICED_TERMS|it is paid at PERIOD_START_DISCOUNTED_AFMA
            An FRA not fixed|FLOATING|MISSING_FIXING|EUR-EURIBOR-3M on 2026-12-18
            An amount in yen|AMOUNT|MISSING_DISCOUNT_BINDING|the model has no curve for JPY under EUR_ESTR
            An averaged rate|FLOATING|UNPRICED_TERMS|its overnight rate is AVERAGED
            An index with a convention not known|FLOATING|MISSING_RATE_INDEX|EUR-ODD leaves out a convention, or names one that is not on the list
            An index with no conventions|FLOATING|MISSING_RATE_INDEX|EUR-NONE has no conventions
            An index with no curve|FLOATING|MISSING_INDEX_BINDING|the model has no curve for EUR-UNBOUND under EUR_ESTR
            An index with two curves|FLOATING|DUPLICATE_KEY|the model has two curves for EUR-FORKED under EUR_ESTR
            An index with two rows|FLOATING|DUPLICATE_KEY|EUR-TWICE has two rows of conventions
            An odd rate between two tenors|FLOATING|UNPRICED_TERMS|the rate of an odd period is INTERPOLATED
            An odd rate not said|FLOATING|INVALID_PAYOUT|it does not say what sets the rate of an odd period
            An overnight fixing missing|FLOATING|MISSING_FIXING|USD-FED-FUNDS on 2026-11-27
            An overnight fixing there twice today|FLOATING|DUPLICATE_KEY|USD-SPLIT has two fixings on 2026-12-21
            An overnight fixing there twice|FLOATING|DUPLICATE_KEY|USD-FED-FUNDS has two fixings on 2026-10-15
            Booked in many wrong ways|CURRENCY WITH NO CURVE|MISSING_DISCOUNT_BINDING|the model has no curve for CHF under EUR_ESTR
            Booked in many wrong ways|CURRENCY WITH TWO|DUPLICATE_KEY|the model has two curves for SEK under EUR_ESTR
            Booked in many wrong ways|DUE TOO LATE|INVALID_CASHFLOW|number 1 is due after 2173, which no curve reaches
            Booked in many wrong ways|ENDS AS IT STARTS|INVALID_CASHFLOW|number 1 has dates out of order
            Booked in many wrong ways|FIXED AND A SPREAD|INVALID_CASHFLOW|number 1 has both a fixed rate and a spread
            Booked in many wrong ways|FIXED TWICE|DUPLICATE_KEY|EUR-SPLIT has two fixings on 2026-10-06
            Booked in many wrong ways|FLOATING AND FIXED|INVALID_CASHFLOW|number 1 has both a fixed rate and a spread
            Booked in many wrong ways|HUGE THE OTHER WAY|INVALID_CASHFLOW|number 1 has a sign, a part of a year, an amount or a rate it cannot have
            Booked in many wrong ways|HUGE|INVALID_CASHFLOW|number 1 has a sign, a part of a year, an amount or a rate it cannot have
            Booked in many wrong ways|INDEX HALF STATED|MISSING_RATE_INDEX|EUR-ODD leaves out a convention, or names one that is not on the list
            Booked in many wrong ways|INDEX NOT KNOWN|MISSING_RATE_INDEX|EUR-NONE has no conventions
            Booked in many wrong ways|INDEX WITH NO CURVE|MISSING_INDEX_BINDING|the model has no curve for EUR-UNBOUND under EUR_ESTR
            Booked in many wrong ways|INDEX WITH TWO|DUPLICATE_KEY|the model has two curves for EUR-FORKED under EUR_ESTR
            Booked in many wrong ways|ITS SECOND|INVALID_CASHFLOW|number 2 has a sign, a part of a year, an amount or a rate it cannot have
            Booked in many wrong ways|KIND|INVALID_CASHFLOW|number 1 is of a kind that is not on the list, OVERNIGHT
            Booked in many wrong ways|NO FIRST DAY|INVALID_CASHFLOW|number 1 does not say what its rate is read over
            Booked in many wrong ways|NO INDEX|INVALID_CASHFLOW|number 1 does not say what its rate is read over
            Booked in many wrong ways|NO LAST DAY|INVALID_CASHFLOW|number 1 does not say what its rate is read over
            Booked in many wrong ways|NO LENGTH|INVALID_CASHFLOW|number 1 has a sign, a part of a year, an amount or a rate it cannot have
            Booked in many wrong ways|NO PART OF A YEAR|INVALID_CASHFLOW|number 1 does not say what its rate is read over
            Booked in many wrong ways|NOT FIXED|MISSING_FIXING|EUR-EURIBOR-3M on 2026-10-06
            Booked in many wrong ways|OVER NO TIME|INVALID_CASHFLOW|number 1 does not say what its rate is read over
            Booked in many wrong ways|OVER TOO LONG|INVALID_CASHFLOW|number 1 does not say what its rate is read over
            Booked in many wrong ways|OVERNIGHT INDEX|INVALID_CASHFLOW|number 1 reads a term rate from EUR-ESTR, an overnight one
            Booked in many wrong ways|PAID BEFORE IT STARTS|INVALID_CASHFLOW|number 1 has dates out of order
            Booked in many wrong ways|RATE BELOW|INVALID_CASHFLOW|number 1 has a sign, a part of a year, an amount or a rate it cannot have
            Booked in many wrong ways|RATE|INVALID_CASHFLOW|number 1 has a sign, a part of a year, an amount or a rate it cannot have
            Booked in many wrong ways|READ BACKWARDS|INVALID_CASHFLOW|number 1 does not say what its rate is read over
            Booked in many wrong ways|READ FROM LAST WEEK|INVALID_CASHFLOW|number 1 reads its index over days that no curve reaches
            Booked in many wrong ways|READ TOO FAR|INVALID_CASHFLOW|number 1 reads its index over days that no curve reaches
            Booked in many wrong ways|SIGN|INVALID_CASHFLOW|number 1 has a sign, a part of a year, an amount or a rate it cannot have
            Booked in many wrong ways|SPREAD BELOW|INVALID_CASHFLOW|number 1 has a sign, a part of a year, an amount or a rate it cannot have
            Booked in many wrong ways|SPREAD|INVALID_CASHFLOW|number 1 has a sign, a part of a year, an amount or a rate it cannot have
            Booked in many wrong ways|TOO LONG|INVALID_CASHFLOW|number 1 has a sign, a part of a year, an amount or a rate it cannot have
            Compounding not said|FLOATING|INVALID_PAYOUT|it does not say how its overnight rate compounds
            Dates off the roll|FIXED|INVALID_PAYOUT|its dates make no schedule
            Ends past its calendar|FIXED|MISSING_CALENDAR_DAY|TARGET does not reach its end
            Every row closed|Every row closed|MISSING_VERSION|every row on record by then was closed
            Faces nobody on file|Faces nobody on file|INVALID_TRADE|its counterparty, NOBODY, is not on file
            Faces someone on file twice|Faces someone on file twice|DUPLICATE_KEY|its counterparty, TWIN, is on file twice
            Fixed and floating|FLOATING|INVALID_PAYOUT|it has neither a fixed rate alone, nor an index and a spread
            Fixes before its calendar|FLOATING|MISSING_CALENDAR_DAY|a calendar does not reach a day it needs
            Fixes on a calendar with a day lost|FLOATING|MISSING_CALENDAR_DAY|GAPPED leaves out a day
            Fixes on a calendar with no days|FLOATING|MISSING_CALENDAR_DAY|TOKYO has no days
            In a book not on file|In a book not on file|INVALID_TRADE|its book, ROME, is not on file
            In a book on file twice|In a book on file twice|DUPLICATE_KEY|its book, TWIN, is on file twice
            In force twice|In force twice|DUPLICATE_KEY|it has 2 rows in force at once
            Its first days missing|Its first days missing|MISSING_VERSION|its first days are missing
            Its first days put back later|Its first days put back later|MISSING_VERSION|its first days are missing
            Its rows leave the day out|Its rows leave the day out|MISSING_VERSION|its rows leave the day out
            Months and no roll|FIXED|INVALID_PAYOUT|its frequency, its roll and its dates make no schedule
            No collateral terms|No collateral terms|MISSING_CSA|neither it nor its two entities have one
            No fixing offset|FLOATING|INVALID_PAYOUT|it does not say how long before a period its rate is fixed
            No row|No row|MISSING_VERSION|it has no row on record by then
            No terms|No terms|MISSING_TERMS|NOWHERE has none in force
            One period with an odd start|FIXED|INVALID_PAYOUT|its frequency, its roll and its dates make no schedule
            Pays on a calendar with a day lost|FIXED|MISSING_CALENDAR_DAY|GAPPED leaves out a day
            Pays on a calendar with no days|FIXED|MISSING_CALENDAR_DAY|TOKYO has no days
            Pays past its calendar|FIXED|MISSING_CALENDAR_DAY|a calendar does not reach a day it needs
            Read from indices half stated|KIND|MISSING_RATE_INDEX|EUR-KIND leaves out a convention, or names one that is not on the list
            Read from indices half stated|MOVES|MISSING_RATE_INDEX|EUR-MOVES leaves out a convention, or names one that is not on the list
            Read from indices half stated|NIGHTS|MISSING_RATE_INDEX|EUR-NIGHTS leaves out a convention, or names one that is not on the list
            Read from indices half stated|OFFSET|MISSING_RATE_INDEX|EUR-OFFSET leaves out a convention, or names one that is not on the list
            Read from indices half stated|TENOR|MISSING_RATE_INDEX|EUR-TENOR leaves out a convention, or names one that is not on the list
            Read from indices half stated|UNIT|MISSING_RATE_INDEX|EUR-UNIT leaves out a convention, or names one that is not on the list
            Starts before its calendar|FIXED|MISSING_CALENDAR_DAY|TARGET does not reach its start
            Terms held twice|FIXED|INVALID_PAYOUT|its terms are held twice
            Terms in force twice|Terms in force twice|DUPLICATE_KEY|Terms in force twice has 2 versions of its terms in force at once
            Terms missing|FIXED|INVALID_PAYOUT|its terms are missing
            Two collateral terms|Two collateral terms|DUPLICATE_KEY|its two entities have 2 CSAs in force at once
            Wrong in many ways|AMOUNT|INVALID_PAYOUT|its direction is neither 1 nor -1, or its amount is below 0
            Wrong in many ways|DATES|INVALID_PAYOUT|a business-day convention is not on the list, or its payment lag is below 0
            Wrong in many ways|END OFF THE ROLL|INVALID_PAYOUT|its dates make no schedule
            Wrong in many ways|ENDS AS IT STARTS|INVALID_PAYOUT|its dates make no schedule
            Wrong in many ways|ENDS BEFORE ITS LAST|INVALID_PAYOUT|its dates make no schedule
            Wrong in many ways|END|INVALID_PAYOUT|a business-day convention is not on the list, or its payment lag is below 0
            Wrong in many ways|EVERY 0 MONTHS|INVALID_PAYOUT|its frequency, its roll and its dates make no schedule
            Wrong in many ways|FIRST AFTER LAST|INVALID_PAYOUT|its dates make no schedule
            Wrong in many ways|FIRST OFF THE ROLL|INVALID_PAYOUT|its dates make no schedule
            Wrong in many ways|FIXED AND A LOCK-OUT|INVALID_PAYOUT|it says how an overnight rate compounds, and has none
            Wrong in many ways|FIXED AND A SHIFT|INVALID_PAYOUT|it says how an overnight rate compounds, and has none
            Wrong in many ways|FIXED WITH A SPREAD|INVALID_PAYOUT|it has neither a fixed rate alone, nor an index and a spread
            Wrong in many ways|FRA AND A SPREAD|INVALID_PAYOUT|paid at its start, it is an FRA, which has an index and a fixed rate and no spread
            Wrong in many ways|FRA AND NO FIXED RATE|INVALID_PAYOUT|paid at its start, it is an FRA, which has an index and a fixed rate and no spread
            Wrong in many ways|FRA AND NO INDEX|INVALID_PAYOUT|paid at its start, it is an FRA, which has an index and a fixed rate and no spread
            Wrong in many ways|FRA ON AN OVERNIGHT RATE|UNPRICED_TERMS|it is paid at its start, on an overnight rate
            Wrong in many ways|FREQUENCY|INVALID_PAYOUT|its frequency, its roll and its dates make no schedule
            Wrong in many ways|INDEX AND NO SPREAD|INVALID_PAYOUT|it has neither a fixed rate alone, nor an index and a spread
            Wrong in many ways|LAG|INVALID_PAYOUT|a business-day convention is not on the list, or its payment lag is below 0
            Wrong in many ways|LOCKED OUT|UNPRICED_TERMS|its overnight rate has a lookback with no shift, or a lock-out
            Wrong in many ways|LOOKS BACK -1 DAYS|INVALID_PAYOUT|its lookback is not from 0 to 99 days
            Wrong in many ways|LOOKS BACK 100 DAYS|INVALID_PAYOUT|its lookback is not from 0 to 99 days
            Wrong in many ways|NO LOCK-OUT|INVALID_PAYOUT|it does not say how its overnight rate compounds
            Wrong in many ways|NO LOOKBACK|INVALID_PAYOUT|it does not say how its overnight rate compounds
            Wrong in many ways|NO RATE|INVALID_PAYOUT|it has neither a fixed rate alone, nor an index and a spread
            Wrong in many ways|NO SHIFT|INVALID_PAYOUT|it does not say how its overnight rate compounds
            Wrong in many ways|ODD END AND NO RATE|INVALID_PAYOUT|it does not say what sets the rate of an odd period
            Wrong in many ways|ROLL DAY|INVALID_PAYOUT|its frequency, its roll and its dates make no schedule
            Wrong in many ways|ROLL|INVALID_PAYOUT|its frequency, its roll and its dates make no schedule
            Wrong in many ways|START OFF THE ROLL|INVALID_PAYOUT|its dates make no schedule
            Wrong in many ways|STARTS AFTER ITS FIRST|INVALID_PAYOUT|its dates make no schedule
            Wrong in many ways|START|INVALID_PAYOUT|a business-day convention is not on the list, or its payment lag is below 0
            Wrong in many ways|TERM AND A LOOKBACK|INVALID_PAYOUT|it says how an overnight rate compounds, and has none
            Wrong in many ways|TERM AND A METHOD|INVALID_PAYOUT|it says how an overnight rate compounds, and has none
            Wrong in many ways|TERM WITH A LENGTH|INVALID_PAYOUT|its frequency, its roll and its dates make no schedule
            Wrong in many ways|TERM WITH AN ODD END|INVALID_PAYOUT|its frequency, its roll and its dates make no schedule
            Wrong in many ways|UNEVEN|INVALID_PAYOUT|its dates make no schedule
            """;

    /** The same for good trades, under a model whose curves are each wrong in a way of its own. */
    private static final String REFUSED_FOR_ITS_CURVES = """
            ESTR swap 5y|FLOATING|CURVE_KNOT_INVALID|EARLY has a knot it cannot use in market NOON
            EURIBOR 1W leg|FLOATING|INVALID_CURVE|NOWHERE has no definition
            EURIBOR leg fixed today|FLOATING|INVALID_CURVE|ODD names a method that is not on the list
            Fixes 5 days before|FLOATING|MISSING_CURVE_KNOTS|EMPTY has none in market NOON
            Read from broken curves|BEYOND|INVALID_CURVE|BEYOND names a method that is not on the list
            Read from broken curves|HUGE|CURVE_KNOT_INVALID|HUGE has a knot it cannot use in market NOON
            Read from broken curves|KIND|INVALID_CURVE|KIND names a method that is not on the list
            Read from broken curves|LAYER|CURVE_KNOT_INVALID|LAYER has a knot it cannot use in market NOON
            Read from broken curves|NOWHERE|INVALID_CURVE|NOWHERE has no definition
            Read from broken curves|ONE PILLAR TWICE|CURVE_KNOT_INVALID|ONE PILLAR TWICE has a knot it cannot use in market NOON
            Read from broken curves|TODAY ONLY|MISSING_CURVE_KNOTS|TODAY ONLY has none after the day of market NOON
            SOFR leg under way|FLOATING|CURVE_KNOT_INVALID|DOUBLE has a knot it cannot use in market NOON
            SONIA swap 5y|FIXED|MISSING_DISCOUNT_BINDING|the model has no curve for GBP under GBP_SONIA
            SONIA swap 5y|FLOATING|MISSING_DISCOUNT_BINDING|the model has no curve for GBP under GBP_SONIA
            Term SOFR swap 5y|FLOATING|CURVE_KNOT_INVALID|ZERO has a knot it cannot use in market NOON
            The same swap with the fund|FLOATING|CURVE_KNOT_INVALID|NOT ONE TODAY has a knot it cannot use in market NOON
            """;

    /** Cashflows of the contract booked in many wrong ways, and why pricing::cashflows stops at each. */
    private static final Map<String, String> BOOKED_WRONG = Map.of(
            "KIND", "INVALID_CASHFLOW: number 1 is of a kind that is not on the list, OVERNIGHT",
            "SIGN", "INVALID_CASHFLOW: number 1 has a sign, a part of a year, an amount or a rate it cannot have",
            "PAID BEFORE IT STARTS", "INVALID_CASHFLOW: number 1 has dates out of order",
            "NO INDEX", "INVALID_CASHFLOW: number 1 does not say what its rate is read over",
            "OVERNIGHT INDEX", "INVALID_CASHFLOW: number 1 reads a term rate from EUR-ESTR, an overnight one",
            "INDEX NOT KNOWN", "MISSING_RATE_INDEX: EUR-NONE has no conventions",
            "INDEX HALF STATED", "MISSING_RATE_INDEX: EUR-ODD leaves out a convention, or names one that is not on the list",
            "DUE TOO LATE", "INVALID_CASHFLOW: number 1 is due after 2173, which no curve reaches");

    /** Those that only a market stops: a curve it lacks or has twice, a fixing it lacks or has twice. */
    private static final List<String> BOOKED_ON_NO_MARKET = List.of("CURRENCY WITH NO CURVE", "CURRENCY WITH TWO", "INDEX WITH NO CURVE", "INDEX WITH TWO", "NOT FIXED", "FIXED TWICE");

    @Test
    void aTradeThatCannotBeValuedIsRefusedByName() throws Exception {
        String shown = "->project(~[trade: r|$r.TRADE_ID, part: r|$r.PART_ID, reason: r|$r.REASON, detail: r|$r.DETAIL])";
        Map<String, List<String>> tables = tables(with(resource("book.csv"), resource("refused.csv")));
        // one cashflow of the contract booked in many wrong ways, as a contract of its own
        for (String leg : Stream.concat(BOOKED_WRONG.keySet().stream(), BOOKED_ON_NO_MARKET.stream()).toList()) {
            tables.get("PR_TERMS").add("Wrong: " + leg + ",2000-01-01,2000-01-01 09:00:00,9999-12-31,9999-12-31 00:00:00,1,1,0");
            List<String> booked = tables.get("PR_CASHFLOW").stream().filter(r -> r.startsWith("Booked in many wrong ways,1," + leg + ",")).toList();
            assertEquals(1, booked.size(), leg);
            tables.get("PR_CASHFLOW").add(booked.get(0).replaceFirst("Booked in many wrong ways", "Wrong: " + leg));
            // and once more in a currency that nothing else of any contract is paid in
            if (leg.equals("CURRENCY WITH NO CURVE")) {
                tables.get("PR_TERMS").add("Wrong: NOK,2000-01-01,2000-01-01 09:00:00,9999-12-31,9999-12-31 00:00:00,1,1,0");
                tables.get("PR_CASHFLOW").add(booked.get(0).replaceFirst("Booked in many wrong ways", "Wrong: NOK").replace(",CHF,", ",NOK,"));
            }
        }
        try (Book book = new Book(seed(tables), false).withDays("%2025-06-01", "%2037-06-30")) {
            assertEquals(REFUSED, lines(book.rows("|pricing::refusals(" + AT_NOON + ", " + TRADES + ", 'MAIN')" + shown)));
            assertEquals(REFUSED_FOR_ITS_CURVES, lines(book.rows("|pricing::refusals(" + AT_NOON + ", " + TRADES
                    + "->filter(t|$t.TRADE_ID->in(['EURIBOR 1W leg', 'EURIBOR leg fixed today', 'Fixes 5 days before', 'ESTR swap 5y',"
                    + " 'SOFR leg under way', 'Term SOFR swap 5y', 'The same swap with the fund', 'SONIA swap 5y',"
                    + " 'Read from broken curves', 'Paid on broken curves'])), 'BROKEN')" + shown)));
            // curves that cannot be read stop only the trades that read them
            Map<String, Double> beside = book.values(AT_NOON, TRADES + "->filter(t|$t.TRADE_ID->in(['Deposit at the curves rate', 'Paid on broken curves']))", "BROKEN");
            assertEquals(-1e7 * Math.exp(-0.02 * 2 / 365), beside.get("NOON|BROKEN|Deposit at the curves rate|PAYOUT|AMOUNT|EUR"), TOLERANCE);
            // nor does a cashflow already paid read its currency's: it is worth nothing, and the one still to be paid what it was
            assertEquals(1e7 * 0.505555556 * 0.026 * Math.exp(-0.02 * 184 / 365), beside.get("NOON|BROKEN|Paid on broken curves|PAYOUT|FIXED|EUR"), TOLERANCE);
            assertEquals(0.0, beside.get("NOON|BROKEN|Paid on broken curves|PAYOUT|PAID TODAY|HHH"), 0.0);
            assertEquals(0.0, beside.get("NOON|BROKEN|Paid on broken curves|PAYOUT|PAID BEFORE|III"), 0.0);
            String good = TRADES + "->filter(t|$t.TRADE_ID == 'At its par rate')";
            assertEquals("""
                    At its par rate|At its par rate|DUPLICATE_KEY|MONDAY, or its market MONDAY, is on file twice
                    At its par rate|At its par rate|MISSING_MARKET|SUNDAY is not on file
                    """, lines(book.rows("|pricing::refusals(" + VALUATIONS + "->filter(v|$v.VALUATION_ID->in(['MONDAY', 'SUNDAY'])), "
                    + good + ", 'MAIN')" + shown)));
            // one of these is twice in the list of trades, and the other's fixing is on file twice, the same: each is worth what it was
            assertWorth(quantLib(l -> l.startsWith("NOON|MAIN|At its par rate|") || l.startsWith("NOON|MAIN|Small EURIBOR swap|")),
                    book.values(AT_NOON, TRADES + "->filter(t|$t.TRADE_ID->in(['At its par rate', 'Small EURIBOR swap']))", "MAIN"));

            // asked for its value or its deltas, a refused trade stops the query, with the same words: whether it is its leg that is
            // wrong, a payment, or the trade itself
            for (Map.Entry<String, String> refused : Map.of(
                    "A fixing missing", "MISSING_FIXING: EUR-EURIBOR-3M on 2026-10-06 (trade A fixing missing, FLOATING, at NOON)",
                    "A payment with no curve", "MISSING_DISCOUNT_BINDING: the model has no curve for CHF under EUR_ESTR (trade A payment with no curve, FEE, at NOON)",
                    "A side not known", "INVALID_TRADE: its side is not one trade-capture knows (trade A side not known, at NOON)",
                    "A status not known", "INVALID_TRADE: its status is not one trade-capture knows (trade A status not known, at NOON)").entrySet()) {
                for (String function : List.of("pricing::values", "pricing::deltas", "pricing::results")) {
                    Exception e = assertThrows(Exception.class, () -> book.numbers(function, AT_NOON,
                            TRADES + "->filter(t|$t.TRADE_ID->in(['" + refused.getKey() + "', 'At its par rate']))", "MAIN"), function);
                    assertTrue(e.getMessage().contains(refused.getValue()), function + ": " + e.getMessage());
                }
            }

            // asked what it still pays, a contract whose terms cannot be used stops the query with the same words, and so does a
            // valuation that cannot be made; what only its market lacks stops nothing, as no market is read
            for (Map.Entry<String, String> refused : Map.of(
                    "A leg lost", "MISSING_TERMS: A leg lost counts 2 rows and has 1 (contract A leg lost, at NOON)",
                    "A day count not known", "INVALID_PAYOUT: its day count, ACT_364, is not on the list (contract A day count not known, FIXED, at NOON)",
                    "Pays past its calendar", "MISSING_CALENDAR_DAY: a calendar does not reach a day it needs (contract Pays past its calendar, FIXED, at NOON)",
                    "Fixes before its calendar", "MISSING_CALENDAR_DAY: a calendar does not reach a day it needs (contract Fixes before its calendar, FLOATING, at NOON)",
                    "A shift before its calendar", "MISSING_CALENDAR_DAY: a calendar does not reach a day it needs (contract A shift before its calendar, FLOATING, at NOON)",
                    "A shift over no days", "INVALID_PAYOUT: its shift leaves a period no days to read its rate over (contract A shift over no days, FLOATING, at NOON)").entrySet()) {
                Exception e = assertThrows(Exception.class, () -> book.rows("|pricing::cashflows(" + AT_NOON + ", " + in(CONTRACTS, "INSTRUMENT_ID", List.of(refused.getKey(), "At its par rate")) + ")"));
                assertTrue(e.getMessage().contains(refused.getValue()), e.getMessage());
            }
            Exception unmade = assertThrows(Exception.class, () -> book.rows("|pricing::cashflows(" + in(VALUATIONS, "VALUATION_ID", List.of("SUNDAY")) + ", " + in(CONTRACTS, "INSTRUMENT_ID", List.of("At its par rate")) + ")"));
            assertTrue(unmade.getMessage().contains("MISSING_MARKET: SUNDAY is not on file (contract At its par rate, at SUNDAY)"), unmade.getMessage());
            Map.of("A fixing missing", 8, "An index with no curve", 8, "A currency with no curve", 4, "An amount in yen", 1).forEach((lacking, cashflows) ->
                    assertEquals(cashflows, book.rows("|pricing::cashflows(" + AT_NOON + ", " + in(CONTRACTS, "INSTRUMENT_ID", List.of(lacking)) + ")").size(), lacking));
            // a cashflow another system booked is held to what pricing::values holds it to, but for its market
            BOOKED_WRONG.forEach((leg, why) -> {
                Exception e = assertThrows(Exception.class, () -> book.rows("|pricing::cashflows(" + AT_NOON + ", " + in(CONTRACTS, "INSTRUMENT_ID", List.of("Wrong: " + leg, "At its par rate")) + ")"), leg);
                assertTrue(e.getMessage().contains(why + " (contract Wrong: " + leg + ", " + leg + ", at NOON)"), e.getMessage());
            });
            for (String leg : Stream.concat(BOOKED_ON_NO_MARKET.stream(), Stream.of("NOK")).toList()) {
                assertEquals(1, book.rows("|pricing::cashflows(" + AT_NOON + ", " + in(CONTRACTS, "INSTRUMENT_ID", List.of("Wrong: " + leg)) + ")").size(), leg);
            }
        }
    }

    /** What a scenario does to one curve: at one of its points, or at ALL of them. */
    private record Shock(String scenario, String curve, String pillar, String type, double size, String unit) {

        /** What it makes of a knot, a zero rate or a discount factor so many years out: its zero rate moves. */
        double moved(double knot, boolean isZero, double years) {
            double zero = isZero ? knot : years == 0 ? 0 : -Math.log(knot) / years;
            double moved = type.equals("ABSOLUTE") ? zero + size / 10_000 : zero * (1 + size / 100);
            return isZero ? moved : Math.exp(-moved * years);
        }
    }

    /** A table's rows, each its cells. */
    private static List<String[]> cells(Map<String, List<String>> tables, String name) {
        List<String> rows = tables.get(name);
        return rows.subList(3, rows.size()).stream().map(r -> r.split(",", -1)).toList();
    }

    /** One of a seed's tables: its name, its columns, its rows. */
    private static String table(String name, String columns, Stream<String> rows) {
        return Stream.concat(Stream.of("default", name, columns), rows).collect(Collectors.joining("\n")) + "\n-\n";
    }

    @Test
    void aBookUnderAScenarioIsWorthWhatItsTradesAreOnTheCurvesItMoves() throws Exception {
        Map<String, List<String>> tables = tables(resource("book.csv"));
        tables.get("CB_BOOK").add("DOLLARS,D,Dollars,USD,BANK,1,2020-01-01");
        tables.get("TC_TRADE_VERSION").replaceAll(r -> r.contains("SOFR") ? r.replace(",RATES,", ",DOLLARS,") : r);
        Map<String, String> books = cells(tables, "TC_TRADE_VERSION").stream().collect(Collectors.toMap(t -> t[0], t -> t[12], (a, b) -> b));
        List<String> curves = cells(tables, "MD_CURVE").stream().map(c -> c[1]).distinct().toList();

        // each model's curves have points of their own
        List<Shock> shocks = new ArrayList<>(List.of(
                new Shock("TWIST", "EUR_OIS", "1M", "ABSOLUTE", -60, "BP"), new Shock("TWIST", "EUR_OIS", "10Y", "ABSOLUTE", 80, "BP"),
                new Shock("TWIST", "EUR_6M", "5Y", "RELATIVE", 25, "PCT"), new Shock("TWIST", "USD_SOFR", "2Y", "ABSOLUTE", 45, "BP"),
                new Shock("BEND", "EUR_OIS", "3M", "ABSOLUTE", -60, "BP"), new Shock("BEND", "EUR_6M", "7Y", "ABSOLUTE", 80, "BP"),
                new Shock("BEND", "USD_3M", "3Y", "RELATIVE", 25, "PCT"), new Shock("BEND", "USD_SOFR", "1Y", "ABSOLUTE", 45, "BP")));
        curves.forEach(c -> shocks.add(new Shock("UP", c, "ALL", "ABSOLUTE", 100, "BP")));
        curves.forEach(c -> shocks.add(new Shock("LESS", c, "ALL", "RELATIVE", -40, "PCT")));
        Map<String, List<String>> sets = Map.of("MAIN", List.of("TWIST", "UP", "LESS"), "OTHER", List.of("BEND", "UP", "LESS"));
        String scenarios = table("RSK_RISK_FACTOR", "FACTOR_ID,FACTOR_TYPE,FACTOR_NAME,CURVE_NAME", curves.stream().map(c -> "IR " + c + ",RATES," + c + "," + c))
                + table("RSK_STRESS_SCENARIO", "SCENARIO_ID,SCENARIO_NAME", Stream.of("NOTHING", "TWIST", "BEND", "UP", "LESS").map(n -> n + "," + n))
                // a base need not be a member, and may itself move a curve
                + table("RSK_SCENARIO_SET", "SCENARIO_SET_ID,SET_NAME,BASE_SCENARIO_ID", Stream.of("MAIN,Main,NOTHING", "OTHER,Other,UP"))
                + table("RSK_SCENARIO_SET_MEMBER", "SCENARIO_SET_ID,SCENARIO_ID", sets.entrySet().stream().flatMap(s -> s.getValue().stream().map(m -> s.getKey() + "," + m)))
                + table("RSK_SCENARIO_SHOCK", "SCENARIO_ID,FACTOR_ID,PILLAR,SHOCK_TYPE,SHOCK_VALUE,SHOCK_UNIT",
                        shocks.stream().map(k -> String.join(",", k.scenario, "IR " + k.curve, k.pillar, k.type, String.valueOf(k.size), k.unit)));

        // each market again for each scenario, its knots moved here, and valued as any market is
        Map<String, LocalDate> days = cells(tables, "MD_MARKET").stream().collect(Collectors.toMap(m -> m[0], m -> LocalDate.parse(m[1])));
        Map<String, Boolean> zero = cells(tables, "MD_CURVE").stream().collect(Collectors.toMap(c -> c[0] + "/" + c[1], c -> c[3].equals("ZERO_RATE")));
        for (String scenario : List.of("TWIST", "BEND", "UP", "LESS")) {
            for (String[] v : cells(tables, "RSK_VALUATION")) {
                if (!v[1].contains("/")) {
                    tables.get("RSK_VALUATION").add(v[0] + "/" + scenario + "," + v[1] + "/" + scenario + "," + v[2]);
                }
            }
            days.forEach((market, day) -> tables.get("MD_MARKET").add(market + "/" + scenario + "," + day));
            for (String[] k : cells(tables, "MD_CURVE_KNOT")) {
                if (!k[1].contains("/")) {
                    double years = ChronoUnit.DAYS.between(days.get(k[1]), LocalDate.parse(k[5])) / 365.0;
                    double knot = Double.parseDouble(k[6]);
                    for (Shock s : shocks) {
                        if (s.scenario.equals(scenario) && s.curve.equals(k[2]) && (s.pillar.equals("ALL") || s.pillar.equals(k[4]))) {
                            knot = s.moved(knot, zero.get(k[0] + "/" + k[2]), years);
                        }
                    }
                    tables.get("MD_CURVE_KNOT").add(String.join(",", k[0], k[1] + "/" + scenario, k[2], k[3], k[4], k[5], String.valueOf(knot)));
                }
            }
        }

        try (Book book = new Book(with(seed(tables), scenarios)).withDays("%2025-06-01", "%2037-06-30")) {
            assertRepriced(book, books, List.of("EVENING", "SEPTEMBER"), "MAIN", "NOTHING", List.of("NOTHING", "TWIST", "UP", "LESS"));
            assertRepriced(book, books, List.of("NOON"), "OTHER", "UP", List.of("BEND", "UP", "LESS"));
        }
    }

    /** The books under the scenarios of a model's set, against the trades' values at each valuation's moved markets, added up. */
    private static void assertRepriced(Book book, Map<String, String> books, List<String> valuations, String model, String base, List<String> scenarios) {
        Map<String, Double> expected = new TreeMap<>();
        for (String scenario : scenarios) {
            String moved = scenario.equals("NOTHING") ? "" : "/" + scenario;
            book.values(in(VALUATIONS, "VALUATION_ID", valuations.stream().map(v -> v + moved).toList()), TRADES, model).forEach((row, value) -> {
                String[] of = row.split("\\|");
                expected.merge(String.join("|", of[0].split("/")[0], scenario, books.get(of[2]), of[5]), value, Double::sum);
            });
        }
        assertEquals(Set.copyOf(books.values()), expected.keySet().stream().map(k -> k.split("\\|")[2]).collect(Collectors.toSet()), "the books");
        // what was paid is worth nothing to values, and a book has no row in a currency it has nothing still to be paid in
        for (String valuation : valuations) {
            for (String scenario : scenarios) {
                String key = valuation + "|" + scenario + "|" + ALL_PAID;
                assertEquals(0.0, Math.abs(expected.getOrDefault(key, Double.NaN)), key);
                expected.remove(key);
            }
        }

        Map<String, Double> found = new TreeMap<>();
        List<String> wrong = new ArrayList<>();
        for (String row : book.rows("|pricing::scenarioValues(" + in(VALUATIONS, "VALUATION_ID", valuations) + ", " + TRADES + ", " + in(SETS, "SCENARIO_SET_ID", List.of(model)) + ", '" + model + "')")) {
            String[] of = row.split("\\|");
            assertEquals(model + "|" + model, of[1] + "|" + of[2], row);
            double value = Double.parseDouble(of[6]);
            assertNull(found.put(String.join("|", of[0], of[3], of[4], of[5]), value), row + " is there twice");
            double priced = expected.getOrDefault(String.join("|", of[0], of[3], of[4], of[5]), Double.NaN);
            double from = expected.getOrDefault(String.join("|", of[0], base, of[4], of[5]), Double.NaN);
            if (!(Math.abs(value - priced) <= SCENARIO_TOLERANCE && Math.abs(Double.parseDouble(of[7]) - from) <= SCENARIO_TOLERANCE
                    && Math.abs(Double.parseDouble(of[8]) - (priced - from)) <= SCENARIO_TOLERANCE)) {
                wrong.add(row + ", priced one by one " + priced + ", from " + from);
            }
        }
        assertEquals(String.join("\n", expected.keySet()), String.join("\n", found.keySet()), "the books valued");
        assertEquals(List.of(), wrong, "out by more than rounding");
    }

    /** Each paid on day 9 and reading days 5 and 7, or 6 and 8 where those are closed: a part for each pair of days it has a share of, and one for what is known. */
    @Test
    void aPeriodHasAPartForEachPairOfDaysItReads() throws Exception {
        String periods = """
                #TDS
                PR,SLOPE,FROM_SHARE,TO_SHARE,SETTLES
                1,0.0,0.0,0.0,0.0
                2,2.0,0.0,0.0,0.0
                3,1.0,0.0,0.0,1.0
                4,2.0,0.25,0.5,0.0
                5,2.0,0.0,1.0,0.0
                #->project(~[PR: p|$p.PR->toOne(), I: p|0, ANNUITY: p|0.25, INDEX_RATE: p|1.0, PAID_AT: p|9, SLOPE: p|$p.SLOPE->toOne(), FROM_AT: p|5, TO_AT: p|7, FROM_NEXT: p|6, FROM_SHARE: p|$p.FROM_SHARE->toOne(),
                    TO_NEXT: p|8, TO_SHARE: p|$p.TO_SHARE->toOne(), SETTLES: p|$p.SETTLES->toOne()])""";
        try (Book book = new Book(TWO_CALENDARS)) {
            // a known rate; a term rate; an FRA still to fix; an overnight rate from a closed day to another; one within a night
            assertEquals("""
                    1|0|9|9|9|0.0|0.25|0.25
                    2|0|9|5|7|0.0|0.0|0.5
                    2|0|9|9|9|0.0|0.25|-0.25
                    3|0|9|5|7|1.0|0.25|-0.25
                    3|0|9|9|9|0.0|0.0|0.5
                    4|0|9|5|7|0.0|0.0|0.1875
                    4|0|9|5|8|0.0|0.0|0.1875
                    4|0|9|6|7|0.0|0.0|0.0625
                    4|0|9|6|8|0.0|0.0|0.0625
                    4|0|9|9|9|0.0|0.25|-0.25
                    5|0|9|5|8|0.0|0.0|0.5
                    5|0|9|9|9|0.0|0.25|-0.25
                    """, lines(book.rows("|pricing::periods::parts(" + periods + ")")));
        }
    }

    /** The rows of a table that a column names. */
    private static String in(String table, String column, List<String> names) {
        return table + "->filter(r|$r." + column + "->in([" + names.stream().map(n -> "'" + n + "'").collect(Collectors.joining(", ")) + "]))";
    }

    /** Scenarios of one shock or two, each a factor, a point, a type, a size and a unit; and what is wrong with it. */
    private static final Map<String, String> REFUSED_SHOCKS = Map.of(
            "LIRA,ALL,ABSOLUTE,1,BP", "INVALID_SHOCK: LIRA is not on file",
            "STERLING,ALL,RELATIVE,1,PCT", "INVALID_SHOCK: STERLING is not a rates factor",
            "EURO,ALL,ABSOLUTE,1,PCT", "INVALID_SHOCK: EURO moves by neither an ABSOLUTE number of BP nor a RELATIVE PCT, or too far",
            "EURO,ALL,RELATIVE,1,BP", "INVALID_SHOCK: EURO moves by neither an ABSOLUTE number of BP nor a RELATIVE PCT, or too far",
            "EURO,ALL,ABSOLUTE,1000000,BP", "INVALID_SHOCK: EURO moves by neither an ABSOLUTE number of BP nor a RELATIVE PCT, or too far",
            "EURO,3Y,ABSOLUTE,1,BP", "INVALID_SHOCK: EURO has no point 3Y in market NOON",
            "NOWHERE,ALL,ABSOLUTE,1,BP", "INVALID_SHOCK: NOWHERE has no point ALL in market NOON",
            "EURO,ALL,ABSOLUTE,1,BP;EURO,5Y,ABSOLUTE,1,BP", "INVALID_SHOCK: EUR_OIS is moved twice at 5Y",
            "EURO,5Y,ABSOLUTE,1,BP;THE SAME CURVE,5Y,RELATIVE,1,PCT", "INVALID_SHOCK: EUR_OIS is moved twice at 5Y");

    @Test
    void aScenarioThatCannotBeAppliedIsRefusedByName() throws Exception {
        Map<String, String> named = new LinkedHashMap<>();
        REFUSED_SHOCKS.keySet().forEach(k -> named.put("S" + named.size(), k));
        String scenarios = table("RSK_RISK_FACTOR", "FACTOR_ID,FACTOR_TYPE,FACTOR_NAME,CURVE_NAME",
                        Stream.of("EURO,RATES,Euro,EUR_OIS", "THE SAME CURVE,RATES,Euro again,EUR_OIS", "NOWHERE,RATES,Nowhere,", "STERLING,FX,Sterling,"))
                + table("RSK_STRESS_SCENARIO", "SCENARIO_ID,SCENARIO_NAME", Stream.concat(Stream.of("NOTHING", "GOOD"), named.keySet().stream()).map(n -> n + "," + n))
                + table("RSK_SCENARIO_SET", "SCENARIO_SET_ID,SET_NAME,BASE_SCENARIO_ID",
                        Stream.concat(Stream.of("GOOD,Good,NOTHING", "TWICE,Twice,NOTHING", "TWICE,Twice,GOOD", "LOST,Lost,NOTHING"), named.keySet().stream().map(n -> n + "," + n + ",NOTHING")))
                + table("RSK_SCENARIO_SET_MEMBER", "SCENARIO_SET_ID,SCENARIO_ID", Stream.concat(Stream.of("GOOD,GOOD", "LOST,NEVER MADE"), named.keySet().stream().map(n -> n + "," + n)))
                + table("RSK_SCENARIO_SHOCK", "SCENARIO_ID,FACTOR_ID,PILLAR,SHOCK_TYPE,SHOCK_VALUE,SHOCK_UNIT",
                        Stream.concat(Stream.of("GOOD,EURO,ALL,ABSOLUTE,1,BP"), named.entrySet().stream().flatMap(n -> Stream.of(n.getValue().split(";")).map(k -> n.getKey() + "," + k))));
        try (Book book = new Book(with(with(resource("book.csv"), resource("refused.csv")), scenarios), false).withDays("%2025-06-01", "%2037-06-30")) {
            named.forEach((scenario, shock) -> assertRefused(book, "Small EURIBOR swap", scenario, REFUSED_SHOCKS.get(shock) + " (scenario " + scenario + ", at NOON)"));
            assertRefused(book, "Small EURIBOR swap", "LOST", "MISSING_SCENARIO: NEVER MADE is not on file (scenario NEVER MADE, at NOON)");
            assertRefused(book, "Small EURIBOR swap", "TWICE", "DUPLICATE_KEY: the set TWICE is on file twice (scenario ");
            // a trade that cannot be valued stops the query here too
            assertRefused(book, "A fixing missing", "GOOD", "MISSING_FIXING: EUR-EURIBOR-3M on 2026-10-06 (trade A fixing missing, FLOATING, at NOON)");
            assertRefused(book, "A payment with no curve", "GOOD", "MISSING_DISCOUNT_BINDING: the model has no curve for CHF under EUR_ESTR (trade A payment with no curve, FEE, at NOON)");
            assertRefused(book, "A side not known", "GOOD", "INVALID_TRADE: its side is not one trade-capture knows (trade A side not known, at NOON)");
        }
    }

    private static void assertRefused(Book book, String trade, String set, String why) {
        Exception e = assertThrows(Exception.class, () -> book.rows("|pricing::scenarioValues(" + AT_NOON + ", " + in(TRADES, "TRADE_ID", List.of(trade, "At its par rate")) + ", "
                + in(SETS, "SCENARIO_SET_ID", List.of(set)) + ", 'MAIN')"), why);
        assertTrue(e.getMessage().contains(why), why + ": " + e.getMessage());
    }

    private static final String TWO_CALENDARS = """
            default
            CC_CALENDAR
            CALENDAR_ID,CALENDAR_NAME,FINANCIAL_CENTRE,COUNTRY_CODE,TIME_ZONE,WEEKEND_DAYS,IS_ACTIVE
            EAST,East,East,XE,UTC,"FRI,SAT",1
            WEST,West,West,XW,UTC,"SAT,SUN",1
            -
            default
            CC_HOLIDAY
            HOLIDAY_ID,CALENDAR_ID,HOLIDAY_DATE,HOLIDAY_YEAR,HOLIDAY_NAME,IS_OBSERVED,IS_HALF_DAY
            CLOSED,WEST,2027-05-03,2027,Closed on a Monday,1,0
            HALF,WEST,2027-05-04,2027,Open in the morning,1,1
            MOVED,WEST,2027-04-29,2027,Kept on another day,0,0
            -
            default
            PR_JOINT_CALENDAR
            CALENDAR_ID,JOINED_CALENDAR_ID
            EAST+WEST,EAST
            EAST+WEST,WEST
            -
            """;

    @Test
    void aCalendarsDaysFollowItsWeekendsAndItsHolidays() throws Exception {
        String days = "|pricing::calendarDays(%2027-04-29, %2027-05-04)";
        try (Book book = new Book(TWO_CALENDARS)) {
            // the day, whether it is open, how many open days there were by then; the next open day and the last, each also
            // within the day's month; and that month's last open day
            assertEquals("""
                    EAST+WEST|2027-04-29|true|1|2027-04-29|2027-04-29|2027-04-29|2027-04-29|2027-04-29
                    EAST+WEST|2027-04-30|false|1|2027-05-04|2027-04-29|2027-04-29|2027-04-29|2027-04-29
                    EAST+WEST|2027-05-01|false|1|2027-05-04|2027-05-04|2027-04-29|2027-05-04|2027-05-31
                    EAST+WEST|2027-05-02|false|1|2027-05-04|2027-05-04|2027-04-29|2027-05-04|2027-05-31
                    EAST+WEST|2027-05-03|false|1|2027-05-04|2027-05-04|2027-04-29|2027-05-04|2027-05-31
                    EAST+WEST|2027-05-04|true|2|2027-05-04|2027-05-04|2027-05-04|2027-05-04|2027-05-31
                    EAST|2027-04-29|true|1|2027-04-29|2027-04-29|2027-04-29|2027-04-29|2027-04-29
                    EAST|2027-04-30|false|1|2027-05-02|2027-04-29|2027-04-29|2027-04-29|2027-04-29
                    EAST|2027-05-01|false|1|2027-05-02|2027-05-02|2027-04-29|2027-05-02|2027-05-31
                    EAST|2027-05-02|true|2|2027-05-02|2027-05-02|2027-05-02|2027-05-02|2027-05-31
                    EAST|2027-05-03|true|3|2027-05-03|2027-05-03|2027-05-03|2027-05-03|2027-05-31
                    EAST|2027-05-04|true|4|2027-05-04|2027-05-04|2027-05-04|2027-05-04|2027-05-31
                    WEST|2027-04-29|true|1|2027-04-29|2027-04-29|2027-04-29|2027-04-29|2027-04-30
                    WEST|2027-04-30|true|2|2027-04-30|2027-04-30|2027-04-30|2027-04-30|2027-04-30
                    WEST|2027-05-01|false|2|2027-05-04|2027-05-04|2027-04-30|2027-05-04|2027-05-31
                    WEST|2027-05-02|false|2|2027-05-04|2027-05-04|2027-04-30|2027-05-04|2027-05-31
                    WEST|2027-05-03|false|2|2027-05-04|2027-05-04|2027-04-30|2027-05-04|2027-05-31
                    WEST|2027-05-04|true|3|2027-05-04|2027-05-04|2027-05-04|2027-05-04|2027-05-31
                    """, lines(book.rows(days)));
        }
        for (Map.Entry<String, String> wrong : Map.of(
                TWO_CALENDARS.replace("\"SAT,SUN\"", "SATURDAY"), "calendar WEST closes on SATURDAY, which is not a list of days",
                TWO_CALENDARS.replace("EAST+WEST,WEST", "EAST+WEST,NORTH"), "joint calendar EAST+WEST joins NORTH, which is not on file",
                TWO_CALENDARS.replace("morning,1,1", "morning,1,"), "holiday HALF does not say whether it is observed, or a half day").entrySet()) {
            try (Book book = new Book(wrong.getKey())) {
                Exception e = assertThrows(Exception.class, () -> book.rows(days), wrong.getValue());
                assertTrue(e.getMessage().contains(wrong.getValue()), e.getMessage());
            }
        }
    }

    /** Every table with a column more than the model's own, of one name on all of them, as an ingest lands its datasets. */
    @Test
    void aTableMayHoldMoreThanTheLibraryReads() throws Exception {
        String made = model(LaneFloor.backend(), "");
        String wide = made.replaceAll("(?m)^( +Table \\w+\\s*\\(\\s*(?:milestoning\\s*\\((?:[^()]++|\\((?:[^()]++|\\([^()]*+\\))*+\\))*+\\))?)",
                "$1 LAKE_IN_ID INTEGER,");
        assertTrue(wide.split("LAKE_IN_ID", -1).length > 100, "every table is wider");
        for (String query : List.of("|pricing::values(" + VALUATIONS + ", " + TRADES + ", 'MAIN')", "|pricing::scenarioValues(" + VALUATIONS + ", " + TRADES + ", " + SETS + ", 'MAIN')",
                "|pricing::calendarDays(%2026-01-01, %2026-12-31)")) {
            assertTrue(Compiler.query(Compiler.compileModel(wide), query).executionPlan("pricing::KeptRuntime").answerSql().statement().length() > 0);
        }
    }

    /** {@code pricing/sizes.tsv} pins the characters of each query on each database, and they only go down. */
    @Test
    void itsSqlOnlyGetsShorter() throws Exception {
        TestBackend backend = LaneFloor.backend();
        List<String> wrong = new ArrayList<>();
        String valued = ", " + TRADES + ", 'MAIN')";
        for (Map.Entry<String, String> query : Map.of("values", valued, "results", valued, "scenarioValues", ", " + TRADES + ", " + SETS + ", 'MAIN')", "cashflows", ", " + CONTRACTS + ")").entrySet()) {
            int size = Compiler.query(Compiler.compileModel(model(backend, "")), "|pricing::" + query.getKey() + "(" + VALUATIONS + query.getValue())
                    .executionPlan("pricing::KeptRuntime").answerSql().statement().length();
            int pin = resource("sizes.tsv").lines().map(l -> l.split("\t")).filter(l -> l[0].equals(backend.name()) && l[1].equals(query.getKey()))
                    .mapToInt(l -> Integer.parseInt(l[2])).findFirst().orElse(0);
            if (size > pin || size < .98 * pin) {
                wrong.add(backend.name() + ", " + query.getKey() + ": " + size + " characters, pinned at " + pin);
            }
        }
        assertEquals(List.of(), wrong, "a pin only goes down, and one much too high is lowered");
    }

    private static String lines(List<String> rows) {
        return rows.stream().map(r -> r + "\n").collect(Collectors.joining());
    }
}
