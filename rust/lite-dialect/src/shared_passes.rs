// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The MIR passes the dialects past DuckDB and the H2 family share, each its Java class ported
//! (`core/src/main/java/com/legend/sql/dialect/<Name>.java`): Postgres installs them first (`Postgres.passes()`,
//! Postgres.java:253; [`crate::postgres`]), and SQLite, MariaDB, MySQL, Trino, Snowflake, Databricks, ClickHouse and
//! BigQuery install them too --
//!
//! - [`StarExceptToColumns`]: a star exclusion spelled as the columns it stands for (Postgres, MariaDB, SQLite, Trino);
//! - [`WholePartitionOrderedSets`]: a median, mode or quantile over a whole partition as a correlated aggregate
//!   (Postgres, SQLite);
//! - [`StringCountsAsInt`]: a string function's count cast to a 32-bit integer (Postgres);
//! - [`AggregatesDeliverDouble`]: named grouped aggregates cast to DOUBLE (H2's AVG, Postgres's moments, five more's);
//! - [`QualifyToSubselect`]: QUALIFY as a wrapping select -- the plain form, and the by-outputs form Postgres, MariaDB,
//!   SQLite and Trino install;
//! - [`RootNumericTypes`]: a root column typed DECIMAL(p,s) or HUGEINT cast to its type (Postgres, Databricks,
//!   ClickHouse, Snowflake, Trino);
//! - [`PivotAsGroupBy`]: a static pivot as a grouped CASE aggregation, for a dialect with lists and no PIVOT (Trino,
//!   Snowflake, ClickHouse);
//! - [`AsOfAsPick`]: an as-of join as a LEFT JOIN whose rows a QUALIFY picks (Trino);
//! - [`CteReadsAsCtes`]: a table read that names a CTE of its own statement read as that CTE (Snowflake).
//!
//! `ConstantKeysAsExpressions` (both forms) and `SubstringClamp` are [`crate::passes`]', `CarrierStrategies`
//! [`crate::carrier`]'s. Each pass rebuilds through [`crate::build`] (Java's constructors) and answers [`Rw::Same`]
//! exactly where Java hands back its input.

use crate::build::{self, call, derived, query};
use crate::carrier::{as_of_key, copy_with_alias, generated_slot, remap_alias, with_children};
use crate::passes::Stars;
use crate::refusal::Refusal;
use crate::rewriter::{Rw, SqlRewriter, rewrite, rewrite_expr};
use crate::typing::{children, source_alias, source_outputs};
use lite_sql::{
    AggFn, Cte, JoinKind, Origin, Projection, Reducer, Scalar, SortKey, SqlAgg, SqlExpr, SqlFn, SqlQuery, SqlSelect,
    SqlSource, SqlType, SqlWith,
};
use std::collections::{HashMap, HashSet};

fn same(s: impl Into<Box<SqlSelect>>) -> Result<Rw<SqlQuery>, Refusal> {
    Ok(Rw::Same(query(s)))
}

/// Java's `SqlSelect.Projection.outputName()`: its alias, else a column's (or a stored read's) name.
fn output_name(p: &Projection) -> Option<String> {
    if let Some(alias) = &p.alias {
        return Some(alias.clone());
    }
    match &p.expr {
        SqlExpr::Column(c) => Some(c.name.clone()),
        SqlExpr::StoredRead { column, .. } => Some(column.name.clone()),
        _ => None,
    }
}

/// An expression walk with the rewriter's own traversal and one post-children hook (Java's anonymous `SqlRewriter`
/// subclasses that override `expr` alone).
struct ExprHook<'a>(&'a mut dyn FnMut(SqlExpr) -> Result<Rw<SqlExpr>, Refusal>);

impl SqlRewriter for ExprHook<'_> {
    fn name(&self) -> &'static str {
        "SqlRewriter"
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        crate::rewriter::expr_owned(e, |e| (self.0)(e))
    }
}

/// `e` walked with `hook`: Java's `new SqlRewriter() { expr(x) ... }.rewriteExpr(e)`.
pub(crate) fn walk(
    e: SqlExpr,
    hook: &mut dyn FnMut(SqlExpr) -> Result<Rw<SqlExpr>, Refusal>,
) -> Result<SqlExpr, Refusal> {
    Ok(rewrite_expr(&mut ExprHook(hook), e)?.into_inner())
}

// ==================================================================
// StarExceptToColumns
// ==================================================================

/// A star exclusion (`t.* EXCLUDE (a, b)`, DuckDB's) spelled as the columns it stands for, for a database that has none
/// (Java's `StarExceptToColumns`): the source's declared outputs, less the excluded names, in order. The lowering
/// builds one where a pivot over several columns folds them into one key.
#[derive(Debug, Default)]
pub struct StarExceptToColumns;

impl SqlRewriter for StarExceptToColumns {
    fn name(&self) -> &'static str {
        "StarExceptToColumns"
    }

    /// The pre-scan's proof: the one hook, `select`, hands back (`same`) every select none of whose projections is a
    /// `StarExcept`; the root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::exprs(crate::kinds::Kinds::X_STAR_EXCEPT))
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::select_boxed(s, |s| {
            if !s
                .projections
                .iter()
                .any(|p| matches!(p.expr, SqlExpr::StarExcept { .. }))
            {
                return same(s);
            }
            let leaves = Stars::sources(&s.from);
            let mut ps = Vec::new();
            for p in &s.projections {
                match &p.expr {
                    SqlExpr::StarExcept { table, except, .. } => {
                        ps.extend(Stars::columns(&leaves, table.as_deref(), except, &mut |c| c)?);
                    }
                    _ => ps.push(p.clone()),
                }
            }
            Ok(Rw::New(query(build::with_projections(*s, ps)?)))
        })
    }
}

// ==================================================================
// CteReadsAsCtes
// ==================================================================

/// A TABLE READ THAT NAMES A CTE OF ITS OWN STATEMENT, read as that CTE (Java's `CteReadsAsCtes`, main's setup-SQL
/// build, 2026-12-05, merged at `2a35b99442`): the planners that read a CTE by its name as a table (`testplan.VerdictSql`,
/// `lowering.SideEqualities`, `SameValuesForm`, `lowering.EqOverRows`) write a bare [`SqlSource::Table`], which a dialect
/// that folds a store's bare names (Snowflake's, D8's shape) would spell as a store's table, while the CTE's head keeps
/// the case it is written in (the user's ruling 3: a CTE name is never folded). Here each such table, bare and plain (no
/// call, no stored types), named by a CTE of the WITH it stands in, becomes a [`SqlSource::Cte`], which the dialect
/// spells as the head (`cte_name`): in the WITH's body every CTE's name, in a CTE's own query only the CTEs before it
/// (all of them in a recursive WITH), as SQL scopes them. A name a nearer WITH declares again is that nearer one's: the
/// walk is post-order, so the inner WITH is rewritten first.
#[derive(Debug, Default)]
pub struct CteReadsAsCtes;

impl SqlRewriter for CteReadsAsCtes {
    fn name(&self) -> &'static str {
        "CteReadsAsCtes"
    }

    /// The pre-scan's proof: the one hook, `with`, is handed a WITH alone; the root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::shapes(crate::kinds::Kinds::WITH))
    }

    fn with(&mut self, w: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::with_owned(w, |w| {
            let all: HashSet<String> = w.ctes.iter().map(|c| c.name.clone()).collect();
            let mut changed = false;
            let mut before = HashSet::new();
            let mut ctes = Vec::with_capacity(w.ctes.len());
            for c in w.ctes {
                let seen = if w.recursive { all.clone() } else { before.clone() };
                let q = rewrite(&mut CteReads { names: seen }, c.query)?.take(&mut changed);
                before.insert(c.name.clone());
                ctes.push(Cte { query: q, ..c });
            }
            let body = rewrite(&mut CteReads { names: all }, *w.body)?.take(&mut changed);
            let out = SqlQuery::With(SqlWith {
                ctes,
                body: Box::new(body),
                recursive: w.recursive,
            });
            Ok(if changed { Rw::New(out) } else { Rw::Same(out) })
        })
    }
}

/// Java's `CteReadsAsCtes.reads(names)`: the rewrite that reads a bare plain table named in `names` as that CTE.
struct CteReads {
    names: HashSet<String>,
}

impl SqlRewriter for CteReads {
    fn name(&self) -> &'static str {
        "CteReadsAsCtes"
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, Refusal> {
        // any other source is handed back
        if !matches!(s, SqlSource::Table { call: false, .. }) {
            return Ok(false);
        }
        crate::rewriter::source_owned(s, |s| match s {
            SqlSource::Table {
                name,
                alias,
                outputs,
                call: false,
                stored_types,
                quoting,
            } if self.names.contains(&name) && stored_types.is_empty() && !quoting.table => {
                Ok(Rw::New(SqlSource::Cte { name, alias, outputs }))
            }
            other => Ok(Rw::Same(other)),
        })
    }
}

// ==================================================================
// WholePartitionOrderedSets
// ==================================================================

/// A median, mode or quantile over a WHOLE partition, for a database whose ordered-set aggregates are not window
/// functions (Java's `WholePartitionOrderedSets`; Postgres: percentile_cont and mode take no OVER clause). Over a
/// window with no order and no frame the value is the aggregate of the partition's rows: the same aggregate over a
/// fresh copy of the select's source, under the select's own filter, of the rows whose partition keys are not distinct
/// from the current row's -- a correlated subquery. Any other window, or a select over a join, is left as it is: the
/// dialect refuses it by name.
#[derive(Debug, Default)]
pub struct WholePartitionOrderedSets;

/// Java's `ORDERED_SETS`.
const ORDERED_SETS: [AggFn; 4] = [AggFn::Median, AggFn::Mode, AggFn::QuantileCont, AggFn::QuantileDisc];

/// The reducer and the partition of an ordered set over a whole partition (no order, no frame), when `e` is one.
fn whole_partition(e: &SqlExpr) -> Option<(&Reducer, &[SqlExpr])> {
    match e {
        SqlExpr::WindowCall {
            r#fn,
            partition_by,
            order_by,
            frame: None,
            ..
        } if order_by.is_empty() => match r#fn.as_ref() {
            SqlAgg::Reducer(r) if ORDERED_SETS.contains(&r.r#fn) => Some((r, partition_by)),
            _ => None,
        },
        _ => None,
    }
}

fn rewritable(e: &SqlExpr) -> bool {
    whole_partition(e).is_some() || crate::typing::any_child(e, rewritable)
}

/// `e` with each whole-partition ordered set replaced (`None`: `e` itself); `alias` names the copy, unique in the
/// statement by the projection's position (a nested ordered set is a second copy one level down: `alias_<i>`).
fn replace(e: &SqlExpr, s: &SqlSelect, alias: &str) -> Result<Option<SqlExpr>, Refusal> {
    if let Some((r, partition)) = whole_partition(e) {
        return partition_aggregate(r, partition, s, alias);
    }
    let kids = children(e);
    if kids.is_empty() {
        return Ok(None);
    }
    let mut mapped = Vec::with_capacity(kids.len());
    let mut changed = false;
    for (i, k) in kids.into_iter().enumerate() {
        match replace(&k, s, &format!("{alias}_{i}"))? {
            Some(m) => {
                changed = true;
                mapped.push(m);
            }
            None => mapped.push(k.into_owned()),
        }
    }
    if changed {
        Ok(Some(with_children(e, mapped)?))
    } else {
        Ok(None)
    }
}

/// `(SELECT r(args') FROM copy WHERE where' AND NOT (p1' IS DISTINCT FROM p1) ...)`, or none when the select's source
/// cannot be copied.
fn partition_aggregate(
    r: &Reducer,
    partition: &[SqlExpr],
    s: &SqlSelect,
    alias: &str,
) -> Result<Option<SqlExpr>, Refusal> {
    let from = source_alias(&s.from)?;
    let Some(copy) = copy_with_alias(&s.from, alias) else {
        return Ok(None);
    };
    let args = r
        .args
        .iter()
        .map(|a| remap_alias(a, from, alias))
        .collect::<Result<Vec<_>, _>>()?;
    let mut conds = Vec::new();
    if let Some(w) = &s.r#where {
        conds.push(remap_alias(w, from, alias)?);
    }
    for p in partition {
        conds.push(call(
            SqlFn::Not,
            vec![call(
                SqlFn::IsDistinctFrom,
                vec![remap_alias(p, from, alias)?, p.clone()],
            )],
        ));
    }
    let mut r#where = None;
    for c in conds {
        r#where = Some(match r#where {
            None => c,
            Some(w) => call(SqlFn::And, vec![w, c]),
        });
    }
    let agg = build::reducer(r.r#fn, args, r.distinct, r.order_by.clone());
    let select = build::select(SqlSelect {
        projections: vec![build::projection(SqlExpr::Reducer(agg), None, None)?],
        distinct: false,
        from: copy,
        r#where,
        group_by: Vec::new(),
        having: None,
        qualify: None,
        order_by: Vec::new(),
        limit: None,
        offset: None,
        outputs: Vec::new(),
    })?;
    Ok(Some(build::scalar_subquery(query(select))))
}

impl SqlRewriter for WholePartitionOrderedSets {
    fn name(&self) -> &'static str {
        "WholePartitionOrderedSets"
    }

    /// The pre-scan's proof: the one hook, `select`, hands back (`same`) every select none of whose projections is
    /// `rewritable`, and `rewritable` finds a `WindowCall` (`whole_partition`) under the projection by
    /// `typing::children`, which the scan covers; nothing is refused before that test. The root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::exprs(crate::kinds::Kinds::X_WINDOW_CALL))
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::select_boxed(s, |s| {
            if !s.group_by.is_empty()
                || matches!(s.from, SqlSource::Join { .. })
                || !s.projections.iter().any(|p| rewritable(&p.expr))
            {
                return same(s);
            }
            let mut ps = Vec::with_capacity(s.projections.len());
            let mut changed = false;
            for (i, p) in s.projections.iter().enumerate() {
                let alias = format!("{}_ops{i}", source_alias(&s.from)?);
                match replace(&p.expr, &s, &alias)? {
                    Some(e) => {
                        changed = true;
                        ps.push(build::projection(e, p.alias.clone(), p.out.clone())?);
                    }
                    None => ps.push(p.clone()),
                }
            }
            if !changed {
                return same(s);
            }
            Ok(Rw::New(query(build::with_projections(*s, ps)?)))
        })
    }
}

// ==================================================================
// StringCountsAsInt
// ==================================================================

/// Postgres's string functions take their counts and positions as a 32-bit `integer` (Java's `StringCountsAsInt`):
/// `substr`, `left`, `right`, `repeat`, `lpad`, `rpad` and `chr` have no `bigint` overload, so each such argument that
/// is no literal (and not already cast to INTEGER) is cast to one. It runs after `SubstringClamp`, whose start it casts
/// too.
#[derive(Debug, Default)]
pub struct StringCountsAsInt;

/// Java's `COUNTS`: the functions, by the positions of their 32-bit arguments.
fn counts(f: SqlFn) -> Option<&'static [usize]> {
    Some(match f {
        SqlFn::Substring => &[1, 2],
        SqlFn::Left | SqlFn::Right | SqlFn::RepeatStr | SqlFn::Lpad | SqlFn::Rpad => &[1],
        SqlFn::Chr => &[0],
        _ => return None,
    })
}

impl SqlRewriter for StringCountsAsInt {
    fn name(&self) -> &'static str {
        "StringCountsAsInt"
    }

    /// The pre-scan's proof: `expr` hands back every node but a call of one of `counts`'s functions (its first test);
    /// the root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(
            crate::kinds::Kinds::NONE
                .call(SqlFn::Substring)
                .call(SqlFn::Left)
                .call(SqlFn::Right)
                .call(SqlFn::RepeatStr)
                .call(SqlFn::Lpad)
                .call(SqlFn::Rpad)
                .call(SqlFn::Chr),
        )
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        // a node that is no counting call is handed back
        if !matches!(e, SqlExpr::Call { r#fn, .. } if counts(*r#fn).is_some()) {
            return Ok(false);
        }
        crate::rewriter::expr_owned(e, |e| {
            let SqlExpr::Call { r#fn, mut args, r#type } = e else {
                return Ok(Rw::Same(e));
            };
            let Some(positions) = counts(r#fn) else {
                return Ok(Rw::Same(SqlExpr::Call { r#fn, args, r#type }));
            };
            let mut changed = false;
            for &i in positions {
                if i < args.len()
                    && !matches!(args[i], SqlExpr::IntLit { .. })
                    && !matches!(
                        args[i],
                        SqlExpr::Cast {
                            target: SqlType::Scalar(Scalar::Integer),
                            ..
                        }
                    )
                {
                    let x = std::mem::replace(&mut args[i], build::null_lit());
                    args[i] = build::cast(x, SqlType::Scalar(Scalar::Integer));
                    changed = true;
                }
            }
            if changed {
                return Ok(Rw::New(call(r#fn, args.into_vec())));
            }
            Ok(Rw::Same(SqlExpr::Call { r#fn, args, r#type }))
        })
    }
}

// ==================================================================
// AggregatesDeliverDouble
// ==================================================================

/// The dialect delivers the platform's type facts on its wire (Java's `AggregatesDeliverDouble`): each named grouped
/// aggregate cast to DOUBLE over its exact result (H2 computes every average as DECFLOAT; Postgres answers avg and the
/// moments over an integer or a numeric as numeric). A windowed one is not seen: the walk hands a window's reducer to
/// no hook.
#[derive(Debug)]
pub struct AggregatesDeliverDouble {
    fns: Vec<AggFn>,
}

impl AggregatesDeliverDouble {
    /// Java's `new AggregatesDeliverDouble(Set.of(fns...))`.
    pub fn new(fns: &[AggFn]) -> AggregatesDeliverDouble {
        AggregatesDeliverDouble { fns: fns.to_vec() }
    }
}

impl SqlRewriter for AggregatesDeliverDouble {
    fn name(&self) -> &'static str {
        "AggregatesDeliverDouble"
    }

    /// The pre-scan's proof: `expr` hands back every node but a `Reducer` expression whose aggregate is one of `fns`;
    /// the root is the plain walk. (The scan also counts a window's reducer, which no hook is handed: the pass then
    /// runs and finds nothing.)
    fn scope(&self) -> crate::kinds::Scope {
        let mut acts_on = crate::kinds::Kinds::NONE;
        for f in &self.fns {
            acts_on = acts_on.reducer(*f);
        }
        crate::kinds::Scope::Walk(acts_on)
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        // any node but a reducer is handed back
        if !matches!(e, SqlExpr::Reducer(_)) {
            return Ok(false);
        }
        crate::rewriter::expr_owned(e, |e| {
            if let SqlExpr::Reducer(r) = &e
                && self.fns.contains(&r.r#fn)
            {
                return Ok(Rw::New(build::cast(e, SqlType::Scalar(Scalar::Double))));
            }
            Ok(Rw::Same(e))
        })
    }
}

// ==================================================================
// QualifyToSubselect
// ==================================================================

/// A backend without a QUALIFY clause filters window results by wrapping the select (Java's `QualifyToSubselect`).
///
/// The plain form (`new QualifyToSubselect()`, [`QualifyToSubselect::default`]) moves the predicate verbatim: `SELECT *
/// FROM (inner) AS qualify_src WHERE <qualify>`. The by-outputs form (`new QualifyToSubselect(true)`,
/// [`QualifyToSubselect::by_outputs`]; Postgres, MariaDB, SQLite, Trino) addresses everything through `qualify_src`: a
/// predicate or sort operand that IS a projection reads that output, any other window call or column becomes a hidden
/// inner projection (`__qualify<n>`; the outer select lists the declared outputs, so it never leaks), and ORDER BY,
/// LIMIT and OFFSET move outside, after the filter.
#[derive(Debug, Default)]
pub struct QualifyToSubselect {
    /// Java's `byOutputs`.
    by_outputs: bool,
}

/// The wrapping select's alias.
const QUALIFY_ALIAS: &str = "qualify_src";

impl QualifyToSubselect {
    /// Java's `new QualifyToSubselect(true)`.
    pub fn by_outputs() -> QualifyToSubselect {
        QualifyToSubselect { by_outputs: true }
    }
}

/// `new SqlSelect(projections, false, from, where, List.of(), null, null, order, limit, offset, outputs)`.
fn wrapping(
    projections: Vec<Projection>,
    from: SqlSource,
    r#where: SqlExpr,
    order_by: Vec<SortKey>,
    limit: Option<i64>,
    offset: Option<i64>,
    outputs: Vec<lite_sql::OutputCol>,
) -> Result<SqlSelect, Refusal> {
    build::select(SqlSelect {
        projections,
        distinct: false,
        from,
        r#where: Some(r#where),
        group_by: Vec::new(),
        having: None,
        qualify: None,
        order_by,
        limit,
        offset,
        outputs,
    })
}

fn star_projection() -> Result<Projection, Refusal> {
    build::projection(build::star(None), None, None)
}

/// The by-outputs form.
fn by_outputs(s: SqlSelect) -> Result<SqlQuery, Refusal> {
    let Some(qualify) = s.qualify.clone() else {
        return Err(Refusal::null_pointer("the select's qualify"));
    };
    let mut subquery = has_subquery(&qualify)?;
    for k in &s.order_by {
        if subquery {
            break;
        }
        subquery = has_subquery(&k.expr)?;
    }
    if subquery {
        return Err(Refusal::capability(
            "a QUALIFY or sort holding a subquery cannot be re-addressed through its wrapping select",
        ));
    }
    let projections = if s.projections.is_empty() {
        vec![star_projection()?]
    } else {
        s.projections.clone()
    };
    let mut hidden: Vec<Projection> = Vec::new();
    let r#where = read_through_outputs(qualify, &projections, &mut hidden)?;
    let mut order = Vec::with_capacity(s.order_by.len());
    for k in &s.order_by {
        let e = read_through_outputs(k.expr.clone(), &projections, &mut hidden)?;
        order.push(SortKey {
            expr: e,
            ascending: k.ascending,
            null_order: k.null_order,
            output_name: k.output_name.clone(),
        });
    }
    if !hidden.is_empty() && s.distinct {
        return Err(Refusal::capability(
            "a DISTINCT select's QUALIFY or sort reads a value it does not project; a hidden column would change what \
             is distinct",
        ));
    }
    let no_hidden = hidden.is_empty();
    let mut all = projections;
    all.extend(hidden);
    let (limit, offset, outputs) = (s.limit, s.offset, s.outputs.clone());
    let inner = build::select(SqlSelect {
        projections: all,
        distinct: s.distinct,
        from: s.from,
        r#where: s.r#where,
        group_by: s.group_by,
        having: s.having,
        qualify: None,
        order_by: Vec::new(),
        limit: None,
        offset: None,
        outputs: s.outputs,
    })?;
    // the declared outputs, by name: a hidden column never leaves (a star when nothing is hidden -- the outputs are
    // the inner select's own)
    let outer = if no_hidden {
        vec![star_projection()?]
    } else {
        outputs
            .iter()
            .map(|o| build::projection(derived(Some(QUALIFY_ALIAS), &o.name), None, Some(o.clone())))
            .collect::<Result<Vec<_>, _>>()?
    };
    let from = build::subselect(query(inner), QUALIFY_ALIAS, None);
    Ok(query(wrapping(outer, from, r#where, order, limit, offset, outputs)?))
}

/// `e` re-addressed through `qualify_src`: whole window calls first (so their own column operands stay inner), then
/// the columns left over.
fn read_through_outputs(
    e: SqlExpr,
    projections: &[Projection],
    hidden: &mut Vec<Projection>,
) -> Result<SqlExpr, Refusal> {
    let windows_read = walk(e, &mut |x| match x {
        SqlExpr::WindowCall { .. } => Ok(Rw::New(output(x, projections, hidden)?)),
        other => Ok(Rw::Same(other)),
    })?;
    walk(windows_read, &mut |x| match &x {
        SqlExpr::Column(c) if c.table.as_deref() != Some(QUALIFY_ALIAS) => Ok(Rw::New(output(x, projections, hidden)?)),
        _ => Ok(Rw::Same(x)),
    })
}

/// The output that projects `x`, else a new hidden projection of it.
fn output(x: SqlExpr, projections: &[Projection], hidden: &mut Vec<Projection>) -> Result<SqlExpr, Refusal> {
    for p in projections {
        let name = match (&p.alias, &p.out) {
            (Some(alias), _) => Some(alias.clone()),
            (None, Some(out)) => Some(out.name.clone()),
            (None, None) => output_name(p),
        };
        if let Some(name) = name
            && structurally_same(&p.expr, &x)
        {
            return Ok(derived(Some(QUALIFY_ALIAS), &name));
        }
    }
    for p in hidden.iter() {
        if structurally_same(&p.expr, &x) {
            let Some(alias) = &p.alias else {
                return Err(Refusal::null_pointer("a hidden projection's alias"));
            };
            return Ok(derived(Some(QUALIFY_ALIAS), alias));
        }
    }
    let name = format!("__qualify{}", hidden.len());
    hidden.push(build::projection(x, Some(name.clone()), None)?);
    Ok(derived(Some(QUALIFY_ALIAS), &name))
}

/// Java's `same`: structural equality, a column the same column whatever type fact it carries.
fn structurally_same(a: &SqlExpr, b: &SqlExpr) -> bool {
    match (a, b) {
        (SqlExpr::Column(ca), SqlExpr::Column(cb)) => ca.table == cb.table && ca.name == cb.name,
        _ => a == b,
    }
}

/// Whether `e` holds a subquery (EXISTS, a scalar subquery, IN a subquery, a quantified comparison), found by the
/// rewriter's own walk.
fn has_subquery(e: &SqlExpr) -> Result<bool, Refusal> {
    let mut found = false;
    walk(e.clone(), &mut |x| {
        if matches!(
            x,
            SqlExpr::Exists { .. }
                | SqlExpr::ScalarSubquery { .. }
                | SqlExpr::InSubquery { .. }
                | SqlExpr::Quantified { .. }
        ) {
            found = true;
        }
        Ok(Rw::Same(x))
    })?;
    Ok(found)
}

impl SqlRewriter for QualifyToSubselect {
    fn name(&self) -> &'static str {
        "QualifyToSubselect"
    }

    /// The pre-scan's proof: the one hook, `select`, hands back (`same`) every select with no QUALIFY (its first
    /// test); the root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::shapes(crate::kinds::Kinds::QUALIFY))
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::select_boxed(s, |s| {
            let Some(qualify) = s.qualify.clone() else {
                return same(s);
            };
            if self.by_outputs {
                return Ok(Rw::New(by_outputs(*s)?));
            }
            let outputs = s.outputs.clone();
            let inner = build::select(SqlSelect { qualify: None, ..*s })?;
            let from = build::subselect(query(inner), QUALIFY_ALIAS, None);
            Ok(Rw::New(query(wrapping(
                vec![star_projection()?],
                from,
                qualify,
                Vec::new(),
                None,
                None,
                outputs,
            )?)))
        })
    }
}

// ==================================================================
// RootNumericTypes
// ==================================================================

/// The dialect delivers the platform's type facts on its wire, here at the statement's boundary (Java's
/// `RootNumericTypes`): a root column the platform types DECIMAL(p,s) or HUGEINT, which Postgres would deliver as an
/// unsized numeric (a computed numeric keeps no precision, and there is no 128-bit integer), is cast to its type --
/// NUMERIC(p,s), HUGEINT's NUMERIC(39), 2^127 - 1's 39 digits (main's #197, merged 2026-12-16 at `5947f98e7b`). Root
/// only: a union's branches and a WITH's body are roots too; nothing inside the statement is read, but for the labels
/// of a subselect the root reads, one level down (main's #249). A DISTINCT select's sort key that was a cast column's
/// expression is the cast one.
#[derive(Debug, Default)]
pub struct RootNumericTypes;

/// The SQL type of a Decimal no precision is declared for (the lowering's `PureSql.type(DECIMAL)`).
const UNBOUNDED_DECIMAL: SqlType = SqlType::Decimal {
    precision: 38,
    scale: 18,
};

/// The type a root column is cast to: its label's DECIMAL(p,s) or HUGEINT, unless the label is the unbounded Decimal
/// (which states no scale of its own) or the column is already that (a cast to it, a table's own column, or a
/// subselect's label that passes a table's own column on unchanged).
fn numeric(e: &SqlExpr, passed: &HashMap<&str, HashMap<&str, &SqlExpr>>, label: Option<&SqlType>) -> Option<SqlType> {
    let label = label?;
    if !(matches!(label, SqlType::Decimal { .. }) || *label == SqlType::Scalar(Scalar::Hugeint)) {
        return None;
    }
    if *label == UNBOUNDED_DECIMAL {
        return None;
    }
    // a table's own column is held as its store declares it (the StoredReads premise), precision and all; so is a
    // subselect's label that passes one on unchanged (a star the lowering narrowed to the columns read: each is the
    // subselect's own label, and its reads are spelled so -- main's #249, merged 2026-12-16 at `5947f98e7b`)
    let as_declared = matches!(e, SqlExpr::Cast { target, .. } if target == label)
        || matches!(e, SqlExpr::Column(c) if stored(c) || c.table.as_deref().is_some_and(|t| {
            matches!(passed.get(t).and_then(|by| by.get(c.name.as_str())), Some(SqlExpr::Column(inner)) if stored(inner))
        }));
    if as_declared { None } else { Some(label.clone()) }
}

/// A read of a table's own column, not of a name the query made.
fn stored(c: &lite_sql::Column) -> bool {
    c.origin != Some(Origin::Derived)
}

/// Each subselect's labelled expressions under `from`, by its alias and label: what a root read of a label reads, one
/// level down (Java's `labelled`, main's #249, merged 2026-12-16 at `5947f98e7b`; Java's HashMaps: a repeated alias the
/// last subselect's, a repeated label its first projection's).
fn labelled<'a>(from: &'a SqlSource, into: &mut HashMap<&'a str, HashMap<&'a str, &'a SqlExpr>>) {
    // a table, a CTE and the other sources hold no labels of their own to look through
    match from {
        SqlSource::Join { left, right, .. } => {
            labelled(left, into);
            labelled(right, into);
        }
        SqlSource::Subselect { inner, alias, .. } => {
            if let SqlQuery::Select(inner) = inner.as_ref() {
                let mut by_label: HashMap<&str, &SqlExpr> = HashMap::new();
                for p in &inner.projections {
                    if let Some(name) = projection_name(p) {
                        by_label.entry(name).or_insert(&p.expr);
                    }
                }
                into.insert(alias.as_str(), by_label);
            }
        }
        _ => {}
    }
}

/// `output_name` borrowed: a projection's alias, else the name of the column it reads.
fn projection_name(p: &Projection) -> Option<&str> {
    if let Some(alias) = &p.alias {
        return Some(alias);
    }
    match &p.expr {
        SqlExpr::Column(c) => Some(&c.name),
        SqlExpr::StoredRead { column, .. } => Some(&column.name),
        _ => None,
    }
}

/// (A select none of whose columns is cast stays in its box, no projection of it copied: the ones before the first
/// cast are copied when it is.)
fn typed(s: Box<SqlSelect>) -> Result<Box<SqlSelect>, Refusal> {
    // Java's HashMap<String, SqlType>: a repeated name, the last output's type
    let mut labels: HashMap<&str, &SqlType> = HashMap::new();
    for o in &s.outputs {
        labels.insert(&o.name, &o.r#type);
    }
    let mut passed = HashMap::new();
    labelled(&s.from, &mut passed);
    let mut ps: Option<Vec<Projection>> = None;
    // Java's HashMap<SqlExpr, SqlExpr> (by equality, a repeated key's last value): only looked up
    let mut cast: Vec<(SqlExpr, SqlExpr)> = Vec::new();
    for (i, p) in s.projections.iter().enumerate() {
        let name = output_name(p);
        let label = name.as_deref().and_then(|n| labels.get(n).copied());
        let fallback = match p.expr.r#type() {
            lite_sql::TypeFact::Typed { r#type, .. } => Some(r#type),
            _ => None,
        };
        match numeric(&p.expr, &passed, label.or(fallback)) {
            None => {
                if let Some(ps) = &mut ps {
                    ps.push(p.clone());
                }
            }
            Some(t) => {
                let c = build::cast(p.expr.clone(), t);
                let projection = build::projection(c.clone(), name, p.out.clone())?;
                ps.get_or_insert_with(|| s.projections[..i].to_vec()).push(projection);
                cast.push((p.expr.clone(), c));
            }
        }
    }
    let Some(ps) = ps else {
        return Ok(s);
    };
    // a DISTINCT select orders by its select list's expressions only: a key that was a cast column's expression is the
    // cast one now (the cast changes no value, so no order either)
    let order = if s.distinct {
        s.order_by
            .iter()
            .map(|k| match cast.iter().rev().find(|(from, _)| *from == k.expr) {
                None => k.clone(),
                Some((_, c)) => SortKey {
                    expr: c.clone(),
                    ascending: k.ascending,
                    null_order: k.null_order,
                    output_name: k.output_name.clone(),
                },
            })
            .collect()
    } else {
        s.order_by.clone()
    };
    Ok(Box::new(build::select(SqlSelect {
        projections: ps,
        order_by: order,
        ..*s
    })?))
}

/// Whether [`RootNumericTypes`] can act on the root `q` (its scope): any root but a select; a select one of whose
/// outputs' types, or of whose projections' typed facts, is a DECIMAL or HUGEINT.
fn root_numeric(q: &SqlQuery) -> bool {
    fn wide(t: &SqlType) -> bool {
        matches!(t, SqlType::Decimal { .. }) || *t == SqlType::Scalar(Scalar::Hugeint)
    }
    match q {
        SqlQuery::Select(s) => {
            s.outputs.iter().any(|o| wide(&o.r#type))
                || s.projections
                    .iter()
                    .any(|p| matches!(p.expr.r#type(), lite_sql::TypeFact::Typed { r#type, .. } if wide(r#type)))
        }
        SqlQuery::Union(_) | SqlQuery::With(_) => true,
    }
}

impl SqlRewriter for RootNumericTypes {
    fn name(&self) -> &'static str {
        "RootNumericTypes"
    }

    /// The pre-scan's proof ([`root_numeric`]): a root that is a union or a WITH is always built again (the pass
    /// runs). A root select is handed to `typed`, which casts a projection only where `numeric` answers a type, and
    /// `numeric` answers one only for a label that is a DECIMAL or HUGEINT -- one of the select's `outputs`' types,
    /// else the projection's own typed fact. With no such type among the outputs and the projections' facts no
    /// projection is cast, `ps` stays `None` and `typed` hands the select back in its box before any checked
    /// constructor runs.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Root(root_numeric)
    }

    fn rewrite_root(&mut self, q: SqlQuery) -> Result<SqlQuery, Refusal> {
        match q {
            SqlQuery::Select(s) => Ok(query(typed(s)?)),
            // a new union always: its labels re-reconcile
            SqlQuery::Union(u) => {
                let branches = u
                    .branches
                    .into_iter()
                    .map(|b| self.rewrite_root(b))
                    .collect::<Result<Vec<_>, _>>()?;
                Ok(SqlQuery::Union(build::union(branches, u.all, u.outputs)?))
            }
            SqlQuery::With(w) => {
                let body = self.rewrite_root(*w.body)?;
                build::prepend(w.ctes, body, w.recursive)
            }
        }
    }
}

// ==================================================================
// PivotAsGroupBy
// ==================================================================

/// A static pivot as a grouped CASE aggregation (Java's `PivotAsGroupBy`): every column of the pivot's output that is
/// not a pivoted one is a group key, and each value and aggregate `AGG(CASE WHEN on = v THEN arg END) AS
/// "v__|__alias"` -- the portable form `CarrierStrategies` writes for a database without lists, here for one with
/// lists and no PIVOT, where that pass stands aside. A dynamic pivot (no values), or one of several ON keys, is left
/// as it came.
#[derive(Debug, Default)]
pub struct PivotAsGroupBy;

/// The words of a copy of the pass (Java's `PivotAsGroupBy`, and `Snowflake.PivotAsGroupBy`, Snowflake's own copy):
/// the refusal of an aggregate that takes no argument -- none: the pivot is left as it came, for its writer to refuse
/// -- and what follows a value's class in the refusal of a value with no column name.
pub struct PivotWords {
    pub no_argument: Option<&'static str>,
    pub unnamed_value: &'static str,
}

/// The shared pass's words.
const PIVOT_WORDS: PivotWords = PivotWords {
    no_argument: Some("a pivot whose aggregate takes no argument reached a dialect without a native pivot"),
    unnamed_value: " reached a dialect without a native pivot, with no column name",
};

/// A pivot value as the platform names its column (Java's `pivotValueText`): a string bare, an integer and a boolean
/// as their text; any other value refused, naming its class.
fn pivot_value_text(v: &SqlExpr, words: &PivotWords) -> Result<String, Refusal> {
    match v {
        SqlExpr::StringLit { value, .. } => Ok(value.clone()),
        SqlExpr::IntLit { value, .. } => Ok(value.to_string()),
        SqlExpr::BoolLit { value, .. } => Ok(value.to_string()),
        other => {
            let class = crate::java::simple_name(other);
            Err(Refusal::capability(format!(
                "a pivot value {class}{}",
                words.unnamed_value
            )))
        }
    }
}

impl SqlRewriter for PivotAsGroupBy {
    fn name(&self) -> &'static str {
        "PivotAsGroupBy"
    }

    /// The pre-scan's proof: the one hook, `source`, hands back every source but a pivot (its first test); the root
    /// is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::shapes(crate::kinds::Kinds::PIVOT))
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, Refusal> {
        // `pivot_as_group_by` hands any source but a pivot back
        if !matches!(s, SqlSource::Pivot { .. }) {
            return Ok(false);
        }
        crate::rewriter::source_owned(s, |s| pivot_as_group_by(s, &PIVOT_WORDS))
    }
}

/// The pass's rewrite of one source, in `words` (the shared pass's, or a dialect's own copy's).
pub fn pivot_as_group_by(s: SqlSource, words: &PivotWords) -> Result<Rw<SqlSource>, Refusal> {
    // a dynamic pivot a cast names pivots on the named values (`Pivot.values()`: `in`'s, else the named ones)
    let SqlSource::Pivot {
        source,
        on,
        r#in,
        named,
        usings,
        alias,
        outputs,
    } = &s
    else {
        return Ok(Rw::Same(s));
    };
    let values = if r#in.is_empty() { named } else { r#in };
    if values.is_empty() || on.len() != 1 {
        return Ok(Rw::Same(s));
    }
    let mut ps = Vec::new();
    let mut group = Vec::new();
    for oc in outputs {
        if !oc.name.contains("__|__") {
            let g = SqlExpr::Column(build::column_of(Some(source_alias(source)?), oc));
            group.push(g.clone());
            ps.push(build::projection(g, Some(oc.name.clone()), Some(oc.clone()))?);
        }
    }
    for v in values {
        for u in usings {
            let agg = &u.agg;
            let mut args = agg.args.clone();
            if args.is_empty() {
                return match words.no_argument {
                    Some(refusal) => Err(Refusal::capability(refusal)),
                    None => Ok(Rw::Same(s)),
                };
            }
            let first = std::mem::replace(&mut args[0], build::null_lit());
            let matched = call(SqlFn::Equal, vec![on[0].clone(), v.clone()]);
            args[0] = build::case(vec![build::when(matched, first)], None);
            let name = format!("{}__|__{}", pivot_value_text(v, words)?, u.alias);
            let slot = generated_slot(outputs, u, &name)?;
            ps.push(build::projection(
                SqlExpr::Reducer(build::reducer(agg.r#fn, args, agg.distinct, agg.order_by.clone())),
                Some(name),
                Some(slot),
            )?);
        }
    }
    let sel = build::with_group_by(
        build::with_projections(build::star_of(source.as_ref().clone())?, ps)?,
        group,
    )?;
    Ok(Rw::New(build::subselect(query(sel), alias, None)))
}

// ==================================================================
// AsOfAsPick
// ==================================================================

/// An as-of join for a dialect with none of its own (Java's `AsOfAsPick`): a select whose FROM is an as-of join, as a
/// LEFT JOIN on the same condition, each left row keeping its matches whose right key is the extreme one -- `QUALIFY
/// k = MAX(k) OVER (PARTITION BY every left column) OR MAX(k) OVER (...) IS NULL`, the second arm keeping a left row
/// with no match -- a QUALIFY, which `QualifyToSubselect` writes as a filter over a wrapping select. Only under a
/// select that filters, groups and windows nothing of its own.
#[derive(Debug, Default)]
pub struct AsOfAsPick;

/// Whether `e` holds a window call (Java's `windowed`).
fn windowed(e: &SqlExpr) -> bool {
    matches!(e, SqlExpr::WindowCall { .. }) || crate::typing::any_child(e, windowed)
}

impl SqlRewriter for AsOfAsPick {
    fn name(&self) -> &'static str {
        "AsOfAsPick"
    }

    /// The pre-scan's proof: the one hook, `select`, hands back (`same`) every select whose FROM is no as-of join
    /// (its first test); the root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::shapes(crate::kinds::Kinds::JOIN_ASOF))
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::select_boxed(s, |s| {
            if !matches!(
                s.from,
                SqlSource::Join {
                    kind: JoinKind::AsofLeft,
                    ..
                }
            ) {
                return same(s);
            }
            Ok(Rw::New(query(as_of_pick(*s, &AS_OF_AS_PICK)?)))
        })
    }
}

/// The refusals of an as-of join's pick, each in its writer's words: `AsOfAsPick`'s, and Databricks' own `asOf`.
pub struct AsOfWords {
    /// the ON holds no inequality between the sides
    pub no_key: &'static str,
    /// the select filters, groups or windows of its own
    pub filtered: &'static str,
    /// the left side has no columns
    pub no_left: &'static str,
}

/// `AsOfAsPick`'s refusals.
const AS_OF_AS_PICK: AsOfWords = AsOfWords {
    no_key: "an as-of join with no inequality between its sides reached a dialect without an as-of join",
    filtered: "an as-of join under a select that filters, groups or windows reached a dialect without an as-of \
               join: its pick is that select's filter",
    no_left: "an as-of join whose left side has no alias and columns reached a dialect without an as-of join",
};

/// `s`, whose FROM is an as-of join, as a LEFT JOIN on the same condition picked by its QUALIFY (Java's
/// `AsOfAsPick.select` past its guard, and `Databricks.asOf`, the same steps in the same order): the right key and
/// its direction (`CarrierStrategies.asOfKey`), the select's own clauses checked, every left column a partition key,
/// the extreme right key's window `MAX(k)` (or `MIN(k)`) and the pick `k = extreme OR extreme IS NULL`.
pub fn as_of_pick(s: SqlSelect, words: &AsOfWords) -> Result<SqlSelect, Refusal> {
    let SqlSource::Join { left, right, on, .. } = &s.from else {
        return Err(Refusal::illegal_state(
            "an as-of pick of a select whose FROM is no join",
        ));
    };
    let Some((right_key, pick_max)) = as_of_key(&s.from)? else {
        return Err(Refusal::capability(words.no_key));
    };
    if s.r#where.is_some()
        || !s.group_by.is_empty()
        || s.having.is_some()
        || s.qualify.is_some()
        || s.projections.iter().any(|p| windowed(&p.expr))
    {
        return Err(Refusal::capability(words.filtered));
    }
    let left_alias = source_alias(left)?.to_owned();
    let left_outputs = source_outputs(left);
    if left_outputs.is_empty() {
        return Err(Refusal::capability(words.no_left));
    }
    let partition: Vec<SqlExpr> = left_outputs
        .iter()
        .map(|oc| SqlExpr::Column(build::column_of(Some(&left_alias), oc)))
        .collect();
    let extreme = build::window_call(
        SqlAgg::Reducer(build::reducer(
            if pick_max { AggFn::Max } else { AggFn::Min },
            vec![right_key.clone()],
            false,
            Vec::new(),
        )),
        partition,
        Vec::new(),
        None,
    );
    let pick = call(
        SqlFn::Or,
        vec![
            call(SqlFn::Equal, vec![right_key, extreme.clone()]),
            call(SqlFn::IsNull, vec![extreme]),
        ],
    );
    let join = build::join(
        left.as_ref().clone(),
        right.as_ref().clone(),
        JoinKind::Left,
        on.as_deref().cloned(),
    )?;
    build::with_qualify(build::with_from(s, join)?, Some(pick))
}

#[cfg(test)]
mod tests;
