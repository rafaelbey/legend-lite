"""Two swaps filed with the SEC print every period's start.  Booked in the proposed columns, do the periods come out on
the contract's own dates?  (The rows were read from the filings by a page-extraction tool.)"""
import QuantLib as ql
from trades import boundaries, BDC, D
NY = ql.UnitedStates(ql.UnitedStates.FederalReserve)
C1 = """2022-04-29 2022-05-31 2022-06-30 2022-07-29 2022-08-31 2022-09-30 2022-10-31 2022-11-30 2022-12-30 2023-01-31 2023-02-28 2023-03-31
2023-04-28 2023-05-31 2023-06-30 2023-07-31 2023-08-31 2023-09-29 2023-10-31 2023-11-30 2023-12-29 2024-01-31 2024-02-29 2024-03-29 2024-04-30
2024-05-31 2024-06-28 2024-07-31 2024-08-30 2024-09-30 2024-10-31 2024-11-29 2024-12-31 2025-01-31 2025-02-28 2025-03-31 2025-04-30 2025-05-30
2025-06-30 2025-07-31 2025-08-29 2025-09-30 2025-10-31 2025-11-28 2025-12-31 2026-01-30 2026-02-27 2026-03-31 2026-04-30 2026-05-29 2026-06-30
2026-07-31 2026-08-31 2026-09-30 2026-10-30 2026-11-30 2026-12-31 2027-01-29 2027-02-26 2027-03-31 2027-04-30""".split()
C2 = """2025-09-05 2025-10-01 2025-11-03 2025-12-01 2026-01-02 2026-02-02 2026-03-02 2026-04-01 2026-05-01 2026-06-01 2026-07-01 2026-08-03
2026-09-01 2026-10-01 2026-11-02 2026-12-01 2027-01-04 2027-02-01 2027-03-01 2027-04-01 2027-05-03 2027-06-01 2027-07-01 2027-08-02 2027-09-01
2027-10-01 2027-11-01 2027-12-01 2028-01-04 2028-02-01 2028-03-01 2028-04-03 2028-05-01 2028-06-01 2028-07-03 2028-08-01 2028-09-01 2028-10-02
2028-11-01 2028-12-01 2029-01-02 2029-02-01 2029-03-01 2029-04-02 2029-05-01 2029-06-01 2029-07-02 2029-08-01 2029-09-04 2029-10-01 2029-11-01
2029-12-03 2030-01-02 2030-02-01 2030-03-01 2030-04-01 2030-05-01 2030-06-03 2030-07-01 2030-08-01 2030-09-03""".split()
def dates(r):
    raw = boundaries(r)
    rule = lambda i: r["sbdc"] if i == 0 else r["ebdc"] if i == len(raw) - 1 else r["bdc"]
    return [NY.adjust(d, BDC[rule(i)]).ISO() for i, d in enumerate(raw)]
def compare(name, r, want):
    try: got = dates(r)
    except Exception as e: print("%-62s refused: %s" % (name, e)); return
    print("%-62s %d of %d dates as printed; differ: %s" % (name, len(set(got) & set(want)), len(want), sorted(set(got) ^ set(want))[:6]))
M = dict(unit="MONTH", length=1, bdc="MF")
compare("contract 1: month end, end date not adjusted", dict(M, start=D("2022-04-30"), first=D("2022-04-30"), last=D("2027-04-30"), end=D("2027-04-30"), roll="EOM", day=30, sbdc="MF", ebdc="U"), C1)
compare("contract 2: from 5 Sep, on the 1st, to 1 Sep unadjusted", dict(M, start=D("2025-09-05"), first=D("2025-10-01"), last=D("2030-09-01"), end=D("2030-09-01"), roll="DAY", day=1, sbdc="MF", ebdc="MF"), C2)
compare("contract 2, but from its printed (adjusted) end date, 3 Sep", dict(M, start=D("2025-09-05"), first=D("2025-10-03"), last=D("2030-09-03"), end=D("2030-09-03"), roll="DAY", day=3, sbdc="MF", ebdc="MF"), C2)
