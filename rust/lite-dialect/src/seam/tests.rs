// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Every op of the seam through [`dispatch`], each answer held to what Java's `SqlDialect` answers for DuckDB
//! (`DuckDb.java`'s overrides, `AnsiSqlRenderer`'s implementations, the interface's defaults), and the records' JSON
//! forms `SEAM.md` gives. The golden dump holds the renders (`tests/dialect_differential.rs`).

use super::*;
use crate::catalog_model::CatalogColumn;
use crate::dialect::SqlDialect;

const DUCKDB: &str = r#"{"dialect":"DuckDb","server":null}"#;

fn ok(op: &str, args: &str) -> String {
    dispatch(DUCKDB, op, args).unwrap_or_else(|r| panic!("{op} {args}: {r}"))
}

fn refused(op: &str, args: &str) -> Refusal {
    match dispatch(DUCKDB, op, args) {
        Ok(answer) => panic!("{op} {args} answered {answer}"),
        Err(r) => r,
    }
}

/// A select over raw SQL, as the dump holds one (`query.render`).
const RAW_SELECT: &str = r#"{"_type":"select","projections":[],"distinct":false,"from":{"_type":"rawSql","sql":"select 3 as V","alias":"_p","outputs":[],"writtenFor":"DuckDB"},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":0,"offset":null,"outputs":[]}"#;

/// A select of one plan parameter (`query.renderStatement`).
const PARAM_SELECT: &str = r##"{"_type":"select","projections":[{"expr":{"_type":"planParam","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":false},"name":"#count","kind":"OTHER","optional":false,"enumMapFn":null,"declared":null},"alias":"value","out":{"name":"value","type":{"_type":"scalar","name":"BIGINT"},"nullable":false,"origin":"DERIVED"}}],"distinct":false,"from":{"_type":"dual"},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[{"name":"value","type":{"_type":"scalar","name":"BIGINT"},"nullable":false,"origin":"DERIVED"}]}"##;

const CREATE_TABLE: &str = r#"{"_type":"createTable","schema":null,"table":"T","quoting":{"schema":false,"table":false},"columns":[{"name":"ID","declaredQuoted":false,"type":{"_type":"plain","kind":"INTEGER"},"notNull":true,"primaryKey":true}],"temporary":false}"#;

const INSERT_VALUES: &str = r#"{"_type":"insertValues","schema":null,"table":"T","quoting":{"schema":false,"table":false},"columns":["ID"],"quotedColumns":[],"rows":[[{"_type":"stringLit","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"VARCHAR"},"nullable":false},"value":"2"}]]}"#;

const INSERT_FROM_TABLE: &str = r#"{"_type":"insertFromTable","schema":"s","table":"t","quoting":{"schema":false,"table":false},"columns":[],"quotedColumns":[],"source":"legend_row_load"}"#;

fn wrap(key: &str, mir: &str) -> String {
    format!("{{\"{key}\":{mir}}}")
}

#[test]
fn facts_are_duckdbs() {
    assert_eq!(
        ok("facts", "{}"),
        r#"{"relational":true,"inProcess":true,"#.to_owned()
            + r#""dropsStagedTablesWithTheirTransaction":false,"needsStaticPivot":false,"#
            + r#""inMemoryPath":":memory:","scriptAbort":"ROLLBACK","sessionSetup":["SET TimeZone='UTC'"],"#
            + r#""keysSnapshot":"TRANSACTION","resultColumnLimit":null,"verdictSavepoint":null,"fusedStatementBudget":2147483647,"timestampColumnDigits":6,"finestTimestampDigits":9,"raiseReadBack":null,"databaseSettings":null,"writesEachReadOfAWithAgain":false,"stagesSharedRelations":false,"testSessionSetup":["SET threads TO 1"],"floatLiteralKind":"DOUBLE","fusedMembers":2147483647,"hasErf":false,"landingSessionSetup":[]}"#
    );
}

/// A dialect that overrides nothing of the interface: Java's defaults, each refusal naming it.
struct Plain;

impl SqlDialect for Plain {
    fn passed(&self, query: SqlQuery) -> Result<SqlQuery, Refusal> {
        Ok(query)
    }

    fn dialect_name(&self) -> &'static str {
        "Plain"
    }
    fn deliver(&self, _: &crate::dialect::DataPayload) -> Result<lite_sql::SqlSource, Refusal> {
        Err(Refusal::capability("Plain delivers no payload"))
    }
    fn timestamp_column_digits(&self) -> i32 {
        6
    }
    fn finest_timestamp_digits(&self) -> i32 {
        9
    }
    fn raise_read_back(&self) -> Option<crate::dialect::RaiseReadBack> {
        None
    }
    fn database_settings(&self) -> Option<crate::dialect::DatabaseSettings> {
        None
    }
    fn render(&self, _: SqlQuery) -> Result<String, Refusal> {
        Ok("q".into())
    }
    fn render_inline(&self, _: SqlQuery) -> Result<String, Refusal> {
        Ok("q".into())
    }
    fn render_statement(&self, _: SqlQuery) -> Result<RenderedStatement, Refusal> {
        Ok(RenderedStatement::plain("q".into()))
    }
    fn render_ddl(&self, _: &lite_sql::SqlDdl) -> Result<String, Refusal> {
        Ok("ddl".into())
    }
    fn render_dml(&self, _: &lite_sql::SqlDml) -> Result<String, Refusal> {
        Ok("dml".into())
    }
    fn render_dml_statement(&self, _: &lite_sql::SqlDml) -> Result<RenderedStatement, Refusal> {
        Ok(RenderedStatement::plain("dml".into()))
    }

    fn csv_load(&self, load: &lite_sql::SqlDml) -> Result<crate::dialect::CsvLoad, Refusal> {
        let _ = load;
        unreachable!()
    }
    fn stored_name(&self, n: &str, _: bool) -> String {
        n.into()
    }
    fn physical_name(&self, n: &str) -> String {
        n.into()
    }
    fn insert_column_name(&self, n: &str, _: bool) -> String {
        n.into()
    }
    fn reads_stored(&self, _: &lite_sql::ColumnType) -> bool {
        false
    }
    fn table_name_spelled(&self, n: &str, _: lite_sql::NameQuoting) -> String {
        n.into()
    }
}

#[test]
fn the_interfaces_defaults_answer_as_javas() {
    let d = Plain;
    assert_eq!(
        to_compact(&facts(&d)),
        r#"{"relational":true,"inProcess":false,"#.to_owned()
            + r#""dropsStagedTablesWithTheirTransaction":false,"needsStaticPivot":false,"#
            + r#""inMemoryPath":null,"scriptAbort":null,"sessionSetup":[],"#
            + r#""keysSnapshot":{"refused":{"kind":"DIALECT_CAPABILITY","message":"a dynamic pivot's probe plan reached "#
            + r#"Plain, which says no snapshot for it"}},"resultColumnLimit":{"refused":{"kind":"DIALECT_CAPABILITY","#
            + r#""message":"a dynamic pivot's probe plan reached Plain, which says no column limit for it"}},"verdictSavepoint":null,"fusedStatementBudget":2147483647,"timestampColumnDigits":6,"finestTimestampDigits":9,"raiseReadBack":null,"databaseSettings":null,"writesEachReadOfAWithAgain":false,"stagesSharedRelations":false,"testSessionSetup":[],"floatLiteralKind":"DOUBLE","fusedMembers":2147483647,"hasErf":false,"landingSessionSetup":[]}"#
    );
    assert_eq!(d.script(&["a".into(), "b".into()]), "a;\nb;");
    // no statement, no `;` (main's terminatedEach, #153: 2026-12-08, the merge of main at 2a35b99442)
    assert_eq!(d.script(&[]), "");
    assert_eq!(d.typing_wire_name(Some("int4")).as_deref(), Some("INTEGER"));
    let column = CatalogColumn {
        name: "c".into(),
        data_type: "POINT".into(),
        logical_type: None,
        precision: None,
        scale: None,
        not_null: false,
    };
    assert_eq!(
        d.catalog_type(&column).unwrap_err().message,
        "reading this database's catalog type 'POINT' is not implemented for Plain"
    );
    let r = d.catalog_columns_query("s", "t").unwrap_err();
    assert_eq!(
        (r.class, r.kind()),
        (Refusal::UNSUPPORTED_OPERATION, "UNSUPPORTED_OPERATION")
    );
    assert_eq!(r.message, "the platform asks no catalog question of Plain");
    assert_eq!(
        d.bare_name_reaches("x").unwrap_err().message,
        "reading this database's catalog names is not implemented for Plain"
    );
    assert_eq!(d.copy_select_list(&[]).unwrap(), "*");
    let one = [Conversion {
        column: "a".into(),
        sql: "b".into(),
    }];
    assert_eq!(
        d.copy_select_list(&one).unwrap_err().message,
        "a copy that converts columns in its star select is not implemented for Plain"
    );
    assert_eq!(
        d.host_operations().open_database("p").unwrap_err().message,
        "a project's own database on Plain is not built: only DuckDB makes one so far \
         (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md C5)"
    );
}

#[test]
fn a_dialects_passed_tree_crosses_the_seam_as_mirjson() {
    // main's AnsiSqlRenderer.passed (PassedTrees, the cast-and-case census's reader): the tree after the render passes,
    // as MirJson writes it (an absent HAVING, QUALIFY and OFFSET unwritten, main's) -- a raw source no pass changes
    // comes back as it went
    assert_eq!(
        ok("passed", &wrap("query", RAW_SELECT)),
        r#"{"_type":"select","projections":[],"distinct":false,"from":{"_type":"rawSql","sql":"select 3 as V","alias":"_p","outputs":[],"writtenFor":"DuckDB"},"where":null,"groupBy":[],"orderBy":[],"limit":0,"outputs":[]}"#
    );
    // a refusal of the passes is the seam's
    let r = refused("passed", r#"{"query":{"_type":"nope"}}"#);
    assert_eq!(r.kind(), "ILLEGAL_ARGUMENT", "{r}");
}

#[test]
fn queries_render_as_text_inline_and_statements() {
    assert_eq!(
        ok("query.render", &wrap("query", RAW_SELECT)),
        r#""SELECT *\nFROM (select 3 as V) AS _p\nLIMIT 0""#
    );
    assert_eq!(
        ok("query.renderInline", &wrap("query", RAW_SELECT)),
        r#""SELECT * FROM (select 3 as V) AS _p LIMIT 0""#
    );
    assert_eq!(
        ok("query.renderStatement", &wrap("query", RAW_SELECT)),
        r#"{"sql":"SELECT *\nFROM (select 3 as V) AS _p\nLIMIT 0","binds":[],"regions":[],"sites":[]}"#
    );
    assert_eq!(
        ok("query.renderStatement", &wrap("query", PARAM_SELECT)),
        r##"{"sql":"SELECT ? AS value","binds":[{"parameter":"#count","binding":{"_type":"one","nullType":"BIGINT","asText":null}}],"regions":[],"sites":[]}"##
    );
    // a parameter reaching text is refused, as Java's render refuses it
    let r = refused("query.render", &wrap("query", PARAM_SELECT));
    assert_eq!(r.class, Refusal::ILLEGAL_STATE, "{r}");
    assert_eq!(
        r.message,
        "a statement with bound parameters [Bind[parameter=#count, binding=One[nullType=BIGINT, asText=null, declared=null]]] was asked \
         for as text: render it as a statement"
    );
}

#[test]
fn the_spec_carries_no_scan_order() {
    let join = r#"{"_type":"select","projections":[],"distinct":false,"from":{"_type":"join","left":{"_type":"table","name":"A","alias":"t0","outputs":[],"call":false,"storedTypes":{},"quoting":{"schema":false,"table":false}},"right":{"_type":"table","name":"B","alias":"t1","outputs":[],"call":false,"storedTypes":{},"quoting":{"schema":false,"table":false}},"kind":"INNER","on":{"_type":"call","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"BOOLEAN"},"nullable":true},"fn":"EQUAL","args":[{"_type":"column","type":{"_type":"unknown"},"table":"t0","name":"K","origin":"PHYSICAL"},{"_type":"column","type":{"_type":"unknown"},"table":"t1","name":"K","origin":"PHYSICAL"}]},"outputs":[]},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":3,"offset":null,"outputs":[]}"#;
    let plain = ok("query.render", &wrap("query", join));
    assert!(!plain.contains("rowid"), "{plain}");
    // (the edge's DuckDB, the upstream style's, ordering nothing it was not asked to -- main's B9, `b014747715`, S446,
    // merged 2026-12-02: gone 2026-12-08 with the style, the owner's ruling 54)
    // missing: as written; the flag, on or off, anywhere: no field of a spec, refused by name; its count, no op
    let bare = dispatch(r#"{"dialect":"DuckDb"}"#, "query.render", &wrap("query", join)).unwrap();
    assert_eq!(bare, plain);
    for spec in [
        r#"{"dialect":"DuckDb","server":null,"engineScanOrder":true}"#,
        r#"{"dialect":"DuckDb","engineScanOrder":false}"#,
        r#"{"dialect":"DuckDb","engineScanOrder":true}"#,
    ] {
        let r = dispatch(spec, "query.render", &wrap("query", join)).unwrap_err();
        assert_eq!(r.class, Refusal::ILLEGAL_ARGUMENT, "{spec}");
        assert_eq!(
            r.message,
            "a dialect's spec holds no field 'engineScanOrder': its fields are dialect, server, settings"
        );
    }
    assert_eq!(
        refused("scanOrderFirings", "{}").message,
        "unknown dialect op 'scanOrderFirings'"
    );
    // a server: named by no spec since main's SqlDialect lost forServer (2026-11-05), refused
    let served = dispatch(
        r#"{"dialect":"DuckDb","server":"1.4.1"}"#,
        "query.render",
        &wrap("query", join),
    )
    .unwrap_err();
    assert_eq!(
        served.message,
        "a dialect's spec names no server version: no dialect is chosen by one (main's SqlDialect, 2026-11-05)"
    );
}

#[test]
fn ddl_and_dml_render() {
    assert_eq!(
        ok("ddl.render", &wrap("ddl", CREATE_TABLE)),
        r#""Create Table T(ID INTEGER NOT NULL, PRIMARY KEY(ID));""#
    );
    assert_eq!(
        ok("dml.render", &wrap("dml", INSERT_VALUES)),
        r#""INSERT INTO T (ID) VALUES ('2');""#
    );
    assert_eq!(
        ok("dml.renderStatement", &wrap("dml", INSERT_FROM_TABLE)),
        r#"{"sql":"INSERT INTO s.t SELECT * FROM legend_row_load;","binds":[],"regions":[],"sites":[]}"#
    );
    // a DDL statement read as DML is refused by MirJson's reader
    let r = refused("dml.render", &wrap("dml", CREATE_TABLE));
    assert_eq!(
        (r.class, r.message.as_str()),
        (Refusal::ILLEGAL_ARGUMENT, "unknown DML statement tag 'createTable'")
    );
}

#[test]
fn names_are_spelled_by_duckdbs_rules() {
    assert_eq!(ok("physicalName", r#"{"name":"Orders"}"#), r#""Orders""#);
    assert_eq!(ok("physicalName", r#"{"name":"order"}"#), r#""\"order\"""#);
    assert_eq!(ok("physicalName", r#"{"name":"\"date\""}"#), r#""\"date\"""#);
    assert_eq!(ok("physicalName", r#"{"name":"a b"}"#), r#""\"a b\"""#);
    assert_eq!(
        ok("storedName", r#"{"name":"Orders","declaredQuoted":true}"#),
        r#""\"Orders\"""#
    );
    assert_eq!(
        ok("storedName", r#"{"name":"select","declaredQuoted":false}"#),
        r#""\"select\"""#
    );
    // the DDL's column rule: a bare name folded upper, a declared-quoted one as declared
    assert_eq!(
        ok("insertColumnName", r#"{"name":"id","declaredQuoted":false}"#),
        r#""ID""#
    );
    assert_eq!(
        ok("insertColumnName", r#"{"name":"Amt","declaredQuoted":true}"#),
        r#""\"Amt\"""#
    );
    let r = refused("storedName", r#"{"name":"x"}"#);
    assert_eq!(
        (r.class, r.message.as_str()),
        (Refusal::ILLEGAL_ARGUMENT, "missing field 'declaredQuoted'")
    );
}

// (raw_text_is_run_as_written_and_only_the_engines_text_op_translates: gone 2026-12-08 with the op "raw", main's
// SqlDialect.raw, #153 `85546560c6`; the owner's ruling 54 -- the_spec_holds_no_style_and_the_seam_no_raw_op)

#[test]
fn wire_names_fold_and_nothing_is_delivered_by_a_convention() {
    assert_eq!(ok("wireTypeName", r#"{"driverTypeName":null}"#), r#""""#);
    assert_eq!(ok("wireTypeName", r#"{"driverTypeName":"int8"}"#), r#""BIGINT""#);
    assert_eq!(
        ok("wireTypeName", r#"{"driverTypeName":"STRUCT(a INTEGER)"}"#),
        r#""STRUCT""#
    );
    assert_eq!(
        ok("typingWireName", r#"{"driverTypeName":"numeric(10, 2)"}"#),
        r#""DECIMAL(10,2)""#
    );
    assert_eq!(ok("typingWireName", r#"{}"#), r#""""#);
    assert_eq!(
        ok(
            "deliversOwn",
            r#"{"label":{"_type":"scalar","name":"BIGINT"},"wire":"BIGINT"}"#
        ),
        "false"
    );
    assert_eq!(
        ok(
            "deliversOwn",
            r#"{"label":{"_type":"decimal","precision":10,"scale":2},"wire":"DOUBLE"}"#
        ),
        "false"
    );
    assert_eq!(
        refused(
            "deliversOwn",
            r#"{"label":{"_type":"scalar","name":"NOPE"},"wire":"X"}"#
        )
        .message,
        "unknown scalar type 'NOPE'"
    );
}

#[test]
fn a_script_is_one_transaction() {
    assert_eq!(
        ok(
            "script",
            r#"{"statements":["CREATE TABLE a(x INT)","INSERT INTO a VALUES (1)"]}"#
        ),
        r#""BEGIN TRANSACTION;\nCREATE TABLE a(x INT);\nINSERT INTO a VALUES (1);\nCOMMIT;""#
    );
    // no statement, no `;` (main's terminatedEach, #153: 2026-12-08, the merge of main at 2a35b99442)
    assert_eq!(
        ok("script", r#"{"statements":[]}"#),
        r#""BEGIN TRANSACTION;\n\nCOMMIT;""#
    );
    // failingStatement went with main's SqlDialect (2026-11-10): no op
    assert_eq!(
        refused("failingStatement", "{}").message,
        "unknown dialect op 'failingStatement'"
    );
    assert_eq!(
        refused("script", r#"{"statements":[1]}"#).message,
        "field 'statements' is an array of strings"
    );
}

fn column(data_type: &str, logical: Option<&str>, precision: Option<i32>, scale: Option<i32>) -> String {
    let text = |s: Option<&str>| s.map_or("null".to_owned(), |s| format!("\"{s}\""));
    let int = |n: Option<i32>| n.map_or("null".to_owned(), |n| n.to_string());
    format!(
        r#"{{"column":{{"name":"c","dataType":"{data_type}","logicalType":{},"precision":{},"scale":{},"notNull":true}}}}"#,
        text(logical),
        int(precision),
        int(scale)
    )
}

#[test]
fn catalog_types_are_duckdbs_decisions() {
    let cases = [
        (
            "VARCHAR",
            Some("VARCHAR"),
            r#"{"read":"AS_STORED","declared":"VARCHAR(4096)","conversion":null,"reason":null}"#,
        ),
        (
            "BOOLEAN",
            Some("BOOLEAN"),
            r#"{"read":"AS_STORED","declared":"BIT","conversion":null,"reason":null}"#,
        ),
        (
            "UTINYINT",
            Some("UTINYINT"),
            r#"{"read":"AS_STORED","declared":"SMALLINT","conversion":null,"reason":null}"#,
        ),
        (
            "UBIGINT",
            Some("UBIGINT"),
            r#"{"read":"CONVERTED","declared":"DECIMAL(20,0)","conversion":"CAST(%s AS DECIMAL(20,0))","reason":null}"#,
        ),
        (
            "HUGEINT",
            Some("hugeint"),
            r#"{"read":"CONVERTED","declared":"DECIMAL(38,0)","conversion":"CAST(%s AS DECIMAL(38,0))","reason":null}"#,
        ),
        (
            "FLOAT",
            Some("FLOAT"),
            r#"{"read":"AS_STORED","declared":"REAL","conversion":null,"reason":null}"#,
        ),
        (
            "TIMESTAMP_NS",
            Some("TIMESTAMP_NS"),
            r#"{"read":"AS_STORED","declared":"TIMESTAMP","conversion":null,"reason":null}"#,
        ),
        (
            "TIMESTAMP WITH TIME ZONE",
            Some("TIMESTAMP WITH TIME ZONE"),
            r#"{"read":"COPY_CONVERTED","declared":"TIMESTAMP","conversion":"CAST(timezone('UTC', %s) AS TIMESTAMP)","reason":null}"#,
        ),
        (
            "UUID",
            Some("UUID"),
            r#"{"read":"AS_STORED","declared":"OTHER","conversion":null,"reason":null}"#,
        ),
        (
            "INTEGER[]",
            Some("LIST"),
            r#"{"read":"AS_STORED","declared":"SEMISTRUCTURED","conversion":null,"reason":null}"#,
        ),
        // JSON is an alias of VARCHAR, known by its own name
        (
            "JSON",
            Some("VARCHAR"),
            r#"{"read":"AS_STORED","declared":"SEMISTRUCTURED","conversion":null,"reason":null}"#,
        ),
        (
            "BLOB",
            Some("BLOB"),
            r#"{"read":"LEFT_OUT","declared":null,"conversion":null,"reason":"bytes: no Pure Database type holds them"}"#,
        ),
    ];
    for (data_type, logical, want) in cases {
        assert_eq!(
            ok("catalogType", &column(data_type, logical, None, None)),
            want,
            "{data_type}"
        );
    }
    assert_eq!(
        ok(
            "catalogType",
            &column("DECIMAL(18,3)", Some("DECIMAL"), Some(18), Some(3))
        ),
        r#"{"read":"AS_STORED","declared":"DECIMAL(18,3)","conversion":null,"reason":null}"#
    );
    let refusals = [
        (
            column("DECIMAL", Some("DECIMAL"), Some(18), None),
            "a DECIMAL column whose catalog gives no precision and scale ('DECIMAL') cannot be declared",
        ),
        (
            column("GEOMETRY", Some("GEOMETRY"), None, None),
            "a column of DuckDB type 'GEOMETRY' cannot be declared in a Pure Database (a spatial value: no Pure Database type holds it)",
        ),
        (
            column("UHUGEINT", Some("UHUGEINT"), None, None),
            "a column of DuckDB type 'UHUGEINT' cannot be declared in a Pure Database (not yet decided)",
        ),
        (
            column("WHAT", Some("WHAT"), None, None),
            "a column of DuckDB type 'WHAT' cannot be declared in a Pure Database (a type this dialect does not read)",
        ),
        (
            column("mood", None, None, None),
            "a column of DuckDB type 'mood' cannot be declared in a Pure Database (its catalog names no canonical type)",
        ),
    ];
    for (args, want) in refusals {
        let r = refused("catalogType", &args);
        assert_eq!((r.class, r.message.as_str()), (Refusal::DIALECT_CAPABILITY, want));
    }
    // every canonical type is declared, refused or the decimal: none is both
    for (name, _) in crate::duckdb::catalog_types() {
        assert!(
            !crate::duckdb::CATALOG_REFUSED.iter().any(|(r, _)| *r == name),
            "{name}"
        );
    }
    let r = refused(
        "catalogType",
        r#"{"column":{"name":"c","dataType":"X","precision":3000000000,"notNull":false}}"#,
    );
    assert_eq!(r.message, "field 'precision' is not an int: 3000000000");
}

#[test]
fn the_catalog_question_names_its_table_by_literals() {
    let want = "SELECT c.column_name, c.data_type, t.logical_type, c.numeric_precision, c.numeric_scale, \
                NOT c.is_nullable AS not_null\n\
                FROM duckdb_columns() c\n\
                LEFT JOIN (SELECT DISTINCT type_oid, logical_type FROM duckdb_types()\n           \
                WHERE internal AND type_oid IS NOT NULL) t ON t.type_oid = c.data_type_id\n\
                WHERE c.database_name = current_database() AND c.schema_name = 'main' AND c.table_name = 'it''s {table}'\n\
                ORDER BY c.column_index";
    let d = DuckDb::new();
    assert_eq!(
        SqlDialect::catalog_columns_query(&d, "main", "it's {table}").unwrap(),
        want
    );
    assert_eq!(
        ok("catalogColumnsQuery", r#"{"schema":"main","table":"it's {table}"}"#),
        to_compact(&Node::Str(want.into()))
    );
    // a NUL is spliced as the renderer's string literal splices it
    assert!(
        SqlDialect::catalog_columns_query(&d, "a\0b", "t")
            .unwrap()
            .contains("c.schema_name = ('a' || chr(0) || 'b')")
    );
}

#[test]
fn bare_names_reach_and_copies_replace_their_converted_columns() {
    assert_eq!(ok("bareNameReaches", r#"{"catalogName":"Orders"}"#), "true");
    assert_eq!(ok("copySelectList", r#"{"conversions":[]}"#), r#""*""#);
    assert_eq!(
        ok(
            "copySelectList",
            r#"{"conversions":[{"column":"a\"b","sql":"to_json(\"a\")"},{"column":"n","sql":"CAST(\"n\" AS DECIMAL(20,0))"}]}"#
        ),
        r#""* REPLACE (to_json(\"a\") AS \"a\"\"b\", CAST(\"n\" AS DECIMAL(20,0)) AS \"n\")""#
    );
}

#[test]
fn host_operations_through_the_seam() {
    assert_eq!(
        ok("host.openDatabase", r#"{"name":"p1"}"#),
        r#"["ATTACH ':memory:' AS \"p1\""]"#
    );
    assert_eq!(ok("host.useDatabase", r#"{"name":"p1"}"#), r#"["USE \"p1\""]"#);
    assert_eq!(
        ok("host.closeDatabase", r#"{"name":"p1"}"#),
        r#"["DETACH DATABASE IF EXISTS \"p1\""]"#
    );
    assert_eq!(
        ok(
            "host.statements",
            r#"{"operation":{"op":"extensions","names":["httpfs"]}}"#
        ),
        r#"["INSTALL httpfs","LOAD httpfs"]"#
    );
    assert_eq!(
        ok(
            "host.statements",
            r#"{"operation":{"op":"secret","name":"s","scope":"x","fields":[]}}"#
        ),
        "[]"
    );
    // main's records at 4dfbb5b76, as RustDialectJson writes them: a secret's fields bound, a held variable, a copy's
    // catalog columns, a synthesized table
    assert_eq!(
        ok(
            "host.statements",
            r#"{"operation":{"op":"secret","name":"s","scope":"x","fields":["KEY_ID"]}}"#
        ),
        r#"["CREATE OR REPLACE TEMPORARY SECRET \"s\" (TYPE S3, KEY_ID ?, SCOPE ?)"]"#
    );
    assert_eq!(
        ok("host.statements", r#"{"operation":{"op":"setVariable","held":"u"}}"#),
        r#"["SET VARIABLE lite_url_75 = ?"]"#
    );
    assert_eq!(
        ok(
            "host.statements",
            r#"{"operation":{"op":"synthesize","target":{"name":"t"},"count":2,"columns":[{"_type":"alternate","column":"b","every":1}]}}"#
        ),
        r#"["INSERT INTO \"t\" (b) SELECT ((i % 2) = 0) FROM range(2) AS t(i)"]"#
    );
    assert_eq!(refused("host.statements", "{}").message, "missing field 'operation'");
    assert_eq!(
        refused("host.statements", r#"{"operation":"platform"}"#).message,
        "an operation is a JSON object"
    );
    assert_eq!(
        refused("host.openDatabase", r#"{"name":null}"#).message,
        "field 'name' is null, not a string"
    );
}

/// Main's seven host operations of e1ec68ff6f (stage R, step R3: T2), as `RustDialectJson` writes them: DuckDB's
/// statements are main's `DuckDbHostOperations` arms, each record's constructor checks the reader's, each operation
/// closed over its keys, and a database with no host operations refuses each by its record's name.
#[test]
fn the_seven_host_operations_of_mains_tip_through_the_seam() {
    let asked = |operation: &str| ok("host.statements", &format!(r#"{{"operation":{operation}}}"#));
    let refused_as = |operation: &str| refused("host.statements", &format!(r#"{{"operation":{operation}}}"#)).message;
    let (t, l) = (r#"{"database":null,"schema":null,"name":"t","declared":false}"#, r#"{"relation":{"name":"l"}}"#);
    assert_eq!(
        asked(&format!(r#"{{"op":"clear","target":{t},"whole":{{"partitions":[]}},"from":{l}}}"#)),
        r#"["DELETE FROM \"t\""]"#
    );
    assert_eq!(
        asked(&format!(r#"{{"op":"clear","target":{t},"whole":{{"partitions":["p","q"]}},"from":{l}}}"#)),
        r#"["DELETE FROM \"t\" WHERE EXISTS (SELECT 1 FROM \"l\" AS \"p\" WHERE \"t\".p IS NOT DISTINCT FROM \"p\".\"p\" AND \"t\".q IS NOT DISTINCT FROM \"p\".\"q\")"]"#
    );
    let upsert = |key: &str, delete: &str, whole: &str| {
        format!(
            r#"{{"op":"upsert","target":{t},"columns":[{{"target":"k","from":"k"}},{{"target":"v","from":"w"}}],"key":{key},"from":{l},"milestones":{{"digest":"d","batchIn":"i","batchOut":"o","openBatch":999999999}},"delete":{delete},"whole":{whole}}}"#
        )
    };
    let latest = r#"(SELECT *, row_number() OVER (PARTITION BY \"k\" ORDER BY rowid DESC) AS \"__latest\" FROM \"l\")"#;
    let insert = format!(
        r#"INSERT OR REPLACE INTO \"t\" (k, v, d, i, o) SELECT \"k\", \"w\", sha256(CAST(ROW(\"k\", \"w\") AS VARCHAR)), (SELECT coalesce(max(i), 0) + 1 FROM \"t\"), 999999999 FROM {latest} WHERE \"__latest\" = 1"#
    );
    assert_eq!(asked(&upsert(r#"["k"]"#, "null", "null")), format!(r#"["{insert}"]"#));
    let delete = r#"{"field":"f","values":["D","it's"]}"#;
    assert_eq!(
        asked(&upsert(r#"["k"]"#, delete, "null")),
        format!(
            r#"["{insert} AND NOT coalesce(CAST(\"f\" AS VARCHAR) IN ('D', 'it''s'), false)","DELETE FROM \"t\" WHERE EXISTS (SELECT 1 FROM {latest} AS \"l\" WHERE \"l\".\"__latest\" = 1 AND CAST(\"l\".\"f\" AS VARCHAR) IN ('D', 'it''s') AND \"t\".k = \"l\".\"k\")"]"#
        )
    );
    assert_eq!(
        asked(&upsert(r#"["k"]"#, "null", r#"{"partitions":[]}"#)),
        format!(
            r#"["{insert}","DELETE FROM \"t\" WHERE NOT EXISTS (SELECT 1 FROM {latest} AS \"l\" WHERE \"l\".\"__latest\" = 1 AND \"t\".k = \"l\".\"k\")"]"#
        )
    );
    assert_eq!(
        asked(&upsert(r#"["k"]"#, delete, r#"{"partitions":["p"]}"#)),
        format!(
            r#"["{insert} AND NOT coalesce(CAST(\"f\" AS VARCHAR) IN ('D', 'it''s'), false)","DELETE FROM \"t\" WHERE EXISTS (SELECT 1 FROM \"l\" AS \"p\" WHERE \"t\".p IS NOT DISTINCT FROM \"p\".\"p\") AND NOT EXISTS (SELECT 1 FROM {latest} AS \"l\" WHERE \"l\".\"__latest\" = 1 AND NOT coalesce(CAST(\"l\".\"f\" AS VARCHAR) IN ('D', 'it''s'), false) AND \"t\".k = \"l\".\"k\")"]"#
        )
    );
    assert_eq!(
        asked(&format!(r#"{{"op":"bound","target":{t},"rows":10}}"#)),
        r#"["DELETE FROM \"t\" WHERE rowid < (SELECT rowid FROM \"t\" ORDER BY rowid DESC LIMIT 1 OFFSET 9)"]"#
    );
    for (step, statement) in [
        ("open", r#"["ATTACH ':memory:' AS \"h\""]"#),
        ("use", r#"["USE \"h\""]"#),
        ("close", r#"["DETACH DATABASE IF EXISTS \"h\""]"#),
    ] {
        assert_eq!(asked(&format!(r#"{{"op":"ownDatabase","step":"{step}","name":"h"}}"#)), statement);
    }
    assert_eq!(
        asked(r#"{"op":"databaseSetup"}"#),
        r#"["SET disabled_optimizers = 'projection_pullup'"]"#
    );
    assert_eq!(
        asked(r#"{"op":"databaseSetupHeld"}"#),
        r#"["SELECT count(*) AS n FROM duckdb_settings() WHERE name = 'disabled_optimizers' AND list_contains(string_split(value, ','), 'projection_pullup')"]"#
    );
    assert_eq!(
        asked(r#"{"op":"attachedDatabases"}"#),
        r#"["SELECT database_name AS name, type, path, options['endpoint'] AS endpoint FROM duckdb_databases()"]"#
    );
    // the records' constructors, and each operation's own keys
    assert_eq!(refused_as(&upsert("[]", "null", "null")), "an upsert names its table's key");
    assert_eq!(
        refused_as(&upsert(r#"["k","z"]"#, "null", "null")),
        "an upsert puts in its key's column z"
    );
    assert_eq!(
        refused_as(&upsert(r#"["k"]"#, r#"{"field":"f","values":[]}"#, "null")),
        "a delete indicator names at least one value"
    );
    assert_eq!(
        refused_as(&format!(r#"{{"op":"bound","target":{t},"rows":0}}"#)),
        "a table keeps at least one row, not 0"
    );
    assert_eq!(
        refused_as(r#"{"op":"ownDatabase","step":"drop","name":"h"}"#),
        "a database's step is open, use or close, not drop"
    );
    assert_eq!(
        refused_as(r#"{"op":"databaseSetup","name":"h"}"#),
        "a host's databaseSetup operation has no key name (names and fields only, never a value)"
    );
    assert_eq!(
        refused_as(&format!(
            r#"{{"op":"clear","target":{t},"whole":{{"partitions":[]}},"from":{{"hostFile":{{"format":"csv"}}}}}}"#
        )),
        "an operation's from is a relation of the database (a table the batch is attached as)"
    );
    // a database with no host operations: each refused by its record's name (main's `HostOperations.Refused`)
    for (op, record) in [
        (format!(r#"{{"op":"bound","target":{t},"rows":1}}"#), "Bound"),
        (r#"{"op":"attachedDatabases"}"#.to_owned(), "AttachedDatabases"),
        (upsert(r#"["k"]"#, "null", "null"), "Upsert"),
    ] {
        let r = dispatch(
            r#"{"dialect":"Postgres","server":null}"#,
            "host.statements",
            &format!(r#"{{"operation":{op}}}"#),
        )
        .unwrap_err();
        assert_eq!(
            r.message,
            format!("a host's {record} on Postgres is not built (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md D5)")
        );
    }
}

/// `SELECT <e> AS "v"` over no table, as MirJson writes one.
fn of_one(e: &str) -> String {
    format!(
        r#"{{"query":{{"_type":"select","projections":[{{"expr":{e},"alias":"v","out":null}}],"distinct":false,"from":{{"_type":"dual"}},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[]}}}}"#
    )
}

fn tip_call(f: &str, args: &[&str]) -> String {
    format!(
        r#"{{"_type":"call","type":{{"_type":"unknown"}},"fn":"{f}","args":[{}]}}"#,
        args.join(",")
    )
}

/// Main's names of e1ec68ff6f (stage R, step R3: T11) are read, and each dialect answers main's own arm: the five
/// functions, the aggregate EMA and a raise of a new kind. What a pass of main's writes before a dialect's arm
/// (`JsonDateTime`, DuckDB's window fold of EMA, a counting raise's numbers) is a loud temporary by its name.
#[test]
fn the_names_of_mains_tip_are_read_and_each_dialect_answers_mains_arm() {
    let spec = |d: &str| format!(r#"{{"dialect":"{d}","server":null}}"#);
    let render = |d: &str, e: &str| dispatch(&spec(d), "query.render", &of_one(e));
    let x = r#"{"_type":"column","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"DOUBLE"},"nullable":true},"table":null,"name":"x","origin":"PHYSICAL"}"#;
    let one = r#"{"_type":"intLit","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":false},"value":1}"#;
    let all = [
        "DuckDb", "H2", "Postgres", "SQLite", "Trino", "Databricks", "ClickHouse", "BigQuery", "Snowflake", "MariaDb",
        "MySql",
    ];
    // ERF: the three that write it themselves; any other's is the lowering's formula, so main's arm is its bug's
    for (d, text) in [
        ("Postgres", "SELECT erf(x) AS "),
        ("ClickHouse", r#"SELECT erf(toFloat64(\"x\")) AS "#),
        (
            "Trino",
            r#"SELECT (2 * normal_cdf(0, 0.7071067811865475, CAST(\"x\" AS DOUBLE)) - 1) AS "#,
        ),
    ] {
        let written = render(d, &tip_call("ERF", &[x])).unwrap();
        assert!(written.starts_with(&format!("\"{text}")), "{d}: {written}");
    }
    for d in ["DuckDb", "H2", "SQLite", "Databricks", "BigQuery", "Snowflake", "MariaDb", "MySql", "MongoDb"] {
        let r = render(d, &tip_call("ERF", &[x])).unwrap_err();
        assert_eq!(
            (r.class, r.message.as_str()),
            (Refusal::ILLEGAL_STATE, "renderer bug: ERF is expanded before any dialect reads it"),
            "{d}"
        );
    }
    // CLOCK: beside NOW everywhere but Postgres, whose NOW is when the transaction began
    for d in all {
        let (now, clock) = (render(d, &tip_call("NOW", &[])).unwrap(), render(d, &tip_call("CLOCK", &[])).unwrap());
        if d == "Postgres" {
            assert!(clock.starts_with("\"SELECT (clock_timestamp() AT TIME ZONE 'UTC') AS "), "{clock}");
            assert!(now.starts_with("\"SELECT (now() AT TIME ZONE 'UTC') AS "), "{now}");
        } else {
            assert_eq!(clock, now, "{d}");
        }
    }
    // ASKED_BEFORE: a landing's, which DuckDB alone writes (the connection's variable of that number); main's
    // refusal elsewhere
    assert!(
        render("DuckDb", &tip_call("ASKED_BEFORE", &[one]))
            .unwrap()
            .starts_with("\"SELECT CAST(getvariable('lite_asked_1') AS BIGINT) AS "),
    );
    assert_eq!(
        render("DuckDb", &tip_call("ASKED_BEFORE", &[x])).unwrap_err().class,
        Refusal::CLASS_CAST
    );
    for d in &all[1..] {
        let r = render(d, &tip_call("ASKED_BEFORE", &[one])).unwrap_err();
        assert_eq!(
            (r.class, r.message.as_str()),
            (
                Refusal::DIALECT_CAPABILITY,
                "a question that reads what the statement before it asked is written for DuckDB's Iceberg tables alone so far"
            ),
            "{d}"
        );
    }
    // LIST_HOLDS_OTHER: a function's list, in a statement that is no function's
    for d in all {
        let r = render(d, &tip_call("LIST_HOLDS_OTHER", &[x])).unwrap_err();
        assert_eq!(r.class, Refusal::DIALECT_CAPABILITY, "{d}");
        assert!(
            r.message
                .starts_with("whether a given list holds another value, in a statement that is no function's, reached "),
            "{d}: {}",
            r.message
        );
    }
    // JSON_DATE_TIME: the base renderer's pass is not replayed yet -- loud, by its name
    for d in all {
        let r = render(d, &tip_call("JSON_DATE_TIME", &[x])).unwrap_err();
        assert_eq!(
            r.message, "SqlFn.JSON_DATE_TIME (the base renderer's pass dialect.JsonDateTime) is not replayed yet (stage R, R3)",
            "{d}"
        );
    }
    // EMA: no spelling but DuckDB's, whose window fold is not replayed yet
    let ema = format!(
        r#"{{"_type":"reducer","type":{{"_type":"unknown"}},"fn":"EMA","args":[{x},{one}],"distinct":false,"orderBy":[]}}"#
    );
    for d in &all[1..] {
        let r = render(d, &ema).unwrap_err();
        assert_eq!(r.class, Refusal::DIALECT_CAPABILITY, "{d}: {}", r.message);
        assert!(r.message.starts_with("aggregate EMA reached "), "{d}: {}", r.message);
        assert!(r.message.ends_with(": no spelling yet"), "{d}: {}", r.message);
    }
    assert_eq!(
        render("DuckDb", &ema).unwrap_err().message,
        "AggFn.EMA on DuckDb (DuckDb.windowCall's fold of an ordered window) is not replayed yet (stage R, R3)"
    );
    // a raise of a new kind is a site of its statement, by its name; one that counts is not written yet
    let raise = |kind: &str, operands: &[&str]| {
        tip_call(
            "ERROR",
            &[&format!(
                r#"{{"_type":"raiseText","type":{{"_type":"unknown"}},"kind":"{kind}","operands":[{}]}}"#,
                operands.join(",")
            )],
        )
    };
    let statement = dispatch(
        &spec("DuckDb"),
        "query.renderStatement",
        &of_one(&raise("PARAMETER_OF_TOO_FEW", &[one])),
    )
    .unwrap();
    assert!(statement.contains(r#""kind":"PARAMETER_OF_TOO_FEW""#), "{statement}");
    assert!(statement.contains("LG#1"), "{statement}");
    for (kind, operands) in [
        ("FILES_ROWS_DIFFER", vec![one]),
        ("SNAPSHOT_TOO_SMALL", vec![one, one]),
        ("FILE_ROW_WIDTH_DIFFERS", vec![one, one]),
    ] {
        let r = dispatch(&spec("DuckDb"), "query.renderStatement", &of_one(&raise(kind, &operands))).unwrap_err();
        assert_eq!(
            r.message,
            format!("RaiseKind.{kind}'s counts (sent(site)) is not replayed yet (stage R, R3)")
        );
    }
    // a row's kind written with no more operands than its row's facts sends no count: a site like any other
    assert!(
        dispatch(
            &spec("DuckDb"),
            "query.renderStatement",
            &of_one(&raise("FILE_ROW_WIDTH_DIFFERS", &[one]))
        )
        .is_ok()
    );
}

#[test]
fn the_seam_refuses_what_it_cannot_read() {
    let r = dispatch(r#"{"dialect":"Oracle"}"#, "facts", "{}").unwrap_err();
    assert_eq!(
        (r.class, r.message.as_str()),
        (
            Refusal::ILLEGAL_ARGUMENT,
            "unknown dialect 'Oracle': Rust answers DuckDb, H2, Postgres, SQLite, Trino, Databricks, ClickHouse, \
             BigQuery, Snowflake, MariaDb, MySql, MongoDb"
        )
    );
    assert_eq!(
        dispatch("[]", "facts", "{}").unwrap_err().message,
        "a dialect's spec is a JSON object"
    );
    assert_eq!(
        dispatch("{}", "facts", "{}").unwrap_err().message,
        "missing field 'dialect'"
    );
    assert_eq!(
        dispatch(r#"{"dialect":"DuckDb","settings":7}"#, "facts", "{}")
            .unwrap_err()
            .message,
        "a dialect's settings are a list of [name, value], each a string"
    );
    // the JSON reader's own words (Json.parse's IllegalArgumentException)
    let r = dispatch("{", "facts", "{}").unwrap_err();
    assert_eq!(r.class, Refusal::ILLEGAL_ARGUMENT);
    assert!(r.message.contains("at line 1 col 2"), "{}", r.message);
    assert_eq!(refused("render", "{}").message, "unknown dialect op 'render'");
    // the op is refused before its args are read
    assert_eq!(refused("nope", "not json").message, "unknown dialect op 'nope'");
    assert_eq!(refused("facts", "[]").message, "the args of 'facts' are a JSON object");
    assert!(
        refused("facts", "{").message.contains("at line 1 col 2"),
        "{}",
        refused("facts", "{").message
    );
    assert_eq!(refused("query.render", "{}").message, "missing field 'query'");
    assert_eq!(
        refused("query.render", r#"{"query":{"_type":"selekt"}}"#).message,
        "unknown query tag 'selekt'"
    );
    for op in OPS {
        let r = dispatch(DUCKDB, op, "[]").unwrap_err();
        assert_eq!(r.kind(), "ILLEGAL_ARGUMENT", "{op}");
    }
}

#[test]
fn a_mir_nests_as_deep_as_mirjson_reads_it() {
    // `nots` calls of NOT over a typed literal: the args object is level 1, the select 2, its projection list 3, the
    // projection 4, the outer call 5, each call two more (itself and its args), and the literal's type's SQL type two
    // past the literal -- 7 + 2 * nots levels in all, the MIR one fewer
    let typed = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"BOOLEAN"},"nullable":true}"#;
    let nested = |nots: usize| {
        let mut e = format!(r#"{{"_type":"boolLit","type":{typed},"value":true}}"#);
        for _ in 0..nots {
            e = format!(r#"{{"_type":"call","type":{typed},"fn":"NOT","args":[{e}]}}"#);
        }
        let select = format!(
            r#"{{"_type":"select","projections":[{{"expr":{e},"alias":"x","out":null}}],"distinct":false,"from":{{"_type":"dual"}},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[]}}"#
        );
        wrap("query", &select)
    };
    let run = |args: String| {
        std::thread::Builder::new()
            .stack_size(256 << 20)
            .spawn(move || dispatch(DUCKDB, "query.render", &args))
            .unwrap()
            .join()
            .unwrap()
    };
    // the MIR exactly MAX_DEPTH deep: read and rendered -- on a thread of its own (the caller's holds no such depth)
    let nots = (MAX_DEPTH + 1 - 7) / 2;
    assert_eq!(7 + 2 * nots, MAX_DEPTH + 1);
    let deep = run(nested(nots)).unwrap_or_else(|r| panic!("{r}"));
    assert_eq!(deep.matches("NOT").count(), nots, "{}", &deep[..200]);
    // two levels more: refused by the count, as main's own stack ends such a tree (its class; the limit named)
    let too_deep = run(nested(nots + 1)).unwrap_err();
    assert_eq!(too_deep.class, Refusal::STACK_OVERFLOW);
    assert_eq!(
        too_deep.message,
        format!("a MIR nests more than {MAX_DEPTH} levels of JSON outside its types")
    );
    // the same answers on a thread nobody declared, of a small stack: the count decides, never the caller's stack
    let small = |args: String| {
        std::thread::Builder::new()
            .stack_size(512 << 10)
            .spawn(move || dispatch(DUCKDB, "query.render", &args))
            .unwrap()
            .join()
            .unwrap()
    };
    assert_eq!(small(nested(nots)).unwrap_or_else(|r| panic!("{r}")), deep);
    assert_eq!(small(nested(nots + 1)).unwrap_err().class, Refusal::STACK_OVERFLOW);
    // and on a thread declared as lite-ffi's worker declares itself: what the calling thread answers itself (the
    // limit until stage S step S3) and one level past it are one answer's two ways
    let declared = |nots: usize| {
        let args = nested(nots);
        std::thread::Builder::new()
            .stack_size(crate::stack::FAST_BYTES)
            .spawn(move || {
                crate::stack::declare(crate::stack::FAST_BYTES);
                dispatch(DUCKDB, "query.render", &args)
            })
            .unwrap()
            .join()
            .unwrap()
            .unwrap_or_else(|r| panic!("{r}"))
    };
    let here = (crate::stack::FAST_LEVELS + 1 - 7) / 2;
    assert_eq!(declared(here).matches("NOT").count(), here);
    assert_eq!(declared(here + 1).matches("NOT").count(), here + 1);
}

/// A TYPE'S OWN NESTING IS COUNTED APART: main's Java answers array and struct types nested far past any expression
/// (131,079 and 393,223 levels of JSON measured, no limit found on struct types), so a type nests to
/// `MAX_JSON_DEPTH` in all, and a MIR is refused past that as past the other limit.
#[test]
fn a_types_nesting_is_read_to_the_limit_in_all() {
    use lite_sql::MAX_JSON_DEPTH;
    let typed_in = |arrays: usize| {
        let t = format!(
            r#"{}{{"_type":"scalar","name":"BOOLEAN"}}{}"#,
            r#"{"_type":"array","element":"#.repeat(arrays),
            "}".repeat(arrays)
        );
        let e = format!(
            r#"{{"_type":"column","type":{{"_type":"typed","sqlType":{t},"nullable":true}},"table":null,"name":"xs","origin":"DERIVED"}}"#
        );
        let select = format!(
            r#"{{"_type":"select","projections":[{{"expr":{e},"alias":"x","out":null}}],"distinct":false,"from":{{"_type":"dual"}},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[]}}"#
        );
        wrap("query", &select)
    };
    let run = |args: String| {
        std::thread::Builder::new()
            .stack_size(512 << 10)
            .spawn(move || dispatch(DUCKDB, "query.render", &args))
            .unwrap()
            .join()
            .unwrap()
    };
    // the args object is level 1, the select 2, its projection list 3, the projection 4, the column 5, its type
    // fact 6, each array one more and the scalar one past them: 7 + arrays levels in all, 6 of them outside the type
    let most = MAX_JSON_DEPTH + 1 - 7;
    let sql = run(typed_in(most)).unwrap_or_else(|r| panic!("{r}"));
    assert_eq!(sql, r#""SELECT xs AS x""#);
    let past = run(typed_in(most + 1)).unwrap_err();
    assert_eq!(past.class, Refusal::STACK_OVERFLOW);
    assert_eq!(
        past.message,
        format!("a MIR nests more than {MAX_JSON_DEPTH} levels of JSON in all")
    );
}

#[test]
fn a_statement_writes_every_records_components_and_reads_back() {
    // main's bindings at 4dfbb5b76: a date bound as its text (P4), a list's fraction (S181), a live source's location
    // and a payload's JSON (the data delivery); the type hole gone
    let s = RenderedStatement::new(
        "SELECT ?, ?, ?, ? FROM t WHERE k IN (?)".into(),
        vec![
            Bind {
                parameter: "a".into(),
                binding: Binding::One {
                    null_type: "TIMESTAMP".into(),
                    as_text: Some(AsText::new(Some(6)).unwrap()),
                    declared: None,
                },
            },
            Bind {
                parameter: "b".into(),
                binding: Binding::Array {
                    element_sql_type: "TIMESTAMP".into(),
                    fraction: Some(6),
                },
            },
            Bind {
                parameter: String::new(),
                binding: Binding::Source {
                    location: "file:/data/x.json".into(),
                },
            },
            Bind {
                parameter: String::new(),
                binding: Binding::Payload { json: "[1,2]".into() },
            },
            Bind {
                parameter: "k".into(),
                binding: Binding::key(1).unwrap(),
            },
        ],
        vec![Region::new(34, 35, " OR ".into(), ", ".into(), None, 4, 1, vec![34]).unwrap()],
    )
    .unwrap();
    let text = to_compact(&statement_json(&s));
    assert_eq!(
        text,
        r#"{"sql":"SELECT ?, ?, ?, ? FROM t WHERE k IN (?)","binds":[{"parameter":"a","binding":{"_type":"one","nullType":"TIMESTAMP","asText":{"fraction":6}}},{"parameter":"b","binding":{"_type":"array","elementSqlType":"TIMESTAMP","fraction":6}},{"parameter":"","binding":{"_type":"source","location":"file:/data/x.json"}},{"parameter":"","binding":{"_type":"payload","json":"[1,2]"}},{"parameter":"k","binding":{"_type":"key","cell":1}}],"regions":[{"start":34,"end":35,"lead":" OR ","separator":", ","empty":null,"firstBind":4,"bindCount":1,"counters":[34]}],"sites":[]}"#
    );
    let back = read_statement(parse(&text).unwrap().as_obj().unwrap()).unwrap();
    assert_eq!(back, s);
    // the constructors' checks hold on the way back
    let bad = text.replace(r#""cell":1"#, r#""cell":-1"#);
    assert_eq!(
        read_statement(parse(&bad).unwrap().as_obj().unwrap())
            .unwrap_err()
            .message,
        "a key's cell -1"
    );
    let bad = text.replace(r#"{"fraction":6}"#, r#"{"fraction":10}"#);
    assert_eq!(
        read_statement(parse(&bad).unwrap().as_obj().unwrap())
            .unwrap_err()
            .message,
        "a second's fraction of 10 digits"
    );
    // strict: the type hole's component, which the seam wrote until main's P4, is no binding's
    let bad = text.replace(r#""asText":{"fraction":6}"#, r#""asText":null,"hole":null"#);
    assert_eq!(
        read_statement(parse(&bad).unwrap().as_obj().unwrap())
            .unwrap_err()
            .message,
        "a 'one' binding has no field 'hole'"
    );
}

/// Main's components of `e1ec68ff6f` on the output seam (stage R, T5): a site's `among` and `codes` and a binding's
/// `declared`, each written only where it holds something and read back.
#[test]
fn the_components_of_mains_tip_cross_the_seam_where_they_hold_something() {
    use std::collections::BTreeMap;
    let operands = vec![crate::build::string_lit("a.csv"), crate::build::int_lit(2)];
    let among = BTreeMap::from([(0, vec!["a.csv".to_owned(), "b.csv".to_owned()])]);
    let site = RaiseSite::with(1, RaiseKind::SizeNotMultiplicity, operands.clone(), among, vec!["42000".to_owned()])
        .unwrap();
    assert!(
        site.to_string().ends_with(", among={0=[a.csv, b.csv]}, codes=[42000]]"),
        "{site}"
    );
    let s = RenderedStatement::plain("SELECT 1".into()).raising(vec![site]).unwrap();
    let text = to_compact(&statement_json(&s));
    assert!(
        text.ends_with(r#""value":2}],"among":[{"operand":0,"texts":["a.csv","b.csv"]}],"codes":["42000"]}]}"#),
        "{text}"
    );
    assert_eq!(read_statement(parse(&text).unwrap().as_obj().unwrap()).unwrap(), s);
    // a site of before them: no key of either
    let plain = RaiseSite::new(1, RaiseKind::SizeNotMultiplicity, operands).unwrap();
    assert!(plain.to_string().ends_with(", among={}, codes=[]]"), "{plain}");
    let plain = to_compact(&sites_json(&[plain]));
    assert!(!plain.contains("among") && !plain.contains("codes"), "{plain}");
    // a binding's declared kind
    let declared = Binding::One {
        null_type: "DECIMAL".to_owned(),
        as_text: None,
        declared: Some(lite_sql::DeclaredKind::Number),
    };
    assert_eq!(declared.to_string(), "One[nullType=DECIMAL, asText=null, declared=NUMBER]");
    assert_eq!(
        to_compact(&binding_json(&declared)),
        r#"{"_type":"one","nullType":"DECIMAL","asText":null,"declared":"NUMBER"}"#
    );
    let none = Binding::One {
        null_type: "BIGINT".to_owned(),
        as_text: None,
        declared: None,
    };
    assert_eq!(none.to_string(), "One[nullType=BIGINT, asText=null, declared=null]");
    assert_eq!(
        to_compact(&binding_json(&none)),
        r#"{"_type":"one","nullType":"BIGINT","asText":null}"#
    );
    let bound = RenderedStatement::new(
        "SELECT ?".into(),
        vec![Bind {
            parameter: "n".into(),
            binding: declared,
        }],
        vec![],
    )
    .unwrap();
    let text = to_compact(&statement_json(&bound));
    assert_eq!(read_statement(parse(&text).unwrap().as_obj().unwrap()).unwrap(), bound);
}

#[test]
fn a_statements_raise_sites_cross_the_seam_and_read_back() {
    // main's raises as sites (merged 2026-11-30): each site its number, its kind's name and its operands as MIR
    let site = RaiseSite::new(
        1,
        RaiseKind::SizeNotMultiplicity,
        vec![crate::build::string_lit("[1]"), crate::build::int_lit(2)],
    )
    .unwrap();
    let s = RenderedStatement::plain("SELECT 1".into()).raising(vec![site]).unwrap();
    let text = to_compact(&statement_json(&s));
    assert!(
        text.ends_with(r#""regions":[],"sites":[{"n":1,"kind":"SIZE_NOT_MULTIPLICITY","operands":[{"_type":"stringLit","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"VARCHAR"},"nullable":false},"value":"[1]"},{"_type":"intLit","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":false},"value":2}]}]}"#),
        "{text}"
    );
    let back = read_statement(parse(&text).unwrap().as_obj().unwrap()).unwrap();
    assert_eq!(back, s);
    // strict, and through the records' checks: a site's number is its place, from 1; a kind is RaiseKind's
    let bad = text.replace(r#""n":1"#, r#""n":2"#);
    assert_eq!(
        read_statement(parse(&bad).unwrap().as_obj().unwrap())
            .unwrap_err()
            .message,
        "a statement's raise sites are numbered 1..k in order: site 2 at 1"
    );
    let bad = text.replace(r#""kind":"SIZE_NOT_MULTIPLICITY""#, r#""kind":"USER_FAIL""#);
    assert_eq!(
        read_statement(parse(&bad).unwrap().as_obj().unwrap())
            .unwrap_err()
            .message,
        "a user's fail raises its own message, never a site's token"
    );
    let bad = text.replace(r#""n":1,"#, r#""n":1,"where":null,"#);
    assert_eq!(
        read_statement(parse(&bad).unwrap().as_obj().unwrap())
            .unwrap_err()
            .message,
        "a raise site has no component 'where'"
    );
}

#[test]
fn refusals_fold_to_the_seams_kinds() {
    let kinds = [
        (Refusal::DIALECT_CAPABILITY, "DIALECT_CAPABILITY"),
        (Refusal::ILLEGAL_STATE, "ILLEGAL_STATE"),
        (Refusal::ILLEGAL_ARGUMENT, "ILLEGAL_ARGUMENT"),
        (Refusal::UNSUPPORTED_OPERATION, "UNSUPPORTED_OPERATION"),
        (Refusal::NOT_IMPLEMENTED, "NOT_IMPLEMENTED"),
        (Refusal::NULL_POINTER, "NULL_POINTER"),
        (Refusal::CLASS_CAST, "CLASS_CAST"),
        (Refusal::INDEX_OUT_OF_BOUNDS, "INDEX_OUT_OF_BOUNDS"),
        (Refusal::NUMBER_FORMAT, "NUMBER_FORMAT"),
        (Refusal::STACK_OVERFLOW, "STACK_OVERFLOW"),
        (Refusal::STRING_INDEX_OUT_OF_BOUNDS, "STRING_INDEX_OUT_OF_BOUNDS"),
        (Refusal::ARITHMETIC, "ARITHMETIC"),
        (Refusal::NO_SUCH_ELEMENT, "NO_SUCH_ELEMENT"),
        (Refusal::OUT_OF_MEMORY, "OUT_OF_MEMORY"),
    ];
    assert_eq!(kinds, Refusal::KINDS);
    for (class, kind) in kinds {
        let r = Refusal {
            class,
            message: "m".into(),
        };
        assert_eq!((r.kind(), r.seam_message().as_str()), (kind, "m"));
    }
    // a class the seam names no kind for -- none the dialects' code throws: `grep -rhoE '"(java|com)\.[A-Za-z.]+
    // (Exception|Error|Capability)"' src` names the thirteen of KINDS -- is INTERNAL, the class kept in the message; a
    // subclass is not its parent's kind
    for class in ["java.lang.ArrayIndexOutOfBoundsException", "java.lang.InternalError"] {
        let r = Refusal {
            class,
            message: "m".into(),
        };
        assert_eq!((r.kind(), r.seam_message()), ("INTERNAL", format!("{class}: m")));
    }
    assert_eq!(
        to_compact(&refused_json(&Refusal {
            class: Refusal::NUMBER_FORMAT,
            message: "x".into()
        })),
        r#"{"refused":{"kind":"NUMBER_FORMAT","message":"x"}}"#
    );
}

/// Java's `DuckDb.LEXICON` reserved words, as its source listed them (held to DuckDB's `duckdb_keywords()` by
/// `DuckDbKeywordsTest`).
const JAVA_RESERVED_WORDS: &[&str] = &[
    "all",
    "analyse",
    "analyze",
    "and",
    "anti",
    "any",
    "array",
    "as",
    "asc",
    "asof",
    "asymmetric",
    "at",
    "authorization",
    "between",
    "binary",
    "both",
    "by",
    "case",
    "cast",
    "check",
    "collate",
    "collation",
    "column",
    "columns",
    "concurrently",
    "constraint",
    "create",
    "cross",
    "default",
    "deferrable",
    "delete",
    "desc",
    "describe",
    "distinct",
    "do",
    "drop",
    "else",
    "end",
    "except",
    "exists",
    "false",
    "fetch",
    "for",
    "foreign",
    "freeze",
    "from",
    "full",
    "generated",
    "glob",
    "group",
    "having",
    "ilike",
    "in",
    "initially",
    "inner",
    "insert",
    "intersect",
    "into",
    "is",
    "isnull",
    "join",
    "lambda",
    "lateral",
    "leading",
    "left",
    "like",
    "limit",
    "map",
    "natural",
    "not",
    "notnull",
    "null",
    "offset",
    "on",
    "only",
    "or",
    "order",
    "outer",
    "overlaps",
    "pivot",
    "pivot_longer",
    "pivot_wider",
    "placing",
    "positional",
    "primary",
    "qualify",
    "references",
    "returning",
    "right",
    "select",
    "semi",
    "show",
    "similar",
    "some",
    "struct",
    "summarize",
    "symmetric",
    "table",
    "tablesample",
    "then",
    "to",
    "trailing",
    "true",
    "try_cast",
    "union",
    "unique",
    "unpack",
    "unpivot",
    "update",
    "using",
    "values",
    "variadic",
    "verbose",
    "when",
    "where",
    "window",
    "with",
];

#[test]
fn duckdbs_tables_are_javas() {
    let answer = parse(&ok("duckdb.tables", "{}")).unwrap();
    let tables = answer.as_obj().unwrap();
    let lexicon = tables.obj("lexicon").unwrap();
    assert_eq!(lexicon.str("quoteChar").unwrap(), "\"");
    let words: Vec<&str> = lexicon
        .arr("reservedWords")
        .unwrap()
        .iter()
        .map(|w| w.as_str().unwrap())
        .collect();
    let mut java = JAVA_RESERVED_WORDS.to_vec();
    java.sort_unstable();
    assert_eq!(words, java, "Java's LEXICON, sorted");
    // CATALOG_TYPES: every canonical type, in Java's order (each decision is catalog_types_are_duckdbs_decisions')
    let types = tables.obj("catalogTypes").unwrap();
    let names: Vec<&str> = types.iter().map(|(name, _)| name).collect();
    assert_eq!(
        names,
        [
            "VARCHAR",
            "BOOLEAN",
            "TINYINT",
            "SMALLINT",
            "INTEGER",
            "BIGINT",
            "UTINYINT",
            "USMALLINT",
            "UINTEGER",
            "UBIGINT",
            "HUGEINT",
            "FLOAT",
            "DOUBLE",
            "DATE",
            "TIMESTAMP",
            "TIMESTAMP_S",
            "TIMESTAMP_MS",
            "TIMESTAMP_NS",
            "TIMESTAMP WITH TIME ZONE",
            "TIME",
            "TIME WITH TIME ZONE",
            "UUID",
            "INTERVAL",
            "BIT",
            "BIGNUM",
            "ENUM",
            "STRUCT",
            "LIST",
            "MAP",
            "UNION",
            "ARRAY",
            "BLOB",
        ]
    );
    assert_eq!(
        to_compact(types.get("TIMESTAMP WITH TIME ZONE").unwrap()),
        r#"{"read":"COPY_CONVERTED","declared":"TIMESTAMP","conversion":"CAST(timezone('UTC', %s) AS TIMESTAMP)","reason":null}"#
    );
    assert_eq!(
        to_compact(types.get("BLOB").unwrap()),
        r#"{"read":"LEFT_OUT","declared":null,"conversion":null,"reason":"bytes: no Pure Database type holds them"}"#
    );
    // CATALOG_REFUSED, in Java's order
    assert_eq!(
        to_compact(tables.get("catalogRefused").unwrap()),
        r#"{"GEOMETRY":"a spatial value: no Pure Database type holds it","UHUGEINT":"not yet decided","#.to_owned()
            + r#""TIME_NS":"not yet decided","VARIANT":"not yet decided","NULL":"a column of no type","#
            + r#""TYPE":"a type, not a value"}"#
    );
}

#[test]
fn duckdb_reads_its_other_and_distinct_columns_stored() {
    let reads = |t: &str| ok("duckdb.readsStored", &wrap("type", t));
    assert_eq!(reads(r#"{"_type":"plain","kind":"OTHER"}"#), "true");
    assert_eq!(reads(r#"{"_type":"plain","kind":"DISTINCT"}"#), "true");
    assert_eq!(reads(r#"{"_type":"plain","kind":"INTEGER"}"#), "false");
    assert_eq!(reads(r#"{"_type":"plain","kind":"JSON"}"#), "false");
    assert_eq!(refused("duckdb.readsStored", "{}").message, "missing field 'type'");
}

/// A CSV file's load into `T (a, b)`, as main's MirJson writes it (its types and format, main's at `4dfbb5b76`).
const LOAD_CSV: &str = r#"{"_type":"loadCsv","schema":null,"table":"T","quoting":{"schema":false,"table":false},"columns":["a","b"],"quotedColumns":[],"types":[{"_type":"plain","kind":"INTEGER"},{"_type":"plain","kind":"VARCHAR"}],"delimiter":",","quote":"\"","sizeLimitMegabytes":100}"#;

#[test]
fn a_csv_load_is_read_by_duckdbs_read_csv_and_h2s_csvread() {
    // main's answers at 4dfbb5b76 (asked of mainA, helpers/dialect1/reask/AskCsv.java): each database's reader, its
    // statements and those that undo it; another database's refusal by name
    assert_eq!(
        ok("csvLoad", &format!(r#"{{"load":{LOAD_CSV}}}"#)),
        r#"{"statements":["INSERT INTO T (a, b) SELECT * FROM read_csv(?, header = true, delim = ',', quote = '\"', escape = '\"', auto_detect = false, strict_mode = true, nullstr = '', max_line_size = 104857600, buffer_size = 104857600, columns = {'c0': 'VARCHAR', 'c1': 'VARCHAR'})"],"after":[],"sites":[]}"#
    );
    assert_eq!(
        dispatch(r#"{"dialect":"H2"}"#, "csvLoad", &format!(r#"{{"load":{LOAD_CSV}}}"#)).unwrap(),
        r#"{"statements":["SET @legend_csv = ?","INSERT INTO T (a, b) SELECT NULLIF(C0, ''), NULLIF(C1, '') FROM (SELECT * FROM CSVREAD(@legend_csv, 'C0,C1,C2', 'charset=UTF-8 fieldSeparator=, fieldDelimiter=\" escape=\" preserveWhitespace=true') OFFSET 1 ROW) AS x WHERE CASE WHEN \"C2\" IS NOT NULL THEN SIGNAL('45000', CHAR(31) || ('\u001cLG#1') || CHAR(31)) ELSE TRUE END"],"after":["SET @legend_csv = NULL"],"sites":[{"n":1,"kind":"CSV_TOO_WIDE","operands":[{"_type":"intLit","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":false},"value":2}]}]}"#
    );
    let sqlite = dispatch(
        r#"{"dialect":"SQLite"}"#,
        "csvLoad",
        &format!(r#"{{"load":{LOAD_CSV}}}"#),
    )
    .unwrap_err();
    assert_eq!(
        (sqlite.class, sqlite.message.as_str()),
        (
            Refusal::DIALECT_CAPABILITY,
            "a CSV file's load into T reached SQLite, whose database reads no file of the runner's: refused by name, \
             not split by the platform"
        )
    );
    // its statement form is the runner's to bind: refused
    assert_eq!(
        refused("dml.renderStatement", &format!(r#"{{"dml":{LOAD_CSV}}}"#)).message,
        "a CSV file's load is spelled by csvLoad, its placeholders bound by the runner: T"
    );
    assert_eq!(
        refused("csvLoad", &format!(r#"{{"load":{INSERT_VALUES}}}"#)).message,
        "csvLoad's load is a loadCsv statement"
    );
}

/// A payload's request, as `RustDialect.deliver` sends it (main's `DataPayload`, the JSON pass of 2026-11-11).
const PAYLOAD: &str = r#"{"payload":{"source":{"_type":"sourceUrl","url":"data:application/json,[]","alias":"u0","outputs":[{"name":"data","type":{"_type":"scalar","name":"JSON"},"nullable":true,"origin":"PHYSICAL"}],"form":"ELEMENTS"},"elements":["1","2"],"boundBefore":0,"runValues":false}}"#;

#[test]
fn deliver_answers_the_source_a_statement_reads_its_payload_from() {
    // DuckDB's: one bound parameter, the source's payload the elements' array (main's answer, mainA)
    assert_eq!(
        ok("deliver", PAYLOAD),
        r#"{"_type":"sourceUrl","url":"data:application/json,[1,2]","alias":"u0","outputs":[{"name":"data","type":{"_type":"scalar","name":"JSON"},"nullable":true,"origin":"PHYSICAL"}],"form":"ELEMENTS"}"#
    );
    // H2's: the statement's own rows, each element a JSON cast
    let h2 = dispatch(r#"{"dialect":"H2"}"#, "deliver", PAYLOAD).unwrap();
    assert!(
        h2.starts_with(r#"{"_type":"values","rows":[[{"_type":"cast","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"JSON"},"nullable":false},"value":{"_type":"stringLit""#),
        "{h2}"
    );
    // the record's own check, and a source that is no sourceUrl
    let negative = PAYLOAD.replace(r#""boundBefore":0"#, r#""boundBefore":-1"#);
    assert_eq!(
        refused("deliver", &negative).message,
        "a payload's characters bound before it: -1"
    );
    let dual = r#"{"payload":{"source":{"_type":"dual"},"elements":[],"boundBefore":0,"runValues":false}}"#;
    assert_eq!(
        refused("deliver", dual).message,
        "deliver's payload source is a sourceUrl, not dual"
    );
}

/// H2's settings travel as the spec's data (main's `new H2(List<Setting>)`, L6, merged at 2a35b99442; the owner's
/// ruling 54): the facts' databaseSettings are main's `H2.settings(required)` of the list as given; none, the product's;
/// an empty list refused as main's DatabaseSettings refuses it; any other dialect's settings, or a malformed list,
/// refused by name.
#[test]
fn h2s_settings_are_the_specs_data() {
    let facts = |spec: &str| lite_json::parse(&dispatch(spec, "facts", "{}").unwrap()).unwrap();
    let settings = |spec: &str| lite_json::to_compact(facts(spec).as_obj().unwrap().get("databaseSettings").unwrap());
    let engine = r#"{"dialect":"H2","settings":[["MODE","LEGACY"],["DEFAULT_NULL_ORDERING","HIGH"]]}"#;
    assert_eq!(
        settings(engine),
        r#"{"required":[{"name":"MODE","value":"LEGACY"},{"name":"DEFAULT_NULL_ORDERING","value":"HIGH"}],"readBack":"SELECT R.SETTING || '=' || COALESCE(S.SETTING_VALUE, '(not reported)') FROM (VALUES ('MODE', 'LEGACY'), ('DEFAULT_NULL_ORDERING', 'HIGH')) AS R(SETTING, REQUIRED) LEFT JOIN INFORMATION_SCHEMA.SETTINGS S ON S.SETTING_NAME = R.SETTING WHERE S.SETTING_VALUE IS NULL OR S.SETTING_VALUE <> R.REQUIRED ORDER BY R.SETTING"}"#
    );
    // the product's list as data is the product's H2; null is none
    let product = r#"{"dialect":"H2","settings":[["MODE","REGULAR"],["DEFAULT_NULL_ORDERING","LOW"]]}"#;
    assert_eq!(facts(product), facts(r#"{"dialect":"H2"}"#));
    assert_eq!(
        facts(r#"{"dialect":"H2","settings":null}"#),
        facts(r#"{"dialect":"H2"}"#)
    );
    // only the facts move: a query renders as on the product's H2
    let q = wrap("query", RAW_SELECT);
    assert_eq!(
        dispatch(engine, "query.renderStatement", &q).unwrap(),
        dispatch(r#"{"dialect":"H2"}"#, "query.renderStatement", &q).unwrap()
    );
    let refused = |spec: &str| dispatch(spec, "facts", "{}").unwrap_err();
    let r = refused(r#"{"dialect":"H2","settings":[]}"#);
    assert_eq!(r.class, Refusal::ILLEGAL_ARGUMENT);
    assert_eq!(r.message, "a database's settings name at least one setting");
    for spec in [
        r#"{"dialect":"H2","settings":"MODE=LEGACY"}"#,
        r#"{"dialect":"H2","settings":[["MODE"]]}"#,
        r#"{"dialect":"H2","settings":[["MODE","LEGACY","X"]]}"#,
        r#"{"dialect":"H2","settings":[["MODE",1]]}"#,
        r#"{"dialect":"H2","settings":[{"name":"MODE","value":"LEGACY"}]}"#,
    ] {
        let r = refused(spec);
        assert_eq!(r.class, Refusal::ILLEGAL_ARGUMENT, "{spec}");
        assert_eq!(
            r.message, "a dialect's settings are a list of [name, value], each a string",
            "{spec}"
        );
    }
    for d in DIALECTS.iter().filter(|d| **d != "H2") {
        let r = refused(&format!(r#"{{"dialect":"{d}","settings":[["MODE","LEGACY"]]}}"#));
        assert_eq!(r.class, Refusal::ILLEGAL_ARGUMENT, "{d}");
        assert_eq!(
            r.message,
            format!("a dialect's spec holds settings for H2 alone (main's new H2(List<Setting>)), not for {d}")
        );
    }
}

#[test]
fn the_spec_holds_no_style_and_the_seam_no_raw_op() {
    // (the_spec_chooses_the_edges_upstream_style, rulings 48 and 52's styles -- main's edge.PureText dialects and the
    // tests' harness's compat.HarnessText DuckDb and Postgres: gone 2026-12-08 with main's, the owner's ruling 54)
    // a style, any, is no field of a spec: refused by name, whatever its value, on every dialect
    for d in DIALECTS {
        for style in [r#""upstream""#, r#""harness""#, r#""pure""#, "7", "null"] {
            let spec = format!(r#"{{"dialect":"{d}","style":{style}}}"#);
            let r = dispatch(&spec, "facts", "{}").unwrap_err();
            assert_eq!(r.class, Refusal::ILLEGAL_ARGUMENT, "{spec}");
            assert_eq!(
                r.message, "a dialect's spec holds no field 'style': its fields are dialect, server, settings",
                "{spec}"
            );
        }
        // the raw statement's op went with main's SqlDialect.raw (#153, `85546560c6`): unknown by name
        let spec = format!(r#"{{"dialect":"{d}"}}"#);
        let r = dispatch(&spec, "raw", r#"{"statement":"select 1","writtenFor":"H2"}"#).unwrap_err();
        assert_eq!(
            (r.class, r.message.as_str()),
            (Refusal::ILLEGAL_ARGUMENT, "unknown dialect op 'raw'"),
            "{d}"
        );
    }
    // a raw source inside a query is written as written, legend-engine's H2 text too, on DuckDB and Postgres as on
    // every other (main's AnsiSqlRenderer: no dialect translates it since the setup-SQL build, 2026-12-05)
    let raw_h2 = RAW_SELECT
        .replace(r#""sql":"select 3 as V""#, r#""sql":"select 3 as V from dual""#)
        .replace(r#""writtenFor":"DuckDB""#, r#""writtenFor":"H2""#);
    for d in ["DuckDb", "Postgres", "H2"] {
        let text = dispatch(
            &format!(r#"{{"dialect":"{d}"}}"#),
            "query.render",
            &wrap("query", &raw_h2),
        )
        .unwrap();
        assert!(text.contains("(select 3 as V from dual) AS "), "{d}: {text}");
    }
    // the engine-text dialects and their ops went 2026-11-30 (main's A2 deleted the Java printers): unknown by name
    for op in [
        "fromEngineText",
        "engine.renderAsAliased",
        "engine.selectList",
        "engine.collectionSplice",
        "engine.renderedAlias",
        "engine.inTempTableSelect",
    ] {
        assert_eq!(refused(op, "{}").message, format!("unknown dialect op '{op}'"));
    }
    for name in ["EngineStyleH2", "EngineStyleDB2", "EngineStyleComposite"] {
        let r = dispatch(&format!(r#"{{"dialect":"{name}"}}"#), "facts", "{}").unwrap_err();
        assert!(
            r.message.starts_with(&format!("unknown dialect '{name}'")),
            "{}",
            r.message
        );
    }
    let r = dispatch(r#"{"dialect":"DuckDb","quoteIdentifiers":false}"#, "facts", "{}").unwrap_err();
    assert!(
        r.message
            .starts_with("a dialect's spec holds no field 'quoteIdentifiers'"),
        "{}",
        r.message
    );
    let r = dispatch(r#"{"dialect":"DuckDb","colour":"red"}"#, "facts", "{}").unwrap_err();
    assert_eq!(r.class, Refusal::ILLEGAL_ARGUMENT);
    assert!(
        r.message
            .starts_with("a dialect's spec holds no field 'colour': its fields are dialect, server"),
        "{}",
        r.message
    );
}

/// Every dialect's finest date-time digits and its script, held to main's Java at `2a35b99442` (2026-12-08, the merge
/// of main at `2a35b99442`, stage D: `SqlDialect.finestTimestampDigits` and the one `;` per statement of
/// `AnsiSqlRenderer.terminatedEach`, #153 `49c17cc978`/`85546560c6`; each answer asked of main's classes on the stage's
/// jar snapshot): a statement that ends in its own `;` gains none, an empty one is a `;`, no statement writes none.
#[test]
fn every_dialects_finest_digits_and_script_are_mains() {
    let inputs = [
        r#"[]"#,
        r#"["a"]"#,
        r#"["a","b"]"#,
        r#"["a;","b"]"#,
        r#"["x;;",";",""]"#,
    ];
    let each = ["", "a;", "a;\nb;", "a;\nb;", "x;;\n;\n;"];
    for (dialect, finest) in [
        ("DuckDb", 9),
        ("H2", 9),
        ("Postgres", 6),
        ("SQLite", 9),
        ("Trino", 9),
        ("Databricks", 6),
        ("ClickHouse", 9),
        ("BigQuery", 6),
        ("Snowflake", 9),
        ("MariaDb", 6),
        ("MySql", 6),
        ("MongoDb", 3),
    ] {
        let spec = format!(r#"{{"dialect":"{dialect}","server":null}}"#);
        let facts = dispatch(&spec, "facts", "{}").unwrap();
        assert!(
            facts.contains(&format!(r#""finestTimestampDigits":{finest},"#)),
            "{dialect}: {facts}"
        );
        let bracketed = matches!(dialect, "DuckDb" | "Postgres");
        for (input, script) in inputs.iter().zip(each) {
            let want = if bracketed {
                format!("BEGIN TRANSACTION;\n{script}\nCOMMIT;")
            } else {
                script.to_owned()
            };
            assert_eq!(
                dispatch(&spec, "script", &format!(r#"{{"statements":{input}}}"#)).unwrap(),
                to_compact(&Node::Str(want)),
                "{dialect} {input}"
            );
        }
    }
}

// ---- the seam's type table (stage S, step S4: lite_sql::TypeTable)

/// The args of a select of one nest of `n` typed literals (`struct`: struct literals of one field; else array
/// literals of one element) over the literal 1, typed as main's constructors type them (a literal's type holds its
/// field's or element's literal's type): MirJson's text with each type in place (`tabled` false), or the seam's with
/// its type table.
fn literal_nest(r#struct: bool, n: usize, tabled: bool) -> String {
    let scalar = r#"{"_type":"scalar","name":"BIGINT"}"#.to_owned();
    let over = |inner: &str| {
        if r#struct {
            format!(r#"{{"_type":"struct","fields":[{{"name":"f","type":{inner}}}]}}"#)
        } else {
            format!(r#"{{"_type":"array","element":{inner}}}"#)
        }
    };
    let fact = |t: &str| format!(r#"{{"_type":"typed","sqlType":{t},"nullable":false}}"#);
    // each literal's type where it stands, innermost first, and the table's entries
    let (mut uses, mut table): (Vec<String>, Vec<String>) = (Vec::new(), Vec::new());
    let mut below = scalar.clone();
    for level in 1..=n {
        let here = over(&below);
        below = if tabled && level > 1 {
            // holds a type that holds types: an entry, and a reference where it stands
            table.push(here);
            format!(r#"{{"_type":"ref","n":{}}}"#, table.len() - 1)
        } else {
            here
        };
        uses.push(below.clone());
    }
    let mut e = format!(r#"{{"_type":"intLit","type":{},"value":1}}"#, fact(&scalar));
    for t in &uses {
        e = if r#struct {
            format!(
                r#"{{"_type":"structLit","type":{},"fields":[{{"name":"f","value":{e},"declared":null}}]}}"#,
                fact(t)
            )
        } else {
            format!(r#"{{"_type":"arrayLit","type":{},"elements":[{e}]}}"#, fact(t))
        };
    }
    let select = format!(
        r#"{{"_type":"select","projections":[{{"expr":{e},"alias":"v","out":null}}],"distinct":false,"from":{{"_type":"dual"}},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[]}}"#
    );
    if tabled {
        format!(r#"{{"query":{select},"types":[{}]}}"#, table.join(","))
    } else {
        wrap("query", &select)
    }
}

/// `dispatch` on a thread nobody declared, of a small stack.
fn on_a_small_thread(spec: &'static str, op: &'static str, args: String) -> Result<String, Refusal> {
    std::thread::Builder::new()
        .stack_size(512 << 10)
        .spawn(move || dispatch(spec, op, &args))
        .unwrap()
        .join()
        .unwrap()
}

/// The `answer` member and the `types` member of an answer given with a type table.
fn tabled_answer(text: &str) -> (String, String) {
    let node = parse_with_depth(text, 1 << 21).unwrap();
    let o = node.as_obj().unwrap();
    assert_eq!(o.iter().map(|(k, _)| k).collect::<Vec<_>>(), ["types", "answer"]);
    (to_compact(o.get("answer").unwrap()), to_compact(o.get("types").unwrap()))
}

#[test]
fn a_nest_of_typed_literals_is_answered_through_its_type_table_as_in_place() {
    const MONGO: &str = r#"{"dialect":"MongoDb","server":null}"#;
    for r#struct in [true, false] {
        for spec in [DUCKDB, MONGO] {
            for op in ["query.render", "query.renderStatement"] {
                let in_place = on_a_small_thread(spec, op, literal_nest(r#struct, 300, false)).unwrap();
                let tabled = on_a_small_thread(spec, op, literal_nest(r#struct, 300, true)).unwrap();
                // asked with a table, answered with one (a statement of no raise site writes no type: no entry)
                assert_eq!(tabled, format!(r#"{{"types":[],"answer":{in_place}}}"#), "{spec} {op}");
            }
            // the tree after the passes, written back: in place the square of the nest, with the table the nest
            let in_place = on_a_small_thread(spec, "passed", literal_nest(r#struct, 300, false)).unwrap();
            let tabled = on_a_small_thread(spec, "passed", literal_nest(r#struct, 300, true)).unwrap();
            let (query, types) = tabled_answer(&tabled);
            assert!(tabled.len() * 20 < in_place.len(), "{} chars with the table, {} in place", tabled.len(), in_place.len());
            // asked again with the answer's own table, the answer's tree is the tree: the same SQL as in place
            let again = format!(r#"{{"query":{query},"types":{types}}}"#);
            let sql = on_a_small_thread(spec, "query.render", wrap("query", &in_place)).unwrap();
            assert_eq!(
                on_a_small_thread(spec, "query.render", again).unwrap(),
                format!(r#"{{"types":[],"answer":{sql}}}"#),
                "{spec}"
            );
        }
    }
    // the text with the table is as long as the nest
    let (small, large) = (literal_nest(true, 1_000, true).len(), literal_nest(true, 2_000, true).len());
    assert!(large < small * 21 / 10, "{small} chars at 1,000 literals, {large} at 2,000");
    // an empty table is a table: the answer says so; an op that reads no MIR is answered the same way
    assert_eq!(dispatch(DUCKDB, "query.render", &format!(r#"{{"query":{RAW_SELECT},"types":[]}}"#)).unwrap(),
        format!(r#"{{"types":[],"answer":{}}}"#, ok("query.render", &wrap("query", RAW_SELECT))));
}

#[test]
fn a_nest_of_typed_literals_as_deep_as_mains_deepest_answer_is_answered() {
    // main's deepest answers (docs/rust-port/sql-fuzz/depth-main.tsv): 17,600 nested struct literals at MongoDb,
    // 20,544 nested array literals at Trino; in place their text is 7.8 and 9.4 thousand million chars
    const MONGO: &str = r#"{"dialect":"MongoDb","server":null}"#;
    const TRINO: &str = r#"{"dialect":"Trino","server":null}"#;
    for (r#struct, n, spec, parts) in [(true, 17_600, MONGO, "{\\\"f\\\": "), (false, 20_544, TRINO, "ARRAY[")] {
        let args = literal_nest(r#struct, n, true);
        assert!(args.len() < n * 400, "{} chars of args for {n} literals", args.len());
        let answer = on_a_small_thread(spec, "query.renderStatement", args).unwrap_or_else(|r| panic!("{r}"));
        assert_eq!(answer.matches(parts).count(), n, "{}", &answer[..300.min(answer.len())]);
    }
}

#[test]
fn a_type_in_a_table_nests_to_the_limit_in_all_as_in_place() {
    use lite_sql::MAX_JSON_DEPTH;
    // the test above this section's, its type through a table: `arrays` array types over BOOLEAN, the innermost
    // in place (it holds a scalar), every other an entry that refers to the one before
    let typed_in = |arrays: usize| {
        let mut table = String::new();
        for n in 2..=arrays {
            if n > 2 {
                table.push(',');
            }
            if n == 2 {
                table.push_str(r#"{"_type":"array","element":{"_type":"array","element":{"_type":"scalar","name":"BOOLEAN"}}}"#);
            } else {
                table.push_str(&format!(r#"{{"_type":"array","element":{{"_type":"ref","n":{}}}}}"#, n - 3));
            }
        }
        let e = format!(
            r#"{{"_type":"column","type":{{"_type":"typed","sqlType":{{"_type":"ref","n":{}}},"nullable":true}},"table":null,"name":"xs","origin":"DERIVED"}}"#,
            arrays - 2
        );
        format!(
            r#"{{"query":{{"_type":"select","projections":[{{"expr":{e},"alias":"x","out":null}}],"distinct":false,"from":{{"_type":"dual"}},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[]}},"types":[{table}]}}"#
        )
    };
    // 7 + arrays levels in all, as written in place: the limit is the same count, on a thread of a small stack (the
    // text itself nests six levels: the table's depth sends the call to the deep thread, where the type is dropped)
    let most = MAX_JSON_DEPTH + 1 - 7;
    let sql = on_a_small_thread(DUCKDB, "query.render", typed_in(most)).unwrap_or_else(|r| panic!("{r}"));
    assert_eq!(sql, r#"{"types":[],"answer":"SELECT xs AS x"}"#);
    let past = on_a_small_thread(DUCKDB, "query.render", typed_in(most + 1)).unwrap_err();
    assert_eq!(past.class, Refusal::STACK_OVERFLOW);
    assert_eq!(
        past.message,
        format!("a MIR nests more than {MAX_JSON_DEPTH} levels of JSON in all")
    );
}

#[test]
fn a_bad_type_table_is_refused_as_bad_args_are() {
    let asked = |types: &str| {
        dispatch(DUCKDB, "query.render", &format!(r#"{{"query":{RAW_SELECT},"types":{types}}}"#)).unwrap_err()
    };
    for types in [
        "1",
        "{}",
        "[1]",
        r#"[{"_type":"array","element":{"_type":"ref","n":0}}]"#,
        r#"[{"_type":"array","element":{"_type":"ref","n":7}}]"#,
        r#"[{"_type":"intLit"}]"#,
    ] {
        assert_eq!(asked(types).kind(), "ILLEGAL_ARGUMENT", "{types}");
    }
    assert_eq!(
        asked(r#"[{"_type":"array","element":{"_type":"ref","n":7}}]"#).message,
        "a type reference to entry 7 of a type table of 0 entries read"
    );
    // a reference where no table came is a tag MirJson does not know, as it always was
    let lone = r#"{"_type":"select","projections":[{"expr":{"_type":"nullLit","type":{"_type":"typed","sqlType":{"_type":"ref","n":0},"nullable":true}},"alias":"x","out":null}],"distinct":false,"from":{"_type":"dual"},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[]}"#;
    let refused = dispatch(DUCKDB, "query.render", &wrap("query", lone)).unwrap_err();
    assert_eq!((refused.kind(), refused.message.as_str()), ("ILLEGAL_ARGUMENT", "unknown SQL type tag 'ref'"));
}

// ---------------------------------------------------------------- the resync with main e1ec68ff6f (stage R, step R2)

/// A PLACED REFUSAL UNDER THE SWAP that the MIR's reader meets (the sources `held`, `deployed`: rulings 71, 72)
/// crosses the seam as `NOT_IMPLEMENTED` -- Java's `com.legend.error.NotImplementedException`, which the JVM rethrows
/// by that kind -- with the one wording; a LOUD TEMPORARY and any other reading failure stay `ILLEGAL_ARGUMENT`.
#[test]
fn a_refusal_under_the_swap_is_not_implemented_at_the_seam() {
    let select_from = |source: &str| {
        RAW_SELECT.replace(
            r#"{"_type":"rawSql","sql":"select 3 as V","alias":"_p","outputs":[],"writtenFor":"DuckDB"}"#,
            source,
        )
    };
    for (source, area, ruling) in [
        (r#"{"_type":"held","identity":"i","alias":"h","outputs":[]}"#, "deephaven", 71),
        (r#"{"_type":"deployed","accessPoint":"p","alias":"d","outputs":[]}"#, "deployed-read", 72),
    ] {
        for op in ["query.render", "query.renderInline", "query.renderStatement", "passed"] {
            let r = refused(op, &wrap("query", &select_from(source)));
            assert_eq!((r.class, r.kind()), (Refusal::NOT_IMPLEMENTED, "NOT_IMPLEMENTED"), "{op}: {r:?}");
            assert!(
                r.message.contains(&format!(
                    " is not in the Rust SQL layer yet: refused under the swap [{area}] (--//core_rust:swap; ruling \
                     {ruling}); main's Java answers it with the flag unset"
                )),
                "{op}: {}",
                r.message
            );
        }
    }
    let r = refused("query.render", &wrap("query", &select_from(r#"{"_type":"nope"}"#)));
    assert_eq!((r.kind(), r.message.as_str()), ("ILLEGAL_ARGUMENT", "unknown source tag 'nope'"));
    let ddl = r#"{"_type":"createSchema","schema":"S","quoted":false,"in":{"name":"lake","schema":"main"}}"#;
    let r = refused("ddl.render", &wrap("ddl", ddl));
    // a schema made in a catalog, a name's quoting in one: the landing of a batch in a catalog's (stage R, step R3)
    assert_eq!(
        (r.kind(), r.message.as_str()),
        (
            "NOT_IMPLEMENTED",
            "a schema made in a catalog beside the connection's own database (a createSchema's 'in', which only the \
             landing of a batch in a catalog builds) is not in the Rust SQL layer yet: refused under the swap \
             [landing] (--//core_rust:swap; ruling 71); main's Java answers it with the flag unset"
        )
    );
    let dml = r#"{"_type":"deleteAll","schema":null,"table":"T","quoting":{"schema":false,"table":false,"in":{"name":"lake","schema":"main"}}}"#;
    let r = refused("dml.render", &wrap("dml", dml));
    assert_eq!(r.kind(), "NOT_IMPLEMENTED");
    assert!(r.message.contains("refused under the swap [landing] (--//core_rust:swap; ruling 71)"), "{}", r.message);
    // a key of no record of main's is refused by its name at the seam too, as the reader's other refusals are
    let r = refused("ddl.render", &wrap("ddl", r#"{"_type":"dropSchema","schema":"S","quoted":false,"cascade":true}"#));
    assert_eq!(
        (r.kind(), r.message.as_str()),
        (
            "ILLEGAL_ARGUMENT",
            "unknown key 'cascade' of a 'dropSchema': the Rust SQL layer's reader does not read it (refused by name, \
             never dropped)"
        )
    );
}

/// main's two facts of e1ec68ff6f: `hasErf` (ClickHouse, Postgres and Trino write `erf` themselves; main's renderer
/// base answers no) and `landingSessionSetup` (Postgres's two texts; none elsewhere), for every dialect the seam names.
#[test]
fn has_erf_and_landing_session_setup_are_mains_per_dialect() {
    for name in [
        "BigQuery", "ClickHouse", "Databricks", "DuckDb", "H2", "MariaDb", "MongoDb", "MySql", "Postgres", "SQLite",
        "Snowflake", "Trino",
    ] {
        let spec = format!(r#"{{"dialect":"{name}"}}"#);
        let facts = dispatch(&spec, "facts", "{}").unwrap_or_else(|r| panic!("{name}: {r}"));
        let has_erf = matches!(name, "ClickHouse" | "Postgres" | "Trino");
        assert!(facts.contains(&format!(r#""hasErf":{has_erf},"#)), "{name}: {facts}");
        let landing = if name == "Postgres" {
            r#""landingSessionSetup":["SET DateStyle='ISO'","SET extra_float_digits=3"]}"#
        } else {
            r#""landingSessionSetup":[]}"#
        };
        assert!(facts.ends_with(landing), "{name}: {facts}");
    }
}
