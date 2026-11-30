// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE CATALOG'S DIFFERENTIAL (the merge of main at 8d6bc27c5, 2026-11-30; the owner's ruling 48: "each kind's code,
//! operands and sentence byte for byte"): every `com.legend.error.CompileKind` as Java holds it, frozen in
//! rust/oracles/error/catalog.tsv by rust/oracles/error/ErrorCatalog.java (its header says what a line is), held to
//! lite-error's [`CompileKind`] line for line, in declaration order -- the name, the code (`ErrorCode.qualified`, and
//! `named` answering it), where upstream raises it, the arity, the template and a sample sentence. The differentials of
//! D, E and F reach the kinds their questions raise; this holds the ones no question reaches too. Bazel names the
//! oracle (`LITE_ERROR_CATALOG`); cargo reads it from the tree.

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

#[test]
fn every_compile_kind_is_javas() {
    let path = std::env::var("LITE_ERROR_CATALOG")
        .unwrap_or_else(|_| concat!(env!("CARGO_MANIFEST_DIR"), "/../oracles/error/catalog.tsv").to_owned());
    let oracle = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{path}: {e}"));
    let mut lines = oracle.lines();
    assert_eq!(
        lines.next(),
        Some(format!("# {} kinds", CompileKind::VALUES.len()).as_str()),
        "the oracle's count is Rust's"
    );
    let java: Vec<&str> = lines.collect();
    assert_eq!(java.len(), CompileKind::VALUES.len(), "one line per kind");
    for (k, j) in CompileKind::VALUES.iter().zip(java) {
        assert_eq!(line(*k), j, "{}", k.name());
    }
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
