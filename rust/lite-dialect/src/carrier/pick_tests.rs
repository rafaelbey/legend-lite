// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE SHARED PICK IS THE BY-VALUE PICK (stage S, S3 round 3; `super::PICK_SHARED_FROM`): seeded nests of literal
//! picks, each asked of every dialect through the seam twice on this thread -- with every pick on the shared path
//! (threshold 0) and with none (threshold `u64::MAX`) -- and the two answers held to one: the same text, or the same
//! refusal by class and message. The nests reach what a pick meets in a statement: a position that is a column, a
//! pick, a CASE over picks, a sum of picks, a cast; elements that are literals, columns and picks; a literal channel
//! bare and under its slot type's cast; LIST_GET and LIST_AT; a pick the carrier's own fold drops (LIST_LENGTH of a
//! literal holding it); one pick written in several projections and in the WHERE (what CommonSubexpressions binds
//! where a dialect runs it); a pick under a subquery. The frozen answers of main's Java at the measured cells are
//! `tests/dialect_fuzz.rs`'s; this is the two paths against each other where no frozen answer reaches.

use super::with_pick_shared_from;

const DIALECTS: &[&str] = &[
    "DuckDb",
    "H2",
    "Postgres",
    "SQLite",
    "Trino",
    "Databricks",
    "ClickHouse",
    "BigQuery",
    "Snowflake",
    "MariaDb",
    "MySql",
    "MongoDb",
];

struct Rng(u64);

impl Rng {
    fn next(&mut self) -> u64 {
        // xorshift64*
        self.0 ^= self.0 >> 12;
        self.0 ^= self.0 << 25;
        self.0 ^= self.0 >> 27;
        self.0.wrapping_mul(0x2545F4914F6CDD1D)
    }

    fn below(&mut self, n: u64) -> u64 {
        self.next() % n
    }
}

fn scalar(name: &str) -> String {
    format!(r#"{{"_type":"scalar","name":"{name}"}}"#)
}

fn fact(sql_type: &str, nullable: bool) -> String {
    format!(r#"{{"_type":"typed","sqlType":{sql_type},"nullable":{nullable}}}"#)
}

fn big(nullable: bool) -> String {
    fact(&scalar("BIGINT"), nullable)
}

fn array_type() -> String {
    format!(r#"{{"_type":"array","element":{}}}"#, scalar("BIGINT"))
}

fn int(v: u64) -> String {
    format!(r#"{{"_type":"intLit","type":{},"value":{v}}}"#, big(false))
}

fn column(name: &str) -> String {
    format!(
        r#"{{"_type":"column","type":{},"table":"t0","name":"{name}","origin":"PHYSICAL"}}"#,
        big(true)
    )
}

fn call(f: &str, fact: &str, args: &[String]) -> String {
    format!(
        r#"{{"_type":"call","type":{fact},"fn":"{f}","args":[{}]}}"#,
        args.join(",")
    )
}

/// A literal channel of `elements`, bare or under its slot type's cast.
fn channel(r: &mut Rng, elements: &[String]) -> String {
    let lit = format!(
        r#"{{"_type":"arrayLit","type":{},"elements":[{}]}}"#,
        fact(&array_type(), false),
        elements.join(",")
    );
    if r.below(4) == 0 {
        format!(
            r#"{{"_type":"cast","type":{},"value":{lit},"target":{},"reason":"user"}}"#,
            fact(&array_type(), false),
            array_type()
        )
    } else {
        lit
    }
}

/// A BIGINT expression `levels` picks deep at most.
fn value(r: &mut Rng, levels: u32) -> String {
    if levels == 0 {
        return match r.below(4) {
            0 => column("NO"),
            1 => call("PLUS", &big(true), &[column("ID"), int(1)]),
            _ => column("ID"),
        };
    }
    match r.below(10) {
        // a CASE over picks
        0 => format!(
            r#"{{"_type":"caseExpr","type":{},"whens":[{{"condition":{},"then":{}}}],"otherwise":{},"reason":"user"}}"#,
            big(true),
            call(
                "EQUAL",
                &fact(&scalar("BOOLEAN"), true),
                &[value(r, levels - 1), int(1)]
            ),
            value(r, levels - 1),
            value(r, levels - 1)
        ),
        // a sum of picks
        1 => call("PLUS", &big(true), &[value(r, levels - 1), value(r, levels - 1)]),
        2 => format!(
            r#"{{"_type":"cast","type":{},"value":{},"target":{},"reason":"user"}}"#,
            big(true),
            value(r, levels - 1),
            scalar("BIGINT")
        ),
        _ => pick(r, levels),
    }
}

/// A pick: a literal channel of 1 to 4 elements read at a position `levels - 1` deep.
fn pick(r: &mut Rng, levels: u32) -> String {
    let k = 1 + r.below(4);
    let elements: Vec<String> = (0..k)
        .map(|i| match r.below(8) {
            0 => column("NO"),
            1 if levels > 1 => value(r, levels - 2),
            _ => int(i + 1),
        })
        .collect();
    let f = if r.below(2) == 0 { "LIST_GET" } else { "LIST_AT" };
    let position = if r.below(12) == 0 {
        int(1 + r.below(k))
    } else {
        value(r, levels - 1)
    };
    call(f, &big(true), &[channel(r, &elements), position])
}

fn table() -> String {
    r#"{"_type":"table","name":"T","alias":"t0","outputs":[],"call":false,"storedTypes":{},"quoting":{"schema":false,"table":false}}"#
        .to_owned()
}

fn select(projections: &[String], from: &str, filter: Option<&str>) -> String {
    let projections: Vec<String> = projections
        .iter()
        .enumerate()
        .map(|(i, e)| format!(r#"{{"expr":{e},"alias":"c{i}","out":null}}"#))
        .collect();
    format!(
        r#"{{"_type":"select","projections":[{}],"distinct":false,"from":{from},"where":{},"groupBy":[],"orderBy":[],"limit":null,"outputs":[]}}"#,
        projections.join(","),
        filter.unwrap_or("null")
    )
}

/// A statement over nests `levels` deep.
fn statement(r: &mut Rng, levels: u32) -> String {
    let nest = value(r, levels);
    let mut projections = Vec::new();
    for _ in 0..1 + r.below(3) {
        projections.push(match r.below(6) {
            // the very nest again: one expression in several places
            0 | 1 => nest.clone(),
            // a nest the carrier's fold drops
            2 => call(
                "LIST_LENGTH",
                &big(false),
                &[format!(
                    r#"{{"_type":"arrayLit","type":{},"elements":[{}]}}"#,
                    fact(&array_type(), false),
                    value(r, levels)
                )],
            ),
            _ => value(r, levels),
        });
    }
    let filter = match r.below(4) {
        0 => Some(call("EQUAL", &fact(&scalar("BOOLEAN"), true), &[nest.clone(), int(2)])),
        1 => Some(call(
            "EQUAL",
            &fact(&scalar("BOOLEAN"), true),
            &[value(r, levels), int(2)],
        )),
        _ => None,
    };
    let inner = select(&projections, &table(), filter.as_deref());
    if r.below(5) == 0 {
        // the statement under a subselect, a pick over it
        let from = format!(r#"{{"_type":"subselect","inner":{inner},"alias":"t0","outputs":[]}}"#);
        select(&[value(r, levels.min(2))], &from, None)
    } else {
        inner
    }
}

fn asked(dialect: &str, op: &str, args: &str, from: u64) -> Result<String, (String, String)> {
    let spec = format!(r#"{{"dialect":"{dialect}","server":null}}"#);
    with_pick_shared_from(from, || crate::dispatch(&spec, op, args)).map_err(|r| (r.class.to_owned(), r.message))
}

#[test]
fn a_shared_pick_answers_as_the_by_value_pick_on_seeded_nests_at_every_dialect() {
    let mut r = Rng(0x4c49_5445_5049_434b);
    let (mut asked_n, mut answered, mut refused, mut arms) = (0u64, 0u64, 0u64, 0u64);
    let mut by_dialect = std::collections::BTreeMap::<&str, (u64, u64)>::new();
    for case in 0..600u32 {
        let levels = 1 + case % 5;
        let args = format!(r#"{{"query":{}}}"#, statement(&mut r, levels));
        for dialect in DIALECTS {
            for op in ["query.render", "query.renderStatement"] {
                let plain = asked(dialect, op, &args, u64::MAX);
                let shared = asked(dialect, op, &args, 0);
                assert!(
                    plain == shared,
                    "case {case} at {dialect} {op}: every pick shared answers\n{shared:?}\nand none shared\n{plain:?}\nover\n{args}"
                );
                asked_n += 1;
                let at = by_dialect.entry(dialect).or_default();
                match &plain {
                    Ok(text) => {
                        answered += 1;
                        at.0 += 1;
                        arms += text.matches(" WHEN ").count() as u64;
                    }
                    Err(_) => {
                        refused += 1;
                        at.1 += 1;
                    }
                }
            }
        }
    }
    println!(
        "[pick-sharing] {asked_n} calls: {answered} answered ({arms} WHEN arms written), {refused} refused, \
         each the same on both paths; answered/refused by dialect: {by_dialect:?}"
    );
    // the nests are answered where a dialect writes the pick, so the test compares texts (H2, which has no list, refuses
    // a read of a cast channel at a literal position: "... reached a dialect without a list encoding", on both paths)
    for d in ["H2", "Postgres", "SQLite", "MariaDb", "MySql", "BigQuery"] {
        let (a, x) = by_dialect[d];
        assert!(a >= 800, "{d}: {a} answered, {x} refused");
    }
    assert!(arms > 100_000, "{arms} WHEN arms written in all");
}
