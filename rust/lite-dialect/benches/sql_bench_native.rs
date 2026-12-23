// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The SQL generation benchmark's timed binary (docs/rust-port/SQL_BENCH.md, "The allocator"): the harness
//! (`sql_bench.rs`) under the allocator the library ships with -- mimalloc, the workspace's pinned crate with the
//! same features, set as lite-ffi sets it -- so a native call here allocates as a call through the hand-off does.
//! `sql_bench` itself stays on the system allocator (a comparison's side, never the gate's); the regression test's
//! yardstick is the parser benchmark's (`parser_bench calibrate`, under the system allocator too).

#[path = "sql_bench.rs"]
mod bench;

#[global_allocator]
static ALLOCATOR: mimalloc::MiMalloc = mimalloc::MiMalloc;

fn main() {
    bench::run("mimalloc", None);
}
