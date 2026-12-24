// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! A window whose ROWS frame reaches past a database's limit as a RANGE frame over its rows' numbers (Java's
//! `LongRowsFramesAsRanges`, main's `c77bb9948`, docs/TS_DECISIONS_2026_11_07.md item 10; merged 2026-11-23): Snowflake's
//! 1000 rows. The select's FROM, after its WHERE, is numbered in a select below, by ROW_NUMBER over the window's
//! partition and order; the window is ordered by that number, its bounds kept: ROWS `n` PRECEDING is RANGE `n`
//! PRECEDING over a row's number, and a RANGE frame over a number has no limit. Only the aggregates the database takes
//! over such a frame are written so; any other, and a select whose rows are not its FROM's (grouped, distinct, joined),
//! is refused by name.

use crate::build;
use crate::carrier::map_children;
use crate::refusal::Refusal;
use crate::rewriter::{Rw, SqlRewriter, rewrite};
use crate::typing::{children, source_alias, source_outputs};
use lite_sql::{
    AggFn, Bound, Column, Frame, FrameKind, Offset, Origin, OutputCol, Projection, Scalar, SortKey, SqlAgg, SqlExpr,
    SqlQuery, SqlSelect, SqlSource, SqlType,
};

/// Java's `LongRowsFramesAsRanges(database, limit, overNumbers)`.
#[derive(Debug)]
pub struct LongRowsFramesAsRanges {
    /// The database's name, for a refusal.
    database: &'static str,
    /// The most rows a ROWS frame holds there, and the farthest offset.
    limit: i64,
    /// The aggregates written over a RANGE frame of the rows' numbers.
    over_numbers: &'static [AggFn],
    /// Numbers each rewritten select's row numbers across the statement.
    next: usize,
}

impl LongRowsFramesAsRanges {
    pub fn new(database: &'static str, limit: i64, over_numbers: &'static [AggFn]) -> LongRowsFramesAsRanges {
        LongRowsFramesAsRanges {
            database,
            limit,
            over_numbers,
            next: 0,
        }
    }

    /// Whether a ROWS frame holds more rows than the limit, or reaches an offset past it.
    fn past(&self, f: Option<&Frame>) -> Result<bool, Refusal> {
        let Some(f) = f else {
            return Ok(false);
        };
        let interval = |b: &Bound| matches!(b, Bound::IntervalPreceding { .. } | Bound::IntervalFollowing { .. });
        if f.kind != FrameKind::Rows || f.computed() || interval(&f.from) || interval(&f.to) {
            // a frame of rows by number alone (an interval's frame is RANGE, a computed one checked)
            return Ok(false);
        }
        let from = offset(&f.from)?;
        let to = offset(&f.to)?;
        let limit = self.limit;
        if from.is_some_and(|v| v.wrapping_abs() > limit) || to.is_some_and(|v| v.wrapping_abs() > limit) {
            return Ok(true);
        }
        Ok(matches!((from, to), (Some(from), Some(to)) if to.wrapping_sub(from).wrapping_add(1) > limit))
    }

    /// Each window call of `e` whose ROWS frame is past the limit, into `out`.
    fn collect(&self, e: &SqlExpr, out: &mut Vec<SqlExpr>) -> Result<(), Refusal> {
        if let SqlExpr::WindowCall { frame, .. } = e
            && self.past(frame.as_ref())?
        {
            out.push(e.clone());
            return Ok(());
        }
        for c in children(e) {
            self.collect(&c, out)?;
        }
        Ok(())
    }

    /// The aggregates written over the rows' numbers, as Java's `EnumSet` prints them.
    fn over_numbers_text(&self) -> String {
        let names: Vec<&str> = AggFn::ALL
            .iter()
            .filter(|f| self.over_numbers.contains(f))
            .map(|f| f.as_str())
            .collect();
        format!("[{}]", names.join(", "))
    }
}

/// A window's partition and order: what one row number numbers (Java's `List.of(partitionBy, orderBy)`).
type WindowKey = (Vec<SqlExpr>, Vec<SortKey>);

/// A bound's offset from the current row (preceding negative), or none when unbounded.
fn offset(b: &Bound) -> Result<Option<i64>, Refusal> {
    Ok(match b {
        Bound::Preceding { offset } => Some(long_value(offset).wrapping_neg()),
        Bound::Following { offset } => Some(long_value(offset)),
        Bound::CurrentRow => Some(0),
        Bound::UnboundedPreceding | Bound::UnboundedFollowing => None,
        other => {
            return Err(Refusal::illegal_state(format!(
                "a frame's offset read where it has none: {}",
                crate::mongodb::java_text::bound(other)
            )));
        }
    })
}

/// Java's `Number.longValue()`.
fn long_value(n: &Offset) -> i64 {
    match n {
        Offset::Int(v) => *v,
        // a double's (long) cast saturates
        Offset::Float(v) => v.value() as i64,
        Offset::Dec(v) => v
            .as_str()
            .split(['.', 'E', 'e'])
            .next()
            .and_then(|i| i.parse().ok())
            .unwrap_or(0),
    }
}

/// A window function's name (Java's `name`).
fn fn_name(f: &SqlAgg) -> &'static str {
    match f {
        SqlAgg::Reducer(r) => r.r#fn.as_str(),
        SqlAgg::RankingFn { r#fn, .. } | SqlAgg::ValueFn { r#fn, .. } => r#fn.as_str(),
    }
}

/// `e` read above the rows' subselect (Java's `above`, main's #153, the setup-SQL build's fold, 2026-12-05): a stored
/// column of the FROM (`alias`) is there the subselect's own label, so it is DERIVED -- spelled as the label is, not as
/// the store's name is (a dialect that folds a store's bare names, Snowflake's, spells the two apart). `None`: `e`.
fn above(e: &SqlExpr, alias: &str) -> Result<Option<SqlExpr>, Refusal> {
    if let SqlExpr::Column(c) = e
        && c.table.as_deref() == Some(alias)
        && c.origin == Some(Origin::Physical)
    {
        return Ok(Some(SqlExpr::Column(Column {
            origin: Some(Origin::Derived),
            ..c.clone()
        })));
    }
    map_children(e, &mut |c| above(c, alias))
}

/// `above(substitute(e, replaced), alias)`, as Java composes them (`None`: `e` itself).
fn substitute_above(e: &SqlExpr, replaced: &[(SqlExpr, SqlExpr)], alias: &str) -> Result<Option<SqlExpr>, Refusal> {
    let substituted = substitute(e, replaced)?;
    let lifted = above(substituted.as_ref().unwrap_or(e), alias)?;
    Ok(lifted.or(substituted))
}

/// `e` with each window of `replaced` its replacement (`None`: `e` itself).
fn substitute(e: &SqlExpr, replaced: &[(SqlExpr, SqlExpr)]) -> Result<Option<SqlExpr>, Refusal> {
    if let Some((_, r)) = replaced.iter().find(|(w, _)| w == e) {
        return Ok(Some(r.clone()));
    }
    map_children(e, &mut |c| substitute(c, replaced))
}

impl SqlRewriter for LongRowsFramesAsRanges {
    fn name(&self) -> &'static str {
        "LongRowsFramesAsRanges"
    }

    fn rewrite_root(&mut self, q: SqlQuery) -> Result<SqlQuery, Refusal> {
        self.next = 0;
        Ok(rewrite(self, q)?.into_inner())
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::select_owned(s, |s| {
            let mut calls = Vec::new();
            for p in &s.projections {
                self.collect(&p.expr, &mut calls)?;
            }
            if let Some(q) = &s.qualify {
                self.collect(q, &mut calls)?;
            }
            for k in &s.order_by {
                self.collect(&k.expr, &mut calls)?;
            }
            if calls.is_empty() {
                return Ok(Rw::Same(build::query(s)));
            }
            for w in &calls {
                let SqlExpr::WindowCall { r#fn, .. } = w else {
                    unreachable!("a collected window")
                };
                if !matches!(r#fn.as_ref(), SqlAgg::Reducer(r) if self.over_numbers.contains(&r.r#fn)) {
                    return Err(Refusal::capability(format!(
                        "{} over a ROWS frame of more than {} rows reached {} (its limit; the aggregates written over the \
                     rows' numbers: {})",
                        fn_name(r#fn),
                        self.limit,
                        self.database,
                        self.over_numbers_text()
                    )));
                }
            }
            if !s.group_by.is_empty()
                || s.having.is_some()
                || s.distinct
                || matches!(s.from, SqlSource::Join { .. } | SqlSource::Dual)
                || source_outputs(&s.from).is_empty()
            {
                return Err(Refusal::capability(format!(
                    "a window of a ROWS frame of more than {} rows over grouped, distinct or joined rows reached {} (its \
                 limit)",
                    self.limit, self.database
                )));
            }
            let alias = source_alias(&s.from)?.to_owned();
            let stem = format!("__rn{}", self.next);
            self.next += 1;
            let from_outputs: Vec<OutputCol> = source_outputs(&s.from).to_vec();
            let mut below: Vec<Projection> = Vec::new();
            for oc in &from_outputs {
                below.push(build::projection(
                    SqlExpr::Column(build::column_of(Some(&alias), oc)),
                    Some(oc.name.clone()),
                    Some(oc.clone()),
                )?);
            }
            // one number per partition and order
            let mut numbers: Vec<(WindowKey, SqlExpr)> = Vec::new();
            let mut replaced: Vec<(SqlExpr, SqlExpr)> = Vec::new();
            for w in &calls {
                if replaced.iter().any(|(k, _)| k == w) {
                    continue;
                }
                let SqlExpr::WindowCall {
                    r#fn,
                    partition_by,
                    order_by,
                    frame,
                    ..
                } = w
                else {
                    unreachable!("a collected window")
                };
                let key = (partition_by.clone(), order_by.clone());
                let number = match numbers.iter().find(|(k, _)| *k == key) {
                    Some((_, n)) => n.clone(),
                    None => {
                        let out = build::output_col(
                            &format!("{stem}_{}", numbers.len()),
                            SqlType::Scalar(Scalar::Bigint),
                            false,
                        );
                        below.push(build::projection(
                            build::window_call(
                                SqlAgg::RankingFn {
                                    r#fn: AggFn::RowNumber,
                                    args: Vec::new(),
                                },
                                partition_by.clone(),
                                order_by.clone(),
                                None,
                            ),
                            Some(out.name.clone()),
                            Some(out.clone()),
                        )?);
                        let n = SqlExpr::Column(build::column_of(Some(&alias), &out));
                        numbers.push((key, n.clone()));
                        n
                    }
                };
                let f = frame
                    .as_ref()
                    .ok_or_else(|| Refusal::null_pointer("a collected window's frame"))?;
                replaced.push((
                    w.clone(),
                    build::window_call(
                        r#fn.as_ref().clone(),
                        partition_by.clone(),
                        vec![build::sort_key(number, true, None, None)],
                        Some(Frame {
                            kind: FrameKind::Range,
                            from: f.from.clone(),
                            to: f.to.clone(),
                            checked: false,
                        }),
                    ),
                ));
            }
            let rows = build::select(SqlSelect {
                projections: below,
                distinct: false,
                from: s.from.clone(),
                r#where: s.r#where.clone(),
                group_by: Vec::new(),
                having: None,
                qualify: None,
                order_by: Vec::new(),
                limit: None,
                offset: None,
                outputs: Vec::new(),
            })?;
            let mut ps = Vec::new();
            for p in &s.projections {
                if let SqlExpr::Star { table, .. } = &p.expr
                    && table.as_deref().is_none_or(|t| t == alias)
                {
                    // the FROM's own columns, never the numbers
                    for oc in &from_outputs {
                        ps.push(build::projection(
                            SqlExpr::Column(build::column_of(Some(&alias), oc)),
                            Some(oc.name.clone()),
                            Some(oc.clone()),
                        )?);
                    }
                    continue;
                }
                match substitute_above(&p.expr, &replaced, &alias)? {
                    None => ps.push(p.clone()),
                    Some(x) => ps.push(build::projection(x, p.alias.clone(), p.out.clone())?),
                }
            }
            let mut order = Vec::new();
            for k in &s.order_by {
                match substitute_above(&k.expr, &replaced, &alias)? {
                    None => order.push(k.clone()),
                    Some(e) => order.push(build::sort_key(e, k.ascending, k.null_order, k.output_name.clone())),
                }
            }
            let qualify = match &s.qualify {
                None => None,
                Some(q) => Some(substitute_above(q, &replaced, &alias)?.unwrap_or_else(|| q.clone())),
            };
            Ok(Rw::New(build::query(build::select(SqlSelect {
                projections: ps,
                distinct: false,
                from: build::subselect(build::query(rows), &alias, None),
                r#where: None,
                group_by: Vec::new(),
                having: None,
                qualify,
                order_by: order,
                limit: s.limit,
                offset: s.offset,
                outputs: s.outputs,
            })?)))
        })
    }
}
