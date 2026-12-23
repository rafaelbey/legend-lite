// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The twin of main's `StoredReadsTest.aStatementOverNoReadColumnIsReturnedAsItCame`: the stored-reads pass on its
//! own, asked by a dialect's own `readsStored`, over a statement none of whose columns the dialect reads.

use crate::passes::StoredReads;
use crate::rewriter::SqlRewriter;
use crate::{AnsiSqlRenderer, DuckDb, Postgres, build};
use lite_sql::{ColumnKind, ColumnType, NameQuoting, Origin, OutputCol, Scalar, SqlExpr, SqlQuery, SqlSource, SqlType};

/// Java's `ID`: `new OutputCol("ID", INTEGER, false, PHYSICAL)`.
fn id() -> OutputCol {
    OutputCol {
        name: "ID".to_owned(),
        r#type: SqlType::Scalar(Scalar::Integer),
        nullable: false,
        origin: Origin::Physical,
    }
}

/// Java's `V`: `new OutputCol("V", VARCHAR, true, PHYSICAL)`.
fn v() -> OutputCol {
    OutputCol {
        name: "V".to_owned(),
        r#type: SqlType::Scalar(Scalar::Varchar),
        nullable: true,
        origin: Origin::Physical,
    }
}

/// Java's `table(stored)`: `new SqlSource.Table("T", "t0", List.of(ID, V), false, stored, NameQuoting.BARE)`.
fn table(stored: Vec<(String, ColumnType)>) -> SqlSource {
    SqlSource::Table {
        name: "T".to_owned(),
        alias: "t0".to_owned(),
        outputs: vec![id(), v()],
        call: false,
        stored_types: stored,
        quoting: NameQuoting::default(),
    }
}

/// Java's `selectV(t)`: the eleven-argument constructor, `SELECT t0.V FROM t`, the projection of `Column.of("t0", V)`
/// with no alias and no slot, the outputs `[V]`.
fn select_v(t: SqlSource) -> SqlQuery {
    let p = build::projection(SqlExpr::Column(build::column_of(Some("t0"), &v())), None, None).unwrap();
    build::query(build::select_of(vec![p], t, vec![v()]).unwrap())
}

/// Twin of main's StoredReadsTest.aStatementOverNoReadColumnIsReturnedAsItCame: a table stamped `{ID: INTEGER, V:
/// INTEGER}` through DuckDB's `readsStored`, and an unstamped table through Postgres's -- no column is read, so the
/// pass returns the statement as it came. Java holds the same object (`assertSame`); the Rust pass takes the statement
/// by value and hands back an owned one ([`SqlRewriter::rewrite_root`] answers no changed-or-not mark), so the twin
/// holds the tree equal to the one that went in, and each scanned type to be one the dialect does not read.
#[test]
fn a_statement_over_no_read_column_is_returned_as_it_came() {
    let int = || ColumnType::Plain {
        kind: ColumnKind::Integer,
    };
    assert!(!<DuckDb as AnsiSqlRenderer>::reads_stored(&int()));
    let q = select_v(table(vec![("ID".to_owned(), int()), ("V".to_owned(), int())]));
    let out = StoredReads::new(<DuckDb as AnsiSqlRenderer>::reads_stored)
        .rewrite_root(q.clone())
        .unwrap();
    assert_eq!(out, q);

    let unstamped = select_v(table(Vec::new()));
    let out = StoredReads::new(<Postgres as AnsiSqlRenderer>::reads_stored)
        .rewrite_root(unstamped.clone())
        .unwrap();
    assert_eq!(out, unstamped);
}
