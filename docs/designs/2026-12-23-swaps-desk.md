# The Swaps desk: an example of DataCube's that prices swaps live in the browser (2026-12-23)

**Signed off:** the user, 2026-12-23: "Do it as it's own page"

That answered "Should I build it as its own page on the shared trading model?", asked with the sources below, the ingests,
the data product and the data space, and that it opens from the web beside the trading desk.

**Amended 2026-12-23:** the desk shows its risk, by curve and tenor, from the run that prices it, and the market a basis
point higher goes. Signed off by the user, 2026-12-23: "Yes risk on swaps next, let's get swaps working end to end then we
move on to harder products", to "Shall I build risk on swaps next, before the other products?", asked with what it would
show and that the desk would show it straight away.

**Amended 2026-12-23** after two expert reviews of its screens, and with a tab on why the desk made what it made ("What it
is"). Signed off by the user, 2026-12-23: "Yes please", to "Shall I merge these fixes (PR #464) into main once the checks and
the review pass, and then add the view of why the desk made money today?"

**Amended 2026-12-23** with a tab on what a bad day would cost the desk, and which tenors would do it. Signed off by the user,
2026-12-23: "Yes bad day and dv01 by tenor?  Or that's not how traders think [...] Then harder products", to "Shall I finish
swaps with a bad-day view first, or go straight to the harder products?"

## The problem

The pricing library prices swaps through lite, but nobody can see it do so without a checkout, a database file and a
script. The user, 2026-12-23: "the real question is not if we can make one command but if we can make a real datacube
example project that people can open directly from the web for real - very similar to trading screen where has real data
space with data product and ingest"; and it should reuse the trading model and the projects, "so it all kinda connects
with desk and time series models".

## The rulings it rests on

- The execution tenet: DuckDB in the tab works out every figure shown. The simulation writes only what a system would
  publish: trades, terms, curves, fixings, holidays. It prices nothing.
- Data enters a database through a load and only a load (`docs/DATA_IN_THE_PLAN_2026_11_09.md`): each table is made and
  landed by its ingest's plan.
- The projects are used as they are: nothing in the trading model or the pricing library changes for the desk.

## The approach

**The project** (`datacube/demo/swaps`), a version the site releases beside the trading desk's:

| From the trading model | From the pricing projects |
| --- | --- |
| Books, desks, traders, counterparties, currencies' rates | Each swap's terms, leg by leg |
| A curve's days, in the class the time-series examples read | Live curves, fixings, payment calendars |

Seven ingests land each project's own table under its own name, so the library, written over the projects' stores, reads the
landed tables by a runtime that binds them. A pricing run's answer lands beside them as one more dataset, `SWAP_RESULT`:
what each leg is worth, and what each swap gains if the rate at one point of one curve rises by a basis point. So does a
stress run's, `SWAP_STRESS`: what each book would make under each scenario.
Two data products, a deployment to the tab and a data space publish them, as the trading desk's do.

**The page** is a saved page, one file exported by DataCube's own menu (File ▸ Export Page File…); no code writes it. The
user, 2026-12-23: "I hope no bespoke code? Just a saved datacube page?" It has eight tabs (the book, its day's P&L, its
risk, what a bad day would cost it, its swaps, the rates of new swaps, its clients, the curves' past), and every grid and chart
reads one of seven functions of the model.

**A swap's DV01,** what it gains if a rate rises by a basis point, is the pricing library's exact derivative at each point of
each curve, never a second pricing. The Risk tab adds it up by tenor and curve, and by currency, book, curve and tenor down
to each swap, now and at last close. The Book tab's is a swap's added over every tenor.

**Why the desk made what it made today** has a tab: each curve point's DV01 at last close times how far its rate has moved
since; what the day's new trades are worth; and what neither explains. The three add up to the day's P&L. That comes from
pricing the book twice, and the DV01s from their own formula, so the last of the three checks one against the other as the
market moves. It is the curvature a DV01 leaves out: $52 of $366,900, on the book of 1,000.
- Each DV01 a pricing run publishes comes with the rate it was worked out at (`SWAP_RESULT.RATE`). The market's rates land
  most of a second before the values priced from them, and a view that read both would call the gap between them P&L.
- Not in it: a day's interest, since last close's curves are read as of today; and what the exchange rate did to the value
  the book had. The day's P&L leaves out both.

**What a bad day would cost** has a tab, Stress: what today's book would make if each of the past two years' days came again,
that is, each curve's moves of that day from today's curves; and under four what-ifs, all rates up or down 100bp, the curve
steeper or flatter. The pricing library values every swap again under each (`pricing::scenarioValues`), so nothing is
approximated; the worst day costs the most, and VaR is the loss that one past day in a hundred is worse than.
- **Which tenors would do it:** at each point of each curve, its DV01 times how far the scenario moves that rate. What that
  leaves out has a column of its own, the convexity, so that a scenario's parts add up to its swaps priced again.
- A stress run's figures are in dollars at the exchange rate it found, and its DV01s are the last pricing run's: a screen of it
  mixes no two moments.
- On 1,000 swaps, 540 scenarios take the tab's one database three seconds, during which the market waits. So the run waits for
  someone to open the tab, and comes round again every ten moves only while they look at it.

**Columns and headings carry the names swaps traders use:** NPV, day P&L, par rate, DV01, tenor (the user, 2026-12-23:
"Should we use column names that traders recognize? Is this dv01/Delta?"). Some quote DV01 for a rate that falls, with the
opposite sign, so its headings say +1bp. A tenor is written `00Y 6M`, `01Y`, `10Y` so that it sorts: a chart orders an axis
by its own text or by its value, and by no other column.

**What the screens keep to,** from two expert reviews of them, a swaps market maker's and a risk controller's, both an AI's
(the user, 2026-12-23: "Is it worth running all of our pricing and risk screens through an expert trader audit?"):
- Risk stands at the curve points that drive it, never at a swap's final maturity, in groups around 2Y, 5Y, 10Y and 30Y.
- The Risk tab shows each curve on its own: three euro curves added up hide what stands between them. Each index is named.
- Every grid that groups has its total row. Money is in thousands.
- A swap's size is in its own currency, and its direction is the desk's: we pay, we receive.
- The rate that would make a running swap worth nothing is its break-even rate, not its par rate: it counts the coupon under
  way whole.
- The day's P&L is since last close. The rates on History are zero rates, and those on Rates par rates; both say so.

**The one part that is code** is the simulated bank: it deals the swaps, moves the curves and publishes both as a bank's
systems would.

**What is shared, not copied**: what starts a desk in the tab moves out of the trading desk to `demo/live-desk.ts`, and a
desk becomes one entry in `demo/desks.ts`. The live engine takes two things more: which tables to land, by the store that
includes them; and a database of the desk's own in the tab's DuckDB, since both desks land `BOOK`, `DESK` and others. The
landing plans of all its tables are asked for in one question, which the trading desk gains too.

## What it will not do

- No desk on a server (Deephaven or a warehouse): pricing runs on DuckDB first.
- No curves built from quotes, and no options: later phases of the pricing plan. A point's rate is the curve's own zero
  rate there, not the quote of a swap that long.
- The pricing run is started by the page. Lite does not run a product's stored view yet
  (`docs/designs/2026-12-22-lakehouse-end-to-end.md`, step 4); when it does, `SWAP_RESULT` becomes one, and `SWAP_STRESS` too.

## The proof

- `//datacube:swaps_desk_test`: the desk run whole on DuckDB in Node, every swap and quote priced, each swap's risk by
  point, its day's P&L explained by its DV01s to within their curvature, a market move, a new deal, its tables apart from
  the tab's own. Of a stress run: each scenario's parts add up to its P&L, a hundred basis points up is a hundred times the
  Risk tab's DV01 but for the convexity, and the worst day's moves are those the History tab has.
- `//datacube:verify_swaps_desk_test`: the published site in a browser, its eight tabs filled and moving, and the trading
  desk opened in the same tab.
- By hand, once: every value of the 1,000-swap book against QuantLib's from the same tables, as the day opened and now; and
  4,224 deltas, those of 309 of its swaps, the worst 5e-8 of a dollar out.
- `//datacube:verify_live_desk_test` and `desk_model_test`: the trading desk as before.

## Tier and landing

Tier 2, one PR. No register row: nothing departs from legend-engine.
