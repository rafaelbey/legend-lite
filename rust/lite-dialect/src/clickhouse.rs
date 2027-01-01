// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `ClickHouse` (`core/src/main/java/com/legend/sql/dialect/ClickHouse.java`), the ClickHouse 25.8 execution
//! dialect (its Memory engine): the base renderer with every identifier double-quoted, SQL's semantics as SETTINGS
//! every root statement carries (`join_use_nulls`, `union_default_mode`, `cast_keep_nullable`, the UTC zone, no merge
//! of a subquery's expressions, and the correlated subqueries' setting on exactly where each one's filter is
//! null-rejecting), every cast to a `Nullable(T)`, a list never NULL (the empty collection the empty array), an
//! integer literal an `Int64` and a Float literal an exact `Decimal`, a lateral explosion as an `ARRAY JOIN`, an outer
//! join's one-sided or residual condition re-keyed, a lateral filter as a join, and -- as its [`crate::SqlDialect`] --
//! no session, no keys snapshot, no column limit, a static pivot, and its own wire type names. Every `SqlFn` and
//! aggregate is decided by an exhaustive match: `src/clickhouse/functions.rs` (`call`, `listCall` and the list, variant
//! and temporal helpers), `src/clickhouse/aggregates.rs` (the hooks of the base, the aggregates and windows, the JSON
//! constructors, the date formats and the DDL types) and `src/clickhouse/passes.rs` (the two passes no other dialect
//! installs: `ArrayJoinColumnsNamed` and `OuterJoinResidualsAsMatches`).
//!
//! Java's two per-render counters (`nesting`, `correlatedExists`) are [`Cell`]s of the dialect object, reset exactly
//! where Java resets them; the seam makes a fresh dialect per call, as the oracles' fresh JVM dialects. Java's
//! `SqlWriter.Piece` is [`P`], the shared closure of [`crate::pieces`] (as Databricks').

use crate::ansi::{self, cast_type_name, query_outputs};
use crate::dialect::KeysSnapshot;
use crate::explosion_markers::{self, is_marker, marker_column, unnest_list};
use crate::pieces::{Ex, P, pc, text};
use crate::refusal::{Refusal, arg};
use crate::renderer::{AnsiSqlRenderer, AnsiState, Lexicon, PlanParam};
use crate::rewriter::{Rw, SqlRewriter};
use crate::select_levels::{BareLabel, Queried, SelectLayers, SelectMerge};
use crate::statement::RenderedStatement;
use crate::typing::{source_alias, unscaled};
use crate::writer::SqlWriter;
use crate::{build, carrier, passes, shared_passes};
use lite_sql::{
    AggFn, ColumnType, DateFmt, DeclaredKind, Frame, JoinKind, JsonArrayAggKey, JsonKind, Lambda, NameQuoting, Origin,
    OutputCol, Projection, Quantifier, Reducer, Scalar, SortKey, SqlAgg, SqlDdl, SqlDml, SqlExpr, SqlFn, SqlQuery,
    SqlSelect, SqlSource, SqlType, StructField, StructLitField, TypeFact, When,
};
use std::cell::{Cell, RefCell};
use std::collections::{HashMap, HashSet};
use std::rc::Rc;
use std::sync::LazyLock;

mod aggregates;
mod functions;
pub(crate) mod passes_own;

/// The settings every statement carries (Java's `SETTINGS`).
pub const SETTINGS: &str = "SETTINGS join_use_nulls = 1, union_default_mode = 'DISTINCT', cast_keep_nullable = 1, \
                            session_timezone = 'UTC', query_plan_merge_expressions = 0, \
                            query_plan_filter_push_down = 0, optimize_functions_to_subcolumns = 0, \
                            query_plan_use_new_logical_join_step = 0";

/// The correlated subqueries' setting on (Java's `CORRELATED`) and off (`UNCORRELATED`).
pub const CORRELATED: &str = ", allow_experimental_correlated_subqueries = 1";
pub const UNCORRELATED: &str = ", allow_experimental_correlated_subqueries = 0";

/// A statement that holds a recursion (`WITH RECURSIVE`) lifts ClickHouse's depth of one, 1,000 steps by default, to a
/// ceiling past any line's rows (Java's `RECURSION_DEPTH`, main's #247, merged 2026-12-16 at `5947f98e7b`: the #TS
/// library's ewmaRecursive takes a step a value). Past it, ClickHouse's own error.
pub const RECURSION_DEPTH: &str = ", max_recursive_cte_evaluation_depth = 100000000";

/// The ClickHouse dialect: one per render, as Java's `new ClickHouse()`.
#[derive(Debug, Default)]
pub struct ClickHouse {
    ansi: AnsiState,
    /// Java's `raises`: numbers each raise this dialect writes (its `error`), so no two of a statement are one
    /// expression.
    raises: Cell<u64>,
    /// Java's `nesting`: how deep the writer is in `query` (the root writes the SETTINGS clause).
    nesting: Cell<usize>,
    /// Java's `correlatedExists`: whether the root statement being written holds a correlated subquery.
    correlated_exists: Cell<bool>,
    /// Java's `recursion` (main's #247, merged 2026-12-16 at `5947f98e7b`): whether the root statement being written
    /// holds a recursion ([`RECURSION_DEPTH`]).
    recursion: Cell<bool>,
    /// Java's `lambdas` (main's b87d3e789a, merged 2026-11-30): how deep the writer is in a lambda's body, where
    /// ClickHouse evaluates every branch of a CASE for every element, so a branch's raise carries its own guard.
    lambdas: Cell<usize>,
    /// Java's `raiseGuards`: inside a lambda's body, the conditions under which each CASE branch being written is the one
    /// taken, outermost first (Java's deque reversed); a raise written there raises only where all hold (`error`).
    raise_guards: RefCell<RaiseGuards>,
    /// whether a raise's guards are being written (`error`): a raise met there carries the same guards, the one being
    /// written among them, and is refused as Java's stack's overflow
    in_raise_guards: Cell<bool>,
}

/// Java's `raiseGuards`' deque, outermost first.
#[derive(Default)]
struct RaiseGuards(Vec<RaiseGuard>);

impl std::fmt::Debug for RaiseGuards {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "RaiseGuards({})", self.0.len())
    }
}

/// One of Java's `raiseGuards`: a condition written where a raise's guard is (a piece over the dialect, owning what it
/// writes).
pub(crate) type RaiseGuard = Rc<dyn Fn(&ClickHouse, &mut SqlWriter) -> Result<(), Refusal>>;

impl ClickHouse {
    /// Java's `guardedError`: `raise` (an `ERROR` call's arguments, its message a raise text) written in a branch this
    /// dialect writes as text, taken where `taken` holds: inside a lambda the raise carries it (`error`), as a CASE of
    /// the MIR's branch's raise does.
    pub(crate) fn guarded_error(&self, w: &mut SqlWriter, raise: &[SqlExpr], taken: RaiseGuard) -> Result<(), Refusal> {
        let guarded = self.lambdas.get() > 0;
        if guarded {
            self.raise_guards.borrow_mut().0.push(taken);
        }
        let written = self.error(w, raise);
        if guarded {
            self.raise_guards.borrow_mut().0.pop();
        }
        written
    }

    /// `branch` written under `guard` (Java's push/try/finally pop around a branch) where it is one.
    fn under_guard(&self, guard: Option<RaiseGuard>, branch: &P<'_>, w: &mut SqlWriter) -> Result<(), Refusal> {
        let guarded = guard.is_some();
        if let Some(g) = guard {
            self.raise_guards.borrow_mut().0.push(g);
        }
        let written = branch(w);
        if guarded {
            self.raise_guards.borrow_mut().0.pop();
        }
        written
    }
}

/// Java's `UncorrelatableExistsAsJoins` (main's edge audit J19, `d249130094`, register S367, merged 2026-11-30): a
/// correlated EXISTS ClickHouse would answer wrong (its filter reads the outer row other than as a comparison's operand,
/// `correlated_right`) written as a join to the distinct keys (`exists_joins::rewrite`), before every other pass; every
/// other EXISTS kept. (2026-12-08, the merge of main at `2a35b99442`: S367 as amended on main, #148's L2 -- every door
/// writes the correlated EXISTS as lowered, and this decomposition, ClickHouse's alone, is kept.)
#[derive(Debug, Default)]
pub struct UncorrelatableExistsAsJoins {
    keys: usize,
}

impl SqlRewriter for UncorrelatableExistsAsJoins {
    fn name(&self) -> &'static str {
        "ClickHouse.UncorrelatableExistsAsJoins"
    }

    fn select(&mut self, s: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::select_boxed(s, |s| {
            let keys = &mut self.keys;
            let mut alias = || {
                *keys += 1;
                format!("__ej{keys}")
            };
            let which = |ex: &SqlExpr| -> Result<bool, Refusal> {
                let SqlExpr::Exists { subquery, .. } = ex else {
                    return Ok(false);
                };
                let SqlQuery::Select(q) = subquery.as_ref() else {
                    return Ok(false);
                };
                Ok(correlated(q)? && !correlated_right(q)?)
            };
            Ok(match crate::exists_joins::rewrite(&s, &mut alias, &which)? {
                Some(rewritten) => Rw::New(build::query(rewritten)),
                None => Rw::Same(build::query(s)),
            })
        })
    }
}

/// Java's `allOf`: the conjunction of `conditions`, true where there are none.
fn all_of(conditions: &[SqlExpr]) -> SqlExpr {
    let Some((first, rest)) = conditions.split_first() else {
        return build::bool_lit(true);
    };
    rest.iter()
        .fold(first.clone(), |out, c| build::call(SqlFn::And, vec![out, c.clone()]))
}

/// A raise's guard that writes `e` (Java's `x -> x.expr(guard, 0)`).
fn expr_guard(e: SqlExpr) -> RaiseGuard {
    Rc::new(move |d: &ClickHouse, w: &mut SqlWriter| {
        w.expr(d, &e, 0)?;
        Ok(())
    })
}

impl ClickHouse {
    /// Java's `new ClickHouse()`.
    pub fn new() -> ClickHouse {
        ClickHouse::default()
    }
}

/// ClickHouse's words (Java's `LEXICON`'s). ClickHouse quotes every identifier, so this list decides no spelling.
pub const RESERVED: &[&str] = &[
    "all", "and", "any", "array", "as", "asc", "asof", "between", "by", "case", "cast", "cross", "desc", "distinct",
    "else", "end", "except", "exists", "false", "final", "format", "from", "full", "global", "group", "having", "in",
    "inner", "interval", "into", "is", "join", "left", "like", "limit", "not", "null", "offset", "on", "or", "order",
    "outer", "prewhere", "qualify", "right", "sample", "select", "settings", "then", "true", "union", "using", "when",
    "where", "window", "with",
];

/// Java's `ClickHouse.LEXICON`: double quotes and [`RESERVED`].
static LEXICON: LazyLock<Lexicon> = LazyLock::new(|| Lexicon::new('"', RESERVED));

/// Java's `ClickHouse.CAPS`: typed native arrays with lambdas; FULL OUTER, the as-of join and QUALIFY native.
pub const CAPS: carrier::Caps = carrier::Caps {
    native_lists: true,
    correlated_explode: true,
    json_carrier: true,
    native_full_outer: true,
};

/// A list of no element type (Java's `EMPTY_UNTYPED`).
const EMPTY_UNTYPED: &str = "CAST([] AS Array(Nullable(Nothing)))";

/// The comparisons a null-rejecting conjunct may be (Java's `COMPARISONS`).
const COMPARISONS: &[SqlFn] = &[
    SqlFn::Equal,
    SqlFn::NotEqual,
    SqlFn::Less,
    SqlFn::LessEqual,
    SqlFn::Greater,
    SqlFn::GreaterEqual,
];

// ==================================================================
// Pieces and the type facts the arms read
// ==================================================================

/// Java's `typeOf(e)`.
fn type_of(e: &SqlExpr) -> Option<&SqlType> {
    fact_type(e.r#type())
}

fn fact_type(f: &TypeFact) -> Option<&SqlType> {
    match f {
        TypeFact::Typed { r#type, .. } => Some(r#type),
        _ => None,
    }
}

/// Java's `listElement(e)`.
fn list_element(e: &SqlExpr) -> Option<&SqlType> {
    match type_of(e) {
        Some(SqlType::Array { element }) => Some(element),
        _ => None,
    }
}

/// `typeOf(e) == SqlType.Scalar.s`.
fn is_scalar(e: &SqlExpr, s: Scalar) -> bool {
    matches!(type_of(e), Some(SqlType::Scalar(t)) if *t == s)
}

fn is_scalar_type(t: &SqlType, s: Scalar) -> bool {
    matches!(t, SqlType::Scalar(x) if *x == s)
}

/// Java's `isRaise(e)`: a call of ERROR.
fn is_raise(e: &SqlExpr) -> bool {
    matches!(e, SqlExpr::Call { r#fn: SqlFn::Error, .. })
}

/// `x` as Java's `(SqlExpr.Lambda) x` reads it.
fn lambda_arg(x: &SqlExpr) -> Result<&Lambda, Refusal> {
    match x {
        SqlExpr::Lambda(l) => Ok(l),
        other => Err(Refusal::class_cast(crate::java::simple_name(other), "Lambda")),
    }
}

/// A source's class's simple name (`src.getClass().getSimpleName()`).
fn source_class(src: &SqlSource) -> &'static str {
    match src {
        SqlSource::Table { .. } => "Table",
        SqlSource::Subselect { .. } => "Subselect",
        SqlSource::Cte { .. } => "Cte",
        SqlSource::Join { .. } => "Join",
        SqlSource::Pivot { .. } => "Pivot",
        SqlSource::Values { .. } => "Values",
        SqlSource::ListElements(_) => "ListElements",
        SqlSource::Dual => "Dual",
        SqlSource::SourceUrl { .. } => "SourceUrl",
        SqlSource::RawSql { .. } => "RawSql",
        SqlSource::GridReport { .. } => "GridReport",
        SqlSource::Catalog { .. } => "Catalog",
    }
}

/// Java's `p.outputName()`: its alias, else a column's (or a stored read's) name.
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

/// A BigDecimal's text as its precision and scale (Java's `precision()`, `scale()`).
fn precision_scale(text: &str) -> (i64, i64) {
    let (_, digits, scale) = unscaled(text);
    (digits.len() as i64, scale)
}

/// `new BigDecimal(text).stripTrailingZeros().scale()` (zero's is 0).
fn stripped_scale(text: &str) -> i64 {
    let (_, digits, scale) = unscaled(text);
    if digits == "0" {
        return 0;
    }
    let zeros = digits.len() - digits.trim_end_matches('0').len();
    scale - zeros as i64
}

/// Java's `String.matches("[0-9]+")`.
fn all_digits(s: &str) -> bool {
    !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit())
}

/// The aliases `src` defines: each side of a join, else its own (Java's `aliasesOf`; a Dual's `alias()` refuses).
fn aliases_of(src: &SqlSource, into: &mut HashSet<String>) -> Result<(), Refusal> {
    if let SqlSource::Join { left, right, .. } = src {
        aliases_of(left, into)?;
        aliases_of(right, into)
    } else {
        into.insert(source_alias(src)?.to_owned());
        Ok(())
    }
}

/// The table aliases an expression's columns read (Java's `TablesRead.of`: the rewriter's whole walk, its
/// subqueries included; an unqualified column reads none).
fn tables_read(e: &SqlExpr) -> Result<HashSet<String>, Refusal> {
    let mut tables = HashSet::new();
    shared_passes::walk(e.clone(), &mut |x| {
        if let SqlExpr::Column(c) = &x
            && let Some(t) = &c.table
        {
            tables.insert(t.clone());
        }
        Ok(Rw::Same(x))
    })?;
    Ok(tables)
}

/// `own.containsAll(TablesRead.of(e))`.
fn reads_only(e: &SqlExpr, own: &HashSet<String>) -> Result<bool, Refusal> {
    Ok(tables_read(e)?.iter().all(|t| own.contains(t)))
}

/// `e`'s conjuncts: an AND's operands, each flattened; any other expression is its own one (Java's `conjuncts`).
fn conjuncts(e: &SqlExpr) -> Vec<&SqlExpr> {
    match e {
        SqlExpr::Call {
            r#fn: SqlFn::And, args, ..
        } => args.iter().flat_map(conjuncts).collect(),
        other => vec![other],
    }
}

/// A select that only filters its source: no grouping, ordering, limit, distinct or window qualification.
fn filter_only(s: &SqlSelect) -> bool {
    s.group_by.is_empty()
        && s.having.is_none()
        && s.qualify.is_none()
        && s.order_by.is_empty()
        && s.limit.is_none()
        && s.offset.is_none()
        && !s.distinct
}

/// A column `src` defines (its first output; a join's from its left side) (Java's `anyColumnOf`).
fn any_column_of(src: &SqlSource) -> Result<SqlExpr, Refusal> {
    match src {
        SqlSource::Join { left, .. } => any_column_of(left),
        SqlSource::Values { columns, alias, .. } => {
            let first = columns.first().ok_or_else(|| Refusal {
                class: Refusal::INDEX_OUT_OF_BOUNDS,
                message: format!("Index 0 out of bounds for length {}", columns.len()),
            })?;
            Ok(build::derived(Some(alias), first))
        }
        SqlSource::Subselect { inner, alias, .. } if !query_outputs(inner).is_empty() => {
            Ok(SqlExpr::Column(build::column_of(Some(alias), &query_outputs(inner)[0])))
        }
        SqlSource::Table { alias, outputs, .. } if !outputs.is_empty() => {
            Ok(SqlExpr::Column(build::column_of(Some(alias), &outputs[0])))
        }
        other => Err(Refusal::capability(format!(
            "a join reading one side only, to a {} of undeclared columns, reached ClickHouse",
            source_class(other)
        ))),
    }
}

/// Does `s` read a column of a source it does not define (a correlated subquery)? (Java's `correlated`.)
fn correlated(s: &SqlSelect) -> Result<bool, Refusal> {
    let mut own = HashSet::new();
    aliases_of(&s.from, &mut own)?;
    let mut read = HashSet::new();
    if let Some(w) = &s.r#where {
        read.extend(tables_read(w)?);
    }
    for p in &s.projections {
        read.extend(tables_read(&p.expr)?);
    }
    Ok(!read.iter().all(|t| own.contains(t)))
}

/// Whether `e` is NULL wherever an outer column it reads is (Java's `nullRejecting`).
fn null_rejecting(e: &SqlExpr, own: &HashSet<String>) -> Result<bool, Refusal> {
    if reads_only(e, own)? || matches!(e, SqlExpr::Column(_)) {
        return Ok(true);
    }
    let SqlExpr::Call { r#fn, args, .. } = e else {
        return Ok(false);
    };
    if args.len() != 2 || !COMPARISONS.contains(r#fn) {
        return Ok(false);
    }
    for a in args {
        if !(reads_only(a, own)? || matches!(a, SqlExpr::Column(_))) {
            return Ok(false);
        }
    }
    Ok(true)
}

/// Whether a correlated subquery's answer is right here: it has a filter, and each of its conjuncts is
/// null-rejecting (Java's `correlatedRight`).
fn correlated_right(s: &SqlSelect) -> Result<bool, Refusal> {
    let mut own = HashSet::new();
    aliases_of(&s.from, &mut own)?;
    let Some(w) = &s.r#where else {
        return Ok(false);
    };
    for x in conjuncts(w) {
        if !null_rejecting(x, &own)? {
            return Ok(false);
        }
    }
    Ok(true)
}

/// EXISTS a row of `s` under its filter `w` and `cond` (none: `w` alone) (Java's `someRow`).
fn some_row(s: &SqlSelect, w: &SqlExpr, cond: Option<SqlExpr>) -> Result<SqlExpr, Refusal> {
    let filter = match cond {
        None => w.clone(),
        Some(c) => build::call(SqlFn::And, vec![w.clone(), c]),
    };
    let one = build::projection(build::int_lit(1), Some("__one".to_owned()), None)?;
    let q = build::with_projections(build::with_where(s.clone(), Some(filter))?, vec![one])?;
    Ok(build::exists(build::query(q)))
}

/// An inner column read as the lateral subquery's own output of it (Java's `InnerAsOutput`).
fn inner_as_output(
    e: &SqlExpr,
    inner: &HashSet<String>,
    output_of: &HashMap<String, String>,
    alias: &str,
) -> Result<SqlExpr, Refusal> {
    shared_passes::walk(e.clone(), &mut |x| {
        if let SqlExpr::Column(c) = &x
            && let Some(t) = &c.table
            && inner.contains(t)
        {
            let Some(out) = output_of.get(&format!("{t}.{}", c.name)) else {
                return Err(Refusal::capability(format!(
                    "a lateral filter on a column its subquery does not output reached ClickHouse, which has no \
                     LATERAL: {t}.{}",
                    c.name
                )));
            };
            return Ok(Rw::New(match &c.r#type {
                TypeFact::Typed { r#type, nullable } => {
                    build::typed_column(Some(alias), out, r#type.clone(), *nullable, Origin::Derived)
                }
                _ => build::derived(Some(alias), out),
            }));
        }
        Ok(Rw::Same(x))
    })
}

/// A date's text, refused outside ClickHouse's dates, 1900 to 2299 (Java's `inRange`; its year `^(-?\d+)-`, read by
/// `Integer.parseInt`).
fn in_range(iso: &str) -> Result<&str, Refusal> {
    let bytes = iso.as_bytes();
    let start = usize::from(bytes.first() == Some(&b'-'));
    let digits = bytes[start..].iter().take_while(|b| b.is_ascii_digit()).count();
    if digits == 0 || bytes.get(start + digits) != Some(&b'-') {
        return Err(Refusal::illegal_state(format!(
            "a date literal with no year reached ClickHouse: {iso}"
        )));
    }
    let group = &iso[..start + digits];
    let year: i32 = group.parse().map_err(|_| Refusal {
        class: Refusal::NUMBER_FORMAT,
        message: format!("For input string: \"{group}\""),
    })?;
    if !(1900..=2299).contains(&year) {
        return Err(Refusal::capability(format!(
            "the date {iso} reached ClickHouse, whose dates are 1900 to 2299 (it clamps a date past either end)"
        )));
    }
    Ok(iso)
}

/// `CAST('d' AS Decimal(p, s))` for its own precision and scale, at most 76 digits (Java's `decimal`).
fn decimal(text: &str) -> Result<String, Refusal> {
    let (precision, scale) = precision_scale(text);
    let scale = scale.max(0);
    let precision = precision.max(scale + 1);
    if precision > 76 {
        return Err(Refusal::capability(format!(
            "a decimal literal of {precision} digits reached ClickHouse, whose Decimal holds 76"
        )));
    }
    Ok(format!(
        "CAST('{}' AS Decimal({precision}, {scale}))",
        crate::java::big_decimal_plain(text)
    ))
}

/// A struct field's spelled type: a Tuple's is its Variant, anything else itself (Java's `fieldTypeName`).
fn field_type_name(t: &str) -> String {
    if t.starts_with("Tuple(") {
        format!("Variant({t})")
    } else {
        t.to_owned()
    }
}

fn not_nullable(t: &str) -> &str {
    if t.starts_with("Nullable(") && t.ends_with(')') {
        &t[9..t.len() - 1]
    } else {
        t
    }
}

/// A struct field's type: its value's, or the type its class declares (Java's `fieldType`).
fn field_type(f: &StructLitField) -> Result<&SqlType, Refusal> {
    type_of(&f.value).or(f.declared.as_ref()).ok_or_else(|| {
        Refusal::capability("a struct field of unknown type reached ClickHouse: a Tuple's fields are typed")
    })
}

/// Whether `e` is a struct-typed field of an instance (by name), held as its Variant (Java's `variantField`).
fn variant_field(e: &SqlExpr) -> bool {
    matches!(e, SqlExpr::StructGet { field, r#type: TypeFact::Typed { r#type: SqlType::Struct { .. }, .. }, .. }
        if !all_digits(field))
}

/// An unnest of the empty list of no element type, filtered or not (Java's `unnestOfUntypedEmpty`).
fn unnest_of_untyped_empty(e: &SqlExpr) -> bool {
    let SqlExpr::Call {
        r#fn: SqlFn::Unnest,
        args,
        ..
    } = e
    else {
        return false;
    };
    if args.len() != 1 {
        return false;
    }
    let mut xs = &args[0];
    loop {
        match xs {
            SqlExpr::CompactList { list, .. } => xs = list,
            SqlExpr::Call {
                r#fn: SqlFn::ListFilter,
                args,
                ..
            } => match args.first() {
                Some(first) => xs = first,
                None => return false,
            },
            _ => break,
        }
    }
    match xs {
        SqlExpr::ArrayLit { elements, .. } => elements.is_empty(),
        SqlExpr::NullLit { .. } => list_element(xs).is_none(),
        _ => false,
    }
}

/// Whether a value is a Float literal or Float-typed member beside a Decimal one (Java's `unified`'s test).
fn needs_unifying<'a>(members: impl Iterator<Item = &'a SqlExpr> + Clone) -> bool {
    let dbl = members.clone().any(|e| is_scalar(e, Scalar::Double));
    let dec = members
        .clone()
        .any(|e| matches!(type_of(e), Some(SqlType::Decimal { .. })));
    // an integer beside a Float64 is its Float64, as DuckDB's DOUBLE (main's `unified`)
    let whole = members.clone().any(|e| integral(type_of(e)));
    dbl && (dec || whole)
}

/// Java's `integral(t)`: an integer scalar type.
fn integral(t: Option<&SqlType>) -> bool {
    matches!(
        t,
        Some(SqlType::Scalar(Scalar::Bigint | Scalar::Integer | Scalar::Hugeint))
    )
}

// ==================================================================
// The dialect's own helpers (Java's private methods)
// ==================================================================

impl ClickHouse {
    /// A list argument: the empty collection (a NULL) as the empty array -- of its element's type when known (Java's
    /// `list(xs)`).
    fn list<'a>(&'a self, xs: &'a SqlExpr) -> P<'a> {
        if let SqlExpr::NullLit { .. } = xs {
            return match list_element(xs) {
                None => text(EMPTY_UNTYPED),
                Some(element) => pc(move |w| {
                    let t = self.array_type_name(&cast_type_name(self, element)?)?;
                    w.append(&format!("CAST([] AS {t})"));
                    Ok(())
                }),
            };
        }
        self.ex(xs, 0)
    }

    /// `xs` less its NULL elements (Java's `present`).
    fn present<'a>(&'a self, xs: &'a SqlExpr) -> P<'a> {
        let list = self.list(xs);
        pc(move |w| {
            w.append("arrayFilter(\"__x\" -> isNotNull(\"__x\"), ")
                .piece(&*list)?
                .append(")");
            Ok(())
        })
    }

    /// A list an ARRAY JOIN explodes: the empty one of no element type is the empty array of the exploded column's
    /// type (Java's `exploded`).
    fn exploded<'a>(&'a self, xs: &'a SqlExpr, column: &Projection) -> Result<P<'a>, Refusal> {
        let untyped_empty = match xs {
            SqlExpr::ArrayLit { elements, .. } => elements.is_empty() && list_element(xs).is_none(),
            SqlExpr::NullLit { .. } => list_element(xs).is_none(),
            _ => false,
        };
        let t = type_of(&column.expr).or(column.out.as_ref().map(|o| &o.r#type));
        if untyped_empty
            && let Some(t) = t
            && !matches!(t, SqlType::Array { .. })
        {
            let empty = format!("CAST([] AS {})", self.array_type_name(&cast_type_name(self, t)?)?);
            return Ok(text(empty));
        }
        Ok(self.list(xs))
    }

    /// Members written to share a type: where a Float64 meets a Decimal or an integer, each Decimal or integer member
    /// is its Float64 (Java's `unified`).
    fn unified_member(&self, w: &mut SqlWriter, e: &SqlExpr, unify: bool) -> Result<(), Refusal> {
        if unify && (matches!(type_of(e), Some(SqlType::Decimal { .. })) || integral(type_of(e))) {
            w.append("toFloat64(").expr(self, e, 0)?.append(")");
        } else {
            w.expr(self, e, 0)?;
        }
        Ok(())
    }

    /// A lambda parameter as its references spell it (Java's `param(name)`).
    fn param(&self, name: &str) -> Result<String, Refusal> {
        self.column_ref(&lite_sql::Column {
            table: None,
            name: name.to_owned(),
            r#type: TypeFact::Unknown,
            origin: Some(Origin::Derived),
        })
    }

    /// A lambda's arrays: the list, and its 1-based positions when the lambda takes the index (Java's
    /// `lambdaArrays`).
    fn lambda_arrays<'a>(&'a self, xs: &'a SqlExpr, l: &Lambda) -> P<'a> {
        let list = self.list(xs);
        if l.params.len() > 1 {
            return pc(move |w| {
                w.piece(&*list)?.append(", arrayEnumerate(").piece(&*list)?.append(")");
                Ok(())
            });
        }
        list
    }

    /// A branch that IS the raise, as the CASE's own type; any other as its members share a type (Java's `branch`).
    fn branch<'a>(&'a self, e: &'a SqlExpr, slot: Option<&SqlType>, unify: bool) -> Result<P<'a>, Refusal> {
        if is_raise(e)
            && let Some(slot @ SqlType::Array { .. }) = slot
        {
            let t = cast_type_name(self, slot)?;
            return Ok(pc(move |w| {
                w.append(&format!("arrayResize(CAST([] AS {t}), "))
                    .expr(self, e, 0)?
                    .append(")");
                Ok(())
            }));
        }
        if is_raise(e)
            && let Some(slot) = slot
        {
            let t = cast_type_name(self, slot)?;
            return Ok(pc(move |w| {
                w.append("CAST(").expr(self, e, 0)?.append(&format!(" AS {t})"));
                Ok(())
            }));
        }
        Ok(pc(move |w| self.unified_member(w, e, unify)))
    }

    /// EXISTS; over a select of constants, the rows' own columns selected instead (Java's `exists`).
    fn exists(&self, w: &mut SqlWriter, ex: &SqlExpr, parent_prec: i32) -> Result<(), Refusal> {
        let SqlExpr::Exists { subquery, .. } = ex else {
            unreachable!("an EXISTS")
        };
        if let SqlQuery::Select(q) = subquery.as_ref()
            && q.group_by.is_empty()
            && q.having.is_none()
            && !q.distinct
            && !matches!(q.from, SqlSource::Dual)
            && !q.projections.is_empty()
            && q.projections
                .iter()
                .all(|p| matches!(p.expr, SqlExpr::IntLit { .. } | SqlExpr::BoolLit { .. }))
        {
            w.append("EXISTS (");
            let star = build::select(SqlSelect {
                projections: Vec::new(),
                distinct: false,
                from: q.from.clone(),
                r#where: q.r#where.clone(),
                group_by: q.group_by.clone(),
                having: q.having.clone(),
                qualify: q.qualify.clone(),
                order_by: q.order_by.clone(),
                limit: q.limit,
                offset: q.offset,
                outputs: Vec::new(),
            })?;
            ansi::inline(self, w, &build::query(star))?;
            w.append(")");
            return Ok(());
        }
        ansi::expr(self, w, ex, parent_prec)
    }

    /// A projection's label: its alias, else the implicit one.
    fn label(&self, w: &mut SqlWriter, p: &Projection) -> Result<(), Refusal> {
        let label = match &p.alias {
            Some(alias) => Some(self.alias_ident(alias)),
            None => self.implicit_label(p)?,
        };
        if let Some(label) = label {
            w.append(" AS ").append(&label);
        }
        Ok(())
    }

    /// A date literal's spelling (Java's `dateLit`).
    fn date_text(&self, iso: &str) -> Result<String, Refusal> {
        Ok(format!("toDate32('{}')", in_range(iso)?))
    }

    /// `IN (correlated subquery)` as SQL's three-valued IN by EXISTS (Java's `expr` InSubquery arm).
    fn in_correlated(
        &self,
        w: &mut SqlWriter,
        value: &SqlExpr,
        s: &SqlSelect,
        parent_prec: i32,
    ) -> Result<(), Refusal> {
        let c = &s.projections[0].expr;
        let mut own = HashSet::new();
        aliases_of(&s.from, &mut own)?;
        let refuse = || {
            Refusal::capability(
                "a correlated subquery as IN's argument reached ClickHouse, whose correlated subqueries answer false \
                 for an outer row with a NULL (measured 25.8): its filter reads the outer row other than as a \
                 comparison's operand",
            )
        };
        let Some(filter) = &s.r#where else {
            return Err(refuse());
        };
        if !reads_only(c, &own)? || !null_rejecting(value, &own)? {
            return Err(refuse());
        }
        for x in conjuncts(filter) {
            if !null_rejecting(x, &own)? {
                return Err(refuse());
            }
        }
        // true where a row matches; else NULL where a row is NULL, or v is and a row is there; else false
        let three_valued = build::case(
            vec![
                build::when(
                    some_row(
                        s,
                        filter,
                        Some(build::call(SqlFn::Equal, vec![c.clone(), value.clone()])),
                    )?,
                    build::bool_lit(true),
                ),
                build::when(
                    some_row(s, filter, Some(build::call(SqlFn::IsNull, vec![c.clone()])))?,
                    build::null_lit(),
                ),
                build::when(
                    build::call(
                        SqlFn::And,
                        vec![
                            build::call(SqlFn::IsNull, vec![value.clone()]),
                            some_row(s, filter, None)?,
                        ],
                    ),
                    build::null_lit(),
                ),
            ],
            Some(build::bool_lit(false)),
        );
        self.correlated_exists.set(true);
        self.expr(w, &three_valued, parent_prec)
    }

    /// A lateral explosion marker as an ARRAY JOIN of its lists (Java's `source`, its first branch; the caller has
    /// refused a join condition).
    fn array_join(
        &self,
        w: &mut SqlWriter,
        left: &SqlSource,
        kind: JoinKind,
        marker: &SqlSelect,
        sub_alias: &str,
        depth: usize,
    ) -> Result<(), Refusal> {
        let ps = &marker.projections;
        let lists = ps.iter().map(|p| unnest_list(&p.expr)).collect::<Result<Vec<_>, _>>()?;
        self.source(w, left, depth)?;
        self.nl(w, depth);
        w.append(if kind == JoinKind::LeftLateral {
            "LEFT ARRAY JOIN "
        } else {
            "ARRAY JOIN "
        });
        let n = |w: &mut SqlWriter| -> Result<(), Refusal> {
            w.append("greatest(").join(&lists, ", ", |v, l| {
                v.append("length(").piece(&*self.list(l))?.append(")");
                Ok(())
            })?;
            w.append(")");
            Ok(())
        };
        for (i, p) in ps.iter().enumerate() {
            let l = lists[i];
            w.append(if i > 0 { ", " } else { "" });
            if lists.len() == 1 {
                w.piece(&*self.exploded(l, p)?)?;
            } else {
                w.append("arrayResize(arrayMap(\"__z\" -> toNullable(\"__z\"), ");
                w.piece(&*self.exploded(l, p)?)?
                    .append("), ")
                    .piece(&n)?
                    .append(", NULL)");
            }
            let name = self.alias_ident(&format!("{sub_alias}.{}", marker_column(p)?));
            w.append(" AS ").append(&name);
        }
        Ok(())
    }

    /// An as-of join whose ON is its inequality alone, keyed by its operands' hashes times zero (Java's `source`,
    /// its second branch).
    fn as_of_keyed(
        &self,
        w: &mut SqlWriter,
        left: &SqlSource,
        right: &SqlSource,
        on: &SqlExpr,
        depth: usize,
    ) -> Result<(), Refusal> {
        // the inequality whose operands read the two sides, where there is one (a stable sort, the first kept)
        let mut candidates = Vec::new();
        for c in conjuncts(on) {
            if let SqlExpr::Call {
                r#fn: SqlFn::Less | SqlFn::LessEqual | SqlFn::Greater | SqlFn::GreaterEqual,
                args,
                ..
            } = c
            {
                let a = tables_read(arg(args, 0)?)?;
                let b = tables_read(arg(args, 1)?)?;
                let key = if a.is_empty() || b.is_empty() || a == b { 1 } else { 0 };
                candidates.push((key, args));
            }
        }
        candidates.sort_by_key(|(key, _)| *key);
        let Some((_, args)) = candidates.first() else {
            return Err(Refusal::capability(
                "an as-of join with neither an equality nor an inequality reached ClickHouse",
            ));
        };
        self.source(w, left, depth)?;
        self.nl(w, depth);
        let clause = self.as_of_join_clause()?;
        w.append(&clause).append(" ");
        self.source(w, right, depth)?;
        w.append(" ON cityHash64(")
            .expr(self, &args[0], 0)?
            .append(") * 0 = cityHash64(");
        w.expr(self, &args[1], 0)?.append(") * 0 AND ").expr(self, on, 0)?;
        Ok(())
    }

    /// A lateral subquery that only filters its source by the row before it, as that source joined on the filter
    /// (Java's `source`, its fourth branch): false when it is no such subquery.
    #[allow(clippy::too_many_arguments)]
    fn lateral_filter(
        &self,
        w: &mut SqlWriter,
        left: &SqlSource,
        kind: JoinKind,
        on: Option<&SqlExpr>,
        s: &SqlSelect,
        sub_alias: &str,
        depth: usize,
    ) -> Result<bool, Refusal> {
        let Some(filter) = &s.r#where else {
            return Ok(false);
        };
        let mut inner = HashSet::new();
        aliases_of(&s.from, &mut inner)?;
        let mut local = Vec::new();
        let mut correlated = Vec::new();
        for c in conjuncts(filter) {
            if reads_only(c, &inner)? {
                local.push(c.clone())
            } else {
                correlated.push(c)
            }
        }
        // its own columns only
        let columns = s
            .projections
            .iter()
            .all(|p| matches!(&p.expr, SqlExpr::Column(c) if c.table.as_ref().is_none_or(|t| inner.contains(t))));
        if correlated.is_empty() || !columns {
            return Ok(false);
        }
        let mut output_of: HashMap<String, String> = HashMap::new();
        if s.projections.is_empty() && inner.len() == 1 {
            // SELECT * over one source: each of its columns is output under its own name
            let only = inner.iter().next().expect("one alias");
            for o in &s.outputs {
                output_of
                    .entry(format!("{only}.{}", o.name))
                    .or_insert_with(|| o.name.clone());
            }
        }
        for p in &s.projections {
            if let SqlExpr::Column(c) = &p.expr
                && let Some(t) = &c.table
            {
                let name = match (&p.alias, &p.out) {
                    (Some(alias), _) => alias.clone(),
                    (None, Some(out)) => out.name.clone(),
                    (None, None) => return Err(Refusal::null_pointer("a projection's output")),
                };
                output_of.entry(format!("{t}.{}", c.name)).or_insert(name);
            }
        }
        let mut joined = Vec::with_capacity(correlated.len() + 1);
        for c in correlated {
            joined.push(inner_as_output(c, &inner, &output_of, sub_alias)?);
        }
        if let Some(on) = on
            && !matches!(on, SqlExpr::BoolLit { value: true, .. })
        {
            joined.push(on.clone());
        }
        let filtered_where = match local.len() {
            0 => None,
            1 => local.pop(),
            _ => Some(build::call(SqlFn::And, local)),
        };
        let filtered = build::with_where(s.clone(), filtered_where)?;
        self.source(w, left, depth)?;
        self.nl(w, depth);
        w.append(if kind == JoinKind::LeftLateral {
            "LEFT OUTER JOIN "
        } else {
            "INNER JOIN "
        });
        self.subselect_source(w, &build::query(filtered), sub_alias, depth)?;
        let condition = if joined.len() == 1 {
            joined.pop().expect("one")
        } else {
            build::call(SqlFn::And, joined)
        };
        w.append(" ON ").expr(self, &condition, 0)?;
        Ok(true)
    }
}

// ==================================================================
// The renderer (Java's overrides of AnsiSqlRenderer)
// ==================================================================

impl AnsiSqlRenderer for ClickHouse {
    /// An unused slot of a type that is never NULL here (a Map, a Tuple: "Cannot convert NULL to a non-nullable type",
    /// main's round 53) holds the type's default: the slot is never read (after the NULL list's empty one).
    fn slot_cast(&self, w: &mut SqlWriter, value: &SqlExpr, target: &SqlType) -> Result<(), Refusal> {
        if matches!(value, SqlExpr::NullLit { .. }) && matches!(target, SqlType::Map { .. } | SqlType::Struct { .. }) {
            let t = ansi::cast_type_name(self, target)?;
            let lit = self.string_lit(&t)?;
            w.append(&format!("defaultValueOfTypeName({lit})"));
            return Ok(());
        }
        self.variant_aware_cast(w, value, target, false)
    }
    /// A parseFloat (main's Phase 8): ClickHouse's cast read any bad text as NULL; legend-pure's grammar, the text
    /// trimmed and the f stripped before toFloat64, which reads '0' where the grammar refuses (multiIf evaluates every
    /// branch).
    fn parse_float(&self, w: &mut SqlWriter, value: &SqlExpr, target: &SqlType) -> Result<(), Refusal> {
        let _ = target;
        let matches = |w: &mut SqlWriter| -> Result<(), Refusal> {
            w.append("match(")
                .expr(self, value, 0)?
                .append(&format!(", '{}')", ansi::FLOAT_GRAMMAR));
            Ok(())
        };
        ansi::guarded_parse_float(self, w, value, &matches, &|w| {
            w.append("toFloat64(trimBoth(replaceRegexpOne(if(");
            matches(w)?;
            w.append(", ")
                .expr(self, value, 0)?
                .append(", '0'), '[fF][[:space:]]*$', '')))");
            Ok(())
        })
    }
    /// A Float's text (Java's `floatToText`, main's S311): `printf`'s six decimals, trimmed by the standard's trailing trim;
    /// its `nan` and `inf` by Pure's names.
    fn float_to_text(&self, w: &mut SqlWriter, x: &SqlExpr) -> Result<(), Refusal> {
        let d = ansi::as_double(x);
        w.append("replaceAll(replaceAll(");
        ansi::trimmed_six_standard(w, |w| {
            w.append("printf('%.6f', ").expr(self, &d, 0)?.append(")");
            Ok(())
        })?;
        w.append(", 'nan', 'NaN'), 'inf', 'Infinity')");
        Ok(())
    }
    /// A `data:` payload bound as one parameter, split here (main's JSON pass, 2026-11-11): each element its raw JSON
    /// text, a frame's record its place as its index from 0; an empty array no row.
    fn source_url_source(&self, w: &mut SqlWriter, u: &lite_sql::SourceUrl) -> Result<(), Refusal> {
        if !u.url.starts_with("data:") {
            return ansi::source_url_source(self, w, u);
        }
        let element = self.alias_ident(&ansi::payload_column(u)?.name);
        w.append(&format!("SELECT legend_elements[legend_index] AS {element}"));
        if u.placed() {
            let place = ansi::place_column(u)?;
            let t = ansi::cast_type_name(self, &place.r#type)?;
            let p = self.alias_ident(&place.name);
            w.append(&format!(", CAST(legend_index - 1 AS {t}) AS {p}"));
        }
        w.append(" FROM (SELECT JSONExtractArrayRaw(");
        ansi::bind_payload(w, u)?;
        w.append(") AS legend_elements) ARRAY JOIN arrayEnumerate(legend_elements) AS legend_index");
        Ok(())
    }

    fn lexicon(&self) -> &Lexicon {
        &LEXICON
    }

    fn ansi_state(&self) -> &AnsiState {
        &self.ansi
    }

    fn simple_name(&self) -> &'static str {
        "ClickHouse"
    }

    /// A list's elements with their places (Java's `listElementsSource`, main's #179, merged 2026-12-16 at `5947f98e7b`): `(SELECT element, ordinal
    /// FROM (SELECT xs AS __l) ARRAY JOIN __l AS element, arrayEnumerate(__l) AS ordinal) AS alias`, its place 1-based.
    fn list_elements_source(&self, w: &mut SqlWriter, le: &lite_sql::ListElements) -> Result<(), Refusal> {
        let e = self.alias_ident(&le.element().name);
        let o = self.alias_ident(&le.ordinal().name);
        let l = self.alias_ident("__l");
        w.append(&format!("(SELECT {e}, {o} FROM (SELECT "))
            .piece(&*self.list(&le.list))?;
        let tail = format!(
            " AS {l}) ARRAY JOIN {l} AS {e}, arrayEnumerate({l}) AS {o}) AS {}",
            self.alias_ident(&le.alias)
        );
        w.append(&tail);
        Ok(())
    }

    fn product(&self) -> &'static str {
        "ClickHouse"
    }

    /// Native lists (the carrier strategies stand aside); a static pivot as a grouped CASE aggregation; an outer
    /// join's residual as its matches; the lateral explosions as markers, a star over one unwrapped, their columns
    /// named after a star; the checked defects as lists; the substring start clamp; averages delivered as DOUBLE; a
    /// constant GROUP BY or ORDER BY key as a typed expression; the root's DECIMAL(p,s) and HUGEINT columns cast to
    /// their declared types.
    fn passes(&self) -> Vec<Box<dyn SqlRewriter>> {
        vec![
            // a correlated EXISTS ClickHouse would answer wrong, a join to the distinct keys, before every other pass
            // (main's J19, d249130094)
            Box::new(UncorrelatableExistsAsJoins::default()),
            Box::new(carrier::CarrierStrategies::new(CAPS)),
            Box::new(shared_passes::PivotAsGroupBy),
            Box::new(passes_own::OuterJoinResidualsAsMatches::default()),
            Box::new(explosion_markers::LateralUnnestAsMarker),
            Box::new(explosion_markers::StarOverExplosionUnwrapped),
            Box::new(passes_own::ArrayJoinColumnsNamed),
            Box::new(passes::CheckedDefectsToLists),
            Box::new(passes::SubstringClamp),
            Box::new(shared_passes::AggregatesDeliverDouble::new(&[AggFn::Avg])),
            // main's SelectMerge and SelectLayers (W9, 2026-11-06), a bare name labelled as written
            Box::new(SelectMerge::new(BareLabel::AsWritten, Queried::InPlace)),
            Box::new(SelectLayers::new(BareLabel::AsWritten)),
            Box::new(passes::ConstantKeysAsExpressions::default()),
            Box::new(shared_passes::RootNumericTypes),
        ]
    }

    /// The root statement closes with its SETTINGS clause (the writer's one statement).
    fn query(&self, w: &mut SqlWriter, q: &SqlQuery, depth: usize) -> Result<(), Refusal> {
        let root = self.nesting.get() == 0;
        if root {
            self.correlated_exists.set(false);
            self.recursion.set(false);
        }
        if let SqlQuery::With(with) = q
            && with.recursive
        {
            self.recursion.set(true);
        }
        self.nesting.set(self.nesting.get() + 1);
        let written = ansi::query(self, w, q, depth);
        self.nesting.set(self.nesting.get() - 1);
        written?;
        if root {
            self.nl(w, 0);
            w.append(SETTINGS)
                .append(if self.correlated_exists.get() {
                    CORRELATED
                } else {
                    UNCORRELATED
                })
                .append(if self.recursion.get() { RECURSION_DEPTH } else { "" });
        }
        Ok(())
    }

    /// Several lists exploded in one select align, as DuckDB's unnests do: one ARRAY JOIN of the lists zipped.
    fn select(&self, w: &mut SqlWriter, s: &SqlSelect, depth: usize) -> Result<(), Refusal> {
        self.select_arm(w, s, depth)
    }

    fn source(&self, w: &mut SqlWriter, src: &SqlSource, depth: usize) -> Result<(), Refusal> {
        let SqlSource::Join {
            left, right, kind, on, ..
        } = src
        else {
            return ansi::source(self, w, src, depth);
        };
        let on = on.as_deref();
        let lateral = matches!(kind, JoinKind::CrossLateral | JoinKind::LeftLateral);
        // a lateral explosion MARKER is an ARRAY JOIN of its lists
        if let SqlSource::Subselect { inner, alias, .. } = right.as_ref()
            && let SqlQuery::Select(marker) = inner.as_ref()
            && is_marker(inner)
            && lateral
        {
            if let Some(on) = on
                && !matches!(on, SqlExpr::BoolLit { value: true, .. })
            {
                return Err(Refusal::capability(
                    "a lateral explosion with a join condition reached ClickHouse",
                ));
            }
            return self.array_join(w, left, *kind, marker, alias, depth);
        }
        // an as-of join whose ON is its inequality alone gets an equality that always holds where it can
        if *kind == JoinKind::AsofLeft
            && let Some(on) = on
            && !conjuncts(on)
                .iter()
                .any(|c| matches!(c, SqlExpr::Call { r#fn: SqlFn::Equal, .. }))
        {
            return self.as_of_keyed(w, left, right, on, depth);
        }
        // an outer join whose ON reads one side only is keyed by an equality that holds exactly where it does
        if let Some(on) = on
            && matches!(kind, JoinKind::Left | JoinKind::Right | JoinKind::Full)
            && !matches!(on, SqlExpr::BoolLit { .. })
        {
            let mut lefts = HashSet::new();
            let mut rights = HashSet::new();
            aliases_of(left, &mut lefts)?;
            aliases_of(right, &mut rights)?;
            let read = tables_read(on)?;
            let left_only = !read.is_empty() && read.iter().all(|t| lefts.contains(t));
            let right_only = !read.is_empty() && read.iter().all(|t| rights.contains(t));
            if left_only || right_only {
                let other = any_column_of(if left_only { right } else { left })?;
                let cond = |w: &mut SqlWriter| -> Result<(), Refusal> {
                    w.append("if(").expr(self, on, 0)?.append(", 0, 1)");
                    Ok(())
                };
                let zero = |w: &mut SqlWriter| -> Result<(), Refusal> {
                    w.append("coalesce(cityHash64(")
                        .expr(self, &other, 0)?
                        .append("), 0) * 0");
                    Ok(())
                };
                self.source(w, left, depth)?;
                self.nl(w, depth);
                let keyword = self.join_keyword(*kind)?;
                w.append(&keyword).append(" ");
                self.source(w, right, depth)?;
                w.append(" ON ");
                if left_only {
                    w.piece(&cond)?.append(" = ").piece(&zero)?;
                } else {
                    w.piece(&zero)?.append(" = ").piece(&cond)?;
                }
                return Ok(());
            }
        }
        // a lateral subquery that only FILTERS its source by the row before it is that source joined on the filter
        if lateral
            && let SqlSource::Subselect { inner, alias, .. } = right.as_ref()
            && let SqlQuery::Select(s) = inner.as_ref()
            && s.r#where.is_some()
            && filter_only(s)
            && self.lateral_filter(w, left, *kind, on, s, alias, depth)?
        {
            return Ok(());
        }
        // a null-safe equality between a join's two sides is a join key only as isNotDistinctFrom
        if let Some(on) = on
            && matches!(kind, JoinKind::Inner | JoinKind::Left)
        {
            let keys = conjuncts(on);
            let all_keys = keys.iter().all(|c| {
                matches!(
                    c,
                    SqlExpr::Call {
                        r#fn: SqlFn::NullSafeEqual | SqlFn::Equal,
                        ..
                    }
                )
            });
            if all_keys
                && keys.iter().any(|c| {
                    matches!(
                        c,
                        SqlExpr::Call {
                            r#fn: SqlFn::NullSafeEqual,
                            ..
                        }
                    )
                })
            {
                self.source(w, left, depth)?;
                self.nl(w, depth);
                let keyword = self.join_keyword(*kind)?;
                w.append(&keyword).append(" ");
                self.source(w, right, depth)?;
                w.append(" ON ");
                for (i, key) in keys.iter().enumerate() {
                    w.append(if i > 0 { " AND " } else { "" });
                    match key {
                        SqlExpr::Call {
                            r#fn: SqlFn::NullSafeEqual,
                            args,
                            ..
                        } => {
                            w.append("isNotDistinctFrom(")
                                .expr(self, arg(args, 0)?, 0)?
                                .append(", ");
                            w.expr(self, arg(args, 1)?, 0)?.append(")");
                        }
                        other => {
                            w.append("(").expr(self, other, 0)?.append(")");
                        }
                    }
                }
                return Ok(());
            }
        }
        if lateral {
            return Err(Refusal::capability(
                "a LATERAL join reached ClickHouse, which has none (a source correlated with the one before it)",
            ));
        }
        ansi::source(self, w, src, depth)
    }

    fn supports_qualify(&self) -> bool {
        true
    }

    fn append_qualify(&self, w: &mut SqlWriter, s: &SqlSelect, depth: usize) -> Result<(), Refusal> {
        self.nl(w, depth);
        let q = s.qualify.as_ref().ok_or_else(|| Refusal::null_pointer("qualify"))?;
        w.append("QUALIFY ").expr(self, q, 0)?;
        Ok(())
    }

    fn star_except_keyword(&self) -> Result<String, Refusal> {
        Ok("EXCEPT".to_owned())
    }

    /// An inline table: the `values` table function, its structure the columns' nullable types.
    fn values_source(
        &self,
        w: &mut SqlWriter,
        rows: &[Vec<SqlExpr>],
        columns: &[String],
        alias: &str,
        outputs: &[OutputCol],
    ) -> Result<(), Refusal> {
        if outputs.len() != columns.len() {
            return Err(Refusal::capability(
                "a VALUES source without a declared type per column reached ClickHouse",
            ));
        }
        let mut structure = String::new();
        for (i, column) in columns.iter().enumerate() {
            // a Decimal widened to its literals' largest scale
            let declared = &outputs[i].r#type;
            let t = match declared {
                SqlType::Decimal { scale: d_scale, .. } => {
                    let mut scale = *d_scale;
                    for row in rows {
                        if let Some(SqlType::Decimal { scale: cell, .. }) = type_of(arg(row, i)?) {
                            scale = scale.max(*cell);
                        }
                    }
                    if scale == *d_scale {
                        declared.clone()
                    } else {
                        SqlType::Decimal { precision: 38, scale }
                    }
                }
                other => other.clone(),
            };
            let name = cast_type_name(self, &t)?;
            structure.push_str(if i > 0 { ", " } else { "" });
            structure.push('`');
            structure.push_str(&column.replace('`', "\\`"));
            structure.push_str("` ");
            structure.push_str(&name);
        }
        let lit = self.string_lit(&structure)?;
        w.append("values(").append(&lit);
        for row in rows {
            w.append(", (").list(self, row)?.append(")");
        }
        let a = self.alias_ident(alias);
        w.append(") AS ").append(&a);
        Ok(())
    }

    fn row_order_column(&self) -> Result<String, Refusal> {
        Err(Refusal::capability(
            "row order reached ClickHouse, which has no row-order column",
        ))
    }

    /// ClickHouse's own as-of join.
    fn as_of_join_clause(&self) -> Result<String, Refusal> {
        Ok("ASOF LEFT JOIN".to_owned())
    }

    fn pivot_source(&self, w: &mut SqlWriter, pivot: &SqlSource, depth: usize) -> Result<(), Refusal> {
        let _ = (w, pivot, depth);
        Err(Refusal::illegal_state(
            "a pivot reached ClickHouse's writer: PivotAsGroupBy writes it as a grouped aggregation (a dynamic pivot \
             is discovered first)",
        ))
    }

    // ---- lexical: identifiers, literals, types

    /// Every identifier quoted (ClickHouse's are case-sensitive); a double-quoted declaration is its inner name,
    /// re-escaped as ClickHouse reads it (its doubled quotes the name's quotes).
    fn ident(&self, name: &str) -> String {
        if ansi::quoted_identifier(name, '"') {
            return self.delimited(&name[1..name.len() - 1].replace("\"\"", "\""));
        }
        self.delimited(name)
    }

    /// ClickHouse's lexer reads a backslash escape inside a quoted identifier as inside a string: a backslash and the
    /// quote each escaped by a backslash (Java's `delimitedBody`, main's ruling of 2026-11-13).
    fn delimited_body<'n>(&self, name: &'n str) -> std::borrow::Cow<'n, str> {
        std::borrow::Cow::Owned(name.replace('\\', "\\\\").replace('"', "\\\""))
    }

    /// A backslash and a quote escaped by a backslash, a NUL as `\0`.
    fn string_lit(&self, value: &str) -> Result<String, Refusal> {
        let mut sb = String::with_capacity(value.len() + 2);
        sb.push('\'');
        for c in value.chars() {
            match c {
                '\\' => sb.push_str("\\\\"),
                '\'' => sb.push_str("\\'"),
                '\0' => sb.push_str("\\0"),
                other => sb.push(other),
            }
        }
        sb.push('\'');
        Ok(sb)
    }

    fn date_lit(&self, iso: &str) -> Result<String, Refusal> {
        self.date_text(iso)
    }

    fn time_lit(&self, iso: &str) -> Result<String, Refusal> {
        let _ = iso;
        Err(Refusal::capability(
            "a time of day: ClickHouse's Time type is experimental",
        ))
    }

    /// A naive UTC date-time of six digits, or of nine where it has a digit past the microsecond (main's round 34,
    /// 2026-11-11: a `DateTime64(9)` keeps them); a `T` is a space. A nine-digit one holds only 1900-01-01 to
    /// 2262-04-11 23:47:16.854775807, so one later is refused by name.
    fn timestamp_lit(&self, iso: &str) -> Result<String, Refusal> {
        let mut text = iso.replacen('T', " ", 1);
        // Java's `replaceAll("\\D.*$", "")`: the fraction's ASCII digits up to the first other character
        let dot = text.rfind('.');
        let fraction: String = match dot {
            None => String::new(),
            Some(dot) => text[dot + 1..].chars().take_while(char::is_ascii_digit).collect(),
        };
        let nanos = fraction.len() > 6 && !fraction[6..].bytes().all(|b| b == b'0');
        if let Some(dot) = dot
            && !nanos
            && fraction.len() > 6
        {
            // zeros past the microsecond are no digit of the value: a six-digit literal, written so
            text = format!("{}{}", &text[..dot + 7], &text[dot + 1 + fraction.len()..]);
        }
        let spelled = in_range(&text)?;
        if nanos
            && spelled
                .encode_utf16()
                .cmp("2262-04-11 23:47:16.854775807".encode_utf16())
                .is_gt()
        {
            return Err(Refusal::capability(format!(
                "the date-time {iso} has a digit past the microsecond, which ClickHouse's DateTime64(9) keeps only \
                 until 2262-04-11 23:47:16.854775807: refused, never cut (S181)"
            )));
        }
        Ok(format!(
            "toDateTime64('{spelled}', {}, 'UTC')",
            if nanos { 9 } else { 6 }
        ))
    }

    /// 9: a literal of a digit past the microsecond is a `DateTime64(9)` (main's S181, A7, round 34).
    fn literal_fraction_digits(&self) -> i32 {
        9
    }

    /// A Date and a DateTime parameter are lite's own literal's type, a naive UTC `DateTime64(6, 'UTC')`, bound as its
    /// text to six digits (main's S179); a number is bound bare.
    fn parameter_type(&self, kind: DeclaredKind) -> Result<Option<ansi::ParameterType>, Refusal> {
        Ok(match kind {
            DeclaredKind::Float | DeclaredKind::Decimal | DeclaredKind::Number => None,
            DeclaredKind::Date | DeclaredKind::DateTime => {
                Some(ansi::ParameterType::text("Nullable(DateTime64(6, 'UTC'))", Some(6)))
            }
        })
    }

    /// A Date or DateTime parameter's text read in range or raised by the dialect's error arm (Java's `placeholder`,
    /// main's S179 and S181): `CASE WHEN ? IS NULL THEN NULL WHEN toInt32(substring(?, 1, 4)) NOT BETWEEN 1900 AND 2299
    /// THEN CAST(<raise> AS ...) WHEN substring(?, 27) NOT IN ('', '000') THEN CAST(<raise> AS ...) ELSE
    /// toDateTime64(substring(?, 1, 26), 6, 'UTC') END`, the value bound at each of its places.
    fn placeholder(&self, w: &mut SqlWriter, p: &PlanParam<'_>) -> Result<(), Refusal> {
        let declared = p.declared;
        let Some(kind @ (DeclaredKind::Date | DeclaredKind::DateTime)) = declared else {
            return ansi::placeholder(self, w, p);
        };
        let r#type = self
            .parameter_type(kind)?
            .ok_or_else(|| Refusal::null_pointer("a date's placeholder type"))?;
        let as_text = r#type
            .as_text
            .ok_or_else(|| Refusal::null_pointer("a date bound as its text"))?;
        // a value of a digit past the six kept raises too (S181, A7: never cut). In a lambda each raise carries the
        // condition its branch is taken on (guarded_error: a CASE there evaluates every branch); a NULL parameter makes
        // both conditions NULL, which raises neither (main's b87d3e789a)
        let bind = ansi::text_bind(p, as_text)?;
        let year_outside: RaiseGuard = {
            let bind = bind.clone();
            Rc::new(move |_: &ClickHouse, w: &mut SqlWriter| {
                w.append("toInt32(substring(")
                    .bind(bind.clone())
                    .append(", 1, 4)) NOT BETWEEN 1900 AND 2299");
                Ok(())
            })
        };
        let fraction_past: RaiseGuard = {
            let bind = bind.clone();
            Rc::new(move |_: &ClickHouse, w: &mut SqlWriter| {
                w.append("substring(")
                    .bind(bind.clone())
                    .append(", 27) NOT IN ('', '000')");
                Ok(())
            })
        };
        w.append("CASE WHEN ")
            .bind(ansi::text_bind(p, as_text)?)
            .append(" IS NULL THEN NULL WHEN ");
        year_outside(self, w)?;
        w.append(" THEN CAST(");
        // DATE_OUTSIDE_YEARS, its facts the years and the database (main's BE-P)
        self.guarded_error(
            w,
            &[functions::raise_text(
                lite_sql::RaiseKind::DateOutsideYears,
                vec![
                    build::string_lit("1900"),
                    build::string_lit("2299"),
                    build::string_lit("ClickHouse"),
                ],
            )],
            year_outside.clone(),
        )?;
        w.append(&format!(" AS {}) WHEN ", r#type.name));
        fraction_past(self, w)?;
        w.append(" THEN CAST(");
        // the kind, the parameter's name, the database, the digits kept (main's BE audit 4's M1)
        let taken: RaiseGuard = Rc::new(move |d: &ClickHouse, w: &mut SqlWriter| {
            w.append("NOT coalesce(");
            year_outside(d, w)?;
            w.append(", false) AND ");
            fraction_past(d, w)
        });
        self.guarded_error(
            w,
            &[functions::raise_text(
                lite_sql::RaiseKind::ParameterFractionNotKept,
                vec![
                    build::string_lit("DateTime"),
                    build::string_lit(p.name),
                    build::string_lit("ClickHouse"),
                    build::int_lit(6),
                ],
            )],
            taken,
        )?;
        w.append(&format!(" AS {}) ELSE toDateTime64(substring(", r#type.name))
            .bind(ansi::text_bind(p, as_text)?)
            .append(", 1, 26), 6, 'UTC') END");
        Ok(())
    }

    /// A Float literal is an exact Decimal of its own digits; NaN and the infinities are Float64.
    fn decimal_float_literal(&self, v: f64) -> Result<String, Refusal> {
        // a negative zero keeps its sign, cast from its text (main's round 56)
        if v == 0.0 && v.is_sign_negative() {
            return Ok("toFloat64('-0.0')".to_owned());
        }
        if v.is_nan() {
            return Ok("nan".to_owned());
        }
        if v.is_infinite() {
            return Ok(if v > 0.0 { "inf" } else { "-inf" }.to_owned());
        }
        // an extreme magnitude is the NUMBER in exponent form, never its text parsed (ClickHouse's parse of a text is
        // its fast one, a last digit off for some values: main's measurement of 2026-11-26)
        match crate::java::float_decimal(v)? {
            Some(plain) => decimal(&plain),
            None => Ok(format!(
                "toFloat64({})",
                lite_javacompat::double_to_string(v).replace('E', "e")
            )),
        }
    }

    fn huge_int_literal(&self, v: &lite_sql::BigDecimal) -> String {
        format!("toInt128('{}')", crate::java::big_decimal_plain(v.as_str()))
    }

    fn array_type_name(&self, element: &str) -> Result<String, Refusal> {
        Ok(format!("Array({element})"))
    }

    /// A map's key is never nullable.
    fn map_type_name(&self, key: &str, value: &str) -> String {
        format!("Map({}, {value})", not_nullable(key))
    }

    /// A Tuple; a field that is itself a struct is its Variant.
    fn struct_type_name(&self, fields: &[StructField]) -> Result<String, Refusal> {
        let fields = ansi::struct_fields(self, fields)?;
        let mut sb = String::from("Tuple(");
        for (i, (name, t)) in fields.iter().enumerate() {
            sb.push_str(if i > 0 { ", " } else { "" });
            sb.push_str(name);
            sb.push(' ');
            sb.push_str(&field_type_name(t));
        }
        sb.push(')');
        Ok(sb)
    }

    /// Alias-less projections label EXPLICITLY from the declared output.
    fn implicit_label(&self, p: &Projection) -> Result<Option<String>, Refusal> {
        match &p.out {
            Some(out) => Ok(Some(self.alias_ident(&out.name))),
            None => ansi::implicit_label(self, p),
        }
    }

    /// A projection whose declared slot is a Boolean is a Bool; one that can only be NULL, or a raise, is its slot's
    /// nullable type.
    fn projection(&self, w: &mut SqlWriter, p: &Projection) -> Result<(), Refusal> {
        if let Some(out) = &p.out
            && ((is_scalar_type(&out.r#type, Scalar::Boolean) && !matches!(p.expr, SqlExpr::Column(_)))
                || matches!(p.expr.r#type(), TypeFact::Bottom)
                || is_raise(&p.expr)
                || (matches!(p.expr, SqlExpr::NullLit { .. }) && !matches!(out.r#type, SqlType::Array { .. })))
        {
            if unnest_of_untyped_empty(&p.expr) && !matches!(out.r#type, SqlType::Array { .. }) {
                let t = self.array_type_name(&cast_type_name(self, &out.r#type)?)?;
                w.append(&format!("arrayJoin(CAST([] AS {t}))"));
            } else {
                w.append("CAST(").expr(self, &p.expr, 0)?.append(" AS ");
                let t = cast_type_name(self, &out.r#type)?;
                w.append(&t).append(")");
            }
            return self.label(w, p);
        }
        ansi::projection(self, w, p)
    }

    /// A computed key its select names is written by that name (Java's `groupByKeys`): a raise is written with its own
    /// `rand(n)`, so a key holding one is written two ways, and ClickHouse, which matches a select's values to its keys
    /// by their text, refused the select (measured on 26.3.60.2). A key is its projection by Java's record equality
    /// (the whole structure, its `Debug` text here).
    fn group_by_keys(&self, w: &mut SqlWriter, s: &SqlSelect) -> Result<(), Refusal> {
        let mut separator = "";
        for key in &s.group_by {
            w.append(separator);
            separator = ", ";
            let alias = if matches!(key, SqlExpr::Column(_)) {
                None
            } else {
                let text = format!("{key:?}");
                s.projections
                    .iter()
                    .filter(|p| {
                        p.alias.is_some()
                            && p.out.as_ref().is_none_or(|o| o.origin != Origin::PerKey)
                            && format!("{:?}", p.expr) == text
                    })
                    .find_map(|p| p.alias.as_deref())
            };
            match alias {
                Some(a) => {
                    w.append(&self.alias_ident(a));
                }
                None => {
                    w.expr(self, key, 0)?;
                }
            }
        }
        Ok(())
    }

    /// A branch that IS the raise is cast to the CASE's own type (the raise is an Int64, which a CASE of another type
    /// refuses); and the branches share a type as a list's members do (Java's `unified`: a Decimal or an integer
    /// beside a computed Float64 is its Float64).
    fn case_expr(
        &self,
        w: &mut SqlWriter,
        whens: &[When],
        otherwise: Option<&SqlExpr>,
        r#type: &TypeFact,
    ) -> Result<(), Refusal> {
        let slot = fact_type(r#type);
        let unify = needs_unifying(whens.iter().map(|wh| &wh.then).chain(otherwise));
        w.append("CASE");
        // inside a lambda every branch is evaluated (lambdas): each branch is written under the condition it is taken
        // on, for a raise in it to raise there alone (main's b87d3e789a)
        let guarded = self.lambdas.get() > 0;
        let mut not_taken: Vec<SqlExpr> = Vec::new();
        for wh in whens {
            w.append(" WHEN ").expr(self, &wh.condition, 0)?.append(" THEN ");
            let guard = guarded.then(|| {
                let mut taken = not_taken.clone();
                taken.push(wh.condition.clone());
                expr_guard(all_of(&taken))
            });
            let b = self.branch(&wh.then, slot, unify)?;
            self.under_guard(guard, &b, w)?;
            // a CASE takes a later branch where this condition is false or NULL
            not_taken.push(build::call(
                SqlFn::Not,
                vec![build::call(
                    SqlFn::Coalesce,
                    vec![wh.condition.clone(), build::bool_lit(false)],
                )],
            ));
        }
        if let Some(o) = otherwise {
            w.append(" ELSE ");
            let guard = guarded.then(|| expr_guard(all_of(&not_taken)));
            let b = self.branch(o, slot, unify)?;
            self.under_guard(guard, &b, w)?;
        }
        w.append(" END");
        Ok(())
    }

    fn expr(&self, w: &mut SqlWriter, e: &SqlExpr, parent_prec: i32) -> Result<(), Refusal> {
        match e {
            // a raise reaches its writer with its site's values, before its text is the site's token (`error` reads
            // them; the base rewrites the call first, `raised`)
            SqlExpr::Call {
                r#fn: SqlFn::Error,
                args,
                ..
            } => self.error(w, args),
            // an unused slot of a type that is never NULL here (a Map, a Tuple) holds the type's default: the slot is
            // never read (Java's variantAwareCast's SLOT arm, round 53 of 2026-11-15; merged 2026-11-30)
            SqlExpr::Cast {
                value,
                target: target @ (SqlType::Map { .. } | SqlType::Struct { .. }),
                reason: lite_sql::Reason::Slot,
                ..
            } if matches!(value.as_ref(), SqlExpr::NullLit { .. }) => {
                let name = cast_type_name(self, target)?;
                let lit = self.string_lit(&name)?;
                w.append(&format!("defaultValueOfTypeName({lit})"));
                Ok(())
            }
            // an Int64: a bare literal is typed by its magnitude
            SqlExpr::IntLit { value, .. } => {
                w.append(&format!("toInt64({value})"));
                Ok(())
            }
            // the empty list whose element type is known is that type's empty array
            SqlExpr::ArrayLit { elements, .. } if elements.is_empty() && list_element(e).is_some() => {
                let element = list_element(e).expect("an element type");
                let t = self.array_type_name(&cast_type_name(self, element)?)?;
                w.append(&format!("CAST([] AS {t})"));
                Ok(())
            }
            // a correlated subquery as IN's argument: SQL's three-valued IN of v, by EXISTS
            SqlExpr::InSubquery { value, subquery, .. }
                if matches!(subquery.as_ref(), SqlQuery::Select(s) if s.projections.len() == 1)
                    && correlated_of(subquery)? =>
            {
                let SqlQuery::Select(s) = subquery.as_ref() else {
                    unreachable!("a select")
                };
                self.in_correlated(w, value, s, parent_prec)
            }
            // a quantified comparison over no rows is SQL's ALL true and ANY false
            SqlExpr::Quantified {
                quantifier, subquery, ..
            } => {
                if let SqlQuery::Select(s) = subquery.as_ref()
                    && correlated(s)?
                {
                    if !correlated_right(s)? {
                        return Err(Refusal::capability(
                            "a correlated quantified comparison reached ClickHouse, whose correlated subqueries \
                             answer false for an outer row with a NULL (measured 25.8): its filter reads the outer \
                             row other than as a comparison's operand",
                        ));
                    }
                    self.correlated_exists.set(true);
                }
                w.append("(CASE WHEN (SELECT count() FROM (");
                ansi::inline(self, w, subquery)?;
                w.append(") AS \"__qa\") = 0 THEN ");
                w.append(if *quantifier == Quantifier::All {
                    "true"
                } else {
                    "false"
                })
                .append(" ELSE ");
                ansi::expr(self, w, e, 0)?;
                w.append(" END)");
                Ok(())
            }
            // a correlated EXISTS: right only where its filter is null-rejecting
            SqlExpr::Exists { subquery, .. } => {
                if let SqlQuery::Select(q) = subquery.as_ref()
                    && correlated(q)?
                {
                    if !correlated_right(q)? {
                        return Err(Refusal::capability(
                            "a correlated EXISTS reached ClickHouse, whose correlated subqueries answer false for an \
                             outer row with a NULL (measured 25.8): its filter reads the outer row other than as a \
                             comparison's operand",
                        ));
                    }
                    self.correlated_exists.set(true);
                }
                self.exists(w, e, parent_prec)
            }
            SqlExpr::DecimalLit { value, r#type }
                if !matches!(
                    r#type,
                    TypeFact::Typed {
                        r#type: SqlType::Scalar(Scalar::Hugeint),
                        ..
                    }
                ) =>
            {
                let text = decimal(value.as_str())?;
                w.append(&text);
                Ok(())
            }
            SqlExpr::OrderedListAgg { value, order_by, .. } => {
                let keys = vec![aggregates::Key {
                    key: self.ex(order_by, 0),
                    ascending: true,
                    nulls_first: false,
                    r#type: type_of(order_by),
                }];
                self.collected(self.ex(value, 0), keys, None)(w)
            }
            other => ansi::expr(self, w, other, parent_prec),
        }
    }

    // ---- lists: native arrays with lambdas; never NULL

    fn array_lit(&self, w: &mut SqlWriter, elements: &[SqlExpr]) -> Result<(), Refusal> {
        if elements.is_empty() {
            w.append(EMPTY_UNTYPED);
            return Ok(());
        }
        let unify = needs_unifying(elements.iter());
        w.append("[")
            .join(elements, ", ", |w, e| self.unified_member(w, e, unify))?
            .append("]");
        Ok(())
    }

    fn struct_lit(&self, w: &mut SqlWriter, fields: &[StructLitField]) -> Result<(), Refusal> {
        let mut types = Vec::with_capacity(fields.len());
        for f in fields {
            types.push(field_type_name(&cast_type_name(self, field_type(f)?)?));
        }
        w.append("CAST(tuple(");
        for (i, f) in fields.iter().enumerate() {
            w.append(if i > 0 { ", " } else { "" });
            let ft = field_type(f)?;
            if matches!(f.value, SqlExpr::NullLit { .. }) && matches!(ft, SqlType::Array { .. }) {
                // an absent list is the empty one (a list is never NULL here)
                w.append(&format!("CAST([] AS {})", types[i]));
            } else if matches!(ft, SqlType::Struct { .. }) {
                // an instance as its Variant: NULL where it is absent
                w.append("CAST(")
                    .expr(self, &f.value, 0)?
                    .append(&format!(" AS {})", types[i]));
            } else {
                w.expr(self, &f.value, 0)?;
            }
        }
        w.append(") AS Tuple(");
        for (i, f) in fields.iter().enumerate() {
            let name = self.ident(&f.name);
            w.append(if i > 0 { ", " } else { "" })
                .append(&name)
                .append(" ")
                .append(&types[i]);
        }
        w.append("))");
        Ok(())
    }

    /// A field by name; a field NUMBER by its index; a struct-typed field of an instance read through its Variant.
    fn struct_get(&self, w: &mut SqlWriter, source: &SqlExpr, field: &str, r#type: &TypeFact) -> Result<(), Refusal> {
        let _ = r#type;
        let field = if all_digits(field) {
            field.to_owned()
        } else {
            self.string_lit(field)?
        };
        w.append("tupleElement(");
        if variant_field(source)
            && let Some(st @ SqlType::Struct { .. }) = type_of(source)
        {
            w.append("variantElement(").expr(self, source, 0)?.append(", ");
            let lit = self.string_lit(&cast_type_name(self, st)?)?;
            w.append(&lit).append(")");
        } else {
            w.expr(self, source, 0)?;
        }
        w.append(", ").append(&field).append(")");
        Ok(())
    }

    fn lambda(&self, w: &mut SqlWriter, l: &Lambda) -> Result<(), Refusal> {
        let head = if l.params.len() == 1 {
            self.param(&l.params[0])?
        } else {
            let ps = l.params.iter().map(|p| self.param(p)).collect::<Result<Vec<_>, _>>()?;
            format!("({})", ps.join(", "))
        };
        w.append(&head).append(" -> ");
        self.lambdas.set(self.lambdas.get() + 1);
        let written = w.expr(self, &l.body, 0).map(|_| ());
        self.lambdas.set(self.lambdas.get() - 1);
        written
    }

    fn list_call(&self, w: &mut SqlWriter, f: SqlFn, args: &[SqlExpr]) -> Result<(), Refusal> {
        self.list_call_arm(w, f, args)
    }

    fn list_exists(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let l = lambda_arg(arg(args, 1)?)?;
        w.append("arrayExists(").expr(self, &args[1], 0)?.append(", ");
        w.piece(&*self.lambda_arrays(arg(args, 0)?, l))?.append(")");
        Ok(())
    }

    fn list_for_all(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let l = lambda_arg(arg(args, 1)?)?;
        w.append("arrayAll(").expr(self, &args[1], 0)?.append(", ");
        w.piece(&*self.lambda_arrays(arg(args, 0)?, l))?.append(")");
        Ok(())
    }

    fn all_distinct(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let list = self.list(arg(args, 0)?);
        w.append("(length(arrayDistinct(")
            .piece(&*list)?
            .append(")) = length(")
            .piece(&*list)?
            .append("))");
        Ok(())
    }

    fn membership(&self, w: &mut SqlWriter, needle: &SqlExpr, collection: &SqlExpr) -> Result<(), Refusal> {
        w.append("has(")
            .piece(&*self.list(collection))?
            .append(", ")
            .expr(self, needle, 0)?
            .append(")");
        Ok(())
    }

    fn reduce_collection(
        &self,
        w: &mut SqlWriter,
        reducer: AggFn,
        collection: &SqlExpr,
        extras: &[SqlExpr],
    ) -> Result<(), Refusal> {
        self.reduce_collection_arm(w, reducer, collection, extras)
    }

    /// One list exploded in a select list: `arrayJoin`.
    fn unnest_projection(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        if args.len() != 1 {
            return Err(Refusal::capability(format!(
                "an unnest of {} lists reached ClickHouse",
                args.len()
            )));
        }
        w.append("arrayJoin(").piece(&*self.list(&args[0]))?.append(")");
        Ok(())
    }

    /// Pure's fold, `(element, acc)`, as `arrayFold((acc, x) -> ..., xs, init)`.
    fn fold_call(&self, w: &mut SqlWriter, fold: &SqlExpr) -> Result<(), Refusal> {
        let SqlExpr::FoldCall {
            source,
            lambda,
            init,
            r#type,
            ..
        } = fold
        else {
            unreachable!("a fold")
        };
        let TypeFact::Typed { r#type: t, .. } = r#type else {
            return Err(Refusal::capability("a fold of unknown type reached ClickHouse"));
        };
        let ty = cast_type_name(self, t)?;
        let elem = self.param(param_name(&lambda.params, 0)?)?;
        let acc = self.param(param_name(&lambda.params, 1)?)?;
        w.append(&format!("arrayFold(({acc}, {elem}) -> CAST("))
            .expr(self, &lambda.body, 0)?;
        w.append(&format!(" AS {ty}), "))
            .piece(&*self.list(source))?
            .append(", CAST(")
            .expr(self, init, 0)?;
        w.append(&format!(" AS {ty}))"));
        Ok(())
    }

    /// Pure's splitPart: the non-empty tokens, 1-based, NULL past the end.
    fn split_part_call(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        let tokens = |w: &mut SqlWriter| -> Result<(), Refusal> {
            w.append("arrayFilter(\"__t\" -> \"__t\" != '', splitByString(")
                .expr(self, arg(a, 1)?, 0)?;
            w.append(", ifNull(").expr(self, arg(a, 0)?, 0)?.append(", '')))");
            Ok(())
        };
        let n = arg(a, 2)?;
        w.append("(CASE WHEN ")
            .expr(self, n, 0)?
            .append(" < 1 OR ")
            .expr(self, n, 0)?
            .append(" > length(");
        w.piece(&tokens)?
            .append(") THEN NULL ELSE arrayElement(")
            .piece(&tokens)?
            .append(", ")
            .expr(self, n, 0)?;
        w.append(") END)");
        Ok(())
    }

    fn struct_insert(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        self.struct_insert_arm(w, args)
    }

    // ---- variant: a JSON value's text (String)

    fn variant_construct(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        self.variant_construct_arm(w, a)
    }

    fn variant_get(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        self.variant_get_arm(w, args)
    }

    fn variant_elements(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let a0 = arg(args, 0)?;
        if list_element(a0).is_some() {
            w.expr(self, a0, 0)?;
            return Ok(());
        }
        w.append("JSONExtractArrayRaw(coalesce(")
            .expr(self, a0, 0)?
            .append(", 'null'))");
        Ok(())
    }

    fn variant_aware_cast(
        &self,
        w: &mut SqlWriter,
        value: &SqlExpr,
        target: &SqlType,
        conform: bool,
    ) -> Result<(), Refusal> {
        self.variant_aware_cast_arm(w, value, target, conform)
    }

    // ---- scalar functions: every SqlFn decided in `functions.rs`

    fn call(&self, w: &mut SqlWriter, f: SqlFn, a: &[SqlExpr], t: &TypeFact, parent_prec: i32) -> Result<(), Refusal> {
        self.call_arm(w, f, a, t, parent_prec)
    }

    // ---- the hooks of the base, the aggregates and windows: `aggregates.rs`

    /// Pure's hashCode is a signed 64-bit integer: cityHash64's bits, read signed.
    fn hash_signed(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("coalesce(reinterpretAsInt64(cityHash64(")
            .list(self, a)?
            .append(")), toInt64(0))");
        Ok(())
    }

    /// Pure round is half-EVEN: ClickHouse's round of a Float is; of a Decimal it is roundBankers.
    fn round_half_even(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        let dbl = is_scalar(arg(a, 0)?, Scalar::Double);
        w.append(if dbl { "round(" } else { "roundBankers(" })
            .expr(self, &a[0], 0)?;
        if a.len() > 1 {
            w.append(", ").expr(self, &a[1], 0)?;
        }
        w.append(")");
        Ok(())
    }

    fn bit_op(&self, w: &mut SqlWriter, f: SqlFn, a: &[SqlExpr]) -> Result<(), Refusal> {
        self.bit_op_arm(w, f, a)
    }

    fn reducer(&self, w: &mut SqlWriter, r: &Reducer) -> Result<(), Refusal> {
        self.reducer_in(w, r, None)
    }

    /// A window function's name: lowercase.
    fn aggregate_name(&self, f: AggFn) -> String {
        f.as_str().to_ascii_lowercase()
    }

    fn window_call(
        &self,
        w: &mut SqlWriter,
        f: &SqlAgg,
        partition_by: &[SqlExpr],
        order_by: &[SortKey],
        frame: Option<&Frame>,
    ) -> Result<(), Refusal> {
        self.window_call_arm(w, f, partition_by, order_by, frame)
    }

    fn json_object(&self, w: &mut SqlWriter, kv: &[SqlExpr]) -> Result<(), Refusal> {
        self.json_object_arm(w, kv)
    }

    fn json_array(&self, w: &mut SqlWriter, elements: &[SqlExpr]) -> Result<(), Refusal> {
        self.json_array_arm(w, elements)
    }

    fn json_array_agg(
        &self,
        w: &mut SqlWriter,
        value: &SqlExpr,
        order_keys: &[JsonArrayAggKey],
    ) -> Result<(), Refusal> {
        self.json_array_agg_arm(w, value, order_keys)
    }

    fn format_text(&self, parts: &[DateFmt]) -> Result<String, Refusal> {
        aggregates::format_text(parts)
    }

    /// This database's name for each scalar type, a refusal where it has none.
    fn scalar_type_name(&self, s: Scalar) -> Result<String, Refusal> {
        Ok(match s {
            Scalar::Boolean => "Nullable(Bool)",
            Scalar::Integer => "Nullable(Int32)",
            Scalar::Bigint => "Nullable(Int64)",
            Scalar::Hugeint => "Nullable(Int128)",
            Scalar::Double => "Nullable(Float64)",
            Scalar::Varchar | Scalar::Json | Scalar::TemporalText => "Nullable(String)",
            Scalar::Date => "Nullable(Date32)",
            Scalar::Timestamp | Scalar::Timestamptz => "Nullable(DateTime64(6, 'UTC'))",
            // ClickHouse's Time type is experimental (25.6, behind a setting)
            Scalar::Time => {
                return Err(Refusal::capability(
                    "a time of day: ClickHouse's Time type is experimental",
                ));
            }
            Scalar::DecimalText => {
                return Err(Refusal::illegal_state(format!(
                    "{s} cast reached a dialect without {s} support"
                )));
            }
        }
        .to_owned())
    }

    // ---- DDL

    fn ddl_type(&self, t: &ColumnType) -> Result<String, Refusal> {
        aggregates::ddl_type(t)
    }

    /// ClickHouse's own: `CREATE TEMPORARY TABLE t ENGINE = Memory AS <query>`, a table of the HTTP session -- a
    /// statement's shared relations staged (Java's `tempTableAs`, main's 2026-11-07, measured on 25.8).
    fn temp_table_as(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        ansi::create_temporary_table_as(self, dml, false, "CREATE TEMPORARY TABLE ", " ENGINE = Memory")
    }

    /// `DROP TEMPORARY TABLE`: the plain drop of a name the session holds no temporary table of drops the database's
    /// table of that name (main's PR #81 final review, measured 2026-11-09 on 26.3.60.2).
    fn drop_temporary_table(&self) -> String {
        "DROP TEMPORARY TABLE IF EXISTS ".to_owned()
    }

    /// A table of the database's own is legend-engine's ClickHouse table: `ENGINE = MergeTree ORDER BY tuple()`, a keyed
    /// one sorted by its key (main's register S157); a session's TEMPORARY table says none.
    fn ddl_table_options(&self, ct: &SqlDdl) -> String {
        let SqlDdl::CreateTable { columns, temporary, .. } = ct else {
            return String::new();
        };
        if *temporary {
            return String::new();
        }
        let keys: Vec<String> = columns
            .iter()
            .filter(|c| c.primary_key)
            .map(|c| self.ddl_key_identifier(&c.name, c.declared_quoted))
            .collect();
        format!(
            " ENGINE = MergeTree ORDER BY {}",
            if keys.is_empty() {
                "tuple()".to_owned()
            } else {
                format!("({})", keys.join(", "))
            }
        )
    }

    // ---- values: what the driver hands back

    /// Its JSON_TYPE answers DuckDB's names (a multiIf over JSONType).
    fn json_kind_name(&self, kind: JsonKind) -> Result<String, Refusal> {
        Ok(match kind {
            JsonKind::Object => "OBJECT",
            JsonKind::Array => "ARRAY",
            JsonKind::Null => "NULL",
            JsonKind::String => "VARCHAR",
            JsonKind::Integer => "BIGINT",
            JsonKind::UnsignedInteger => "UBIGINT",
            JsonKind::Float => "DOUBLE",
            JsonKind::Boolean => "BOOLEAN",
        }
        .to_owned())
    }

    /// A DATE is `Date32`; no other type's name is compared here.
    fn typeof_name(&self, scalar: Scalar) -> Result<String, Refusal> {
        if scalar == Scalar::Date {
            return Ok("Date32".to_owned());
        }
        Err(Refusal::capability(format!(
            "a TYPEOF compared with {scalar}'s name reached ClickHouse"
        )))
    }
}

/// `params.get(i)`, refused past the end as Java's list read words it.
fn param_name(params: &[String], i: usize) -> Result<&str, Refusal> {
    params.get(i).map(String::as_str).ok_or_else(|| Refusal {
        class: Refusal::INDEX_OUT_OF_BOUNDS,
        message: format!("Index {i} out of bounds for length {}", params.len()),
    })
}

/// `correlated((SqlSelect) q)` of a subquery known to be a select.
fn correlated_of(q: &SqlQuery) -> Result<bool, Refusal> {
    match q {
        SqlQuery::Select(s) => correlated(s),
        _ => Ok(false),
    }
}

#[cfg(test)]
mod tests;

// ==================================================================
// SqlDialect
// ==================================================================

impl crate::dialect::SqlDialect for ClickHouse {
    /// Java's `hasErf` (main's `ClickHouse.java:145` at `e1ec68ff6f`): ClickHouse writes `erf` itself.
    fn has_erf(&self) -> bool {
        true
    }

    fn passed(&self, query: SqlQuery) -> Result<SqlQuery, Refusal> {
        ansi::passed(self, query)
    }

    fn passed_audited(&self, query: SqlQuery) -> Result<SqlQuery, Refusal> {
        ansi::passed_audited(self, query)
    }

    /// The payload bound as one parameter, split by the database (main's JSON pass, 2026-11-11): its driver writes it
    /// into the statement's text, bounded by the connection's `max_query_size`.
    fn deliver(&self, payload: &crate::dialect::DataPayload) -> Result<SqlSource, Refusal> {
        Ok(payload.bound())
    }

    /// 0 digits of a second (main's ClickHouse.java at 4dfbb5b76, merged 2026-11-23).
    fn timestamp_column_digits(&self) -> i32 {
        0
    }

    /// 9: its DateTime64(9) keeps nanoseconds (main's ClickHouse.java at `2a35b99442`, ruling 7).
    fn finest_timestamp_digits(&self) -> i32 {
        9
    }

    /// None: its errors carry a raise's text (main's ClickHouse.java at 4dfbb5b76, merged 2026-11-23).
    fn raise_read_back(&self) -> Option<crate::dialect::RaiseReadBack> {
        None
    }

    /// None the database must have that a session statement cannot set (main's ClickHouse.java at 4dfbb5b76, merged 2026-11-23).
    fn database_settings(&self) -> Option<crate::dialect::DatabaseSettings> {
        None
    }

    /// It writes each read of a WITH again (main's ClickHouse.java at 4dfbb5b76, merged 2026-11-23).
    fn writes_each_read_of_a_with_again(&self) -> bool {
        true
    }

    fn dialect_name(&self) -> &'static str {
        AnsiSqlRenderer::simple_name(self)
    }

    fn render(&self, query: SqlQuery) -> Result<String, Refusal> {
        AnsiSqlRenderer::render(self, query)
    }

    fn render_inline(&self, query: SqlQuery) -> Result<String, Refusal> {
        ansi::render_inline(self, query)
    }

    fn render_statement(&self, query: SqlQuery) -> Result<RenderedStatement, Refusal> {
        AnsiSqlRenderer::render_statement(self, query)
    }

    fn render_ddl(&self, ddl: &SqlDdl) -> Result<String, Refusal> {
        AnsiSqlRenderer::render_ddl(self, ddl)
    }

    fn render_dml(&self, dml: &SqlDml) -> Result<String, Refusal> {
        AnsiSqlRenderer::render_dml(self, dml)
    }

    fn render_dml_statement(&self, dml: &SqlDml) -> Result<RenderedStatement, Refusal> {
        AnsiSqlRenderer::render_dml_statement(self, dml)
    }

    fn csv_load(&self, load: &SqlDml) -> Result<crate::dialect::CsvLoad, Refusal> {
        AnsiSqlRenderer::csv_load(self, load)
    }

    fn stored_name(&self, name: &str, declared_quoted: bool) -> String {
        AnsiSqlRenderer::stored_name(self, name, declared_quoted)
    }

    fn physical_name(&self, name: &str) -> String {
        AnsiSqlRenderer::physical_name(self, name)
    }

    fn insert_column_name(&self, name: &str, declared_quoted: bool) -> String {
        AnsiSqlRenderer::insert_column_name(self, name, declared_quoted)
    }

    fn reads_stored(&self, t: &ColumnType) -> bool {
        <ClickHouse as AnsiSqlRenderer>::reads_stored(t)
    }

    fn table_name_spelled(&self, name: &str, quoting: NameQuoting) -> String {
        AnsiSqlRenderer::table_name(self, name, quoting)
    }

    /// One assert's statement (up to ~45K characters, measured) parses well under ClickHouse's AST limit; 1.3M
    /// characters fused passed neither the limit nor, raised, the memory (10-12 GB) (`main`'s ClickHouse.java, merged
    /// 2026-11-10).
    fn fused_statement_budget(&self) -> i32 {
        100_000
    }

    /// S20's DOUBLE literal waits on this lane's measurement (an F-row of the edge program, 2026-11-17): the DECIMAL of
    /// its digits (`main`'s Java, merged 2026-11-30).
    fn float_literal_kind(&self) -> &'static str {
        "DECIMAL"
    }

    /// No transactions across statements.
    fn keys_snapshot(&self) -> Result<KeysSnapshot, Refusal> {
        Ok(KeysSnapshot::None)
    }

    /// No column limit documented.
    fn result_column_limit(&self) -> Result<Option<i32>, Refusal> {
        Ok(None)
    }

    /// No native PIVOT: a static pivot is a grouped CASE aggregation, its values discovered first.
    fn needs_static_pivot(&self) -> bool {
        true
    }

    /// Every scalar is Nullable(T); its own names for the same types, a date-time's precision and zone in its name,
    /// a struct a (named) Tuple.
    fn wire_type_name(&self, driver_type_name: Option<&str>) -> String {
        aggregates::wire_type_name(driver_type_name)
    }

    /// A Variant is its JSON text, a String.
    fn delivers_own(&self, label: &SqlType, wire: &str) -> bool {
        matches!(label, SqlType::Scalar(Scalar::Json)) && wire == "VARCHAR"
    }
}
