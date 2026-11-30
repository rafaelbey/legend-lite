// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The PORTABLE form of `SAME_IN_ORDER` and `SAME_IN_ANY_ORDER` (Java's `SameValuesForm`, main's item 3's S4 at
//! `8d6bc27c5`, merged 2026-11-30): two sides' typed rows -- each its values, one column (`__o`) or a grid row's cells,
//! and `__rn`, its place in its side's order -- the same rows, as one Boolean select every database runs: in order,
//! the same count and every place's two rows alike, column by column `IS NOT DISTINCT FROM`; in any order, no row whose
//! signed count differs (one signed `UNION ALL` grouped by every value column). The two sides' value columns pair by
//! position. A dialect whose database compares lists itself writes its own form instead; this is the base renderer's
//! ([`crate::ansi::same_values`]).

use crate::build;
use crate::refusal::{Refusal, arg};
use crate::typing::query_outputs;
use lite_sql::{
    AggFn, Cte, JoinKind, NameQuoting, OutputCol, Projection, Scalar, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource,
    SqlType,
};

const O: &str = "__o";
const RN: &str = "__rn";
const K: &str = "__k";
const SAME: &str = "__same";

fn column(table: &str, outs: &[OutputCol], name: &str) -> SqlExpr {
    SqlExpr::Column(build::column_in(Some(table), outs, name))
}

fn bigint_out(name: &str) -> OutputCol {
    build::output_col(name, SqlType::Scalar(Scalar::Bigint), false)
}

fn projection(e: SqlExpr, name: &str, out: OutputCol) -> Result<Projection, Refusal> {
    build::projection(e, Some(name.to_owned()), Some(out))
}

fn select(ps: Vec<Projection>, from: SqlSource, outputs: Vec<OutputCol>) -> Result<SqlSelect, Refusal> {
    build::select_of(ps, from, outputs)
}

fn count(args: Vec<SqlExpr>) -> SqlExpr {
    SqlExpr::Reducer(build::reducer(AggFn::Count, args, false, Vec::new()))
}

/// Java's `boundOnce`: [`of`] with each side's rows BOUND ONCE -- rows that are a query of their own named in a WITH
/// and read by name; rows that already read a named table read as they are.
pub fn bound_once(e_rows: SqlQuery, a_rows: SqlQuery, ordered: bool) -> Result<SqlQuery, Refusal> {
    if named(&e_rows) && named(&a_rows) {
        return of(e_rows, a_rows, ordered);
    }
    let e_read = read("__se", &e_rows)?;
    let a_read = read("__sa", &a_rows)?;
    let body = of(e_read, a_read, ordered)?;
    build::prepend(
        vec![
            Cte {
                name: "__se".to_owned(),
                query: e_rows,
                materialized: false,
            },
            Cte {
                name: "__sa".to_owned(),
                query: a_rows,
                materialized: false,
            },
        ],
        body,
        false,
    )
}

/// Java's `named`: whether `rows` only reads a table by its name.
fn named(rows: &SqlQuery) -> bool {
    matches!(rows, SqlQuery::Select(s) if matches!(s.from, SqlSource::Table { .. }) && s.r#where.is_none())
}

/// Java's `read`: the rows of the named table `cte`, which holds `rows`, read back column by column.
fn read(cte: &str, rows: &SqlQuery) -> Result<SqlQuery, Refusal> {
    let outs = query_outputs(rows).to_vec();
    let mut ps = Vec::with_capacity(outs.len());
    for o in &outs {
        ps.push(projection(column(cte, &outs, &o.name), &o.name, o.clone())?);
    }
    let from = SqlSource::Table {
        name: cte.to_owned(),
        alias: cte.to_owned(),
        outputs: outs.clone(),
        call: false,
        stored_types: Vec::new(),
        quoting: NameQuoting::default(),
    };
    Ok(build::query(select(ps, from, outs)?))
}

/// Java's `of`: the Boolean select comparing `e_rows` and `a_rows`. A value column holding a list or a map is refused
/// by name: this form compares scalar columns.
pub fn of(e_rows: SqlQuery, a_rows: SqlQuery, ordered: bool) -> Result<SqlQuery, Refusal> {
    for c in values(&e_rows) {
        if matches!(c.r#type, SqlType::Array { .. } | SqlType::Map { .. }) {
            return Err(Refusal::capability(
                "a comparison of lists or maps of values (a query's ==, an assert's) has no typed form on a database \
                 that carries them as JSON: refused",
            ));
        }
    }
    if ordered {
        in_order(e_rows, a_rows)
    } else {
        any_order(e_rows, a_rows)
    }
}

fn in_order(e_rows: SqlQuery, a_rows: SqlQuery) -> Result<SqlQuery, Refusal> {
    let ce = counted(&e_rows)?;
    let ca = counted(&a_rows)?;
    let e_outs = query_outputs(&e_rows).to_vec();
    let a_outs = query_outputs(&a_rows).to_vec();
    let ev = values(&e_rows);
    let av = values(&a_rows);
    let mut on = build::call(SqlFn::Equal, vec![column("x", &e_outs, RN), column("y", &a_outs, RN)]);
    for (i, e) in ev.iter().enumerate() {
        let a = av.get(i).ok_or_else(|| Refusal {
            class: Refusal::INDEX_OUT_OF_BOUNDS,
            message: format!("Index {i} out of bounds for length {}", av.len()),
        })?;
        on = build::call(
            SqlFn::And,
            vec![
                on,
                build::call(
                    SqlFn::NullSafeEqual,
                    vec![column("x", &e_outs, &e.name), column("y", &a_outs, &a.name)],
                ),
            ],
        );
    }
    let pairs = build::join(
        build::subselect(e_rows, "x", None),
        build::subselect(a_rows, "y", None),
        JoinKind::Inner,
        Some(on),
    )?;
    let k_out = bigint_out(K);
    let cm = select(
        vec![projection(count(vec![column("x", &e_outs, RN)]), K, k_out.clone())?],
        pairs,
        vec![k_out],
    )?;
    let ce_outs = query_outputs(&ce).to_vec();
    let ca_outs = query_outputs(&ca).to_vec();
    let k_e = column("ce", &ce_outs, K);
    let same = build::call(
        SqlFn::And,
        vec![
            build::call(SqlFn::Equal, vec![k_e.clone(), column("ca", &ca_outs, K)]),
            build::call(SqlFn::Equal, vec![column("cm", &cm.outputs, K), k_e]),
        ],
    );
    let s_out = build::output_col(SAME, SqlType::Scalar(Scalar::Boolean), false);
    let from = cross(
        cross(build::subselect(ce, "ce", None), build::subselect(ca, "ca", None))?,
        build::subselect(build::query(cm), "cm", None),
    )?;
    Ok(build::query(select(
        vec![projection(same, SAME, s_out.clone())?],
        from,
        vec![s_out],
    )?))
}

fn any_order(e_rows: SqlQuery, a_rows: SqlQuery) -> Result<SqlQuery, Refusal> {
    let ev = values(&e_rows);
    let mut u_outs = Vec::with_capacity(ev.len() + 1);
    for (i, e) in ev.iter().enumerate() {
        let name = if ev.len() == 1 { O.to_owned() } else { format!("{O}{i}") };
        u_outs.push(build::output_col(&name, e.r#type.clone(), true));
    }
    u_outs.push(bigint_out("__g"));
    let u = build::union(
        vec![
            build::query(signed(e_rows, 1, &u_outs)?),
            build::query(signed(a_rows, -1, &u_outs)?),
        ],
        true,
        u_outs.clone(),
    )?;
    let by: Vec<SqlExpr> = (0..ev.len()).map(|i| column("u", &u_outs, &u_outs[i].name)).collect();
    let first = by.first().cloned().ok_or_else(|| Refusal {
        class: Refusal::INDEX_OUT_OF_BOUNDS,
        message: "Index 0 out of bounds for length 0".to_owned(),
    })?;
    let having = build::call(
        SqlFn::NotEqual,
        vec![
            SqlExpr::Reducer(build::reducer(
                AggFn::Sum,
                vec![column("u", &u_outs, "__g")],
                false,
                Vec::new(),
            )),
            build::int_lit(0),
        ],
    );
    let differing = build::select(SqlSelect {
        projections: vec![projection(first, &u_outs[0].name, u_outs[0].clone())?],
        distinct: false,
        from: build::subselect(SqlQuery::Union(u), "u", None),
        r#where: None,
        group_by: by,
        having: Some(having),
        qualify: None,
        order_by: Vec::new(),
        limit: None,
        offset: None,
        outputs: vec![u_outs[0].clone()],
    })?;
    let k_out = bigint_out(K);
    let d = select(
        vec![projection(count(Vec::new()), K, k_out.clone())?],
        build::subselect(build::query(differing), "h", None),
        vec![k_out],
    )?;
    let s_out = build::output_col(SAME, SqlType::Scalar(Scalar::Boolean), false);
    let same = build::call(SqlFn::Equal, vec![column("d", &d.outputs, K), build::int_lit(0)]);
    Ok(build::query(select(
        vec![projection(same, SAME, s_out.clone())?],
        build::subselect(build::query(d), "d", None),
        vec![s_out],
    )?))
}

/// Java's `values`: a side's value columns, every column but its place (`__rn`), in order.
fn values(rows: &SqlQuery) -> Vec<OutputCol> {
    query_outputs(rows).iter().filter(|o| o.name != RN).cloned().collect()
}

/// Java's `signed`: a side's rows each with its sign, `+1` for the expected's, `-1` for the actual's.
fn signed(rows: SqlQuery, sign: i64, outs: &[OutputCol]) -> Result<SqlSelect, Refusal> {
    let v = values(&rows);
    let row_outs = query_outputs(&rows).to_vec();
    let mut ps = Vec::with_capacity(v.len() + 1);
    for (i, c) in v.iter().enumerate() {
        let out = arg_out(outs, i)?;
        ps.push(projection(column("s", &row_outs, &c.name), &out.name, out.clone())?);
    }
    let g = arg_out(outs, v.len())?;
    ps.push(projection(build::int_lit(sign), "__g", g.clone())?);
    select(ps, build::subselect(rows, "s", None), outs.to_vec())
}

fn arg_out(outs: &[OutputCol], i: usize) -> Result<&OutputCol, Refusal> {
    outs.get(i).ok_or_else(|| Refusal {
        class: Refusal::INDEX_OUT_OF_BOUNDS,
        message: format!("Index {i} out of bounds for length {}", outs.len()),
    })
}

/// Java's `counted`: a side's count of values.
fn counted(rows: &SqlQuery) -> Result<SqlQuery, Refusal> {
    let k_out = bigint_out(K);
    let outs = query_outputs(rows).to_vec();
    Ok(build::query(select(
        vec![projection(count(vec![column("c", &outs, RN)]), K, k_out.clone())?],
        build::subselect(rows.clone(), "c", None),
        vec![k_out],
    )?))
}

fn cross(l: SqlSource, r: SqlSource) -> Result<SqlSource, Refusal> {
    build::join(l, r, JoinKind::Cross, None)
}

/// Java's `refuseExactNumbersOfTwoScales`: an equality of two lists of exact numbers written at two scales, on a
/// database that carries a list as its JSON text, refused by name (register S139).
pub fn refuse_exact_numbers_of_two_scales(operands: &[SqlExpr]) -> Result<(), Refusal> {
    if operands.len() != 2 {
        return Ok(());
    }
    let left = text_scale(arg(operands, 0)?.r#type());
    let right = text_scale(arg(operands, 1)?.r#type());
    if let (Some(l), Some(r)) = (left, right)
        && l != r
    {
        return Err(Refusal::capability(format!(
            "a comparison of two lists of exact numbers written at two scales ({l} and {r} decimal places) has no \
             typed form on a database that carries a list as JSON text, where it would compare the two texts: refused \
             -- compare their elements, or convert both sides' values to one type (toFloat())"
        )));
    }
    Ok(())
}

/// Java's `textScale`: the decimal places a list's exact numbers are written with in its JSON text, by the type it
/// states -- a Decimal's scale, none for a whole number; none for anything else.
fn text_scale(fact: &lite_sql::TypeFact) -> Option<i32> {
    let lite_sql::TypeFact::Typed {
        r#type: SqlType::Array { element },
        ..
    } = fact
    else {
        return None;
    };
    let mut of = element.as_ref();
    while let SqlType::Array { element } = of {
        of = element.as_ref();
    }
    match of {
        SqlType::Decimal { scale, .. } => Some(*scale),
        SqlType::Scalar(Scalar::Integer | Scalar::Bigint | Scalar::Hugeint) => Some(0),
        _ => None,
    }
}
