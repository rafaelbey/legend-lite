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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** SPIKE (2026-12-21, pricing spikes, not for main): linear rates built properly, in lite's Pure, against QuantLib.
 *  Business-day calendars from holiday lists (business days numbered by a running sum, so every adjustment and
 *  every advance is an equi-join); QuantLib's backward schedule rule with end-of-month; payment lags on another
 *  calendar; five day counts; fixed, term-rate (indexed) and overnight (compounded, lookback, lockout) coupons; an
 *  FRA and a deposit; four curve set-ups (linear zero or log-linear discount factors, flat forward or flat zero after
 *  the last knot) as a daily discount-factor grid. Reports only. */
class PricingSpikeLrTest {

    static final String DAYS = "meta::pure::functions::date::DurationUnit.DAYS";
    static final String MONTHS = "meta::pure::functions::date::DurationUnit.MONTHS";

    static final String STORE = """
            ###Relational
            Database e::DB
            (
              Table cals ( "cal" VARCHAR(10) NOT NULL, "ci" INTEGER NOT NULL )
              Table holiday ( "hcal" VARCHAR(10) NOT NULL, "hd" DATE NOT NULL )
              Table knots ( "curve" VARCHAR(10) NOT NULL, "pillar" VARCHAR(5) NOT NULL, "kd" DATE NOT NULL, "z" DOUBLE NOT NULL )
              Table curves ( "curve" VARCHAR(10) NOT NULL, "cid" INTEGER NOT NULL, "interp" VARCHAR(20) NOT NULL, "extrap" VARCHAR(20) NOT NULL )
              Table legs ( "trade" INTEGER NOT NULL, "leg" INTEGER NOT NULL, "dir" INTEGER NOT NULL, "kind" VARCHAR(8) NOT NULL,
                "ccy" VARCHAR(3) NOT NULL, "notional" DOUBLE NOT NULL, "start_d" DATE NOT NULL, "end_d" DATE NOT NULL,
                "months" INTEGER NOT NULL, "cal" VARCHAR(10) NOT NULL, "bdc" VARCHAR(4) NOT NULL, "eom" INTEGER NOT NULL,
                "paycal" VARCHAR(10) NOT NULL, "paylag" INTEGER NOT NULL, "dc" VARCHAR(10) NOT NULL, "rate" DOUBLE NOT NULL,
                "idx" VARCHAR(10) NOT NULL, "lookback" INTEGER NOT NULL, "lockout" INTEGER NOT NULL, "shift" INTEGER NOT NULL )
              Table indices ( "idx" VARCHAR(10) NOT NULL, "tenor" INTEGER NOT NULL, "fixdays" INTEGER NOT NULL,
                "icl" VARCHAR(10) NOT NULL, "ibdc" VARCHAR(4) NOT NULL, "ieom" INTEGER NOT NULL, "idc" VARCHAR(10) NOT NULL,
                "pcurve" VARCHAR(10) NOT NULL )
              Table fras ( "trade" INTEGER NOT NULL, "fidx" VARCHAR(10) NOT NULL, "fv" DATE NOT NULL, "fm" DATE NOT NULL,
                "k" DOUBLE NOT NULL, "notional" DOUBLE NOT NULL, "dir" INTEGER NOT NULL )
              Table deposits ( "trade" INTEGER NOT NULL, "ccy" VARCHAR(3) NOT NULL, "notional" DOUBLE NOT NULL,
                "ds" DATE NOT NULL, "de" DATE NOT NULL, "k" DOUBLE NOT NULL, "dc" VARCHAR(10) NOT NULL )
              Table days ( "n" INTEGER NOT NULL )
              Table bdt ( "bkey" BIGINT NOT NULL, "bt" DATE NOT NULL )
              Table adjt ( "akey" BIGINT NOT NULL, "biz" INTEGER NOT NULL, "bk" BIGINT NOT NULL, "fol" DATE NOT NULL,
                "pre" DATE NOT NULL, "mf" DATE NOT NULL, "eomb" DATE NOT NULL, "beom" INTEGER NOT NULL )
              Table gridt ( "gkey" BIGINT NOT NULL, "df" DOUBLE NOT NULL )
              Table scen ( "sid" INTEGER NOT NULL, "scurve" VARCHAR(10) NOT NULL, "spillar" VARCHAR(5) NOT NULL, "dz" DOUBLE NOT NULL )
            )
            """;

    static final String[] DDL = {
            "CREATE TABLE cals (\"cal\" VARCHAR(10) NOT NULL, \"ci\" INTEGER NOT NULL)",
            "CREATE TABLE holiday (\"hcal\" VARCHAR(10) NOT NULL, \"hd\" DATE NOT NULL)",
            "CREATE TABLE knots (\"curve\" VARCHAR(10) NOT NULL, \"pillar\" VARCHAR(5) NOT NULL, \"kd\" DATE NOT NULL,"
                    + " \"z\" DOUBLE NOT NULL)",
            "CREATE TABLE curves (\"curve\" VARCHAR(10) NOT NULL, \"cid\" INTEGER NOT NULL, \"interp\" VARCHAR(20) NOT NULL,"
                    + " \"extrap\" VARCHAR(20) NOT NULL)",
            "CREATE TABLE legs (\"trade\" INTEGER NOT NULL, \"leg\" INTEGER NOT NULL, \"dir\" INTEGER NOT NULL,"
                    + " \"kind\" VARCHAR(8) NOT NULL, \"ccy\" VARCHAR(3) NOT NULL, \"notional\" DOUBLE NOT NULL,"
                    + " \"start_d\" DATE NOT NULL, \"end_d\" DATE NOT NULL, \"months\" INTEGER NOT NULL,"
                    + " \"cal\" VARCHAR(10) NOT NULL, \"bdc\" VARCHAR(4) NOT NULL, \"eom\" INTEGER NOT NULL,"
                    + " \"paycal\" VARCHAR(10) NOT NULL, \"paylag\" INTEGER NOT NULL, \"dc\" VARCHAR(10) NOT NULL,"
                    + " \"rate\" DOUBLE NOT NULL, \"idx\" VARCHAR(10) NOT NULL, \"lookback\" INTEGER NOT NULL,"
                    + " \"lockout\" INTEGER NOT NULL, \"shift\" INTEGER NOT NULL)",
            "CREATE TABLE indices (\"idx\" VARCHAR(10) NOT NULL, \"tenor\" INTEGER NOT NULL, \"fixdays\" INTEGER NOT NULL,"
                    + " \"icl\" VARCHAR(10) NOT NULL, \"ibdc\" VARCHAR(4) NOT NULL, \"ieom\" INTEGER NOT NULL,"
                    + " \"idc\" VARCHAR(10) NOT NULL, \"pcurve\" VARCHAR(10) NOT NULL)",
            "CREATE TABLE fras (\"trade\" INTEGER NOT NULL, \"fidx\" VARCHAR(10) NOT NULL, \"fv\" DATE NOT NULL,"
                    + " \"fm\" DATE NOT NULL, \"k\" DOUBLE NOT NULL, \"notional\" DOUBLE NOT NULL, \"dir\" INTEGER NOT NULL)",
            "CREATE TABLE deposits (\"trade\" INTEGER NOT NULL, \"ccy\" VARCHAR(3) NOT NULL, \"notional\" DOUBLE NOT NULL,"
                    + " \"ds\" DATE NOT NULL, \"de\" DATE NOT NULL, \"k\" DOUBLE NOT NULL, \"dc\" VARCHAR(10) NOT NULL)",
            "CREATE TABLE days (\"n\" INTEGER NOT NULL)",
            "CREATE TABLE scen (\"sid\" INTEGER NOT NULL, \"scurve\" VARCHAR(10) NOT NULL, \"spillar\" VARCHAR(5) NOT NULL,"
                    + " \"dz\" DOUBLE NOT NULL)",
    };

    static final String[] TABLES = {"cals", "holiday", "knots", "curves", "legs", "indices", "fras", "deposits",
            "legs_base", "days", "bdt", "adjt", "gridt", "scen"};

    /** Join the adjustment table on the day key of (the left's calendar-number column, the left's date column):
     *  calendar number * 100000 + days since 2026-12-01, one integer, so no two lookups share a weak key. Brings the
     *  named columns prefixed by p: biz, bk (the business-day key: calendar number * 100000 + business days counted
     *  to the day), fol, pre, mf, eomb (the month's last business day), beom (1 on or after it). */
    static String adj(String ci, String date, String p, String... cols) {
        StringBuilder s = new StringBuilder("->extend(~" + p + "_key:x|($x." + ci + " * 100000) + dateDiff(%2026-12-01, $x."
                + date + ", " + DAYS + "))\n->join($adj->project(~[" + p + "_k:x|$x.akey");
        for (String c : cols) {
            s.append(", ").append(p).append("_").append(c).append(":x|$x.").append(c);
        }
        return s + "]), JoinKind.INNER, {a,b|$a." + p + "_key == $b." + p + "_k})\n";
    }

    /** Join the business days on a business-day key (an expression over $a), bringing the date as p. */
    static String bd(String key, String p) {
        return "->join($bd->project(~[" + p + "_n:x|$x.bkey, " + p + ":x|$x.bt]), JoinKind.INNER, {a,b|$b." + p + "_n == "
                + key + "})\n";
    }

    /** Join the discount-factor grid on (the left's curve-number column, the left's date column), bringing the
     *  factor as p. */
    static String df(String cid, String date, String p) {
        return "->extend(~" + p + "_key:x|($x." + cid + " * 100000) + dateDiff(%2026-12-21, $x." + date + ", " + DAYS
                + "))\n->join($grid->project(~[" + p + "_k:x|$x.gkey, " + p + ":x|$x.df]), JoinKind.INNER, {a,b|$a." + p
                + "_key == $b." + p + "_k})\n";
    }

    /** The date a business-day convention column picks among a lookup's fol, pre and mf. */
    static String pick(String bdc, String p) {
        return "if($x." + bdc + " == 'F', |$x." + p + "_fol, |if($x." + bdc + " == 'P', |$x." + p + "_pre, |$x." + p + "_mf))";
    }

    /** The year fraction of a day count column between two date columns. */
    static String yf(String dc, String s, String e) {
        String y1 = "year($x." + s + ")", y2 = "year($x." + e + ")";
        String m1 = "monthNumber($x." + s + ")", m2 = "monthNumber($x." + e + ")";
        String d1 = "dayOfMonth($x." + s + ")", d2 = "dayOfMonth($x." + e + ")";
        String d1b = "if(" + d1 + " == 31, |30, |" + d1 + ")";
        String thirty = "((360 * (" + y2 + " - " + y1 + ")) + (30 * (" + m2 + " - " + m1 + ")))";
        String bond = "((" + thirty + " + (if((" + d2 + " == 31) && (" + d1b + " == 30), |30, |" + d2 + ") - " + d1b
                + "))->toFloat() / 360.0)";
        String eu = "((" + thirty + " + (if(" + d2 + " == 31, |30, |" + d2 + ") - " + d1b + "))->toFloat() / 360.0)";
        String act = "dateDiff($x." + s + ", $x." + e + ", " + DAYS + ")->toFloat()";
        String actact = "((((" + y2 + " - " + y1 + ") - 1)->toFloat() + (dateDiff($x." + s + ", date(" + y1
                + " + 1, 1, 1), " + DAYS + ")->toFloat() / dateDiff(date(" + y1 + ", 1, 1), date(" + y1 + " + 1, 1, 1), "
                + DAYS + ")->toFloat())) + (dateDiff(date(" + y2 + ", 1, 1), $x." + e + ", " + DAYS
                + ")->toFloat() / dateDiff(date(" + y2 + ", 1, 1), date(" + y2 + " + 1, 1, 1), " + DAYS
                + ")->toFloat()))";
        return "if($x." + dc + " == 'ACT_360', |" + act + " / 360.0, |if($x." + dc + " == 'ACT_365F', |" + act
                + " / 365.0, |if($x." + dc + " == '30_360', |" + bond + ", |if($x." + dc + " == '30E_360', |" + eu + ", |"
                + actact + "))))";
    }

    static final String INDICES = "#>{e::DB.indices}#"
            + "->join(#>{e::DB.cals}#->project(~[ixc:x|$x.cal, ici:x|$x.ci]), JoinKind.INNER, {a,b|$a.icl == $b.ixc})"
            + "->join(#>{e::DB.curves}#->project(~[ixp:x|$x.curve, pcid:x|$x.cid]), JoinKind.INNER, {a,b|$a.pcurve == $b.ixp})"
            + "->project(~[ix:x|$x.idx, tenor:x|$x.tenor, ici:x|$x.ici, ibdc:x|$x.ibdc, ieom:x|$x.ieom, pcid:x|$x.pcid])";

    static final String DCID = "->join(#>{e::DB.curves}#->project(~[dcn:x|$x.curve, dcid:x|$x.cid]), JoinKind.INNER,"
            + " {a,b|$b.dcn == if($a.ccy == 'EUR', |'EUR_D', |'USD_D')})\n";

    /** Whether the calendar's and the grid's days come from lite's range in the query, not from the stored table of
     *  day numbers (SPIKE_CAL=table). */
    static final boolean RANGE = !"table".equals(System.getenv("SPIKE_CAL"));

    /** The calendars: the valuation date, calendar days, business days, the adjustment table. */
    static String libCal() {
        return String.join("",
                "let vd = %2026-12-21;\n",
                // calendar days, business days numbered by a running count, keyed by calendar number
                RANGE
                        ? "let cd = #>{e::DB.cals}#->lateral(t|range(0, 9000)->flatten(~k))\n"
                        + "  ->project(~[cal:x|$x.cal, ci:x|$x.ci, k:x|$x.k->toOne(), d:x|adjust(%2026-12-01, $x.k->toOne(), "
                        + DAYS + ")])\n"
                        : "let cd = #>{e::DB.cals}#->join(#>{e::DB.days}#->filter(x|$x.n < 9000), JoinKind.INNER, {a,b|true})\n"
                        + "  ->project(~[cal:x|$x.cal, ci:x|$x.ci, k:x|$x.n, d:x|adjust(%2026-12-01, $x.n, " + DAYS + ")])\n",
                "  ->join(#>{e::DB.holiday}#, JoinKind.LEFT, {a,b|($a.cal == $b.hcal) && ($a.d == $b.hd)})\n",
                "  ->project(~[ci:x|$x.ci, k:x|$x.k, d:x|$x.d, biz:x|if((dayOfWeekNumber($x.d) <= 5) && $x.hd->isEmpty(), |1, |0)])\n",
                "  ->extend(over(~ci, ~k->ascending()), ~bn:{p,w,r|$r.biz}:y|$y->plus())\n",
                "  ->project(~[ci:x|$x.ci, k:x|$x.k, d:x|$x.d, biz:x|$x.biz, ym:x|(year($x.d) * 12) + monthNumber($x.d),\n",
                "     dk:x|($x.ci * 100000) + $x.k, bk:x|($x.ci * 100000) + $x.bn->toOne()]);\n",
                "let bd = $cd->filter(x|$x.biz == 1)->project(~[bkey:x|$x.bk, bt:x|$x.d]);\n",
                "let adj = $cd->extend(over(~[ci, ym]), ~mbk:{p,w,r|$r.bk}:y|$y->max())\n",
                "  ->join($bd->project(~[fkey:x|$x.bkey, fol:x|$x.bt]), JoinKind.INNER, {a,b|$b.fkey == (($a.bk + 1) - $a.biz)})\n",
                "  ->join($bd->project(~[pkey:x|$x.bkey, pre:x|$x.bt]), JoinKind.INNER, {a,b|$b.pkey == $a.bk})\n",
                "  ->join($bd->project(~[ekey:x|$x.bkey, eomb:x|$x.bt]), JoinKind.INNER, {a,b|$b.ekey == $a.mbk->toOne()})\n",
                "  ->extend(over(~ci, ~k->ascending()), ~nf:{p,w,r|$p->lead($r).fol})\n",
                "  ->project(~[akey:x|$x.dk, biz:x|$x.biz, bk:x|$x.bk, fol:x|$x.fol, pre:x|$x.pre,\n",
                "     mf:x|if(monthNumber($x.fol) == monthNumber($x.d), |$x.fol, |$x.pre), eomb:x|$x.eomb,\n",
                "     beom:x|if($x.nf->isEmpty(), |0, |if(monthNumber($x.nf->toOne()) == monthNumber($x.d), |0, |1))]);\n");
    }

    /** The legs, their schedules and coupon periods. */
    static String libLegs() {
        return libLegs("#>{e::DB.legs}#");
    }

    /** The legs of a relation of the legs table's columns. */
    static String libLegs(String legs) {
        return String.join("",
                // legs: calendar and curve numbers, the adjusted start and end, end-of-month flags
                "let lg = " + legs + "\n",
                "  ->join(#>{e::DB.cals}#->project(~[lc1:x|$x.cal, ci:x|$x.ci]), JoinKind.INNER, {a,b|$a.cal == $b.lc1})\n",
                "  ->join(#>{e::DB.cals}#->project(~[lc2:x|$x.cal, pci:x|$x.ci]), JoinKind.INNER, {a,b|$a.paycal == $b.lc2})\n",
                DCID,
                adj("ci", "start_d", "s", "fol", "pre", "mf"),
                adj("ci", "end_d", "t", "fol", "pre", "mf", "beom"),
                "  ->project(~[trade:x|$x.trade, leg:x|$x.leg, dir:x|$x.dir, kind:x|$x.kind, ccy:x|$x.ccy, notional:x|$x.notional,\n",
                "     start_d:x|$x.start_d, end_d:x|$x.end_d, months:x|$x.months, ci:x|$x.ci, bdc:x|$x.bdc, eom:x|$x.eom,\n",
                "     pci:x|$x.pci, paylag:x|$x.paylag, dc:x|$x.dc, rate:x|$x.rate, idx:x|$x.idx, lookback:x|$x.lookback,\n",
                "     lockout:x|$x.lockout, dcid:x|$x.dcid, sa:x|" + pick("bdc", "s") + ", ta:x|" + pick("bdc", "t")
                        + ", tbeom:x|$x.t_beom,\n",
                "     ceom:x|if(monthNumber(adjust($x.end_d, 1, " + DAYS + ")) == monthNumber($x.end_d), |0, |1)]);\n",
                // QuantLib's backward rule: raw dates back from the end, on a null calendar, end of month kept
                "let raw = $lg->extend(~nk:x|floor((((year($x.end_d) - year($x.start_d)) * 12) + (monthNumber($x.end_d)"
                        + " - monthNumber($x.start_d)))->toFloat() / $x.months->toFloat()) + 2)\n",
                "  ->lateral(t|range(1, $t.nk + 1)->flatten(~k))\n",
                "  ->extend(~kk:x|$x.k->toOne())\n",
                "  ->extend(~r0:x|adjust($x.end_d, 0 - ($x.kk * $x.months), " + MONTHS + "))\n",
                "  ->extend(~rd:x|if(($x.eom == 1) && ($x.ceom == 1), |adjust(adjust(firstDayOfMonth($x.r0), 1, " + MONTHS
                        + "), -1, " + DAYS + "), |$x.r0))\n",
                "  ->filter(x|$x.rd >= $x.start_d)\n",
                "  ->extend(~re:x|adjust(adjust(firstDayOfMonth($x.rd), 1, " + MONTHS + "), -1, " + DAYS + "))\n",
                adj("ci", "rd", "r", "fol", "pre", "mf"),
                adj("ci", "re", "q", "fol", "pre", "mf"),
                "  ->extend(~ra:x|" + pick("bdc", "r") + ")\n",
                "  ->extend(~sd:x|if(($x.eom == 1) && ($x.tbeom == 1), |" + pick("bdc", "q") + ", |$x.ra))\n",
                "  ->extend(over(~[trade, leg]), ~km:{p,w,r|$r.kk}:y|$y->max())\n",
                "  ->filter(x|($x.kk < $x.km->toOne()) || ($x.ra != $x.sa));\n",
                // the schedule: interior dates, the adjusted end, the adjusted start; periods by lead
                "let sch = $raw->project(~[trade:x|$x.trade, leg:x|$x.leg, sd:x|$x.sd])\n",
                "  ->concatenate($lg->project(~[trade:x|$x.trade, leg:x|$x.leg, sd:x|$x.ta]))\n",
                "  ->concatenate($lg->project(~[trade:x|$x.trade, leg:x|$x.leg, sd:x|$x.sa]))\n",
                "  ->extend(over(~[trade, leg], ~sd->ascending()), ~ed:{p,w,r|$p->lead($r).sd})\n",
                "  ->filter(x|$x.ed->isNotEmpty())\n",
                "  ->project(~[st:x|$x.trade, sl:x|$x.leg, s:x|$x.sd, e:x|$x.ed->toOne()]);\n",
                // coupons with their leg, payment date (lag on the payment calendar) and year fraction
                "let cp = $sch->join($lg, JoinKind.INNER, {a,b|($a.st == $b.trade) && ($a.sl == $b.leg)})\n",
                adj("pci", "e", "p", "bk", "fol", "pre", "mf"),
                bd("($a.p_bk + $a.paylag)", "pl"),
                "  ->extend(~pay:x|if($x.paylag == 0, |" + pick("bdc", "p") + ", |$x.pl))\n",
                "  ->extend(~yf:x|" + yf("dc", "s", "e") + ");\n");
    }

    /** Each curve's first knot, whose zero rate runs back to the valuation date: the 1W knot in the given curves; the
     *  curve spike (calibrated curves start at different tenors) sets each curve's earliest. */
    static String firstKnots = "#>{e::DB.knots}#->filter(x|$x.pillar == '1W')";

    /** The curves: knots, segments, the daily discount-factor grid. */
    static String libCurve() {
        return String.join("",
                // curves: knots plus a node at the valuation date; segments; the extrapolation segment
                "let kn = #>{e::DB.knots}#->project(~[curve:x|$x.curve, kd:x|$x.kd, z:x|$x.z])\n",
                "  ->concatenate(" + firstKnots + "->project(~[curve:x|$x.curve, kd:x|$vd, z:x|$x.z]))\n",
                "  ->join(#>{e::DB.curves}#->project(~[cc:x|$x.curve, interp:x|$x.interp, extrap:x|$x.extrap]), JoinKind.INNER, {a,b|$a.curve == $b.cc})\n",
                "  ->extend(~t:x|dateDiff($vd, $x.kd, " + DAYS + ")->toFloat() / 365.0)\n",
                "  ->extend(~y:x|$x.z * $x.t)\n",
                "  ->extend(over(~curve, ~t->ascending()), ~[t0:{p,w,r|$p->lag($r).t}, z0:{p,w,r|$p->lag($r).z},"
                        + " y0:{p,w,r|$p->lag($r).y}, tn:{p,w,r|$p->lead($r).t}]);\n",
                "let seg = $kn->filter(x|$x.t0->isNotEmpty())\n",
                "  ->project(~[sc:x|$x.curve, interp:x|$x.interp, kind:x|'I', a:x|$x.t0->toOne(), b:x|$x.t, za:x|$x.z0->toOne(),"
                        + " zb:x|$x.z, ya:x|$x.y0->toOne(), yb:x|$x.y, sl:x|0.0])\n",
                "  ->concatenate($kn->filter(x|$x.tn->isEmpty())->project(~[sc:x|$x.curve, interp:x|$x.interp, kind:x|'E',"
                        + " a:x|$x.t, b:x|1000000.0, za:x|$x.z, zb:x|$x.z, ya:x|$x.y, yb:x|$x.y,\n",
                "     sl:x|if($x.extrap == 'FLAT_ZERO', |$x.z, |if($x.interp == 'LINEAR_ZERO',"
                        + " |$x.z + ($x.t * (($x.z - $x.z0->toOne()) / ($x.t - $x.t0->toOne()))),"
                        + " |($x.y - $x.y0->toOne()) / ($x.t - $x.t0->toOne())))]));\n",
                RANGE
                        ? "let grid = #>{e::DB.curves}#->lateral(t|range(0, 8600)->flatten(~k))\n"
                        + "  ->project(~[gc:x|$x.curve, gkey:x|($x.cid * 100000) + $x.k->toOne(), t:x|$x.k->toOne()->toFloat() / 365.0])\n"
                        : "let grid = #>{e::DB.curves}#->join(#>{e::DB.days}#->filter(x|$x.n < 8600), JoinKind.INNER, {a,b|true})\n"
                        + "  ->project(~[gc:x|$x.curve, gkey:x|($x.cid * 100000) + $x.n, t:x|$x.n->toFloat() / 365.0])\n",
                "  ->join($seg, JoinKind.INNER, {a,b|((($a.gc == $b.sc) && ($a.t >= $b.a)) && ($a.t <= $b.b)) && (($a.t > $b.a) || ($b.a == 0.0))})\n",
                "  ->project(~[gkey:x|$x.gkey, df:x|exp(0.0 - if($x.kind == 'E', |$x.ya + ($x.sl * ($x.t - $x.a)),\n",
                "     |if($x.interp == 'LINEAR_ZERO', |($x.za + (($x.zb - $x.za) * (($x.t - $x.a) / ($x.b - $x.a)))) * $x.t,\n",
                "     |$x.ya + (($x.yb - $x.ya) * (($x.t - $x.a) / ($x.b - $x.a))))))]);\n");
    }

    /** The coupons' amounts, the FRA and the deposit. */
    static String libPrice() {
        return String.join("",
                // fixed coupons
                "let fx = $cp->filter(x|$x.kind == 'FIXED')->project(~[trade:x|$x.st, leg:x|$x.sl, dir:x|$x.dir, s:x|$x.s,"
                        + " e:x|$x.e, pay:x|$x.pay, dcid:x|$x.dcid, amount:x|($x.notional * $x.rate) * $x.yf]);\n",
                // term-rate coupons, indexed: value date, the index's maturity (end of month kept), the forward
                "let ib = $cp->filter(x|$x.kind == 'IBOR')->join(" + INDICES + ", JoinKind.INNER, {a,b|$a.idx == $b.ix})\n",
                adj("ici", "s", "i", "fol"),
                "  ->extend(~v:x|$x.i_fol)\n",
                "  ->extend(~v3:x|adjust($x.v, $x.tenor, " + MONTHS + "))\n",
                adj("ici", "v", "j", "beom"),
                adj("ici", "v3", "m", "fol", "pre", "mf", "eomb"),
                "  ->extend(~mat:x|if(($x.ieom == 1) && ($x.j_beom == 1), |$x.m_eomb, |" + pick("ibdc", "m") + "))\n",
                df("pcid", "v", "qv"),
                df("pcid", "mat", "qm"),
                "  ->project(~[trade:x|$x.st, leg:x|$x.sl, dir:x|$x.dir, s:x|$x.s, e:x|$x.e, pay:x|$x.pay, dcid:x|$x.dcid,\n",
                "     amount:x|($x.notional * (((($x.qv / $x.qm) - 1.0) / (dateDiff($x.v, $x.mat, " + DAYS
                        + ")->toFloat() / 360.0)) + $x.rate)) * $x.yf]);\n",
                // overnight coupons: value dates are the index calendar's business days; the telescopic part by
                // two discount factors, lookback and lockout days one row each
                "let oc = $cp->filter(x|$x.kind == 'OIS')->join(" + INDICES + ", JoinKind.INNER, {a,b|$a.idx == $b.ix})\n",
                adj("ici", "s", "os", "bk"),
                adj("ici", "e", "oe", "bk", "biz"),
                "  ->extend(~n:x|(($x.oe_bk + 1) - $x.oe_biz) - $x.os_bk)\n",
                "  ->extend(~ilo:x|if($x.lookback == 0, |$x.os_bk + ($x.n - $x.lockout), |$x.os_bk))\n",
                "  ->extend(~ihi:x|$x.os_bk + ($x.n - 1))\n",
                bd("$a.os_bk", "v0"),
                bd("($a.os_bk + ($a.n - $a.lockout))", "vt"),
                df("pcid", "v0", "p0"),
                df("pcid", "vt", "pt"),
                "  ->extend(~tf:x|if($x.lookback == 0, |$x.p0 / $x.pt, |1.0));\n",
                // (a lite gap: on DuckDB an Integer window sum is a HUGEINT, which range refuses; the bounds go through a
                // Float, exact below 2^53)
                "let od = $oc->lateral(t|range(floor($t.ilo->toFloat()), floor($t.ihi->toFloat()) + 1)->flatten(~dd))\n",
                "  ->extend(~di:x|$x.dd->toOne())\n",
                bd("$a.di", "dv"),
                "  ->extend(~i:x|$x.di - $x.os_bk)\n",
                bd("($a.di + 1)", "dn"),
                "  ->extend(~fi:x|($x.os_bk + if($x.i < (($x.n - 1) - $x.lockout), |$x.i, |($x.n - 1) - $x.lockout)) - $x.lookback)\n",
                bd("$a.fi", "fd"),
                bd("($a.fi + 1)", "fn"),
                df("pcid", "fd", "pfd"),
                df("pcid", "fn", "pfn"),
                "  ->extend(~g:x|log(1.0 + (((($x.pfd / $x.pfn) - 1.0) / (dateDiff($x.fd, $x.fn, " + DAYS
                        + ")->toFloat() / 360.0)) * (dateDiff(if($x.i == 0, |$x.s, |$x.dv), if(($x.i + 1) == $x.n, |$x.e,"
                        + " |$x.dn), " + DAYS + ")->toFloat() / 360.0))))\n",
                "  ->groupBy(~[st, sl, s], ~[gs:x|$x.g:y|$y->plus()]);\n",
                "let os = $oc->join($od->project(~[gt:x|$x.st, gl:x|$x.sl, gss:x|$x.s, gs:x|$x.gs]), JoinKind.LEFT,"
                        + " {a,b|(($a.st == $b.gt) && ($a.sl == $b.gl)) && ($a.s == $b.gss)})\n",
                "  ->project(~[trade:x|$x.st, leg:x|$x.sl, dir:x|$x.dir, s:x|$x.s, e:x|$x.e, pay:x|$x.pay, dcid:x|$x.dcid,\n",
                "     amount:x|($x.notional * (((($x.tf * exp(if($x.gs->isEmpty(), |0.0, |$x.gs->toOne()))) - 1.0) / (dateDiff($x.s,"
                        + " $x.e, " + DAYS + ")->toFloat() / 360.0)) + $x.rate)) * $x.yf]);\n",
                "let cpn = $fx->concatenate($ib)->concatenate($os);\n",
                // the FRA (par approximation over the index's dates) and the deposit
                "let fra = #>{e::DB.fras}#->join(" + INDICES + ", JoinKind.INNER, {a,b|$a.fidx == $b.ix})\n",
                "  ->extend(~ccy:x|'EUR')\n",
                DCID,
                adj("ici", "fm", "fz", "fol", "pre", "mf"),
                "  ->extend(~mat:x|" + pick("ibdc", "fz") + ")\n",
                df("pcid", "fv", "qv"),
                df("pcid", "mat", "qm"),
                df("dcid", "fv", "qd"),
                "  ->extend(~tt:x|dateDiff($x.fv, $x.mat, " + DAYS + ")->toFloat() / 360.0)\n",
                "  ->extend(~ff:x|(($x.qv / $x.qm) - 1.0) / $x.tt)\n",
                "  ->project(~[trade:x|$x.trade, pv:x|(((($x.notional * $x.dir->toFloat()) * ($x.ff - $x.k)) * $x.tt) / (1.0 + ($x.ff * $x.tt))) * $x.qd]);\n",
                "let dep = #>{e::DB.deposits}#\n",
                DCID,
                df("dcid", "ds", "qs"),
                df("dcid", "de", "qe"),
                "  ->project(~[trade:x|$x.trade, pv:x|($x.notional * ((1.0 + ($x.k * (dateDiff($x.ds, $x.de, " + DAYS
                        + ")->toFloat() / 360.0))) * $x.qe)) - ($x.notional * $x.qs)]);\n");
    }

    /** Whether the calendars and the grid are reference tables made before the pricing query (SPIKE_REF=staged:
     *  each made by its own lite query, stored by the harness with CREATE TABLE AS its statement, as a materialised
     *  let would be), not lets inside it. */
    static final boolean STAGED = "staged".equals(System.getenv("SPIKE_REF"));

    /** The calendars, the schedules, the coupons, the curves: every let the queries share. */
    static String lib() {
        return STAGED
                ? "let vd = %2026-12-21;\nlet bd = #>{e::DB.bdt}#;\nlet adj = #>{e::DB.adjt}#;\nlet grid = #>{e::DB.gridt}#;\n"
                        + libLegs() + libPrice()
                : libCal() + libLegs() + libCurve() + libPrice();
    }

    /** A reference table's own query: the calendar and curve lets, answering one of them. */
    static String stageQuery(String let) {
        return "{|" + libCal() + libCurve() + "$" + let + ";}";
    }

    static String couponsQuery() {
        return "{|" + lib() + "$cpn" + df("dcid", "pay", "pd")
                + "->project(~[trade:x|$x.trade, leg:x|$x.leg, s:x|$x.s, e:x|$x.e, pay:x|$x.pay, amount:x|$x.amount, df:x|$x.pd])"
                + "->sort([~trade->ascending(), ~leg->ascending(), ~s->ascending()]);}";
    }

    static String npvQuery() {
        return "{|" + lib() + "$cpn->filter(x|$x.pay > $vd)" + df("dcid", "pay", "pd")
                + "->project(~[trade:x|$x.trade, pv:x|($x.dir->toFloat() * $x.amount) * $x.pd])"
                + "->concatenate($fra)->concatenate($dep)"
                + "->groupBy(~[trade], ~[npv:x|$x.pv:y|$y->plus()])->sort(~trade->ascending());}";
    }

    static final String[][] CONFIGS = {
            {"LINEAR_ZERO", "FLAT_FWD"}, {"LINEAR_ZERO", "FLAT_ZERO"}, {"LOGLINEAR_DF", "FLAT_FWD"},
            {"LOGLINEAR_DF", "FLAT_ZERO"}};

    static Path dir() {
        return Path.of(System.getProperty("spike.dir"));
    }

    /** A DDL statement as each database spells it: SQLite's REAL, Databricks's backticks (a double quote is a string
     *  there). Snowflake folds the bare table names to upper case, as lite's dialect names them. */
    static String ddl(String d, DatabaseType type) {
        return switch (type) {
            case SQLite -> d.replace(" DOUBLE", " REAL");
            case Databricks -> d.replace('"', '`');
            case ClickHouse -> d + " ENGINE = MergeTree ORDER BY tuple()";
            default -> d;
        };
    }

    /** A table made from a query: ClickHouse names its engine. */
    static String ctas(DatabaseType type, String table, String select) {
        return "CREATE TABLE " + table + (type == DatabaseType.ClickHouse ? " ENGINE = MergeTree ORDER BY tuple()" : "")
                + " AS " + select;
    }

    static void setUp(Fixture f, DatabaseType type) throws Exception {
        for (String t : TABLES) {
            f.execute("DROP TABLE IF EXISTS " + t);
        }
        for (String d : DDL) {
            f.execute(ddl(d, type));
        }
        for (String line : Files.readAllLines(dir().resolve("lr_data.sql"))) {
            String st = line.trim();
            if (st.isEmpty()) {
                continue;
            }
            st = st.substring(0, st.length() - 1);
            if (type == DatabaseType.SQLite) {
                st = st.replace("DATE '", "'");
            }
            f.execute(st);
        }
        f.execute(ctas(type, "legs_base", "SELECT * FROM legs"));
        f.execute(switch (type) {
            case DuckDB -> "INSERT INTO days SELECT range FROM range(0, 10000)";
            case Postgres -> "INSERT INTO days SELECT generate_series(0, 9999)";
            case Snowflake -> "INSERT INTO days SELECT ROW_NUMBER() OVER (ORDER BY SEQ4()) - 1 FROM TABLE(GENERATOR(ROWCOUNT => 10000))";
            case Databricks -> "INSERT INTO days SELECT id FROM range(0, 10000)";
            case ClickHouse -> "INSERT INTO days SELECT number FROM numbers(10000)";
            default -> throw new IllegalStateException("no day numbers on " + type);
        });
    }

    /** The scaled book: copies g = 0 .. copies - 1 of the base book's swaps, those whose g mod shards is shard. Copy g
     *  of trade t is trade t + 100 g, its notional times 1 + (g mod 7) / 8, its rate plus (g mod 11) * 2^-14, its start
     *  and end (g mod 97) days later: every step exact in binary, so each database prices the inputs QuantLib was
     *  given (lr_ref.py's shifted). Copy 0 is the base book. The FRA and the deposit stay on shard 0 alone. */
    private static void book(Fixture f, DatabaseType type, int copies, int shards, int shard) {
        f.execute("DELETE FROM legs");
        f.execute(switch (type) {
            case DuckDB -> "INSERT INTO legs SELECT \"trade\" + 100 * g, \"leg\", \"dir\", \"kind\", \"ccy\","
                    + " \"notional\" * (1 + (g % 7) * 0.125), \"start_d\" + CAST(g % 97 AS INTEGER),"
                    + " \"end_d\" + CAST(g % 97 AS INTEGER), \"months\", \"cal\", \"bdc\", \"eom\", \"paycal\", \"paylag\","
                    + " \"dc\", \"rate\" + CAST(g % 11 AS DOUBLE) * 0.00006103515625, \"idx\", \"lookback\", \"lockout\","
                    + " \"shift\" FROM legs_base, range(0, " + copies + ") t(g) WHERE g % " + shards + " = " + shard;
            case Snowflake -> "INSERT INTO legs SELECT \"trade\" + 100 * g, \"leg\", \"dir\", \"kind\", \"ccy\","
                    + " \"notional\" * (1 + MOD(g, 7) * 0.125), DATEADD(day, MOD(g, 97), \"start_d\"),"
                    + " DATEADD(day, MOD(g, 97), \"end_d\"), \"months\", \"cal\", \"bdc\", \"eom\", \"paycal\", \"paylag\","
                    + " \"dc\", \"rate\" + MOD(g, 11) * 0.00006103515625, \"idx\", \"lookback\", \"lockout\", \"shift\""
                    + " FROM legs_base, (SELECT ROW_NUMBER() OVER (ORDER BY SEQ4()) - 1 AS g FROM TABLE(GENERATOR("
                    + "ROWCOUNT => " + copies + "))) WHERE MOD(g, " + shards + ") = " + shard;
            case Databricks -> "INSERT INTO legs SELECT CAST(`trade` + 100 * g AS INT), `leg`, `dir`, `kind`, `ccy`,"
                    + " `notional` * (1 + (g % 7) * 0.125), date_add(`start_d`, CAST(g % 97 AS INT)),"
                    + " date_add(`end_d`, CAST(g % 97 AS INT)), `months`, `cal`, `bdc`, `eom`, `paycal`, `paylag`, `dc`,"
                    + " `rate` + CAST(g % 11 AS DOUBLE) * CAST(0.00006103515625 AS DOUBLE), `idx`, `lookback`, `lockout`,"
                    + " `shift` FROM legs_base CROSS JOIN (SELECT id AS g FROM range(0, " + copies + ")) gen WHERE g % "
                    + shards + " = " + shard;
            default -> throw new IllegalStateException("no scaled book on " + type);
        });
        if (shard != 0) {
            f.execute("DELETE FROM fras");
            f.execute("DELETE FROM deposits");
        }
    }

    static void setCurves(Fixture f, String interp, String extrap) {
        f.execute("DELETE FROM curves WHERE 1 = 1");
        f.execute("INSERT INTO curves VALUES ('EUR_D', 1, '" + interp + "', '" + extrap + "'), ('EUR_3M', 2, '" + interp
                + "', '" + extrap + "'), ('USD_D', 3, '" + interp + "', '" + extrap + "')");
    }

    static List<String[]> rows(String csv) {
        List<String[]> out = new ArrayList<>();
        csv.lines().skip(1).filter(l -> !l.isBlank()).forEach(l -> out.add(l.replace("\"", "").split(",", -1)));
        return out;
    }

    /** Both queries' plans on one backend, and the reference tables' own (staged mode). */
    record Plans(ExecutionPlan coupons, ExecutionPlan npv, ExecutionPlan bdStage, ExecutionPlan adjStage,
            ExecutionPlan gridStage) {
    }

    static Plans plans(TestBackend backend) {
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
        return new Plans(Compiler.query(ctx, couponsQuery()).executionPlan("e::RT"),
                Compiler.query(ctx, npvQuery()).executionPlan("e::RT"),
                Compiler.query(ctx, stageQuery("bd")).executionPlan("e::RT"),
                Compiler.query(ctx, stageQuery("adj")).executionPlan("e::RT"),
                Compiler.query(ctx, stageQuery("grid")).executionPlan("e::RT"));
    }

    /** Staged mode: the reference tables made from their own queries' statements, stored with CREATE TABLE AS (lite has
     *  no materialised let; the harness stands in for one). The calendars once, the grid at each curve set-up. A plan
     *  runs first, so the session carries its session statements (the week's first day, the time zone). */
    static void stage(Fixture f, Sessions.Session c, Plans p, boolean calendars) throws Exception {
        if (!STAGED) {
            return;
        }
        long t0 = System.nanoTime();
        PlanCases.write(p.bdStage(), c, Map.of(), PlanCases.Written.CSV::writer);
        List<String[]> made = new ArrayList<>();
        if (calendars) {
            made.add(new String[] {"bdt", p.bdStage().answerSql().statement()});
            made.add(new String[] {"adjt", p.adjStage().answerSql().statement()});
        }
        made.add(new String[] {"gridt", p.gridStage().answerSql().statement()});
        for (String[] m : made) {
            f.execute("DROP TABLE IF EXISTS " + m[0]);
            f.execute("CREATE TABLE " + m[0] + " AS " + m[1]);
        }
        System.out.printf(Locale.ROOT, "SPIKE staged %s in %.0f ms%n", calendars ? "calendars and grid" : "grid",
                (System.nanoTime() - t0) / 1e6);
    }

    /** The curves' set-up, and in staged mode the grid made again. */
    static void curves(Fixture f, Sessions.Session c, Plans p, String interp, String extrap) throws Exception {
        setCurves(f, interp, extrap);
        stage(f, c, p, false);
    }

    /** One run's best time and its answer. */
    record Timed(double ms, String csv) {
    }

    static Timed time(ExecutionPlan plan, Sessions.Session c, int repeats) throws Exception {
        long best = Long.MAX_VALUE;
        String out = null;
        for (int i = 0; i < repeats; i++) {
            long t0 = System.nanoTime();
            out = PlanCases.write(plan, c, Map.of(), PlanCases.Written.CSV::writer);
            best = Math.min(best, System.nanoTime() - t0);
        }
        return new Timed(best / 1e6, out);
    }

    /** An NPV answer by trade. */
    static Map<Integer, Double> npvs(String csv) {
        Map<Integer, Double> out = new HashMap<>();
        for (String[] r : rows(csv)) {
            out.put(Integer.parseInt(r[0]), Double.parseDouble(r[1]));
        }
        return out;
    }

    /** QuantLib's NPVs of the scaled book's copies it priced (lr_ref.py), linear zero rates with a flat forward. */
    static Map<Integer, Double> scaledRefs() throws Exception {
        Map<Integer, Double> m = new HashMap<>();
        for (String l : Files.readAllLines(dir().resolve("lr_expected.txt"))) {
            String[] p = l.split(",");
            if (p.length == 4 && p[0].equals("LINEAR_ZERO") && p[1].equals("FLAT_FWD")) {
                m.put(Integer.parseInt(p[2]), Double.parseDouble(p[3]));
            }
        }
        for (String l : Files.readAllLines(dir().resolve("lr_scaled_expected.txt"))) {
            if (!l.isBlank()) {
                String[] p = l.split(",");
                m.put(Integer.parseInt(p[0]), Double.parseDouble(p[1]));
            }
        }
        return m;
    }

    /** The answer's trades QuantLib priced, and the worst difference. */
    static String vsQuantLib(Map<Integer, Double> lite, Map<Integer, Double> refs) {
        int n = 0;
        double worst = 0;
        for (Map.Entry<Integer, Double> e : refs.entrySet()) {
            Double v = lite.get(e.getKey());
            if (v != null) {
                n++;
                worst = Math.max(worst, Math.abs(v - e.getValue()));
            }
        }
        return String.format(Locale.ROOT, "%d trades against QuantLib, worst |diff| %.2e", n, worst);
    }

    /** Whether two answers price the same trades, and how close. */
    static String same(Map<Integer, Double> a, Map<Integer, Double> b) {
        if (!a.keySet().equals(b.keySet())) {
            return "DIFFERENT TRADES: " + a.size() + " against " + b.size();
        }
        int exact = 0;
        double worst = 0;
        for (Map.Entry<Integer, Double> e : a.entrySet()) {
            double x = e.getValue();
            double y = b.get(e.getKey());
            if (Double.compare(x, y) == 0) {
                exact++;
            }
            worst = Math.max(worst, Math.abs(x - y) / Math.max(1.0, Math.abs(y)));
        }
        return String.format(Locale.ROOT, "the same %d trades, %d bit for bit, worst relative difference %.1e",
                a.size(), exact, worst);
    }

    /** The base book on an open session: coupon by coupon against QuantLib, then the NPVs under four curve set-ups. */
    static void base(String label, Plans p, Sessions.Session c, Fixture f, int repeats) throws Exception {
        // coupon by coupon, against QuantLib, linear zero rates with a flat forward after the last knot
        curves(f, c, p, "LINEAR_ZERO", "FLAT_FWD");
        String csv;
        try {
            csv = PlanCases.write(p.coupons(), c, Map.of(), PlanCases.Written.CSV::writer);
        } catch (Throwable t) {
            System.out.println(label + ": RUN REFUSED: " + String.valueOf(t).lines().findFirst().orElse(""));
            System.out.println("SQL_BEGIN\n" + p.coupons().answerSql().statement() + "\nSQL_END");
            throw t;
        }
        Map<String, String[]> ql = new LinkedHashMap<>();
        for (String l : Files.readAllLines(dir().resolve("lr_coupons.txt"))) {
            if (!l.isBlank()) {
                String[] q = l.split(",");
                ql.put(q[0] + "|" + q[1] + "|" + q[2], q);
            }
        }
        int matched = 0;
        int bad = 0;
        double worst = 0;
        Map<String, String[]> lite = new LinkedHashMap<>();
        for (String[] r : rows(csv)) {
            lite.put(r[0] + "|" + r[1] + "|" + r[2], r);
        }
        for (Map.Entry<String, String[]> q : ql.entrySet()) {
            String[] r = lite.get(q.getKey());
            String[] w = q.getValue();
            if (r == null) {
                if (bad++ < 30) {
                    System.out.println(label + " MISSING coupon " + String.join(",", w));
                }
                continue;
            }
            double a = Double.parseDouble(r[5]);
            double want = Double.parseDouble(w[5]);
            boolean datesOk = r[3].equals(w[3]) && r[4].equals(w[4]);
            double rel = Math.abs(a - want) / Math.max(1.0, Math.abs(want));
            if (!datesOk || rel > 1e-9) {
                if (bad++ < 30) {
                    System.out.println(label + " DIFF " + q.getKey() + ": lite e=" + r[3] + " pay=" + r[4] + " amount="
                            + r[5] + " | QuantLib e=" + w[3] + " pay=" + w[4] + " amount=" + w[5]);
                }
            } else {
                matched++;
            }
            worst = Math.max(worst, rel);
        }
        for (String k : lite.keySet()) {
            if (!ql.containsKey(k) && bad++ < 30) {
                System.out.println(label + " EXTRA coupon " + String.join(",", lite.get(k)));
            }
        }
        System.out.printf(Locale.ROOT, "%s coupons: %d of %d match QuantLib (dates exact, amounts worst %.1e rel)%n",
                label, matched, ql.size(), worst);
        // NPVs, four curve set-ups
        Map<String, Double> want = new LinkedHashMap<>();
        for (String l : Files.readAllLines(dir().resolve("lr_expected.txt"))) {
            if (!l.isBlank()) {
                String[] q = l.split(",");
                want.put(q[0] + "|" + q[1] + "|" + q[2], Double.parseDouble(q[3]));
            }
        }
        for (String[] cfg : CONFIGS) {
            curves(f, c, p, cfg[0], cfg[1]);
            Timed t = time(p.npv(), c, repeats);
            double worstAbs = 0;
            StringBuilder detail = new StringBuilder();
            for (String[] r : rows(t.csv())) {
                Double w = want.get(cfg[0] + "|" + cfg[1] + "|" + r[0]);
                double v = Double.parseDouble(r[1]);
                double d = w == null ? Double.NaN : v - w;
                worstAbs = Math.max(worstAbs, Math.abs(d));
                detail.append(String.format(Locale.ROOT, " %s:%.2e", r[0], d));
            }
            System.out.printf(Locale.ROOT, "%s %s/%s: best %.1f ms, worst |lite - QuantLib| %.2e on notionals 1e6-2e7;%s%n",
                    label, cfg[0], cfg[1], t.ms(), worstAbs, detail);
        }
    }

    static void run(TestBackend backend, int repeats) throws Exception {
        String label = "SPIKE " + backend.type() + " LR";
        Plans p;
        try {
            p = plans(backend);
        } catch (Throwable t) {
            System.out.println(label + ": PLAN REFUSED: " + t);
            return;
        }
        System.out.println(label + ": npv SQL " + p.npv().answerSql().statement().length() + " chars; coupons SQL "
                + p.coupons().answerSql().statement().length() + " chars");
        try (Sessions.Session c = backend.openSession(); Fixture f = Fixture.on(c, backend.type())) {
            setUp(f, backend.type());
            stage(f, c, p, true);
            base(label, p, c, f, repeats);
        }
        if (backend.type() == DatabaseType.DuckDB) {
            System.out.println("SQL_BEGIN npv\n" + p.npv().answerSql().statement() + "\nSQL_END");
        }
    }

    static int copies() {
        String c = System.getenv("SPIKE_COPIES");
        return c == null ? 14286 : Integer.parseInt(c);
    }

    /** The scaled book on DuckDB: one database at growing sizes, then the whole book split across 2 and 4 databases
     *  pricing at once, each answer checked against the one database's and QuantLib's. */
    static void scale() throws Exception {
        TestBackend duck = TestBackends.platform();
        Plans p = plans(duck);
        int copies = copies();
        Map<Integer, Double> refs = scaledRefs();
        String label = "SPIKE SCALE " + duck.type();
        Map<Integer, Double> single = null;
        try (Sessions.Session c = duck.openSession(); Fixture f = Fixture.on(c, duck.type())) {
            setUp(f, duck.type());
            stage(f, c, p, true);
            curves(f, c, p, "LINEAR_ZERO", "FLAT_FWD");
            for (int n : new int[] {1, copies / 8, copies / 4, copies / 2, copies}) {
                long t0 = System.nanoTime();
                book(f, duck.type(), n, 1, 0);
                double made = (System.nanoTime() - t0) / 1e6;
                Timed t = time(p.npv(), c, n == 1 ? 3 : 2);
                Map<Integer, Double> got = npvs(t.csv());
                int swaps = got.size() - 2;
                System.out.printf(Locale.ROOT, "%s one DuckDB, 4 threads: %d swaps: best %.0f ms, %.1f us a swap (book made"
                        + " in %.0f ms); %s%n", label, swaps, t.ms(), t.ms() * 1000 / swaps, made, vsQuantLib(got, refs));
                if (n == copies) {
                    single = got;
                }
            }
        }
        for (int k : new int[] {2, 4}) {
            shards(duck, p, copies, k, single, refs, label);
        }
    }

    /** The book split by copy across k DuckDBs, each its own in-memory database with 4 / k threads, all pricing at
     *  once; the best of two waves. */
    static void shards(TestBackend duck, Plans p, int copies, int k, Map<Integer, Double> single,
            Map<Integer, Double> refs, String label) throws Exception {
        List<Sessions.Session> sessions = new ArrayList<>();
        List<Fixture> fixtures = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(k);
        try {
            for (int i = 0; i < k; i++) {
                Sessions.Session c = duck.openSession();
                sessions.add(c);
                Fixture f = Fixture.on(c, duck.type());
                fixtures.add(f);
                f.execute("SET threads = " + (4 / k));
                f.execute("SET memory_limit = '" + (12 / k) + "GB'");
                setUp(f, duck.type());
                stage(f, c, p, true);
                curves(f, c, p, "LINEAR_ZERO", "FLAT_FWD");
                book(f, duck.type(), copies, k, i);
            }
            double bestWall = Double.MAX_VALUE;
            Map<Integer, Double> union = null;
            double[] each = null;
            for (int wave = 0; wave < 2; wave++) {
                List<Future<Timed>> runs = new ArrayList<>();
                long t0 = System.nanoTime();
                for (int i = 0; i < k; i++) {
                    Sessions.Session c = sessions.get(i);
                    runs.add(pool.submit(() -> time(p.npv(), c, 1)));
                }
                Map<Integer, Double> u = new HashMap<>();
                double[] e = new double[k];
                for (int i = 0; i < k; i++) {
                    Timed t = runs.get(i).get();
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
            System.out.printf(Locale.ROOT, "%s %d DuckDBs at once, %d threads each: %d swaps: wall %.0f ms (each shard"
                    + " %s ms); against one DuckDB: %s; %s%n", label, k, 4 / k, union.size() - 2, bestWall, shardMs,
                    single == null ? "(not run)" : same(union, single), vsQuantLib(union, refs));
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

    /** The base book and then the scaled book on a cloud warehouse at its present size, against QuantLib and against
     *  DuckDB's answer for the whole book. The result cache is off in the harness's session, so each run computes. */
    static void cloud(DatabaseType type) throws Exception {
        int copies = copies();
        Map<Integer, Double> refs = scaledRefs();
        TestBackend duck = TestBackends.platform();
        Plans dp = plans(duck);
        Map<Integer, Double> duckAnswer;
        try (Sessions.Session c = duck.openSession(); Fixture f = Fixture.on(c, duck.type())) {
            setUp(f, duck.type());
            stage(f, c, dp, true);
            curves(f, c, dp, "LINEAR_ZERO", "FLAT_FWD");
            book(f, duck.type(), copies, 1, 0);
            Timed t = time(dp.npv(), c, 1);
            duckAnswer = npvs(t.csv());
            System.out.printf(Locale.ROOT, "SPIKE CLOUD DuckDB reference: %d swaps in %.0f ms%n", duckAnswer.size() - 2,
                    t.ms());
        }
        TestBackend backend = TestBackends.of(type);
        String label = "SPIKE " + type + " LR";
        Plans p;
        try {
            p = plans(backend);
        } catch (Throwable t) {
            System.out.println(label + ": PLAN REFUSED: " + t);
            return;
        }
        System.out.println(label + ": npv SQL " + p.npv().answerSql().statement().length() + " chars; coupons SQL "
                + p.coupons().answerSql().statement().length() + " chars");
        try (Sessions.Session c = type == DatabaseType.Snowflake ? backend.openWorkspaceSession() : backend.openSession();
                Fixture f = Fixture.on(c, type)) {
            String schema = null;
            try {
                if (type == DatabaseType.Databricks) {
                    schema = "lite_spike_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                    f.execute("CREATE SCHEMA " + schema);
                    f.execute("USE SCHEMA " + schema);
                }
                f.execute(type == DatabaseType.Snowflake ? "ALTER SESSION SET USE_CACHED_RESULT = FALSE"
                        : "SET use_cached_result = false");
                long t0 = System.nanoTime();
                setUp(f, type);
                System.out.printf(Locale.ROOT, "%s: tables made and loaded in %.0f ms%n", label,
                        (System.nanoTime() - t0) / 1e6);
                stage(f, c, p, true);
                base(label, p, c, f, 1);
                curves(f, c, p, "LINEAR_ZERO", "FLAT_FWD");
                t0 = System.nanoTime();
                book(f, type, copies, 1, 0);
                System.out.printf(Locale.ROOT, "%s: the scaled book made in %.0f ms%n", label,
                        (System.nanoTime() - t0) / 1e6);
                for (int run = 1; run <= 2; run++) {
                    Timed t;
                    try {
                        t = time(p.npv(), c, 1);
                    } catch (Throwable e) {
                        System.out.println(label + ": SCALED RUN REFUSED: " + String.valueOf(e).lines().findFirst()
                                .orElse(""));
                        throw e;
                    }
                    Map<Integer, Double> got = npvs(t.csv());
                    if (type == DatabaseType.Snowflake) {
                        try (Fixture.Read r = f.read("SELECT compilation_time, execution_time FROM TABLE("
                                + "INFORMATION_SCHEMA.QUERY_HISTORY_BY_SESSION(RESULT_LIMIT => 20)) WHERE query_text LIKE 'WITH%'"
                                + " ORDER BY start_time DESC LIMIT 1")) {
                            System.out.println(label + " scaled book, run " + run + ": Snowflake compiled in "
                                    + r.rows().get(0).get(0) + " ms, executed in " + r.rows().get(0).get(1) + " ms");
                        }
                    }
                    System.out.printf(Locale.ROOT, "%s scaled book, run %d: %d swaps in %.0f ms, %.1f us a swap; %s;"
                            + " against DuckDB: %s%n", label, run, got.size() - 2, t.ms(), t.ms() * 1000 / (got.size() - 2),
                            vsQuantLib(got, refs), same(got, duckAnswer));
                }
            } finally {
                if (schema != null) {
                    f.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Risk (2026-12-21): the book under a set of curve scenarios in one query, and each trade's exact delta to each
    // knot's zero rate, both against QuantLib (lr_risk_ref.py).

    /** Each scenario's discount factor on (the left's curve-number column, the left's date column), keyed by the left's
     *  scenario too, bringing the factor as p. */
    static String dfs(String cid, String date, String p) {
        return "  ->extend(~" + p + "_key:x|((($x.sid * 10) + $x." + cid + ") * 100000) + dateDiff(%2026-12-21, $x." + date
                + ", " + DAYS + "))\n  ->join($grid->project(~[" + p + "_k:x|$x.gkey, " + p + ":x|$x.df]), JoinKind.INNER,"
                + " {a,b|$a." + p + "_key == $b." + p + "_k})\n";
    }

    /** Every row once for each scenario. */
    private static final String XS = "  ->join($sids, JoinKind.INNER, {a,b|true})\n";

    /** The curves under each scenario (scen: every knot's shift; only: a filter on it): knots, segments, the grid of
     *  discount factors keyed by scenario, curve and day. A segment carries its two knots' pillars (the valuation date's
     *  node is the 1W knot's) and, after the last knot, the one before it, for the derivatives. */
    static String libCurveS(String only) {
        String scen = "#>{e::DB.scen}#" + only;
        return String.join("",
                "let sids = " + scen + "->filter(x|($x.scurve == 'EUR_D') && ($x.spillar == '1W'))->project(~[sid:x|$x.sid]);\n",
                "let kn = #>{e::DB.knots}#->project(~[curve:x|$x.curve, pillar:x|$x.pillar, kd:x|$x.kd, z:x|$x.z])\n",
                "  ->concatenate(" + firstKnots + "->project(~[curve:x|$x.curve, pillar:x|$x.pillar,"
                        + " kd:x|$vd, z:x|$x.z]))\n",
                "  ->join(#>{e::DB.curves}#->project(~[cc:x|$x.curve, interp:x|$x.interp, extrap:x|$x.extrap]), JoinKind.INNER,"
                        + " {a,b|$a.curve == $b.cc})\n",
                "  ->join(" + scen + ", JoinKind.INNER, {a,b|($a.curve == $b.scurve) && ($a.pillar == $b.spillar)})\n",
                "  ->extend(~zz:x|$x.z + $x.dz)\n",
                "  ->extend(~t:x|dateDiff($vd, $x.kd, " + DAYS + ")->toFloat() / 365.0)\n",
                "  ->extend(~y:x|$x.zz * $x.t)\n",
                "  ->extend(over(~[sid, curve], ~t->ascending()), ~[t0:{p,w,r|$p->lag($r).t}, z0:{p,w,r|$p->lag($r).zz},"
                        + " y0:{p,w,r|$p->lag($r).y}, tn:{p,w,r|$p->lead($r).t}, p0:{p,w,r|$p->lag($r).pillar}]);\n",
                "let seg = $kn->filter(x|$x.t0->isNotEmpty())\n",
                "  ->project(~[ss:x|$x.sid, sc:x|$x.curve, interp:x|$x.interp, extrap:x|$x.extrap, kind:x|'I', a:x|$x.t0->toOne(),"
                        + " b:x|$x.t, za:x|$x.z0->toOne(), zb:x|$x.zz, ya:x|$x.y0->toOne(), yb:x|$x.y, sl:x|0.0,"
                        + " pa:x|$x.p0->toOne(), pb:x|$x.pillar, ta:x|0.0])\n",
                "  ->concatenate($kn->filter(x|$x.tn->isEmpty())->project(~[ss:x|$x.sid, sc:x|$x.curve, interp:x|$x.interp,"
                        + " extrap:x|$x.extrap, kind:x|'E', a:x|$x.t, b:x|1000000.0, za:x|$x.zz, zb:x|$x.zz, ya:x|$x.y, yb:x|$x.y,\n",
                "     sl:x|if($x.extrap == 'FLAT_ZERO', |$x.zz, |if($x.interp == 'LINEAR_ZERO',"
                        + " |$x.zz + ($x.t * (($x.zz - $x.z0->toOne()) / ($x.t - $x.t0->toOne()))),"
                        + " |($x.y - $x.y0->toOne()) / ($x.t - $x.t0->toOne()))),"
                        + " pa:x|$x.p0->toOne(), pb:x|$x.pillar, ta:x|$x.t0->toOne()]));\n",
                "let gpts = #>{e::DB.curves}#->join($sids, JoinKind.INNER, {a,b|true})->lateral(t|range(0, 8600)->flatten(~k))\n",
                "  ->project(~[gs:x|$x.sid, gc:x|$x.curve, gkey:x|((($x.sid * 10) + $x.cid) * 100000) + $x.k->toOne(),"
                        + " t:x|$x.k->toOne()->toFloat() / 365.0])\n",
                "  ->join($seg, JoinKind.INNER, {a,b|(((($a.gs == $b.ss) && ($a.gc == $b.sc)) && ($a.t >= $b.a)) && ($a.t <= $b.b))"
                        + " && (($a.t > $b.a) || ($b.a == 0.0))});\n",
                "let grid = $gpts->project(~[gkey:x|$x.gkey, df:x|exp(0.0 - if($x.kind == 'E', |$x.ya + ($x.sl * ($x.t - $x.a)),\n",
                "     |if($x.interp == 'LINEAR_ZERO', |($x.za + (($x.zb - $x.za) * (($x.t - $x.a) / ($x.b - $x.a)))) * $x.t,\n",
                "     |$x.ya + (($x.yb - $x.ya) * (($x.t - $x.a) / ($x.b - $x.a))))))]);\n");
    }

    /** What the curves do not change, once: the term-rate coupons' index dates, the overnight coupons' days, the FRA's
     *  and the deposit's dates. */
    static String libDatesS() {
        return String.join("",
                "let ib0 = $cp->filter(x|$x.kind == 'IBOR')->join(" + INDICES + ", JoinKind.INNER, {a,b|$a.idx == $b.ix})\n",
                adj("ici", "s", "i", "fol"),
                "  ->extend(~v:x|$x.i_fol)\n",
                "  ->extend(~v3:x|adjust($x.v, $x.tenor, " + MONTHS + "))\n",
                adj("ici", "v", "j", "beom"),
                adj("ici", "v3", "m", "fol", "pre", "mf", "eomb"),
                "  ->extend(~mat:x|if(($x.ieom == 1) && ($x.j_beom == 1), |$x.m_eomb, |" + pick("ibdc", "m") + "))\n",
                "  ->project(~[trade:x|$x.st, dir:x|$x.dir, s:x|$x.s, pay:x|$x.pay, dcid:x|$x.dcid, pcid:x|$x.pcid, v:x|$x.v,"
                        + " mat:x|$x.mat, notional:x|$x.notional, rate:x|$x.rate, yf:x|$x.yf]);\n",
                "let oc0 = $cp->filter(x|$x.kind == 'OIS')->join(" + INDICES + ", JoinKind.INNER, {a,b|$a.idx == $b.ix})\n",
                adj("ici", "s", "os", "bk"),
                adj("ici", "e", "oe", "bk", "biz"),
                "  ->extend(~n:x|(($x.oe_bk + 1) - $x.oe_biz) - $x.os_bk)\n",
                "  ->extend(~ilo:x|if($x.lookback == 0, |$x.os_bk + ($x.n - $x.lockout), |$x.os_bk))\n",
                "  ->extend(~ihi:x|$x.os_bk + ($x.n - 1))\n",
                bd("$a.os_bk", "v0"),
                bd("($a.os_bk + ($a.n - $a.lockout))", "vt"),
                "  ->project(~[st:x|$x.st, sl:x|$x.sl, s:x|$x.s, e:x|$x.e, dir:x|$x.dir, pay:x|$x.pay, dcid:x|$x.dcid,"
                        + " pcid:x|$x.pcid, notional:x|$x.notional, rate:x|$x.rate, yf:x|$x.yf, lookback:x|$x.lookback,"
                        + " lockout:x|$x.lockout, os_bk:x|$x.os_bk, n:x|$x.n, ilo:x|$x.ilo, ihi:x|$x.ihi, v0:x|$x.v0, vt:x|$x.vt]);\n",
                "let od0 = $oc0->lateral(t|range(floor($t.ilo->toFloat()), floor($t.ihi->toFloat()) + 1)->flatten(~dd))\n",
                "  ->extend(~di:x|$x.dd->toOne())\n",
                bd("$a.di", "dv"),
                "  ->extend(~i:x|$x.di - $x.os_bk)\n",
                bd("($a.di + 1)", "dn"),
                "  ->extend(~fi:x|($x.os_bk + if($x.i < (($x.n - 1) - $x.lockout), |$x.i, |($x.n - 1) - $x.lockout)) - $x.lookback)\n",
                bd("$a.fi", "fd"),
                bd("($a.fi + 1)", "fn"),
                "  ->project(~[st:x|$x.st, sl:x|$x.sl, s:x|$x.s, pcid:x|$x.pcid, fd:x|$x.fd, fn:x|$x.fn,\n",
                "     al:x|dateDiff(if($x.i == 0, |$x.s, |$x.dv), if(($x.i + 1) == $x.n, |$x.e, |$x.dn), " + DAYS
                        + ")->toFloat() / 360.0,\n",
                "     be:x|dateDiff($x.fd, $x.fn, " + DAYS + ")->toFloat() / 360.0]);\n",
                "let fra0 = #>{e::DB.fras}#->join(" + INDICES + ", JoinKind.INNER, {a,b|$a.fidx == $b.ix})\n",
                "  ->extend(~ccy:x|'EUR')\n",
                DCID,
                adj("ici", "fm", "fz", "fol", "pre", "mf"),
                "  ->extend(~mat:x|" + pick("ibdc", "fz") + ")\n",
                "  ->project(~[trade:x|$x.trade, fv:x|$x.fv, mat:x|$x.mat, k:x|$x.k, notional:x|$x.notional, dir:x|$x.dir,"
                        + " pcid:x|$x.pcid, dcid:x|$x.dcid]);\n",
                "let dep0 = #>{e::DB.deposits}#\n",
                DCID,
                "  ->project(~[trade:x|$x.trade, notional:x|$x.notional, ds:x|$x.ds, de:x|$x.de, k:x|$x.k, dcid:x|$x.dcid]);\n");
    }

    /** Each scenario's coupons, FRA and deposit: the dates above, crossed with the scenarios, then the curves'
     *  lookups keyed by scenario. */
    static String libPriceS() {
        return String.join("",
                "let fx = $cp->filter(x|$x.kind == 'FIXED')->project(~[trade:x|$x.st, dir:x|$x.dir, pay:x|$x.pay,"
                        + " dcid:x|$x.dcid, amount:x|($x.notional * $x.rate) * $x.yf])\n",
                XS,
                "  ->project(~[sid:x|$x.sid, trade:x|$x.trade, dir:x|$x.dir, pay:x|$x.pay, dcid:x|$x.dcid, amount:x|$x.amount]);\n",
                "let ib = $ib0\n", XS,
                dfs("pcid", "v", "qv"),
                dfs("pcid", "mat", "qm"),
                "  ->project(~[sid:x|$x.sid, trade:x|$x.trade, dir:x|$x.dir, pay:x|$x.pay, dcid:x|$x.dcid,\n",
                "     amount:x|($x.notional * (((($x.qv / $x.qm) - 1.0) / (dateDiff($x.v, $x.mat, " + DAYS
                        + ")->toFloat() / 360.0)) + $x.rate)) * $x.yf]);\n",
                "let od = $od0\n", XS,
                dfs("pcid", "fd", "pfd"),
                dfs("pcid", "fn", "pfn"),
                "  ->extend(~g:x|log(1.0 + (((($x.pfd / $x.pfn) - 1.0) / $x.be) * $x.al)))\n",
                "  ->groupBy(~[sid, st, sl, s], ~[gs:x|$x.g:y|$y->plus()]);\n",
                "let os = $oc0\n", XS,
                dfs("pcid", "v0", "p0"),
                dfs("pcid", "vt", "pt"),
                "  ->extend(~tf:x|if($x.lookback == 0, |$x.p0 / $x.pt, |1.0))\n",
                "  ->join($od->project(~[gsid:x|$x.sid, gt:x|$x.st, gl:x|$x.sl, gss:x|$x.s, gs:x|$x.gs]), JoinKind.LEFT,"
                        + " {a,b|((($a.sid == $b.gsid) && ($a.st == $b.gt)) && ($a.sl == $b.gl)) && ($a.s == $b.gss)})\n",
                "  ->project(~[sid:x|$x.sid, trade:x|$x.st, dir:x|$x.dir, pay:x|$x.pay, dcid:x|$x.dcid,\n",
                "     amount:x|($x.notional * (((($x.tf * exp(if($x.gs->isEmpty(), |0.0, |$x.gs->toOne()))) - 1.0) / (dateDiff($x.s,"
                        + " $x.e, " + DAYS + ")->toFloat() / 360.0)) + $x.rate)) * $x.yf]);\n",
                "let cpn = $fx->concatenate($ib)->concatenate($os);\n",
                "let fra = $fra0\n", XS,
                dfs("pcid", "fv", "qv"),
                dfs("pcid", "mat", "qm"),
                dfs("dcid", "fv", "qd"),
                "  ->extend(~tt:x|dateDiff($x.fv, $x.mat, " + DAYS + ")->toFloat() / 360.0)\n",
                "  ->extend(~ff:x|(($x.qv / $x.qm) - 1.0) / $x.tt)\n",
                "  ->project(~[sid:x|$x.sid, trade:x|$x.trade, pv:x|(((($x.notional * $x.dir->toFloat()) * ($x.ff - $x.k))"
                        + " * $x.tt) / (1.0 + ($x.ff * $x.tt))) * $x.qd]);\n",
                "let dep = $dep0\n", XS,
                dfs("dcid", "ds", "qs"),
                dfs("dcid", "de", "qe"),
                "  ->project(~[sid:x|$x.sid, trade:x|$x.trade, pv:x|($x.notional * ((1.0 + ($x.k * (dateDiff($x.ds, $x.de, "
                        + DAYS + ")->toFloat() / 360.0))) * $x.qe)) - ($x.notional * $x.qs)]);\n");
    }

    /** The book's NPVs under every scenario, in one query. */
    static String riskQuery() {
        return "{|" + libCal() + libLegs() + libCurveS("") + libDatesS() + libPriceS()
                + "$cpn->filter(x|$x.pay > $vd)\n" + dfs("dcid", "pay", "pd")
                + "  ->project(~[sid:x|$x.sid, trade:x|$x.trade, pv:x|($x.dir->toFloat() * $x.amount) * $x.pd])\n"
                + "  ->concatenate($fra)->concatenate($dep)\n"
                + "  ->groupBy(~[sid, trade], ~[npv:x|$x.pv:y|$y->plus()])->sort([~sid->ascending(), ~trade->ascending()]);}";
    }

    /** Join the sensitivity grid on (the left's curve-number column, the left's date column): one row for each knot the
     *  day's log discount factor moves with, bringing the knot's curve, its pillar and the derivative as p_cv, p_pl,
     *  p_s. */
    static String sens(String cid, String date, String p) {
        return "  ->extend(~" + p + "_key:x|($x." + cid + " * 100000) + dateDiff(%2026-12-21, $x." + date + ", " + DAYS + "))\n"
                + "  ->join($sg->project(~[" + p + "_k:x|$x.skey, " + p + "_cv:x|$x.scv, " + p + "_pl:x|$x.sp, " + p
                + "_s:x|$x.s]), JoinKind.INNER, {a,b|$a." + p + "_key == $b." + p + "_k})\n";
    }

    /** A sensitivity row: the trade, the knot, the factor times the knot's derivative. */
    static String row(String factor, String p) {
        return "  ->project(~[trade:x|$x.trade, cv:x|$x." + p + "_cv, pl:x|$x." + p + "_pl, d:x|(" + factor + ") * $x." + p
                + "_s])";
    }

    /** Exact deltas by the chain rule, as rows: every discount factor a price reads moves with at most two knots
     *  (three after the last knot with a flat forward), so each lookup becomes at most two sensitivity rows, and a
     *  trade's delta to a knot is their sum. */
    static String libDelta() {
        String a = "if($x.kind == 'E', |if($x.extrap == 'FLAT_ZERO', |0.0, |if($x.interp == 'LINEAR_ZERO',"
                + " |0.0 - (($x.t - $x.a) * ($x.a / ($x.a - $x.ta))), |0.0 - (($x.t - $x.a) * ($x.ta / ($x.a - $x.ta))))),"
                + " |if($x.interp == 'LINEAR_ZERO', |(1.0 - (($x.t - $x.a) / ($x.b - $x.a))) * $x.t,"
                + " |$x.a * (1.0 - (($x.t - $x.a) / ($x.b - $x.a)))))";
        String b = "if($x.kind == 'E', |if($x.extrap == 'FLAT_ZERO', |$x.t, |if($x.interp == 'LINEAR_ZERO',"
                + " |$x.a + (($x.t - $x.a) * (1.0 + ($x.a / ($x.a - $x.ta)))), |$x.a + (($x.t - $x.a) * ($x.a / ($x.a - $x.ta))))),"
                + " |if($x.interp == 'LINEAR_ZERO', |(($x.t - $x.a) / ($x.b - $x.a)) * $x.t, |$x.b * (($x.t - $x.a) / ($x.b - $x.a))))";
        return String.join("",
                // the sensitivity grid: the derivative of each day's -log(discount factor) by each knot's zero rate
                "let sg = $gpts->project(~[skey:x|$x.gkey, scv:x|$x.gc, sp:x|$x.pa, s:x|" + a + "])\n",
                "  ->concatenate($gpts->project(~[skey:x|$x.gkey, scv:x|$x.gc, sp:x|$x.pb, s:x|" + b + "]))\n",
                "  ->filter(x|$x.s != 0.0);\n",
                // fixed coupons: the payment's discount factor
                "let dfx = $cp->filter(x|($x.kind == 'FIXED') && ($x.pay > $vd))\n",
                "  ->project(~[trade:x|$x.st, dir:x|$x.dir, pay:x|$x.pay, dcid:x|$x.dcid, amount:x|($x.notional * $x.rate) * $x.yf])\n",
                df("dcid", "pay", "pd"),
                sens("dcid", "pay", "w"),
                row("0.0 - (($x.dir->toFloat() * $x.amount) * $x.pd)", "w"), ";\n",
                // term-rate coupons: the forward's two factors on the index's curve, the payment's on the discount curve
                "let dib = $ib0->filter(x|$x.pay > $vd)\n",
                df("pcid", "v", "qv"), df("pcid", "mat", "qm"), df("dcid", "pay", "pd"),
                "  ->extend(~tau:x|dateDiff($x.v, $x.mat, " + DAYS + ")->toFloat() / 360.0)\n",
                "  ->extend(~pv:x|($x.dir->toFloat() * (($x.notional * (((($x.qv / $x.qm) - 1.0) / $x.tau) + $x.rate)) * $x.yf))"
                        + " * $x.pd)\n",
                "  ->extend(~kk:x|((($x.dir->toFloat() * $x.notional) * $x.yf) * $x.pd) * (($x.qv / $x.qm) / $x.tau));\n",
                "let dibr = $dib\n", sens("pcid", "v", "w"), row("0.0 - $x.kk", "w"), "\n",
                "  ->concatenate($dib\n", sens("pcid", "mat", "w"), row("$x.kk", "w"), ")\n",
                "  ->concatenate($dib\n", sens("dcid", "pay", "w"), row("0.0 - $x.pv", "w"), ");\n",
                // overnight coupons: each day's weight u, the derivative of its log growth by the log of its two
                // factors' ratio; the compounded factor C; M = dir N yf P(pay) C / tau
                "let dod = $od0\n",
                df("pcid", "fd", "pfd"), df("pcid", "fn", "pfn"),
                "  ->extend(~f:x|(($x.pfd / $x.pfn) - 1.0) / $x.be)\n",
                "  ->extend(~g:x|log(1.0 + ($x.f * $x.al)))\n",
                "  ->extend(~u:x|(($x.al / (1.0 + ($x.f * $x.al))) * ($x.pfd / $x.pfn)) / $x.be);\n",
                "let dgs = $dod->groupBy(~[st, sl, s], ~[gs:x|$x.g:y|$y->plus()]);\n",
                "let dgr = $dod\n", sens("pcid", "fd", "w"),
                "  ->project(~[st:x|$x.st, sl:x|$x.sl, s:x|$x.s, cv:x|$x.w_cv, pl:x|$x.w_pl, gd:x|0.0 - ($x.u * $x.w_s)])\n",
                "  ->concatenate($dod\n", sens("pcid", "fn", "w"),
                "  ->project(~[st:x|$x.st, sl:x|$x.sl, s:x|$x.s, cv:x|$x.w_cv, pl:x|$x.w_pl, gd:x|$x.u * $x.w_s]))\n",
                "  ->groupBy(~[st, sl, s, cv, pl], ~[gg:x|$x.gd:y|$y->plus()]);\n",
                "let doc = $oc0->filter(x|$x.pay > $vd)\n",
                df("pcid", "v0", "p0"), df("pcid", "vt", "pt"), df("dcid", "pay", "pd"),
                "  ->extend(~tf:x|if($x.lookback == 0, |$x.p0 / $x.pt, |1.0))\n",
                "  ->join($dgs->project(~[gt:x|$x.st, gl:x|$x.sl, gss:x|$x.s, gs:x|$x.gs]), JoinKind.LEFT,"
                        + " {a,b|(($a.st == $b.gt) && ($a.sl == $b.gl)) && ($a.s == $b.gss)})\n",
                "  ->extend(~cc:x|$x.tf * exp(if($x.gs->isEmpty(), |0.0, |$x.gs->toOne())))\n",
                "  ->extend(~tc:x|dateDiff($x.s, $x.e, " + DAYS + ")->toFloat() / 360.0)\n",
                "  ->extend(~pv:x|($x.dir->toFloat() * (($x.notional * ((($x.cc - 1.0) / $x.tc) + $x.rate)) * $x.yf)) * $x.pd)\n",
                "  ->extend(~mm:x|(((($x.dir->toFloat() * $x.notional) * $x.yf) * $x.pd) * $x.cc) / $x.tc)\n",
                "  ->project(~[trade:x|$x.st, st:x|$x.st, sl:x|$x.sl, s:x|$x.s, lookback:x|$x.lookback, pcid:x|$x.pcid,"
                        + " dcid:x|$x.dcid, v0:x|$x.v0, vt:x|$x.vt, pay:x|$x.pay, pv:x|$x.pv, mm:x|$x.mm]);\n",
                "let dosr = $doc->join($dgr->project(~[ht:x|$x.st, hl:x|$x.sl, hs:x|$x.s, h_cv:x|$x.cv, h_pl:x|$x.pl,"
                        + " h_s:x|$x.gg]), JoinKind.INNER, {a,b|(($a.st == $b.ht) && ($a.sl == $b.hl)) && ($a.s == $b.hs)})\n",
                row("$x.mm", "h"), "\n",
                "  ->concatenate($doc->filter(x|$x.lookback == 0)\n", sens("pcid", "v0", "w"), row("0.0 - $x.mm", "w"), ")\n",
                "  ->concatenate($doc->filter(x|$x.lookback == 0)\n", sens("pcid", "vt", "w"), row("$x.mm", "w"), ")\n",
                "  ->concatenate($doc\n", sens("dcid", "pay", "w"), row("0.0 - $x.pv", "w"), ");\n",
                // the FRA: X = qv / qm - 1; dPV/dX = N dir qd (1 + k tt) / (1 + X)^2
                "let dfra = $fra0\n",
                df("pcid", "fv", "qv"), df("pcid", "mat", "qm"), df("dcid", "fv", "qd"),
                "  ->extend(~tt:x|dateDiff($x.fv, $x.mat, " + DAYS + ")->toFloat() / 360.0)\n",
                "  ->extend(~ff:x|(($x.qv / $x.qm) - 1.0) / $x.tt)\n",
                "  ->extend(~pv:x|(((($x.notional * $x.dir->toFloat()) * ($x.ff - $x.k)) * $x.tt) / (1.0 + ($x.ff * $x.tt))) * $x.qd)\n",
                "  ->extend(~kk:x|((($x.notional * $x.dir->toFloat()) * $x.qd) * (1.0 + ($x.k * $x.tt))) * ($x.qm / $x.qv));\n",
                "let dfrar = $dfra\n", sens("pcid", "fv", "w"), row("0.0 - $x.kk", "w"), "\n",
                "  ->concatenate($dfra\n", sens("pcid", "mat", "w"), row("$x.kk", "w"), ")\n",
                "  ->concatenate($dfra\n", sens("dcid", "fv", "w"), row("0.0 - $x.pv", "w"), ");\n",
                // the deposit: its two flows
                "let ddep = $dep0\n",
                df("dcid", "ds", "qs"), df("dcid", "de", "qe"),
                "  ->extend(~ae:x|($x.notional * (1.0 + ($x.k * (dateDiff($x.ds, $x.de, " + DAYS
                        + ")->toFloat() / 360.0)))) * $x.qe)\n",
                "  ->extend(~bs:x|$x.notional * $x.qs);\n",
                "let ddepr = $ddep\n", sens("dcid", "de", "w"), row("0.0 - $x.ae", "w"), "\n",
                "  ->concatenate($ddep\n", sens("dcid", "ds", "w"), row("$x.bs", "w"), ");\n");
    }

    /** Every trade's exact delta to every knot it moves with, the base curves (scenario 0, no shift). */
    static String deltaQuery() {
        return "{|" + libCal() + libLegs() + libCurveS("->filter(x|$x.sid == 0)") + libDatesS() + libDelta()
                + "$dfx->concatenate($dibr)->concatenate($dosr)->concatenate($dfrar)->concatenate($ddepr)\n"
                + "  ->groupBy(~[trade, cv, pl], ~[delta:x|$x.d:y|$y->plus()])"
                + "->sort([~trade->ascending(), ~cv->ascending(), ~pl->ascending()]);}";
    }

    record RiskPlans(ExecutionPlan scenarios, ExecutionPlan deltas, ExecutionPlan npv) {
    }

    static RiskPlans riskPlans(TestBackend backend) {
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
        return new RiskPlans(Compiler.query(ctx, riskQuery()).executionPlan("e::RT"),
                Compiler.query(ctx, deltaQuery()).executionPlan("e::RT"),
                Compiler.query(ctx, npvQuery()).executionPlan("e::RT"));
    }

    static void loadScen(Fixture f) throws Exception {
        f.execute("DELETE FROM scen");
        for (String line : Files.readAllLines(dir().resolve("risk_scen.sql"))) {
            String st = line.trim();
            if (!st.isEmpty()) {
                f.execute(st.substring(0, st.length() - 1));
            }
        }
    }

    /** QuantLib's scenario NPVs: sid|trade to NPV. */
    static Map<String, Double> scenRefs() throws Exception {
        Map<String, Double> m = new HashMap<>();
        for (String l : Files.readAllLines(dir().resolve("risk_expected.txt"))) {
            if (!l.isBlank()) {
                String[] p = l.split(",");
                m.put(p[0] + "|" + p[1], Double.parseDouble(p[2]));
            }
        }
        return m;
    }

    /** QuantLib's deltas under one curve set-up: trade|curve|pillar to delta. */
    static Map<String, Double> deltaRefs(String interp, String extrap) throws Exception {
        Map<String, Double> m = new LinkedHashMap<>();
        for (String l : Files.readAllLines(dir().resolve("risk_deltas.txt"))) {
            String[] p = l.split(",");
            if (p.length == 6 && p[0].equals(interp) && p[1].equals(extrap)) {
                m.put(p[2] + "|" + p[3] + "|" + p[4], Double.parseDouble(p[5]));
            }
        }
        return m;
    }

    static final String[] CURVE_NAMES = {"EUR_D", "EUR_3M", "USD_D"};
    static final String[] PILLARS = {"1W", "1M", "3M", "6M", "1Y", "2Y", "3Y", "5Y", "7Y", "10Y", "15Y", "20Y"};

    /** A scenario answer as sid|trade to NPV. */
    static Map<String, Double> scenNpvs(String csv) {
        Map<String, Double> out = new HashMap<>();
        for (String[] r : rows(csv)) {
            out.put(r[0] + "|" + r[1], Double.parseDouble(r[2]));
        }
        return out;
    }

    /** A delta answer as trade|curve|pillar to delta. */
    static Map<String, Double> deltas(String csv) {
        Map<String, Double> out = new HashMap<>();
        for (String[] r : rows(csv)) {
            out.put(r[0] + "|" + r[1] + "|" + r[2], Double.parseDouble(r[3]));
        }
        return out;
    }

    /** How two sets of deltas differ: the worst absolute difference, and the worst relative to the trade's largest delta
     *  (zero where one side has no row). */
    static String deltaDiff(Map<String, Double> lite, Map<String, Double> ref) {
        Map<String, Double> scale = new HashMap<>();
        for (Map.Entry<String, Double> e : ref.entrySet()) {
            scale.merge(e.getKey().split("\\|")[0], Math.abs(e.getValue()), Math::max);
        }
        double worstAbs = 0;
        double worstRel = 0;
        String where = "";
        int n = 0;
        java.util.Set<String> keys = new java.util.HashSet<>(ref.keySet());
        keys.addAll(lite.keySet());
        for (String k : keys) {
            double a = lite.getOrDefault(k, 0.0);
            double b = ref.getOrDefault(k, 0.0);
            double s = Math.max(1.0, scale.getOrDefault(k.split("\\|")[0], 1.0));
            double d = Math.abs(a - b);
            n++;
            if (d / s > worstRel) {
                worstRel = d / s;
                where = k + " (lite " + a + ", reference " + b + ")";
            }
            worstAbs = Math.max(worstAbs, d);
        }
        return String.format(Locale.ROOT, "%d deltas, worst |diff| %.2e, worst relative to the trade's largest delta %.1e at %s",
                n, worstAbs, worstRel, where);
    }

    /** The risk spike on DuckDB, the base book: every scenario's NPVs against QuantLib; lite's own 1bp central
     *  differences against QuantLib's; the exact deltas under all four curve set-ups against QuantLib's
     *  Richardson-improved central differences; and the times. */
    static void risk() throws Exception {
        TestBackend duck = TestBackends.platform();
        String label = "SPIKE RISK " + duck.type();
        RiskPlans p = riskPlans(duck);
        System.out.printf(Locale.ROOT, "%s: scenarios SQL %d chars; deltas SQL %d chars; one NPV SQL %d chars%n", label,
                p.scenarios().answerSql().statement().length(), p.deltas().answerSql().statement().length(),
                p.npv().answerSql().statement().length());
        Map<String, Double> refs = scenRefs();
        try (Sessions.Session c = duck.openSession(); Fixture f = Fixture.on(c, duck.type())) {
            setUp(f, duck.type());
            loadScen(f);
            setCurves(f, "LINEAR_ZERO", "FLAT_FWD");
            Timed one = time(p.npv(), c, 3);
            Timed sc;
            try {
                sc = time(p.scenarios(), c, 3);
            } catch (Throwable t) {
                System.out.println(label + ": SCENARIOS REFUSED: " + String.valueOf(t).lines().findFirst().orElse(""));
                throw t;
            }
            Map<String, Double> got = scenNpvs(sc.csv());
            double worst = 0;
            String where = "";
            int n = 0;
            for (Map.Entry<String, Double> e : refs.entrySet()) {
                Double v = got.get(e.getKey());
                double d = v == null ? Double.POSITIVE_INFINITY : Math.abs(v - e.getValue());
                n++;
                if (d > worst) {
                    worst = d;
                    where = e.getKey();
                }
            }
            System.out.printf(Locale.ROOT, "%s: %d scenarios x 9 trades in one query: best %.1f ms (one NPV: %.1f ms); %d"
                    + " NPVs against QuantLib (lite rows %d), worst |diff| %.2e at %s%n", label, refs.size() / 9, sc.ms(),
                    one.ms(), n, got.size(), worst, where);
            // lite's own 1bp central differences, against QuantLib's at the same bump and its Richardson deltas
            Map<String, Double> bumpLite = new HashMap<>();
            Map<String, Double> bumpQl = new HashMap<>();
            Map<String, Double> oneSided = new HashMap<>();
            for (int ci = 0; ci < 3; ci++) {
                for (int pi = 0; pi < 12; pi++) {
                    int up = 1 + 2 * (ci * 12 + pi);
                    for (int t : new int[] {1, 2, 3, 4, 5, 6, 7, 20, 30}) {
                        String k = t + "|" + CURVE_NAMES[ci] + "|" + PILLARS[pi];
                        bumpLite.put(k, (got.get(up + "|" + t) - got.get((up + 1) + "|" + t)) / 2e-4);
                        bumpQl.put(k, (refs.get(up + "|" + t) - refs.get((up + 1) + "|" + t)) / 2e-4);
                        oneSided.put(k, (got.get(up + "|" + t) - got.get("0|" + t)) / 1e-4);
                    }
                }
            }
            Map<String, Double> rich = deltaRefs("LINEAR_ZERO", "FLAT_FWD");
            System.out.println(label + ": lite's 1bp central bumps against QuantLib's 1bp central bumps: "
                    + deltaDiff(bumpLite, bumpQl));
            System.out.println(label + ": lite's 1bp central bumps against QuantLib's exact-ish deltas (Richardson): "
                    + deltaDiff(bumpLite, rich));
            System.out.println(label + ": lite's 1bp one-sided bumps against QuantLib's exact-ish deltas: "
                    + deltaDiff(oneSided, rich));
            // exact deltas, four curve set-ups
            for (String[] cfg : CONFIGS) {
                setCurves(f, cfg[0], cfg[1]);
                Timed d;
                try {
                    d = time(p.deltas(), c, 3);
                } catch (Throwable t) {
                    System.out.println(label + ": DELTAS REFUSED: " + String.valueOf(t).lines().findFirst().orElse(""));
                    throw t;
                }
                Timed base = time(p.npv(), c, 3);
                System.out.printf(Locale.ROOT, "%s %s/%s: exact deltas best %.1f ms (one NPV %.1f ms); %s%n", label, cfg[0],
                        cfg[1], d.ms(), base.ms(), deltaDiff(deltas(d.csv()), deltaRefs(cfg[0], cfg[1])));
            }
        }
    }

    /** book() deletes the FRA and the deposit on slices other than 0; slice 0 needs them back after another slice. */
    static void setUpOthers(Fixture f, int slice) throws Exception {
        if (slice != 0) {
            return;
        }
        f.execute("DELETE FROM fras");
        f.execute("DELETE FROM deposits");
        for (String line : Files.readAllLines(dir().resolve("lr_data.sql"))) {
            String st = line.trim();
            if (st.startsWith("INSERT INTO fras") || st.startsWith("INSERT INTO deposits")) {
                f.execute(st.substring(0, st.length() - 1));
            }
        }
    }

    /** The risk spike at scale on one DuckDB: the scaled book (copy 0 is the base book, checked against QuantLib)
     *  under every scenario in one query, and its exact deltas, at growing sizes. SPIKE_SCEN limits the scenarios to the
     *  first n (sid < n). */
    static void riskScale() throws Exception {
        TestBackend duck = TestBackends.platform();
        String label = "SPIKE RISK SCALE " + duck.type();
        RiskPlans p = riskPlans(duck);
        Map<String, Double> refs = scenRefs();
        Map<String, Double> drefs = deltaRefs("LINEAR_ZERO", "FLAT_FWD");
        String limit = System.getenv("SPIKE_SCEN");
        int copies = copies();
        try (Sessions.Session c = duck.openSession(); Fixture f = Fixture.on(c, duck.type())) {
            // 15 GB on this machine: the JVM's 4 GB, DuckDB's 8, the rest spills (12 was killed at 100k x 89)
            f.execute("SET memory_limit = '8GB'");
            f.execute("SET max_temp_directory_size = '12GB'");
            setUp(f, duck.type());
            loadScen(f);
            if (limit != null) {
                f.execute("DELETE FROM scen WHERE \"sid\" >= " + Integer.parseInt(limit));
            }
            int nScen;
            try (Fixture.Read r = f.read("SELECT COUNT(DISTINCT \"sid\") FROM scen")) {
                nScen = ((Number) r.rows().get(0).get(0)).intValue();
            }
            setCurves(f, "LINEAR_ZERO", "FLAT_FWD");
            for (int n : new int[] {1, Math.max(1, copies / 100), Math.max(1, copies / 10), copies}) {
                book(f, duck.type(), n, 1, 0);
                Timed one = time(p.npv(), c, 1);
                int swaps = npvs(one.csv()).size() - 2;
                Timed d = time(p.deltas(), c, 1);
                Map<String, Double> dl = deltas(d.csv());
                Map<String, Double> d0 = new HashMap<>();
                for (Map.Entry<String, Double> e : dl.entrySet()) {
                    if (drefs.containsKey(e.getKey())) {
                        d0.put(e.getKey(), e.getValue());
                    }
                }
                System.out.printf(Locale.ROOT, "%s %d swaps: one NPV %.0f ms; exact deltas %.0f ms (%d rows), copy 0 against"
                        + " QuantLib: %s%n", label, swaps, one.ms(), d.ms(), dl.size(), deltaDiff(d0, drefs));
                // the scenarios, the book in k slices one after another (SPIKE_SLICES at the largest size; the book
                // as one slice below it), each slice's answer kept
                int k = n == copies && System.getenv("SPIKE_SLICES") != null ? Integer.parseInt(System.getenv("SPIKE_SLICES")) : 1;
                double ms = 0;
                Map<String, Double> got = new HashMap<>();
                boolean failed = false;
                double slowest = 0;
                for (int slice = 0; slice < k && !failed; slice++) {
                    // each slice in a fresh DuckDB (as each would be on its own machine), the book's slice alone in it
                    Sessions.Session sc0 = k > 1 ? duck.openSession() : c;
                    Fixture sf = k > 1 ? Fixture.on(sc0, duck.type()) : f;
                    try {
                        if (k > 1) {
                            sf.execute("SET memory_limit = '8GB'");
                            sf.execute("SET max_temp_directory_size = '12GB'");
                            setUp(sf, duck.type());
                            loadScen(sf);
                            if (limit != null) {
                                sf.execute("DELETE FROM scen WHERE \"sid\" >= " + Integer.parseInt(limit));
                            }
                            setCurves(sf, "LINEAR_ZERO", "FLAT_FWD");
                            book(sf, duck.type(), n, k, slice);
                        }
                        Timed sc = time(p.scenarios(), sc0, 1);
                        slowest = Math.max(slowest, sc.ms());
                        ms += sc.ms();
                        got.putAll(scenNpvs(sc.csv()));
                        if (k > 1) {
                            System.out.printf(Locale.ROOT, "%s   slice %d of %d: %.0f ms%n", label, slice + 1, k, sc.ms());
                        }
                    } catch (Throwable t) {
                        System.out.println(label + " " + swaps + " swaps: SCENARIOS FAILED: "
                                + String.valueOf(t).lines().findFirst().orElse(""));
                        failed = true;
                    } finally {
                        if (k > 1) {
                            sf.close();
                            sc0.close();
                        }
                    }
                }
                if (k > 1) {
                    System.out.printf(Locale.ROOT, "%s   %d slices, each in a fresh DuckDB: the slowest %.0f ms (on %d machines,"
                            + " the wall), all %.0f ms one after another%n", label, k, slowest, k, ms);
                }
                if (failed) {
                    continue;
                }
                Timed sc = new Timed(ms, null);
                double worst = 0;
                int checked = 0;
                for (Map.Entry<String, Double> e : refs.entrySet()) {
                    Double v = got.get(e.getKey());
                    if (Integer.parseInt(e.getKey().split("\\|")[0]) < nScen) {
                        checked++;
                        worst = Math.max(worst, v == null ? Double.POSITIVE_INFINITY : Math.abs(v - e.getValue()));
                    }
                }
                System.out.printf(Locale.ROOT, "%s %d swaps x %d scenarios = %d repricings%s: %.0f ms, %.2f us a repricing (one"
                        + " NPV: %.2f us a swap); copy 0: %d NPVs against QuantLib, worst |diff| %.2e; %d answers%n", label, swaps,
                        nScen, (long) swaps * nScen, k > 1 ? " in " + k + " slices one after another" : "", sc.ms(),
                        sc.ms() * 1000 / ((double) swaps * nScen), one.ms() * 1000 / swaps, checked, worst, got.size());
            }
        }
    }

    @Test
    void spike() throws Exception {
        String only = System.getenv("SPIKE_ONLY");
        if (only == null) {
            run(TestBackends.platform(), 3);
            return;
        }
        switch (only) {
            case "Postgres" -> run(TestBackends.of(DatabaseType.Postgres), 1);
            case "Scale" -> scale();
            case "Snowflake" -> cloud(DatabaseType.Snowflake);
            case "Databricks" -> cloud(DatabaseType.Databricks);
            case "Risk" -> risk();
            case "RiskScale" -> riskScale();
            default -> throw new IllegalStateException("SPIKE_ONLY is Postgres, Scale, Snowflake, Databricks, Risk or RiskScale, not "
                    + only);
        }
    }
}
