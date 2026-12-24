// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The twin of main's `SelectMergeQueriedOperandsTest.selectLayersNeverLiftsAWindowUnderAListRead` (its other case
//! at work, `aWindowReadThroughAListOperationStaysALevelWhereTheListIsAQuery`, is
//! `tests::a_window_read_through_a_list_operation_stays_a_level_where_the_list_is_a_query`): `SelectLayers` has no
//! queried rule of its own and never writes a window call into its reader, alone or after SQLite's merge.

use super::{BareLabel, Queried, SelectLayers, SelectMerge};
use crate::build::{self, call, string_lit};
use crate::rewriter::SqlRewriter;
use lite_sql::{
    AggFn, Column, NameQuoting, Origin, Projection, Scalar, SqlAgg, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource,
    SqlType, TypeFact,
};

/// `new SqlSource.Table("T", "t0", List.of(), false, Map.of(), NameQuoting.BARE)`.
fn t() -> SqlSource {
    SqlSource::Table {
        name: "T".to_owned(),
        alias: "t0".to_owned(),
        outputs: Vec::new(),
        call: false,
        stored_types: Vec::new(),
        quoting: NameQuoting::default(),
    }
}

/// Java's `read(alias, name, t)`: a typed nullable column, physical of `t0`, derived of a level above.
fn read(alias: &str, name: &str, t: Scalar) -> SqlExpr {
    SqlExpr::Column(Column {
        table: Some(alias.to_owned()),
        name: name.to_owned(),
        r#type: TypeFact::Typed {
            r#type: SqlType::Scalar(t),
            nullable: true,
        },
        origin: Some(if alias == "t0" {
            Origin::Physical
        } else {
            Origin::Derived
        }),
    })
}

/// `new SqlSelect.Projection(expr, name, null)`.
fn r#as(e: SqlExpr, name: &str) -> Projection {
    build::projection(e, Some(name.to_owned()), None).unwrap()
}

/// `SqlSelect.starOf(from).withProjections(ps)`.
fn level(from: SqlSource, ps: Vec<Projection>) -> SqlSelect {
    build::with_projections(build::star_of(from).unwrap(), ps).unwrap()
}

/// `f(args) OVER (PARTITION BY alias.grp)`.
fn over_grp(alias: &str, f: AggFn, args: Vec<SqlExpr>) -> SqlExpr {
    build::window_call(
        SqlAgg::Reducer(build::reducer(f, args, false, Vec::new())),
        vec![read(alias, "grp", Scalar::Bigint)],
        Vec::new(),
        None,
    )
}

/// `LIST_SORT(SPLIT(w, ':'))`.
fn sorted_split(w: SqlExpr) -> SqlExpr {
    call(SqlFn::ListSort, vec![call(SqlFn::Split, vec![w, string_lit(":")])])
}

/// The window of the chain's first level: a group's names joined.
fn joined_names() -> SqlExpr {
    over_grp(
        "t0",
        AggFn::StringAgg,
        vec![read("t0", "name", Scalar::Varchar), string_lit(":")],
    )
}

/// Java's `windowChainWithAListRead()`: three levels over `T` -- a group's names joined by a window (`w1`); a count
/// over the same partition (`w2`); and the joined names split, sorted and reversed per row (`n`).
fn window_chain_with_a_list_read() -> SqlSelect {
    let l1 = level(
        t(),
        vec![
            r#as(read("t0", "grp", Scalar::Bigint), "grp"),
            r#as(joined_names(), "w1"),
        ],
    );
    let l2 = level(
        build::subselect(build::query(l1), "t1", None),
        vec![
            r#as(read("t1", "grp", Scalar::Bigint), "grp"),
            r#as(read("t1", "w1", Scalar::Varchar), "w1"),
            r#as(
                over_grp("t1", AggFn::Count, vec![read("t1", "grp", Scalar::Bigint)]),
                "w2",
            ),
        ],
    );
    let list_read = call(
        SqlFn::Length,
        vec![call(
            SqlFn::ListReverse,
            vec![sorted_split(read("t2", "w1", Scalar::Varchar))],
        )],
    );
    level(
        build::subselect(build::query(l2), "t2", None),
        vec![
            r#as(read("t2", "grp", Scalar::Bigint), "grp"),
            r#as(list_read, "n"),
            r#as(read("t2", "w2", Scalar::Bigint), "w2"),
        ],
    )
}

/// Java's `levels(q)`: the levels of `q`, top down.
fn levels(q: &SqlQuery) -> Vec<&SqlSelect> {
    let SqlQuery::Select(top) = q else {
        panic!("a select: {q:?}")
    };
    let mut s: &SqlSelect = top;
    let mut out = vec![s];
    while let SqlSource::Subselect { inner, .. } = &s.from {
        let SqlQuery::Select(below) = inner.as_ref() else {
            panic!("a level of a select: {inner:?}")
        };
        s = below;
        out.push(s);
    }
    out
}

/// Java's `underQueries`: each window call under an operation SQLite writes as a query of its own.
fn under_queries(e: &SqlExpr, in_query: bool, out: &mut Vec<SqlExpr>) {
    if in_query && matches!(e, SqlExpr::WindowCall { .. }) {
        out.push(e.clone());
        return;
    }
    let query = in_query
        || matches!(e, SqlExpr::Call { r#fn, .. } if crate::sqlite::OPERANDS_IN_A_QUERY.contains(&r#fn.as_str()));
    for ch in crate::typing::children(e) {
        under_queries(&ch, query, out);
    }
}

/// Java's `windowsUnderSQLiteQueries(q)`.
fn windows_under_sqlite_queries(q: &SqlQuery) -> Vec<SqlExpr> {
    let mut out = Vec::new();
    for s in levels(q) {
        for p in &s.projections {
            under_queries(&p.expr, false, &mut out);
        }
    }
    out
}

/// Twin of main's SelectMergeQueriedOperandsTest.selectLayersNeverLiftsAWindowUnderAListRead: the planted lift is
/// seen and the chain as built holds none; `SelectLayers` alone lays the three levels out as two, no window under a
/// list read; SQLite's merge then `SelectLayers`, in its order, the same.
#[test]
fn select_layers_never_lifts_a_window_under_a_list_read() {
    let chain = build::query(window_chain_with_a_list_read());
    // the check bites: the list read written over the window itself, as a lift would write it
    let l1 = levels(&chain)[2];
    let window = l1.projections[1].expr.clone();
    assert_eq!(window, joined_names());
    let lifted = build::query(level(t(), vec![r#as(sorted_split(window), "n")]));
    assert_eq!(
        windows_under_sqlite_queries(&lifted).len(),
        1,
        "the planted lift is seen"
    );
    assert_eq!(
        windows_under_sqlite_queries(&chain),
        Vec::new(),
        "the chain as the lowering makes it"
    );

    // SelectLayers alone: three levels to two, nothing lifted
    let laid = SelectLayers::new(BareLabel::AsWritten)
        .rewrite_root(chain.clone())
        .unwrap();
    assert_eq!(
        levels(&laid).len(),
        2,
        "SelectLayers laid the chain out again: {laid:?}"
    );
    assert_eq!(
        windows_under_sqlite_queries(&laid),
        Vec::new(),
        "SelectLayers lifted a window under a list read: {laid:?}"
    );

    // SQLite's two passes in its order: the merge keeps the window below the list read, the layout keeps it there
    let merged = SelectMerge::new(BareLabel::AsWritten, Queried::By(crate::sqlite::OPERANDS_IN_A_QUERY))
        .rewrite_root(chain)
        .unwrap();
    let both = SelectLayers::new(BareLabel::AsWritten).rewrite_root(merged).unwrap();
    assert_eq!(
        levels(&both).len(),
        2,
        "the windows' level and the list read's: {both:?}"
    );
    assert_eq!(
        windows_under_sqlite_queries(&both),
        Vec::new(),
        "a window under a list read: {both:?}"
    );
}
