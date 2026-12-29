// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The stack a dialect call runs on (stage S, step S3: the depth limit at main's own depth).
//!
//! Every walk of the SQL tree recurses -- the reader, each pass, the writer, and the tree's own derived `Clone`,
//! `PartialEq`, `Hash`, `Debug` and drop -- so a call needs stack in proportion to its input's nesting: 332 to 4,930
//! bytes a level of JSON in an optimised build (measured over 29 shapes and 12 dialects,
//! `docs/rust-port/sql-fuzz/s3.rust-stack.tsv`). Main's Java answers trees tens of thousands of levels deep
//! (`lite_sql::MAX_DEPTH`), which no ordinary thread's stack holds, and a stack overflow is no error: it ends the
//! process. So the seam's door ([`crate::dispatch`]) decides by a COUNT, never by the stack's state:
//!
//! - a MIR nested at most [`levels_here`] levels is answered on the calling thread: [`FAST_LEVELS`] on a thread made
//!   for dialect calls and declared so ([`declare`]: lite-ffi's worker, 256 MB), fewer on any other thread, in
//!   proportion to the stack assumed of it ([`ASSUMED_BYTES`]);
//! - a deeper one is answered on a thread of its own, made for the call and joined ([`on_deep_stack`]), whose stack
//!   holds a MIR at both limits (`lite_sql::MAX_DEPTH` levels outside types and `lite_sql::MAX_JSON_DEPTH` in all).
//!   Its stack is reserved, and committed only as deep as the call goes: a stack that grows, given back when the call
//!   ends. A call on the calling thread is not slowed by any of this: the first parse's own depth limit is the test.
//!
//! So the same call gives the same answer on a 1 MB thread, on an 8 MB main thread and on the worker, natively and
//! through the C boundary. A caller that holds a TREE (the dialect's methods over `SqlQuery`, not the door over
//! text) built it on its own stack and renders it there: [`on_deep_stack`] is public for a caller whose trees are
//! deep.

use std::cell::Cell;

/// The levels of JSON a call on a declared thread of [`FAST_BYTES`] is answered on: the seam's limit until stage S
/// step S3, which a 256 MB stack holds in an unoptimised build too (lite-dialect's and lite-ffi's tests since phase 2).
pub const FAST_LEVELS: usize = 4_096;

/// The stack [`FAST_LEVELS`] is held on.
pub const FAST_BYTES: usize = 256 << 20;

/// The stack assumed of a thread nobody declared: 1 MB (a Rust thread's default is 2 MB, the main thread's 8 MB;
/// the caller's own frames are on it too).
pub const ASSUMED_BYTES: usize = 1 << 20;

/// The stack a level of JSON is allowed where the calling thread's stack decides ([`levels_here`]): the most
/// measured in an optimised build is 4,930 bytes; an unoptimised build's frames are several times that.
const BYTES_A_LEVEL: usize = if cfg!(debug_assertions) { FAST_BYTES / FAST_LEVELS } else { 8_192 };

/// The stack of a deep call's thread ([`on_deep_stack`]): `lite_sql::MAX_DEPTH` levels at [`DEEP_BYTES_A_LEVEL`] and
/// `lite_sql::MAX_JSON_DEPTH` levels of types at [`DEEP_BYTES_A_TYPE_LEVEL`]. Reserved address space, not memory.
pub const DEEP_STACK_BYTES: usize =
    lite_sql::MAX_DEPTH * DEEP_BYTES_A_LEVEL + lite_sql::MAX_JSON_DEPTH * DEEP_BYTES_A_TYPE_LEVEL;

/// The stack a level of JSON outside a type is allowed on the deep thread: 3.3 times the most measured in an
/// optimised build (4,930 bytes: CTEs in the body, Snowflake); in an unoptimised build, what the 256 MB worker
/// allowed a level at the old limit.
const DEEP_BYTES_A_LEVEL: usize = if cfg!(debug_assertions) { FAST_BYTES / FAST_LEVELS } else { 16_384 };

/// The stack a level of a type is allowed on the deep thread: 3 times the most measured in an optimised build (336
/// bytes: array types).
const DEEP_BYTES_A_TYPE_LEVEL: usize = if cfg!(debug_assertions) { 4_096 } else { 1_024 };

thread_local! {
    /// The stack this thread was made with for dialect calls, when it was declared ([`declare`]).
    static DECLARED: Cell<usize> = const { Cell::new(0) };
}

/// Says that the calling thread was made with `bytes` of stack for dialect calls (lite-ffi's worker says it once;
/// [`on_deep_stack`]'s thread says it of itself). A thread that never says so is taken for one of [`ASSUMED_BYTES`].
pub fn declare(bytes: usize) {
    DECLARED.with(|d| d.set(bytes));
}

/// The levels of JSON a MIR may nest to be answered on the calling thread: [`FAST_LEVELS`] at most, fewer where the
/// thread's stack (declared, or assumed) holds fewer.
pub fn levels_here() -> usize {
    let bytes = match DECLARED.with(Cell::get) {
        0 => ASSUMED_BYTES,
        declared => declared,
    };
    (bytes / BYTES_A_LEVEL).min(FAST_LEVELS)
}

/// The levels of JSON a thread nobody declared answers on itself ([`levels_here`] there): what "an ordinary thread
/// holds". Args nested past it are deep wherever they are answered -- on the deep thread, or on a declared thread
/// that holds up to [`FAST_LEVELS`] -- and the seam reads their calls' lists shared (`seam::dispatch`).
pub fn levels_undeclared() -> usize {
    (ASSUMED_BYTES / BYTES_A_LEVEL).min(FAST_LEVELS)
}

/// `body` on a thread of its own with [`DEEP_STACK_BYTES`] of stack, joined before this returns: its answer, or the
/// reason the thread did not start (the host would not reserve the stack). A panic of `body` is raised again here.
pub fn on_deep_stack<T: Send>(body: impl FnOnce() -> T + Send) -> Result<T, String> {
    std::thread::scope(|scope| {
        let thread = std::thread::Builder::new()
            .name("lite-deep".to_owned())
            .stack_size(DEEP_STACK_BYTES)
            .spawn_scoped(scope, || {
                declare(DEEP_STACK_BYTES);
                body()
            })
            .map_err(|e| format!("a thread of {DEEP_STACK_BYTES} bytes of stack did not start: {e}"))?;
        match thread.join() {
            Ok(answer) => Ok(answer),
            Err(payload) => std::panic::resume_unwind(payload),
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_calling_threads_levels_follow_its_declared_stack() {
        std::thread::spawn(|| {
            // nobody declared this thread: 1 MB assumed
            assert_eq!(levels_here(), ASSUMED_BYTES / BYTES_A_LEVEL);
            assert!(levels_here() < FAST_LEVELS);
            declare(FAST_BYTES);
            assert_eq!(levels_here(), FAST_LEVELS);
            // a larger stack is not asked for more: a deeper call has a thread of its own, given back at its end
            declare(DEEP_STACK_BYTES);
            assert_eq!(levels_here(), FAST_LEVELS);
        })
        .join()
        .unwrap();
        // a declaration is its thread's alone
        std::thread::spawn(|| assert!(levels_here() < FAST_LEVELS)).join().unwrap();
    }

    #[test]
    fn a_deep_call_runs_on_a_thread_of_its_own_and_its_panic_is_the_callers() {
        let here = std::thread::current().id();
        let (there, levels) = on_deep_stack(|| (std::thread::current().id(), levels_here())).unwrap();
        assert_ne!(here, there);
        assert_eq!(levels, FAST_LEVELS);
        // it borrows from the caller
        let text = String::from("borrowed");
        assert_eq!(on_deep_stack(|| text.len()), Ok(8));
        let caught = std::panic::catch_unwind(|| on_deep_stack(|| -> usize { panic!("on purpose") }));
        assert_eq!(caught.unwrap_err().downcast_ref::<&str>(), Some(&"on purpose"));
    }

    #[test]
    fn the_deep_stack_holds_both_limits() {
        // what the constants promise, in numbers: the limits at the measured worst a level, with the margin left
        let (worst, worst_type) = (4_930, 336);
        let needed = lite_sql::MAX_DEPTH * worst + lite_sql::MAX_JSON_DEPTH * worst_type;
        if cfg!(debug_assertions) {
            assert!(DEEP_STACK_BYTES >= 4 * needed);
        } else {
            assert!(DEEP_STACK_BYTES >= 3 * needed && DEEP_STACK_BYTES <= 4 * needed, "{DEEP_STACK_BYTES}");
        }
    }
}
