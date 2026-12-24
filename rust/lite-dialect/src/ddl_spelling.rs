// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `com.legend.sql.dialect.DdlSpelling` (main's, 2026-10-15): what every dialect's DDL type table shares -- a
//! sized or scaled type as the store declared it, the refusal of a type no DDL creates -- and THE engine
//! `dataTypeToSqlText` spelling (`engineText`), which the setup's engine-text DDL (`setup.Ddl`) and the metamodel
//! walk's native both read. The seam's `ddlSpelling.engineText` and `ddlSpelling.unspelled` answer the JVM's shadow of
//! the class (stage S, 2026-12-23, the coordinator's call 1: no Java of the SQL layer with logic on the swapped path).

use crate::refusal::Refusal;
use lite_sql::{ColumnKind, ColumnType};

/// A sized declared type as the store wrote it: `VARCHAR(20)` (Java's `sized`).
pub fn sized(kind: &str, size: i32) -> String {
    format!("{kind}({size})")
}

/// A scaled declared type as the store wrote it: `DECIMAL(10, 2)` (Java's `scaled`).
pub fn scaled(kind: &str, precision: i32, scale: i32) -> String {
    format!("{kind}({precision}, {scale})")
}

/// The words of the refusal of a declared column type no DDL can create (Java's `unspelled(kind).getMessage()`).
pub fn unspelled_message(kind: ColumnKind) -> String {
    format!("no DDL spelling for declared column type {kind}")
}

/// A declared column type no DDL can create (Java's `unspelled`: an `IllegalStateException`).
pub fn unspelled(kind: ColumnKind) -> Refusal {
    Refusal::illegal_state(unspelled_message(kind))
}

/// THE engine `dataTypeToSqlText` spelling (Java's `engineText`): where it differs from H2's DDL, Integer spells
/// `INT` and Other spells `OTHER`; Distinct, Array and Object are refused by name.
pub fn engine_text(t: &ColumnType) -> Result<String, Refusal> {
    Ok(match t {
        ColumnType::Plain { kind } => match kind {
            ColumnKind::Bigint => "BIGINT",
            ColumnKind::Smallint => "SMALLINT",
            ColumnKind::Tinyint => "TINYINT",
            ColumnKind::Integer => "INT",
            ColumnKind::Float => "FLOAT",
            ColumnKind::Double => "DOUBLE",
            ColumnKind::Real => "REAL",
            ColumnKind::Bit => "BIT",
            ColumnKind::Timestamp => "TIMESTAMP",
            ColumnKind::Date => "DATE",
            ColumnKind::Time => "TIME",
            ColumnKind::TimestampNs | ColumnKind::TimestampFinest => "TIMESTAMP_NS",
            ColumnKind::Json => "JSON",
            ColumnKind::Varchar => "VARCHAR",
            ColumnKind::Other => "OTHER",
            ColumnKind::Distinct | ColumnKind::Array | ColumnKind::Object => return Err(unspelled(*kind)),
        }
        .to_owned(),
        ColumnType::Sized { kind, size } => sized(kind, *size),
        ColumnType::Scaled { kind, precision, scale } => scaled(kind, *precision, *scale),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Java's table, row by row (main's `DdlSpelling.engineText`, `5947f98e7b`): every kind, in `values()` order.
    #[test]
    fn engine_text_spells_every_plain_kind_as_javas_table() {
        let expected = [
            ("BIGINT", Some("BIGINT")),
            ("SMALLINT", Some("SMALLINT")),
            ("TINYINT", Some("TINYINT")),
            ("INTEGER", Some("INT")),
            ("FLOAT", Some("FLOAT")),
            ("DOUBLE", Some("DOUBLE")),
            ("REAL", Some("REAL")),
            ("BIT", Some("BIT")),
            ("TIMESTAMP", Some("TIMESTAMP")),
            ("DATE", Some("DATE")),
            ("TIME", Some("TIME")),
            ("TIMESTAMP_NS", Some("TIMESTAMP_NS")),
            ("TIMESTAMP_FINEST", Some("TIMESTAMP_NS")),
            ("JSON", Some("JSON")),
            ("VARCHAR", Some("VARCHAR")),
            ("OTHER", Some("OTHER")),
            ("DISTINCT", None),
            ("ARRAY", None),
            ("OBJECT", None),
        ];
        assert_eq!(
            ColumnKind::ALL.len(),
            expected.len(),
            "a kind main added has no row here"
        );
        for (kind, (name, text)) in ColumnKind::ALL.iter().zip(expected) {
            assert_eq!(kind.as_str(), name);
            let got = engine_text(&ColumnType::Plain { kind: *kind });
            match text {
                Some(t) => assert_eq!(got.unwrap(), t, "{name}"),
                None => {
                    let r = got.unwrap_err();
                    assert_eq!(r.kind(), "ILLEGAL_STATE", "{name}");
                    assert_eq!(r.message, format!("no DDL spelling for declared column type {name}"));
                }
            }
        }
    }

    #[test]
    fn a_sized_and_a_scaled_type_are_written_as_the_store_declared_them() {
        let sized_type = ColumnType::Sized {
            kind: "VARCHAR".to_owned(),
            size: 20,
        };
        assert_eq!(engine_text(&sized_type).unwrap(), "VARCHAR(20)");
        let scaled_type = ColumnType::Scaled {
            kind: "DECIMAL".to_owned(),
            precision: 10,
            scale: 2,
        };
        assert_eq!(engine_text(&scaled_type).unwrap(), "DECIMAL(10, 2)");
        // an int's edges are written as Java's string concatenation writes them
        assert_eq!(sized("CHAR", i32::MIN), "CHAR(-2147483648)");
        assert_eq!(scaled("NUMERIC", i32::MAX, -1), "NUMERIC(2147483647, -1)");
    }
}
