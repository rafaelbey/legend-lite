// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The parser benchmark's timed binary (docs/rust-port/PARSER_BENCH.md, "The allocator"): the harness
//! (`parser_bench.rs`) under the allocator the library ships with -- lite-ffi's `src/alloc.rs`, the very file, set as
//! lite-ffi sets it -- so a native call here allocates as a call through the hand-off does. `parser_bench` itself
//! stays on the system allocator: it runs the regression test's yardstick (`calibrate`), which must not move when
//! the library's allocator does.

#[path = "parser_bench.rs"]
mod bench;

#[path = "../../lite-ffi/src/alloc.rs"]
#[allow(dead_code)]
mod alloc;

#[global_allocator]
static ALLOCATOR: alloc::LiteAlloc = alloc::LiteAlloc;

fn main() {
    bench::run(None);
}
