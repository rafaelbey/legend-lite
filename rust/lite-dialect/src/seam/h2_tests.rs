// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Every op of the seam through [`dispatch`] for H2, each answer held to what Java's `SqlDialect` answers for it
//! (`H2.java`'s overrides, `AnsiSqlRenderer`'s implementations, the interface's defaults naming the dialect; H2Modern
//! went with main's 2026-11-05, merged 2026-11-10). The golden oracles hold the renders (`tests/dialect_differential.rs`).

use super::*;

const H2: &str = r#"{"dialect":"H2","server":null}"#;

fn ok(spec: &str, op: &str, args: &str) -> String {
    dispatch(spec, op, args).unwrap_or_else(|r| panic!("{spec} {op} {args}: {r}"))
}

fn refused(spec: &str, op: &str, args: &str) -> Refusal {
    match dispatch(spec, op, args) {
        Ok(answer) => panic!("{spec} {op} {args} answered {answer}"),
        Err(r) => r,
    }
}

fn wrap(key: &str, mir: &str) -> String {
    format!("{{\"{key}\":{mir}}}")
}

/// H2's facts, before `inMemoryPath`.
const SHARED_FACTS: &str =
    r#"{"relational":true,"inProcess":true,"dropsStagedTablesWithTheirTransaction":true,"needsStaticPivot":true"#;

/// H2's facts, from `inMemoryPath` on.
const SHARED_TAIL: &str = r#","inMemoryPath":null,"scriptAbort":null,"sessionSetup":["SET NON_KEYWORDS ANY,ASYMMETRIC,AUTHORIZATION,CAST,CURRENT_PATH,CURRENT_ROLE,DAY,DEFAULT,ELSE,END,HOUR,KEY,MINUTE,MONTH,SECOND,SESSION_USER,SET,SOME,SYMMETRIC,SYSTEM_USER,TO,UESCAPE,USER,VALUE,WHEN,YEAR,OVER"],"keysSnapshot":"REPEATABLE_READ","resultColumnLimit":16384,"verdictSavepoint":null,"fusedStatementBudget":2147483647,"timestampColumnDigits":6,"raiseReadBack":null,"databaseSettings":{"required":[{"name":"MODE","value":"REGULAR"},{"name":"DEFAULT_NULL_ORDERING","value":"LOW"}],"readBack":"SELECT R.SETTING || '=' || COALESCE(S.SETTING_VALUE, '(not reported)') FROM (VALUES ('MODE', 'REGULAR'), ('DEFAULT_NULL_ORDERING', 'LOW')) AS R(SETTING, REQUIRED) LEFT JOIN INFORMATION_SCHEMA.SETTINGS S ON S.SETTING_NAME = R.SETTING WHERE S.SETTING_VALUE IS NULL OR S.SETTING_VALUE <> R.REQUIRED ORDER BY R.SETTING"},"writesEachReadOfAWithAgain":false,"stagesSharedRelations":false,"testSessionSetup":[],"floatLiteralKind":"DOUBLE","fusedMembers":2147483647}"#;

#[test]
fn facts_are_h2s() {
    assert_eq!(ok(H2, "facts", "{}"), format!("{SHARED_FACTS}{SHARED_TAIL}"));
    // H2Modern is no dialect the seam opens: main deleted it on 2026-11-05 (merged 2026-11-10)
    assert_eq!(
        refused(r#"{"dialect":"H2Modern","server":null}"#, "facts", "{}").class,
        Refusal::ILLEGAL_ARGUMENT
    );
}

/// A select over raw SQL (`query.render`).
const RAW_SELECT: &str = r#"{"_type":"select","projections":[],"distinct":false,"from":{"_type":"rawSql","sql":"select 3 as V","alias":"_p","outputs":[],"writtenFor":"H2"},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":0,"offset":null,"outputs":[]}"#;

/// A select of one typed plan parameter (`query.renderStatement`).
const PARAM_SELECT: &str = r##"{"_type":"select","projections":[{"expr":{"_type":"planParam","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"TIMESTAMP"},"nullable":false},"name":"#at","kind":"OTHER","optional":false,"enumMapFn":null,"declared":null},"alias":"value","out":{"name":"value","type":{"_type":"scalar","name":"TIMESTAMP"},"nullable":false,"origin":"DERIVED"}}],"distinct":false,"from":{"_type":"dual"},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[{"name":"value","type":{"_type":"scalar","name":"TIMESTAMP"},"nullable":false,"origin":"DERIVED"}]}"##;

/// A select of a parameter of a declared kind, a Number (`query.renderStatement`; main's P4, 4793298ba).
const DECLARED_SELECT: &str = r#"{"_type":"select","projections":[{"expr":{"_type":"planParam","type":{"_type":"unknown"},"name":"n","kind":"OTHER","optional":false,"enumMapFn":null,"declared":"NUMBER"},"alias":"x","out":null}],"distinct":false,"from":{"_type":"dual"},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[]}"#;

#[test]
fn queries_render_as_h2_writes_them() {
    // every alias quoted; raw text written for the engine's H2 is H2's own
    assert_eq!(
        ok(H2, "query.render", &wrap("query", RAW_SELECT)),
        r#""SELECT *\nFROM (select 3 as V) AS \"_p\"\nLIMIT 0""#
    );
    assert_eq!(
        ok(H2, "query.renderInline", &wrap("query", RAW_SELECT)),
        r#""SELECT * FROM (select 3 as V) AS \"_p\" LIMIT 0""#
    );
    // a typed placeholder is cast to its type, a date-time to the nanosecond
    assert_eq!(
        ok(H2, "query.renderStatement", &wrap("query", PARAM_SELECT)),
        r##"{"sql":"SELECT CAST(? AS TIMESTAMP(9)) AS \"value\"","binds":[{"parameter":"#at","binding":{"_type":"one","nullType":"TIMESTAMP","asText":null}}],"regions":[],"sites":[]}"##
    );
    // one of a declared kind: cast to its declared kind's fixed type, a Number H2's DECFLOAT (main's P4)
    assert_eq!(
        ok(H2, "query.renderStatement", &wrap("query", DECLARED_SELECT)),
        r#"{"sql":"SELECT CAST(? AS DECFLOAT) AS \"x\"","binds":[{"parameter":"n","binding":{"_type":"one","nullType":"DECIMAL","asText":null}}],"regions":[],"sites":[]}"#
    );
    let r = refused(H2, "query.render", &wrap("query", PARAM_SELECT));
    assert_eq!(r.class, Refusal::ILLEGAL_STATE);
    assert!(
        r.message
            .starts_with("a statement with bound parameters [Bind[parameter=#at"),
        "{}",
        r.message
    );
}

const CREATE_TABLE: &str = r#"{"_type":"createTable","schema":"S","table":"T","quoting":{"schema":false,"table":false},"columns":[{"name":"ID","declaredQuoted":false,"type":{"_type":"plain","kind":"TIME"},"notNull":true,"primaryKey":true},{"name":"value","declaredQuoted":true,"type":{"_type":"scaled","kind":"DECIMAL","precision":10,"scale":2},"notNull":false,"primaryKey":false}],"temporary":false}"#;

const INSERT_VALUES: &str = r#"{"_type":"insertValues","schema":null,"table":"T","quoting":{"schema":false,"table":false},"columns":["ID"],"quotedColumns":[],"rows":[[{"_type":"stringLit","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"VARCHAR"},"nullable":false},"value":"2"}]]}"#;

#[test]
fn ddl_and_dml_render_and_a_session_table_is_its_table_then_its_rows() {
    let create = r#""Create Table S.T(ID TIME(9) NOT NULL, \"value\" DECIMAL(10, 2) NULL, PRIMARY KEY(ID));""#;
    assert_eq!(ok(H2, "ddl.render", &wrap("ddl", CREATE_TABLE)), create);
    assert_eq!(
        ok(H2, "dml.render", &wrap("dml", INSERT_VALUES)),
        r#""INSERT INTO T (ID) VALUES ('2');""#
    );
    let unspelled = CREATE_TABLE.replace(r#""kind":"TIME""#, r#""kind":"ARRAY""#);
    let r = refused(H2, "ddl.render", &wrap("ddl", &unspelled));
    assert_eq!(
        (r.class, r.message.as_str()),
        (Refusal::ILLEGAL_STATE, "no DDL spelling for declared column type ARRAY")
    );
}

#[test]
fn names_are_spelled_by_h2s_rules() {
    {
        let spec = H2;
        let physical = |name: &str| {
            ok(
                spec,
                "physicalName",
                &format!(r#"{{"name":{}}}"#, to_compact(&Node::Str(name.into()))),
            )
        };
        // bare unless it is no plain word, or a reserved one (the engine's list and `right`); `$` is plain
        assert_eq!(physical("Orders"), r#""Orders""#);
        assert_eq!(physical("a$b"), r#""a$b""#);
        assert_eq!(physical("order"), r#""\"order\"""#);
        assert_eq!(physical("RIGHT"), r#""\"RIGHT\"""#);
        assert_eq!(physical("_rowid_"), r#""\"_rowid_\"""#);
        assert_eq!(physical("a b"), r#""\"a b\"""#);
        assert_eq!(physical("1a"), r#""\"1a\"""#);
        // a pre-quoted name is its own spelling
        assert_eq!(physical("\"date\""), r#""\"date\"""#);
        assert_eq!(
            ok(spec, "storedName", r#"{"name":"Orders","declaredQuoted":true}"#),
            r#""\"Orders\"""#
        );
        assert_eq!(
            ok(spec, "storedName", r#"{"name":"select","declaredQuoted":false}"#),
            r#""\"select\"""#
        );
        // the DDL's identifier rule: bare unless needed (no `$`), a declared-quoted one delimited
        assert_eq!(
            ok(spec, "insertColumnName", r#"{"name":"id","declaredQuoted":false}"#),
            r#""id""#
        );
        assert_eq!(
            ok(spec, "insertColumnName", r#"{"name":"a$b","declaredQuoted":false}"#),
            r#""\"a$b\"""#
        );
        assert_eq!(
            ok(spec, "insertColumnName", r#"{"name":"Amt","declaredQuoted":true}"#),
            r#""\"Amt\"""#
        );
    }
}

#[test]
fn the_engines_h2_text_is_h2s_own() {
    {
        let spec = H2;
        let text = r#""insert into T (id, name) values (1, CURRENT_TIMESTAMP())""#;
        assert_eq!(ok(spec, "fromEngineText", &format!(r#"{{"statement":{text}}}"#)), text);
        assert_eq!(
            ok(spec, "raw", r#"{"statement":"create schema S","writtenFor":"H2"}"#),
            r#""create schema S""#
        );
        assert_eq!(
            ok(spec, "raw", r#"{"statement":"create schema S","writtenFor":null}"#),
            r#""create schema S""#
        );
    }
}

#[test]
fn wire_names_and_scripts_are_the_interfaces_defaults() {
    assert_eq!(
        ok(H2, "wireTypeName", r#"{"driverTypeName":"CHARACTER VARYING"}"#),
        r#""VARCHAR""#
    );
    assert_eq!(
        ok(H2, "typingWireName", r#"{"driverTypeName":"INTEGER"}"#),
        r#""INTEGER""#
    );
    assert_eq!(
        ok(
            H2,
            "deliversOwn",
            r#"{"label":{"_type":"scalar","name":"BIGINT"},"wire":"BIGINT"}"#
        ),
        "false"
    );
    assert_eq!(
        ok(
            H2,
            "script",
            r#"{"statements":["CREATE TABLE a(x INT)","INSERT INTO a VALUES (1)"]}"#
        ),
        r#""CREATE TABLE a(x INT);\nINSERT INTO a VALUES (1);""#
    );
    assert_eq!(ok(H2, "script", r#"{"statements":[]}"#), r#"";""#);
}

fn column(data_type: &str) -> String {
    format!(
        r#"{{"column":{{"name":"c","dataType":"{data_type}","logicalType":null,"precision":null,"scale":null,"notNull":true}}}}"#
    )
}

#[test]
fn the_catalog_and_the_host_are_the_interfaces_refusals_naming_the_dialect() {
    for (spec, name) in [(H2, "H2")] {
        let r = refused(spec, "catalogType", &column("INTEGER"));
        assert_eq!(
            (r.class, r.message),
            (
                Refusal::DIALECT_CAPABILITY,
                format!("reading this database's catalog type 'INTEGER' is not implemented for {name}")
            )
        );
        let r = refused(spec, "catalogColumnsQuery", r#"{"schema":"s","table":"t"}"#);
        assert_eq!(
            (r.class, r.message),
            (
                Refusal::UNSUPPORTED_OPERATION,
                format!("the platform asks no catalog question of {name}")
            )
        );
        let r = refused(spec, "bareNameReaches", r#"{"catalogName":"T"}"#);
        assert_eq!(
            r.message,
            format!("reading this database's catalog names is not implemented for {name}")
        );
        assert_eq!(ok(spec, "copySelectList", r#"{"conversions":[]}"#), r#""*""#);
        let r = refused(spec, "copySelectList", r#"{"conversions":[{"column":"a","sql":"b"}]}"#);
        assert_eq!(
            r.message,
            format!("a copy that converts columns in its star select is not implemented for {name}")
        );
        for op in ["host.openDatabase", "host.useDatabase", "host.closeDatabase"] {
            let r = refused(spec, op, r#"{"name":"p1"}"#);
            assert_eq!(
                (r.class, r.message),
                (
                    Refusal::DIALECT_CAPABILITY,
                    format!(
                        "a project's own database on {name} is not built: only DuckDB makes one so far \
                         (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md C5)"
                    )
                )
            );
        }
        let r = refused(spec, "host.statements", r#"{"operation":{"op":"platform"}}"#);
        assert_eq!(
            r.message,
            format!("a host's Platform on {name} is not built (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md D5)")
        );
        // DuckDB's own ops are DuckDB's
        let r = refused(spec, "duckdb.tables", "{}");
        assert_eq!(
            (r.class, r.message),
            (
                Refusal::ILLEGAL_ARGUMENT,
                format!("'duckdb.tables' is DuckDb's op, not {name}'s")
            )
        );
        let r = refused(
            spec,
            "duckdb.readsStored",
            r#"{"type":{"_type":"plain","kind":"OTHER"}}"#,
        );
        assert_eq!(r.message, format!("'duckdb.readsStored' is DuckDb's op, not {name}'s"));
    }
}

#[test]
fn the_seam_opens_the_h2_family_and_names_every_dialect_it_answers() {
    let r = dispatch(r#"{"dialect":"Oracle"}"#, "facts", "{}").unwrap_err();
    assert_eq!(
        r.message,
        "unknown dialect 'Oracle': Rust answers DuckDb, H2, EngineStyleH2, EngineStyleDB2, \
         EngineStyleComposite, Postgres, SQLite, Trino, Databricks, ClickHouse, BigQuery, Snowflake, MariaDb, MySql, \
         MongoDb"
    );
    // the engine's scan order is the edge's DuckDB's switch: off on H2 as anywhere (read as a boolean), on refused by
    // name (main's PureText.DuckDb alone reads it; 2026-11-30, the upstream style)
    assert_eq!(
        dispatch(r#"{"dialect":"H2","engineScanOrder":false}"#, "facts", "{}").unwrap(),
        ok(H2, "facts", "{}")
    );
    assert_eq!(
        dispatch(r#"{"dialect":"H2","engineScanOrder":true}"#, "facts", "{}")
            .unwrap_err()
            .message,
        "engineScanOrder (legend.exec.engineScanOrder, legend-engine's scan order) is the edge's DuckDB's, in the \
         upstream style (main's PureText.DuckDb alone reads it), not H2's"
    );
    for op in OPS {
        assert_eq!(dispatch(H2, op, "[]").unwrap_err().kind(), "ILLEGAL_ARGUMENT", "{op}");
    }
}
