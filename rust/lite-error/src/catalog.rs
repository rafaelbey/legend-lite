// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The one error catalog, as data (main's stage B BE, the one error model, 2026-11-21; ported 2026-11-30 under the
//! owner's ruling 48, "the error catalog: Rust follows main's"): `com.legend.error.ErrorCode`, `CompileKind` and
//! `ErrorRecord` of main at `8d6bc27c5`, one Rust type per Java one, each kind's code, operands and sentence byte for
//! byte.
//!
//! What stays Java (ruling 48): `ErrorKind` (the run's kinds; lite-error's own [`crate::ErrorKind`] is the package's
//! classes, an older name) and `AssertKind`; and `FrameKind`, which only the typer (G) and the test judges frame an
//! error with -- nothing D, E or F raises passes through a frame, so a Rust record holds none (the oracle tools print
//! a Java record's frames and position, so one that had any would differ).
//!
//! Values are UTF-16 units, as Java's strings are; a sentence substitutes them unit for unit, so a lone surrogate in a
//! name survives. The kinds are main's 27, then the port's own block (Java's CompileKind holds the same, marked and
//! dated: the coordinator's condition 3 under ruling 48, 2026-11-30).

use std::fmt;

/// `CompileKind.Raised`: where upstream raises a kind -- when the program compiles, or when the expression runs.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Raised {
    Compiling,
    Running,
}

macro_rules! compile_kinds {
    ($($(#[$doc:meta])* $kind:ident = $name:literal, $template:expr, $raised:ident;)*) => {
        /// `com.legend.error.CompileKind`: the kind of a compile error, and its sentence -- a format over its operands,
        /// positional (`%1$s`, ...), upstream's words wherever upstream has one (the one catalog, the user's ruling of
        /// 2026-11-21). In Java's declaration order.
        #[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
        pub enum CompileKind {
            $($(#[$doc])* $kind,)*
        }

        impl CompileKind {
            /// Java's `values()`, in declaration order.
            pub const VALUES: &'static [CompileKind] = &[$(CompileKind::$kind,)*];

            /// Java's `name()`.
            pub fn name(self) -> &'static str {
                match self {
                    $(CompileKind::$kind => $name,)*
                }
            }

            /// The kind's sentence as Java declares it: a format over the operands.
            pub fn template(self) -> &'static str {
                match self {
                    $(CompileKind::$kind => $template,)*
                }
            }

            /// Where upstream raises the kind (`CompileKind.raised`).
            pub fn raised(self) -> Raised {
                match self {
                    $(CompileKind::$kind => Raised::$raised,)*
                }
            }
        }
    };
}

compile_kinds! {
    /// An element the text names that the model does not have: its kind's noun and its name.
    Missing = "MISSING", "Can't find %1$s '%2$s'", Compiling;
    /// A profile the text names that the model does not have.
    MissingProfile = "MISSING_PROFILE", "Can't find the profile '%1$s'", Compiling;
    /// A stereotype or a tag a profile does not define: the member's noun, its name, the profile.
    MissingProfileMember = "MISSING_PROFILE_MEMBER", "Can't find %1$s '%2$s' in profile '%3$s'", Compiling;
    /// A class mapping a union names that its mapping does not have: the set id, the mapping.
    MissingClassMapping = "MISSING_CLASS_MAPPING", "Can't find class mapping '%1$s' in mapping '%2$s'", Compiling;
    /// A class mapping whose properties read several tables and names none as its main one: the class's name, the
    /// tables.
    MainTableUnnamed = "MAIN_TABLE_UNNAMED",
        "Can't find the main table for class '%1$s'. Please specify a main table using the ~mainTable directive.",
        Compiling;
    /// A class mapping whose properties read tables of several databases: the class's name, the databases.
    MainTableDatabasesInconsistent = "MAIN_TABLE_DATABASES_INCONSISTENT",
        "Can't find the main table for class '%1$s'. Inconsistent database definitions for the mapping", Compiling;
    /// A class extending a type that is not a class: the class's name, the supertype.
    InvalidSupertype = "INVALID_SUPERTYPE", "Invalid supertype: '%1$s' cannot extend '%2$s' as it is not a class.",
        Compiling;
    /// A generic type given another number of arguments than it declares: the arguments' kind, the number given, the
    /// type as declared.
    TypeArgumentsCount = "TYPE_ARGUMENTS_COUNT", "Wrong %1$s arguments count (%2$s) for type: %3$s", Compiling;
    /// A type given another number of type variables than it declares: the number given, the type as declared.
    TypeVariablesCount = "TYPE_VARIABLES_COUNT", "Wrong type variables count (%1$s) for type: %2$s", Compiling;
    /// A row's cell read at an offset the row does not have: the offset, the row's size (legend-pure, at run).
    ElementAtOffset = "ELEMENT_AT_OFFSET",
        "The system is trying to get an element at offset %1$s where the collection is of size %2$s", Running;
    /// A window frame whose literal start is after its end.
    WindowFrameInverted = "WINDOW_FRAME_INVERTED",
        "Invalid window frame boundary - lower bound of window frame cannot be greater than the upper bound!", Running;
    /// A window frame whose computed bounds, read by how they are written, start after they end (register S170):
    /// lite's own refusal.
    WindowFrameComputedInverted = "WINDOW_FRAME_COMPUTED_INVERTED",
        concat!(
            "Invalid window frame boundary - a computed bound's direction is read from how it",
            " is written (-(n) is n before the current row, any other n after it), and this frame then starts after",
            " where it ends: write the bound before the current row as -(n) (docs/SEMANTICS_REGISTER.md S170)"
        ),
        Compiling;
    /// A relation column, or a value cast to a class, of a type the relation runtime does not hold: the type.
    TypeNotSupportedYet = "TYPE_NOT_SUPPORTED_YET", "The type %1$s is not supported yet!", Running;
    /// A sub-day unit for `timeBucket` of a StrictDate.
    StrictDateBucketUnit = "STRICT_DATE_BUCKET_UNIT",
        "Unsupported duration unit for StrictDate. Units can only be: [YEARS, DAYS, MONTHS, WEEKS]", Running;
    /// A class mapping id two sets of a mapping's include closure share: the first such id, the mapping.
    DuplicateClassMappingIds = "DUPLICATE_CLASS_MAPPING_IDS",
        "Duplicated class mappings found with ID '%1$s' in mapping '%2$s'", Compiling;
    /// A mapping that lists one include twice: the include as written, the mapping.
    DuplicateMappingInclude = "DUPLICATE_MAPPING_INCLUDE", "Duplicated mapping include '%1$s' in mapping '%2$s'",
        Compiling;
    /// A store the text names that the model does not have.
    MissingStore = "MISSING_STORE", "The store '%1$s' can't be found.", Compiling;
    /// An element name the model defines more than once.
    DuplicateElement = "DUPLICATE_ELEMENT", "Duplicated element '%1$s'", Compiling;
    /// A class declaring one stored property twice: the class's name, the property.
    DuplicateProperty = "DUPLICATE_PROPERTY", "Property conflict on class %1$s: property '%2$s' defined more than once",
        Compiling;
    /// A default value on an optional property: the property.
    DefaultOnOptional = "DEFAULT_ON_OPTIONAL",
        "Default values are supported only for mandatory fields, and property '%1$s' is optional.", Compiling;
    /// An enumeration declaring a value twice: the enumeration's path, its duplicated values sorted and joined by ", ".
    DuplicateEnumValue = "DUPLICATE_ENUM_VALUE", "Enumeration %1$s has duplicate values: %2$s", Compiling;
    /// A database condition's column its table or view does not have: the column, the relation's name.
    MissingStoreColumn = "MISSING_STORE_COLUMN", "The column '%1$s' can't be found in the table '%2$s'", Compiling;
    /// A database condition's table the database does not have: the table, its schema, the database's name.
    MissingStoreTable = "MISSING_STORE_TABLE",
        "The table '%1$s' can't be found in the schema '%2$s' in the database '%3$s'", Compiling;
    /// A database condition's schema the database and its includes do not declare: the schema, the database's name.
    MissingStoreSchema = "MISSING_STORE_SCHEMA", "The schema '%1$s' can't be found in the database '%2$s'", Compiling;
    /// A Data element's table of no rows, not even a header: the element, the table (lite's own words).
    DataTableEmpty = "DATA_TABLE_EMPTY", "the Data element %1$s fills %2$s with no rows, not even a header", Compiling;
    /// A Data element's table no Database of the model declares: the element, the table (lite's own words).
    DataTableUndeclared = "DATA_TABLE_UNDECLARED", "the Data element %1$s fills %2$s, which no Database of the model declares",
        Compiling;
    /// A Data element's table more than one Database declares: the element, the table, the Databases (lite's own).
    DataTableDeclaredTwice = "DATA_TABLE_DECLARED_TWICE",
        "the Data element %1$s fills %2$s, which more than one Database declares %3$s", Compiling;

    // ---- THE PORT'S OWN KINDS (2026-11-30: the coordinator's condition 3 under the owner's ruling 48; register row
    // S1105): Java's CompileKind's marked block, mirrored -- refusals the port raises in legend-engine's words where
    // main raises none, each its site's literal until the merge of main at 8d6bc27c5, its bytes unchanged. ----

    /// A table a view's join or filter names that the view's schema does not have: the table, its schema, the
    /// database's own name (lite-names' view signatures, register S1376).
    MissingTable = "MISSING_TABLE", "Can't find table '%1$s' in schema '%2$s' and database '%3$s'", Compiling;
    /// A schema a view's join or filter names that the database and its includes do not declare: the schema, the
    /// database's own name (lite-names' view signatures, register S1376).
    MissingSchema = "MISSING_SCHEMA", "Can't find schema '%1$s' in database '%2$s'", Compiling;
    /// A join a view or a mapping names that its database does not have: the join, the database's own name
    /// (lite-normalizer's mapping validation, register S1376).
    MissingJoin = "MISSING_JOIN", "Can't find join '%1$s' in database '%2$s'", Compiling;
    /// A property mapping's join chain whose hop does not depart from the table it is at: the join, the table
    /// (lite-normalizer's mapping validation, ruling 37 (b)).
    JoinMissesSourceTable = "JOIN_MISSES_SOURCE_TABLE",
        "Mapping error: the join %1$s does not contain the source table %2$s", Compiling;
    /// A ModelJoin body's or an XStore line's property its receiver's class does not have: the property, the class
    /// (lite-normalizer's mapping validation).
    MissingPropertyInClass = "MISSING_PROPERTY_IN_CLASS", "Can't find property '%1$s' in class '%2$s'", Compiling;
    /// An M2M property binding of a property the class does not have: the property, the class and its
    /// generalizations by simple name, nearest first, then `Any`, joined by ", " (register S1389).
    MissingPropertyInHierarchy = "MISSING_PROPERTY_IN_HIERARCHY", "Can't find property '%1$s' in [%2$s]", Compiling;
    /// An M2M class-typed property's set id no set of the closure answers to: the id (register S1395).
    MissingClassMappingId = "MISSING_CLASS_MAPPING_ID", "Can't find class mapping '%1$s'", Compiling;
    /// An enumeration mapping's value its enumeration does not declare: the value, the enumeration's path.
    MissingEnumValue = "MISSING_ENUM_VALUE", "Can't find enum value '%1$s' in enumeration '%2$s'", Compiling;
    /// A relational set reading no table and extending none: the set's id as written, `null` for an unlabelled one
    /// (register S1097).
    MainTableUninferred = "MAIN_TABLE_UNINFERRED",
        "Can't find the main table for class '%1$s'. Please specify a main table using the ~mainTable directive.",
        Compiling;
    /// A call no overload takes: the call with its arguments' types, then the candidates' sections (the typer's,
    /// Java's alone until G is ported; register S1007).
    NoMatchingFunction = "NO_MATCHING_FUNCTION", "Can't find a match for function '%1$s'.\n%2$s", Compiling;
}

/// A format's piece: text, or the operand at a 0-based index.
enum Piece<'a> {
    Text(&'a str),
    Operand(usize),
}

/// A template's pieces: `%n$s` is operand n (1-based); any other `%` is no format of the catalog's, refused as Java's
/// `String.format` refuses it (a catalog bug, never a user's input).
fn pieces(template: &str) -> Vec<Piece<'_>> {
    let mut out = Vec::new();
    let mut rest = template;
    while let Some(at) = rest.find('%') {
        if at > 0 {
            out.push(Piece::Text(&rest[..at]));
        }
        let after = &rest[at + 1..];
        let digits = after.bytes().take_while(u8::is_ascii_digit).count();
        let n: usize = after[..digits]
            .parse()
            .ok()
            .filter(|&n| n > 0 && after[digits..].starts_with("$s"))
            .unwrap_or_else(|| {
                panic!("UnknownFormatConversionException: a catalog sentence's '%' at {at} of {template:?}")
            });
        out.push(Piece::Operand(n - 1));
        rest = &after[digits + 2..];
    }
    if !rest.is_empty() {
        out.push(Piece::Text(rest));
    }
    out
}

impl CompileKind {
    /// `ErrorCode.family()`: `compile`.
    pub fn family(self) -> &'static str {
        "compile"
    }

    /// `ErrorCode.qualified()`: the family, a dot, the name.
    pub fn qualified(self) -> String {
        format!("{}.{}", self.family(), self.name())
    }

    /// `CompileKind.atRun()`: whether upstream raises the kind when the expression runs.
    pub fn at_run(self) -> bool {
        self.raised() == Raised::Running
    }

    /// `CompileKind.arity()`: the number of values the sentence names, its highest `%n$s`.
    pub fn arity(self) -> usize {
        pieces(self.template())
            .iter()
            .filter_map(|p| match p {
                Piece::Operand(i) => Some(i + 1),
                Piece::Text(_) => None,
            })
            .max()
            .unwrap_or(0)
    }

    /// `CompileKind.sentence(operands)`: `String.format(Locale.ROOT, sentence, operands)` -- each `%n$s` the n-th
    /// operand, extra operands unread. Fewer operands than the sentence names is Java's
    /// `MissingFormatArgumentException`, a raise site's bug: a panic here.
    pub fn sentence(self, operands: &[Vec<u16>]) -> Vec<u16> {
        let mut out = Vec::new();
        for p in pieces(self.template()) {
            match p {
                Piece::Text(t) => out.extend(t.encode_utf16()),
                Piece::Operand(i) => match operands.get(i) {
                    Some(v) => out.extend_from_slice(v),
                    None => panic!(
                        "MissingFormatArgumentException: Format specifier '%{}$s' ({} of {} operands)",
                        i + 1,
                        self.name(),
                        operands.len()
                    ),
                },
            }
        }
        out
    }
}

/// `com.legend.error.ErrorCode`: an error's code, in the one space every error lite raises is named in. Of its four
/// families Rust holds the one D, E and F raise, `compile` (ruling 48: ErrorKind and AssertKind stay Java; FrameKind
/// with them, see the module's head).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum ErrorCode {
    Compile(CompileKind),
}

impl ErrorCode {
    /// `name()`: the code's name within its family.
    pub fn name(self) -> &'static str {
        match self {
            ErrorCode::Compile(k) => k.name(),
        }
    }

    /// `family()`.
    pub fn family(self) -> &'static str {
        match self {
            ErrorCode::Compile(k) => k.family(),
        }
    }

    /// `qualified()`: the code's name in JSON, its family, a dot, its name.
    pub fn qualified(self) -> String {
        format!("{}.{}", self.family(), self.name())
    }

    /// `sentence(values)`: lite's sentence of the code over `values`.
    pub fn sentence(self, values: &[Vec<u16>]) -> Vec<u16> {
        match self {
            ErrorCode::Compile(k) => k.sentence(values),
        }
    }

    /// `ErrorCode.named(qualified)`: the code `qualified` names, of the families Rust holds; `None` for any other (Java
    /// refuses a name no code has by name, `IllegalArgumentException`).
    pub fn named(qualified: &str) -> Option<ErrorCode> {
        CompileKind::VALUES
            .iter()
            .find(|k| k.qualified() == qualified)
            .map(|&k| ErrorCode::Compile(k))
    }
}

impl From<CompileKind> for ErrorCode {
    fn from(k: CompileKind) -> ErrorCode {
        ErrorCode::Compile(k)
    }
}

impl fmt::Display for ErrorCode {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.qualified())
    }
}

/// `com.legend.error.ErrorRecord`: an error as data -- its code, the values it is about (each as Pure spells it), the
/// driver's `[line:col]` where it has one. No field holds prose: lite's sentence is [`ErrorRecord::sentence`]. Java's
/// fourth field, the frames, is always empty here (the module's head).
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct ErrorRecord {
    pub code: ErrorCode,
    pub values: Vec<Vec<u16>>,
    pub position: Option<Vec<u16>>,
}

impl ErrorRecord {
    /// `ErrorRecord.of(code, values)`: at no position, in no frame.
    pub fn of(code: impl Into<ErrorCode>, values: Vec<Vec<u16>>) -> ErrorRecord {
        ErrorRecord {
            code: code.into(),
            values,
            position: None,
        }
    }

    /// `sentence()`: the code's sentence over the values, after the position where there is one.
    pub fn sentence(&self) -> Vec<u16> {
        let own = self.code.sentence(&self.values);
        match &self.position {
            None => own,
            Some(p) => {
                let mut out = p.clone();
                out.push(u16::from(b' '));
                out.extend(own);
                out
            }
        }
    }

    /// `placed(where)`: this error at the driver's `[line:col]`.
    pub fn placed(&self, at: Vec<u16>) -> ErrorRecord {
        ErrorRecord {
            position: Some(at),
            ..self.clone()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn u(s: &str) -> Vec<u16> {
        s.encode_utf16().collect()
    }

    #[test]
    fn every_template_is_a_format_of_operands() {
        for k in CompileKind::VALUES {
            let n = k.arity();
            let operands: Vec<Vec<u16>> = (1..=n).map(|i| u(&format!("<{i}>"))).collect();
            let s = String::from_utf16(&k.sentence(&operands)).expect("utf-16");
            assert!(!s.contains('%'), "{}: {s}", k.name());
            for i in 1..=n {
                assert!(s.contains(&format!("<{i}>")), "{} names operand {i}", k.name());
            }
        }
    }

    #[test]
    fn a_sentence_is_the_format_over_its_operands() {
        assert_eq!(
            CompileKind::Missing.sentence(&[u("type"), u("a::B")]),
            u("Can't find type 'a::B'")
        );
        assert_eq!(CompileKind::MissingProfileMember.arity(), 3);
        assert_eq!(CompileKind::WindowFrameInverted.arity(), 0);
        assert!(CompileKind::ElementAtOffset.at_run());
        assert!(!CompileKind::Missing.at_run());
        // extra operands are facts the sentence does not print
        assert_eq!(
            CompileKind::DuplicateElement.sentence(&[u("a::B"), u("unread")]),
            u("Duplicated element 'a::B'")
        );
        // a lone surrogate survives
        let lone = vec![0xD800];
        let s = CompileKind::Missing.sentence(&[u("type"), lone]);
        assert_eq!(s[s.len() - 2], 0xD800);
    }

    #[test]
    #[should_panic(expected = "MissingFormatArgumentException")]
    fn too_few_operands_is_javas_missing_format_argument() {
        CompileKind::MissingStoreTable.sentence(&[u("t"), u("s")]);
    }

    #[test]
    fn a_code_is_named_by_its_family_and_name() {
        let c = ErrorCode::from(CompileKind::MainTableUnnamed);
        assert_eq!(c.qualified(), "compile.MAIN_TABLE_UNNAMED");
        assert_eq!(ErrorCode::named("compile.MAIN_TABLE_UNNAMED"), Some(c));
        assert_eq!(ErrorCode::named("run.DIVIDE_BY_ZERO"), None);
        assert_eq!(ErrorCode::named("MAIN_TABLE_UNNAMED"), None);
    }

    #[test]
    fn a_records_sentence_follows_its_position() {
        let r = ErrorRecord::of(CompileKind::Missing, vec![u("mapping"), u("a::M")]);
        assert_eq!(r.sentence(), u("Can't find mapping 'a::M'"));
        assert_eq!(r.placed(u("[3:4]")).sentence(), u("[3:4] Can't find mapping 'a::M'"));
    }
}
