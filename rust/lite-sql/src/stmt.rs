// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The statements a dialect renders beside its queries: Java's `SqlDdl` and `SqlDml`, and the declared column types
//! (`SqlDdl.ColumnType`) a stored read and a table source carry too.

use crate::mir::{NameQuoting, SqlExpr, SqlQuery};
use crate::names::ColumnKind;

/// Java's `SqlDdl.ColumnType`: a column's declared store type.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub enum ColumnType {
    Plain { kind: ColumnKind },
    Sized { kind: String, size: i32 },
    Scaled { kind: String, precision: i32, scale: i32 },
}

/// Java's `SqlDdl.Column`.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct DdlColumn {
    pub name: String,
    pub declared_quoted: bool,
    pub r#type: ColumnType,
    pub not_null: bool,
    pub primary_key: bool,
}

/// Java's `SqlDdl`.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub enum SqlDdl {
    /// `if_not_exists` (main's at `e1ec68ff6f`; stage R, step R3): the statement makes the table only where there
    /// is none (`IF NOT EXISTS`). The seam's codec writes it only when set: a read of none gives `false`.
    CreateTable {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
        columns: Vec<DdlColumn>,
        temporary: bool,
        if_not_exists: bool,
    },
    /// `temporary` (main's `b820ed841`, merged 2026-11-23): the table is a session's own, so the drop reaches no table
    /// of the database's where the session's is gone. The merged MirJson does not carry it: a read gives `false`.
    DropTable {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
        temporary: bool,
    },
    /// `if_not_exists` (main's `94bae0851c`, the setup-SQL build's part 1, merged at `2a35b99442`): a schema already
    /// there is no error -- the platform's own creation always, a statement read from a test's setup text as it was
    /// written. MirJson writes it only when false; a read without it is true (Java's two-argument constructor).
    CreateSchema {
        schema: String,
        quoted: bool,
        if_not_exists: bool,
    },
    DropSchema {
        schema: String,
        quoted: bool,
    },
}

/// Java's `SqlDml`. A `quoted_columns` is Java's `Set`, in its order.
#[derive(Debug, Clone, PartialEq, Hash)]
pub enum SqlDml {
    InsertValues {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
        columns: Vec<String>,
        quoted_columns: Vec<String>,
        rows: Vec<Vec<SqlExpr>>,
    },
    InsertFromTable {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
        columns: Vec<String>,
        quoted_columns: Vec<String>,
        source: String,
    },
    DeleteAll {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
    },
    CreateTempTableAs {
        table: String,
        query: SqlQuery,
        columns: Vec<String>,
        staged: bool,
    },
    /// `CREATE TABLE [schema.]table AS query` (Java's `SqlDml.CreateTableAs`, main's `8e28de26d`, merged 2026-11-23): a
    /// table of the host's own database holding a query's rows, its columns the query's; its names always delimited.
    CreateTableAs {
        schema: Option<String>,
        table: String,
        query: SqlQuery,
    },
    InsertSelect {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
        columns: Vec<String>,
        quoted_columns: Vec<String>,
        query: SqlQuery,
    },
    Update {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
        alias: String,
        stored_types: Vec<(String, ColumnType)>,
        assignments: Vec<Assignment>,
        r#where: Option<SqlExpr>,
    },
    DeleteWhere {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
        alias: String,
        stored_types: Vec<(String, ColumnType)>,
        r#where: Option<SqlExpr>,
    },
    Merge {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
        columns: Vec<String>,
        quoted_columns: Vec<String>,
        keys: Vec<String>,
        query: SqlQuery,
        alias: String,
        source_alias: String,
    },
    /// A CSV file's rows into a table (Java's `SqlDml.LoadCsv`, main's 2026-11-09): the statement names no file and
    /// holds no row; its first line a header, its cells text the database casts into the columns, positionally, each
    /// to its declared type (`types`, one per column: main's `3322efce2`); `delimiter` and `quote` the file's declared
    /// format (`eb5ff81fd`), `size_limit_megabytes` its limit (`b68870762`; all merged 2026-11-23). A dialect spells
    /// its database's own reader (`SqlDialect.csvLoad`).
    LoadCsv {
        schema: Option<String>,
        table: String,
        quoting: NameQuoting,
        columns: Vec<String>,
        quoted_columns: Vec<String>,
        types: Vec<ColumnType>,
        delimiter: char,
        quote: char,
        size_limit_megabytes: i32,
    },
}

/// Java's `SqlDml.Update.Assignment`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct Assignment {
    pub column: String,
    pub quoted: bool,
    pub value: SqlExpr,
}
