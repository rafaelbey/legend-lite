// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `StatementForms` (main's `e1ec68ff6f`; stage R, T4): THE FORMS A STATEMENT HOLDS -- its functions, its
//! aggregates, the kinds of its expressions, its casts, each from the type it reads to the type it makes, the units
//! its functions of dates count by, and its shapes: what it reads from and what it does with rows (a join, a union,
//! distinct rows, a group, a sort, a limit, each function over a window and how the window is framed, an aggregate
//! that says its order).
//!
//! Java gathers them with a `SqlRewriter` whose hooks hand every node back; so does this, over the rewriter's own
//! walk ([`crate::rewriter::rewrite_mut`]), so what a hook is handed is what a pass's hook is. Each form is held as
//! Java NAMES it -- a function and an aggregate by its constant's `name()`, a kind by its record's simple name, a
//! cast, a unit and a shape by the words Java makes of it -- which is what [`StatementForms::beyond`] answers in and
//! what a dialect's named forms are written in (`snowflake/lone.rs`). Java's sets are an `EnumSet` (read in the
//! constants' order) and `LinkedHashSet`s (read in the order met): kept so.
//!
//! One list of arms or of arguments that several nodes hold ([`lite_sql::Whens::Shared`], [`lite_sql::Args::Shared`])
//! is walked as the rewriter walks it; the forms are sets, so a list read once or at each holder answers the same.

use crate::java;
use crate::refusal::Refusal;
use crate::rewriter::{SqlRewriter, rewrite_mut};
use lite_sql::{AggFn, Bound, Frame, Reducer, SqlAgg, SqlExpr, SqlFn, SqlQuery, SqlSource, SqlType, TypeFact};

/// A set read in the order its members were first met (Java's `LinkedHashSet<String>`).
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct Met {
    order: Vec<String>,
    held: std::collections::HashSet<String>,
}

impl Met {
    fn add(&mut self, form: &str) {
        if !self.held.contains(form) {
            self.held.insert(form.to_owned());
            self.order.push(form.to_owned());
        }
    }

    /// The members, in the order met.
    pub fn iter(&self) -> impl Iterator<Item = &str> {
        self.order.iter().map(String::as_str)
    }

    pub fn contains(&self, form: &str) -> bool {
        self.held.contains(form)
    }
}

/// The forms a statement holds (Java's record `StatementForms`).
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct StatementForms {
    /// Java's `functions`, an `EnumSet`: in the constants' order
    pub functions: Vec<SqlFn>,
    /// Java's `aggregates`, an `EnumSet`: in the constants' order
    pub aggregates: Vec<AggFn>,
    /// Java's `kinds`, each class by its simple name, in the order met
    pub kinds: Met,
    pub casts: Met,
    pub units: Met,
    pub shapes: Met,
}

/// The forms a dialect NAMES (Java's `new StatementForms(...)` of constants, such as `SnowflakeLoneStatements.FORMS`):
/// each by Java's name for it.
#[derive(Debug, Clone, Copy)]
pub struct NamedForms {
    pub functions: &'static [&'static str],
    pub aggregates: &'static [&'static str],
    pub kinds: &'static [&'static str],
    pub casts: &'static [&'static str],
    pub units: &'static [&'static str],
    pub shapes: &'static [&'static str],
}

impl StatementForms {
    /// Java's `StatementForms.of(body)`: what `body` holds. The walk hands every node back, so `body` is as it was.
    pub fn of(body: &mut SqlQuery) -> Result<StatementForms, Refusal> {
        let mut gathering = Gathering::default();
        rewrite_mut(&mut gathering, body)?;
        let mut forms = gathering.forms;
        forms.functions.sort_by_key(|f| *f as usize);
        forms.functions.dedup();
        forms.aggregates.sort_by_key(|a| *a as usize);
        forms.aggregates.dedup();
        Ok(forms)
    }

    /// Java's `beyond(named)`: those of this statement's forms that `named` does not hold, each in words.
    pub fn beyond(&self, named: &NamedForms) -> Vec<String> {
        let mut out = Vec::new();
        for f in &self.functions {
            if !named.functions.contains(&f.as_str()) {
                out.push(f.as_str().to_owned());
            }
        }
        for a in &self.aggregates {
            if !named.aggregates.contains(&a.as_str()) {
                out.push(format!("the aggregate {a}"));
            }
        }
        for k in self.kinds.iter() {
            if !named.kinds.contains(&k) {
                out.push(format!("a {k}"));
            }
        }
        for c in self.casts.iter() {
            if !named.casts.contains(&c) {
                out.push(format!("a cast of {c}"));
            }
        }
        for u in self.units.iter() {
            if !named.units.contains(&u) {
                out.push(u.to_owned());
            }
        }
        for shape in self.shapes.iter() {
            if !named.shapes.contains(&shape) {
                out.push(shape.to_owned());
            }
        }
        out
    }
}

/// Java's `StatementForms.countsAGiven`: whether `fn(args)` counts a list its reader gives, which is no list the text
/// makes. (Java reads the first argument of any `LIST_LENGTH`; one of none is no call a lowering makes.)
pub fn counts_a_given(r#fn: SqlFn, args: &[SqlExpr]) -> bool {
    r#fn == SqlFn::ListLength && matches!(args.first(), Some(SqlExpr::PlanParam { .. }))
}

/// The simple name of the Java record a source is (`getClass().getSimpleName()`).
pub fn source_simple_name(s: &SqlSource) -> &'static str {
    match s {
        SqlSource::Table { .. } => "Table",
        SqlSource::Subselect { .. } => "Subselect",
        SqlSource::Cte { .. } => "Cte",
        SqlSource::Join { .. } => "Join",
        SqlSource::Pivot { .. } => "Pivot",
        SqlSource::Values { .. } => "Values",
        SqlSource::ListElements(_) => "ListElements",
        SqlSource::Dual => "Dual",
        SqlSource::SourceUrl(_) => "SourceUrl",
        SqlSource::RawSql { .. } => "RawSql",
        SqlSource::GridReport { .. } => "GridReport",
        SqlSource::Catalog { .. } => "Catalog",
    }
}

/// Java's `StatementForms.named(SqlType)`: a scalar by its constant's name, any other by its record's simple name.
pub fn named_type(r#type: &SqlType) -> &'static str {
    match r#type {
        SqlType::Scalar(scalar) => scalar.as_str(),
        SqlType::Decimal { .. } => "Decimal",
        SqlType::Array { .. } => "Array",
        SqlType::Map { .. } => "Map",
        SqlType::Struct { .. } => "Struct",
        SqlType::Tagged { .. } => "Tagged",
    }
}

/// Java's `named(TypeFact)`: a typed fact by its type, any other by its record's simple name.
fn named_fact(fact: &TypeFact) -> &'static str {
    match fact {
        TypeFact::Typed { r#type, .. } => named_type(r#type),
        TypeFact::Bottom => "Bottom",
        TypeFact::Raises => "Raises",
        TypeFact::Unknown => "Unknown",
    }
}

/// Java's `read(value)`: what a cast reads -- its value's type, and the function where only that is known.
fn read(value: &SqlExpr) -> String {
    match value {
        SqlExpr::Call { r#fn, r#type, .. } if matches!(r#type, TypeFact::Unknown) => format!("a {fn}"),
        _ => named_fact(value.r#type()).to_owned(),
    }
}

/// Java's `counted(bound)`: what an offset of a window's bound counts.
fn counted(bound: &Bound) -> String {
    match bound {
        Bound::UnboundedPreceding | Bound::UnboundedFollowing | Bound::CurrentRow => String::new(),
        Bound::Preceding { .. } | Bound::Following { .. } => " of a number".to_owned(),
        Bound::IntervalPreceding { unit, .. } | Bound::IntervalFollowing { unit, .. } => format!(" of {unit}"),
        Bound::ComputedPreceding { .. } | Bound::ComputedFollowing { .. } => " of a computed number".to_owned(),
    }
}

/// Java's `framed(frame)`: how a window's rows are bounded -- by rows or by a range, and what an offset of it counts.
fn framed(frame: &Frame) -> String {
    let by = counted(&frame.from);
    let until = counted(&frame.to);
    let counts = if by.is_empty() || by == until {
        until
    } else if until.is_empty() {
        by
    } else {
        format!("{by} and{until}")
    };
    format!("a window framed by {}{counts}", frame.kind)
}

/// The walk's hooks (Java's anonymous `SqlRewriter` in `of`): each hands its node back.
#[derive(Default)]
struct Gathering {
    forms: StatementForms,
}

impl Gathering {
    /// Java's `ordered(r)`.
    fn ordered(&mut self, r: &Reducer) {
        if !r.order_by.is_empty() {
            self.forms.shapes.add(&format!("an ordered {}", r.r#fn));
        }
    }
}

impl SqlRewriter for Gathering {
    fn name(&self) -> &'static str {
        "StatementForms"
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, Refusal> {
        let shape = match &*s {
            SqlSource::Values { rows, payload, .. }
                if payload.is_none()
                    && rows
                        .iter()
                        .flatten()
                        .all(|cell| matches!(cell, SqlExpr::StringLit { .. } | SqlExpr::IntLit { .. })) =>
            {
                "a table of written texts and whole numbers".to_owned()
            }
            SqlSource::Join { kind, .. } => format!("a Join {kind}"),
            other => format!("a {}", source_simple_name(other)),
        };
        self.forms.shapes.add(&shape);
        Ok(false)
    }

    fn select(&mut self, q: &mut SqlQuery) -> Result<bool, Refusal> {
        let SqlQuery::Select(s) = &*q else {
            return Ok(false);
        };
        if s.distinct {
            self.forms.shapes.add("distinct rows");
        }
        if !s.group_by.is_empty() {
            self.forms.shapes.add("a group");
        }
        if s.having.is_some() {
            self.forms.shapes.add("a filter of groups");
        }
        if s.qualify.is_some() {
            self.forms.shapes.add("a filter of a window");
        }
        if !s.order_by.is_empty() {
            self.forms.shapes.add("a sort");
        }
        if s.limit.is_some() {
            self.forms.shapes.add("a limit");
        }
        if s.offset.is_some() {
            self.forms.shapes.add("an offset");
        }
        Ok(false)
    }

    fn union(&mut self, q: &mut SqlQuery) -> Result<bool, Refusal> {
        if let SqlQuery::Union(u) = &*q {
            self.forms.shapes.add(if u.all { "a union of all rows" } else { "a union" });
        }
        Ok(false)
    }

    fn with(&mut self, q: &mut SqlQuery) -> Result<bool, Refusal> {
        if let SqlQuery::With(w) = &*q {
            self.forms.shapes.add(if w.recursive { "a recursive WITH" } else { "a WITH" });
        }
        Ok(false)
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        let e = &*e;
        self.forms.kinds.add(java::simple_name(e));
        match e {
            SqlExpr::Call { r#fn, args, .. } if counts_a_given(*r#fn, args) => {
                self.forms.shapes.add("a given list counted");
            }
            // (Java's next arm, `LIST_HOLDS_OTHER` -> "a given list held to written texts": a function of main's
            // e1ec68ff6f that this reader refuses by name until it knows it -- stage R, T11 adds the arm with the name)
            SqlExpr::Call { r#fn, args, .. } => {
                self.forms.functions.push(*r#fn);
                for argument in args.iter() {
                    if let SqlExpr::DatePartLit { part, .. } = argument {
                        self.forms.units.add(&format!("{fn} by {part}"));
                    }
                }
            }
            SqlExpr::Reducer(r) => {
                self.forms.aggregates.push(r.r#fn);
                self.ordered(r);
            }
            // a function over a window is a form of its own: a database can write the two in other ways
            SqlExpr::WindowCall { r#fn, frame, .. } => {
                let over = match &**r#fn {
                    SqlAgg::Reducer(r) => {
                        self.ordered(r);
                        r.r#fn
                    }
                    SqlAgg::RankingFn { r#fn, .. } | SqlAgg::ValueFn { r#fn, .. } => *r#fn,
                };
                self.forms.shapes.add(&format!("{over} over a window"));
                if let Some(frame) = frame {
                    self.forms.shapes.add(&framed(frame));
                }
            }
            SqlExpr::Cast { value, target, .. } => {
                self.forms.casts.add(&format!("{} to {}", read(value), named_type(target)));
            }
            _ => {}
        }
        Ok(false)
    }
}
