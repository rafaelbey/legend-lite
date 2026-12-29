// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE SQL LAYER'S SEEDED MUTATION TEST AT THE C BOUNDARY (stage S, S2: the SQL generation gate's item 4, "0 panics";
//! docs/rust-port/SQL_FUZZ.md): the calls of `rust/lite-dialect/tests/dialect_fuzz.rs` (the same engine, seed and
//! cases: `rust/lite-dialect/tests/support/fuzz.rs`) made through lite-ffi's export `lite_dialect`, as the JVM's shim
//! makes them (rust/lite-dialect/SEAM.md section 1): each argument a NUL-terminated C string, the answer read, freed
//! with `lite_free`, and `lite_unfreed` back where it was after each call. The call runs on the calling thread's
//! worker, the stack the library gives it.
//!
//! About one call in six is made again as NO CALL the shim makes: a null pointer for the spec, the op or the args;
//! bytes that are not UTF-8 in each; the args' bytes flipped or cut. The boundary must refuse a null pointer and
//! bytes that are not UTF-8 as `INVALID_ARGUMENT`; any other is the seam's to answer or refuse.
//!
//! AN `ERR INTERNAL` ANSWER IS A PANIC THE EXPORT CAUGHT, and the test FAILS on it (the gate's bar counts it as a
//! panic; since 2026-12-23 it is nothing else: every Java class the dialects' code throws has a kind of its own, and
//! a refusal whose message holds a NUL crosses with its kind, its message escaped under the phase `NUL_ESCAPED` --
//! SEAM.md section 5). It fails as well on a `NUL_ESCAPED` text that is not that escape's or holds no NUL, on an
//! answer that is not UTF-8 or of no documented form, on an answer left unfreed, and, as the engine does for every
//! case, on an abort or a hang.

#[allow(dead_code)]
#[path = "../../lite-dialect/tests/support/fuzz.rs"]
mod fuzz;

// the crate's own sources, as `//rust/lite-ffi:lite_ffi_test` builds them: Bazel's `lite_ffi` is the shared library
// alone, which no Rust test can link
#[allow(dead_code, unused_imports)]
#[path = "../src/lib.rs"]
mod lite_ffi;

use fuzz::{Ask, Case, Out, Rec, Rng, SEED, fnv};
use lite_json::parse_with_depth;
use lite_sql::{MAX_DEPTH, MAX_JSON_DEPTH, read_ddl, read_dml, read_query, read_source};
use std::ffi::{CStr, c_char};

/// A C string argument: `None` is a null pointer.
type Arg = Option<Vec<u8>>;

/// The bytes as a NUL-terminated C string (an inner NUL ends it there, as C reads it).
fn c(a: &Arg) -> Option<Vec<u8>> {
    a.as_ref().map(|bytes| {
        let mut owned = bytes.clone();
        owned.push(0);
        owned
    })
}

fn ptr(a: &Option<Vec<u8>>) -> *const c_char {
    a.as_ref().map_or(std::ptr::null(), |bytes| bytes.as_ptr().cast())
}

/// The export's answer, read and freed: its text, or why it is no answer.
fn call(spec: &Arg, op: &Arg, args: &Arg) -> Result<String, String> {
    let before = lite_ffi::lite_unfreed();
    let (spec, op, args) = (c(spec), c(op), c(args));
    // SAFETY: each argument is null or a NUL-terminated string alive for the call
    let answer = unsafe { lite_ffi::lite_dialect(ptr(&spec), ptr(&op), ptr(&args)) };
    if answer.is_null() {
        return Err("the export answered a null pointer".to_owned());
    }
    if lite_ffi::lite_unfreed() != before + 1 {
        return Err("the answer is not counted as unfreed".to_owned());
    }
    // SAFETY: an export's answer is a NUL-terminated string until lite_free takes it
    let text = unsafe { CStr::from_ptr(answer) }.to_str().map(str::to_owned);
    // SAFETY: the answer came from an export and is freed once
    unsafe { lite_ffi::lite_free(answer) };
    if lite_ffi::lite_unfreed() != before {
        return Err(format!(
            "an answer left unfreed: lite_unfreed went from {before} to {}",
            lite_ffi::lite_unfreed()
        ));
    }
    text.map_err(|e| format!("the answer is not UTF-8: {e}"))
}

/// The seam's kinds and the class each folds (SEAM.md section 5).
const KINDS: &[(&str, &str)] = &[
    ("DIALECT_CAPABILITY", "com.legend.sql.DialectCapability"),
    ("ILLEGAL_STATE", "java.lang.IllegalStateException"),
    ("ILLEGAL_ARGUMENT", "java.lang.IllegalArgumentException"),
    ("UNSUPPORTED_OPERATION", "java.lang.UnsupportedOperationException"),
    ("NOT_IMPLEMENTED", "com.legend.error.NotImplementedException"),
    ("NULL_POINTER", "java.lang.NullPointerException"),
    ("CLASS_CAST", "java.lang.ClassCastException"),
    ("INDEX_OUT_OF_BOUNDS", "java.lang.IndexOutOfBoundsException"),
    ("NUMBER_FORMAT", "java.lang.NumberFormatException"),
    ("STACK_OVERFLOW", "java.lang.StackOverflowError"),
    (
        "STRING_INDEX_OUT_OF_BOUNDS",
        "java.lang.StringIndexOutOfBoundsException",
    ),
    ("ARITHMETIC", "java.lang.ArithmeticException"),
    ("NO_SUCH_ELEMENT", "java.util.NoSuchElementException"),
    ("OUT_OF_MEMORY", "java.lang.OutOfMemoryError"),
];

/// `lite_json`'s refusal of a text nested past the depth it is read with.
const TOO_DEEP: &str = fuzz::TOO_DEEP;
/// lite-ffi's refusal of an answer of more bytes than its caller takes (`into_c`).
const TOO_LARGE: &str = ": the call's answer is more than the ";
/// What an answer is. `invalid` says the call held a null pointer or bytes that are not UTF-8, which the boundary
/// must refuse as `INVALID_ARGUMENT` (and may refuse no other call so).
fn judge(answer: Result<String, String>, invalid: bool) -> Out {
    let text = match answer {
        Ok(text) => text,
        Err(why) => return Out::Fail(why),
    };
    let hash = fnv(text.bytes());
    if let Some(json) = text.strip_prefix("OK\n") {
        if invalid {
            return Out::Fail(format!("a call that is no call was answered: {}", head(json)));
        }
        if json.is_empty() {
            return Out::Fail("an empty answer".to_owned());
        }
        return Out::Answer(hash, json.len());
    }
    let Some(rest) = text.strip_prefix("ERR\n") else {
        return Out::Fail(format!("an answer of no documented form: {}", head(&text)));
    };
    let Some((kind, rest)) = rest.split_once('\n') else {
        return Out::Fail(format!("a refusal of no documented form: {}", head(&text)));
    };
    // a dialect's refusal whose message held a NUL: the phase says its text is escaped (`dialect_refusal`)
    let escaped = rest.strip_prefix("NUL_ESCAPED\n-\n");
    let Some(message) = rest.strip_prefix("-\n-\n").or(escaped) else {
        return Out::Fail(format!("a refusal with a phase or a position: {}", head(&text)));
    };
    if escaped.is_some() {
        // the kind and the message arrive whole: the escape undone holds the NUL that made it
        return match (lite_ffi::nul_unescaped(message), KINDS.iter().find(|(k, _)| *k == kind)) {
            (Some(whole), Some((_, class))) if whole.contains('\0') && !invalid => {
                Out::Refusal(format!("{class}[NUL-in-message]"), hash)
            }
            _ => Out::Fail(format!(
                "a NUL_ESCAPED refusal that is not one (kind {kind}): {}",
                head(message)
            )),
        };
    }
    if kind == "INVALID_ARGUMENT" && !invalid && message.contains(TOO_LARGE) {
        // the net under every export (`into_c`): an answer of more bytes than the JVM's hand-off takes
        return Out::Refusal("INVALID_ARGUMENT[an-answer-the-host-does-not-take]".to_owned(), hash);
    }
    if kind == "INVALID_ARGUMENT" {
        return if invalid {
            Out::Boundary(hash)
        } else {
            Out::Fail(format!(
                "a call of three UTF-8 strings refused as no call: {}",
                head(message)
            ))
        };
    }
    if invalid {
        return Out::Fail(format!(
            "a call that is no call was refused as {kind}: {}",
            head(message)
        ));
    }
    if kind == "INTERNAL" {
        // the bar's panic: a panic the export caught, a class of no kind, or a NUL the escape did not carry
        return Out::Fail(format!("PANIC an INTERNAL answer: {}", head(message)));
    }
    match KINDS.iter().find(|(k, _)| *k == kind) {
        Some((_, class)) if *class == "java.lang.StackOverflowError" && message.starts_with(TOO_DEEP) => {
            Out::Depth(hash)
        }
        Some((_, class)) => Out::Refusal((*class).to_owned(), hash),
        None => Out::Fail(format!(
            "a refusal of no kind the seam names, {kind}: {}",
            head(message)
        )),
    }
}

fn head(text: &str) -> String {
    text.chars().take(200).collect()
}

/// Whether MirJson's reader reads the ask's input (`None`: the op takes no MIR), as the native test judges it.
fn reads(ask: &Ask) -> Option<bool> {
    let key = fuzz::input_key(&ask.op);
    if key.is_empty() {
        return None;
    }
    // C reads a string to its first NUL
    let args = ask.args.split('\0').next().unwrap_or("");
    let read = |args: &lite_json::Node| -> Option<()> {
        let input = args.as_obj().ok()?.obj(key).ok()?;
        match key {
            "query" => read_query(input).ok().map(|_| ()),
            "ddl" => read_ddl(input).ok().map(|_| ()),
            "dml" | "load" => read_dml(input).ok().map(|_| ()),
            _ => read_source(input.obj("source").ok()?).ok().map(|_| ()),
        }
    };
    // as the seam reads it: on this thread to the depth it holds, deeper on a thread of the deep stack, to the limits
    match parse_with_depth(args, fuzz::READ_UNTIL_S3 + 1) {
        Ok(args) => Some(read(&args).is_some()),
        Err(e) if e.0.starts_with("Nesting depth exceeds limit of ") => Some(
            lite_dialect::stack::on_deep_stack(|| {
                parse_with_depth(args, MAX_JSON_DEPTH + 1)
                    .ok()
                    .filter(|args| !lite_sql::nests_past(args, MAX_DEPTH + 1))
                    .and_then(|args| read(&args))
                    .is_some()
            })
            .expect("the deep stack's thread"),
        ),
        Err(_) => Some(false),
    }
}

/// The ask made again as no call the shim makes: what was bent, the three arguments, and whether the boundary must
/// refuse it as `INVALID_ARGUMENT`.
fn bent(ask: &Ask, rng: &mut Rng) -> (String, Arg, Arg, Arg, bool) {
    let (spec, op, args) = (
        Some(ask.spec.clone().into_bytes()),
        Some(ask.op.clone().into_bytes()),
        Some(ask.args.clone().into_bytes()),
    );
    const NOT_UTF8: &[&[u8]] = &[
        b"\xff",
        b"\xc3\x28",
        b"\xed\xa0\x80",
        b"\xf4\x90\x80\x80",
        b"\xc0\xaf",
        b"\x80",
    ];
    let spoil = |bytes: &[u8], rng: &mut Rng| {
        let mut out = bytes.to_vec();
        // before the first NUL, where C still reads
        let end = out.iter().position(|b| *b == 0).unwrap_or(out.len());
        let at = rng.below(end + 1);
        out.splice(at..at, rng.pick(NOT_UTF8).iter().copied());
        out
    };
    match rng.below(9) {
        0 => ("a null spec".to_owned(), None, op, args, true),
        1 => ("a null op".to_owned(), spec, None, args, true),
        2 => ("null args".to_owned(), spec, op, None, true),
        3 => ("all null".to_owned(), None, None, None, true),
        4 => (
            "a spec that is not UTF-8".to_owned(),
            Some(spoil(ask.spec.as_bytes(), rng)),
            op,
            args,
            true,
        ),
        5 => (
            "an op that is not UTF-8".to_owned(),
            spec,
            Some(spoil(ask.op.as_bytes(), rng)),
            args,
            true,
        ),
        6 => (
            "args that are not UTF-8".to_owned(),
            spec,
            op,
            Some(spoil(ask.args.as_bytes(), rng)),
            true,
        ),
        7 => {
            // a byte of the args changed to another ASCII one: still UTF-8 or not, by what it split
            let mut bytes = ask.args.clone().into_bytes();
            if !bytes.is_empty() {
                let at = rng.below(bytes.len());
                bytes[at] = *rng.pick(b"{}[]\",:\\0e- \x01\x7f");
            }
            let invalid = {
                let end = bytes.iter().position(|b| *b == 0).unwrap_or(bytes.len());
                std::str::from_utf8(&bytes[..end]).is_err()
            };
            ("a byte of the args changed".to_owned(), spec, op, Some(bytes), invalid)
        }
        _ => {
            // the args cut at a byte: inside a character they are not UTF-8
            let mut bytes = ask.args.clone().into_bytes();
            bytes.truncate(rng.below(bytes.len() + 1));
            let invalid = std::str::from_utf8(&bytes).is_err();
            ("the args cut at a byte".to_owned(), spec, op, Some(bytes), invalid)
        }
    }
}

fn ask(case: &Case, rec: &mut Rec) {
    let mut rng = Rng::of(SEED ^ 0xFF1, case.index as u64, 0);
    for (n, a) in case.asks.iter().enumerate() {
        if !rec.open(a) {
            continue;
        }
        let read = reads(a);
        rec.call(a, read, || {
            judge(
                call(
                    &Some(a.spec.clone().into_bytes()),
                    &Some(a.op.clone().into_bytes()),
                    &Some(a.args.clone().into_bytes()),
                ),
                false,
            )
        });
        // a ladder's and a fixed shape's calls are made as they are; of the others about one in six again, bent
        if a.ladder.is_none() && a.fits.is_none() && a.scale.is_none() && a.pilot.is_none() && rng.one_in(6) {
            let (did, spec, op, args, invalid) = bent(a, &mut rng);
            let again = Ask {
                label: format!("{} [{n}] at the boundary: {did}", a.label),
                spec: String::new(),
                op: a.op.clone(),
                args: String::new(),
                ladder: None,
                fits: None,
                scale: None,
                pilot: None,
                answers: false,
            };
            rec.call(&again, None, || judge(call(&spec, &op, &args), invalid));
        }
    }
}

#[test]
fn an_internal_answer_fails_and_an_escaped_refusal_is_its_class() {
    let judged = |text: &str| judge(Ok(text.to_owned()), false);
    // a class of no kind, a panic's message, the NUL the escape did not carry: each the bar's panic
    for message in [
        "java.lang.OutOfMemoryError: Java heap space",
        "called `Option::unwrap()` on a `None` value",
        "an answer held a NUL character",
    ] {
        assert!(
            matches!(judged(&format!("ERR\nINTERNAL\n-\n-\n{message}")), Out::Fail(why) if why.starts_with("PANIC ")),
            "{message}"
        );
    }
    assert!(matches!(
        judged("ERR\nNUMBER_FORMAT\n-\n-\nFor input string: \"x\""),
        Out::Refusal(class, _) if class == "java.lang.NumberFormatException"
    ));
    assert!(matches!(
        judged("ERR\nSTACK_OVERFLOW\n-\n-\n"),
        Out::Refusal(class, _) if class == "java.lang.StackOverflowError"
    ));
    // the seam's refusal of a MIR nested past its limits: main's class, counted as the depth refusal
    assert!(matches!(
        judged("ERR\nSTACK_OVERFLOW\n-\n-\na MIR nests more than 65536 levels of JSON outside its types"),
        Out::Depth(_)
    ));
    // the escape: counted by its class, as the native test counts a message with a NUL
    assert!(matches!(
        judged("ERR\nILLEGAL_ARGUMENT\nNUL_ESCAPED\n-\nunknown dialect 'a\\0\\\\'"),
        Out::Refusal(class, _) if class == "java.lang.IllegalArgumentException[NUL-in-message]"
    ));
    // escaped with no NUL in it, a text that is not the escape's, an INTERNAL class escaped: failures
    for text in [
        "ERR\nILLEGAL_ARGUMENT\nNUL_ESCAPED\n-\nno NUL \\\\ here",
        "ERR\nILLEGAL_ARGUMENT\nNUL_ESCAPED\n-\na\\0 \\x",
        "ERR\nINTERNAL\nNUL_ESCAPED\n-\njava.lang.OutOfMemoryError: a\\0",
        "ERR\nILLEGAL_ARGUMENT\nPARSE\n-\nm",
    ] {
        assert!(matches!(judged(text), Out::Fail(_)), "{text}");
    }
}

#[test]
#[ignore = "reads the MIR oracles named by LITE_ORACLES; LITE_FUZZ_SIZE=full for the record's run"]
fn the_export_answers_or_refuses_every_mutated_input() {
    fuzz::run(
        "ffi-dialect-fuzz",
        "the_export_answers_or_refuses_every_mutated_input",
        &ask,
    );
}

/// One call of the export, its answer as the frozen files' checks take it: the answer's JSON, or the refusal's class
/// and message.
fn boundary(spec: &str, op: &str, args: &str) -> fuzz::Called {
    // one call at a time: `call` holds the export's count of unfreed answers still before and after, and the count
    // is the process's (MEASURED: asked from four threads at once it failed with "lite_unfreed went from 0 to 1")
    static ONE_AT_A_TIME: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let text = {
        let _one = ONE_AT_A_TIME.lock().unwrap_or_else(|e| e.into_inner());
        call(
            &Some(spec.as_bytes().to_vec()),
            &Some(op.as_bytes().to_vec()),
            &Some(args.as_bytes().to_vec()),
        )
    }
    .unwrap_or_else(|why| panic!("{why}"));
    if let Some(json) = text.strip_prefix("OK\n") {
        return Ok(json.to_owned());
    }
    let (kind, rest) = text
        .strip_prefix("ERR\n")
        .and_then(|rest| rest.split_once('\n'))
        .unwrap_or_else(|| panic!("an answer of no documented form: {}", head(&text)));
    let message = rest
        .strip_prefix("-\n-\n")
        .unwrap_or_else(|| panic!("a refusal with a phase or a position: {}", head(&text)));
    let class = KINDS
        .iter()
        .find(|(k, _)| *k == kind)
        .unwrap_or_else(|| panic!("a refusal of no kind the seam names: {kind}"))
        .1;
    Err((class.to_owned(), message.to_owned()))
}

#[test]
#[ignore = "reads main's deepest answers, named by LITE_DEPTH_ANSWERS"]
fn the_c_boundary_answers_mains_deepest_answers() {
    fuzz::depth_answers("ffi-dialect-fuzz", &boundary);
}

#[test]
#[ignore = "reads main's answers at the literal pick's nests, named by LITE_PICK_ANSWERS"]
fn the_c_boundary_answers_the_literal_picks_nests_as_main_does() {
    fuzz::pick_answers("ffi-dialect-fuzz", &boundary);
}

