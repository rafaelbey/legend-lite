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
    /// the selects already rewritten, by content, bucketed by a cheap fingerprint: each with its rewrite, `None`
    /// where it is the select itself (kept once, not twice)
    rewritten: HashMap<u64, Met>,
    /// the buckets grown to [`CROWDED`] selects, bucketed again by their whole content ([`content`]): the levels of a
    /// nest of selects have one fingerprint, and a lookup among them compares each pair of levels to the depth of the
    /// shallower -- cubic in the nest's depth
    crowded: HashMap<u64, HashMap<u64, Met>>,
    /// whether the statement under way holds one select only (`rewrite_root` counts them): its hook is called once, so
    /// no equal select is met again and none is remembered
    lone: bool,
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

/// The selects met under one key, each with its rewrite (none where it was left as it was).
type Met = Vec<(SqlSelect, Option<SqlQuery>)>;

/// The selects of one fingerprint from which they are told apart by their content's hash before they are compared.
const CROWDED: usize = 8;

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
            let key = fingerprint(&s);
            let whole = self.crowded.contains_key(&key).then(|| content(&s));
            let bucket = match whole {
                Some(whole) => self.crowded.get(&key).and_then(|by| by.get(&whole)),
                None => self.rewritten.get(&key),
            };
            if let Some(bucket) = bucket
                && let Some((_, known)) = bucket.iter().find(|(k, _)| *k == *s)
            {
                // a node Java's `==` tells apart from its input, also where the first was left as it was
                return Ok(Rw::New(match known {
                    Some(known) => known.clone(),
                    None => build::query(s),
                }));
            }
            let rewritten = self.select_once(&s)?.map(build::query);
            // (`select_once` rewrites no select: the buckets are as they were looked up)
            let entry = ((*s).clone(), rewritten.clone());
            let out = match rewritten {
                Some(rewritten) => Rw::New(rewritten),
                None => Rw::Same(build::query(s)),
            };
            match whole {
                Some(whole) => self
                    .crowded
                    .entry(key)
                    .or_default()
                    .entry(whole)
                    .or_default()
                    .push(entry),
                None => {
                    let bucket = self.rewritten.entry(key).or_default();
                    bucket.push(entry);
                    if bucket.len() >= CROWDED {
                        let by = self.crowded.entry(key).or_default();
                        for entry in self.rewritten.remove(&key).unwrap_or_default() {
                            by.entry(content(&entry.0)).or_default().push(entry);
                        }
                    }
                }
            }
            Ok(out)
        })
    }
}

/// A cheap fingerprint of a select's own shape, equal for equal selects: the bucket its content is looked up in.
fn fingerprint(s: &SqlSelect) -> u64 {
    use std::hash::{Hash, Hasher};
    let mut h = std::collections::hash_map::DefaultHasher::new();
    s.projections.len().hash(&mut h);
    for p in &s.projections {
        p.alias.hash(&mut h);
        p.out.as_ref().map(|o| &o.name).hash(&mut h);
    }
    s.distinct.hash(&mut h);
    s.limit.hash(&mut h);
    s.offset.hash(&mut h);
    s.group_by.len().hash(&mut h);
    s.order_by.len().hash(&mut h);
    s.r#where.is_some().hash(&mut h);
    for o in &s.outputs {
        o.name.hash(&mut h);
    }
    h.finish()
}

/// A fingerprint of a select's whole content, equal for equal selects (Java's `hashCode` of the record, which its
/// `HashMap` asks before `equals`): the derived Debug's text of a type whose derived equality reads the same fields
/// (no map, and a double is its text), hashed as it is written.
fn content(s: &SqlSelect) -> u64 {
    use std::fmt::Write;
    use std::hash::Hasher;
    struct Hashed(std::collections::hash_map::DefaultHasher);
    impl Write for Hashed {
        fn write_str(&mut self, text: &str) -> std::fmt::Result {
            self.0.write(text.as_bytes());
            Ok(())
        }
    }
    let mut h = Hashed(std::collections::hash_map::DefaultHasher::new());
    let _ = write!(h, "{s:?}");
    h.0.finish()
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
    for k in children(e) {
        n = (u64::MAX / 4).min(n + size(&k));
    }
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
    ids: HashMap<(String, Vec<usize>), usize>,
    nodes: Vec<Node>,
}

impl Dag {
    /// The node of `e`'s subtree, made on its first meeting.
    fn intern(&mut self, e: &SqlExpr) -> Result<usize, Refusal> {
        let mut kids = Vec::new();
        for k in children(e) {
            kids.push(self.intern(&k)?);
        }
        let key = (shallow(e), kids);
        if let Some(id) = self.ids.get(&key) {
            return Ok(*id);
        }
        let kids = key.1.clone();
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
        self.nodes.push(Node {
            kids,
            size,
            movable,
            name,
            params,
        });
        self.ids.insert(key, id);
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
        fn find(dag: &Dag, e: &SqlExpr, target: usize, found: &mut Option<SqlExpr>) -> Option<usize> {
            let mut kids = Vec::new();
            for k in children(e) {
                kids.push(find(dag, &k, target, found)?);
                if found.is_some() {
                    return None;
                }
            }
            let id = *dag.ids.get(&(shallow(e), kids))?;
            if id == target {
                *found = Some(e.clone());
                return None;
            }
            Some(id)
        }
        let mut found = None;
        find(self, e, target, &mut found);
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

/// A node's own fields, its children aside: with its children's nodes, its identity in the DAG (two nodes are equal
/// exactly when these and their children are).
fn shallow(e: &SqlExpr) -> String {
    use SqlExpr as E;
    match e {
        E::StoredRead { stored, r#type, .. } => format!("StoredRead {stored:?} {type:?}"),
        E::ReduceCollection {
            reducer,
            extras,
            r#type,
            ..
        } => {
            format!("ReduceCollection {reducer:?} {} {type:?}", extras.len())
        }
        E::Membership { rows, r#type, .. } => format!("Membership {} {type:?}", rows.is_some()),
        E::Group { r#type, .. } => format!("Group {type:?}"),
        E::ArrayLit { elements, r#type } => format!("ArrayLit {} {type:?}", elements.len()),
        E::OrderedListAgg { r#type, .. } => format!("OrderedListAgg {type:?}"),
        E::StructLit { fields, r#type } => {
            let own: Vec<(&String, &Option<SqlType>)> = fields.iter().map(|f| (&f.name, &f.declared)).collect();
            format!("StructLit {own:?} {type:?}")
        }
        E::StructGet { field, r#type, .. } => format!("StructGet {field:?} {type:?}"),
        E::Call { r#fn, args, r#type } => format!("Call {fn:?} {} {type:?}", args.len()),
        E::Case {
            whens,
            otherwise,
            reason,
            r#type,
        } => format!("Case {} {} {reason:?} {type:?}", whens.len(), otherwise.is_some()),
        E::InSubquery { subquery, r#type, .. } => format!("InSubquery {subquery:?} {type:?}"),
        E::CheckedDefects { hoists, r#type, .. } => {
            let own: Vec<(&Vec<String>, bool)> = hoists.iter().map(|h| (&h.path, h.to_many)).collect();
            format!("CheckedDefects {own:?} {type:?}")
        }
        E::CheckedChildValue { to_many, r#type, .. } => format!("CheckedChildValue {to_many} {type:?}"),
        E::Quantified {
            comparison,
            quantifier,
            subquery,
            r#type,
            ..
        } => {
            format!("Quantified {comparison:?} {quantifier:?} {subquery:?} {type:?}")
        }
        E::CheckedOne {
            scalar_carrier,
            at_least_only,
            stated_size,
            r#type,
            ..
        } => {
            format!("CheckedOne {scalar_carrier} {at_least_only} {stated_size:?} {type:?}")
        }
        E::RaiseText { kind, operands } => format!("RaiseText {kind:?} {}", operands.len()),
        // a tagged value's or list's kinds and slots (the seam's form of 2026-11-30); its values are its children
        E::Tagged { candidates, r#type, .. } => {
            let own: Vec<(&String, &SqlType)> = candidates.iter().map(|c| (&c.kind, &c.slot)).collect();
            format!("Tagged {own:?} {type:?}")
        }
        E::TaggedList {
            channels,
            rows,
            order,
            r#type,
            ..
        } => {
            let own: Vec<(&String, &SqlType)> = channels.iter().map(|c| (&c.kind, &c.slot)).collect();
            format!("TaggedList {own:?} {} {order:?} {type:?}", rows.is_some())
        }
        E::CompactList { r#type, .. } => format!("CompactList {type:?}"),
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
            format!("WindowCall {f} {} {keys:?} {frame:?} {type:?}", partition_by.len())
        }
        E::Lambda(l) => format!("Lambda {:?} {:?}", l.params, l.r#type),
        E::Cast {
            target, reason, r#type, ..
        } => format!("Cast {target:?} {reason:?} {type:?}"),
        E::FoldCall {
            acc_is_list,
            homogeneous,
            r#type,
            ..
        } => {
            format!("FoldCall {acc_is_list} {homogeneous} {type:?}")
        }
        E::JsonObject { kv, r#type } => format!("JsonObject {} {type:?}", kv.len()),
        E::JsonArray { elements, r#type } => format!("JsonArray {} {type:?}", elements.len()),
        E::JsonArrayAgg { order_keys, r#type, .. } => {
            let own: Vec<bool> = order_keys.iter().map(|k| k.desc).collect();
            format!("JsonArrayAgg {own:?} {type:?}")
        }
        E::Reducer(r) => {
            let keys: Vec<(bool, &Option<lite_sql::NullOrder>, &Option<String>)> = r
                .order_by
                .iter()
                .map(|k| (k.ascending, &k.null_order, &k.output_name))
                .collect();
            format!(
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
        | E::ScalarSubquery { .. } => format!("{e:?}"),
    }
}

#[cfg(test)]
mod tests;
