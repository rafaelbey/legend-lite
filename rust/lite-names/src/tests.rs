// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The names layer's unit tests (2026-11-12): each piece on a small model. The whole is held to the live Java's
//! answers by `tests/names_differential.rs`.

use lite_front::doors::{Dialect, on_parse_stack};
use lite_model::linked::LinkedMap;
use lite_model::protocol::ValueSpecification as VS;
use lite_model::{JStr, PackageableElement, ParsedModel};

use crate::milestoning::{Dimension, MilestoningStrategy};
use crate::model_index::ModelIndex;
use crate::{
    calls, core_imports, relational_type_inference, resolver, store_compiler, symbol_table, synth_fqn, view_signatures,
};

fn j(s: &str) -> JStr {
    JStr::from(s)
}

fn model(text: &str) -> ParsedModel {
    let units: Vec<u16> = text.encode_utf16().collect();
    lite_builtin::door::parse(&units, Dialect::LegendLite).expect("the model parses")
}

fn class<'a>(m: &'a ParsedModel, fqn: &str) -> &'a lite_model::ClassDefinition {
    m.elements
        .iter()
        .find_map(|e| match e {
            PackageableElement::ClassDefinition(c) if c.qualified_name == fqn => Some(&**c),
            _ => None,
        })
        .expect("the class")
}

fn super_name(c: &lite_model::ClassDefinition, i: usize) -> JStr {
    c.super_classes[i].raw_class_name().unwrap().clone()
}

#[test]
fn the_symbol_table_interns_densely_and_stably() {
    let mut t = symbol_table::SymbolTable::new();
    assert_eq!(t.intern(&j("a::B")), 0);
    assert_eq!(t.intern(&j("a::C")), 1);
    assert_eq!(t.intern(&j("a::B")), 0);
    assert_eq!(t.resolve_id(&j("a::D")), symbol_table::UNRESOLVED);
    assert_eq!(t.name_of(1), Some(&j("a::C")));
    assert_eq!(t.size(), 2);
}

#[test]
fn a_synthesized_name_refuses_the_sigil_in_an_operand() {
    assert_eq!(synth_fqn::prop(&j("a::B"), &j("x")).unwrap(), j("a::B$prop$x"));
    let e = synth_fqn::view(&j("a::Db$x"), &j("V")).unwrap_err();
    assert_eq!(e.java_class(), "java.lang.IllegalArgumentException");
    assert_eq!(
        e.message().unwrap(),
        j("synth-FQN ownerFqn contains the reserved '$' sigil: a::Db$x")
    );
}

#[test]
fn the_core_import_group_is_the_engines_sequence() {
    assert_eq!(core_imports::SEQUENCE.len(), 32);
    assert_eq!(core_imports::SEQUENCE[0], "meta::pure::metamodel");
    assert_eq!(core_imports::SEQUENCE[31], "meta::pure::precisePrimitives");
}

#[test]
fn a_models_names_resolve_through_its_imports_its_package_and_the_core_group() {
    on_parse_stack(|| {
        let m = model(
            "import other::*;\nClass app::A extends B {}\nClass app::B {}\nClass other::C {}\n\
             Class app::D extends C { x: String[1]; }\n",
        );
        let r = resolver::resolve(&m).unwrap();
        // the own package
        assert_eq!(super_name(class(&r, "app::A"), 0), j("app::B"));
        // the section's import
        assert_eq!(super_name(class(&r, "app::D"), 0), j("other::C"));
        // the M3 primitive, spelled by the prelude
        let ty = &class(&r, "app::D").properties[0].r#type;
        assert_eq!(ty.raw_class_name().unwrap(), &j("meta::pure::metamodel::type::String"));
        // the parsed model has no element spans (a text's) and no unclaimed sections: the resolved one keeps them so
        assert!(r.unclaimed_sections.is_empty() && r.element_spans.is_empty());
    });
}

/// A rebuilt record keeps every component but the names it resolved (main's #191, `833cb8ccd8`, replayed at stage E;
/// first landed as the port's own `ec48897213`, undone at stage J): a resolved model its unclaimed sections; a name
/// reference, a collection and an enum value their positions, the enum value its wire spelling too. Java's convenience
/// constructors dropped each (and the enum value became the real `enumValue` node).
#[test]
fn a_rebuilt_record_keeps_every_component_but_its_names() {
    on_parse_stack(|| {
        // the platform's dialect leaves a section no grammar claims unclaimed (lite's refuses it)
        let units: Vec<u16> = concat!(
            "import app::*;\n",
            "Class app::A { b: B[1]; }\n",
            "Class app::B { b: String[0..1]; }\n",
            "Enum app::E { x }\n",
            "function app::g():Any[*] { [E.x, E.x] }\n",
            "###Unknown\nwhatever\n",
        )
        .encode_utf16()
        .collect();
        let m = lite_builtin::door::parse(&units, Dialect::LegendPlatform).expect("the model parses");
        assert_eq!(m.unclaimed_sections.len(), 1);
        let r = resolver::resolve(&m).unwrap();
        assert_eq!(
            r.unclaimed_sections, m.unclaimed_sections,
            "a resolved model keeps its unclaimed sections"
        );
        let a = class(&r, "app::A");
        let lite_model::protocol::TypeExpression::TypeExpressionNameRef(nr) = &a.properties[0].r#type else {
            panic!("a name reference")
        };
        assert_eq!(nr.name, j("app::B"));
        assert!(nr.pos.is_some(), "a rebuilt name reference keeps its position");
        let body = r
            .elements
            .iter()
            .find_map(|e| match e {
                PackageableElement::FunctionDefinition(f) if f.qualified_name == "app::g" => {
                    Some(f.statements()[0].clone())
                }
                _ => None,
            })
            .expect("the function");
        let VS::PureCollection(coll) = body else {
            panic!("a collection")
        };
        assert!(coll.pos.is_some(), "a rebuilt collection keeps its position");
        let VS::EnumValue(ev) = &coll.values[0] else {
            panic!("an enum value")
        };
        assert_eq!(ev.full_path, j("app::E"));
        assert!(
            ev.pos.is_some() && ev.enumeration_pos.is_some(),
            "a rebuilt enum value keeps its positions"
        );
        assert!(
            !ev.node,
            "and its wire spelling: a property on an element pointer, not the enumValue node"
        );
    });
}

#[test]
fn an_ambiguous_name_is_refused_strictly_and_walled_tolerantly() {
    on_parse_stack(|| {
        let m = model(
            "import p::*;\nimport q::*;\nClass p::X {}\nClass q::X {}\nClass app::A extends X {}\nClass app::B {}\n",
        );
        let e = resolver::resolve(&m).unwrap_err();
        assert_eq!(e.java_class(), "com.legend.error.ModelException");
        let lite_error_phase = match &e {
            crate::Thrown::Compile(c) => c.phase,
            _ => None,
        };
        assert_eq!(lite_error_phase, Some(lite_error::Phase::Resolve));
        let mut walls = LinkedMap::new();
        let r = resolver::resolve_tolerant(&m, &mut walls).unwrap();
        assert_eq!(walls.len(), 1);
        let (key, line) = walls.iter().next().unwrap();
        assert_eq!(key, &j("app::A"));
        assert!(line.lossy().starts_with("ambiguous reference 'X'"));
        // poison, not drop: the walled element stays, unresolved
        assert_eq!(super_name(class(&r, "app::A"), 0), j("X"));
    });
}

#[test]
fn a_query_resolves_in_the_sectionless_scope_and_against_a_models_universe() {
    on_parse_stack(|| {
        let units: Vec<u16> = "|my::Person.all()->filter(p|$p.name == 'x')".encode_utf16().collect();
        let q = lite_front::doors::spec(&units, Dialect::LegendLite).unwrap();
        let r = resolver::resolve_query(&q).unwrap();
        // a full name is itself; a bare platform call records its referents
        let VS::LambdaFunction(l) = &r else { panic!("a lambda") };
        let VS::AppliedFunction(filter) = &l.body[0] else {
            panic!("a call")
        };
        assert_eq!(filter.function, j("filter"));
        assert!(!filter.referents.is_empty());
        // against a model: a bare class name the model's imports make visible
        let m = model("Class my::Person { name: String[1]; }\n");
        let ix = ModelIndex::from(&resolver::resolve(&m).unwrap()).unwrap();
        let u = resolver::IndexUniverse { index: &ix };
        let units: Vec<u16> = "|Person.all()".encode_utf16().collect();
        let q = lite_front::doors::spec(&units, Dialect::LegendLite).unwrap();
        let mut b = lite_model::parsed_model::ImportScopeBuilder::new();
        b.add(&j("my::*")).unwrap();
        let r = resolver::resolve_query_in(&q, b.build(), &u).unwrap();
        let VS::LambdaFunction(l) = &r else { panic!("a lambda") };
        let VS::AppliedFunction(all) = &l.body[0] else {
            panic!("a call")
        };
        let VS::PackageableElementPtr(ptr) = &all.parameters[0] else {
            panic!("a pointer")
        };
        assert_eq!(ptr.full_path, j("my::Person"));
    });
}

#[test]
fn the_index_records_a_duplicate_and_answers_by_registration_order() {
    on_parse_stack(|| {
        let m = model("Class a::A {}\nClass a::B extends a::A {}\nEnum a::A { X }\n");
        let ix = ModelIndex::from(&m).unwrap();
        let dups: Vec<_> = ix.duplicate_elements().collect();
        assert_eq!(dups, vec![&j("a::A")]);
        // the refusal is the catalog kind's, its record kept (main's one error model, merged 2026-11-30)
        let refused = ix.refuse_duplicates(None).unwrap_err();
        assert_eq!(refused.message(), Some(j("Duplicated element 'a::A'")));
        let record = refused.record().expect("a kind's record");
        assert_eq!(record.code, lite_error::CompileKind::DuplicateElement.into());
        assert_eq!(record.values, vec![j("a::A").0]);
        let names: Vec<_> = ix.classes().map(|c| c.qualified_name.clone()).collect();
        assert_eq!(names, vec![j("a::A"), j("a::B")]);
        assert_eq!(ix.direct_subclasses(&j("a::A")), &[j("a::B")]);
        assert!(ix.has_element(&j("a::B")) && !ix.has_element(&j("a::C")));
        let k = ix.knowledge();
        assert!(k.is_subtype(&j("a::B"), &j("a::A")));
        assert!(!k.is_subtype(&j("a::A"), &j("a::B")));
        assert_eq!(k.ancestors_and_self(&j("a::B")).unwrap(), vec![j("a::B"), j("a::A")]);
        assert_eq!(k.subtree(&j("a::A")), vec![j("a::B")]);
    });
}

#[test]
fn a_schema_view_is_resolved_once_for_both_its_lists() {
    on_parse_stack(|| {
        let m = model("###Relational\nDatabase app::Db ( Schema s ( Table T (ID INT) View V ( id: T.ID ) ) )\n");
        let r = resolver::resolve(&m).unwrap();
        let ix = ModelIndex::from(&r).unwrap();
        assert!(ix.find_view(&j("app::Db"), &j("s.V")).is_some());
        assert!(
            ix.find_view(&j("app::Db"), &j("V")).is_some(),
            "a schema view is reachable bare too"
        );
        let views = ix.views_of(&j("app::Db"));
        assert_eq!(views.len(), 1);
        assert_eq!(views[0].lift.spelling, j("s.V"));
        // the column reference's own spelling: the schema-qualified table
        assert_eq!(
            ix.view_main_table(&j("app::Db"), &views[0].definition).unwrap(),
            j("s.T")
        );
        assert!(ix.find_table_definition(&j("app::Db"), &j("s.T")).is_some());
        assert!(ix.find_table_definition(&j("app::Db"), &j("T")).is_some());
    });
}

#[test]
fn an_association_qualified_property_adopts_into_its_owner() {
    on_parse_stack(|| {
        let m = model(
            "Class a::P {}\nClass a::F {}\nAssociation a::PF { p: a::P[*]; f: a::F[1]; \
             q() { $this.p->at(0) }: a::P[1]; }\n",
        );
        let r = resolver::resolve(&m).unwrap();
        let adopted = crate::knowledge::adopt_association_qualified_properties(&r, None).unwrap();
        // q returns a P, so the F end owns it
        assert_eq!(class(&adopted, "a::F").derived_properties.len(), 1);
        assert_eq!(class(&adopted, "a::P").derived_properties.len(), 0);
    });
}

/// A qualified property returning a type that names no class is refused with the type's kind in words (2026-11-13,
/// the names fixes, item 7, ruling 29): Java spelled it by the record's `toString()`, and the port refused one holding a
/// type-variable value. A name keeps its quoted spelling.
#[test]
fn a_qualified_property_returning_no_class_is_refused_by_its_kind() {
    on_parse_stack(|| {
        let refused = |text: &str| {
            let r = resolver::resolve(&model(text)).unwrap();
            let e = crate::knowledge::adopt_association_qualified_properties(&r, None).unwrap_err();
            assert_eq!(e.java_class(), "com.legend.error.ModelException");
            e.message().unwrap().lossy()
        };
        assert_eq!(
            refused(
                "Class a::P {}\nClass a::F {}\nAssociation a::PF { p: a::P[*]; f: a::F[1]; \
                 q() { [] }: {String[1]->Varchar(8)[1]}[1]; }\n"
            ),
            "association 'a::PF' qualified property 'q' returns a function type, which does not identify a unique \
             owning end"
        );
        assert_eq!(
            refused(
                "Class a::P {}\nClass a::F {}\nAssociation a::PF { p: a::P[*]; f: a::F[1]; \
                 q() { [] }: a::Other[1]; }\n"
            ),
            "association 'a::PF' qualified property 'q' returns 'a::Other', which does not identify a unique owning end"
        );
    });
}

/// The index hands out the database's own view records, one record per view whatever the lookup (PHASE3.md step 0's
/// census, class (b): the normalizer's `LiftedViews` keys its identity maps by the view record, so a lookup that handed
/// out a copy would miss there and wall the view as declared by no database).
#[test]
fn a_view_is_the_databases_own_record_from_every_lookup() {
    on_parse_stack(|| {
        let m = model(
            "###Relational\nDatabase app::Db ( Table T (ID INT) View V ( id: T.ID ) \
             Schema s ( Table U (ID INT) View W ( id: U.ID ) ) )\n",
        );
        let r = resolver::resolve(&m).unwrap();
        let PackageableElement::DatabaseDefinition(db) = &r.elements[0] else {
            panic!("a database")
        };
        let ix = ModelIndex::from(&r).unwrap();
        let views = ix.views_of(&j("app::Db"));
        assert_eq!(views.len(), 2);
        // the top-level view: the flat list's record, from findView, viewsOf and findView by schema
        let v = db.views.iter().find(|v| v.name == "V").unwrap();
        assert!(lite_base::same(ix.find_view(&j("app::Db"), &j("V")).unwrap(), v));
        assert!(lite_base::same(&views[0].definition, v));
        assert!(lite_base::same(
            ix.find_view_in_schema(&j("app::Db"), Some(&j("default")), &j("V"))
                .unwrap(),
            v
        ));
        // the schema view: its schema's record, the very one the flat list mirrors, by every spelling
        let w = &db.schemas[0].views[0];
        assert!(
            db.views.iter().any(|x| lite_base::same(x, w)),
            "the flat list mirrors the schema's record"
        );
        assert!(lite_base::same(ix.find_view(&j("app::Db"), &j("s.W")).unwrap(), w));
        assert!(lite_base::same(ix.find_view(&j("app::Db"), &j("W")).unwrap(), w));
        assert!(lite_base::same(&views[1].definition, w));
    });
}

/// The index holds the very records it is given, the boot layer's among them when they are added at the gate (the
/// census's `model.ModelBuilder.indexed.*` and F's `CheckedLayer`, class (b): the boot layer's elements are recognized
/// by identity, so a copy in a graph's index would be checked as the graph's own); a batch added again adds nothing.
#[test]
fn the_index_holds_the_boot_layers_own_records() {
    on_parse_stack(|| {
        let m = model("Class app::A {}\n");
        let mut ix = ModelIndex::from(&resolver::resolve(&m).unwrap()).unwrap();
        let boot = resolver::resolve(&crate::lattice::boot_model().unwrap()).unwrap();
        ix.add(&boot.elements).unwrap();
        let classes: Vec<_> = boot
            .elements
            .iter()
            .filter_map(|e| match e {
                PackageableElement::ClassDefinition(c) => Some(c),
                _ => None,
            })
            .collect();
        assert!(!classes.is_empty());
        for c in &classes {
            let held = ix.find_class(&c.qualified_name).expect("the boot class is indexed");
            // the boot layer declares each class once: the slot holds its own record
            assert!(
                lite_base::same(held, c),
                "{} is held as the boot layer's own record",
                c.qualified_name
            );
        }
        let functions = boot.elements.iter().filter_map(|e| e.as_function());
        for f in functions.take(50) {
            let held = ix.find_function(f.qualified_name());
            assert!(
                held.iter().any(|h| match (h, &f) {
                    (lite_model::Function::FunctionDefinition(a), lite_model::Function::FunctionDefinition(b)) =>
                        lite_base::same(a, b),
                    (
                        lite_model::Function::NativeFunctionDefinition(a),
                        lite_model::Function::NativeFunctionDefinition(b),
                    ) => lite_base::same(a, b),
                    _ => false,
                }),
                "{} is held as the boot layer's own record",
                f.qualified_name()
            );
        }
        let before: Vec<_> = ix.duplicate_elements().cloned().collect();
        let order: Vec<_> = ix.classes().map(|c| c.qualified_name.clone()).collect();
        ix.add(&boot.elements).unwrap();
        let after: Vec<_> = ix.duplicate_elements().cloned().collect();
        assert_eq!(before, after, "the same records again are no duplicates");
        assert_eq!(
            order,
            ix.classes().map(|c| c.qualified_name.clone()).collect::<Vec<_>>()
        );
    });
}

fn database<'a>(m: &'a ParsedModel, fqn: &str) -> &'a std::sync::Arc<lite_model::DatabaseDefinition> {
    m.elements
        .iter()
        .find_map(|e| match e {
            PackageableElement::DatabaseDefinition(d) if d.qualified_name == fqn => Some(d),
            _ => None,
        })
        .expect("the database")
}

/// The type inference refuses a view-on-view cycle by name (2026-11-13, the names fixes, item 8, ruling 29): a computed
/// column whose expression reaches its own view through a column reference was typed until the stack was gone (Java's
/// `StackOverflowError`, the Rust process aborted). Two reads of one column side by side are no cycle.
#[test]
fn the_type_inference_refuses_a_view_cycle_by_name() {
    on_parse_stack(|| {
        let m = model(concat!(
            "###Relational\n",
            "Database a::Db (\n",
            "  Table T (ID INTEGER PRIMARY KEY, S VARCHAR(10))\n",
            "  View P (A: concat(Q.B, 'x'))\n",
            "  View Q (B: concat(P.A, 'y'))\n",
            "  View R (C: concat(T.S, T.S), D: concat(R2.E, R2.E))\n",
            "  View R2 (E: concat(T.S, 'z'))\n",
            ")\n"
        ));
        let ix = ModelIndex::from(&m).unwrap();
        let k = ix.knowledge();
        let db = j("a::Db");
        let refusal = "view 'P' of 'a::Db' reads its own columns (cyclic view-on-view chain)";
        let e = k.column_kind(&db, &j("P"), &j("A")).unwrap_err();
        assert_eq!(e.java_class(), "com.legend.error.ModelException");
        assert_eq!(
            e.message().unwrap(),
            j("view 'Q' of 'a::Db' reads its own columns (cyclic view-on-view chain)")
        );
        let scope = Some(&**database(&m, "a::Db"));
        let q = ix.find_view(&db, &j("Q")).unwrap().clone();
        let e = relational_type_inference::infer(
            &q.column_mappings[0].expression,
            scope,
            Some(&ix as &dyn crate::StoreLookups),
        )
        .unwrap_err();
        assert_eq!(e.message().unwrap(), j(refusal));
        let arena = lite_base::QueryArena::new();
        let p = ix.find_view(&db, &j("P")).unwrap().clone();
        let e = view_signatures::of(&arena, &ix, &db, &p).unwrap_err();
        assert_eq!(
            e.message().unwrap(),
            j("view 'Q' of 'a::Db' reads its own columns (cyclic view-on-view chain)")
        );
        assert_eq!(k.column_kind(&db, &j("R"), &j("C")).unwrap(), Some("String"));
        assert_eq!(
            k.column_kind(&db, &j("R"), &j("D")).unwrap(),
            Some("String"),
            "one column read twice side by side is no cycle"
        );
    });
}

/// The store helpers the names follow-up moved here (2026-11-12): a view's signature and its columns' kinds through
/// views of views, a computed column's inferred type (two decimals widened, two sizes summed), a cyclic chain refused
/// by the signature and answered nothing by the kind. The differential holds every view of the corpus to Java's.
#[test]
fn the_store_helpers_answer_over_a_small_database() {
    on_parse_stack(|| {
        let m = model(concat!(
            "###Relational\n",
            "Database a::Db (\n",
            "  Table T (ID INTEGER PRIMARY KEY, D DECIMAL(10,2), N NUMERIC(5,4), S VARCHAR(10))\n",
            "  View V (ID: T.ID, HIGH: max(T.D), TOTAL: plus(T.D, T.N), LABEL: concat(T.S, 'xy'))\n",
            "  View W (ID: V.ID, HIGH: V.HIGH)\n",
            "  View X (A: Y.A)\n",
            "  View Y (A: X.A)\n",
            ")\n"
        ));
        let ix = ModelIndex::from(&m).unwrap();
        let k = ix.knowledge();
        let db = j("a::Db");
        assert_eq!(k.column_kind(&db, &j("T"), &j("S")).unwrap(), Some("String"));
        assert_eq!(k.column_kind(&db, &j("V"), &j("HIGH")).unwrap(), Some("Decimal"));
        assert_eq!(k.column_kind(&db, &j("W"), &j("HIGH")).unwrap(), Some("Decimal"));
        assert_eq!(
            k.column_kind(&db, &j("X"), &j("A")).unwrap(),
            None,
            "a cyclic chain of column references is seen once"
        );
        assert_eq!(k.column_kind(&db, &j("V"), &j("absent")).unwrap(), None);
        let arena = lite_base::QueryArena::new();
        let v = ix.find_view(&db, &j("V")).unwrap().clone();
        let sig = view_signatures::of(&arena, &ix, &db, &v).unwrap();
        let types: Vec<String> = sig.columns().iter().map(|c| c.to_string()).collect();
        assert_eq!(
            types,
            [
                "ID:Integer[1]",
                "HIGH:Number[0..1]",
                "TOTAL:Decimal(12,4)[0..1]",
                "LABEL:String[0..1]"
            ]
        );
        let w = ix.find_view(&db, &j("W")).unwrap().clone();
        let sig = view_signatures::of(&arena, &ix, &db, &w).unwrap();
        assert_eq!(
            sig.columns()[0].to_string(),
            "ID:Integer[1]",
            "a view's column through the inner view"
        );
        let x = ix.find_view(&db, &j("X")).unwrap().clone();
        let e = view_signatures::of(&arena, &ix, &db, &x).unwrap_err();
        assert_eq!(e.java_class(), "com.legend.error.ModelException");
        assert_eq!(
            e.message().unwrap(),
            j("view 'X' of 'a::Db' reads its own columns (cyclic view-on-view chain)")
        );
        let scope = Some(&**database(&m, "a::Db"));
        let label = &v.column_mappings[3].expression;
        assert_eq!(
            relational_type_inference::infer(label, scope, Some(&ix as &dyn crate::StoreLookups)).unwrap(),
            Some(lite_model::RelationalDataType::RelationalDataTypeVarchar(
                std::sync::Arc::new(lite_model::RelationalDataTypeVarchar { size: 12 })
            ))
        );
        assert_eq!(
            relational_type_inference::infer(label, scope, None).unwrap(),
            Some(varchar(2)),
            "no lookups: 0 + 2"
        );
    });
}

fn varchar(size: i32) -> lite_model::RelationalDataType {
    lite_model::RelationalDataType::RelationalDataTypeVarchar(std::sync::Arc::new(
        lite_model::RelationalDataTypeVarchar { size },
    ))
}

/// A decimal Pure cannot hold is `PrecisionDecimal`'s refusal; a nested value a `Variant`; the milestoning funnel's
/// spellings and axes.
#[test]
fn the_type_boundary_and_the_milestoning_funnel_answer_as_java() {
    use lite_model::RelationalDataType as T;
    let bad = T::RelationalDataTypeDecimal(std::sync::Arc::new(lite_model::RelationalDataTypeDecimal {
        precision: 2,
        scale: 5,
    }));
    let e = store_compiler::column_type(&bad).unwrap_err();
    assert_eq!(e.java_class(), "java.lang.IllegalArgumentException");
    assert_eq!(
        e.message().unwrap(),
        j("scale must be in [0, precision], got scale=5, precision=2")
    );
    let nested = T::RelationalDataTypeArray(std::sync::Arc::new(lite_model::RelationalDataTypeArray {
        element: varchar(3),
    }));
    assert_eq!(
        store_compiler::column_type(&nested).unwrap(),
        lite_types::Type::ClassType(lite_types::platform::VARIANT)
    );
    let temporal = j(lite_types::platform::TEMPORAL_PROFILE);
    assert_eq!(
        MilestoningStrategy::of_stereotype_or_null(&temporal, &j("bitemporal")),
        Some(MilestoningStrategy::Bitemporal)
    );
    assert_eq!(MilestoningStrategy::of_stereotype_or_null(&temporal, &j("other")), None);
    assert_eq!(
        MilestoningStrategy::of_stereotype_or_null(&j("temporal"), &j("bitemporal")),
        None
    );
    assert!(MilestoningStrategy::Bitemporal.has(Dimension::Business));
    assert!(!MilestoningStrategy::Processing.has(Dimension::Business));
    assert_eq!(
        MilestoningStrategy::of(Dimension::Processing),
        MilestoningStrategy::Processing
    );
}

/// The builder: a full name records nothing, an operator run is one collection under the infix marker, a call at
/// another arity keeps its record and joins the rule's names.
#[test]
fn the_builder_records_as_the_resolver_would() {
    on_parse_stack(|| {
        let arg = |s: &str| {
            VS::CString(std::sync::Arc::new(lite_model::protocol::CString {
                value: j(s),
                pos: None,
                multi_line: false,
            }))
        };
        let exact = calls::exact(&j("my::pkg::f"), vec![arg("a")]);
        assert!(exact.referents.is_empty() && exact.function == j("my::pkg::f"));
        let run = calls::infix_run(&j("plus"), vec![arg("a"), arg("b")]);
        assert!(run.infix && run.parameters.len() == 1 && !run.referents.is_empty());
        let built = calls::platform(&j("filter"), vec![arg("a"), arg("b")]);
        assert_eq!(
            &*built.referents,
            &*resolver::built_call_names(&j("filter"), 2).referents
        );
        let mut original = built.clone();
        original.referents = vec![j("x::filter")].into();
        let same = calls::like(&original, vec![arg("c"), arg("d")]);
        assert_eq!(&*same.referents, [j("x::filter")], "the same arity keeps the record");
        let wider = calls::like(&original, vec![arg("c"), arg("d"), arg("e")]);
        let rule = resolver::built_call_names(&j("filter"), 3).referents;
        assert_eq!(wider.referents[0], j("x::filter"));
        assert_eq!(
            wider.referents.len(),
            1 + rule.iter().filter(|r| **r != j("x::filter")).count()
        );
    });
}

/// The pieces the differential does not ask Java directly: a built call's names are the resolver's decision in the
/// sectionless scope (memoized), a derived fact is computed once per index, `default.T` is the top level's `T`.
#[test]
fn the_compositions_answer_as_their_pieces() {
    on_parse_stack(|| {
        let made = resolver::built_call_names(&j("filter"), 2);
        assert!(made.found && made.function == j("filter") && !made.referents.is_empty());
        assert_eq!(
            resolver::built_call_names(&j("filter"), 2),
            made,
            "memoized: the same answer again"
        );
        let nothing = resolver::built_call_names(&j("noSuchFunctionAnywhere"), 1);
        assert!(!nothing.found && nothing.referents.is_empty());
        assert_eq!(crate::knowledge::canonical_table(&j("default.T")), j("T"));
        assert_eq!(crate::knowledge::canonical_table(&j("s.T")), j("s.T"));
        let ix = ModelIndex::from(&model("Class a::A {}\n")).unwrap();
        let first = ix.derived(|m| m.classes().count());
        let again = ix.derived(|_| 99usize);
        assert!(
            lite_base::same(&first, &again),
            "a derived fact is computed once per index"
        );
        assert_eq!(*again, 1);
        let names = resolver::resolve_names(
            &[lite_front::doors::spec(&"String".encode_utf16().collect::<Vec<u16>>(), Dialect::LegendLite).unwrap()],
            lite_model::ImportScope::empty(),
            resolver::platform_fqns(),
        )
        .unwrap();
        assert_eq!(names.len(), 1);
    });
}

/// main's `compiler/InternalNativeCallTest` (3a86cd5fee, the PR #118 fix round's N1, with step 6B's doors' comparisons,
/// 615b11e363), ported at the merge of main at 8d6bc27c5 (stage B, 2026-11-30): a user's call to one of the compiler's
/// own natives -- by its full name or an overload's signature id, in a query or a function's body, or a reference to
/// one under eval -- is refused by name where the user's names are resolved; every overload of each is refused by its
/// id.
#[test]
fn a_users_call_to_the_compilers_own_natives_is_refused_by_name() {
    use lite_builtin::pure::{compiler_own, compiler_own_ids, lite};
    let calls = [
        format!("{}('CAST_IMPOSSIBLE', 'a', 'b')", lite::TYPE_RAISE),
        format!("{}('x')", lite::CELL_TEXT),
        format!("{}('ASSERT_TRUE')", lite::ASSERT_RAISE),
        format!("{}(1, 1)", lite::EQUAL_AS_WRITTEN),
        format!("{}(1, 1)", lite::EQUAL_AS_WRITTEN_IN_PLACE),
        format!("{}(1, 2)", lite::LESS_THAN_AS_WRITTEN),
        format!("{}(1, [1, 2])", lite::IN_AS_WRITTEN),
        format!("{}([1, 2], 1)", lite::CONTAINS_AS_WRITTEN_IN_PLACE),
    ];
    // a LegendCompileException (the query's a ResolutionException; a model's walled per element, a ModelException)
    let refused = |e: &crate::Thrown, fqn: &str| {
        assert!(matches!(e, crate::Thrown::Compile(_)), "{e:?}");
        let m = e.message().unwrap().lossy();
        assert!(m.contains(&format!("'{fqn}' is the compiler's own")), "{m}");
    };
    on_parse_stack(|| {
        let query = |text: &str| {
            let units: Vec<u16> = text.encode_utf16().collect();
            resolver::resolve_query(&lite_front::doors::spec(&units, Dialect::LegendLite).unwrap())
        };
        for call in &calls {
            let fqn = &call[..call.find('(').unwrap()];
            refused(&query(&format!("|{call}")).unwrap_err(), fqn);
            let m = model(&format!("function demo::f(): Any[1] {{ {call} }}"));
            refused(&resolver::resolve(&m).unwrap_err(), fqn);
        }
        // the two routes around the call's own name: a function reference under eval, a call by the signature id
        for q in [
            format!("|{}->eval('x')", lite::CELL_TEXT),
            format!("|{}_String_$0_1$__String_1_('x')", lite::CELL_TEXT),
        ] {
            refused(&query(&q).unwrap_err(), lite::CELL_TEXT);
        }
        // the ids are every overload of every compiler-own native, and name nothing else
        let named: std::collections::HashSet<String> = compiler_own_ids().iter().map(|(_, v)| v.lossy()).collect();
        let own: std::collections::HashSet<String> = compiler_own().map(str::to_owned).collect();
        assert_eq!(named, own);
        for o in compiler_own() {
            for n in lite_builtin::pure::catalog().native_functions_at(&j(o)).unwrap() {
                let id =
                    lite_model::function_id::mangle(&lite_model::Function::NativeFunctionDefinition(n.def().clone()));
                assert_eq!(lite_builtin::pure::compiler_own_by_id(&id), Some(&j(o)), "{id} of {o}");
            }
        }
    });
}

/// `refuseDuplicates` over the index (2026-11-13, the names fixes: ruling 28 placed it beside `duplicate_elements`):
/// strict, the first duplicate's `ModelException` with its FQN; tolerant, each walled under its FQN, an earlier wall
/// keeping its reason.
#[test]
fn the_index_refuses_its_duplicates_strictly_and_walls_them_tolerantly() {
    on_parse_stack(|| {
        let m = model("Class a::A {}\nClass a::A {}\nClass a::B {}\nClass a::B {}\nClass a::C {}\n");
        let ix = ModelIndex::from(&m).unwrap();
        let e = ix.refuse_duplicates(None).unwrap_err();
        assert_eq!(e.java_class(), "com.legend.error.ModelException");
        assert_eq!(e.message().unwrap(), j("Duplicated element 'a::A'"));
        match &e {
            crate::Thrown::Compile(c) => {
                assert_eq!(c.phase, Some(lite_error::Phase::Model));
                assert_eq!(c.element.as_deref(), Some(&*j("a::A").0));
            }
            other => panic!("not a compile error: {other:?}"),
        }
        let mut walls = LinkedMap::new();
        walls.put(j("a::B"), j("an earlier reason"));
        ix.refuse_duplicates(Some(&mut walls)).unwrap();
        let w: Vec<(String, String)> = walls.iter().map(|(k, v)| (k.lossy(), v.lossy())).collect();
        assert_eq!(
            w,
            [
                ("a::B".to_owned(), "an earlier reason".to_owned()),
                ("a::A".to_owned(), "Duplicated element 'a::A'".to_owned())
            ]
        );
        let clean = ModelIndex::from(&model("Class a::A {}\n")).unwrap();
        clean.refuse_duplicates(None).unwrap();
    });
}

/// Java's record `toString()` of a parsed specification, as `java_string` spells it (stage J, 527419708f written to
/// main's order): each expected text is the J1 Java's own, printed by the stage's probe on the J1 jars
/// (`SpecParser.parse(text, LEGEND_LITE).toString()`); the probe's 67 texts all agreed.
#[test]
fn a_specification_is_spelled_as_javas_record_to_string() {
    let si =
        |c1: i32, c2: i32| format!("SourceInfo[sourceId=, startLine=1, startColumn={c1}, endLine=1, endColumn={c2}]");
    let cases = [
        ("1.5", format!("CFloat[value=1.5, exact=null, pos={}]", si(1, 3))),
        ("3.14d", format!("CDecimal[value=3.14, pos={}]", si(1, 5))),
        (
            "%10:11",
            format!(
                "CTime[value=TimeWithMinute[hour=10, minute=11], written=10:11, pos={}]",
                si(1, 6)
            ),
        ),
        (
            "{x: my::C[m] | $x}",
            format!(
                "LambdaFunction[parameters=[Variable[name=x, type=NameRef[name=my::C, pos={}], multiplicity=[m], \
                 pos={}]], body=[Variable[name=x, type=null, multiplicity=null, pos={}]], pos={}]",
                si(5, 9),
                si(2, 12),
                si(16, 17),
                si(14, 17)
            ),
        ),
        (
            "~[a:String, b:Integer[0..1]]",
            format!(
                "ColSpecArray[colSpecs=[ColSpec[name=a, function1=null, function2=null, alias=null, args=[], \
                 qualified=false, pos={}, colType=NameRef[name=String, pos={}], colTypeMult=null, stereotypes=[], \
                 taggedValues=[]], ColSpec[name=b, function1=null, function2=null, alias=null, args=[], \
                 qualified=false, pos={}, colType=NameRef[name=Integer, pos={}], colTypeMult=[0..1], stereotypes=[], \
                 taggedValues=[]]], pos={}]",
                si(3, 10),
                si(5, 10),
                si(13, 27),
                si(15, 21),
                si(2, 28)
            ),
        ),
    ];
    on_parse_stack(|| {
        for (text, expected) in &cases {
            let units: Vec<u16> = text.encode_utf16().collect();
            let v = lite_front::doors::spec(&units, Dialect::LegendLite).unwrap();
            assert_eq!(crate::java_string::value_specification(&v).lossy(), *expected, "{text}");
        }
    });
}

/// A primitive extension's type variables, fully (main's #183, `41d0f921fb`, and #191, `833cb8ccd8`, replayed at
/// stage E; first landed as the port's own `c38aee9fbc`, undone at stage J): a rebuilt primitive extension keeps them
/// (Java's two-argument form dropped them), and every type variable's declared type -- a primitive extension's and a
/// class's -- resolves in the element's scope (neither was walked), its name, multiplicity and position kept. Whether a
/// value fits its variable is F's (Java's TypeClassifier, held to the engine's cases by NameResolverTest's twin).
#[test]
fn a_primitive_extensions_type_variables_ride_the_rebuild_and_their_types_resolve() {
    on_parse_stack(|| {
        let units: Vec<u16> = concat!(
            "import a::*;\n",
            "Primitive a::P(x:C[1]) extends a::Base\n",
            "Primitive a::Base extends Integer\n",
            "Class a::C\n",
            "{\n",
            "  x : Integer[1];\n",
            "}\n",
            "Class a::K(k:C[1])\n",
            "{\n",
            "}\n",
        )
        .encode_utf16()
        .collect();
        let m = lite_builtin::door::parse(&units, Dialect::LegendPlatform).expect("the model parses");
        let r = resolver::resolve(&m).unwrap();
        let pe = r
            .elements
            .iter()
            .find_map(|e| match e {
                PackageableElement::PrimitiveExtensionDefinition(pe) if pe.qualified_name == "a::P" => Some(pe.clone()),
                _ => None,
            })
            .expect("the extension");
        assert_eq!(pe.base_type_name, j("a::Base"), "its base resolves");
        assert_eq!(
            pe.type_variables.len(),
            1,
            "the rebuilt extension keeps its type variable"
        );
        let text = lite_front::codec::write(&pe.type_variables[0].r#type, false);
        assert!(
            text.contains("\"a::C\""),
            "and its type resolves in the element's scope: {text}"
        );
        let k = class(&r, "a::K");
        assert_eq!(k.type_variables.len(), 1, "a class keeps its type variable");
        let tv = &k.type_variables[0];
        assert_eq!(tv.name, j("k"));
        assert!(tv.pos.is_some(), "with its position");
        let text = lite_front::codec::write(&tv.r#type, false);
        assert!(
            text.contains("\"a::C\""),
            "and a class's own type variable resolves in its scope: {text}"
        );
    });
}
