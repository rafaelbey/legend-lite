// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `CorrelatedFiltersAsJoins` (main's `0387cc567b` and `d558865202`, the edition program's step 1, 2026-11-26;
//! merged 2026-11-30 at `8d6bc27c5`): an H2-family structural pass. A lateral whose subquery only FILTERS its own
//! source, correlated to the row before it through its WHERE's top-level conjuncts alone, is that source JOINED on
//! those conjuncts -- INNER for a cross lateral, LEFT for a left lateral -- each inner column read through the
//! subquery's output of it. H2 has no LATERAL. The pass rearranges a shape and computes nothing; any other lateral is
//! left as it is and refused where it is written, as before (no fallback).

use crate::build;
use crate::refusal::Refusal;
use crate::rewriter::{Rw, SqlRewriter, rewrite, rewrite_expr};
use crate::typing::{source_alias, source_outputs};
use lite_sql::{JoinKind, OutputCol, Projection, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource};
use std::collections::HashMap;

/// The pass (Java's `CorrelatedFiltersAsJoins`).
#[derive(Debug, Default)]
pub struct CorrelatedFiltersAsJoins;

impl SqlRewriter for CorrelatedFiltersAsJoins {
    fn name(&self) -> &'static str {
        "CorrelatedFiltersAsJoins"
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, Refusal> {
        crate::rewriter::source_replaced(s, joined)
    }
}

/// Java's `source` body: the join `s` is, or none where it is left as it is.
fn joined(s: &SqlSource) -> Result<Option<SqlSource>, Refusal> {
    let SqlSource::Join {
        left, right, kind, on, ..
    } = s
    else {
        return Ok(None);
    };
    if !matches!(kind, JoinKind::CrossLateral | JoinKind::LeftLateral) {
        return Ok(None);
    }
    let SqlSource::Subselect {
        inner,
        alias: sub_alias,
        frame_name,
    } = right.as_ref()
    else {
        return Ok(None);
    };
    let SqlQuery::Select(inn) = inner.as_ref() else {
        return Ok(None);
    };
    let Some(r#where) = &inn.r#where else {
        return Ok(None);
    };
    if !filter_only(inn) {
        return Ok(None);
    }
    let mut out = Vec::new();
    top_aliases(left, &mut out)?;
    let mut own = Vec::new();
    top_aliases(&inn.from, &mut own)?;
    // DEF: every alias defined inside the subquery
    let all = Reads::of_query(inner.as_ref().clone())?;
    if all.defined.iter().any(|d| out.contains(d)) {
        return Ok(None); // condition 3: an outer alias redefined inside
    }
    if all.unreadable || all.unqualified {
        // a source or a call whose reads the pass cannot see (raw SQL; a value drawn afresh for each row), or a column
        // with no table, which a join inside a correlated subquery could bind to another scope than the lateral's
        return Ok(None);
    }
    // condition 4
    let body = Reads::of_query(build::query(build::with_where((**inn).clone(), None)?))?;
    if body.read.iter().any(|r| out.contains(r)) || !body.read.iter().all(|r| all.defined.contains(r)) {
        return Ok(None);
    }
    let Some(output_of) = outputs(inn, &own)? else {
        return Ok(None); // condition 2
    };
    let mut local = Vec::new();
    let mut moved = Vec::new();
    for c in conjuncts(r#where) {
        let r = Reads::of_expr(c.clone())?;
        if !r.read.iter().any(|t| out.contains(t)) {
            if !r.read.iter().all(|t| all.defined.contains(t)) {
                return Ok(None); // reads a scope further out
            }
            local.push(c);
            continue;
        }
        if r.subqueries || !r.read.iter().all(|t| out.contains(t) || own.contains(t)) {
            return Ok(None); // condition 5
        }
        let mut rs = Respell {
            own: &own,
            output_of: &output_of,
            alias: sub_alias,
            outs: &inn.outputs,
            missing: false,
        };
        let x = rewrite_expr(&mut rs, c)?.into_inner();
        if rs.missing {
            return Ok(None); // condition 6: an inner column not output
        }
        moved.push(x);
    }
    if moved.is_empty() {
        return Ok(None);
    }
    if let Some(on) = on
        && !matches!(on.as_ref(), SqlExpr::BoolLit { value: true, .. })
    {
        moved.push(on.as_ref().clone());
    }
    let filtered = build::with_where((**inn).clone(), and(local))?;
    let kind = if *kind == JoinKind::CrossLateral {
        JoinKind::Inner
    } else {
        JoinKind::Left
    };
    Ok(Some(build::join(
        left.as_ref().clone(),
        build::subselect(build::query(filtered), sub_alias, frame_name.clone()),
        kind,
        and(moved),
    )?))
}

fn filter_only(s: &SqlSelect) -> bool {
    !s.distinct
        && s.group_by.is_empty()
        && s.having.is_none()
        && s.qualify.is_none()
        && s.order_by.is_empty()
        && s.limit.is_none()
        && s.offset.is_none()
}

/// Java's `outputs`: each inner column's output name, "alias.column" -> name; none where a projection is not a plain
/// inner column or a star, or a star's source declares no columns.
fn outputs(inn: &SqlSelect, own: &[String]) -> Result<Option<HashMap<String, String>>, Refusal> {
    let mut m = HashMap::new();
    if inn.projections.is_empty() {
        return Ok((stars(&inn.from, None, &mut m)? && distinct_names(&inn.outputs)).then_some(m));
    }
    for p in &inn.projections {
        match &p.expr {
            SqlExpr::Star { table, .. } if table.as_ref().is_none_or(|t| own.contains(t)) => {
                if !stars(&inn.from, table.as_deref(), &mut m)? {
                    return Ok(None);
                }
            }
            SqlExpr::Column(c) if c.table.as_ref().is_some_and(|t| own.contains(t)) && output_name(p).is_some() => {
                let key = format!("{}.{}", c.table.as_deref().unwrap_or_default(), c.name);
                m.entry(key).or_insert_with(|| output_name(p).unwrap_or_default());
            }
            _ => return Ok(None),
        }
    }
    Ok(distinct_names(&inn.outputs).then_some(m))
}

/// Java's `Projection.outputName()`: the alias, else a bare column's own name (a stored read's column's).
fn output_name(p: &Projection) -> Option<String> {
    match (&p.alias, &p.expr) {
        (Some(a), _) => Some(a.clone()),
        (None, SqlExpr::Column(c)) => Some(c.name.clone()),
        (None, SqlExpr::StoredRead { column, .. }) => Some(column.name.clone()),
        _ => None,
    }
}

/// Java's `stars`: the leaves of `src`'s join tree (those `table` names, or all), each column under its own name.
fn stars(src: &SqlSource, table: Option<&str>, into: &mut HashMap<String, String>) -> Result<bool, Refusal> {
    if let SqlSource::Join { left, right, .. } = src {
        return Ok(stars(left, table, into)? && stars(right, table, into)?);
    }
    if matches!(src, SqlSource::Dual) {
        return Ok(true);
    }
    let alias = source_alias(src)?;
    if table.is_some_and(|t| t != alias) {
        return Ok(true);
    }
    let outs = source_outputs(src);
    if outs.is_empty() {
        return Ok(false); // a source that declares no columns: its star names none
    }
    for oc in outs {
        into.entry(format!("{alias}.{}", oc.name))
            .or_insert_with(|| oc.name.clone());
    }
    Ok(true)
}

fn distinct_names(outs: &[OutputCol]) -> bool {
    let mut seen = std::collections::HashSet::new();
    outs.iter().all(|o| seen.insert(o.name.as_str()))
}

/// Java's `topAliases`: the aliases of `src`'s join tree's leaves, in order (a LinkedHashSet).
fn top_aliases(src: &SqlSource, into: &mut Vec<String>) -> Result<(), Refusal> {
    match src {
        SqlSource::Join { left, right, .. } => {
            top_aliases(left, into)?;
            top_aliases(right, into)?;
        }
        SqlSource::Dual => {}
        _ => {
            let a = source_alias(src)?.to_owned();
            if !into.contains(&a) {
                into.push(a);
            }
        }
    }
    Ok(())
}

fn conjuncts(e: &SqlExpr) -> Vec<SqlExpr> {
    if let SqlExpr::Call {
        r#fn: SqlFn::And, args, ..
    } = e
    {
        return args.iter().flat_map(conjuncts).collect();
    }
    vec![e.clone()]
}

/// Java's `and`: none of no part, the one part, else `new Call(AND, parts)`.
fn and(mut parts: Vec<SqlExpr>) -> Option<SqlExpr> {
    match parts.len() {
        0 => None,
        1 => parts.pop(),
        _ => Some(build::call(SqlFn::And, parts)),
    }
}

/// What a query or an expression reads and defines (Java's `CorrelatedFiltersAsJoins.Reads`): the aliases of every
/// source inside it, the tables its columns read; whether it holds an unqualified column, a subquery node, or what the
/// pass cannot read through (a raw SQL source, a call that draws a value afresh).
#[derive(Default)]
struct Reads {
    defined: Vec<String>,
    read: Vec<String>,
    unqualified: bool,
    subqueries: bool,
    unreadable: bool,
}

impl Reads {
    fn of_query(q: SqlQuery) -> Result<Reads, Refusal> {
        let mut r = Reads::default();
        rewrite(&mut r, q)?;
        Ok(r)
    }

    fn of_expr(e: SqlExpr) -> Result<Reads, Refusal> {
        let mut r = Reads::default();
        rewrite_expr(&mut r, e)?;
        Ok(r)
    }

    fn add_read(&mut self, t: &str) {
        if !self.read.iter().any(|x| x == t) {
            self.read.push(t.to_owned());
        }
    }
}

impl SqlRewriter for Reads {
    fn name(&self) -> &'static str {
        "CorrelatedFiltersAsJoins.Reads"
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, Refusal> {
        crate::rewriter::source_read(s, |s| {
            if !matches!(s, SqlSource::Join { .. } | SqlSource::Dual) {
                let a = source_alias(&s)?.to_owned();
                if !self.defined.contains(&a) {
                    self.defined.push(a);
                }
            }
            if matches!(s, SqlSource::RawSql { .. }) {
                self.unreadable = true;
            }
            Ok(())
        })
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        crate::rewriter::expr_read(e, |e| {
            match &e {
                SqlExpr::Column(c) => match &c.table {
                    None => self.unqualified = true,
                    Some(t) => self.add_read(t),
                },
                SqlExpr::ScalarSubquery { .. }
                | SqlExpr::Exists { .. }
                | SqlExpr::InSubquery { .. }
                | SqlExpr::Quantified { .. } => self.subqueries = true,
                // a row's position reads its table as a column does
                SqlExpr::RowOrder { table: Some(t), .. }
                | SqlExpr::Star { table: Some(t), .. }
                | SqlExpr::StarExcept { table: Some(t), .. } => {
                    let t = t.clone();
                    self.add_read(&t);
                }
                SqlExpr::Call { r#fn, .. } if r#fn.draws_afresh() => self.unreadable = true,
                _ => {}
            }
            Ok(())
        })
    }
}

/// Java's `Respell`: an inner column read as the subquery's output of it, typed by that output.
struct Respell<'a> {
    own: &'a [String],
    output_of: &'a HashMap<String, String>,
    alias: &'a str,
    outs: &'a [OutputCol],
    missing: bool,
}

impl SqlRewriter for Respell<'_> {
    fn name(&self) -> &'static str {
        "CorrelatedFiltersAsJoins.Respell"
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        // any node but a qualified column is handed back
        if !matches!(e, SqlExpr::Column(c) if c.table.is_some()) {
            return Ok(false);
        }
        crate::rewriter::expr_owned(e, |e| {
            if let SqlExpr::Column(c) = &e
                && let Some(t) = &c.table
                && self.own.contains(t)
            {
                let Some(name) = self.output_of.get(&format!("{t}.{}", c.name)) else {
                    self.missing = true;
                    return Ok(Rw::Same(e));
                };
                // stamps the output's type and nullability
                return Ok(Rw::New(SqlExpr::Column(build::column_in(
                    Some(self.alias),
                    self.outs,
                    name,
                ))));
            }
            Ok(Rw::Same(e))
        })
    }
}

#[cfg(test)]
mod tests {
    //! Main's `CorrelatedFiltersAsJoinsTest` (`0387cc567b`, `d558865202`; a Java test of the pass's internals, retired
    //! with the Java pass), its assertions held to the Rust pass over the same trees.
    use super::CorrelatedFiltersAsJoins;
    use crate::H2;
    use crate::build;
    use crate::renderer::AnsiSqlRenderer;
    use crate::rewriter::rewrite;
    use lite_sql::{
        Column, JoinKind, NameQuoting, Origin, OutputCol, Scalar, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource,
        SqlType, TypeFact,
    };

    fn table(name: &str, alias: &str, columns: &[&str]) -> SqlSource {
        SqlSource::Table {
            name: name.to_owned(),
            alias: alias.to_owned(),
            outputs: columns
                .iter()
                .map(|c| OutputCol {
                    name: (*c).to_owned(),
                    r#type: SqlType::Scalar(Scalar::Bigint),
                    nullable: true,
                    origin: Origin::Physical,
                })
                .collect(),
            call: false,
            stored_types: Vec::new(),
            quoting: NameQuoting::default(),
        }
    }

    fn physical(table: Option<&str>, name: &str) -> SqlExpr {
        SqlExpr::Column(Column {
            table: table.map(str::to_owned),
            name: name.to_owned(),
            r#type: TypeFact::Unknown,
            origin: Some(Origin::Physical),
        })
    }

    fn l() -> SqlSource {
        table("L", "l0", &["k", "a"])
    }

    fn r() -> SqlSource {
        table("R", "r0", &["k", "b"])
    }

    fn same_key() -> SqlExpr {
        build::call(SqlFn::Equal, vec![physical(Some("r0"), "k"), physical(Some("l0"), "k")])
    }

    fn star_of(from: SqlSource) -> SqlSelect {
        build::star_of(from).unwrap()
    }

    fn filtered(by: SqlExpr) -> SqlSelect {
        build::with_where(star_of(r()), Some(by)).unwrap()
    }

    fn lateral_over(inner: SqlSelect, kind: JoinKind, on: Option<SqlExpr>) -> SqlQuery {
        let j = build::join(l(), build::subselect(build::query(inner), "t1", None), kind, on).unwrap();
        build::query(star_of(j))
    }

    fn rewritten(q: SqlQuery) -> SqlSource {
        let SqlQuery::Select(s) = rewrite(&mut CorrelatedFiltersAsJoins, q).unwrap().into_inner() else {
            panic!("a select")
        };
        s.from
    }

    fn join_parts(s: &SqlSource) -> (JoinKind, &SqlSource, Option<&SqlExpr>) {
        let SqlSource::Join { kind, right, on, .. } = s else {
            panic!("a join: {s:?}")
        };
        (*kind, right, on.as_deref())
    }

    fn inner_select(s: &SqlSource) -> &SqlSelect {
        let SqlSource::Subselect { inner, .. } = s else {
            panic!("a subselect")
        };
        let SqlQuery::Select(i) = inner.as_ref() else {
            panic!("a select")
        };
        i
    }

    #[test]
    fn a_filter_correlated_to_the_row_before_is_an_inner_join_on_it() {
        let from = rewritten(lateral_over(filtered(same_key()), JoinKind::CrossLateral, None));
        let (kind, right, on) = join_parts(&from);
        assert_eq!(kind, JoinKind::Inner);
        let SqlSource::Subselect { alias, .. } = right else {
            panic!()
        };
        assert_eq!(
            alias, "t1",
            "the subquery keeps its alias, so the join's columns are unchanged"
        );
        assert!(inner_select(right).r#where.is_none(), "the filter left the subquery");
        let Some(SqlExpr::Call {
            r#fn: SqlFn::Equal,
            args,
            ..
        }) = on
        else {
            panic!("an equality")
        };
        let [SqlExpr::Column(inner), SqlExpr::Column(outer)] = args.as_slice() else {
            panic!()
        };
        assert_eq!((inner.table.as_deref(), inner.name.as_str()), (Some("t1"), "k"));
        assert_eq!((outer.table.as_deref(), outer.name.as_str()), (Some("l0"), "k"));
    }

    #[test]
    fn a_conjunct_of_the_subquerys_own_stays_inside() {
        let local = build::call(SqlFn::Equal, vec![physical(Some("r0"), "b"), build::int_lit(1)]);
        let both = build::call(SqlFn::And, vec![same_key(), local.clone()]);
        let from = rewritten(lateral_over(filtered(both), JoinKind::CrossLateral, None));
        let (kind, right, on) = join_parts(&from);
        assert_eq!(kind, JoinKind::Inner);
        assert_eq!(inner_select(right).r#where.as_ref(), Some(&local));
        assert!(
            matches!(on, Some(SqlExpr::Call { r#fn: SqlFn::Equal, .. })),
            "one conjunct moved"
        );
    }

    #[test]
    fn an_inner_column_is_read_by_the_name_it_is_projected_under() {
        let mut inner = star_of(r());
        inner.projections = vec![build::projection(physical(Some("r0"), "k"), Some("key".to_owned()), None).unwrap()];
        let inner = build::with_where(build::select(inner).unwrap(), Some(same_key())).unwrap();
        let from = rewritten(lateral_over(inner, JoinKind::CrossLateral, None));
        let Some(SqlExpr::Call { args, .. }) = join_parts(&from).2 else {
            panic!()
        };
        let SqlExpr::Column(read) = &args[0] else { panic!() };
        assert_eq!((read.table.as_deref(), read.name.as_str()), (Some("t1"), "key"));
    }

    #[test]
    fn a_lateral_of_any_other_shape_comes_back_as_it_was() {
        let projected = |e: SqlExpr, name: &str| {
            let mut s = star_of(r());
            s.projections = vec![build::projection(e, Some(name.to_owned()), None).unwrap()];
            build::with_where(build::select(s).unwrap(), Some(same_key())).unwrap()
        };
        let others = vec![
            build::with_limit(filtered(same_key()), Some(1)).unwrap(),
            build::with_distinct(filtered(same_key())).unwrap(),
            // a filter on a column the subquery does not output
            projected(physical(Some("r0"), "b"), "b"),
            // the row before it read in a projection
            projected(physical(Some("l0"), "a"), "a"),
            // no filter at all
            star_of(r()),
        ];
        for inner in others {
            let given = lateral_over(inner, JoinKind::CrossLateral, None);
            let SqlQuery::Select(g) = &given else { panic!() };
            let before = g.from.clone();
            assert_eq!(rewritten(given), before);
        }
    }

    #[test]
    fn a_left_lateral_is_a_left_join_and_any_comparison_moves() {
        let below = build::call(SqlFn::Less, vec![physical(Some("r0"), "k"), physical(Some("l0"), "k")]);
        let from = rewritten(lateral_over(
            filtered(below),
            JoinKind::LeftLateral,
            Some(build::bool_lit(true)),
        ));
        let (kind, right, on) = join_parts(&from);
        assert_eq!(kind, JoinKind::Left);
        assert!(matches!(on, Some(SqlExpr::Call { r#fn: SqlFn::Less, .. })));
        assert!(inner_select(right).r#where.is_none());
    }

    #[test]
    fn a_column_with_no_table_or_a_value_drawn_afresh_leaves_the_lateral_as_it_was() {
        let unqualified = build::call(SqlFn::Equal, vec![physical(None, "b"), build::int_lit(1)]);
        let drawn = build::call(
            SqlFn::Less,
            vec![build::call(SqlFn::Random, vec![]), build::float_lit(0.5)],
        );
        for local in [unqualified, drawn] {
            let given = lateral_over(
                filtered(build::call(SqlFn::And, vec![same_key(), local])),
                JoinKind::CrossLateral,
                None,
            );
            let SqlQuery::Select(g) = &given else { panic!() };
            let before = g.from.clone();
            assert_eq!(rewritten(given), before);
        }
    }

    #[test]
    fn h2_runs_it_after_its_other_lateral_passes() {
        let order: Vec<&str> = H2::new().passes().iter().map(|p| p.name()).collect();
        let at = |n: &str| {
            order
                .iter()
                .position(|x| *x == n)
                .unwrap_or_else(|| panic!("{n}: {order:?}"))
        };
        assert!(at("ConstantLateralsAsRows") < at("LateralExplodeToUnion"));
        assert!(at("LateralExplodeToUnion") < at("CorrelatedFiltersAsJoins"));
    }
}
