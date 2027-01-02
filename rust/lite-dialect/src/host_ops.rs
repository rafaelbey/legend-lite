// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The operations a host runs on its own database, outside any query (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md C5 and
//! D5): Java's `HostOperation` (the named operations, data only -- no SQL text since main's final audit of 2026-11-12),
//! `HostOperations` (the interface, with `Refused` for a database whose operations are not written), DuckDB's
//! `DuckDbHostOperations`, and the reader of an operation's JSON as the JVM writes it (`RustDialectJson`, main's
//! records at `4dfbb5b76`, merged 2026-11-23), each record's constructor checks with it, refused in Java's words.

use crate::catalog_model::{CatalogColumn, copy_conversions};
use crate::dialect::SqlDialect;
use crate::duckdb::{DuckDb, IN_MEMORY};
use crate::refusal::Refusal;
use crate::renderer::AnsiSqlRenderer;
use lite_json::{Node, Obj};

/// A relation's name, with its database and schema when given (Java's `HostOperation.Name`). `declared`: a model's own
/// table, spelled as its database holds it (`physicalName`); otherwise a person's or a host's name, always quoted.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Name {
    pub database: Option<String>,
    pub schema: Option<String>,
    pub name: String,
    pub declared: bool,
}

impl Name {
    /// Java's canonical constructor: a model's default schema is no schema (its tables are made with none).
    pub fn new(database: Option<String>, schema: Option<String>, name: String, declared: bool) -> Name {
        let schema = if declared && schema.as_deref() == Some("default") {
            None
        } else {
            schema
        };
        Name {
            database,
            schema,
            name,
            declared,
        }
    }
}

/// Where a relation's rows come from (Java's `HostOperation.Source`, main's at `4dfbb5b76`: a relation, a host's own
/// file read through the statement's one `?`, or a remote file at its location).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Source {
    Relation(Name),
    /// a host's own file, in a format, read through the statement's one `?` (main's B3, 2026-11-11)
    HostFile {
        format: FileFormat,
    },
    /// a file the database reads from a remote address, in a format
    Remote {
        location: Location,
        format: RemoteFormat,
    },
}

/// Where a remote file is (Java's `HostOperation.Location`): an address written as it is, or the session variable a
/// host binds its bearer URL to (main's B3 Q3, 2026-11-11).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Location {
    Url(String),
    Variable(String),
}

impl Location {
    /// Java's `Location.Url` constructor: an address that carries no token and names no user.
    pub fn url(url: String) -> Result<Location, Refusal> {
        if url.contains('?') {
            return Err(Refusal::illegal_argument(
                "a URL with a query string carries its token: the host holds it, and the plan names it",
            ));
        }
        no_userinfo(&url)?;
        Ok(Location::Url(url))
    }

    /// Java's `Location.Variable` constructor: a held value's name is a word.
    pub fn variable(held: String) -> Result<Location, Refusal> {
        variable(&held)?;
        Ok(Location::Variable(held))
    }
}

/// Java's `Location.noUserinfo`: `url`, its authority naming no user (a `user:password@` is a credential, which would
/// land in the plan): one that names a user refused by name, its text never repeated.
fn no_userinfo(url: &str) -> Result<(), Refusal> {
    if let Some(scheme) = url.find("://") {
        let rest = &url[scheme + 3..];
        let end = rest.find(['/', '?', '#']).unwrap_or(rest.len());
        if rest[..end].contains('@') {
            return Err(Refusal::illegal_argument(
                "an address that names a user (user:password@host) carries a credential: the host holds its \
                 credentials by name, and the plan names none",
            ));
        }
    }
    Ok(())
}

/// The session variable a value the host holds under `held` is bound to (Java's `HostOperation.variable`): `lite_url_`
/// and the hex of the name's UTF-8 bytes; a held name is a word of letters, digits and `_`, refused by name otherwise.
pub fn variable(held: &str) -> Result<String, Refusal> {
    if held.is_empty() || !held.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_') {
        return Err(Refusal::illegal_argument(format!(
            "a value a host holds is named by a word of letters, digits and '_', not {held}"
        )));
    }
    let mut out = String::from("lite_url_");
    for b in held.bytes() {
        out.push_str(&format!("{b:02x}"));
    }
    Ok(out)
}

/// How a host's file is read (Java's `HostOperation.FileFormat`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FileFormat {
    Csv,
    CsvText,
    Parquet,
    Json,
}

/// How a remote file is read (Java's `HostOperation.RemoteFormat`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RemoteFormat {
    Csv,
    Parquet,
    Iceberg,
}

/// A relation's kind (Java's `HostOperation.Kind`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Table,
    View,
}

/// One column put in: the declared column, and the source's column it is read from (Java's `HostOperation.Column`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Column {
    pub target: String,
    pub from: String,
}

/// A transaction's step (Java's `HostOperation.Transaction.Step`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Step {
    Begin,
    Commit,
    Rollback,
}

/// A value of a [`Formula::Cycle`], as written: a number's digits, or a text (Java's `HostOperation.Literal`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Literal {
    pub text: String,
    pub number: bool,
}

/// A column's value as a formula of the row's number `i` (Java's `HostOperation.Formula`, main's SYNTHESIZE of
/// 2026-11-12, register S303), the same on every database that writes it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Formula {
    /// the values in turn: row i's is `values[(i / every) mod k]`
    Cycle {
        column: String,
        values: Vec<Literal>,
        every: i64,
    },
    /// `<prefix>1` .. `<prefix>k` in turn
    Numbered {
        column: String,
        prefix: String,
        k: i32,
        every: i64,
    },
    /// a number over `[lo, hi]` in steps of `10^-scale`, `lo` and `hi` their plain text
    Spread {
        column: String,
        lo: String,
        hi: String,
        scale: i32,
        multiplier: i64,
    },
    /// a day over `[from, to]`, to the second where `seconds`
    Days {
        column: String,
        from: String,
        to: String,
        seconds: bool,
        multiplier: i64,
    },
    /// true and false in turn
    Alternate { column: String, every: i64 },
}

impl Formula {
    /// Java's `Formula.MODULUS`: the prime 2^31 - 1.
    pub const MODULUS: i64 = 2_147_483_647;

    /// Java's `Formula.MOST_ROWS`: the most rows a fill makes, 2^32.
    pub const MOST_ROWS: i64 = 1 << 32;

    /// The column the formula fills.
    pub fn column(&self) -> &str {
        match self {
            Formula::Cycle { column, .. }
            | Formula::Numbered { column, .. }
            | Formula::Spread { column, .. }
            | Formula::Days { column, .. }
            | Formula::Alternate { column, .. } => column,
        }
    }
}

/// Java's `HostOperation.Whole` (main's at `e1ec68ff6f`; stage R, step R3): a source that is the whole set, or, with
/// `partitions` -- columns of the target and of the source alike -- the whole set of each partition it has a row in.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Whole {
    pub partitions: Vec<String>,
}

/// Java's `HostOperation.Milestones`: a milestoned table's three columns after its own, and the open version's batch
/// id.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Milestones {
    pub digest: String,
    pub batch_in: String,
    pub batch_out: String,
    pub open_batch: i64,
}

/// Java's `HostOperation.DeleteWhen`: a delete indicator's test of a row -- its `field`, read as text, among
/// `values` (at least one: the record's constructor).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DeleteWhen {
    pub field: String,
    pub values: Vec<String>,
}

/// Java's `HostOperation.OwnDatabase.Step`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OwnStep {
    Open,
    Use,
    Close,
}

/// A named operation a host runs on its own database (Java's sealed `HostOperation`), each record a variant.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum HostOperation {
    /// a relation made from a source, every column of it, the ones its database's copy converts converted in place:
    /// `convert` the source's catalog rows (main's final audit 1(d), 2026-11-12: no select list or SQL handed in)
    MakeRelation {
        kind: Kind,
        target: Name,
        replace: bool,
        convert: Vec<CatalogColumn>,
        from: Source,
    },
    Insert {
        target: Name,
        columns: Vec<Column>,
        from: Source,
    },
    /// rows the database generates into a table: `count` rows, each column its formula of the row's number
    Synthesize {
        target: Name,
        count: i64,
        columns: Vec<Formula>,
    },
    Drop {
        kind: Kind,
        target: Name,
    },
    MakeSchema {
        database: Option<String>,
        name: String,
    },
    DropSchema {
        database: Option<String>,
        name: String,
    },
    Count {
        from: Source,
    },
    /// a secret its fields BY NAME (main's B3): the statement binds each field's value, then the scope
    Secret {
        name: String,
        scope: String,
        fields: Vec<String>,
    },
    /// the session variable for a held value, set to the statement's one `?`
    SetVariable {
        held: String,
    },
    /// the session variable for a held value reset
    ResetVariable {
        held: String,
    },
    /// a secret dropped, when it is there
    DropSecret {
        name: String,
    },
    Extensions {
        names: Vec<String>,
    },
    ExtensionRepository {
        url: String,
    },
    ExtensionDirectory {
        folder: String,
    },
    FileSearchPath {
        folder: String,
    },
    Transaction {
        step: Step,
    },
    NameTaken {
        name: String,
    },
    RelationExists {
        name: Name,
    },
    TablesIn {
        database: Option<String>,
        schema: String,
    },
    SchemaExists {
        database: Option<String>,
        schema: String,
    },
    CurrentDatabase,
    Platform,
    // ---- main's seven of `e1ec68ff6f` (stage R, step R3: T2)
    /// the rows of a table that a `whole` source stands for, removed (a snapshot's landing in an appended table)
    Clear {
        target: Name,
        whole: Whole,
        /// Java's `Source.Relation from`: the relation's name
        from: Name,
    },
    /// rows put into a batch milestoned table kept current, from a table of the database (an ingest's landing on a
    /// live target); the record's constructor checks with its reading ([`read_operation`])
    Upsert {
        target: Name,
        columns: Vec<Column>,
        key: Vec<String>,
        from: Name,
        milestones: Milestones,
        delete: Option<DeleteWhen>,
        whole: Option<Whole>,
    },
    /// every row older, by arrival, than the latest `rows` removed (`rows` at least 1: the record's constructor)
    Bound {
        target: Name,
        rows: i64,
    },
    /// a step of a project's own database, as an operation a host names
    OwnDatabase {
        step: OwnStep,
        name: String,
    },
    DatabaseSetup,
    DatabaseSetupHeld,
    AttachedDatabases,
    IcebergManifestLists {
        url: String,
    },
    IcebergManifests {
        lists: Vec<String>,
    },
    IcebergDataFiles {
        url: String,
    },
}

impl HostOperation {
    /// The record's `getClass().getSimpleName()`, which a refusal names.
    pub fn simple_name(&self) -> &'static str {
        match self {
            HostOperation::MakeRelation { .. } => "MakeRelation",
            HostOperation::Insert { .. } => "Insert",
            HostOperation::Synthesize { .. } => "Synthesize",
            HostOperation::Drop { .. } => "Drop",
            HostOperation::MakeSchema { .. } => "MakeSchema",
            HostOperation::DropSchema { .. } => "DropSchema",
            HostOperation::Count { .. } => "Count",
            HostOperation::Secret { .. } => "Secret",
            HostOperation::SetVariable { .. } => "SetVariable",
            HostOperation::ResetVariable { .. } => "ResetVariable",
            HostOperation::DropSecret { .. } => "DropSecret",
            HostOperation::Extensions { .. } => "Extensions",
            HostOperation::ExtensionRepository { .. } => "ExtensionRepository",
            HostOperation::ExtensionDirectory { .. } => "ExtensionDirectory",
            HostOperation::FileSearchPath { .. } => "FileSearchPath",
            HostOperation::Transaction { .. } => "Transaction",
            HostOperation::NameTaken { .. } => "NameTaken",
            HostOperation::RelationExists { .. } => "RelationExists",
            HostOperation::TablesIn { .. } => "TablesIn",
            HostOperation::SchemaExists { .. } => "SchemaExists",
            HostOperation::CurrentDatabase => "CurrentDatabase",
            HostOperation::Platform => "Platform",
            HostOperation::Clear { .. } => "Clear",
            HostOperation::Upsert { .. } => "Upsert",
            HostOperation::Bound { .. } => "Bound",
            HostOperation::OwnDatabase { .. } => "OwnDatabase",
            HostOperation::DatabaseSetup => "DatabaseSetup",
            HostOperation::DatabaseSetupHeld => "DatabaseSetupHeld",
            HostOperation::AttachedDatabases => "AttachedDatabases",
            HostOperation::IcebergManifestLists { .. } => "IcebergManifestLists",
            HostOperation::IcebergManifests { .. } => "IcebergManifests",
            HostOperation::IcebergDataFiles { .. } => "IcebergDataFiles",
        }
    }
}

/// A database's host operations (Java's `HostOperations`).
pub trait HostOperations {
    /// The statements that make the database `name`, empty.
    fn open_database(&self, name: &str) -> Result<Vec<String>, Refusal>;
    /// The statements that point a connection of its own at `name`.
    fn use_database(&self, name: &str) -> Result<Vec<String>, Refusal>;
    /// The statements that drop `name` with everything in it.
    fn close_database(&self, name: &str) -> Result<Vec<String>, Refusal>;
    /// A named operation's statements, in order (none when it has nothing to do), or a refusal naming it.
    fn statements(&self, operation: &HostOperation) -> Result<Vec<String>, Refusal>;
    /// The statements that open, commit and roll back a transaction as a host sends them (Java's `transaction()`,
    /// main's re-audit S8 of 2026-11-12, merged 2026-11-23 at `4dfbb5b76`): none where no host runs a plan on the
    /// database (main's `HostOperations.Refused` answers null). Default: none.
    fn transaction(&self) -> Result<Option<TransactionStatements>, Refusal> {
        Ok(None)
    }
}

/// A transaction's statements, each step's in order (Java's `HostOperations.TransactionStatements`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TransactionStatements {
    pub begin: Vec<String>,
    pub commit: Vec<String>,
    pub rollback: Vec<String>,
}

/// `operation` refused on `database`: not written for it (Java's `HostOperations.refusal`).
pub fn refusal(operation: &HostOperation, database: &str) -> Refusal {
    Refusal::capability(format!(
        "a host's {} on {database} is not built (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md D5)",
        operation.simple_name()
    ))
}

/// A database whose host operations are not written yet: each refused, by name (Java's `HostOperations.Refused`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Refused {
    pub database: String,
}

impl Refused {
    fn refused(&self) -> Refusal {
        Refusal::capability(format!(
            "a project's own database on {} is not built: only DuckDB makes one so far \
             (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md C5)",
            self.database
        ))
    }
}

impl HostOperations for Refused {
    fn open_database(&self, _name: &str) -> Result<Vec<String>, Refusal> {
        Err(self.refused())
    }

    fn use_database(&self, _name: &str) -> Result<Vec<String>, Refusal> {
        Err(self.refused())
    }

    fn close_database(&self, _name: &str) -> Result<Vec<String>, Refusal> {
        Err(self.refused())
    }

    fn statements(&self, operation: &HostOperation) -> Result<Vec<String>, Refusal> {
        Err(refusal(operation, &self.database))
    }
}

/// DuckDB's host operations (Java's `DuckDbHostOperations`): a project's own database is an in-memory database
/// ATTACHed to the host's, a connection points at it with USE, DETACH drops it; the named operations are DuckDB's
/// readers, `CREATE ... AS SELECT`, `SELECT * REPLACE`, its secrets, its session variables, its extensions' settings,
/// its catalog functions and its `range`. A model's declared name is spelled as its seed made it (DuckDB's
/// `physicalName`); every other name is quoted; every value is a literal but a secret's, every one of which is bound.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct DuckDbHostOperations;

/// S3 credentials' names as a secret takes them, sorted (Java's `new TreeSet<>(CREDENTIALS)`, which its refusal
/// prints); each bound.
const CREDENTIALS: [&str; 7] = [
    "ENDPOINT",
    "KEY_ID",
    "REGION",
    "SECRET",
    "SESSION_TOKEN",
    "URL_STYLE",
    "USE_SSL",
];

impl HostOperations for DuckDbHostOperations {
    /// The three steps' statements (main's `DuckDbHostOperations.transaction`, merged 2026-11-23).
    fn transaction(&self) -> Result<Option<TransactionStatements>, Refusal> {
        let step = |step| self.statements(&HostOperation::Transaction { step });
        Ok(Some(TransactionStatements {
            begin: step(Step::Begin)?,
            commit: step(Step::Commit)?,
            rollback: step(Step::Rollback)?,
        }))
    }

    fn open_database(&self, name: &str) -> Result<Vec<String>, Refusal> {
        Ok(vec![format!("ATTACH '{IN_MEMORY}' AS {}", quoted(name))])
    }

    fn use_database(&self, name: &str) -> Result<Vec<String>, Refusal> {
        Ok(vec![format!("USE {}", quoted(name))])
    }

    fn close_database(&self, name: &str) -> Result<Vec<String>, Refusal> {
        Ok(vec![format!("DETACH DATABASE IF EXISTS {}", quoted(name))])
    }

    fn statements(&self, operation: &HostOperation) -> Result<Vec<String>, Refusal> {
        Ok(match operation {
            HostOperation::MakeRelation {
                kind,
                target,
                replace,
                convert,
                from,
            } => vec![format!(
                "CREATE {}{} {} AS SELECT {} FROM {}",
                if *replace { "OR REPLACE " } else { "" },
                kind_text(*kind),
                name(target),
                columns(convert)?,
                source(from)?
            )],
            HostOperation::Insert { target, columns, from } => vec![format!(
                "INSERT INTO {} ({}) SELECT {} FROM {}",
                name(target),
                columns
                    .iter()
                    .map(|c| physical_name(&c.target))
                    .collect::<Vec<_>>()
                    .join(", "),
                columns.iter().map(|c| quoted(&c.from)).collect::<Vec<_>>().join(", "),
                source(from)?
            )],
            // the database makes every row: range(count)'s i, each column its formula of i (SYNTHESIZE, register S303)
            HostOperation::Synthesize { target, count, columns } => vec![format!(
                "INSERT INTO {} ({}) SELECT {} FROM range({count}) AS t(i)",
                name(target),
                columns
                    .iter()
                    .map(|f| physical_name(f.column()))
                    .collect::<Vec<_>>()
                    .join(", "),
                columns.iter().map(formula).collect::<Vec<_>>().join(", ")
            )],
            HostOperation::Drop { kind, target } => {
                vec![format!("DROP {} IF EXISTS {}", kind_text(*kind), name(target))]
            }
            HostOperation::MakeSchema { database, name } => {
                vec![format!(
                    "CREATE SCHEMA IF NOT EXISTS {}",
                    schema(database.as_deref(), name)
                )]
            }
            HostOperation::DropSchema { database, name } => {
                vec![format!("DROP SCHEMA IF EXISTS {}", schema(database.as_deref(), name))]
            }
            HostOperation::Count { from } => vec![format!("SELECT count(*) AS n FROM {}", source(from)?)],
            HostOperation::Secret { name, fields, .. } => secret(name, fields)?,
            HostOperation::DropSecret { name } => vec![format!("DROP TEMPORARY SECRET IF EXISTS {}", quoted(name))],
            HostOperation::SetVariable { held } => vec![format!("SET VARIABLE {} = ?", variable(held)?)],
            HostOperation::ResetVariable { held } => vec![format!("RESET VARIABLE {}", variable(held)?)],
            HostOperation::Extensions { names } => {
                let mut out = Vec::new();
                for n in names {
                    let extension = extension_name(n)?;
                    out.push(format!("INSTALL {extension}"));
                    out.push(format!("LOAD {extension}"));
                }
                out
            }
            HostOperation::ExtensionRepository { url } => vec![
                format!("SET custom_extension_repository = {}", literal(url)),
                format!("SET autoinstall_extension_repository = {}", literal(url)),
            ],
            HostOperation::ExtensionDirectory { folder } => vec![
                format!("SET extension_directory = {}", literal(folder)),
                format!("SET custom_extension_repository = {}", literal(folder)),
                "SET autoinstall_known_extensions = false".to_owned(),
            ],
            HostOperation::FileSearchPath { folder } => vec![format!("SET file_search_path = {}", literal(folder))],
            HostOperation::Transaction { step } => vec![
                match step {
                    Step::Begin => "BEGIN TRANSACTION",
                    Step::Commit => "COMMIT",
                    Step::Rollback => "ROLLBACK",
                }
                .to_owned(),
            ],
            HostOperation::NameTaken { name } => vec![format!(
                "SELECT (SELECT count(*) FROM duckdb_tables() WHERE database_name IN (current_database(), 'temp') \
                 AND lower(table_name) = lower({0})) + (SELECT count(*) FROM duckdb_views() WHERE NOT internal \
                 AND database_name IN (current_database(), 'temp') AND lower(view_name) = lower({0})) AS n",
                literal(name)
            )],
            HostOperation::RelationExists { name } => {
                let r#where = format!(
                    "{} AND lower(schema_name) = lower({})",
                    database_is(name.database.as_deref()),
                    literal(name.schema.as_deref().unwrap_or("main"))
                );
                vec![format!(
                    "SELECT (SELECT count(*) FROM duckdb_tables() WHERE {0} AND lower(table_name) = lower({1})) \
                     + (SELECT count(*) FROM duckdb_views() WHERE NOT internal AND {0} \
                     AND lower(view_name) = lower({1})) AS n",
                    r#where,
                    literal(&name.name)
                )]
            }
            HostOperation::TablesIn { database, schema } => vec![format!(
                "SELECT count(*) AS n FROM duckdb_tables() WHERE {} AND lower(schema_name) = lower({})",
                database_is(database.as_deref()),
                literal(schema)
            )],
            HostOperation::SchemaExists { database, schema } => vec![format!(
                "SELECT count(*) AS n FROM duckdb_schemas() WHERE {} AND lower(schema_name) = lower({})",
                database_is(database.as_deref()),
                literal(schema)
            )],
            HostOperation::CurrentDatabase => vec!["SELECT current_database() AS name".to_owned()],
            HostOperation::Platform => vec!["PRAGMA platform".to_owned()],
            // ---- main's seven of e1ec68ff6f (stage R, step R3: T2), each Java's arm
            HostOperation::Clear { target, whole, from } => vec![format!(
                "DELETE FROM {}{}",
                name(target),
                if whole.partitions.is_empty() {
                    String::new()
                } else {
                    format!(" WHERE {}", in_partitions_of(target, whole, from))
                }
            )],
            HostOperation::Upsert {
                target,
                columns,
                key,
                from,
                milestones,
                delete,
                whole,
            } => upsert(target, columns, key, from, milestones, delete.as_ref(), whole.as_ref())?,
            HostOperation::Bound { target, rows } => vec![bound(target, *rows)],
            HostOperation::OwnDatabase { step, name } => match step {
                OwnStep::Open => self.open_database(name)?,
                OwnStep::Use => self.use_database(name)?,
                OwnStep::Close => self.close_database(name)?,
            },
            // DuckDB's projection_pullup off, for the whole database (main's note: it loses rows of a query lite writes)
            HostOperation::DatabaseSetup => vec![format!("SET disabled_optimizers = {}", literal(PULLUP))],
            // the same setting read back: DuckDB keeps the disabled optimizers as one text, lower case, comma-separated
            HostOperation::DatabaseSetupHeld => vec![format!(
                "SELECT count(*) AS n FROM duckdb_settings() WHERE name = 'disabled_optimizers' AND \
                 list_contains(string_split(value, ','), {})",
                literal(PULLUP)
            )],
            HostOperation::AttachedDatabases => vec![
                "SELECT database_name AS name, type, path, options['endpoint'] AS endpoint FROM duckdb_databases()"
                    .to_owned(),
            ],
            HostOperation::IcebergManifestLists { url } => {
                vec![format!(
                    "SELECT manifest_list AS path FROM iceberg_snapshots({})",
                    literal(url)
                )]
            }
            HostOperation::IcebergManifests { lists } => vec![format!(
                "SELECT DISTINCT manifest_path AS path FROM read_avro([{}])",
                lists.iter().map(|l| literal(l)).collect::<Vec<_>>().join(", ")
            )],
            HostOperation::IcebergDataFiles { url } => {
                vec![format!(
                    "SELECT file_path AS path FROM iceberg_metadata({})",
                    literal(url)
                )]
            }
        })
    }
}

/// Java's `PULLUP`: the optimizer a database's setup switches off (`DatabaseSetup`) and its check reads
/// (`DatabaseSetupHeld`).
const PULLUP: &str = "projection_pullup";

/// Java's `upsert`: the source's last row of each key (its row order) as the key's version, replacing the target's,
/// its milestoning columns computed here -- the digest DuckDB's SHA-256 of the row's own values as text, the batch
/// the table's largest plus one, the open batch id -- and, with a delete indicator, a last row it marks removing its
/// key instead. A whole set's second statement removes every key the source does not hold as a version, of the
/// partitions it has a row in where it is their whole set.
fn upsert(
    target: &Name,
    columns: &[Column],
    key: &[String],
    from: &Name,
    milestones: &Milestones,
    delete: Option<&DeleteWhen>,
    whole: Option<&Whole>,
) -> Result<Vec<String>, Refusal> {
    // Java's `fromOf`: the source column the target's column is read from (`findFirst().orElseThrow()`)
    let from_of = |target: &str| {
        columns
            .iter()
            .find(|c| c.target == target)
            .map(|c| c.from.as_str())
            .ok_or_else(|| Refusal {
                class: Refusal::NO_SUCH_ELEMENT,
                message: "No value present".to_owned(),
            })
    };
    let table = name(target);
    let keys_from: Vec<String> = key.iter().map(|k| from_of(k).map(quoted)).collect::<Result<_, _>>()?;
    let latest = format!(
        "(SELECT *, row_number() OVER (PARTITION BY {} ORDER BY rowid DESC) AS \"__latest\" FROM {})",
        keys_from.join(", "),
        name(from)
    );
    let marked = delete.map(|d| marked_of(d, ""));
    let own: Vec<String> = columns.iter().map(|c| quoted(&c.from)).collect();
    let insert = format!(
        "INSERT OR REPLACE INTO {table} ({}, {}, {}, {}) SELECT {}, sha256(CAST(ROW({}) AS VARCHAR)), (SELECT \
         coalesce(max({}), 0) + 1 FROM {table}), {} FROM {latest} WHERE \"__latest\" = 1{}",
        columns.iter().map(|c| physical_name(&c.target)).collect::<Vec<_>>().join(", "),
        physical_name(&milestones.digest),
        physical_name(&milestones.batch_in),
        physical_name(&milestones.batch_out),
        own.join(", "),
        own.join(", "),
        physical_name(&milestones.batch_in),
        milestones.open_batch,
        marked.as_ref().map_or_else(String::new, |m| format!(" AND NOT coalesce({m}, false)"))
    );
    if delete.is_none() && whole.is_none() {
        return Ok(vec![insert]);
    }
    let same_key = key
        .iter()
        .zip(&keys_from)
        .map(|(k, from)| format!("{table}.{} = \"l\".{from}", physical_name(k)))
        .collect::<Vec<_>>()
        .join(" AND ");
    if let Some(whole) = whole {
        return Ok(vec![
            insert,
            format!(
                "DELETE FROM {table} WHERE {}NOT EXISTS (SELECT 1 FROM {latest} AS \"l\" WHERE \"l\".\"__latest\" = \
                 1{} AND {same_key})",
                if whole.partitions.is_empty() {
                    String::new()
                } else {
                    format!("{} AND ", in_partitions_of(target, whole, from))
                },
                delete.map_or_else(String::new, |d| format!(" AND NOT coalesce({}, false)", marked_of(d, "\"l\".")))
            ),
        ]);
    }
    let delete = delete.expect("a delete indicator or a whole set: checked above");
    Ok(vec![
        insert,
        format!(
            "DELETE FROM {table} WHERE EXISTS (SELECT 1 FROM {latest} AS \"l\" WHERE \"l\".\"__latest\" = 1 AND {} \
             AND {same_key})",
            marked_of(delete, "\"l\".")
        ),
    ])
}

/// Java's `inPartitionsOf`: the test of a row of `target` -- `from` has a row in its partition.
fn in_partitions_of(target: &Name, whole: &Whole, from: &Name) -> String {
    format!(
        "EXISTS (SELECT 1 FROM {} AS \"p\" WHERE {})",
        name(from),
        whole
            .partitions
            .iter()
            .map(|c| format!("{}.{} IS NOT DISTINCT FROM \"p\".{}", name(target), physical_name(c), quoted(c)))
            .collect::<Vec<_>>()
            .join(" AND ")
    )
}

/// Java's `marked`: a delete indicator's test -- the field, as text, among its values.
fn marked_of(d: &DeleteWhen, qualifier: &str) -> String {
    format!(
        "CAST({qualifier}{} AS VARCHAR) IN ({})",
        quoted(&d.field),
        d.values.iter().map(|v| literal(v)).collect::<Vec<_>>().join(", ")
    )
}

/// Java's `bound`: every row older, by arrival, than the latest `rows` (DuckDB's row order is its rows' arrival).
fn bound(target: &Name, rows: i64) -> String {
    let table = name(target);
    format!(
        "DELETE FROM {table} WHERE rowid < (SELECT rowid FROM {table} ORDER BY rowid DESC LIMIT 1 OFFSET {})",
        rows - 1
    )
}

fn kind_text(kind: Kind) -> &'static str {
    match kind {
        Kind::Table => "TABLE",
        Kind::View => "VIEW",
    }
}

/// DuckDB's `physicalName` (Java's `DIALECT.physicalName`, a `DuckDb` of its own).
fn physical_name(name: &str) -> String {
    AnsiSqlRenderer::physical_name(&DuckDb::new(), name)
}

/// A relation made's columns: every one, each its copy converts converted in place -- the conversions its columns'
/// catalog asks of a copy into DuckDB (Java's `CatalogModel.copyConversions`), DuckDB's select list; `*` when none.
fn columns(convert: &[CatalogColumn]) -> Result<String, Refusal> {
    let duck = DuckDb::new();
    let conversions = copy_conversions(convert, &duck)?;
    SqlDialect::copy_select_list(&duck, &conversions)
}

fn source(source: &Source) -> Result<String, Refusal> {
    Ok(match source {
        Source::Relation(n) => name(n),
        // a host's own file, its ? bound by the host's runner to what DuckDB reads it by (main's B3: never written here)
        Source::HostFile { format } => match format {
            // the sniffer takes delimiter, quoting and types; upstream's DataCube asks for a header, as this does
            FileFormat::Csv => "read_csv(?, AUTO_DETECT=TRUE, HEADER=TRUE)",
            // a declared table's file: every column as text, each converted to its column's type as it goes in
            FileFormat::CsvText => "read_csv(?, header = true, all_varchar = true)",
            FileFormat::Parquet => "read_parquet(?)",
            // each record's top-level keys its columns; what is nested below them a STRUCT or a LIST, kept
            FileFormat::Json => "read_json(?, auto_detect=true)",
        }
        .to_owned(),
        Source::Remote { location, format } => {
            // the address as it is, or the session variable a bearer URL is bound to (main's B3 Q3)
            let at = match location {
                Location::Url(url) => literal(url),
                Location::Variable(held) => format!("getvariable({})", literal(&variable(held)?)),
            };
            match format {
                RemoteFormat::Csv => format!("read_csv_auto({at})"),
                RemoteFormat::Parquet => format!("read_parquet({at})"),
                RemoteFormat::Iceberg => format!("iceberg_scan({at})"),
            }
        }
    })
}

/// A column's formula of the row's number `i` (Java's `DuckDbHostOperations.formula`), in DuckDB's arithmetic: BIGINT
/// `%` and `*`, a list indexed from 1, a date plus days, a timestamp plus an interval of seconds.
fn formula(f: &Formula) -> String {
    match f {
        Formula::Cycle { values, every, .. } => format!(
            "([{}])[{} + 1]",
            values
                .iter()
                .map(|v| if v.number { v.text.clone() } else { literal(&v.text) })
                .collect::<Vec<_>>()
                .join(", "),
            turn(*every, values.len() as i64)
        ),
        Formula::Numbered { prefix, k, every, .. } => format!(
            "{} || CAST({} + 1 AS VARCHAR)",
            literal(prefix),
            turn(*every, i64::from(*k))
        ),
        Formula::Spread {
            lo,
            hi,
            scale,
            multiplier,
            ..
        } => {
            let step = step(*scale);
            let n = format!("(CAST(round(({hi} - {lo}) / {step}) AS BIGINT) + 1)");
            format!("({lo} + ({} % {n}) * {step})", spread(*multiplier))
        }
        Formula::Days {
            from,
            to,
            seconds,
            multiplier,
            ..
        } => {
            let days = format!("(DATE {} - DATE {} + 1)", literal(to), literal(from));
            if *seconds {
                format!(
                    "(CAST(DATE {} AS TIMESTAMP) + to_seconds({} % ({days} * 86400)))",
                    literal(from),
                    spread(*multiplier)
                )
            } else {
                format!(
                    "(DATE {} + CAST({} % {days} AS INTEGER))",
                    literal(from),
                    spread(*multiplier)
                )
            }
        }
        Formula::Alternate { every, .. } => format!("({} = 0)", turn(*every, 2)),
    }
}

/// `BigDecimal.ONE.movePointLeft(scale).toPlainString()`: a spread's step.
fn step(scale: i32) -> String {
    match scale {
        0 => "1".to_owned(),
        s if s > 0 => format!("0.{}1", "0".repeat(s as usize - 1)),
        s => format!("1{}", "0".repeat(s.unsigned_abs() as usize)),
    }
}

/// A turn column's index: the row number's digit of radix `k` worth `every`, `(i // every) % k`.
fn turn(every: i64, k: i64) -> String {
    if every == 1 {
        format!("(i % {k})")
    } else {
        format!("((i // {every}) % {k})")
    }
}

/// A spread column's offset before its range: the row number times its multiplier, modulo the prime.
fn spread(multiplier: i64) -> String {
    format!("((i * {multiplier}) % {})", Formula::MODULUS)
}

/// A secret for S3, scoped to a source's own path, its values every one a bound `?` in `binds()`'s order -- each
/// field's, then the scope -- so no value is in the statement (main's B3); none when it names no field. TEMPORARY: the
/// database's session holds it, never a file.
fn secret(name: &str, fields: &[String]) -> Result<Vec<String>, Refusal> {
    if fields.is_empty() {
        return Ok(Vec::new());
    }
    let mut parts = vec!["TYPE S3".to_owned()];
    for field in fields {
        if !CREDENTIALS.contains(&field.as_str()) {
            return Err(Refusal::illegal_argument(format!(
                "a secret's credential is one of [{}], not {field}",
                CREDENTIALS.join(", ")
            )));
        }
        parts.push(format!("{field} ?"));
    }
    parts.push("SCOPE ?".to_owned());
    Ok(vec![format!(
        "CREATE OR REPLACE TEMPORARY SECRET {} ({})",
        quoted(name),
        parts.join(", ")
    )])
}

/// An extension's name, as INSTALL takes it: `[a-z][a-z0-9_]*`, never text a host spliced in.
fn extension_name(name: &str) -> Result<&str, Refusal> {
    let mut bytes = name.bytes();
    let word = matches!(bytes.next(), Some(b'a'..=b'z'))
        && bytes.all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'_');
    if !word {
        return Err(Refusal::illegal_argument(format!(
            "an extension's name is a word of lower-case letters, digits and '_', not {name}"
        )));
    }
    Ok(name)
}

/// A catalog question's database: the one named, or the current one.
fn database_is(database: Option<&str>) -> String {
    match database {
        None => "database_name = current_database()".to_owned(),
        Some(d) => format!("database_name = {}", literal(d)),
    }
}

/// A relation's name: a model's declared one as its seed spelled it, any other quoted; its database, schema too.
fn name(n: &Name) -> String {
    let spell = |s: &str| if n.declared { physical_name(s) } else { quoted(s) };
    let mut out = String::new();
    if let Some(database) = &n.database {
        out.push_str(&quoted(database));
        out.push('.');
    }
    if let Some(schema) = &n.schema {
        out.push_str(&spell(schema));
        out.push('.');
    }
    out.push_str(&spell(&n.name));
    out
}

fn schema(database: Option<&str>, name: &str) -> String {
    match database {
        None => quoted(name),
        Some(d) => format!("{}.{}", quoted(d), quoted(name)),
    }
}

/// A name as DuckDB reads it, quoted: a host's or a person's name, never trusted to need none.
fn quoted(name: &str) -> String {
    format!("\"{}\"", name.replace('"', "\"\""))
}

/// A value as DuckDB reads it: a string literal (no NUL splicing: Java's `literal`, not the renderer's `stringLit`).
fn literal(value: &str) -> String {
    format!("'{}'", value.replace('\'', "''"))
}

// ==================================================================
// The JVM's JSON (RustDialectJson, main's records at 4dfbb5b76): each field by its kind, each operation closed over its
// keys, each record's constructor checks with it, anything else refused by name -- as the browser's planner reads its
// share of them (wasm/src/main/java/planner/HostOperationsJson.java)
// ==================================================================

/// The keys an operation once carried SQL in, each refused by name (main's final audit, 2026-11-12).
const SQL_KEYS: [&str; 2] = ["selectList", "replacing"];

/// Each operation's keys, its `op` among them: what [`read_operation`] reads of it, and nothing more.
fn keys(op: &str) -> Option<&'static [&'static str]> {
    Some(match op {
        "relation" => &["op", "kind", "target", "replace", "convert", "from"],
        "insert" => &["op", "target", "columns", "from"],
        "synthesize" => &["op", "target", "count", "columns"],
        "drop" => &["op", "kind", "target"],
        "schema" | "dropSchema" => &["op", "database", "name"],
        "count" => &["op", "from"],
        "secret" => &["op", "name", "scope", "fields"],
        "setVariable" | "resetVariable" => &["op", "held"],
        "dropSecret" => &["op", "name"],
        "extensions" => &["op", "names"],
        "extensionRepository" | "icebergManifestLists" | "icebergDataFiles" => &["op", "url"],
        "extensionDirectory" | "fileSearchPath" => &["op", "folder"],
        "transaction" => &["op", "step"],
        "nameTaken" | "relationExists" => &["op", "name"],
        "tablesIn" | "schemaExists" => &["op", "database", "schema"],
        "currentDatabase" | "platform" | "databaseSetup" | "databaseSetupHeld" | "attachedDatabases" => &["op"],
        "ownDatabase" => &["op", "step", "name"],
        "clear" => &["op", "target", "whole", "from"],
        "upsert" => &["op", "target", "columns", "key", "from", "milestones", "delete", "whole"],
        "bound" => &["op", "target", "rows"],
        "icebergManifests" => &["op", "lists"],
        _ => return None,
    })
}

/// `o`'s keys among `keys`, any other refused by name (`what` names the object).
fn only(o: &Obj, what: &str, keys: &[&str]) -> Result<(), Refusal> {
    for (key, _) in o.iter() {
        if !keys.contains(&key) {
            return Err(Refusal::illegal_argument(format!(
                "{what} has no key {key} (names and fields only, never a value)"
            )));
        }
    }
    Ok(())
}

/// One operation's JSON, read as the JVM writes it (`node` refused when it is no object).
pub fn read_operation(node: &Node) -> Result<HostOperation, Refusal> {
    let o = object(node, "an operation")?;
    for key in SQL_KEYS {
        if o.get(key).is_some() {
            return Err(Refusal::illegal_argument(format!(
                "a host operation takes no SQL, and {key} is SQL: a copy's conversions are written by the platform \
                 from its columns' catalog (convert)"
            )));
        }
    }
    let op = string(o, "op")?;
    let Some(keys) = keys(&op) else {
        return Err(Refusal::illegal_argument(format!(
            "a host's operation is not one this platform names: {op}"
        )));
    };
    only(o, &format!("a host's {op} operation"), keys)?;
    Ok(match op.as_str() {
        "relation" => HostOperation::MakeRelation {
            kind: kind(&string(o, "kind")?)?,
            target: read_name(object_field(o, "target")?)?,
            replace: bool_field(o, "replace")?,
            convert: convert(o)?,
            from: read_source(object_field(o, "from")?)?,
        },
        "insert" => HostOperation::Insert {
            target: read_name(object_field(o, "target")?)?,
            columns: read_columns(o)?,
            from: read_source(object_field(o, "from")?)?,
        },
        "synthesize" => {
            let count = long(o, "count")?;
            let columns = formulas(o)?;
            if !(0..=Formula::MOST_ROWS).contains(&count) {
                return Err(Refusal::illegal_argument(format!(
                    "a synthesized table's row count is {count}, not 0 to {}",
                    Formula::MOST_ROWS
                )));
            }
            HostOperation::Synthesize {
                target: read_name(object_field(o, "target")?)?,
                count,
                columns,
            }
        }
        "drop" => HostOperation::Drop {
            kind: kind(&string(o, "kind")?)?,
            target: read_name(object_field(o, "target")?)?,
        },
        "schema" => HostOperation::MakeSchema {
            database: string_or_null(o, "database")?,
            name: string(o, "name")?,
        },
        "dropSchema" => HostOperation::DropSchema {
            database: string_or_null(o, "database")?,
            name: string(o, "name")?,
        },
        "count" => HostOperation::Count {
            from: read_source(object_field(o, "from")?)?,
        },
        "secret" => {
            let fields = string_list(o, "fields")?;
            let mut seen = std::collections::HashSet::new();
            if !fields.iter().all(|f| seen.insert(f)) {
                return Err(Refusal::illegal_argument(format!(
                    "a secret names each of its fields once: {}",
                    crate::statement::list_text(&fields)
                )));
            }
            HostOperation::Secret {
                name: string(o, "name")?,
                scope: string(o, "scope")?,
                fields,
            }
        }
        "setVariable" => {
            let held = string(o, "held")?;
            variable(&held)?;
            HostOperation::SetVariable { held }
        }
        "resetVariable" => {
            let held = string(o, "held")?;
            variable(&held)?;
            HostOperation::ResetVariable { held }
        }
        "dropSecret" => HostOperation::DropSecret {
            name: string(o, "name")?,
        },
        "extensions" => HostOperation::Extensions {
            names: string_list(o, "names")?,
        },
        "extensionRepository" => HostOperation::ExtensionRepository { url: string(o, "url")? },
        "extensionDirectory" => HostOperation::ExtensionDirectory {
            folder: string(o, "folder")?,
        },
        "fileSearchPath" => HostOperation::FileSearchPath {
            folder: string(o, "folder")?,
        },
        "transaction" => HostOperation::Transaction {
            step: match string(o, "step")?.as_str() {
                "begin" => Step::Begin,
                "commit" => Step::Commit,
                "rollback" => Step::Rollback,
                other => {
                    return Err(Refusal::illegal_argument(format!(
                        "a transaction's step is begin, commit or rollback, not {other}"
                    )));
                }
            },
        },
        "nameTaken" => HostOperation::NameTaken {
            name: string(o, "name")?,
        },
        "relationExists" => HostOperation::RelationExists {
            name: read_name(object_field(o, "name")?)?,
        },
        "tablesIn" => HostOperation::TablesIn {
            database: string_or_null(o, "database")?,
            schema: string(o, "schema")?,
        },
        "schemaExists" => HostOperation::SchemaExists {
            database: string_or_null(o, "database")?,
            schema: string(o, "schema")?,
        },
        "currentDatabase" => HostOperation::CurrentDatabase,
        "platform" => HostOperation::Platform,
        // ---- main's seven of e1ec68ff6f (stage R, step R3: T2): the four a host names as the browser's planner
        // reads them (wasm planner/HostOperationsJson: ownDatabase, databaseSetup, databaseSetupHeld,
        // attachedDatabases), the three an ingest's plans build (no host sends them) by their records' components
        "databaseSetup" => HostOperation::DatabaseSetup,
        "databaseSetupHeld" => HostOperation::DatabaseSetupHeld,
        "attachedDatabases" => HostOperation::AttachedDatabases,
        "ownDatabase" => HostOperation::OwnDatabase {
            step: match string(o, "step")?.as_str() {
                "open" => OwnStep::Open,
                "use" => OwnStep::Use,
                "close" => OwnStep::Close,
                other => {
                    return Err(Refusal::illegal_argument(format!(
                        "a database's step is open, use or close, not {other}"
                    )));
                }
            },
            name: string(o, "name")?,
        },
        "clear" => HostOperation::Clear {
            target: read_name(object_field(o, "target")?)?,
            whole: read_whole(object_field(o, "whole")?)?,
            from: read_relation(o)?,
        },
        "upsert" => {
            let columns = read_columns(o)?;
            let key = string_list(o, "key")?;
            // Java's `Upsert` constructor
            if key.is_empty() {
                return Err(Refusal::illegal_argument("an upsert names its table's key"));
            }
            if let Some(k) = key.iter().find(|k| columns.iter().all(|c| c.target != **k)) {
                return Err(Refusal::illegal_argument(format!("an upsert puts in its key's column {k}")));
            }
            let m = object_field(o, "milestones")?;
            only(m, "an upsert's milestones", &["digest", "batchIn", "batchOut", "openBatch"])?;
            let delete = match o.get("delete") {
                None | Some(Node::Null) => None,
                Some(d) => {
                    let d = object(d, "an operation's delete")?;
                    only(d, "a delete indicator", &["field", "values"])?;
                    let values = string_list(d, "values")?;
                    // Java's `DeleteWhen` constructor
                    if values.is_empty() {
                        return Err(Refusal::illegal_argument("a delete indicator names at least one value"));
                    }
                    Some(DeleteWhen {
                        field: string(d, "field")?,
                        values,
                    })
                }
            };
            let whole = match o.get("whole") {
                None | Some(Node::Null) => None,
                Some(w) => Some(read_whole(object(w, "an operation's whole")?)?),
            };
            HostOperation::Upsert {
                target: read_name(object_field(o, "target")?)?,
                columns,
                key,
                from: read_relation(o)?,
                milestones: Milestones {
                    digest: string(m, "digest")?,
                    batch_in: string(m, "batchIn")?,
                    batch_out: string(m, "batchOut")?,
                    open_batch: long(m, "openBatch")?,
                },
                delete,
                whole,
            }
        }
        "bound" => {
            let rows = long(o, "rows")?;
            // Java's `Bound` constructor
            if rows < 1 {
                return Err(Refusal::illegal_argument(format!(
                    "a table keeps at least one row, not {rows}"
                )));
            }
            HostOperation::Bound {
                target: read_name(object_field(o, "target")?)?,
                rows,
            }
        }
        "icebergManifestLists" => HostOperation::IcebergManifestLists { url: string(o, "url")? },
        "icebergManifests" => HostOperation::IcebergManifests {
            lists: string_list(o, "lists")?,
        },
        _ => HostOperation::IcebergDataFiles { url: string(o, "url")? },
    })
}

/// A `whole`: its partitions' columns, and no other key.
fn read_whole(w: &Obj) -> Result<Whole, Refusal> {
    only(w, "a whole set", &["partitions"])?;
    Ok(Whole {
        partitions: string_list(w, "partitions")?,
    })
}

/// An operation's `from` that Java's record types as a relation (`Source.Relation`): the relation's name; any other
/// source is refused.
fn read_relation(o: &Obj) -> Result<Name, Refusal> {
    match read_source(object_field(o, "from")?)? {
        Source::Relation(name) => Ok(name),
        _ => Err(Refusal::illegal_argument(
            "an operation's from is a relation of the database (a table the batch is attached as)",
        )),
    }
}

fn kind(kind: &str) -> Result<Kind, Refusal> {
    match kind {
        "table" => Ok(Kind::Table),
        "view" => Ok(Kind::View),
        other => Err(Refusal::illegal_argument(format!(
            "a relation's kind is table or view, not {other}"
        ))),
    }
}

fn read_name(o: &Obj) -> Result<Name, Refusal> {
    only(o, "a relation's name", &["database", "schema", "name", "declared"])?;
    Ok(Name::new(
        string_or_null(o, "database")?,
        string_or_null(o, "schema")?,
        string(o, "name")?,
        bool_field(o, "declared")?,
    ))
}

fn read_source(o: &Obj) -> Result<Source, Refusal> {
    if o.get("file").is_some() {
        // a host's own file is read by a planned load (main's B3: Boundary.fileLoad), never by an operation naming its
        // path: its reader binds it (`hostFile`)
        return Err(Refusal::illegal_argument(
            "a host's file is read by a planned load (fileLoad), not an operation",
        ));
    }
    if o.get("query").is_some() {
        // a host hands an operation no SQL (main's final audit, 2026-11-12): a pull is planned
        return Err(Refusal::illegal_argument(
            "a query is planned from its pull (snapCopy, or a Pure query's plan), never handed to a host operation",
        ));
    }
    if o.get("relation").is_some() {
        only(o, "a source", &["relation"])?;
        return Ok(Source::Relation(read_name(object_field(o, "relation")?)?));
    }
    if o.get("hostFile").is_some() {
        only(o, "a source", &["hostFile"])?;
        let f = object_field(o, "hostFile")?;
        only(f, "a host's file", &["format"])?;
        let format = match string(f, "format")?.as_str() {
            "csv" => FileFormat::Csv,
            "csvText" => FileFormat::CsvText,
            "parquet" => FileFormat::Parquet,
            "json" => FileFormat::Json,
            other => {
                return Err(Refusal::illegal_argument(format!(
                    "a file is read as csv, csvText, parquet or json, not {other}"
                )));
            }
        };
        return Ok(Source::HostFile { format });
    }
    if o.get("remote").is_some() {
        only(o, "a source", &["remote"])?;
        let r = object_field(o, "remote")?;
        only(r, "a remote file", &["location", "format"])?;
        let at = object_field(r, "location")?;
        let location = if at.get("url").is_some() {
            only(at, "a remote file's location", &["url"])?;
            Location::url(string(at, "url")?)?
        } else if at.get("variable").is_some() {
            only(at, "a remote file's location", &["variable"])?;
            Location::variable(string(at, "variable")?)?
        } else {
            return Err(Refusal::illegal_argument(
                "a remote file's location is a url or a variable",
            ));
        };
        let format = match string(r, "format")?.as_str() {
            "csv" => RemoteFormat::Csv,
            "parquet" => RemoteFormat::Parquet,
            "iceberg" => RemoteFormat::Iceberg,
            other => {
                return Err(Refusal::illegal_argument(format!(
                    "a remote file is csv, parquet or iceberg, not {other}"
                )));
            }
        };
        return Ok(Source::Remote { location, format });
    }
    Err(Refusal::illegal_argument(
        "a source is a relation, a host's file or a remote file",
    ))
}

/// A copy's columns as its source's catalog answers them (main's `convert`); none when absent.
fn convert(o: &Obj) -> Result<Vec<CatalogColumn>, Refusal> {
    let Some(convert) = o.get("convert") else {
        return Ok(Vec::new());
    };
    let Node::Arr(items) = convert else {
        return Err(Refusal::illegal_argument(
            "a relation's convert is an array of catalog columns",
        ));
    };
    items
        .iter()
        .map(|n| {
            let c = object(n, "a catalog column")?;
            only(
                c,
                "a catalog column",
                &["name", "dataType", "logicalType", "precision", "scale", "notNull"],
            )?;
            Ok(CatalogColumn {
                name: string(c, "name")?,
                data_type: string(c, "dataType")?,
                logical_type: string_or_null(c, "logicalType")?,
                precision: int_or_null(c, "precision")?,
                scale: int_or_null(c, "scale")?,
                not_null: bool_field(c, "notNull")?,
            })
        })
        .collect()
}

/// A synthesized table's formulas (RustDialectJson's `_type`-tagged objects), each record's checks with it.
fn formulas(o: &Obj) -> Result<Vec<Formula>, Refusal> {
    let Some(Node::Arr(items)) = o.get("columns") else {
        return Err(Refusal::illegal_argument(
            "a synthesized table's columns are an array of formulas",
        ));
    };
    items
        .iter()
        .map(|n| {
            let f = object(n, "a formula")?;
            let column = string(f, "column")?;
            Ok(match string(f, "_type")?.as_str() {
                "cycle" => {
                    only(f, "a cycle", &["_type", "column", "values", "every"])?;
                    let Some(Node::Arr(values)) = f.get("values") else {
                        return Err(Refusal::illegal_argument("a cycle's values are an array"));
                    };
                    let values = values
                        .iter()
                        .map(|v| {
                            let l = object(v, "a cycle's value")?;
                            only(l, "a cycle's value", &["text", "number"])?;
                            Ok(Literal {
                                text: string(l, "text")?,
                                number: bool_field(l, "number")?,
                            })
                        })
                        .collect::<Result<Vec<_>, Refusal>>()?;
                    if values.is_empty() {
                        return Err(Refusal::illegal_argument(format!("a cycle of no value for {column}")));
                    }
                    Formula::Cycle {
                        column,
                        values,
                        every: long(f, "every")?,
                    }
                }
                "numbered" => {
                    only(f, "a numbered formula", &["_type", "column", "prefix", "k", "every"])?;
                    Formula::Numbered {
                        column,
                        prefix: string(f, "prefix")?,
                        k: int(f, "k")?,
                        every: long(f, "every")?,
                    }
                }
                "spread" => {
                    only(f, "a spread", &["_type", "column", "lo", "hi", "scale", "multiplier"])?;
                    Formula::Spread {
                        column,
                        lo: string(f, "lo")?,
                        hi: string(f, "hi")?,
                        scale: int(f, "scale")?,
                        multiplier: long(f, "multiplier")?,
                    }
                }
                "days" => {
                    only(
                        f,
                        "a days formula",
                        &["_type", "column", "from", "to", "seconds", "multiplier"],
                    )?;
                    Formula::Days {
                        column,
                        from: string(f, "from")?,
                        to: string(f, "to")?,
                        seconds: bool_field(f, "seconds")?,
                        multiplier: long(f, "multiplier")?,
                    }
                }
                "alternate" => {
                    only(f, "an alternate formula", &["_type", "column", "every"])?;
                    Formula::Alternate {
                        column,
                        every: long(f, "every")?,
                    }
                }
                other => {
                    return Err(Refusal::illegal_argument(format!(
                        "a formula is a cycle, numbered, spread, days or alternate, not {other}"
                    )));
                }
            })
        })
        .collect()
}

fn read_columns(o: &Obj) -> Result<Vec<Column>, Refusal> {
    let Some(Node::Arr(items)) = o.get("columns") else {
        return Err(Refusal::illegal_argument("rows put in name their columns, an array"));
    };
    items
        .iter()
        .map(|n| {
            let c = object(n, "a column")?;
            only(c, "a column", &["target", "from"])?;
            Ok(Column {
                target: string(c, "target")?,
                from: string(c, "from")?,
            })
        })
        .collect()
}

fn string_list(o: &Obj, field: &str) -> Result<Vec<String>, Refusal> {
    let refused = || Refusal::illegal_argument(format!("an operation's {field} is an array of strings"));
    let Some(Node::Arr(items)) = o.get(field) else {
        return Err(refused());
    };
    items
        .iter()
        .map(|n| match n {
            Node::Str(s) => Ok(s.clone()),
            _ => Err(refused()),
        })
        .collect()
}

fn object<'a>(n: &'a Node, what: &str) -> Result<&'a Obj, Refusal> {
    match n {
        Node::Obj(o) => Ok(o),
        _ => Err(Refusal::illegal_argument(format!("{what} is a JSON object"))),
    }
}

fn object_field<'a>(o: &'a Obj, field: &str) -> Result<&'a Obj, Refusal> {
    match o.get(field) {
        None => Err(Refusal::illegal_argument(format!("an operation names no {field}"))),
        Some(n) => object(n, &format!("an operation's {field}")),
    }
}

fn string(o: &Obj, field: &str) -> Result<String, Refusal> {
    match o.get(field) {
        Some(Node::Str(s)) => Ok(s.clone()),
        _ => Err(Refusal::illegal_argument(format!("an operation's {field} is a string"))),
    }
}

fn string_or_null(o: &Obj, field: &str) -> Result<Option<String>, Refusal> {
    match o.get(field) {
        None | Some(Node::Null) => Ok(None),
        Some(_) => string(o, field).map(Some),
    }
}

fn bool_field(o: &Obj, field: &str) -> Result<bool, Refusal> {
    match o.get(field) {
        None => Ok(false),
        Some(Node::Bool(b)) => Ok(*b),
        Some(_) => Err(Refusal::illegal_argument(format!(
            "an operation's {field} is true or false"
        ))),
    }
}

/// A whole number of the JSON (an `int` or `long` of the record).
fn long(o: &Obj, field: &str) -> Result<i64, Refusal> {
    o.i64(field)
        .map_err(|_| Refusal::illegal_argument(format!("an operation's {field} is a whole number")))
}

fn int(o: &Obj, field: &str) -> Result<i32, Refusal> {
    i32::try_from(long(o, field)?)
        .map_err(|_| Refusal::illegal_argument(format!("an operation's {field} is a whole number")))
}

fn int_or_null(o: &Obj, field: &str) -> Result<Option<i32>, Refusal> {
    match o.get(field) {
        None | Some(Node::Null) => Ok(None),
        Some(_) => int(o, field).map(Some),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn op(json: &str) -> Result<HostOperation, Refusal> {
        read_operation(&lite_json::parse(json).expect("JSON"))
    }

    fn statements(json: &str) -> Vec<String> {
        DuckDbHostOperations
            .statements(&op(json).expect("an operation"))
            .expect("statements")
    }

    fn refused(json: &str) -> String {
        match op(json).and_then(|o| DuckDbHostOperations.statements(&o)) {
            Ok(s) => panic!("{json} answered {s:?}"),
            Err(r) => {
                assert_eq!(r.class, Refusal::ILLEGAL_ARGUMENT, "{r}");
                r.message
            }
        }
    }

    #[test]
    fn a_project_database_is_attached_used_and_detached() {
        let ops = DuckDbHostOperations;
        assert_eq!(ops.open_database("p\"1").unwrap(), ["ATTACH ':memory:' AS \"p\"\"1\""]);
        assert_eq!(ops.use_database("p1").unwrap(), ["USE \"p1\""]);
        assert_eq!(ops.close_database("p1").unwrap(), ["DETACH DATABASE IF EXISTS \"p1\""]);
    }

    #[test]
    fn relations_are_made_inserted_dropped_and_counted() {
        // main's HostOperationsTest.duckDbsNamedOperations at 4dfbb5b76, each operation as RustDialectJson writes it
        assert_eq!(
            statements(
                r#"{"op":"relation","kind":"table","target":{"database":null,"schema":null,"name":"pivot","declared":false},
                "replace":true,"convert":[],"from":{"hostFile":{"format":"csv"}}}"#
            ),
            ["CREATE OR REPLACE TABLE \"pivot\" AS SELECT * FROM read_csv(?, AUTO_DETECT=TRUE, HEADER=TRUE)"]
        );
        // a copy names its columns' catalog: the conversions DuckDB's copy asks, its select list DuckDB's
        assert_eq!(
            statements(
                r#"{"op":"relation","kind":"table","target":{"name":"pivot"},"replace":true,"convert":[
                {"name":"id","dataType":"BIGINT","logicalType":"BIGINT","precision":null,"scale":null,"notNull":false},
                {"name":"at","dataType":"TIMESTAMP WITH TIME ZONE","logicalType":"TIMESTAMP WITH TIME ZONE","notNull":false},
                {"name":"big","dataType":"UBIGINT","logicalType":"UBIGINT","notNull":false},
                {"name":"u","dataType":"UUID","logicalType":"UUID","notNull":false}],
                "from":{"relation":{"name":"pivot"}}}"#
            ),
            [
                "CREATE OR REPLACE TABLE \"pivot\" AS SELECT * REPLACE (CAST(timezone('UTC', \"at\") AS TIMESTAMP) AS \
                 \"at\", CAST(\"big\" AS DECIMAL(20,0)) AS \"big\") FROM \"pivot\""
            ]
        );
        assert_eq!(
            statements(
                r#"{"op":"relation","kind":"view","target":{"name":"r"},"replace":true,"convert":[],
                "from":{"remote":{"location":{"url":"s3://b/t"},"format":"iceberg"}}}"#
            ),
            ["CREATE OR REPLACE VIEW \"r\" AS SELECT * FROM iceberg_scan('s3://b/t')"]
        );
        // the variable the dialect names for the value the host holds: the hex of the name's bytes
        assert_eq!(
            variable("datacube_url_r").unwrap(),
            "lite_url_64617461637562655f75726c5f72"
        );
        assert_eq!(
            statements(
                r#"{"op":"relation","kind":"view","target":{"name":"r"},"replace":true,"convert":[],
                "from":{"remote":{"location":{"variable":"datacube_url_r"},"format":"parquet"}}}"#
            ),
            [
                "CREATE OR REPLACE VIEW \"r\" AS SELECT * FROM read_parquet(getvariable('lite_url_64617461637562655f75726c5f72'))"
            ]
        );
        assert_eq!(
            statements(r#"{"op":"setVariable","held":"datacube_url_r"}"#),
            ["SET VARIABLE lite_url_64617461637562655f75726c5f72 = ?"]
        );
        assert_eq!(
            statements(r#"{"op":"resetVariable","held":"datacube_url_r"}"#),
            ["RESET VARIABLE lite_url_64617461637562655f75726c5f72"]
        );
        assert_eq!(
            statements(
                r#"{"op":"insert","target":{"schema":"PARTY","name":"PARTY","declared":true},
                "columns":[{"target":"ID","from":"ID"},{"target":"NAME","from":"first name"},{"target":"order","from":"order"}],
                "from":{"hostFile":{"format":"csvText"}}}"#
            ),
            [
                "INSERT INTO PARTY.PARTY (ID, NAME, \"order\") SELECT \"ID\", \"first name\", \"order\" FROM \
                 read_csv(?, header = true, all_varchar = true)"
            ]
        );
        assert_eq!(
            statements(r#"{"op":"count","from":{"relation":{"schema":"default","name":"T","declared":true}}}"#),
            ["SELECT count(*) AS n FROM T"]
        );
        assert_eq!(
            statements(r#"{"op":"drop","kind":"view","target":{"schema":"main","name":"x"}}"#),
            ["DROP VIEW IF EXISTS \"main\".\"x\""]
        );
        assert_eq!(
            statements(r#"{"op":"schema","database":null,"name":"s"}"#),
            ["CREATE SCHEMA IF NOT EXISTS \"s\""]
        );
        assert_eq!(
            statements(r#"{"op":"dropSchema","database":"d","name":"s"}"#),
            ["DROP SCHEMA IF EXISTS \"d\".\"s\""]
        );
        assert_eq!(
            statements(r#"{"op":"count","from":{"hostFile":{"format":"parquet"}}}"#),
            ["SELECT count(*) AS n FROM read_parquet(?)"]
        );
        assert_eq!(
            statements(r#"{"op":"count","from":{"hostFile":{"format":"json"}}}"#),
            ["SELECT count(*) AS n FROM read_json(?, auto_detect=true)"]
        );
        assert_eq!(
            statements(r#"{"op":"count","from":{"remote":{"location":{"url":"u"},"format":"csv"}}}"#),
            ["SELECT count(*) AS n FROM read_csv_auto('u')"]
        );
    }

    #[test]
    fn a_synthesized_tables_rows_are_the_databases_formulas() {
        // main's DuckDbHostOperations.formula: each column a formula of range(count)'s i
        assert_eq!(
            statements(
                r#"{"op":"synthesize","target":{"name":"t"},"count":3,"columns":[
                {"_type":"cycle","column":"c","values":[{"text":"a'","number":false},{"text":"7","number":true}],"every":1},
                {"_type":"numbered","column":"n","prefix":"P","k":4,"every":2},
                {"_type":"spread","column":"s","lo":"1.5","hi":"9.25","scale":2,"multiplier":48271},
                {"_type":"days","column":"d","from":"2024-01-01","to":"2024-12-31","seconds":false,"multiplier":16807},
                {"_type":"days","column":"ts","from":"2024-01-01","to":"2024-01-02","seconds":true,"multiplier":7},
                {"_type":"alternate","column":"b","every":8}]}"#
            ),
            [
                "INSERT INTO \"t\" (c, n, s, d, ts, b) SELECT (['a''', 7])[(i % 2) + 1], 'P' || CAST(((i // 2) % 4) + 1 \
                 AS VARCHAR), (1.5 + (((i * 48271) % 2147483647) % (CAST(round((9.25 - 1.5) / 0.01) AS BIGINT) + 1)) * \
                 0.01), (DATE '2024-01-01' + CAST(((i * 16807) % 2147483647) % (DATE '2024-12-31' - DATE '2024-01-01' + \
                 1) AS INTEGER)), (CAST(DATE '2024-01-01' AS TIMESTAMP) + to_seconds(((i * 7) % 2147483647) % ((DATE \
                 '2024-01-02' - DATE '2024-01-01' + 1) * 86400))), (((i // 8) % 2) = 0) FROM range(3) AS t(i)"
            ]
        );
        assert_eq!(step(0), "1");
        assert_eq!(step(3), "0.001");
        assert_eq!(step(-2), "100");
        assert_eq!(
            refused(r#"{"op":"synthesize","target":{"name":"t"},"count":4294967297,"columns":[]}"#),
            "a synthesized table's row count is 4294967297, not 0 to 4294967296"
        );
        assert_eq!(
            refused(
                r#"{"op":"synthesize","target":{"name":"t"},"count":1,"columns":[{"_type":"cycle","column":"c","values":[],"every":1}]}"#
            ),
            "a cycle of no value for c"
        );
    }

    #[test]
    fn secrets_extensions_settings_and_transactions() {
        // credentials by name (main's B3): every value bound, the statement holding none
        assert_eq!(
            statements(r#"{"op":"secret","name":"datacube_s3_t","scope":"s3://b/","fields":["KEY_ID","USE_SSL"]}"#),
            ["CREATE OR REPLACE TEMPORARY SECRET \"datacube_s3_t\" (TYPE S3, KEY_ID ?, USE_SSL ?, SCOPE ?)"]
        );
        assert!(statements(r#"{"op":"secret","name":"s","scope":"x","fields":[]}"#).is_empty());
        assert_eq!(
            refused(r#"{"op":"secret","name":"s","scope":"x","fields":["PASSWORD"]}"#),
            "a secret's credential is one of [ENDPOINT, KEY_ID, REGION, SECRET, SESSION_TOKEN, URL_STYLE, USE_SSL], not \
             PASSWORD"
        );
        assert_eq!(
            refused(r#"{"op":"secret","name":"s","scope":"x","fields":["KEY_ID","KEY_ID"]}"#),
            "a secret names each of its fields once: [KEY_ID, KEY_ID]"
        );
        assert_eq!(
            statements(r#"{"op":"dropSecret","name":"datacube_s3_t"}"#),
            ["DROP TEMPORARY SECRET IF EXISTS \"datacube_s3_t\""]
        );
        assert_eq!(
            statements(r#"{"op":"extensions","names":["httpfs","iceberg_2"]}"#),
            ["INSTALL httpfs", "LOAD httpfs", "INSTALL iceberg_2", "LOAD iceberg_2"]
        );
        assert!(statements(r#"{"op":"extensions","names":[]}"#).is_empty());
        assert_eq!(
            refused(r#"{"op":"extensions","names":["ok","Bad"]}"#),
            "an extension's name is a word of lower-case letters, digits and '_', not Bad"
        );
        assert_eq!(
            statements(r#"{"op":"extensionRepository","url":"https://x/'"}"#),
            [
                "SET custom_extension_repository = 'https://x/'''",
                "SET autoinstall_extension_repository = 'https://x/'''"
            ]
        );
        assert_eq!(
            statements(r#"{"op":"extensionDirectory","folder":"/e"}"#),
            [
                "SET extension_directory = '/e'",
                "SET custom_extension_repository = '/e'",
                "SET autoinstall_known_extensions = false"
            ]
        );
        assert_eq!(
            statements(r#"{"op":"fileSearchPath","folder":"/d"}"#),
            ["SET file_search_path = '/d'"]
        );
        assert_eq!(
            statements(r#"{"op":"transaction","step":"begin"}"#),
            ["BEGIN TRANSACTION"]
        );
        assert_eq!(statements(r#"{"op":"transaction","step":"commit"}"#), ["COMMIT"]);
        assert_eq!(statements(r#"{"op":"transaction","step":"rollback"}"#), ["ROLLBACK"]);
        assert_eq!(
            refused(r#"{"op":"transaction","step":"abort"}"#),
            "a transaction's step is begin, commit or rollback, not abort"
        );
    }

    #[test]
    fn catalog_questions() {
        assert_eq!(
            statements(r#"{"op":"nameTaken","name":"T'"}"#),
            [
                "SELECT (SELECT count(*) FROM duckdb_tables() WHERE database_name IN (current_database(), 'temp') AND \
                 lower(table_name) = lower('T''')) + (SELECT count(*) FROM duckdb_views() WHERE NOT internal AND \
                 database_name IN (current_database(), 'temp') AND lower(view_name) = lower('T''')) AS n"
            ]
        );
        assert_eq!(
            statements(r#"{"op":"relationExists","name":{"name":"t","schema":"default","declared":true}}"#),
            [
                "SELECT (SELECT count(*) FROM duckdb_tables() WHERE database_name = current_database() AND \
                 lower(schema_name) = lower('main') AND lower(table_name) = lower('t')) + (SELECT count(*) FROM \
                 duckdb_views() WHERE NOT internal AND database_name = current_database() AND lower(schema_name) = \
                 lower('main') AND lower(view_name) = lower('t')) AS n"
            ]
        );
        assert_eq!(
            statements(r#"{"op":"relationExists","name":{"database":"d","schema":"default","name":"t"}}"#),
            [
                "SELECT (SELECT count(*) FROM duckdb_tables() WHERE database_name = 'd' AND lower(schema_name) = \
                 lower('default') AND lower(table_name) = lower('t')) + (SELECT count(*) FROM duckdb_views() WHERE \
                 NOT internal AND database_name = 'd' AND lower(schema_name) = lower('default') AND \
                 lower(view_name) = lower('t')) AS n"
            ]
        );
        assert_eq!(
            statements(r#"{"op":"tablesIn","schema":"s"}"#),
            [
                "SELECT count(*) AS n FROM duckdb_tables() WHERE database_name = current_database() AND lower(schema_name) = lower('s')"
            ]
        );
        assert_eq!(
            statements(r#"{"op":"schemaExists","database":"d","schema":"s"}"#),
            [
                "SELECT count(*) AS n FROM duckdb_schemas() WHERE database_name = 'd' AND lower(schema_name) = lower('s')"
            ]
        );
        assert_eq!(
            statements(r#"{"op":"currentDatabase"}"#),
            ["SELECT current_database() AS name"]
        );
        assert_eq!(statements(r#"{"op":"platform"}"#), ["PRAGMA platform"]);
        assert_eq!(
            statements(r#"{"op":"icebergManifestLists","url":"u"}"#),
            ["SELECT manifest_list AS path FROM iceberg_snapshots('u')"]
        );
        assert_eq!(
            statements(r#"{"op":"icebergManifests","lists":["a","b'"]}"#),
            ["SELECT DISTINCT manifest_path AS path FROM read_avro(['a', 'b'''])"]
        );
        assert_eq!(
            statements(r#"{"op":"icebergDataFiles","url":"u"}"#),
            ["SELECT file_path AS path FROM iceberg_metadata('u')"]
        );
    }

    #[test]
    fn the_reader_refuses_as_mains_records_and_readers_do() {
        let cases = [
            (r#"[]"#, "an operation is a JSON object"),
            (r#"{}"#, "an operation's op is a string"),
            (
                r#"{"op":"nope"}"#,
                "a host's operation is not one this platform names: nope",
            ),
            (
                r#"{"op":"drop","kind":"index","target":{"name":"t"}}"#,
                "a relation's kind is table or view, not index",
            ),
            (r#"{"op":"drop","kind":"table"}"#, "an operation names no target"),
            (
                r#"{"op":"drop","kind":"table","target":[]}"#,
                "an operation's target is a JSON object",
            ),
            (
                r#"{"op":"drop","kind":"table","target":{"name":1}}"#,
                "an operation's name is a string",
            ),
            (
                r#"{"op":"drop","kind":"table","target":{"name":"t","declared":"yes"}}"#,
                "an operation's declared is true or false",
            ),
            // each operation closed over its keys; the keys that carried SQL refused by name (main's final audit)
            (
                r#"{"op":"drop","kind":"table","target":{"name":"t"},"x":1}"#,
                "a host's drop operation has no key x (names and fields only, never a value)",
            ),
            (
                r#"{"op":"drop","kind":"table","target":{"name":"t","alias":"a"}}"#,
                "a relation's name has no key alias (names and fields only, never a value)",
            ),
            (
                r#"{"op":"relation","kind":"table","target":{"name":"t"},"selectList":"a","from":{"relation":{"name":"u"}}}"#,
                "a host operation takes no SQL, and selectList is SQL: a copy's conversions are written by the platform \
                 from its columns' catalog (convert)",
            ),
            (
                r#"{"op":"relation","kind":"table","target":{"name":"t"},"convert":{},"from":{"relation":{"name":"u"}}}"#,
                "a relation's convert is an array of catalog columns",
            ),
            (
                r#"{"op":"count","from":{}}"#,
                "a source is a relation, a host's file or a remote file",
            ),
            (
                r#"{"op":"count","from":{"relation":null}}"#,
                "an operation's relation is a JSON object",
            ),
            (
                r#"{"op":"count","from":{"file":{"at":"a","format":"csv"}}}"#,
                "a host's file is read by a planned load (fileLoad), not an operation",
            ),
            (
                r#"{"op":"count","from":{"query":"SELECT 1"}}"#,
                "a query is planned from its pull (snapCopy, or a Pure query's plan), never handed to a host operation",
            ),
            (
                r#"{"op":"count","from":{"hostFile":{"format":"xml"}}}"#,
                "a file is read as csv, csvText, parquet or json, not xml",
            ),
            (
                r#"{"op":"count","from":{"remote":{"location":{"url":"a"},"format":"json"}}}"#,
                "a remote file is csv, parquet or iceberg, not json",
            ),
            (
                r#"{"op":"count","from":{"remote":{"location":{"url":"https://b/t.parquet?X-Amz-Signature=S"},"format":"parquet"}}}"#,
                "a URL with a query string carries its token: the host holds it, and the plan names it",
            ),
            (
                r#"{"op":"count","from":{"remote":{"location":{"url":"https://u:S@h/f.parquet"},"format":"parquet"}}}"#,
                "an address that names a user (user:password@host) carries a credential: the host holds its \
                 credentials by name, and the plan names none",
            ),
            (
                r#"{"op":"setVariable","held":"x = 1; DROP TABLE t"}"#,
                "a value a host holds is named by a word of letters, digits and '_', not x = 1; DROP TABLE t",
            ),
            (
                r#"{"op":"insert","target":{"name":"t"},"from":{"relation":{"name":"u"}}}"#,
                "rows put in name their columns, an array",
            ),
            (
                r#"{"op":"insert","target":{"name":"t"},"columns":[[]],"from":{"relation":{"name":"u"}}}"#,
                "a column is a JSON object",
            ),
            (
                r#"{"op":"secret","name":"s","scope":"x","fields":[1]}"#,
                "an operation's fields is an array of strings",
            ),
            (
                r#"{"op":"extensions","names":["a",1]}"#,
                "an operation's names is an array of strings",
            ),
            (
                r#"{"op":"icebergManifests"}"#,
                "an operation's lists is an array of strings",
            ),
        ];
        for (json, want) in cases {
            assert_eq!(refused(json), want, "{json}");
        }
    }

    #[test]
    fn a_database_without_host_operations_refuses_each_by_name() {
        let refused = Refused {
            database: "Postgres".to_owned(),
        };
        let r = refused.open_database("p").unwrap_err();
        assert_eq!(r.class, Refusal::DIALECT_CAPABILITY);
        assert_eq!(
            r.message,
            "a project's own database on Postgres is not built: only DuckDB makes one so far \
             (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md C5)"
        );
        assert_eq!(refused.use_database("p").unwrap_err(), r);
        assert_eq!(refused.close_database("p").unwrap_err(), r);
        assert_eq!(
            refused.statements(&HostOperation::Platform).unwrap_err().message,
            "a host's Platform on Postgres is not built (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md D5)"
        );
    }
}
