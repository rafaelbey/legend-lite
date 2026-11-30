// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE EDGE'S UPSTREAM STYLE (the owner's ruling 48, 2026-11-30): main's `edge.PureText` dialects at `8d6bc27c5` --
//! twelve Java classes, each SUBCLASSING its product dialect and overriding the arms that spell upstream's text -- as
//! one style of the Rust product dialects, chosen through the seam's spec (`"style": "upstream"`, as
//! `engineScanOrder` is). The JVM's `edge.PureText.dialect(type)` is the Rust dialect of that name in this style; no
//! Java dialect comes back.
//!
//! Every upstream spelling lives in this module; a product dialect holds only the call of its hook (each hook below
//! answers the product's own form outside the style, so the product reads as before). The hooks are main's:
//!
//! - [`spelling_passes`]: `PurePrintForms.passes()` (legend-pure's print forms of a Float's and a DateTime's text, a
//!   joined element's `TDSNull`), H2's with `FloatLiteral.PRINT_AS_FLOAT`, the base renderer's first passes;
//! - [`float_to_text`]: `floatToText`, a node no pass reached, legend-engine's cast of the Float to text;
//! - [`raw`]: DuckDB's and Postgres's translation of legend-engine's H2 text (`RawSqlBoundary.translated`);
//! - [`engine_scan_order`]: DuckDB's `scanOrderPasses` (`StableScanOrder`, behind `legend.exec.engineScanOrder`, which
//!   the spec carries at each call);
//! - [`refuses_decimal_arithmetic`]: SQLite's decimal arithmetic, written as REAL arithmetic;
//! - [`date_time_format`]: MongoDB's date-time text, legend-pure's (`+0000`);
//! - [`h2_settings`]: H2's database settings, legend-engine's (`MODE=LEGACY`, `DEFAULT_NULL_ORDERING=HIGH`: the edge's
//!   `EngineDatabaseSettings`).
//!
//! The four styles of main's edge (`UPSTREAM`, `PURE_V1`, `ENGINE_TESTS`, `ENGINE_PCT`) hand the same dialects
//! (`UPSTREAM.dialect(type)`), so the seam knows one style.

use crate::build::{call, cast_reason, decimal_lit, lambda_of, reduce_collection, string_lit};
use crate::refusal::{Refusal, arg};
use crate::renderer::AnsiSqlRenderer;
use crate::rewriter::{Rw, SqlRewriter};
use crate::writer::SqlWriter;
use lite_sql::{AggFn, BigDecimal, Reason, Scalar, SqlExpr, SqlFn, SqlType};

/// The style a dialect spells in, chosen by the seam's spec.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Style {
    /// The product's own spellings (no `style` in the spec).
    #[default]
    Product,
    /// The edge's upstream style (`"style": "upstream"`): main's `edge.PureText.<Dialect>`. `engine_scan_order` is the
    /// JVM's `legend.exec.engineScanOrder` at the call, which only DuckDB's reads (`scanOrderPasses`).
    Upstream { engine_scan_order: bool },
}

impl Style {
    /// The spec's name of the upstream style.
    pub const UPSTREAM: &'static str = "upstream";
}

/// `d` made to spell in `style` (the seam's spec; a test's dialect of the edge).
pub fn styled<D: AnsiSqlRenderer>(d: D, style: Style) -> D {
    d.ansi_state().style.set(style);
    d
}

/// The style `d` spells in.
fn style<D: AnsiSqlRenderer>(d: &D) -> Style {
    d.ansi_state().style.get()
}

fn upstream<D: AnsiSqlRenderer>(d: &D) -> bool {
    matches!(style(d), Style::Upstream { .. })
}

// ==================================================================
// The hooks
// ==================================================================

/// Java's `spellingPasses()`: the passes the base renderer runs before every other ([`crate::ansi::render_passes`]).
/// The product's: none. The upstream style's: `PurePrintForms.passes(literal)` -- the print forms, then
/// `TdsNullCells` -- a Float literal under a text written by H2's `PRINT_AS_FLOAT`, every other dialect's
/// `PRINT_BARE`.
pub fn spelling_passes<D: AnsiSqlRenderer>(d: &D) -> Vec<Box<dyn SqlRewriter>> {
    if !upstream(d) {
        return Vec::new();
    }
    vec![
        Box::new(PurePrintForms {
            literal: float_literal(d),
        }),
        Box::new(TdsNullCells),
    ]
}

/// Java's `floatToText(writer, x)` reached from a dialect's `FLOAT_TO_TEXT` arm (a node no pass reached): the
/// product's, the dialect's own; the upstream style's, `writer.expr(PurePrintForms.floatOf(x, literal), 0)`.
pub fn float_to_text<D: AnsiSqlRenderer>(d: &D, w: &mut SqlWriter, x: &SqlExpr) -> Result<(), Refusal> {
    if !upstream(d) {
        return d.float_to_text(w, x);
    }
    w.expr(d, &float_of(x.clone(), float_literal(d)), 0)?;
    Ok(())
}

/// Java's `raw(statement, writtenFor)`: the product runs a raw statement as written (main's Phase 6 B4 (ii)); the
/// upstream style's DuckDB and Postgres translate legend-engine's H2 text (`writtenFor` the engine's test database,
/// `RawSqlBoundary.ENGINE_TEXT`): DuckDB's in the flavour the two share, Postgres's with its column types (`DOUBLE
/// PRECISION`, `SMALLINT` for `TINYINT`) and a bare column name in lower case.
pub fn raw<D: AnsiSqlRenderer>(d: &D, statement: &str, written_for: Option<&str>) -> String {
    if !upstream(d) || written_for != Some(crate::raw_sql::ENGINE_TEXT) {
        return statement.to_owned();
    }
    match d.simple_name() {
        "DuckDb" => crate::raw_sql::translated(statement, &|types| types, &|bare| bare.to_owned()),
        "Postgres" => crate::raw_sql::translated(
            statement,
            &|types| crate::raw_sql::replace_word(&crate::raw_sql::double_precision(&types), "TINYINT", "SMALLINT"),
            // Java's `bare.toLowerCase(Locale.ROOT)`
            &|bare| bare.to_lowercase(),
        ),
        _ => statement.to_owned(),
    }
}

/// Whether DuckDB's passes run legend-engine's scan order (Java's `scanOrderPasses()`: the product's none; the upstream
/// style's `StableScanOrder` where the JVM's `legend.exec.engineScanOrder` is set).
pub fn engine_scan_order<D: AnsiSqlRenderer>(d: &D) -> bool {
    matches!(
        style(d),
        Style::Upstream {
            engine_scan_order: true
        }
    )
}

/// Java's SQLite `refusesDecimalArithmetic()`: the product refuses a Decimal's arithmetic by name (no exact decimal);
/// the upstream style writes it as REAL arithmetic, as legend-engine would (the edge program's §6 row 22).
pub fn refuses_decimal_arithmetic<D: AnsiSqlRenderer>(d: &D) -> bool {
    !upstream(d)
}

/// Java's MongoDB `dateTimeFormat()`: the product's ISO 8601 in UTC with six fraction digits and `Z`; the upstream
/// style's legend-pure's text, to the millisecond with `+0000`.
pub fn date_time_format<D: AnsiSqlRenderer>(d: &D) -> &'static str {
    if upstream(d) {
        "%Y-%m-%dT%H:%M:%S.%L+0000"
    } else {
        "%Y-%m-%dT%H:%M:%S.%L000Z"
    }
}

/// H2's database settings, the plan style's `DatabaseSettingsForm`: the product's `product` (H2's own defaults); the
/// upstream style's legend-engine's (`EngineDatabaseSettings`: `MODE=LEGACY`, and `DEFAULT_NULL_ORDERING=HIGH`, its
/// null placement).
pub fn h2_settings<D: AnsiSqlRenderer>(
    d: &D,
    product: &'static [(&'static str, &'static str)],
) -> &'static [(&'static str, &'static str)] {
    if upstream(d) {
        &[("MODE", "LEGACY"), ("DEFAULT_NULL_ORDERING", "HIGH")]
    } else {
        product
    }
}

// ==================================================================
// PurePrintForms
// ==================================================================

/// Java's `PurePrintForms.FloatLiteral`: how a Float LITERAL under a `toString` reaches the database in legend-engine's
/// SQL (its literal processor for a Float, per database).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FloatLiteral {
    /// The default processor (`%s`, legend-pure's `toString`): legend-pure's print, bare, an exact numeric.
    PrintBare,
    /// H2's processor (`CAST(%s AS FLOAT)`): legend-pure's print cast to H2's FLOAT, a double.
    PrintAsFloat,
}

/// The dialect's Float literal processor: H2's `PRINT_AS_FLOAT`, every other's `PRINT_BARE`.
fn float_literal<D: AnsiSqlRenderer>(d: &D) -> FloatLiteral {
    if d.simple_name() == "H2" {
        FloatLiteral::PrintAsFloat
    } else {
        FloatLiteral::PrintBare
    }
}

impl FloatLiteral {
    /// Java's `FloatLiteral.of(f)`: a finite literal as the processor writes it; a non-finite one as it is.
    fn of(self, f: SqlExpr) -> SqlExpr {
        let SqlExpr::FloatLit { value, .. } = &f else {
            return f;
        };
        if !value.value().is_finite() {
            return f;
        }
        let print = decimal_lit(
            BigDecimal::parse(&big_decimal_text(&carried_float(value.value())))
                .expect("legend-pure's print of a finite double is a decimal"),
        );
        match self {
            FloatLiteral::PrintBare => print,
            FloatLiteral::PrintAsFloat => cast_reason(print, SqlType::Scalar(Scalar::Double), Reason::Declared),
        }
    }
}

/// Java's `PurePrintForms.floatOf(x, literal)`: a Float's `toString` in a query as legend-engine writes it, the
/// database's cast to text (`cast(%s as varchar)`), a literal operand written by `literal`.
pub fn float_of(x: SqlExpr, literal: FloatLiteral) -> SqlExpr {
    let operand = if matches!(x, SqlExpr::FloatLit { .. }) {
        literal.of(x)
    } else {
        x
    };
    cast_reason(operand, SqlType::Scalar(Scalar::Varchar), Reason::User)
}

/// Java's `CellText.carriedFloat(double)`: legend-pure's print of a double -- `Double.toString`, or where that is in
/// exponent form its plain digits without trailing zeros, a point always.
pub fn carried_float(v: f64) -> String {
    let shortest = lite_javacompat::double_to_string(v);
    if !shortest.contains('E') {
        return shortest;
    }
    let plain = strip_trailing_zeros(&crate::java::big_decimal_plain(&shortest));
    if plain.contains('.') { plain } else { plain + ".0" }
}

/// `BigDecimal.stripTrailingZeros()` over a plain text: the fraction's trailing zeros gone, a point with none after it
/// gone too (an integer's own zeros stay: its plain text writes them).
fn strip_trailing_zeros(plain: &str) -> String {
    match plain.split_once('.') {
        Some((int, frac)) => {
            let frac = frac.trim_end_matches('0');
            if frac.is_empty() {
                int.to_owned()
            } else {
                format!("{int}.{frac}")
            }
        }
        None => plain.to_owned(),
    }
}

/// `new BigDecimal(plain).toString()` for a plain decimal text with a point (`BigDecimal.layoutChars(true)`): the
/// plain text, but where the scale is positive and the adjusted exponent below -6, the scientific form
/// (`0.000000013421` is `1.3421E-8`).
fn big_decimal_text(plain: &str) -> String {
    let (sign, unsigned) = match plain.strip_prefix('-') {
        Some(rest) => ("-", rest),
        None => ("", plain),
    };
    let (int, frac) = unsigned.split_once('.').unwrap_or((unsigned, ""));
    let scale = frac.len() as i64;
    let digits = format!("{int}{frac}");
    let coeff = digits.trim_start_matches('0');
    let coeff = if coeff.is_empty() { "0" } else { coeff };
    // BigDecimal has no negative zero
    let sign = if coeff == "0" { "" } else { sign };
    let adjusted = -scale + (coeff.len() as i64 - 1);
    if scale == 0 || adjusted >= -6 {
        // plain: the unscaled digits with the point placed (the text it was, its leading zeros normalised)
        return format!("{sign}{}", crate::java::plain(false, coeff, scale));
    }
    let mut out = String::from(sign);
    out.push_str(&coeff[..1]);
    if coeff.len() > 1 {
        out.push('.');
        out.push_str(&coeff[1..]);
    }
    out.push('E');
    out.push_str(&adjusted.to_string());
    out
}

/// Java's `PurePrintForms`, the edge's first pass: a Float's text (`FLOAT_TO_TEXT`) as legend-engine writes it
/// ([`float_of`]), a DateTime's (`DATETIME_TO_TEXT`) as legend-pure's print form ([`date_time_print`]), and a joined
/// element's text (`CELL_TEXT` under a join) as its text or `TDSNull` ([`joined`]). A hook after the walk, as Java's
/// `expr` is.
#[derive(Debug)]
pub struct PurePrintForms {
    literal: FloatLiteral,
}

impl SqlRewriter for PurePrintForms {
    fn name(&self) -> &'static str {
        "PurePrintForms"
    }

    fn expr(&mut self, e: SqlExpr) -> Result<Rw<SqlExpr>, Refusal> {
        if let Some(j) = joined(&e)? {
            return Ok(Rw::New(j));
        }
        match &e {
            SqlExpr::Call {
                r#fn: SqlFn::FloatToText,
                args,
                ..
            } => {
                // Java's `floatOf(expr(c.args().get(0)), floatLiteral)`: this hook over the (walked) argument
                let x = self.expr(arg(args, 0)?.clone())?.into_inner();
                Ok(Rw::New(float_of(x, self.literal)))
            }
            SqlExpr::Call {
                r#fn: SqlFn::DatetimeToText,
                args,
                ..
            } => {
                // legend-pure's print form, composed here (census B12: the DATETIME_PRINT node gone)
                let x = self.expr(arg(args, 0)?.clone())?.into_inner();
                Ok(Rw::New(date_time_print(x)))
            }
            _ => Ok(Rw::Same(e)),
        }
    }
}

/// Java's `PurePrintForms.TdsNullCells`, after [`PurePrintForms`]: a `CELL_TEXT` no join read (a TDS cell's
/// `toString`), legend-engine's `TDSNull` where the cell is empty.
#[derive(Debug, Default)]
pub struct TdsNullCells;

impl SqlRewriter for TdsNullCells {
    fn name(&self) -> &'static str {
        "PurePrintForms.TdsNullCells"
    }

    fn expr(&mut self, e: SqlExpr) -> Result<Rw<SqlExpr>, Refusal> {
        if is_joined(&e) {
            return Ok(Rw::New(tds_null_of(&e)?));
        }
        Ok(Rw::Same(e))
    }
}

/// legend-engine's text of an empty TDS cell (Java's `Presenter.TDS_NULL`).
const TDS_NULL: &str = "TDSNull";

fn is_joined(e: &SqlExpr) -> bool {
    matches!(
        e,
        SqlExpr::Call {
            r#fn: SqlFn::CellText,
            ..
        }
    )
}

/// Java's `tdsNullOf(joined)`: a `CELL_TEXT`'s operand, `TDSNull` where it is empty.
fn tds_null_of(joined: &SqlExpr) -> Result<SqlExpr, Refusal> {
    let SqlExpr::Call { args, .. } = joined else {
        return Err(Refusal::class_cast(crate::java::simple_name(joined), "Call"));
    };
    Ok(call(SqlFn::Coalesce, vec![arg(args, 0)?.clone(), string_lit(TDS_NULL)]))
}

/// Java's `PurePrintForms.joined(e)`: a join's element texts as legend-engine writes them -- a list's elements
/// (`STRING_AGG` over a `LIST_TRANSFORM` whose lambda's body is a `CELL_TEXT`), each `COALESCE(x, 'TDSNull')`; a row's
/// cells (`COALESCE(STRING_AGG(<the cells>, sep), ..)`), the cells and the separator concatenated, an empty separator
/// no part. None where `e` is neither.
fn joined(e: &SqlExpr) -> Result<Option<SqlExpr>, Refusal> {
    if let SqlExpr::ReduceCollection {
        reducer: AggFn::StringAgg,
        collection,
        extras,
        ..
    } = e
        && let SqlExpr::Call {
            r#fn: SqlFn::ListTransform,
            args,
            ..
        } = collection.as_ref()
        && args.len() == 2
        && let SqlExpr::Lambda(l) = &args[1]
        && is_joined(&l.body)
    {
        let transformed = call(
            SqlFn::ListTransform,
            vec![
                args[0].clone(),
                SqlExpr::Lambda(lambda_of(l.params.clone(), tds_null_of(&l.body)?)),
            ],
        );
        return Ok(Some(reduce_collection(AggFn::StringAgg, transformed, extras.clone())));
    }
    let SqlExpr::Call {
        r#fn: SqlFn::Coalesce,
        args,
        ..
    } = e
    else {
        return Ok(None);
    };
    if args.len() != 2 {
        return Ok(None);
    }
    let SqlExpr::ReduceCollection {
        reducer: AggFn::StringAgg,
        collection,
        extras,
        ..
    } = &args[0]
    else {
        return Ok(None);
    };
    if extras.len() != 1 {
        return Ok(None);
    }
    let SqlExpr::ArrayLit { elements: cells, .. } = collection.as_ref() else {
        return Ok(None);
    };
    if cells.is_empty() || !cells.iter().all(is_joined) {
        return Ok(None);
    }
    let sep = match &extras[0] {
        SqlExpr::StringLit { value, .. } if value.is_empty() => None,
        other => Some(other),
    };
    let mut parts = Vec::with_capacity(cells.len() * 2);
    for cell in cells {
        if !parts.is_empty()
            && let Some(sep) = sep
        {
            parts.push(sep.clone());
        }
        parts.push(tds_null_of(cell)?);
    }
    Ok(Some(if parts.len() == 1 {
        parts.swap_remove(0)
    } else {
        // Java's `new SqlExpr.Call(CONCAT, parts)`: the canonical constructor, its fact computed
        call(SqlFn::Concat, parts)
    }))
}

/// Java's `PureDateTimePrint.of(x)`: legend-pure's print form of a DateTime read from a database -- `T`, the
/// fraction's digits with their trailing zeros trimmed, `+0000`.
pub fn date_time_print(x: SqlExpr) -> SqlExpr {
    crate::texts::composed(x, "+0000")
}

#[cfg(test)]
mod tests;
