// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! CommonSubexpressions held to its Java (`CommonSubexpressions.java`): a repeated movable node of 40 or more written
//! once, recursively, a lambda's body within itself; what is never moved (a raise, a fresh value, an aggregate's
//! projection, a node naming a lambda's parameter); the walks' and the subqueries' weights; a bind of its own shape
//! movable; and the selects rewritten once per content. (Java-rendered: `mir/sqlite-arms.jsonl` holds it firing on
//! SQLite, the differential its text.)

use super::*;
use crate::rewriter::rewrite;
use lite_sql::AggFn;

fn n() -> SqlExpr {
    build::typed_column(Some("t0"), "n", SqlType::Scalar(Scalar::Bigint), true, Origin::Physical)
}

/// `((n + 1) + 2) ... + k`: 2k + 1 nodes.
fn chain(base: SqlExpr, k: i64) -> SqlExpr {
    (1..=k).fold(base, |x, i| build::call(SqlFn::Plus, vec![x, build::int_lit(i)]))
}

fn times(a: SqlExpr, b: SqlExpr) -> SqlExpr {
    build::call(SqlFn::Times, vec![a, b])
}

fn shared_of(e: &SqlExpr) -> Option<SqlExpr> {
    CommonSubexpressions::new().shared(e).unwrap()
}

/// The bind `e` is: its alias, the expression it writes once, and the expression over it.
fn bind_of(e: &SqlExpr) -> (String, SqlExpr, SqlExpr) {
    let Some((use_, bind)) = bind_shape(e) else {
        panic!("no bind: {e:?}")
    };
    let SqlSource::Subselect { alias, .. } = &use_.from else {
        panic!("a subselect")
    };
    (
        alias.clone(),
        bind.projections[0].expr.clone(),
        use_.projections[0].expr.clone(),
    )
}

fn reference(alias: &str) -> SqlExpr {
    build::typed_column(Some(alias), "v", SqlType::Scalar(Scalar::Bigint), true, Origin::Derived)
}

#[test]
fn a_repeated_large_node_is_written_once() {
    let x = chain(n(), 20);
    assert_eq!(size(&x), 41);
    let (alias, inner, outer) = bind_of(&shared_of(&times(x.clone(), x.clone())).expect("bound"));
    assert_eq!(alias, "__cse0");
    assert_eq!(inner, x);
    assert_eq!(outer, times(reference("__cse0"), reference("__cse0")));
    // under 40 nodes nothing is bound
    let small = chain(n(), 19);
    assert_eq!(size(&small), 39);
    assert_eq!(shared_of(&times(small.clone(), small)), None);
    // once is no repeat
    assert_eq!(shared_of(&times(x, n())), None);
}

#[test]
fn the_largest_is_bound_first_then_within_each_side() {
    let x = chain(n(), 20);
    let y = build::call(SqlFn::Minus, vec![x.clone(), x.clone()]);
    let (alias, inner, outer) = bind_of(&shared_of(&times(y.clone(), y)).expect("bound"));
    // the outer bind is taken first; the inner one, bound within the node, next
    assert_eq!(alias, "__cse0");
    assert_eq!(outer, times(reference("__cse0"), reference("__cse0")));
    let (inner_alias, x_bound, minus) = bind_of(&inner);
    assert_eq!(inner_alias, "__cse1");
    assert_eq!(x_bound, x);
    assert_eq!(
        minus,
        build::call(SqlFn::Minus, vec![reference("__cse1"), reference("__cse1")])
    );
}

#[test]
fn a_lambdas_body_is_bound_within_itself_and_never_above_it() {
    let e = build::derived(None, "e");
    let z = chain(e, 20);
    let xs = build::typed_column(
        Some("t0"),
        "xs",
        SqlType::Array {
            element: std::sync::Arc::new(SqlType::Scalar(Scalar::Bigint)),
        },
        true,
        Origin::Physical,
    );
    let transform = build::call(
        SqlFn::ListTransform,
        vec![xs.clone(), build::lambda(&["e"], times(z.clone(), z.clone()))],
    );
    let out = shared_of(&transform).expect("bound within the lambda");
    let SqlExpr::Call { args, .. } = &out else {
        panic!("a call")
    };
    let SqlExpr::Lambda(l) = &args[1] else {
        panic!("a lambda")
    };
    let (alias, inner, _) = bind_of(&l.body);
    assert_eq!((alias.as_str(), inner), ("__cse0", z.clone()));
    // a repeated node naming a lambda's parameter is never bound above the lambda
    let once = build::call(SqlFn::ListTransform, vec![xs, build::lambda(&["e"], z)]);
    assert_eq!(shared_of(&times(once.clone(), once)), None);
}

#[test]
fn what_raises_draws_afresh_or_aggregates_is_never_moved() {
    let x = chain(n(), 20);
    let parse = build::call(
        SqlFn::ParseInt,
        vec![build::call(SqlFn::Concat, vec![x.clone(), build::string_lit("")])],
    );
    assert_eq!(shared_of(&times(parse.clone(), parse)), None);
    let guid = build::call(SqlFn::Concat, vec![x.clone(), build::call(SqlFn::Guid, vec![])]);
    assert_eq!(shared_of(&times(guid.clone(), guid)), None);
    // a projection with an aggregate anywhere is left as it is
    let sum = SqlExpr::Reducer(build::reducer(AggFn::Sum, vec![x.clone()], false, Vec::new()));
    let s = build::select_of(
        vec![build::projection(times(times(x.clone(), x), sum), Some("v".into()), None).unwrap()],
        SqlSource::Dual,
        Vec::new(),
    )
    .unwrap();
    assert!(
        !rewrite(&mut CommonSubexpressions::new(), build::query(s))
            .unwrap()
            .is_new()
    );
}

#[test]
fn a_walk_and_a_subquery_weigh_more() {
    let s = build::typed_column(
        Some("t0"),
        "s",
        SqlType::Scalar(Scalar::Varchar),
        true,
        Origin::Physical,
    );
    let walk = build::call(SqlFn::RegexpExtract, vec![s.clone(), build::string_lit("a")]);
    assert_eq!(size(&walk), 202);
    let (alias, inner, _) = bind_of(&shared_of(&build::call(SqlFn::Concat, vec![walk.clone(), walk.clone()])).unwrap());
    assert_eq!((alias.as_str(), inner), ("__cse0", walk));
    let split = build::call(SqlFn::Split, vec![s, build::string_lit(",")]);
    assert_eq!(size(&split), 22);
}

#[test]
fn a_bind_of_its_own_shape_is_movable() {
    let x = chain(n(), 20);
    let bound = shared_of(&times(x.clone(), x)).unwrap();
    assert!(is_bind(&bound) && movable(&bound));
    // a scalar subquery of any other shape is not
    let other = build::scalar_subquery(build::query(
        build::select_of(
            vec![build::projection(build::int_lit(1), Some("v".into()), None).unwrap()],
            build::subselect(build::query(build::star_of(SqlSource::Dual).unwrap()), "a", None),
            Vec::new(),
        )
        .map(|mut s| {
            s.limit = Some(1);
            s
        })
        .unwrap(),
    ));
    assert!(!movable(&other));
}

#[test]
fn equal_selects_share_one_rewrite() {
    let x = chain(n(), 20);
    let select = |e: SqlExpr| {
        build::query(
            build::select_of(
                vec![build::projection(e, Some("v".into()), None).unwrap()],
                SqlSource::Dual,
                Vec::new(),
            )
            .unwrap(),
        )
    };
    // the second equal select is handed the first's rewrite: its bind's name too
    let union = SqlQuery::Union(
        build::union(
            vec![select(times(x.clone(), x.clone())), select(times(x.clone(), x.clone()))],
            true,
            Vec::new(),
        )
        .unwrap(),
    );
    let SqlQuery::Union(u) = rewrite(&mut CommonSubexpressions::new(), union).unwrap().into_inner() else {
        panic!("a union")
    };
    assert_eq!(u.branches[0], u.branches[1]);
    let SqlQuery::Select(s) = &u.branches[0] else {
        panic!("a select")
    };
    assert_eq!(bind_of(&s.projections[0].expr).0, "__cse0");
    // an equal select with nothing bound is still another node than the one handed in: its parent is rebuilt
    let plain = SqlQuery::Union(build::union(vec![select(n()), select(n())], true, Vec::new()).unwrap());
    assert!(rewrite(&mut CommonSubexpressions::new(), plain).unwrap().is_new());
    let single = SqlQuery::Union(build::union(vec![select(n()), select(build::int_lit(1))], true, Vec::new()).unwrap());
    assert!(!rewrite(&mut CommonSubexpressions::new(), single).unwrap().is_new());
}

#[test]
fn a_marker_and_a_select_list_unnest_are_left_as_they_are() {
    let x = chain(n(), 20);
    let unnest = build::call(SqlFn::Unnest, vec![build::array_lit(vec![times(x.clone(), x.clone())])]);
    let marker = build::select_of(
        vec![build::projection(unnest, Some("e".into()), None).unwrap()],
        SqlSource::Dual,
        Vec::new(),
    )
    .unwrap();
    assert!(
        !rewrite(&mut CommonSubexpressions::new(), build::query(marker))
            .unwrap()
            .is_new()
    );
}

#[test]
fn of_two_repeated_nodes_of_one_size_the_first_met_is_bound() {
    // Java's choice is its IdentityHashMap's order (identity hashes): not reproducible; Rust's is the pre-order walk's
    let a = chain(n(), 20);
    let b = chain(
        build::typed_column(Some("t0"), "m", SqlType::Scalar(Scalar::Bigint), true, Origin::Physical),
        20,
    );
    let both = build::call(
        SqlFn::Plus,
        vec![times(a.clone(), a.clone()), times(b.clone(), b.clone())],
    );
    let (alias, inner, _) = bind_of(&shared_of(&both).unwrap());
    assert_eq!((alias.as_str(), inner), ("__cse0", a));
}

// ---- the pass's work on deep trees (stage S's mutation test, docs/rust-port/SQL_FUZZ.md)

/// A test's body on a thread whose stack holds a deep tree's walks and its drop.
fn on_a_big_stack(body: impl FnOnce() + Send + 'static) {
    std::thread::Builder::new()
        .stack_size(1 << 30)
        .spawn(body)
        .expect("a thread")
        .join()
        .expect("the body");
}

/// `SELECT x FROM (SELECT x FROM ( ... ) AS s) AS s`, `k` selects deep.
fn nest_of_selects(k: usize) -> SqlSelect {
    let level = |from: SqlSource| {
        build::select_of(
            vec![build::projection(n(), Some("x".into()), None).unwrap()],
            from,
            Vec::new(),
        )
        .unwrap()
    };
    (1..k).fold(level(SqlSource::Dual), |inner, _| {
        level(build::subselect(build::query(inner), "s", None))
    })
}

#[test]
fn the_levels_of_a_nest_of_selects_are_told_apart_by_their_content() {
    on_a_big_stack(|| {
        // equal selects, one identity; every level of a nest has the clauses of every other, and only what it holds
        // tells them apart
        assert_eq!(identity(&nest_of_selects(40)), identity(&nest_of_selects(40)));
        let identities: HashSet<u128> = (1..=200).map(|k| identity(&nest_of_selects(k))).collect();
        assert_eq!(identities.len(), 200);
        // the memo holds an identity a level and no select (once it kept each level whole: a copy of the levels
        // below it at every level, quadratic in the nest's depth); `verified` has held every identity to equality
        let mut pass = CommonSubexpressions::new();
        assert!(!rewrite(&mut pass, build::query(nest_of_selects(200))).unwrap().is_new());
        assert_eq!(pass.rewritten.len(), 200);
        assert!(pass.rewritten.values().all(Option::is_none));
        // an equal select met again is still handed the first one's rewrite
        for levels in [3, 200] {
            let x = chain(n(), 20);
            let level = |from: SqlSource| {
                build::select_of(
                    vec![build::projection(times(x.clone(), x.clone()), Some("x".into()), None).unwrap()],
                    from,
                    Vec::new(),
                )
                .unwrap()
            };
            let nest = (1..levels).fold(level(SqlSource::Dual), |inner, _| {
                level(build::subselect(build::query(inner), "s", None))
            });
            let mut pass = CommonSubexpressions::new();
            let first = rewrite(&mut pass, build::query(nest.clone())).unwrap();
            let fresh = pass.fresh;
            assert_eq!(fresh, levels);
            // the same walk again meets each level's select as the first walk made it: no select is rewritten anew
            let again = rewrite(&mut pass, build::query(nest)).unwrap();
            assert_eq!((again.get(), pass.fresh), (first.get(), fresh));
        }
    });
}

#[test]
fn a_repeated_node_holding_a_nan_is_bound_as_any_other() {
    // Java's record equality holds a NaN equal to itself (`Double.compare`), and so does the tree's since stage S step
    // S3. Before, a select holding a NaN was unequal to itself: `replace` never found the node `bound` had just taken
    // from the expression, `bound` asked itself again of the same expression, and the call overflowed its stack
    let statement = |x: SqlExpr| {
        let big = chain(build::call(SqlFn::Plus, vec![n(), x]), 20);
        let branch = || {
            build::query(
                build::select_of(
                    vec![build::projection(times(big.clone(), big.clone()), Some("x".into()), None).unwrap()],
                    SqlSource::Dual,
                    Vec::new(),
                )
                .unwrap(),
            )
        };
        build::union(vec![branch(), branch()], true, Vec::new())
            .map(SqlQuery::Union)
            .unwrap()
    };
    let shape = |x: f64| {
        let mut pass = CommonSubexpressions::new();
        let out = format!(
            "{:?}",
            rewrite(&mut pass, statement(build::float_lit(x))).unwrap().get()
        );
        // two equal selects are rewritten once, the second handed the first's rewrite: one name, twice
        (
            pass.fresh,
            pass.rewritten.len(),
            out.matches("__cse0").count() > 1,
            out.contains("__cse1"),
        )
    };
    assert_eq!(shape(1.5), (1, 1, true, false));
    assert_eq!(shape(f64::NAN), shape(1.5));
    assert!(build::float_lit(f64::NAN) == build::float_lit(f64::NAN));
    assert!(build::float_lit(0.0) != build::float_lit(-0.0));
}

#[test]
fn a_deep_nest_of_lambdas_is_bound_in_a_time_that_does_not_cube() {
    on_a_big_stack(|| {
        // `list_transform(xs, e -> list_transform(xs, e -> ...))`, 1,500 lambdas deep: each lambda's body is bound
        // within itself, a walk of the body at each level (a second: quadratic, as Java's). Once each level's walk
        // asked `holds_lambda` again at every node, and each node of the pooled tree kept a set of its subtree's names
        // and a copy of its subtree: cubic, 12 s at 600 deep (measured, optimised), minutes here
        let xs = || build::derived(None, "xs");
        let nest = (0..1_500).fold(build::derived(None, "e"), |body, _| {
            build::call(SqlFn::ListTransform, vec![xs(), build::lambda(&["e"], body)])
        });
        let began = std::time::Instant::now();
        assert_eq!(shared_of(&nest), None);
        assert!(began.elapsed().as_secs() < 30, "{:?}", began.elapsed());
    });
}

#[test]
fn the_smallest_expression_that_repeats_a_large_node_is_bound() {
    // two nodes of 40 under one: 81, the least size the pooled tree is made for
    let x = build::group(chain(n(), 19));
    assert_eq!(size(&x), 40);
    let both = times(x.clone(), x.clone());
    assert_eq!(size(&both), 81);
    let (alias, inner, outer) = bind_of(&shared_of(&both).expect("bound"));
    assert_eq!((alias.as_str(), inner), ("__cse0", x));
    assert_eq!(outer, times(reference("__cse0"), reference("__cse0")));
    // one node less in each: 79, and nothing to bind
    let small = chain(n(), 19);
    assert_eq!(shared_of(&times(small.clone(), small)), None);
}

#[test]
fn a_node_bound_under_a_chain_is_found_again_in_its_expression() {
    // no copy of every large node is kept: the node bound is the expression's first subtree of that node
    let x = chain(n(), 20);
    let wrap = |e: SqlExpr| (0..50).fold(e, |e, _| build::group(e));
    let (alias, inner, outer) = bind_of(&shared_of(&wrap(times(x.clone(), x.clone()))).expect("bound"));
    assert_eq!((alias.as_str(), inner), ("__cse0", x));
    assert_eq!(outer, wrap(times(reference("__cse0"), reference("__cse0"))));
}
