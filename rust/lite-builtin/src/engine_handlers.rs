// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! `EngineHandlers`: the engine's bare-name function surface (core's `engine-handlers.tsv`, written by
//! //spec:gen_engine_handlers from the engine's `Handlers.java` and the compiler extensions that add handlers to it,
//! and read here as the same committed file), each name with its signature ids and the file that registers each,
//! joined by id to the platform's declarations (the catalog's natives, then the prelude's functions), and the
//! platform's own surface (`Pure.liteSurfaceFunctions`) joined the same way.
//!
//! Stage R (main e1ec68ff6f): the file has THREE columns (`name id source`) and the census of what the platform
//! declares nowhere is two lists, by the row's source (`EngineHandlers.java`'s static initializer: a `Handlers` row's
//! id to `undeclaredIds()`, any other to `undeclaredExtensionIds()`; R2, 2027-01-01). What main's initializer computes
//! besides is here since R3 (2027-01-02), member for member: the packages the registry's functions are declared in
//! ([`EngineHandlers::last_name_read_at`]), and every undeclared overload as an [`Undeclared`] -- its qualified name
//! and its [`Parameter`]s read off its id by the grammar legend-pure's `FunctionDescriptor` writes it in
//! ([`parameters_of`]) -- under each way a call may write its function ([`EngineHandlers::undeclared_at`]). An id off
//! that grammar is refused when the surface is first read, Java's `IllegalStateException` in its static initializer:
//! a panic here with Java's message.

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use crate::pure::{NativeId, lite_surface_functions};

/// The table's text, the committed file the Java reads.
pub const TABLE: &str = include_str!("../../../core/src/main/resources/com/legend/builtin/engine-handlers.tsv");

pub struct EngineHandlers {
    /// name -> the FQNs the platform declares for the engine's ids under that name, in first-joined order
    fqns: Vec<(String, Vec<String>)>,
    /// name -> every engine id under that name, declared here or not
    ids: Vec<(String, Vec<String>)>,
    fqns_index: HashMap<String, usize>,
    ids_index: HashMap<String, usize>,
    undeclared: Vec<String>,
    undeclared_by_extensions: Vec<String>,
    unmatched_surface: Vec<String>,
    /// The packages the registry's functions are declared in, each with its trailing `::` (`PACKAGES`).
    packages: HashSet<String>,
    /// The overloads the platform declares nowhere (both censuses), under each way a call may write its function: the
    /// registry's bare name, and the qualified name (`UNDECLARED_BY_WRITTEN`; asked by key only).
    undeclared_by_written: HashMap<String, Vec<Undeclared>>,
}

/// `EngineHandlers.Undeclared`: an overload legend-engine registers and the platform declares nowhere -- its id, its
/// qualified name, and its parameters as the id writes them ([`parameters_of`]).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Undeclared {
    pub id: String,
    pub fqn: String,
    pub parameters: Vec<Parameter>,
}

/// `EngineHandlers.Parameter`: a parameter as an id writes it -- its type's raw simple name (`Integer`, `Pair`, a type
/// parameter's letter `T`), and its multiplicity's bounds, `upper` none where it is unbounded (`MANY`), or a
/// multiplicity parameter (`m`), which takes any.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Parameter {
    pub r#type: String,
    pub lower: i32,
    pub upper: Option<i32>,
    pub any_multiplicity: bool,
}

/// The source column of Handlers.java's own rows (`EngineHandlers.CORE`).
const CORE: &str = "Handlers";

static HANDLERS: LazyLock<EngineHandlers> = LazyLock::new(build);

/// The surface (joined on first read).
pub fn handlers() -> &'static EngineHandlers {
    &HANDLERS
}

fn build() -> EngineHandlers {
    // the platform's declaration of each signature id: the catalog's natives, then the prelude's functions
    let mut declared: HashMap<String, String> = HashMap::new();
    for n in NativeId::all() {
        // a later native of the same id replaces the earlier, as LinkedHashMap.put does
        declared.insert(n.id().qualified.lossy(), n.def().qualified_name.lossy());
    }
    for el in crate::prelude::prelude().elements() {
        // every function the module declares, bodied or native (Java's `instanceof Function`)
        if let Some(f) = el.as_function() {
            let id = lite_model::function_id::mangle(&f).lossy();
            declared.entry(id).or_insert_with(|| f.qualified_name().lossy());
        }
    }
    let mut h = EngineHandlers {
        fqns: Vec::new(),
        ids: Vec::new(),
        fqns_index: HashMap::new(),
        ids_index: HashMap::new(),
        undeclared: Vec::new(),
        undeclared_by_extensions: Vec::new(),
        unmatched_surface: Vec::new(),
        packages: HashSet::new(),
        undeclared_by_written: HashMap::new(),
    };
    for line in TABLE.split('\n') {
        if line.trim().is_empty() || line.starts_with('#') || line == "name\tid\tsource" {
            continue;
        }
        // Java's `line.split("\t", -1)`: every field, a trailing empty one too
        let c: Vec<&str> = line.split('\t').collect();
        if c.len() != 3 {
            panic!("engine-handlers.tsv: expected 3 columns (name, id, source): {line}");
        }
        let fqn = declared.get(c[1]).cloned();
        h.add(c[0], c[1], fqn.clone());
        match fqn {
            Some(path) => {
                h.packages.insert(path[..name_start(&path)].to_owned());
            }
            None => {
                let u = undeclared(c[0], c[1]);
                h.packages.insert(u.fqn[..name_start(&u.fqn)].to_owned());
                if c[2] == CORE {
                    &mut h.undeclared
                } else {
                    &mut h.undeclared_by_extensions
                }
                .push(c[1].to_owned());
                h.undeclared_by_written
                    .entry(c[0].to_owned())
                    .or_default()
                    .push(u.clone());
                h.undeclared_by_written.entry(u.fqn.clone()).or_default().push(u);
            }
        }
    }
    // the platform's own surface, joined like the engine's rows, its names in order
    let mut surface = lite_surface_functions();
    surface.sort_by_key(|(name, _)| *name);
    for (name, group) in surface {
        for n in group {
            let id = n.id().qualified.lossy();
            match declared.get(&id).cloned() {
                None => h.unmatched_surface.push(id),
                Some(fqn) => h.add(name, &id, Some(fqn)),
            }
        }
    }
    h
}

/// `nameStart`: where `path`'s last name starts, past its package's `::`; 0 for a bare name.
fn name_start(path: &str) -> usize {
    path.rfind("::").map_or(0, |end| end + 2)
}

/// `undeclared(name, id)`: the overload `id` the registry holds under `name`, which the platform declares nowhere --
/// its qualified name, the id's text through `name` (the registry registers each id under its function's own name),
/// and its parameters.
fn undeclared(name: &str, id: &str) -> Undeclared {
    Undeclared {
        id: id.to_owned(),
        fqn: id[..tail_of(name, id)].to_owned(),
        parameters: parameters_of(name, id),
    }
}

/// `tailOf`: where the signature tail of `id`, an overload of the function `name`, starts.
fn tail_of(name: &str, id: &str) -> usize {
    match id.rfind(&format!("::{name}_")) {
        Some(at) => at + 2 + name.len(),
        None => panic!("engine-handlers.tsv: the id {id} is not of a function named {name}"),
    }
}

/// `EngineHandlers.arityOf`: the parameters' count of `id`, an overload of the function `name`.
pub fn arity_of(name: &str, id: &str) -> usize {
    parameters_of(name, id).len()
}

/// `EngineHandlers.parametersOf`: the parameters of `id`, an overload of the function `name`, read off the id's tail
/// by the grammar legend-pure's `FunctionDescriptor` writes it in: one `_Type_mult_` segment per parameter and one for
/// the return, a lone `_` before the return's where there is no parameter. A type is its raw simple name, which may
/// itself start with `_` (`_Window`, `_Range`); a multiplicity is `1`, `MANY`, a range `$lo_hi$` or a multiplicity
/// parameter's name. An id off that grammar is refused, never guessed: Java's `IllegalStateException`, a panic here
/// with its message.
pub fn parameters_of(name: &str, id: &str) -> Vec<Parameter> {
    let b = id.as_bytes();
    let n = b.len();
    // Java's `String.indexOf(char, from)`
    let index_of = |c: u8, from: usize| b.iter().skip(from).position(|&x| x == c).map(|k| k + from);
    let tail = tail_of(name, id);
    // no parameter and a return type named _X: the lone '_' and the return's segment "__X_m_" make three
    let mut i = if b[tail..].starts_with(b"___") { tail + 1 } else { tail };
    let mut segments = Vec::new();
    while i < n {
        let type_end = if b[i] != b'_' || i + 1 >= n {
            None
        } else {
            index_of(b'_', if b[i + 1] == b'_' { i + 2 } else { i + 1 })
        };
        // the multiplicity's start and end, where both are found and the end is a '_' inside the id
        let span = type_end.and_then(|type_end| {
            let mult = type_end + 1;
            let mult_end = if mult >= n {
                None
            } else if b[mult] == b'$' {
                index_of(b'$', mult + 1).map(|k| k + 1)
            } else {
                index_of(b'_', mult)
            };
            mult_end
                .filter(|&e| e > mult && e < n && b[e] == b'_')
                .map(|e| (type_end, mult, e))
        });
        let Some((type_end, mult, mult_end)) = span else {
            panic!("engine-handlers.tsv: the id {id} is off legend-pure's FunctionDescriptor grammar at {i}");
        };
        segments.push(parameter(id, &id[i + 1..type_end], &id[mult..mult_end]));
        i = mult_end + 1;
    }
    if segments.is_empty() {
        panic!("engine-handlers.tsv: the id {id} spells no return type");
    }
    // with no parameter, the lone '_' and the return's '_' read as one segment of a type named _Ret: one segment
    segments.pop();
    segments
}

/// `parameter`: one `_Type_mult_` segment of `id` -- its type, its multiplicity (`1`, `MANY`, a range `$lo_hi$` whose
/// upper bound may be `MANY`, or a multiplicity parameter's name).
fn parameter(id: &str, r#type: &str, multiplicity: &str) -> Parameter {
    let of = |lower, upper, any_multiplicity| Parameter {
        r#type: r#type.to_owned(),
        lower,
        upper,
        any_multiplicity,
    };
    let refused = || -> ! { panic!("engine-handlers.tsv: the id {id} writes the multiplicity {multiplicity}") };
    // Java's `Integer.parseInt`: a `NumberFormatException` out of the static initializer
    let int = |text: &str| -> i32 {
        text.parse()
            .unwrap_or_else(|_| panic!("NumberFormatException: For input string: \"{text}\""))
    };
    if multiplicity == "1" {
        return of(1, Some(1), false);
    }
    if multiplicity == "MANY" {
        return of(0, None, false);
    }
    if multiplicity.len() >= 2 && multiplicity.starts_with('$') && multiplicity.ends_with('$') {
        let bounds: Vec<&str> = multiplicity[1..multiplicity.len() - 1].split('_').collect();
        // (Java's `Character.isDigit`; the file's ids are ASCII)
        if bounds.len() != 2 || bounds[0].is_empty() || !bounds[0].chars().all(|c| c.is_ascii_digit()) {
            refused();
        }
        let upper = if bounds[1] == "MANY" {
            None
        } else {
            Some(int(bounds[1]))
        };
        return of(int(bounds[0]), upper, false);
    }
    if !multiplicity.is_empty() && multiplicity.chars().all(char::is_alphabetic) {
        return of(0, None, true);
    }
    refused()
}

impl EngineHandlers {
    fn add(&mut self, name: &str, id: &str, fqn: Option<String>) {
        let i = *self.ids_index.entry(name.to_owned()).or_insert_with(|| {
            self.ids.push((name.to_owned(), Vec::new()));
            self.ids.len() - 1
        });
        self.ids[i].1.push(id.to_owned());
        if let Some(fqn) = fqn {
            let j = *self.fqns_index.entry(name.to_owned()).or_insert_with(|| {
                self.fqns.push((name.to_owned(), Vec::new()));
                self.fqns.len() - 1
            });
            if !self.fqns[j].1.contains(&fqn) {
                self.fqns[j].1.push(fqn);
            }
        }
    }

    /// `EngineHandlers.fqnsOf(name)`: the FQNs a bare name denotes on the engine surface (empty: not a handler name).
    pub fn fqns_of(&self, name: &str) -> &[String] {
        self.fqns_index.get(name).map_or(&[], |&i| self.fqns[i].1.as_slice())
    }

    /// `EngineHandlers.idsOf(name)`: the engine's signature ids under a bare name, declared here or not.
    pub fn ids_of(&self, name: &str) -> &[String] {
        self.ids_index.get(name).map_or(&[], |&i| self.ids[i].1.as_slice())
    }

    /// `EngineHandlers.names()`: every bare name the engine registers a handler for, in first-seen order.
    pub fn names(&self) -> impl Iterator<Item = &str> {
        self.ids.iter().map(|(n, _)| n.as_str())
    }

    /// `EngineHandlers.undeclaredIds()`: Handlers.java's signature ids the platform declares nowhere.
    pub fn undeclared_ids(&self) -> &[String] {
        &self.undeclared
    }

    /// `EngineHandlers.undeclaredExtensionIds()`: the compiler extensions' signature ids the platform declares
    /// nowhere (their own census, beside Handlers.java's).
    pub fn undeclared_extension_ids(&self) -> &[String] {
        &self.undeclared_by_extensions
    }

    /// `EngineHandlers.unmatchedSurface()`: the platform's surface ids no declaration carries.
    pub fn unmatched_surface(&self) -> &[String] {
        &self.unmatched_surface
    }

    /// `EngineHandlers.lastNameReadAt(path)`: the name legend-engine reads `path` as, which the platform declares
    /// nothing at -- its last name, where its package is one a platform function is registered in, whatever the
    /// function; else none. None too where legend-engine registers a function at `path` itself, which lite does not
    /// carry: that is lite's gap, never another function of the same name.
    pub fn last_name_read_at<'a>(&self, path: &'a str) -> Option<&'a str> {
        let start = name_start(path);
        (start > 0 && self.packages.contains(&path[..start]) && !self.undeclared_by_written.contains_key(path))
            .then(|| &path[start..])
    }

    /// `EngineHandlers.undeclaredAt(written, arity)`: legend-engine's overloads of the function a call names,
    /// `written` (a bare name, or qualified as the call writes it), at `arity` arguments, which the platform declares
    /// nowhere. A call to one of them that its arguments fit is one lite cannot type because it does not carry the
    /// function yet: lite's gap, never the model's error (main's docs/decisions/check-what-is-asked.md). Empty: no
    /// such overload.
    pub fn undeclared_at(&self, written: &str, arity: usize) -> Vec<&Undeclared> {
        self.undeclared_by_written
            .get(written)
            .map(|us| us.iter().filter(|u| u.parameters.len() == arity).collect())
            .unwrap_or_default()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use lite_front::doors::on_parse_stack;

    fn p(r#type: &str, lower: i32, upper: Option<i32>, any_multiplicity: bool) -> Parameter {
        Parameter {
            r#type: r#type.to_owned(),
            lower,
            upper,
            any_multiplicity,
        }
    }

    /// Main's `EngineHandlersTest.everyRowsArityIsItsDeclarations` (e1ec68ff6f): every row's arity reads off its id,
    /// and where the platform declares the id, it is its declaration's parameters' count.
    #[test]
    fn every_rows_arity_is_its_declarations() {
        on_parse_stack(|| {
            let mut declared: HashMap<String, usize> = HashMap::new();
            for n in NativeId::all() {
                declared.insert(n.id().qualified.lossy(), n.def().parameters.len());
            }
            for el in crate::prelude::prelude().elements() {
                if let Some(f) = el.as_function() {
                    let id = lite_model::function_id::mangle(&f).lossy();
                    declared.entry(id).or_insert_with(|| f.parameters().len());
                }
            }
            let mut checked = 0;
            for line in TABLE.split('\n') {
                if line.trim().is_empty() || line.starts_with('#') || line.starts_with("name\t") {
                    continue;
                }
                let c: Vec<&str> = line.split('\t').collect();
                let arity = arity_of(c[0], c[1]);
                if let Some(&declared_arity) = declared.get(c[1]) {
                    assert_eq!(declared_arity, arity, "{}", c[1]);
                    checked += 1;
                }
            }
            assert!(
                checked > 500,
                "the platform declares {checked} of the registry's ids: too few to check by"
            );
            let h = handlers();
            let ids = |us: Vec<&Undeclared>| us.iter().map(|u| u.id.clone()).collect::<Vec<_>>();
            let substring_after = "meta::pure::functions::string::substringAfter_String_1__String_1__String_1_";
            assert_eq!(
                ids(h.undeclared_at("meta::pure::functions::string::substringAfter", 2)),
                [substring_after]
            );
            assert_eq!(ids(h.undeclared_at("substringAfter", 2)), [substring_after]);
            assert!(
                h.undeclared_at("substringAfter", 3).is_empty(),
                "no overload of that arity"
            );
            assert!(
                h.undeclared_at("my::substringAfter", 2).is_empty(),
                "another package's name"
            );
            // each parameter as the id writes it: its type's simple name and its multiplicity's bounds
            let after = h.undeclared_at("substringAfter", 2)[0];
            assert_eq!(after.fqn, "meta::pure::functions::string::substringAfter");
            assert_eq!(
                after.parameters,
                [p("String", 1, Some(1), false), p("String", 1, Some(1), false)]
            );
            let is_after_day = h
                .undeclared_at("isAfterDay", 2)
                .into_iter()
                .find(|u| u.id == "meta::pure::functions::date::isAfterDay_Date_$0_1$__Date_1__Boolean_1_")
                .expect("isAfterDay");
            assert_eq!(
                is_after_day.parameters,
                [p("Date", 0, Some(1), false), p("Date", 1, Some(1), false)]
            );
            let to_json = h.undeclared_at("toJSON", 2)[0];
            assert_eq!(
                to_json.parameters,
                [p("T", 0, None, false), p("LambdaFunction", 0, None, false)]
            );
            let with = h
                .undeclared_at("with", 2)
                .into_iter()
                .find(|u| u.id == "meta::pure::mapping::with_T_m__Runtime_1__T_m_")
                .expect("with");
            assert_eq!(
                with.parameters[0],
                p("T", 0, None, true),
                "a multiplicity parameter takes any"
            );
        });
    }

    #[test]
    fn a_path_is_read_by_its_last_name_in_a_registered_package_alone() {
        on_parse_stack(|| {
            let h = handlers();
            // a package a platform function is registered in, and a name nothing is registered at
            assert_eq!(
                h.last_name_read_at("meta::pure::functions::string::noSuchFunction"),
                Some("noSuchFunction")
            );
            // a bare name; a package no function is registered in
            assert_eq!(h.last_name_read_at("substringAfter"), None);
            assert_eq!(h.last_name_read_at("my::pkg::toUpper"), None);
            // legend-engine registers a function at the path itself, which lite does not carry: lite's gap
            assert_eq!(
                h.last_name_read_at("meta::pure::functions::string::substringAfter"),
                None
            );
        });
    }

    #[test]
    fn an_ids_tail_is_read_by_the_function_descriptors_grammar() {
        // no parameter; a return type named _X; a type named _X; a range whose upper bound is MANY
        assert!(parameters_of("now", "meta::pure::functions::date::now__DateTime_1_").is_empty());
        assert!(parameters_of("f", "a::f___Window_1_").is_empty());
        assert_eq!(
            parameters_of("f", "a::f__Window_1__Integer_1_"),
            [p("_Window", 1, Some(1), false)]
        );
        assert_eq!(parameters_of("f", "a::f_T_$1_MANY$__T_1_"), [p("T", 1, None, false)]);
        let refused = |name: &'static str, id: &'static str| {
            let e = std::panic::catch_unwind(|| parameters_of(name, id)).expect_err("refused");
            e.downcast_ref::<String>().cloned().unwrap_or_default()
        };
        assert_eq!(
            refused("g", "a::f_T_1__T_1_"),
            "engine-handlers.tsv: the id a::f_T_1__T_1_ is not of a function named g"
        );
        assert_eq!(
            refused("f", "a::f_T_1"),
            "engine-handlers.tsv: the id a::f_T_1 is off legend-pure's FunctionDescriptor grammar at 4"
        );
        assert_eq!(
            refused("f", "a::f_T_$x_1$__T_1_"),
            "engine-handlers.tsv: the id a::f_T_$x_1$__T_1_ writes the multiplicity $x_1$"
        );
        assert_eq!(
            refused("f", "a::f_T_1x__T_1_"),
            "engine-handlers.tsv: the id a::f_T_1x__T_1_ writes the multiplicity 1x"
        );
    }
}
