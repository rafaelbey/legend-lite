// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `AnsiSqlRenderer` as a trait (docs/rust-port/TRIAGE.md D3): each protected hook is a method, its default
//! body the base's, written once as a free function in [`crate::ansi`] -- so a dialect's override that called
//! `super.x(...)` calls `ansi::x(self, ...)`. The base's `final` helpers are free functions of `ansi` only; its
//! `abstract` hooks are the methods without a default. Each hook keeps Java's name in snake case and its parameters
//! in Java's order; where Java passes a record that is a Rust enum variant, the hook takes the variant's fields (or,
//! for a source, the source node).
//!
//! Java's private instance state of the base -- `inlineMode`, the single-line mode a subquery is written in -- is
//! [`AnsiState`], which every dialect object holds (Java's field lived on the dialect object; it is restored around
//! each use, so it never outlives one render).

use crate::ansi;
use crate::refusal::Refusal;
use crate::rewriter::SqlRewriter;
use crate::statement::RenderedStatement;
use crate::writer::{Piece, SqlWriter};
use lite_sql::{
    AggFn, BigDecimal, Bound, Column, ColumnType, Cte, DateFmt, DeclaredKind, Frame, JoinKind, JsonKind, Lambda,
    NameQuoting, OutputCol, ParamValueType, Projection, RaiseKind, Reason, Reducer, Scalar, SortKey, SqlAgg, SqlDdl,
    SqlDml, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource, SqlType, StructField, StructLitField, TypeFact, When,
};
use std::borrow::Cow;
use std::cell::{Cell, RefCell};
use std::collections::HashSet;

/// Java's `Lexicon`: what a backend quotes and how -- its identifier quote character, and the lower-cased words that
/// force quoting of a plain-looking identifier.
#[derive(Debug)]
pub struct Lexicon {
    quote: char,
    reserved: HashSet<&'static str>,
}

impl Lexicon {
    pub fn new(quote: char, reserved: &[&'static str]) -> Lexicon {
        Lexicon {
            quote,
            reserved: reserved.iter().copied().collect(),
        }
    }

    pub fn quote_char(&self) -> char {
        self.quote
    }

    /// The reserved words, in no particular order (Java's `Lexicon.reservedWords()`).
    pub fn reserved_words(&self) -> impl Iterator<Item = &'static str> + '_ {
        self.reserved.iter().copied()
    }

    /// Whether `lower` (a lower-cased word) is reserved.
    pub fn is_reserved(&self, lower: &str) -> bool {
        self.reserved.contains(lower)
    }
}

/// The base renderer's own instance state (Java's `AnsiSqlRenderer` private fields), held by each dialect object.
#[derive(Debug, Default)]
pub struct AnsiState {
    /// Java's `inlineMode`: when set, clause separators render as single spaces.
    pub(crate) inline: Cell<bool>,
    /// Java's `raiseSites` (main's phase D Phase 2, merged 2026-11-30): the raise sites the render under way wrote
    /// (`ansi::site`), numbered as written, or none outside a statement's render. One render at a time per dialect
    /// object, as the inline mode is; the outermost render collects (`ansi::collecting_sites`).
    pub(crate) raise_sites: RefCell<Option<crate::ansi::Sites>>,
    /// Java's `stranger != null` (main's `e1ec68ff6f`; stage R, T4): set while the text under way is one that a
    /// session lite did not set up reads -- here only a statement that goes alone (`ansi::alone`, Java's
    /// `forAStranger(null, ...)`). The other stranger, a text the database keeps (a view's, a function's: Java's
    /// `Kept`), is the deployed views', refused under the swap (ruling 71), so `keptText()` is false everywhere here.
    pub(crate) stranger: Cell<bool>,
    // (`style`, the style the dialect spelled in -- the product's, the edge's upstream style or the tests' harness's,
    // chosen by the seam's spec: gone 2026-12-08 with `upstream.rs`, the owner's ruling 54)
}

/// A plan parameter (`SqlExpr::PlanParam`), its fields borrowed: what the placeholder hooks take.
#[derive(Debug, Clone, Copy)]
pub struct PlanParam<'a> {
    pub name: &'a str,
    /// main's `valueType` (L-B.PlanParam; merged 2026-11-30 at `8d6bc27c5`, its `enumMapFn` gone with it).
    pub value_type: ParamValueType,
    pub optional: bool,
    pub r#type: &'a TypeFact,
    /// main's `declared` (P4, `4793298ba`, merged 2026-11-23), in the type hole's `byValue` place.
    pub declared: Option<DeclaredKind>,
}

impl<'a> PlanParam<'a> {
    /// The parameter `e` is, when it is one.
    pub fn of(e: &'a SqlExpr) -> Option<PlanParam<'a>> {
        match e {
            SqlExpr::PlanParam {
                name,
                value_type,
                optional,
                r#type,
                declared,
            } => Some(PlanParam {
                name,
                value_type: *value_type,
                optional: *optional,
                r#type,
                declared: *declared,
            }),
            _ => None,
        }
    }
}

/// The renderer every dialect is (Java's `AnsiSqlRenderer`): its hooks, each with the base's body as its default.
pub trait AnsiSqlRenderer: Sized {
    // ---- the dialect's own data

    /// The dialect's lexicon (Java's constructor argument, its class's `LEXICON`).
    fn lexicon(&self) -> &Lexicon;

    /// The base's instance state, held by the dialect object.
    fn ansi_state(&self) -> &AnsiState;

    /// Java's `getClass().getSimpleName()`, which some refusals name.
    fn simple_name(&self) -> &'static str;

    /// The database's name, as an error names it ("DuckDB", "Postgres"; Java's `product()`, main's BE audit 5's L5,
    /// merged 2026-11-30): a fact of a raise, never the dialect's class.
    fn product(&self) -> &'static str;

    // ---- the entry points (Java's `SqlDialect` methods, each overridable)

    fn render(&self, query: SqlQuery) -> Result<String, Refusal> {
        ansi::render(self, query)
    }

    fn render_statement(&self, query: SqlQuery) -> Result<RenderedStatement, Refusal> {
        ansi::render_statement(self, query)
    }

    fn render_ddl(&self, ddl: &SqlDdl) -> Result<String, Refusal> {
        ansi::render_ddl(self, ddl)
    }

    fn render_dml(&self, dml: &SqlDml) -> Result<String, Refusal> {
        ansi::render_dml(self, dml)
    }

    fn render_dml_statement(&self, dml: &SqlDml) -> Result<RenderedStatement, Refusal> {
        ansi::render_dml_statement(self, dml)
    }

    /// Whether this printer labels its result's columns (Java's `labelsResults`, main's result labels of
    /// 2026-11-12): every SQL dialect does. An engine-text printer writes legend-engine's own text, whose labels are
    /// its own, and MongoDB's text is a pipeline, whose fields are its projections' names.
    fn labels_results(&self) -> bool {
        true
    }

    // ---- the passes

    /// This dialect's MIR passes, run at render entry (the carrier strategy pass first).
    fn passes(&self) -> Vec<Box<dyn SqlRewriter>>;

    // (spells_float_shortest_text and reads_long_text_once, Java's `spellsFloatShortestText` and `readsLongTextOnce`:
    // gone with FLOAT_SHORTEST_TEXT on main, `3a77e88968`, merged 2026-12-02)

    /// A Float's text (Java's abstract `floatToText`, `FLOAT_TO_TEXT`, main's S311): six decimals, the trailing zeros
    /// trimmed, a whole value keeping one; NaN and the infinities by name -- each dialect's one format call, which every
    /// product dialect writes (no default spelling: an engine-text dialect refuses the call before it reaches here).
    fn float_to_text(&self, w: &mut SqlWriter, x: &SqlExpr) -> Result<(), Refusal> {
        let _ = (w, x);
        Err(Refusal::capability(format!(
            "FLOAT_TO_TEXT reached {}, which writes no Float's text",
            self.simple_name()
        )))
    }

    /// The Float carrier (Java's `exactFloatText`, main's Phase 8): a Float carried as text that must read back as the
    /// same double -- the database's own cast where it reads back (the default), an exact form where it does not.
    /// A parseFloat (Java's `variantAwareCast` where `isParseFloat`, main's Phase 8): a user's cast of a text to a Float,
    /// held to legend-pure's grammar ([`ansi::guarded_parse_float`]) by the dialect's own spelling, else TEXT_NOT_FLOAT
    /// by name. Default: the cast as any other.
    fn parse_float(&self, w: &mut SqlWriter, value: &SqlExpr, target: &SqlType) -> Result<(), Refusal> {
        self.variant_aware_cast(w, value, target, false)
    }

    /// A slot's cast (`Reason.SLOT`, main's at `8d6bc27c5`): Java's variantAwareCast, whose slot arm only ClickHouse
    /// writes (an unused slot of a type it never holds NULL in). Default: the cast as any other.
    fn slot_cast(&self, w: &mut SqlWriter, value: &SqlExpr, target: &SqlType) -> Result<(), Refusal> {
        self.variant_aware_cast(w, value, target, false)
    }

    fn exact_float_text(&self, w: &mut SqlWriter, value: &SqlExpr, target: &SqlType) -> Result<(), Refusal> {
        self.variant_aware_cast(w, value, target, false)
    }

    /// Whether this dialect reads a column stored as `t` other than as the database holds it. A function of the type
    /// alone on every Java dialect (none reads its instance), so the `StoredReads` pass holds it as a plain function.
    fn reads_stored(t: &ColumnType) -> bool {
        ansi::reads_as_text(t)
    }

    fn stored_read(&self, w: &mut SqlWriter, column: &Column, stored: &ColumnType) -> Result<(), Refusal> {
        ansi::stored_read(self, w, column, stored)
    }

    fn huge_int_literal(&self, v: &BigDecimal) -> String {
        ansi::huge_int_literal(v)
    }

    // ---- queries and clause assembly

    fn query(&self, w: &mut SqlWriter, q: &SqlQuery, depth: usize) -> Result<(), Refusal> {
        ansi::query(self, w, q, depth)
    }

    fn select(&self, w: &mut SqlWriter, s: &SqlSelect, depth: usize) -> Result<(), Refusal> {
        ansi::select(self, w, s, depth)
    }

    /// A `sourceUrl` as a complete SELECT by its location's scheme, written into `w` (Java's `sourceUrl(SqlWriter,
    /// String)`): a live source's location is a bound pointer, never the statement's text (main's L6).
    fn source_url(&self, w: &mut SqlWriter, url: &str) -> Result<(), Refusal> {
        let _ = w;
        ansi::source_url(url)
    }

    /// A `sourceUrl` source as a complete SELECT (Java's `sourceUrl(SqlWriter, SourceUrl)`): a `data:` payload where
    /// this dialect reads it itself (its `deliver` answered the bound payload: an override), refused as unread
    /// everywhere else; any other location by its scheme.
    fn source_url_source(&self, w: &mut SqlWriter, u: &lite_sql::SourceUrl) -> Result<(), Refusal> {
        ansi::source_url_source(self, w, u)
    }

    fn supports_qualify(&self) -> bool {
        false
    }

    fn append_qualify(&self, w: &mut SqlWriter, s: &SqlSelect, depth: usize) -> Result<(), Refusal> {
        ansi::append_qualify(self, w, s, depth)
    }

    fn column_ref(&self, c: &Column) -> Result<String, Refusal> {
        ansi::column_ref(self, c)
    }

    fn projection(&self, w: &mut SqlWriter, p: &Projection) -> Result<(), Refusal> {
        ansi::projection(self, w, p)
    }

    fn projection_value(&self, w: &mut SqlWriter, p: &Projection) -> Result<(), Refusal> {
        ansi::projection_value(self, w, p)
    }

    fn projections(&self, w: &mut SqlWriter, ps: &[Projection]) -> Result<(), Refusal> {
        ansi::projections(self, w, ps)
    }

    fn per_key_name(&self, w: &mut SqlWriter, stem: &str) -> Result<(), Refusal> {
        ansi::per_key_name(self, w, stem)
    }

    fn implicit_label(&self, p: &Projection) -> Result<Option<String>, Refusal> {
        ansi::implicit_label(self, p)
    }

    fn sort_key(&self, w: &mut SqlWriter, k: &SortKey) -> Result<(), Refusal> {
        ansi::sort_key(self, w, k)
    }

    /// `s`'s ORDER BY keys, written (Java's `orderByKeys`, main's #150, lean SQL on DuckDB, 2026-12-05): each its
    /// expression here (a dialect whose database reads an ORDER BY name as one of its select's outputs writes a key its
    /// select projects by that projection's name, DuckDB's; as `group_by_keys` is ClickHouse's).
    fn order_by_keys(&self, w: &mut SqlWriter, s: &SqlSelect) -> Result<(), Refusal> {
        ansi::order_by_keys(self, w, s)
    }

    // ---- sources

    fn source(&self, w: &mut SqlWriter, src: &SqlSource, depth: usize) -> Result<(), Refusal> {
        ansi::source(self, w, src, depth)
    }

    fn cte_name(&self, name: &str) -> String {
        name.to_owned()
    }

    fn join_condition<'e>(&self, kind: JoinKind, on: &'e SqlExpr) -> Cow<'e, SqlExpr> {
        let _ = kind;
        Cow::Borrowed(on)
    }

    fn cte_as(&self, c: &Cte) -> String {
        let _ = c;
        " AS (".to_owned()
    }

    fn subselect_source(&self, w: &mut SqlWriter, inner: &SqlQuery, alias: &str, depth: usize) -> Result<(), Refusal> {
        ansi::subselect_source(self, w, inner, alias, depth)
    }

    /// A VALUES source (Java's `valuesSource(writer, v)`: its rows, column names, alias and declared outputs).
    fn values_source(
        &self,
        w: &mut SqlWriter,
        rows: &[Vec<SqlExpr>],
        columns: &[String],
        alias: &str,
        outputs: &[OutputCol],
    ) -> Result<(), Refusal> {
        ansi::values_source(self, w, rows, columns, alias, outputs)
    }

    /// A list's elements with their places (Java's `listElementsSource`, main's #179, merged 2026-12-16 at
    /// `5947f98e7b`): each dialect writes its own form, none inherited; one that has none refuses by name.
    fn list_elements_source(&self, w: &mut SqlWriter, le: &lite_sql::ListElements) -> Result<(), Refusal> {
        let _ = (w, le);
        Err(Refusal::capability(format!(
            "a list's elements with their places reached {}, which writes no form of them",
            self.simple_name()
        )))
    }

    /// The name of a VALUES source's column `i` in its alias list (Java's `valuesColumn`): a label.
    fn values_column(&self, columns: &[String], outputs: &[OutputCol], i: usize) -> String {
        let _ = outputs;
        self.alias_ident(&columns[i])
    }

    /// A PIVOT source (`pivot` is the `SqlSource::Pivot` node).
    fn pivot_source(&self, w: &mut SqlWriter, pivot: &SqlSource, depth: usize) -> Result<(), Refusal> {
        let _ = (w, pivot, depth);
        Err(Refusal::capability("pivot reached a dialect without a PIVOT strategy"))
    }

    fn join_keyword(&self, kind: JoinKind) -> Result<String, Refusal> {
        ansi::join_keyword(self, kind)
    }

    fn as_of_join_clause(&self) -> Result<String, Refusal> {
        Err(Refusal::capability(
            "asOfJoin reached a dialect without an AS-OF strategy",
        ))
    }

    // ---- expressions

    /// Java's `checkedOne(writer, co, parentPrec)`: the check's fields, `stated_size` the size its typed multiplicity
    /// states (main's B1, merged 2026-11-30).
    fn checked_one(
        &self,
        w: &mut SqlWriter,
        list: &SqlExpr,
        scalar_carrier: bool,
        at_least_only: bool,
        stated_size: Option<i32>,
        parent_prec: i32,
    ) -> Result<(), Refusal> {
        ansi::checked_one(self, w, list, scalar_carrier, at_least_only, stated_size, parent_prec)
    }

    fn compact_list(&self, w: &mut SqlWriter, list: &SqlExpr, parent_prec: i32) -> Result<(), Refusal> {
        ansi::compact_list(self, w, list, parent_prec)
    }

    fn expr(&self, w: &mut SqlWriter, e: &SqlExpr, parent_prec: i32) -> Result<(), Refusal> {
        ansi::expr(self, w, e, parent_prec)
    }

    /// The star exclusion's keyword (a dialect without one refuses: Postgres's).
    fn star_except_keyword(&self) -> Result<String, Refusal> {
        Ok("EXCLUDE".to_owned())
    }

    /// The stable row-order column (a dialect without one refuses: Postgres's).
    fn row_order_column(&self) -> Result<String, Refusal> {
        Ok("rowid".to_owned())
    }

    fn membership(&self, w: &mut SqlWriter, needle: &SqlExpr, collection: &SqlExpr) -> Result<(), Refusal> {
        ansi::membership(self, w, needle, collection)
    }

    fn reduce_collection(
        &self,
        w: &mut SqlWriter,
        reducer: AggFn,
        collection: &SqlExpr,
        extras: &[SqlExpr],
    ) -> Result<(), Refusal> {
        let _ = (w, collection, extras);
        Err(Refusal::capability(format!(
            "collection reduction '{reducer}' reached a dialect without a list encoding"
        )))
    }

    fn json_object(&self, w: &mut SqlWriter, kv: &[SqlExpr]) -> Result<(), Refusal> {
        ansi::json_object(self, w, kv)
    }

    fn json_array(&self, w: &mut SqlWriter, elements: &[SqlExpr]) -> Result<(), Refusal> {
        ansi::json_array(self, w, elements)
    }

    fn json_array_agg(&self, w: &mut SqlWriter, value: &SqlExpr, order_keys: &[SortKey]) -> Result<(), Refusal> {
        ansi::json_array_agg(self, w, value, order_keys)
    }

    /// A function call: each dialect decides every `SqlFn` in its own exhaustive match. `r#type` is the call's own
    /// type fact (Java's `c.type()`), which some arms read.
    fn call(
        &self,
        w: &mut SqlWriter,
        r#fn: SqlFn,
        args: &[SqlExpr],
        r#type: &TypeFact,
        parent_prec: i32,
    ) -> Result<(), Refusal>;

    /// THE PRODUCT'S RAISE TEXT (Java's `raiseMessage`, a spelling arm; main's phase D Phase 2, raises as sites, merged
    /// 2026-11-30): the bare token of the raise's site (`ansi::site`), its kind and operands the statement's site
    /// table's, never its text -- except a user's fail, its own message.
    fn raise_message(&self, kind: RaiseKind, operands: &[SqlExpr]) -> Result<SqlExpr, Refusal> {
        ansi::site(self, kind, operands)
    }

    /// Java's `writesLeadingMinus`: whether `x`'s text starts with a minus (a predicate over the written text, which a
    /// negation reads: `ansi::negation`).
    fn writes_leading_minus(&self, x: &SqlExpr) -> bool {
        ansi::writes_leading_minus(self, x)
    }

    /// A raise written as a CASE's branch whose other branches are `slot` (Java's `raiseAs`): the raise itself here; a
    /// database whose raise has a type of its own (Postgres: text) types it as the slot, so the branches unify.
    fn raise_as(&self, w: &mut SqlWriter, raise: &SqlExpr, slot: &SqlType) -> Result<(), Refusal> {
        let _ = slot;
        self.expr(w, raise, 0)
    }

    fn max_function_arguments(&self) -> usize {
        // Java's Integer.MAX_VALUE: no limit
        i32::MAX as usize
    }

    /// A JSON kind's name as this dialect's `JSON_TYPE` answers it.
    fn json_kind_name(&self, kind: JsonKind) -> Result<String, Refusal>;

    /// A type's name as this dialect's `TYPEOF` answers it.
    fn typeof_name(&self, scalar: Scalar) -> Result<String, Refusal>;

    fn hash_signed(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, a);
        Err(Refusal::capability(
            "signed 64-bit hashCode reached a dialect without a spelling",
        ))
    }

    fn round_half_even(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, a);
        Err(Refusal::capability(
            "banker's ROUND reached a dialect without a spelling",
        ))
    }

    fn bit_op(&self, w: &mut SqlWriter, r#fn: SqlFn, a: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, a);
        Err(Refusal::capability(format!(
            "{fn} reached a dialect without bit-op support"
        )))
    }

    fn variant_construct(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, a);
        Err(Refusal::capability("toVariant reached a dialect without JSON support"))
    }

    /// A fold (`fold` is the `SqlExpr::FoldCall` node: Java's record, its type fact with it).
    fn fold_call(&self, w: &mut SqlWriter, fold: &SqlExpr) -> Result<(), Refusal> {
        let _ = (w, fold);
        Err(Refusal::capability("fold reached a dialect without a fold encoding"))
    }

    fn list_exists(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, args);
        Err(Refusal::capability(
            "collection exists reached a dialect without a list-predicate encoding",
        ))
    }

    fn all_distinct(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, args);
        Err(Refusal::capability(
            "collection isDistinct reached a dialect without a list encoding",
        ))
    }

    fn list_for_all(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, args);
        Err(Refusal::capability(
            "collection forAll reached a dialect without a list-predicate encoding",
        ))
    }

    fn list_call(&self, w: &mut SqlWriter, r#fn: SqlFn, args: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, args);
        Err(Refusal::capability(format!(
            "{fn} reached a dialect without a list encoding"
        )))
    }

    fn split_part_call(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, args);
        Err(Refusal::capability(
            "PURE_SPLIT_PART reached a dialect without a spelling",
        ))
    }

    fn unnest_projection(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, args);
        Err(Refusal::capability(
            "UNNEST reached a dialect without an unnest placement",
        ))
    }

    fn variant_elements(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, args);
        Err(Refusal::capability(
            "variant navigation reached a dialect without JSON support",
        ))
    }

    fn variant_get(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        ansi::variant_get(self, w, args)
    }

    fn struct_insert(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, args);
        Err(Refusal::capability(
            "struct_insert reached a dialect without struct support",
        ))
    }

    fn lambda(&self, w: &mut SqlWriter, l: &Lambda) -> Result<(), Refusal> {
        let _ = (w, l);
        Err(Refusal::capability("a lambda reached a dialect without lambda support"))
    }

    fn variant_aware_cast(
        &self,
        w: &mut SqlWriter,
        value: &SqlExpr,
        target: &SqlType,
        conform: bool,
    ) -> Result<(), Refusal> {
        ansi::variant_aware_cast(self, w, value, target, conform)
    }

    /// Java's `anySession()` (main's `e1ec68ff6f`): whether a session that lite did not set up reads the text under
    /// way -- a statement that goes alone (`renderAlone`): it then says what any other leaves to its session's
    /// settings.
    fn any_session(&self) -> bool {
        self.ansi_state().stranger.get()
    }

    /// Whether this dialect writes the cast of `value` to `target` (`from`: the value's type, none where the tree
    /// holds none) by a format of its own in a text any session reads: the condition of Java's `keptTextCast`
    /// override, asked before [`AnsiSqlRenderer::kept_text_cast`] writes it. The base has no such form (Java's
    /// `keptTextCast` is `runCast`): the cast is written as a statement of a run writes it.
    fn writes_kept_text_cast(&self, value: &SqlExpr, target: &SqlType, from: Option<&SqlType>) -> bool {
        let _ = (value, target, from);
        false
    }

    /// Java's `keptTextCast`, for a cast [`AnsiSqlRenderer::writes_kept_text_cast`] answered for: a cast between text
    /// and a date or a time, by a format of this dialect's own, whatever its session's settings.
    fn kept_text_cast(
        &self,
        w: &mut SqlWriter,
        value: &SqlExpr,
        target: &SqlType,
        from: Option<&SqlType>,
    ) -> Result<(), Refusal> {
        let _ = (w, value, target, from);
        Err(Refusal::illegal_state(
            "a dialect that writes no cast by a format of its own was asked for one",
        ))
    }

    /// Java's `judgesAsHeld` (register S399, main's 2026-11-22, merged 2026-11-30): whether a cast is the judge's
    /// instant of a value the database already types as a date-time, compared as the database holds it, never cast.
    fn judges_as_held(&self, value: &SqlExpr, target: &SqlType, reason: Reason) -> bool {
        ansi::judges_as_held(value, target, reason)
    }

    /// A cast of the judge's reason (`JUDGE` or `JUDGE_NANOS`) that is not compared as held: Java's `variantAwareCast`,
    /// whose judged arms a dialect writes first (DuckDB's, H2's, SQLite's; register S399); any other dialect's, and any
    /// other target, as `variant_aware_cast` writes it.
    fn judged_cast(&self, w: &mut SqlWriter, value: &SqlExpr, target: &SqlType, reason: Reason) -> Result<(), Refusal> {
        let _ = reason;
        self.variant_aware_cast(w, value, target, false)
    }

    /// A statement's condition -- its WHERE, its HAVING, a join's ON, a CASE's WHEN -- where the database requires a
    /// boolean (Java's `condition`, main's 2026-11): the expression as any other unless the dialect writes one there
    /// otherwise.
    fn condition(&self, w: &mut SqlWriter, e: &SqlExpr) -> Result<(), Refusal> {
        ansi::condition(self, w, e)
    }

    /// A value where a boolean is required -- a condition, an operand of AND or OR, NOT's -- at precedence `prec`
    /// (Java's `booleanOperand`): the expression as any other unless the dialect writes one there otherwise.
    fn boolean_operand(&self, w: &mut SqlWriter, e: &SqlExpr, prec: i32) -> Result<(), Refusal> {
        ansi::boolean_operand(self, w, e, prec)
    }

    /// `s`'s GROUP BY keys, written (Java's `groupByKeys`): each its expression here.
    fn group_by_keys(&self, w: &mut SqlWriter, s: &SqlSelect) -> Result<(), Refusal> {
        ansi::group_by_keys(self, w, s)
    }

    // ---- window, aggregate, case

    /// A CASE; `r#type` is its own type fact (Java's `c.type()`).
    fn case_expr(
        &self,
        w: &mut SqlWriter,
        whens: &[When],
        otherwise: Option<&SqlExpr>,
        r#type: &TypeFact,
    ) -> Result<(), Refusal> {
        let _ = r#type;
        ansi::case_expr(self, w, whens, otherwise)
    }

    fn window_call(
        &self,
        w: &mut SqlWriter,
        r#fn: &SqlAgg,
        partition_by: &[SqlExpr],
        order_by: &[SortKey],
        frame: Option<&Frame>,
    ) -> Result<(), Refusal> {
        ansi::window_call(self, w, r#fn, partition_by, order_by, frame)
    }

    fn keyword(&self, keyword: &str) -> String {
        keyword.to_owned()
    }

    fn aggregate_name(&self, r#fn: AggFn) -> String {
        r#fn.as_str().to_owned()
    }

    /// A window frame bound (a dialect may refuse one it cannot spell: Postgres's interval units).
    fn bound(&self, b: &Bound) -> Result<String, Refusal> {
        ansi::bound(self, b)
    }

    /// Each dialect names every aggregate itself.
    fn reducer(&self, w: &mut SqlWriter, r: &Reducer) -> Result<(), Refusal>;

    /// A catalog grid's query (`catalog` is the `SqlSource::Catalog` node).
    fn catalog(&self, w: &mut SqlWriter, catalog: &SqlSource) -> Result<(), Refusal> {
        ansi::catalog(self, w, catalog)
    }

    /// A CSV file's load (Java's `csvLoad`, main's A3): refused by the base; a database that reads a file spells its
    /// reader over the runner's copy (DuckDB's `read_csv`, H2's `CSVREAD`).
    fn csv_load(&self, load: &SqlDml) -> Result<crate::dialect::CsvLoad, Refusal> {
        ansi::csv_load(self, load)
    }

    /// Whether this dialect writes a raw grid's report (Java's `writesGridReports`, main's 2026-10-30): one whose
    /// database is measured to answer it; every other refuses it by name.
    fn writes_grid_reports(&self) -> bool {
        false
    }

    /// `value` carried as this database's JSON, its kind the JSON's (a raw grid's cell; Java's `variantOf`): refused
    /// unless the dialect writes one.
    fn variant_of(&self, w: &mut SqlWriter, value: Piece<'_>) -> Result<(), Refusal> {
        let _ = (w, value);
        Err(Refusal::capability(
            "a raw grid's cells as values reached a dialect without a JSON carrier for them",
        ))
    }

    /// A list of `cell`, one copy per column of the grid's report (a per-key region), in this database's list spelling
    /// (Java's `arrayOfCells`): refused unless the dialect writes one.
    fn array_of_cells(&self, w: &mut SqlWriter, cell: Piece<'_>) -> Result<(), Refusal> {
        let _ = (w, cell);
        Err(Refusal::capability(
            "a raw grid's rows as lists of their cells reached a dialect without a list of JSON values",
        ))
    }

    fn agg_order_null_placement(&self, k: &SortKey) -> String {
        ansi::agg_order_null_placement(k)
    }

    // ---- lexical extension points

    /// A string literal (a dialect may refuse one its text type cannot hold: Postgres's NUL).
    fn string_lit(&self, value: &str) -> Result<String, Refusal> {
        Ok(ansi::string_lit(value))
    }

    fn bool_lit(&self, value: bool) -> String {
        if value { "TRUE" } else { "FALSE" }.to_owned()
    }

    /// A date literal (a dialect may refuse one its dates cannot hold: ClickHouse's years past 1900 to 2299).
    fn date_lit(&self, iso: &str) -> Result<String, Refusal> {
        Ok(format!("DATE '{iso}'"))
    }

    /// A date-time literal (a dialect may refuse one its dates cannot hold: ClickHouse's).
    fn timestamp_lit(&self, iso: &str) -> Result<String, Refusal> {
        Ok(format!("TIMESTAMP '{iso}'"))
    }

    fn time_lit(&self, iso: &str) -> Result<String, Refusal> {
        Ok(format!("TIME '{iso}'"))
    }

    fn array_lit(&self, w: &mut SqlWriter, elements: &[SqlExpr]) -> Result<(), Refusal> {
        let _ = (w, elements);
        Err(Refusal::capability(
            "an array literal reached a dialect without array support",
        ))
    }

    fn struct_lit(&self, w: &mut SqlWriter, fields: &[StructLitField]) -> Result<(), Refusal> {
        ansi::struct_lit(self, w, fields)
    }

    /// A struct's field read; `r#type` is the read's own type fact (Java's `g.type()`: not a function of its source
    /// alone, a builder may have given it).
    fn struct_get(&self, w: &mut SqlWriter, source: &SqlExpr, field: &str, r#type: &TypeFact) -> Result<(), Refusal> {
        let _ = r#type;
        ansi::struct_get(self, w, source, field)
    }

    /// A scalar type's name: each dialect decides every scalar, a name or a refusal.
    fn scalar_type_name(&self, s: Scalar) -> Result<String, Refusal>;

    /// A list type's name (a dialect may refuse one its arrays cannot hold: BigQuery's list of lists).
    fn array_type_name(&self, element: &str) -> Result<String, Refusal> {
        Ok(format!("{element}[]"))
    }

    fn map_type_name(&self, key: &str, value: &str) -> String {
        format!("MAP({key}, {value})")
    }

    /// A struct type's spelling, or its refusal where the database has none.
    fn struct_type_name(&self, fields: &[StructField]) -> Result<String, Refusal>;

    /// The date-format spelling: each dialect writes its own vocabulary.
    fn format_text(&self, parts: &[DateFmt]) -> Result<String, Refusal>;

    fn infix_pad(&self, r#fn: SqlFn) -> String {
        let _ = r#fn;
        " ".to_owned()
    }

    fn placeholder(&self, w: &mut SqlWriter, p: &PlanParam<'_>) -> Result<(), Refusal> {
        ansi::placeholder(self, w, p)
    }

    /// The SQL type a placeholder of a parameter declared `kind` is cast to, and whether its value is bound as its
    /// text (Java's `parameterType`, main's P4); `Ok(None)` where the value is bound bare. The base refuses a Date and a
    /// DateTime by name: each dialect writes its own.
    fn parameter_type(&self, kind: DeclaredKind) -> Result<Option<ansi::ParameterType>, Refusal> {
        ansi::parameter_type(self, kind)
    }

    /// The digits of a second this database's date-time LITERAL keeps (Java's abstract `literalFractionDigits`, main's
    /// S181): a literal with more is refused at planning ([`ansi::kept_fraction`]). Each dialect states its own.
    fn literal_fraction_digits(&self) -> i32;

    fn table_name(&self, name: &str, quoting: NameQuoting) -> String {
        ansi::table_name(self, name, quoting)
    }

    /// A column's name at a reference (a dialect may refuse one it cannot spell: H2's origin-less column).
    fn column_name(&self, c: &Column) -> Result<String, Refusal> {
        Ok(ansi::column_name(self, c))
    }

    fn delimited(&self, name: &str) -> String {
        ansi::delimited(self, name)
    }

    /// `name` escaped for the inside of a delimited identifier, as this database's lexer reads one (Java's
    /// `delimitedBody`, main's ruling of 2026-11-13): the quote doubled; a dialect whose lexer reads a backslash escape
    /// there overrides it (ClickHouse, BigQuery).
    /// (The name itself where nothing in it is escaped: no copy made of it.)
    fn delimited_body<'n>(&self, name: &'n str) -> Cow<'n, str> {
        ansi::delimited_body(self, name)
    }

    fn star_except_name(&self, name: &str) -> String {
        self.delimited(name)
    }

    fn alias_ident(&self, name: &str) -> String {
        self.ident(name)
    }

    // ---- the store writes

    /// `dml` is a `SqlDml::InsertSelect`.
    fn insert_select(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        let _ = dml;
        Err(ansi::unmeasured_write(self, "an INSERT of a query's rows"))
    }

    /// `dml` is a `SqlDml::Update`.
    fn update(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        let _ = dml;
        Err(ansi::unmeasured_write(self, "an UPDATE"))
    }

    /// `dml` is a `SqlDml::DeleteWhere`.
    fn delete_where(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        let _ = dml;
        Err(ansi::unmeasured_write(self, "a DELETE ... WHERE"))
    }

    /// `dml` is a `SqlDml::Merge`.
    fn merge(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        let _ = dml;
        Err(ansi::unmeasured_write(self, "a MERGE"))
    }

    /// Java's `tableAs(ct)` (main's `8e28de26d`, merged 2026-11-23): a host's table holding a query's rows, `dml` a
    /// `SqlDml::CreateTableAs` -- refused unless the dialect's database is measured to run `createTableAs` (every host
    /// copies into its own DuckDB).
    fn table_as(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        let _ = dml;
        Err(Refusal::capability(format!(
            "a snapshot's copy (CREATE TABLE ... AS) on {}: no spelling measured on its database (every host copies \
             into its own DuckDB)",
            self.simple_name()
        )))
    }

    /// `dml` is a `SqlDml::CreateTempTableAs`.
    fn temp_table_as(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        let _ = dml;
        Err(Refusal::capability(format!(
            "a temporary table from a query (CREATE TEMPORARY TABLE ... AS) on {}: no spelling measured on its \
             database (the test-data generator's sessions are H2, DuckDB and SQLite)",
            self.simple_name()
        )))
    }

    // ---- DDL

    fn stored_name(&self, name: &str, declared_quoted: bool) -> String {
        if declared_quoted {
            self.delimited(name)
        } else {
            self.physical_name(name)
        }
    }

    /// A store column's declared type as this database spells it in DDL.
    fn ddl_type(&self, t: &ColumnType) -> Result<String, Refusal>;

    fn ddl_identifier(&self, name: &str, declared_quoted: bool) -> String {
        if declared_quoted {
            self.delimited(name)
        } else {
            self.ident(name)
        }
    }

    fn insert_column_name(&self, name: &str, declared_quoted: bool) -> String {
        self.ddl_identifier(name, declared_quoted)
    }

    fn ddl_key_identifier(&self, name: &str, declared_quoted: bool) -> String {
        self.ddl_identifier(name, declared_quoted)
    }

    /// `columns` as a table's column list (Java's `ddlColumns`).
    fn ddl_columns(&self, columns: &[lite_sql::DdlColumn]) -> Result<String, Refusal> {
        ansi::ddl_columns(self, columns)
    }

    /// What a CREATE TABLE writes after its columns, before its `;` (Java's `ddlTableOptions`, `ct` a
    /// `SqlDdl::CreateTable`): nothing here (a dialect whose database needs a table's engine said, ClickHouse's, writes
    /// it).
    fn ddl_table_options(&self, ct: &SqlDdl) -> String {
        let _ = ct;
        String::new()
    }

    /// A schema's creation (Java's `createSchema`, main's #153): the ANSI statement here, `IF NOT EXISTS` only where it
    /// says it; a database whose creation does more than create writes its own (Snowflake's moves the session into the
    /// new schema).
    fn create_schema(&self, schema: &str, quoted: bool, if_not_exists: bool) -> Result<String, Refusal> {
        Ok(ansi::create_schema(self, schema, quoted, if_not_exists))
    }

    /// A schema's drop with what it holds (Java's `dropSchema`, main's #153): the ANSI statement here; a database whose
    /// schema is dropped whole without the word writes its own (MariaDB's, a schema being a database).
    fn drop_schema(&self, schema: &str, quoted: bool) -> Result<String, Refusal> {
        Ok(ansi::drop_schema(self, schema, quoted))
    }

    /// The words that drop a session's own table, before its name (Java's `dropTemporaryTable`): the plain drop here;
    /// a dialect whose plain drop falls through to the database's table (ClickHouse's) names it.
    fn drop_temporary_table(&self) -> String {
        "Drop table if exists ".to_owned()
    }

    fn ddl_column_separator(&self) -> String {
        ", ".to_owned()
    }

    fn ddl_nullability(&self, not_null: bool) -> String {
        if not_null { " NOT NULL" } else { " NULL" }.to_owned()
    }

    fn physical_name(&self, name: &str) -> String {
        self.ident(name)
    }

    fn ident(&self, name: &str) -> String {
        ansi::ident(self, name)
    }

    fn nl(&self, w: &mut SqlWriter, depth: usize) {
        ansi::nl(self, w, depth)
    }

    /// A Float literal of the DOUBLE fact (Java's `floatLiteral`, main's S20 at `8d6bc27c5`): the double's shortest
    /// digits in exponent form (`1.5E0`), which DuckDB, Trino and Databricks read as a DOUBLE; a dialect whose exponent
    /// literal is no DOUBLE spells its own. Not finite: the plain form.
    fn float_literal(&self, v: f64) -> Result<String, Refusal> {
        ansi::float_literal(v)
    }

    /// A Float literal of any other fact (Java's `decimalFloatLiteral`): its plain digits, a DECIMAL of them, or an
    /// extreme magnitude in exponent form (the numeric charter's Rule 1).
    fn decimal_float_literal(&self, v: f64) -> Result<String, Refusal> {
        crate::java::plain_float(v)
    }

    /// A Float literal of the DECIMAL kind as a double where an operator needs one (Java's `floatLiteralAsDouble`):
    /// `CAST(x AS DOUBLE)`; DuckDB writes the double itself.
    fn float_literal_as_double(&self, w: &mut SqlWriter, f: &SqlExpr) -> Result<(), Refusal> {
        w.append("CAST(").expr(self, f, 0)?.append(" AS DOUBLE)");
        Ok(())
    }
}
