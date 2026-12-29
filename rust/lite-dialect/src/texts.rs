// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The product's texts the base renderer expands before every other pass (Java's `DateTimeText`, `DateTimeCanonText`
//! and `CellTexts`, main's phase D at `8d6bc27c5`, merged 2026-11-30): a DateTime's text its STRFTIME in ISO 8601 with
//! nine fraction digits and `Z`, the judges' canon of a timestamp composed from STRFTIME, and a cell's text where a
//! join reads it (an empty element skipped) or alone (its text, `NULL` where the cell is empty). Each is a pass of the
//! base renderer ([`crate::ansi::render_passes`]), so every later pass sees the composition and no dialect's `call`
//! reads the node (one that does refuses it: [`crate::ansi::expanded_first`]).

use crate::build::{call, case_reason, string_lit, when};
use crate::refusal::{Refusal, arg};
use crate::rewriter::{Rw, SqlRewriter};
use lite_sql::{AggFn, DateFmt, DateFmtPart, Lambda, Reason, SqlExpr, SqlFn, SqlQuery, TypeFact};

/// `new SqlExpr.FormatLit(parts)`: a format ride-along, its fact UNKNOWN.
fn format_lit(parts: Vec<DateFmt>) -> SqlExpr {
    SqlExpr::FormatLit {
        parts,
        r#type: TypeFact::Unknown,
    }
}

fn text(s: &str) -> DateFmt {
    DateFmt::Text { s: s.to_owned() }
}

/// Java's `DateFmt.ISO_LOCAL`: `yyyy-MM-ddTHH:mm:ss`.
fn iso_local() -> Vec<DateFmt> {
    use DateFmtPart as P;
    vec![
        DateFmt::Part(P::Year4),
        text("-"),
        DateFmt::Part(P::Month2),
        text("-"),
        DateFmt::Part(P::Day2),
        text("T"),
        DateFmt::Part(P::Hour2),
        text(":"),
        DateFmt::Part(P::Min2),
        text(":"),
        DateFmt::Part(P::Sec2),
    ]
}

/// Java's `DateFmt.ISO_NANO_Z` (main's S312, amended 2026-11-22): ISO 8601, nine fraction digits and `Z`.
fn iso_nano_z() -> Vec<DateFmt> {
    let mut parts = iso_local();
    parts.push(text("."));
    parts.push(DateFmt::Part(DateFmtPart::SubsecNano));
    parts.push(text("Z"));
    parts
}

/// Java's `DateTimeText.Expansion`: each `DATETIME_TO_TEXT` call its STRFTIME in `ISO_NANO_Z` (a literal's written
/// text, the call's second operand, is the compatibility edge's and never read here).
#[derive(Debug, Default)]
pub struct DateTimeTextExpansion;

impl SqlRewriter for DateTimeTextExpansion {
    fn name(&self) -> &'static str {
        "DateTimeText.Expansion"
    }

    /// The pre-scan's proof: the one hook, `expr`, hands back every node but a `DATETIME_TO_TEXT` call (its first
    /// test), refuses nothing before that test and keeps no state; the root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::NONE.call(SqlFn::DatetimeToText))
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        // any other node is handed back
        if !matches!(
            e,
            SqlExpr::Call {
                r#fn: SqlFn::DatetimeToText,
                ..
            }
        ) {
            return Ok(false);
        }
        crate::rewriter::expr_owned(e, |e| {
            let SqlExpr::Call {
                r#fn: SqlFn::DatetimeToText,
                args,
                ..
            } = &e
            else {
                return Ok(Rw::Same(e));
            };
            // Java's `expr(c.args().get(0))`: this hook over the (already walked) argument
            let x = {
                let mut x = arg(args, 0)?.clone();
                self.expr(&mut x)?;
                x
            };
            Ok(Rw::New(call(SqlFn::Strftime, vec![x, format_lit(iso_nano_z())])))
        })
    }
}

/// Java's `DateTimeCanonText.Expansion`: each `DATETIME_CANON_TEXT` call its composition ([`canon_of`]).
#[derive(Debug, Default)]
pub struct DateTimeCanonTextExpansion;

impl SqlRewriter for DateTimeCanonTextExpansion {
    fn name(&self) -> &'static str {
        "DateTimeCanonText.Expansion"
    }

    /// The pre-scan's proof: the one hook, `expr`, hands back every node but a `DATETIME_CANON_TEXT` call (its first
    /// test), refuses nothing before that test and keeps no state; the root is the plain walk after [`CanonNest`],
    /// which reads the tree and refuses at such a call alone.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Kinds(crate::kinds::Kinds::NONE.call(SqlFn::DatetimeCanonText))
    }

    /// THE NEST'S BOUND, then the plain walk. The composition writes its operand three times ([`composed`]), so a
    /// call nested d deep under such calls is its innermost operand 3^d times: main's Java builds that as one object
    /// under three parents (its memory is the nest's), then every pass after it and its writer walk every copy,
    /// three times a level, and the text is 3^d operands (4^d at Databricks; 2^d where CommonSubexpressions binds
    /// the repeated parts: SQLite and BigQuery). MAIN'S END UNDER THE BOUND IS ITS TEXT'S SIZE, MEASURED
    /// (docs/rust-port/SQL_FUZZ.md, round 7): it answers DuckDb to 15 levels (1,693,170,977 chars) and ends 16 in
    /// its StringBuilder's `OutOfMemoryError`, Databricks to 12 and ends 13 the same way, and at a heap of 512 MB
    /// its heap ends it one to two levels sooner. This side's end is the same one: the composition is shared
    /// (below), so the nest's memory is the nest's, the same bytes are written at every level main answers, and
    /// the writer's cap refuses the level main's StringBuilder ends at, with its class. A NEST WHOSE TEXT IS PROVED
    /// LONGER THAN A JAVA STRINGBUILDER HOLDS IS REFUSED BEFORE IT IS WALKED, with the cap's own refusal
    /// ([`canon_text_refused`], stage S step S4: a column of the statement's own select that is 16 calls each
    /// directly in the one above, at every dialect whose passes bind no repeated part, whatever the operand) --
    /// main walks it three times a level to the same `OutOfMemoryError` (491 to 496 s at 16 levels, MEASURED; hours
    /// past it), and this side walked it too until then. Where no such count is held -- a dialect whose
    /// CommonSubexpressions binds the repeated parts, a nest anywhere but a column of the statement's own select
    /// (a later pass may leave it out of the statement) -- the nest is refused from [`canon_nest_max`] levels, where the text is longer
    /// than a Java StringBuilder holds at EVERY dialect by the measured growth, main's walk to that end is days
    /// (or `StackOverflowError` at once where the nest is deeper than its stack): a crash of main's as a proper
    /// error (rust/oracles/mir/listed-differences.tsv).
    ///
    /// THE NEST'S SHARING: where the tree holds a nest of [`canon_shared_from`] levels or more, every composition
    /// this walk writes holds its root call's arguments as a shared list ([`lite_sql::Args::Shared`]), so the three
    /// copies of an operand that is itself a composition are three headers over ONE list -- main's one object under
    /// three parents -- and the nest's memory is linear in its depth, as main's. The value is the by-value
    /// composition's (equal, hashed, printed and written alike).
    fn rewrite_root(&mut self, q: SqlQuery) -> Result<SqlQuery, Refusal> {
        let mut q = q;
        if let Some(refused) = canon_text_refused(&q) {
            return Err(refused);
        }
        let mut nest = CanonNest { deepest: 0 };
        crate::rewriter::rewrite_mut(&mut nest, &mut q)?;
        CANON_NEST_MOST.fetch_max(nest.deepest, std::sync::atomic::Ordering::Relaxed);
        let was = CANON_SHARES.replace(nest.deepest >= canon_shared_from());
        let walked = crate::rewriter::rewrite_mut(self, &mut q);
        CANON_SHARES.set(was);
        walked?;
        Ok(q)
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        // any other node is handed back
        if !matches!(
            e,
            SqlExpr::Call {
                r#fn: SqlFn::DatetimeCanonText,
                ..
            }
        ) {
            return Ok(false);
        }
        crate::rewriter::expr_owned(e, |e| {
            let SqlExpr::Call {
                r#fn: SqlFn::DatetimeCanonText,
                args,
                ..
            } = &e
            else {
                return Ok(Rw::Same(e));
            };
            let x = {
                let mut x = arg(args, 0)?.clone();
                self.expr(&mut x)?;
                x
            };
            Ok(Rw::New(if CANON_SHARES.get() {
                shared_root(canon_of(x))
            } else {
                canon_of(x)
            }))
        })
    }
}

thread_local! {
    /// Whether the compositions this thread's walk writes hold their root's arguments shared (set by
    /// [`DateTimeCanonTextExpansion`]'s `rewrite_root` for its own walk).
    static CANON_SHARES: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
    /// This thread's threshold while [`with_canon_shared_from`] runs.
    static CANON_SHARED_FROM_HERE: std::cell::Cell<Option<u32>> = const { std::cell::Cell::new(None) };
}

/// The nest (in levels of `DATETIME_CANON_TEXT`, each in the first argument of the one above) from which a tree's
/// compositions are shared. Under it the composition is by value, as it always was, allocation for allocation: at
/// most 3^(this - 1) copies of the innermost operand. The threshold is above every saved and suite input
/// (`tests/dialect_differential.rs` holds the deepest nest any of them asks for under it). A shared list is the
/// same value as an owned one, so the threshold decides memory alone: `LITE_CANON_SHARED_FROM=0` in the environment
/// (read once) shares every composition, and the differential, the crash test and the mutation test answer the same
/// under it.
pub const CANON_SHARED_FROM: u32 = 4;

/// The process's threshold: [`CANON_SHARED_FROM`], or `LITE_CANON_SHARED_FROM` of the environment (`u32::MAX`: not
/// read yet).
static CANON_SHARED_FROM_NOW: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(u32::MAX);

/// The deepest nest of `DATETIME_CANON_TEXT` any tree this process expanded held (capped at [`canon_nest_max`]).
static CANON_NEST_MOST: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);

/// The threshold in force on this thread.
pub fn canon_shared_from() -> u32 {
    if let Some(here) = CANON_SHARED_FROM_HERE.get() {
        return here;
    }
    let now = CANON_SHARED_FROM_NOW.load(std::sync::atomic::Ordering::Relaxed);
    if now != u32::MAX {
        return now;
    }
    let from = std::env::var("LITE_CANON_SHARED_FROM")
        .ok()
        .and_then(|v| v.parse::<u32>().ok())
        .filter(|v| *v != u32::MAX)
        .unwrap_or(CANON_SHARED_FROM);
    CANON_SHARED_FROM_NOW.store(from, std::sync::atomic::Ordering::Relaxed);
    from
}

/// `f` with the threshold `from` on this thread (a test's: the shared path against the by-value path).
pub fn with_canon_shared_from<T>(from: u32, f: impl FnOnce() -> T) -> T {
    let was = CANON_SHARED_FROM_HERE.replace(Some(from));
    let out = f();
    CANON_SHARED_FROM_HERE.set(was);
    out
}

/// The deepest nest of `DATETIME_CANON_TEXT` any tree this process expanded held so far.
pub fn canon_nest_most() -> u32 {
    CANON_NEST_MOST.load(std::sync::atomic::Ordering::Relaxed)
}

/// A composition with its root call's arguments as a shared list: a clone of it is a header and a count.
fn shared_root(e: SqlExpr) -> SqlExpr {
    match e {
        SqlExpr::Call { r#fn, args, r#type } => SqlExpr::Call {
            r#fn,
            args: args.shared(),
            r#type,
        },
        other => other,
    }
}

/// The fewest levels of `DATETIME_CANON_TEXT` under one another whose text no Java StringBuilder holds AT ANY DIALECT:
/// 23. MEASURED (2026-12-29, all twelve dialects, 6 to 12 levels over a literal and over a column; SQL_FUZZ.md round
/// 6): the text is three times a level's at nine dialects, four times at Databricks, and TWICE at the two where
/// CommonSubexpressions binds the repeated parts -- SQLite and BigQuery, the least: BigQuery 2,064,790 chars at 12
/// levels over a column, 504 a copy. So (INFERRED from that growth) BigQuery's text is 2,115 million chars at 22
/// levels, UNDER [`crate::writer::JAVA_TEXT_MAX_LATIN1`], and 4,230 million at 23, over it: 23 is the first nest no
/// dialect of main's could answer whatever time it were given.
pub(crate) const fn canon_nest_max() -> u32 {
    23
}

/// The chars a `DATETIME_CANON_TEXT`'s composition is written in BESIDES its operand's copies, at the least, at every
/// dialect whose passes bind no repeated part: 98. The composition ([`composed`]) is two `STRFTIME`s of the operand
/// (the ISO local text; the nanoseconds) under an `RTRIM`, an equality, a CASE and three concatenations with the
/// literals `'0'`, `''`, `'.'` and `'Z'`; the least any dialect spells that in is DuckDb's 148 chars a level (MEASURED,
/// all ten dialects, 1 to 6 levels, two operands, two positions: the unit test
/// `the_canon_nests_least_text_is_under_every_dialects_text`, which holds each dialect's own number to this one).
pub(crate) const CANON_LEVEL_CHARS: u64 = 98;

/// The copies of its operand a composition is written with, at the least, at every dialect whose passes bind no
/// repeated part: the three the tree holds ([`composed`]: `x` under the ISO text and twice under the fraction's
/// digits). Databricks writes four (the digits' CASE twice); none writes fewer (the same unit test counts them).
pub(crate) const CANON_COPIES: u64 = 3;

/// THE LEAST TEXT OF A NEST, A PROOF BEFORE THE WALK (stage S step S4): the chars `levels` calls of
/// `DATETIME_CANON_TEXT`, each DIRECTLY the first argument of the one above, are written in at the least, counted to
/// just past `most` (saturating). By induction on the levels: an operand is written in a char or more; a level is its
/// operand's text [`CANON_COPIES`] times and [`CANON_LEVEL_CHARS`] chars of its own, so
/// `least(n + 1) = 3 * least(n) + 98`, which is `50 * 3^n - 49`: 717,445,301 chars at 15 levels, under a Java
/// StringBuilder's 2,147,483,645, and 2,152,336,001 at 16, over it. So a nest of 16 direct levels has no text main's
/// writer holds, whatever its innermost operand: main ends in `java.lang.OutOfMemoryError` at its StringBuilder
/// after walking the nest three times a level (MEASURED at DuckDb 16 over a literal: 491 to 496 s), and this side
/// refuses it with the cap's own refusal before the walk. A level main ANSWERS is never refused: its text is at
/// least this count, and the count is past the cap. Under the count nothing is refused here: the nest is walked and
/// the writer's cap ends it where its text is longer (Databricks from 13 levels; a long operand at 15).
///
/// Where the dialect's CommonSubexpressions is still to run (SQLite, BigQuery) the repeated parts are bound to names
/// and the text is twice a level's or less: no count is held there (`rewriter::walks_bound_now`), nor to a nest
/// through other expressions (what stands between two calls may write its operand in another form, or not at all):
/// those keep [`canon_nest_max`].
pub(crate) fn canon_text_least(levels: u32, most: u64) -> u64 {
    let mut least = 1u64;
    for _ in 0..levels {
        if least > most {
            break;
        }
        least = least.saturating_mul(CANON_COPIES).saturating_add(CANON_LEVEL_CHARS);
    }
    least
}

/// The `DATETIME_CANON_TEXT` calls from `e` down, each DIRECTLY the first argument of the one above it (a loop, not a
/// recursion; counted to 64, past any text).
fn canon_direct(e: &SqlExpr) -> u32 {
    let (mut levels, mut at) = (0u32, e);
    while let SqlExpr::Call {
        r#fn: SqlFn::DatetimeCanonText,
        args,
        ..
    } = at
    {
        levels += 1;
        match args.first() {
            Some(x) if levels < 64 => at = x,
            _ => break,
        }
    }
    levels
}

/// THE LEAST TEXT'S REFUSAL: `q` refused as the writer's cap would refuse its statement, before a nest is expanded
/// and walked, where the statement is PROVED longer than a Java StringBuilder holds -- where a column of the
/// STATEMENT'S OWN select is itself a nest past the count ([`canon_text_least`]). Such a column is written, whatever
/// the passes after this one do: it is the statement's value, and no pass of a dialect counted here binds or
/// drops a part of the composition (the unit test reads the real text). A NEST ANYWHERE ELSE IS NOT COUNTED: a
/// later pass may leave it out of the statement -- MEASURED, a subselect's column the outer select never reads is
/// gone from the text at DuckDb, H2, Postgres, ClickHouse and Snowflake (SelectMerge), where main answers a short
/// statement after its walk -- so there the nest is walked as main walks it, to [`canon_nest_max`].
fn canon_text_refused(q: &SqlQuery) -> Option<Refusal> {
    if !crate::rewriter::walks_bound_now() {
        return None;
    }
    let SqlQuery::Select(s) = q else { return None };
    let most = canon_text_cap();
    s.projections
        .iter()
        .any(|p| canon_text_least(canon_direct(&p.expr), most) > most)
        .then(|| crate::writer::text_past_the_cap(crate::writer::JAVA_TEXT_MAX_LATIN1, false))
}

thread_local! {
    /// This thread's cap while [`with_canon_text_cap`] runs (a unit test's: the bound held to texts it can write).
    static CANON_TEXT_CAP_HERE: std::cell::Cell<Option<u64>> = const { std::cell::Cell::new(None) };
}

/// The chars the least text is held to: a Java StringBuilder's ([`crate::writer::JAVA_TEXT_MAX_LATIN1`], the larger
/// of its two limits: a text over it is over both).
fn canon_text_cap() -> u64 {
    CANON_TEXT_CAP_HERE
        .get()
        .unwrap_or(crate::writer::JAVA_TEXT_MAX_LATIN1 as u64)
}

/// `f` with the least text held to `cap` chars on this thread (a unit test's; `u64::MAX`: to nothing).
#[cfg(test)]
pub(crate) fn with_canon_text_cap<T>(cap: u64, f: impl FnOnce() -> T) -> T {
    let was = CANON_TEXT_CAP_HERE.replace(Some(cap));
    let out = f();
    CANON_TEXT_CAP_HERE.set(was);
    out
}

/// The most `DATETIME_CANON_TEXT` calls `e` holds one under another, each in the FIRST argument of the one above it
/// (through any expressions between), counted to `cap`: the argument the composition copies. A call's other
/// arguments are dropped by the expansion (`arg(args, 0)` alone is read), so a nest through one of them is no nest of
/// copies -- main answers it at any depth, and so does this (the mutation test's ladders `DATETIME_CANON_TEXT of 2,
/// argument 1 nested` and `of 3, argument 2 nested`, cases 3486 and 3488 of the lane).
fn canon_depth(e: &SqlExpr, cap: u32) -> u32 {
    if cap == 0 {
        return 0;
    }
    if let SqlExpr::Call {
        r#fn: SqlFn::DatetimeCanonText,
        args,
        ..
    } = e
    {
        return 1 + args.first().map_or(0, |x| canon_depth(x, cap - 1));
    }
    let mut most = 0;
    let _ = crate::typing::each_child(e, |c| {
        most = most.max(canon_depth(c, cap));
        if most >= cap {
            std::ops::ControlFlow::Break(())
        } else {
            std::ops::ControlFlow::Continue(())
        }
    });
    most
}

/// What [`CanonNest`] refuses `q` with, the tree read and nothing expanded (a unit test's).
#[cfg(test)]
pub(crate) fn canon_nest_refused(q: &SqlQuery) -> Option<Refusal> {
    if let Some(refused) = canon_text_refused(q) {
        return Some(refused);
    }
    let mut q = q.clone();
    crate::rewriter::rewrite_mut(&mut CanonNest { deepest: 0 }, &mut q).err()
}

/// [`DateTimeCanonTextExpansion`]'s bound: a read of the tree that refuses a `DATETIME_CANON_TEXT` call with
/// [`canon_nest_max`] such calls nested from it, hands every node back, and keeps the deepest nest it met.
#[derive(Debug)]
struct CanonNest {
    deepest: u32,
}

impl SqlRewriter for CanonNest {
    fn name(&self) -> &'static str {
        "DateTimeCanonText.Expansion"
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        if !matches!(
            e,
            SqlExpr::Call {
                r#fn: SqlFn::DatetimeCanonText,
                ..
            }
        ) {
            return Ok(false);
        }
        let max = canon_nest_max();
        let depth = canon_depth(e, max);
        if depth >= max {
            return Err(Refusal::out_of_memory(format!(
                "DATETIME_CANON_TEXT nested {max} deep writes its innermost operand {} times ({} where its repeated parts are bound): longer than the {} chars a Java StringBuilder holds",
                3u64.pow(max),
                2u64.pow(max),
                crate::writer::JAVA_TEXT_MAX_LATIN1
            )));
        }
        self.deepest = self.deepest.max(depth);
        Ok(false)
    }
}

/// Java's `DateTimeCanonText.of`: the judges' canon of the timestamp `x` -- `T`-separated, the fraction's digits with
/// their trailing zeros trimmed, `Z`.
pub fn canon_of(x: SqlExpr) -> SqlExpr {
    composed(x, "Z")
}

/// The composition Java's `DateTimeCanonText.of` writes (and the edge's `PureDateTimePrint.of` shared until main's step
/// 8 deleted it, merged 2026-12-02): `x`'s ISO local text, `T`-separated, the fraction's digits with their trailing
/// zeros trimmed (a point only where one is left), then `zone` (`Z`).
pub(crate) fn composed(x: SqlExpr, zone: &str) -> SqlExpr {
    let digits = call(
        SqlFn::Rtrim,
        vec![
            call(
                SqlFn::Strftime,
                vec![x.clone(), format_lit(vec![DateFmt::Part(DateFmtPart::SubsecNano)])],
            ),
            string_lit("0"),
        ],
    );
    let fraction = case_reason(
        vec![when(
            call(SqlFn::Equal, vec![digits.clone(), string_lit("")]),
            string_lit(""),
        )],
        Some(call(SqlFn::Concat, vec![string_lit("."), digits])),
        Reason::Print,
    );
    call(
        SqlFn::Concat,
        vec![
            call(
                SqlFn::Concat,
                vec![call(SqlFn::Strftime, vec![x, format_lit(iso_local())]), fraction],
            ),
            string_lit(zone),
        ],
    )
}

/// Java's `CellTexts.Expansion`, at the join (the walk is bottom-up: the hook sees its operands rewritten): a list's
/// elements joined (`makeString`) read each element's text, the list's STRING_AGG skipping an empty one; a row's cells
/// joined (a literal list of `CELL_TEXT`s) are one `CONCAT_WS`, one cell its text or empty; the lowering's
/// `COALESCE(.., '')` around a row's join this pass wrote goes.
#[derive(Debug, Default)]
pub struct CellTextsExpansion {
    /// Java's `joinedRow`, an identity set of the row joins this pass wrote: here the joins themselves, each matched
    /// once by equality (the walk meets a join's wrapper right after the join).
    joined_row: Vec<SqlExpr>,
}

fn is_joined(e: &SqlExpr) -> bool {
    matches!(
        e,
        SqlExpr::Call {
            r#fn: SqlFn::CellText,
            ..
        }
    )
}

/// Java's `operand(joined)`: a `CELL_TEXT`'s operand.
fn operand(joined: &SqlExpr) -> Result<SqlExpr, Refusal> {
    match joined {
        SqlExpr::Call { args, .. } => Ok(arg(args, 0)?.clone()),
        _ => Err(Refusal::illegal_state("a CELL_TEXT's operand: not a call")),
    }
}

impl SqlRewriter for CellTextsExpansion {
    fn name(&self) -> &'static str {
        "CellTexts.Expansion"
    }

    /// The pre-scan's proof: `expr` hands back every node but a COALESCE call and a `ReduceCollection`. A COALESCE is
    /// rewritten only when `joined_row` holds the join under it, and only the `ReduceCollection` arm writes
    /// `joined_row`: over a tree with no `ReduceCollection` it stays empty, the COALESCE arm falls through to
    /// `Rw::Same`, nothing is refused. The root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::exprs(crate::kinds::Kinds::X_REDUCE_COLLECTION))
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        // any other node is handed back (and reads none of the pass's state)
        if !matches!(
            e,
            SqlExpr::Call {
                r#fn: SqlFn::Coalesce,
                ..
            } | SqlExpr::ReduceCollection {
                reducer: AggFn::StringAgg,
                ..
            }
        ) {
            return Ok(false);
        }
        crate::rewriter::expr_owned(e, |e| {
            // the join's COALESCE(.., '') (the lowering's) around a row's join already written below: the join is never
            // NULL, so the wrapper goes
            if let SqlExpr::Call {
                r#fn: SqlFn::Coalesce,
                args,
                ..
            } = &e
                && args.len() == 2
                && matches!(&args[1], SqlExpr::StringLit { value, .. } if value.is_empty())
                && matches!(&args[0], SqlExpr::Call { .. })
                && let Some(i) = self.joined_row.iter().position(|j| *j == args[0])
            {
                self.joined_row.remove(i);
                return Ok(Rw::New(args[0].clone()));
            }
            let SqlExpr::ReduceCollection {
                reducer: AggFn::StringAgg,
                collection,
                extras,
                ..
            } = &e
            else {
                return Ok(Rw::Same(e));
            };
            if extras.len() != 1 {
                return Ok(Rw::Same(e));
            }
            // a list's elements joined (makeString): each element's text, the list's STRING_AGG skipping an empty one
            if let SqlExpr::Call {
                r#fn: SqlFn::ListTransform,
                args,
                ..
            } = collection.as_ref()
                && args.len() == 2
                && let SqlExpr::Lambda(l) = &args[1]
                && is_joined(&l.body)
            {
                let body = operand(&l.body)?;
                let transformed = call(
                    SqlFn::ListTransform,
                    vec![
                        args[0].clone(),
                        SqlExpr::Lambda(Lambda {
                            params: l.params.clone(),
                            body: Box::new(body),
                            r#type: TypeFact::Unknown,
                        }),
                    ],
                );
                return Ok(Rw::New(crate::build::reduce_collection(
                    AggFn::StringAgg,
                    transformed,
                    extras.clone(),
                )));
            }
            // a row's cells joined (a literal list of CELL_TEXTs): each present cell, an empty one skipped with its
            // separator -- one CONCAT_WS; one cell its text or empty
            if let SqlExpr::ArrayLit { elements: cells, .. } = collection.as_ref()
                && !cells.is_empty()
                && cells.iter().all(is_joined)
            {
                let mut parts = Vec::with_capacity(cells.len() + 1);
                parts.push(extras[0].clone());
                for cell in cells {
                    parts.push(operand(cell)?);
                }
                let join = if parts.len() == 2 {
                    call(SqlFn::Coalesce, vec![parts.swap_remove(1), string_lit("")])
                } else {
                    // Java's `new SqlExpr.Call(CONCAT_WS, parts)`: the canonical constructor, its fact computed
                    call(SqlFn::ConcatWs, parts)
                };
                self.joined_row.push(join.clone());
                return Ok(Rw::New(join));
            }
            Ok(Rw::Same(e))
        })
    }
}

/// Java's `CellTexts.Rest`, after [`CellTextsExpansion`]: a `CELL_TEXT` no join read (a TDS cell's `toString`), its
/// text.
#[derive(Debug, Default)]
pub struct CellTextsRest;

impl SqlRewriter for CellTextsRest {
    fn name(&self) -> &'static str {
        "CellTexts.Rest"
    }

    /// The pre-scan's proof: `expr` hands back every node but a `CELL_TEXT` call (its first test), refuses nothing
    /// before that test and keeps no state; the root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::NONE.call(SqlFn::CellText))
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        // any other node is handed back
        if !matches!(
            e,
            SqlExpr::Call {
                r#fn: SqlFn::CellText,
                ..
            }
        ) {
            return Ok(false);
        }
        crate::rewriter::expr_owned(e, |e| match &e {
            SqlExpr::Call {
                r#fn: SqlFn::CellText,
                args,
                ..
            } => Ok(Rw::New(arg(args, 0)?.clone())),
            _ => Ok(Rw::Same(e)),
        })
    }
}

/// Java's `CellTexts.eachAfterSeparator`: `CONCAT_WS`'s parts joined where the database has no separator join -- each
/// present part after the separator, the first separator cut.
pub fn each_after_separator(sep: &SqlExpr, parts: &[SqlExpr]) -> Result<SqlExpr, Refusal> {
    let mut out = after_separator(sep, arg(parts, 0)?);
    for t in &parts[1..] {
        out = call(SqlFn::Concat, vec![out, after_separator(sep, t)]);
    }
    Ok(call(
        SqlFn::Substring,
        vec![
            out,
            call(
                SqlFn::Plus,
                vec![call(SqlFn::Length, vec![sep.clone()]), crate::build::int_lit(1)],
            ),
        ],
    ))
}

fn after_separator(sep: &SqlExpr, t: &SqlExpr) -> SqlExpr {
    case_reason(
        vec![when(call(SqlFn::IsNull, vec![t.clone()]), string_lit(""))],
        Some(call(SqlFn::Concat, vec![sep.clone(), t.clone()])),
        Reason::Print,
    )
}
