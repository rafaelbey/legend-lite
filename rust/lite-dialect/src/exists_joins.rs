// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `com.legend.sql.ExistsJoins` (main's edge audit J19, `d249130094`, merged 2026-11-30 at `8d6bc27c5`): the
//! engine's second EXISTS emission as a rewrite of the MIR into the MIR. A WHERE-level `[NOT] EXISTS` whose subquery
//! predicate is fully local to its navigated sources -- every outer reference an equality correlation key -- is
//! `LEFT JOIN (SELECT DISTINCT <keys> FROM <inner> WHERE <local>) ON <outer=key...> ... WHERE <key> IS [NOT] NULL`;
//! anything non-local, or any shape beyond a plain filtered select, keeps the correlated EXISTS. A dialect that cannot
//! correlate an EXISTS decomposes it at render (ClickHouse's `UncorrelatableExistsAsJoins`).

use crate::build;
use crate::refusal::Refusal;
use crate::typing::{source_alias, source_outputs};
use lite_sql::{JoinKind, OutputCol, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource};

/// Java's `SqlSource.Subselect.EXISTS_KEYS_FRAME`: the DISTINCT-key subselect's frame marker.
pub const EXISTS_KEYS_FRAME: &str = "existsKeys";

/// Java's `ExistsJoins.rewrite`: every qualifying WHERE conjunct of `outer` rewritten (`which` chooses the EXISTS
/// conjuncts; `alias` names each key subselect; `keys_where` writes its WHERE from the local conjuncts and the
/// subquery's own WHERE), or none where no conjunct qualifies (Java's `outer` unchanged).
pub fn rewrite(
    outer: &SqlSelect,
    alias: &mut dyn FnMut() -> String,
    keys_where: fn(&[SqlExpr], Option<&SqlExpr>) -> Option<SqlExpr>,
    which: &dyn Fn(&SqlExpr) -> Result<bool, Refusal>,
) -> Result<Option<SqlSelect>, Refusal> {
    let Some(r#where) = &outer.r#where else {
        return Ok(None);
    };
    let mut conjs = Vec::new();
    flatten(r#where, &mut conjs);
    let mut outer_aliases = Vec::new();
    aliases(&outer.from, &mut outer_aliases)?;
    let mut from = outer.from.clone();
    let mut keep = Vec::new();
    let mut changed = false;
    for c in conjs {
        let mut negated = false;
        let mut e = ungroup(&c);
        if let SqlExpr::Call {
            r#fn: SqlFn::Not, args, ..
        } = e
            && args.len() == 1
        {
            negated = true;
            e = ungroup(&args[0]);
        }
        let sub = match e {
            SqlExpr::Exists { subquery, .. } if which(e)? => match subquery.as_ref() {
                SqlQuery::Select(sub) if plain_shape(sub) => sub,
                _ => {
                    keep.push(c);
                    continue;
                }
            },
            _ => {
                keep.push(c);
                continue;
            }
        };
        let mut inner = Vec::new();
        aliases(&sub.from, &mut inner)?;
        let mut sub_conjs = Vec::new();
        if let Some(w) = &sub.r#where {
            flatten(w, &mut sub_conjs);
        }
        let mut corr: Vec<(lite_sql::Column, lite_sql::Column)> = Vec::new();
        let mut local = Vec::new();
        let mut eligible = true;
        for sc in sub_conjs {
            if let Some(pair) = corr_pair(ungroup(&sc), &outer_aliases, &inner) {
                corr.push(pair);
            } else if refs_outside(&sc, &inner) {
                eligible = false;
                break;
            } else {
                local.push(sc);
            }
        }
        if !eligible || corr.is_empty() {
            keep.push(c);
            continue;
        }
        // the DISTINCT key subselect: one projection per correlation's inner side, identity TABLE+NAME; a name two
        // inner tables carry gets a disambiguated output alias
        let mut projs = Vec::new();
        let mut alias_for: Vec<(String, String)> = Vec::new();
        let mut used: Vec<String> = Vec::new();
        for (_, inn) in &corr {
            let key = format!("{} {}", inn.table.as_deref().unwrap_or("null"), inn.name);
            if alias_for.iter().any(|(k, _)| *k == key) {
                continue;
            }
            let mut out_name = inn.name.clone();
            let mut k = 1;
            while used.contains(&out_name) {
                out_name = format!("{}_{k}", inn.name);
                k += 1;
            }
            used.push(out_name.clone());
            alias_for.push((key, out_name.clone()));
            let oc = output_col_of(&sub.from, inn)?;
            let out = if out_name == oc.name {
                oc
            } else {
                build::output_col(&out_name, oc.r#type.clone(), oc.nullable)
            };
            projs.push(build::projection(
                SqlExpr::Column(inn.clone()),
                (out_name != inn.name).then_some(out_name),
                Some(out),
            )?);
        }
        let keys = build::select(SqlSelect {
            projections: projs,
            distinct: true,
            from: sub.from.clone(),
            r#where: if local.is_empty() {
                None
            } else {
                keys_where(&local, sub.r#where.as_ref())
            },
            group_by: Vec::new(),
            having: None,
            qualify: None,
            order_by: Vec::new(),
            limit: None,
            offset: None,
            outputs: Vec::new(),
        })?;
        let side_alias = alias();
        let side = build::subselect(build::query(keys), &side_alias, Some(EXISTS_KEYS_FRAME.to_owned()));
        let alias_of = |c: &lite_sql::Column| -> Result<String, Refusal> {
            let key = format!("{} {}", c.table.as_deref().unwrap_or("null"), c.name);
            alias_for
                .iter()
                .find(|(k, _)| *k == key)
                .map(|(_, a)| a.clone())
                .ok_or_else(|| Refusal::null_pointer("exists key alias missing"))
        };
        let mut on = Vec::new();
        for (out, inn) in &corr {
            on.push(build::call(
                SqlFn::Equal,
                vec![
                    SqlExpr::Column(out.clone()),
                    build::derived(Some(&side_alias), &alias_of(inn)?),
                ],
            ));
        }
        from = build::join(from, side, JoinKind::Left, Some(merge_and(on)))?;
        let key = build::derived(Some(&side_alias), &alias_of(&corr[0].1)?);
        keep.push(build::call(
            if negated { SqlFn::IsNull } else { SqlFn::IsNotNull },
            vec![key],
        ));
        outer_aliases.push(side_alias);
        changed = true;
    }
    if !changed {
        return Ok(None);
    }
    let mut joined = build::with_where(build::with_from(outer.clone(), from)?, Some(merge_and(keep)))?;
    // a bare `*` stood for the OUTER sources' columns: over the join it would carry the keys too, so it names each
    // original source
    if outer.projections.is_empty() {
        let mut stars = Vec::new();
        for src in leaves(&outer.from) {
            stars.push(build::projection(build::star(Some(source_alias(src)?)), None, None)?);
        }
        joined = build::with_projections(joined, stars)?;
    }
    Ok(Some(joined))
}

/// The sources a FROM names directly, in order (through joins).
fn leaves(s: &SqlSource) -> Vec<&SqlSource> {
    match s {
        SqlSource::Join { left, right, .. } => {
            let mut out = leaves(left);
            out.extend(leaves(right));
            out
        }
        _ => vec![s],
    }
}

/// Java's `corrPair`: an `outer = inner` equality (either operand order), as (outer, inner).
fn corr_pair(e: &SqlExpr, outer: &[String], inner: &[String]) -> Option<(lite_sql::Column, lite_sql::Column)> {
    let SqlExpr::Call {
        r#fn: SqlFn::Equal,
        args,
        ..
    } = e
    else {
        return None;
    };
    let [SqlExpr::Column(a), SqlExpr::Column(b)] = args.as_slice() else {
        return None;
    };
    let is_in = |c: &lite_sql::Column, set: &[String]| c.table.as_ref().is_some_and(|t| set.contains(t));
    let (a_out, b_out, a_in, b_in) = (is_in(a, outer), is_in(b, outer), is_in(a, inner), is_in(b, inner));
    if a_out && b_in && !b_out {
        return Some((a.clone(), b.clone()));
    }
    if b_out && a_in && !a_out {
        return Some((b.clone(), a.clone()));
    }
    None
}

/// Java's `refsOutside`: whether the expression reads an alias outside `allowed` or carries a nested subquery.
fn refs_outside(e: &SqlExpr, allowed: &[String]) -> bool {
    match e {
        SqlExpr::Column(c) => c.table.as_ref().is_some_and(|t| !allowed.contains(t)),
        SqlExpr::Exists { .. } | SqlExpr::ScalarSubquery { .. } => true,
        _ => crate::typing::children(e).iter().any(|c| refs_outside(c, allowed)),
    }
}

/// Java's `encounterOrder`: a DISTINCT-key subselect's WHERE in encounter order -- its local conjuncts as they stand.
pub fn encounter_order(local: &[SqlExpr], r#where: Option<&SqlExpr>) -> Option<SqlExpr> {
    let _ = r#where;
    (!local.is_empty()).then(|| merge_and(local.to_vec()))
}

fn plain_shape(s: &SqlSelect) -> bool {
    !s.distinct
        && s.group_by.is_empty()
        && s.having.is_none()
        && s.qualify.is_none()
        && s.order_by.is_empty()
        && s.limit.is_none()
        && s.offset.is_none()
}

fn ungroup(e: &SqlExpr) -> &SqlExpr {
    match e {
        SqlExpr::Group { inner, .. } => ungroup(inner),
        _ => e,
    }
}

fn flatten(e: &SqlExpr, out: &mut Vec<SqlExpr>) {
    let u = match e {
        SqlExpr::Group { inner, .. } if matches!(inner.as_ref(), SqlExpr::Call { r#fn: SqlFn::And, .. }) => {
            inner.as_ref()
        }
        _ => e,
    };
    if let SqlExpr::Call {
        r#fn: SqlFn::And, args, ..
    } = u
    {
        for x in args {
            flatten(x, out);
        }
    } else {
        out.push(e.clone());
    }
}

fn aliases(s: &SqlSource, out: &mut Vec<String>) -> Result<(), Refusal> {
    match s {
        SqlSource::Join { left, right, .. } => {
            aliases(left, out)?;
            aliases(right, out)?;
        }
        SqlSource::Dual => {}
        _ => {
            let a = source_alias(s)?.to_owned();
            if !out.contains(&a) {
                out.push(a);
            }
        }
    }
    Ok(())
}

/// Java's `outputColOf`: the inner column's schema entry, found by alias in the source tree; refused where absent.
fn output_col_of(s: &SqlSource, c: &lite_sql::Column) -> Result<OutputCol, Refusal> {
    let mut stack = vec![s];
    while let Some(cur) = stack.pop() {
        match cur {
            SqlSource::Join { left, right, .. } => {
                stack.push(left);
                stack.push(right);
                continue;
            }
            SqlSource::Dual => continue,
            _ => {}
        }
        if Some(source_alias(cur)?) == c.table.as_deref()
            && let Some(oc) = source_outputs(cur).iter().find(|oc| oc.name == c.name)
        {
            return Ok(oc.clone());
        }
    }
    Err(Refusal::illegal_state(format!(
        "exists join-form key '{}.{}' has no schema entry in the inner source tree",
        c.table.as_deref().unwrap_or("null"),
        c.name
    )))
}

/// Java's `mergeAnd`: the conjunction of `parts`, AND chains flattened.
pub fn merge_and(parts: Vec<SqlExpr>) -> SqlExpr {
    let mut flat = Vec::new();
    for p in parts {
        flatten_and(p, &mut flat);
    }
    if flat.len() == 1 {
        flat.pop().expect("one part")
    } else {
        build::call(SqlFn::And, flat)
    }
}

fn flatten_and(e: SqlExpr, out: &mut Vec<SqlExpr>) {
    match e {
        SqlExpr::Group { inner, .. } if matches!(inner.as_ref(), SqlExpr::Call { r#fn: SqlFn::And, .. }) => {
            flatten_and(*inner, out);
        }
        SqlExpr::Call {
            r#fn: SqlFn::And, args, ..
        } => {
            for x in args {
                flatten_and(x, out);
            }
        }
        other => out.push(other),
    }
}
