// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The parser benchmark's timed binary (docs/rust-port/PARSER_BENCH.md, "The allocator"): the harness
//! (`parser_bench.rs`) under the allocator the library ships with -- mimalloc, the workspace's pinned crate with the
//! same features, set as lite-ffi sets it -- so a native call here allocates as a call through the hand-off does.
//! `parser_bench` itself stays on the system allocator: it runs the regression test's yardstick (`calibrate`), which
//! must not move when the library's allocator does. `parser_bench_own` is the harness under the hand-written
//! allocator (lite-ffi's cargo feature `own-alloc`).

#[path = "parser_bench.rs"]
mod bench;

#[global_allocator]
static ALLOCATOR: mimalloc::MiMalloc = mimalloc::MiMalloc;

fn main() {
    bench::run("mimalloc", None);
}
