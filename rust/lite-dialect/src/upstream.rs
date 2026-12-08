// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE EDGE'S UPSTREAM STYLE (the owner's ruling 48, 2026-11-30; ruling 52, 2026-12-02): main's `edge.PureText`
//! dialects -- twelve Java classes, each SUBCLASSING its product dialect and overriding the arms that spell upstream's
//! text -- as one style of the Rust product dialects, chosen through the seam's spec (`"style": "upstream"`). The JVM's
//! `edge.PureText.dialect(type)` is the Rust dialect of that name in this style; no Java dialect comes back.
//!
//! At main's `f9d7c7c530` (merged 2026-12-02, ruling 52) `PureText` kept two of the seven hooks ruling 48 replayed; main
//! at `2a35b99442` (stage D, the owner's ruling 54; the module itself goes with the style) keeps none: SQLite's decimal
//! arithmetic is refused at every door (main's L4, `0c36af6831`: the edge's REAL arithmetic went), and H2's database
//! settings, legend-engine's `MODE=LEGACY` and `DEFAULT_NULL_ORDERING=HIGH`, the edge's `EngineDatabaseSettings`, are
//! H2's own data since main's L6 (the seam spec's `settings`, `crate::h2::H2::with_settings`).
//!
//! `raw`, DuckDB's and Postgres's translation of legend-engine's H2 text, main moved to the tests' harness
//! (`compat.HarnessText`'s subclasses of the product's DuckDb and Postgres, `ce78537498`): the HARNESS style here
//! ([`Style::Harness`], `"style": "harness"`), the product's in every other hook, its translation
//! [`crate::raw_sql::raw`]'s (ruling 52: `raw` stays Rust; no Java dialect comes back).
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
    /// The tests' harness style (`"style": "harness"`, the owner's ruling 52): main's `compat.HarnessText.DuckDb` and
    /// `.Postgres`, the product's dialect of the name with legend-engine's H2 text translated by `raw`
    /// ([`crate::raw_sql::raw`]); DuckDB's and Postgres's alone (main has no other).
    Harness,
}

impl Style {
    /// The spec's name of the upstream style.
    pub const UPSTREAM: &'static str = "upstream";
    /// The spec's name of the tests' harness style.
    pub const HARNESS: &'static str = "harness";
    /// The dialects the harness style has (main's `compat.HarnessText`'s two subclasses).
    pub const HARNESSED: &'static [&'static str] = &["DuckDb", "Postgres"];
}

/// `d` made to spell in `style` (the seam's spec; a test's dialect of the edge).
pub fn styled<D: AnsiSqlRenderer>(d: D, style: Style) -> D {
    d.ansi_state().style.set(style);
    d
}

/// The style `d` spells in.
pub(crate) fn style<D: AnsiSqlRenderer>(d: &D) -> Style {
    d.ansi_state().style.get()
}

#[cfg(test)]
mod tests;
