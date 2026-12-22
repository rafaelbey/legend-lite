// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! lite-front's lexer held to Java's (docs/rust-port/PHASE2.md §4 step 2): every text of the front oracle's question
//! set (`LITE_FRONT_QUESTIONS`, rust/oracles/front/questions.jsonl) lexed by Rust, its token stream written in the
//! canonical form (`lite_front::canonical_tokens`) and that form's SHA-256 compared with the one Java's lexer gave the
//! same text (`LITE_FRONT_TOKENS`, rust/oracles/front/tokens.tsv: `//core:front_tokens`' output frozen before the Java
//! lexer was deleted, step 6a -- one line per text, in the questions file's order; rust/oracles/front/MANIFEST.tsv).
//! Every text's id is recomputed from its units too, which holds the UTF-16 reading of the oracle to Java's.

#[allow(dead_code)]
#[path = "support/deliberate.rs"]
mod deliberate;

use deliberate::Deliberate;
use lite_front::lexer::tokenize;
use lite_front::sha256::sha256_utf16le;
use lite_front::{canonical_tokens, wire};
use std::fs::File;
use std::io::{BufRead, BufReader};

const SHOWN: usize = 20;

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

#[test]
#[ignore = "reads the front oracle named by LITE_FRONT_QUESTIONS and Java's hashes named by LITE_FRONT_TOKENS"]
fn every_text_lexes_as_the_java_lexer_lexes_it() {
    lexes(false);
}

#[test]
#[ignore = "reads the suite inputs and Java's hashes named by the LITE_FRONT_SUITE_ variables"]
fn every_suite_text_lexes_as_the_java_lexer_lexes_it() {
    lexes(true);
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

fn lexes(suite: bool) {
    if suite_unasked(suite, "lexer") {
        return;
    }
    // [the form's sha, the token count] per text, in the questions file's order
    let mut java = BufReader::new(File::open(env(&var(suite, "TOKENS"))).unwrap()).lines();
    let (mut texts, mut matched, mut tokens) = (0usize, 0usize, 0usize);
    let mut differ: Vec<String> = Vec::new();
    for line in BufReader::new(File::open(env(&var(suite, "QUESTIONS"))).unwrap()).lines() {
        let line = line.unwrap();
        let q = wire::parse(&line, 64).unwrap();
        let sha = q.get("sha").and_then(wire::Json::as_string).expect("a question's sha");
        let text = q.get("text").and_then(wire::Json::as_units).expect("a question's text");
        assert_eq!(
            sha256_utf16le(text),
            sha,
            "a text's id is the SHA-256 of its UTF-16 units"
        );
        let java_line = java
            .next()
            .unwrap_or_else(|| panic!("Java lexed no text {sha}: the frozen file ends"))
            .unwrap();
        let mut f = java_line.split('\t');
        let (java_form, java_count) = (f.next().unwrap().to_owned(), f.next().unwrap().to_owned());
        assert!(
            f.next().is_none(),
            "a frozen token line is [form's sha, count]: {java_line}"
        );
        texts += 1;
        let ts = tokenize(text);
        tokens += ts.count();
        let form = sha256_utf16le(&canonical_tokens(&ts));
        if form == java_form {
            matched += 1;
        } else {
            differ.push(format!("{sha}: Rust {} tokens, Java {java_count}", ts.count()));
        }
    }
    println!(
        "[front-lexer] {texts} texts, {tokens} tokens: {matched} lex as Java lexes them, {} differ",
        differ.len()
    );
    for d in differ.iter().take(SHOWN) {
        println!("[front-lexer]   {d}");
    }
    assert!(
        java.next().is_none(),
        "Java lexed every text of the question set, and only those"
    );
    assert!(differ.is_empty(), "{} texts lex differently from Java", differ.len());
    // the ruling's deliberate differences are answers, never tokens: the list names none here
    let listed = Deliberate::load_from(&var(suite, "DELIBERATE")).listed("tokens");
    assert_eq!(matched + listed, texts, "identical + listed == total");
    assert_eq!(listed, 0, "the lexer's answers are Java's, every one");
}

/// AN UNSET SUITE VARIABLE IS RED UNDER BAZEL (the parser gate's item 1, round 2): this test binary run again as a
/// Bazel lane runs it (`TEST_TARGET` set) with the suite's variables taken away must FAIL, in every suite case -- a
/// lane can never pass having asked nothing; and without `TEST_TARGET` (a bare `cargo test` with the runbooks' older
/// lines) the same cases say NOT ASKED and pass.
#[test]
#[ignore = "runs this binary's suite cases again without their variables"]
fn an_unset_suite_variable_is_red_under_bazel() {
    let exe = std::env::current_exe().unwrap();
    for case in ["every_suite_text_lexes_as_the_java_lexer_lexes_it"] {
        for bazel in [true, false] {
            let mut run = std::process::Command::new(&exe);
            run.args(["--ignored", "--exact", case, "--nocapture"]);
            for (name, _) in std::env::vars_os() {
                if name.to_string_lossy().starts_with("LITE_FRONT_SUITE_") {
                    run.env_remove(name);
                }
            }
            if bazel {
                run.env("TEST_TARGET", "//rust/lite-front:front_lexer_differential_test");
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
