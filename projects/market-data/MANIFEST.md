# market-data

Layer 1. Depends on **core-calendar**. Package root `market_data::`, prefixes `MD_` / `Md_` / `md`. Rate indices and
their fixings, and the curves a model builds from a market. The designs are
`docs/designs/2026-12-22-pricing-data-model.md` and `docs/designs/2026-12-21-pricing-and-risk-architecture.md`; the
curve, binding and knot tables are dunstanm's, from #108.

| element | kind | note |
| --- | --- | --- |
| market_data::MdRateIndex | class | an index's conventions; `fixings`, `fixingCalendar` |
| market_data::MdMarket | class | a market and its day, which its curves are measured from; `knots` |
| market_data::MdFixing | class | key (index, fixing date, the time it reached us) |
| market_data::MdCurve | class | a curve in one model: what its knots hold, its interpolation, what follows its last knot; `knots` |
| market_data::MdCurveKnot | class | key (model, market, curve, layer, pillar); `curve`, `market` |
| market_data::MdDiscountBinding | class | (model, currency, CSA) to the discount curve; `discountCurve` |
| market_data::MdIndexBinding | class | (model, CSA, rate index) to the projection curve; `projCurve`, `index` |
| market_data::MdRateIndexKind | enum | TERM, OVERNIGHT |
| market_data::MdPeriodUnit | enum | WEEK, MONTH |
| market_data::MdDayCount | enum | ACT_360, ACT_365F, THIRTY_360, THIRTY_E_360, THIRTY_E_360_ISDA, ACT_ACT_ISDA |
| market_data::MdBusinessDayConvention | enum | FOLLOWING, MODIFIED_FOLLOWING, PRECEDING, MODIFIED_PRECEDING, UNADJUSTED |
| market_data::MdKnotValueKind | enum | ZERO_RATE, DISCOUNT_FACTOR |
| market_data::MdInterpMethod | enum | LOG_LINEAR_DF, LINEAR_ZERO, LINEAR_DF |
| market_data::MdExtrapMethod | enum | FLAT_ZERO, FLAT_FORWARD |
| market_data::Store | store | MD_RATE_INDEX, MD_MARKET, MD_FIXING, MD_CURVE, MD_CURVE_KNOT, MD_DISCOUNT_BINDING, MD_INDEX_BINDING; includes core_calendar::Store |
| market_data::Mapping | mapping | sets `mdRateIndex`, `mdMarket`, `mdFixing`, `mdCurve`, `mdCurveKnot`, `mdDiscountBinding`, `mdIndexBinding`; includes core_calendar::Mapping |

Joins: `Md_FixingIndex`, `Md_KnotMarket`, `Md_KnotCurve`, `Md_DiscountCurve`, `Md_ProjectionCurve`, `Md_BindingIndex`,
`Md_IndexCalendar`.

## Conventions

- **Each enumeration's value is stored as its own name** (`'ACT_360'`).
- **Rate indices** are named `<CCY>-<BENCHMARK>` (`USD-SOFR`, `EUR-EURIBOR-3M`).
- **Curves:** `<CCY>_OIS` discounts under own-currency collateral, `<CCY>_DISC_<CSA>` under another's, and
  `<CCY>_<TENOR>` projects.
- **`CSA`** names a set of collateral terms, not an agreement. Each clearing house has its own.
- **A zero rate** is continuously compounded, on ACT/365F time from the market's day.
- **`PILLAR`** is the knot's stable name (`5Y`); `KNOT_DATE` is where it falls in this market. **`LAYER_ID`** is
  `BASE`: other layers are reserved.
- **An overnight index** has no tenor: both its tenor columns are null.
- **A joint fixing calendar** (pricing's `PR_JOINT_CALENDAR`) has no `fixingCalendar`, since core-calendar holds single
  ones.
