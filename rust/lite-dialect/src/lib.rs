// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! legend-lite's SQL dialects, ported from `core/src/main/java/com/legend/sql/dialect` (docs/rust-port/PHASE1.md,
//! steps 3 to 6): a `lite_sql` statement rendered to SQL exactly as the JVM renders it, held to Java's own answers by
//! the golden oracles (`tests/dialect_differential.rs`, `PARITY.md`).
//!
//! The shape (docs/rust-port/TRIAGE.md D3):
//!
//! - [`AnsiSqlRenderer`] is Java's abstract base as a trait: each protected hook a method whose default is the base's
//!   body, written once as a free function of [`ansi`], so an override's `super.x(...)` is `ansi::x(self, ...)`; the
//!   base's `final` helpers are `ansi`'s free functions alone. [`DuckDb`], [`H2`], [`Postgres`], [`Sqlite`] (Java's
//!   `SQLite`), [`Trino`], [`Databricks`],
//!   [`ClickHouse`], [`BigQuery`], [`Snowflake`], [`MariaDb`] (MySQL's is its `mysql` profile) and [`MongoDb`] (whose
//!   text is an aggregation pipeline: [`mongodb::pipeline`] and [`mongodb::json`] are its own machinery) are structs
//!   implementing it. Each spells in the product's style alone: the compatibility edge's upstream style (main's
//!   `edge.PureText` dialects, the owner's ruling 48) and the tests' harness's (`compat.HarnessText`, ruling 52) went
//!   2026-12-08 at the merge of main at `2a35b99442` (the owner's ruling 54: main deleted both; H2's settings are its
//!   connection's data, the seam spec's `settings`). (The engine-text dialects -- `EngineStyleH2`, `EngineStyleDB2`,
//!   `EngineStyleComposite`, legend-engine's own text -- were deleted 2026-11-30, as main's A2 deleted the Java
//!   printers.)
//! - [`SqlWriter`] is Java's one place SQL is written: text in order, each bound parameter recorded where its
//!   placeholder lands, the per-key regions; [`RenderedStatement`] is what it hands back, every record's `Display`
//!   Java's record `toString`.
//! - Every Java `throw` is a [`Refusal`]: the class Java threw and its exact message.
//! - The MIR passes ([`rewriter`], [`passes`], [`carrier`], [`h2_passes`], [`shared_passes`],
//!   [`explosion_markers`], [`common_subexpressions`], and a dialect's own module where only it installs one) run at
//!   render entry in
//!   Java's order, each its Java class ported; a node they build carries the type fact Java's constructor computes
//!   ([`build`] over [`typing`], Java's `SqlTyping`).
//! - [`SqlDialect`] is Java's interface: every method, its defaults Java's, so [`DuckDb`] overrides what `DuckDb.java`
//!   overrides -- the catalog decisions ([`catalog_model`]), the host operations ([`host_ops`]), the session facts --
//!   and [`H2`] what `H2.java` overrides.
//! - [`dispatch`] is the seam the JVM calls through (`lite-ffi`'s `lite_dialect`): one op of a dialect, JSON in and
//!   JSON out, every op and form written down in `SEAM.md`.
//!
//! A statement nests deep: render it on a thread with a big stack (the deepest tree of the oracles needs more than 2 MB
//! in a debug build).

// 2026-11-11 (docs/rust-port/PHASE3_CRATES.md §3): no unsafe code but lite-base's arena and lite-ffi's boundary
#![forbid(unsafe_code)]

pub mod ansi;
pub mod bigquery;
pub mod build;
pub mod carrier;
pub mod catalog;
pub mod catalog_model;
pub mod clickhouse;
pub mod common_subexpressions;
pub mod correlated_filters;
pub mod databricks;
pub mod ddl_spelling;
pub mod decode_shapes;
pub mod dialect;
pub mod duckdb;
pub mod duckdb_spellings;
pub mod exists_joins;
pub mod explosion_markers;
pub mod h2;
pub mod h2_passes;
pub mod host_ops;
pub mod java;
pub mod json;
pub mod kinds;
pub mod long_rows;
pub mod mariadb;
pub mod mongodb;
pub mod passes;
pub mod pieces;
pub mod postgres;
pub mod query_blocks;
pub mod refusal;
pub mod renderer;
pub mod rewriter;
pub mod same_values;
pub mod seam;
pub mod stack;
pub mod select_levels;
pub mod shared_passes;
pub mod shared_relations;
pub mod snowflake;
pub mod sqlite;
pub mod statement;
pub mod statement_forms;
pub mod texts;
pub mod trino;
pub mod typing;
pub mod wire_names;
pub mod writer;

pub use bigquery::BigQuery;
pub use clickhouse::ClickHouse;
pub use databricks::Databricks;
pub use dialect::{DataPayload, KeysSnapshot, SqlDialect};
pub use duckdb::DuckDb;
pub use h2::H2;
pub use mariadb::MariaDb;
pub use mongodb::MongoDb;
pub use postgres::Postgres;
pub use refusal::Refusal;
pub use renderer::{AnsiSqlRenderer, AnsiState, Lexicon, PlanParam};
pub use rewriter::SqlRewriter;
pub use seam::dispatch;
pub use snowflake::Snowflake;
pub use sqlite::Sqlite;
pub use statement::{AsText, Bind, Binding, RaiseSite, Region, RenderedStatement};
pub use trino::Trino;
pub use writer::SqlWriter;

#[cfg(test)]
mod pass_tests;
#[cfg(test)]
mod stored_reads_twin_tests;
#[cfg(test)]
mod tests;
