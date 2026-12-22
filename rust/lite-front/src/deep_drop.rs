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

use crate::records::Deferred;
use std::cell::RefCell;

struct Pending {
    /// Whether a drop on this thread is draining the list: an inner drop only adds to it.
    draining: bool,
    later: Vec<Deferred>,
}

thread_local! {
    static PENDING: RefCell<Pending> = const { RefCell::new(Pending { draining: false, later: Vec::new() }) };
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
