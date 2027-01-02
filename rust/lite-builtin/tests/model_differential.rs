// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The model differential (docs/rust-port/PHASE3.md, slice 1b, 2026-11-12): every model text of the front oracle's
//! question set (`LITE_MODEL_QUESTIONS`, rust/oracles/front/questions.jsonl.zst decompressed), at every dialect it is
//! asked at (`["pmcd", dialect]`), through this crate's door (`door::parse`: rust/lite-front's parser, then
//! lite-model's door), its answer's canonical text (`canonical::form`) hashed and compared with the hash Java's door
//! gave the same ask (`LITE_MODEL_ANSWERS`, rust/oracles/model/answers.tsv: `ModelAnswers`' output, frozen before the
//! Java goes -- one line per ask, `dialect TAB hash TAB A|E`, in the questions file's order; rust/oracles/model/
//! MANIFEST.tsv). Since stage G (2026-12-21, the owner's ruling 64) the oracle is MAIN'S Java's door over main's own
//! parser, and the asks where this door answers otherwise -- the Rust parser's refusals, an error on both sides, the
//! front oracle's listed pmcd rows -- are THE LISTED DIFFERENCES (`LITE_MODEL_LISTED`, rust/oracles/model/
//! listed-differences.tsv; tests/support/listed.rs is the contract): every ask is identical or listed with exactly
//! Rust's hash, both sides of the same kind (A or E); an unlisted difference, a stale row or a row never met is a
//! defect.
//!
//! Since stage R (the resync with main at e1ec68ff6f, 2027-01-02) two more kinds of ask are held, each by count:
//! - RUN-DEPENDENT asks (`LITE_MODEL_UNSTABLE`, rust/oracles/model/UNSTABLE-2027-01-stageR.tsv): main at the tip gives
//!   a text with a Binding one of several answers, by the JVM it runs in (ModelFromProtocol.java:204: the Binding's
//!   three fields are a `Map.of`, iterated in the JVM's salted order), so the store froze none (its line holds
//!   `NOT-FROZEN:unstable`). Such an ask is not compared with a frozen line: it is SKIPPED, counted against
//!   [`RUN_DEPENDENT`], and held to what the file does record -- Rust answers (the store's kind) with one of the
//!   hashes main was seen to give (lite-model writes the fields in the order declared, one of main's orders). The
//!   file and the store are held to each other both ways: a key the file names whose line is frozen, a
//!   `NOT-FROZEN:unstable` line the file does not name and a row never met are red.
//! - RULED REFUSALS (rulings 71 and 72: a `###Lakehouse` or `###DataProduct` section, an accessor island, a new
//!   `###Connection` kind): the Rust parser refuses the text with the placed wording
//!   (`lite_front::swap_refusal::refusal`: a `ParseException` whose message ends with the one wording naming the
//!   area) where main answers. Such an ask is held by class and count per area ([`REFUSED`]), never by a listed row;
//!   only the placed refusal counts (an `IllegalStateException` of `never_built` carries the area's token and is a
//!   defect like any other difference).
//!
//! identical + listed + run-dependent + refused == total.
//!
//! With `LITE_MODEL_MISMATCHES` naming a directory, each mismatch's Rust text is written there as
//! `<dialect>.<sha>.rust.txt`; Java's is in the archive the MANIFEST names.

use lite_builtin::canonical::model_form;
use lite_front::doors::{Dialect, PARSE_EXCEPTION, on_parse_stack};
use lite_front::sha256::sha256_utf16le;
use lite_front::swap_refusal::{self, Area};
use lite_front::wire;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fs::File;
use std::io::{BufRead, BufReader};

#[path = "support/listed.rs"]
mod listed;

use listed::{Held, Listed};

const SHOWN: usize = 25;

/// The store's line for an ask main answers run-dependently: no hash frozen.
const NOT_FROZEN: &str = "NOT-FROZEN:unstable";

/// How many asks the store holds no frozen answer for: THE STORE'S OWN COUNT (rust/oracles/model/MANIFEST.tsv, the
/// re-freeze on main at e1ec68ff6f: 584 of 87,630), the rows of the unstable file. It moves only with the store.
const RUN_DEPENDENT: usize = 584;

/// The asks held as ruled refusals, per area: the count the store's question set holds of each. No text of the
/// questions frozen at e1ec68ff6f reaches a placed refusal at this door (measured 2027-01-02: every ask outside the
/// run-dependent ones is identical or listed), so each is 0; a count moves only with the store's questions.
const REFUSED: [(Area, usize); 4] = [
    (Area::LakehouseSection, 0),
    (Area::DataProductSection, 0),
    (Area::Accessor, 0),
    (Area::ConnectionKind, 0),
];

/// The area whose placed refusal `form` is: an error of the parser's class whose message ends with the one wording
/// naming the area (`swap_refusal::message`), nothing less.
fn placed_refusal(form: &[u16]) -> Option<Area> {
    let head: Vec<u16> = format!("E\t{PARSE_EXCEPTION}\t").encode_utf16().collect();
    if !form.starts_with(&head) {
        return None;
    }
    REFUSED
        .iter()
        .map(|(area, _)| *area)
        .find(|area| form.ends_with(swap_refusal::message("", *area).units()))
}

/// The unstable file's rows of the store file `answers.tsv`: per ask, the hashes main was seen to give.
fn unstable(path: &str) -> HashMap<listed::Key, Vec<String>> {
    let text = std::fs::read_to_string(path).unwrap_or_else(|e| panic!("the unstable asks {path}: {e}"));
    let mut seen = HashMap::new();
    for l in text.lines().filter(|l| !l.is_empty() && !l.starts_with('#')) {
        let f: Vec<&str> = l.split('\t').collect();
        assert!(
            f.len() == 6 && f[0] == "answers.tsv" && f[1].len() == 64,
            "an unstable row is answers.tsv, text sha, dialect, the hashes seen, cause class, main's source line: {l}"
        );
        let hashes: Vec<String> = f[3].split(' ').map(str::to_owned).collect();
        assert!(
            hashes.len() > 1 && hashes.iter().all(|h| h.len() == 64),
            "an unstable row names the differing hashes seen, more than one: {l}"
        );
        assert!(
            seen.insert((f[1].to_owned(), f[2].to_owned()), hashes).is_none(),
            "named unstable twice: {} {}",
            f[2],
            f[1]
        );
    }
    seen
}

fn env(name: &str) -> String {
    std::env::var(name).unwrap_or_else(|_| panic!("{name} names the file to read"))
}

#[test]
#[ignore = "reads the front oracle's questions and the model oracle (LITE_MODEL_QUESTIONS, LITE_MODEL_ANSWERS): \
            //rust/lite-builtin:model_differential_test runs it"]
fn every_model_text_answers_as_javas_door() {
    on_parse_stack(differential);
}

fn differential() {
    let mut java = BufReader::new(File::open(env("LITE_MODEL_ANSWERS")).unwrap()).lines();
    let dump = std::env::var("LITE_MODEL_MISMATCHES").ok();
    let listed = Listed::read(&env("LITE_MODEL_LISTED"), "answers.tsv", &["answers.tsv"]);
    let unstable = unstable(&env("LITE_MODEL_UNSTABLE"));
    let mut skipped: HashSet<listed::Key> = HashSet::new();
    let mut refused: BTreeMap<&'static str, usize> = REFUSED.iter().map(|(a, _)| (a.name(), 0)).collect();
    let mut met: HashSet<listed::Key> = HashSet::new();
    let mut counts: BTreeMap<String, (usize, usize)> = BTreeMap::new();
    let (mut asked, mut matched) = (0usize, 0usize);
    let mut differ: Vec<String> = Vec::new();
    for line in BufReader::new(File::open(env("LITE_MODEL_QUESTIONS")).unwrap()).lines() {
        let line = line.unwrap();
        let q = wire::parse(&line, 64).unwrap();
        let sha = q.get("sha").and_then(wire::Json::as_string).unwrap();
        let text = q.get("text").and_then(wire::Json::as_units).unwrap();
        for a in q.get("asks").and_then(wire::Json::as_array).unwrap() {
            let pair = a.as_array().unwrap();
            let (door, dialect_name) = (pair[0].as_string().unwrap(), pair[1].as_string().unwrap());
            if door != "pmcd" {
                continue;
            }
            let java_line = java
                .next()
                .unwrap_or_else(|| panic!("Java answered no pmcd {dialect_name} {sha}"))
                .unwrap();
            let f: Vec<&str> = java_line.split('\t').collect();
            assert_eq!(
                f.len(),
                3,
                "a line of the model oracle is dialect, hash, A or E: {java_line}"
            );
            assert_eq!(
                f[0], dialect_name,
                "the model oracle is out of step with the questions at {sha}"
            );
            let dialect = Dialect::from_java(&dialect_name).expect("a dialect");
            let form = model_form(text, dialect);
            let kind = if form.starts_with(&[u16::from(b'E'), u16::from(b'\t')]) {
                "E"
            } else {
                "A"
            };
            let hash = sha256_utf16le(&form);
            asked += 1;
            let c = counts.entry(format!("{dialect_name} {}", f[2])).or_default();
            c.0 += 1;
            let key = (sha.clone(), dialect_name.clone());
            let mut differs = |why: String| {
                differ.push(format!("{dialect_name} {sha} (Java {}, Rust {kind}): {why}", f[2]));
                if let Some(dir) = &dump {
                    std::fs::write(
                        format!("{dir}/{dialect_name}.{sha}.rust.txt"),
                        String::from_utf16_lossy(&form),
                    )
                    .unwrap();
                }
            };
            // a run-dependent ask: no frozen line to compare with; held to the unstable file's own record of it
            match (f[1] == NOT_FROZEN, unstable.get(&key)) {
                (false, None) => {}
                (true, None) => {
                    differs(format!(
                        "the store holds {NOT_FROZEN} and the unstable file does not name the ask"
                    ));
                    continue;
                }
                (false, Some(_)) => {
                    differs("the unstable file names the ask and the store holds a frozen line".to_owned());
                    continue;
                }
                (true, Some(seen)) => {
                    if kind != f[2] {
                        differs("one side answers where the other refuses".to_owned());
                    } else if !seen.contains(&hash) {
                        differs(format!(
                            "run-dependent, and Rust's {hash} is none of the hashes main was seen to give"
                        ));
                    } else {
                        skipped.insert(key);
                    }
                    continue;
                }
            }
            // a ruled refusal: the Rust parser's placed refusal where main answers (or refuses otherwise)
            if let Some(area) = placed_refusal(&form) {
                if f[1] == hash {
                    differs("a placed refusal that is the store's own line".to_owned());
                } else {
                    *refused.get_mut(area.name()).unwrap() += 1;
                }
                continue;
            }
            // a listed ask too is of one kind on both sides: no list row lets one side answer where the other refuses
            let held = if kind == f[2] {
                listed.hold(&key, f[1], &hash)
            } else {
                Err("one side answers where the other refuses".to_owned())
            };
            match held {
                Ok(Held::Identical) => {
                    matched += 1;
                    c.1 += 1;
                }
                Ok(Held::Listed) => {
                    met.insert(key);
                }
                Err(why) => differs(why),
            }
        }
    }
    differ.extend(listed.unmet(&met, |_| true));
    let mut never_met: Vec<String> = unstable
        .keys()
        .filter(|k| !skipped.contains(*k))
        .map(|k| format!("{} {}: an unstable row not skipped as one", k.1, k.0))
        .collect();
    never_met.sort();
    differ.extend(never_met);
    assert!(
        java.next().is_none(),
        "the model oracle holds more lines than the questions' pmcd asks"
    );
    let refused_total: usize = refused.values().sum();
    let by_area: Vec<String> = REFUSED
        .iter()
        .map(|(a, _)| format!("{} {}", a.name(), refused[a.name()]))
        .collect();
    println!(
        "[model-differential] {asked} asks, {matched} identical to Java's door, {} listed (of {} rows), {} differ; \
         {} skipped as run-dependent (of {} named, each one of the hashes main was seen to give), {refused_total} \
         held as ruled refusals ({}); identical + listed + run-dependent + refused == total: {}",
        met.len(),
        listed.len(),
        differ.len(),
        skipped.len(),
        unstable.len(),
        by_area.join(", "),
        matched + met.len() + skipped.len() + refused_total == asked
    );
    for (k, (n, m)) in &counts {
        println!("[model-differential]   {k}: {m} of {n}");
    }
    for d in differ.iter().take(SHOWN) {
        println!("[model-differential]   differs: {d}");
    }
    assert!(
        differ.is_empty(),
        "{} of {asked} model answers are neither Java's door's nor listed as they answer",
        differ.len()
    );
    assert_eq!(
        (skipped.len(), unstable.len()),
        (RUN_DEPENDENT, RUN_DEPENDENT),
        "the run-dependent asks are the store's own count"
    );
    for (area, pinned) in REFUSED {
        assert_eq!(
            refused[area.name()],
            pinned,
            "the asks held as ruled refusals [{}] are the count pinned for the area",
            area.name()
        );
    }
    assert_eq!(matched + met.len() + skipped.len() + refused_total, asked);
}
