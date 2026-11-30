// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE signature of a store VIEW as a relation (2026-11-12, the names follow-up: Java's
//! `compiler/element/ViewSignatures`, moved into the names layer by the owner's ruling of 2026-11-12 -- its one reader is
//! E's `LiftedViews`): the declared return type of its lifted function, read off store facts the way the engine types
//! view columns (`inferRelationalType` over `columnMappings`):
//! - a plain column carries its table column's Pure type and its NOT NULL / PRIMARY KEY multiplicity (the table lookup
//!   is the index's, include closure); a plain column of an inner VIEW carries that view's signature column
//!   (view-on-view); a column the operation reads that its database does not have (plain or nested, a join
//!   navigation's terminal once its joins resolve) is refused in the engine's words, as the engine refuses it when the
//!   database compiles (S1376, 2026-11-13, rulings 32 and 34: it was `Any[0..1]`);
//! - an aggregate column, at any arity, carries its reducer's Pure result over the argument's store type (`count`
//!   `Integer[1]`; `sum` and `average` `[1]`; `max` / `min` `[0..1]`; Integer, Float and the dates keep their type, every
//!   other number is Number);
//! - any other expression carries the engine's inferred relational type at `[0..1]`, or `Any` when the engine's own rule
//!   has none;
//! - a column the view declares PRIMARY KEY is `[1]` whatever its source.
//!
//! Ported line for line, Java's refusals included: a view chain that reads its own columns is a `ModelException`
//! (MODEL); two columns of one name are the relation type's `IllegalArgumentException`; a decimal out of range is
//! `PrecisionDecimal`'s. The views being expanded are an identity set, as Java's `IdentityHashMap` set is (step 0's
//! census, `expanding`: two equal views in two schemas are two views). A column's name is the record's, its UTF-16
//! read as UTF-8 for the type family's `&str` (a lone surrogate would not survive: none is met).

use std::sync::Arc;

use lite_base::{Alloc, IdSet};
use lite_error::{CompileKind, Phase};
use lite_model::{
    DatabaseDefinition, DatabaseDefinitionViewDefinition, DatabaseDefinitionViewDefinitionViewColumnMapping, JStr,
    RelationalOperation as Op, cat,
};
use lite_types::{Column, Family, Multiplicity, Primitive, RelationType, Type, platform};

use crate::error::Thrown;
use crate::model_index::StoreLookups;
use crate::relational_type_inference;
use crate::store_compiler;

type View = Arc<DatabaseDefinitionViewDefinition>;

/// `ViewSignatures.of(store, dbFqn, view)`: the view's signature, its types in `arena`.
pub fn of<'a, A: Alloc>(
    arena: &'a A,
    store: &dyn StoreLookups,
    db_fqn: &JStr,
    view: &View,
) -> Result<&'a RelationType<'a>, Thrown> {
    of_in(arena, store, db_fqn, view, &mut IdSet::new())
}

fn of_in<'a, A: Alloc>(
    arena: &'a A,
    store: &dyn StoreLookups,
    db_fqn: &JStr,
    view: &View,
    expanding: &mut IdSet<View>,
) -> Result<&'a RelationType<'a>, Thrown> {
    if !expanding.insert(view.clone()) {
        return Err(Thrown::model(
            Phase::Model,
            cat!(
                "view '",
                &view.name,
                "' of '",
                db_fqn,
                "' reads its own columns (cyclic view-on-view chain)"
            ),
            None,
        ));
    }
    // Java's try/finally: the view leaves the set whatever the answer
    let out = signature(arena, store, db_fqn, view, expanding);
    expanding.remove(view);
    out
}

fn signature<'a, A: Alloc>(
    arena: &'a A,
    store: &dyn StoreLookups,
    db_fqn: &JStr,
    view: &View,
    expanding: &mut IdSet<View>,
) -> Result<&'a RelationType<'a>, Thrown> {
    let db = store.find_database(Some(db_fqn)).map(|d| &**d);
    let mut columns: Vec<Column<'a>> = Vec::with_capacity(view.column_mappings.len());
    for cm in view.column_mappings.iter() {
        let c = column(arena, store, db_fqn, db, cm, expanding)?;
        columns.push(if cm.primary_key && c.multiplicity != Multiplicity::ONE {
            Column {
                name: c.name,
                r#type: c.r#type,
                multiplicity: Multiplicity::ONE,
            }
        } else {
            c
        });
    }
    // a view declaring one column name twice: refused by name (2026-11-15, the normalizer batch, item 7: the relation
    // type's raw IllegalArgumentException); the engine compiles such a view and refuses only a query reading it
    let mut names: std::collections::HashSet<&str> = std::collections::HashSet::new();
    for c in columns.iter() {
        if !names.insert(c.name) {
            return Err(Thrown::model(
                Phase::Model,
                cat!(
                    "view '",
                    &view.name,
                    "' of '",
                    db_fqn,
                    "' declares the column '",
                    c.name,
                    "' twice"
                ),
                None,
            ));
        }
    }
    RelationType::of(arena, &columns).map_err(Thrown::from_type_error)
}

fn column<'a, A: Alloc>(
    arena: &'a A,
    store: &dyn StoreLookups,
    db_fqn: &JStr,
    db: Option<&DatabaseDefinition>,
    cm: &DatabaseDefinitionViewDefinitionViewColumnMapping,
    expanding: &mut IdSet<View>,
) -> Result<Column<'a>, Thrown> {
    let name = arena.alloc_str(&cm.name.lossy());
    let expr = &cm.expression;
    // every column the operation reads exists, or the view is refused in the engine's words, as the engine refuses it
    // when the database compiles (HelperRelationalBuilder.java:160-165, :284-293); until 2026-11-13 a plain column found
    // nowhere was `Any[0..1]` and a nested one read as no type (S1376, ruling 32)
    require_columns(store, db_fqn, expr)?;
    if let Op::RelationalOperationColumnRef(cr) = expr {
        let src_db = cr.database_name.clone().unwrap_or_else(|| db_fqn.clone());
        if let Some(td) = store.find_table_definition(&src_db, &cr.table) {
            for col in td.columns.iter() {
                if col.name == cr.column {
                    return Ok(Column {
                        name,
                        r#type: store_compiler::column_type(&col.data_type)?,
                        multiplicity: if col.not_null || col.primary_key {
                            Multiplicity::ONE
                        } else {
                            Multiplicity::ZERO_ONE
                        },
                    });
                }
            }
        }
        if let Some(inner) = store.find_view(&src_db, &cr.table) {
            let inner = inner.clone();
            for ic in of_in(arena, store, &src_db, &inner, expanding)?.columns() {
                if cr.column.eq_str(ic.name) {
                    return Ok(Column {
                        name,
                        r#type: ic.r#type,
                        multiplicity: ic.multiplicity,
                    });
                }
            }
        }
        return Err(cant_find_column(&cr.column));
    }
    // an aggregate at any arity, typed as the engine's inferRelationalType types it (count BIGINT and average DOUBLE
    // whatever their arguments; sum by its first; max and min over several the safe type when one exists, else the
    // first's); until 2026-11-13 at exactly one argument only (S1376, ruling 32)
    // the name matched exactly, as the engine's map get matches it: COUNT or Sum is no aggregate, no rule; until
    // 2026-11-14 lower-cased first (S1378, the names batch, item 3, ruling 34)
    if let Op::RelationalOperationFunctionCall(fc) = expr {
        let function = String::from_utf16(&fc.name.0).unwrap_or_default();
        // a sum its rule does not type (over a VARCHAR, a BIT, a DATE) is Any as every untyped column is, never its
        // argument's type (the owner's ruling of 2026-11-17 on register row S1006, PR #102's rules, its row S501)
        let untyped_sum = function == "sum" && relational_type_inference::infer(expr, db, Some(store))?.is_none();
        match function.as_str() {
            "count" => {
                return Ok(Column {
                    name,
                    r#type: Type::Primitive(Primitive::Integer),
                    multiplicity: Multiplicity::ONE,
                });
            }
            "average" => {
                return Ok(Column {
                    name,
                    r#type: Type::Primitive(Primitive::Float),
                    multiplicity: Multiplicity::ONE,
                });
            }
            "sum" | "max" | "min" if !fc.args.is_empty() && !untyped_sum => {
                // Pure's reducer overloads: Integer and Float keep their type; every other number (Decimal, Number)
                // is Number; max / min over a date keep the date type, over anything else the generic collection
                // reducer keeps the element type
                let arg = if function == "sum" || fc.args.len() == 1 {
                    inferred(&fc.args[0], db, store)?
                } else {
                    inferred(expr, db, store)?
                };
                let numeric = matches!(arg, Type::PrecisionDecimal(_))
                    || matches!(arg, Type::Primitive(p) if p.family() == Family::Numeric);
                let out = if arg == Type::Primitive(Primitive::Integer)
                    || arg == Type::Primitive(Primitive::Float)
                    || !numeric
                {
                    arg
                } else {
                    Type::Primitive(Primitive::Number)
                };
                return Ok(Column {
                    name,
                    r#type: out,
                    multiplicity: if function == "sum" {
                        Multiplicity::ONE
                    } else {
                        Multiplicity::ZERO_ONE
                    },
                });
            }
            _ => {}
        }
    }
    Ok(Column {
        name,
        r#type: inferred(expr, db, store)?,
        multiplicity: Multiplicity::ZERO_ONE,
    })
}

/// `inferred(expr, db, store)`: the engine's inferred relational type as a Pure type; `Any` when the engine's rule has
/// none.
fn inferred(expr: &Op, db: Option<&DatabaseDefinition>, store: &dyn StoreLookups) -> Result<Type<'static>, Thrown> {
    match relational_type_inference::infer(expr, db, Some(store))? {
        None => Ok(Type::ClassType(platform::ANY)),
        Some(dt) => store_compiler::column_type(&dt),
    }
}

/// `requireColumns(store, dbFqn, op)`: every column reference of `op` (a function's arguments, a comparison's and a
/// boolean's sides, a group, a null test, an array literal, a lambda's body, a join navigation's terminal once its joins
/// resolve) names a table or view of its database and a column of it.
fn require_columns(store: &dyn StoreLookups, db_fqn: &JStr, op: &Op) -> Result<(), Thrown> {
    match op {
        Op::RelationalOperationColumnRef(cr) => {
            let src_db = cr.database_name.clone().unwrap_or_else(|| db_fqn.clone());
            if let Some(td) = store.find_table_definition(&src_db, &cr.table) {
                return if td.columns.iter().any(|c| c.name == cr.column) {
                    Ok(())
                } else {
                    Err(cant_find_column(&cr.column))
                };
            }
            if let Some(view) = store.find_view(&src_db, &cr.table) {
                return if view.column_mappings.iter().any(|c| c.name == cr.column) {
                    Ok(())
                } else {
                    Err(cant_find_column(&cr.column))
                };
            }
            // the engine's getRelation validates the schema before it looks for the table (validateSchemaExists,
            // HelperRelationalBuilder.java:348-354, called at :286): a schema neither the database nor an included one
            // declares is refused in its own words; until 2026-11-14 refused as a missing table (S1376, the names batch,
            // item 6, ruling 34)
            let schema = schema_of(&cr.table);
            Err(if schema_missing(store, &src_db, &schema) {
                cant_find_schema(&schema, &src_db)
            } else {
                cant_find_table(&cr.table, &src_db)
            })
        }
        Op::RelationalOperationFunctionCall(f) => f.args.iter().try_for_each(|a| require_columns(store, db_fqn, a)),
        Op::RelationalOperationComparison(c) => {
            require_columns(store, db_fqn, &c.left)?;
            require_columns(store, db_fqn, &c.right)
        }
        Op::RelationalOperationBooleanOp(b) => {
            require_columns(store, db_fqn, &b.left)?;
            require_columns(store, db_fqn, &b.right)
        }
        Op::RelationalOperationIsNull(n) => require_columns(store, db_fqn, &n.operand),
        Op::RelationalOperationIsNotNull(n) => require_columns(store, db_fqn, &n.operand),
        Op::RelationalOperationGroup(g) => require_columns(store, db_fqn, &g.inner),
        Op::RelationalOperationArrayLiteral(a) => a.elements.iter().try_for_each(|e| require_columns(store, db_fqn, e)),
        Op::RelationalOperationLambda(l) => require_columns(store, db_fqn, &l.body),
        // a join navigation's terminal is compiled as any other operation, after the navigation's joins (the engine's
        // HelperRelationalBuilder.java:1181-1186, :1255, :167-192, :1170-1171; a {target} column a self-join's,
        // unchecked), in the database of the navigation's last join, which the model writes relative to the navigation's
        // own: refused in the same words once every join resolves, a missing join refused first by the lift. Until
        // 2026-11-13 the terminal was not checked (S1376's join terminal, the names follow-ups, ruling 34; Java's
        // comment says more)
        Op::RelationalOperationJoinNavigation(j) => {
            let nav_db = j.database_name.clone().unwrap_or_else(|| db_fqn.clone());
            match &j.terminal {
                Some(terminal)
                    if j.chain.iter().all(|hop| {
                        store
                            .find_join(Some(hop.database_name.as_ref().unwrap_or(&nav_db)), &hop.join_name)
                            .is_some()
                    }) =>
                {
                    require_columns(store, &nav_db, terminal)
                }
                _ => Ok(()),
            }
        }
        Op::RelationalOperationTargetColumnRef(_)
        | Op::RelationalOperationLiteral(_)
        | Op::RelationalOperationLambdaParam(_) => Ok(()),
    }
}

/// The engine's `getColumn` refusal (HelperRelationalBuilder.java:160-165): the catalog's MISSING over [column, c], the
/// same words (2026-11-30, the coordinator's condition 3 under ruling 48).
fn cant_find_column(column: &JStr) -> Thrown {
    Thrown::model_kind(
        Phase::Model,
        CompileKind::Missing,
        vec![JStr::from("column"), column.clone()],
        None,
    )
}

/// The engine's `getRelation` refusal (HelperRelationalBuilder.java:284-293): the table, its schema (`default` when
/// unwritten) and the database's own name -- the port's kind MISSING_TABLE (2026-11-30, condition 3 under ruling 48).
fn cant_find_table(spelled: &JStr, db_fqn: &JStr) -> Thrown {
    let units = &spelled.0;
    let (schema, table) = match units.iter().rposition(|&u| u == u16::from(b'.')) {
        Some(dot) => (JStr::from(&units[..dot]), JStr::from(&units[dot + 1..])),
        None => (JStr::from("default"), spelled.clone()),
    };
    Thrown::model_kind(
        Phase::Model,
        CompileKind::MissingTable,
        vec![table, schema, db_name(db_fqn)],
        None,
    )
}

/// A database's own name: what follows its path's last `::`.
pub fn db_name(db_fqn: &JStr) -> JStr {
    let db = &db_fqn.0;
    match db.windows(2).rposition(|w| w == [u16::from(b':'), u16::from(b':')]) {
        Some(i) => JStr::from(&db[i + 2..]),
        None => db_fqn.clone(),
    }
}

/// A spelled relation's schema: what precedes its last dot, `default` when there is none.
fn schema_of(spelled: &JStr) -> JStr {
    let units = &spelled.0;
    match units.iter().rposition(|&u| u == u16::from(b'.')) {
        Some(dot) => JStr::from(&units[..dot]),
        None => JStr::from("default"),
    }
}

/// The engine's `validateSchemaExists` refusal (HelperRelationalBuilder.java:348-354): the database written as its own
/// name (asked of the engine, 2026-11-14, the names batch): the port's kind MISSING_SCHEMA (2026-11-30, condition 3).
fn cant_find_schema(schema: &JStr, db_fqn: &JStr) -> Thrown {
    Thrown::model_kind(
        Phase::Model,
        CompileKind::MissingSchema,
        vec![schema.clone(), db_name(db_fqn)],
        None,
    )
}

/// Whether the engine's `schemaExists` is false (HelperRelationalBuilder.java:369-379): not `default`, the database
/// known, and neither it nor a database it includes, transitively (each once), declares the schema; Java's
/// `schemaMissing`.
fn schema_missing(store: &dyn StoreLookups, db_fqn: &JStr, schema: &JStr) -> bool {
    if schema.eq_str("default") || store.find_database(Some(db_fqn)).is_none() {
        return false;
    }
    let mut seen: Vec<JStr> = Vec::new();
    let mut todo: Vec<JStr> = vec![db_fqn.clone()];
    while let Some(fqn) = todo.pop() {
        if seen.contains(&fqn) {
            continue;
        }
        seen.push(fqn.clone());
        let Some(db) = store.find_database(Some(&fqn)) else {
            continue;
        };
        if db.schemas.iter().any(|s| &s.name == schema) {
            return false;
        }
        todo.extend(db.includes.iter().rev().cloned());
    }
    true
}
