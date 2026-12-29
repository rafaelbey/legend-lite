// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! A TYPE READ ONCE, however many times it is held (stage S, step S4).
//!
//! A type that holds types shares them ([`SqlType`]): a type held twice a level is as many objects as it has levels
//! and two to the levels of them written in place, and main's records hold exactly that (a struct literal's type is
//! its fields' own types). Main answers such a statement wherever nothing of its Java reads the type through
//! (MEASURED: 40 levels at DuckDb, Postgres, Databricks, Snowflake, MariaDb, MySql, MongoDb), so nothing here may
//! read it through either. Two reads did, where main's Java has none:
//!
//! - a type's HASH ([`SqlType`]'s `Hash`): a raise site is found by its operands' hash where Java scans a list by
//!   `equals`, which is `==` first;
//! - a type's TEXT as part of a key (`CommonSubexpressions`' pooled tree keys a node by the text of its own fields,
//!   where Java's pool is a `HashMap` of records -- that one main reads through too, by `hashCode`).
//!
//! While a [`TypeMemo`] is open on the thread, each shared part of a type is read ONCE: its hash and its number are
//! kept by the part's identity, for a type that is not SMALL ([`small`]) (`lite_base::identity`: the memo holds every part it has an identity of, as Java's
//! `IdentityHashMap` its keys, so no other part can have that address while the memo lives). A type's hash is the
//! same number with a memo open and with none -- a function of its content alone -- so a map keyed under one and
//! read under the other finds its keys. A type's NUMBER is one for equal types and two for unequal ones, within one
//! memo: [`TypeMemo::keyed`] writes it for the type's `Debug` text, for a key that is compared and never shown.

use crate::mir::{SqlType, StructField, TaggedSlot};
use lite_base::identity::IdMap;
use std::cell::{Cell, RefCell};
use std::collections::HashMap;
use std::hash::{Hash, Hasher};
use std::sync::Arc;

/// What is kept of each shared part, by the part's identity: an array's element, a map's key and value, a struct's
/// fields, a tagged type's slots.
struct ByPart<V> {
    arrays: IdMap<Arc<SqlType>, V>,
    maps: IdMap<Arc<SqlType>, IdMap<Arc<SqlType>, V>>,
    structs: IdMap<Arc<[StructField]>, V>,
    tagged: IdMap<Arc<[TaggedSlot]>, V>,
}

impl<V: Copy> ByPart<V> {
    fn new() -> ByPart<V> {
        ByPart {
            arrays: IdMap::new(),
            maps: IdMap::new(),
            structs: IdMap::new(),
            tagged: IdMap::new(),
        }
    }

    fn get(&self, t: &SqlType) -> Option<V> {
        match t {
            SqlType::Scalar(_) | SqlType::Decimal { .. } => None,
            SqlType::Array { element } => self.arrays.get(element).copied(),
            SqlType::Map { key, value } => self.maps.get(key).and_then(|values| values.get(value)).copied(),
            SqlType::Struct { fields } => self.structs.get(fields).copied(),
            SqlType::Tagged { slots } => self.tagged.get(slots).copied(),
        }
    }

    fn put(&mut self, t: &SqlType, v: V) {
        match t {
            SqlType::Scalar(_) | SqlType::Decimal { .. } => {}
            SqlType::Array { element } => {
                self.arrays.insert(Arc::clone(element), v);
            }
            SqlType::Map { key, value } => {
                self.maps
                    .get_or_insert_with(Arc::clone(key), IdMap::new)
                    .insert(Arc::clone(value), v);
            }
            SqlType::Struct { fields } => {
                self.structs.insert(Arc::clone(fields), v);
            }
            SqlType::Tagged { slots } => {
                self.tagged.insert(Arc::clone(slots), v);
            }
        }
    }
}

struct Memo {
    hashes: ByPart<(u64, u64)>,
    numbers: ByPart<usize>,
    /// a type's number by its own text: its kind, its names, and its parts' numbers (or their text, where a part
    /// holds no type)
    by_text: HashMap<String, usize>,
}

thread_local! {
    static MEMO: RefCell<Option<Memo>> = const { RefCell::new(None) };
    /// whether a type's `Debug` text is its number ([`TypeMemo::keyed`])
    static KEYED: Cell<bool> = const { Cell::new(false) };
}

/// The thread's memo of types, open until dropped. One opened while another is open is that one (a type's hash and
/// number are functions of its content: the outer memo's are the inner's).
pub struct TypeMemo {
    opened: bool,
}

impl TypeMemo {
    pub fn open() -> TypeMemo {
        let opened = MEMO.with(|m| {
            let mut m = m.borrow_mut();
            if m.is_some() {
                return false;
            }
            *m = Some(Memo {
                hashes: ByPart::new(),
                numbers: ByPart::new(),
                by_text: HashMap::new(),
            });
            true
        });
        TypeMemo { opened }
    }

    /// `write` with each type that holds types written, by `Debug`, as its NUMBER in the open memo (`Type#<n>`: one
    /// number for equal types, two for unequal ones) and not as its content: for a text that is a key, compared
    /// within the memo's life and shown to nobody. With no memo open, `write` as it is.
    pub fn keyed<T>(write: impl FnOnce() -> T) -> T {
        if !MEMO.with(|m| m.borrow().is_some()) {
            return write();
        }
        struct Back(bool);
        impl Drop for Back {
            fn drop(&mut self) {
                KEYED.set(self.0);
            }
        }
        let _back = Back(KEYED.replace(true));
        write()
    }
}

impl Drop for TypeMemo {
    fn drop(&mut self) {
        if self.opened {
            // the memo's types are dropped here, outside the borrow
            let ended = MEMO.with(|m| m.borrow_mut().take());
            drop(ended);
        }
    }
}

/// The most types that hold types a type may hold, itself counted, and still be read as it is written.
const SMALL: usize = 64;

/// Whether `t` is SMALL: [`SMALL`] types that hold types at most, itself counted, each holder's counted (a type held
/// twice is two). A small type is read as it is, the memo untouched -- its hash the derived one's work, its text in
/// a key its own text -- so a statement of small types alone allocates and computes here what it did before the
/// memo (every statement of the oracles and the benchmark: MEASURED, `sql_bench_alloc mem` byte-identical on the 84
/// input files). A type that is not small is one the memo reads once a shared part. Whether a type is small is a
/// function of its content, so equal types are read one way.
pub(crate) fn small(t: &SqlType) -> bool {
    fn under(t: &SqlType, left: &mut usize) -> bool {
        match t {
            SqlType::Scalar(_) | SqlType::Decimal { .. } => true,
            _ if *left == 0 => false,
            SqlType::Array { element } => {
                *left -= 1;
                under(element, left)
            }
            SqlType::Map { key, value } => {
                *left -= 1;
                under(key, left) && under(value, left)
            }
            SqlType::Struct { fields } => {
                *left -= 1;
                fields.iter().all(|f| under(&f.r#type, left))
            }
            SqlType::Tagged { slots } => {
                *left -= 1;
                slots.iter().all(|s| under(&s.r#type, left))
            }
        }
    }
    under(t, &mut { SMALL })
}

/// The number `t` is written as, where a key is being written ([`TypeMemo::keyed`]) and `t` is not small.
pub(crate) fn keyed_number(t: &SqlType) -> Option<usize> {
    if !KEYED.get() || small(t) {
        return None;
    }
    Some(number(t))
}

/// The number of `t`, a type that is not small, in the open memo: found by its parts' identity, or made of its own
/// text over its parts' numbers (a small part: its own text).
fn number(t: &SqlType) -> usize {
    if let Some(n) = MEMO.with(|m| m.borrow().as_ref().and_then(|m| m.numbers.get(t))) {
        return n;
    }
    use std::fmt::Write;
    // (a write into a `String` does not fail)
    fn part(t: &SqlType, out: &mut String) {
        if small(t) {
            let _ = write!(out, "{t:?}");
        } else {
            let _ = write!(out, "#{}", number(t));
        }
    }
    let mut own = String::new();
    match t {
        SqlType::Scalar(_) | SqlType::Decimal { .. } => {
            let _ = write!(own, "{t:?}");
        }
        SqlType::Array { element } => {
            own.push_str("A ");
            part(element, &mut own);
        }
        SqlType::Map { key, value } => {
            own.push_str("M ");
            part(key, &mut own);
            own.push(' ');
            part(value, &mut own);
        }
        SqlType::Struct { fields } => {
            own.push('S');
            for f in fields.iter() {
                let _ = write!(own, " {:?} ", f.name);
                part(&f.r#type, &mut own);
            }
        }
        SqlType::Tagged { slots } => {
            own.push('T');
            for s in slots.iter() {
                let _ = write!(own, " {:?} ", s.kind);
                part(&s.r#type, &mut own);
            }
        }
    }
    MEMO.with(|m| {
        let mut m = m.borrow_mut();
        let m = m.as_mut().expect("a key is written with a memo open");
        let next = m.by_text.len();
        let n = *m.by_text.entry(own).or_insert(next);
        m.numbers.put(t, n);
        n
    })
}

/// The two words the `Hash` of a type that is not small writes: a function of the type's content, read once a shared
/// part where a memo is open (a small part's words are made of it as it is).
pub(crate) fn hash_words(t: &SqlType) -> (u64, u64) {
    let open = !small(t) && MEMO.with(|m| m.borrow().is_some());
    if open && let Some(words) = MEMO.with(|m| m.borrow().as_ref().and_then(|m| m.hashes.get(t))) {
        return words;
    }
    // two lanes (a content identity of 128 bits is kept as one: `CommonSubexpressions`' memo of selects)
    let mut a = std::collections::hash_map::DefaultHasher::new();
    let mut b = std::collections::hash_map::DefaultHasher::new();
    b.write_u64(0x9e37_79b9_7f4a_7c15);
    let mut both = |x: u64| {
        a.write_u64(x);
        b.write_u64(x);
    };
    let part = |t: &SqlType, both: &mut dyn FnMut(u64)| match t {
        SqlType::Scalar(_) | SqlType::Decimal { .. } => both(flat(t)),
        _ => {
            let (x, y) = hash_words(t);
            both(x);
            both(y);
        }
    };
    match t {
        SqlType::Scalar(_) | SqlType::Decimal { .. } => both(flat(t)),
        SqlType::Array { element } => {
            both(1);
            part(element, &mut both);
        }
        SqlType::Map { key, value } => {
            both(2);
            part(key, &mut both);
            part(value, &mut both);
        }
        SqlType::Struct { fields } => {
            both(3);
            both(fields.len() as u64);
            for f in fields.iter() {
                both(text(&f.name));
                part(&f.r#type, &mut both);
            }
        }
        SqlType::Tagged { slots } => {
            both(4);
            both(slots.len() as u64);
            for s in slots.iter() {
                both(text(&s.kind));
                part(&s.r#type, &mut both);
            }
        }
    }
    let words = (a.finish(), b.finish());
    if open {
        MEMO.with(|m| {
            if let Some(m) = m.borrow_mut().as_mut() {
                m.hashes.put(t, words);
            }
        });
    }
    words
}

fn text(s: &str) -> u64 {
    let mut h = std::collections::hash_map::DefaultHasher::new();
    s.hash(&mut h);
    h.finish()
}

/// The hash word of a type that holds no type.
fn flat(t: &SqlType) -> u64 {
    let mut h = std::collections::hash_map::DefaultHasher::new();
    match t {
        SqlType::Scalar(s) => {
            h.write_u8(0);
            s.hash(&mut h);
        }
        SqlType::Decimal { precision, scale } => {
            h.write_u8(5);
            precision.hash(&mut h);
            scale.hash(&mut h);
        }
        _ => unreachable!("a type that holds types is hashed by its parts"),
    }
    h.finish()
}
