// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The reader: MirJson's `read*`, from the JSON Java's `MirJson` writes. A nullable field may be missing or null; an
//! unknown tag or constant is refused by name, worded as Java's (`unknown expression tag 'x'`); a field Java's reader
//! does not read is not read (a frozen plan's `byValue`, the type hole main deleted, reads as no declared kind; a
//! planParam's `enumMapFn` and a raise text's type, merged 2026-11-30 at `8d6bc27c5`). ANY OTHER KEY of an object is
//! refused by its name and never dropped (stage R, step R3: the note at [`Keyed`]).

use crate::mir::{
    BigDecimal, Bound, Column, Cte, DateFmt, Double, Frame, Hoist, Lambda, ListElements, NameQuoting, Offset,
    OutputCol, PivotUsing, Projection, Reducer, SortKey, SourceUrl, SqlAgg, SqlExpr, SqlQuery, SqlSelect, SqlSource,
    SqlType, SqlUnion, SqlWith, StructField, StructLitField, TaggedCandidate, TaggedChannel, TaggedSlot, TypeFact,
    When,
};
use crate::names::{
    AggFn, CatalogGrid, ColumnKind, DateFmtPart, DatePart, DeclaredKind, FrameKind, GridReportPart, JoinKind, JsonKind,
    NullOrder, Origin, ParamValueType, Quantifier, RaiseKind, Reason, Scalar, SourceUrlForm, SqlFn, TaggedOrder,
};
use crate::stmt::{Assignment, ColumnType, DdlColumn, SqlDdl, SqlDml};
use crate::swap_refusal::{Area, refusal};
use lite_json::{Error, Node, Obj};

/// Every expression tag MirJson writes, in its `ExprTag` order (main's at `8d6bc27c5`, merged 2026-11-30:
/// `deferredTdsString` and `tempTableInSplice` gone, `raiseText` last).
pub const EXPR_TAGS: [&str; 46] = [
    "rowOrder",
    "storedRead",
    "reduceCollection",
    "membership",
    "column",
    "starExcept",
    "star",
    "stringLit",
    "intLit",
    "floatLit",
    "decimalLit",
    "boolLit",
    "nullLit",
    "dateLit",
    "group",
    "planParam",
    "formatLit",
    "datePartLit",
    "jsonKindLit",
    "typeNameLit",
    "timestampLit",
    "timeLit",
    "orderedListAgg",
    "arrayLit",
    "structLit",
    "structGet",
    "call",
    "caseExpr",
    "exists",
    "inSubquery",
    "checkedDefects",
    "checkedChildValue",
    "quantified",
    "scalarSubquery",
    "checkedOne",
    "compactList",
    "jsonObject",
    "jsonArray",
    "jsonArrayAgg",
    "windowCall",
    "lambda",
    "cast",
    "foldCall",
    "reducer",
    "keyCell",
    "raiseText",
];

/// The dialect seam's own expression tags (MirJson's `SeamTag`, the port's extension of 2026-11-30): a tagged value and
/// a tagged list, which MirJson writes and reads through its seam entries alone -- a plan never holds one. This codec
/// is the seam's, so it reads and writes them.
pub const SEAM_EXPR_TAGS: [&str; 2] = ["tagged", "taggedList"];

// ==================================================================
// NO KEY IS DROPPED (stage R, step R3: T3; the coordinator's call under ruling 72)
// ==================================================================
//
// Main's MirJson reader reads an object by the keys it knows and says nothing of any other, so a key main's WRITER
// gained (a record's new component) would be read here as if it were not there and the statement written without
// it. This reader refuses such a key BY NAME. The rule is general, with no table of keys to keep beside the reading:
// every object is read through a [`Keyed`], which holds which of its keys were asked for, by any getter; once the
// object is read, a key that was never asked for is the refusal ([`Keyed::all_read`]). The compiler holds the rule:
// a `Keyed` gives no way to the object but its getters. (A map's object -- a table's `storedTypes`, by column -- has
// names for keys, not a record's components: each is read.)

/// An object being read, and which of its keys the reading asked for (a bit a field, in the object's order).
struct Keyed<'a> {
    o: &'a Obj,
    read: std::cell::Cell<u128>,
}

impl<'a> Keyed<'a> {
    fn of(o: &'a Obj) -> Keyed<'a> {
        Keyed {
            o,
            read: std::cell::Cell::new(0),
        }
    }

    /// `key` was asked for (a key past the 128th is never marked: no record of main's has that many, so it is one
    /// this reader does not read).
    fn asked(&self, key: &str) {
        if let Some(i) = self.o.iter().position(|(k, _)| k == key)
            && i < 128
        {
            self.read.set(self.read.get() | 1 << i);
        }
    }

    /// A key main's own reader reads nothing of and this one reads nothing of either, by name (the header's list).
    fn unread(&self, key: &str) {
        self.asked(key);
    }

    /// The refusal of the first key that was never asked for, by name.
    fn all_read(&self) -> Result<(), Error> {
        let read = self.read.get();
        match self.o.iter().enumerate().find(|(i, _)| *i >= 128 || read & (1 << i) == 0) {
            None => Ok(()),
            Some((_, (key, _))) => Err(unknown_key(key, self.o.get("_type").and_then(|t| t.as_str().ok()))),
        }
    }

    fn get(&self, key: &str) -> Option<&'a Node> {
        self.asked(key);
        self.o.get(key)
    }

    fn get_or_null(&self, key: &str) -> Option<&'a Node> {
        self.asked(key);
        self.o.get_or_null(key)
    }

    fn str(&self, key: &str) -> Result<&'a str, Error> {
        self.asked(key);
        self.o.str(key)
    }

    fn str_or_null(&self, key: &str) -> Result<Option<&'a str>, Error> {
        self.asked(key);
        self.o.str_or_null(key)
    }

    fn bool(&self, key: &str) -> Result<bool, Error> {
        self.asked(key);
        self.o.bool(key)
    }

    fn i64(&self, key: &str) -> Result<i64, Error> {
        self.asked(key);
        self.o.i64(key)
    }

    fn obj(&self, key: &str) -> Result<&'a Obj, Error> {
        self.asked(key);
        self.o.obj(key)
    }

    fn obj_or_null(&self, key: &str) -> Result<Option<&'a Obj>, Error> {
        self.asked(key);
        self.o.obj_or_null(key)
    }

    fn arr(&self, key: &str) -> Result<&'a [Node], Error> {
        self.asked(key);
        self.o.arr(key)
    }
}

/// The refusal of a key this reader does not read: `unknown key '<key>' of a '<kind>'`, worded as the reader's
/// other refusals by name.
pub(crate) fn unknown_key(key: &str, kind: Option<&str>) -> Error {
    let of = kind.map_or_else(|| "an object".to_owned(), |kind| format!("a '{kind}'"));
    Error(format!(
        "unknown key '{key}' of {of}: the Rust SQL layer's reader does not read it (refused by name, never dropped)"
    ))
}

/// Java's `named`: the constant `name` names, or `unknown <what> '<name>'`.
fn named<T>(from_name: fn(&str) -> Option<T>, name: &str, what: &str) -> Result<T, Error> {
    from_name(name).ok_or_else(|| unknown(what, name))
}

fn unknown(what: &str, name: &str) -> Error {
    Error(format!("unknown {what} '{name}'"))
}

/// Java's `tagOf`: the object's `_type`.
fn tag<'a>(o: &Keyed<'a>) -> Result<&'a str, Error> {
    o.str("_type")
}

fn unknown_tag(what: &str, name: &str) -> Error {
    unknown(&format!("{what} tag"), name)
}

fn string(o: &Keyed, key: &str) -> Result<String, Error> {
    o.str(key).map(str::to_owned)
}

fn string_or_null(o: &Keyed, key: &str) -> Result<Option<String>, Error> {
    Ok(o.str_or_null(key)?.map(str::to_owned))
}

/// Java's `getInt`: an integer field, as an int.
fn int(o: &Keyed, key: &str) -> Result<i32, Error> {
    let v = o.i64(key)?;
    i32::try_from(v).map_err(|_| Error(format!("field '{key}' is not an int: {v}")))
}

/// A long field that may be missing or null.
fn long_or_null(o: &Keyed, key: &str) -> Result<Option<i64>, Error> {
    match o.get_or_null(key) {
        None => Ok(None),
        Some(_) => o.i64(key).map(Some),
    }
}

fn objs(a: &[Node]) -> impl Iterator<Item = Result<&Obj, Error>> {
    a.iter().map(Node::as_obj)
}

fn strings(a: &[Node]) -> Result<Vec<String>, Error> {
    a.iter().map(|n| n.as_str().map(str::to_owned)).collect()
}

fn exprs(a: &[Node]) -> Result<Vec<SqlExpr>, Error> {
    objs(a).map(|o| read_expr(o?)).collect()
}

fn boxed(o: &Keyed, key: &str) -> Result<Box<SqlExpr>, Error> {
    read_expr(o.obj(key)?).map(Box::new)
}

fn expr_or_null(o: &Keyed, key: &str) -> Result<Option<SqlExpr>, Error> {
    o.obj_or_null(key)?.map(read_expr).transpose()
}

fn subquery(o: &Keyed, key: &str) -> Result<Box<SqlQuery>, Error> {
    read_query(o.obj(key)?).map(Box::new)
}

/// Java's `readQuery`.
pub fn read_query(o: &Obj) -> Result<SqlQuery, Error> {
    let o = &Keyed::of(o);
    let value = match tag(o)? {
        "select" => read_select(o).map(|s| SqlQuery::Select(Box::new(s))),
        "union" => Ok(SqlQuery::Union(SqlUnion {
            branches: objs(o.arr("branches")?)
                .map(|b| read_query(b?))
                .collect::<Result<_, _>>()?,
            all: o.bool("all")?,
            outputs: output_cols(o.arr("outputs")?)?,
        })),
        "with" => {
            let ctes = objs(o.arr("ctes")?)
                .map(|c| {
                    let c = &Keyed::of(c?);
                    let value = Cte {
                        name: string(c, "name")?,
                        query: read_query(c.obj("query")?)?,
                        materialized: c.bool("materialized")?,
                    };
                    c.all_read()?;
                    Ok(value)
                })
                .collect::<Result<_, Error>>()?;
            Ok(SqlQuery::With(SqlWith {
                ctes,
                body: subquery(o, "body")?,
                recursive: o.bool("recursive")?,
            }))
        }
        other => Err(unknown_tag("query", other)),
    }?;
    o.all_read()?;
    Ok(value)
}

fn read_select(o: &Keyed) -> Result<SqlSelect, Error> {
    Ok(SqlSelect {
        projections: objs(o.arr("projections")?)
            .map(|p| projection(p?))
            .collect::<Result<_, _>>()?,
        distinct: o.bool("distinct")?,
        from: read_source(o.obj("from")?)?,
        r#where: expr_or_null(o, "where")?,
        group_by: exprs(o.arr("groupBy")?)?,
        having: expr_or_null(o, "having")?,
        qualify: expr_or_null(o, "qualify")?,
        order_by: sort_keys(o.arr("orderBy")?)?,
        limit: long_or_null(o, "limit")?,
        offset: long_or_null(o, "offset")?,
        outputs: output_cols(o.arr("outputs")?)?,
    })
}

fn projection(o: &Obj) -> Result<Projection, Error> {
    let o = &Keyed::of(o);
    let value = Projection {
        expr: read_expr(o.obj("expr")?)?,
        alias: string_or_null(o, "alias")?,
        out: o.obj_or_null("out")?.map(output_col).transpose()?,
    };
    o.all_read()?;
    Ok(value)
}

fn sort_keys(a: &[Node]) -> Result<Vec<SortKey>, Error> {
    objs(a)
        .map(|k| {
            let k = &Keyed::of(k?);
            let value = SortKey {
                expr: read_expr(k.obj("expr")?)?,
                ascending: k.bool("ascending")?,
                null_order: k
                    .str_or_null("nullOrder")?
                    .map(|n| named(NullOrder::from_name, n, "null order"))
                    .transpose()?,
                output_name: string_or_null(k, "outputName")?,
            };
            k.all_read()?;
            Ok(value)
        })
        .collect()
}

fn output_cols(a: &[Node]) -> Result<Vec<OutputCol>, Error> {
    objs(a).map(|c| output_col(c?)).collect()
}

fn output_col(o: &Obj) -> Result<OutputCol, Error> {
    let o = &Keyed::of(o);
    let value = OutputCol {
        name: string(o, "name")?,
        r#type: read_type(o.obj("type")?)?,
        nullable: o.bool("nullable")?,
        origin: named(Origin::from_name, o.str("origin")?, "output origin")?,
    };
    o.all_read()?;
    Ok(value)
}

fn origin_or_null(o: &Keyed) -> Result<Option<Origin>, Error> {
    o.str_or_null("origin")?
        .map(|n| named(Origin::from_name, n, "output origin"))
        .transpose()
}

fn quoting(q: &Obj) -> Result<NameQuoting, Error> {
    let q = &Keyed::of(q);
    // main's NameQuoting.in at e1ec68ff6f (a catalog beside the connection's own database; Java's `getObjOr("in",
    // null)`, written only when set). What builds one is the landing of a batch in a catalog alone
    // (`SqlDialect.landingInACatalog`, HistoryPlanner's `keptIn`, DuckDbIcebergLanding): REFUSED under the swap with
    // the landing it is part of (stage R, step R3; ruling 71), a placed refusal the seam answers in the area's class
    if q.get_or_null("in").is_some() {
        return Err(refusal(
            "a table of a catalog beside the connection's own database (a name's quoting 'in', which only the \
             landing of a batch in a catalog builds)",
            Area::Landing,
        ));
    }
    let value = NameQuoting {
        schema: q.bool("schema")?,
        table: q.bool("table")?,
    };
    q.all_read()?;
    Ok(value)
}

fn stored_types(o: &Obj) -> Result<Vec<(String, ColumnType)>, Error> {
    o.iter()
        .map(|(k, v)| Ok((k.to_owned(), read_column_type(v.as_obj()?)?)))
        .collect()
}

/// Java's `readSource`.
pub fn read_source(o: &Obj) -> Result<SqlSource, Error> {
    let o = &Keyed::of(o);
    let alias = || string(o, "alias");
    let outputs = || output_cols(o.arr("outputs")?);
    let value = match tag(o)? {
        "table" => SqlSource::Table {
            name: string(o, "name")?,
            alias: alias()?,
            outputs: outputs()?,
            call: o.bool("call")?,
            stored_types: stored_types(o.obj("storedTypes")?)?,
            quoting: quoting(o.obj("quoting")?)?,
        },
        "subselect" => SqlSource::Subselect {
            inner: subquery(o, "inner")?,
            alias: alias()?,
            frame_name: string_or_null(o, "frameName")?,
        },
        "cte" => SqlSource::Cte {
            name: string(o, "name")?,
            alias: alias()?,
            outputs: outputs()?,
        },
        "join" => {
            let left = Box::new(read_source(o.obj("left")?)?);
            let right = Box::new(read_source(o.obj("right")?)?);
            let kind = named(JoinKind::from_name, o.str("kind")?, "join kind")?;
            let on = expr_or_null(o, "on")?.map(Box::new);
            let outputs = outputs()?;
            // Java's `new SqlSource.Join(...)`, which MirJson's reader calls with what it read: the ON clause is
            // kind-coupled, refused at construction (IllegalArgumentException, as every refusal of this reader's)
            let onless = matches!(kind, JoinKind::Cross | JoinKind::CrossLateral);
            if onless && on.is_some() {
                return Err(Error(format!("{kind} takes no ON clause")));
            }
            if !onless && on.is_none() {
                return Err(Error(format!("{kind} requires an ON condition")));
            }
            SqlSource::Join {
                left,
                right,
                kind,
                on,
                outputs,
            }
        }
        "pivot" => SqlSource::Pivot {
            source: Box::new(read_source(o.obj("source")?)?),
            on: exprs(o.arr("on")?)?,
            r#in: exprs(o.arr("in")?)?,
            named: exprs(o.arr("named")?)?,
            usings: objs(o.arr("usings")?)
                .map(|u| pivot_using(u?))
                .collect::<Result<_, _>>()?,
            alias: alias()?,
            outputs: outputs()?,
        },
        "values" => SqlSource::Values {
            rows: o
                .arr("rows")?
                .iter()
                .map(|r| exprs(r.as_arr()?))
                .collect::<Result<_, _>>()?,
            columns: strings(o.arr("columns")?)?,
            alias: alias()?,
            outputs: outputs()?,
            // Java's `(SqlSource.SourceUrl) readSource(named)`
            payload: match o.obj_or_null("payload")? {
                None => None,
                Some(named) => match read_source(named)? {
                    SqlSource::SourceUrl(u) => Some(u),
                    _ => return Err(Error("a payload's source is not a sourceUrl".to_owned())),
                },
            },
        },
        // main's #179 (`d90f3edeab`, merged 2026-12-16 at `5947f98e7b`): Java's `new ListElements(readExpr(list),
        // alias, readOutputCol(element), readOutputCol(ordinal))`
        "listElements" => SqlSource::ListElements(ListElements::new(
            read_expr(o.obj("list")?)?,
            alias()?,
            output_col(o.obj("element")?)?,
            output_col(o.obj("ordinal")?)?,
        )),
        "dual" => SqlSource::Dual,
        "sourceUrl" => SqlSource::SourceUrl(SourceUrl {
            url: string(o, "url")?,
            alias: alias()?,
            outputs: outputs()?,
            form: named(SourceUrlForm::from_name, o.str("form")?, "form")?,
        }),
        "rawSql" => SqlSource::RawSql {
            sql: string(o, "sql")?,
            alias: alias()?,
            outputs: outputs()?,
            written_for: string(o, "writtenFor")?,
        },
        "gridReport" => SqlSource::GridReport {
            grid: subquery(o, "grid")?,
            part: named(GridReportPart::from_name, o.str("part")?, "part")?,
            alias: alias()?,
            outputs: outputs()?,
        },
        "catalog" => SqlSource::Catalog {
            grid: named(CatalogGrid::from_name, o.str("grid")?, "grid")?,
            schema_pattern: string_or_null(o, "schemaPattern")?,
            table_pattern: string_or_null(o, "tablePattern")?,
            column_pattern: string_or_null(o, "columnPattern")?,
            alias: alias()?,
            outputs: outputs()?,
        },
        // main's two sources of e1ec68ff6f, refused under the swap (stage R; rulings 71 and 72), each a PLACED refusal
        // the seam answers as Java's NotImplementedException: a table the session holds, which only main's Deephaven
        // builds (`SqlDialect.keepsRelationLets`), and a query's read of what lite deployed
        "held" => {
            return Err(refusal(
                "a read of a table the session holds (the source 'held', which only Deephaven's plans build)",
                Area::Deephaven,
            ));
        }
        "deployed" => {
            return Err(refusal(
                "a read of a deployed view or function (the source 'deployed')",
                Area::DeployedRead,
            ));
        }
        other => return Err(unknown_tag("source", other)),
    };
    o.all_read()?;
    Ok(value)
}

fn pivot_using(u: &Obj) -> Result<PivotUsing, Error> {
    let u = &Keyed::of(u);
    let agg = match read_agg(u.obj("agg")?)? {
        SqlAgg::Reducer(r) => r,
        _ => return Err(Error("a pivot's aggregate is not a reducer".to_owned())),
    };
    let value = PivotUsing {
        agg,
        alias: string(u, "alias")?,
        r#type: u.obj_or_null("type")?.map(read_type).transpose()?,
    };
    u.all_read()?;
    Ok(value)
}

/// Java's `readExpr`.
pub fn read_expr(o: &Obj) -> Result<SqlExpr, Error> {
    let o = &Keyed::of(o);
    let t = tag(o)?;
    if !EXPR_TAGS.contains(&t) && !SEAM_EXPR_TAGS.contains(&t) {
        return Err(unknown_tag("expression", t));
    }
    let r#type = read_fact(o.obj("type")?)?;
    let value = match t {
        "rowOrder" => SqlExpr::RowOrder {
            table: string_or_null(o, "table")?,
            r#type,
        },
        "storedRead" => SqlExpr::StoredRead {
            column: match read_expr(o.obj("column")?)? {
                SqlExpr::Column(c) => c,
                _ => return Err(Error("a stored read's column is not a column".to_owned())),
            },
            stored: read_column_type(o.obj("stored")?)?,
            r#type,
        },
        "reduceCollection" => SqlExpr::ReduceCollection {
            reducer: named(AggFn::from_name, o.str("reducer")?, "aggregate")?,
            collection: boxed(o, "collection")?,
            extras: exprs(o.arr("extras")?)?,
            r#type,
        },
        // Java's `o.has("rows") ? readExpr(o.getObj("rows")) : null`: written only when set (main's, merged 2026-11-30)
        "membership" => SqlExpr::Membership {
            needle: boxed(o, "needle")?,
            collection: boxed(o, "collection")?,
            rows: match o.get("rows") {
                None => None,
                Some(_) => Some(boxed(o, "rows")?),
            },
            r#type,
        },
        "column" => SqlExpr::Column(Column {
            table: string_or_null(o, "table")?,
            name: string(o, "name")?,
            r#type,
            origin: origin_or_null(o)?,
        }),
        "starExcept" => SqlExpr::StarExcept {
            table: string_or_null(o, "table")?,
            except: strings(o.arr("except")?)?,
            r#type,
        },
        "star" => SqlExpr::Star {
            table: string_or_null(o, "table")?,
            r#type,
        },
        "stringLit" => SqlExpr::StringLit {
            value: string(o, "value")?,
            r#type,
        },
        "intLit" => SqlExpr::IntLit {
            value: o.i64("value")?,
            r#type,
        },
        // Java's `FloatLit` constructor: a DOUBLE fact kept, any other the DECIMAL of the digits (register S20)
        "floatLit" => SqlExpr::float_lit(Double::parse(o.str("value")?)?, r#type)?,
        "decimalLit" => SqlExpr::DecimalLit {
            value: BigDecimal::parse(o.str("value")?)?,
            r#type,
        },
        "boolLit" => SqlExpr::BoolLit {
            value: o.bool("value")?,
            r#type,
        },
        "nullLit" => SqlExpr::NullLit { r#type },
        "dateLit" => SqlExpr::DateLit {
            iso: string(o, "iso")?,
            r#type,
        },
        "group" => SqlExpr::Group {
            inner: boxed(o, "inner")?,
            r#type,
        },
        "keyCell" => SqlExpr::KeyCell {
            cell: int(o, "cell")?,
            r#type,
        },
        "planParam" => plan_param(o, r#type)?,
        "formatLit" => SqlExpr::FormatLit {
            parts: objs(o.arr("parts")?).map(|p| fmt(p?)).collect::<Result<_, _>>()?,
            r#type,
        },
        "datePartLit" => SqlExpr::DatePartLit {
            part: named(DatePart::from_name, o.str("part")?, "date part")?,
            r#type,
        },
        "jsonKindLit" => SqlExpr::JsonKindLit {
            kind: named(JsonKind::from_name, o.str("kind")?, "JSON kind")?,
            r#type,
        },
        "typeNameLit" => SqlExpr::TypeNameLit {
            scalar: named(Scalar::from_name, o.str("scalar")?, "scalar type")?,
            r#type,
        },
        "timestampLit" => SqlExpr::TimestampLit {
            iso: string(o, "iso")?,
            r#type,
        },
        "timeLit" => SqlExpr::TimeLit {
            iso: string(o, "iso")?,
            r#type,
        },
        "orderedListAgg" => SqlExpr::OrderedListAgg {
            value: boxed(o, "value")?,
            order_by: boxed(o, "orderBy")?,
            r#type,
        },
        "arrayLit" => SqlExpr::ArrayLit {
            elements: exprs(o.arr("elements")?)?,
            r#type,
        },
        // its fact read (Java's `readFact` of every expression) and dropped: a raise's text is always VARCHAR
        "raiseText" => SqlExpr::RaiseText {
            kind: named(RaiseKind::from_name, o.str("kind")?, "raise kind")?,
            operands: exprs(o.arr("operands")?)?,
            among: among(o)?,
        },
        // the dialect seam's form (MirJson's `readSeamForm`, 2026-11-30): every component, in the order written
        "tagged" => SqlExpr::Tagged {
            tag: boxed(o, "tag")?,
            comparable: boxed(o, "comparable")?,
            candidates: objs(o.arr("candidates")?)
                .map(|c| {
                    let c = &Keyed::of(c?);
                    let value = TaggedCandidate {
                        kind: string(c, "kind")?,
                        slot: read_type(c.obj("slot")?)?,
                        value: read_expr(c.obj("value")?)?,
                    };
                    c.all_read()?;
                    Ok(value)
                })
                .collect::<Result<_, Error>>()?,
            r#type,
        },
        "taggedList" => SqlExpr::TaggedList {
            positions: boxed(o, "positions")?,
            tags: boxed(o, "tags")?,
            comparable: boxed(o, "comparable")?,
            channels: objs(o.arr("channels")?)
                .map(|c| {
                    let c = &Keyed::of(c?);
                    let value = TaggedChannel {
                        kind: string(c, "kind")?,
                        slot: read_type(c.obj("slot")?)?,
                        values: read_expr(c.obj("values")?)?,
                    };
                    c.all_read()?;
                    Ok(value)
                })
                .collect::<Result<_, Error>>()?,
            rows: expr_or_null(o, "rows")?.map(Box::new),
            order: named(TaggedOrder::from_name, o.str("order")?, "tagged list order")?,
            r#type,
        },
        "structLit" => SqlExpr::StructLit {
            fields: struct_lit_fields(o.arr("fields")?)?,
            r#type,
        },
        "structGet" => SqlExpr::StructGet {
            source: boxed(o, "source")?,
            field: string(o, "field")?,
            r#type,
        },
        "call" => SqlExpr::Call {
            r#fn: named(SqlFn::from_name, o.str("fn")?, "function")?,
            args: exprs(o.arr("args")?)?.into(),
            r#type,
        },
        "caseExpr" => SqlExpr::Case {
            whens: objs(o.arr("whens")?)
                .map(|w| {
                    let w = &Keyed::of(w?);
                    let value = When {
                        condition: read_expr(w.obj("condition")?)?,
                        then: read_expr(w.obj("then")?)?,
                    };
                    w.all_read()?;
                    Ok(value)
                })
                .collect::<Result<_, Error>>()?,
            otherwise: expr_or_null(o, "otherwise")?.map(Box::new),
            reason: Reason::of(o.str("reason")?)?,
            r#type,
        },
        "exists" => SqlExpr::Exists {
            subquery: subquery(o, "subquery")?,
            r#type,
        },
        "inSubquery" => SqlExpr::InSubquery {
            value: boxed(o, "value")?,
            subquery: subquery(o, "subquery")?,
            r#type,
        },
        "checkedDefects" => SqlExpr::CheckedDefects {
            own: boxed(o, "own")?,
            hoists: objs(o.arr("hoists")?)
                .map(|h| {
                    let h = &Keyed::of(h?);
                    let value = Hoist {
                        path: strings(h.arr("path")?)?,
                        envelope: read_expr(h.obj("envelope")?)?,
                        to_many: h.bool("toMany")?,
                    };
                    h.all_read()?;
                    Ok(value)
                })
                .collect::<Result<_, Error>>()?,
            r#type,
        },
        "checkedChildValue" => SqlExpr::CheckedChildValue {
            envelope: boxed(o, "envelope")?,
            to_many: o.bool("toMany")?,
            r#type,
        },
        "quantified" => SqlExpr::Quantified {
            value: boxed(o, "value")?,
            comparison: named(SqlFn::from_name, o.str("comparison")?, "function")?,
            quantifier: named(Quantifier::from_name, o.str("quantifier")?, "quantifier")?,
            subquery: subquery(o, "subquery")?,
            r#type,
        },
        "scalarSubquery" => SqlExpr::ScalarSubquery {
            subquery: subquery(o, "subquery")?,
            r#type,
        },
        "checkedOne" => SqlExpr::CheckedOne {
            list: boxed(o, "list")?,
            scalar_carrier: o.bool("scalarCarrier")?,
            at_least_only: o.bool("atLeastOnly")?,
            stated_size: stated_size(o)?,
            r#type,
        },
        "compactList" => SqlExpr::CompactList {
            list: boxed(o, "list")?,
            r#type,
        },
        "jsonObject" => SqlExpr::JsonObject {
            kv: exprs(o.arr("kv")?)?,
            r#type,
        },
        "jsonArray" => SqlExpr::JsonArray {
            elements: exprs(o.arr("elements")?)?,
            r#type,
        },
        "jsonArrayAgg" => SqlExpr::JsonArrayAgg {
            value: boxed(o, "value")?,
            // main's `readSortKeys` since `e1ec68ff6f` (stage R, T13): the ordinary sort keys, no `{expr, desc}`
            order_keys: sort_keys(o.arr("orderKeys")?)?,
            r#type,
        },
        "windowCall" => SqlExpr::WindowCall {
            r#fn: Box::new(read_agg(o.obj("fn")?)?),
            partition_by: exprs(o.arr("partitionBy")?)?,
            order_by: sort_keys(o.arr("orderBy")?)?,
            frame: o.obj_or_null("frame")?.map(frame).transpose()?,
            r#type,
        },
        "lambda" => SqlExpr::Lambda(Lambda {
            params: strings(o.arr("params")?)?,
            body: boxed(o, "body")?,
            r#type,
        }),
        "cast" => SqlExpr::Cast {
            value: boxed(o, "value")?,
            target: read_type(o.obj("target")?)?,
            reason: Reason::of(o.str("reason")?)?,
            r#type,
        },
        "foldCall" => SqlExpr::FoldCall {
            source: boxed(o, "source")?,
            lambda: match read_expr(o.obj("lambda")?)? {
                SqlExpr::Lambda(l) => l,
                _ => return Err(Error("a fold's lambda is not a lambda".to_owned())),
            },
            init: boxed(o, "init")?,
            acc_is_list: o.bool("accIsList")?,
            homogeneous: o.bool("homogeneous")?,
            r#type,
        },
        "reducer" => SqlExpr::Reducer(reducer(o, r#type)?),
        other => return Err(unknown_tag("expression", other)),
    };
    o.all_read()?;
    Ok(value)
}

/// A raise's `among` (main's `SqlExpr.RaiseText.among` at e1ec68ff6f; stage R, step R3): what an operand is one of,
/// by the operand's place, as MirJson's writer writes it -- `[{"operand": n, "texts": [..]}]`, only when there is
/// one -- and as Java's record holds it: sorted by place (a `TreeMap`), a place written twice its last.
///
/// MAIN'S OWN READER DOES NOT READ IT (`MirJson.readExpr`'s `raiseText` arm at e1ec68ff6f builds the two-component
/// raise): a plan main reads back has lost it. The seam's reader is not that one -- it stands where main's renderer
/// takes the tree in memory, `among` and all -- so it is read here, and an operand's place that is none of the
/// raise's is refused as Java's renderer would meet it (`operands.get(place)`).
fn among(o: &Keyed) -> Result<std::collections::BTreeMap<i32, Vec<String>>, Error> {
    let mut among = std::collections::BTreeMap::new();
    let Some(written) = o.get_or_null("among") else {
        return Ok(among);
    };
    for a in objs(written.as_arr()?) {
        let a = &Keyed::of(a?);
        let operand = int(a, "operand")?;
        let texts = strings(a.arr("texts")?)?;
        a.all_read()?;
        among.insert(operand, texts);
    }
    Ok(among)
}

/// Java's `getOr("statedSize", null) instanceof Json.Num n ? Integer.valueOf(Math.toIntExact(n.longValue())) : null`
/// (main's, merged 2026-11-30): a number the int it is, anything else none.
fn stated_size(o: &Keyed) -> Result<Option<i32>, Error> {
    match o.get("statedSize") {
        Some(Node::Num(_)) => int(o, "statedSize").map(Some),
        _ => Ok(None),
    }
}

fn plan_param(o: &Keyed, r#type: TypeFact) -> Result<SqlExpr, Error> {
    // a frozen plan's two keys that main's reader reads nothing of and no writer of main's writes any more (the
    // header's list): known by name, and not read
    o.unread("enumMapFn");
    o.unread("byValue");
    Ok(SqlExpr::PlanParam {
        name: string(o, "name")?,
        value_type: named(ParamValueType::from_name, o.str("kind")?, "parameter kind")?,
        optional: o.bool("optional")?,
        r#type,
        declared: o
            .str_or_null("declared")?
            .map(|d| named(DeclaredKind::from_name, d, "declared kind"))
            .transpose()?,
    })
}

fn struct_lit_fields(a: &[Node]) -> Result<Vec<StructLitField>, Error> {
    objs(a)
        .map(|f| {
            let f = &Keyed::of(f?);
            let value = StructLitField {
                name: string(f, "name")?,
                value: read_expr(f.obj("value")?)?,
                declared: f.obj_or_null("declared")?.map(read_type).transpose()?,
            };
            f.all_read()?;
            Ok(value)
        })
        .collect()
}

fn frame(f: &Obj) -> Result<Frame, Error> {
    let f = &Keyed::of(f);
    let value = Frame {
        kind: named(FrameKind::from_name, f.str("kind")?, "frame kind")?,
        from: bound(f.obj("from")?)?,
        to: bound(f.obj("to")?)?,
        // Java's `getBoolOr("checked", false)`: a renderer's mark, written only when set
        checked: match f.get_or_null("checked") {
            None => false,
            Some(_) => f.bool("checked")?,
        },
    };
    f.all_read()?;
    Ok(value)
}

fn reducer(o: &Keyed, r#type: TypeFact) -> Result<Reducer, Error> {
    Ok(Reducer {
        r#fn: named(AggFn::from_name, o.str("fn")?, "aggregate")?,
        args: exprs(o.arr("args")?)?,
        distinct: o.bool("distinct")?,
        order_by: sort_keys(o.arr("orderBy")?)?,
        r#type,
    })
}

/// Java's `readAgg`.
pub fn read_agg(o: &Obj) -> Result<SqlAgg, Error> {
    let o = &Keyed::of(o);
    let r#fn = || named(AggFn::from_name, o.str("fn")?, "aggregate");
    let value = match tag(o)? {
        "reducer" => SqlAgg::Reducer(reducer(o, read_fact(o.obj("type")?)?)?),
        "rankingFn" => SqlAgg::RankingFn {
            r#fn: r#fn()?,
            args: exprs(o.arr("args")?)?.into(),
        },
        "valueFn" => SqlAgg::ValueFn {
            r#fn: r#fn()?,
            args: exprs(o.arr("args")?)?.into(),
        },
        other => return Err(unknown_tag("aggregate", other)),
    };
    o.all_read()?;
    Ok(value)
}

fn bound(o: &Obj) -> Result<Bound, Error> {
    let o = &Keyed::of(o);
    let value = match tag(o)? {
        "unboundedPreceding" => Bound::UnboundedPreceding,
        "preceding" => Bound::Preceding { offset: number(o)? },
        "currentRow" => Bound::CurrentRow,
        "following" => Bound::Following { offset: number(o)? },
        "unboundedFollowing" => Bound::UnboundedFollowing,
        "intervalPreceding" => Bound::IntervalPreceding {
            n: o.i64("n")?,
            unit: string(o, "unit")?,
        },
        "intervalFollowing" => Bound::IntervalFollowing {
            n: o.i64("n")?,
            unit: string(o, "unit")?,
        },
        "computedPreceding" => Bound::ComputedPreceding {
            offset: boxed(o, "offset")?,
        },
        "computedFollowing" => Bound::ComputedFollowing {
            offset: boxed(o, "offset")?,
        },
        other => return Err(unknown_tag("window bound", other)),
    };
    o.all_read()?;
    Ok(value)
}

/// Java's `readNumber` and `Offset.of`: a bound's number, its text `n` read as its class `numberClass`, then the
/// offset it is -- a `Long` or an `Integer` an integer offset.
fn number(o: &Keyed) -> Result<Offset, Error> {
    let n = o.str("n")?;
    let bad = || Error(format!("not a window bound number: '{n}'"));
    Ok(match o.str("numberClass")? {
        "Long" => Offset::Int(n.parse().map_err(|_| bad())?),
        "Integer" => Offset::Int(i64::from(n.parse::<i32>().map_err(|_| bad())?)),
        "Double" => Offset::Float(Double::parse(n)?),
        "BigDecimal" => Offset::Dec(BigDecimal::parse(n)?),
        other => return Err(unknown("window bound number class", other)),
    })
}

/// Java's `readType`; and, where a type table is open on this thread ([`crate::TypeTable`]), a reference to one of
/// its entries is that entry's type, shared.
pub fn read_type(o: &Obj) -> Result<SqlType, Error> {
    // the seam's own tag: an entry of the open table (with none open, a tag MirJson does not know: refused below)
    if let Some(referred) = crate::table::referred(o) {
        return referred;
    }
    let o = &Keyed::of(o);
    let value = match tag(o)? {
        "scalar" => SqlType::Scalar(named(Scalar::from_name, o.str("name")?, "scalar type")?),
        "decimal" => SqlType::Decimal {
            precision: int(o, "precision")?,
            scale: int(o, "scale")?,
        },
        "array" => SqlType::Array {
            element: std::sync::Arc::new(read_type(o.obj("element")?)?),
        },
        "map" => SqlType::Map {
            key: std::sync::Arc::new(read_type(o.obj("key")?)?),
            value: std::sync::Arc::new(read_type(o.obj("value")?)?),
        },
        "struct" => SqlType::Struct {
            fields: objs(o.arr("fields")?)
                .map(|f| {
                    let f = &Keyed::of(f?);
                    let value = StructField {
                        name: string(f, "name")?,
                        r#type: read_type(f.obj("type")?)?,
                    };
                    f.all_read()?;
                    Ok(value)
                })
                .collect::<Result<_, Error>>()?,
        },
        "tagged" => SqlType::Tagged {
            slots: objs(o.arr("slots")?)
                .map(|s| {
                    let s = &Keyed::of(s?);
                    let value = TaggedSlot {
                        kind: string(s, "kind")?,
                        r#type: read_type(s.obj("type")?)?,
                    };
                    s.all_read()?;
                    Ok(value)
                })
                .collect::<Result<_, Error>>()?,
        },
        other => return Err(unknown_tag("SQL type", other)),
    };
    o.all_read()?;
    Ok(value)
}

/// Java's `readFact`.
pub fn read_fact(o: &Obj) -> Result<TypeFact, Error> {
    let o = &Keyed::of(o);
    let value = match tag(o)? {
        "typed" => TypeFact::Typed {
            r#type: read_type(o.obj("sqlType")?)?,
            nullable: o.bool("nullable")?,
        },
        "bottom" => TypeFact::Bottom,
        "raises" => TypeFact::Raises,
        "unknown" => TypeFact::Unknown,
        other => return Err(unknown_tag("type fact", other)),
    };
    o.all_read()?;
    Ok(value)
}

fn fmt(o: &Obj) -> Result<DateFmt, Error> {
    let o = &Keyed::of(o);
    let value = match tag(o)? {
        "part" => DateFmt::Part(named(DateFmtPart::from_name, o.str("part")?, "date format part")?),
        "text" => DateFmt::Text { s: string(o, "s")? },
        other => return Err(unknown_tag("date format", other)),
    };
    o.all_read()?;
    Ok(value)
}

/// Java's `readColumnType`.
pub fn read_column_type(o: &Obj) -> Result<ColumnType, Error> {
    let o = &Keyed::of(o);
    let value = match tag(o)? {
        "plain" => ColumnType::Plain {
            kind: named(ColumnKind::from_name, o.str("kind")?, "column kind")?,
        },
        "sized" => ColumnType::Sized {
            kind: string(o, "kind")?,
            size: int(o, "size")?,
        },
        "scaled" => ColumnType::Scaled {
            kind: string(o, "kind")?,
            precision: int(o, "precision")?,
            scale: int(o, "scale")?,
        },
        other => return Err(unknown_tag("column type", other)),
    };
    o.all_read()?;
    Ok(value)
}

/// Java's `readDdl`.
pub fn read_ddl(o: &Obj) -> Result<SqlDdl, Error> {
    let o = &Keyed::of(o);
    // main's CreateSchema.in at e1ec68ff6f (the catalog a schema is made in; the seam's codec writes it only when
    // set, core_rust SeamMirJson.members.java.txt): built by the landing of a batch in a catalog alone
    // (HistoryPlanner's `schemaOf`), and REFUSED under the swap with it, as a name's quoting `in` is ([`quoting`])
    if tag(o)? == "createSchema" && o.get_or_null("in").is_some() {
        return Err(refusal(
            "a schema made in a catalog beside the connection's own database (a createSchema's 'in', which only \
             the landing of a batch in a catalog builds)",
            Area::Landing,
        ));
    }
    let value = match tag(o)? {
        "createTable" => SqlDdl::CreateTable {
            schema: string_or_null(o, "schema")?,
            table: string(o, "table")?,
            quoting: quoting(o.obj("quoting")?)?,
            columns: objs(o.arr("columns")?)
                .map(|c| {
                    let c = &Keyed::of(c?);
                    let value = DdlColumn {
                        name: string(c, "name")?,
                        declared_quoted: c.bool("declaredQuoted")?,
                        r#type: read_column_type(c.obj("type")?)?,
                        not_null: c.bool("notNull")?,
                        primary_key: c.bool("primaryKey")?,
                    };
                    c.all_read()?;
                    Ok(value)
                })
                .collect::<Result<_, Error>>()?,
            temporary: o.bool("temporary")?,
            // main's CreateTable.ifNotExists (e1ec68ff6f): Java's `getBoolOr("ifNotExists", false)`, written only
            // when set
            if_not_exists: match o.get_or_null("ifNotExists") {
                None => false,
                Some(_) => o.bool("ifNotExists")?,
            },
        },
        // main's DropTable.temporary (b820ed841): Java's `getBoolOr("temporary", false)`, written only when set
        "dropTable" => SqlDdl::DropTable {
            schema: string_or_null(o, "schema")?,
            table: string(o, "table")?,
            quoting: quoting(o.obj("quoting")?)?,
            temporary: match o.get_or_null("temporary") {
                None => false,
                Some(_) => o.bool("temporary")?,
            },
        },
        // main's CreateSchema.ifNotExists (94bae0851c): Java's `getBoolOr("ifNotExists", true)`, written only when false
        "createSchema" => SqlDdl::CreateSchema {
            schema: string(o, "schema")?,
            quoted: o.bool("quoted")?,
            if_not_exists: match o.get_or_null("ifNotExists") {
                None => true,
                Some(_) => o.bool("ifNotExists")?,
            },
        },
        "dropSchema" => SqlDdl::DropSchema {
            schema: string(o, "schema")?,
            quoted: o.bool("quoted")?,
        },
        other => return Err(unknown_tag("DDL statement", other)),
    };
    o.all_read()?;
    Ok(value)
}

/// Java's `readDml`.
pub fn read_dml(o: &Obj) -> Result<SqlDml, Error> {
    let o = &Keyed::of(o);
    let schema = || string_or_null(o, "schema");
    let table = || string(o, "table");
    let name_quoting = || quoting(o.obj("quoting")?);
    let columns = || strings(o.arr("columns")?);
    let quoted_columns = || strings(o.arr("quotedColumns")?);
    let value = match tag(o)? {
        "insertValues" => SqlDml::InsertValues {
            schema: schema()?,
            table: table()?,
            quoting: name_quoting()?,
            columns: columns()?,
            quoted_columns: quoted_columns()?,
            rows: o
                .arr("rows")?
                .iter()
                .map(|r| exprs(r.as_arr()?))
                .collect::<Result<_, _>>()?,
        },
        "insertFromTable" => SqlDml::InsertFromTable {
            schema: schema()?,
            table: table()?,
            quoting: name_quoting()?,
            columns: columns()?,
            quoted_columns: quoted_columns()?,
            source: string(o, "source")?,
        },
        "loadCsv" => {
            let columns = columns()?;
            let types = objs(o.arr("types")?)
                .map(|t| read_column_type(t?))
                .collect::<Result<Vec<_>, _>>()?;
            let delimiter = one_char(o.str("delimiter")?)?;
            let quote = one_char(o.str("quote")?)?;
            let size_limit_megabytes = int(o, "sizeLimitMegabytes")?;
            // Java's `LoadCsv` constructor
            if types.len() != columns.len() {
                return Err(Error(format!(
                    "a CSV load's {} column(s) and {} declared type(s)",
                    columns.len(),
                    types.len()
                )));
            }
            if size_limit_megabytes <= 0 {
                return Err(Error(format!(
                    "a CSV load's size limit is positive: {size_limit_megabytes}"
                )));
            }
            SqlDml::LoadCsv {
                schema: schema()?,
                table: table()?,
                quoting: name_quoting()?,
                columns,
                quoted_columns: quoted_columns()?,
                types,
                delimiter,
                quote,
                size_limit_megabytes,
            }
        }
        "deleteAll" => SqlDml::DeleteAll {
            schema: schema()?,
            table: table()?,
            quoting: name_quoting()?,
        },
        "createTempTableAs" => SqlDml::CreateTempTableAs {
            table: table()?,
            query: read_query(o.obj("query")?)?,
            columns: columns()?,
            staged: o.bool("staged")?,
        },
        "createTableAs" => SqlDml::CreateTableAs {
            schema: schema()?,
            table: table()?,
            query: read_query(o.obj("query")?)?,
        },
        "insertSelect" => SqlDml::InsertSelect {
            schema: schema()?,
            table: table()?,
            quoting: name_quoting()?,
            columns: columns()?,
            quoted_columns: quoted_columns()?,
            query: read_query(o.obj("query")?)?,
        },
        "update" => SqlDml::Update {
            schema: schema()?,
            table: table()?,
            quoting: name_quoting()?,
            alias: string(o, "alias")?,
            stored_types: stored_types(o.obj("storedTypes")?)?,
            assignments: objs(o.arr("assignments")?)
                .map(|a| {
                    let a = &Keyed::of(a?);
                    let value = Assignment {
                        column: string(a, "column")?,
                        quoted: a.bool("quoted")?,
                        value: read_expr(a.obj("value")?)?,
                    };
                    a.all_read()?;
                    Ok(value)
                })
                .collect::<Result<_, Error>>()?,
            r#where: expr_or_null(o, "where")?,
        },
        "deleteWhere" => SqlDml::DeleteWhere {
            schema: schema()?,
            table: table()?,
            quoting: name_quoting()?,
            alias: string(o, "alias")?,
            stored_types: stored_types(o.obj("storedTypes")?)?,
            r#where: expr_or_null(o, "where")?,
        },
        "merge" => SqlDml::Merge {
            schema: schema()?,
            table: table()?,
            quoting: name_quoting()?,
            columns: columns()?,
            quoted_columns: quoted_columns()?,
            keys: strings(o.arr("keys")?)?,
            query: read_query(o.obj("query")?)?,
            alias: string(o, "alias")?,
            source_alias: string(o, "sourceAlias")?,
        },
        other => return Err(unknown_tag("DML statement", other)),
    };
    o.all_read()?;
    Ok(value)
}

/// Java's `oneChar`: a format character written as a one-character string -- one UTF-16 unit, as Java's `length()`
/// counts.
fn one_char(s: &str) -> Result<char, Error> {
    let mut chars = s.chars();
    match (chars.next(), chars.next()) {
        (Some(c), None) if c.len_utf16() == 1 => Ok(c),
        _ => Err(Error(format!("not one character: '{s}'"))),
    }
}
