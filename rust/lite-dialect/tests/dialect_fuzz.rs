// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE SQL LAYER'S SEEDED MUTATION TEST (stage S, S2: the SQL generation gate's item 4, "0 panics";
//! docs/rust-port/SQL_FUZZ.md): the MirJson inputs of the golden oracles (`LITE_ORACLES`: every dialect, every op they
//! hold) mutated under a fixed seed (`tests/support/fuzz.rs`: at the tree level -- nodes swapped, dropped, duplicated,
//! nested in themselves, grafted from other inputs; tags, enum constants, numbers and types changed; required fields
//! null; strings with quotes, NUL and non-BMP characters -- and at the text level -- characters, truncation, nesting
//! past the seam's limits, huge numbers), each asked of the seam (`lite_dialect::dispatch`, SEAM.md) at the
//! line's own dialect and op, at another op that takes the same input and at another dialect; calls bent into none
//! the shim makes (an unknown dialect, op or setting); and a fixed list: every op at every dialect, the deepest
//! shapes at and past the limit, wide lists, and each function nested in itself.
//!
//! Each call runs on a thread of exactly the stack the seam promises (`DIALECT_STACK_BYTES`, 256 MB), which nobody
//! declared to the seam: a MIR nested past what a thread of 1 MB holds is answered on the seam's own deep stack
//! (`lite_dialect::stack`), as it is for any native caller. The test FAILS
//! on any panic (caught around each call), any abort (a stack overflow) and any hang (a time bound per call); on a
//! fixed shape at the limit that is refused for its depth, or one past it that is not. It prints the seed, the
//! inputs, the calls, how many answered and how many refused by class -- a class SEAM.md section 5 does not name is
//! marked -- and a digest of everything asked and answered, the same on every run. Two sizes (`LITE_FUZZ_SIZE`):
//! `lane`, minutes, the gate's; `full`, every line of the oracles, run once for the record.

#[allow(dead_code)]
#[path = "support/fuzz.rs"]
mod fuzz;

use fuzz::{Ask, Case, Out, Rec, fnv};
use lite_dialect::dispatch;
use lite_json::parse_with_depth;
use lite_sql::{MAX_DEPTH, MAX_JSON_DEPTH, read_ddl, read_dml, read_query, read_source};

/// Whether MirJson's reader reads the ask's input, so that the op itself is entered (`None`: the op takes no MIR).
fn reads(ask: &Ask) -> Option<bool> {
    let key = fuzz::input_key(&ask.op);
    if key.is_empty() {
        return None;
    }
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
    match parse_with_depth(&ask.args, fuzz::READ_UNTIL_S3 + 1) {
        Ok(args) => Some(read(&args).is_some()),
        Err(e) if e.0.starts_with("Nesting depth exceeds limit of ") => Some(
            lite_dialect::stack::on_deep_stack(|| {
                parse_with_depth(&ask.args, MAX_JSON_DEPTH + 1)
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

fn judge(ask: &Ask) -> Out {
    match dispatch(&ask.spec, &ask.op, &ask.args) {
        Ok(json) => {
            if json.is_empty() {
                return Out::Fail("an empty answer".to_owned());
            }
            Out::Answer(fnv(json.bytes()), json.len())
        }
        Err(refusal) => {
            let hash = fnv(refusal.class.bytes().chain([0]).chain(refusal.message.bytes()));
            if refusal.class == lite_dialect::Refusal::STACK_OVERFLOW && refusal.message.starts_with(fuzz::TOO_DEEP) {
                return Out::Depth(hash);
            }
            let mut class = refusal.class.to_owned();
            if refusal.message.contains('\0') {
                // the C boundary escapes it (SEAM.md section 5, `NUL_ESCAPED`): counted apart, as the twin counts it
                class.push_str("[NUL-in-message]");
            }
            Out::Refusal(class, hash)
        }
    }
}

fn ask(case: &Case, rec: &mut Rec) {
    // each call on a thread of the seam's own stack, no more: a stack overflow there is the abort the test fails on
    std::thread::scope(|scope| {
        std::thread::Builder::new()
            .stack_size(fuzz::DIALECT_STACK_BYTES)
            .spawn_scoped(scope, || {
                for a in &case.asks {
                    if rec.open(a) {
                        let read = reads(a);
                        rec.call(a, read, || judge(a));
                    }
                }
            })
            .expect("the dialect's thread")
            .join()
            .expect("the calls' thread ends");
    });
}

#[test]
fn the_engine_names_the_seams_dialects_and_ops() {
    assert_eq!(fuzz::DIALECTS, lite_dialect::seam::DIALECTS);
    assert_eq!(fuzz::OPS, lite_dialect::seam::OPS);
}

#[test]
fn a_multiplied_answers_growth_is_read_from_its_pilots() {
    // even steps: a line
    assert_eq!(fuzz::grown_to([120, 130, 140, 150], 1_005), 10_150.0);
    // steps that grow evenly: a square's (c n^2 + 100: 4c, 9c, 16c, 25c with c = 10)
    assert_eq!(
        fuzz::grown_to([140, 190, 260, 350], 20_000),
        10.0 * 20_000.0 * 20_000.0 + 100.0
    );
    // steps that double: a power's (100 * 2^n)
    assert_eq!(fuzz::grown_to([400, 800, 1_600, 3_200], 16), 100.0 * 65_536.0);
    assert!(fuzz::grown_to([400, 800, 1_600, 3_200], 2_040) > fuzz::PILOT_BYTES as f64);
    // a text that shrinks or stands grows to what it is
    assert_eq!(fuzz::grown_to([500, 400, 300, 300], 5_000), 300.0);
}

#[test]
#[ignore = "reads the MIR oracles named by LITE_ORACLES; LITE_FUZZ_SIZE=full for the record's run"]
fn the_seam_answers_or_refuses_every_mutated_input() {
    fuzz::run("dialect-fuzz", "the_seam_answers_or_refuses_every_mutated_input", &ask);
}

#[test]
#[ignore = "reads main's deepest answers, named by LITE_DEPTH_ANSWERS"]
fn the_seam_answers_mains_deepest_answers() {
    fuzz::depth_answers("dialect-fuzz", &|spec, op, args| {
        dispatch(spec, op, args).map_err(|refusal| (refusal.class.to_owned(), refusal.message))
    });
}

#[test]
#[ignore = "reads main's answers at the literal pick's nests, named by LITE_PICK_ANSWERS"]
fn the_seam_answers_the_literal_picks_nests_as_main_does() {
    fuzz::pick_answers("dialect-fuzz", &|spec, op, args| {
        dispatch(spec, op, args).map_err(|refusal| (refusal.class.to_owned(), refusal.message))
    });
}
