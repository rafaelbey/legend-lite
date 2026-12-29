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
    /// under three parents (its memory is the nest's), then every pass after it and its writer walk every copy --
    /// MEASURED at MongoDb (docs/rust-port/SQL_FUZZ.md, round 6): 0.5 s at 12 levels, 4.1 s at 14, 48 s at 16, three
    /// times a level and more -- and the text is 3^d operands (2^d where CommonSubexpressions binds the
    /// repeated parts: SQLite and BigQuery, MEASURED twice a level). This tree holds its children by
    /// value: 3^d nodes in memory before any pass or the writer's cap can end it (MEASURED 1.6 GB at 12 levels,
    /// 14.3 GB at 14, the host's memory from 16). From [`canon_nest_max`] levels the text is longer than a Java
    /// StringBuilder holds at every dialect, main's own end there is no answer (its walk alone is
    /// hours; then `OutOfMemoryError`, or `StackOverflowError` where the nest is deeper than its stack), and the nest
    /// is refused with that class BEFORE it is built: a crash of main's as a proper error
    /// (rust/oracles/mir/listed-differences.tsv). Under it the expansion is main's.
    fn rewrite_root(&mut self, q: SqlQuery) -> Result<SqlQuery, Refusal> {
        let mut q = q;
        crate::rewriter::rewrite_mut(&mut CanonNest, &mut q)?;
        crate::rewriter::rewrite_mut(self, &mut q)?;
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
            Ok(Rw::New(canon_of(x)))
        })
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

/// Whether `e` holds `need` `DATETIME_CANON_TEXT` calls one under another, each in the FIRST argument of the one
/// above it (through any expressions between): the argument the composition copies. A call's other arguments are
/// dropped by the expansion (`arg(args, 0)` alone is read), so a nest through one of them is no nest of copies --
/// main answers it at any depth, and so does this (the mutation test's ladders `DATETIME_CANON_TEXT of 2, argument 1
/// nested` and `of 3, argument 2 nested`, cases 3486 and 3488 of the lane).
fn canon_nests(e: &SqlExpr, need: u32) -> bool {
    if let SqlExpr::Call {
        r#fn: SqlFn::DatetimeCanonText,
        args,
        ..
    } = e
    {
        return need <= 1 || args.first().is_some_and(|x| canon_nests(x, need - 1));
    }
    crate::typing::each_child(e, |c| {
        if canon_nests(c, need) {
            std::ops::ControlFlow::Break(())
        } else {
            std::ops::ControlFlow::Continue(())
        }
    })
    .is_break()
}

/// [`DateTimeCanonTextExpansion`]'s bound: a read of the tree that refuses a `DATETIME_CANON_TEXT` call with
/// [`canon_nest_max`] such calls nested from it, and hands every node back.
#[derive(Debug)]
struct CanonNest;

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
        if canon_nests(e, max) {
            return Err(Refusal::out_of_memory(format!(
                "DATETIME_CANON_TEXT nested {max} deep writes its innermost operand {} times ({} where its repeated parts are bound): longer than the {} chars a Java StringBuilder holds",
                3u64.pow(max),
                2u64.pow(max),
                crate::writer::JAVA_TEXT_MAX_LATIN1
            )));
        }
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
