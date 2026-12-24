// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE WRITER'S CAP AT MAIN'S OWN LIMITS (stage S, S3, the coordinator's call 5; docs/rust-port/SQL_FUZZ.md "The
//! writer's cap"). Main's Java writes a statement into one `StringBuilder`; the longest text it answers was MEASURED
//! on main's jars, one char at a time (rust/oracles/mir/SizeMain.java): 2,147,483,645 chars of Latin-1 alone,
//! 1,073,741,822 chars once a char is above U+00FF; one char more ends in `java.lang.OutOfMemoryError`. Held here at
//! the real sizes, through the seam (`lite_dialect::dispatch`), on the same input SizeMain gives main (a select of
//! one string literal whose statement is EXACTLY that many chars):
//!
//! - at the limit Rust ANSWERS, and its text is main's BYTE FOR BYTE (the FNV-1a 64 of the text's UTF-8 that SizeMain
//!   printed of main's answer; its length in UTF-16 units);
//! - one char past it Rust refuses with the class the seam hands back as main's (`OUT_OF_MEMORY`: SEAM.md section 5);
//! - and (the answer-size hand-off row, ruling 66) a text of more UTF-8 bytes than the Java hand-off takes -- which
//!   the C boundary refuses, rust/lite-ffi -- is still ANSWERED natively, as main's Java answers it.
//!
//! Each case holds some gigabytes (the input, the tree and the answer: 34.6 GB resident at the peak of the four,
//! 88 s, measured 2026-12-24), so all are
//! `#[ignore]`: `cargo test --release -p lite-dialect --test dialect_text_cap -- --ignored --test-threads 1`, or
//! `//rust/lite-dialect:dialect_text_cap_test` (manual).

const T_TEXT: &str = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"VARCHAR"},"nullable":true}"#;
const TABLE: &str = r#"{"_type":"table","name":"T","alias":"t0","outputs":[],"call":false,"storedTypes":{},"quoting":{"schema":false,"table":false}}"#;
const SPEC: &str = r#"{"dialect":"DuckDb","server":null}"#;
/// `SELECT '` + `' AS x0\nFROM T AS t0`: the chars of the statement that are not the literal's (SizeMain's
/// "overhead 28", measured on main)
const AROUND: usize = 28;

/// One call of the seam: the statement's text, or the refusal's class and message.
fn statement(unit: char, chars: usize) -> Result<String, (String, String)> {
    let mut args = String::with_capacity(chars * unit.len_utf8() + 512);
    args.push_str(r#"{"query":{"_type":"select","projections":[{"expr":{"_type":"stringLit","type":"#);
    args.push_str(T_TEXT);
    args.push_str(r#","value":""#);
    for _ in 0..chars {
        args.push(unit);
    }
    args.push_str(r#""},"alias":"x0","out":null}],"distinct":false,"from":"#);
    args.push_str(TABLE);
    args.push_str(r#","where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[]}}"#);
    let out = std::thread::Builder::new()
        .stack_size(256 << 20)
        .spawn(move || lite_dialect::dispatch(SPEC, "query.renderStatement", &args))
        .unwrap()
        .join()
        .expect("the seam panicked");
    match out {
        Ok(answer) => {
            // {"sql":"<text>", ...}: the text holds no char JSON escapes but the one line break
            let from = answer.find(r#""sql":""#).expect("the answer has no sql member") + 7;
            let to = from + answer[from..].find('"').expect("the sql member does not end");
            Ok(answer[from..to].replace("\\n", "\n"))
        }
        Err(r) => Err((r.class.to_owned(), r.message)),
    }
}

fn fnv(text: &str) -> u64 {
    let mut h: u64 = 0xcbf29ce484222325;
    for b in text.bytes() {
        h = (h ^ u64::from(b)).wrapping_mul(0x100000001b3);
    }
    h
}

fn units(text: &str) -> usize {
    text.chars().map(char::len_utf16).sum()
}

/// At `limit` chars Rust answers main's text (`main_fnv`: SizeMain's); at one more it refuses as main ends.
fn held(unit: char, limit: usize, main_fnv: u64, tier: &str) {
    let sql = statement(unit, limit - AROUND)
        .unwrap_or_else(|(c, m)| panic!("main ANSWERS a text of {limit} chars; Rust refused it: {c}: {m}"));
    assert_eq!(units(&sql), limit, "the statement's length in chars");
    assert!(sql.starts_with("SELECT '") && sql.ends_with("' AS x0\nFROM T AS t0"));
    assert_eq!(
        format!("{:016x}", fnv(&sql)),
        format!("{main_fnv:016x}"),
        "Rust's text of {limit} chars is not main's byte for byte"
    );
    drop(sql);
    let (class, message) =
        statement(unit, limit + 1 - AROUND).expect_err("main ends at one char more; Rust answered");
    assert_eq!(class, "java.lang.OutOfMemoryError");
    assert!(
        message.contains(&format!("the {limit} chars a Java StringBuilder holds")) && message.contains(tier),
        "{message}"
    );
}

#[test]
#[ignore]
fn a_latin1_text_at_mains_limit_is_mains_and_one_char_more_is_refused() {
    held('a', lite_dialect::writer::JAVA_TEXT_MAX_LATIN1, MAIN_LATIN_FNV, "Latin-1 alone");
}

#[test]
#[ignore]
fn a_latin1_text_of_two_byte_chars_is_counted_in_chars() {
    // U+00FF: two bytes of UTF-8 here, one byte of the JDK's Latin-1 (4 GiB of UTF-8 at the limit)
    held('\u{ff}', lite_dialect::writer::JAVA_TEXT_MAX_LATIN1, MAIN_LATIN1_FF_FNV, "Latin-1 alone");
}

#[test]
#[ignore]
fn a_wide_text_at_mains_limit_is_mains_and_one_char_more_is_refused() {
    held('\u{4e2d}', lite_dialect::writer::JAVA_TEXT_MAX_UTF16, MAIN_WIDE_FNV, "above U+00FF");
}

/// THE ANSWER-SIZE HAND-OFF ROW (rust/oracles/mir/listed-differences.tsv, ruling 66): 357,913,941 chars of U+4E2D are
/// 1,073,741,823 bytes of UTF-8 in the literal alone, more than the Java hand-off takes of a wide answer
/// (rust/lite-ffi WIDE_ANSWER_MAX), and far inside main's limit (1,073,741,822 chars). Natively Rust answers it.
#[test]
#[ignore]
fn an_answer_too_large_for_the_java_hand_off_is_still_answered_natively() {
    let chars = 357_913_941;
    let sql = statement('\u{4e2d}', chars).unwrap_or_else(|(c, m)| panic!("refused: {c}: {m}"));
    assert_eq!(units(&sql), chars + AROUND);
    assert!(sql.len() > 1_073_741_823, "{} bytes of UTF-8", sql.len());
    assert_eq!(format!("{:016x}", fnv(&sql)), format!("{MAIN_HAND_OFF_FNV:016x}"), "main's text byte for byte");
}

// MAIN'S ANSWERS (SizeMain on main's jars, JDK 25.0.4, -Xmx24g; port-scratch/stageS/s3/limits/runs/size2.txt)
const MAIN_LATIN_FNV: u64 = 0x88e9_7482_bdd6_aeaa;
const MAIN_LATIN1_FF_FNV: u64 = 0x0e2b_9720_c00b_29bb;
const MAIN_WIDE_FNV: u64 = 0xcc0d_92c3_a186_35d7;
const MAIN_HAND_OFF_FNV: u64 = 0x8279_5b82_5682_fd0e;
