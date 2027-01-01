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

/** SPIKE (2026-12-21, pricing spikes, not for main): Bermudan payer swaptions, 1y into 5y, on QuantLib's Hull-White
 *  trinomial tree (a 0.1, sigma 0.01, a flat 3% continuous curve, 30/360, no calendar): the tree fitted forward by its
 *  state prices, a recursion with a window sum and an aggregate in its step; the swaption rolled back, a recursion
 *  joining the tree's branches and summing in its step. Against QuantLib's {@code TreeSwaptionEngine}. Reports only. */
class PricingSpikeHwTest {

    static final String STORE = """
            ###Relational
            Database e::DB
            (
              Table trades ( "trade" INTEGER NOT NULL, "k" DOUBLE NOT NULL )
              Table one ( "x" INTEGER NOT NULL )
            )
            """;

    /** The node's quantities, as extends over a layer's rows (i, j, q): x, the layer's state-price sum s, phi, the
     *  centre child kk, its error e, the node's one-step discount. */
    static String node() {
        return String.join("\n",
                "  ->extend(~xx:x|$x.j->toFloat() * if($x.i == 0, |0.0, |$dx))",
                "  ->extend(over(~i), ~s:{p,w,r|$r.q * exp(0.0 - ($r.xx * $dt))}:y|$y->plus())",
                "  ->extend(~phi:x|log($x.s->toOne() / exp(0.0 - (0.03 * (($x.i + 1)->toFloat() * $dt)))) / $dt)",
                "  ->extend(~m:x|$x.xx * $er)",
                "  ->extend(~kk:x|floor(($x.m / $dx) + 0.5))",
                "  ->extend(~e:x|$x.m - ($x.kk->toFloat() * $dx))",
                "  ->extend(~disc:x|exp(0.0 - (($x.xx + $x.phi) * $dt)))",
                "  ->lateral(t|range(-1, 2)->flatten(~b))");
    }

    static final String PROB = "if($x.b->toOne() == -1, |(1.0 + (($x.e * $x.e) / $v2) - (($x.e * sqrt(3.0)) / $v)) / 6.0,"
            + " |if($x.b->toOne() == 0, |(2.0 - (($x.e * $x.e) / $v2)) / 3.0,"
            + " |(1.0 + (($x.e * $x.e) / $v2) + (($x.e * sqrt(3.0)) / $v)) / 6.0))";

    static String hw(int steps) {
        int perYear = steps / 6;
        return String.join("\n",
                "{|let steps = " + steps + ";",
                "let perYear = " + perYear + ";",
                "let dt = 6.0 / " + steps + ".0;",
                "let a = 0.1;",
                "let sigma = 0.01;",
                "let v2 = (($sigma * $sigma) / (2.0 * $a)) * (1.0 - exp(0.0 - ((2.0 * $a) * $dt)));",
                "let v = sqrt($v2);",
                "let dx = $v * sqrt(3.0);",
                "let er = exp(0.0 - ($a * $dt));",
                "let fwd = meta::legend::lite::recurse(#>{e::DB.one}#->project(~[i:x|0, j:x|0, q:x|1.0]), r|$r",
                "  ->filter(x|$x.i < $steps)",
                node(),
                "  ->project(~[i:x|$x.i + 1, j:x|$x.kk + $x.b->toOne(), c:x|($x.q * $x.disc) * " + PROB + "])",
                "  ->groupBy(~[i, j], ~q:x|$x.c:y|$y->plus()));",
                "let tree = $fwd->filter(x|$x.i < $steps)",
                node(),
                "  ->project(~[pi:x|$x.i, pj:x|$x.j, ci:x|$x.i + 1, cj:x|$x.kk + $x.b->toOne(), p:x|" + PROB
                        + ", disc:x|$x.disc]);",
                "let leaves = $fwd->filter(x|$x.i == $steps)->join(#>{e::DB.trades}#, JoinKind.INNER, {x, y|true})",
                "  ->project(~[trade:x|$x.trade, k:x|$x.k, i:x|$x.i, j:x|$x.j, b:x|100.0 * (1.0 + $x.k), o:x|0.0]);",
                "let back = meta::legend::lite::recurse($leaves, r|$r->filter(x|$x.i > 0)",
                "  ->join($tree, JoinKind.INNER, {x, y|($y.ci == $x.i) && ($y.cj == $x.j)})",
                "  ->groupBy(~[trade, k, pi, pj, disc], ~[sb:x|$x.p * $x.b:y|$y->plus(), so:x|$x.p * $x.o:y|$y->plus()])",
                "  ->project(~[trade:x|$x.trade, k:x|$x.k, i:x|$x.pi, j:x|$x.pj,",
                "    b:x|($x.disc * $x.sb) + if((($x.pi->mod($perYear) == 0) && ($x.pi >= (2 * $perYear)))"
                        + " && ($x.pi <= (5 * $perYear)), |100.0 * $x.k, |0.0),",
                "    o:x|if((($x.pi->mod($perYear) == 0) && ($x.pi >= $perYear)) && ($x.pi <= (5 * $perYear)),",
                "      |max($x.disc * $x.so, 100.0 - ($x.disc * $x.sb)), |$x.disc * $x.so)]));",
                "$back->filter(x|$x.i == 0)->select(~[trade, o])->sort(~trade->ascending());}");
    }

    /** The rollback without the big join: each child row's neighbours by lag and lead, five candidate parents by
     *  arithmetic, kept where the parent's centre is this child, the layer's phi and bounds by a join to a small
     *  per-layer table. The fit stays as {@link #hw}'s. */
    static String hwFast(int steps) {
        int perYear = steps / 6;
        String p1 = "((1.0 + (($x.e * $x.e) / $v2) - (($x.e * sqrt(3.0)) / $v)) / 6.0)";
        String p2 = "((2.0 - (($x.e * $x.e) / $v2)) / 3.0)";
        String p3 = "((1.0 + (($x.e * $x.e) / $v2) + (($x.e * sqrt(3.0)) / $v)) / 6.0)";
        return String.join("\n",
                "{|let steps = " + steps + ";",
                "let perYear = " + perYear + ";",
                "let dt = 6.0 / " + steps + ".0;",
                "let a = 0.1;",
                "let sigma = 0.01;",
                "let v2 = (($sigma * $sigma) / (2.0 * $a)) * (1.0 - exp(0.0 - ((2.0 * $a) * $dt)));",
                "let v = sqrt($v2);",
                "let dx = $v * sqrt(3.0);",
                "let er = exp(0.0 - ($a * $dt));",
                "let fwd = meta::legend::lite::recurse(#>{e::DB.one}#->project(~[i:x|0, j:x|0, q:x|1.0]), r|$r",
                "  ->filter(x|$x.i < $steps)",
                node(),
                "  ->project(~[i:x|$x.i + 1, j:x|$x.kk + $x.b->toOne(), c:x|($x.q * $x.disc) * " + PROB + "])",
                "  ->groupBy(~[i, j], ~q:x|$x.c:y|$y->plus()));",
                "let lay = $fwd->filter(x|$x.i < $steps)",
                "  ->extend(~xx:x|$x.j->toFloat() * if($x.i == 0, |0.0, |$dx))",
                "  ->groupBy(~[i], ~[s:x|$x.q * exp(0.0 - ($x.xx * $dt)):y|$y->plus(), jlo:x|$x.j:y|$y->min(),"
                        + " jhi:x|$x.j:y|$y->max()])",
                "  ->project(~[li:x|$x.i, phi:x|log($x.s / exp(0.0 - (0.03 * (($x.i + 1)->toFloat() * $dt)))) / $dt,"
                        + " jlo:x|$x.jlo, jhi:x|$x.jhi]);",
                "let leaves = $fwd->filter(x|$x.i == $steps)->join(#>{e::DB.trades}#, JoinKind.INNER, {x, y|true})",
                "  ->project(~[trade:x|$x.trade, k:x|$x.k, i:x|$x.i, j:x|$x.j, b:x|100.0 * (1.0 + $x.k), o:x|0.0]);",
                "let back = meta::legend::lite::recurse($leaves, r|$r->filter(x|$x.i > 0)",
                "  ->extend(over(~trade, ~j->ascending()), ~[bdn:{p,w,r|$p->lag($r).b}, bup:{p,w,r|$p->lead($r).b},"
                        + " odn:{p,w,r|$p->lag($r).o}, oup:{p,w,r|$p->lead($r).o}])",
                "  ->lateral(t|range(-2, 3)->flatten(~d))",
                "  ->join($lay, JoinKind.INNER, {x, y|$y.li == ($x.i - 1)})",
                "  ->extend(~pj:x|$x.j + $x.d->toOne())",
                "  ->extend(~pxx:x|$x.pj->toFloat() * if($x.li == 0, |0.0, |$dx))",
                "  ->extend(~pk:x|floor((($x.pxx * $er) / $dx) + 0.5))",
                "  ->filter(x|(($x.pk == $x.j) && ($x.pj >= $x.jlo)) && ($x.pj <= $x.jhi))",
                "  ->extend(~e:x|($x.pxx * $er) - ($x.pk->toFloat() * $dx))",
                "  ->extend(~disc:x|exp(0.0 - (($x.pxx + $x.phi) * $dt)))",
                "  ->extend(~sb:x|$x.disc * (((" + p1 + " * $x.bdn->toOne()) + (" + p2 + " * $x.b)) + (" + p3
                        + " * $x.bup->toOne())))",
                "  ->extend(~so:x|$x.disc * (((" + p1 + " * $x.odn->toOne()) + (" + p2 + " * $x.o)) + (" + p3
                        + " * $x.oup->toOne())))",
                "  ->project(~[trade:x|$x.trade, k:x|$x.k, i:x|$x.li, j:x|$x.pj,",
                "    b:x|$x.sb + if((($x.li->mod($perYear) == 0) && ($x.li >= (2 * $perYear)))"
                        + " && ($x.li <= (5 * $perYear)), |100.0 * $x.k, |0.0),",
                "    o:x|if((($x.li->mod($perYear) == 0) && ($x.li >= $perYear)) && ($x.li <= (5 * $perYear)),",
                "      |max($x.so, 100.0 - $x.sb), |$x.so)]));",
                "$back->filter(x|$x.i == 0)->select(~[trade, o])->sort(~trade->ascending());}");
    }

    private static double[] expected(String file) throws Exception {
        String s = Files.readString(Path.of(System.getProperty("spike.dir"), file)).trim();
        return java.util.Arrays.stream(s.split(",")).mapToDouble(x -> Double.parseDouble(x.trim())).toArray();
    }

    private static void setup(Fixture f, int n) {
        f.execute("DROP TABLE IF EXISTS trades");
        f.execute("DROP TABLE IF EXISTS one");
        f.execute("CREATE TABLE trades (\"trade\" INTEGER NOT NULL, \"k\" DOUBLE PRECISION NOT NULL)");
        f.execute("CREATE TABLE one (\"x\" INTEGER NOT NULL)");
        f.execute("INSERT INTO one VALUES (1)");
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            rows.add("(" + i + ", " + (0.02 + 0.02 * i / Math.max(n - 1, 1)) + ")");
        }
        f.execute("INSERT INTO trades VALUES " + String.join(", ", rows));
    }

    static void run(TestBackend backend, int n, int steps, String refFile, int repeats) throws Exception {
        run(backend, n, steps, refFile, repeats, false);
    }

    static void run(TestBackend backend, int n, int steps, String refFile, int repeats, boolean fast)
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
        String label = backend.type() + (fast ? " HW fast " : " HW ") + n + " swaptions x " + steps + " steps";
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(model);
        ExecutionPlan plan;
        try {
            plan = Compiler.query(ctx, fast ? hwFast(steps) : hw(steps)).executionPlan("e::RT");
        } catch (Throwable t) {
            System.out.println("SPIKE " + label + ": PLAN REFUSED: " + t);
            return;
        }
        String sql = plan.answerSql().statement();
        try (Sessions.Session c = backend.openSession(); Fixture f = Fixture.on(c, backend.type())) {
            setup(f, n);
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
            System.out.printf(java.util.Locale.ROOT,
                    "SPIKE %s: %d chars, best %.1f ms, %d prices, max rel diff to QuantLib %.1e%n",
                    label, sql.length(), best / 1e6, lines.size(), worst);
            if (n == 5 && fast) {
                System.out.println("SQL_BEGIN\n" + sql + "\nSQL_END");
            }
        }
    }

    @Test
    void spike() throws Exception {
        if ("Postgres".equals(System.getenv("SPIKE_ONLY"))) {
            TestBackend pg = TestBackends.of(com.legend.model.ConnectionDefinition.DatabaseType.Postgres);
            run(pg, 5, 60, "hw_ref_5x60.txt", 1, true);
            return;
        }
        TestBackend duck = TestBackends.platform();
        run(duck, 5, 60, "hw_ref_5x60.txt", 1, true);
        run(duck, 100, 600, "hw_ref_100x600.txt", 2, true);
    }
}
