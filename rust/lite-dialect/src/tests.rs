// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The framework's pieces held to Java's behaviour: the writer and its regions, the records' `toString`, the
//! refusals' wording, the Java number and text spellings, and a handful of hand-built statements rendered by DuckDB.
//! The golden dump holds the rest (`tests/dialect_differential.rs`).

use crate::build::{call, int_lit, string_lit};
use crate::java::{big_decimal_plain, plain_float, split, strip};
use crate::raw_sql::translated;
use crate::statement::{AsText, Bind, Binding, Region, RenderedStatement, list_text};
use crate::{AnsiSqlRenderer, DuckDb, Refusal, SqlDialect, SqlWriter, ansi};
use lite_sql::{
    Column, ColumnKind, ColumnType, DdlColumn, DeclaredKind, JoinKind, NameQuoting, Origin, OutputCol, ParamValueType,
    Projection, Scalar, SortKey, SqlDdl, SqlDml, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource, SqlType, TypeFact,
};

// ---- builders

fn typed(s: Scalar) -> TypeFact {
    TypeFact::Typed {
        r#type: SqlType::Scalar(s),
        nullable: true,
    }
}

fn col(table: &str, name: &str, origin: Origin) -> SqlExpr {
    SqlExpr::Column(Column {
        table: Some(table.to_owned()),
        name: name.to_owned(),
        r#type: typed(Scalar::Bigint),
        origin: Some(origin),
    })
}

fn table(name: &str, alias: &str) -> SqlSource {
    SqlSource::Table {
        name: name.to_owned(),
        alias: alias.to_owned(),
        outputs: Vec::new(),
        call: false,
        stored_types: Vec::new(),
        quoting: NameQuoting::default(),
    }
}

fn select(projections: Vec<Projection>, from: SqlSource) -> SqlSelect {
    SqlSelect {
        projections,
        distinct: false,
        from,
        r#where: None,
        group_by: Vec::new(),
        having: None,
        qualify: None,
        order_by: Vec::new(),
        limit: None,
        offset: None,
        outputs: Vec::new(),
    }
}

fn proj(expr: SqlExpr, alias: Option<&str>) -> Projection {
    Projection {
        expr,
        alias: alias.map(str::to_owned),
        out: None,
    }
}

fn query(s: SqlSelect) -> SqlQuery {
    SqlQuery::Select(Box::new(s))
}

fn param(name: &str, r#type: TypeFact, declared: Option<DeclaredKind>) -> SqlExpr {
    SqlExpr::PlanParam {
        name: name.to_owned(),
        value_type: ParamValueType::Other,
        optional: false,
        r#type,
        declared,
    }
}

fn render(e: SqlExpr) -> String {
    let d = DuckDb::new();
    let mut w = SqlWriter::new();
    d.expr(&mut w, &e, 0).unwrap();
    w.into_text().unwrap()
}

// ---- raise sites (main's phase D Phase 2, raises as sites; merged 2026-11-30)

/// `SELECT <e> AS "v"` over no table.
fn of_one(e: SqlExpr) -> SqlQuery {
    query(select(vec![proj(e, Some("v"))], SqlSource::Dual))
}

fn raise(kind: lite_sql::RaiseKind, operands: Vec<SqlExpr>) -> SqlExpr {
    call(SqlFn::Error, vec![SqlExpr::RaiseText { kind, operands }])
}

#[test]
fn a_statements_raises_are_its_sites_numbered_as_written_and_an_identical_one_said_once() {
    use lite_sql::RaiseKind;
    let d = DuckDb::new();
    let q = of_one(call(
        SqlFn::Coalesce,
        vec![
            raise(RaiseKind::DivideByZero, vec![]),
            raise(RaiseKind::SizeNotMultiplicity, vec![string_lit("[1]")]),
            raise(RaiseKind::DivideByZero, vec![]),
        ],
    ));
    let s = SqlDialect::render_statement(&d, q.clone()).unwrap();
    assert_eq!(
        list_text(&s.sites),
        "[RaiseSite[n=1, kind=DIVIDE_BY_ZERO, operands=[]], RaiseSite[n=2, kind=SIZE_NOT_MULTIPLICITY, operands=\
         [StringLit[value=[1], type=Typed[type=VARCHAR, nullable=false]]]]]"
    );
    assert_eq!(s.sql.matches("\u{1c}LG#1").count(), 2, "{}", s.sql);
    assert_eq!(s.sql.matches("\u{1c}LG#2").count(), 1, "{}", s.sql);
    // a text a caller reads: the raises numbered as a statement's are, the sites dropped
    assert_eq!(SqlDialect::render(&d, q).unwrap(), s.sql);
    // a user's fail raises its own message, no site
    let fail = SqlDialect::render_statement(&d, of_one(raise(RaiseKind::UserFail, vec![string_lit("mine")]))).unwrap();
    assert!(fail.sites.is_empty() && fail.sql.contains("'mine'"), "{}", fail.sql);
}

#[test]
fn a_refused_render_leaves_no_site_table_behind() {
    use lite_sql::RaiseKind;
    let d = DuckDb::new();
    // refused while its raise was written (a tagged list reaches no dialect): the next render numbers from 1 again
    let refused = of_one(call(
        SqlFn::Coalesce,
        vec![
            raise(RaiseKind::DivideByZero, vec![]),
            SqlExpr::DatePartLit {
                part: lite_sql::DatePart::Year,
                r#type: TypeFact::Unknown,
            },
        ],
    ));
    assert!(SqlDialect::render_statement(&d, refused).is_err());
    let s = SqlDialect::render_statement(&d, of_one(raise(RaiseKind::RangeStepZero, vec![]))).unwrap();
    assert_eq!(
        list_text(&s.sites),
        "[RaiseSite[n=1, kind=RANGE_STEP_ZERO, operands=[]]]"
    );
    // outside a statement's render a raise has no table to declare it, refused by name
    let mut w = SqlWriter::new();
    assert_eq!(
        d.expr(&mut w, &raise(RaiseKind::RangeStepZero, vec![]), 0).unwrap_err(),
        Refusal::illegal_state(
            "a raise of RANGE_STEP_ZERO written outside a statement's render: no statement's site table declares it \
             (DuckDb)"
        )
    );
}

// ---- the writer, its binds and regions

#[test]
fn a_bind_is_recorded_where_its_placeholder_is_written() {
    let mut w = SqlWriter::new();
    w.append("a = ").bind(Bind {
        parameter: "x".into(),
        binding: Binding::One {
            null_type: "BIGINT".into(),
            as_text: None,
        },
    });
    w.append(" AND b = ").bind(Bind {
        parameter: "y".into(),
        binding: Binding::Array {
            element_sql_type: "VARCHAR".into(),
            fraction: None,
        },
    });
    assert_eq!(w.bound(), 2);
    let s = w.into_statement().unwrap();
    assert_eq!(s.sql, "a = ? AND b = ?");
    assert_eq!(
        list_text(&s.binds),
        "[Bind[parameter=x, binding=One[nullType=BIGINT, asText=null]], Bind[parameter=y, binding=Array[elementSqlType=VARCHAR, \
         fraction=null]]]"
    );
}

#[test]
fn a_statement_that_binds_is_refused_as_text_in_javas_words() {
    let mut w = SqlWriter::new();
    w.append("x > ").bind(Bind {
        parameter: "age".into(),
        binding: Binding::One {
            null_type: "BIGINT".into(),
            as_text: None,
        },
    });
    let refusal = w.into_text().unwrap_err();
    assert_eq!(refusal.class, "java.lang.IllegalStateException");
    assert_eq!(
        refusal.message,
        "a statement with bound parameters [Bind[parameter=age, binding=One[nullType=BIGINT, asText=null]]] was asked for \
         as text: render it as a statement"
    );
}

#[test]
fn a_region_records_utf16_positions_and_its_key_cells() {
    let mut w = SqlWriter::new();
    // 'é' is one UTF-16 unit and two bytes; '𝄞' two units and four bytes
    w.append("SELECT 'é𝄞' AS a");
    w.region(", ", ", ", Some(""), |w| {
        w.append("x").counter()?.append("y = ").bind_key(0)?;
        Ok(())
    })
    .unwrap();
    let s = w.into_statement().unwrap();
    // "SELECT 'é𝄞' AS a" is 17 UTF-16 units
    assert_eq!(s.regions[0].start, 17);
    assert_eq!(s.regions[0].counters, vec![18]);
    assert_eq!(s.regions[0].end, 23);
    assert_eq!(
        list_text(&s.regions),
        "[Region[start=17, end=23, lead=, , separator=, , empty=, firstBind=0, bindCount=1, counters=[18]]]"
    );
    assert_eq!(list_text(&s.binds), "[Bind[parameter=, binding=Key[cell=0]]]");
}

#[test]
fn a_region_is_refused_where_java_refuses_it() {
    let mut w = SqlWriter::new();
    assert_eq!(
        w.counter().unwrap_err().message,
        "a per-key name outside a per-key region: no key to name it by"
    );
    assert_eq!(
        w.bind_key(0).unwrap_err().message,
        "a key's cell outside a per-key region: no key to bind"
    );
    let nested = w
        .region("", ", ", None, |w| w.region("", ", ", None, |_| Ok(())).map(|_| ()))
        .unwrap_err();
    assert_eq!(nested.message, "a per-key region inside another per-key region");
    let mut w = SqlWriter::new();
    w.region("", ", ", None, |w| w.append("x").counter().map(|_| ()))
        .unwrap();
    assert_eq!(
        w.into_text().unwrap_err().message,
        "a statement with per-key regions was asked for as text: render it as a statement, which the runner writes \
         once per key"
    );
}

#[test]
fn a_key_cell_outside_every_region_is_refused_by_the_statement() {
    let binds = vec![Bind {
        parameter: String::new(),
        binding: Binding::Key { cell: 0 },
    }];
    let refusal = RenderedStatement::new("?".into(), binds, Vec::new()).unwrap_err();
    assert_eq!(refusal.class, "java.lang.IllegalArgumentException");
    assert_eq!(
        refusal.message,
        "placeholder 1 binds a key's cell outside a per-key region: no key to bind"
    );
    assert_eq!(Binding::key(-1).unwrap_err().message, "a key's cell -1");
    let r = Region::new(5, 3, String::new(), String::new(), None, 0, 0, Vec::new()).unwrap_err();
    assert_eq!(r.message, "a per-key region [5, 3)");
}

#[test]
fn each_binding_reads_as_javas_record_text_and_the_writer_counts_the_plans_parameters() {
    // main's bindings at 4dfbb5b76 (the type hole gone with P4): each record's toString
    let bindings = [
        Binding::One {
            null_type: "TIMESTAMP".into(),
            as_text: Some(AsText::new(Some(6)).unwrap()),
        },
        Binding::One {
            null_type: "DATE".into(),
            as_text: Some(AsText::new(None).unwrap()),
        },
        Binding::Array {
            element_sql_type: "TIMESTAMP".into(),
            fraction: Some(6),
        },
        Binding::Source {
            location: "file:/x.json".into(),
        },
        Binding::Payload { json: "[1]".into() },
    ];
    assert_eq!(
        list_text(&bindings),
        "[One[nullType=TIMESTAMP, asText=AsText[fraction=6]], One[nullType=DATE, asText=AsText[fraction=null]], \
         Array[elementSqlType=TIMESTAMP, fraction=6], Source[location=file:/x.json], Payload[json=[1]]]"
    );
    assert_eq!(
        AsText::new(Some(10)).unwrap_err().message,
        "a second's fraction of 10 digits"
    );
    assert_eq!(
        AsText::new(Some(-1)).unwrap_err().message,
        "a second's fraction of -1 digits"
    );
    // a key's cell is no plan parameter: the place the next one takes counts the plan's own (MongoDb's variables)
    let mut w = SqlWriter::new();
    assert!(!w.in_region());
    w.bind(Bind {
        parameter: "a".into(),
        binding: bindings[0].clone(),
    });
    w.region("", ", ", None, |w| {
        assert!(w.in_region());
        w.bind_key(0)?;
        Ok(())
    })
    .unwrap();
    assert_eq!((w.bound(), w.bound_parameters()), (2, 1));
}

// ---- refusals

#[test]
fn a_refusal_carries_the_java_class_and_message() {
    let r = Refusal::capability("pivot reached a dialect without a PIVOT strategy");
    assert_eq!(r.class, "com.legend.sql.DialectCapability");
    assert!(r.is_capability());
    assert_eq!(
        r.to_string(),
        "com.legend.sql.DialectCapability: pivot reached a dialect without a PIVOT strategy"
    );
    assert!(!Refusal::illegal_state("x").is_capability());
    assert_eq!(
        crate::refusal::arg(&[], 1).unwrap_err().message,
        "Index 1 out of bounds for length 0"
    );
}

#[test]
fn the_base_refuses_what_duckdb_does_not_spell() {
    let fold = SqlExpr::FoldCall {
        source: Box::new(int_lit(1)),
        lambda: lite_sql::Lambda {
            params: vec!["x".into()],
            body: Box::new(int_lit(1)),
            r#type: TypeFact::Unknown,
        },
        init: Box::new(int_lit(0)),
        acc_is_list: false,
        homogeneous: true,
        r#type: TypeFact::Unknown,
    };
    let d = DuckDb::new();
    let mut w = SqlWriter::new();
    let r = d.expr(&mut w, &fold, 0).unwrap_err();
    assert_eq!(
        (r.class, r.message.as_str()),
        (
            Refusal::DIALECT_CAPABILITY,
            "fold reached a dialect without a fold encoding"
        )
    );
    let tagged = SqlType::Tagged { slots: Vec::new() };
    assert!(
        ansi::cast_type_name(&d, &tagged)
            .unwrap_err()
            .message
            .starts_with("a tagged value is never cast")
    );
    let r = d.typeof_name(Scalar::Varchar).unwrap_err();
    assert_eq!(r.message, "a TYPEOF compared with VARCHAR's name reached DuckDB");
    let r = d.scalar_type_name(Scalar::DecimalText).unwrap_err();
    assert_eq!(
        (r.class, r.message.as_str()),
        (
            Refusal::ILLEGAL_STATE,
            "DECIMAL_TEXT cast reached a dialect without DECIMAL_TEXT support"
        )
    );
}

// ---- Java's spellings

#[test]
fn a_big_decimal_is_written_plain() {
    assert_eq!(big_decimal_plain("1E+3"), "1000");
    assert_eq!(big_decimal_plain("1.5E-7"), "0.00000015");
    assert_eq!(big_decimal_plain("-1.23E+2"), "-123");
    assert_eq!(big_decimal_plain("123.4500"), "123.4500");
    assert_eq!(big_decimal_plain("-0.0"), "0.0");
    assert_eq!(big_decimal_plain("0E+3"), "0");
    assert_eq!(big_decimal_plain("0E-3"), "0.000");
    assert_eq!(
        big_decimal_plain("12345678901234567890123456789"),
        "12345678901234567890123456789"
    );
}

#[test]
fn a_float_literal_is_the_numeric_charters_plain_spelling() {
    assert_eq!(plain_float(1.0).unwrap(), "1.0");
    // a negative zero keeps its sign as a double literal (main's at 8d6bc27c5: BigDecimal has no -0)
    assert_eq!(plain_float(-0.0).unwrap(), "-0.0E0");
    assert_eq!(plain_float(123.456).unwrap(), "123.456");
    assert_eq!(plain_float(1e-6).unwrap(), "0.0000010");
    assert_eq!(plain_float(1e7).unwrap(), "10000000.0");
    assert_eq!(plain_float(1e14).unwrap(), "100000000000000.0");
    // the extreme magnitudes keep Double.toString's exponent form
    assert_eq!(plain_float(1e15).unwrap(), "1.0E15");
    assert_eq!(plain_float(1e38).unwrap(), "1.0E38");
    assert_eq!(plain_float(1e-17).unwrap(), "1.0E-17");
    assert_eq!(plain_float(9.007199254740992e15).unwrap(), "9.007199254740992E15");
    assert_eq!(plain_float(f64::INFINITY).unwrap(), "Infinity");
    assert_eq!(plain_float(f64::NAN).unwrap_err().class, Refusal::NUMBER_FORMAT);
    assert_eq!(plain_float(f64::NAN).unwrap_err().message, "Infinite or NaN");
}

/// A Float literal of the DOUBLE fact is the double's shortest digits in exponent form (main's S20, Java's
/// `floatLiteral` and `doubleLiteral`); not finite, the plain form.
#[test]
fn a_double_float_literal_is_the_doubles_exponent_form() {
    assert_eq!(crate::ansi::float_literal(1.5).unwrap(), "1.5E0");
    assert_eq!(crate::ansi::float_literal(-0.0).unwrap(), "-0.0E0");
    assert_eq!(crate::ansi::float_literal(1e20).unwrap(), "1.0E20");
    assert_eq!(crate::ansi::float_literal(10000.0).unwrap(), "10000.0E0");
    assert_eq!(crate::ansi::float_literal(f64::INFINITY).unwrap(), "Infinity");
    assert_eq!(crate::java::double_literal(2.5), "2.5E0");
}

#[test]
fn a_decimal_unit_is_bigdecimals_text() {
    assert_eq!(
        ansi::decimal_unit(0),
        ("1".to_owned(), "0.5".to_owned(), "2".to_owned())
    );
    assert_eq!(
        ansi::decimal_unit(3),
        ("0.001".to_owned(), "0.0005".to_owned(), "0.002".to_owned())
    );
}

#[test]
fn javas_split_and_strip() {
    assert_eq!(split("a,b,,", ','), vec!["a", "b"]);
    assert_eq!(split("", ','), vec![""]);
    assert_eq!(split(",", ','), Vec::<&str>::new());
    assert_eq!(split(",a", ','), vec!["", "a"]);
    // Java's isWhitespace takes the separators U+001C..U+001F but not the no-break space
    assert_eq!(strip("\u{1F} a\u{A0}"), "a\u{A0}");
}

#[test]
fn identifiers_quote_only_when_necessary() {
    let d = DuckDb::new();
    assert_eq!(d.ident("NAME"), "NAME");
    assert_eq!(d.ident("select"), "\"select\"");
    assert_eq!(d.ident("Order"), "\"Order\"");
    assert_eq!(d.ident("first name"), "\"first name\"");
    assert_eq!(d.ident("a\"b"), "\"a\"\"b\"");
    // a quote-bearing identity is its own spelling when its interior is a valid quoted body
    assert_eq!(d.ident("\"date\""), "\"date\"");
    assert_eq!(d.ident("\"a\"b\""), "\"\"\"a\"\"b\"\"\"");
    assert_eq!(
        d.table_name("hr.EMPLOYEES", NameQuoting::default()),
        "\"hr\".\"EMPLOYEES\""
    );
    assert_eq!(
        d.table_name(
            "Orders",
            NameQuoting {
                schema: false,
                table: true
            }
        ),
        "\"Orders\""
    );
    assert_eq!(d.ddl_identifier("name", false), "NAME");
    assert_eq!(d.ddl_identifier("default", false), "\"DEFAULT\"");
    assert_eq!(d.ddl_identifier("Amt", true), "\"Amt\"");
}

#[test]
fn a_positional_field_is_one_of_digits_of_any_script() {
    // DuckDB's struct_extract: Java's `field.chars().allMatch(Character::isDigit)`
    let st = crate::build::derived(Some("t"), "s");
    let get = |field: &str| render(crate::build::struct_get(st.clone(), field));
    assert_eq!(get("2"), "struct_extract(t.s, 2)");
    assert_eq!(get("٢"), "struct_extract(t.s, ٢)");
    assert_eq!(get("²"), "struct_extract(t.s, '²')");
    assert_eq!(get("a1"), "struct_extract(t.s, 'a1')");
}

#[test]
fn literals_are_spelled_as_java_spells_them() {
    assert_eq!(render(string_lit("it's")), "'it''s'");
    assert_eq!(
        render(string_lit("a\0b'\0")),
        "('a' || chr(0) || 'b''' || chr(0) || '')"
    );
    let d = DuckDb::new();
    assert_eq!(
        d.timestamp_lit("2024-01-01T00:00:00.123456789").unwrap(),
        "TIMESTAMP_NS '2024-01-01T00:00:00.123456789'"
    );
    assert_eq!(
        d.timestamp_lit("9999-12-31T23:59:59.999999000").unwrap(),
        "TIMESTAMP '9999-12-31T23:59:59.999999000'"
    );
    assert_eq!(
        d.timestamp_lit("2024-01-01T00:00:00.123456789+0000").unwrap(),
        "TIMESTAMP_NS '2024-01-01T00:00:00.123456789+0000'"
    );
    let decimal = |text: &str, r#type: TypeFact| SqlExpr::DecimalLit {
        value: lite_sql::BigDecimal::parse(text).unwrap(),
        r#type,
    };
    let dec0 = TypeFact::Typed {
        r#type: SqlType::Decimal { precision: 5, scale: 0 },
        nullable: false,
    };
    assert_eq!(render(decimal("17774", dec0)), "CAST(17774 AS DECIMAL(5,0))");
    assert_eq!(render(decimal("1.5E-7", TypeFact::Unknown)), "0.00000015");
}

// ---- hand-built statements

#[test]
fn a_select_writes_its_clauses_in_order() {
    let d = DuckDb::new();
    let mut s = select(
        vec![proj(col("t0", "ID", Origin::Physical), None)],
        table("PERSON", "t0"),
    );
    s.r#where = Some(call(
        SqlFn::Greater,
        vec![col("t0", "AGE", Origin::Physical), int_lit(30)],
    ));
    s.group_by = vec![col("t0", "ID", Origin::Physical)];
    s.order_by = vec![SortKey {
        expr: col("t0", "ID", Origin::Physical),
        ascending: false,
        null_order: None,
        output_name: None,
    }];
    s.limit = Some(10);
    assert_eq!(
        SqlDialect::render(&d, query(s)).unwrap(),
        "SELECT t0.ID AS ID\nFROM PERSON AS t0\nWHERE t0.AGE > 30\nGROUP BY t0.ID\nORDER BY t0.ID DESC NULLS FIRST\nLIMIT 10"
    );
}

#[test]
fn infix_operators_parenthesize_by_precedence() {
    // 6 - (4 - 5): a trailing operand of the same precedence is its own value
    let e = call(
        SqlFn::Minus,
        vec![int_lit(6), call(SqlFn::Minus, vec![int_lit(4), int_lit(5)])],
    );
    assert_eq!(render(e), "6 - (4 - 5)");
    let e = call(
        SqlFn::Times,
        vec![call(SqlFn::Plus, vec![int_lit(1), int_lit(2)]), int_lit(3)],
    );
    assert_eq!(render(e), "(1 + 2) * 3");
    // comparisons are non-associative
    let e = call(
        SqlFn::Equal,
        vec![
            call(SqlFn::Equal, vec![int_lit(1), int_lit(1)]),
            SqlExpr::BoolLit {
                value: true,
                r#type: TypeFact::Unknown,
            },
        ],
    );
    assert_eq!(render(e), "(1 = 1) = TRUE");
}

#[test]
fn an_outer_joins_condition_drops_the_not_null_tests_a_comparison_makes() {
    let d = DuckDb::new();
    let on = call(
        SqlFn::And,
        vec![
            call(SqlFn::IsNotNull, vec![col("t0", "ID", Origin::Physical)]),
            call(
                SqlFn::Equal,
                vec![col("t0", "ID", Origin::Physical), col("t1", "PID", Origin::Physical)],
            ),
            call(SqlFn::IsNotNull, vec![col("t1", "X", Origin::Physical)]),
        ],
    );
    let join = |kind| SqlSource::Join {
        left: Box::new(table("A", "t0")),
        right: Box::new(table("B", "t1")),
        kind,
        on: Some(Box::new(on.clone())),
        outputs: Vec::new(),
    };
    let left = SqlDialect::render(&d, query(select(Vec::new(), join(JoinKind::Left)))).unwrap();
    assert_eq!(
        left,
        "SELECT *\nFROM A AS t0\nLEFT OUTER JOIN B AS t1 ON t0.ID = t1.PID AND t1.X IS NOT NULL"
    );
    let inner = SqlDialect::render(&d, query(select(Vec::new(), join(JoinKind::Inner)))).unwrap();
    assert_eq!(
        inner,
        "SELECT *\nFROM A AS t0\nJOIN B AS t1 ON t0.ID IS NOT NULL AND t0.ID = t1.PID AND t1.X IS NOT NULL"
    );
}

#[test]
fn a_plan_parameter_is_bound_and_a_declared_one_typed_by_its_kind() {
    let d = DuckDb::new();
    let s = select(
        vec![proj(param("n", typed(Scalar::Varchar), None), Some("n"))],
        SqlSource::Dual,
    );
    let st = SqlDialect::render_statement(&d, query(s.clone())).unwrap();
    assert_eq!(st.sql, "SELECT ? AS n");
    assert_eq!(
        list_text(&st.binds),
        "[Bind[parameter=n, binding=One[nullType=VARCHAR, asText=null]]]"
    );
    let r = SqlDialect::render(&d, query(s)).unwrap_err();
    assert!(
        r.message
            .starts_with("a statement with bound parameters [Bind[parameter=n"),
        "{}",
        r.message
    );
    // main's P4 (4793298ba): a declared DateTime cast to DuckDB's TIMESTAMP, bound as its text, a value of a digit past
    // the six kept refused by the statement's own raise (S181): the text's last three digits zeros, read without them
    let declared = select(
        vec![proj(
            param("ts", TypeFact::Unknown, Some(DeclaredKind::DateTime)),
            Some("ts"),
        )],
        SqlSource::Dual,
    );
    let st = SqlDialect::render_statement(&d, query(declared)).unwrap();
    let value = "CAST(? AS VARCHAR)";
    let length = format!("LENGTH({value})");
    assert!(
        st.sql.starts_with(&format!(
            "SELECT CAST(CASE WHEN {length} > 19 AND SUBSTRING({value}, {length} - 2) <> '000' THEN "
        )),
        "{}",
        st.sql
    );
    assert!(
        st.sql.ends_with(&format!(
            " WHEN {length} > 19 THEN SUBSTRING({value}, 1, {length} - 3) ELSE {value} END AS TIMESTAMP) AS ts"
        )),
        "{}",
        st.sql
    );
    // its raise a site of the statement, PARAMETER_FRACTION_NOT_KEPT, its facts the operands (main's BE-P)
    assert!(
        st.sql.contains("error(chr(31) || ('\u{1c}LG#1') || chr(31))"),
        "{}",
        st.sql
    );
    assert_eq!(
        list_text(&st.sites),
        "[RaiseSite[n=1, kind=PARAMETER_FRACTION_NOT_KEPT, operands=[StringLit[value=DateTime, type=Typed[type=VARCHAR, \
         nullable=false]], StringLit[value=ts, type=Typed[type=VARCHAR, nullable=false]], StringLit[value=DuckDB, \
         type=Typed[type=VARCHAR, nullable=false]], IntLit[value=6, type=Typed[type=BIGINT, nullable=false]]]]]"
    );
    assert_eq!(st.binds.len(), 7);
    assert!(
        st.binds
            .iter()
            .all(|b| b.to_string() == "Bind[parameter=ts, binding=One[nullType=TIMESTAMP, asText=AsText[fraction=6]]]")
    );
    // a number bound bare, its absence a DECIMAL
    let number = select(
        vec![proj(
            param("n", TypeFact::Unknown, Some(DeclaredKind::Number)),
            Some("n"),
        )],
        SqlSource::Dual,
    );
    let st = SqlDialect::render_statement(&d, query(number)).unwrap();
    assert_eq!(st.sql, "SELECT ? AS n");
    assert_eq!(
        list_text(&st.binds),
        "[Bind[parameter=n, binding=One[nullType=DECIMAL, asText=null]]]"
    );
}

#[test]
fn a_list_parameter_is_bound_whole_and_refused_as_one_value() {
    let d = DuckDb::new();
    let list = TypeFact::Typed {
        r#type: SqlType::Array {
            element: Box::new(SqlType::Scalar(Scalar::Bigint)),
        },
        nullable: false,
    };
    let mut s = select(Vec::new(), table("T", "t0"));
    s.r#where = Some(call(
        SqlFn::In,
        vec![col("t0", "ID", Origin::Physical), param("ids", list.clone(), None)],
    ));
    let st = SqlDialect::render_statement(&d, query(s)).unwrap();
    assert_eq!(st.sql, "SELECT *\nFROM T AS t0\nWHERE t0.ID = ANY(?)");
    assert_eq!(
        list_text(&st.binds),
        "[Bind[parameter=ids, binding=Array[elementSqlType=BIGINT, fraction=null]]]"
    );
    let one = select(vec![proj(param("ids", list, None), None)], SqlSource::Dual);
    let r = SqlDialect::render_statement(&d, query(one)).unwrap_err();
    assert_eq!(
        r.message,
        "list parameter 'ids' is bound only as a whole list (in, contains); written where one value goes, it is not bound"
    );
}

#[test]
fn a_per_key_run_is_one_region_written_last() {
    let d = DuckDb::new();
    let out = OutputCol {
        name: "_u0".into(),
        r#type: SqlType::Scalar(Scalar::Bigint),
        nullable: true,
        origin: Origin::PerKey,
    };
    let per_key = Projection {
        expr: SqlExpr::KeyCell {
            cell: 0,
            r#type: TypeFact::Unknown,
        },
        alias: None,
        out: Some(out),
    };
    let s = select(
        vec![proj(col("t0", "ID", Origin::Physical), Some("ID")), per_key],
        table("T", "t0"),
    );
    let st = SqlDialect::render_statement(&d, query(s)).unwrap();
    assert_eq!(st.sql, "SELECT t0.ID AS ID? AS \"_pk__u0\"\nFROM T AS t0");
    assert_eq!(
        list_text(&st.regions),
        "[Region[start=18, end=32, lead=, , separator=, , empty=, firstBind=0, bindCount=1, counters=[27]]]"
    );
}

#[test]
fn a_checked_one_spells_puress_size_guard() {
    let list = col("t0", "XS", Origin::Physical);
    let one = SqlExpr::CheckedOne {
        list: Box::new(list),
        scalar_carrier: false,
        at_least_only: false,
        stated_size: None,
        r#type: TypeFact::Unknown,
    };
    // its raise a site of the statement (main's raises as sites): SIZE_NOT_MULTIPLICITY, the bound and the size
    let st = SqlDialect::render_statement(&DuckDb::new(), of_one(one)).unwrap();
    assert_eq!(
        st.sql,
        "SELECT CASE WHEN t0.XS IS NULL OR len(t0.XS) <> 1 THEN error(chr(31) || ('\u{1c}LG#1') || chr(31)) ELSE \
         list_extract(t0.XS, 1) END AS v"
    );
    assert_eq!(
        list_text(&st.sites),
        "[RaiseSite[n=1, kind=SIZE_NOT_MULTIPLICITY, operands=[StringLit[value=[1], type=Typed[type=VARCHAR, \
         nullable=false]], Call[fn=COALESCE, args=[Call[fn=LIST_LENGTH, args=[Column[table=t0, name=XS, \
         type=Typed[type=BIGINT, nullable=true], origin=PHYSICAL]], type=Typed[type=BIGINT, nullable=true]], \
         IntLit[value=0, type=Typed[type=BIGINT, nullable=false]]], type=Typed[type=BIGINT, nullable=false]]]]]"
    );
}

#[test]
fn ddl_and_dml_spell_the_stores_names() {
    let d = DuckDb::new();
    let ddl = SqlDdl::CreateTable {
        schema: Some("hr".into()),
        table: "Orders".into(),
        quoting: NameQuoting {
            schema: false,
            table: true,
        },
        columns: vec![
            DdlColumn {
                name: "id".into(),
                declared_quoted: false,
                r#type: ColumnType::Plain {
                    kind: ColumnKind::Integer,
                },
                not_null: true,
                primary_key: true,
            },
            DdlColumn {
                name: "Amt".into(),
                declared_quoted: true,
                r#type: ColumnType::Plain {
                    kind: ColumnKind::Float,
                },
                not_null: false,
                primary_key: false,
            },
            DdlColumn {
                name: "name".into(),
                declared_quoted: false,
                r#type: ColumnType::Sized {
                    kind: "VARCHAR".into(),
                    size: 20,
                },
                not_null: false,
                primary_key: false,
            },
        ],
        temporary: false,
    };
    assert_eq!(
        SqlDialect::render_ddl(&d, &ddl).unwrap(),
        "Create Table hr.\"Orders\"(ID INTEGER NOT NULL, \"Amt\" DOUBLE NULL, NAME VARCHAR(20) NULL, PRIMARY KEY(ID));"
    );
    let insert = SqlDml::InsertValues {
        schema: None,
        table: "T".into(),
        quoting: NameQuoting::default(),
        columns: vec!["a".into(), "b".into()],
        quoted_columns: vec!["b".into()],
        rows: vec![
            vec![int_lit(1), string_lit("x")],
            vec![int_lit(2), param("p", typed(Scalar::Varchar), None)],
        ],
    };
    let r = SqlDialect::render_dml(&d, &insert).unwrap_err();
    assert_eq!(
        (r.class, r.message.as_str()),
        (
            Refusal::DIALECT_CAPABILITY,
            "plan parameters [Bind[parameter=p, binding=One[nullType=VARCHAR, asText=null]]] in a DML row: a row holds \
             values, and a DML statement is text"
        )
    );
    let plain = SqlDml::InsertValues {
        schema: None,
        table: "T".into(),
        quoting: NameQuoting::default(),
        columns: vec!["a".into(), "b".into()],
        quoted_columns: vec!["b".into()],
        rows: vec![vec![int_lit(1), string_lit("x")]],
    };
    assert_eq!(
        SqlDialect::render_dml(&d, &plain).unwrap(),
        "INSERT INTO T (a, \"b\") VALUES (1, 'x');"
    );
}

#[test]
fn the_engines_h2_text_is_translated_for_duckdb() {
    let same = |s: String| s;
    let bare = |s: &str| s.to_owned();
    assert_eq!(
        translated("select count(*) from (select 1 as x)", &same, &bare),
        "select count(*) AS \"COUNT(*)\" from (select 1 as x)"
    );
    assert_eq!(translated("select 1 as A", &same, &bare), "select 1 as A");
    assert_eq!(
        translated(
            "create table T(id INT, float FLOAT, b BIT, PRIMARY KEY(id))",
            &same,
            &bare
        ),
        "create table T(\"id\" INT, \"float\" DOUBLE, \"b\" BOOLEAN, PRIMARY KEY(id))"
    );
    assert_eq!(
        translated(
            "insert into T (id, \"x\", name) values (1, 2, CURRENT_TIMESTAMP())",
            &same,
            &bare
        ),
        "insert into T (\"id\", \"x\", \"name\") values (1, 2, CURRENT_TIMESTAMP)"
    );
    assert_eq!(
        translated("Drop schema S if exists cascade", &same, &bare),
        "Drop schema if exists S cascade"
    );
    assert_eq!(
        translated("create schema S", &same, &bare),
        "Create schema if not exists S"
    );
    assert_eq!(
        translated("create schema if not exists S", &same, &bare),
        "create schema if not exists S"
    );
    assert_eq!(translated("SELECT H2VERSION( )", &same, &bare), "SELECT '2.1.214'");
}

#[test]
fn a_bound_payload_is_split_by_its_database_and_a_file_url_is_a_bound_pointer() {
    use crate::dialect::{DataPayload, inline_rows};
    let d = DuckDb::new();
    let data = |placed: bool| {
        let mut outputs = vec![OutputCol {
            name: "data".into(),
            r#type: SqlType::Scalar(Scalar::Json),
            nullable: true,
            origin: Origin::Physical,
        }];
        if placed {
            outputs.push(OutputCol {
                name: lite_sql::SourceUrl::PLACE.into(),
                r#type: SqlType::Scalar(Scalar::Bigint),
                nullable: false,
                origin: Origin::Physical,
            });
        }
        lite_sql::SourceUrl {
            url: "data:application/json,[]".into(),
            alias: "u0".into(),
            outputs,
            form: lite_sql::SourceUrlForm::Elements,
        }
    };
    // main's DataPayload: the elements' one array, bound; a negative count bound before refused
    let payload = DataPayload::new(data(true), vec!["1".into(), "{\"a\":'x'}".into()], 0, false).unwrap();
    assert_eq!(payload.array(), "[1,{\"a\":'x'}]");
    assert_eq!(payload.column_names(), ["data", "u_frame_ord__"]);
    assert_eq!(
        DataPayload::new(data(false), Vec::new(), -1, false)
            .unwrap_err()
            .message,
        "a payload's characters bound before it: -1"
    );
    // DuckDB's: one bound parameter json_each splits, each element its JSON, its place the array's key
    let SqlSource::SourceUrl(bound) = SqlDialect::deliver(&d, &payload).unwrap() else {
        panic!("DuckDB binds a payload")
    };
    let mut w = SqlWriter::new();
    d.source_url_source(&mut w, &bound).unwrap();
    let st = w.into_statement().unwrap();
    assert_eq!(
        st.sql,
        "SELECT legend_payload.value AS data, CAST(legend_payload.key AS BIGINT) AS u_frame_ord__ FROM \
         json_each(CAST(? AS JSON)) AS legend_payload"
    );
    assert_eq!(
        list_text(&st.binds),
        "[Bind[parameter=, binding=Payload[json=[1,{\"a\":'x'}]]]]"
    );
    // a data: source reaching a dialect that reads none itself (H2 delivers the statement's own rows) is refused as
    // unread, the same on every database
    let mut w = SqlWriter::new();
    assert_eq!(
        crate::H2::new()
            .source_url_source(&mut w, &data(false))
            .unwrap_err()
            .message,
        "the data: source 'data:application/json,[]' reached a render unread: a planned statement reads it as its \
         dialect delivers it (planner.DataSources)"
    );
    // the statement's own rows: an element a JSON cast, its place a number; the empty payload one typed row, removed
    let SqlSource::Values { rows, columns, .. } = inline_rows(&payload).unwrap() else {
        panic!("rows")
    };
    assert_eq!(
        (rows.len(), columns.as_slice()),
        (2, ["data".to_owned(), "u_frame_ord__".to_owned()].as_slice())
    );
    let empty = DataPayload::new(data(false), Vec::new(), 0, false).unwrap();
    let SqlSource::Subselect { alias, .. } = inline_rows(&empty).unwrap() else {
        panic!("the empty payload's select")
    };
    assert_eq!(alias, "u0");
    // file: a bound pointer, its location the runner's to admit; another scheme has no reader
    let mut w = SqlWriter::new();
    d.source_url(&mut w, "file:///tmp/a%20b//c.json").unwrap();
    let st = w.into_statement().unwrap();
    assert_eq!(st.sql, "SELECT json AS data FROM read_json_objects(?)");
    assert_eq!(
        list_text(&st.binds),
        "[Bind[parameter=, binding=Source[location=file:///tmp/a%20b//c.json]]]"
    );
    let mut w = SqlWriter::new();
    assert_eq!(
        d.source_url(&mut w, "http://x").unwrap_err().message,
        "sourceUrl reached a dialect without an external-source encoding: http://x"
    );
}

#[test]
fn a_subquery_is_written_on_one_line_and_inline_mode_is_restored() {
    let d = DuckDb::new();
    let inner = query(select(vec![proj(int_lit(1), None)], table("T", "t1")));
    let mut s = select(Vec::new(), table("A", "t0"));
    s.r#where = Some(SqlExpr::Exists {
        subquery: Box::new(inner),
        r#type: TypeFact::Unknown,
    });
    s.limit = Some(1);
    let text = SqlDialect::render(&d, query(s.clone())).unwrap();
    assert_eq!(
        text,
        "SELECT *\nFROM A AS t0\nWHERE EXISTS (SELECT 1 FROM T AS t1)\nLIMIT 1"
    );
    assert_eq!(
        SqlDialect::render_inline(&d, query(s)).unwrap(),
        "SELECT * FROM A AS t0 WHERE EXISTS (SELECT 1 FROM T AS t1) LIMIT 1"
    );
    assert!(!d.ansi_state().inline.get());
}

#[test]
fn the_pass_pipeline_runs_in_javas_order() {
    let d = DuckDb::new();
    let names: Vec<&str> = ansi::render_passes(&d).iter().map(|p| p.name()).collect();
    assert_eq!(
        names,
        [
            "DateTimeText.Expansion",
            "DateTimeCanonText.Expansion",
            "CellTexts.Expansion",
            "CellTexts.Rest",
            "CarrierStrategies",
            "QuantileOrder",
            "UnqualifyPivotArgs",
            "FoldToListReduce",
            "CheckedDefectsToLists",
            "SubstringClamp",
            "ConstantKeysAsExpressions",
            "OuterJoinSubqueryFilters",
            "SelectMerge",
            "SelectLayers",
            "VariantEgress",
            "StoredReads",
        ]
    );
    // the compatibility edge's DuckDB with the corpus's flag (the upstream style; the product's runs no scan order)
    let scan = crate::upstream::styled(
        DuckDb::new(),
        crate::upstream::Style::Upstream {
            engine_scan_order: true,
        },
    );
    let names: Vec<&str> = ansi::render_passes(&scan).iter().map(|p| p.name()).collect();
    // its spelling passes first (main's `spellingPasses()`, PurePrintForms with its TdsNullCells: 2026-11-30, the
    // upstream style), then the product's list with the scan order after SelectLayers: [13..17] (one pass fewer before
    // them since FLOAT_CANON's expansion went on main, `8a718b128`, four more since the texts' passes ran first, one
    // fewer since FLOAT_SHORTEST_TEXT's went on main, `3a77e88968`, merged 2026-12-02)
    assert_eq!(names[..2], ["PurePrintForms", "PurePrintForms.TdsNullCells"]);
    assert_eq!(
        names[13..17],
        [
            "OuterJoinSubqueryFilters",
            "SelectMerge",
            "SelectLayers",
            "StableScanOrder"
        ]
    );
    assert_eq!(names.len(), 19, "{names:?}");
}

#[test]
fn a_computed_frame_offset_is_written_inside_its_check() {
    // main's fa9ecbe27 (FrameGuard, writeBound): (3 - 1) PRECEDING, the window inside the CASE the database works out
    let v = SqlExpr::Column(lite_sql::Column {
        table: Some("t0".into()),
        name: "V".into(),
        r#type: TypeFact::Typed {
            r#type: SqlType::Scalar(Scalar::Bigint),
            nullable: true,
        },
        origin: Some(Origin::Physical),
    });
    let offset = call(SqlFn::Minus, vec![int_lit(3), int_lit(1)]);
    let w = crate::build::window_call(
        lite_sql::SqlAgg::Reducer(crate::build::reducer(lite_sql::AggFn::Sum, vec![v], false, Vec::new())),
        vec![col("t0", "P", Origin::Physical)],
        vec![SortKey {
            expr: col("t0", "O", Origin::Physical),
            ascending: true,
            null_order: None,
            output_name: None,
        }],
        Some(lite_sql::Frame {
            kind: lite_sql::FrameKind::Rows,
            from: lite_sql::Bound::ComputedPreceding {
                offset: Box::new(offset),
            },
            to: lite_sql::Bound::CurrentRow,
            checked: false,
        }),
    );
    let s = select(vec![proj(w, Some("s"))], table("T", "t0"));
    let st = SqlDialect::render_statement(&DuckDb::new(), query(s)).unwrap();
    let sql = &st.sql;
    assert!(sql.contains("ROWS BETWEEN (3 - 1) PRECEDING AND CURRENT ROW"), "{sql}");
    assert!(sql.starts_with("SELECT CASE WHEN -(3 - 1) > 0 THEN error("), "{sql}");
    // its two raises are kinds, the statement's sites (main's 637765d6bc, merged 2026-11-30)
    assert!(sql.contains("\u{1c}LG#1") && sql.contains("\u{1c}LG#2"), "{sql}");
    assert_eq!(
        list_text(&st.sites),
        "[RaiseSite[n=1, kind=WINDOW_FRAME_INVERTED, operands=[]], RaiseSite[n=2, kind=WINDOW_FRAME_OFFSET_INVALID, \
         operands=[]]]"
    );
}

#[test]
fn a_tagged_value_or_list_reaching_a_renderer_is_refused_by_name() {
    // main's AnsiSqlRenderer.tagged and its TaggedList arm (the dialect seam's form of 2026-11-30 carries them here):
    // a DialectCapability naming the candidates' count and the distinct (kind, slot) pairs' kinds, the channels' kinds
    let candidate = |kind: &str, slot: Scalar, value: SqlExpr| lite_sql::TaggedCandidate {
        kind: kind.to_owned(),
        slot: SqlType::Scalar(slot),
        value,
    };
    let tagged = crate::build::tagged(
        int_lit(1),
        col("t0", "d", Origin::Physical),
        vec![
            candidate("Integer", Scalar::Bigint, int_lit(3)),
            candidate("Integer", Scalar::Bigint, int_lit(1)),
            candidate("Integer", Scalar::Double, int_lit(2)),
            candidate("Float", Scalar::Double, col("t0", "d", Origin::Physical)),
        ],
    )
    .unwrap();
    // the slots are the distinct pairs, nullable where a candidate is
    assert!(
        matches!(tagged.r#type(), TypeFact::Typed { r#type: SqlType::Tagged { slots }, nullable: true }
        if slots.len() == 3)
    );
    let channel = |kind: &str, slot: Scalar| lite_sql::TaggedChannel {
        kind: kind.to_owned(),
        slot: SqlType::Scalar(slot),
        values: crate::build::array_lit(vec![int_lit(1)]),
    };
    let ints = || crate::build::array_lit(vec![int_lit(1)]);
    let list = crate::build::tagged_list(
        ints(),
        ints(),
        ints(),
        vec![channel("Integer", Scalar::Bigint), channel("String", Scalar::Varchar)],
        None,
        lite_sql::TaggedOrder::Position,
    )
    .unwrap();
    // a (kind, slot) pair twice is the constructor's refusal, as Java's taggedListType's
    let twice = crate::build::tagged_list(
        ints(),
        ints(),
        ints(),
        vec![channel("Integer", Scalar::Bigint), channel("Integer", Scalar::Bigint)],
        None,
        lite_sql::TaggedOrder::Position,
    )
    .unwrap_err();
    assert_eq!(
        (twice.class, twice.message.as_str()),
        (
            Refusal::ILLEGAL_ARGUMENT,
            "a tagged list's channels are distinct (kind, slot) pairs; Slot[kind=Integer, type=BIGINT] twice"
        )
    );
    let d = DuckDb::new();
    let r = d.expr(&mut SqlWriter::new(), &tagged, 0).unwrap_err();
    assert_eq!(
        (r.class, r.message.as_str()),
        (
            Refusal::DIALECT_CAPABILITY,
            "a tagged value reached the renderer: a mixed max, min, greatest, least or mode is returned, compared or \
             printed, and any other consumer of it is not lowered (4 candidates of kinds [Integer, Integer, Float])"
        )
    );
    let r = d.expr(&mut SqlWriter::new(), &list, 0).unwrap_err();
    assert_eq!(
        (r.class, r.message.as_str()),
        (
            Refusal::DIALECT_CAPABILITY,
            "a tagged list reached the renderer: a mixed list is returned, sorted, deduplicated, searched, indexed, \
             mapped or printed, and any other consumer of it is not lowered (channels of kinds [Integer, String])"
        )
    );
    // main's MongoDb: an illegal state, without the counts
    let m = crate::MongoDb::new();
    let r = m.expr(&mut SqlWriter::new(), &tagged, 0).unwrap_err();
    assert_eq!(
        (r.class, r.message.as_str()),
        (
            Refusal::ILLEGAL_STATE,
            "a tagged value reached the renderer: a mixed max, min, greatest, least or mode is returned, compared or \
             printed, and any other consumer of it is not lowered"
        )
    );
    let r = m.expr(&mut SqlWriter::new(), &list, 0).unwrap_err();
    assert_eq!(r.class, Refusal::ILLEGAL_STATE);
    assert!(
        r.message
            .starts_with("a tagged list reached the renderer: a mixed list is returned")
    );
}

#[test]
fn a_floats_nan_is_nan_whatever_sign_printf_writes() {
    // main's 2486d71a0e (G10, merged 2026-12-02), main's answer on its jars: `-nan` and `nan` are both `NaN`
    let d = SqlExpr::Column(Column {
        table: Some("t0".into()),
        name: "d".into(),
        r#type: typed(Scalar::Double),
        origin: Some(Origin::Physical),
    });
    assert_eq!(
        render(call(SqlFn::FloatToText, vec![d])),
        "replace(regexp_replace(REPLACE(rtrim(REPLACE(REPLACE(printf('%.6f', t0.d), '-0.000000', '0.000000'), \
         '.000000', '.#'), '0'), '#', '0'), '-?nan', 'NaN'), 'inf', 'Infinity')"
    );
}
