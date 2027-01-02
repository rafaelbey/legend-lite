// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! lite-front's engine-JSON doors held to Java's (docs/rust-port/PHASE2.md §4 step 5): every question of the front
//! oracle (`LITE_FRONT_QUESTIONS`) at the two doors whose answer is legend-engine's JSON -- `document`, a model text
//! at the engine's dialect (`PmcdParser.parseDocument`), and `lambdaJson`, a lambda (`SpecParser.lambdaJson`) --
//! answered by Rust (`lite_front::doors::engine_forms`) in both forms, with its source information and without it,
//! each form's SHA-256 compared with the one Java gave the same question (`LITE_FRONT_ENGINE`,
//! rust/oracles/front/engine.tsv: `//core:front_engine_answers`' output frozen before the Java parser was deleted,
//! step 6a -- one line per engine ask, in the questions file's order; rust/oracles/front/MANIFEST.tsv).
//!
//! A question of the suite's set that holds a construct the Rust parser refuses while the swap stands is HELD, by
//! class and count (`support/refused.rs`, the class `refused-under-the-swap`; rulings 71 and 72): identical + listed +
//! held == total.
//!
//! A question is identical when both its forms are. One test per door asserts at least its floor
//! (`tests/<door>-floor.txt` among `LITE_FRONT_FLOORS`) of its questions identical; a floor only rises. Each prints its
//! counts by kind and form and its first mismatches; with `LITE_FRONT_MISMATCHES` naming a directory, each mismatch's
//! Rust forms are written there as `<door>.<sha>.rust.spans.txt` and `<door>.<sha>.rust.bare.txt`. Java's engine JSON
//! for it is in the archive MANIFEST.tsv names; while the Java parser exists,
//! `bazel run //core:front_show -- QUESTIONS DIR pmcd:LEGEND_ENGINE:<sha>...` (`lambda:LEGEND_ENGINE:<sha>` for a
//! lambda) writes Java's beside them as `<door>.<sha>.java.spans.txt` and `.java.bare.txt`, and
//! `bazel run //core:front_show -- --engine QUESTIONS OUT` Java's hashes for another question set.
//!
//! A form is hashed as its UTF-16 units, little-endian, each as it is (`sha256_utf16le`), as Java's
//! `FrontEngineAnswers.hash` hashes them: a lone surrogate the emitter writes raw hashes as itself.

#[path = "support/deliberate.rs"]
mod deliberate;
#[path = "support/refused.rs"]
mod refused;

use deliberate::{Deliberate, is_the_new_answer, raw_answer};
use lite_front::doors::engine_forms;
use lite_front::sha256::sha256_utf16le;
use lite_front::wire;
use refused::{Refused, Tally};
use std::collections::BTreeMap;
use std::fs::File;
use std::io::{BufRead, BufReader};

const SHOWN: usize = 25;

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

/// The engine door an oracle ask is, if any: the model door at the engine's dialect is `document`, the lambda door at
/// the engine's dialect `lambdaJson` (the lambda door takes a level since main's J21, merged at `8d6bc27c5`: its
/// level-less door, legend-engine's, is the engine-JSON door's).
fn engine_door(pair: &[wire::Json]) -> Option<&'static str> {
    let (oracle_door, dialect) = (pair[0].as_string().unwrap(), pair[1].as_string().unwrap());
    match oracle_door.as_str() {
        "pmcd" if dialect == "LEGEND_ENGINE" => Some("document"),
        "lambda" if dialect == "LEGEND_ENGINE" => Some("lambdaJson"),
        _ => None,
    }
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
    // [door, the spans form's sha, the bare form's sha, A or E] per engine ask, in the questions file's order: walked
    // in lockstep with it
    let mut java = BufReader::new(File::open(env(&var(suite, "ENGINE"))).unwrap()).lines();
    let dump = std::env::var("LITE_FRONT_MISMATCHES").ok();
    let mut counts: BTreeMap<String, (usize, usize, usize, usize)> = BTreeMap::new();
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
            let Some(ask_door) = engine_door(a.as_array().unwrap()) else {
                continue;
            };
            let java_line = java
                .next()
                .unwrap_or_else(|| panic!("Java answered no {ask_door} {sha}"))
                .unwrap();
            let f: Vec<&str> = java_line.split('\t').collect();
            assert!(
                f.len() == 4 && f[0] == ask_door,
                "the frozen engine answers are out of step with the questions at {ask_door} {sha}: {java_line}"
            );
            if ask_door != door {
                continue;
            }
            let (java_spans, java_bare, java_kind) = (f[1], f[2], f[3]);
            asked += 1;
            let (spans, bare) = engine_forms(door, text);
            let rust_kind = if spans.first() == Some(&u16::from(b'A')) {
                "A"
            } else {
                "E"
            };
            let spans_same = sha256_utf16le(&spans) == *java_spans;
            let bare_same = sha256_utf16le(&bare) == *java_bare;
            let c = counts.entry(format!("Java {java_kind}")).or_default();
            c.0 += 1;
            c.1 += usize::from(spans_same);
            c.2 += usize::from(bare_same);
            if let Err(raw) = raw_answer(door, "-", &sha, &spans) {
                wrong.push(raw);
            }
            if let Some(expected) = deliberate.expected(door, "-", &sha) {
                listed += 1;
                if spans_same || bare_same {
                    wrong.push(format!(
                        "{door} {sha}: listed, yet a form is identical to Java's frozen answer"
                    ));
                }
                if suite && java_kind != "E" {
                    wrong.push(format!(
                        "{door} {sha}: listed, yet Java answers (a listed row of the suite is error-only)"
                    ));
                }
                for form in [&spans, &bare] {
                    if let Err(m) = is_the_new_answer(form, expected) {
                        wrong.push(format!("{door} {sha}: {m}"));
                    }
                }
            } else if let Some(row) = refused.row(door, "-", &sha) {
                match Refused::held(row, &[&spans, &bare], text, java_kind, spans_same || bare_same) {
                    Ok(()) => held.count(row),
                    Err(m) => wrong.push(format!("{door} {sha}: {m}")),
                }
            } else if spans_same && bare_same {
                matched += 1;
                c.3 += 1;
            } else {
                held.candidate(door, "-", &sha, &spans, java_kind);
                let head: String = String::from_utf16_lossy(&spans[..spans.len().min(160)]);
                let which = match (spans_same, bare_same) {
                    (false, false) => "both forms",
                    (false, true) => "the spans form",
                    _ => "the bare form",
                };
                differ.push(format!(
                    "{sha}: Java {java_kind}, Rust {rust_kind}, {which} differ: {head}"
                ));
                if let Some(dir) = &dump {
                    std::fs::write(
                        format!("{dir}/{door}.{sha}.rust.spans.txt"),
                        String::from_utf16_lossy(&spans),
                    )
                    .unwrap();
                    std::fs::write(
                        format!("{dir}/{door}.{sha}.rust.bare.txt"),
                        String::from_utf16_lossy(&bare),
                    )
                    .unwrap();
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
    for (k, (n, s, b, m)) in &counts {
        println!("[front-{door}]   {k}: {m} of {n} identical (the spans form {s}, the bare form {b})");
    }
    for d in differ.iter().take(SHOWN) {
        println!("[front-{door}]   {d}");
    }
    assert!(
        java.next().is_none(),
        "Java answered every engine question of the set, and only those"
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
#[ignore = "reads the front oracle and Java's engine answers named by LITE_FRONT_QUESTIONS and LITE_FRONT_ENGINE"]
fn document() {
    differential(false, "document");
}

#[test]
#[ignore = "reads the front oracle and Java's engine answers named by LITE_FRONT_QUESTIONS and LITE_FRONT_ENGINE"]
fn lambda_json() {
    differential(false, "lambdaJson");
}

#[test]
#[ignore = "reads the suite inputs and Java's answers named by the LITE_FRONT_SUITE_ variables"]
fn suite_document() {
    differential(true, "document");
}

#[test]
#[ignore = "reads the suite inputs and Java's answers named by the LITE_FRONT_SUITE_ variables"]
fn suite_lambda_json() {
    differential(true, "lambdaJson");
}

/// AN UNSET SUITE VARIABLE IS RED UNDER BAZEL (the parser gate's item 1, round 2): this test binary run again as a
/// Bazel lane runs it (`TEST_TARGET` set) with the suite's variables taken away must FAIL, in every suite case -- a
/// lane can never pass having asked nothing; and without `TEST_TARGET` (a bare `cargo test` with the runbooks' older
/// lines) the same cases say NOT ASKED and pass.
#[test]
#[ignore = "runs this binary's suite cases again without their variables"]
fn an_unset_suite_variable_is_red_under_bazel() {
    let exe = std::env::current_exe().unwrap();
    for case in ["suite_document", "suite_lambda_json"] {
        for bazel in [true, false] {
            let mut run = std::process::Command::new(&exe);
            run.args(["--ignored", "--exact", case, "--nocapture"]);
            for (name, _) in std::env::vars_os() {
                if name.to_string_lossy().starts_with("LITE_FRONT_SUITE_") {
                    run.env_remove(name);
                }
            }
            if bazel {
                run.env("TEST_TARGET", "//rust/lite-front:front_engine_differential_test");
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
