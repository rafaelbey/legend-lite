// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The ops the JVM's shadows of main's SQL layer ask beyond `SqlDialect`'s own (stage S, 2026-12-23: the SQL
//! generation gate, the coordinator's calls 1 and 2): `inlineRows` (the interface's default), `DdlSpelling`'s,
//! `AnsiSqlRenderer.quotedIdentifier`, the two `OPERANDS_IN_A_QUERY` sets, `H2.settings` and `H2.FREED_BY_THE_ENGINE`,
//! `DuckDb.joinCondition`. Each answer is held to main's Java as read at `5947f98e7b`: its tables row by row, its
//! tests' own expectations (`PreQuotedNamesTest`, `H2KeywordsTest`, `DuckDbJoinConditionTest`, `H2SettingsReadBackTest`).

use super::*;
use crate::build::{call, plain_column};
use lite_sql::{ColumnKind, SqlExpr, SqlFn};

fn spec(dialect: &str) -> String {
    format!(r#"{{"dialect":"{dialect}","server":null}}"#)
}

fn ok(dialect: &str, op: &str, args: &str) -> String {
    dispatch(&spec(dialect), op, args).unwrap_or_else(|r| panic!("{dialect} {op} {args}: {r}"))
}

fn refused(dialect: &str, op: &str, args: &str) -> Refusal {
    match dispatch(&spec(dialect), op, args) {
        Ok(answer) => panic!("{dialect} {op} {args} answered {answer}"),
        Err(r) => r,
    }
}

fn payload(elements: &str, form: &str) -> String {
    format!(
        r#"{{"payload":{{"source":{{"_type":"sourceUrl","url":"data:application/json,[]","alias":"u0","outputs":[{{"name":"data","type":{{"_type":"scalar","name":"JSON"}},"nullable":true,"origin":"PHYSICAL"}}],"form":"{form}"}},"elements":{elements},"boundBefore":0,"runValues":false}}}}"#
    )
}

/// Java's `SqlDialect.inlineRows` is the interface's default, which no dialect overrides: every dialect answers the
/// same rows, and H2's `deliver` IS `inlineRows` (main's `H2.deliver`).
#[test]
fn inline_rows_is_every_dialects_one_answer_and_h2s_deliver() {
    for (elements, form) in [(r#"["1","2"]"#, "ELEMENTS"), ("[]", "ELEMENTS")] {
        let args = payload(elements, form);
        let h2 = ok("H2", "inlineRows", &args);
        assert_eq!(h2, ok("H2", "deliver", &args), "{elements}");
        for dialect in DIALECTS {
            assert_eq!(ok(dialect, "inlineRows", &args), h2, "{dialect} {elements}");
        }
    }
    // each element a JSON cast of its text, a row; no element: one row of a typed NULL removed by WHERE FALSE
    let rows = ok("DuckDb", "inlineRows", &payload(r#"["1","2"]"#, "ELEMENTS"));
    assert!(
        rows.starts_with(r#"{"_type":"values","rows":[[{"_type":"cast","#),
        "{rows}"
    );
    assert!(
        rows.contains(r#""value":"1""#) && rows.contains(r#""value":"2""#),
        "{rows}"
    );
    let none = ok("DuckDb", "inlineRows", &payload("[]", "ELEMENTS"));
    assert!(none.starts_with(r#"{"_type":"subselect","#), "{none}");
    assert!(none.contains(r#""alias":"u0_none""#), "{none}");
    // the record's own check, and a source that is no sourceUrl
    let negative = payload("[]", "ELEMENTS").replace(r#""boundBefore":0"#, r#""boundBefore":-1"#);
    assert_eq!(
        refused("DuckDb", "inlineRows", &negative).message,
        "a payload's characters bound before it: -1"
    );
    let dual = r#"{"payload":{"source":{"_type":"dual"},"elements":[],"boundBefore":0,"runValues":false}}"#;
    assert_eq!(
        refused("DuckDb", "inlineRows", dual).message,
        "inlineRows's payload source is a sourceUrl, not dual"
    );
}

/// `PreQuotedNamesTest.theCheckReadsAQuotedNameAsItsLexerDoes`, assertion by assertion.
#[test]
fn quoted_identifier_reads_a_quoted_name_as_its_lexer_does() {
    let asked = |name: &str, quote: &str| {
        let args = to_compact(&object(vec![
            ("name", Node::Str(name.to_owned())),
            ("quote", Node::Str(quote.to_owned())),
        ]));
        ok("DuckDb", "quotedIdentifier", &args)
    };
    for (name, quote, want) in [
        ("\"date\"", "\"", true),
        ("\"a\"\"b\"", "\"", true),
        ("\"\"\"\"", "\"", true),
        ("`a``b`", "`", true),
        ("\"a\" , x AS \"b\"", "\"", false),
        ("\"a\"\"\"", "\"", true),
        ("\"a\"\"", "\"", false),
        ("\"\"\"", "\"", false),
        ("\"", "\"", false),
        ("date", "\"", false),
        ("\"date\"", "`", false),
    ] {
        assert_eq!(asked(name, quote), want.to_string(), "{name} {quote}");
    }
    assert_eq!(
        refused("DuckDb", "quotedIdentifier", r#"{"name":"a","quote":"ab"}"#).message,
        "field 'quote' is one character"
    );
    assert_eq!(
        refused("DuckDb", "quotedIdentifier", r#"{"quote":"a"}"#).message,
        "missing field 'name'"
    );
}

/// The two sets are the passes' own constants (`SelectMerge`'s `Queried::By`), each name a `SqlFn`; no other dialect
/// declares one.
#[test]
fn operands_in_a_query_are_postgres_and_sqlites_declared_sets() {
    for (dialect, set) in [
        ("Postgres", crate::postgres::OPERANDS_IN_A_QUERY),
        ("SQLite", crate::sqlite::OPERANDS_IN_A_QUERY),
    ] {
        let answer = parse(&ok(dialect, "operandsInAQuery", "{}")).unwrap();
        let Node::Arr(names) = answer else {
            panic!("{dialect}: not an array")
        };
        let names: Vec<&str> = names
            .iter()
            .map(|n| match n {
                Node::Str(s) => s.as_str(),
                _ => panic!("{dialect}: not a string"),
            })
            .collect();
        assert_eq!(names, set, "{dialect}");
        for name in names {
            assert!(SqlFn::from_name(name).is_some(), "{dialect}: {name} is no SqlFn");
        }
    }
    // main's sets' sizes at 5947f98e7b (Postgres.java:310, SQLite.java:256), a name twice counted once; SQLite's is 58
    // at e1ec68ff6f (JSON_DATE_TIME, which comes with the replay of the pass that writes it)
    let distinct = |set: &[&str]| set.iter().collect::<std::collections::BTreeSet<_>>().len();
    assert_eq!(distinct(crate::postgres::OPERANDS_IN_A_QUERY), 31);
    assert_eq!(distinct(crate::sqlite::OPERANDS_IN_A_QUERY), 57);
    assert_eq!(
        refused("DuckDb", "operandsInAQuery", "{}").message,
        "'operandsInAQuery' is Postgres's and SQLite's op, not DuckDb's"
    );
}

/// `DdlSpelling.engineText` and `unspelled` through the seam: every kind, a sized and a scaled type, the refusals.
#[test]
fn ddl_spelling_answers_the_engine_text_and_the_unspelled_words() {
    for kind in ColumnKind::ALL {
        let args = format!(r#"{{"type":{{"_type":"plain","kind":"{kind}"}}}}"#);
        let direct = crate::ddl_spelling::engine_text(&lite_sql::ColumnType::Plain { kind: *kind });
        match (dispatch(&spec("DuckDb"), "ddlSpelling.engineText", &args), direct) {
            (Ok(answer), Ok(text)) => assert_eq!(answer, to_compact(&Node::Str(text)), "{kind}"),
            (Err(r), Err(d)) => {
                assert_eq!((r.kind(), r.message), (d.kind(), d.message), "{kind}");
            }
            (seam, direct) => panic!("{kind}: the seam {seam:?}, a direct call {direct:?}"),
        }
        assert_eq!(
            ok("DuckDb", "ddlSpelling.unspelled", &format!(r#"{{"kind":"{kind}"}}"#)),
            to_compact(&Node::Str(format!("no DDL spelling for declared column type {kind}"))),
        );
    }
    assert_eq!(
        ok(
            "H2",
            "ddlSpelling.engineText",
            r#"{"type":{"_type":"plain","kind":"INTEGER"}}"#
        ),
        r#""INT""#
    );
    assert_eq!(
        ok(
            "DuckDb",
            "ddlSpelling.engineText",
            r#"{"type":{"_type":"sized","kind":"VARCHAR","size":20}}"#
        ),
        r#""VARCHAR(20)""#
    );
    assert_eq!(
        ok(
            "DuckDb",
            "ddlSpelling.engineText",
            r#"{"type":{"_type":"scaled","kind":"DECIMAL","precision":10,"scale":2}}"#
        ),
        r#""DECIMAL(10, 2)""#
    );
    let array = refused(
        "DuckDb",
        "ddlSpelling.engineText",
        r#"{"type":{"_type":"plain","kind":"ARRAY"}}"#,
    );
    assert_eq!(
        (array.kind(), array.message.as_str()),
        ("ILLEGAL_STATE", "no DDL spelling for declared column type ARRAY")
    );
    assert_eq!(
        refused("DuckDb", "ddlSpelling.unspelled", r#"{"kind":"NOPE"}"#).message,
        "unknown column kind 'NOPE'"
    );
    assert_eq!(
        refused("DuckDb", "ddlSpelling.engineText", "{}").message,
        "missing field 'type'"
    );
}

/// `H2.settings(required)`: the list as given and main's read-back statement (`H2SettingsReadBackTest`'s three
/// settings); what an H2 made with the list answers as its `databaseSettings`; an empty list answered, as Java's
/// static method answers it (the record's refusal is `new H2(List)`'s, not `settings`').
#[test]
fn h2_settings_is_javas_static_settings() {
    let args = r#"{"settings":[["MODE","LEGACY"],["DEFAULT_NULL_ORDERING","HIGH"],["NO_SUCH","X"]]}"#;
    let answer = ok("H2", "h2.settings", args);
    assert_eq!(
        answer,
        concat!(
            r#"{"required":[{"name":"MODE","value":"LEGACY"},{"name":"DEFAULT_NULL_ORDERING","value":"HIGH"},"#,
            r#"{"name":"NO_SUCH","value":"X"}],"readBack":"SELECT R.SETTING || '=' || COALESCE(S.SETTING_VALUE, "#,
            r#"'(not reported)') FROM (VALUES ('MODE', 'LEGACY'), ('DEFAULT_NULL_ORDERING', 'HIGH'), ('NO_SUCH', 'X'))"#,
            r#" AS R(SETTING, REQUIRED) LEFT JOIN INFORMATION_SCHEMA.SETTINGS S ON S.SETTING_NAME = R.SETTING WHERE"#,
            r#" S.SETTING_VALUE IS NULL OR S.SETTING_VALUE <> R.REQUIRED ORDER BY R.SETTING"}"#
        )
    );
    let made = r#"{"dialect":"H2","settings":[["MODE","LEGACY"],["DEFAULT_NULL_ORDERING","HIGH"],["NO_SUCH","X"]]}"#;
    let facts = dispatch(made, "facts", "{}").unwrap();
    assert!(facts.contains(&format!(r#""databaseSettings":{answer}"#)), "{facts}");
    let empty = ok("H2", "h2.settings", r#"{"settings":[]}"#);
    assert!(empty.starts_with(r#"{"required":[],"readBack":"SELECT "#), "{empty}");
    assert!(empty.contains("FROM (VALUES ) AS R(SETTING, REQUIRED)"), "{empty}");
    assert_eq!(refused("H2", "h2.settings", "{}").message, "missing field 'settings'");
    assert_eq!(
        refused("H2", "h2.settings", r#"{"settings":[["MODE"]]}"#).message,
        "a dialect's settings are a list of [name, value], each a string"
    );
    assert_eq!(
        refused("DuckDb", "h2.settings", args).message,
        "'h2.settings' is H2's op, not DuckDb's"
    );
}

/// `H2KeywordsTest.aFreedWordQuotedIsTheColumnItNamedBare`'s set, word for word, sorted.
#[test]
fn h2_freed_by_the_engine_is_javas_set() {
    assert_eq!(
        ok("H2", "h2.freedByTheEngine", "{}"),
        concat!(
            r#"["any","asymmetric","authorization","cast","current_path","current_role","day","default","else","end","#,
            r#""hour","key","minute","month","second","session_user","set","some","symmetric","system_user","to","#,
            r#""uescape","user","value","when","year"]"#
        )
    );
    assert_eq!(
        refused("Postgres", "h2.freedByTheEngine", "{}").message,
        "'h2.freedByTheEngine' is H2's op, not Postgres's"
    );
}

fn column(table: &str, name: &str) -> SqlExpr {
    SqlExpr::Column(plain_column(Some(table), name))
}

/// `DuckDbJoinConditionTest`'s two cases: an outer join drops the IS NOT NULL tests its equality makes; an inner
/// join's ON, and a test no comparison makes, are kept (Java returns the same object: `kept`).
#[test]
fn duckdb_join_condition_drops_the_null_tests_an_outer_joins_equality_makes() {
    let a = || column("l", "a");
    let b = || column("r", "b");
    let equal = || call(SqlFn::Equal, vec![a(), b()]);
    let guarded = call(
        SqlFn::And,
        vec![
            call(
                SqlFn::And,
                vec![call(SqlFn::IsNotNull, vec![a()]), call(SqlFn::IsNotNull, vec![b()])],
            ),
            equal(),
        ],
    );
    let asked = |kind: &str, on: &SqlExpr| {
        let args = to_compact(&object(vec![
            ("kind", Node::Str(kind.to_owned())),
            ("on", write_expr(on)),
        ]));
        ok("DuckDb", "duckdb.joinCondition", &args)
    };
    let dropped = to_compact(&object(vec![("kept", Node::Bool(false)), ("on", write_expr(&equal()))]));
    for kind in ["LEFT", "RIGHT", "FULL"] {
        assert_eq!(asked(kind, &guarded), dropped, "{kind}");
    }
    assert_eq!(asked("INNER", &guarded), r#"{"kept":true}"#);
    let other = call(
        SqlFn::And,
        vec![call(SqlFn::IsNotNull, vec![column("l", "c")]), equal()],
    );
    assert_eq!(asked("LEFT", &other), r#"{"kept":true}"#);
    let args = to_compact(&object(vec![
        ("kind", Node::Str("SIDEWAYS".to_owned())),
        ("on", write_expr(&equal())),
    ]));
    assert_eq!(
        refused("DuckDb", "duckdb.joinCondition", &args).message,
        "unknown join kind 'SIDEWAYS'"
    );
    assert_eq!(
        refused("H2", "duckdb.joinCondition", &args).message,
        "'duckdb.joinCondition' is DuckDb's op, not H2's"
    );
}
