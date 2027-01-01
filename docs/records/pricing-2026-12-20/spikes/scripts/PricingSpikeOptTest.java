package com.legend.integration;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.executionplan.ExecutionPlan;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testcases.PlanCases;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static com.legend.integration.PricingSpikeLrTest.DAYS;
import static com.legend.integration.PricingSpikeLrTest.INDICES;
import static com.legend.integration.PricingSpikeLrTest.MONTHS;
import static com.legend.integration.PricingSpikeLrTest.adj;
import static com.legend.integration.PricingSpikeLrTest.bd;
import static com.legend.integration.PricingSpikeLrTest.df;
import static com.legend.integration.PricingSpikeLrTest.pick;

/** SPIKE (2026-12-21, pricing spike 4, not for main): options priced by the database through lite's erf (PR #107),
 *  against QuantLib (opt_ref.py), on the linear-rates spike's calendars, schedules and curves. FX options
 *  (Garman-Kohlhagen), caps and floors on E3M (Black and Bachelier, caplet by caplet) and European swaptions on E3M
 *  swaps (Black and Bachelier, physical settlement): each product writes rows of (forward, strike, call or put, standard
 *  deviation, scale, model), and one step prices every row, N(x) = (1 + erf(x / sqrt 2)) / 2. Reports only. */
class PricingSpikeOptTest {

    static final String OPT_TABLES = """
              Table spots ( "pair" VARCHAR(10) NOT NULL, "spot" DOUBLE NOT NULL )
              Table fxo ( "trade" INTEGER NOT NULL, "pair" VARCHAR(10) NOT NULL, "fcurve" VARCHAR(10) NOT NULL,
                "dcurve" VARCHAR(10) NOT NULL, "expiry" DATE NOT NULL, "k" DOUBLE NOT NULL, "w" INTEGER NOT NULL,
                "notional" DOUBLE NOT NULL, "vol" DOUBLE NOT NULL )
              Table caps ( "trade" INTEGER NOT NULL, "k" DOUBLE NOT NULL, "w" INTEGER NOT NULL, "vol" DOUBLE NOT NULL,
                "model" VARCHAR(2) NOT NULL )
              Table swaptions ( "trade" INTEGER NOT NULL, "expiry" DATE NOT NULL, "k" DOUBLE NOT NULL, "w" INTEGER NOT NULL,
                "vol" DOUBLE NOT NULL, "model" VARCHAR(2) NOT NULL )
            """;

    static final String[] OPT_DDL = {
            "CREATE TABLE spots (\"pair\" VARCHAR(10) NOT NULL, \"spot\" DOUBLE NOT NULL)",
            "CREATE TABLE fxo (\"trade\" INTEGER NOT NULL, \"pair\" VARCHAR(10) NOT NULL, \"fcurve\" VARCHAR(10) NOT NULL,"
                    + " \"dcurve\" VARCHAR(10) NOT NULL, \"expiry\" DATE NOT NULL, \"k\" DOUBLE NOT NULL, \"w\" INTEGER NOT NULL,"
                    + " \"notional\" DOUBLE NOT NULL, \"vol\" DOUBLE NOT NULL)",
            "CREATE TABLE caps (\"trade\" INTEGER NOT NULL, \"k\" DOUBLE NOT NULL, \"w\" INTEGER NOT NULL,"
                    + " \"vol\" DOUBLE NOT NULL, \"model\" VARCHAR(2) NOT NULL)",
            "CREATE TABLE swaptions (\"trade\" INTEGER NOT NULL, \"expiry\" DATE NOT NULL, \"k\" DOUBLE NOT NULL,"
                    + " \"w\" INTEGER NOT NULL, \"vol\" DOUBLE NOT NULL, \"model\" VARCHAR(2) NOT NULL)",
    };

    static String store() {
        String s = PricingSpikeLrTest.STORE;
        int end = s.lastIndexOf(')');
        return s.substring(0, end) + OPT_TABLES + s.substring(end);
    }

    /** A year fraction from the valuation date, ACT/365F, the vols' day count. */
    static String tvd(String date) {
        return "(dateDiff($vd, $x." + date + ", " + DAYS + ")->toFloat() / 365.0)";
    }

    /** The options: each product's rows of (trade, forward f, strike k, w = 1 call or -1 put, standard deviation sd,
     *  scale sc, model LN or N), then one pricing step. */
    static String libOpt() {
        return String.join("",
                // every term-rate coupon with its forward on the index's own dates, its fixing date (two index
                // business days before the start: QuantLib's advance, Preceding from a holiday) and its payment's
                // discount factor
                "let ibf = $cp->filter(x|$x.kind == 'IBOR')->join(" + INDICES + ", JoinKind.INNER, {a,b|$a.idx == $b.ix})\n",
                adj("ici", "s", "i", "fol", "bk", "biz"),
                "  ->extend(~v:x|$x.i_fol)\n",
                "  ->extend(~v3:x|adjust($x.v, $x.tenor, " + MONTHS + "))\n",
                adj("ici", "v", "j", "beom"),
                adj("ici", "v3", "m", "fol", "pre", "mf", "eomb"),
                "  ->extend(~mat:x|if(($x.ieom == 1) && ($x.j_beom == 1), |$x.m_eomb, |" + pick("ibdc", "m") + "))\n",
                bd("(($a.i_bk - 1) - $a.i_biz)", "fixd"),
                df("pcid", "v", "qv"),
                df("pcid", "mat", "qm"),
                df("dcid", "pay", "qp"),
                "  ->filter(x|$x.pay > $vd)\n",
                "  ->project(~[trade:x|$x.st, s:x|$x.s, e:x|$x.e, pay:x|$x.pay, fixd:x|$x.fixd, nyf:x|$x.notional * $x.yf,"
                        + " qp:x|$x.qp,\n",
                "     fwd:x|(($x.qv / $x.qm) - 1.0) / (dateDiff($x.v, $x.mat, " + DAYS + ")->toFloat() / 360.0)]);\n",
                // FX options: the forward from the spot and the two currencies' discount factors to the expiry
                "let fxr = #>{e::DB.fxo}#\n",
                "  ->join(#>{e::DB.spots}#->project(~[sp:x|$x.pair, spot:x|$x.spot]), JoinKind.INNER, {a,b|$a.pair == $b.sp})\n",
                "  ->join(#>{e::DB.curves}#->project(~[fcn:x|$x.curve, fcid:x|$x.cid]), JoinKind.INNER, {a,b|$a.fcurve == $b.fcn})\n",
                "  ->join(#>{e::DB.curves}#->project(~[dcn:x|$x.curve, dcid:x|$x.cid]), JoinKind.INNER, {a,b|$a.dcurve == $b.dcn})\n",
                df("fcid", "expiry", "qf"),
                df("dcid", "expiry", "qd"),
                "  ->project(~[trade:x|$x.trade, f:x|($x.spot * $x.qf) / $x.qd, k:x|$x.k, w:x|$x.w->toFloat(),"
                        + " sd:x|$x.vol * sqrt(" + tvd("expiry") + "), sc:x|$x.notional * $x.qd, model:x|'LN']);\n",
                // caps and floors: one row a caplet, the time to its fixing date
                "let cl = $ibf->join(#>{e::DB.caps}#->project(~[ct:x|$x.trade, ck:x|$x.k, cw:x|$x.w, cvol:x|$x.vol,"
                        + " cm:x|$x.model]), JoinKind.INNER, {a,b|$a.trade == $b.ct})\n",
                "  ->project(~[trade:x|$x.trade, f:x|$x.fwd, k:x|$x.ck, w:x|$x.cw->toFloat(), sd:x|$x.cvol * sqrt("
                        + tvd("fixd") + "), sc:x|$x.nyf * $x.qp, model:x|$x.cm]);\n",
                // swaptions: the annuity of the fixed leg, the forward swap rate from the floating leg
                "let ann = $cp->filter(x|$x.kind == 'FIXED')" + df("dcid", "pay", "qa"),
                "  ->filter(x|$x.pay > $vd)->groupBy(~[st], ~[ann:x|($x.notional * $x.yf) * $x.qa:y|$y->plus()]);\n",
                "let flt = $ibf->groupBy(~[trade], ~[fpv:x|($x.nyf * $x.fwd) * $x.qp:y|$y->plus()]);\n",
                "let swo = #>{e::DB.swaptions}#->join($ann, JoinKind.INNER, {a,b|$a.trade == $b.st})\n",
                "  ->join($flt->project(~[ft:x|$x.trade, fpv:x|$x.fpv]), JoinKind.INNER, {a,b|$a.trade == $b.ft})\n",
                "  ->project(~[trade:x|$x.trade, f:x|$x.fpv / $x.ann, k:x|$x.k, w:x|$x.w->toFloat(), sd:x|$x.vol * sqrt("
                        + tvd("expiry") + "), sc:x|$x.ann, model:x|$x.model]);\n",
                // one pricing step for every row: Black (LN) or Bachelier (N), N(x) = (1 + erf(x / sqrt 2)) / 2
                "let opt = $fxr->concatenate($cl)->concatenate($swo)\n",
                "  ->extend(~a1:x|if($x.model == 'LN', |($x.w * (log($x.f / $x.k) + ((0.5 * $x.sd) * $x.sd))) / $x.sd,"
                        + " |($x.w * ($x.f - $x.k)) / $x.sd))\n",
                "  ->extend(~a2:x|if($x.model == 'LN', |$x.a1 - ($x.w * $x.sd), |$x.a1))\n",
                "union".equals(System.getenv("SPIKE_ERF_STEP"))
                        // erf written once: each option row is one or two terms c N(a) + z (Black: sc w f N(a1) and
                        // -sc w k N(a2); Bachelier: sc w (f - k) N(a1) + sc sd n(a1)), stacked, so erf's argument is a
                        // column of the stack
                        ? ";\nlet terms = $opt->project(~[trade:x|$x.trade, c:x|if($x.model == 'LN', |($x.sc * $x.w) * $x.f,"
                                + " |($x.sc * $x.w) * ($x.f - $x.k)), u:x|$x.a1 * 0.7071067811865476,\n"
                                + "     z:x|if($x.model == 'LN', |0.0, |($x.sc * $x.sd) * (exp((0.0 - 0.5) * ($x.a1 * $x.a1))"
                                + " * 0.3989422804014327))])\n"
                                + "  ->concatenate($opt->filter(x|$x.model == 'LN')->project(~[trade:x|$x.trade,"
                                + " c:x|(0.0 - ($x.sc * $x.w)) * $x.k, u:x|$x.a2 * 0.7071067811865476, z:x|0.0]));\n"
                                + "let val = $terms->project(~[trade:x|$x.trade, pv:x|($x.c * (0.5 * (1.0 + erf($x.u)))) + $x.z]);\n"
                        : "  ->extend(~[u1:x|$x.a1 * 0.7071067811865476, u2:x|$x.a2 * 0.7071067811865476]);\n"
                                + "let val = $opt" + boundary() + "->project(~[trade:x|$x.trade,"
                                + " pv:x|if($x.model == 'LN',\n"
                                + "     |($x.sc * $x.w) * (($x.f * (0.5 * (1.0 + erf($x.u1)))) - ($x.k * (0.5 * (1.0 + erf($x.u2))))),\n"
                                + "     |$x.sc * ((($x.w * ($x.f - $x.k)) * (0.5 * (1.0 + erf($x.u1)))) + ($x.sd * (exp((0.0 - 0.5)"
                                + " * ($x.a1 * $x.a1)) * 0.3989422804014327))))]);\n");
    }

    /** What stands between computing erf's argument and calling erf (SPIKE_ERF_STEP): distinct(), which makes the
     *  argument a column of a query below (the default: Snowflake and Databricks refuse erf of anything else); nothing
     *  (none: lite fuses the steps, and erf's argument is an expression); or union: erf written once, over a stack of
     *  terms. */
    static String boundary() {
        return "none".equals(System.getenv("SPIKE_ERF_STEP")) ? "" : "->distinct()";
    }

    static String erfStep() {
        String b = System.getenv("SPIKE_ERF_STEP");
        return b == null ? "distinct" : b;
    }

    /** Every let the queries share; with SPIKE_REF=staged the calendars and the grid are the reference tables the
     *  linear-rates spike stages (PricingSpikeLrTest.stage), not lets. */
    static String lib() {
        return PricingSpikeLrTest.STAGED
                ? "let vd = %2026-12-21;\nlet bd = #>{e::DB.bdt}#;\nlet adj = #>{e::DB.adjt}#;\nlet grid = #>{e::DB.gridt}#;\n"
                        + PricingSpikeLrTest.libLegs() + libOpt()
                : PricingSpikeLrTest.libCal() + PricingSpikeLrTest.libLegs() + PricingSpikeLrTest.libCurve() + libOpt();
    }

    static String npvQuery() {
        return "{|" + lib() + "$val->groupBy(~[trade], ~[npv:x|$x.pv:y|$y->plus()])->sort(~trade->ascending());}";
    }

    static String capletQuery() {
        return "{|" + lib() + "$ibf->join(#>{e::DB.caps}#->project(~[ct:x|$x.trade]), JoinKind.INNER, {a,b|$a.trade == $b.ct})"
                + "->project(~[trade:x|$x.trade, fixd:x|$x.fixd, s:x|$x.s, e:x|$x.e, pay:x|$x.pay, fwd:x|$x.fwd])"
                + "->sort([~trade->ascending(), ~s->ascending()]);}";
    }

    static String swaptionQuery() {
        return "{|" + lib() + "$swo->project(~[trade:x|$x.trade, ann:x|$x.sc, f:x|$x.f])->sort(~trade->ascending());}";
    }

    static String model(String connectionBody) {
        return store() + """
                ###Connection
                RelationalDatabaseConnection e::Conn
                {
                  store: e::DB;
                  %s
                }
                ###Runtime
                Runtime e::RT { mappings: [ ]; connections: [ e::DB: [ c: e::Conn ] ]; }
                """.formatted(connectionBody);
    }

    record Plans(ExecutionPlan npv, ExecutionPlan caplets, ExecutionPlan swaptions) {
    }

    static Plans plans(String connectionBody) {
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(model(connectionBody));
        return new Plans(Compiler.query(ctx, npvQuery()).executionPlan("e::RT"),
                Compiler.query(ctx, capletQuery()).executionPlan("e::RT"),
                Compiler.query(ctx, swaptionQuery()).executionPlan("e::RT"));
    }

    static void setUp(Fixture f, DatabaseType type) throws Exception {
        PricingSpikeLrTest.setUp(f, type);
        for (String t : new String[] {"spots", "fxo", "caps", "swaptions"}) {
            f.execute("DROP TABLE IF EXISTS " + t);
        }
        for (String d : OPT_DDL) {
            f.execute(PricingSpikeLrTest.ddl(d, type));
        }
        f.execute("DELETE FROM legs");
        f.execute("DELETE FROM fras");
        f.execute("DELETE FROM deposits");
        for (String line : Files.readAllLines(PricingSpikeLrTest.dir().resolve("opt_data.sql"))) {
            String st = line.trim();
            if (!st.isEmpty()) {
                f.execute(st.substring(0, st.length() - 1));
            }
        }
        for (String t : new String[] {"legs", "fxo", "caps", "swaptions"}) {
            f.execute("DROP TABLE IF EXISTS " + t + "_base");
            f.execute("CREATE TABLE " + t + "_base AS SELECT * FROM " + t);
        }
    }

    /** The scaled book: copies g = 0 .. copies - 1 of the base book, those whose g mod shards is shard (opt_ref.py's
     *  shifted: trade + 1000 g; dates + (g mod 97) days; FX strikes times 1 + (g mod 7) / 64; cap and swaption strikes,
     *  and the swaption's fixed rate, + (g mod 11) * 2^-14; notionals times 1 + (g mod 5) / 8; vols times
     *  1 + (g mod 11) / 32). Copy 0 is the base book. */
    static void scaleBook(Fixture f, DatabaseType type, int copies, int shards, int shard) {
        boolean sf = type == DatabaseType.Snowflake;
        boolean dbx = type == DatabaseType.Databricks;
        if (!sf && !dbx && type != DatabaseType.DuckDB) {
            throw new IllegalStateException("no scaled option book on " + type);
        }
        java.util.function.Function<String, String> q = c -> dbx ? "`" + c + "`" : "\"" + c + "\"";
        java.util.function.IntFunction<String> mod = b -> sf ? "MOD(g, " + b + ")" : "(g % " + b + ")";
        java.util.function.Function<String, String> dbl = x -> "CAST(" + x + " AS DOUBLE)";
        java.util.function.Function<String, String> day = c -> sf ? "DATEADD(day, MOD(g, 97), " + q.apply(c) + ")"
                : dbx ? "date_add(" + q.apply(c) + ", CAST(g % 97 AS INT))" : q.apply(c) + " + CAST(g % 97 AS INTEGER)";
        String gen = sf ? " (SELECT ROW_NUMBER() OVER (ORDER BY SEQ4()) - 1 AS g FROM TABLE(GENERATOR(ROWCOUNT => " + copies
                + "))) gen WHERE MOD(g, " + shards + ") = " + shard
                : dbx ? " (SELECT id AS g FROM range(0, " + copies + ")) gen WHERE g % " + shards + " = " + shard
                : " range(0, " + copies + ") gen(g) WHERE g % " + shards + " = " + shard;
        String join = dbx ? " CROSS JOIN" : ",";
        String trade = "CAST(" + q.apply("trade") + " + 1000 * g AS INT)";
        String nf = "(1 + " + dbl.apply(mod.apply(5)) + " * " + dbl.apply("0.125") + ")";
        String vf = "(1 + " + dbl.apply(mod.apply(11)) + " * " + dbl.apply("0.03125") + ")";
        String kf = dbl.apply(mod.apply(11)) + " * " + dbl.apply("0.00006103515625");
        for (String t : new String[] {"legs", "fxo", "caps", "swaptions"}) {
            f.execute("DELETE FROM " + t);
        }
        f.execute("INSERT INTO fxo SELECT " + trade + ", " + q.apply("pair") + ", " + q.apply("fcurve") + ", " + q.apply("dcurve")
                + ", " + day.apply("expiry") + ", " + q.apply("k") + " * (1 + " + dbl.apply(mod.apply(7)) + " * "
                + dbl.apply("0.015625") + "), " + q.apply("w") + ", " + q.apply("notional") + " * " + nf + ", " + q.apply("vol")
                + " * " + vf + " FROM fxo_base" + join + gen);
        f.execute("INSERT INTO caps SELECT " + trade + ", " + q.apply("k") + " + " + kf + ", " + q.apply("w") + ", "
                + q.apply("vol") + " * " + vf + ", " + q.apply("model") + " FROM caps_base" + join + gen);
        f.execute("INSERT INTO swaptions SELECT " + trade + ", " + day.apply("expiry") + ", " + q.apply("k") + " + " + kf + ", "
                + q.apply("w") + ", " + q.apply("vol") + " * " + vf + ", " + q.apply("model") + " FROM swaptions_base" + join + gen);
        f.execute("INSERT INTO legs SELECT " + trade + ", " + q.apply("leg") + ", " + q.apply("dir") + ", " + q.apply("kind") + ", "
                + q.apply("ccy") + ", " + q.apply("notional") + " * " + nf + ", " + day.apply("start_d") + ", " + day.apply("end_d")
                + ", " + q.apply("months") + ", " + q.apply("cal") + ", " + q.apply("bdc") + ", " + q.apply("eom") + ", "
                + q.apply("paycal") + ", " + q.apply("paylag") + ", " + q.apply("dc") + ", CASE WHEN " + q.apply("kind")
                + " = 'FIXED' THEN " + q.apply("rate") + " + " + kf + " ELSE " + q.apply("rate") + " END, " + q.apply("idx") + ", "
                + q.apply("lookback") + ", " + q.apply("lockout") + ", " + q.apply("shift") + " FROM legs_base" + join + gen);
    }

    /** QuantLib's NPVs: the base book (linear zero rates, a flat forward) and the scaled book's copies it priced. */
    static Map<Integer, Double> scaledRefs() throws Exception {
        Map<Integer, Double> m = new HashMap<>();
        for (String l : Files.readAllLines(PricingSpikeLrTest.dir().resolve("opt_expected.txt"))) {
            String[] q = l.split(",");
            if (q.length == 4 && q[0].equals("LINEAR_ZERO") && q[1].equals("FLAT_FWD")) {
                m.put(Integer.parseInt(q[2]), Double.parseDouble(q[3]));
            }
        }
        for (String l : Files.readAllLines(PricingSpikeLrTest.dir().resolve("opt_scaled_expected.txt"))) {
            if (!l.isBlank()) {
                String[] q = l.split(",");
                m.put(Integer.parseInt(q[0]), Double.parseDouble(q[1]));
            }
        }
        return m;
    }

    /** The answer's options QuantLib priced, and the worst difference: absolute, and relative to the option's value
     *  where it is worth at least 1 (a currency unit, on notionals of 5 million to 25 million). */
    static String vsQuantLib(Map<Integer, Double> lite, Map<Integer, Double> refs) {
        int n = 0;
        double worst = 0;
        double worstRel = 0;
        String where = "";
        for (Map.Entry<Integer, Double> e : refs.entrySet()) {
            Double v = lite.get(e.getKey());
            if (v != null) {
                n++;
                double d = Math.abs(v - e.getValue());
                worst = Math.max(worst, d);
                double rel = d / Math.max(1.0, Math.abs(e.getValue()));
                if (rel > worstRel) {
                    worstRel = rel;
                    where = e.getKey() + " (QuantLib " + e.getValue() + ")";
                }
            }
        }
        return String.format(Locale.ROOT, "%d options against QuantLib, worst |diff| %.2e, worst relative to max(1, |value|)"
                + " %.1e at %s", n, worst, worstRel, where);
    }

    static int copies() {
        String c = System.getenv("SPIKE_COPIES");
        return c == null ? 7143 : Integer.parseInt(c);
    }

    /** The scaled book on DuckDB: one database at growing sizes, then split by copy across 2, 4 and 8 databases pricing
     *  at once (threads shared out), each answer checked against the one database's and QuantLib's. */
    static void scale() throws Exception {
        TestBackend duck = TestBackends.platform();
        Plans p = plans(duck.connectionBody());
        int copies = copies();
        Map<Integer, Double> refs = scaledRefs();
        String label = "SPIKE OPT SCALE " + duck.type() + " (erf step: " + erfStep() + ")";
        Map<Integer, Double> single = null;
        try (Sessions.Session c = duck.openSession(); Fixture f = Fixture.on(c, duck.type())) {
            setUp(f, duck.type());
            PricingSpikeLrTest.setCurves(f, "LINEAR_ZERO", "FLAT_FWD");
            for (int n : new int[] {1, copies / 100, copies / 10, copies}) {
                long t0 = System.nanoTime();
                scaleBook(f, duck.type(), n, 1, 0);
                double made = (System.nanoTime() - t0) / 1e6;
                PricingSpikeLrTest.Timed t = PricingSpikeLrTest.time(p.npv(), c, n == 1 ? 3 : 2);
                Map<Integer, Double> got = npvs(t.csv());
                System.out.printf(Locale.ROOT, "%s one DuckDB, 4 threads: %d options: best %.0f ms, %.1f us an option"
                        + " (book made in %.0f ms); %s%n", label, got.size(), t.ms(), t.ms() * 1000 / got.size(), made,
                        vsQuantLib(got, refs));
                if (n == copies) {
                    single = got;
                }
            }
        }
        for (int k : new int[] {2, 4, 8}) {
            shards(duck, p, copies, k, single, refs, label);
        }
    }

    /** The book split by copy across k DuckDBs, each its own in-memory database with max(1, 4 / k) threads, all pricing
     *  at once; the best of two waves. */
    static void shards(TestBackend duck, Plans p, int copies, int k, Map<Integer, Double> single,
            Map<Integer, Double> refs, String label) throws Exception {
        java.util.List<Sessions.Session> sessions = new java.util.ArrayList<>();
        java.util.List<Fixture> fixtures = new java.util.ArrayList<>();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(k);
        int threads = Math.max(1, 4 / k);
        try {
            for (int i = 0; i < k; i++) {
                Sessions.Session c = duck.openSession();
                sessions.add(c);
                Fixture f = Fixture.on(c, duck.type());
                fixtures.add(f);
                f.execute("SET threads = " + threads);
                f.execute("SET memory_limit = '" + Math.max(1, 10 / k) + "GB'");
                setUp(f, duck.type());
                PricingSpikeLrTest.setCurves(f, "LINEAR_ZERO", "FLAT_FWD");
                scaleBook(f, duck.type(), copies, k, i);
            }
            double bestWall = Double.MAX_VALUE;
            Map<Integer, Double> union = null;
            double[] each = null;
            for (int wave = 0; wave < 2; wave++) {
                java.util.List<java.util.concurrent.Future<PricingSpikeLrTest.Timed>> runs = new java.util.ArrayList<>();
                long t0 = System.nanoTime();
                for (int i = 0; i < k; i++) {
                    Sessions.Session c = sessions.get(i);
                    runs.add(pool.submit(() -> PricingSpikeLrTest.time(p.npv(), c, 1)));
                }
                Map<Integer, Double> u = new HashMap<>();
                double[] e = new double[k];
                for (int i = 0; i < k; i++) {
                    PricingSpikeLrTest.Timed t = runs.get(i).get();
                    e[i] = t.ms();
                    u.putAll(npvs(t.csv()));
                }
                double wall = (System.nanoTime() - t0) / 1e6;
                if (wall < bestWall) {
                    bestWall = wall;
                    union = u;
                    each = e;
                }
            }
            StringBuilder shardMs = new StringBuilder();
            for (double e : each) {
                shardMs.append(shardMs.length() == 0 ? "" : ", ").append(Math.round(e));
            }
            System.out.printf(Locale.ROOT, "%s %d DuckDBs at once, %d thread(s) each: %d options: wall %.0f ms (each shard"
                    + " %s ms); against one DuckDB: %s; %s%n", label, k, threads, union.size(), bestWall, shardMs,
                    single == null ? "(not run)" : PricingSpikeLrTest.same(union, single), vsQuantLib(union, refs));
        } finally {
            pool.shutdownNow();
            for (Fixture f : fixtures) {
                f.close();
            }
            for (Sessions.Session c : sessions) {
                c.close();
            }
        }
    }

    /** What a statement holds of erf: how many times the expansion appears, and whether any argument was bound in a
     *  scalar subquery. */
    static String erfShape(String sql) {
        int bound = sql.split("__erf_x", -1).length - 1;
        int expansions = sql.split("0\\.84375", -1).length - 1;
        return String.format(Locale.ROOT, "%d chars, erf expansions %d, arguments bound in a subquery %d", sql.length(),
                expansions, bound);
    }

    static Map<Integer, Double> npvs(String csv) {
        Map<Integer, Double> out = new HashMap<>();
        for (String[] r : PricingSpikeLrTest.rows(csv)) {
            out.put(Integer.parseInt(r[0]), Double.parseDouble(r[1]));
        }
        return out;
    }

    static final String SNOWFLAKE = "type: Snowflake;\n  specification: Snowflake { name: 'D'; account: 'a'; warehouse: 'w';"
            + " region: 'r'; };\n  auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'k';"
            + " passPhraseVaultReference: 'p'; };";
    static final String DATABRICKS = "type: Databricks;\n  specification: LocalH2 { };\n  auth: DefaultH2;";

    static void duck() throws Exception {
        TestBackend duck = TestBackends.platform();
        String label = "SPIKE OPT " + duck.type() + " (erf step: " + erfStep() + ")";
        Plans p = plans(duck.connectionBody());
        System.out.println(label + ": npv SQL " + erfShape(p.npv().answerSql().statement()));
        Map<String, Double> want = new LinkedHashMap<>();
        for (String l : Files.readAllLines(PricingSpikeLrTest.dir().resolve("opt_expected.txt"))) {
            if (!l.isBlank()) {
                String[] q = l.split(",");
                want.put(q[0] + "|" + q[1] + "|" + q[2], Double.parseDouble(q[3]));
            }
        }
        try (Sessions.Session c = duck.openSession(); Fixture f = Fixture.on(c, duck.type())) {
            setUp(f, duck.type());
            // caplet by caplet and swaption by swaption, against QuantLib
            PricingSpikeLrTest.setCurves(f, "LINEAR_ZERO", "FLAT_FWD");
            Map<String, String[]> ql = new HashMap<>();
            Map<Integer, double[]> qlSw = new HashMap<>();
            for (String l : Files.readAllLines(PricingSpikeLrTest.dir().resolve("opt_caplets.txt"))) {
                if (l.isBlank()) {
                    continue;
                }
                String[] q = l.split(",");
                if (q[1].equals("annuity")) {
                    qlSw.put(Integer.parseInt(q[0]), new double[] {Double.parseDouble(q[2]), Double.parseDouble(q[4])});
                } else {
                    ql.put(q[0] + "|" + q[2], q);
                }
            }
            String csv = PlanCases.write(p.caplets(), c, Map.of(), PlanCases.Written.CSV::writer);
            int matched = 0;
            double worstFwd = 0;
            int n = 0;
            for (String[] r : PricingSpikeLrTest.rows(csv)) {
                n++;
                String[] q = ql.get(r[0] + "|" + r[2]);
                if (q == null) {
                    System.out.println(label + " EXTRA caplet " + String.join(",", r));
                    continue;
                }
                boolean dates = r[1].equals(q[1]) && r[3].equals(q[3]) && r[4].equals(q[4]);
                double d = Math.abs(Double.parseDouble(r[5]) - Double.parseDouble(q[5]));
                worstFwd = Math.max(worstFwd, d);
                if (dates) {
                    matched++;
                } else {
                    System.out.println(label + " DIFF caplet " + String.join(",", r) + " | QuantLib " + String.join(",", q));
                }
            }
            System.out.printf(Locale.ROOT, "%s caplets: %d of %d (lite %d) with QuantLib's fixing, end and payment dates;"
                    + " forwards worst |diff| %.2e%n", label, matched, ql.size(), n, worstFwd);
            String sw = PlanCases.write(p.swaptions(), c, Map.of(), PlanCases.Written.CSV::writer);
            for (String[] r : PricingSpikeLrTest.rows(sw)) {
                double[] q = qlSw.get(Integer.parseInt(r[0]));
                System.out.printf(Locale.ROOT, "%s swaption %s: annuity lite %s QuantLib %.10f (diff %.2e); forward lite %s"
                        + " QuantLib %.15f (diff %.2e)%n", label, r[0], r[1], q[0], Double.parseDouble(r[1]) - q[0], r[2],
                        q[1], Double.parseDouble(r[2]) - q[1]);
            }
            // the NPVs, four curve set-ups
            for (String[] cfg : PricingSpikeLrTest.CONFIGS) {
                PricingSpikeLrTest.setCurves(f, cfg[0], cfg[1]);
                PricingSpikeLrTest.Timed t;
                try {
                    t = PricingSpikeLrTest.time(p.npv(), c, 3);
                } catch (Throwable e) {
                    System.out.println(label + ": RUN REFUSED: " + String.valueOf(e).lines().findFirst().orElse(""));
                    throw e;
                }
                double worst = 0;
                double worstRel = 0;
                StringBuilder detail = new StringBuilder();
                Map<Integer, Double> got = npvs(t.csv());
                for (Map.Entry<Integer, Double> e : got.entrySet()) {
                    Double w = want.get(cfg[0] + "|" + cfg[1] + "|" + e.getKey());
                    double d = w == null ? Double.NaN : e.getValue() - w;
                    worst = Math.max(worst, Math.abs(d));
                    worstRel = Math.max(worstRel, Math.abs(d) / Math.abs(w));
                    detail.append(String.format(Locale.ROOT, " %d:%.1e", e.getKey(), d));
                }
                System.out.printf(Locale.ROOT, "%s %s/%s: %d options, best %.1f ms, worst |lite - QuantLib| %.2e (relative"
                        + " %.1e);%s%n", label, cfg[0], cfg[1], got.size(), t.ms(), worst, worstRel, detail);
            }
        }
        // the plans on Snowflake and Databricks: planned only
        for (String[] other : new String[][] {{"Snowflake", SNOWFLAKE}, {"Databricks", DATABRICKS}}) {
            try {
                Plans q = plans(other[1]);
                System.out.println(label + " planned for " + other[0] + ": npv SQL " + erfShape(q.npv().answerSql()
                        .statement()));
            } catch (Throwable e) {
                System.out.println(label + " planned for " + other[0] + ": REFUSED: " + String.valueOf(e).lines()
                        .findFirst().orElse(""));
            }
        }
        if (System.getenv("SPIKE_SQL") != null) {
            System.out.println("SQL_BEGIN\n" + p.npv().answerSql().statement() + "\nSQL_END");
        }
    }

    /** The base book under the four curve set-ups, then the scaled book, on a cloud warehouse at its present size:
     *  against QuantLib and against DuckDB's answer for the whole book. The result cache is off in the session. */
    static void cloud(DatabaseType type) throws Exception {
        int copies = copies();
        Map<Integer, Double> refs = scaledRefs();
        Map<String, Double> want = new LinkedHashMap<>();
        for (String l : Files.readAllLines(PricingSpikeLrTest.dir().resolve("opt_expected.txt"))) {
            if (!l.isBlank()) {
                String[] q = l.split(",");
                want.put(q[0] + "|" + q[1] + "|" + q[2], Double.parseDouble(q[3]));
            }
        }
        TestBackend duck = TestBackends.platform();
        Map<Integer, Double> duckAnswer;
        String label = "SPIKE OPT " + type + " (erf step: " + erfStep() + (PricingSpikeLrTest.STAGED ? ", staged)" : ")");
        try (Sessions.Session c = duck.openSession(); Fixture f = Fixture.on(c, duck.type())) {
            PricingSpikeLrTest.Plans lp = PricingSpikeLrTest.plans(duck);
            setUp(f, duck.type());
            PricingSpikeLrTest.stage(f, c, lp, true);
            PricingSpikeLrTest.curves(f, c, lp, "LINEAR_ZERO", "FLAT_FWD");
            scaleBook(f, duck.type(), copies, 1, 0);
            PricingSpikeLrTest.Timed t = PricingSpikeLrTest.time(plans(duck.connectionBody()).npv(), c, 1);
            duckAnswer = npvs(t.csv());
            System.out.printf(Locale.ROOT, "%s: DuckDB's answer, %d options in %.0f ms%n", label, duckAnswer.size(), t.ms());
        }
        TestBackend backend = TestBackends.of(type);
        Plans p;
        PricingSpikeLrTest.Plans lp;
        try {
            p = plans(backend.connectionBody());
            lp = PricingSpikeLrTest.plans(backend);
        } catch (Throwable t) {
            System.out.println(label + ": PLAN REFUSED: " + t);
            return;
        }
        System.out.println(label + ": npv SQL " + erfShape(p.npv().answerSql().statement()));
        try (Sessions.Session c = type == DatabaseType.Snowflake ? backend.openWorkspaceSession() : backend.openSession();
                Fixture f = Fixture.on(c, type)) {
            String schema = null;
            try {
                if (type == DatabaseType.Databricks) {
                    schema = "lite_spike_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                    f.execute("CREATE SCHEMA " + schema);
                    f.execute("USE SCHEMA " + schema);
                }
                f.execute(type == DatabaseType.Snowflake ? "ALTER SESSION SET USE_CACHED_RESULT = FALSE"
                        : "SET use_cached_result = false");
                long t0 = System.nanoTime();
                setUp(f, type);
                PricingSpikeLrTest.stage(f, c, lp, true);
                System.out.printf(Locale.ROOT, "%s: tables made and loaded in %.0f ms%n", label, (System.nanoTime() - t0) / 1e6);
                for (String[] cfg : PricingSpikeLrTest.CONFIGS) {
                    PricingSpikeLrTest.curves(f, c, lp, cfg[0], cfg[1]);
                    PricingSpikeLrTest.Timed t;
                    try {
                        t = PricingSpikeLrTest.time(p.npv(), c, 1);
                    } catch (Throwable e) {
                        System.out.println(label + ": RUN REFUSED: " + String.valueOf(e).lines().findFirst().orElse(""));
                        throw e;
                    }
                    double worst = 0;
                    StringBuilder detail = new StringBuilder();
                    Map<Integer, Double> got = npvs(t.csv());
                    for (Map.Entry<Integer, Double> e : got.entrySet()) {
                        Double w = want.get(cfg[0] + "|" + cfg[1] + "|" + e.getKey());
                        double d = w == null ? Double.NaN : e.getValue() - w;
                        worst = Math.max(worst, Math.abs(d));
                        detail.append(String.format(Locale.ROOT, " %d:%.1e", e.getKey(), d));
                    }
                    System.out.printf(Locale.ROOT, "%s %s/%s: %d options in %.0f ms, worst |lite - QuantLib| %.2e;%s%n", label,
                            cfg[0], cfg[1], got.size(), t.ms(), worst, detail);
                }
                PricingSpikeLrTest.curves(f, c, lp, "LINEAR_ZERO", "FLAT_FWD");
                t0 = System.nanoTime();
                scaleBook(f, type, copies, 1, 0);
                System.out.printf(Locale.ROOT, "%s: the scaled book made in %.0f ms%n", label, (System.nanoTime() - t0) / 1e6);
                for (int run = 1; run <= 2; run++) {
                    PricingSpikeLrTest.Timed t;
                    try {
                        t = PricingSpikeLrTest.time(p.npv(), c, 1);
                    } catch (Throwable e) {
                        System.out.println(label + ": SCALED RUN REFUSED: " + String.valueOf(e).lines().findFirst().orElse(""));
                        throw e;
                    }
                    Map<Integer, Double> got = npvs(t.csv());
                    System.out.printf(Locale.ROOT, "%s scaled book, run %d: %d options in %.0f ms, %.1f us an option; %s;"
                            + " against DuckDB: %s%n", label, run, got.size(), t.ms(), t.ms() * 1000 / got.size(),
                            vsQuantLib(got, refs), PricingSpikeLrTest.same(got, duckAnswer));
                }
            } finally {
                if (schema != null) {
                    f.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
                }
            }
        }
    }

    @Test
    void spike() throws Exception {
        String only = System.getenv("SPIKE_ONLY");
        if (only == null) {
            duck();
            return;
        }
        switch (only) {
            case "Scale" -> scale();
            case "Snowflake" -> cloud(DatabaseType.Snowflake);
            case "Databricks" -> cloud(DatabaseType.Databricks);
            default -> throw new IllegalStateException("SPIKE_ONLY is unset (DuckDB), Scale, Snowflake or Databricks, not "
                    + only);
        }
    }
}
