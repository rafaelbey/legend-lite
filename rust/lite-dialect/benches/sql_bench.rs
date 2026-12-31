// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The SQL generation benchmark's native side (docs/rust-port/SQL_BENCH.md; bar item 7 of the SQL gate): lite-dialect's
//! renderer called directly -- no JVM, no hand-off -- over the input sets rust/tools/parser-bench/sql_inputs.py
//! writes, with the statistics rust/tools/parser-bench/SqlBench.java takes of main's Java dialects, by the same
//! definitions. A fixed harness with no dependency, as the parser's (rust/lite-front/benches/parser_bench.rs).
//! `sql_bench_native` is this file under the allocator the library ships with (the timed binary);
//! `sql_bench_alloc` is it under a counting allocator (bytes a call).
//!
//! `sql_bench MODE FILE [key=value...]`; FILE is `<class>.<Dialect>.bin`, one line
//! `rust<TAB>class<TAB>Dialect/op<TAB>metric<TAB>value` per number:
//!   run      per op: warm-up (batches of whole passes until three in a row are within 2%), every call timed
//!            (p50/p95/p99), then for each count of `threads=1,12` that many threads walking the set for `seconds`
//!   cold     the first call of the process: the file's first item
//!   mem      per op: bytes and allocations a call over one pass (sql_bench_alloc)
//!   rss      `passes` passes of every op, for the driver's /usr/bin/time -l
//!   verify   every item answered once and held to Java's frozen SQL text (never timed)
//!   finer    A PROCESS OF ITS OWN, never part of a gated run (so no gated number's JIT or cache state moves): per op
//!            the same warm-up, then two reported figures. `p50/p95/p99_k1_ns`: every call timed alone, the gated
//!            definition again in this process. `p50/p95/p99_k<K>_ns` (`k=K`, default 16; `finer_k` prints K): a
//!            SAMPLE IS K BACK-TO-BACK CALLS OF ONE ITEM under one pair of clock reads, written as sample/K. The
//!            clock both harnesses read ticks 125/3 ns (mach_absolute_time, 24 MHz; `tick_on_share_k1` is the share
//!            of single-call durations that are a whole number of ticks), so a K-call sample resolves 125/(3K) ns
//!            a call. The sampled unit CHANGES: a percentile of K-call means of one statement, not of single calls
//!            (a one-call spike is spread over K). `hist=PATH` writes the single-call durations as `ns<TAB>count`.
//! Options: `dialect=fresh` (default: a dialect made for each call INSIDE the timed region, as the seam makes one per
//! call and as main's `Databases.dialect` makes one per use) or `dialect=held` (one dialect a thread, made before the
//! clock: a reported view); `decode=1` (a reported view: the region also reads the MirJson text into the tree, what
//! the seam does per call); `only=OP`.
//!
//! THE TIMED REGION of a call: [the dialect made,] the render of a tree that is already in memory, and the drop of
//! the answer. Rust's `render` and `render_statement` take the tree BY VALUE, so each call is handed a clone made
//! BEFORE the clock starts, and the region includes the consumption (the drop) of that tree, which Java's side never
//! pays (its collector frees inside its passes). Because the clone sits between calls, every metric counts IN-REGION
//! time only: a throughput is calls over the sum of the regions' time (per thread, the threads' rates added), and
//! bytes a call are counted between a region's start and its end. Java's side uses the same definitions.
//! Every call runs on a thread of 512 MiB of stack (the hand-off worker's).
//!
//! THE PLANTING KNOB (bench-only: it shows the 10% regression test red on a known slowdown; unset in every gate,
//! record and reference take). `SQL_BENCH_PLANT="<class>:<Dialect>/<op>=<fraction>;..."`: in `run` mode, every timed
//! call of a named door is followed by a busy-wait on this bench's own clock of `fraction` times THAT call's measured
//! time, counted in the call's region -- in the latency samples (so in the passes, which are their sums) and in the
//! throughput loops of every thread count; the warm-up is not planted. Such a door also prints `plant_fraction` and
//! `plant_achieved_latency`, `_pass`, `_<threads>t`: the waits' time over the calls' own time. A door not named runs
//! the loops as they were: the planted loops are functions of their own, chosen once a door outside the loops.

use lite_dialect::SqlDialect;
use lite_dialect::seam::open;
use lite_json::parse_with_depth;
use lite_sql::{MAX_DEPTH, SqlDdl, SqlDml, SqlQuery, read_ddl, read_dml, read_query};
use std::hint::black_box;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

/// The counting allocator's two thread-local counters, when this is `sql_bench_alloc`: (bytes, allocations).
pub type Counters = fn() -> (u64, u64);

const STACK: usize = 512 << 20;

/// The setup ops that take no oracle input: each call a fixed bundle of the dialect's own answers.
const SYNTHETIC: [&str; 4] = ["names", "facts", "catalog", "host"];
const NAMES: [&str; 6] = ["orders", "Order Items", "select", "tradeId", "a\"b", "PERSON_1"];
/// The ops in the order their groups are measured.
const OPS: [&str; 9] = [
    "query.renderStatement",
    "query.render",
    "ddl.render",
    "dml.render",
    "dml.renderStatement",
    "names",
    "facts",
    "catalog",
    "host",
];

enum Tree {
    Query(SqlQuery),
    Ddl(SqlDdl),
    Dml(SqlDml),
    None,
}

struct Item {
    op: String,
    sha: String,
    /// the MirJson text (the `decode=1` view reads it inside the region)
    mir: String,
    tree: Tree,
    /// Java's frozen SQL text
    answer: String,
}

fn read(path: &str, synthetic: bool) -> Vec<Item> {
    let data = std::fs::read(path).unwrap_or_else(|e| panic!("{path}: {e}"));
    let mut items = Vec::new();
    let mut at = 0;
    while at < data.len() {
        let end = at + data[at..].iter().position(|b| *b == b'\n').expect("a header line");
        let head: Vec<&str> = std::str::from_utf8(&data[at..end]).unwrap().split('\t').collect();
        let (bytes, answer_bytes): (usize, usize) = (head[2].parse().unwrap(), head[3].parse().unwrap());
        let mir = std::str::from_utf8(&data[end + 1..end + 1 + bytes]).expect("UTF-8").to_owned();
        let from = end + 1 + bytes + 1;
        let answer = std::str::from_utf8(&data[from..from + answer_bytes]).expect("UTF-8").to_owned();
        let tree = decode(head[0], &mir);
        items.push(Item {
            op: head[0].to_owned(),
            sha: head[1].to_owned(),
            mir,
            tree,
            answer,
        });
        at = from + answer_bytes + 1;
    }
    if synthetic {
        for op in SYNTHETIC {
            items.push(Item {
                op: op.to_owned(),
                sha: "-".to_owned(),
                mir: String::new(),
                tree: Tree::None,
                answer: String::new(),
            });
        }
    }
    items
}

/// The MirJson text read into its tree, as the seam reads an op's argument.
fn decode(op: &str, mir: &str) -> Tree {
    let doc = parse_with_depth(mir, MAX_DEPTH).unwrap_or_else(|e| panic!("{op}: unreadable JSON: {e}"));
    let o = doc.as_obj().expect("a MirJson object");
    match op {
        "query.renderStatement" | "query.render" => Tree::Query(read_query(o).expect("a query")),
        "ddl.render" => Tree::Ddl(read_ddl(o).expect("a ddl")),
        "dml.render" | "dml.renderStatement" => Tree::Dml(read_dml(o).expect("a dml")),
        other => panic!("no op {other}"),
    }
}

/// What a call is handed: made before the clock (a query's clone; the `decode=1` view hands nothing).
enum Handed<'a> {
    Query(SqlQuery),
    Ddl(&'a SqlDdl),
    Dml(&'a SqlDml),
    Text(&'a str),
    None,
}

fn hand(item: &Item, decode_in_region: bool) -> Handed<'_> {
    match &item.tree {
        Tree::None => Handed::None,
        _ if decode_in_region => Handed::Text(&item.mir),
        Tree::Query(q) => Handed::Query(q.clone()),
        Tree::Ddl(d) => Handed::Ddl(d),
        Tree::Dml(d) => Handed::Dml(d),
    }
}

fn joined(parts: Result<Vec<String>, lite_dialect::Refusal>) -> String {
    match parts {
        Ok(p) => p.join("\u{1}"),
        Err(r) => format!("!{}", r.class.rsplit('.').next().unwrap_or(r.class)),
    }
}

/// One op of `d` over what it was handed: the SQL text (a synthetic op: its answers' text), or None for a refusal.
fn answer(d: &dyn SqlDialect, op: &str, handed: Handed<'_>) -> Option<String> {
    let handed = match handed {
        Handed::Text(mir) => match decode(op, mir) {
            Tree::Query(q) => Handed::Query(q),
            Tree::Ddl(x) => return d.render_ddl(&x).ok(),
            Tree::Dml(x) if op == "dml.render" => return d.render_dml(&x).ok(),
            Tree::Dml(x) => return d.render_dml_statement(&x).ok().map(|s| s.sql),
            Tree::None => unreachable!(),
        },
        other => other,
    };
    match (op, handed) {
        ("query.renderStatement", Handed::Query(q)) => d.render_statement(q).ok().map(|s| s.sql),
        ("query.render", Handed::Query(q)) => d.render(q).ok(),
        ("ddl.render", Handed::Ddl(x)) => d.render_ddl(x).ok(),
        ("dml.render", Handed::Dml(x)) => d.render_dml(x).ok(),
        ("dml.renderStatement", Handed::Dml(x)) => d.render_dml_statement(x).ok().map(|s| s.sql),
        ("names", _) => {
            let mut out = Vec::new();
            for n in NAMES {
                out.push(d.physical_name(n));
                out.push(d.stored_name(n, false));
                out.push(d.stored_name(n, true));
                out.push(d.insert_column_name(n, false));
            }
            Some(out.join("\u{1}"))
        }
        ("facts", _) => Some(format!(
            "{}\u{1}{}\u{1}{}",
            d.session_setup().join("\u{1}"),
            d.timestamp_column_digits(),
            d.finest_timestamp_digits()
        )),
        ("catalog", _) => Some(joined(d.catalog_columns_query("main", "orders").map(|q| vec![q]))),
        ("host", _) => {
            let h = d.host_operations();
            Some(format!(
                "{}\u{2}{}\u{2}{}",
                joined(h.open_database("bench_db")),
                joined(h.use_database("bench_db")),
                joined(h.close_database("bench_db"))
            ))
        }
        (other, _) => panic!("no op {other}"),
    }
}

struct Mode {
    spec: String,
    held: bool,
    decode: bool,
}

/// One timed call: (the region's nanoseconds, whether it answered). `held` is the thread's own dialect, when the mode
/// holds one. The clone a query's render consumes is made before the clock.
fn timed(mode: &Mode, held: Option<&dyn SqlDialect>, item: &Item) -> (u64, bool) {
    let handed = hand(item, mode.decode);
    let t0 = Instant::now();
    let answered = match held {
        Some(d) => black_box(answer(d, &item.op, black_box(handed))).is_some(),
        None => {
            let d = open(&mode.spec).expect("the dialect");
            black_box(answer(d.as_ref(), &item.op, black_box(handed))).is_some()
        }
    };
    (t0.elapsed().as_nanos() as u64, answered)
}

/// K back-to-back calls of one item under ONE pair of clock reads (the `finer` mode): the region's nanoseconds and
/// whether all answered. The K clones a query's renders consume are made before the clock; each answer is dropped
/// inside the region, as in [`timed`]; the clock stops before the buffer that held the clones is freed.
fn timed_k(mode: &Mode, held: Option<&dyn SqlDialect>, item: &Item, k: usize) -> (u64, bool) {
    let handed: Vec<Handed<'_>> = (0..k).map(|_| hand(item, mode.decode)).collect();
    let mut handed = handed.into_iter();
    let mut answered = true;
    let t0 = Instant::now();
    for h in handed.by_ref() {
        answered &= match held {
            Some(d) => black_box(answer(d, &item.op, black_box(h))).is_some(),
            None => {
                let d = open(&mode.spec).expect("the dialect");
                black_box(answer(d.as_ref(), &item.op, black_box(h))).is_some()
            }
        };
    }
    let ns = t0.elapsed().as_nanos() as u64;
    drop(handed);
    (ns, answered)
}

fn held_dialect(mode: &Mode) -> Option<Box<dyn SqlDialect>> {
    mode.held.then(|| open(&mode.spec).expect("the dialect"))
}

/// A pass: (the sum of its regions' nanoseconds, how many answered).
fn pass(mode: &Mode, held: Option<&dyn SqlDialect>, items: &[&Item]) -> (u64, usize) {
    let (mut ns, mut answered) = (0u64, 0usize);
    for item in items {
        let (t, ok) = timed(mode, held, item);
        ns += t;
        answered += usize::from(ok);
    }
    (ns, answered)
}

fn groups(items: &[Item]) -> Vec<(&'static str, Vec<&Item>)> {
    OPS.iter()
        .map(|op| (*op, items.iter().filter(|i| i.op == *op).collect::<Vec<_>>()))
        .filter(|(_, of)| !of.is_empty())
        .collect()
}

struct Out {
    class: String,
    dialect: String,
}

impl Out {
    fn line(&self, op: &str, metric: &str, value: impl std::fmt::Display) {
        println!("rust\t{}\t{}/{op}\t{metric}\t{value}", self.class, self.dialect);
    }
}

fn option(args: &[String], key: &str, default: f64) -> f64 {
    text_option(args, key).map_or(default, |v| v.parse().expect("a number"))
}

fn text_option<'a>(args: &'a [String], key: &str) -> Option<&'a str> {
    args.iter()
        .find_map(|a| a.strip_prefix(key).and_then(|r| r.strip_prefix('=')))
}

/// Nearest rank: the smallest value with at least `p` of the samples at or below it.
fn percentile(sorted: &[u64], p: f64) -> u64 {
    let rank = ((p * sorted.len() as f64).ceil() as usize).clamp(1, sorted.len());
    sorted[rank - 1]
}

/// The warm-up: batches of whole passes (each at least `batch_ms` of in-region time) until three in a row differ by at
/// most 2% (and at least five ran), or `cap` seconds. Answers (batches, seconds, stable, passes a batch, the last
/// batch's in-region ns a pass). A gating set's call that does not answer stops the run.
fn warm_up(
    mode: &Mode,
    held: Option<&dyn SqlDialect>,
    op: &str,
    items: &[&Item],
    batch_ms: f64,
    cap: f64,
    gating: bool,
) -> (usize, f64, bool, usize, f64) {
    let t0 = Instant::now();
    let (first, answered) = pass(mode, held, items);
    assert!(
        !gating || answered == items.len(),
        "{op}: {answered} of {} answered",
        items.len()
    );
    let per_batch = ((batch_ms * 1e6 / (first as f64).max(1.0)).ceil() as usize).max(1);
    let mut times: Vec<f64> = Vec::new();
    loop {
        let mut ns = 0u64;
        for _ in 0..per_batch {
            ns += black_box(pass(mode, held, items)).0;
        }
        times.push(ns as f64);
        let n = times.len();
        let stable = n >= 5 && {
            let last = &times[n - 3..];
            let (lo, hi) = (
                last.iter().cloned().fold(f64::MAX, f64::min),
                last.iter().cloned().fold(0.0, f64::max),
            );
            (hi - lo) / lo <= 0.02
        };
        let spent = t0.elapsed().as_secs_f64();
        if stable || spent >= cap {
            return (n, spent, stable, per_batch, times[n - 1] / per_batch as f64);
        }
    }
}

/// THE PLANTING KNOB (the module's head): the fraction `SQL_BENCH_PLANT` names for this class and door, if any.
fn planted(out: &Out, op: &str) -> Option<f64> {
    let spec = std::env::var("SQL_BENCH_PLANT").ok()?;
    let door = format!("{}:{}/{op}", out.class, out.dialect);
    let fraction: f64 = spec
        .split(';')
        .filter_map(|part| part.split_once('='))
        .find(|(name, _)| *name == door)
        .map(|(_, fraction)| fraction.parse().expect("SQL_BENCH_PLANT: a fraction"))?;
    assert!(
        fraction.is_finite() && fraction > 0.0,
        "SQL_BENCH_PLANT: a fraction over 0"
    );
    Some(fraction)
}

/// A busy-wait on the bench's own clock: it spins until the clock reads `ns` nanoseconds or more past its start, so
/// it is never short. Answers the nanoseconds it took.
fn spin(ns: u64) -> u64 {
    let t0 = Instant::now();
    loop {
        let spent = t0.elapsed().as_nanos() as u64;
        if spent >= ns {
            return spent;
        }
        std::hint::spin_loop();
    }
}

/// One timed call of a PLANTED door: the call as [`timed`] takes it, then a busy-wait of `fraction` times that call's
/// own measured time. Answers (the call's own nanoseconds, the wait's, whether it answered); the region a planted
/// loop counts is their sum.
fn timed_planted(mode: &Mode, held: Option<&dyn SqlDialect>, item: &Item, fraction: f64) -> (u64, u64, bool) {
    let (own, answered) = timed(mode, held, item);
    (own, spin((own as f64 * fraction).ceil() as u64), answered)
}

/// The latency passes of a PLANTED door, as [`latency`]'s own loop with every call followed by its wait: a sample is
/// the call and its wait, a pass the sum of its samples. Answers (how many answered, the calls' own nanoseconds, the
/// waits').
#[inline(never)]
fn planted_passes(
    mode: &Mode,
    held: Option<&dyn SqlDialect>,
    of: &[&Item],
    passes: usize,
    fraction: f64,
    samples: &mut Vec<u64>,
    pass_times: &mut Vec<u64>,
) -> (usize, u64, u64) {
    let (mut answered, mut own_ns, mut wait_ns) = (0usize, 0u64, 0u64);
    for _ in 0..passes {
        let mut p = 0u64;
        for item in of {
            let (own, wait, ok) = timed_planted(mode, held, item, fraction);
            answered += usize::from(ok);
            samples.push(own + wait);
            p += own + wait;
            own_ns += own;
            wait_ns += wait;
        }
        pass_times.push(p);
    }
    (answered, own_ns, wait_ns)
}

fn latency(out: &Out, mode: &Mode, op: &str, of: &[&Item], args: &[String], pass_ns: f64, plant: Option<f64>) {
    let (measure_s, min_passes) = (option(args, "measure_s", 2.0), option(args, "min_passes", 5.0) as usize);
    let min_samples = option(args, "min_samples", 20000.0) as usize;
    let held = held_dialect(mode);
    let held = held.as_deref();
    // enough passes for `measure_s` and at least `min_passes`; more, toward `min_samples` calls, while that keeps
    // the measurement within three times `measure_s`
    let within = (3.0 * measure_s * 1e9 / pass_ns).floor() as usize;
    let passes = ((measure_s * 1e9 / pass_ns).ceil() as usize)
        .max(min_passes)
        .max(min_samples.div_ceil(of.len()).min(within))
        .min((5_000_000 / of.len()).max(min_passes));
    let mut samples: Vec<u64> = Vec::with_capacity(passes * of.len());
    let mut pass_times: Vec<u64> = Vec::with_capacity(passes);
    let mut answered = 0usize;
    if let Some(fraction) = plant {
        // a planted door: the loop of its own; the samples and the passes hold the waits, so both achieved fractions
        // are the one figure
        let (ok, own_ns, wait_ns) = planted_passes(mode, held, of, passes, fraction, &mut samples, &mut pass_times);
        answered = ok;
        let achieved = format!("{:.4}", wait_ns as f64 / own_ns as f64);
        out.line(op, "plant_achieved_latency", &achieved);
        out.line(op, "plant_achieved_pass", &achieved);
    } else {
        for _ in 0..passes {
            let mut p = 0u64;
            for item in of {
                let (ns, ok) = timed(mode, held, item);
                answered += usize::from(ok);
                samples.push(ns);
                p += ns;
            }
            pass_times.push(p);
        }
    }
    let total: u64 = pass_times.iter().sum();
    samples.sort_unstable();
    pass_times.sort_unstable();
    let calls = samples.len();
    out.line(op, "calls", calls);
    out.line(op, "refused", calls - answered);
    out.line(op, "p50_ns", percentile(&samples, 0.50));
    out.line(op, "p95_ns", percentile(&samples, 0.95));
    out.line(op, "p99_ns", percentile(&samples, 0.99));
    out.line(op, "min_ns", samples[0]);
    out.line(op, "max_ns", samples[calls - 1]);
    out.line(op, "mean_ns", format!("{:.1}", total as f64 / calls as f64));
    out.line(op, "pass_ns", percentile(&pass_times, 0.50));
    out.line(op, "pass_min_ns", pass_times[0]);
}

/// Whether a duration is a whole number of the clock's 125/3 ns ticks (a difference of two readings each rounded
/// down to a nanosecond: within one of n * 125 / 3). A clock of nanosecond steps passes 5 values in 125.
fn on_tick(ns: u64) -> bool {
    matches!(ns % 125, 0 | 41 | 42 | 83 | 84)
}

/// The `finer` mode's figures of one op, after its warm-up (the module's head says what they are).
fn finer(out: &Out, mode: &Mode, op: &str, of: &[&Item], args: &[String], pass_ns: f64) {
    let (measure_s, min_passes) = (option(args, "measure_s", 2.0), option(args, "min_passes", 5.0) as usize);
    let min_samples = option(args, "min_samples", 20000.0) as usize;
    let k = option(args, "k", 16.0) as usize;
    assert!(k >= 1, "k=K: at least 1");
    let held = held_dialect(mode);
    let held = held.as_deref();
    let passes_of = |pass_ns: f64| {
        let within = (3.0 * measure_s * 1e9 / pass_ns).floor() as usize;
        ((measure_s * 1e9 / pass_ns).ceil() as usize)
            .max(min_passes)
            .max(min_samples.div_ceil(of.len()).min(within))
            .min((5_000_000 / of.len()).max(min_passes))
    };
    // the single calls, as the gated latency takes them
    let passes = passes_of(pass_ns);
    let mut singles: Vec<u64> = Vec::with_capacity(passes * of.len());
    let mut answered = 0usize;
    for _ in 0..passes {
        for item in of {
            let (ns, ok) = timed(mode, held, item);
            answered += usize::from(ok);
            singles.push(ns);
        }
    }
    singles.sort_unstable();
    out.line(op, "finer_k", k);
    out.line(op, "calls_k1", singles.len());
    out.line(op, "refused_k1", singles.len() - answered);
    out.line(op, "p50_k1_ns", percentile(&singles, 0.50));
    out.line(op, "p95_k1_ns", percentile(&singles, 0.95));
    out.line(op, "p99_k1_ns", percentile(&singles, 0.99));
    let mut distinct = singles.clone();
    distinct.dedup();
    out.line(op, "distinct_durations_k1", distinct.len());
    let on = singles.iter().filter(|ns| on_tick(**ns)).count();
    out.line(
        op,
        "tick_on_share_k1",
        format!("{:.4}", on as f64 / singles.len() as f64),
    );
    if let Some(path) = text_option(args, "hist") {
        let mut text = String::new();
        for d in &distinct {
            let n = singles.partition_point(|s| s <= d) - singles.partition_point(|s| s < d);
            text.push_str(&format!("{d}\t{n}\n"));
        }
        std::fs::write(format!("{path}.{op}.tsv"), text).expect("hist=PATH");
    }
    // K back-to-back calls of one item a sample
    let passes = passes_of(pass_ns * k as f64);
    let mut samples: Vec<u64> = Vec::with_capacity(passes * of.len());
    let mut whole = 0usize;
    for _ in 0..passes {
        for item in of {
            let (ns, ok) = timed_k(mode, held, item, k);
            whole += usize::from(ok);
            samples.push(ns);
        }
    }
    samples.sort_unstable();
    let per_call = |p: f64| format!("{:.1}", percentile(&samples, p) as f64 / k as f64);
    out.line(op, &format!("samples_k{k}"), samples.len());
    out.line(op, &format!("refused_k{k}"), samples.len() - whole);
    out.line(op, &format!("p50_k{k}_ns"), per_call(0.50));
    out.line(op, &format!("p95_k{k}_ns"), per_call(0.95));
    out.line(op, &format!("p99_k{k}_ns"), per_call(0.99));
    out.line(
        op,
        &format!("min_k{k}_ns"),
        format!("{:.1}", samples[0] as f64 / k as f64),
    );
    let total: u64 = samples.iter().sum();
    out.line(
        op,
        &format!("mean_k{k}_ns"),
        format!("{:.1}", total as f64 / (samples.len() * k) as f64),
    );
}

fn finer_mode(out: &Out, mode: &Mode, items: &[Item], args: &[String], gating: bool) {
    let (batch_ms, cap) = (option(args, "batch_ms", 100.0), option(args, "warm_cap_s", 20.0));
    for (op, of) in groups(items) {
        if text_option(args, "only").is_some_and(|o| o != op) {
            continue;
        }
        let held = held_dialect(mode);
        let (_, _, stable, _, pass_ns) = warm_up(mode, held.as_deref(), op, &of, batch_ms, cap, gating);
        drop(held);
        out.line(op, "warmup_stable_finer", u8::from(stable));
        finer(out, mode, op, &of, args, pass_ns);
    }
}

/// `threads` threads, each walking the op's items from its own start with its own dialect(s) for `seconds` after a
/// lead: calls a second of IN-REGION time, each thread's rate, added.
fn throughput(
    out: &Out,
    mode: &Arc<Mode>,
    op: &'static str,
    items: &Arc<Vec<Item>>,
    threads: usize,
    args: &[String],
    plant: Option<f64>,
) {
    let (seconds, lead) = (option(args, "seconds", 2.0), option(args, "lead_s", 0.5));
    let (counting, stop) = (Arc::new(AtomicBool::new(false)), Arc::new(AtomicBool::new(false)));
    let mut handles = Vec::new();
    for t in 0..threads {
        let (items, mode) = (items.clone(), mode.clone());
        let (counting, stop) = (counting.clone(), stop.clone());
        let work = move || {
            let of: Vec<&Item> = items.iter().filter(|i| i.op == op).collect();
            let held = held_dialect(&mode);
            let held = held.as_deref();
            let mut at = t * of.len() / threads;
            let (mut calls, mut ns) = (0u64, 0u64);
            let (mut own_ns, mut wait_ns) = (0u64, 0u64);
            if let Some(fraction) = plant {
                // a planted door: each call followed by its wait, the region their sum
                while !stop.load(Ordering::Relaxed) {
                    let (own, wait, _) = timed_planted(&mode, held, of[at], fraction);
                    if counting.load(Ordering::Relaxed) {
                        calls += 1;
                        ns += own + wait;
                        own_ns += own;
                        wait_ns += wait;
                    }
                    at = (at + 1) % of.len();
                }
            } else {
                while !stop.load(Ordering::Relaxed) {
                    let (region, _) = timed(&mode, held, of[at]);
                    if counting.load(Ordering::Relaxed) {
                        calls += 1;
                        ns += region;
                    }
                    at = (at + 1) % of.len();
                }
            }
            (calls, ns, own_ns, wait_ns)
        };
        handles.push(
            std::thread::Builder::new()
                .stack_size(STACK)
                .spawn(work)
                .expect("a thread"),
        );
    }
    std::thread::sleep(Duration::from_secs_f64(lead));
    counting.store(true, Ordering::Relaxed);
    std::thread::sleep(Duration::from_secs_f64(seconds));
    counting.store(false, Ordering::Relaxed);
    stop.store(true, Ordering::Relaxed);
    let (mut rate, mut calls) = (0.0f64, 0u64);
    let (mut own_ns, mut wait_ns) = (0u64, 0u64);
    for h in handles {
        let (c, ns, own, wait) = h.join().expect("a worker");
        calls += c;
        own_ns += own;
        wait_ns += wait;
        if ns > 0 {
            rate += c as f64 / (ns as f64 / 1e9);
        }
    }
    out.line(op, &format!("calls_per_s_{threads}t"), format!("{rate:.1}"));
    out.line(op, &format!("counted_calls_{threads}t"), calls);
    if plant.is_some() {
        let achieved = format!("{:.4}", wait_ns as f64 / (own_ns as f64).max(1.0));
        out.line(op, &format!("plant_achieved_{threads}t"), achieved);
    }
}

fn run_mode(out: &Out, mode: Mode, items: Vec<Item>, args: &[String], gating: bool) {
    let (batch_ms, cap) = (option(args, "batch_ms", 100.0), option(args, "warm_cap_s", 20.0));
    let threads: Vec<usize> = text_option(args, "threads")
        .unwrap_or("")
        .split(',')
        .filter(|t| !t.is_empty())
        .map(|t| t.parse().expect("a thread count"))
        .collect();
    let (mode, items) = (Arc::new(mode), Arc::new(items));
    let ops: Vec<&'static str> = groups(&items).iter().map(|g| g.0).collect();
    for op in ops {
        if text_option(args, "only").is_some_and(|o| o != op) {
            continue;
        }
        let of: Vec<&Item> = items.iter().filter(|i| i.op == op).collect();
        let held = held_dialect(&mode);
        let (batches, spent, stable, per_batch, pass_ns) =
            warm_up(&mode, held.as_deref(), op, &of, batch_ms, cap, gating);
        drop(held);
        out.line(op, "items", of.len());
        out.line(op, "bytes", of.iter().map(|i| i.mir.len()).sum::<usize>());
        out.line(op, "warmup_passes", batches * per_batch + 1);
        out.line(op, "warmup_s", format!("{spent:.3}"));
        out.line(op, "warmup_stable", u8::from(stable));
        // the planting knob: the door's path is chosen here, once, outside every loop
        let plant = planted(out, op);
        if let Some(fraction) = plant {
            println!(
                "# planted: {fraction} of each timed call of {} {}/{op} (SQL_BENCH_PLANT)",
                out.class, out.dialect
            );
            out.line(op, "plant_fraction", fraction);
        }
        latency(out, &mode, op, &of, args, pass_ns, plant);
        for t in &threads {
            throughput(out, &mode, op, &items, *t, args, plant);
        }
    }
}

fn cold(out: &Out, mode: &Mode, items: &[Item]) {
    let item = &items[0];
    let (ns, answered) = timed(mode, None, item);
    out.line("first", "first_call_ns", ns);
    out.line("first", "first_call_answered", u8::from(answered));
}

fn mem(out: &Out, mode: &Mode, items: &[Item], counters: Option<Counters>) {
    let counters = counters.expect("mem is sql_bench_alloc's mode: this binary counts nothing");
    for (op, of) in groups(items) {
        for _ in 0..2 {
            black_box(pass(mode, None, &of));
        }
        let (mut bytes, mut allocs) = (0u64, 0u64);
        for item in &of {
            let handed = hand(item, mode.decode);
            let (b0, n0) = counters();
            {
                let d = open(&mode.spec).expect("the dialect");
                black_box(answer(d.as_ref(), op, black_box(handed)));
            }
            let (b1, n1) = counters();
            bytes += b1 - b0;
            allocs += n1 - n0;
        }
        out.line(
            op,
            "alloc_bytes_per_call",
            format!("{:.1}", bytes as f64 / of.len() as f64),
        );
        out.line(op, "allocs_per_call", format!("{:.2}", allocs as f64 / of.len() as f64));
    }
}

fn rss(out: &Out, mode: &Mode, items: &[Item], args: &[String]) {
    let passes = option(args, "passes", 1.0) as usize;
    for (op, of) in groups(items) {
        for _ in 0..passes {
            black_box(pass(mode, None, &of));
        }
        out.line(op, "rss_passes", passes);
    }
    out.line("all", "rss_ran", 1);
}

/// 64-bit FNV-1a of a text's UTF-8 bytes.
fn fnv(text: &str) -> u64 {
    text.bytes().fold(0xcbf2_9ce4_8422_2325, |h, b| {
        (h ^ u64::from(b)).wrapping_mul(0x0100_0000_01b3)
    })
}

/// Every item answered once by a fresh dialect and held to Java's frozen SQL text; a synthetic op's answer is printed
/// as its hash, for the driver to hold the two sides to each other.
fn verify(out: &Out, mode: &Mode, items: &[Item]) {
    for (op, of) in groups(items) {
        let mut same = 0usize;
        for item in &of {
            let d = open(&mode.spec).expect("the dialect");
            let got = answer(d.as_ref(), op, hand(item, false));
            if SYNTHETIC.contains(&op) {
                out.line(op, "answer_fnv", format!("{:016x}", fnv(got.as_deref().unwrap_or("!"))));
                same += 1;
            } else if got.as_deref() == Some(item.answer.as_str()) {
                same += 1;
            } else {
                out.line(op, "differs", &item.sha);
            }
        }
        out.line(op, "verified", of.len());
        out.line(op, "as_java", same);
    }
}

/// `allocator`: the global allocator the binary set (`system`, `counting`, `mimalloc`), printed as a `# allocator`
/// line so the driver holds each binary to the allocator it is timed as.
pub fn run(allocator: &str, counters: Option<Counters>) {
    let args: Vec<String> = std::env::args().skip(1).collect();
    // with no mode (or cargo's own `--bench`): nothing to measure, so `cargo test --all-targets` passes over it
    let Some(mode_name) = args.first().filter(|m| !m.starts_with("--")).cloned() else {
        eprintln!("sql_bench MODE FILE [key=value...] (rust/tools/parser-bench/bench.py sql ...)");
        return;
    };
    println!("# allocator {allocator}");
    let work = move || {
        let path = &args[1];
        let name = std::path::Path::new(path).file_name().unwrap().to_str().unwrap();
        let mut parts = name.split('.');
        let out = Out {
            class: parts.next().unwrap().to_owned(),
            dialect: parts.next().expect("<class>.<Dialect>.bin").to_owned(),
        };
        let mode = Mode {
            spec: format!("{{\"dialect\":\"{}\",\"server\":null}}", out.dialect),
            held: text_option(&args, "dialect") == Some("held"),
            decode: text_option(&args, "decode") == Some("1"),
        };
        let setup = out.class == "setup";
        let items = read(path, setup && mode_name != "cold");
        match mode_name.as_str() {
            "run" => run_mode(&out, mode, items, &args, !setup),
            "cold" => cold(&out, &mode, &items),
            "mem" => mem(&out, &mode, &items, counters),
            "rss" => rss(&out, &mode, &items, &args),
            "verify" => verify(&out, &mode, &items),
            "finer" => finer_mode(&out, &mode, &items, &args, !setup),
            other => panic!("no mode {other}"),
        }
    };
    std::thread::Builder::new()
        .name("sql-bench".to_owned())
        .stack_size(STACK)
        .spawn(work)
        .expect("the render thread")
        .join()
        .expect("the benchmark");
}

#[allow(dead_code)]
fn main() {
    run("system", None);
}
