// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The seam the JVM calls a Rust dialect through (docs/rust-port/PHASE1.md §3; `lite-ffi`'s `lite_dialect`): one op of
//! a dialect's `SqlDialect` surface, JSON in and JSON out. `SEAM.md` is its contract -- every op, its args, its
//! answer, its refusals -- and the JVM's side is written against it.
//!
//! A dialect is made fresh for each call from its spec (DuckDB, the H2 family, Postgres, Trino and Databricks carry no
//! state from one render to the next; SQLite's, ClickHouse's, BigQuery's, Snowflake's, MariaDB's, MySQL's and
//! MongoDB's is a statement's own; an engine-text dialect's alias plan is rebuilt by the op that reads it). A MIR is
//! read with
//! `lite_sql`, nested at most [`MAX_DEPTH`] deep; every other record has the JSON form `SEAM.md` gives it: an object of
//! the Java record's components by name, in declaration order, a nested record the same way, a Java enum by its
//! `name()`. Every refusal is a [`Refusal`]: Java's class and message.

use crate::bigquery::BigQuery;
use crate::catalog_model::{CatalogColumn, CatalogType, Conversion};
use crate::clickhouse::ClickHouse;
use crate::databricks::Databricks;
use crate::dialect::{EngineTextDialect, SqlDialect};
use crate::duckdb::DuckDb;
use crate::engine_style::{EngineStyle, Profile};
use crate::h2::H2;
use crate::host_ops;
use crate::mariadb::MariaDb;
use crate::mongodb::MongoDb;
use crate::postgres::Postgres;
use crate::refusal::Refusal;
use crate::renderer::PlanParam;
use crate::snowflake::Snowflake;
use crate::sqlite::Sqlite;
use crate::statement::{AsText, Bind, Binding, RaiseSite, Region, RenderedStatement};
use crate::trino::Trino;
use crate::upstream::{Style, styled};
use lite_json::{Node, Num, Obj, parse, parse_with_depth, to_compact};
use lite_sql::{
    MAX_DEPTH, RaiseKind, SqlQuery, SqlSource, read_ddl, read_dml, read_expr, read_query, read_source, read_type,
    write_expr, write_query, write_source,
};

/// The dialects the seam opens, by the name a spec gives (Java's simple class name).
pub const DIALECTS: &[&str] = &[
    "DuckDb",
    "H2",
    "EngineStyleH2",
    "EngineStyleDB2",
    "EngineStyleComposite",
    "Postgres",
    "SQLite",
    "Trino",
    "Databricks",
    "ClickHouse",
    "BigQuery",
    "Snowflake",
    "MariaDb",
    "MySql",
    "MongoDb",
];

/// The fields a dialect's spec may hold (`SEAM.md` §2): its name, a server version (none), legend-engine's scan order
/// (the edge's DuckDB's), the style it spells in, and an engine-text dialect's configuration.
pub const SPEC_FIELDS: &[&str] = &[
    "dialect",
    "server",
    "engineScanOrder",
    "style",
    "quoteIdentifiers",
    "timeZone",
];

/// Every op the seam answers (`SEAM.md`, "Ops").
pub const OPS: &[&str] = &[
    "facts",
    "query.render",
    "query.renderInline",
    "query.renderStatement",
    "ddl.render",
    "dml.render",
    "dml.renderStatement",
    "csvLoad",
    "deliver",
    "physicalName",
    "storedName",
    "insertColumnName",
    "raw",
    "fromEngineText",
    "wireTypeName",
    "typingWireName",
    "deliversOwn",
    "script",
    "catalogType",
    "catalogColumnsQuery",
    "bareNameReaches",
    "copySelectList",
    "host.openDatabase",
    "host.useDatabase",
    "host.closeDatabase",
    "host.statements",
    "host.transaction",
    "duckdb.tables",
    "duckdb.readsStored",
    "readsStored",
    "tableName",
    "scanOrderFirings",
    "sharedRelationsInPlace",
    "passed",
    "engine.renderAsAliased",
    "engine.selectList",
    "engine.collectionSplice",
    "engine.renderedAlias",
    "engine.inTempTableSelect",
];

/// One op of the dialect `spec` names, over `args`: the answer as compact JSON text, or Java's refusal. Refused in
/// this order: the spec, the op, the args' JSON, then whatever the op itself refuses.
pub fn dispatch(spec: &str, op: &str, args: &str) -> Result<String, Refusal> {
    let dialect = open(spec)?;
    if !OPS.contains(&op) {
        return Err(Refusal::illegal_argument(format!("unknown dialect op '{op}'")));
    }
    // the args object holds the MIR one level down: the MIR itself nests MAX_DEPTH deep, as MirJson reads it
    let args = parse_with_depth(args, MAX_DEPTH + 1).map_err(json)?;
    let Node::Obj(args) = args else {
        return Err(Refusal::illegal_argument(format!(
            "the args of '{op}' are a JSON object"
        )));
    };
    Ok(to_compact(&answer(dialect.as_ref(), op, &args)?))
}

/// The dialect a spec names (`{"dialect": name, "server": null, "style": "upstream" or missing, "engineScanOrder":
/// bool, "quoteIdentifiers": bool, "timeZone": zone or null}`), made fresh; a spec names no server version (`server`
/// null or missing, since main's SqlDialect lost `forServer` on 2026-11-05; merged 2026-11-10). `style` chooses the
/// edge's upstream style (main's `edge.PureText` dialect of the name; the owner's ruling 48), whose DuckDB alone reads
/// `engineScanOrder` (true refused anywhere else). `quoteIdentifiers` and `timeZone` configure an engine-text dialect
/// (Java's constructor arguments) and are refused on any other; `EngineStyleComposite` has only its default
/// configuration. Any other field is refused by name.
pub fn open(spec: &str) -> Result<Box<dyn SqlDialect>, Refusal> {
    let spec = parse(spec).map_err(json)?;
    let Node::Obj(spec) = spec else {
        return Err(Refusal::illegal_argument("a dialect's spec is a JSON object"));
    };
    let name = spec.str("dialect").map_err(json)?;
    // a server version: since main's 2026-11-05 no plan names one (lite's one H2), so a spec may name none
    if spec.str_or_null("server").map_err(json)?.is_some() {
        return Err(Refusal::illegal_argument(
            "a dialect's spec names no server version: no dialect is chosen by one (main's SqlDialect, 2026-11-05)",
        ));
    }
    // every field a spec may hold, any other refused by name (a field the seam does not read is no field)
    if let Some((field, _)) = spec.iter().find(|(k, _)| !SPEC_FIELDS.contains(k)) {
        return Err(Refusal::illegal_argument(format!(
            "a dialect's spec holds no field '{field}': its fields are {}",
            SPEC_FIELDS.join(", ")
        )));
    }
    let engine_scan_order = match spec.get("engineScanOrder") {
        None => false,
        Some(_) => spec.bool("engineScanOrder").map_err(json)?,
    };
    // the style the dialect spells in (the owner's ruling 48): the product's, or the edge's upstream style (main's
    // `edge.PureText` dialects), which alone reads legend-engine's scan order -- its DuckDB's (`scanOrderPasses`)
    let style = match spec.str_or_null("style").map_err(json)? {
        None => Style::Product,
        Some(Style::UPSTREAM) => Style::Upstream { engine_scan_order },
        Some(other) => {
            return Err(Refusal::illegal_argument(format!(
                "unknown style '{other}': a dialect spells in the product's (no style) or the edge's ('{}')",
                Style::UPSTREAM
            )));
        }
    };
    if engine_scan_order && (style == Style::Product || name != "DuckDb") {
        return Err(Refusal::illegal_argument(format!(
            "engineScanOrder (legend.exec.engineScanOrder, legend-engine's scan order) is the edge's DuckDB's, in the \
             upstream style (main's PureText.DuckDb alone reads it), not {name}'s{}",
            if style == Style::Product {
                ""
            } else {
                " in the upstream style"
            }
        )));
    }
    // an engine-text dialect's configuration: Java's `new EngineStyleH2(quoteIdentifiers, timeZone)`
    let quote_identifiers = match spec.get("quoteIdentifiers") {
        None => None,
        Some(_) => Some(spec.bool("quoteIdentifiers").map_err(json)?),
    };
    let time_zone = spec.str_or_null("timeZone").map_err(json)?;
    let configured = spec.get("quoteIdentifiers").is_some() || spec.get("timeZone").is_some();
    let dialect: Box<dyn SqlDialect> = match name {
        "EngineStyleH2" | "EngineStyleDB2" | "EngineStyleComposite" if style != Style::Product => {
            return Err(Refusal::illegal_argument(format!(
                "{name} writes legend-engine's own text: it has no style"
            )));
        }
        "DuckDb" | "H2" | "Postgres" | "SQLite" | "Trino" | "Databricks" | "ClickHouse" | "BigQuery" | "Snowflake"
        | "MariaDb" | "MySql" | "MongoDb"
            if configured =>
        {
            return Err(Refusal::illegal_argument(format!(
                "quoteIdentifiers and timeZone configure an engine-text dialect (EngineStyleH2, EngineStyleDB2), not \
                 {name}"
            )));
        }
        "DuckDb" => Box::new(styled(DuckDb::new(), style)),
        "H2" => Box::new(styled(H2::new(), style)),
        "Postgres" => Box::new(styled(Postgres::new(), style)),
        "SQLite" => Box::new(styled(Sqlite::new(), style)),
        "Trino" => Box::new(styled(Trino::new(), style)),
        "Databricks" => Box::new(styled(Databricks::new(), style)),
        "ClickHouse" => Box::new(styled(ClickHouse::new(), style)),
        "BigQuery" => Box::new(styled(BigQuery::new(), style)),
        "Snowflake" => Box::new(styled(Snowflake::new(), style)),
        "MariaDb" => Box::new(styled(MariaDb::new(), style)),
        "MySql" => Box::new(styled(MariaDb::mysql(), style)),
        "MongoDb" => Box::new(styled(MongoDb::new(), style)),
        "EngineStyleComposite" if quote_identifiers == Some(true) || time_zone.is_some() => {
            return Err(Refusal::illegal_argument(
                "EngineStyleComposite has only its default configuration (Java's one constructor: quoteIdentifiers \
                 false, timeZone null)",
            ));
        }
        "EngineStyleH2" | "EngineStyleDB2" | "EngineStyleComposite" => Box::new(EngineStyle::new(
            Profile::of(name).expect("an engine-style name"),
            quote_identifiers.unwrap_or(false),
            time_zone.map(str::to_owned),
        )),
        other => {
            return Err(Refusal::illegal_argument(format!(
                "unknown dialect '{other}': Rust answers {}",
                DIALECTS.join(", ")
            )));
        }
    };
    Ok(dialect)
}

fn answer(d: &dyn SqlDialect, op: &str, a: &Obj) -> Result<Node, Refusal> {
    // DuckDB's own tables and stored-read rule, which only the JVM's DuckDb asks for
    if op.starts_with("duckdb.") && d.dialect_name() != "DuckDb" {
        return Err(Refusal::illegal_argument(format!(
            "'{op}' is DuckDb's op, not {}'s",
            d.dialect_name()
        )));
    }
    // Java's EngineTextDialect methods, which only the engine-text dialects have
    if op.starts_with("engine.") {
        let Some(e) = d.engine_text() else {
            return Err(Refusal::illegal_argument(format!(
                "'{op}' is an engine-text dialect's op (EngineStyleH2, EngineStyleDB2, EngineStyleComposite), not \
                 {}'s",
                d.dialect_name()
            )));
        };
        return engine_answer(e, op, a);
    }
    Ok(match op {
        "facts" => facts(d),
        "duckdb.tables" => duckdb_tables(),
        // the process's StableScanOrder firings, every dialect's (Java's `StableScanOrder.firings()` adds them)
        "scanOrderFirings" => number(crate::scan_order::firings() as i64),
        // every dialect's: each relation the query reads more than once written back where each read stands (Java's
        // `SharedRelationsInPlace.all().rewriteRoot(q)`, main's 4c3a2cfbe), which the database judge's side asks
        // (BodyDriver.planValue): the rewritten query's MirJson
        // main's AnsiSqlRenderer.passed (PassedTrees, the cast-and-case census's reader): the dialect's tree after its
        // render passes, as MirJson writes it
        "passed" => write_query(&d.passed(query(a)?)?),
        "sharedRelationsInPlace" => {
            use crate::rewriter::SqlRewriter;
            write_query(&crate::shared_relations::SharedRelationsInPlace::all().rewrite_root(query(a)?)?)
        }
        // DuckDB's `readsStored(ColumnType)` (a function of the type alone), which the JVM's DuckDb still offers
        "duckdb.readsStored" => {
            let t = lite_sql::read_column_type(a.obj("type").map_err(json)?).map_err(json)?;
            Node::Bool(<DuckDb as crate::renderer::AnsiSqlRenderer>::reads_stored(&t))
        }
        // any dialect's `readsStored(ColumnType)` (its override, or the base's rule), which core's same-package tests
        // ask a dialect directly (`new StoredReads(new Postgres()::readsStored)`)
        "readsStored" => {
            let t = lite_sql::read_column_type(a.obj("type").map_err(json)?).map_err(json)?;
            Node::Bool(d.reads_stored(&t))
        }
        // any dialect's `tableName(name, quoting)`, which core's same-package tests ask a dialect directly
        "tableName" => {
            let q = a.obj("quoting").map_err(json)?;
            let quoting = lite_sql::NameQuoting {
                schema: boolean(q, "schema")?,
                table: boolean(q, "table")?,
            };
            text(d.table_name_spelled(string(a, "name")?, quoting))
        }
        "query.render" => text(d.render(query(a)?)?),
        "query.renderInline" => text(d.render_inline(query(a)?)?),
        "query.renderStatement" => statement_json(&d.render_statement(query(a)?)?),
        "ddl.render" => text(d.render_ddl(&read_ddl(a.obj("ddl").map_err(json)?).map_err(json)?)?),
        "dml.render" => text(d.render_dml(&read_dml(a.obj("dml").map_err(json)?).map_err(json)?)?),
        "dml.renderStatement" => {
            statement_json(&d.render_dml_statement(&read_dml(a.obj("dml").map_err(json)?).map_err(json)?)?)
        }
        // main's csvLoad (2026-11-09): the statement and whether the database reads the file itself
        "csvLoad" => {
            let load = read_dml(a.obj("load").map_err(json)?).map_err(json)?;
            if !matches!(load, lite_sql::SqlDml::LoadCsv { .. }) {
                return Err(Refusal::illegal_argument("csvLoad's load is a loadCsv statement"));
            }
            let l = d.csv_load(&load)?;
            object(vec![
                ("statements", texts(l.statements)),
                ("after", texts(l.after)),
                ("sites", sites_json(&l.sites)),
            ])
        }
        "deliver" => {
            let p = a.obj("payload").map_err(json)?;
            let source = p.obj("source").map_err(json)?;
            let SqlSource::SourceUrl(source) = read_source(source).map_err(json)? else {
                return Err(Refusal::illegal_argument(format!(
                    "deliver's payload source is a sourceUrl, not {}",
                    source.str("_type").map_err(json)?
                )));
            };
            let payload = crate::dialect::DataPayload::new(
                source,
                strings(p, "elements")?,
                p.i64("boundBefore").map_err(json)?,
                p.bool("runValues").map_err(json)?,
            )?;
            write_source(&d.deliver(&payload)?)
        }
        "physicalName" => text(d.physical_name(string(a, "name")?)),
        "storedName" => text(d.stored_name(string(a, "name")?, boolean(a, "declaredQuoted")?)),
        "insertColumnName" => text(d.insert_column_name(string(a, "name")?, boolean(a, "declaredQuoted")?)),
        "raw" => text(d.raw(string(a, "statement")?, string_or_null(a, "writtenFor")?)?),
        "fromEngineText" => text(d.from_engine_text(string(a, "statement")?)?),
        "wireTypeName" => text(d.wire_type_name(string_or_null(a, "driverTypeName")?)),
        "typingWireName" => d
            .typing_wire_name(string_or_null(a, "driverTypeName")?)
            .map_or(Node::Null, Node::Str),
        "deliversOwn" => {
            let label = read_type(a.obj("label").map_err(json)?).map_err(json)?;
            Node::Bool(d.delivers_own(&label, string(a, "wire")?))
        }
        "script" => text(d.script(&strings(a, "statements")?)),
        "catalogType" => catalog_type_json(&d.catalog_type(&read_catalog_column(a.obj("column").map_err(json)?)?)?),
        "catalogColumnsQuery" => text(d.catalog_columns_query(string(a, "schema")?, string(a, "table")?)?),
        "bareNameReaches" => Node::Bool(d.bare_name_reaches(string(a, "catalogName")?)?),
        "copySelectList" => {
            let conversions = a
                .arr("conversions")
                .map_err(json)?
                .iter()
                .map(|n| read_conversion(n.as_obj().map_err(json)?))
                .collect::<Result<Vec<_>, Refusal>>()?;
            text(d.copy_select_list(&conversions)?)
        }
        "host.openDatabase" => texts(d.host_operations().open_database(string(a, "name")?)?),
        "host.useDatabase" => texts(d.host_operations().use_database(string(a, "name")?)?),
        "host.closeDatabase" => texts(d.host_operations().close_database(string(a, "name")?)?),
        "host.statements" => {
            let Some(operation) = a.get("operation") else {
                return Err(Refusal::illegal_argument("missing field 'operation'"));
            };
            texts(d.host_operations().statements(&host_ops::read_operation(operation)?)?)
        }
        // main's transaction statements (merged 2026-11-23 at 4dfbb5b76): null where no host runs a plan here
        "host.transaction" => d.host_operations().transaction()?.map_or(Node::Null, |t| {
            object(vec![
                ("begin", texts(t.begin)),
                ("commit", texts(t.commit)),
                ("rollback", texts(t.rollback)),
            ])
        }),
        other => return Err(Refusal::illegal_argument(format!("unknown dialect op '{other}'"))),
    })
}

/// An engine-text dialect's own op (Java's `EngineTextDialect`).
fn engine_answer(e: &dyn EngineTextDialect, op: &str, a: &Obj) -> Result<Node, Refusal> {
    Ok(match op {
        "engine.renderAsAliased" => text(e.render_as_aliased(query(a)?)?),
        // null when the query is no select
        "engine.selectList" => e.select_list(query(a)?)?.map_or(Node::Null, Node::Str),
        "engine.collectionSplice" => {
            let param_json = a.obj("param").map_err(json)?;
            let param = read_expr(param_json).map_err(json)?;
            let Some(p) = PlanParam::of(&param) else {
                return Err(Refusal::illegal_argument(format!(
                    "engine.collectionSplice's param is a planParam, not {}",
                    param_json.str("_type").unwrap_or("?")
                )));
            };
            text(e.collection_splice(&p)?)
        }
        // the alias as the plan text writes it after `render(rendered)`, the query Java's dialect object last planned
        // (none: a dialect that planned none, which answers the alias itself)
        "engine.renderedAlias" => {
            let alias = string(a, "alias")?;
            if let Some(rendered) = a.obj_or_null("rendered").map_err(json)? {
                e.plan_aliases(read_query(rendered).map_err(json)?)?;
            }
            text(e.rendered_alias(alias))
        }
        "engine.inTempTableSelect" => text(e.in_temp_table_select(string(a, "table")?)),
        other => return Err(Refusal::illegal_argument(format!("unknown dialect op '{other}'"))),
    })
}

/// The dialect's facts, read once by the JVM: its `SqlDialect` answers that take no argument.
fn facts(d: &dyn SqlDialect) -> Node {
    let keys_snapshot = match d.keys_snapshot() {
        Ok(k) => Node::Str(k.as_str().to_owned()),
        Err(r) => refused_json(&r),
    };
    let result_column_limit = match d.result_column_limit() {
        Ok(limit) => limit.map_or(Node::Null, |n| number(i64::from(n))),
        Err(r) => refused_json(&r),
    };
    object(vec![
        ("relational", Node::Bool(d.relational())),
        ("inProcess", Node::Bool(d.in_process())),
        (
            "dropsStagedTablesWithTheirTransaction",
            Node::Bool(d.drops_staged_tables_with_their_transaction()),
        ),
        ("needsStaticPivot", Node::Bool(d.needs_static_pivot())),
        ("inMemoryPath", d.in_memory_path().map_or(Node::Null, Node::Str)),
        ("scriptAbort", d.script_abort().map_or(Node::Null, Node::Str)),
        ("sessionSetup", texts(d.session_setup())),
        ("keysSnapshot", keys_snapshot),
        ("resultColumnLimit", result_column_limit),
        // main's two verdict facts (merged 2026-11-10): the fused statement's savepoint (null: none written) and budget
        (
            "verdictSavepoint",
            d.verdict_savepoint().map_or(Node::Null, |s| {
                object(vec![
                    ("set", Node::Str(s.set)),
                    ("rollbackTo", Node::Str(s.rollback_to)),
                    ("release", Node::Str(s.release)),
                ])
            }),
        ),
        ("fusedStatementBudget", number(i64::from(d.fused_statement_budget()))),
        // main's SqlDialect facts of 2026-11-10 to 2026-11-12 (merged 2026-11-23 at 4dfbb5b76)
        ("timestampColumnDigits", number(i64::from(d.timestamp_column_digits()))),
        (
            "raiseReadBack",
            d.raise_read_back().map_or(Node::Null, |r| {
                object(vec![("read", Node::Str(r.read)), ("reset", Node::Str(r.reset))])
            }),
        ),
        (
            "databaseSettings",
            d.database_settings().map_or(Node::Null, |s| {
                object(vec![
                    (
                        "required",
                        Node::Arr(
                            s.required
                                .into_iter()
                                .map(|(name, value)| {
                                    object(vec![("name", Node::Str(name)), ("value", Node::Str(value))])
                                })
                                .collect(),
                        ),
                    ),
                    ("readBack", Node::Str(s.read_back)),
                ])
            }),
        ),
        (
            "writesEachReadOfAWithAgain",
            Node::Bool(d.writes_each_read_of_a_with_again()),
        ),
        ("stagesSharedRelations", Node::Bool(d.stages_shared_relations())),
        // main's SqlDialect facts of 2026-11-17 to 2026-11-22 (merged 2026-11-30 at 8d6bc27c5)
        ("testSessionSetup", texts(d.test_session_setup())),
        ("floatLiteralKind", Node::Str(d.float_literal_kind().to_owned())),
        ("fusedMembers", number(i64::from(d.fused_members()))),
    ])
}

/// DuckDB's own tables, which the JVM's `com.legend.sql.dialect.DuckDb` still offers by name: its `LEXICON` (the quote
/// character and the reserved words, sorted), `CATALOG_TYPES` (each canonical type and how a Database declares it, in
/// its order) and `CATALOG_REFUSED` (each refused type and its reason).
fn duckdb_tables() -> Node {
    let lexicon = crate::duckdb::lexicon();
    let mut words: Vec<&str> = lexicon.reserved_words().collect();
    words.sort_unstable();
    object(vec![
        (
            "lexicon",
            object(vec![
                ("quoteChar", Node::Str(lexicon.quote_char().to_string())),
                (
                    "reservedWords",
                    Node::Arr(words.into_iter().map(|w| Node::Str(w.to_owned())).collect()),
                ),
            ]),
        ),
        (
            "catalogTypes",
            object(
                crate::duckdb::catalog_types()
                    .iter()
                    .map(|(name, t)| (*name, catalog_type_json(t)))
                    .collect(),
            ),
        ),
        (
            "catalogRefused",
            object(
                crate::duckdb::CATALOG_REFUSED
                    .iter()
                    .map(|(name, why)| (*name, Node::Str((*why).to_owned())))
                    .collect(),
            ),
        ),
    ])
}

/// A fact's refusal: `{"refused": {"kind": <the seam's kind>, "message": <the seam's message>}}`.
pub fn refused_json(r: &Refusal) -> Node {
    object(vec![(
        "refused",
        object(vec![
            ("kind", Node::Str(r.kind().to_owned())),
            ("message", Node::Str(r.seam_message())),
        ]),
    )])
}

fn query(a: &Obj) -> Result<SqlQuery, Refusal> {
    read_query(a.obj("query").map_err(json)?).map_err(json)
}

// ---- the records' JSON forms

/// A rendered statement: `{"sql", "binds": [Bind], "regions": [Region], "sites": [RaiseSite]}`.
pub fn statement_json(s: &RenderedStatement) -> Node {
    object(vec![
        ("sql", Node::Str(s.sql.clone())),
        ("binds", Node::Arr(s.binds.iter().map(bind_json).collect())),
        ("regions", Node::Arr(s.regions.iter().map(region_json).collect())),
        ("sites", sites_json(&s.sites)),
    ])
}

/// A statement's raise sites (main's raises as sites, merged 2026-11-30): each `{"n", "kind", "operands": [MIR expr]}`,
/// its kind by its `name()`, its operands in MirJson's form.
pub fn sites_json(sites: &[RaiseSite]) -> Node {
    Node::Arr(
        sites
            .iter()
            .map(|r| {
                object(vec![
                    ("n", number(i64::from(r.n))),
                    ("kind", Node::Str(r.kind.as_str().to_owned())),
                    ("operands", Node::Arr(r.operands.iter().map(write_expr).collect())),
                ])
            })
            .collect(),
    )
}

/// The raise sites read back from [`sites_json`]'s form, strictly (exactly a site's components), through
/// `RaiseSite`'s constructor and its checks.
pub fn read_sites(sites: &[Node]) -> Result<Vec<RaiseSite>, Refusal> {
    sites
        .iter()
        .map(|n| {
            let o = n.as_obj().map_err(json)?;
            for (key, _) in o.iter() {
                if !["n", "kind", "operands"].contains(&key) {
                    return Err(Refusal::illegal_argument(format!(
                        "a raise site has no component '{key}'"
                    )));
                }
            }
            let kind = string(o, "kind")?;
            let kind = RaiseKind::from_name(kind)
                .ok_or_else(|| Refusal::illegal_argument(format!("no raise kind '{kind}'")))?;
            let n = o.i64("n").map_err(json)?;
            let n = i32::try_from(n).map_err(|_| Refusal::illegal_argument(format!("a raise site numbered {n}")))?;
            let operands = o
                .arr("operands")
                .map_err(json)?
                .iter()
                .map(|e| read_expr(e.as_obj().map_err(json)?).map_err(json))
                .collect::<Result<Vec<_>, Refusal>>()?;
            RaiseSite::new(n, kind, operands)
        })
        .collect()
}

fn bind_json(b: &Bind) -> Node {
    object(vec![
        ("parameter", Node::Str(b.parameter.clone())),
        ("binding", binding_json(&b.binding)),
    ])
}

/// A binding, tagged by its record: `one`, `array`, `key`, `source` or `payload` (main's bindings at `4dfbb5b76`: the
/// type hole gone with P4, a date bound as its text, a list's fraction, a live source's location, a payload's JSON).
pub fn binding_json(b: &Binding) -> Node {
    match b {
        Binding::One { null_type, as_text } => object(vec![
            ("_type", Node::Str("one".to_owned())),
            ("nullType", Node::Str(null_type.clone())),
            (
                "asText",
                as_text.map_or(Node::Null, |t| {
                    object(vec![(
                        "fraction",
                        t.fraction.map_or(Node::Null, |f| number(i64::from(f))),
                    )])
                }),
            ),
        ]),
        Binding::Array {
            element_sql_type,
            fraction,
        } => object(vec![
            ("_type", Node::Str("array".to_owned())),
            ("elementSqlType", Node::Str(element_sql_type.clone())),
            ("fraction", fraction.map_or(Node::Null, |f| number(i64::from(f)))),
        ]),
        Binding::Key { cell } => object(vec![
            ("_type", Node::Str("key".to_owned())),
            ("cell", number(i64::from(*cell))),
        ]),
        Binding::Source { location } => object(vec![
            ("_type", Node::Str("source".to_owned())),
            ("location", Node::Str(location.clone())),
        ]),
        Binding::Payload { json } => object(vec![
            ("_type", Node::Str("payload".to_owned())),
            ("json", Node::Str(json.clone())),
        ]),
    }
}

fn region_json(r: &Region) -> Node {
    object(vec![
        ("start", number(r.start as i64)),
        ("end", number(r.end as i64)),
        ("lead", Node::Str(r.lead.clone())),
        ("separator", Node::Str(r.separator.clone())),
        ("empty", r.empty.clone().map_or(Node::Null, Node::Str)),
        ("firstBind", number(r.first_bind as i64)),
        ("bindCount", number(r.bind_count as i64)),
        (
            "counters",
            Node::Arr(r.counters.iter().map(|&c| number(c as i64)).collect()),
        ),
    ])
}

/// A catalog type: `{"read", "declared", "conversion", "reason"}`, each absent part null.
pub fn catalog_type_json(t: &CatalogType) -> Node {
    let text_or_null = |s: &Option<String>| s.clone().map_or(Node::Null, Node::Str);
    object(vec![
        ("read", Node::Str(t.read.as_str().to_owned())),
        ("declared", text_or_null(&t.declared)),
        ("conversion", text_or_null(&t.conversion)),
        ("reason", text_or_null(&t.reason)),
    ])
}

/// A catalog column: `{"name", "dataType", "logicalType", "precision", "scale", "notNull"}`, the nullable ones null
/// or missing.
pub fn read_catalog_column(o: &Obj) -> Result<CatalogColumn, Refusal> {
    Ok(CatalogColumn {
        name: o.str("name").map_err(json)?.to_owned(),
        data_type: o.str("dataType").map_err(json)?.to_owned(),
        logical_type: o.str_or_null("logicalType").map_err(json)?.map(str::to_owned),
        precision: int_or_null(o, "precision")?,
        scale: int_or_null(o, "scale")?,
        not_null: o.bool("notNull").map_err(json)?,
    })
}

/// A conversion: `{"column", "sql"}`.
pub fn read_conversion(o: &Obj) -> Result<Conversion, Refusal> {
    Ok(Conversion {
        column: o.str("column").map_err(json)?.to_owned(),
        sql: o.str("sql").map_err(json)?.to_owned(),
    })
}

/// A rendered statement read back from [`statement_json`]'s form, through the records' constructors and their checks
/// (the JVM's reading of an answer; the tests'.)
pub fn read_statement(o: &Obj) -> Result<RenderedStatement, Refusal> {
    let binds = o
        .arr("binds")
        .map_err(json)?
        .iter()
        .map(|n| {
            let b = n.as_obj().map_err(json)?;
            Ok(Bind {
                parameter: b.str("parameter").map_err(json)?.to_owned(),
                binding: read_binding(b.obj("binding").map_err(json)?)?,
            })
        })
        .collect::<Result<Vec<_>, Refusal>>()?;
    let regions = o
        .arr("regions")
        .map_err(json)?
        .iter()
        .map(|n| {
            let r = n.as_obj().map_err(json)?;
            Region::new(
                index(r, "start")?,
                index(r, "end")?,
                r.str("lead").map_err(json)?.to_owned(),
                r.str("separator").map_err(json)?.to_owned(),
                r.str_or_null("empty").map_err(json)?.map(str::to_owned),
                index(r, "firstBind")?,
                index(r, "bindCount")?,
                r.arr("counters")
                    .map_err(json)?
                    .iter()
                    .map(index_of)
                    .collect::<Result<_, _>>()?,
            )
        })
        .collect::<Result<Vec<_>, Refusal>>()?;
    let sites = read_sites(o.arr("sites").map_err(json)?)?;
    RenderedStatement::new(o.str("sql").map_err(json)?.to_owned(), binds, regions)?.raising(sites)
}

fn read_binding(o: &Obj) -> Result<Binding, Refusal> {
    let tag = o.str("_type").map_err(json)?;
    let fields: &[&str] = match tag {
        "one" => &["_type", "nullType", "asText"],
        "array" => &["_type", "elementSqlType", "fraction"],
        "key" => &["_type", "cell"],
        "source" => &["_type", "location"],
        "payload" => &["_type", "json"],
        other => return Err(Refusal::illegal_argument(format!("unknown binding tag '{other}'"))),
    };
    // strict: exactly the record's components (no `hole`, which the seam wrote until main's P4)
    for (key, _) in o.iter() {
        if !fields.contains(&key) {
            return Err(Refusal::illegal_argument(format!(
                "a '{tag}' binding has no field '{key}'"
            )));
        }
    }
    match tag {
        "one" => {
            let as_text = match o.obj_or_null("asText").map_err(json)? {
                None => None,
                Some(t) => Some(AsText::new(int_or_null(t, "fraction")?)?),
            };
            Ok(Binding::One {
                null_type: o.str("nullType").map_err(json)?.to_owned(),
                as_text,
            })
        }
        "array" => Ok(Binding::Array {
            element_sql_type: o.str("elementSqlType").map_err(json)?.to_owned(),
            fraction: int_or_null(o, "fraction")?,
        }),
        "key" => {
            let cell = o.i64("cell").map_err(json)?;
            Binding::key(i32::try_from(cell).map_err(|_| Refusal::illegal_argument(format!("a key's cell {cell}")))?)
        }
        "source" => Ok(Binding::Source {
            location: o.str("location").map_err(json)?.to_owned(),
        }),
        _ => Ok(Binding::Payload {
            json: o.str("json").map_err(json)?.to_owned(),
        }),
    }
}

// ---- reading and writing JSON

/// A JSON or MirJson reading failure: Java's `IllegalArgumentException`, its message the reader's.
fn json(e: lite_json::Error) -> Refusal {
    Refusal::illegal_argument(e.0)
}

fn object(fields: Vec<(&str, Node)>) -> Node {
    let mut o = Obj::new();
    for (k, v) in fields {
        o.insert(k, v);
    }
    Node::Obj(o)
}

fn number(n: i64) -> Node {
    Node::Num(Num::from_i64(n))
}

fn text(s: String) -> Node {
    Node::Str(s)
}

fn texts(items: Vec<String>) -> Node {
    Node::Arr(items.into_iter().map(Node::Str).collect())
}

fn string<'a>(a: &'a Obj, key: &str) -> Result<&'a str, Refusal> {
    a.str(key).map_err(json)
}

fn string_or_null<'a>(a: &'a Obj, key: &str) -> Result<Option<&'a str>, Refusal> {
    a.str_or_null(key).map_err(json)
}

fn boolean(a: &Obj, key: &str) -> Result<bool, Refusal> {
    a.bool(key).map_err(json)
}

fn strings(a: &Obj, key: &str) -> Result<Vec<String>, Refusal> {
    a.arr(key)
        .map_err(json)?
        .iter()
        .map(|n| match n {
            Node::Str(s) => Ok(s.clone()),
            _ => Err(Refusal::illegal_argument(format!(
                "field '{key}' is an array of strings"
            ))),
        })
        .collect()
}

/// An `Integer` component: an int, or null when missing or null.
fn int_or_null(o: &Obj, key: &str) -> Result<Option<i32>, Refusal> {
    if o.get_or_null(key).is_none() {
        return Ok(None);
    }
    let v = o.i64(key).map_err(json)?;
    i32::try_from(v)
        .map(Some)
        .map_err(|_| Refusal::illegal_argument(format!("field '{key}' is not an int: {v}")))
}

/// A position or count: a non-negative int.
fn index(o: &Obj, key: &str) -> Result<usize, Refusal> {
    let v = o.i64(key).map_err(json)?;
    usize::try_from(v).map_err(|_| Refusal::illegal_argument(format!("field '{key}' is not a position: {v}")))
}

fn index_of(n: &Node) -> Result<usize, Refusal> {
    match n {
        Node::Num(num) => num
            .as_i64()
            .and_then(|v| usize::try_from(v).ok())
            .ok_or_else(|| Refusal::illegal_argument(format!("not a position: {}", num.token()))),
        _ => Err(Refusal::illegal_argument("a position is a number")),
    }
}

#[cfg(test)]
mod bigquery_tests;
#[cfg(test)]
mod clickhouse_tests;
#[cfg(test)]
mod databricks_tests;
#[cfg(test)]
mod engine_tests;
#[cfg(test)]
mod h2_tests;
#[cfg(test)]
mod mariadb_tests;
#[cfg(test)]
mod mongodb_tests;
#[cfg(test)]
mod postgres_tests;
#[cfg(test)]
mod snowflake_tests;
#[cfg(test)]
mod sqlite_tests;
#[cfg(test)]
mod tests;
#[cfg(test)]
mod trino_tests;
