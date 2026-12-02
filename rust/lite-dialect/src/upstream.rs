// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE EDGE'S UPSTREAM STYLE (the owner's ruling 48, 2026-11-30; ruling 52, 2026-12-02): main's `edge.PureText`
//! dialects -- twelve Java classes, each SUBCLASSING its product dialect and overriding the arms that spell upstream's
//! text -- as one style of the Rust product dialects, chosen through the seam's spec (`"style": "upstream"`). The JVM's
//! `edge.PureText.dialect(type)` is the Rust dialect of that name in this style; no Java dialect comes back.
//!
//! Every upstream spelling lives in this module; a product dialect holds only the call of its hook (each hook below
//! answers the product's own form outside the style, so the product reads as before). At main's `f9d7c7c530` (merged
//! 2026-12-02, ruling 52) `PureText` keeps two of the seven hooks ruling 48 replayed:
//!
//! - [`refuses_decimal_arithmetic`]: SQLite's decimal arithmetic, written as REAL arithmetic;
//! - [`h2_settings`]: H2's database settings, legend-engine's (`MODE=LEGACY`, `DEFAULT_NULL_ORDERING=HIGH`: the edge's
//!   `EngineDatabaseSettings`).
//!
//! and until the tests' harness style takes it, [`raw`]: DuckDB's and Postgres's translation of legend-engine's H2
//! text (`RawSqlBoundary.translated`; main moved it to `compat.HarnessText`, `ce78537498`).
//!
//! The rest went with main's edition program (step 8 and part B's B9): the print forms (`PurePrintForms` with
//! `PureDateTimePrint` and `TdsNullCells`, `27896bd5f9`, `6c6fd266b4`: a toString at a last step is legend-pure's
//! print, written in Java at the edge; an empty cell's `TDSNull` a row of the doors' tables), every `floatToText`
//! override (`3a77e88968`), MongoDB's date format (`+0000`) and DuckDB's scan order (`StableScanOrder` behind
//! `legend.exec.engineScanOrder`, `b014747715`, S446) -- with them this module's `spelling_passes`, `float_to_text`,
//! `date_time_format` and `engine_scan_order`, `scan_order.rs` and the seam's `engineScanOrder` field.
//!
//! The four styles of main's edge (`UPSTREAM`, `PURE_V1`, `ENGINE_TESTS`, `ENGINE_PCT`) hand the same dialects
//! (`UPSTREAM.dialect(type)`), so the seam knows one style.

use crate::renderer::AnsiSqlRenderer;

/// The style a dialect spells in, chosen by the seam's spec.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Style {
    /// The product's own spellings (no `style` in the spec).
    #[default]
    Product,
    /// The edge's upstream style (`"style": "upstream"`): main's `edge.PureText.<Dialect>`. (Until 2026-12-02 it
    /// carried the JVM's `legend.exec.engineScanOrder`, DuckDB's `scanOrderPasses`: gone with main's B9.)
    Upstream,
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
    style(d) == Style::Upstream
}

// ==================================================================
// The hooks
// ==================================================================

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

/// Java's SQLite `refusesDecimalArithmetic()`: the product refuses a Decimal's arithmetic by name (no exact decimal);
/// the upstream style writes it as REAL arithmetic, as legend-engine would (the edge program's §6 row 22).
pub fn refuses_decimal_arithmetic<D: AnsiSqlRenderer>(d: &D) -> bool {
    !upstream(d)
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

#[cfg(test)]
mod tests;
