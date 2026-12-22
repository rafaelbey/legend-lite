// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! `parser_bench` under a counting allocator (docs/rust-port/PARSER_BENCH.md): the system allocator, with every
//! allocation's bytes and count added to two counters of the allocating thread. For the `mem` mode -- bytes allocated a
//! call, what `com.sun.management.ThreadMXBean.getThreadAllocatedBytes` gives of Java -- and never for a timing.

use std::alloc::{GlobalAlloc, Layout, System};
use std::cell::Cell;

#[path = "parser_bench.rs"]
mod bench;

thread_local! {
    static BYTES: Cell<u64> = const { Cell::new(0) };
    static COUNT: Cell<u64> = const { Cell::new(0) };
}

struct Counting;

fn count(bytes: usize) {
    let _ = BYTES.try_with(|b| b.set(b.get() + bytes as u64));
    let _ = COUNT.try_with(|c| c.set(c.get() + 1));
}

// A reallocation counts its whole new size, as a JVM counts a grown array's copy.
unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        count(layout.size());
        unsafe { System.alloc(layout) }
    }

    unsafe fn alloc_zeroed(&self, layout: Layout) -> *mut u8 {
        count(layout.size());
        unsafe { System.alloc_zeroed(layout) }
    }

    unsafe fn realloc(&self, ptr: *mut u8, layout: Layout, new_size: usize) -> *mut u8 {
        count(new_size);
        unsafe { System.realloc(ptr, layout, new_size) }
    }

    unsafe fn dealloc(&self, ptr: *mut u8, layout: Layout) {
        unsafe { System.dealloc(ptr, layout) }
    }
}

#[global_allocator]
static ALLOCATOR: Counting = Counting;

fn counters() -> (u64, u64) {
    (BYTES.with(Cell::get), COUNT.with(Cell::get))
}

fn main() {
    bench::run("counting", Some(counters));
}
