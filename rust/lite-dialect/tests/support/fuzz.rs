// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The SQL layer's seeded mutation test's engine (stage S, S2 item 4; docs/rust-port/SQL_FUZZ.md), shared by
//! `tests/dialect_fuzz.rs` (the seam natively, `lite_dialect::dispatch`) and
//! `rust/lite-ffi/tests/ffi_dialect_fuzz.rs` (the C export `lite_dialect`). The method is the parser's
//! (`rust/lite-front/tests/support/fuzz.rs`, docs/rust-port/PARSER_FUZZ.md); the input is the layer's own: the
//! MirJson texts of the golden oracles (`LITE_ORACLES`: every dialect, every op they hold), each mutated a fixed
//! number of times at the TREE level and at the TEXT level, and a fixed list of calls of its own (every op at every
//! dialect, the deepest shapes at and past MirJson's limit, wide lists, operand-nesting ladders). The ops named
//! since stage S step S4 ([`OPS_UNTIL_S4`]: the seam's side ops the shadows ask) take their inputs from the ops
//! oracles (`LITE_OPS_ORACLES`: rust/oracles/mir/ops-*.jsonl, main's own answers' args), mutated the same way, and
//! their cases are numbered after every other case.
//!
//! WHAT IS ASKED is a function of [`SEED`], the size and the oracles alone: a case's generator is seeded by the case's
//! index, never by a clock, a thread or the order the cases run in. The oracles are 7 GB of text, so no process holds
//! them: each reads them through once for the POOL (what a tree mutation grafts and the grammar it learned: which tags
//! stand in which slot, which strings a key holds) and the lane's selection, and once more for its own cases.
//!
//! The cases run in CHILD PROCESSES (this test binary, run again with `LITE_FUZZ_CHILD`), because a stack overflow
//! aborts its process and a hang never returns. A child announces each case and each call before it asks; the parent
//! holds every announcement to a time bound and the child to a memory bound, and on a child's death, silence or
//! size names the case and the call, then starts another child after that case. A panic is caught around the call and reported the same way.
//!
//! THE TEST'S OWN BOUNDS. The seam writes texts that grow faster than their input by design -- a call written with
//! an operand twice doubles at each nesting, MariaDB's GREATEST of n operands is n COALESCEs of n -- and no bound of
//! the seam's stops such a text before it is written, so a mutation that multiplies a node a thousand times can ask
//! for a text no call can write. Such an input is not asked whole: an operand ladder stops at the first answer over
//! [`LADDER_BYTES`], and a multiplied input (the pump, the widening) is asked with 2, 3, 4 and 5 copies first
//! ([`PILOTS`]) and whole only where those answers grow to at most [`PILOT_BYTES`] ([`grown_to`]). What was left
//! out is counted and printed by what multiplied; a call that is asked and does not answer within the time bound is
//! a hang, whatever its text.
//!
//! Knobs (none changes what a case asks): `LITE_FUZZ_SIZE` = `lane` (default) or `full`; `LITE_FUZZ_JOBS`, the child
//! processes (default: the machine's parallelism, at most 8); `LITE_FUZZ_BOUND_SECS`, the time bound per call
//! (default [`BOUND_SECS`]); `LITE_FUZZ_DUMP`, a directory a failing case's calls are written to; `LITE_FUZZ_ONLY`,
//! one case's index, asked in this process with each call printed; `LITE_FUZZ_UPTO`, a number of cases to stop at (a
//! look at the first ones, not a run of the size); `LITE_FUZZ_FROM`, the case to begin at (the same: with
//! `LITE_FUZZ_FROM=later`, the first later op's case, the digest printed is the later ops' share alone, which the whole
//! run's digest is the earlier digest plus); `LITE_FUZZ_LIST`, to print the fixed cases' names and ask nothing;
//! `LITE_FUZZ_CASES`, a directory each case's share of the digest is written to (a file a job: the case's index, its
//! hash, what it is; the file named by the test), by which two runs name the cases their digests differ by;
//! `LITE_FUZZ_MEMORY_MIB`, the resident memory a child may hold (default [`MEMORY_MIB`]);
//! `LITE_FUZZ_RESIDUE_MIB`, the resident memory a child may still hold between two cases (default [`RESIDUE_MIB`]: off; set,
//! past it the next case begins in a new child);
//! `LITE_FUZZ_SHAPE` = `<a deep or wide shape's name>@<levels>,<levels>,...` (with `LITE_FUZZ_DIALECT`, `LITE_FUZZ_OP`),
//! to ask one shape at those levels with each call's time printed (a growth table) and nothing else; with
//! `LITE_FUZZ_SHAPE_TEXT=<dir>` beside it the shape's args are written there as `<shape>@<levels>.json` and nothing
//! is asked.

use lite_json::{Node, parse_with_depth};
use lite_sql::{MAX_DEPTH, MAX_JSON_DEPTH};
use std::collections::{BTreeMap, BTreeSet};
use std::io::{BufRead, BufReader, Read, Write};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::process::{Command, Stdio};
use std::sync::mpsc;
use std::time::{Duration, Instant};

/// The seed of every run ("LITES2", item 4).
pub const SEED: u64 = 0x4C49_5445_5332_0004;
/// Mutations of each oracle line at the lane size, and at the full size.
pub const LANE_ROUNDS: usize = 1;
pub const FULL_ROUNDS: usize = 1;
/// The lane's share of the oracles: every [`LANE_STRIDE`]th line, and the first line of each (dialect, op, kind).
pub const LANE_STRIDE: usize = 48;
/// The pool's share: every [`POOL_STRIDE`]th line, and the first [`POOL_RARE`] lines of each rare op.
pub const POOL_STRIDE: usize = 149;
pub const POOL_RARE: usize = 24;
/// The samples the pool keeps of each tag, and the nodes of the largest one.
pub const POOL_SAMPLES: usize = 16;
pub const POOL_NODES: u32 = 80;
/// The longest args text a mutation makes, in bytes.
pub const MAX_BYTES: usize = 4_000_000;
/// The time bound of one call, in seconds (docs/rust-port/SQL_FUZZ.md, "The time bound").
pub const BOUND_SECS: u64 = 120;
/// The resident memory a child may hold, in MiB (`LITE_FUZZ_MEMORY_MIB`): past it the parent stops the child and
/// the call is a failure (`MEMORY`), as a hang is -- a call that takes the machine's memory is no answer, and the
/// time bound alone would let it take 120 s of it (docs/rust-port/SQL_FUZZ.md, "The memory bound"). Read with `ps`;
/// where there is none (Windows) only the time bound holds.
pub const MEMORY_MIB: u64 = 24_576;
/// The resident memory a child may still hold BETWEEN two cases, in MiB (`LITE_FUZZ_RESIDUE_MIB`): a child the
/// parent saw past it is read again when its case is told, and where it still holds as much the parent ends it
/// there and the next case begins in a new child. What `ps` reads is the PROCESS's, and the allocator gives the
/// pages of a freed tree back to the host late or never: MEASURED (stage S step S4, one child of the full size's
/// job 1 from case 0, on battery: direction only) the child was 2,785 MiB resident when case 114159 began and
/// 13,161 MiB when case 118959 began -- cases of 79 and 80 MiB in a process of their own -- so [`MEMORY_MIB`] was
/// charging a case its neighbours' memory. The case is not asked twice and no verdict is taken back: the child is
/// ended BETWEEN cases, each case is asked once, and a case past [`MEMORY_MIB`] fails wherever it stands. The
/// restarts are counted and printed (growth across cases shows there).
///
/// OFF BY DEFAULT (the stage lead, 2026-12-30): the rule is a diagnosis knob, not part of the test. MEASURED on AC
/// at the full size (757,563 inputs, both targets, dccbc23624): with the rule at 3,072 MiB and with it off
/// (`LITE_FUZZ_RESIDUE_MIB=999999`) the run is the same -- 0 calls past the memory bound, the same digests
/// (seam 8d6d472b1f6fb213, C boundary b4da974f5a6026c7), the children's most resident memory 7,661 / 5,397 MiB
/// with it and 7,733 / 7,776 MiB without, against [`MEMORY_MIB`] 24,576. So no case is charged past the bound for
/// its neighbours' memory (affected cases: 0), and the test stands on the old rule alone: every case asked once,
/// in the child it falls in, a case past the bound fails.
pub const RESIDUE_MIB: u64 = u64::MAX;
/// The mutation kinds ([`mutate`]).
pub const KINDS: usize = 20;
/// The words the seam's refusal of a MIR nested past a limit begins with (class `java.lang.StackOverflowError`, the
/// kind `STACK_OVERFLOW`).
pub const TOO_DEEP: &str = "a MIR nests more than ";

/// The stack a call is given natively: the seam's promise (`lite_ffi::DIALECT_STACK_BYTES`, SEAM.md section 1).
pub const DIALECT_STACK_BYTES: usize = 256 << 20;
/// An operand ladder stops at the first answer longer than this.
pub const LADDER_BYTES: usize = 1 << 20;

/// The seam's dialects and ops (`lite_dialect::seam::DIALECTS`, `OPS`): the tests hold these lists to the seam's.
pub const DIALECTS: &[&str] = &[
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
pub const OPS: &[&str] = &[
    "facts",
    "query.render",
    "query.renderInline",
    "query.renderStatement",
    "ddl.render",
    "dml.render",
    "dml.renderStatement",
    "csvLoad",
    "deliver",
    "physicalName",
    "storedName",
    "insertColumnName",
    "wireTypeName",
    "typingWireName",
    "deliversOwn",
    "script",
    "catalogType",
    "catalogColumnsQuery",
    "bareNameReaches",
    "copySelectList",
    "host.openDatabase",
    "host.useDatabase",
    "host.closeDatabase",
    "host.statements",
    "host.transaction",
    "duckdb.tables",
    "duckdb.readsStored",
    "readsStored",
    "tableName",
    "sharedRelationsInPlace",
    "passed",
    // the ops the test did not name until stage S step S4 (docs/rust-port/SQL_FUZZ.md, round 10): [`OPS_UNTIL_S4`]
    "inlineRows",
    "quotedIdentifier",
    "operandsInAQuery",
    "ddlSpelling.engineText",
    "ddlSpelling.unspelled",
    "h2.settings",
    "h2.freedByTheEngine",
    "duckdb.joinCondition",
    "catalogModel.database",
    "catalogModel.several",
    "catalogModel.copyConversions",
    "catalogModel.ident",
    "catalogModel.sqlIdent",
    "query.renderAlone",
    "inASessionsZone",
    "snowflake.columnName",
    "snowflake.plainDate",
    "snowflake.plainDateTime",
];
/// The ops named until stage R (main at `e1ec68ff6f`): the first of [`OPS`]. The ones after them (step R3's
/// `query.renderAlone`) are named here and asked NO case yet: the ops oracles hold no line of them until the re-freeze
/// at the tip (the stores are the pin's), and a case of theirs would move the digest. Until then such an op is held by
/// its own tests (`query.renderAlone`: the library's `snowflake::lone` tests and the differential's
/// `render_alone_is_the_statement_of_a_run_or_goes_alone_over_every_frozen_query`, every frozen query input).
pub const OPS_UNTIL_R: usize = 44;

/// The ops the test named until stage S step S4: the first of [`OPS`]. The cases that were asked then are made from
/// these alone and keep their numbers (a case's number seeds its mutation and is folded into its share of the
/// digest), so none of them moved when the later ops were named: the later ops' cases stand AFTER every case of
/// before ([`Plan::before`]), and the digest is the old one plus the new cases' shares.
pub const OPS_UNTIL_S4: usize = 31;

/// The prefix of a later op's tallies among a case's classes (calls, answers, seeds answered: printed and held, no
/// part of the digest).
const LATER: &str = "later-";

/// How many of main's answered lines of one of the oracles' names for a later op, at one dialect, a fixed case asks
/// again as main was asked them.
const LATER_ANSWERED: usize = 4;
const QUERY_OPS: &[&str] = &[
    "query.render",
    "query.renderInline",
    "query.renderStatement",
    "passed",
    "sharedRelationsInPlace",
];

/// splitmix64.
#[derive(Clone)]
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

    pub fn one_in(&mut self, n: usize) -> bool {
        self.below(n) == 0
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

// ==================================================================
// A JSON tree a mutation can bend out of JSON
// ==================================================================

/// A JSON value as the mutations hold it: a number is its token, and [`J::Raw`] is text written as it stands (a
/// number no JSON holds, a lone surrogate's escape, a nesting).
#[derive(Clone, Debug, PartialEq)]
pub enum J {
    Obj(Vec<(String, J)>),
    Arr(Vec<J>),
    Str(String),
    Num(String),
    Bool(bool),
    Null,
    Raw(String),
}

impl J {
    pub fn of(node: &Node) -> J {
        match node {
            Node::Obj(o) => J::Obj(o.iter().map(|(k, v)| (k.to_owned(), J::of(v))).collect()),
            Node::Arr(a) => J::Arr(a.iter().map(J::of).collect()),
            Node::Str(s) => J::Str(s.clone()),
            Node::Num(n) => J::Num(n.token().to_owned()),
            Node::Bool(b) => J::Bool(*b),
            Node::Null => J::Null,
        }
    }

    pub fn parse(text: &str) -> J {
        J::of(&parse_with_depth(text, READ_UNTIL_S3 + 8).unwrap_or_else(|e| panic!("{e}: {}", head(text, 200))))
    }

    pub fn write(&self, out: &mut String) {
        match self {
            J::Obj(fields) => {
                out.push('{');
                for (i, (k, v)) in fields.iter().enumerate() {
                    if i > 0 {
                        out.push(',');
                    }
                    string(out, k);
                    out.push(':');
                    v.write(out);
                }
                out.push('}');
            }
            J::Arr(items) => {
                out.push('[');
                for (i, v) in items.iter().enumerate() {
                    if i > 0 {
                        out.push(',');
                    }
                    v.write(out);
                }
                out.push(']');
            }
            J::Str(s) => string(out, s),
            J::Num(t) | J::Raw(t) => out.push_str(t),
            J::Bool(b) => out.push_str(if *b { "true" } else { "false" }),
            J::Null => out.push_str("null"),
        }
    }

    pub fn text(&self) -> String {
        let mut out = String::new();
        self.write(&mut out);
        out
    }

    fn tag(&self) -> Option<&str> {
        match self {
            J::Obj(fields) => fields.iter().find(|(k, _)| k == "_type").and_then(|(_, v)| match v {
                J::Str(s) => Some(s.as_str()),
                _ => None,
            }),
            _ => None,
        }
    }

    fn nodes(&self) -> u32 {
        match self {
            J::Obj(fields) => 1 + fields.iter().map(|(_, v)| v.nodes()).sum::<u32>(),
            J::Arr(items) => 1 + items.iter().map(J::nodes).sum::<u32>(),
            _ => 1,
        }
    }
}

/// A JSON string literal: a quote, a backslash and a control character escaped, every other character as it is.
fn string(out: &mut String, s: &str) {
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
}

fn head(text: &str, n: usize) -> String {
    text.chars().take(n).collect()
}

/// One node of a surveyed tree, in preorder.
struct Site {
    parent: usize,
    /// its place in its parent: a field's position, an element's index
    pos: usize,
    kind: u8,
    /// the nearest ancestor that is a tagged object (`usize::MAX`: none)
    anchor: usize,
    /// where it stands: `<the anchor's tag>\t<the keys from it>` (an array's elements stand where the array does)
    slot: u32,
    /// the key of the field that holds it (through arrays)
    key: u32,
    nodes: u32,
    tagged: bool,
}

const OBJ: u8 = 0;
const ARR: u8 = 1;
const STR: u8 = 2;
const NUM: u8 = 3;
const NONE: usize = usize::MAX;

#[derive(Default)]
struct Names {
    ids: BTreeMap<String, u32>,
    texts: Vec<String>,
}

impl Names {
    fn id(&mut self, text: &str) -> u32 {
        if let Some(id) = self.ids.get(text) {
            return *id;
        }
        let id = self.texts.len() as u32;
        self.ids.insert(text.to_owned(), id);
        self.texts.push(text.to_owned());
        id
    }

    fn text(&self, id: u32) -> &str {
        &self.texts[id as usize]
    }
}

struct Survey {
    sites: Vec<Site>,
    names: Names,
}

struct At<'a> {
    parent: usize,
    pos: usize,
    anchor: usize,
    anchor_tag: &'a str,
    keys: &'a str,
    key: &'a str,
}

impl Survey {
    fn of(root: &J, root_key: &str) -> Survey {
        let mut s = Survey {
            sites: Vec::new(),
            names: Names::default(),
        };
        s.walk(
            root,
            &At {
                parent: NONE,
                pos: 0,
                anchor: NONE,
                anchor_tag: "",
                keys: root_key,
                key: root_key,
            },
        );
        s
    }

    fn walk(&mut self, node: &J, at: &At) -> u32 {
        let me = self.sites.len();
        let slot = self.names.id(&format!("{}\t{}", at.anchor_tag, at.keys));
        let key = self.names.id(at.key);
        self.sites.push(Site {
            parent: at.parent,
            pos: at.pos,
            kind: match node {
                J::Obj(_) => OBJ,
                J::Arr(_) => ARR,
                J::Str(_) => STR,
                J::Num(_) => NUM,
                _ => 4,
            },
            anchor: at.anchor,
            slot,
            key,
            nodes: 1,
            tagged: node.tag().is_some(),
        });
        let mut nodes = 1;
        match node {
            J::Obj(fields) => {
                let tag = node.tag();
                for (pos, (k, v)) in fields.iter().enumerate() {
                    let keys = match tag {
                        Some(_) => k.clone(),
                        None => format!("{}/{k}", at.keys),
                    };
                    nodes += self.walk(
                        v,
                        &At {
                            parent: me,
                            pos,
                            anchor: if tag.is_some() { me } else { at.anchor },
                            anchor_tag: tag.unwrap_or(at.anchor_tag),
                            keys: &keys,
                            key: k,
                        },
                    );
                }
            }
            J::Arr(items) => {
                for (pos, v) in items.iter().enumerate() {
                    nodes += self.walk(
                        v,
                        &At {
                            parent: me,
                            pos,
                            anchor: at.anchor,
                            anchor_tag: at.anchor_tag,
                            keys: at.keys,
                            key: at.key,
                        },
                    );
                }
            }
            _ => {}
        }
        self.sites[me].nodes = nodes;
        nodes
    }

    fn path(&self, mut n: usize) -> Vec<usize> {
        let mut path = Vec::new();
        while self.sites[n].parent != NONE {
            path.push(self.sites[n].pos);
            n = self.sites[n].parent;
        }
        path.reverse();
        path
    }

    fn pick(&self, rng: &mut Rng, keep: impl Fn(usize, &Site) -> bool) -> Option<usize> {
        let found: Vec<usize> = self
            .sites
            .iter()
            .enumerate()
            .filter(|(i, s)| keep(*i, s))
            .map(|(i, _)| i)
            .collect();
        if found.is_empty() {
            None
        } else {
            Some(*rng.pick(&found))
        }
    }
}

fn node_at<'a>(root: &'a mut J, path: &[usize]) -> &'a mut J {
    let mut node = root;
    for step in path {
        node = match node {
            J::Obj(fields) => &mut fields[*step].1,
            J::Arr(items) => &mut items[*step],
            _ => unreachable!("a path leads through objects and arrays"),
        };
    }
    node
}

fn node_ref<'a>(root: &'a J, path: &[usize]) -> &'a J {
    let mut node = root;
    for step in path {
        node = match node {
            J::Obj(fields) => &fields[*step].1,
            J::Arr(items) => &items[*step],
            _ => unreachable!("a path leads through objects and arrays"),
        };
    }
    node
}

// ==================================================================
// The pool: what the oracles hold, sampled
// ==================================================================

/// What a tree mutation grafts, and the grammar the oracles show: read from every [`POOL_STRIDE`]th line.
#[derive(Default)]
pub struct Pool {
    /// tag -> sample subtrees
    samples: BTreeMap<String, Vec<J>>,
    seen: BTreeMap<String, u64>,
    /// slot -> the tags that stand there
    slots: BTreeMap<String, BTreeSet<String>>,
    /// key -> the strings it holds (at most [`VALUES`]; more: an open vocabulary)
    values: BTreeMap<String, BTreeSet<String>>,
    open: BTreeSet<String>,
    /// input key (`query`, `ddl`, ...) -> whole small inputs
    roots: BTreeMap<String, Vec<J>>,
    tags: Vec<String>,
}

const VALUES: usize = 48;

impl Pool {
    fn learn(&mut self, root: &J, root_key: &str, rng: &mut Rng) {
        let survey = Survey::of(root, root_key);
        if survey.sites[0].nodes <= 4 * POOL_NODES {
            let held = self.roots.entry(root_key.to_owned()).or_default();
            if held.len() < POOL_SAMPLES {
                held.push(root.clone());
            }
        }
        for (i, site) in survey.sites.iter().enumerate() {
            let node = node_ref(root, &survey.path(i));
            match node {
                J::Str(s) => {
                    let key = survey.names.text(site.key);
                    if key != "_type" && !self.open.contains(key) {
                        let held = self.values.entry(key.to_owned()).or_default();
                        held.insert(s.clone());
                        if held.len() > VALUES {
                            self.open.insert(key.to_owned());
                        }
                    }
                }
                J::Obj(_) => {
                    let Some(tag) = node.tag() else { continue };
                    self.slots
                        .entry(survey.names.text(site.slot).to_owned())
                        .or_default()
                        .insert(tag.to_owned());
                    if site.nodes > POOL_NODES {
                        continue;
                    }
                    // a reservoir of each tag's subtrees
                    let seen = self.seen.entry(tag.to_owned()).or_default();
                    *seen += 1;
                    let held = self.samples.entry(tag.to_owned()).or_default();
                    if held.len() < POOL_SAMPLES {
                        held.push(node.clone());
                    } else {
                        let at = rng.below(*seen as usize);
                        if at < POOL_SAMPLES {
                            held[at] = node.clone();
                        }
                    }
                }
                _ => {}
            }
        }
    }

    fn sample(&self, tag: &str, rng: &mut Rng) -> Option<J> {
        self.samples
            .get(tag)
            .filter(|s| !s.is_empty())
            .map(|s| rng.pick(s).clone())
    }

    fn any(&self, rng: &mut Rng) -> J {
        if self.tags.is_empty() {
            return J::Null;
        }
        let tag = rng.pick(&self.tags).clone();
        self.sample(&tag, rng).unwrap_or(J::Null)
    }

    /// A sample that may stand in the slot, by a tag seen there.
    fn fitting(&self, slot: &str, rng: &mut Rng) -> Option<J> {
        let tags: Vec<&String> = self.slots.get(slot)?.iter().collect();
        for _ in 0..4 {
            if let Some(found) = self.sample(rng.pick(&tags), rng) {
                return Some(found);
            }
        }
        None
    }

    fn fits(&self, slot: &str, tag: &str) -> bool {
        self.slots.get(slot).is_some_and(|tags| tags.contains(tag))
    }
}

// ==================================================================
// The mutations
// ==================================================================

/// Strings a name, a literal or a pattern may be: quotes, NUL, non-BMP, case-folding letters, format and pattern
/// characters, numbers and dates at and past their edges.
const STRINGS: &[&str] = &[
    "",
    " ",
    "'",
    "''",
    "\"",
    "\"\"",
    "\"x\"",
    "\"a\".\"b\"",
    "`",
    "``",
    "\\",
    "\\\\",
    "\\'",
    "\u{0}",
    "a\u{0}b",
    "\u{1}",
    "\n",
    "\r\n",
    "\t",
    "\u{1F600}",
    "\u{10FFFF}",
    "\u{FFFF}",
    "\u{FEFF}",
    "\u{202E}",
    "\u{E9}",
    "\u{DF}",
    "\u{130}",
    "\u{1C5}",
    "\u{3A3}\u{3C2}",
    "%",
    "_",
    "%s",
    "%1$s",
    "%999999999999d",
    "%.99999999999f",
    "{}",
    "$1",
    "?",
    "??",
    ":x",
    "--",
    "/*",
    "*/",
    ";",
    ".",
    "..",
    "a.b",
    ".a",
    "a.",
    "[",
    "]",
    "[]",
    "(",
    ")",
    "select",
    "ORDER",
    "key",
    "NULL",
    "null",
    "true",
    "1e999",
    "NaN",
    "Infinity",
    "-Infinity",
    "-0",
    "-0.0",
    "+1",
    ".5",
    "1.",
    "1e",
    "0x10",
    "1_000",
    "\u{661}\u{662}\u{663}",
    "9223372036854775807",
    "9223372036854775808",
    "-9223372036854775809",
    "1E+2147483647",
    "1E-2147483648",
    "1E+2147483648",
    "0E-9999999999",
    "99999999999999999999999999999999999999.999999999999999999999999999999999999999",
    "2024-02-30",
    "0000-00-00",
    "+10000-01-01",
    "-0001-01-01",
    "999999999-12-31",
    "1900-01-01",
    "2299-12-31",
    "2300-01-01",
    "2024-01-01T00:00:00.1234567891",
    "2024-01-01T24:00:00",
    "2024-01-01 00:00:00",
    "2024-01-01T00:00:00Z",
    "2024-01-01T00:00:00+18:01",
    "9999-12-31T23:59:60",
    "25:61:61",
    "1:2:3",
    "(?<n",
    "(?<n>",
    "(a|b)*",
    "[[:alpha:]]",
    "\\p{L}",
    "\\",
    "(?i)",
    "a{1000000}",
    "a{2,1}",
    "(((((",
    "[a",
    "*",
    "+?",
    "\\Q",
    "\\x",
    "\\u12",
    "data:application/json,[",
    "data:application/json,[1,2",
    "data:application/json,{\"a\":",
    "file:///tmp/x.csv",
    "https://u:p@h/x?t=1",
    "{\"a\":1}",
    "[1,",
    "{",
];

/// Numbers at the edges of an int, a long, a precision and JSON.
const NUMBERS: &[&str] = &[
    "0",
    "-0",
    "1",
    "-1",
    "2",
    "9",
    "10",
    "38",
    "39",
    "76",
    "77",
    "255",
    "256",
    "1000",
    "65535",
    "65536",
    "1048576",
    "1048577",
    "2147483647",
    "2147483648",
    "-2147483648",
    "-2147483649",
    "4294967296",
    "4294967297",
    "9223372036854775807",
    "9223372036854775808",
    "-9223372036854775808",
    "-9223372036854775809",
    "1.5",
    "0.1",
    "1e2",
    "1E2",
    "1e400",
    "-1e400",
    "1e-400",
    "1.0",
    "0.0",
    "1e0",
    "123456789012345678901234567890123456789012345678901234567890",
];

/// What no JSON number is: written raw.
const RAW_NUMBERS: &[&str] = &[
    "NaN",
    "Infinity",
    "-Infinity",
    "01",
    "+1",
    "1.",
    ".5",
    "0x10",
    "1e",
    "--1",
    "1e+",
    "\"\\ud800\"",
    "\"\\udc00\\ud800\"",
    "\"\\u12\"",
    "\"\\x\"",
];

fn nasty_string(rng: &mut Rng) -> J {
    match rng.below(40) {
        0 => J::Str("A".repeat(*rng.pick(&[255, 256, 65_536, 100_000]))),
        1 => J::Str("'".repeat(*rng.pick(&[3, 1_000, 10_000]))),
        2 => J::Str("\"".repeat(*rng.pick(&[3, 1_000]))),
        3 => J::Str("(".repeat(*rng.pick(&[100, 5_000, 50_000]))),
        4 => J::Str("(a".repeat(5_000) + &")".repeat(5_000)),
        5 => J::Str("\u{1F600}".repeat(*rng.pick(&[2, 1_000]))),
        6 => J::Raw(rng.pick(&RAW_NUMBERS[11..]).to_string()),
        _ => J::Str(rng.pick(STRINGS).to_string()),
    }
}

/// The copies a multiplying mutation (the pump, kind 13; the widening, kind 14) makes: at most `cap` of them where a
/// pilot is asked for, and what it would have made without the cap.
pub struct Many {
    cap: Option<usize>,
    asked: usize,
}

impl Many {
    fn of(&mut self, times: usize) -> usize {
        self.asked = times;
        self.cap.map_or(times, |cap| times.min(cap))
    }
}

/// The copies of a multiplying mutation's pilots: an input of more copies is asked with 2, 3, 4 and 5 first, and it
/// is asked whole only where the answer its pilots' answers grow towards ([`grown_to`]) is at most [`PILOT_BYTES`];
/// the fourth and the fifth copy are themselves asked only where the answers before them, growing as they did, stay
/// within it
/// ([`Rec::open`]). The seam writes texts that grow faster than their input -- a call that writes an operand twice
/// doubles with each nesting, MariaDB's GREATEST of n operands is n COALESCEs of n -- and a thousand copies of such a
/// node are no text a call can write: the test's own bound, as a ladder's.
const PILOTS: [usize; 4] = [2, 3, 4, 5];
/// The answer past which a multiplied input is not asked whole.
pub const PILOT_BYTES: usize = 64 << 20;

/// The bytes an answer of `copies` copies grows to, from its pilots' answers (2, 3, 4 and 5 copies): by the last
/// step again at each copy where the steps are even; by a step that grows as the last two did where they grow evenly
/// (a square's); by a step multiplied as the last was where the steps' growth itself grows (a power's).
pub fn grown_to(pilots: [usize; 4], copies: usize) -> f64 {
    let b: Vec<f64> = pilots.iter().map(|b| *b as f64).collect();
    let (d1, d2, d3) = (b[1] - b[0], b[2] - b[1], b[3] - b[2]);
    let more = copies.saturating_sub(PILOTS[3]) as f64;
    if d3 <= 0.0 {
        return b[3];
    }
    let (s1, s2) = (d2 - d1, d3 - d2);
    if s1 > 0.0 && s2 > s1 + 8.0 + s1 / 8.0 && d2 > 0.0 {
        let r = d3 / d2;
        return b[3] + d3 * (r.powf(more + 1.0) - r) / (r - 1.0);
    }
    b[3] + d3 * more + s2.max(0.0) * more * (more + 1.0) / 2.0
}

/// One tree mutation of kind `kind` (1 to 17) on `root`, the input that stands under the args' `root_key`: what it
/// did, or `None` when the tree has no place for it.
fn tree_mutation(
    kind: usize,
    root: &mut J,
    root_key: &str,
    rng: &mut Rng,
    pool: &Pool,
    budget: usize,
    many: &mut Many,
) -> Option<String> {
    let survey = Survey::of(root, root_key);
    let sites = &survey.sites;
    let name = |id: u32| survey.names.text(id);
    match kind {
        // two elements of a list swapped
        1 => {
            let n = survey.pick(rng, |i, s| {
                s.kind == ARR && sites.get(i + 1).is_some_and(|c| c.parent == i) && s.nodes > 2
            })?;
            let J::Arr(items) = node_at(root, &survey.path(n)) else {
                return None;
            };
            if items.len() < 2 {
                return None;
            }
            let (a, b) = (rng.below(items.len()), rng.below(items.len()));
            items.swap(a, b);
            Some(format!("swap {a}<->{b} of {}", name(sites[n].slot)))
        }
        // an element dropped
        2 => {
            let n = survey.pick(rng, |_, s| s.kind == ARR && s.nodes > 1)?;
            let J::Arr(items) = node_at(root, &survey.path(n)) else {
                return None;
            };
            let at = rng.below(items.len());
            items.remove(at);
            Some(format!("drop element {at} of {}", name(sites[n].slot)))
        }
        // an element duplicated
        3 => {
            let n = survey.pick(rng, |_, s| s.kind == ARR && s.nodes > 1)?;
            let J::Arr(items) = node_at(root, &survey.path(n)) else {
                return None;
            };
            let at = rng.below(items.len());
            let copy = items[at].clone();
            for _ in 0..1 + rng.below(3) {
                items.insert(at, copy.clone());
            }
            Some(format!("duplicate element {at} of {}", name(sites[n].slot)))
        }
        // a field dropped
        4 => {
            let n = survey.pick(rng, |_, s| s.kind == OBJ && s.nodes > 1)?;
            let J::Obj(fields) = node_at(root, &survey.path(n)) else {
                return None;
            };
            let at = rng.below(fields.len());
            let (key, _) = fields.remove(at);
            Some(format!("drop field {key} of {}", name(sites[n].slot)))
        }
        // a field made null
        5 => {
            let n = survey.pick(rng, |_, s| {
                s.parent != NONE && sites[s.parent].kind == OBJ && s.kind != 4
            })?;
            *node_at(root, &survey.path(n)) = J::Null;
            Some(format!("null at {}", name(sites[n].slot)))
        }
        // a tag changed: to one that stands in the same slot, to any, to none the reader knows
        6 => {
            let n = survey.pick(rng, |_, s| s.tagged)?;
            let slot = name(sites[n].slot).to_owned();
            let to = match rng.below(20) {
                0..=9 => {
                    let tags: Vec<&String> = pool.slots.get(&slot).map(|t| t.iter().collect()).unwrap_or_default();
                    if tags.is_empty() {
                        return None;
                    }
                    rng.pick(&tags).to_string()
                }
                10..=16 if !pool.tags.is_empty() => rng.pick(&pool.tags).clone(),
                _ => rng
                    .pick(&[
                        "",
                        "Select",
                        "SELECT",
                        "x",
                        "select ",
                        "sel\u{0}ect",
                        "\u{1F600}",
                        "_type",
                    ])
                    .to_string(),
            };
            let J::Obj(fields) = node_at(root, &survey.path(n)) else {
                return None;
            };
            let field = fields.iter_mut().find(|(k, _)| k == "_type")?;
            let from = std::mem::replace(&mut field.1, J::Str(to.clone()));
            Some(format!("retag {} -> {to:?} at {slot}", from.text()))
        }
        // an enum constant changed: to another the key holds, or to none
        7 => {
            let n = survey.pick(rng, |_, s| {
                s.kind == STR
                    && name(s.key) != "_type"
                    && pool.values.contains_key(name(s.key))
                    && !pool.open.contains(name(s.key))
            })?;
            let key = name(sites[n].key).to_owned();
            let values: Vec<&String> = pool.values[&key].iter().collect();
            let node = node_at(root, &survey.path(n));
            let J::Str(old) = node.clone() else { return None };
            let to = match rng.below(10) {
                0..=6 => rng.pick(&values).to_string(),
                7 => old.to_lowercase(),
                8 => format!("{old} "),
                _ => rng.pick(&["", "X", "NULL", "\u{0}", "UNKNOWN", "OTHER"]).to_string(),
            };
            *node = J::Str(to.clone());
            Some(format!("enum {key}: {old:?} -> {to:?}"))
        }
        // a number at an edge
        8 => {
            let n = survey.pick(rng, |_, s| s.kind == NUM)?;
            let to = if rng.one_in(8) {
                J::Raw(rng.pick(&RAW_NUMBERS[..11]).to_string())
            } else if rng.one_in(12) {
                J::Num("9".repeat(*rng.pick(&[40, 400, 5_000])))
            } else {
                J::Num(rng.pick(NUMBERS).to_string())
            };
            let what = format!("number {} at {}", head(&to.text(), 40), name(sites[n].slot));
            *node_at(root, &survey.path(n)) = to;
            Some(what)
        }
        // a type changed: another that stands there, none, or the unknown fact
        9 => {
            let n = survey.pick(rng, |_, s| {
                s.tagged && {
                    let key = name(s.key);
                    key.contains("ype")
                        || key == "element"
                        || key == "out"
                        || key == "target"
                        || key == "stored"
                        || key == "slot"
                }
            })?;
            let slot = name(sites[n].slot).to_owned();
            let to = match rng.below(8) {
                0 => J::Null,
                1 => J::parse(r#"{"_type":"unknown"}"#),
                2 => J::parse(r#"{"_type":"bottom"}"#),
                3 => J::parse(r#"{"_type":"raises"}"#),
                _ => pool.fitting(&slot, rng)?,
            };
            *node_at(root, &survey.path(n)) = to;
            Some(format!("type at {slot}"))
        }
        // a string with quotes, NUL, non-BMP, a pattern, a number or a date at its edge
        10 => {
            let open = survey.pick(rng, |_, s| {
                s.kind == STR && name(s.key) != "_type" && pool.open.contains(name(s.key))
            });
            let n = open.or_else(|| survey.pick(rng, |_, s| s.kind == STR && name(s.key) != "_type"))?;
            let node = node_at(root, &survey.path(n));
            let to = match (nasty_string(rng), &*node, rng.below(3)) {
                (J::Str(new), J::Str(old), 0) => J::Str(format!("{old}{new}")),
                (J::Str(new), J::Str(old), 1) => J::Str(format!("{new}{old}")),
                (new, _, _) => new,
            };
            let what = format!(
                "string {} at {}",
                head(&to.text(), 40).escape_debug(),
                name(sites[n].slot)
            );
            *node = to;
            Some(what)
        }
        // a subtree replaced by another input's that may stand there
        11 => {
            let n = survey.pick(rng, |_, s| s.tagged && s.parent != NONE)?;
            let slot = name(sites[n].slot).to_owned();
            let graft = pool.fitting(&slot, rng)?;
            let what = format!("graft {} at {slot}", graft.tag().unwrap_or("?"));
            *node_at(root, &survey.path(n)) = graft;
            Some(what)
        }
        // a subtree replaced by anything
        12 => {
            let n = survey.pick(rng, |_, s| s.parent != NONE)?;
            let to = match rng.below(12) {
                0..=5 => pool.any(rng),
                6 => J::Null,
                7 => J::Bool(rng.one_in(2)),
                8 => J::Num(rng.pick(NUMBERS).to_string()),
                9 => nasty_string(rng),
                10 => J::Arr(Vec::new()),
                _ => J::Obj(Vec::new()),
            };
            let what = format!(
                "replace at {} by {}",
                name(sites[n].slot),
                head(&to.text(), 30).escape_debug()
            );
            *node_at(root, &survey.path(n)) = to;
            Some(what)
        }
        // a node nested in itself: the PUMP
        13 => {
            let fitting = survey.pick(rng, |_, s| {
                s.tagged && s.anchor != NONE && {
                    let anchor = &sites[s.anchor];
                    node_ref(root, &survey.path(s.anchor))
                        .tag()
                        .is_some_and(|tag| pool.fits(name(s.slot), tag))
                        && anchor.nodes - s.nodes < 4_000
                }
            });
            let n = match fitting {
                Some(n) if !rng.one_in(8) => n,
                _ => survey.pick(rng, |_, s| {
                    s.tagged && s.anchor != NONE && sites[s.anchor].nodes - s.nodes < 4_000
                })?,
            };
            let anchor = sites[n].anchor;
            let (outer, inner) = (survey.path(anchor), survey.path(n));
            let within = &inner[outer.len()..];
            let slot = name(sites[n].slot).to_owned();
            let mut frame = node_ref(root, &outer).clone();
            let mut core = std::mem::replace(node_at(&mut frame, within), J::Null);
            let bytes = frame.text().len().max(1);
            let most = (budget / bytes).max(1);
            let times = (*rng.pick(&[
                1, 2, 3, 4, 8, 16, 64, 256, 1_024, 2_040, 2_047, 2_048, 4_090, 4_096, 5_000,
            ]))
            .min(most);
            let times = many.of(times);
            for _ in 0..times {
                let mut next = frame.clone();
                *node_at(&mut next, within) = core;
                core = next;
            }
            *node_at(root, &inner) = core;
            Some(format!("pump x{times} through {slot}"))
        }
        // a list made wide
        14 => {
            let n = survey.pick(rng, |_, s| s.kind == ARR && s.nodes > 1)?;
            let J::Arr(items) = node_at(root, &survey.path(n)) else {
                return None;
            };
            let at = rng.below(items.len());
            let copy = items[at].clone();
            let bytes = copy.text().len().max(1);
            let times = many.of((*rng.pick(&[50, 1_000, 20_000])).min(budget / bytes));
            items.splice(at..at, std::iter::repeat_n(copy, times));
            Some(format!("widen x{times} at {}", name(sites[n].slot)))
        }
        // a list or an object emptied or cut to one
        15 => {
            let n = survey.pick(rng, |_, s| {
                (s.kind == ARR || s.kind == OBJ) && s.nodes > 1 && s.parent != NONE
            })?;
            match node_at(root, &survey.path(n)) {
                J::Arr(items) => {
                    if rng.one_in(3) {
                        items.truncate(1);
                    } else {
                        items.clear();
                    }
                }
                J::Obj(fields) => fields.clear(),
                _ => return None,
            }
            Some(format!("empty at {}", name(sites[n].slot)))
        }
        // a value as another kind of JSON
        16 => {
            let n = survey.pick(rng, |_, s| s.parent != NONE)?;
            let node = node_at(root, &survey.path(n));
            let to = match &*node {
                J::Str(s) => match rng.below(4) {
                    0 => J::Num("1".to_owned()),
                    1 => J::Bool(true),
                    2 => J::Arr(vec![J::Str(s.clone())]),
                    _ => J::Obj(vec![("_type".to_owned(), J::Str(s.clone()))]),
                },
                J::Num(t) => match rng.below(3) {
                    0 => J::Str(t.clone()),
                    1 => J::Bool(false),
                    _ => J::Num(format!("{t}.0")),
                },
                J::Bool(b) => match rng.below(3) {
                    0 => J::Str(b.to_string()),
                    1 => J::Num("1".to_owned()),
                    _ => J::Null,
                },
                J::Null => match rng.below(4) {
                    0 => J::Str(String::new()),
                    1 => J::Num("0".to_owned()),
                    2 => J::Arr(Vec::new()),
                    _ => J::Obj(Vec::new()),
                },
                J::Obj(_) => match rng.below(3) {
                    0 => J::Arr(vec![node.clone()]),
                    1 => J::Str(node.text()),
                    _ => J::Bool(true),
                },
                J::Arr(items) => match rng.below(3) {
                    0 => items.first().cloned().unwrap_or(J::Null),
                    1 => J::Obj(Vec::new()),
                    _ => J::Arr(vec![node.clone()]),
                },
                J::Raw(_) => J::Null,
            };
            *node = to;
            Some(format!("another kind of JSON at {}", name(sites[n].slot)))
        }
        // a key renamed, written twice, or one no reader knows
        17 => {
            let n = survey.pick(rng, |_, s| s.kind == OBJ && s.nodes > 1)?;
            let J::Obj(fields) = node_at(root, &survey.path(n)) else {
                return None;
            };
            let at = rng.below(fields.len());
            match rng.below(4) {
                0 => fields[at].0 = fields[at].0.to_uppercase(),
                1 => {
                    let mut twice = fields[at].clone();
                    twice.1 = J::Null;
                    fields.push(twice);
                }
                2 => {
                    let twice = fields[at].clone();
                    fields.insert(0, twice);
                }
                _ => fields.push((
                    rng.pick(&["x", "", "_type", "type", "style", "server"]).to_string(),
                    nasty_string(rng),
                )),
            }
            Some(format!("key {} of {}", at, name(sites[n].slot)))
        }
        _ => None,
    }
}

/// A mutation of the args' TEXT: characters, truncation, nesting past MirJson's limit, numbers no long holds.
fn text_mutation(text: &str, rng: &mut Rng) -> (String, String) {
    let chars: Vec<(usize, char)> = text.char_indices().collect();
    let at = |rng: &mut Rng| chars.get(rng.below(chars.len())).map_or(text.len(), |c| c.0);
    const UNITS: &[&str] = &[
        "{",
        "}",
        "[",
        "]",
        "\"",
        ",",
        ":",
        "\\",
        "0",
        "9",
        "e",
        ".",
        "-",
        "\u{0}",
        "\u{FFFF}",
        "\u{1F600}",
        " ",
        "\n",
        "null",
        "true",
        "\\u0000",
        "\\ud800",
        "\u{FEFF}",
        "/*",
        "'",
    ];
    match rng.below(12) {
        0 => {
            let from = at(rng);
            let mut to = from;
            for _ in 0..1 + rng.below(8) {
                to += text[to..].chars().next().map_or(0, char::len_utf8);
            }
            (
                format!("{}{}", &text[..from], &text[to..]),
                "characters deleted".to_owned(),
            )
        }
        1 => {
            let p = at(rng);
            (
                format!("{}{}{}", &text[..p], rng.pick(UNITS), &text[p..]),
                "a character inserted".to_owned(),
            )
        }
        2 => {
            let p = at(rng);
            let next = p + text[p..].chars().next().map_or(0, char::len_utf8);
            (
                format!("{}{}{}", &text[..p], rng.pick(UNITS), &text[next..]),
                "a character replaced".to_owned(),
            )
        }
        3 => (text[..at(rng)].to_owned(), "truncated".to_owned()),
        4 => {
            let (mut a, mut b) = (at(rng), at(rng));
            if a > b {
                std::mem::swap(&mut a, &mut b);
            }
            let b = b.min(a + 100_000);
            (
                format!("{}{}{}", &text[..b], &text[a..b], &text[b..]),
                "a range written twice".to_owned(),
            )
        }
        5 => {
            // a number token replaced by one no long, no double holds
            let digits: Vec<usize> = chars
                .windows(2)
                .filter(|w| matches!(w[0].1, ':' | '[' | ',') && w[1].1.is_ascii_digit())
                .map(|w| w[1].0)
                .collect();
            if digits.is_empty() {
                return (format!("{text} 1e999"), "a number after the text".to_owned());
            }
            let p = *rng.pick(&digits);
            let end = p + text[p..].find(|c: char| !c.is_ascii_digit()).unwrap_or(text.len() - p);
            let huge = match rng.below(5) {
                0 => "9".repeat(400),
                1 => "1e999999".to_owned(),
                2 => "-0.0e-999999".to_owned(),
                3 => "9".repeat(100_000),
                _ => "18446744073709551616".to_owned(),
            };
            (
                format!("{}{huge}{}", &text[..p], &text[end..]),
                format!("a huge number, {} characters", huge.len()),
            )
        }
        6 | 7 => {
            // the input wrapped in arrays or objects to and past the reader's depth
            let n = *rng.pick(&[4_090, 4_094, 4_095, 4_096, 4_097, 4_098, 5_000, 20_000, 100_000]);
            let colon = text.find(':').map_or(0, |c| c + 1);
            let (open, close) = if rng.one_in(2) { ("[", "]") } else { ("{\"a\":", "}") };
            (
                format!(
                    "{}{}{}{}",
                    &text[..colon],
                    open.repeat(n),
                    &text[colon..],
                    close.repeat(n)
                ),
                format!("wrapped {n} deep in {open}"),
            )
        }
        8 => {
            let n = *rng.pick(&[4_096, 4_097, 100_000, 1_000_000]);
            (
                format!("{}{}", "[".repeat(n), text),
                format!("{n} open brackets before the text"),
            )
        }
        9 => (format!("\u{FEFF}{text}"), "a BOM before the text".to_owned()),
        10 => (
            format!("{text}{}", rng.pick(UNITS)),
            "a character after the text".to_owned(),
        ),
        _ => {
            let (mut a, mut b) = (at(rng), at(rng));
            if a > b {
                std::mem::swap(&mut a, &mut b);
            }
            (format!("{}{}", &text[..a], &text[b..]), "a range deleted".to_owned())
        }
    }
}

/// The input mutated: what was done, the args' text, and the copies its multiplying step made without a cap (0: it
/// has none). A mutation of several steps has at most one multiplying step, its last: under a cap its other steps
/// are the same.
fn mutate(
    kind: usize,
    root: &J,
    root_key: &str,
    rng: &mut Rng,
    pool: &Pool,
    cap: Option<usize>,
) -> (String, String, usize) {
    let args = |root: &J| {
        let mut out = String::with_capacity(64);
        out.push('{');
        string(&mut out, root_key);
        out.push(':');
        root.write(&mut out);
        out.push('}');
        out
    };
    if kind == 0 {
        return ("as the oracle holds it".to_owned(), args(root), 0);
    }
    if kind == 19 {
        let (text, what) = text_mutation(&args(root), rng);
        return (format!("text: {what}"), text, 0);
    }
    let multiplies = |k: usize| k == 13 || k == 14;
    let mut tree = root.clone();
    let mut done = Vec::new();
    let mut many = Many { cap, asked: 0 };
    let mut none = Many { cap: None, asked: 0 };
    let steps = if kind == 18 { 2 + rng.below(3) } else { 1 };
    let mut last = if kind == 18 {
        None
    } else {
        Some(kind).filter(|k| multiplies(*k))
    };
    for step in 0..steps {
        let mut k = if kind == 18 { 1 + rng.below(17) } else { kind };
        if multiplies(k) {
            // the multiplying step is the last one; a second one is another kind
            if last.is_none() {
                last = Some(k);
                continue;
            }
            if kind == 18 {
                k = 15;
            } else {
                continue;
            }
        }
        // a kind the tree has no place for: the next one that has (no multiplying one)
        for _ in 0..17 {
            let budget = MAX_BYTES / (steps - step);
            if !multiplies(k)
                && let Some(what) = tree_mutation(k, &mut tree, root_key, rng, pool, budget, &mut none)
            {
                done.push(what);
                break;
            }
            k = k % 17 + 1;
        }
    }
    if let Some(k) = last {
        let other = if k == 13 { 14 } else { 13 };
        for k in [k, other] {
            if let Some(what) = tree_mutation(k, &mut tree, root_key, rng, pool, MAX_BYTES, &mut many) {
                done.push(what);
                break;
            }
        }
    }
    let text = args(&tree);
    if done.is_empty() || text.len() > 4 * MAX_BYTES {
        let (text, what) = text_mutation(&args(root), rng);
        return (format!("text: {what}"), text, 0);
    }
    (done.join("; "), text, many.asked)
}

// ==================================================================
// The cases
// ==================================================================

/// One call of the seam.
pub struct Ask {
    pub label: String,
    pub spec: String,
    pub op: String,
    pub args: String,
    /// asks of one ladder share a group: once an answer is longer than [`LADDER_BYTES`] the group's later asks
    /// are left out (the test's own bound on an answer that grows with each nesting)
    pub ladder: Option<u32>,
    /// a fixed shape's verdict: `Some(true)` must not be refused for its depth, `Some(false)` must be
    pub fits: Option<bool>,
    /// a width's ask: its time is printed with its width
    pub scale: Option<usize>,
    /// a multiplying mutation's ask: its group in the case, its stage (0 to 3: the pilots of [`PILOTS`]; 4: the
    /// input itself, left out where the pilots' answers grow to more than [`PILOT_BYTES`]) and its copies
    pub pilot: Option<(u32, u8, usize)>,
    /// a later op's oracle line asked as main was asked it, where main answered: it must be answered (else the
    /// test's own args for the op are not the seam's, and the op's body is never entered)
    pub answers: bool,
}

/// One input: the calls it is asked as.
pub struct Case {
    pub index: usize,
    pub what: String,
    pub asks: Vec<Ask>,
    /// the bytes of its args' texts
    pub bytes: usize,
}

fn spec_of(dialect: &str, config: Option<&J>) -> String {
    let mut fields = vec![
        ("dialect".to_owned(), J::Str(dialect.to_owned())),
        ("server".to_owned(), J::Null),
    ];
    if let Some(J::Obj(config)) = config {
        fields.extend(config.iter().cloned());
    }
    J::Obj(fields).text()
}

fn ask(label: String, spec: String, op: &str, args: String) -> Ask {
    Ask {
        label,
        spec,
        op: op.to_owned(),
        args,
        ladder: None,
        fits: None,
        scale: None,
        pilot: None,
        answers: false,
    }
}

/// The seam's argument key of an op's input (the ops the oracles hold).
pub fn input_key(op: &str) -> &'static str {
    match op {
        "query.render" | "query.renderInline" | "query.renderStatement" | "sharedRelationsInPlace" | "passed" => {
            "query"
        }
        "ddl.render" => "ddl",
        "dml.render" | "dml.renderStatement" => "dml",
        "deliver" => "payload",
        "csvLoad" => "load",
        _ => "",
    }
}

/// The ops that take the same input as `op`.
fn siblings(op: &str) -> &'static [&'static str] {
    match input_key(op) {
        "query" => QUERY_OPS,
        "dml" | "load" => &["dml.render", "dml.renderStatement", "csvLoad"],
        "ddl" => &["ddl.render"],
        "payload" => &["deliver"],
        _ => &["facts"],
    }
}

/// A call bent into none the shim makes: the spec, the op or the args.
fn bend(spec: &str, op: &str, args: &str, rng: &mut Rng, ops: &[&str]) -> (String, String, String, String) {
    let (s, o, a) = (spec.to_owned(), op.to_owned(), args.to_owned());
    match rng.below(24) {
        0 => (
            r#"{"dialect":"Oracle","server":null}"#.to_owned(),
            o,
            a,
            "an unknown dialect".to_owned(),
        ),
        1 => (
            r#"{"dialect":"duckdb"}"#.to_owned(),
            o,
            a,
            "a dialect in lower case".to_owned(),
        ),
        2 => (
            r#"{"dialect":"EngineStyleH2","server":null}"#.to_owned(),
            o,
            a,
            "a dialect that went".to_owned(),
        ),
        3 => (r#"{"dialect":null}"#.to_owned(), o, a, "a null dialect".to_owned()),
        4 => (r#"{"server":null}"#.to_owned(), o, a, "no dialect".to_owned()),
        5 => (
            s.replacen("\"server\":null", "\"server\":\"2.1.214\"", 1),
            o,
            a,
            "a server version".to_owned(),
        ),
        6 => (
            s.replacen('{', "{\"style\":\"upstream\",", 1),
            o,
            a,
            "a style".to_owned(),
        ),
        7 => (
            s.replacen('{', "{\"settings\":[],", 1),
            o,
            a,
            "an empty settings list".to_owned(),
        ),
        8 => (
            s.replacen(
                '{',
                "{\"settings\":[[\"MODE\",\"LEGACY\"],[\"DEFAULT_NULL_ORDERING\",\"HIGH\"]],",
                1,
            ),
            o,
            a,
            "legend-engine's settings".to_owned(),
        ),
        9 => {
            let (name, value) = (nasty_string(rng).text(), nasty_string(rng).text());
            (
                format!("{{\"dialect\":\"H2\",\"settings\":[[{name},{value}]]}}"),
                o,
                a,
                "H2 with a setting of no name".to_owned(),
            )
        }
        10 => {
            let name = *rng.pick(&[
                "MODE",
                "DEFAULT_NULL_ORDERING",
                "DATABASE_TO_UPPER",
                "CASE_INSENSITIVE_IDENTIFIERS",
                "x",
            ]);
            let value = *rng.pick(&[
                "LEGACY",
                "REGULAR",
                "HIGH",
                "LOW",
                "FIRST",
                "LAST",
                "PostgreSQL",
                "TRUE",
                "",
                "\u{0}",
            ]);
            (
                format!(
                    "{{\"dialect\":\"H2\",\"server\":null,\"settings\":[[\"{name}\",{}]]}}",
                    J::Str(value.to_owned()).text()
                ),
                o,
                a,
                format!("H2 with {name}={value:?}"),
            )
        }
        11 => (
            r#"{"dialect":"H2","settings":[["MODE"],"x",["a","b","c"],[1,2],null]}"#.to_owned(),
            o,
            a,
            "malformed settings".to_owned(),
        ),
        12 => (
            format!("{}{}{}", "[".repeat(600), s, "]".repeat(600)),
            o,
            a,
            "a spec 600 deep".to_owned(),
        ),
        13 => (text_mutation(spec, rng).0, o, a, "a spec's text mutated".to_owned()),
        14 => (s, "query.Render".to_owned(), a, "an op in another case".to_owned()),
        15 => (s, String::new(), a, "an empty op".to_owned()),
        16 => (s, format!("{op}\u{0}x"), a, "an op with a NUL".to_owned()),
        17 => (
            s,
            rng.pick(&[
                "forServer",
                "failingStatement",
                "engine.render",
                "raw",
                "fromEngineText",
                "\u{1F600}",
            ])
            .to_string(),
            a,
            "an op that went".to_owned(),
        ),
        18 => (s, rng.pick(ops).to_string(), a, "another op over these args".to_owned()),
        19 => (s, o, "[]".to_owned(), "args that are an array".to_owned()),
        20 => (s, o, "{}".to_owned(), "empty args".to_owned()),
        21 => (s, o, "null".to_owned(), "null args".to_owned()),
        22 => (s, o, String::new(), "no args".to_owned()),
        _ => {
            let key = input_key(op);
            (
                s,
                o,
                a.replacen(&format!("\"{key}\":"), "\"x\":", 1),
                "args under another key".to_owned(),
            )
        }
    }
}

/// A line of the oracles, read: its dialect, configuration, op and input.
struct Line {
    dialect: String,
    config: Option<J>,
    op: String,
    mir: J,
}

fn read_line(line: &str) -> Line {
    let doc = parse_with_depth(line, READ_UNTIL_S3 + 8).unwrap_or_else(|e| panic!("{e}: {}", head(line, 200)));
    let doc = doc.as_obj().expect("an oracle line is an object");
    Line {
        dialect: doc.str("dialect").expect("a line's dialect").to_owned(),
        config: doc.get_or_null("config").map(J::of),
        op: doc.str("op").expect("a line's op").to_owned(),
        mir: J::of(doc.get("mir").expect("a line's mir")),
    }
}

/// The line's first fields as text, without reading it: `(dialect, op, kind)`.
fn line_head(line: &str) -> (&str, &str, &str) {
    let field = |name: &str| {
        let key = format!("\"{name}\":\"");
        let from = line[..line.len().min(4_000)].find(&key).map(|at| at + key.len());
        from.map_or("", |from| &line[from..from + line[from..].find('"').unwrap_or(0)])
    };
    (field("dialect"), field("op"), field("kind"))
}

/// The case of oracle line `s` (among the size's lines), round `round`.
fn line_case(index: usize, s: usize, round: usize, line: &str, pool: &Pool) -> Case {
    let read = read_line(line);
    let mut rng = Rng::of(SEED, s as u64, round as u64);
    let kind = (s + 7 * round) % KINDS;
    let key = input_key(&read.op);
    let own = if DIALECTS.contains(&read.dialect.as_str()) {
        read.dialect.clone()
    } else {
        rng.pick(DIALECTS).to_string()
    };
    let spec = spec_of(&own, read.config.as_ref());
    let mut asks = Vec::new();
    let what;
    // a multiplied input's pilots, its copies and the groups its asks took
    let mut multiplied: Option<(Vec<String>, usize, u32)> = None;
    if key.is_empty() {
        // `facts`: no input; its args are not read
        let (text, did) = text_mutation("{}", &mut rng);
        what = format!("line {s} ({own} {}), round {round}: {did}", read.op);
        asks.push(ask(format!("{own} {}", read.op), spec.clone(), &read.op, text));
    } else {
        let before = rng.clone();
        let (did, args, copies) = mutate(kind, &read.mir, key, &mut rng, pool, None);
        // a multiplying mutation of more copies than the pilots': the same mutation with 2, 3, 4 and 5 copies first
        let pilots: Vec<String> = if copies > PILOTS[3] {
            PILOTS
                .iter()
                .map(|cap| mutate(kind, &read.mir, key, &mut before.clone(), pool, Some(*cap)).1)
                .collect()
        } else {
            Vec::new()
        };
        what = format!("line {s} ({own} {}), round {round}: {did}", read.op);
        let other = rng.pick(DIALECTS).to_string();
        let sibling = *rng.pick(siblings(&read.op));
        let mut groups = 0;
        let mut push = |asks: &mut Vec<Ask>, label: String, spec: String, op: &str| {
            for (stage, (few, text)) in PILOTS.iter().zip(&pilots).enumerate() {
                let mut pilot = ask(format!("{label}, a pilot of {few}"), spec.clone(), op, text.clone());
                pilot.pilot = Some((groups, stage as u8, *few));
                asks.push(pilot);
            }
            let mut whole = ask(label, spec, op, args.clone());
            if !pilots.is_empty() {
                whole.pilot = Some((groups, 4, copies));
            }
            asks.push(whole);
            groups += 1;
        };
        push(&mut asks, format!("{own} {}", read.op), spec.clone(), &read.op);
        if sibling != read.op {
            push(&mut asks, format!("{own} {sibling}"), spec.clone(), sibling);
        }
        if kind == 0 {
            // the oracle's own input: at two more dialects it was never asked at
            let third = rng.pick(DIALECTS).to_string();
            push(&mut asks, format!("{third} {sibling}"), spec_of(&third, None), sibling);
        }
        push(
            &mut asks,
            format!("{other} {}", read.op),
            spec_of(&other, None),
            &read.op,
        );
        if !pilots.is_empty() {
            multiplied = Some((pilots, copies, groups));
        }
    }
    if rng.one_in(8) {
        let first = asks.iter().find(|a| a.pilot.is_none_or(|p| p.1 == 4)).expect("an ask");
        let same = first.args.clone();
        let (spec, op, args, did) = bend(&first.spec, &first.op, &first.args, &mut rng, &OPS[..OPS_UNTIL_S4]);
        match &multiplied {
            // the multiplied input at a spec and an op of the bend's (an H2 of other settings, another op): a group
            // of its own, with its own pilots -- the growth is the dialect's
            Some((pilots, copies, group)) if args == same => {
                for (stage, (few, text)) in PILOTS.iter().zip(pilots).enumerate() {
                    let mut pilot = ask(
                        format!("bent: {did}, a pilot of {few}"),
                        spec.clone(),
                        &op,
                        text.clone(),
                    );
                    pilot.pilot = Some((*group, stage as u8, *few));
                    asks.push(pilot);
                }
                let mut whole = ask(format!("bent: {did}"), spec, &op, args);
                whole.pilot = Some((*group, 4, *copies));
                asks.push(whole);
            }
            _ => asks.push(ask(format!("bent: {did}"), spec, &op, args)),
        }
    }
    let bytes = asks.iter().map(|a| a.args.len()).sum();
    Case {
        index,
        what,
        asks,
        bytes,
    }
}

// ---- the later ops' cases (the ops named since stage S step S4: `OPS[OPS_UNTIL_S4..OPS_UNTIL_R]`)

/// A line of the ops oracles (`LITE_OPS_ORACLES`: rust/oracles/mir/ops-*.jsonl, whose `mir` is an op's argument, not
/// always a MIR) as the seam is asked it: the seam's op and its args, as the differential maps them
/// (`tests/dialect_differential.rs`, `ops_seam`). `None`: not one of the later ops.
fn later_op(op: &str, mir: &J) -> Option<(&'static str, J)> {
    let under = |key: &str| J::Obj(vec![(key.to_owned(), mir.clone())]);
    let (op, args) = match op {
        "inlineRows" => ("inlineRows", under("payload")),
        "quotedIdentifier" => ("quotedIdentifier", mir.clone()),
        "operandsInAQuery" => ("operandsInAQuery", J::Obj(Vec::new())),
        "ddlSpelling.engineText" | "ddlSpelling.sized" | "ddlSpelling.scaled" => {
            ("ddlSpelling.engineText", under("type"))
        }
        "ddlSpelling.unspelled" => ("ddlSpelling.unspelled", mir.clone()),
        "h2.settings" => ("h2.settings", mir.clone()),
        "h2.freedByTheEngine" => ("h2.freedByTheEngine", J::Obj(Vec::new())),
        "duckdb.joinCondition" => ("duckdb.joinCondition", mir.clone()),
        "catalogModel.database" => ("catalogModel.database", mir.clone()),
        "catalogModel.several" => ("catalogModel.several", mir.clone()),
        "catalogModel.copyConversions" => ("catalogModel.copyConversions", mir.clone()),
        "catalogModel.ident" => ("catalogModel.ident", under("name")),
        "catalogModel.sqlIdent" => ("catalogModel.sqlIdent", under("name")),
        _ => return None,
    };
    debug_assert!(OPS[OPS_UNTIL_S4..OPS_UNTIL_R].contains(&op));
    Some((op, args))
}

/// Whether the oracle line's op is a later op's (its head alone, the line unread).
fn later_head(op: &str) -> bool {
    OPS[OPS_UNTIL_S4..OPS_UNTIL_R].contains(&op) || matches!(op, "ddlSpelling.sized" | "ddlSpelling.scaled")
}

/// A later op's args mutated: the args object is itself the tree (under no key, as a template's is), one mutation of
/// kind `kind` (0: as it stands; 19: its text; 18: two to four steps), a multiplying step of at most the pilots'
/// copies. What was done and the args' text.
fn mutate_args(kind: usize, root: &J, rng: &mut Rng, pool: &Pool) -> (String, String) {
    if kind == 0 {
        return ("as the oracle holds it".to_owned(), root.text());
    }
    let text_of = |rng: &mut Rng| {
        let (text, did) = text_mutation(&root.text(), rng);
        (format!("text: {did}"), text)
    };
    if kind == 19 {
        return text_of(rng);
    }
    let mut tree = root.clone();
    let mut done = Vec::new();
    let steps = if kind == 18 { 2 + rng.below(3) } else { 1 };
    for step in 0..steps {
        let mut k = if kind == 18 { 1 + rng.below(17) } else { kind };
        // a kind the tree has no place for: the next one that has
        for _ in 0..17 {
            let mut many = Many {
                cap: Some(PILOTS[3]),
                asked: 0,
            };
            let budget = MAX_BYTES / (steps - step);
            if let Some(what) = tree_mutation(k, &mut tree, "", rng, pool, budget, &mut many) {
                done.push(what);
                break;
            }
            k = k % 17 + 1;
        }
    }
    let text = tree.text();
    if done.is_empty() || text.len() > 4 * MAX_BYTES {
        return text_of(rng);
    }
    (done.join("; "), text)
}

/// The case of line `t` of the later ops' oracle lines: the line's args mutated, asked at the line's dialect and
/// configuration and at another dialect; the line as it stands (kind 0) also at a third; about one case in eight
/// again as a call bent into none the shim makes (another op of all the seam's over these args among them).
fn later_line_case(index: usize, t: usize, line: &str, pool: &Pool) -> Case {
    let doc = parse_with_depth(line, READ_UNTIL_S3 + 8).unwrap_or_else(|e| panic!("{e}: {}", head(line, 200)));
    let doc = doc.as_obj().expect("an oracle line is an object");
    let dialect = doc.str("dialect").expect("a line's dialect");
    let config = doc.get_or_null("config").map(J::of);
    let held = doc.str("op").expect("a line's op");
    let (op, root) = later_op(held, &J::of(doc.get("mir").expect("a line's mir"))).expect("a later op's line");
    let answered = doc.get_or_null("answer").and_then(|a| a.as_obj().ok()).is_some_and(|a| a.get("ok").is_some());
    let mut rng = Rng::of(SEED, 0x4F50_5334, t as u64);
    let kind = t % KINDS;
    let own = if DIALECTS.contains(&dialect) {
        dialect.to_owned()
    } else {
        rng.pick(DIALECTS).to_string()
    };
    let (did, args) = mutate_args(kind, &root, &mut rng, pool);
    let other = rng.pick(DIALECTS).to_string();
    let mut asks = Vec::new();
    let mut first = ask(format!("{own} {op}"), spec_of(&own, config.as_ref()), op, args.clone());
    first.answers = kind == 0 && answered && own == dialect;
    asks.push(first);
    asks.push(ask(format!("{other} {op}"), spec_of(&other, None), op, args.clone()));
    if kind == 0 {
        let third = rng.pick(DIALECTS).to_string();
        asks.push(ask(format!("{third} {op}"), spec_of(&third, config.as_ref()), op, args.clone()));
    }
    if rng.one_in(8) {
        let (spec, bent_op, bent_args, did) = bend(&asks[0].spec, op, &args, &mut rng, &OPS[..OPS_UNTIL_R]);
        asks.push(ask(format!("bent: {did}"), spec, &bent_op, bent_args));
    }
    let bytes = asks.iter().map(|a| a.args.len()).sum();
    Case {
        index,
        what: format!("ops line {t} ({own} {op}), {did}"),
        asks,
        bytes,
    }
}

// ---- the fixed cases

const T_INT: &str = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":true}"#;
const T_BOOL: &str = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"BOOLEAN"},"nullable":true}"#;
const T_TEXT: &str = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"VARCHAR"},"nullable":true}"#;
const TABLE: &str = r#"{"_type":"table","name":"T","alias":"t0","outputs":[],"call":false,"storedTypes":{},"quoting":{"schema":false,"table":false}}"#;

fn lit(n: usize) -> String {
    format!(r#"{{"_type":"intLit","type":{T_INT},"value":{n}}}"#)
}

fn text_lit(s: &str) -> String {
    format!(r#"{{"_type":"stringLit","type":{T_TEXT},"value":"{s}"}}"#)
}

fn column(name: &str) -> String {
    format!(r#"{{"_type":"column","type":{T_INT},"table":"t0","name":"{name}","origin":"PHYSICAL"}}"#)
}

fn truth() -> String {
    format!(
        r#"{{"_type":"call","type":{T_BOOL},"fn":"EQUAL","args":[{},{}]}}"#,
        column("ID"),
        lit(1)
    )
}

fn call(name: &str, args: &[String]) -> String {
    format!(
        r#"{{"_type":"call","type":{T_INT},"fn":"{name}","args":[{}]}}"#,
        args.join(",")
    )
}

fn projections(exprs: &[String]) -> String {
    let all: Vec<String> = exprs
        .iter()
        .enumerate()
        .map(|(i, e)| format!(r#"{{"expr":{e},"alias":"c{i}","out":null}}"#))
        .collect();
    all.join(",")
}

fn select_of(projections: &str, from: &str, r#where: &str) -> String {
    format!(
        r#"{{"_type":"select","projections":[{projections}],"distinct":false,"from":{from},"where":{where},"groupBy":[],"orderBy":[],"limit":null,"outputs":[]}}"#
    )
}

fn select(expr: &str) -> String {
    select_of(&projections(&[expr.to_owned()]), TABLE, "null")
}

/// `open` x n, `core`, `close` x n.
fn nest(open: &str, core: &str, close: &str, n: usize) -> String {
    let mut out = String::with_capacity((open.len() + close.len()) * n + core.len());
    for _ in 0..n {
        out.push_str(open);
    }
    out.push_str(core);
    for _ in 0..n {
        out.push_str(close);
    }
    out
}

/// A nesting shape: its name, the op family it is asked at, and its query (or statement) at `n` levels.
struct Shape {
    name: &'static str,
    key: &'static str,
    build: fn(usize) -> String,
}

/// THE DEEPEST SHAPES (the brief: nested calls, selects, CTEs, unions, case chains -- and every other record of the
/// MIR that holds itself): each is asked at, just under and just past MirJson's 4,096 levels.
const SHAPES: &[Shape] = &[
    Shape {
        name: "groups",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(r#"{{"_type":"group","type":{T_INT},"inner":"#),
                &lit(1),
                "}",
                n,
            ))
        },
    },
    Shape {
        name: "calls of one argument",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(r#"{{"_type":"call","type":{T_INT},"fn":"ABS","args":["#),
                &column("ID"),
                "]}",
                n,
            ))
        },
    },
    Shape {
        name: "NOT calls in a filter",
        key: "query",
        build: |n| {
            let deep = nest(
                &format!(r#"{{"_type":"call","type":{T_BOOL},"fn":"NOT","args":["#),
                &truth(),
                "]}",
                n,
            );
            select_of(&projections(&[column("ID")]), TABLE, &deep)
        },
    },
    Shape {
        name: "PLUS chain to the left",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(r#"{{"_type":"call","type":{T_INT},"fn":"PLUS","args":["#),
                &column("ID"),
                &format!(",{}]}}", lit(1)),
                n,
            ))
        },
    },
    Shape {
        name: "PLUS chain to the right",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(r#"{{"_type":"call","type":{T_INT},"fn":"PLUS","args":[{},"#, lit(1)),
                &column("ID"),
                "]}",
                n,
            ))
        },
    },
    Shape {
        name: "AND chain in a filter",
        key: "query",
        build: |n| {
            let deep = nest(
                &format!(r#"{{"_type":"call","type":{T_BOOL},"fn":"AND","args":["#),
                &truth(),
                &format!(",{}]}}", truth()),
                n,
            );
            select_of(&projections(&[column("ID")]), TABLE, &deep)
        },
    },
    Shape {
        name: "CONCAT chain",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(r#"{{"_type":"call","type":{T_TEXT},"fn":"CONCAT","args":["#),
                &text_lit("a"),
                &format!(",{}]}}", text_lit("b")),
                n,
            ))
        },
    },
    Shape {
        name: "case chain in otherwise",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(
                    r#"{{"_type":"caseExpr","type":{T_INT},"whens":[{{"condition":{},"then":{}}}],"reason":"user","otherwise":"#,
                    truth(),
                    lit(1)
                ),
                &lit(2),
                "}",
                n,
            ))
        },
    },
    Shape {
        name: "case chain in then",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(
                    r#"{{"_type":"caseExpr","type":{T_INT},"whens":[{{"condition":{},"then":"#,
                    truth()
                ),
                &lit(2),
                &format!(r#"}}],"otherwise":{},"reason":"user"}}"#, lit(3)),
                n,
            ))
        },
    },
    Shape {
        name: "case chain in condition",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(r#"{{"_type":"caseExpr","type":{T_BOOL},"whens":[{{"condition":"#),
                &truth(),
                &format!(r#","then":{}}}],"otherwise":null,"reason":"user"}}"#, truth()),
                n,
            ))
        },
    },
    Shape {
        name: "casts",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(
                    r#"{{"_type":"cast","type":{T_INT},"target":{{"_type":"scalar","name":"BIGINT"}},"reason":"user","value":"#
                ),
                &column("ID"),
                "}",
                n,
            ))
        },
    },
    Shape {
        name: "selects in FROM",
        key: "query",
        build: |n| {
            nest(
                r#"{"_type":"select","projections":[],"distinct":false,"where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[],"from":{"_type":"subselect","alias":"s","frameName":null,"inner":"#,
                &select(&column("ID")),
                "}}",
                n,
            )
        },
    },
    Shape {
        name: "scalar subqueries",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(
                    r#"{{"_type":"scalarSubquery","type":{T_INT},"subquery":{{"_type":"select","distinct":false,"from":{TABLE},"where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[],"projections":[{{"alias":"v","out":null,"expr":"#
                ),
                &column("ID"),
                "}]}}",
                n,
            ))
        },
    },
    Shape {
        name: "EXISTS in a filter",
        key: "query",
        build: |n| {
            let deep = nest(
                &format!(
                    r#"{{"_type":"exists","type":{T_BOOL},"subquery":{{"_type":"select","projections":[],"distinct":false,"from":{TABLE},"groupBy":[],"orderBy":[],"limit":null,"outputs":[],"where":"#
                ),
                &truth(),
                "}}",
                n,
            );
            select_of(&projections(&[column("ID")]), TABLE, &deep)
        },
    },
    Shape {
        name: "IN subqueries",
        key: "query",
        build: |n| {
            let deep = nest(
                &format!(
                    r#"{{"_type":"inSubquery","type":{T_BOOL},"value":{},"subquery":{{"_type":"select","projections":[{}],"distinct":false,"from":{TABLE},"groupBy":[],"orderBy":[],"limit":null,"outputs":[],"where":"#,
                    column("ID"),
                    projections(&[column("ID")])
                ),
                &truth(),
                "}}",
                n,
            );
            select_of(&projections(&[column("ID")]), TABLE, &deep)
        },
    },
    Shape {
        name: "CTEs in the body",
        key: "query",
        build: |n| {
            nest(
                &format!(
                    r#"{{"_type":"with","recursive":false,"ctes":[{{"name":"c","materialized":false,"query":{}}}],"body":"#,
                    select(&column("ID"))
                ),
                &select(&column("ID")),
                "}",
                n,
            )
        },
    },
    Shape {
        name: "CTEs in a definition",
        key: "query",
        build: |n| {
            nest(
                &format!(
                    r#"{{"_type":"with","recursive":false,"body":{},"ctes":[{{"name":"c","materialized":false,"query":"#,
                    select(&column("ID"))
                ),
                &select(&column("ID")),
                "}]}",
                n,
            )
        },
    },
    Shape {
        name: "unions to the left",
        key: "query",
        build: |n| {
            nest(
                r#"{"_type":"union","all":true,"outputs":[],"branches":["#,
                &select(&column("ID")),
                &format!(",{}]}}", select(&column("ID"))),
                n,
            )
        },
    },
    Shape {
        name: "unions to the right",
        key: "query",
        build: |n| {
            nest(
                &format!(
                    r#"{{"_type":"union","all":false,"outputs":[],"branches":[{},"#,
                    select(&column("ID"))
                ),
                &select(&column("ID")),
                "]}",
                n,
            )
        },
    },
    Shape {
        name: "joins to the left",
        key: "query",
        build: |n| {
            let deep = nest(
                r#"{"_type":"join","kind":"INNER","outputs":[],"left":"#,
                TABLE,
                &format!(r#","right":{TABLE},"on":{}}}"#, truth()),
                n,
            );
            select_of(&projections(&[column("ID")]), &deep, "null")
        },
    },
    Shape {
        name: "joins to the right",
        key: "query",
        build: |n| {
            let deep = nest(
                &format!(
                    r#"{{"_type":"join","kind":"LEFT","outputs":[],"on":{},"left":{TABLE},"right":"#,
                    truth()
                ),
                TABLE,
                "}",
                n,
            );
            select_of(&projections(&[column("ID")]), &deep, "null")
        },
    },
    Shape {
        name: "array types",
        key: "query",
        build: |n| {
            let deep = nest(
                r#"{"_type":"array","element":"#,
                r#"{"_type":"scalar","name":"BIGINT"}"#,
                "}",
                n,
            );
            select(&format!(
                r#"{{"_type":"column","type":{{"_type":"typed","sqlType":{deep},"nullable":true}},"table":"t0","name":"xs","origin":"PHYSICAL"}}"#
            ))
        },
    },
    Shape {
        name: "struct types",
        key: "query",
        build: |n| {
            let deep = nest(
                r#"{"_type":"struct","fields":[{"name":"f","type":"#,
                r#"{"_type":"scalar","name":"BIGINT"}"#,
                "}]}",
                n,
            );
            select(&format!(
                r#"{{"_type":"nullLit","type":{{"_type":"typed","sqlType":{deep},"nullable":true}}}}"#
            ))
        },
    },
    Shape {
        name: "array literals",
        key: "query",
        build: |n| {
            select(&nest(
                r#"{"_type":"arrayLit","type":{"_type":"unknown"},"elements":["#,
                &lit(1),
                "]}",
                n,
            ))
        },
    },
    Shape {
        name: "struct literals",
        key: "query",
        build: |n| {
            select(&nest(
                r#"{"_type":"structLit","type":{"_type":"unknown"},"fields":[{"name":"f","declared":null,"value":"#,
                &lit(1),
                "}]}",
                n,
            ))
        },
    },
    Shape {
        name: "struct reads",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(r#"{{"_type":"structGet","type":{T_INT},"field":"f","source":"#),
                &column("s"),
                "}",
                n,
            ))
        },
    },
    Shape {
        name: "lambdas",
        key: "query",
        build: |n| {
            select(&nest(
                &format!(
                    r#"{{"_type":"call","type":{{"_type":"unknown"}},"fn":"LIST_TRANSFORM","args":[{},{{"_type":"lambda","type":{{"_type":"unknown"}},"params":["e"],"body":"#,
                    column("xs")
                ),
                &column("e"),
                "}]}",
                n,
            ))
        },
    },
    Shape {
        name: "a delete's filter",
        key: "dml",
        build: |n| {
            let deep = nest(
                &format!(r#"{{"_type":"group","type":{T_BOOL},"inner":"#),
                &truth(),
                "}",
                n,
            );
            format!(
                r#"{{"_type":"deleteWhere","schema":null,"table":"T","quoting":{{"schema":false,"table":false}},"alias":"t0","storedTypes":{{}},"where":{deep}}}"#
            )
        },
    },
    Shape {
        name: "an insert's query",
        key: "dml",
        build: |n| {
            let deep = nest(
                r#"{"_type":"select","projections":[],"distinct":false,"where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[],"from":{"_type":"subselect","alias":"s","frameName":null,"inner":"#,
                &select(&column("ID")),
                "}}",
                n,
            );
            format!(
                r#"{{"_type":"insertSelect","schema":null,"table":"T","quoting":{{"schema":false,"table":false}},"columns":["ID"],"quotedColumns":[],"query":{deep}}}"#
            )
        },
    },
];

/// A deep or wide shape's args at `n` levels, by its name.
pub fn shape_text(name: &str, n: usize) -> String {
    let deep = SHAPES.iter().find(|s| s.name == name).map(|s| (s.key, (s.build)(n)));
    let wide = WIDES.iter().find(|s| s.name == name).map(|s| ("query", (s.build)(n)));
    let (key, input) = deep.or(wide).expect("a shape of that name");
    format!("{{\"{key}\":{input}}}")
}

/// The JSON nesting of a text (strings skipped).
fn depth_of(text: &str) -> usize {
    let (mut depth, mut deepest, mut quoted, mut escaped) = (0usize, 0usize, false, false);
    for b in text.bytes() {
        if quoted {
            match b {
                _ if escaped => escaped = false,
                b'\\' => escaped = true,
                b'"' => quoted = false,
                _ => {}
            }
        } else {
            match b {
                b'"' => quoted = true,
                b'{' | b'[' => {
                    depth += 1;
                    deepest = deepest.max(depth);
                }
                b'}' | b']' => depth -= 1,
                _ => {}
            }
        }
    }
    deepest
}

/// The levels of JSON the seam read until stage S step S3 (`lite_sql::MAX_DEPTH` then): the oracles' lines nest no
/// deeper, and the fixed shapes are still asked at and around it (the calling thread's own depth on lite-ffi's
/// worker, `lite_dialect::stack::FAST_LEVELS`: the deepest call answered without a thread of its own).
pub const READ_UNTIL_S3: usize = 4_096;

/// The levels of JSON the seam reads of the shape: [`MAX_JSON_DEPTH`] where the nesting is a type's own,
/// [`MAX_DEPTH`] otherwise (the seam counts a type's nesting apart: main's Java was measured to answer array types
/// to 131,079 levels and struct types to 393,223 with no limit found).
fn limit_of(shape: &Shape) -> usize {
    if matches!(shape.name, "array types" | "struct types") {
        MAX_JSON_DEPTH
    } else {
        MAX_DEPTH
    }
}

/// The most levels of the shape whose JSON nests `limit` deep.
fn deepest(shape: &Shape, limit: usize) -> usize {
    // measured where the nesting is the deepest part of the text
    let (one, two) = (depth_of(&(shape.build)(100)), depth_of(&(shape.build)(101)));
    let per = two - one;
    let base = one - 100 * per;
    (limit - base) / per
}

/// THE CELLS NOT ASKED AT THE SEAM'S LIMIT: a shape at the limit is 4 to 16 times deeper than main's Java was
/// measured to answer it, and on these dialects a pass's work grows as the square of the nesting, so the call at the
/// limit is over this test's bounds (MEASURED natively, release, 2026-12-24,
/// `docs/rust-port/sql-fuzz/s3.limit-cells.tsv`: over 20 s, over 2 GiB, or a refusal for the answer's size). Each is
/// asked at the depth the seam read until S3 (the levels around [`READ_UNTIL_S3`]) and held at main's own deepest
/// answer by the frozen file of them (`the_seam_answers_mains_deepest_answers`); the cost at the limit is listed
/// open (docs/rust-port/SQL_FUZZ.md, round 4).
const HEAVY_AT_THE_LIMIT: &[(&str, &[&str])] = &[
    // the answer itself is 911 MB (each definition written under the next); 3 GiB
    (
        "CTEs in a definition",
        &[
            "DuckDb", "H2", "Postgres", "SQLite", "Trino", "Databricks", "ClickHouse", "BigQuery", "Snowflake", "MariaDb",
            "MySql",
        ],
    ),
    ("CTEs in the body", &["Snowflake"]),
    ("EXISTS in a filter", &["SQLite", "MongoDb", "BigQuery", "ClickHouse"]),
    ("IN subqueries", &["SQLite", "MongoDb", "BigQuery", "ClickHouse"]),
    ("case chain in condition", &["ClickHouse"]),
    ("joins to the left", &["MongoDb"]),
    ("lambdas", &["MariaDb", "MySql", "SQLite", "BigQuery", "Snowflake"]),
    ("scalar subqueries", &["SQLite", "MongoDb", "BigQuery", "Trino"]),
    ("selects in FROM", &["Trino", "Databricks", "MariaDb", "MySql", "BigQuery"]),
    ("struct types", &["Trino"]),
];

fn heavy_at_the_limit(shape: &str, dialect: &str) -> bool {
    HEAVY_AT_THE_LIMIT
        .iter()
        .any(|(s, dialects)| *s == shape && dialects.contains(&dialect))
}

/// What a call gave, for [`depth_answers`]: the answer's JSON, or the refusal's class and message.
pub type Called = Result<String, (String, String)>;

/// THE CELLS OF MAIN'S DEEPEST ANSWERS THIS LIBRARY DOES NOT ANSWER IN THE TEST'S MEMORY: NONE (stage S step S3,
/// round 5). There were eight (nested subqueries, lambdas and selects in FROM at BigQuery and MongoDb: a copy of each
/// nested select, subquery or lambda body was held while the ones under it were worked, so the memory grew as the
/// square of the nesting, 8.5 to 27 GiB at main's depth). The copies are gone (BigQuery's `modes_counted` and
/// `lambda_body` read the tree where it stands, MongoDb's `Subqueries` reads its subqueries where they stand): each
/// of the eight is asked and is main's answer, at 60 to 278 MiB natively (MEASURED, release, 2026-12-29). The test
/// still counts the list: a cell put here that the file does not hold fails it.
pub const OVER_MEMORY_AT_MAINS_DEPTH: &[(&str, &str)] = &[];

/// MAIN'S DEEPEST ANSWERS ARE THE SEAM'S (stage S step S3, round 2): `rust/oracles/mir/depth-answers.tsv.zst`
/// (`LITE_DEPTH_ANSWERS` names it decompressed) holds, for each deep shape and each dialect, the args the JVM's shim
/// hands the library for the shape at the deepest nesting main's Java was measured to end properly on, and what
/// main's own dialect gave there: its SQL's bytes and their hash, or its refusal's class and message
/// (`rust/oracles/mir/depth_answers.py`, `DepthMain.java`). Each is asked of `call` (the seam, or the C boundary)
/// on a thread of an ordinary stack and must be main's, byte for byte.
///
/// THE TWO LITERAL SHAPES AT MAIN'S OWN DEPTH (stage S step S4): the rows whose levels say `tabled`
/// (`rust/oracles/mir/DepthLiterals.java`) carry the seam's type table, so their text is as long as the nest: struct
/// literals to 17,600 nested (MongoDb), array literals to 20,544 (Trino and four more), each dialect at main's own
/// deepest answer, and a type held twice a level (40 levels at the seven dialects whose Java reads no type through;
/// 17,600 at MongoDb). The rows frozen at 1,000 nested (`capped`, each type in place) stay.
pub fn depth_answers(name: &str, call: &(dyn Fn(&str, &str, &str) -> Called + Sync)) {
    let Ok(path) = std::env::var("LITE_DEPTH_ANSWERS") else {
        println!("[{name}] LITE_DEPTH_ANSWERS is not set: main's deepest answers are not asked");
        return;
    };
    let jobs: usize = std::env::var("LITE_FUZZ_JOBS")
        .ok()
        .map(|j| j.parse().expect("LITE_FUZZ_JOBS is a number"))
        .unwrap_or(4);
    let file = BufReader::new(std::fs::File::open(&path).unwrap_or_else(|e| panic!("{path}: {e}")));
    let (send, receive) = mpsc::sync_channel::<String>(1);
    let receive = std::sync::Mutex::new(receive);
    // texts, cells, same, skipped for memory, refused for depth where main refuses otherwise; the different
    let totals = std::sync::Mutex::new(([0usize; 5], Vec::<String>::new(), BTreeSet::<(String, String)>::new()));
    std::thread::scope(|scope| {
        for _ in 0..jobs {
            std::thread::Builder::new()
                // an answer is as deep as its query (a statement's raise sites carry MIR): parsed on this stack
                .stack_size(1 << 30)
                .spawn_scoped(scope, || {
                    loop {
                        let line = match receive.lock().unwrap().recv() {
                            Ok(line) => line,
                            Err(_) => return,
                        };
                        let f: Vec<&str> = line.splitn(6, '\t').collect();
                        assert_eq!(f.len(), 6, "{path}: a line of {} fields", f.len());
                        let (shape, levels, op, answers, args) = (f[0], f[1], f[3], f[4], f[5]);
                        assert_eq!(depth_of(args).to_string(), f[2], "{shape} x{levels}: the args' levels of JSON");
                        // a text past the seam's limit: main ended it properly by REFUSING the statement whatever its
                        // depth (a DML statement at a dialect with no spelling of it: asked to the measurement's
                        // cap, 131,072 levels); the seam refuses it for its depth first -- error-only, listed
                        let past_the_limit = f[2].parse::<usize>().expect("levels") > MAX_DEPTH + 1
                            && !matches!(shape, "array types" | "struct types");
                        let (mut cells, mut same, mut skipped, mut refused) = (0, 0, Vec::new(), 0);
                        let mut different = Vec::new();
                        for answer in answers.split(";;") {
                            let (dialect, mains) = answer.split_once('=').expect("Dialect=answer");
                            cells += 1;
                            if OVER_MEMORY_AT_MAINS_DEPTH.contains(&(shape, dialect)) {
                                skipped.push((shape.to_owned(), dialect.to_owned()));
                                continue;
                            }
                            let got = match call(&spec_of(dialect, None), op, args) {
                                Ok(json) => {
                                    let node = parse_with_depth(&json, MAX_JSON_DEPTH + 64)
                                        .unwrap_or_else(|e| panic!("{shape} x{levels} {dialect}: the answer: {e}"));
                                    // args that carry the seam's type table (a row whose levels say `tabled`:
                                    // DepthLiterals.java) are answered with one, the answer inside it
                                    let node = match node {
                                        Node::Obj(o) if levels.ends_with(" tabled") => {
                                            assert!(
                                                o.get("types").is_some(),
                                                "{shape} x{levels} {dialect}: asked with a table, answered with none"
                                            );
                                            o.get("answer")
                                                .unwrap_or_else(|| panic!("{shape} x{levels} {dialect}: no answer"))
                                                .clone()
                                        }
                                        other => other,
                                    };
                                    let sql = match &node {
                                        Node::Str(sql) => sql.clone(),
                                        other => other
                                            .as_obj()
                                            .and_then(|o| o.str("sql"))
                                            .unwrap_or_else(|e| panic!("{shape} x{levels} {dialect}: {e}"))
                                            .to_owned(),
                                    };
                                    format!("A {} {:016x}", sql.len(), fnv(sql.bytes()))
                                }
                                Err((class, message)) => {
                                    // as DepthMain writes main's: one line, cut at 160 chars
                                    let message = message.replace('\n', "\\n").replace('\t', " ");
                                    let cut = if message.chars().count() > 160 {
                                        format!("{}...", message.chars().take(160).collect::<String>())
                                    } else {
                                        message
                                    };
                                    format!("E {class}: {cut}")
                                }
                            };
                            if got == mains {
                                same += 1;
                            } else if past_the_limit
                                && mains.starts_with("E ")
                                && got.starts_with(&format!("E java.lang.StackOverflowError: {TOO_DEEP}"))
                            {
                                refused += 1;
                            } else {
                                different.push(format!(
                                    "{shape} x{levels} at {dialect} {op}: main {mains} / here {}",
                                    head(&got, 300)
                                ));
                            }
                        }
                        let mut t = totals.lock().unwrap();
                        t.0[0] += 1;
                        t.0[1] += cells;
                        t.0[2] += same;
                        t.0[3] += skipped.len();
                        t.0[4] += refused;
                        t.1.extend(different);
                        t.2.extend(skipped);
                    }
                })
                .expect("a worker's thread");
        }
        for line in file.lines() {
            let line = line.unwrap_or_else(|e| panic!("{path}: {e}"));
            if !line.starts_with('#') && !line.is_empty() {
                send.send(line).expect("a worker takes the line");
            }
        }
        drop(send);
    });
    let (n, different, skipped) = totals.into_inner().unwrap();
    println!(
        "[{name}] main's deepest answers: {} texts, {} cells: {} the same, {} not asked (their memory at main's depth, \
         listed), {} refused for their depth where main refuses the statement at any depth (error-only, listed), {} \
         different",
        n[0],
        n[1],
        n[2],
        n[3],
        n[4],
        different.len()
    );
    for d in &different {
        println!("[{name}] DIFFERENT {d}");
    }
    assert!(different.is_empty(), "{} of main's deepest answers are not the seam's", different.len());
    let listed: BTreeSet<(String, String)> = OVER_MEMORY_AT_MAINS_DEPTH
        .iter()
        .map(|(s, d)| ((*s).to_owned(), (*d).to_owned()))
        .collect();
    assert_eq!(skipped, listed, "the cells listed for their memory are the file's");
    assert!(n[1] >= 300, "the file holds main's cells: {}", n[1]);
    // the two DML shapes at the nine dialects that spell no such statement
    assert_eq!(n[4], 18, "the cells refused for their depth where main refuses otherwise");
}

/// THE LITERAL PICK'S NESTS ARE ANSWERED AS MAIN ANSWERS THEM (stage S step S3, round 3):
/// `rust/oracles/mir/pick-answers.tsv` (`LITE_PICK_ANSWERS` names it) holds main's Java's answer -- its SQL's bytes and
/// their hash, or its error -- at nests of literal picks, each at a stated JVM heap (`DepthMain.java`'s `hash`, main's
/// jars; the input is `rust/oracles/mir/pick_inputs.py`'s, named by its arguments and made here from them). Main
/// holds the pick's one position object under every arm, so its tree is linear in the nesting and it answers as far
/// as its heap holds the text; the seam shares the arms past `lite_dialect::carrier::PICK_SHARED_FROM` and answers
/// the same nests, byte for byte, natively and so at any heap.
///
/// A row: the input (`pick_inputs.py`'s arguments), the dialect, the op, main's heap, main's end (`A <chars> <fnv1a64>`
/// or `E <class>: <message>`), THE NEST'S ARMS (what a walk of it visits: the row's cost; 0 where a fold drops the
/// nest unwalked) and, where main's heap ended it, the chars of the answer main gives with the heap for it.
///
/// The lane asks the rows of at most `LITE_PICK_ANSWERS_ARMS` arms (default 200,000: the nests of 16 levels at every
/// dialect that writes or binds the pick, the nests a fold drops at any depth); `LITE_PICK_ANSWERS_ARMS=all` asks
/// every row (the record's run: a text of 1.6 GB, minutes, alone), and there a row where main ended with its
/// writer's own limit (`Required array length ... is too large`) is refused with main's class, while a row where
/// main ran out of its heap is answered (a nest main answers at a larger heap: the row says which).
pub fn pick_answers(name: &str, call: &(dyn Fn(&str, &str, &str) -> Called + Sync)) {
    let Ok(path) = std::env::var("LITE_PICK_ANSWERS") else {
        println!("[{name}] LITE_PICK_ANSWERS is not set: main's answers at the literal pick's nests are not asked");
        return;
    };
    let most: u64 = match std::env::var("LITE_PICK_ANSWERS_ARMS").as_deref() {
        Ok("all") => u64::MAX,
        Ok(n) => n.parse().expect("LITE_PICK_ANSWERS_ARMS is a number or 'all'"),
        Err(_) => 200_000,
    };
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{path}: {e}"));
    let (mut rows, mut same, mut answered_past_heap, mut ended, mut not_asked) = (0, 0, 0, 0, 0);
    let mut different = Vec::new();
    for line in text.lines().filter(|l| !l.starts_with('#') && !l.is_empty()) {
        let f: Vec<&str> = line.split('\t').collect();
        assert!(f.len() >= 6, "{path}: a line of {} fields: {line}", f.len());
        let (input, dialect, op, xmx, mains) = (f[0], f[1], f[2], f[3], f[4]);
        let arms: u64 = f[5].parse().unwrap_or_else(|_| panic!("{path}: arms: {line}"));
        rows += 1;
        // what main wrote, or would have written with the heap for it (the row's seventh field)
        let chars: u64 = match mains.strip_prefix("A ") {
            Some(a) => a.split(' ').next().expect("A chars fnv").parse().expect("chars"),
            None => f.get(6).and_then(|c| c.parse().ok()).unwrap_or(u64::MAX),
        };
        if arms > most {
            not_asked += 1;
            continue;
        }
        let args = pick_input(input);
        let started = Instant::now();
        let got = match call(&spec_of(dialect, None), op, &args) {
            Ok(json) => {
                let (n, h) = sql_hashed(&json);
                format!("A {n} {h:016x}")
            }
            Err((class, message)) => format!("E {class}: {}", head(&message.replace('\n', "\\n"), 160)),
        };
        let at = format!("{input} at {dialect} {op} (main at -Xmx{xmx})");
        if mains.starts_with("A ") {
            if got == mains {
                same += 1;
            } else {
                different.push(format!("{at}: main {mains} / here {}", head(&got, 300)));
            }
        } else if mains.contains("java.lang.OutOfMemoryError: Java heap space") {
            // main's heap ended it: the nest is one main answers with more heap, and the row holds that answer's
            // chars; here it is answered whatever the heap
            if got.starts_with(&format!("A {chars} ")) {
                answered_past_heap += 1;
            } else {
                different.push(format!("{at}: main {mains} ({chars} chars with the heap) / here {}", head(&got, 300)));
            }
        } else if mains.contains("java.lang.OutOfMemoryError: Required array length") {
            // main's writer ended it (a `StringBuilder` holds no more): the seam's writer cap, main's class
            if got.starts_with("E java.lang.OutOfMemoryError: ") {
                ended += 1;
            } else {
                different.push(format!("{at}: main {mains} / here {}", head(&got, 300)));
            }
        } else {
            different.push(format!("{at}: main {mains}: a row of no kind this test knows"));
        }
        println!("[{name}] pick {at}: {} in {:.1} s", head(&got, 80), started.elapsed().as_secs_f64());
    }
    println!(
        "[{name}] main's answers at the literal pick's nests: {rows} rows: {same} the same, {answered_past_heap} \
         answered where main's heap ended it, {ended} ended where main's writer ends, {not_asked} not asked (a nest \
         of more than {most} arms: LITE_PICK_ANSWERS_ARMS=all asks them), {} different",
        different.len()
    );
    for d in &different {
        println!("[{name}] DIFFERENT {d}");
    }
    assert!(different.is_empty(), "{} of main's answers at the pick's nests are not the seam's", different.len());
    assert!(same >= 8, "the lane asks main's small cells: {same}");
    if most == u64::MAX {
        assert_eq!(not_asked, 0);
        assert!(answered_past_heap >= 1 && ended >= 1, "the record's run reaches main's heap rows and its writer's row");
    }
}

/// The `sql` member of an answer (or the answer, where it is a string): its UTF-8 bytes counted and hashed as they
/// are unescaped, with no second copy of the text (an answer here is up to 1.7 GB).
fn sql_hashed(json: &str) -> (u64, u64) {
    let b = json.as_bytes();
    let mut i = if b.first() == Some(&b'"') {
        1
    } else {
        let key = b"\"sql\":\"";
        b.windows(key.len()).position(|w| w == key).expect("an answer's sql member") + key.len()
    };
    let (mut h, mut n) = (0xcbf2_9ce4_8422_2325u64, 0u64);
    let mut put = |c: u8| {
        h = (h ^ u64::from(c)).wrapping_mul(0x0000_0100_0000_01b3);
        n += 1;
    };
    loop {
        match b[i] {
            b'"' => break,
            b'\\' => {
                i += 1;
                match b[i] {
                    b'n' => put(b'\n'),
                    b't' => put(b'\t'),
                    b'r' => put(b'\r'),
                    b'b' => put(8),
                    b'f' => put(12),
                    b'u' => {
                        let v = u32::from_str_radix(std::str::from_utf8(&b[i + 1..i + 5]).expect("hex"), 16).expect("hex");
                        let mut buf = [0u8; 4];
                        let c = char::from_u32(v).expect("a pick's nest writes no surrogate");
                        c.encode_utf8(&mut buf).bytes().for_each(&mut put);
                        i += 4;
                    }
                    c => put(c),
                }
            }
            c => put(c),
        }
        i += 1;
    }
    (n, h)
}

/// `rust/oracles/mir/pick_inputs.py`'s input, from its arguments (`nest K D FN`, `top KTOP K D FN`,
/// `dropped K D FN`, `many M K D FN`): the args of `query.renderStatement`, a select of `T` whose projections read
/// a literal array of K BIGINTs at a computed position, the position itself such a read, D levels, the innermost
/// position the column `ID`.
pub fn pick_input(spec: &str) -> String {
    const BIG: &str = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":true}"#;
    const BIG_SET: &str = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":false}"#;
    const ARRAY: &str =
        r#"{"_type":"typed","sqlType":{"_type":"array","element":{"_type":"scalar","name":"BIGINT"}},"nullable":false}"#;
    let literal = |elements: &str| format!(r#"{{"_type":"arrayLit","type":{ARRAY},"elements":[{elements}]}}"#);
    let ints = |k: usize| {
        let elements: Vec<String> =
            (1..=k).map(|i| format!(r#"{{"_type":"intLit","type":{BIG_SET},"value":{i}}}"#)).collect();
        literal(&elements.join(","))
    };
    let call = |fact: &str, f: &str, a: &str, b: Option<&str>| match b {
        Some(b) => format!(r#"{{"_type":"call","type":{fact},"fn":"{f}","args":[{a},{b}]}}"#),
        None => format!(r#"{{"_type":"call","type":{fact},"fn":"{f}","args":[{a}]}}"#),
    };
    let nest = |k: usize, d: usize, f: &str| {
        let channel = ints(k);
        // each level is the level under it wrapped: the text is built outside in, so that it is linear in the depth
        let open = format!(r#"{{"_type":"call","type":{BIG},"fn":"{f}","args":[{channel},"#);
        let mut text = String::with_capacity(d * (open.len() + 2) + 128);
        for _ in 0..d {
            text.push_str(&open);
        }
        text.push_str(&format!(
            r#"{{"_type":"column","type":{BIG},"table":"t0","name":"ID","origin":"PHYSICAL"}}"#
        ));
        for _ in 0..d {
            text.push_str("]}");
        }
        text
    };
    let a: Vec<&str> = spec.split(' ').collect();
    let n = |i: usize| a[i].parse::<usize>().unwrap_or_else(|_| panic!("a pick input's number: {spec}"));
    let projections: Vec<String> = match a[0] {
        "nest" => vec![nest(n(1), n(2), a[3])],
        "top" => vec![call(BIG, a[4], &ints(n(1)), Some(&nest(n(2), n(3), a[4])))],
        "dropped" => vec![call(BIG_SET, "LIST_LENGTH", &literal(&nest(n(1), n(2), a[3])), None)],
        "many" => vec![nest(n(2), n(3), a[4]); n(1)],
        _ => panic!("a pick input is nest, top, dropped or many: {spec}"),
    };
    let projections: Vec<String> = projections
        .iter()
        .enumerate()
        .map(|(i, e)| format!(r#"{{"expr":{e},"alias":"c{i}","out":null}}"#))
        .collect();
    format!(
        r#"{{"query":{{"_type":"select","projections":[{}],"distinct":false,"from":{{"_type":"table","name":"T","alias":"t0","outputs":[],"call":false,"storedTypes":{{}},"quoting":{{"schema":false,"table":false}}}},"where":null,"groupBy":[],"orderBy":[],"limit":null,"outputs":[]}}}}"#,
        projections.join(",")
    )
}

/// A list shape: its name and its query with `n` members.
struct Wide {
    name: &'static str,
    build: fn(usize) -> String,
}

/// THE WIDE SHAPES: width has no limit, so a list is where more than linear time would show.
const WIDES: &[Wide] = &[
    Wide {
        name: "projections",
        build: |n| {
            let all: Vec<String> = (0..n).map(|i| column(&format!("c{i}"))).collect();
            select_of(&projections(&all), TABLE, "null")
        },
    },
    Wide {
        name: "one call's arguments",
        build: |n| {
            let all: Vec<String> = (0..n).map(lit).collect();
            select(&call("COALESCE", &all))
        },
    },
    Wide {
        name: "an array literal's elements",
        build: |n| {
            let all: Vec<String> = (0..n).map(lit).collect();
            select(&format!(
                r#"{{"_type":"arrayLit","type":{{"_type":"unknown"}},"elements":[{}]}}"#,
                all.join(",")
            ))
        },
    },
    Wide {
        name: "an IN list",
        build: |n| {
            let mut all = vec![column("ID")];
            all.extend((0..n).map(lit));
            let list = format!(
                r#"{{"_type":"call","type":{T_BOOL},"fn":"IN","args":[{}]}}"#,
                all.join(",")
            );
            select_of(&projections(&[column("ID")]), TABLE, &list)
        },
    },
    Wide {
        name: "an AND of many",
        build: |n| {
            let all: Vec<String> = (0..n).map(|_| truth()).collect();
            let and = format!(
                r#"{{"_type":"call","type":{T_BOOL},"fn":"AND","args":[{}]}}"#,
                all.join(",")
            );
            select_of(&projections(&[column("ID")]), TABLE, &and)
        },
    },
    Wide {
        name: "case arms",
        build: |n| {
            let whens: Vec<String> = (0..n)
                .map(|i| format!(r#"{{"condition":{},"then":{}}}"#, truth(), lit(i)))
                .collect();
            select(&format!(
                r#"{{"_type":"caseExpr","type":{T_INT},"whens":[{}],"otherwise":null,"reason":"user"}}"#,
                whens.join(",")
            ))
        },
    },
    Wide {
        name: "VALUES rows",
        build: |n| {
            let rows: Vec<String> = (0..n).map(|i| format!("[{},{}]", lit(i), text_lit("a"))).collect();
            let values = format!(
                r#"{{"_type":"values","rows":[{}],"columns":["a","b"],"alias":"v0","outputs":[{{"name":"a","type":{{"_type":"scalar","name":"BIGINT"}},"nullable":true,"origin":"PHYSICAL"}},{{"name":"b","type":{{"_type":"scalar","name":"VARCHAR"}},"nullable":true,"origin":"PHYSICAL"}}]}}"#,
                rows.join(",")
            );
            select_of("", &values, "null")
        },
    },
    Wide {
        name: "union branches",
        build: |n| {
            let all: Vec<String> = (0..n).map(|_| select(&column("ID"))).collect();
            format!(
                r#"{{"_type":"union","all":true,"outputs":[],"branches":[{}]}}"#,
                all.join(",")
            )
        },
    },
    Wide {
        name: "CTEs",
        build: |n| {
            let all: Vec<String> = (0..n)
                .map(|i| {
                    format!(
                        r#"{{"name":"c{i}","materialized":false,"query":{}}}"#,
                        select(&column("ID"))
                    )
                })
                .collect();
            format!(
                r#"{{"_type":"with","recursive":false,"ctes":[{}],"body":{}}}"#,
                all.join(","),
                select(&column("ID"))
            )
        },
    },
    Wide {
        name: "group keys",
        build: |n| {
            let keys: Vec<String> = (0..n).map(|i| column(&format!("c{i}"))).collect();
            format!(
                r#"{{"_type":"select","projections":[{}],"distinct":false,"from":{TABLE},"where":null,"groupBy":[{}],"orderBy":[],"limit":null,"outputs":[]}}"#,
                projections(&keys[..1]),
                keys.join(",")
            )
        },
    },
    Wide {
        name: "equal subexpressions",
        build: |n| {
            let big = call("PLUS", &[call("ABS", &[column("ID")]), call("ABS", &[column("ID")])]);
            let all: Vec<String> = (0..n).map(|_| big.clone()).collect();
            select_of(&projections(&all), TABLE, "null")
        },
    },
    Wide {
        name: "joins side by side",
        build: |n| {
            // a chain as deep as it is wide, held under the reader's depth
            let n = n.min(2_000);
            let deep = nest(
                r#"{"_type":"join","kind":"INNER","outputs":[],"left":"#,
                TABLE,
                &format!(r#","right":{TABLE},"on":{}}}"#, truth()),
                n,
            );
            select_of(&projections(&[column("ID")]), &deep, "null")
        },
    },
];

/// The args of each op the oracles hold no input of (SEAM.md sections 3 and 4): one or more that the op takes.
fn templates(op: &str) -> &'static [&'static str] {
    match op {
        "facts" | "duckdb.tables" => &["{}"],
        "physicalName" => &[
            r#"{"name":"Orders"}"#,
            r#"{"name":"\"Order Lines\""}"#,
            r#"{"name":"select"}"#,
        ],
        "storedName" | "insertColumnName" => &[
            r#"{"name":"Orders","declaredQuoted":true}"#,
            r#"{"name":"order$1","declaredQuoted":false}"#,
        ],
        "wireTypeName" | "typingWireName" => &[
            r#"{"driverTypeName":"Nullable(Int64)"}"#,
            r#"{"driverTypeName":null}"#,
            r#"{"driverTypeName":"Nullable( Tuple(a Int8) )"}"#,
            r#"{"driverTypeName":"FLOAT64"}"#,
        ],
        "deliversOwn" => &[
            r#"{"label":{"_type":"scalar","name":"JSON"},"wire":"VARCHAR"}"#,
            r#"{"label":{"_type":"map","key":{"_type":"scalar","name":"VARCHAR"},"value":{"_type":"scalar","name":"BIGINT"}},"wire":"ARRAY"}"#,
            r#"{"label":{"_type":"decimal","precision":38,"scale":38},"wire":"BIGNUMERIC"}"#,
            r#"{"label":{"_type":"struct","fields":[{"name":"a","type":{"_type":"scalar","name":"DATE"}}]},"wire":"JSON"}"#,
        ],
        "script" => &[r#"{"statements":["SELECT 1","SELECT 2"]}"#, r#"{"statements":[]}"#],
        "catalogType" => &[
            r#"{"column":{"name":"c","dataType":"DECIMAL(10,2)","logicalType":null,"precision":10,"scale":2,"notNull":true}}"#,
            r#"{"column":{"name":"c","dataType":"numeric","precision":null,"scale":null,"notNull":false}}"#,
            r#"{"column":{"name":"c","dataType":"timestamptz","notNull":false}}"#,
            r#"{"column":{"name":"c","dataType":"STRUCT(a INTEGER, b VARCHAR[])","logicalType":"x","notNull":false}}"#,
            r#"{"column":{"name":"c","dataType":"ENUM('a', 'b')","notNull":false}}"#,
            r#"{"column":{"name":"c","dataType":"TIMESTAMP WITH TIME ZONE","notNull":false}}"#,
        ],
        "catalogColumnsQuery" => &[r#"{"schema":"main","table":"T"}"#],
        "bareNameReaches" => &[r#"{"catalogName":"orders"}"#, r#"{"catalogName":"Orders"}"#],
        "copySelectList" => &[
            r#"{"conversions":[{"column":"c","sql":"CAST(%s AS TIMESTAMP)"}]}"#,
            r#"{"conversions":[]}"#,
            r#"{"conversions":[{"column":"a","sql":"x"},{"column":"a","sql":"y"}]}"#,
        ],
        "host.openDatabase" | "host.useDatabase" | "host.closeDatabase" => &[r#"{"name":"db"}"#],
        "host.transaction" => &["{}"],
        "host.statements" => &[
            r#"{"operation":{"op":"relation","kind":"table","target":{"database":"d","schema":"s","name":"t","declared":"t"},"replace":true,"convert":[{"name":"c","dataType":"TIMESTAMP WITH TIME ZONE","notNull":false}],"from":{"relation":{"name":"u"}}}}"#,
            r#"{"operation":{"op":"relation","kind":"view","target":{"name":"t"},"from":{"hostFile":{"format":"csv"}}}}"#,
            r#"{"operation":{"op":"relation","kind":"table","target":{"name":"t"},"from":{"remote":{"location":{"url":"https://h/x.parquet"},"format":"parquet"}}}}"#,
            r#"{"operation":{"op":"relation","kind":"table","target":{"name":"t"},"from":{"remote":{"location":{"variable":"lite_url_0a"},"format":"iceberg"}}}}"#,
            r#"{"operation":{"op":"insert","target":{"name":"t"},"columns":[{"target":"a","from":"b"}],"from":{"relation":{"schema":"s","name":"u"}}}}"#,
            r#"{"operation":{"op":"synthesize","target":{"name":"t"},"count":2,"columns":[{"_type":"alternate","column":"b","every":1},{"_type":"cycle","column":"c","values":[{"text":"a","number":false},{"text":"1","number":true}],"every":2},{"_type":"numbered","column":"n","prefix":"p","k":3,"every":1},{"_type":"spread","column":"s","lo":"0.5","hi":"9.5","scale":2,"multiplier":7},{"_type":"days","column":"d","from":"2020-01-01","to":"2021-01-01","seconds":true,"multiplier":3}]}}"#,
            r#"{"operation":{"op":"drop","kind":"view","target":{"name":"t"}}}"#,
            r#"{"operation":{"op":"schema","database":"d","name":"s"}}"#,
            r#"{"operation":{"op":"dropSchema","name":"s"}}"#,
            r#"{"operation":{"op":"count","from":{"relation":{"name":"u"}}}}"#,
            r#"{"operation":{"op":"secret","name":"s","scope":"s3://b","fields":["KEY_ID","SECRET","USE_SSL"]}}"#,
            r#"{"operation":{"op":"setVariable","held":"lite_url_0a"}}"#,
            r#"{"operation":{"op":"resetVariable","held":"lite_url_0a"}}"#,
            r#"{"operation":{"op":"dropSecret","name":"s"}}"#,
            r#"{"operation":{"op":"extensions","names":["httpfs","iceberg"]}}"#,
            r#"{"operation":{"op":"extensionRepository","url":"https://h/r"}}"#,
            r#"{"operation":{"op":"extensionDirectory","folder":"/tmp/x"}}"#,
            r#"{"operation":{"op":"fileSearchPath","folder":"/tmp/x"}}"#,
            r#"{"operation":{"op":"transaction","step":"begin"}}"#,
            r#"{"operation":{"op":"nameTaken","name":"t"}}"#,
            r#"{"operation":{"op":"relationExists","name":{"schema":"s","name":"t"}}}"#,
            r#"{"operation":{"op":"tablesIn","database":"d","schema":"s"}}"#,
            r#"{"operation":{"op":"schemaExists","schema":"s"}}"#,
            r#"{"operation":{"op":"currentDatabase"}}"#,
            r#"{"operation":{"op":"platform"}}"#,
            r#"{"operation":{"op":"icebergManifestLists","url":"https://h/t"}}"#,
            r#"{"operation":{"op":"icebergManifests","lists":["a","b"]}}"#,
            r#"{"operation":{"op":"icebergDataFiles","url":"https://h/t"}}"#,
        ],
        "duckdb.readsStored" | "readsStored" => &[
            r#"{"type":{"_type":"plain","kind":"OTHER"}}"#,
            r#"{"type":{"_type":"sized","kind":"VARCHAR","size":20}}"#,
            r#"{"type":{"_type":"scaled","kind":"DECIMAL","precision":10,"scale":2}}"#,
            r#"{"type":{"_type":"plain","kind":"JSON"}}"#,
        ],
        "tableName" => &[
            r#"{"name":"s.T","quoting":{"schema":false,"table":true}}"#,
            r#"{"name":"legend_stage_rowsA","quoting":{"schema":false,"table":false}}"#,
            r#"{"name":".T","quoting":{"schema":true,"table":true}}"#,
        ],
        _ => &[],
    }
}

/// What a fixed case is.
enum Fixed {
    /// op, dialect, variant
    Op(usize, usize, usize),
    /// shape, levels, whether the reader takes it (`None`: far past the limit)
    Deep(usize, usize, Option<bool>),
    /// shape, members
    Wide(usize, usize),
    /// function, arity, the argument nested
    Ladder(usize, usize, usize),
}

/// The widths asked at the lane size, and those the full size adds.
const LANE_WIDTHS: &[usize] = &[250, 1_000, 4_000];
const FULL_WIDTHS: &[usize] = &[16_000];
/// The levels of an operand ladder: one by one while a text that grows by a factor at each level is small, so that
/// the answer that closes the ladder is not many times [`LADDER_BYTES`].
const LADDER: &[usize] = &[
    1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 16, 20, 24, 32, 48, 64, 96, 128,
];

/// What a size asks: the oracles' lines and the fixed cases, and how each case's index names its input.
pub struct Plan {
    pub full: bool,
    pub rounds: usize,
    files: Vec<String>,
    pool: Pool,
    fixed: Vec<Fixed>,
    /// which of the oracles' lines the size asks, in the files' order
    chosen: Vec<bool>,
    pub lines: usize,
    functions: Vec<&'static str>,
    /// THE LATER OPS' CASES, after every case of before ([`Plan::before`]): the ops oracles' files
    /// (`LITE_OPS_ORACLES`), each later op's seeds (args of its first lines and of lines further on), the fixed
    /// cases `(op, dialect, variant)` and which of the files' lines the size asks
    later_files: Vec<String>,
    later_seeds: BTreeMap<&'static str, Vec<J>>,
    /// a later op's lines main answered, by the op and the dialect main was asked at: the configuration and the args
    /// (the first [`LATER_ANSWERED`] of each of the oracles' names for the op), asked again as main was asked them
    later_answered: BTreeMap<(&'static str, String), Vec<(Option<J>, J)>>,
    later_fixed: Vec<(usize, usize, usize)>,
    later_chosen: Vec<bool>,
    pub later_lines: usize,
}

fn each_line(files: &[String], mut f: impl FnMut(usize, &str) -> bool) {
    let mut g = 0usize;
    let mut buffer = Vec::new();
    for path in files {
        let file = std::fs::File::open(path).unwrap_or_else(|e| panic!("{path}: {e}"));
        let mut reader = BufReader::with_capacity(1 << 20, file);
        loop {
            buffer.clear();
            if reader.read_until(b'\n', &mut buffer).expect("an oracle is read") == 0 {
                break;
            }
            let line = std::str::from_utf8(&buffer)
                .expect("an oracle is UTF-8")
                .trim_end_matches('\n');
            if !line.is_empty() {
                if !f(g, line) {
                    return;
                }
                g += 1;
            }
        }
    }
}

impl Plan {
    pub fn load() -> Plan {
        let full = match std::env::var("LITE_FUZZ_SIZE").as_deref() {
            Ok("full") => true,
            Ok("lane") | Err(_) => false,
            Ok(other) => panic!("LITE_FUZZ_SIZE is {other}, not lane or full"),
        };
        let files: Vec<String> = std::env::var("LITE_ORACLES")
            .expect("LITE_ORACLES names the MIR oracles")
            .split_whitespace()
            .map(str::to_owned)
            .collect();
        // in the order of their names, whatever order the build names them in
        let mut files = files;
        files.sort_by(|a, b| a.rsplit('/').next().cmp(&b.rsplit('/').next()));
        let mut pool = Pool::default();
        let mut pool_rng = Rng::of(SEED, 0x504F_4F4C, 0);
        let mut chosen = Vec::new();
        let mut heads: BTreeSet<String> = BTreeSet::new();
        let mut rare: BTreeMap<String, usize> = BTreeMap::new();
        each_line(&files, |g, line| {
            let (dialect, op, kind) = line_head(line);
            let first = heads.insert(format!("{dialect}\t{op}\t{kind}"));
            chosen.push(full || first || g % LANE_STRIDE == 0);
            let key = input_key(op);
            let is_rare = matches!(op, "deliver" | "csvLoad" | "dml.render" | "ddl.render") && {
                let n = rare.entry(op.to_owned()).or_default();
                *n += 1;
                *n <= POOL_RARE
            };
            if !key.is_empty() && (g % POOL_STRIDE == 0 || is_rare) {
                pool.learn(&read_line(line).mir, key, &mut pool_rng);
            }
            true
        });
        pool.tags = pool.samples.keys().cloned().collect();
        let lines = chosen.iter().filter(|c| **c).count();
        let functions: Vec<&'static str> = lite_sql::SqlFn::ALL.iter().map(|f| f.as_str()).collect();
        let mut fixed = Vec::new();
        let variants = if full { 40 } else { 6 };
        for op in 0..OPS_UNTIL_S4 {
            for dialect in 0..DIALECTS.len() {
                for variant in 0..variants {
                    fixed.push(Fixed::Op(op, dialect, variant));
                }
            }
        }
        for (i, shape) in SHAPES.iter().enumerate() {
            // NINE cases a shape at the lane size and TEN at the full size, as before S3: a case's number seeds its
            // mutation and its digest, so the count is kept and every later case stays the case it was.
            // At and around the depth the seam read until S3 (the same five cases as before up to `was`; `was + 1`
            // was refused then and is read now) ...
            let was = deepest(shape, READ_UNTIL_S3);
            for levels in [1, 16, 256, was / 2] {
                fixed.push(Fixed::Deep(i, levels, None));
            }
            for levels in [was - 1, was, was + 1] {
                fixed.push(Fixed::Deep(i, levels, Some(true)));
            }
            // ... at the seam's limit and past it (the limit's own cells: `HEAVY_AT_THE_LIMIT` are not asked at it)
            let most = deepest(shape, limit_of(shape));
            fixed.push(Fixed::Deep(i, most, Some(true)));
            fixed.push(Fixed::Deep(i, most + 1, Some(false)));
            if full {
                fixed.push(Fixed::Deep(i, most + 10_000, Some(false)));
            }
        }
        for i in 0..WIDES.len() {
            for n in LANE_WIDTHS.iter().chain(if full { FULL_WIDTHS } else { &[] }) {
                fixed.push(Fixed::Wide(i, *n));
            }
        }
        for f in 0..functions.len() {
            for arity in 1..=3 {
                for nested in 0..arity {
                    // the lane nests the first and the last argument
                    if full || nested == 0 || nested == arity - 1 {
                        fixed.push(Fixed::Ladder(f, arity, nested));
                    }
                }
            }
        }
        // the later ops: read from files of their own, after the pool is whole -- nothing of them is learned, no
        // line of them is counted among the lines above, so every case of before is the case it was
        let mut later_files: Vec<String> = std::env::var("LITE_OPS_ORACLES")
            .expect("LITE_OPS_ORACLES names the ops oracles (rust/oracles/mir/ops-*.jsonl)")
            .split_whitespace()
            .map(str::to_owned)
            .collect();
        later_files.sort_by(|a, b| a.rsplit('/').next().cmp(&b.rsplit('/').next()));
        let mut later_chosen = Vec::new();
        let mut later_seeds: BTreeMap<&'static str, Vec<J>> = BTreeMap::new();
        let mut later_heads: BTreeSet<String> = BTreeSet::new();
        let mut later_seen: BTreeMap<&'static str, usize> = BTreeMap::new();
        let mut later_answered: BTreeMap<(&'static str, String), Vec<(Option<J>, J)>> = BTreeMap::new();
        let mut later_held: BTreeMap<String, usize> = BTreeMap::new();
        each_line(&later_files, |g, line| {
            let (dialect, op, kind) = line_head(line);
            if !later_head(op) {
                later_chosen.push(false);
                return true;
            }
            let first = later_heads.insert(format!("{dialect}\t{op}\t{kind}"));
            later_chosen.push(full || first || g % LANE_STRIDE == 0);
            let doc = parse_with_depth(line, READ_UNTIL_S3 + 8).unwrap_or_else(|e| panic!("{e}: {}", head(line, 200)));
            let doc = doc.as_obj().expect("an oracle line is an object");
            let held = op;
            let (op, args) = later_op(op, &J::of(doc.get("mir").expect("a line's mir"))).expect("a later op's line");
            let answered = doc.get_or_null("answer").and_then(|a| a.as_obj().ok()).is_some_and(|a| a.get("ok").is_some());
            if answered && DIALECTS.contains(&dialect) {
                let met = later_held.entry(format!("{dialect}\t{held}")).or_default();
                if *met < LATER_ANSWERED {
                    let config = doc.get_or_null("config").map(J::of);
                    later_answered.entry((op, dialect.to_owned())).or_default().push((config, args.clone()));
                }
                *met += 1;
            }
            let n = later_seen.entry(op).or_default();
            let seeds = later_seeds.entry(op).or_default();
            // the op's first four lines and every 97th after them
            if seeds.len() < POOL_SAMPLES && (*n < 4 || *n % 97 == 0) {
                seeds.push(args);
            }
            *n += 1;
            true
        });
        for op in &OPS[OPS_UNTIL_S4..OPS_UNTIL_R] {
            assert!(
                later_seeds.get(op).is_some_and(|s| !s.is_empty()),
                "LITE_OPS_ORACLES hold no line of the op {op}"
            );
        }
        let later_lines = later_chosen.iter().filter(|c| **c).count();
        let mut later_fixed = Vec::new();
        for op in OPS_UNTIL_S4..OPS_UNTIL_R {
            for dialect in 0..DIALECTS.len() {
                for variant in 0..variants {
                    later_fixed.push((op, dialect, variant));
                }
            }
        }
        Plan {
            full,
            rounds: if full { FULL_ROUNDS } else { LANE_ROUNDS },
            files,
            pool,
            fixed,
            chosen,
            lines,
            functions,
            later_files,
            later_seeds,
            later_answered,
            later_fixed,
            later_chosen,
            later_lines,
        }
    }

    pub fn fixed(&self) -> usize {
        self.fixed.len()
    }

    /// The cases of before stage S step S4 named the later ops: the fixed cases and the oracles' lines. The later
    /// ops' cases are numbered from here on.
    pub fn before(&self) -> usize {
        self.fixed.len() + self.lines * self.rounds
    }

    pub fn later(&self) -> usize {
        self.later_fixed.len() + self.later_lines
    }

    /// A later op's fixed case: the op at a dialect over one of its seeds -- as the oracle holds it (variant 0: where
    /// main answered the op at this dialect, those lines as main was asked them, each to be answered), empty args
    /// (1), mutated (the others).
    fn later_fixed_case(&self, index: usize) -> Case {
        let (op, dialect, variant) = self.later_fixed[index - self.before()];
        let (op, dialect) = (OPS[op], DIALECTS[dialect]);
        let mut rng = Rng::of(SEED, 0x4F50_5346, index as u64);
        let root = rng.pick(&self.later_seeds[op]).clone();
        if variant == 0
            && let Some(lines) = self.later_answered.get(&(op, dialect.to_owned()))
        {
            let asks: Vec<Ask> = lines
                .iter()
                .map(|(config, args)| {
                    let mut a = ask(format!("{dialect} {op}"), spec_of(dialect, config.as_ref()), op, args.text());
                    a.answers = true;
                    a
                })
                .collect();
            let bytes = asks.iter().map(|a| a.args.len()).sum();
            return Case {
                index,
                what: format!("fixed: {op} at {dialect}, variant 0: {} lines main answered, as main was asked them", asks.len()),
                asks,
                bytes,
            };
        }
        let (did, args) = match variant {
            0 => mutate_args(0, &root, &mut rng, &self.pool),
            1 => ("empty args".to_owned(), "{}".to_owned()),
            v => mutate_args(1 + (v + index) % (KINDS - 1), &root, &mut rng, &self.pool),
        };
        let asks = vec![ask(format!("{dialect} {op}"), spec_of(dialect, None), op, args)];
        let bytes = asks.iter().map(|a| a.args.len()).sum();
        Case {
            index,
            what: format!("fixed: {op} at {dialect}, variant {variant}: {did}"),
            asks,
            bytes,
        }
    }

    /// The cases asked: all of them, or with `LITE_FUZZ_UPTO` those below it.
    pub fn cases(&self) -> usize {
        let all = self.before() + self.later();
        match std::env::var("LITE_FUZZ_UPTO") {
            Ok(n) => all.min(n.parse().expect("LITE_FUZZ_UPTO is a number of cases")),
            Err(_) => all,
        }
    }

    fn fixed_case(&self, index: usize) -> Case {
        let mut rng = Rng::of(SEED, 0xF1_5ED, index as u64);
        let mut asks = Vec::new();
        let what = match &self.fixed[index] {
            Fixed::Op(op, dialect, variant) => {
                let (op, dialect) = (OPS[*op], DIALECTS[*dialect]);
                let key = input_key(op);
                // the op's input: a template, or a whole small input of the oracles
                let (root, root_key): (J, &str) = if key.is_empty() {
                    let all = templates(op);
                    (J::parse(all[rng.below(all.len())]), "")
                } else {
                    let held = self.pool.roots.get(key).map(Vec::as_slice).unwrap_or_default();
                    (
                        if held.is_empty() {
                            J::Null
                        } else {
                            rng.pick(held).clone()
                        },
                        key,
                    )
                };
                let (did, args) = match (*variant, root_key) {
                    (0, "") => ("as the seam documents it".to_owned(), root.text()),
                    (0, _) => {
                        let (did, args, _) = mutate(0, &root, root_key, &mut rng, &self.pool, None);
                        (did, args)
                    }
                    (1, _) => ("empty args".to_owned(), "{}".to_owned()),
                    (_, "") => {
                        // the args object itself is the tree: mutated under no key
                        let kind = *rng.pick(&[4, 5, 8, 10, 10, 10, 12, 15, 16, 17, 18, 19]);
                        let mut tree = root.clone();
                        let mut many = Many {
                            cap: Some(PILOTS[3]),
                            asked: 0,
                        };
                        let did = tree_mutation(kind, &mut tree, "", &mut rng, &self.pool, MAX_BYTES, &mut many);
                        match did {
                            Some(did) => (did, tree.text()),
                            None => {
                                let (text, did) = text_mutation(&root.text(), &mut rng);
                                (format!("text: {did}"), text)
                            }
                        }
                    }
                    // (a multiplying mutation makes at most the pilots' copies here: the lines' cases make more)
                    (v, _) => {
                        let kind = 1 + (v + index) % (KINDS - 1);
                        let (did, args, _) = mutate(kind, &root, root_key, &mut rng, &self.pool, Some(PILOTS[3]));
                        (did, args)
                    }
                };
                asks.push(ask(format!("{dialect} {op}"), spec_of(dialect, None), op, args));
                format!("fixed: {op} at {dialect}, variant {variant}: {did}")
            }
            Fixed::Deep(shape_index, levels, fits) => {
                let shape = &SHAPES[*shape_index];
                let args = format!("{{\"{}\":{}}}", shape.key, (shape.build)(*levels));
                let ops: &[&str] = if shape.key == "query" {
                    QUERY_OPS
                } else {
                    &["dml.render", "dml.renderStatement"]
                };
                // the cases at the seam's limit and past it (texts of megabytes): every op at the full size; at
                // the lane size ONE op a dialect, turning with the dialect and the shape (so every op is asked at
                // the limit of some shape at every dialect) -- MEASURED with every op: the lane took 741 s (seam)
                // and more than 900 s (C boundary, its target's timeout) against 182 s and 92 s before
                let near_the_limit = *levels > 2 * deepest(shape, READ_UNTIL_S3);
                let at_the_limit = *fits == Some(true) && near_the_limit;
                for (d, dialect) in DIALECTS.iter().enumerate() {
                    if at_the_limit && heavy_at_the_limit(shape.name, dialect) {
                        continue;
                    }
                    let ops = if near_the_limit && !self.full {
                        let one = (d + *shape_index) % ops.len();
                        &ops[one..one + 1]
                    } else {
                        ops
                    };
                    for op in ops {
                        let mut a = ask(format!("{dialect} {op}"), spec_of(dialect, None), op, args.clone());
                        a.fits = *fits;
                        asks.push(a);
                    }
                }
                format!("fixed: deep: {} x{levels}", shape.name)
            }
            Fixed::Wide(shape, n) => {
                let shape = &WIDES[*shape];
                let args = format!("{{\"query\":{}}}", (shape.build)(*n));
                for dialect in DIALECTS {
                    for op in ["query.render", "query.renderStatement", "passed"] {
                        let mut a = ask(format!("{dialect} {op}"), spec_of(dialect, None), op, args.clone());
                        a.scale = Some(*n);
                        asks.push(a);
                    }
                }
                format!("fixed: wide: {} x{n}", shape.name)
            }
            Fixed::Ladder(function, arity, nested) => {
                let function = self.functions[*function];
                let others = [lit(2), text_lit("a"), lit(3)];
                let (mut before, mut after) = (Vec::new(), Vec::new());
                for (i, other) in others.iter().enumerate().take(*arity) {
                    if i < *nested {
                        before.push(other.clone());
                    } else if i > *nested {
                        after.push(other.clone());
                    }
                }
                let open = format!(
                    r#"{{"_type":"call","type":{T_INT},"fn":"{function}","args":[{}"#,
                    before.iter().map(|b| format!("{b},")).collect::<String>()
                );
                let close = format!("{}]}}", after.iter().map(|a| format!(",{a}")).collect::<String>());
                for (d, dialect) in DIALECTS.iter().enumerate() {
                    for levels in LADDER {
                        let args = format!("{{\"query\":{}}}", select(&nest(&open, &column("ID"), &close, *levels)));
                        let mut a = ask(
                            format!("{dialect} x{levels}"),
                            spec_of(dialect, None),
                            "query.render",
                            args,
                        );
                        a.ladder = Some(d as u32);
                        asks.push(a);
                    }
                }
                format!("fixed: ladder: {function} of {arity}, argument {nested} nested")
            }
        };
        let bytes = asks.iter().map(|a| a.args.len()).sum();
        Case {
            index,
            what,
            asks,
            bytes,
        }
    }

    /// Case `index`, read from the oracles (one case alone: a child reads its cases in one pass, [`Plan::each`]).
    pub fn case(&self, index: usize) -> Case {
        if index < self.fixed.len() {
            return self.fixed_case(index);
        }
        if index >= self.before() {
            let first = self.before() + self.later_fixed.len();
            if index < first {
                return self.later_fixed_case(index);
            }
            let mut found = None;
            let mut t = 0usize;
            each_line(&self.later_files, |g, line| {
                if !self.later_chosen[g] {
                    return true;
                }
                if first + t == index {
                    found = Some(later_line_case(index, t, line, &self.pool));
                    return false;
                }
                t += 1;
                true
            });
            return found.expect("the case's line");
        }
        let k = index - self.fixed.len();
        let (want, round) = (k / self.rounds, k % self.rounds);
        let mut found = None;
        let mut s = 0usize;
        each_line(&self.files, |g, line| {
            if !self.chosen[g] {
                return true;
            }
            if s == want {
                found = Some(line_case(index, s, round, line, &self.pool));
                return false;
            }
            s += 1;
            true
        });
        found.expect("the case's line")
    }

    /// Every case from `from` on that `mine` takes, in order: the fixed cases, then each line's rounds.
    fn each(&self, from: usize, mine: impl Fn(usize) -> bool, mut f: impl FnMut(Case)) {
        let cases = self.cases();
        for index in from..self.fixed.len().min(cases) {
            if mine(index) {
                f(self.fixed_case(index));
            }
        }
        let mut s = 0usize;
        // (from a later op's case on, the oracles' lines are not read through again)
        let files: &[String] = if from < self.before() { &self.files } else { &[] };
        each_line(files, |g, line| {
            if !self.chosen[g] {
                return true;
            }
            let first = self.fixed.len() + s * self.rounds;
            if first >= cases {
                return false;
            }
            if mine(s) {
                for round in 0..self.rounds {
                    let index = first + round;
                    if index >= from && index < cases {
                        f(line_case(index, s, round, line, &self.pool));
                    }
                }
            }
            s += 1;
            true
        });
        // the later ops' cases, after every case of before: a job takes them by their numbers
        let first = self.before() + self.later_fixed.len();
        for index in from.max(self.before())..first.min(cases) {
            if mine(index) {
                f(self.later_fixed_case(index));
            }
        }
        let mut t = 0usize;
        each_line(&self.later_files, |g, line| {
            if !self.later_chosen[g] {
                return true;
            }
            let index = first + t;
            if index >= cases {
                return false;
            }
            if index >= from && mine(index) {
                f(later_line_case(index, t, line, &self.pool));
            }
            t += 1;
            true
        });
    }
}

// ==================================================================
// The verdict
// ==================================================================

/// What a call answered.
pub enum Out {
    /// The op's answer: its hash, its bytes.
    Answer(u64, usize),
    /// The op's refusal: the class (or the seam's kind) it names, its hash.
    Refusal(String, u64),
    /// The refusal of an input nested past the seam's limits (`java.lang.StackOverflowError`, `a MIR nests more than
    /// ...`: [`TOO_DEEP`]): its hash.
    Depth(u64),
    /// The boundary's refusal of a call that is no call (a null pointer, bytes that are not UTF-8): its hash.
    Boundary(u64),
    /// What must not happen (a panic, an `INTERNAL` answer that is one, an answer of no documented form): why.
    Fail(String),
}

/// One case's tally, kept by the child.
pub struct Rec {
    index: usize,
    trace: bool,
    calls: u64,
    answers: u64,
    refusals: u64,
    depth: u64,
    boundary: u64,
    fails: u64,
    /// the calls whose input the MirJson reader read (the renderer was entered), and those of them answered
    read: u64,
    read_answered: u64,
    classes: BTreeMap<String, u64>,
    hash: u64,
    /// the ladder groups an answer has closed
    closed: BTreeSet<u32>,
    left_out: u64,
    scales: Vec<String>,
    /// the case's slowest call: its microseconds, its answer's bytes (0: a refusal), its label
    slow: (u64, usize, String),
    /// the ladder groups an answer over the size closed: the closing call's label, bytes and microseconds
    ladders: Vec<String>,
    /// the pilots' answers' bytes by group (`None`: a refusal)
    pilots: BTreeMap<u32, Vec<Option<usize>>>,
    /// the pilot groups a pilot's own growth closed
    outgrown: BTreeSet<u32>,
    /// the asks left out for their pilots' growth: the label and the pilots' bytes
    grown: Vec<String>,
}

fn say(line: &str) {
    let mut out = std::io::stdout().lock();
    let _ = writeln!(out, "{line}");
    let _ = out.flush();
}

impl Rec {
    /// Whether the ask is still to be made (a ladder's group is open).
    pub fn open(&mut self, ask: &Ask) -> bool {
        let open = ask.ladder.is_none_or(|g| !self.closed.contains(&g));
        self.left_out += u64::from(!open);
        if let Some((group, stage, _)) = ask.pilot {
            if self.outgrown.contains(&group) {
                return false;
            }
            // a pilot is itself an input of the kind: the next one is asked only where the last two answers,
            // growing as they did (b^2 / a), stay within the size -- a text that grows 18-fold a copy is 1.5 GB
            // at the fifth
            let seen = self.pilots.get(&group).map_or(&[][..], Vec::as_slice);
            if (2..4).contains(&stage)
                && let [.., Some(a), Some(b)] = seen
                && b > a
                && (*b as f64) * (*b as f64) / (*a as f64) > PILOT_BYTES as f64
            {
                let next = (*b as f64) * (*b as f64) / (*a as f64);
                let bytes = |i: usize| seen.get(i).copied().flatten().map_or("-".to_owned(), |b| b.to_string());
                let label = ask
                    .label
                    .rsplit_once(", a pilot of ")
                    .map_or(ask.label.as_str(), |x| x.0);
                self.grown.push(format!(
                    "{label}\t{}\t{}\t{}\t-\t{}\t{next:.3e}",
                    bytes(0),
                    bytes(1),
                    bytes(2),
                    PILOTS[stage as usize]
                ));
                self.outgrown.insert(group);
                return false;
            }
        }
        if let Some((group, 4, copies)) = ask.pilot
            && let Some([Some(b2), Some(b3), Some(b4), Some(b5)]) = self.pilots.get(&group).map(Vec::as_slice)
        {
            let grown = grown_to([*b2, *b3, *b4, *b5], copies);
            if grown > PILOT_BYTES as f64 {
                self.grown
                    .push(format!("{}\t{b2}\t{b3}\t{b4}\t{b5}\t{copies}\t{grown:.3e}", ask.label));
                return false;
            }
        }
        open
    }

    /// One call: announced, then made with a panic caught, then tallied. `read` says whether the MirJson reader
    /// took the input (`None`: the op takes none).
    pub fn call(&mut self, ask: &Ask, read: Option<bool>, call: impl FnOnce() -> Out) {
        let label = &ask.label;
        say(&format!("@@d {} {label}", self.index));
        let started = Instant::now();
        let mut out = catch_unwind(AssertUnwindSafe(call)).unwrap_or_else(|payload| {
            let message = payload
                .downcast_ref::<&str>()
                .map(|s| (*s).to_owned())
                .or_else(|| payload.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "a panic with no message".to_owned());
            Out::Fail(format!("PANIC {message}"))
        });
        // a fixed shape at the seam's limit is read, and one past it is refused for its depth
        match (ask.fits, &out) {
            (Some(true), Out::Depth(_)) => {
                out = Out::Fail("LIMIT a shape within the seam's limits was refused for its depth".to_owned());
            }
            (Some(false), Out::Answer(..) | Out::Refusal(..)) => {
                out = Out::Fail("LIMIT a shape past the seam's limits was not refused for its depth".to_owned());
            }
            _ => {}
        }
        if ask.answers && !matches!(out, Out::Answer(..) | Out::Fail(_)) {
            out = Out::Fail("SEED an oracle line main answered, asked as main was asked it, was not answered".to_owned());
        }
        self.calls += 1;
        let micros = started.elapsed().as_micros() as u64;
        if micros >= self.slow.0 {
            let bytes = if let Out::Answer(_, bytes) = &out { *bytes } else { 0 };
            self.slow = (micros, bytes, label.clone());
        }
        if let Some((group, stage, _)) = ask.pilot
            && stage < 4
        {
            let bytes = if let Out::Answer(_, bytes) = &out {
                Some(*bytes)
            } else {
                None
            };
            self.pilots.entry(group).or_default().push(bytes);
        }
        // a later op's calls, by op: asked, answered, and answered as main was asked (told with the classes; no
        // part of the digest)
        if let Some(op) = OPS[OPS_UNTIL_S4..OPS_UNTIL_R].iter().find(|o| **o == ask.op) {
            *self.classes.entry(format!("{LATER}asked:{op}")).or_default() += 1;
            if matches!(out, Out::Answer(..)) {
                *self.classes.entry(format!("{LATER}answered:{op}")).or_default() += 1;
                if ask.answers {
                    *self.classes.entry(format!("{LATER}seed:{op}")).or_default() += 1;
                }
            }
        }
        let (tag, hash) = match out {
            Out::Answer(h, bytes) => {
                self.answers += 1;
                self.read += u64::from(read == Some(true));
                self.read_answered += u64::from(read == Some(true));
                if let Some(group) = ask.ladder
                    && bytes > LADDER_BYTES
                {
                    self.closed.insert(group);
                    self.ladders
                        .push(format!("{label}\t{bytes}\t{}", started.elapsed().as_micros()));
                }
                if let Some(width) = ask.scale {
                    self.scales
                        .push(format!("{label}\t{width}\t{}\t{bytes}", started.elapsed().as_micros()));
                }
                ('A', h)
            }
            Out::Refusal(class, h) => {
                self.refusals += 1;
                self.read += u64::from(read == Some(true));
                // a class SEAM.md does not name is counted by the dialect it was asked of
                let class = if NAMED.contains(&class.as_str()) {
                    class
                } else {
                    let dialect = DIALECTS
                        .iter()
                        .find(|d| ask.spec.contains(&format!("\"dialect\":\"{d}\"")))
                        .copied()
                        .unwrap_or("no-dialect");
                    format!("{class}@{dialect}")
                };
                let key = if read == Some(true) { format!("{class}+") } else { class };
                *self.classes.entry(key).or_default() += 1;
                if let Some(group) = ask.ladder {
                    self.closed.insert(group);
                }
                ('E', h)
            }
            Out::Depth(h) => {
                self.refusals += 1;
                self.depth += 1;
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

pub type AskFn = dyn Fn(&Case, &mut Rec) + Sync;

fn ask_case(case: &Case, trace: bool, ask: &AskFn) -> Rec {
    say(&format!("@@c {}", case.index));
    if trace {
        say(&format!("     {} ({} bytes of args)", case.what, case.bytes));
    }
    let mut rec = Rec {
        index: case.index,
        trace,
        calls: 0,
        answers: 0,
        refusals: 0,
        depth: 0,
        boundary: 0,
        fails: 0,
        read: 0,
        read_answered: 0,
        classes: BTreeMap::new(),
        hash: case.asks.iter().fold(0u64, |h, a| {
            h.wrapping_add(fnv(a.spec.bytes().chain(a.op.bytes()).chain(a.args.bytes())))
        }),
        closed: BTreeSet::new(),
        left_out: 0,
        scales: Vec::new(),
        slow: (0, 0, String::new()),
        ladders: Vec::new(),
        pilots: BTreeMap::new(),
        outgrown: BTreeSet::new(),
        grown: Vec::new(),
    };
    ask(case, &mut rec);
    rec
}

/// A child's run: the cases from `from` on that are its job's, each announced and tallied on stdout.
fn child(spec: &str, ask: &AskFn) {
    let f: Vec<usize> = spec
        .split('/')
        .map(|p| p.parse().expect("LITE_FUZZ_CHILD is job/jobs/from"))
        .collect();
    let (job, jobs, from) = (f[0], f[1], f[2]);
    let plan = Plan::load();
    say(&format!("@@ready {}", plan.cases()));
    plan.each(
        from,
        |n| n % jobs == job,
        |case| {
            let started = Instant::now();
            let rec = ask_case(&case, false, ask);
            for scale in &rec.scales {
                say(&format!("@@s {}\t{scale}", case.what));
            }
            for ladder in &rec.ladders {
                say(&format!("@@l {}\t{ladder}", case.what));
            }
            for grown in &rec.grown {
                say(&format!("@@g {}\t{grown}", case.what.replace(['\n', '\r', '\t'], " ")));
            }
            say(&format!(
                "@@t {} {} {}\t{}\t{}",
                case.index,
                rec.slow.0,
                rec.slow.1,
                case.what.replace(['\n', '\r', '\t'], " "),
                rec.slow.2.replace(['\n', '\r', '\t'], " ")
            ));
            let classes: Vec<String> = rec.classes.iter().map(|(c, n)| format!("{c}={n}")).collect();
            say(&format!(
                "@@r {} {} {} {} {} {} {} {:016x} {} {} {} {} {} {}\t{}",
                case.index,
                rec.calls,
                rec.answers,
                rec.refusals,
                rec.depth,
                rec.boundary,
                rec.fails,
                rec.hash,
                case.bytes,
                started.elapsed().as_millis(),
                rec.read,
                rec.read_answered,
                rec.left_out,
                if classes.is_empty() {
                    "-".to_owned()
                } else {
                    classes.join(",")
                },
                case.what.replace(['\n', '\r', '\t'], " ")
            ));
        },
    );
    say("@@done");
}

#[derive(Default)]
struct Totals {
    cases: u64,
    bytes: u64,
    calls: u64,
    answers: u64,
    refusals: u64,
    depth: u64,
    boundary: u64,
    read: u64,
    read_answered: u64,
    left_out: u64,
    classes: BTreeMap<String, u64>,
    hash: u64,
    failures: Vec<(usize, String)>,
    /// the slowest cases (milliseconds, index, what): printed, never judged (the time bound judges)
    slowest: Vec<(u64, usize, String)>,
    scales: Vec<String>,
    /// the slowest calls (microseconds, case, bytes of answer, what and label): printed; the time bound judges
    slow_calls: Vec<(u64, usize, usize, String)>,
    /// the ladders an answer over the size closed
    ladders: Vec<String>,
    /// the asks left out for their pilots' growth
    grown: Vec<String>,
    /// the most resident memory a child was seen with, in MiB, and the case and the call it was at (printed;
    /// [`MEMORY_MIB`] judges)
    resident: (u64, usize, String),
    /// the children ended between two cases for what they still held ([`RESIDUE_MIB`]): how many, the most one
    /// held in MiB and the case it had just told (printed)
    restarted: (u64, u64, usize),
}

/// A process's resident memory in MiB, as `ps` reports it; `None` where there is no `ps` or no such process.
fn resident_mib(pid: u32) -> Option<u64> {
    let out = Command::new("ps")
        .args(["-o", "rss=", "-p", &pid.to_string()])
        .stderr(Stdio::null())
        .output()
        .ok()?;
    let kib: u64 = String::from_utf8_lossy(&out.stdout).trim().parse().ok()?;
    Some(kib / 1024)
}

/// One job's children, supervised: every announcement held to the time bound; a child that dies or goes silent names
/// its case and call, and another child takes the cases after it.
/// The case a run begins at (`LITE_FUZZ_FROM`, default 0: a look at the cases from there on, not a run of the size).
fn first_case(plan: &Plan) -> usize {
    match std::env::var("LITE_FUZZ_FROM").as_deref() {
        Err(_) => 0,
        // the first of the later ops' cases
        Ok("later") => plan.before(),
        Ok(n) => n.parse().expect("LITE_FUZZ_FROM is a case's number, or `later`"),
    }
}

fn supervise(test: &str, job: usize, jobs: usize, bound: Duration, first: usize) -> Totals {
    let mut totals = Totals::default();
    let memory = std::env::var("LITE_FUZZ_MEMORY_MIB")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(MEMORY_MIB);
    let residue = std::env::var("LITE_FUZZ_RESIDUE_MIB")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(RESIDUE_MIB);
    let mut from = first;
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
        let (mut last_case, mut last_call, mut done, mut silent) = (None::<usize>, String::new(), false, false);
        let mut heavy = None::<u64>;
        // (seen past the residue at a tick; still past it when its case was told)
        let (mut held, mut left) = (false, None::<u64>);
        // the oracles are read through before the first case, and between a job's cases
        let mut wait = bound.max(Duration::from_secs(600));
        let mut deadline = Instant::now() + wait;
        loop {
            let tick = deadline
                .saturating_duration_since(Instant::now())
                .min(Duration::from_secs(1));
            match inbox.recv_timeout(tick) {
                Ok(line) => {
                    let f: Vec<&str> = line.splitn(3, ' ').collect();
                    match f[0] {
                        "@@c" => {
                            last_case = f[1].parse().ok();
                            last_call = "(before its first call)".to_owned();
                            wait = bound;
                        }
                        "@@d" => last_call = f.get(2).copied().unwrap_or("").to_owned(),
                        "@@p" => {
                            eprintln!("  {line}");
                            let index = f[1].parse().unwrap_or(usize::MAX);
                            totals
                                .failures
                                .push((index, f.get(2).copied().unwrap_or("").to_owned()));
                        }
                        "@@s" => totals.scales.push(line[4..].to_owned()),
                        "@@l" => totals.ladders.push(line[4..].to_owned()),
                        "@@g" => totals.grown.push(line[4..].to_owned()),
                        "@@t" => {
                            let (numbers, what) = line.split_once('\t').unwrap_or((&line, ""));
                            let n: Vec<&str> = numbers.split(' ').collect();
                            let num = |i: usize| n[i].parse::<u64>().unwrap_or(0);
                            totals.slow_calls.push((
                                num(2),
                                num(1) as usize,
                                num(3) as usize,
                                what.replace('\t', ": "),
                            ));
                            totals.slow_calls.sort_unstable_by(|a, b| b.cmp(a));
                            totals.slow_calls.truncate(12);
                        }
                        "@@r" => {
                            let (numbers, what) = line.split_once('\t').unwrap_or((&line, ""));
                            let n: Vec<&str> = numbers.split(' ').collect();
                            let num = |i: usize| n[i].parse::<u64>().unwrap();
                            totals.cases += 1;
                            if totals.cases % 2_000 == 0 {
                                eprintln!("  job {job}: {} cases, at case {}", totals.cases, n[1]);
                            }
                            totals.calls += num(2);
                            totals.answers += num(3);
                            totals.refusals += num(4);
                            totals.depth += num(5);
                            totals.boundary += num(6);
                            totals.hash = totals.hash.wrapping_add(u64::from_str_radix(n[8], 16).unwrap());
                            if let Ok(dir) = std::env::var("LITE_FUZZ_CASES") {
                                // a case's own share of the digest, by its index: two runs' files, sorted and
                                // compared, name the cases a digest moved by
                                use std::io::Write;
                                let mut file = std::fs::OpenOptions::new()
                                    .create(true)
                                    .append(true)
                                    .open(format!("{dir}/{test}.job-{job}.tsv"))
                                    .expect("LITE_FUZZ_CASES names a directory");
                                writeln!(file, "{}\t{}\t{}", n[1], n[8], head(what, 200)).expect("a case's line");
                            }
                            totals.bytes += num(9);
                            totals.read += num(11);
                            totals.read_answered += num(12);
                            totals.left_out += num(13);
                            if n[14] != "-" {
                                for pair in n[14].split(',') {
                                    let (class, count) = pair.rsplit_once('=').unwrap();
                                    *totals.classes.entry(class.to_owned()).or_default() +=
                                        count.parse::<u64>().unwrap();
                                }
                            }
                            totals.slowest.push((num(10), num(1) as usize, what.to_owned()));
                            totals.slowest.sort_unstable_by(|a, b| b.cmp(a));
                            totals.slowest.truncate(8);
                            last_call = "(after its last call)".to_owned();
                            wait = bound.max(Duration::from_secs(600));
                            // the case is told: a child seen holding more than the residue is read again, and
                            // one that still does is ended here, BETWEEN cases -- the next case begins in a new
                            // child, charged nothing of this one's (no line of the next case has been read)
                            if held {
                                held = false;
                                if let Some(mib) = resident_mib(child.id()).filter(|mib| *mib > residue) {
                                    left = Some(mib);
                                    let _ = child.kill();
                                    break;
                                }
                            }
                        }
                        "@@done" => done = true,
                        _ => {}
                    }
                    deadline = Instant::now() + wait;
                }
                Err(mpsc::RecvTimeoutError::Timeout) => {
                    if Instant::now() >= deadline {
                        silent = true;
                        let _ = child.kill();
                        break;
                    }
                    if let Some(mib) = resident_mib(child.id()) {
                        if mib > totals.resident.0 {
                            totals.resident = (mib, last_case.unwrap_or(usize::MAX), last_call.clone());
                        }
                        if mib > memory {
                            heavy = Some(mib);
                            let _ = child.kill();
                            break;
                        }
                        held |= mib > residue;
                    }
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
        if let (Some(mib), Some(case)) = (left, last_case) {
            totals.restarted.0 += 1;
            if mib > totals.restarted.1 {
                (totals.restarted.1, totals.restarted.2) = (mib, case);
            }
            from = case + 1;
            continue;
        }
        let Some(case) = last_case else {
            totals.failures.push((
                usize::MAX,
                format!("a child of job {job} failed before its first case: {status}; {stderr_tail}"),
            ));
            return totals;
        };
        let why = if let Some(mib) = heavy {
            format!("MEMORY {mib} MiB resident, more than the {memory} MiB a child may hold, at call {last_call}")
        } else if silent {
            format!("HANG no answer within {} s at call {last_call}", wait.as_secs())
        } else {
            format!("ABORT the process died ({status}) at call {last_call}: {stderr_tail}")
        };
        eprintln!("  case {case}: {why}");
        totals.failures.push((case, why));
        from = case + 1;
    }
}

/// The classes a refusal of the seam may name (SEAM.md section 5): the thirteen kinds' classes, which are every class
/// the dialects' code throws, and the JVM's `OutOfMemoryError` (main's end where its writer holds no more text: the
/// writer's cap and the pick's bound, stage S step S3). Any other is `INTERNAL` at the seam with the class in the
/// message, and marked here.
pub const NAMED: &[&str] = &[
    "com.legend.sql.DialectCapability",
    "java.lang.IllegalStateException",
    "java.lang.IllegalArgumentException",
    "java.lang.UnsupportedOperationException",
    "com.legend.error.NotImplementedException",
    "java.lang.NullPointerException",
    "java.lang.ClassCastException",
    "java.lang.IndexOutOfBoundsException",
    "java.lang.NumberFormatException",
    "java.lang.StackOverflowError",
    "java.lang.StringIndexOutOfBoundsException",
    "java.lang.ArithmeticException",
    "java.util.NoSuchElementException",
    "java.lang.OutOfMemoryError",
];

/// The test: as a child, its share of the cases; with `LITE_FUZZ_ONLY`, one case, traced; else the parent, which runs
/// the children, prints the numbers and fails on any panic, abort or hang.
pub fn run(name: &str, test: &str, ask: &AskFn) {
    // a mutated tree nests deeper than a test thread's stack holds
    std::thread::scope(|scope| {
        std::thread::Builder::new()
            .stack_size(1 << 30)
            .spawn_scoped(scope, || run_here(name, test, ask))
            .expect("the engine's thread")
            .join()
            .unwrap_or_else(|payload| std::panic::resume_unwind(payload));
    });
}

fn run_here(name: &str, test: &str, ask: &AskFn) {
    if let Ok(spec) = std::env::var("LITE_FUZZ_CHILD") {
        child(&spec, ask);
        return;
    }
    let plan = Plan::load();
    if std::env::var("LITE_FUZZ_LIST").is_ok() {
        for index in 0..plan.fixed() {
            let case = plan.fixed_case(index);
            println!(
                "[{name}] fixed {index}\t{}\t{} calls\t{} bytes",
                case.what,
                case.asks.len(),
                case.bytes
            );
        }
        return;
    }
    if let Ok(asked) = std::env::var("LITE_FUZZ_SHAPE") {
        // `<a deep or wide shape's name>@<levels>,<levels>,...`: each call's answer and time, for a growth table
        let (shape, levels) = asked.split_once('@').expect("LITE_FUZZ_SHAPE is <name>@<levels>,...");
        for n in levels
            .split(',')
            .map(|n| n.parse::<usize>().expect("a number of levels"))
        {
            let deep = SHAPES.iter().find(|s| s.name == shape).map(|s| (s.key, (s.build)(n)));
            let wide = WIDES.iter().find(|s| s.name == shape).map(|s| ("query", (s.build)(n)));
            let (key, input) = deep.or(wide).expect("a shape of that name");
            let args = format!("{{\"{key}\":{input}}}");
            if let Ok(dir) = std::env::var("LITE_FUZZ_SHAPE_TEXT") {
                // the shape's args as a file, asked of nothing: the input of a measurement outside this test
                // (main's Java at a depth the seam does not read: docs/rust-port/sql-fuzz/depth-main.tsv)
                let file = format!("{dir}/{}@{n}.json", shape.replace(' ', "_"));
                std::fs::write(&file, &args).expect("the shape's text is written");
                println!("[{name}] wrote {file}\t{key}\t{} bytes\t{} levels of JSON", args.len(), depth_of(&args));
                continue;
            }
            let ops: &[&str] = if key == "query" {
                QUERY_OPS
            } else {
                &["dml.render", "dml.renderStatement"]
            };
            let only_op = std::env::var("LITE_FUZZ_OP").ok();
            let only_dialect = std::env::var("LITE_FUZZ_DIALECT").ok();
            let mut asks = Vec::new();
            for dialect in DIALECTS
                .iter()
                .filter(|d| only_dialect.as_deref().is_none_or(|o| o == **d))
            {
                for op in ops.iter().filter(|o| only_op.as_deref().is_none_or(|x| x == **o)) {
                    asks.push(self::ask(
                        format!("{dialect} {op} x{n}"),
                        spec_of(dialect, None),
                        op,
                        args.clone(),
                    ));
                }
            }
            let case = Case {
                index: 0,
                what: format!("{shape} x{n}"),
                bytes: args.len(),
                asks,
            };
            ask_case(&case, true, ask);
        }
        return;
    }
    if let Ok(only) = std::env::var("LITE_FUZZ_ONLY") {
        let index: usize = only.parse().expect("LITE_FUZZ_ONLY is a case's index");
        let case = plan.case(index);
        if let Ok(dir) = std::env::var("LITE_FUZZ_DUMP") {
            dump(&dir, &case);
        }
        let rec = ask_case(&case, true, ask);
        println!(
            "[{name}] case {index}: {} bytes of args, {} calls, {} failures",
            case.bytes, rec.calls, rec.fails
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
            .unwrap_or(BOUND_SECS),
    );
    let first = first_case(&plan);
    let started = Instant::now();
    let per_job: Vec<Totals> = std::thread::scope(|scope| {
        let handles: Vec<_> = (0..jobs)
            .map(|job| scope.spawn(move || supervise(test, job, jobs, bound, first)))
            .collect();
        handles
            .into_iter()
            .map(|h| h.join().expect("a supervisor ends"))
            .collect()
    });
    let mut all = Totals::default();
    for t in per_job {
        all.cases += t.cases;
        all.bytes += t.bytes;
        all.calls += t.calls;
        all.answers += t.answers;
        all.refusals += t.refusals;
        all.depth += t.depth;
        all.boundary += t.boundary;
        all.read += t.read;
        all.read_answered += t.read_answered;
        all.left_out += t.left_out;
        for (class, n) in t.classes {
            *all.classes.entry(class).or_default() += n;
        }
        all.hash = all.hash.wrapping_add(t.hash);
        all.failures.extend(t.failures);
        all.slowest.extend(t.slowest);
        all.scales.extend(t.scales);
        all.slow_calls.extend(t.slow_calls);
        all.ladders.extend(t.ladders);
        all.grown.extend(t.grown);
        if t.resident.0 > all.resident.0 {
            all.resident = t.resident;
        }
        all.restarted.0 += t.restarted.0;
        if t.restarted.1 > all.restarted.1 {
            (all.restarted.1, all.restarted.2) = (t.restarted.1, t.restarted.2);
        }
    }
    all.slow_calls.sort_unstable_by(|a, b| b.cmp(a));
    for (micros, index, bytes, what) in all.slow_calls.iter().take(12) {
        println!(
            "[{name}]   slowest call: {} ms, {bytes} bytes of answer, case {index} ({})",
            micros / 1_000,
            head(what, 200)
        );
    }
    ladders(name, &all.ladders);
    grown(name, &all.grown);
    all.slowest.sort_unstable_by(|a, b| b.cmp(a));
    for (millis, index, what) in all.slowest.iter().take(8) {
        println!("[{name}]   slowest: {millis} ms, case {index} ({})", head(what, 160));
    }
    growth(name, &all.scales);
    all.failures.sort();
    let count = |tag: &str| all.failures.iter().filter(|f| f.1.contains(tag)).count();
    let (panics, aborts, hangs, heavy) = (count("PANIC"), count("ABORT"), count("HANG"), count("MEMORY"));
    let size = if plan.full { "full" } else { "lane" };
    println!(
        "[{name}] seed {SEED:#018x}, size {size}: {} oracle lines x {} mutations + {} fixed cases = {} inputs ({} bytes of args)",
        plan.lines,
        plan.rounds,
        plan.fixed(),
        plan.before(),
        all.bytes
    );
    println!(
        "[{name}] and the later ops' cases (the {} ops named since stage S step S4), numbered from {}: {} ops oracle lines x 1 mutation + {} fixed cases = {} inputs; {} inputs in all{}",
        OPS_UNTIL_R - OPS_UNTIL_S4,
        plan.before(),
        plan.later_lines,
        plan.later() - plan.later_lines,
        plan.later(),
        plan.before() + plan.later(),
        match (std::env::var("LITE_FUZZ_FROM"), std::env::var("LITE_FUZZ_UPTO")) {
            (Err(_), Err(_)) => String::new(),
            (from, upto) => format!(
                " (ASKED: those from {} up to {} -- a look, not a run of the size)",
                from.unwrap_or_else(|_| "0".to_owned()),
                upto.unwrap_or_else(|_| "the last".to_owned())
            ),
        }
    );
    println!(
        "[{name}] {} calls: {} answers, {} refusals ({} of them of an input nested past MirJson's limit), {} refusals at the boundary; {} calls with an input MirJson's reader read (the renderer entered): {} answers, {} refusals; {} ladder calls left out past a {LADDER_BYTES}-byte answer",
        all.calls,
        all.answers,
        all.refusals,
        all.depth,
        all.boundary,
        all.read,
        all.read_answered,
        all.read - all.read_answered,
        all.left_out
    );
    // a class with `+`: the refusals of an input the reader read
    let mut classes: BTreeMap<&str, (u64, u64)> = BTreeMap::new();
    for (class, n) in &all.classes {
        if class.starts_with(LATER) {
            continue;
        }
        let entry = classes.entry(class.trim_end_matches('+')).or_default();
        entry.0 += n;
        if class.ends_with('+') {
            entry.1 += n;
        }
    }
    for (class, (n, read)) in &classes {
        let note = if NAMED.contains(class) {
            ""
        } else if class.contains("[NUL-in-message]") {
            "  <- a refusal whose message holds a NUL: escaped at the C boundary (SEAM.md section 5)"
        } else {
            "  <- NOT A NAMED REFUSAL of SEAM.md section 5"
        };
        println!("[{name}]   refusals of class {class}: {n} ({read} of an input the reader read){note}");
    }
    println!(
        "[{name}] panics {panics}, aborts (stack overflows) {aborts}, hangs {hangs}, calls past the memory bound {heavy}, other failures {}; digest {:016x}; {} inputs answered whole; {:.1} s on {jobs} jobs; the time bound {} s a call; the children's most resident memory seen {} MiB (at case {}, call {}); children ended between two cases for the memory they still held {} (the most {} MiB, after case {})",
        all.failures.len() - panics - aborts - hangs - heavy,
        all.hash,
        all.cases,
        started.elapsed().as_secs_f64(),
        bound.as_secs(),
        all.resident.0,
        all.resident.1,
        head(&all.resident.2, 120),
        all.restarted.0,
        all.restarted.1,
        if all.restarted.0 == 0 { "-".to_owned() } else { all.restarted.2.to_string() }
    );
    let dir = std::env::var("LITE_FUZZ_DUMP").ok();
    for (index, why) in all.failures.iter().take(60) {
        if *index == usize::MAX {
            println!("[{name}]   {why}");
            continue;
        }
        println!("[{name}]   case {index}: {}", head(why, 600));
    }
    if let Some(dir) = &dir {
        let mut dumped = BTreeSet::new();
        for (index, _) in all.failures.iter().filter(|f| f.0 != usize::MAX) {
            if dumped.len() < 40 && dumped.insert(*index) {
                dump(dir, &plan.case(*index));
            }
        }
    }
    // the later ops, each: its calls, its answers, and its oracle lines answered as main was asked them
    let later = |what: &str, op: &str| all.classes.get(&format!("{LATER}{what}:{op}")).copied().unwrap_or(0);
    let mut unanswered = Vec::new();
    for op in &OPS[OPS_UNTIL_S4..OPS_UNTIL_R] {
        println!(
            "[{name}]   later op {op}: {} calls, {} answers ({} of them an oracle line main answered, asked as main was asked it)",
            later("asked", op),
            later("answered", op),
            later("seed", op)
        );
        if later("seed", op) == 0 {
            unanswered.push(*op);
        }
    }
    assert!(
        all.failures.is_empty(),
        "{name}: {panics} panics, {aborts} aborts, {hangs} hangs, {} failures in all (LITE_FUZZ_ONLY=<case> asks one again)",
        all.failures.len()
    );
    // a run of the size enters every later op's body: each answers a line main answered
    if first == 0 && std::env::var("LITE_FUZZ_UPTO").is_err() {
        assert!(
            unanswered.is_empty(),
            "{name}: no oracle line of {unanswered:?} was answered as main answered it: the op's body is not entered"
        );
    }
    assert_eq!(
        all.cases as usize,
        plan.cases().saturating_sub(first),
        "{name}: every input was answered whole"
    );
}

/// A case's calls, written to `dir`: `case-<index>.txt` (what it is, each call's label, spec and op) and each call's
/// args as `case-<index>.<n>.args.json`.
fn dump(dir: &str, case: &Case) {
    let mut list = format!("{}\n", case.what);
    for (n, a) in case.asks.iter().enumerate() {
        list.push_str(&format!("{n}\t{}\t{}\t{}\n", a.label, a.op, a.spec));
        std::fs::write(format!("{dir}/case-{}.{n}.args.json", case.index), &a.args).unwrap();
    }
    std::fs::write(format!("{dir}/case-{}.txt", case.index), list).unwrap();
}

/// The asks left out for their pilots' growth: how many, and what multiplied, by its count.
fn grown(name: &str, left_out: &[String]) {
    // what multiplied (the case's mutation without its numbers) and the dialect -> (count, an example)
    let mut by: BTreeMap<String, (usize, String)> = BTreeMap::new();
    for line in left_out {
        let f: Vec<&str> = line.split('\t').collect();
        let did = f[0].split_once(": ").map_or(f[0], |x| x.1);
        let did = did.rsplit("; ").next().unwrap_or(did);
        let key: String = did.chars().filter(|c| !c.is_ascii_digit()).collect();
        let dialect = f.get(1).map_or("", |l| l.split(' ').next().unwrap_or(""));
        let entry = by.entry(format!("{key}, {dialect}")).or_default();
        entry.0 += 1;
        if entry.1.is_empty() {
            entry.1 = format!(
                "{} bytes at 2 copies, {} at 3, {} at 4, {} at 5: {} bytes at {} copies",
                f.get(2).unwrap_or(&"?"),
                f.get(3).unwrap_or(&"?"),
                f.get(4).unwrap_or(&"?"),
                f.get(5).unwrap_or(&"?"),
                f.get(7).unwrap_or(&"?"),
                f.get(6).unwrap_or(&"?")
            );
        }
    }
    println!(
        "[{name}] {} calls left out: their pilots' answers (2, 3, 4 and 5 copies) grow to more than {PILOT_BYTES} bytes; by what multiplied, the 24 most met of {}:",
        left_out.len(),
        by.len()
    );
    let mut rows: Vec<(usize, &String, &String)> = by.iter().map(|(k, (n, example))| (*n, k, example)).collect();
    rows.sort_unstable_by(|a, b| b.cmp(a));
    for (n, key, example) in rows.iter().take(24) {
        println!("[{name}]   {n}: {key} ({example})");
    }
}

/// The ladders an answer over the size closed: how many, and the largest answers and the longest calls among them.
fn ladders(name: &str, closed: &[String]) {
    // (bytes, micros, what and label)
    let mut rows: Vec<(u64, u64, String)> = closed
        .iter()
        .filter_map(|line| {
            let f: Vec<&str> = line.split('\t').collect();
            Some((
                f.get(2)?.parse().ok()?,
                f.get(3)?.parse().ok()?,
                format!("{}: {}", f[0], f[1]),
            ))
        })
        .collect();
    println!(
        "[{name}] {} ladders closed by an answer of more than {LADDER_BYTES} bytes; the 6 largest answers and the 6 longest calls among them:",
        rows.len()
    );
    rows.sort_unstable_by(|a, b| b.cmp(a));
    for (bytes, micros, what) in rows.iter().take(6) {
        println!("[{name}]   {bytes} bytes in {} ms: {}", micros / 1_000, head(what, 200));
    }
    rows.sort_unstable_by(|a, b| (b.1, b.0, &b.2).cmp(&(a.1, a.0, &a.2)));
    for (bytes, micros, what) in rows.iter().take(6) {
        println!(
            "[{name}]   {} ms for {bytes} bytes: {}",
            micros / 1_000,
            head(what, 200)
        );
    }
}

/// The wide shapes' times by width: a shape whose time grows faster than its width is named.
fn growth(name: &str, scales: &[String]) {
    // (what without its width, label) -> (width, micros, bytes)
    type Row = Vec<(usize, u64, usize)>;
    let mut rows: BTreeMap<(String, String), Row> = BTreeMap::new();
    for line in scales {
        let f: Vec<&str> = line.split('\t').collect();
        if f.len() != 5 {
            continue;
        }
        let shape = f[0].rsplit_once(" x").map_or(f[0], |s| s.0).to_owned();
        rows.entry((shape, f[1].to_owned())).or_default().push((
            f[2].parse().unwrap_or(0),
            f[3].parse().unwrap_or(0),
            f[4].parse().unwrap_or(0),
        ));
    }
    let mut worst: Vec<(f64, String)> = Vec::new();
    for ((shape, label), mut points) in rows {
        points.sort_unstable();
        let (Some(first), Some(last)) = (points.first(), points.last()) else {
            continue;
        };
        if first.0 == last.0 || first.1 == 0 {
            continue;
        }
        let exponent = (last.1 as f64 / first.1 as f64).ln() / (last.0 as f64 / first.0 as f64).ln();
        let times: Vec<String> = points
            .iter()
            .map(|p| format!("{}: {} us, {} bytes", p.0, p.1, p.2))
            .collect();
        worst.push((
            exponent,
            format!("{shape}, {label}: {} => exponent {exponent:.2}", times.join("; ")),
        ));
    }
    worst.sort_by(|a, b| b.0.total_cmp(&a.0));
    println!(
        "[{name}] the wide shapes' time by width, the {} steepest of {}:",
        worst.len().min(12),
        worst.len()
    );
    for (exponent, row) in worst.iter().take(12) {
        let mark = if *exponent > 1.5 { "  <- MORE THAN LINEAR" } else { "" };
        println!("[{name}]   {row}{mark}");
    }
}
