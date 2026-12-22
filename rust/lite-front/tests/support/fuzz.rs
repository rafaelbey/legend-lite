// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The seeded mutation test's engine (stage G, G5 item 4; docs/rust-port/PARSER_FUZZ.md), shared by
//! `tests/front_fuzz.rs` (lite-front's doors) and `rust/lite-ffi/tests/ffi_fuzz.rs` (the exports): the front oracle's
//! texts (`LITE_FRONT_QUESTIONS`), each mutated a fixed number of times, and a fixed list of texts of its own (empty,
//! blank, huge literals, deep nestings). WHAT IS ASKED is a function of [`SEED`], the size and the oracle alone: a
//! case's generator is seeded by the case's index, never by a clock, a thread or the order the cases run in.
//!
//! The cases run in CHILD PROCESSES (this test binary, run again with `LITE_FUZZ_CHILD`), because a stack overflow
//! aborts its process and a hang never returns: neither can be caught in the process it happens in. A child announces
//! each case and each door before it asks; the parent holds every announcement to a time bound, and on a child's death
//! or silence names the case and the door, then starts another child after that case. A panic is caught around the
//! door (`catch_unwind`) and reported the same way. The test fails on any of the three.
//!
//! Knobs (none changes what a case asks): `LITE_FUZZ_SIZE` = `lane` (default) or `full`; `LITE_FUZZ_JOBS`, the child
//! processes (default: the machine's parallelism, at most 8); `LITE_FUZZ_BOUND_SECS`, the time bound per door answer
//! (default 300); `LITE_FUZZ_DUMP`, a directory a failing case's text is written to; `LITE_FUZZ_ONLY`, one case's
//! index, asked in this process with each door printed; `LITE_FUZZ_UPTO`, a number of cases to stop at (a look at the
//! first ones, not a run of the size); `LITE_FUZZ_LIST`, to print the fixed texts' names and ask nothing.

use lite_front::lexer::tokenize;
use lite_front::wire;
use std::io::{BufRead, BufReader, Read, Write};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::process::{Command, Stdio};
use std::sync::mpsc;
use std::time::{Duration, Instant};

/// The seed of every run ("LITEG5", item 4).
pub const SEED: u64 = 0x4C49_5445_4735_0004;
/// Mutations of each oracle text at the lane size, and at the full size.
pub const LANE_ROUNDS: usize = 1;
pub const FULL_ROUNDS: usize = 16;
/// Phase 2's uncommitted run (docs/rust-port/PHASE2.md): the full size asks at least as many door answers.
pub const PHASE2_DOOR_ANSWERS: u64 = 1_530_080;
/// The nesting depths of the fixed shapes: the lane's, and those the full size adds.
/// 100,000 is past the parser's limit (`lite_front::stack::LIMIT`, 65,536 levels) on every shape that nests.
pub const LANE_DEPTHS: &[usize] = &[200, 5_000, 50_000, 100_000];
pub const FULL_DEPTHS: &[usize] = &[300_000, 1_000_000];
/// The longest text a mutation makes, and the longest nesting of the fixed shapes, in UTF-16 units.
pub const MAX_UNITS: usize = 4_000_000;
/// The chains the parser reads in a loop, asked longer than [`MAX_UNITS`] allows (main's Java answers them at any
/// length, and so must the port: docs/rust-port/PARSER_FUZZ.md): their names in [`SHAPES`], and the links asked at the
/// lane size and at the full size.
pub const LONG_CHAINS: &[&str] = &["lt chain", "dot chain"];
pub const LANE_CHAIN: usize = 1_000_000;
/// 5,000,000 links of `<1` are a 10 MB text whose records are more than 2^31 bytes of JSON: the doors answer it, and
/// the C boundary -- the JVM's hand-off -- refuses it as too large for its caller (`lite_front::codec::TOO_LARGE`).
pub const FULL_CHAIN: usize = 5_000_000;
/// The mutation kinds ([`mutate`]).
pub const KINDS: usize = 17;

/// splitmix64.
pub struct Rng(u64);

impl Rng {
    pub fn of(seed: u64, a: u64, b: u64) -> Rng {
        let mut r = Rng(seed ^ a.wrapping_mul(0x9E37_79B9_7F4A_7C15) ^ b.wrapping_mul(0xC2B2_AE3D_27D4_EB4F));
        r.next();
        r
    }

    #[allow(clippy::should_implement_trait)]
    pub fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    /// A number below `n` (0 when `n` is 0).
    pub fn below(&mut self, n: usize) -> usize {
        if n == 0 { 0 } else { (self.next() % n as u64) as usize }
    }

    pub fn pick<'a, T>(&mut self, of: &'a [T]) -> &'a T {
        &of[self.below(of.len())]
    }
}

/// FNV-1a, 64 bits.
pub fn fnv(bytes: impl IntoIterator<Item = u8>) -> u64 {
    let mut h = 0xCBF2_9CE4_8422_2325u64;
    for b in bytes {
        h = (h ^ u64::from(b)).wrapping_mul(0x0000_0100_0000_01B3);
    }
    h
}

pub fn fnv_units(units: &[u16]) -> u64 {
    fnv(units.iter().flat_map(|u| u.to_le_bytes()))
}

pub fn u(s: &str) -> Vec<u16> {
    s.encode_utf16().collect()
}

/// One oracle text and the asks the oracle makes of it (door, dialect's Java name).
pub struct Source {
    pub units: Vec<u16>,
    pub asks: Vec<(String, String)>,
}

/// The front oracle's questions, in the file's order.
pub fn corpus() -> Vec<Source> {
    let path = std::env::var("LITE_FRONT_QUESTIONS").expect("LITE_FRONT_QUESTIONS names the front oracle's questions");
    let mut out = Vec::new();
    for line in BufReader::new(std::fs::File::open(&path).unwrap_or_else(|e| panic!("{path}: {e}"))).lines() {
        let q = wire::parse(&line.unwrap(), 64).unwrap();
        let units = q.get("text").and_then(wire::Json::as_units).unwrap().to_vec();
        let asks = q
            .get("asks")
            .and_then(wire::Json::as_array)
            .unwrap()
            .iter()
            .map(|a| {
                let pair = a.as_array().unwrap();
                (pair[0].as_string().unwrap(), pair[1].as_string().unwrap())
            })
            .collect();
        out.push(Source { units, asks });
    }
    out
}

/// One input: a text and the doors it is asked at.
pub struct Case {
    pub index: usize,
    /// What made the text: the oracle text's index and the mutation, or the fixed text's name.
    pub what: String,
    pub text: Vec<u16>,
    /// (door, dialect): the oracle's asks of the text mutated; every door at every dialect for a fixed text.
    pub asks: Vec<(String, String)>,
    /// A nesting: asked on a small stack too, where a recursion the floor does not hold overflows at a small depth.
    pub nested: bool,
}

pub const DIALECTS: [&str; 3] = ["LEGEND_ENGINE", "LEGEND_LITE", "LEGEND_PLATFORM"];

fn every_ask() -> Vec<(String, String)> {
    let mut asks = Vec::new();
    for door in ["spec", "lambda", "block", "pmcd"] {
        for dialect in DIALECTS {
            asks.push((door.to_owned(), dialect.to_owned()));
        }
    }
    asks
}

/// The units a mutation inserts: every bracket and operator, the quotes, blanks, controls, NUL, the edges of the
/// BMP, a BOM, and lone surrogates of both halves.
const UNITS: &[u16] = &[
    0x28, 0x29, 0x5B, 0x5D, 0x7B, 0x7D, 0x3C, 0x3E, 0x7C, 0x23, 0x24, 0x25, 0x27, 0x22, 0x5C, 0x2F, 0x2A, 0x2D, 0x2B,
    0x2E, 0x2C, 0x3B, 0x3A, 0x7E, 0x5E, 0x40, 0x21, 0x26, 0x3D, 0x3F, 0x5F, 0x20, 0x0A, 0x0D, 0x09, 0x30, 0x39, 0x61,
    0x5A, 0x00, 0x01, 0x7F, 0xA0, 0xE9, 0x2028, 0x3042, 0xFEFF, 0xFFFD, 0xFFFE, 0xFFFF, 0xD800, 0xDBFF, 0xDC00, 0xDFFF,
    0xD83D,
];

/// The words a mutation inserts: section headers, island openers and closers, comment marks, escapes, literals at
/// their edges.
const WORDS: &[&str] = &[
    "###",
    "###Pure\n",
    "###Mapping\n",
    "###Relational\n",
    "###Connection\n",
    "###Runtime\n",
    "###Service\n",
    "###Diagram\n",
    "###Toy\n",
    "###Nope\n",
    "#>{",
    "}#",
    "#{",
    "#/",
    "#Q{",
    "#Cypher{",
    "#SQL{",
    "#TDS",
    "#",
    "->",
    "::",
    "..",
    "'''",
    "/*",
    "*/",
    "//",
    "\\u",
    "\\'",
    "\\",
    "%2020-01-01",
    "%2020-01-01T25:61:61.9999999999+9999",
    "1e999999999",
    "9223372036854775808",
    "-9223372036854775809",
    "0.0000000000000000000000000000000000001",
    "<<",
    ">>",
    "|",
    "let ",
    "import ",
    "Class ",
    "function ",
    "Enum ",
    "Mapping ",
    "Database ",
    "^",
    "@",
    "$$",
    "[*]",
    "[1..*]",
    "[9999999999]",
    "~",
    "=>",
    "\u{1F600}",
    "\r",
    "\u{0}",
];

/// The openers a flood repeats.
const OPENERS: &[&str] = &[
    "(",
    "[",
    "{",
    "<",
    "|",
    "{|",
    "!",
    "-",
    "^A(a=",
    "f(",
    "#>{",
    "#{",
    "x->",
    "$x.",
    "@",
    "~",
    "::",
    "/*",
    "'",
    "[1, ",
    "{x|",
    "let x = ",
    "if(",
    "Class a::A { p: ",
    "List<",
    "%",
    "<<",
    "(x|",
];

fn at_token_boundary(units: &[u16], rng: &mut Rng) -> usize {
    let ts = tokenize(units);
    if ts.count() == 0 {
        rng.below(units.len() + 1)
    } else {
        ts.start(rng.below(ts.count()))
    }
}

fn splice(units: &[u16], from: usize, to: usize, with: &[u16]) -> Vec<u16> {
    let mut out = Vec::with_capacity(units.len() - (to - from) + with.len());
    out.extend_from_slice(&units[..from]);
    out.extend_from_slice(with);
    out.extend_from_slice(&units[to..]);
    out
}

fn repeat(units: &[u16], n: usize) -> Vec<u16> {
    let mut out = Vec::with_capacity(units.len() * n);
    for _ in 0..n {
        out.extend_from_slice(units);
    }
    out
}

type Pairs = Vec<(usize, usize)>;

/// The bracket pairs of a text's tokens, by token index: each opener with its closer, in opener order.
fn bracket_pairs(units: &[u16]) -> (Pairs, Pairs) {
    let ts = tokenize(units);
    let mut open: Vec<(usize, u16)> = Vec::new();
    let mut pairs: Pairs = Vec::new();
    for i in 0..ts.count() {
        let t = ts.text(i);
        if t.len() != 1 {
            continue;
        }
        match t[0] {
            0x28 | 0x5B | 0x7B => open.push((i, t[0])),
            c @ (0x29 | 0x5D | 0x7D) => {
                let wants = match c {
                    0x29 => 0x28,
                    0x5D => 0x5B,
                    _ => 0x7B,
                };
                if let Some(opener) = open.pop_if(|o| o.1 == wants) {
                    pairs.push((opener.0, i));
                }
            }
            _ => {}
        }
    }
    pairs.sort_unstable();
    let spans = (0..ts.count()).map(|i| (ts.start(i), ts.end(i))).collect();
    (pairs, spans)
}

/// One basic mutation of `units` (kinds 0 to 9), its name.
fn basic(kind: usize, units: &mut Vec<u16>, rng: &mut Rng) -> String {
    let n = units.len();
    match kind {
        0 => {
            // delete 1 to 8 units, wherever they fall (a surrogate pair may be split)
            let at = rng.below(n);
            let len = (1 + rng.below(8)).min(n - at.min(n));
            units.drain(at..at + len);
            format!("delete {len} units at {at}")
        }
        1 => {
            let at = rng.below(n + 1);
            let unit = *rng.pick(UNITS);
            units.insert(at, unit);
            format!("insert U+{unit:04X} at {at}")
        }
        2 => {
            let at = rng.below(n + 1);
            let word = *rng.pick(WORDS);
            *units = splice(units, at, at, &u(word));
            format!("insert {word:?} at {at}")
        }
        3 => {
            if n < 2 {
                return "swap (too short)".to_owned();
            }
            let (a, b) = (rng.below(n), rng.below(n));
            units.swap(a, b);
            format!("swap units {a} and {b}")
        }
        4 => {
            let at = rng.below(n);
            let len = (1 + rng.below(64)).min(n - at.min(n));
            let times = 1 + rng.below(4);
            let copy = repeat(&units[at..at + len], times);
            *units = splice(units, at, at, &copy);
            format!("duplicate {len} units at {at} x{times}")
        }
        5 => {
            let at = rng.below(n + 1);
            units.truncate(at);
            format!("truncate at {at}")
        }
        6 => {
            if n == 0 {
                return "replace (empty)".to_owned();
            }
            let at = rng.below(n);
            let unit = *rng.pick(UNITS);
            units[at] = unit;
            format!("replace unit {at} by U+{unit:04X}")
        }
        7..=9 => {
            let ts = tokenize(units);
            let count = ts.count();
            if count < 2 {
                return "token mutation (under 2 tokens)".to_owned();
            }
            let i = rng.below(count);
            let (s, e) = (ts.start(i), ts.end(i));
            let j = rng.below(count);
            let (s2, e2) = (ts.start(j), ts.end(j));
            drop(ts);
            match kind {
                7 => {
                    units.drain(s..e);
                    format!("delete token {i}")
                }
                8 => {
                    let copy = units[s..e].to_vec();
                    *units = splice(units, s, s, &copy);
                    format!("duplicate token {i}")
                }
                _ => {
                    if e <= s2 {
                        let (a, b) = (units[s..e].to_vec(), units[s2..e2].to_vec());
                        *units = splice(units, s2, e2, &a);
                        *units = splice(units, s, e, &b);
                    } else if e2 <= s {
                        let (a, b) = (units[s..e].to_vec(), units[s2..e2].to_vec());
                        *units = splice(units, s, e, &b);
                        *units = splice(units, s2, e2, &a);
                    }
                    format!("swap tokens {i} and {j}")
                }
            }
        }
        _ => unreachable!("a basic kind is 0 to 9"),
    }
}

/// A huge literal: its name and its units.
fn huge(rng: &mut Rng) -> (String, Vec<u16>) {
    let n = *rng.pick(&[40usize, 5_000, 200_000]);
    let which = rng.below(10);
    let text = match which {
        0 => "7".repeat(n),
        1 => format!("0.{}", "3".repeat(n)),
        2 => format!("1e{}", "9".repeat(n.min(5_000))),
        3 => format!("'{}'", "a".repeat(n)),
        4 => format!("'{}", "b".repeat(n)),
        5 => "c".repeat(n),
        6 => format!("'{}'", "\\'".repeat(n / 2)),
        7 => format!("%{}", "1".repeat(n)),
        8 => format!("'{}'", "\\u00e9\\n\\\\".repeat(n / 10)),
        _ => format!("{}.{}", "1".repeat(n), "0".repeat(n)),
    };
    (format!("huge literal {which} of {n}"), u(&text))
}

/// Case `round` of oracle text `t`: the mutation's name, the text, and whether it is a nesting.
pub fn mutate(corpus: &[Source], t: usize, round: usize, seed: u64) -> (String, Vec<u16>, bool) {
    let mut rng = Rng::of(seed, t as u64, round as u64);
    let kind = (t + round * 5) % KINDS;
    let mut units = corpus[t].units.clone();
    let (what, nested) = match kind {
        0..=9 => (basic(kind, &mut units, &mut rng), false),
        10 => {
            // a token run of another text in place of a token run of this one
            let other = &corpus[rng.below(corpus.len())].units;
            let (ts, to) = (tokenize(&units), tokenize(other));
            if ts.count() == 0 || to.count() == 0 {
                ("token splice (no tokens)".to_owned(), false)
            } else {
                let (i, j) = (rng.below(ts.count()), rng.below(to.count()));
                let (i2, j2) = (
                    (i + rng.below(8)).min(ts.count() - 1),
                    (j + rng.below(8)).min(to.count() - 1),
                );
                let run = other[to.start(j)..to.end(j2)].to_vec();
                let (from, till) = (ts.start(i), ts.end(i2));
                drop(ts);
                units = splice(&units, from, till, &run);
                (
                    format!("tokens {i}..={i2} replaced by another text's {j}..={j2}"),
                    false,
                )
            }
        }
        11 => {
            // this text's head and another text's tail, cut at token starts
            let other = &corpus[rng.below(corpus.len())].units;
            let (a, b) = (at_token_boundary(&units, &mut rng), at_token_boundary(other, &mut rng));
            units.truncate(a);
            units.extend_from_slice(&other[b..]);
            (format!("head to {a}, then another text from {b}"), false)
        }
        12 => {
            // a pump: between an outer and an inner bracket pair, the text around the inner pair repeated, so
            // whatever the grammar nests there is nested `times` deep
            let (pairs, spans) = bracket_pairs(&units);
            if pairs.is_empty() {
                ("pump (no bracket pair)".to_owned(), true)
            } else {
                let outer = pairs[rng.below(pairs.len())];
                let inner: Vec<&(usize, usize)> = pairs.iter().filter(|p| p.0 > outer.0 && p.1 < outer.1).collect();
                let inner = if inner.is_empty() {
                    outer
                } else {
                    *inner[rng.below(inner.len())]
                };
                let (o1, c1, o2, c2) = (spans[outer.0].0, spans[outer.1].1, spans[inner.0].0, spans[inner.1].1);
                let (head, tail) = if inner == outer {
                    // one pair alone: its own brackets
                    (
                        units[o1..spans[outer.0].1].to_vec(),
                        units[spans[outer.1].0..c1].to_vec(),
                    )
                } else {
                    (units[o1..o2].to_vec(), units[c2..c1].to_vec())
                };
                let (core_from, core_to) = if inner == outer {
                    (spans[outer.0].1, spans[outer.1].0)
                } else {
                    (o2, c2)
                };
                let per = (head.len() + tail.len()).max(1);
                let times = (*rng.pick(&[2usize, 16, 256, 4_000, 20_000])).min((MAX_UNITS / 4 / per).max(2));
                let mut out = units[..o1].to_vec();
                out.extend(repeat(&head, times));
                out.extend_from_slice(&units[core_from..core_to]);
                out.extend(repeat(&tail, times));
                out.extend_from_slice(&units[c1..]);
                units = out;
                (format!("pump x{times} of token pairs {outer:?} around {inner:?}"), true)
            }
        }
        13 => {
            // a flood: an opener repeated at a token's start, nothing closing it
            let at = at_token_boundary(&units, &mut rng);
            let opener = *rng.pick(OPENERS);
            let times = *rng.pick(&[16usize, 1_000, 20_000, 200_000]);
            let times = times.min(MAX_UNITS / 4 / opener.len());
            units = splice(&units, at, at, &repeat(&u(opener), times));
            (format!("flood of {opener:?} x{times} at {at}"), true)
        }
        14 => {
            let (name, literal) = huge(&mut rng);
            let ts = tokenize(&units);
            let (from, to) = if ts.count() == 0 {
                (0, 0)
            } else {
                let i = rng.below(ts.count());
                (ts.start(i), ts.end(i))
            };
            drop(ts);
            units = splice(&units, from, to, &literal);
            (format!("{name} in place of units {from}..{to}"), false)
        }
        15 => {
            // whole characters: an astral one inserted, or one half of a pair the text holds removed
            let pair = units
                .windows(2)
                .position(|w| (0xD800..0xDC00).contains(&w[0]) && (0xDC00..0xE000).contains(&w[1]));
            match pair {
                Some(at) if rng.below(2) == 0 => {
                    let half = rng.below(2);
                    units.remove(at + half);
                    (format!("half {half} of the surrogate pair at {at} removed"), false)
                }
                _ => {
                    let at = rng.below(units.len() + 1);
                    units = splice(&units, at, at, &[0xD83D, 0xDE00]);
                    (format!("U+1F600 inserted at {at}"), false)
                }
            }
        }
        _ => {
            // two to four basic mutations, one after the other
            let steps = 2 + rng.below(3);
            let mut names = Vec::new();
            for _ in 0..steps {
                let kind = rng.below(10);
                names.push(basic(kind, &mut units, &mut rng));
            }
            (names.join("; "), false)
        }
    };
    units.truncate(MAX_UNITS);
    (
        format!("oracle text {t}, round {round}, kind {kind}: {what}"),
        units,
        nested,
    )
}

/// A nesting shape: its name, what opens a level, the innermost text, what closes a level, and a text around it all
/// (`@` where the nesting goes). Every shape is asked at every depth of the size.
const SHAPES: &[(&str, &str, &str, &str, &str)] = &[
    ("paren", "(", "1", ")", "@"),
    ("paren open", "(", "1", "", "@"),
    ("bracket", "[", "1", "]", "@"),
    ("brace lambda", "{|", "1", "}", "@"),
    ("pipe lambda", "x|", "1", "", "@"),
    ("paren lambda", "(x|", "1", ")", "@"),
    ("not", "!", "true", "", "@"),
    ("minus", "-", "1", "", "@"),
    ("call", "f(", "1", ")", "@"),
    ("if", "if(true, |1, |", "2", ")", "@"),
    ("new", "^A(a=", "1", ")", "@"),
    ("let", "let x = ", "1", "", "@"),
    ("collection list", "[1, ", "2", "]", "@"),
    ("arrow chain", "", "1", "->f()", "@"),
    ("arrow lambda chain", "", "$x", "->filter(y|$y.a == 1)", "@"),
    ("dot chain", "", "$x", ".b", "@"),
    ("call dot chain", "", "$x", ".b()", "@"),
    ("index chain", "", "$x", "[0]", "@"),
    ("plus chain", "", "1", "+1", "@"),
    ("times chain", "", "1", "*1", "@"),
    ("minus chain", "", "1", "-1", "@"),
    ("eq chain", "", "1", "==1", "@"),
    ("lt chain", "", "1", "<1", "@"),
    ("and chain", "", "true", "&&true", "@"),
    ("or chain", "", "true", "||false", "@"),
    ("statement chain", "", "1", ";1", "@"),
    ("comma chain", "", "f(1", ",1", "@)"),
    ("path chain", "", "a", "::a", "@"),
    ("cast generics", "List<", "String", ">", "$x->cast(@@)"),
    ("graph fetch", "a{", "b", "}", "#{A{@}}#"),
    ("path literal", "", "#/A", "/b", "@#"),
    ("island in island", "#>{", "a.b", "}#", "@"),
    ("column spec", "~[", "a", "]", "@"),
    ("string concat", "", "'a'", "+'a'", "@"),
    ("comment", "/*", "1", "*/", "@"),
    ("line comments", "//x\n", "1", "", "@"),
    ("quotes", "'", "", "'", "@"),
    (
        "class body parens",
        "(",
        "1",
        ")",
        "Class a::A { p: String[1]; }\nfunction a::f(): Any[*] { @ }",
    ),
    (
        "class property generics",
        "List<",
        "String",
        ">",
        "Class a::A { p: @[1]; }",
    ),
    (
        "class constraint",
        "(",
        "true",
        ")",
        "Class a::A [ @ ] { p: String[1]; }",
    ),
    (
        "class derived",
        "!",
        "true",
        "",
        "Class a::A { p() { @ }: Boolean[1]; }",
    ),
    ("class braces", "{", "", "}", "Class a::A @"),
    ("class supers", "", "B", ", B", "Class a::A extends @ { }"),
    ("class properties", "", "", "p: String[1];\n", "Class a::A { @ }"),
    ("enum values", "", "A", ", A", "Enum a::E { @ }"),
    ("stereotypes", "<<", "a.b", ">>", "Class @ a::A { }"),
    ("tagged values", "", "a.b = 'c'", ", a.b = 'c'", "Class {@} a::A { }"),
    (
        "function params",
        "",
        "a: String[1]",
        ", a: String[1]",
        "function a::f(@): Any[*] { 1 }",
    ),
    (
        "function type",
        "{String[1]->",
        "String[1]",
        "}",
        "function a::f(a: @[1]): Any[*] { 1 }",
    ),
    ("elements", "", "", "Class a::A { }\n", "@"),
    ("sections", "", "", "###Pure\n", "@"),
    ("imports", "", "", "import a::b::*;\n", "@Class a::A { }"),
    (
        "mapping parens",
        "(",
        "1",
        ")",
        "###Mapping\nMapping a::M ( a::A: Pure { ~src a::B\n p: @ } )",
    ),
    (
        "mapping includes",
        "",
        "",
        "include a::M;\n",
        "###Mapping\nMapping a::M ( @ )",
    ),
    (
        "mapping embedded",
        "p ( ",
        "q: [d]T.c",
        " )",
        "###Mapping\nMapping a::M ( a::A: Relational { @ } )",
    ),
    (
        "mapping join chain",
        "",
        "[d]@J",
        " > @J",
        "###Mapping\nMapping a::M ( a::A: Relational { p: @ | T.c } )",
    ),
    (
        "relational join parens",
        "(",
        "T.a = U.a",
        ")",
        "###Relational\nDatabase a::D ( Table T (a INT) Table U (a INT) Join J(@) )",
    ),
    (
        "relational filter and",
        "",
        "T.a = 1",
        " and T.a = 1",
        "###Relational\nDatabase a::D ( Table T (a INT) Filter F(@) )",
    ),
    (
        "relational function",
        "f(",
        "T.a",
        ")",
        "###Relational\nDatabase a::D ( Table T (a INT) Filter F(@ = 1) )",
    ),
    (
        "relational schemas",
        "",
        "",
        "Schema S ( Table T (a INT) )\n",
        "###Relational\nDatabase a::D ( @ )",
    ),
    (
        "relational columns",
        "",
        "a INT",
        ", a INT",
        "###Relational\nDatabase a::D ( Table T (@) )",
    ),
    (
        "relational view",
        "(",
        "T.a",
        ")",
        "###Relational\nDatabase a::D ( Table T (a INT) View V ( a: @ ) )",
    ),
    (
        "connection braces",
        "{",
        "",
        "}",
        "###Connection\nRelationalDatabaseConnection a::C @",
    ),
    (
        "runtime mappings",
        "",
        "a::M",
        ", a::M",
        "###Runtime\nRuntime a::R { mappings: [@]; }",
    ),
    (
        "data json",
        "[",
        "1",
        "]",
        "###Data\nData a::D { ExternalFormat #{ contentType: 'application/json'; data: '@'; }# }",
    ),
    ("service braces", "{", "", "}", "###Service\nService a::S @"),
    ("diagram braces", "{", "", "}", "###Diagram\nDiagram a::D @"),
    ("toy section", "", "", "Toy a::T;\n", "###Toy\n@"),
    ("unknown section", "(", "", ")", "###Nope\n@"),
    ("cypher list", "[", "1", "]", "#Cypher{USE g::Graph RETURN @}#"),
    ("cypher parens", "(", "1", ")", "#Cypher{USE g::Graph RETURN @}#"),
    ("cypher map", "{a: ", "1", "}", "#Cypher{USE g::Graph RETURN @}#"),
    ("sql parens", "(", "1", ")", "#SQL{SELECT @}#"),
    ("tds rows", "", "a\n1", "\n1", "#TDS\n@#"),
    ("date digits", "", "%2020", "-01", "@"),
    ("multiplicity", "", "$x->cast(@String", "[1]", "@)"),
    // the readers that call themselves in the grammars the shapes above do not nest (G5 round 3: each measured against
    // main's Java beside the others, docs/rust-port/parser-fuzz/capacity.tsv)
    (
        "relational comparison chain",
        "",
        "T.a = 1",
        " = T.a",
        "###Relational\nDatabase a::D ( Table T (a INT) Filter F(@) )",
    ),
    (
        "relational is null chain",
        "",
        "T.a",
        " is null",
        "###Relational\nDatabase a::D ( Table T (a INT) Filter F(@) )",
    ),
    ("doc strings", "'''d''' ", "", "", "@Class a::A { }"),
    (
        "doc strings in a mapping section",
        "'''d''' ",
        "",
        "",
        "###Mapping\n@Mapping a::M ( )",
    ),
    (
        "service group",
        "ServiceGroup g ( path: '/a'; ",
        "",
        ")",
        "###ServiceStore\nServiceStore a::S ( @ )",
    ),
    (
        "elasticsearch nested",
        "p: Nested { properties: [ ",
        "q: Keyword",
        " ]; }",
        "###Elasticsearch\nElasticsearch7Cluster a::S { indices: [ i: { properties: [ @ ]; } ]; }",
    ),
    (
        "data quality tree",
        "p{",
        "q",
        "}",
        "###DataQualityValidation\nDataQualityValidation a::C { context: fromMappingAndRuntime(a::M, a::R); validationTree: $[ a::P{ @ } ]$; }",
    ),
    (
        "persistence entries",
        "persister: Streaming { ",
        "",
        "}",
        "###Persistence\nPersistence a::P { doc: 'd'; trigger: Manual; service: a::S; @ }",
    ),
    (
        "mongo json object",
        "{\"a\": ",
        "1",
        "}",
        "###MongoDB\nDatabase a::S ( Collection c ( jsonSchema: @; ) )",
    ),
    (
        "mongo json array",
        "[",
        "1",
        "]",
        "###MongoDB\nDatabase a::S ( Collection c ( jsonSchema: {\"a\": @}; ) )",
    ),
    (
        "aws sts role",
        "STSAssumeRole { roleArn: 'r'; roleSessionName: 's'; awsCredentials: ",
        "Default { }",
        " }",
        "###Connection\nMongoDBConnection a::C { database: db; store: a::S; serverURLs: [localhost:27017]; \
         authentication: # GCPWIFWithAWSIdP { serviceAccountEmail: 'a@b.com'; idP: AWSIdP { accountId: 'a'; \
         region: 'r'; role: 'o'; awsCredentials: @ } workload: GCPWorkload { projectNumber: 'p'; providerId: 'q'; poolId: 'l'; } }#; }",
    ),
    ("gql selection", "a { ", "b", " }", "#GQL{ query Q { @ } }#"),
    ("gql list type", "[", "String", "]", "#GQL{ type Foo { n: @ } }#"),
    ("gql list value", "[", "1", "]", "#GQL{ query Q { a(x: @) } }#"),
    ("gql object value", "{a: ", "1", "}", "#GQL{ query Q { a(x: @) } }#"),
];

/// The fixed texts no oracle text makes: empty and blank texts, texts of one odd unit, huge literals, and each shape
/// of [`SHAPES`] at each depth of the size.
pub fn fixed(full: bool) -> Vec<(String, Vec<u16>, bool)> {
    let mut out: Vec<(String, Vec<u16>, bool)> = Vec::new();
    let plain: &[(&str, &str)] = &[
        ("empty", ""),
        ("one space", " "),
        ("one line break", "\n"),
        ("blanks", " \t\r\n \u{a0}\u{feff}\u{2028}\u{3000}\u{85}"),
        ("carriage returns", "\r\r\r"),
        ("a NUL", "\u{0}"),
        ("NULs", "\u{0}\u{0}\u{0}1\u{0}"),
        ("a BOM", "\u{feff}"),
        ("a BOM and a class", "\u{feff}Class a::A { }"),
        ("a line comment", "//"),
        ("an open comment", "/*"),
        ("a comment", "/* */"),
        ("a header", "###Pure"),
        ("hashes", "###"),
        ("a header and blanks", "###Pure\n \n\t"),
        ("an open string", "'"),
        ("an open island", "#>{"),
        ("an island closer", "}#"),
        ("a backslash", "\\"),
        ("a dollar", "$"),
        ("a percent", "%"),
        ("U+FFFF", "\u{ffff}"),
        ("an astral character", "\u{1F600}"),
    ];
    for (name, text) in plain {
        out.push(((*name).to_owned(), u(text), false));
    }
    for (name, units) in [
        ("a lone high surrogate", vec![0xD800u16]),
        ("a lone low surrogate", vec![0xDC00]),
        ("surrogates reversed", vec![0xDC00, 0xD800]),
        ("a string with a lone surrogate", vec![0x27, 0xD83D, 0x27]),
        ("a name with a lone surrogate", vec![0x61, 0xDE00, 0x3A, 0x3A, 0x62]),
    ] {
        out.push((name.to_owned(), units, false));
    }
    for n in [100_000usize, 2_000_000] {
        if n > 100_000 && !full {
            continue;
        }
        for (name, unit) in [("spaces", " "), ("line breaks", "\n"), ("tabs and returns", "\t\r")] {
            out.push((format!("{n} {name}"), u(&unit.repeat(n / unit.len())), false));
        }
    }
    let sizes: &[usize] = if full {
        &[40, 5_000, 200_000, 2_000_000]
    } else {
        &[40, 5_000, 200_000]
    };
    for &n in sizes {
        let literals: Vec<(&str, String)> = vec![
            ("digits", "7".repeat(n)),
            ("a negative integer", format!("-{}", "7".repeat(n))),
            ("a fraction", format!("0.{}", "3".repeat(n))),
            ("a decimal", format!("{}.{}D", "1".repeat(n), "0".repeat(n))),
            ("an exponent", format!("1e{}", "9".repeat(n))),
            ("a float of digits", format!("{}.5e10", "8".repeat(n))),
            ("a string", format!("'{}'", "a".repeat(n))),
            ("an open string", format!("'{}", "b".repeat(n))),
            ("a string of escapes", format!("'{}'", "\\'".repeat(n / 2))),
            ("a string of unicode escapes", format!("'{}'", "\\u00e9".repeat(n / 6))),
            (
                "a string of astral characters",
                format!("'{}'", "\u{1F600}".repeat(n / 2)),
            ),
            ("a name", "c".repeat(n)),
            ("a quoted name", format!("a::'{}'", "d".repeat(n))),
            ("a variable", format!("${}", "e".repeat(n))),
            ("a date", format!("%{}", "1".repeat(n))),
            (
                "a date with a long fraction",
                format!("%2020-01-01T00:00:00.{}", "1".repeat(n)),
            ),
            ("a class named long", format!("Class a::{} {{ }}", "f".repeat(n))),
            (
                "a multiplicity",
                format!("Class a::A {{ p: String[{}]; }}", "9".repeat(n)),
            ),
            (
                "a tagged value",
                format!("Class {{a.b = '{}'}} a::A {{ }}", "g".repeat(n)),
            ),
            ("a doc comment", format!("/*{}*/1", "h".repeat(n))),
            ("an island's text", format!("#>{{{}}}#", "i".repeat(n))),
            ("a column name", format!("~{}", "j".repeat(n))),
            (
                "a relational column type",
                format!(
                    "###Relational\nDatabase a::D ( Table T (a VARCHAR({})) )",
                    "9".repeat(n)
                ),
            ),
        ];
        for (name, text) in literals {
            out.push((format!("{name} of {n}"), u(&text), false));
        }
    }
    let depths: Vec<usize> = LANE_DEPTHS
        .iter()
        .chain(if full { FULL_DEPTHS } else { &[] })
        .copied()
        .collect();
    for &(name, open, core, close, around) in SHAPES {
        let mut depths = depths.clone();
        if LONG_CHAINS.contains(&name) {
            depths.push(if full { FULL_CHAIN } else { LANE_CHAIN });
        }
        for depth in depths {
            // a text of the size's longest (the long chains apart): 2,000,000 levels of a two-unit shape
            if (open.len() + close.len()) * depth > MAX_UNITS && !LONG_CHAINS.contains(&name) {
                continue;
            }
            let nest = format!("{}{core}{}", open.repeat(depth), close.repeat(depth));
            out.push((format!("{name} x{depth}"), u(&around.replace('@', &nest)), true));
        }
    }
    out
}

/// What a size asks: the oracle and the fixed texts, and how each case's index names its text.
pub struct Plan {
    pub full: bool,
    pub rounds: usize,
    pub corpus: Vec<Source>,
    pub fixed: Vec<(String, Vec<u16>, bool)>,
}

impl Plan {
    pub fn load() -> Plan {
        let full = match std::env::var("LITE_FUZZ_SIZE").as_deref() {
            Ok("full") => true,
            Ok("lane") | Err(_) => false,
            Ok(other) => panic!("LITE_FUZZ_SIZE is {other}, not lane or full"),
        };
        Plan {
            full,
            rounds: if full { FULL_ROUNDS } else { LANE_ROUNDS },
            corpus: corpus(),
            fixed: fixed(full),
        }
    }

    /// The cases asked: all of them, or with `LITE_FUZZ_UPTO` (for a look at the first ones: not a run of the size)
    /// those below it.
    pub fn cases(&self) -> usize {
        let all = self.fixed.len() + self.corpus.len() * self.rounds;
        match std::env::var("LITE_FUZZ_UPTO") {
            Ok(n) => all.min(n.parse().expect("LITE_FUZZ_UPTO is a number of cases")),
            Err(_) => all,
        }
    }

    /// Case `index`: the fixed texts first, then round 0 of every oracle text, round 1 of every one, and so on.
    pub fn case(&self, index: usize) -> Case {
        if index < self.fixed.len() {
            let (what, text, nested) = &self.fixed[index];
            return Case {
                index,
                what: format!("fixed text: {what}"),
                text: text.clone(),
                asks: every_ask(),
                nested: *nested,
            };
        }
        let k = index - self.fixed.len();
        let (round, t) = (k / self.corpus.len(), k % self.corpus.len());
        let (what, text, nested) = mutate(&self.corpus, t, round, SEED);
        Case {
            index,
            what,
            text,
            asks: self.corpus[t].asks.clone(),
            nested,
        }
    }
}

/// The hash a door's refusal has when it is the stack's (`lite_front::stack::SPENT`: the text nests deeper than the
/// parser's stack holds; placed at the text's start): counted apart.
pub const SPENT_HASH: u64 = 0x5350_454E_5421_0001;

/// What a door answered.
pub enum Out {
    /// The door's answer: its hash.
    Answer(u64),
    /// The door's refusal of the text (an error of the parser's): its hash.
    Refusal(u64),
    /// The door's refusal of a text nested past the parser's limit (`lite_front::stack::TOO_DEEP`, placed): its hash.
    Limit(u64),
    /// The C boundary's refusal of a text whose answer is larger than the host takes (`lite_front::codec::TOO_LARGE`,
    /// placed at the text's start): its hash.
    TooLarge(u64),
    /// The boundary's refusal of a call that is no call (an argument that is no text): its hash.
    Boundary(u64),
    /// What must not happen (a panic caught by an export, an answer that is none of the door's): why.
    Fail(String),
}

/// One case's tally, kept by the child.
pub struct Rec {
    index: usize,
    trace: bool,
    doors: u64,
    answers: u64,
    refusals: u64,
    boundary: u64,
    fails: u64,
    /// the refusals that are the stack's, and those of them on the small stack
    spent: u64,
    spent_small: u64,
    /// the refusals at the parser's limit
    limit: u64,
    /// the refusals of an answer too large for the host
    too_large: u64,
    hash: u64,
}

fn say(line: &str) {
    let mut out = std::io::stdout().lock();
    let _ = writeln!(out, "{line}");
    let _ = out.flush();
}

impl Rec {
    /// One door asked: announced, then called with a panic caught, then tallied.
    pub fn door(&mut self, label: &str, call: impl FnOnce() -> Out) {
        say(&format!("@@d {} {label}", self.index));
        let started = Instant::now();
        let out = catch_unwind(AssertUnwindSafe(call)).unwrap_or_else(|payload| {
            let message = payload
                .downcast_ref::<&str>()
                .map(|s| (*s).to_owned())
                .or_else(|| payload.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "a panic with no message".to_owned());
            Out::Fail(format!("PANIC {message}"))
        });
        self.doors += 1;
        let (tag, hash) = match out {
            Out::Answer(h) => {
                self.answers += 1;
                ('A', h)
            }
            Out::Refusal(h) => {
                self.refusals += 1;
                self.spent += u64::from(h == SPENT_HASH);
                self.spent_small += u64::from(h == SPENT_HASH && label.starts_with("small-stack "));
                ('E', h)
            }
            Out::Limit(h) => {
                self.refusals += 1;
                self.limit += 1;
                ('E', h)
            }
            Out::TooLarge(h) => {
                self.refusals += 1;
                self.too_large += 1;
                ('E', h)
            }
            Out::Boundary(h) => {
                self.boundary += 1;
                ('B', h)
            }
            Out::Fail(why) => {
                self.fails += 1;
                say(&format!(
                    "@@p {} {label}\t{}",
                    self.index,
                    why.replace(['\n', '\r'], " ")
                ));
                ('F', 0)
            }
        };
        let folded = fnv(label
            .bytes()
            .chain([tag as u8])
            .chain(hash.to_le_bytes())
            .chain((self.index as u64).to_le_bytes()));
        self.hash = self.hash.wrapping_add(folded);
        if self.trace {
            say(&format!("     {label}: {tag} {hash:016x} in {:?}", started.elapsed()));
        }
    }
}

fn ask_case(plan: &Plan, index: usize, trace: bool, ask: &(dyn Fn(&Case, &mut Rec) + Sync)) -> (Rec, usize) {
    let case = plan.case(index);
    say(&format!("@@c {index}"));
    if trace {
        say(&format!("     {} ({} units)", case.what, case.text.len()));
    }
    let mut rec = Rec {
        index,
        trace,
        doors: 0,
        answers: 0,
        refusals: 0,
        boundary: 0,
        fails: 0,
        spent: 0,
        spent_small: 0,
        limit: 0,
        too_large: 0,
        hash: fnv_units(&case.text),
    };
    ask(&case, &mut rec);
    (rec, case.text.len())
}

/// A child's run: the cases `c >= from` with `c % jobs == job`, each announced and tallied on stdout.
fn child(spec: &str, ask: &(dyn Fn(&Case, &mut Rec) + Sync)) {
    let f: Vec<usize> = spec
        .split('/')
        .map(|p| p.parse().expect("LITE_FUZZ_CHILD is job/jobs/from"))
        .collect();
    let (job, jobs, from) = (f[0], f[1], f[2]);
    let plan = Plan::load();
    say(&format!("@@ready {}", plan.cases()));
    for index in (from..plan.cases()).filter(|c| c % jobs == job) {
        let started = Instant::now();
        let (rec, units) = ask_case(&plan, index, false, ask);
        say(&format!(
            "@@r {index} {} {} {} {} {} {:016x} {units} {} {} {} {} {}",
            rec.doors,
            rec.answers,
            rec.refusals,
            rec.boundary,
            rec.fails,
            rec.hash,
            started.elapsed().as_millis(),
            rec.spent,
            rec.spent_small,
            rec.limit,
            rec.too_large
        ));
    }
    say("@@done");
}

#[derive(Default)]
struct Totals {
    cases: u64,
    units: u64,
    doors: u64,
    answers: u64,
    refusals: u64,
    boundary: u64,
    /// the refusals that are the stack's, those of them on the small stack, and the refusals at the parser's limit
    spent: u64,
    spent_small: u64,
    limit: u64,
    /// the refusals of an answer too large for the host
    too_large: u64,
    hash: u64,
    failures: Vec<(usize, String)>,
    /// the slowest cases (milliseconds, index): printed, never judged (the time bound judges)
    slowest: Vec<(u64, usize)>,
}

/// One job's children, supervised: every announcement held to the time bound; a child that dies or goes silent names
/// its case and door, and another child takes the cases after it.
fn supervise(test: &str, job: usize, jobs: usize, bound: Duration) -> Totals {
    let mut totals = Totals::default();
    let mut from = 0usize;
    loop {
        let mut child = Command::new(std::env::current_exe().expect("the test binary's path"))
            .args(["--ignored", "--exact", test, "--nocapture", "--test-threads=1"])
            .env("LITE_FUZZ_CHILD", format!("{job}/{jobs}/{from}"))
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .spawn()
            .expect("the test binary runs again as a child");
        let (lines, inbox) = mpsc::channel::<String>();
        let stdout = child.stdout.take().unwrap();
        let reader = std::thread::spawn(move || {
            for line in BufReader::new(stdout).lines().map_while(Result::ok) {
                if line.starts_with("@@") && lines.send(line).is_err() {
                    break;
                }
            }
        });
        let mut stderr = child.stderr.take().unwrap();
        let errors = std::thread::spawn(move || {
            let mut bytes = Vec::new();
            let _ = stderr.read_to_end(&mut bytes);
            let text = String::from_utf8_lossy(&bytes).into_owned();
            let tail: Vec<&str> = text.lines().rev().take(6).collect();
            tail.into_iter().rev().collect::<Vec<_>>().join(" | ")
        });
        let (mut last_case, mut last_door, mut done, mut silent) = (None::<usize>, String::new(), false, false);
        loop {
            match inbox.recv_timeout(bound) {
                Ok(line) => {
                    let f: Vec<&str> = line.splitn(3, ' ').collect();
                    match f[0] {
                        "@@c" => {
                            last_case = f[1].parse().ok();
                            last_door = "(before its first door)".to_owned();
                        }
                        "@@d" => last_door = f.get(2).copied().unwrap_or("").to_owned(),
                        "@@p" => {
                            let index = f[1].parse().unwrap_or(usize::MAX);
                            totals
                                .failures
                                .push((index, f.get(2).copied().unwrap_or("").to_owned()));
                        }
                        "@@r" => {
                            let n: Vec<&str> = line.split(' ').collect();
                            let num = |i: usize| n[i].parse::<u64>().unwrap();
                            totals.cases += 1;
                            totals.doors += num(2);
                            totals.answers += num(3);
                            totals.refusals += num(4);
                            totals.boundary += num(5);
                            totals.hash = totals.hash.wrapping_add(u64::from_str_radix(n[7], 16).unwrap());
                            totals.units += num(8);
                            totals.spent += num(10);
                            totals.spent_small += num(11);
                            totals.limit += num(12);
                            totals.too_large += num(13);
                            totals.slowest.push((num(9), num(1) as usize));
                            totals.slowest.sort_unstable_by(|a, b| b.cmp(a));
                            totals.slowest.truncate(8);
                            last_door = "(after its last door)".to_owned();
                        }
                        "@@done" => done = true,
                        _ => {}
                    }
                }
                Err(mpsc::RecvTimeoutError::Timeout) => {
                    silent = true;
                    let _ = child.kill();
                    break;
                }
                Err(mpsc::RecvTimeoutError::Disconnected) => break,
            }
        }
        let status = child.wait().expect("the child is waited for");
        let _ = reader.join();
        let stderr_tail = errors.join().unwrap_or_default();
        if done && status.success() {
            return totals;
        }
        let Some(case) = last_case else {
            totals.failures.push((
                usize::MAX,
                format!("a child of job {job} failed before its first case: {status}; {stderr_tail}"),
            ));
            return totals;
        };
        let why = if silent {
            format!("HANG no answer within {} s at door {last_door}", bound.as_secs())
        } else {
            format!("ABORT the process died ({status}) at door {last_door}: {stderr_tail}")
        };
        totals.failures.push((case, why));
        from = case + 1;
    }
}

/// The test: as a child, its share of the cases; with `LITE_FUZZ_ONLY`, one case, traced; else the parent, which runs
/// the children, prints the numbers and fails on any panic, abort or hang.
pub fn run(name: &str, test: &str, ask: &(dyn Fn(&Case, &mut Rec) + Sync)) {
    if let Ok(spec) = std::env::var("LITE_FUZZ_CHILD") {
        child(&spec, ask);
        return;
    }
    let plan = Plan::load();
    if std::env::var("LITE_FUZZ_LIST").is_ok() {
        for (index, (what, text, nested)) in plan.fixed.iter().enumerate() {
            println!(
                "[{name}] fixed {index}\t{what}\t{} units\tsmall stack too: {nested}",
                text.len()
            );
        }
        return;
    }
    if let Ok(only) = std::env::var("LITE_FUZZ_ONLY") {
        let index: usize = only.parse().expect("LITE_FUZZ_ONLY is a case's index");
        let (rec, units) = ask_case(&plan, index, true, ask);
        println!(
            "[{name}] case {index}: {units} units, {} door answers, {} failures",
            rec.doors, rec.fails
        );
        assert_eq!(rec.fails, 0, "case {index} failed");
        return;
    }
    let jobs: usize = std::env::var("LITE_FUZZ_JOBS")
        .ok()
        .map(|j| j.parse().expect("LITE_FUZZ_JOBS is a number"))
        .unwrap_or_else(|| std::thread::available_parallelism().map_or(4, |n| n.get()).min(8));
    let bound = Duration::from_secs(
        std::env::var("LITE_FUZZ_BOUND_SECS")
            .ok()
            .map(|s| s.parse().expect("LITE_FUZZ_BOUND_SECS is a number"))
            .unwrap_or(300),
    );
    let started = Instant::now();
    let per_job: Vec<Totals> = std::thread::scope(|scope| {
        let handles: Vec<_> = (0..jobs)
            .map(|job| scope.spawn(move || supervise(test, job, jobs, bound)))
            .collect();
        handles
            .into_iter()
            .map(|h| h.join().expect("a supervisor ends"))
            .collect()
    });
    let mut all = Totals::default();
    for t in per_job {
        all.cases += t.cases;
        all.units += t.units;
        all.doors += t.doors;
        all.answers += t.answers;
        all.refusals += t.refusals;
        all.boundary += t.boundary;
        all.spent += t.spent;
        all.spent_small += t.spent_small;
        all.limit += t.limit;
        all.too_large += t.too_large;
        all.hash = all.hash.wrapping_add(t.hash);
        all.failures.extend(t.failures);
        all.slowest.extend(t.slowest);
    }
    all.slowest.sort_unstable_by(|a, b| b.cmp(a));
    for (millis, index) in all.slowest.iter().take(8) {
        let case = plan.case(*index);
        println!(
            "[{name}]   slowest: {millis} ms, case {index} ({}; {} units)",
            case.what,
            case.text.len()
        );
    }
    all.failures.sort();
    let count = |tag: &str| all.failures.iter().filter(|f| f.1.starts_with(tag)).count();
    let (panics, aborts, hangs) = (count("PANIC"), count("ABORT"), count("HANG"));
    let size = if plan.full { "full" } else { "lane" };
    println!(
        "[{name}] seed {SEED:#018x}, size {size}: {} oracle texts x {} mutations + {} fixed texts = {} inputs ({} UTF-16 units)",
        plan.corpus.len(),
        plan.rounds,
        plan.fixed.len(),
        plan.cases(),
        all.units
    );
    println!(
        "[{name}] {} door answers: {} answers, {} refusals of the text ({} of them at the parser's limit, placed; {} the stack's, placed at the text's start, {} of those on the small stack; {} of an answer too large for the host, placed at the text's start), {} refusals at the boundary",
        all.doors, all.answers, all.refusals, all.limit, all.spent, all.spent_small, all.too_large, all.boundary
    );
    println!(
        "[{name}] panics {panics}, aborts (stack overflows) {aborts}, hangs {hangs}, other failures {}; digest {:016x}; {} inputs answered whole; {:.1} s on {jobs} jobs",
        all.failures.len() - panics - aborts - hangs,
        all.hash,
        all.cases,
        started.elapsed().as_secs_f64()
    );
    let dump = std::env::var("LITE_FUZZ_DUMP").ok();
    for (index, why) in all.failures.iter().take(40) {
        if *index == usize::MAX {
            println!("[{name}]   {why}");
            continue;
        }
        let case = plan.case(*index);
        println!(
            "[{name}]   case {index} ({}; {} units): {why}",
            case.what,
            case.text.len()
        );
        if let Some(dir) = &dump {
            let bytes: Vec<u8> = case.text.iter().flat_map(|u| u.to_le_bytes()).collect();
            std::fs::write(format!("{dir}/case-{index}.utf16le"), bytes).unwrap();
        }
    }
    assert!(
        all.failures.is_empty(),
        "{name}: {panics} panics, {aborts} aborts, {hangs} hangs, {} failures in all (LITE_FUZZ_ONLY=<case> asks one again)",
        all.failures.len()
    );
    assert_eq!(
        all.cases as usize,
        plan.cases(),
        "{name}: every input was answered whole"
    );
    if plan.full {
        assert!(
            all.doors >= PHASE2_DOOR_ANSWERS,
            "{name}: the full size asks {} door answers, under phase 2's {PHASE2_DOOR_ANSWERS}",
            all.doors
        );
    }
}
