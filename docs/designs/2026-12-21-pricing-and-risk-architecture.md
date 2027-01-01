# Pricing and risk in lite: one design for every product, built in phases (2026-12-21)

**Signed off:** the user, 2026-12-21: "Yes but we don't need a crazy audit of the design, if we want we can do a quick
pass here if the design and plan - then I would go straight to the spikes to actually see if this can be built for
real", to "Do you sign off both pricing pages, so I can post a note to Dunstan on #108 that we've started and then build
in the order above?" It signs off this page and version 1's together.

**Amended 2026-12-22** with five of dunstanm's review points on #404: a day count reads its period; the curve solve
is keyed by layer; a trade's CSA comes from its two legal entities unless the trade has its own; an option's exercise
times are instants; curves that read each other are solved together. Signed off by the user, 2026-12-22: "Yes to
all", to "Shall I add points 1 to 5 to the design on #404, review it, merge it into main, and post this reply to
dunstanm there?"

**Amended 2026-12-22** by `2026-12-22-pricing-data-model.md` (the data-model page below), which now holds the tables:
contracts' terms apart from trades, valuations apart from scenarios, and the history of both. Signed off by the user,
2026-12-22: "Yes sign off with swaps first and ask Dunstan", to "Do you sign off #442 with swaps priced first, and
shall I post its five questions to dunstanm there?"

**Amended 2026-12-23** with version 1's page: sensitivities come by trade, and a book's are its trades' summed. Signed off
by the user, 2026-12-23, with that page's: "Yes accept".

This page is the shape of pricing and risk in lite for every product a bank trades, and the order to build it in.
Version 1, linear rates, is its first phase: `2026-12-20-pricing-v1-linear-rates.md`, revised to match. The work starts
with spikes (below). dunstanm's review continues alongside them, and can still change names, project boundaries and the
phases' order. The page starts from dunstanm's #96, #107 and #108, version 1's design, and the clean-sheet record and
measurements in `docs/records/pricing-2026-12-20/`.

It answers the user's questions of 2026-12-21: whether this extends to "all other products that banks trade including
options and other crazy complex bespoke derivatives", whether "the risk calc [is] an approximation of the delta or the
real math derivative", what our own view of the six questions to dunstanm is, whether "the conventions, last knot,
rate/discount should all be configurable", what "the right shape of the tables and data models" is, and whether this is
"even a tractable problem ... For all products at scale".

## The problem

1. **Version 1's machinery extends, but its trade model does not.** Its terms table, `PR_LEG`, is a swap leg. Built
   that way, every new product adds a table and the code that reads it, and "all products" never finishes.
2. **The repository already describes pricing and risk data three times, and #108 adds a fourth.**
   - `projects/risk-core`: risk factors, curve points by tenor, sensitivities, VaR, expected shortfall, stress
     scenarios and their shocks.
   - `projects/product-pricing`: which model prices which product, discount curves and their points by tenor,
     volatility surfaces, calibrations, prices and greeks.
   - The compiler's stress model, `core/src/test/resources/stress/`: 228 files that `StressCorpus` compiles. Among them
     are yield curves (`835-curves.pure`), OTC derivatives (`84-otc-derivatives.pure`), valuation models
     (`820-valmodels.pure`), market risk (`85-market-risk.pure`) and stress tests (`880-stresstests.pure`). They are
     fields with no maths, written to load the compiler.
   - #108's `projects/pricing` adds its own curve, binding, scenario and cashflow tables beside these.

   A curve alone is held by date in #108 (`PR_CURVE_KNOT`) and by tenor in two projects (`PPR_CURVE_POINT`,
   `RSK_FACTOR_CURVE_POINT`).
3. **Version 1's six questions to dunstanm were left open.** They need proposals: an expert proposes, and the reviewer
   confirms or pushes back.
4. **Project boundaries fix table names.** Each project prefixes its own tables (`projects/CONTRACT.md`), so a table
   that moves to another project later is renamed. Boundaries are cheapest to decide before the first table lands.

## The rulings it rests on

- **The world-map tenet:** a product is a program in Pure. There are no pricing natives, no interpreter and no numbers
  computed in Java. A mathematical function a product needs is a native like any other, one SQL lowering rule: `erf`,
  #107, ruled (S308).
- **Tenet 1 of the six:** the database computes every price and every risk number; Java orchestrates.
- **G1 and the reference-checkout tenet:** QuantLib, and later ORE (the open-source risk engine built on it), stay
  outside lite. Their answers are test input, frozen in the repository. Nothing in lite or its tests runs them.
- **G6, G7 and invariant 4:** the database does the work. Nothing falls back and nothing defaults: every convention a
  valuation reads is stated in data, or the row that lacks it is refused by name.
- **G10, determinism:** a valuation reruns to the same answer. What it reads keeps its history (the data-model page),
  and simulations their seed.
- **#TS's lean SQL:** `2026-12-12-ts-lean-sql.md` and `2026-12-13-ts-line-check-once.md`. SQL size pins only go down,
  and each check runs once, where its input is first read.
- **The project contract** (`projects/CONTRACT.md`): one project a folder, its own prefix, its dependencies declared in
  `projects/BUILD.bazel`.
- **The user's direction, 2026-12-21:** "The other products answer should eventually be "all" but in phases"; "The
  conventions, last knot, rate/discount should all be configurable I would think?"; "We should decide the right shape of
  the tables and data models"; "Yes write it all up in detail please".
- It changes no ruling. It adds no difference from legend-engine, which has no pricing.

## The approach

### The shape: six inputs, three steps, one chain for risk

```
 reference data   calendars; rate indices and their conventions
 contracts        a contract's payouts, and each payout's terms
 trades           who is in a contract, on which side, and since when
 market data      a market's curve knots, fixings; later quotes, surfaces, spots
 curve models     which curves exist, how each is read, which discounts or projects what
 valuations       a market and a time; and scenarios: shocks over risk factors
                                    |
 1. resolve   (dates only)   payouts -> primitive rows, one shape for each kind
 2. static    (dates only)   the dates each curve is asked, their interpolation weights, year fractions
 3. warm      (rates)        each market, shocked -> discount factors, forwards -> values -> sums
 risk                        the same rows, chained by joins: value -> its inputs -> knots -> quotes
```

Steps 1 and 2 depend on dates alone. They are computed once for a valuation date and shared by every scenario. Step 3
is the only part that reads rates. This is version 1's split, and it holds for every product: an option adds a
volatility to step 3's inputs, and a tree or a simulation adds steps inside it, but nothing changes above it.

### Trades are payouts

**A product is a combination of a few kinds of payment obligation.** The Common Domain Model (CDM), which ISDA started
and FINOS now hosts, as it hosts Legend, describes every OTC derivative this way. Its `Payout` is one of eight kinds:
`InterestRatePayout`, `OptionPayout`, `CreditDefaultPayout`, `PerformancePayout`, `SettlementPayout`,
`CommodityPayout`, `FixedPricePayout` and `AssetPayout`. Two interest-rate payouts make an interest-rate swap; an
interest-rate payout and a credit-default payout make a credit default swap.

We take the decomposition, not the object graph. CDM is very large and deeply nested; lite keeps flat tables, one per
kind, in Pure. A new product is a new combination of existing kinds. A new kind is added only when no combination
describes the product.

| Our kind | CDM's | What it is | Phase |
|---|---|---|---|
| rate | `InterestRatePayout` | a leg: fixed, term-rate or overnight compounded coupons; later inflation and CMS | 1 |
| amount | (held inside other payouts) | known amounts on known dates: principal exchanges, a bond's redemption. A trade's own fees are trade-capture's | 1 |
| settlement | `SettlementPayout` | a forward exchange: an FX forward, or a forward on a bond or on shares | 2 |
| option | `OptionPayout` | a right, at its exercise times, to enter other payouts of the same contract or to end them | 3 (European), 5 (Bermudan, American) |
| performance | `PerformancePayout` | an equity's or an index's return and its dividends; later variance | 3 |
| credit default | `CreditDefaultPayout` | protection on a reference entity; its premium is a rate payout | 4 |
| commodity | `CommodityPayout` | a commodity's floating price | later |
| scripted | (none) | a payoff written in Pure over simulated paths, for what no combination describes | 6 |

How products combine:

| Product | Payouts |
|---|---|
| Fixed-float swap (term-rate or overnight) | 2 rate |
| Basis swap | 2 rate, both floating |
| FRA | 1 rate: one period, settled at its start |
| Deposit | 1 rate (one period) and 2 amount (the principal out and back) |
| Cross-currency swap | 2 rate in two currencies and 4 amount (the initial and final exchanges); resets later |
| FX forward | 1 settlement |
| Fixed-rate bond | 1 rate and 1 amount (the redemption) |
| Cap or floor | 1 option over a rate payout's coupons, each coupon an optionlet |
| European or Bermudan swaption | 1 option over 2 rate payouts, with one or several exercise times |
| Callable bond | 1 rate, 1 amount and 1 option (the issuer's right to end them) |
| FX or equity option | 1 option over 1 settlement (the exchange at the strike) |
| Equity or total return swap | 1 performance and 1 rate (the funding leg) |
| Credit default swap | 1 rate (the premium) and 1 credit default |
| Autocallable note | 1 scripted: its coupons, its early redemption and its final redemption |

**The tables are the data-model page's:** each contract's terms by version, a list of its payouts, one terms table for
each kind, and #108's booked cashflows, which enter at the primitive level.
- A payout has a kind and a direction (+1 received, −1 paid, as the contract's buyer sees it). The list lets the library
  refuse a payout whose terms are missing or held twice. It is also what an option names when it says which payouts it
  is a right over.
- Phase 1 has the rate and amount payouts. Each later kind brings its terms table in its phase.
- **An option's exercise times are instants** (a date and time in UTC), not dates. The cut (10:00 in New York, 15:00
  in Tokyo) and daylight saving move an FX option's value in its last days, so its time to expiry runs from the
  valuation's instant to the exercise's.
- **The trade itself** is trade-capture's (`TC_TRADE_VERSION`). Netting sets, which XVA needs, come with phase 6.
- **A trade's CSA picks its discount curve.** It names a set of collateral terms (euro cash at €STR, say, or no
  collateral), not a legal agreement. It is found by a stated rule:
  - the trade's own, where it has one (a side letter: a nullable column on the trade's version);
  - else the one its two legal entities trade under on that day, from a table keyed by the pair: its book's entity
    (everything in one book belongs to one entity) and its counterparty's;
  - else the trade is refused by name.

  `legal-core` and `collateral-core` keep the agreements themselves. The pair's row is the label pricing reads, so two
  entities with no collateral, or with an old agreement and a new one, still have one answer on any day. Trades that
  stay under the old one name it as their own. A clearing house is a counterparty like any other. A trade that will
  clear carries the clearing house's CSA as its own from its trade date, so its value does not jump when it clears.

### Conventions are data, from closed lists

- **Every choice a valuation depends on is a column**, on the curve, the rate index or the payout, or sets the flag
  that says the contract has a term the columns do not hold. A column's values come from a closed list: a Pure
  enumeration with an enumeration mapping, as #108 already does for interpolation (its review item: an unknown method
  "priced silently", fixed by an enumeration).
- **Nothing defaults.** A payout states every convention it uses, and the library never fills one in. A booking tool
  may copy a rate index's conventions into a new payout, but that is the booking's business: what is stored is what is
  priced. A missing or unknown value is refused by name (`INVALID_PAYOUT`, `INVALID_CURVE`).
- **Each value a phase prices costs three things:** its formula, its sensitivity (for the risk chain) and a frozen
  QuantLib case. So a value is priced when a real book needs it. A list can hold a value sooner, and it is refused by
  name until then.
- **Phase 1's lists** (the details are version 1's):
  - **Day counts:** ACT/360, ACT/365F, 30/360 (ISDA's bond basis), 30E/360, 30E/360 (ISDA) and ACT/ACT (ISDA). ACT/ACT
    (ICMA) comes with bonds in phase 2, and BUS/252 when a book needs it. A day count reads the period it accrues, not
    two bare dates: 30E/360 (ISDA) treats the last day of February differently when the period ends on the contract's
    termination date, and ACT/ACT (ICMA) needs the coupon's reference period. So a new day count is one new formula,
    and its callers do not change.
  - **Business-day conventions:** following, modified following, preceding, modified preceding and unadjusted. The
    start, the end, the periods between them and the payment each have their own.
  - **Calendars:** core-calendar's weekends and holidays, and joint calendars (a business day in each calendar
    named).
  - **Schedules:** frequency; the roll (a day of the month, the month's end, or IMM's third Wednesday); the first and
    last regular dates, outside which a period is odd; and payment lag in business days. Dates that do not fit are
    refused.
  - **Overnight compounding:** lookback (days), observation shift (yes or no) and lockout (days); a payment delay is
    the schedule's payment lag. Averaging and a compounded spread are on the list, and refused until later.
  - **Curves:**
    - interpolation: #108's three methods (log-linear discount factors, linear zero rates, linear discount factors);
    - after the last knot: a flat zero rate, or a flat forward rate (the forward at the last knot, held); before the
      first knot, a flat zero rate;
    - what a knot holds: a zero rate or a discount factor.
- **Rate indices are reference data with conventions of their own,** as ISDA's definitions publish them: currency,
  tenor, the index period's day count and business-day convention, fixing calendar and fixing offset. A term-rate
  coupon reads two sets of conventions, both stated:
  - its index's, for the forward rate's period and year fraction (τ<sub>obs</sub>);
  - its own payout's, for its accrual (τ) and for how long before a period its rate is fixed.

### Market data and curve models

- **A market is one day's snapshot,** named by a `MARKET_ID` on each of its rows. `MD_MARKET` says which day, and its
  curves are measured from it.
- **A curve model** (#108's `MODEL_ID`) says which curves exist, how each is read, and which curve discounts or projects
  what:
  - **a curve's definition**, one row per `(MODEL_ID, CURVE_ID)`: its currency, what its knots hold, its interpolation,
    and its rule after the last knot. #108 keeps the method on every knot and refuses mixed methods; one row per curve
    makes mixed methods impossible.
  - **bindings**, from #108: the discount curve by `(MODEL_ID, CCY, CSA)` and the projection curve by
    `(MODEL_ID, CSA, RATE_INDEX)`, since one index has a different swap rate at each clearing house.
  - **from phase 2,** the instruments each curve is calibrated to (its nodes), and the curves each instrument reads.
    The order follows from those: a curve is built after the curves it reads, and curves that read each other are
    built together.
- **Knots** are keyed by `(MODEL_ID, MARKET_ID, CURVE_ID, LAYER_ID, PILLAR)` and hold a date and a value.
  - The pillar is the knot's stable name: a tenor such as `5Y`, or a named date such as a central-bank meeting.
  - The date is where that pillar falls in this market.
  - A stable name is what makes a knot a risk factor with a history: yesterday's 5Y and today's are the same factor at
    different dates. Historical VaR and P&L explain need exactly that.
  - In phase 1 knots are given. From phase 2 they are the calibration's output, and may still be given.
  - A layer adds knots on top of a curve's own: a turn-of-year jump, or steps at central-bank meetings. Phase 2's
    calibration keys its unknowns by layer from the start, though only `BASE` has rows until a layer is added.
- **Fixings** are keyed by `(RATE_INDEX, FIXING_DATE, RECEIVED_AT)` and hold the rate.
  - The valuation's time (#108's `VALUATION_TS`) decides what is known: the latest to reach us at or before it.
  - A correction is a later row, so a past valuation reruns exactly (G10).
  - Whether today's fixing is known is then a fact in the data, not a rule in code.
- **Later market data,** each in the phase that first needs it:
  - phase 2: quotes for calibration; FX spots and forward points (core-fx's `CFX_RATE` already holds them);
  - phase 3: volatility surfaces and cubes, SABR parameters, and equity spots, dividends and repo;
  - phase 4: credit curves, CPI fixings, inflation curves and seasonality;
  - phase 6: correlations.
- **One curve, one table.** Market data gets a project of its own (below). Product-pricing's and risk-core's curve
  tables become views over it, or go.

### Valuation: primitive rows, four tiers of method

**Resolution turns payouts into primitive rows** of a closed list of kinds. Each kind has one value formula and one
closed-form sensitivity, written once in Pure. N is the notional, signed by direction; P<sub>d</sub> is a discount
factor on the discount curve; τ is a year fraction.

| Primitive | Value | Phase |
|---|---|---|
| known amount | A·P<sub>d</sub>(pay) | 1 |
| fixed coupon | N·K·τ·P<sub>d</sub>(pay) | 1 |
| term-rate coupon | N·τ·(F + s)·P<sub>d</sub>(pay); F is the projection curve's forward over the index period, or its fixing once known | 1 |
| overnight compounded coupon | N·τ·(R + s)·P<sub>d</sub>(pay); R is the compounded rate, which version 1's design defines | 1 |
| FRA settlement | N·τ·(F − K)/(1 + τ·F)·P<sub>d</sub>(start) | 1 |
| amount in another currency | A·P<sub>f</sub>(pay) on the foreign currency's discount curve, times the spot FX rate | 2 |
| futures rate | a forward plus a convexity adjustment | 2 |
| equity return | N·(F(end)/F(start) − 1)·P<sub>d</sub>(pay), with F the equity forward from spot, dividends and repo | 3 |
| optionlet (caplet, floorlet) | Black or Bachelier on F, with σ from a surface | 3 |
| European swaption | the annuity times Black or Bachelier on the forward swap rate | 3 |
| FX or equity European option | Garman–Kohlhagen or Black–Scholes, with the forward read from the curves | 3 |
| risky amount; protection | A·P(pay)·Q(pay); (1 − R)·Σ P(t<sub>i</sub>)·(Q(t<sub>i−1</sub>) − Q(t<sub>i</sub>)), with Q survival and R recovery | 4 |
| inflation coupon | N·(I(end)/I(start) − 1)·P(pay), with I the CPI forward, its lag and its seasonality | 4 |

**The methods come in four tiers.** Each is a SQL shape lite already plans, except the last tier's random-number
generator:

- **A. Sums** (joins and group-bys): the linear kinds, and scenario sets by date tuples. Phase 1, measured.
- **B. Closed forms, row by row:** the option kinds, with Φ written in Pure over `erf` (#107, S308), and SABR's
  volatility by Hagan's formula. Phase 3.
- **C. Recursion** (`recurse`):
  - **calibration:** each round solves one pillar of every curve at once by Newton's method; where the bootstrap is
    linear, a scan of window sums replaces the recursion.
    - Curves that read each other are solved together, by repeating the bootstrap until every quote reprices, or by a
      Newton step over all their unknowns at once; phase 2's design picks one from measurements. 3M and 6M EURIBOR
      joined by a basis swap are such curves, and so are a euro curve collateralised in dollars and its
      cross-currency basis. One pass in order is not enough: dunstanm measured it missing these two cases' quotes by
      7 to 45 basis points.
    - The number of an instrument's payments between two pillars has no fixed limit. A semi-annual swap makes ten
      between 10 and 15 years; the record's probe had room for five;
  - **quote risk:** back-substitution through the calibration's Jacobian, which is triangular when the curves are
    built in order; for curves built together, a linear solve;
  - **trees for early exercise:** backward induction, with a window function in the step.

  Phases 2 and 5, measured in the record.
- **D. Simulation:** Monte Carlo over a relation of paths. Phase 6, after a design of its own.
  - The generator is counter-based: each draw is a hash of seed, path, step and factor, so a rerun draws the same
    numbers (G10). Drawing the same numbers on every database is part of that design.
  - Normals come from an inverse-normal formula in Pure.
  - A payoff is a Pure function over paths.
  - Early exercise uses least-squares regression, written as aggregates (Longstaff–Schwartz).

**Which model prices which product is data,** and product-pricing already holds it: `PPR_MODEL_ASSIGNMENT`, from
product subtype to model. Its manifest's thesis is that "the product type picks the model". Nothing is chosen silently:
a product with no assigned model is refused, and the table's `FALLBACK_MODEL_CODE` is not read.

### Risk: exact, by the chain rule, against what traders hedge

- **First-order sensitivities are exact derivatives,** computed by the chain rule as joins, in adjoint order: the book
  is summed first, then the chain is applied once. The chain grows by phase:
  - from a value to its primitive's inputs (discount factors, forwards, volatilities): closed form, one formula per
    kind;
  - from those inputs to the knots: each interpolation method's weights (phase 1);
  - from the knots to the quotes: the calibration's Jacobian, triangular for a bootstrap, solved by back-substitution
    (phase 2);
  - from the inputs to volatility points: each surface's interpolation weights (phase 3).
- **What a sensitivity is taken against:**
  - the knots (phase 1);
  - the quotes traders hedge with: deposits, futures, swap rates (phase 2);
  - a regulator's prescribed tenors, by a fixed mapping of the same numbers.
- **The regulator's definition.** Basel's standardised approach (FRTB) defines interest-rate delta as a PV01. MAR21.19:
  "PV01 is measured by changing the interest rate r at tenor t ... by 1 basis point (ie 0.0001 in absolute terms) and
  dividing the resulting change in the market value ... by 0.0001".
  - It is measured at ten prescribed tenors, 0.25 to 30 years, never at a bank's own (MAR21.8 and its FAQ).
  - It is computed with the pricing models the bank reports its P&L with (MAR21.17).
  - Other formulations are allowed where their results are "very close to the prescribed formulations" (FAQ1 to
    MAR21.16).

  Lite can report either form: the exact derivative mapped onto the ten tenors, or the 1bp shift itself, valued as a
  scenario.
- **Bumps are the tests' check,** and the answer where a definition is a bump. Every exact sensitivity is checked
  against central bumps. Where a rule defines a number as the change for a given shift, lite values that shift and
  reports that number.
- **Second order** (gamma, cross-gamma): central differences of the exact first-order sensitivities under bump
  scenarios, or closed forms for vanillas (phase 3).
- **Scenario risk** (stresses, historical VaR and expected shortfall, FRTB's curvature): full revaluation under a
  scenario set, factored by date tuples for linear books. P&L explain sets sensitivities times market moves against full
  revaluation; that is `projects/pnl-attribution`'s domain.
- **Monte Carlo risk** (phase 6): pathwise derivatives where payoffs are smooth. Where payoffs jump (digitals,
  barriers), the exact pathwise derivative is zero almost everywhere, so lite uses a bump with the same random numbers,
  or smoothing.
- **Does exactness matter?**
  - **Accuracy, for linear products: barely.** A one-sided 1bp bump on a 10-year cashflow differs from the derivative
    by about 0.05%: half the cashflow's maturity times the bump, ½ × 10 × 0.0001. In the prototype, the exact deltas
    matched central bumps to 8e-10 of the largest delta.
  - **Speed: a lot.** Bumping costs one revaluation per knot, two for a central bump: 300 or 600 for ten curves of 30
    knots. The chain measured at about one and a half (below).
  - **Options and exotics: more.** Bumped Monte Carlo prices are noisy, and payoffs that jump have no useful exact
    derivative.
  - **"With respect to what" matters most:** knots, quotes, or a regulator's tenors.

### Scenarios: one model, shared with risk-core

- **A scenario is a set of shocks, and nothing else;** a scenario set is the scenarios valued together. What they are
  applied to is a *valuation*: a market and a time.
  - A bump, a stress, a regulator's shift or a historical day's moves (for VaR) is a set of shocks, as version 1's
    shocks are. One serves every valuation.
  - A market given whole, as #108's "each bump a market" does, is a valuation of its own. The difference between two
    markets is the difference between two valuations.
- **Risk factors are the stable names of what moves:**
  - rates: a curve's pillar;
  - FX: a currency pair;
  - volatility: a surface's point;
  - credit: a credit curve's pillar.
- **risk-core already has the right tables:**
  - `RSK_RISK_FACTOR` is the registry of factors;
  - `RSK_SCENARIO_SHOCK` (scenario, factor → shock type, value, unit) is a shock, once it says which pillar it moves
    (below).
- **What risk-core gains:**
  - `RSK_VALUATION`, which is #108's `PR_SCENARIO` under a truer name: a market and a time. The market says the day;
  - a scenario-set table joins scenarios into sets, each set naming its base scenario;
  - a shock gains the pillar it moves, or `ALL` for every pillar its curve has that day. Risk-core already treats a
    rates factor as a whole curve, with its points and its sensitivities by tenor (`TENOR_CODE`); a shock to one
    pillar is what it cannot yet say. The factor's `CURVE_NAME` is the curve's `CURVE_ID`.
- **Pricing keeps no scenario tables of its own.** It reads risk-core's.

### Results

- **The library returns relations and stores nothing.** Each function takes relations and returns one, so a caller can
  narrow the book or the scenarios before asking. The results and their grains:
  - **values:** (valuation, model, scenario, trade, payout, currency) → value;
  - **sensitivities:** (valuation, model, scenario, trade, risk factor, pillar, currency) → delta; later vega and gamma.
    A book's are its trades' summed;
  - **scenario values:** (valuation, model, scenario set, scenario, book, currency) → value, base value and P&L.
- **No table keeps them yet.** Risk-core's `RSK_SENSITIVITY` and `RSK_STRESS_RESULT` and product-pricing's
  `PPR_PRODUCT_PRICE` cannot hold one trade's value under one model and one scenario. A table that can comes when
  someone stores a run, by a load (data enters a database through a load: `docs/DATA_IN_THE_PLAN_2026_11_09.md`).
- **Numbers are floating point from end to end,** as #108's are. The risk-core columns pricing reads or writes that
  are decimals today (`NUMERIC(24,8)`) become floats when that project is aligned.

### The data model, project by project

| Project | Holds | Prefix | Reads | In phase 1 |
|---|---|---|---|---|
| `core-calendar` | calendars and holidays | `CC_` | none | read as it is |
| `core-fx` | currency pairs, FX rates and forward points | `CFX_` | none | read from phase 2 |
| `core-book` | books, desks, business units | `CB_` | none | extended: the legal entity each book belongs to |
| `market-data` (new) | rate indices and their conventions, fixings, markets and their days, curve models (definitions and bindings), knots; later quotes, surfaces, credit and inflation curves | `MD_` | core-calendar, core-fx | new: #108's curve, binding and knot tables move here, renamed |
| `risk-core` | risk factors, valuations, scenarios, shocks, scenario sets; sensitivities, stress results, VaR, expected shortfall | `RSK_` | core-instrument, core-price, market-data | extended: valuations, scenario sets, shocks by pillar |
| `trade-capture` | trades | `TC_` | as now | extended: each trade's history, its own payments and CSA, and the CSA each pair of entities trades under |
| `pricing` (#108) | contracts' terms as payouts, booked cashflows, the business-day table, the library's functions | `PR_` | core-calendar, market-data, risk-core, trade-capture | #108's, reshaped |
| `product-pricing` | model inventory and assignment, prices, greeks, reserves | `PPR_` | product-core, valuation-core; market-data from phase 2 | its curve and surface tables become views over market-data's, or go (phase 2) |

- **No cycles.** market-data reads only layer-0 projects. risk-core reads market-data, pricing reads risk-core, and
  nothing reads pricing.
- **These are example projects** (`projects/`), written to exercise lite's compiler, not by a pricing expert. So the
  data-model PR gives each table it touches a pricing expert's pass.
  - Other projects read some of them: margin-calc reads risk-core, and product-catalogue reads product-pricing.
  - Those keep compiling, and any test whose answer moves goes to the user (AGENTS.md, step 6).
- **The compiler's stress model stays the compiler's.** It is test input for the compiler, and its answers are pinned.
  Building pricing on it would tie every pricing change to compiler tests.
  - Eleven projects are linked into it, `core-calendar` and `core-fx` among them, so a change to one of those can move
    the stress model's tests.
  - That is why the business-day table (`PR_CALENDAR_DAY`, built once from `CC_HOLIDAY`) is pricing's, not
    core-calendar's.

### The phases

Each phase adds one kind of capability to the last, has its own design page signed off before its work, and is proved
against frozen answers and measured on a fixed book.

| Phase | Products | What it adds | Risk it adds | Oracle |
|---|---|---|---|---|
| 1. Linear rates (version 1) | fixed against term-rate and overnight swaps, basis swaps, FRAs, deposits, booked cashflows | rate and amount payouts, conventions as data, curve models, knots given, fixings, scenario sets | exact knot deltas, by trade; scenario values | QuantLib |
| 2. Curves, FX and bonds | curves built from deposits, FRAs, futures, OIS and swap rates and basis swaps, those that read each other solved together; FX forwards and swaps; cross-currency swaps; fixed-rate bonds; amortising notionals | calibration (tier C), quotes, FX spots and points, discounting in the CSA's currency, cross-currency basis | quote (par) deltas, FX delta; historical VaR and expected shortfall; P&L explain | QuantLib |
| 3. Vanilla options and equity | caps and floors, European swaptions, FX options; equity forwards, equity swaps and equity options | closed forms (tier B), `erf`, volatility surfaces and cubes, SABR; equity spots, dividends and repo | vega, gamma, vanna, volga; equity delta | QuantLib |
| 4. Credit and inflation | credit default swaps (ISDA's standard model: hazard rates from spreads, accrual on default, standard coupons and upfront), CDS indices, risky bonds; zero-coupon and year-on-year inflation swaps, inflation-linked bonds | credit curves, CPI fixings and curves, seasonality | credit spread delta (CS01), inflation delta | QuantLib |
| 5. Early exercise | Bermudan swaptions (a Hull–White tree, its volatility calibrated to the co-terminal swaptions), callable and putable bonds, American equity and FX options | trees (tier C) | the tree's sensitivities, checked by bumps | QuantLib |
| 6. Simulation and bespoke | barriers, Asians, autocallables, TARFs, range accruals, scripted payouts; then XVA (CVA, DVA, FVA) over netting sets with collateral | Monte Carlo (tier D), scripted payouts, netting sets | pathwise or bumped; exposure profiles | QuantLib's Monte Carlo engines; ORE for XVA |

- **Throughout, once their inputs exist:**
  - FRTB's standardised sensitivities;
  - ISDA SIMM, the industry's initial-margin model, which is computed from sensitivities;
  - limits (risk-core) and P&L attribution.
- **The order** puts the most common business first: derivatives books are mostly linear rates and FX. Each phase also
  needs only what the earlier ones built. The order can change for a user's book, for example credit before options.

### Is it tractable, for every product at scale?

**Measured.** These are times for hand-written SQL on DuckDB 2.0.1, best of 3, on 4 cores (the record's `scripts/`).
Lite's own planned SQL measured within about 13% of the hand-written SQL on DuckDB 1.5.6, and faster for schedules
(version 1's design).

| Work | Time |
|---|---|
| Value 100,000 swaps (6.5 million cashflows) | 86.8 ms |
| Their curve deltas, for the book | 135.9 ms |
| 61 revaluations of the book, by date tuples | 168.1 ms |
| Bootstrap 1,000 curves (recursion) | 21.6 ms |
| Bootstrap 100,000 curves | 929.1 ms |
| A 1,000-step tree, 1 trade | 117.7 ms |
| 1,000-step trees, 100 trades | 4,464.4 ms |

**By tier:**
- **Tiers A and B** grow with rows, and rows are what this database is best at. A library that prices trade by trade
  revalues the book once per scenario; here a scenario set is one query.
- **Tier C** is cheap for calibration and moderate for trees: about 45 ms a trade at 1,000 steps, so a few thousand
  Bermudans take minutes. Production trees often use fewer steps.
- **Tier D** is not measured. Phase 6's design measures it before anything is promised.

**The limits, said plainly:**
- **Bank-wide XVA:** every netting set simulated along thousands of paths and many dates. Banks run it on compute grids
  for hours, and it may not fit one database. Phase 6 measures it.
- **Calibrating heavy models** (Heston, a full LIBOR-market model): an optimiser's loop over many parameters. It could
  be a recursion with a fixed number of rounds and a convergence check that raises, but that is untried.
- **Recursion differs by database.** BigQuery refuses a recursion inside a derived table, and ClickHouse needs its depth
  set (the record). Phases 2 and 5 record each database's limits.

**"All products", literally:**
- No system prices everything. Banks price the oddest tail with a payoff language and simulation, or take a broker's
  price and hold a reserve against it. Product-pricing models that second route already (`PprBrokerMarkedProduct`,
  `PprModelReserve`).
- Scripted payouts in Pure (phase 6) reach further into that tail than a product-by-product library could, because
  lite already compiles Pure to SQL.

### The six questions: our proposals for dunstanm

1. **Products: all, in phases** (above). Version 1 covers:
   - fixed against term-rate and overnight swaps, and basis swaps, as #108 plans;
   - FRAs, since an FRA is one term-rate coupon settled at its start, and costs almost nothing more;
   - deposits;
   - booked cashflows.
2. **Conventions: all the standard ones, as data, from closed lists** (above). Each payout states its own, and each rate
   index carries its own. The overnight variants (lookback, observation shift, lockout, and a payment delay as the
   schedule's lag) are on the list from the start.
   - With a lookback and no shift, with a lockout, or where a period starts or ends on a day its index does not fix,
     version 1's telescoping no longer holds. Such coupons are compounded from daily forwards: more rows, the same SQL
     shape.
3. **Interpolation and the last knot: chosen per curve.**
   - Interpolation: #108's three methods.
   - After the last knot: a flat zero rate (#108's) or a flat forward rate, the instantaneous forward at the last knot
     held constant (QuantLib's, for every interpolation).
   - Before the first knot: a flat zero rate, as #108 has it. QuantLib's curves begin at the valuation date.
   - Each curve says which; one that does not is refused.
4. **The curve's input: either form, stated by the curve.**
   - A curve's knots hold zero rates or discount factors. Zero rates are continuously compounded on ACT/365F time, which
     is #108's integrated rate.
   - Either form is converted once, on the way in.
   - Each knot has a stable name (its pillar) and a date.
   - From phase 2, quotes are the input and knots are the calibration's output.
5. **Fixings: with the time they reached us.**
   - Keyed by (index, fixing date, that time), holding the rate.
   - The valuation time decides what is known, and a correction is a later row.
   - A fixing that should be known and is not is refused (`MISSING_FIXING`).
6. **Scenarios: both forms.** A valuation names its market and time. A scenario's shocks move risk factors, and sets
   group scenarios. A market given whole is a valuation of its own.

### Decisions for dunstanm and the user

1. **The project boundaries above:**
   - a new `market-data` project, taking #108's curve, binding and knot tables (renamed from `PR_` to `MD_`);
   - risk-core holding the scenarios, and reading market-data.
2. **The trade's own columns:** settled by the data-model page. A swap trade is a quantity of 1 in its own instrument.
3. **Names:** the payout kinds, the tables, and the library's functions.
4. **The phases' order,** if a user's book needs another.

## What it will not do

- **Add a Python pricing library, a second evaluator, pricing natives, or numbers computed in Java.** A Python user runs
  the library's queries through lite like any other query.
- **Run QuantLib or ORE in lite or its tests.** Their answers are frozen files.
- **Import CDM.** Lite borrows its decomposition. Reading CDM-shaped trades (its JSON) would be a door of its own,
  later, if a user wants it.
- **Change the compiler's stress model.** It remains the compiler's test input.
- **Price live.** Keeping the static half between queries is Deephaven's phase 5.
- **Fix each phase's tables, columns and formulas.** Those belong to each phase's own design; this page fixes the shape
  they fit.

## The proof

For each phase:
- **QuantLib's answers, frozen.** QuantLib is pinned, and the script that makes the answers is kept beside them. ORE is
  used for XVA and SIMM. Each phase states its tolerance; version 1's PVs must agree within 1e-10 of the notional.
- **Exact sensitivities against central bumps,** for every factor.
- **Identities:**
  - a par instrument reprices to zero;
  - a calibrated curve reprices its own quotes, and so do curves solved together: dunstanm's two QuantLib cases (3M and
    6M EURIBOR; a euro curve collateralised in dollars) are among the tests;
  - put–call parity holds;
  - a knot's discount factor is exp(−z·t);
  - per-trade results sum to the book's;
  - the factored book matches the unfactored one.
- **Refusals:** each has a case of its own.
- **Speed:** each phase measures a fixed book on DuckDB, and SQL size pins only go down.
- **Where it runs:**
  - DuckDB, H2 and SQLite on every PR, as #108's integration test does;
  - Postgres in its lane;
  - Snowflake by `run-cloud` before a phase's last PR.

  Phases with recursion or simulation record each database's limits.

## Tier and landing

- **Tier 2:** a design (`docs/designs/`).
- **This page and version 1's revised design** land in #404 on the user's word, after a quick audit (the user: "we don't
  need a crazy audit of the design").
- **Then spikes:** the riskiest parts, built in lite for real, end to end, against QuantLib's answers, and measured,
  before the data model is fixed. Each answers one question, and its answer is recorded.
- **Then the data model.** #436 put the first tables on `main`:
  - the `market-data` project, with #108's tables moved and keeping dunstanm's authorship;
  - risk-core's, core-book's and trade-capture's extensions;
  - pricing's payout tables.

  A second PR changes them as the data-model page says. Neither values anything, and their projects compile alone and
  together.
- **Then version 1's three PRs, then a design for each later phase.**
