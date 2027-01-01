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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.legend.integration.PricingSpikeLrTest.DAYS;
import static com.legend.integration.PricingSpikeLrTest.INDICES;
import static com.legend.integration.PricingSpikeLrTest.MONTHS;
import static com.legend.integration.PricingSpikeLrTest.adj;
import static com.legend.integration.PricingSpikeLrTest.pick;

/** SPIKE (2026-12-21, pricing spike 5, not for main): two EUR curves bootstrapped from market quotes in lite's Pure,
 *  in dependency order, against QuantLib (curve_ref.py): the overnight curve EUR_D from ESTR OIS (1W to 20Y), then
 *  the term curve EUR_3M from a deposit, three FRAs and swaps against E3M discounted on EUR_D, each under linear zero
 *  rates or log-linear discount factors. The instruments are the linear-rates spike's legs and FRAs, scheduled by its
 *  calendars. A bootstrap is a recursion, one Newton step a round: the state row (scenario, curve, pillar k, iteration,
 *  the iterate, the last step, the two knots before) moves to pillar k + 1 when the step is small; a round's cash
 *  flows are laid out across at most 20 slots, each ln P(d) = -(a2 z[k-2] + a z[k-1] + b z[k]), so the step is
 *  row-wise (no aggregate, no window: what Snowflake's and Databricks's recursions allow). Many scenarios' quotes
 *  bootstrap in one query, each its own rows. Reports only. */
class PricingSpikeCurveTest {

    static final int SLOTS = 20;

    static final String CURVE_TABLES = """
              Table cinst ( "curve" VARCHAR(10) NOT NULL, "k" INTEGER NOT NULL, "kind" VARCHAR(4) NOT NULL,
                "trade" INTEGER NOT NULL, "label" VARCHAR(5) NOT NULL )
              Table quotes ( "sid" INTEGER NOT NULL, "qcurve" VARCHAR(10) NOT NULL, "qk" INTEGER NOT NULL, "q" DOUBLE NOT NULL )
            """;

    static final String[] CURVE_DDL = {
            "CREATE TABLE cinst (\"curve\" VARCHAR(10) NOT NULL, \"k\" INTEGER NOT NULL, \"kind\" VARCHAR(4) NOT NULL,"
                    + " \"trade\" INTEGER NOT NULL, \"label\" VARCHAR(5) NOT NULL)",
            "CREATE TABLE quotes (\"sid\" INTEGER NOT NULL, \"qcurve\" VARCHAR(10) NOT NULL, \"qk\" INTEGER NOT NULL,"
                    + " \"q\" DOUBLE NOT NULL)",
    };

    /** Each curve's first knot, the one whose zero rate runs back to the valuation date: EUR_3M starts at the deposit. */
    static final String FIRST_KNOTS = "#>{e::DB.knots}#->filter(x|($x.pillar == '1W') || (($x.curve == 'EUR_3M')"
            + " && ($x.pillar == '3M')))";

    static String store() {
        String s = PricingSpikeLrTest.STORE;
        int end = s.lastIndexOf(')');
        return s.substring(0, end) + CURVE_TABLES + s.substring(end);
    }

    /** The seed's Float columns, made from a Float column rather than written as literals: Snowflake takes a
     *  recursion's column types from its seed, and lite writes a Float literal there as the DECIMAL of its digits
     *  (0.0 is a NUMBER(1,1)), so every round's knot was rounded to one decimal place (measured, 2026-12-21: every
     *  knot 0). The quote minus itself is 0.0 exactly. */
    static final String SEED_FLOATS = " dl:x|$x.g - $x.g, zp:x|$x.g - $x.g, zpp:x|$x.g - $x.g, ps:x|($x.g - $x.g) + 1.0]);\n";

    /** A date column's time from the valuation date, ACT/365F, the curves' day count. */
    static String t(String date) {
        return "(dateDiff($vd, $x." + date + ", " + DAYS + ")->toFloat() / 365.0)";
    }

    /** A left fold of a sum, parenthesised as Pure's binary plus wants it. */
    static String sum(List<String> xs) {
        String s = xs.get(0);
        for (int i = 1; i < xs.size(); i++) {
            s = "(" + s + " + " + xs.get(i) + ")";
        }
        return s;
    }

    /** One coefficient of ln P(d) = -(a2 z[k-2] + a z[k-1] + b z[k]) for a date column at time expression tt in round
     *  kc (the row's tk, tp, tpp: round kc's pillar time and the two before; pp: the previous pillar's date; interp):
     *  which 0 is a2, 1 is a, 2 is b. A date on or after the previous pillar is in the round's gap, one before it in
     *  the segment before; the first segment is flat (the first knot's zero rate back to the origin, as QuantLib's
     *  piecewise curves extend it). */
    static String coef(String tt, String date, int which, String kc) {
        String gap = "($x." + date + " >= $x.pp)";
        String lin = "($x.interp == 'LINEAR_ZERO')";
        String wg = "((" + tt + " - $x.tp) / ($x.tk - $x.tp))";
        String ws = "((" + tt + " - $x.tpp) / ($x.tp - $x.tpp))";
        String k = "$x." + kc;
        return switch (which) {
            case 0 -> "if(" + gap + ", |0.0, |if(" + k + " == 2, |0.0, |if(" + lin + ", |(1.0 - " + ws + ") * " + tt
                    + ", |(1.0 - " + ws + ") * $x.tpp)))";
            case 1 -> "if(" + gap + ", |if(" + k + " == 1, |0.0, |if(" + lin + ", |(1.0 - " + wg + ") * " + tt
                    + ", |(1.0 - " + wg + ") * $x.tp)), |if(" + k + " == 2, |" + tt + ", |if(" + lin + ", |" + ws + " * "
                    + tt + ", |" + ws + " * $x.tp)))";
            default -> "if(" + gap + ", |if(" + k + " == 1, |" + tt + ", |if(" + lin + ", |" + wg + " * " + tt + ", |"
                    + wg + " * $x.tk)), |0.0)";
        };
    }

    /** The slots' pivot: for each slot j, an aggregate of the column col where the row is slot j. */
    static String slots(String prefix, String col) {
        List<String> out = new ArrayList<>();
        for (int j = 1; j <= SLOTS; j++) {
            out.add(prefix + j + ":x|if($x.j == " + j + ", |$x." + col + ", |0.0):y|$y->plus()");
        }
        return String.join(", ", out);
    }

    /** The named columns, carried by a projection. */
    static String carry(String... prefixes) {
        List<String> out = new ArrayList<>();
        for (String p : prefixes) {
            for (int j = 1; j <= SLOTS; j++) {
                out.add(p + j + ":x|$x." + p + j);
            }
        }
        return String.join(", ", out);
    }

    static final String X = "($x.u - $x.dl)";
    static final String CONV = "(($x.it > 0) && (abs($x.dl) <= 0.0000000001))";

    /** Slot j's term at the iterate: c_j exp(-(a2_j z[k-2] + a_j z[k-1] + b_j x)). */
    static String term(int j) {
        return "($x.c_" + j + " * exp(0.0 - ((($x.a2_" + j + " * $x.zpp) + ($x.a_" + j + " * $x.zp)) + ($x.b_" + j + " * "
                + X + "))))";
    }

    /** One recursion round: from the state, by the round's coefficients (cw: per scenario; the shape: per curve), a
     *  Newton step on f(x) = K0 + K1 P(start) + sum_j c_j exp(...), or, when the last step was small, the knot taken and
     *  the next pillar begun from it. */
    static String step(String cw) {
        List<String> f = new ArrayList<>(List.of("$x.k0", "($x.k1 * $x.ps)"));
        List<String> fp = new ArrayList<>();
        for (int j = 1; j <= SLOTS; j++) {
            f.add(term(j));
            fp.add("(0.0 - ($x.b_" + j + " * " + term(j) + "))");
        }
        // (the iteration cap in the join's condition, not a filter before it: a filter puts the recursive reference in
        // a derived table, which Snowflake refuses, "'__WALK0' is an invalid Recursive CTE")
        return "r|$r->join($" + cw + ", JoinKind.INNER, {a,b|((($a.sid == $b.csid) && ($a.curve == $b.ccurve)) && ($a.k == $b.ck))"
                + " && ($a.it < 30)})\n"
                + "  ->join($shape, JoinKind.INNER, {a,b|($a.curve == $b.sc) && ($a.k == $b.sk)})\n"
                + "  ->project(~[sid:x|$x.sid, curve:x|$x.curve, k:x|if(" + CONV + ", |$x.k + 1, |$x.k), it:x|if(" + CONV
                + ", |0, |$x.it + 1),\n"
                + "     u:x|" + X + ", dl:x|if(" + CONV + ", |0.0, |" + sum(f) + " / " + sum(fp) + "),\n"
                + "     zp:x|if(" + CONV + ", |" + X + ", |$x.zp), zpp:x|if(" + CONV + ", |$x.zp, |$x.zpp),\n"
                + "     ps:x|if(" + CONV + " && ($x.k == 1), |exp(0.0 - ($x.pst * " + X + ")), |$x.ps)])";
    }

    /** The bootstrap: the instruments' dates and pillars, each round's cash flows as slots, both recursions. Lets: r1
     *  and r2, the recursions' states; pil (pc, pk, pdate, ...), the pillars; cin, the instruments. */
    static String libBoot() {
        String pil = "JoinKind.INNER, {a,b|($a.curve == $b.pc) && ($a.k == $b.pk)})";
        String qj = "->join($qq, JoinKind.INNER, {a,b|($a.curve == $b.qcurve) && ($a.k == $b.qk)})\n";
        return String.join("",
                "let cin = #>{e::DB.cinst}#->project(~[icurve:x|$x.curve, ik:x|$x.k, ikind:x|$x.kind, itrade:x|$x.trade,"
                        + " ilabel:x|$x.label]);\n",
                // quotes, each with the curve's previous instrument's
                "let qq = #>{e::DB.quotes}#->extend(over(~[sid, qcurve], [~qk->ascending()]), ~qp0:{p,w,r|$p->lag($r).q})\n",
                "  ->project(~[sid:x|$x.sid, qcurve:x|$x.qcurve, qk:x|$x.qk, q:x|$x.q, qp:x|if($x.qp0->isEmpty(), |$x.q,"
                        + " |$x.qp0->toOne())]);\n",
                // the instruments' coupons (the linear-rates spike's schedules), the swaps' forward dates, the FRAs'
                "let cc = $cp->join($cin, JoinKind.INNER, {a,b|$a.st == $b.itrade})\n",
                "  ->project(~[curve:x|$x.icurve, k:x|$x.ik, ikind:x|$x.ikind, kind:x|$x.kind, s:x|$x.s, e:x|$x.e, pay:x|$x.pay,"
                        + " yf:x|$x.yf, idx:x|$x.idx]);\n",
                "let fl = $cc->filter(x|$x.kind == 'IBOR')->join(" + INDICES + ", JoinKind.INNER, {a,b|$a.idx == $b.ix})\n",
                adj("ici", "s", "i", "fol"),
                "  ->extend(~v:x|$x.i_fol)\n",
                "  ->extend(~v3:x|adjust($x.v, $x.tenor, " + MONTHS + "))\n",
                adj("ici", "v", "j", "beom"),
                adj("ici", "v3", "m", "fol", "pre", "mf", "eomb"),
                "  ->extend(~mat:x|if(($x.ieom == 1) && ($x.j_beom == 1), |$x.m_eomb, |" + pick("ibdc", "m") + "))\n",
                "  ->project(~[curve:x|$x.curve, k:x|$x.k, pay:x|$x.pay, v:x|$x.v, mat:x|$x.mat, yf:x|$x.yf]);\n",
                "let fr = #>{e::DB.fras}#->join($cin, JoinKind.INNER, {a,b|$a.trade == $b.itrade})\n",
                "  ->join(" + INDICES + ", JoinKind.INNER, {a,b|$a.fidx == $b.ix})\n",
                // (the start through the calendar too: a calendar's dates are Dates, a table's StrictDates)
                adj("ici", "fv", "fy", "fol"),
                adj("ici", "fm", "fz", "fol", "pre", "mf"),
                "  ->extend(~mat:x|" + pick("ibdc", "fz") + ")\n",
                "  ->project(~[curve:x|$x.icurve, k:x|$x.ik, v:x|$x.fy_fol, mat:x|$x.mat]);\n",
                // pillars: each instrument's last relevant date; the times of it and the two before
                "let pil = $cc->project(~[curve:x|$x.curve, k:x|$x.k, d:x|$x.e])\n",
                "  ->concatenate($cc->project(~[curve:x|$x.curve, k:x|$x.k, d:x|$x.pay]))\n",
                "  ->concatenate($fl->project(~[curve:x|$x.curve, k:x|$x.k, d:x|$x.mat]))\n",
                "  ->concatenate($fr->project(~[curve:x|$x.curve, k:x|$x.k, d:x|$x.mat]))\n",
                // (the latest by a window, not max: an aggregate's date is a Date, a column's a StrictDate)
                "  ->extend(over(~[curve, k], [~d->descending()]), ~rn:{p,w,r|$p->rowNumber($r)})->filter(x|$x.rn == 1)\n",
                "  ->join(#>{e::DB.curves}#->project(~[cname:x|$x.curve, interp:x|$x.interp]), JoinKind.INNER,"
                        + " {a,b|$a.curve == $b.cname})\n",
                "  ->project(~[curve:x|$x.curve, k:x|$x.k, interp:x|$x.interp, pdate:x|$x.d])\n",
                "  ->extend(~tk:x|" + t("pdate") + ")\n",
                "  ->extend(over(~[curve], [~k->ascending()]), ~[pp0:{p,w,r|$p->lag($r).pdate}, tp0:{p,w,r|$p->lag($r).tk},"
                        + " tpp0:{p,w,r|$p->lag($r, 2).tk}])\n",
                "  ->project(~[pc:x|$x.curve, pk:x|$x.k, interp:x|$x.interp, pdate:x|$x.pdate, tk:x|$x.tk,\n",
                "     pp:x|if($x.pp0->isEmpty(), |$vd, |$x.pp0->toOne()), tp:x|if($x.tp0->isEmpty(), |0.0, |$x.tp0->toOne()),\n",
                "     tpp:x|if($x.k == 1, |-1.0, |if($x.tpp0->isEmpty(), |0.0, |$x.tpp0->toOne()))]);\n",
                // the OIS rounds: fixed coupons in the gap (FIX), the previous pillar when earlier coupons are there
                // (PREV: their annuity is the previous OIS's at par), the float leg's start (PS, round 1) and end (END)
                "let oc = $cc->filter(x|$x.ikind == 'OIS')->join($pil, " + pil + ";\n",
                "let ends = $oc->filter(x|$x.kind == 'OIS')->extend(over(~[curve, k], [~s->ascending()]),"
                        + " ~ra:{p,w,r|$p->rowNumber($r)})\n",
                "  ->extend(over(~[curve, k], [~e->descending()]), ~rb:{p,w,r|$p->rowNumber($r)});\n",
                "let early = $oc->filter(x|($x.kind == 'FIXED') && ($x.pay <= $x.pp))->groupBy(~[curve, k, pp],"
                        + " ~[ne:x|$x.k:y|$y->count()]);\n",
                // the terms: (curve, k, role, the dates d1 and d2 of P(d1) or P(d1) / P(d2), the payment date dp, the
                // factor fa, rt 1 for a ratio)
                "let terms = $oc->filter(x|($x.kind == 'FIXED') && ($x.pay > $x.pp))\n",
                "     ->project(~[curve:x|$x.curve, k:x|$x.k, role:x|'FIX', d1:x|$x.pay, d2:x|$x.pay, dp:x|$x.pay, fa:x|$x.yf,"
                        + " rt:x|dateDiff($x.pay, $x.pay, " + DAYS + ")->toFloat()])\n",
                "  ->concatenate($early->project(~[curve:x|$x.curve, k:x|$x.k, role:x|'PREV', d1:x|$x.pp, d2:x|$x.pp,"
                        + " dp:x|$x.pp, fa:x|(dateDiff($x.pp, $x.pp, " + DAYS + ")->toFloat() + 1.0), rt:x|dateDiff($x.pp, $x.pp, " + DAYS + ")->toFloat()]))\n",
                "  ->concatenate($ends->filter(x|$x.rb == 1)->project(~[curve:x|$x.curve, k:x|$x.k, role:x|'END', d1:x|$x.e,"
                        + " d2:x|$x.e, dp:x|$x.e, fa:x|(dateDiff($x.e, $x.e, " + DAYS + ")->toFloat() - 1.0), rt:x|dateDiff($x.e, $x.e, " + DAYS + ")->toFloat()]))\n",
                "  ->concatenate($ends->filter(x|($x.ra == 1) && ($x.k == 1))->project(~[curve:x|$x.curve, k:x|$x.k, role:x|'PS',"
                        + " d1:x|$x.s, d2:x|$x.s, dp:x|$x.s, fa:x|(dateDiff($x.s, $x.s, " + DAYS + ")->toFloat() + 1.0), rt:x|dateDiff($x.s, $x.s, " + DAYS + ")->toFloat()]))\n",
                "  ->concatenate($fr->project(~[curve:x|$x.curve, k:x|$x.k, role:x|'RAT', d1:x|$x.v, d2:x|$x.mat, dp:x|$x.v,"
                        + " fa:x|(dateDiff($x.v, $x.v, " + DAYS + ")->toFloat() + 1.0), rt:x|(dateDiff($x.v, $x.v, " + DAYS + ")->toFloat() + 1.0)]))\n",
                "  ->concatenate($fl->join($pil, " + pil + "->filter(x|$x.mat > $x.pp)\n",
                "     ->project(~[curve:x|$x.curve, k:x|$x.k, role:x|'FLT', d1:x|$x.v, d2:x|$x.mat, dp:x|$x.pay,"
                        + " fa:x|$x.yf / (dateDiff($x.v, $x.mat, " + DAYS + ")->toFloat() / 360.0), rt:x|(dateDiff($x.v, $x.v, " + DAYS + ")->toFloat() + 1.0)]))\n",
                "  ->join($pil, " + pil + "\n",
                "  ->extend(~[t1:x|" + t("d1") + ", t2:x|" + t("d2") + "])\n",
                "  ->extend(over(~[curve, k], [~role->ascending(), ~d1->ascending(), ~d2->ascending()]),"
                        + " ~j:{p,w,r|$p->rowNumber($r)})\n",
                "  ->project(~[curve:x|$x.curve, k:x|$x.k, role:x|$x.role, j:x|$x.j, dp:x|$x.dp, fa:x|$x.fa, t1:x|$x.t1,\n",
                "     ca2:x|" + coef("$x.t1", "d1", 0, "k") + " - ($x.rt * " + coef("$x.t2", "d2", 0, "k") + "),\n",
                "     ca:x|" + coef("$x.t1", "d1", 1, "k") + " - ($x.rt * " + coef("$x.t2", "d2", 1, "k") + "),\n",
                "     cb:x|" + coef("$x.t1", "d1", 2, "k") + " - ($x.rt * " + coef("$x.t2", "d2", 2, "k") + ")]);\n",
                // the rounds' shapes, per curve: the slots' coefficients
                "let shape = $terms->groupBy(~[curve, k], ~[pst:x|if($x.role == 'PS', |$x.t1, |0.0):y|$y->plus(), "
                        + slots("a2_", "ca2") + ", " + slots("a_", "ca") + ", " + slots("b_", "cb") + "])\n",
                "  ->project(~[sc:x|$x.curve, sk:x|$x.k, pst:x|$x.pst, " + carry("a2_", "a_", "b_") + "]);\n",
                // EUR_D's rounds per scenario: c = -q yf (FIX), q / q_prev (PREV), 1 (PS), -1 (END); K1 = 1 - q / q_prev
                // where earlier coupons are, 0 in round 1
                "let cw1 = $terms->filter(x|$x.curve == 'EUR_D')\n",
                "  " + qj,
                "  ->extend(~c:x|if($x.role == 'FIX', |0.0 - ($x.q * $x.fa), |if($x.role == 'PREV', |$x.q / $x.qp, |$x.fa)))\n",
                "  ->groupBy(~[sid, curve, k], ~[g:x|$x.q:y|$y->max(), kp:x|if($x.role == 'PREV', |$x.c, |0.0):y|$y->plus(), "
                        + slots("c_", "c") + "])\n",
                "  ->project(~[csid:x|$x.sid, ccurve:x|$x.curve, ck:x|$x.k, g:x|$x.g->toOne(), k0:x|0.0,"
                        + " k1:x|if($x.k == 1, |0.0, |1.0 - $x.kp), " + carry("c_") + "]);\n",
                "let seed1 = $cw1->filter(x|$x.ck == 1)->project(~[sid:x|$x.csid, curve:x|$x.ccurve, k:x|1, it:x|0, u:x|$x.g,"
                        + SEED_FLOATS,
                "let r1 = meta::legend::lite::recurse($seed1, " + step("cw1") + ");\n",
                // EUR_D's knots per scenario (the state that begins round k + 1 holds z[k] and z[k - 1]); the
                // discount factors EUR_3M's rounds read, by each date's EUR_D segment
                "let kd1 = $r1->filter(x|($x.it == 0) && ($x.k >= 2))->project(~[dsid:x|$x.sid, dk:x|$x.k - 1, dz:x|$x.zp,"
                        + " dzq:x|$x.zpp]);\n",
                "let dds = $cc->filter(x|$x.ikind == 'SWAP')->project(~[dpay:x|$x.pay])->distinct()\n",
                "  ->join($pil->filter(x|$x.pc == 'EUR_D'), JoinKind.INNER, {a,b|($a.dpay > $b.pp) && ($a.dpay <= $b.pdate)})\n",
                "  ->extend(~tt:x|" + t("dpay") + ")\n",
                "  ->project(~[dpay:x|$x.dpay, seg:x|$x.pk, da:x|" + coef("$x.tt", "dpay", 1, "pk") + ", db:x|"
                        + coef("$x.tt", "dpay", 2, "pk") + "]);\n",
                "let dsc = $dds->join($kd1, JoinKind.INNER, {a,b|$a.seg == $b.dk})\n",
                "  ->project(~[xsid:x|$x.dsid, xpay:x|$x.dpay, dv:x|exp(0.0 - (($x.da * $x.dzq) + ($x.db * $x.dz)))]);\n",
                // EUR_3M's rounds: a swap's annuity on EUR_D; its earlier float coupons' value, the previous swap's
                // fixed leg at par, or for the first swap the FRAs' quotes over the same dates
                "let ann = $cc->filter(x|($x.ikind == 'SWAP') && ($x.kind == 'FIXED'))\n",
                "  ->join($dsc, JoinKind.INNER, {a,b|$a.pay == $b.xpay})\n",
                "  ->groupBy(~[xsid, k], ~[an:x|$x.yf * $x.dv:y|$y->plus()])\n",
                "  ->extend(over(~[xsid], [~k->ascending()]), ~anp0:{p,w,r|$p->lag($r).an})\n",
                "  ->project(~[asid:x|$x.xsid, ak:x|$x.k, an:x|$x.an, anp:x|$x.anp0]);\n",
                "let fr1 = $fl->join($pil, " + pil + "->filter(x|$x.mat <= $x.pp)\n",
                "  ->join($fr->project(~[fc:x|$x.curve, fk:x|$x.k, fv:x|$x.v, fmat:x|$x.mat]), JoinKind.INNER,"
                        + " {a,b|(($a.curve == $b.fc) && ($a.v == $b.fv)) && ($a.mat == $b.fmat)})\n",
                "  ->join($qq, JoinKind.INNER, {a,b|($a.fc == $b.qcurve) && ($a.fk == $b.qk)})\n",
                "  ->join($dsc, JoinKind.INNER, {a,b|($a.sid == $b.xsid) && ($a.pay == $b.xpay)})\n",
                "  ->groupBy(~[sid, k], ~[f1:x|($x.yf * $x.q) * $x.dv:y|$y->plus()])\n",
                "  ->project(~[fsid:x|$x.sid, fk1:x|$x.k, f1:x|$x.f1]);\n",
                "let k3 = $qq->filter(x|$x.qcurve == 'EUR_3M')\n",
                "  ->join($fr->project(~[rk:x|$x.k, tau:x|dateDiff($x.v, $x.mat, " + DAYS + ")->toFloat() / 360.0]),"
                        + " JoinKind.LEFT, {a,b|$a.qk == $b.rk})\n",
                "  ->join($ann, JoinKind.LEFT, {a,b|($a.sid == $b.asid) && ($a.qk == $b.ak)})\n",
                "  ->join($fr1, JoinKind.LEFT, {a,b|($a.sid == $b.fsid) && ($a.qk == $b.fk1)})\n",
                "  ->project(~[ksid:x|$x.sid, kk:x|$x.qk, k0f:x|if($x.tau->isNotEmpty(), |0.0 - (1.0 + ($x.q * $x.tau->toOne())),"
                        + " |if($x.anp->isEmpty(), |$x.f1->toOne(), |$x.qp * $x.anp->toOne()) - ($x.q * $x.an->toOne()))]);\n",
                // per scenario: c = yf / tau D(pay) (FLT), 1 (RAT); K0 = -(1 + q tau) (FRA), earlier - sum c - q annuity
                // (swap)
                "let cw3 = $terms->filter(x|$x.role == 'FLT')\n",
                "  " + qj,
                "  ->join($dsc, JoinKind.INNER, {a,b|($a.sid == $b.xsid) && ($a.dp == $b.xpay)})\n",
                "  ->project(~[sid:x|$x.sid, curve:x|$x.curve, k:x|$x.k, j:x|$x.j, role:x|$x.role, q:x|$x.q, c:x|$x.fa * $x.dv])\n",
                "  ->concatenate($terms->filter(x|$x.role == 'RAT')" + qj,
                "     ->project(~[sid:x|$x.sid, curve:x|$x.curve, k:x|$x.k, j:x|$x.j, role:x|$x.role, q:x|$x.q, c:x|$x.fa]))\n",
                "  ->groupBy(~[sid, curve, k], ~[g:x|$x.q:y|$y->max(), sc:x|if($x.role == 'FLT', |$x.c, |0.0):y|$y->plus(), "
                        + slots("c_", "c") + "])\n",
                "  ->join($k3, JoinKind.INNER, {a,b|($a.sid == $b.ksid) && ($a.k == $b.kk)})\n",
                "  ->project(~[csid:x|$x.sid, ccurve:x|$x.curve, ck:x|$x.k, g:x|$x.g->toOne(), k0:x|$x.k0f - $x.sc, k1:x|0.0, "
                        + carry("c_") + "]);\n",
                "let seed2 = $cw3->filter(x|$x.ck == 1)->project(~[sid:x|$x.csid, curve:x|$x.ccurve, k:x|1, it:x|0, u:x|$x.g,"
                        + SEED_FLOATS,
                "let r2 = meta::legend::lite::recurse($seed2, " + step("cw3") + ");\n");
    }

    /** Both curves' knots, (sid, curve, kk, z): the state that begins round k + 1 holds z[k]. Written out at each use,
     *  so that each recursion is read by name more than once and is one CTE (a let of them, read twice, was inlined
     *  at each read, and the EUR_3M recursion with it, twice). */
    static String knots() {
        String one = "->filter(x|($x.it == 0) && ($x.k >= 2))->project(~[sid:x|$x.sid, curve:x|$x.curve, kk:x|$x.k - 1,"
                + " z:x|$x.zp])";
        return "$r1" + one + "->concatenate($r2" + one + ")";
    }

    /** The legs the bootstrap schedules: the curve instruments alone. */
    static final String CURVE_LEGS = "#>{e::DB.legs}#->filter(x|$x.trade > 1000)";

    /** The knots of the scenarios sampled (all, when every scenario is), with their labels and dates, then a row a
     *  curve of the count of knots (sid -1). */
    static String bootQuery() {
        return "{|" + PricingSpikeLrTest.libCal() + PricingSpikeLrTest.libLegs(CURVE_LEGS) + libBoot()
                + knots() + "->filter(x|($x.sid <= 20) || $x.sid->in([97, 1000, 9999, 99999]))\n"
                + "  ->join($cin, JoinKind.INNER, {a,b|($a.curve == $b.icurve) && ($a.kk == $b.ik)})\n"
                + "  ->join($pil, JoinKind.INNER, {a,b|($a.curve == $b.pc) && ($a.kk == $b.pk)})\n"
                + "  ->project(~[sid:x|$x.sid, curve:x|$x.curve, k:x|$x.kk, label:x|$x.ilabel, kd:x|$x.pdate, z:x|$x.z])\n"
                + "  ->concatenate(" + knots() + "->groupBy(~[curve], ~[n:x|$x.kk:y|$y->count()])->project(~[sid:x|-1, curve:x|$x.curve,"
                + " k:x|$x.n, label:x|'', kd:x|adjust($vd, 0, " + DAYS + "), z:x|$x.n->toFloat() - $x.n->toFloat()]))\n"
                + "  ->sort([~sid->ascending(), ~curve->ascending(), ~k->ascending()]);}";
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

    /** A matrix product of two lets of (r, c, v). */
    static String mul(String a, String b) {
        return "$" + a + "->join($" + b + "->project(~[r2:x|$x.r, c2:x|$x.c, v2:x|$x.v]), JoinKind.INNER, {a,b|$a.c == $b.r2})"
                + "->groupBy(~[r, c2], ~[w:x|$x.v * $x.v2:y|$y->plus()])->project(~[r:x|$x.r, c:x|$x.c2, v:x|$x.w])";
    }

    /** A matrix sum of a let and a relation of (r, c, v). */
    static String add(String a, String b) {
        return "$" + a + "->concatenate(" + b + ")->groupBy(~[r, c], ~[w:x|$x.v:y|$y->plus()])"
                + "->project(~[r:x|$x.r, c:x|$x.c, v:x|$x.w])";
    }

    /** A curve instrument's or knot's place in one order, EUR_D's pillars then EUR_3M's: the Jacobian is lower
     *  triangular in it (an instrument's price moves with knots up to its own pillar, EUR_3M's with EUR_D's too). */
    static final String PLACE = "if($x.curve == 'EUR_D', |0, |100) + $x.k";

    /** Each trade's delta to each quote: the exact deltas to the knots (the linear-rates spike's chain rule), d, then
     *  dNPV/dq_k = -sum_l d_l Jinv(l, k) dPV_k/dq_k, J(k, l) = dPV_k/dz_l the curve instruments' own deltas (as the
     *  bootstrap made the curve, each instrument prices to zero, so dz/dq = -Jinv diag(dPV/dq)). Jinv = S D^-1, D the
     *  diagonal, S = sum_p M^p = (I + M)(I + M^2)(I + M^4)(I + M^8)(I + M^16), M = -D^-1 (J - D), strictly lower
     *  triangular of order 23 (so M^23 = 0): four squarings and four products, joins and sums. */
    static String qdeltaQuery() {
        return "{|" + PricingSpikeLrTest.libCal() + PricingSpikeLrTest.libLegs()
                + PricingSpikeLrTest.libCurveS("->filter(x|$x.sid == 0)") + PricingSpikeLrTest.libDatesS()
                + PricingSpikeLrTest.libDelta() + String.join("",
                "let dl = $dfx->concatenate($dibr)->concatenate($dosr)->concatenate($dfrar)->concatenate($ddepr)\n",
                "  ->groupBy(~[trade, cv, pl], ~[delta:x|$x.d:y|$y->plus()]);\n",
                "let kix = #>{e::DB.cinst}#->project(~[kc:x|$x.curve, kl:x|$x.label, kp:x|" + PLACE + "]);\n",
                "let ins = #>{e::DB.cinst}#->project(~[it2:x|$x.trade, ii:x|" + PLACE + "]);\n",
                "let dk = $dl->join($kix, JoinKind.INNER, {a,b|($a.cv == $b.kc) && ($a.pl == $b.kl)})"
                        + "->project(~[trade:x|$x.trade, l:x|$x.kp, d:x|$x.delta]);\n",
                "let jm = $dk->join($ins, JoinKind.INNER, {a,b|$a.trade == $b.it2})->project(~[r:x|$x.ii, c:x|$x.l, v:x|$x.d]);\n",
                "let jd = $jm->filter(x|$x.r == $x.c)->project(~[dr:x|$x.r, dv:x|$x.v]);\n",
                "let m1 = $jm->filter(x|$x.r != $x.c)->join($jd, JoinKind.INNER, {a,b|$a.r == $b.dr})"
                        + "->project(~[r:x|$x.r, c:x|$x.c, v:x|0.0 - ($x.v / $x.dv)]);\n",
                "let m2 = " + mul("m1", "m1") + ";\n",
                "let m4 = " + mul("m2", "m2") + ";\n",
                "let m8 = " + mul("m4", "m4") + ";\n",
                "let m16 = " + mul("m8", "m8") + ";\n",
                "let p1 = " + add("m1", "$jd->project(~[r:x|$x.dr, c:x|$x.dr, v:x|($x.dr->toFloat() - $x.dr->toFloat()) + 1.0])") + ";\n",
                "let p2 = " + add("p1", mul("p1", "m2")) + ";\n",
                "let p3 = " + add("p2", mul("p2", "m4")) + ";\n",
                "let p4 = " + add("p3", mul("p3", "m8")) + ";\n",
                "let p5 = " + add("p4", mul("p4", "m16")) + ";\n",
                // dPV_k/dq_k: a swap's or an OIS's fixed leg's annuity; an FRA's -N dir tau P(v) / (1 + F tau)
                "let gq = $cp->filter(x|($x.kind == 'FIXED') && ($x.pay > $vd))->join($ins, JoinKind.INNER, {a,b|$a.st == $b.it2})\n",
                PricingSpikeLrTest.df("dcid", "pay", "pd"),
                "  ->groupBy(~[ii], ~[g:x|(($x.dir->toFloat() * $x.notional) * $x.yf) * $x.pd:y|$y->plus()])\n",
                "  ->concatenate($fra0->join($ins, JoinKind.INNER, {a,b|$a.trade == $b.it2})\n",
                PricingSpikeLrTest.df("pcid", "fv", "qv"), PricingSpikeLrTest.df("pcid", "mat", "qm"),
                PricingSpikeLrTest.df("dcid", "fv", "qd"),
                "  ->extend(~tt:x|dateDiff($x.fv, $x.mat, " + DAYS + ")->toFloat() / 360.0)\n",
                "  ->extend(~ff:x|(($x.qv / $x.qm) - 1.0) / $x.tt)\n",
                "  ->project(~[ii:x|$x.ii, g:x|0.0 - (((($x.notional * $x.dir->toFloat()) * $x.tt) * $x.qd) / (1.0 + ($x.ff * $x.tt)))]));\n",
                "$dk->join($p5, JoinKind.INNER, {a,b|$a.l == $b.r})->groupBy(~[trade, c], ~[w:x|$x.d * $x.v:y|$y->plus()])\n",
                "  ->join($jd, JoinKind.INNER, {a,b|$a.c == $b.dr})->join($gq, JoinKind.INNER, {a,b|$a.c == $b.ii})\n",
                "  ->join(#>{e::DB.cinst}#->project(~[qc:x|$x.curve, qk:x|$x.k, qp:x|" + PLACE + "]), JoinKind.INNER,"
                        + " {a,b|$a.c == $b.qp})\n",
                "  ->project(~[trade:x|$x.trade, curve:x|$x.qc, k:x|$x.qk, delta:x|0.0 - (($x.w / $x.dv) * $x.g)])\n",
                "  ->sort([~trade->ascending(), ~curve->ascending(), ~k->ascending()]);}");
    }

    record Plans(ExecutionPlan boot, ExecutionPlan npv, ExecutionPlan qdelta) {
    }

    static Plans plans(String connectionBody) {
        PricingSpikeLrTest.firstKnots = FIRST_KNOTS;
        com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(model(connectionBody));
        return new Plans(Compiler.query(ctx, bootQuery()).executionPlan("e::RT"),
                Compiler.query(ctx, PricingSpikeLrTest.npvQuery()).executionPlan("e::RT"),
                Compiler.query(ctx, qdeltaQuery()).executionPlan("e::RT"));
    }

    /** SPIKE_STAGE=lets: the harness stands in for materialised lets, which lite does not have. Each top-level common
     *  table expression of the bootstrap's statement is stored as a table, in order (CREATE TABLE name AS its query),
     *  then the statement's last SELECT is read and the tables dropped. It measures what stored lets would give. */
    static final boolean STAGE_LETS = "lets".equals(System.getenv("SPIKE_STAGE"));

    /** A statement's top-level common table expressions as (name as written, query), then (null, the last SELECT). */
    static List<String[]> lets(String sql) {
        if (!sql.startsWith("WITH ") || sql.startsWith("WITH RECURSIVE") || sql.indexOf('?') >= 0) {
            throw new IllegalStateException("not a statement of lets: " + sql.substring(0, Math.min(60, sql.length())));
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([\"`]?__let\\d+[\"`]?) AS \\(").matcher(sql);
        List<String[]> out = new ArrayList<>();
        int i = 5;
        while (true) {
            m.region(i, sql.length());
            if (!m.lookingAt()) {
                break;
            }
            int depth = 0;
            int j = m.end() - 1;
            char q = 0;
            for (;; j++) {
                char ch = sql.charAt(j);
                if (q != 0) {
                    if (ch == q) {
                        if (j + 1 < sql.length() && sql.charAt(j + 1) == q) {
                            j++;
                        } else {
                            q = 0;
                        }
                    }
                } else if (ch == '\'' || ch == '"' || ch == '`') {
                    q = ch;
                } else if (ch == '(') {
                    depth++;
                } else if (ch == ')' && --depth == 0) {
                    break;
                }
            }
            out.add(new String[] {m.group(1), sql.substring(m.end(), j)});
            i = j + 1;
            while (i < sql.length() && (sql.charAt(i) == ',' || Character.isWhitespace(sql.charAt(i)))) {
                i++;
            }
        }
        if (!sql.startsWith("SELECT", i)) {
            throw new IllegalStateException("not a let nor the last select at " + sql.substring(i, Math.min(i + 60, sql.length())));
        }
        out.add(new String[] {null, sql.substring(i)});
        return out;
    }

    /** The bootstrap with its lets stored as tables (SPIKE_STAGE=lets), or as lite writes it. */
    static PricingSpikeLrTest.Timed boot(Plans p, Sessions.Session c, Fixture f, DatabaseType type, String label, int repeats)
            throws Exception {
        return run(p.boot(), c, f, type, label + " bootstrap", repeats);
    }

    /** A plan with its lets stored as tables (SPIKE_STAGE=lets), or as lite writes it. */
    static PricingSpikeLrTest.Timed run(ExecutionPlan plan, Sessions.Session c, Fixture f, DatabaseType type, String label,
            int repeats) throws Exception {
        if (!STAGE_LETS) {
            return PricingSpikeLrTest.time(plan, c, repeats);
        }
        List<String[]> parts = lets(plan.answerSql().statement());
        long t0 = System.nanoTime();
        List<String> made = new ArrayList<>();
        StringBuilder slow = new StringBuilder();
        try {
            for (String[] part : parts.subList(0, parts.size() - 1)) {
                long a = System.nanoTime();
                f.execute("DROP TABLE IF EXISTS " + part[0]);
                f.execute((type == DatabaseType.Snowflake ? "CREATE TEMPORARY TABLE " : "CREATE TABLE ") + part[0] + " AS "
                        + part[1]);
                made.add(part[0]);
                double ms = (System.nanoTime() - a) / 1e6;
                if (ms >= 500) {
                    slow.append(String.format(Locale.ROOT, " %s %.0f ms;", part[0], ms));
                }
            }
            List<List<String>> rows = f.texts(parts.get(parts.size() - 1)[1]);
            double ms = (System.nanoTime() - t0) / 1e6;
            StringBuilder csv = new StringBuilder("columns\n");
            for (List<String> r : rows) {
                csv.append(String.join(",", r)).append('\n');
            }
            System.out.printf(Locale.ROOT, "%s: %d lets stored as tables, then the last select; those over 0.5 s:%s%n", label,
                    made.size(), slow);
            return new PricingSpikeLrTest.Timed(ms, csv.toString());
        } finally {
            for (String t : made) {
                f.execute("DROP TABLE IF EXISTS " + t);
            }
        }
    }

    /** A column name as the database spells a quoted one. */
    static String col(DatabaseType type, String c) {
        return type == DatabaseType.Databricks ? "`" + c + "`" : "\"" + c + "\"";
    }

    /** The bootstrap's base knots (sid 0) stored as the knots table's EUR curves, each zero rate exactly (a string's
     *  double), and a zero shift for every knot in the scenario table (the exact deltas read their pillars from it). */
    static void storeKnots(Fixture f, DatabaseType type, String csv) {
        f.execute("DELETE FROM knots WHERE " + col(type, "curve") + " IN ('EUR_D', 'EUR_3M')");
        List<String> values = new ArrayList<>();
        for (String[] r : PricingSpikeLrTest.rows(csv)) {
            if (r[0].equals("0")) {
                values.add("('" + r[1] + "', '" + r[3] + "', DATE '" + r[4] + "', CAST('" + r[5] + "' AS DOUBLE))");
            }
        }
        f.execute("INSERT INTO knots VALUES " + String.join(", ", values));
        f.execute("DELETE FROM scen WHERE 1 = 1");
        f.execute("INSERT INTO scen SELECT 0, " + col(type, "curve") + ", " + col(type, "pillar") + ", CAST(0 AS DOUBLE)"
                + " FROM knots");
    }

    /** QuantLib's quote deltas: interp|extrap to trade|curve|k to delta (bump and rebuild, Richardson). */
    static Map<String, Map<String, Double>> qdeltaRefs() throws Exception {
        Map<String, Map<String, Double>> m = new HashMap<>();
        for (String l : Files.readAllLines(PricingSpikeLrTest.dir().resolve("curve_qdeltas.txt"))) {
            if (!l.isBlank()) {
                String[] p = l.split(",");
                m.computeIfAbsent(p[0] + "|" + p[1], x -> new LinkedHashMap<>())
                        .put(p[2] + "|" + p[3] + "|" + p[4], Double.parseDouble(p[5]));
            }
        }
        return m;
    }

    /** Lite's quote deltas against QuantLib's: each trade's worst difference relative to its largest delta. */
    static String qdeltaDiff(String csv, Map<String, Double> ref) {
        Map<String, Double> lite = new HashMap<>();
        for (String[] r : PricingSpikeLrTest.rows(csv)) {
            lite.put(r[0] + "|" + r[1] + "|" + r[2], Double.parseDouble(r[3]));
        }
        Map<String, Double> largest = new HashMap<>();
        for (Map.Entry<String, Double> e : ref.entrySet()) {
            largest.merge(e.getKey().split("\\|")[0], Math.abs(e.getValue()), Math::max);
        }
        double worst = 0;
        String where = "";
        int extra = 0;
        for (Map.Entry<String, Double> e : ref.entrySet()) {
            double v = lite.getOrDefault(e.getKey(), 0.0);
            double rel = Math.abs(v - e.getValue()) / Math.max(1.0, largest.get(e.getKey().split("\\|")[0]));
            if (rel > worst) {
                worst = rel;
                where = e.getKey() + " lite " + v + " QuantLib " + e.getValue();
            }
        }
        for (String k : lite.keySet()) {
            if (!ref.containsKey(k)) {
                extra++;
            }
        }
        return String.format(Locale.ROOT, "%d quote deltas against QuantLib's bump and rebuild, worst difference %.1e of the"
                + " trade's largest (%s); %d not in QuantLib's", ref.size(), worst, where, extra);
    }

    static void setUp(Fixture f, DatabaseType type) throws Exception {
        PricingSpikeLrTest.setUp(f, type);
        for (String t : new String[] {"cinst", "quotes", "quotes_base"}) {
            f.execute("DROP TABLE IF EXISTS " + t);
        }
        for (String d : CURVE_DDL) {
            f.execute(PricingSpikeLrTest.ddl(d, type));
        }
        for (String line : Files.readAllLines(PricingSpikeLrTest.dir().resolve("curve_data.sql"))) {
            String st = line.trim();
            if (!st.isEmpty()) {
                f.execute(st.substring(0, st.length() - 1));
            }
        }
        f.execute(PricingSpikeLrTest.ctas(type, "quotes_base", "SELECT * FROM quotes"));
    }

    /** Scenario quote sets 1 .. n - 1 beside the base (sid 0): curve_ref.py's scen_quotes, exact binary steps,
     *  q + ((sid mod 11) - 5) 2^-13 + (((7 sid + 3 k + c) mod 13) - 6) 2^-15, c 0 for EUR_D and 1 for EUR_3M. */
    static void scenarios(Fixture f, DatabaseType type, int n) {
        f.execute("DELETE FROM quotes WHERE 1 = 1");
        f.execute("INSERT INTO quotes SELECT * FROM quotes_base");
        if (n <= 1) {
            return;
        }
        boolean sf = type == DatabaseType.Snowflake;
        boolean dbx = type == DatabaseType.Databricks;
        java.util.function.Function<String, String> q = c -> dbx ? "`" + c + "`" : "\"" + c + "\"";
        java.util.function.BiFunction<String, Integer, String> mod = (a, b) -> sf ? "MOD(" + a + ", " + b + ")"
                : "((" + a + ") % " + b + ")";
        String cc = "CASE WHEN " + q.apply("qcurve") + " = 'EUR_D' THEN 0 ELSE 1 END";
        String gen = sf ? "(SELECT ROW_NUMBER() OVER (ORDER BY SEQ4()) AS g FROM TABLE(GENERATOR(ROWCOUNT => " + (n - 1)
                + "))) gen" : dbx ? "(SELECT id AS g FROM range(1, " + n + ")) gen"
                : type == DatabaseType.ClickHouse ? "(SELECT CAST(number AS BIGINT) AS g FROM numbers(1, " + (n - 1) + ")) gen"
                : "range(1, " + n + ") gen(g)";
        f.execute("INSERT INTO quotes SELECT CAST(g AS INT), " + q.apply("qcurve") + ", " + q.apply("qk") + ", "
                + q.apply("q") + " + CAST(" + mod.apply("g", 11) + " - 5 AS DOUBLE) * CAST(0.0001220703125 AS DOUBLE)"
                + " + CAST(" + mod.apply("g * 7 + " + q.apply("qk") + " * 3 + " + cc, 13) + " - 6 AS DOUBLE)"
                + " * CAST(0.000030517578125 AS DOUBLE) FROM quotes_base" + (dbx ? " CROSS JOIN " : ", ") + gen);
    }

    /** QuantLib's knots: interp|curve|k to (label, date, z). */
    static Map<String, String[]> knotRefs() throws Exception {
        Map<String, String[]> m = new LinkedHashMap<>();
        for (String l : Files.readAllLines(PricingSpikeLrTest.dir().resolve("curve_knots.txt"))) {
            if (!l.isBlank()) {
                String[] p = l.split(",");
                m.put(p[0] + "|" + p[1] + "|" + p[2], new String[] {p[3], p[4], p[5]});
            }
        }
        return m;
    }

    /** QuantLib's knots under the sampled scenarios: sid|interp|curve|k to z. */
    static Map<String, Double> scenKnotRefs() throws Exception {
        Map<String, Double> m = new HashMap<>();
        for (String l : Files.readAllLines(PricingSpikeLrTest.dir().resolve("curve_scen_knots.txt"))) {
            if (!l.isBlank()) {
                String[] p = l.split(",");
                m.put(p[0] + "|" + p[1] + "|" + p[2] + "|" + p[3], Double.parseDouble(p[4]));
            }
        }
        return m;
    }

    /** A bootstrap's answer against QuantLib: the base knots (labels, dates, zero rates) or the sampled scenarios',
     *  and the count of knots against the scenarios' (23 each). */
    static String vsQuantLib(String interp, String csv, int scenarios) throws Exception {
        Map<String, String[]> base = knotRefs();
        Map<String, Double> scen = scenKnotRefs();
        int n = 0;
        int bad = 0;
        double worst = 0;
        long counted = 0;
        StringBuilder detail = new StringBuilder();
        for (String[] r : PricingSpikeLrTest.rows(csv)) {
            int sid = Integer.parseInt(r[0]);
            if (sid < 0) {
                counted += Long.parseLong(r[2]);
                continue;
            }
            double z = Double.parseDouble(r[5]);
            double want;
            if (sid == 0) {
                String[] w = base.get(interp + "|" + r[1] + "|" + r[2]);
                if (w == null || !w[0].equals(r[3]) || !w[1].equals(r[4])) {
                    if (bad++ < 10) {
                        detail.append(" MISMATCH ").append(String.join(",", r)).append(" against ")
                                .append(w == null ? "nothing" : String.join(",", w));
                    }
                    continue;
                }
                want = Double.parseDouble(w[2]);
            } else {
                Double w = scen.get(sid + "|" + interp + "|" + r[1] + "|" + r[2]);
                if (w == null) {
                    continue;
                }
                want = w;
            }
            n++;
            worst = Math.max(worst, Math.abs(z - want));
        }
        return String.format(Locale.ROOT, "%d knots against QuantLib, worst |z - QuantLib| %.2e; %d knots in all"
                + " (%d expected)%s", n, worst, counted, 23L * scenarios, detail);
    }

    static void duck() throws Exception {
        local(TestBackends.platform());
    }

    /** The base checks, then 1,000, 10,000 and 100,000 quote sets (SPIKE_SCEN=0: the base alone), on a database in
     *  this process or on this machine: DuckDB, or lite's embedded ClickHouse server. */
    static void local(TestBackend duck) throws Exception {
        PricingSpikeLrTest.firstKnots = FIRST_KNOTS;
        String label = "SPIKE CURVE " + duck.type();
        Plans p;
        try {
            p = plans(duck.connectionBody());
        } catch (Throwable t) {
            System.out.println(label + ": PLAN REFUSED: " + t);
            throw t;
        }
        String sql = p.boot().answerSql().statement();
        System.out.println(label + ": bootstrap SQL " + sql.length() + " chars");
        if (System.getenv("SPIKE_SQL") != null) {
            System.out.println("SQL_BEGIN boot\n" + sql + "\nSQL_END");
            if ("all".equals(System.getenv("SPIKE_SQL"))) {   // every statement of a staged plan (ClickHouse's)
                int i = 0;
                for (ExecutionPlan.Node st : steps(p.boot())) {
                    System.out.println("STEP_BEGIN " + (i++) + " " + st.getClass().getSimpleName() + "\n" + text(st)
                            + "\nSTEP_END");
                }
            }
        }
        try (Sessions.Session c = duck.type() == DatabaseType.ClickHouse ? duck.openWorkspaceSession() : duck.openSession();
                Fixture f = Fixture.on(c, duck.type())) {
            setUp(f, duck.type());
            if (System.getenv("SPIKE_STEPS") != null) {   // each statement of the three plans alone, timed, then stop
                PricingSpikeLrTest.setCurves(f, "LINEAR_ZERO", "FLAT_FWD");
                String[] names = {"boot", "npv", "qdelta"};
                ExecutionPlan[] plans = {p.boot(), p.npv(), p.qdelta()};
                for (int pi = 0; pi < 3; pi++) {
                    long total = System.nanoTime();
                    int i = 0;
                    for (ExecutionPlan.Node st : steps(plans[pi])) {
                        long t0 = System.nanoTime();
                        String text = text(st);
                        try {
                            // (the last statement's rows are read raw: the fixture checks no columns against the plan)
                            f.execute(text);
                        } catch (Throwable x) {
                            System.out.println("STEP " + names[pi] + " " + i + " FAILED: " + x);
                            break;
                        }
                        double ms = (System.nanoTime() - t0) / 1e6;
                        if (ms >= 200) {
                            System.out.printf(Locale.ROOT, "STEP %s %d %.0f ms (%d chars): %s%n", names[pi], i, ms,
                                    text.length(), text.substring(0, Math.min(120, text.length())).replace('\n', ' '));
                        }
                        i++;
                    }
                    System.out.printf(Locale.ROOT, "STEPS %s: %d statements in %.0f ms%n", names[pi], i,
                            (System.nanoTime() - total) / 1e6);
                }
                return;
            }
            base(label, p, c, f, duck.type(), 3);
            if (!"0".equals(System.getenv("SPIKE_SCEN"))) {
                String sizes = System.getenv("SPIKE_SIZES");
                for (int n : java.util.Arrays.stream((sizes == null ? "1000,10000,100000" : sizes).split(","))
                        .mapToInt(x -> Integer.parseInt(x.trim())).toArray()) {
                    scenarios(f, duck.type(), n);
                    for (String interp : new String[] {"LINEAR_ZERO", "LOGLINEAR_DF"}) {
                        PricingSpikeLrTest.setCurves(f, interp, "FLAT_FWD");
                        PricingSpikeLrTest.Timed t = boot(p, c, f, duck.type(), label, n >= 100000 ? 1 : 2);
                        System.out.printf(Locale.ROOT, "%s %s, %d quote sets: best %.0f ms, %.1f us a curve pair; %s%n", label,
                                interp, n, t.ms(), t.ms() * 1000 / n, vsQuantLib(interp, t.csv(), n));
                    }
                }
            }
        }
    }

    /** A plan's statements in order: a staged plan's steps, or its one statement. */
    static List<ExecutionPlan.Node> steps(ExecutionPlan plan) {
        return plan.root() instanceof ExecutionPlan.Sequence sq ? sq.steps() : List.of(plan.root());
    }

    /** A step's statement. */
    static String text(ExecutionPlan.Node st) {
        return switch (st) {
            case ExecutionPlan.Effect e -> e.sql().statement();
            case ExecutionPlan.Update u -> u.sql().statement();
            case ExecutionPlan.TdsResult t -> t.sql().statement();
            default -> throw new IllegalStateException("a step with no statement: " + st.getClass().getSimpleName());
        };
    }

    /** The base quotes on an open session: both curves under each interpolation against QuantLib's knots; on them the
     *  book's and the instruments' NPVs (the instruments reprice to zero) and every trade's quote deltas. */
    static void base(String label, Plans p, Sessions.Session c, Fixture f, DatabaseType type, int repeats) throws Exception {
        Map<String, Double> want = new LinkedHashMap<>();
        for (String l : Files.readAllLines(PricingSpikeLrTest.dir().resolve("curve_expected.txt"))) {
            if (!l.isBlank()) {
                String[] q = l.split(",");
                want.put(q[0] + "|" + q[1] + "|" + q[2], Double.parseDouble(q[3]));
            }
        }
        Map<String, Map<String, Double>> qrefs = qdeltaRefs();
        for (String interp : new String[] {"LINEAR_ZERO", "LOGLINEAR_DF"}) {
            PricingSpikeLrTest.setCurves(f, interp, "FLAT_FWD");
            PricingSpikeLrTest.Timed t;
            try {
                t = boot(p, c, f, type, label, repeats);
            } catch (Throwable e) {
                System.out.println(label + ": RUN REFUSED: " + String.valueOf(e).lines().findFirst().orElse(""));
                throw e;
            }
            System.out.printf(Locale.ROOT, "%s %s, the base quotes: best %.0f ms; %s%n", label, interp, t.ms(),
                    vsQuantLib(interp, t.csv(), 1));
            storeKnots(f, type, t.csv());
            for (String extrap : new String[] {"FLAT_FWD", "FLAT_ZERO"}) {
                PricingSpikeLrTest.setCurves(f, interp, extrap);
                PricingSpikeLrTest.Timed n = run(p.npv(), c, f, type, label + " NPVs", repeats);
                double worstBook = 0;
                double worstInst = 0;
                int count = 0;
                for (String[] r : PricingSpikeLrTest.rows(n.csv())) {
                    Double w = want.get(interp + "|" + extrap + "|" + r[0]);
                    double v = Double.parseDouble(r[1]);
                    double d = w == null ? Double.NaN : Math.abs(v - w);
                    count++;
                    if (Integer.parseInt(r[0]) > 1000) {
                        worstInst = Math.max(worstInst, Math.abs(v));
                    } else {
                        worstBook = Math.max(worstBook, d);
                    }
                }
                System.out.printf(Locale.ROOT, "%s %s/%s on lite's curves: %d NPVs in %.0f ms; the book's worst |lite - QuantLib|"
                        + " %.2e on notionals 1e6-2e7; the 23 curve instruments' worst |NPV| %.2e on 1e6%n", label, interp,
                        extrap, count, n.ms(), worstBook, worstInst);
                PricingSpikeLrTest.Timed q;
                try {
                    q = run(p.qdelta(), c, f, type, label + " quote deltas", repeats);
                } catch (Throwable e) {
                    System.out.println(label + ": QUOTE DELTAS REFUSED: " + String.valueOf(e).lines().findFirst().orElse(""));
                    throw e;
                }
                System.out.printf(Locale.ROOT, "%s %s/%s quote deltas in %.0f ms: %s%n", label, interp, extrap, q.ms(),
                        qdeltaDiff(q.csv(), qrefs.get(interp + "|" + extrap)));
            }
        }
    }

    /** The base checks, then scenario quote sets, on a cloud warehouse at its present size. The result cache is off in
     *  the session. */
    static void cloud(DatabaseType type) throws Exception {
        TestBackend backend = TestBackends.of(type);
        String label = "SPIKE CURVE " + type;
        Plans p;
        try {
            p = plans(backend.connectionBody());
        } catch (Throwable t) {
            System.out.println(label + ": PLAN REFUSED: " + t);
            throw t;
        }
        System.out.println(label + ": bootstrap SQL " + p.boot().answerSql().statement().length() + " chars; quote deltas SQL "
                + p.qdelta().answerSql().statement().length() + " chars");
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
                System.out.printf(Locale.ROOT, "%s: tables made and loaded in %.0f ms%n", label, (System.nanoTime() - t0) / 1e6);
                if (!"0".equals(System.getenv("SPIKE_BASE"))) {
                    base(label, p, c, f, type, 1);
                }
                String sizes = System.getenv("SPIKE_SIZES");
                for (String n0 : (sizes == null ? "1000,10000" : sizes).split(",")) {
                    int n = Integer.parseInt(n0.trim());
                    t0 = System.nanoTime();
                    scenarios(f, type, n);
                    double made = (System.nanoTime() - t0) / 1e6;
                    for (String interp : new String[] {"LINEAR_ZERO", "LOGLINEAR_DF"}) {
                        PricingSpikeLrTest.setCurves(f, interp, "FLAT_FWD");
                        PricingSpikeLrTest.Timed t;
                        try {
                            t = boot(p, c, f, type, label, 1);
                        } catch (Throwable e) {
                            System.out.println(label + ": " + n + " QUOTE SETS REFUSED: "
                                    + String.valueOf(e).lines().findFirst().orElse(""));
                            throw e;
                        }
                        System.out.printf(Locale.ROOT, "%s %s, %d quote sets (made in %.0f ms): %.0f ms, %.1f us a curve pair;"
                                + " %s%n", label, interp, n, made, t.ms(), t.ms() * 1000 / n, vsQuantLib(interp, t.csv(), n));
                    }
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
            case "Snowflake" -> cloud(DatabaseType.Snowflake);
            case "Databricks" -> cloud(DatabaseType.Databricks);
            case "ClickHouse" -> local(TestBackends.of(DatabaseType.ClickHouse));
            default -> throw new IllegalStateException("SPIKE_ONLY is unset (DuckDB), Snowflake or Databricks, not " + only);
        }
    }
}
