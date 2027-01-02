// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The MIR's queries, sources, expressions, aggregates, types and type facts: Java's records in `com.legend.sql`,
//! field for field and in their component order. A Java name that is a Rust keyword is its raw identifier
//! (`r#type`, `r#fn`, `r#where`, `r#in`); a Java `Map` is its entries in order; a nullable component is an `Option`.
//!
//! Where Java types a component narrowly -- `StoredRead.column` a `Column`, `FoldCall.lambda` a `Lambda`,
//! `Pivot.Using.agg` a `Reducer`, `Values.payload` a `SourceUrl` -- the record is a struct of its own, which its
//! variant wraps. `SqlExpr.Tagged` and `SqlExpr.TaggedList` are resolved before a PLAN is written, and MirJson's plan
//! entries refuse them; they cross the dialect seam in its own form (MirJson's seam entries, the port's extension of
//! 2026-11-30), where a dialect refuses them by name or a pass carries them, as main's do.

use crate::names::{
    AggFn, CatalogGrid, DateFmtPart, DatePart, DeclaredKind, FloatLitKind, FrameKind, GridReportPart, JoinKind,
    JsonKind, NullOrder, Origin, ParamValueType, Quantifier, RaiseKind, Reason, Scalar, SourceUrlForm, SqlFn,
    TaggedOrder,
};
use crate::stmt::ColumnType;
use lite_json::Error;
use std::sync::Arc;

/// Java's `SqlQuery`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub enum SqlQuery {
    Select(Box<SqlSelect>),
    Union(SqlUnion),
    With(SqlWith),
}

/// Java's `SqlSelect`: one query node, every clause in its slot.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct SqlSelect {
    pub projections: Vec<Projection>,
    pub distinct: bool,
    pub from: SqlSource,
    pub r#where: Option<SqlExpr>,
    pub group_by: Vec<SqlExpr>,
    pub having: Option<SqlExpr>,
    pub qualify: Option<SqlExpr>,
    pub order_by: Vec<SortKey>,
    pub limit: Option<i64>,
    pub offset: Option<i64>,
    pub outputs: Vec<OutputCol>,
}

/// Java's `SqlSelect.Projection`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct Projection {
    pub expr: SqlExpr,
    pub alias: Option<String>,
    pub out: Option<OutputCol>,
}

/// Java's `SqlSelect.SortKey`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct SortKey {
    pub expr: SqlExpr,
    pub ascending: bool,
    pub null_order: Option<NullOrder>,
    pub output_name: Option<String>,
}

/// Java's `SqlUnion`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct SqlUnion {
    pub branches: Vec<SqlQuery>,
    pub all: bool,
    pub outputs: Vec<OutputCol>,
}

/// Java's `SqlWith`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct SqlWith {
    pub ctes: Vec<Cte>,
    pub body: Box<SqlQuery>,
    pub recursive: bool,
}

impl SqlWith {
    /// Java's `SqlWith.SHARED_PREFIX` (main's `4c3a2cfbe`, merged 2026-11-23): the name a relation the statement reads
    /// more than once is written once under, `__let<n>`.
    pub const SHARED_PREFIX: &'static str = "__let";
}

/// Java's `SqlWith.Cte`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct Cte {
    pub name: String,
    pub query: SqlQuery,
    pub materialized: bool,
}

/// Java's `OutputCol`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct OutputCol {
    pub name: String,
    pub r#type: SqlType,
    pub nullable: bool,
    pub origin: Origin,
}

/// Java's `NameQuoting`: which parts of a stored table's name its store declared quoted.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Hash)]
pub struct NameQuoting {
    pub schema: bool,
    pub table: bool,
}

/// Java's `SqlSource.Pivot.SEPARATOR`: between a pivoted value and its aggregate's name in a generated column's name
/// (the compiler's `Type.RelationType.PIVOT_SEPARATOR` is this constant; 2026-11-11, docs/rust-port/PHASE3.md slice 1a).
pub const PIVOT_SEPARATOR: &str = "__|__";

/// Java's `SqlSource.Pivot.presented`: a generated column's presented name, as upstream prints it -- quoted where it
/// carries the separator and is not quoted already. A name, never SQL.
pub fn pivot_presented(physical: &str) -> String {
    if physical.contains(PIVOT_SEPARATOR) && !(physical.starts_with('\'') && physical.ends_with('\'')) {
        format!("'{physical}'")
    } else {
        physical.to_owned()
    }
}

/// Java's `SqlExpr.NULL_CELL_WIRE` (main's census C5, step C, C-2, 2026-11-17; merged 2026-11-30 at `8d6bc27c5`): a
/// PRESENT NULL CELL's value on the wire, U+2400, a marker no expected String is written as. An ABSENT element is SQL
/// NULL, a different thing.
pub const NULL_CELL_WIRE: &str = "\u{2400}";

// (TDS_NULL_CELL, legend-pure's "TDSNull" sentinel, gone with main's census C5: NULL_CELL_WIRE above is main's;
// lite-types' PlatformTypes.TDS_NULL_CELL went with the lower replay, stage B, 2026-11-30)

/// Java's `SqlSource`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub enum SqlSource {
    Table {
        name: String,
        alias: String,
        outputs: Vec<OutputCol>,
        call: bool,
        stored_types: Vec<(String, ColumnType)>,
        quoting: NameQuoting,
    },
    Subselect {
        inner: Box<SqlQuery>,
        alias: String,
        frame_name: Option<String>,
    },
    Cte {
        name: String,
        alias: String,
        outputs: Vec<OutputCol>,
    },
    Join {
        left: Box<SqlSource>,
        right: Box<SqlSource>,
        kind: JoinKind,
        on: Option<Box<SqlExpr>>,
        outputs: Vec<OutputCol>,
    },
    Pivot {
        source: Box<SqlSource>,
        on: Vec<SqlExpr>,
        r#in: Vec<SqlExpr>,
        named: Vec<SqlExpr>,
        usings: Vec<PivotUsing>,
        alias: String,
        outputs: Vec<OutputCol>,
    },
    /// `payload` (main's `b1f4359b8`, merged 2026-11-23): where these are a `data:` payload's rows a dialect writes
    /// into its statement, the payload's source named by its digest; `None` for every other relation of literals.
    Values {
        rows: Vec<Vec<SqlExpr>>,
        columns: Vec<String>,
        alias: String,
        outputs: Vec<OutputCol>,
        payload: Option<SourceUrl>,
    },
    /// A list's elements as rows, each with its place (Java's `SqlSource.ListElements`, main's #179 `d90f3edeab`,
    /// merged 2026-12-16 at `5947f98e7b`): each dialect writes its own form, one that has none refuses by name.
    ListElements(ListElements),
    Dual,
    SourceUrl(SourceUrl),
    RawSql {
        sql: String,
        alias: String,
        outputs: Vec<OutputCol>,
        written_for: String,
    },
    /// What a RAW GRID reports, as rows (Java's `SqlSource.GridReport`, main's 2026-10-30): `grid` an authored
    /// statement whose columns nobody declared, read in one of its parts, each written by the dialect with a region per
    /// column the grid's result reports.
    GridReport {
        grid: Box<SqlQuery>,
        part: GridReportPart,
        alias: String,
        outputs: Vec<OutputCol>,
    },
    Catalog {
        grid: CatalogGrid,
        schema_pattern: Option<String>,
        table_pattern: Option<String>,
        column_pattern: Option<String>,
        alias: String,
        outputs: Vec<OutputCol>,
    },
    // (VarSetPlaceholder, the engine's cross-store plan variable: gone on main, merged 2026-11-30 at `8d6bc27c5`)
}

/// Java's `SqlSource.SourceUrl`: an external semi-structured source, a `data:` payload or a `file:` the dialect
/// reads. `form` (main's `2f164ec44`, merged 2026-11-23): what one row is -- an array's element, or a JSON connection's
/// record and its place.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct SourceUrl {
    pub url: String,
    pub alias: String,
    pub outputs: Vec<OutputCol>,
    pub form: SourceUrlForm,
}

impl SourceUrl {
    /// Java's `SourceUrl.PLACE`: a RECORDS source's column of each record's place.
    pub const PLACE: &'static str = "u_frame_ord__";

    /// Java's `SourceUrl.byDigest`: the location of a `data:` payload bound by its statement, named by its SHA-256.
    pub fn by_digest(digest: &str) -> String {
        format!("data:application/json;sha256={digest},")
    }

    /// Java's `SourceUrl.namesByDigest`: whether `url` names a payload by its digest.
    pub fn names_by_digest(url: &str) -> bool {
        url.starts_with("data:application/json;sha256=")
    }

    /// Java's `placed()`: whether this source reads each row's place beside it (`PLACE` among its outputs).
    pub fn placed(&self) -> bool {
        self.outputs.iter().any(|o| o.name == SourceUrl::PLACE)
    }
}

/// Java's `SqlSource.ListElements(list, alias, element, ordinal)`: `list`'s elements in order, the element as
/// `element`, its 1-based place as `ordinal` -- the order the list defines, carried as a column. `outputs` holds the
/// record's `element` and `ordinal`, in that order: Java's `outputs()` is `List.of(element, ordinal)`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct ListElements {
    pub list: Box<SqlExpr>,
    pub alias: String,
    pub outputs: [OutputCol; 2],
}

impl ListElements {
    /// Java's `new ListElements(list, alias, element, ordinal)`.
    pub fn new(list: SqlExpr, alias: String, element: OutputCol, ordinal: OutputCol) -> ListElements {
        ListElements {
            list: Box::new(list),
            alias,
            outputs: [element, ordinal],
        }
    }

    /// Java's `element()`: the element's column.
    pub fn element(&self) -> &OutputCol {
        &self.outputs[0]
    }

    /// Java's `ordinal()`: the column of the element's 1-based place.
    pub fn ordinal(&self) -> &OutputCol {
        &self.outputs[1]
    }
}

/// Java's `SqlSource.Pivot.Using`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct PivotUsing {
    pub agg: Reducer,
    pub alias: String,
    pub r#type: Option<SqlType>,
}

/// Java's `SqlExpr`: every node carries its type fact, `r#type`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub enum SqlExpr {
    RowOrder {
        table: Option<String>,
        r#type: TypeFact,
    },
    StoredRead {
        column: Column,
        stored: ColumnType,
        r#type: TypeFact,
    },
    ReduceCollection {
        reducer: AggFn,
        collection: Box<SqlExpr>,
        extras: Vec<SqlExpr>,
        r#type: TypeFact,
    },
    /// `rows` (main's step 6B, slice 6; merged 2026-11-30): the collection's ROWS riding beside its value, a
    /// `ScalarSubquery` of them -- a database with no list membership reads the rows, one that has writes the list.
    Membership {
        needle: Box<SqlExpr>,
        collection: Box<SqlExpr>,
        rows: Option<Box<SqlExpr>>,
        r#type: TypeFact,
    },
    Column(Column),
    StarExcept {
        table: Option<String>,
        except: Vec<String>,
        r#type: TypeFact,
    },
    Star {
        table: Option<String>,
        r#type: TypeFact,
    },
    StringLit {
        value: String,
        r#type: TypeFact,
    },
    IntLit {
        value: i64,
        r#type: TypeFact,
    },
    FloatLit {
        value: Double,
        r#type: TypeFact,
    },
    DecimalLit {
        value: BigDecimal,
        r#type: TypeFact,
    },
    BoolLit {
        value: bool,
        r#type: TypeFact,
    },
    NullLit {
        r#type: TypeFact,
    },
    DateLit {
        iso: String,
        r#type: TypeFact,
    },
    Group {
        inner: Box<SqlExpr>,
        r#type: TypeFact,
    },
    KeyCell {
        cell: i32,
        r#type: TypeFact,
    },
    /// `value_type` (main's L-B.PlanParam, 2026-11-18; merged 2026-11-30): the parameter's declared Pure type as a value
    /// class, MirJson's `kind`; the enumeration-mapping function went with legend-engine's template parameter.
    PlanParam {
        name: String,
        value_type: ParamValueType,
        optional: bool,
        r#type: TypeFact,
        /// `declared` (main's P4, `4793298ba`, merged 2026-11-23): set when each database types the placeholder by its
        /// declared Pure type; it replaces the type hole's `byValue`.
        declared: Option<DeclaredKind>,
    },
    FormatLit {
        parts: Vec<DateFmt>,
        r#type: TypeFact,
    },
    DatePartLit {
        part: DatePart,
        r#type: TypeFact,
    },
    JsonKindLit {
        kind: JsonKind,
        r#type: TypeFact,
    },
    TypeNameLit {
        scalar: Scalar,
        r#type: TypeFact,
    },
    TimestampLit {
        iso: String,
        r#type: TypeFact,
    },
    TimeLit {
        iso: String,
        r#type: TypeFact,
    },
    OrderedListAgg {
        value: Box<SqlExpr>,
        order_by: Box<SqlExpr>,
        r#type: TypeFact,
    },
    ArrayLit {
        elements: Vec<SqlExpr>,
        r#type: TypeFact,
    },
    StructLit {
        fields: Vec<StructLitField>,
        r#type: TypeFact,
    },
    StructGet {
        source: Box<SqlExpr>,
        field: String,
        r#type: TypeFact,
    },
    Call {
        r#fn: SqlFn,
        args: Args,
        r#type: TypeFact,
    },
    /// `reason` (main's E-4, merged 2026-11-30): why it is in the SQL.
    Case {
        whens: Whens,
        otherwise: Option<Box<SqlExpr>>,
        reason: Reason,
        r#type: TypeFact,
    },
    Exists {
        subquery: Box<SqlQuery>,
        r#type: TypeFact,
    },
    InSubquery {
        value: Box<SqlExpr>,
        subquery: Box<SqlQuery>,
        r#type: TypeFact,
    },
    CheckedDefects {
        own: Box<SqlExpr>,
        hoists: Vec<Hoist>,
        r#type: TypeFact,
    },
    CheckedChildValue {
        envelope: Box<SqlExpr>,
        to_many: bool,
        r#type: TypeFact,
    },
    Quantified {
        value: Box<SqlExpr>,
        comparison: SqlFn,
        quantifier: Quantifier,
        subquery: Box<SqlQuery>,
        r#type: TypeFact,
    },
    ScalarSubquery {
        subquery: Box<SqlQuery>,
        r#type: TypeFact,
    },
    /// `stated_size` (main's B1, H13 section 22; merged 2026-11-30): the list's size where its typed multiplicity states
    /// one number, the raise's size operand; `None` where only the database knows it.
    CheckedOne {
        list: Box<SqlExpr>,
        scalar_carrier: bool,
        at_least_only: bool,
        stated_size: Option<i32>,
        r#type: TypeFact,
    },
    CompactList {
        list: Box<SqlExpr>,
        r#type: TypeFact,
    },
    // (DeferredTdsString and TempTableInSplice, legend-engine's plan-text vocabulary: gone on main, merged 2026-11-30)
    /// A RAISE'S MESSAGE (Java's `SqlExpr.RaiseText`, main's phase D, D1.1; merged 2026-11-30 at `8d6bc27c5`): the kind
    /// of what a guard refuses and its operands, typed SQL -- the message argument of `Call(ERROR, ...)`. Its type is
    /// always `VARCHAR` ([`SqlExpr::r#type`]); MirJson writes it and its reader reads and drops it, as Java's does.
    /// `among` (main's at `e1ec68ff6f`; stage R, step R3): what an operand is one of, by the operand's place in
    /// `operands`, from 0 -- texts that the plan holds, the statement sending the operand's place among them (Java's
    /// `TreeMap`: sorted by place). Empty for every raise but the landing of a batch's.
    RaiseText {
        kind: RaiseKind,
        operands: Vec<SqlExpr>,
        among: std::collections::BTreeMap<i32, Vec<String>>,
    },
    /// A MIXED SELECTION (Java's `SqlExpr.Tagged`; the dialect seam's form, 2026-11-30): a value whose Pure kind the
    /// database decides among statically-kinded candidates -- `tag` the winner's 1-based position, `comparable` the
    /// winner on the channel the candidates compare on, each candidate its kind, its slot and its value. No dialect
    /// writes it (main's `AnsiSqlRenderer.tagged`); its type is the tagged type of its distinct (kind, slot) pairs,
    /// nullable where any candidate's value is (`typing::tagged_type`).
    Tagged {
        tag: Box<SqlExpr>,
        comparable: Box<SqlExpr>,
        candidates: Vec<TaggedCandidate>,
        r#type: TypeFact,
    },
    /// A MIXED LIST (Java's `SqlExpr.TaggedList`; the dialect seam's form, 2026-11-30): parallel arrays indexed by
    /// position -- `positions` the list's own, `tags` each position's channel, `comparable` each element on the channel
    /// the elements compare on, one channel per distinct (kind, slot) -- its cells' `rows` where it is aggregated from
    /// them, and its `order`. No dialect writes it; its type is an array of the tagged type of its channels, never null.
    TaggedList {
        positions: Box<SqlExpr>,
        tags: Box<SqlExpr>,
        comparable: Box<SqlExpr>,
        channels: Vec<TaggedChannel>,
        rows: Option<Box<SqlExpr>>,
        order: TaggedOrder,
        r#type: TypeFact,
    },
    JsonObject {
        kv: Vec<SqlExpr>,
        r#type: TypeFact,
    },
    JsonArray {
        elements: Vec<SqlExpr>,
        r#type: TypeFact,
    },
    /// Java's `SqlExpr.JsonArrayAgg(value, orderKeys, type)`: `order_keys` the order the elements were asked for in,
    /// empty where none was -- the ordinary sort keys since main's `e1ec68ff6f` (the resync of stage R, T13; before it
    /// a `Key(expr, desc)` of its own, written NULLS LAST by every dialect): a key's null placement travels with it.
    JsonArrayAgg {
        value: Box<SqlExpr>,
        order_keys: Vec<SortKey>,
        r#type: TypeFact,
    },
    WindowCall {
        r#fn: Box<SqlAgg>,
        partition_by: Vec<SqlExpr>,
        order_by: Vec<SortKey>,
        frame: Option<Frame>,
        r#type: TypeFact,
    },
    Lambda(Lambda),
    /// `reason` (main's E-4, merged 2026-11-30): why it is in the SQL -- `Reason::Conform` the conformance cast, which
    /// was the boolean `conform` until then.
    Cast {
        value: Box<SqlExpr>,
        target: SqlType,
        reason: Reason,
        r#type: TypeFact,
    },
    FoldCall {
        source: Box<SqlExpr>,
        lambda: Lambda,
        init: Box<SqlExpr>,
        acc_is_list: bool,
        homogeneous: bool,
        r#type: TypeFact,
    },
    /// An aggregate in a grouped select's projections or HAVING (Java's `SqlAgg.Reducer` is a `SqlExpr` too).
    Reducer(Reducer),
}

/// Java's `SqlTyping.T_VARCHAR`: a raise's text, never null.
static T_VARCHAR: TypeFact = TypeFact::Typed {
    r#type: SqlType::Scalar(Scalar::Varchar),
    nullable: false,
};

impl SqlExpr {
    /// The node's type fact (Java's `type()`).
    pub fn r#type(&self) -> &TypeFact {
        match self {
            SqlExpr::RaiseText { .. } => &T_VARCHAR,
            SqlExpr::Column(c) => &c.r#type,
            SqlExpr::Lambda(l) => &l.r#type,
            SqlExpr::Reducer(r) => &r.r#type,
            SqlExpr::RowOrder { r#type, .. }
            | SqlExpr::StoredRead { r#type, .. }
            | SqlExpr::ReduceCollection { r#type, .. }
            | SqlExpr::Membership { r#type, .. }
            | SqlExpr::StarExcept { r#type, .. }
            | SqlExpr::Star { r#type, .. }
            | SqlExpr::StringLit { r#type, .. }
            | SqlExpr::IntLit { r#type, .. }
            | SqlExpr::FloatLit { r#type, .. }
            | SqlExpr::DecimalLit { r#type, .. }
            | SqlExpr::BoolLit { r#type, .. }
            | SqlExpr::NullLit { r#type }
            | SqlExpr::DateLit { r#type, .. }
            | SqlExpr::Group { r#type, .. }
            | SqlExpr::KeyCell { r#type, .. }
            | SqlExpr::PlanParam { r#type, .. }
            | SqlExpr::FormatLit { r#type, .. }
            | SqlExpr::DatePartLit { r#type, .. }
            | SqlExpr::JsonKindLit { r#type, .. }
            | SqlExpr::TypeNameLit { r#type, .. }
            | SqlExpr::TimestampLit { r#type, .. }
            | SqlExpr::TimeLit { r#type, .. }
            | SqlExpr::OrderedListAgg { r#type, .. }
            | SqlExpr::ArrayLit { r#type, .. }
            | SqlExpr::StructLit { r#type, .. }
            | SqlExpr::StructGet { r#type, .. }
            | SqlExpr::Call { r#type, .. }
            | SqlExpr::Case { r#type, .. }
            | SqlExpr::Exists { r#type, .. }
            | SqlExpr::InSubquery { r#type, .. }
            | SqlExpr::CheckedDefects { r#type, .. }
            | SqlExpr::CheckedChildValue { r#type, .. }
            | SqlExpr::Quantified { r#type, .. }
            | SqlExpr::ScalarSubquery { r#type, .. }
            | SqlExpr::CheckedOne { r#type, .. }
            | SqlExpr::CompactList { r#type, .. }
            | SqlExpr::Tagged { r#type, .. }
            | SqlExpr::TaggedList { r#type, .. }
            | SqlExpr::JsonObject { r#type, .. }
            | SqlExpr::JsonArray { r#type, .. }
            | SqlExpr::JsonArrayAgg { r#type, .. }
            | SqlExpr::WindowCall { r#type, .. }
            | SqlExpr::Cast { r#type, .. }
            | SqlExpr::FoldCall { r#type, .. } => r#type,
        }
    }
}

/// Java's `SqlTyping.T_DOUBLE`: a Float literal's fact on a target that computes with the double.
const T_DOUBLE: TypeFact = TypeFact::Typed {
    r#type: SqlType::Scalar(Scalar::Double),
    nullable: false,
};

impl SqlExpr {
    /// Java's `new SqlExpr.FloatLit(value, type)` (main's register S20, merged 2026-11-30 at `8d6bc27c5`): a `DOUBLE`
    /// fact (not null, `SqlTyping.T_DOUBLE` exactly) is the target's kind, kept; any other is the DECIMAL of the digits
    /// (`decimalLitType(BigDecimal.valueOf(value))`, the numeric charter's Rule 1) -- which a NaN or an infinity has
    /// none of, refused as `BigDecimal.valueOf` refuses it.
    pub fn float_lit(value: Double, r#type: TypeFact) -> Result<SqlExpr, Error> {
        let r#type = if r#type == T_DOUBLE {
            T_DOUBLE
        } else if !value.value().is_finite() {
            return Err(Error(format!(
                "a Float literal of no DOUBLE fact has no DECIMAL of its digits: {}",
                value.text()
            )));
        } else {
            crate::facts::float_lit_type(value.text())
        };
        Ok(SqlExpr::FloatLit { value, r#type })
    }

    /// Java's `SqlExpr.FloatLit.of(value, kind)`: a user's Float literal on a target that computes with `kind`.
    pub fn float_lit_of(value: Double, kind: FloatLitKind) -> Result<SqlExpr, Error> {
        SqlExpr::float_lit(
            value,
            match kind {
                FloatLitKind::Double => T_DOUBLE,
                FloatLitKind::Decimal => TypeFact::Unknown,
            },
        )
    }

    /// Java's `FloatLit.isDouble()`: whether this is a Float literal the database computes with as a double.
    pub fn is_double_float_lit(&self) -> bool {
        matches!(self, SqlExpr::FloatLit { r#type, .. } if *r#type == T_DOUBLE)
    }
}

/// Java's `SqlExpr.Column`: `table` absent for an unqualified reference.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct Column {
    pub table: Option<String>,
    pub name: String,
    pub r#type: TypeFact,
    pub origin: Option<Origin>,
}

/// Java's `SqlExpr.Lambda`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct Lambda {
    pub params: Vec<String>,
    pub body: Box<SqlExpr>,
    pub r#type: TypeFact,
}

/// Java's `SqlExpr.StructLit.Field`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct StructLitField {
    pub name: String,
    pub value: SqlExpr,
    pub declared: Option<SqlType>,
}

/// Java's `SqlExpr.Case.When`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct When {
    pub condition: SqlExpr,
    pub then: SqlExpr,
}

/// A CASE's WHEN arms: Java's `List<When>`, which two CASEs may hold as ONE object (main's `CarrierStrategies.
/// literalPick` writes its rewritten position once an element, and the hook hands the very object back: a nest of
/// picks is a graph there, linear in the nesting). `Own` is the list by value, what every reader and builder makes;
/// `Shared` is one list held by several CASEs (stage S, S3 round 3: the literal pick past
/// `lite_dialect::carrier::PICK_SHARED_FROM` arms). The two are ONE VALUE to everything that reads: the arms as a
/// slice (`Deref`), equal, hashed and printed as the slice is, so no pass, typing rule, identity or writer can tell
/// them apart. Writing through a shared list copies it first (`DerefMut`: copy on write), so a change never reaches
/// another holder; a clone of a shared list is a count, of an owned one the arms.
#[derive(Clone)]
pub enum Whens {
    Own(Vec<When>),
    Shared(std::sync::Arc<Vec<When>>),
}

impl Whens {
    /// Whether another CASE holds these very arms (writing through would copy them).
    pub fn is_shared(&self) -> bool {
        match self {
            Whens::Own(_) => false,
            Whens::Shared(a) => std::sync::Arc::strong_count(a) > 1,
        }
    }

    /// The arms by value: the list itself where no other holds it, a copy where one does.
    pub fn into_vec(self) -> Vec<When> {
        match self {
            Whens::Own(v) => v,
            Whens::Shared(a) => std::sync::Arc::unwrap_or_clone(a),
        }
    }

    /// The arms as a list other CASEs may hold too (a clone of it is a count).
    pub fn shared(self) -> Whens {
        match self {
            Whens::Own(v) => Whens::Shared(std::sync::Arc::new(v)),
            shared => shared,
        }
    }

    /// The arms as a slice.
    pub fn as_slice(&self) -> &[When] {
        self
    }
}

impl std::ops::Deref for Whens {
    type Target = [When];

    fn deref(&self) -> &[When] {
        match self {
            Whens::Own(v) => v,
            Whens::Shared(a) => a,
        }
    }
}

impl std::ops::DerefMut for Whens {
    fn deref_mut(&mut self) -> &mut [When] {
        match self {
            Whens::Own(v) => v,
            Whens::Shared(a) => std::sync::Arc::make_mut(a).as_mut_slice(),
        }
    }
}

impl From<Vec<When>> for Whens {
    fn from(v: Vec<When>) -> Whens {
        Whens::Own(v)
    }
}

impl FromIterator<When> for Whens {
    fn from_iter<I: IntoIterator<Item = When>>(i: I) -> Whens {
        Whens::Own(i.into_iter().collect())
    }
}

impl IntoIterator for Whens {
    type Item = When;
    type IntoIter = std::vec::IntoIter<When>;

    fn into_iter(self) -> Self::IntoIter {
        self.into_vec().into_iter()
    }
}

impl<'a> IntoIterator for &'a Whens {
    type Item = &'a When;
    type IntoIter = std::slice::Iter<'a, When>;

    fn into_iter(self) -> Self::IntoIter {
        self.iter()
    }
}

impl<'a> IntoIterator for &'a mut Whens {
    type Item = &'a mut When;
    type IntoIter = std::slice::IterMut<'a, When>;

    fn into_iter(self) -> Self::IntoIter {
        self.iter_mut()
    }
}

/// The slice's equality (as `Vec<When>`'s was); one list is equal to itself (every component's equality is
/// reflexive: a double compares by its text).
impl PartialEq for Whens {
    fn eq(&self, other: &Whens) -> bool {
        if let (Whens::Shared(a), Whens::Shared(b)) = (self, other)
            && lite_base::identity::same(a, b)
        {
            return true;
        }
        **self == **other
    }
}

/// The slice's hash: what `Vec<When>` fed a hasher (its length, then each arm).
impl std::hash::Hash for Whens {
    fn hash<H: std::hash::Hasher>(&self, state: &mut H) {
        (**self).hash(state);
    }
}

/// The slice's text: what `Vec<When>` printed.
impl std::fmt::Debug for Whens {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        (**self).fmt(f)
    }
}

/// A call's arguments: Java's `List<SqlExpr>`, and under it the argument OBJECTS, which several parents may hold
/// (main's `DateTimeCanonText.of` writes its operand `x` under three parents: a nest of such calls is a graph there,
/// linear in the nesting, where a tree by value is 3^d). `Own` is the list by value, what every reader and builder
/// makes; `Shared` is one list held by several calls (stage S, S3 round 5: the composition of a nested
/// `DATETIME_CANON_TEXT`, whose root call's list is the shared unit -- a copy of the composition is then a header and
/// a count). The two are ONE VALUE to everything that reads, exactly as [`Whens`]: the arguments as a slice
/// (`Deref`), equal, hashed and printed as the slice is. Writing through a shared list copies it first (`DerefMut`),
/// so a change never reaches another holder.
#[derive(Clone)]
pub enum Args {
    Own(Vec<SqlExpr>),
    Shared(std::sync::Arc<Vec<SqlExpr>>),
}

impl Args {
    /// Whether another call holds this very list (writing through would copy it).
    pub fn is_shared(&self) -> bool {
        match self {
            Args::Own(_) => false,
            Args::Shared(a) => std::sync::Arc::strong_count(a) > 1,
        }
    }

    /// The arguments by value: the list itself where no other holds it, a copy where one does.
    pub fn into_vec(self) -> Vec<SqlExpr> {
        match self {
            Args::Own(v) => v,
            Args::Shared(a) => std::sync::Arc::unwrap_or_clone(a),
        }
    }

    /// The arguments as a list other calls may hold too (a clone of it is a count).
    pub fn shared(self) -> Args {
        match self {
            Args::Own(v) => Args::Shared(std::sync::Arc::new(v)),
            shared => shared,
        }
    }

    /// The arguments as a slice.
    pub fn as_slice(&self) -> &[SqlExpr] {
        self
    }
}

impl std::ops::Deref for Args {
    type Target = [SqlExpr];

    fn deref(&self) -> &[SqlExpr] {
        match self {
            Args::Own(v) => v,
            Args::Shared(a) => a,
        }
    }
}

/// The arguments as a slice, for a reader generic over what holds them (as `Vec<SqlExpr>` answered).
impl AsRef<[SqlExpr]> for Args {
    fn as_ref(&self) -> &[SqlExpr] {
        self
    }
}

impl std::ops::DerefMut for Args {
    fn deref_mut(&mut self) -> &mut [SqlExpr] {
        match self {
            Args::Own(v) => v,
            Args::Shared(a) => std::sync::Arc::make_mut(a).as_mut_slice(),
        }
    }
}

impl From<Vec<SqlExpr>> for Args {
    fn from(v: Vec<SqlExpr>) -> Args {
        Args::Own(v)
    }
}

impl FromIterator<SqlExpr> for Args {
    fn from_iter<I: IntoIterator<Item = SqlExpr>>(i: I) -> Args {
        Args::Own(i.into_iter().collect())
    }
}

impl IntoIterator for Args {
    type Item = SqlExpr;
    type IntoIter = std::vec::IntoIter<SqlExpr>;

    fn into_iter(self) -> Self::IntoIter {
        self.into_vec().into_iter()
    }
}

impl<'a> IntoIterator for &'a Args {
    type Item = &'a SqlExpr;
    type IntoIter = std::slice::Iter<'a, SqlExpr>;

    fn into_iter(self) -> Self::IntoIter {
        self.iter()
    }
}

impl<'a> IntoIterator for &'a mut Args {
    type Item = &'a mut SqlExpr;
    type IntoIter = std::slice::IterMut<'a, SqlExpr>;

    fn into_iter(self) -> Self::IntoIter {
        self.iter_mut()
    }
}

/// The slice's equality (as `Vec<SqlExpr>`'s was); one list is equal to itself (every component's equality is
/// reflexive: a double compares by its text).
impl PartialEq for Args {
    fn eq(&self, other: &Args) -> bool {
        if let (Args::Shared(a), Args::Shared(b)) = (self, other)
            && lite_base::identity::same(a, b)
        {
            return true;
        }
        **self == **other
    }
}

/// The slice's hash: what `Vec<SqlExpr>` fed a hasher (its length, then each arm).
impl std::hash::Hash for Args {
    fn hash<H: std::hash::Hasher>(&self, state: &mut H) {
        (**self).hash(state);
    }
}

/// The slice's text: what `Vec<SqlExpr>` printed.
impl std::fmt::Debug for Args {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        (**self).fmt(f)
    }
}

/// Java's `SqlExpr.CheckedDefects.Hoist`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct Hoist {
    pub path: Vec<String>,
    pub envelope: SqlExpr,
    pub to_many: bool,
}

/// Java's `SqlExpr.WindowCall.Frame`: `ROWS|RANGE BETWEEN <from> AND <to>`. `checked` (main's `fa9ecbe27`, merged
/// 2026-11-23): the window is written inside the check of its computed bounds, set by the renderer that writes the
/// check around it.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct Frame {
    pub kind: FrameKind,
    pub from: Bound,
    pub to: Bound,
    pub checked: bool,
}

impl Frame {
    /// Java's `computed()`: whether a bound is an offset the database computes.
    pub fn computed(&self) -> bool {
        self.from.computed() || self.to.computed()
    }

    /// Java's `asChecked()`: this frame, written inside the check of its computed bounds.
    pub fn as_checked(&self) -> Frame {
        Frame {
            checked: true,
            ..self.clone()
        }
    }

    /// Java's `offsets()`: the offsets the database computes, from then to.
    pub fn offsets(&self) -> Vec<&SqlExpr> {
        [&self.from, &self.to]
            .into_iter()
            .filter_map(Bound::computed_offset)
            .collect()
    }

    /// Java's `withOffsets(values)`: this frame with its computed offsets replaced, in order, by `values`'s next ones;
    /// `None` where `values` runs out first (Java's index out of bounds).
    pub fn with_offsets(&self, values: &mut impl Iterator<Item = SqlExpr>) -> Option<Frame> {
        let mut next = |b: &Bound| -> Option<Bound> {
            Some(match b {
                Bound::ComputedPreceding { .. } => Bound::ComputedPreceding {
                    offset: Box::new(values.next()?),
                },
                Bound::ComputedFollowing { .. } => Bound::ComputedFollowing {
                    offset: Box::new(values.next()?),
                },
                other => other.clone(),
            })
        };
        let from = next(&self.from)?;
        let to = next(&self.to)?;
        Some(Frame {
            kind: self.kind,
            from,
            to,
            checked: self.checked,
        })
    }
}

/// Java's `SqlExpr.WindowCall.Frame.Bound`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub enum Bound {
    UnboundedPreceding,
    Preceding {
        offset: Offset,
    },
    CurrentRow,
    Following {
        offset: Offset,
    },
    UnboundedFollowing,
    IntervalPreceding {
        n: i64,
        unit: String,
    },
    IntervalFollowing {
        n: i64,
        unit: String,
    },
    /// `(offset) PRECEDING` (main's `fa9ecbe27`, merged 2026-11-23): an offset the database computes -- a parameter,
    /// arithmetic over constants -- written as a bound `-(offset)`.
    ComputedPreceding {
        offset: Box<SqlExpr>,
    },
    /// `(offset) FOLLOWING`: an offset the database computes, written as a bound of any other shape.
    ComputedFollowing {
        offset: Box<SqlExpr>,
    },
}

impl Bound {
    /// Whether this bound is an offset the database computes.
    pub fn computed(&self) -> bool {
        matches!(self, Bound::ComputedPreceding { .. } | Bound::ComputedFollowing { .. })
    }

    /// The offset the database computes, where this bound is one.
    pub fn computed_offset(&self) -> Option<&SqlExpr> {
        match self {
            Bound::ComputedPreceding { offset } | Bound::ComputedFollowing { offset } => Some(offset),
            _ => None,
        }
    }
}

/// Java's `SqlExpr.WindowCall.Frame.Bound.Offset`: a ROWS or RANGE frame side's offset, the number the program wrote
/// -- an integer, a float or a decimal (main's `99f4058c8`, already in `c4a39e06d`, replayed 2026-11-23: MirJson reads
/// an `Integer` number class as an integer offset, and writes every integer offset as a `Long`).
#[derive(Debug, Clone, PartialEq, Hash)]
pub enum Offset {
    /// `Offset.Int(long n)`.
    Int(i64),
    /// `Offset.Float(double n)`: a RANGE frame's.
    Float(Double),
    /// `Offset.Dec(BigDecimal n)`: a RANGE frame's.
    Dec(BigDecimal),
}

/// Java's `SqlAgg`: a reducer (grouped or windowed), or a window-only ranking or value function.
#[derive(Debug, Clone, PartialEq, Hash)]
pub enum SqlAgg {
    Reducer(Reducer),
    RankingFn { r#fn: AggFn, args: Vec<SqlExpr> },
    ValueFn { r#fn: AggFn, args: Vec<SqlExpr> },
}

/// Java's `SqlAgg.Reducer`.
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct Reducer {
    pub r#fn: AggFn,
    pub args: Vec<SqlExpr>,
    pub distinct: bool,
    pub order_by: Vec<SortKey>,
    pub r#type: TypeFact,
}

/// Java's `SqlType`: the SQL layer's own type vocabulary.
///
/// A type that holds types SHARES them (stage S, step S4): Java's records hold a nested type by reference -- a struct
/// literal's type is its fields' own types, an array literal's its elements' (`SqlTyping.structLitType`,
/// `arrayLitType`) -- so main's heap holds a nest of n typed literals in n type objects. Held by value here, the
/// same nest was n(n+1)/2 of them (MEASURED, the swapped product on 6,000 nested struct literals: 32,924 MiB). A
/// clone is a count; equal types that share are equal by their address first (`Eq`: `Arc`'s own shortcut, which
/// reaches an `Arc<[T]>` too -- MEASURED: a type held twice a level, 28 levels, equals itself in 74 microseconds).
///
/// NOTHING READS A TYPE THROUGH EACH HOLDER: a type held twice a level is two to the levels of type objects written
/// in place, and main's records hold it in as many objects as levels. `Hash` and (for a key, [`crate::TypeMemo`])
/// `Debug` are written out below for that; the derived ones read such a type two to the levels times.
#[derive(Clone, PartialEq, Eq)]
pub enum SqlType {
    Scalar(Scalar),
    Decimal { precision: i32, scale: i32 },
    Array { element: Arc<SqlType> },
    Map { key: Arc<SqlType>, value: Arc<SqlType> },
    Struct { fields: Arc<[StructField]> },
    Tagged { slots: Arc<[TaggedSlot]> },
}

/// A type's hash, a function of its content: a small type's ([`crate::memo::small`]) is made as the derived one is,
/// through each holder; a type that is not small writes two words made of its parts' ([`crate::memo`]), each shared
/// part read once while a `TypeMemo` is open.
impl std::hash::Hash for SqlType {
    fn hash<H: std::hash::Hasher>(&self, state: &mut H) {
        /// (`t` is small, so what it holds is)
        fn through<H: std::hash::Hasher>(t: &SqlType, state: &mut H) {
            match t {
                SqlType::Scalar(s) => {
                    state.write_u8(0);
                    s.hash(state);
                }
                SqlType::Decimal { precision, scale } => {
                    state.write_u8(1);
                    precision.hash(state);
                    scale.hash(state);
                }
                SqlType::Array { element } => {
                    state.write_u8(2);
                    through(element, state);
                }
                SqlType::Map { key, value } => {
                    state.write_u8(3);
                    through(key, state);
                    through(value, state);
                }
                SqlType::Struct { fields } => {
                    state.write_u8(4);
                    state.write_usize(fields.len());
                    for f in fields.iter() {
                        f.name.hash(state);
                        through(&f.r#type, state);
                    }
                }
                SqlType::Tagged { slots } => {
                    state.write_u8(5);
                    state.write_usize(slots.len());
                    for s in slots.iter() {
                        s.kind.hash(state);
                        through(&s.r#type, state);
                    }
                }
            }
        }
        if crate::memo::small(self) {
            through(self, state);
        } else {
            let (a, b) = crate::memo::hash_words(self);
            state.write_u8(6);
            state.write_u64(a);
            state.write_u64(b);
        }
    }
}

/// The derived text, exactly; but for a type that is not small while a key is written ([`crate::TypeMemo::keyed`]):
/// its number.
impl std::fmt::Debug for SqlType {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        if let Some(n) = crate::memo::keyed_number(self) {
            return write!(f, "Type#{n}");
        }
        match self {
            SqlType::Scalar(s) => f.debug_tuple("Scalar").field(s).finish(),
            SqlType::Decimal { precision, scale } => {
                f.debug_struct("Decimal").field("precision", precision).field("scale", scale).finish()
            }
            SqlType::Array { element } => f.debug_struct("Array").field("element", element).finish(),
            SqlType::Map { key, value } => f.debug_struct("Map").field("key", key).field("value", value).finish(),
            SqlType::Struct { fields } => f.debug_struct("Struct").field("fields", fields).finish(),
            SqlType::Tagged { slots } => f.debug_struct("Tagged").field("slots", slots).finish(),
        }
    }
}

/// Java's `SqlType.Struct.Field`.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct StructField {
    pub name: String,
    pub r#type: SqlType,
}

/// Java's `SqlType.Tagged.Slot`.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct TaggedSlot {
    pub kind: String,
    pub r#type: SqlType,
}

/// Java's `SqlExpr.Tagged.Candidate`: one candidate of a mixed selection -- its Pure kind, the SQL slot holding it
/// exactly, its value (typed as the slot).
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct TaggedCandidate {
    pub kind: String,
    pub slot: SqlType,
    pub value: SqlExpr,
}

/// Java's `SqlExpr.TaggedList.Channel`: one channel of a mixed list -- the Pure kind it holds, the SQL slot holding it
/// exactly, its values (`ARRAY<slot>`, one per position, NULL where the element is of another kind).
#[derive(Debug, Clone, PartialEq, Hash)]
pub struct TaggedChannel {
    pub kind: String,
    pub slot: SqlType,
    pub values: SqlExpr,
}

/// Java's `TypeFact`: what an expression is known to produce.
#[derive(Debug, Clone, PartialEq, Hash)]
pub enum TypeFact {
    Typed { r#type: SqlType, nullable: bool },
    Bottom,
    Raises,
    Unknown,
}

/// Java's `DateFmt`: one element of a typed date format.
#[derive(Debug, Clone, PartialEq, Hash)]
pub enum DateFmt {
    Part(DateFmtPart),
    Text { s: String },
}

/// A Java `double` as MirJson carries it: the text `Double.toString` wrote, kept to be written back, and its value.
#[derive(Debug, Clone)]
pub struct Double {
    text: String,
    value: f64,
}

/// Java's `equals` of a `double` record component (`Double.compare(a, b) == 0`): NaN equals NaN, and 0.0 is not
/// -0.0. `Double.toString` writes one text for each value so told apart ("NaN" for every NaN), so two doubles are
/// equal exactly when their texts are. (Until stage S step S3 the equality was derived and compared the `f64` too: a
/// NaN was unequal to itself, and so was every tree holding one -- a pass that looks for a node equal to one it has
/// just taken from the same tree, as `CommonSubexpressions`' `replace`, never found it.)
impl PartialEq for Double {
    fn eq(&self, other: &Double) -> bool {
        self.text == other.text
    }
}

/// The tree's hash (every node derives it: equal trees hash alike); a double's is its text's, as its equality.
impl std::hash::Hash for Double {
    fn hash<H: std::hash::Hasher>(&self, state: &mut H) {
        self.text.hash(state);
    }
}

impl Double {
    /// `text` read as Java's `Double.parseDouble` reads the text `Double.toString` writes.
    pub fn parse(text: &str) -> Result<Double, Error> {
        match text.parse::<f64>() {
            Ok(value) => Ok(Double {
                text: text.to_owned(),
                value,
            }),
            Err(_) => Err(Error(format!("not a Java double: '{text}'"))),
        }
    }

    pub fn value(&self) -> f64 {
        self.value
    }

    /// The text it was read from: `Double.toString`'s.
    pub fn text(&self) -> &str {
        &self.text
    }
}

/// A Java `BigDecimal` as MirJson carries it: the text `BigDecimal.toString` wrote, exact (never through a double).
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct BigDecimal {
    text: String,
}

impl BigDecimal {
    /// `text` in the grammar of Java's `new BigDecimal(String)`: a sign, digits with at most one point, and an
    /// exponent.
    pub fn parse(text: &str) -> Result<BigDecimal, Error> {
        let bad = || Error(format!("not a Java BigDecimal: '{text}'"));
        let unsigned = text.strip_prefix(['+', '-']).unwrap_or(text);
        let (significand, exponent) = match unsigned.find(['e', 'E']) {
            Some(i) => (&unsigned[..i], Some(&unsigned[i + 1..])),
            None => (unsigned, None),
        };
        let (int, frac) = significand.split_once('.').unwrap_or((significand, ""));
        let digits = |s: &str| s.bytes().all(|b| b.is_ascii_digit());
        if int.len() + frac.len() == 0 || !digits(int) || !digits(frac) {
            return Err(bad());
        }
        if let Some(e) = exponent {
            let e = e.strip_prefix(['+', '-']).unwrap_or(e);
            if e.is_empty() || !digits(e) || e.parse::<i32>().is_err() {
                return Err(bad());
            }
        }
        Ok(BigDecimal { text: text.to_owned() })
    }

    /// The text it was read from: `BigDecimal.toString`'s.
    pub fn as_str(&self) -> &str {
        &self.text
    }
}
