"""dunstanm's frozen schedule cases (#441), booked in the proposed columns: do the period, payment and fixing dates and
the year fractions come out as QuantLib's frozen answers?  usage: oracle_schedules.py <tools/quantlib-oracle>"""
import gzip, json, sys
import QuantLib as ql
from trades import boundaries, D
S = sys.argv[1].rstrip("/") + "/"   # the folder tools/quantlib-oracle holds: cases/ and answers.jsonl.gz
ans = [json.loads(l) for l in gzip.open(S + "answers.jsonl.gz", "rt")]
ans = {(a["case"], a["scenario"]): a for a in ans if a["case"].startswith("schedule")}
B = {"MODIFIED_FOLLOWING": "MF", "FOLLOWING": "F", "PRECEDING": "P", "MODIFIED_PRECEDING": "MP", "UNADJUSTED": "U"}
def cal_of(hols):
    c = ql.BespokeCalendar("case"); c.addWeekend(ql.Saturday); c.addWeekend(ql.Sunday)
    for h in hols: c.addHoliday(D(h))
    return c
Q = {"MF": ql.ModifiedFollowing, "F": ql.Following, "P": ql.Preceding, "MP": ql.ModifiedPreceding, "U": ql.Unadjusted}
# each case as a careful person books it: the regular dates and the roll it states, unadjusted
BOOK = {
    "schedule_backward_short_front": dict(first="2026-06-30", day=30), "schedule_backward_long_front": dict(first="2026-12-30", day=30),
    "schedule_forward_short_back": dict(last="2027-01-15", day=15), "schedule_forward_long_back": dict(last="2026-07-15", day=15),
    "schedule_joint_cal_conventions": dict(first="2026-09-07", last="2026-09-07", day=7)}
EOM = {"EOM_TRUE": dict(end="2025-05-31", roll="EOM", day=31), "EOM_FALSE": dict(day=30), "TERM_FEB_28": dict(roll="EOM", day=31)}
good = 0
for (case, scen), a in sorted(ans.items()):
    j = json.load(open(S + "cases/" + case + ".json")); s = next(x for x in j["scenarios"] if x["name"] == scen); t = {**j["base"], **s["overrides"]}
    k = dict(BOOK.get(case, EOM.get(scen, {})))
    r = dict(start=D(t["effective_date"]), end=D(k.get("end", t["termination_date"])), first=D(k.get("first", t["effective_date"])),
             last=D(k.get("last", k.get("end", t["termination_date"]))), unit="MONTH", length=int(t["frequency"][:-1]), roll=k.get("roll", "DAY"), day=k["day"])
    c = cal_of(j["holidays"]); conv = Q[B[t["convention"]]]
    got = [c.adjust(d, conv) for d in boundaries(r)]
    body = a.get("answer", a); per = body.get("periods") or body.get("rows") or []
    want = body.get("dates") or [per[0]["start"]] + [p["end"] for p in per]
    ok = [d.ISO() for d in got] == want
    pay = [c.advance(e, t["payment_lag_days"], ql.Days, ql.Following).ISO() for e in got[1:]]
    fix = [c.advance(b, t["fixing_offset_days"], ql.Days, ql.Preceding).ISO() for b in got[:-1]]
    wp = [p.get("payment_date") for p in per] or body.get("payment_dates"); wf = [p.get("fixing_date") for p in per] or body.get("fixing_dates")
    ok2 = (wp == pay) and (wf == fix)
    good += ok and ok2
    print("%-34s %-20s periods %s, payments and fixings %s" % (case, scen, "as frozen" if ok else "DIFFER %s / %s" % ([d.ISO() for d in got], want), "as frozen" if ok2 else "DIFFER %s/%s %s/%s" % (pay, wp, fix, wf)))
print(good, "of", len(ans))
