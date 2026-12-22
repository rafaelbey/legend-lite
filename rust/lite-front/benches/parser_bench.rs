// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The parser benchmark's native side (docs/rust-port/PARSER_BENCH.md; bar item 7 of the parser gate): lite-front's
//! doors called directly -- no JVM, no hand-off -- over the input sets rust/tools/parser-bench/inputs.py writes, with
//! the statistics rust/tools/parser-bench/ParserBench.java takes of main's Java parser, by the same definitions.
//! A fixed harness with no dependency (criterion would bring crates.io and Bazel's crate universe, a change to
//! MODULE.bazel). Run by rust/tools/parser-bench/run.sh; `parser_bench_alloc` is this file again under a counting
//! allocator, for the `mem` mode alone, so the timed binary allocates as the shipped library does.
//!
//! `parser_bench MODE FILE [key=value...]`, one line `rust<TAB>class<TAB>door<TAB>metric<TAB>value` per number:
//!   warm        per door: warm-up (batches of whole passes until three in a row are within 2%), then every call timed
//!   throughput  per door: `threads` threads each walking the set for `seconds`, calls and megabytes a second
//!   cold        the first call of the process: the file's one item
//!   mem         per door: bytes and allocations a call over one pass (parser_bench_alloc)
//!   rss         `passes` passes of every door, for the driver's /usr/bin/time -l
//! `only=DOOR` narrows warm and throughput to one door; `items` prints each door's slowest items (tuning aids).
//!   calibrate   a fixed workload that calls nothing of lite-front, the regression test's yardstick
//! The timed region of a call: the door, and the drop of its answer (Java's collector frees inside its passes too).
//! The text is UTF-16 before the clock starts, as Java's String is. Every call runs on a thread of
//! `doors::PARSE_STACK` (512 MiB), as the hand-off's worker does; Java's side runs on a thread of the same size.

use lite_front::doors::{self, Dialect};
use lite_front::lexer;
use std::hint::black_box;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::time::{Duration, Instant};

/// The counting allocator's two thread-local counters, when this is `parser_bench_alloc`: (bytes, allocations).
pub type Counters = fn() -> (u64, u64);

struct Item {
    door: String,
    dialect: Dialect,
    text: Vec<u16>,
    bytes: usize,
}

fn read(path: &str) -> Vec<Item> {
    let data = std::fs::read(path).unwrap_or_else(|e| panic!("{path}: {e}"));
    let mut items = Vec::new();
    let mut at = 0;
    while at < data.len() {
        let end = at + data[at..].iter().position(|b| *b == b'\n').expect("a header line");
        let head: Vec<&str> = std::str::from_utf8(&data[at..end]).unwrap().split('\t').collect();
        let bytes: usize = head[3].parse().unwrap();
        let text = std::str::from_utf8(&data[end + 1..end + 1 + bytes]).expect("UTF-8");
        items.push(Item {
            door: head[0].to_owned(),
            dialect: Dialect::from_java(head[1]).expect("a dialect"),
            text: text.encode_utf16().collect(),
            bytes,
        });
        at = end + 1 + bytes + 1;
    }
    items
}

/// One call of a door; whether it answered (a refusal is `false`). The answer is dropped here, inside the caller's clock.
fn call(door: &str, item: &Item) -> bool {
    match door {
        // the lexer refuses nothing here (a text may hold no token at all: every section raw)
        "lex" => {
            black_box(black_box(lexer::tokenize(black_box(&item.text))).count());
            true
        }
        "spec" => black_box(doors::spec(black_box(&item.text), item.dialect)).is_ok(),
        "lambda" => black_box(doors::lambda_at(black_box(&item.text), item.dialect)).is_ok(),
        "block" => black_box(doors::block(black_box(&item.text), item.dialect)).is_ok(),
        "pmcd" => black_box(doors::pmcd(black_box(&item.text), item.dialect, &[]))
            .parsed
            .is_ok(),
        other => panic!("no door {other}"),
    }
}

/// The file's items by door, in the fixed order lex, spec, lambda, block, pmcd; `lex` is each distinct text once.
fn groups(items: &[Item]) -> Vec<(&'static str, Vec<&Item>)> {
    let mut out = Vec::new();
    let mut seen = std::collections::BTreeSet::new();
    let lex: Vec<&Item> = items.iter().filter(|i| seen.insert(&i.text)).collect();
    out.push(("lex", lex));
    for door in ["spec", "lambda", "block", "pmcd"] {
        let of: Vec<&Item> = items.iter().filter(|i| i.door == door).collect();
        if !of.is_empty() {
            out.push((door, of));
        }
    }
    out
}

fn pass(door: &str, items: &[&Item]) -> usize {
    items.iter().filter(|i| call(door, i)).count()
}

struct Out {
    class: String,
}

impl Out {
    fn line(&self, door: &str, metric: &str, value: impl std::fmt::Display) {
        println!("rust\t{}\t{door}\t{metric}\t{value}", self.class);
    }
}

fn option(args: &[String], key: &str, default: f64) -> f64 {
    args.iter()
        .find_map(|a| a.strip_prefix(key).and_then(|r| r.strip_prefix('=')))
        .map_or(default, |v| v.parse().expect("a number"))
}

/// The `only=door` option: the one door a narrow run measures (a tuning aid; a record names none).
fn only(args: &[String]) -> Option<&str> {
    args.iter().find_map(|a| a.strip_prefix("only="))
}

/// Nearest rank: the smallest value with at least `p` of the samples at or below it.
fn percentile(sorted: &[u64], p: f64) -> u64 {
    let rank = ((p * sorted.len() as f64).ceil() as usize).clamp(1, sorted.len());
    sorted[rank - 1]
}

/// The warm-up: batches of whole passes (each at least `batch_ms` long) until three in a row differ by at most 2% (and
/// at least five ran), or `cap` seconds. Answers (batches, seconds, stable, passes a batch, the last batch's ns a pass).
fn warm_up(door: &str, items: &[&Item], batch_ms: f64, cap: f64, refusals: bool) -> (usize, f64, bool, usize, f64) {
    let t0 = Instant::now();
    let answered = pass(door, items);
    assert!(
        refusals || answered == items.len(),
        "{door}: {} of {} answered",
        answered,
        items.len()
    );
    let first = t0.elapsed().as_secs_f64();
    let per_batch = ((batch_ms / 1000.0 / first.max(1e-9)).ceil() as usize).max(1);
    let mut times: Vec<f64> = Vec::new();
    loop {
        let b0 = Instant::now();
        for _ in 0..per_batch {
            black_box(pass(door, items));
        }
        times.push(b0.elapsed().as_secs_f64());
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
            return (n, spent, stable, per_batch, times[n - 1] / per_batch as f64 * 1e9);
        }
    }
}

fn warm(out: &Out, items: &[Item], args: &[String], refusals: bool) {
    let (batch_ms, cap) = (option(args, "batch_ms", 250.0), option(args, "warm_cap_s", 60.0));
    let (measure_s, min_passes) = (option(args, "measure_s", 5.0), option(args, "min_passes", 5.0) as usize);
    let min_samples = option(args, "min_samples", 20000.0) as usize;
    for (door, of) in groups(items) {
        if only(args).is_some_and(|d| d != door) {
            continue;
        }
        let (batches, spent, stable, per_batch, pass_ns) = warm_up(door, &of, batch_ms, cap, refusals);
        out.line(door, "items", of.len());
        out.line(door, "bytes", of.iter().map(|i| i.bytes).sum::<usize>());
        out.line(door, "warmup_batches", batches);
        out.line(door, "warmup_passes", batches * per_batch + 1);
        out.line(door, "warmup_s", format!("{spent:.3}"));
        out.line(door, "warmup_stable", u8::from(stable));
        // enough passes for `measure_s` and at least `min_passes`; more, toward `min_samples` calls, while that keeps
        // the measurement within three times `measure_s` (the large set's passes are seconds long)
        let within = (3.0 * measure_s * 1e9 / pass_ns).floor() as usize;
        let passes = ((measure_s * 1e9 / pass_ns).ceil() as usize)
            .max(min_passes)
            .max(min_samples.div_ceil(of.len()).min(within))
            .min((5_000_000 / of.len()).max(min_passes));
        let mut samples: Vec<u64> = Vec::with_capacity(passes * of.len());
        let mut pass_times: Vec<u64> = Vec::with_capacity(passes);
        let mut answered = 0usize;
        let t0 = Instant::now();
        for _ in 0..passes {
            let p0 = Instant::now();
            for item in &of {
                let c0 = Instant::now();
                answered += usize::from(call(door, item));
                samples.push(c0.elapsed().as_nanos() as u64);
            }
            pass_times.push(p0.elapsed().as_nanos() as u64);
        }
        let total = t0.elapsed().as_secs_f64();
        samples.sort_unstable();
        pass_times.sort_unstable();
        let calls = samples.len();
        out.line(door, "calls", calls);
        out.line(door, "refused", calls - answered);
        out.line(door, "p50_ns", percentile(&samples, 0.50));
        out.line(door, "p95_ns", percentile(&samples, 0.95));
        out.line(door, "p99_ns", percentile(&samples, 0.99));
        out.line(door, "min_ns", samples[0]);
        out.line(door, "max_ns", samples[calls - 1]);
        out.line(
            door,
            "mean_ns",
            format!("{:.1}", samples.iter().sum::<u64>() as f64 / calls as f64),
        );
        out.line(door, "pass_ns", percentile(&pass_times, 0.50));
        out.line(door, "pass_min_ns", pass_times[0]);
        out.line(door, "timed_calls_per_s", format!("{:.1}", calls as f64 / total));
    }
}

/// A tuning aid, no record's mode: each item's median time over `passes` passes, the slowest `top` printed with
/// their size and the head of their text -- whether a door's p95/p99 is a few items' own cost or the clock's noise.
fn per_item(out: &Out, items: &[Item], args: &[String]) {
    let (passes, top) = (
        option(args, "passes", 201.0) as usize,
        option(args, "top", 25.0) as usize,
    );
    for (door, of) in groups(items) {
        if only(args).is_some_and(|d| d != door) {
            continue;
        }
        warm_up(door, &of, 100.0, 5.0, true);
        let mut times: Vec<Vec<u64>> = vec![Vec::with_capacity(passes); of.len()];
        for _ in 0..passes {
            for (i, item) in of.iter().enumerate() {
                let c0 = Instant::now();
                black_box(call(door, item));
                times[i].push(c0.elapsed().as_nanos() as u64);
            }
        }
        let mut medians: Vec<(u64, usize)> = times
            .iter_mut()
            .enumerate()
            .map(|(i, t)| {
                t.sort_unstable();
                (t[t.len() / 2], i)
            })
            .collect();
        medians.sort_unstable();
        let at = |p: f64| medians[((p * medians.len() as f64).ceil() as usize).clamp(1, medians.len()) - 1].0;
        out.line(door, "item_median_p50_ns", at(0.50));
        out.line(door, "item_median_p95_ns", at(0.95));
        out.line(door, "item_median_p99_ns", at(0.99));
        for &(ns, i) in medians.iter().rev().take(top) {
            let head: String = String::from_utf16_lossy(&of[i].text).chars().take(90).collect();
            out.line(
                door,
                "slow_item",
                format!("{ns} ns, {} bytes: {}", of[i].bytes, head.replace(['\n', '\t'], " ")),
            );
        }
    }
}

fn throughput(out: &Out, items: Vec<Item>, args: &[String]) {
    let threads = option(args, "threads", 1.0) as usize;
    let (seconds, lead) = (option(args, "seconds", 5.0), option(args, "lead_s", 2.0));
    let (batch_ms, cap) = (option(args, "batch_ms", 250.0), option(args, "warm_cap_s", 60.0));
    let items = Arc::new(items);
    let doors: Vec<&'static str> = groups(&items).iter().map(|g| g.0).collect();
    for door in doors {
        if only(args).is_some_and(|d| d != door) {
            continue;
        }
        {
            let all = groups(&items);
            let of = &all.iter().find(|g| g.0 == door).unwrap().1;
            warm_up(door, of, batch_ms, cap, false);
        }
        // every thread walks the set from its own start; calls are counted between `counting` rising and falling
        let (counting, stop) = (Arc::new(AtomicBool::new(false)), Arc::new(AtomicBool::new(false)));
        let (calls, bytes) = (Arc::new(AtomicU64::new(0)), Arc::new(AtomicU64::new(0)));
        let mut handles = Vec::new();
        for t in 0..threads {
            let (items, counting, stop) = (items.clone(), counting.clone(), stop.clone());
            let (calls, bytes) = (calls.clone(), bytes.clone());
            let work = move || {
                let all = groups(&items);
                let of = &all.iter().find(|g| g.0 == door).unwrap().1;
                let mut at = t * of.len() / threads;
                let (mut mine, mut mine_bytes) = (0u64, 0u64);
                while !stop.load(Ordering::Relaxed) {
                    let item = of[at];
                    black_box(call(door, item));
                    if counting.load(Ordering::Relaxed) {
                        mine += 1;
                        mine_bytes += item.bytes as u64;
                    }
                    at = (at + 1) % of.len();
                }
                calls.fetch_add(mine, Ordering::Relaxed);
                bytes.fetch_add(mine_bytes, Ordering::Relaxed);
            };
            handles.push(
                std::thread::Builder::new()
                    .stack_size(doors::PARSE_STACK)
                    .spawn(work)
                    .expect("a thread"),
            );
        }
        std::thread::sleep(Duration::from_secs_f64(lead));
        let t0 = Instant::now();
        counting.store(true, Ordering::Relaxed);
        std::thread::sleep(Duration::from_secs_f64(seconds));
        counting.store(false, Ordering::Relaxed);
        let elapsed = t0.elapsed().as_secs_f64();
        stop.store(true, Ordering::Relaxed);
        for h in handles {
            h.join().expect("a worker");
        }
        let (calls, bytes) = (calls.load(Ordering::Relaxed), bytes.load(Ordering::Relaxed));
        out.line(
            door,
            &format!("calls_per_s_{threads}t"),
            format!("{:.1}", calls as f64 / elapsed),
        );
        out.line(
            door,
            &format!("mb_per_s_{threads}t"),
            format!("{:.3}", bytes as f64 / 1e6 / elapsed),
        );
        out.line(door, &format!("counted_calls_{threads}t"), calls);
    }
}

fn cold(out: &Out, items: &[Item]) {
    let item = &items[0];
    let t0 = Instant::now();
    let answered = call(&item.door, item);
    let ns = t0.elapsed().as_nanos();
    out.line(&item.door, "first_call_ns", ns);
    out.line(&item.door, "first_call_answered", u8::from(answered));
}

fn mem(out: &Out, items: &[Item], counters: Option<Counters>, refusals: bool) {
    let counters = counters.expect("mem is parser_bench_alloc's mode: this binary counts nothing");
    for (door, of) in groups(items) {
        for _ in 0..2 {
            let answered = pass(door, &of);
            assert!(refusals || answered == of.len());
        }
        let (b0, n0) = counters();
        black_box(pass(door, &of));
        let (b1, n1) = counters();
        out.line(
            door,
            "alloc_bytes_per_call",
            format!("{:.1}", (b1 - b0) as f64 / of.len() as f64),
        );
        out.line(
            door,
            "allocs_per_call",
            format!("{:.2}", (n1 - n0) as f64 / of.len() as f64),
        );
        out.line(
            door,
            "alloc_bytes_per_input_byte",
            format!(
                "{:.3}",
                (b1 - b0) as f64 / of.iter().map(|i| i.bytes).sum::<usize>() as f64
            ),
        );
    }
}

fn rss(out: &Out, items: &[Item], args: &[String]) {
    let passes = option(args, "passes", 1.0) as usize;
    for (door, of) in groups(items) {
        for _ in 0..passes {
            black_box(pass(door, &of));
        }
        out.line(door, "rss_passes", passes);
    }
}

/// The yardstick: a scan of UTF-16 units with a branch a unit, small allocations kept and freed, and an ordered map --
/// the kinds of work a parser does, none of it lite-front's, all of it within the processor's caches (a yardstick that
/// leans on memory bandwidth moves with the machine's other work as a small parse does not). Twenty-one runs of about
/// 15 ms; the regression test holds the parser's fastest pass to the fastest run.
fn calibrate(out: &Out) {
    let mut times = Vec::new();
    let mut check = 0u64;
    for _ in 0..21 {
        let t0 = Instant::now();
        let mut x = 0x9E37_79B9_7F4A_7C15u64;
        let mut next = || {
            x ^= x << 13;
            x ^= x >> 7;
            x ^= x << 17;
            x
        };
        let units: Vec<u16> = (0..32_768).map(|_| (next() % 128) as u16).collect();
        let (mut words, mut in_word) = (0u64, false);
        for _ in 0..60 {
            for u in black_box(&units) {
                let letter = (*u >= 65 && *u <= 90) || (*u >= 97 && *u <= 122) || *u == 95;
                if letter && !in_word {
                    words += 1;
                }
                in_word = letter;
            }
        }
        let mut kept: Vec<Vec<u16>> = Vec::new();
        for i in 0..100_000usize {
            let n = 4 + (next() % 60) as usize;
            let at = i % 32_000;
            kept.push(units[at..at + n].to_vec());
            if kept.len() > 256 {
                let gone = (next() % 256) as usize;
                kept.swap_remove(gone);
            }
        }
        let mut map = std::collections::BTreeMap::new();
        for _ in 0..100_000 {
            let k = next() % 4_096;
            *map.entry(k).or_insert(0u64) += 1;
        }
        check = black_box(words + kept.len() as u64 + map.len() as u64);
        times.push(t0.elapsed().as_nanos() as u64);
    }
    times.sort_unstable();
    out.line("-", "calibration_ns", times[10]);
    out.line("-", "calibration_min_ns", times[0]);
    out.line("-", "calibration_check", check);
}

/// `allocator`: the global allocator the binary set (`system`, `counting`, `mimalloc`, `own`), printed as a
/// `# allocator` line so the driver holds each binary to the allocator it is timed as.
pub fn run(allocator: &str, counters: Option<Counters>) {
    let args: Vec<String> = std::env::args().skip(1).collect();
    // with no mode (or cargo's own `--bench`): nothing to measure, so `cargo test --all-targets` passes over it
    let Some(mode) = args.first().filter(|m| !m.starts_with("--")).cloned() else {
        eprintln!("parser_bench MODE FILE [key=value...] (rust/tools/parser-bench/run.sh)");
        return;
    };
    println!("# allocator {allocator}");
    let work = move || {
        if mode == "calibrate" {
            calibrate(&Out { class: "-".to_owned() });
            return;
        }
        let path = &args[1];
        let name = std::path::Path::new(path).file_name().unwrap().to_str().unwrap();
        let out = Out {
            class: name.split('.').next().unwrap().to_owned(),
        };
        let refusals = out.class == "refusal";
        let items = read(path);
        match mode.as_str() {
            "warm" => warm(&out, &items, &args, refusals),
            "items" => per_item(&out, &items, &args),
            "throughput" => throughput(&out, items, &args),
            "cold" => cold(&out, &items),
            "mem" => mem(&out, &items, counters, refusals),
            "rss" => rss(&out, &items, &args),
            other => panic!("no mode {other}"),
        }
    };
    std::thread::Builder::new()
        .name("parser-bench".to_owned())
        .stack_size(doors::PARSE_STACK)
        .spawn(work)
        .expect("the parse thread")
        .join()
        .expect("the benchmark");
}

#[allow(dead_code)]
fn main() {
    run("system", None);
}
