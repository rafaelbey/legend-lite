// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE PARSER'S SEEDED MUTATION TEST (stage G, G5: the parser gate's item 4, "0 panics";
//! docs/rust-port/PARSER_FUZZ.md): the front oracle's texts mutated (`tests/support/fuzz.rs`: units deleted, inserted,
//! swapped, duplicated; truncations; tokens deleted, duplicated, swapped and spliced between texts; nestings pumped
//! and flooded; huge literals; split surrogate pairs) and a fixed list of empty, blank, huge and deeply nested texts,
//! each asked at EVERY door of lite-front the three differentials hold to Java: the lexer; the expression doors
//! (`spec`, `lambda`, `block`) and the model door (`pmcd`, with its further errors and the toy overlay registered, as
//! the shim asks it), each at the dialects the oracle asks the text at, their records written by the codec; the two
//! engine-JSON doors (`document`, `lambdaJson`) with and without source information where the oracle asks the engine's
//! dialect; and, for a model text, the parity harness's probes. Every door is asked on a thread of the doors' own
//! stack; a nesting is asked again on a small stack, where a recursion the stack's floor (`lite_front::stack`) does
//! not hold would overflow at a small depth.
//!
//! The test FAILS on any panic (caught around each door), any abort (a stack overflow) and any hang (a time bound per
//! door answer); it prints the seed, the inputs, the door answers, how many answered and how many refused, and a
//! digest of everything asked and answered, the same on every run. Two sizes (`LITE_FUZZ_SIZE`): `lane`, a few
//! minutes, the gate's; `full`, at least phase 2's 1,530,080 door answers, run once for the record.

#[allow(dead_code)]
#[path = "support/fuzz.rs"]
mod fuzz;

use fuzz::{Case, Out, Rec, fnv, fnv_units};
use lite_front::codec::{self, Codec};
use lite_front::doors::{self, Answer, Dialect, JavaError};
use lite_front::model_parser::OverlayGrammar;
use lite_front::{canonical_tokens, lexer, probes, stack};

/// The small stack a nesting is asked on again: its budget and its reserve.
const SMALL_STACK: (usize, usize) = (6 << 20, 6 << 20);

fn refusal(e: &JavaError) -> Out {
    let has = |words: &str| {
        let words: Vec<u16> = words.encode_utf16().collect();
        e.message
            .as_ref()
            .is_some_and(|m| m.units().windows(words.len()).any(|w| w == words))
    };
    // the port's own refusals -- the stack's, the nesting limit's, an answer too large -- are no refusal of main's:
    // each is placed (the owner's ruling of 2026-12-22: no unplaced refusal of the port's may remain), and natively
    // no answer is too large
    if (has(stack::SPENT) || has(stack::TOO_DEEP)) && !e.position.is_some_and(|(line, _)| line > 0) {
        return Out::Fail(format!("a refusal of the port's own with no place: {:?}", e.position));
    }
    if has(codec::TOO_LARGE) && e.class == doors::PARSE_EXCEPTION {
        let said: String = e.message.as_ref().map(|m| m.lossy()).unwrap_or_default();
        if said.contains("bytes its caller takes") {
            return Out::Fail("a door refused its answer as too large: natively every answer is written".to_owned());
        }
    }
    if has(stack::SPENT) {
        return Out::Refusal(fuzz::SPENT_HASH);
    }
    let mut bytes: Vec<u8> = e.class.bytes().collect();
    if let Some((line, column)) = e.position {
        bytes.extend(format!(" {line}:{column} ").bytes());
    }
    if let Some(m) = &e.message {
        bytes.extend(m.units().iter().flat_map(|u| u.to_le_bytes()));
    }
    let too_deep: Vec<u16> = stack::TOO_DEEP.encode_utf16().collect();
    if e.message.as_ref().is_some_and(|m| m.units().ends_with(&too_deep)) {
        return Out::Limit(fnv(bytes));
    }
    Out::Refusal(fnv(bytes))
}

fn written(answer: Answer<String>) -> Out {
    match answer {
        Ok(json) => Out::Answer(fnv(json.bytes())),
        Err(e) => refusal(&e),
    }
}

fn units(answer: Answer<Vec<u16>>) -> Out {
    match answer {
        Ok(json) => Out::Answer(fnv_units(&json)),
        Err(e) => refusal(&e),
    }
}

/// Every door the case is asked at, on the thread this runs on; `tag` names the stack in the door's label.
fn ask_doors(case: &Case, rec: &mut Rec, tag: &str) {
    let text = &case.text[..];
    rec.door(&format!("{tag}lexer"), || {
        Out::Answer(fnv_units(&canonical_tokens(&lexer::tokenize(text))))
    });
    let toy: Vec<u16> = "Toy".encode_utf16().collect();
    let overlays = [OverlayGrammar {
        name: &toy,
        lexable: false,
    }];
    let mut model = false;
    for (door, dialect_name) in &case.asks {
        let dialect = Dialect::from_java(dialect_name).expect("an oracle ask's dialect");
        let label = format!("{tag}{door} {dialect_name}");
        match door.as_str() {
            "spec" => rec.door(&label, || {
                written(doors::spec(text, dialect).map(|v| codec::write(&v, false)))
            }),
            "lambda" => rec.door(&label, || {
                written(doors::lambda_at(text, dialect).map(|v| codec::write(&v, true)))
            }),
            "block" => rec.door(&label, || {
                written(doors::block(text, dialect).map(|vs| {
                    let mut w = codec::Writer::new();
                    for v in &vs {
                        v.write(&mut w, false);
                    }
                    w.finish()
                }))
            }),
            "pmcd" => {
                model = true;
                rec.door(&label, || {
                    let (answer, rest) = doors::pmcd_with_errors(text, dialect, &overlays);
                    match answer.parsed {
                        Ok(parsed) => Out::Answer(fnv(codec::write(&parsed, true).bytes())),
                        Err(e) => match (refusal(&e), rest.len()) {
                            (Out::Refusal(h), n) => Out::Refusal(h.wrapping_add(n as u64)),
                            (other, _) => other,
                        },
                    }
                });
            }
            other => panic!("the oracle asks no door {other}"),
        }
        if dialect == Dialect::LegendEngine && (door == "pmcd" || door == "lambda") {
            for spans in [true, false] {
                let label = format!(
                    "{tag}{} spans={spans}",
                    if door == "pmcd" { "document" } else { "lambdaJson" }
                );
                if door == "pmcd" {
                    rec.door(&label, || match doors::document_with_overlays(text, spans, &overlays) {
                        None => Out::Answer(0),
                        Some(answer) => units(answer),
                    });
                } else {
                    rec.door(&label, || units(doors::lambda_json(text, spans)));
                }
            }
        }
    }
    if model {
        // the parity harness's probes, at the dialect the case's index picks
        let dialect_name = fuzz::DIALECTS[case.index % 3];
        let dialect = Dialect::from_java(dialect_name).unwrap();
        rec.door(&format!("{tag}sectionHeaders"), || {
            Out::Answer(fnv(probes::section_headers(text).iter().flat_map(|(name, at)| {
                name.iter()
                    .flat_map(|u| u.to_le_bytes())
                    .chain(at.to_le_bytes())
                    .collect::<Vec<u8>>()
            })))
        });
        rec.door(&format!("{tag}elementSites {dialect_name}"), || {
            written(probes::element_sites(text, dialect).map(|n| n.to_string()))
        });
        rec.door(&format!("{tag}databaseSites {dialect_name}"), || {
            units(
                probes::database_sites(text, dialect)
                    .map(|sites| sites.into_iter().flat_map(|(n, j)| [n, j].concat()).collect()),
            )
        });
        rec.door(&format!("{tag}declarationExtents {dialect_name}"), || {
            written(probes::declaration_extents(text, dialect).map(|ds| {
                ds.iter()
                    .map(|d| format!("{} {} {};", d.kind, d.start, d.end))
                    .collect()
            }))
        });
    }
}

fn ask(case: &Case, rec: &mut Rec) {
    doors::on_parse_stack(|| ask_doors(case, &mut *rec, ""));
    if case.nested {
        stack::on_stack(SMALL_STACK.0, SMALL_STACK.1, || {
            ask_doors(case, &mut *rec, "small-stack ")
        });
    }
}

#[test]
#[ignore = "reads the front oracle named by LITE_FRONT_QUESTIONS; LITE_FUZZ_SIZE=full for the record's run"]
fn the_doors_answer_or_refuse_every_mutated_text() {
    fuzz::run("front-fuzz", "the_doors_answer_or_refuse_every_mutated_text", &ask);
}
