package com.legend.integration;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.executionplan.ExecutionPlan;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testcases.PlanCases;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** RECORD (2026-12-20, docs/records/pricing-2026-12-20): a swap leg's schedule generated from its terms in Pure
 *  (periods by a range per leg, rolled by months, adjusted by a join to a calendar table, accrued by two day counts),
 *  planned by lite, beside hand-written SQL on the same tables. It reports; it asserts nothing. Kept as a record and
 *  built by no target: to run it, copy it into core/src/test/java/com/legend/integration/ and add the target the
 *  record's README gives. */
class ScheduleProbeTest {

    private static final String STORE = """
            ###Relational
            Database e::DB
            (
              Table leg ( "leg_id" INTEGER NOT NULL, "start_d" DATE NOT NULL, "n" INTEGER NOT NULL, "months" INTEGER NOT NULL )
              Table cal ( "d" DATE NOT NULL, "fol" DATE NOT NULL, "modfol" DATE NOT NULL )
            )
            """;

    private static final String SETUP = String.join("\n",
            "CREATE TABLE leg AS SELECT CAST(i AS INTEGER) AS leg_id, CAST(DATE '2025-02-03' + CAST(i % 300 AS INTEGER) AS DATE) AS start_d,",
            "  CAST(4 * (1 + i % 30) AS INTEGER) AS n, 3 AS months FROM range(0, 10000) r(i);",
            "CREATE TABLE cal AS WITH days AS (SELECT CAST(x AS DATE) AS d FROM generate_series(DATE '2025-01-01', DATE '2065-12-31', INTERVAL 1 DAY) g(x)),",
            "  h AS (SELECT d, dayofweek(d) IN (0, 6) OR (month(d) = 12 AND day(d) = 25) OR (month(d) = 1 AND day(d) = 1) AS hol FROM days),",
            "  f AS (SELECT d, min(CASE WHEN NOT hol THEN d END) OVER (ORDER BY d ROWS BETWEEN CURRENT ROW AND 10 FOLLOWING) AS fol,",
            "    max(CASE WHEN NOT hol THEN d END) OVER (ORDER BY d ROWS BETWEEN 10 PRECEDING AND CURRENT ROW) AS pre FROM h)",
            "  SELECT d, fol, CASE WHEN month(fol) = month(d) THEN fol ELSE pre END AS modfol FROM f;");

    private static final String JK = "meta::pure::functions::relation::JoinKind.";
    private static final String MONTHS = "meta::pure::functions::date::DurationUnit.MONTHS";
    private static final String DAYS = "meta::pure::functions::date::DurationUnit.DAYS";

    /** ACT/360 and 30/360 (bond basis) accruals of each adjusted period, summed per leg. */
    private static final String PURE = String.join("\n",
            "{|let cal = #>{e::DB.cal}#->select(~[d, modfol]);",
            "#>{e::DB.leg}#",
            "  ->lateral(l|range(1, $l.n + 1)->flatten(~i))",
            "  ->extend(~[s:x|$x.start_d->adjust(($x.i->toOne() - 1) * $x.months, " + MONTHS + "), e:x|$x.start_d->adjust($x.i->toOne() * $x.months, " + MONTHS + ")])",
            "  ->join($cal->rename(~d, ~sd)->rename(~modfol, ~sa), " + JK + "INNER, {a,b|$a.s == $b.sd})",
            "  ->join($cal->rename(~d, ~ed)->rename(~modfol, ~ea), " + JK + "INNER, {a,b|$a.e == $b.ed})",
            "  ->extend(~[act:x|dateDiff($x.sa, $x.ea, " + DAYS + ") / 360.0,",
            "    t30:x|(((360 * ($x.ea->year() - $x.sa->year())) + (30 * ($x.ea->monthNumber() - $x.sa->monthNumber())))"
                    + " + (if(($x.ea->dayOfMonth() == 31) && ($x.sa->dayOfMonth() >= 30), |30, |$x.ea->dayOfMonth())"
                    + " - if($x.sa->dayOfMonth() >= 30, |30, |$x.sa->dayOfMonth()))) / 360.0])",
            "  ->groupBy(~[leg_id], ~[np:x|$x.i:y|$y->count(), sact:x|$x.act:y|$y->sum(), s30:x|$x.t30:y|$y->sum()]);}");

    private static final String HAND = String.join("\n",
            "WITH p AS (SELECT l.leg_id, i, CAST(l.start_d + to_months(CAST(l.months * (i - 1) AS INTEGER)) AS DATE) AS s,",
            "    CAST(l.start_d + to_months(CAST(l.months * i AS INTEGER)) AS DATE) AS e",
            "  FROM leg l, unnest(range(1, l.n + 1)) u(i)),",
            "a AS (SELECT p.leg_id, p.i, c1.modfol AS sa, c2.modfol AS ea FROM p JOIN cal c1 ON c1.d = p.s JOIN cal c2 ON c2.d = p.e)",
            "SELECT leg_id, count(i) AS np, sum((ea - sa) / 360.0) AS sact,",
            "  sum((360 * (year(ea) - year(sa)) + 30 * (month(ea) - month(sa))",
            "    + (CASE WHEN day(ea) = 31 AND day(sa) >= 30 THEN 30 ELSE day(ea) END) - least(day(sa), 30)) / 360.0) AS s30",
            "FROM a GROUP BY leg_id");

    private static void execAll(Fixture f, String script) {
        StringBuilder cur = new StringBuilder();
        for (String line : script.split("\n")) {
            cur.append(line).append('\n');
            if (line.trim().endsWith(";")) {
                String st = cur.toString().trim();
                f.execute(st.substring(0, st.length() - 1));
                cur.setLength(0);
            }
        }
    }

    @Test
    void probe() throws Exception {
        TestBackend backend = TestBackends.platform();
        String model = STORE + """
                ###Connection
                RelationalDatabaseConnection e::Conn
                {
                  store: e::DB;
                  %s
                }
                ###Runtime
                Runtime e::RT { mappings: [ ]; connections: [ e::DB: [ c: e::Conn ] ]; }
                """.formatted(backend.connectionBody());
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(model);
        try (Sessions.Session c = backend.openSession(); Fixture f = Fixture.on(c, backend.type())) {
            execAll(f, SETUP);
            System.out.println("DuckDB " + f.value("SELECT version()") + "; legs " + f.value("SELECT count(*) FROM leg")
                    + "; periods " + f.value("SELECT CAST(sum(n) AS BIGINT) FROM leg"));
            ExecutionPlan plan;
            try {
                plan = Compiler.query(ctx, PURE).executionPlan("e::RT");
            } catch (Throwable t) {
                System.out.println("PLAN FAILED: " + t);
                return;
            }
            String sql = plan.answerSql().statement();
            System.out.println("lite SQL: " + sql.length() + " chars; hand-written: " + HAND.length() + " chars");
            System.out.println("LITE_SQL_BEGIN\n" + sql + "\nLITE_SQL_END");
            String csv;
            try {
                csv = PlanCases.write(plan, c, Map.of(), PlanCases.Written.CSV::writer);
            } catch (Throwable t) {
                System.out.println("RUN FAILED: " + t);
                return;
            }
            long bestHand = Long.MAX_VALUE;
            long bestLite = Long.MAX_VALUE;
            List<List<Object>> handRows = null;
            for (int i = 0; i < 5; i++) {
                long t0 = System.nanoTime();
                handRows = f.rows(HAND);
                bestHand = Math.min(bestHand, System.nanoTime() - t0);
                t0 = System.nanoTime();
                f.rows(sql);
                bestLite = Math.min(bestLite, System.nanoTime() - t0);
            }
            Map<String, double[]> want = new HashMap<>();
            for (List<Object> r : handRows) {
                want.put(String.valueOf(r.get(0)), new double[] {((Number) r.get(1)).doubleValue(),
                        ((Number) r.get(2)).doubleValue(), ((Number) r.get(3)).doubleValue()});
            }
            String[] lines = csv.split("\\R");
            double worst = 0;
            int matched = 0;
            int unmatched = 0;
            for (int i = 1; i < lines.length; i++) {
                if (lines[i].isEmpty()) {
                    continue;
                }
                String[] cells = lines[i].replace("\"", "").split(",", -1);
                double[] w = want.get(cells[0]);
                if (w == null) {
                    unmatched++;
                    continue;
                }
                matched++;
                for (int j = 0; j < 3; j++) {
                    worst = Math.max(worst, Math.abs(Double.parseDouble(cells[j + 1]) - w[j]));
                }
            }
            System.out.printf(java.util.Locale.ROOT,
                    "rows lite %d matched, %d unmatched, hand %d; max |lite - hand| %.3e%n", matched, unmatched,
                    want.size(), worst);
            System.out.printf(java.util.Locale.ROOT, "SAME READER (best of 5): lite %.1f ms, hand-written %.1f ms%n",
                    bestLite / 1e6, bestHand / 1e6);
        }
    }
}
