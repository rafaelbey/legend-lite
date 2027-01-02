// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The passes, the shared walk and the typing rules held to their Java classes' own logic, one hand-built tree at a
//! time: each pass's rewrite, the identity Java's `==` keeps (a parent rebuilt only when a child changed), and the
//! facts Java's constructors compute. The golden dump holds the passes over real statements
//! (`tests/dialect_differential.rs`); `CarrierStrategies` and `StableScanOrder` pin theirs in their own modules.

use crate::build::{self, call, cast, int_lit, string_lit};
use crate::passes::{
    CheckedDefectsToLists, ConstantKeysAsExpressions, FoldToListReduce, OuterJoinSubqueryFilters, QuantileOrder,
    StoredReads, SubstringClamp, UnqualifyPivotArgs, VariantEgress,
};
use crate::rewriter::{Identity, Rw, SqlRewriter, rewrite, rewrite_expr};
use crate::typing::{self, scalar};
use crate::{DuckDb, Refusal, SqlDialect};
use lite_sql::{
    AggFn, BigDecimal, Column, ColumnKind, ColumnType, Hoist, JoinKind, NameQuoting, Origin, OutputCol, PivotUsing,
    Projection, Reason, Scalar, SortKey, SqlAgg, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource, SqlType, TypeFact,
};

// ---- builders

fn t(s: Scalar) -> SqlType {
    SqlType::Scalar(s)
}

fn fact(s: Scalar, nullable: bool) -> TypeFact {
    TypeFact::Typed { r#type: t(s), nullable }
}

fn column(table: Option<&str>, name: &str, s: Scalar, nullable: bool) -> Column {
    Column {
        table: table.map(str::to_owned),
        name: name.to_owned(),
        r#type: fact(s, nullable),
        origin: Some(Origin::Physical),
    }
}

fn col(table: &str, name: &str, s: Scalar) -> SqlExpr {
    SqlExpr::Column(column(Some(table), name, s, true))
}

fn out(name: &str, s: Scalar, origin: Origin) -> OutputCol {
    OutputCol {
        name: name.to_owned(),
        r#type: t(s),
        nullable: true,
        origin,
    }
}

fn table(name: &str, alias: &str, outputs: Vec<OutputCol>, stored: Vec<(&str, ColumnType)>) -> SqlSource {
    SqlSource::Table {
        name: name.to_owned(),
        alias: alias.to_owned(),
        outputs,
        call: false,
        stored_types: stored.into_iter().map(|(n, ct)| (n.to_owned(), ct)).collect(),
        quoting: NameQuoting::default(),
    }
}

fn proj(e: SqlExpr, alias: &str, s: Scalar) -> Projection {
    build::projection(e, Some(alias.to_owned()), Some(build::output_col(alias, t(s), true))).unwrap()
}

fn bare(e: SqlExpr) -> Projection {
    Projection {
        expr: e,
        alias: None,
        out: None,
    }
}

fn sel(projections: Vec<Projection>, from: SqlSource) -> SqlSelect {
    build::select_of(projections, from, Vec::new()).unwrap()
}

fn q(s: SqlSelect) -> SqlQuery {
    build::query(s)
}

fn select_of(q: &SqlQuery) -> &SqlSelect {
    match q {
        SqlQuery::Select(s) => s,
        other => panic!("not a select: {other:?}"),
    }
}

fn fn_of(e: &SqlExpr) -> SqlFn {
    match e {
        SqlExpr::Call { r#fn, .. } => *r#fn,
        other => panic!("not a call: {other:?}"),
    }
}

fn args_of(e: &SqlExpr) -> &[SqlExpr] {
    match e {
        SqlExpr::Call { args, .. } => args,
        other => panic!("not a call: {other:?}"),
    }
}

/// `e` through `pass`'s expression walk.
fn walk<R: SqlRewriter>(pass: &mut R, e: SqlExpr) -> Rw<SqlExpr> {
    rewrite_expr(pass, e).unwrap()
}

fn other() -> ColumnType {
    ColumnType::Plain {
        kind: ColumnKind::Other,
    }
}

// ==================================================================
// the walk: Java's identity and its constructors' facts
// ==================================================================

#[test]
fn an_untouched_tree_is_handed_back_as_it_came() {
    let s = sel(
        vec![proj(
            call(SqlFn::Upper, vec![col("t0", "NAME", Scalar::Varchar)]),
            "n",
            Scalar::Varchar,
        )],
        table(
            "T",
            "t0",
            vec![out("NAME", Scalar::Varchar, Origin::Physical)],
            Vec::new(),
        ),
    );
    let before = q(s);
    let after = rewrite(&mut Identity, before.clone()).unwrap();
    assert!(!after.is_new());
    assert_eq!(after.into_inner(), before);
}

#[test]
fn a_parent_is_rebuilt_only_where_a_child_changed_and_its_fact_recomputed() {
    // two stale facts Java's constructors would never store: the walk recomputes the changed branch's parent alone
    let stale = |f: SqlFn, args: Vec<SqlExpr>| SqlExpr::Call {
        r#fn: f,
        args: args.into(),
        r#type: TypeFact::Unknown,
    };
    let clamped = stale(SqlFn::Substring, vec![string_lit("abc"), int_lit(0), int_lit(2)]);
    let kept = stale(SqlFn::Substring, vec![string_lit("abc"), int_lit(1), int_lit(2)]);
    let e = stale(SqlFn::Concat, vec![clamped, stale(SqlFn::Upper, vec![kept])]);
    let r = walk(&mut SubstringClamp, e);
    assert!(r.is_new());
    let e = r.into_inner();
    // CONCAT rebuilt (VARCHAR, never NULL: concat skips NULL arguments)
    assert_eq!(e.r#type(), &fact(Scalar::Varchar, false));
    let a = args_of(&e);
    assert_eq!(args_of(&a[0])[1], int_lit(1));
    assert_eq!(a[0].r#type(), &fact(Scalar::Varchar, false));
    // the UPPER branch was not touched: its stale fact is as it came (Java hands the very node back)
    assert_eq!(a[1].r#type(), &TypeFact::Unknown);
}

#[test]
fn a_rebuilt_lambda_loses_its_fact_and_an_array_literal_its_given_one() {
    let lam = SqlExpr::Lambda(lite_sql::Lambda {
        params: vec!["x".to_owned()],
        body: Box::new(call(SqlFn::Substring, vec![build::derived(None, "x"), int_lit(-1)])),
        r#type: fact(Scalar::Varchar, true),
    });
    let given = TypeFact::Typed {
        r#type: SqlType::Array {
            element: std::sync::Arc::new(t(Scalar::Varchar)),
        },
        nullable: false,
    };
    let arr = SqlExpr::ArrayLit {
        elements: vec![lam],
        r#type: given,
    };
    let e = walk(&mut SubstringClamp, arr).into_inner();
    let SqlExpr::ArrayLit { elements, r#type } = &e else {
        panic!("{e:?}")
    };
    // Java's `new ArrayLit(es)`: the one-argument constructor, the given type gone (a lambda proves none)
    assert_eq!(r#type, &TypeFact::Unknown);
    // Java's `new Lambda(params, body)`: the two-argument constructor, the fact UNKNOWN
    assert_eq!(elements[0].r#type(), &TypeFact::Unknown);
}

#[test]
fn a_rebuilt_select_reconciles_its_outputs_and_a_rebuilt_join_its_columns() {
    let left = table("A", "a", vec![out("X", Scalar::Bigint, Origin::Physical)], Vec::new());
    let right = table(
        "B",
        "b",
        vec![OutputCol {
            nullable: false,
            ..out("Y", Scalar::Varchar, Origin::Physical)
        }],
        Vec::new(),
    );
    let on = call(
        SqlFn::Equal,
        vec![
            col("a", "X", Scalar::Bigint),
            call(SqlFn::Substring, vec![col("b", "Y", Scalar::Varchar), int_lit(0)]),
        ],
    );
    let from = build::join(left, right, JoinKind::Left, Some(on)).unwrap();
    // the LEFT join pads its right side: Y weakens to nullable
    assert!(typing::source_outputs(&from)[1].nullable);
    let mut s = sel(vec![proj(build::row_order(None), "r", Scalar::Varchar)], from);
    // the declared label lies (VARCHAR for a BIGINT row order): Java's constructor adopts the wire
    assert_eq!(s.outputs[0].r#type, t(Scalar::Bigint));
    assert!(!s.outputs[0].nullable);
    s.outputs.clear();
    let r = rewrite(&mut SubstringClamp, q(s)).unwrap();
    assert!(r.is_new());
    let s = select_of(r.get());
    // the select was rebuilt (its join's ON changed): its outputs recomputed from the projections
    assert_eq!(s.outputs.len(), 1);
    let SqlSource::Join { outputs, .. } = &s.from else {
        panic!()
    };
    assert_eq!(outputs.len(), 2);
    assert!(outputs[1].nullable);
}

// ==================================================================
// the typing rules, from SqlTyping's own receipts
// ==================================================================

fn dec(text: &str) -> TypeFact {
    typing::decimal_lit_type(&BigDecimal::parse(text).unwrap())
}

fn decimal(p: i32, s: i32) -> TypeFact {
    typing::typed(SqlType::Decimal { precision: p, scale: s })
}

#[test]
fn a_decimal_literal_is_typed_as_its_emission() {
    // "0.99 -> DECIMAL(3,2), 0.5 -> DECIMAL(2,1), 12.345 -> DECIMAL(5,3)"
    assert_eq!(dec("0.99"), decimal(3, 2));
    assert_eq!(dec("0.5"), decimal(2, 1));
    assert_eq!(dec("12.345"), decimal(5, 3));
    // "17774 -> Decimal(p,0)", "1E+3 renders 1000", a value past long HUGEINT, past 128 bits DOUBLE
    assert_eq!(dec("17774"), decimal(5, 0));
    assert_eq!(dec("1E+3"), decimal(4, 0));
    assert_eq!(dec("9999999999999999999"), scalar(Scalar::Hugeint));
    assert_eq!(dec("-9223372036854775808"), decimal(19, 0));
    assert_eq!(dec("9223372036854775808"), scalar(Scalar::Hugeint));
    assert_eq!(dec("1000000000000000000000000000000000000000"), scalar(Scalar::Double));
    // 39 rendered digits with a fraction read DOUBLE
    assert_eq!(dec("1.00000000000000000000000000000000000000"), scalar(Scalar::Double));
    // a Float literal is typed by BigDecimal.valueOf: Double.toString's text
    assert_eq!(typing::float_lit_type("19.75"), decimal(4, 2));
    assert_eq!(build::float_lit(1e-17).r#type(), &decimal(19, 18));
}

#[test]
fn a_truncation_to_a_day_grained_part_is_a_date() {
    // main's SqlTyping at 8d6bc27c5 (merged 2026-11-30): the year, the quarter, the month and the week are a DAY; every
    // other part keeps the TIMESTAMP; an empty call has no fact, a bottom operand is bottom
    let ts = SqlExpr::Column(column(Some("t0"), "TS", Scalar::Timestamp, false));
    let part = |p: lite_sql::DatePart| SqlExpr::DatePartLit {
        part: p,
        r#type: TypeFact::Unknown,
    };
    let trunc = |p| typing::call_type(SqlFn::DateTrunc, &[part(p), ts.clone()]);
    use lite_sql::DatePart as P;
    for p in [P::Year, P::Quarter, P::Month, P::Week] {
        assert_eq!(trunc(p), fact(Scalar::Date, false), "{p}");
    }
    for p in [P::Day, P::Hour, P::Minute, P::Second] {
        assert_eq!(trunc(p), fact(Scalar::Timestamp, false), "{p}");
    }
    assert_eq!(typing::call_type(SqlFn::DateTrunc, &[]), TypeFact::Unknown);
    assert_eq!(
        typing::call_type(SqlFn::DateTrunc, &[part(P::Year), build::null_lit()]),
        TypeFact::Bottom
    );
}

#[test]
fn a_nullif_is_its_first_operands_type_and_may_be_null() {
    // main's #250 (SqlTyping at 5947f98e7b, merged 2026-12-16): NULLIF(x, y) is x's type, NULL where x equals y -- so
    // nullable though neither operand is; an empty call has no fact, a bottom first operand is bottom
    let x = SqlExpr::Column(column(Some("t0"), "X", Scalar::Bigint, false));
    let s = SqlExpr::Column(column(Some("t0"), "S", Scalar::Varchar, false));
    assert_eq!(
        typing::call_type(SqlFn::Nullif, &[x.clone(), int_lit(0)]),
        fact(Scalar::Bigint, true)
    );
    assert_eq!(
        typing::call_type(SqlFn::Nullif, &[s, string_lit("")]),
        fact(Scalar::Varchar, true)
    );
    assert_eq!(typing::call_type(SqlFn::Nullif, &[]), TypeFact::Unknown);
    assert_eq!(
        typing::call_type(SqlFn::Nullif, &[build::null_lit(), int_lit(0)]),
        TypeFact::Bottom
    );
    // NullGuards' divisor: x / NULLIF(x, 0) may be NULL
    let q = call(SqlFn::Divide, vec![x.clone(), call(SqlFn::Nullif, vec![x, int_lit(0)])]);
    assert!(matches!(q.r#type(), TypeFact::Typed { nullable: true, .. }), "{q:?}");
}

#[test]
fn arithmetic_promotes_as_probed() {
    let lit = |p: i32, s: i32| SqlExpr::DecimalLit {
        value: BigDecimal::parse("1").unwrap(),
        r#type: decimal(p, s),
    };
    // "(18,0)+(18,0) -> (18,0)": the carry never crosses the int64 class
    assert_eq!(
        call(SqlFn::Plus, vec![lit(18, 0), lit(18, 0)]).r#type(),
        &decimal(18, 0)
    );
    assert_eq!(call(SqlFn::Plus, vec![lit(5, 2), lit(3, 1)]).r#type(), &decimal(6, 2));
    assert_eq!(call(SqlFn::Times, vec![lit(5, 2), lit(3, 1)]).r#type(), &decimal(8, 3));
    // "DEC(3,1)%INT -> DEC(11,1)"
    let int = SqlExpr::Column(column(None, "i", Scalar::Integer, false));
    assert_eq!(
        call(SqlFn::Rem, vec![lit(3, 1), int.clone()]).r#type(),
        &TypeFact::Typed {
            r#type: SqlType::Decimal {
                precision: 11,
                scale: 1
            },
            nullable: true
        }
    );
    // any DOUBLE wins; all-integer the widest; a DATE plus an integer is a DATE
    let dbl = SqlExpr::Column(column(None, "d", Scalar::Double, false));
    assert_eq!(
        call(SqlFn::Plus, vec![int.clone(), dbl]).r#type(),
        &fact(Scalar::Double, false)
    );
    assert_eq!(
        call(SqlFn::Plus, vec![int.clone(), int_lit(1)]).r#type(),
        &fact(Scalar::Bigint, false)
    );
    let date = SqlExpr::Column(column(None, "dt", Scalar::Date, false));
    assert_eq!(call(SqlFn::Plus, vec![date, int]).r#type(), &fact(Scalar::Date, false));
    // NULL propagates
    assert_eq!(
        call(SqlFn::Minus, vec![int_lit(1), build::null_lit()]).r#type(),
        &TypeFact::Bottom
    );
}

#[test]
fn a_case_a_reducer_and_a_scalar_subquery_type_as_java_does() {
    let w = build::when(build::bool_lit(true), int_lit(1));
    // a missing ELSE is NULL
    assert_eq!(build::case(vec![w.clone()], None).r#type(), &fact(Scalar::Bigint, true));
    assert_eq!(
        build::case(vec![w.clone()], Some(int_lit(2))).r#type(),
        &fact(Scalar::Bigint, false)
    );
    // integer and decimal branches unite without a carry digit: [Dec(2,1), BIGINT] -> Dec(20,1)
    let d = SqlExpr::DecimalLit {
        value: BigDecimal::parse("1.5").unwrap(),
        r#type: decimal(2, 1),
    };
    assert_eq!(build::case(vec![w], Some(d)).r#type(), &decimal(20, 1));
    // SUM widens an integer to HUGEINT, nullable at the node; COUNT is never NULL
    let x = SqlExpr::Column(column(None, "x", Scalar::Integer, false));
    assert_eq!(
        build::reducer(AggFn::Sum, vec![x.clone()], false, Vec::new()).r#type,
        fact(Scalar::Hugeint, true)
    );
    assert_eq!(
        build::reducer(AggFn::Count, vec![x.clone()], false, Vec::new()).r#type,
        fact(Scalar::Bigint, false)
    );
    // an ungrouped aggregate select is one row: its subquery's slot is the reducer's own
    let agg = SqlExpr::Reducer(build::reducer(AggFn::Count, vec![x], false, Vec::new()));
    let inner = sel(vec![proj(agg, "c", Scalar::Bigint)], SqlSource::Dual);
    assert_eq!(
        build::scalar_subquery(q(inner.clone())).r#type(),
        &fact(Scalar::Bigint, false)
    );
    // a LIMIT 0 can drop the row: nullable
    let capped = build::with_limit(inner, Some(0)).unwrap();
    assert_eq!(build::scalar_subquery(q(capped)).r#type(), &fact(Scalar::Bigint, true));
}

#[test]
fn a_star_framed_join_under_a_strict_where_restores_its_pads() {
    let left = table(
        "A",
        "a",
        vec![OutputCol {
            nullable: false,
            ..out("X", Scalar::Bigint, Origin::Physical)
        }],
        Vec::new(),
    );
    let right = table(
        "B",
        "b",
        vec![OutputCol {
            nullable: false,
            ..out("Y", Scalar::Bigint, Origin::Physical)
        }],
        Vec::new(),
    );
    let on = call(
        SqlFn::Equal,
        vec![col("a", "X", Scalar::Bigint), col("b", "Y", Scalar::Bigint)],
    );
    let from = build::join(left, right, JoinKind::Left, Some(on)).unwrap();
    let outputs = typing::source_outputs(&from).to_vec();
    assert!(outputs[1].nullable);
    let strict = call(SqlFn::Greater, vec![col("b", "Y", Scalar::Bigint), int_lit(0)]);
    let s = build::select(SqlSelect {
        r#where: Some(strict),
        outputs,
        ..build::star_of(from.clone()).unwrap()
    });
    assert!(!s.unwrap().outputs[1].nullable);
    // an IS NULL test tolerates the pad: no restoration
    let tolerant = call(SqlFn::IsNull, vec![col("b", "Y", Scalar::Bigint)]);
    let outputs = typing::source_outputs(&from).to_vec();
    let s = build::select(SqlSelect {
        r#where: Some(tolerant),
        outputs,
        ..build::star_of(from).unwrap()
    });
    assert!(s.unwrap().outputs[1].nullable);
}

#[test]
fn a_java_hash_map_iterates_by_bucket() {
    // "Aa" and "BB" share String.hashCode 2112 (bucket 0): their insertion order holds; "c" (99) is bucket 3
    assert_eq!(crate::java::string_hash("Aa"), 2112);
    assert_eq!(crate::java::hash_map_order(&["c", "BB", "Aa"]), ["BB", "Aa", "c"]);
    assert_eq!(crate::java::hash_map_order(&["b", "a"]), ["a", "b"]);
    // thirteen keys pass 16 * 0.75: the table doubles to 32 and "q" (113 & 31 = 17) follows "a" (97 & 31 = 1)
    let keys = ["q", "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l"];
    let order = crate::java::hash_map_order(&keys);
    assert_eq!(order[0], "a");
    assert_eq!(order[12], "q");
}

// ==================================================================
// the Float expansions
// ==================================================================

// (a_float_canon_is_expanded_in_place_or_bound_once_per_equal_call: FLOAT_CANON and its expansion gone on main,
// `8a718b128`, merged 2026-11-30)

// (a_float_print_binds_a_double_and_reads_any_other_value_in_place: FLOAT_SHORTEST_TEXT and its expansion gone on main,
// `3a77e88968`, merged 2026-12-02)

// ==================================================================
// SubstringClamp
// ==================================================================

#[test]
fn a_substring_start_is_clamped_to_one() {
    let x = col("t0", "CODE", Scalar::Varchar);
    let sub = |start: SqlExpr| call(SqlFn::Substring, vec![x.clone(), start, int_lit(2)]);
    // a start of 1 or more is the node itself
    assert!(!walk(&mut SubstringClamp, sub(int_lit(1))).is_new());
    // a literal below 1 is 1
    let r = walk(&mut SubstringClamp, sub(int_lit(0)));
    assert!(r.is_new());
    assert_eq!(r.into_inner(), sub(int_lit(1)));
    // a computed start is greatest(start, 1)
    let computed = call(
        SqlFn::Plus,
        vec![call(SqlFn::Strpos, vec![x.clone(), string_lit("-")]), int_lit(1)],
    );
    let e = walk(&mut SubstringClamp, sub(computed.clone())).into_inner();
    assert_eq!(args_of(&e)[1], call(SqlFn::Greatest, vec![computed, int_lit(1)]));
    // a one-argument call has no start
    assert!(!walk(&mut SubstringClamp, call(SqlFn::Substring, vec![x.clone()])).is_new());
    // end to end: DuckDB's text
    let s = sel(
        vec![proj(sub(int_lit(0)), "c", Scalar::Varchar)],
        table(
            "T",
            "t0",
            vec![out("CODE", Scalar::Varchar, Origin::Physical)],
            Vec::new(),
        ),
    );
    assert!(DuckDb::new().render(q(s)).unwrap().contains("substr(t0.CODE, 1, 2)"));
}

// ==================================================================
// QuantileOrder
// ==================================================================

fn quantile(f: AggFn, v: SqlExpr, p: f64, order: Vec<SortKey>) -> lite_sql::Reducer {
    build::reducer(f, vec![v, build::float_lit(p)], false, order)
}

#[test]
fn a_discrete_percentile_picks_the_ceil_p_n_th_sorted_value() {
    let v = col("t0", "V", Scalar::Bigint);
    let e = walk(
        &mut QuantileOrder,
        SqlExpr::Reducer(quantile(AggFn::QuantileDisc, v.clone(), 0.6, Vec::new())),
    );
    let e = e.into_inner();
    // list_get(list_sort(LIST(v)), greatest(CAST(ceil(CAST(p AS DOUBLE) * COUNT(v)) AS BIGINT), 1))
    assert_eq!(fn_of(&e), SqlFn::ListGet);
    let [sorted, index] = args_of(&e) else { panic!() };
    assert_eq!(fn_of(sorted), SqlFn::ListSort);
    assert!(matches!(&args_of(sorted)[0], SqlExpr::Reducer(r) if r.r#fn == AggFn::List));
    assert_eq!(fn_of(index), SqlFn::Greatest);
    assert_eq!(args_of(index)[1], int_lit(1));
    // descending sorts descending
    let desc = SortKey {
        expr: v.clone(),
        ascending: false,
        null_order: None,
        output_name: None,
    };
    let e = walk(
        &mut QuantileOrder,
        SqlExpr::Reducer(quantile(AggFn::QuantileDisc, v.clone(), 0.6, vec![desc])),
    );
    assert_eq!(fn_of(&args_of(e.get())[0]), SqlFn::ListSortDesc);
    // two order keys are no percentile the pass knows: as it came
    let k = SortKey {
        expr: v.clone(),
        ascending: true,
        null_order: None,
        output_name: None,
    };
    let two = SqlExpr::Reducer(quantile(AggFn::QuantileDisc, v, 0.6, vec![k.clone(), k]));
    assert!(!walk(&mut QuantileOrder, two).is_new());
}

#[test]
fn a_continuous_percentile_is_interpolated_and_a_descending_one_negated() {
    let v = col("t0", "V", Scalar::Double);
    let e = walk(
        &mut QuantileOrder,
        SqlExpr::Reducer(quantile(AggFn::QuantileCont, v.clone(), 0.9, Vec::new())),
    );
    // lo + (idx - floor(idx)) * (hi - lo)
    let e = e.into_inner();
    assert_eq!(fn_of(&e), SqlFn::Plus);
    assert_eq!(fn_of(&args_of(&e)[0]), SqlFn::ListGet);
    assert_eq!(fn_of(&args_of(&e)[1]), SqlFn::Times);
    let desc = SortKey {
        expr: v.clone(),
        ascending: false,
        null_order: None,
        output_name: None,
    };
    let e = walk(
        &mut QuantileOrder,
        SqlExpr::Reducer(quantile(AggFn::QuantileCont, v, 0.9, vec![desc])),
    );
    let e = e.into_inner();
    assert_eq!(fn_of(&e), SqlFn::Negate);
    assert_eq!(fn_of(&args_of(&e)[0]), SqlFn::Plus);
}

#[test]
fn a_windowed_percentile_windows_every_reducer_of_its_encoding() {
    let v = col("t0", "V", Scalar::Bigint);
    let part = vec![col("t0", "G", Scalar::Varchar)];
    let w = build::window_call(
        SqlAgg::Reducer(quantile(AggFn::QuantileDisc, v, 0.5, Vec::new())),
        part.clone(),
        Vec::new(),
        None,
    );
    let e = walk(&mut QuantileOrder, w).into_inner();
    let mut windows = 0;
    let mut bare_reducers = 0;
    fn count(e: &SqlExpr, windows: &mut usize, bare: &mut usize, part: &[SqlExpr]) {
        match e {
            SqlExpr::WindowCall { partition_by, .. } => {
                assert_eq!(partition_by, part);
                *windows += 1;
            }
            SqlExpr::Reducer(_) => *bare += 1,
            _ => typing::children(e).iter().for_each(|c| count(c, windows, bare, part)),
        }
    }
    count(&e, &mut windows, &mut bare_reducers, &part);
    assert_eq!((windows, bare_reducers), (2, 0));
}

// ==================================================================
// UnqualifyPivotArgs
// ==================================================================

#[test]
fn a_pivots_on_and_using_are_unqualified() {
    let src = table("S", "t4", vec![out("k", Scalar::Varchar, Origin::Physical)], Vec::new());
    let sum = build::reducer(AggFn::Sum, vec![col("t4", "qty", Scalar::Bigint)], false, Vec::new());
    let sub = build::scalar_subquery(q(sel(
        vec![proj(col("t9", "z", Scalar::Bigint), "z", Scalar::Bigint)],
        table("Z", "t9", vec![out("z", Scalar::Bigint, Origin::Physical)], Vec::new()),
    )));
    let pivot = SqlSource::Pivot {
        source: Box::new(src),
        on: vec![
            col("t4", "k", Scalar::Varchar),
            call(SqlFn::Coalesce, vec![sub.clone(), int_lit(0)]),
        ],
        r#in: Vec::new(),
        named: Vec::new(),
        usings: vec![PivotUsing {
            agg: sum,
            alias: "s".to_owned(),
            r#type: Some(t(Scalar::Hugeint)),
        }],
        alias: "p".to_owned(),
        outputs: Vec::new(),
    };
    let r = crate::rewriter::rewrite_source(&mut UnqualifyPivotArgs, pivot).unwrap();
    assert!(r.is_new());
    let SqlSource::Pivot { on, usings, .. } = r.into_inner() else {
        panic!()
    };
    assert!(matches!(&on[0], SqlExpr::Column(c) if c.table.is_none() && c.name == "k"));
    // a subquery owns its aliases: as it came
    assert_eq!(args_of(&on[1])[0], sub);
    assert!(matches!(&usings[0].agg.args[0], SqlExpr::Column(c) if c.table.is_none()));
    // every pivot is rebuilt, a select over it too
    let unchanged = SqlSource::Pivot {
        source: Box::new(table("S", "t4", Vec::new(), Vec::new())),
        on: Vec::new(),
        r#in: Vec::new(),
        named: Vec::new(),
        usings: Vec::new(),
        alias: "p".to_owned(),
        outputs: Vec::new(),
    };
    assert!(
        crate::rewriter::rewrite_source(&mut UnqualifyPivotArgs, unchanged)
            .unwrap()
            .is_new()
    );
}

// ==================================================================
// FoldToListReduce
// ==================================================================

fn fold(body: SqlExpr, acc_is_list: bool, homogeneous: bool) -> SqlExpr {
    let source = SqlExpr::Column(Column {
        table: Some("t0".to_owned()),
        name: "L".to_owned(),
        r#type: TypeFact::Typed {
            r#type: SqlType::Array {
                element: std::sync::Arc::new(t(Scalar::Bigint)),
            },
            nullable: true,
        },
        origin: Some(Origin::Physical),
    });
    let lambda = build::lambda_of(vec!["e".to_owned(), "a".to_owned()], body);
    build::fold_call(source, lambda, int_lit(0), acc_is_list, homogeneous)
}

#[test]
fn a_scalar_fold_is_a_list_reduce_over_the_coalesced_list_its_lambda_swapped() {
    let body = call(SqlFn::Plus, vec![build::derived(None, "a"), build::derived(None, "e")]);
    let e = walk(&mut FoldToListReduce, fold(body.clone(), false, true)).into_inner();
    assert_eq!(fn_of(&e), SqlFn::ListReduce);
    let [list, lam, init] = args_of(&e) else { panic!() };
    assert_eq!(fn_of(list), SqlFn::Coalesce);
    assert_eq!(args_of(list)[1], build::array_lit(Vec::new()));
    let SqlExpr::Lambda(l) = lam else { panic!() };
    assert_eq!(l.params, ["a", "e"]);
    assert_eq!(*l.body, body);
    assert_eq!(init, &int_lit(0));
    // three arguments: list_reduce's rule types two, so the call is UNKNOWN (as Java's)
    assert_eq!(e.r#type(), &TypeFact::Unknown);
}

#[test]
fn a_scalar_fold_whose_body_does_not_decompose_is_refused() {
    let body = call(SqlFn::Plus, vec![build::derived(None, "e"), build::derived(None, "a")]);
    let err = rewrite_expr(&mut FoldToListReduce, fold(body, false, false)).unwrap_err();
    assert_eq!(err.class, Refusal::ILLEGAL_STATE);
    assert_eq!(
        err.message,
        "fold body is not decomposable and the accumulator is scalar — rewrite accumulator-first ({e, a | $a <op> \
         ...}) so the reduction can decompose"
    );
}

#[test]
fn a_list_fold_wraps_each_element_and_unwraps_its_references() {
    let shadowing = build::lambda(&["e"], build::derived(None, "e"));
    let conformed = build::cast_reason(build::derived(None, "e"), t(Scalar::Varchar), Reason::Conform);
    let body = call(
        SqlFn::ListConcat,
        vec![
            build::derived(None, "a"),
            call(SqlFn::ListTransform, vec![conformed, shadowing.clone()]),
        ],
    );
    let e = walk(&mut FoldToListReduce, fold(body, true, false)).into_inner();
    let [wrapped, lam, _] = args_of(&e) else { panic!() };
    // list_transform(source, e -> [e])
    assert_eq!(fn_of(wrapped), SqlFn::ListTransform);
    let SqlExpr::Lambda(w) = &args_of(wrapped)[1] else {
        panic!()
    };
    assert_eq!(*w.body, build::array_lit(vec![build::derived(None, "e")]));
    let SqlExpr::Lambda(l) = lam else { panic!() };
    let inner = args_of(&args_of(&l.body)[1]);
    // a reference under a cast unwraps, the cast rebuilt with its own reason (main's FoldToListReduce, merged
    // 2026-11-30: until then by the two-argument constructor, not a conformance)
    let SqlExpr::Cast { value, reason, .. } = &inner[0] else {
        panic!()
    };
    assert_eq!(*reason, Reason::Conform);
    assert_eq!(
        **value,
        call(SqlFn::ListGet, vec![build::derived(None, "e"), int_lit(1)])
    );
    // a lambda re-binding the name shadows it
    assert_eq!(inner[1], shadowing);
}

#[test]
fn a_list_folds_element_under_a_raise_text_unwraps() {
    // main's FoldToListReduce at 8d6bc27c5: `case RaiseText r -> r.withChildren(...)`, its operands unwrapped
    let raise = SqlExpr::RaiseText {
        kind: lite_sql::RaiseKind::IndexOutOfBounds,
        operands: vec![build::derived(None, "e"), int_lit(3)],
        among: Default::default(),
    };
    let body = call(
        SqlFn::ListConcat,
        vec![build::derived(None, "a"), build::array_lit(vec![raise])],
    );
    let e = walk(&mut FoldToListReduce, fold(body, true, false)).into_inner();
    let [_, lam, _] = args_of(&e) else { panic!() };
    let SqlExpr::Lambda(l) = lam else { panic!() };
    let SqlExpr::ArrayLit { elements, .. } = &args_of(&l.body)[1] else {
        panic!()
    };
    let SqlExpr::RaiseText { operands, .. } = &elements[0] else {
        panic!()
    };
    assert_eq!(
        operands[0],
        call(SqlFn::ListGet, vec![build::derived(None, "e"), int_lit(1)])
    );
    assert_eq!(operands[1], int_lit(3));
}

// ==================================================================
// CheckedDefectsToLists
// ==================================================================

#[test]
fn a_checked_childs_value_reads_the_envelope() {
    let env = col("t0", "ENV", Scalar::Json);
    let one = walk(
        &mut CheckedDefectsToLists,
        build::checked_child_value(env.clone(), false),
    )
    .into_inner();
    assert_eq!(one, call(SqlFn::VariantGet, vec![env.clone(), string_lit("value")]));
    let many = walk(
        &mut CheckedDefectsToLists,
        build::checked_child_value(env.clone(), true),
    )
    .into_inner();
    assert_eq!(fn_of(&many), SqlFn::ToVariant);
    let transform = &args_of(&many)[0];
    assert_eq!(args_of(transform)[0], call(SqlFn::VariantElements, vec![env]));
}

#[test]
fn checked_defects_concatenate_the_hoisted_paths() {
    let own = col("t0", "OWN", Scalar::Json);
    let hoist = |path: &[&str], to_many| Hoist {
        path: path.iter().map(|p| (*p).to_owned()).collect(),
        envelope: col("t0", "CHILD", Scalar::Json),
        to_many,
    };
    let e = build::checked_defects(
        own.clone(),
        vec![hoist(&["firm", "address"], false), hoist(&["employees"], true)],
    );
    let e = walk(&mut CheckedDefectsToLists, e).into_inner();
    // ((own ++ toOne) ++ toMany)
    assert_eq!(fn_of(&e), SqlFn::ListConcat);
    let [first, many] = args_of(&e) else { panic!() };
    assert_eq!(fn_of(many), SqlFn::ListFlatten);
    let [own2, one] = args_of(first) else { panic!() };
    assert_eq!(own2, &own);
    // coalesce(list_transform(elements(env->defects), d -> prefixed(d)), [])
    assert_eq!(fn_of(one), SqlFn::Coalesce);
    let SqlExpr::Lambda(d) = &args_of(&args_of(one)[0])[1] else {
        panic!()
    };
    // json_merge_patch(d, {path: to_json([{firm, null}, {address, null}] ++ elements(d->path))})
    let patch = &args_of(&d.body)[1];
    let SqlExpr::JsonObject { kv, .. } = patch else {
        panic!()
    };
    let nodes = &args_of(&args_of(&kv[1])[0])[0];
    let SqlExpr::ArrayLit { elements, .. } = nodes else {
        panic!()
    };
    assert_eq!(elements.len(), 2);
    let SqlExpr::JsonObject { kv, .. } = &elements[0] else {
        panic!()
    };
    assert_eq!(kv[1], string_lit("firm"));
    assert_eq!(kv[3], build::null_lit());
}

// ==================================================================
// ConstantKeysAsExpressions
// ==================================================================

fn grouped(keys: Vec<SqlExpr>, order: Vec<SqlExpr>) -> SqlQuery {
    let from = table("T", "t0", vec![out("A", Scalar::Bigint, Origin::Physical)], Vec::new());
    let s = sel(vec![proj(col("t0", "A", Scalar::Bigint), "a", Scalar::Bigint)], from);
    let order = order.into_iter().map(|e| SortKey {
        expr: e,
        ascending: true,
        null_order: None,
        output_name: None,
    });
    q(SqlSelect {
        group_by: keys,
        order_by: order.collect(),
        ..s
    })
}

#[test]
fn duckdbs_constant_keys_cast_only_a_group_by_integer() {
    let mut pass = ConstantKeysAsExpressions::group_by_only();
    let r = rewrite(
        &mut pass,
        grouped(vec![int_lit(2), string_lit("[ROOT]")], vec![int_lit(1)]),
    )
    .unwrap();
    assert!(r.is_new());
    let s = select_of(r.get());
    assert_eq!(s.group_by[0], cast(int_lit(2), t(Scalar::Bigint)));
    assert_eq!(s.group_by[1], string_lit("[ROOT]"));
    assert_eq!(s.order_by[0].expr, int_lit(1));
    // nothing constant: the select as it came
    let none = grouped(vec![col("t0", "A", Scalar::Bigint)], Vec::new());
    assert!(!rewrite(&mut pass, none).unwrap().is_new());
}

#[test]
fn postgress_constant_keys_cast_every_literal_and_refuse_a_null_order_key() {
    let mut pass = ConstantKeysAsExpressions::default();
    let r = rewrite(
        &mut pass,
        grouped(vec![build::null_lit(), string_lit("x")], vec![string_lit("y")]),
    )
    .unwrap();
    let s = select_of(r.get());
    assert_eq!(s.group_by[0], cast(build::null_lit(), t(Scalar::Integer)));
    assert_eq!(s.group_by[1], cast(string_lit("x"), t(Scalar::Varchar)));
    assert_eq!(s.order_by[0].expr, cast(string_lit("y"), t(Scalar::Varchar)));
    let err = rewrite(&mut pass, grouped(Vec::new(), vec![build::null_lit()])).unwrap_err();
    assert_eq!(err.class, Refusal::DIALECT_CAPABILITY);
    assert_eq!(
        err.message,
        "a NULL ORDER BY key reached Postgres, which refuses a constant key and has no type to cast it to"
    );
    let untyped = SqlExpr::IntLit {
        value: 1,
        r#type: TypeFact::Unknown,
    };
    let err = rewrite(
        &mut ConstantKeysAsExpressions::group_by_only(),
        grouped(vec![untyped], Vec::new()),
    )
    .unwrap_err();
    assert_eq!(
        err.message,
        "an untyped constant GROUP BY key reached DuckDB, which reads a constant key otherwise and has no type to cast \
         it to"
    );
}

// ==================================================================
// OuterJoinSubqueryFilters
// ==================================================================

fn max_id() -> SqlExpr {
    let agg = SqlExpr::Reducer(build::reducer(
        AggFn::Max,
        vec![col("u2", "id", Scalar::Bigint)],
        false,
        Vec::new(),
    ));
    build::scalar_subquery(q(sel(
        vec![proj(agg, "m", Scalar::Bigint)],
        table("U", "u2", vec![out("id", Scalar::Bigint, Origin::Physical)], Vec::new()),
    )))
}

fn outer_join(kind: JoinKind, on: SqlExpr) -> SqlQuery {
    let l = table("T", "t", vec![out("id", Scalar::Bigint, Origin::Physical)], Vec::new());
    let r = table(
        "U",
        "u",
        vec![
            out("id", Scalar::Bigint, Origin::Physical),
            out("t_id", Scalar::Bigint, Origin::Physical),
        ],
        Vec::new(),
    );
    let from = build::join(l, r, kind, Some(on)).unwrap();
    q(sel(
        vec![proj(col("t", "id", Scalar::Bigint), "id", Scalar::Bigint)],
        from,
    ))
}

#[test]
fn a_left_joins_subquery_conjunct_of_the_right_side_filters_it_first() {
    let reads_left = call(
        SqlFn::Equal,
        vec![col("u", "t_id", Scalar::Bigint), col("t", "id", Scalar::Bigint)],
    );
    let right_only = call(SqlFn::Equal, vec![col("u", "id", Scalar::Bigint), max_id()]);
    let on = call(SqlFn::And, vec![reads_left.clone(), right_only.clone()]);
    let statement = outer_join(JoinKind::Left, on);
    let r = rewrite(&mut OuterJoinSubqueryFilters, statement.clone()).unwrap();
    assert!(r.is_new());
    let SqlSource::Join { right, on, .. } = &select_of(r.get()).from else {
        panic!()
    };
    assert_eq!(on.as_deref(), Some(&reads_left));
    // (SELECT * FROM u WHERE u.id = (SELECT MAX(id) ...)) AS u: the alias kept, its outputs the table's
    let SqlSource::Subselect { inner, alias, .. } = right.as_ref() else {
        panic!("{right:?}")
    };
    assert_eq!(alias, "u");
    let filtered = select_of(inner);
    assert_eq!(filtered.r#where.as_ref(), Some(&right_only));
    assert_eq!(filtered.outputs.len(), 2);
    // the renderer runs every pass over the statement as the lowering wrote it
    assert_eq!(
        DuckDb::new().render_inline(statement).unwrap(),
        "SELECT t.id AS id FROM T AS t LEFT OUTER JOIN ( SELECT * FROM U AS u WHERE u.id = (SELECT MAX(u2.id) AS m \
         FROM U AS u2) ) AS u ON u.t_id = t.id"
    );
}

#[test]
fn a_join_with_nothing_to_move_is_handed_back_as_it_came() {
    // the subquery conjunct alone: nothing would stay in the ON
    let alone = call(SqlFn::Equal, vec![col("u", "id", Scalar::Bigint), max_id()]);
    assert!(
        !rewrite(&mut OuterJoinSubqueryFilters, outer_join(JoinKind::Left, alone.clone()))
            .unwrap()
            .is_new()
    );
    // an inner join plans it
    let both = call(
        SqlFn::And,
        vec![
            call(SqlFn::Greater, vec![col("u", "t_id", Scalar::Bigint), int_lit(0)]),
            alone,
        ],
    );
    assert!(
        !rewrite(&mut OuterJoinSubqueryFilters, outer_join(JoinKind::Inner, both.clone()))
            .unwrap()
            .is_new()
    );
    // a conjunct reading the left side stays
    let left_read = call(SqlFn::Equal, vec![col("t", "id", Scalar::Bigint), max_id()]);
    let on = call(
        SqlFn::And,
        vec![
            call(SqlFn::Greater, vec![col("u", "t_id", Scalar::Bigint), int_lit(0)]),
            left_read,
        ],
    );
    assert!(
        !rewrite(&mut OuterJoinSubqueryFilters, outer_join(JoinKind::Left, on))
            .unwrap()
            .is_new()
    );
}

// ==================================================================
// VariantEgress
// ==================================================================

fn variant_table() -> SqlSource {
    table(
        "T",
        "t0",
        vec![
            out("ID", Scalar::Bigint, Origin::Physical),
            out("V", Scalar::Json, Origin::Physical),
        ],
        Vec::new(),
    )
}

#[test]
fn a_root_star_over_a_stored_variant_is_spelled_into_its_columns() {
    let star_frame = q(build::star_of(variant_table()).unwrap());
    let r = VariantEgress.rewrite_root(star_frame.clone()).unwrap();
    let s = select_of(&r);
    assert_eq!(s.projections.len(), 2);
    assert!(matches!(&s.projections[1].expr, SqlExpr::Column(c) if c.name == "V" && c.table.as_deref() == Some("t0")));
    // Java's withProjections over out-less projections: no slot is declared
    assert!(s.outputs.is_empty());
    assert_eq!(
        DuckDb::new().render_inline(star_frame).unwrap(),
        "SELECT t0.ID AS ID, CAST(t0.V AS JSON) AS V FROM T AS t0"
    );
    // a star over another source stays a star
    let plain = table("P", "t1", vec![out("ID", Scalar::Bigint, Origin::Physical)], Vec::new());
    let s = sel(
        vec![bare(build::star(Some("t1"))), proj(int_lit(1), "x", Scalar::Bigint)],
        plain,
    );
    assert_eq!(VariantEgress.rewrite_root(q(s.clone())).unwrap(), q(s));
}

#[test]
fn a_star_below_the_root_is_left_to_the_column_reference() {
    let inner = build::star_of(variant_table()).unwrap();
    let outer = sel(
        vec![proj(col("s", "ID", Scalar::Bigint), "ID", Scalar::Bigint)],
        build::subselect(q(inner), "s", None),
    );
    let before = q(outer);
    assert_eq!(VariantEgress.rewrite_root(before.clone()).unwrap(), before);
    // a union's branches are roots
    let b = || q(build::star_of(variant_table()).unwrap());
    let u = build::union(vec![b(), b()], true, Vec::new()).unwrap();
    let SqlQuery::Union(u) = VariantEgress.rewrite_root(SqlQuery::Union(u)).unwrap() else {
        panic!()
    };
    assert!(u.branches.iter().all(|b| select_of(b).projections.len() == 2));
}

// ==================================================================
// StoredReads
// ==================================================================

fn read_table() -> SqlSource {
    table(
        "T",
        "t0",
        vec![
            out("ID", Scalar::Bigint, Origin::Physical),
            out("ADDR", Scalar::Varchar, Origin::Physical),
        ],
        vec![
            (
                "ID",
                ColumnType::Plain {
                    kind: ColumnKind::Bigint,
                },
            ),
            ("ADDR", other()),
        ],
    )
}

#[test]
fn a_read_column_is_read_by_its_stored_type_at_every_reference() {
    let mut pass = StoredReads::new(crate::ansi::reads_as_text);
    let s = sel(
        vec![proj(col("t0", "ADDR", Scalar::Varchar), "addr", Scalar::Varchar)],
        read_table(),
    );
    let s = SqlSelect {
        r#where: Some(call(SqlFn::IsNotNull, vec![col("t0", "ADDR", Scalar::Varchar)])),
        ..s
    };
    let r = pass.rewrite_root(q(s.clone())).unwrap();
    let read = select_of(&r);
    assert!(matches!(&read.projections[0].expr, SqlExpr::StoredRead { column, .. } if column.name == "ADDR"));
    assert!(matches!(
        &args_of(read.r#where.as_ref().unwrap())[0],
        SqlExpr::StoredRead { .. }
    ));
    assert_eq!(
        DuckDb::new().render_inline(q(s)).unwrap(),
        "SELECT CAST(t0.ADDR AS VARCHAR) AS addr FROM T AS t0 WHERE CAST(t0.ADDR AS VARCHAR) IS NOT NULL"
    );
    // a second pass over the read tree reads the read's column again: refused, as Java's walk refuses it
    let err = StoredReads::new(crate::ansi::reads_as_text)
        .rewrite_root(r)
        .unwrap_err();
    assert_eq!(err.class, Refusal::ILLEGAL_STATE);
}

#[test]
fn a_star_over_a_read_table_is_spelled_and_a_statement_over_none_comes_back_as_it_came() {
    let mut pass = StoredReads::new(crate::ansi::reads_as_text);
    let r = pass.rewrite_root(q(build::star_of(read_table()).unwrap())).unwrap();
    let s = select_of(&r);
    assert_eq!(s.projections.len(), 2);
    assert!(matches!(&s.projections[0].expr, SqlExpr::Column(c) if c.name == "ID"));
    assert!(matches!(&s.projections[1].expr, SqlExpr::StoredRead { .. }));
    let plain = q(build::star_of(table(
        "P",
        "t1",
        vec![out("ID", Scalar::Bigint, Origin::Physical)],
        vec![],
    ))
    .unwrap());
    assert_eq!(pass.rewrite_root(plain.clone()).unwrap(), plain);
}

#[test]
fn an_unqualified_read_and_a_pivot_over_a_read_table_are_refused_by_name() {
    let mut pass = StoredReads::new(crate::ansi::reads_as_text);
    let unqualified = SqlExpr::Column(column(None, "ADDR", Scalar::Varchar, true));
    let s = sel(vec![proj(unqualified, "a", Scalar::Varchar)], read_table());
    let err = pass.rewrite_root(q(s)).unwrap_err();
    assert_eq!(err.class, Refusal::DIALECT_CAPABILITY);
    assert_eq!(
        err.message,
        "an unqualified reference to column 'ADDR' of table 'T' cannot be read by its declared type"
    );
    // the key set in Java's HashMap order: "B" (66) before "C" (67) whatever the declaration order
    let stored = vec![("C", other()), ("B", other())];
    let src = table("T", "t0", vec![out("B", Scalar::Varchar, Origin::Physical)], stored);
    let pivot = SqlSource::Pivot {
        source: Box::new(src),
        on: Vec::new(),
        r#in: Vec::new(),
        named: Vec::new(),
        usings: Vec::new(),
        alias: "p".to_owned(),
        outputs: Vec::new(),
    };
    let err = pass.rewrite_root(q(build::star_of(pivot).unwrap())).unwrap_err();
    assert_eq!(
        err.message,
        "a PIVOT straight over table 'T' cannot read its columns [B, C] by their declared types"
    );
}

// ---- the nest of DATETIME_CANON_TEXT, and a nest of raises (stage S, S3 round 4: docs/rust-port/SQL_FUZZ.md round 6)

fn canon_nest(levels: u32) -> SqlQuery {
    let mut e = col("t0", "ts", Scalar::Timestamp);
    for _ in 0..levels {
        e = call(SqlFn::DatetimeCanonText, vec![e]);
    }
    q(sel(
        vec![proj(e, "v", Scalar::Varchar)],
        table("t", "t0", vec![out("ts", Scalar::Timestamp, Origin::Physical)], vec![]),
    ))
}

/// The composition writes its operand three times. A nest of 16 calls each directly in the one above has no text a
/// Java StringBuilder holds (`texts::canon_text_least`: 2,152,336,001 chars at the least) and is refused with the
/// writer's own refusal before one copy is made; 15 are expanded. Where the dialect's CommonSubexpressions is still
/// to run (the text twice a level's or less) and through other expressions, the nest is refused from 23 levels, as
/// before.
#[test]
fn a_canon_text_nest_past_a_java_text_is_refused_before_it_is_built() {
    // (a nest of hundreds of calls is walked by recursion: on the seam's deep stack, as `dispatch` walks one)
    crate::stack::on_deep_stack(canon_text_nests).unwrap();
}

fn canon_text_nests() {
    use crate::texts::{DateTimeCanonTextExpansion, canon_nest_max};
    let max = canon_nest_max();
    assert_eq!(max, 23, "the slowest dialect's text doubles a level: 504 chars a copy, past 2,147,483,645 at 2^23");
    let started = std::time::Instant::now();
    // THE LEAST TEXT: 16 direct levels and more, the cap's refusal, word for word
    for levels in [16, 17, max, max + 1, 5_000] {
        let refused = DateTimeCanonTextExpansion.rewrite_root(canon_nest(levels)).unwrap_err();
        assert_eq!(refused.class, Refusal::OUT_OF_MEMORY, "{levels} levels");
        assert_eq!(
            refused.message,
            "the SQL text is longer than the 2147483645 chars a Java StringBuilder holds (a text of Latin-1 alone: a \
             byte a char)",
            "{levels} levels"
        );
    }
    // the words are the writer's own, of a text written to its cap (`SqlWriter::within` says them through the same
    // function)
    assert_eq!(
        crate::writer::text_past_the_cap(crate::writer::JAVA_TEXT_MAX_LATIN1, false).message,
        DateTimeCanonTextExpansion.rewrite_root(canon_nest(16)).unwrap_err().message
    );
    // where a CommonSubexpressions is still to run, no count is held: 16 to 22 levels are not refused by this read
    // (the nest read alone, not expanded: `texts::canon_nest_refused`), 23 are, in the old words
    {
        let _binding = crate::rewriter::walks_bound(false);
        for levels in [16, 22] {
            assert!(crate::texts::canon_nest_refused(&canon_nest(levels)).is_none(), "{levels} levels");
        }
        for levels in [max, max + 1, 5_000] {
            let refused = DateTimeCanonTextExpansion.rewrite_root(canon_nest(levels)).unwrap_err();
            assert_eq!(refused.class, Refusal::OUT_OF_MEMORY, "{levels} levels");
            assert_eq!(
                refused.message,
                "DATETIME_CANON_TEXT nested 23 deep writes its innermost operand 94143178827 times (8388608 where its \
                 repeated parts are bound): longer than the 2147483645 chars a Java StringBuilder holds"
            );
        }
    }
    assert!(crate::texts::canon_nest_refused(&canon_nest(15)).is_none());
    assert!(crate::texts::canon_nest_refused(&canon_nest(16)).is_some());
    assert!(started.elapsed().as_secs() < 20, "refused before it is built");
    // through other nodes between the calls: no count (what stands between may write its operand in another form);
    // 22 levels are not refused by the read, 23 are, in the old words
    let between = |levels: u32| {
        let mut e = col("t0", "ts", Scalar::Timestamp);
        for _ in 0..levels {
            e = call(SqlFn::Upper, vec![call(SqlFn::DatetimeCanonText, vec![e])]);
        }
        q(sel(
            vec![proj(e, "v", Scalar::Varchar)],
            table("t", "t0", vec![out("ts", Scalar::Timestamp, Origin::Physical)], vec![]),
        ))
    };
    assert!(crate::texts::canon_nest_refused(&between(max - 1)).is_none());
    let refused = DateTimeCanonTextExpansion.rewrite_root(between(max)).unwrap_err();
    assert_eq!(refused.class, Refusal::OUT_OF_MEMORY);
    assert!(refused.message.starts_with("DATETIME_CANON_TEXT nested 23 deep"), "{}", refused.message);
    // under the bound: main's composition, three copies a level (7 levels: 3^7 = 2,187 innermost columns)
    let expanded = DateTimeCanonTextExpansion.rewrite_root(canon_nest(7)).unwrap();
    let text = format!("{:?}", select_of(&expanded).projections[0].expr);
    assert_eq!(text.matches("name: \"ts\"").count(), 2187);
    assert!(!text.contains("DatetimeCanonText"));
    // a nest through an argument the expansion drops is no nest of copies: expanded, the outermost call's first
    // argument alone left
    let mut dropped = col("t0", "ts", Scalar::Timestamp);
    for _ in 0..(max + 5) {
        dropped = call(SqlFn::DatetimeCanonText, vec![col("t0", "ts", Scalar::Timestamp), dropped]);
    }
    let dropped = q(sel(
        vec![proj(dropped, "v", Scalar::Varchar)],
        table("t", "t0", vec![out("ts", Scalar::Timestamp, Origin::Physical)], vec![]),
    ));
    let expanded = DateTimeCanonTextExpansion.rewrite_root(dropped).unwrap();
    assert_eq!(
        format!("{:?}", select_of(&expanded).projections[0].expr).matches("name: \"ts\"").count(),
        3
    );
    // and two nests side by side, each under the bound, are not a nest
    let side = call(
        SqlFn::Concat,
        vec![
            call(SqlFn::DatetimeCanonText, vec![col("t0", "ts", Scalar::Timestamp)]),
            call(SqlFn::DatetimeCanonText, vec![col("t0", "ts", Scalar::Timestamp)]),
        ],
    );
    let side = q(sel(
        vec![proj(side, "v", Scalar::Varchar)],
        table("t", "t0", vec![out("ts", Scalar::Timestamp, Origin::Physical)], vec![]),
    ));
    assert!(DateTimeCanonTextExpansion.rewrite_root(side).is_ok());
}

/// THE SHARED COMPOSITION IS THE BY-VALUE COMPOSITION (stage S, S3 round 5): from `texts::CANON_SHARED_FROM` levels a
/// nest's compositions hold their root's arguments as one shared list (main's one operand object under three
/// parents), so the nest is linear in its depth; the tree is equal, printed alike and answered alike at every
/// dialect, and a pass that changes nothing leaves the lists shared.
#[test]
fn a_shared_canon_nest_is_the_by_value_nest() {
    crate::stack::on_deep_stack(shared_canon_nests).unwrap();
}

fn shared_canon_nests() {
    use crate::texts::{CANON_SHARED_FROM, DateTimeCanonTextExpansion, with_canon_shared_from};
    fn shared_lists(e: &SqlExpr) -> usize {
        let mut n = usize::from(matches!(e, SqlExpr::Call { args: lite_sql::Args::Shared(_), .. }));
        let _ = crate::typing::each_child(e, |c| {
            n += shared_lists(c);
            std::ops::ControlFlow::<()>::Continue(())
        });
        n
    }
    for levels in 1..=9u32 {
        let by_value = with_canon_shared_from(u32::MAX, || DateTimeCanonTextExpansion.rewrite_root(canon_nest(levels)).unwrap());
        let shared = with_canon_shared_from(0, || DateTimeCanonTextExpansion.rewrite_root(canon_nest(levels)).unwrap());
        let committed =
            with_canon_shared_from(CANON_SHARED_FROM, || DateTimeCanonTextExpansion.rewrite_root(canon_nest(levels)).unwrap());
        assert_eq!(shared, by_value, "{levels} levels");
        assert_eq!(committed, by_value, "{levels} levels");
        assert_eq!(format!("{shared:?}"), format!("{by_value:?}"), "{levels} levels");
        let (v, s, c) = (
            shared_lists(&select_of(&by_value).projections[0].expr),
            shared_lists(&select_of(&shared).projections[0].expr),
            shared_lists(&select_of(&committed).projections[0].expr),
        );
        assert_eq!(v, 0, "by value under the threshold: no list is shared");
        // every composition's root, once a holder: 1 + 3 + ... + 3^(levels - 1)
        assert_eq!(s, (3usize.pow(levels) - 1) / 2, "{levels} levels shared");
        assert_eq!(c, if levels >= CANON_SHARED_FROM { s } else { 0 }, "{levels} levels at the committed threshold");
    }
    // a pass that rewrites the innermost operand under every holder: the rewritten nest is the by-value walk's, and
    // equal rewrites of one list are one list again (every composition's root still a shared list)
    struct Renames;
    impl SqlRewriter for Renames {
        fn name(&self) -> &'static str {
            "Renames"
        }
        fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
            crate::rewriter::expr_replaced(e, |e| {
                Ok(match e {
                    SqlExpr::Column(c) if c.name == "ts" => Some(col("t0", "renamed", Scalar::Timestamp)),
                    _ => None,
                })
            })
        }
    }
    for levels in [1u32, 4, 9] {
        let by_value = with_canon_shared_from(u32::MAX, || DateTimeCanonTextExpansion.rewrite_root(canon_nest(levels)).unwrap());
        let shared = with_canon_shared_from(0, || DateTimeCanonTextExpansion.rewrite_root(canon_nest(levels)).unwrap());
        let (by_value, shared) = (Renames.rewrite_root(by_value).unwrap(), Renames.rewrite_root(shared).unwrap());
        crate::rewriter::reshared_cleared();
        assert_eq!(shared, by_value, "{levels} levels renamed");
        let text = format!("{:?}", select_of(&shared).projections[0].expr);
        assert_eq!(text.matches("name: \"renamed\"").count(), 3usize.pow(levels));
        assert!(!text.contains("name: \"ts\""));
        assert_eq!(
            shared_lists(&select_of(&shared).projections[0].expr),
            (3usize.pow(levels) - 1) / 2,
            "{levels} levels renamed: the lists are shared again"
        );
    }
    // the same answer at dialects of each growth class, whichever path wrote the tree; a walk that changes nothing
    // (every pass after the expansion at DuckDb) leaves the lists shared, so the answer costs the nest's memory
    let args = |levels: u32| {
        let mut e = r#"{"_type":"column","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"TIMESTAMP"},"nullable":true},"table":"t0","name":"ts","origin":"PHYSICAL"}"#.to_owned();
        for _ in 0..levels {
            e = format!(
                r#"{{"_type":"call","type":{{"_type":"typed","sqlType":{{"_type":"scalar","name":"VARCHAR"}},"nullable":false}},"fn":"DATETIME_CANON_TEXT","args":[{e}]}}"#
            );
        }
        format!(
            r#"{{"query":{{"_type":"select","projections":[{{"expr":{e},"alias":"v","out":null}}],"distinct":false,"from":{{"_type":"table","name":"t","alias":"t0","outputs":[],"call":false,"storedTypes":{{}},"quoting":{{"schema":false,"table":false}}}},"where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[]}}}}"#
        )
    };
    for dialect in ["DuckDb", "Databricks", "MongoDb", "SQLite", "BigQuery", "Postgres", "ClickHouse"] {
        let spec = format!(r#"{{"dialect":"{dialect}","server":null}}"#);
        for levels in [1u32, 2, 3, 4, 5, 6] {
            for op in ["query.renderStatement", "query.render"] {
                let asked = |from: u32| {
                    with_canon_shared_from(from, || crate::dispatch(&spec, op, &args(levels)))
                        .map_err(|r| (r.class, r.message))
                };
                let by_value = asked(u32::MAX);
                assert!(by_value.is_ok(), "{dialect} {op} {levels}: {by_value:?}");
                assert_eq!(asked(0), by_value, "{dialect} {op} {levels} levels, every composition shared");
                assert_eq!(asked(CANON_SHARED_FROM), by_value, "{dialect} {op} {levels} levels, the committed threshold");
            }
        }
    }
}

/// THE LEAST TEXT'S LEMMA, HELD TO EVERY DIALECT'S WRITER (stage S step S4; `texts::canon_text_least`): at each
/// dialect whose passes bind no repeated part, a level of `DATETIME_CANON_TEXT` is written as its operand's text
/// `texts::CANON_COPIES` times or more and `texts::CANON_LEVEL_CHARS` chars of its own or more -- measured here on
/// the real text, through the seam, 0 to 6 levels, two operands, two positions, two ops: the copies counted, the
/// text exactly `A k^n + B`, the level's own chars read off it -- so the nest's text is never under the count, and
/// with the count held to a text a test can write (1,300 chars) the bound refuses exactly the levels whose text is
/// longer, with the cap's own refusal, and no level under it. SQLite and BigQuery, whose CommonSubexpressions binds
/// the repeated parts, are held to no count: the same answers, bound or not.
#[test]
fn the_canon_nests_least_text_is_under_every_dialects_text() {
    std::thread::Builder::new()
        .stack_size(crate::stack::FAST_BYTES)
        .spawn(|| {
            crate::stack::declare(crate::stack::FAST_BYTES);
            canon_least_texts()
        })
        .unwrap()
        .join()
        .unwrap();
}

fn canon_least_texts() {
    use crate::texts::{CANON_COPIES, CANON_LEVEL_CHARS, canon_text_least, with_canon_text_cap};
    let args = |name: &str, levels: u32, filtered: bool| {
        let mut e = format!(
            r#"{{"_type":"column","type":{{"_type":"typed","sqlType":{{"_type":"scalar","name":"TIMESTAMP"}},"nullable":true}},"table":"t0","name":"{name}","origin":"PHYSICAL"}}"#
        );
        for _ in 0..levels {
            e = format!(
                r#"{{"_type":"call","type":{{"_type":"typed","sqlType":{{"_type":"scalar","name":"VARCHAR"}},"nullable":false}},"fn":"DATETIME_CANON_TEXT","args":[{e}]}}"#
            );
        }
        let lit = r#"{"_type":"column","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"INTEGER"},"nullable":true},"table":"t0","name":"n","origin":"PHYSICAL"}"#;
        // the nest as the projection, or under a call in the filter
        let (projected, filter) = if filtered {
            (
                lit.to_owned(),
                format!(
                    r#"{{"_type":"call","type":{{"_type":"typed","sqlType":{{"_type":"scalar","name":"BOOLEAN"}},"nullable":true}},"fn":"IS_NULL","args":[{e}]}}"#
                ),
            )
        } else {
            (e, "null".to_owned())
        };
        format!(
            r#"{{"query":{{"_type":"select","projections":[{{"expr":{projected},"alias":"v","out":null}}],"distinct":false,"from":{{"_type":"table","name":"t","alias":"t0","outputs":[],"call":false,"storedTypes":{{}},"quoting":{{"schema":false,"table":false}}}},"where":{filter},"groupBy":[],"orderBy":[],"limit":null,"outputs":[]}}}}"#
        )
    };
    // the answer's SQL text
    let sql = |answer: &str| -> String {
        let node = lite_json::parse_with_depth(answer, 64).unwrap();
        // (in one case: a dialect may fold a name's, and the operand is found by its name)
        match node.as_str() {
            Ok(s) => s.to_lowercase(),
            Err(_) => node.as_obj().unwrap().str("sql").unwrap().to_lowercase(),
        }
    };
    let chars = |text: &str| text.encode_utf16().count() as u64;
    // the operand's own text in a statement: the run around its name between two delimiters
    let token = |text: &str, name: &str| -> u64 {
        let at = text.find(name).unwrap_or_else(|| panic!("no {name} in {text}"));
        let delimiter = |c: char| " \n(),[]{}:".contains(c);
        let from = text[..at].rfind(delimiter).map_or(0, |i| i + 1);
        let to = text[at..].find(delimiter).map_or(text.len(), |i| at + i);
        chars(&text[from..to])
    };
    const NAMES: [&str; 2] = ["zq", "zqzqzqzqzq"];
    let binding = ["SQLite", "BigQuery"];
    // the count held to a text of 1,300 chars: three levels are the first past it (50 * 27 - 49 = 1,301)
    let small = canon_text_least(3, u64::MAX) - 1;
    assert_eq!((canon_text_least(2, u64::MAX), small), (50 * 9 - 49, 1_300));
    let mut least_level_chars = u64::MAX;
    for dialect in [
        "DuckDb", "H2", "Postgres", "MariaDb", "MySql", "MongoDb", "ClickHouse", "Snowflake", "Trino", "Databricks", "SQLite",
        "BigQuery",
    ] {
        let spec = format!(r#"{{"dialect":"{dialect}","server":null}}"#);
        for op in ["query.render", "query.renderStatement"] {
            for filtered in [false, true] {
                for name in NAMES {
                    let asked = |levels: u32, cap: u64| {
                        with_canon_text_cap(cap, || crate::dispatch(&spec, op, &args(name, levels, filtered)))
                            .map_err(|r| (r.class, r.message))
                    };
                    let here = format!("{dialect} {op} {name} filtered={filtered}");
                    let texts: Vec<String> = (0..=6)
                        .map(|n| sql(&asked(n, u64::MAX).unwrap_or_else(|r| panic!("{here} {n} levels: {r:?}"))))
                        .collect();
                    if binding.contains(&dialect) {
                        // no count is held where the repeated parts are bound: the same answers under the small cap
                        for n in 0..=6u32 {
                            assert_eq!(sql(&asked(n, small).unwrap()), texts[n as usize], "{here} {n} levels");
                        }
                        continue;
                    }
                    let len: Vec<u64> = texts.iter().map(|t| chars(t)).collect();
                    let operand = token(&texts[0], name);
                    let copies = texts[1].matches(name).count() as u64;
                    assert!(copies >= CANON_COPIES, "{here}: {copies} copies a level");
                    // len(n) = W + t(n), t(n + 1) = copies * t(n) + own. The first level's own chars, over the
                    // column, and a level's over a level (a dialect that casts a text operand to a date-time
                    // writes the cast with each copy: more), read off the text
                    let outside = len[0] - operand;
                    let first = len[1] - len[0] - (copies - 1) * operand;
                    let own = len[2] - outside - copies * (len[1] - outside);
                    assert!(first >= CANON_LEVEL_CHARS, "{here}: {first} chars the first level besides the copies");
                    assert!(own >= CANON_LEVEL_CHARS, "{here}: {own} chars a level besides the copies");
                    least_level_chars = least_level_chars.min(own).min(first);
                    for n in 1..=6u32 {
                        let i = n as usize;
                        assert_eq!(texts[i].matches(name).count() as u64, copies.pow(n), "{here} {n} levels: the copies");
                        if n < 6 {
                            assert_eq!(len[i + 1] - outside, copies * (len[i] - outside) + own, "{here} {n} levels: exact");
                        }
                        // the nest's own text is never under the count
                        assert!(len[i] - outside >= canon_text_least(n, u64::MAX), "{here} {n} levels");
                        // and the bound, held to 1,300 chars, refuses the levels whose text is longer and no other
                        match asked(n, small) {
                            Ok(answer) => {
                                // (in the filter the nest is no column of the statement's own select: not counted)
                                assert!(n < 3 || filtered, "{here} {n} levels answered under a cap of {small}");
                                assert_eq!(sql(&answer), texts[i], "{here} {n} levels");
                            }
                            Err((class, message)) => {
                                assert!(n >= 3 && !filtered && len[i] - outside > small, "{here} {n} levels refused: {message}");
                                assert_eq!(class, Refusal::OUT_OF_MEMORY);
                                assert_eq!(
                                    message,
                                    "the SQL text is longer than the 2147483645 chars a Java StringBuilder holds (a text of \
                                     Latin-1 alone: a byte a char)"
                                );
                            }
                        }
                    }
                }
            }
        }
    }
    // the least any dialect writes a level in besides the copies (DuckDb's): the constant is under it
    assert_eq!(least_level_chars, 148);
    // WHAT THE BOUND DOES NOT KNOW (listed: rust/oracles/mir/listed-differences.tsv, the bound's row): it reads the
    // nest before any pass or writer reads its operand, so an operand the dialect itself refuses is refused as a
    // text past the cap where the nest is past the count -- the class main's writer would end in had the operand
    // been written, not the refusal main gives after walking the nest. Postgres over a date-time of nine fraction
    // digits, the count held to 1,300 chars:
    let literal = |levels: u32| {
        let mut e = r#"{"_type":"timestampLit","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"TIMESTAMP"},"nullable":false},"iso":"2024-01-02T03:04:05.123456789"}"#.to_owned();
        for _ in 0..levels {
            e = format!(
                r#"{{"_type":"call","type":{{"_type":"typed","sqlType":{{"_type":"scalar","name":"VARCHAR"}},"nullable":false}},"fn":"DATETIME_CANON_TEXT","args":[{e}]}}"#
            );
        }
        format!(
            r#"{{"query":{{"_type":"select","projections":[{{"expr":{e},"alias":"v","out":null}}],"distinct":false,"from":{{"_type":"table","name":"t","alias":"t0","outputs":[],"call":false,"storedTypes":{{}},"quoting":{{"schema":false,"table":false}}}},"where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[]}}}}"#
        )
    };
    let postgres = r#"{"dialect":"Postgres","server":null}"#;
    for (levels, cap, class) in [
        (2u32, small, Refusal::DIALECT_CAPABILITY),
        (3, u64::MAX, Refusal::DIALECT_CAPABILITY),
        (3, small, Refusal::OUT_OF_MEMORY),
    ] {
        let refused = with_canon_text_cap(cap, || crate::dispatch(postgres, "query.render", &literal(levels))).unwrap_err();
        assert_eq!(refused.class, class, "{levels} levels held to {cap}: {}", refused.message);
    }
    // THE EDGE at a Java StringBuilder's size: 15 levels are under it whatever the operand, 16 over it
    let cap = crate::writer::JAVA_TEXT_MAX_LATIN1 as u64;
    assert_eq!(canon_text_least(15, cap), 717_445_301);
    assert_eq!(canon_text_least(16, cap), 2_152_336_001);
    assert!(canon_text_least(15, cap) <= cap && canon_text_least(16, cap) > cap);
    // (saturating: a nest of any depth is counted to just past the cap)
    assert!(canon_text_least(5_000, cap) > cap && canon_text_least(u32::MAX, u64::MAX - 1) >= u64::MAX - 1);
}

/// A NEST THE COUNT REFUSES IS WRITTEN (stage S step S4): the count reads the tree before any pass, so a nest a
/// later pass leaves out of the statement must not be counted -- its statement is short, and main answers it. The
/// count is held to a column of the statement's own select alone; held here at the places a query holds an
/// expression the dialects' passes move, merge or drop: with the count at 1,300 chars, a statement the bound
/// refuses is, asked with no such count, a text longer than 1,300 chars -- and a subselect's column the outer
/// select never reads, which SelectMerge drops (MEASURED: counted, it was refused at five dialects whose statement
/// is `SELECT t0.n AS a FROM t AS t0`), is not refused.
#[test]
fn a_canon_nest_the_count_refuses_is_written_wherever_it_stands() {
    use crate::texts::{canon_text_least, with_canon_text_cap};
    let ts = || col("t0", "ts", Scalar::Timestamp);
    let n = || col("t0", "n", Scalar::Integer);
    let nest = || {
        let mut e = ts();
        for _ in 0..3 {
            e = call(SqlFn::DatetimeCanonText, vec![e]);
        }
        e
    };
    let t0 = || {
        table(
            "t",
            "t0",
            vec![out("ts", Scalar::Timestamp, Origin::Physical), out("n", Scalar::Integer, Origin::Physical)],
            vec![],
        )
    };
    let sub = |inner: SqlSelect| SqlSource::Subselect {
        inner: Box::new(q(inner)),
        alias: "s".to_owned(),
        frame_name: None,
    };
    let key = |e: SqlExpr| build::sort_key(e, true, None, None);
    let is_null = |e: SqlExpr| call(SqlFn::IsNull, vec![e]);
    let places: Vec<(&str, SqlQuery)> = vec![
        ("the projection", q(sel(vec![proj(nest(), "v", Scalar::Varchar)], t0()))),
        (
            "a subselect's column the outer select never reads",
            q(sel(
                vec![proj(col("s", "a", Scalar::Integer), "a", Scalar::Integer)],
                sub(sel(vec![proj(n(), "a", Scalar::Integer), proj(nest(), "b", Scalar::Varchar)], t0())),
            )),
        ),
        (
            "a subselect's column the outer select reads",
            q(sel(
                vec![proj(col("s", "b", Scalar::Varchar), "b", Scalar::Varchar)],
                sub(sel(vec![proj(n(), "a", Scalar::Integer), proj(nest(), "b", Scalar::Varchar)], t0())),
            )),
        ),
        (
            "a subselect's order key",
            q(sel(
                vec![proj(col("s", "a", Scalar::Integer), "a", Scalar::Integer)],
                sub(build::with_order_by(sel(vec![proj(n(), "a", Scalar::Integer)], t0()), vec![key(nest())]).unwrap()),
            )),
        ),
        (
            "a subselect's filter",
            q(sel(
                vec![proj(col("s", "a", Scalar::Integer), "a", Scalar::Integer)],
                sub(build::with_where(sel(vec![proj(n(), "a", Scalar::Integer)], t0()), Some(is_null(nest()))).unwrap()),
            )),
        ),
        (
            "the order key",
            q(build::with_order_by(sel(vec![proj(n(), "a", Scalar::Integer)], t0()), vec![key(nest())]).unwrap()),
        ),
        (
            "the group key",
            q(build::with_group_by(sel(vec![proj(nest(), "v", Scalar::Varchar)], t0()), vec![nest()]).unwrap()),
        ),
        (
            "an EXISTS subquery's projection",
            q(build::with_where(
                sel(vec![proj(n(), "a", Scalar::Integer)], t0()),
                Some(build::exists(q(sel(vec![proj(nest(), "v", Scalar::Varchar)], t0())))),
            )
            .unwrap()),
        ),
        (
            "a scalar subquery",
            q(sel(
                vec![proj(
                    build::scalar_subquery(q(sel(vec![proj(nest(), "v", Scalar::Varchar)], t0()))),
                    "v",
                    Scalar::Varchar,
                )],
                t0(),
            )),
        ),
        (
            "a CASE's arm",
            q(sel(
                vec![proj(
                    build::case(vec![build::when(is_null(n()), nest())], Some(string_lit("x"))),
                    "v",
                    Scalar::Varchar,
                )],
                t0(),
            )),
        ),
        (
            "a limited select's projection under a select",
            q(sel(
                vec![proj(col("s", "a", Scalar::Integer), "a", Scalar::Integer)],
                sub(build::with_limit(
                    sel(vec![proj(n(), "a", Scalar::Integer), proj(nest(), "b", Scalar::Varchar)], t0()),
                    Some(3),
                )
                .unwrap()),
            )),
        ),
    ];
    let small = canon_text_least(3, u64::MAX) - 1;
    let words = crate::writer::text_past_the_cap(crate::writer::JAVA_TEXT_MAX_LATIN1, false);
    let (mut refused, mut asked) = (0, 0);
    for dialect in ["DuckDb", "H2", "Postgres", "MariaDb", "MySql", "MongoDb", "ClickHouse", "Snowflake", "Trino", "Databricks"] {
        let spec = format!(r#"{{"dialect":"{dialect}","server":null}}"#);
        for (place, query) in &places {
            let args = format!(r#"{{"query":{}}}"#, lite_json::to_compact(&lite_sql::write_query(query)));
            for op in ["query.render", "query.renderStatement"] {
                asked += 1;
                let held = with_canon_text_cap(small, || crate::dispatch(&spec, op, &args));
                let Err(r) = held else { continue };
                if (r.class, &r.message) != (words.class, &words.message) {
                    continue;
                }
                refused += 1;
                let here = format!("{dialect} {op}, the nest at {place}");
                let answer = crate::dispatch(&spec, op, &args).unwrap_or_else(|r| panic!("{here}: {}", r.message));
                assert!(
                    answer.encode_utf16().count() as u64 > small + 64,
                    "{here}: refused by the count, and its statement is {answer}"
                );
            }
        }
    }
    // (the projection and the group key's own column, at ten dialects and two ops: the count is asked)
    assert_eq!((refused, asked), (40, 220));
}

/// ARGS NESTED PAST WHAT AN ORDINARY THREAD HOLDS ARE READ WITH SHARED LISTS WHEREVER THEY ARE ANSWERED (stage S step
/// S4): a thread that declared the worker's stack answers them itself up to `stack::FAST_LEVELS`, and by value a
/// writer's copy a level (`ansi::raised`'s `args.to_vec()`, a split part's) was the square of the nest there --
/// MEASURED 1,381 MiB at 2,000 levels of ERROR, against 21 MiB for the same input on the deep thread. The answer is
/// the deep thread's and the plain one's, byte for byte; the flag is the one call's.
#[test]
fn a_declared_thread_reads_deep_args_with_shared_lists() {
    let args = |levels: usize| {
        let mut e = r#"{"_type":"column","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"VARCHAR"},"nullable":true},"table":"t0","name":"s","origin":"PHYSICAL"}"#.to_owned();
        for _ in 0..levels {
            e = format!(
                r#"{{"_type":"call","type":{{"_type":"typed","sqlType":{{"_type":"scalar","name":"VARCHAR"}},"nullable":true}},"fn":"UPPER","args":[{e}]}}"#
            );
        }
        format!(
            r#"{{"query":{{"_type":"select","projections":[{{"expr":{e},"alias":"v","out":null}}],"distinct":false,"from":{{"_type":"table","name":"t","alias":"t0","outputs":[],"call":false,"storedTypes":{{}},"quoting":{{"schema":false,"table":false}}}},"where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[]}}}}"#
        )
    };
    let spec = r#"{"dialect":"DuckDb","server":null}"#;
    let plain = crate::stack::levels_undeclared();
    // a nest an ordinary thread holds, and one it does not that the worker's stack does (two levels of JSON a call)
    let (shallow, deep) = (args(2), args(plain));
    assert!(plain * 2 + 16 < crate::stack::FAST_LEVELS);
    let on_the_deep_thread = crate::dispatch(spec, "query.render", &deep).unwrap();
    assert_eq!(on_the_deep_thread.matches("upper(").count(), plain);
    let declared = std::thread::Builder::new()
        .stack_size(crate::stack::FAST_BYTES)
        .spawn(move || {
            crate::stack::declare(crate::stack::FAST_BYTES);
            let first = crate::dispatch(spec, "query.render", &shallow).unwrap();
            assert_eq!(crate::seam::DEEP_HERE.get(), 0, "a nest an ordinary thread holds is read as it was");
            let answer = crate::dispatch(spec, "query.render", &deep).unwrap();
            assert_eq!(crate::seam::DEEP_HERE.get(), 1, "the deep nest was answered here, its lists shared");
            assert!(!crate::seam::deep_args_now(), "the flag is the one call's");
            assert_eq!(crate::dispatch(spec, "query.render", &shallow).unwrap(), first);
            assert_eq!(crate::seam::DEEP_HERE.get(), 1);
            // a refusal leaves the flag as it was, too
            let refused = crate::dispatch(r#"{"dialect":"H2","server":null}"#, "query.render", &deep.replace("UPPER", "NO_SUCH_FN"));
            assert!(refused.is_err());
            assert!(!crate::seam::deep_args_now());
            answer
        })
        .unwrap()
        .join()
        .unwrap();
    assert_eq!(declared, on_the_deep_thread);
}

/// A deep tree's calls made to hold their arguments as shared lists (`rewriter::CallListsShared`, the seam's for args
/// nested past an ordinary thread's stack): the tree is the value it was, every call's list is shared, and a copy of
/// a nested call is a count -- a second holder of the same list, not a second list.
#[test]
fn a_deep_trees_call_lists_are_shared_and_the_tree_is_the_same() {
    use crate::rewriter::CallListsShared;
    let mut e = col("t0", "s", Scalar::Varchar);
    for _ in 0..40 {
        e = call(SqlFn::Upper, vec![call(SqlFn::Concat, vec![e, build::string_lit("x")])]);
    }
    let was = q(sel(
        vec![proj(e, "v", Scalar::Varchar)],
        table("t", "t0", vec![out("s", Scalar::Varchar, Origin::Physical)], vec![]),
    ));
    let mut shared = was.clone();
    assert!(!crate::rewriter::rewrite_mut(&mut CallListsShared, &mut shared).unwrap(), "no node is another node");
    assert_eq!(shared, was);
    assert_eq!(format!("{shared:?}"), format!("{was:?}"));
    fn lists(e: &SqlExpr, own: &mut usize, held: &mut usize) {
        match e {
            SqlExpr::Call { args: lite_sql::Args::Own(_), .. } => *own += 1,
            SqlExpr::Call { args: lite_sql::Args::Shared(_), .. } => *held += 1,
            _ => {}
        }
        let _ = crate::typing::each_child(e, |c| {
            lists(c, own, held);
            std::ops::ControlFlow::<()>::Continue(())
        });
    }
    let (mut own, mut held) = (0, 0);
    lists(&select_of(&shared).projections[0].expr, &mut own, &mut held);
    assert_eq!((own, held), (0, 80));
    let top = &select_of(&shared).projections[0].expr;
    let copy = top.clone();
    let (SqlExpr::Call { args: a, .. }, SqlExpr::Call { args: b, .. }) = (top, &copy) else {
        panic!("a call")
    };
    assert!(a.is_shared() && lite_base::identity::same(&a.as_slice(), &b.as_slice()), "a copy holds the very list");
}

/// A statement's raise sites are found by their content's identity: the numbers are the scan's (the first site of an
/// equal raise, else the next), a statement's sites hold their operands, a text's render holds none.
#[test]
fn raise_sites_are_numbered_as_the_scan_numbers_them() {
    use lite_sql::RaiseKind;
    let d = crate::MongoDb::new();
    let nest = |levels: usize| {
        let mut e = string_lit(" 1 ");
        let mut all = Vec::new();
        for _ in 0..levels {
            e = call(SqlFn::ParseInt, vec![e]);
            all.push(e.clone());
        }
        all
    };
    let operands = nest(300);
    for kept in [true, false] {
        let numbers = crate::ansi::collecting_for_test(&d, kept, || {
            let mut numbers = Vec::new();
            for round in 0..2 {
                for (i, o) in operands.iter().enumerate() {
                    let token = crate::ansi::site(&d, RaiseKind::TextNotInteger, std::slice::from_ref(o))?;
                    assert_eq!(token, string_lit(&RaiseKind::token(i as i32 + 1)), "round {round}, kept {kept}");
                    numbers.push(i + 1);
                }
            }
            // another kind over the same operands is another site
            let other = crate::ansi::site(&d, RaiseKind::TextNotFloat, std::slice::from_ref(&operands[0]))?;
            assert_eq!(other, string_lit(&RaiseKind::token(301)));
            Ok(numbers)
        })
        .unwrap();
        assert_eq!(numbers.0.len(), 600);
        if kept {
            assert_eq!(numbers.1.len(), 301);
            assert!(numbers.1.iter().enumerate().all(|(i, s)| s.n == i as i32 + 1));
            assert_eq!(numbers.1[299].operands, vec![operands[299].clone()]);
        } else {
            assert!(numbers.1.is_empty(), "a text's render holds no site");
        }
    }
}

/// A TYPE'S NAME NO JAVA STRING HOLDS (`ansi::cast_type_name`): a struct that holds one type twice a level is as many
/// records as it has levels and, at a dialect that spells a struct's fields, a name twice as long a level. Main's
/// Java ends in `java.lang.OutOfMemoryError` where the name is longer than a Java array; here the name is refused
/// in the writer's cap's words once it is longer than that, and never before (the limit lowered for this thread: the
/// real one is 2 GiB of text a case).
#[test]
fn a_type_name_longer_than_a_java_string_is_refused_as_the_writers_cap_refuses() {
    use lite_sql::{Scalar, SqlType, StructField};
    use std::sync::Arc;
    let doubled = |levels: usize| {
        let mut t = SqlType::Scalar(Scalar::Bigint);
        for _ in 0..levels {
            let fields: Vec<StructField> =
                ["f", "g"].iter().map(|n| StructField { name: (*n).to_owned(), r#type: t.clone() }).collect();
            t = SqlType::Struct { fields: Arc::from(fields) };
        }
        t
    };
    let d = crate::clickhouse::ClickHouse::default();
    // unbounded by the thread's limit: the names as they always were
    let two = crate::ansi::cast_type_name(&d, &doubled(2)).unwrap();
    let ten = crate::ansi::cast_type_name(&d, &doubled(10)).unwrap();
    assert!(ten.len() > 512 * two.len() / 2, "twice as long a level: {} and {}", two.len(), ten.len());
    crate::ansi::TYPE_NAME_MOST.with(|m| m.set(Some(ten.len())));
    // a name of exactly the limit is answered, the same text
    assert_eq!(crate::ansi::cast_type_name(&d, &doubled(10)).unwrap(), ten);
    // one level more, and 40 and 200 levels (2^200 type objects written in place): refused, in bounded work
    let started = std::time::Instant::now();
    for levels in [11, 40, 200] {
        let refused = crate::ansi::cast_type_name(&d, &doubled(levels)).unwrap_err();
        assert_eq!(refused.class, Refusal::OUT_OF_MEMORY, "{levels} levels");
        assert_eq!(
            refused.message,
            crate::writer::text_past_the_cap(ten.len(), false).message,
            "{levels} levels"
        );
    }
    assert!(started.elapsed().as_secs() < 20, "refused when the first name is past the limit");
    crate::ansi::TYPE_NAME_MOST.with(|m| m.set(None));
    // chars, not bytes: a name of more UTF-8 bytes than the limit and no more chars is a name
    let name = "é".repeat(8);
    assert_eq!(crate::ansi::type_name_within(name.clone(), 8).unwrap(), name);
    let refused = crate::ansi::type_name_within("ā".repeat(9), 8).unwrap_err();
    assert_eq!(refused.message, crate::writer::text_past_the_cap(8, true).message);
    // A NAME THAT IS A CONSTANT IS SPELLED ONCE A SHARED TYPE (`ansi::struct_name`): Snowflake's `OBJECT` over 40 and
    // 200 doubling levels, each field's own name still asked (its refusals), in as many spellings as there are types
    let started = std::time::Instant::now();
    let snowflake = crate::snowflake::Snowflake::default();
    for levels in [2, 10, 40, 200] {
        assert_eq!(crate::ansi::cast_type_name(&snowflake, &doubled(levels)).unwrap(), "OBJECT", "{levels} levels");
    }
    // and a name spelled in full is the same text held or not (10 levels are 1,023 struct types, held from the 65th)
    let mut by_hand = crate::ansi::cast_type_name(&d, &SqlType::Scalar(Scalar::Bigint)).unwrap();
    for _ in 0..10 {
        let field = if by_hand.starts_with("Tuple(") { format!("Variant({by_hand})") } else { by_hand.clone() };
        by_hand = format!("Tuple(\"f\" {field}, \"g\" {field})");
    }
    assert!(ten == by_hand, "the held names are the spelled ones: {} and {} chars", ten.len(), by_hand.len());
    assert!(started.elapsed().as_secs() < 20, "spelled once a shared type");

    // THE TYPE'S TEXT IN A REFUSAL'S MESSAGE (`java::sql_type_text`, Java's `toString`): the same text as ever under
    // the limit; past it the text is cut, the thread marked, and a further text empty until the mark is taken (the
    // seam takes it and ends the call with the cap's refusal)
    let text = crate::java::sql_type_text(&doubled(2));
    assert_eq!(
        text,
        "Struct[fields=[Field[name=f, type=Struct[fields=[Field[name=f, type=BIGINT], Field[name=g, type=BIGINT]]]], \
         Field[name=g, type=Struct[fields=[Field[name=f, type=BIGINT], Field[name=g, type=BIGINT]]]]]]"
    );
    assert_eq!(crate::java::text_past_taken(), None);
    let ten = crate::java::sql_type_text(&doubled(10));
    crate::java::TYPE_TEXT_MOST.with(|m| m.set(Some(ten.len())));
    assert_eq!(crate::java::sql_type_text(&doubled(10)), ten);
    assert_eq!(crate::java::text_past_taken(), None);
    let started = std::time::Instant::now();
    for levels in [11, 40, 200] {
        let cut = crate::java::sql_type_text(&doubled(levels));
        assert!(cut.len() > ten.len() && cut.len() < ten.len() + 64, "{levels} levels: cut at the limit: {}", cut.len());
        assert_eq!(crate::java::sql_type_text(&doubled(levels)), "", "{levels} levels: empty while marked");
        assert_eq!(crate::java::text_past_taken(), Some(false), "{levels} levels");
        assert_eq!(crate::java::text_past_taken(), None);
    }
    assert!(started.elapsed().as_secs() < 20, "cut when the text is past the limit");
    crate::java::TYPE_TEXT_MOST.with(|m| m.set(None));
}
