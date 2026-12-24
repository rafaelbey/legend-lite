// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The twins of main's `SelectMergeAliasTest`: a merged select drops a table column's alias only where the database
//! labels the column, as the dialect writes it, with the alias's own name (Java's `SelectMerge.namedAs`). As the Java
//! test does, each case takes the dialect's own `passes()`, picks its `SelectMerge` (a pass answers its Java class by
//! [`crate::rewriter::SqlRewriter::name`]) and runs that pass alone, by the plain deep rewrite, over a select of a table's `CODE` and
//! `code` read through a subselect.

use crate::rewriter::rewrite;
use crate::{AnsiSqlRenderer, ClickHouse, DuckDb, H2, Postgres, Snowflake, Sqlite, build};
use lite_sql::{Column, NameQuoting, Origin, Projection, SqlExpr, SqlQuery, SqlSelect, SqlSource, TypeFact};

/// `new SqlSource.Table("T", "t0", List.of(), false, Map.of(), NameQuoting.BARE)`.
fn t() -> SqlSource {
    SqlSource::Table {
        name: "T".to_owned(),
        alias: "t0".to_owned(),
        outputs: Vec::new(),
        call: false,
        stored_types: Vec::new(),
        quoting: NameQuoting::default(),
    }
}

/// `SqlExpr.Column.physical(table, name)` / `SqlExpr.Column.derived(table, name)`: untyped, the origin stamped.
fn col(table: &str, name: &str, origin: Origin) -> SqlExpr {
    SqlExpr::Column(Column {
        table: Some(table.to_owned()),
        name: name.to_owned(),
        r#type: TypeFact::Unknown,
        origin: Some(origin),
    })
}

/// `new SqlSelect.Projection(expr, name, null)`.
fn r#as(e: SqlExpr, name: &str) -> Projection {
    build::projection(e, Some(name.to_owned()), None).unwrap()
}

/// Java's `twoLevels()`: `SELECT _d.CODE AS CODE, _d.code AS code FROM (SELECT t0.CODE AS CODE, t0.code AS code FROM T
/// t0) _d`.
fn two_levels() -> SqlSelect {
    let inner = build::with_projections(
        build::star_of(t()).unwrap(),
        vec![
            r#as(col("t0", "CODE", Origin::Physical), "CODE"),
            r#as(col("t0", "code", Origin::Physical), "code"),
        ],
    )
    .unwrap();
    build::with_projections(
        build::star_of(build::subselect(build::query(inner), "_d", None)).unwrap(),
        vec![
            r#as(col("_d", "CODE", Origin::Derived), "CODE"),
            r#as(col("_d", "code", Origin::Derived), "code"),
        ],
    )
    .unwrap()
}

/// Java's `aliases(dialect)`: the one select the dialect's own `SelectMerge` makes of [`two_levels`], each column's
/// alias by its name, `(none)` where the alias was dropped.
fn aliases<D: AnsiSqlRenderer>(dialect: &D) -> Vec<(String, String)> {
    let mut merge = dialect
        .passes()
        .into_iter()
        .find(|p| p.name() == "SelectMerge")
        .unwrap_or_else(|| panic!("{} has no SelectMerge", std::any::type_name::<D>()));
    let out = rewrite(merge.as_mut(), build::query(two_levels()))
        .unwrap()
        .into_inner();
    let SqlQuery::Select(out) = out else {
        panic!("a select: {out:?}")
    };
    assert!(
        matches!(out.from, SqlSource::Table { .. }),
        "the two selects merged: {out:?}"
    );
    out.projections
        .iter()
        .map(|p| {
            let SqlExpr::Column(c) = &p.expr else {
                panic!("a column: {:?}", p.expr)
            };
            (c.name.clone(), p.alias.clone().unwrap_or_else(|| "(none)".to_owned()))
        })
        .collect()
}

fn pairs(code_upper: &str, code_lower: &str) -> Vec<(String, String)> {
    vec![
        ("CODE".to_owned(), code_upper.to_owned()),
        ("code".to_owned(), code_lower.to_owned()),
    ]
}

/// Twin of main's SelectMergeAliasTest.aDatabaseThatLabelsAColumnAsWrittenDropsBoth: DuckDB, SQLite and ClickHouse
/// label a bare column as written, so both aliases are dropped.
#[test]
fn a_database_that_labels_a_column_as_written_drops_both() {
    let none = pairs("(none)", "(none)");
    assert_eq!(aliases(&DuckDb::new()), none, "DuckDb");
    assert_eq!(aliases(&Sqlite::new()), none, "SQLite");
    assert_eq!(aliases(&ClickHouse::new()), none, "ClickHouse");
}

/// Twin of main's SelectMergeAliasTest.postgresKeepsTheAliasOfANameItFoldsToLowerCase.
#[test]
fn postgres_keeps_the_alias_of_a_name_it_folds_to_lower_case() {
    assert_eq!(aliases(&Postgres::new()), pairs("CODE", "(none)"));
}

/// Twin of main's SelectMergeAliasTest.snowflakeKeepsTheAliasOfANameItFoldsToUpperCase.
#[test]
fn snowflake_keeps_the_alias_of_a_name_it_folds_to_upper_case() {
    assert_eq!(aliases(&Snowflake::new()), pairs("(none)", "code"));
}

/// Twin of main's SelectMergeAliasTest.h2KeepsTheAliasOfANameItFoldsToUpperCase.
#[test]
fn h2_keeps_the_alias_of_a_name_it_folds_to_upper_case() {
    assert_eq!(aliases(&H2::new()), pairs("(none)", "code"));
}
