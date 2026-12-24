// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! A relation the statement reads more than once, written back where each read stands (Java's
//! `SharedRelationsInPlace`, main's `4c3a2cfbe`, 2026-11-04; merged 2026-11-23): the lowering writes it once, a common
//! table expression `__let<n>` (`SqlWith::SHARED_PREFIX`) at the statement's head that each read names. This pass is
//! for a statement that cannot hold it there: MongoDB's pipeline has no common table expressions, and the database
//! judge composes a side into a verdict of its own (the seam's `sharedRelationsInPlace`, Java's
//! `BodyDriver.planValue`). Such an expression is a derived table at each read, each copy's aliases prefixed
//! ([`AliasPrefix`], Java's `com.legend.sql.AliasPrefix`): a statement's aliases are unique. An expression read by
//! another written in place is written in place inside it first, in the WITH's order.

use crate::build;
use crate::refusal::Refusal;
use crate::rewriter::{Rw, SqlRewriter, rewrite};
use lite_sql::{Cte, SqlExpr, SqlQuery, SqlSource, SqlWith};
use std::collections::HashMap;

/// Every source alias of a query, and every reference to one, under a prefix (Java's `com.legend.sql.AliasPrefix`):
/// the statement-wide alias uniqueness the renderers rely on, when one plan's query is fused into another statement.
pub struct AliasPrefix {
    prefix: String,
}

impl AliasPrefix {
    /// Java's `AliasPrefix.apply(prefix, q)`.
    pub fn apply(prefix: &str, q: SqlQuery) -> Result<SqlQuery, Refusal> {
        AliasPrefix {
            prefix: prefix.to_owned(),
        }
        .rewrite_root(q)
    }

    fn p(&self, alias: &str) -> String {
        format!("{}{alias}", self.prefix)
    }
}

impl SqlRewriter for AliasPrefix {
    fn name(&self) -> &'static str {
        "AliasPrefix"
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, Refusal> {
        crate::rewriter::source_owned(s, |s| {
            let renamed = match s {
                // no alias of its own; a join's children renamed
                SqlSource::Dual | SqlSource::Join { .. } => return Ok(Rw::Same(s)),
                SqlSource::Table {
                    name,
                    alias,
                    outputs,
                    call,
                    stored_types,
                    quoting,
                } => SqlSource::Table {
                    name,
                    alias: self.p(&alias),
                    outputs,
                    call,
                    stored_types,
                    quoting,
                },
                SqlSource::Cte { name, alias, outputs } => SqlSource::Cte {
                    name,
                    alias: self.p(&alias),
                    outputs,
                },
                SqlSource::SourceUrl(mut u) => {
                    u.alias = self.p(&u.alias);
                    SqlSource::SourceUrl(u)
                }
                SqlSource::RawSql {
                    sql,
                    alias,
                    outputs,
                    written_for,
                } => SqlSource::RawSql {
                    sql,
                    alias: self.p(&alias),
                    outputs,
                    written_for,
                },
                SqlSource::GridReport {
                    grid,
                    part,
                    alias,
                    outputs,
                } => SqlSource::GridReport {
                    grid,
                    part,
                    alias: self.p(&alias),
                    outputs,
                },
                SqlSource::Catalog {
                    grid,
                    schema_pattern,
                    table_pattern,
                    column_pattern,
                    alias,
                    outputs,
                } => SqlSource::Catalog {
                    grid,
                    schema_pattern,
                    table_pattern,
                    column_pattern,
                    alias: self.p(&alias),
                    outputs,
                },
                SqlSource::Subselect {
                    inner,
                    alias,
                    frame_name,
                } => SqlSource::Subselect {
                    inner,
                    alias: self.p(&alias),
                    frame_name,
                },
                SqlSource::Values {
                    rows,
                    columns,
                    alias,
                    outputs,
                    payload,
                } => SqlSource::Values {
                    rows,
                    columns,
                    alias: self.p(&alias),
                    outputs,
                    payload,
                },
                // main's #179 (merged 2026-12-16 at `5947f98e7b`)
                SqlSource::ListElements(mut le) => {
                    le.alias = self.p(&le.alias);
                    SqlSource::ListElements(le)
                }
                SqlSource::Pivot {
                    source,
                    on,
                    r#in,
                    named,
                    usings,
                    alias,
                    outputs,
                } => SqlSource::Pivot {
                    source,
                    on,
                    r#in,
                    named,
                    usings,
                    alias: self.p(&alias),
                    outputs,
                },
            };
            Ok(Rw::New(renamed))
        })
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        crate::rewriter::expr_owned(e, |e| {
            Ok(match e {
                SqlExpr::Column(mut c) if c.table.is_some() => {
                    c.table = c.table.as_deref().map(|t| self.p(t));
                    Rw::New(SqlExpr::Column(c))
                }
                SqlExpr::Star { table: Some(t), .. } => Rw::New(build::star(Some(&self.p(&t)))),
                SqlExpr::RowOrder { table: Some(t), .. } => Rw::New(build::row_order(Some(self.p(&t)))),
                other => Rw::Same(other),
            })
        })
    }
}

/// Every shared relation written in place (Java's `SharedRelationsInPlace.all()`): a database with no common table
/// expressions (MongoDB's pipeline); and a statement the database judge composes into a verdict of its own.
#[derive(Debug, Default)]
pub struct SharedRelationsInPlace {
    copies: usize,
}

impl SharedRelationsInPlace {
    /// Java's `SharedRelationsInPlace.all()`.
    pub fn all() -> SharedRelationsInPlace {
        SharedRelationsInPlace::default()
    }

    /// `q` with each read of an expression in `in_place` its query, a derived table under the read's alias, the copy's
    /// own aliases prefixed.
    fn substituted(&mut self, q: SqlQuery, in_place: &HashMap<String, SqlQuery>) -> Result<SqlQuery, Refusal> {
        if in_place.is_empty() {
            return Ok(q);
        }
        let mut reads = Reads {
            in_place,
            copies: &mut self.copies,
        };
        Ok(rewrite(&mut reads, q)?.into_inner())
    }
}

/// The anonymous rewriter of Java's `substituted`: each read of an expression written in place.
struct Reads<'a> {
    in_place: &'a HashMap<String, SqlQuery>,
    copies: &'a mut usize,
}

impl SqlRewriter for Reads<'_> {
    fn name(&self) -> &'static str {
        "SqlRewriter"
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, Refusal> {
        // any source but a CTE reference is handed back
        if !matches!(s, SqlSource::Cte { .. }) {
            return Ok(false);
        }
        crate::rewriter::source_owned(s, |s| {
            if let SqlSource::Cte { name, alias, .. } = &s
                && let Some(query) = self.in_place.get(name)
            {
                let prefix = format!("s{}_", *self.copies);
                *self.copies += 1;
                let copy = AliasPrefix::apply(&prefix, query.clone())?;
                return Ok(Rw::New(build::subselect(copy, alias, None)));
            }
            Ok(Rw::Same(s))
        })
    }
}

impl SqlRewriter for SharedRelationsInPlace {
    fn name(&self) -> &'static str {
        "SharedRelationsInPlace"
    }

    /// The pre-scan's proof: the one hook, `with`, is handed a WITH alone; the root is the plain walk.
    fn scope(&self) -> crate::kinds::Scope {
        crate::kinds::Scope::Walk(crate::kinds::Kinds::shapes(crate::kinds::Kinds::WITH))
    }

    /// Every WITH, at any depth, after its parts are rewritten.
    fn with(&mut self, w: &mut SqlQuery) -> Result<bool, Refusal> {
        crate::rewriter::with_owned(w, |w| {
            if !w.ctes.iter().any(|c| c.name.starts_with(SqlWith::SHARED_PREFIX)) {
                return Ok(Rw::Same(SqlQuery::With(w)));
            }
            let mut in_place: HashMap<String, SqlQuery> = HashMap::new();
            let mut kept = Vec::new();
            for c in w.ctes {
                let query = self.substituted(c.query, &in_place)?;
                if c.name.starts_with(SqlWith::SHARED_PREFIX) {
                    in_place.insert(c.name, query);
                } else {
                    kept.push(Cte {
                        name: c.name,
                        query,
                        materialized: c.materialized,
                    });
                }
            }
            let body = self.substituted(*w.body, &in_place)?;
            Ok(Rw::New(if kept.is_empty() {
                body
            } else {
                SqlQuery::With(build::with(kept, body, w.recursive)?)
            }))
        })
    }
}
