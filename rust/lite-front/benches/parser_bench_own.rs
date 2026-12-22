// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The parser benchmark under the hand-written allocator (docs/rust-port/PARSER_BENCH.md, "The allocator"): the
//! harness (`parser_bench.rs`) with lite-ffi's `src/alloc.rs`, the very file, as the global allocator -- what the
//! library sets under its cargo feature `own-alloc`. Timed beside `parser_bench_native` (mimalloc) by
//! `bench.py compare`, and as the gate's side when `BENCH_ALLOCATOR=own`.

#[path = "parser_bench.rs"]
mod bench;

#[path = "../../lite-ffi/src/alloc.rs"]
#[allow(dead_code)]
mod alloc;

#[global_allocator]
static ALLOCATOR: alloc::LiteAlloc = alloc::LiteAlloc;

fn main() {
    bench::run("own", None);
}
