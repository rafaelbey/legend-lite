// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The twins of main's `SnowflakeLoneStatementsTest` (e1ec68ff6f) that a tree alone can hold: main's own cases of
//! `keptBy` run main's Java under the swap (its class is not shadowed), so these hold the Rust predicate and the lone
//! form to the same expectations. The planned cases of that test (a grid's clicks, a class's rows) are held by the
//! swapped suite, where the plan's statement is this library's.

use super::*;
use crate::SqlDialect;
use crate::build;
use crate::duckdb::DuckDb;
use crate::postgres::Postgres;
use lite_sql::{DatePart, JoinKind, NameQuoting, OutputCol};

fn typed(s: Scalar, nullable: bool) -> TypeFact {
    TypeFact::Typed {
        r#type: SqlType::Scalar(s),
        nullable,
    }
}

/// Java's `column(name, type)`: a stored column of `t0`, nullable.
fn column(name: &str, s: Scalar) -> SqlExpr {
    build::typed_column(Some("t0"), name, SqlType::Scalar(s), true, Origin::Physical)
}

fn table_named(name: &str, alias: &str, call: bool, quoting: NameQuoting) -> SqlSource {
    SqlSource::Table {
        name: name.to_owned(),
        alias: alias.to_owned(),
        outputs: vec![],
        call,
        stored_types: vec![],
        quoting,
    }
}

/// Java's `table(alias)`.
fn table(alias: &str) -> SqlSource {
    table_named("TRADES", alias, false, NameQuoting::default())
}

/// Java's `one(from, where)`: `SELECT 1 AS one FROM from WHERE where`, its select declaring no outputs.
fn one(from: SqlSource, r#where: Option<SqlExpr>) -> SqlQuery {
    let out = OutputCol {
        name: "one".to_owned(),
        r#type: SqlType::Scalar(Scalar::Bigint),
        nullable: false,
        origin: Origin::Derived,
    };
    let s = build::select_of(
        vec![build::projection(build::int_lit(1), Some("one".to_owned()), Some(out)).unwrap()],
        from,
        vec![],
    )
    .unwrap();
    build::query(build::with_where(s, r#where).unwrap())
}

/// The dialects as their callers hold them (Java's `SqlDialect`).
fn snowflake() -> Box<dyn SqlDialect> {
    Box::new(Snowflake::new())
}

fn duckdb() -> Box<dyn SqlDialect> {
    Box::new(DuckDb::new())
}

fn postgres() -> Box<dyn SqlDialect> {
    Box::new(Postgres::new())
}

fn kept_of(mut q: SqlQuery) -> Vec<String> {
    kept_by(&mut q, &Snowflake::new()).unwrap()
}

fn kept(r#where: SqlExpr) -> Vec<String> {
    kept_of(one(table("t0"), Some(r#where)))
}

fn date_lit(iso: &str) -> SqlExpr {
    SqlExpr::DateLit {
        iso: iso.to_owned(),
        r#type: typed(Scalar::Date, false),
    }
}

fn timestamp_lit(iso: &str) -> SqlExpr {
    SqlExpr::TimestampLit {
        iso: iso.to_owned(),
        r#type: typed(Scalar::Timestamp, false),
    }
}

fn equal(a: SqlExpr, b: SqlExpr) -> SqlExpr {
    build::call(SqlFn::Equal, vec![a, b])
}

#[test]
fn a_tree_that_no_query_of_these_holds_is_kept_by_name_too() {
    let day = || column("DAY", Scalar::Date);
    assert_eq!(kept(equal(day(), date_lit("2026-12-10"))), Vec::<String>::new());
    assert_eq!(kept(equal(day(), build::string_lit("2026-12-10"))), ["a text beside a date"]);
    assert_eq!(kept(equal(day(), date_lit("-0044-03-15"))), ["the date -0044-03-15"]);
    assert_eq!(
        kept(equal(column("SEEN", Scalar::Timestamp), timestamp_lit("2026-12-10T09"))),
        ["the date-time 2026-12-10T09"]
    );
    assert_eq!(
        kept(build::call(SqlFn::IsNull, vec![column("AT", Scalar::Timestamptz)])),
        ["an instant"]
    );
    assert_eq!(
        kept(equal(day(), build::derived(Some("t0"), "x"))),
        ["a value of no known type"]
    );
    assert_eq!(
        kept_of(one(table_named("MADE", "t0", true, NameQuoting::default()), None)),
        ["a table that a function makes"]
    );
    let quoted = NameQuoting {
        schema: false,
        table: true,
    };
    assert_eq!(
        kept_of(one(table_named("Trades", "t0", false, quoted), None)),
        ["the name \"Trades\", which a session may read in capitals"]
    );
    let twice = build::join(table("t"), table("T"), JoinKind::Inner, Some(build::bool_lit(true))).unwrap();
    assert_eq!(
        kept_of(one(twice, None)),
        ["the names t and T, which a session may read as one"]
    );
}

#[test]
fn what_needs_its_session_is_kept_by_name() {
    // no table: a form no such session was seen to read
    assert_eq!(kept_of(one(SqlSource::Dual, None)), ["a Dual"]);
    // a value handed to the statement
    let handed = SqlExpr::PlanParam {
        name: "n".to_owned(),
        value_type: lite_sql::ParamValueType::Other,
        optional: false,
        r#type: typed(Scalar::Bigint, false),
        declared: None,
    };
    assert_eq!(
        kept(build::call(SqlFn::Greater, vec![column("QTY", Scalar::Bigint), handed])),
        ["a value handed to it"]
    );
    // a function and a unit that FORMS does not name
    let truncated = build::call(
        SqlFn::DateTrunc,
        vec![
            SqlExpr::DatePartLit {
                part: DatePart::Hour,
                r#type: TypeFact::Unknown,
            },
            column("SEEN", Scalar::Timestamp),
        ],
    );
    assert_eq!(
        kept(build::call(SqlFn::IsNull, vec![truncated])),
        ["DATE_TRUNC by HOUR"]
    );
    // a document answered
    let mut q = one(table("t0"), None);
    if let SqlQuery::Select(s) = &mut q {
        s.outputs = vec![OutputCol {
            name: "DATA".to_owned(),
            r#type: SqlType::Scalar(Scalar::Json),
            nullable: true,
            origin: Origin::Physical,
        }];
    }
    assert_eq!(kept_of(q), ["a document answered, DATA"]);
}

#[test]
fn every_form_named_is_a_form_java_names() {
    // each function and aggregate FORMS names is a constant this library knows (the lists themselves are held to
    // main's by count: 122 functions, 19 aggregates, 28 kinds, 23 casts, 30 units, 58 shapes at e1ec68ff6f)
    for f in FORMS.functions {
        assert!(SqlFn::from_name(f).is_some(), "{f}");
    }
    for a in FORMS.aggregates {
        assert!(lite_sql::AggFn::from_name(a).is_some(), "{a}");
    }
    assert_eq!(FORMS.functions.len(), 122);
    assert_eq!(FORMS.aggregates.len(), 19);
    assert_eq!(FORMS.kinds.len(), 28);
    assert_eq!(FORMS.casts.len(), 23);
    assert_eq!(FORMS.units.len(), 30);
    assert_eq!(FORMS.shapes.len(), 58);
}

/// Main's `aQueryInsideAnotherTextIsWrittenAsItWas`.
#[test]
fn a_query_inside_another_text_is_written_as_it_was() {
    let query = || one(table("t0"), Some(equal(column("DAY", Scalar::Date), date_lit("2026-12-10"))));
    let alone = snowflake().render_alone(query()).unwrap();
    assert!(alone.sql.contains("= TO_DATE('2026-12-10', 'YYYY-MM-DD')"), "{}", alone.sql);
    assert_eq!(alone.alone, Some(vec![("TIMEZONE".to_owned(), "UTC".to_owned())]));
    for inside in [
        snowflake().render_statement(query()).unwrap().sql,
        snowflake().render_inline(query()).unwrap(),
    ] {
        assert!(inside.contains("= DATE '2026-12-10'"), "{inside}");
    }
    // the stranger ends with the text: the same dialect object writes a run's statement after it
    let d = snowflake();
    d.render_alone(query()).unwrap();
    assert!(d.render_statement(query()).unwrap().sql.contains("= DATE '2026-12-10'"));
}

/// Main's `everyOtherDatabasesStatementsAreAsTheyWere`.
#[test]
fn every_other_databases_statements_are_as_they_were() {
    let query = || one(table("t0"), None);
    assert_eq!(duckdb().render_alone(query()).unwrap().alone, None);
    assert_eq!(postgres().render_alone(query()).unwrap().alone, None);
    assert_eq!(
        snowflake().render_alone(query()).unwrap().alone,
        Some(vec![("TIMEZONE".to_owned(), "UTC".to_owned())])
    );
    assert_eq!(
        duckdb().render_alone(query()).unwrap(),
        duckdb().render_statement(query()).unwrap()
    );
}

/// A statement that does not go alone is its statement, with nothing beside it.
#[test]
fn a_statement_kept_is_the_statement_of_a_run() {
    let kept = || {
        one(
            table("t0"),
            Some(equal(column("DAY", Scalar::Date), build::string_lit("2026-12-10"))),
        )
    };
    let alone = snowflake().render_alone(kept()).unwrap();
    assert_eq!(alone.alone, None);
    assert_eq!(alone, snowflake().render_statement(kept()).unwrap());
}

/// Main's `whatASessionDecidesIsWrittenForAnyOneInAStatementThatGoesAlone`, its forms asked of trees.
#[test]
fn what_a_session_decides_is_written_for_any_one_in_a_statement_that_goes_alone() {
    let d = snowflake();
    let says = |r#where: SqlExpr, part: &str| {
        let s = d.render_alone(one(table("t0"), Some(r#where))).unwrap();
        assert_eq!(s.alone, Some(vec![("TIMEZONE".to_owned(), "UTC".to_owned())]), "{}", s.sql);
        assert!(s.sql.contains(part), "{part} in {}", s.sql);
    };
    says(
        build::call(
            SqlFn::Greater,
            vec![column("SEEN", Scalar::Timestamp), timestamp_lit("2026-12-10T09:30:00.5")],
        ),
        "> TO_TIMESTAMP_NTZ('2026-12-10 09:30:00.500000000', 'YYYY-MM-DD HH24:MI:SS.FF9')",
    );
    says(
        build::call(
            SqlFn::Greater,
            vec![column("SEEN", Scalar::Timestamp), timestamp_lit("2026-12-10 09:30:00")],
        ),
        "> TO_TIMESTAMP_NTZ('2026-12-10 09:30:00', 'YYYY-MM-DD HH24:MI:SS')",
    );
    says(
        build::call(
            SqlFn::Greater,
            vec![column("SEEN", Scalar::Timestamp), build::call(SqlFn::Now, vec![])],
        ),
        "> SYSDATE()",
    );
    says(
        equal(column("DAY", Scalar::Date), build::call(SqlFn::Today, vec![])),
        "= CAST(SYSDATE() AS DATE)",
    );
    says(
        equal(
            build::cast(column("DAY", Scalar::Date), SqlType::Scalar(Scalar::Varchar)),
            build::string_lit("x"),
        ),
        "TO_CHAR(\"t0\".\"DAY\", 'YYYY-MM-DD') = 'x'",
    );
    let monday = build::call(
        SqlFn::DateTrunc,
        vec![
            SqlExpr::DatePartLit {
                part: DatePart::Week,
                r#type: TypeFact::Unknown,
            },
            column("DAY", Scalar::Date),
        ],
    );
    says(
        equal(column("DAY", Scalar::Date), monday),
        "CAST(DATEADD(DAY, 1 - DAYOFWEEKISO(\"t0\".\"DAY\"), \"t0\".\"DAY\") AS DATE)",
    );
}

#[test]
fn the_texts_this_dialect_writes_with_their_format() {
    assert!(plain_date("2026-12-10"));
    assert!(!plain_date("-0044-03-15"));
    assert!(!plain_date("2026-12-10.5"));
    assert!(plain_date_time("2026-12-10T09:30:00"));
    assert!(plain_date_time("2026-12-10 09:30:00.123456789"));
    assert!(!plain_date_time("2026-12-10T09:30:00.1234567890"));
    assert!(!plain_date_time("2026-12-10T09:30:00."));
    assert!(!plain_date_time("2026-12-10x09:30:00"));
    assert!(!plain_date_time("2026-12-10T09"));
    assert!(!plain_date_time("2026-12-10T09:30:00+01:00"));
    // a digit past the BMP is two units to Java's charAt, neither a digit
    assert!(!plain_date("2026-12-1\u{1D7CE}"));
    assert_eq!(nine_digits(&units("09:30:00.5")), "09:30:00.500000000");
    assert_eq!(nine_digits(&units("09:30:00")), "09:30:00");
    // outside a statement that goes alone, the base's literals
    let d = Snowflake::new();
    assert_eq!(d.time_lit("09:30:00.5").unwrap(), "TIME '09:30:00.5'");
    d.ansi_state().stranger.set(true);
    assert_eq!(d.time_lit("09:30:00.5").unwrap(), "TO_TIME('09:30:00.500000000', 'HH24:MI:SS.FF9')");
    assert_eq!(d.time_lit("09:30:00").unwrap(), "TO_TIME('09:30:00', 'HH24:MI:SS')");
    assert_eq!(d.time_lit("9:30").unwrap(), "TIME '9:30'");
}

/// The seam's `query.renderAlone`: the statement with `alone` beside it where it goes alone, and as it always was
/// where it does not.
#[test]
fn the_seam_answers_the_lone_statement() {
    use crate::seam::{read_statement, statement_json};
    let alone = snowflake().render_alone(one(table("t0"), None)).unwrap();
    let written = lite_json::to_compact(&statement_json(&alone));
    assert!(written.ends_with(r#""sites":[],"alone":{"TIMEZONE":"UTC"}}"#), "{written}");
    let lite_json::Node::Obj(o) = lite_json::parse(&written).unwrap() else {
        panic!("{written}")
    };
    assert_eq!(read_statement(&o).unwrap(), alone);
    let kept = duckdb().render_alone(one(table("t0"), None)).unwrap();
    let written = lite_json::to_compact(&statement_json(&kept));
    assert!(written.ends_with(r#""regions":[],"sites":[]}"#), "{written}");
    // through the seam's door, as the JVM asks it
    let args = format!(
        r#"{{"query":{}}}"#,
        lite_json::to_compact(&lite_sql::write_query(&one(table("t0"), None)))
    );
    let asked = |dialect: &str, op: &str| crate::seam::dispatch(&format!(r#"{{"dialect":"{dialect}"}}"#), op, &args);
    let answered = asked("Snowflake", "query.renderAlone").unwrap();
    assert!(answered.ends_with(r#""sites":[],"alone":{"TIMEZONE":"UTC"}}"#), "{answered}");
    assert_eq!(
        asked("DuckDb", "query.renderAlone").unwrap(),
        asked("DuckDb", "query.renderStatement").unwrap()
    );
    assert!(!asked("Snowflake", "query.renderStatement").unwrap().contains("alone"));
}

/// Java's canonical constructor: a statement that goes alone holds every value it reads.
#[test]
fn a_statement_that_goes_alone_holds_every_value_it_reads() {
    use crate::statement::{Bind, Binding, RenderedStatement};
    let bound = RenderedStatement::new(
        "SELECT ?".to_owned(),
        vec![Bind {
            parameter: "n".to_owned(),
            binding: Binding::One {
                null_type: "BIGINT".to_owned(),
                as_text: None,
                declared: None,
            },
        }],
        vec![],
    )
    .unwrap();
    let refused = bound.alone(vec![("TIMEZONE".to_owned(), "UTC".to_owned())]).unwrap_err();
    assert_eq!(
        refused.to_string(),
        "java.lang.IllegalArgumentException: a statement that goes alone holds every value it reads, and this one is \
         handed 1 and written per key 0 times"
    );
}

/// The ops main's un-shadowed `SnowflakeLoneStatements` is answered through (the shadows' `inASessionsZone`,
/// `Snowflake.columnName`, `plainDate`, `plainDateTime`).
#[test]
fn the_seam_answers_what_mains_predicate_asks_of_the_shadows() {
    let asked = |dialect: &str, op: &str, args: String| {
        crate::seam::dispatch(&format!(r#"{{"dialect":"{dialect}"}}"#), op, &args)
    };
    let expr = |e: &SqlExpr| lite_json::to_compact(&lite_sql::write_expr(e));
    let zone = |e: &SqlExpr| asked("DuckDb", "inASessionsZone", format!(r#"{{"expr":{}}}"#, expr(e))).unwrap();
    assert_eq!(zone(&column("AT", Scalar::Timestamptz)), "true");
    assert_eq!(zone(&column("AT", Scalar::Timestamp)), "false");
    assert_eq!(zone(&build::derived(Some("t0"), "x")), "false");
    let name = |e: &SqlExpr| asked("Snowflake", "snowflake.columnName", format!(r#"{{"column":{}}}"#, expr(e)));
    assert_eq!(name(&column("DAY", Scalar::Date)).unwrap(), r#""\"DAY\"""#);
    assert_eq!(name(&column("note", Scalar::Varchar)).unwrap(), r#""\"NOTE\"""#);
    let quoted = build::typed_column(Some("t0"), "note", SqlType::Scalar(Scalar::Varchar), true, Origin::PhysicalQuoted);
    assert_eq!(name(&quoted).unwrap(), r#""\"note\"""#);
    assert!(name(&build::int_lit(1)).is_err());
    let plain = |op: &str, iso: &str| asked("Snowflake", op, format!(r#"{{"iso":"{iso}"}}"#)).unwrap();
    assert_eq!(plain("snowflake.plainDate", "2026-12-10"), "true");
    assert_eq!(plain("snowflake.plainDate", "-0044-03-15"), "false");
    assert_eq!(plain("snowflake.plainDateTime", "2026-12-10T09:30:00.5"), "true");
    assert_eq!(plain("snowflake.plainDateTime", "2026-12-10T09"), "false");
}
