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
//! An `ERR INTERNAL` answer is three things at this boundary (SEAM.md section 5), told apart by the message:
//! a Java class the seam names no kind for (`<class>: <message>`: counted by its class, as natively); a refusal
//! whose message holds a NUL (`an answer held a NUL character`: counted, marked); and A PANIC THE EXPORT CAUGHT, on
//! which -- as on an answer that is not UTF-8 or of no documented form, an answer left unfreed, and, as the engine
//! does for every case, an abort or a hang -- the test FAILS.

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
use lite_sql::{MAX_DEPTH, read_ddl, read_dml, read_query, read_source};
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
];

/// `lite_json`'s refusal of a text nested past the depth it is read with.
const TOO_DEEP: &str = "Nesting depth exceeds limit of ";
/// lite-ffi's refusal of an answer of more bytes than its caller takes (`into_c`).
const TOO_LARGE: &str = ": the call's answer is more than the ";
/// lite-ffi's `INTERNAL` for a refusal whose message holds a NUL (`into_c`).
const HELD_A_NUL: &str = "an answer held a NUL character";

/// A Java class's binary name at the head of an `INTERNAL` message (`<class>: <message>`, `Refusal::seam_message`):
/// dotted lower-case packages, then a class.
fn class_at_head(message: &str) -> Option<&str> {
    let (class, _) = message.split_once(": ")?;
    let mut parts = class.split('.').peekable();
    let mut packages = 0;
    while let Some(part) = parts.next() {
        if part.is_empty() || !part.chars().all(|c| c.is_ascii_alphanumeric()) {
            return None;
        }
        if parts.peek().is_none() {
            let throwable = part.ends_with("Exception") || part.ends_with("Error");
            return (packages >= 2 && part.starts_with(|c: char| c.is_ascii_uppercase()) && throwable).then_some(class);
        }
        if !part.starts_with(|c: char| c.is_ascii_lowercase()) {
            return None;
        }
        packages += 1;
    }
    None
}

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
    let Some(message) = rest.strip_prefix("-\n-\n") else {
        return Out::Fail(format!("a refusal with a phase or a position: {}", head(&text)));
    };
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
        if message == HELD_A_NUL {
            return Out::Refusal("INTERNAL[NUL-in-message]".to_owned(), hash);
        }
        return match class_at_head(message) {
            Some(class) => Out::Refusal(class.to_owned(), hash),
            None => Out::Fail(format!(
                "PANIC an INTERNAL answer (a panic the export caught): {}",
                head(message)
            )),
        };
    }
    match KINDS.iter().find(|(k, _)| *k == kind) {
        Some((_, class)) if *class == "java.lang.IllegalArgumentException" && message.starts_with(TOO_DEEP) => {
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
    let read = || -> Option<()> {
        let args = parse_with_depth(args, MAX_DEPTH + 1).ok()?;
        let input = args.as_obj().ok()?.obj(key).ok()?;
        match key {
            "query" => read_query(input).ok().map(|_| ()),
            "ddl" => read_ddl(input).ok().map(|_| ()),
            "dml" | "load" => read_dml(input).ok().map(|_| ()),
            _ => read_source(input.obj("source").ok()?).ok().map(|_| ()),
        }
    };
    Some(read().is_some())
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
            };
            rec.call(&again, None, || judge(call(&spec, &op, &args), invalid));
        }
    }
}

#[test]
fn an_internal_answers_class_is_read_from_its_message() {
    assert_eq!(
        class_at_head("java.lang.NumberFormatException: For input string: \"x\""),
        Some("java.lang.NumberFormatException")
    );
    assert_eq!(
        class_at_head("java.util.NoSuchElementException: No value present"),
        Some("java.util.NoSuchElementException")
    );
    // an Error of no message, as `Refusal::seam_message` writes it
    assert_eq!(
        class_at_head("java.lang.StackOverflowError: "),
        Some("java.lang.StackOverflowError")
    );
    // a panic's message is no class
    assert_eq!(class_at_head("called `Option::unwrap()` on a `None` value"), None);
    assert_eq!(
        class_at_head("index out of bounds: the len is 0 but the index is 0"),
        None
    );
    assert_eq!(class_at_head("internal error: entered unreachable code: a path"), None);
    assert_eq!(class_at_head("attempt to add with overflow"), None);
    assert_eq!(class_at_head("the dialect's thread did not start: x"), None);
    assert_eq!(class_at_head("boom"), None);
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
