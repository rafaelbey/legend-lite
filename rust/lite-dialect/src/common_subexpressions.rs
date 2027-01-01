// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `CommonSubexpressions` (`core/src/main/java/com/legend/sql/dialect/CommonSubexpressions.java`): a large
//! subexpression a projection or a filter repeats is written ONCE, for a database whose statements are capped (SQLite:
//! 1,000,000 bytes). An equal subtree is one node, and a repeated node becomes a column of a one-row derived table
//! under a scalar subquery: `(SELECT e' FROM (SELECT <node> AS v) AS __cseN)`, `N` counted by the pass object from 0
//! (a fresh pass for each render). SQLite installs it last of its passes ([`crate::sqlite`]); BigQuery does too.
//!
//! Only a node whose value cannot depend on where it is evaluated is moved: no aggregate or window, no subquery but a
//! bind, nothing that raises and no fresh value, and nothing naming a lambda's parameter (a lambda's body is bound
//! within itself first). A projection with an aggregate or window anywhere is left as it is, and so is an explosion.
//!
//! **Identity.** Java first makes every equal subtree one object (`canonical`, a pool by `equals`), then counts each
//! node's uses and replaces a node by identity -- so after `canonical` Java's identity is structural equality, and this
//! port keys every one of those maps by equality: the uses are counted over the expression's hash-consed DAG (a node
//! per distinct subtree, its edges its children), a replaced node is every subtree equal to it, and a lambda bound once
//! is bound once for every equal lambda. `canonical`'s own rebuilds (a parent of a re-pooled child rebuilt through
//! `withChildren`) recompute what the node already holds, so Rust keeps the tree as it came. Java's selects are
//! likewise rewritten once per content (`rewritten`, a `HashMap` by `equals`): an equal select met again is handed the
//! first one's rewrite, a node Java's `==` tells apart from its input.
//!
//! **Not exact.** Among repeated nodes of the same size Java binds the first its `IdentityHashMap` iterates --
//! identity-hash order, the JVM's implementation's, not a rule; Rust binds the first met in a pre-order walk of the
//! expression. Six answers of the product oracle at 8d6bc27c5 meet such a tie, and main answers each of them two ways
//! as the identity-hash stream moves (PARITY.md: Rust's answer is one of the two).

use crate::build;
use crate::carrier::map_children;
use crate::explosion_markers::{is_marker_select, is_unnest};
use crate::refusal::Refusal;
use crate::rewriter::{Rw, SqlRewriter};
use crate::typing::children;
use lite_base::identity::{IdMap, IdSet};
use lite_sql::{Origin, Scalar, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource, SqlType, TypeFact};
use std::collections::{HashMap, HashSet};

/// The expanded size, in nodes, from which a repeated node is bound.
const MIN_SIZE: u64 = 40;

/// The calls written as a regular expression's walk: a statement of its own (SqliteRegex: two kilobytes).
const WALKS: &[SqlFn] = &[
    SqlFn::RegexpExtract,
    SqlFn::RegexpExtractAll,
    SqlFn::RegexpReplace,
    SqlFn::RegexpFullMatch,
    SqlFn::Matches,
    // a full match of the numeric text (main's census J20, merged 2026-11-30)
    SqlFn::IsNumeric,
];

/// The calls written as a subquery over a list's elements.
const SUBQUERIES: &[SqlFn] = &[
    SqlFn::ListFilter,
    SqlFn::ListTransform,
    SqlFn::ListSort,
    SqlFn::ListSortDesc,
    SqlFn::ListDistinct,
    SqlFn::Split,
    SqlFn::SplitPart,
    SqlFn::PureSplitPart,
];

/// Java's `CommonSubexpressions`, one per render.
#[derive(Debug, Default)]
pub struct CommonSubexpressions {
    /// the fresh names' counter (`__cse<n>`)
    fresh: usize,
    /// the selects already rewritten, by content ([`identity`]: no select is kept as a key), each with its rewrite,
    /// `None` where it is the select itself
    rewritten: HashMap<u128, Option<SqlQuery>>,
    /// whether the statement under way holds one select only (`rewrite_root` counts them): its hook is called once, so
    /// no equal select is met again and none is remembered
    lone: bool,
    /// the selects met, kept whole beside their identities, when the identities are being held to equality
    /// ([`verifying`]): what the memo held as its keys until stage S step S3
    met: Vec<(SqlSelect, u128)>,
}

/// The selects of a statement, counted by the walk itself (every hook the identity but this count).
struct Selects(usize);

impl SqlRewriter for Selects {
    fn name(&self) -> &'static str {
        "CommonSubexpressions.Selects"
    }

    fn select(&mut self, _q: &mut SqlQuery) -> Result<bool, Refusal> {
        self.0 += 1;
        Ok(false)
    }
}

/// A select's identity in the memo: 128 bits of its whole content, read through the tree's derived `Hash` (which
/// reads the fields the tree's equality compares).
///
/// Java's `rewritten` is a `HashMap` by `equals`, and its key is a reference to the select. This tree holds its
/// children by value, so a key kept whole is a copy of every select under it, at each level of a nest of selects a
/// copy of the levels below: quadratic memory (docs/rust-port/SQL_FUZZ.md, round 4). The identity stands for the
/// content instead; equal selects have one identity, and two unequal selects have one with a chance of about 2^-128 a
/// pair (two lanes of 64 bits mixed apart), which is not checked against the content: the content is not kept. With
/// `LITE_CSE_VERIFY` set in the environment (and in every unit test) the pass keeps it and asserts, select by select,
/// that the identities part the selects exactly as equality does ([`verifying`]).
fn identity(s: &SqlSelect) -> u128 {
    content_identity(s)
}

/// [`identity`] of any content read through its `Hash`: equal contents have one identity, two unequal ones have one
/// with a chance of about 2^-128 a pair.
pub(crate) fn content_identity<T: std::hash::Hash + ?Sized>(s: &T) -> u128 {
    // a type the content holds many times is hashed once (Java finds a raise site by `equals`, which is `==` first:
    // main reads no shared type through there)
    let _types = lite_sql::TypeMemo::open();
    let mut h = Identity {
        a: 0x243f_6a88_85a3_08d3,
        b: 0x1319_8a2e_0370_7344,
        n: 0,
    };
    s.hash(&mut h);
    let a = mum(h.a ^ h.n, 0x9e37_79b9_7f4a_7c15);
    let b = mum(h.b ^ h.n.rotate_left(32), 0xc2b2_ae3d_27d4_eb4f);
    (u128::from(a) << 64) | u128::from(b)
}

/// The two lanes of [`identity`], each word of the content folded into both.
struct Identity {
    a: u64,
    b: u64,
    /// the words folded so far
    n: u64,
}

/// A 64 by 64 bit product, its halves folded.
#[inline]
fn mum(x: u64, y: u64) -> u64 {
    let p = u128::from(x) * u128::from(y);
    (p as u64) ^ ((p >> 64) as u64)
}

impl Identity {
    #[inline]
    fn word(&mut self, x: u64) {
        self.n = self.n.wrapping_add(1);
        self.a = mum(self.a ^ x, 0xa076_1d64_78bd_642f ^ self.n);
        self.b = mum(
            self.b ^ x.rotate_left(29),
            0xe703_7ed1_a0b4_28db ^ self.n.rotate_left(17),
        );
    }
}

impl std::hash::Hasher for Identity {
    fn finish(&self) -> u64 {
        self.a
    }

    fn write(&mut self, bytes: &[u8]) {
        let (words, rest) = bytes.as_chunks::<8>();
        for w in words {
            self.word(u64::from_le_bytes(*w));
        }
        let mut last = [0u8; 8];
        last[..rest.len()].copy_from_slice(rest);
        // the bytes left, and how many the whole slice was: two slices of one prefix differ here
        self.word(u64::from_le_bytes(last));
        self.word(bytes.len() as u64);
    }

    fn write_u8(&mut self, i: u8) {
        self.word(u64::from(i));
    }

    fn write_u32(&mut self, i: u32) {
        self.word(u64::from(i));
    }

    fn write_u64(&mut self, i: u64) {
        self.word(i);
    }

    fn write_usize(&mut self, i: usize) {
        self.word(i as u64);
    }
}

impl CommonSubexpressions {
    pub fn new() -> CommonSubexpressions {
        CommonSubexpressions::default()
    }

    /// Java's `selectOnce`: the select with each projection's and its filter's repeated large nodes bound, or none
    /// when nothing was.
    fn select_once(&mut self, s: &SqlSelect) -> Result<Option<SqlSelect>, Refusal> {
        if is_marker_select(s) {
            return Ok(None);
        }
        // (a projection or a filter left as it is is copied only once one was bound: a select with none is not copied)
        let mut bound: Vec<Option<lite_sql::Projection>> = Vec::new();
        let mut changed = false;
        for (i, p) in s.projections.iter().enumerate() {
            let e = if is_unnest(&p.expr) || grouped(&p.expr) {
                None
            } else {
                self.shared(&p.expr)?
            };
            if let Some(e) = e {
                changed = true;
                bound.resize_with(i, || None);
                bound.push(Some(build::projection(e, p.alias.clone(), p.out.clone())?));
            }
        }
        let filter = match &s.r#where {
            Some(w) if !grouped(w) => self.shared(w)?,
            _ => None,
        };
        if !changed && filter.is_none() {
            return Ok(None);
        }
        bound.resize_with(s.projections.len(), || None);
        let ps = bound
            .into_iter()
            .zip(&s.projections)
            .map(|(b, p)| b.unwrap_or_else(|| p.clone()))
            .collect();
        let r#where = filter.or_else(|| s.r#where.clone());
        let mut out = s.clone();
        out.projections = ps;
        out.r#where = r#where;
        Ok(Some(build::select(out)?))
    }

    /// Java's `shared`: `e` with its repeated large nodes bound; none when nothing was.
    fn shared(&mut self, e: &SqlExpr) -> Result<Option<SqlExpr>, Refusal> {
        self.bound(e)
    }

    /// Java's `bound`: `e` with its largest repeated movable node bound once, recursively; none when it has none.
    fn bound(&mut self, e0: &SqlExpr) -> Result<Option<SqlExpr>, Refusal> {
        let lambdas = self.lambdas_bound(e0, &mut Vec::new())?;
        let e = lambdas.as_ref().unwrap_or(e0);
        // a node bound is written twice under another: an expression of fewer than two such nodes and one has none,
        // and its pooled tree is not made (a subquery's node there is its whole text, at each level of a nest)
        if size(e) < 2 * MIN_SIZE + 1 {
            return Ok(lambdas);
        }
        // a node's key holds its types by their numbers in this memo, for the pooled tree's life
        let _types = lite_sql::TypeMemo::open();
        let mut dag = Dag::default();
        let root = dag.intern(e)?;
        let mut uses = vec![0usize; dag.nodes.len()];
        let mut order = Vec::new();
        let mut params = HashSet::new();
        dag.visit(root, &mut uses, &mut order, &mut params);
        let mut best: Option<usize> = None;
        let mut best_size = 0;
        for id in order {
            if uses[id] < 2 || id == root {
                continue;
            }
            let node = &dag.nodes[id];
            if node.size >= MIN_SIZE && node.size > best_size && node.movable && !dag.names_any(id, &params) {
                best = Some(id);
                best_size = node.size;
            }
        }
        let Some(best) = best else {
            return Ok(lambdas);
        };
        let best = dag.subtree(e, best)?;
        let alias = format!("__cse{}", self.fresh);
        self.fresh += 1;
        let reference = match best.r#type() {
            TypeFact::Typed { r#type, .. } => {
                build::typed_column(Some(&alias), "v", r#type.clone(), true, Origin::Derived)
            }
            _ => build::derived(Some(&alias), "v"),
        };
        let replaced = replace(e, &best, &reference)?.unwrap_or_else(|| e.clone());
        let outer = self.bound(&replaced)?.unwrap_or(replaced);
        let inner = self.bound(&best)?.unwrap_or(best);
        let inner_out = column(&inner);
        let bind = build::select_of(
            vec![build::projection(inner, Some("v".to_owned()), inner_out)?],
            SqlSource::Dual,
            Vec::new(),
        )?;
        let outer_out = column(&outer);
        let use_ = build::select_of(
            vec![build::projection(outer, Some("v".to_owned()), outer_out)?],
            build::subselect(build::query(bind), &alias, None),
            Vec::new(),
        )?;
        Ok(Some(build::scalar_subquery(build::query(use_))))
    }

    /// Java's `lambdasBound`: `e` with each lambda's body bound within itself; none when no body was. A lambda equal
    /// to one already bound takes that one's answer (Java's `done`, by identity over the pooled tree).
    fn lambdas_bound(
        &mut self,
        e: &SqlExpr,
        done: &mut Vec<(SqlExpr, Option<SqlExpr>)>,
    ) -> Result<Option<SqlExpr>, Refusal> {
        // asked once, of the whole expression: asked again at each node below, the walk is quadratic in a nest's depth
        if !holds_lambda(e) {
            return Ok(None);
        }
        self.lambdas_bound_in(e, done)
    }

    fn lambdas_bound_in(
        &mut self,
        e: &SqlExpr,
        done: &mut Vec<(SqlExpr, Option<SqlExpr>)>,
    ) -> Result<Option<SqlExpr>, Refusal> {
        if let SqlExpr::Lambda(l) = e {
            if let Some((_, known)) = done.iter().find(|(k, _)| k == e) {
                return Ok(known.clone());
            }
            let out = self.bound(&l.body)?.map(|body| {
                SqlExpr::Lambda(lite_sql::Lambda {
                    params: l.params.clone(),
                    body: Box::new(body),
                    r#type: l.r#type.clone(),
                })
            });
            done.push((e.clone(), out.clone()));
            return Ok(out);
        }
        map_children(e, &mut |k| self.lambdas_bound_in(k, done))
    }
}

impl SqlRewriter for CommonSubexpressions {
    fn name(&self) -> &'static str {
        "CommonSubexpressions"
    }

    /// The statement's selects counted first: where there is one, its hook runs once and remembers nothing (the walk
    /// that counts visits the nodes this pass's walk visits; no hook of it changes or refuses a node).
    fn rewrite_root(&mut self, q: SqlQuery) -> Result<SqlQuery, Refusal> {
        let mut q = q;
        let mut selects = Selects(0);
        crate::rewriter::rewrite_mut(&mut selects, &mut q)?;
        self.lone = selects.0 <= 1;
        crate::rewriter::rewrite_mut(self, &mut q)?;
        Ok(q)
    }

    /// Java's `select`: an equal select met again is handed the first one's rewrite.
    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        if self.lone {
            return crate::rewriter::select_replaced(s, |s| Ok(self.select_once(s)?.map(build::query)));
        }
        crate::rewriter::select_boxed(s, |s| {
            let key = identity(&s);
            if verifying() {
                self.verified(&s, key);
            }
            if let Some(known) = self.rewritten.get(&key) {
                // a node Java's `==` tells apart from its input, also where the first was left as it was
                return Ok(Rw::New(match known {
                    Some(known) => known.clone(),
                    None => build::query(s),
                }));
            }
            let rewritten = self.select_once(&s)?.map(build::query);
            // (`select_once` rewrites no select: the memo is as it was looked up)
            self.rewritten.insert(key, rewritten.clone());
            Ok(match rewritten {
                Some(rewritten) => Rw::New(rewritten),
                None => Rw::Same(build::query(s)),
            })
        })
    }
}

/// The selects of a statement whose identities are held to equality.
const VERIFIED: usize = 256;

/// Whether the pass holds its memo's identities to equality as it goes: in a unit test, and where the environment
/// names `LITE_CSE_VERIFY` (read once; the differential and the mutation test are run with it: PARITY.md).
pub(crate) fn verifying() -> bool {
    static SET: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    cfg!(test) || *SET.get_or_init(|| std::env::var_os("LITE_CSE_VERIFY").is_some())
}

impl CommonSubexpressions {
    /// [`identity`] held to equality: `s` has the identity of an earlier select exactly when it equals it.
    fn verified(&mut self, s: &SqlSelect, key: u128) {
        // (the first selects of a statement: each is compared with every one before it, so a nest of thousands
        // would be cubic)
        if self.met.len() >= VERIFIED {
            return;
        }
        for (earlier, its) in &self.met {
            let equal = earlier == s;
            let same = key == *its;
            assert!(
                equal == same,
                "CommonSubexpressions: two selects are {} and their identities {}: {earlier:?} / {s:?}",
                if equal { "equal" } else { "not equal" },
                if same { "are one" } else { "differ" },
            );
        }
        self.met.push((s.clone(), key));
    }
}

/// Java's `column(e)`: `v`'s output, typed as `e` is, when it is typed.
fn column(e: &SqlExpr) -> Option<lite_sql::OutputCol> {
    match e.r#type() {
        TypeFact::Typed { r#type, .. } => Some(build::output_col("v", r#type.clone(), true)),
        _ => None,
    }
}

/// Whether a lambda is anywhere in `e` (a subtree with none is its own `lambdasBound`).
fn holds_lambda(e: &SqlExpr) -> bool {
    matches!(e, SqlExpr::Lambda(_)) || crate::typing::any_child(e, holds_lambda)
}

/// Java's `replace`: `e` with every subtree equal to `target` (Java's identity over the pooled tree) replaced by
/// `with`, a parent rebuilt through `withChildren`; none when nothing was.
fn replace(e: &SqlExpr, target: &SqlExpr, with: &SqlExpr) -> Result<Option<SqlExpr>, Refusal> {
    if e == target {
        return Ok(Some(with.clone()));
    }
    map_children(e, &mut |k| replace(k, target, with))
}

/// An aggregate or a window anywhere: the select's own grouping reads it (Java's `grouped`).
fn grouped(e: &SqlExpr) -> bool {
    matches!(e, SqlExpr::Reducer(_) | SqlExpr::WindowCall { .. }) || crate::typing::any_child(e, grouped)
}

/// The unqualified column names `e` reads (Java's `names`; a lambda parameter is one).
fn names(e: &SqlExpr, into: &mut HashSet<String>) {
    if let SqlExpr::Column(c) = e
        && c.table.is_none()
    {
        into.insert(c.name.clone());
    }
    for k in children(e) {
        names(&k, into);
    }
}

fn has_names(e: &SqlExpr) -> bool {
    let mut out = HashSet::new();
    names(e, &mut out);
    !out.is_empty()
}

/// A node's own weight as written (Java's `size`, less its children): a walk's or a subquery's weight, else one, and
/// a bind's expressions, which are no child of its node.
fn own_size(e: &SqlExpr) -> u64 {
    let mut n = match e {
        SqlExpr::Call { r#fn, .. } if WALKS.contains(r#fn) => 200,
        SqlExpr::Call { r#fn, .. } if SUBQUERIES.contains(r#fn) => 20,
        _ => 1,
    };
    if let Some((use_, bind)) = bind_shape(e) {
        for p in use_.projections.iter().chain(&bind.projections) {
            n = (u64::MAX / 4).min(n + size(&p.expr));
        }
    }
    n
}

/// Java's `size`, over a tree (a bind's expressions are not in the DAG).
fn size(e: &SqlExpr) -> u64 {
    let mut n = own_size(e);
    // (the children handed one by one: `children`'s list a node was 21,040 bytes a call of the bench's large
    // BigQuery statements, MEASURED by allocation site)
    let _ = crate::typing::each_child(e, |k| {
        n = (u64::MAX / 4).min(n + size(k));
        std::ops::ControlFlow::<()>::Continue(())
    });
    n
}

/// `(SELECT e FROM (SELECT x AS v) AS a)`'s two selects, whatever their clauses: the shape `size` reads.
fn bind_shape(e: &SqlExpr) -> Option<(&SqlSelect, &SqlSelect)> {
    let SqlExpr::ScalarSubquery { subquery, .. } = e else {
        return None;
    };
    let SqlQuery::Select(use_) = subquery.as_ref() else {
        return None;
    };
    let SqlSource::Subselect { inner, .. } = &use_.from else {
        return None;
    };
    let SqlQuery::Select(bind) = inner.as_ref() else {
        return None;
    };
    Some((use_, bind))
}

/// Whether the node itself (its children aside) may be moved: anything but a raise, a fresh value, an aggregate or a
/// window, or a subquery but a bind (Java's `movable`'s switch).
fn own_movable(e: &SqlExpr) -> bool {
    match e {
        SqlExpr::Call { r#fn, .. } => !SqlFn::RAISING.contains(r#fn),
        SqlExpr::Cast { target, .. } => *target != SqlType::Scalar(Scalar::Json),
        SqlExpr::CheckedOne { .. }
        | SqlExpr::CheckedDefects { .. }
        | SqlExpr::CheckedChildValue { .. }
        | SqlExpr::WindowCall { .. }
        | SqlExpr::Exists { .. }
        | SqlExpr::InSubquery { .. }
        | SqlExpr::Quantified { .. }
        | SqlExpr::Star { .. }
        | SqlExpr::StarExcept { .. }
        | SqlExpr::Reducer(_) => false,
        SqlExpr::ScalarSubquery { .. } => is_bind(e),
        _ => true,
    }
}

/// Java's `movable`, over a tree.
fn movable(e: &SqlExpr) -> bool {
    own_movable(e) && crate::typing::all_children(e, movable)
}

/// A one-row bind (`(SELECT e FROM (SELECT x AS v) AS a)`) of movable expressions (Java's `isBind`).
fn is_bind(e: &SqlExpr) -> bool {
    let SqlExpr::ScalarSubquery { subquery, .. } = e else {
        return false;
    };
    let SqlQuery::Select(use_) = subquery.as_ref() else {
        return false;
    };
    if !plain(use_) || use_.projections.len() != 1 {
        return false;
    }
    let SqlSource::Subselect { inner, .. } = &use_.from else {
        return false;
    };
    let SqlQuery::Select(bind) = inner.as_ref() else {
        return false;
    };
    if !plain(bind) || !matches!(bind.from, SqlSource::Dual) {
        return false;
    }
    for p in &bind.projections {
        if !movable(&p.expr) || grouped(&p.expr) || has_names(&p.expr) {
            return false;
        }
    }
    let spelled = &use_.projections[0].expr;
    movable(spelled) && !grouped(spelled) && !has_names(spelled)
}

fn plain(s: &SqlSelect) -> bool {
    !s.distinct
        && s.r#where.is_none()
        && s.group_by.is_empty()
        && s.having.is_none()
        && s.qualify.is_none()
        && s.order_by.is_empty()
        && s.limit.is_none()
        && s.offset.is_none()
}

// ==================================================================
// The pooled tree: one node per distinct subtree
// ==================================================================

/// One distinct subtree: its children's nodes, and what the pass asks of it.
#[derive(Debug)]
struct Node {
    /// its own fields ([`shallow_into`]'s text): with `kids`, its identity
    own: Box<str>,
    /// the next node of this node's hash in [`Dag::heads`], if any
    next: Option<usize>,
    kids: Vec<usize>,
    size: u64,
    movable: bool,
    /// the unqualified column name the node itself reads
    name: Option<String>,
    /// a lambda's parameters
    params: Vec<String>,
}

/// An expression's hash-consed DAG (Java's tree after `canonical`, where equal subtrees are one object).
#[derive(Debug, Default)]
struct Dag {
    /// By the hash of a node's own fields and its children's nodes: the last node made of that hash; the others of
    /// it follow by `Node::next`. A node is found by `==` of both ([`Dag::held`]): the hash only narrows. (A map
    /// keyed by the text and the children themselves made both for every node MET -- a text grown by doubling and a
    /// list -- where a node met again needs neither: MEASURED, by allocation site on the bench's large BigQuery
    /// statements, as the largest part of the pass's 78,883 bytes a call.)
    heads: HashMap<u64, usize>,
    nodes: Vec<Node>,
    /// the children's nodes of the nodes being interned, innermost last: a node's are the tail from its base
    kids: Vec<usize>,
    /// The nodes of the arms of each list of arms several CASEs hold (`lite_sql::Whens::Shared`: a literal pick's
    /// nest), by the list's address, in `children`'s order (an arm's condition, then its branch): a node is its
    /// subtree's alone, so the list met under another CASE has these nodes again and is not read again -- a nest
    /// of picks is interned in the time of its distinct lists, where it has an arm a holder to read. (By the list's
    /// identity: the map holds each list, as Java's `IdentityHashMap` its keys, so a list a child made for the
    /// call holds cannot lend its address to another while this lives.)
    lists: IdMap<SharedArms, Vec<usize>>,
    /// The nodes of the arguments of each list of arguments several calls hold (`lite_sql::Args::Shared`: a nest of
    /// DATETIME_CANON_TEXT, whose composition holds its operand three times), by the list's address, as `lists` for
    /// arms: the nest is interned in the time of its distinct lists, where it has three holders a level to read --
    /// 3^levels nodes, each its own text made and hashed (MEASURED at SQLite, where this pass binds the nest: Rust
    /// 12.1 s at 12 levels and 28.3 s at 13 against main's Java 5.1 s and 16.2 s, a sample of it this text and its
    /// hash).
    args: IdMap<SharedArgs, Vec<usize>>,
}

/// A list of arguments several calls hold, as [`lite_sql::Args::Shared`] holds it.
type SharedArgs = std::sync::Arc<Vec<SqlExpr>>;

/// A list of arms several CASEs hold, as [`lite_sql::Whens::Shared`] holds it.
type SharedArms = std::sync::Arc<Vec<lite_sql::When>>;

impl Dag {
    /// The node of `own` and `kids`, if it is made.
    fn held(&self, hash: u64, own: &str, kids: &[usize]) -> Option<usize> {
        let mut at = self.heads.get(&hash).copied();
        while let Some(id) = at {
            let node = &self.nodes[id];
            if &*node.own == own && node.kids == kids {
                return Some(id);
            }
            at = node.next;
        }
        None
    }

    /// The node of `e`'s subtree, made on its first meeting.
    fn intern(&mut self, e: &SqlExpr) -> Result<usize, Refusal> {
        let base = self.kids.len();
        if let SqlExpr::Case {
            whens: lite_sql::Whens::Shared(list),
            otherwise,
            ..
        } = e
        {
            // `children`'s order: each arm's condition and branch, then the ELSE
            match self.lists.get(list) {
                Some(arms) => self.kids.extend_from_slice(arms),
                None => {
                    for w in list.iter() {
                        let id = self.intern(&w.condition)?;
                        self.kids.push(id);
                        let id = self.intern(&w.then)?;
                        self.kids.push(id);
                    }
                    self.lists.insert(SharedArms::clone(list), self.kids[base..].to_vec());
                }
            }
            if let Some(o) = otherwise {
                let id = self.intern(o)?;
                self.kids.push(id);
            }
        } else if let SqlExpr::Call {
            args: lite_sql::Args::Shared(list),
            ..
        } = e
        {
            // `children`'s order: the arguments
            match self.args.get(list) {
                Some(nodes) => self.kids.extend_from_slice(nodes),
                None => {
                    for a in list.iter() {
                        let id = self.intern(a)?;
                        self.kids.push(id);
                    }
                    self.args.insert(SharedArgs::clone(list), self.kids[base..].to_vec());
                }
            }
        } else {
            let mut refused = None;
            let _ = crate::typing::each_child(e, |k| match self.intern(k) {
                Ok(id) => {
                    self.kids.push(id);
                    std::ops::ControlFlow::Continue(())
                }
                Err(r) => {
                    refused = Some(r);
                    std::ops::ControlFlow::Break(())
                }
            });
            if let Some(r) = refused {
                return Err(r);
            }
        }
        let mut own = OWN.take();
        own.clear();
        lite_sql::TypeMemo::keyed(|| shallow_into(e, &mut own));
        let hash = hash_of(&own, &self.kids[base..]);
        let id = match self.held(hash, &own, &self.kids[base..]) {
            Some(id) => id,
            None => {
                let kids = self.kids[base..].to_vec();
                let mut size = own_size(e);
                let mut movable = own_movable(e);
                let name = match e {
                    SqlExpr::Column(c) if c.table.is_none() => Some(c.name.clone()),
                    _ => None,
                };
                for k in &kids {
                    let kid = &self.nodes[*k];
                    size = (u64::MAX / 4).min(size + kid.size);
                    movable &= kid.movable;
                }
                let params = match e {
                    SqlExpr::Lambda(l) => l.params.clone(),
                    _ => Vec::new(),
                };
                let id = self.nodes.len();
                let next = self.heads.insert(hash, id);
                self.nodes.push(Node {
                    own: own.as_str().into(),
                    next,
                    kids,
                    size,
                    movable,
                    name,
                    params,
                });
                id
            }
        };
        self.kids.truncate(base);
        own_kept(own);
        Ok(id)
    }

    /// Whether the node's subtree reads an unqualified column of one of `names` (Java's `names` of the node, met
    /// with a lambda's parameters): asked of a candidate alone, as Java asks it -- a set of every node's names, made
    /// as the node is, is a copy of its children's at each level of a nest.
    fn names_any(&self, id: usize, names: &HashSet<String>) -> bool {
        if names.is_empty() {
            return false;
        }
        let mut seen = vec![false; self.nodes.len()];
        let mut todo = vec![id];
        while let Some(at) = todo.pop() {
            if std::mem::replace(&mut seen[at], true) {
                continue;
            }
            let node = &self.nodes[at];
            if node.name.as_ref().is_some_and(|n| names.contains(n)) {
                return true;
            }
            todo.extend(&node.kids);
        }
        false
    }

    /// The first subtree of `e` (the expression interned) whose node is `target`, copied: the one node bound, where
    /// a copy kept at every node large enough is a copy of each level of a nest.
    fn subtree(&self, e: &SqlExpr, target: usize) -> Result<SqlExpr, Refusal> {
        /// `read`: the shared lists read whole with the target in none of their arms -- met again, their arms'
        /// nodes are the ones `intern` kept, and the target is not there.
        fn find(
            dag: &Dag,
            e: &SqlExpr,
            target: usize,
            found: &mut Option<SqlExpr>,
            read: &mut IdSet<SharedArms>,
            read_args: &mut IdSet<SharedArgs>,
        ) -> Option<usize> {
            let mut kids = Vec::new();
            if let SqlExpr::Case {
                whens: lite_sql::Whens::Shared(list),
                otherwise,
                ..
            } = e
            {
                match dag.lists.get(list) {
                    Some(arms) if read.contains(list) => kids.extend_from_slice(arms),
                    _ => {
                        for w in list.iter() {
                            for k in [&w.condition, &w.then] {
                                kids.push(find(dag, k, target, found, read, read_args)?);
                                if found.is_some() {
                                    return None;
                                }
                            }
                        }
                        read.insert(SharedArms::clone(list));
                    }
                }
                if let Some(o) = otherwise {
                    kids.push(find(dag, o, target, found, read, read_args)?);
                    if found.is_some() {
                        return None;
                    }
                }
            } else if let SqlExpr::Call {
                args: lite_sql::Args::Shared(list),
                ..
            } = e
            {
                match dag.args.get(list) {
                    Some(nodes) if read_args.contains(list) => kids.extend_from_slice(nodes),
                    _ => {
                        for a in list.iter() {
                            kids.push(find(dag, a, target, found, read, read_args)?);
                            if found.is_some() {
                                return None;
                            }
                        }
                        read_args.insert(SharedArgs::clone(list));
                    }
                }
            } else {
                for k in children(e) {
                    kids.push(find(dag, &k, target, found, read, read_args)?);
                    if found.is_some() {
                        return None;
                    }
                }
            }
            let mut own = OWN.take();
            own.clear();
            lite_sql::TypeMemo::keyed(|| shallow_into(e, &mut own));
            let held = dag.held(hash_of(&own, &kids), &own, &kids);
            own_kept(own);
            let id = held?;
            if id == target {
                *found = Some(e.clone());
                return None;
            }
            Some(id)
        }
        let mut found = None;
        find(self, e, target, &mut found, &mut IdSet::new(), &mut IdSet::new());
        found.ok_or_else(|| Refusal::illegal_state("a bound node is no subtree of its expression"))
    }

    /// Java's `visit`: each node's uses counted, its children walked at its first; every lambda's parameters
    /// collected. `order` is the first meetings, in pre-order.
    fn visit(&self, id: usize, uses: &mut [usize], order: &mut Vec<usize>, params: &mut HashSet<String>) {
        uses[id] += 1;
        if uses[id] > 1 {
            return;
        }
        order.push(id);
        let node = &self.nodes[id];
        params.extend(node.params.iter().cloned());
        for k in &node.kids {
            self.visit(*k, uses, order, params);
        }
    }
}

/// A node's own fields, its children aside, written onto `out`: with its children's nodes, its identity in the DAG
/// (two nodes are equal exactly when these and their children are).
fn shallow_into(e: &SqlExpr, out: &mut String) {
    use SqlExpr as E;
    use std::fmt::Write;
    // (a write into a `String` does not fail)
    macro_rules! put {
        ($($t:tt)*) => {{ let _ = write!(out, $($t)*); }};
    }
    match e {
        E::StoredRead { stored, r#type, .. } => put!("StoredRead {stored:?} {type:?}"),
        E::ReduceCollection {
            reducer,
            extras,
            r#type,
            ..
        } => {
            put!("ReduceCollection {reducer:?} {} {type:?}", extras.len())
        }
        E::Membership { rows, r#type, .. } => put!("Membership {} {type:?}", rows.is_some()),
        E::Group { r#type, .. } => put!("Group {type:?}"),
        E::ArrayLit { elements, r#type } => put!("ArrayLit {} {type:?}", elements.len()),
        E::OrderedListAgg { r#type, .. } => put!("OrderedListAgg {type:?}"),
        E::StructLit { fields, r#type } => {
            let own: Vec<(&String, &Option<SqlType>)> = fields.iter().map(|f| (&f.name, &f.declared)).collect();
            put!("StructLit {own:?} {type:?}")
        }
        E::StructGet { field, r#type, .. } => put!("StructGet {field:?} {type:?}"),
        E::Call { r#fn, args, r#type } => put!("Call {fn:?} {} {type:?}", args.len()),
        E::Case {
            whens,
            otherwise,
            reason,
            r#type,
        } => put!("Case {} {} {reason:?} {type:?}", whens.len(), otherwise.is_some()),
        E::InSubquery { subquery, r#type, .. } => put!("InSubquery {subquery:?} {type:?}"),
        E::CheckedDefects { hoists, r#type, .. } => {
            let own: Vec<(&Vec<String>, bool)> = hoists.iter().map(|h| (&h.path, h.to_many)).collect();
            put!("CheckedDefects {own:?} {type:?}")
        }
        E::CheckedChildValue { to_many, r#type, .. } => put!("CheckedChildValue {to_many} {type:?}"),
        E::Quantified {
            comparison,
            quantifier,
            subquery,
            r#type,
            ..
        } => {
            put!("Quantified {comparison:?} {quantifier:?} {subquery:?} {type:?}")
        }
        E::CheckedOne {
            scalar_carrier,
            at_least_only,
            stated_size,
            r#type,
            ..
        } => {
            put!("CheckedOne {scalar_carrier} {at_least_only} {stated_size:?} {type:?}")
        }
        E::RaiseText { kind, operands, among } => put!("RaiseText {kind:?} {} {among:?}", operands.len()),
        // a tagged value's or list's kinds and slots (the seam's form of 2026-11-30); its values are its children
        E::Tagged { candidates, r#type, .. } => {
            let own: Vec<(&String, &SqlType)> = candidates.iter().map(|c| (&c.kind, &c.slot)).collect();
            put!("Tagged {own:?} {type:?}")
        }
        E::TaggedList {
            channels,
            rows,
            order,
            r#type,
            ..
        } => {
            let own: Vec<(&String, &SqlType)> = channels.iter().map(|c| (&c.kind, &c.slot)).collect();
            put!("TaggedList {own:?} {} {order:?} {type:?}", rows.is_some())
        }
        E::CompactList { r#type, .. } => put!("CompactList {type:?}"),
        E::WindowCall {
            r#fn,
            partition_by,
            order_by,
            frame,
            r#type,
        } => {
            let f = match r#fn.as_ref() {
                lite_sql::SqlAgg::Reducer(_) => "Reducer".to_owned(),
                other => format!("{other:?}"),
            };
            let keys: Vec<(bool, &Option<lite_sql::NullOrder>, &Option<String>)> = order_by
                .iter()
                .map(|k| (k.ascending, &k.null_order, &k.output_name))
                .collect();
            put!("WindowCall {f} {} {keys:?} {frame:?} {type:?}", partition_by.len())
        }
        E::Lambda(l) => put!("Lambda {:?} {:?}", l.params, l.r#type),
        E::Cast {
            target, reason, r#type, ..
        } => put!("Cast {target:?} {reason:?} {type:?}"),
        E::FoldCall {
            acc_is_list,
            homogeneous,
            r#type,
            ..
        } => {
            put!("FoldCall {acc_is_list} {homogeneous} {type:?}")
        }
        E::JsonObject { kv, r#type } => put!("JsonObject {} {type:?}", kv.len()),
        E::JsonArray { elements, r#type } => put!("JsonArray {} {type:?}", elements.len()),
        E::JsonArrayAgg { order_keys, r#type, .. } => {
            let keys: Vec<(bool, &Option<lite_sql::NullOrder>, &Option<String>)> = order_keys
                .iter()
                .map(|k| (k.ascending, &k.null_order, &k.output_name))
                .collect();
            put!("JsonArrayAgg {keys:?} {type:?}")
        }
        E::Reducer(r) => {
            let keys: Vec<(bool, &Option<lite_sql::NullOrder>, &Option<String>)> = r
                .order_by
                .iter()
                .map(|k| (k.ascending, &k.null_order, &k.output_name))
                .collect();
            put!(
                "Reducer {:?} {} {} {keys:?} {:?}",
                r.r#fn,
                r.args.len(),
                r.distinct,
                r.r#type
            )
        }
        // a leaf, or a node whose only children are queries: the whole node
        E::Column(_)
        | E::RowOrder { .. }
        | E::StarExcept { .. }
        | E::Star { .. }
        | E::StringLit { .. }
        | E::IntLit { .. }
        | E::FloatLit { .. }
        | E::DecimalLit { .. }
        | E::BoolLit { .. }
        | E::NullLit { .. }
        | E::DateLit { .. }
        | E::KeyCell { .. }
        | E::PlanParam { .. }
        | E::FormatLit { .. }
        | E::DatePartLit { .. }
        | E::JsonKindLit { .. }
        | E::TypeNameLit { .. }
        | E::TimestampLit { .. }
        | E::TimeLit { .. }
        | E::Exists { .. }
        | E::ScalarSubquery { .. } => put!("{e:?}"),
    }
}

thread_local! {
    /// The text [`shallow_into`] writes a node's own fields onto, kept from node to node (a node met again is found
    /// by it and keeps none of it).
    static OWN: std::cell::Cell<String> = const { std::cell::Cell::new(String::new()) };
}

/// The most of [`OWN`]'s text a thread keeps between nodes.
const OWN_KEPT: usize = 1 << 16;

/// [`OWN`]'s text handed back for the next node (a text grown past [`OWN_KEPT`] is not kept).
fn own_kept(own: String) {
    if own.capacity() <= OWN_KEPT {
        OWN.set(own);
    }
}

/// The hash a node of these fields and children is found by ([`Dag::heads`]).
fn hash_of(own: &str, kids: &[usize]) -> u64 {
    use std::hash::{Hash, Hasher};
    let mut h = std::collections::hash_map::DefaultHasher::new();
    own.hash(&mut h);
    kids.hash(&mut h);
    h.finish()
}

#[cfg(test)]
mod tests;
