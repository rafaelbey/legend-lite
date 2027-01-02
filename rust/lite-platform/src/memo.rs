// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The memo of a table answered when asked (Java's `ConcurrentHashMap` and its `putIfAbsent`, in
//! `DeclarationTable.Asked` and `ImplementationTable.Asked`): each key's answer worked out the first time it is asked
//! and kept, lent for the table's life. An answer is never replaced and never removed, so the memo only grows: a fixed
//! row of buckets, each a chain of cells set once (`OnceLock`), read without a lock and with no `unsafe`.

use std::collections::hash_map::RandomState;
use std::hash::{BuildHasher, Hash};
use std::sync::OnceLock;

const BUCKETS: usize = 256;

pub(crate) struct Memo<K, V> {
    buckets: Box<[OnceLock<Box<Cell<K, V>>>]>,
    hasher: RandomState,
}

struct Cell<K, V> {
    key: K,
    value: V,
    next: OnceLock<Box<Cell<K, V>>>,
}

impl<K: Eq + Hash + Clone, V> Memo<K, V> {
    pub(crate) fn new() -> Memo<K, V> {
        Memo {
            buckets: (0..BUCKETS).map(|_| OnceLock::new()).collect(),
            hasher: RandomState::new(),
        }
    }

    /// `key`'s answer: the one kept, or `work`'s, kept now. `work` may ask another memo, never this one.
    pub(crate) fn get_or_insert_with(&self, key: &K, work: impl FnOnce() -> V) -> &V {
        let mut work = Some(work);
        let mut slot = &self.buckets[(self.hasher.hash_one(key) % BUCKETS as u64) as usize];
        loop {
            // an empty slot takes this key's cell (`work` runs once, here); a full one is another key's, or this
            // key's set meanwhile by another thread
            let cell = slot.get_or_init(|| {
                let work = work.take().expect("a cell is made once");
                Box::new(Cell {
                    key: key.clone(),
                    value: work(),
                    next: OnceLock::new(),
                })
            });
            if cell.key == *key {
                return &cell.value;
            }
            slot = &cell.next;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::Memo;

    #[test]
    fn an_answer_is_worked_out_once_and_kept() {
        let memo: Memo<u32, String> = Memo::new();
        let mut asked = 0;
        for round in 0..2 {
            // more keys than buckets: every chain is walked
            for k in 0..1000u32 {
                let v = memo.get_or_insert_with(&k, || {
                    asked += 1;
                    format!("v{k}")
                });
                assert_eq!(v, &format!("v{k}"), "round {round}");
            }
        }
        assert_eq!(asked, 1000);
    }
}
