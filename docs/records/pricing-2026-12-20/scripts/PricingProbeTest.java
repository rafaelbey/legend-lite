package com.legend.integration;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.executionplan.ExecutionPlan;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testcases.PlanCases;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** RECORD (2026-12-20, docs/records/pricing-2026-12-20): the pricing prototypes' shapes written in Pure, planned by
 *  lite, beside the hand-written SQL on the same tables; {@code variants} plans each again with its join keys read
 *  by {@code toOne()} and with its casts to DOUBLE dropped. It reports; it asserts nothing. Kept as a record and
 *  built by no target: to run it, copy it and {@code PricingProbeSql} into
 *  core/src/test/java/com/legend/integration/ and add the target the record's README gives. */
class PricingProbeTest {

    private static final String STORE = """
            ###Relational
            Database e::DB
            (
              Table cf ( "trade_id" INTEGER, "kind" VARCHAR(8), "s" DATE, "e" DATE, "coef" DOUBLE )
              Table knot ( "curve" VARCHAR(8), "k" INTEGER, "t" DOUBLE, "y" DOUBLE )
              Table wt ( "curve" VARCHAR(8), "d" DATE, "k" INTEGER, "w" DOUBLE )
              Table quotes ( "curve_id" INTEGER, "k" INTEGER, "s" DOUBLE )
              Table ps ( "k" INTEGER, "t_prev" DOUBLE, "t_k" DOUBLE, "a1" DOUBLE, "w1" DOUBLE, "a2" DOUBLE, "w2" DOUBLE, "a3" DOUBLE, "w3" DOUBLE, "a4" DOUBLE, "w4" DOUBLE, "a5" DOUBLE, "w5" DOUBLE )
            )
            """;

    private static final String JK = "meta::pure::functions::relation::JoinKind.";
    private static final String DAYS = "meta::pure::functions::date::DurationUnit.DAYS";

    /** The static half computed from dates alone (cold): the needed dates, the curve's segments, the weights. */
    private static final String WT_COLD = String.join("\n",
            "let ref = %2025-01-15;",
            "let need = $cf->select(~[e])->rename(~e, ~d)->extend(~curve:x|'OIS')",
            "  ->concatenate($cf->filter(x|$x.kind == 'FLT')->select(~[s])->rename(~s, ~d)->extend(~curve:x|'TERM'))",
            "  ->concatenate($cf->filter(x|$x.kind == 'FLT')->select(~[e])->rename(~e, ~d)->extend(~curve:x|'TERM'))",
            "  ->distinct();",
            "let seg = #>{e::DB.knot}#->extend(over(~curve, [~k->ascending()]), ~t0:{p,f,r|$p->lag($r).t})",
            "  ->filter(x|$x.t0->isNotEmpty())->select(~[curve, k, t0, t])->rename(~curve, ~sc);",
            "let wt = $need->extend(~td:x|dateDiff($ref, $x.d->toOne(), " + DAYS + ") / 365.0)",
            "  ->join($seg, " + JK + "INNER, {a,b|($a.curve == $b.sc->toOne()) && ($a.td > $b.t0->toOne()) && ($a.td <= $b.t->toOne())})",
            "  ->extend(~w:x|($x.td - $x.t0->toOne()) / ($x.t->toOne() - $x.t0->toOne()))",
            "  ->select(~[curve, d, k, w]);");

    /** The static half read from its table (warm), as the hand-written SQL reads it. */
    private static final String WT_WARM = "let wt = #>{e::DB.wt}#;";

    /** The discount factors each needed date reads, the pivot by date, and the cashflows priced against them. */
    private static final String DFS = String.join("\n",
            "let kn = #>{e::DB.knot}#;",
            "let dfx = $wt->join($kn->select(~[curve, k, y])->rename(~curve, ~lc)->rename(~k, ~lk)->rename(~y, ~ly), " + JK
                    + "INNER, {a,b|($a.curve->toOne() == $b.lc->toOne()) && ($b.lk->toOne() == ($a.k->toOne() - 1))})",
            "  ->join($kn->select(~[curve, k, y])->rename(~curve, ~hc)->rename(~k, ~hk)->rename(~y, ~hy), " + JK
                    + "INNER, {a,b|($a.curve->toOne() == $b.hc->toOne()) && ($b.hk->toOne() == $a.k->toOne())})",
            "  ->extend(~p:x|exp(0.0 - ($x.ly->toOne() + ($x.w->toOne() * ($x.hy->toOne() - $x.ly->toOne())))))",
            "  ->select(~[curve, d, k, w, p]);",
            "let dd = $dfx->groupBy(~[d], ~[po:x|if($x.curve == 'OIS', |$x.p, |[]):y|$y->max(), pt:x|if($x.curve == 'TERM', |$x.p, |[]):y|$y->max()]);",
            "let priced = $cf->extend(~alpha:x|dateDiff($x.s->toOne(), $x.e->toOne(), " + DAYS + ") / 365.0)",
            "  ->join($dd->rename(~d, ~de)->rename(~po, ~pd)->rename(~pt, ~pe), " + JK + "INNER, {a,b|$a.e == $b.de})",
            "  ->join($dd->rename(~d, ~ds)->rename(~po, ~pso)->rename(~pt, ~ps), " + JK + "LEFT, {a,b|$a.s == $b.ds});");

    private static String pv(String wt) {
        return "{|let cf = #>{e::DB.cf}#;\n" + wt + "\n" + DFS + "\n"
                + "$priced->extend(~v:x|if($x.kind == 'FIX', |($x.coef->toOne() * $x.alpha) * $x.pd->toOne(),"
                + " |($x.coef->toOne() * (($x.ps->toOne() / $x.pe->toOne()) - 1.0)) * $x.pd->toOne()))\n"
                + "  ->groupBy(~[trade_id], ~[pv:x|$x.v:y|$y->sum()]);}";
    }

    private static final String ADJ = "{|let cf = #>{e::DB.cf}#;\n" + WT_WARM + "\n" + DFS + "\n"
            + "let dsens = $priced->extend(~[curve:x|'OIS', d:x|$x.e, g:x|if($x.kind == 'FIX', |$x.coef->toOne() * $x.alpha,"
            + " |$x.coef->toOne() * (($x.ps->toOne() / $x.pe->toOne()) - 1.0))])->select(~[curve, d, g])\n"
            + "  ->concatenate($priced->filter(x|$x.kind == 'FLT')->extend(~[curve:x|'TERM', d:x|$x.s,"
            + " g:x|($x.coef->toOne() * $x.pd->toOne()) / $x.pe->toOne()])->select(~[curve, d, g]))\n"
            + "  ->concatenate($priced->filter(x|$x.kind == 'FLT')->extend(~[curve:x|'TERM', d:x|$x.e,"
            + " g:x|((0.0 - $x.coef->toOne()) * ($x.pd->toOne() * $x.ps->toOne())) / ($x.pe->toOne() * $x.pe->toOne())])"
            + "->select(~[curve, d, g]));\n"
            + "let book = $dsens->groupBy(~[curve, d], ~[g:x|$x.g:y|$y->sum()]);\n"
            + "let wts = $dfx->extend(~[knot:x|$x.k->toOne(), dp:x|(0.0 - $x.p) * $x.w->toOne()])->select(~[curve, d, knot, dp])\n"
            + "  ->concatenate($dfx->filter(x|$x.k->toOne() > 1)->extend(~[knot:x|$x.k->toOne() - 1, dp:x|(0.0 - $x.p) * (1.0 - $x.w->toOne())])"
            + "->select(~[curve, d, knot, dp]));\n"
            + "$book->join($wts->rename(~curve, ~wc)->rename(~d, ~wd), " + JK + "INNER, {a,b|($a.curve == $b.wc->toOne()) && ($a.d == $b.wd)})\n"
            + "  ->extend(~gd:x|$x.g->toOne() * $x.dp)->groupBy(~[curve, knot], ~[delta:x|$x.gd:y|$y->sum()]);}";

    private static String sax(String x) {
        List<String> t = new ArrayList<>();
        for (int j = 1; j <= 5; j++) {
            t.add("($x.a" + j + "->toOne() * pow(" + x + ", $x.w" + j + "->toOne())->toFloat())");
        }
        return String.join(" + ", t);
    }

    private static String dsax() {
        List<String> t = new ArrayList<>();
        for (int j = 1; j <= 5; j++) {
            t.add("(($x.a" + j + "->toOne() * $x.w" + j + "->toOne()) * pow($x.bx, $x.w" + j + "->toOne() - 1.0)->toFloat())");
        }
        return String.join(" + ", t);
    }

    private static final String BOOT = "{|let q = #>{e::DB.quotes}#;\n"
            + "let ps = #>{e::DB.ps}#;\n"
            + "let base = $q->filter(x|$x.k == 1)->join($ps->rename(~k, ~pk), " + JK + "INNER, {a,b|$b.pk == $a.k})\n"
            + "  ->extend(~[bc:x|$x.curve_id->toOne(), bk:x|1, pp:x|1.0, ap:x|0.0, bx:x|exp(0.0 - ($x.s->toOne() * $x.t_k->toOne())), it:x|0])\n"
            + "  ->select(~[bc, bk, pp, ap, bx, it]);\n"
            + "let w = meta::legend::lite::recurse($base, r|$r->filter(x|($x.bk <= 15) && ($x.it < 50))\n"
            + "  ->join($q->rename(~curve_id, ~qc)->rename(~k, ~qk), " + JK + "INNER, {a,b|($a.bc == $b.qc->toOne()) && ($a.bk == $b.qk->toOne())})\n"
            + "  ->join($ps->rename(~k, ~pk), " + JK + "INNER, {a,b|$a.bk == $b.pk->toOne()})\n"
            + "  ->extend(~sax:x|" + sax("$x.bx") + ")\n"
            + "  ->extend(~dsax:x|" + dsax() + ")\n"
            + "  ->extend(~stp:x|((($x.s->toOne() * $x.ap) + (($x.s->toOne() * $x.pp) * $x.sax)) + (($x.pp * $x.bx) - 1.0))"
            + " / ((($x.s->toOne() * $x.pp) * $x.dsax) + $x.pp))\n"
            + "  ->extend(~xn:x|$x.bx - $x.stp)\n"
            + "  ->extend(~conv:x|abs($x.stp) <= (0.0000000000001 * $x.bx))\n"
            + "  ->extend(~saxn:x|" + sax("$x.xn") + ")\n"
            + "  ->join($q->rename(~curve_id, ~nc)->rename(~k, ~nk)->rename(~s, ~ns), " + JK
            + "LEFT, {a,b|($a.bc == $b.nc->toOne()) && ($b.nk->toOne() == ($a.bk + 1))})\n"
            + "  ->join($ps->select(~[k, t_prev, t_k])->rename(~k, ~npk)->rename(~t_prev, ~ntp)->rename(~t_k, ~ntk), " + JK
            + "LEFT, {a,b|$b.npk->toOne() == ($a.bk + 1)})\n"
            + "  ->extend(~[nbk:x|if($x.conv, |$x.bk + 1, |$x.bk), npp:x|if($x.conv, |$x.pp * $x.xn, |$x.pp),"
            + " nap:x|if($x.conv, |$x.ap + ($x.pp * $x.saxn), |$x.ap),"
            + " nbx:x|if($x.conv, |if($x.ns->isEmpty(), |1.0, |exp(0.0 - ($x.ns->toOne() * ($x.ntk->toOne() - $x.ntp->toOne())))), |$x.xn),"
            + " nit:x|if($x.conv, |0, |$x.it + 1)])\n"
            + "  ->select(~[bc, nbk, npp, nap, nbx, nit])->rename(~nbk, ~bk)->rename(~npp, ~pp)->rename(~nap, ~ap)->rename(~nbx, ~bx)"
            + "->rename(~nit, ~it));\n"
            + "$w->filter(x|($x.it == 0) && ($x.bk >= 2))->extend(~[c:x|$x.bc, k:x|$x.bk - 1, df:x|$x.pp])->select(~[c, k, df]);}";

    private static void execAll(Fixture f, String script) {
        StringBuilder cur = new StringBuilder();
        for (String line : script.split("\n")) {
            if (line.trim().startsWith("--")) {
                continue;
            }
            cur.append(line).append('\n');
            if (line.trim().endsWith(";")) {
                String st = cur.toString().trim();
                f.execute(st.substring(0, st.length() - 1));
                cur.setLength(0);
            }
        }
        if (!cur.toString().isBlank()) {
            f.execute(cur.toString().trim());
        }
    }

    private static String cell(Object o) {
        return String.valueOf(o).replace("\"", "");
    }

    private static Map<String, Double> keyed(List<List<Object>> rows, int keys) {
        Map<String, Double> m = new HashMap<>();
        for (List<Object> r : rows) {
            StringBuilder k = new StringBuilder();
            for (int i = 0; i < keys; i++) {
                k.append(cell(r.get(i))).append('|');
            }
            m.put(k.toString(), r.get(keys) == null ? null : ((Number) r.get(keys)).doubleValue());
        }
        return m;
    }

    private static Map<String, Double> keyedCsv(String csv, int keys) {
        Map<String, Double> m = new HashMap<>();
        String[] lines = csv.split("\\R");
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isEmpty()) {
                continue;
            }
            String[] c = lines[i].split(",", -1);
            StringBuilder k = new StringBuilder();
            for (int j = 0; j < keys; j++) {
                k.append(cell(c[j])).append('|');
            }
            String v = cell(c[keys]);
            m.put(k.toString(), v.isEmpty() ? null : Double.parseDouble(v));
        }
        return m;
    }

    private static void probe(String name, com.legend.compiler.element.ModelContext model, Sessions.Session c, Fixture f,
            String query, String hand, int keys) {
        System.out.println("\n================ " + name);
        ExecutionPlan plan;
        try {
            plan = Compiler.query(model, query).executionPlan("e::RT");
        } catch (Throwable t) {
            System.out.println("PLAN FAILED: " + t);
            return;
        }
        String sql = plan.answerSql().statement();
        System.out.println("lite SQL: " + sql.length() + " chars; hand-written: " + hand.length() + " chars");
        System.out.println("LITE_SQL_BEGIN\n" + sql + "\nLITE_SQL_END");
        String csv = null;
        long best = Long.MAX_VALUE;
        try {
            for (int i = 0; i < 3; i++) {
                long t0 = System.nanoTime();
                csv = PlanCases.write(plan, c, Map.of(), PlanCases.Written.CSV::writer);
                best = Math.min(best, System.nanoTime() - t0);
            }
        } catch (Throwable t) {
            System.out.println("RUN FAILED: " + t);
            return;
        }
        long bestHand = Long.MAX_VALUE;
        long bestLiteDirect = Long.MAX_VALUE;
        List<List<Object>> handRows = null;
        for (int i = 0; i < 5; i++) {
            long t0 = System.nanoTime();
            handRows = f.rows(hand);
            bestHand = Math.min(bestHand, System.nanoTime() - t0);
            t0 = System.nanoTime();
            f.rows(sql);
            bestLiteDirect = Math.min(bestLiteDirect, System.nanoTime() - t0);
        }
        System.out.printf("SAME READER (best of 5): lite's SQL %.1f ms, hand-written %.1f ms%n", bestLiteDirect / 1e6,
                bestHand / 1e6);
        Map<String, Double> got = keyedCsv(csv, keys);
        Map<String, Double> want = keyed(handRows, keys);
        double scale = 0;
        for (Double v : want.values()) {
            scale = Math.max(scale, v == null ? 0 : Math.abs(v));
        }
        double worst = 0;
        int missing = 0;
        String example = null;
        for (Map.Entry<String, Double> e : want.entrySet()) {
            Double g = got.get(e.getKey());
            if (g == null || e.getValue() == null) {
                missing++;
                if (example == null) {
                    example = e.getKey() + " hand " + e.getValue() + " lite " + g;
                }
            } else {
                worst = Math.max(worst, Math.abs(g - e.getValue()));
            }
        }
        System.out.printf("rows lite %d, hand %d, unmatched %d%s; max |lite - hand| %.3e (largest value %.3e)%n",
                got.size(), want.size(), missing, example == null ? "" : " (e.g. " + example + ")", worst, scale);
        System.out.printf("time (best of 3): lite %.1f ms, hand-written %.1f ms%n", best / 1e6, bestHand / 1e6);
    }

    /** The join keys read with toOne() on both sides, so an equality join writes a plain = (the library's convention). */
    private static String keysToOne(String q) {
        String[][] r = {
            {"{a,b|$a.e == $b.de}", "{a,b|$a.e->toOne() == $b.de->toOne()}"},
            {"{a,b|$a.s == $b.ds}", "{a,b|$a.s->toOne() == $b.ds->toOne()}"},
            {"($a.d == $b.wd)", "($a.d->toOne() == $b.wd->toOne())"},
            {"{a,b|$b.pk == $a.k}", "{a,b|$b.pk->toOne() == $a.k->toOne()}"},
        };
        for (String[] x : r) {
            q = q.replace(x[0], x[1]);
        }
        return q;
    }

    /** Every CAST(x AS DOUBLE) written as (x): an upper bound on what dropping the redundant casts could save. */
    private static String stripDoubleCasts(String sql) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < sql.length()) {
            if (sql.startsWith("CAST(", i)) {
                int depth = 0;
                int j = i + 4;
                for (; j < sql.length(); j++) {
                    char ch = sql.charAt(j);
                    if (ch == '(') {
                        depth++;
                    } else if (ch == ')') {
                        depth--;
                        if (depth == 0) {
                            break;
                        }
                    }
                }
                String inner = sql.substring(i + 5, j);
                if (inner.endsWith(" AS DOUBLE")) {
                    out.append('(').append(stripDoubleCasts(inner.substring(0, inner.length() - " AS DOUBLE".length())))
                            .append(')');
                    i = j + 1;
                    continue;
                }
            }
            out.append(sql.charAt(i));
            i++;
        }
        return out.toString();
    }

    private static long best(Fixture f, String sql, int n) {
        long b = Long.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            long t0 = System.nanoTime();
            f.rows(sql);
            b = Math.min(b, System.nanoTime() - t0);
        }
        return b;
    }

    private static String agree(Fixture f, String sql, String hand, int keys) {
        Map<String, Double> got = keyed(f.rows(sql), keys);
        Map<String, Double> want = keyed(f.rows(hand), keys);
        double worst = 0;
        int missing = 0;
        for (Map.Entry<String, Double> e : want.entrySet()) {
            Double g = got.get(e.getKey());
            if (g == null || e.getValue() == null) {
                missing++;
            } else {
                worst = Math.max(worst, Math.abs(g - e.getValue()) / Math.max(1.0, Math.abs(e.getValue())));
            }
        }
        return "rows " + got.size() + "/" + want.size() + ", unmatched " + missing + ", max rel diff "
                + String.format(java.util.Locale.ROOT, "%.1e", worst);
    }

    private static void variants(String name, com.legend.compiler.element.ModelContext model, Fixture f, String query,
            String hand, int keys) {
        System.out.println("\n================ " + name);
        String v0 = Compiler.query(model, query).executionPlan("e::RT").answerSql().statement();
        String v1 = Compiler.query(model, keysToOne(query)).executionPlan("e::RT").answerSql().statement();
        String v2 = stripDoubleCasts(v1);
        String[][] vs = {{"V0 lite as planned", v0}, {"V1 keys read with toOne() (= joins)", v1},
            {"V2 V1 with every CAST(.. AS DOUBLE) dropped", v2}, {"HAND", hand}};
        for (String[] v : vs) {
            System.out.println(v[0] + ": " + v[1].length() + " chars; IS NOT DISTINCT FROM x"
                    + (v[1].split("IS NOT DISTINCT FROM", -1).length - 1) + ", CAST x" + (v[1].split("CAST\\(", -1).length - 1)
                    + "; " + agree(f, v[1], hand, keys));
        }
        for (int round = 0; round < 2; round++) {
            StringBuilder line = new StringBuilder("round " + round + " best of 7 (ms):");
            for (String[] v : vs) {
                line.append(String.format(java.util.Locale.ROOT, "  %s %.1f", v[0].substring(0, 2), best(f, v[1], 7) / 1e6));
            }
            System.out.println(line);
        }
        if (name.startsWith("PV")) {
            System.out.println("V1_SQL_BEGIN\n" + v1 + "\nV1_SQL_END");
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
            execAll(f, PricingProbeSql.LIN_SETUP);
            execAll(f, PricingProbeSql.LIN_STATIC);
            execAll(f, PricingProbeSql.BOOT_SETUP);
            System.out.println("DuckDB " + f.value("SELECT version()") + "; cashflows " + f.value("SELECT count(*) FROM cf")
                    + "; weights " + f.value("SELECT count(*) FROM wt"));
            variants("PV, 10,000 swaps, weights read", ctx, f, pv(WT_WARM), PricingProbeSql.HAND_PV, 1);
            variants("ADJOINT BOOK", ctx, f, ADJ, PricingProbeSql.HAND_ADJ, 2);
            variants("BOOTSTRAP, 1,000 curves", ctx, f, BOOT, PricingProbeSql.HAND_BOOT, 2);
        }
    }
}
