// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE LISTED DIFFERENCES of a lower oracle (stage G, 2026-12-21; the owner's ruling 64): since the frozen stores hold
//! MAIN'S Java's answers, the keys where this crate answers otherwise on purpose -- and only in an error: main refuses
//! or crashes and Rust refuses too -- are named in the store's `listed-differences.tsv` (its header is the contract),
//! one row per key: file, text sha, dialect, Rust's hash, class, main's exception, cause.
//!
//! [`Listed::hold`] is the contract on one key, and it is not an exemption: a key is IDENTICAL (the store's line is
//! Rust's hash and the list does not name it) or LISTED (the store's line is not Rust's, the list names the key, and
//! Rust's hash is exactly the listed one); an unlisted difference, a listed key whose hash Rust does not answer and a
//! listed key whose store line equals Rust's (a stale row) are errors, and so is every listed row a full run never
//! met ([`Listed::unmet`]). identical + listed == total.
//!
//! The same file stands in lite-builtin, lite-names, lite-normalizer and lite-element (tests share no crate).

use std::collections::{HashMap, HashSet};

/// A key: the text's sha and the dialect.
pub type Key = (String, String);

pub struct Listed {
    /// Rust's hash per listed key.
    rust: HashMap<Key, String>,
}

/// A key the contract holds.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Held {
    Identical,
    Listed,
}

impl Listed {
    /// The rows of the store file `file` (the list's first column) in the list at `path`, whose every row names one of
    /// the store's listed `files` (a row for any other file would be met by no differential).
    pub fn read(path: &str, file: &str, files: &[&str]) -> Listed {
        let text = std::fs::read_to_string(path).unwrap_or_else(|e| panic!("the listed differences {path}: {e}"));
        let mut rust = HashMap::new();
        for l in text.lines().filter(|l| !l.is_empty() && !l.starts_with('#')) {
            let f: Vec<&str> = l.split('\t').collect();
            assert!(
                f.len() == 7 && f[1].len() == 64 && f[3].len() == 64,
                "a listed row is file, text sha, dialect, Rust's hash, class, main's exception, cause: {l}"
            );
            assert!(
                files.contains(&f[0]),
                "a listed row names {}, not one of {files:?}: {l}",
                f[0]
            );
            if f[0] == file {
                assert!(
                    rust.insert((f[1].to_owned(), f[2].to_owned()), f[3].to_owned())
                        .is_none(),
                    "listed twice: {file} {} {}",
                    f[2],
                    f[1]
                );
            }
        }
        Listed { rust }
    }

    /// How many keys the list names.
    pub fn len(&self) -> usize {
        self.rust.len()
    }

    /// The contract on one key: `store` is the frozen line's hash (main's), `rust` this crate's.
    pub fn hold(&self, key: &Key, store: &str, rust: &str) -> Result<Held, String> {
        match (store == rust, self.rust.get(key)) {
            (true, None) => Ok(Held::Identical),
            (true, Some(_)) => Err("a stale listed row: the store's line is Rust's answer".to_owned()),
            (false, Some(listed)) if listed == rust => Ok(Held::Listed),
            (false, Some(listed)) => Err(format!("listed, but Rust answers {rust} and the list says {listed}")),
            (false, None) => Err("differs from the store's line and is not listed".to_owned()),
        }
    }

    /// The listed keys among `asked` that no ask met as listed (`asked` answering whether a run asked a key at all: a
    /// full run asks every key, so every row).
    pub fn unmet(&self, met: &HashSet<Key>, asked: impl Fn(&Key) -> bool) -> Vec<String> {
        let mut out: Vec<String> = self
            .rust
            .keys()
            .filter(|k| asked(k) && !met.contains(*k))
            .map(|k| format!("{} {}: a listed row never met", k.1, k.0))
            .collect();
        out.sort();
        out
    }
}
