// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `SqlRewriter` (`core/src/main/java/com/legend/sql/SqlRewriter.java`): the one structural MIR-to-MIR walk the
//! dialect passes share -- a bottom-up deep map whose hooks fire after a node's children were rewritten, each hook
//! the identity by default. A pass overrides the hooks it cares about, or `rewrite_root` to see the statement's root
//! first.
//!
//! Java's walk preserves identity: a node none of whose children changed (`==`) is handed on as it is, and one whose
//! child changed is rebuilt through its record constructor, which recomputes its type fact (`SqlTyping`), a select's
//! outputs, a union's labels, a join's delivered columns. Rust has no identity to compare, so every step says which
//! it is: [`Rw::Same`] is Java's `return e` (the very node it was handed), [`Rw::New`] any other node. A hook that
//! hands back what it was given answers `Same`; the walk rebuilds a parent through [`crate::build`] exactly where Java
//! would, so a rewritten tree carries Java's facts.
//!
//! The walk is IN PLACE (stage S, S3): it is handed `&mut` a node and answers whether the node is now another
//! (`true` is [`Rw::New`], `false` is [`Rw::Same`]). A node none of whose children changed and whose hook hands it
//! back is never moved, unboxed or reallocated; a node whose child changed is taken out of its place, rebuilt through
//! [`crate::build`] and put back -- at the same step of the walk as before, so a refusal of a rebuild or of a hook
//! fires where it did. A hook is handed the node in its place; one written over an owned node goes through
//! [`expr_owned`], [`select_owned`], [`source_owned`], [`union_owned`] or [`with_owned`]. The by-value entry points
//! ([`rewrite`], [`rewrite_expr`], [`rewrite_source`], [`rewrite_agg`]) wrap the walk for a pass's own inner calls.

use crate::build;
use crate::kinds::Scope;
use crate::refusal::Refusal;
use lite_sql::{
    PivotUsing, Reducer, SortKey, SqlAgg, SqlExpr, SqlQuery, SqlSelect, SqlSource, SqlUnion, SqlWith, TypeFact,
};

/// A step's result: the node it was handed (Java's `==`), or another.
#[derive(Debug, Clone, PartialEq)]
pub enum Rw<T> {
    /// The node as it was handed in: Java's `return e`.
    Same(T),
    /// A node Java's `==` tells apart from the one handed in (a rebuild, a replacement, even an equal copy).
    New(T),
}

impl<T> Rw<T> {
    /// The node.
    pub fn into_inner(self) -> T {
        match self {
            Rw::Same(t) | Rw::New(t) => t,
        }
    }

    /// The node, by reference.
    pub fn get(&self) -> &T {
        match self {
            Rw::Same(t) | Rw::New(t) => t,
        }
    }

    /// Whether it is another node than the one handed in.
    pub fn is_new(&self) -> bool {
        matches!(self, Rw::New(_))
    }

    /// The node, `changed` set when it is another.
    pub fn take(self, changed: &mut bool) -> T {
        *changed |= self.is_new();
        self.into_inner()
    }

    /// `New` when `new`, else `Same`.
    pub fn of(t: T, new: bool) -> Rw<T> {
        if new { Rw::New(t) } else { Rw::Same(t) }
    }
}

/// A MIR pass (Java's `SqlRewriter` subclass). Each hook is handed the node in its place and answers whether the node
/// it leaves there is another one (Java's `!=`): `Ok(false)` is Java's `return e`.
pub trait SqlRewriter {
    /// The Java class the pass is.
    fn name(&self) -> &'static str;

    /// Whether this walk only holds shared lists of arms to THE BOUND (`shared_whens`) and reads none of them
    /// ([`shared_arms_bound`]'s walk alone).
    #[doc(hidden)]
    fn bound_only(&self) -> bool {
        false
    }

    /// The renderer's entry: sees the statement root before the deep walk. Default: the plain deep rewrite.
    fn rewrite_root(&mut self, q: SqlQuery) -> Result<SqlQuery, Refusal> {
        let mut q = q;
        rewrite_mut(self, &mut q)?;
        Ok(q)
    }

    /// What the pass says of itself to the render pipeline's pre-scan ([`crate::kinds`]; no twin in Java): the kinds
    /// of node it acts on, so the pipeline runs it over no tree that holds none of them. Whoever states a scope proves
    /// beside it that over such a tree the pass does NOTHING: every hook hands every node back, nothing is refused,
    /// no state is kept that another pass reads. Default: nothing said, the pass runs over every tree.
    fn scope(&self) -> Scope {
        Scope::Always
    }

    /// The default `rewrite_root` in place, answering whether the tree is now another: what the pipeline calls for a
    /// pass whose scope says its root is that plain walk ([`Scope::Walk`], [`Scope::WalkAlways`]). Never overridden.
    fn walk_root(&mut self, q: &mut SqlQuery) -> Result<bool, Refusal> {
        rewrite_mut(self, q)
    }

    /// A select (`q` is a [`SqlQuery::Select`]), after its clauses were rewritten.
    fn select(&mut self, _q: &mut SqlQuery) -> Result<bool, Refusal> {
        Ok(false)
    }

    /// A union (`q` is a [`SqlQuery::Union`]), after its branches were rewritten.
    fn union(&mut self, _q: &mut SqlQuery) -> Result<bool, Refusal> {
        Ok(false)
    }

    /// A WITH (`q` is a [`SqlQuery::With`]), after its common table expressions and body were rewritten, at every
    /// depth (Java's `with`, main's 2026-10-31: a pass that reshapes a statement's CTEs). Default: identity.
    fn with(&mut self, _q: &mut SqlQuery) -> Result<bool, Refusal> {
        Ok(false)
    }

    /// A source, after its children were rewritten.
    fn source(&mut self, _s: &mut SqlSource) -> Result<bool, Refusal> {
        Ok(false)
    }

    /// An expression, after its children were rewritten.
    fn expr(&mut self, _e: &mut SqlExpr) -> Result<bool, Refusal> {
        Ok(false)
    }
}

// ==================================================================
// A node taken out of its place and put back
// ==================================================================

/// What a place holds while its node is out: never read (the walk puts a node back, or its refusal drops the tree).
fn no_expr() -> SqlExpr {
    SqlExpr::NullLit {
        r#type: TypeFact::Bottom,
    }
}

fn no_query() -> SqlQuery {
    SqlQuery::Union(SqlUnion {
        branches: Vec::new(),
        all: false,
        outputs: Vec::new(),
    })
}

fn take_expr(e: &mut SqlExpr) -> SqlExpr {
    std::mem::replace(e, no_expr())
}

fn take_query(q: &mut SqlQuery) -> SqlQuery {
    std::mem::replace(q, no_query())
}

fn take_source(s: &mut SqlSource) -> SqlSource {
    std::mem::replace(s, SqlSource::Dual)
}

fn put<T>(place: &mut T, node: Rw<T>) -> bool {
    let new = node.is_new();
    *place = node.into_inner();
    new
}

/// An `expr` hook written over an owned node: `e` taken out, `f`'s answer put in its place.
#[inline(never)]
pub fn expr_owned(e: &mut SqlExpr, f: impl FnOnce(SqlExpr) -> Result<Rw<SqlExpr>, Refusal>) -> Result<bool, Refusal> {
    let node = f(take_expr(e))?;
    Ok(put(e, node))
}

/// An `expr` hook that only reads the node (a collector): the node stays where it is, Java's `return e`.
#[inline]
pub fn expr_read(e: &mut SqlExpr, f: impl FnOnce(&SqlExpr) -> Result<(), Refusal>) -> Result<bool, Refusal> {
    f(e)?;
    Ok(false)
}

/// An `expr` hook that reads the node and answers what replaces it: `None` is Java's `return e`, the node left where
/// it is.
#[inline]
pub fn expr_replaced(
    e: &mut SqlExpr,
    f: impl FnOnce(&SqlExpr) -> Result<Option<SqlExpr>, Refusal>,
) -> Result<bool, Refusal> {
    Ok(match f(e)? {
        Some(n) => {
            *e = n;
            true
        }
        None => false,
    })
}

/// A `source` hook that reads the node and answers what replaces it.
#[inline]
pub fn source_replaced(
    s: &mut SqlSource,
    f: impl FnOnce(&SqlSource) -> Result<Option<SqlSource>, Refusal>,
) -> Result<bool, Refusal> {
    Ok(match f(s)? {
        Some(n) => {
            *s = n;
            true
        }
        None => false,
    })
}

/// A `select` hook that reads the select and answers the query that replaces it: `None` leaves the select in its box.
#[inline]
pub fn select_replaced(
    q: &mut SqlQuery,
    f: impl FnOnce(&SqlSelect) -> Result<Option<SqlQuery>, Refusal>,
) -> Result<bool, Refusal> {
    let SqlQuery::Select(s) = &*q else {
        return Err(Refusal::illegal_state("a select's hook handed another query"));
    };
    Ok(match f(s)? {
        Some(n) => {
            *q = n;
            true
        }
        None => false,
    })
}

/// A `source` hook that only reads the node.
#[inline]
pub fn source_read(s: &mut SqlSource, f: impl FnOnce(&SqlSource) -> Result<(), Refusal>) -> Result<bool, Refusal> {
    f(s)?;
    Ok(false)
}

/// A `source` hook written over an owned node.
#[inline(never)]
pub fn source_owned(
    s: &mut SqlSource,
    f: impl FnOnce(SqlSource) -> Result<Rw<SqlSource>, Refusal>,
) -> Result<bool, Refusal> {
    let node = f(take_source(s))?;
    Ok(put(s, node))
}

/// A `select` hook written over an owned select: `q`'s select taken out of its box, `f`'s answer put in `q`'s place.
#[inline(never)]
pub fn select_owned(
    q: &mut SqlQuery,
    f: impl FnOnce(SqlSelect) -> Result<Rw<SqlQuery>, Refusal>,
) -> Result<bool, Refusal> {
    let SqlQuery::Select(s) = take_query(q) else {
        return Err(Refusal::illegal_state("a select's hook handed another query"));
    };
    let node = f(*s)?;
    Ok(put(q, node))
}

/// A `select` hook written over the select in its box: handing the box back (`SqlQuery::Select(s)`) allocates nothing.
#[inline(never)]
pub fn select_boxed(
    q: &mut SqlQuery,
    f: impl FnOnce(Box<SqlSelect>) -> Result<Rw<SqlQuery>, Refusal>,
) -> Result<bool, Refusal> {
    let SqlQuery::Select(s) = take_query(q) else {
        return Err(Refusal::illegal_state("a select's hook handed another query"));
    };
    let node = f(s)?;
    Ok(put(q, node))
}

/// A `union` hook written over an owned union.
#[inline(never)]
pub fn union_owned(
    q: &mut SqlQuery,
    f: impl FnOnce(SqlUnion) -> Result<Rw<SqlQuery>, Refusal>,
) -> Result<bool, Refusal> {
    let SqlQuery::Union(u) = take_query(q) else {
        return Err(Refusal::illegal_state("a union's hook handed another query"));
    };
    let node = f(u)?;
    Ok(put(q, node))
}

/// A `with` hook written over an owned WITH.
#[inline(never)]
pub fn with_owned(q: &mut SqlQuery, f: impl FnOnce(SqlWith) -> Result<Rw<SqlQuery>, Refusal>) -> Result<bool, Refusal> {
    let SqlQuery::With(w) = take_query(q) else {
        return Err(Refusal::illegal_state("a WITH's hook handed another query"));
    };
    let node = f(w)?;
    Ok(put(q, node))
}

// ==================================================================
// The by-value entry points (a pass's own inner walks)
// ==================================================================

/// Java's `rewrite(SqlQuery)`.
pub fn rewrite<R: SqlRewriter + ?Sized>(r: &mut R, q: SqlQuery) -> Result<Rw<SqlQuery>, Refusal> {
    let mut q = q;
    let new = rewrite_mut(r, &mut q)?;
    Ok(Rw::of(q, new))
}

/// Java's `rewriteSource`.
pub fn rewrite_source<R: SqlRewriter + ?Sized>(r: &mut R, s: SqlSource) -> Result<Rw<SqlSource>, Refusal> {
    let mut s = s;
    let new = rewrite_source_mut(r, &mut s)?;
    Ok(Rw::of(s, new))
}

/// Java's `rewriteExpr`.
pub fn rewrite_expr<R: SqlRewriter + ?Sized>(r: &mut R, e: SqlExpr) -> Result<Rw<SqlExpr>, Refusal> {
    let mut e = e;
    let new = rewrite_expr_mut(r, &mut e)?;
    Ok(Rw::of(e, new))
}

/// Java's `rewriteAgg`: a reducer, a ranking or a value function, its arguments rewritten (no hook sees it).
pub fn rewrite_agg<R: SqlRewriter + ?Sized>(r: &mut R, a: SqlAgg) -> Result<Rw<SqlAgg>, Refusal> {
    let mut a = a;
    let new = rewrite_agg_mut(r, &mut a)?;
    Ok(Rw::of(a, new))
}

// ==================================================================
// The walk, in place
// ==================================================================

/// Java's `rewrite(SqlQuery)`, in place: whether `q` is now another node.
pub fn rewrite_mut<R: SqlRewriter + ?Sized>(r: &mut R, q: &mut SqlQuery) -> Result<bool, Refusal> {
    match q {
        SqlQuery::Select(s) => {
            let s: &mut SqlSelect = s;
            let mut ch = false;
            for p in &mut s.projections {
                if rewrite_expr_mut(r, &mut p.expr)? {
                    ch = true;
                    *p = build::projection(take_expr(&mut p.expr), p.alias.take(), p.out.take())?;
                }
            }
            ch |= rewrite_source_mut(r, &mut s.from)?;
            opt(r, &mut s.r#where, &mut ch)?;
            exprs(r, &mut s.group_by, &mut ch)?;
            opt(r, &mut s.having, &mut ch)?;
            opt(r, &mut s.qualify, &mut ch)?;
            keys(r, &mut s.order_by, &mut ch)?;
            if ch {
                rebuilt_select(q)?;
            }
            Ok(r.select(q)? | ch)
        }
        SqlQuery::Union(u) => {
            let mut ch = false;
            for b in &mut u.branches {
                ch |= rewrite_mut(r, b)?;
            }
            if ch {
                let (branches, outputs) = (std::mem::take(&mut u.branches), std::mem::take(&mut u.outputs));
                *u = build::union(branches, u.all, outputs)?;
            }
            Ok(r.union(q)? | ch)
        }
        SqlQuery::With(w) => {
            let mut ch = false;
            for c in &mut w.ctes {
                ch |= rewrite_mut(r, &mut c.query)?;
            }
            ch |= rewrite_mut(r, &mut w.body)?;
            Ok(r.with(q)? | ch)
        }
    }
}

/// A select one of whose clauses changed, built again in its place (its outputs recomputed).
#[inline(never)]
fn rebuilt_select(q: &mut SqlQuery) -> Result<(), Refusal> {
    if let SqlQuery::Select(s) = take_query(q) {
        *q = SqlQuery::Select(Box::new(build::select(*s)?));
    }
    Ok(())
}

fn opt<R: SqlRewriter + ?Sized>(r: &mut R, e: &mut Option<SqlExpr>, ch: &mut bool) -> Result<(), Refusal> {
    if let Some(e) = e {
        *ch |= rewrite_expr_mut(r, e)?;
    }
    Ok(())
}

fn opt_boxed<R: SqlRewriter + ?Sized>(r: &mut R, e: &mut Option<Box<SqlExpr>>, ch: &mut bool) -> Result<(), Refusal> {
    if let Some(e) = e {
        *ch |= rewrite_expr_mut(r, e)?;
    }
    Ok(())
}

fn exprs<R: SqlRewriter + ?Sized>(r: &mut R, es: &mut [SqlExpr], ch: &mut bool) -> Result<(), Refusal> {
    for e in es {
        *ch |= rewrite_expr_mut(r, e)?;
    }
    Ok(())
}

fn keys<R: SqlRewriter + ?Sized>(r: &mut R, ks: &mut [SortKey], ch: &mut bool) -> Result<(), Refusal> {
    for k in ks {
        *ch |= rewrite_expr_mut(r, &mut k.expr)?;
    }
    Ok(())
}

/// Java's `rewriteSource`, in place: whether `s` is now another node.
pub fn rewrite_source_mut<R: SqlRewriter + ?Sized>(r: &mut R, s: &mut SqlSource) -> Result<bool, Refusal> {
    let mut ch = false;
    match s {
        SqlSource::Subselect { inner, .. } => ch |= rewrite_mut(r, inner)?,
        // (its payload kept: main's SqlRewriter, b1f4359b8)
        SqlSource::Values { rows, .. } => {
            for row in rows {
                exprs(r, row, &mut ch)?;
            }
        }
        SqlSource::Join { left, right, on, .. } => {
            ch |= rewrite_source_mut(r, left)?;
            ch |= rewrite_source_mut(r, right)?;
            opt_boxed(r, on, &mut ch)?;
            if ch {
                rebuilt_join(s)?;
            }
        }
        SqlSource::Pivot {
            source,
            on,
            r#in,
            named,
            usings,
            ..
        } => {
            ch |= rewrite_source_mut(r, source)?;
            exprs(r, on, &mut ch)?;
            exprs(r, r#in, &mut ch)?;
            exprs(r, named, &mut ch)?;
            pivot_usings(r, usings, &mut ch)?;
        }
        // a raw grid's report: its grid a lowered query, rewritten as any subselect is (main's S3c audit, 2026-10-31)
        SqlSource::GridReport { grid, .. } => ch |= rewrite_mut(r, grid)?,
        // a list's elements: its list rewritten (main's #179, merged 2026-12-16 at `5947f98e7b`)
        SqlSource::ListElements(le) => ch |= rewrite_expr_mut(r, &mut le.list)?,
        // the leaves: a table, a CTE reference, a URL, a plan variable, carried text, a catalog grid, Dual
        _ => {}
    }
    Ok(r.source(s)? | ch)
}

/// A join one of whose sides or whose condition changed, built again in its place (its delivered columns recomputed).
#[inline(never)]
fn rebuilt_join(s: &mut SqlSource) -> Result<(), Refusal> {
    if let SqlSource::Join {
        left, right, kind, on, ..
    } = take_source(s)
    {
        *s = build::join(*left, *right, kind, on.map(|e| *e))?;
    }
    Ok(())
}

/// A pivot's aggregates, each rewritten as the `Reducer` expression it is (a hook sees it).
#[inline(never)]
fn pivot_usings<R: SqlRewriter + ?Sized>(
    r: &mut R,
    usings: &mut Vec<PivotUsing>,
    ch: &mut bool,
) -> Result<(), Refusal> {
    let taken = std::mem::take(usings);
    usings.reserve_exact(taken.len());
    for u in taken {
        let mut agg = SqlExpr::Reducer(u.agg);
        *ch |= rewrite_expr_mut(r, &mut agg)?;
        match agg {
            SqlExpr::Reducer(agg) => usings.push(PivotUsing { agg, ..u }),
            // Java's `(SqlAgg.Reducer) rewriteExpr(u.agg())`: its ClassCastException's message, less the JVM's
            // class-loader clause (`(... are in unnamed module of loader 'app')`)
            other => {
                return Err(Refusal {
                    class: Refusal::CLASS_CAST,
                    message: format!(
                        "class com.legend.sql.SqlExpr${} cannot be cast to class com.legend.sql.SqlAgg$Reducer",
                        crate::java::simple_name(&other)
                    ),
                });
            }
        }
    }
    Ok(())
}

/// A CASE's arms that another CASE holds too (`lite_sql::Whens::Shared`: Java's one list object under several
/// CASEs, the literal pick's position): walked in a copy of the list -- the arms' own nodes, their shared lists a
/// count each -- so the pass sees, arm by arm and in the same order, exactly the nodes it would be handed in place.
/// A walk that changes none (Java's `==` on every child) drops the copy and the list stays the one object; one that
/// changes an arm puts the copy in this CASE's place, by value, and no other holder sees it. (Walking the list
/// itself in place would copy it on the first write access, and a nest of picks would be a tree again.)
#[inline(never)]
fn shared_whens<R: SqlRewriter + ?Sized>(r: &mut R, whens: &mut lite_sql::Whens, c: &mut bool) -> Result<(), Refusal> {
    thread_local! {
        /// how many shared lists this thread's walk is inside
        static INSIDE: std::cell::Cell<u32> = const { std::cell::Cell::new(0) };
    }
    struct Inside;
    impl Drop for Inside {
        fn drop(&mut self) {
            INSIDE.set(INSIDE.get() - 1);
        }
    }
    // THE BOUND, at the outermost shared list of a walk: a walk hands the pass every arm under it, once a holder
    // (main's too: its rewriter walks the one list object under each CASE that holds it), and its SQL is 14 chars an
    // arm at the least (CASE_ARM_CHARS). More arms than a Java StringBuilder's chars / 14 are a nest main cannot
    // answer at any heap: its walk alone is minutes to years, and its writer ends in java.lang.OutOfMemoryError
    // (MEASURED at 26 levels of 2 elements: 492 s at 8 GB, "Required array length 2147483644 + 7 is too large";
    // docs/rust-port/SQL_FUZZ.md). Refused with that class before the walk (a crash of main's as a proper error:
    // rust/oracles/mir/listed-differences.tsv). A nest under the bound is walked, and written, as main's.
    if INSIDE.get() == 0 && (WALKS_BOUND.get() || r.bound_only()) {
        let mut seen = ArmsSeen::new();
        let mut arms = whens.len() as u64;
        for w in whens.iter() {
            arms = arms
                .saturating_add(arms_written(&w.condition, &mut seen))
                .saturating_add(arms_written(&w.then, &mut seen));
        }
        if arms.saturating_mul(CASE_ARM_CHARS) > crate::writer::JAVA_TEXT_MAX_LATIN1 as u64 {
            return Err(Refusal::out_of_memory(format!(
                "{} is longer than the {} chars a Java StringBuilder holds",
                arms_named(arms),
                crate::writer::JAVA_TEXT_MAX_LATIN1
            )));
        }
    }
    if r.bound_only() {
        return Ok(());
    }
    INSIDE.set(INSIDE.get() + 1);
    let _inside = Inside;
    let mut copy: Vec<lite_sql::When> = whens.to_vec();
    let mut ch = false;
    for w in &mut copy {
        ch |= rewrite_expr_mut(r, &mut w.condition)?;
        ch |= rewrite_expr_mut(r, &mut w.then)?;
    }
    if ch {
        *whens = lite_sql::Whens::Own(copy);
        *c = true;
    }
    Ok(())
}

thread_local! {
    /// how many shared lists of arms the passes on this thread have made
    static SHARED_ARMS_MADE: std::cell::Cell<u64> = const { std::cell::Cell::new(0) };
}

thread_local! {
    /// whether a pass's walk on this thread holds a shared list to THE BOUND (`shared_whens`): not while a
    /// dialect's CommonSubexpressions is still to run ([`walks_bound`])
    static WALKS_BOUND: std::cell::Cell<bool> = const { std::cell::Cell::new(true) };
}

/// What [`walks_bound`] hands back: the thread's setting as it was, put back when this is let go.
pub(crate) struct WalksBound(bool);

impl Drop for WalksBound {
    fn drop(&mut self) {
        WALKS_BOUND.set(self.0);
    }
}

/// Whether the passes' walks on this thread hold a shared list of arms to THE BOUND, from here until the value
/// handed back is let go. `false` for the passes of a dialect that run BEFORE its CommonSubexpressions (SQLite,
/// BigQuery): that pass binds the repeated position of a pick to a name, so the nest's TEXT is linear in its depth
/// and main ANSWERS it at any heap, in the time its walks take (MEASURED, main's Java at SQLite: 22 levels of 2
/// elements, 8,388,606 arms, 2,363 chars in 25 s at 512 MB) -- the count of arms says nothing of that text, and the
/// walks here take main's course. The tree CommonSubexpressions leaves is held to the bound as any other
/// ([`shared_arms_bound`], the writer).
pub(crate) fn walks_bound(bound: bool) -> WalksBound {
    WalksBound(WALKS_BOUND.replace(bound))
}

/// Whether no CommonSubexpressions of the dialect's is still to run on this thread ([`walks_bound`]; `true` where no
/// pipeline said otherwise): where one is, a repeated part is bound to a name and its text is written once.
pub(crate) fn walks_bound_now() -> bool {
    WALKS_BOUND.get()
}

/// A pass made a shared list of arms on this thread (`carrier`'s literal pick past its threshold).
pub(crate) fn shared_arms_made() {
    SHARED_ARMS_MADE.set(SHARED_ARMS_MADE.get().wrapping_add(1));
}

/// How many shared lists of arms the passes on this thread have made: what [`shared_arms_bound`] is handed.
pub(crate) fn shared_arms_so_far() -> u64 {
    SHARED_ARMS_MADE.get()
}

/// THE BOUND (`shared_whens`) held to `q` after a dialect's passes, where one of them made a shared list since
/// `before` (no walk otherwise: two thread-local reads a statement; a statement rendered inside another's passes
/// counts for both): the writer and the readers a renderer runs over the tree (a dialect's own scans, the common
/// subexpressions') visit a shared list once a holder, as main's do, and none of them is handed a nest main cannot
/// answer. The walk reads no shared list: the count is of its distinct lists.
pub(crate) fn shared_arms_bound(q: &mut SqlQuery, before: u64) -> Result<(), Refusal> {
    struct Bound;
    impl SqlRewriter for Bound {
        fn name(&self) -> &'static str {
            "SharedArmsBound"
        }
        fn bound_only(&self) -> bool {
            true
        }
    }
    if SHARED_ARMS_MADE.get() != before {
        rewrite_mut(&mut Bound, q)?;
    }
    Ok(())
}

/// The chars a CASE's arm is written in at the least, in every dialect's `case_expr`: ` WHEN `, a condition of a char
/// or more, ` THEN `, a branch of a char or more.
pub(crate) const CASE_ARM_CHARS: u64 = 14;

/// How a refusal names a nest of `arms` arms.
pub(crate) fn arms_named(arms: u64) -> String {
    if arms == u64::MAX {
        return "a CASE of 2^64 WHEN arms or more (a literal array read at a computed position, nested)".to_owned();
    }
    format!("a CASE of {arms} WHEN arms (a literal array read at a computed position, nested)")
}

/// [`arms_written`]'s memo: the arms under each shared list counted, by the list's identity.
pub(crate) type ArmsSeen = lite_base::identity::IdMap<std::sync::Arc<Vec<lite_sql::When>>, u64>;

/// The WHEN arms written with the CASE `e`, at the least (saturating): its own, and those of the CASEs every
/// dialect writes in full with it -- an arm's condition and branch and the ELSE (every `case_expr` writes each),
/// the two sides of an equality, a cast's value, a group's inner. Any other node is not entered (a call may write
/// an argument in another form, or not at all): its arms are written too and left uncounted. A shared list is
/// counted once and remembered (`seen`: by its identity; the map holds the list, as Java's `IdentityHashMap`).
pub(crate) fn arms_written(e: &SqlExpr, seen: &mut ArmsSeen) -> u64 {
    match e {
        SqlExpr::Case { whens, otherwise, .. } => {
            let shared = match whens {
                lite_sql::Whens::Shared(list) => Some(list),
                lite_sql::Whens::Own(_) => None,
            };
            let under = match shared.and_then(|list| seen.get(list).copied()) {
                Some(n) => n,
                None => {
                    let mut n = whens.len() as u64;
                    for wh in whens {
                        n = n
                            .saturating_add(arms_written(&wh.condition, seen))
                            .saturating_add(arms_written(&wh.then, seen));
                    }
                    if let Some(list) = shared {
                        seen.insert(std::sync::Arc::clone(list), n);
                    }
                    n
                }
            };
            match otherwise {
                Some(o) => under.saturating_add(arms_written(o, seen)),
                None => under,
            }
        }
        SqlExpr::Call {
            r#fn: lite_sql::SqlFn::Equal,
            args,
            ..
        } => args.iter().fold(0u64, |n, a| n.saturating_add(arms_written(a, seen))),
        SqlExpr::Cast { value, .. } => arms_written(value, seen),
        SqlExpr::Group { inner, .. } => arms_written(inner, seen),
        _ => 0,
    }
}

/// A DEEP TREE'S CALLS HOLD THEIR ARGUMENTS AS SHARED LISTS (the seam's, for args nested past what an ordinary thread
/// holds: `seam::deep`): a read of the tree that makes each call's list a `lite_sql::Args::Shared` where it stands
/// (the list moved, nothing copied) and hands every node back. The value is the one it was. What it changes is the
/// cost of a COPY of a nested call: a renderer or a pass that copies a call's arguments at every level of a nest of
/// n calls (`ansi::raised` writes a raise's message into a copy of its arguments; a statement's raise sites hold
/// their operands) made the square of n in bytes -- MEASURED 5.7 to 9.0 GB at nests of 4,097 and 5,002 raises, the
/// mutation test's cases 358679 and 671199 -- where main's Java copies a list of references. A copy of a shared
/// list is a count.
pub(crate) struct CallListsShared;

impl SqlRewriter for CallListsShared {
    fn name(&self) -> &'static str {
        "CallListsShared"
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        if let SqlExpr::Call { args, .. } = e
            && matches!(args, lite_sql::Args::Own(_))
        {
            *args = std::mem::replace(args, lite_sql::Args::Own(Vec::new())).shared();
        }
        Ok(false)
    }
}

thread_local! {
    /// The shared argument lists this thread's walks rewrote, by the list they were: what each became, once a
    /// distinct value ([`shared_args`]). Emptied when a render's passes begin and end ([`reshared_cleared`]).
    static RESHARED: std::cell::RefCell<lite_base::identity::IdMap<SharedArgs, Vec<SharedArgs>>> =
        std::cell::RefCell::new(lite_base::identity::IdMap::new());
}

thread_local! {
    /// Whether [`RESHARED`] holds a list (a render that met no shared list pays one read of this flag).
    static RESHARED_HOLDS: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
}

type SharedArgs = std::sync::Arc<Vec<SqlExpr>>;

/// Forget the rewritten shared lists (they are kept only so that equal rewrites of one list are one list again).
#[inline]
pub(crate) fn reshared_cleared() {
    if RESHARED_HOLDS.get() {
        reshared_emptied();
    }
}

#[cold]
#[inline(never)]
fn reshared_emptied() {
    RESHARED_HOLDS.set(false);
    RESHARED.with(|m| *m.borrow_mut() = lite_base::identity::IdMap::new());
}

/// A call's arguments that another call holds too (`lite_sql::Args::Shared`: Java's one operand object under several
/// parents, the composition of a nested `DATETIME_CANON_TEXT`): walked in a copy of the list -- the arguments' own
/// nodes, their shared lists a count each -- so the pass sees, argument by argument and in the same order, exactly
/// the nodes it would be handed in place, ONCE A HOLDER (main's rewriter walks the one object under each parent
/// too). A walk that changes none drops the copy and the list stays the one object. One that changes an argument
/// puts the rewritten list in this call's place and no other holder sees it; and where another holder's walk of the
/// same list came to an EQUAL list (every pass whose rewrite reads the nodes alone), the two hold that one list
/// again -- found by the list they were, held to the value by `==` -- so a nest a pass rewrites stays linear in its
/// depth, as main's (whose `withChildren` builds one new object a parent... and its memory is the garbage
/// collector's); a pass whose rewrite differs by holder keeps each holder's own. (Walking the list itself in place
/// would copy it on the first write access, and the nest would be a tree again.)
#[inline(never)]
fn shared_args<R: SqlRewriter + ?Sized>(r: &mut R, args: &mut lite_sql::Args, c: &mut bool) -> Result<(), Refusal> {
    let mut copy: Vec<SqlExpr> = args.to_vec();
    let mut ch = false;
    exprs(r, &mut copy, &mut ch)?;
    if ch {
        let lite_sql::Args::Shared(was) = &*args else {
            unreachable!("a shared list")
        };
        let was = was.clone();
        RESHARED_HOLDS.set(true);
        *args = RESHARED.with(|m| {
            let mut m = m.borrow_mut();
            let became = m.get_or_insert_with(was, Vec::new);
            match became.iter().find(|b| ***b == copy) {
                Some(b) => lite_sql::Args::Shared(b.clone()),
                None => {
                    let b = std::sync::Arc::new(copy);
                    became.push(b.clone());
                    lite_sql::Args::Shared(b)
                }
            }
        });
        *c = true;
    }
    Ok(())
}

/// Java's `rewriteExpr`, in place: whether `e` is now another node.
pub fn rewrite_expr_mut<R: SqlRewriter + ?Sized>(r: &mut R, e: &mut SqlExpr) -> Result<bool, Refusal> {
    let mut ch = false;
    let c = &mut ch;
    // the children, each in its place, in Java's order
    match e {
        SqlExpr::StoredRead { .. } => stored_read(r, e, c)?,
        // its rows after its collection, rewritten where it has them (main's, merged 2026-11-30)
        SqlExpr::Membership {
            needle,
            collection,
            rows,
            ..
        } => {
            *c |= rewrite_expr_mut(r, needle)?;
            *c |= rewrite_expr_mut(r, collection)?;
            opt_boxed(r, rows, c)?;
        }
        SqlExpr::ReduceCollection { collection, extras, .. } => {
            *c |= rewrite_expr_mut(r, collection)?;
            exprs(r, extras, c)?;
        }
        SqlExpr::Group { inner, .. } => *c |= rewrite_expr_mut(r, inner)?,
        SqlExpr::OrderedListAgg { value, order_by, .. } => {
            *c |= rewrite_expr_mut(r, value)?;
            *c |= rewrite_expr_mut(r, order_by)?;
        }
        SqlExpr::ArrayLit { elements, .. } => exprs(r, elements, c)?,
        SqlExpr::StructLit { fields, .. } => {
            for f in fields {
                *c |= rewrite_expr_mut(r, &mut f.value)?;
            }
        }
        SqlExpr::StructGet { source, .. } => *c |= rewrite_expr_mut(r, source)?,
        SqlExpr::Call { args, .. } => {
            if args.is_shared() {
                shared_args(r, args, c)?;
            } else {
                exprs(r, args, c)?;
            }
        }
        SqlExpr::Case { whens, otherwise, .. } => {
            // (a list made shared, whether or not another CASE still holds it: its arms are counted from here)
            if matches!(whens, lite_sql::Whens::Shared(_)) {
                shared_whens(r, whens, c)?;
            } else {
                for w in whens {
                    *c |= rewrite_expr_mut(r, &mut w.condition)?;
                    *c |= rewrite_expr_mut(r, &mut w.then)?;
                }
            }
            opt_boxed(r, otherwise, c)?;
        }
        SqlExpr::Exists { subquery, .. } => *c |= rewrite_mut(r, subquery)?,
        SqlExpr::InSubquery { value, subquery, .. } => {
            *c |= rewrite_expr_mut(r, value)?;
            *c |= rewrite_mut(r, subquery)?;
        }
        SqlExpr::Quantified { value, subquery, .. } => {
            *c |= rewrite_expr_mut(r, value)?;
            *c |= rewrite_mut(r, subquery)?;
        }
        SqlExpr::CheckedDefects { own, hoists, .. } => {
            *c |= rewrite_expr_mut(r, own)?;
            for h in hoists {
                *c |= rewrite_expr_mut(r, &mut h.envelope)?;
            }
        }
        SqlExpr::CheckedChildValue { envelope, .. } => *c |= rewrite_expr_mut(r, envelope)?,
        // rewriteExpr, not the hook alone: a pass reaches the calls nested under the wrapper
        SqlExpr::CheckedOne { list, .. } => *c |= rewrite_expr_mut(r, list)?,
        SqlExpr::CompactList { list, .. } => *c |= rewrite_expr_mut(r, list)?,
        SqlExpr::ScalarSubquery { subquery, .. } => *c |= rewrite_mut(r, subquery)?,
        // its kind kept, its operands rewritten (main's RaiseText, merged 2026-11-30); its type is always VARCHAR
        SqlExpr::RaiseText { operands, .. } => exprs(r, operands, c)?,
        // its children rewritten in `children()`'s order (main's SqlRewriter: `same ? t : t.withChildren(cs)`; the
        // seam's form of a tagged value or list, 2026-11-30)
        SqlExpr::Tagged {
            tag,
            comparable,
            candidates,
            ..
        } => {
            *c |= rewrite_expr_mut(r, tag)?;
            *c |= rewrite_expr_mut(r, comparable)?;
            for cd in candidates {
                *c |= rewrite_expr_mut(r, &mut cd.value)?;
            }
        }
        SqlExpr::TaggedList {
            positions,
            tags,
            comparable,
            channels,
            rows,
            ..
        } => {
            *c |= rewrite_expr_mut(r, positions)?;
            *c |= rewrite_expr_mut(r, tags)?;
            *c |= rewrite_expr_mut(r, comparable)?;
            for ch in channels {
                *c |= rewrite_expr_mut(r, &mut ch.values)?;
            }
            opt_boxed(r, rows, c)?;
        }
        SqlExpr::JsonObject { kv, .. } => exprs(r, kv, c)?,
        SqlExpr::JsonArray { elements, .. } => exprs(r, elements, c)?,
        SqlExpr::JsonArrayAgg { value, order_keys, .. } => {
            *c |= rewrite_expr_mut(r, value)?;
            for k in order_keys {
                *c |= rewrite_expr_mut(r, &mut k.expr)?;
            }
        }
        SqlExpr::WindowCall {
            r#fn,
            partition_by,
            order_by,
            frame,
            ..
        } => {
            *c |= rewrite_agg_mut(r, r#fn)?;
            exprs(r, partition_by, c)?;
            keys(r, order_by, c)?;
            // the offsets the database computes, rewritten as any expression (main's fa9ecbe27)
            if frame.as_ref().is_some_and(lite_sql::Frame::computed) {
                frame_offsets(r, frame, c)?;
            }
        }
        SqlExpr::Lambda(l) => *c |= rewrite_expr_mut(r, &mut l.body)?,
        SqlExpr::Cast { value, .. } => *c |= rewrite_expr_mut(r, value)?,
        SqlExpr::FoldCall { .. } => fold_call(r, e, c)?,
        SqlExpr::Reducer(red) => rewrite_reducer_mut(r, red, c)?,
        // the leaves
        _ => {}
    }
    // a node whose child changed, built again through its constructor (Java's record constructor: its fact recomputed)
    if ch {
        rebuilt_expr(e)?;
    }
    Ok(r.expr(e)? | ch)
}

/// A stored read: its column rewritten as the `Column` expression it is (a hook sees it), the read built again where
/// the column changed.
#[inline(never)]
fn stored_read<R: SqlRewriter + ?Sized>(r: &mut R, e: &mut SqlExpr, c: &mut bool) -> Result<(), Refusal> {
    let SqlExpr::StoredRead { column, stored, r#type } = take_expr(e) else {
        return Ok(());
    };
    let mut col = SqlExpr::Column(column);
    let new = rewrite_expr_mut(r, &mut col)?;
    match col {
        SqlExpr::Column(column) => {
            // (built here, not in `rebuilt_expr`: `c` is this node's own flag)
            *e = if new {
                *c = true;
                build::stored_read(column, stored)
            } else {
                SqlExpr::StoredRead { column, stored, r#type }
            };
            Ok(())
        }
        other => Err(Refusal::illegal_state(format!(
            "a pass rewrote a stored read's column into {}: a stored read reads a table column, nothing else",
            crate::java::expr_text(&other)
        ))),
    }
}

/// A fold: its source, its lambda rewritten as the `Lambda` expression it is (a hook sees it), its seed.
#[inline(never)]
fn fold_call<R: SqlRewriter + ?Sized>(r: &mut R, e: &mut SqlExpr, c: &mut bool) -> Result<(), Refusal> {
    let SqlExpr::FoldCall {
        mut source,
        lambda,
        mut init,
        acc_is_list,
        homogeneous,
        r#type,
    } = take_expr(e)
    else {
        return Ok(());
    };
    *c |= rewrite_expr_mut(r, &mut source)?;
    let mut l = SqlExpr::Lambda(lambda);
    *c |= rewrite_expr_mut(r, &mut l)?;
    let lambda = match l {
        SqlExpr::Lambda(l) => l,
        other => return Err(Refusal::class_cast(crate::java::simple_name(&other), "Lambda")),
    };
    *c |= rewrite_expr_mut(r, &mut init)?;
    // put back as it is: `rebuilt_expr` builds it again where `c`
    *e = SqlExpr::FoldCall {
        source,
        lambda,
        init,
        acc_is_list,
        homogeneous,
        r#type,
    };
    Ok(())
}

/// A window's computed frame offsets, rewritten (Java's `withOffsets`: the frame made again).
#[inline(never)]
fn frame_offsets<R: SqlRewriter + ?Sized>(
    r: &mut R,
    frame: &mut Option<lite_sql::Frame>,
    c: &mut bool,
) -> Result<(), Refusal> {
    if let Some(fr) = frame.take() {
        let mut offsets: Vec<SqlExpr> = fr.offsets().into_iter().cloned().collect();
        exprs(r, &mut offsets, c)?;
        *frame = Some(
            fr.with_offsets(&mut offsets.into_iter())
                .ok_or_else(|| Refusal::illegal_state("a frame's offsets rewritten fewer"))?,
        );
    }
    Ok(())
}

/// `e`, one of whose children changed, built again in its place: each variant through the constructor Java's
/// `rewriteExpr` calls for it.
#[inline(never)]
fn rebuilt_expr(e: &mut SqlExpr) -> Result<(), Refusal> {
    *e = match take_expr(e) {
        SqlExpr::Membership {
            needle,
            collection,
            rows,
            ..
        } => build::membership_rows(*needle, *collection, rows.map(|o| *o)),
        SqlExpr::ReduceCollection {
            reducer,
            collection,
            extras,
            ..
        } => build::reduce_collection(reducer, *collection, extras),
        SqlExpr::Group { inner, .. } => build::group(*inner),
        SqlExpr::OrderedListAgg { value, order_by, .. } => build::ordered_list_agg(*value, *order_by),
        // the one-argument constructor: the given type is gone
        SqlExpr::ArrayLit { elements, .. } => build::array_lit(elements),
        SqlExpr::StructLit { fields, .. } => build::struct_lit(fields),
        // the two-argument constructor: the given type is gone
        SqlExpr::StructGet { source, field, .. } => build::struct_get_given(*source, field, TypeFact::Unknown),
        SqlExpr::Call { r#fn, args, .. } => build::call_of(r#fn, args),
        SqlExpr::Case {
            whens,
            otherwise,
            reason,
            ..
        } => build::case_reason(whens.into_vec(), otherwise.map(|o| *o), reason),
        SqlExpr::Exists { subquery, .. } => build::exists(*subquery),
        SqlExpr::InSubquery { value, subquery, .. } => build::in_subquery(*value, *subquery),
        SqlExpr::Quantified {
            value,
            comparison,
            quantifier,
            subquery,
            ..
        } => build::quantified(*value, comparison, quantifier, *subquery),
        SqlExpr::CheckedDefects { own, hoists, .. } => build::checked_defects(*own, hoists),
        SqlExpr::CheckedChildValue { envelope, to_many, .. } => build::checked_child_value(*envelope, to_many),
        // Java's `withList`: its flags and stated size kept
        SqlExpr::CheckedOne {
            list,
            scalar_carrier,
            at_least_only,
            stated_size,
            ..
        } => build::checked_one_sized(*list, scalar_carrier, at_least_only, stated_size),
        SqlExpr::CompactList { list, .. } => build::compact_list(*list),
        SqlExpr::ScalarSubquery { subquery, .. } => build::scalar_subquery(*subquery),
        SqlExpr::Tagged {
            tag,
            comparable,
            candidates,
            ..
        } => build::tagged(*tag, *comparable, candidates)?,
        SqlExpr::TaggedList {
            positions,
            tags,
            comparable,
            channels,
            rows,
            order,
            ..
        } => build::tagged_list(*positions, *tags, *comparable, channels, rows.map(|o| *o), order)?,
        SqlExpr::JsonObject { kv, .. } => build::json_object(kv),
        SqlExpr::JsonArray { elements, .. } => build::json_array(elements),
        SqlExpr::JsonArrayAgg { value, order_keys, .. } => build::json_array_agg(*value, order_keys),
        SqlExpr::WindowCall {
            r#fn,
            partition_by,
            order_by,
            frame,
            ..
        } => build::window_call(*r#fn, partition_by, order_by, frame),
        // the two-argument constructor: a rebuilt lambda's fact is UNKNOWN
        SqlExpr::Lambda(l) => SqlExpr::Lambda(build::lambda_of(l.params, *l.body)),
        SqlExpr::Cast {
            value, target, reason, ..
        } => build::cast_reason(*value, target, reason),
        SqlExpr::FoldCall {
            source,
            lambda,
            init,
            acc_is_list,
            homogeneous,
            ..
        } => build::fold_call(*source, lambda, *init, acc_is_list, homogeneous),
        // a stored read and a reducer were built where their own child changed; a raise's text keeps its kind and has
        // no fact to recompute; a leaf has no child
        other => other,
    };
    Ok(())
}

fn rewrite_reducer_mut<R: SqlRewriter + ?Sized>(r: &mut R, red: &mut Reducer, c: &mut bool) -> Result<(), Refusal> {
    let mut ch = false;
    exprs(r, &mut red.args, &mut ch)?;
    keys(r, &mut red.order_by, &mut ch)?;
    if ch {
        *c = true;
        let (args, order_by) = (std::mem::take(&mut red.args), std::mem::take(&mut red.order_by));
        *red = build::reducer(red.r#fn, args, red.distinct, order_by);
    }
    Ok(())
}

/// Java's `rewriteAgg`, in place: a reducer, a ranking or a value function, its arguments rewritten (no hook sees it).
pub fn rewrite_agg_mut<R: SqlRewriter + ?Sized>(r: &mut R, a: &mut SqlAgg) -> Result<bool, Refusal> {
    let mut ch = false;
    match a {
        SqlAgg::Reducer(red) => rewrite_reducer_mut(r, red, &mut ch)?,
        SqlAgg::RankingFn { args, .. } | SqlAgg::ValueFn { args, .. } => exprs(r, args, &mut ch)?,
    }
    Ok(ch)
}

/// An expression walked with no pass's hooks (every hook the identity): for a pass's own inner walks.
pub struct Identity;

impl SqlRewriter for Identity {
    fn name(&self) -> &'static str {
        "SqlRewriter"
    }
}
