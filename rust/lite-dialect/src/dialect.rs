// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `SqlDialect` (`core/src/main/java/com/legend/sql/dialect/SqlDialect.java`), the interface the JVM shim keeps:
//! every method, object-safe so the seam (`crate::seam`) holds any dialect. What Java's `AnsiSqlRenderer` implements
//! (the renders and the naming helpers; `raw` until 2026-12-08, deleted with main's) has no default here: a renderer's
//! impl forwards to its [`crate::AnsiSqlRenderer`] methods. Every interface default is a default method with Java's
//! body, so a dialect overrides exactly what its Java class overrides.

use crate::catalog_model::{CatalogColumn, CatalogType, Conversion};
use crate::host_ops::{HostOperations, Refused};
use crate::refusal::Refusal;
use crate::statement::{RenderedStatement, utf16_len};
use crate::wire_names;
use lite_sql::{Scalar, SourceUrl, SqlDdl, SqlDml, SqlExpr, SqlQuery, SqlSource, SqlType};

/// How a dynamic pivot's probe plan's two statements see one state of the data (Java's `SqlDialect.KeysSnapshot`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum KeysSnapshot {
    /// a transaction, the database's own isolation kept
    Transaction,
    /// a transaction at REPEATABLE READ
    RepeatableRead,
    /// a transaction at SERIALIZABLE
    Serializable,
    /// no transaction across statements
    None,
}

/// A CSV file's load as a dialect spells it (Java's `SqlDialect.CsvLoad`, main's A3 of the data delivery design,
/// merged 2026-11-23): the database's reader, its statements in order, each `?` the runner's copy's path; `after`, the
/// statements that undo what they set on the session (H2's path variable), run on every exit, a failed load's too.
#[derive(Debug, Clone, PartialEq)]
pub struct CsvLoad {
    /// the reader's statements, in order
    pub statements: Vec<String>,
    /// the statements that undo what they set on the session
    pub after: Vec<String>,
    /// the raise sites its render wrote (main's phase D Phase 2, merged 2026-11-30: its statements' one site table)
    pub sites: Vec<crate::statement::RaiseSite>,
}

impl CsvLoad {
    /// Java's constructor of a load whose render wrote no raise yet (its sites added by the render that returns it,
    /// `with_sites`): refused for no statement.
    pub fn new(statements: Vec<String>, after: Vec<String>) -> Result<CsvLoad, Refusal> {
        if statements.is_empty() {
            return Err(Refusal::illegal_argument("a CSV load of no statement"));
        }
        Ok(CsvLoad {
            statements,
            after,
            sites: Vec::new(),
        })
    }

    /// Java's `withSites`: this load with the raise sites its render wrote.
    pub fn with_sites(self, written: Vec<crate::statement::RaiseSite>) -> CsvLoad {
        CsvLoad { sites: written, ..self }
    }
}

impl std::fmt::Display for CsvLoad {
    /// Java's record `toString`: `CsvLoad[statements=[...], after=[...], sites=[...]]`.
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(
            f,
            "CsvLoad[statements={}, after={}, sites={}]",
            crate::statement::list_text(&self.statements),
            crate::statement::list_text(&self.after),
            crate::statement::list_text(&self.sites)
        )
    }
}

/// A `data:` payload as the planner hands it to the dialect (Java's `SqlDialect.DataPayload`, main's JSON pass of
/// 2026-11-11, merged 2026-11-23 at `4dfbb5b76`): the source it was read from and its elements cut once (an array's
/// elements, or a frame's records in their order). How it reaches the database is the dialect's `deliver`.
#[derive(Debug, Clone, PartialEq)]
pub struct DataPayload {
    /// the source the payload was read from
    pub source: SourceUrl,
    /// each element's JSON text, in order
    pub elements: Vec<String>,
    /// the characters of the payloads its statement binds before this one, each slot counted
    pub bound_before: i64,
    /// whether the statement binds a value only its run knows (whose size no plan can count)
    pub run_values: bool,
}

impl DataPayload {
    /// Java's `DataPayload.ELEMENT`: the element's column, each element's JSON.
    pub const ELEMENT: &'static str = "data";

    /// Java's canonical constructor: refused for a negative count of characters bound before it.
    pub fn new(
        source: SourceUrl,
        elements: Vec<String>,
        bound_before: i64,
        run_values: bool,
    ) -> Result<DataPayload, Refusal> {
        if bound_before < 0 {
            return Err(Refusal::illegal_argument(format!(
                "a payload's characters bound before it: {bound_before}"
            )));
        }
        Ok(DataPayload {
            source,
            elements,
            bound_before,
            run_values,
        })
    }

    /// The relation's columns: the element, and its place where the source reads it (Java's `columnNames`).
    pub fn column_names(&self) -> Vec<String> {
        if self.source.placed() {
            vec![DataPayload::ELEMENT.to_owned(), SourceUrl::PLACE.to_owned()]
        } else {
            vec![DataPayload::ELEMENT.to_owned()]
        }
    }

    /// The elements as one JSON array, in their order: the text a database splits itself (Java's `array`).
    pub fn array(&self) -> String {
        format!("[{}]", self.elements.join(","))
    }

    /// The array's length as Java's `String.length()` counts it (UTF-16 units).
    pub fn array_length(&self) -> i64 {
        utf16_len(&self.array()) as i64
    }

    /// The source, its payload the elements' one array: what a statement that splits the payload itself reads (Java's
    /// `bound`), its dialect binding the array to its placeholder when it renders it.
    pub fn bound(&self) -> SqlSource {
        SqlSource::SourceUrl(SourceUrl {
            url: format!("data:application/json,{}", self.array()),
            alias: self.source.alias.clone(),
            outputs: self.source.outputs.clone(),
            form: self.source.form,
        })
    }
}

/// `payload`'s elements as the statement's own rows (Java's `SqlDialect.inlineRows`, a default method): each element,
/// and its place where the source reads it, a row -- the element's JSON text cast to JSON. A payload of no element is
/// the relation's columns and no row: one row of typed NULLs, which VALUES needs, removed by `WHERE FALSE`.
/// A script's statements, one a line, each ended by one `;`: a statement the dialect wrote ends in its own (a DDL or
/// DML statement's render), a statement split from an author's text in none -- never two (Java's
/// `AnsiSqlRenderer.terminatedEach`, main's #153, the setup-SQL build, 2026-12-06: a test's setup text written by the
/// dialect was joined as `;;`).
pub fn terminated_each(statements: &[String]) -> String {
    let mut sb = String::new();
    for s in statements {
        if !sb.is_empty() {
            sb.push('\n');
        }
        sb.push_str(s);
        if !s.ends_with(';') {
            sb.push(';');
        }
    }
    sb
}

pub fn inline_rows(payload: &DataPayload) -> Result<SqlSource, Refusal> {
    let u = &payload.source;
    let columns = payload.column_names();
    let json = SqlType::Scalar(Scalar::Json);
    if payload.elements.is_empty() {
        let mut none = vec![crate::build::cast(crate::build::null_lit(), json)];
        if u.placed() {
            none.push(crate::build::int_lit(0));
        }
        let values = SqlSource::Values {
            rows: vec![none],
            columns,
            alias: format!("{}_none", u.alias),
            outputs: u.outputs.clone(),
            payload: None,
        };
        let select = crate::build::with_where(crate::build::star_of(values)?, Some(crate::build::bool_lit(false)))?;
        return Ok(SqlSource::Subselect {
            inner: Box::new(SqlQuery::Select(Box::new(select))),
            alias: u.alias.clone(),
            frame_name: None,
        });
    }
    let rows = payload
        .elements
        .iter()
        .enumerate()
        .map(|(i, e)| {
            let element: SqlExpr = crate::build::cast(crate::build::string_lit(e), json.clone());
            if u.placed() {
                vec![element, crate::build::int_lit(i as i64)]
            } else {
                vec![element]
            }
        })
        .collect();
    Ok(SqlSource::Values {
        rows,
        columns,
        alias: u.alias.clone(),
        outputs: u.outputs.clone(),
        payload: None,
    })
}

/// A fused verdict statement's savepoint texts (Java's `SqlDialect.VerdictSavepoint`): set before the statement, rolled
/// back to when the database rejects it, released otherwise.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VerdictSavepoint {
    /// the savepoint set before the statement
    pub set: String,
    /// rolled back to when the database rejects the statement
    pub rollback_to: String,
    /// released otherwise
    pub release: String,
}

/// How a raise this dialect keeps in the SESSION is read back after a statement fails (Java's
/// `SqlDialect.RaiseReadBack`, main's C2 of 2026-11-12, merged 2026-11-23 at `4dfbb5b76`): `read` selects the one text,
/// `reset` clears it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RaiseReadBack {
    /// selects the held raise's text (one row, one column; null where none is held)
    pub read: String,
    /// clears it
    pub reset: String,
}

/// The settings a database this dialect writes for must have (Java's `SqlDialect.DatabaseSettings`, main's of
/// 2026-11-12, merged 2026-11-23 at `4dfbb5b76`): each a name and its value as the database reports them, and the
/// statement answering each it has otherwise.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DatabaseSettings {
    /// each required setting's name and value, in order
    pub required: Vec<(String, String)>,
    /// the statement reading back each required setting the database has otherwise
    pub read_back: String,
}

impl KeysSnapshot {
    /// The constant's Java `name()`.
    pub fn as_str(self) -> &'static str {
        match self {
            KeysSnapshot::Transaction => "TRANSACTION",
            KeysSnapshot::RepeatableRead => "REPEATABLE_READ",
            KeysSnapshot::Serializable => "SERIALIZABLE",
            KeysSnapshot::None => "NONE",
        }
    }
}

/// A dialect as its callers use it (Java's `SqlDialect`).
pub trait SqlDialect {
    /// Java's `getClass().getSimpleName()`, which the defaults' refusals name.
    fn dialect_name(&self) -> &'static str;

    // ---- the renders (AnsiSqlRenderer's)

    /// Java's `render(SqlQuery)`: the statement as text, refused when it binds a parameter.
    fn render(&self, query: SqlQuery) -> Result<String, Refusal>;
    /// Java's `renderInline(SqlQuery)`: `render` in single-line mode.
    fn render_inline(&self, query: SqlQuery) -> Result<String, Refusal>;
    /// Java's `renderStatement(SqlQuery)`.
    fn render_statement(&self, query: SqlQuery) -> Result<RenderedStatement, Refusal>;
    /// Java's `renderAlone(SqlQuery)` (main's `e1ec68ff6f`; stage R, T4): `render_statement`'s, for a query that is
    /// the whole of what a plan sends -- on a database that a host sends one request a statement, written to go alone
    /// where it can (`RenderedStatement::alone`). The interface's default, as Java's: the statement (Snowflake alone
    /// overrides it).
    fn render_alone(&self, query: SqlQuery) -> Result<RenderedStatement, Refusal> {
        self.render_statement(query)
    }

    /// Java's `AnsiSqlRenderer.passed` (the cast-and-case census's reader, main's E-4 of 2026-11-12, `PassedTrees`):
    /// `query` after this dialect's render passes, before its result's labels and its text -- the tree its render
    /// writes.
    fn passed(&self, query: SqlQuery) -> Result<SqlQuery, Refusal>;

    /// `passed` with every pass run and the pre-scan audited ([`crate::ansi::passed_audited`]): the differential's.
    #[doc(hidden)]
    fn passed_audited(&self, query: SqlQuery) -> Result<SqlQuery, Refusal> {
        self.passed(query)
    }
    /// Java's `render(SqlDdl)`.
    fn render_ddl(&self, ddl: &SqlDdl) -> Result<String, Refusal>;
    /// Java's `render(SqlDml)`.
    fn render_dml(&self, dml: &SqlDml) -> Result<String, Refusal>;
    /// Java's `renderStatement(SqlDml)`.
    fn render_dml_statement(&self, dml: &SqlDml) -> Result<RenderedStatement, Refusal>;
    /// Java's `csvLoad(SqlDml.LoadCsv)` (main's A3, merged 2026-11-23): how this dialect's database READS a CSV file
    /// into a table -- its own reader over the runner's verified copy -- or its refusal by name.
    fn csv_load(&self, load: &SqlDml) -> Result<CsvLoad, Refusal>;
    /// Java's `deliver(DataPayload)` (main's JSON pass, 2026-11-11, merged 2026-11-23): the source a statement reads
    /// `payload` from on this database -- one bound parameter the database splits ([`DataPayload::bound`]) or the
    /// statement's own rows ([`inline_rows`]). Each dialect answers its own, no default.
    fn deliver(&self, payload: &DataPayload) -> Result<SqlSource, Refusal>;
    // (`raw(statement, writtenFor)`, authored raw SQL in the session's language: gone 2026-12-08 with main's
    // SqlDialect.raw, #153 `85546560c6` -- a test's text written for H2 is read into the product's tree by the test
    // planner, main's setup-SQL build; the owner's ruling 54)
    /// Java's `storedName(name, declaredQuoted)`.
    fn stored_name(&self, name: &str, declared_quoted: bool) -> String;
    /// Java's `physicalName(name)`.
    fn physical_name(&self, name: &str) -> String;
    /// Java's `insertColumnName(name, declaredQuoted)`.
    fn insert_column_name(&self, name: &str, declared_quoted: bool) -> String;
    /// Java's `AnsiSqlRenderer.readsStored(ColumnType)` (protected; the `StoredReads` pass's question, which core's
    /// same-package tests ask a dialect directly): whether this dialect reads a column stored as `t` other than as the
    /// database holds it.
    fn reads_stored(&self, t: &lite_sql::ColumnType) -> bool;
    /// Java's `AnsiSqlRenderer.tableName(name, quoting)` (protected; a same-package test asks it): a stored table's
    /// name as a query reads it.
    fn table_name_spelled(&self, name: &str, quoting: lite_sql::NameQuoting) -> String;

    // ---- the interface's defaults

    /// The statements a session runs before its first (Java's `sessionSetup`). Default: none.
    fn session_setup(&self) -> Vec<String> {
        Vec::new()
    }

    /// The statements a TEST plan's session runs after `session_setup`, so a test body's outcome is one on every run
    /// (Java's `testSessionSetup`, main's G10 of 2026-11-19, merged 2026-11-30 at `8d6bc27c5`). Default: none.
    fn test_session_setup(&self) -> Vec<String> {
        Vec::new()
    }

    /// How this dialect's database computes with a Float literal, by the name of Java's `SqlExpr.FloatLit.Kind`
    /// (`floatLiteralKind`, main's S20 of 2026-11-17, merged 2026-11-30 at `8d6bc27c5`): the product's double, `DOUBLE`,
    /// but where a lane has not measured its DOUBLE literal yet (ClickHouse, BigQuery, Snowflake: `DECIMAL`).
    fn float_literal_kind(&self) -> &'static str {
        "DOUBLE"
    }

    /// Whether this dialect writes `erf` itself (Java's `hasErf`, abstract on main's `SqlDialect` since `e1ec68ff6f`;
    /// the resync of stage R): a fact the JVM's planner hands the lowering (`SqlDialect.facts()`), which writes a
    /// formula in its place where the answer is no. Main's renderer base answers no ("most databases have none");
    /// ClickHouse, Postgres and Trino answer yes.
    fn has_erf(&self) -> bool {
        false
    }

    /// What a session that writes the rows a table keeps runs after `session_setup` (Java's `landingSessionSetup`,
    /// main's at `e1ec68ff6f`; read by `planner.Targets` and, for a host plan of ANY query, by `planner.HostPlans`):
    /// how this database writes a value as text. Default: none (Postgres states two).
    fn landing_session_setup(&self) -> Vec<String> {
        Vec::new()
    }

    /// The digits of a second a `TIMESTAMP` column keeps, as this dialect's DDL declares one (Java's
    /// `timestampColumnDigits`, main's S181, merged 2026-11-23 at `4dfbb5b76`): each dialect states its own.
    fn timestamp_column_digits(&self) -> i32;

    /// The digits of a second the database's finest date-time keeps (Java's `finestTimestampDigits`,
    /// `SqlDdl.ColumnType.Kind.TIMESTAMP_FINEST`; main's #153, `49c17cc978`, merged at `2a35b99442`): nine where the
    /// database has a nanosecond type; a database whose finest keeps fewer states its own (ruling 7). Each dialect
    /// states its own, as `timestamp_column_digits` (no default).
    fn finest_timestamp_digits(&self) -> i32;

    /// How a raise kept in the session is read back after a statement fails (Java's `raiseReadBack`, merged
    /// 2026-11-23): none where the database's errors carry the raise. Each dialect answers.
    fn raise_read_back(&self) -> Option<RaiseReadBack>;

    /// The settings a database this dialect writes for must have (Java's `databaseSettings`, merged 2026-11-23):
    /// none where it needs none. Each dialect answers.
    fn database_settings(&self) -> Option<DatabaseSettings>;

    /// Whether the database writes each read of a common table expression again (Java's
    /// `writesEachReadOfAWithAgain`, merged 2026-11-23). Default: it does not.
    fn writes_each_read_of_a_with_again(&self) -> bool {
        false
    }

    /// Whether a relation read more than once is staged as a temporary table where the database writes each read
    /// of a WITH again (Java's `stagesSharedRelations`, merged 2026-11-23). Default: whenever it writes them again.
    fn stages_shared_relations(&self) -> bool {
        self.writes_each_read_of_a_with_again()
    }

    // (for_server and server_versions went 2026-11-10 with main's SqlDialect, which lost both on 2026-11-05: lite's one
    // H2, no plan names a server version)

    /// Whether a `RelationalDatabaseConnection` declares this database. Default: relational.
    fn relational(&self) -> bool {
        true
    }

    /// Whether this database runs in this process. Default: a server.
    fn in_process(&self) -> bool {
        false
    }

    /// Whether a program's staged table is dropped with its transaction. Default: it is not.
    fn drops_staged_tables_with_their_transaction(&self) -> bool {
        false
    }

    /// A result column's type as the driver names it, in the wire vocabulary. Default: `WireNames.fold`.
    fn wire_type_name(&self, driver_type_name: Option<&str>) -> String {
        wire_names::fold(driver_type_name)
    }

    /// The wire name a late-bound or pivot-made column is typed by; none where the name alone does not say the type.
    /// Default: `wireTypeName`'s.
    fn typing_wire_name(&self, driver_type_name: Option<&str>) -> Option<String> {
        Some(self.wire_type_name(driver_type_name))
    }

    /// Whether this database delivers a column labelled `label` as the wire type `wire` by a carrier convention of its
    /// own. Default: it has none.
    fn delivers_own(&self, label: &SqlType, wire: &str) -> bool {
        let _ = (label, wire);
        false
    }

    /// This database's keys snapshot. Default: refused, naming the dialect.
    fn keys_snapshot(&self) -> Result<KeysSnapshot, Refusal> {
        Err(Refusal::capability(format!(
            "a dynamic pivot's probe plan reached {}, which says no snapshot for it",
            self.dialect_name()
        )))
    }

    /// The most columns one result answers (`Ok(None)`: no limit, or none known). Default: refused, naming the
    /// dialect.
    fn result_column_limit(&self) -> Result<Option<i32>, Refusal> {
        Err(Refusal::capability(format!(
            "a dynamic pivot's probe plan reached {}, which says no column limit for it",
            self.dialect_name()
        )))
    }

    /// Whether dynamic PIVOT needs the two-phase staticization pre-pass. Default: no.
    fn needs_static_pivot(&self) -> bool {
        false
    }

    /// The path a written model's specification names for an in-memory session. Default: none.
    fn in_memory_path(&self) -> Option<String> {
        None
    }

    /// This database's host operations. Default: each refused, naming the dialect.
    fn host_operations(&self) -> Box<dyn HostOperations> {
        Box::new(Refused {
            database: self.dialect_name().to_owned(),
        })
    }

    /// An effect segment's statements as one script. Default: one a line, each ended by one `;` (main's
    /// `AnsiSqlRenderer.terminatedEach`, inlined in `SqlDialect.script`; #153, the setup-SQL build).
    fn script(&self, statements: &[String]) -> String {
        terminated_each(statements)
    }

    /// The statement that aborts a failed script's bracket. Default: none (nothing bracketed).
    fn script_abort(&self) -> Option<String> {
        None
    }

    /// The texts that guard a fused verdict statement sent inside a transaction (Java's `verdictSavepoint`, `main`'s
    /// 2026-11-01, merged 2026-11-10): a savepoint where the database aborts a transaction on a failing statement.
    /// Default: none written (measured for DuckDB and H2; every other database not measured, so none sent).
    fn verdict_savepoint(&self) -> Option<VerdictSavepoint> {
        None
    }

    /// The most characters a fused verdict statement may have on this database (Java's `fusedStatementBudget`,
    /// `main`'s 2026-11-05, merged 2026-11-10). Default: unbounded, Java's `Integer.MAX_VALUE`.
    fn fused_statement_budget(&self) -> i32 {
        i32::MAX
    }

    /// The most members a fused verdict statement may hold on this database, each a branch of its `UNION ALL`
    /// (Java's `fusedMembers`, main's item 3's S4 of 2026-11-22, merged 2026-11-30 at `8d6bc27c5`). Default: unbounded,
    /// Java's `Integer.MAX_VALUE`.
    fn fused_members(&self) -> i32 {
        i32::MAX
    }

    // (failing_statement went 2026-11-10 with main's SqlDialect, which lost it with the walk's failed scripts)

    /// A column as this database's catalog describes it. Default: refused, naming the type and the dialect.
    fn catalog_type(&self, column: &CatalogColumn) -> Result<CatalogType, Refusal> {
        Err(Refusal::capability(format!(
            "reading this database's catalog type '{}' is not implemented for {}",
            column.data_type,
            self.dialect_name()
        )))
    }

    /// The statement whose rows are a table's columns as the catalog reads them. Default: refused
    /// (`UnsupportedOperationException`), naming the dialect.
    fn catalog_columns_query(&self, schema: &str, table: &str) -> Result<String, Refusal> {
        let _ = (schema, table);
        Err(Refusal {
            class: Refusal::UNSUPPORTED_OPERATION,
            message: format!("the platform asks no catalog question of {}", self.dialect_name()),
        })
    }

    /// Whether a store declaring the catalog's name bare reaches it. Default: refused, naming the dialect.
    fn bare_name_reaches(&self, catalog_name: &str) -> Result<bool, Refusal> {
        let _ = catalog_name;
        Err(Refusal::capability(format!(
            "reading this database's catalog names is not implemented for {}",
            self.dialect_name()
        )))
    }

    /// The select list a copy made in this database applies. Default: `*` with no conversion, else refused.
    fn copy_select_list(&self, conversions: &[Conversion]) -> Result<String, Refusal> {
        if conversions.is_empty() {
            return Ok("*".to_owned());
        }
        Err(Refusal::capability(format!(
            "a copy that converts columns in its star select is not implemented for {}",
            self.dialect_name()
        )))
    }
}
