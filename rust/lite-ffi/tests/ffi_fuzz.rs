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
        // the port's own refusals (the stack's, the nesting limit's, the answer's size) are each placed
        let own = rest.contains(lite_front::stack::SPENT)
            || rest.contains(lite_front::stack::TOO_DEEP)
            || rest.contains(TOO_LARGE_WORDS);
        if rest.starts_with("E\n") && own && !placed(rest) {
            return Out::Fail(format!(
                "a refusal of the port's own with no place: {}",
                rest.chars().take(200).collect::<String>()
            ));
        }
        return match forms.iter().find(|f| rest.starts_with(**f)) {
            Some(&"E\n") if rest.contains(lite_front::stack::SPENT) => Out::Refusal(fuzz::SPENT_HASH),
            Some(&"E\n") if rest.contains(lite_front::stack::TOO_DEEP) => Out::Limit(hash),
            Some(&"E\n") if rest.contains(TOO_LARGE_WORDS) => Out::TooLarge(hash),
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

/// What only the size's refusal says (`lite_front::codec::too_large`): a text can quote "answer too large" itself.
const TOO_LARGE_WORDS: &str = "answer too large: the text's answer is more than the ";

/// Whether an `E` answer's error has a line above 0 (a quote inside its message is escaped, so `,"line":` is the key).
fn placed(error: &str) -> bool {
    error.split(",\"line\":").nth(1).is_some_and(|after| {
        let digits: String = after.chars().take_while(char::is_ascii_digit).collect();
        digits.parse::<u64>().is_ok_and(|line| line > 0)
    })
}

/// The answer limits in force, lowered to `asked` (`<any>,<wide>`) or read (`""`): the limits before.
fn answer_limit(asked: &str) -> String {
    let asked = c(&arg(asked));
    // SAFETY: a NUL-terminated string alive for the call
    let before = take(unsafe { lite_ffi::lite_answer_limit(ptr(&asked)) }).expect("the limits");
    before.strip_prefix("OK\n").expect("the limits before").to_owned()
}

/// The size's refusal, held where a 2 GiB answer is not asked: the chains of [`CAPPED`] asked again at every parser
/// export with the host's limit LOWERED to [`CAP`] bytes (`lite_answer_limit`), where each must be the door's `E`
/// answer in the size's words, a `ParseException` at line 1, column 1 -- and, the limits back, the same call must
/// answer. The 1,000,000-link chain is cut short where its writer goes on on another stack
/// (`lite_front::codec::capped`). At the full size the longest `<` chain (5,000,000 links) is asked once more as the
/// shim asks it, the limits the JVM's own: its records are more than 2^31 bytes, and the refusal must be the same.
fn ask_capped(case: &Case, rec: &mut Rec) {
    let real = case.what == format!("fixed text: lt chain x{}", fuzz::FULL_CHAIN);
    if !real && !CAPPED.contains(&case.what.as_str()) {
        return;
    }
    let chain = String::from_utf16(&case.text).expect("a chain is ASCII");
    let function = format!("function a::f(): Any[*]\n{{\n{chain}\n}}");
    let (chain, function) = (
        Some(literal(&chain.encode_utf16().collect::<Vec<u16>>(), false)),
        Some(literal(&function.encode_utf16().collect::<Vec<u16>>(), false)),
    );
    let lite = arg("LEGEND_LITE");
    type Ask<'a> = (&'a str, Box<dyn Fn() -> Result<String, String> + 'a>, &'a [&'a str]);
    let records: &[&str] = &["A\n", "E\n"];
    let json: &[&str] = &["A\n", "U\n", "E\n", "O\n"];
    let mut asks: Vec<Ask<'_>> = vec![("spec", Box::new(|| front(&arg("spec"), &lite, &chain)), records)];
    if !real {
        asks.push(("lambda", Box::new(|| front(&arg("lambda"), &lite, &chain)), records));
        asks.push(("block", Box::new(|| front(&arg("block"), &lite, &chain)), records));
        asks.push((
            "sections",
            Box::new(|| front(&arg("sections"), &lite, &function)),
            records,
        ));
        asks.push(("pmcd", Box::new(|| model(&lite, &arg("[]"), &function)), records));
        asks.push((
            "document",
            Box::new(|| engine(&arg("document"), &arg("true"), &arg("[]"), &function)),
            json,
        ));
        asks.push((
            "lambdaJson",
            // with its spans: without them `stripAll` refuses a JSON nested past 4096, as main's does
            Box::new(|| engine(&arg("lambdaJson"), &arg("true"), &arg("[]"), &chain)),
            json,
        ));
    }
    for (door, ask, forms) in &asks {
        let before = if real {
            None
        } else {
            Some(answer_limit(&format!("{CAP},{CAP}")))
        };
        let capped = ask();
        if let Some(before) = &before {
            answer_limit(before);
        }
        let label = if real { "the JVM's limit" } else { "capped" };
        rec.door(&format!("{label} {door}"), || {
            // the stack's refusal comes first where a walk over the chain spends the stack before the answer is
            // written (the engine doors' emitters, from about 1,000,000 links)
            match judge(capped, true, forms) {
                Out::TooLarge(hash) => Out::TooLarge(hash),
                Out::Refusal(fuzz::SPENT_HASH) if forms.len() == 4 => Out::Refusal(fuzz::SPENT_HASH),
                Out::Fail(why) => Out::Fail(why),
                _ => Out::Fail(format!("{label}: {door} did not refuse its answer as too large")),
            }
        });
        if !real {
            rec.door(&format!("uncapped {door}"), || match judge(ask(), true, forms) {
                Out::Answer(hash) => Out::Answer(hash),
                Out::Refusal(fuzz::SPENT_HASH) if forms.len() == 4 => Out::Refusal(fuzz::SPENT_HASH),
                Out::Fail(why) => Out::Fail(why),
                _ => Out::Fail(format!("uncapped: {door} did not answer")),
            });
        }
    }
    assert_eq!(
        answer_limit(""),
        format!("{},{}", lite_ffi::ANSWER_MAX, lite_ffi::WIDE_ANSWER_MAX)
    );
}

/// The host's limit while [`ask_capped`] asks, in bytes: under every answer it asks (the shortest, 5,000 links of
/// `.b`, is more than a megabyte of records).
const CAP: usize = 200_000;

/// The fixed texts [`ask_capped`] asks again under [`CAP`].
const CAPPED: &[&str] = &[
    "fixed text: lt chain x5000",
    "fixed text: dot chain x5000",
    "fixed text: lt chain x1000000",
];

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
    ask_capped(case, rec);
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
