// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! main's select passes (merged 2026-11-23, stage A), each its Java class ported
//! (`core/src/main/java/com/legend/sql/dialect/<Name>.java` at `4dfbb5b76`):
//!
//! - [`ProjectionWrapsFold`] (`07ce4597b`): a projection-only wrap folded into its one subselect (H2);
//! - [`SelectMerge`] (`5b7803675`, `c4afec56d`, `3b9e7d185`, `89774c3ce`): a select over one subselect written over
//!   the subselect's source, where the rows, values and raises are kept (DuckDB, H2, SQLite, Postgres, ClickHouse,
//!   Snowflake);
//! - [`SelectLayers`] (`8b948df5d`, #169): a chain of windowed levels laid out again, each value once at its lowest
//!   level (the same dialects).
//!
//! Each takes the dialect's bare label rule ([`BareLabel`]: how the database labels a table's column the dialect
//! writes from its declared name), read by `named_as`. Each rebuilds through [`crate::build`] (Java's constructors)
//! and answers [`Rw::Same`] exactly where Java hands back its input.

use crate::build;
use crate::refusal::Refusal;
use crate::rewriter::{Rw, SqlRewriter, rewrite_expr};
use crate::typing::{aggregates_select, children, raises_nothing};
use lite_sql::{
    Origin, OutputCol, Projection, SortKey, SqlAgg, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource, TypeFact,
};
use std::borrow::Cow;
use std::collections::{HashMap, HashSet};
use std::hash::{Hash, Hasher};
use std::ops::ControlFlow;

#[cfg(test)]
mod alias_twin_tests;
#[cfg(test)]
mod queried_twin_tests;
#[cfg(test)]
mod tests;

/// How the database labels a table's column the dialect writes from its declared name (Java's `bareLabel`
/// operator): the name as written (DuckDB, SQLite, ClickHouse; Snowflake, which quotes every name), folded to lower
/// case (Postgres) or to upper case (H2).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BareLabel {
    AsWritten,
    Lower,
    Upper,
}

impl BareLabel {
    fn apply(self, name: &str) -> String {
        match self {
            BareLabel::AsWritten => name.to_owned(),
            BareLabel::Lower => name.to_lowercase(),
            BareLabel::Upper => name.to_uppercase(),
        }
    }
}

/// `SqlSelect.Projection.outputName()`: the alias, else a bare column's own name (a stored read's column's).
fn output_name(p: &Projection) -> Option<String> {
    output_name_of(p).map(str::to_owned)
}

/// [`output_name`], read where it is held.
fn output_name_of(p: &Projection) -> Option<&str> {
    match (&p.alias, &p.expr) {
        (Some(a), _) => Some(a),
        (None, SqlExpr::Column(c)) => Some(&c.name),
        (None, SqlExpr::StoredRead { column, .. }) => Some(&column.name),
        _ => None,
    }
}

fn same(s: impl Into<Box<SqlSelect>>) -> Result<Rw<SqlQuery>, Refusal> {
    Ok(Rw::Same(build::query(s)))
}

/// The eleven-argument `new SqlSelect(...)`: its outputs rebuilt from its projections.
#[allow(clippy::too_many_arguments)]
fn select_of(
    projections: Vec<Projection>,
    distinct: bool,
    from: SqlSource,
    r#where: Option<SqlExpr>,
    group_by: Vec<SqlExpr>,
    having: Option<SqlExpr>,
    qualify: Option<SqlExpr>,
    order_by: Vec<SortKey>,
    limit: Option<i64>,
    offset: Option<i64>,
    outputs: Vec<OutputCol>,
) -> Result<SqlSelect, Refusal> {
    build::select(SqlSelect {
        projections,
        distinct,
        from,
        r#where,
        group_by,
        having,
        qualify,
        order_by,
        limit,
        offset,
        outputs,
    })
}

/// An expression walk with the rewriter's own traversal and one post-children hook (Java's `SqlRewriter` subclasses
/// that override `expr` alone, applied with `rewriteExpr`).
struct ExprHook<F: FnMut(SqlExpr) -> Result<Rw<SqlExpr>, Refusal>>(F);

impl<F: FnMut(SqlExpr) -> Result<Rw<SqlExpr>, Refusal>> SqlRewriter for ExprHook<F> {
    fn name(&self) -> &'static str {
        "SqlRewriter"
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        crate::rewriter::expr_owned(e, |e| (self.0)(e))
    }
}

/// `e` rewritten by `hook` at every node, children first (Java's `rewriteExpr` of an anonymous rewriter).
fn walk(e: SqlExpr, hook: impl FnMut(SqlExpr) -> Result<Rw<SqlExpr>, Refusal>) -> Result<SqlExpr, Refusal> {
    Ok(rewrite_expr(&mut ExprHook(hook), e)?.into_inner())
}

/// Java's `SelectMerge.namedAs`: whether `e` is a column a select answers under `name` with no alias, so the alias may
/// go -- a DERIVED column or one declared quoted, or a table's own column the database labels as the name itself.
pub fn named_as(e: &SqlExpr, name: &str, bare: BareLabel) -> bool {
    let SqlExpr::Column(c) = e else {
        return false;
    };
    if c.name != name {
        return false;
    }
    match c.origin {
        Some(Origin::Derived) | Some(Origin::PhysicalQuoted) => true,
        Some(Origin::Physical) => bare.apply(name) == name,
        _ => false,
    }
}

fn is_call(e: &SqlExpr, f: SqlFn) -> bool {
    matches!(e, SqlExpr::Call { r#fn, .. } if *r#fn == f)
}

// ==================================================================
// ProjectionWrapsFold
// ==================================================================

/// A PROJECTION-ONLY WRAP FOLDED INTO ITS SOURCE (Java's `ProjectionWrapsFold`, H2): a select that only names or
/// narrows the columns of its one subselect is that subselect with its columns under the outer names, where narrowing
/// it cannot change its rows or its order.
#[derive(Debug)]
pub struct ProjectionWrapsFold {
    bare: BareLabel,
}

impl ProjectionWrapsFold {
    pub fn new(bare: BareLabel) -> ProjectionWrapsFold {
        ProjectionWrapsFold { bare }
    }
}

/// Whether `s` does nothing but project its source's columns.
fn wrap_only(s: &SqlSelect) -> bool {
    !s.projections.is_empty()
        && !s.distinct
        && s.r#where.is_none()
        && s.group_by.is_empty()
        && s.having.is_none()
        && s.qualify.is_none()
        && s.order_by.is_empty()
        && s.limit.is_none()
        && s.offset.is_none()
}

/// Whether narrowing `inner`'s columns keeps its rows and their order.
fn foldable(inner: &SqlSelect) -> bool {
    !inner.projections.is_empty()
        && !inner.distinct
        && inner.order_by.is_empty()
        && inner.limit.is_none()
        && inner.offset.is_none()
}

impl SqlRewriter for ProjectionWrapsFold {
    fn name(&self) -> &'static str {
        "ProjectionWrapsFold"
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::select_boxed(s, |s| {
            let (SqlSource::Subselect { inner, alias, .. }, true) = (&s.from, wrap_only(&s)) else {
                return same(s);
            };
            let SqlQuery::Select(inner) = inner.as_ref() else {
                return same(s);
            };
            if !foldable(inner) {
                return same(s);
            }
            let mut by_name: HashMap<String, &Projection> = HashMap::new();
            for p in &inner.projections {
                let name = output_name(p);
                let Some(name) = name.filter(|_| !matches!(p.expr, SqlExpr::Star { .. })) else {
                    return same(s);
                };
                if by_name.insert(name, p).is_some() {
                    return same(s);
                }
            }
            let mut folded = Vec::with_capacity(s.projections.len());
            let mut reads: HashMap<String, usize> = HashMap::new();
            for p in &s.projections {
                let name = output_name(p);
                let (SqlExpr::Column(c), Some(name)) = (&p.expr, name) else {
                    return same(s);
                };
                if c.table.as_deref() != Some(alias.as_str()) {
                    return same(s);
                }
                let Some(source) = by_name.get(&c.name) else {
                    return same(s);
                };
                // a value the subselect computes is computed once: read twice, it would be written twice (SelectMerge's
                // rule, the final review of PR #81, 2026-11-09)
                let n = reads.entry(c.name.clone()).or_insert(0);
                *n += 1;
                if *n > 1 && !matches!(source.expr, SqlExpr::Column(_)) {
                    return same(s);
                }
                let named = named_as(&source.expr, &name, self.bare);
                folded.push(build::projection(
                    source.expr.clone(),
                    if named { None } else { Some(name) },
                    p.out.clone(),
                )?);
            }
            // a column the wrap does not read is dropped only where it keeps the rows and raises nothing
            for (name, p) in &by_name {
                if !reads.contains_key(name) && !raises_nothing(&p.expr) {
                    return same(s);
                }
            }
            let SqlSource::Subselect { inner, .. } = s.from else {
                unreachable!("matched above")
            };
            let SqlQuery::Select(inner) = *inner else {
                unreachable!("matched above")
            };
            let inner = *inner;
            Ok(Rw::New(build::query(select_of(
                folded,
                false,
                inner.from,
                inner.r#where,
                inner.group_by,
                inner.having,
                inner.qualify,
                inner.order_by,
                inner.limit,
                inner.offset,
                s.outputs,
            )?)))
        })
    }
}

// ==================================================================
// SelectMerge
// ==================================================================

/// A SELECT OVER ONE SUBSELECT MERGED INTO IT (Java's `SelectMerge`, 2026-11-04): where the merge keeps every row,
/// every value and every raise, the outer select is written over the subselect's own source with the subselect's
/// expressions in place of its columns. Not on the engine-text printers.
#[derive(Debug)]
pub struct SelectMerge {
    bare: BareLabel,
    queried: Queried,
}

impl SelectMerge {
    /// Java's `new SelectMerge(bareLabel, queried)` (main's `e201769df3`, merged 2026-11-30).
    pub fn new(bare: BareLabel, queried: Queried) -> SelectMerge {
        SelectMerge { bare, queried }
    }
}

/// Whether the dialect writes an expression's operands inside a query of its own (Java's `SelectMerge.queried`, main's
/// H11 record §8 P1, `e201769df3`, merged 2026-11-30): a value of the subselect's level (a window's, an aggregate's, an
/// UNNEST's) read there would be computed over that query's rows, so it stays the subselect's column.
#[derive(Debug, Clone, Copy)]
pub enum Queried {
    /// Java's `SelectMerge.IN_PLACE`: every operation's operands written in its own select (DuckDB, H2, ClickHouse,
    /// Snowflake).
    InPlace,
    /// Java's `SelectMerge.queriedBy(fns)`: a call of one of `fns` (by `SqlFn`'s name), and every expression that is not
    /// a leaf, a parenthesis or a CASE (SQLite, Postgres).
    By(&'static [&'static str]),
}

impl Queried {
    fn test(self, e: &SqlExpr) -> bool {
        match self {
            Queried::InPlace => false,
            Queried::By(fns) => queried_by(fns, e),
        }
    }
}

/// Java's `queriedBy(fns)` rule, exhaustive over the MIR's expressions, so a new one is decided here.
fn queried_by(fns: &[&str], e: &SqlExpr) -> bool {
    match e {
        SqlExpr::Call { r#fn, .. } => fns.contains(&r#fn.as_str()),
        SqlExpr::Column(_)
        | SqlExpr::Star { .. }
        | SqlExpr::StarExcept { .. }
        | SqlExpr::StringLit { .. }
        | SqlExpr::IntLit { .. }
        | SqlExpr::FloatLit { .. }
        | SqlExpr::DecimalLit { .. }
        | SqlExpr::BoolLit { .. }
        | SqlExpr::NullLit { .. }
        | SqlExpr::DateLit { .. }
        | SqlExpr::TimestampLit { .. }
        | SqlExpr::TimeLit { .. }
        | SqlExpr::FormatLit { .. }
        | SqlExpr::DatePartLit { .. }
        | SqlExpr::JsonKindLit { .. }
        | SqlExpr::TypeNameLit { .. }
        | SqlExpr::PlanParam { .. }
        | SqlExpr::KeyCell { .. }
        | SqlExpr::RowOrder { .. }
        | SqlExpr::Group { .. }
        | SqlExpr::Case { .. } => false,
        SqlExpr::ArrayLit { .. }
        | SqlExpr::OrderedListAgg { .. }
        | SqlExpr::JsonArray { .. }
        | SqlExpr::StructLit { .. }
        | SqlExpr::StructGet { .. }
        | SqlExpr::Exists { .. }
        | SqlExpr::ScalarSubquery { .. }
        | SqlExpr::CheckedOne { .. }
        | SqlExpr::CheckedDefects { .. }
        | SqlExpr::CheckedChildValue { .. }
        | SqlExpr::InSubquery { .. }
        | SqlExpr::Quantified { .. }
        | SqlExpr::CompactList { .. }
        | SqlExpr::Tagged { .. }
        | SqlExpr::TaggedList { .. }
        | SqlExpr::RaiseText { .. }
        | SqlExpr::WindowCall { .. }
        | SqlExpr::Lambda(_)
        | SqlExpr::Cast { .. }
        | SqlExpr::FoldCall { .. }
        | SqlExpr::JsonObject { .. }
        | SqlExpr::JsonArrayAgg { .. }
        | SqlExpr::ReduceCollection { .. }
        | SqlExpr::Membership { .. }
        | SqlExpr::StoredRead { .. }
        | SqlExpr::Reducer(_) => true,
    }
}

impl SqlRewriter for SelectMerge {
    fn name(&self) -> &'static str {
        "SelectMerge"
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::select_boxed(s, |s| {
            let mut out = s;
            let mut changed = false;
            while let Some(next) = merged(&mut out, self.bare, self.queried)? {
                *out = next;
                changed = true;
            }
            let q = build::query(out);
            Ok(if changed { Rw::New(q) } else { Rw::Same(q) })
        })
    }
}

/// Whether `e` reads no column: a constant, whatever its spelling.
fn constant(e: &SqlExpr) -> bool {
    if matches!(e, SqlExpr::Column(_) | SqlExpr::WindowCall { .. }) || aggregates_select(e) {
        return false;
    }
    crate::typing::all_children(e, constant)
}

/// Whether `e` holds an aggregate or an UNNEST: a value of its select's groups or its rows' count.
fn grouping(e: &SqlExpr) -> bool {
    if matches!(e, SqlExpr::WindowCall { .. }) {
        return false;
    }
    if aggregates_select(e) || is_call(e, SqlFn::Unnest) {
        return true;
    }
    crate::typing::any_child(e, grouping)
}

/// Whether `e` holds an aggregate, a window or an UNNEST: a value of its select's level, not of a row of its source.
fn levelled(e: &SqlExpr) -> bool {
    if matches!(e, SqlExpr::WindowCall { .. }) || aggregates_select(e) || is_call(e, SqlFn::Unnest) {
        return true;
    }
    crate::typing::any_child(e, levelled)
}

/// The outer select's reads of the subselect `alias` (Java's `SelectMerge.Reads`): each column's count, the ones read
/// as a projection of their own, whether it aggregates or has a window, and whether it reads in a way the pass does not
/// follow.
struct Reads {
    alias: String,
    queried_by: Queried,
    count: HashMap<String, usize>,
    /// the subselect's columns read inside an expression the dialect writes as a query of its own
    queried: HashSet<String>,
    bare: HashSet<String>,
    refused: bool,
    levelled: bool,
    grouping: bool,
    windowed: HashSet<String>,
}

impl Reads {
    fn new(alias: &str, queried_by: Queried) -> Reads {
        Reads {
            alias: alias.to_owned(),
            queried_by,
            count: HashMap::new(),
            queried: HashSet::new(),
            bare: HashSet::new(),
            refused: false,
            levelled: false,
            grouping: false,
            windowed: HashSet::new(),
        }
    }

    /// The outer select's reads: its projections' (`projections`: its own, or a star's columns), then each clause's.
    /// (Each expression is walked where it is held: the reader's hook hands every node back, so the walk changes
    /// none.)
    fn of(
        &mut self,
        projections: &mut [Projection],
        r#where: &mut Option<SqlExpr>,
        group_by: &mut [SqlExpr],
        having: &mut Option<SqlExpr>,
        qualify: &mut Option<SqlExpr>,
        order_by: &mut [SortKey],
    ) -> Result<(), Refusal> {
        for p in projections {
            if let SqlExpr::Column(c) = &p.expr
                && c.table.as_deref() == Some(self.alias.as_str())
            {
                self.bare.insert(c.name.clone());
            }
            self.read(&mut p.expr)?;
        }
        if let Some(w) = r#where {
            self.read(w)?;
        }
        for g in group_by {
            self.read(g)?;
        }
        if let Some(h) = having {
            self.read(h)?;
        }
        if let Some(q) = qualify {
            self.read(q)?;
        }
        for k in order_by {
            self.read(&mut k.expr)?;
        }
        Ok(())
    }

    /// Whether the select orders by a value of the subselect's level (an aggregate, a window).
    fn orders_by(&self, order_by: &mut [SortKey], by_name: &HashMap<&str, &SqlExpr>) -> Result<bool, Refusal> {
        for k in order_by {
            let mut key_reads = Reads::new(&self.alias, self.queried_by);
            key_reads.walk(&mut k.expr)?;
            for name in key_reads.count.keys() {
                match by_name.get(name.as_str()) {
                    None => return Ok(true),
                    Some(v) if levelled(v) => return Ok(true),
                    Some(_) => {}
                }
            }
        }
        Ok(false)
    }

    fn read(&mut self, e: &mut SqlExpr) -> Result<(), Refusal> {
        self.levelled |= levelled(e);
        self.grouping |= grouping(e);
        self.in_windows(e)?;
        self.in_queries(e)?;
        self.walk(e)
    }

    /// Each of the subselect's columns read inside an expression of `e` the dialect writes as a query of its own, into
    /// `queried`: all of that expression's reads, its operands' and theirs (Java's `inQueries`).
    fn in_queries(&mut self, e: &SqlExpr) -> Result<(), Refusal> {
        if self.queried_by.test(e) {
            let mut inside = Reads::new(&self.alias, self.queried_by);
            inside.walk(&mut e.clone())?;
            self.queried.extend(inside.count.into_keys());
            return Ok(());
        }
        match crate::typing::each_child(e, |c| match self.in_queries(c) {
            Ok(()) => ControlFlow::Continue(()),
            Err(refused) => ControlFlow::Break(refused),
        }) {
            ControlFlow::Break(refused) => Err(refused),
            ControlFlow::Continue(()) => Ok(()),
        }
    }

    /// Each of the subselect's columns a window in `e` reads, into `windowed`.
    fn in_windows(&mut self, e: &SqlExpr) -> Result<(), Refusal> {
        if let SqlExpr::WindowCall { .. } = e {
            let mut inside = Reads::new(&self.alias, self.queried_by);
            inside.walk(&mut e.clone())?;
            self.windowed.extend(inside.count.into_keys());
            return Ok(());
        }
        match crate::typing::each_child(e, |c| match self.in_windows(c) {
            Ok(()) => ControlFlow::Continue(()),
            Err(refused) => ControlFlow::Break(refused),
        }) {
            ControlFlow::Break(refused) => Err(refused),
            ControlFlow::Continue(()) => Ok(()),
        }
    }

    /// Java's `rewriteExpr(e)` over this reader: its `expr` hook at every node, the rewriter's own walk over `e` where
    /// it is held (no node is changed: the hook reads).
    fn walk(&mut self, e: &mut SqlExpr) -> Result<(), Refusal> {
        let changed = crate::rewriter::rewrite_expr_mut(self, e)?;
        debug_assert!(!changed, "a reader's walk changes no node");
        Ok(())
    }
}

impl SqlRewriter for Reads {
    fn name(&self) -> &'static str {
        "SelectMerge.Reads"
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        crate::rewriter::expr_read(e, |e| {
            match &e {
                SqlExpr::Column(c) => match c.table.as_deref() {
                    None => self.refused = true,
                    Some(t) if t == self.alias => *self.count.entry(c.name.clone()).or_insert(0) += 1,
                    Some(_) => {}
                },
                SqlExpr::Star { .. }
                | SqlExpr::StarExcept { .. }
                | SqlExpr::ScalarSubquery { .. }
                | SqlExpr::Exists { .. }
                | SqlExpr::InSubquery { .. }
                | SqlExpr::Quantified { .. }
                | SqlExpr::Lambda(_) => self.refused = true,
                _ => {}
            }
            Ok(())
        })
    }
}

/// `e` with each column of the subselect `alias` replaced by the subselect's expression for it (Java's
/// `SelectMerge.Substitute`).
fn substitute(e: SqlExpr, alias: &str, by_name: &HashMap<&str, &SqlExpr>) -> Result<SqlExpr, Refusal> {
    walk(e, |x| match &x {
        SqlExpr::Column(c) if c.table.as_deref() == Some(alias) => match by_name.get(c.name.as_str()) {
            // every read was checked to name one of the subselect's columns (merged)
            Some(v) => Ok(Rw::New((*v).clone())),
            None => Err(Refusal::null_pointer(c.name.clone())),
        },
        _ => Ok(Rw::Same(x)),
    })
}

/// `s` merged with its one subselect, or none where the merge could change the answer (Java's `SelectMerge.merged`).
/// None: `s` is as it was given. Merged: the subselect's source and clauses are MOVED into the answer, so `s` is what
/// is left of it and is the caller's to replace (refused: the caller's to drop). What is read to decide is read where
/// it is held -- the subselect's expressions by reference, the outer's walked in place -- and nothing of the
/// subselect's own source is copied; every check, substitution and build is made in the order it was.
fn merged(s: &mut SqlSelect, bare: BareLabel, queried: Queried) -> Result<Option<SqlSelect>, Refusal> {
    let SqlSelect {
        projections: s_projections,
        distinct: s_distinct,
        from: s_from,
        r#where: s_where,
        group_by: s_group_by,
        having: s_having,
        qualify: s_qualify,
        order_by: s_order_by,
        limit: s_limit,
        offset: s_offset,
        outputs: s_outputs,
    } = s;
    let SqlSource::Subselect { inner, alias, .. } = &*s_from else {
        return Ok(None);
    };
    let SqlQuery::Select(inn) = inner.as_ref() else {
        return Ok(None);
    };
    if inn.projections.is_empty()
        || inn.distinct
        || !inn.order_by.is_empty()
        || inn.limit.is_some()
        || inn.offset.is_some()
    {
        return Ok(None);
    }
    let mut by_name: HashMap<&str, &SqlExpr> = HashMap::with_capacity(inn.projections.len());
    for p in &inn.projections {
        let Some(name) = output_name_of(p) else {
            return Ok(None);
        };
        if by_name.insert(name, &p.expr).is_some() {
            return Ok(None);
        }
    }
    // SELECT * (no projections) reads each of the subselect's columns once, under its own name
    let mut star_columns: Vec<Projection>;
    let outer: &mut Vec<Projection> = if !s_projections.is_empty() {
        s_projections
    } else {
        star_columns = inn
            .projections
            .iter()
            .map(|p| {
                let name = output_name_of(p).expect("checked above");
                build::projection(build::derived(Some(alias), name), None, p.out.clone())
            })
            .collect::<Result<_, _>>()?;
        &mut star_columns
    };
    let mut reads = Reads::new(alias, queried);
    reads.of(outer, s_where, s_group_by, s_having, s_qualify, s_order_by)?;
    if reads.refused || !reads.count.keys().all(|k| by_name.contains_key(k.as_str())) {
        return Ok(None);
    }
    // a value of the subselect's level read where the dialect writes a query of its own would be computed there, over
    // that query's rows (main's H11 P1): it stays the subselect's column
    for n in &reads.queried {
        let v = by_name
            .get(n.as_str())
            .ok_or_else(|| Refusal::null_pointer(n.clone()))?;
        if levelled(v) {
            return Ok(None);
        }
    }
    let filters = s_where.is_some() || !s_group_by.is_empty() || s_having.is_some() || s_qualify.is_some();
    // a subselect that groups (or qualifies, or unnests) is one level of its own; one with windows alone takes the
    // outer's windows beside its own where they read none of its levelled values
    let grouped = !inn.group_by.is_empty()
        || inn.having.is_some()
        || inn.qualify.is_some()
        || inn.projections.iter().any(|p| grouping(&p.expr));
    let windowed = inn.projections.iter().any(|p| levelled(&p.expr));
    let in_levels = grouped || windowed;
    if grouped && (filters || reads.levelled || reads.orders_by(s_order_by, &by_name)?) {
        return Ok(None);
    }
    if !grouped
        && windowed
        && (filters
            || reads.grouping
            || reads.orders_by(s_order_by, &by_name)?
            || reads
                .windowed
                .iter()
                .any(|n| by_name.get(n.as_str()).is_none_or(|v| levelled(v))))
    {
        return Ok(None);
    }
    for p in &inn.projections {
        let name = output_name_of(p).expect("checked above");
        let n = reads.count.get(name).copied().unwrap_or(0);
        if n > 1 && !matches!(p.expr, SqlExpr::Column(_)) {
            return Ok(None);
        }
        if !raises_nothing(&p.expr)
            && (n != 1 || !reads.bare.contains(name) || filters || s_limit.is_some() || s_offset.is_some())
        {
            return Ok(None);
        }
    }
    if let (Some(w), Some(_)) = (&*s_where, &inn.r#where)
        && !raises_nothing(w)
    {
        return Ok(None);
    }
    let mut ps = Vec::with_capacity(outer.len());
    for p in outer.iter() {
        let Some(name) = output_name(p) else {
            return Ok(None);
        };
        let e = substitute(p.expr.clone(), alias, &by_name)?;
        let named = named_as(&e, &name, bare);
        ps.push(build::projection(
            e,
            if named { None } else { Some(name) },
            p.out.clone(),
        )?);
    }
    let outer_where = s_where.clone().map(|w| substitute(w, alias, &by_name)).transpose()?;
    let mut order_by = Vec::with_capacity(s_order_by.len());
    for k in s_order_by.iter() {
        order_by.push(build::sort_key(
            substitute(k.expr.clone(), alias, &by_name)?,
            k.ascending,
            k.null_order,
            k.output_name.clone(),
        ));
    }
    // a levelled subselect brings its own clauses (the outer has none); a plain one has none of its own but WHERE
    let outer_group_by = if in_levels {
        Vec::new()
    } else {
        s_group_by
            .iter()
            .map(|g| substitute(g.clone(), alias, &by_name))
            .collect::<Result<Vec<_>, _>>()?
    };
    // a constant GROUP BY or ORDER BY key is a column's position on some databases (GROUP BY 1): never made by a merge
    if (!in_levels && outer_group_by.iter().any(constant)) || order_by.iter().any(|k| constant(&k.expr)) {
        return Ok(None);
    }
    let outer_having = if in_levels {
        None
    } else {
        s_having.clone().map(|h| substitute(h, alias, &by_name)).transpose()?
    };
    let outer_qualify = if in_levels {
        None
    } else {
        s_qualify.clone().map(|q| substitute(q, alias, &by_name)).transpose()?
    };
    // merged: the subselect's source and its clauses are moved, not copied (nothing is refused or answered none
    // between here and the build)
    let SqlSource::Subselect { inner, .. } = s_from else {
        unreachable!("read as a subselect above")
    };
    let SqlQuery::Select(inn) = inner.as_mut() else {
        unreachable!("read as a select above")
    };
    let r#where = match (inn.r#where.take(), outer_where) {
        (None, ow) => ow,
        (Some(iw), None) => Some(iw),
        (Some(iw), Some(ow)) => Some(build::call(SqlFn::And, vec![iw, ow])),
    };
    let (group_by, having, qualify) = if in_levels {
        (std::mem::take(&mut inn.group_by), inn.having.take(), inn.qualify.take())
    } else {
        (outer_group_by, outer_having, outer_qualify)
    };
    Ok(Some(select_of(
        ps,
        *s_distinct,
        std::mem::replace(&mut inn.from, SqlSource::Dual),
        r#where,
        group_by,
        having,
        qualify,
        order_by,
        *s_limit,
        *s_offset,
        std::mem::take(s_outputs),
    )?))
}

// ==================================================================
// SelectLayers
// ==================================================================

/// A CHAIN OF LEVELS LAID OUT AGAIN, EACH VALUE ONCE, AT THE LOWEST LEVEL IT CAN BE (Java's `SelectLayers`,
/// 2026-11-04, #169): a chain of selects each over the one below that keep every row is a set of values over the
/// bottom's rows, each defined once and computed at the lowest level its reads allow, the chain written again as those
/// levels -- only for a chain with windows, where it has fewer levels than it had and no more than twice its nodes.
/// A level's WHERE that only checks (each conjunct TRUE or a raise, which drops no row: the #TS library's check once a
/// line) keeps the chain going, the check written again as a WHERE where its reads are; and a chain's top whose QUALIFY
/// holds a check beside its other filters is laid out with the check read as a WHERE and those filters as its WHERE
/// above every window, its ORDER BY kept, at as many levels as it had (main's #289, the plan's step C2, merged
/// 2026-12-16 at `5947f98e7b`). Not on the engine-text printers.
#[derive(Debug)]
pub struct SelectLayers {
    bare: BareLabel,
}

impl SelectLayers {
    pub fn new(bare: BareLabel) -> SelectLayers {
        SelectLayers { bare }
    }
}

impl SqlRewriter for SelectLayers {
    fn name(&self) -> &'static str {
        "SelectLayers"
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::select_boxed(s, |s| {
            let mut out = laid_out(&s, self.bare, false)?;
            if out.is_none() && s.qualify.is_some() && s.r#where.is_none() {
                out = checked_where_its_reads_are(&s, self.bare)?;
            }
            match out {
                Some(out) => Ok(Rw::New(build::query(out))),
                None => same(s),
            }
        })
    }
}

/// A chain's top whose QUALIFY holds a check ([`checks_only`]: TRUE or a raise on every row, a window in its condition
/// -- the #TS library's check once a line) and other filters that read no window (the answer's own), laid out as though
/// the check were its WHERE: the check's window a value of the level its reads allow and the check a WHERE above it,
/// never at the top over every column the statement computes; each other filter stays the top's, a WHERE above every
/// window the chain computes (Java's `checkedWhereItsReadsAre`, main's #289, the plan's step C2, merged 2026-12-16 at
/// `5947f98e7b`). Exact: the check drops no row, so every level of the chain holds the top's rows. Its ORDER BY is
/// kept, each key one of the top's columns read by its name; none where it is anything else, or where the chain does
/// not lay out. Any select's QUALIFY is a top's here, at any depth of the statement.
fn checked_where_its_reads_are(top: &SqlSelect, bare: BareLabel) -> Result<Option<SqlSelect>, Refusal> {
    let Some(check) = &top.qualify else {
        return Ok(None);
    };
    if top.distinct || !top.group_by.is_empty() || top.having.is_some() || top.limit.is_some() || top.offset.is_some() {
        return Ok(None);
    }
    // its conjuncts: at least one check, and every other a filter that reads no window (it stays the top's, a WHERE
    // above every window the chain computes)
    let parts = conjuncts(check);
    if !parts.iter().any(|c| checks_only(c)) || parts.iter().any(|c| !checks_only(c) && windowed(c)) {
        return Ok(None);
    }
    let mut key_names = Vec::with_capacity(top.order_by.len());
    for k in &top.order_by {
        // Java's loop: the first projection of the key's expression, its output name
        match top.projections.iter().find(|p| p.expr == k.expr).and_then(output_name) {
            Some(name) => key_names.push(name),
            None => return Ok(None),
        }
    }
    // laid out even with no fewer levels: what it saves is the window over the whole statement
    let staged = build::select(SqlSelect {
        qualify: None,
        order_by: Vec::new(),
        r#where: Some(check.clone()),
        ..top.clone()
    })?;
    let Some(laid) = laid_out(&staged, bare, true)? else {
        return Ok(None);
    };
    let mut keys = Vec::with_capacity(key_names.len());
    for (i, name) in key_names.iter().enumerate() {
        let Some(p) = laid
            .projections
            .iter()
            .find(|p| output_name(p).as_deref() == Some(name.as_str()))
        else {
            return Ok(None);
        };
        let k = &top.order_by[i];
        keys.push(SortKey {
            expr: p.expr.clone(),
            ascending: k.ascending,
            null_order: k.null_order,
            output_name: k.output_name.clone(),
        });
    }
    Ok(Some(if keys.is_empty() {
        laid
    } else {
        build::select(SqlSelect { order_by: keys, ..laid })?
    }))
}

/// `e`'s conjuncts, each parenthesis and AND opened (Java's `Conditions.conjuncts`, main's, merged 2026-12-16 at
/// `5947f98e7b`).
fn conjuncts(e: &SqlExpr) -> Vec<&SqlExpr> {
    fn bare<'a>(e: &'a SqlExpr, out: &mut Vec<&'a SqlExpr>) {
        match e {
            SqlExpr::Group { inner, .. } => bare(inner, out),
            SqlExpr::Call {
                r#fn: SqlFn::And, args, ..
            } => args.iter().for_each(|a| bare(a, out)),
            _ => out.push(e),
        }
    }
    let mut out = Vec::new();
    bare(e, &mut out);
    out
}

/// Whether `w` keeps every row: each of its conjuncts a CASE whose arms are each TRUE or a raise (the #TS library's
/// checks once a line, `CASE WHEN n > 1 THEN <raise> ELSE TRUE END`; Java's `checksOnly`, main's #289, merged
/// 2026-12-16 at `5947f98e7b`). Such a WHERE drops no row; a row it does not keep it refuses.
fn checks_only(w: &SqlExpr) -> bool {
    conjuncts(w).into_iter().all(|c| {
        let SqlExpr::Case {
            whens,
            otherwise: Some(otherwise),
            ..
        } = c
        else {
            return false;
        };
        whens
            .iter()
            .map(|x| &x.then)
            .chain(std::iter::once(otherwise.as_ref()))
            .all(|a| {
                let bare = match a {
                    SqlExpr::Group { inner, .. } => inner.as_ref(),
                    _ => a,
                };
                matches!(bare, SqlExpr::BoolLit { value: true, .. }) || matches!(bare.r#type(), TypeFact::Raises)
            })
    })
}

/// Whether the top's filter `d` is read at the top, `levels`, as the column of a value the chain computes below it -- a
/// column of the bottom's source, a window, a value of its own -- never its expression written again there (Java's
/// `readAsAColumn`, main's #289, merged 2026-12-16 at `5947f98e7b`).
fn read_as_a_column(d: &Def, levels: i64) -> bool {
    (d.base || d.own()) && d.level.max(1) < levels
}

/// `e`, a value of `level`, with each of its reads the value `below` names for it; none where it reads anything but a
/// column of the level's one subselect (Java's `Resolve.read`).
fn resolve_read(e: SqlExpr, level: &SqlSelect, below: &HashMap<String, usize>) -> Result<Option<SqlExpr>, Refusal> {
    let alias = subselect_alias(level)?;
    let mut refused = false;
    let out = walk(e, |x| {
        let SqlExpr::Column(c) = &x else {
            return Ok(Rw::Same(x));
        };
        let d = if c.table.as_deref() == Some(alias) {
            below.get(&c.name)
        } else {
            None
        };
        match d {
            Some(&d) => Ok(Rw::New(reference(d))),
            None => {
                refused = true;
                Ok(Rw::Same(x))
            }
        }
    })?;
    Ok(if refused { None } else { Some(out) })
}

/// The table of a value's read inside this pass: no SQL name.
const REF: &str = "\u{1}";

/// The nodes an expression read more than once may add to the statement by being written into each reader.
const INLINE: usize = 24;

/// One value of the chain (Java's `SelectLayers.Def`), known by its place in the chain's list of values (Java's
/// `id`).
#[derive(Debug)]
struct Def {
    /// Over the bottom's columns and other values' reads (`REF`).
    expr: SqlExpr,
    /// A window call itself: computed at a level of its own, never written into its reader.
    window: bool,
    /// A column of the bottom's source: read at the first level, carried up.
    base: bool,
    name: Option<String>,
    out: Option<OutputCol>,
    reads: Vec<usize>,
    /// How many times its expression reads each value.
    times: HashMap<usize, usize>,
    uses: usize,
    size: usize,
    once: bool,
    /// Its evaluation may raise: computed on every row, as before.
    raises: bool,
    level: i64,
    need: i64,
    computed: bool,
    column: Option<String>,
    col: Option<OutputCol>,
}

impl Def {
    /// Whether it is computed at a level of its own and read as a column, never written into its reader.
    fn own(&self) -> bool {
        self.window || self.once
    }
}

/// The chain's values and the index of each expression (Java's `defs` and `byExpr`, a `HashMap` of the records'
/// equality: an expression is known by its whole structure, its `Debug` text here).
///
/// THE INDEX holds no text. An expression's key was its `Debug` text, made (a string as long as the tree's
/// spelling, through the formatter) at every question; it is now a hash of the expression's SHAPE ([`shape_hash`]:
/// no text made), and an entry under the same hash is the expression only when [`same_text`] says so. The partition
/// is the text's, exactly:
/// - two expressions of one text hash alike: the hash reads only what the text spells -- each node's variant, a
///   column's name and table, a call's function, a string's, an integer's and a boolean's value, a reducer's and
///   a window's function, flags, sort directions and frame kinds, and the node's children (`typing::each_child`'s
///   or the fields themselves, a function of the node's fields) -- and no `f64`. Derived `Debug` spells every field
///   (a variant by its name, a string quoted and escaped, a list in brackets), so two expressions of one text are of
///   one variant at every node with the same strings, integers and children; a NaN alone is spelled alike whatever
///   its bits, and a double's value is not read;
/// - `same_text(a, b)` is `a == b`, else the two texts compared. `a == b` gives one text: `SqlExpr`'s `PartialEq`
///   and `Debug` are both derived, over the same fields (lite-sql writes neither by hand), so equal fields print
///   alike; where `a != b` the texts themselves decide (a NaN `Double` is unequal to itself and prints alike; a
///   hash met by another shape is another expression).
///
/// A key is kept as the expression it is the text of: a value's own (`Def::expr`, never written again once the
/// value is made) or a window's expanded form. Nothing reads the index in order. In a debug build every question is
/// asked of the text-keyed map too and the two held to one answer (`shadow`).
#[derive(Default)]
struct Defs {
    defs: Vec<Def>,
    /// the first key of each hash
    by_expr: HashMap<u64, Keyed>,
    /// the keys whose hash another key holds (two texts of one hash: none met yet), with their hash
    more: Vec<(u64, Keyed)>,
    #[cfg(debug_assertions)]
    shadow: HashMap<String, usize>,
}

/// A key of the index and the value it names.
enum Keyed {
    /// the value's own expression
    Own(usize),
    /// another expression of the value (a window's expanded form)
    Form(SqlExpr, usize),
}

/// The hash of `e`'s shape (see [`Defs`]): equal for two expressions of one `Debug` text.
fn shape_hash(e: &SqlExpr) -> u64 {
    let mut h = ShapeHash(0);
    shape(e, &mut h);
    h.finish()
}

fn shape(e: &SqlExpr, h: &mut ShapeHash) {
    std::mem::discriminant(e).hash(h);
    match e {
        SqlExpr::Column(c) => {
            c.name.hash(h);
            c.table.hash(h);
        }
        SqlExpr::Call { r#fn, .. } => r#fn.hash(h),
        SqlExpr::StringLit { value, .. } => value.hash(h),
        SqlExpr::IntLit { value, .. } => value.hash(h),
        SqlExpr::BoolLit { value, .. } => value.hash(h),
        SqlExpr::Reducer(r) => {
            reducer_shape(r, h);
            return;
        }
        // (a window's parts read where they are: `each_child` hands its reducer as a copy)
        SqlExpr::WindowCall {
            r#fn,
            partition_by,
            order_by,
            frame,
            ..
        } => {
            std::mem::discriminant(r#fn.as_ref()).hash(h);
            match r#fn.as_ref() {
                SqlAgg::Reducer(r) => reducer_shape(r, h),
                SqlAgg::RankingFn { r#fn, args } | SqlAgg::ValueFn { r#fn, args } => {
                    r#fn.hash(h);
                    shapes(args, h);
                }
            }
            shapes(partition_by, h);
            sort_shapes(order_by, h);
            if let Some(f) = frame {
                std::mem::discriminant(&f.kind).hash(h);
                std::mem::discriminant(&f.from).hash(h);
                std::mem::discriminant(&f.to).hash(h);
                f.checked.hash(h);
            }
            frame.is_some().hash(h);
            return;
        }
        _ => {}
    }
    let mut children = 0u32;
    let _ = crate::typing::each_child(e, |k| {
        shape(k, h);
        children += 1;
        ControlFlow::<()>::Continue(())
    });
    children.hash(h);
}

fn shapes(es: &[SqlExpr], h: &mut ShapeHash) {
    for e in es {
        shape(e, h);
    }
    es.len().hash(h);
}

fn reducer_shape(r: &lite_sql::Reducer, h: &mut ShapeHash) {
    r.r#fn.hash(h);
    r.distinct.hash(h);
    shapes(&r.args, h);
    sort_shapes(&r.order_by, h);
}

fn sort_shapes(keys: &[SortKey], h: &mut ShapeHash) {
    for k in keys {
        shape(&k.expr, h);
        k.ascending.hash(h);
        k.null_order.as_ref().map(std::mem::discriminant).hash(h);
    }
    keys.len().hash(h);
}

/// Whether `a` and `b` have one `Debug` text (see [`Defs`]).
fn same_text(a: &SqlExpr, b: &SqlExpr) -> bool {
    a == b || format!("{a:?}") == format!("{b:?}")
}

/// The index's hasher: each word multiplied in (a function of what is written to it, in order).
struct ShapeHash(u64);

impl ShapeHash {
    fn mix(&mut self, word: u64) {
        self.0 = (self.0.rotate_left(5) ^ word).wrapping_mul(0x9e37_79b9_7f4a_7c15);
    }
}

impl Hasher for ShapeHash {
    fn finish(&self) -> u64 {
        self.0 ^ (self.0 >> 32)
    }

    fn write(&mut self, bytes: &[u8]) {
        let mut words = bytes.chunks_exact(8);
        for w in &mut words {
            self.mix(u64::from_le_bytes(w.try_into().expect("eight bytes")));
        }
        let rest = words.remainder();
        if !rest.is_empty() {
            let mut word = [0u8; 8];
            word[..rest.len()].copy_from_slice(rest);
            self.mix(u64::from_le_bytes(word));
        }
        self.mix(bytes.len() as u64);
    }

    fn write_u64(&mut self, n: u64) {
        self.mix(n);
    }
}

impl Defs {
    /// The value `e` is a read of, if it is one (Java's `refOf`).
    fn ref_of(&self, e: &SqlExpr) -> Result<Option<usize>, Refusal> {
        let SqlExpr::Column(c) = e else {
            return Ok(None);
        };
        if c.table.as_deref() != Some(REF) {
            return Ok(None);
        }
        let id: usize = c
            .name
            .parse()
            .map_err(|_| Refusal::illegal_state(format!("a value's read names no value: {}", c.name)))?;
        if id >= self.defs.len() {
            return Err(Refusal::illegal_state(format!(
                "Index {id} out of bounds for length {}",
                self.defs.len()
            )));
        }
        Ok(Some(id))
    }

    /// The value the index holds under `e`'s text (`hash` its [`shape_hash`]), if any.
    fn known(&self, hash: u64, e: &SqlExpr) -> Option<usize> {
        let is = |k: &Keyed| match k {
            Keyed::Own(id) => same_text(e, &self.defs[*id].expr).then_some(*id),
            Keyed::Form(form, id) => same_text(e, form).then_some(*id),
        };
        let found = match self.by_expr.get(&hash) {
            None => None,
            Some(first) => is(first).or_else(|| self.more.iter().filter(|(h, _)| *h == hash).find_map(|(_, k)| is(k))),
        };
        #[cfg(debug_assertions)]
        assert_eq!(
            found,
            self.shadow.get(&format!("{e:?}")).copied(),
            "the index by hash and the index by text differ"
        );
        found
    }

    /// `key` under `hash`, a text the index does not hold yet.
    fn keep(&mut self, hash: u64, key: Keyed) {
        #[cfg(debug_assertions)]
        {
            let (text, id) = match &key {
                Keyed::Own(id) => (format!("{:?}", self.defs[*id].expr), *id),
                Keyed::Form(form, id) => (format!("{form:?}"), *id),
            };
            assert!(self.shadow.insert(text, id).is_none(), "a text kept twice");
        }
        match self.by_expr.entry(hash) {
            std::collections::hash_map::Entry::Vacant(v) => {
                v.insert(key);
            }
            std::collections::hash_map::Entry::Occupied(_) => self.more.push((hash, key)),
        }
    }

    /// The one value of `e`: the one already of it, else a new one (Java's `def`).
    fn def(&mut self, e: SqlExpr, window: bool) -> Result<usize, Refusal> {
        let k = shape_hash(&e);
        if let Some(known) = self.known(k, &e) {
            return Ok(known);
        }
        let base = matches!(&e, SqlExpr::Column(c) if c.table.as_deref() != Some(REF));
        let mut reads = Vec::new();
        let mut times = HashMap::new();
        self.collect(&e, &mut reads, &mut times)?;
        let id = self.defs.len();
        let raises = !raises_nothing(&e);
        self.defs.push(Def {
            expr: e,
            window,
            base,
            name: None,
            out: None,
            reads,
            times,
            uses: 0,
            size: 0,
            once: false,
            raises,
            level: -1,
            need: 0,
            computed: false,
            column: None,
            col: None,
        });
        self.keep(k, Keyed::Own(id));
        Ok(id)
    }

    /// Each value `e` reads, into `into` once each, and how many times, into `times`.
    fn collect(&self, e: &SqlExpr, into: &mut Vec<usize>, times: &mut HashMap<usize, usize>) -> Result<(), Refusal> {
        if let Some(d) = self.ref_of(e)? {
            let n = times.entry(d).or_insert(0);
            *n += 1;
            if *n == 1 {
                into.push(d);
            }
            return Ok(());
        }
        for c in parts(e) {
            self.collect(&c, into, times)?;
        }
        Ok(())
    }

    /// The value of `e` (its reads already values'): each window call in it a value of its own, then the rest (Java's
    /// `intern`).
    fn intern(&mut self, e: SqlExpr) -> Result<usize, Refusal> {
        if let Some(read) = self.ref_of(&e)? {
            return Ok(read);
        }
        let rest = self.windows(e)?;
        if let Some(window) = self.ref_of(&rest)? {
            return Ok(window);
        }
        self.def(rest, false)
    }

    /// Each window call a value of its own, read where it was (Java's `Windows`).
    fn windows(&mut self, e: SqlExpr) -> Result<SqlExpr, Refusal> {
        walk(e, |x| {
            if !matches!(x, SqlExpr::WindowCall { .. }) {
                return Ok(Rw::Same(x));
            }
            // one window whichever spelling of its reads a level wrote: known by its expanded form, written as the
            // first spelling met
            let form = self.expanded(x.clone())?;
            let k = shape_hash(&form);
            let known = match self.known(k, &form) {
                Some(known) => known,
                None => {
                    let known = self.def(x, true)?;
                    // (the window's own text may be its expanded form's, kept by `def` just now)
                    if self.known(k, &form).is_none() {
                        self.keep(k, Keyed::Form(form, known));
                    }
                    known
                }
            };
            Ok(Rw::New(reference(known)))
        })
    }

    /// `e` with each read of a value that is an expression -- no window, no column of the source, raising nothing --
    /// that value's expression, again within it (Java's `expanded`): a window's identity alone.
    fn expanded(&self, e: SqlExpr) -> Result<SqlExpr, Refusal> {
        walk(e, |x| match self.ref_of(&x)? {
            Some(d) if !self.defs[d].window && !self.defs[d].base && !self.defs[d].raises => {
                Ok(Rw::New(self.expanded(self.defs[d].expr.clone())?))
            }
            _ => Ok(Rw::Same(x)),
        })
    }

    /// Each column of the bottom's source a value of its own, read where it was (Java's `Bases`).
    fn bases(&mut self, e: SqlExpr) -> Result<SqlExpr, Refusal> {
        walk(e, |x| {
            let SqlExpr::Column(c) = &x else {
                return Ok(Rw::Same(x));
            };
            let name = c.name.clone();
            let d = self.def(x, false)?;
            if self.defs[d].name.is_none() {
                self.defs[d].name = Some(name);
            }
            Ok(Rw::New(reference(d)))
        })
    }

    /// `e`'s nodes, a value it reads counted as its own nodes where it is written into it, else as one.
    fn size(&self, e: &SqlExpr) -> Result<usize, Refusal> {
        if let Some(d) = self.ref_of(e)? {
            let d = &self.defs[d];
            return Ok(if d.own() || d.base { 1 } else { d.size });
        }
        let mut n = 1;
        for c in parts(e) {
            n += self.size(&c)?;
        }
        Ok(n)
    }

    /// `d` and every value it reads, into `reached`.
    fn reach(&self, d: usize, reached: &mut HashSet<usize>) {
        if reached.insert(d) {
            for &r in &self.defs[d].reads {
                self.reach(r, reached);
            }
        }
    }

    /// `d` computed at `level`: each value it reads written into it there, or read as a column.
    fn compute_at(&mut self, d: usize, level: i64) {
        for r in self.defs[d].reads.clone() {
            if self.inline(r, level) {
                self.compute_at(r, level);
            } else {
                self.read(r, level);
            }
        }
    }

    /// `d` read as a column at `level`: computed at its own, carried up to it.
    fn read(&mut self, d: usize, level: i64) {
        self.defs[d].need = self.defs[d].need.max(level);
        if !self.defs[d].computed {
            self.defs[d].computed = true;
            let at = self.defs[d].level.max(1);
            self.compute_at(d, at);
        }
    }

    /// Whether `d` is written into a reader at `level`: an expression of that level, read there.
    fn inline(&self, d: usize, level: i64) -> bool {
        let d = &self.defs[d];
        !d.own() && if d.base { level == 1 } else { d.level == level }
    }

    /// `d`'s expression at `level`: each value it reads written in, or its column of the level below (Java's `Write`).
    fn write(&self, d: usize, level: i64, alias: Option<&str>) -> Result<SqlExpr, Refusal> {
        self.write_expr(self.defs[d].expr.clone(), level, alias)
    }

    fn write_expr(&self, e: SqlExpr, level: i64, alias: Option<&str>) -> Result<SqlExpr, Refusal> {
        walk(e, |x| match self.ref_of(&x)? {
            None => Ok(Rw::Same(x)),
            Some(d) if self.inline(d, level) => {
                Ok(Rw::New(self.write_expr(self.defs[d].expr.clone(), level, alias)?))
            }
            Some(d) => Ok(Rw::New(self.column_of(d, alias)?)),
        })
    }

    /// A read of `d`'s column in the level below, `alias`.
    fn column_of(&self, d: usize, alias: Option<&str>) -> Result<SqlExpr, Refusal> {
        let d = &self.defs[d];
        match &d.col {
            Some(c) => Ok(SqlExpr::Column(build::column_of(alias, c))),
            None => {
                let name = d
                    .column
                    .as_deref()
                    .ok_or_else(|| Refusal::null_pointer("a value read as a column has none"))?;
                Ok(build::derived(alias, name))
            }
        }
    }
}

/// A read of value `d`.
fn reference(d: usize) -> SqlExpr {
    build::derived(Some(REF), &d.to_string())
}

/// `e`'s sub-expressions -- a window's function's arguments among them: a ranking function (LAG, RANK) is no
/// expression of its own, so a window's children leave its arguments out (Java's `parts`).
fn parts(e: &SqlExpr) -> Vec<Cow<'_, SqlExpr>> {
    if let SqlExpr::WindowCall { r#fn, .. } = e
        && let SqlAgg::RankingFn { args, .. } | SqlAgg::ValueFn { args, .. } = r#fn.as_ref()
    {
        let mut out: Vec<Cow<'_, SqlExpr>> = args.iter().map(Cow::Borrowed).collect();
        out.extend(children(e));
        return out;
    }
    children(e)
}

/// `e`'s nodes.
fn nodes(e: &SqlExpr) -> usize {
    1 + parts(e).iter().map(|c| nodes(c)).sum::<usize>()
}

/// Whether `e` holds a window call.
fn windowed(e: &SqlExpr) -> bool {
    matches!(e, SqlExpr::WindowCall { .. }) || parts(e).iter().any(|c| windowed(c))
}

/// Whether `e` reads a column of `table`.
fn reads_table(e: &SqlExpr, table: &str) -> bool {
    if let SqlExpr::Column(c) = e {
        return c.table.as_deref() == Some(table);
    }
    parts(e).iter().any(|c| reads_table(c, table))
}

/// Whether `e` is a value of a row or a window of rows this pass reads through: no star, subquery, lambda, aggregate,
/// UNNEST or random draw, every column qualified.
fn plain(e: &SqlExpr) -> bool {
    match e {
        SqlExpr::Column(c) => c.table.is_some(),
        SqlExpr::Star { .. }
        | SqlExpr::StarExcept { .. }
        | SqlExpr::ScalarSubquery { .. }
        | SqlExpr::Exists { .. }
        | SqlExpr::InSubquery { .. }
        | SqlExpr::Quantified { .. }
        | SqlExpr::Lambda(_) => false,
        SqlExpr::WindowCall { .. } => {
            // the window's own function is an aggregate of its frame: its arguments are read as any value
            for c in parts(e) {
                let xs = if let SqlExpr::Reducer(_) = c.as_ref() {
                    children(&c).into_iter().map(|x| x.into_owned()).collect::<Vec<_>>()
                } else {
                    vec![c.into_owned()]
                };
                if xs.iter().any(|x| !plain(x) || windowed(x)) {
                    return false;
                }
            }
            true
        }
        _ => {
            // a random draw or a uuid is a value of its own select, never written into its readers
            if aggregates_select(e)
                || matches!(e, SqlExpr::Call { r#fn, .. } if *r#fn == SqlFn::Unnest || r#fn.draws_afresh())
            {
                return false;
            }
            parts(e).iter().all(|c| plain(c))
        }
    }
}

/// Whether `s` is a level of a chain: it keeps its source's rows (a WHERE only where `bottom`, or one that only checks:
/// [`checks_only`], main's #289), and every value of it is a named, qualified reading that raises nothing.
fn keeps_rows(s: &SqlSelect, bottom: bool) -> bool {
    if s.projections.is_empty()
        || s.distinct
        || !s.group_by.is_empty()
        || s.having.is_some()
        || s.qualify.is_some()
        || !s.order_by.is_empty()
        || s.limit.is_some()
        || s.offset.is_some()
        || s.r#where.as_ref().is_some_and(|w| !bottom && !checks_only(w))
    {
        return false;
    }
    let mut names: HashSet<&str> = HashSet::new();
    for p in &s.projections {
        let Some(n) = output_name_of(p) else {
            return false;
        };
        if !names.insert(n) || !plain(&p.expr) {
            return false;
        }
    }
    true
}

fn subselect_alias(s: &SqlSelect) -> Result<&str, Refusal> {
    match &s.from {
        SqlSource::Subselect { alias, .. } => Ok(alias),
        _ => Err(Refusal::illegal_state("a chain's level reads no subselect")),
    }
}

/// `top` and the chain below it laid out again, or none where it is not a chain or has no fewer levels (Java's
/// `laidOut`; `top_checked`, a top whose QUALIFY [`checked_where_its_reads_are`] reads as its WHERE: no more levels, an
/// equal number allowed -- main's #289, merged 2026-12-16 at `5947f98e7b`).
fn laid_out(top: &SqlSelect, bare: BareLabel, top_checked: bool) -> Result<Option<SqlSelect>, Refusal> {
    // (a chain is two levels at least, the top over a select as its one subselect: a top over anything else is none,
    // told before its names are gathered -- nothing below refuses before the chain's length is read)
    if !matches!(&top.from, SqlSource::Subselect { inner, .. } if matches!(inner.as_ref(), SqlQuery::Select(_))) {
        return Ok(None);
    }
    // the chain, top first: levels each over the next as its one subselect, keeping its rows (a top checked: its WHERE
    // its QUALIFY, checks and the filters that stay its own)
    let kept = if top_checked {
        keeps_rows(
            &SqlSelect {
                r#where: None,
                ..top.clone()
            },
            false,
        )
    } else {
        keeps_rows(top, false)
    };
    if !kept {
        return Ok(None);
    }
    let mut chain: Vec<&SqlSelect> = vec![top];
    let mut at = top;
    loop {
        // Java's `at == top`: the chain's first step alone, from the top
        let below_too = (chain.len() == 1 && top_checked) || at.r#where.as_ref().is_none_or(checks_only);
        let next = match &at.from {
            SqlSource::Subselect { inner, .. } if below_too => match inner.as_ref() {
                SqlQuery::Select(inn) if keeps_rows(inn, true) => Some(inn.as_ref()),
                _ => None,
            },
            _ => None,
        };
        match next {
            Some(inn) => {
                chain.push(inn);
                at = inn;
            }
            None => break,
        }
    }
    // a chain of windows: a chain of row values alone is the lowering's to lay out (its fold, SelectMerge)
    if chain.len() < 2 || !chain.iter().any(|l| l.projections.iter().any(|p| windowed(&p.expr))) {
        return Ok(None);
    }
    // each value once, bottom up: each level's columns by name, each read of the level below its value
    let mut v = Defs::default();
    let mut below: Option<HashMap<String, usize>> = None;
    let mut checks: Vec<usize> = Vec::new();
    let mut top_filters: Vec<usize> = Vec::new();
    for i in (0..chain.len()).rev() {
        let level = chain[i];
        if let Some(w) = level.r#where.as_ref().filter(|_| i == 0 && top_checked) {
            // the top's QUALIFY: each check read where its reads are, each other conjunct the top's own filter
            let at = below
                .as_ref()
                .ok_or_else(|| Refusal::null_pointer("a checked top with no level below"))?;
            for part in conjuncts(w) {
                let Some(c) = resolve_read(part.clone(), level, at)? else {
                    return Ok(None);
                };
                let d = v.intern(c)?;
                let into = if checks_only(part) {
                    &mut checks
                } else {
                    &mut top_filters
                };
                if !into.contains(&d) {
                    into.push(d);
                }
            }
        } else if let Some(w) = level.r#where.as_ref().filter(|_| i < chain.len() - 1) {
            // a check of a level above the bottom: TRUE on every row, or a raise -- the rows it is read on are the
            // level's, which are the bottom's, so it is the same check read again as a WHERE where its reads are
            let at = below
                .as_ref()
                .ok_or_else(|| Refusal::null_pointer("a checked level with no level below"))?;
            let Some(c) = resolve_read(w.clone(), level, at)? else {
                return Ok(None);
            };
            let check = v.intern(c)?;
            // the same check read at two levels is one check, written once
            if !checks.contains(&check) {
                checks.push(check);
            }
        }
        let mut mine = HashMap::new();
        for p in &level.projections {
            let mut e = p.expr.clone();
            if let Some(below) = &below {
                match resolve_read(e, level, below)? {
                    Some(read) => e = read,
                    None => return Ok(None),
                }
            } else if reads_table(&e, REF) {
                return Ok(None);
            } else {
                // the bottom's reads of its source: each column a value of its own, read at the first level
                e = v.bases(e)?;
            }
            let d = v.intern(e)?;
            if v.defs[d].name.is_none() {
                v.defs[d].name = output_name(p);
                v.defs[d].out = p.out.clone();
            }
            mine.insert(output_name(p).expect("a chain's level names each value"), d);
        }
        below = Some(mine);
    }
    let below = below.expect("a chain of two levels at least");
    let outputs = &top.projections;
    let mut tops = Vec::with_capacity(outputs.len());
    for p in outputs {
        let name = output_name(p).expect("a chain's level names each value");
        tops.push(
            *below
                .get(&name)
                .ok_or_else(|| Refusal::null_pointer("a top column of no value"))?,
        );
    }
    // the values the top reads, each one's readers counted; each one's size where written into its reader
    let mut reached = HashSet::new();
    for &d in tops.iter().chain(&checks).chain(&top_filters) {
        v.defs[d].uses += 1;
        v.reach(d, &mut reached);
    }
    for d in 0..v.defs.len() {
        if reached.contains(&d) {
            let times: Vec<(usize, usize)> = v.defs[d].times.iter().map(|(&r, &n)| (r, n)).collect();
            for (r, n) in times {
                v.defs[r].uses += n;
            }
        }
    }
    for d in 0..v.defs.len() {
        let size = v.size(&v.defs[d].expr)?;
        let def = &mut v.defs[d];
        def.size = size;
        def.once = !def.window && !def.base && def.uses > 1 && (def.uses - 1) * def.size > INLINE;
    }
    // the lowest level of each: a value computed at a level of its own is read one level above it
    for d in 0..v.defs.len() {
        let mut l: i64 = if v.defs[d].base { 0 } else { 1 };
        for &r in &v.defs[d].reads {
            let r = &v.defs[r];
            l = l.max(if r.own() { r.level + 1 } else { r.level });
        }
        v.defs[d].level = l;
    }
    let mut levels: i64 = 1;
    for &d in tops.iter().chain(&checks) {
        levels = levels.max(v.defs[d].level.max(1));
    }
    // the top's own filter: a WHERE above every window of the chain (it read their values, the check's count among
    // them, over every row)
    if !top_filters.is_empty() {
        for d in 0..v.defs.len() {
            if v.defs[d].window && reached.contains(&d) {
                levels = levels.max(v.defs[d].level + 1);
            }
        }
        for &d in &top_filters {
            levels = levels.max(v.defs[d].level.max(1));
        }
    }
    // a value that may raise is computed whoever reads it, on every row, as its level computed it before: below the
    // top, whose columns are the chain's
    let mut raising = Vec::new();
    for d in 0..v.defs.len() {
        if v.defs[d].raises && !tops.contains(&d) && !checks.contains(&d) && !top_filters.contains(&d) {
            raising.push(d);
            levels = levels.max(v.defs[d].level + 1);
        }
    }
    // written again only where it has fewer levels; a checked top at as many levels too, which takes the check's
    // window off the statement's top (main's #289, C2)
    let chain_levels = chain.len() as i64;
    if if top_checked {
        levels > chain_levels
    } else {
        levels >= chain_levels
    } {
        return Ok(None);
    }
    for &d in &raising {
        let at = v.defs[d].level + 1;
        v.read(d, at);
    }
    // each check a WHERE of the lowest level its reads allow, never a column (an unread column an engine may skip)
    for &d in &checks {
        let at = v.defs[d].level.max(1);
        v.compute_at(d, at);
    }
    // a filter that is a value of the chain (a column of the bottom's source, a window, a value of its own) is read as
    // that value's column, never written again at the top: its expression reads the levels below
    for &d in &top_filters {
        if read_as_a_column(&v.defs[d], levels) {
            v.read(d, levels);
        } else {
            v.compute_at(d, levels);
        }
    }
    // which values are columns, and up to which level each is carried
    for &d in &tops {
        if v.defs[d].level.max(1) == levels {
            v.compute_at(d, levels);
        } else {
            v.read(d, levels);
        }
    }
    // each column its name: the value's own where it is free, else one of its own
    let mut taken = HashSet::new();
    for level in &chain {
        for p in &level.projections {
            taken.insert(output_name(p).expect("a chain's level names each value"));
        }
    }
    let mut used: HashSet<String> = HashSet::new();
    for d in 0..v.defs.len() {
        if v.defs[d].need > 0 {
            let mut n = match &v.defs[d].name {
                Some(name) if used.insert(name.clone()) => Some(name.clone()),
                _ => None,
            };
            let mut k = 0;
            while n.is_none() {
                let c = if k == 0 {
                    format!("lv_{d}")
                } else {
                    format!("lv_{d}_{k}")
                };
                if !taken.contains(&c) && used.insert(c.clone()) {
                    n = Some(c);
                }
                k += 1;
            }
            let n = n.expect("named above");
            let def = &mut v.defs[d];
            def.col = def.out.as_ref().map(|o| OutputCol {
                name: n.clone(),
                r#type: o.r#type.clone(),
                nullable: o.nullable,
                origin: Origin::Derived,
            });
            def.column = Some(n);
        }
    }
    // the levels, bottom up, each over the one below under an alias of the chain's own
    let mut aliases = Vec::new();
    for i in (0..chain.len() - 1).rev() {
        aliases.push(subselect_alias(chain[i])?.to_owned());
    }
    let bottom = chain[chain.len() - 1];
    let mut out: Option<SqlSelect> = None;
    for k in 1..=levels {
        let alias = if k == 1 {
            None
        } else {
            Some(aliases[(k - 2) as usize].as_str())
        };
        let mut ps = Vec::new();
        if k < levels {
            for d in 0..v.defs.len() {
                let (need, level) = (v.defs[d].need, v.defs[d].level.max(1));
                if need > k && level == k {
                    let e = v.write(d, k, alias)?;
                    if v.defs[d].col.is_none()
                        && let TypeFact::Typed { r#type, .. } = e.r#type()
                    {
                        // a value of no projection of its own (a window inside an expression): its written type
                        let name = v.defs[d]
                            .column
                            .clone()
                            .ok_or_else(|| Refusal::null_pointer("a computed value has no column"))?;
                        v.defs[d].col = Some(OutputCol {
                            name,
                            r#type: r#type.clone(),
                            nullable: true,
                            origin: Origin::Derived,
                        });
                    }
                    ps.push(build::projection(e, v.defs[d].column.clone(), v.defs[d].col.clone())?);
                } else if need > k && level < k {
                    ps.push(build::projection(
                        v.column_of(d, alias)?,
                        v.defs[d].column.clone(),
                        v.defs[d].col.clone(),
                    )?);
                }
            }
        } else {
            for (i, p) in outputs.iter().enumerate() {
                let d = tops[i];
                let e = if v.defs[d].level.max(1) == levels {
                    v.write(d, k, alias)?
                } else {
                    v.column_of(d, alias)?
                };
                let name = output_name(p).expect("a chain's level names each value");
                let named = named_as(&e, &name, bare);
                ps.push(build::projection(
                    e,
                    if named { None } else { Some(name) },
                    p.out.clone(),
                )?);
            }
        }
        let source = match out.take() {
            None => bottom.from.clone(),
            Some(below) => build::subselect(
                build::query(below),
                alias.ok_or_else(|| Refusal::null_pointer("a level's alias"))?,
                None,
            ),
        };
        let mut level_where = if k == 1 { bottom.r#where.clone() } else { None };
        let and = |w: Option<SqlExpr>, c: SqlExpr| match w {
            None => c,
            Some(w) => build::call(SqlFn::And, vec![w, c]),
        };
        for &d in &checks {
            if v.defs[d].level.max(1) == k {
                level_where = Some(and(level_where, v.write(d, k, alias)?));
            }
        }
        if k == levels {
            for &d in &top_filters {
                let c = if read_as_a_column(&v.defs[d], levels) {
                    v.column_of(d, alias)?
                } else {
                    v.write(d, k, alias)?
                };
                level_where = Some(and(level_where, c));
            }
        }
        out = Some(select_of(
            ps,
            false,
            source,
            level_where,
            Vec::new(),
            None,
            None,
            Vec::new(),
            None,
            None,
            Vec::new(),
        )?);
    }
    let out = out.expect("one level at least");
    // never a statement much larger (its columns carried up, its expressions written into readers)
    let before: usize = chain
        .iter()
        .flat_map(|l| l.projections.iter())
        .map(|p| nodes(&p.expr))
        .sum();
    let mut after = 0;
    let mut at = &out;
    for k in (1..=levels).rev() {
        after += at.projections.iter().map(|p| nodes(&p.expr)).sum::<usize>();
        if k == 1 {
            break;
        }
        let SqlSource::Subselect { inner, .. } = &at.from else {
            return Err(Refusal::illegal_state("a laid-out level reads no subselect"));
        };
        let SqlQuery::Select(inner) = inner.as_ref() else {
            return Err(Refusal::illegal_state("a laid-out level reads no select"));
        };
        at = inner;
    }
    Ok(if after > 2 * before { None } else { Some(out) })
}
