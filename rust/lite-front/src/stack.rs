// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The parse stack's floor (stage G, G5 item 4; docs/rust-port/PARSER_FUZZ.md): a text nested deeper than the stack
//! holds is REFUSED, where it used to overflow the stack and abort the process -- the host JVM's, through `lite-ffi`.
//! Java's parser raises `StackOverflowError` there, at whatever depth its thread's stack gives (measured on main's
//! jars: a default thread refuses `(`*3,000, a 512 MB one answers `(`*1,000,000), so the depth was never a function of
//! the text alone, and is not here: the refusal comes when the stack is spent, not at a counted depth. No text that
//! parsed before is refused now: a door's budget is the whole stack it had ([`BUDGET`]), and the threads grew by a
//! reserve ([`RESERVE`]) the refusal unwinds in.
//!
//! How: the first door a thread enters sets the thread's floor, an address [`BUDGET`] below where it stands (a thread
//! made by [`on_stack`] sets it from its own size); the heads of the recursive readers and writers call [`check`],
//! which, below the floor, unwinds (`resume_unwind`: no panic hook, no message printed) to the door, whose
//! [`guarded`] answers the refusal. The floor stays for the thread's life: it is the stack's, not the call's, so a
//! writer called after the door (`codec::write`, by `lite-ffi`) is held to it too -- there the unwind is caught by the
//! export, an `INTERNAL` refusal in [`SPENT`]'s words.
//!
//! The stack's position is read as the address of a local: a place on the stack, never an identity, never hashed or
//! ordered against another object's (`lite-guards`' address rule is about those).

use crate::doors::JavaError;
use crate::jtypes::JStr;
use std::cell::Cell;
use std::panic::{AssertUnwindSafe, catch_unwind, resume_unwind};

/// The stack a door's parse may use before it is refused: what [`crate::doors::PARSE_STACK`] was, whole, until the
/// floor (512 MB), so no text that parsed is refused.
pub const BUDGET: usize = 512 << 20;

/// The stack kept below the floor: what runs between two [`check`]s, the unwind, and the drops it runs.
pub const RESERVE: usize = 64 << 20;

/// The refusal's words, and the unwind's payload.
pub const SPENT: &str = "the text nests deeper than the parser's stack holds";

thread_local! {
    /// The thread's floor: the lowest address a recursive head may stand at; 0 until a door or [`on_stack`] sets it.
    static FLOOR: Cell<usize> = const { Cell::new(0) };
    /// Whether a [`guarded`] call is open on this thread: the outermost one answers the refusal.
    static GUARDED: Cell<bool> = const { Cell::new(false) };
}

/// Where the stack stands: the address of a local of the caller's frame.
#[inline(always)]
pub(crate) fn here() -> usize {
    let mark = 0u8;
    std::ptr::from_ref(std::hint::black_box(&mark)) as usize
}

/// The thread's floor, for a writer that keeps it beside its buffer (one thread-local read per answer).
#[inline]
pub fn floor() -> usize {
    FLOOR.with(Cell::get)
}

/// Unwinds to the door when the stack stands below `floor`.
#[inline(always)]
pub fn check_against(floor: usize) {
    if here() < floor {
        spent()
    }
}

/// Unwinds to the door when the stack stands below the thread's floor: called at the head of each recursive reader
/// and writer.
#[inline]
pub fn check() {
    check_against(floor());
}

/// What a walk that can go on on another stack ([`on_stack`]) keeps above the floor: more than the frames between
/// two of its heads, so that no [`check`] between them finds the stack spent.
pub const NEAR: usize = 1 << 20;

/// Whether the stack stands within [`NEAR`] of `floor` (never, when the thread has no floor).
#[inline(always)]
pub fn near(floor: usize) -> bool {
    floor != 0 && here() < floor + NEAR
}

#[cold]
#[inline(never)]
fn spent() -> ! {
    resume_unwind(Box::new(SPENT))
}

/// Whether a caught unwind is the floor's.
pub fn is_spent(payload: &(dyn std::any::Any + Send)) -> bool {
    payload.downcast_ref::<&'static str>().is_some_and(|m| *m == SPENT)
}

/// The refusal a door answers: a `ParseException` with no place (the place the stack ran out at is the build's, not
/// the text's).
pub fn refusal() -> JavaError {
    JavaError::parse_unplaced(JStr::from(SPENT))
}

/// Sets this thread's floor for a stack of `budget` bytes below where the caller stands, if none is set.
pub fn set_floor(budget: usize) {
    FLOOR.with(|f| {
        if f.get() == 0 {
            f.set(here().saturating_sub(budget).max(1));
        }
    });
}

/// A door's work, the floor's unwind answered as `refused(the refusal)`: the outermost door on the thread catches it,
/// so a door that calls another is refused whole.
pub fn guarded<T>(work: impl FnOnce() -> T, refused: impl FnOnce(JavaError) -> T) -> T {
    if GUARDED.with(|g| g.replace(true)) {
        return work();
    }
    set_floor(BUDGET);
    let answer = catch_unwind(AssertUnwindSafe(work));
    GUARDED.with(|g| g.set(false));
    match answer {
        Ok(v) => v,
        Err(payload) if is_spent(payload.as_ref()) => refused(refusal()),
        Err(payload) => resume_unwind(payload),
    }
}

/// `work` on a thread of its own with `budget + reserve` bytes of stack, its floor `budget` below its start, joined
/// before this returns; a panic re-raised here. The doors' own threads are `on_stack(BUDGET, RESERVE, ..)`
/// (`doors::on_parse_stack`); a test asks a small stack, where an unguarded recursion overflows at a small depth.
pub fn on_stack<T: Send>(budget: usize, reserve: usize, work: impl FnOnce() -> T + Send) -> T {
    std::thread::scope(|scope| {
        let handle = std::thread::Builder::new()
            .name("lite-front-parse".to_owned())
            .stack_size(budget + reserve)
            .spawn_scoped(scope, move || {
                set_floor(budget);
                work()
            })
            .expect("the parse thread starts");
        match handle.join() {
            Ok(v) => v,
            Err(panic) => resume_unwind(panic),
        }
    })
}
