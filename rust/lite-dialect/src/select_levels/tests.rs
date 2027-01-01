// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! main's select passes held to the cases of main's own tests (SelectLayersTest, ProjectionWrapsFoldTest at
//! `4dfbb5b76`; retired with the Java passes in stage A, 2026-11-23): each pass called on its own, its levels and names
//! read back, and a pass that keeps its input answering it as it was.

use super::{BareLabel, ProjectionWrapsFold, Queried, SelectLayers, SelectMerge};
use crate::build::{self, call, int_lit};
use crate::rewriter::{Rw, SqlRewriter, rewrite};
use crate::shared_relations::{AliasPrefix, SharedRelationsInPlace};
use crate::{DuckDb, H2, SqlDialect};
use lite_sql::{
    AggFn, Column, Cte, JoinKind, NameQuoting, Origin, Projection, SortKey, SqlAgg, SqlExpr, SqlFn, SqlQuery,
    SqlSelect, SqlSource, TypeFact,
};

fn prices() -> SqlSource {
    SqlSource::Table {
        name: "PRICES".into(),
        alias: "t0".into(),
        outputs: Vec::new(),
        call: false,
        stored_types: Vec::new(),
        quoting: NameQuoting::default(),
    }
}

/// A column of the table (`t0`, physical) or of a level below (derived), untyped.
fn col(table: &str, name: &str) -> SqlExpr {
    SqlExpr::Column(Column {
        table: Some(table.into()),
        name: name.into(),
        r#type: TypeFact::Unknown,
        origin: Some(if table == "t0" {
            Origin::Physical
        } else {
            Origin::Derived
        }),
    })
}

fn r#as(e: SqlExpr, name: &str) -> Projection {
    build::projection(e, Some(name.into()), None).unwrap()
}

fn level(from: SqlSource, ps: Vec<Projection>) -> SqlSelect {
    build::with_projections(build::star_of(from).unwrap(), ps).unwrap()
}

fn below(s: SqlSelect, alias: &str) -> SqlSource {
    build::subselect(build::query(s), alias, None)
}

fn avg(x: SqlExpr) -> SqlAgg {
    SqlAgg::Reducer(build::reducer(AggFn::Avg, vec![x], false, Vec::new()))
}

/// `fn OVER (PARTITION BY SYMBOL ORDER BY DAY)` over `table`.
fn over(table: &str, f: SqlAgg) -> SqlExpr {
    build::window_call(
        f,
        vec![col(table, "SYMBOL")],
        vec![SortKey {
            expr: col(table, "DAY"),
            ascending: true,
            null_order: None,
            output_name: None,
        }],
        None,
    )
}

/// The levels of `q`, top down.
fn levels(q: &SqlQuery) -> Vec<&SqlSelect> {
    let SqlQuery::Select(top) = q else {
        panic!("a select: {q:?}")
    };
    let mut s: &SqlSelect = top;
    let mut out = Vec::new();
    loop {
        out.push(s);
        match &s.from {
            SqlSource::Subselect { inner, .. } => match inner.as_ref() {
                SqlQuery::Select(next) => s = next,
                other => panic!("a level of a select: {other:?}"),
            },
            _ => return out,
        }
    }
}

fn names(s: &SqlSelect) -> Vec<String> {
    s.projections
        .iter()
        .map(|p| {
            p.alias.clone().unwrap_or_else(|| match &p.expr {
                SqlExpr::Column(c) => c.name.clone(),
                other => panic!("an unnamed projection {other:?}"),
            })
        })
        .collect()
}

fn layers(q: SqlSelect) -> Rw<SqlQuery> {
    rewrite(&mut SelectLayers::new(BareLabel::AsWritten), build::query(q)).unwrap()
}

/// Three levels: a running mean of CLOSE, its double, and the same running mean again beside the double.
fn two_words() -> SqlSelect {
    let l1 = level(
        prices(),
        vec![
            r#as(col("t0", "SYMBOL"), "SYMBOL"),
            r#as(col("t0", "DAY"), "DAY"),
            r#as(col("t0", "CLOSE"), "CLOSE"),
            r#as(over("t0", avg(col("t0", "CLOSE"))), "a"),
        ],
    );
    let l2 = level(
        below(l1, "t1"),
        vec![
            r#as(col("t1", "SYMBOL"), "SYMBOL"),
            r#as(col("t1", "DAY"), "DAY"),
            r#as(col("t1", "CLOSE"), "CLOSE"),
            r#as(call(SqlFn::Times, vec![col("t1", "a"), int_lit(2)]), "b"),
        ],
    );
    level(
        below(l2, "t2"),
        vec![
            r#as(col("t2", "SYMBOL"), "SYMBOL"),
            r#as(col("t2", "DAY"), "DAY"),
            r#as(col("t2", "b"), "b"),
            r#as(over("t2", avg(col("t2", "CLOSE"))), "c"),
        ],
    )
}

#[test]
fn two_words_identical_windows_are_one_window_at_the_lowest_level() {
    let out = layers(two_words());
    assert!(out.is_new());
    let ls = levels(out.get());
    assert_eq!(
        ls.len(),
        2,
        "the mean at the first level, the double and the mean read at the second"
    );
    assert_eq!(
        names(ls[0]),
        ["SYMBOL", "DAY", "b", "c"],
        "the top's columns, in its order, under its names"
    );
    let sql = DuckDb::new().render(out.into_inner()).unwrap();
    assert_eq!(sql.matches("AVG(").count(), 1, "one window: {sql}");
}

#[test]
fn a_ranking_functions_arguments_are_its_reads() {
    // LAG's arguments are no child of its window's: read as any value's, the lag one level above the mean its argument
    // doubles
    let l1 = level(
        prices(),
        vec![
            r#as(col("t0", "SYMBOL"), "SYMBOL"),
            r#as(col("t0", "DAY"), "DAY"),
            r#as(over("t0", avg(col("t0", "CLOSE"))), "a"),
        ],
    );
    let l2 = level(
        below(l1, "t1"),
        vec![
            r#as(col("t1", "SYMBOL"), "SYMBOL"),
            r#as(col("t1", "DAY"), "DAY"),
            r#as(call(SqlFn::Times, vec![col("t1", "a"), int_lit(2)]), "b"),
        ],
    );
    let lag = SqlAgg::RankingFn {
        r#fn: AggFn::Lag,
        args: vec![col("t2", "b"), int_lit(1)],
    };
    let l3 = level(
        below(l2, "t2"),
        vec![
            r#as(col("t2", "SYMBOL"), "SYMBOL"),
            r#as(col("t2", "DAY"), "DAY"),
            r#as(over("t2", lag), "l"),
        ],
    );
    let l4 = level(
        below(l3, "t3"),
        vec![
            r#as(col("t3", "SYMBOL"), "SYMBOL"),
            r#as(col("t3", "DAY"), "DAY"),
            r#as(call(SqlFn::Plus, vec![col("t3", "l"), int_lit(1)]), "m"),
        ],
    );
    assert_eq!(
        levels(layers(l4).get()).len(),
        3,
        "the mean; the lag of its double; the lag's sum"
    );
}

#[test]
fn a_chain_of_row_values_alone_is_the_lowerings_and_a_level_that_cuts_or_filters_ends_the_chain() {
    let l1 = level(
        prices(),
        vec![
            r#as(col("t0", "SYMBOL"), "SYMBOL"),
            r#as(call(SqlFn::Plus, vec![col("t0", "CLOSE"), col("t0", "CLOSE")]), "x"),
        ],
    );
    let l2 = level(
        below(l1, "t1"),
        vec![
            r#as(col("t1", "SYMBOL"), "SYMBOL"),
            r#as(call(SqlFn::Plus, vec![col("t1", "x"), col("t1", "x")]), "y"),
        ],
    );
    assert!(!layers(l2).is_new(), "no window: its input");
    let windowed = level(
        prices(),
        vec![
            r#as(col("t0", "SYMBOL"), "SYMBOL"),
            r#as(col("t0", "DAY"), "DAY"),
            r#as(over("t0", avg(col("t0", "CLOSE"))), "a"),
        ],
    );
    let cut = build::with_limit(windowed.clone(), Some(5)).unwrap();
    let mean = |from| {
        level(
            from,
            vec![
                r#as(col("t1", "SYMBOL"), "SYMBOL"),
                r#as(over("t1", avg(col("t1", "a"))), "aa"),
            ],
        )
    };
    assert!(
        !layers(mean(below(cut, "t1"))).is_new(),
        "a LIMIT's rows are its level's own"
    );
    let filtered = build::with_where(
        mean(below(windowed, "t1")),
        Some(call(SqlFn::Greater, vec![col("t1", "a"), int_lit(1)])),
    )
    .unwrap();
    assert!(!layers(filtered).is_new(), "a filter over a window's value is a level");
}

#[test]
fn a_random_draw_is_a_value_of_its_own_level() {
    for draw in [SqlFn::Random, SqlFn::Guid] {
        let l1 = level(
            prices(),
            vec![
                r#as(col("t0", "SYMBOL"), "SYMBOL"),
                r#as(col("t0", "DAY"), "DAY"),
                r#as(call(draw, Vec::new()), "r"),
                r#as(col("t0", "CLOSE"), "CLOSE"),
            ],
        );
        let l2 = level(
            below(l1, "t1"),
            vec![
                r#as(col("t1", "r"), "a"),
                r#as(col("t1", "r"), "b"),
                r#as(over("t1", avg(col("t1", "CLOSE"))), "s"),
            ],
        );
        assert!(!layers(l2).is_new(), "{draw:?}: its draw a column of its own level");
    }
}

/// `SELECT SYMBOL, CLOSE FROM PRICES WHERE CLOSE > CLOSE`, and a wrap renaming SYMBOL.
fn wrap(inner: SqlSelect) -> SqlSelect {
    level(
        below(inner, "t1"),
        vec![
            build::projection(col("t1", "SYMBOL"), Some("S".into()), None).unwrap(),
            build::projection(col("t1", "CLOSE"), None, None).unwrap(),
        ],
    )
}

fn inner() -> SqlSelect {
    let s = level(
        prices(),
        vec![
            build::projection(col("t0", "SYMBOL"), None, None).unwrap(),
            build::projection(col("t0", "CLOSE"), None, None).unwrap(),
        ],
    );
    build::with_where(
        s,
        Some(call(SqlFn::Greater, vec![col("t0", "CLOSE"), col("t0", "CLOSE")])),
    )
    .unwrap()
}

fn fold(s: SqlSelect) -> Rw<SqlQuery> {
    rewrite(&mut ProjectionWrapsFold::new(BareLabel::AsWritten), build::query(s)).unwrap()
}

#[test]
fn a_rename_of_a_subselects_columns_is_that_subselect_under_the_new_names() {
    let out = fold(wrap(inner()));
    let SqlQuery::Select(s) = out.get() else { panic!() };
    assert_eq!(s.from, prices(), "one level: the subselect's own source");
    assert_eq!(s.r#where, inner().r#where, "its condition kept");
    assert_eq!(names(s), ["S", "CLOSE"]);
    assert_eq!(s.projections[0].expr, col("t0", "SYMBOL"), "the subselect's expression");
    // H2 writes the wrap as one select
    let sql = H2::new().render(build::query(wrap(inner()))).unwrap();
    assert_eq!(sql.matches("SELECT").count(), 1, "{sql}");
}

#[test]
fn a_wrap_that_filters_or_dedups_or_a_subselect_that_orders_or_cuts_is_kept() {
    let filtered = build::with_where(
        wrap(inner()),
        Some(call(SqlFn::Greater, vec![col("t1", "CLOSE"), col("t1", "CLOSE")])),
    )
    .unwrap();
    assert!(!fold(filtered).is_new(), "a filter over the subselect's rows");
    assert!(
        !fold(wrap(build::with_distinct(inner()).unwrap())).is_new(),
        "a narrowed DISTINCT is other rows"
    );
    let cut = build::with_limit(build::with_where(inner(), None).unwrap(), Some(5)).unwrap();
    assert!(!fold(wrap(cut)).is_new(), "a LIMIT's rows are the subselect's own");
}

#[test]
fn a_computed_value_read_twice_or_an_unread_row_maker_is_kept() {
    let random_inner = level(
        prices(),
        vec![
            r#as(call(SqlFn::Random, Vec::new()), "R"),
            build::projection(col("t0", "CLOSE"), None, None).unwrap(),
        ],
    );
    let read_twice = level(
        below(random_inner, "t1"),
        vec![r#as(col("t1", "R"), "R"), r#as(col("t1", "R"), "R2")],
    );
    assert!(!fold(read_twice).is_new(), "a draw read twice");
    let flat_inner = level(
        prices(),
        vec![
            build::projection(col("t0", "SYMBOL"), None, None).unwrap(),
            r#as(call(SqlFn::Unnest, vec![col("t0", "CLOSE")]), "E"),
        ],
    );
    let unread = level(
        below(flat_inner, "t1"),
        vec![build::projection(col("t1", "SYMBOL"), None, None).unwrap()],
    );
    assert!(!fold(unread).is_new(), "an unread UNNEST keeps its rows");
}

#[test]
fn a_select_merged_keeps_a_table_columns_alias_where_its_database_labels_it_otherwise() {
    // H2 labels a bare `SYMBOL` as `SYMBOL` (upper case): its alias `SYMBOL` goes; Postgres labels it `symbol`: it
    // stays
    let s = level(
        below(inner(), "t1"),
        vec![r#as(col("t1", "SYMBOL"), "SYMBOL"), r#as(col("t1", "CLOSE"), "c")],
    );
    let merged = |bare| rewrite(&mut SelectMerge::new(bare, Queried::InPlace), build::query(s.clone())).unwrap();
    let upper = merged(BareLabel::Upper);
    let SqlQuery::Select(u) = upper.get() else { panic!() };
    assert_eq!(u.from, prices());
    assert_eq!(u.projections[0].alias, None);
    let lower = merged(BareLabel::Lower);
    let SqlQuery::Select(l) = lower.get() else { panic!() };
    assert_eq!(l.projections[0].alias.as_deref(), Some("SYMBOL"));
    assert_eq!(l.projections[1].alias.as_deref(), Some("c"));
}

#[test]
fn a_shared_relation_is_written_at_each_read_its_aliases_prefixed() {
    let shared = level(prices(), vec![r#as(col("t0", "SYMBOL"), "SYMBOL")]);
    let outs = shared.outputs.clone();
    let read = |alias: &str| SqlSource::Cte {
        name: "__let0".into(),
        alias: alias.into(),
        outputs: outs.clone(),
    };
    let joined = build::join(read("a"), read("b"), JoinKind::Cross, None).unwrap();
    let body = build::query(build::star_of(joined).unwrap());
    let q = SqlQuery::With(
        build::with(
            vec![Cte {
                name: "__let0".into(),
                query: build::query(shared.clone()),
                materialized: false,
            }],
            body,
            false,
        )
        .unwrap(),
    );
    let out = SharedRelationsInPlace::all().rewrite_root(q).unwrap();
    let SqlQuery::Select(s) = &out else {
        panic!("the WITH gone: {out:?}")
    };
    let SqlSource::Join { left, right, .. } = &s.from else {
        panic!()
    };
    for (side, alias, prefix) in [(left, "a", "s0_"), (right, "b", "s1_")] {
        let SqlSource::Subselect { inner, alias: a, .. } = side.as_ref() else {
            panic!()
        };
        assert_eq!(a, alias, "the read's alias");
        assert_eq!(
            inner.as_ref(),
            &AliasPrefix::apply(prefix, build::query(shared.clone())).unwrap(),
            "the copy's own aliases prefixed"
        );
    }
    // a statement's own common table expression stays
    let own = SqlQuery::With(
        build::with(
            vec![Cte {
                name: "own".into(),
                query: build::query(shared),
                materialized: false,
            }],
            build::query(build::star_of(read("z")).unwrap()),
            false,
        )
        .unwrap(),
    );
    assert_eq!(SharedRelationsInPlace::all().rewrite_root(own.clone()).unwrap(), own);
}

// ---- main's SelectMergeQueriedOperandsTest (e201769df3, merged 2026-11-30): a window read through a list operation

/// A typed column of `table`: the table's (physical) or a level's below (derived).
fn typed(table: &str, name: &str, t: lite_sql::Scalar) -> SqlExpr {
    SqlExpr::Column(Column {
        table: Some(table.into()),
        name: name.into(),
        r#type: TypeFact::Typed {
            r#type: lite_sql::SqlType::Scalar(t),
            nullable: true,
        },
        origin: Some(if table == "t0" {
            Origin::Physical
        } else {
            Origin::Derived
        }),
    })
}

/// `length(reverse(sort(split(w, ':'))))` over a select whose `w` is a group's names joined by a window (or the name
/// itself where `windowed` is false): the shape of PCT's testExtendJoinStringOnNull, as the lowering makes it.
fn read_through_a_list(windowed: bool) -> SqlQuery {
    use lite_sql::Scalar::{Bigint, Varchar};
    let grp = typed("t0", "grp", Bigint);
    let name = typed("t0", "name", Varchar);
    let w = if windowed {
        build::window_call(
            SqlAgg::Reducer(build::reducer(
                AggFn::StringAgg,
                vec![name, build::string_lit(":")],
                false,
                Vec::new(),
            )),
            vec![grp.clone()],
            Vec::new(),
            None,
        )
    } else {
        name
    };
    let below = build::select(SqlSelect {
        projections: vec![
            build::projection(grp, Some("grp".into()), None).unwrap(),
            build::projection(
                w,
                Some("w".into()),
                Some(build::output_col("w", lite_sql::SqlType::Scalar(Varchar), true)),
            )
            .unwrap(),
        ],
        ..build::star_of(prices()).unwrap()
    })
    .unwrap();
    let read = typed("t1", "w", Varchar);
    let sorted = call(
        SqlFn::ListSort,
        vec![call(SqlFn::Split, vec![read, build::string_lit(":")])],
    );
    let joined = call(SqlFn::Length, vec![call(SqlFn::ListReverse, vec![sorted])]);
    let mut top = build::star_of(build::subselect(build::query(below), "t1", None)).unwrap();
    top.projections = vec![
        build::projection(typed("t1", "grp", Bigint), Some("grp".into()), None).unwrap(),
        build::projection(joined, Some("n".into()), None).unwrap(),
    ];
    build::query(build::select(top).unwrap())
}

fn from_of(q: &SqlQuery) -> &SqlSource {
    let SqlQuery::Select(s) = q else { panic!("a select") };
    &s.from
}

#[test]
fn a_window_read_through_a_list_operation_stays_a_level_where_the_list_is_a_query() {
    let q = read_through_a_list(true);
    let sqlite = Queried::By(crate::sqlite::OPERANDS_IN_A_QUERY);
    let postgres = Queried::By(crate::postgres::OPERANDS_IN_A_QUERY);
    for (bare, queried) in [(BareLabel::AsWritten, sqlite), (BareLabel::Lower, postgres)] {
        let out = SelectMerge::new(bare, queried).rewrite_root(q.clone()).unwrap();
        assert!(
            matches!(from_of(&out), SqlSource::Subselect { .. }),
            "the window's level kept: {out:?}"
        );
    }
    // DuckDB writes the list operations in place: the window merged into its reader, one level
    let merged = SelectMerge::new(BareLabel::AsWritten, Queried::InPlace)
        .rewrite_root(q)
        .unwrap();
    assert!(
        matches!(from_of(&merged), SqlSource::Table { .. }),
        "DuckDB's one level: {merged:?}"
    );
    // the same select's plain column (no level's value) still merges on SQLite
    let plain = SelectMerge::new(BareLabel::AsWritten, sqlite)
        .rewrite_root(read_through_a_list(false))
        .unwrap();
    assert!(
        matches!(from_of(&plain), SqlSource::Table { .. }),
        "a row's value merges: {plain:?}"
    );
}

#[test]
fn every_operation_a_dialect_writes_as_a_query_is_one_of_main_s_functions() {
    for name in crate::sqlite::OPERANDS_IN_A_QUERY
        .iter()
        .chain(crate::postgres::OPERANDS_IN_A_QUERY)
    {
        assert!(SqlFn::from_name(name).is_some(), "{name} is no SqlFn");
    }
}

// ---- main's #289 (merged 2026-12-16 at `5947f98e7b`): SelectLayersTest's five new cases, each built as main's test
// builds it, its structural asserts held and its DuckDB text main's exactly (main's jars at the stage's snapshot, the
// dialect helper's arms/slt/slt8.txt); main's executed answers over its small PRICES are not held here (no database in
// these units: the dialect helper's retired_rows.md)

/// `CASE WHEN t.n > 100 THEN <raise> ELSE otherwise END` (main's `check`): the #TS library's check once a line.
fn check(table: &str, otherwise: SqlExpr) -> SqlExpr {
    checked(call(SqlFn::Greater, vec![col(table, "n"), int_lit(100)]), otherwise)
}

fn checked(condition: SqlExpr, otherwise: SqlExpr) -> SqlExpr {
    let raise = call(
        SqlFn::Error,
        vec![SqlExpr::RaiseText {
            kind: lite_sql::RaiseKind::DivideByZero,
            operands: Vec::new(),
            among: Default::default(),
        }],
    );
    build::case_reason(
        vec![lite_sql::When { condition, then: raise }],
        Some(otherwise),
        lite_sql::Reason::Raise,
    )
}

/// main's `checkedWords`: a running count and mean of CLOSE; the mean's double, under WHERE `where`; the mean again.
fn checked_words(r#where: SqlExpr) -> SqlSelect {
    let count = SqlAgg::Reducer(build::reducer(
        AggFn::Count,
        vec![col("t0", "CLOSE")],
        false,
        Vec::new(),
    ));
    let l1 = level(
        prices(),
        vec![
            r#as(col("t0", "SYMBOL"), "SYMBOL"),
            r#as(col("t0", "DAY"), "DAY"),
            r#as(col("t0", "CLOSE"), "CLOSE"),
            r#as(over("t0", count), "n"),
            r#as(over("t0", avg(col("t0", "CLOSE"))), "a"),
        ],
    );
    let l2 = build::with_where(
        level(
            below(l1, "t1"),
            vec![
                r#as(col("t1", "SYMBOL"), "SYMBOL"),
                r#as(col("t1", "DAY"), "DAY"),
                r#as(col("t1", "CLOSE"), "CLOSE"),
                r#as(call(SqlFn::Times, vec![col("t1", "a"), int_lit(2)]), "b"),
            ],
        ),
        Some(r#where),
    )
    .unwrap();
    level(
        below(l2, "t2"),
        vec![
            r#as(col("t2", "SYMBOL"), "SYMBOL"),
            r#as(col("t2", "DAY"), "DAY"),
            r#as(col("t2", "b"), "b"),
            r#as(over("t2", avg(col("t2", "CLOSE"))), "c"),
        ],
    )
}

/// main's two levels under the checked tops: SYMBOL, DAY, CLOSE, a running mean `a`; its double `b`.
fn mean_and_double() -> SqlSelect {
    let l1 = level(
        prices(),
        vec![
            r#as(col("t0", "SYMBOL"), "SYMBOL"),
            r#as(col("t0", "DAY"), "DAY"),
            r#as(col("t0", "CLOSE"), "CLOSE"),
            r#as(over("t0", avg(col("t0", "CLOSE"))), "a"),
        ],
    );
    level(
        below(l1, "t1"),
        vec![
            r#as(col("t1", "SYMBOL"), "SYMBOL"),
            r#as(col("t1", "DAY"), "DAY"),
            r#as(col("t1", "CLOSE"), "CLOSE"),
            r#as(call(SqlFn::Times, vec![col("t1", "a"), int_lit(2)]), "b"),
        ],
    )
}

/// The check of main's checked tops: each (SYMBOL, DAY)'s count of rows past 100 raises.
fn checked_count() -> SqlExpr {
    let count = build::window_call(
        SqlAgg::Reducer(build::reducer(
            AggFn::Count,
            vec![col("t2", "CLOSE")],
            false,
            Vec::new(),
        )),
        vec![col("t2", "SYMBOL"), col("t2", "DAY")],
        Vec::new(),
        None,
    );
    checked(call(SqlFn::Greater, vec![count, int_lit(100)]), build::bool_lit(true))
}

/// The top over `below` as `t2`: its SYMBOL, DAY and b, under QUALIFY `qualify`, ordered by `order`.
fn checked_top(below_: SqlSelect, qualify: SqlExpr, order: Vec<SortKey>) -> SqlSelect {
    let top = level(
        below(below_, "t2"),
        vec![
            r#as(col("t2", "SYMBOL"), "SYMBOL"),
            r#as(col("t2", "DAY"), "DAY"),
            r#as(col("t2", "b"), "b"),
        ],
    );
    build::with_order_by(build::with_qualify(top, Some(qualify)).unwrap(), order).unwrap()
}

fn by_day() -> Vec<SortKey> {
    vec![SortKey {
        expr: col("t2", "DAY"),
        ascending: true,
        null_order: None,
        output_name: None,
    }]
}

/// The `error(...)` DuckDB writes for the checks' raise (its kind's code after the FS byte main's raise message opens
/// with).
const RAISE: &str = "error(chr(31) || ('\u{1c}LG#1') || chr(31))";

#[test]
fn a_where_that_only_checks_is_read_through_and_written_again_as_a_where() {
    // the plan's step C2: a WHERE each of whose conjuncts is TRUE or a raise keeps every row, so the chain reads
    // through it -- the two means are one window -- and the check is written again as a WHERE of the level its reads
    // allow, never a column, once
    let out = layers(checked_words(check("t1", build::bool_lit(true))));
    assert!(out.is_new());
    let ls = levels(out.get());
    assert_eq!(
        ls.len(),
        2,
        "the count and the mean at the first level, the check over them at the second"
    );
    assert!(
        ls[0].r#where.is_some() && ls[1].r#where.is_none(),
        "the check a WHERE of the second"
    );
    for level in &ls {
        for p in &level.projections {
            assert!(
                !matches!(p.expr, SqlExpr::Case { .. }),
                "no column is the check: {:?}",
                p.alias
            );
        }
    }
    let sql = DuckDb::new().render(out.into_inner()).unwrap();
    assert_eq!(sql.matches("AVG(").count(), 1, "one window: {sql}");
    assert_eq!(sql.matches("> 100").count(), 1, "the check once: {sql}");
    assert_eq!(
        sql,
        format!(
            "SELECT t1.SYMBOL AS SYMBOL, t1.DAY AS DAY, t1.a * 2 AS b, t1.a AS c\nFROM (\n  SELECT t0.SYMBOL AS SYMBOL, \
             t0.DAY AS DAY, COUNT(t0.CLOSE) OVER (PARTITION BY t0.SYMBOL ORDER BY t0.DAY NULLS LAST) AS n, \
             AVG(t0.CLOSE) OVER (PARTITION BY t0.SYMBOL ORDER BY t0.DAY NULLS LAST) AS a\n  FROM PRICES AS t0\n) AS \
             t1\nWHERE CASE WHEN t1.n > 100 THEN {RAISE} ELSE TRUE END"
        )
    );
}

#[test]
fn a_qualify_that_only_checks_at_the_top_is_written_where_its_reads_are() {
    // the outermost word's check: a QUALIFY of the statement's top whose window counts each date's rows -- written
    // again as a WHERE over that count, computed at the level of the columns it partitions by, never a window over the
    // whole statement; its ORDER BY kept, by the column it sorts by
    let out = layers(checked_top(mean_and_double(), checked_count(), by_day()));
    assert!(out.is_new());
    let ls = levels(out.get());
    assert!(ls.iter().all(|l| l.qualify.is_none()), "no QUALIFY");
    assert!(ls.iter().any(|l| l.r#where.is_some()), "the check a WHERE");
    assert_eq!(ls[0].order_by.len(), 1, "the ORDER BY kept");
    let sql = DuckDb::new().render(out.into_inner()).unwrap();
    assert_eq!(sql.matches("> 100").count(), 1, "the check once: {sql}");
    let count = sql.find("COUNT(").unwrap();
    assert!(
        count > sql.find("FROM (").unwrap() && count < sql.find("> 100").unwrap(),
        "the count a column of the level below the check: {sql}"
    );
    assert_eq!(
        sql,
        format!(
            "SELECT t1.SYMBOL AS SYMBOL, t1.DAY AS DAY, t1.a * 2 AS b\nFROM (\n  SELECT t0.SYMBOL AS SYMBOL, t0.DAY AS \
             DAY, AVG(t0.CLOSE) OVER (PARTITION BY t0.SYMBOL ORDER BY t0.DAY NULLS LAST) AS a, COUNT(t0.CLOSE) OVER \
             (PARTITION BY t0.SYMBOL, t0.DAY) AS lv_5\n  FROM PRICES AS t0\n) AS t1\nWHERE CASE WHEN t1.lv_5 > 100 THEN \
             {RAISE} ELSE TRUE END\nORDER BY t1.DAY NULLS LAST"
        )
    );
}

#[test]
fn a_top_qualifys_filter_stays_above_every_window_its_check_goes_where_its_reads_are() {
    // the answer's own filter beside the check in the top's QUALIFY: the check written where its reads are, the filter
    // the top's, a WHERE above every window -- it drops rows the windows below read
    let kept = call(SqlFn::Greater, vec![col("t2", "b"), int_lit(30)]);
    let qualify = call(SqlFn::And, vec![checked_count(), kept]);
    let out = layers(checked_top(mean_and_double(), qualify, by_day()));
    assert!(out.is_new());
    assert!(levels(out.get()).iter().all(|l| l.qualify.is_none()), "no QUALIFY");
    let sql = DuckDb::new().render(out.into_inner()).unwrap();
    assert_eq!(sql.matches("> 100").count(), 1, "the check once: {sql}");
    assert!(
        sql.rfind("> 30").unwrap() > sql.rfind("AVG(").unwrap(),
        "the filter above the window: {sql}"
    );
    assert_eq!(
        sql,
        format!(
            "SELECT t1.SYMBOL AS SYMBOL, t1.DAY AS DAY, t1.a * 2 AS b\nFROM (\n  SELECT t0.SYMBOL AS SYMBOL, t0.DAY AS \
             DAY, AVG(t0.CLOSE) OVER (PARTITION BY t0.SYMBOL ORDER BY t0.DAY NULLS LAST) AS a, COUNT(t0.CLOSE) OVER \
             (PARTITION BY t0.SYMBOL, t0.DAY) AS lv_5\n  FROM PRICES AS t0\n) AS t1\nWHERE CASE WHEN t1.lv_5 > 100 THEN \
             {RAISE} ELSE TRUE END AND t1.a * 2 > 30\nORDER BY t1.DAY NULLS LAST"
        )
    );
}

#[test]
fn a_top_filter_that_is_a_column_is_read_as_the_column() {
    // a Boolean column read as the answer's filter beside the check (#289's third audit): read as the column the chain
    // carries up, never its expression written again at the top -- the bottom's t0.FLAG is out of scope there, and a
    // window's call is no WHERE's
    let flag_all = build::window_call(
        SqlAgg::Reducer(build::reducer(
            AggFn::BoolAnd,
            vec![col("t0", "FLAG")],
            false,
            Vec::new(),
        )),
        vec![col("t0", "SYMBOL")],
        Vec::new(),
        None,
    );
    let l1 = level(
        prices(),
        vec![
            r#as(col("t0", "SYMBOL"), "SYMBOL"),
            r#as(col("t0", "DAY"), "DAY"),
            r#as(col("t0", "CLOSE"), "CLOSE"),
            r#as(col("t0", "FLAG"), "FLAG"),
            r#as(flag_all, "w"),
            r#as(over("t0", avg(col("t0", "CLOSE"))), "a"),
        ],
    );
    let l2 = level(
        below(l1, "t1"),
        vec![
            r#as(col("t1", "SYMBOL"), "SYMBOL"),
            r#as(col("t1", "DAY"), "DAY"),
            r#as(col("t1", "CLOSE"), "CLOSE"),
            r#as(col("t1", "FLAG"), "FLAG"),
            r#as(col("t1", "w"), "w"),
            r#as(call(SqlFn::Times, vec![col("t1", "a"), int_lit(2)]), "b"),
        ],
    );
    for (flag, carried) in [
        ("FLAG", "t0.FLAG AS FLAG"),
        ("w", "BOOL_AND(t0.FLAG) OVER (PARTITION BY t0.SYMBOL) AS w"),
    ] {
        let qualify = call(SqlFn::And, vec![checked_count(), col("t2", flag)]);
        let out = layers(checked_top(l2.clone(), qualify, Vec::new()));
        assert!(out.is_new());
        assert!(levels(out.get()).iter().all(|l| l.qualify.is_none()), "no QUALIFY");
        let sql = DuckDb::new().render(out.into_inner()).unwrap();
        assert_eq!(sql.matches("> 100").count(), 1, "the check once: {sql}");
        assert_eq!(
            sql.matches("BOOL_AND(").count(),
            usize::from(flag == "w"),
            "the window: {sql}"
        );
        assert_eq!(
            sql,
            format!(
                "SELECT t1.SYMBOL AS SYMBOL, t1.DAY AS DAY, t1.a * 2 AS b\nFROM (\n  SELECT t0.SYMBOL AS SYMBOL, t0.DAY \
                 AS DAY, {carried}, AVG(t0.CLOSE) OVER (PARTITION BY t0.SYMBOL ORDER BY t0.DAY NULLS LAST) AS a, \
                 COUNT(t0.CLOSE) OVER (PARTITION BY t0.SYMBOL, t0.DAY) AS lv_7\n  FROM PRICES AS t0\n) AS t1\nWHERE \
                 CASE WHEN t1.lv_7 > 100 THEN {RAISE} ELSE TRUE END AND t1.{flag}"
            )
        );
    }
}

#[test]
fn a_where_that_can_drop_a_row_ends_the_chain() {
    // a check whose ELSE is FALSE or NULL drops a row: a filter, whose rows are its level's own -- the chain stops
    // there, so the mean above it reads the rows it kept, a window of its own, never the one below
    for (otherwise, spelled) in [(build::bool_lit(false), "FALSE"), (build::null_lit(), "NULL")] {
        let out = layers(checked_words(check("t1", otherwise)));
        let sql = DuckDb::new().render(out.into_inner()).unwrap();
        assert_eq!(sql.matches("AVG(").count(), 2, "ELSE {spelled}, two windows: {sql}");
        assert!(
            sql.find("> 100").unwrap() > sql.rfind("AVG(").unwrap(),
            "the filter under the mean above it: {sql}"
        );
        assert_eq!(
            sql,
            format!(
                "SELECT t1.SYMBOL AS SYMBOL, t1.DAY AS DAY, t1.a * 2 AS b, AVG(t1.CLOSE) OVER (PARTITION BY t1.SYMBOL \
                 ORDER BY t1.DAY NULLS LAST) AS c\nFROM (\n  SELECT t0.SYMBOL AS SYMBOL, t0.DAY AS DAY, t0.CLOSE AS \
                 CLOSE, COUNT(t0.CLOSE) OVER (PARTITION BY t0.SYMBOL ORDER BY t0.DAY NULLS LAST) AS n, AVG(t0.CLOSE) \
                 OVER (PARTITION BY t0.SYMBOL ORDER BY t0.DAY NULLS LAST) AS a\n  FROM PRICES AS t0\n) AS t1\nWHERE \
                 CASE WHEN t1.n > 100 THEN {RAISE} ELSE {spelled} END"
            )
        );
    }
}

/// THE INDEX: a NaN -- unequal to itself, printed alike -- is one key (its bits not read by the hash), a value's
/// expression is found again, and expressions that differ in a variant, a name, a function, a literal or a child
/// are other keys.
#[test]
fn a_nan_is_one_key_and_another_shape_another() {
    let nan = build::float_lit(f64::NAN);
    // (a tree's equality is Java's since lite-sql's `Double` compares by its text: a NaN equals a NaN)
    assert!(nan == nan.clone(), "a NaN equals a NaN, as Java's record equality has it");
    assert_eq!(super::shape_hash(&nan), super::shape_hash(&build::float_lit(-f64::NAN)));
    assert!(super::same_text(&nan, &nan.clone()));
    let one = build::float_lit(1.0);
    assert!(!super::same_text(&nan, &one));
    let mut defs = super::Defs::default();
    let first = defs.def(nan.clone(), false).unwrap();
    assert_eq!(
        defs.def(nan.clone(), false).unwrap(),
        first,
        "the same text is the same value"
    );
    let others = [
        one,
        int_lit(1),
        int_lit(2),
        col("t0", "a"),
        col("t0", "b"),
        col("t1", "a"),
        call(SqlFn::Plus, vec![col("t0", "a"), int_lit(1)]),
        call(SqlFn::Plus, vec![col("t0", "a"), int_lit(2)]),
        call(SqlFn::Minus, vec![col("t0", "a"), int_lit(1)]),
        call(SqlFn::Plus, vec![col("t0", "a"), nan]),
    ];
    let mut ids = vec![first];
    for e in &others {
        let id = defs.def(e.clone(), false).unwrap();
        assert!(!ids.contains(&id), "another expression is another value: {e:?}");
        ids.push(id);
    }
    for (e, id) in others.iter().zip(&ids[1..]) {
        assert_eq!(defs.def(e.clone(), false).unwrap(), *id, "found again: {e:?}");
    }
}
