// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's string rules the names layer and the normalizer answer by: `String.toLowerCase(Locale.ROOT)`, and the
//! `toString()` of a protocol record -- a type expression (2026-11-12) or a value specification (2026-12-11).
//! `KnowledgeLayer.rawName` spells an association end's or a qualified property's type that is no name (a function,
//! relation or schema-algebra type) by its `toString()`, and the owning end is found by comparing the spellings;
//! `MappingNormalizer.canonicalizeEqualOperands` orders an AND's or an OR's two operands by comparing theirs.
//!
//! A record's default `toString` is `Name[component=value, ...]`: its simple name, its components in declaration order
//! (the order and the names lite-front's generated records and codec carry: `record!` below, one line per record, each
//! destructured whole so a component added to a record fails to compile here), a list `[a, b]`, a null `null`, a
//! string as it is, a Java enum its name, a `double` as `Double.toString`, a `BigDecimal` as its `toString`. Three
//! kinds write their own: `Multiplicity` (`[1]`, `[0..1]`, `[*]`, `[1..*]`, `[m]`) and `PureDateLiteral` (its
//! `canonicalText`, the literal's body); the rest are records' defaults. The text is built as UTF-16 units, as Java's
//! `String` holds it, so `compareTo`'s order is the units' order.
//!
//! History: until eee2e98b2d (2026-11-13) a type holding a value was refused loudly here (the value's `toString` was
//! not ported); that commit deleted the spelling. Stage J (2026-12-11, rulings 59-60) restored main's `rawName` and
//! wrote the value specification's spelling, which 527419708f's undo needs (main orders by `toString`, source
//! positions included).

use lite_model::protocol as p;
use lite_model::{BigDecimal, JStr, JValue, codec};

/// Java's `toString()` of a protocol value, appended to `out` as UTF-16 units.
pub trait JavaString {
    fn java_string(&self, out: &mut Vec<u16>);
}

/// `t.toString()`.
pub fn type_expression(t: &p::TypeExpression) -> JStr {
    let mut out = Vec::new();
    t.java_string(&mut out);
    JStr(out)
}

/// `v.toString()`.
pub fn value_specification(v: &p::ValueSpecification) -> JStr {
    let mut out = Vec::new();
    v.java_string(&mut out);
    JStr(out)
}

fn ascii(out: &mut Vec<u16>, s: &str) {
    out.extend(s.encode_utf16());
}

impl JavaString for JStr {
    fn java_string(&self, out: &mut Vec<u16>) {
        out.extend_from_slice(&self.0);
    }
}

impl JavaString for bool {
    fn java_string(&self, out: &mut Vec<u16>) {
        ascii(out, if *self { "true" } else { "false" });
    }
}

impl JavaString for i32 {
    fn java_string(&self, out: &mut Vec<u16>) {
        ascii(out, &self.to_string());
    }
}

impl JavaString for i64 {
    fn java_string(&self, out: &mut Vec<u16>) {
        ascii(out, &self.to_string());
    }
}

impl JavaString for f64 {
    fn java_string(&self, out: &mut Vec<u16>) {
        // `Double.toString`, through the record codec's writer (which spells a double as the JDK does): its JSON
        // string with the quotes dropped -- the spelling holds no character JSON escapes
        let mut w = codec::Writer::new();
        w.double(*self);
        let s = w.finish();
        ascii(out, &s[1..s.len() - 1]);
    }
}

impl JavaString for BigDecimal {
    fn java_string(&self, out: &mut Vec<u16>) {
        ascii(out, &self.to_java_string());
    }
}

/// An open slot (`Number`, `Object`): the boxed value's own `toString`.
impl JavaString for JValue {
    fn java_string(&self, out: &mut Vec<u16>) {
        match self {
            JValue::String(s) => s.java_string(out),
            JValue::Long(n) => n.java_string(out),
            JValue::Integer(n) => n.java_string(out),
            JValue::Boolean(b) => b.java_string(out),
            JValue::Double(d) => d.java_string(out),
            JValue::BigInteger(digits) => ascii(out, digits),
            JValue::BigDecimal(d) => d.java_string(out),
        }
    }
}

impl<T: JavaString> JavaString for Option<T> {
    fn java_string(&self, out: &mut Vec<u16>) {
        match self {
            None => ascii(out, "null"),
            Some(v) => v.java_string(out),
        }
    }
}

impl<T: JavaString + ?Sized> JavaString for Box<T> {
    fn java_string(&self, out: &mut Vec<u16>) {
        (**self).java_string(out);
    }
}

impl<T: JavaString + ?Sized> JavaString for std::sync::Arc<T> {
    fn java_string(&self, out: &mut Vec<u16>) {
        (**self).java_string(out);
    }
}

/// A list's `AbstractCollection.toString`.
impl<T: JavaString> JavaString for [T] {
    fn java_string(&self, out: &mut Vec<u16>) {
        ascii(out, "[");
        for (i, x) in self.iter().enumerate() {
            if i > 0 {
                ascii(out, ", ");
            }
            x.java_string(out);
        }
        ascii(out, "]");
    }
}

impl<T: JavaString> JavaString for Vec<T> {
    fn java_string(&self, out: &mut Vec<u16>) {
        self.as_slice().java_string(out);
    }
}

/// A record's default `toString`: `record!(RustName, "SimpleName", rust_field "javaComponent", ...)`.
macro_rules! record {
    ($ty:ident, $name:literal $(, $f:ident $k:literal)*) => {
        impl JavaString for p::$ty {
            fn java_string(&self, out: &mut Vec<u16>) {
                let p::$ty { $($f),* } = self;
                ascii(out, concat!($name, "["));
                let mut _first = true;
                $(
                    if !_first {
                        ascii(out, ", ");
                    }
                    _first = false;
                    ascii(out, concat!($k, "="));
                    $f.java_string(out);
                )*
                ascii(out, "]");
            }
        }
    };
}

/// A sealed interface: its record's own spelling.
macro_rules! sealed {
    ($ty:ident $(, $v:ident)*) => {
        impl JavaString for p::$ty {
            fn java_string(&self, out: &mut Vec<u16>) {
                match self {
                    $(p::$ty::$v(x) => x.java_string(out),)*
                }
            }
        }
    };
}

/// A Java enum: its constant's name.
macro_rules! java_enum {
    ($ty:ident $(, $v:ident)*) => {
        impl JavaString for p::$ty {
            fn java_string(&self, out: &mut Vec<u16>) {
                ascii(out, match self {
                    $(p::$ty::$v => stringify!($v),)*
                });
            }
        }
    };
}

// every record a value specification reaches (lite-front's records.rs), in its order
record!(AppliedFunction, "AppliedFunction", function "function", parameters "parameters", referents "referents", pos "pos", property_call "propertyCall", grouped "grouped", infix "infix", island "island", f_control "fControl", owner_class "ownerClass");
record!(AppliedProperty, "AppliedProperty", receiver "receiver", property "property", pos "pos", owner_class "ownerClass");
record!(CBoolean, "CBoolean", value "value", pos "pos");
record!(CByteArray, "CByteArray", value "value", pos "pos");
record!(CDate, "CDate", value "value", written "written", pos "pos");
record!(CDecimal, "CDecimal", value "value", pos "pos");
record!(CFloat, "CFloat", value "value", exact "exact", pos "pos");
record!(CInteger, "CInteger", value "value", pos "pos");
record!(CLatestDate, "CLatestDate", pos "pos");
record!(CString, "CString", value "value", pos "pos", multi_line "multiLine");
record!(CTime, "CTime", value "value", written "written", pos "pos");
record!(ColSpec, "ColSpec", name "name", function1 "function1", function2 "function2", alias "alias", args "args", qualified "qualified", pos "pos", col_type "colType", col_type_mult "colTypeMult", stereotypes "stereotypes", tagged_values "taggedValues");
record!(ColSpecArray, "ColSpecArray", col_specs "colSpecs", pos "pos");
sealed!(ColumnInstance, ColSpec, ColSpecArray);
record!(EnumValue, "EnumValue", full_path "fullPath", value "value", enumeration_pos "enumerationPos", pos "pos", node "node");
record!(GqlArgument, "Argument", name "name", value "value");
record!(GqlBooleanValue, "BooleanValue", value "value");
sealed!(
    GqlDefinition,
    GqlOperation,
    GqlFragment,
    GqlObjectType,
    GqlSchemaDef,
    GqlDirectiveDef,
    GqlScalarType,
    GqlInterfaceType,
    GqlUnionType,
    GqlEnumType,
    GqlInputObjectType
);
record!(GqlDirective, "Directive", name "name", arguments "arguments");
record!(GqlDirectiveDef, "DirectiveDef", name "name", args "args", exec_locations "execLocations", type_system_locations "typeSystemLocations");
record!(GqlDocument, "Document", definitions "definitions");
record!(GqlEnumType, "EnumType", name "name", directives "directives", values "values");
record!(GqlEnumValue, "EnumValue", value "value");
record!(GqlEnumValueDef, "EnumValueDef", value "value", directives "directives");
record!(GqlField, "Field", alias "alias", name "name", arguments "arguments", directives "directives", selection_set "selectionSet");
record!(GqlFieldDef, "FieldDef", name "name", r#type "type", args "args", directives "directives");
record!(GqlFloatValue, "FloatValue", value "value");
record!(GqlFragment, "Fragment", name "name", type_condition "typeCondition", directives "directives", selection_set "selectionSet");
record!(GqlFragmentSpread, "FragmentSpread", name "name", directives "directives");
record!(GqlInputObjectType, "InputObjectType", name "name", directives "directives", fields "fields");
record!(GqlInputValueDef, "InputValueDef", name "name", r#type "type", default_value "defaultValue", directives "directives");
record!(GqlIntValue, "IntValue", value "value");
record!(GqlInterfaceType, "InterfaceType", name "name", directives "directives", fields "fields", implements_list "implementsList");
record!(GqlIsland, "GqlIsland", document "document", pos "pos");
record!(GqlListType, "ListType", item_type "itemType", nullable "nullable");
record!(GqlListValue, "ListValue", values "values");
record!(GqlNamedType, "NamedType", name "name", nullable "nullable");
record!(GqlNullValue, "NullValue");
record!(GqlObjectType, "ObjectType", name "name", fields "fields", implements_list "implementsList");
record!(GqlObjectValue, "ObjectValue", fields "fields");
record!(GqlOperation, "Operation", r#type "type", name "name", variables "variables", directives "directives", selection_set "selectionSet");
record!(GqlRootOp, "RootOp", operation_type "operationType", r#type "type");
record!(GqlScalarType, "ScalarType", name "name", directives "directives");
record!(GqlSchemaDef, "SchemaDef", directives "directives", root_ops "rootOps");
sealed!(GqlSelection, GqlField, GqlFragmentSpread);
record!(GqlStringValue, "StringValue", value "value");
sealed!(GqlTypeRef, GqlNamedType, GqlListType);
record!(GqlUnionType, "UnionType", name "name", directives "directives", members "members");
sealed!(
    GqlValue,
    GqlIntValue,
    GqlFloatValue,
    GqlStringValue,
    GqlBooleanValue,
    GqlNullValue,
    GqlEnumValue,
    GqlVariableRef,
    GqlListValue,
    GqlObjectValue
);
record!(GqlVariableDef, "VariableDef", dollar_name "dollarName", r#type "type", default_value "defaultValue");
record!(GqlVariableRef, "VariableRef", name "name");
record!(GraphFetchLiteral, "GraphFetchLiteral", class_name "className", sub_trees "subTrees", sub_type_trees "subTypeTrees", pos "pos");
record!(GraphFetchLiteralNode, "Node", property "property", pos "pos", parameters "parameters", alias "alias", sub_type "subType", sub_trees "subTrees");
record!(GraphFetchLiteralSubTypeNode, "SubTypeNode", sub_type_class "subTypeClass", pos "pos", sub_trees "subTrees");
java_enum!(IslandLanguage, SQL, IQ, CYPHER, TS);
record!(KeyExpression, "KeyExpression", value "value", is_add "isAdd", is_local "isLocal");
record!(LambdaFunction, "LambdaFunction", parameters "parameters", body "body", pos "pos");
sealed!(Multiplicity, MultiplicityConcrete, MultiplicityParameter);
record!(NewInstance, "NewInstance", class_name "className", type_arguments "typeArguments", type_multiplicity_arguments "typeMultiplicityArguments", properties "properties");
record!(NewInstanceCast, "NewInstanceCast", class_name "className", type_arguments "typeArguments", src "src");
record!(NewInstanceKeyBinding, "KeyBinding", key "key", expression "expression");
record!(PStereotype, "PStereotype", profile "profile", value "value", profile_source_information "profileSourceInformation", source_information "sourceInformation");
record!(PTag, "PTag", profile "profile", value "value", profile_source_information "profileSourceInformation", source_information "sourceInformation");
record!(PTaggedValue, "PTaggedValue", tag "tag", value "value", multi_line "multiLine", source_information "sourceInformation");
record!(PackageableElementPtr, "PackageableElementPtr", full_path "fullPath", pos "pos");
record!(PathLiteral, "PathLiteral", start_type "startType", segments "segments", desugared "desugared", alias "alias", has_dated_segment "hasDatedSegment", pos "pos", literal_length "literalLength", line_starts "lineStarts");
sealed!(
    PathLiteralPathArg,
    PathLiteralPathArgLatest,
    PathLiteralPathArgDateArg,
    PathLiteralPathArgEnumArg,
    PathLiteralPathArgIntArg,
    PathLiteralPathArgStrArg,
    PathLiteralPathArgCollectionArg
);
record!(PathLiteralPathArgCollectionArg, "CollectionArg", elements "elements");
record!(PathLiteralPathArgDateArg, "DateArg", value "value", start "start", end "end");
record!(PathLiteralPathArgEnumArg, "EnumArg", full_path "fullPath", value "value");
record!(PathLiteralPathArgIntArg, "IntArg", value "value", start "start", end "end");
record!(PathLiteralPathArgLatest, "Latest", start "start", end "end");
record!(PathLiteralPathArgStrArg, "StrArg", value "value", start "start", end "end");
record!(PathLiteralSegment, "Segment", name "name", inner_start "innerStart", inner_end "innerEnd", args "args", unsupported_arg "unsupportedArg");
record!(PureCollection, "PureCollection", values "values", pos "pos");
sealed!(
    PureDateLiteral,
    PureDateLiteralYear,
    PureDateLiteralYearMonth,
    PureDateLiteralStrictDate,
    PureDateLiteralDateWithHour,
    PureDateLiteralDateWithMinute,
    PureDateLiteralDateWithSecond,
    PureDateLiteralDateWithSubsecond
);
sealed!(
    PureTimeLiteral,
    PureTimeLiteralTimeWithMinute,
    PureTimeLiteralTimeWithSecond,
    PureTimeLiteralTimeWithSubsecond
);
record!(PureTimeLiteralTimeWithMinute, "TimeWithMinute", hour "hour", minute "minute");
record!(PureTimeLiteralTimeWithSecond, "TimeWithSecond", hour "hour", minute "minute", second "second");
record!(PureTimeLiteralTimeWithSubsecond, "TimeWithSubsecond", hour "hour", minute "minute", second "second", subsecond "subsecond");
record!(QuotedGrammarCall, "QuotedGrammarCall", original "original", functions "functions", pos "pos");
record!(QuotedTreeCall, "QuotedTreeCall", original "original", tree "tree", pos "pos");
record!(SourceInfo, "SourceInfo", source_id "sourceId", start_line "startLine", start_column "startColumn", end_line "endLine", end_column "endColumn");
record!(SqlIsland, "SqlIsland", sql "sql", pos "pos", language "language", profile "profile");
record!(TdsLiteral, "TdsLiteral", tds_string "tdsString", desugared "desugared", pos "pos");
sealed!(
    TypeAnnotation,
    TypeAnnotationNamed,
    TypeAnnotationRelationShape,
    TypeAnnotationMultiplicityRef,
    TypeAnnotationWildcard
);
record!(TypeAnnotationMultiplicityRef, "MultiplicityRef", multiplicity "multiplicity", pos "pos");
record!(TypeAnnotationNamed, "Named", r#type "type", pos "pos");
record!(TypeAnnotationRelationShape, "RelationShape", columns "columns", spelled_name "spelledName", type_span "typeSpan", pos "pos");
record!(TypeAnnotationRelationShapeColumn, "Column", name "name", r#type "type", multiplicity "multiplicity", pos "pos");
record!(TypeAnnotationWildcard, "Wildcard");
sealed!(
    TypeExpression,
    TypeExpressionNameRef,
    TypeExpressionGeneric,
    TypeExpressionFunctionType,
    TypeExpressionRelationType,
    TypeExpressionSchemaAlgebra
);
record!(TypeExpressionColumn, "Column", name "name", r#type "type", multiplicity "multiplicity", pos "pos");
record!(TypeExpressionFunctionType, "FunctionType", parameters "parameters", result "result");
record!(TypeExpressionGeneric, "Generic", name "name", arguments "arguments", multiplicity_arguments "multiplicityArguments", type_variable_values "typeVariableValues", pos "pos");
record!(TypeExpressionNameRef, "NameRef", name "name", pos "pos");
java_enum!(TypeExpressionOp, EQUAL, UNION, DIFFERENCE, SUBSET);
record!(TypeExpressionRelationType, "RelationType", columns "columns");
record!(TypeExpressionSchemaAlgebra, "SchemaAlgebra", left "left", op "op", right "right");
record!(TypeExpressionTypedParameter, "TypedParameter", r#type "type", multiplicity "multiplicity");
sealed!(
    ValueSpecification,
    AppliedFunction,
    AppliedProperty,
    CBoolean,
    CDate,
    CDecimal,
    CFloat,
    CInteger,
    CLatestDate,
    GraphFetchLiteral,
    QuotedTreeCall,
    QuotedGrammarCall,
    PathLiteral,
    SqlIsland,
    GqlIsland,
    TdsLiteral,
    CString,
    CByteArray,
    CTime,
    ColumnInstance,
    EnumValue,
    LambdaFunction,
    NewInstance,
    NewInstanceCast,
    PackageableElementPtr,
    PureCollection,
    TypeAnnotation,
    Variable,
    DataProductAccessor,
    IngestAccessor
);
// main e1ec68ff6f's accessors (stage R): `Record.toString()` of the two records and the qualifier's `name()`. The
// Rust parser refuses the island that builds one under the swap (ruling 71), so no text reaches these today.
record!(DataProductAccessor, "DataProductAccessor", product "product", access_point "accessPoint", values "values", pos "pos");
record!(IngestAccessor, "IngestAccessor", ingest "ingest", dataset "dataset", qualifier "qualifier", pos "pos");
java_enum!(
    IngestAccessorQualifier,
    METADATA,
    INCOMING,
    MILESTONED,
    INCOMING_MILESTONED
);
record!(Variable, "Variable", name "name", r#type "type", multiplicity "multiplicity", pos "pos");

/// `Multiplicity.Concrete.toString()`.
impl JavaString for p::MultiplicityConcrete {
    fn java_string(&self, out: &mut Vec<u16>) {
        let p::MultiplicityConcrete {
            lower_bound,
            upper_bound,
        } = self;
        ascii(
            out,
            &match upper_bound {
                None if *lower_bound == 0 => "[*]".to_owned(),
                None => format!("[{lower_bound}..*]"),
                Some(u) if u == lower_bound => format!("[{lower_bound}]"),
                Some(u) => format!("[{lower_bound}..{u}]"),
            },
        );
    }
}

/// `Multiplicity.Parameter.toString()`.
impl JavaString for p::MultiplicityParameter {
    fn java_string(&self, out: &mut Vec<u16>) {
        let p::MultiplicityParameter { name } = self;
        ascii(out, "[");
        name.java_string(out);
        ascii(out, "]");
    }
}

/// `PureDateLiteral.spelled`: the year, then each further part two digits wide (`%02d`: a negative or a wider value as
/// it is), the subsecond's digits as written.
fn spelled(out: &mut Vec<u16>, year: i32, rest: &[(&str, i32)], subsecond: Option<&JStr>) {
    ascii(out, &year.to_string());
    for (sep, v) in rest {
        ascii(out, sep);
        if (0..10).contains(v) {
            ascii(out, "0");
        }
        ascii(out, &v.to_string());
    }
    if let Some(s) = subsecond {
        ascii(out, ".");
        s.java_string(out);
    }
}

/// `PureDateLiteral.Year.toString()`: its `canonicalText`, `Integer.toString(year)`.
impl JavaString for p::PureDateLiteralYear {
    fn java_string(&self, out: &mut Vec<u16>) {
        let p::PureDateLiteralYear { year } = self;
        spelled(out, *year, &[], None);
    }
}

/// `PureDateLiteral.YearMonth.toString()`: its `canonicalText`.
impl JavaString for p::PureDateLiteralYearMonth {
    fn java_string(&self, out: &mut Vec<u16>) {
        let p::PureDateLiteralYearMonth { year, month } = self;
        spelled(out, *year, &[("-", *month)], None);
    }
}

/// `PureDateLiteral.StrictDate.toString()`: its `canonicalText`.
impl JavaString for p::PureDateLiteralStrictDate {
    fn java_string(&self, out: &mut Vec<u16>) {
        let p::PureDateLiteralStrictDate { year, month, day } = self;
        spelled(out, *year, &[("-", *month), ("-", *day)], None);
    }
}

/// `PureDateLiteral.DateWithHour.toString()`: its `canonicalText`.
impl JavaString for p::PureDateLiteralDateWithHour {
    fn java_string(&self, out: &mut Vec<u16>) {
        let p::PureDateLiteralDateWithHour { year, month, day, hour } = self;
        spelled(out, *year, &[("-", *month), ("-", *day), ("T", *hour)], None);
    }
}

/// `PureDateLiteral.DateWithMinute.toString()`: its `canonicalText`.
impl JavaString for p::PureDateLiteralDateWithMinute {
    fn java_string(&self, out: &mut Vec<u16>) {
        let p::PureDateLiteralDateWithMinute {
            year,
            month,
            day,
            hour,
            minute,
        } = self;
        spelled(
            out,
            *year,
            &[("-", *month), ("-", *day), ("T", *hour), (":", *minute)],
            None,
        );
    }
}

/// `PureDateLiteral.DateWithSecond.toString()`: its `canonicalText`.
impl JavaString for p::PureDateLiteralDateWithSecond {
    fn java_string(&self, out: &mut Vec<u16>) {
        let p::PureDateLiteralDateWithSecond {
            year,
            month,
            day,
            hour,
            minute,
            second,
        } = self;
        spelled(
            out,
            *year,
            &[("-", *month), ("-", *day), ("T", *hour), (":", *minute), (":", *second)],
            None,
        );
    }
}

/// `PureDateLiteral.DateWithSubsecond.toString()`: its `canonicalText`.
impl JavaString for p::PureDateLiteralDateWithSubsecond {
    fn java_string(&self, out: &mut Vec<u16>) {
        let p::PureDateLiteralDateWithSubsecond {
            year,
            month,
            day,
            hour,
            minute,
            second,
            subsecond,
        } = self;
        spelled(
            out,
            *year,
            &[("-", *month), ("-", *day), ("T", *hour), (":", *minute), (":", *second)],
            Some(subsecond),
        );
    }
}

/// `String.toLowerCase(Locale.ROOT)` over UTF-16 units (2026-11-12, the names follow-up: a relational function's name
/// lowered before it is matched, `RelationalTypeInference` and `ViewSignatures`): Unicode's full lower-case mapping with
/// its final-sigma rule (`str::to_lowercase`, as the JDK's `ConditionalSpecialCasing`), each run between lone surrogates
/// lowered alone, a lone surrogate kept. The parser's crate holds the same rule privately (lite-front's
/// `tail_emitter::to_lower_root`, held by the front differential); this crate does not reach it.
pub fn to_lower_root(s: &[u16]) -> Vec<u16> {
    let mut out = Vec::with_capacity(s.len());
    let mut run = String::new();
    let flush = |run: &mut String, out: &mut Vec<u16>| {
        out.extend(run.to_lowercase().encode_utf16());
        run.clear();
    };
    for r in char::decode_utf16(s.iter().copied()) {
        match r {
            Ok(c) => run.push(c),
            Err(e) => {
                flush(&mut run, &mut out);
                out.push(e.unpaired_surrogate());
            }
        }
    }
    flush(&mut run, &mut out);
    out
}
