// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE PRE-SCAN of the render pipeline (stage S, S3 round 2; no twin in Java: Java runs every pass over every tree).
//! One read-only walk of a statement gathers the KINDS of node it holds ([`Kinds`]); a pass that states what it acts
//! on ([`Scope`], [`crate::rewriter::SqlRewriter::scope`]) is not run over a tree that holds none of it. The rule a
//! pass's scope must meet: over a tree none of whose kinds it names, the pass does NOTHING -- every hook hands every
//! node back (`Ok(false)`), nothing is refused, and the pass leaves no state a later pass reads (a pass is its own
//! object: no pass reads another's). The proof stands beside each `scope`; `tests/dialect_differential.rs` runs every
//! skipped pass over every statement of the oracles and holds the tree it answers to the tree it was handed
//! ([`crate::ansi::passed_audited`]), and the lane fuzz digests hold the refusals' order on mutated trees.
//!
//! WHAT THE WALK REACHES is a superset of what any pass's hooks are handed and of what a hook reads below a node it
//! was handed: every node the rewriter's walk hands a hook ([`crate::rewriter::rewrite_mut`]: every query, source and
//! expression, a stored read's column and a fold's lambda as the expressions the walk makes of them, a pivot's
//! aggregates as reducers) AND every child [`crate::typing::each_child`] names (a window's reducer, a frame's offsets
//! whether computed or not), so a hook that searches a node's `children` finds nothing the kinds do not hold.
//! The kinds are of the tree AS IT IS WHEN SCANNED: a pass that ran may have written new nodes, so the pipeline scans
//! again before it asks the next scope (a plain walk that answers "the same tree" keeps the scan).

use lite_base::identity::IdSet;
use lite_sql::{AggFn, Bound, JoinKind, Reducer, SortKey, SqlAgg, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource};

const FN_WORDS: usize = SqlFn::ALL.len().div_ceil(64);
const AGG_WORDS: usize = AggFn::ALL.len().div_ceil(64);

thread_local! {
    /// The shared lists of arms ([`lite_sql::Whens::Shared`]) the walk of [`Kinds::of`] on this thread has read, by
    /// identity (Java's identity set: it holds each list, so no other list can have a member's address while it is
    /// one): empty between walks.
    static SEEN: std::cell::RefCell<IdSet<SharedArms>> = std::cell::RefCell::new(IdSet::new());
}

/// A list of arms several CASEs hold, as [`lite_sql::Whens::Shared`] holds it.
type SharedArms = std::sync::Arc<Vec<lite_sql::When>>;

/// Whether the shared list `list` is read for the first time in this thread's walk.
#[cold]
fn first_seen(list: &SharedArms) -> bool {
    SEEN.with_borrow_mut(|seen| seen.insert(SharedArms::clone(list)))
}

/// No list of a walk is kept past it (the lists are let go: a count each, as before the walk).
fn forget_seen() {
    SEEN.with_borrow_mut(|seen| {
        if !seen.is_empty() {
            *seen = IdSet::new();
        }
    });
}

/// The kinds of node a statement holds (or, as a pass's [`Scope::Kinds`], the kinds the pass acts on).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Kinds {
    /// one bit an expression variant ([`Kinds::X_STAR_EXCEPT`] ...)
    exprs: u64,
    /// one bit a function a `Call` names
    fns: [u64; FN_WORDS],
    /// one bit an aggregate a reducer names (a `Reducer` expression, a pivot's aggregate, a window's reducer)
    reducers: [u64; AGG_WORDS],
    /// one bit a source variant, a join's kind, a select's clause ([`Kinds::PIVOT`] ...)
    shapes: u32,
}

impl Kinds {
    pub const NONE: Kinds = Kinds {
        exprs: 0,
        fns: [0; FN_WORDS],
        reducers: [0; AGG_WORDS],
        shapes: 0,
    };

    // ---- expression variants: the ones a scope names, and one bit for every other
    pub const X_STAR_EXCEPT: u64 = 1 << 0;
    pub const X_CHECKED_DEFECTS: u64 = 1 << 1;
    pub const X_CHECKED_CHILD_VALUE: u64 = 1 << 2;
    pub const X_REDUCE_COLLECTION: u64 = 1 << 3;
    pub const X_WINDOW_CALL: u64 = 1 << 4;
    pub const X_REDUCER: u64 = 1 << 5;
    pub const X_FOLD_CALL: u64 = 1 << 6;
    pub const X_OTHER: u64 = 1 << 7;

    // ---- shapes
    /// a `SqlSource::Pivot`
    pub const PIVOT: u32 = 1 << 0;
    /// a join of kind ASOF_LEFT
    pub const JOIN_ASOF: u32 = 1 << 1;
    /// a join of kind FULL
    pub const JOIN_FULL: u32 = 1 << 2;
    /// a join of kind CROSS_LATERAL or LEFT_LATERAL
    pub const JOIN_LATERAL: u32 = 1 << 3;
    /// a `SqlSource::Table` that states stored types (`stored_types` not empty)
    pub const STORED_TABLE: u32 = 1 << 4;
    /// a select with a QUALIFY
    pub const QUALIFY: u32 = 1 << 5;
    /// a select one of whose GROUP BY or ORDER BY keys is a literal (NULL, a string, an integer, a float, a decimal,
    /// a boolean)
    pub const LITERAL_KEY: u32 = 1 << 6;
    /// a `SqlQuery::With`
    pub const WITH: u32 = 1 << 7;
    /// a `SqlQuery::Union`
    pub const UNION: u32 = 1 << 8;
    /// a `SqlSource::Cte`
    pub const CTE_READ: u32 = 1 << 9;
    /// a join of kind LEFT
    pub const JOIN_LEFT: u32 = 1 << 10;

    /// The kinds `exprs` (expression variant bits).
    pub const fn exprs(exprs: u64) -> Kinds {
        Kinds { exprs, ..Kinds::NONE }
    }

    /// The kinds `shapes` (shape bits).
    pub const fn shapes(shapes: u32) -> Kinds {
        Kinds { shapes, ..Kinds::NONE }
    }

    /// These kinds and a `Call` of `f`.
    pub const fn call(mut self, f: SqlFn) -> Kinds {
        let i = f as usize;
        self.fns[i / 64] |= 1 << (i % 64);
        self
    }

    /// These kinds and a reducer of `f`.
    pub const fn reducer(mut self, f: AggFn) -> Kinds {
        let i = f as usize;
        self.reducers[i / 64] |= 1 << (i % 64);
        self
    }

    /// These kinds and the expression variants `exprs`.
    pub const fn and_exprs(mut self, exprs: u64) -> Kinds {
        self.exprs |= exprs;
        self
    }

    /// These kinds and the shapes `shapes`.
    pub const fn and_shapes(mut self, shapes: u32) -> Kinds {
        self.shapes |= shapes;
        self
    }

    /// Whether the two hold a kind in common.
    pub fn meets(&self, other: &Kinds) -> bool {
        self.exprs & other.exprs != 0
            || self.shapes & other.shapes != 0
            || self.fns.iter().zip(&other.fns).any(|(a, b)| a & b != 0)
            || self.reducers.iter().zip(&other.reducers).any(|(a, b)| a & b != 0)
    }

    /// Whether every kind of `other` is one of these (the audit's: what a recording pass was handed is in the scan).
    pub fn holds(&self, other: &Kinds) -> bool {
        other.exprs & !self.exprs == 0
            && other.shapes & !self.shapes == 0
            && self.fns.iter().zip(&other.fns).all(|(a, b)| b & !a == 0)
            && self.reducers.iter().zip(&other.reducers).all(|(a, b)| b & !a == 0)
    }

    /// The kinds of `q`: one read-only walk.
    pub fn of(q: &SqlQuery) -> Kinds {
        let mut k = Kinds::NONE;
        // (nothing of a walk that unwound is left)
        forget_seen();
        k.query(q);
        // (the shared lists this walk read: held no longer than the walk)
        forget_seen();
        k
    }

    fn query(&mut self, q: &SqlQuery) {
        match q {
            SqlQuery::Select(s) => self.select(s),
            SqlQuery::Union(u) => {
                self.shapes |= Kinds::UNION;
                for b in &u.branches {
                    self.query(b);
                }
            }
            SqlQuery::With(w) => {
                self.shapes |= Kinds::WITH;
                for c in &w.ctes {
                    self.query(&c.query);
                }
                self.query(&w.body);
            }
        }
    }

    fn select(&mut self, s: &SqlSelect) {
        for p in &s.projections {
            self.expr(&p.expr);
        }
        self.source(&s.from);
        self.opt(s.r#where.as_ref());
        self.exprs_of(&s.group_by);
        self.opt(s.having.as_ref());
        self.opt(s.qualify.as_ref());
        self.keys(&s.order_by);
        self.note_select(s);
    }

    fn source(&mut self, s: &SqlSource) {
        self.note_source(s);
        match s {
            SqlSource::Subselect { inner, .. } => self.query(inner),
            SqlSource::Join { left, right, on, .. } => {
                self.source(left);
                self.source(right);
                self.opt(on.as_deref());
            }
            SqlSource::Pivot {
                source,
                on,
                r#in,
                named,
                usings,
                ..
            } => {
                self.source(source);
                self.exprs_of(on);
                self.exprs_of(r#in);
                self.exprs_of(named);
                for u in usings {
                    self.reducer_of(&u.agg);
                }
            }
            SqlSource::Values { rows, .. } => {
                for row in rows {
                    self.exprs_of(row);
                }
            }
            SqlSource::GridReport { grid, .. } => self.query(grid),
            SqlSource::ListElements(le) => self.expr(&le.list),
            SqlSource::Table { .. }
            | SqlSource::Cte { .. }
            | SqlSource::Dual
            | SqlSource::SourceUrl(_)
            | SqlSource::RawSql { .. }
            | SqlSource::Catalog { .. } => {}
        }
    }

    fn opt(&mut self, e: Option<&SqlExpr>) {
        if let Some(e) = e {
            self.expr(e);
        }
    }

    fn exprs_of(&mut self, es: &[SqlExpr]) {
        for e in es {
            self.expr(e);
        }
    }

    fn keys(&mut self, ks: &[SortKey]) {
        for k in ks {
            self.expr(&k.expr);
        }
    }

    /// A reducer, as the `Reducer` expression the walk (a pivot's aggregate) or `children` (a window's) makes of it.
    fn reducer_of(&mut self, r: &Reducer) {
        self.exprs |= Kinds::X_REDUCER;
        let i = r.r#fn as usize;
        self.reducers[i / 64] |= 1 << (i % 64);
        self.exprs_of(&r.args);
        self.keys(&r.order_by);
    }

    fn bound(&mut self, b: &Bound) {
        if let Some(offset) = b.computed_offset() {
            self.expr(offset);
        }
    }

    /// The kinds of the one expression `e` (not of its children).
    fn note_expr(&mut self, e: &SqlExpr) {
        self.exprs |= match e {
            SqlExpr::StarExcept { .. } => Kinds::X_STAR_EXCEPT,
            SqlExpr::CheckedDefects { .. } => Kinds::X_CHECKED_DEFECTS,
            SqlExpr::CheckedChildValue { .. } => Kinds::X_CHECKED_CHILD_VALUE,
            SqlExpr::ReduceCollection { .. } => Kinds::X_REDUCE_COLLECTION,
            SqlExpr::WindowCall { .. } => Kinds::X_WINDOW_CALL,
            SqlExpr::FoldCall { .. } => Kinds::X_FOLD_CALL,
            SqlExpr::Reducer(r) => {
                let i = r.r#fn as usize;
                self.reducers[i / 64] |= 1 << (i % 64);
                Kinds::X_REDUCER
            }
            SqlExpr::Call { r#fn, .. } => {
                let i = *r#fn as usize;
                self.fns[i / 64] |= 1 << (i % 64);
                Kinds::X_OTHER
            }
            _ => Kinds::X_OTHER,
        };
    }

    /// The kinds of the one source `s`.
    fn note_source(&mut self, s: &SqlSource) {
        self.shapes |= match s {
            SqlSource::Table { stored_types, .. } if !stored_types.is_empty() => Kinds::STORED_TABLE,
            SqlSource::Cte { .. } => Kinds::CTE_READ,
            SqlSource::Pivot { .. } => Kinds::PIVOT,
            SqlSource::Join { kind, .. } => match kind {
                JoinKind::AsofLeft => Kinds::JOIN_ASOF,
                JoinKind::Full => Kinds::JOIN_FULL,
                JoinKind::CrossLateral | JoinKind::LeftLateral => Kinds::JOIN_LATERAL,
                JoinKind::Left => Kinds::JOIN_LEFT,
                JoinKind::Inner | JoinKind::Right | JoinKind::Cross => 0,
            },
            _ => 0,
        };
    }

    /// The kinds of the one select `s` (its clauses' shapes).
    fn note_select(&mut self, s: &SqlSelect) {
        if s.qualify.is_some() {
            self.shapes |= Kinds::QUALIFY;
        }
        if s.group_by.iter().chain(s.order_by.iter().map(|k| &k.expr)).any(literal) {
            self.shapes |= Kinds::LITERAL_KEY;
        }
    }

    /// An expression and everything under it: the rewriter's walk's children and `typing::each_child`'s, both.
    fn expr(&mut self, e: &SqlExpr) {
        self.note_expr(e);
        match e {
            // (its column, the `Column` the walk and `children` make of it: a leaf)
            SqlExpr::StoredRead { .. }
            | SqlExpr::Column(_)
            | SqlExpr::RowOrder { .. }
            | SqlExpr::Star { .. }
            | SqlExpr::StringLit { .. }
            | SqlExpr::IntLit { .. }
            | SqlExpr::FloatLit { .. }
            | SqlExpr::DecimalLit { .. }
            | SqlExpr::BoolLit { .. }
            | SqlExpr::NullLit { .. }
            | SqlExpr::DateLit { .. }
            | SqlExpr::KeyCell { .. }
            | SqlExpr::PlanParam { .. }
            | SqlExpr::FormatLit { .. }
            | SqlExpr::DatePartLit { .. }
            | SqlExpr::JsonKindLit { .. }
            | SqlExpr::TypeNameLit { .. }
            | SqlExpr::TimestampLit { .. }
            | SqlExpr::TimeLit { .. }
            | SqlExpr::StarExcept { .. } => {}
            SqlExpr::Membership {
                needle,
                collection,
                rows,
                ..
            } => {
                self.expr(needle);
                self.expr(collection);
                self.opt(rows.as_deref());
            }
            SqlExpr::ReduceCollection { collection, extras, .. } => {
                self.expr(collection);
                self.exprs_of(extras);
            }
            SqlExpr::Group { inner, .. } => {
                self.expr(inner);
            }
            SqlExpr::OrderedListAgg { value, order_by, .. } => {
                self.expr(value);
                self.expr(order_by);
            }
            SqlExpr::ArrayLit { elements, .. } | SqlExpr::JsonArray { elements, .. } => {
                self.exprs_of(elements);
            }
            SqlExpr::StructLit { fields, .. } => {
                for f in fields {
                    self.expr(&f.value);
                }
            }
            SqlExpr::StructGet { source, .. } => {
                self.expr(source);
            }
            SqlExpr::Call { args, .. } => {
                self.exprs_of(args);
            }
            SqlExpr::Case { whens, otherwise, .. } => {
                // a list of arms several CASEs hold (a literal pick's nest: a graph, linear in its depth) is read
                // under the first: the kinds are a union, and the same nodes add nothing to it a second time
                let read = match whens {
                    lite_sql::Whens::Shared(list) => first_seen(list),
                    lite_sql::Whens::Own(_) => true,
                };
                if read {
                    for w in whens {
                        self.expr(&w.condition);
                        self.expr(&w.then);
                    }
                }
                self.opt(otherwise.as_deref());
            }
            SqlExpr::Exists { subquery, .. } | SqlExpr::ScalarSubquery { subquery, .. } => {
                self.query(subquery);
            }
            SqlExpr::InSubquery { value, subquery, .. } | SqlExpr::Quantified { value, subquery, .. } => {
                self.expr(value);
                self.query(subquery);
            }
            SqlExpr::CheckedDefects { own, hoists, .. } => {
                self.expr(own);
                for h in hoists {
                    self.expr(&h.envelope);
                }
            }
            SqlExpr::CheckedChildValue { envelope, .. } => {
                self.expr(envelope);
            }
            SqlExpr::CheckedOne { list, .. } | SqlExpr::CompactList { list, .. } => {
                self.expr(list);
            }
            SqlExpr::RaiseText { operands, .. } => {
                self.exprs_of(operands);
            }
            SqlExpr::Tagged {
                tag,
                comparable,
                candidates,
                ..
            } => {
                self.expr(tag);
                self.expr(comparable);
                for c in candidates {
                    self.expr(&c.value);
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
                self.expr(positions);
                self.expr(tags);
                self.expr(comparable);
                for c in channels {
                    self.expr(&c.values);
                }
                self.opt(rows.as_deref());
            }
            SqlExpr::JsonObject { kv, .. } => {
                self.exprs_of(kv);
            }
            SqlExpr::JsonArrayAgg { value, order_keys, .. } => {
                self.expr(value);
                for k in order_keys {
                    self.expr(&k.expr);
                }
            }
            SqlExpr::WindowCall {
                r#fn,
                partition_by,
                order_by,
                frame,
                ..
            } => {
                match r#fn.as_ref() {
                    // (`children` makes a `Reducer` of it; the walk rewrites its arguments and keys)
                    SqlAgg::Reducer(r) => self.reducer_of(r),
                    SqlAgg::RankingFn { args, .. } | SqlAgg::ValueFn { args, .. } => self.exprs_of(args),
                }
                self.exprs_of(partition_by);
                self.keys(order_by);
                if let Some(frame) = frame {
                    self.bound(&frame.from);
                    self.bound(&frame.to);
                }
            }
            SqlExpr::Lambda(l) => {
                self.expr(&l.body);
            }
            SqlExpr::Cast { value, .. } => {
                self.expr(value);
            }
            SqlExpr::FoldCall {
                source, lambda, init, ..
            } => {
                // (its lambda, the `Lambda` the walk and `children` make of it: its body below)
                self.exprs |= Kinds::X_FOLD_CALL | Kinds::X_OTHER;
                self.expr(source);
                self.expr(&lambda.body);
                self.expr(init);
            }
            SqlExpr::Reducer(r) => self.reducer_of(r),
        }
    }
}

/// A literal key, as `ConstantKeysAsExpressions` reads one.
fn literal(e: &SqlExpr) -> bool {
    matches!(
        e,
        SqlExpr::NullLit { .. }
            | SqlExpr::StringLit { .. }
            | SqlExpr::IntLit { .. }
            | SqlExpr::FloatLit { .. }
            | SqlExpr::DecimalLit { .. }
            | SqlExpr::BoolLit { .. }
    )
}

/// What a pass says of itself to the pipeline ([`crate::rewriter::SqlRewriter::scope`]).
#[derive(Debug, Clone, Copy)]
pub enum Scope {
    /// Nothing said: the pass runs over every tree, through its `rewrite_root`, and the tree is scanned again
    /// after it.
    Always,
    /// The pass does nothing over any tree (a `CarrierStrategies` of a dialect with native lists): never run.
    Never,
    /// The pass does nothing over a tree that holds none of these kinds: not run over such a tree; run through its
    /// `rewrite_root` over any other, the tree scanned again after it.
    Kinds(Kinds),
    /// [`Scope::Kinds`] of a pass whose `rewrite_root` is the trait's own plain walk (it overrides none): run through
    /// [`crate::rewriter::SqlRewriter::walk_root`], which says whether the tree is another, so a walk that changed
    /// nothing keeps the scan.
    Walk(Kinds),
    /// A pass whose `rewrite_root` is the trait's own plain walk, run over every tree; the walk says whether the tree
    /// is another.
    WalkAlways,
    /// The pass does nothing over a statement whose ROOT this answers false for (a pass of the root alone); run
    /// through its `rewrite_root` otherwise.
    Root(fn(&SqlQuery) -> bool),
}

/// What the rewriter's walk hands a pass's hooks over a tree, as kinds: the audit's recording pass
/// ([`crate::ansi::passed_audited`] holds [`Kinds::of`] to hold every one).
#[doc(hidden)]
pub struct Handed(pub Kinds);

impl crate::rewriter::SqlRewriter for Handed {
    fn name(&self) -> &'static str {
        "Kinds.Handed"
    }

    fn select(&mut self, q: &mut SqlQuery) -> Result<bool, crate::refusal::Refusal> {
        if let SqlQuery::Select(s) = q {
            self.0.note_select(s);
        }
        Ok(false)
    }

    fn union(&mut self, _q: &mut SqlQuery) -> Result<bool, crate::refusal::Refusal> {
        self.0.shapes |= Kinds::UNION;
        Ok(false)
    }

    fn with(&mut self, _q: &mut SqlQuery) -> Result<bool, crate::refusal::Refusal> {
        self.0.shapes |= Kinds::WITH;
        Ok(false)
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, crate::refusal::Refusal> {
        self.0.note_source(s);
        Ok(false)
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, crate::refusal::Refusal> {
        self.0.note_expr(e);
        Ok(false)
    }
}
