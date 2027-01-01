// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! legend-lite's SQL tree, the MIR, ported from `core/src/main/java/com/legend/sql` with its JSON codec,
//! `core/src/main/java/com/legend/executionplan/MirJson.java` (docs/rust-port/PHASE1.md): the JVM hands a dialect
//! each statement as MirJson text, and Rust reads it. What the port keeps exactly:
//!
//! - every record, field for field (`mir`, `stmt`), and every Java enum the MIR names, constant for constant, with
//!   its `name()` (`names`);
//! - MirJson's wire: its tags, its field names and their order, null written for an absent value (but a values'
//!   `payload` and a frame's `checked`, which main's MirJson writes only when set: merged 2026-11-23 at `4dfbb5b76`;
//!   and a select's `having`, `qualify` and `offset`, a membership's `rows` and a checked one's `statedSize`: merged
//!   2026-11-30 at `8d6bc27c5`),
//!   a long or an int as a JSON integer, and a double, a BigDecimal and a window bound's number as the text Java
//!   wrote -- so for any MirJson Java wrote, `write_x(&read_x(o)?)` is `o` again, byte for byte;
//! - its refusals: an unknown tag or constant is refused by name, worded as Java's `named` words it;
//! - the dialect seam's own form (the port's extension of 2026-11-30, MirJson's seam entries): a tagged value or list,
//!   `tagged` and `taggedList` ([`SEAM_EXPR_TAGS`]) -- a plan never holds one, but a dialect is handed one, so this
//!   codec, the seam's alone, reads and writes it.
//!
//! A MirJson tree nests deep: parse it with `lite_json::parse_with_depth(text, MAX_JSON_DEPTH)` and hold it to
//! [`MAX_DEPTH`] with [`nests_past`], on a thread whose stack holds that depth (lite-dialect's `stack`).

// 2026-11-11 (docs/rust-port/PHASE3_CRATES.md §3): no unsafe code but lite-base's arena and lite-ffi's boundary
#![forbid(unsafe_code)]

mod facts;
mod memo;
mod mir;
mod names;
mod read;
mod stmt;
pub mod swap_refusal;
mod table;
mod write;

pub use facts::{decimal_lit_type, float_lit_type, unscaled};
pub use lite_json::Error;
pub use memo::TypeMemo;
pub use mir::{
    Args, BigDecimal, Bound, Column, Cte, DateFmt, Double, Frame, Hoist, JsonArrayAggKey, Lambda, ListElements,
    NULL_CELL_WIRE, NameQuoting, Offset, OutputCol, PIVOT_SEPARATOR, PivotUsing, Projection, Reducer, SortKey,
    SourceUrl, SqlAgg, SqlExpr, SqlQuery, SqlSelect, SqlSource, SqlType, SqlUnion, SqlWith, StructField,
    StructLitField, TaggedCandidate, TaggedChannel, TaggedSlot, TypeFact, When, Whens, pivot_presented,
};
pub use names::{
    AggFn, CatalogGrid, ColumnKind, DateFmtPart, DatePart, DeclaredKind, FloatLitKind, FrameKind, GridReportPart,
    JoinKind, JsonKind, NullOrder, Origin, ParamValueType, Quantifier, RaiseKind, Reason, Scalar, SourceUrlForm, SqlFn,
    TaggedOrder,
};
pub use read::{
    EXPR_TAGS, SEAM_EXPR_TAGS, read_agg, read_column_type, read_ddl, read_dml, read_expr, read_fact, read_query,
    read_source, read_type,
};
pub use stmt::{Assignment, ColumnType, DdlColumn, SqlDdl, SqlDml};
pub use table::{TYPE_REF_TAG, TYPES_KEY, TypeTable, nests_in_all_past, table_depth};
pub use write::{
    expr_tag, write_agg, write_column_type, write_ddl, write_dml, write_expr, write_fact, write_query, write_source,
    write_type,
};

/// THE MOST LEVELS OF JSON A MIR NESTS, its types' own nesting aside ([`nests_past`] counts them): the depth limit of
/// the dialect seam (lite-dialect's `dispatch`, which refuses a deeper MIR as `java.lang.StackOverflowError`, the
/// class main's Java ends such a tree with).
///
/// Set from MAIN'S MEASURED DEPTH (stage S step S3, `docs/rust-port/sql-fuzz/depth-main.tsv`, SQL_FUZZ.md rounds 3
/// and 4; one Mac, JDK 25.0.4, the suite's default 2 MB thread, a warmed JVM): the deepest tree main's renderers were
/// seen to ANSWER on a shape whose rendering recurses is 52,807 levels of JSON (struct literals, MongoDb; then 41,095:
/// array literals and CTEs in a definition, Trino), and every one of the 29 shapes overflows main's stack at some
/// dialect below 61,703. The limit is the next power of two above the deepest answer, 1.24 times it: Rust answers
/// wherever main answered, and refuses with main's class where main's own stack has ended at every shape measured.
/// (Until this step the limit was 4,096, the depth Java's `PlanJson` reads a plan to, which main's renderers answer
/// far past.)
pub const MAX_DEPTH: usize = 65_536;

/// THE MOST LEVELS OF JSON A MIR NESTS IN ALL, a type's own nesting included (a struct of a struct ..., an array of
/// an array ...): the depth the seam parses a MIR to.
///
/// Main's Java showed NO limit on nested struct types up to the measurement's cap (131,072 nested, 393,223 levels of
/// JSON, answered at every dialect) and answered array types to 131,079 levels: a type is written and compared
/// without the renderer's recursion. The limit is 2^20, 2.67 times the deepest type nest main was asked; a level of a
/// type costs this port 332 to 336 bytes of stack where a level of an expression costs 1,444 to 4,930 (measured,
/// `docs/rust-port/sql-fuzz/s3.rust-stack.tsv`), which is why the two are counted apart.
pub const MAX_JSON_DEPTH: usize = 1 << 20;

/// The tags of the types that hold types (`SqlType`'s array, map and struct): under an object so tagged MirJson's
/// reader reads types alone (or refuses the object where no type stands), so its levels are a type's.
const NESTING_TYPE_TAGS: [&str; 3] = ["array", "map", "struct"];

/// Whether `node` nests more than `most` levels of JSON, the levels under a type that holds types not counted
/// ([`MAX_DEPTH`]'s count; an object or an array is a level, as `lite_json`'s parser counts them). The walk keeps its
/// own list of nodes: it uses no stack of the thread's, whatever the depth.
pub fn nests_past(node: &lite_json::Node, most: usize) -> bool {
    use lite_json::Node;
    let mut left: Vec<(&Node, usize)> = vec![(node, 0)];
    while let Some((at, above)) = left.pop() {
        match at {
            Node::Obj(o) => {
                if above + 1 > most {
                    return true;
                }
                if let Some(Node::Str(tag)) = o.get("_type")
                    && NESTING_TYPE_TAGS.contains(&tag.as_str())
                {
                    continue;
                }
                left.extend(o.iter().map(|(_, v)| (v, above + 1)));
            }
            Node::Arr(items) => {
                if above + 1 > most {
                    return true;
                }
                left.extend(items.iter().map(|v| (v, above + 1)));
            }
            _ => {}
        }
    }
    false
}

#[cfg(test)]
mod tests;
