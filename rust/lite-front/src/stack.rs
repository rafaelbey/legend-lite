// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The parse's two bounds (stage G, G5 item 4; docs/rust-port/PARSER_FUZZ.md): a counted LIMIT on nesting, and
//! under it the stack's FLOOR. A text nested too deep is REFUSED; it never overflows the stack, which would abort the
//! process -- the host JVM's, through `lite-ffi`.
//!
//! Java's parser has neither bound: a nesting recurses until its thread's stack is spent and raises
//! `StackOverflowError`. Main sets no stack size anywhere, so on its own settings (a default thread, the main thread,
//! a virtual thread; `-Xss1m` asked beside them) its deepest answer is 718 to 81,250 levels by the shape, the door and
//! the thread (measured on main's jars, 91 shapes at 7 or 3 doors: docs/rust-port/parser-fuzz/capacity.tsv), never a
//! function of the text alone. Here it is one.
//!
//! THE LIMIT. The readers that every recursion of a grammar passes through -- an expression, a type, a relational
//! operand, a graph fetch tree, an embedded value, a JSON value, a GraphQL selection and value, and the few other
//! readers that call themselves -- open a [`Level`] ([`descend`]; a cursor's `descend()`), closed when the
//! reader returns. [`LIMIT`] levels may be open; the reader that would open one more unwinds to the door, which
//! answers a `com.legend.parser.ParseException` in [`TOO_DEEP`]'s words PLACED at the token that reader stood on.
//! Every shape main nests is answered at more than twice main's deepest answer on any of its own settings (the least
//! margin: `!` 30,728 levels in Java, 65,535 here; a level of `if(.., |.., |..)` or `(x|..)` opens two). A chain the
//! parser reads in a loop (`1<1<1...`, `$x.b.b...`) opens no level and has no limit: main answers it at any length.
//! Which readers count was measured, not guessed: every recursion the three differentials' questions and the
//! mutation test's lane size enter (1,272 distinct sets of heads) passes through one of them, but for two that are
//! left to the floor alone because main's Java runs them in 32-byte frames, too near the limit for it to stand
//! between: GraphQL's list type (`[[[T]]]`: 49,171 levels on a virtual thread) and the declaration heads' walk over
//! documentation literals in a row (81,250 on the main thread, each refused from the second).
//!
//! THE FLOOR, the backstop. The first door a thread enters sets the thread's floor, an address [`BUDGET`] below
//! where it stands (a thread made by [`on_stack`] sets it from its own size); the heads of the recursive readers and
//! writers call [`check`], which, below the floor, unwinds (`resume_unwind`: no panic hook, no message printed) to the
//! door, whose [`guarded`] answers the refusal: a `ParseException` in [`SPENT`]'s words PLACED AT THE TEXT'S START,
//! line 1, column 1 ([`WHOLE_TEXT`]): where the stack ran out is the build's, not the text's, so no token of the text
//! is the one at fault, and the refusal is of the text as a whole -- the place `JavaError::placed` gives a refusal
//! that no token holds. (Until stage G round 4 it had no place: the owner's ruling of 2026-12-22, no unplaced refusal
//! of the port's own may remain.) On the doors' own stack the limit comes first on every shape measured
//! (the hungriest, `if`, has used 0.34 of the stack at the limit); the floor is what a small stack meets, and a walk
//! over a tree after the parse that no level counts (the JSON doors' emitters over a chain of 1,000,000 links, where
//! Java overflows from 12,500 on a default thread). The floor stays for the thread's life: it is the stack's, not the
//! call's, so a writer called after the door (`codec::write`, by `lite-ffi`) is held to it too -- `lite-ffi` runs the
//! door and the writing inside one [`guarded`], so the refusal is the door's `E` answer there as well.
//!
//! No text that parsed before the floor is refused by it: a door's budget is the whole stack it had ([`BUDGET`]), and
//! the threads grew by a reserve ([`RESERVE`]) the refusal unwinds in.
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

/// The levels of nesting ([`Level`]) a text may open; one more is refused. See the module's head for where it stands
/// against main's Java and against the stack.
pub const LIMIT: u32 = 65_536;

/// The counted refusal's words ([`LIMIT`] in them: `stack::tests` holds the two together).
pub const TOO_DEEP: &str = "the text nests deeper than the parser's limit of 65536 levels";

/// The stack's refusal's words, and its unwind's payload.
pub const SPENT: &str = "the text nests deeper than the parser's stack holds";

/// The place of a refusal of the text as a whole, which no token of it is at fault for ([`SPENT`], and an answer
/// larger than the caller takes, `codec::TOO_LARGE`): the text's start, line 1, column 1 -- the start of the whole
/// text's extent, the one place a `ParseException` (a line and a column, no extent) can state it by, and what
/// `JavaError::placed` gives a refusal no token holds.
pub const WHOLE_TEXT: (i32, i32) = (1, 1);

/// What a thread's parse stands on: one thread-local, so that a counted head pays one access for both.
struct Stand {
    /// The thread's floor: the lowest address a recursive head may stand at; 0 until a door or [`on_stack`] sets it.
    floor: Cell<usize>,
    /// The [`Level`]s open on the thread.
    depth: Cell<u32>,
}

thread_local! {
    static STAND: Stand = const { Stand { floor: Cell::new(0), depth: Cell::new(0) } };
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
    STAND.with(|s| s.floor.get())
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

/// One level of nesting, open from [`descend`] until it is dropped (the reader's return, an error's `?`, an unwind).
#[must_use = "the level closes when this is dropped: bind it for the reader's whole body"]
pub struct Level(std::marker::PhantomData<*const ()>);

impl Drop for Level {
    #[inline]
    fn drop(&mut self) {
        STAND.with(|s| s.depth.set(s.depth.get() - 1));
    }
}

/// Opens a level of nesting at the head of a reader that every recursion of its grammar passes through, and checks
/// the stack as [`check`] does. Past [`LIMIT`] open levels it unwinds to the door, which answers `place()`: the
/// refusal [`too_deep`] words, at the token the reader stands on.
#[inline]
pub fn descend(place: impl FnOnce() -> JavaError) -> Level {
    STAND.with(|s| {
        check_against(s.floor.get());
        let depth = s.depth.get() + 1;
        if depth > LIMIT {
            past_limit(place())
        }
        s.depth.set(depth);
    });
    Level(std::marker::PhantomData)
}

#[cold]
#[inline(never)]
fn past_limit(place: JavaError) -> ! {
    resume_unwind(Box::new(PastLimit(place)))
}

/// The unwind's payload past [`LIMIT`]: the refusal, already placed.
struct PastLimit(JavaError);

/// The counted refusal's words.
pub fn too_deep() -> JStr {
    JStr::from(TOO_DEEP)
}

/// Whether a caught unwind is the floor's.
pub fn is_spent(payload: &(dyn std::any::Any + Send)) -> bool {
    payload.downcast_ref::<&'static str>().is_some_and(|m| *m == SPENT)
}

/// The refusal a door answers: a `ParseException` at the text's start ([`WHOLE_TEXT`]: the place the stack ran out
/// at is the build's, not the text's).
pub fn refusal() -> JavaError {
    JavaError::parse_at(SPENT, WHOLE_TEXT.0, WHOLE_TEXT.1)
}

/// Unwinds to the door from a writer whose answer has passed `cap` bytes (`codec::Writer`, where it goes on on
/// another stack): the door's [`guarded`] answers `codec::too_large(cap)`.
#[cold]
#[inline(never)]
pub(crate) fn past_cap(cap: usize) -> ! {
    resume_unwind(Box::new(PastCap(cap)))
}

/// The unwind's payload past a writer's cap: the cap.
struct PastCap(usize);

/// Sets this thread's floor for a stack of `budget` bytes below where the caller stands, if none is set.
pub fn set_floor(budget: usize) {
    STAND.with(|s| {
        if s.floor.get() == 0 {
            s.floor.set(here().saturating_sub(budget).max(1));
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
        Err(payload) => match payload.downcast::<PastLimit>() {
            Ok(past) => refused(past.0),
            Err(payload) => match payload.downcast::<PastCap>() {
                Ok(past) => refused(crate::codec::too_large(past.0)),
                Err(payload) => resume_unwind(payload),
            },
        },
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::doors::{self, Dialect};

    /// The `spec` door on the doors' own stack, and the levels left open on that thread after it.
    fn spec(text: &str) -> (Result<(), JavaError>, u32) {
        let units: Vec<u16> = text.encode_utf16().collect();
        doors::on_parse_stack(|| {
            let answer = doors::spec(&units, Dialect::LegendLite).map(drop);
            (answer, STAND.with(|s| s.depth.get()))
        })
    }

    #[test]
    fn the_words_name_the_limit() {
        assert!(TOO_DEEP.ends_with(&format!("limit of {LIMIT} levels")));
    }

    #[test]
    fn the_stacks_refusal_is_placed_at_the_texts_start() {
        let refused = refusal();
        assert_eq!(refused.class, crate::doors::PARSE_EXCEPTION);
        assert_eq!(refused.position, Some(WHOLE_TEXT));
        assert_eq!(refused.message, Some(JStr::from(format!("[1:1] {SPENT}").as_str())));
        // and it is what a door answers when the floor's unwind reaches it
        let answered = guarded(|| -> Result<(), JavaError> { spent() }, Err);
        assert_eq!(answered, Err(refused));
    }

    #[test]
    fn a_deep_answer_past_its_callers_cap_is_cut_short_by_the_writer() {
        use crate::codec;
        let chain = |links: usize| -> Vec<u16> { format!("1{}", "<1".repeat(links)).encode_utf16().collect() };
        let (deep, shallow) = (chain(300_000), chain(5_000));
        // on a small stack (the parser reads a chain in a loop) the writer goes on on another stack after some
        // thousands of links, and looks at the cap there; on the doors' own it does so after millions
        let (cut, whole) = on_stack(6 << 20, 6 << 20, || {
            let parsed = doors::spec(&deep, Dialect::LegendLite).expect("the chain parses");
            // no caller judges a length here: the size's refusal can only be the writer's unwind, at the door
            let cut = guarded(
                || Ok(codec::capped(200_000, || codec::write(&parsed, false).len())),
                Err,
            );
            // the cap is the capped work's alone: after it the same tree is written whole
            let whole = guarded(|| Ok(codec::write(&parsed, false).len()), Err::<usize, JavaError>);
            (cut, whole)
        });
        assert_eq!(cut, Err(codec::too_large(200_000)));
        assert_eq!(codec::too_large(200_000).position, Some(WHOLE_TEXT));
        assert!(matches!(whole, Ok(bytes) if bytes > 100_000_000), "{whole:?}");
        // an answer past the cap that is not deep is written whole (its caller decides on its length)
        let not_deep = doors::on_parse_stack(|| {
            let parsed = doors::spec(&shallow, Dialect::LegendLite).expect("the chain parses");
            guarded(
                || Ok(codec::capped(200_000, || codec::write(&parsed, false).len())),
                Err::<usize, JavaError>,
            )
        });
        assert!(matches!(not_deep, Ok(bytes) if bytes > 2_000_000), "{not_deep:?}");
    }

    // Needs the optimized build for its time (the chain's parse and write take half a minute unoptimized).
    #[test]
    #[cfg_attr(debug_assertions, ignore = "an unoptimized build takes half a minute over the chain")]
    fn a_capped_writer_looks_at_its_cap_every_step_of_the_doors_own_stack() {
        use crate::codec;
        // a capped writer looks at its cap every 64 MB of stack, not every 512: the chain of 1,200,000 links, which
        // an uncapped writer writes on one stack of the doors' own, is cut
        let deep: Vec<u16> = format!("1{}", "<1".repeat(1_200_000)).encode_utf16().collect();
        let (cut, whole) = doors::on_parse_stack(|| {
            let parsed = doors::spec(&deep, Dialect::LegendLite).expect("the chain parses");
            let cut = guarded(
                || Ok(codec::capped(200_000, || codec::write(&parsed, false).len())),
                Err,
            );
            let whole = guarded(|| Ok(codec::write(&parsed, false).len()), Err::<usize, JavaError>);
            (cut, whole)
        });
        assert_eq!(cut, Err(codec::too_large(200_000)));
        assert!(matches!(whole, Ok(bytes) if bytes > 500_000_000), "{whole:?}");
    }

    #[test]
    fn the_levels_close() {
        // an error's `?` and a return close their levels: the count is back where it was after each door
        for text in ["((1))", "((1)", "[1, [2, (3]]", "1 + (2 * 3)"] {
            assert_eq!(spec(text).1, 0, "{text}");
        }
    }

    // The two tests below need the optimized frames: an unoptimized build spends the stack before 65,536 levels, and
    // answers the stack's refusal there (the backstop). Bazel's lane and `cargo test --release` run them.
    #[test]
    #[cfg_attr(
        debug_assertions,
        ignore = "an unoptimized build's frames spend the stack before the limit"
    )]
    fn a_nesting_at_the_limit_answers() {
        // the expression is level 1, each parenthesis opens one more
        let n = LIMIT as usize - 1;
        assert_eq!(spec(&format!("{}1{}", "(".repeat(n), ")".repeat(n))), (Ok(()), 0));
        assert_eq!(spec(&format!("{}true", "!".repeat(n))), (Ok(()), 0));
    }

    #[test]
    #[cfg_attr(
        debug_assertions,
        ignore = "an unoptimized build's frames spend the stack before the limit"
    )]
    fn a_nesting_past_the_limit_is_refused_at_the_token_that_passes_it() {
        let n = LIMIT as usize;
        for text in [
            format!("{}1{}", "(".repeat(n), ")".repeat(n)),
            format!("{}1{}", "(".repeat(4 * n), ")".repeat(4 * n)),
            format!("{}true", "!".repeat(n)),
        ] {
            let (answer, open) = spec(&text);
            let refused = answer.expect_err("past the limit");
            assert_eq!(refused.class, crate::doors::PARSE_EXCEPTION);
            assert_eq!(refused.position, Some((1, LIMIT as i32 + 1)));
            assert_eq!(
                refused.message,
                Some(JStr::from(format!("[1:{}] {TOO_DEEP}", LIMIT + 1).as_str()))
            );
            // the unwind closed every level it passed
            assert_eq!(open, 0);
        }
    }
}
