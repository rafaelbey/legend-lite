// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! `DeclarationTable`: every function declaration the platform knows, one per `FunctionId`. Its sources are the
//! standard library declared upstream, the catalog, and the platform's own modules; the table does not care which,
//! only that one id is one declaration.
//!
//! The same id met twice is the same entity: a catalog native and upstream's declaration of that id are one
//! declaration, and the one with a body is kept. Two different bodies under one id cannot both be kept: the first is,
//! and the id is reported in [`DeclarationTable::duplicates`].
//!
//! Ported from core's `com.legend.platform.DeclarationTable` (2026-11-12, docs/rust-port/PHASE3.md slice 1b). Java's
//! by-id map is a `LinkedHashMap` (a replaced declaration keeps its slot): its order is the table's id order. Its by-FQN
//! map is asked by name only, so it is a hash map here.
//!
//! Main e1ec68ff6f (stage R, R3, 2027-01-02; main's docs/designs/2026-12-20-function-tables-on-demand.md): a table is
//! built whole from its declarations ([`DeclarationTable::of`]): a value, as the catalog's is
//! ([`DeclarationTable::catalog`], built once a process). A model's table is answered when asked
//! ([`DeclarationTable::asked`]), over the catalog's table and the model's declarations ([`Source`]): each answer --
//! one id's declaration, one name's overloads -- is that of the whole table over the catalog's declarations, one per
//! id, then the model's, worked out for that id or name the first time it is asked and kept. What only the whole
//! table answers (`ids`, `size`, `duplicates`, `entries`) builds it, once. Java's two private subclasses (`Whole`,
//! `Asked`) are the two variants of the one type here; its `ConcurrentHashMap`s are [`Memo`]s.

use std::collections::{HashMap, HashSet};
use std::fmt;
use std::sync::{Arc, LazyLock, OnceLock};

use lite_model::linked::LinkedMap;
use lite_model::{Function, FunctionId, JStr};

use crate::memo::Memo;

/// `DeclarationTable.Source`: where a table answered when asked finds the model's declarations, each in the order the
/// whole table would meet them.
pub trait Source: Send + Sync {
    /// The model's declarations with exactly this id, in the order the model met them.
    fn with_id(&self, id: &FunctionId) -> Vec<Function>;

    /// The model's declarations at `fqn`, in the order the model met them.
    fn at(&self, fqn: &JStr) -> Vec<Function>;

    /// Every declaration of the model, in the order it met them.
    fn all(&self) -> Vec<Function>;
}

/// Every function declaration, one per id.
#[derive(Clone, Debug)]
pub struct DeclarationTable(Table);

#[derive(Clone, Debug)]
enum Table {
    Whole(Whole),
    Asked(Arc<Asked>),
}

/// A table built whole: every id's declaration in the order met, every name's in the same order, the duplicates.
#[derive(Clone, Debug)]
struct Whole {
    by_id: Vec<(FunctionId, Function)>,
    index: HashMap<FunctionId, usize>,
    by_fqn: HashMap<JStr, Vec<Function>>,
    duplicates: Vec<JStr>,
}

/// A table answered when asked: each id's and each name's answer worked out the first time it is asked, as the whole
/// table over the catalog's declarations, one per id (its kept ones: a catalog's own duplicates, which the natives'
/// catalog has none of, are not met again), then the model's, answers it.
struct Asked {
    catalog: Arc<DeclarationTable>,
    model: Arc<dyn Source>,
    /// each id asked, its declaration (none: no declaration has it)
    by_id: Memo<FunctionId, Option<Function>>,
    /// each name asked, its declarations
    by_fqn: Memo<JStr, Vec<Function>>,
    /// the whole table, built the first time a whole view is asked
    whole: OnceLock<Whole>,
}

impl fmt::Debug for Asked {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Asked")
            .field("catalog", &self.catalog.size())
            .finish_non_exhaustive()
    }
}

/// The catalog's table, built once a process (at its first use).
static CATALOG: LazyLock<Arc<DeclarationTable>> = LazyLock::new(|| {
    Arc::new(DeclarationTable::of(
        lite_builtin::pure::catalog()
            .all()
            .iter()
            .map(|n| Function::NativeFunctionDefinition(n.clone())),
    ))
});

/// `duplicate(prior, f)`: whether `f`, met after `prior` under one id, is a second, different body: the first is
/// kept, and the id reported.
fn duplicate(prior: &Function, f: &Function) -> bool {
    // `!f.equals(prior)`: Java's record equality, the protocol records' source positions left out
    // (`Function::java_equals`; the derived `!=` read them, so a graph's copy of a boot function parsed elsewhere was
    // a duplicate -- found by the element differential, 2026-11-15)
    matches!(f, Function::FunctionDefinition(_))
        && matches!(prior, Function::FunctionDefinition(_))
        && !f.java_equals(prior)
}

/// `kept(prior, f)`: the declaration an id keeps once `f` is met after `prior` (none before: `f`): the first, unless
/// `f` is a body and `prior` a native -- the bodied declaration is upstream's reference. (`f` is kept too where it is
/// the body `prior` is, met again: the later copy, as Java keeps it.)
fn kept(prior: Option<Function>, f: Function) -> Function {
    match prior {
        None => f,
        Some(prior) if duplicate(&prior, &f) => prior,
        Some(prior) => {
            if matches!(f, Function::FunctionDefinition(_)) {
                f
            } else {
                prior
            }
        }
    }
}

fn whole_of(declarations: impl IntoIterator<Item = Function>) -> Whole {
    let mut by_id: LinkedMap<FunctionId, Function> = LinkedMap::new();
    let mut duplicates = Vec::new();
    for f in declarations {
        let id = FunctionId::of(&f);
        let prior = by_id.get(&id).cloned();
        if let Some(prior) = &prior
            && duplicate(prior, &f)
        {
            // once per further differing body, as main's DeclarationTable.of (stage J, 2026-12-11, rulings 59-60:
            // d64f9a4c65's each-id-once undone, ruling 25's item 7)
            duplicates.push(id.qualified.clone());
        }
        by_id.put(id, kept(prior, f));
    }
    let by_id: Vec<(FunctionId, Function)> = by_id.freeze().to_vec();
    let index = by_id.iter().enumerate().map(|(i, (id, _))| (id.clone(), i)).collect();
    let mut by_fqn: HashMap<JStr, Vec<Function>> = HashMap::new();
    for (_, f) in &by_id {
        by_fqn.entry(f.qualified_name().clone()).or_default().push(f.clone());
    }
    Whole {
        by_id,
        index,
        by_fqn,
        duplicates,
    }
}

impl Whole {
    fn get(&self, id: &FunctionId) -> Option<&Function> {
        self.index.get(id).map(|&i| &self.by_id[i].1)
    }

    fn at(&self, fqn: &JStr) -> &[Function] {
        self.by_fqn.get(fqn).map_or(&[], Vec::as_slice)
    }
}

impl Asked {
    fn get(&self, id: &FunctionId) -> Option<&Function> {
        self.by_id
            .get_or_insert_with(id, || {
                // the id's declarations as the whole table meets them: the catalog's first, then the model's in order
                let mut declaration = self.catalog.get(id).cloned();
                for f in self.model.with_id(id) {
                    declaration = Some(kept(declaration, f));
                }
                declaration
            })
            .as_ref()
    }

    fn at(&self, fqn: &JStr) -> &[Function] {
        self.by_fqn.get_or_insert_with(fqn, || {
            // the whole table's order at a name: its ids in the order first met (the catalog's, then the model's),
            // each id's kept declaration
            let mut out = Vec::new();
            let mut seen = HashSet::new();
            for n in self.catalog.at(fqn) {
                self.keep(FunctionId::of(n), &mut seen, &mut out);
            }
            for f in self.model.at(fqn) {
                self.keep(FunctionId::of(&f), &mut seen, &mut out);
            }
            out
        })
    }

    fn keep(&self, id: FunctionId, seen: &mut HashSet<FunctionId>, out: &mut Vec<Function>) {
        if !seen.contains(&id) {
            if let Some(d) = self.get(&id) {
                out.push(d.clone());
            }
            seen.insert(id);
        }
    }

    fn whole(&self) -> &Whole {
        self.whole.get_or_init(|| {
            let mut all: Vec<Function> = self.catalog.declarations().cloned().collect();
            all.extend(self.model.all());
            whole_of(all)
        })
    }
}

impl DeclarationTable {
    /// `DeclarationTable.of(declarations)`: the table over `declarations`, merged by id.
    pub fn of(declarations: impl IntoIterator<Item = Function>) -> DeclarationTable {
        DeclarationTable(Table::Whole(whole_of(declarations)))
    }

    /// `DeclarationTable.catalog()`: the catalog's table (`Pure.all()`), built once a process.
    pub fn catalog() -> &'static Arc<DeclarationTable> {
        &CATALOG
    }

    /// `DeclarationTable.asked(catalog, model)`: the table over `catalog`'s declarations, one per id in its order,
    /// then `model`'s: each answer the whole table's, worked out when it is asked.
    pub fn asked(catalog: Arc<DeclarationTable>, model: Arc<dyn Source>) -> DeclarationTable {
        DeclarationTable(Table::Asked(Arc::new(Asked {
            catalog,
            model,
            by_id: Memo::new(),
            by_fqn: Memo::new(),
            whole: OnceLock::new(),
        })))
    }

    /// The whole table: this one, or the one a table answered when asked builds the first time a whole view is asked.
    fn whole(&self) -> &Whole {
        match &self.0 {
            Table::Whole(w) => w,
            Table::Asked(a) => a.whole(),
        }
    }

    /// `get(id)`: the declaration with exactly this id, if any.
    pub fn get(&self, id: &FunctionId) -> Option<&Function> {
        match &self.0 {
            Table::Whole(w) => w.get(id),
            Table::Asked(a) => a.get(id),
        }
    }

    /// `at(fqn)`: every declaration at `fqn` (its overloads), in insertion order.
    pub fn at(&self, fqn: &JStr) -> &[Function] {
        match &self.0 {
            Table::Whole(w) => w.at(fqn),
            Table::Asked(a) => a.at(fqn),
        }
    }

    /// `duplicates()`: the ids declared by two different bodies (the first kept), once per later body.
    pub fn duplicates(&self) -> &[JStr] {
        &self.whole().duplicates
    }

    /// `ids()`: every id, in insertion order.
    pub fn ids(&self) -> impl Iterator<Item = &FunctionId> {
        self.whole().by_id.iter().map(|(id, _)| id)
    }

    /// Every id with its declaration, in insertion order.
    pub fn entries(&self) -> &[(FunctionId, Function)] {
        &self.whole().by_id
    }

    /// `size()`.
    pub fn size(&self) -> usize {
        self.whole().by_id.len()
    }

    /// `declarations()`: the table's declarations, one per id, in the order met.
    pub(crate) fn declarations(&self) -> impl Iterator<Item = &Function> {
        self.whole().by_id.iter().map(|(_, f)| f)
    }
}

/// DeclarationTableTest: the table's identity and merge rules.
#[cfg(test)]
mod tests {
    use super::*;
    use crate::testing::{self, LOWER_ID, UPPER_ID, catalog, declare, id, native, on_stack};

    /// A catalog native and upstream's bodied declaration of the same id are one declaration; the bodied one
    /// (upstream's reference) is kept.
    #[test]
    fn one_id_is_one_declaration_and_the_bodied_one_is_kept() {
        on_stack(|| {
            let mut fs = vec![native(&catalog(UPPER_ID))];
            fs.extend(declare(
                "function meta::pure::functions::string::toUpper(source:String[1]):String[1] { $source }",
            ));
            let t = DeclarationTable::of(fs);
            assert_eq!(t.size(), 1);
            assert!(matches!(t.get(&id(UPPER_ID)), Some(Function::FunctionDefinition(_))));
        });
    }

    #[test]
    fn overloads_are_distinct_declarations_at_one_fqn() {
        on_stack(|| {
            let t = testing::both_declarations(declare(
                "function my::pkg::twice(x:Integer[1]):Integer[1] { $x }\n\
                 function my::pkg::twice(x:String[1]):String[1] { $x }",
            ));
            assert_eq!(t.size(), 2);
            assert_eq!(t.at(&JStr::from("my::pkg::twice")).len(), 2);
            assert_eq!(t.at(&JStr::from("my::pkg::thrice")).len(), 0);
        });
    }

    #[test]
    fn the_same_body_twice_is_one_declaration() {
        on_stack(|| {
            let mut fs = declare("function my::pkg::one(x:Integer[1]):Integer[1] { $x }");
            fs.extend(declare("function my::pkg::one(x:Integer[1]):Integer[1] { $x }"));
            assert_eq!(DeclarationTable::of(fs).size(), 1);
        });
    }

    /// Java's `equals` leaves the protocol records' source positions out: one function parsed at two places is one
    /// declaration, never a duplicate (2026-11-15, the element slice: the derived `!=` read the positions, found by
    /// the element differential on a graph's copy of a boot function).
    #[test]
    fn the_same_body_at_two_places_is_one_declaration() {
        on_stack(|| {
            let mut fs = declare("function my::pkg::one(x:Integer[1]):Integer[1] { $x }");
            fs.extend(declare(
                "\n\n   function my::pkg::one(x:Integer[1]):Integer[1]\n{\n  $x\n}",
            ));
            assert_ne!(fs[0], fs[1], "the positions differ");
            assert!(fs[0].java_equals(&fs[1]));
            let t = DeclarationTable::of(fs);
            assert_eq!(t.size(), 1);
            assert!(t.duplicates().is_empty());
        });
    }

    #[test]
    fn two_different_bodies_under_one_id_are_reported_and_the_first_kept() {
        on_stack(|| {
            let mut fs = declare("function my::pkg::one(x:Integer[1]):Integer[1] { $x }");
            fs.extend(declare("function my::pkg::one(x:Integer[1]):Integer[1] { 1 }"));
            let t = testing::both_declarations(fs.clone());
            assert_eq!(t.duplicates(), &[JStr::from("my::pkg::one_Integer_1__Integer_1_")]);
            assert_eq!(t.get(&id("my::pkg::one_Integer_1__Integer_1_")), Some(&fs[0]));
            assert_eq!(t.size(), 1);
        });
    }

    /// Main's `aTableAnsweredWhenAskedAnswersAsTheWholeTable` (e1ec68ff6f): a table answered when asked answers as
    /// the whole table over the same declarations, the catalog's first -- a body under a catalog native's id kept in
    /// the native's place, overloads at one name, the same body twice, two different bodies under one id (the first
    /// kept, reported), a native's overloads beside a model's.
    #[test]
    fn a_table_answered_when_asked_answers_as_the_whole_table() {
        on_stack(|| {
            let catalog = vec![native(&testing::catalog(UPPER_ID)), native(&testing::catalog(LOWER_ID))];
            let mut model = declare(
                "function my::pkg::twice(x:Integer[1]):Integer[1] { $x }\n\
                 function my::pkg::twice(x:String[1]):String[1] { $x }",
            );
            for source in [
                "function meta::pure::functions::string::toUpper(source:String[1]):String[1] { $source }",
                "function meta::pure::functions::string::toLower(source:Integer[1]):Integer[1] { $source }",
                "function my::pkg::one(x:Integer[1]):Integer[1] { $x }",
                "function my::pkg::one(x:Integer[1]):Integer[1] { $x }",
                "function my::pkg::two(x:Integer[1]):Integer[1] { $x }",
                "function my::pkg::two(x:Integer[1]):Integer[1] { 1 }",
            ] {
                model.extend(declare(source));
            }
            let mut all = catalog.clone();
            all.extend(model.iter().cloned());
            let whole = DeclarationTable::of(all);
            assert_eq!(whole.duplicates(), &[JStr::from("my::pkg::two_Integer_1__Integer_1_")]);
            let asked = DeclarationTable::asked(Arc::new(DeclarationTable::of(catalog)), testing::over(model));
            testing::declarations_answer_as_whole(&whole, &asked);
        });
    }

    /// The catalog's table is the whole table over the catalog's natives, built once.
    #[test]
    fn the_catalogs_table_is_built_once() {
        on_stack(|| {
            let t = DeclarationTable::catalog();
            assert_eq!(t.size(), lite_builtin::pure::catalog().all().len());
            assert!(lite_base::same(t, DeclarationTable::catalog()));
            assert!(matches!(
                t.get(&id(UPPER_ID)),
                Some(Function::NativeFunctionDefinition(_))
            ));
        });
    }

    /// The catalog declares each id once: the id spells types by their short names, so two catalog functions that
    /// differ only by a package or a type argument would collide.
    #[test]
    fn the_catalog_declares_each_id_once() {
        on_stack(|| {
            let all = lite_builtin::pure::catalog().all();
            let t = DeclarationTable::of(all.iter().map(native));
            assert_eq!(t.size(), all.len(), "two catalog declarations share an id");
        });
    }
}
