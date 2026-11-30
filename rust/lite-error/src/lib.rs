// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! legend-lite's user-facing error taxonomy, ported from core's `com.legend.error` (the layer `error` of
//! tools/deps/core-layers.txt; docs/rust-port/PHASE3.md, slice 1b, 2026-11-12): is a failure the user's model or
//! query ([`CompileError`], with the [`Phase`] that rejected it), a feature not built ([`ErrorKind::NotImplemented`]),
//! or our bug (a panic, Java's `IllegalStateException`)?
//!
//! One record for the package's twelve classes (main's `RawSqlRefusal` the twelfth, 4dfbb5b76): the class is its
//! [`ErrorKind`], each kind's fixed phase as Java's constructors fix it. Messages are UTF-16 units, as Java's are. The phases are the code's nine (`PARSE` ..
//! `EXECUTE`, `RENDER` among them). `RENDER` is declared but never raised; it is kept, as Java declares it (the owner,
//! 2026-11-12: docs/rust-port/PHASE3_SHIM_DESIGN.md section 10 ruling 24).
//!
//! Since the merge of main at `8d6bc27c5` (ruling 48, 2026-11-30) an error may carry its RECORD, main's one error model
//! ([`catalog`]: [`ErrorRecord`], [`ErrorCode`], [`CompileKind`]): a compile error raised as a kind over its operands
//! has the kind's sentence for its message and keeps the record, as Java's `LegendCompileException.record()` does; an
//! error raised with a text of its own has none (Java's null). lite-error's [`ErrorKind`] names the package's classes
//! (Java's exception classes), not main's `com.legend.error.ErrorKind` (the run's kinds), which stays Java.

#![forbid(unsafe_code)]

use std::fmt;

pub mod catalog;

pub use catalog::{CompileKind, ErrorCode, ErrorRecord, Raised};

/// `LegendCompileException.Phase`, in declaration order.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Phase {
    Parse,
    Resolve,
    Normalize,
    Model,
    Type,
    Mapping,
    Lower,
    Render,
    Execute,
}

impl Phase {
    /// Java's `values()`.
    pub const VALUES: [Phase; 9] = [
        Phase::Parse,
        Phase::Resolve,
        Phase::Normalize,
        Phase::Model,
        Phase::Type,
        Phase::Mapping,
        Phase::Lower,
        Phase::Render,
        Phase::Execute,
    ];

    /// Java's `name()`.
    pub fn name(self) -> &'static str {
        match self {
            Phase::Parse => "PARSE",
            Phase::Resolve => "RESOLVE",
            Phase::Normalize => "NORMALIZE",
            Phase::Model => "MODEL",
            Phase::Type => "TYPE",
            Phase::Mapping => "MAPPING",
            Phase::Lower => "LOWER",
            Phase::Render => "RENDER",
            Phase::Execute => "EXECUTE",
        }
    }
}

/// The package's classes, by what each is.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum ErrorKind {
    /// `ModelException`: a semantic error in the user's model (phase NORMALIZE or MODEL, as the thrower says).
    Model,
    /// `MappingResolutionException` (MAPPING).
    MappingResolution,
    /// `ResolutionException` (RESOLVE).
    Resolution,
    /// `TypeInferenceException` (TYPE).
    TypeInference,
    /// `SchemaInvariantException`, a `TypeInferenceException` (TYPE).
    SchemaInvariant,
    /// `IslandSyntaxException` (PARSE).
    IslandSyntax,
    /// `NotImplementedException`: the input may be fine; the feature is not built. No phase.
    NotImplemented,
    /// `WalledBodyException`, a `NotImplementedException`. No phase.
    WalledBody,
    /// `RawSqlRefusal`, a `NotImplementedException`: a statement's own SQL text (an `executeInDb`'s read) refused by a
    /// product door and by the root's lowering (main's C4 final fix round, 2026-11-14). No phase.
    RawSqlRefusal,
    /// `AssertFailed`: a test body's assertion failed (no phase).
    AssertFailed,
    /// `DataError`: the data was wrong at execution (no phase).
    DataError,
}

impl ErrorKind {
    /// The Java class's binary name.
    pub fn java_class(self) -> &'static str {
        match self {
            ErrorKind::Model => "com.legend.error.ModelException",
            ErrorKind::MappingResolution => "com.legend.error.MappingResolutionException",
            ErrorKind::Resolution => "com.legend.error.ResolutionException",
            ErrorKind::TypeInference => "com.legend.error.TypeInferenceException",
            ErrorKind::SchemaInvariant => "com.legend.error.SchemaInvariantException",
            ErrorKind::IslandSyntax => "com.legend.error.IslandSyntaxException",
            ErrorKind::NotImplemented => "com.legend.error.NotImplementedException",
            ErrorKind::WalledBody => "com.legend.error.WalledBodyException",
            ErrorKind::RawSqlRefusal => "com.legend.error.RawSqlRefusal",
            ErrorKind::AssertFailed => "com.legend.error.AssertFailed",
            ErrorKind::DataError => "com.legend.error.DataError",
        }
    }

    /// Whether the class is a `LegendCompileException` (the user's input at fault, with a phase).
    pub fn is_compile_error(self) -> bool {
        !matches!(
            self,
            ErrorKind::NotImplemented
                | ErrorKind::WalledBody
                | ErrorKind::RawSqlRefusal
                | ErrorKind::AssertFailed
                | ErrorKind::DataError
        )
    }
}

/// An error of the package: its class, its phase (a `LegendCompileException`'s), its message (`None` for Java's null),
/// the FQN of the element it is about when the thrower knows it, an `AssertFailed`'s unjudged reason, and its record
/// (`LegendError.record()`: the error as data where its site raised a kind; `None` where it states its own text; boxed,
/// so an error stays small in a `Result`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CompileError {
    pub kind: ErrorKind,
    pub phase: Option<Phase>,
    pub message: Option<Vec<u16>>,
    pub element: Option<Vec<u16>>,
    pub unjudged_reason: Option<Vec<u16>>,
    pub record: Option<Box<ErrorRecord>>,
}

impl CompileError {
    /// `new ModelException(phase, message)` / `new ModelException(phase, message, elementFqn)`.
    pub fn model(phase: Phase, message: Vec<u16>, element: Option<Vec<u16>>) -> CompileError {
        CompileError {
            kind: ErrorKind::Model,
            phase: Some(phase),
            message: Some(message),
            element,
            unjudged_reason: None,
            record: None,
        }
    }

    /// `new ModelException(phase, kind, operands)` / `new ModelException(phase, kind, operands, elementFqn)`: an error
    /// of `kind` over `operands`, its message the kind's sentence, its record kept.
    pub fn model_kind(
        phase: Phase,
        kind: CompileKind,
        operands: Vec<Vec<u16>>,
        element: Option<Vec<u16>>,
    ) -> CompileError {
        CompileError::model_record(phase, ErrorRecord::of(kind, operands), element)
    }

    /// `new ModelException(phase, record, elementFqn)`: the error `record` states, its message the record's sentence.
    pub fn model_record(phase: Phase, record: ErrorRecord, element: Option<Vec<u16>>) -> CompileError {
        CompileError {
            kind: ErrorKind::Model,
            phase: Some(phase),
            message: Some(record.sentence()),
            element,
            unjudged_reason: None,
            record: Some(Box::new(record)),
        }
    }

    /// `ModelException.attributed(e, elementFqn)`: `e` (any compile error) as a `ModelException` about the element
    /// `element_fqn`, in `e`'s phase -- its record kept where it has one, else its message.
    pub fn attributed(e: CompileError, element_fqn: Vec<u16>) -> CompileError {
        let phase = e
            .phase
            .expect("ModelException.attributed takes a LegendCompileException, which has a phase");
        match e.record {
            Some(r) => CompileError::model_record(phase, *r, Some(element_fqn)),
            None => CompileError {
                kind: ErrorKind::Model,
                phase: Some(phase),
                message: e.message,
                element: Some(element_fqn),
                unjudged_reason: None,
                record: None,
            },
        }
    }

    /// `new MappingResolutionException(message[, elementFqn])` (MAPPING).
    pub fn mapping_resolution(message: Option<Vec<u16>>, element: Option<Vec<u16>>) -> CompileError {
        CompileError {
            kind: ErrorKind::MappingResolution,
            phase: Some(Phase::Mapping),
            message,
            element,
            unjudged_reason: None,
            record: None,
        }
    }

    /// `new ResolutionException(message)` (RESOLVE).
    pub fn resolution(message: Vec<u16>) -> CompileError {
        CompileError::of(ErrorKind::Resolution, Some(Phase::Resolve), message)
    }

    /// `new TypeInferenceException(message)` (TYPE).
    pub fn type_inference(message: Vec<u16>) -> CompileError {
        CompileError::of(ErrorKind::TypeInference, Some(Phase::Type), message)
    }

    /// `new TypeInferenceException(kind, operands)` (TYPE): its message the kind's sentence, its record kept.
    pub fn type_inference_kind(kind: CompileKind, operands: Vec<Vec<u16>>) -> CompileError {
        let record = ErrorRecord::of(kind, operands);
        CompileError {
            message: Some(record.sentence()),
            record: Some(Box::new(record)),
            ..CompileError::of(ErrorKind::TypeInference, Some(Phase::Type), Vec::new())
        }
    }

    /// `new SchemaInvariantException(message)` (TYPE).
    pub fn schema_invariant(message: Vec<u16>) -> CompileError {
        CompileError::of(ErrorKind::SchemaInvariant, Some(Phase::Type), message)
    }

    /// `new IslandSyntaxException(message)` (PARSE).
    pub fn island_syntax(message: Vec<u16>) -> CompileError {
        CompileError::of(ErrorKind::IslandSyntax, Some(Phase::Parse), message)
    }

    /// `new NotImplementedException(message)`.
    pub fn not_implemented(message: Vec<u16>) -> CompileError {
        CompileError::of(ErrorKind::NotImplemented, None, message)
    }

    /// `new WalledBodyException(message)`.
    pub fn walled_body(message: Vec<u16>) -> CompileError {
        CompileError::of(ErrorKind::WalledBody, None, message)
    }

    /// `new RawSqlRefusal(message)`.
    pub fn raw_sql_refusal(message: Vec<u16>) -> CompileError {
        CompileError::of(ErrorKind::RawSqlRefusal, None, message)
    }

    /// `new AssertFailed(message)`.
    pub fn assert_failed(message: Vec<u16>) -> CompileError {
        CompileError::of(ErrorKind::AssertFailed, None, message)
    }

    /// `AssertFailed.unjudged(reason, message)`.
    pub fn assert_unjudged(reason: Vec<u16>, message: Vec<u16>) -> CompileError {
        CompileError {
            unjudged_reason: Some(reason),
            ..CompileError::assert_failed(message)
        }
    }

    /// `new DataError(message)`.
    pub fn data_error(message: Vec<u16>) -> CompileError {
        CompileError::of(ErrorKind::DataError, None, message)
    }

    fn of(kind: ErrorKind, phase: Option<Phase>, message: Vec<u16>) -> CompileError {
        CompileError {
            kind,
            phase,
            message: Some(message),
            element: None,
            unjudged_reason: None,
            record: None,
        }
    }

    /// `LegendCompileException.kind()`: the record's code where it is a compile kind (a Rust record is never framed),
    /// else `None`.
    pub fn compile_kind(&self) -> Option<CompileKind> {
        match self.record.as_ref()?.code {
            ErrorCode::Compile(k) => Some(k),
        }
    }

    /// `LegendCompileException.operands()`: the kind's operands, empty where [`CompileError::compile_kind`] is `None`.
    pub fn operands(&self) -> &[Vec<u16>] {
        match &self.record {
            Some(r) if self.compile_kind().is_some() => &r.values,
            _ => &[],
        }
    }

    /// The message as Rust text (a lone surrogate as U+FFFD): for display, never for output.
    pub fn message_lossy(&self) -> String {
        self.message
            .as_ref()
            .map_or_else(|| "null".to_owned(), |m| String::from_utf16_lossy(m))
    }
}

impl fmt::Display for CompileError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}: {}", self.kind.java_class(), self.message_lossy())
    }
}

impl std::error::Error for CompileError {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_phases_are_the_codes_in_declaration_order() {
        let names: Vec<&str> = Phase::VALUES.iter().map(|p| p.name()).collect();
        assert_eq!(
            names,
            [
                "PARSE",
                "RESOLVE",
                "NORMALIZE",
                "MODEL",
                "TYPE",
                "MAPPING",
                "LOWER",
                "RENDER",
                "EXECUTE"
            ]
        );
    }

    #[test]
    fn each_kind_has_its_classes_phase() {
        assert_eq!(CompileError::resolution(vec![]).phase, Some(Phase::Resolve));
        assert_eq!(CompileError::schema_invariant(vec![]).phase, Some(Phase::Type));
        assert_eq!(CompileError::island_syntax(vec![]).phase, Some(Phase::Parse));
        assert_eq!(CompileError::mapping_resolution(None, None).phase, Some(Phase::Mapping));
        assert_eq!(CompileError::not_implemented(vec![]).phase, None);
        assert!(!ErrorKind::WalledBody.is_compile_error());
        assert_eq!(CompileError::raw_sql_refusal(vec![]).phase, None);
        assert!(!ErrorKind::RawSqlRefusal.is_compile_error());
        assert_eq!(ErrorKind::RawSqlRefusal.java_class(), "com.legend.error.RawSqlRefusal");
        assert!(ErrorKind::Model.is_compile_error());
        let a = CompileError::assert_unjudged(vec![u16::from(b'r')], vec![u16::from(b'm')]);
        assert_eq!(a.kind, ErrorKind::AssertFailed);
        assert_eq!(a.unjudged_reason, Some(vec![u16::from(b'r')]));
    }

    fn u(s: &str) -> Vec<u16> {
        s.encode_utf16().collect()
    }

    #[test]
    fn a_kind_raised_error_says_its_sentence_and_keeps_its_record() {
        let e = CompileError::model_kind(Phase::Model, CompileKind::Missing, vec![u("profile"), u("a::P")], None);
        assert_eq!(e.message, Some(u("Can't find profile 'a::P'")));
        assert_eq!(e.compile_kind(), Some(CompileKind::Missing));
        assert_eq!(e.operands(), &[u("profile"), u("a::P")]);
        let t = CompileError::type_inference_kind(CompileKind::Missing, vec![u("database"), u("a::D")]);
        assert_eq!((t.kind, t.phase), (ErrorKind::TypeInference, Some(Phase::Type)));
        assert_eq!(t.message, Some(u("Can't find database 'a::D'")));
        // a text of its own: no record, no kind, no operands
        let plain = CompileError::model(Phase::Normalize, u("m"), None);
        assert_eq!((plain.compile_kind(), plain.record), (None, None));
    }

    #[test]
    fn attributed_keeps_the_record_or_the_message() {
        let e = CompileError::model_kind(Phase::Mapping, CompileKind::DuplicateElement, vec![u("a::B")], None);
        let a = CompileError::attributed(e.clone(), u("a::M"));
        assert_eq!(
            (a.kind, a.phase, a.element.clone()),
            (ErrorKind::Model, Some(Phase::Mapping), Some(u("a::M")))
        );
        assert_eq!((a.message, a.record), (e.message, e.record));
        let r = CompileError::attributed(CompileError::resolution(u("r")), u("a::M"));
        assert_eq!(
            (r.kind, r.phase, r.message, r.record),
            (ErrorKind::Model, Some(Phase::Resolve), Some(u("r")), None)
        );
    }
}
