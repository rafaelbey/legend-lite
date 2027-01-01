// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.Nullable;
import com.legend.exec.HistoryLoads.Declared;
import com.legend.base.RunControl;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SEQUENCES OF DELIVERIES NOBODY THOUGHT OF, on the history target {@link HistoryLoads} runs on: one file or several,
 * changes or all there is, an empty one, one with a wrong row in it, the same one again, one of an earlier day, one with a
 * new column, one stopped on its way. The history each leaves is worked out here with none of lite's SQL ({@link Kept}),
 * and after every delivery every version of every row is compared with it.
 */
abstract class HistoryMadeUp {

    private static final int OPEN = 999999999;
    private static final String MARKS = "deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['Y'])";
    private static final String DATED = "businessTemporalField=AS_OF writeMode=BatchMilestonedBusinessTemporal";

    private final HistoryLoads on;
    /** How many sequences each kind has. */
    private final int sequences;

    HistoryMadeUp(HistoryLoads on, int sequences) {
        this.on = on;
        this.sequences = sequences;
    }

    /** How an ingest lands, and what a delivery of it says. */
    private enum Kind {
        CHANGES("Delta", MARKS + " writeMode=BatchMilestoned", ""),
        ALL_THERE_IS("Snapshot", "writeMode=BatchMilestoned", ""),
        ALL_OF_A_PART("Snapshot", "writeMode=BatchMilestoned", " ingestPartitionColumns=[ P ]"),
        ADDED("Delta", "writeMode=AppendOnly", ""),
        CHANGES_BY_DAY("Delta", MARKS + " " + DATED, ""),
        CHANGES_BY_DAY_JOINED("Delta", MARKS + " " + DATED + " coalesceTimelineMode=CoalesceTimeline", ""),
        ALL_OF_A_DAY("Snapshot", DATED + " coalesceTimelineMode=NonCoalesceTimeline", ""),
        ALL_OF_A_DAY_JOINED("Snapshot", DATED, " ingestPartitionColumns=[ P ]");

        final String read;
        final String lands;
        final String parted;

        Kind(String read, String lands, String parted) {
            this.read = read;
            this.lands = lands;
            this.parted = parted;
        }

        boolean changes() {
            return read.equals("Delta") && this != ADDED;
        }

        boolean dated() {
            return lands.contains(DATED);
        }

        boolean joined() {
            return name().endsWith("JOINED");
        }

        boolean parts() {
            return !parted.isEmpty();
        }
    }

    // ---- a delivery

    /** A row of a file: its key, the day it is of, or 0, what it says, or null where it says that the key is gone. */
    private record Row(String key, int day, @Nullable List<String> says) {
        String part() {
            return key.substring(0, 1);
        }
    }

    private static final LocalDate FIRST = LocalDate.of(2026, 11, 1);
    private static final List<String> NAMES = List.of("null", "a", "b,c", "\"q\"", "two\nlines", "two\r\nmore", "re\rturn", "é", " led");

    private static String day(int n) {
        return FIRST.plusDays(n).toString();
    }

    private static List<String> says(Random random, boolean more) {
        List<String> says = new ArrayList<>(List.of(random.nextInt(5) == 0 ? "null" : String.valueOf(random.nextInt(3)),
                NAMES.get(random.nextInt(3) == 0 ? random.nextInt(NAMES.size()) : 1), random.nextInt(4) == 0 ? "null"
                        : random.nextInt(2) + ".50"));
        if (more) {
            // never empty: whether a row without it is as it was before the column came is not asked here
            says.add("x" + random.nextInt(2));
        }
        return says;
    }

    private static List<Row> rows(Kind kind, Random random, boolean more, Set<String> added) {
        List<Row> rows = new ArrayList<>();
        Set<Integer> days = new TreeSet<>();
        for (int i = 0; i < (kind.dated() ? 1 + random.nextInt(2) : 1); i++) {
            days.add(kind.dated() ? 1 + random.nextInt(7) : 0);
        }
        int likely = 1 + random.nextInt(4);
        for (int day : days) {
            for (String part : List.of("x", "y")) {
                if (random.nextInt(4) == 0) {
                    continue;
                }
                for (String id : List.of("a", "b", "c", "d")) {
                    String key = kind == Kind.ADDED ? part + added.size() : part + id;
                    if (random.nextInt(5) < likely && (kind != Kind.ADDED || added.add(key))) {
                        rows.add(new Row(key, day, kind.changes() && random.nextInt(4) == 0 ? null : says(random, more)));
                    }
                }
            }
        }
        if (rows.isEmpty()) {
            String key = kind == Kind.ADDED ? "x" + added.size() : "xa";
            added.add(key);
            rows.add(new Row(key, days.iterator().next(), says(random, more)));
        }
        Collections.shuffle(rows, random);
        return rows;
    }

    private static String cell(String value) {
        return value.equals("null") ? "" : value.matches("(?s).*[,\"\n\r].*") ? '"' + value.replace("\"", "\"\"") + '"' : value;
    }

    /** The line that the last row of the last {@link #file} begins on. */
    private long lastRow;

    /** A file of {@code rows}, its lines ended in one of three ways and its columns in some order, with one that the dataset has
     *  not now and then; {@code wrong}: what is in the place of a column of its last row, or null. */
    private String file(Kind kind, List<Row> rows, boolean more, Random random, Map.@Nullable Entry<String, String> wrong) {
        List<String> columns = new ArrayList<>(List.of("P", "ID", "N", "NAME", "PX"));
        if (more) {
            columns.add("X");
        }
        if (kind.dated()) {
            columns.add("AS_OF");
        }
        if (random.nextInt(4) == 0) {
            columns.add(List.of("NOTE", "", "a\nnote").get(random.nextInt(3)));
        }
        Collections.shuffle(columns, random);
        if (kind.changes()) {
            columns.add("GONE");
        }
        String end = List.of("\n", "\n", "\r\n", on.endsLinesByAReturn() ? "\r" : "\n").get(random.nextInt(4));
        String within = on.readsAnyHeader() ? BREAKS.get(random.nextInt(3)) : end;
        String header = String.join(",", columns.stream().map(HistoryMadeUp::cell).toList()).replace("\n", within);
        StringBuilder file = new StringBuilder(header).append(end);
        long line = 2 + lineFeeds(header);
        for (Row row : rows) {
            List<String> says = row.says() != null ? row.says() : says(random, more);
            Map<String, String> cells = new HashMap<>(Map.of("P", row.part(), "ID", row.key(), "N", says.get(0), "NAME",
                    says.get(1), "PX", says.get(2), "AS_OF", day(row.day()), "NOTE", "n", "", "7", "GONE", row.says() == null ? "Y" : "N",
                    "X", more ? says.get(3) : ""));
            cells.put("a\nnote", "two" + BREAKS.get(random.nextInt(3)) + "lines");
            if (wrong != null && row == rows.getLast()) {
                cells.put(wrong.getKey(), wrong.getValue());
            }
            String its = String.join(",", columns.stream().map(c -> cell(cells.get(c))).toList());
            file.append(its).append(end);
            lastRow = line;
            line += 1 + lineFeeds(its);
        }
        return file.toString();
    }

    private static final List<String> BREAKS = List.of("\n", "\r\n", "\r");

    /** How many lines end inside {@code text}'s values: a carriage return alone ends none there. */
    private static long lineFeeds(String text) {
        return text.chars().filter(c -> c == '\n').count();
    }

    // ---- the history it leaves

    /** A version: what is known, from when until when it is true where it has days, and the batches it was known in. */
    private record Version(String key, List<String> says, String days, int in, int out) {
        String known() {
            return key + says + days;
        }
    }

    /** Every version of a dataset's rows. What a delivery leaves is worked out as all that is known after it, and then a
     *  version ends where it is known no more and another begins where it was not known before. */
    private static final class Kept {
        private final Kind kind;
        private List<Version> versions = new ArrayList<>();
        /** What was last said: of each key; or of each day, by key, or by the part all of whose keys the day's rows are. */
        private final Map<String, TreeMap<Integer, Map<String, List<String>>>> said = new TreeMap<>();

        Kept(Kind kind) {
            this.kind = kind;
        }

        Kept copy() {
            Kept copy = new Kept(kind);
            copy.versions = new ArrayList<>(versions);
            said.forEach((of, days) -> copy.said.put(of, new TreeMap<>(days)));
            return copy;
        }

        /** {@code rows} landed as {@code batch}: how many versions begin and end by it of keys that had none, of keys that go
         *  on, and of keys that have none now. */
        int[] land(int batch, List<Row> rows) {
            if (kind == Kind.ADDED) {
                rows.forEach(r -> versions.add(new Version(r.key(), Objects.requireNonNull(r.says()), "", batch, OPEN)));
                return new int[] {rows.size(), 0, 0};
            }
            if (kind == Kind.ALL_THERE_IS) {
                said.clear();
            }
            boolean whole = !kind.changes();
            Set<String> again = new HashSet<>();
            for (Row row : rows) {
                String of = !whole ? row.key() : kind.parts() ? row.part() : "";
                TreeMap<Integer, Map<String, List<String>>> days = said.computeIfAbsent(of, k -> new TreeMap<>());
                if (again.add(of + row.day())) {
                    days.put(row.day(), new TreeMap<>());
                }
                if (row.says() != null) {
                    days.get(row.day()).put(row.key(), row.says());
                }
            }
            Map<String, Version> now = new LinkedHashMap<>();
            for (var days : said.values()) {
                Set<String> keys = new TreeSet<>();
                days.values().forEach(d -> keys.addAll(d.keySet()));
                for (String key : keys) {
                    Integer from = null;
                    List<String> says = null;
                    for (int day : days.keySet()) {
                        List<String> then = days.get(day).get(key);
                        if (from != null && !(kind.joined() && says.equals(then))) {
                            put(now, key, says, from, day(day), batch);
                            from = null;
                        }
                        if (from == null && then != null) {
                            from = day;
                            says = then;
                        }
                    }
                    if (from != null) {
                        put(now, key, says, from, "on", batch);
                    }
                }
            }
            Set<String> ended = new HashSet<>();
            List<Version> all = new ArrayList<>();
            for (Version v : versions) {
                boolean ends = v.out() == OPEN && now.remove(v.known()) == null;
                if (ends) {
                    ended.add(v.key());
                }
                all.add(ends ? new Version(v.key(), v.says(), v.days(), v.in(), batch - 1) : v);
            }
            all.addAll(now.values());
            versions = all;
            int before = ended.size();
            Set<String> begun = new HashSet<>();
            now.values().forEach(v -> begun.add(v.key()));
            ended.removeAll(begun);
            return new int[] {begun.size() - (before - ended.size()), before - ended.size(), ended.size()};
        }

        private void put(Map<String, Version> now, String key, List<String> says, int from, String until, int batch) {
            Version v = new Version(key, says, kind.dated() ? "," + day(from) + "," + until : "", batch, OPEN);
            now.put(v.known(), v);
        }

        /** A column more: no row has a value in it yet. */
        void widen() {
            versions.replaceAll(v -> new Version(v.key(), widened(v.says()), v.days(), v.in(), v.out()));
            said.values().forEach(days -> days.replaceAll((d, holds) -> {
                Map<String, List<String>> wide = new TreeMap<>();
                holds.forEach((k, says) -> wide.put(k, widened(says)));
                return wide;
            }));
        }

        private static List<String> widened(List<String> says) {
            List<String> all = new ArrayList<>(says);
            all.add("null");
            return all;
        }

        List<String> rows() {
            return versions.stream().map(v -> v.key().charAt(0) + "," + v.key() + "," + String.join(",", v.says()) + v.days() + ","
                    + v.in() + (kind == Kind.ADDED ? "" : "," + v.out())).sorted().toList();
        }
    }

    // ---- a sequence

    /** Whether {@code line} of an answer begins one: the name of a column that was not read may have a line break. */
    private static boolean ofADataset(String line) {
        return line.matches("[TU],\\d+,.*");
    }

    private static final List<String> DATASETS = List.of("T", "U");

    /** A delivery's files, a dataset's name and a text in turn, their rows, and whether they have the column that came later. */
    private record Brought(String[] files, Map<String, List<Row>> rows, boolean more) {
    }

    /** One sequence on a database of its own, and what has been told of it so far. */
    private final class Sequence {
        private final Kind kind;
        private final Random random;
        private final HistoryLoads.Db database;
        private final StringBuilder told;
        private HistoryLoads.Project p;
        private boolean more;
        private int batch;
        private Map<String, Kept> kept = new TreeMap<>();
        private final Set<String> added = new HashSet<>();
        /** What each request brought, by its id. */
        private final Map<String, Brought> landed = new LinkedHashMap<>();
        private final Set<String> files = new HashSet<>();

        Sequence(Kind kind, int seed) throws Exception {
            this.kind = kind;
            random = new Random(1000L * kind.ordinal() + seed);
            database = on.database();
            told = new StringBuilder(kind + ", seed " + seed + ":\n");
            DATASETS.forEach(d -> kept.put(d, new Kept(kind)));
            p = project();
            p.deploy();
        }

        private HistoryLoads.Project project() {
            String columns = "( P: Varchar(1)[1], ID: Varchar(8)[1], N: BigInt, NAME: Varchar(12), PX: Decimal(8,2)" + (more
                    ? ", X: Varchar(4)" : "") + (kind.dated() ? ", AS_OF: StrictDate[1]" : "") + " ) pk=[ P, ID ]" + kind.parted + "; ";
            return on.new Project(database, List.of(new Declared("t::MadeUp", kind.read + "<" + HistoryLoads.HEADED + "> " + kind.lands,
                    "[ " + String.join("", DATASETS.stream().map(d -> d + columns).toList()) + "]")), "");
        }

        void run(int steps) throws Exception {
            for (int step = 1; step <= steps; step++) {
                String id = "r" + step;
                switch (random.nextInt(11)) {
                    case 0 -> refused(id);
                    case 1 -> again();
                    case 2 -> empty(id);
                    case 3 -> stopped(id);
                    case 4 -> {
                        if (more || landed.isEmpty()) {
                            lands(id);
                            continue;
                        }
                        told.append("a column more\n");
                        more = true;
                        kept.values().forEach(Kept::widen);
                        p = project();
                        p.deploy();
                    }
                    default -> lands(id);
                }
                same();
            }
        }

        /** Rows for each dataset, in one file or several; each dataset's rows by its name. */
        private String[] delivery(Map<String, List<Row>> rows) {
            List<String> all = new ArrayList<>();
            for (String d : DATASETS) {
                List<Row> its = rows(kind, random, more, added);
                rows.put(d, its);
                int parts = Math.min(its.size(), random.nextInt(3) == 0 ? 1 + random.nextInt(4) : 1);
                for (int i = 0; i < parts; i++) {
                    all.addAll(List.of(d, file(kind, its.subList(i * its.size() / parts, (i + 1) * its.size() / parts), more, random,
                            null)));
                }
            }
            return tell(all);
        }

        private String[] tell(List<String> delivery) {
            told.append(String.join("|", delivery)).append('\n');
            return delivery.toArray(String[]::new);
        }

        private void lands(String id) throws Exception {
            Map<String, List<Row>> rows = new TreeMap<>();
            String[] delivery = delivery(rows);
            boolean seen = false;
            for (int i = 1; i < delivery.length; i += 2) {
                seen |= !files.add(delivery[i - 1] + delivery[i]);
            }
            boolean named = seen || random.nextBoolean();
            told.append("  lands").append(named ? " as " + id : "").append('\n');
            if (named) {
                landed.put(id, new Brought(delivery, rows, more));
            }
            assertEquals(expected(rows), counts(p.load(named ? id : null, delivery)), told.toString());
        }

        /** {@code rows} landed in what is kept, and what the load says of it. */
        private List<String> expected(Map<String, List<Row>> rows) {
            batch++;
            List<String> said = new ArrayList<>();
            rows.forEach((d, its) -> {
                int[] changed = kept.get(d).land(batch, its);
                said.add(d + "," + batch + ",false," + its.size() + (kind.dated() ? "" : "," + changed[0] + "," + changed[1] + ","
                        + changed[2]));
            });
            return said;
        }

        /** What a load says, but for what of a file it did not read, and how many periods changed. */
        private List<String> counts(List<String> said) {
            return said.stream().filter(HistoryMadeUp::ofADataset).map(s -> String.join(",", List.of(s.split(",")).subList(0, kind.dated() ? 4 : 7))).toList();
        }

        /** Files with nothing in them, of all or of some, where the delivery says that they may be. */
        private void empty(String id) throws Exception {
            Map<String, List<Row>> rows = new TreeMap<>();
            List<String> delivery = new ArrayList<>(List.of(delivery(rows)));
            String d = DATASETS.get(random.nextInt(DATASETS.size()));
            String nothing = file(kind, List.of(), more, random, null);
            if (random.nextBoolean()) {
                delivery.addAll(List.of(d, nothing));
            } else {
                while (delivery.contains(d)) {
                    int i = delivery.indexOf(d);
                    delivery.subList(i, i + 2).clear();
                }
                delivery.addAll(List.of(d, nothing));
                rows.put(d, List.of());
            }
            told.append("  but with an empty file:\n");
            String[] sent = tell(delivery);
            String said = HistoryLoads.refused(told.toString(), () -> p.load(id + "-", sent));
            assertTrue(said.contains("is empty"), told + said);
            same();
            if (kind.dated() && !kind.changes() && rows.get(d).isEmpty()) {
                return; // no day is known of a file that has no rows
            }
            landed.put(id, new Brought(sent, rows, more));
            told.append("  lands, as it may be, as ").append(id).append('\n');
            emptied(d, rows.get(d));
            assertEquals(expected(rows), counts(p.loadMaybeEmpty(id, sent)), told.toString());
        }

        /** A file among them with a wrong row, which is named; or a key twice, or fewer rows than were sent. */
        private void refused(String id) throws Exception {
            Map<String, List<Row>> rows = new TreeMap<>();
            Set<String> before = new HashSet<>(added);
            List<String> delivery = new ArrayList<>(List.of(delivery(rows)));
            added.retainAll(before);
            String d = DATASETS.get(random.nextInt(DATASETS.size()));
            int way = random.nextInt(3);
            if (way == 0) {
                List<Row> its = new ArrayList<>(rows.get(d));
                Row one = its.getFirst();
                String twice = file(kind, List.of(new Row(one.key(), one.day(), says(random, more))), more, random, null);
                delivery.addAll(List.of(d, twice));
                String said = told(id, delivery, null);
                assertTrue(said.contains("same") && said.contains(d + "-"), told + said);
                return;
            }
            if (way == 1) {
                String said = told(id, delivery, Map.of(d, rows.get(d).size() + 1L));
                assertTrue(said.contains((rows.get(d).size() + 1) + " were sent"), told + said);
                return;
            }
            Map<String, String> ways = new TreeMap<>(Map.of("N", "1.5", "NAME", "a name too long", "PX", "x", "ID", "null"));
            if (kind.dated()) {
                ways.put("AS_OF", "11/02/2026");
            }
            List<Map.Entry<String, String>> each = List.copyOf(ways.entrySet());
            Map.Entry<String, String> wrong = each.get(random.nextInt(each.size()));
            int at = 1 + 2 * random.nextInt(delivery.size() / 2);
            List<Row> its = new ArrayList<>();
            for (int i = 0; i < 1 + random.nextInt(4); i++) {
                its.add(new Row("z" + i, kind.dated() ? 1 : 0, says(random, more)));
            }
            String bad = file(kind, its, more, random, wrong);
            long line = lastRow;
            delivery.set(at, bad);
            String name = delivery.get(at - 1) + "-" + (on.files + 1 + at / 2) + ".csv";
            String said = told(id, delivery, null);
            assertTrue(!on.tellsARow() || said.contains("the file '" + name + "', line " + line + ": "), told + name + ", line " + line
                    + ": " + said);
            assertTrue(said.contains("column " + wrong.getKey()), told + said);
        }

        private String told(String id, List<String> delivery, @Nullable Map<String, Long> sent) {
            told.append("  but it is refused:\n");
            String[] all = tell(delivery);
            return HistoryLoads.refused(told.toString(), () -> sent == null ? p.load(id, all) : p.loadSent(sent, id, all));
        }

        /** An earlier one again: by its id it is the one that landed. Without one it changes nothing: it is that one, or a batch
         *  that finds every row as it was, or refused. */
        private void again() throws Exception {
            if (landed.isEmpty()) {
                return;
            }
            List<String> ids = List.copyOf(landed.keySet());
            String id = ids.get(random.nextInt(ids.size()));
            Brought was = landed.get(id);
            told.append("again ").append(id).append('\n');
            assertTrue(p.loadMaybeEmpty(id, was.files()).stream().filter(HistoryMadeUp::ofADataset).allMatch(s -> s.contains(",true,")), told.toString());
            same();
            told.append("  without its id\n");
            try {
                if (p.loadMaybeEmpty(null, was.files()).stream().filter(HistoryMadeUp::ofADataset).allMatch(s -> s.contains(",true,"))) {
                    return;
                }
            } catch (com.legend.error.DataError e) {
                String said = String.valueOf(e.getMessage());
                assertTrue(said.contains("landed before") || more && !was.more() && said.contains("no column X"), told + said);
                return;
            }
            told.append("  landed\n");
            assertTrue(kind != Kind.ADDED, told.toString());
            List<String> before = everything(kept);
            was.rows().forEach((d, its) -> emptied(d, its));
            expected(was.rows());
            assertEquals(before, everything(kept), told.toString());
        }

        /** A file with no rows that is all there is leaves none. */
        private void emptied(String d, List<Row> rows) {
            if (rows.isEmpty() && kind == Kind.ALL_THERE_IS) {
                kept.get(d).said.clear();
            }
        }

        /** One stopped at some moment lands whole or not at all; run again it has landed once. */
        private void stopped(String id) throws Exception {
            Map<String, List<Row>> rows = new TreeMap<>();
            String[] delivery = delivery(rows);
            for (int i = 1; i < delivery.length; i += 2) {
                files.add(delivery[i - 1] + delivery[i]);
            }
            HistoryLoads.Planned load = p.planned(id, delivery);
            RunControl control = new RunControl();
            long after = random.nextInt(on.stopsWithin());
            told.append("  as ").append(id).append(", stopped after ").append(after).append(" ms\n");
            Thread stops = Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(after);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                control.stop(RunControl.Reason.GONE);
            });
            try {
                load.run(control);
            } catch (RuntimeException e) {
                told.append("  it was: ").append(e.getMessage()).append('\n');
            }
            stops.join();
            Map<String, Kept> before = new TreeMap<>();
            kept.forEach((d, k) -> before.put(d, k.copy()));
            List<String> then = everything(before);
            expected(rows);
            landed.put(id, new Brought(delivery, rows, more));
            List<String> now = everything();
            assertTrue(now.equals(then) || now.equals(everything(kept)), told + "is neither of\n" + then + "\n" + everything(kept)
                    + "\nbut\n" + now);
            p.load(id, delivery);
        }

        // ---- what is held

        private List<String> everything(Map<String, Kept> kept) {
            List<String> all = new ArrayList<>();
            kept.forEach((d, k) -> k.rows().forEach(r -> all.add(d + ": " + r)));
            return all;
        }

        private List<String> everything() {
            List<String> all = new ArrayList<>();
            for (String d : DATASETS) {
                p.rows("SELECT p, id, n, name, px" + (more ? ", x" : "") + (kind.dated() ? ", lake_from, lake_thru" : "")
                        + ", lake_in_id" + (kind == Kind.ADDED ? "" : ", lake_out_id") + " FROM " + d).stream().map(r -> d + ": "
                                + r.replaceAll("9999-12-31[ T]?[0-9:.]*Z?", "on").replaceAll("[ T]00:00:00[.0]*Z?", "")).sorted()
                        .forEach(all::add);
            }
            return all;
        }

        private void same() {
            assertEquals(String.join("\n", everything(kept)), String.join("\n", everything()), told.toString());
        }
    }

    private void madeUp(Kind kind) throws Exception {
        for (int seed = 1; seed <= sequences; seed++) {
            new Sequence(kind, seed).run(8);
        }
    }

    @Test
    void changes() throws Exception {
        madeUp(Kind.CHANGES);
    }

    @Test
    void allThereIs() throws Exception {
        madeUp(Kind.ALL_THERE_IS);
    }

    @Test
    void allOfAPart() throws Exception {
        madeUp(Kind.ALL_OF_A_PART);
    }

    @Test
    void added() throws Exception {
        madeUp(Kind.ADDED);
    }

    @Test
    void changesByDay() throws Exception {
        madeUp(Kind.CHANGES_BY_DAY);
    }

    @Test
    void changesByDayJoined() throws Exception {
        madeUp(Kind.CHANGES_BY_DAY_JOINED);
    }

    @Test
    void allOfADay() throws Exception {
        madeUp(Kind.ALL_OF_A_DAY);
    }

    @Test
    void allOfADayJoined() throws Exception {
        madeUp(Kind.ALL_OF_A_DAY_JOINED);
    }
}
