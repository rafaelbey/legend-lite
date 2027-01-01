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
import java.util.Map;

/** SPIKE (2026-12-21, pricing spikes, not for main): Monte Carlo in lite. Paths are rows; the numbers are an
 *  R-sequence (multiply and floor, the same on every database), turned normal by Wichura's AS241 written in Pure;
 *  the path is a running sum by a window, the average a group, the price a mean. A European call against the
 *  closed form, discrete geometric and arithmetic Asian calls against QuantLib, and every answer against the same
 *  estimator written in numpy. Reports only. */
class PricingSpikeMcTest {

    static final String MODEL = """
            ###Relational
            Database e::DB
            (
              Table one ( "x" INTEGER NOT NULL )
            )
            """ + ppnd16();

    /** Wichura's AS241 (PPND16), the inverse normal to about 1e-16, as a Pure function: Horner forms written out. */
    static final String PPND16 = ppnd16();

    private static String horner(String var, String... c) {
        String acc = new java.math.BigDecimal(c[c.length - 1]).toPlainString();
        for (int k = c.length - 2; k >= 0; k--) {
            acc = "((" + acc + " * $" + var + ") + " + new java.math.BigDecimal(c[k]).toPlainString() + ")";
        }
        return acc;
    }

    private static String ppnd16() {
        String a = horner("r", "3.387132872796366608", "133.14166789178437745", "1971.5909503065514427",
                "13731.693765509461125", "45921.953931549871457", "67265.770927008700853", "33430.575583588128105",
                "2509.0809287301226727");
        String b = horner("r", "1.0", "42.313330701600911252", "687.1870074920579083", "5394.1960214247511077",
                "21213.794301586595867", "39307.89580009271061", "28729.085735721942674", "5226.495278852545925");
        String c = horner("s", "1.42343711074968357734", "4.6303378461565452959", "5.7694972214606914055",
                "3.64784832476320460504", "1.27045825245236838258", "0.24178072517745061177",
                "0.0227238449892691845833", "7.7454501427834140764e-4");
        String d = horner("s", "1.0", "2.05319162663775882187", "1.6763848301838038494", "0.68976733498510000455",
                "0.14810397642748007459", "0.0151986665636164571966", "5.475938084995344946e-4",
                "1.05075007164441684324e-9");
        String e = horner("s", "6.6579046435011037772", "5.4637849111641143699", "1.7848265399172913358",
                "0.29656057182850489123", "0.026532189526576123093", "0.0012426609473880784386",
                "2.71155556874348757815e-5", "2.01033439929228813265e-7");
        String f = horner("s", "1.0", "0.59983220655588793769", "0.13692988092273580531",
                "0.0148753612908506148525", "7.868691311456132591e-4", "1.8463183175100546818e-5",
                "1.4215117583164458887e-7", "2.04426310338993978564e-15");
        return String.join("\n",
                "###Pure",
                "function e::ppnd16(p: Float[1]): Float[1]",
                "{",
                "  let q = $p - 0.5;",
                "  if(abs($q) <= 0.425,",
                "    |let r = 0.180625 - ($q * $q);",
                "     ($q * " + a + ") / " + b + ";,",
                "    |let r = sqrt(0.0 - log(if($q < 0.0, |$p, |1.0 - $p)));",
                "     let v = if($r <= 5.0, |let s = $r - 1.6; " + c + " / " + d + ";, |let s = $r - 5.0; " + e
                        + " / " + f + ";);",
                "     if($q < 0.0, |0.0 - $v, |$v););",
                "}",
                "");
    }

    /** The inverse normal as extend columns over a column u (speed rule 4: intermediates are columns, never a
     *  row-level let, which lite writes out at every read). */
    static String ppnd16Columns() {
        String a = horner("x.ra", "3.387132872796366608", "133.14166789178437745", "1971.5909503065514427",
                "13731.693765509461125", "45921.953931549871457", "67265.770927008700853", "33430.575583588128105",
                "2509.0809287301226727");
        String b = horner("x.ra", "1.0", "42.313330701600911252", "687.1870074920579083", "5394.1960214247511077",
                "21213.794301586595867", "39307.89580009271061", "28729.085735721942674", "5226.495278852545925");
        String c = horner("x.sb", "1.42343711074968357734", "4.6303378461565452959", "5.7694972214606914055",
                "3.64784832476320460504", "1.27045825245236838258", "0.24178072517745061177",
                "0.0227238449892691845833", "7.7454501427834140764e-4");
        String d = horner("x.sb", "1.0", "2.05319162663775882187", "1.6763848301838038494", "0.68976733498510000455",
                "0.14810397642748007459", "0.0151986665636164571966", "5.475938084995344946e-4",
                "1.05075007164441684324e-9");
        String e = horner("x.sc", "6.6579046435011037772", "5.4637849111641143699", "1.7848265399172913358",
                "0.29656057182850489123", "0.026532189526576123093", "0.0012426609473880784386",
                "2.71155556874348757815e-5", "2.01033439929228813265e-7");
        String f = horner("x.sc", "1.0", "0.59983220655588793769", "0.13692988092273580531",
                "0.0148753612908506148525", "7.868691311456132591e-4", "1.8463183175100546818e-5",
                "1.4215117583164458887e-7", "2.04426310338993978564e-15");
        return String.join("\n",
                "  ->extend(~q:x|$x.u - 0.5)",
                "  ->extend(~ra:x|0.180625 - ($x.q * $x.q))",
                "  ->extend(~rb:x|sqrt(0.0 - log(if($x.q < 0.0, |$x.u, |1.0 - $x.u))))",
                "  ->extend(~sb:x|$x.rb - 1.6)",
                "  ->extend(~sc:x|$x.rb - 5.0)",
                "  ->extend(~z1:x|($x.q * " + a + ") / " + b + ")",
                "  ->extend(~v2:x|if($x.rb <= 5.0, |" + c + " / " + d + ", |" + e + " / " + f + "))",
                "  ->extend(~z:x|if(abs($x.q) <= 0.425, |$x.z1, |if($x.q < 0.0, |0.0 - $x.v2, |$x.v2)))");
    }

    static String european(int n, boolean columns) {
        return String.join("\n",
                "{|#>{e::DB.one}#->lateral(t|range(0, " + n + ")->flatten(~n))",
                "  ->project(~[n:x|$x.n->toOne()])",
                "  ->extend(~y:x|0.5 + (($x.n + 1)->toFloat() * (1.0 / 1.618033988749895)))",
                "  ->extend(~u:x|$x.y - floor($x.y)->toFloat())",
                columns ? ppnd16Columns() : "  ->extend(~z:x|e::ppnd16($x.u))",
                "  ->aggregate(~[p:x|max((100.0 * exp(((0.05 - 0.02) - (0.5 * (0.3 * 0.3))) + (0.3 * $x.z))) - 100.0, 0.0)"
                        + ":y|$y->average()])",
                "  ->project(~[p:x|exp(0.0 - 0.05) * $x.p->toOne()]);}");
    }

    static String asian(int n, boolean columns) {
        return String.join("\n",
                "{|let ig = 1.0 / 1.0570505752212285;",
                "let dt = 1.0 / 12.0;",
                "#>{e::DB.one}#->lateral(t|range(0, " + n + ")->flatten(~n))->lateral(t|range(1, 13)->flatten(~m))",
                "  ->project(~[n:x|$x.n->toOne(), m:x|$x.m->toOne()])",
                "  ->extend(~w:x|exp($x.m->toFloat() * log($ig)))",
                "  ->extend(~al:x|$x.w - floor($x.w)->toFloat())",
                "  ->extend(~y:x|0.5 + (($x.n + 1)->toFloat() * $x.al))",
                "  ->extend(~u:x|$x.y - floor($x.y)->toFloat())",
                columns ? ppnd16Columns() : "  ->extend(~z:x|e::ppnd16($x.u))",
                "  ->extend(~inc:x|(((0.05 - 0.02) - (0.5 * (0.3 * 0.3))) * $dt) + ((0.3 * sqrt($dt)) * $x.z))",
                "  ->extend(over(~n, ~m->ascending()), ~ls:{p,w,r|$r.inc}:y|$y->plus())",
                "  ->groupBy(~[n], ~[a:x|exp(log(100.0) + $x.ls->toOne()):y|$y->average(), g:x|$x.ls->toOne():y|$y->average()])",
                "  ->aggregate(~[ari:x|max($x.a - 100.0, 0.0):y|$y->average(),"
                        + " geo:x|max(exp(log(100.0) + $x.g) - 100.0, 0.0):y|$y->average()])",
                "  ->project(~[ari:x|exp(0.0 - 0.05) * $x.ari->toOne(), geo:x|exp(0.0 - 0.05) * $x.geo->toOne()]);}");
    }

    private static double[] expected(int n) throws Exception {
        String s = Files.readString(Path.of(System.getProperty("spike.dir"), "mc_ref_" + n + ".txt")).trim();
        return java.util.Arrays.stream(s.split(",")).mapToDouble(x -> Double.parseDouble(x.trim())).toArray();
    }

    static void run(TestBackend backend, int n, int repeats) throws Exception {
        run(backend, n, repeats, false);
    }

    static void run(TestBackend backend, int n, int repeats, boolean columns) throws Exception {
        String model = MODEL + """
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
        double[] want = expected(n);
        for (String kind : new String[] {"european", "asian"}) {
            String label = backend.type() + " MC " + kind + (columns ? " (columns) " : " (function) ") + n + " paths";
            ExecutionPlan plan;
            try {
                plan = Compiler.query(ctx, kind.equals("european") ? european(n, columns) : asian(n, columns))
                        .executionPlan("e::RT");
            } catch (Throwable t) {
                System.out.println("SPIKE " + label + ": PLAN REFUSED: " + t);
                continue;
            }
            String sql = plan.answerSql().statement();
            try (Sessions.Session c = backend.openSession(); Fixture f = Fixture.on(c, backend.type())) {
                f.execute("DROP TABLE IF EXISTS one");
                f.execute("CREATE TABLE one (\"x\" INTEGER NOT NULL)");
                f.execute("INSERT INTO one VALUES (1)");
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
                        break;
                    }
                    best = Math.min(best, System.nanoTime() - t0);
                }
                if (csv == null) {
                    continue;
                }
                String[] got = csv.lines().skip(1).findFirst().orElseThrow().split(",");
                if (kind.equals("european")) {
                    double eu = Double.parseDouble(got[0]);
                    System.out.printf(java.util.Locale.ROOT,
                            "SPIKE %s: %d chars, best %.1f ms: %.10f; vs numpy twin %.1e rel; vs closed form %.2e%n",
                            label, sql.length(), best / 1e6, eu, Math.abs(eu - want[0]) / want[0], eu - want[3]);
                } else {
                    double ari = Double.parseDouble(got[0]);
                    double geo = Double.parseDouble(got[1]);
                    System.out.printf(java.util.Locale.ROOT,
                            "SPIKE %s: %d chars, best %.1f ms: arithmetic %.10f geometric %.10f; vs numpy twin %.1e"
                                    + " and %.1e rel; vs QuantLib geometric (exact) %.2e, arithmetic (MC +- %.1e) %.2e%n",
                            label, sql.length(), best / 1e6, ari, geo, Math.abs(ari - want[2]) / want[2],
                            Math.abs(geo - want[1]) / want[1], geo - want[4], want[6], ari - want[5]);
                }
                if (n == 10000 && backend.type() == com.legend.model.ConnectionDefinition.DatabaseType.DuckDB) {
                    System.out.println("SQL_BEGIN " + kind + "\n" + sql + "\nSQL_END");
                }
            }
        }
    }

    @Test
    void spike() throws Exception {
        if ("Postgres".equals(System.getenv("SPIKE_ONLY"))) {
            TestBackend pg = TestBackends.of(com.legend.model.ConnectionDefinition.DatabaseType.Postgres);
            run(pg, 10000, 1);
            run(pg, 100000, 2);
            run(pg, 1000000, 1);
            return;
        }
        TestBackend duck = TestBackends.platform();
        run(duck, 10000, 1, true);
        run(TestBackends.of(com.legend.model.ConnectionDefinition.DatabaseType.SQLite), 10000, 1, true);
        run(duck, 100000, 3, true);
        run(duck, 1000000, 3, true);
    }
}
