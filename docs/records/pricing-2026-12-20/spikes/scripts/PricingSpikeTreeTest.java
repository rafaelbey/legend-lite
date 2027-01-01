package com.legend.integration;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.executionplan.ExecutionPlan;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testcases.PlanCases;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** SPIKE (2026-12-21, pricing spikes, not for main): American puts by backward induction on a CRR binomial tree,
 *  written in Pure as a recursion with a window function in its step, planned by lite, run on each in-process
 *  database, against QuantLib's {@code BinomialVanillaEngine("crr")}. It reports; it asserts nothing. */
class PricingSpikeTreeTest {

    private static final String STORE = """
            ###Relational
            Database e::DB
            (
              Table trades ( "trade" INTEGER NOT NULL, "k" DOUBLE NOT NULL )
            )
            """;

    /** S0 100, r 5%, q 2%, vol 30%, 1 year: QuantLib's CoxRossRubinstein (dx = sigma sqrt(dt), pu = 1/2 + 1/2 (r - q -
     *  sigma^2/2) dt / dx, node price S0 exp((2j - i) dx), one step's discount exp(-r dt)). */
    static String crr(int steps, boolean countedLeaves) {
        String leaves = countedLeaves
                ? String.join("\n",
                "let seed = #>{e::DB.trades}#->project(~[trade:x|$x.trade, k:x|$x.k, j:x|0]);",
                "let leaves = meta::legend::lite::recurse($seed, r|$r->filter(x|$x.j < $n)",
                "  ->project(~[trade:x|$x.trade, k:x|$x.k, j:x|$x.j + 1]));",
                "let base = $leaves->project(~[trade:x|$x.trade, k:x|$x.k, i:x|$n, j:x|$x.j,",
                "    v:x|max($x.k - (100.0 * exp((((2 * $x.j) - $n)->toFloat()) * $dx)), 0.0)]);")
                : String.join("\n",
                "let base = #>{e::DB.trades}#->lateral(t|range(0, $n + 1)->flatten(~j))",
                "  ->project(~[trade:x|$x.trade, k:x|$x.k, i:x|$n, j:x|$x.j->toOne(),",
                "    v:x|max($x.k - (100.0 * exp((((2 * $x.j->toOne()) - $n)->toFloat()) * $dx)), 0.0)]);");
        return String.join("\n",
                "{|let n = " + steps + ";",
                "let dt = 1.0 / " + steps + ".0;",
                "let dx = 0.3 * sqrt($dt);",
                "let pu = 0.5 + ((0.5 * (((0.05 - 0.02) - (0.5 * (0.3 * 0.3))) * $dt)) / $dx);",
                "let disc = exp(0.0 - (0.05 * $dt));",
                leaves,
                "let lat = meta::legend::lite::recurse($base, r|$r->filter(x|$x.i > 0)",
                "  ->extend(over(~trade, ~j->ascending()), ~vup:{p,w,r|$p->lead($r).v})",
                "  ->filter(x|$x.vup->isNotEmpty())",
                "  ->project(~[trade:x|$x.trade, k:x|$x.k, i:x|$x.i - 1, j:x|$x.j,",
                "    v:x|max($x.k - (100.0 * exp((((2 * $x.j) - ($x.i - 1))->toFloat()) * $dx)),",
                "            $disc * (($pu * $x.vup->toOne()) + ((1.0 - $pu) * $x.v)))]));",
                "$lat->filter(x|$x.i == 0)->select(~[trade, v])->sort(~trade->ascending());}");
    }

    private static double[] expected(String file) throws Exception {
        String s = Files.readString(Path.of(System.getProperty("spike.dir"), file)).trim();
        return java.util.Arrays.stream(s.split(",")).mapToDouble(x -> Double.parseDouble(x.trim())).toArray();
    }

    private static void trades(Fixture f, int n) {
        f.execute("DROP TABLE IF EXISTS trades");
        f.execute("CREATE TABLE trades (\"trade\" INTEGER NOT NULL, \"k\" DOUBLE PRECISION NOT NULL)");
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            rows.add("(" + i + ", " + (80.0 + 40.0 * i / Math.max(n - 1, 1)) + ")");
        }
        f.execute("INSERT INTO trades VALUES " + String.join(", ", rows));
    }

    private static void run(TestBackend backend, int n, int steps, String refFile, int repeats, boolean counted)
            throws Exception {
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
        String label = backend.type() + (counted ? " counted" : " lateral") + " " + n + " trades x " + steps + " steps";
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(model);
        ExecutionPlan plan;
        try {
            plan = Compiler.query(ctx, crr(steps, counted)).executionPlan("e::RT");
        } catch (Throwable t) {
            System.out.println("SPIKE " + label + ": PLAN REFUSED: " + t);
            return;
        }
        String sql = plan.answerSql().statement();
        try (Sessions.Session c = backend.openSession(); Fixture f = Fixture.on(c, backend.type())) {
            trades(f, n);
            String csv = null;
            long best = Long.MAX_VALUE;
            for (int r = 0; r < repeats; r++) {
                long t0 = System.nanoTime();
                try {
                    csv = PlanCases.write(plan, c, Map.of(), PlanCases.Written.CSV::writer);
                } catch (Throwable t) {
                    System.out.println("SPIKE " + label + ": RUN REFUSED (" + sql.length() + " chars): "
                            + String.valueOf(t).lines().findFirst().orElse(""));
                    System.out.println("SQL_BEGIN\n" + sql + "\nSQL_END");
                    return;
                }
                best = Math.min(best, System.nanoTime() - t0);
            }
            double[] want = expected(refFile);
            List<String> lines = csv.lines().skip(1).toList();
            double worst = 0;
            for (int i = 0; i < want.length; i++) {
                double got = Double.parseDouble(lines.get(i).split(",")[1]);
                worst = Math.max(worst, Math.abs(got - want[i]) / Math.abs(want[i]));
            }
            System.out.printf(java.util.Locale.ROOT, "SPIKE %s: %d chars, best %.1f ms, %d prices, max rel diff to QuantLib %.1e%n",
                    label, sql.length(), best / 1e6, lines.size(), worst);
            if (n == 5 && !counted) {
                System.out.println("SQL_BEGIN\n" + sql + "\nSQL_END");
            }
        }
    }

    @Test
    void spike() throws Exception {
        if ("Postgres".equals(System.getenv("SPIKE_ONLY"))) {
            TestBackend pg = TestBackends.of(com.legend.model.ConnectionDefinition.DatabaseType.Postgres);
            run(pg, 5, 100, "tree_ref_5x100.txt", 1, false);
            run(pg, 5, 100, "tree_ref_5x100.txt", 1, true);
            run(pg, 100, 1000, "tree_ref_100x1000.txt", 2, true);
            return;
        }
        for (TestBackend b : TestBackends.inProcess()) {
            run(b, 5, 100, "tree_ref_5x100.txt", 1, false);
            run(b, 5, 100, "tree_ref_5x100.txt", 1, true);
        }
        TestBackend duck = TestBackends.platform();
        run(duck, 1, 1000, "tree_ref_1x1000.txt", 3, false);
        run(duck, 100, 1000, "tree_ref_100x1000.txt", 2, false);
        run(duck, 100, 1000, "tree_ref_100x1000.txt", 2, true);
    }
}
