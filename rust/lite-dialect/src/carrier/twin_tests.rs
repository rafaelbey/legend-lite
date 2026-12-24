// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The twins of main's `CarrierDifferentialTest` cases whose shapes [`super::tests`] does not build. The Java case
//! renders one tree through DuckDB's own passes and through `new CarrierStrategies(H2.CAPS)` over DuckDB's spellings
//! (its `portable()`), runs both on a live DuckDB and holds the rows equal; a Rust unit test has no database, so each
//! twin builds the SAME tree (Java's untyped references: `new Column(table, name)` has no type and no origin, a table
//! declares no outputs, a projection carries no slot), runs it through `CarrierStrategies` over [`crate::h2::CAPS`],
//! and holds the rewritten tree, as DuckDB writes it with no passes, to the shape the named rule of
//! `CarrierStrategies.java` makes of it.

use super::*;
use crate::build::{array_lit, bool_lit, null_lit, scalar_subquery};
use crate::rewriter::rewrite;
use crate::{AnsiSqlRenderer, DuckDb, SqlWriter};
use lite_sql::{NameQuoting, Reason};

/// `new SqlSource.Table("t", "s", List.of(), false, Map.of(), NameQuoting.BARE)`.
fn t_as_s() -> SqlSource {
    SqlSource::Table {
        name: "t".to_owned(),
        alias: "s".to_owned(),
        outputs: Vec::new(),
        call: false,
        stored_types: Vec::new(),
        quoting: NameQuoting::default(),
    }
}

/// `new SqlExpr.Column(table, name)`: untyped, no origin.
fn col(table: Option<&str>, name: &str) -> SqlExpr {
    SqlExpr::Column(build::plain_column(table, name))
}

/// `new SqlSelect.Projection(expr, alias, null)`.
fn proj(e: SqlExpr, alias: Option<&str>) -> Projection {
    build::projection(e, alias.map(str::to_owned), None).unwrap()
}

/// `SqlSelect.starOf(from).withProjections(List.of(p))`.
fn one_of(from: SqlSource, p: Projection) -> SqlSelect {
    build::with_projections(build::star_of(from).unwrap(), vec![p]).unwrap()
}

/// `SqlSelect.starOf(new SqlSource.Dual()).withProjections(List.of(new Projection(e, alias, null)))`.
fn over_dual(e: SqlExpr, alias: &str) -> SqlSelect {
    one_of(SqlSource::Dual, proj(e, Some(alias)))
}

/// Java's `collectOfV()`: `(SELECT LIST(s.v) FROM t AS s)`, keyless, the projection unaliased.
fn collect_of_v() -> SqlExpr {
    let list = SqlExpr::Reducer(build::reducer(
        AggFn::List,
        vec![col(Some("s"), "v")],
        false,
        Vec::new(),
    ));
    scalar_subquery(build::query(one_of(t_as_s(), proj(list, None))))
}

/// Java's `cellsCollect()`: `SELECT LIST(sub.c) AS l FROM (SELECT [s.v, upper(s.v)] AS c FROM t AS s) AS sub`.
fn cells_collect() -> SqlSelect {
    let cells = array_lit(vec![col(Some("s"), "v"), call(SqlFn::Upper, vec![col(Some("s"), "v")])]);
    let inner = one_of(t_as_s(), proj(cells, Some("c")));
    let list = SqlExpr::Reducer(build::reducer(
        AggFn::List,
        vec![col(Some("sub"), "c")],
        false,
        Vec::new(),
    ));
    one_of(
        build::subselect(build::query(inner), "sub", None),
        proj(list, Some("l")),
    )
}

/// The Java case's other half, `new DuckDb().render(q)`: DuckDB's own passes and spellings write the tree (its text
/// is not held: the Java case holds only the rows it answers).
fn native(s: &SqlSelect) {
    crate::ansi::render_inline(&DuckDb::new(), build::query(s.clone())).expect("DuckDB renders the tree natively");
}

/// Java's `portable()` passes over `s`: `new CarrierStrategies(H2.CAPS)` (DuckDB writes QUALIFY, so no other pass).
fn portable(s: SqlSelect) -> Rw<SqlQuery> {
    native(&s);
    rewrite(&mut CarrierStrategies::new(crate::h2::CAPS), build::query(s)).unwrap()
}

/// The rewritten statement as DuckDB writes it, no passes.
fn sql(q: &SqlQuery) -> String {
    let d = DuckDb::new();
    d.ansi_state().inline.set(true);
    let mut w = SqlWriter::new();
    d.query(&mut w, q, 0).unwrap();
    w.into_text().unwrap()
}

/// The portable statement of `s`, the rule having fired.
fn portable_sql(s: SqlSelect) -> String {
    let r = portable(s);
    assert!(r.is_new(), "the rule fired");
    sql(&r.into_inner())
}

/// Twin of main's CarrierDifferentialTest.literalArrayJoinRowEqual: STRING_AGG, separator `|`, over
/// `LIST_TRANSFORM(['a', 'b', 'c'], x -> upper(x))`. Java's `fuse` reads the transform, finds the literal collection
/// (R1c) and answers `concatJoin`: the transform's body with its parameter replaced by each element, CONCATs of
/// (so far, separator) and the next -- no subquery.
#[test]
fn a_join_of_a_transformed_literal_is_the_concat_chain_of_its_transformed_elements() {
    let transformed = call(
        SqlFn::ListTransform,
        vec![
            array_lit(vec![string_lit("a"), string_lit("b"), string_lit("c")]),
            build::lambda(&["x"], call(SqlFn::Upper, vec![col(None, "x")])),
        ],
    );
    let reduce = build::reduce_collection(AggFn::StringAgg, transformed, vec![string_lit("|")]);
    let r = portable(over_dual(reduce, "joined")).into_inner();
    // the chain as concatJoin nests it: CONCAT(CONCAT(out, sep), next)
    let up = |v: &str| call(SqlFn::Upper, vec![string_lit(v)]);
    let join = |out: SqlExpr, next: SqlExpr| {
        call(
            SqlFn::Concat,
            vec![call(SqlFn::Concat, vec![out, string_lit("|")]), next],
        )
    };
    let SqlQuery::Select(s) = &r else {
        panic!("a select: {r:?}")
    };
    assert_eq!(s.projections[0].expr, join(join(up("a"), up("b")), up("c")));
    assert_eq!(
        sql(&r),
        "SELECT concat(upper('a'), '|', upper('b'), '|', upper('c')) AS joined"
    );
}

/// Twin of main's CarrierDifferentialTest.membershipNullEdgesRowEqual: `COALESCE(needle IN literal, false)` over
/// Java's four fixtures. Java's `membershipRule` (R2) over a literal collection is the OR chain of `needle = element`,
/// a NULL literal element dropped, an empty chain FALSE; a NULL needle is compared as any other.
#[test]
fn a_literal_membership_s_null_edges_are_the_or_chain_s() {
    let member = |needle: SqlExpr, elems: Vec<SqlExpr>| {
        let m = call(
            SqlFn::Coalesce,
            vec![build::membership(needle, array_lit(elems)), bool_lit(false)],
        );
        portable_sql(over_dual(m, "m"))
    };
    // present needle, a NULL element beside it
    assert_eq!(
        member(string_lit("a"), vec![string_lit("a"), null_lit()]),
        "SELECT coalesce('a' = 'a', FALSE) AS m"
    );
    // absent needle, a NULL element
    assert_eq!(
        member(string_lit("x"), vec![string_lit("a"), null_lit()]),
        "SELECT coalesce('x' = 'a', FALSE) AS m"
    );
    // NULL needle
    assert_eq!(
        member(null_lit(), vec![string_lit("a")]),
        "SELECT coalesce(NULL = 'a', FALSE) AS m"
    );
    // empty collection
    assert_eq!(
        member(string_lit("a"), Vec::new()),
        "SELECT coalesce(FALSE, FALSE) AS m"
    );
}

/// Twin of main's CarrierDifferentialTest.concatFoldedExplodeRowEqual: `SELECT unnest(list_concat(['a', 'b'], ['c']))
/// AS e`. Java's walk is bottom-up: the concatenation of literal collections folds to one literal first (R5b, `expr`),
/// and the select's explode of a literal over Dual is a UNION ALL of one-row selects in element order (R3a).
#[test]
fn an_explode_of_concatenated_literals_is_their_rows_in_branch_order() {
    let arg = call(
        SqlFn::ListConcat,
        vec![
            array_lit(vec![string_lit("a"), string_lit("b")]),
            array_lit(vec![string_lit("c")]),
        ],
    );
    assert_eq!(
        portable_sql(over_dual(call(SqlFn::Unnest, vec![arg]), "e")),
        "SELECT 'a' AS e UNION ALL SELECT 'b' AS e UNION ALL SELECT 'c' AS e"
    );
}

/// Twin of main's CarrierDifferentialTest.throughSubselectSingletonRowEqual: `SELECT unnest(sub.c) AS e FROM (SELECT
/// [s.v] AS c FROM t AS s) AS sub`. Java's `explode`, through-subselect cells (R5b): the column names the inner
/// select's one-cell literal, so the answer is the INNER select projecting that cell under the outer alias -- one
/// branch, no union.
#[test]
fn an_explode_of_a_one_cell_subselect_column_is_the_inner_select_of_the_cell() {
    let inner = one_of(t_as_s(), proj(array_lit(vec![col(Some("s"), "v")]), Some("c")));
    let q = one_of(
        build::subselect(build::query(inner), "sub", None),
        proj(call(SqlFn::Unnest, vec![col(Some("sub"), "c")]), Some("e")),
    );
    let r = portable(q);
    assert!(r.is_new(), "the rule fired");
    let r = r.into_inner();
    let SqlQuery::Select(s) = &r else {
        panic!("one branch is a select, not a union: {r:?}")
    };
    assert_eq!(s.from, t_as_s());
    assert_eq!(sql(&r), "SELECT s.v AS e FROM t AS s");
}

/// Twin of main's CarrierDifferentialTest.throughSubselectRowMajorJoinRowEqual: STRING_AGG, separator `|`, over
/// `LIST_TRANSFORM(chain, x -> coalesce(x, '~'))`, the chain `LIST_FLATTEN(cellsCollect)` or its LIST_SORT. Java's
/// `fuse`, through-subselect row-major (R5c): unsorted, the per-row CONCAT of the TRANSFORMED cells replaces the inner
/// projection and the collect becomes STRING_AGG of the column; sorted, the inner select explodes to one branch a
/// cell (`v`) under `_cells`, the transform applied to its read, ordered by the raw read ascending.
#[test]
fn a_transformed_through_subselect_cell_join_substitutes_inside_or_sorts_globally() {
    let reduce = |sorted: bool| {
        let flatten = call(SqlFn::ListFlatten, vec![scalar_subquery(build::query(cells_collect()))]);
        let chain = if sorted {
            call(SqlFn::ListSort, vec![flatten])
        } else {
            flatten
        };
        let transformed = call(
            SqlFn::ListTransform,
            vec![
                chain,
                build::lambda(&["x"], call(SqlFn::Coalesce, vec![col(None, "x"), string_lit("~")])),
            ],
        );
        over_dual(
            build::reduce_collection(AggFn::StringAgg, transformed, vec![string_lit("|")]),
            "j",
        )
    };
    assert_eq!(
        portable_sql(reduce(false)),
        "SELECT (SELECT STRING_AGG(sub.c, '|') AS l FROM ( SELECT concat(coalesce(s.v, '~'), '|', coalesce(upper(s.v), \
         '~')) AS c FROM t AS s ) AS sub) AS j"
    );
    assert_eq!(
        portable_sql(reduce(true)),
        "SELECT (SELECT STRING_AGG(coalesce(_cells.v, '~'), '|' ORDER BY _cells.v ASC) FROM ( SELECT s.v AS v FROM t AS \
         s UNION ALL SELECT upper(s.v) AS v FROM t AS s ) AS _cells) AS j"
    );
}

/// Twin of main's CarrierDifferentialTest.listGetOverCollectRowEqual: `LIST_GET(collectOfV(), n)` at 1 and 2, the
/// collect keyless. Java's `listGetRule`, element pick over a collect (R5c): the collect select projecting the bare
/// element under the projection's own (absent) alias, the collect's (no) order keys, LIMIT 1, and OFFSET n - 1 past
/// the first.
#[test]
fn a_keyless_collect_read_at_a_position_is_the_limited_select_of_the_element() {
    let get = |ix: i64| portable_sql(over_dual(call(SqlFn::ListGet, vec![collect_of_v(), int_lit(ix)]), "e"));
    assert_eq!(get(1), "SELECT (SELECT s.v FROM t AS s LIMIT 1) AS e");
    assert_eq!(get(2), "SELECT (SELECT s.v FROM t AS s LIMIT 1 OFFSET 1) AS e");
}

/// Twin of main's CarrierDifferentialTest.typeofDateDispatchRowEqual: `CASE WHEN typeof(s.col) = 'DATE' THEN 'D' ELSE
/// 'TS' END` over `d` and `ts`, the type's name a `StringLit` as the Java case builds it. Java's TYPEOF date dispatch
/// (R5d) reads a `TypeNameLit` of DATE as the comparison's right side, which a string literal is not: no rule of
/// `CarrierStrategies` matches, so the statement is returned as it came (both of the Java case's renderings are
/// DuckDB's own `typeof`).
#[test]
fn a_typeof_test_against_a_string_literal_is_left_as_it_came() {
    for column in ["d", "ts"] {
        let probe = build::case_reason(
            vec![when(
                call(
                    SqlFn::Equal,
                    vec![call(SqlFn::Typeof, vec![col(Some("s"), column)]), string_lit("DATE")],
                ),
                string_lit("D"),
            )],
            Some(string_lit("TS")),
            Reason::User,
        );
        let s = one_of(t_as_s(), proj(probe, Some("k")));
        native(&s);
        let q = build::query(s);
        let r = rewrite(&mut CarrierStrategies::new(crate::h2::CAPS), q.clone()).unwrap();
        assert_eq!(r, Rw::Same(q), "on {column}");
    }
}

/// Twin of main's CarrierDifferentialTest.membershipPushDownRowEqual: `COALESCE(needle IN list_concat(CASE WHEN 1 = 1
/// THEN ['a', 'b'] ELSE ['c'] END, ['d']), false)`, the needle `a` then `z`. The concatenation does not fold (one arm
/// is a CASE); Java's `membershipRule` push-down (R5d) is the OR of its arms' memberships, the CASE's pushed into
/// each branch (a DIALECT case), each literal's the OR chain.
#[test]
fn a_membership_over_a_concatenation_with_a_case_arm_pushes_into_each_branch() {
    let member = |needle: &str| {
        let branched = build::case_reason(
            vec![when(
                call(SqlFn::Equal, vec![int_lit(1), int_lit(1)]),
                array_lit(vec![string_lit("a"), string_lit("b")]),
            )],
            Some(array_lit(vec![string_lit("c")])),
            Reason::User,
        );
        let concat = call(SqlFn::ListConcat, vec![branched, array_lit(vec![string_lit("d")])]);
        let m = call(
            SqlFn::Coalesce,
            vec![build::membership(string_lit(needle), concat), bool_lit(false)],
        );
        portable(over_dual(m, "m"))
    };
    for needle in ["a", "z"] {
        let r = member(needle);
        assert!(r.is_new(), "the rule fired on {needle}");
        let r = r.into_inner();
        assert_eq!(
            sql(&r),
            format!(
                "SELECT coalesce(CASE WHEN 1 = 1 THEN '{needle}' = 'a' OR '{needle}' = 'b' ELSE '{needle}' = 'c' END OR \
                 '{needle}' = 'd', FALSE) AS m"
            )
        );
        // the pushed CASE is the rule's own
        let SqlQuery::Select(s) = &r else {
            panic!("a select: {r:?}")
        };
        let SqlExpr::Call { args, .. } = &s.projections[0].expr else {
            panic!("the COALESCE")
        };
        let SqlExpr::Call { args: arms, .. } = &args[0] else {
            panic!("the OR of the arms")
        };
        assert!(
            matches!(
                &arms[0],
                SqlExpr::Case {
                    reason: Reason::Dialect,
                    ..
                }
            ),
            "{:?}",
            arms[0]
        );
    }
}

/// Twin of main's CarrierDifferentialTest.literalReducerFoldsRowEqual: LIST_BOOL_AND, LIST_BOOL_OR, LIST_SUM (a null
/// among the elements, then all null) and LIST_PRODUCT (a null among them) over literal collections, the null a
/// `CASE WHEN FALSE THEN 1 END`. Java's `literalFold` (R5d): `CASE WHEN every element IS NULL THEN NULL ELSE the chain
/// of COALESCE(element, neutral) END`, a product's chain led by 1.0, cast to the reduction's own type where the chain's
/// differs (a sum of BIGINTs is HUGEINT, a product DOUBLE).
#[test]
fn literal_reductions_fold_with_a_null_element_and_all_null() {
    let null_int = || build::case_reason(vec![when(bool_lit(false), int_lit(1))], None, Reason::User);
    let fold = |f: SqlFn, elems: Vec<SqlExpr>| portable_sql(over_dual(call(f, vec![array_lit(elems)]), "r"));
    assert_eq!(
        fold(SqlFn::ListBoolAnd, vec![bool_lit(true), bool_lit(true)]),
        "SELECT CASE WHEN TRUE IS NULL AND TRUE IS NULL THEN NULL ELSE coalesce(TRUE, TRUE) AND coalesce(TRUE, TRUE) \
         END AS r"
    );
    assert_eq!(
        fold(SqlFn::ListBoolOr, vec![bool_lit(false), bool_lit(false)]),
        "SELECT CASE WHEN FALSE IS NULL AND FALSE IS NULL THEN NULL ELSE coalesce(FALSE, FALSE) OR coalesce(FALSE, \
         FALSE) END AS r"
    );
    assert_eq!(
        fold(SqlFn::ListSum, vec![int_lit(1), null_int(), int_lit(2)]),
        "SELECT CAST(CASE WHEN 1 IS NULL AND CASE WHEN FALSE THEN 1 END IS NULL AND 2 IS NULL THEN NULL ELSE \
         coalesce(1, 0) + coalesce(CASE WHEN FALSE THEN 1 END, 0) + coalesce(2, 0) END AS HUGEINT) AS r"
    );
    assert_eq!(
        fold(SqlFn::ListSum, vec![null_int()]),
        "SELECT CAST(CASE WHEN CASE WHEN FALSE THEN 1 END IS NULL THEN NULL ELSE coalesce(CASE WHEN FALSE THEN 1 END, \
         0) END AS HUGEINT) AS r"
    );
    assert_eq!(
        fold(SqlFn::ListProduct, vec![int_lit(2), null_int(), int_lit(4)]),
        "SELECT CAST(CASE WHEN 2 IS NULL AND CASE WHEN FALSE THEN 1 END IS NULL AND 4 IS NULL THEN NULL ELSE 1.0 * \
         coalesce(2, 1) * coalesce(CASE WHEN FALSE THEN 1 END, 1) * coalesce(4, 1) END AS DOUBLE) AS r"
    );
}

/// Twin of main's CarrierDifferentialTest.coalesceIdiomRowEqual: `LIST_GET(LIST_FILTER([NULL, 'x'], e -> e IS NOT
/// NULL), 1)`. Java's `listGetRule`, first-non-null idiom (R5c): the filter's literal elements are COALESCE's
/// arguments, the NULL literal among them.
#[test]
fn the_first_non_null_of_a_literal_is_a_coalesce_of_its_elements() {
    let filtered = call(
        SqlFn::ListFilter,
        vec![
            array_lit(vec![null_lit(), string_lit("x")]),
            build::lambda(&["e"], call(SqlFn::IsNotNull, vec![col(None, "e")])),
        ],
    );
    assert_eq!(
        portable_sql(over_dual(call(SqlFn::ListGet, vec![filtered, int_lit(1)]), "e")),
        "SELECT coalesce(NULL, 'x') AS e"
    );
}

/// Twin of main's CarrierDifferentialTest.filteredCollectValueRowEqual: `LIST_FILTER(collectOfV(), x -> x IS NULL)`.
/// Java's filtered collect value (R5d): the predicate, its parameter the collected value, is the collect's WHERE.
#[test]
fn a_filtered_keyless_collect_is_the_collect_under_the_predicate_s_where() {
    let filtered = call(
        SqlFn::ListFilter,
        vec![
            collect_of_v(),
            build::lambda(&["x"], call(SqlFn::IsNull, vec![col(None, "x")])),
        ],
    );
    assert_eq!(
        portable_sql(over_dual(filtered, "l")),
        "SELECT (SELECT LIST(s.v) FROM t AS s WHERE s.v IS NULL) AS l"
    );
}

/// Twin of main's CarrierDifferentialTest.throughSubselectPairMultisetEqual: `SELECT unnest(sub.c) AS e FROM (SELECT
/// [s.v, upper(s.v)] AS c FROM t AS s) AS sub`. Java's `explode`, through-subselect cells (R5b), two cells: a UNION ALL
/// of the inner select projecting each cell, column-major.
#[test]
fn an_explode_of_a_two_cell_subselect_column_is_a_union_of_the_inner_select_a_cell() {
    let cells = array_lit(vec![col(Some("s"), "v"), call(SqlFn::Upper, vec![col(Some("s"), "v")])]);
    let inner = one_of(t_as_s(), proj(cells, Some("c")));
    let q = one_of(
        build::subselect(build::query(inner), "sub", None),
        proj(call(SqlFn::Unnest, vec![col(Some("sub"), "c")]), Some("e")),
    );
    assert_eq!(
        portable_sql(q),
        "SELECT s.v AS e FROM t AS s UNION ALL SELECT upper(s.v) AS e FROM t AS s"
    );
}

/// Twin of main's CarrierDifferentialTest.sortedCollectValueRowEqual: `LIST_SORT(collectOfV())`, the collect keyless.
/// Java's sorted collect value (R5d): the collect ordered by its raw value ASC NULLS LAST, no key of its own behind.
#[test]
fn a_sorted_keyless_collect_is_the_collect_ordered_by_its_value_alone() {
    assert_eq!(
        portable_sql(over_dual(call(SqlFn::ListSort, vec![collect_of_v()]), "l")),
        "SELECT (SELECT LIST(s.v ORDER BY s.v ASC NULLS LAST) FROM t AS s) AS l"
    );
}

/// Twin of main's CarrierDifferentialTest.explodeOfSortedCollectRowEqual: `SELECT unnest(LIST_SORT(collectOfV())) AS
/// e`. Java's walk is bottom-up: the sort of the collect is the collect ordered by its value first (R5d, `expr`), and
/// the explode of that collect over Dual is its select of the element under the collect's order keys (R5b).
#[test]
fn an_explode_of_a_sorted_keyless_collect_is_its_rows_ordered_by_the_value() {
    let sorted = call(SqlFn::ListSort, vec![collect_of_v()]);
    assert_eq!(
        portable_sql(over_dual(call(SqlFn::Unnest, vec![sorted]), "e")),
        "SELECT s.v AS e FROM t AS s ORDER BY s.v NULLS LAST"
    );
}

/// Twin of main's CarrierDifferentialTest.listLengthRowEqual: LIST_LENGTH of `['a', NULL, 'b']` and of
/// `collectOfV()`. Java's LIST_LENGTH (P2): a literal's is its element count, NULLs counted; a collect's is COUNT(*)
/// over the collect's select, under the projection's own (absent) alias.
#[test]
fn a_length_of_a_literal_is_its_size_and_of_a_keyless_collect_its_count() {
    let lit = array_lit(vec![string_lit("a"), null_lit(), string_lit("b")]);
    assert_eq!(
        portable_sql(over_dual(call(SqlFn::ListLength, vec![lit]), "n")),
        "SELECT 3 AS n"
    );
    assert_eq!(
        portable_sql(over_dual(call(SqlFn::ListLength, vec![collect_of_v()]), "n")),
        "SELECT (SELECT COUNT(*) FROM t AS s) AS n"
    );
}

/// Twin of main's CarrierDifferentialTest.splitTokenPickRowEqual: `LIST_GET(SPLIT(s.v, ','), n)` at 1, 2 and 3, read
/// from the table. Java's `listGetRule`, token pick over a split (R5c): SPLIT_PART(s, sep, n), past the first under
/// `CASE WHEN length(s) - length(replace(s, sep, '')) < n - 1 THEN NULL ELSE ... END` (a DIALECT case).
#[test]
fn a_split_token_read_is_a_split_part_guarded_past_the_first() {
    let v = || col(Some("s"), "v");
    for ix in [1, 2, 3] {
        let get = call(
            SqlFn::ListGet,
            vec![call(SqlFn::Split, vec![v(), string_lit(",")]), int_lit(ix)],
        );
        let r = portable(one_of(t_as_s(), proj(get, Some("e"))));
        assert!(r.is_new(), "the rule fired at {ix}");
        let SqlQuery::Select(s) = r.into_inner() else {
            panic!("a select")
        };
        let part = call(SqlFn::SplitPart, vec![v(), string_lit(","), int_lit(ix)]);
        let expected = if ix == 1 {
            part
        } else {
            let missing = call(
                SqlFn::Less,
                vec![
                    call(
                        SqlFn::Minus,
                        vec![
                            call(SqlFn::Length, vec![v()]),
                            call(
                                SqlFn::Length,
                                vec![call(SqlFn::Replace, vec![v(), string_lit(","), string_lit("")])],
                            ),
                        ],
                    ),
                    int_lit(ix - 1),
                ],
            );
            build::case_reason(vec![when(missing, null_lit())], Some(part), Reason::Dialect)
        };
        assert_eq!(s.projections[0].expr, expected, "at {ix}");
        assert_eq!(s.from, t_as_s());
    }
}

/// Twin of main's CarrierDifferentialTest.listGetLiteralPickRowEqual: `LIST_GET(['a', 'b', 'c'], n)` at 2, -1, 0 and
/// 5. Java's `listGetRule`, compile-time pick (R5c): 1-based, -1 the last, 0 and past the end the NULL literal.
#[test]
fn a_literal_read_at_a_literal_position_is_the_element_or_null() {
    let get = |ix: i64| {
        let lit = array_lit(vec![string_lit("a"), string_lit("b"), string_lit("c")]);
        portable_sql(over_dual(call(SqlFn::ListGet, vec![lit, int_lit(ix)]), "e"))
    };
    assert_eq!(get(2), "SELECT 'b' AS e");
    assert_eq!(get(-1), "SELECT 'c' AS e");
    assert_eq!(get(0), "SELECT NULL AS e");
    assert_eq!(get(5), "SELECT NULL AS e");
}
