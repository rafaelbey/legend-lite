// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! lite-front's doors held to Java's (docs/rust-port/PHASE2.md §3, the differential): every question of the front
//! oracle (`LITE_FRONT_QUESTIONS`) whose door Rust answers, answered by Rust and written in the canonical form
//! (`lite_front::doors::answer_form`), that form's SHA-256 compared with the one Java's door gave the same question
//! (`LITE_FRONT_ANSWERS`, rust/oracles/front/answers.tsv: `//core:front_answers`' output frozen before the Java parser
//! was deleted, step 6a -- one line per ask, in the questions file's order; rust/oracles/front/MANIFEST.tsv).
//!
//! A question of the suite's set that holds a construct the Rust parser refuses while the swap stands is neither
//! identical nor a deliberate difference: it is HELD, by class and count (`support/refused.rs`, the class
//! `refused-under-the-swap`: the owner's rulings 71 and 72). So, per door: identical + listed + held == total.
//!
//! One test per door asserts at least its floor (`tests/<door>-floor.txt` among `LITE_FRONT_FLOORS`) of its questions
//! identical; a floor only rises. Each prints its counts by dialect and kind and its first mismatches; with
//! `LITE_FRONT_MISMATCHES` naming a directory, each mismatch's Rust form is written there as
//! `<door>.<dialect>.<sha>.rust.txt`. Java's answer to it is in the archive MANIFEST.tsv names (the line whose door,
//! dialect and sha are the question's); while the Java parser exists,
//! `bazel run //core:front_show -- QUESTIONS DIR door:dialect:sha...` writes it beside Rust's.
//!
//! Java's model answers were given with one overlay grammar registered, the test jar's `ToySectionGrammar`
//! (core/src/test/java/com/legend/parser/ToySectionGrammar.java); the model door's questions are asked with it
//! registered too, its part played here as the shim plays an overlay's ([`toy_splice`]).

#[path = "support/deliberate.rs"]
mod deliberate;
#[path = "support/refused.rs"]
mod refused;

use deliberate::{Deliberate, is_the_new_answer, raw_answer};
use lite_front::codec::{self, Codec};
use lite_front::doors::{Answer, Dialect, JavaError, answer_form, on_parse_stack, pmcd_answer_form};
use lite_front::element_parser::lines_of;
use lite_front::jtypes::JStr;
use lite_front::lexer::tokenize;
use lite_front::model_parser::{OverlayGrammar, PmcdAnswer};
use lite_front::probes::{self, TokenEntry};
use lite_front::records::{Element, POpaqueElement, PmcdParserParsed};
use lite_front::sha256::sha256_utf16le;
use lite_front::ustr::{ends_with, starts_with, strip, u};
use lite_front::wire;
use refused::{Refused, Tally};
use std::collections::BTreeMap;
use std::fs::File;
use std::io::{BufRead, BufReader};

const SHOWN: usize = 25;

/// `ToySectionGrammar.parse`: each line `Toy x::Name;` (stripped) an element `x::Name`, its JSON
/// `{"_type":"toy","name":"x::Name"}`.
fn toy(text: &[u16]) -> Vec<(Vec<u16>, Vec<u16>)> {
    let mut out = Vec::new();
    for line in lines_of(text) {
        let t = strip(line);
        if starts_with(t, "Toy ") && ends_with(t, ";") {
            let fqn = strip(&t[4..t.len() - 1]).to_vec();
            let mut json = u("{\"_type\":\"toy\",\"name\":\"");
            json.extend_from_slice(&fqn);
            json.extend(u("\"}"));
            out.push((fqn, json));
        }
    }
    out
}

/// The shim's part for the toy overlay (Java's `PmcdParser.registered` and `OverlayElementSink`): the grammar called
/// on each overlay section's text, in section order, before the door's own error is raised; its elements spliced where
/// the door says, as `POpaqueElement`s with no span, their paths, each once, the section's index entry.
fn toy_splice(text: &[u16], answer: PmcdAnswer) -> Answer<PmcdParserParsed> {
    let called: Vec<Vec<(Vec<u16>, Vec<u16>)>> = answer
        .overlays
        .iter()
        .map(|o| toy(&text[o.start_offset..o.end_offset]))
        .collect();
    let mut parsed = answer.parsed?;
    for (o, elements) in answer.overlays.iter().zip(called).rev() {
        let Some(Element::PSectionIndex(index)) = parsed.model.elements.last_mut() else {
            panic!("the section index is the answer's last element");
        };
        let paths = &mut index.sections[o.section_index].elements;
        for (fqn, _) in &elements {
            let path = Some(JStr(fqn.clone()));
            if !paths.contains(&path) {
                paths.push(path);
            }
        }
        for (k, (fqn, json)) in elements.into_iter().enumerate() {
            parsed.model.elements.insert(
                o.element_index + k,
                Element::POpaqueElement(Box::new(POpaqueElement {
                    qualified_name: JStr(fqn),
                    section_name: JStr(o.name.clone()),
                    protocol_json: JStr(json),
                    source_information: None,
                })),
            );
        }
    }
    Ok(parsed)
}

/// A question's canonical answer, the model door's with the toy overlay registered.
fn form(door: &str, dialect: Dialect, text: &[u16]) -> Vec<u16> {
    if door != "pmcd" {
        return answer_form(door, dialect, text);
    }
    let toy_name = u("Toy");
    let overlays = [OverlayGrammar {
        name: &toy_name,
        lexable: false,
    }];
    pmcd_answer_form(dialect, text, &overlays, &toy_splice)
}

fn env(name: &str) -> String {
    std::env::var(name).unwrap_or_else(|_| panic!("{name} names the file to read"))
}

/// The environment variable of a question set: the saved set's files are named by `LITE_FRONT_<NAME>`, the suite
/// inputs' (rust/oracles/front/suite-*, stage G's G5: every text main's test suite sends to the parser's doors that
/// the saved set does not hold) by `LITE_FRONT_SUITE_<NAME>`.
fn var(suite: bool, name: &str) -> String {
    if suite {
        format!("LITE_FRONT_SUITE_{name}")
    } else {
        format!("LITE_FRONT_{name}")
    }
}

fn floor(suite: bool, door: &str) -> usize {
    let wanted = format!("{door}-floor.txt");
    let path = env(&var(suite, "FLOORS"))
        .split_whitespace()
        .find(|p| p.ends_with(&wanted))
        .unwrap_or_else(|| panic!("no {wanted} among the floors"))
        .to_owned();
    // its `#` lines are the floor's dated history (since the merge of main at 4dfbb5b76, 2026-11-23), as
    // rust/lite-dialect's floor files' are; the first other line is the floor
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("cannot read the floor {path}: {e}"));
    text.lines()
        .map(str::trim)
        .find(|l| !l.is_empty() && !l.starts_with('#'))
        .and_then(|l| l.parse().ok())
        .unwrap_or_else(|| panic!("{path} holds no floor (a count of questions)"))
}

/// Whether the suite inputs are left unasked: under a bare `cargo test -- --include-ignored` with only the saved set's
/// variables (the runbooks' lines), a suite case prints that it asked nothing and passes. Under Bazel (`TEST_TARGET`
/// is set) the suite's variables must be there: the lane always asks.
fn suite_unasked(suite: bool, what: &str) -> bool {
    if !suite || std::env::var_os("LITE_FRONT_SUITE_QUESTIONS").is_some() {
        return false;
    }
    assert!(
        std::env::var_os("TEST_TARGET").is_none(),
        "LITE_FRONT_SUITE_QUESTIONS names the suite inputs: a Bazel lane always asks them"
    );
    println!("[front-suite-{what}] NOT ASKED: LITE_FRONT_SUITE_QUESTIONS is unset");
    true
}

fn differential(suite: bool, door: &str) {
    if suite_unasked(suite, door) {
        return;
    }
    // [door, dialect, the form's sha, A or E] per ask, in the questions file's order: walked in lockstep with it
    let mut java = BufReader::new(File::open(env(&var(suite, "ANSWERS"))).unwrap()).lines();
    let dump = std::env::var("LITE_FRONT_MISMATCHES").ok();
    let mut counts: BTreeMap<String, (usize, usize)> = BTreeMap::new();
    let (mut asked, mut matched, mut listed) = (0usize, 0usize, 0usize);
    let mut differ: Vec<String> = Vec::new();
    let deliberate = Deliberate::load_from(&var(suite, "DELIBERATE"));
    let refused = Refused::load(suite, &deliberate);
    let mut held = Tally::default();
    let mut wrong: Vec<String> = Vec::new();
    for line in BufReader::new(File::open(env(&var(suite, "QUESTIONS"))).unwrap()).lines() {
        let line = line.unwrap();
        let q = wire::parse(&line, 64).unwrap();
        let sha = q.get("sha").and_then(wire::Json::as_string).unwrap();
        let text = q.get("text").and_then(wire::Json::as_units).unwrap();
        for a in q.get("asks").and_then(wire::Json::as_array).unwrap() {
            let pair = a.as_array().unwrap();
            let (ask_door, dialect_name) = (pair[0].as_string().unwrap(), pair[1].as_string().unwrap());
            let java_line = java
                .next()
                .unwrap_or_else(|| panic!("Java answered no {ask_door} {dialect_name} {sha}"))
                .unwrap();
            let f: Vec<&str> = java_line.split('\t').collect();
            assert!(
                f.len() == 4 && f[0] == ask_door && f[1] == dialect_name,
                "the frozen answers are out of step with the questions at {ask_door} {dialect_name} {sha}: {java_line}"
            );
            if ask_door != door {
                continue;
            }
            let (java_hash, java_kind) = (f[2], f[3]);
            let dialect = Dialect::from_java(&dialect_name).unwrap();
            asked += 1;
            let form = form(door, dialect, text);
            let rust_kind = if form.first() == Some(&u16::from(b'A')) {
                "A"
            } else {
                "E"
            };
            let c = counts.entry(format!("{dialect_name} {java_kind}")).or_default();
            c.0 += 1;
            if let Err(raw) = raw_answer(door, &dialect_name, &sha, &form) {
                wrong.push(raw);
            }
            if let Some(expected) = deliberate.expected(door, &dialect_name, &sha) {
                listed += 1;
                if sha256_utf16le(&form) == *java_hash {
                    wrong.push(format!(
                        "{door} {dialect_name} {sha}: listed, yet identical to Java's frozen answer"
                    ));
                }
                // the suite's list is error-only (its header): the one class where main may answer and Rust refuse is
                // `refused-under-the-swap`, held apart below
                if suite && java_kind != "E" {
                    wrong.push(format!(
                        "{door} {dialect_name} {sha}: listed, yet Java answers (a listed row of the suite is error-only)"
                    ));
                }
                if let Err(m) = is_the_new_answer(&form, expected) {
                    wrong.push(format!("{door} {dialect_name} {sha}: {m}"));
                }
            } else if let Some(row) = refused.row(door, &dialect_name, &sha) {
                let identical = sha256_utf16le(&form) == *java_hash;
                match Refused::held(row, &[&form], text, java_kind, identical) {
                    Ok(()) => held.count(row),
                    Err(m) => wrong.push(format!("{door} {dialect_name} {sha}: {m}")),
                }
            } else if sha256_utf16le(&form) == *java_hash {
                matched += 1;
                c.1 += 1;
            } else {
                held.candidate(door, &dialect_name, &sha, &form, java_kind);
                let head: String = String::from_utf16_lossy(&form[..form.len().min(160)]);
                differ.push(format!(
                    "{dialect_name} {sha}: Java {java_kind}, Rust {rust_kind}: {head}"
                ));
                if let Some(dir) = &dump {
                    let path = format!("{dir}/{door}.{dialect_name}.{sha}.rust.txt");
                    std::fs::write(path, String::from_utf16_lossy(&form)).unwrap();
                }
            }
        }
    }
    println!(
        "[front-{door}] {asked} questions: {matched} answered as Java answers them, {listed} listed differences, {}, {} differ",
        held.said(),
        differ.len()
    );
    held.write_candidates(suite, door);
    for (k, (n, m)) in &counts {
        println!("[front-{door}]   {k}: {m} of {n}");
    }
    for d in differ.iter().take(SHOWN) {
        println!("[front-{door}]   {d}");
    }
    assert!(
        java.next().is_none(),
        "Java answered every question of the set, and only those"
    );
    assert!(
        wrong.is_empty(),
        "{door}: the deliberate differences, the asks held as refused and the raw-answer pin: {wrong:#?}"
    );
    assert_eq!(
        listed,
        deliberate.listed(door),
        "{door}: every listed question was asked"
    );
    held.assert_pins(&refused, door);
    assert!(
        differ.is_empty(),
        "{door}: {} questions neither identical, listed nor held as refused under the swap",
        differ.len()
    );
    assert_eq!(
        matched + listed + held.total(),
        asked,
        "{door}: identical + listed + held == total"
    );
    let floor = floor(suite, door);
    assert!(
        matched + listed + held.total() >= floor,
        "{door}: {matched} identical, {listed} listed and {} held, below its floor of {floor}",
        held.total()
    );
}

#[test]
#[ignore = "reads the front oracle and Java's answers named by LITE_FRONT_QUESTIONS and LITE_FRONT_ANSWERS"]
fn spec() {
    differential(false, "spec");
}

#[test]
#[ignore = "reads the front oracle and Java's answers named by LITE_FRONT_QUESTIONS and LITE_FRONT_ANSWERS"]
fn lambda() {
    differential(false, "lambda");
}

#[test]
#[ignore = "reads the front oracle and Java's answers named by LITE_FRONT_QUESTIONS and LITE_FRONT_ANSWERS"]
fn block() {
    differential(false, "block");
}

#[test]
#[ignore = "reads the front oracle and Java's answers named by LITE_FRONT_QUESTIONS and LITE_FRONT_ANSWERS"]
fn pmcd() {
    differential(false, "pmcd");
}

#[test]
#[ignore = "reads the suite inputs and Java's answers named by the LITE_FRONT_SUITE_ variables"]
fn suite_spec() {
    differential(true, "spec");
}

#[test]
#[ignore = "reads the suite inputs and Java's answers named by the LITE_FRONT_SUITE_ variables"]
fn suite_lambda() {
    differential(true, "lambda");
}

#[test]
#[ignore = "reads the suite inputs and Java's answers named by the LITE_FRONT_SUITE_ variables"]
fn suite_block() {
    differential(true, "block");
}

#[test]
#[ignore = "reads the suite inputs and Java's answers named by the LITE_FRONT_SUITE_ variables"]
fn suite_pmcd() {
    differential(true, "pmcd");
}

// ── THE SECTIONS DOOR AND THE TOKEN ENTRIES (stage G, step G5, round 2: the holes of the parser gate's items 1 and 2) ──

/// An answer in the canonical form's `E` line (`doors::canonical`'s: the class, the line and column, the message).
fn error_form(e: &JavaError) -> Vec<u16> {
    let mut out: Vec<u16> = format!("E\t{}\t", e.class).encode_utf16().collect();
    match e.position {
        Some((l, c)) => out.extend(format!("{l}\t{c}").encode_utf16()),
        None => out.push(u16::from(b'\t')),
    }
    out.push(u16::from(b'\t'));
    match &e.message {
        None => out.extend("null".encode_utf16()),
        Some(m) => out.extend_from_slice(m.units()),
    }
    out
}

/// `PmcdParser.parseSections(text)`'s answer in the form `FrontSections.form` writes of main's `List<DocSection>`
/// (core_rust/src/test/java/com/legend/frontoracle/FrontSections.java): `A`, then per section a line `S`, the parser
/// name, the imports, the span, and per element of the section a line `E`, its path (`null` without one), the element
/// -- rebuilt here from what the Rust door answers ([`probes::sections`]: the model door's flat records and each
/// section's element paths), as the shim's `PmcdParser.parseSections` cuts them. An error is the `E` line.
fn sections_form(text: &[u16]) -> Vec<u16> {
    on_parse_stack(|| match probes::sections(text, Dialect::LegendEngine) {
        Err(e) => error_form(&e),
        Ok((parsed, paths)) => {
            let elements = &parsed.model.elements;
            let Some(Element::PSectionIndex(index)) = elements.last() else {
                panic!("the section index is the answer's last element");
            };
            assert_eq!(
                index.sections.len(),
                paths.len(),
                "a path list per section of the index"
            );
            let mut next = elements[..elements.len() - 1].iter();
            let mut w = codec::Writer::new();
            w.raw("A\n");
            for (section, of) in index.sections.iter().zip(&paths) {
                w.raw("S\t");
                w.string(&section.parser_name);
                w.raw("\t[");
                for (i, import) in section.imports.iter().enumerate() {
                    if i > 0 {
                        w.raw(",");
                    }
                    w.string(import);
                }
                w.raw("]\t");
                match &section.source_information {
                    Some(span) => Codec::write(&**span, &mut w, true),
                    None => w.raw("null"),
                }
                w.raw("\n");
                for path in of {
                    let element = next.next().expect("an element for each path of a section");
                    w.raw("E\t");
                    match path {
                        Some(path) => w.string(path),
                        None => w.raw("null"),
                    }
                    w.raw("\t");
                    Codec::write(element, &mut w, false);
                    w.raw("\n");
                }
            }
            assert!(next.next().is_none(), "the sections' paths cover every element");
            w.finish().encode_utf16().collect()
        }
    })
}

/// Whether a case's own frozen file is left unasked: its variable unset under a bare `cargo test` (the runbooks'
/// lines name the older files alone), where the case prints that it asked nothing and passes. Under Bazel
/// (`TEST_TARGET` is set) the variable must be there: the lane always asks.
fn unasked(variable: &str, what: &str) -> bool {
    if std::env::var_os(variable).is_some() {
        return false;
    }
    assert!(
        std::env::var_os("TEST_TARGET").is_none(),
        "{variable} names the frozen answers: a Bazel lane always asks them"
    );
    println!("[front-{what}] NOT ASKED: {variable} is unset");
    true
}

/// THE SECTIONS DOOR (`PmcdParser.parseSections`, the entry main's suite calls 13,709 times beside the model door:
/// rust/oracles/front/MANIFEST.tsv, "THE SECTIONS DOOR"): every question of the set that carries the ask
/// `["pmcd","LEGEND_ENGINE"]` -- a superset of the captured calls' texts, which the capture mapped to that ask --
/// answered by [`probes::sections`] and held to main's Java's answer (`LITE_FRONT[_SUITE]_SECTIONS`: the question's
/// sha, the form's SHA-256, A or E, in the question file's order). The entry's refusals are the model door's at the
/// engine's dialect, so its listed differences are the list's `pmcd` `LEGEND_ENGINE` rows, each one held to its listed
/// new answer here too. identical + listed == total.
fn sections(suite: bool) {
    let name = if suite { "suite-sections" } else { "sections" };
    if suite_unasked(suite, "sections") || unasked(&var(suite, "SECTIONS"), name) {
        return;
    }
    let mut java = BufReader::new(File::open(env(&var(suite, "SECTIONS"))).unwrap()).lines();
    let dump = std::env::var("LITE_FRONT_MISMATCHES").ok();
    let deliberate = Deliberate::load_from(&var(suite, "DELIBERATE"));
    let (mut asked, mut matched, mut listed) = (0usize, 0usize, 0usize);
    let (mut answers, mut refusals) = (0usize, 0usize);
    let mut differ: Vec<String> = Vec::new();
    let mut wrong: Vec<String> = Vec::new();
    for line in BufReader::new(File::open(env(&var(suite, "QUESTIONS"))).unwrap()).lines() {
        let line = line.unwrap();
        let q = wire::parse(&line, 64).unwrap();
        let sha = q.get("sha").and_then(wire::Json::as_string).unwrap();
        let text = q.get("text").and_then(wire::Json::as_units).unwrap();
        let ask = q.get("asks").and_then(wire::Json::as_array).unwrap().iter().any(|a| {
            let pair = a.as_array().unwrap();
            pair[0].as_string().unwrap() == "pmcd" && pair[1].as_string().unwrap() == "LEGEND_ENGINE"
        });
        if !ask {
            continue;
        }
        let java_line = java
            .next()
            .unwrap_or_else(|| panic!("Java answered no sections {sha}"))
            .unwrap();
        let f: Vec<&str> = java_line.split('\t').collect();
        assert!(
            f.len() == 3 && f[0] == sha,
            "the frozen sections answers are out of step with the questions at {sha}: {java_line}"
        );
        let (java_hash, java_kind) = (f[1], f[2]);
        asked += 1;
        if java_kind == "A" {
            answers += 1;
        } else {
            refusals += 1;
        }
        let form = sections_form(text);
        let rust_kind = if form.first() == Some(&u16::from(b'A')) {
            "A"
        } else {
            "E"
        };
        if let Err(raw) = raw_answer("sections", "LEGEND_ENGINE", &sha, &form) {
            wrong.push(raw);
        }
        if let Some(expected) = deliberate.expected("pmcd", "LEGEND_ENGINE", &sha) {
            listed += 1;
            if sha256_utf16le(&form) == *java_hash {
                wrong.push(format!("sections {sha}: listed, yet identical to Java's frozen answer"));
            }
            if java_kind != "E" {
                wrong.push(format!(
                    "sections {sha}: listed, yet Java answers (a listed row is error-only)"
                ));
            }
            if let Err(m) = is_the_new_answer(&form, expected) {
                wrong.push(format!("sections {sha}: {m}"));
            }
        } else if sha256_utf16le(&form) == *java_hash {
            matched += 1;
        } else {
            let head: String = String::from_utf16_lossy(&form[..form.len().min(160)]);
            differ.push(format!("{sha}: Java {java_kind}, Rust {rust_kind}: {head}"));
            if let Some(dir) = &dump {
                let path = format!("{dir}/sections.LEGEND_ENGINE.{sha}.rust.txt");
                std::fs::write(path, String::from_utf16_lossy(&form)).unwrap();
            }
        }
    }
    println!(
        "[front-{name}] {asked} questions (Java: {answers} answered, {refusals} refused): {matched} answered as Java answers them, {listed} listed differences, {} differ",
        differ.len()
    );
    for d in differ.iter().take(SHOWN) {
        println!("[front-{name}]   {d}");
    }
    assert!(
        java.next().is_none(),
        "Java answered every sections question of the set, and only those"
    );
    assert!(
        wrong.is_empty(),
        "sections: the deliberate differences and the raw-answer pin: {wrong:#?}"
    );
    assert_eq!(
        listed,
        deliberate.listed_at("pmcd", "LEGEND_ENGINE"),
        "sections: every listed question was asked"
    );
    assert!(
        differ.is_empty(),
        "sections: {} questions neither identical nor listed",
        differ.len()
    );
    assert_eq!(matched + listed, asked, "sections: identical + listed == total");
    let floor = floor(suite, "sections");
    assert!(
        matched + listed >= floor,
        "sections: {matched} identical and {listed} listed, below its floor of {floor}"
    );
}

/// A token entry's answer in the text door's canonical form (`spec`'s for [`TokenEntry::Spec`], `block`'s for
/// [`TokenEntry::Block`]): the text lexed here and its whole stream handed over, as `SpecParser.parse(String)` hands
/// `Lexer.tokenize(text)` to `SpecParser.parse(TokenStream)`.
fn token_form(entry: TokenEntry, dialect: Dialect, text: &[u16]) -> Vec<u16> {
    on_parse_stack(|| {
        let tokens = tokenize(text).tokens().to_vec();
        match probes::token_entry(text, tokens, 0, JStr(Vec::new()), dialect, entry) {
            Err(e) => error_form(&e),
            Ok(vs) => {
                let json = if entry == TokenEntry::Spec {
                    codec::write(&vs[0], false)
                } else {
                    let mut w = codec::Writer::new();
                    w.raw("[");
                    for (i, v) in vs.iter().enumerate() {
                        if i > 0 {
                            w.raw(",");
                        }
                        Codec::write(v, &mut w, false);
                    }
                    w.raw("]");
                    w.finish()
                };
                format!("A\t{json}").encode_utf16().collect()
            }
        }
    })
}

/// SPECPARSER'S TOKEN ENTRIES OVER A WHOLE STREAM, HELD TO MAIN: main's `SpecParser.parse(String, level)` IS
/// `parse(Lexer.tokenize(text), level)` and its `parseCodeBlock(String, level)` IS
/// `parseCodeBlock(Lexer.tokenize(text), "", level)` (main's SpecParser.java at the pin 5947f98e7b), so main's frozen
/// answer to every `spec` and `block` question is its token entry's answer to that text's whole stream; the Rust token
/// entry ([`probes::token_entry`], what the overlay's `SpecParser` shadow calls) is asked each one over the Rust
/// lexer's tokens (the lexer differential holds those to Java's). Identical to main's frozen answer; or, where the
/// text door's answer is a listed difference, that listed new answer or main's own (the entry places an error as
/// main's cursor does, so it may keep main's place where the text door moved it): counted apart. A slice of a file's
/// tokens (the entries' use inside main's ElementParser) has no question here: `ParserShadowMembersTest` and the
/// token-entry differential (`//core_rust:parser_token_probe`) hold those.
fn token_entries(suite: bool, door: &str) {
    if suite_unasked(suite, &format!("token-{door}")) {
        return;
    }
    let entry = if door == "spec" {
        TokenEntry::Spec
    } else {
        TokenEntry::Block
    };
    let mut java = BufReader::new(File::open(env(&var(suite, "ANSWERS"))).unwrap()).lines();
    let deliberate = Deliberate::load_from(&var(suite, "DELIBERATE"));
    // the text door's class `refused-under-the-swap`: the token entry refuses each of its asks as the text door does
    let refused = Refused::load(suite, &deliberate);
    let mut held = Tally::default();
    let (mut asked, mut matched, mut listed_new, mut listed_mains) = (0usize, 0usize, 0usize, 0usize);
    let mut differ: Vec<String> = Vec::new();
    for line in BufReader::new(File::open(env(&var(suite, "QUESTIONS"))).unwrap()).lines() {
        let line = line.unwrap();
        let q = wire::parse(&line, 64).unwrap();
        let sha = q.get("sha").and_then(wire::Json::as_string).unwrap();
        let text = q.get("text").and_then(wire::Json::as_units).unwrap();
        for a in q.get("asks").and_then(wire::Json::as_array).unwrap() {
            let pair = a.as_array().unwrap();
            let (ask_door, dialect_name) = (pair[0].as_string().unwrap(), pair[1].as_string().unwrap());
            let java_line = java
                .next()
                .unwrap_or_else(|| panic!("Java answered no {ask_door} {dialect_name} {sha}"))
                .unwrap();
            let f: Vec<&str> = java_line.split('\t').collect();
            assert!(
                f.len() == 4 && f[0] == ask_door && f[1] == dialect_name,
                "the frozen answers are out of step with the questions at {ask_door} {dialect_name} {sha}: {java_line}"
            );
            if ask_door != door {
                continue;
            }
            let dialect = Dialect::from_java(&dialect_name).unwrap();
            asked += 1;
            let form = token_form(entry, dialect, text);
            let same_as_mains = sha256_utf16le(&form) == f[2];
            let held_row = refused
                .row(door, &dialect_name, &sha)
                .filter(|row| Refused::held(row, &[&form], text, f[3], same_as_mains).is_ok());
            match deliberate.expected(door, &dialect_name, &sha) {
                None if held_row.is_some() => held.count(held_row.unwrap()),
                None if same_as_mains => matched += 1,
                Some(_) if same_as_mains => listed_mains += 1,
                Some(expected) if is_the_new_answer(&form, expected).is_ok() => listed_new += 1,
                _ => {
                    let head: String = String::from_utf16_lossy(&form[..form.len().min(160)]);
                    differ.push(format!(
                        "{dialect_name} {sha}: Java {}: Rust's token entry: {head}",
                        f[3]
                    ));
                }
            }
        }
    }
    println!(
        "[front-token-{door}] {asked} questions: {matched} answered as Java answers them, {listed_new} the text door's listed new answer, {listed_mains} main's own answer where the text door's is listed, {}, {} differ",
        held.said(),
        differ.len()
    );
    for d in differ.iter().take(SHOWN) {
        println!("[front-token-{door}]   {d}");
    }
    assert!(
        java.next().is_none(),
        "Java answered every question of the set, and only those"
    );
    assert!(
        differ.is_empty(),
        "token {door}: {} questions neither identical, listed nor held as refused under the swap",
        differ.len()
    );
    assert_eq!(
        listed_new + listed_mains,
        deliberate.listed(door),
        "token {door}: every listed question was asked"
    );
    held.assert_pins(&refused, door);
    assert_eq!(
        matched + listed_new + listed_mains + held.total(),
        asked,
        "token {door}: identical + listed + held == total"
    );
    let floor = floor(suite, door);
    assert!(
        asked >= floor,
        "token {door}: {asked} questions asked, below the text door's floor of {floor}"
    );
}

#[test]
#[ignore = "reads the front oracle and Java's sections answers named by LITE_FRONT_QUESTIONS and LITE_FRONT_SECTIONS"]
fn sections_door() {
    sections(false);
}

#[test]
#[ignore = "reads the suite inputs and Java's sections answers named by the LITE_FRONT_SUITE_ variables"]
fn suite_sections_door() {
    sections(true);
}

#[test]
#[ignore = "reads the front oracle and Java's answers named by LITE_FRONT_QUESTIONS and LITE_FRONT_ANSWERS"]
fn token_spec() {
    token_entries(false, "spec");
}

#[test]
#[ignore = "reads the front oracle and Java's answers named by LITE_FRONT_QUESTIONS and LITE_FRONT_ANSWERS"]
fn token_block() {
    token_entries(false, "block");
}

#[test]
#[ignore = "reads the suite inputs and Java's answers named by the LITE_FRONT_SUITE_ variables"]
fn suite_token_spec() {
    token_entries(true, "spec");
}

#[test]
#[ignore = "reads the suite inputs and Java's answers named by the LITE_FRONT_SUITE_ variables"]
fn suite_token_block() {
    token_entries(true, "block");
}

/// AN UNSET SUITE VARIABLE IS RED UNDER BAZEL (the parser gate's item 1, round 2): this test binary run again as a
/// Bazel lane runs it (`TEST_TARGET` set) with the suite's variables taken away must FAIL, in every suite case -- a
/// lane can never pass having asked nothing; and without `TEST_TARGET` (a bare `cargo test` with the runbooks' older
/// lines) the same cases say NOT ASKED and pass.
#[test]
#[ignore = "runs this binary's suite cases again without their variables"]
fn an_unset_suite_variable_is_red_under_bazel() {
    let exe = std::env::current_exe().unwrap();
    for case in [
        "suite_spec",
        "suite_lambda",
        "suite_block",
        "suite_pmcd",
        "suite_sections_door",
        "suite_token_spec",
        "suite_token_block",
    ] {
        for bazel in [true, false] {
            let mut run = std::process::Command::new(&exe);
            run.args(["--ignored", "--exact", case, "--nocapture"]);
            for (name, _) in std::env::vars_os() {
                if name.to_string_lossy().starts_with("LITE_FRONT_SUITE_") {
                    run.env_remove(name);
                }
            }
            if bazel {
                run.env("TEST_TARGET", "//rust/lite-front:front_parser_differential_test");
            } else {
                run.env_remove("TEST_TARGET");
            }
            let out = run.output().unwrap();
            let said = format!(
                "{}{}",
                String::from_utf8_lossy(&out.stdout),
                String::from_utf8_lossy(&out.stderr)
            );
            assert!(said.contains("running 1 test"), "{case}: the case ran: {said}");
            if bazel {
                assert!(
                    !out.status.success(),
                    "{case} passed under Bazel with no suite variable: {said}"
                );
                assert!(said.contains("a Bazel lane always asks them"), "{case}: {said}");
            } else {
                assert!(
                    out.status.success(),
                    "{case} failed under bare cargo with no suite variable: {said}"
                );
                assert!(said.contains("NOT ASKED"), "{case}: {said}");
            }
        }
    }
}
