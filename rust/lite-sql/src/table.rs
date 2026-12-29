// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE TYPE TABLE of a hand-off (stage S, step S4): a type that holds types, written once and referred to.
//!
//! A struct literal's type is its fields' types and an array literal's its elements' (`SqlTyping.structLitType`,
//! `arrayLitType`): main's records hold those by reference, so a nest of n typed literals is n type objects in main's
//! heap. MirJson writes each expression's type in place, in full, so the nest's text was the SQUARE of its depth
//! (MEASURED: 25,182,408 chars at 1,000 nested struct literals, 100,364,408 at 2,000), and the swapped product ended
//! in its JVM's heap where main answers (17,600 nested struct literals at MongoDb, 20,544 array literals at Trino).
//!
//! The seam's own form, beside MirJson's (which is still read: every oracle and fuzz input is in it): the args of a
//! call may hold `"types": [entry, ...]`, and wherever a type stands, `{"_type":"ref","n":k}` is entry `k`. An entry
//! is a type as MirJson writes one, its own nested types in place or references to EARLIER entries. The JVM's shim
//! writes into the table every type that holds a type that holds types (by the identity of main's object: what main
//! shares, the text shares), and every other type in place -- so a statement with no such type crosses in MirJson's
//! text exactly. A call asked with a table is answered with one: `{"types": [...], "answer": <the answer>}`; a call
//! asked without is answered as it always was, byte for byte.
//!
//! A reference costs the text nothing in depth, and a deep type costs the stack as it always did (the tree's derived
//! `PartialEq`, `Hash` and drop recurse through it), so a table's entries are measured as if written in place
//! ([`table_depth`], [`nests_in_all_past`]): lite-dialect's door decides its thread and its limits by those counts.

use crate::mir::SqlType;
use lite_base::identity::{Addr, Identity};
use lite_json::{Error, Node, Num, Obj};
use std::cell::RefCell;
use std::collections::HashMap;

/// The tag of a reference to an entry of the type table: none of MirJson's type tags.
pub const TYPE_REF_TAG: &str = "ref";

/// The args' member that holds the table.
pub const TYPES_KEY: &str = "types";

/// THE MOST TYPE OBJECTS ONE ENTRY STANDS FOR, its references followed: 2^26. A table can name a type whose
/// expansion doubles with each entry (two fields referring to one entry), which no walk of the type would end on;
/// MirJson's own text could not hold a type of more objects than this in one Java `String` (2^31 chars, 32 a type
/// object at least), so no hand-off that crossed before is refused by it.
pub const TYPE_OBJECTS_MAX: u64 = 1 << 26;

/// What tells one shared type from another while the table holds it: its kind and the identity of what it shares
/// (`lite_base::identity`: the table holds each type it has an identity of, so no other can have it).
type Key = (u8, Addr, Option<Addr>);

#[derive(Default)]
struct Table {
    /// the entries read, in order: a reference is a clone of one (a count)
    read: Vec<SqlType>,
    /// the entries written, by the type's identity, with the types themselves (held, so an address names one type
    /// for as long as the table lives)
    keys: HashMap<Key, usize>,
    held: Vec<SqlType>,
    written: Vec<Node>,
}

thread_local! {
    static TABLE: RefCell<Option<Table>> = const { RefCell::new(None) };
}

/// A call's type table, open on this thread until dropped: [`crate::read_type`] follows references into the entries
/// it was opened with, and [`crate::write_type`] writes each shared type once ([`TypeTable::written`]).
pub struct TypeTable {
    outer: Option<Table>,
}

impl TypeTable {
    /// The table of `entries`, each read with the entries before it: an entry that is no type, a reference to an
    /// entry not yet read, or an entry standing for more than [`TYPE_OBJECTS_MAX`] type objects is refused.
    pub fn open(entries: &[Node]) -> Result<TypeTable, Error> {
        let (_, objects) = measure(entries);
        let outer = TABLE.with(|t| t.borrow_mut().replace(Table::default()));
        let table = TypeTable { outer };
        for (i, entry) in entries.iter().enumerate() {
            if objects[i] > TYPE_OBJECTS_MAX {
                return Err(Error(format!(
                    "entry {i} of the type table stands for more than {TYPE_OBJECTS_MAX} type objects"
                )));
            }
            let t = crate::read::read_type(entry.as_obj()?)?;
            TABLE.with(|t0| {
                if let Some(open) = t0.borrow_mut().as_mut() {
                    open.read.push(t);
                }
            });
        }
        Ok(table)
    }

    /// The entries written since the table was opened (the answer's `types`), taken.
    pub fn written(&self) -> Node {
        TABLE.with(|t| {
            Node::Arr(t.borrow_mut().as_mut().map(|open| std::mem::take(&mut open.written)).unwrap_or_default())
        })
    }
}

impl Drop for TypeTable {
    fn drop(&mut self) {
        let outer = self.outer.take();
        // the table's types are dropped here, outside the borrow
        let ended = TABLE.with(|t| std::mem::replace(&mut *t.borrow_mut(), outer));
        drop(ended);
    }
}

/// The type `o` refers to, where a table is open on this thread and `o` is a reference; `None` where it is not one
/// or no table is open (MirJson's reader then refuses the tag by its name, as it always did).
pub(crate) fn referred(o: &Obj) -> Option<Result<SqlType, Error>> {
    if o.get("_type").and_then(|t| t.as_str().ok()) != Some(TYPE_REF_TAG) {
        return None;
    }
    TABLE.with(|t| {
        let t = t.borrow();
        let open = t.as_ref()?;
        Some(match o.i64("n") {
            Err(e) => Err(e),
            Ok(n) => match usize::try_from(n).ok().and_then(|n| open.read.get(n)) {
                Some(found) => Ok(found.clone()),
                None => Err(Error(format!(
                    "a type reference to entry {n} of a type table of {} entries read",
                    open.read.len()
                ))),
            },
        })
    })
}

/// Whether `t` holds a type that holds types: the types the table shares (any other is written in place).
fn shared(t: &SqlType) -> Option<Key> {
    let holds = |t: &SqlType| !matches!(t, SqlType::Scalar(_) | SqlType::Decimal { .. });
    match t {
        SqlType::Scalar(_) | SqlType::Decimal { .. } => None,
        SqlType::Array { element } => holds(element).then(|| (0, element.address(), None)),
        SqlType::Map { key, value } => {
            (holds(key) || holds(value)).then(|| (1, key.address(), Some(value.address())))
        }
        SqlType::Struct { fields } => fields.iter().any(|f| holds(&f.r#type)).then(|| (2, fields.address(), None)),
        SqlType::Tagged { slots } => slots.iter().any(|s| holds(&s.r#type)).then(|| (3, slots.address(), None)),
    }
}

/// `t` as the open table writes it: a reference to its entry, the entry written by `in_place` the first time; or
/// `None` where no table is open or `t` is a type written in place.
pub(crate) fn written(t: &SqlType, in_place: impl FnOnce() -> Node) -> Option<Node> {
    let open = TABLE.with(|t| t.borrow().is_some());
    if !open {
        return None;
    }
    let key = shared(t)?;
    let at = TABLE.with(|t0| t0.borrow().as_ref().and_then(|open| open.keys.get(&key).copied()));
    let n = match at {
        Some(n) => n,
        None => {
            // the entry's own types are written first (each a reference to an earlier entry), outside any borrow
            let entry = in_place();
            TABLE.with(|t0| {
                let mut t0 = t0.borrow_mut();
                let open = t0.as_mut().expect("the table was open");
                let n = open.written.len();
                open.written.push(entry);
                open.held.push(t.clone());
                open.keys.insert(key, n);
                n
            })
        }
    };
    let mut o = Obj::new();
    o.insert("_type", Node::Str(TYPE_REF_TAG.to_owned()));
    o.insert("n", Node::Num(Num::from_i64(n as i64)));
    Some(Node::Obj(o))
}

/// Each entry's levels of JSON and its type objects, as if its references were written in place (a reference to an
/// entry not before it counts as one object of one level: the reader refuses it). No recursion: an entry written
/// with nested types in place is walked with a list.
fn measure(entries: &[Node]) -> (Vec<usize>, Vec<u64>) {
    let mut depths: Vec<usize> = Vec::with_capacity(entries.len());
    let mut objects: Vec<u64> = Vec::with_capacity(entries.len());
    for entry in entries {
        let (mut depth, mut count) = (0usize, 0u64);
        let mut left: Vec<(&Node, usize)> = vec![(entry, 1)];
        while let Some((at, level)) = left.pop() {
            match at {
                Node::Obj(o) => {
                    match reference(o, depths.len()) {
                        Some(n) => {
                            depth = depth.max((level - 1).saturating_add(depths[n]));
                            count = count.saturating_add(objects[n]);
                        }
                        None => {
                            depth = depth.max(level);
                            if o.get("_type").is_some() {
                                count = count.saturating_add(1);
                            }
                            left.extend(o.iter().map(|(_, v)| (v, level + 1)));
                        }
                    }
                }
                Node::Arr(items) => {
                    depth = depth.max(level);
                    left.extend(items.iter().map(|v| (v, level + 1)));
                }
                _ => {}
            }
        }
        depths.push(depth);
        objects.push(count);
    }
    (depths, objects)
}

/// The entry `o` refers to, where it is a reference to one of the first `read` entries.
fn reference(o: &Obj, read: usize) -> Option<usize> {
    if o.get("_type").and_then(|t| t.as_str().ok()) != Some(TYPE_REF_TAG) {
        return None;
    }
    let n = usize::try_from(o.i64("n").ok()?).ok()?;
    (n < read).then_some(n)
}

/// The table of a call's parsed args, where they hold one.
fn table_of(args: &Node) -> Option<&[Node]> {
    match args {
        Node::Obj(o) => o.get(TYPES_KEY).and_then(|t| t.as_arr().ok()),
        _ => None,
    }
}

/// The most levels of JSON an entry of the args' type table would nest written in place; 0 where the args hold no
/// table.
pub fn table_depth(args: &Node) -> usize {
    table_of(args).map_or(0, |entries| measure(entries).0.into_iter().max().unwrap_or(0))
}

/// Whether the args would nest more than `most` levels of JSON with every reference written in place: what
/// `lite_json::parse_with_depth(text, most)` answers of MirJson's own text. No stack of the thread's is used.
pub fn nests_in_all_past(args: &Node, most: usize) -> bool {
    let Some(entries) = table_of(args) else {
        return false;
    };
    let (depths, _) = measure(entries);
    if depths.iter().all(|d| *d <= 1) {
        return false;
    }
    let mut left: Vec<(&Node, usize)> = vec![(args, 1)];
    while let Some((at, level)) = left.pop() {
        match at {
            Node::Obj(o) => match reference(o, depths.len()) {
                Some(n) => {
                    if (level - 1).saturating_add(depths[n]) > most {
                        return true;
                    }
                }
                None => left.extend(o.iter().map(|(_, v)| (v, level + 1))),
            },
            Node::Arr(items) => left.extend(items.iter().map(|v| (v, level + 1))),
            _ => {}
        }
    }
    false
}
