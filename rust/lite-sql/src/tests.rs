// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Every tag family round-trips, text to MIR to text, byte for byte; an unknown tag or constant is refused by name.
//! The samples are MirJson as Java's writer spells it: every field, in its order, null for an absent value (but those
//! main's MirJson writes only when set: a values' payload, a frame's checked; a select's having, qualify and offset, a
//! membership's rows, a checked one's stated size).

use crate::*;
use lite_json::{Node, Obj, parse_with_depth, to_compact};

// ---------------------------------------------------------------- building MirJson text

/// `{"k":v,...}`, each `v` already JSON.
fn o(fields: &[(&str, &str)]) -> String {
    let body: Vec<String> = fields.iter().map(|(k, v)| format!("\"{k}\":{v}")).collect();
    format!("{{{}}}", body.join(","))
}

/// An object whose first field is its tag.
fn t(tag: &str, fields: &[(&str, &str)]) -> String {
    let tag = s(tag);
    let mut all = vec![("_type", tag.as_str())];
    all.extend_from_slice(fields);
    o(&all)
}

/// An expression: its tag, its type fact, then its fields.
fn e(tag: &str, fact: &str, fields: &[(&str, &str)]) -> String {
    let tag = s(tag);
    let mut all = vec![("_type", tag.as_str()), ("type", fact)];
    all.extend_from_slice(fields);
    o(&all)
}

fn s(v: &str) -> String {
    format!("\"{v}\"")
}

fn a(items: &[&str]) -> String {
    format!("[{}]", items.join(","))
}

fn scalar(name: &str) -> String {
    t("scalar", &[("name", &s(name))])
}

fn typed(sql: &str, nullable: bool) -> String {
    t("typed", &[("sqlType", sql), ("nullable", &nullable.to_string())])
}

fn bigint() -> String {
    typed(&scalar("BIGINT"), false)
}

fn unknown_fact() -> String {
    t("unknown", &[])
}

fn int_lit(v: i64) -> String {
    e("intLit", &bigint(), &[("value", &v.to_string())])
}

fn str_lit(v: &str) -> String {
    e("stringLit", &typed(&scalar("VARCHAR"), false), &[("value", &s(v))])
}

fn bool_lit() -> String {
    e("boolLit", &typed(&scalar("BOOLEAN"), false), &[("value", "true")])
}

fn col(name: &str) -> String {
    e(
        "column",
        &typed(&scalar("BIGINT"), true),
        &[("table", &s("t0")), ("name", &s(name)), ("origin", &s("PHYSICAL"))],
    )
}

fn arr_lit() -> String {
    e(
        "arrayLit",
        &typed(&t("array", &[("element", &scalar("BIGINT"))]), false),
        &[("elements", &a(&[&int_lit(1)]))],
    )
}

fn out_col(name: &str) -> String {
    o(&[
        ("name", &s(name)),
        ("type", &scalar("BIGINT")),
        ("nullable", "false"),
        ("origin", &s("DERIVED")),
    ])
}

fn sort_key() -> String {
    o(&[
        ("expr", &col("a")),
        ("ascending", "false"),
        ("nullOrder", &s("NULLS_LAST")),
        ("outputName", "null"),
    ])
}

fn reducer_agg() -> String {
    e(
        "reducer",
        &bigint(),
        &[
            ("fn", &s("SUM")),
            ("args", &a(&[&col("a")])),
            ("distinct", "false"),
            ("orderBy", &a(&[&sort_key()])),
        ],
    )
}

fn quoting() -> String {
    o(&[("schema", "false"), ("table", "true")])
}

fn plain(kind: &str) -> String {
    t("plain", &[("kind", &s(kind))])
}

/// The smallest select: one literal projected, FROM-less -- no HAVING, QUALIFY or OFFSET, which main's MirJson does not
/// write when a select has none (merged 2026-11-30 at `8d6bc27c5`).
fn select() -> String {
    let projection = o(&[("expr", &int_lit(1)), ("alias", &s("x")), ("out", &out_col("x"))]);
    t(
        "select",
        &[
            ("projections", &a(&[&projection])),
            ("distinct", "false"),
            ("from", &t("dual", &[])),
            ("where", "null"),
            ("groupBy", "[]"),
            ("orderBy", "[]"),
            ("limit", "null"),
            ("outputs", &a(&[&out_col("x")])),
        ],
    )
}

/// A Float literal's fact on a target that computes with the double (`SqlTyping.T_DOUBLE`), which its constructor
/// keeps: any other is the DECIMAL of its digits (main's register S20, merged 2026-11-30).
fn double() -> String {
    typed(&scalar("DOUBLE"), false)
}

fn select_from(from: &str) -> String {
    t(
        "select",
        &[
            ("projections", "[]"),
            ("distinct", "true"),
            ("from", from),
            ("where", &bool_lit()),
            ("groupBy", &a(&[&col("a")])),
            ("having", &bool_lit()),
            ("qualify", &bool_lit()),
            ("orderBy", &a(&[&sort_key()])),
            ("limit", "10"),
            ("offset", "0"),
            ("outputs", &a(&[&out_col("a")])),
        ],
    )
}

fn table() -> String {
    // stored types in no sorted order: the map keeps its own
    let stored = o(&[
        ("b", &t("sized", &[("kind", &s("VARCHAR")), ("size", "200")])),
        ("a", &plain("BIGINT")),
    ]);
    t(
        "table",
        &[
            ("name", &s("db.T")),
            ("alias", &s("t0")),
            ("outputs", &a(&[&out_col("a")])),
            ("call", "false"),
            ("storedTypes", &stored),
            ("quoting", &quoting()),
        ],
    )
}

fn lambda() -> String {
    e(
        "lambda",
        &unknown_fact(),
        &[("params", &a(&[&s("x"), &s("y")])), ("body", &col("x"))],
    )
}

fn frame(from: &str, to: &str) -> String {
    o(&[("kind", &s("ROWS")), ("from", from), ("to", to)])
}

fn window(r#fn: &str, frame: &str) -> String {
    e(
        "windowCall",
        &bigint(),
        &[
            ("fn", r#fn),
            ("partitionBy", &a(&[&col("a")])),
            ("orderBy", &a(&[&sort_key()])),
            ("frame", frame),
        ],
    )
}

// ---------------------------------------------------------------- round trips

/// `text` read and written back is `text`, byte for byte.
fn round_trip<T>(text: &str, read: fn(&Obj) -> Result<T, Error>, write: fn(&T) -> Node) -> T {
    let node = parse_with_depth(text, MAX_DEPTH).unwrap_or_else(|e| panic!("{e}: {text}"));
    assert_eq!(to_compact(&node), text, "the sample is not compact MirJson");
    let value = read(node.as_obj().unwrap()).unwrap_or_else(|e| panic!("{e}: {text}"));
    assert_eq!(to_compact(&write(&value)), text);
    // ... and NO KEY IS DROPPED (stage R, step R3): every object of the sample, given a key no record has, is refused
    // by that key's name -- so every sample of every `every_*_round_trips` test below, which between them hold every
    // tag of every kind, proves the rule for its objects
    no_key_is_dropped(&node, read);
    value
}

/// A key no record of main's has.
const NO_KEY: &str = "noSuchKey";

/// How many objects `node` holds that are RECORDS (a map's object -- `storedTypes`, by column -- has names for keys).
fn records(node: &Node, under: Option<&str>) -> usize {
    match node {
        Node::Obj(o) => {
            usize::from(under != Some("storedTypes")) + o.iter().map(|(k, v)| records(v, Some(k))).sum::<usize>()
        }
        Node::Arr(items) => items.iter().map(|v| records(v, under)).sum(),
        _ => 0,
    }
}

/// `node` with [`NO_KEY`] put in its `at`-th record (in the order [`records`] counts), first or last among its keys.
fn with_no_key(node: &Node, under: Option<&str>, at: &mut isize, first: bool) -> Node {
    match node {
        Node::Obj(o) => {
            let here = under != Some("storedTypes") && {
                *at -= 1;
                *at == -1
            };
            let mut out = Obj::new();
            if here && first {
                out.insert(NO_KEY, Node::Null);
            }
            for (k, v) in o.iter() {
                out.insert(k, with_no_key(v, Some(k), at, first));
            }
            if here && !first {
                out.insert(NO_KEY, Node::Bool(true));
            }
            Node::Obj(out)
        }
        Node::Arr(items) => Node::Arr(items.iter().map(|v| with_no_key(v, under, at, first)).collect()),
        other => other.clone(),
    }
}

/// Every record of `node` (the first 300 and the last 300 of a sample that holds more), given a key that is none of
/// its kind's, is refused by that key's name; the number of records held to it.
fn no_key_is_dropped<T>(node: &Node, read: fn(&Obj) -> Result<T, Error>) -> usize {
    let n = records(node, None);
    let mut held = 0;
    for i in (0..n).filter(|i| *i < 300 || *i + 300 >= n) {
        for first in [true, false] {
            let mutated = with_no_key(node, None, &mut (i as isize), first);
            match read(mutated.as_obj().unwrap()) {
                Err(e) if e.0.starts_with(&format!("unknown key '{NO_KEY}' of ")) => {}
                Err(e) => panic!("record {i} of {n} with a key of no record's: refused, not by the key: {}", e.0),
                Ok(_) => panic!(
                    "record {i} of {n} was read with a key of no record's DROPPED: {}",
                    to_compact(&mutated)
                ),
            }
        }
        held += 1;
    }
    held
}

fn expr(text: &str) -> SqlExpr {
    round_trip(text, read_expr, write_expr)
}

fn query(text: &str) -> SqlQuery {
    round_trip(text, read_query, write_query)
}

fn refusal<T: std::fmt::Debug>(text: &str, read: fn(&Obj) -> Result<T, Error>) -> String {
    let node = parse_with_depth(text, MAX_DEPTH).unwrap();
    read(node.as_obj().unwrap()).expect_err("refused").0
}

#[test]
fn every_expression_tag_round_trips() {
    let struct_lit = e(
        "structLit",
        &unknown_fact(),
        &[(
            "fields",
            &a(&[
                &o(&[
                    ("name", &s("f")),
                    ("value", &int_lit(1)),
                    ("declared", &scalar("BIGINT")),
                ]),
                &o(&[("name", &s("g")), ("value", &str_lit("v")), ("declared", "null")]),
            ]),
        )],
    );
    let hoist = o(&[
        ("path", &a(&[&s("a"), &s("b")])),
        ("envelope", &col("e")),
        ("toMany", "true"),
    ]);
    let ranking = t("rankingFn", &[("fn", &s("ROW_NUMBER")), ("args", "[]")]);
    let samples = [
        e("rowOrder", &bigint(), &[("table", &s("t0"))]),
        e(
            "storedRead",
            &typed(&scalar("VARCHAR"), true),
            &[("column", &col("a")), ("stored", &plain("OTHER"))],
        ),
        e(
            "reduceCollection",
            &unknown_fact(),
            &[
                ("reducer", &s("STRING_AGG")),
                ("collection", &arr_lit()),
                ("extras", &a(&[&str_lit(",")])),
            ],
        ),
        e(
            "membership",
            &unknown_fact(),
            &[("needle", &int_lit(1)), ("collection", &arr_lit())],
        ),
        e(
            "membership",
            &unknown_fact(),
            &[
                ("needle", &int_lit(1)),
                ("collection", &arr_lit()),
                ("rows", &e("scalarSubquery", &bigint(), &[("subquery", &select())])),
            ],
        ),
        col("a"),
        e(
            "starExcept",
            &unknown_fact(),
            &[("table", "null"), ("except", &a(&[&s("a")]))],
        ),
        e("star", &unknown_fact(), &[("table", &s("t0"))]),
        str_lit("it's \\\"quoted\\\", \\\\ \\n \\u0001 é ∑"),
        int_lit(i64::MIN),
        e("floatLit", &double(), &[("value", &s("1.0E10"))]),
        e(
            "floatLit",
            &typed(&t("decimal", &[("precision", "4"), ("scale", "2")]), false),
            &[("value", &s("19.75"))],
        ),
        e("decimalLit", &unknown_fact(), &[("value", &s("-1.230E+5"))]),
        bool_lit(),
        e("nullLit", &t("bottom", &[]), &[]),
        e("dateLit", &unknown_fact(), &[("iso", &s("2024-02-29"))]),
        e("group", &bigint(), &[("inner", &int_lit(1))]),
        e(
            "planParam",
            &unknown_fact(),
            &[
                ("name", &s("p")),
                ("kind", &s("STRICT_DATE")),
                ("optional", "true"),
                ("declared", &s("DATE_TIME")),
            ],
        ),
        e(
            "formatLit",
            &unknown_fact(),
            &[(
                "parts",
                &a(&[&t("part", &[("part", &s("YEAR4"))]), &t("text", &[("s", &s("-"))])]),
            )],
        ),
        e("datePartLit", &unknown_fact(), &[("part", &s("ISO_DAY_OF_WEEK"))]),
        e("jsonKindLit", &unknown_fact(), &[("kind", &s("UNSIGNED_INTEGER"))]),
        e("typeNameLit", &unknown_fact(), &[("scalar", &s("TIMESTAMPTZ"))]),
        e(
            "timestampLit",
            &unknown_fact(),
            &[("iso", &s("2024-01-02T03:04:05.123456"))],
        ),
        e("timeLit", &unknown_fact(), &[("iso", &s("03:04:05"))]),
        e(
            "orderedListAgg",
            &unknown_fact(),
            &[("value", &col("a")), ("orderBy", &col("b"))],
        ),
        arr_lit(),
        struct_lit.clone(),
        e("structGet", &bigint(), &[("source", &struct_lit), ("field", &s("f"))]),
        e(
            "call",
            &bigint(),
            &[("fn", &s("PLUS")), ("args", &a(&[&int_lit(1), &int_lit(2)]))],
        ),
        e(
            "caseExpr",
            &bigint(),
            &[
                ("whens", &a(&[&o(&[("condition", &bool_lit()), ("then", &int_lit(1))])])),
                ("otherwise", "null"),
                ("reason", &s("judge_nanos")),
            ],
        ),
        e("exists", &unknown_fact(), &[("subquery", &select())]),
        e(
            "inSubquery",
            &unknown_fact(),
            &[("value", &int_lit(1)), ("subquery", &select())],
        ),
        e(
            "checkedDefects",
            &unknown_fact(),
            &[("own", &int_lit(1)), ("hoists", &a(&[&hoist]))],
        ),
        e(
            "checkedChildValue",
            &unknown_fact(),
            &[("envelope", &col("e")), ("toMany", "false")],
        ),
        e(
            "quantified",
            &unknown_fact(),
            &[
                ("value", &int_lit(1)),
                ("comparison", &s("LESS")),
                ("quantifier", &s("ALL")),
                ("subquery", &select()),
            ],
        ),
        e("scalarSubquery", &bigint(), &[("subquery", &select())]),
        e(
            "checkedOne",
            &bigint(),
            &[
                ("list", &arr_lit()),
                ("scalarCarrier", "true"),
                ("atLeastOnly", "false"),
            ],
        ),
        e(
            "checkedOne",
            &bigint(),
            &[
                ("list", &arr_lit()),
                ("scalarCarrier", "false"),
                ("atLeastOnly", "false"),
                ("statedSize", "2"),
            ],
        ),
        e("compactList", &unknown_fact(), &[("list", &arr_lit())]),
        e(
            "raiseText",
            &typed(&scalar("VARCHAR"), false),
            &[
                ("kind", &s("SIZE_NOT_MULTIPLICITY")),
                ("operands", &a(&[&int_lit(1), &str_lit("f")])),
            ],
        ),
        e(
            "jsonObject",
            &unknown_fact(),
            &[("kv", &a(&[&str_lit("k"), &int_lit(1)]))],
        ),
        e("jsonArray", &unknown_fact(), &[("elements", &a(&[&int_lit(1)]))]),
        e(
            "jsonArrayAgg",
            &unknown_fact(),
            &[("value", &col("a")), ("orderKeys", &a(&[&sort_key()]))],
        ),
        window(&ranking, "null"),
        lambda(),
        e(
            "cast",
            &unknown_fact(),
            &[
                ("value", &int_lit(1)),
                ("target", &t("decimal", &[("precision", "38"), ("scale", "2")])),
                ("reason", &s("conform")),
            ],
        ),
        e(
            "foldCall",
            &unknown_fact(),
            &[
                ("source", &arr_lit()),
                ("lambda", &lambda()),
                ("init", &int_lit(0)),
                ("accIsList", "false"),
                ("homogeneous", "true"),
            ],
        ),
        reducer_agg(),
        e("keyCell", &unknown_fact(), &[("cell", "0")]),
    ];
    let mut tags: Vec<&str> = samples.iter().map(|text| expr_tag(&expr(text))).collect();
    tags.sort_unstable();
    // a tag may have more than one sample: an optional field set and not (a membership's rows, a checked one's stated
    // size), a Float literal's two kinds (main's, merged 2026-11-30)
    tags.dedup();
    let mut all = EXPR_TAGS.to_vec();
    all.sort_unstable();
    assert_eq!(tags, all, "one sample per expression tag");
}

/// A tagged value in the dialect seam's form: two candidates of the same kind and slot and one of another (its type's
/// slots the distinct pairs).
fn tagged_value() -> String {
    let slot = |kind: &str, sql: &str| o(&[("kind", &s(kind)), ("type", &scalar(sql))]);
    let candidate =
        |kind: &str, sql: &str, value: &str| o(&[("kind", &s(kind)), ("slot", &scalar(sql)), ("value", value)]);
    let slots = a(&[&slot("Integer", "BIGINT"), &slot("Float", "DOUBLE")]);
    e(
        "tagged",
        &typed(&t("tagged", &[("slots", &slots)]), true),
        &[
            ("tag", &int_lit(1)),
            ("comparable", &col("a")),
            (
                "candidates",
                &a(&[
                    &candidate("Integer", "BIGINT", &int_lit(3)),
                    &candidate("Integer", "BIGINT", &int_lit(1)),
                    &candidate("Float", "DOUBLE", &col("a")),
                ]),
            ),
        ],
    )
}

/// A tagged list in the dialect seam's form: two channels, its rows absent or present, in an order.
fn tagged_list(rows: &str, order: &str) -> String {
    let channel = |kind: &str, sql: &str| o(&[("kind", &s(kind)), ("slot", &scalar(sql)), ("values", &arr_lit())]);
    let slots = a(&[
        &o(&[("kind", &s("Integer")), ("type", &scalar("BIGINT"))]),
        &o(&[("kind", &s("String")), ("type", &scalar("VARCHAR"))]),
    ]);
    let element = t("tagged", &[("slots", &slots)]);
    e(
        "taggedList",
        &typed(&t("array", &[("element", &element)]), false),
        &[
            ("positions", &arr_lit()),
            ("tags", &arr_lit()),
            ("comparable", &arr_lit()),
            (
                "channels",
                &a(&[&channel("Integer", "BIGINT"), &channel("String", "VARCHAR")]),
            ),
            ("rows", rows),
            ("order", &s(order)),
        ],
    )
}

#[test]
fn a_tagged_value_and_list_cross_the_seam_in_its_own_form() {
    // MirJson's seam form (the port's extension of 2026-11-30): every component, read and written back byte for byte
    let SqlExpr::Tagged { candidates, .. } = expr(&tagged_value()) else {
        panic!("not a tagged value")
    };
    assert_eq!(candidates.len(), 3);
    assert_eq!(expr_tag(&expr(&tagged_value())), "tagged");
    let rows = e(
        "scalarSubquery",
        &bigint(),
        &[(
            "subquery",
            &t(
                "select",
                &[
                    ("projections", "[]"),
                    ("distinct", "false"),
                    ("from", &t("dual", &[])),
                    ("where", "null"),
                    ("groupBy", "[]"),
                    ("orderBy", "[]"),
                    ("limit", "null"),
                    ("outputs", "[]"),
                ],
            ),
        )],
    );
    for (rows, order) in [("null", "POSITION"), (rows.as_str(), "COMPARABLE_THEN_TYPE_DESC")] {
        let SqlExpr::TaggedList {
            channels,
            rows: read,
            order: o,
            ..
        } = expr(&tagged_list(rows, order))
        else {
            panic!("not a tagged list")
        };
        assert_eq!(channels.len(), 2);
        assert_eq!(read.is_some(), rows != "null");
        assert_eq!(o.as_str(), order);
    }
    assert_eq!(
        refusal(&tagged_list("null", "SIDEWAYS"), read_expr),
        "unknown tagged list order 'SIDEWAYS'"
    );
    // its tags are the seam's, never an ExprTag
    assert!(SEAM_EXPR_TAGS.iter().all(|t| !EXPR_TAGS.contains(t)));
}

#[test]
fn the_values_read_are_the_records_fields() {
    let SqlExpr::Column(c) = expr(&col("a")) else { panic!() };
    assert_eq!(
        c,
        Column {
            table: Some("t0".to_owned()),
            name: "a".to_owned(),
            r#type: TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Bigint),
                nullable: true
            },
            origin: Some(Origin::Physical),
        }
    );
    let SqlExpr::IntLit { value, .. } = expr(&int_lit(i64::MAX)) else {
        panic!()
    };
    assert_eq!(value, i64::MAX);
    let SqlExpr::FloatLit { value, .. } = expr(&e("floatLit", &double(), &[("value", &s("4.9E-324"))])) else {
        panic!()
    };
    assert_eq!((value.value(), value.text()), (f64::from_bits(1), "4.9E-324"));
    let SqlExpr::Call { r#fn, args, .. } = expr(&e("call", &bigint(), &[("fn", &s("LIST_FOR_ALL")), ("args", "[]")]))
    else {
        panic!()
    };
    assert_eq!((r#fn, args.len()), (SqlFn::ListForAll, 0));
}

#[test]
fn every_query_tag_round_trips() {
    let SqlQuery::Select(sel) = query(&select()) else {
        panic!()
    };
    assert_eq!((sel.limit, sel.offset, sel.from), (None, None, SqlSource::Dual));
    let SqlQuery::Select(sel) = query(&select_from(&table())) else {
        panic!()
    };
    assert_eq!((sel.limit, sel.offset, sel.distinct), (Some(10), Some(0), true));
    query(&t(
        "union",
        &[
            ("branches", &a(&[&select(), &select()])),
            ("all", "true"),
            ("outputs", &a(&[&out_col("x")])),
        ],
    ));
    let cte = o(&[("name", &s("c")), ("query", &select()), ("materialized", "true")]);
    query(&t(
        "with",
        &[("ctes", &a(&[&cte])), ("body", &select()), ("recursive", "false")],
    ));
}

#[test]
fn every_source_tag_round_trips() {
    let cte = t("cte", &[("name", &s("c")), ("alias", &s("c0")), ("outputs", "[]")]);
    let using = o(&[("agg", &reducer_agg()), ("alias", &s("u")), ("type", "null")]);
    let typed_using = o(&[("agg", &reducer_agg()), ("alias", &s("v")), ("type", &scalar("DOUBLE"))]);
    let sources = [
        table(),
        t(
            "subselect",
            &[("inner", &select()), ("alias", &s("s")), ("frameName", "null")],
        ),
        t(
            "subselect",
            &[
                ("inner", &select()),
                ("alias", &s("s")),
                ("frameName", &s("existsKeys")),
            ],
        ),
        cte.clone(),
        t(
            "join",
            &[
                ("left", &table()),
                ("right", &cte),
                ("kind", &s("LEFT_LATERAL")),
                ("on", &bool_lit()),
                ("outputs", &a(&[&out_col("a")])),
            ],
        ),
        t(
            "join",
            &[
                ("left", &table()),
                ("right", &cte),
                ("kind", &s("CROSS")),
                ("on", "null"),
                ("outputs", "[]"),
            ],
        ),
        t(
            "pivot",
            &[
                ("source", &table()),
                ("on", &a(&[&col("a")])),
                ("in", &a(&[&str_lit("x")])),
                ("named", "[]"),
                ("usings", &a(&[&using, &typed_using])),
                ("alias", &s("p")),
                ("outputs", "[]"),
            ],
        ),
        t(
            "values",
            &[
                (
                    "rows",
                    &a(&[&a(&[&int_lit(1), &str_lit("a")]), &a(&[&int_lit(2), &str_lit("b")])]),
                ),
                ("columns", &a(&[&s("n"), &s("s")])),
                ("alias", &s("v")),
                ("outputs", &a(&[&out_col("n")])),
            ],
        ),
        // main's #179 (`d90f3edeab`, merged 2026-12-16 at `5947f98e7b`): a list's elements with their places
        t(
            "listElements",
            &[
                ("list", &arr_lit()),
                ("alias", &s("le")),
                ("element", &out_col("e")),
                ("ordinal", &out_col("o")),
            ],
        ),
        t("dual", &[]),
        t(
            "sourceUrl",
            &[
                ("url", &s("file:///x.csv")),
                ("alias", &s("u")),
                ("outputs", "[]"),
                ("form", &s("ELEMENTS")),
            ],
        ),
        t(
            "rawSql",
            &[
                ("sql", &s("select 1")),
                ("alias", &s("r")),
                ("outputs", "[]"),
                ("writtenFor", &s("DuckDB")),
            ],
        ),
        t(
            "catalog",
            &[
                ("grid", &s("COLUMNS")),
                ("schemaPattern", &s("s%")),
                ("tablePattern", "null"),
                ("columnPattern", &s("c%")),
                ("alias", &s("c")),
                ("outputs", "[]"),
            ],
        ),
    ];
    for source in &sources {
        round_trip(source, read_source, write_source);
        query(&select_from(source));
    }
    let SqlSource::Table {
        stored_types, quoting, ..
    } = round_trip(&table(), read_source, write_source)
    else {
        panic!()
    };
    let names: Vec<&str> = stored_types.iter().map(|(n, _)| n.as_str()).collect();
    assert_eq!(
        (names, quoting),
        (
            vec!["b", "a"],
            NameQuoting {
                schema: false,
                table: true
            }
        )
    );
}

#[test]
fn every_aggregate_type_fact_and_format_tag_round_trips() {
    for agg in [
        reducer_agg(),
        t("rankingFn", &[("fn", &s("NTILE")), ("args", &a(&[&int_lit(4)]))]),
        t("valueFn", &[("fn", &s("LAG")), ("args", &a(&[&col("a"), &int_lit(1)]))]),
    ] {
        round_trip(&agg, read_agg, write_agg);
    }
    let struct_type = t(
        "struct",
        &[(
            "fields",
            &a(&[
                &o(&[("name", &s("f")), ("type", &scalar("JSON"))]),
                &o(&[("name", &s("g")), ("type", &scalar("DATE"))]),
            ]),
        )],
    );
    let tagged = t(
        "tagged",
        &[(
            "slots",
            &a(&[
                &o(&[("kind", &s("Integer")), ("type", &scalar("BIGINT"))]),
                &o(&[("kind", &s("Float")), ("type", &scalar("DOUBLE"))]),
            ]),
        )],
    );
    for ty in [
        scalar("DECIMAL_TEXT"),
        t("decimal", &[("precision", "18"), ("scale", "0")]),
        t("array", &[("element", &t("array", &[("element", &scalar("VARCHAR"))]))]),
        t("map", &[("key", &scalar("VARCHAR")), ("value", &struct_type)]),
        struct_type.clone(),
        tagged,
    ] {
        round_trip(&ty, read_type, write_type);
    }
    for fact in [
        typed(&scalar("TIME"), true),
        t("bottom", &[]),
        t("raises", &[]),
        unknown_fact(),
    ] {
        round_trip(&fact, read_fact, write_fact);
    }
    let parts: Vec<String> = DateFmtPart::ALL
        .iter()
        .map(|p| t("part", &[("part", &s(p.as_str()))]))
        .collect();
    let parts: Vec<&str> = parts.iter().map(String::as_str).collect();
    expr(&e("formatLit", &unknown_fact(), &[("parts", &a(&parts))]));
}

#[test]
fn every_window_bound_and_number_class_round_trips() {
    let bound = |tag: &str, n: &str, class: &str| t(tag, &[("n", &s(n)), ("numberClass", &s(class))]);
    let interval = |tag: &str| t(tag, &[("n", "3"), ("unit", &s("DAY"))]);
    let ranking = t("rankingFn", &[("fn", &s("RANK")), ("args", "[]")]);
    for (from, to) in [
        (t("unboundedPreceding", &[]), t("currentRow", &[])),
        (t("currentRow", &[]), t("unboundedFollowing", &[])),
        (
            bound("preceding", "-9223372036854775808", "Long"),
            bound("following", "2147483647", "Long"),
        ),
        (
            bound("preceding", "2.5", "Double"),
            bound("following", "1.50E+3", "BigDecimal"),
        ),
        (
            bound("preceding", "1.0E-5", "Double"),
            bound("following", "-0.000", "BigDecimal"),
        ),
        (interval("intervalPreceding"), interval("intervalFollowing")),
    ] {
        expr(&window(&ranking, &frame(&from, &to)));
        expr(&window(&reducer_agg(), &frame(&from, &to)));
    }
    let SqlExpr::WindowCall { frame: Some(f), .. } = expr(&window(
        &ranking,
        &frame(
            &bound("preceding", "7", "Long"),
            &bound("following", "123.4560", "BigDecimal"),
        ),
    )) else {
        panic!()
    };
    assert!(!f.checked && !f.computed() && f.offsets().is_empty());
    assert_eq!(f.from, Bound::Preceding { offset: Offset::Int(7) });
    let Bound::Following { offset: Offset::Dec(d) } = f.to else {
        panic!()
    };
    assert_eq!(d.as_str(), "123.4560");
}

#[test]
fn numbers_keep_the_text_java_wrote() {
    for text in [
        "1.0",
        "-0.0",
        "1.0E10",
        "4.9E-324",
        "1.7976931348623157E308",
        "NaN",
        "Infinity",
        "-Infinity",
    ] {
        expr(&e("floatLit", &double(), &[("value", &s(text))]));
    }
    for text in [
        "0",
        "-0.00",
        "123456789012345678901234567890.123456789",
        "1E+10",
        "1.23E-7",
    ] {
        expr(&e("decimalLit", &unknown_fact(), &[("value", &s(text))]));
    }
    for bad in ["", "1.2.3", "e5", "1e", "1e+", "0x10", "1,5", ".", "-"] {
        assert!(BigDecimal::parse(bad).is_err(), "{bad}");
    }
    for bad in ["", "1.0x", "one"] {
        assert!(Double::parse(bad).is_err(), "{bad}");
    }
    for v in [i64::MIN, -1, 0, i64::MAX] {
        expr(&int_lit(v));
    }
    let not_int = e("keyCell", &unknown_fact(), &[("cell", "2147483648")]);
    assert_eq!(refusal(&not_int, read_expr), "field 'cell' is not an int: 2147483648");
}

#[test]
fn every_column_type_and_ddl_tag_round_trips() {
    for ty in [
        plain("TIMESTAMP_NS"),
        // main's TIMESTAMP_FINEST (#153, 49c17cc978; 2026-12-08, the merge of main at 2a35b99442)
        plain("TIMESTAMP_FINEST"),
        t("sized", &[("kind", &s("VARCHAR")), ("size", "255")]),
        t(
            "scaled",
            &[("kind", &s("DECIMAL")), ("precision", "38"), ("scale", "10")],
        ),
    ] {
        round_trip(&ty, read_column_type, write_column_type);
    }
    let column = |name: &str, ty: &str| {
        o(&[
            ("name", &s(name)),
            ("declaredQuoted", "true"),
            ("type", ty),
            ("notNull", "true"),
            ("primaryKey", "false"),
        ])
    };
    for ddl in [
        t(
            "createTable",
            &[
                ("schema", "null"),
                ("table", &s("T")),
                ("quoting", &quoting()),
                (
                    "columns",
                    &a(&[
                        &column("a", &plain("BIGINT")),
                        &column("b", &t("sized", &[("kind", &s("CHAR")), ("size", "1")])),
                    ]),
                ),
                ("temporary", "true"),
            ],
        ),
        t(
            "dropTable",
            &[("schema", &s("S")), ("table", &s("T")), ("quoting", &quoting())],
        ),
        t("createSchema", &[("schema", &s("S")), ("quoted", "true")]),
        // main's CreateSchema.ifNotExists (#153, 94bae0851c; 2026-12-08): written only when false
        t(
            "createSchema",
            &[("schema", &s("S")), ("quoted", "false"), ("ifNotExists", "false")],
        ),
        t("dropSchema", &[("schema", &s("S")), ("quoted", "false")]),
    ] {
        round_trip(&ddl, read_ddl, write_ddl);
    }
}

#[test]
fn every_dml_tag_round_trips() {
    let target = |tag: &str, rest: &[(&str, &str)]| {
        let mut fields = vec![
            ("schema", "null"),
            ("table", "\"T\""),
            ("quoting", "{\"schema\":true,\"table\":false}"),
        ];
        fields.extend_from_slice(rest);
        t(tag, &fields)
    };
    let columns = a(&[&s("a"), &s("b")]);
    let quoted = a(&[&s("b")]);
    let stored = o(&[("a", &plain("JSON"))]);
    let assignment = o(&[("column", &s("a")), ("quoted", "false"), ("value", &int_lit(1))]);
    for dml in [
        target(
            "insertValues",
            &[
                ("columns", &columns),
                ("quotedColumns", &quoted),
                ("rows", &a(&[&a(&[&int_lit(1), &str_lit("x")])])),
            ],
        ),
        target(
            "insertFromTable",
            &[("columns", &columns), ("quotedColumns", "[]"), ("source", &s("src"))],
        ),
        target("deleteAll", &[]),
        t(
            "createTempTableAs",
            &[
                ("table", &s("tmp")),
                ("query", &select()),
                ("columns", &columns),
                ("staged", "true"),
            ],
        ),
        target(
            "insertSelect",
            &[("columns", &columns), ("quotedColumns", &quoted), ("query", &select())],
        ),
        target(
            "update",
            &[
                ("alias", &s("t")),
                ("storedTypes", &stored),
                ("assignments", &a(&[&assignment])),
                ("where", &bool_lit()),
            ],
        ),
        target(
            "deleteWhere",
            &[("alias", &s("t")), ("storedTypes", "{}"), ("where", "null")],
        ),
        target(
            "merge",
            &[
                ("columns", &columns),
                ("quotedColumns", &quoted),
                ("keys", &a(&[&s("a")])),
                ("query", &select()),
                ("alias", &s("t")),
                ("sourceAlias", &s("s")),
            ],
        ),
        t(
            "createTableAs",
            &[("schema", &s("S")), ("table", &s("snap")), ("query", &select())],
        ),
        target(
            "loadCsv",
            &[
                ("columns", &columns),
                ("quotedColumns", &quoted),
                (
                    "types",
                    &a(&[
                        &plain("INTEGER"),
                        &t("sized", &[("kind", &s("VARCHAR")), ("size", "10")]),
                    ]),
                ),
                ("delimiter", &s(",")),
                ("quote", &s("\\\"")),
                ("sizeLimitMegabytes", "100"),
            ],
        ),
    ] {
        round_trip(&dml, read_dml, write_dml);
    }
}

#[test]
fn an_unknown_tag_or_constant_is_refused_by_name() {
    assert_eq!(
        refusal(&e("nope", &bigint(), &[]), read_expr),
        "unknown expression tag 'nope'"
    );
    assert_eq!(refusal(&t("nope", &[]), read_query), "unknown query tag 'nope'");
    assert_eq!(refusal(&t("nope", &[]), read_source), "unknown source tag 'nope'");
    assert_eq!(refusal(&t("nope", &[]), read_agg), "unknown aggregate tag 'nope'");
    assert_eq!(refusal(&t("nope", &[]), read_type), "unknown SQL type tag 'nope'");
    assert_eq!(refusal(&t("nope", &[]), read_fact), "unknown type fact tag 'nope'");
    assert_eq!(
        refusal(&t("nope", &[]), read_column_type),
        "unknown column type tag 'nope'"
    );
    assert_eq!(refusal(&t("nope", &[]), read_ddl), "unknown DDL statement tag 'nope'");
    assert_eq!(refusal(&t("nope", &[]), read_dml), "unknown DML statement tag 'nope'");
    // a tagged value or list crosses the dialect seam in its own form (2026-11-30): its tag is read, its fields required
    assert_eq!(refusal(&e("tagged", &bigint(), &[]), read_expr), "missing field 'tag'");
    let call = e("call", &bigint(), &[("fn", &s("NOPE")), ("args", "[]")]);
    assert_eq!(refusal(&call, read_expr), "unknown function 'NOPE'");
    assert_eq!(refusal(&scalar("NOPE"), read_type), "unknown scalar type 'NOPE'");
    let bound = t("preceding", &[("n", &s("1")), ("numberClass", &s("Short"))]);
    let ranking = t("rankingFn", &[("fn", &s("RANK")), ("args", "[]")]);
    let windowed = window(&ranking, &frame(&bound, &t("currentRow", &[])));
    assert_eq!(
        refusal(&windowed, read_expr),
        "unknown window bound number class 'Short'"
    );
    let windowed = window(&ranking, &frame(&t("sideways", &[]), &t("currentRow", &[])));
    assert_eq!(refusal(&windowed, read_expr), "unknown window bound tag 'sideways'");
    assert_eq!(refusal(&param(&s("NOPE")), read_expr), "unknown declared kind 'NOPE'");
    let url = t(
        "sourceUrl",
        &[
            ("url", &s("data:,")),
            ("alias", &s("u")),
            ("outputs", "[]"),
            ("form", &s("NOPE")),
        ],
    );
    assert_eq!(refusal(&url, read_source), "unknown form 'NOPE'");
}

#[test]
fn a_narrowly_typed_field_takes_only_its_type() {
    let stored = e(
        "storedRead",
        &bigint(),
        &[("column", &int_lit(1)), ("stored", &plain("OTHER"))],
    );
    assert_eq!(refusal(&stored, read_expr), "a stored read's column is not a column");
    let fold = e(
        "foldCall",
        &bigint(),
        &[
            ("source", &arr_lit()),
            ("lambda", &col("f")),
            ("init", &int_lit(0)),
            ("accIsList", "false"),
            ("homogeneous", "true"),
        ],
    );
    assert_eq!(refusal(&fold, read_expr), "a fold's lambda is not a lambda");
    // (a deferred TDS string's query, a select: the node is gone on main, merged 2026-11-30 at `8d6bc27c5`)
    let using = o(&[
        ("agg", &t("valueFn", &[("fn", &s("LAG")), ("args", "[]")])),
        ("alias", &s("u")),
        ("type", "null"),
    ]);
    let pivot = t(
        "pivot",
        &[
            ("source", &table()),
            ("on", "[]"),
            ("in", "[]"),
            ("named", "[]"),
            ("usings", &a(&[&using])),
            ("alias", &s("p")),
            ("outputs", "[]"),
        ],
    );
    assert_eq!(refusal(&pivot, read_source), "a pivot's aggregate is not a reducer");
    // main's Values.payload is a SourceUrl (b1f4359b8)
    let values = t(
        "values",
        &[
            ("rows", "[]"),
            ("columns", "[]"),
            ("alias", &s("v")),
            ("outputs", "[]"),
            ("payload", &t("dual", &[])),
        ],
    );
    assert_eq!(refusal(&values, read_source), "a payload's source is not a sourceUrl");
}

#[test]
fn an_absent_nullable_field_reads_as_null_and_is_written_as_null() {
    // Java's `getStringOr`/`objOrNull` take a missing field as null; its writer always writes the field
    let missing = o(&[("expr", &col("a")), ("ascending", "true")]);
    let text = t(
        "select",
        &[
            ("projections", "[]"),
            ("distinct", "false"),
            ("from", &t("dual", &[])),
            ("groupBy", "[]"),
            ("orderBy", &a(&[&missing])),
            ("outputs", "[]"),
        ],
    );
    let node = parse_with_depth(&text, MAX_DEPTH).unwrap();
    let q = read_query(node.as_obj().unwrap()).unwrap();
    let written = to_compact(&write_query(&q));
    // main's MirJson (merged 2026-11-30): a select's absent HAVING, QUALIFY and OFFSET are not written, its WHERE and
    // LIMIT are written as null
    assert!(
        written.contains("\"where\":null,\"groupBy\":[],\"orderBy\""),
        "{written}"
    );
    assert!(written.contains("\"nullOrder\":null,\"outputName\":null"), "{written}");
    assert!(written.ends_with("\"limit\":null,\"outputs\":[]}"), "{written}");
    let missing_required = t("cte", &[("name", &s("c")), ("outputs", "[]")]);
    assert_eq!(refusal(&missing_required, read_source), "missing field 'alias'");
    // an output column's origin is no nullable field: Java's reader takes a name only
    let null_origin = o(&[
        ("name", &s("x")),
        ("type", &scalar("BIGINT")),
        ("nullable", "false"),
        ("origin", "null"),
    ]);
    let cte = t(
        "cte",
        &[("name", &s("c")), ("alias", &s("c0")), ("outputs", &a(&[&null_origin]))],
    );
    assert_eq!(refusal(&cte, read_source), "field 'origin' is null, not a string");
}

#[test]
fn every_name_table_is_javas() {
    fn names<T: Copy + PartialEq + std::fmt::Debug>(
        all: &[T],
        as_str: fn(T) -> &'static str,
        from_name: fn(&str) -> Option<T>,
    ) -> usize {
        for &v in all {
            assert_eq!(from_name(as_str(v)), Some(v));
            assert!(
                as_str(v)
                    .bytes()
                    .all(|b| b.is_ascii_uppercase() || b.is_ascii_digit() || b == b'_')
            );
        }
        assert_eq!(from_name("NOPE"), None);
        assert_eq!(
            from_name(&as_str(all[0]).to_lowercase()),
            None,
            "names are case-sensitive"
        );
        all.len()
    }
    // 181 -> 182 (2026-11-10): main's SqlFn.LIST_AT (2026-11-03), merged into the port; 182 -> 184 (2026-11-23):
    // main's BINARY_COLLATE (d8276418e) and DECIMAL_TO_TEXT (a58084cd9), merged at 4dfbb5b76; 184 -> 199 (2026-11-30):
    // main's seventeen new functions, FLOAT_CANON gone and FLOAT_PRINT renamed, merged at 8d6bc27c5; 199 -> 197
    // (2026-12-02): FLOOR_RAW and FLOAT_SHORTEST_TEXT gone on main (`3a77e88968`), merged at f9d7c7c530; 197 -> 198
    // (2026-12-16): main's NULLIF (#250), merged at 5947f98e7b
    // 198 -> 203, 40 -> 41 (2027-01-01, stage R): main's ERF, CLOCK, ASKED_BEFORE, LIST_HOLDS_OTHER, JSON_DATE_TIME and
    // the aggregate EMA, at e1ec68ff6f
    assert_eq!(names(SqlFn::ALL, SqlFn::as_str, SqlFn::from_name), 203);
    assert_eq!(names(AggFn::ALL, AggFn::as_str, AggFn::from_name), 41);
    assert_eq!(names(Scalar::ALL, Scalar::as_str, Scalar::from_name), 13);
    assert_eq!(names(DateFmtPart::ALL, DateFmtPart::as_str, DateFmtPart::from_name), 15);
    assert_eq!(names(DatePart::ALL, DatePart::as_str, DatePart::from_name), 13);
    assert_eq!(names(JsonKind::ALL, JsonKind::as_str, JsonKind::from_name), 8);
    // 2026-11-23: main deleted ValueKind with the type hole (P4, 4793298ba); its DeclaredKind and SourceUrl.Form
    assert_eq!(
        names(DeclaredKind::ALL, DeclaredKind::as_str, DeclaredKind::from_name),
        5
    );
    assert_eq!(
        names(SourceUrlForm::ALL, SourceUrlForm::as_str, SourceUrlForm::from_name),
        2
    );
    assert_eq!(names(Origin::ALL, Origin::as_str, Origin::from_name), 4);
    assert_eq!(names(NullOrder::ALL, NullOrder::as_str, NullOrder::from_name), 2);
    assert_eq!(names(JoinKind::ALL, JoinKind::as_str, JoinKind::from_name), 8);
    assert_eq!(names(CatalogGrid::ALL, CatalogGrid::as_str, CatalogGrid::from_name), 4);
    // 2026-11-30 (main at 8d6bc27c5): PlanParam.Kind is ValueType, RAW gone; DeferredTdsString.Form gone with its node;
    // RaiseKind and FloatLit.Kind new
    assert_eq!(
        names(ParamValueType::ALL, ParamValueType::as_str, ParamValueType::from_name),
        8
    );
    assert_eq!(names(Quantifier::ALL, Quantifier::as_str, Quantifier::from_name), 2);
    // 40 -> 41 (2026-12-16): main's LOG_OUT_OF_DOMAIN (#268, `01156627f9`), merged at 5947f98e7b
    // 41 -> 103 (2027-01-01, stage R): main's 62 kinds of e1ec68ff6f
    assert_eq!(names(RaiseKind::ALL, RaiseKind::as_str, RaiseKind::from_name), 103);
    assert_eq!(
        names(FloatLitKind::ALL, FloatLitKind::as_str, FloatLitKind::from_name),
        2
    );
    assert_eq!(names(FrameKind::ALL, FrameKind::as_str, FrameKind::from_name), 2);
    // 2026-12-08 (main at 2a35b99442): SqlDdl.ColumnType.Kind gains TIMESTAMP_FINEST (#153, 49c17cc978)
    assert_eq!(names(ColumnKind::ALL, ColumnKind::as_str, ColumnKind::from_name), 19);
    assert_eq!(
        (SqlFn::Log10.as_str(), SqlFn::Sha256.as_str(), SqlFn::Error.to_string()),
        ("LOG10", "SHA256", "ERROR".to_owned())
    );
}

#[test]
fn a_deep_tree_round_trips() {
    // a left-deep chain of 1000 calls, as a long boolean conjunction lowers
    let mut text = int_lit(0);
    for i in 1..1000 {
        text = e(
            "call",
            &bigint(),
            &[("fn", &s("PLUS")), ("args", &a(&[&text, &int_lit(i)]))],
        );
    }
    let run = move || {
        expr(&text);
    };
    std::thread::Builder::new()
        .stack_size(256 << 20)
        .spawn(run)
        .unwrap()
        .join()
        .unwrap();
}

// ---------------------------------------------------------------- main's tree at 4dfbb5b76 (merged 2026-11-23)

fn param(declared: &str) -> String {
    e(
        "planParam",
        &unknown_fact(),
        &[
            ("name", &s("n")),
            ("kind", &s("FLOAT")),
            ("optional", "false"),
            ("declared", declared),
        ],
    )
}

#[test]
fn a_parameter_is_typed_by_its_declared_kind() {
    // main's P4 (4793298ba): byValue (the type hole) gone, declared in its place
    for kind in DeclaredKind::ALL {
        let SqlExpr::PlanParam { declared, .. } = expr(&param(&s(kind.as_str()))) else {
            panic!()
        };
        assert_eq!(declared, Some(*kind));
    }
    let SqlExpr::PlanParam { declared, .. } = expr(&param("null")) else {
        panic!()
    };
    assert_eq!(declared, None);
    // a frozen plan's byValue and enumMapFn are keys main's reader does not read: no declared kind, written as main
    // writes it (enumMapFn: main's L-B.PlanParam, merged 2026-11-30)
    let frozen = e(
        "planParam",
        &unknown_fact(),
        &[
            ("name", &s("n")),
            ("kind", &s("FLOAT")),
            ("optional", "false"),
            ("enumMapFn", "null"),
            ("byValue", "null"),
        ],
    );
    let node = parse_with_depth(&frozen, MAX_DEPTH).unwrap();
    let read = read_expr(node.as_obj().unwrap()).unwrap();
    assert_eq!(to_compact(&write_expr(&read)), param("null"));
}

#[test]
fn a_frame_bound_the_database_computes_round_trips() {
    // main's fa9ecbe27: the computed bounds and the renderer's checked mark
    let ranking = t("rankingFn", &[("fn", &s("ROW_NUMBER")), ("args", "[]")]);
    let pre = t("computedPreceding", &[("offset", &param("null"))]);
    let plus = e(
        "call",
        &bigint(),
        &[("fn", &s("PLUS")), ("args", &a(&[&col("k"), &int_lit(1)]))],
    );
    let fol = t("computedFollowing", &[("offset", &plus)]);
    let checked = |from: &str, to: &str| o(&[("kind", &s("RANGE")), ("from", from), ("to", to), ("checked", "true")]);
    for f in [
        frame(&pre, &t("currentRow", &[])),
        frame(&t("currentRow", &[]), &fol),
        checked(&pre, &fol),
        checked(&t("unboundedPreceding", &[]), &t("currentRow", &[])),
    ] {
        expr(&window(&ranking, &f));
    }
    let SqlExpr::WindowCall { frame: Some(f), .. } = expr(&window(&ranking, &checked(&pre, &fol))) else {
        panic!()
    };
    assert!(f.checked && f.computed());
    let tags = |f: &Frame| f.offsets().into_iter().map(expr_tag).collect::<Vec<_>>();
    assert_eq!(tags(&f), ["planParam", "call"]);
    // withOffsets replaces the computed offsets in order, the plain bounds kept
    let replaced = f
        .with_offsets(&mut [expr(&int_lit(5)), expr(&int_lit(6))].into_iter())
        .unwrap();
    assert_eq!(tags(&replaced), ["intLit", "intLit"]);
    assert!(replaced.checked);
    assert_eq!(f.with_offsets(&mut [expr(&int_lit(5))].into_iter()), None);
    let plain = Frame {
        kind: FrameKind::Rows,
        from: Bound::CurrentRow,
        to: Bound::UnboundedFollowing,
        checked: false,
    };
    assert!(!plain.computed() && plain.as_checked().checked);
    assert_eq!(plain.with_offsets(&mut std::iter::empty()), Some(plain.clone()));
    // a written false is read as unset, and written as Java writes it: not at all
    let unset = o(&[
        ("kind", &s("ROWS")),
        ("from", &t("currentRow", &[])),
        ("to", &t("currentRow", &[])),
        ("checked", "false"),
    ]);
    let node = parse_with_depth(&window(&ranking, &unset), MAX_DEPTH).unwrap();
    let read = read_expr(node.as_obj().unwrap()).unwrap();
    assert_eq!(
        to_compact(&write_expr(&read)),
        window(&ranking, &frame(&t("currentRow", &[]), &t("currentRow", &[])))
    );
}

#[test]
fn an_integer_bound_is_an_integer_offset() {
    // main's Bound.Offset (99f4058c8, in c4a39e06d): an Integer number class read as an integer offset, written a Long
    let bound = |class: &str, n: &str| t("preceding", &[("n", &s(n)), ("numberClass", &s(class))]);
    let ranking = t("rankingFn", &[("fn", &s("RANK")), ("args", "[]")]);
    let integer = window(&ranking, &frame(&bound("Integer", "7"), &t("currentRow", &[])));
    let node = parse_with_depth(&integer, MAX_DEPTH).unwrap();
    let read = read_expr(node.as_obj().unwrap()).unwrap();
    let SqlExpr::WindowCall { frame: Some(f), .. } = &read else {
        panic!()
    };
    assert_eq!(f.from, Bound::Preceding { offset: Offset::Int(7) });
    assert_eq!(
        to_compact(&write_expr(&read)),
        window(&ranking, &frame(&bound("Long", "7"), &t("currentRow", &[])))
    );
    let too_big = window(&ranking, &frame(&bound("Integer", "2147483648"), &t("currentRow", &[])));
    assert_eq!(refusal(&too_big, read_expr), "not a window bound number: '2147483648'");
}

#[test]
fn a_source_says_its_form_and_values_their_payload() {
    // main's SourceUrl.form (2f164ec44) and Values.payload (b1f4359b8)
    let place = o(&[
        ("name", &s("u_frame_ord__")),
        ("type", &scalar("BIGINT")),
        ("nullable", "false"),
        ("origin", &s("DERIVED")),
    ]);
    let url = |form: &str, outputs: &str| {
        t(
            "sourceUrl",
            &[
                ("url", &s("data:application/json;sha256=ab,")),
                ("alias", &s("u")),
                ("outputs", outputs),
                ("form", &s(form)),
            ],
        )
    };
    let SqlSource::SourceUrl(u) = round_trip(&url("RECORDS", &a(&[&place])), read_source, write_source) else {
        panic!()
    };
    assert_eq!((u.form, u.placed()), (SourceUrlForm::Records, true));
    assert!(SourceUrl::names_by_digest(&u.url) && u.url == SourceUrl::by_digest("ab"));
    let SqlSource::SourceUrl(u) = round_trip(&url("ELEMENTS", "[]"), read_source, write_source) else {
        panic!()
    };
    assert_eq!((u.form, u.placed()), (SourceUrlForm::Elements, false));
    assert!(!SourceUrl::names_by_digest("data:application/json,[]"));
    let missing = t(
        "sourceUrl",
        &[("url", &s("data:,")), ("alias", &s("u")), ("outputs", "[]")],
    );
    assert_eq!(refusal(&missing, read_source), "missing field 'form'");
    let alias = s("v");
    let values = |payload: Option<&str>| {
        let mut fields = vec![
            ("rows", "[]"),
            ("columns", "[]"),
            ("alias", alias.as_str()),
            ("outputs", "[]"),
        ];
        fields.extend(payload.map(|p| ("payload", p)));
        t("values", &fields)
    };
    let named = url("ELEMENTS", "[]");
    let SqlSource::Values { payload, .. } = round_trip(&values(Some(&named)), read_source, write_source) else {
        panic!()
    };
    assert_eq!(payload.map(|p| p.url), Some(SourceUrl::by_digest("ab")));
    let SqlSource::Values { payload, .. } = round_trip(&values(None), read_source, write_source) else {
        panic!()
    };
    assert_eq!(payload, None);
}

#[test]
fn a_csv_load_carries_its_types_and_format() {
    // main's LoadCsv: types (3322efce2), delimiter and quote (eb5ff81fd), its size limit (b68870762)
    let load = |columns: &str, types: &str, delimiter: &str, limit: &str| {
        t(
            "loadCsv",
            &[
                ("schema", "null"),
                ("table", &s("T")),
                ("quoting", &quoting()),
                ("columns", columns),
                ("quotedColumns", "[]"),
                ("types", types),
                ("delimiter", delimiter),
                ("quote", &s("'")),
                ("sizeLimitMegabytes", limit),
            ],
        )
    };
    let one = a(&[&s("a")]);
    let int = a(&[&plain("INTEGER")]);
    let SqlDml::LoadCsv {
        types,
        delimiter,
        quote,
        size_limit_megabytes,
        ..
    } = round_trip(&load(&one, &int, &s("\\t"), "64"), read_dml, write_dml)
    else {
        panic!()
    };
    let integer = ColumnType::Plain {
        kind: ColumnKind::Integer,
    };
    assert_eq!(
        (types, delimiter, quote, size_limit_megabytes),
        (vec![integer], '\t', '\'', 64)
    );
    // a character of one UTF-16 unit, as Java's char
    round_trip(&load(&one, &int, &s("\u{a7}"), "1"), read_dml, write_dml);
    for bad in ["ab", "", "\u{1f600}"] {
        assert_eq!(
            refusal(&load(&one, &int, &s(bad), "1"), read_dml),
            format!("not one character: '{bad}'")
        );
    }
    // Java's LoadCsv constructor
    assert_eq!(
        refusal(&load(&one, "[]", &s(","), "1"), read_dml),
        "a CSV load's 1 column(s) and 0 declared type(s)"
    );
    assert_eq!(
        refusal(&load(&one, &int, &s(","), "0"), read_dml),
        "a CSV load's size limit is positive: 0"
    );
    // a frozen load of no types is no load main reads
    let frozen = t(
        "loadCsv",
        &[
            ("schema", "null"),
            ("table", &s("T")),
            ("quoting", &quoting()),
            ("columns", &one),
            ("quotedColumns", "[]"),
        ],
    );
    assert_eq!(refusal(&frozen, read_dml), "missing field 'types'");
}

#[test]
fn a_snapshot_is_made_and_a_staged_table_dropped() {
    // main's CreateTableAs (8e28de26d): no quoting, its names always delimited
    let snap = t(
        "createTableAs",
        &[("schema", "null"), ("table", &s("snap")), ("query", &select())],
    );
    let SqlDml::CreateTableAs { schema, table, .. } = round_trip(&snap, read_dml, write_dml) else {
        panic!()
    };
    assert_eq!((schema, table.as_str()), (None, "snap"));
    // main's DropTable.temporary (b820ed841): written only when set (the merged MirJson's), absent read as false
    let drop = t(
        "dropTable",
        &[("schema", "null"), ("table", &s("T")), ("quoting", &quoting())],
    );
    let SqlDdl::DropTable { temporary, .. } = round_trip(&drop, read_ddl, write_ddl) else {
        panic!()
    };
    assert!(!temporary);
    let temporary = SqlDdl::DropTable {
        schema: None,
        table: "T".to_owned(),
        quoting: NameQuoting {
            schema: false,
            table: true,
        },
        temporary: true,
    };
    let written = to_compact(&write_ddl(&temporary));
    assert_eq!(
        written,
        t(
            "dropTable",
            &[
                ("schema", "null"),
                ("table", &s("T")),
                ("quoting", &quoting()),
                ("temporary", "true")
            ],
        )
    );
    let SqlDdl::DropTable { temporary, .. } = round_trip(&written, read_ddl, write_ddl) else {
        panic!()
    };
    assert!(temporary);
}

#[test]
fn the_trees_new_constants_are_javas() {
    // main's SqlFn.RAISING (5b7803675; at 8d6bc27c5, merged 2026-11-30, in the tree's new section below), drawsAfresh
    // (74080d0f8), SqlWith.SHARED_PREFIX (4c3a2cfbe), SourceUrl.PLACE
    let afresh: Vec<SqlFn> = SqlFn::ALL.iter().copied().filter(|f| f.draws_afresh()).collect();
    assert_eq!(afresh, [SqlFn::Guid, SqlFn::Random]);
    assert_eq!((SqlWith::SHARED_PREFIX, SourceUrl::PLACE), ("__let", "u_frame_ord__"));
    let pos = |f: SqlFn| SqlFn::ALL.iter().position(|g| *g == f);
    assert_eq!(pos(SqlFn::BinaryCollate), pos(SqlFn::LcFirst).map(|p| p + 1));
    assert_eq!(pos(SqlFn::DecimalToText), pos(SqlFn::BoolToText).map(|p| p + 1));
}

// ---------------------------------------------------------------- main's tree at 8d6bc27c5 (merged 2026-11-30)

/// Main's constants at `8d6bc27c5`, as its own jars print them (helpers/sql/enums/Enums.java, stage B), one table per
/// line: the constants in declaration order, a set in its `EnumSet`'s order. 2026-12-16: main's NULLIF (#250) and
/// LOG_OUT_OF_DOMAIN (#268) at `5947f98e7b`, merged then (stage E), in their declaration places.
/// 2027-01-01 (stage R, step R3): main at `e1ec68ff6f` -- five functions (ERF, CLOCK, ASKED_BEFORE, LIST_HOLDS_OTHER,
/// JSON_DATE_TIME, the last in both sets) and 62 raise kinds, read from main's source at the tip in declaration order.
const MAIN_SQL_FN: &str = "AND OR NOT EQUAL NOT_EQUAL LESS LESS_EQUAL GREATER GREATER_EQUAL PLUS MINUS TIMES DIVIDE MOD REM \
         NEGATE ABS IS_NULL IS_NOT_NULL IN COALESCE NULLIF PARSE_INT CAST_INT CAST_FLOAT CONCAT LENGTH UPPER \
         LOWER GREATEST LEAST CONCAT_JOIN CONCAT_WS LIST_FILTER LIST_TRANSFORM LIST_CONCAT LIST_GET \
         LIST_POSITION LIST_AT LIST_EXISTS LIST_FOR_ALL STRUCT_INSERT UNNEST LIST_FLATTEN JSON_MERGE_PATCH \
         SQRT CBRT EXP LN LOG10 POW PI ERF SIN COS TAN ASIN ACOS ATAN ATAN2 SINH COSH TANH ACOS_IN_DOMAIN \
         ASIN_IN_DOMAIN CEILING FLOOR ROUND SIGN XOR BIT_AND BIT_OR BIT_XOR BIT_SHIFT_LEFT BIT_SHIFT_RIGHT \
         BIT_NOT REGEXP_EXTRACT REGEXP_EXTRACT_ALL REGEXP_REPLACE REGEXP_FULL_MATCH IS_NUMERIC MAP_FROM_LISTS \
         MAP_FROM_ENTRIES MAP_EMPTY MAP_EXTRACT MAP_KEYS MAP_VALUES MAP_CONCAT SUBSTRING SUBSTRING_AS_GIVEN \
         STRPOS STARTS_WITH ENDS_WITH MATCHES LEFT RIGHT LPAD RPAD TRIM LTRIM RTRIM REPLACE SPLIT SPLIT_PART \
         TRANSLATE PURE_SPLIT_PART REVERSE_STRING ASCII_CODE CHR UC_FIRST LC_FIRST BINARY_COLLATE \
         ENCODE_BASE64 LEVENSHTEIN GUID FORMAT HASH MD5 SHA1 SHA256 RANDOM EXTRACT TODAY NOW CLOCK \
         DATE_TRUNC_DAY MAKE_DATE MAKE_TIMESTAMP DATE_TRUNC ADD_INTERVAL DATE_DIFF TIME_BUCKET TIMEZONE \
         DATE_AT_TIME EPOCH_NS FROM_EPOCH_NS ADD_INTERVAL_TEMPORAL EPOCH_SECONDS EPOCH_MS FROM_EPOCH_SECONDS \
         FROM_EPOCH_MS DAYNAME MONTHNAME COT RADIANS DEGREES INT_DIVIDE REPEAT_STR JARO_WINKLER DECODE_BASE64 \
         CURRENT_USER_FN ASKED_BEFORE LIST_LENGTH LIST_HOLDS_OTHER LIST_ZIP LIST_DISTINCT LIST_APPEND \
         LIST_SUM LIST_MIN LIST_MAX LIST_AVG LIST_MEDIAN LIST_MODE LIST_SORT LIST_SORT_DESC LIST_TAIL \
         LIST_INIT RANGE_FN LIST_PRODUCT LIST_REDUCE LIST_SLICE REPEAT_VALUE LIST_BOOL_AND LIST_BOOL_OR \
         IS_DISTINCT_FROM ALL_DISTINCT NULL_SAFE_EQUAL NULL_SAFE_NOT_EQUAL SAME_IN_ORDER SAME_IN_ANY_ORDER \
         STRFTIME STRPTIME PARSE_DATE LIST_REVERSE TYPEOF JSON_DATE_TIME ROUND_HALF_UP ROUND_RAW DECIMAL_RAW \
         ERROR TO_VARIANT BOOL_TO_TEXT DECIMAL_TO_TEXT FLOAT_TO_TEXT FLOAT_FULL_TEXT DATETIME_TO_TEXT \
         DATETIME_CANON_TEXT CELL_TEXT VARIANT_ELEMENTS VARIANT_GET JSON_TYPE JSON_ARRAY_LENGTH JSON_PRETTY";
const MAIN_RAISING: &str = "PARSE_INT CAST_INT CAST_FLOAT ASIN ACOS ACOS_IN_DOMAIN ASIN_IN_DOMAIN GUID MAKE_DATE MAKE_TIMESTAMP \
         ADD_INTERVAL TIMEZONE ADD_INTERVAL_TEMPORAL STRPTIME PARSE_DATE JSON_DATE_TIME DECIMAL_RAW ERROR";
const MAIN_MAY_SKIP: &str = "AND OR MOD REM COALESCE PARSE_INT CONCAT LENGTH CONCAT_JOIN CONCAT_WS LIST_CONCAT LIST_GET \
         LIST_POSITION UNNEST LIST_FLATTEN CBRT ASIN ACOS ROUND BIT_SHIFT_RIGHT REGEXP_EXTRACT_ALL IS_NUMERIC \
         MAP_FROM_LISTS MAP_FROM_ENTRIES MAP_EXTRACT MAP_KEYS MAP_VALUES LEFT RIGHT LPAD RPAD SPLIT \
         SPLIT_PART PURE_SPLIT_PART ASCII_CODE ENCODE_BASE64 LEVENSHTEIN HASH MD5 SHA1 SHA256 ADD_INTERVAL \
         ADD_INTERVAL_TEMPORAL EPOCH_SECONDS EPOCH_MS DAYNAME MONTHNAME INT_DIVIDE REPEAT_STR JARO_WINKLER \
         DECODE_BASE64 LIST_DISTINCT LIST_APPEND LIST_AVG LIST_MEDIAN LIST_MODE LIST_SORT LIST_SORT_DESC \
         LIST_TAIL LIST_INIT RANGE_FN LIST_PRODUCT LIST_SLICE REPEAT_VALUE LIST_BOOL_AND LIST_BOOL_OR \
         PARSE_DATE LIST_REVERSE JSON_DATE_TIME ROUND_HALF_UP TO_VARIANT BOOL_TO_TEXT DECIMAL_TO_TEXT \
         FLOAT_TO_TEXT FLOAT_FULL_TEXT DATETIME_TO_TEXT DATETIME_CANON_TEXT VARIANT_ELEMENTS VARIANT_GET \
         JSON_TYPE";
const MAIN_RAISE_KIND: &str = "DIVIDE_BY_ZERO SHIFT_OUT_OF_RANGE DATE_PART_ABSENT INDEX_OUT_OF_BOUNDS INSERT_OUT_OF_BOUNDS \
         SQRT_OF_NEGATIVE INVERSE_TRIG_OUT_OF_DOMAIN LOG_OUT_OF_DOMAIN SIZE_NOT_MULTIPLICITY \
         SLICE_BOUNDS_INVERTED DATE_COMPONENT_INVALID CAST_IMPOSSIBLE INSTANCE_NOT_OF MATCH_FAILURE \
         RANGE_STEP_ZERO LIST_LENGTHS_DIFFER MAP_KEYS_MISALIGNED MAP_KEY_NULL MAP_KEYS_NOT_UNIQUE \
         TEXT_NOT_INTEGER TEXT_NOT_FLOAT TEXT_NOT_DATE INVERSE_TRIG_NAN PARSED_NAN_NOT_HELD \
         NOT_FINITE_NOT_HELD DATE_PAST_YEARS DATE_OUTSIDE_YEARS INTEGER_PAST_64_BITS MIXED_RANK_INEXACT \
         PARAMETER_FRACTION_NOT_KEPT PARAMETER_NOT_OF_ENUMERATION PARAMETER_OF_TOO_FEW \
         SECOND_FRACTION_NOT_KEPT TEXT_FRACTION_NOT_KEPT JUDGED_INSTANT_NOT_HELD JUDGED_TREE_NOT_TYPED \
         CSV_TOO_WIDE TABLE_NOT_AS_DECLARED TABLE_COLUMN_OF_ANOTHER_TYPE TABLE_WITHOUT_A_COLUMN \
         TABLE_KEYED_OTHERWISE TABLE_KEPT_OTHERWISE TABLE_NOT_DEPLOYED TABLE_NOT_ICEBERG FILE_HEADER_DIFFERS \
         FILE_NOT_AS_DECLARED FILE_NOT_WHOLE FILE_HEADER_BREAKS_OTHERWISE FILE_COLUMN_TWICE \
         FILE_ROW_WIDTH_DIFFERS FILE_LINE_NOT_AN_OBJECT FILE_VALUE_MISSING FILE_NUMBER_NOT_WHOLE \
         FILE_DATE_WRITTEN_OTHERWISE FILE_TEXT_TOO_LONG FILE_DOCUMENT_NOT_KEPT FILE_KEY_TWICE \
         FILE_PERIOD_BACKWARDS FILE_PERIODS_OVERLAP FILE_NOT_THERE FILE_REPLACED TIME_ZONE_NOT_KNOWN \
         TABLE_OF_ANOTHER_INGEST PERIODS_LANDED_OTHERWISE REQUEST_LANDED_OTHERWISE \
         REQUEST_LANDED_WITH_OTHER_ATTRIBUTES BARRIER_DOES_NOT_HOLD FILE_EMPTY FILE_GIVEN_TWICE \
         FILES_KEY_TWICE FILES_ROWS_DIFFER FILE_COLUMN_MISSING FILES_COLUMN_MISSING FILE_COLUMN_NEEDED \
         REQUEST_READ_OTHERWISE FILE_LANDED_ALREADY SNAPSHOT_EMPTY SNAPSHOT_TOO_SMALL FILE_LANDED_BEFORE \
         DEPLOYED_NAME_TAKEN DEPLOYED_KIND_CHANGED DEPLOYED_PARAMETERS_CHANGED DEPLOYED_COLUMN_CHANGED \
         DEPLOYED_COLUMN_LOST DEPLOYED_FORM_OLD FUNCTIONS_ARE_EVERYBODYS PRODUCT_NOT_DEPLOYED \
         PRODUCT_NOT_ALLOWED PRODUCT_NOT_FOUND PRODUCT_AMONG_OTHERS PRODUCT_MOVED PRODUCT_STANDS_ON \
         PRODUCT_CIRCLE READER_UNKNOWN VIEW_KEY_TWICE VIEW_VALUE_CHANGED WINDOW_FRAME_INVERTED \
         WINDOW_FRAME_OFFSET_INVALID SUBSTRING_OUT_OF_RANGE ASSERT_TRUE ASSERT_FALSE ASSERT_NOT_EMPTY \
         USER_FAIL";
const MAIN_REASON: &str = "USER=user DECLARED=declared CONFORM=conform OPERATOR=operator CARRIER=carrier PRINT=print \
         RAISE=raise DIALECT=dialect JUDGE=judge JUDGE_NANOS=judge_nanos DATABASE_TEXT=database_text SLOT=slot";

fn spelled<T: Copy>(all: &[T], name: fn(T) -> &'static str) -> String {
    all.iter().map(|c| name(*c)).collect::<Vec<_>>().join(" ")
}

#[test]
fn the_functions_their_sets_and_the_raise_kinds_are_mains() {
    assert_eq!(spelled(SqlFn::ALL, SqlFn::as_str), MAIN_SQL_FN);
    assert_eq!(spelled(SqlFn::RAISING, SqlFn::as_str), MAIN_RAISING);
    assert_eq!(spelled(SqlFn::MAY_SKIP_AN_ARGUMENT, SqlFn::as_str), MAIN_MAY_SKIP);
    assert_eq!(
        SqlFn::NUMERIC_TEXT,
        "[+-]?([0-9]+([.][0-9]*)?|[.][0-9]+)([eE][+-]?[0-9]+)?"
    );
    assert_eq!(spelled(RaiseKind::ALL, RaiseKind::as_str), MAIN_RAISE_KIND);
    let reasons: Vec<String> = Reason::ALL
        .iter()
        .map(|r| format!("{}={}", r.as_str(), r.code()))
        .collect();
    assert_eq!(reasons.join(" "), MAIN_REASON);
    for f in SqlFn::ALL {
        assert_eq!(SqlFn::from_name(f.as_str()), Some(*f));
    }
    // FLOAT_CANON is gone, FLOAT_PRINT renamed: a frozen plan's call of either is refused by name
    let canon = e("call", &bigint(), &[("fn", &s("FLOAT_CANON")), ("args", "[]")]);
    assert_eq!(refusal(&canon, read_expr), "unknown function 'FLOAT_CANON'");
    let print = e("call", &bigint(), &[("fn", &s("FLOAT_PRINT")), ("args", "[]")]);
    assert_eq!(refusal(&print, read_expr), "unknown function 'FLOAT_PRINT'");
    // FLOOR_RAW and FLOAT_SHORTEST_TEXT are gone (main's `3a77e88968`, merged 2026-12-02): refused by name alike
    for gone in ["FLOOR_RAW", "FLOAT_SHORTEST_TEXT"] {
        let call = e("call", &bigint(), &[("fn", &s(gone)), ("args", "[]")]);
        assert_eq!(refusal(&call, read_expr), format!("unknown function '{gone}'"));
    }
    // RaiseKind's mark and a site's token (RaiseKind.token, siteNumber)
    assert_eq!(
        (RaiseKind::MARK, RaiseKind::token(7)),
        ('\u{1c}', "\u{1c}LG#7".to_owned())
    );
    // main's `sent` of e1ec68ff6f (it replaces `siteNumber`): the site's number, then each number after a comma
    let sent = |site: i32, numbers: &[i64]| {
        Some(crate::names::Sent {
            site,
            numbers: numbers.to_vec(),
        })
    };
    for (text, expected) in [
        ("\u{1c}LG#1", sent(1, &[])),
        ("\u{1c}LG#999999999", sent(999_999_999, &[])),
        ("\u{1c}LG#7,0", sent(7, &[0])),
        ("\u{1c}LG#7,12,999999999999999999", sent(7, &[12, 999_999_999_999_999_999])),
        ("\u{1c}LG#7,007", sent(7, &[7])),
        ("\u{1c}LG#0", None),
        ("\u{1c}LG#01", None),
        ("\u{1c}LG#", None),
        ("\u{1c}LG#1234567890", None),
        ("\u{1c}LG#1a", None),
        ("\u{1c}LG#7,", None),
        ("\u{1c}LG#7,,1", None),
        ("\u{1c}LG#7,1234567890123456789", None),
        ("\u{1c}LG#7,-1", None),
        ("\u{1c}LG#7\n", None),
        ("LG#1", None),
    ] {
        assert_eq!(RaiseKind::sent(text), expected, "{text:?}");
    }
    // the numbers a kind sends: a row's kind one past its row's facts, the files' rows one, a snapshot's size two
    assert_eq!(RaiseKind::COUNT, ',');
    for (kind, operands, counts, of_a_row) in [
        (RaiseKind::FileRowWidthDiffers, 1, 0, true),
        (RaiseKind::FileRowWidthDiffers, 2, 1, true),
        (RaiseKind::FileLineNotAnObject, 2, 1, true),
        (RaiseKind::FileValueMissing, 2, 0, true),
        (RaiseKind::FileNumberNotWhole, 3, 1, true),
        (RaiseKind::FileDocumentNotKept, 3, 1, true),
        (RaiseKind::FileDateWrittenOtherwise, 3, 0, true),
        (RaiseKind::FileTextTooLong, 4, 1, true),
        (RaiseKind::FilesRowsDiffer, 0, 1, false),
        (RaiseKind::SnapshotTooSmall, 5, 2, false),
        (RaiseKind::DivideByZero, 9, 0, false),
        (RaiseKind::UserFail, 1, 0, false),
    ] {
        assert_eq!((kind.counts(operands), kind.of_a_row()), (counts, of_a_row), "{kind} {operands}");
    }
    assert_eq!(
        (RaiseKind::ALL.len(), SqlFn::ALL.len(), AggFn::ALL.len()),
        (103, 203, 41)
    );
    assert_eq!(RaiseKind::ALL.iter().filter(|k| k.of_a_row()).count(), 7);
}

#[test]
fn a_cast_and_a_case_say_why_they_are_in_the_sql() {
    let cast = |reason: &str| {
        e(
            "cast",
            &unknown_fact(),
            &[
                ("value", &int_lit(1)),
                ("target", &scalar("VARCHAR")),
                ("reason", &s(reason)),
            ],
        )
    };
    for r in Reason::ALL {
        let SqlExpr::Cast { reason, .. } = expr(&cast(r.code())) else {
            panic!()
        };
        assert_eq!(reason, *r);
    }
    // the reason travels by its code, refused otherwise with Reason.of's words; a frozen cast's conform reads as none
    assert_eq!(
        refusal(&cast("CONFORM"), read_expr),
        "no cast-or-case reason is spelled 'CONFORM'"
    );
    let frozen = e(
        "cast",
        &unknown_fact(),
        &[
            ("value", &int_lit(1)),
            ("target", &scalar("VARCHAR")),
            ("conform", "false"),
        ],
    );
    assert_eq!(refusal(&frozen, read_expr), "missing field 'reason'");
    let case = e(
        "caseExpr",
        &bigint(),
        &[("whens", "[]"), ("otherwise", &int_lit(1)), ("reason", &s("slot"))],
    );
    let SqlExpr::Case { reason, .. } = expr(&case) else {
        panic!()
    };
    assert_eq!(reason, Reason::Slot);
}

#[test]
fn a_membership_carries_its_rows_and_a_checked_one_its_stated_size() {
    let rows = e("scalarSubquery", &bigint(), &[("subquery", &select())]);
    let with_rows = e(
        "membership",
        &unknown_fact(),
        &[("needle", &int_lit(1)), ("collection", &arr_lit()), ("rows", &rows)],
    );
    let SqlExpr::Membership { rows: Some(r), .. } = expr(&with_rows) else {
        panic!()
    };
    assert_eq!(expr_tag(&r), "scalarSubquery");
    // Java's `o.has("rows")`: a null there is read as an object, and refused
    let null_rows = e(
        "membership",
        &unknown_fact(),
        &[("needle", &int_lit(1)), ("collection", &arr_lit()), ("rows", "null")],
    );
    assert_eq!(refusal(&null_rows, read_expr), "field 'rows' is null, not an object");
    let checked = |size: &str| {
        e(
            "checkedOne",
            &bigint(),
            &[
                ("list", &arr_lit()),
                ("scalarCarrier", "false"),
                ("atLeastOnly", "false"),
                ("statedSize", size),
            ],
        )
    };
    let SqlExpr::CheckedOne { stated_size, .. } = expr(&checked("3")) else {
        panic!()
    };
    assert_eq!(stated_size, Some(3));
    // Java's `getOr("statedSize", null) instanceof Json.Num`: anything else is none, written as none
    for none in ["null", "\"3\""] {
        let node = parse_with_depth(&checked(none), MAX_DEPTH).unwrap();
        let SqlExpr::CheckedOne { stated_size, .. } = read_expr(node.as_obj().unwrap()).unwrap() else {
            panic!()
        };
        assert_eq!(stated_size, None, "{none}");
    }
    assert_eq!(
        refusal(&checked("2147483648"), read_expr),
        "field 'statedSize' is not an int: 2147483648"
    );
}

#[test]
fn a_float_literal_is_the_targets_kind_or_the_decimal_of_its_digits() {
    // Java's FloatLit constructor (register S20): a DOUBLE fact, never null, kept; any other the DECIMAL of the digits
    let read = |fact: &str, value: &str| {
        let text = e("floatLit", fact, &[("value", &s(value))]);
        let node = parse_with_depth(&text, MAX_DEPTH).unwrap();
        read_expr(node.as_obj().unwrap())
    };
    let fact = |e: Result<SqlExpr, Error>| e.unwrap().r#type().clone();
    let decimal = |precision, scale| TypeFact::Typed {
        r#type: SqlType::Decimal { precision, scale },
        nullable: false,
    };
    assert_eq!(fact(read(&unknown_fact(), "19.75")), decimal(4, 2));
    assert_eq!(fact(read(&typed(&scalar("DOUBLE"), true), "0.5")), decimal(2, 1));
    assert_eq!(fact(read(&bigint(), "1.0E10")), decimal(11, 0));
    let kept = read(&double(), "19.75").unwrap();
    assert!(kept.is_double_float_lit());
    assert!(!read(&unknown_fact(), "19.75").unwrap().is_double_float_lit());
    // a NaN or an infinity has no DECIMAL of its digits: refused where its fact is not DOUBLE
    assert!(read(&unknown_fact(), "NaN").is_err());
    assert!(read(&bigint(), "-Infinity").is_err());
    assert!(read(&double(), "NaN").is_ok());
    let of = SqlExpr::float_lit_of(Double::parse("1.5").unwrap(), FloatLitKind::Decimal).unwrap();
    assert_eq!(of.r#type(), &decimal(2, 1));
}

#[test]
fn a_raise_text_is_its_kind_and_its_operands() {
    let raise = |fact: &str| {
        e(
            "raiseText",
            fact,
            &[("kind", &s("USER_FAIL")), ("operands", &a(&[&str_lit("boom")]))],
        )
    };
    let SqlExpr::RaiseText { kind, operands, among } = expr(&raise(&typed(&scalar("VARCHAR"), false))) else {
        panic!()
    };
    assert_eq!((kind, operands.len(), among.len()), (RaiseKind::UserFail, 1, 0));
    // its fact is read and dropped (Java's RaiseText has none): always VARCHAR, never null
    let node = parse_with_depth(&raise(&unknown_fact()), MAX_DEPTH).unwrap();
    let read = read_expr(node.as_obj().unwrap()).unwrap();
    assert_eq!(to_compact(&write_expr(&read)), raise(&typed(&scalar("VARCHAR"), false)));
    let missing = t("raiseText", &[("kind", &s("USER_FAIL")), ("operands", "[]")]);
    assert_eq!(refusal(&missing, read_expr), "missing field 'type'");
    let unknown = e(
        "raiseText",
        &unknown_fact(),
        &[("kind", &s("VALUE_NOT_HELD")), ("operands", "[]")],
    );
    assert_eq!(refusal(&unknown, read_expr), "unknown raise kind 'VALUE_NOT_HELD'");
}

// ---------------------------------------------------------------- a join's ON clause (stage S, step S3)

/// Main's `MirJson.readSource` builds a `SqlSource.Join`, whose constructor refuses an ON clause that does not fit
/// the kind (`IllegalArgumentException`: MEASURED on main's jars, docs/rust-port/SQL_FUZZ.md round 3, "LEFT requires
/// an ON condition"). Until stage S step S3 this reader read such a join, and a dialect wrote `LEFT OUTER JOIN T` with
/// no ON.
#[test]
fn a_join_whose_on_clause_does_not_fit_its_kind_is_refused_as_javas_constructor_refuses_it() {
    const T: &str = r#"{"_type":"table","name":"T","alias":"t0","outputs":[],"call":false,"storedTypes":{},"quoting":{"schema":false,"table":false}}"#;
    const ON: &str = r#"{"_type":"boolLit","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"BOOLEAN"},"nullable":true},"value":true}"#;
    let join = |kind: &str, on: &str| {
        format!(r#"{{"_type":"join","left":{T},"right":{T},"kind":"{kind}","on":{on},"outputs":[]}}"#)
    };
    for kind in ["INNER", "LEFT", "RIGHT", "FULL", "ASOF_LEFT", "LEFT_LATERAL"] {
        assert_eq!(
            refusal(&join(kind, "null"), read_source),
            format!("{kind} requires an ON condition")
        );
        read_source(parse_with_depth(&join(kind, ON), MAX_DEPTH).unwrap().as_obj().unwrap())
            .unwrap_or_else(|e| panic!("{kind}: {e}"));
    }
    for kind in ["CROSS", "CROSS_LATERAL"] {
        assert_eq!(refusal(&join(kind, ON), read_source), format!("{kind} takes no ON clause"));
        read_source(parse_with_depth(&join(kind, "null"), MAX_DEPTH).unwrap().as_obj().unwrap())
            .unwrap_or_else(|e| panic!("{kind}: {e}"));
    }
}

// ---------------------------------------------------------------- a CASE's arms, owned or shared (stage S, step S3)

/// `Whens::Shared` is the same value as `Whens::Own`: equal, hashed and printed alike, written alike, and a write
/// through one holder of a shared list never reaches another (copy on write).
#[test]
fn a_shared_list_of_arms_is_the_value_an_owned_one_is_and_a_write_through_it_copies_it() {
    use std::hash::{Hash, Hasher};
    const INT: &str = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":false}"#;
    let lit = |v: i64| e("intLit", INT, &[("value", &v.to_string())]);
    let text = e(
        "caseExpr",
        INT,
        &[
            (
                "whens",
                &a(&[
                    &o(&[("condition", &lit(1)), ("then", &lit(2))]),
                    &o(&[("condition", &lit(3)), ("then", &lit(4))]),
                ]),
            ),
            ("otherwise", "null"),
            ("reason", &s("user")),
        ],
    );
    let own = read_expr(parse_with_depth(&text, MAX_DEPTH).unwrap().as_obj().unwrap()).unwrap();
    let shared = |e: &SqlExpr| {
        let mut e = e.clone();
        if let SqlExpr::Case { whens, .. } = &mut e {
            *whens = std::mem::replace(whens, Vec::new().into()).shared();
        }
        e
    };
    let hash = |e: &SqlExpr| {
        let mut h = std::collections::hash_map::DefaultHasher::new();
        e.hash(&mut h);
        h.finish()
    };
    let (a1, mut a2) = (shared(&own), shared(&own));
    let twin = a1.clone();
    let (SqlExpr::Case { whens: w1, .. }, SqlExpr::Case { whens: wt, .. }) = (&a1, &twin) else {
        panic!("a CASE")
    };
    assert!(matches!(w1, Whens::Shared(_)) && w1.is_shared() && wt.is_shared(), "a clone is a count of the list");
    assert!(lite_base::identity::same(&w1.as_slice(), &wt.as_slice()), "the very list");
    for x in [&a1, &a2, &twin] {
        assert_eq!(x, &own);
        assert_eq!(&own, x);
        assert_eq!(hash(x), hash(&own));
        assert_eq!(format!("{x:?}"), format!("{own:?}"));
        assert_eq!(to_compact(&write_expr(x)), text);
    }
    // a write through one holder: that holder's list is its own from then on, the other's is untouched
    let mut written = twin.clone();
    if let SqlExpr::Case { whens, .. } = &mut written {
        whens[0].then = whens[1].then.clone();
    }
    assert_ne!(written, own);
    assert_eq!(twin, own);
    assert_eq!(a1, own);
    // a list no other holds is written in place, and taken by value without a copy
    if let SqlExpr::Case { whens, .. } = &mut a2 {
        assert!(!whens.is_shared());
        // (the list's identity, asked while the list lives: it is moved out of `whens` and held as `taken`)
        let at = lite_base::identity::addr_of_list(whens.as_slice());
        whens[0].then = whens[1].then.clone();
        assert!(at == lite_base::identity::addr_of_list(whens.as_slice()));
        let taken = std::mem::replace(whens, Vec::new().into()).into_vec();
        assert!(at == lite_base::identity::addr_of_list(&taken));
    }
}

// ---------------------------------------------------------------- a call's arguments, owned or shared (stage S, step S3)

/// `Args::Shared` is the same value as `Args::Own` -- equal, hashed and printed alike, written alike -- a write
/// through one holder of a shared list never reaches another (copy on write), and the type costs a call nothing:
/// `Args` is as large as the `Vec` it replaced (the list's capacity holds the tag), so `SqlExpr` is.
#[test]
fn a_shared_list_of_arguments_is_the_value_an_owned_one_is_and_a_write_through_it_copies_it() {
    use std::hash::{Hash, Hasher};
    assert_eq!(std::mem::size_of::<Args>(), std::mem::size_of::<Vec<SqlExpr>>());
    assert_eq!(std::mem::size_of::<Args>(), std::mem::size_of::<Whens>());
    const INT: &str = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":false}"#;
    let lit = |v: i64| e("intLit", INT, &[("value", &v.to_string())]);
    let text = e("call", INT, &[("fn", &s("PLUS")), ("args", &a(&[&lit(1), &lit(2)]))]);
    let own = read_expr(parse_with_depth(&text, MAX_DEPTH).unwrap().as_obj().unwrap()).unwrap();
    let shared = |e: &SqlExpr| {
        let mut e = e.clone();
        if let SqlExpr::Call { args, .. } = &mut e {
            *args = std::mem::replace(args, Vec::new().into()).shared();
        }
        e
    };
    let hash = |e: &SqlExpr| {
        let mut h = std::collections::hash_map::DefaultHasher::new();
        e.hash(&mut h);
        h.finish()
    };
    let (a1, a2) = (shared(&own), shared(&own));
    let twin = a1.clone();
    let (SqlExpr::Call { args: l1, .. }, SqlExpr::Call { args: lt, .. }) = (&a1, &twin) else {
        panic!("a call")
    };
    assert!(matches!(l1, Args::Shared(_)) && l1.is_shared() && lt.is_shared(), "a clone is a count of the list");
    assert!(lite_base::identity::same(&l1.as_slice(), &lt.as_slice()), "the very list");
    for x in [&a1, &a2, &twin] {
        assert_eq!(x, &own);
        assert_eq!(&own, x);
        assert_eq!(hash(x), hash(&own));
        assert_eq!(format!("{x:?}"), format!("{own:?}"));
        assert_eq!(to_compact(&write_expr(x)), text);
    }
    // a write through one holder: that holder's list is its own from then on, the other's is untouched
    let mut written = twin.clone();
    if let SqlExpr::Call { args, .. } = &mut written {
        args[0] = args[1].clone();
    }
    assert_ne!(written, own);
    assert_eq!(twin, own);
    assert_eq!(a1, own);
    // by value: the list itself where no other holds it, a copy where one does
    let SqlExpr::Call { args, .. } = twin else { panic!("a call") };
    assert_eq!(args.into_vec().len(), 2);
    assert_eq!(a1, own);
}

// ---------------------------------------------------------------- the seam's type table (stage S, step S4)

/// `n` struct types of one field, each the next one's field's type, over BIGINT: MirJson's text, every type in place.
fn struct_nest_in_place(n: usize) -> String {
    format!(
        "{}{}{}",
        r#"{"_type":"struct","fields":[{"name":"f","type":"#.repeat(n),
        r#"{"_type":"scalar","name":"BIGINT"}"#,
        "}]}".repeat(n)
    )
}

/// The table's entries parsed, as the args' `types` hold them.
fn entries(text: &str) -> Vec<Node> {
    let Node::Arr(items) = parse_with_depth(text, 1 << 21).unwrap() else {
        panic!("not an array: {text}")
    };
    items
}

fn type_of(text: &str) -> Result<SqlType, Error> {
    let node = parse_with_depth(text, 1 << 21).unwrap();
    read_type(node.as_obj().unwrap())
}

#[test]
fn a_type_that_holds_types_shares_them() {
    // a clone is a count: the nested type is one object, held twice (main's records hold a type by reference)
    let nest = type_of(&struct_nest_in_place(3)).unwrap();
    let again = nest.clone();
    let (SqlType::Struct { fields: a }, SqlType::Struct { fields: b }) = (&nest, &again) else {
        panic!("not structs")
    };
    assert!(lite_base::identity::same(a, b));
    assert_eq!(nest, again);
}

#[test]
fn a_type_table_writes_a_shared_type_once_and_reads_it_back_shared() {
    // a nest of 40 struct types and, beside it, every level of it again (what a nest of typed literals holds: each
    // literal's type is its field's literal's type, one more level)
    let levels: Vec<SqlType> = (1..=40).map(|n| type_of(&struct_nest_in_place(n)).unwrap()).collect();
    // in place: each level written in full, the square
    let in_place: usize = levels.iter().map(|t| to_compact(&write_type(t)).len()).sum();
    // built as main's constructors build them: each level holds the one below, shared
    let mut shared: Vec<SqlType> = vec![type_of(&struct_nest_in_place(1)).unwrap()];
    for _ in 1..40 {
        let below = shared.last().unwrap().clone();
        shared.push(SqlType::Struct {
            fields: vec![StructField {
                name: "f".to_owned(),
                r#type: below,
            }]
            .into(),
        });
    }
    assert_eq!(shared, levels);
    let (uses, table) = {
        let open = TypeTable::open(&[]).unwrap();
        let uses: Vec<String> = shared.iter().map(|t| to_compact(&write_type(t))).collect();
        (uses, to_compact(&open.written()))
    };
    // the innermost holds a scalar alone: in place, MirJson's text; every other is a reference to its entry
    assert_eq!(uses[0], struct_nest_in_place(1));
    assert_eq!(uses[1], r#"{"_type":"ref","n":0}"#);
    assert_eq!(uses[39], r#"{"_type":"ref","n":38}"#);
    let written = entries(&table);
    assert_eq!(written.len(), 39);
    // an entry is one level: its field's type in place (the first) or a reference to the entry before it
    assert_eq!(to_compact(&written[0]), struct_nest_in_place(2));
    assert_eq!(
        to_compact(&written[1]),
        r#"{"_type":"struct","fields":[{"name":"f","type":{"_type":"ref","n":0}}]}"#
    );
    let with_table: usize = uses.iter().map(String::len).sum::<usize>() + table.len();
    assert!(with_table * 8 < in_place, "{with_table} chars with the table, {in_place} in place");
    // written again, a type already in the table is its reference and no new entry
    {
        let open = TypeTable::open(&[]).unwrap();
        assert_eq!(to_compact(&write_type(&shared[39])), r#"{"_type":"ref","n":38}"#);
        assert_eq!(to_compact(&write_type(&shared[39])), r#"{"_type":"ref","n":38}"#);
        assert_eq!(to_compact(&write_type(&shared[20])), r#"{"_type":"ref","n":19}"#);
        assert_eq!(entries(&to_compact(&open.written())).len(), 39);
    }
    // read back through the table: the same types, and each level's nested type the entry below it, shared
    {
        let _open = TypeTable::open(&written).unwrap();
        let read: Vec<SqlType> = uses.iter().map(|u| type_of(u).unwrap()).collect();
        assert_eq!(read, levels);
        for n in 2..40 {
            let (SqlType::Struct { fields: upper }, SqlType::Struct { fields: lower }) = (&read[n], &read[n - 1])
            else {
                panic!("not structs")
            };
            let SqlType::Struct { fields: held } = &upper[0].r#type else {
                panic!("not a struct")
            };
            assert!(lite_base::identity::same(held, lower), "level {n} holds a copy");
        }
    }
    // with no table open a type is MirJson's text in place, as ever, and a reference is a tag MirJson does not know
    assert_eq!(to_compact(&write_type(&shared[2])), struct_nest_in_place(3));
    assert_eq!(type_of(r#"{"_type":"ref","n":0}"#).unwrap_err().0, "unknown SQL type tag 'ref'");
    // a table inside a table is its own; closing it gives the outer one back
    {
        let _outer = TypeTable::open(&written).unwrap();
        {
            let _inner = TypeTable::open(&[]).unwrap();
            assert!(type_of(r#"{"_type":"ref","n":0}"#).is_err());
        }
        assert_eq!(type_of(r#"{"_type":"ref","n":0}"#).unwrap(), levels[1]);
    }
    assert!(type_of(r#"{"_type":"ref","n":0}"#).is_err());
}

#[test]
fn every_kind_of_type_that_holds_a_type_that_holds_types_goes_to_the_table() {
    let inner = r#"{"_type":"array","element":{"_type":"scalar","name":"BIGINT"}}"#;
    let samples = [
        format!(r#"{{"_type":"array","element":{inner}}}"#),
        format!(r#"{{"_type":"map","key":{{"_type":"scalar","name":"VARCHAR"}},"value":{inner}}}"#),
        format!(r#"{{"_type":"map","key":{inner},"value":{{"_type":"decimal","precision":38,"scale":18}}}}"#),
        format!(r#"{{"_type":"struct","fields":[{{"name":"a","type":{{"_type":"scalar","name":"DATE"}}}},{{"name":"b","type":{inner}}}]}}"#),
        format!(r#"{{"_type":"tagged","slots":[{{"kind":"Integer","type":{inner}}}]}}"#),
    ];
    for sample in &samples {
        let t = type_of(sample).unwrap();
        let open = TypeTable::open(&[]).unwrap();
        assert_eq!(to_compact(&write_type(&t)), r#"{"_type":"ref","n":0}"#, "{sample}");
        // its entry is the type in place: what it holds holds no type, and is written where it stands
        let written = entries(&to_compact(&open.written()));
        assert_eq!(to_compact(&written[0]), *sample);
        drop(open);
        let _open = TypeTable::open(&written).unwrap();
        assert_eq!(type_of(r#"{"_type":"ref","n":0}"#).unwrap(), t);
    }
    // a type that holds only scalars and decimals is written in place, table or no table
    let _open = TypeTable::open(&[]).unwrap();
    for flat in [
        inner.to_owned(),
        r#"{"_type":"scalar","name":"BIGINT"}"#.to_owned(),
        r#"{"_type":"decimal","precision":38,"scale":18}"#.to_owned(),
        r#"{"_type":"struct","fields":[]}"#.to_owned(),
        r#"{"_type":"map","key":{"_type":"scalar","name":"VARCHAR"},"value":{"_type":"scalar","name":"JSON"}}"#.to_owned(),
    ] {
        assert_eq!(to_compact(&write_type(&type_of(&flat).unwrap())), flat);
    }
}

#[test]
fn a_bad_type_table_is_refused() {
    let refused = |table: &str| TypeTable::open(&entries(table)).err().expect(table).0;
    // a reference to itself, to a later entry, to none, of no number
    for (table, n) in [
        (r#"[{"_type":"array","element":{"_type":"ref","n":0}}]"#, "0"),
        (r#"[{"_type":"array","element":{"_type":"ref","n":1}},{"_type":"scalar","name":"DATE"}]"#, "1"),
        (r#"[{"_type":"array","element":{"_type":"ref","n":-1}}]"#, "-1"),
    ] {
        assert_eq!(
            refused(table),
            format!("a type reference to entry {n} of a type table of 0 entries read")
        );
    }
    assert!(refused(r#"[{"_type":"ref","n":"0"}]"#).contains("'n'"));
    assert!(refused(r#"[{"_type":"ref"}]"#).contains("'n'"));
    // an entry that is no object, or no type
    assert!(TypeTable::open(&entries("[1]")).is_err());
    assert_eq!(refused(r#"[{"_type":"intLit"}]"#), "unknown SQL type tag 'intLit'");
    // a reference past the table, read through it
    let open = TypeTable::open(&entries(r#"[{"_type":"scalar","name":"DATE"}]"#)).unwrap();
    assert_eq!(type_of(r#"{"_type":"ref","n":0}"#).unwrap(), SqlType::Scalar(Scalar::Date));
    assert_eq!(
        type_of(r#"{"_type":"ref","n":1}"#).unwrap_err().0,
        "a type reference to entry 1 of a type table of 1 entries read"
    );
    drop(open);
    // a failed table is closed: no table is open after it
    assert!(TypeTable::open(&entries(r#"[{"_type":"array","element":{"_type":"ref","n":0}}]"#)).is_err());
    assert_eq!(type_of(r#"{"_type":"ref","n":0}"#).unwrap_err().0, "unknown SQL type tag 'ref'");
}

/// `levels` entries of a table, each a struct that holds the entry before it TWICE (and the first a struct of one
/// DATE): `levels` type objects that are two to the `levels` written in place.
fn doubling(levels: usize) -> String {
    let mut table = vec![r#"{"_type":"struct","fields":[{"name":"f","type":{"_type":"scalar","name":"DATE"}}]}"#.to_owned()];
    for n in 0..levels {
        table.push(format!(
            r#"{{"_type":"struct","fields":[{{"name":"a","type":{{"_type":"ref","n":{n}}}}},{{"name":"b","type":{{"_type":"ref","n":{n}}}}}]}}"#
        ));
    }
    format!("[{}]", table.join(","))
}

#[test]
fn a_table_is_as_large_as_its_entries_whatever_they_stand_for() {
    // main holds a type held twice a level in as many objects as levels and answers (MEASURED: 40 levels at seven
    // dialects): the table is read, compared, hashed, keyed, written and dropped in its ENTRIES. 200 levels are
    // 2^200 type objects in place: any read through each holder would not end
    let levels = 200;
    let table = entries(&doubling(levels));
    let last = format!(r#"{{"_type":"ref","n":{levels}}}"#);
    let (first, again, written) = {
        let _open = TypeTable::open(&table).unwrap();
        let first = type_of(&last).unwrap();
        let again = type_of(&last).unwrap();
        // written back: one entry a level, each a reference to the one before
        let written = {
            let out = TypeTable::open(&[]).unwrap();
            let at = to_compact(&write_type(&first));
            (at, out.written())
        };
        (first, again, written)
    };
    // (the innermost struct holds a DATE alone: in place, in the entry that holds it)
    assert_eq!(written.0, format!(r#"{{"_type":"ref","n":{}}}"#, levels - 1));
    assert_eq!(written.1.as_arr().unwrap().len(), levels);
    // ... and the table written is read and written again as itself
    let rewritten = {
        let _open = TypeTable::open(written.1.as_arr().unwrap()).unwrap();
        let t = type_of(&written.0).unwrap();
        let out = TypeTable::open(&[]).unwrap();
        let at = to_compact(&write_type(&t));
        (at, out.written())
    };
    assert_eq!(rewritten.0, written.0);
    assert_eq!(to_compact(&rewritten.1), to_compact(&written.1));
    // equal by identity first, at each level (Java's `Objects.equals`; `Arc`'s own `Eq` shortcut)
    assert!(first == again);
    // a second reading of the same table shares nothing with the first: the two are equal types of 2^200 objects
    // each, and comparing THEM reads each through (as Java's `equals` of two such records would) -- not asked here;
    // but a type built over the first's own parts is compared in its entries
    let SqlType::Struct { fields } = &first else { panic!() };
    let rebuilt = SqlType::Struct {
        fields: fields.iter().cloned().collect::<Vec<StructField>>().into(),
    };
    assert!(rebuilt == first);
    // hashed: the same words with a memo open and with none (a function of the content), each part read once
    // under the memo; with none a small one is read through
    use std::hash::{Hash, Hasher};
    let hash = |t: &SqlType| {
        let mut h = std::collections::hash_map::DefaultHasher::new();
        t.hash(&mut h);
        h.finish()
    };
    let (large, large_again, rebuilt_hash) = {
        let _memo = TypeMemo::open();
        (hash(&first), hash(&again), hash(&rebuilt))
    };
    assert_eq!(large, large_again);
    assert_eq!(large, rebuilt_hash);
    let small_table = entries(&doubling(10));
    let (small, small_other) = {
        let _open = TypeTable::open(&small_table).unwrap();
        let small = type_of(r#"{"_type":"ref","n":10}"#).unwrap();
        drop(_open);
        // the same content read apart: no part shared with `small`
        let _open = TypeTable::open(&small_table).unwrap();
        (small, type_of(r#"{"_type":"ref","n":10}"#).unwrap())
    };
    assert!(small == small_other);
    let unmemoed = hash(&small);
    let memoed = {
        let _memo = TypeMemo::open();
        (hash(&small), hash(&small_other))
    };
    assert_eq!((unmemoed, unmemoed), memoed);
    assert_eq!(hash(&small_other), unmemoed);
    let SqlType::Struct { fields } = &small else { panic!() };
    assert_ne!(hash(&fields[0].r#type), unmemoed);
    // keyed: a type's text in a key is its number -- one for equal types, two for unequal ones; outside a key, and
    // with no memo open, the text is the derived one
    let derived = format!("{small:?}");
    assert!(derived.starts_with("Struct { fields: [StructField { name: \"a\", type: Struct { fields: ["));
    assert_eq!(TypeMemo::keyed(|| format!("{small:?}")), derived);
    {
        let _memo = TypeMemo::open();
        assert_eq!(format!("{small:?}"), derived);
        let key = TypeMemo::keyed(|| format!("{first:?}"));
        assert!(key.starts_with("Type#"), "{key}");
        assert_eq!(TypeMemo::keyed(|| format!("{again:?}")), key);
        assert_eq!(TypeMemo::keyed(|| format!("{rebuilt:?}")), key);
        let small_key = TypeMemo::keyed(|| format!("{small:?}"));
        assert_ne!(small_key, key);
        assert_eq!(TypeMemo::keyed(|| format!("{small_other:?}")), small_key);
        let SqlType::Struct { fields } = &first else { panic!() };
        assert_ne!(TypeMemo::keyed(|| format!("{:?}", fields[0].r#type)), key);
        // a type that holds no type, or types that hold none, is its own text in a key too
        assert_eq!(TypeMemo::keyed(|| format!("{:?}", SqlType::Scalar(Scalar::Date))), "Scalar(Date)");
        let list = SqlType::Array { element: std::sync::Arc::new(SqlType::Scalar(Scalar::Date)) };
        assert_eq!(TypeMemo::keyed(|| format!("{list:?}")), "Array { element: Scalar(Date) }");
        assert_eq!(format!("{small:?}"), derived);
    }
    // the door's counts: as deep as the text in place, counted in the entries
    let args = parse_with_depth(&format!(r#"{{"types":{}}}"#, doubling(levels)), 64).unwrap();
    assert_eq!(table_depth(&args), 3 * (levels + 1) + 1);
    // (the last entry is two levels inside the args)
    assert!(nests_in_all_past(&args, 3 * (levels + 1) + 2));
    assert!(!nests_in_all_past(&args, 3 * (levels + 1) + 3));
    // 8 entries each holding the one before 1,000 times: 10^24 objects in place
    let mut thousandfold = vec![r#"{"_type":"scalar","name":"DATE"}"#.to_owned()];
    for n in 0..8 {
        let field = format!(r#"{{"name":"a","type":{{"_type":"ref","n":{n}}}}}"#);
        thousandfold.push(format!(r#"{{"_type":"struct","fields":[{}]}}"#, vec![field; 1000].join(",")));
    }
    let table = entries(&format!("[{}]", thousandfold.join(",")));
    let _open = TypeTable::open(&table).unwrap();
    let t = type_of(r#"{"_type":"ref","n":8}"#).unwrap();
    assert!(t == t.clone());
    let _memo = TypeMemo::open();
    assert_eq!(hash(&t), hash(&t.clone()));
}

#[test]
fn a_tables_types_are_counted_as_deep_as_their_text_in_place() {
    // the levels of JSON a text nests: the least limit lite_json parses it at
    let levels = |text: &str| {
        (1..).find(|most| parse_with_depth(text, *most).is_ok()).unwrap()
    };
    for n in [1usize, 2, 3, 17, 40] {
        let t = type_of(&struct_nest_in_place(n)).unwrap();
        // the type in a fact in an args object, in place ...
        let in_place = format!(
            r#"{{"query":{{"_type":"typed","sqlType":{},"nullable":true}}}}"#,
            to_compact(&write_type(&t))
        );
        // ... and through a table
        let (used, table) = {
            let open = TypeTable::open(&[]).unwrap();
            let used = to_compact(&write_type(&t));
            (used, to_compact(&open.written()))
        };
        let tabled = format!(r#"{{"query":{{"_type":"typed","sqlType":{used},"nullable":true}},"types":{table}}}"#);
        let (a, b) = (parse_with_depth(&in_place, 1 << 20).unwrap(), parse_with_depth(&tabled, 1 << 20).unwrap());
        let deep = levels(&in_place);
        assert_eq!(deep, 2 + 3 * n + 1, "{n} struct types");
        assert!(!nests_in_all_past(&a, 1), "args with no table are not measured: the parse measured them");
        assert_eq!(table_depth(&a), 0);
        if n < 3 {
            // one entry at most, of a type in place: nothing a reference adds
            assert!(table_depth(&b) <= 3 * 2 + 1);
        }
        if n >= 2 {
            // the deepest entry is the whole type: its levels in place
            assert_eq!(table_depth(&b), 3 * n + 1, "{n} struct types");
            assert!(nests_in_all_past(&b, deep - 1), "{n}");
            assert!(!nests_in_all_past(&b, deep), "{n}");
        }
    }
}

#[test]
fn a_nest_of_typed_literals_is_text_as_long_as_the_nest() {
    // struct literals, each the next one's field (main's `structLitType`: a literal's type holds its field's
    // literal's type): MirJson's text in place and the seam's with a table, at n and 2n literals
    let nest = |n: usize| {
        let mut e = SqlExpr::IntLit {
            value: 1,
            r#type: TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Bigint),
                nullable: false,
            },
        };
        for _ in 0..n {
            let TypeFact::Typed { r#type: below, .. } = e.r#type().clone() else {
                panic!("untyped")
            };
            e = SqlExpr::StructLit {
                fields: vec![StructLitField {
                    name: "f".to_owned(),
                    value: e,
                    declared: None,
                }],
                r#type: TypeFact::Typed {
                    r#type: SqlType::Struct {
                        fields: vec![StructField {
                            name: "f".to_owned(),
                            r#type: below,
                        }]
                        .into(),
                    },
                    nullable: false,
                },
            };
        }
        e
    };
    let run = move || {
        let (small, large) = (nest(200), nest(400));
        let in_place = |e: &SqlExpr| to_compact(&write_expr(e)).len();
        let tabled = |e: &SqlExpr| {
            let open = TypeTable::open(&[]).unwrap();
            let text = to_compact(&write_expr(e));
            let table = open.written();
            // read back through its table, the tree is the tree
            let Node::Arr(written) = &table else { panic!("no table") };
            drop(open);
            let _open = TypeTable::open(written).unwrap();
            let node = parse_with_depth(&text, 1 << 20).unwrap();
            assert_eq!(&read_expr(node.as_obj().unwrap()).unwrap(), e);
            text.len() + to_compact(&table).len()
        };
        // in place: the square (four times the text for twice the literals)
        assert!(in_place(&large) > in_place(&small) * 39 / 10);
        // with the table: the nest (twice the text, and a little for the longer numbers)
        let (a, b) = (tabled(&small), tabled(&large));
        assert!(b < a * 21 / 10, "{a} chars at 200 literals, {b} at 400");
        assert!(b * 20 < in_place(&large));
    };
    std::thread::Builder::new().stack_size(256 << 20).spawn(run).unwrap().join().unwrap();
}

// ---------------------------------------------------------------- the resync with main e1ec68ff6f (stage R, step R2)

/// The two sources main gained are PLACED REFUSALS under the swap (rulings 71, 72), in the one wording; an unknown
/// source is still refused by name.
#[test]
fn the_sources_held_and_deployed_are_refused_under_the_swap() {
    let held = t("held", &[("identity", &s("i")), ("alias", &s("a")), ("outputs", "[]")]);
    assert_eq!(
        refusal(&held, read_source),
        "a read of a table the session holds (the source 'held', which only Deephaven's plans build) is not in the \
         Rust SQL layer yet: refused under the swap [deephaven] (--//core_rust:swap; ruling 71); main's Java answers \
         it with the flag unset"
    );
    let deployed = t("deployed", &[("accessPoint", &s("p")), ("alias", &s("a")), ("outputs", "[]")]);
    assert_eq!(
        refusal(&deployed, read_source),
        "a read of a deployed view or function (the source 'deployed') is not in the Rust SQL layer yet: refused \
         under the swap [deployed-read] (--//core_rust:swap; ruling 72); main's Java answers it with the flag unset"
    );
    for text in [&held, &deployed] {
        let node = parse_with_depth(text, MAX_DEPTH).unwrap();
        let e = read_source(node.as_obj().unwrap()).unwrap_err();
        assert!(crate::swap_refusal::is_refusal(&e), "{}", e.0);
    }
}

/// NO KEY IS DROPPED (stage R, step R3; the coordinator's call under ruling 72): a key of an object that this reader
/// does not read is refused by its name. Every sample of every `every_*_round_trips` test is held to it, object by
/// object ([`round_trip`]); here the rule's own wording and its edges.
#[test]
fn a_key_of_no_record_is_refused_by_name_and_never_dropped() {
    let parsed = |text: &str| parse_with_depth(text, MAX_DEPTH).unwrap();
    // a query that reads a table: the select, its projection, the expression, each fact and type, each output column,
    // the source and its quoting -- every record of it; the stored types are a map (its keys are columns' names)
    let text = select_from(&table());
    let node = parsed(&text);
    let held = no_key_is_dropped(&node, read_query);
    assert_eq!(held, records(&node, None));
    assert!(held >= 12, "{held} records");
    // the wording: the key, and the kind of the object that holds it (its tag; an object with none is "an object")
    let with = |text: &str, at: &str, key: &str| text.replacen(at, &format!("{at}\"{key}\":1,"), 1);
    assert_eq!(
        refusal(&with(&text, "{\"_type\":\"select\",", "sample"), read_query),
        "unknown key 'sample' of a 'select': the Rust SQL layer's reader does not read it (refused by name, never \
         dropped)"
    );
    assert_eq!(
        refusal(&with(&text, "{\"schema\":false,", "catalog"), read_query),
        "unknown key 'catalog' of an object: the Rust SQL layer's reader does not read it (refused by name, never \
         dropped)"
    );
    // a key one kind reads is no key of another: a dual source has no alias
    assert_eq!(
        refusal(&t("dual", &[("alias", &s("d"))]), read_source),
        "unknown key 'alias' of a 'dual': the Rust SQL layer's reader does not read it (refused by name, never dropped)"
    );
    // the reader's own refusals come first: what is wrong with what it reads, then what it does not read
    assert_eq!(
        refusal(&t("nope", &[("sample", "1")]), read_source),
        "unknown source tag 'nope'"
    );
    // a map's keys are names, not components: a stored column of any name is read
    let stored = with(&text, "\"storedTypes\":{", "noSuchKey");
    assert_eq!(refusal(&stored, read_query), "expected a JSON object");
    // a reference into the seam's type table holds its entry's number and nothing else
    {
        let entry = parsed(&t("array", &[("element", &t("array", &[("element", &scalar("BIGINT"))]))]));
        let _open = TypeTable::open(&[entry]).unwrap();
        let reference = parsed(r#"{"_type":"ref","n":0}"#);
        assert!(read_type(reference.as_obj().unwrap()).is_ok());
        let stray = parsed(r#"{"_type":"ref","n":0,"m":1}"#);
        assert_eq!(
            read_type(stray.as_obj().unwrap()).unwrap_err().0,
            "unknown key 'm' of a 'ref': the Rust SQL layer's reader does not read it (refused by name, never dropped)"
        );
    }
    // the two keys of a frozen plan's parameter that main's reader reads nothing of are known, and not read
    let frozen = e(
        "planParam",
        &unknown_fact(),
        &[
            ("name", &s("n")),
            ("kind", &s("FLOAT")),
            ("optional", "false"),
            ("enumMapFn", "null"),
            ("byValue", "null"),
        ],
    );
    assert!(read_expr(parsed(&frozen).as_obj().unwrap()).is_ok());
}

/// The four keys main's MirJson (and the seam's DDL codec) write since e1ec68ff6f, each read or refused in its area
/// (stage R, step R3: they were loud temporaries of step R2).
#[test]
fn the_keys_of_mains_tip_are_read_or_are_refused_with_the_landing() {
    // a raise's `among`: read, written back (an entry's keys in this writer's order), sorted by place as Java's
    // TreeMap; absent, the raise as it always was
    let entry = |operand: &str, texts: &[&str]| {
        let texts: Vec<String> = texts.iter().map(|t| s(t)).collect();
        let texts: Vec<&str> = texts.iter().map(String::as_str).collect();
        o(&[("operand", operand), ("texts", &a(&texts))])
    };
    let raise = |among: &str| {
        e(
            "raiseText",
            &typed(&scalar("VARCHAR"), false),
            &[
                ("kind", &s("USER_FAIL")),
                ("operands", &a(&[&str_lit("boom"), &str_lit("bang")])),
                ("among", among),
            ],
        )
    };
    let SqlExpr::RaiseText { among, .. } = expr(&raise(&a(&[&entry("0", &["x", "y"]), &entry("1", &[])]))) else {
        panic!()
    };
    assert_eq!(
        among.into_iter().collect::<Vec<_>>(),
        [(0, vec!["x".to_owned(), "y".to_owned()]), (1, vec![])]
    );
    // Java's `Map.of("operand", .., "texts", ..)` writes its two keys in the JVM's order: either is read; and the
    // places are written back sorted
    let swapped = raise(&a(&[
        &o(&[("texts", &a(&[&s("b")])), ("operand", "1")]),
        &o(&[("texts", &a(&[&s("a")])), ("operand", "0")]),
    ]));
    let node = parse_with_depth(&swapped, MAX_DEPTH).unwrap();
    let read = read_expr(node.as_obj().unwrap()).unwrap();
    assert_eq!(
        to_compact(&write_expr(&read)),
        raise(&a(&[&entry("0", &["a"]), &entry("1", &["b"])]))
    );
    // an entry's own keys are held too
    let stray = raise(&a(&[&o(&[("operand", "0"), ("texts", "[]"), ("text", "[]")])]));
    assert_eq!(
        refusal(&stray, read_expr),
        "unknown key 'text' of an object: the Rust SQL layer's reader does not read it (refused by name, never dropped)"
    );

    // a name's quoting in a catalog: only the landing of a batch in a catalog builds one -- refused with it
    let in_a_catalog = o(&[
        ("schema", "false"),
        ("table", "false"),
        ("in", &o(&[("name", &s("lake")), ("schema", &s("main"))])),
    ]);
    let landing = |what: &str| {
        format!(
            "{what} is not in the Rust SQL layer yet: refused under the swap [landing] (--//core_rust:swap; ruling \
             71); main's Java answers it with the flag unset"
        )
    };
    let quoting_in = landing(
        "a table of a catalog beside the connection's own database (a name's quoting 'in', which only the landing of \
         a batch in a catalog builds)",
    );
    let drop = t(
        "dropTable",
        &[("schema", "null"), ("table", &s("T")), ("quoting", &in_a_catalog)],
    );
    assert_eq!(refusal(&drop, read_ddl), quoting_in);
    let delete = t(
        "deleteAll",
        &[("schema", "null"), ("table", &s("T")), ("quoting", &in_a_catalog)],
    );
    assert_eq!(refusal(&delete, read_dml), quoting_in);
    let node = parse_with_depth(&delete, MAX_DEPTH).unwrap();
    assert!(crate::swap_refusal::is_refusal(&read_dml(node.as_obj().unwrap()).unwrap_err()));
    // ... and a null one is none (Java's `getObjOr("in", null)`)
    let none = o(&[("schema", "false"), ("table", "false"), ("in", "null")]);
    let node = parse_with_depth(
        &t("deleteAll", &[("schema", "null"), ("table", &s("T")), ("quoting", &none)]),
        MAX_DEPTH,
    )
    .unwrap();
    assert!(read_dml(node.as_obj().unwrap()).is_ok());

    // a table made only where there is none: read (Java's `getBoolOr("ifNotExists", false)`), written only when set
    let table = |extra: &[(&str, &str)]| {
        let q = quoting();
        let mut fields = vec![
            ("schema", "null"),
            ("table", "\"T\""),
            ("quoting", q.as_str()),
            ("columns", "[]"),
            ("temporary", "false"),
        ];
        fields.extend_from_slice(extra);
        t("createTable", &fields)
    };
    let made = round_trip(&table(&[("ifNotExists", "true")]), read_ddl, write_ddl);
    assert!(matches!(made, SqlDdl::CreateTable { if_not_exists: true, .. }));
    let plain = round_trip(&table(&[]), read_ddl, write_ddl);
    assert!(matches!(plain, SqlDdl::CreateTable { if_not_exists: false, .. }));
    let node = parse_with_depth(&table(&[("ifNotExists", "false")]), MAX_DEPTH).unwrap();
    assert_eq!(to_compact(&write_ddl(&read_ddl(node.as_obj().unwrap()).unwrap())), table(&[]));

    // a schema made in a catalog: the landing's too
    let schema = t(
        "createSchema",
        &[
            ("schema", &s("S")),
            ("quoted", "false"),
            ("in", &o(&[("name", &s("lake")), ("schema", &s("main"))])),
        ],
    );
    assert_eq!(
        refusal(&schema, read_ddl),
        landing(
            "a schema made in a catalog beside the connection's own database (a createSchema's 'in', which only the \
             landing of a batch in a catalog builds)"
        )
    );
    // createSchema's own ifNotExists (written when false since 94bae0851c) is read as before
    let plain = t(
        "createSchema",
        &[("schema", &s("S")), ("quoted", "false"), ("ifNotExists", "false")],
    );
    let node = parse_with_depth(&plain, MAX_DEPTH).unwrap();
    assert!(read_ddl(node.as_obj().unwrap()).is_ok());
}
