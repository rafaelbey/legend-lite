// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The base renderer's bodies (Java's `AnsiSqlRenderer`, `core/src/main/java/com/legend/sql/dialect/
//! AnsiSqlRenderer.java`): every hook's default, which a dialect's override reaches as Java's `super.x(...)`, and the
//! base's `final` helpers a dialect's `call` arms name. Each function is Java's method of the same name, its text and
//! its refusals Java's, in Java's order of evaluation.

use crate::java::{big_decimal_plain, column_type_text, output_cols_text, plain, simple_name};
use crate::kinds::{Kinds, Scope};
use crate::passes::StoredReads;
use crate::refusal::{Refusal, arg, tail};
use crate::renderer::{AnsiSqlRenderer, PlanParam};
use crate::rewriter::SqlRewriter;
use crate::statement::{AsText, Bind, Binding, RaiseSite, RenderedStatement, list_text};
use crate::writer::SqlWriter;
use lite_sql::{
    BigDecimal, Bound, Column, ColumnKind, ColumnType, DateFmt, DateFmtPart, DatePart, DeclaredKind, Frame,
    GridReportPart, JoinKind, ListElements, NameQuoting, NullOrder, Offset, Origin, OutputCol, Projection, RaiseKind,
    Reason, Reducer, Scalar, SortKey, SourceUrl, SqlAgg, SqlDdl, SqlDml, SqlExpr, SqlFn, SqlQuery, SqlSelect,
    SqlSource, SqlType, StructField, StructLitField, TypeFact, When,
};
use std::borrow::Cow;

// ==================================================================
// The entry points
// ==================================================================

/// Java's `render(SqlQuery)`: the query after this dialect's passes, written, as text -- a text a caller reads, never a
/// statement a run sends: its raises numbered as a statement's are, the sites dropped (main's raises as sites).
pub fn render<D: AnsiSqlRenderer>(d: &D, query: SqlQuery) -> Result<String, Refusal> {
    collecting(d, false, || write(d, query)?.into_text(), |text, _| Ok(text))
}

/// Java's `renderStatement(SqlQuery)`: the statement with the raise sites its render wrote.
pub fn render_statement<D: AnsiSqlRenderer>(d: &D, query: SqlQuery) -> Result<RenderedStatement, Refusal> {
    collecting_raises(d, || write(d, query)?.into_statement())
}

/// Java's `alone(query, goes, beside)` (main's `e1ec68ff6f`; stage R, T4): `query`'s statement; where it `goes` alone,
/// as this dialect's passes leave it (labeled: Java's `written`), written for a stranger's session
/// ([`AnsiSqlRenderer::any_session`]) and sent `beside` those settings of its request. The question is asked of the
/// written tree with no stranger set, as Java asks it before `forAStranger`; the stranger ends with the text however
/// it ends (Java's `finally`).
pub fn alone<D: AnsiSqlRenderer>(
    d: &D,
    query: SqlQuery,
    goes: impl FnOnce(&mut SqlQuery) -> Result<bool, Refusal>,
    beside: &[(&str, &str)],
) -> Result<RenderedStatement, Refusal> {
    collecting_raises(d, || {
        let mut written = labeled(d, passed(d, query)?)?;
        if !goes(&mut written)? {
            let mut w = SqlWriter::statement();
            d.query(&mut w, &written, 0)?;
            return w.into_statement();
        }
        /// Java's `finally { stranger = null; }`.
        struct Ended<'a>(&'a std::cell::Cell<bool>);
        impl Drop for Ended<'_> {
            fn drop(&mut self) {
                self.0.set(false);
            }
        }
        let stranger = &d.ansi_state().stranger;
        stranger.set(true);
        let _ended = Ended(stranger);
        let mut w = SqlWriter::statement();
        d.query(&mut w, &written, 0)?;
        w.into_statement()?
            .alone(beside.iter().map(|(name, value)| ((*name).to_owned(), (*value).to_owned())).collect())
    })
}

/// Java's `AnsiSqlRenderer.inASessionsZone(e)`: whether `e` is an instant, which each session reads in its own time
/// zone.
pub fn in_a_sessions_zone(e: &SqlExpr) -> bool {
    matches!(e.r#type(), TypeFact::Typed { r#type, .. } if *r#type == SqlType::Scalar(Scalar::Timestamptz))
}

/// Java's `writtenBySessions`: whether a session's settings can say how a value of `type` is written as text, or read
/// from it, on some database -- a date and a time.
fn written_by_sessions(r#type: &SqlType) -> bool {
    matches!(
        r#type,
        SqlType::Scalar(Scalar::Date | Scalar::Timestamp | Scalar::Timestamptz | Scalar::Time)
    )
}

/// The condition of Java's `keptCast` (main's `e1ec68ff6f`): whether the cast of `value` to `target`, in a text any
/// session reads, turns a date or a time into text, or text into one -- then the dialect's `keptTextCast` is asked
/// with the value's type (`Some(from)`; `from` none where the tree holds none); any other cast is written as a
/// statement of a run writes it (`None`). A value that is no value (NULL) is the same text and the same date in every
/// session.
pub fn kept_cast<'a>(value: &'a SqlExpr, target: &SqlType) -> Option<Option<&'a SqlType>> {
    if matches!(value.r#type(), TypeFact::Bottom) {
        return None;
    }
    let from = match value.r#type() {
        TypeFact::Typed { r#type, .. } => Some(r#type),
        _ => None,
    };
    let varchar = SqlType::Scalar(Scalar::Varchar);
    let to_text = *target == varchar;
    let from_text = from == Some(&varchar);
    if *target == SqlType::Scalar(Scalar::Timestamptz)
        || to_text && from.is_none_or(written_by_sessions)
        || (from_text || from.is_none()) && written_by_sessions(target)
    {
        Some(from)
    } else {
        None
    }
}

/// Java's `collectingRaises`: `render`'s statement with the sites of every raise written while it ran -- the outermost
/// render collects, a nested one adds to it.
pub fn collecting_raises<D: AnsiSqlRenderer>(
    d: &D,
    render: impl FnOnce() -> Result<RenderedStatement, Refusal>,
) -> Result<RenderedStatement, Refusal> {
    collecting_sites(d, render, RenderedStatement::raising)
}

/// Java's `collectingSites`: `render`'s answer given the raise sites written while it ran (`attach`) -- the outermost
/// render collects and numbers them 1..k, a nested one adds to the outer's (and attaches nothing). The collection
/// ends with the outermost render, however it ends (Java's `finally`).
pub fn collecting_sites<D: AnsiSqlRenderer, T>(
    d: &D,
    render: impl FnOnce() -> Result<T, Refusal>,
    attach: impl FnOnce(T, Vec<RaiseSite>) -> Result<T, Refusal>,
) -> Result<T, Refusal> {
    collecting(d, true, render, attach)
}

/// [`collecting_sites`]; with `kept` unset the outermost render reads no site (a text's render: `attach` is handed
/// none), so a site's operands are not copied for it -- its number and its content's identity are all a later raise
/// asks of it ([`Sites`]).
fn collecting<D: AnsiSqlRenderer, T>(
    d: &D,
    kept: bool,
    render: impl FnOnce() -> Result<T, Refusal>,
    attach: impl FnOnce(T, Vec<RaiseSite>) -> Result<T, Refusal>,
) -> Result<T, Refusal> {
    let state = &d.ansi_state().raise_sites;
    if state.borrow().is_some() {
        return render();
    }
    /// Java's `finally { raiseSites = null; }`: the outermost render's collection ended on every path.
    struct Ended<'a>(&'a std::cell::RefCell<Option<Sites>>);
    impl Drop for Ended<'_> {
        fn drop(&mut self) {
            *self.0.borrow_mut() = None;
        }
    }
    *state.borrow_mut() = Some(Sites::new(kept));
    let _ended = Ended(state);
    let out = render()?;
    // (the sites handed over, not copied: the collection ends here)
    let written = state.borrow_mut().take().map(|s| s.held).unwrap_or_default();
    attach(out, written)
}

/// [`collecting`] for a unit test: `render`'s answer and the sites the collection held.
#[cfg(test)]
pub(crate) fn collecting_for_test<D: AnsiSqlRenderer, T>(
    d: &D,
    kept: bool,
    render: impl FnOnce() -> Result<T, Refusal>,
) -> Result<(T, Vec<RaiseSite>), Refusal> {
    collecting(d, kept, || render().map(|t| (t, Vec::new())), |(t, _), sites| Ok((t, sites)))
}

/// The raise sites of the render under way (Java's `raiseSites`, a list scanned by `equals` for each raise: the work
/// of a statement of n raises whose operands nest is n scans of n deep comparisons, MEASURED on main as 4.2 s at
/// 1,000 nested PARSE_INTs at MongoDb and 291 s at 4,097 on a stack that holds them; docs/rust-port/SQL_FUZZ.md,
/// round 6). Here a raise is found by its kind and its operands' identity
/// ([`crate::common_subexpressions::content_identity`]: one read of the operands), and
/// - where the sites are a statement's (`kept`), a site holds its operands, as the statement will, and a raise of
///   one identity is held to `==` with them: the answer is the scan's, exactly;
/// - where they are dropped with the render (a text's), a site holds no operands -- a copy a level of a nest was the
///   square of the nest in memory (MEASURED: 3,128 MiB at 4,097 levels) -- and one identity is one site: two unequal
///   operand lists share one with a chance of about 2^-128 a pair, as `CommonSubexpressions`' memo of selects. In a
///   unit test and under `LITE_CSE_VERIFY` the first [`SITES_VERIFIED`] sites keep their operands and every raise is
///   held to the scan's answer over them (a statement's sites too).
#[derive(Debug)]
pub(crate) struct Sites {
    kept: bool,
    /// the sites as written, numbered from 1 (`kept`); none otherwise
    held: Vec<RaiseSite>,
    /// how many sites were written
    count: usize,
    /// by kind and operands' identity: the numbers of the sites of that content (one, but for a collision `==` tells)
    by_content: std::collections::HashMap<(RaiseKind, u128), Vec<i32>>,
    /// the first sites' operands where they are not kept, for the check
    verified: Vec<(i32, RaiseKind, Vec<SqlExpr>)>,
}

/// The sites of a text's render whose operands are kept for the check.
const SITES_VERIFIED: usize = 64;

impl Sites {
    fn new(kept: bool) -> Sites {
        Sites {
            kept,
            held: Vec::new(),
            count: 0,
            by_content: std::collections::HashMap::new(),
            verified: Vec::new(),
        }
    }

    /// The number of the site of `kind` and `operands`: the one an identical raise already holds, or the next.
    fn number(&mut self, kind: RaiseKind, operands: &[SqlExpr]) -> Result<i32, Refusal> {
        let key = (kind, crate::common_subexpressions::content_identity(operands));
        let held = match self.by_content.get(&key) {
            None => None,
            Some(numbers) if self.kept => numbers
                .iter()
                .copied()
                .find(|n| self.held[(*n - 1) as usize].operands == operands),
            Some(numbers) => numbers.first().copied(),
        };
        if crate::common_subexpressions::verifying() {
            let scanned = if self.kept {
                let first = &self.held[..self.held.len().min(SITES_VERIFIED)];
                first.iter().find(|h| h.kind == kind && h.operands == operands).map(|h| h.n)
            } else {
                self.verified.iter().find(|(_, k, o)| *k == kind && o == operands).map(|(n, _, _)| *n)
            };
            let among = held.filter(|n| (*n as usize) <= SITES_VERIFIED);
            assert!(
                scanned == among,
                "a raise site's identity and its content disagree: {kind} {operands:?}: the scan finds {scanned:?}, the identity {held:?}"
            );
        }
        if let Some(n) = held {
            return Ok(n);
        }
        let n = i32::try_from(self.count + 1)
            .map_err(|_| Refusal::illegal_state("a statement of too many raise sites"))?;
        if self.kept {
            self.held.push(RaiseSite::new(n, kind, operands.to_vec())?);
        } else {
            // (the constructor's checks, as the site kept would have met them)
            RaiseSite::new(n, kind, Vec::new())?;
            if crate::common_subexpressions::verifying() && self.verified.len() < SITES_VERIFIED {
                self.verified.push((n, kind, operands.to_vec()));
            }
        }
        self.count += 1;
        self.by_content.entry(key).or_default().push(n);
        Ok(n)
    }
}

/// Java's `site`: `kind`'s raise with `operands` as a SITE of the statement under way -- the user's own message where it
/// is a fail, else the token `LG#<n>` of its site (the next one, or the one an identical raise of the statement
/// already holds), recorded with its kind and its operands. A raise written outside a statement's render has no table
/// to declare it, refused by name.
pub fn site<D: AnsiSqlRenderer>(d: &D, kind: RaiseKind, operands: &[SqlExpr]) -> Result<SqlExpr, Refusal> {
    if kind == RaiseKind::UserFail {
        // the user's own message, its one operand (Java's operands().get(0))
        return arg(operands, 0).cloned();
    }
    // main's `sent(site)` at e1ec68ff6f writes each count of a kind that counts behind the token: not written yet
    crate::refusal::counts_not_written(kind, operands.len())?;
    let mut state = d.ansi_state().raise_sites.borrow_mut();
    let Some(sites) = state.as_mut() else {
        return Err(Refusal::illegal_state(format!(
            "a raise of {kind} written outside a statement's render: no statement's site table declares it ({})",
            d.simple_name()
        )));
    };
    // the same raise written again in the statement (a guard a dialect writes twice, a CASE copied): its one site,
    // said once
    let n = sites.number(kind, operands)?;
    Ok(crate::build::string_lit(&RaiseKind::token(n)))
}

/// Java's `raised`: an `ERROR` call's raise message (a `RaiseText`) made the text this dialect writes
/// (`raise_message`); any other call's arguments as they are. Every dialect's raise then writes that text through its
/// own mechanism, unchanged.
pub fn raised<'a, D: AnsiSqlRenderer>(d: &D, r#fn: SqlFn, args: &'a [SqlExpr]) -> Result<Cow<'a, [SqlExpr]>, Refusal> {
    if r#fn != SqlFn::Error {
        return Ok(Cow::Borrowed(args));
    }
    let Some(SqlExpr::RaiseText { kind, operands, among }) = args.first() else {
        return Ok(Cow::Borrowed(args));
    };
    crate::refusal::among_not_written(among)?;
    let mut out = args.to_vec();
    out[0] = d.raise_message(*kind, operands)?;
    Ok(Cow::Owned(out))
}

/// Java's `judged`: whether a cast is the judge's (`JUDGE`, or `JUDGE_NANOS` where a compared value carries a digit past
/// the microsecond).
pub fn judged(reason: Reason) -> bool {
    matches!(reason, Reason::Judge | Reason::JudgeNanos)
}

/// Java's base `judgesAsHeld` (register S399): the judge's instant (`TIMESTAMP`) of a value the database already types
/// as a date-time, compared as the database holds it, every digit it holds, never cast.
pub fn judges_as_held(value: &SqlExpr, target: &SqlType, reason: Reason) -> bool {
    *target == SqlType::Scalar(Scalar::Timestamp)
        && judged(reason)
        && matches!(
            value.r#type(),
            TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Timestamp),
                ..
            }
        )
}

/// Java's `judgedText` (register S399): the judge's instant of a date-time written as its text `v` -- `read`, the
/// database's date-time of it, which holds `kept` digits of a second; a text with a nonzero digit past them refused by
/// the database by name, JUDGED_INSTANT_NOT_HELD (`past`: this dialect's match of `digit_past`), never cut, never
/// rounded. NULL stays NULL.
pub fn judged_text<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    v: &SqlExpr,
    kept: i64,
    past: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
    read: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
) -> Result<(), Refusal> {
    w.append("(CASE WHEN ")
        .expr(d, v, 4)?
        .append(" IS NULL THEN NULL WHEN ");
    past(w)?;
    w.append(" THEN ");
    judged_raise(d, w, kept)?;
    w.append(" ELSE ");
    read(w)?;
    w.append(" END)");
    Ok(())
}

/// Java's `judgedRaise`: the raise of a date-time's text with a nonzero digit past the `kept` ones the database reads,
/// JUDGED_INSTANT_NOT_HELD, its facts the database and the digits, typed as the instant.
pub fn judged_raise<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, kept: i64) -> Result<(), Refusal> {
    let raise = crate::build::call(
        SqlFn::Error,
        vec![SqlExpr::RaiseText {
            kind: RaiseKind::JudgedInstantNotHeld,
            operands: vec![crate::build::string_lit(d.product()), crate::build::int_lit(kept)],
            among: Default::default(),
        }],
    );
    d.raise_as(w, &raise, &SqlType::Scalar(Scalar::Timestamp))
}

/// Java's `judgedRangeRaise`: the raise of a date-time compared to the nanosecond outside the days `first` to `last` the
/// database holds to the nanosecond, JUDGED_INSTANT_NOT_HELD, its facts the database and the two days.
pub fn judged_range_raise<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    first: &str,
    last: &str,
) -> Result<(), Refusal> {
    let raise = crate::build::call(
        SqlFn::Error,
        vec![SqlExpr::RaiseText {
            kind: RaiseKind::JudgedInstantNotHeld,
            operands: vec![
                crate::build::string_lit(d.product()),
                crate::build::string_lit(first),
                crate::build::string_lit(last),
            ],
            among: Default::default(),
        }],
    );
    d.raise_as(w, &raise, &SqlType::Scalar(Scalar::Timestamp))
}

/// Java's `digitPast`: the pattern of a date-time's text with a nonzero digit of a second past its `kept`th -- a point,
/// the kept digits, then any digits ending in a nonzero one.
pub fn digit_past(kept: i64) -> String {
    format!("[.][0-9]{{{kept}}}[0-9]*[1-9]")
}

/// Java's `raiseArgs`: a raise's arguments as a dialect's own raise helper takes them -- `kind`'s text as this dialect
/// writes it (`raise_message`). For a raise a dialect writes itself, outside a planned `ERROR` call.
pub fn raise_args<D: AnsiSqlRenderer>(d: &D, kind: RaiseKind, operands: &[SqlExpr]) -> Result<Vec<SqlExpr>, Refusal> {
    Ok(vec![d.raise_message(kind, operands)?])
}

/// Java's `renderInline`: this dialect's own `render`, in the single-line mode `inline` writes a subquery in.
pub fn render_inline<D: AnsiSqlRenderer>(d: &D, query: SqlQuery) -> Result<String, Refusal> {
    let previous = d.ansi_state().inline.replace(true);
    let rendered = d.render(query);
    d.ansi_state().inline.set(previous);
    rendered
}

/// The query after this dialect's passes, its result's columns labeled, written.
fn write<D: AnsiSqlRenderer>(d: &D, query: SqlQuery) -> Result<SqlWriter, Refusal> {
    let q = labeled(d, passed(d, query)?)?;
    let mut w = SqlWriter::statement();
    d.query(&mut w, &q, 0)?;
    Ok(w)
}

/// The query after this dialect's passes (Java's `passed`): each pass of `render_passes` in its order, a pass whose
/// [`Scope`] names no kind of node the tree holds not run (the pre-scan, [`crate::kinds`]: such a pass hands every
/// node back, so not running it answers the same tree and the same refusals in the same order).
pub fn passed<D: AnsiSqlRenderer>(d: &D, query: SqlQuery) -> Result<SqlQuery, Refusal> {
    let mut q = query;
    // (the shared lists the walks rewrite are remembered for these passes alone: `rewriter::shared_args`)
    struct Reshared;
    impl Drop for Reshared {
        fn drop(&mut self) {
            crate::rewriter::reshared_cleared();
        }
    }
    let _reshared = Reshared;
    let made = crate::rewriter::shared_arms_so_far();
    // the tree's kinds, scanned when a scope first asks and again after a pass that may have written nodes
    let mut kinds: Option<Kinds> = None;
    let passes = render_passes(d);
    // a shared list of arms is held to its bound by every pass's walk but those of a dialect's passes up to its
    // CommonSubexpressions (`rewriter::walks_bound`)
    let mut binds_ahead = passes.iter().filter(|p| p.name() == BINDS).count();
    let mut walks = crate::rewriter::walks_bound(binds_ahead == 0);
    for mut pass in passes {
        let binds = binds_ahead > 0 && pass.name() == BINDS;
        match pass.scope() {
            Scope::Never => {}
            Scope::Always => {
                q = pass.rewrite_root(q)?;
                kinds = None;
            }
            Scope::Kinds(acts_on) => {
                if kinds.get_or_insert_with(|| Kinds::of(&q)).meets(&acts_on) {
                    q = pass.rewrite_root(q)?;
                    kinds = None;
                }
            }
            Scope::Walk(acts_on) => {
                if kinds.get_or_insert_with(|| Kinds::of(&q)).meets(&acts_on) && pass.walk_root(&mut q)? {
                    kinds = None;
                }
            }
            Scope::WalkAlways => {
                if pass.walk_root(&mut q)? {
                    kinds = None;
                }
            }
            Scope::Root(acts_on) => {
                if acts_on(&q) {
                    q = pass.rewrite_root(q)?;
                    kinds = None;
                }
            }
        }
        if binds {
            binds_ahead -= 1;
            if binds_ahead == 0 {
                drop(walks);
                walks = crate::rewriter::walks_bound(true);
            }
        }
    }
    drop(walks);
    crate::rewriter::shared_arms_bound(&mut q, made)?;
    Ok(q)
}

/// The name of the pass that binds a repeated subexpression to a name (`common_subexpressions`).
const BINDS: &str = "CommonSubexpressions";

/// [`passed`] with EVERY pass run (Java's own pipeline), the pre-scan audited as it goes (the differential's
/// `a_pass_out_of_scope_does_nothing`): a pass `passed` would not run is run over a copy and must hand the copy back
/// as it was and refuse nothing; a plain walk that answers "the same tree" must have left it as it was; the scan must
/// hold every kind a recording walk is handed. A broken claim is an `IllegalStateException` naming the pass.
#[doc(hidden)]
pub fn passed_audited<D: AnsiSqlRenderer>(d: &D, query: SqlQuery) -> Result<SqlQuery, Refusal> {
    fn broken(pass: &dyn SqlRewriter, what: &str) -> Refusal {
        Refusal::illegal_state(format!("PRE-SCAN AUDIT: {} {what}", pass.name()))
    }
    /// Equal, a NaN equal to itself (the trees' own `==` tells a NaN literal from itself).
    fn same(a: &SqlQuery, b: &SqlQuery) -> bool {
        a == b || format!("{a:?}") == format!("{b:?}")
    }
    let mut q = query;
    let made = crate::rewriter::shared_arms_so_far();
    {
        let mut handed = crate::kinds::Handed(Kinds::NONE);
        let mut copy = q.clone();
        crate::rewriter::rewrite_mut(&mut handed, &mut copy)?;
        if !Kinds::of(&q).holds(&handed.0) {
            return Err(broken(&handed, "was handed a kind of node the scan does not hold"));
        }
    }
    let passes = render_passes(d);
    let mut binds_ahead = passes.iter().filter(|p| p.name() == BINDS).count();
    let mut walks = crate::rewriter::walks_bound(binds_ahead == 0);
    for mut pass in passes {
        if binds_ahead > 0 && pass.name() == BINDS {
            // (this pass still walks unbound; the next ones not)
            binds_ahead -= 1;
        } else if binds_ahead == 0 {
            drop(walks);
            walks = crate::rewriter::walks_bound(true);
        }
        let kinds = Kinds::of(&q);
        let runs = match pass.scope() {
            Scope::Never => false,
            Scope::Always | Scope::WalkAlways => true,
            Scope::Kinds(acts_on) | Scope::Walk(acts_on) => kinds.meets(&acts_on),
            Scope::Root(acts_on) => acts_on(&q),
        };
        if !runs {
            match pass.rewrite_root(q.clone()) {
                Ok(after) if same(&after, &q) => {}
                Ok(_) => return Err(broken(pass.as_ref(), "is out of scope and rewrote the tree")),
                Err(r) => {
                    return Err(broken(
                        pass.as_ref(),
                        &format!("is out of scope and refused: {}", r.message),
                    ));
                }
            }
            continue;
        }
        if matches!(pass.scope(), Scope::Walk(_) | Scope::WalkAlways) {
            let before = q.clone();
            if !pass.walk_root(&mut q)? && !same(&before, &q) {
                return Err(broken(pass.as_ref(), "answered the same tree and left another"));
            }
        } else {
            q = pass.rewrite_root(q)?;
        }
    }
    drop(walks);
    crate::rewriter::shared_arms_bound(&mut q, made)?;
    Ok(q)
}

/// What `render` runs (Java's `renderPasses`, main's at `f9d7c7c530`): the texts first -- a DateTime's text, the
/// judges' canon of a timestamp, a joined cell's text and a lone cell's -- then the dialect's `passes`, then the stored
/// reads last.
pub fn render_passes<D: AnsiSqlRenderer>(d: &D) -> Vec<Box<dyn SqlRewriter>> {
    // (the compatibility edge's spelling passes, Java's `spellingPasses()` hook run before every other: gone on main,
    // `27896bd5f9`, merged 2026-12-02 -- no dialect rewrites the tree for an audience)
    // (the list sized once: the dialect's passes are made first, run where they were -- making a pass reads and
    // changes nothing)
    let own = d.passes();
    let mut ps: Vec<Box<dyn SqlRewriter>> = Vec::with_capacity(own.len() + 5);
    ps.extend::<[Box<dyn SqlRewriter>; 4]>([
        Box::new(crate::texts::DateTimeTextExpansion),
        Box::new(crate::texts::DateTimeCanonTextExpansion),
        Box::new(crate::texts::CellTextsExpansion::default()),
        Box::new(crate::texts::CellTextsRest),
    ]);
    // (FloatShortestText.Expansion: gone on main, `3a77e88968`, merged 2026-12-02 -- legend-pure's print of a Float is
    // Java's at a last step, at the edge; no SQL composes it)
    ps.extend(own);
    ps.push(Box::new(StoredReads::new(D::reads_stored)));
    ps
}

// (`raw`, a raw statement as written, the tests' harness's DuckDB and Postgres translating legend-engine's H2 text:
// gone 2026-12-08 with main's SqlDialect.raw, #153 `85546560c6`, and src/raw_sql.rs; the owner's ruling 54)

/// A HUGEINT-fact integer literal: bare.
pub fn huge_int_literal(v: &BigDecimal) -> String {
    big_decimal_plain(v.as_str())
}

/// The read of a column whose stored type `reads_stored` names: base, as text.
pub fn stored_read<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    column: &Column,
    stored: &ColumnType,
) -> Result<(), Refusal> {
    if reads_as_text(stored) {
        w.append("CAST(")
            .expr(d, &SqlExpr::Column(column.clone()), 0)?
            .append(" AS ");
        let t = cast_type_name(d, &SqlType::Scalar(Scalar::Varchar))?;
        w.append(&t).append(")");
        return Ok(());
    }
    Err(Refusal::capability(format!(
        "this dialect reads a column stored as {} as the database holds it: a stored read of it is a pass defect",
        column_type_text(stored)
    )))
}

/// Java's `starsAsSourceColumns`: `s`'s projections with each star over `alias` spelled as the source's own columns
/// (`outputs`; an empty projection list is a star), for a dialect that puts helper columns beside a source under its
/// alias (a counted MODE's counts, a quantile's ranks: MariaDB's, MySQL's and BigQuery's). A star with exceptions over
/// that source is refused, naming `product`.
pub fn stars_as_source_columns(
    s: &SqlSelect,
    outputs: &[OutputCol],
    alias: &str,
    product: &str,
) -> Result<Vec<Projection>, Refusal> {
    let star = [Projection {
        expr: SqlExpr::Star {
            table: None,
            r#type: TypeFact::Unknown,
        },
        alias: None,
        out: None,
    }];
    let projections: &[Projection] = if s.projections.is_empty() {
        &star
    } else {
        &s.projections
    };
    let mut spelled = Vec::with_capacity(projections.len());
    for p in projections {
        match &p.expr {
            SqlExpr::Star { table, .. } if table.as_deref().is_none_or(|t| t == alias) => {
                for oc in outputs {
                    let read = SqlExpr::Column(column_of(Some(alias), oc));
                    spelled.push(crate::build::projection(read, Some(oc.name.clone()), Some(oc.clone()))?);
                }
            }
            SqlExpr::StarExcept { table, .. } if table.as_deref().is_none_or(|t| t == alias) => {
                return Err(Refusal::capability(format!(
                    "a star with exceptions over a source with helper columns beside it reached {product}"
                )));
            }
            _ => spelled.push(p.clone()),
        }
    }
    Ok(spelled)
}

/// A type Pure cannot name: a Pure String, read as text on every dialect.
pub fn reads_as_text(t: &ColumnType) -> bool {
    matches!(
        t,
        ColumnType::Plain {
            kind: ColumnKind::Other | ColumnKind::Distinct
        }
    )
}

// ==================================================================
// Queries and clause assembly
// ==================================================================

pub fn query<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, q: &SqlQuery, depth: usize) -> Result<(), Refusal> {
    match q {
        SqlQuery::With(with) => {
            w.append(if with.recursive { "WITH RECURSIVE " } else { "WITH " });
            for (i, c) in with.ctes.iter().enumerate() {
                if i > 0 {
                    w.append(", ");
                }
                let head = d.cte_name(&c.name) + &d.cte_as(c);
                w.append(&head);
                d.query(w, &c.query, depth + 1)?;
                w.push(')');
            }
            d.nl(w, depth);
            d.query(w, &with.body, depth)
        }
        SqlQuery::Select(s) => d.select(w, s, depth),
        SqlQuery::Union(u) => {
            let op = if u.all { "UNION ALL" } else { "UNION" };
            for (i, b) in u.branches.iter().enumerate() {
                if i > 0 {
                    d.nl(w, depth);
                    w.append(op);
                    d.nl(w, depth);
                }
                d.query(w, b, depth)?;
            }
            Ok(())
        }
    }
}

pub fn select<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, s: &SqlSelect, depth: usize) -> Result<(), Refusal> {
    if s.qualify.is_some() && !d.supports_qualify() {
        return Err(Refusal::illegal_state(
            "QUALIFY reached a writer without QUALIFY support — the QualifyToSubselect pass must run",
        ));
    }
    w.append("SELECT ");
    if s.distinct {
        w.append("DISTINCT ");
    }
    if s.projections.is_empty() {
        w.append("*");
    } else {
        d.projections(w, &s.projections)?;
    }
    if !matches!(s.from, SqlSource::Dual) {
        d.nl(w, depth);
        w.append("FROM ");
        d.source(w, &s.from, depth)?;
    }
    if let Some(wh) = &s.r#where {
        d.nl(w, depth);
        w.append("WHERE ");
        d.condition(w, wh)?;
    }
    if !s.group_by.is_empty() {
        d.nl(w, depth);
        w.append("GROUP BY ");
        d.group_by_keys(w, s)?;
    }
    if let Some(h) = &s.having {
        d.nl(w, depth);
        w.append("HAVING ");
        d.condition(w, h)?;
    }
    if s.qualify.is_some() {
        d.append_qualify(w, s, depth)?;
    }
    if !s.order_by.is_empty() {
        d.nl(w, depth);
        w.append("ORDER BY ");
        d.order_by_keys(w, s)?;
    }
    if let Some(limit) = s.limit {
        d.nl(w, depth);
        w.append("LIMIT ").append_long(limit);
    }
    if let Some(offset) = s.offset {
        d.nl(w, depth);
        w.append("OFFSET ").append_long(offset);
    }
    Ok(())
}

/// A `sourceUrl` as a complete SELECT, by its location's scheme (Java's `sourceUrl(SqlWriter, String)`): no ANSI
/// spelling exists -- the base is a capability statement.
pub fn source_url(url: &str) -> Result<(), Refusal> {
    Err(Refusal::capability(format!(
        "sourceUrl reached a dialect without an external-source encoding: {url}"
    )))
}

/// `u` as a complete SELECT (Java's `sourceUrl(SqlWriter, SourceUrl)`): a `data:` payload only where this dialect
/// reads it itself (an override), refused as unread everywhere else; any other location by its scheme.
pub fn source_url_source<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, u: &SourceUrl) -> Result<(), Refusal> {
    refuse_unread(&u.url)?;
    d.source_url(w, &u.url)
}

/// `u`'s element column, each element's JSON (Java's `payloadColumn`).
pub fn payload_column(u: &SourceUrl) -> Result<&OutputCol, Refusal> {
    u.outputs.iter().find(|o| o.name != SourceUrl::PLACE).ok_or_else(|| {
        Refusal::illegal_state(format!(
            "a data: source with no element column: {}",
            output_cols_text(&u.outputs)
        ))
    })
}

/// `u`'s place column, a frame's record's place (Java's `placeColumn`).
pub fn place_column(u: &SourceUrl) -> Result<&OutputCol, Refusal> {
    u.outputs.iter().find(|o| o.name == SourceUrl::PLACE).ok_or_else(|| {
        Refusal::illegal_state(format!(
            "a frame's data: source with no place column: {}",
            output_cols_text(&u.outputs)
        ))
    })
}

/// `u`'s payload -- one JSON array -- as the placeholder's bound value (Java's `bindPayload`): a plan value the runner
/// binds as its text, never written into the statement.
pub fn bind_payload(w: &mut SqlWriter, u: &SourceUrl) -> Result<(), Refusal> {
    let comma = u.url.find(',');
    let (true, Some(comma)) = (u.url.starts_with("data:"), comma) else {
        return Err(Refusal::illegal_state(format!(
            "a bound payload is a data: source's: {}",
            u.url
        )));
    };
    if SourceUrl::names_by_digest(&u.url) {
        return Err(Refusal::illegal_state(format!(
            "a payload named by its digest reached a render ({}): a plan's typed tree is carried, never rendered again; \
             its statement was written at planning",
            u.url
        )));
    }
    w.bind(Bind {
        parameter: String::new(),
        binding: Binding::Payload {
            json: u.url[comma + 1..].to_owned(),
        },
    });
    Ok(())
}

/// A `data:` source reaching a render is a planner defect, refused by name the same on every database (Java's
/// `refuseUnread`): every road reads it as its dialect delivers it.
pub fn refuse_unread(url: &str) -> Result<(), Refusal> {
    if url.starts_with("data:") {
        let units: Vec<u16> = url.encode_utf16().collect();
        let shown = if units.len() > 120 {
            format!("{}...", String::from_utf16_lossy(&units[..120]))
        } else {
            url.to_owned()
        };
        return Err(Refusal::illegal_state(format!(
            "the data: source '{shown}' reached a render unread: a planned statement reads it as its dialect delivers \
             it (planner.DataSources)"
        )));
    }
    Ok(())
}

pub fn append_qualify<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    s: &SqlSelect,
    depth: usize,
) -> Result<(), Refusal> {
    let _ = (d, w, s, depth);
    Err(Refusal::capability("QUALIFY reached a dialect without native support"))
}

/// A column reference, qualified by its source's alias when it has one.
pub fn column_ref<D: AnsiSqlRenderer>(d: &D, c: &Column) -> Result<String, Refusal> {
    Ok(match &c.table {
        None => d.column_name(c)?,
        Some(t) => {
            let mut out = d.alias_ident(t);
            let name = d.column_name(c)?;
            out.reserve(name.len() + 1);
            out.push('.');
            out.push_str(&name);
            out
        }
    })
}

pub fn projection<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, p: &Projection) -> Result<(), Refusal> {
    d.projection_value(w, p)?;
    if let Some(out) = &p.out
        && out.origin == Origin::PerKey
    {
        w.append(" AS ");
        return d.per_key_name(w, &out.name);
    }
    if let Some(alias) = &p.alias {
        let a = d.alias_ident(alias);
        w.append(" AS ").append(&a);
        return Ok(());
    }
    if let Some(label) = d.implicit_label(p)? {
        w.append(" AS ").append(&label);
    }
    Ok(())
}

/// A projection's value, before its label: a NULL under a typed slot spells its type.
pub fn projection_value<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, p: &Projection) -> Result<(), Refusal> {
    if let (SqlExpr::NullLit { .. }, Some(out)) = (&p.expr, &p.out)
        && typed_null_slot(&out.r#type)
    {
        let t = cast_type_name(d, &out.r#type)?;
        w.append("CAST(NULL AS ").append(&t).append(")");
        return Ok(());
    }
    d.expr(w, &p.expr, 0)
}

/// A select's projections, a run of per-key projections one per-key region written last.
pub fn projections<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, ps: &[Projection]) -> Result<(), Refusal> {
    projections_with(w, ps, &|w, i| d.projection(w, &ps[i]))
}

/// `projections`, each projection written by `each` from its position (Java's two-argument overload).
pub fn projections_with(
    w: &mut SqlWriter,
    ps: &[Projection],
    each: &dyn Fn(&mut SqlWriter, usize) -> Result<(), Refusal>,
) -> Result<(), Refusal> {
    let at: Vec<usize> = (0..ps.len()).collect();
    let Some(run) = ps.iter().position(per_key) else {
        w.join(&at, ", ", |w, i| each(w, *i))?;
        return Ok(());
    };
    for p in &ps[run..] {
        if !per_key(p) {
            return Err(Refusal::illegal_state(format!(
                "a per-key projection run is followed by '{}': the run is written last, after the select's other \
                 projections",
                p.alias.as_deref().unwrap_or("null")
            )));
        }
    }
    let (fixed, keyed) = at.split_at(run);
    w.join(fixed, ", ", |w, i| each(w, *i))?;
    w.region(
        if fixed.is_empty() { "" } else { ", " },
        ", ",
        if fixed.is_empty() { None } else { Some("") },
        |w| w.join(keyed, ", ", |w, i| each(w, *i)).map(|_| ()),
    )?;
    Ok(())
}

fn per_key(p: &Projection) -> bool {
    p.out.as_ref().is_some_and(|o| o.origin == Origin::PerKey)
}

/// What every per-key name starts with ([`per_key_name`]); a dialect that asks whether a label could be one reads it
/// here (Java's `PER_KEY_PREFIX`, main's #150: DuckDB's ORDER BY by name, the re-audit of lean SQL on DuckDB).
pub const PER_KEY_PREFIX: &str = "_pk";

/// A per-key name: delimited, the key's position written into it by the runner after its [`PER_KEY_PREFIX`], its body
/// as the dialect's `delimited_body` escapes it.
pub fn per_key_name<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, stem: &str) -> Result<(), Refusal> {
    let q = d.lexicon().quote_char().to_string();
    w.append(&format!("{q}{PER_KEY_PREFIX}")).counter()?;
    let rest = d.delimited_body(&format!("_{stem}")).into_owned() + &q;
    w.append(&rest);
    Ok(())
}

/// `s`'s ORDER BY keys, written (Java's `orderByKeys`, main's #150): each its expression, by the dialect's `sort_key`.
pub fn order_by_keys<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, s: &SqlSelect) -> Result<(), Refusal> {
    w.join(&s.order_by, ", ", |w, k| d.sort_key(w, k))?;
    Ok(())
}

/// The label an alias-less projection spells: a stored read keeps its column's own label.
pub fn implicit_label<D: AnsiSqlRenderer>(d: &D, p: &Projection) -> Result<Option<String>, Refusal> {
    Ok(match &p.expr {
        SqlExpr::StoredRead { column, .. } => Some(d.column_name(column)?),
        _ => None,
    })
}

/// The scalar slot types a typed NULL spells.
fn typed_null_slot(t: &SqlType) -> bool {
    matches!(
        t,
        SqlType::Scalar(
            Scalar::Boolean
                | Scalar::Integer
                | Scalar::Bigint
                | Scalar::Hugeint
                | Scalar::Double
                | Scalar::Varchar
                | Scalar::Date
                | Scalar::Timestamp
                | Scalar::Timestamptz
        )
    )
}

pub fn sort_key<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, k: &SortKey) -> Result<(), Refusal> {
    w.expr(d, &k.expr, 0)?.append(if k.ascending { "" } else { " DESC" });
    w.append(match k.null_order {
        Some(NullOrder::NullsFirst) => " NULLS FIRST",
        Some(NullOrder::NullsLast) => " NULLS LAST",
        // a bare key: the engine's one null placement, NULL IS LARGEST
        None if k.ascending => " NULLS LAST",
        None => " NULLS FIRST",
    });
    Ok(())
}

// ==================================================================
// Sources
// ==================================================================

pub fn source<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, src: &SqlSource, depth: usize) -> Result<(), Refusal> {
    match src {
        SqlSource::Dual => Err(Refusal::illegal_state(
            "Dual renders as FROM-clause omission — caller bug",
        )),
        SqlSource::Table {
            name,
            alias,
            call,
            quoting,
            ..
        } => {
            let t = d.table_name(name, *quoting);
            w.append(&t).append(if *call { "()" } else { "" });
            let a = d.alias_ident(alias);
            w.append(" AS ").append(&a);
            Ok(())
        }
        SqlSource::Cte { name, alias, .. } => {
            let text = format!("{} AS {}", d.cte_name(name), d.alias_ident(alias));
            w.append(&text);
            Ok(())
        }
        SqlSource::Subselect { inner, alias, .. } => d.subselect_source(w, inner, alias, depth),
        // a list's elements with their places (main's #179, merged 2026-12-16 at `5947f98e7b`): each dialect's own form
        SqlSource::ListElements(le) => d.list_elements_source(w, le),
        // a payload's digest (main's Values.payload, b1f4359b8): renderers read no part of it
        SqlSource::Values {
            rows,
            columns,
            alias,
            outputs,
            ..
        } => d.values_source(w, rows, columns, alias, outputs),
        // a raw read as written, on every database (main's Phase 6 B4 (ii); since the merge of main at 2a35b99442 no
        // dialect translates the text it was written for: main's SqlDialect.raw and the tests' harness's DuckDB and
        // Postgres went, #153 `85546560c6`, the owner's ruling 54)
        SqlSource::RawSql { sql, alias, .. } => {
            let a = d.alias_ident(alias);
            w.append("(").append(sql).append(") AS ").append(&a);
            Ok(())
        }
        // a raw grid's report (main's S3c, 2026-10-30): where it is written is the dialect's
        SqlSource::GridReport { grid, part, alias, .. } => {
            w.append("(");
            grid_report(d, w, grid, *part)?;
            let a = d.alias_ident(alias);
            w.append(") AS ").append(&a);
            Ok(())
        }
        SqlSource::Catalog { alias, .. } => {
            w.append("(");
            d.catalog(w, src)?;
            let a = d.alias_ident(alias);
            w.append(") AS ").append(&a);
            Ok(())
        }
        // a live source's location a bound pointer, a data: payload its dialect's own read (main's L6 and JSON pass)
        SqlSource::SourceUrl(u) => {
            w.append("(");
            d.nl(w, depth + 1);
            d.source_url_source(w, u)?;
            d.nl(w, depth);
            let a = d.alias_ident(&u.alias);
            w.append(") AS ").append(&a);
            Ok(())
        }
        SqlSource::Pivot { .. } => d.pivot_source(w, src, depth),
        SqlSource::Join {
            left, right, kind, on, ..
        } => {
            d.source(w, left, depth)?;
            d.nl(w, depth);
            let keyword = d.join_keyword(*kind)?;
            w.append(&keyword).append(" ");
            d.source(w, right, depth)?;
            if let Some(on) = on {
                let condition = d.join_condition(*kind, on);
                w.append(" ON ");
                d.condition(w, &condition)?;
            }
            Ok(())
        }
    }
}

pub fn subselect_source<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    inner: &SqlQuery,
    alias: &str,
    depth: usize,
) -> Result<(), Refusal> {
    w.append("(");
    d.nl(w, depth + 1);
    d.query(w, inner, depth + 1)?;
    d.nl(w, depth);
    let a = d.alias_ident(alias);
    w.append(") AS ").append(&a);
    Ok(())
}

/// A list LITERAL's elements with their places as a UNION ALL of one-row selects, each the element under the
/// element's column and its 1-based place, written as a subselect at depth 1 (Java's `literalRowsSource`, main's #179,
/// merged 2026-12-16 at `5947f98e7b`): each element written as the dialect writes a value, exactly. A list that is no
/// literal, or the empty one, is refused by name.
pub fn literal_rows_source<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, le: &ListElements) -> Result<(), Refusal> {
    let SqlExpr::ArrayLit { elements, .. } = le.list.as_ref() else {
        return Err(Refusal::capability(format!(
            "a list's places over a list that is no literal reached {}, which writes a literal's places alone here",
            d.simple_name()
        )));
    };
    if elements.is_empty() {
        return Err(Refusal::capability(format!(
            "a list's places over the empty literal reached {}: no rows, no places",
            d.simple_name()
        )));
    }
    let outs = le.outputs.to_vec();
    let mut rows = Vec::with_capacity(elements.len());
    for (r, element) in elements.iter().enumerate() {
        let projections = vec![
            Projection {
                expr: element.clone(),
                alias: Some(le.element().name.clone()),
                out: Some(le.element().clone()),
            },
            Projection {
                expr: crate::build::int_lit(r as i64 + 1),
                alias: Some(le.ordinal().name.clone()),
                out: Some(le.ordinal().clone()),
            },
        ];
        rows.push(SqlQuery::Select(Box::new(crate::build::select_of(
            projections,
            SqlSource::Dual,
            outs.clone(),
        )?)));
    }
    let union = if rows.len() == 1 {
        rows.remove(0)
    } else {
        SqlQuery::Union(crate::build::union(rows, true, outs)?)
    };
    d.subselect_source(w, &union, &le.alias, 1)
}

/// The standard's `UNNEST(list) WITH ORDINALITY AS alias(element, ordinal)`, its ordinal 1-based (SQL:2003), over
/// `list` as the dialect writes it (Java's `unnestWithOrdinality`, main's #179, merged 2026-12-16 at `5947f98e7b`).
pub fn unnest_with_ordinality<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    le: &ListElements,
    list: crate::writer::Piece<'_>,
) -> Result<(), Refusal> {
    w.append("UNNEST(").piece(list)?;
    let text = format!(
        ") WITH ORDINALITY AS {}({}, {})",
        d.alias_ident(&le.alias),
        d.alias_ident(&le.element().name),
        d.alias_ident(&le.ordinal().name)
    );
    w.append(&text);
    Ok(())
}

/// ANSI row-constructor VALUES with column aliases, each column named by the dialect's `values_column`.
pub fn values_source<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    rows: &[Vec<SqlExpr>],
    columns: &[String],
    alias: &str,
    outputs: &[OutputCol],
) -> Result<(), Refusal> {
    w.append("(VALUES ");
    for (r, row) in rows.iter().enumerate() {
        if r > 0 {
            w.append(", ");
        }
        w.append("(").list(d, row)?.append(")");
    }
    let names: Vec<String> = (0..columns.len())
        .map(|i| d.values_column(columns, outputs, i))
        .collect();
    let a = d.alias_ident(alias);
    w.append(") AS ")
        .append(&a)
        .append("(")
        .append(&names.join(", "))
        .append(")");
    Ok(())
}

/// A join's keywords: the ANSI forms, and an AS-OF join's own.
pub fn join_keyword<D: AnsiSqlRenderer>(d: &D, kind: JoinKind) -> Result<String, Refusal> {
    Ok(match kind {
        JoinKind::Inner => "JOIN".to_owned(),
        JoinKind::Left => "LEFT OUTER JOIN".to_owned(),
        JoinKind::Right => "RIGHT OUTER JOIN".to_owned(),
        JoinKind::Full => "FULL OUTER JOIN".to_owned(),
        JoinKind::Cross => "CROSS JOIN".to_owned(),
        JoinKind::CrossLateral => "CROSS JOIN LATERAL".to_owned(),
        JoinKind::AsofLeft => d.as_of_join_clause()?,
        JoinKind::LeftLateral => "LEFT JOIN LATERAL".to_owned(),
    })
}

// ==================================================================
// Expressions
// ==================================================================

/// The CHECKED-NARROWING spelling (Java's `checkedOne`): execution dialects emit Pure's toOne size guard, its raise
/// SIZE_NOT_MULTIPLICITY placed by the bound (main's raises as sites, merged 2026-11-30) -- its operands the bound and
/// the size: the size the typed multiplicity states where it states one (`stated_size`, main's B1), else the
/// database's count.
pub fn checked_one<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    list: &SqlExpr,
    scalar_carrier: bool,
    at_least_only: bool,
    stated_size: Option<i32>,
    parent_prec: i32,
) -> Result<(), Refusal> {
    use crate::build::{call, case_reason, int_lit, string_lit, when};
    let bound = if at_least_only { "[1..*]" } else { "[1]" };
    let raise = |operands: Vec<SqlExpr>| {
        call(
            SqlFn::Error,
            vec![SqlExpr::RaiseText {
                kind: RaiseKind::SizeNotMultiplicity,
                operands,
                among: Default::default(),
            }],
        )
    };
    if scalar_carrier {
        // a scalar ([0..1]) carrier: NULL is the empty collection
        let guard = case_reason(
            vec![when(
                call(SqlFn::IsNull, vec![list.clone()]),
                raise(vec![string_lit(bound)]),
            )],
            Some(list.clone()),
            Reason::Raise,
        );
        return d.expr(w, &guard, parent_prec);
    }
    let len = call(SqlFn::ListLength, vec![list.clone()]);
    let size = match stated_size {
        Some(n) => int_lit(i64::from(n)),
        None => call(SqlFn::Coalesce, vec![len.clone(), int_lit(0)]),
    };
    let size_err = raise(vec![string_lit(bound), size]);
    let guard = if at_least_only {
        // toOneMany: at least one -- the list rides through intact
        case_reason(
            vec![when(
                call(
                    SqlFn::Or,
                    vec![
                        call(SqlFn::IsNull, vec![list.clone()]),
                        call(SqlFn::Equal, vec![len, int_lit(0)]),
                    ],
                ),
                size_err,
            )],
            Some(list.clone()),
            Reason::Dialect,
        )
    } else {
        // exactly one: size != 1 raises, 1 extracts
        case_reason(
            vec![when(
                call(
                    SqlFn::Or,
                    vec![
                        call(SqlFn::IsNull, vec![list.clone()]),
                        call(SqlFn::NotEqual, vec![len, int_lit(1)]),
                    ],
                ),
                size_err,
            )],
            Some(call(SqlFn::ListGet, vec![list.clone(), int_lit(1)])),
            Reason::Dialect,
        )
    };
    d.expr(w, &guard, parent_prec)
}

/// Pure-collection carrier compaction: SQL NULL elements stripped with the list-filter spelling.
pub fn compact_list<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    list: &SqlExpr,
    parent_prec: i32,
) -> Result<(), Refusal> {
    use crate::build::{call, derived, lambda};
    let filtered = call(
        SqlFn::ListFilter,
        vec![
            list.clone(),
            lambda(&["x"], call(SqlFn::IsNotNull, vec![derived(None, "x")])),
        ],
    );
    d.expr(w, &filtered, parent_prec)
}

/// Java's `AnsiSqlRenderer.tagged`: a tagged value reached the renderer -- a refusal, never a defect: lite lowers no
/// other consumer of a mixed selection, a gap no dialect spells (main's DialectCapability, which the planner, D and
/// lite's API treat as unsupported). Its words name the candidates' count and the kinds of its tagged type's slots
/// (`t.slots()`: the distinct (kind, slot) pairs, in order of first appearance).
pub fn tagged_reached(candidates: usize, r#type: &lite_sql::TypeFact) -> Refusal {
    let kinds: Vec<&str> = match r#type {
        lite_sql::TypeFact::Typed {
            r#type: SqlType::Tagged { slots },
            ..
        } => slots.iter().map(|s| s.kind.as_str()).collect(),
        _ => Vec::new(),
    };
    Refusal::capability(format!(
        "a tagged value reached the renderer: a mixed max, min, greatest, least or mode is returned, compared or \
         printed, and any other consumer of it is not lowered ({candidates} candidates of kinds [{}])",
        kinds.join(", ")
    ))
}

/// An expression, written: a leaf spelled as text, a sub-expression written into the same writer.
pub fn expr<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, e: &SqlExpr, parent_prec: i32) -> Result<(), Refusal> {
    // the writer's cap (main's StringBuilder limit, `writer::JAVA_TEXT_MAX_LATIN1`): the walk ends with the text
    w.within()?;
    match e {
        SqlExpr::Group { inner, .. } => {
            w.append("(").expr(d, inner, 0)?.append(")");
        }
        // a plan parameter is BOUND where it is written
        SqlExpr::PlanParam { .. } => {
            let p = PlanParam::of(e).expect("a plan parameter");
            return d.placeholder(w, &one_value(&p)?);
        }
        SqlExpr::KeyCell { cell, .. } => {
            w.bind_key(*cell)?;
        }
        SqlExpr::RowOrder { table, .. } => {
            let text = match table {
                None => d.row_order_column()?,
                Some(t) => format!("{}.{}", d.alias_ident(t), d.row_order_column()?),
            };
            w.append(&text);
        }
        SqlExpr::Column(c) if c.origin == Some(Origin::PerKey) => {
            if let Some(t) = &c.table {
                let a = d.alias_ident(t);
                w.append(&a).append(".");
            }
            return d.per_key_name(w, &c.name);
        }
        SqlExpr::Column(c) => {
            let text = d.column_ref(c)?;
            w.append(&text);
        }
        SqlExpr::StoredRead { column, stored, .. } => return d.stored_read(w, column, stored),
        SqlExpr::Star { table, .. } => {
            let text = match table {
                None => "*".to_owned(),
                Some(t) => format!("{}.*", d.alias_ident(t)),
            };
            w.append(&text);
        }
        SqlExpr::StarExcept { table, except, .. } => {
            let head = match table {
                None => "*".to_owned(),
                Some(t) => format!("{}.*", d.alias_ident(t)),
            };
            let names: Vec<String> = except.iter().map(|n| d.star_except_name(n)).collect();
            let text = format!("{head} {} ({})", d.star_except_keyword()?, names.join(", "));
            w.append(&text);
        }
        SqlExpr::StringLit { value, .. } => {
            let text = d.string_lit(value)?;
            w.append(&text);
        }
        SqlExpr::FormatLit { parts, .. } => {
            let text = d.format_text(parts)?;
            let lit = d.string_lit(&text)?;
            w.append(&lit);
        }
        SqlExpr::DatePartLit { part, .. } => {
            return Err(Refusal::illegal_state(format!(
                "a date part ({part}) reached the expression writer: the arm of its call spells it"
            )));
        }
        SqlExpr::JsonKindLit { kind, .. } => {
            let name = d.json_kind_name(*kind)?;
            let lit = d.string_lit(&name)?;
            w.append(&lit);
        }
        SqlExpr::TypeNameLit { scalar, .. } => {
            let name = d.typeof_name(*scalar)?;
            let lit = d.string_lit(&name)?;
            w.append(&lit);
        }
        SqlExpr::IntLit { value, .. } => {
            w.append_long(*value);
        }
        // a Float literal of the DOUBLE fact is the database's double (main's S20); any other the DECIMAL of its
        // digits, bare (the numeric charter's Rule 1)
        SqlExpr::FloatLit { value, .. } => {
            let text = if e.is_double_float_lit() {
                d.float_literal(value.value())?
            } else {
                d.decimal_float_literal(value.value())?
            };
            w.append(&text);
        }
        // a scale-0 DECIMAL-fact literal casts so the wire reads DECIMAL; a HUGEINT-fact big integer and a
        // fractional decimal render bare
        SqlExpr::DecimalLit { value, r#type } => {
            let text = match r#type {
                TypeFact::Typed {
                    r#type: SqlType::Decimal { precision, scale: 0 },
                    ..
                } => {
                    format!("CAST({} AS DECIMAL({precision},0))", big_decimal_plain(value.as_str()))
                }
                TypeFact::Typed {
                    r#type: SqlType::Scalar(Scalar::Hugeint),
                    ..
                } => d.huge_int_literal(value),
                _ => big_decimal_plain(value.as_str()),
            };
            w.append(&text);
        }
        SqlExpr::BoolLit { value, .. } => {
            let text = d.bool_lit(*value);
            w.append(&text);
        }
        SqlExpr::NullLit { .. } => {
            w.append("NULL");
        }
        SqlExpr::DateLit { iso, .. } => {
            let text = d.date_lit(iso)?;
            w.append(&text);
        }
        SqlExpr::TimestampLit { iso, .. } => {
            let kept = kept_fraction(d, iso)?;
            let text = d.timestamp_lit(&kept)?;
            w.append(&text);
        }
        SqlExpr::TimeLit { iso, .. } => {
            let text = d.time_lit(iso)?;
            w.append(&text);
        }
        SqlExpr::OrderedListAgg { value, order_by, .. } => {
            w.append("list(")
                .expr(d, value, 0)?
                .append(" ORDER BY ")
                .expr(d, order_by, 0)?
                .append(")");
        }
        SqlExpr::ArrayLit { elements, .. } => return d.array_lit(w, elements),
        SqlExpr::StructLit { fields, .. } => return d.struct_lit(w, fields),
        SqlExpr::StructGet { source, field, r#type } => return d.struct_get(w, source, field, r#type),
        // a raise's message made this dialect's text first (Java's `call(writer, raised(c), parentPrec)`)
        SqlExpr::Call { r#fn, args, r#type } => {
            let args = raised(d, *r#fn, args)?;
            return d.call(w, *r#fn, &args, r#type, parent_prec);
        }
        SqlExpr::Case {
            whens,
            otherwise,
            r#type,
            ..
        } => {
            // arms several CASEs hold (a literal pick's nest): held to the writer's cap before they are written
            if let lite_sql::Whens::Shared(_) = whens {
                return shared_case(d, w, e);
            }
            return d.case_expr(w, whens, otherwise.as_deref(), r#type);
        }
        SqlExpr::Exists { subquery, .. } => {
            w.append("EXISTS (");
            inline(d, w, subquery)?;
            w.append(")");
        }
        // (IN binds tighter than a comparison: a comparison as the value sought is parenthesised -- main's 2026-11-28)
        SqlExpr::InSubquery { value, subquery, .. } => {
            w.expr(d, value, 5)?.append(" IN (");
            inline(d, w, subquery)?;
            w.append(")");
        }
        SqlExpr::CheckedDefects { .. } => {
            return Err(Refusal::capability(
                "nested checked defects reached a dialect without list lambdas",
            ));
        }
        SqlExpr::CheckedChildValue { .. } => {
            return Err(Refusal::capability(
                "a checked child's value reached a dialect without list lambdas",
            ));
        }
        SqlExpr::Quantified {
            value,
            comparison,
            quantifier,
            subquery,
            ..
        } => {
            w.expr(d, value, 4)?;
            let Some((op, _)) = infix_of(*comparison) else {
                return Err(Refusal::null_pointer(format!(
                    "quantified comparison must be an infix operator: {comparison}"
                )));
            };
            w.append(" ")
                .append(op)
                .append(" ")
                .append(quantifier.as_str())
                .append(" (");
            inline(d, w, subquery)?;
            w.append(")");
        }
        SqlExpr::ScalarSubquery { subquery, .. } => {
            w.append("(");
            inline(d, w, subquery)?;
            w.append(")");
        }
        SqlExpr::CheckedOne {
            list,
            scalar_carrier,
            at_least_only,
            stated_size,
            ..
        } => {
            return d.checked_one(w, list, *scalar_carrier, *at_least_only, *stated_size, parent_prec);
        }
        SqlExpr::CompactList { list, .. } => return d.compact_list(w, list, parent_prec),
        // a value whose kind the database decides (docs/RESULTS_AND_RENDERERS_2026_10_22.md §5a): its root projects it
        // as its tag and slots, and a rule consuming it reads a channel; no dialect writes it (main's `tagged`: the
        // seam's form of 2026-11-30 carries it here)
        SqlExpr::Tagged { r#type, candidates, .. } => return Err(tagged_reached(candidates.len(), r#type)),
        // a raise's message where a raise is not, written as a raise's is (Java's raiseMessage; main's raises as sites,
        // merged 2026-11-30)
        SqlExpr::RaiseText { kind, operands, among } => {
            crate::refusal::among_not_written(among)?;
            let message = d.raise_message(*kind, operands)?;
            return d.expr(w, &message, parent_prec);
        }
        // a list of such values (§5a's step B, track L): its root unnests its channels into rows, and a rule consuming
        // it reads its channels; no dialect writes it
        SqlExpr::TaggedList { channels, .. } => {
            return Err(Refusal::capability(format!(
                "a tagged list reached the renderer: a mixed list is returned, sorted, deduplicated, searched, \
                 indexed, mapped or printed, and any other consumer of it is not lowered (channels of kinds [{}])",
                channels.iter().map(|c| c.kind.as_str()).collect::<Vec<_>>().join(", ")
            )));
        }
        SqlExpr::WindowCall {
            r#fn,
            partition_by,
            order_by,
            frame,
            ..
        } => {
            // a window with a computed frame offset is written inside its check (FrameGuard), by this dialect's CASE
            if let Some(SqlExpr::Case {
                whens,
                otherwise,
                r#type,
                ..
            }) = frame_guarded(e)?
            {
                return d.case_expr(w, &whens, otherwise.as_deref(), &r#type);
            }
            return d.window_call(w, r#fn, partition_by, order_by, frame.as_ref());
        }
        SqlExpr::Lambda(l) => return d.lambda(w, l),
        // a cast to the tagged carrier is the identity
        SqlExpr::Cast {
            value,
            target: SqlType::Tagged { .. },
            ..
        } => return d.expr(w, value, parent_prec),
        // in a text any session reads (Java's `anySession() ? keptCast(writer, c) : runCast(writer, c)`, main's
        // e1ec68ff6f): a cast between text and a date or a time by the dialect's own format where it has one
        // (`keptTextCast`); every other cast, and every cast of a dialect with no such form, as a run's statement
        // writes it -- the arms below, Java's `runCast`
        SqlExpr::Cast { value, target, .. }
            if d.any_session()
                && kept_cast(value, target).is_some_and(|from| d.writes_kept_text_cast(value, target, from)) =>
        {
            let from = match value.r#type() {
                TypeFact::Typed { r#type, .. } => Some(r#type),
                _ => None,
            };
            return d.kept_text_cast(w, value, target, from);
        }
        // the judge's instant of a value the database already types as a date-time: compared as it holds it (register
        // S399; main's judgesAsHeld, merged 2026-11-30)
        SqlExpr::Cast {
            value, target, reason, ..
        } if d.judges_as_held(value, target, *reason) => {
            w.append("(").expr(d, value, 0)?.append(")");
        }
        // a value's text as the database writes it (Reason.DATABASE_TEXT): the plain cast on every dialect (main's
        // databaseText, merged 2026-12-02)
        SqlExpr::Cast {
            value,
            target,
            reason: Reason::DatabaseText,
            ..
        } => return database_text(d, w, value, target),
        // any other cast of the judge's reason: the dialect's judged arms first (Java's variantAwareCast)
        SqlExpr::Cast {
            value, target, reason, ..
        } if judged(*reason) => return d.judged_cast(w, value, target, *reason),
        // the Float carrier (main's Phase 8): a carrier's cast of a Float to text, its exact text
        SqlExpr::Cast {
            value, target, reason, ..
        } if carries_float_as_text(value, target, *reason) => return d.exact_float_text(w, value, target),
        // a parseFloat (main's Phase 8): a user's cast of text to a Float, held to legend-pure's grammar where the
        // dialect writes its guard (Java's variantAwareCast's `isParseFloat` arm)
        SqlExpr::Cast {
            value, target, reason, ..
        } if is_parse_float(value, target, *reason) => return d.parse_float(w, value, target),
        // a slot's cast (Reason.SLOT): an unused slot of a type the database never holds NULL in (ClickHouse's)
        SqlExpr::Cast {
            value,
            target,
            reason: Reason::Slot,
            ..
        } => return d.slot_cast(w, value, target),
        // the conformance cast, the boolean `conform` until main's Reason (merged 2026-11-30)
        SqlExpr::Cast {
            value, target, reason, ..
        } => return d.variant_aware_cast(w, value, target, *reason == Reason::Conform),
        SqlExpr::FoldCall { .. } => return d.fold_call(w, e),
        SqlExpr::JsonObject { kv, .. } => return d.json_object(w, kv),
        SqlExpr::JsonArray { elements, .. } => return d.json_array(w, elements),
        SqlExpr::JsonArrayAgg { value, order_keys, .. } => return d.json_array_agg(w, value, order_keys),
        SqlExpr::ReduceCollection {
            reducer,
            collection,
            extras,
            ..
        } => {
            return d.reduce_collection(w, *reducer, collection, extras);
        }
        SqlExpr::Membership { needle, collection, .. } => {
            return match PlanParam::of(collection) {
                Some(p) => any_of(d, w, needle, &p, parent_prec),
                None => d.membership(w, needle, collection),
            };
        }
        SqlExpr::Reducer(r) => return d.reducer(w, r),
    }
    Ok(())
}

/// Variant navigation: a backend without JSON support refuses it.
pub fn variant_get<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
    let _ = (d, w, args);
    Err(Refusal::capability(
        "variant navigation reached a dialect without JSON support",
    ))
}

/// A struct literal: a backend without struct support refuses it.
pub fn struct_lit<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, fields: &[StructLitField]) -> Result<(), Refusal> {
    let _ = (d, w, fields);
    Err(Refusal::capability(
        "a struct literal reached a dialect without struct support",
    ))
}

/// A struct's field read: a backend without struct support refuses it.
pub fn struct_get<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, source: &SqlExpr, field: &str) -> Result<(), Refusal> {
    let _ = (d, w, source, field);
    Err(Refusal::capability(
        "a struct extraction reached a dialect without struct support",
    ))
}

/// Collection membership: a backend data-model capability.
pub fn membership<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    needle: &SqlExpr,
    collection: &SqlExpr,
) -> Result<(), Refusal> {
    let _ = (d, w, needle);
    let detail = match collection {
        SqlExpr::Call { r#fn, .. } => format!(" {fn}"),
        _ => String::new(),
    };
    Err(Refusal::capability(format!(
        "collection membership reached a dialect without a list encoding [collection: {}{detail}]",
        simple_name(collection)
    )))
}

/// DuckDB's reference JSON-object constructor: alternating key/value arguments.
pub fn json_object<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, kv: &[SqlExpr]) -> Result<(), Refusal> {
    w.append("json_object(").list(d, kv)?.append(")");
    Ok(())
}

pub fn json_array<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, elements: &[SqlExpr]) -> Result<(), Refusal> {
    w.append("json_array(").list(d, elements)?.append(")");
    Ok(())
}

/// An aggregate over zero rows is NULL; the graph contract says the empty array. Its keys are an aggregate's own
/// ([`aggregate_order_key`]; main's at `e1ec68ff6f`, stage R's T13: a key's declared null placement is written, and
/// none where it declares none -- before it every key was written `NULLS LAST`).
pub fn json_array_agg<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    value: &SqlExpr,
    order_keys: &[SortKey],
) -> Result<(), Refusal> {
    if order_keys.is_empty() {
        w.append("coalesce(json_group_array(")
            .expr(d, value, 0)?
            .append("), '[]')");
    } else {
        w.append("coalesce(to_json(list(")
            .expr(d, value, 0)?
            .append(" ORDER BY ");
        w.join(order_keys, ", ", |w, k| aggregate_order_key(d, w, k))?;
        w.append(")), '[]')");
    }
    Ok(())
}

// ---- the helpers a dialect's call arms name (Java's protected final methods)

/// A statement's condition (Java's `condition`): the value where a boolean is required, at the lowest precedence.
pub fn condition<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, e: &SqlExpr) -> Result<(), Refusal> {
    d.boolean_operand(w, e, 0)
}

/// A value where a boolean is required (Java's `booleanOperand`): the expression as any other.
pub fn boolean_operand<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, e: &SqlExpr, prec: i32) -> Result<(), Refusal> {
    w.expr(d, e, prec)?;
    Ok(())
}

/// `s`'s GROUP BY keys (Java's `groupByKeys`): each its expression.
pub fn group_by_keys<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, s: &SqlSelect) -> Result<(), Refusal> {
    w.list(d, &s.group_by)?;
    Ok(())
}

/// The ANSI infix operators: semantic entry -> (sql, precedence); higher binds tighter.
pub fn infix_of(f: SqlFn) -> Option<(&'static str, i32)> {
    Some(match f {
        SqlFn::Or => ("OR", 1),
        SqlFn::And => ("AND", 2),
        SqlFn::Equal => ("=", 4),
        SqlFn::NotEqual => ("<>", 4),
        SqlFn::Less => ("<", 4),
        SqlFn::LessEqual => ("<=", 4),
        SqlFn::Greater => (">", 4),
        SqlFn::GreaterEqual => (">=", 4),
        SqlFn::Plus => ("+", 5),
        SqlFn::Minus => ("-", 5),
        SqlFn::Times => ("*", 6),
        _ => return None,
    })
}

/// An infix operator, ANSI-spelled, parenthesized by precedence.
pub fn infix<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    f: SqlFn,
    args: &[SqlExpr],
    parent_prec: i32,
) -> Result<(), Refusal> {
    let Some((sql, prec)) = infix_of(f) else {
        return Err(Refusal::null_pointer(format!("{f} is no infix operator")));
    };
    // a trailing operand of the same precedence is its own value (- and + and *); comparisons are non-associative
    let trailing_own_value = matches!(f, SqlFn::Minus | SqlFn::Plus | SqlFn::Times);
    let non_associative = prec == 4;
    let wrap = prec < parent_prec;
    let pad = d.infix_pad(f);
    if wrap {
        w.append("(");
    }
    for (i, a) in args.iter().enumerate() {
        if i > 0 {
            w.append(&pad).append(sql).append(&pad);
        }
        let operand_prec = if (i > 0 && trailing_own_value) || non_associative {
            prec + 1
        } else {
            prec
        };
        if matches!(f, SqlFn::And | SqlFn::Or) {
            // a logical operand, where the database requires a boolean (condition's rule)
            d.boolean_operand(w, a, operand_prec)?;
        } else {
            w.expr(d, a, operand_prec)?;
        }
    }
    if wrap {
        w.append(")");
    }
    Ok(())
}

/// A raise through `fn`, its message enveloped in the U+001F provenance sentinel (and an optional source span).
pub fn raise_envelope<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr], f: &str) -> Result<(), Refusal> {
    w.append(f).append("(chr(31) || ");
    if a.len() > 1 {
        w.expr(d, &a[1], 0)?.append(" || chr(30) || ");
    }
    w.append("(").expr(d, arg(a, 0)?, 0)?.append(") || chr(31))");
    Ok(())
}

/// Null-ignoring flat concat: nested concats splice into one call.
pub fn concat_flat<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
    concat_of(d, w, &flatten_concat(a))
}

/// `concat` of the arguments, at most `max_function_arguments` to one call.
fn concat_of<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, args: &[&SqlExpr]) -> Result<(), Refusal> {
    let max = d.max_function_arguments();
    if args.len() <= max {
        w.append("concat(");
        for (i, e) in args.iter().enumerate() {
            if i > 0 {
                w.append(", ");
            }
            w.expr(d, e, 0)?;
        }
        w.append(")");
        return Ok(());
    }
    let run = args.len().div_ceil(max);
    w.append("concat(");
    let mut from = 0;
    while from < args.len() {
        if from > 0 {
            w.append(", ");
        }
        concat_of(d, w, &args[from..args.len().min(from + run)])?;
        from += run;
    }
    w.append(")");
    Ok(())
}

/// Nested CONCAT calls splice into one flat argument list.
pub fn flatten_concat(a: &[SqlExpr]) -> Vec<&SqlExpr> {
    let mut out = Vec::new();
    for e in a {
        match e {
            SqlExpr::Call {
                r#fn: SqlFn::Concat,
                args,
                ..
            } => out.extend(flatten_concat(args)),
            other => out.push(other),
        }
    }
    out
}

/// `NOT x`, parenthesized under an operator that binds tighter.
pub fn not_prefix<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    a: &[SqlExpr],
    parent_prec: i32,
) -> Result<(), Refusal> {
    if 3 < parent_prec {
        w.append("(");
    }
    w.append("NOT ");
    d.boolean_operand(w, arg(a, 0)?, 3)?;
    if 3 < parent_prec {
        w.append(")");
    }
    Ok(())
}

/// Java's `negation`: `-x`; `-(x)` when x's text starts with a minus, which after this one would write `--`, a comment
/// (main's B3 step 1b review, `90cc680618`, merged 2026-11-30).
pub fn negation<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
    let x = arg(a, 0)?;
    if d.writes_leading_minus(x) {
        w.append("-(").expr(d, x, 0)?.append(")");
    } else {
        w.append("-").expr(d, x, 7)?;
    }
    Ok(())
}

/// Java's base `writesLeadingMinus`: whether `x`'s text starts with a minus -- a negative number literal, written bare,
/// a negation, or a cast written as its value alone (to the tagged carrier) over one of those.
pub fn writes_leading_minus<D: AnsiSqlRenderer>(d: &D, x: &SqlExpr) -> bool {
    match x {
        SqlExpr::IntLit { value, .. } => *value < 0,
        SqlExpr::FloatLit { value, .. } => value.value().is_sign_negative(),
        SqlExpr::DecimalLit { value, .. } => {
            let s = value.as_str();
            s.starts_with('-') && s.bytes().any(|b| (b'1'..=b'9').contains(&b))
        }
        SqlExpr::Call {
            r#fn: SqlFn::Negate, ..
        } => true,
        SqlExpr::Cast {
            value,
            target: SqlType::Tagged { .. },
            ..
        } => d.writes_leading_minus(value),
        _ => false,
    }
}

pub fn is_null_test<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
    w.expr(d, arg(a, 0)?, 4)?.append(" IS NULL");
    Ok(())
}

pub fn is_not_null_test<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
    w.expr(d, arg(a, 0)?, 4)?.append(" IS NOT NULL");
    Ok(())
}

/// `x IN (a, b, ...)`; a plan parameter as the whole list is one array, bound once.
pub fn in_list<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr], parent_prec: i32) -> Result<(), Refusal> {
    if a.len() == 2
        && let Some(p) = PlanParam::of(&a[1])
    {
        return any_of(d, w, &a[0], &p, parent_prec);
    }
    // (IN binds tighter than a comparison: `1.0 < 1.5 IN (TRUE)` is read as 1.0 < (1.5 IN (TRUE)), so a comparison as
    // the value sought is parenthesised -- main's grid order rows, 2026-11-28)
    w.expr(d, arg(a, 0)?, 5)?
        .append(" IN (")
        .list(d, tail(a, 1)?)?
        .append(")");
    Ok(())
}

pub fn distinct_from<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
    w.append("(")
        .expr(d, arg(a, 0)?, 4)?
        .append(" IS DISTINCT FROM ")
        .expr(d, arg(a, 1)?, 4)?
        .append(")");
    Ok(())
}

pub fn not_distinct_from<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
    w.append("(")
        .expr(d, arg(a, 0)?, 4)?
        .append(" IS NOT DISTINCT FROM ")
        .expr(d, arg(a, 1)?, 4)?
        .append(")");
    Ok(())
}

/// Pure's divide is a Float division: each operand as a double ([`divided_as_double`]).
pub fn divide_as_doubles<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
    w.append("(");
    divided_as_double(d, w, arg(a, 0)?)?;
    w.append(" / ");
    divided_as_double(d, w, arg(a, 1)?)?;
    w.append(")");
    Ok(())
}

/// `x` as a double (Java's `dividedAsDouble`, main's S20 waste look): a double's finite Float literal as it is (the
/// dialect writes it as its double), a DECIMAL one as the dialect makes it a double, any other operand cast.
fn divided_as_double<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, x: &SqlExpr) -> Result<(), Refusal> {
    if let SqlExpr::FloatLit { value, .. } = x
        && value.value().is_finite()
    {
        return if x.is_double_float_lit() {
            d.expr(w, x, 0)
        } else {
            d.float_literal_as_double(w, x)
        };
    }
    w.append("CAST(").expr(d, x, 0)?.append(" AS DOUBLE)");
    Ok(())
}

/// Java's `AnsiSqlRenderer.floatLiteral` (main's S20): a finite double's shortest digits in exponent form, else the
/// plain form.
pub fn float_literal(v: f64) -> Result<String, Refusal> {
    if v.is_finite() {
        Ok(crate::java::double_literal(v))
    } else {
        crate::java::plain_float(v)
    }
}

/// Java's `alreadyWhole` (main's S20 waste look): a rounding to no places (`ROUND`, `ROUND_HALF_UP` or the database's
/// own `ROUND_RAW` of one operand, or of a literal 0 places), a floor or a ceiling -- a whole number already, whose
/// cast to an integer needs no rounding of its own.
pub fn already_whole(v: &SqlExpr) -> bool {
    let SqlExpr::Call { r#fn, args, .. } = v else {
        return false;
    };
    match r#fn {
        SqlFn::Round | SqlFn::RoundHalfUp | SqlFn::RoundRaw => {
            args.len() == 1 || (args.len() == 2 && matches!(args[1], SqlExpr::IntLit { value: 0, .. }))
        }
        SqlFn::Floor | SqlFn::Ceiling => args.len() == 1,
        _ => false,
    }
}

/// Pure's mod: the remainder with the divisor's sign.
pub fn mod_floored<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
    w.append("MOD(MOD(")
        .expr(d, arg(a, 0)?, 0)?
        .append(", ")
        .expr(d, arg(a, 1)?, 0)?
        .append(") + ");
    w.expr(d, arg(a, 1)?, 0)?
        .append(", ")
        .expr(d, arg(a, 1)?, 0)?
        .append(")");
    Ok(())
}

/// Pure's rem: the remainder with the dividend's sign.
pub fn mod_truncated<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
    w.append("MOD(")
        .expr(d, arg(a, 0)?, 0)?
        .append(", ")
        .expr(d, arg(a, 1)?, 0)?
        .append(")");
    Ok(())
}

/// `CAST(fn(x) AS BIGINT)`: ceiling, floor and sign are Integers in Pure.
pub fn bigint_of<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, f: &str, a: &[SqlExpr]) -> Result<(), Refusal> {
    w.append("CAST(")
        .append(f)
        .append("(")
        .expr(d, arg(a, 0)?, 0)?
        .append(") AS BIGINT)");
    Ok(())
}

/// `CAST(x AS type)`.
pub fn cast_as<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, x: &SqlExpr, t: &str) -> Result<(), Refusal> {
    w.append("CAST(").expr(d, x, 0)?.append(" AS ").append(t).append(")");
    Ok(())
}

/// Boolean xor as `(x AND NOT y) OR (NOT x AND y)`, wrapped by the walk.
pub fn xor_as_and_or<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    a: &[SqlExpr],
    parent_prec: i32,
) -> Result<(), Refusal> {
    op(w, parent_prec, &|w| {
        w.append("(")
            .expr(d, arg(a, 0)?, 3)?
            .append(" AND NOT ")
            .expr(d, arg(a, 1)?, 3)?
            .append(") OR (NOT ");
        w.expr(d, arg(a, 0)?, 3)?
            .append(" AND ")
            .expr(d, arg(a, 1)?, 3)?
            .append(")");
        Ok(())
    })
}

/// `lpad`/`rpad`: the pad char is optional in Pure; SQL requires it -- ' '.
pub fn pad_with_space<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, f: &str, a: &[SqlExpr]) -> Result<(), Refusal> {
    w.append(f).append("(");
    if a.len() == 2 {
        let space = crate::build::string_lit(" ");
        w.expr(d, &a[0], 0)?
            .append(", ")
            .expr(d, &a[1], 0)?
            .append(", ")
            .expr(d, &space, 0)?;
    } else {
        w.list(d, a)?;
    }
    w.append(")");
    Ok(())
}

/// `lpad`/`rpad` where the length is a 32-bit INTEGER: a length that is no literal cast to INTEGER.
pub fn pad_with_space_to_integer<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    f: &str,
    a: &[SqlExpr],
) -> Result<(), Refusal> {
    if matches!(arg(a, 1)?, SqlExpr::IntLit { .. }) {
        return pad_with_space(d, w, f, a);
    }
    w.append(f)
        .append("(")
        .expr(d, arg(a, 0)?, 0)?
        .append(", CAST(")
        .expr(d, arg(a, 1)?, 0)?
        .append(" AS INTEGER), ");
    if a.len() == 2 {
        w.expr(d, &crate::build::string_lit(" "), 0)?;
    } else {
        w.expr(d, arg(a, 2)?, 0)?;
    }
    w.append(")");
    Ok(())
}

/// toUpperFirstCharacter / toLowerFirstCharacter: `fn(substr(x, 1, 1)) || substr(x, 2)`, walk-wrapped.
pub fn first_char_cased<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    f: &str,
    a: &[SqlExpr],
    parent_prec: i32,
) -> Result<(), Refusal> {
    op(w, parent_prec, &|w| {
        w.append(f)
            .append("(substr(")
            .expr(d, arg(a, 0)?, 0)?
            .append(", 1, 1)) || substr(");
        w.expr(d, arg(a, 0)?, 0)?.append(", 2)");
        Ok(())
    })
}

/// Day-grained truncation delivers a DATE: the coarser parts cast the truncation to DATE.
pub fn date_trunc_date_grained<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    a: &[SqlExpr],
    spelled_part: &str,
) -> Result<(), Refusal> {
    let trunc = |w: &mut SqlWriter| -> Result<(), Refusal> {
        w.append("date_trunc(")
            .append(spelled_part)
            .append(", ")
            .expr(d, arg(a, 1)?, 0)?
            .append(")");
        Ok(())
    };
    match part(arg(a, 0)?)? {
        DatePart::Month | DatePart::Year | DatePart::Week | DatePart::Quarter => {
            w.append("CAST(").piece(&trunc)?.append(" AS DATE)");
        }
        DatePart::Day
        | DatePart::Hour
        | DatePart::Minute
        | DatePart::Second
        | DatePart::Millisecond
        | DatePart::Microsecond
        | DatePart::Nanosecond
        | DatePart::DayOfYear
        | DatePart::IsoDayOfWeek => {
            w.piece(&trunc)?;
        }
    }
    Ok(())
}

/// The part a date call's first argument names.
pub fn part(e: &SqlExpr) -> Result<DatePart, Refusal> {
    match e {
        SqlExpr::DatePartLit { part, .. } => Ok(*part),
        // the argument's whole record text, as Java's string concatenation writes it (its toString)
        other => Err(Refusal::illegal_state(format!(
            "a date call's first argument is its part, not {}: the lowering's bug",
            crate::mongodb::java_text::expr(other)
        ))),
    }
}

/// Java's `FLOAT_GRAMMAR`: legend-pure's parseFloat grammar as a POSIX pattern, anchored -- an optional sign, digits
/// with an optional point, an optional exponent, one trailing f, surrounding whitespace, NaN and Infinity as spelled.
pub const FLOAT_GRAMMAR: &str =
    "^[[:space:]]*[+-]?(NaN|Infinity|([0-9]+[.]?[0-9]*|[.][0-9]+)([eE][+-]?[0-9]+)?[fF]?)[[:space:]]*$";

/// Java's `isParseFloat`: a user's cast of text to a Float.
pub fn is_parse_float(value: &SqlExpr, target: &SqlType, reason: Reason) -> bool {
    *target == SqlType::Scalar(Scalar::Double)
        && reason == Reason::User
        && matches!(
            value.r#type(),
            TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Varchar),
                ..
            }
        )
}

/// `ERROR` of `kind`'s raise over `operands` (Java's `SqlExpr.Call.of(ERROR, new SqlExpr.RaiseText(kind, operands))`).
pub fn raise_call(kind: lite_sql::RaiseKind, operands: Vec<SqlExpr>) -> SqlExpr {
    crate::build::call(
        SqlFn::Error,
        vec![SqlExpr::RaiseText {
            kind,
            operands,
            among: Default::default(),
        }],
    )
}

/// Java's `guardedParseFloat` (main's Phase 8): `s` held to legend-pure's parseFloat grammar in this dialect's own
/// spelling (`matches`), then `cast`, else TEXT_NOT_FLOAT by name, typed as a double ([`AnsiSqlRenderer::raise_as`]).
/// NULL stays NULL.
pub fn guarded_parse_float<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    s: &SqlExpr,
    matches: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
    cast: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
) -> Result<(), Refusal> {
    guarded_parse(
        d,
        w,
        s,
        matches,
        cast,
        lite_sql::RaiseKind::TextNotFloat,
        Scalar::Double,
    )
}

/// Java's `guardedParseInt` (main's Phase 8): legend-pure's parseInteger -- an optional sign and digits, no
/// whitespace -- in this dialect's own pattern spelling (`matches`), then `cast`, else TEXT_NOT_INTEGER by name, typed as
/// a BIGINT. NULL stays NULL.
pub fn guarded_parse_int<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    s: &SqlExpr,
    matches: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
    cast: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
) -> Result<(), Refusal> {
    guarded_parse(
        d,
        w,
        s,
        matches,
        cast,
        lite_sql::RaiseKind::TextNotInteger,
        Scalar::Bigint,
    )
}

fn guarded_parse<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    s: &SqlExpr,
    matches: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
    cast: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
    kind: lite_sql::RaiseKind,
    slot: Scalar,
) -> Result<(), Refusal> {
    w.append("(CASE WHEN ")
        .expr(d, s, 4)?
        .append(" IS NULL THEN NULL WHEN ");
    matches(w)?;
    w.append(" THEN ");
    cast(w)?;
    w.append(" ELSE ");
    d.raise_as(w, &raise_call(kind, vec![s.clone()]), &SqlType::Scalar(slot))?;
    w.append(" END)");
    Ok(())
}

/// Java's `rawCast` (the `CAST_INT` and `CAST_FLOAT` arm of every dialect's `call`, main's at `8d6bc27c5`): the
/// database's own cast of a text, as given -- this dialect's plain cast to its 64-bit integer or its double, which no
/// parse guard reads.
pub fn raw_cast<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    f: SqlFn,
    a: &[SqlExpr],
    parent_prec: i32,
) -> Result<(), Refusal> {
    let t = if f == SqlFn::CastInt {
        Scalar::Bigint
    } else {
        Scalar::Double
    };
    let cast = crate::build::cast_reason(arg(a, 0)?.clone(), SqlType::Scalar(t), Reason::Dialect);
    d.expr(w, &cast, parent_prec)
}

/// Java's `asGiven` (the `ROUND_RAW` and `DECIMAL_RAW` arm of a dialect's `call`): the database's own functions as
/// given -- its plain ROUND by the name `round` this dialect spells it, and a cast to its DECIMAL with no precision
/// written where `bare_decimal` names one; none where that default is not measured, refused by name.
pub fn as_given<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    f: SqlFn,
    a: &[SqlExpr],
    round: &str,
    bare_decimal: Option<&str>,
) -> Result<(), Refusal> {
    if f == SqlFn::RoundRaw {
        w.function(d, round, a)?;
        return Ok(());
    }
    let Some(bare) = bare_decimal else {
        return Err(Refusal::capability(format!(
            "a cast to the database's own DECIMAL with no precision written (DECIMAL_RAW) is not written on {}: its \
             default precision is not measured there",
            d.simple_name()
        )));
    };
    cast_as(d, w, arg(a, 0)?, bare)
}

/// Java's base `isNumeric` (`IS_NUMERIC`, census J20): the dialect's own full match of `NUMERIC_TEXT`, the same rule on
/// every database, written by the dialect's `call`.
pub fn is_numeric<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, s: &SqlExpr, parent_prec: i32) -> Result<(), Refusal> {
    let c = crate::build::call(
        SqlFn::RegexpFullMatch,
        vec![s.clone(), crate::build::string_lit(SqlFn::NUMERIC_TEXT)],
    );
    let SqlExpr::Call { r#fn, args, r#type } = &c else {
        unreachable!("a call")
    };
    d.call(w, *r#fn, args, r#type, parent_prec)
}

/// Java's `nullSafe`: the null-safe comparisons as ANSI spells them -- `IS [NOT] DISTINCT FROM`, and two sides' values
/// the same in the portable form ([`same_values`]).
pub fn null_safe<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, f: SqlFn, a: &[SqlExpr]) -> Result<(), Refusal> {
    match f {
        SqlFn::SameInOrder | SqlFn::SameInAnyOrder => same_values(d, w, f, a),
        SqlFn::NullSafeEqual => not_distinct_from(d, w, a),
        SqlFn::IsDistinctFrom | SqlFn::NullSafeNotEqual => distinct_from(d, w, a),
        _ => Err(Refusal::illegal_state(format!("not a null-safe comparison: {f}"))),
    }
}

/// Java's `sameValues`: `SAME_IN_ORDER` / `SAME_IN_ANY_ORDER` in the PORTABLE form -- the Boolean select over the two
/// sides' rows (its third and fourth arguments), as a scalar subquery ([`crate::same_values`]); the two values alone in
/// order this database's own comparison of them, in any order refused by name.
pub fn same_values<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, f: SqlFn, a: &[SqlExpr]) -> Result<(), Refusal> {
    if a.len() == 2 && f == SqlFn::SameInOrder {
        w.append("(");
        d.expr(w, &crate::build::call(SqlFn::Equal, a.to_vec()), 0)?;
        w.append(")");
        return Ok(());
    }
    if a.len() == 2 {
        return Err(Refusal::capability(
            "hasSameElements over values of the row or element it stands in reached a dialect that compares two \
             lists by their rows: compute the two sides with let, outside the lambda, then compare them",
        ));
    }
    if a.len() != 4 {
        return Err(Refusal::illegal_state(format!(
            "{f}: two side values, or two side values and the two sides' rows"
        )));
    }
    let (SqlExpr::ScalarSubquery { subquery: e, .. }, SqlExpr::ScalarSubquery { subquery: s, .. }) = (&a[2], &a[3])
    else {
        return Err(Refusal::illegal_state(format!(
            "{f}: its third and fourth arguments are the sides' rows"
        )));
    };
    let q = crate::same_values::bound_once((**e).clone(), (**s).clone(), f == SqlFn::SameInOrder)?;
    w.append("(");
    inline(d, w, &q)?;
    w.append(")");
    Ok(())
}

/// Java's `sameLists`: `SAME_IN_ORDER` / `SAME_IN_ANY_ORDER` over two LISTS a database compares itself --
/// `(e IS NOT DISTINCT FROM a)`, in any order each list sorted by `sort` (its name for a list's sort).
pub fn same_lists<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    f: SqlFn,
    a: &[SqlExpr],
    sort: &str,
) -> Result<(), Refusal> {
    let ordered = f == SqlFn::SameInOrder;
    w.append("(");
    if ordered {
        w.expr(d, arg(a, 0)?, 4)?;
    } else {
        w.append(sort).append("(").expr(d, arg(a, 0)?, 0)?.append(")");
    }
    w.append(" IS NOT DISTINCT FROM ");
    if ordered {
        w.expr(d, arg(a, 1)?, 4)?;
    } else {
        w.append(sort).append("(").expr(d, arg(a, 1)?, 0)?.append(")");
    }
    w.append(")");
    Ok(())
}

/// Java's `javaPattern` (main's audit of 2026-11-22): a Java-style date pattern (DateTimeFormatter's, Joda's), each
/// part as `letters` spells it, a nanosecond part's micro letters then `000`, and each run of text quoted ONCE, a quote
/// inside it doubled -- adjacent texts merged, since two quoted runs that touch read as one escaped quote.
pub fn java_pattern(parts: &[DateFmt], letters: impl Fn(DateFmtPart) -> &'static str) -> String {
    fn quoted(out: &mut String, text: &mut String) {
        if !text.is_empty() {
            out.push('\'');
            out.push_str(&text.replace('\'', "''"));
            out.push('\'');
            text.clear();
        }
    }
    let mut out = String::new();
    let mut text = String::new();
    for p in parts {
        match p {
            DateFmt::Text { s } => text.push_str(s),
            DateFmt::Part(part) => {
                quoted(&mut out, &mut text);
                out.push_str(letters(*part));
                if *part == DateFmtPart::SubsecNano {
                    text.push_str("000");
                }
            }
        }
    }
    quoted(&mut out, &mut text);
    out
}

/// Java's `expandedFirst`: a call the base renderer's first passes expand (`DATETIME_TO_TEXT`, `DATETIME_CANON_TEXT`,
/// `CELL_TEXT`: [`crate::texts`]) reaching a dialect's arm is a renderer bug, refused by name.
pub fn expanded_first(f: SqlFn) -> Refusal {
    Refusal::illegal_state(format!("renderer bug: {f} is expanded before any dialect reads it"))
}

/// Java's `asDouble`: `x` as a double -- itself where its fact is one (a column, a computed double), else cast (a
/// literal is cast too), for a format call's `%f`.
pub fn as_double(x: &SqlExpr) -> SqlExpr {
    let double = !matches!(x, SqlExpr::FloatLit { .. })
        && matches!(
            x.r#type(),
            TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Double),
                ..
            }
        );
    if double {
        x.clone()
    } else {
        crate::build::cast_reason(x.clone(), SqlType::Scalar(Scalar::Double), Reason::Print)
    }
}

/// Java's `trimmedSix`: `text` -- a six-decimal fixed-point text -- its trailing zeros dropped by the trailing trim
/// `trim` names, a whole value keeping one (`.000000` marked `.#` before the trim, the mark written `0` after it),
/// `-0.000000` written `0.000000` first.
pub fn trimmed_six(
    w: &mut SqlWriter,
    trim: &str,
    text: impl FnOnce(&mut SqlWriter) -> Result<(), Refusal>,
) -> Result<(), Refusal> {
    w.append("REPLACE(").append(trim).append("(REPLACE(");
    unsigned_zero(w, text)?;
    w.append(", '.000000', '.#'), '0'), '#', '0')");
    Ok(())
}

/// Java's `unsignedZero`: `text` with `-0.000000` written `0.000000`.
fn unsigned_zero(w: &mut SqlWriter, text: impl FnOnce(&mut SqlWriter) -> Result<(), Refusal>) -> Result<(), Refusal> {
    w.append("REPLACE(");
    text(w)?;
    w.append(", '-0.000000', '0.000000')");
    Ok(())
}

/// Java's `trimmedSixStandard`: [`trimmed_six`] spelled by the SQL standard's trailing trim, for a database whose
/// `RTRIM` takes no character.
pub fn trimmed_six_standard(
    w: &mut SqlWriter,
    text: impl FnOnce(&mut SqlWriter) -> Result<(), Refusal>,
) -> Result<(), Refusal> {
    w.append("REPLACE(TRIM(TRAILING '0' FROM REPLACE(");
    unsigned_zero(w, text)?;
    w.append(", '.000000', '.#')), '#', '0')");
    Ok(())
}

/// Java's `databaseText` (main's `ee59e3e55c`, merged 2026-12-02 at `f9d7c7c530`): A VALUE'S TEXT AS THE DATABASE
/// WRITES IT (`Reason.DATABASE_TEXT`), the plain cast to this database's text type, as legend-engine writes
/// `cast(%s as varchar)` inside a store query. Final in Java: no dialect writes its own text here.
pub fn database_text<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    value: &SqlExpr,
    target: &SqlType,
) -> Result<(), Refusal> {
    if *target != SqlType::Scalar(Scalar::Varchar) {
        return Err(Refusal::illegal_state(format!(
            "a value's text as the database writes it is a cast to text, not to {}",
            crate::java::sql_type_text(target)
        )));
    }
    w.append("CAST(").expr(d, value, 0)?.append(" AS ");
    let t = cast_type_name(d, target)?;
    w.append(&t).append(")");
    Ok(())
}

/// Java's `carriesFloatAsText`: a carrier's cast of a Float to text (never a print), whose text must read back as the
/// same double.
pub fn carries_float_as_text(value: &SqlExpr, target: &SqlType, reason: Reason) -> bool {
    reason == Reason::Carrier
        && *target == SqlType::Scalar(Scalar::Varchar)
        && matches!(
            value.r#type(),
            TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Double),
                ..
            }
        )
}

/// CAST rendering; the temporal-text and decimal-text marker casts are label devices that never render.
pub fn variant_aware_cast<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    value: &SqlExpr,
    target: &SqlType,
    conform: bool,
) -> Result<(), Refusal> {
    let _ = conform;
    if matches!(target, SqlType::Scalar(Scalar::TemporalText | Scalar::DecimalText)) {
        return d.expr(w, value, 0);
    }
    w.append("CAST(").expr(d, value, 0)?.append(" AS ");
    let t = cast_type_name(d, target)?;
    w.append(&t).append(")");
    Ok(())
}

// ---- a CASE whose arms are a shared list (a nest of literal picks)

use crate::rewriter::CASE_ARM_CHARS;

/// A CASE whose arms are a shared list (`lite_sql::Whens::Shared`: a literal pick past
/// `carrier::PICK_SHARED_FROM`, whose nest is a graph, linear in its depth, while its TEXT doubles a level): written
/// by the dialect's `case_expr` as any CASE is, after its arms were counted against the writer's cap. A nest of
/// more arms than `most chars / 14` cannot be written in a text a Java `StringBuilder` holds -- main ends there with
/// `java.lang.OutOfMemoryError` whatever its heap, after writing for minutes (MEASURED: 26 levels of 2 elements, 492 s
/// at 8 GB; docs/rust-port/SQL_FUZZ.md) -- so it is refused with that class here, at once, where writing up to the
/// cap would take as long. The count is a lower bound of what is written: only arms that every dialect writes in
/// full are counted ([`arms_written`]). A nest under the count is written, and the cap itself ends it if its text
/// is past it. The CASEs under a counted one hold fewer arms and are not counted again.
#[inline(never)]
fn shared_case<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, e: &SqlExpr) -> Result<(), Refusal> {
    thread_local! {
        /// whether this thread is writing under a CASE already counted
        static UNDER: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
    }
    struct Counted;
    impl Drop for Counted {
        fn drop(&mut self) {
            UNDER.set(false);
        }
    }
    let SqlExpr::Case {
        whens,
        otherwise,
        r#type,
        ..
    } = e
    else {
        return Err(Refusal::illegal_state("a shared CASE's writer handed another node"));
    };
    if UNDER.get() {
        return d.case_expr(w, whens, otherwise.as_deref(), r#type);
    }
    let arms = crate::rewriter::arms_written(e, &mut crate::rewriter::ArmsSeen::new());
    w.holds(arms.saturating_mul(CASE_ARM_CHARS), || crate::rewriter::arms_named(arms))?;
    UNDER.set(true);
    let _counted = Counted;
    let (from, _) = w.span();
    d.case_expr(w, whens, otherwise.as_deref(), r#type)?;
    // the bound held to the text, where asked (every unit test; `LITE_PICK_BOUND_AUDIT` in the environment: the
    // differential and the mutation test with every pick shared, PARITY.md)
    if let (to, true) = w.span()
        && bound_audited()
    {
        let written = w.units_since(from) as u64;
        assert!(
            written >= arms.saturating_mul(CASE_ARM_CHARS) && to >= from,
            "a CASE of {arms} WHEN arms was written in {written} chars: the bound of {CASE_ARM_CHARS} chars an arm \
             does not hold"
        );
    }
    Ok(())
}

/// Whether [`shared_case`] holds its bound to the text it then writes.
fn bound_audited() -> bool {
    static SET: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    cfg!(test) || *SET.get_or_init(|| std::env::var_os("LITE_PICK_BOUND_AUDIT").is_some())
}

// ---- window / aggregate / case

pub fn case_expr<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    whens: &[When],
    otherwise: Option<&SqlExpr>,
) -> Result<(), Refusal> {
    w.append("CASE");
    for wh in whens {
        w.append(" WHEN ");
        d.condition(w, &wh.condition)?;
        w.append(" THEN ").expr(d, &wh.then, 0)?;
    }
    if let Some(o) = otherwise {
        w.append(" ELSE ").expr(d, o, 0)?;
    }
    w.append(" END");
    Ok(())
}

pub fn window_call<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    f: &SqlAgg,
    partition_by: &[SqlExpr],
    order_by: &[SortKey],
    frame: Option<&Frame>,
) -> Result<(), Refusal> {
    match f {
        SqlAgg::Reducer(r) => d.reducer(w, r)?,
        SqlAgg::RankingFn { r#fn, args } | SqlAgg::ValueFn { r#fn, args } => {
            let name = d.aggregate_name(*r#fn);
            w.append(&name).append("(").list(d, args)?.append(")");
        }
    }
    over(d, w, partition_by, order_by, frame)
}

/// A window's `OVER (...)`: its partition, order and frame.
pub fn over<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    partition_by: &[SqlExpr],
    order_by: &[SortKey],
    frame: Option<&Frame>,
) -> Result<(), Refusal> {
    let kw = |k: &str| d.keyword(k);
    w.append(" ").append(&kw("OVER")).append(" (");
    if !partition_by.is_empty() {
        w.append(&kw("PARTITION BY")).append(" ").list(d, partition_by)?;
    }
    if !order_by.is_empty() {
        if !partition_by.is_empty() {
            w.append(" ");
        }
        w.append(&kw("ORDER BY"))
            .append(" ")
            .join(order_by, ", ", |w, k| d.sort_key(w, k))?;
    }
    if let Some(fr) = frame {
        w.append(" ")
            .append(&kw(fr.kind.as_str()))
            .append(" ")
            .append(&kw("BETWEEN"))
            .append(" ");
        write_bound(d, w, &fr.from)?;
        w.append(" ").append(&kw("AND")).append(" ");
        write_bound(d, w, &fr.to)?;
    }
    w.append(")");
    Ok(())
}

/// A frame bound into the writer (Java's `writeBound`, main's fa9ecbe27): an offset the database computes as its
/// expression, parenthesized, so a bound parameter is written at its place (`(? - 1) PRECEDING`); any other as
/// `bound`'s text.
pub fn write_bound<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, b: &Bound) -> Result<(), Refusal> {
    match b {
        Bound::ComputedPreceding { offset } => {
            w.append("(").expr(d, offset, 0)?.append(") ");
            w.append(&d.keyword("PRECEDING"));
        }
        Bound::ComputedFollowing { offset } => {
            w.append("(").expr(d, offset, 0)?.append(") ");
            w.append(&d.keyword("FOLLOWING"));
        }
        other => {
            let text = d.bound(other)?;
            w.append(&text);
        }
    }
    Ok(())
}

/// A window inside the check of its computed offsets (Java's `FrameGuard.guarded`, main's fa9ecbe27): `CASE WHEN <a
/// start after the end> THEN <raise> WHEN <a negative or empty offset> THEN <raise> ELSE <window> END`, the database
/// working out the offsets as upstream checks the numbers it computed; none where its frame has no computed offset or
/// is already inside its check.
pub fn frame_guarded(e: &SqlExpr) -> Result<Option<SqlExpr>, Refusal> {
    let SqlExpr::WindowCall {
        r#fn,
        partition_by,
        order_by,
        frame: Some(f),
        r#type,
    } = e
    else {
        return Ok(None);
    };
    if f.checked || !f.computed() {
        return Ok(None);
    }
    // the raise of a kind (main's D1.1 for #81's frame guard, 637765d6bc): the product writes the kind, the edge its
    // sentence
    let raise = |kind: RaiseKind| {
        crate::build::call(
            SqlFn::Error,
            vec![SqlExpr::RaiseText {
                kind,
                operands: Vec::new(),
                among: Default::default(),
            }],
        )
    };
    let mut whens = Vec::with_capacity(2);
    if let (Some(lo), Some(hi)) = (signed(&f.from)?, signed(&f.to)?) {
        whens.push(crate::build::when(
            crate::build::call(SqlFn::Greater, vec![lo, hi]),
            raise(RaiseKind::WindowFrameInverted),
        ));
    }
    let mut bad: Option<SqlExpr> = None;
    for o in f.offsets() {
        let b = crate::build::call(
            SqlFn::Or,
            vec![
                crate::build::call(SqlFn::IsNull, vec![o.clone()]),
                crate::build::call(SqlFn::Less, vec![o.clone(), crate::build::int_lit(0)]),
            ],
        );
        bad = Some(match bad {
            None => b,
            Some(prev) => crate::build::call(SqlFn::Or, vec![prev, b]),
        });
    }
    if let Some(bad) = bad {
        whens.push(crate::build::when(bad, raise(RaiseKind::WindowFrameOffsetInvalid)));
    }
    let checked = SqlExpr::WindowCall {
        r#fn: r#fn.clone(),
        partition_by: partition_by.clone(),
        order_by: order_by.clone(),
        frame: Some(f.as_checked()),
        r#type: r#type.clone(),
    };
    Ok(Some(crate::build::case_reason(whens, Some(checked), Reason::Raise)))
}

/// A bound's signed place, before the current row negative (Java's `FrameGuard.signed`): none for an unbounded side.
fn signed(b: &Bound) -> Result<Option<SqlExpr>, Refusal> {
    Ok(match b {
        Bound::ComputedPreceding { offset } => Some(crate::build::call(SqlFn::Negate, vec![offset.as_ref().clone()])),
        Bound::ComputedFollowing { offset } => Some(offset.as_ref().clone()),
        Bound::Preceding { offset } => Some(signed_literal(offset, true)),
        Bound::Following { offset } => Some(signed_literal(offset, false)),
        Bound::CurrentRow => Some(crate::build::int_lit(0)),
        Bound::UnboundedPreceding | Bound::UnboundedFollowing => None,
        // an interval frame keeps literal bounds (Frames.intervalBound): never beside a computed one
        Bound::IntervalPreceding { .. } | Bound::IntervalFollowing { .. } => {
            return Err(Refusal::illegal_state("an interval frame bound beside a computed one"));
        }
    })
}

/// Java's `FrameGuard.literal`: a literal frame offset as a number literal, negated before the current row.
fn signed_literal(n: &Offset, negative: bool) -> SqlExpr {
    match n {
        Offset::Int(v) => crate::build::int_lit(if negative { v.wrapping_neg() } else { *v }),
        Offset::Dec(v) => crate::build::decimal_lit(if negative { negated(v) } else { v.clone() }),
        Offset::Float(v) => crate::build::float_lit(if negative { -v.value() } else { v.value() }),
    }
}

/// `BigDecimal.negate()`: the sign turned, a zero kept as it is.
fn negated(v: &BigDecimal) -> BigDecimal {
    let text = v.as_str();
    let zero = text
        .split(['E', 'e'])
        .next()
        .is_some_and(|m| m.chars().all(|c| matches!(c, '0' | '.' | '-' | '+')));
    if zero {
        return v.clone();
    }
    let turned = match text.strip_prefix('-') {
        Some(rest) => rest.to_owned(),
        None => format!("-{text}"),
    };
    BigDecimal::parse(&turned).unwrap_or_else(|_| v.clone())
}

/// A window frame bound.
pub fn bound<D: AnsiSqlRenderer>(d: &D, b: &Bound) -> Result<String, Refusal> {
    Ok(match b {
        Bound::UnboundedPreceding => d.keyword("UNBOUNDED PRECEDING"),
        Bound::Preceding { offset: n } => format!("{} {}", number_text(n), d.keyword("PRECEDING")),
        Bound::CurrentRow => d.keyword("CURRENT ROW"),
        Bound::Following { offset: n } => format!("{} {}", number_text(n), d.keyword("FOLLOWING")),
        Bound::UnboundedFollowing => d.keyword("UNBOUNDED FOLLOWING"),
        Bound::IntervalPreceding { n, unit } => {
            format!("{} {n} {unit} {}", d.keyword("INTERVAL"), d.keyword("PRECEDING"))
        }
        Bound::IntervalFollowing { n, unit } => {
            format!("{} {n} {unit} {}", d.keyword("INTERVAL"), d.keyword("FOLLOWING"))
        }
        // main's (fa9ecbe27): an offset the database computes is an expression, written into the writer
        Bound::ComputedPreceding { .. } | Bound::ComputedFollowing { .. } => {
            return Err(Refusal::illegal_state(
                "a computed frame offset is written by writeBound, into the writer",
            ));
        }
    })
}

/// A Java `Number`'s `toString`.
fn number_text(n: &Offset) -> String {
    match n {
        Offset::Int(v) => v.to_string(),
        Offset::Float(v) => lite_javacompat::double_to_string(v.value()),
        Offset::Dec(v) => v.as_str().to_owned(),
    }
}

/// An aggregate as most databases write it: `name([DISTINCT ]args[ ORDER BY keys])`, `*` for no argument.
pub fn aggregate<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, name: &str, r: &Reducer) -> Result<(), Refusal> {
    let distinct = if r.distinct {
        format!("{} ", d.keyword("DISTINCT"))
    } else {
        String::new()
    };
    w.append(name).append("(").append(&distinct);
    if r.args.is_empty() {
        w.append("*");
    } else {
        w.list(d, &r.args)?;
    }
    if !r.order_by.is_empty() {
        let kw = d.keyword("ORDER BY");
        w.append(" ")
            .append(&kw)
            .append(" ")
            .join(&r.order_by, ", ", |w, k| aggregate_order_key(d, w, k))?;
    }
    w.append(")");
    Ok(())
}

/// Java's `gridReport` (main's, the planner-driver seam program's S3c, 2026-10-30): a raw grid's report written with
/// a REGION per column the grid's result reports (its keyed plan reads them first): COLUMNS one row per column, its
/// label bound from the key and its position; CELLS and TEXTS one row per cell, the grid numbered once
/// (`ROW_NUMBER() OVER ()`), its columns renamed by position in a derived column list (`lc_<k>`), crossed with the
/// positions, each row's cell picked by position and carried as this database's JSON ([`AnsiSqlRenderer::variant_of`])
/// or as its text; ROWS one row per grid row, its cells one list ([`AnsiSqlRenderer::array_of_cells`]). Refused on a
/// dialect not measured to answer it ([`AnsiSqlRenderer::writes_grid_reports`]).
pub fn grid_report<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    grid: &SqlQuery,
    part: GridReportPart,
) -> Result<(), Refusal> {
    if !d.writes_grid_reports() {
        return Err(Refusal::capability(
            "a raw grid's report (its column names, cells, texts or rows) reached a dialect it is not measured on (a \
             column list on a derived table, a JSON value per cell)",
        ));
    }
    // the report's columns spelled as any projected alias is (H2 quotes those always)
    let value = d.alias_ident("value");
    let ord = d.alias_ident("__ord");
    let row = d.alias_ident("__rn");
    let text = cast_type_name(d, &SqlType::Scalar(Scalar::Varchar))?;
    let cell = |c: &mut SqlWriter| -> Result<(), Refusal> {
        c.append("g.lc_").counter()?;
        Ok(())
    };
    match part {
        GridReportPart::Columns => {
            let empty = format!("SELECT CAST(NULL AS {text}) AS {value}, 0 AS {ord} WHERE 1 = 0");
            w.region("", " UNION ALL ", Some(&empty), |w| {
                w.append("SELECT CAST(")
                    .bind_key(0)?
                    .append(&format!(" AS {text}) AS {value}, "))
                    .counter()?
                    .append(&format!(" AS {ord}"));
                Ok(())
            })?;
        }
        GridReportPart::Cells | GridReportPart::Texts => {
            w.append(&format!("SELECT g.{row} AS {row}, o.{ord} AS {ord}, CASE o.{ord}"));
            w.region(" ", " ", Some(" WHEN 0 THEN NULL"), |w| {
                w.append("WHEN ").counter()?.append(" THEN ");
                if part == GridReportPart::Cells {
                    d.variant_of(w, &cell)?;
                } else {
                    w.append("CAST(").piece(&cell)?.append(&format!(" AS {text})"));
                }
                Ok(())
            })?;
            w.append(&format!(
                " END AS {value} FROM (SELECT ROW_NUMBER() OVER () AS {row}, g0.* FROM ("
            ));
            d.query(w, grid, 0)?;
            w.append(&format!(") AS g0) AS g({row}"));
            w.region(", ", ", ", Some(""), |w| {
                w.append("lc_").counter()?;
                Ok(())
            })?;
            w.append(") CROSS JOIN (");
            let empty = format!("SELECT 0 AS {ord} WHERE 1 = 0");
            w.region("", " UNION ALL ", Some(&empty), |w| {
                w.append("SELECT ").counter()?.append(&format!(" AS {ord}"));
                Ok(())
            })?;
            w.append(") AS o");
        }
        GridReportPart::Rows => {
            // one row per grid row, in the grid's own order (nothing renumbers it), its cells one list
            w.append("SELECT ");
            d.array_of_cells(w, &|w: &mut SqlWriter| d.variant_of(w, &cell))?;
            let cells = d.alias_ident("values");
            w.append(&format!(" AS {cells} FROM ("));
            d.query(w, grid, 0)?;
            w.append(") AS g(");
            w.region("", ", ", None, |w| {
                w.append("lc_").counter()?;
                Ok(())
            })?;
            w.append(")");
        }
    }
    Ok(())
}

/// A catalog grid's query: refused unless the dialect's database is proven to answer it.
pub fn catalog<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, catalog: &SqlSource) -> Result<(), Refusal> {
    let _ = (d, w);
    let grid = match catalog {
        SqlSource::Catalog { grid, .. } => grid.as_str(),
        _ => "?",
    };
    Err(Refusal::capability(format!(
        "a {grid} catalog grid (fetchDb*MetaData) reached a dialect without a catalog reading"
    )))
}

/// A lowering-internal pseudo-aggregate reached a renderer: the lowering's bug.
pub fn lowering_marker(r: &Reducer) -> Refusal {
    Refusal::illegal_state(format!("lowering marker {} reached the renderer", r.r#fn))
}

/// Java's `unspelled(r)` (main at `e1ec68ff6f`): an aggregate this dialect writes no spelling of.
pub fn unspelled_aggregate<D: AnsiSqlRenderer>(d: &D, r: &Reducer) -> Refusal {
    Refusal::capability(format!("aggregate {} reached {}: no spelling yet", r.r#fn, d.simple_name()))
}

/// Java's `askedNothingBefore` (main at `e1ec68ff6f`): `ASKED_BEFORE` where no question is answered in more
/// statements than one.
pub fn asked_nothing_before() -> Refusal {
    Refusal::capability(
        "a question that reads what the statement before it asked is written for DuckDB's Iceberg tables alone so far",
    )
}

/// Java's `ofAGivenList` (main at `e1ec68ff6f`): `LIST_HOLDS_OTHER` where the text is no function's -- only a function
/// is given such a list. (Main's base writes `holdsOther` for one before any dialect's `call`, where `takesLists()`:
/// a function's body or a kept text, the deployed views' and functions', refused under the swap and not in this
/// library -- so every such call here is in a statement that is no function's.)
pub fn of_a_given_list<D: AnsiSqlRenderer>(d: &D) -> Refusal {
    Refusal::capability(format!(
        "whether a given list holds another value, in a statement that is no function's, reached {}",
        d.product()
    ))
}

/// A window function as an aggregate: it is a ranking or value function, which `window_call` writes.
pub fn window_function(r: &Reducer) -> Refusal {
    Refusal::illegal_state(format!("{} is a window function: windowCall writes it", r.r#fn))
}

/// A key of an aggregate's own ordering.
pub fn aggregate_order_key<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, k: &SortKey) -> Result<(), Refusal> {
    w.expr(d, &k.expr, 0)?;
    let text = format!(
        " {}{}",
        d.keyword(if k.ascending { "ASC" } else { "DESC" }),
        d.agg_order_null_placement(k)
    );
    w.append(&text);
    Ok(())
}

/// A key with declared null placement keeps it inside the aggregate.
pub fn agg_order_null_placement(k: &SortKey) -> String {
    match k.null_order {
        None => String::new(),
        Some(NullOrder::NullsFirst) => " NULLS FIRST".to_owned(),
        Some(NullOrder::NullsLast) => " NULLS LAST".to_owned(),
    }
}

// ==================================================================
// Lexical
// ==================================================================

/// A string literal; a NUL in the value is spliced as `chr(0)` between quoted segments.
pub fn string_lit(value: &str) -> String {
    if value.contains('\0') {
        let mut sb = String::from("(");
        for (i, part) in value.split('\0').enumerate() {
            if i > 0 {
                sb.push_str(" || chr(0) || ");
            }
            sb.push('\'');
            sb.push_str(&part.replace('\'', "''"));
            sb.push('\'');
        }
        sb.push(')');
        return sb;
    }
    format!("'{}'", value.replace('\'', "''"))
}

/// SQL type to CAST spelling: the scalar leaves the dialect's, the composite rules shared.
///
/// A NAME NO JAVA STRING HOLDS IS REFUSED AS MAIN ENDS ON IT. A type's name is a text of its own, built from its
/// parts' names before any of it is written, so the writer's cap (`writer.rs`) does not see it grow; and a type is
/// shared, not copied (the seam's type table, SEAM.md section 2): a struct that holds one type twice a level is as
/// many records as it has levels and a name twice as long a level. Main's Java builds the same name as a `String`
/// and ends in `java.lang.OutOfMemoryError` where it is longer than a Java array (MEASURED on main's jars, JDK
/// 25.0.4: a type held twice a level under a struct literal at ClickHouse, 24, 32 and 40 levels, `Required array
/// length 2147483639 + ... is too large`; docs/rust-port/SQL_FUZZ.md round 10). Without this the name here grew
/// until the machine had no memory to give (MEASURED at the same input, 32 levels: 32.7 GB resident after 200 s
/// and no end). The bound is the writer's larger one and never below main's: a name of more chars (UTF-16 units)
/// than [`crate::writer::JAVA_TEXT_MAX_LATIN1`] is one no Java `String` of either coder holds.
pub fn cast_type_name<D: AnsiSqlRenderer>(d: &D, t: &SqlType) -> Result<String, Refusal> {
    let name = match t {
        SqlType::Scalar(s) => return d.scalar_type_name(*s),
        SqlType::Decimal { precision, scale } => return Ok(format!("DECIMAL({precision}, {scale})")),
        SqlType::Array { element } => d.array_type_name(&cast_type_name(d, element)?)?,
        SqlType::Map { key, value } => {
            let k = cast_type_name(d, key)?;
            let v = cast_type_name(d, value)?;
            d.map_type_name(&k, &v)
        }
        SqlType::Struct { fields } => struct_name(d, fields)?,
        SqlType::Tagged { .. } => {
            return Err(Refusal::illegal_state(
                "a tagged value is never cast or stored: its tag and slots are its query's columns \
                 (docs/RESULTS_AND_RENDERERS_2026_10_22.md §5a)",
            ));
        }
    };
    type_name_within(name, type_name_most())
}

/// How many struct names one outermost [`cast_type_name`] spells before it starts to hold them: a type of fewer
/// struct types is spelled as it always was, nothing held and nothing allocated for it.
const STRUCT_NAMES_HELD_FROM: usize = 64;

/// The struct names being held under one outermost [`cast_type_name`]: how many struct names deep the call is, how
/// many it has spelled, and -- past [`STRUCT_NAMES_HELD_FROM`] -- each struct type's name by the IDENTITY of its
/// fields (the map holds the fields, so one identity is one type while it lives) and by the dialect that spelled it.
struct StructNames {
    depth: usize,
    spelled: usize,
    held: Option<lite_base::identity::IdMap<std::sync::Arc<[StructField]>, Vec<(lite_base::identity::Addr, String)>>>,
}

thread_local! {
    static STRUCT_NAMES: std::cell::RefCell<StructNames> =
        const { std::cell::RefCell::new(StructNames { depth: 0, spelled: 0, held: None }) };
}

/// One level of [`StructNames`]' depth, left on every path (a refusal, a panic): what is held is dropped with the
/// outermost.
struct StructNamesLevel;

impl Drop for StructNamesLevel {
    fn drop(&mut self) {
        STRUCT_NAMES.with(|n| {
            let mut n = n.borrow_mut();
            n.depth -= 1;
            if n.depth == 0 {
                n.spelled = 0;
                n.held = None;
            }
        });
    }
}

/// A struct type's name, SPELLED ONCE A SHARED TYPE under one outermost [`cast_type_name`]. A type is shared, not
/// copied (the seam's type table): a struct that holds one type twice a level is as many records as it has levels,
/// and spelled through it is two to the levels of work even where the name is a constant (MEASURED: Snowflake's
/// `OBJECT`, a `StructGet` chain over such a type, 40 levels: no end in 90 s at 177 MiB, and none in main's Java,
/// which walks the same way). Past [`STRUCT_NAMES_HELD_FROM`] struct names a name is taken from what the call has
/// already spelled for the same fields and the same dialect: the same text, by as many spellings as there are types.
fn struct_name<D: AnsiSqlRenderer>(d: &D, fields: &std::sync::Arc<[StructField]>) -> Result<String, Refusal> {
    let dialect = lite_base::identity::addr_of(d);
    let held = STRUCT_NAMES.with(|n| {
        let mut n = n.borrow_mut();
        n.depth += 1;
        n.spelled += 1;
        n.held
            .as_ref()
            .and_then(|h| h.get(fields))
            .and_then(|names| names.iter().find(|(at, _)| *at == dialect).map(|(_, name)| name.clone()))
    });
    let _level = StructNamesLevel;
    if let Some(name) = held {
        return Ok(name);
    }
    let name = d.struct_type_name(fields)?;
    STRUCT_NAMES.with(|n| {
        let mut n = n.borrow_mut();
        if n.spelled > STRUCT_NAMES_HELD_FROM {
            n.held
                .get_or_insert_with(lite_base::identity::IdMap::new)
                .get_or_insert_with(fields.clone(), Vec::new)
                .push((dialect, name.clone()));
        }
    });
    Ok(name)
}

/// The most chars a type's name is (the writer's larger limit; a unit test sets a smaller one for its thread,
/// which cannot build 2 GiB a case).
pub(crate) fn type_name_most() -> usize {
    #[cfg(test)]
    if let Some(most) = TYPE_NAME_MOST.with(|m| m.get()) {
        return most;
    }
    crate::writer::JAVA_TEXT_MAX_LATIN1
}

#[cfg(test)]
thread_local! {
    pub(crate) static TYPE_NAME_MOST: std::cell::Cell<Option<usize>> = const { std::cell::Cell::new(None) };
}

/// `name`, or the writer's cap's refusal where it is longer than `most` chars (UTF-16 units; a name's UTF-8 bytes
/// are never fewer, so a name of `most` bytes or fewer costs one comparison).
pub(crate) fn type_name_within(name: String, most: usize) -> Result<String, Refusal> {
    if name.len() > most && crate::statement::utf16_len(&name) > most {
        return Err(crate::writer::text_past_the_cap(most, name.chars().any(|c| c > '\u{ff}')));
    }
    Ok(name)
}

/// A struct type's fields, each its name spelled and its type spelled.
///
/// A struct's name holds each of its fields' type names whole (every dialect that asks this joins them), so where
/// they are together longer than a Java `String` the struct's name is, and it is refused here, before it is joined
/// ([`cast_type_name`]'s bound; this keeps the memory of the refusal near the limit itself).
pub fn struct_fields<D: AnsiSqlRenderer>(d: &D, fields: &[StructField]) -> Result<Vec<(String, String)>, Refusal> {
    let most = type_name_most();
    let (mut bytes, mut out) = (0usize, Vec::with_capacity(fields.len()));
    for f in fields {
        let t = cast_type_name(d, &f.r#type)?;
        bytes = bytes.saturating_add(t.len());
        out.push((d.ident(&f.name), t));
        if bytes > most {
            let chars: usize = out.iter().map(|(_, t)| crate::statement::utf16_len(t)).sum();
            if chars > most {
                let wide = out.iter().any(|(n, t)| n.chars().chain(t.chars()).any(|c| c > '\u{ff}'));
                return Err(crate::writer::text_past_the_cap(most, wide));
            }
        }
    }
    Ok(out)
}

/// A date format in strftime codes.
pub fn strftime_text(parts: &[DateFmt]) -> String {
    let mut out = String::new();
    for p in parts {
        out.push_str(match p {
            DateFmt::Text { s } => s,
            DateFmt::Part(part) => match part {
                DateFmtPart::Year4 => "%Y",
                DateFmtPart::Month2 => "%m",
                DateFmtPart::Day2 => "%d",
                DateFmtPart::Hour2 => "%H",
                DateFmtPart::Min2 => "%M",
                DateFmtPart::Sec2 => "%S",
                DateFmtPart::SubsecMicro => "%f",
                DateFmtPart::SubsecNano => "%n",
                DateFmtPart::SubsecMin => "%g",
                DateFmtPart::MonthAbbrev => "%b",
                DateFmtPart::MonthName => "%B",
                DateFmtPart::WeekdayName => "%A",
                DateFmtPart::Hour12 => "%I",
                DateFmtPart::Hour12Nopad => "%-I",
                DateFmtPart::Ampm => "%p",
            },
        });
    }
    out
}

/// Whether `e` is an INSTANT for `SqlFn::Timezone`'s two meanings, DuckDB's `timezone(zone, t)` (Java's
/// `zonedInstant`, main's S3, A6): a plain `t` read as a wall time in the zone is an instant, and an instant becomes the
/// zone's wall time, a plain value. An operand is an instant by its type (a zoned timestamp) or as a `timezone()` of a
/// plain one -- the inner call is typed plain though it is an instant.
pub fn zoned_instant(e: &SqlExpr) -> bool {
    if let SqlExpr::Call {
        r#fn: SqlFn::Timezone,
        args,
        ..
    } = e
        && args.len() == 2
    {
        return !zoned_instant(&args[1]);
    }
    matches!(
        e.r#type(),
        TypeFact::Typed {
            r#type: SqlType::Scalar(Scalar::Timestamptz),
            ..
        }
    )
}

/// Java's `varcharCast(x)` written (main's `a58084cd9`): `x` as the VARCHAR cast a dialect wrote for a Decimal's or a
/// Number's text until the Lowerer marked it (`SqlFn.DECIMAL_TO_TEXT`), at `parent_prec`.
pub fn varchar_cast<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    x: &SqlExpr,
    parent_prec: i32,
) -> Result<(), Refusal> {
    w.expr(
        d,
        &crate::build::cast(x.clone(), SqlType::Scalar(Scalar::Varchar)),
        parent_prec,
    )?;
    Ok(())
}

/// `iso`, a date-time literal's text, with no fraction digit past the digits this database's literal keeps (Java's
/// `keptFraction`, main's S181 of 2026-11-10, A7): zeros past them dropped (they are no digit of the value), any other
/// digit past them refused by name -- the value, its digits and the digits kept; never cut and never sent for the
/// database to round.
pub fn kept_fraction<D: AnsiSqlRenderer>(d: &D, iso: &str) -> Result<String, Refusal> {
    // by UTF-16 unit, a digit as Java's Character.isDigit says
    let units: Vec<u16> = iso.encode_utf16().collect();
    let Some(dot) = units.iter().rposition(|&u| u == u16::from(b'.')) else {
        return Ok(iso.to_owned());
    };
    let mut end = dot + 1;
    while end < units.len() && lite_javacompat::character::is_digit(units[end]) {
        end += 1;
    }
    let written = end - dot - 1;
    let mut significant = written;
    while significant > 0 && units[dot + significant] == u16::from(b'0') {
        significant -= 1;
    }
    let kept = usize::try_from(d.literal_fraction_digits()).unwrap_or(0);
    if significant > kept {
        return Err(Refusal::capability(format!(
            "the date-time {iso} has {significant} fraction digits; {} keeps {kept}: refused, never cut (S181)",
            d.simple_name()
        )));
    }
    if written <= kept {
        return Ok(iso.to_owned());
    }
    let head = if kept == 0 {
        &units[..dot]
    } else {
        &units[..dot + 1 + kept]
    };
    Ok(format!(
        "{}{}",
        String::from_utf16_lossy(head),
        String::from_utf16_lossy(&units[end..])
    ))
}

/// A plan parameter's placeholder (Java's `placeholder`; D1, P4 `4793298ba`): typed by its DECLARED Pure type, never
/// by the value. A parameter of a declared kind this dialect types ([`AnsiSqlRenderer::parameter_type`]) is cast to
/// it, a date or date-time bound as its text; any other is bound bare. A slot that keeps fewer than nine digits of a
/// second refuses a finer value by the statement's own raise (S181): the text's digits past the kept ones must be
/// zeros, and the database reads the text without them.
pub fn placeholder<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, p: &PlanParam<'_>) -> Result<(), Refusal> {
    let declared = p.declared;
    let r#type = match declared {
        None => None,
        Some(kind) => d.parameter_type(kind)?,
    };
    let Some(r#type) = r#type else {
        let bind = scalar_bind(p)?;
        w.bind(bind);
        return Ok(());
    };
    let as_text = r#type.as_text;
    let kept = as_text.and_then(|t| t.fraction);
    let (Some(as_text), Some(kept)) = (as_text, kept.filter(|k| *k < 9)) else {
        let bind = match as_text {
            None => scalar_bind(p)?,
            Some(t) => text_bind(p, t)?,
        };
        w.append("CAST(")
            .bind(bind)
            .append(" AS ")
            .append(&r#type.name)
            .append(")");
        return Ok(());
    };
    let text = cast_type_name(d, &SqlType::Scalar(Scalar::Varchar))?;
    let past = 9 - kept;
    let kind = if declared == Some(DeclaredKind::Date) {
        "Date"
    } else {
        "DateTime"
    };
    // PARAMETER_FRACTION_NOT_KEPT: its facts the operands -- the kind, the parameter's name, the database, the digits
    // it keeps (main's BE-P, merged 2026-11-30)
    let raise = crate::build::call(
        SqlFn::Error,
        vec![SqlExpr::RaiseText {
            kind: RaiseKind::ParameterFractionNotKept,
            operands: vec![
                crate::build::string_lit(kind),
                crate::build::string_lit(p.name),
                crate::build::string_lit(d.product()),
                crate::build::int_lit(i64::from(kept)),
            ],
            among: Default::default(),
        }],
    );
    let value = |w: &mut SqlWriter| -> Result<(), Refusal> {
        w.append("CAST(")
            .bind(text_bind(p, as_text)?)
            .append(&format!(" AS {text})"));
        Ok(())
    };
    let length = |w: &mut SqlWriter| -> Result<(), Refusal> {
        w.append("LENGTH(");
        value(w)?;
        w.append(")");
        Ok(())
    };
    // the text has a time where it is longer than a date's (at most 12: a sign and five digits of a year)
    w.append("CAST(CASE WHEN ");
    length(w)?;
    w.append(" > 19 AND SUBSTRING(");
    value(w)?;
    w.append(", ");
    length(w)?;
    w.append(&format!(" - {}) <> '{}' THEN ", past - 1, "0".repeat(past as usize)))
        .expr(d, &raise, 0)?
        .append(" WHEN ");
    length(w)?;
    w.append(" > 19 THEN SUBSTRING(");
    value(w)?;
    w.append(", 1, ");
    length(w)?;
    // the kept digits, and the point with them where none is kept
    w.append(&format!(" - {}) ELSE ", if kept == 0 { past + 1 } else { past }));
    value(w)?;
    w.append(" END AS ").append(&r#type.name).append(")");
    Ok(())
}

/// A placeholder's declared cast (Java's `AnsiSqlRenderer.ParameterType`): the SQL type's name, and how the value is
/// bound as text (none: as it is).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParameterType {
    pub name: String,
    pub as_text: Option<AsText>,
}

impl ParameterType {
    /// A type its value is bound to as it is.
    pub fn bare(name: &str) -> ParameterType {
        ParameterType {
            name: name.to_owned(),
            as_text: None,
        }
    }

    /// A type its value is bound to as its text, `fraction` the digits of a second the slot keeps (none: all nine).
    pub fn text(name: &str, fraction: Option<i32>) -> ParameterType {
        ParameterType {
            name: name.to_owned(),
            as_text: Some(AsText { fraction }),
        }
    }
}

/// The SQL type a placeholder of a parameter declared `kind` is cast to (Java's base `parameterType`): a number bare
/// (none); a Date and a DateTime refused by name -- each dialect writes its own, and one that has not is refused, never
/// given another's spelling (the re-audit's B-1, 2026-11-09).
pub fn parameter_type<D: AnsiSqlRenderer>(d: &D, kind: DeclaredKind) -> Result<Option<ParameterType>, Refusal> {
    match kind {
        DeclaredKind::Float | DeclaredKind::Decimal | DeclaredKind::Number => Ok(None),
        DeclaredKind::Date | DeclaredKind::DateTime => Err(Refusal::capability(format!(
            "a {kind} parameter: {} writes no placeholder for its declared type",
            d.simple_name()
        ))),
    }
}

/// `scalar_bind` of a date or date-time bound as its text (Java's `textBind`).
pub fn text_bind(p: &PlanParam<'_>, as_text: AsText) -> Result<Bind, Refusal> {
    let one = scalar_bind(p)?;
    let Binding::One {
        null_type, declared, ..
    } = one.binding
    else {
        unreachable!("scalar_bind binds one value")
    };
    Ok(Bind {
        parameter: one.parameter,
        binding: Binding::One {
            null_type,
            as_text: Some(as_text),
            declared,
        },
    })
}

/// A plan parameter bound as one value; what one value cannot carry is refused by name.
pub fn scalar_bind(p: &PlanParam<'_>) -> Result<Bind, Refusal> {
    // (a RAW parameter and an enum parameter's mapping function, refused here: gone with legend-engine's template
    // parameter on main, L-B.PlanParam, merged 2026-11-30)
    Ok(Bind {
        parameter: p.name.to_owned(),
        binding: Binding::One {
            null_type: null_type(p)?,
            as_text: None,
            declared: p.declared,
        },
    })
}

/// The JDBC type an absent value of `p` is bound as: its type's; for a parameter of a declared kind, that kind's
/// (main's `nullType`, P4, `4793298ba`). Refused by name for a parameter of neither (a legacy plan's template parameter).
pub fn null_type(p: &PlanParam<'_>) -> Result<String, Refusal> {
    if let TypeFact::Typed { r#type, .. } = p.r#type {
        return jdbc_type(r#type, p.name);
    }
    let Some(declared) = p.declared else {
        return Err(Refusal::capability(format!(
            "plan parameter '{}' has no type and no declared kind: not bound",
            p.name
        )));
    };
    Ok(match declared {
        DeclaredKind::Float | DeclaredKind::Decimal | DeclaredKind::Number => "DECIMAL",
        DeclaredKind::Date => "DATE",
        DeclaredKind::DateTime => "TIMESTAMP",
    }
    .to_owned())
}

/// `t`'s JDBC type name, for a parameter's null.
fn jdbc_type(t: &SqlType, parameter: &str) -> Result<String, Refusal> {
    let refuse = |what: &str| Err(Refusal::capability(format!("plan parameter '{parameter}' is {what}")));
    match t {
        SqlType::Scalar(s) => match s {
            Scalar::Boolean
            | Scalar::Integer
            | Scalar::Bigint
            | Scalar::Double
            | Scalar::Varchar
            | Scalar::Date
            | Scalar::Timestamp
            | Scalar::Time => Ok(s.as_str().to_owned()),
            Scalar::Hugeint | Scalar::Timestamptz | Scalar::Json | Scalar::TemporalText | Scalar::DecimalText => {
                refuse(&format!("typed {s}, which no parameter is bound as"))
            }
        },
        SqlType::Decimal { .. } => Ok("DECIMAL".to_owned()),
        SqlType::Array { .. } => refuse("a list: bound as one array, never as one value"),
        SqlType::Map { .. } => refuse("a map, which no parameter is bound as"),
        SqlType::Struct { .. } => refuse("a struct, which no parameter is bound as"),
        SqlType::Tagged { .. } => refuse("a tagged value, which no parameter is bound as"),
    }
}

/// `needle = ANY(?)`: a list parameter bound as one array of its element type.
pub fn any_of<D: AnsiSqlRenderer>(
    d: &D,
    w: &mut SqlWriter,
    needle: &SqlExpr,
    list: &PlanParam<'_>,
    parent_prec: i32,
) -> Result<(), Refusal> {
    let TypeFact::Typed {
        r#type: SqlType::Array { element },
        ..
    } = list.r#type
    else {
        return Err(not_a_list(list));
    };
    let SqlType::Scalar(element) = element.as_ref() else {
        return Err(not_a_list(list));
    };
    // a date's or a date-time's elements are the driver's timestamps, which no statement's raise reads: the digits of
    // a second its database keeps of one, the plan's, which the runner holds each element to (S181)
    let fraction = if matches!(element, Scalar::Timestamp | Scalar::Date) {
        let kept = d
            .parameter_type(DeclaredKind::DateTime)?
            .and_then(|t| t.as_text)
            .and_then(|t| t.fraction);
        kept.filter(|k| *k < 9)
    } else {
        None
    };
    let wrap = 4 < parent_prec;
    if wrap {
        w.append("(");
    }
    let bind = Bind {
        parameter: list.name.to_owned(),
        binding: Binding::Array {
            element_sql_type: element.as_str().to_owned(),
            fraction,
        },
    };
    w.expr(d, needle, 5)?.append(" = ANY(").bind(bind).append(")");
    if wrap {
        w.append(")");
    }
    Ok(())
}

fn not_a_list(list: &PlanParam<'_>) -> Refusal {
    Refusal::capability(format!(
        "plan parameter '{}' is not a list parameter (an array of a named element type): it is not bound as a whole \
         list",
        list.name
    ))
}

/// A parameter written where one value goes: a list parameter is refused by name.
fn one_value<'a>(p: &PlanParam<'a>) -> Result<PlanParam<'a>, Refusal> {
    if let TypeFact::Typed {
        r#type: SqlType::Array { .. },
        ..
    } = p.r#type
    {
        return Err(Refusal::capability(format!(
            "list parameter '{}' is bound only as a whole list (in, contains); written where one value goes, it is \
             not bound",
            p.name
        )));
    }
    Ok(*p)
}

/// A composite arm whose spelling expands to operator text: parenthesized whenever an enclosing operator binds.
pub fn op(
    w: &mut SqlWriter,
    parent_prec: i32,
    body: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
) -> Result<(), Refusal> {
    if parent_prec > 0 {
        w.append("(");
    }
    body(w)?;
    if parent_prec > 0 {
        w.append(")");
    }
    Ok(())
}

/// A subquery written inline (EXISTS / scalar position): single-line mode while it is written.
pub fn inline<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, q: &SqlQuery) -> Result<(), Refusal> {
    let previous = d.ansi_state().inline.replace(true);
    let written = d.query(w, q, 0);
    d.ansi_state().inline.set(previous);
    written
}

/// A table name; a schema-qualified one quotes each part unconditionally.
pub fn table_name<D: AnsiSqlRenderer>(d: &D, name: &str, quoting: NameQuoting) -> String {
    match name.find('.') {
        Some(dot) if dot > 0 => format!("{}.{}", d.delimited(&name[..dot]), d.delimited(&name[dot + 1..])),
        _ => {
            if quoting.table {
                d.delimited(name)
            } else {
                d.ident(name)
            }
        }
    }
}

/// A column name at a reference: a declared-quoted physical name delimited, any other by `ident`.
pub fn column_name<D: AnsiSqlRenderer>(d: &D, c: &Column) -> String {
    if c.origin == Some(Origin::PhysicalQuoted) {
        d.delimited(&c.name)
    } else {
        d.ident(&c.name)
    }
}

/// `name` as a delimited identifier: always quoted, its body escaped as the database's own lexer reads a delimited
/// identifier (its `delimited_body`).
pub fn delimited<D: AnsiSqlRenderer>(d: &D, name: &str) -> String {
    let q = d.lexicon().quote_char();
    let body = d.delimited_body(name);
    let mut out = String::with_capacity(body.len() + 2 * q.len_utf8());
    out.push(q);
    out.push_str(&body);
    out.push(q);
    out
}

/// `name` escaped for the inside of a delimited identifier (Java's base `delimitedBody`): the quote character doubled.
pub fn delimited_body<'n, D: AnsiSqlRenderer>(d: &D, name: &'n str) -> Cow<'n, str> {
    doubled(name, d.lexicon().quote_char())
}

/// `name` with each `q` doubled (`name.replace(q, qq)`): the name itself where it holds no `q` (no string made:
/// a delimited identifier was two strings, its body and the quoted whole), else one string.
fn doubled(name: &str, q: char) -> Cow<'_, str> {
    if !name.contains(q) {
        return Cow::Borrowed(name);
    }
    let mut out = String::with_capacity(name.len() + 2 * q.len_utf8());
    for c in name.chars() {
        out.push(c);
        if c == q {
            out.push(q);
        }
    }
    Cow::Owned(out)
}

/// Whether `interior` holds `q` only doubled: read left to right, pairs taken as they come, none is left over
/// (`!interior.replace(qq, "").contains(q)`) -- every run of `q` is of even length. No string made.
fn only_doubled(interior: &str, q: char) -> bool {
    let mut run = 0usize;
    for c in interior.chars() {
        if c == q {
            run += 1;
        } else {
            if run % 2 == 1 {
                return false;
            }
            run = 0;
        }
    }
    run.is_multiple_of(2)
}

/// Whether `name` is ALREADY a delimited identifier in `quote` (Java's `quotedIdentifier`, main's C4 audit): it starts
/// and ends with the quote, and its interior holds that quote only doubled, so the database's lexer reads one
/// identifier and nothing after it. The one check every pre-quoted shortcut asks.
pub fn quoted_identifier(name: &str, quote: char) -> bool {
    // (Java reads UTF-16 units: a quote of one unit, the name's first and last unit that quote -- of two units at
    // least. A unit that is such a quote is a whole character, so the name's first and last characters are read, and
    // the interior between them is the units' between; no list of units or string is made.)
    if quote.len_utf16() != 1 {
        return false;
    }
    let Some(interior) = name.strip_prefix(quote).and_then(|rest| rest.strip_suffix(quote)) else {
        return false;
    };
    only_doubled(interior, quote)
}

/// Quote only when necessary, per this dialect's lexicon.
pub fn ident<D: AnsiSqlRenderer>(d: &D, name: &str) -> String {
    if is_plain(name) && !reserved_word(d.lexicon(), name) {
        return name.to_owned();
    }
    let q = d.lexicon().quote_char();
    // a quote-bearing identity is already its own spelling, when its interior is a valid quoted body
    if name.len() > 1 && name.starts_with(q) && name.ends_with(q) {
        let interior = &name[q.len_utf8()..name.len() - q.len_utf8()];
        if only_doubled(interior, q) {
            return name.to_owned();
        }
    }
    let body = doubled(name, q);
    let mut out = String::with_capacity(body.len() + 2 * q.len_utf8());
    out.push(q);
    out.push_str(&body);
    out.push(q);
    out
}

/// Whether a plain name (ASCII), lower-cased, is one of the lexicon's reserved words: a short name is lower-cased
/// where it is read, no string made.
fn reserved_word(lexicon: &crate::renderer::Lexicon, name: &str) -> bool {
    let mut buffer = [0u8; 64];
    match buffer.get_mut(..name.len()) {
        Some(lower) if name.is_ascii() => {
            lower.copy_from_slice(name.as_bytes());
            lower.make_ascii_lowercase();
            lexicon.is_reserved(std::str::from_utf8(lower).expect("ASCII"))
        }
        _ => lexicon.is_reserved(&name.to_ascii_lowercase()),
    }
}

/// `[A-Za-z_][A-Za-z0-9_]*`, the whole name.
fn is_plain(name: &str) -> bool {
    let mut bytes = name.bytes();
    match bytes.next() {
        Some(b) if b.is_ascii_alphabetic() || b == b'_' => bytes.all(|b| b.is_ascii_alphanumeric() || b == b'_'),
        _ => false,
    }
}

/// A clause separator: a newline and the depth's indent, or one space in single-line mode.
pub fn nl<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, depth: usize) {
    if d.ansi_state().inline.get() {
        w.append(" ");
    } else {
        w.append("\n").append(&"  ".repeat(depth));
    }
}

// ==================================================================
// DDL and DML
// ==================================================================

pub fn render_ddl<D: AnsiSqlRenderer>(d: &D, ddl: &SqlDdl) -> Result<String, Refusal> {
    Ok(match ddl {
        SqlDdl::CreateTable {
            schema,
            table,
            quoting,
            columns,
            temporary,
            if_not_exists,
        } => {
            let mut sb = String::from(if *temporary {
                "Create Temporary Table "
            } else {
                "Create Table "
            });
            // main's CreateTable.ifNotExists (e1ec68ff6f): `.append(ct.ifNotExists() ? "if not exists " : "")`
            sb.push_str(if *if_not_exists { "if not exists " } else { "" });
            sb.push_str(&ddl_qualified(d, schema.as_deref(), table, *quoting));
            sb.push('(');
            sb.push_str(&d.ddl_columns(columns)?);
            let pks: Vec<String> = columns
                .iter()
                .filter(|c| c.primary_key)
                .map(|c| d.ddl_key_identifier(&c.name, c.declared_quoted))
                .collect();
            if !pks.is_empty() {
                // the engine joins the pk names with a bare comma
                sb.push_str(", PRIMARY KEY(");
                sb.push_str(&pks.join(","));
                sb.push(')');
            }
            sb.push(')');
            sb.push_str(&d.ddl_table_options(ddl));
            sb.push(';');
            sb
        }
        // a session's own table's drop its dialect's words (main's b820ed841: ClickHouse's DROP TEMPORARY TABLE)
        SqlDdl::DropTable {
            schema,
            table,
            quoting,
            temporary,
        } => {
            format!(
                "{}{};",
                if *temporary {
                    d.drop_temporary_table()
                } else {
                    "Drop table if exists ".to_owned()
                },
                ddl_qualified(d, schema.as_deref(), table, *quoting)
            )
        }
        // main's two hooks (#153): a dialect whose database does more, or less, writes its own
        SqlDdl::CreateSchema {
            schema,
            quoted,
            if_not_exists,
        } => d.create_schema(schema, *quoted, *if_not_exists)?,
        SqlDdl::DropSchema { schema, quoted } => d.drop_schema(schema, *quoted)?,
    })
}

/// A schema's creation (Java's `createSchema`, main's #153 `94bae0851c`): the ANSI statement, `IF NOT EXISTS` only where
/// the statement says it.
pub fn create_schema<D: AnsiSqlRenderer>(d: &D, schema: &str, quoted: bool, if_not_exists: bool) -> String {
    format!(
        "Create Schema {}{};",
        if if_not_exists { "if not exists " } else { "" },
        d.stored_name(schema, quoted)
    )
}

/// A schema's drop with what it holds (Java's `dropSchema`, main's #153): the ANSI statement.
pub fn drop_schema<D: AnsiSqlRenderer>(d: &D, schema: &str, quoted: bool) -> String {
    format!("Drop schema if exists {} cascade;", d.stored_name(schema, quoted))
}

/// Java's `render(SqlDml)`: a text, its raises numbered as a statement's are and the sites dropped (`render`'s rule).
pub fn render_dml<D: AnsiSqlRenderer>(d: &D, dml: &SqlDml) -> Result<String, Refusal> {
    collecting_sites(d, || dml_text(d, dml), |text, _| Ok(text))
}

fn dml_text<D: AnsiSqlRenderer>(d: &D, dml: &SqlDml) -> Result<String, Refusal> {
    match dml {
        SqlDml::InsertValues {
            schema,
            table,
            quoting,
            columns,
            quoted_columns,
            rows,
        } => {
            let mut w = SqlWriter::new();
            let head = format!(
                "INSERT INTO {}{} VALUES ",
                ddl_qualified(d, schema.as_deref(), table, *quoting),
                dml_columns(d, columns, quoted_columns)
            );
            w.append(&head);
            for (r, row) in rows.iter().enumerate() {
                w.append(if r == 0 { "(" } else { ", (" }).list(d, row)?.append(")");
            }
            w.append(";");
            let insert = w.into_statement()?;
            if !insert.binds.is_empty() {
                return Err(Refusal::capability(format!(
                    "plan parameters {} in a DML row: a row holds values, and a DML statement is text",
                    list_text(&insert.binds)
                )));
            }
            Ok(insert.sql)
        }
        SqlDml::InsertFromTable {
            schema,
            table,
            quoting,
            columns,
            quoted_columns,
            source,
        } => Ok(format!(
            "INSERT INTO {}{} SELECT * FROM {};",
            ddl_qualified(d, schema.as_deref(), table, *quoting),
            dml_columns(d, columns, quoted_columns),
            d.ident(source)
        )),
        SqlDml::DeleteAll { schema, table, quoting } => Ok(format!(
            "DELETE FROM {};",
            ddl_qualified(d, schema.as_deref(), table, *quoting)
        )),
        SqlDml::CreateTempTableAs { .. } => d.temp_table_as(dml)?.into_text(),
        SqlDml::InsertSelect { .. } => d.insert_select(dml)?.into_text(),
        SqlDml::Update { .. } => d.update(dml)?.into_text(),
        SqlDml::DeleteWhere { .. } => d.delete_where(dml)?.into_text(),
        SqlDml::Merge { .. } => d.merge(dml)?.into_text(),
        SqlDml::LoadCsv { .. } => Ok(d.csv_load(dml)?.statements.join(";\n")),
        // main's (8e28de26d): a host's copy of a query's rows, each dialect's
        SqlDml::CreateTableAs { .. } => d.table_as(dml)?.into_text(),
    }
}

/// `columns` as a table's column list, each its name, type and nullability as this dialect's DDL spells them (Java's
/// `ddlColumns`).
pub fn ddl_columns<D: AnsiSqlRenderer>(d: &D, columns: &[lite_sql::DdlColumn]) -> Result<String, Refusal> {
    let mut sb = String::new();
    for (i, col) in columns.iter().enumerate() {
        if i > 0 {
            sb.push_str(&d.ddl_column_separator());
        }
        sb.push_str(&d.ddl_identifier(&col.name, col.declared_quoted));
        sb.push(' ');
        sb.push_str(&d.ddl_type(&col.r#type)?);
        sb.push_str(&d.ddl_nullability(col.primary_key || col.not_null));
    }
    Ok(sb)
}

/// The standard `CREATE TABLE [schema.]table AS <query>` (Java's `createTableAs`, main's 8e28de26d), for a dialect whose
/// database runs it: each name delimited, the query written as this dialect writes a query statement -- its passes
/// applied, its result's columns labeled (the statement's own root), each plan parameter bound where it is written.
pub fn create_table_as<D: AnsiSqlRenderer>(d: &D, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
    let SqlDml::CreateTableAs { schema, table, query } = dml else {
        return Err(not_the_statement("a snapshot's copy"));
    };
    let mut w = SqlWriter::new();
    w.append("CREATE TABLE ");
    if let Some(schema) = schema {
        let s = d.delimited(schema);
        w.append(&s).append(".");
    }
    let t = d.delimited(table);
    w.append(&t).append(" AS ");
    let q = labeled(d, passed(d, query.clone())?)?;
    d.query(&mut w, &q, 0)?;
    Ok(w)
}

/// The query, each column its result answers labeled (Java's `labeled`, main's result labels of 2026-11-12: THE
/// RESULT'S NAMES ARE ITS COLUMNS' PURE NAMES): a column projected under its own name, unlabeled until now, carries
/// that name as its label; a star at the root is spelled as the columns it passes through, each labeled. Only the root
/// is labeled (a WITH's body, each branch of a union); a star over a source that declares no columns (a person's raw
/// SQL) answers that SQL's own names and is left as it is. Itself where the dialect labels no result
/// (`labels_results`).
pub fn labeled<D: AnsiSqlRenderer>(d: &D, q: SqlQuery) -> Result<SqlQuery, Refusal> {
    if !d.labels_results() {
        return Ok(q);
    }
    labeled_query(q)
}

fn labeled_query(q: SqlQuery) -> Result<SqlQuery, Refusal> {
    Ok(match q {
        SqlQuery::With(w) => SqlQuery::With(crate::build::with(w.ctes, labeled_query(*w.body)?, w.recursive)?),
        SqlQuery::Union(u) => {
            let branches = u
                .branches
                .into_iter()
                .map(labeled_query)
                .collect::<Result<Vec<_>, _>>()?;
            SqlQuery::Union(crate::build::union(branches, u.all, u.outputs)?)
        }
        SqlQuery::Select(s) => SqlQuery::Select(labeled_select(s)?),
    })
}

/// `s`, each column it answers labeled (Java's `labeledSelect`); itself when every one already is.
/// (The select stays in its box and its projections are moved, none copied: one left as it is goes back as it came.)
fn labeled_select(mut s: Box<SqlSelect>) -> Result<Box<SqlSelect>, Refusal> {
    let star = crate::build::projection(crate::build::star(None), None, None)?;
    let starless = s.projections.is_empty();
    let ps = if starless {
        vec![star]
    } else {
        std::mem::take(&mut s.projections)
    };
    let mut out = Vec::with_capacity(ps.len());
    let mut changed = false;
    for p in ps {
        let mut spelled = Vec::new();
        let whole = match &p.expr {
            SqlExpr::Star { table, .. } => starred(&s.from, table.as_deref(), &[], false, &mut spelled)?,
            SqlExpr::StarExcept { table, except, .. } => {
                starred(&s.from, table.as_deref(), except, false, &mut spelled)?
            }
            _ => false,
        };
        if matches!(p.expr, SqlExpr::Star { .. } | SqlExpr::StarExcept { .. }) {
            // a star over a source that declares no columns (a person's raw SQL) answers that source's own names: it
            // is kept whole, never spelled as the other sources' columns alone, and the select's other columns are
            // still labeled (main's B close audit, SHOULD-FIX 1, 2026-11-12)
            if whole && !spelled.is_empty() {
                out.extend(spelled);
                changed = true;
            } else {
                out.push(p);
            }
        } else if p.alias.is_none()
            && !per_key(&p)
            && let Some(name) = projection_output_name(&p)
        {
            out.push(crate::build::projection(p.expr, Some(name), p.out)?);
            changed = true;
        } else {
            out.push(p);
        }
    }
    if changed {
        // `withProjections`: refused for an empty list
        if out.is_empty() {
            return Err(Refusal::illegal_argument(
                "withProjections(empty): a star frame's outputs are caller knowledge — use withOutputs",
            ));
        }
        s.projections = out;
        crate::build::select_in(&mut s)?;
    } else if !starless {
        s.projections = out;
    }
    Ok(s)
}

/// `SqlSelect.Projection.outputName()`: the alias, else a bare column's own name (a stored read's column's), else
/// none.
fn projection_output_name(p: &Projection) -> Option<String> {
    match (&p.alias, &p.expr) {
        (Some(a), _) => Some(a.clone()),
        (None, SqlExpr::Column(c)) => Some(c.name.clone()),
        (None, SqlExpr::StoredRead { column, .. }) => Some(column.name.clone()),
        _ => None,
    }
}

/// The columns a star over `table` (none: every source) passes through from `src`, each a labeled projection, but
/// those named in `except`: a join's sides in turn, a padded side's columns nullable (as the select's own outputs
/// expand a star). False when a source it reads declares no columns, whose names only the database knows (Java's
/// `starred`; visible to the crate since main's #150: DuckDB's ORDER BY by name reads a star's labels).
pub(crate) fn starred(
    src: &SqlSource,
    table: Option<&str>,
    except: &[String],
    padded: bool,
    into: &mut Vec<Projection>,
) -> Result<bool, Refusal> {
    if let SqlSource::Join { left, right, kind, .. } = src {
        let l = starred(left, table, except, padded || crate::typing::pads_left(*kind), into)?;
        let r = starred(right, table, except, padded || crate::typing::pads_right(*kind), into)?;
        return Ok(r && l);
    }
    if matches!(src, SqlSource::Dual) {
        return Ok(true);
    }
    let alias = crate::typing::source_alias(src)?;
    if table.is_some_and(|t| t != alias) {
        return Ok(true);
    }
    let outputs = crate::typing::source_outputs(src);
    if outputs.is_empty() {
        return Ok(false);
    }
    for c in outputs {
        if except.contains(&c.name) {
            continue;
        }
        let slot = if padded && !c.nullable {
            OutputCol {
                nullable: true,
                ..c.clone()
            }
        } else {
            c.clone()
        };
        let column = SqlExpr::Column(crate::build::column_of(Some(alias), &slot));
        into.push(crate::build::projection(column, Some(c.name.clone()), Some(slot))?);
    }
    Ok(true)
}

/// The base's CSV load (Java's `AnsiSqlRenderer.csvLoad`, main's A3): refused by name -- the database reads no file of
/// the runner's (option 1, main's ruling of 2026-11-10); a database's native loader is added one at a time.
pub fn csv_load<D: AnsiSqlRenderer>(d: &D, load: &SqlDml) -> Result<crate::dialect::CsvLoad, Refusal> {
    let table = &load_csv(load)?.table;
    Err(Refusal::capability(format!(
        "a CSV file's load into {table} reached {}, whose database reads no file of the runner's: refused by name, not \
         split by the platform",
        d.simple_name()
    )))
}

/// A CSV reader's RECORD CHECK over its columns `C0..C<width>` (Java's `csvRecordCheck`, main's A3): one column past
/// the table's, where a wide record shows -- a cell there refuses the load in the database, by its own raise. A
/// condition for the read's WHERE: TRUE, or the raise; it binds no value.
pub fn csv_record_check<D: AnsiSqlRenderer>(d: &D, width: usize) -> Result<String, Refusal> {
    let column = crate::build::column_of(
        None,
        &OutputCol {
            name: format!("C{width}"),
            r#type: SqlType::Scalar(Scalar::Varchar),
            nullable: true,
            origin: Origin::Derived,
        },
    );
    let width_lit = i64::try_from(width).map_err(|_| Refusal::illegal_argument("a CSV table of too many columns"))?;
    let check = crate::build::case_reason(
        vec![crate::build::when(
            crate::build::call(SqlFn::IsNotNull, vec![SqlExpr::Column(column)]),
            crate::build::call(
                SqlFn::Error,
                vec![SqlExpr::RaiseText {
                    kind: RaiseKind::CsvTooWide,
                    operands: vec![crate::build::int_lit(width_lit)],
                    among: Default::default(),
                }],
            ),
        )],
        Some(crate::build::bool_lit(true)),
        Reason::Raise,
    );
    let mut w = SqlWriter::new();
    w.expr(d, &check, 0)?;
    if w.bound() != 0 {
        return Err(Refusal::illegal_state("a CSV load's record check binds no value"));
    }
    w.into_text()
}

/// A CSV read's cells into the table's columns, in order (Java's `csvCells`): each `C<i>`, an empty cell NULL.
pub fn csv_cells(width: usize) -> String {
    (0..width)
        .map(|i| format!("NULLIF(C{i}, '')"))
        .collect::<Vec<_>>()
        .join(", ")
}

/// `load`'s target as an INSERT names it: the table and its columns (Java's `csvInsertInto`).
pub fn csv_insert_into<D: AnsiSqlRenderer>(d: &D, load: &SqlDml) -> Result<String, Refusal> {
    let l = load_csv(load)?;
    Ok(format!(
        "INSERT INTO {}{}",
        ddl_qualified(d, l.schema.as_deref(), &l.table, l.quoting),
        dml_columns(d, &l.columns, &l.quoted_columns)
    ))
}

/// A `SqlDml::LoadCsv`'s fields.
pub struct LoadCsvParts {
    pub schema: Option<String>,
    pub table: String,
    pub quoting: NameQuoting,
    pub columns: Vec<String>,
    pub quoted_columns: Vec<String>,
    pub delimiter: char,
    pub quote: char,
    pub size_limit_megabytes: i32,
}

/// `load`'s fields, refused when it is no `SqlDml::LoadCsv`.
pub fn load_csv(load: &SqlDml) -> Result<LoadCsvParts, Refusal> {
    match load {
        SqlDml::LoadCsv {
            schema,
            table,
            quoting,
            columns,
            quoted_columns,
            delimiter,
            quote,
            size_limit_megabytes,
            ..
        } => Ok(LoadCsvParts {
            schema: schema.clone(),
            table: table.clone(),
            quoting: *quoting,
            columns: columns.clone(),
            quoted_columns: quoted_columns.clone(),
            delimiter: *delimiter,
            quote: *quote,
            size_limit_megabytes: *size_limit_megabytes,
        }),
        _ => Err(Refusal::illegal_argument("a CSV file's load is a SqlDml.LoadCsv")),
    }
}

/// Java's `renderStatement(SqlDml)`: the statement with the raise sites its render wrote.
pub fn render_dml_statement<D: AnsiSqlRenderer>(d: &D, dml: &SqlDml) -> Result<RenderedStatement, Refusal> {
    collecting_raises(d, || dml_statement(d, dml))
}

fn dml_statement<D: AnsiSqlRenderer>(d: &D, dml: &SqlDml) -> Result<RenderedStatement, Refusal> {
    match dml {
        // a seed's rows, a copy, a table emptied: setup's statements, which bind no value
        SqlDml::InsertValues { .. } | SqlDml::InsertFromTable { .. } | SqlDml::DeleteAll { .. } => {
            Ok(RenderedStatement::plain(d.render_dml(dml)?))
        }
        SqlDml::CreateTempTableAs { .. } => d.temp_table_as(dml)?.into_statement(),
        SqlDml::InsertSelect { .. } => d.insert_select(dml)?.into_statement(),
        SqlDml::Update { .. } => d.update(dml)?.into_statement(),
        SqlDml::DeleteWhere { .. } => d.delete_where(dml)?.into_statement(),
        SqlDml::Merge { .. } => d.merge(dml)?.into_statement(),
        // main's (8e28de26d): a host's copy of a query's rows, each dialect's
        SqlDml::CreateTableAs { .. } => d.table_as(dml)?.into_statement(),
        // its placeholders are the runner's to bind (the file's copy, or a row's cells): never values the plan binds
        SqlDml::LoadCsv { table, .. } => Err(Refusal::illegal_state(format!(
            "a CSV file's load is spelled by csvLoad, its placeholders bound by the runner: {table}"
        ))),
    }
}

/// A store write no spelling is measured for on this dialect's database.
pub fn unmeasured_write<D: AnsiSqlRenderer>(d: &D, what: &str) -> Refusal {
    Refusal::capability(format!(
        "{what} on {}: no spelling measured on its database (the store writes run on DuckDB, H2 and Postgres, the \
         writes design's leg 2)",
        d.simple_name()
    ))
}

fn not_the_statement(what: &str) -> Refusal {
    Refusal::illegal_state(format!("{what}: not the statement this writer renders"))
}

/// The standard `INSERT INTO t (columns) query`, the query written with its passes applied.
pub fn standard_insert_select<D: AnsiSqlRenderer>(d: &D, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
    let SqlDml::InsertSelect {
        schema,
        table,
        quoting,
        columns,
        quoted_columns,
        query,
    } = dml
    else {
        return Err(not_the_statement("an INSERT of a query's rows"));
    };
    let mut w = SqlWriter::new();
    let head = format!(
        "INSERT INTO {}{} ",
        ddl_qualified(d, schema.as_deref(), table, *quoting),
        dml_columns(d, columns, quoted_columns)
    );
    w.append(&head);
    d.query(&mut w, &passed(d, query.clone())?, 0)?;
    w.append(";");
    Ok(w)
}

/// The standard `UPDATE t AS alias SET c = value, ... [WHERE condition]`.
pub fn standard_update<D: AnsiSqlRenderer>(d: &D, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
    let SqlDml::Update {
        schema,
        table,
        quoting,
        alias,
        stored_types,
        assignments,
        r#where,
    } = dml
    else {
        return Err(not_the_statement("an UPDATE"));
    };
    let values: Vec<SqlExpr> = assignments.iter().map(|a| a.value.clone()).collect();
    let read = stored_reads_over::<D>(table, alias, stored_types, values, r#where.clone())?;
    let mut w = SqlWriter::new();
    let head = format!(
        "UPDATE {} AS {} SET ",
        ddl_qualified(d, schema.as_deref(), table, *quoting),
        d.alias_ident(alias)
    );
    w.append(&head);
    for (i, a) in assignments.iter().enumerate() {
        let column = d.stored_name(&a.column, a.quoted);
        w.append(if i == 0 { "" } else { ", " })
            .append(&column)
            .append(" = ")
            .expr(d, &read.projections[i].expr, 0)?;
    }
    if let Some(wh) = &read.r#where {
        w.append(" WHERE ");
        d.condition(&mut w, wh)?;
    }
    w.append(";");
    Ok(w)
}

/// The standard `DELETE FROM t AS alias [WHERE condition]`.
pub fn standard_delete_where<D: AnsiSqlRenderer>(d: &D, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
    let SqlDml::DeleteWhere {
        schema,
        table,
        quoting,
        alias,
        stored_types,
        r#where,
    } = dml
    else {
        return Err(not_the_statement("a DELETE ... WHERE"));
    };
    let read = stored_reads_over::<D>(table, alias, stored_types, Vec::new(), r#where.clone())?;
    let mut w = SqlWriter::new();
    let head = format!(
        "DELETE FROM {} AS {}",
        ddl_qualified(d, schema.as_deref(), table, *quoting),
        d.alias_ident(alias)
    );
    w.append(&head);
    if let Some(wh) = &read.r#where {
        w.append(" WHERE ");
        d.condition(&mut w, wh)?;
    }
    w.append(";");
    Ok(w)
}

/// An UPDATE's or a DELETE's expressions in the scope of their one table, read as a query reads it: the
/// `StoredReads` pass over `SELECT values FROM table AS alias WHERE where`, its projections and condition read back.
/// (Java's select is `SqlSelect.starOf(table)`, its outputs the table's; the table here has none, and nothing reads
/// them.)
fn stored_reads_over<D: AnsiSqlRenderer>(
    table: &str,
    alias: &str,
    stored_types: &[(String, ColumnType)],
    values: Vec<SqlExpr>,
    r#where: Option<SqlExpr>,
) -> Result<SqlSelect, Refusal> {
    let mut ps: Vec<Projection> = values
        .into_iter()
        .enumerate()
        .map(|(i, v)| Projection {
            expr: v,
            alias: Some(format!("__v{i}")),
            out: None,
        })
        .collect();
    if ps.is_empty() {
        ps.push(Projection {
            expr: crate::build::int_lit(1),
            alias: Some("__v".to_owned()),
            out: None,
        });
    }
    let scope = SqlSelect {
        projections: ps,
        distinct: false,
        from: SqlSource::Table {
            name: table.to_owned(),
            alias: alias.to_owned(),
            outputs: Vec::new(),
            call: false,
            stored_types: stored_types.to_vec(),
            quoting: NameQuoting::default(),
        },
        r#where,
        group_by: Vec::new(),
        having: None,
        qualify: None,
        order_by: Vec::new(),
        limit: None,
        offset: None,
        outputs: Vec::new(),
    };
    match StoredReads::new(D::reads_stored).rewrite_root(SqlQuery::Select(Box::new(scope)))? {
        SqlQuery::Select(s) => Ok(*s),
        _ => Err(Refusal::class_cast("SqlUnion", "SqlSelect")),
    }
}

/// The standard `MERGE INTO t AS alias USING (query) AS source ON ... WHEN MATCHED ... WHEN NOT MATCHED ...`.
pub fn standard_merge<D: AnsiSqlRenderer>(d: &D, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
    let SqlDml::Merge {
        schema,
        table,
        quoting,
        columns,
        quoted_columns,
        keys,
        query,
        alias,
        source_alias,
    } = dml
    else {
        return Err(not_the_statement("a MERGE"));
    };
    let target = d.alias_ident(alias);
    let outputs = query_outputs(query);
    let read = |name: &str| -> Result<String, Refusal> {
        let Some(oc) = outputs.iter().find(|o| o.name == name) else {
            return Err(Refusal::illegal_state(format!(
                "a MERGE's source has no column '{name}' {}",
                output_cols_text(outputs)
            )));
        };
        d.column_ref(&column_of(Some(source_alias), oc))
    };
    let mut w = SqlWriter::new();
    let head = format!(
        "MERGE INTO {} AS {target} USING (",
        ddl_qualified(d, schema.as_deref(), table, *quoting)
    );
    w.append(&head);
    d.query(&mut w, &passed(d, query.clone())?, 0)?;
    let source = d.alias_ident(source_alias);
    w.append(") AS ").append(&source).append(" ON ");
    for (i, k) in keys.iter().enumerate() {
        let column = d.stored_name(k, quoted_columns.contains(k));
        let value = read(k)?;
        w.append(if i == 0 { "" } else { " AND " })
            .append(&target)
            .append(".")
            .append(&column)
            .append(" = ")
            .append(&value);
    }
    let others: Vec<&String> = columns.iter().filter(|c| !keys.contains(c)).collect();
    if !others.is_empty() {
        w.append(" WHEN MATCHED THEN UPDATE SET ");
        for (i, c) in others.iter().enumerate() {
            let column = d.stored_name(c, quoted_columns.contains(c));
            let value = read(c)?;
            w.append(if i == 0 { "" } else { ", " })
                .append(&column)
                .append(" = ")
                .append(&value);
        }
    }
    let insert = dml_columns(d, columns, quoted_columns);
    w.append(" WHEN NOT MATCHED THEN INSERT")
        .append(&insert)
        .append(" VALUES (");
    for (i, c) in columns.iter().enumerate() {
        let value = read(c)?;
        w.append(if i == 0 { "" } else { ", " }).append(&value);
    }
    w.append(");");
    Ok(w)
}

/// Java's `SqlQuery.outputs()`: a select's and a union's own, a WITH's body's.
pub fn query_outputs(q: &SqlQuery) -> &[OutputCol] {
    match q {
        SqlQuery::Select(s) => &s.outputs,
        SqlQuery::Union(u) => &u.outputs,
        SqlQuery::With(w) => query_outputs(&w.body),
    }
}

/// Java's `SqlExpr.Column.of(table, OutputCol)`: the stamped reference to a source's declared output.
pub fn column_of(table: Option<&str>, oc: &OutputCol) -> Column {
    Column {
        table: table.map(str::to_owned),
        name: oc.name.clone(),
        r#type: TypeFact::Typed {
            r#type: oc.r#type.clone(),
            nullable: oc.nullable,
        },
        origin: Some(oc.origin),
    }
}

/// The standard `CREATE TEMPORARY TABLE t AS <query>`.
pub fn create_temporary_table_as<D: AnsiSqlRenderer>(
    d: &D,
    dml: &SqlDml,
    named: bool,
    create: &str,
    options: &str,
) -> Result<SqlWriter, Refusal> {
    let SqlDml::CreateTempTableAs {
        table, query, columns, ..
    } = dml
    else {
        return Err(not_the_statement("a temporary table from a query"));
    };
    let mut w = SqlWriter::new();
    let name = d.table_name(table, NameQuoting::default());
    w.append(create).append(&name);
    if named && !columns.is_empty() {
        let names: Vec<String> = columns.iter().map(|c| d.delimited(c)).collect();
        w.append(" (").append(&names.join(", ")).append(")");
    }
    w.append(options).append(" AS ");
    d.query(&mut w, &passed(d, query.clone())?, 0)?;
    w.append(";");
    Ok(w)
}

/// `" (a, b)"`, each column a `stored_name`, or empty for every column.
fn dml_columns<D: AnsiSqlRenderer>(d: &D, columns: &[String], quoted: &[String]) -> String {
    if columns.is_empty() {
        return String::new();
    }
    let names: Vec<String> = columns.iter().map(|c| d.stored_name(c, quoted.contains(c))).collect();
    format!(" ({})", names.join(", "))
}

/// `schema.table`, each name spelled as a query references it; the default schema spells bare.
fn ddl_qualified<D: AnsiSqlRenderer>(d: &D, schema: Option<&str>, table: &str, quoting: NameQuoting) -> String {
    match schema {
        None | Some("") | Some("default") => d.stored_name(table, quoting.table),
        Some(s) => format!(
            "{}.{}",
            d.stored_name(s, quoting.schema),
            d.stored_name(table, quoting.table)
        ),
    }
}

/// A DECIMAL's text of `10^-n` and its half and twice, as `BigDecimal.ONE.movePointLeft(n)`, its `divide(2)` and
/// its `multiply(2)` write them (`0.01`, `0.005`, `0.02`).
pub fn decimal_unit(n: i64) -> (String, String, String) {
    (plain(false, "1", n), plain(false, "5", n + 1), plain(false, "2", n))
}
