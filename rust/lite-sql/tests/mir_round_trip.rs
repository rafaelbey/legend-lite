// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The golden round trip: every statement the JVM's dialects rendered, as the MirJson Java wrote for it, read into the
//! Rust MIR and written back, byte for byte. The oracles (`LITE_ORACLES`, the files separated by whitespace) are JSON
//! lines of `{dialect, config?, fresh, op, kind, mir, answer}`; `op`'s prefix (`query.`, `ddl.`, `dml.`) names the
//! reader, and an engine-text op's MirJson is a query (`select`, `union`, `with`) or an expression by its tag. An op
//! whose input is a string (`fromEngineText`, the engine-text ops over plan text) holds no MirJson and is skipped. A
//! MirJson text both oracles hold, or several dialects rendered, is read once.
//!
//! A line may also carry an `input` before its `mir` (the merge of main at `4dfbb5b76`, 2026-11-23: the oracle of
//! main's MirJson, each frozen input read and written again by main's Java): then Rust reads the input, and its write
//! is held to `mir`, the text main's Java wrote for it -- where main reads a frozen text otherwise than it was written
//! (a planParam's `byValue` its `declared`, a bound's `Integer` its `Long`).
//!
//! The ops of main's at `4dfbb5b76` that carry inputs of their own (the stage A arms and the suite's dump, 2026-11-24):
//! `csvLoad`'s input is a MIR loadCsv, `sharedRelationsInPlace`'s a MIR query, and `deliver`'s the seam's payload
//! (`{"source", "elements", "boundBefore", "runValues"}`), whose source is MirJson and the rest written as given.
//!
//! The merge of main at `8d6bc27c5` (2026-11-30): the texts main's MirJson no longer reads (a cast's `conform`, a
//! FLOAT_CANON call, a `varSet` source, ...) are refused by Rust too -- `LITE_UNREADABLE` names files of JSON lines
//! `{dialect, op, kind, at, reason, input}`, `input` last, each of which Rust's reader must refuse. The seam's `passed`
//! (the dialect replay's, 2026-11-30) carries a MIR query too; and a query handed to a dialect may hold a tagged value or
//! list in the seam's own form (`tagged`, `taggedList`: MirJson's seam entries, the tagged helper's of 2026-11-30).

use lite_json::{Node, Obj, parse_with_depth, to_compact};
use lite_sql::{
    MAX_DEPTH, read_ddl, read_dml, read_expr, read_query, read_source, write_ddl, write_dml, write_expr, write_query,
    write_source,
};
use std::collections::hash_map::DefaultHasher;
use std::collections::{BTreeMap, HashSet};
use std::hash::{Hash, Hasher};
use std::io::{BufRead, BufReader};

const SHOWN: usize = 20;

#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn every_dumped_statement_round_trips() {
    let paths = std::env::var("LITE_ORACLES")
        .expect("LITE_ORACLES is unset: it names the JVM's oracle files (JSON lines), separated by whitespace");
    let paths: Vec<String> = paths.split_whitespace().map(str::to_owned).collect();
    assert!(!paths.is_empty(), "LITE_ORACLES names no file");
    // the reader and the writer recurse with the tree, which nests thousands deep
    let run = std::thread::Builder::new()
        .stack_size(256 << 20)
        .spawn(move || round_trip_all(&paths))
        .unwrap();
    let Tally {
        lines,
        read,
        repeated,
        strings,
        ops,
        tags,
        failures,
    } = run.join().unwrap();
    assert!(lines > 0, "the oracles hold no MirJson");
    eprintln!(
        "{lines} distinct MirJson texts read back (lines by file: {read:?}; {repeated} repeated, {strings} string \
         inputs skipped); by op: {ops:?}"
    );
    eprintln!("{} tags seen, with their counts: {tags:?}", tags.len());
    assert!(
        failures.is_empty(),
        "{} of {lines} statements did not round-trip; the first {}:\n{}",
        failures.len(),
        failures.len().min(SHOWN),
        failures[..failures.len().min(SHOWN)].join("\n")
    );
}

#[test]
#[ignore = "reads main's unreadable MIR named by LITE_UNREADABLE"]
fn every_unreadable_statement_is_refused() {
    // unset where only the oracles round-trip (the Bazel target sets LITE_ORACLES alone): nothing to hold
    let Ok(paths) = std::env::var("LITE_UNREADABLE") else {
        eprintln!("LITE_UNREADABLE is unset: no unreadable MIR to hold refused");
        return;
    };
    let paths: Vec<String> = paths.split_whitespace().map(str::to_owned).collect();
    let run = std::thread::Builder::new()
        .stack_size(256 << 20)
        .spawn(move || {
            let (mut refused, mut read) = (0usize, Vec::new());
            for path in &paths {
                let file = std::fs::File::open(path).unwrap_or_else(|e| panic!("cannot open {path}: {e}"));
                for (i, line) in BufReader::new(file).lines().enumerate() {
                    let line = line.unwrap_or_else(|e| panic!("{path}:{}: {e}", i + 1));
                    if line.is_empty() {
                        continue;
                    }
                    let doc = parse_with_depth(&line, MAX_DEPTH).unwrap_or_else(|e| panic!("{path}:{}: {e}", i + 1));
                    let doc = doc.as_obj().unwrap();
                    let op = doc.str("op").unwrap().to_owned();
                    let input = doc.get("input").and_then(|n| n.as_obj().ok());
                    match input.map(|o| read_back(&op, o)) {
                        Some(Err(_)) => refused += 1,
                        _ => read.push(format!(
                            "{path}:{}: {op} read: {}",
                            i + 1,
                            doc.str("reason").unwrap_or("?")
                        )),
                    }
                }
            }
            (refused, read)
        })
        .unwrap();
    let (refused, read) = run.join().unwrap();
    eprintln!("{refused} unreadable MirJson texts refused, {} read", read.len());
    assert!(
        read.is_empty(),
        "{} texts main's Java refuses were read by Rust; the first {}:\n{}",
        read.len(),
        read.len().min(SHOWN),
        read[..read.len().min(SHOWN)].join("\n")
    );
}

/// A key no record of main's has.
const NO_KEY: &str = "noSuchKey";

/// NO KEY IS DROPPED (stage R, step R3; the coordinator's call under ruling 72), OVER EVERY KIND OF OBJECT the dumped
/// statements hold: a kind is an object's tag or, of an object with none (a projection, a sort key, a quoting, a
/// frame, ...), the key it is under and its own keys. The first [`HELD_A_KIND`] objects of each kind, in the files'
/// order, are given a key no record has -- first among their keys, then last -- and the statement's reader must
/// refuse each by that key's name. A statement this reader does not read as it stands is not asked.
#[test]
#[ignore = "reads the JVM's oracles named by LITE_ORACLES"]
fn a_key_of_no_record_is_refused_in_every_kind_of_object_the_dumped_statements_hold() {
    const HELD_A_KIND: usize = 3;
    let paths = std::env::var("LITE_ORACLES")
        .expect("LITE_ORACLES is unset: it names the JVM's oracle files (JSON lines), separated by whitespace");
    let paths: Vec<String> = paths.split_whitespace().map(str::to_owned).collect();
    assert!(!paths.is_empty(), "LITE_ORACLES names no file");
    let mut held: BTreeMap<String, usize> = BTreeMap::new();
    let mut seen = HashSet::new();
    let (mut statements, mut asked, mut unread) = (0usize, 0usize, 0usize);
    let mut failures = Vec::new();
    for path in &paths {
        let file = std::fs::File::open(path).unwrap_or_else(|e| panic!("cannot open {path}: {e}"));
        let name = path.rsplit(['/', '\\']).next().unwrap_or(path).to_owned();
        for (i, line) in BufReader::new(file).lines().enumerate() {
            let line = line.unwrap_or_else(|e| panic!("{path}:{}: {e}", i + 1));
            if line.is_empty() || raw_mir(&line).is_some_and(|raw| raw.starts_with('"')) {
                continue;
            }
            if let Some(raw) = raw_input(&line).or_else(|| raw_mir(&line))
                && !seen.insert(text_hash(raw))
            {
                continue;
            }
            let Ok(doc) = parse_with_depth(&line, MAX_DEPTH) else {
                continue;
            };
            let Ok(doc) = doc.as_obj() else { continue };
            let op = doc.str("op").unwrap_or("?").to_owned();
            // what the reader reads: the input where the line has one; of a delivery's payload, its source
            let Some(mut root) = doc.get("input").or_else(|| doc.get("mir")) else {
                continue;
            };
            let mut reader = op.as_str();
            if op.starts_with("deliver") {
                match root.as_obj().ok().and_then(|p| p.get("source")) {
                    Some(source) => (root, reader) = (source, "source"),
                    None => continue,
                }
            }
            statements += 1;
            // the statement's records whose kind is not held yet
            let mut kinds = Vec::new();
            record_kinds(root, None, &mut kinds);
            let mut taken: BTreeMap<&str, usize> = BTreeMap::new();
            let new: Vec<(usize, &String)> = kinds
                .iter()
                .enumerate()
                .filter(|(_, kind)| {
                    let n = taken.entry(kind.as_str()).or_default();
                    *n += 1;
                    held.get(*kind).copied().unwrap_or(0) + *n <= HELD_A_KIND
                })
                .collect();
            if new.is_empty() {
                continue;
            }
            let Ok(obj) = root.as_obj() else { continue };
            if read_as(reader, obj).is_err() {
                unread += 1;
                continue;
            }
            for (at, kind) in new {
                for first in [true, false] {
                    let mutated = with_no_key(root, None, &mut (at as isize), first);
                    asked += 1;
                    match read_as(reader, mutated.as_obj().unwrap()) {
                        Err(e) if e.0.starts_with(&format!("unknown key '{NO_KEY}' of ")) => {}
                        Err(e) => failures.push(format!("{name}:{}: {op}: a {kind}: refused, not by the key: {}", i + 1, e.0)),
                        Ok(()) => failures.push(format!("{name}:{}: {op}: a {kind} was read with the key DROPPED", i + 1)),
                    }
                }
                *held.entry(kind.clone()).or_default() += 1;
            }
        }
    }
    let tagged = held.keys().filter(|k| !k.contains('{')).count();
    println!(
        "[no-key-dropped] {statements} statements walked ({unread} with a kind not held yet are not read as they \
         stand: not asked); {} kinds of object held ({tagged} by tag, {} by the key they are under and their keys), \
         {asked} reads of a statement with a key of no record's, each refused by the key's name but {}",
        held.len(),
        held.len() - tagged,
        failures.len()
    );
    println!("[no-key-dropped] kinds: {}", held.keys().cloned().collect::<Vec<_>>().join(" "));
    for f in failures.iter().take(SHOWN) {
        println!("  {f}");
    }
    assert!(failures.is_empty(), "{} reads dropped a key or refused it otherwise", failures.len());
    // the floor: the frozen statements hold at least these many kinds (measured 2027-01-01 at the pin's stores)
    assert!(tagged >= HELD_TAGS_FLOOR, "{tagged} kinds by tag held: the stores hold fewer kinds than they did");
}

/// The kinds by tag the pin's stores hold at the least ([`a_key_of_no_record_is_refused_in_every_kind_of_object_the_dumped_statements_hold`]).
const HELD_TAGS_FLOOR: usize = 100;

/// Each record of `node`, in order, by its kind; a map's object (`storedTypes`: its keys are columns' names) is none.
fn record_kinds(node: &Node, under: Option<&str>, into: &mut Vec<String>) {
    match node {
        Node::Obj(o) => {
            if under != Some("storedTypes") {
                into.push(match o.get("_type") {
                    Some(Node::Str(tag)) => tag.clone(),
                    _ => {
                        let mut keys: Vec<&str> = o.iter().map(|(k, _)| k).collect();
                        keys.sort_unstable();
                        format!("{}{{{}}}", under.unwrap_or(""), keys.join(","))
                    }
                });
            }
            for (k, v) in o.iter() {
                record_kinds(v, Some(k), into);
            }
        }
        Node::Arr(items) => items.iter().for_each(|v| record_kinds(v, under, into)),
        _ => {}
    }
}

/// `node` with [`NO_KEY`] put in its `at`-th record (in [`record_kinds`]' order), first or last among its keys.
fn with_no_key(node: &Node, under: Option<&str>, at: &mut isize, first: bool) -> Node {
    match node {
        Node::Obj(o) => {
            let here = under != Some("storedTypes") && {
                *at -= 1;
                *at == -1
            };
            let mut out = Obj::new();
            if here && first {
                out.insert(NO_KEY, Node::Null);
            }
            for (k, v) in o.iter() {
                out.insert(k, with_no_key(v, Some(k), at, first));
            }
            if here && !first {
                out.insert(NO_KEY, Node::Bool(true));
            }
            Node::Obj(out)
        }
        Node::Arr(items) => Node::Arr(items.iter().map(|v| with_no_key(v, under, at, first)).collect()),
        other => other.clone(),
    }
}

/// `obj` read by `op`'s reader (a delivery's source by the source's).
fn read_as(op: &str, obj: &Obj) -> Result<(), lite_sql::Error> {
    match op {
        "source" => read_source(obj).map(|_| ()),
        _ => read_back(op, obj).map(|_| ()),
    }
}

/// The MirJson text `obj` read by its op's reader and written back.
fn read_back(op: &str, obj: &Obj) -> Result<Node, lite_sql::Error> {
    match op.split('.').next() {
        Some("query") => read_query(obj).map(|q| write_query(&q)),
        Some("ddl") => read_ddl(obj).map(|d| write_ddl(&d)),
        Some("dml") => read_dml(obj).map(|d| write_dml(&d)),
        // an engine-text op's MirJson: a query, or an expression (a collection splice's parameter)
        Some("engine") => match obj.str("_type")? {
            "select" | "union" | "with" => read_query(obj).map(|q| write_query(&q)),
            _ => read_expr(obj).map(|e| write_expr(&e)),
        },
        // main's ops of their own inputs (4dfbb5b76): a CSV file's load, the shared relations written in place, and a
        // delivery's payload
        Some("csvLoad") => read_dml(obj).map(|d| write_dml(&d)),
        Some("sharedRelationsInPlace") => read_query(obj).map(|q| write_query(&q)),
        // the seam's `passed` (main's AnsiSqlRenderer.passed, stage B's dialect replay): its input a MIR query
        Some("passed") => read_query(obj).map(|q| write_query(&q)),
        Some("deliver") => payload(obj),
        _ => Err(lite_sql::Error(format!("unknown op {op}"))),
    }
}

#[derive(Default)]
struct Tally {
    /// distinct MirJson texts round-tripped
    lines: usize,
    /// lines read, by oracle file
    read: BTreeMap<String, usize>,
    /// lines whose MirJson text an earlier line held
    repeated: usize,
    /// lines whose input is a string, not MirJson
    strings: usize,
    /// statements by op
    ops: BTreeMap<String, usize>,
    /// every `_type` in the trees, with its count
    tags: BTreeMap<String, usize>,
    failures: Vec<String>,
}

fn round_trip_all(paths: &[String]) -> Tally {
    let mut tally = Tally::default();
    let mut seen = HashSet::new();
    for path in paths {
        let file = std::fs::File::open(path).unwrap_or_else(|e| panic!("cannot open {path}: {e}"));
        let name = path.rsplit(['/', '\\']).next().unwrap_or(path).to_owned();
        for (i, line) in BufReader::new(file).lines().enumerate() {
            let line = line.unwrap_or_else(|e| panic!("{path}:{}: {e}", i + 1));
            if line.is_empty() {
                continue;
            }
            *tally.read.entry(name.clone()).or_default() += 1;
            // a string input holds no MirJson
            if raw_mir(&line).is_some_and(|raw| raw.starts_with('"')) {
                tally.strings += 1;
                continue;
            }
            // the text Rust reads: the line's input where it has one
            if let Some(raw) = raw_input(&line).or_else(|| raw_mir(&line))
                && !seen.insert(text_hash(raw))
            {
                tally.repeated += 1;
                continue;
            }
            tally.lines += 1;
            if let Err(why) = round_trip(&line, &mut tally) {
                tally.failures.push(format!("{name}:{}: {why}", i + 1));
            }
        }
    }
    tally
}

/// The MirJson text as the probe wrote it, between `"mir":` and `,"answer":`.
fn raw_mir(line: &str) -> Option<&str> {
    line.find(",\"mir\":")
        .and_then(|start| line.rfind(",\"answer\":").map(|end| &line[start + 7..end]))
}

/// The frozen input a line of main's oracle carries, between `"input":` and `,"mir":`.
fn raw_input(line: &str) -> Option<&str> {
    let start = line.find(",\"input\":")?;
    let end = line.find(",\"mir\":")?;
    (start < end).then(|| &line[start + 9..end])
}

fn text_hash(text: &str) -> (u64, u64) {
    let mut a = DefaultHasher::new();
    let mut b = DefaultHasher::new();
    0xA5u8.hash(&mut b);
    text.hash(&mut a);
    text.hash(&mut b);
    (a.finish(), b.finish())
}

fn count_tags(n: &Node, into: &mut BTreeMap<String, usize>) {
    match n {
        Node::Obj(o) => {
            for (k, v) in o.iter() {
                if let ("_type", Node::Str(t)) = (k, v) {
                    *into.entry(t.clone()).or_default() += 1;
                }
                count_tags(v, into);
            }
        }
        Node::Arr(items) => items.iter().for_each(|v| count_tags(v, into)),
        _ => {}
    }
}

/// `deliver`'s input, the seam's payload: its source read and written by the MIR's codec, every other field as given.
fn payload(p: &Obj) -> Result<Node, lite_sql::Error> {
    let mut out = Obj::new();
    for (k, v) in p.iter() {
        let v = match k {
            "source" => write_source(&read_source(v.as_obj()?)?),
            _ => v.clone(),
        };
        out.insert(k, v);
    }
    Ok(Node::Obj(out))
}

fn round_trip(line: &str, tally: &mut Tally) -> Result<(), String> {
    let doc = parse_with_depth(line, MAX_DEPTH).map_err(|e| format!("unparsable: {e}"))?;
    let doc = doc.as_obj().map_err(|e| e.to_string())?;
    let field = |k: &str| doc.str(k).map(str::to_owned).unwrap_or_else(|_| "?".to_owned());
    let (dialect, op, kind) = (field("dialect"), field("op"), field("kind"));
    let at = format!("{dialect} {op} {kind}");
    let mir = doc.get("mir").ok_or_else(|| format!("{at}: no mir"))?;
    // what Rust reads: the frozen input where the line carries one, else the MirJson itself
    let input = doc.get("input");
    if let Some(input) = input {
        let raw = raw_input(line).ok_or_else(|| format!("{at}: no input text in the line"))?;
        let reread = to_compact(input);
        if reread != raw {
            return Err(format!(
                "{at}: lite-json does not write the input's text back: {}",
                difference(raw, &reread)
            ));
        }
    }
    let read_from = input.unwrap_or(mir);
    *tally.ops.entry(op.clone()).or_default() += 1;
    count_tags(read_from, &mut tally.tags);
    let obj = read_from.as_obj().map_err(|e| format!("{at}: {e}"))?;
    let back = read_back(&op, obj).map_err(|e| format!("{at}: refused: {e}"))?;
    // Java's own bytes: the MirJson text as the probe wrote it, between `"mir":` and `,"answer":` -- so the round
    // trip is held to what Java wrote, not to lite-json's reading of it
    let raw = raw_mir(line).ok_or_else(|| format!("{at}: no MirJson text in the line"))?;
    let reread = to_compact(mir);
    if reread != raw {
        return Err(format!(
            "{at}: lite-json does not write Java's text back: {}",
            difference(raw, &reread)
        ));
    }
    let got = to_compact(&back);
    if raw == got {
        Ok(())
    } else {
        Err(format!("{at}: {}", difference(raw, &got)))
    }
}

/// Where two texts first differ, with the text around it in each.
fn difference(want: &str, got: &str) -> String {
    let at = want
        .bytes()
        .zip(got.bytes())
        .position(|(a, b)| a != b)
        .unwrap_or(want.len().min(got.len()));
    format!(
        "differs at byte {at} (lengths {} and {})\n  java: ...{}...\n  rust: ...{}...",
        want.len(),
        got.len(),
        around(want, at),
        around(got, at)
    )
}

fn around(s: &str, at: usize) -> &str {
    let mut from = at.saturating_sub(80);
    while !s.is_char_boundary(from) {
        from -= 1;
    }
    let mut to = (at + 80).min(s.len());
    while !s.is_char_boundary(to) {
        to += 1;
    }
    &s[from..to]
}
