// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The drop of a deep tree, without recursion (stage G, G5 item 4; docs/rust-port/PARSER_FUZZ.md). The parser reads a
//! chain of operators in a loop (`1<1<1...`, `$x.b.b.b...`) and builds a tree as deep as the chain is long; the drop
//! glue the compiler derives recurses once per level, and a chain of some millions overflowed the stack: an abort,
//! where main's Java answers. So each record on a cycle of the records' types has a generated `Drop`
//! (`records.rs`, FrontCodegen.deepDrop) that hands what it holds along the cycle to this thread's list
//! ([`hand_over`]); the outermost drop on the thread drains the list in a loop, each record dropped there handing
//! over its own. The stack a drop uses is then bounded by the records' types, whatever the tree's depth.
//!
//! A drop while the thread is ending, when the list is gone, recurses as the glue always did.
//!
//! A record hands over only when the drops above it have used [`ROOM`] of stack ([`roomy`]): a tree of ordinary
//! depth is dropped by the derived glue, as it was. Handing over takes each list out of its record and leaves an
//! empty one in its place, which is std's process-wide empty list -- two writes to one shared count per record
//! dropped, and with twelve threads parsing small expressions that count's cache line was what they waited for
//! (measured, stage G5: small lambda 4.6M calls a second on 12 threads against 2.1M on one).

use crate::records::Deferred;
use std::cell::{Cell, RefCell};

struct Pending {
    /// Whether a drop on this thread is draining the list: an inner drop only adds to it.
    draining: bool,
    later: Vec<Deferred>,
}

thread_local! {
    static PENDING: RefCell<Pending> = const { RefCell::new(Pending { draining: false, later: Vec::new() }) };
}

/// The stack the derived glue may use below the highest drop this thread has seen, before records hand over.
const ROOM: usize = 64 << 10;

thread_local! {
    /// Where the stack stood at the highest drop of a record this thread has seen (the stack grows downward).
    static TOP: Cell<usize> = const { Cell::new(0) };
}

/// Whether this drop stands within [`ROOM`] of the highest drop the thread has seen: the glue may recurse. A drop
/// higher than any before is the new mark. A mark left by an earlier, higher drop only makes a later one hand over
/// sooner; while the thread is ending there is no mark and the glue recurses.
#[inline]
pub(crate) fn roomy() -> bool {
    let here = crate::stack::here();
    TOP.try_with(|top| {
        if here > top.get() {
            top.set(here);
            true
        } else {
            top.get() - here < ROOM
        }
    })
    .unwrap_or(true)
}

/// `hand` puts what a record holds on the thread's list; the outermost call then drops the list's items one by one
/// until it is empty (an item's own drop hands over what it holds, and returns).
pub(crate) fn hand_over(hand: impl FnOnce(&mut Vec<Deferred>)) {
    let Ok(draining) = PENDING.try_with(|p| {
        let mut p = p.borrow_mut();
        hand(&mut p.later);
        std::mem::replace(&mut p.draining, true)
    }) else {
        return;
    };
    if draining {
        return;
    }
    // the borrow ends before an item is dropped: its drop borrows the list again
    while let Some(item) = PENDING.with(|p| p.borrow_mut().later.pop()) {
        drop(item);
    }
    PENDING.with(|p| p.borrow_mut().draining = false);
}

#[cfg(test)]
mod tests {
    use crate::doors::{self, Dialect};

    /// A chain the parser reads in a loop is a tree as deep as it is long; its drop on a small stack must not
    /// recurse per level (it aborted the process), and a tree of ordinary depth must not hand over at all.
    #[test]
    fn a_chain_of_a_million_is_dropped_on_a_small_stack() {
        for (unit, count) in [("1<", 1_000_000), ("$x.b", 1), ("1+", 1_000_000)] {
            let text: Vec<u16> = if unit == "$x.b" {
                format!("$x{}", ".b".repeat(1_000_000)).encode_utf16().collect()
            } else {
                format!("{}1", unit.repeat(count)).encode_utf16().collect()
            };
            let parsed = doors::spec(&text, Dialect::LegendLite);
            assert!(parsed.is_ok(), "{unit}: the chain is not answered");
            std::thread::Builder::new()
                .stack_size(256 << 10)
                .spawn(move || drop(parsed))
                .expect("a thread")
                .join()
                .expect("the drop");
        }
    }

    #[test]
    fn an_ordinary_tree_is_dropped_by_the_glue() {
        let text: Vec<u16> = "{x|$x.a->filter(y|$y.b == 1)->map(z|$z.c + 2)}"
            .encode_utf16()
            .collect();
        let parsed = doors::spec(&text, Dialect::LegendLite);
        assert!(parsed.is_ok());
        assert!(super::roomy());
        drop(parsed);
        let handed = super::PENDING.with(|p| p.borrow().later.capacity());
        assert_eq!(handed, 0, "an ordinary tree handed its parts over");
    }
}
