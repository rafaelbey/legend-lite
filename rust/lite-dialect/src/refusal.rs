// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! A Java exception as a value (docs/rust-port/TRIAGE.md A2): every `throw` of the renderers is a `Refusal`, carrying
//! the class Java threw and its exact message -- the dump records `{"throws": <class>, "message": <text>}`, and the
//! JVM shim rethrows a `DialectCapability` refusal as one (docs/rust-port/PHASE1.md §3).

use lite_sql::{SqlExpr, SqlFn};

/// A refusal to render: the Java exception the renderer would have thrown.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Refusal {
    /// The Java class's binary name (`com.legend.sql.DialectCapability`: in `com.legend.sql` since `main`'s
    /// 2026-11-09, merged 2026-11-10; `com.legend.sql.dialect` until then).
    pub class: &'static str,
    /// The exception's message, as Java built it.
    pub message: String,
}

impl Refusal {
    /// A renderer capability wall (Java's `DialectCapability`, an `IllegalStateException`).
    pub const DIALECT_CAPABILITY: &'static str = "com.legend.sql.DialectCapability";
    pub const ILLEGAL_STATE: &'static str = "java.lang.IllegalStateException";
    pub const ILLEGAL_ARGUMENT: &'static str = "java.lang.IllegalArgumentException";
    pub const NULL_POINTER: &'static str = "java.lang.NullPointerException";
    pub const INDEX_OUT_OF_BOUNDS: &'static str = "java.lang.IndexOutOfBoundsException";
    pub const CLASS_CAST: &'static str = "java.lang.ClassCastException";
    pub const NUMBER_FORMAT: &'static str = "java.lang.NumberFormatException";
    pub const UNSUPPORTED_OPERATION: &'static str = "java.lang.UnsupportedOperationException";
    pub const NOT_IMPLEMENTED: &'static str = "com.legend.error.NotImplementedException";
    /// A stack that overflowed (an `Error`): Java's own unbounded recursion, refused here before the stack ends.
    pub const STACK_OVERFLOW: &'static str = "java.lang.StackOverflowError";
    pub const STRING_INDEX_OUT_OF_BOUNDS: &'static str = "java.lang.StringIndexOutOfBoundsException";
    pub const ARITHMETIC: &'static str = "java.lang.ArithmeticException";
    pub const NO_SUCH_ELEMENT: &'static str = "java.util.NoSuchElementException";
    /// Main's Java out of what it can hold (an `Error`): a SQL text past a `StringBuilder`'s limit
    /// (`writer::JAVA_TEXT_MAX_LATIN1`), a carrier rewrite whose text could not fit one (`carrier`'s `literal_pick`).
    pub const OUT_OF_MEMORY: &'static str = "java.lang.OutOfMemoryError";

    /// The seam's kinds (`SEAM.md`, "Refusals"): each Java class the JVM rethrows by kind, by its exact class -- a
    /// subclass not listed is `INTERNAL` like any other, never its parent's kind. Every class the dialects' code
    /// throws has a kind (stage S, S2: an `INTERNAL` answer of the C boundary is a panic and nothing else).
    pub const KINDS: &'static [(&'static str, &'static str)] = &[
        (Refusal::DIALECT_CAPABILITY, "DIALECT_CAPABILITY"),
        (Refusal::ILLEGAL_STATE, "ILLEGAL_STATE"),
        (Refusal::ILLEGAL_ARGUMENT, "ILLEGAL_ARGUMENT"),
        (Refusal::UNSUPPORTED_OPERATION, "UNSUPPORTED_OPERATION"),
        (Refusal::NOT_IMPLEMENTED, "NOT_IMPLEMENTED"),
        (Refusal::NULL_POINTER, "NULL_POINTER"),
        (Refusal::CLASS_CAST, "CLASS_CAST"),
        (Refusal::INDEX_OUT_OF_BOUNDS, "INDEX_OUT_OF_BOUNDS"),
        (Refusal::NUMBER_FORMAT, "NUMBER_FORMAT"),
        (Refusal::STACK_OVERFLOW, "STACK_OVERFLOW"),
        (Refusal::STRING_INDEX_OUT_OF_BOUNDS, "STRING_INDEX_OUT_OF_BOUNDS"),
        (Refusal::ARITHMETIC, "ARITHMETIC"),
        (Refusal::NO_SUCH_ELEMENT, "NO_SUCH_ELEMENT"),
        (Refusal::OUT_OF_MEMORY, "OUT_OF_MEMORY"),
    ];

    /// The kind every other class is answered as, its class named in the message ([`Refusal::seam_message`]).
    pub const INTERNAL: &'static str = "INTERNAL";

    /// The refusal's kind at the seam: its class's, by [`Refusal::KINDS`], else `INTERNAL`.
    pub fn kind(&self) -> &'static str {
        Refusal::KINDS
            .iter()
            .find(|(class, _)| *class == self.class)
            .map_or(Refusal::INTERNAL, |(_, kind)| kind)
    }

    /// The refusal's message at the seam: Java's message, prefixed `<class>: ` when its kind is `INTERNAL` (the kind
    /// alone would not say which exception it was).
    pub fn seam_message(&self) -> String {
        if self.kind() == Refusal::INTERNAL {
            format!("{}: {}", self.class, self.message)
        } else {
            self.message.clone()
        }
    }

    /// Java's `new DialectCapability(message)`.
    pub fn capability(message: impl Into<String>) -> Refusal {
        Refusal {
            class: Refusal::DIALECT_CAPABILITY,
            message: message.into(),
        }
    }

    /// Main's `java.lang.OutOfMemoryError`, with this side's own words (main's are the JDK's, of the allocation
    /// that failed).
    pub fn out_of_memory(message: impl Into<String>) -> Refusal {
        Refusal {
            class: Refusal::OUT_OF_MEMORY,
            message: message.into(),
        }
    }

    /// Java's `new IllegalStateException(message)`.
    pub fn illegal_state(message: impl Into<String>) -> Refusal {
        Refusal {
            class: Refusal::ILLEGAL_STATE,
            message: message.into(),
        }
    }

    /// Java's `new IllegalArgumentException(message)`.
    pub fn illegal_argument(message: impl Into<String>) -> Refusal {
        Refusal {
            class: Refusal::ILLEGAL_ARGUMENT,
            message: message.into(),
        }
    }

    /// Java's `Objects.requireNonNull(x, message)` failing.
    pub fn null_pointer(message: impl Into<String>) -> Refusal {
        Refusal {
            class: Refusal::NULL_POINTER,
            message: message.into(),
        }
    }

    /// A cast Java's code makes without a check (`(SqlExpr.StringLit) e`) failing: the message names the classes
    /// by their simple names only (the JVM's spells the binary names and the module).
    pub fn class_cast(got: &str, wanted: &str) -> Refusal {
        Refusal {
            class: Refusal::CLASS_CAST,
            message: format!(
                "class com.legend.sql.SqlExpr${got} cannot be cast to class com.legend.sql.SqlExpr${wanted}"
            ),
        }
    }

    /// Whether Java's `catch (DialectCapability e)` catches it.
    pub fn is_capability(&self) -> bool {
        self.class == Refusal::DIALECT_CAPABILITY
    }
}

impl std::fmt::Display for Refusal {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}: {}", self.class, self.message)
    }
}

impl std::error::Error for Refusal {}

/// `a.get(i)`: Java's list read, refused past the end as `ArrayList.get` (and `Objects.checkIndex`) word it.
pub fn arg(a: &[SqlExpr], i: usize) -> Result<&SqlExpr, Refusal> {
    a.get(i).ok_or_else(|| Refusal {
        class: Refusal::INDEX_OUT_OF_BOUNDS,
        message: format!("Index {i} out of bounds for length {}", a.len()),
    })
}

/// `a.subList(from, a.size())`, refused as `subList` words a start past the end: `subListRangeCheck`'s
/// IllegalArgumentException "fromIndex(1) > toIndex(0)" (an immutable list's and an ArrayList's alike; main's answers
/// at `8d6bc27c5`, a CONCAT_WS of no argument).
pub fn tail(a: &[SqlExpr], from: usize) -> Result<&[SqlExpr], Refusal> {
    if from > a.len() {
        return Err(Refusal {
            class: Refusal::ILLEGAL_ARGUMENT,
            message: format!("fromIndex({from}) > toIndex({})", a.len()),
        });
    }
    Ok(&a[from..])
}

/// LEFT FOR THE PASSES (stage R, step R3): `what` of main's at `e1ec68ff6f` that the MIR carries to the renderer and
/// no dialect writes yet -- refused BY NAME, loudly, in the resync's wording for what is not replayed (the census
/// reads it as a temporary), where the reader refused it before. Each use is one arm the dialects' replay removes.
pub fn not_replayed(what: &str) -> Refusal {
    Refusal::illegal_argument(lite_sql::swap_refusal::not_replayed(what).0)
}

/// A raise whose operands are among texts (main's `SqlExpr.RaiseText.among` at `e1ec68ff6f`): what the statement
/// then sends is main's `sent(site)` -- behind the site's token, the place of each such operand -- and the site
/// holds `among`; the base renderer does not write it yet ([`not_replayed`]: `raiseText.among`).
pub fn among_not_written(among: &std::collections::BTreeMap<i32, Vec<String>>) -> Result<(), Refusal> {
    if among.is_empty() {
        Ok(())
    } else {
        Err(not_replayed("raiseText.among"))
    }
}

/// `JSON_DATE_TIME` (main at `e1ec68ff6f`) reaching a dialect's `call`: main's base renderer expands every such call
/// before any other pass (`dialect.JsonDateTime`, new at the tip), so main's own arm there is `expandedFirst`; that
/// pass is not in this library yet ([`not_replayed`]). The pass's replay makes this `ansi::expanded_first`.
pub fn json_date_time_not_expanded() -> Refusal {
    not_replayed("SqlFn.JSON_DATE_TIME (the base renderer's pass dialect.JsonDateTime)")
}

/// A raise of a kind that counts (main's `RaiseKind.counts` at `e1ec68ff6f`: a file's row, the files' rows, a
/// snapshot's size -- a landing's kinds): what the statement then sends is main's `sent(site)`, each count behind the
/// site's token; the base renderer does not write it yet ([`not_replayed`]).
pub fn counts_not_written(kind: lite_sql::RaiseKind, operands: usize) -> Result<(), Refusal> {
    if kind.counts(operands) == 0 {
        Ok(())
    } else {
        Err(not_replayed(&format!("RaiseKind.{kind}'s counts (sent(site))")))
    }
}

/// The refusal of a function main added at `8d6bc27c5` (merged 2026-11-30) that the Rust dialects do not write yet:
/// each dialect's replay of main's own arm removes the refusal (helper sql's markers, `STAGE-B-REPLAY`).
pub fn not_yet_replayed(f: SqlFn) -> Refusal {
    Refusal::capability(format!("{f} is not yet replayed into the Rust dialects (stage B)"))
}
