// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! `ImplementationTable`: what executes every declaration -- one [`Implementation`] per `FunctionId` of a
//! [`DeclarationTable`], total by construction.
//!
//! Built only from explicit [`Registrations`], each read exactly: a lowering key is matched to the declaration whose
//! id it is (whole, never parsed); a family member's overloads are definitions; a form, a wall, a walled body and a
//! subsumed program name exact FQNs, and apply to every declaration there. A declaration no registration names takes
//! the default of its kind -- `Unimplemented` when it is a native; when it has a body, `Body`, unless the catalog
//! declares a function at its FQN or the platform implements one there in its own Pure: then it is a version of a
//! function the platform declares, with no row of its own, and is refused (`NO_ROW`) unless a decision names its id.
//!
//! A registration that names nothing the table declares is dangling; two registrations that cannot both hold are
//! conflicts. Both are reported, never resolved silently.
//!
//! Main e1ec68ff6f (stage R, R3, 2027-01-02; main's docs/designs/2026-12-20-function-tables-on-demand.md): a table is
//! built whole ([`ImplementationTable::build`]): a value, as the lowering's table over the catalog alone is. A model's
//! table is answered when asked ([`ImplementationTable::asked`]): its row for an id is the whole table's, decided for
//! that id the first time it is asked and kept. Both decide a row by one rule ([`decide`]) from the registrations'
//! rules ([`Rules`], derived when a table is made). What only the whole table answers (`rows`, `dangling`,
//! `conflicts`, `member_walls`) builds it, once. Java's two private subclasses (`Whole`, `Asked`) are the two
//! variants of the one type here.
//!
//! Ported from core's `com.legend.platform.ImplementationTable` (2026-11-12, docs/rust-port/PHASE3.md slice 1b): the
//! rows in declaration order, the reports in the order the registrations are read, each message Java's text -- a set
//! as Java's `toString` writes it (`[SCALAR, AGGREGATE]`; a family as its class, `class
//! com.legend.builtin.NativeFn$Verdict`). The builder's maps keyed by id are asked by id only, never iterated, so they
//! are hash maps here; a set an id collects keeps Java's order (an `EnumSet`'s enum order, a `LinkedHashSet`'s first
//! one).

use std::collections::{HashMap, HashSet};
use std::fmt;
use std::hash::Hash;
use std::sync::{Arc, OnceLock};

use lite_builtin::native_fn::Family;
use lite_model::{ClassMember, Function, FunctionId, JStr, SynthHat};

use crate::core_fn::CoreFn;
use crate::declaration_table::DeclarationTable;
use crate::implementation::{Form, Implementation, Intrinsic, Position, Reason, Refused};
use crate::memo::Memo;
use crate::registrations::Registrations;
use crate::walled_bodies::{Kind, Wall};

/// What executes every declaration of a table.
#[derive(Clone, Debug)]
pub struct ImplementationTable(Table);

#[derive(Clone, Debug)]
enum Table {
    Whole(Whole),
    Asked(Arc<Asked>),
}

/// A table built whole: every declared id's row, and what its registrations name that nothing declares.
#[derive(Clone, Debug)]
struct Whole {
    rows: Vec<(FunctionId, Implementation)>,
    index: HashMap<FunctionId, usize>,
    dangling: Vec<JStr>,
    conflicts: Vec<JStr>,
    member_walls: Vec<JStr>,
}

/// A table answered when asked: each id's row decided the first time it is asked, as the whole table over the same
/// declarations decides it.
struct Asked {
    declarations: DeclarationTable,
    registrations: Arc<Registrations>,
    rules: Rules,
    /// the names this table's functions of the platform's own Pure sit at, worked out when it is made
    platform_pure_fqns: HashSet<JStr>,
    /// each id asked, its row (none: the table does not declare it)
    rows: Memo<FunctionId, Option<Implementation>>,
    /// the whole table, built the first time a whole view is asked
    whole: OnceLock<Whole>,
}

impl fmt::Debug for Asked {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Asked")
            .field("declarations", &self.declarations)
            .finish_non_exhaustive()
    }
}

/// THE REGISTRATIONS' RULES, by id and by name, derived once a table: what [`decide`] reads for a declaration,
/// whichever table asks. A form, a wall, a walled body and a subsumed program name an FQN and apply to every
/// declaration there; a lowering key, a family's overload, a refused version, the platform's own Pure and an upstream
/// body name an id. (Java's `Rules` keeps the registrations too, `from`; what `decide` reads of them is copied here:
/// the members, the platform's own Pure, the upstream bodies.)
struct Rules {
    positions: HashMap<FunctionId, Vec<Position>>,
    families: HashMap<FunctionId, Vec<Family>>,
    /// each FQN's form: the last registered there (two forms on one declaration are a conflict, reported by the whole
    /// table)
    forms: HashMap<JStr, CoreFn>,
    /// each FQN's refusal: a walled native's, then a walled body's, then a subsumed program's, the later kept
    refused_at: HashMap<JStr, Refused>,
    refused_versions: HashMap<FunctionId, Refused>,
    /// the FQNs the catalog declares a function at
    catalog_fqns: HashSet<JStr>,
    /// per implementer family, the class members it implements, in the registrations' order
    members: Vec<(Family, Vec<ClassMember>)>,
    platform_pure: HashSet<FunctionId>,
    upstream_bodies: HashSet<FunctionId>,
}

impl Rules {
    fn of(r: &Registrations) -> Rules {
        let mut positions: HashMap<FunctionId, Vec<Position>> = HashMap::new();
        for (position, ids) in r.lowering_keys.iter() {
            for id in ids {
                enum_set_add(positions.entry(id.clone()).or_default(), *position);
            }
        }
        let mut families: HashMap<FunctionId, Vec<Family>> = HashMap::new();
        for (family, overloads) in r.families.iter() {
            for o in overloads {
                let id = FunctionId::of(&Function::NativeFunctionDefinition(o.clone()));
                linked_set_add(families.entry(id).or_default(), *family);
            }
        }
        let mut forms: HashMap<JStr, CoreFn> = HashMap::new();
        for (form, fqns) in r.forms.iter() {
            for fqn in fqns {
                forms.insert(fqn.clone(), *form);
            }
        }
        let mut refused_at: HashMap<JStr, Refused> = HashMap::new();
        for (fqn, why) in r.walled_natives.iter() {
            refused_at.insert(
                fqn.clone(),
                Refused {
                    reason: Reason::CANNOT_IMPLEMENT,
                    why: why.clone(),
                },
            );
        }
        for (fqn, wall) in r.walled_bodies.iter() {
            refused_at.insert(fqn.clone(), refused_of(wall));
        }
        for fqn in &r.subsumed {
            refused_at.insert(
                fqn.clone(),
                Refused {
                    reason: Reason::MOOT,
                    why: JStr::from("subsumed: its value is never needed on this platform"),
                },
            );
        }
        Rules {
            positions,
            families,
            forms,
            refused_at,
            refused_versions: r
                .refused_versions
                .iter()
                .map(|(id, wall)| (id.clone(), refused_of(wall)))
                .collect(),
            catalog_fqns: r.catalog.iter().map(|n| n.qualified_name.clone()).collect(),
            members: r.members.iter().map(|(f, ms)| (*f, ms.clone())).collect(),
            platform_pure: r.platform_pure.iter().cloned().collect(),
            upstream_bodies: r.upstream_bodies.iter().map(|(id, _)| id.clone()).collect(),
        }
    }
}

static BODY: Implementation = Implementation::Body;
static UNIMPLEMENTED: Implementation = Implementation::Unimplemented;

/// The members of a list Java holds as a set, each once, at its first place.
fn as_set<T: Eq + Hash>(values: &[T]) -> impl Iterator<Item = &T> {
    let mut seen = HashSet::new();
    values.iter().filter(move |v| seen.insert(*v))
}

/// An `EnumSet`'s `add`: the members kept in their enum's order.
fn enum_set_add<T: Ord + Copy>(set: &mut Vec<T>, v: T) {
    if let Err(at) = set.binary_search(&v) {
        set.insert(at, v);
    }
}

/// A `LinkedHashSet`'s `add`: a new member appended.
fn linked_set_add<T: PartialEq>(set: &mut Vec<T>, v: T) {
    if !set.contains(&v) {
        set.push(v);
    }
}

/// A family as Java's `Class.toString` writes it.
fn family_class(f: Family) -> String {
    format!("class com.legend.builtin.NativeFn${}", f.name())
}

/// A set as Java's `AbstractCollection.toString` writes it: `[a, b]`.
fn set_text(members: impl Iterator<Item = String>) -> String {
    format!("[{}]", members.collect::<Vec<_>>().join(", "))
}

fn positions_text(ps: &[Position]) -> String {
    set_text(ps.iter().map(|p| p.name().to_owned()))
}

fn families_text(fs: &[Family]) -> String {
    set_text(fs.iter().map(|&f| family_class(f)))
}

fn reason_of(kind: Kind) -> Reason {
    match kind {
        Kind::ENGINE_MACHINERY => Reason::ENGINE_MACHINERY,
        Kind::CANNOT_IMPLEMENT => Reason::CANNOT_IMPLEMENT,
    }
}

fn refused_of(wall: &Wall) -> Refused {
    Refused {
        reason: reason_of(wall.kind),
        why: wall.why.clone(),
    }
}

fn whole_of(declarations: &DeclarationTable, registrations: &Registrations, rules: &Rules) -> Whole {
    let mut dangling: Vec<JStr> = Vec::new();
    let mut conflicts: Vec<JStr> = Vec::new();
    let mut member_walls: Vec<JStr> = Vec::new();

    // the lowering registers by identity: a key is a declaration's id, matched whole against the declarations
    for (position, ids) in registrations.lowering_keys.iter() {
        for id in as_set(ids) {
            if declarations.get(id).is_none() {
                dangling.push(cat!(position.name(), " ", &id.qualified));
            }
        }
    }

    // the implementer families: each member's overloads are definitions
    for (family, overloads) in registrations.families.iter() {
        for o in overloads {
            let id = FunctionId::of(&Function::NativeFunctionDefinition(o.clone()));
            if declarations.get(&id).is_none() {
                dangling.push(cat!(family.name(), " ", &id.qualified));
            }
        }
    }

    // the language forms: every overload at each FQN a form owns; two forms on one declaration a conflict
    let mut forms: HashMap<FunctionId, CoreFn> = HashMap::new();
    for (form, fqns) in registrations.forms.iter() {
        for fqn in as_set(fqns) {
            let at = declarations.at(fqn);
            if at.is_empty() {
                dangling.push(cat!("CoreFn.", form.name(), " ", fqn));
            }
            for f in at {
                let id = FunctionId::of(f);
                if let Some(prior) = forms.insert(id.clone(), *form)
                    && prior != *form
                {
                    conflicts.push(cat!(&id.qualified, ": forms ", prior.name(), " and ", form.name()));
                }
            }
        }
    }

    // the refusals: a name that declares nothing is dangling; a walled class member body (a lifted derived property
    // or constraint), not a function declaration, is reported apart
    for (fqn, _) in registrations.walled_natives.iter() {
        if declarations.at(fqn).is_empty() {
            dangling.push(cat!("walled native ", fqn));
        }
    }
    for (fqn, _) in registrations.walled_bodies.iter() {
        if declarations.at(fqn).is_empty() {
            member_walls.push(fqn.clone());
        }
    }
    for fqn in as_set(&registrations.subsumed) {
        if declarations.at(fqn).is_empty() {
            dangling.push(cat!("subsumed ", fqn));
        }
    }

    // the platform's own Pure: an id the table does not declare is dangling
    for id in as_set(&registrations.platform_pure) {
        if declarations.get(id).is_none() {
            dangling.push(cat!("platform's own Pure ", &id.qualified));
        }
    }
    let platform_pure_fqns = platform_pure_fqns(declarations, registrations);
    // the decisions on the other versions at those names, by id
    for (id, _) in registrations.upstream_bodies.iter() {
        if !matches!(declarations.get(id), Some(Function::FunctionDefinition(_))) {
            dangling.push(cat!("upstream body ", &id.qualified));
        }
    }
    for (id, _) in registrations.refused_versions.iter() {
        if declarations.get(id).is_none() {
            dangling.push(cat!("refused version ", &id.qualified));
        }
    }

    // one row per declaration
    let mut rows: Vec<(FunctionId, Implementation)> = Vec::with_capacity(declarations.size());
    for (id, declaration) in declarations.entries() {
        let row = decide(id, declaration, rules, &platform_pure_fqns, Some(&mut conflicts));
        rows.push((id.clone(), row));
    }
    let index = rows.iter().enumerate().map(|(i, (id, _))| (id.clone(), i)).collect();
    Whole {
        rows,
        index,
        dangling,
        conflicts,
        member_walls,
    }
}

/// `platformPureFqns`: the names `declarations`' functions of the platform's own Pure sit at: with the catalog's
/// names (the rules'), where a version of a function the platform declares sits.
fn platform_pure_fqns(declarations: &DeclarationTable, registrations: &Registrations) -> HashSet<JStr> {
    registrations
        .platform_pure
        .iter()
        .filter_map(|id| declarations.get(id))
        .map(|f| f.qualified_name().clone())
        .collect()
}

/// THE ROW of the declared `id` (its declaration `decl`), from the registrations' rules: a form, else a refusal, else
/// the platform's own Pure, else a registered implementation, else an upstream body decided, else the default of its
/// kind. Where two registrations cannot both hold, the conflict is reported into `conflicts` (a whole table's), and
/// the row is the first that applies. Both tables decide by this, whole or asked.
fn decide(
    id: &FunctionId,
    decl: &Function,
    rules: &Rules,
    platform_pure_fqns: &HashSet<JStr>,
    conflicts: Option<&mut Vec<JStr>>,
) -> Implementation {
    let none: Vec<Position> = Vec::new();
    let ps = rules.positions.get(id).unwrap_or(&none);
    let mut fs: Vec<Family> = rules.families.get(id).cloned().unwrap_or_default();
    // the class members a family implements: a lifted derived-property declaration whose provenance names a
    // registered member, after the families its id is an overload of
    if let Function::FunctionDefinition(fd) = decl
        && let Some(s) = &fd.synthesized_from
        && s.hat == SynthHat::PROP
    {
        let member = ClassMember {
            owner: s.owner_fqn.clone(),
            name: s.member_name.clone(),
        };
        for (family, members) in &rules.members {
            if members.contains(&member) {
                linked_set_add(&mut fs, *family);
            }
        }
    }
    let fs = &fs;
    let form = rules.forms.get(decl.qualified_name()).copied();
    let refusal = rules
        .refused_versions
        .get(id)
        .or_else(|| rules.refused_at.get(decl.qualified_name()));
    let implemented = !ps.is_empty() || !fs.is_empty();
    let own_pure = rules.platform_pure.contains(id);
    let decided_body = rules.upstream_bodies.contains(id) && matches!(decl, Function::FunctionDefinition(_));
    let other = || {
        if own_pure {
            "the platform's own Pure"
        } else {
            "an upstream body"
        }
    };
    let mut conflicts = conflicts;
    let mut conflict = |text: JStr| {
        if let Some(conflicts) = conflicts.as_deref_mut() {
            conflicts.push(text);
        }
    };
    if let Some(form) = form {
        if let Some(refusal) = refusal {
            conflict(cat!(
                &id.qualified,
                ": form ",
                form.name(),
                " and a refusal (",
                refusal.reason.name(),
                ")"
            ));
        }
        if own_pure || decided_body {
            conflict(cat!(&id.qualified, ": form ", form.name(), " and ", other()));
        }
        return Implementation::Form(Form::new(form, ps, fs));
    }
    if let Some(refusal) = refusal {
        if implemented {
            conflict(cat!(
                &id.qualified,
                ": refused (",
                refusal.reason.name(),
                ") and implemented ",
                positions_text(ps),
                " ",
                families_text(fs)
            ));
        }
        if own_pure || decided_body {
            conflict(cat!(
                &id.qualified,
                ": refused (",
                refusal.reason.name(),
                ") and ",
                other()
            ));
        }
        return Implementation::Refused(refusal.clone());
    }
    if own_pure {
        if implemented {
            conflict(cat!(
                &id.qualified,
                ": the platform's own Pure and implemented ",
                positions_text(ps),
                " ",
                families_text(fs)
            ));
        } else if decided_body {
            conflict(cat!(&id.qualified, ": the platform's own Pure and an upstream body"));
        }
        return Implementation::PlatformPure;
    }
    if implemented {
        if decided_body {
            conflict(cat!(
                &id.qualified,
                ": implemented ",
                positions_text(ps),
                " ",
                families_text(fs),
                " and an upstream body"
            ));
        }
        return Implementation::Intrinsic(
            Intrinsic::new(ps, fs).expect("an implemented declaration has a position or a family"),
        );
    }
    if decided_body {
        return Implementation::Body;
    }
    if let Function::FunctionDefinition(fd) = decl {
        return if rules.catalog_fqns.contains(&fd.qualified_name) || platform_pure_fqns.contains(&fd.qualified_name) {
            Implementation::Refused(Refused {
                reason: Reason::NO_ROW,
                why: cat!(
                    "the version ",
                    &id.qualified,
                    " of a function the platform declares has no row of its own (upstream's body is the",
                    " spec, not this platform's implementation)"
                ),
            })
        } else {
            Implementation::Body
        };
    }
    Implementation::Unimplemented
}

impl Asked {
    fn of(&self, id: &FunctionId) -> Option<&Implementation> {
        self.rows
            .get_or_insert_with(id, || {
                self.declarations
                    .get(id)
                    .map(|decl| decide(id, decl, &self.rules, &self.platform_pure_fqns, None))
            })
            .as_ref()
    }

    fn whole(&self) -> &Whole {
        self.whole
            .get_or_init(|| whole_of(&self.declarations, &self.registrations, &self.rules))
    }
}

impl ImplementationTable {
    /// `ImplementationTable.build(declarations, registrations)`: the table over `declarations`, from `registrations`.
    pub fn build(declarations: &DeclarationTable, registrations: &Registrations) -> ImplementationTable {
        ImplementationTable(Table::Whole(whole_of(
            declarations,
            registrations,
            &Rules::of(registrations),
        )))
    }

    /// `ImplementationTable.asked(declarations, registrations)`: the table over `declarations`, from `registrations`,
    /// each row the whole table's, decided when it is asked.
    pub fn asked(declarations: DeclarationTable, registrations: Arc<Registrations>) -> ImplementationTable {
        let rules = Rules::of(&registrations);
        let platform_pure_fqns = platform_pure_fqns(&declarations, &registrations);
        ImplementationTable(Table::Asked(Arc::new(Asked {
            declarations,
            registrations,
            rules,
            platform_pure_fqns,
            rows: Memo::new(),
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

    /// `of(id)`: the implementation of the declaration `id`, if the table declares it.
    pub fn of(&self, id: &FunctionId) -> Option<&Implementation> {
        match &self.0 {
            Table::Whole(w) => w.index.get(id).map(|&i| &w.rows[i].1),
            Table::Asked(a) => a.of(id),
        }
    }

    /// `rowOf(declaration)`: the row for `declaration`, or -- for one outside this table -- the default of its kind:
    /// `Body` for a body, `Unimplemented` for a native. A lowering with no model behind it meets such declarations.
    pub fn row_of(&self, declaration: &Function) -> &Implementation {
        match self.of(&FunctionId::of(declaration)) {
            Some(row) => row,
            None => match declaration {
                Function::FunctionDefinition(_) => &BODY,
                Function::NativeFunctionDefinition(_) => &UNIMPLEMENTED,
            },
        }
    }

    /// `runsByRule(declaration)`: whether the platform runs `declaration` by its own rule or form (never by the
    /// declaration's body); false for none or an undeclared one.
    pub fn runs_by_rule(&self, declaration: Option<&Function>) -> bool {
        declaration.is_some_and(|d| Implementation::by_rule(self.of(&FunctionId::of(d))))
    }

    /// `rows()`: every row, in declaration order.
    pub fn rows(&self) -> &[(FunctionId, Implementation)] {
        &self.whole().rows
    }

    /// `dangling()`: the registrations naming nothing the table declares.
    pub fn dangling(&self) -> &[JStr] {
        &self.whole().dangling
    }

    /// `conflicts()`: the registrations that cannot both hold.
    pub fn conflicts(&self) -> &[JStr] {
        &self.whole().conflicts
    }

    /// `memberWalls()`: the walled class-member bodies (lifted derived properties, constraints): walls that are not
    /// function rows.
    pub fn member_walls(&self) -> &[JStr] {
        &self.whole().member_walls
    }
}

/// ImplementationTableTest: every path of the table builder, over hand-written registrations.
#[cfg(test)]
mod tests {
    use lite_model::linked::LinkedMap;

    use super::*;
    use crate::testing::{LOWER_ID, UPPER_ID, catalog, declare, fqn, id, native, on_stack};

    /// Main's `AskedTables.both` (e1ec68ff6f): the whole table, the one answered when asked over the same held to it.
    fn table(declared: Vec<Function>, registrations: &Registrations) -> ImplementationTable {
        crate::testing::both(declared, registrations)
    }

    fn texts(values: &[JStr]) -> Vec<String> {
        values.iter().map(JStr::lossy).collect()
    }

    #[test]
    fn defaults_are_body_for_a_body_and_unimplemented_for_a_native() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let mut ds = vec![native(&upper)];
            ds.extend(declare("function my::pkg::twice(x:Integer[1]):Integer[1] { $x }"));
            let t = table(ds, &Registrations::of_catalog(vec![upper]));
            assert_eq!(t.rows().len(), 2);
            assert_eq!(t.of(&id(UPPER_ID)), Some(&Implementation::Unimplemented));
            assert_eq!(
                t.of(&id("my::pkg::twice_Integer_1__Integer_1_")),
                Some(&Implementation::Body)
            );
            assert!(t.dangling().is_empty());
            assert!(t.conflicts().is_empty());
        });
    }

    #[test]
    fn a_lowering_key_is_matched_to_its_catalog_definition_whole() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let r = Registrations {
                lowering_keys: LinkedMap::of([(Position::SCALAR, vec![FunctionId::of(&native(&upper))])]),
                ..Registrations::of_catalog(vec![upper.clone()])
            };
            let t = table(vec![native(&upper)], &r);
            let Some(Implementation::Intrinsic(row)) = t.of(&id(UPPER_ID)) else {
                panic!("an intrinsic")
            };
            assert_eq!(row.positions(), &[Position::SCALAR]);
        });
    }

    #[test]
    fn a_key_no_declaration_has_is_dangling() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let r = Registrations {
                lowering_keys: LinkedMap::of([(Position::SCALAR, vec![id("no::such::function_String_1__String_1_")])]),
                ..Registrations::of_catalog(vec![upper.clone()])
            };
            let t = table(vec![native(&upper)], &r);
            assert_eq!(t.dangling().len(), 1);
            assert!(t.dangling()[0].lossy().contains("no::such::function"));
        });
    }

    #[test]
    fn a_family_member_and_a_form_are_read_from_their_definitions_and_fqns() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let lower = catalog(LOWER_ID);
            let r = Registrations {
                families: LinkedMap::of([(Family::Verdict, vec![upper.clone()])]),
                forms: LinkedMap::of([(CoreFn::FILTER, vec![fqn(&lower)])]),
                ..Registrations::of_catalog(vec![upper.clone(), lower.clone()])
            };
            let t = table(vec![native(&upper), native(&lower)], &r);
            let Some(Implementation::Intrinsic(u)) = t.of(&id(UPPER_ID)) else {
                panic!("an intrinsic")
            };
            assert_eq!(u.families(), &[Family::Verdict]);
            let Some(Implementation::Form(l)) = t.of(&id(LOWER_ID)) else {
                panic!("a form")
            };
            assert_eq!(l.form(), CoreFn::FILTER);
            assert!(t.conflicts().is_empty());
        });
    }

    #[test]
    fn a_form_that_also_has_a_rule_keeps_it_as_its_delegate() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let r = Registrations {
                lowering_keys: LinkedMap::of([(Position::SCALAR, vec![FunctionId::of(&native(&upper))])]),
                forms: LinkedMap::of([(CoreFn::MAP, vec![fqn(&upper)])]),
                ..Registrations::of_catalog(vec![upper.clone()])
            };
            let t = table(vec![native(&upper)], &r);
            let Some(Implementation::Form(f)) = t.of(&id(UPPER_ID)) else {
                panic!("a form")
            };
            assert_eq!(f.also_lowered(), &[Position::SCALAR]);
            assert!(t.conflicts().is_empty());
        });
    }

    #[test]
    fn a_refusal_beside_an_implementation_is_a_conflict() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let r = Registrations {
                lowering_keys: LinkedMap::of([(Position::SCALAR, vec![FunctionId::of(&native(&upper))])]),
                walled_natives: LinkedMap::of([(fqn(&upper), JStr::from("an effect"))]),
                ..Registrations::of_catalog(vec![upper.clone()])
            };
            let t = table(vec![native(&upper)], &r);
            assert_eq!(
                texts(t.conflicts()),
                [format!(
                    "{UPPER_ID}: refused (CANNOT_IMPLEMENT) and implemented [SCALAR] []"
                )]
            );
            assert!(matches!(t.of(&id(UPPER_ID)), Some(Implementation::Refused(_))));
        });
    }

    #[test]
    fn two_forms_on_one_declaration_is_a_conflict() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let r = Registrations {
                forms: LinkedMap::of([(CoreFn::MAP, vec![fqn(&upper)]), (CoreFn::FILTER, vec![fqn(&upper)])]),
                ..Registrations::of_catalog(vec![upper.clone()])
            };
            let t = table(vec![native(&upper)], &r);
            assert_eq!(texts(t.conflicts()), [format!("{UPPER_ID}: forms MAP and FILTER")]);
            // the later form is the row's, as Java's map put leaves it
            assert!(matches!(t.of(&id(UPPER_ID)), Some(Implementation::Form(f)) if f.form() == CoreFn::FILTER));
        });
    }

    #[test]
    fn refusals_carry_their_kind_and_walled_members_are_reported_apart() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let mut ds = vec![native(&upper)];
            ds.extend(declare("function my::pkg::printer(x:Integer[1]):Integer[1] { $x }"));
            let r = Registrations {
                walled_natives: LinkedMap::of([(fqn(&upper), JStr::from("an effect"))]),
                walled_bodies: LinkedMap::of([
                    (
                        JStr::from("my::pkg::printer"),
                        Wall::new(Kind::ENGINE_MACHINERY, "the printer"),
                    ),
                    (
                        JStr::from("my::pkg::Cls$prop$derived"),
                        Wall::new(Kind::CANNOT_IMPLEMENT, "x"),
                    ),
                ]),
                ..Registrations::of_catalog(vec![upper.clone()])
            };
            let t = table(ds, &r);
            let Some(Implementation::Refused(walled_native)) = t.of(&id(UPPER_ID)) else {
                panic!("refused")
            };
            assert_eq!(walled_native.reason, Reason::CANNOT_IMPLEMENT);
            let Some(Implementation::Refused(body)) = t.of(&id("my::pkg::printer_Integer_1__Integer_1_")) else {
                panic!("refused")
            };
            assert_eq!(body.reason, Reason::ENGINE_MACHINERY);
            assert_eq!(texts(t.member_walls()), ["my::pkg::Cls$prop$derived"]);
            assert!(t.dangling().is_empty());
        });
    }

    #[test]
    fn a_subsumed_fqn_no_declaration_has_is_dangling() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let r = Registrations {
                subsumed: vec![JStr::from("no::such::program")],
                ..Registrations::of_catalog(vec![upper.clone()])
            };
            let t = table(vec![native(&upper)], &r);
            assert_eq!(texts(t.dangling()), ["subsumed no::such::program"]);
        });
    }

    #[test]
    fn a_declaration_outside_the_table_takes_the_default_of_its_kind() {
        on_stack(|| {
            let upper = catalog(UPPER_ID);
            let t = table(vec![], &Registrations::of_catalog(vec![]));
            let body = declare("function my::pkg::outside(x:Integer[1]):Integer[1] { $x }");
            assert_eq!(t.row_of(&body[0]), &Implementation::Body);
            assert_eq!(t.row_of(&native(&upper)), &Implementation::Unimplemented);
            assert!(!t.runs_by_rule(Some(&body[0])));
            assert!(!t.runs_by_rule(None));
        });
    }
}
