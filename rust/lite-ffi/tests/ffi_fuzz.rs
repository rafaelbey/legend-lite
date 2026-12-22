// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE PARSER'S SEEDED MUTATION TEST AT THE C BOUNDARY (stage G, G5: the parser gate's item 4, "0 panics";
//! docs/rust-port/PARSER_FUZZ.md): the inputs of `rust/lite-front/tests/front_fuzz.rs` (the same engine, seed and
//! cases: `rust/lite-front/tests/support/fuzz.rs`) asked through lite-ffi's exports, as the JVM's shim asks them --
//! `lite_front` (the expression doors and the parity harness's probes), `lite_front_model` (the model door, the toy
//! overlay registered) and `lite_front_engine` (the engine-JSON doors, with and without source information) -- each
//! argument a NUL-terminated C string, the text a JSON string literal, every answer read and freed.
//!
//! About one case in five is asked as NO CALL the shim makes: the text not a JSON literal, a literal cut short, bytes
//! that are not UTF-8, a broken escape, a null pointer, a door, dialect, overlay list or `spans` that is none; the
//! boundary must refuse each as `INVALID_ARGUMENT` (or answer it, where the junk happens to be a call). Lone
//! surrogates cross as `\uXXXX` escapes, in well-formed calls.
//!
//! The test FAILS on any `INTERNAL` refusal (a panic an export caught: the exports' net, never their answer), on a
//! well-formed call the boundary refuses, on an answer that is not UTF-8 or not of the documented forms, on an answer
//! left unfreed, and -- as the engine does for every case -- on any abort (a stack overflow) or hang.

#[allow(dead_code)]
#[path = "../../lite-front/tests/support/fuzz.rs"]
mod fuzz;

// the crate's own sources, as `//rust/lite-ffi:lite_ffi_test` builds them: Bazel's `lite_ffi` is the shared library
// alone, which no Rust test can link
#[allow(dead_code, unused_imports)]
#[path = "../src/lib.rs"]
mod lite_ffi;

use fuzz::{Case, Out, Rec, Rng, SEED, fnv};
use std::ffi::{CStr, c_char};

/// A C string argument: `None` is a null pointer.
type Arg = Option<Vec<u8>>;

fn arg(text: &str) -> Arg {
    Some(text.as_bytes().to_vec())
}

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

/// An export's answer, read and freed: its text, or why it is no answer.
fn take(answer: *mut c_char) -> Result<String, String> {
    if answer.is_null() {
        return Err("the export answered a null pointer".to_owned());
    }
    // SAFETY: an export's answer is a NUL-terminated string until lite_free takes it
    let text = unsafe { CStr::from_ptr(answer) }.to_str().map(str::to_owned);
    // SAFETY: the answer came from an export and is freed once
    unsafe { lite_ffi::lite_free(answer) };
    text.map_err(|e| format!("the answer is not UTF-8: {e}"))
}

/// What an answer is: `well_formed` says the call was one the shim makes, which the boundary may not refuse.
fn judge(answer: Result<String, String>, well_formed: bool, forms: &[&str]) -> Out {
    let text = match answer {
        Ok(text) => text,
        Err(why) => return Out::Fail(why),
    };
    let hash = fnv(text.bytes());
    if let Some(rest) = text.strip_prefix("OK\n") {
        return match forms.iter().find(|f| rest.starts_with(**f)) {
            Some(&"E\n") if rest.contains(lite_front::stack::SPENT) => Out::Refusal(fuzz::SPENT_HASH),
            Some(&"E\n") if rest.contains(lite_front::stack::TOO_DEEP) => Out::Limit(hash),
            Some(&"E\n") => Out::Refusal(hash),
            Some(_) => Out::Answer(hash),
            None => Out::Fail(format!(
                "an answer of no documented form: {}",
                text.chars().take(80).collect::<String>()
            )),
        };
    }
    let head: String = text.chars().take(200).collect();
    if text.starts_with("ERR\nINTERNAL\n") {
        Out::Fail(format!("an INTERNAL refusal (a panic the export caught): {head}"))
    } else if text.starts_with("ERR\nINVALID_ARGUMENT\n") && !well_formed {
        Out::Boundary(hash)
    } else {
        Out::Fail(format!("a refusal the call does not explain: {head}"))
    }
}

fn front(door: &Arg, dialect: &Arg, text: &Arg) -> Result<String, String> {
    let (d, l, t) = (c(door), c(dialect), c(text));
    // SAFETY: each argument is null or a NUL-terminated string alive for the call
    take(unsafe { lite_ffi::lite_front(ptr(&d), ptr(&l), ptr(&t)) })
}

fn model(dialect: &Arg, overlays: &Arg, text: &Arg) -> Result<String, String> {
    let (l, o, t) = (c(dialect), c(overlays), c(text));
    // SAFETY: each argument is null or a NUL-terminated string alive for the call
    take(unsafe { lite_ffi::lite_front_model(ptr(&l), ptr(&o), ptr(&t)) })
}

fn engine(door: &Arg, spans: &Arg, overlays: &Arg, text: &Arg) -> Result<String, String> {
    let (d, s, o, t) = (c(door), c(spans), c(overlays), c(text));
    // SAFETY: each argument is null or a NUL-terminated string alive for the call
    take(unsafe { lite_ffi::lite_front_engine(ptr(&d), ptr(&s), ptr(&o), ptr(&t)) })
}

/// The text as the shim sends it: a JSON string literal, every surrogate a `\uXXXX` escape (a lone one survives the
/// UTF-8 C string), a NUL escaped; with `escape_all`, every unit past ASCII escaped too.
fn literal(units: &[u16], escape_all: bool) -> Vec<u8> {
    let mut out = Vec::with_capacity(units.len() + 2);
    out.push(b'"');
    for &unit in units {
        match unit {
            0x22 => out.extend_from_slice(b"\\\""),
            0x5C => out.extend_from_slice(b"\\\\"),
            0x20..=0x7E => out.push(unit as u8),
            0xD800..=0xDFFF => out.extend_from_slice(format!("\\u{unit:04x}").as_bytes()),
            _ if unit < 0x20 || escape_all => out.extend_from_slice(format!("\\u{unit:04x}").as_bytes()),
            _ => {
                let ch = char::from_u32(u32::from(unit)).expect("a BMP unit that is no surrogate");
                out.extend_from_slice(ch.encode_utf8(&mut [0; 4]).as_bytes());
            }
        }
    }
    out.push(b'"');
    out
}

const OVERLAYS: &str = "[[\"Toy\",false]]";
const BAD_BYTES: &[&[u8]] = &[
    b"\xFF",
    b"\xC0\x80",
    b"\xED\xA0\x80",
    b"\x80",
    b"\xF0\x9F",
    b"\xFE\xFF",
    b"\xF8\x88\x80\x80\x80",
];
const BAD_ESCAPES: &[&str] = &[
    "\\x",
    "\\u12",
    "\\uZZZZ",
    "\\",
    "\u{1}",
    "\n",
    "\\U0041",
    "\"",
    "\\ud800\\u",
    "\t",
];
const NOT_A_STRING: &[&str] = &[
    "123",
    "[\"a\"]",
    "{\"a\":1}",
    "\"a\" \"b\"",
    "\"a\"x",
    "",
    "null",
    "true",
    "\"",
    "'a'",
    " ",
];
const BAD_NAMES: &[&str] = &[
    "",
    "Spec",
    "SPEC",
    "pmcd",
    "document",
    "lambdaJson ",
    "spec\n",
    "LEGEND",
    "legend_lite",
    "LEGEND_ENGINE_JSON",
    "*",
];
const BAD_OVERLAYS: &[&str] = &[
    "",
    "[",
    "[[1,2]]",
    "[[\"Toy\"]]",
    "null",
    "{}",
    "[[\"Toy\",\"false\"]]",
    "[\"Toy\",false]",
    "[[\"Toy\",false,1]]",
    "]",
];
/// Overlay lists that are well formed, however odd: the call is one the shim could make.
const ODD_OVERLAYS: &[&str] = &[
    "[]",
    "[[\"Toy\",true]]",
    "[[\"Toy\",false],[\"Toy\",true]]",
    "[[\"\",false]]",
    "[[\"Pure\",false]]",
    "[[\"\\ud800\",true]]",
];
const BAD_SPANS: &[&str] = &["", "TRUE", "1", "yes", "false ", "null"];

/// How a case's calls are bent: nothing (the shim's own call), or one argument made no argument.
#[derive(Clone, Copy, PartialEq, Debug)]
enum Bend {
    None,
    /// the text as raw UTF-8, no literal
    RawText,
    /// the literal cut at a byte
    CutLiteral,
    /// bytes that are not UTF-8 inside the literal
    BadBytes,
    /// a broken escape, or a raw control, inside the literal
    BadEscape,
    NullText,
    /// JSON that is no string, or no JSON
    NotAString,
    BadDoor,
    BadDialect,
    BadOverlays,
    BadSpans,
    NullDoor,
    /// a deeply nested JSON array where a string or the overlay list goes
    DeepJson,
    /// well formed: lone surrogate escapes added to the literal
    LoneSurrogates,
    /// well formed: an odd overlay list
    OddOverlays,
}

const BENDS: &[Bend] = &[
    Bend::RawText,
    Bend::CutLiteral,
    Bend::BadBytes,
    Bend::BadEscape,
    Bend::NullText,
    Bend::NotAString,
    Bend::BadDoor,
    Bend::BadDialect,
    Bend::BadOverlays,
    Bend::BadSpans,
    Bend::NullDoor,
    Bend::DeepJson,
    Bend::LoneSurrogates,
    Bend::OddOverlays,
];

struct Call {
    door: Arg,
    dialect: Arg,
    spans: Arg,
    overlays: Arg,
    text: Arg,
    /// whether the call is one the shim makes
    well_formed: bool,
}

/// The arguments of a case's calls under its bend.
fn bent(case: &Case, bend: Bend, rng: &mut Rng) -> Call {
    let mut text = literal(&case.text, rng.below(2) == 0);
    let mut call = Call {
        door: None,
        dialect: None,
        spans: None,
        overlays: arg(OVERLAYS),
        text: None,
        well_formed: matches!(bend, Bend::None | Bend::LoneSurrogates | Bend::OddOverlays),
    };
    match bend {
        Bend::None | Bend::BadDoor | Bend::BadDialect | Bend::BadSpans | Bend::NullDoor => {}
        Bend::RawText => text = String::from_utf16_lossy(&case.text).into_bytes(),
        Bend::CutLiteral => {
            let at = rng.below(text.len() - 1);
            text.truncate(at);
        }
        Bend::BadBytes => {
            let at = 1 + rng.below(text.len() - 1);
            let bad = *rng.pick(BAD_BYTES);
            text.splice(at..at, bad.iter().copied());
        }
        Bend::BadEscape => {
            let at = 1 + rng.below(text.len() - 1);
            let bad = *rng.pick(BAD_ESCAPES);
            text.splice(at..at, bad.bytes());
        }
        Bend::NullText => {
            call.text = None;
            return call;
        }
        Bend::NotAString => text = rng.pick(NOT_A_STRING).as_bytes().to_vec(),
        Bend::BadOverlays => call.overlays = arg(rng.pick(BAD_OVERLAYS)),
        Bend::OddOverlays => call.overlays = arg(rng.pick(ODD_OVERLAYS)),
        Bend::DeepJson => {
            let deep = format!("{}{}", "[".repeat(100_000), "]".repeat(100_000));
            if rng.below(2) == 0 {
                text = deep.into_bytes();
            } else {
                call.overlays = Some(deep.into_bytes());
            }
        }
        Bend::LoneSurrogates => {
            let at = text.len() - 1;
            let lone = *rng.pick(&["\\ud800", "\\udc00", "\\udfff\\ud800", "\\ud83d", "\\uDBFF"]);
            text.splice(at..at, lone.bytes());
        }
    }
    call.text = Some(text);
    call
}

fn ask(case: &Case, rec: &mut Rec) {
    let unfreed = lite_ffi::lite_unfreed();
    let mut rng = Rng::of(SEED ^ 0xFF1, case.index as u64, 0);
    let bend = if rng.below(5) == 0 {
        *rng.pick(BENDS)
    } else {
        Bend::None
    };
    let mut call = bent(case, bend, &mut rng);
    let tag = if bend == Bend::None {
        String::new()
    } else {
        format!("{bend:?} ")
    };
    let mut model_text = false;
    // the overlay list is the model and engine exports' argument: an expression call does not read it
    let overlays_bent =
        matches!(bend, Bend::BadOverlays | Bend::DeepJson) && call.overlays.as_deref() != Some(OVERLAYS.as_bytes());
    for (door, dialect) in &case.asks {
        call.door = match bend {
            Bend::BadDoor => arg(rng.pick(BAD_NAMES)),
            Bend::NullDoor => None,
            _ => arg(door),
        };
        call.dialect = match bend {
            Bend::BadDialect => arg(rng.pick(BAD_NAMES)),
            _ => arg(dialect),
        };
        let label = format!("{tag}{door} {dialect}");
        if door == "pmcd" {
            model_text = true;
            // the model export takes no door: a bent door leaves its call the shim's own
            let well = call.well_formed || matches!(bend, Bend::BadDoor | Bend::NullDoor | Bend::BadSpans);
            rec.door(&format!("lite_front_model {label}"), || {
                judge(model(&call.dialect, &call.overlays, &call.text), well, &["A\n", "E\n"])
            });
        } else {
            let well = call.well_formed || overlays_bent || bend == Bend::BadSpans;
            rec.door(&format!("lite_front {label}"), || {
                judge(front(&call.door, &call.dialect, &call.text), well, &["A\n", "E\n"])
            });
        }
        if dialect == "LEGEND_ENGINE" && (door == "pmcd" || door == "lambda") {
            let engine_door = if door == "pmcd" { "document" } else { "lambdaJson" };
            for spans in ["true", "false"] {
                call.spans = match bend {
                    Bend::BadSpans => arg(rng.pick(BAD_SPANS)),
                    _ => arg(spans),
                };
                let door_arg = match bend {
                    Bend::BadDoor => arg(rng.pick(BAD_NAMES)),
                    Bend::NullDoor => None,
                    _ => arg(engine_door),
                };
                // the engine export takes no dialect: a bent dialect leaves its call the shim's own
                let well = call.well_formed || bend == Bend::BadDialect;
                rec.door(&format!("lite_front_engine {tag}{engine_door} spans={spans}"), || {
                    judge(
                        engine(&door_arg, &call.spans, &call.overlays, &call.text),
                        well,
                        &["A\n", "U\n", "E\n", "O\n"],
                    )
                });
            }
        }
    }
    if model_text {
        // the parity harness's probes, at the dialect the case's index picks
        let dialect = arg(fuzz::DIALECTS[case.index % 3]);
        for probe in [
            "sectionHeaders",
            "elementSites",
            "databaseSites",
            "declarationExtents",
            "knownSections",
        ] {
            let well = call.well_formed
                || overlays_bent
                || matches!(bend, Bend::BadDoor | Bend::NullDoor | Bend::BadDialect | Bend::BadSpans);
            rec.door(&format!("lite_front {tag}{probe}"), || {
                judge(front(&arg(probe), &dialect, &call.text), well, &["A\n", "E\n"])
            });
        }
    }
    assert_eq!(
        lite_ffi::lite_unfreed(),
        unfreed,
        "case {}: every answer was freed",
        case.index
    );
}

#[test]
#[ignore = "reads the front oracle named by LITE_FRONT_QUESTIONS; LITE_FUZZ_SIZE=full for the record's run"]
fn the_exports_answer_or_refuse_every_mutated_text() {
    fuzz::run("ffi-fuzz", "the_exports_answer_or_refuse_every_mutated_text", &ask);
}
