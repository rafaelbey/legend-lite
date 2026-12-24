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
use lite_sql::{AggFn, DateFmt, DateFmtPart, Lambda, Reason, SqlExpr, SqlFn, TypeFact};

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
    /// test), refuses nothing before that test and keeps no state; the root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::NONE.call(SqlFn::DatetimeCanonText))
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
