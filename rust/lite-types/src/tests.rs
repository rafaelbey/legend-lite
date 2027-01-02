// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

// The family's shape: covariance (a model's types are a query's), Copy, Send and Sync, both arenas.

use crate::{
    Column, ExprType, FunctionType, GenericType, Multiplicity, Param, Primitive, RelationType, Type, platform,
};
use lite_base::{Alloc, ModelArena, QueryArena, same};

/// THE PROOF OF COVARIANCE: this compiles only if `Type<'a>` is covariant in `'a`, so a model's type, borrowed for
/// the model's life, shortens to a query's with no conversion (PHASE3_SHIM_DESIGN.md §7.3 c).
fn shorten<'q, 'm: 'q>(t: &'m Type<'m>) -> &'q Type<'q> {
    t
}

fn shorten_column<'q, 'm: 'q>(c: Column<'m>) -> Column<'q> {
    c
}

const fn assert_copy_send_sync<T: Copy + Send + Sync>() {}
const _: () = assert_copy_send_sync::<Type<'static>>();
const _: () = assert_copy_send_sync::<ExprType<'static>>();
const _: () = assert_copy_send_sync::<RelationType<'static>>();
// a type is a tag and a reference: three words, as cheap to copy as Java's reference
const _: () = assert!(std::mem::size_of::<Type<'static>>() <= 24);

#[test]
fn a_models_types_are_a_querys_with_no_conversion() {
    let model = ModelArena::new();
    let person = model.alloc_str("my::app::Person");
    let schema = RelationType::of(
        &model,
        &[Column {
            name: "name",
            r#type: Type::Primitive(Primitive::String),
            multiplicity: Multiplicity::ONE,
        }],
    )
    .unwrap();
    let in_model: &Type<'_> = model.alloc(Type::relation(&model, schema));
    {
        let cx = QueryArena::new();
        let local = cx.alloc_str("T");
        // a query's generic type over the model's types and its own: the model's shorten to the query's lifetime
        let mixed = GenericType::new(&cx, platform::PAIR, &[*shorten(in_model), Type::TypeVar(local)], &[]);
        let ft = FunctionType::new(
            &cx,
            &[Param {
                r#type: Type::ClassType(person),
                multiplicity: Multiplicity::ZERO_ONE,
            }],
            Param {
                r#type: Type::GenericType(mixed),
                multiplicity: Multiplicity::ONE,
            },
        );
        let lifted = shorten_column(schema.columns()[0]);
        assert_eq!(lifted.name, "name");
        assert_eq!(
            Type::FunctionType(ft).type_name(),
            "{my::app::Person[0..1] -> Pair<Relation<(name:String[1])>, T>[1]}"
        );
        // the query's record holds the model's schema record itself, not a copy
        let Type::GenericType(held) = mixed.arguments[0] else {
            panic!("a generic type")
        };
        let Type::RelationType(held) = held.arguments[0] else {
            panic!("a relation type")
        };
        assert!(same(&held, &schema));
    }
    // the model's type outlives the query that borrowed it
    assert_eq!(in_model.type_name(), "Relation<(name:String[1])>");
}

#[test]
fn the_late_bound_schema_is_a_static() {
    let grid: &'static RelationType<'static> = RelationType::late_bound();
    assert!(grid.is_late_bound() && !grid.is_erased_row());
    let cx = QueryArena::new();
    let row = RelationType::erased_row(&cx, platform::TDS_ROW);
    assert!(row.is_late_bound() && row.is_erased_row());
    // the static one beside a query's in one slice
    let both = cx.alloc_slice(&[Type::RelationType(grid), Type::RelationType(row)]);
    assert_eq!(both[0], Type::RelationType(RelationType::late_bound()));
}

#[test]
fn erasure_makes_each_row_owner_the_erased_row_and_keeps_every_other_type() {
    let cx = QueryArena::new();
    // both owners of the row-accessor family: TDSRow and the ResultSet's execute::Row
    for owner in [platform::TDS_ROW, lite_builtin::native_fn::EXECUTE_ROW_OWNER] {
        let erased = platform::erase_tds_row(&cx, Type::ClassType(owner));
        let Type::RelationType(row) = erased else {
            panic!("{owner} erases to a relation type")
        };
        assert!(row.is_late_bound() && row.is_erased_row());
        // the template keeps the owner's class
        assert_eq!(row.dynamic_columns()[0].r#type, Type::ClassType(owner));
        assert_eq!(erased, Type::RelationType(RelationType::erased_row(&cx, owner)));
    }
    // a class of no accessor family, a generic over a row owner, a primitive: each is itself
    for kept in [
        Type::ClassType("my::app::Row"),
        Type::ClassType(platform::TABULAR_DATA_SET),
        Type::GenericType(GenericType::new(
            &cx,
            platform::LIST,
            &[Type::ClassType(platform::TDS_ROW)],
            &[],
        )),
        Type::Primitive(Primitive::String),
    ] {
        assert_eq!(platform::erase_tds_row(&cx, kept), kept);
    }
}

#[test]
fn types_are_built_on_many_threads_in_one_model() {
    let model = ModelArena::new();
    let made: Vec<Vec<Type<'_>>> = std::thread::scope(|s| {
        let workers: Vec<_> = (0..6)
            .map(|t| {
                let model = &model;
                s.spawn(move || {
                    (0..2000)
                        .map(|i| {
                            let raw = model.alloc_str(&format!("my::t{t}::Box{i}"));
                            Type::GenericType(GenericType::new(
                                model,
                                raw,
                                &[Type::Primitive(Primitive::Integer)],
                                &[],
                            ))
                        })
                        .collect::<Vec<_>>()
                })
            })
            .collect();
        workers.into_iter().map(|w| w.join().unwrap()).collect()
    });
    for (t, types) in made.iter().enumerate() {
        for (i, ty) in types.iter().enumerate() {
            assert_eq!(ty.type_name(), format!("Box{i}<Integer>"));
            assert_eq!(ty.class_fqn(), Some(format!("my::t{t}::Box{i}").as_str()));
        }
    }
}

#[test]
fn a_query_keeps_a_box_sql_tree_its_records_point_at() {
    let cx = QueryArena::new();
    let tree: &lite_sql::SqlType = cx.keep(lite_sql::SqlType::Array {
        element: std::sync::Arc::new(lite_sql::SqlType::Scalar(lite_sql::Scalar::Bigint)),
    });
    assert_eq!(Type::kind_of_sql_type(tree), None);
    assert_eq!(cx.kept(), 1);
}

fn col<'a>(name: &'a str, r#type: Type<'a>) -> Column<'a> {
    Column {
        name,
        r#type,
        multiplicity: Multiplicity::ONE,
    }
}

/// Main e1ec68ff6f (its legacy TDS as a real type, docs/designs/2026-12-21-legacy-tds-a-real-type.md): a TDS carrier
/// over a schema is a table to every reader of one, told from a Relation by its raw class alone.
#[test]
fn a_legacy_tds_is_a_table_told_by_its_raw_class() {
    let cx = QueryArena::new();
    let schema = RelationType::of(&cx, &[col("name", Type::Primitive(Primitive::String))]).unwrap();
    let relation = Type::relation(&cx, schema);
    assert!(relation.is_relation() && !relation.is_legacy_tds());
    assert!(platform::is_relation_carrier(platform::RELATION));
    assert!(!platform::is_relation_carrier("my::app::TabularDataSet"));
    // as a legacy TDS: the same schema in the TDS carrier; a class that is no carrier is TabularDataSet
    let tds = relation.legacy_tds_of(&cx, platform::TABULAR_DATA_SET);
    let Type::GenericType(g) = tds else {
        panic!("a generic type")
    };
    assert_eq!(g.raw_fqn, platform::TABULAR_DATA_SET);
    assert_eq!(g.arguments, &[Type::RelationType(schema)]);
    assert!(tds.is_relation() && tds.is_legacy_tds());
    assert_eq!(tds.relation_schema(), Some(schema));
    assert_eq!(relation.legacy_tds_of(&cx, "my::app::Other"), tds);
    let table_tds = relation.legacy_tds_of(&cx, "meta::relational::mapping::TableTDS");
    assert!(matches!(table_tds, Type::GenericType(g) if g.raw_fqn == "meta::relational::mapping::TableTDS"));
    // one already of that class is itself; one of another TDS class is re-carried
    assert!(matches!(
        tds.legacy_tds_of(&cx, platform::TABULAR_DATA_SET),
        Type::GenericType(again) if std::ptr::eq(again, g)
    ));
    assert_eq!(table_tds.legacy_tds_of(&cx, platform::TABULAR_DATA_SET), tds);
    // back as a Relation's; any other type as it is
    assert_eq!(tds.as_relation(&cx), relation);
    assert_eq!(relation.as_relation(&cx), relation);
    let nominal = Type::ClassType(platform::TABULAR_DATA_SET);
    assert_eq!(nominal.legacy_tds_of(&cx, platform::TABULAR_DATA_SET), nominal);
    assert_eq!(nominal.as_relation(&cx), nominal);
    assert!(!nominal.is_legacy_tds() && !Type::RelationType(schema).is_legacy_tds());
    // one table at most: a wrapped table that is not many (a variable multiplicity is not one)
    let info = |r#type, multiplicity| ExprType { r#type, multiplicity };
    assert!(Type::one_table(info(relation, Multiplicity::ONE)));
    assert!(Type::one_table(info(tds, Multiplicity::ZERO_ONE)));
    assert!(!Type::one_table(info(relation, Multiplicity::ZERO_MANY)));
    assert!(!Type::one_table(info(Type::RelationType(schema), Multiplicity::ONE)));
    let m = Multiplicity::Var(crate::Var::new("m").unwrap());
    assert!(!Type::one_table(info(relation, m)));
    // the model connections, by exact FQN
    assert!(platform::is_model_connection(platform::MODEL_CHAIN_CONNECTION));
    assert!(platform::is_model_connection(platform::JSON_MODEL_CONNECTION));
    assert!(!platform::is_model_connection("ModelChainConnection"));
}

#[test]
fn a_type_names_a_variable_where_one_of_its_parts_does() {
    let cx = QueryArena::new();
    let string = Type::Primitive(Primitive::String);
    let t = Type::TypeVar("T");
    let m = Multiplicity::Var(crate::Var::new("m").unwrap());
    assert!(!string.names_variable() && !Type::ClassType("my::app::Person").names_variable());
    assert!(!Type::EnumType("my::app::Color").names_variable());
    assert!(t.names_variable());
    let closed = RelationType::of(&cx, &[col("name", string)]).unwrap();
    let open = RelationType::of(&cx, &[col("name", string), col("v", t)]).unwrap();
    assert!(!Type::RelationType(closed).names_variable() && Type::RelationType(open).names_variable());
    // a column's multiplicity and a template are not read (Java's Columns.of)
    let var_mult = RelationType::of(
        &cx,
        &[Column {
            name: "name",
            r#type: string,
            multiplicity: m,
        }],
    )
    .unwrap();
    assert!(!Type::RelationType(var_mult).names_variable());
    assert!(!Type::RelationType(RelationType::new(&cx, &[], &[col("agg", t)]).unwrap()).names_variable());
    assert!(!Type::relation(&cx, closed).names_variable() && Type::relation(&cx, open).names_variable());
    let result = Type::GenericType(GenericType::new(&cx, platform::RESULT, &[string], &[m]));
    assert!(result.names_variable());
    let one = |r#type| Param {
        r#type,
        multiplicity: Multiplicity::ONE,
    };
    assert!(!Type::FunctionType(FunctionType::new(&cx, &[one(string)], one(string))).names_variable());
    assert!(Type::FunctionType(FunctionType::new(&cx, &[one(t)], one(string))).names_variable());
    let many = Param {
        r#type: string,
        multiplicity: m,
    };
    assert!(many.names_variable());
    assert!(Type::FunctionType(FunctionType::new(&cx, &[one(string)], many)).names_variable());
    let algebra = crate::SchemaAlgebra::new(
        &cx,
        Type::RelationType(closed),
        crate::Op::Union,
        Type::RelationType(closed),
    );
    assert!(Type::SchemaAlgebra(algebra).names_variable());
}

#[test]
fn a_rows_column_is_found_by_name_and_one_added_after() {
    let cx = QueryArena::new();
    let string = Type::Primitive(Primitive::String);
    let row = RelationType::of(&cx, &[col("name", string)]).unwrap();
    assert_eq!(row.column("name"), Some(col("name", string)));
    assert_eq!(row.column("age"), None);
    let wider = row.with(&cx, col("age", Type::Primitive(Primitive::Integer))).unwrap();
    assert_eq!(wider.columns().len(), 2);
    assert_eq!(
        wider.column("age").map(|c| c.r#type),
        Some(Type::Primitive(Primitive::Integer))
    );
    let refused = row.with(&cx, col("name", string)).unwrap_err();
    assert_eq!(refused.message, "duplicate column 'name' in relation type");
    // past sixteen columns the first repeated name, in order, is the one refused
    let mut wide: Vec<Column<'_>> = (0..20).map(|i| col(cx.alloc_str(&format!("c{i}")), string)).collect();
    wide.push(col("c7", string));
    wide.push(col("c3", string));
    assert_eq!(
        RelationType::of(&cx, &wide).unwrap_err().message,
        "duplicate column 'c7' in relation type"
    );
}

/// `Bounded.contains` (Pure's Multiplicity.subsumes).
#[test]
fn a_multiplicity_contains_the_ones_it_admits_every_number_of() {
    use crate::Bounded;
    let b = |lower, upper| Bounded::new(lower, upper).unwrap();
    assert!(Bounded::ZERO_MANY.contains(Bounded::ONE) && Bounded::ZERO_MANY.contains(Bounded::ZERO_MANY));
    assert!(Bounded::ZERO_ONE.contains(Bounded::ONE) && !Bounded::ONE.contains(Bounded::ZERO_ONE));
    assert!(!Bounded::ZERO_ONE.contains(Bounded::ZERO_MANY) && !Bounded::ONE_MANY.contains(Bounded::ZERO_MANY));
    assert!(Bounded::ONE_MANY.contains(b(2, Some(5))) && !b(2, Some(5)).contains(b(2, Some(6))));
    assert!(b(2, Some(5)).contains(b(3, Some(4))));
}
