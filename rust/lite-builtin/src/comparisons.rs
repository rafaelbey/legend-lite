// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! `Comparisons`: THE COMPARISON FAMILIES (main's step 6B, slice 7, 2026-11-28; replayed at the merge of main at
//! 8d6bc27c5, stage B, 2026-11-30). A comparison is one of ten families: an equality, an identity, four orderings, two
//! memberships, a position, a de-duplication (and two more that write no comparison themselves, memberships over a
//! table's rows: [`TDS_CONTAINS`], [`IN_RELATION`]). Each family holds lite's own overloads and, beside them, the
//! compatibility doors' functions (`lite::EQUAL_AS_WRITTEN` and its siblings), which compare a number by its written
//! type and a date by its written precision.
//!
//! A pass that reads a comparison's STRUCTURE asks a family here, never one function's id list or name, and so treats
//! every function of the family alike. Ported from core's `com.legend.builtin.Comparisons` member for member: each
//! family the concatenation of its generated `AT_` groups (`FunctionId.all`), the four maps Java builds in its static
//! initializer built on first read in Java's insertion order (`LinkedHashMap`), an `IllegalStateException` a
//! `Result`'s `Err` with Java's message.

use std::collections::HashMap;
use std::sync::LazyLock;

use lite_model::{FunctionId, JStr};

use crate::natives::{self as n};
use crate::pure::{NativeId, ids_of};

fn family(groups: &[&[NativeId]]) -> Vec<FunctionId> {
    groups.iter().flat_map(|g| ids_of(g)).collect()
}

macro_rules! families {
    ($($(#[$doc:meta])* $name:ident = [$($group:ident),+ $(,)?];)*) => {
        $(
            $(#[$doc])*
            pub static $name: LazyLock<Vec<FunctionId>> = LazyLock::new(|| family(&[$(n::$group),+]));
        )*
    };
}

families! {
    /// `Comparisons.EQUAL`.
    EQUAL = [AT_BOOLEAN_EQUAL, AT_LEGEND_LITE_EQUAL_AS_WRITTEN, AT_LEGEND_LITE_EQUAL_AS_WRITTEN_IN_PLACE];
    /// `Comparisons.EQ`.
    EQ = [AT_BOOLEAN_EQ, AT_LEGEND_LITE_EQ_AS_WRITTEN];
    /// `Comparisons.LESS_THAN`.
    LESS_THAN = [AT_BOOLEAN_LESS_THAN, AT_LEGEND_LITE_LESS_THAN_AS_WRITTEN];
    /// `Comparisons.LESS_THAN_EQUAL`.
    LESS_THAN_EQUAL = [AT_BOOLEAN_LESS_THAN_EQUAL, AT_LEGEND_LITE_LESS_THAN_EQUAL_AS_WRITTEN];
    /// `Comparisons.GREATER_THAN`.
    GREATER_THAN = [AT_BOOLEAN_GREATER_THAN, AT_LEGEND_LITE_GREATER_THAN_AS_WRITTEN];
    /// `Comparisons.GREATER_THAN_EQUAL`.
    GREATER_THAN_EQUAL = [AT_BOOLEAN_GREATER_THAN_EQUAL, AT_LEGEND_LITE_GREATER_THAN_EQUAL_AS_WRITTEN];
    /// `Comparisons.CONTAINS`.
    CONTAINS = [AT_COLLECTION_CONTAINS, AT_LEGEND_LITE_CONTAINS_AS_WRITTEN, AT_LEGEND_LITE_CONTAINS_AS_WRITTEN_IN_PLACE];
    /// `Comparisons.IN`.
    IN = [AT_COLLECTION_IN, AT_LEGEND_LITE_IN_AS_WRITTEN, AT_LEGEND_LITE_IN_AS_WRITTEN_IN_PLACE];
    /// `Comparisons.TDS_CONTAINS`: a membership over a table's rows. No comparison of two values is written by its
    /// rule (the store resolver writes it out as an EXISTS), so it is a family for the equality that EXISTS takes
    /// ([`equality_of`]) and for the passes that recognise the call.
    TDS_CONTAINS = [AT_TDS_TDS_CONTAINS, AT_LEGEND_LITE_TDS_CONTAINS_AS_WRITTEN,
        AT_LEGEND_LITE_TDS_CONTAINS_AS_WRITTEN_IN_PLACE];
    /// `Comparisons.IN_RELATION`: `in` over a relation's rows (`relation::in`), as [`TDS_CONTAINS`].
    IN_RELATION = [AT_RELATION_IN, AT_LEGEND_LITE_IN_RELATION_AS_WRITTEN, AT_LEGEND_LITE_IN_RELATION_AS_WRITTEN_IN_PLACE];
    /// `Comparisons.INDEX_OF`.
    INDEX_OF = [AT_COLLECTION_INDEX_OF, AT_LEGEND_LITE_INDEX_OF_AS_WRITTEN];
    /// `Comparisons.REMOVE_DUPLICATES`.
    REMOVE_DUPLICATES = [AT_COLLECTION_REMOVE_DUPLICATES, AT_LEGEND_LITE_REMOVE_DUPLICATES_AS_WRITTEN];
}

/// A map Java keeps in a `LinkedHashMap`: its entries in insertion order (a put of a key already there keeps its
/// place and takes the new value), indexed for `get`.
struct Linked<K, V> {
    entries: Vec<(K, V)>,
    index: HashMap<K, usize>,
}

impl<K, V> Default for Linked<K, V> {
    fn default() -> Self {
        Linked {
            entries: Vec::new(),
            index: HashMap::new(),
        }
    }
}

impl<K: Clone + Eq + std::hash::Hash, V> Linked<K, V> {
    fn put(&mut self, k: K, v: V) {
        match self.index.get(&k) {
            Some(&i) => self.entries[i].1 = v,
            None => {
                self.index.insert(k.clone(), self.entries.len());
                self.entries.push((k, v));
            }
        }
    }

    fn get(&self, k: &K) -> Option<&V> {
        self.index.get(k).map(|&i| &self.entries[i].1)
    }

    fn contains_key(&self, k: &K) -> bool {
        self.index.contains_key(k)
    }
}

/// The four maps of Java's static initializer.
struct Pairs {
    /// A door's function -> lite's overload it stands beside.
    lites: Linked<FunctionId, FunctionId>,
    /// Lite's overload -> the `...AsWritten` function beside it.
    as_written: Linked<FunctionId, FunctionId>,
    /// A door's function's qualified name -> lite's, each read off its declaration.
    names: Linked<JStr, JStr>,
    /// Lite's overload -> legend-engine's own function beside it (`...AsWrittenInPlace`).
    in_place: Linked<FunctionId, FunctionId>,
}

impl Pairs {
    fn beside(&mut self, doors: NativeId, own: NativeId) {
        self.lites.put(doors.id().clone(), own.id().clone());
        self.as_written.put(own.id().clone(), doors.id().clone());
        self.names
            .put(doors.def().qualified_name.clone(), own.def().qualified_name.clone());
    }

    fn beside_in_place(&mut self, engines: NativeId, own: NativeId) {
        self.lites.put(engines.id().clone(), own.id().clone());
        self.in_place.put(own.id().clone(), engines.id().clone());
        self.names
            .put(engines.def().qualified_name.clone(), own.def().qualified_name.clone());
    }

    /// An ordering has ONE door's function, typed `Any`, beside every overload of lite's (`family`); read as one of
    /// lite's it is `first`, the family's first overload. A `first` that is not the family's first is the platform's
    /// bug: a panic with Java's message (its `ExceptionInInitializerError`).
    fn ordering(&mut self, doors: NativeId, first: NativeId, family: &[NativeId]) {
        let family = ids_of(family);
        assert!(
            family[0] == *first.id(),
            "{} is not the first overload of its family",
            first.def().qualified_name
        );
        self.lites.put(doors.id().clone(), first.id().clone());
        for each in family {
            self.as_written.put(each, doors.id().clone());
        }
        self.names
            .put(doors.def().qualified_name.clone(), first.def().qualified_name.clone());
    }
}

static PAIRS: LazyLock<Pairs> = LazyLock::new(|| {
    let mut p = Pairs {
        lites: Linked::default(),
        as_written: Linked::default(),
        names: Linked::default(),
        in_place: Linked::default(),
    };
    p.beside(n::EQUAL_AS_WRITTEN__ANY_MANY__ANY_MANY, n::EQUAL__ANY_MANY__ANY_MANY);
    p.beside(n::EQ_AS_WRITTEN__ANY_1__ANY_1, n::EQ__ANY_1__ANY_1);
    p.beside(n::CONTAINS_AS_WRITTEN__ANY_MANY__ANY_1, n::CONTAINS__ANY_MANY__ANY_1);
    p.beside(
        n::CONTAINS_AS_WRITTEN__Z_MANY__Z_1__FUNCTION_1,
        n::CONTAINS__Z_MANY__Z_1__FUNCTION_1,
    );
    p.beside(n::IN_AS_WRITTEN__ANY_1__ANY_MANY, n::IN__ANY_1__ANY_MANY);
    p.beside(n::IN_AS_WRITTEN__ANY_0_1__ANY_MANY, n::IN__ANY_0_1__ANY_MANY);
    p.beside(n::INDEX_OF_AS_WRITTEN__T_MANY__T_1, n::INDEX_OF__T_MANY__T_1);
    p.beside(n::REMOVE_DUPLICATES_AS_WRITTEN__T_MANY, n::REMOVE_DUPLICATES__T_MANY);
    p.beside(
        n::REMOVE_DUPLICATES_AS_WRITTEN__T_MANY__FUNCTION_0_1__FUNCTION_0_1,
        n::REMOVE_DUPLICATES__T_MANY__FUNCTION_0_1__FUNCTION_0_1,
    );
    p.beside(
        n::REMOVE_DUPLICATES_AS_WRITTEN__T_MANY__FUNCTION_1,
        n::REMOVE_DUPLICATES__T_MANY__FUNCTION_1,
    );
    p.beside_in_place(
        n::EQUAL_AS_WRITTEN_IN_PLACE__ANY_MANY__ANY_MANY,
        n::EQUAL__ANY_MANY__ANY_MANY,
    );
    p.beside_in_place(
        n::CONTAINS_AS_WRITTEN_IN_PLACE__ANY_MANY__ANY_1,
        n::CONTAINS__ANY_MANY__ANY_1,
    );
    p.beside_in_place(
        n::CONTAINS_AS_WRITTEN_IN_PLACE__Z_MANY__Z_1__FUNCTION_1,
        n::CONTAINS__Z_MANY__Z_1__FUNCTION_1,
    );
    p.beside_in_place(n::IN_AS_WRITTEN_IN_PLACE__ANY_1__ANY_MANY, n::IN__ANY_1__ANY_MANY);
    p.beside_in_place(n::IN_AS_WRITTEN_IN_PLACE__ANY_0_1__ANY_MANY, n::IN__ANY_0_1__ANY_MANY);
    p.beside(
        n::TDS_CONTAINS_AS_WRITTEN__T_1__FUNCTION_MANY__TDS_1,
        n::TDS_CONTAINS__T_1__FUNCTION_MANY__TDS_1,
    );
    p.beside(
        n::TDS_CONTAINS_AS_WRITTEN__T_1__FUNCTION_MANY__STRING_MANY__TDS_1__FUNCTION_1,
        n::TDS_CONTAINS__T_1__FUNCTION_MANY__STRING_MANY__TDS_1__FUNCTION_1,
    );
    p.beside_in_place(
        n::TDS_CONTAINS_AS_WRITTEN_IN_PLACE__T_1__FUNCTION_MANY__TDS_1,
        n::TDS_CONTAINS__T_1__FUNCTION_MANY__TDS_1,
    );
    p.beside_in_place(
        n::TDS_CONTAINS_AS_WRITTEN_IN_PLACE__T_1__FUNCTION_MANY__STRING_MANY__TDS_1__FUNCTION_1,
        n::TDS_CONTAINS__T_1__FUNCTION_MANY__STRING_MANY__TDS_1__FUNCTION_1,
    );
    p.beside(n::IN_RELATION_AS_WRITTEN__U_0_1__RELATION_1, n::IN__U_0_1__RELATION_1);
    p.beside_in_place(
        n::IN_RELATION_AS_WRITTEN_IN_PLACE__U_0_1__RELATION_1,
        n::IN__U_0_1__RELATION_1,
    );
    p.ordering(
        n::LESS_THAN_AS_WRITTEN__ANY_0_1__ANY_0_1,
        n::LESS_THAN__DATE_0_1__DATE_0_1,
        n::AT_BOOLEAN_LESS_THAN,
    );
    p.ordering(
        n::LESS_THAN_EQUAL_AS_WRITTEN__ANY_0_1__ANY_0_1,
        n::LESS_THAN_EQUAL__DATE_0_1__DATE_0_1,
        n::AT_BOOLEAN_LESS_THAN_EQUAL,
    );
    p.ordering(
        n::GREATER_THAN_AS_WRITTEN__ANY_0_1__ANY_0_1,
        n::GREATER_THAN__DATE_0_1__DATE_0_1,
        n::AT_BOOLEAN_GREATER_THAN,
    );
    p.ordering(
        n::GREATER_THAN_EQUAL_AS_WRITTEN__ANY_0_1__ANY_0_1,
        n::GREATER_THAN_EQUAL__DATE_0_1__DATE_0_1,
        n::AT_BOOLEAN_GREATER_THAN_EQUAL,
    );
    p
});

/// `EQUAL_IN_PLACE`: legend-engine's equality.
fn equal_in_place() -> &'static FunctionId {
    n::EQUAL_AS_WRITTEN_IN_PLACE__ANY_MANY__ANY_MANY.id()
}

/// `readByADoor(id)`: whether `id` is one of lite's own overloads of the families here, a comparison a door reads its
/// own way.
pub fn read_by_a_door(id: &FunctionId) -> bool {
    PAIRS.as_written.contains_key(id)
}

/// `doors()`: every door's function, in Java's insertion order -- what the lowering registers the doors' one rule
/// against.
pub fn doors() -> impl Iterator<Item = &'static FunctionId> {
    PAIRS.lites.entries.iter().map(|(k, _)| k)
}

/// `emptySideByPlace(id)`: whether `id` is legend-engine's equality, its empty side answered by where the call runs.
pub fn empty_side_by_place(id: &FunctionId) -> bool {
    equal_in_place() == id
}

/// `lites(id)`: lite's overload the function `id` stands beside in its family; `id` itself for one of lite's own.
pub fn lites(id: &FunctionId) -> FunctionId {
    PAIRS.lites.get(id).unwrap_or(id).clone()
}

/// `asWritten(lites)`: the `...AsWritten` function beside lite's overload `lites`, legend-pure's meaning of it; Java's
/// `IllegalStateException` for a comparison no door reads its own way.
pub fn as_written(lites: &FunctionId) -> Result<FunctionId, String> {
    PAIRS
        .as_written
        .get(lites)
        .cloned()
        .ok_or_else(|| format!("not a comparison a door reads its own way: {lites}"))
}

/// `asWrittenInPlace(lites)`: legend-engine's meaning of lite's overload `lites` -- [`as_written`], and for the
/// equality and the two memberships it defines legend-engine's own.
pub fn as_written_in_place(lites: &FunctionId) -> Result<FunctionId, String> {
    match PAIRS.in_place.get(lites) {
        Some(engines) => Ok(engines.clone()),
        None => as_written(lites),
    }
}

/// `equalityOf(membership)`: THE EQUALITY A MEMBERSHIP IS DEFINED BY -- lite's for lite's `contains`, `in`,
/// `tdsContains` and `relation::in`, `equalAsWritten` for the ones that compare as written, `equalAsWrittenInPlace`
/// for legend-engine's. A String's own `contains` has lite's equality (its two sides are Strings). A function that is
/// no membership is refused (Java's `IllegalStateException`), never guessed.
pub fn equality_of(membership: &FunctionId) -> Result<FunctionId, String> {
    let lite_equal = || n::EQUAL__ANY_MANY__ANY_MANY.id().clone();
    if ids_of(n::AT_STRING_CONTAINS).contains(membership) {
        return Ok(lite_equal());
    }
    if !CONTAINS.contains(membership)
        && !IN.contains(membership)
        && !TDS_CONTAINS.contains(membership)
        && !IN_RELATION.contains(membership)
    {
        return Err(format!(
            "no equality is known for {membership}: it is no membership, and a comparison derived from it cannot be given its meaning"
        ));
    }
    if !PAIRS.lites.contains_key(membership) {
        return Ok(lite_equal());
    }
    Ok(if PAIRS.in_place.entries.iter().any(|(_, v)| v == membership) {
        equal_in_place().clone()
    } else {
        n::EQUAL_AS_WRITTEN__ANY_MANY__ANY_MANY.id().clone()
    })
}

/// `name(qualifiedName)`: the qualified name a pass that recognises a comparison by its NAME compares against -- the
/// name of lite's function of the family `qualified_name` is in; `qualified_name` itself for one of lite's own and
/// for a function of no family.
pub fn name(qualified_name: &JStr) -> JStr {
    PAIRS.names.get(qualified_name).unwrap_or(qualified_name).clone()
}

/// The families by Java's field names, in declaration order (for the tables' differential).
pub fn families() -> [(&'static str, &'static [FunctionId]); 12] {
    [
        ("EQUAL", &EQUAL),
        ("EQ", &EQ),
        ("LESS_THAN", &LESS_THAN),
        ("LESS_THAN_EQUAL", &LESS_THAN_EQUAL),
        ("GREATER_THAN", &GREATER_THAN),
        ("GREATER_THAN_EQUAL", &GREATER_THAN_EQUAL),
        ("CONTAINS", &CONTAINS),
        ("IN", &IN),
        ("TDS_CONTAINS", &TDS_CONTAINS),
        ("IN_RELATION", &IN_RELATION),
        ("INDEX_OF", &INDEX_OF),
        ("REMOVE_DUPLICATES", &REMOVE_DUPLICATES),
    ]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_doors_function_reads_as_lites_and_lites_reads_back_as_the_doors() {
        let eq_doors = n::EQ_AS_WRITTEN__ANY_1__ANY_1.id();
        let eq_lite = n::EQ__ANY_1__ANY_1.id();
        assert_eq!(lites(eq_doors), *eq_lite);
        assert_eq!(lites(eq_lite), *eq_lite);
        assert!(read_by_a_door(eq_lite));
        assert!(!read_by_a_door(eq_doors));
        assert_eq!(as_written(eq_lite).unwrap(), *eq_doors);
        assert_eq!(as_written_in_place(eq_lite).unwrap(), *eq_doors);
        let equal = n::EQUAL__ANY_MANY__ANY_MANY.id();
        assert_eq!(as_written_in_place(equal).unwrap(), *equal_in_place());
        assert!(as_written(eq_doors).is_err());
        assert!(empty_side_by_place(equal_in_place()));
    }

    #[test]
    fn an_ordering_has_one_doors_function_beside_every_overload() {
        let doors = n::LESS_THAN_AS_WRITTEN__ANY_0_1__ANY_0_1.id();
        for each in ids_of(n::AT_BOOLEAN_LESS_THAN) {
            assert_eq!(as_written(&each).unwrap(), *doors);
        }
        assert_eq!(lites(doors), *n::LESS_THAN__DATE_0_1__DATE_0_1.id());
    }

    #[test]
    fn a_membership_is_defined_by_its_own_equality() {
        let equal = n::EQUAL__ANY_MANY__ANY_MANY.id().clone();
        assert_eq!(equality_of(n::CONTAINS__ANY_MANY__ANY_1.id()).unwrap(), equal);
        assert_eq!(
            equality_of(n::CONTAINS_AS_WRITTEN__ANY_MANY__ANY_1.id()).unwrap(),
            *n::EQUAL_AS_WRITTEN__ANY_MANY__ANY_MANY.id()
        );
        assert_eq!(
            equality_of(n::IN_AS_WRITTEN_IN_PLACE__ANY_1__ANY_MANY.id()).unwrap(),
            *equal_in_place()
        );
        assert_eq!(equality_of(n::CONTAINS__STRING_1__STRING_1.id()).unwrap(), equal);
        assert!(equality_of(n::EQ__ANY_1__ANY_1.id()).is_err());
    }

    #[test]
    fn a_name_reads_as_lites_name() {
        assert_eq!(
            name(&JStr::from("meta::legend::lite::containsAsWritten")),
            JStr::from("meta::pure::functions::collection::contains")
        );
        assert_eq!(name(&JStr::from("a::b")), JStr::from("a::b"));
        assert_eq!(doors().count(), 25);
    }
}
