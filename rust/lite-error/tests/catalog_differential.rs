// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE CATALOG'S DIFFERENTIAL (the merge of main at 8d6bc27c5, 2026-11-30; the owner's ruling 48: "each kind's code,
//! operands and sentence byte for byte"): every `com.legend.error.CompileKind` as MAIN'S Java holds it, frozen in
//! rust/oracles/error/catalog.tsv by rust/oracles/error/ErrorCatalog.java (its header says what a line is), held to
//! lite-error's [`CompileKind`] line for line, in declaration order -- the name, the code (`ErrorCode.qualified`, and
//! `named` answering it), where upstream raises it, the arity, the template and a sample sentence. The differentials of
//! D, E and F reach the kinds their questions raise; this holds the ones no question reaches too. Bazel names the
//! oracle (`LITE_ERROR_CATALOG`) and the list (`LITE_ERROR_LISTED`); cargo reads them from the tree.
//!
//! Since stage G (2026-12-21, the owner's ruling 64) the oracle is main's own catalog, and the kinds lite-error holds
//! past main's -- the port's own, the sentences of its error-only fixes -- are THE LISTED DIFFERENCES
//! (rust/oracles/error/listed-differences.tsv: each kind with its line and cause). The test is red on a Rust kind main
//! lacks that the list does not name, a listed kind whose line is not Rust's, a listed kind main's catalog holds (a
//! stale row) and a listed row no Rust kind meets: identical + listed == total.

use std::collections::{BTreeMap, BTreeSet};

use lite_error::{CompileKind, ErrorCode, Raised};

/// `ErrorCatalog.json`: a JSON string, its quote, backslash and controls escaped, a control or a surrogate as a u-escape.
fn json(units: &[u16]) -> String {
    let mut out = String::from("\"");
    for &u in units {
        match u {
            0x22 => out.push_str("\\\""),
            0x5c => out.push_str("\\\\"),
            0x0a => out.push_str("\\n"),
            0x09 => out.push_str("\\t"),
            _ if u < 0x20 || (0xd800..0xe000).contains(&u) => out.push_str(&format!("\\u{u:04x}")),
            _ => out.push(char::from_u32(u32::from(u)).expect("a BMP scalar")),
        }
    }
    out.push('"');
    out
}

fn units(s: &str) -> Vec<u16> {
    s.encode_utf16().collect()
}

/// The kind's line as ErrorCatalog writes it.
fn line(k: CompileKind) -> String {
    let n = k.arity();
    let own: Vec<Vec<u16>> = (1..=n).map(|i| units(&format!("%{i}$s"))).collect();
    let mut sample: Vec<Vec<u16>> = (1..=n).map(|i| units(&format!("<{i}>"))).collect();
    sample.push(units("<unread>"));
    assert_eq!(
        ErrorCode::named(&k.qualified()),
        Some(ErrorCode::Compile(k)),
        "{}",
        k.name()
    );
    format!(
        "{}\t{}\t{}\t{}\t{}\t{}",
        k.name(),
        k.qualified(),
        match k.raised() {
            Raised::Compiling => "COMPILING",
            Raised::Running => "RUNNING",
        },
        n,
        json(&k.sentence(&own)),
        json(&k.sentence(&sample))
    )
}

fn oracle_file(variable: &str, file: &str) -> String {
    let path =
        std::env::var(variable).unwrap_or_else(|_| format!("{}/../oracles/error/{file}", env!("CARGO_MANIFEST_DIR")));
    std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{path}: {e}"))
}

/// The list's rows: a port-only kind's name and its line as lite-error writes it.
fn listed(text: &str) -> BTreeMap<String, String> {
    let mut rows = BTreeMap::new();
    for l in text.lines().filter(|l| !l.is_empty() && !l.starts_with('#')) {
        let f: Vec<&str> = l.split('\t').collect();
        assert!(
            f.len() == 10 && f[0] == "catalog.tsv",
            "a listed row is file, kind, class, cause and the kind's six fields: {l}"
        );
        assert_eq!(f[1], f[4], "a listed row's line is its own kind's: {l}");
        assert!(
            rows.insert(f[1].to_owned(), f[4..].join("\t")).is_none(),
            "listed twice: {}",
            f[1]
        );
    }
    rows
}

/// What the contract finds wrong between main's catalog (`java`, its lines), Rust's (`rust`, name and line per kind, in
/// order) and the list; empty when identical + listed == total.
fn held(java: &[&str], rust: &[(String, String)], listed: &BTreeMap<String, String>) -> Vec<String> {
    let mut wrong = Vec::new();
    let mut met = BTreeSet::new();
    for (i, (name, line)) in rust.iter().enumerate() {
        match (java.get(i), listed.get(name)) {
            (Some(j), _) if *j == line => {}
            (Some(j), _) => wrong.push(format!("{name}: Rust writes {line:?}, main's catalog holds {j:?}")),
            (None, None) => wrong.push(format!(
                "{name}: a kind main's catalog lacks, and the list does not name it"
            )),
            (None, Some(l)) if l == line => {
                met.insert(name.as_str());
            }
            (None, Some(l)) => wrong.push(format!("{name}: listed as {l:?}, Rust writes {line:?}")),
        }
    }
    if java.len() > rust.len() {
        wrong.push(format!(
            "main's catalog holds {} kinds, Rust {}",
            java.len(),
            rust.len()
        ));
    }
    for name in listed.keys() {
        if java.iter().any(|j| j.split('\t').next() == Some(name.as_str())) {
            wrong.push(format!("{name}: a stale listed row, main's catalog holds the kind"));
        } else if !met.contains(name.as_str()) {
            wrong.push(format!("{name}: a listed row no Rust kind meets"));
        }
    }
    if wrong.is_empty() {
        assert_eq!(java.len() + met.len(), rust.len(), "identical + listed == total");
    }
    wrong
}

fn rust_lines() -> Vec<(String, String)> {
    CompileKind::VALUES
        .iter()
        .map(|k| (k.name().to_owned(), line(*k)))
        .collect()
}

#[test]
fn every_compile_kind_is_javas_or_listed() {
    let oracle = oracle_file("LITE_ERROR_CATALOG", "catalog.tsv");
    let mut lines = oracle.lines();
    let head = lines.next().unwrap_or_default().to_owned();
    let java: Vec<&str> = lines.collect();
    assert_eq!(
        head,
        format!("# {} kinds", java.len()),
        "the oracle's count is its lines'"
    );
    let listed = listed(&oracle_file("LITE_ERROR_LISTED", "listed-differences.tsv"));
    let rust = rust_lines();
    let wrong = held(&java, &rust, &listed);
    println!(
        "[catalog-differential] {} kinds: {} identical to main's, {} listed, {} wrong",
        rust.len(),
        java.len().min(rust.len()),
        listed.len(),
        wrong.len()
    );
    assert!(
        wrong.is_empty(),
        "the catalog is not main's plus the listed kinds:\n{}",
        wrong.join("\n")
    );
}

#[test]
fn the_contract_is_red_on_each_kind_of_breach() {
    let rust = rust_lines();
    let n = rust.len();
    let java: Vec<&str> = rust[..n - 2].iter().map(|(_, l)| l.as_str()).collect();
    let row = |i: usize| (rust[i].0.clone(), rust[i].1.clone());
    let list: BTreeMap<String, String> = [row(n - 2), row(n - 1)].into_iter().collect();
    assert!(held(&java, &rust, &list).is_empty());
    // (a) a kind main lacks that the list does not name
    let one: BTreeMap<String, String> = [row(n - 1)].into_iter().collect();
    assert!(held(&java, &rust, &one)[0].contains("does not name"));
    // (b) a listed line Rust does not write
    let mut flipped = list.clone();
    flipped.get_mut(&rust[n - 1].0).unwrap().push('x');
    assert!(held(&java, &rust, &flipped)[0].contains("listed as"));
    // (c) a stale row: main's catalog holds the listed kind
    let all: Vec<&str> = rust.iter().map(|(_, l)| l.as_str()).collect();
    assert!(held(&all, &rust, &one)[0].contains("stale"));
    // (d) a listed row no Rust kind meets
    let mut extra = list.clone();
    extra.insert("NO_SUCH_KIND".to_owned(), "NO_SUCH_KIND".to_owned());
    assert!(held(&java, &rust, &extra)[0].contains("no Rust kind meets"));
    // and a line of main's that Rust writes otherwise
    let mut moved = java.clone();
    moved[0] = "MISSING\tother";
    assert!(held(&moved, &rust, &list)[0].contains("main's catalog holds"));
}

#[test]
fn the_template_round_trips_and_a_differing_one_is_found() {
    // the oracle's line names its own kind's template: a kind whose sentence moved a byte writes another line
    let l = line(CompileKind::Missing);
    assert_eq!(
        l,
        "MISSING\tcompile.MISSING\tCOMPILING\t2\t\"Can't find %1$s '%2$s'\"\t\"Can't find <1> '<2>'\""
    );
    assert_ne!(
        line(CompileKind::MissingClassMappingId),
        line(CompileKind::MissingClassMapping)
    );
    assert_eq!(
        json(&[0x22, 0x5c, 0x0a, 0x09, 0x01, 0xd800, 0x41]),
        "\"\\\"\\\\\\n\\t\\u0001\\ud800A\""
    );
}
