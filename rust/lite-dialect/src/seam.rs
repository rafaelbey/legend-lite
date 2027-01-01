// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The seam the JVM calls a Rust dialect through (docs/rust-port/PHASE1.md §3; `lite-ffi`'s `lite_dialect`): one op of
//! a dialect's `SqlDialect` surface, JSON in and JSON out. `SEAM.md` is its contract -- every op, its args, its
//! answer, its refusals -- and the JVM's side is written against it.
//!
//! A dialect is made fresh for each call from its spec (DuckDB, the H2 family, Postgres, Trino and Databricks carry no
//! state from one render to the next; SQLite's, ClickHouse's, BigQuery's, Snowflake's, MariaDB's, MySQL's and
//! MongoDB's is a statement's own). A MIR is read with `lite_sql`, nested at most [`MAX_DEPTH`] deep outside its types ([`dispatch`]); every other record has the JSON form `SEAM.md` gives it: an object of
//! the Java record's components by name, in declaration order, a nested record the same way, a Java enum by its
//! `name()`. Every refusal is a [`Refusal`]: Java's class and message.

use crate::bigquery::BigQuery;
use crate::catalog_model::{CatalogColumn, CatalogType, Conversion};
use crate::clickhouse::ClickHouse;
use crate::databricks::Databricks;
use crate::dialect::SqlDialect;
use crate::duckdb::DuckDb;
use crate::h2::H2;
use crate::host_ops;
use crate::mariadb::MariaDb;
use crate::mongodb::MongoDb;
use crate::postgres::Postgres;
use crate::refusal::Refusal;
use crate::snowflake::Snowflake;
use crate::sqlite::Sqlite;
use crate::statement::{AsText, Bind, Binding, RaiseSite, Region, RenderedStatement};
use crate::trino::Trino;
use lite_json::{Node, Num, Obj, parse, parse_with_depth, to_compact};
use lite_sql::{
    MAX_DEPTH, MAX_JSON_DEPTH, RaiseKind, SqlQuery, SqlSource, read_ddl, read_dml, read_expr, read_query, read_source, read_type,
    write_expr, write_query, write_source,
};

/// The dialects the seam opens, by the name a spec gives (Java's simple class name).
pub const DIALECTS: &[&str] = &[
    "DuckDb",
    "H2",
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

/// The fields a dialect's spec may hold (`SEAM.md` §2): its name, a server version (none) and H2's settings, its
/// connection's data (since the merge of main at `2a35b99442`, the owner's ruling 54). (`engineScanOrder`,
/// legend-engine's scan order the edge's DuckDB read: gone with main's B9, `b014747715`, S446, merged 2026-12-02; the
/// owner's ruling 52. `style`, the edge's upstream style and the tests' harness's: gone 2026-12-08 with main's
/// `edge.PureText` dialects and `compat.HarnessText`, the owner's ruling 54 -- a spec naming one is refused by name.)
pub const SPEC_FIELDS: &[&str] = &["dialect", "server", "settings"];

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
    "sharedRelationsInPlace",
    "passed",
    "inlineRows",
    "quotedIdentifier",
    "operandsInAQuery",
    "ddlSpelling.engineText",
    "ddlSpelling.unspelled",
    "h2.settings",
    "h2.freedByTheEngine",
    "duckdb.joinCondition",
    "catalogModel.database",
    "catalogModel.several",
    "catalogModel.copyConversions",
    "catalogModel.ident",
    "catalogModel.sqlIdent",
    // main's at e1ec68ff6f (stage R, T4): named last, so that no op before it moves (the mutation test numbers its
    // cases by an op's place)
    "query.renderAlone",
    // what main's un-shadowed `SnowflakeLoneStatements` asks of the classes the shadows stand for
    "inASessionsZone",
    "snowflake.columnName",
    "snowflake.plainDate",
    "snowflake.plainDateTime",
];

/// One op of the dialect `spec` names, over `args`: the answer as compact JSON text, or Java's refusal. Refused in
/// this order: the spec, the op, the args' JSON, then whatever the op itself refuses.
///
/// **Depth** (stage S step S3; [`crate::stack`]). Args nested at most [`crate::stack::levels_here`] levels are
/// answered on the calling thread. Deeper ones are answered on a thread of their own whose stack holds the seam's
/// limits, the same answer whatever the calling thread's stack: a MIR of at most [`MAX_DEPTH`] levels of JSON outside
/// its types' own nesting and [`MAX_JSON_DEPTH`] in all (the args object holds it one level down) is read; a deeper
/// one is refused as `java.lang.StackOverflowError` (the seam's kind `STACK_OVERFLOW`), the class main's Java ends
/// such a tree with -- at or above the depth main's own stack ends at, on every shape measured (the constants'
/// notes).
pub fn dispatch(spec: &str, op: &str, args: &str) -> Result<String, Refusal> {
    let dialect = open(spec)?;
    if !OPS.contains(&op) {
        return Err(Refusal::illegal_argument(format!("unknown dialect op '{op}'")));
    }
    // the args object holds the MIR one level down
    let here = crate::stack::levels_here();
    let plain = crate::stack::levels_undeclared().min(here);
    match parse_with_depth(args, plain + 1) {
        // a type the args' table holds nests as deep as its text would written in place, whatever the text's own
        // depth: one deeper than this thread's levels is the deep thread's (a level of a type costs the stack a
        // fifteenth of a level outside one, so as many type levels as levels fit beside them: `stack`)
        Ok(parsed) if lite_sql::table_depth(&parsed) > here => deep(spec, op, args),
        Ok(args) => answered(dialect.as_ref(), op, args),
        // nested past what an ordinary thread holds, and this thread (declared: the C boundary's worker) holds it:
        // answered here, its calls' lists shared as the deep thread's are ([`DEEP_ARGS`]). MEASURED (stage S step
        // S4, natively on a declared 256 MB thread, a nest of ERROR or PURE_SPLIT_PART through an argument): by
        // value the copies a level are the square of the nest -- 26, 92, 351, 1,381 MiB at 250, 500, 1,000, 2,000
        // levels, 1,437 MiB at 2,040 (the last the thread holds), and 22 MiB at 2,045 on the deep thread.
        Err(e) if nested_past(&e) && here > plain => match parse_with_depth(args, here + 1) {
            Ok(parsed) if lite_sql::table_depth(&parsed) > here => deep(spec, op, args),
            Ok(args) => {
                let _shared = DeepArgs::here();
                answered(dialect.as_ref(), op, args)
            }
            Err(e) if nested_past(&e) => deep(spec, op, args),
            Err(e) => Err(json(e)),
        },
        Err(e) if nested_past(&e) => deep(spec, op, args),
        Err(e) => Err(json(e)),
    }
}

/// [`DEEP_ARGS`] set on the calling thread for one call, and put back as it was when the call ends, on every path.
struct DeepArgs(bool);

impl DeepArgs {
    fn here() -> DeepArgs {
        #[cfg(test)]
        DEEP_HERE.set(DEEP_HERE.get() + 1);
        DeepArgs(DEEP_ARGS.replace(true))
    }
}

#[cfg(test)]
thread_local! {
    /// The calls this thread answered itself with their lists shared ([`DeepArgs`]), for the unit test.
    pub(crate) static DEEP_HERE: std::cell::Cell<usize> = const { std::cell::Cell::new(0) };
}

/// Whether this thread reads calls' lists shared right now, for the unit test.
#[cfg(test)]
pub(crate) fn deep_args_now() -> bool {
    DEEP_ARGS.get()
}

impl Drop for DeepArgs {
    fn drop(&mut self) {
        DEEP_ARGS.set(self.0);
    }
}

/// The op's answer over its parsed args.
fn answered(dialect: &dyn SqlDialect, op: &str, args: Node) -> Result<String, Refusal> {
    let Node::Obj(args) = args else {
        return Err(Refusal::illegal_argument(format!(
            "the args of '{op}' are a JSON object"
        )));
    };
    // the seam's type table (`lite_sql::TypeTable`): args that hold one are read through it, and answered with one
    let types = match args.get(lite_sql::TYPES_KEY) {
        None => None,
        Some(table) => Some(lite_sql::TypeTable::open(table.as_arr().map_err(json)?).map_err(json)?),
    };
    // a type's text cut at the most a Java String holds (`java::sql_type_text`: a refusal's message that names a type
    // shared twice a level) ends the call as main's Java ends there, whatever the op made of the cut text
    crate::java::text_past_taken();
    let answer = answer(dialect, op, &args);
    if let Some(wide) = crate::java::text_past_taken() {
        return Err(crate::writer::text_past_the_cap(crate::writer::JAVA_TEXT_MAX_LATIN1, wide));
    }
    let answer = answer?;
    Ok(match types {
        None => to_compact(&answer),
        Some(types) => to_compact(&object(vec![(lite_sql::TYPES_KEY, types.written()), ("answer", answer)])),
    })
}

/// Whether a parse ended at its depth limit (`lite_json`'s words, Java's `Json`'s).
fn nested_past(e: &lite_json::Error) -> bool {
    e.0.starts_with("Nesting depth exceeds limit of ")
}

/// [`dispatch`] for args nested past what the calling thread holds: on a thread of the deep stack, the dialect
/// opened there, the args parsed to the seam's limits, and the tree, the answer and their drops all on that thread.
fn deep(spec: &str, op: &str, args: &str) -> Result<String, Refusal> {
    let on_its_thread = crate::stack::on_deep_stack(|| {
        DEEP_ARGS.set(true);
        let dialect = open(spec)?;
        let args = match parse_with_depth(args, MAX_JSON_DEPTH + 1) {
            Ok(args) => args,
            Err(e) if nested_past(&e) => return Err(too_deep(MAX_JSON_DEPTH, "in all")),
            Err(e) => return Err(json(e)),
        };
        // a table's types count as written in place: the same limit, the same words
        if lite_sql::nests_in_all_past(&args, MAX_JSON_DEPTH + 1) {
            return Err(too_deep(MAX_JSON_DEPTH, "in all"));
        }
        if lite_sql::nests_past(&args, MAX_DEPTH + 1) {
            return Err(too_deep(MAX_DEPTH, "outside its types"));
        }
        answered(dialect.as_ref(), op, args)
    });
    match on_its_thread {
        Ok(answer) => answer,
        // the host reserves no stack of that size: the call has no stack to run on
        Err(why) => Err(Refusal {
            class: Refusal::STACK_OVERFLOW,
            message: why,
        }),
    }
}

/// The refusal of a MIR nested past a limit: main's class (the JVM's own `StackOverflowError` has no message; this
/// one says which limit, and the JVM's shim throws the class with these words).
fn too_deep(limit: usize, counted: &str) -> Refusal {
    Refusal {
        class: Refusal::STACK_OVERFLOW,
        message: format!("a MIR nests more than {limit} levels of JSON {counted}"),
    }
}

/// The dialect a spec names (`{"dialect": name, "server": null, "settings": [[name, value], ...] or missing}`), made
/// fresh; a spec names no server version (`server` null or missing, since main's SqlDialect lost `forServer` on
/// 2026-11-05; merged 2026-11-10). `settings` are H2's alone, main's `new H2(List<Setting>)` (the merge of main at
/// `2a35b99442`: legend-engine's door's H2 is made with legend-engine's; missing, the product's). Any other field is
/// refused by name (the engine-text dialects' `quoteIdentifiers` and `timeZone` among them: the dialects went
/// 2026-11-30, as main's A2 deleted the Java printers; `engineScanOrder` since 2026-12-02, with main's B9; `style` since
/// 2026-12-08, the owner's ruling 54: main deleted the edge's and the tests' harness's dialects, so the product's is
/// every dialect's one style).
pub fn open(spec: &str) -> Result<Box<dyn SqlDialect>, Refusal> {
    // a spec's text this thread opened last, where it named a dialect and no settings: the same text names the same
    // dialect, read again without being parsed again (a render opens its dialect from the same spec every call)
    let known = LAST_PLAIN_SPEC.with(|last| {
        let last = last.borrow();
        if last.0 == spec { plain_dialect(last.1) } else { None }
    });
    if let Some(dialect) = known {
        return Ok(dialect);
    }
    let text = spec;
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
    // H2's settings, its connection's data (main's `new H2(List<Setting>)`, L6, 2026-12-03; the owner's ruling 54): a
    // list of [name, value]; missing, the product's H2
    let settings = settings_of(&spec)?;
    if settings.is_some() && name != "H2" && DIALECTS.contains(&name) {
        return Err(Refusal::illegal_argument(format!(
            "a dialect's spec holds settings for H2 alone (main's new H2(List<Setting>)), not for {name}"
        )));
    }
    if let ("H2", Some(s)) = (name, settings) {
        return Ok(Box::new(H2::with_settings(s)?));
    }
    let Some(dialect) = plain_dialect(name) else {
        return Err(Refusal::illegal_argument(format!(
            "unknown dialect '{name}': Rust answers {}",
            DIALECTS.join(", ")
        )));
    };
    if let Some(known) = DIALECTS.iter().find(|d| **d == name) {
        LAST_PLAIN_SPEC.with(|last| *last.borrow_mut() = (text.to_owned(), known));
    }
    Ok(dialect)
}

thread_local! {
    /// The text of the last spec this thread opened that named a dialect and no settings, and the dialect's name
    /// (none: the empty name, which names no dialect).
    static LAST_PLAIN_SPEC: std::cell::RefCell<(String, &'static str)> =
        const { std::cell::RefCell::new((String::new(), "")) };
}

/// The dialect `name` names, with no settings: none where Rust answers no such dialect.
fn plain_dialect(name: &str) -> Option<Box<dyn SqlDialect>> {
    Some(match name {
        "DuckDb" => Box::new(DuckDb::new()),
        "H2" => Box::new(H2::new()),
        "Postgres" => Box::new(Postgres::new()),
        "SQLite" => Box::new(Sqlite::new()),
        "Trino" => Box::new(Trino::new()),
        "Databricks" => Box::new(Databricks::new()),
        "ClickHouse" => Box::new(ClickHouse::new()),
        "BigQuery" => Box::new(BigQuery::new()),
        "Snowflake" => Box::new(Snowflake::new()),
        "MariaDb" => Box::new(MariaDb::new()),
        "MySql" => Box::new(MariaDb::mysql()),
        "MongoDb" => Box::new(MongoDb::new()),
        _ => return None,
    })
}

/// A spec's `settings` (H2's), each `[name, value]`: `None` where missing or null.
fn settings_of(spec: &Obj) -> Result<Option<Vec<(String, String)>>, Refusal> {
    let Some(node) = spec.get_or_null("settings") else {
        return Ok(None);
    };
    let malformed = || Refusal::illegal_argument("a dialect's settings are a list of [name, value], each a string");
    let Node::Arr(items) = node else {
        return Err(malformed());
    };
    items
        .iter()
        .map(|item| match item {
            Node::Arr(pair) => match pair.as_slice() {
                [Node::Str(name), Node::Str(value)] => Ok((name.clone(), value.clone())),
                _ => Err(malformed()),
            },
            _ => Err(malformed()),
        })
        .collect::<Result<Vec<_>, _>>()
        .map(Some)
}

fn answer(d: &dyn SqlDialect, op: &str, a: &Obj) -> Result<Node, Refusal> {
    // DuckDB's own tables and stored-read rule, which only the JVM's DuckDb asks for
    if op.starts_with("duckdb.") && d.dialect_name() != "DuckDb" {
        return Err(Refusal::illegal_argument(format!(
            "'{op}' is DuckDb's op, not {}'s",
            d.dialect_name()
        )));
    }
    // H2's own tables, which only the JVM's H2 asks for
    if op.starts_with("h2.") && d.dialect_name() != "H2" {
        return Err(Refusal::illegal_argument(format!(
            "'{op}' is H2's op, not {}'s",
            d.dialect_name()
        )));
    }
    Ok(match op {
        "facts" => facts(d),
        // Java's `SqlDialect.inlineRows(payload)`, the interface's default no dialect overrides: the payload's
        // elements as the statement's own rows (stage S, 2026-12-23: the JVM's dialects answer it here, not by main's
        // default method)
        "inlineRows" => write_source(&crate::dialect::inline_rows(&payload(a, "inlineRows")?)?),
        // Java's `AnsiSqlRenderer.quotedIdentifier(name, quote)` (static): whether `name` is already one delimited
        // identifier in `quote`, which core's same-package test asks the class directly
        "quotedIdentifier" => {
            let quote = string(a, "quote")?;
            let mut chars = quote.chars();
            let (Some(q), None) = (chars.next(), chars.next()) else {
                return Err(Refusal::illegal_argument("field 'quote' is one character"));
            };
            Node::Bool(crate::ansi::quoted_identifier(string(a, "name")?, q))
        }
        // Java's `Postgres.OPERANDS_IN_A_QUERY` and `SQLite.OPERANDS_IN_A_QUERY`: the operations the dialect writes
        // as a query of their own (`SqlFn` names, in the library's order), which core's same-package test holds to
        // what the renderer writes
        "operandsInAQuery" => match d.dialect_name() {
            "Postgres" => texts(
                crate::postgres::OPERANDS_IN_A_QUERY
                    .iter()
                    .map(|f| (*f).to_owned())
                    .collect(),
            ),
            "SQLite" => texts(
                crate::sqlite::OPERANDS_IN_A_QUERY
                    .iter()
                    .map(|f| (*f).to_owned())
                    .collect(),
            ),
            other => {
                return Err(Refusal::illegal_argument(format!(
                    "'operandsInAQuery' is Postgres's and SQLite's op, not {other}'s"
                )));
            }
        },
        // Java's `DdlSpelling.engineText(ColumnType)` (static, every dialect's; the JVM asks DuckDb's): the engine's
        // `dataTypeToSqlText` spelling, which `setup.Ddl` writes a store's engine-text DDL with
        "ddlSpelling.engineText" => {
            let t = lite_sql::read_column_type(a.obj("type").map_err(json)?).map_err(json)?;
            text(crate::ddl_spelling::engine_text(&t)?)
        }
        // Java's `DdlSpelling.unspelled(kind).getMessage()`: the refusal's words (the JVM makes the exception)
        "ddlSpelling.unspelled" => {
            let name = string(a, "kind")?;
            let Some(kind) = lite_sql::ColumnKind::from_name(name) else {
                return Err(Refusal::illegal_argument(format!("unknown column kind '{name}'")));
            };
            text(crate::ddl_spelling::unspelled_message(kind))
        }
        // Java's `H2.settings(required)` (public static): the required settings and the statement answering each
        // the database does not have
        "h2.settings" => {
            let required = settings_of(a)?.ok_or_else(|| Refusal::illegal_argument("missing field 'settings'"))?;
            database_settings_json(crate::h2::database_settings(&required))
        }
        // Java's `AnsiSqlRenderer.inASessionsZone(e)` (static): whether `e` is an instant, which each session reads
        // in its own time zone -- main's `SnowflakeLoneStatements.keptBy` asks the class (stage R, T4)
        "inASessionsZone" => {
            let e = read_expr(a.obj("expr").map_err(json)?).map_err(json)?;
            Node::Bool(crate::ansi::in_a_sessions_zone(&e))
        }
        // Java's protected `Snowflake.columnName(Column)`, and its statics `plainDate(iso)` and `plainDateTime(iso)`:
        // what `SnowflakeLoneStatements.keptBy` asks the dialect it is handed and its class
        "snowflake.columnName" => {
            let lite_sql::SqlExpr::Column(c) = read_expr(a.obj("column").map_err(json)?).map_err(json)? else {
                return Err(Refusal::illegal_argument("field 'column' is a column"));
            };
            text(<Snowflake as crate::renderer::AnsiSqlRenderer>::column_name(&Snowflake::new(), &c)?)
        }
        "snowflake.plainDate" => Node::Bool(crate::snowflake::plain_date(string(a, "iso")?)),
        "snowflake.plainDateTime" => Node::Bool(crate::snowflake::plain_date_time(string(a, "iso")?)),
        // Java's `H2.FREED_BY_THE_ENGINE`: H2's own keywords the engine's list leaves bare, lower case, sorted
        "h2.freedByTheEngine" => texts(crate::h2::FREED_BY_THE_ENGINE.clone()),
        // Java's `DuckDb.joinCondition(kind, on)` (protected): `{"kept": true}` where the ON is returned as it came
        // (Java returns the same object), else `{"kept": false, "on": MIR expression}`
        "duckdb.joinCondition" => {
            let name = string(a, "kind")?;
            let Some(kind) = lite_sql::JoinKind::from_name(name) else {
                return Err(Refusal::illegal_argument(format!("unknown join kind '{name}'")));
            };
            let on = read_expr(a.obj("on").map_err(json)?).map_err(json)?;
            match <DuckDb as crate::renderer::AnsiSqlRenderer>::join_condition(&DuckDb::new(), kind, &on) {
                std::borrow::Cow::Borrowed(_) => object(vec![("kept", Node::Bool(true))]),
                std::borrow::Cow::Owned(e) => object(vec![("kept", Node::Bool(false)), ("on", write_expr(&e))]),
            }
        }
        "duckdb.tables" => duckdb_tables(),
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
        // main's `renderAlone` (e1ec68ff6f; stage R, T4): a query that is the whole of what a plan sends, written to go
        // alone where this dialect's database has such a form (Snowflake's); every other dialect's is its statement
        "query.renderAlone" => statement_json(&d.render_alone(query(a)?)?),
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
        "deliver" => write_source(&d.deliver(&payload(a, "deliver")?)?),
        "physicalName" => text(d.physical_name(string(a, "name")?)),
        "storedName" => text(d.stored_name(string(a, "name")?, boolean(a, "declaredQuoted")?)),
        "insertColumnName" => text(d.insert_column_name(string(a, "name")?, boolean(a, "declaredQuoted")?)),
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
        // CatalogModel's statics (stage S step S4: the overlay's shadow of the class asks these)
        "catalogModel.database" => catalog_database_json(
            &crate::catalog_model::database(
                string(a, "path")?,
                string_or_null(a, "schema")?,
                string(a, "table")?,
                &read_catalog_columns(a, "columns")?,
                d,
                boolean(a, "convertible")?,
            )?,
            true,
        ),
        "catalogModel.several" => {
            let tables = a
                .arr("tables")
                .map_err(json)?
                .iter()
                .map(|n| {
                    let t = n.as_obj().map_err(json)?;
                    Ok(crate::catalog_model::CatalogTable {
                        schema: string_or_null(t, "schema")?.map(str::to_owned),
                        name: string(t, "table")?.to_owned(),
                        columns: read_catalog_columns(t, "columns")?,
                        convertible: boolean(t, "convertible")?,
                    })
                })
                .collect::<Result<Vec<_>, Refusal>>()?;
            let (whole, each) = crate::catalog_model::database_several(string(a, "path")?, &tables, d)?;
            object(vec![
                ("text", text(whole)),
                (
                    "tables",
                    Node::Arr(each.iter().map(|t| catalog_database_json(t, false)).collect()),
                ),
            ])
        }
        "catalogModel.copyConversions" => conversions_json(&crate::catalog_model::copy_conversions(
            &read_catalog_columns(a, "columns")?,
            d,
        )?),
        "catalogModel.ident" => text(crate::catalog_model::ident(string(a, "name")?, d)?),
        "catalogModel.sqlIdent" => text(crate::catalog_model::sql_ident(string(a, "name")?)),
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
        // main's SqlDialect.finestTimestampDigits (#153, 49c17cc978, merged at 2a35b99442): RustDialect.java reads it
        // as it reads timestampColumnDigits
        ("finestTimestampDigits", number(i64::from(d.finest_timestamp_digits()))),
        (
            "raiseReadBack",
            d.raise_read_back().map_or(Node::Null, |r| {
                object(vec![("read", Node::Str(r.read)), ("reset", Node::Str(r.reset))])
            }),
        ),
        (
            "databaseSettings",
            d.database_settings().map_or(Node::Null, database_settings_json),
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
        // main's SqlDialect at e1ec68ff6f (stage R, the resync): hasErf (abstract there; RustDialect.java reads it
        // and main's default facts() composes it with floatLiteralKind) and landingSessionSetup (read for every host
        // plan, planner.HostPlans) -- appended, so every older key keeps its place in the object's text
        ("hasErf", Node::Bool(d.has_erf())),
        ("landingSessionSetup", texts(d.landing_session_setup())),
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

/// Java's `SqlDialect.DatabaseSettings`: `{"required": [{"name", "value"}], "readBack": string}`.
fn database_settings_json(s: crate::dialect::DatabaseSettings) -> Node {
    object(vec![
        (
            "required",
            Node::Arr(
                s.required
                    .into_iter()
                    .map(|(name, value)| object(vec![("name", Node::Str(name)), ("value", Node::Str(value))]))
                    .collect(),
            ),
        ),
        ("readBack", Node::Str(s.read_back)),
    ])
}

/// An op's `payload` (`deliver`'s and `inlineRows`'): Java's `SqlDialect.DataPayload`.
fn payload(a: &Obj, op: &str) -> Result<crate::dialect::DataPayload, Refusal> {
    let p = a.obj("payload").map_err(json)?;
    let source = p.obj("source").map_err(json)?;
    let SqlSource::SourceUrl(source) = read_source(source).map_err(json)? else {
        return Err(Refusal::illegal_argument(format!(
            "{op}'s payload source is a sourceUrl, not {}",
            source.str("_type").map_err(json)?
        )));
    };
    crate::dialect::DataPayload::new(
        source,
        strings(p, "elements")?,
        p.i64("boundBefore").map_err(json)?,
        p.bool("runValues").map_err(json)?,
    )
}

fn query(a: &Obj) -> Result<SqlQuery, Refusal> {
    let mut q = read_query(a.obj("query").map_err(json)?).map_err(json)?;
    if DEEP_ARGS.get() {
        crate::rewriter::rewrite_mut(&mut crate::rewriter::CallListsShared, &mut q)?;
    }
    Ok(q)
}

thread_local! {
    /// Whether this thread answers args nested past what an ordinary thread holds ([`deep`]'s own thread, always; a
    /// declared thread for the one call whose args are: [`DeepArgs`]).
    static DEEP_ARGS: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
}

// ---- the records' JSON forms

/// A rendered statement: `{"sql", "binds": [Bind], "regions": [Region], "sites": [RaiseSite]}`, and `"alone":
/// {setting: value, ...}` after them WHERE IT GOES ALONE (Java's `RenderedStatement.alone`, main's `e1ec68ff6f`;
/// stage R, T4): a statement that does not carries no such key, so every statement written before the field was is
/// written as it was (SEAM.md section 4).
pub fn statement_json(s: &RenderedStatement) -> Node {
    let mut fields = vec![
        ("sql", Node::Str(s.sql.clone())),
        ("binds", Node::Arr(s.binds.iter().map(bind_json).collect())),
        ("regions", Node::Arr(s.regions.iter().map(region_json).collect())),
        ("sites", sites_json(&s.sites)),
    ];
    if let Some(beside) = &s.alone {
        let mut settings = Obj::new();
        for (name, value) in beside {
            settings.insert(name, Node::Str(value.clone()));
        }
        fields.push(("alone", Node::Obj(settings)));
    }
    object(fields)
}

/// A statement's raise sites (main's raises as sites, merged 2026-11-30): each `{"n", "kind", "operands": [MIR expr]}`,
/// its kind by its `name()`, its operands in MirJson's form. Main's two components of `e1ec68ff6f` (stage R, T5) are
/// written ONLY WHERE THEY HOLD SOMETHING, so a site of before them is byte for byte what it was (the pin's stores
/// hold them): `"among": [{"operand": n, "texts": [string]}]` in the order of the places (MirJson's form of a raise's
/// own), and `"codes": [string]`.
pub fn sites_json(sites: &[RaiseSite]) -> Node {
    Node::Arr(
        sites
            .iter()
            .map(|r| {
                let mut fields = vec![
                    ("n", number(i64::from(r.n))),
                    ("kind", Node::Str(r.kind.as_str().to_owned())),
                    ("operands", Node::Arr(r.operands.iter().map(write_expr).collect())),
                ];
                if !r.among.is_empty() {
                    fields.push((
                        "among",
                        Node::Arr(
                            r.among
                                .iter()
                                .map(|(operand, among)| {
                                    object(vec![
                                        ("operand", number(i64::from(*operand))),
                                        ("texts", texts(among.clone())),
                                    ])
                                })
                                .collect(),
                        ),
                    ));
                }
                if !r.codes.is_empty() {
                    fields.push(("codes", texts(r.codes.clone())));
                }
                object(fields)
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
                if !["n", "kind", "operands", "among", "codes"].contains(&key) {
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
            let mut among = std::collections::BTreeMap::new();
            if let Some(Node::Arr(entries)) = o.get("among") {
                for entry in entries {
                    let entry = entry.as_obj().map_err(json)?;
                    let operand = entry.i64("operand").map_err(json)?;
                    let operand = i32::try_from(operand)
                        .map_err(|_| Refusal::illegal_argument(format!("a raise site's operand {operand}")))?;
                    among.insert(operand, strings(entry, "texts")?);
                }
            } else if o.get("among").is_some() {
                return Err(Refusal::illegal_argument("a raise site's 'among' is a list"));
            }
            let codes = match o.get("codes") {
                None => Vec::new(),
                Some(_) => strings(o, "codes")?,
            };
            RaiseSite::with(n, kind, operands, among, codes)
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
        Binding::One {
            null_type,
            as_text,
            declared,
        } => {
            let mut fields = vec![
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
            ];
            // main's `declared` of e1ec68ff6f (stage R, T5): written only where the parameter has a declared kind,
            // so a binding of before it is byte for byte what it was
            if let Some(kind) = declared {
                fields.push(("declared", Node::Str(kind.as_str().to_owned())));
            }
            object(fields)
        }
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

/// A table's reading as the seam writes it: `{["text",] "accessor", "conversions": [{"column", "sql"}], "excluded"}`
/// (a table of several carries no text of its own: the whole Database's is beside the list).
pub fn catalog_database_json(db: &crate::catalog_model::CatalogDatabase, with_text: bool) -> Node {
    let mut fields = Vec::new();
    if with_text {
        fields.push(("text", text(db.text.clone())));
    }
    fields.push(("accessor", text(db.accessor.clone())));
    fields.push(("conversions", conversions_json(&db.conversions)));
    fields.push(("excluded", texts(db.excluded.clone())));
    object(fields)
}

/// Conversions as the seam writes them: `[{"column", "sql"}]`.
pub fn conversions_json(conversions: &[Conversion]) -> Node {
    Node::Arr(
        conversions
            .iter()
            .map(|c| object(vec![("column", text(c.column.clone())), ("sql", text(c.sql.clone()))]))
            .collect(),
    )
}

/// Catalog columns: the array under `key`, each as [`read_catalog_column`] reads one.
pub fn read_catalog_columns(a: &Obj, key: &str) -> Result<Vec<CatalogColumn>, Refusal> {
    a.arr(key)
        .map_err(json)?
        .iter()
        .map(|n| read_catalog_column(n.as_obj().map_err(json)?))
        .collect()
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
    let read = RenderedStatement::new(o.str("sql").map_err(json)?.to_owned(), binds, regions)?.raising(sites)?;
    // where it goes alone: the settings beside it, each a text, in their order
    match o.get_or_null("alone") {
        None => Ok(read),
        Some(Node::Obj(settings)) => {
            let mut beside = Vec::new();
            for (name, value) in settings.iter() {
                let Node::Str(value) = value else {
                    return Err(Refusal::illegal_argument(format!(
                        "a statement's setting '{name}' is a text"
                    )));
                };
                beside.push((name.to_owned(), value.clone()));
            }
            read.alone(beside)
        }
        Some(_) => Err(Refusal::illegal_argument(
            "a statement's 'alone' is its settings, each by name",
        )),
    }
}

fn read_binding(o: &Obj) -> Result<Binding, Refusal> {
    let tag = o.str("_type").map_err(json)?;
    let fields: &[&str] = match tag {
        "one" => &["_type", "nullType", "asText", "declared"],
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
            let declared = match o.get("declared") {
                None | Some(Node::Null) => None,
                Some(Node::Str(name)) => Some(
                    lite_sql::DeclaredKind::from_name(name)
                        .ok_or_else(|| Refusal::illegal_argument(format!("no declared kind '{name}'")))?,
                ),
                Some(_) => return Err(Refusal::illegal_argument("a binding's 'declared' is a declared kind's name")),
            };
            Ok(Binding::One {
                null_type: o.str("nullType").map_err(json)?.to_owned(),
                as_text,
                declared,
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

/// A JSON or MirJson reading failure: Java's `IllegalArgumentException`, its message the reader's. But a PLACED
/// REFUSAL UNDER THE SWAP the reader met (stage R; rulings 71 and 72: the sources `held` and `deployed`,
/// `lite_sql::swap_refusal`): Java's `com.legend.error.NotImplementedException`, the class main's own callers catch
/// for what is not implemented -- the seam's kind `NOT_IMPLEMENTED`, which the JVM already rethrows as it.
fn json(e: lite_json::Error) -> Refusal {
    if lite_sql::swap_refusal::is_refusal(&e) {
        return Refusal {
            class: Refusal::NOT_IMPLEMENTED,
            message: e.0,
        };
    }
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
mod h2_tests;
#[cfg(test)]
mod mariadb_tests;
#[cfg(test)]
mod mongodb_tests;
#[cfg(test)]
mod postgres_tests;
#[cfg(test)]
mod shadow_ops_tests;
#[cfg(test)]
mod snowflake_tests;
#[cfg(test)]
mod sqlite_tests;
#[cfg(test)]
mod tests;
#[cfg(test)]
mod trino_tests;
