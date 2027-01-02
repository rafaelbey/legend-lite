// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! legend-lite's compiler as a C library (docs/rust-port/ROADMAP.md, "The shim"): the exports the JVM's shim
//! (`com.legend.ffi.Lite`) calls today and Python's bindings call once `libcompiler` is Rust (phase 4).
//!
//! The calling convention is today's libcompiler's, less GraalVM's isolate: every argument is a NUL-terminated UTF-8
//! C string, every answer a newly allocated one the caller frees with [`lite_free`], and [`lite_unfreed`] counts the
//! answers not yet freed, so a host can check it frees every one. An answer is folded the way `planner.Folded` folds
//! the boundary's: `OK\n<answer>`, or `ERR\n<kind>\n<phase>\n<line:col>\n<message>` -- the kind Rust's own (never a
//! Java class name), the phase and the position `-` where they do not apply, the message the rest of the text.
//!
//! No export lets a panic out: an unwind that reached the `extern "C"` boundary would abort the host process, so every
//! one is caught and answered as an `INTERNAL` refusal.
//!
//! Phase 0 exported only the contract itself -- a version, an echo, and two probes that refuse and panic on purpose --
//! so the shim and its test could hold the whole round trip before any compiler code landed. Phase 1 adds
//! [`lite_dialect`], the dialects' seam (`rust/lite-dialect/SEAM.md`): one op of a dialect, its answer JSON, its
//! refusal's kind folded from the Java class the dialect threw.

use std::any::Any;
use std::cell::RefCell;
use std::ffi::{CStr, CString, c_char};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::atomic::{AtomicI64, AtomicUsize, Ordering};
use std::sync::mpsc::{self, Sender};

/// The library's allocator: every allocation of the Rust side, on whichever thread -- the parse on a calling thread's
/// worker, [`lite_free`] on the caller's. mimalloc (the owner's ruling of 2026-12-22; the workspace's one crates.io
/// crate, pinned in rust/Cargo.toml; docs/rust-port/PARSER_BENCH.md, "The allocator"). The parser benchmark's timed
/// binary sets the same one.
#[global_allocator]
static ALLOCATOR: mimalloc::MiMalloc = mimalloc::MiMalloc;

/// The answers handed out and not yet given back to [`lite_free`].
static UNFREED: AtomicI64 = AtomicI64::new(0);

/// THE LARGEST ANSWER THE HOST TAKES, in bytes of the whole folded answer (`OK\n...`, without its NUL): the JVM's.
/// The shim reads an answer with `MemorySegment.getString`, which refuses a C string of more than
/// `ArraysSupport.SOFT_MAX_ARRAY_LENGTH` = `Integer.MAX_VALUE - 8` bytes (`IllegalArgumentException` "String too
/// large": read in the JDK's sources, 25.0.4, `jdk.internal.foreign.StringSupport.requireWithinStringSize`).
pub const ANSWER_MAX: usize = i32::MAX as usize - 8;

/// The largest answer the host takes when the answer holds a character above U+00FF: such a Java `String` is UTF-16,
/// and `new String(bytes, UTF_8)` sizes it by the BYTES it decodes -- `StringUTF16.newBytesFor(length)`, an
/// `OutOfMemoryError` "UTF16 String size is .., should be less than 1073741823" from `Integer.MAX_VALUE >> 1` bytes
/// (the same sources: `java.lang.String`'s UTF-8 constructor, `StringUTF16.newBytesLength`). An answer of ASCII and
/// U+0080..U+00FF alone stays one byte a character and has [`ANSWER_MAX`] alone.
pub const WIDE_ANSWER_MAX: usize = (i32::MAX as usize >> 1) - 1;

/// The two limits in force ([`lite_answer_limit`] lowers them, for a test; never above the JVM's).
static ANSWER_LIMIT: AtomicUsize = AtomicUsize::new(ANSWER_MAX);
static WIDE_ANSWER_LIMIT: AtomicUsize = AtomicUsize::new(WIDE_ANSWER_MAX);

/// The limit an answer of `total` bytes passes, when it passes one: `parts` are the answer's texts as far as they
/// can hold a character above U+00FF (read only when `total` is past the wide limit: in UTF-8 such a character
/// starts with a byte of 0xC4 or more, and no other byte is that high).
fn passes(total: usize, parts: &[&[u8]]) -> Option<usize> {
    let any = ANSWER_LIMIT.load(Ordering::Relaxed);
    if total > any {
        return Some(any);
    }
    let wide = WIDE_ANSWER_LIMIT.load(Ordering::Relaxed);
    if total > wide && parts.iter().any(|part| part.iter().any(|&byte| byte >= 0xC4)) {
        return Some(wide);
    }
    None
}

/// The bytes [`fold`] puts before an answer's text: `OK\n`.
const OK_BYTES: usize = 3;

/// A parser export's answer `body` (`A\n..`, `E\n..`, ...), or -- when the folded answer would pass what the host
/// takes ([`passes`]) -- the door's refusal of the text in its place: `refused(the error)`, the `E` answer of
/// `lite_front::codec::too_large`, a `ParseException` at the text's start (the owner's ruling of 2026-12-22,
/// docs/rust-port/PARSER_FUZZ.md: through the JVM hand-off a text whose answer no Java `String` holds is REFUSED,
/// where the shim's `getString` threw a raw `IllegalArgumentException`; main's own parser answers such a text, so
/// this is a listed difference from main, not an error-only one). Decided here, on the text as Rust holds it, before
/// the fold's copy, the C string's and the JVM's.
fn held(body: String, refused: impl FnOnce(&lite_front::doors::JavaError) -> String) -> String {
    match passes(OK_BYTES + body.len(), &[body.as_bytes()]) {
        None => body,
        Some(limit) => refused(&lite_front::codec::too_large(limit)),
    }
}

/// A parser export's work, its writers capped at the host's limit (`lite_front::codec::capped`: a deep answer is cut
/// short where it passes the limit, not written whole to be refused), behind the stack's floor
/// (`lite_front::stack::guarded`), the answer held to the limit ([`held`]): the stack's refusal, the nesting limit's
/// and the size's are each the door's `E` answer as `refused` writes it.
fn front_work(work: impl FnOnce() -> String, refused: impl Fn(&lite_front::doors::JavaError) -> String) -> String {
    let body = lite_front::stack::guarded(
        || lite_front::codec::capped(ANSWER_LIMIT.load(Ordering::Relaxed), work),
        |error| refused(&error),
    );
    held(body, &refused)
}

/// What an export answers, before it is folded into text.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Answer {
    Ok(String),
    Err(Refusal),
}

/// A refusal: what the compiler declines, and where.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Refusal {
    /// Rust's own kind: `PARSER`, `COMPILATION`, `INVALID_ARGUMENT`, `INTERNAL`, ...
    pub kind: String,
    /// The compiler phase (`PARSE`, `TYPE`, ...), when there is one.
    pub phase: Option<String>,
    /// The source position, 1-based line and column, when there is one.
    pub position: Option<(u32, u32)>,
    pub message: String,
}

impl Refusal {
    pub fn new(kind: &str, message: impl Into<String>) -> Refusal {
        Refusal {
            kind: kind.to_owned(),
            phase: None,
            position: None,
            message: message.into(),
        }
    }

    fn invalid_argument(message: impl Into<String>) -> Refusal {
        Refusal::new("INVALID_ARGUMENT", message)
    }
}

/// The answer as text: `OK\n<answer>` or `ERR\n<kind>\n<phase>\n<line:col>\n<message>`.
pub fn fold(answer: &Answer) -> String {
    match answer {
        Answer::Ok(text) => format!("OK\n{text}"),
        Answer::Err(r) => {
            let phase = r.phase.as_deref().unwrap_or("-");
            let position = match r.position {
                Some((line, column)) => format!("{line}:{column}"),
                None => "-".to_owned(),
            };
            format!("ERR\n{}\n{phase}\n{position}\n{}", r.kind, r.message)
        }
    }
}

/// Runs an export's body, catching a panic, and hands its folded answer to the caller.
fn respond(body: impl FnOnce() -> Answer) -> *mut c_char {
    let answer = match catch_unwind(AssertUnwindSafe(body)) {
        Ok(answer) => answer,
        Err(payload) => Answer::Err(Refusal::new("INTERNAL", panic_message(payload.as_ref()))),
    };
    into_c(fold(&answer))
}

/// A panic's message, when it carried one.
fn panic_message(payload: &(dyn Any + Send)) -> String {
    payload
        .downcast_ref::<&str>()
        .map(|s| (*s).to_owned())
        .or_else(|| payload.downcast_ref::<String>().cloned())
        .unwrap_or_else(|| "a panic with no message".to_owned())
}

/// The stack a dialect call needs: a MIR nests thousands deep (the golden dump's deepest statement needs more than
/// 1 MB in a debug build), and the thread the host calls from may have 1 MB (a JVM thread's default). It holds a MIR
/// of `lite_dialect::stack::FAST_LEVELS` levels; a deeper one, to the seam's limits, is answered on a thread made for
/// that call (`lite_dialect::stack`, stage S step S3).
pub const DIALECT_STACK_BYTES: usize = lite_dialect::stack::FAST_BYTES;

/// The stack of a calling thread's worker ([`on_big_stack`]): the deeper of the calls it runs, a dialect's
/// ([`DIALECT_STACK_BYTES`]) and a parser door's (`lite_front::doors::PARSE_STACK`). Reserved, not committed.
const WORKER_STACK_BYTES: usize = if DIALECT_STACK_BYTES > lite_front::doors::PARSE_STACK {
    DIALECT_STACK_BYTES
} else {
    lite_front::doors::PARSE_STACK
};

/// One call for a worker: it runs the body and sends the answer back itself.
type Job = Box<dyn FnOnce() + Send>;

thread_local! {
    /// The calling thread's worker, made on its first call: the sender of its jobs, dropped when the calling thread
    /// ends, which ends the worker.
    static WORKER: RefCell<Option<Sender<Job>>> = const { RefCell::new(None) };
}

/// A worker: a thread of [`WORKER_STACK_BYTES`] that runs its jobs in order until their sender is dropped.
fn worker() -> Result<Sender<Job>, String> {
    let (jobs, inbox) = mpsc::channel::<Job>();
    std::thread::Builder::new()
        .name("lite-worker".to_owned())
        .stack_size(WORKER_STACK_BYTES)
        .spawn(move || {
            // a dialect call nested at most `lite_dialect::stack::FAST_LEVELS` deep is answered here; a deeper one on
            // a thread of its own (`lite_dialect::dispatch`)
            lite_dialect::stack::declare(WORKER_STACK_BYTES);
            inbox.into_iter().for_each(|job| job())
        })
        .map_err(|e| format!("the lite-worker thread did not start: {e}"))?;
    Ok(jobs)
}

/// `body` on the calling thread's worker, a thread of its own with [`WORKER_STACK_BYTES`] of stack, made on the
/// calling thread's first call and kept for its next ones (a thread per call cost about 35 µs: docs/rust-port/
/// PHASE2.md, step 3), waited for before this returns: its answer, or the message of its panic (caught there, so the
/// worker outlives it) or of the worker's failure to start. A stack overflow is no panic -- it aborts the host -- so
/// the stack is sized for the deepest input. What a call commits of the stack stays committed while its worker lives.
fn on_big_stack<T: Send + 'static>(body: impl FnOnce() -> T + Send + 'static) -> Result<T, String> {
    let (reply, answer) = mpsc::sync_channel(1);
    let mut job: Job = Box::new(move || {
        // the caller waits on this answer, so a failed send has no one to tell
        let _ = reply.send(catch_unwind(AssertUnwindSafe(body)).map_err(|payload| panic_message(payload.as_ref())));
    });
    WORKER.with(|slot| -> Result<(), String> {
        let mut slot = slot.borrow_mut();
        // a worker that has ended hands the job back, and a new one takes it
        loop {
            let jobs = match slot.take() {
                Some(jobs) => jobs,
                None => worker()?,
            };
            match jobs.send(job) {
                Ok(()) => {
                    *slot = Some(jobs);
                    return Ok(());
                }
                Err(mpsc::SendError(back)) => job = back,
            }
        }
    })?;
    answer
        .recv()
        .map_err(|_| "the lite-worker thread ended without an answer".to_owned())?
}

/// The phase a dialect's refusal crosses with when its message held a NUL ([`dialect_refusal`]; `SEAM.md`,
/// "Refusals"): the message is then escaped. A dialect's refusal has no compiler phase, and no export writes this one.
pub const NUL_ESCAPED: &str = "NUL_ESCAPED";

/// A dialect's refusal at the seam: its kind folded from the Java class it carries (`SEAM.md`, "Refusals"), the class
/// prefixed to the message where the kind is `INTERNAL`.
///
/// A message that holds a NUL (it quotes a string of the input) cannot stand in a C string as it is. It crosses with
/// the phase [`NUL_ESCAPED`] and its text escaped -- every `\` written `\\`, every NUL written `\0` -- which the
/// host undoes (`com.legend.ffi.Lite.dialect`), so the kind and the message arrive whole. A message of no NUL crosses
/// as it is, byte for byte, a backslash in it too: the phase alone says which form the text has.
fn dialect_refusal(r: &lite_dialect::Refusal) -> Refusal {
    let message = r.seam_message();
    if !message.contains('\0') {
        return Refusal::new(r.kind(), message);
    }
    Refusal {
        kind: r.kind().to_owned(),
        phase: Some(NUL_ESCAPED.to_owned()),
        position: None,
        message: message.replace('\\', "\\\\").replace('\0', "\\0"),
    }
}

/// The message of a refusal that crossed as [`NUL_ESCAPED`], as the dialect wrote it: [`dialect_refusal`]'s escape
/// undone (what the host does). `None` for a text that is not that escape's: a `\` before anything but `\` or `0`.
pub fn nul_unescaped(escaped: &str) -> Option<String> {
    let mut out = String::with_capacity(escaped.len());
    let mut chars = escaped.chars();
    while let Some(c) = chars.next() {
        if c != '\\' {
            out.push(c);
            continue;
        }
        match chars.next()? {
            '\\' => out.push('\\'),
            '0' => out.push('\0'),
            _ => return None,
        }
    }
    Some(out)
}

/// One op of a dialect (`rust/lite-dialect/SEAM.md`): `spec` names the dialect (`{"dialect":"DuckDb","server":...,
/// "settings":...}`), `op` the method, `args` its arguments as JSON. Answers `OK\n<answer as JSON>`, or
/// `ERR\n<kind>\n-\n-\n<message>`. Each call runs on the calling thread's worker, a thread with a big stack
/// ([`on_big_stack`]), waited for before it returns; a panic there is an `INTERNAL` refusal.
///
/// # Safety
/// `spec`, `op` and `args` are null or NUL-terminated strings the caller keeps alive for the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_dialect(spec: *const c_char, op: *const c_char, args: *const c_char) -> *mut c_char {
    respond(|| {
        let read = || -> Result<(&str, &str, &str), Refusal> {
            Ok((unsafe { text(spec, "spec") }?, unsafe { text(op, "op") }?, unsafe {
                text(args, "args")
            }?))
        };
        let (spec, op, args) = match read() {
            Ok(texts) => texts,
            Err(r) => return Answer::Err(r),
        };
        let (spec, op, args) = (spec.to_owned(), op.to_owned(), args.to_owned());
        match on_big_stack(move || lite_dialect::dispatch(&spec, &op, &args)) {
            Ok(Ok(json)) => Answer::Ok(json),
            Ok(Err(r)) => Answer::Err(dialect_refusal(&r)),
            Err(panic) => Answer::Err(Refusal::new("INTERNAL", panic)),
        }
    })
}

/// One parser door (docs/rust-port/PHASE2.md §3; com.legend.ffi.RustParserProvider): `door` is `spec`, `lambda` or
/// `block`, `dialect` the Java name of the parse's level, `text` the text as a JSON string literal (every surrogate a
/// `\uXXXX` escape, so a lone one survives the UTF-8 C string). Answers `OK\nA\n<records>` -- the lossless codec's
/// JSON of the door's records -- or `OK\nE\n<error>`, the error Java's parser raises as JSON (`class`, `message`, and
/// a `ParseException`'s `line` and `column`, its message without the `[line:col] ` prefix its constructor writes):
/// the parser's own answer either way; `ERR` is the call's failure. On a thread of the parser's own stack size.
///
/// `door` may instead name one of the parity harness's probes (`lite_front::probes`, docs/rust-port/PHASE2.md §4 step
/// 6a: what `//parser-equivalence`'s gate tests asked of the Java parser's internals), answered `A\n<json>` or
/// `E\n<error>` the same way: `sectionHeaders` (`[[name, contentStartOffset], ...]`), `elementSites` (how many
/// top-level declarations parsed where they stand), `databaseSites` (`[[qualifiedName, the element's JSON], ...]`,
/// the JSON as a string) and `knownSections` (`[name, ...]`; its text and dialect are not read); and the prelude
/// generator's (step 6b), `declarationExtents` (`[[kind, start, end], ...]`: each top-level declaration's head and its
/// extent in UTF-16 units).
///
/// And what main's callers ask of the parser shadows beyond the doors (stage G, step G5): `sections`
/// (`PmcdParser.parseSections`: `A\n[[path or null, ...], ...]\n<records>`, each section's element paths, then the
/// model door's records), `builtInSections` (`[[name, lexable], ...]`, `SectionGrammarRegistry.all()`'s built-in half),
/// `tokenTypes` (`[name, ...]` by ordinal) and `SpecParser`'s token entries `tokenSpec`, `tokenTestValue`,
/// `tokenBlock` and `tokenInstanceData`, whose text is the caller's token stream packed (`lite_front::probes::unpack_tokens`) and whose
/// answer is a list of tagged value specifications; their error is the text doors' (a refusal of what Java answers
/// with a raw JDK exception placed as the `ParseException` it is: PARITY row 3).
///
/// # Safety
/// `door`, `dialect` and `text` are null or NUL-terminated strings the caller keeps alive for the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_front(door: *const c_char, dialect: *const c_char, text: *const c_char) -> *mut c_char {
    respond(|| {
        let read = || -> Result<(&str, &str, &str), Refusal> {
            Ok((
                unsafe { self::text(door, "door") }?,
                unsafe { self::text(dialect, "dialect") }?,
                unsafe { self::text(text, "text") }?,
            ))
        };
        let (door, dialect, text) = match read() {
            Ok(texts) => texts,
            Err(r) => return Answer::Err(r),
        };
        let Some(dialect) = lite_front::doors::Dialect::from_java(dialect) else {
            return Answer::Err(Refusal::invalid_argument(format!("no dialect {dialect}")));
        };
        let units = match lite_front::wire::parse(text, 1) {
            Ok(lite_front::wire::Json::Str(units)) => units,
            _ => return Answer::Err(Refusal::invalid_argument("the text is not one JSON string")),
        };
        // at least the parser's own stack (lite_front::doors::PARSE_STACK), the one its differential parses on: the
        // deepest question it holds to Java parses there
        let door = door.to_owned();
        // the stack's refusal (lite_front::stack) is the door's E answer wherever it is raised: in the door, or after
        // it, where the door's records are written
        match on_big_stack(move || {
            // a call that is no call (no such door) leaves the work with its refusal
            let mut no_call = None;
            let body = front_work(
                || {
                    front_answer(&door, dialect, &units).unwrap_or_else(|refusal| {
                        no_call = Some(refusal);
                        String::new()
                    })
                },
                |refused| format!("E\n{}", front_error(refused)),
            );
            no_call.map_or(Ok(body), Err)
        }) {
            Ok(Ok(answer)) => Answer::Ok(answer),
            Ok(Err(r)) => Answer::Err(r),
            Err(panic) => Answer::Err(Refusal::new("INTERNAL", panic)),
        }
    })
}

/// The model door (`PmcdParser.parse`; docs/rust-port/PHASE2.md, "The model door's overlays"): `dialect` the Java
/// name of the parse's level; `overlays` the shim's registered overlay grammars, in registration order, as JSON
/// (`[["Toy",false],...]`: each one's section name and `lexable()`); `text` the text as a JSON string literal.
/// Answers `OK\nA\n<sections>\n<records>` or `OK\nE\n<sections>\n<error>`: the overlay sections the walk met, in
/// section order, each `[name, start, end, line, element, section]` (`lite_front::model_parser::OverlaySection`: the
/// grammar's text `text[start, end)` and the line it starts on, then where its elements go -- before the records'
/// `model.elements[element]`, their paths into the section index's `sections[section]`); then the records in the
/// codec's form, or the error as [`lite_front`] writes it, which an overlay grammar's own exception pre-empts -- with,
/// as its last key, `rest`: the errors the text holds after it, sorted by place, each written the same way, when there
/// is any (the user's ruling 23 of 2026-11-10, built 2026-11-11; [`front_errors`]). On the calling thread's worker, as
/// [`lite_front`].
///
/// # Safety
/// `dialect`, `overlays` and `text` are null or NUL-terminated strings the caller keeps alive for the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_front_model(
    dialect: *const c_char,
    overlays: *const c_char,
    text: *const c_char,
) -> *mut c_char {
    respond(|| {
        let read = || -> Result<(&str, &str, &str), Refusal> {
            Ok((
                unsafe { self::text(dialect, "dialect") }?,
                unsafe { self::text(overlays, "overlays") }?,
                unsafe { self::text(text, "text") }?,
            ))
        };
        let (dialect, overlays, text) = match read() {
            Ok(texts) => texts,
            Err(r) => return Answer::Err(r),
        };
        let Some(dialect) = lite_front::doors::Dialect::from_java(dialect) else {
            return Answer::Err(Refusal::invalid_argument(format!("no dialect {dialect}")));
        };
        let grammars = match overlay_grammars(overlays) {
            Some(grammars) => grammars,
            None => {
                return Answer::Err(Refusal::invalid_argument(
                    "the overlays are not a JSON array of [name, lexable]",
                ));
            }
        };
        let units = match lite_front::wire::parse(text, 1) {
            Ok(lite_front::wire::Json::Str(units)) => units,
            _ => return Answer::Err(Refusal::invalid_argument("the text is not one JSON string")),
        };
        match on_big_stack(move || {
            // the stack's refusal, and the size's, as the model door answers it: no overlay section, no further error
            front_work(
                || model_answer(dialect, &grammars, &units),
                |refused| format!("E\n[]\n{}", front_error(refused)),
            )
        }) {
            Ok(answer) => Answer::Ok(answer),
            Err(panic) => Answer::Err(Refusal::new("INTERNAL", panic)),
        }
    })
}

/// The engine-JSON doors (docs/rust-port/PHASE2.md §4 step 5): `door` is `document` (`PmcdParser.parseDocument`, a
/// model text at the engine's dialect) or `lambdaJson` (`SpecParser.lambdaJson`); `spans` is `true` or `false`, the
/// doors' `returnSourceInformation`; `overlays` the shim's registered overlay grammars as [`lite_front_model`] takes
/// them (the document door's; the lambda door reads none); `text` the text as a JSON string literal. The Rust parser
/// parses and the Rust emitter writes legend-engine's JSON, in one call. Answers:
/// - `OK\nA\n<json>`: the JSON;
/// - `OK\nU\n<the JSON as a JSON string literal>` when the JSON holds a lone surrogate, which UTF-8 cannot carry (every
///   surrogate escaped; the common answer pays nothing for the rare one);
/// - `OK\nE\n<error>`: the parser's error or the emitter's refusal, as [`lite_front`] writes it;
/// - `OK\nO\n`: the document's walk met an overlay section -- the overlay path, where Java answers (its emitter over
///   the records `PmcdParser.parse` splices). At the engine's dialect no walk meets one.
///
/// On the calling thread's worker, as [`lite_front`].
///
/// # Safety
/// `door`, `spans`, `overlays` and `text` are null or NUL-terminated strings the caller keeps alive for the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_front_engine(
    door: *const c_char,
    spans: *const c_char,
    overlays: *const c_char,
    text: *const c_char,
) -> *mut c_char {
    respond(|| {
        let read = || -> Result<(&str, &str, &str, &str), Refusal> {
            Ok((
                unsafe { self::text(door, "door") }?,
                unsafe { self::text(spans, "spans") }?,
                unsafe { self::text(overlays, "overlays") }?,
                unsafe { self::text(text, "text") }?,
            ))
        };
        let (door, spans, overlays, text) = match read() {
            Ok(texts) => texts,
            Err(r) => return Answer::Err(r),
        };
        let spans = match spans {
            "true" => true,
            "false" => false,
            _ => {
                return Answer::Err(Refusal::invalid_argument(format!(
                    "spans is {spans}, not true or false"
                )));
            }
        };
        if door != "document" && door != "lambdaJson" {
            return Answer::Err(Refusal::invalid_argument(format!("no engine door {door}")));
        }
        let grammars = match overlay_grammars(overlays) {
            Some(grammars) => grammars,
            None => {
                return Answer::Err(Refusal::invalid_argument(
                    "the overlays are not a JSON array of [name, lexable]",
                ));
            }
        };
        let units = match lite_front::wire::parse(text, 1) {
            Ok(lite_front::wire::Json::Str(units)) => units,
            _ => return Answer::Err(Refusal::invalid_argument("the text is not one JSON string")),
        };
        let door = door.to_owned();
        match on_big_stack(move || {
            front_work(
                || engine_answer(&door, spans, &grammars, &units),
                |refused| format!("E\n{}", front_error(refused)),
            )
        }) {
            Ok(answer) => Answer::Ok(answer),
            Err(panic) => Answer::Err(Refusal::new("INTERNAL", panic)),
        }
    })
}

/// An engine door's answer as [`lite_front_engine`] folds it: `A\n<json>`, `U\n<json string>`, `E\n<error>` or `O\n`.
fn engine_answer(door: &str, spans: bool, grammars: &[(Vec<u16>, bool)], text: &[u16]) -> String {
    let overlays: Vec<lite_front::model_parser::OverlayGrammar<'_>> = grammars
        .iter()
        .map(|(name, lexable)| lite_front::model_parser::OverlayGrammar {
            name,
            lexable: *lexable,
        })
        .collect();
    let answer = match door {
        "document" => lite_front::doors::document_with_overlays(text, spans, &overlays),
        _ => Some(lite_front::doors::lambda_json(text, spans)),
    };
    match answer {
        None => "O\n".to_owned(),
        // an answer whose UTF-16 units alone pass the limit (its UTF-8 is no shorter) is refused before it is decoded
        Some(Ok(json)) if passes(OK_BYTES + 2 + json.len(), &[]).is_some() => format!(
            "E\n{}",
            front_error(&lite_front::codec::too_large(ANSWER_LIMIT.load(Ordering::Relaxed)))
        ),
        Some(Ok(json)) => match String::from_utf16(&json) {
            Ok(utf8) => {
                let mut out = String::with_capacity(utf8.len() + 2);
                out.push_str("A\n");
                out.push_str(&utf8);
                out
            }
            Err(_) => {
                // a lone surrogate: the JSON as a JSON string literal, each surrogate a \uXXXX escape
                let mut w = lite_front::codec::Writer::new();
                w.raw("U\n");
                w.string(&lite_front::jtypes::JStr(json));
                w.finish()
            }
        },
        Some(Err(e)) => format!("E\n{}", front_error(&e)),
    }
}

/// `[["Toy",false],...]` as the overlay grammars' names and `lexable()`s.
fn overlay_grammars(json: &str) -> Option<Vec<(Vec<u16>, bool)>> {
    let parsed = lite_front::wire::parse(json, 3).ok()?;
    parsed
        .as_array()?
        .iter()
        .map(|g| match g.as_array()? {
            [name, lite_front::wire::Json::Bool(lexable)] => Some((name.as_units()?.to_vec(), *lexable)),
            _ => None,
        })
        .collect()
}

/// The model door's answer as [`lite_front_model`] folds it: `A\n<sections>\n<records>` or `E\n<sections>\n<error>`, the
/// error with the rest of the text's errors ([`front_errors`]).
fn model_answer(dialect: lite_front::doors::Dialect, grammars: &[(Vec<u16>, bool)], text: &[u16]) -> String {
    use lite_front::codec;
    let overlays: Vec<lite_front::model_parser::OverlayGrammar<'_>> = grammars
        .iter()
        .map(|(name, lexable)| lite_front::model_parser::OverlayGrammar {
            name,
            lexable: *lexable,
        })
        .collect();
    let (answer, rest) = lite_front::doors::pmcd_with_errors(text, dialect, &overlays);
    let mut w = codec::Writer::new();
    w.raw("[");
    for (i, o) in answer.overlays.iter().enumerate() {
        if i > 0 {
            w.raw(",");
        }
        w.raw("[");
        w.string(&lite_front::jtypes::JStr(o.name.clone()));
        w.raw(&format!(
            ",{},{},{},{},{}]",
            o.start_offset, o.end_offset, o.start_line, o.element_index, o.section_index
        ));
    }
    w.raw("]");
    let sections = w.finish();
    match answer.parsed {
        // the door's declared PmcdParser.Parsed fixes the class: no tag
        Ok(parsed) => {
            let json = codec::write(&parsed, true);
            // decided before the copy that joins the two (the export's `held` judges the same sum)
            let total = OK_BYTES + 2 + sections.len() + 1 + json.len();
            match passes(total, &[sections.as_bytes(), json.as_bytes()]) {
                None => format!("A\n{sections}\n{json}"),
                Some(limit) => format!("E\n[]\n{}", front_error(&codec::too_large(limit))),
            }
        }
        Err(e) => format!("E\n{sections}\n{}", front_errors(&e, &rest)),
    }
}

/// [`front_error`] with the errors the text holds after it, sorted by place (the user's ruling 23 of 2026-11-10, built
/// 2026-11-11, docs/rust-port/PHASE2.md section 6; `lite_front::doors::pmcd_with_errors`): a last key `rest`, each one
/// as [`front_error`] writes it, when there is any -- the first error's JSON otherwise unchanged, byte for byte.
fn front_errors(e: &lite_front::doors::JavaError, rest: &[lite_front::doors::JavaError]) -> String {
    let first = front_error(e);
    if rest.is_empty() {
        return first;
    }
    let mut out = String::with_capacity(first.len() * (rest.len() + 1) + 16);
    out.push_str(&first[..first.len() - 1]);
    out.push_str(",\"rest\":[");
    for (i, r) in rest.iter().enumerate() {
        if i > 0 {
            out.push(',');
        }
        out.push_str(&front_error(r));
    }
    out.push_str("]}");
    out
}

/// A door's answer as `lite_front` folds it: `A\n<records>` or `E\n<error>`.
fn front_answer(door: &str, dialect: lite_front::doors::Dialect, text: &[u16]) -> Result<String, Refusal> {
    use lite_front::codec::{self, Codec};
    use lite_front::jtypes::JStr;
    use lite_front::probes;
    let written = match door {
        // the parity harness's probes (lite_front::probes; docs/rust-port/PHASE2.md §4 step 6a): what
        // //parser-equivalence's gate tests asked of the Java parser's internals
        "sectionHeaders" => {
            // [[name, contentStartOffset], ...]
            let mut w = codec::Writer::new();
            w.raw("[");
            for (i, (name, offset)) in probes::section_headers(text).into_iter().enumerate() {
                w.raw(if i > 0 { ",[" } else { "[" });
                w.string(&JStr(name));
                w.raw(&format!(",{offset}]"));
            }
            w.raw("]");
            Ok(w.finish())
        }
        "elementSites" => probes::element_sites(text, dialect).map(|parsed| parsed.to_string()),
        "databaseSites" => probes::database_sites(text, dialect).map(|sites| {
            // [[qualifiedName, the element's JSON as a string], ...]
            let mut w = codec::Writer::new();
            w.raw("[");
            for (i, (name, json)) in sites.into_iter().enumerate() {
                w.raw(if i > 0 { ",[" } else { "[" });
                w.string(&JStr(name));
                w.raw(",");
                w.string(&JStr(json));
                w.raw("]");
            }
            w.raw("]");
            w.finish()
        }),
        // the prelude generator's (step 6b): [[kind, start, end], ...]
        "declarationExtents" => probes::declaration_extents(text, dialect).map(|extents| {
            let mut w = codec::Writer::new();
            w.raw("[");
            for (i, d) in extents.into_iter().enumerate() {
                w.raw(if i > 0 { ",[" } else { "[" });
                w.string(&JStr::from(d.kind));
                w.raw(&format!(",{},{}]", d.start, d.end));
            }
            w.raw("]");
            w.finish()
        }),
        "knownSections" => {
            // [name, ...]: the text and the dialect are not read
            let mut w = codec::Writer::new();
            w.raw("[");
            for (i, name) in probes::known_sections().into_iter().enumerate() {
                if i > 0 {
                    w.raw(",");
                }
                w.string(&JStr::from(name));
            }
            w.raw("]");
            Ok(w.finish())
        }
        // what main's callers ask of the shadows beyond the doors (stage G, step G5; lite_front::probes)
        "sections" => probes::sections(text, dialect).map(|(parsed, sections)| {
            // [[path or null, ...], ...] on one line, then the records
            let mut w = codec::Writer::new();
            w.raw("[");
            for (i, paths) in sections.iter().enumerate() {
                w.raw(if i > 0 { ",[" } else { "[" });
                for (k, path) in paths.iter().enumerate() {
                    if k > 0 {
                        w.raw(",");
                    }
                    match path {
                        Some(path) => w.string(path),
                        None => w.raw("null"),
                    }
                }
                w.raw("]");
            }
            w.raw("]\n");
            // the door's declared PmcdParser.Parsed fixes the class: no tag
            w.raw(&codec::write(&parsed, true));
            w.finish()
        }),
        "builtInSections" => {
            // [[name, lexable], ...]: the text and the dialect are not read
            let mut w = codec::Writer::new();
            w.raw("[");
            for (i, (name, lexable)) in probes::built_in_sections().into_iter().enumerate() {
                w.raw(if i > 0 { ",[" } else { "[" });
                w.string(&JStr::from(name));
                w.raw(&format!(",{lexable}]"));
            }
            w.raw("]");
            Ok(w.finish())
        }
        "tokenTypes" => {
            // [name, ...] by ordinal: the shim holds Java's TokenType to it before it packs an ordinal
            let mut w = codec::Writer::new();
            w.raw("[");
            for (i, t) in lite_front::lexer::TokenType::BY_ORDINAL.iter().enumerate() {
                if i > 0 {
                    w.raw(",");
                }
                w.string(&JStr::from(t.name()));
            }
            w.raw("]");
            Ok(w.finish())
        }
        // SpecParser's token entries: the text is the caller's token stream, packed (probes::unpack_tokens); the
        // answer a list of tagged value specifications (one for tokenSpec and tokenTestValue), the error placed as the text doors place it
        "tokenSpec" | "tokenTestValue" | "tokenBlock" | "tokenInstanceData" => {
            let (tokens, span_source_id, source, lines_up) = match probes::unpack_tokens(text) {
                Ok(parts) => parts,
                Err(why) => return Err(Refusal::invalid_argument(why)),
            };
            let entry = match door {
                "tokenSpec" => probes::TokenEntry::Spec,
                "tokenTestValue" => probes::TokenEntry::TestValue,
                "tokenBlock" => probes::TokenEntry::Block,
                "tokenInstanceData" => probes::TokenEntry::InstanceData,
                other => unreachable!("the arm's own doors: {other}"),
            };
            probes::token_entry(source, tokens, lines_up, span_source_id, dialect, entry).map(|vs| {
                let mut w = codec::Writer::new();
                w.raw("[");
                for (i, v) in vs.iter().enumerate() {
                    if i > 0 {
                        w.raw(",");
                    }
                    v.write(&mut w, false);
                }
                w.raw("]");
                w.finish()
            })
        }
        "spec" => lite_front::doors::spec(text, dialect).map(|v| codec::write(&v, false)),
        "lambda" => lite_front::doors::lambda_at(text, dialect).map(|v| codec::write(&v, true)),
        "block" => lite_front::doors::block(text, dialect).map(|vs| {
            // a block's elements are tagged, as the door's declared List<ValueSpecification> writes them
            let mut w = codec::Writer::new();
            w.raw("[");
            for (i, v) in vs.iter().enumerate() {
                if i > 0 {
                    w.raw(",");
                }
                v.write(&mut w, false);
            }
            w.raw("]");
            w.finish()
        }),
        _ => return Err(Refusal::invalid_argument(format!("no parser door {door}"))),
    };
    Ok(match written {
        // decided before the copy that prefixes it (the export's `held` judges the same sum)
        Ok(json) => match passes(OK_BYTES + 2 + json.len(), &[json.as_bytes()]) {
            None => format!("A\n{json}"),
            Some(limit) => format!("E\n{}", front_error(&codec::too_large(limit))),
        },
        Err(e) => format!("E\n{}", front_error(&e)),
    })
}

/// The error Java's parser raises, as JSON for the shim to rethrow: a `ParseException`'s message without the
/// `[line:col] ` prefix (its constructor writes it again from the line and column).
fn front_error(e: &lite_front::doors::JavaError) -> String {
    let mut w = lite_front::codec::Writer::new();
    w.raw("{\"class\":");
    w.string(&lite_front::jtypes::JStr::from(e.class.as_str()));
    w.raw(",\"message\":");
    match &e.message {
        None => w.raw("null"),
        Some(m) => {
            let mut units = m.units();
            if let Some((line, column)) = e.position
                && line > 0
            {
                let prefix: Vec<u16> = format!("[{line}:{column}] ").encode_utf16().collect();
                if units.starts_with(&prefix) {
                    units = &units[prefix.len()..];
                }
            }
            w.string(&lite_front::jtypes::JStr(units.to_vec()));
        }
    }
    if let Some((line, column)) = e.position {
        w.raw(&format!(",\"line\":{line},\"column\":{column}"));
    }
    w.raw("}");
    w.finish()
}

/// A C string the caller owns. Text holding a NUL cannot be one, so such an answer is refused instead (a dialect's
/// refusal never is: [`dialect_refusal`] escapes its message's NULs; an `OK` answer is JSON, which writes one
/// `\u0000`; what is left is a panic's message that held one, or a probe's).
fn into_c(text: String) -> *mut c_char {
    // the net under every export: an answer the host cannot take is never handed to it. The parser exports decide
    // their own before this (`held`: the door's placed refusal of the text), so this is a dialect's, the echo's or a
    // probe's answer, which has no parsed text to place it in
    let text = match passes(text.len(), &[text.as_bytes()]) {
        None => text,
        Some(limit) => fold(&Answer::Err(Refusal::invalid_argument(format!(
            "{}: the call's answer is more than the {limit} bytes its caller takes",
            lite_front::codec::TOO_LARGE
        )))),
    };
    let c = CString::new(text).unwrap_or_else(|_| {
        CString::new(fold(&Answer::Err(Refusal::new(
            "INTERNAL",
            "an answer held a NUL character",
        ))))
        .expect("a refusal's text holds no NUL")
    });
    UNFREED.fetch_add(1, Ordering::SeqCst);
    c.into_raw()
}

/// An argument as text: refused when it is null or not UTF-8.
///
/// # Safety
/// `arg` is null or a NUL-terminated string the caller keeps alive for the call.
unsafe fn text<'a>(arg: *const c_char, name: &str) -> Result<&'a str, Refusal> {
    if arg.is_null() {
        return Err(Refusal::invalid_argument(format!("{name} is null")));
    }
    // SAFETY: non-null, and NUL-terminated and alive for the call by the caller's contract
    let bytes = unsafe { CStr::from_ptr(arg) };
    bytes
        .to_str()
        .map_err(|e| Refusal::invalid_argument(format!("{name} is not UTF-8: {e}")))
}

/// This library's version: `OK\n<version>`.
#[unsafe(no_mangle)]
pub extern "C" fn lite_version() -> *mut c_char {
    respond(|| Answer::Ok(env!("CARGO_PKG_VERSION").to_owned()))
}

/// The round trip: `OK\n<text>` for the text given.
///
/// # Safety
/// `text` is null or a NUL-terminated string the caller keeps alive for the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_echo(text: *const c_char) -> *mut c_char {
    respond(|| match unsafe { self::text(text, "text") } {
        Ok(t) => Answer::Ok(t.to_owned()),
        Err(r) => Answer::Err(r),
    })
}

/// Phase 0's probe of the refusal path: refuses with the kind, phase and message given, at `line:column` when both
/// are positive.
///
/// # Safety
/// `kind`, `phase` and `message` are null or NUL-terminated strings the caller keeps alive for the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_probe_refusal(
    kind: *const c_char,
    phase: *const c_char,
    line: u32,
    column: u32,
    message: *const c_char,
) -> *mut c_char {
    respond(|| {
        let read = || -> Result<Refusal, Refusal> {
            let kind = unsafe { text(kind, "kind") }?;
            let phase = unsafe { text(phase, "phase") }?;
            let message = unsafe { text(message, "message") }?;
            Ok(Refusal {
                kind: kind.to_owned(),
                phase: (!phase.is_empty()).then(|| phase.to_owned()),
                position: (line > 0 && column > 0).then_some((line, column)),
                message: message.to_owned(),
            })
        };
        Answer::Err(read().unwrap_or_else(|r| r))
    })
}

/// Phase 0's probe of the panic path: panics with the message given, which the export answers as `INTERNAL`.
///
/// # Safety
/// `message` is null or a NUL-terminated string the caller keeps alive for the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_probe_panic(message: *const c_char) -> *mut c_char {
    respond(|| {
        let message = unsafe { text(message, "message") }
            .map(str::to_owned)
            .unwrap_or_default();
        panic!("{message}")
    })
}

/// A compile error as JSON for the shim to rethrow (the owner's ruling 48, 2026-11-30: "the FFI's error contract carries
/// the record, its code and operands"): `class` (the Java class), `message`, `phase` and `element` (`null` where none),
/// and, where the error was raised as a catalog kind, its record -- `code` (`ErrorCode.qualified`: the family, a dot,
/// the name), `values` and `position` (`null` where none). `com.legend.ffi.RustParserProvider.recorded` rebuilds the
/// exception main's Java builds from it, and refuses by name a message that is not the record's sentence in Java's
/// catalog. Strings are written as the record codec writes them (`lite_front::codec`).
pub fn compile_error_json(e: &lite_error::CompileError) -> String {
    use lite_front::jtypes::JStr;
    fn opt(w: &mut lite_front::codec::Writer, units: Option<&Vec<u16>>) {
        match units {
            None => w.raw("null"),
            Some(u) => w.string(&JStr(u.clone())),
        }
    }
    let mut w = lite_front::codec::Writer::new();
    w.raw("{\"class\":");
    w.string(&JStr::from(e.kind.java_class()));
    w.raw(",\"message\":");
    opt(&mut w, e.message.as_ref());
    w.raw(",\"phase\":");
    match e.phase {
        None => w.raw("null"),
        Some(p) => w.string(&JStr::from(p.name())),
    }
    w.raw(",\"element\":");
    opt(&mut w, e.element.as_ref());
    if let Some(r) = &e.record {
        w.raw(",\"code\":");
        w.string(&JStr::from(r.code.qualified().as_str()));
        w.raw(",\"values\":[");
        for (i, v) in r.values.iter().enumerate() {
            if i > 0 {
                w.raw(",");
            }
            w.string(&JStr(v.clone()));
        }
        w.raw("],\"position\":");
        opt(&mut w, r.position.as_ref());
    }
    w.raw("}");
    w.finish()
}

/// The error a probe's spec describes, as lite-error builds it: a `ModelException` (`model_record`: its phase and
/// element given) or a `TypeInferenceException` (`type_inference_kind`) of the catalog's `code` over `values`.
fn probe_error(spec: &lite_front::wire::Json) -> Result<lite_error::CompileError, Refusal> {
    let field = |name: &str| {
        spec.get(name)
            .ok_or_else(|| Refusal::invalid_argument(format!("no {name}")))
    };
    let class = field("class")?
        .as_string()
        .ok_or_else(|| Refusal::invalid_argument("the class is no string"))?;
    let code = field("code")?
        .as_string()
        .and_then(|q| lite_error::ErrorCode::named(&q))
        .ok_or_else(|| Refusal::invalid_argument("no error code of lite-error's catalog"))?;
    let values: Vec<Vec<u16>> = field("values")?
        .as_array()
        .ok_or_else(|| Refusal::invalid_argument("the values are no array"))?
        .iter()
        .map(|v| v.as_units().map(<[u16]>::to_vec))
        .collect::<Option<_>>()
        .ok_or_else(|| Refusal::invalid_argument("a value is no string"))?;
    let element = spec.get("element").and_then(|e| e.as_units()).map(<[u16]>::to_vec);
    let lite_error::ErrorCode::Compile(kind) = code;
    match class.as_str() {
        "com.legend.error.ModelException" => {
            let phase = spec
                .get("phase")
                .and_then(|p| p.as_string())
                .and_then(|p| lite_error::Phase::VALUES.into_iter().find(|v| v.name() == p))
                .ok_or_else(|| Refusal::invalid_argument("a ModelException's phase"))?;
            Ok(lite_error::CompileError::model_record(
                phase,
                lite_error::ErrorRecord::of(kind, values),
                element,
            ))
        }
        "com.legend.error.TypeInferenceException" => Ok(lite_error::CompileError::type_inference_kind(kind, values)),
        other => Err(Refusal::invalid_argument(format!(
            "lite-error builds no record into {other}"
        ))),
    }
}

/// The probe of the error contract's record (the owner's ruling 48): `spec` a JSON object (`class`, `phase`, `element`,
/// `code`, `values`), the error lite-error builds for it answered `OK\nE\n<its JSON>` ([`compile_error_json`]), as a
/// door answers an error; a spec it cannot build an `INVALID_ARGUMENT` refusal.
///
/// # Safety
/// `spec` is null or a NUL-terminated string the caller keeps alive for the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_probe_record(spec: *const c_char) -> *mut c_char {
    respond(|| {
        let spec = match unsafe { text(spec, "spec") } {
            Ok(t) => t,
            Err(r) => return Answer::Err(r),
        };
        let parsed = match lite_front::wire::parse(spec, 4) {
            Ok(j) => j,
            Err(e) => return Answer::Err(Refusal::invalid_argument(format!("the spec is no JSON: {e}"))),
        };
        match probe_error(&parsed) {
            Ok(e) => Answer::Ok(format!("E\n{}", compile_error_json(&e))),
            Err(r) => Answer::Err(r),
        }
    })
}

/// The largest answer the host takes ([`ANSWER_MAX`], [`WIDE_ANSWER_MAX`]: the JVM's, the library's own until told
/// otherwise), read or LOWERED: `limits` is empty (read alone) or `<any>,<wide>`, two decimal byte counts, neither
/// above the JVM's -- an answer of more than `any` bytes, or of more than `wide` bytes with a character above U+00FF
/// in it, is refused ([`held`]). Answers `OK\n<any>,<wide>`, the limits in force BEFORE the call, so a caller puts
/// them back with its answer. For the tests that hold the refusal without a 2 GiB answer (the mutation test at the C
/// boundary, `com.legend.parser.AnswerTooLargeRefusalTest`): the limits are the process's, so such a test asks alone.
///
/// # Safety
/// `limits` is null or a NUL-terminated string the caller keeps alive for the call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_answer_limit(limits: *const c_char) -> *mut c_char {
    respond(|| {
        let asked = match unsafe { text(limits, "limits") } {
            Ok(asked) => asked,
            Err(r) => return Answer::Err(r),
        };
        let before = format!(
            "{},{}",
            ANSWER_LIMIT.load(Ordering::SeqCst),
            WIDE_ANSWER_LIMIT.load(Ordering::SeqCst)
        );
        if !asked.is_empty() {
            let parsed = asked
                .split_once(',')
                .and_then(|(any, wide)| Some((any.parse::<usize>().ok()?, wide.parse::<usize>().ok()?)));
            match parsed {
                Some((any, wide)) if any <= ANSWER_MAX && wide <= WIDE_ANSWER_MAX => {
                    ANSWER_LIMIT.store(any, Ordering::SeqCst);
                    WIDE_ANSWER_LIMIT.store(wide, Ordering::SeqCst);
                }
                _ => {
                    return Answer::Err(Refusal::invalid_argument(format!(
                        "the limits are not <any>,<wide> in bytes, at most {ANSWER_MAX},{WIDE_ANSWER_MAX}"
                    )));
                }
            }
        }
        Answer::Ok(before)
    })
}

/// Gives an answer back. Null is ignored.
///
/// # Safety
/// `answer` is null or a pointer an export of this library returned, not yet freed.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn lite_free(answer: *mut c_char) {
    if !answer.is_null() {
        // SAFETY: an export's answer, made by CString::into_raw and freed once by the caller's contract
        drop(unsafe { CString::from_raw(answer) });
        UNFREED.fetch_sub(1, Ordering::SeqCst);
    }
}

/// The answers handed out and not yet freed.
#[unsafe(no_mangle)]
pub extern "C" fn lite_unfreed() -> i64 {
    UNFREED.load(Ordering::SeqCst)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::{Mutex, MutexGuard};

    /// One test at a time: [`UNFREED`] is the process's, and the tests run on parallel threads.
    fn serial() -> MutexGuard<'static, ()> {
        static LOCK: Mutex<()> = Mutex::new(());
        LOCK.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// An export's answer as text, freed.
    fn take(answer: *mut c_char) -> String {
        let text = unsafe { CStr::from_ptr(answer) }.to_str().expect("UTF-8").to_owned();
        unsafe { lite_free(answer) };
        text
    }

    fn c(s: &str) -> CString {
        CString::new(s).expect("no NUL")
    }

    #[test]
    fn folds_answers_and_refusals() {
        let _serial = serial();
        assert_eq!(fold(&Answer::Ok("a\nb".into())), "OK\na\nb");
        let refusal = Refusal {
            kind: "PARSER".into(),
            phase: Some("PARSE".into()),
            position: Some((3, 14)),
            message: "expected ')'\nnear here".into(),
        };
        assert_eq!(
            fold(&Answer::Err(refusal)),
            "ERR\nPARSER\nPARSE\n3:14\nexpected ')'\nnear here"
        );
        assert_eq!(
            fold(&Answer::Err(Refusal::new("INTERNAL", "boom"))),
            "ERR\nINTERNAL\n-\n-\nboom"
        );
    }

    #[test]
    fn echoes_text_and_refuses_what_is_not_text() {
        let _serial = serial();
        let s = c("héllo, \u{1F600}\nworld");
        assert_eq!(take(unsafe { lite_echo(s.as_ptr()) }), "OK\nhéllo, \u{1F600}\nworld");
        assert_eq!(
            take(unsafe { lite_echo(std::ptr::null()) }),
            "ERR\nINVALID_ARGUMENT\n-\n-\ntext is null"
        );
        let bad = [0xffu8, 0xfe, 0];
        let answer = take(unsafe { lite_echo(bad.as_ptr().cast()) });
        assert!(
            answer.starts_with("ERR\nINVALID_ARGUMENT\n-\n-\ntext is not UTF-8"),
            "{answer}"
        );
    }

    #[test]
    fn refuses_and_catches_panics() {
        let _serial = serial();
        let (kind, phase, message) = (c("COMPILATION"), c("TYPE"), c("no such class"));
        let answer = take(unsafe { lite_probe_refusal(kind.as_ptr(), phase.as_ptr(), 2, 5, message.as_ptr()) });
        assert_eq!(answer, "ERR\nCOMPILATION\nTYPE\n2:5\nno such class");
        let message = c("on purpose");
        assert_eq!(
            take(unsafe { lite_probe_panic(message.as_ptr()) }),
            "ERR\nINTERNAL\n-\n-\non purpose"
        );
    }

    #[test]
    fn a_record_crosses_with_its_code_and_values() {
        let _serial = serial();
        let spec = c(
            "{\"class\":\"com.legend.error.ModelException\",\"phase\":\"MAPPING\",\"element\":\"m::Top\",\
                      \"code\":\"compile.MISSING_CLASS_MAPPING\",\"values\":[\"gone\",\"m::Top\"]}",
        );
        assert_eq!(
            take(unsafe { lite_probe_record(spec.as_ptr()) }),
            "OK\nE\n{\"class\":\"com.legend.error.ModelException\",\"message\":\"Can't find class mapping 'gone' in mapping \
             'm::Top'\",\"phase\":\"MAPPING\",\"element\":\"m::Top\",\"code\":\"compile.MISSING_CLASS_MAPPING\",\
             \"values\":[\"gone\",\"m::Top\"],\"position\":null}"
        );
        // a value's quote, line break and lone surrogate written as the record codec writes them
        let spec = c(
            "{\"class\":\"com.legend.error.TypeInferenceException\",\"code\":\"compile.MISSING\",\
                      \"values\":[\"type\",\"a\\\"b\\nc\\ud800\"]}",
        );
        assert_eq!(
            take(unsafe { lite_probe_record(spec.as_ptr()) }),
            "OK\nE\n{\"class\":\"com.legend.error.TypeInferenceException\",\"message\":\"Can't find type \
             'a\\\"b\\nc\\ud800'\",\"phase\":\"TYPE\",\"element\":null,\"code\":\"compile.MISSING\",\
             \"values\":[\"type\",\"a\\\"b\\nc\\ud800\"],\"position\":null}"
        );
        // an error with no record has no code
        let plain = lite_error::CompileError::model(lite_error::Phase::Normalize, "m".encode_utf16().collect(), None);
        assert_eq!(
            compile_error_json(&plain),
            "{\"class\":\"com.legend.error.ModelException\",\"message\":\"m\",\"phase\":\"NORMALIZE\",\"element\":null}"
        );
        let unknown = c("{\"class\":\"com.legend.error.ModelException\",\"code\":\"run.NOPE\",\"values\":[]}");
        assert_eq!(
            take(unsafe { lite_probe_record(unknown.as_ptr()) }),
            "ERR\nINVALID_ARGUMENT\n-\n-\nno error code of lite-error's catalog"
        );
    }

    #[test]
    fn counts_what_is_not_freed() {
        let _serial = serial();
        let before = lite_unfreed();
        let answer = lite_version();
        assert_eq!(lite_unfreed(), before + 1);
        assert_eq!(take(answer), format!("OK\n{}", env!("CARGO_PKG_VERSION")));
        assert_eq!(lite_unfreed(), before);
        unsafe { lite_free(std::ptr::null_mut()) };
        assert_eq!(lite_unfreed(), before);
    }

    // ---- lite_dialect (rust/lite-dialect/SEAM.md)

    const DUCKDB: &str = r#"{"dialect":"DuckDb","server":null}"#;

    /// A select over raw SQL, as the golden dump holds one.
    const RAW_SELECT: &str = r#"{"query":{"_type":"select","projections":[],"distinct":false,"from":{"_type":"rawSql","sql":"select 3 as V","alias":"_p","outputs":[],"writtenFor":"DuckDB"},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":0,"offset":null,"outputs":[]}}"#;

    /// A select of one plan parameter.
    const PARAM_SELECT: &str = r##"{"query":{"_type":"select","projections":[{"expr":{"_type":"planParam","type":{"_type":"typed","sqlType":{"_type":"scalar","name":"BIGINT"},"nullable":false},"name":"#count","kind":"OTHER","optional":false,"enumMapFn":null,"declared":null},"alias":"value","out":{"name":"value","type":{"_type":"scalar","name":"BIGINT"},"nullable":false,"origin":"DERIVED"}}],"distinct":false,"from":{"_type":"dual"},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[{"name":"value","type":{"_type":"scalar","name":"BIGINT"},"nullable":false,"origin":"DERIVED"}]}}"##;

    /// `lite_dialect`'s answer as text, freed.
    fn dialect(spec: &str, op: &str, args: &str) -> String {
        let (spec, op, args) = (c(spec), c(op), c(args));
        take(unsafe { lite_dialect(spec.as_ptr(), op.as_ptr(), args.as_ptr()) })
    }

    #[test]
    fn a_dialect_renders_a_query_and_a_statement() {
        let _serial = serial();
        let before = lite_unfreed();
        assert_eq!(
            dialect(DUCKDB, "query.render", RAW_SELECT),
            "OK\n\"SELECT *\\nFROM (select 3 as V) AS _p\\nLIMIT 0\""
        );
        assert_eq!(
            dialect(DUCKDB, "query.renderStatement", PARAM_SELECT),
            "OK\n{\"sql\":\"SELECT ? AS value\",\"binds\":[{\"parameter\":\"#count\",\"binding\":{\"_type\":\"one\",\
             \"nullType\":\"BIGINT\",\"asText\":null}}],\"regions\":[],\"sites\":[]}"
        );
        assert_eq!(
            dialect(DUCKDB, "physicalName", r#"{"name":"order"}"#),
            "OK\n\"\\\"order\\\"\""
        );
        assert_eq!(lite_unfreed(), before);
    }

    #[test]
    fn a_dialect_answers_its_facts() {
        let _serial = serial();
        assert_eq!(
            dialect(DUCKDB, "facts", "{}"),
            "OK\n{\"relational\":true,\"inProcess\":true,\
             \"dropsStagedTablesWithTheirTransaction\":false,\"needsStaticPivot\":false,\
             \"inMemoryPath\":\":memory:\",\"scriptAbort\":\"ROLLBACK\",\"sessionSetup\":[\"SET TimeZone='UTC'\"],\
             \"keysSnapshot\":\"TRANSACTION\",\"resultColumnLimit\":null,\"verdictSavepoint\":null,\
             \"fusedStatementBudget\":2147483647,\"timestampColumnDigits\":6,\"finestTimestampDigits\":9,\"raiseReadBack\":null,\
             \"databaseSettings\":null,\"writesEachReadOfAWithAgain\":false,\"stagesSharedRelations\":false,\
             \"testSessionSetup\":[\"SET threads TO 1\"],\"floatLiteralKind\":\"DOUBLE\",\"fusedMembers\":2147483647,\"hasErf\":false,\"landingSessionSetup\":[]}"
        );
    }

    #[test]
    fn a_dialects_refusal_folds_its_java_class_into_a_kind() {
        let _serial = serial();
        assert_eq!(
            dialect(r#"{"dialect":"Oracle"}"#, "facts", "{}"),
            "ERR\nILLEGAL_ARGUMENT\n-\n-\nunknown dialect 'Oracle': Rust answers DuckDb, H2, Postgres, SQLite, Trino, \
             Databricks, ClickHouse, BigQuery, Snowflake, MariaDb, MySql, MongoDb"
        );
        let geometry = r#"{"column":{"name":"g","dataType":"GEOMETRY","logicalType":"GEOMETRY","precision":null,"scale":null,"notNull":false}}"#;
        assert_eq!(
            dialect(DUCKDB, "catalogType", geometry),
            "ERR\nDIALECT_CAPABILITY\n-\n-\na column of DuckDB type 'GEOMETRY' cannot be declared in a Pure Database \
             (a spatial value: no Pure Database type holds it)"
        );
        assert_eq!(
            dialect(DUCKDB, "query.render", PARAM_SELECT),
            "ERR\nILLEGAL_STATE\n-\n-\na statement with bound parameters [Bind[parameter=#count, binding=One[nullType=\
             BIGINT, asText=null, declared=null]]] was asked for as text: render it as a statement"
        );
        let (spec, args) = (c(DUCKDB), c("{}"));
        assert_eq!(
            take(unsafe { lite_dialect(spec.as_ptr(), std::ptr::null(), args.as_ptr()) }),
            "ERR\nINVALID_ARGUMENT\n-\n-\nop is null"
        );
        // every class the dialects' code throws has a kind (stage S, S2: an INTERNAL answer is a panic alone)
        let folded = |class: &'static str, message: &str| {
            fold(&Answer::Err(dialect_refusal(&lite_dialect::Refusal {
                class,
                message: message.to_owned(),
            })))
        };
        assert_eq!(
            folded(lite_dialect::Refusal::NUMBER_FORMAT, "For input string: \"x\""),
            "ERR\nNUMBER_FORMAT\n-\n-\nFor input string: \"x\""
        );
        assert_eq!(
            folded(lite_dialect::Refusal::STACK_OVERFLOW, ""),
            "ERR\nSTACK_OVERFLOW\n-\n-\n"
        );
        // main's OutOfMemoryError at its StringBuilder's limit, the writer's cap (stage S, S3)
        assert_eq!(
            folded(lite_dialect::Refusal::OUT_OF_MEMORY, "x"),
            "ERR\nOUT_OF_MEMORY\n-\n-\nx"
        );
        // a class the seam names no kind for is INTERNAL, the class kept in the message
        assert_eq!(
            folded("java.lang.InternalError", "x"),
            "ERR\nINTERNAL\n-\n-\njava.lang.InternalError: x"
        );
    }

    #[test]
    fn a_dialects_refusal_with_a_nul_in_its_message_crosses_with_its_kind_and_its_message() {
        let _serial = serial();
        let refusal = |message: &str| {
            dialect_refusal(&lite_dialect::Refusal {
                class: lite_dialect::Refusal::ILLEGAL_ARGUMENT,
                message: message.to_owned(),
            })
        };
        // no NUL: as ever, a backslash and a "\0" of two characters too
        assert_eq!(
            fold(&Answer::Err(refusal("a \\ b \\0 c\nd"))),
            "ERR\nILLEGAL_ARGUMENT\n-\n-\na \\ b \\0 c\nd"
        );
        // a NUL: the phase says the text is escaped
        let folded = fold(&Answer::Err(refusal("a\0b \\ c \\0 d\ne\0")));
        assert_eq!(
            folded,
            "ERR\nILLEGAL_ARGUMENT\nNUL_ESCAPED\n-\na\\0b \\\\ c \\\\0 d\ne\\0"
        );
        let escaped = folded.splitn(5, '\n').nth(4).expect("a message");
        assert_eq!(nul_unescaped(escaped).as_deref(), Some("a\0b \\ c \\0 d\ne\0"));
        assert_eq!(nul_unescaped("a\\x"), None);
        assert_eq!(nul_unescaped("a\\"), None);
        // through the export: an unknown dialect whose name holds a NUL (the JSON escape of one) is quoted in the
        // refusal, which before 2026-12-23 was INTERNAL `an answer held a NUL character`
        let answer = dialect("{\"dialect\":\"Ora\\u0000cle\\\\\"}", "facts", "{}");
        let (head, escaped) = answer.split_at("ERR\nILLEGAL_ARGUMENT\nNUL_ESCAPED\n-\n".len());
        assert_eq!(head, "ERR\nILLEGAL_ARGUMENT\nNUL_ESCAPED\n-\n");
        assert!(escaped.starts_with("unknown dialect 'Ora\\0cle\\\\': "), "{escaped}");
        assert!(
            nul_unescaped(escaped)
                .expect("the escape's own text")
                .starts_with("unknown dialect 'Ora\0cle\\': ")
        );
        // an INTERNAL class's message too, its class named before it
        let internal = dialect_refusal(&lite_dialect::Refusal {
            class: "java.lang.InternalError",
            message: "x\0".to_owned(),
        });
        assert_eq!(
            fold(&Answer::Err(internal)),
            "ERR\nINTERNAL\nNUL_ESCAPED\n-\njava.lang.InternalError: x\\0"
        );
    }

    #[test]
    fn a_panic_on_the_worker_is_an_answer() {
        let _serial = serial();
        assert_eq!(on_big_stack(|| 7), Ok(7));
        assert_eq!(
            on_big_stack(|| -> i32 { panic!("on purpose") }),
            Err("on purpose".to_owned())
        );
        assert_eq!(
            on_big_stack(|| -> i32 { std::panic::panic_any(3) }),
            Err("a panic with no message".to_owned())
        );
        // the worker outlived the panics
        assert_eq!(on_big_stack(|| 8), Ok(8));
    }

    #[test]
    fn a_calling_thread_keeps_its_worker() {
        let _serial = serial();
        let here = on_big_stack(|| std::thread::current().id()).unwrap();
        assert_ne!(
            here,
            std::thread::current().id(),
            "the body ran on a worker, not the caller"
        );
        assert_eq!(
            on_big_stack(|| std::thread::current().id()),
            Ok(here),
            "the next call reuses it"
        );
        let elsewhere = std::thread::spawn(|| on_big_stack(|| std::thread::current().id()).unwrap())
            .join()
            .unwrap();
        assert_ne!(elsewhere, here, "another calling thread has a worker of its own");
    }

    #[test]
    fn the_model_door_hands_back_its_overlay_sections() {
        let _serial = serial();
        let source = "Class my::A { a: String[1]; }\n\n###Toy\nToy my::toys::T1;\n";
        let (start, end) = (source.find("Toy my").unwrap(), source.len());
        let text = format!("\"{}\"", source.replace('\n', "\\n"));
        let model = |dialect: &str, overlays: &str| {
            take(unsafe { lite_front_model(c(dialect).as_ptr(), c(overlays).as_ptr(), c(&text).as_ptr()) })
        };
        let lite = model("LEGEND_LITE", r#"[["Toy",false]]"#);
        let mut lines = lite.splitn(4, '\n');
        assert_eq!((lines.next(), lines.next()), (Some("OK"), Some("A")));
        // the class's records, then the section index; the toy grammar's elements go before element 1
        assert_eq!(lines.next(), Some(format!("[[\"Toy\",{start},{end},4,1,1]]").as_str()));
        assert!(lines.next().unwrap().starts_with('{'), "the records follow");
        // the engine's dialect knows no overlay: the walk refuses the section, having met no overlay before it
        let engine = model("LEGEND_ENGINE", "[]");
        assert!(engine.starts_with("OK\nE\n[]\n{"), "{engine}");
        assert!(engine.contains("is not a known section parser"), "{engine}");
        assert!(model("LEGEND_LITE", r#"[["Toy"]]"#).starts_with("ERR\n"));
    }

    #[test]
    fn the_model_door_hands_back_the_errors_after_the_first() {
        // the user's ruling 23 of 2026-11-10, built 2026-11-11: the first error as before, the rest a last key, sorted
        // by place
        let _serial = serial();
        let model = |source: &str| {
            let text = format!("\"{}\"", source.replace('\n', "\\n"));
            take(unsafe { lite_front_model(c("LEGEND_LITE").as_ptr(), c("[]").as_ptr(), c(&text).as_ptr()) })
        };
        let two = model("Class a::A\n{\n  x: String[1]\n}\nClass a::B\n{\n  y Integer[1];\n}\n");
        assert_eq!(
            two,
            "OK\nE\n[]\n{\"class\":\"com.legend.parser.ParseException\",\"message\":\"expected SEMI_COLON but found \
             BRACE_CLOSE ('}')\",\"line\":4,\"column\":1,\"rest\":[{\"class\":\"com.legend.parser.ParseException\",\
             \"message\":\"expected COLON but found VALID_STRING ('Integer')\",\"line\":7,\"column\":5}]}"
        );
        // one error: no rest key, the error's JSON as it always was
        let one = model("Class a::A\n{\n  x: String[1]\n}\n");
        assert!(one.ends_with("\"line\":4,\"column\":1}"), "{one}");
    }

    #[test]
    fn the_engine_doors_answer_json_errors_and_lone_surrogates() {
        let _serial = serial();
        let engine = |door: &str, spans: &str, text: &str| {
            let quoted = format!(
                "\"{}\"",
                text.replace('\\', "\\\\").replace('\n', "\\n").replace('"', "\\\"")
            );
            take(unsafe {
                lite_front_engine(
                    c(door).as_ptr(),
                    c(spans).as_ptr(),
                    c("[]").as_ptr(),
                    c(&quoted).as_ptr(),
                )
            })
        };
        assert_eq!(
            engine("lambdaJson", "false", "x|$x"),
            "OK\nA\n{\"_type\":\"lambda\",\"body\":[{\"_type\":\"var\",\"name\":\"x\"}],\"parameters\":[{\"_type\":\
             \"var\",\"name\":\"x\"}]}"
        );
        assert!(engine("lambdaJson", "true", "x|$x").contains("\"sourceInformation\":{"));
        let document = engine("document", "false", "Class a::B {}");
        assert!(
            document.starts_with("OK\nA\n{\"_type\":\"data\",\"elements\":[{\"_type\":\"class\""),
            "{document}"
        );
        assert!(!document.contains("sourceInformation"), "{document}");
        // a parse error, as lite_front writes it
        let error = engine("document", "true", "Class a::B {");
        assert!(
            error.starts_with("OK\nE\n{\"class\":\"com.legend.parser.ParseException\""),
            "{error}"
        );
        // the emitter's refusal of a model the parser accepts (the oracle's one: a graph-fetch argument it has no
        // rule for), a placed parse error since 2026-11-09 (ruling 4 of docs/rust-port/PHASE2.md section 6)
        let refused = engine("document", "false", "function f::g():Any[*]{#{a::B{c(f())}}#}");
        assert!(
            refused.starts_with("OK\nE\n{\"class\":\"com.legend.parser.ParseException\""),
            "{refused}"
        );
        // a lone surrogate in a string literal: the JSON crosses as a JSON string, its surrogate escaped
        let surrogate = engine("lambdaJson", "false", "|'a\\uD800b'");
        assert!(
            surrogate.starts_with("OK\nU\n\"{\\\"_type\\\":\\\"lambda\\\""),
            "{surrogate}"
        );
        assert!(surrogate.contains("a\\ud800b"), "{surrogate}");
        assert!(engine("document", "maybe", "Class a::B {}").starts_with("ERR\nINVALID_ARGUMENT"));
        assert!(engine("pmcd", "true", "Class a::B {}").starts_with("ERR\nINVALID_ARGUMENT"));
    }

    #[test]
    fn the_parity_probes_answer_through_the_front_door() {
        let _serial = serial();
        let front = |door: &str, dialect: &str, text: &str| {
            let quoted = format!(
                "\"{}\"",
                text.replace('\\', "\\\\").replace('\n', "\\n").replace('"', "\\\"")
            );
            take(unsafe { lite_front(c(door).as_ptr(), c(dialect).as_ptr(), c(&quoted).as_ptr()) })
        };
        assert_eq!(
            front(
                "sectionHeaders",
                "LEGEND_ENGINE",
                "Class a::A {}\n###Relational\nDatabase a::D ()\n"
            ),
            "OK\nA\n[[\"Relational\",28]]"
        );
        assert_eq!(front("sectionHeaders", "LEGEND_ENGINE", "Class a::A {}"), "OK\nA\n[]");
        assert_eq!(
            front("elementSites", "LEGEND_ENGINE", "Class a::A {}\nEnum a::E { X }"),
            "OK\nA\n2"
        );
        let refused = front("elementSites", "LEGEND_ENGINE", "Class a::A<T> {}");
        assert!(
            refused.starts_with("OK\nE\n{\"class\":\"com.legend.parser.ParseException\""),
            "{refused}"
        );
        assert_eq!(front("elementSites", "LEGEND_LITE", "Class a::A<T> {}"), "OK\nA\n1");
        let databases = front("databaseSites", "LEGEND_ENGINE", "###Relational\nDatabase a::D ( )");
        assert!(
            databases.starts_with("OK\nA\n[[\"a::D\",\"{\\\"_type\\\":\\\"relational\\\""),
            "{databases}"
        );
        assert_eq!(
            front(
                "declarationExtents",
                "LEGEND_PLATFORM",
                "Enum a::E { X }\nnative function a::n(): String[1];"
            ),
            "OK\nA\n[[\"Enum\",0,15],[\"native function\",16,50]]"
        );
        let unterminated = front(
            "declarationExtents",
            "LEGEND_PLATFORM",
            "native function a::n(): String[1]",
        );
        assert!(
            unterminated.starts_with("OK\nE\n{\"class\":\"java.lang.IllegalStateException\""),
            "{unterminated}"
        );
        let known = front("knownSections", "LEGEND_ENGINE", "");
        assert!(known.starts_with("OK\nA\n[\"Pure\","), "{known}");
        // 27 names: the walk's 25 and main e1ec68ff6f's ###Lakehouse and ###DataProduct (registered and lexed; the
        // walk refuses both under the swap, ruling 71)
        assert_eq!(known.matches(',').count(), 26, "{known}");
    }

    #[test]
    fn a_deep_tree_renders_when_called_from_a_small_stack() {
        let _serial = serial();
        // 2045 NOTs over a typed literal: the MIR at MirJson's depth limit (4096), far deeper than a 1 MB stack takes
        // in a debug build
        let typed = r#"{"_type":"typed","sqlType":{"_type":"scalar","name":"BOOLEAN"},"nullable":true}"#;
        let nots = 2045;
        let mut e = format!(r#"{{"_type":"boolLit","type":{typed},"value":true}}"#);
        for _ in 0..nots {
            e = format!(r#"{{"_type":"call","type":{typed},"fn":"NOT","args":[{e}]}}"#);
        }
        let args = format!(
            r#"{{"query":{{"_type":"select","projections":[{{"expr":{e},"alias":"x","out":null}}],"distinct":false,"from":{{"_type":"dual"}},"where":null,"groupBy":[],"having":null,"qualify":null,"orderBy":[],"limit":null,"offset":null,"outputs":[]}}}}"#
        );
        // the caller's thread has a JVM thread's default stack
        let answer = std::thread::Builder::new()
            .stack_size(1 << 20)
            .spawn(move || dialect(DUCKDB, "query.render", &args))
            .expect("a thread")
            .join()
            .expect("no panic");
        assert!(
            answer.starts_with("OK\n\"SELECT "),
            "{}",
            &answer[..answer.len().min(200)]
        );
        assert_eq!(answer.matches("NOT").count(), nots);
    }

    /// The answer limits lowered for a test, put back when this is dropped (a failed assertion too).
    struct Limits(String);

    fn limits(asked: &str) -> String {
        take(unsafe { lite_answer_limit(c(asked).as_ptr()) })
    }

    impl Limits {
        fn lowered(any: usize, wide: usize) -> Limits {
            let before = limits(&format!("{any},{wide}"));
            Limits(before.strip_prefix("OK\n").expect("the limits before").to_owned())
        }
    }

    impl Drop for Limits {
        fn drop(&mut self) {
            limits(&self.0);
        }
    }

    fn front(door: &str, text: &str) -> String {
        let quoted = format!(
            "\"{}\"",
            text.replace('\\', "\\\\").replace('"', "\\\"").replace('\n', "\\n")
        );
        take(unsafe { lite_front(c(door).as_ptr(), c("LEGEND_LITE").as_ptr(), c(&quoted).as_ptr()) })
    }

    fn model(text: &str) -> String {
        let quoted = format!("\"{}\"", text.replace('\n', "\\n"));
        take(unsafe { lite_front_model(c("LEGEND_LITE").as_ptr(), c("[]").as_ptr(), c(&quoted).as_ptr()) })
    }

    fn engine(door: &str, text: &str) -> String {
        let quoted = format!("\"{}\"", text.replace('\n', "\\n"));
        take(unsafe {
            lite_front_engine(
                c(door).as_ptr(),
                c("true").as_ptr(),
                c("[]").as_ptr(),
                c(&quoted).as_ptr(),
            )
        })
    }

    /// The `E` answer of an answer past `limit`: a ParseException at the text's start.
    fn too_large(limit: usize) -> String {
        format!(
            "{{\"class\":\"com.legend.parser.ParseException\",\"message\":\"answer too large: the text's answer is \
             more than the {limit} bytes its caller takes\",\"line\":1,\"column\":1}}"
        )
    }

    #[test]
    fn the_limits_are_the_jvms_and_only_lowered() {
        let _serial = serial();
        // Integer.MAX_VALUE - 8 bytes for any answer; under Integer.MAX_VALUE >> 1 for one with a char above U+00FF
        assert_eq!((ANSWER_MAX, WIDE_ANSWER_MAX), (2_147_483_639, 1_073_741_822));
        assert_eq!(limits(""), "OK\n2147483639,1073741822");
        {
            let _lowered = Limits::lowered(1000, 500);
            assert_eq!(limits(""), "OK\n1000,500");
        }
        assert_eq!(limits(""), "OK\n2147483639,1073741822");
        for no_limits in ["2147483640,1", "1,1073741823", "1", "a,b", "1,2,3", "-1,1"] {
            assert!(limits(no_limits).starts_with("ERR\nINVALID_ARGUMENT\n"), "{no_limits}");
        }
        assert_eq!(limits(""), "OK\n2147483639,1073741822");
    }

    #[test]
    fn an_answer_at_the_limit_answers_and_one_byte_past_it_is_the_doors_placed_refusal() {
        let _serial = serial();
        let chain = format!("1{}", "<1".repeat(2000));
        let function = format!("function a::f(): Any[*]\n{{\n{chain}\n}}");
        type Ask<'a> = (&'a str, Box<dyn Fn() -> String + 'a>, &'a str);
        let asks: Vec<Ask<'_>> = vec![
            ("spec", Box::new(|| front("spec", &chain)), "E\n"),
            ("lambda", Box::new(|| front("lambda", &chain)), "E\n"),
            ("block", Box::new(|| front("block", &chain)), "E\n"),
            ("sections", Box::new(|| front("sections", &function)), "E\n"),
            ("pmcd", Box::new(|| model(&function)), "E\n[]\n"),
            ("document", Box::new(|| engine("document", &function)), "E\n"),
            ("lambdaJson", Box::new(|| engine("lambdaJson", &chain)), "E\n"),
        ];
        for (door, ask, error_head) in &asks {
            let whole = ask();
            assert!(
                whole.starts_with("OK\nA\n"),
                "{door}: {}",
                &whole[..whole.len().min(120)]
            );
            let bytes = whole.len();
            {
                // the limit is on the folded answer's bytes: exactly at it, the same answer
                let _lowered = Limits::lowered(bytes, bytes);
                assert_eq!(ask(), whole, "{door} at the limit");
            }
            {
                let _lowered = Limits::lowered(bytes - 1, bytes - 1);
                assert_eq!(
                    ask(),
                    format!("OK\n{error_head}{}", too_large(bytes - 1)),
                    "{door} one byte past the limit"
                );
            }
            {
                // the wide limit is for an answer with a character above U+00FF: this one has none
                let _lowered = Limits::lowered(bytes, 1);
                assert_eq!(ask(), whole, "{door} past the wide limit, all of it Latin-1");
            }
        }
        assert_eq!(lite_unfreed(), 0);
    }

    #[test]
    fn the_wide_limit_is_for_an_answer_with_a_character_above_u00ff() {
        let _serial = serial();
        // U+00E9 is two bytes of UTF-8 and one of a Latin-1 Java String; U+20AC makes the String UTF-16; a character
        // past the BMP is two surrogates, which the record codec writes as escapes (ASCII) and the engine's JSON raw
        for (literal, wide_records, wide_json) in [
            ("'\u{e9}'", false, false),
            ("'\u{20ac}'", true, true),
            ("'\u{1F600}'", false, true),
        ] {
            let chain = format!("{literal}{}", "<1".repeat(500));
            for door in ["spec", "lambda", "block"] {
                let whole = front(door, &chain);
                assert!(whole.starts_with("OK\nA\n"), "{door} {literal}");
                let bytes = whole.len();
                let _lowered = Limits::lowered(bytes, bytes - 1);
                let asked = front(door, &chain);
                if wide_records {
                    assert!(
                        asked == format!("OK\nE\n{}", too_large(bytes - 1)),
                        "{door} {literal}: not refused"
                    );
                } else {
                    assert!(asked == whole, "{door} {literal}: not answered");
                }
            }
            let lambda = format!("|{chain}");
            let whole = engine("lambdaJson", &lambda);
            assert!(whole.starts_with("OK\nA\n"), "lambdaJson {literal}");
            let _lowered = Limits::lowered(whole.len(), whole.len() - 1);
            assert_eq!(
                engine("lambdaJson", &lambda).starts_with("OK\nE\n"),
                wide_json,
                "lambdaJson {literal}"
            );
        }
    }

    #[test]
    fn an_error_and_a_probe_past_the_limit_are_refused_too_and_another_exports_answer_at_the_boundary() {
        let _serial = serial();
        // a refusal's own text can pass the limit (its message quotes the text): the size's refusal takes its place
        let text = format!("1 + '{}", "x".repeat(4000));
        let refused = front("spec", &text);
        assert!(refused.starts_with("OK\nE\n"), "{}", &refused[..refused.len().min(120)]);
        {
            let _lowered = Limits::lowered(300, 300);
            let asked = front("spec", &format!("{}{}", "tokenA ".repeat(200), "'"));
            assert!(asked.len() <= 300, "{}", asked.len());
            assert_eq!(front("elementSites", "Class a::A {}\n"), "OK\nA\n1");
            let sites = front("sectionHeaders", &"###Pure\n".repeat(60));
            assert_eq!(sites, format!("OK\nE\n{}", too_large(300)));
            // an export that is no parser door has no text to place a refusal in: the boundary's own
            let echoed = take(unsafe { lite_echo(c(&"e".repeat(400)).as_ptr()) });
            assert_eq!(
                echoed,
                "ERR\nINVALID_ARGUMENT\n-\n-\nanswer too large: the call's answer is more than the 300 bytes its \
                 caller takes"
            );
            assert_eq!(take(unsafe { lite_echo(c(&"e".repeat(297)).as_ptr()) }).len(), 300);
        }
        assert_eq!(lite_unfreed(), 0);
    }
}
