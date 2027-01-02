// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! legend-lite's platform, ported from core's `com.legend.platform` (the layer `platform` of
//! tools/deps/core-layers.txt; docs/rust-port/PHASE3.md, slice 1b, 2026-11-12): every function declaration the platform
//! knows, one per id, and what executes each.
//!
//! - [`core_fn`]: `CoreFn`, the language forms (the closed vocabulary of core structural constructs).
//! - [`feature`]: `Feature`, the engine's execution feature flags.
//! - [`walled_bodies`]: `WalledBodies`, the Pure bodies the platform carries and refuses to compile.
//! - [`declaration_table`]: `DeclarationTable`, every declaration by id.
//! - [`implementation`], [`registrations`], [`implementation_table`]: what executes each declaration, from what the
//!   platform registers.
//! - [`platform_pure`]: `PlatformPure`, the platform's own Pure (the system metamodel's bodies).
//!
//! Java's semantics exactly: a map Java keeps in a hash map is a hash map here, never iterated where its order would be
//! seen; a `LinkedHashMap` is a [`lite_model::linked::LinkedMap`]; a `Set.of` is answered in declaration order. An
//! exception a caller sees is a `Result` with Java's class and message ([`lite_error::CompileError`] for a
//! `com.legend.error` one, [`implementation::IllegalArgument`] for the JDK's); a class-initialization failure is a panic
//! with Java's message. Held to Java's answers by `tests/platform_tables.rs` over
//! rust/oracles/builtin/platform-tables.tsv.

#![forbid(unsafe_code)]

/// Java's `a + b + ...` over strings, as a [`lite_model::JStr`] of the parts' UTF-16 units (lite-model's `cat!`, which
/// names the protocol crate by its path, written over lite-model's own re-export).
macro_rules! cat {
    ($($part:expr),* $(,)?) => {{
        let mut out: Vec<u16> = Vec::new();
        $( lite_model::text::Units::push_to(&$part, &mut out); )*
        lite_model::JStr(out)
    }};
}

pub mod core_fn;
pub mod declaration_table;
pub mod feature;
pub mod implementation;
pub mod implementation_table;
mod memo;
pub mod platform_pure;
pub mod registrations;
pub mod walled_bodies;

pub use core_fn::CoreFn;
pub use declaration_table::DeclarationTable;
pub use feature::Feature;
pub use implementation::{Form, IllegalArgument, Implementation, Intrinsic, Position, Reason, Refused};
pub use implementation_table::ImplementationTable;
pub use platform_pure::AdoptError;
pub use registrations::Registrations;
pub use walled_bodies::{Kind, Wall};

/// The unit tests' declarations: the catalog's natives by id and a text's functions (the Java tests' `Engine.model`,
/// the engine's dialect). Each runs on the parse stack: the catalog parses its declarations on first read.
#[cfg(test)]
pub(crate) mod testing {
    use std::sync::Arc;

    use lite_front::doors::Dialect;
    use lite_model::{Function, FunctionId, JStr, NativeFunctionDefinition};

    pub const UPPER_ID: &str = "meta::pure::functions::string::toUpper_String_1__String_1_";
    pub const LOWER_ID: &str = "meta::pure::functions::string::toLower_String_1__String_1_";

    /// `Pure.nativeFunctionById(id)`, required.
    pub fn catalog(id: &str) -> Arc<NativeFunctionDefinition> {
        lite_builtin::pure::catalog()
            .native_function_by_id(&JStr::from(id))
            .unwrap_or_else(|| panic!("{id}"))
            .def()
            .clone()
    }

    pub fn native(n: &Arc<NativeFunctionDefinition>) -> Function {
        Function::NativeFunctionDefinition(n.clone())
    }

    pub fn id(qualified: &str) -> FunctionId {
        FunctionId::new(JStr::from(qualified))
    }

    pub fn fqn(n: &Arc<NativeFunctionDefinition>) -> JStr {
        n.qualified_name.clone()
    }

    /// The functions of `source` at the engine's dialect.
    pub fn declare(source: &str) -> Vec<Function> {
        let units: Vec<u16> = source.encode_utf16().collect();
        lite_builtin::door::parse(&units, Dialect::LegendEngine)
            .unwrap_or_else(|e| panic!("{source}: {e:?}"))
            .elements
            .iter()
            .filter_map(|e| e.as_function())
            .collect()
    }

    /// `work` on the parser's deep stack.
    pub fn on_stack<T: Send>(work: impl FnOnce() -> T + Send) -> T {
        lite_front::doors::on_parse_stack(work)
    }

    // ---- main's test helper `AskedTables` (e1ec68ff6f): the tables answered when asked, held to the whole tables
    // built from the same declarations -- every id's declaration and row, every name's declarations in order, an id
    // and a name no declaration has, and then the whole views, asked of the table answered when asked last (they
    // build it whole).

    use crate::declaration_table::Source;
    use crate::{DeclarationTable, ImplementationTable, Registrations};

    struct Over(Vec<Function>);

    impl Source for Over {
        fn with_id(&self, id: &FunctionId) -> Vec<Function> {
            self.0.iter().filter(|f| FunctionId::of(f) == *id).cloned().collect()
        }

        fn at(&self, fqn: &JStr) -> Vec<Function> {
            self.0.iter().filter(|f| f.qualified_name() == fqn).cloned().collect()
        }

        fn all(&self) -> Vec<Function> {
            self.0.clone()
        }
    }

    /// `AskedTables.over(model)`: a model's declarations over a list, each in its order.
    pub fn over(model: Vec<Function>) -> Arc<dyn Source> {
        Arc::new(Over(model))
    }

    /// `AskedTables.askedOver(model)`: the table answered when asked over `model`'s declarations alone (an empty
    /// catalog).
    pub fn asked_over(model: Vec<Function>) -> DeclarationTable {
        DeclarationTable::asked(Arc::new(DeclarationTable::of(Vec::new())), over(model))
    }

    /// Java's `assertSame`: the one record, not an equal one.
    fn same(a: &Function, b: &Function) -> bool {
        match (a, b) {
            (Function::FunctionDefinition(a), Function::FunctionDefinition(b)) => lite_base::same(a, b),
            (Function::NativeFunctionDefinition(a), Function::NativeFunctionDefinition(b)) => lite_base::same(a, b),
            _ => false,
        }
    }

    /// `AskedTables.both(declarations)`: the whole table over `declarations` (all of them the model's) and the one
    /// answered when asked over them: the latter held to the former; the whole one answered.
    pub fn both_declarations(declarations: Vec<Function>) -> DeclarationTable {
        let whole = DeclarationTable::of(declarations.iter().cloned());
        declarations_answer_as_whole(&whole, &asked_over(declarations));
        whole
    }

    /// `AskedTables.answersAsWhole(whole, asked)`: `asked` answers as `whole` -- each id's declaration (the same
    /// record), each name's declarations (the same records, in order), an absent id and name, then the whole views.
    pub fn declarations_answer_as_whole(whole: &DeclarationTable, asked: &DeclarationTable) {
        let mut names: Vec<&JStr> = Vec::new();
        for id in whole.ids() {
            let d = whole.get(id).expect("a declared id");
            assert!(
                asked.get(id).is_some_and(|a| same(d, a)),
                "the declaration of {}",
                id.qualified.lossy()
            );
            if !names.contains(&d.qualified_name()) {
                names.push(d.qualified_name());
            }
        }
        for name in names {
            let (w, a) = (whole.at(name), asked.at(name));
            assert_eq!(w.len(), a.len(), "the declarations at {}", name.lossy());
            for (i, (w, a)) in w.iter().zip(a).enumerate() {
                assert!(same(w, a), "the declarations at {}, place {i}", name.lossy());
            }
        }
        assert_eq!(asked.get(&id("no::such::fn_Integer_1__Integer_1_")), None);
        assert!(asked.at(&JStr::from("no::such::fn")).is_empty());
        assert!(asked.at(&JStr::from("bare")).is_empty());
        // the whole views last: they build the table answered when asked whole
        assert_eq!(whole.ids().collect::<Vec<_>>(), asked.ids().collect::<Vec<_>>());
        assert_eq!(whole.size(), asked.size());
        assert_eq!(whole.duplicates(), asked.duplicates());
        assert_eq!(whole.entries().len(), asked.entries().len());
        for ((wi, w), (ai, a)) in whole.entries().iter().zip(asked.entries()) {
            assert!(wi == ai && same(w, a), "the entry of {}", wi.qualified.lossy());
        }
    }

    /// `AskedTables.both(declarations, registrations)`: the whole table over `declarations` from `registrations`, and
    /// the one answered when asked over the same: the latter held to the former; the whole one answered.
    pub fn both(declarations: Vec<Function>, registrations: &Registrations) -> ImplementationTable {
        let declared = DeclarationTable::of(declarations.iter().cloned());
        let whole = ImplementationTable::build(&declared, registrations);
        let asked = ImplementationTable::asked(asked_over(declarations), Arc::new(registrations.clone()));
        rows_answer_as_whole(&whole, &asked, &declared);
        whole
    }

    /// `AskedTables.answersAsWhole(whole, asked, declarations)`: `asked` answers as `whole`, both over
    /// `declarations` -- each id's row, an absent id, then the whole views (the rows in order, the dangling, the
    /// conflicts, the walled members).
    pub fn rows_answer_as_whole(
        whole: &ImplementationTable,
        asked: &ImplementationTable,
        declarations: &DeclarationTable,
    ) {
        for id in declarations.ids() {
            assert_eq!(whole.of(id), asked.of(id), "the row of {}", id.qualified.lossy());
            let d = declarations.get(id).expect("a declared id");
            assert_eq!(whole.row_of(d), asked.row_of(d), "rowOf {}", id.qualified.lossy());
            assert_eq!(
                whole.runs_by_rule(Some(d)),
                asked.runs_by_rule(Some(d)),
                "runsByRule {}",
                id.qualified.lossy()
            );
        }
        assert_eq!(asked.of(&id("no::such::fn_Integer_1__Integer_1_")), None);
        assert_eq!(whole.rows(), asked.rows());
        assert_eq!(whole.dangling(), asked.dangling());
        assert_eq!(whole.conflicts(), asked.conflicts());
        assert_eq!(whole.member_walls(), asked.member_walls());
    }
}
