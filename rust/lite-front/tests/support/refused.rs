// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE CLASS `refused-under-the-swap` (stage R, step R3; the owner's rulings 71 and 72; PLAN.md section 3b): the
//! questions of the suite's set that hold a construct of an area the Rust parser refuses while the swap stands -- a
//! `###Lakehouse` or `###DataProduct` section, a `#P{...}#` / `#I{...}#` accessor, a new `###Connection` kind (the
//! database types and specs `Deephaven`, `Kafka`, `Files`, `Simulated`, `Iceberg`, the auth `PreSharedKey`). Main
//! answers them (or refuses further on, inside the construct); Rust refuses AT the construct with the placed wording
//! of `lite_front::swap_refusal`. They are neither identical nor a deliberate difference: they are HELD BY CLASS AND
//! COUNT.
//!
//! `LITE_FRONT_SUITE_REFUSED` names the list (rust/lite-front/tests/suite-refused-under-the-swap.tsv): one row per
//! ask -- door, dialect (`-` at an engine-JSON door), the text's sha, the AREA, then Rust's refusal exactly (class,
//! line, column, the SHA-256 of its message's UTF-16 units) and main's kind (`A`: main answers; `E`: main refuses
//! too). `LITE_FRONT_SUITE_REFUSED_PINS` names the pinned counts (suite-refused-under-the-swap-pins.tsv): door, area,
//! count. A differential holds, for each ask of the list ([`Refused::held`]):
//!   - Rust's form is exactly the row's refusal, and its message carries the area's token, byte for byte;
//!   - the question's TEXT reads the area's construct at the refusal's line and column (the area is the text's, not
//!     only Rust's word for it);
//!   - main's kind is the row's;
//!
//! and, for its door: every row was asked, no row is also a deliberate difference, the count per area equals the pin,
//! and identical + listed + held == total. A refusal token on an ask the list does not name is a difference like any
//! other. The saved set holds no such question: its class is empty ([`Refused::none`]).
//!
//! With `LITE_FRONT_REFUSED_CANDIDATES` naming a directory, a differential writes there, as `suite-<door>.tsv`, a row
//! in the list's shape for every ask that is neither identical nor a deliberate difference and whose Rust answer bears a
//! token: how the list is re-measured when the store moves (sort the files together; the pins are their counts).

use crate::deliberate::{Deliberate, Expected, is_the_new_answer};
use lite_front::sha256::sha256_utf16le;
use std::collections::BTreeMap;

/// The refused areas' tokens (`lite_front::swap_refusal`'s, spelled here on their own: the pin is byte-exact).
pub const AREAS: [&str; 4] = [
    "lakehouse-section",
    "dataproduct-section",
    "accessor",
    "connection-kind",
];

/// A held ask: its area, Rust's refusal, main's kind.
pub struct Row {
    pub area: String,
    pub expected: Expected,
    pub main: String,
}

type Key = (String, String, String);

pub struct Refused {
    rows: BTreeMap<Key, Row>,
    pins: BTreeMap<(String, String), usize>,
}

/// What a differential counted at its door: per area, the asks held.
#[derive(Default)]
pub struct Tally {
    by_area: BTreeMap<String, usize>,
    main_answers: usize,
    candidates: Vec<String>,
}

fn lines(variable: &str) -> Vec<Vec<String>> {
    let path = std::env::var(variable).unwrap_or_else(|_| panic!("{variable} names the file to read"));
    std::fs::read_to_string(&path)
        .unwrap_or_else(|e| panic!("{path}: {e}"))
        .lines()
        .filter(|l| !l.is_empty() && !l.starts_with('#'))
        .map(|l| l.split('\t').map(str::to_owned).collect())
        .collect()
}

/// The token a refusal of `area` carries.
fn token(area: &str) -> String {
    format!("refused under the swap [{area}]")
}

/// The area whose token `message` carries, if it carries one.
fn area_of(message: &str) -> Option<&'static str> {
    AREAS.into_iter().find(|a| message.contains(&token(a)))
}

/// The text's units from `line`:`column` (1-based, a line ending at `\n`, `\r\n` or a lone `\r`).
fn from_place(text: &[u16], line: usize, column: usize) -> &[u16] {
    let (cr, lf) = (u16::from(b'\r'), u16::from(b'\n'));
    let (mut at, mut current) = (0usize, 1usize);
    while current < line && at < text.len() {
        if text[at] == lf {
            current += 1;
        } else if text[at] == cr {
            current += 1;
            if text.get(at + 1) == Some(&lf) {
                at += 1;
            }
        }
        at += 1;
    }
    if current != line {
        return &[];
    }
    text.get(at + column.saturating_sub(1)..).unwrap_or(&[])
}

fn reads(units: &[u16], word: &str) -> bool {
    let w: Vec<u16> = word.encode_utf16().collect();
    units.len() >= w.len() && units[..w.len()] == w[..]
}

/// Whether `text` reads the construct of `area` at `line`:`column`: the section's name right after its `###`, an
/// accessor's opening, a refused connection kind's word.
fn construct_at(area: &str, text: &[u16], line: usize, column: usize) -> bool {
    let here = from_place(text, line, column);
    match area {
        "lakehouse-section" | "dataproduct-section" => {
            let name = if area == "lakehouse-section" {
                "Lakehouse"
            } else {
                "DataProduct"
            };
            // the refusal stands at the section's name: the three units before it are its `###`
            let before = text.len() - here.len();
            reads(here, name) && before >= 3 && reads(&text[before - 3..], "###")
        }
        "accessor" => reads(here, "#P{") || reads(here, "#I{"),
        "connection-kind" => ["Deephaven", "Kafka", "Files", "Simulated", "Iceberg", "PreSharedKey"]
            .into_iter()
            .any(|k| reads(here, k)),
        _ => false,
    }
}

impl Refused {
    /// The saved set's class: empty.
    pub fn none() -> Refused {
        Refused {
            rows: BTreeMap::new(),
            pins: BTreeMap::new(),
        }
    }

    /// The suite's class (`LITE_FRONT_SUITE_REFUSED`, `LITE_FRONT_SUITE_REFUSED_PINS`), or the saved set's empty one.
    pub fn load(suite: bool, deliberate: &Deliberate) -> Refused {
        if !suite {
            return Refused::none();
        }
        let mut rows = BTreeMap::new();
        for r in lines("LITE_FRONT_SUITE_REFUSED") {
            assert_eq!(
                r.len(),
                9,
                "door, dialect, sha, area, class, line, column, message sha, main's kind: {r:?}"
            );
            assert!(AREAS.contains(&r[3].as_str()), "no refused area {:?}: {r:?}", r[3]);
            assert!(r[8] == "A" || r[8] == "E", "main's kind is A or E: {r:?}");
            assert!(
                deliberate.expected(&r[0], &r[1], &r[2]).is_none(),
                "held as refused and a deliberate difference at once: {r:?}"
            );
            let row = Row {
                area: r[3].clone(),
                expected: Expected {
                    class: r[4].clone(),
                    line: r[5].clone(),
                    column: r[6].clone(),
                    message_sha: r[7].clone(),
                },
                main: r[8].clone(),
            };
            assert!(
                rows.insert((r[0].clone(), r[1].clone(), r[2].clone()), row).is_none(),
                "held twice: {r:?}"
            );
        }
        let mut pins = BTreeMap::new();
        for r in lines("LITE_FRONT_SUITE_REFUSED_PINS") {
            assert_eq!(r.len(), 3, "door, area, count: {r:?}");
            assert!(AREAS.contains(&r[1].as_str()), "no refused area {:?}: {r:?}", r[1]);
            let n: usize = r[2].parse().unwrap_or_else(|_| panic!("a count: {r:?}"));
            assert!(
                pins.insert((r[0].clone(), r[1].clone()), n).is_none(),
                "pinned twice: {r:?}"
            );
        }
        Refused { rows, pins }
    }

    pub fn row(&self, door: &str, dialect: &str, sha: &str) -> Option<&Row> {
        self.rows.get(&(door.to_owned(), dialect.to_owned(), sha.to_owned()))
    }

    /// How many asks the list names at `door`.
    pub fn listed(&self, door: &str) -> usize {
        self.rows.keys().filter(|k| k.0 == door).count()
    }

    /// The pinned count per area at `door` (an area with no pin holds none).
    pub fn pins(&self, door: &str) -> BTreeMap<String, usize> {
        self.pins
            .iter()
            .filter(|((d, _), n)| d == door && **n > 0)
            .map(|((_, a), n)| (a.clone(), *n))
            .collect()
    }

    /// Whether the ask is held as its row says: each of `forms` (a door's one form, or an engine door's two) exactly
    /// the row's refusal with its area's token, the text reading the area's construct at the refusal's place, main's
    /// kind the row's, and no form identical to main's frozen answer (`identical`).
    pub fn held(row: &Row, forms: &[&[u16]], text: &[u16], main_kind: &str, identical: bool) -> Result<(), String> {
        if identical {
            return Err("held as refused, yet identical to main's frozen answer".to_owned());
        }
        if main_kind != row.main {
            return Err(format!("main's kind is {main_kind}, the list says {}", row.main));
        }
        for form in forms {
            is_the_new_answer(form, &row.expected)?;
            let message = form
                .splitn(5, |&c| c == u16::from(b'\t'))
                .nth(4)
                .map(String::from_utf16_lossy);
            if !message.is_some_and(|m| m.contains(&token(&row.area))) {
                return Err(format!("the refusal does not carry the token of {}", row.area));
            }
        }
        let (line, column) = (
            row.expected.line.parse().unwrap_or(0),
            row.expected.column.parse().unwrap_or(0),
        );
        if !construct_at(&row.area, text, line, column) {
            return Err(format!(
                "the text does not read the construct of {} at {line}:{column}",
                row.area
            ));
        }
        Ok(())
    }
}

impl Tally {
    pub fn count(&mut self, row: &Row) {
        *self.by_area.entry(row.area.clone()).or_default() += 1;
        self.main_answers += usize::from(row.main == "A");
    }

    pub fn total(&self) -> usize {
        self.by_area.values().sum()
    }

    /// `N held as refused under the swap (area n, ...; main answers m of them)`, for a differential's count line.
    pub fn said(&self) -> String {
        let areas: Vec<String> = self.by_area.iter().map(|(a, n)| format!("{a} {n}")).collect();
        if areas.is_empty() {
            return "0 held as refused under the swap".to_owned();
        }
        format!(
            "{} held as refused under the swap ({}; main answers {} of them)",
            self.total(),
            areas.join(", "),
            self.main_answers
        )
    }

    /// Notes a candidate row for an unlisted ask whose Rust answer bears a token (`LITE_FRONT_REFUSED_CANDIDATES`).
    pub fn candidate(&mut self, door: &str, dialect: &str, sha: &str, form: &[u16], main_kind: &str) {
        if std::env::var_os("LITE_FRONT_REFUSED_CANDIDATES").is_none() {
            return;
        }
        let tab = u16::from(b'\t');
        let f: Vec<&[u16]> = form.splitn(5, |&c| c == tab).collect();
        if f.len() != 5 || String::from_utf16_lossy(f[0]) != "E" {
            return;
        }
        let Some(area) = area_of(&String::from_utf16_lossy(f[4])) else {
            return;
        };
        self.candidates.push(format!(
            "{door}\t{dialect}\t{sha}\t{area}\t{}\t{}\t{}\t{}\t{main_kind}",
            String::from_utf16_lossy(f[1]),
            String::from_utf16_lossy(f[2]),
            String::from_utf16_lossy(f[3]),
            sha256_utf16le(f[4])
        ));
    }

    /// Writes the candidates noted as `<directory>/<suite- or saved->door.tsv` (`LITE_FRONT_REFUSED_CANDIDATES`).
    pub fn write_candidates(&self, suite: bool, door: &str) {
        if let Some(dir) = std::env::var_os("LITE_FRONT_REFUSED_CANDIDATES") {
            let mut text = self.candidates.join("\n");
            if !text.is_empty() {
                text.push('\n');
            }
            let set = if suite { "suite" } else { "saved" };
            let path = std::path::Path::new(&dir).join(format!("{set}-{door}.tsv"));
            std::fs::write(&path, text).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
        }
    }

    /// The door's closing assertions: every row of the list was asked, and the count per area is the pin.
    pub fn assert_pins(&self, refused: &Refused, door: &str) {
        assert_eq!(
            self.total(),
            refused.listed(door),
            "{door}: every ask held as refused under the swap was asked"
        );
        assert_eq!(
            self.by_area,
            refused.pins(door),
            "{door}: the asks held as refused under the swap, per area, against the pinned counts"
        );
    }
}

#[test]
fn a_construct_is_read_at_its_line_and_column() {
    let u = |s: &str| s.encode_utf16().collect::<Vec<u16>>();
    let text = u("###Pure\r\nClass a::A {}\r###Lakehouse\nIngest a::I {}\n|#P{a::D.x}#->filter(r|true)");
    assert!(construct_at("lakehouse-section", &text, 3, 4));
    assert!(
        !construct_at("lakehouse-section", &text, 3, 1),
        "the place is the name's, past its ###"
    );
    assert!(!construct_at("dataproduct-section", &text, 3, 4));
    assert!(construct_at("accessor", &text, 5, 2));
    assert!(!construct_at("accessor", &text, 5, 1));
    assert!(
        !construct_at("accessor", &text, 9, 1),
        "a line past the text's end reads nothing"
    );
    assert!(construct_at("connection-kind", &u("type: Iceberg;"), 1, 7));
    assert!(!construct_at("connection-kind", &u("type: H2;"), 1, 7));
    // a `Lakehouse` that no `###` opens is no section
    assert!(!construct_at("lakehouse-section", &u("## Lakehouse"), 1, 4));
}

#[test]
fn a_message_names_its_area_by_the_token_alone() {
    assert_eq!(
        area_of("x: refused under the swap [accessor] (ruling 71)"),
        Some("accessor")
    );
    assert_eq!(area_of("refused under the swap [accessors]"), None);
    assert_eq!(area_of("refused under the swap"), None);
}
