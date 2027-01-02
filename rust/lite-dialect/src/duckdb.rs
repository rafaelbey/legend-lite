// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `DuckDb` (`core/src/main/java/com/legend/sql/dialect/DuckDb.java`): the base renderer plus DuckDB's own
//! capabilities and idioms -- native QUALIFY, native PIVOT, ASOF joins, list lambdas, bracket array literals, the
//! `->`/`->>` JSON operators -- and, as its [`crate::SqlDialect`], its catalog decisions, host operations and session
//! facts (the trait is implemented by its path, so a method call here never has two traits to choose from).

use crate::ansi::{self, part};
use crate::catalog::{self, TypeCode, Types};
use crate::catalog_model::{CatalogColumn, CatalogRules, CatalogType, Conversion, sql_ident};
use crate::dialect::KeysSnapshot;
use crate::duckdb_spellings as spellings;
use crate::host_ops::{DuckDbHostOperations, HostOperations};
use crate::passes::duckdb_passes;
use crate::refusal::{Refusal, arg, tail};
use crate::renderer::{AnsiSqlRenderer, AnsiState, Lexicon};
use crate::rewriter::SqlRewriter;
use crate::statement::RenderedStatement;
use crate::writer::SqlWriter;
use lite_sql::{
    AggFn, Column, ColumnKind, ColumnType, Cte, DateFmt, DateFmtPart, DatePart, DeclaredKind, JoinKind, JsonKind,
    Lambda, Origin, Projection, Reducer, Scalar, SqlDdl, SqlDml, SqlExpr, SqlFn, SqlQuery, SqlSelect, SqlSource,
    SqlType, StructField, StructLitField, TypeFact,
};
use std::borrow::Cow;
use std::sync::LazyLock;

/// The DuckDB dialect: one per dump entry, as Java's `new DuckDb()`.
#[derive(Debug, Default)]
pub struct DuckDb {
    ansi: AnsiState,
}

/// Java's `DuckDb.CAPS`: every collection capability.
pub const CAPS: crate::carrier::Caps = crate::carrier::Caps {
    native_lists: true,
    correlated_explode: true,
    json_carrier: true,
    native_full_outer: true,
};

impl DuckDb {
    pub fn new() -> DuckDb {
        DuckDb::default()
    }
}

/// DuckDB's lexicon ([`LEXICON`]).
pub fn lexicon() -> &'static Lexicon {
    &LEXICON
}

/// Every keyword DuckDB will not take as a table or column name (its `reserved` and `type_function` categories of
/// `duckdb_keywords()`), and a few more DML words besides: Java's `DuckDb.LEXICON`.
static LEXICON: LazyLock<Lexicon> = LazyLock::new(|| {
    Lexicon::new(
        '"',
        &[
            "all",
            "analyse",
            "analyze",
            "and",
            "anti",
            "any",
            "array",
            "as",
            "asc",
            "asof",
            "asymmetric",
            "at",
            "authorization",
            "between",
            "binary",
            "both",
            "by",
            "case",
            "cast",
            "check",
            "collate",
            "collation",
            "column",
            "columns",
            "concurrently",
            "constraint",
            "create",
            "cross",
            "default",
            "deferrable",
            "delete",
            "desc",
            "describe",
            "distinct",
            "do",
            "drop",
            "else",
            "end",
            "except",
            "exists",
            "false",
            "fetch",
            "for",
            "foreign",
            "freeze",
            "from",
            "full",
            "generated",
            "glob",
            "group",
            "having",
            "ilike",
            "in",
            "initially",
            "inner",
            "insert",
            "intersect",
            "into",
            "is",
            "isnull",
            "join",
            "lambda",
            "lateral",
            "leading",
            "left",
            "like",
            "limit",
            "map",
            "natural",
            "not",
            "notnull",
            "null",
            "offset",
            "on",
            "only",
            "or",
            "order",
            "outer",
            "overlaps",
            "pivot",
            "pivot_longer",
            "pivot_wider",
            "placing",
            "positional",
            "primary",
            "qualify",
            "references",
            "returning",
            "right",
            "select",
            "semi",
            "show",
            "similar",
            "some",
            "struct",
            "summarize",
            "symmetric",
            "table",
            "tablesample",
            "then",
            "to",
            "trailing",
            "true",
            "try_cast",
            "union",
            "unique",
            "unpack",
            "unpivot",
            "update",
            "using",
            "values",
            "variadic",
            "verbose",
            "when",
            "where",
            "window",
            "with",
        ],
    )
});

/// DuckDB's catalog names a column's type as its JDBC driver does; each name's `java.sql.Types` code is the
/// driver's (REAL is FLOAT there).
static CATALOG_GRID_TYPES: Types = Types {
    type_name: "data_type",
    type_key: "CASE WHEN data_type LIKE 'DECIMAL%' THEN 'DECIMAL' ELSE data_type END",
    codes: &[
        ("INTEGER", TypeCode::Integer),
        ("VARCHAR", TypeCode::Varchar),
        ("BIGINT", TypeCode::Bigint),
        ("SMALLINT", TypeCode::Smallint),
        ("TINYINT", TypeCode::Tinyint),
        ("DOUBLE", TypeCode::Double),
        ("FLOAT", TypeCode::Float),
        ("DECIMAL", TypeCode::Decimal),
        ("DATE", TypeCode::Date),
        ("TIMESTAMP", TypeCode::Timestamp),
        ("BOOLEAN", TypeCode::Boolean),
        ("TIME", TypeCode::Time),
        ("TIMESTAMP WITH TIME ZONE", TypeCode::TimestampWithTimezone),
        ("BLOB", TypeCode::Blob),
    ],
};

/// Into `out`, `e`'s conjuncts under AND.
fn conjuncts<'e>(e: &'e SqlExpr, out: &mut Vec<&'e SqlExpr>) {
    match e {
        SqlExpr::Call {
            r#fn: SqlFn::And, args, ..
        } => args.iter().for_each(|a| conjuncts(a, out)),
        other => out.push(other),
    }
}

/// The comparisons that are never TRUE for a NULL operand.
fn is_comparison(f: SqlFn) -> bool {
    matches!(
        f,
        SqlFn::Equal | SqlFn::NotEqual | SqlFn::Less | SqlFn::LessEqual | SqlFn::Greater | SqlFn::GreaterEqual
    )
}

/// A stored Variant column: navigation reads it as it is, a whole value used as-is is read as JSON.
fn stored_variant(e: &SqlExpr) -> bool {
    match e {
        SqlExpr::Column(c) => stored_variant_column(c),
        _ => false,
    }
}

fn stored_variant_column(c: &Column) -> bool {
    matches!(c.origin, Some(Origin::Physical | Origin::PhysicalQuoted))
        && matches!(
            c.r#type,
            TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Json),
                ..
            }
        )
}

impl DuckDb {
    /// `e`, refused by name where it is a literal with a nonzero digit past the microsecond, which `place` keeps no
    /// more of (Java's `microsecondsOnly`, main's S181: never cut; measured on 1.5.6, `date_add` and `+ INTERVAL` over a
    /// `TIMESTAMP_NS` answer microseconds, and a cast to `TIMESTAMP` cuts).
    fn microseconds_only<'e>(&self, e: &'e SqlExpr, place: &str) -> Result<&'e SqlExpr, Refusal> {
        if let SqlExpr::TimestampLit { iso, .. } = e
            && self.timestamp_lit(iso)?.starts_with("TIMESTAMP_NS")
        {
            return Err(Refusal::capability(format!(
                "the date-time {iso} has a digit past the microsecond, which {place} on DuckDB keeps no more of (6): \
                 refused, never cut (S181)"
            )));
        }
        Ok(e)
    }

    /// `strftime`, its format split after `%n` when more of it follows (DuckDB 1.5.5 writes nine fraction digits with
    /// a wrong length when the format goes on).
    fn strftime(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        if args.len() == 2
            && let SqlExpr::FormatLit { parts, .. } = &args[1]
            && let Some(nano) = parts.iter().position(|p| *p == DateFmt::Part(DateFmtPart::SubsecNano))
            && nano < parts.len() - 1
        {
            let tail = &parts[nano + 1..];
            let format = |parts: &[DateFmt]| SqlExpr::FormatLit {
                parts: parts.to_vec(),
                r#type: TypeFact::Unknown,
            };
            // `w.function(self, "strftime", &[x, format])` with the operand written where it stands: a copy of it
            // into a list of two was a copy of the rest of the nest at every level of a nest of these calls, the
            // square of the nest (MEASURED, stage S step S4, DATETIME_TO_TEXT nested through its operand, DuckDb
            // query.render natively: 29, 111, 434, 1,722, 6,861 MiB at 250, 500, 1,000, 2,000, 4,000 levels; the
            // mutation test's case 118919, x5,000: 10,748 MiB in 13 s)
            let strftime = |w: &mut SqlWriter, format: &SqlExpr| -> Result<(), Refusal> {
                w.append("strftime(");
                w.within()?;
                self.expr(w, &args[0], 0)?;
                w.append(", ");
                w.within()?;
                self.expr(w, format, 0)?;
                w.append(")");
                Ok(())
            };
            w.append("(");
            strftime(w, &format(&parts[..=nano]))?;
            w.append(" || ");
            if tail.iter().all(|p| matches!(p, DateFmt::Text { .. })) {
                w.expr(self, &format(tail), 0)?;
            } else {
                strftime(w, &format(tail))?;
            }
            w.append(")");
            return Ok(());
        }
        w.function(self, "strftime", args)?;
        Ok(())
    }

    /// The `ACOS` and `ASIN` arms: NaN outside the domain, as the engine's H2; NULL stays NULL (main's: `WHEN (x) IS
    /// NOT NULL THEN NaN`).
    fn domain_guarded(&self, w: &mut SqlWriter, f: &str, a: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("(CASE WHEN (")
            .expr(self, arg(a, 0)?, 0)?
            .append(") BETWEEN -1 AND 1 THEN ")
            .append(f)
            .append("(");
        w.expr(self, arg(a, 0)?, 0)?.append(") WHEN (");
        w.expr(self, arg(a, 0)?, 0)?
            .append(") IS NOT NULL THEN 'NaN'::DOUBLE END)");
        Ok(())
    }

    /// len(DOUBLE): a non-literal argument stringified first, as the engine's implicit varchar coercion.
    fn length_arm(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        if matches!(arg(args, 0)?, SqlExpr::StringLit { .. }) {
            w.function(self, "length", args)?;
        } else {
            w.append("length(CAST(")
                .expr(self, &args[0], 0)?
                .append(" AS VARCHAR))");
        }
        Ok(())
    }

    /// date_trunc('day', ts) cast back to the TIMESTAMP the engine's H2 keeps; the coarser parts stay DATE.
    fn date_trunc_arm(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let p = part(arg(args, 0)?)?;
        let spelled = self.string_lit(spellings::date_part(p))?;
        if part(arg(args, 0)?)? == DatePart::Day {
            w.append("CAST(");
            ansi::date_trunc_date_grained(self, w, args, &spelled)?;
            w.append(" AS TIMESTAMP)");
            return Ok(());
        }
        ansi::date_trunc_date_grained(self, w, args, &spelled)
    }

    fn list_predicate(
        &self,
        w: &mut SqlWriter,
        args: &[SqlExpr],
        agg: &str,
        empty_default: bool,
    ) -> Result<(), Refusal> {
        w.append("coalesce(")
            .append(agg)
            .append("(")
            .function(self, "list_transform", args)?
            .append("), ");
        let default = self.bool_lit(empty_default);
        w.append(&default).append(")");
        Ok(())
    }

    /// The operand of a navigation: a stored Variant column as it is.
    fn navigated(&self, w: &mut SqlWriter, e: &SqlExpr) -> Result<(), Refusal> {
        match e {
            SqlExpr::Column(c) if stored_variant_column(c) => {
                let text = ansi::column_ref(self, c)?;
                w.append(&text);
                Ok(())
            }
            _ => self.expr(w, e, 7),
        }
    }

    /// A NULL-valued field spells its declared slot type; a literal-built value under a BIGINT slot does too.
    fn struct_field_value(&self, w: &mut SqlWriter, f: &StructLitField) -> Result<(), Refusal> {
        if let Some(declared) = &f.declared
            && (matches!(f.value.r#type(), TypeFact::Bottom)
                || *declared == SqlType::Scalar(Scalar::Bigint)
                    && !matches!(f.value, SqlExpr::Column(_))
                    && !matches!(f.value, SqlExpr::Cast { .. }))
        {
            w.append("CAST(").expr(self, &f.value, 0)?.append(" AS ");
            let t = ansi::cast_type_name(self, declared)?;
            w.append(&t).append(")");
            return Ok(());
        }
        self.expr(w, &f.value, 0)
    }
}

/// Java's `holdsASubquery`: whether what DuckDB WRITES of a lambda's body holds a sub-query -- of the "same values"
/// instruction its two list values alone (`same_lists`), the two sides' rows that ride with it never written here.
fn holds_a_subquery(e: &SqlExpr) -> bool {
    match e {
        SqlExpr::ScalarSubquery { .. }
        | SqlExpr::Exists { .. }
        | SqlExpr::InSubquery { .. }
        | SqlExpr::Quantified { .. } => true,
        SqlExpr::Call {
            r#fn: SqlFn::SameInOrder | SqlFn::SameInAnyOrder,
            args,
            ..
        } if args.len() == 4 => args[..2].iter().any(holds_a_subquery),
        other => crate::typing::any_child(other, holds_a_subquery),
    }
}

/// Java's `decimalProductWidened` (main's D1, 2026-11-17, FloatAndDecimalTest): a product of two Decimals whose digits
/// together pass 18 -- which DuckDB keeps a DECIMAL(18) when both operands fit 18 digits, raising "Overflow in
/// multiplication of DECIMAL(18)" for a value Pure computes exactly -- with a DECIMAL(38) one before them,
/// `CAST(1 AS DECIMAL(38,0)) * x * y`; any other product as written (none).
fn decimal_product_widened(a: &[SqlExpr]) -> Option<Vec<SqlExpr>> {
    let decimal_of = |e: &SqlExpr| match e.r#type() {
        TypeFact::Typed {
            r#type: SqlType::Decimal { precision, .. },
            ..
        } => Some(*precision),
        _ => None,
    };
    if a.len() == 2
        && let (Some(x), Some(y)) = (decimal_of(&a[0]), decimal_of(&a[1]))
        && x + y > 18
    {
        let wide = crate::build::cast_reason(
            crate::build::int_lit(1),
            SqlType::Decimal {
                precision: 38,
                scale: 0,
            },
            lite_sql::Reason::Operator,
        );
        return Some(vec![wide, a[0].clone(), a[1].clone()]);
    }
    None
}

impl AnsiSqlRenderer for DuckDb {
    /// A Float parsed from text (main's Phase 8): DuckDB's CAST accepts forms legend-pure raises on, so the text is held
    /// to legend-pure's grammar as its compiled mode reads it, any other raising TEXT_NOT_FLOAT (after the navigation
    /// and stored-variant reads, as Java's variantAwareCast orders them).
    fn parse_float(&self, w: &mut SqlWriter, value: &SqlExpr, target: &SqlType) -> Result<(), Refusal> {
        let navigated = matches!(
            value,
            SqlExpr::Call {
                r#fn: SqlFn::VariantGet,
                ..
            }
        );
        if navigated || stored_variant(value) {
            return self.variant_aware_cast(w, value, target, false);
        }
        w.append("(CASE WHEN ")
            .expr(self, value, 4)?
            .append(" IS NULL THEN NULL WHEN regexp_full_match(")
            .expr(self, value, 0)?
            .append(", '\\s*[+-]?(NaN|Infinity|(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?[fF]?)\\s*')")
            .append(" THEN CAST(regexp_replace(")
            .expr(self, value, 0)?
            .append(", '[fF]\\s*$', '') AS DOUBLE) ELSE ");
        let raise = ansi::raise_call(lite_sql::RaiseKind::TextNotFloat, vec![value.clone()]);
        w.expr(self, &raise, 0)?.append(" END)");
        Ok(())
    }
    /// A Float's text (Java's `floatToText`, main's S311): `printf`'s six decimals, trimmed; its `nan` and `inf` by Pure's
    /// names. A NaN has no sign in Pure, but `printf` writes the one its bits carry, and 0/0 sets it on x86 and not on
    /// ARM: `-nan` and `nan` are both `NaN`, so the text is the same on every machine (main's 2486d71a0e, G10, merged
    /// 2026-12-02).
    fn float_to_text(&self, w: &mut SqlWriter, x: &SqlExpr) -> Result<(), Refusal> {
        let d = ansi::as_double(x);
        w.append("replace(regexp_replace(");
        ansi::trimmed_six(w, "rtrim", |w| {
            w.append("printf('%.6f', ").expr(self, &d, 0)?.append(")");
            Ok(())
        })?;
        w.append(", '-?nan', 'NaN'), 'inf', 'Infinity')");
        Ok(())
    }
    /// A `data:` payload bound as one parameter, split here (main's JSON pass, 2026-11-11): each element its `JSON`, a
    /// frame's record its place as the array's key (from 0, the payload's order); an empty array no row.
    fn source_url_source(&self, w: &mut SqlWriter, u: &lite_sql::SourceUrl) -> Result<(), Refusal> {
        if !u.url.starts_with("data:") {
            return ansi::source_url_source(self, w, u);
        }
        let element = self.alias_ident(&ansi::payload_column(u)?.name);
        w.append(&format!("SELECT legend_payload.value AS {element}"));
        if u.placed() {
            let place = ansi::place_column(u)?;
            let t = ansi::cast_type_name(self, &place.r#type)?;
            let p = self.alias_ident(&place.name);
            w.append(&format!(", CAST(legend_payload.key AS {t}) AS {p}"));
        }
        w.append(" FROM json_each(CAST(");
        ansi::bind_payload(w, u)?;
        w.append(" AS JSON)) AS legend_payload");
        Ok(())
    }

    fn lexicon(&self) -> &Lexicon {
        &LEXICON
    }

    fn ansi_state(&self) -> &AnsiState {
        &self.ansi
    }

    fn simple_name(&self) -> &'static str {
        "DuckDb"
    }

    /// A list's elements with their places: the standard's `UNNEST(xs) WITH ORDINALITY`, 1-based (Java's
    /// `listElementsSource`, main's #179, merged 2026-12-16 at `5947f98e7b`).
    fn list_elements_source(&self, w: &mut SqlWriter, le: &lite_sql::ListElements) -> Result<(), Refusal> {
        ansi::unnest_with_ordinality(self, w, le, &|v: &mut SqlWriter| {
            v.expr(self, &le.list, 0)?;
            Ok(())
        })
    }

    fn product(&self) -> &'static str {
        "DuckDB"
    }

    fn passes(&self) -> Vec<Box<dyn SqlRewriter>> {
        // (a statement carries no order it did not ask for, on every road: legend-engine's scan order, the compatibility
        // edge's `scanOrderPasses`, went with main's B9, `b014747715`, S446, merged 2026-12-02)
        duckdb_passes()
    }

    /// An outer join's ON without the IS NOT NULL tests a comparison beside them already makes: DuckDB plans the bare
    /// equality as a hash join.
    fn join_condition<'e>(&self, kind: JoinKind, on: &'e SqlExpr) -> Cow<'e, SqlExpr> {
        if !matches!(kind, JoinKind::Left | JoinKind::Right | JoinKind::Full) {
            return Cow::Borrowed(on);
        }
        let mut all = Vec::new();
        conjuncts(on, &mut all);
        let mut compared: Vec<&SqlExpr> = Vec::new();
        for c in &all {
            if let SqlExpr::Call { r#fn, args, .. } = c
                && is_comparison(*r#fn)
            {
                compared.extend(args.iter());
            }
        }
        let kept: Vec<&SqlExpr> = all
            .iter()
            .copied()
            .filter(|c| {
                !matches!(c, SqlExpr::Call { r#fn: SqlFn::IsNotNull, args, .. }
                    if args.len() == 1 && compared.contains(&&args[0]))
            })
            .collect();
        if kept.len() == all.len() {
            return Cow::Borrowed(on);
        }
        let mut out = kept[0].clone();
        for k in &kept[1..] {
            out = crate::build::call(SqlFn::And, vec![out, (*k).clone()]);
        }
        Cow::Owned(out)
    }

    fn scalar_type_name(&self, s: Scalar) -> Result<String, Refusal> {
        Ok(match s {
            Scalar::Boolean => "BOOLEAN",
            Scalar::Integer => "INTEGER",
            Scalar::Bigint => "BIGINT",
            Scalar::Hugeint => "HUGEINT",
            Scalar::Double => "DOUBLE",
            Scalar::Varchar | Scalar::TemporalText => "VARCHAR",
            Scalar::Date => "DATE",
            Scalar::Timestamp => "TIMESTAMP",
            Scalar::Timestamptz => "TIMESTAMPTZ",
            Scalar::Json => "JSON",
            Scalar::Time => "TIME",
            Scalar::DecimalText => {
                return Err(Refusal::illegal_state(format!(
                    "{s} cast reached a dialect without {s} support"
                )));
            }
        }
        .to_owned())
    }

    /// A struct type: `STRUCT(a T, ...)`.
    fn struct_type_name(&self, fields: &[StructField]) -> Result<String, Refusal> {
        let fs: Vec<String> = ansi::struct_fields(self, fields)?
            .into_iter()
            .map(|(n, t)| format!("{n} {t}"))
            .collect();
        Ok(format!("STRUCT({})", fs.join(", ")))
    }

    /// DuckDB's strftime codes.
    fn format_text(&self, parts: &[DateFmt]) -> Result<String, Refusal> {
        Ok(ansi::strftime_text(parts))
    }

    /// DuckDB's aggregates, each by its name in the shared `name(args)` form.
    fn reducer(&self, w: &mut SqlWriter, r: &Reducer) -> Result<(), Refusal> {
        let name = match r.r#fn {
            AggFn::Sum => "SUM",
            AggFn::Count => "COUNT",
            AggFn::Avg => "AVG",
            AggFn::Min => "MIN",
            AggFn::Max => "MAX",
            AggFn::AnyValue => "ANY_VALUE",
            AggFn::StddevSamp => "STDDEV_SAMP",
            AggFn::StddevPop => "STDDEV_POP",
            AggFn::VarSamp => "VAR_SAMP",
            AggFn::VarPop => "VAR_POP",
            AggFn::Median => "MEDIAN",
            AggFn::Mode => "MODE",
            AggFn::StringAgg => "STRING_AGG",
            AggFn::List => "LIST",
            AggFn::QuantileCont => "QUANTILE_CONT",
            AggFn::QuantileDisc => "QUANTILE_DISC",
            AggFn::Corr => "CORR",
            AggFn::CovarSamp => "COVAR_SAMP",
            AggFn::CovarPop => "COVAR_POP",
            AggFn::ArgMax => "ARG_MAX",
            AggFn::ArgMin => "ARG_MIN",
            AggFn::BoolAnd => "BOOL_AND",
            AggFn::BoolOr => "BOOL_OR",
            AggFn::Variance => "VARIANCE",
            AggFn::Stddev => "STDDEV",
            AggFn::Wavg | AggFn::HashList | AggFn::IsDistinctMark | AggFn::UniqueValueOnly => {
                return Err(ansi::lowering_marker(r));
            }
            // a window function is a ranking or value function, never an aggregate (window_call writes it)
            // an exponential moving average (main's EMA at e1ec68ff6f): DuckDB writes an ordered window's as a fold of its
            // frame's values (`DuckDb.windowCall`, new at the tip), which is not replayed yet; a plain aggregate's is main's
            // `windowFunction`, which no plan holds (the lowering refuses one outside an ordered window)
            AggFn::Ema => {
                return Err(crate::refusal::not_replayed(
                    "AggFn.EMA on DuckDb (DuckDb.windowCall's fold of an ordered window)",
                ));
            }
            AggFn::RowNumber
            | AggFn::Rank
            | AggFn::DenseRank
            | AggFn::PercentRank
            | AggFn::CumeDist
            | AggFn::Ntile
            | AggFn::Lag
            | AggFn::Lead
            | AggFn::FirstValue
            | AggFn::LastValue
            | AggFn::NthValue => return Err(ansi::window_function(r)),
        };
        ansi::aggregate(self, w, name, r)
    }

    /// DuckDB's documented evaluate-once: `AS MATERIALIZED`.
    fn cte_as(&self, c: &Cte) -> String {
        if c.materialized { " AS MATERIALIZED (" } else { " AS (" }.to_owned()
    }

    /// A Date and a DateTime parameter are upstream's own type, DuckDB's microsecond `TIMESTAMP`, bound as its whole
    /// text, a value of a digit past the microsecond refused by the statement's own raise, never cut (main's S181, A7;
    /// D1, P4). A number is bound bare, typed as its literal is.
    fn parameter_type(&self, kind: DeclaredKind) -> Result<Option<ansi::ParameterType>, Refusal> {
        Ok(match kind {
            DeclaredKind::Float | DeclaredKind::Decimal | DeclaredKind::Number => None,
            DeclaredKind::Date | DeclaredKind::DateTime => Some(ansi::ParameterType::text("TIMESTAMP", Some(6))),
        })
    }

    /// 9: a literal with a nonzero digit past the microsecond is a `TIMESTAMP_NS` (main's S181, A7, 2026-11-10).
    fn literal_fraction_digits(&self) -> i32 {
        9
    }

    /// A literal with nonzero sub-microsecond digits binds as `TIMESTAMP_NS` (DuckDB's bare TIMESTAMP truncates).
    fn timestamp_lit(&self, iso: &str) -> Result<String, Refusal> {
        if let Some(dot) = iso.rfind('.')
            && iso.len() - dot - 1 > 6
            && let Some(rest) = iso.get(dot + 7..)
        {
            let sub_micro = &rest[..rest.find(|c: char| !c.is_ascii_digit()).unwrap_or(rest.len())];
            if !sub_micro.is_empty() && !sub_micro.bytes().all(|b| b == b'0') {
                return Ok(format!("TIMESTAMP_NS '{iso}'"));
            }
        }
        Ok(format!("TIMESTAMP '{iso}'"))
    }

    /// DuckDB DDL: a store FLOAT is DOUBLE, a BIT column is BOOLEAN.
    fn ddl_type(&self, t: &ColumnType) -> Result<String, Refusal> {
        Ok(match t {
            ColumnType::Plain { kind } => match kind {
                ColumnKind::Bigint => "BIGINT",
                ColumnKind::Smallint => "SMALLINT",
                ColumnKind::Tinyint => "TINYINT",
                ColumnKind::Integer => "INTEGER",
                ColumnKind::Float | ColumnKind::Double => "DOUBLE",
                ColumnKind::Real => "REAL",
                ColumnKind::Bit => "BOOLEAN",
                ColumnKind::Timestamp => "TIMESTAMP",
                ColumnKind::Date => "DATE",
                ColumnKind::Time => "TIME",
                ColumnKind::TimestampNs | ColumnKind::TimestampFinest => "TIMESTAMP_NS",
                ColumnKind::Json => "JSON",
                ColumnKind::Varchar => "VARCHAR",
                ColumnKind::Other | ColumnKind::Distinct | ColumnKind::Array | ColumnKind::Object => {
                    return Err(Refusal::illegal_state(format!(
                        "no DDL spelling for declared column type {kind}"
                    )));
                }
            }
            .to_owned(),
            ColumnType::Sized { kind, size } => format!("{kind}({size})"),
            ColumnType::Scaled { kind, precision, scale } => format!("{kind}({precision}, {scale})"),
        })
    }

    fn call(
        &self,
        w: &mut SqlWriter,
        f: SqlFn,
        a: &[SqlExpr],
        _type: &TypeFact,
        parent_prec: i32,
    ) -> Result<(), Refusal> {
        use SqlFn as F;
        match f {
            // main's new functions at 8d6bc27c5: the database's own, as given
            F::CastInt | F::CastFloat => ansi::raw_cast(self, w, f, a, parent_prec),
            F::AcosInDomain => {
                w.function(self, "acos", a)?;
                Ok(())
            }
            F::AsinInDomain => {
                w.function(self, "asin", a)?;
                Ok(())
            }
            // main's NULLIF (#250, NullGuards' divisor; merged 2026-12-16 at `5947f98e7b`): the database's own
            F::Nullif => {
                w.function(self, "nullif", a)?;
                Ok(())
            }
            F::IsNumeric => ansi::is_numeric(self, w, arg(a, 0)?, parent_prec),
            F::SubstringAsGiven => {
                w.function(self, "substr", a)?;
                Ok(())
            }
            // two lists DuckDB compares itself, in any order each sorted
            F::SameInOrder | F::SameInAnyOrder => ansi::same_lists(self, w, f, a, "list_sort"),
            F::RoundRaw | F::DecimalRaw => ansi::as_given(self, w, f, a, "ROUND", Some("DECIMAL")),
            // the product's join of a row's cells (CellTexts): a NULL part skipped with its separator
            F::ConcatWs => {
                w.function(self, "concat_ws", a)?;
                Ok(())
            }
            // a Float's text (main's S311): this dialect's one format call
            F::FloatToText => self.float_to_text(w, arg(a, 0)?),
            // a Float's full-precision text (toCSV's Float cell): the database's own
            F::FloatFullText => ansi::cast_as(self, w, arg(a, 0)?, "VARCHAR"),
            // expanded by the base renderer's first passes (crate::texts): one reaching here is a renderer bug
            F::DatetimeToText | F::DatetimeCanonText | F::CellText => Err(ansi::expanded_first(f)),
            // main's five functions of e1ec68ff6f (stage R, step R3: T11), each as main's own arm here: ERF
            // (the lowering writes a formula where the dialect has none: `hasErf`), ASKED_BEFORE
            // (DuckDB reads the connection's variable a landing keeps), LIST_HOLDS_OTHER (a function's list: no
            // statement's), JSON_DATE_TIME (expanded by the base renderer's pass, which is not replayed yet); CLOCK is
            // beside NOW
            F::Erf => Err(ansi::expanded_first(f)),
            F::AskedBefore => {
                // Java: `(SqlExpr.IntLit) c.args().getFirst()`, its value in the connection's variable of that number
                // (`DuckDb.asked(n)`: `lite_asked_<n>`)
                let Some(n) = a.first() else {
                    return Err(Refusal {
                        class: Refusal::NO_SUCH_ELEMENT,
                        message: String::new(),
                    });
                };
                let SqlExpr::IntLit { value, .. } = n else {
                    return Err(Refusal::class_cast(crate::java::simple_name(n), "IntLit"));
                };
                w.append(&format!("CAST(getvariable('lite_asked_{value}') AS BIGINT)"));
                Ok(())
            }
            F::ListHoldsOther => Err(ansi::of_a_given_list(self)),
            F::JsonDateTime => Err(crate::refusal::json_date_time_not_expanded()),
            // main's (d8276418e): this database compares texts by their code points already, so the order key is the text
            F::BinaryCollate => {
                w.expr(self, arg(a, 0)?, parent_prec)?;
                Ok(())
            }
            // main's (a58084cd9): a Decimal's text, the VARCHAR cast this dialect wrote until the Lowerer marked it
            F::DecimalToText => ansi::varchar_cast(self, w, arg(a, 0)?, parent_prec),
            // ---- DuckDB's own spellings
            // the engine's H2 returns NaN for an out-of-domain acos/asin; DuckDB throws
            F::Acos => self.domain_guarded(w, "acos", a),
            F::Asin => self.domain_guarded(w, "asin", a),
            // now(): DuckDB's TIMESTAMPTZ cast to the engine's plain TIMESTAMP (the session is pinned UTC)
            F::Now | F::Clock => {
                w.append("CAST(now() AS TIMESTAMP)");
                Ok(())
            }
            F::BitNot => spellings::bit_not(self, w, a),
            F::MapEmpty => spellings::map_empty(w),
            F::JsonMergePatch => spellings::json_merge_patch(self, w, a),
            F::EncodeBase64 => spellings::encode_base64(self, w, a),
            F::DecodeBase64 => spellings::decode_base64(self, w, a),
            F::MakeTimestamp => spellings::make_timestamp(self, w, a),
            F::TimeBucket => spellings::time_bucket(self, w, a),
            F::FromEpochMs => spellings::from_epoch_ms(self, w, a),
            F::IntDivide => spellings::int_divide(self, w, a),
            // (unit, amount, date): d + to_years(n)
            F::AddInterval | F::AddIntervalTemporal => ansi::op(w, parent_prec, &|w| {
                w.expr(self, self.microseconds_only(arg(a, 2)?, "a date's arithmetic")?, 5)?
                    .append(" + ");
                let unit = spellings::interval_function(part(arg(a, 0)?)?)?;
                w.append(unit).append("(").expr(self, arg(a, 1)?, 0)?.append(")");
                Ok(())
            }),
            // ---- the ANSI operators and the shared spellings
            F::And
            | F::Or
            | F::Equal
            | F::NotEqual
            | F::Less
            | F::LessEqual
            | F::Greater
            | F::GreaterEqual
            | F::Plus
            | F::Minus => ansi::infix(self, w, f, a, parent_prec),
            // a product of two Decimals whose digits together pass 18 widened to a DECIMAL(38) (main's D1)
            F::Times => match decimal_product_widened(a) {
                Some(wide) => ansi::infix(self, w, f, &wide, parent_prec),
                None => ansi::infix(self, w, f, a, parent_prec),
            },
            F::Not => ansi::not_prefix(self, w, a, parent_prec),
            F::Divide => ansi::divide_as_doubles(self, w, a),
            F::Mod => ansi::mod_floored(self, w, a),
            F::Rem => ansi::mod_truncated(self, w, a),
            F::Negate => ansi::negation(self, w, a),
            F::IsNull => ansi::is_null_test(self, w, a),
            F::IsNotNull => ansi::is_not_null_test(self, w, a),
            F::In => ansi::in_list(self, w, a, parent_prec),
            // 64-bit parse (PCT Long.MIN/MAX round-trips), legend-pure's grammar (main's Phase 8)
            F::ParseInt => {
                let x = arg(a, 0)?;
                ansi::guarded_parse_int(
                    self,
                    w,
                    x,
                    &|w| {
                        w.append("regexp_full_match(")
                            .expr(self, x, 0)?
                            .append(", '[+-]?[0-9]+')");
                        Ok(())
                    },
                    &|w| ansi::cast_as(self, w, x, "BIGINT"),
                )
            }
            F::Concat => ansi::concat_flat(self, w, a),
            F::ConcatJoin => self.plain(w, "concat", a),
            F::Pi => {
                w.append("pi()");
                Ok(())
            }
            F::Ceiling => ansi::bigint_of(self, w, "ceil", a),
            F::Floor => ansi::bigint_of(self, w, "floor", a),
            F::Sign => ansi::bigint_of(self, w, "sign", a),
            F::Xor => ansi::xor_as_and_or(self, w, a, parent_prec),
            F::Lpad => ansi::pad_with_space_to_integer(self, w, "lpad", a),
            F::Rpad => ansi::pad_with_space_to_integer(self, w, "rpad", a),
            F::UcFirst => ansi::first_char_cased(self, w, "upper", a, parent_prec),
            F::LcFirst => ansi::first_char_cased(self, w, "lower", a, parent_prec),
            F::Guid => {
                w.append("CAST(uuid() AS VARCHAR)");
                Ok(())
            }
            F::Random => {
                w.append("random()");
                Ok(())
            }
            F::Today => {
                w.append("current_date");
                Ok(())
            }
            F::DateTruncDay => ansi::cast_as(self, w, arg(a, 0)?, "DATE"),
            F::DateTrunc => self.date_trunc_arm(w, a),
            F::CurrentUserFn => {
                w.append("current_user");
                Ok(())
            }
            F::IsDistinctFrom | F::NullSafeNotEqual => ansi::distinct_from(self, w, a),
            F::NullSafeEqual => ansi::not_distinct_from(self, w, a),
            F::ParseDate => ansi::cast_as(self, w, arg(a, 0)?, "TIMESTAMP"),
            F::RoundHalfUp => self.plain(w, "ROUND", a),
            F::Error => ansi::raise_envelope(self, w, a, "error"),
            F::BoolToText => ansi::cast_as(self, w, arg(a, 0)?, "VARCHAR"),
            // ---- the hooks
            F::ListFilter
            | F::ListTransform
            | F::ListConcat
            | F::ListGet
            | F::ListAt
            | F::ListPosition
            | F::ListZip
            | F::ListDistinct
            | F::ListAppend
            | F::ListSum
            | F::ListMin
            | F::ListMax
            | F::ListAvg
            | F::ListMedian
            | F::ListMode
            | F::ListSort
            | F::ListSortDesc
            | F::ListTail
            | F::ListInit
            | F::RangeFn
            | F::ListProduct
            | F::ListReduce
            | F::ListSlice
            | F::RepeatValue
            | F::ListBoolAnd
            | F::ListBoolOr
            | F::ListReverse
            | F::Typeof => self.list_call(w, f, a),
            F::ListExists => self.list_exists(w, a),
            F::ListForAll => self.list_for_all(w, a),
            F::StructInsert => self.struct_insert(w, a),
            F::Unnest => self.unnest_projection(w, a),
            F::Round => self.round_half_even(w, a),
            F::BitAnd | F::BitOr | F::BitXor | F::BitShiftLeft | F::BitShiftRight => self.bit_op(w, f, a),
            F::PureSplitPart => self.split_part_call(w, a),
            F::Hash => self.hash_signed(w, a),
            F::AllDistinct => self.all_distinct(w, a),
            F::ToVariant => self.variant_construct(w, a),
            F::VariantElements => self.variant_elements(w, a),
            F::VariantGet => self.variant_get(w, a),
            // ---- this database's plain spellings: name(args)
            F::Abs => self.plain(w, "abs", a),
            F::Coalesce => self.plain(w, "coalesce", a),
            F::Length => self.length_arm(w, a),
            F::Upper => self.plain(w, "upper", a),
            F::Lower => self.plain(w, "lower", a),
            F::Greatest => self.plain(w, "greatest", a),
            F::Least => self.plain(w, "least", a),
            F::ListFlatten => self.plain(w, "flatten", a),
            F::Sqrt => self.plain(w, "sqrt", a),
            F::Cbrt => self.plain(w, "cbrt", a),
            F::Exp => self.plain(w, "exp", a),
            F::Ln => self.plain(w, "ln", a),
            F::Log10 => self.plain(w, "log10", a),
            F::Pow => self.plain(w, "power", a),
            F::Sin => self.plain(w, "sin", a),
            F::Cos => self.plain(w, "cos", a),
            F::Tan => self.plain(w, "tan", a),
            F::Atan => self.plain(w, "atan", a),
            F::Atan2 => self.plain(w, "atan2", a),
            F::Sinh => self.plain(w, "sinh", a),
            F::Cosh => self.plain(w, "cosh", a),
            F::Tanh => self.plain(w, "tanh", a),
            F::RegexpExtract => self.plain(w, "regexp_extract", a),
            F::RegexpExtractAll => self.plain(w, "regexp_extract_all", a),
            F::RegexpReplace => self.plain(w, "regexp_replace", a),
            F::RegexpFullMatch => self.plain(w, "regexp_full_match", a),
            F::MapFromLists => self.plain(w, "map", a),
            F::MapFromEntries => self.plain(w, "map_from_entries", a),
            F::MapExtract => self.plain(w, "map_extract", a),
            F::MapKeys => self.plain(w, "map_keys", a),
            F::MapValues => self.plain(w, "map_values", a),
            F::MapConcat => self.plain(w, "map_concat", a),
            F::Substring => self.plain(w, "substr", a),
            F::Strpos => self.plain(w, "strpos", a),
            F::StartsWith => self.plain(w, "starts_with", a),
            F::EndsWith => self.plain(w, "ends_with", a),
            F::Matches => self.plain(w, "regexp_matches", a),
            F::Left => self.plain(w, "left", a),
            F::Right => self.plain(w, "right", a),
            F::Trim => self.plain(w, "trim", a),
            F::Ltrim => self.plain(w, "ltrim", a),
            F::Rtrim => self.plain(w, "rtrim", a),
            F::Replace => self.plain(w, "replace", a),
            F::Translate => self.plain(w, "translate", a),
            F::Split => self.plain(w, "string_split", a),
            F::SplitPart => self.plain(w, "split_part", a),
            F::ReverseString => self.plain(w, "reverse", a),
            F::AsciiCode => self.plain(w, "ascii", a),
            // chr takes a 32-bit code; a computed Integer is a BIGINT here
            F::Chr => {
                w.append("chr(CAST(").expr(self, arg(a, 0)?, 0)?.append(" AS INTEGER))");
                Ok(())
            }
            F::Levenshtein => self.plain(w, "levenshtein", a),
            F::Format => self.plain(w, "printf", a),
            F::Md5 => self.plain(w, "md5", a),
            F::Sha1 => self.plain(w, "sha1", a),
            F::Sha256 => self.plain(w, "sha256", a),
            F::Extract => {
                let p = self.string_lit(spellings::date_part(part(arg(a, 0)?)?))?;
                w.append("date_part(")
                    .append(&p)
                    .append(", ")
                    .list(self, tail(a, 1)?)?
                    .append(")");
                Ok(())
            }
            F::MakeDate => self.plain(w, "make_date", a),
            F::DateDiff => {
                let p = self.string_lit(spellings::date_part(part(arg(a, 0)?)?))?;
                w.append("date_diff(")
                    .append(&p)
                    .append(", ")
                    .list(self, tail(a, 1)?)?
                    .append(")");
                Ok(())
            }
            F::Timezone => self.plain(w, "timezone", a),
            // a date plus a time of day is the timestamp at it
            F::DateAtTime => ansi::op(w, parent_prec, &|w| {
                w.expr(self, arg(a, 0)?, 5)?.append(" + ").expr(self, arg(a, 1)?, 6)?;
                Ok(())
            }),
            F::EpochSeconds => self.plain(w, "epoch", a),
            F::EpochMs => self.plain(w, "epoch_ms", a),
            F::EpochNs => self.plain(w, "epoch_ns", a),
            F::FromEpochNs => self.plain(w, "make_timestamp_ns", a),
            F::FromEpochSeconds => self.plain(w, "to_timestamp", a),
            F::Dayname => self.plain(w, "dayname", a),
            F::Monthname => self.plain(w, "monthname", a),
            F::Cot => self.plain(w, "cot", a),
            F::Radians => self.plain(w, "radians", a),
            F::Degrees => self.plain(w, "degrees", a),
            F::RepeatStr => self.plain(w, "repeat", a),
            F::JaroWinkler => self.plain(w, "jaro_winkler_similarity", a),
            F::ListLength => self.plain(w, "len", a),
            F::Strftime => self.strftime(w, a),
            F::Strptime => self.plain(w, "strptime", a),
            F::JsonType => self.plain(w, "json_type", a),
            F::JsonArrayLength => self.plain(w, "json_array_length", a),
            F::JsonPretty => self.plain(w, "json_pretty", a),
        }
    }

    /// DuckDB DDL identifier identity: an unquoted identifier spelled folded (as the standard reports it), a
    /// declared-quoted one keeps its case.
    fn ddl_identifier(&self, name: &str, declared_quoted: bool) -> String {
        if declared_quoted {
            format!("\"{name}\"")
        } else {
            self.ident(&name.to_uppercase())
        }
    }

    /// DuckDB's native list carrier: `list_aggregate(list, 'name', extras...)`.
    fn reduce_collection(
        &self,
        w: &mut SqlWriter,
        reducer: AggFn,
        collection: &SqlExpr,
        extras: &[SqlExpr],
    ) -> Result<(), Refusal> {
        w.append("list_aggregate(").expr(self, collection, 0)?.append(", '");
        w.append(&reducer.as_str().to_ascii_lowercase()).append("'");
        for x in extras {
            w.append(", ").expr(self, x, 0)?;
        }
        w.append(")");
        Ok(())
    }

    /// DuckDB's native membership.
    fn membership(&self, w: &mut SqlWriter, needle: &SqlExpr, collection: &SqlExpr) -> Result<(), Refusal> {
        w.append("list_contains(")
            .expr(self, collection, 0)?
            .append(", ")
            .expr(self, needle, 0)?
            .append(")");
        Ok(())
    }

    /// A key that IS one of its select's projections (the same expression; not a column or a literal, short already,
    /// and an integer literal is a position) is written by that projection's name: the value written once, in the
    /// select list (Java's `orderByKeys`, main's #150, lean SQL on DuckDB, 2026-12-05: a sort over an extended column
    /// wrote the column's whole expression again). DuckDB reads an ORDER BY name as one of the select's aliases before
    /// any input column (probed on 1.5.6: `SELECT -t.a AS a ... ORDER BY a` orders by `-a`; a DISTINCT select's and an
    /// aggregate's name too), but it matches the name WITHOUT REGARD TO CASE, a quoted name too, and of two that match
    /// it takes the last without a word (`SELECT -t.a AS "C", t.c AS c ... ORDER BY "C"` orders by `c`: the independent
    /// audit of lean SQL on DuckDB, M2, 2026-12-05). So a key is written by name only where that name matches exactly
    /// one label the select writes, compared without regard to case (`labels_written`); otherwise, or where a label is
    /// not known here, by its expression, as on every other database.
    fn order_by_keys(&self, w: &mut SqlWriter, s: &SqlSelect) -> Result<(), Refusal> {
        let labels = self.labels_written(s)?;
        w.join(&s.order_by, ", ", |w, k| {
            let k = self.by_output_name(s, k, labels.as_ref())?;
            self.sort_key(w, &k)
        })?;
        Ok(())
    }

    fn supports_qualify(&self) -> bool {
        true
    }

    fn append_qualify(&self, w: &mut SqlWriter, s: &SqlSelect, depth: usize) -> Result<(), Refusal> {
        let Some(q) = &s.qualify else {
            return Err(Refusal::null_pointer("appendQualify without a qualify clause"));
        };
        self.nl(w, depth);
        w.append("QUALIFY ").expr(self, q, 0)?;
        Ok(())
    }

    fn as_of_join_clause(&self) -> Result<String, Refusal> {
        Ok("ASOF LEFT JOIN".to_owned())
    }

    /// Native PIVOT; its ON columns quote unconditionally, its arguments arrive unqualified.
    fn pivot_source(&self, w: &mut SqlWriter, pivot: &SqlSource, depth: usize) -> Result<(), Refusal> {
        let SqlSource::Pivot {
            source,
            on,
            r#in,
            usings,
            alias,
            ..
        } = pivot
        else {
            return Err(Refusal::illegal_state("a PIVOT of a source that is no pivot"));
        };
        w.append("(PIVOT ");
        self.source(w, source, depth)?;
        w.append(" ON ").join(on, ", ", |w, e| match e {
            SqlExpr::Column(c) => {
                let text = self.delimited(&c.name);
                w.append(&text);
                Ok(())
            }
            _ => self.expr(w, e, 0),
        })?;
        if !r#in.is_empty() {
            w.append(" IN (").list(self, r#in)?.append(")");
        }
        // real pure names pivot columns value__|__agg; DuckDB joins value + '_' + alias
        w.append(" USING ").join(usings, ", ", |w, u| {
            self.reducer(w, &u.agg)?;
            let name = self.ident(&format!("_|__{}", u.alias));
            w.append(" AS ").append(&name);
            Ok(())
        })?;
        let a = self.ident(alias);
        w.append(") AS ").append(&a);
        Ok(())
    }

    /// A sub-query inside a list's function is refused by name here (main's, the equality measure of 2026-11-27): DuckDB
    /// runs none there ("subqueries in lambda expressions are not supported"). The lambda is written with the keyword,
    /// `lambda x: body` / `lambda a, b: body` (main's `091b366da1`, 2026-12-20: DuckDB 2 refuses the arrow, "Deprecated
    /// lambda arrow (->) detected"; the keyword is DuckDB's own spelling since 1.3), here and in the two texts this
    /// dialect writes itself (REPEAT_VALUE's `list_transform`, the Variant elements check). JSON's `->` and `->>` are
    /// operators, not lambdas, and stay.
    fn lambda(&self, w: &mut SqlWriter, l: &Lambda) -> Result<(), Refusal> {
        if holds_a_subquery(&l.body) {
            return Err(Refusal::capability(
                "a value that needs a statement of its own (a comparison of two tables or of two maps, a read of \
                 another query) stands inside a list's function, where DuckDB runs no sub-query: write it outside the \
                 function",
            ));
        }
        w.append("lambda ")
            .append(&l.params.join(", "))
            .append(": ")
            .expr(self, &l.body, 0)?;
        Ok(())
    }

    /// DuckDB keeps the SQL standard's `information_schema`.
    fn catalog(&self, w: &mut SqlWriter, catalog: &SqlSource) -> Result<(), Refusal> {
        catalog::write(self, w, catalog, &CATALOG_GRID_TYPES)
    }

    /// DuckDB runs the standard spelling: every host's copy is made in its own DuckDB (main's 8e28de26d, a snapshot's
    /// copy).
    fn table_as(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        ansi::create_table_as(self, dml)
    }

    /// DuckDB runs the standard spelling.
    fn temp_table_as(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        ansi::create_temporary_table_as(self, dml, false, "CREATE TEMPORARY TABLE ", "")
    }

    /// `file:` reads objects, the file a POINTER bound at the run (main's L6a, 2026-11-10: the runner binds the path its
    /// admission allows, never written into the statement), its one `data` column. A `data:` source never reaches here:
    /// it is one bound parameter its own `source_url_source` splits.
    fn source_url(&self, w: &mut SqlWriter, url: &str) -> Result<(), Refusal> {
        if url.starts_with("file:") {
            w.append("SELECT json AS data FROM read_json_objects(")
                .bind(crate::statement::Bind {
                    parameter: String::new(),
                    binding: crate::statement::Binding::Source {
                        location: url.to_owned(),
                    },
                })
                .append(")");
            return Ok(());
        }
        // any other scheme has no reader here
        ansi::source_url(url)
    }

    /// Pure semantics ride the expansion: exists([]) = false, forAll([]) = true.
    fn list_exists(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        self.list_predicate(w, args, "list_bool_or", false)
    }

    fn list_for_all(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        self.list_predicate(w, args, "list_bool_and", true)
    }

    /// len(list_distinct(x)) = len(x); NULL (empty) coalesces to true.
    fn all_distinct(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("coalesce(len(list_distinct(")
            .expr(self, arg(args, 0)?, 0)?
            .append(")) = len(");
        w.expr(self, arg(args, 0)?, 0)?.append("), TRUE)");
        Ok(())
    }

    fn list_call(&self, w: &mut SqlWriter, f: SqlFn, args: &[SqlExpr]) -> Result<(), Refusal> {
        use SqlFn as F;
        let aggregate = |w: &mut SqlWriter, name: &str| -> Result<(), Refusal> {
            w.append("list_aggregate(")
                .expr(self, arg(args, 0)?, 0)?
                .append(", '")
                .append(name)
                .append("')");
            Ok(())
        };
        match f {
            F::ListFilter => self.plain(w, "list_filter", args),
            F::ListTransform => self.plain(w, "list_transform", args),
            F::ListFlatten => self.plain(w, "flatten", args),
            F::ListConcat => self.plain(w, "list_concat", args),
            F::JsonMergePatch => self.plain(w, "json_merge_patch", args),
            F::ListGet | F::ListAt => self.plain(w, "list_extract", args),
            F::ListPosition => self.plain(w, "list_position", args),
            F::ListZip => self.plain(w, "list_zip", args),
            F::ListDistinct => self.plain(w, "list_distinct", args),
            F::ListAppend => self.plain(w, "list_append", args),
            F::ListSum => self.plain(w, "list_sum", args),
            F::ListMin => self.plain(w, "list_min", args),
            F::ListMax => self.plain(w, "list_max", args),
            F::ListAvg => self.plain(w, "list_avg", args),
            F::ListMedian => self.plain(w, "list_median", args),
            F::ListMode => aggregate(w, "mode"),
            F::ListProduct => aggregate(w, "product"),
            F::ListReduce => self.plain(w, "list_reduce", args),
            F::ListSlice => self.plain(w, "array_slice", args),
            F::ListBoolAnd => aggregate(w, "bool_and"),
            F::ListBoolOr => aggregate(w, "bool_or"),
            F::ListReverse => self.plain(w, "list_reverse", args),
            F::Typeof => self.plain(w, "typeof", args),
            F::ListSort => self.plain(w, "list_sort", args),
            F::ListSortDesc => self.plain(w, "list_reverse_sort", args),
            F::ListTail => {
                w.expr(self, arg(args, 0)?, 8)?.append("[2:]");
                Ok(())
            }
            F::ListInit => {
                w.expr(self, arg(args, 0)?, 8)?.append("[:-2]");
                Ok(())
            }
            F::RangeFn => self.plain(w, "range", args),
            F::RepeatValue => {
                w.append("list_transform(range(")
                    .expr(self, arg(args, 1)?, 0)?
                    .append("), lambda _i: ");
                w.expr(self, arg(args, 0)?, 0)?.append(")");
                Ok(())
            }
            other => Err(Refusal::illegal_state(format!("not a list call: {other}"))),
        }
    }

    /// hash() is UBIGINT: the sign bit flipped in unsigned space, then shifted down by 2^63 in HUGEINT space.
    fn hash_signed(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("CAST(CAST(xor(").function(self, "hash", a)?;
        w.append(", CAST(9223372036854775808 AS UBIGINT)) AS HUGEINT) - 9223372036854775808 AS BIGINT)");
        Ok(())
    }

    /// Pure's ROUND is half-even: an exact decimal to a constant scale steps an odd half back to its even
    /// neighbour; anything else is `ROUND_EVEN`.
    fn round_half_even(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        if a.len() == 2
            && matches!(
                a[0].r#type(),
                TypeFact::Typed {
                    r#type: SqlType::Decimal { .. },
                    ..
                }
            )
            && let SqlExpr::IntLit { value: n, .. } = &a[1]
            && (0..=37).contains(n)
        {
            let (u, h, twice) = ansi::decimal_unit(*n);
            let x = |w: &mut SqlWriter| -> Result<(), Refusal> {
                w.append("(").expr(self, &a[0], 0)?.append(")");
                Ok(())
            };
            let rounded = |w: &mut SqlWriter| -> Result<(), Refusal> {
                w.append("ROUND(").piece(&x)?.append(&format!(", {n})"));
                Ok(())
            };
            w.append("(CASE WHEN abs(")
                .piece(&x)?
                .append(&format!(" % {u}) = {h} AND "))
                .piece(&rounded)?;
            w.append(&format!(" % {twice} <> 0 THEN "))
                .piece(&rounded)?
                .append(" - sign(")
                .piece(&x)?;
            w.append(&format!(") * {u} ELSE ")).piece(&rounded)?.append(" END)");
            return Ok(());
        }
        // round_even is a 2-arg macro: bare round(x) means precision 0
        if a.len() == 1 {
            w.append("ROUND_EVEN(").expr(self, &a[0], 0)?.append(", 0)");
            Ok(())
        } else {
            self.plain(w, "ROUND_EVEN", a)
        }
    }

    fn bit_op(&self, w: &mut SqlWriter, f: SqlFn, a: &[SqlExpr]) -> Result<(), Refusal> {
        let binary = |w: &mut SqlWriter, op: &str| -> Result<(), Refusal> {
            w.append("(")
                .expr(self, arg(a, 0)?, 6)?
                .append(op)
                .expr(self, arg(a, 1)?, 6)?
                .append(")");
            Ok(())
        };
        match f {
            SqlFn::BitAnd => binary(w, " & "),
            SqlFn::BitOr => binary(w, " | "),
            SqlFn::BitXor => self.plain(w, "xor", a),
            SqlFn::BitShiftLeft => binary(w, " << "),
            SqlFn::BitShiftRight => binary(w, " >> "),
            other => Err(Refusal::illegal_state(format!("not a bit op: {other}"))),
        }
    }

    /// A stored Variant column is read as it is: to_json converts either storage once.
    fn variant_construct(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        if a.len() == 1 && stored_variant(&a[0]) {
            w.append("to_json(");
            self.navigated(w, &a[0])?;
            w.append(")");
            return Ok(());
        }
        self.plain(w, "to_json", a)
    }

    /// DuckDB explodes a select-list unnest into rows.
    fn unnest_projection(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        self.plain(w, "UNNEST", args)
    }

    fn array_lit(&self, w: &mut SqlWriter, elements: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("[").list(self, elements)?.append("]");
        Ok(())
    }

    /// A struct literal, each field's name a string literal (a Pure property name may carry quotes).
    fn struct_lit(&self, w: &mut SqlWriter, fields: &[StructLitField]) -> Result<(), Refusal> {
        w.append("{").join(fields, ", ", |w, f| {
            let name = self.string_lit(&f.name)?;
            w.append(&name).append(": ");
            self.struct_field_value(w, f)
        })?;
        w.append("}");
        Ok(())
    }

    /// A positional field (list_zip's unnamed structs) is its 1-based index, never a quoted name.
    fn struct_get(&self, w: &mut SqlWriter, source: &SqlExpr, field: &str, _type: &TypeFact) -> Result<(), Refusal> {
        w.append("struct_extract(").expr(self, source, 0)?.append(", ");
        // Java's `field.chars().allMatch(Character::isDigit)`: every UTF-16 unit a digit of any script
        let positional = field.encode_utf16().all(lite_javacompat::character::is_digit);
        let f = if positional {
            field.to_owned()
        } else {
            self.string_lit(field)?
        };
        w.append(&f).append(")");
        Ok(())
    }

    /// JSON access, parenthesized always (DuckDB's lambda arrow and the JSON arrow collide inside list lambdas).
    fn variant_get(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("(");
        self.navigated(w, arg(args, 0)?)?;
        w.append(" -> ").expr(self, arg(args, 1)?, 8)?.append(")");
        Ok(())
    }

    /// A stored Variant column reference is read as JSON: `CAST(col AS JSON)`.
    fn column_ref(&self, c: &Column) -> Result<String, Refusal> {
        let r = ansi::column_ref(self, c)?;
        Ok(if stored_variant_column(c) {
            format!("CAST({r} AS JSON)")
        } else {
            r
        })
    }

    fn implicit_label(&self, p: &Projection) -> Result<Option<String>, Refusal> {
        match &p.expr {
            SqlExpr::Column(c) if stored_variant_column(c) => Ok(Some(self.alias_ident(&c.name))),
            _ => ansi::implicit_label(self, p),
        }
    }

    /// A Variant's elements: an array's, a JSON null element kept as JSON's null; any other value the error Pure's
    /// toMany raises.
    ///
    /// A value that holds a check of its own ([`holds_a_check`]) is written ONCE (Java's `variantElements`, main's #150,
    /// lean SQL on DuckDB, 2026-12-05): the check reads its value five times, so writing a nested `toMany(@Variant)` in
    /// each place made the TEXT five times larger per level. It is bound as the one element of a list and read by the
    /// lambda's name (`list_extract(list_transform([v], lambda __vj: ...), 1)`): a lambda reads no row, so the bound value
    /// may be a lateral's or a nested check's, and the answer, its type (`JSON[]`) and the raised text are the five-fold
    /// form's. A nested check stands in the list, outside the lambda's body, so the one name never shadows itself. Every
    /// other value -- a column, a navigation, a cast, a stored read -- is written in each place, as before (DuckDB
    /// evaluates the repeated value once). The elements of a Variant's elements are the inner check's, written once;
    /// a value cast to JSON already is not cast again.
    fn variant_elements(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let v = arg(args, 0)?;
        if let SqlExpr::Call {
            r#fn: SqlFn::VariantElements,
            ..
        } = v
        {
            // the elements of a Variant's elements ($v->toMany(@Variant)->flatten(~c), whose flatten takes the elements
            // of its input): the inner is a JSON[] or NULL, which as JSON is an array or NULL, whose elements are the
            // same list -- the check written once
            w.expr(self, v, 0)?;
            return Ok(());
        }
        let json = |w: &mut SqlWriter| -> Result<(), Refusal> {
            if let SqlExpr::Cast {
                target: SqlType::Scalar(Scalar::Json),
                ..
            } = v
            {
                // a value cast to JSON already: CAST AS JSON passes JSON through untouched, so a second is the same
                w.expr(self, v, 0)?;
                return Ok(());
            }
            w.append("CAST(");
            if stored_variant(v) {
                self.navigated(w, v)?;
            } else {
                w.expr(self, v, 0)?;
            }
            w.append(" AS JSON)");
            Ok(())
        };
        if holds_a_check(v) {
            w.append("list_extract(list_transform([").piece(&json)?;
            w.append("], lambda __vj: CASE WHEN json_type(__vj) = 'ARRAY' THEN CAST(json_extract(__vj,");
            w.append(" '$[*]') AS JSON[]) WHEN __vj IS NULL OR json_type(__vj) = 'NULL' THEN NULL ELSE");
            w.append(" error('Expect variant that contains an ''ARRAY'', but got ''' || json_type(__vj) || '''')");
            w.append(" END), 1)");
            return Ok(());
        }
        w.append("(CASE WHEN json_type(")
            .piece(&json)?
            .append(") = 'ARRAY' THEN CAST(json_extract(")
            .piece(&json)?;
        w.append(", '$[*]') AS JSON[]) WHEN ")
            .piece(&json)?
            .append(" IS NULL OR json_type(")
            .piece(&json)?;
        w.append(") = 'NULL' THEN NULL ELSE error('Expect variant that contains an ''ARRAY'',");
        w.append(" but got ''' || json_type(")
            .piece(&json)?
            .append(") || '''') END)");
        Ok(())
    }

    fn struct_insert(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        let name = match arg(args, 1)? {
            SqlExpr::StringLit { value, .. } => value,
            other => return Err(Refusal::class_cast(crate::java::simple_name(other), "StringLit")),
        };
        w.append("struct_insert(").expr(self, arg(args, 0)?, 0)?.append(", \"");
        w.append(&name.replace('"', "\"\""))
            .append("\" := ")
            .expr(self, arg(args, 2)?, 0)?
            .append(")");
        Ok(())
    }

    /// A scalar cast of a variant access extracts text first (`->>`); a whole stored Variant casts as it is, but to
    /// text.
    /// A Float literal cast to DOUBLE is written bare here (`float_literal_as_double`): a negative one starts with a
    /// minus (Java's `writesLeadingMinus`, main's `90cc680618`).
    fn writes_leading_minus(&self, x: &SqlExpr) -> bool {
        if let SqlExpr::Cast { value, target, .. } = x
            && *target == SqlType::Scalar(Scalar::Double)
            && let SqlExpr::FloatLit { value: f, .. } = value.as_ref()
            && f.value().is_finite()
        {
            return f.value().is_sign_negative();
        }
        ansi::writes_leading_minus(self, x)
    }

    /// A literal only (main's register S399, merged 2026-11-30): a TIMESTAMP literal is microseconds; any other value
    /// DuckDB types as a date-time may be a `TIMESTAMP_NS` its type does not say, read by `judged_cast`.
    fn judges_as_held(&self, value: &SqlExpr, target: &SqlType, reason: lite_sql::Reason) -> bool {
        reason == lite_sql::Reason::Judge
            && matches!(value, SqlExpr::TimestampLit { .. })
            && ansi::judges_as_held(value, target, reason)
    }

    /// The judge's instant (register S399; S181, the user's rule of 2026-11-22; Java's `variantAwareCast`'s judged
    /// arms): to the microsecond (`JUDGE`), a value DuckDB types as a date-time read as its TIMESTAMP, a nanosecond one
    /// with a digit past the sixth refused, and one written as its text read as DuckDB's TIMESTAMP, a text with a
    /// nonzero digit past the sixth refused; to the nanosecond (`JUDGE_NANOS`), DuckDB's TIMESTAMP_NS, a value outside
    /// the days it holds refused, a text with a nonzero digit past the ninth too.
    fn judged_cast(
        &self,
        w: &mut SqlWriter,
        v: &SqlExpr,
        target: &SqlType,
        reason: lite_sql::Reason,
    ) -> Result<(), Refusal> {
        let typed = matches!(
            v.r#type(),
            TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Timestamp),
                ..
            }
        );
        if *target == SqlType::Scalar(Scalar::Timestamp) && reason == lite_sql::Reason::Judge {
            if typed {
                w.append("(CASE WHEN ")
                    .expr(self, v, 4)?
                    .append(" IS NULL THEN NULL WHEN CAST(");
                w.expr(self, v, 0)?
                    .append(" AS TIMESTAMP) <> ")
                    .expr(self, v, 4)?
                    .append(" THEN ");
                ansi::judged_raise(self, w, 6)?;
                w.append(" ELSE CAST(").expr(self, v, 0)?.append(" AS TIMESTAMP) END)");
                return Ok(());
            }
            let pattern = ansi::digit_past(6);
            return ansi::judged_text(
                self,
                w,
                v,
                6,
                &|w: &mut SqlWriter| {
                    w.append("regexp_matches(")
                        .expr(self, v, 0)?
                        .append(&format!(", '{pattern}')"));
                    Ok(())
                },
                &|w: &mut SqlWriter| {
                    w.append("CAST(").expr(self, v, 0)?.append(" AS TIMESTAMP)");
                    Ok(())
                },
            );
        }
        if *target == SqlType::Scalar(Scalar::Timestamp) && reason == lite_sql::Reason::JudgeNanos {
            let micros = |w: &mut SqlWriter| -> Result<(), Refusal> {
                if typed {
                    w.expr(self, v, 0)?;
                } else {
                    w.append("CAST(").expr(self, v, 0)?.append(" AS TIMESTAMP)");
                }
                Ok(())
            };
            w.append("(CASE WHEN ")
                .expr(self, v, 4)?
                .append(" IS NULL THEN NULL WHEN ");
            if !typed {
                w.append("regexp_matches(")
                    .expr(self, v, 0)?
                    .append(&format!(", '{}') THEN ", ansi::digit_past(9)));
                ansi::judged_raise(self, w, 9)?;
                w.append(" WHEN ");
            }
            micros(w)?;
            w.append(&format!(" < TIMESTAMP '{FIRST_NANOS_DAY}' OR "));
            micros(w)?;
            w.append(&format!(" >= TIMESTAMP '{DAY_PAST_NANOS}' THEN "));
            ansi::judged_range_raise(self, w, FIRST_NANOS_DAY, "2262-04-10")?;
            w.append(" ELSE CAST(")
                .expr(self, v, 0)?
                .append(" AS TIMESTAMP_NS) END)");
            return Ok(());
        }
        self.variant_aware_cast(w, v, target, false)
    }

    fn variant_aware_cast(
        &self,
        w: &mut SqlWriter,
        value: &SqlExpr,
        target: &SqlType,
        conform: bool,
    ) -> Result<(), Refusal> {
        if matches!(target, SqlType::Scalar(Scalar::Timestamp)) {
            self.microseconds_only(value, "a cast to its TIMESTAMP")?;
        }
        if !matches!(target, SqlType::Array { .. })
            && let SqlExpr::Call {
                r#fn: SqlFn::VariantGet,
                args,
                ..
            } = value
        {
            w.append("CAST((");
            self.navigated(w, arg(args, 0)?)?;
            w.append(" ->> ").expr(self, arg(args, 1)?, 8)?.append(") AS ");
            let t = ansi::cast_type_name(self, target)?;
            w.append(&t).append(")");
            return Ok(());
        }
        if stored_variant(value)
            && !matches!(
                target,
                SqlType::Scalar(Scalar::Varchar | Scalar::TemporalText | Scalar::DecimalText)
            )
        {
            w.append("CAST(");
            self.navigated(w, value)?;
            w.append(" AS ");
            let t = ansi::cast_type_name(self, target)?;
            w.append(&t).append(")");
            return Ok(());
        }
        // a Float literal cast to DOUBLE is the double itself, its exponent form, which DuckDB reads correctly rounded
        // (its DECIMAL-to-DOUBLE cast is not: main's B3 step 1b)
        if *target == SqlType::Scalar(Scalar::Double)
            && let SqlExpr::FloatLit { value: f, .. } = value
            && f.value().is_finite()
        {
            return self.float_literal_as_double(w, value);
        }
        ansi::variant_aware_cast(self, w, value, target, conform)
    }

    /// A Float literal as DuckDB's double: the double itself, its exponent form (main's B3 step 1b).
    fn float_literal_as_double(&self, w: &mut SqlWriter, f: &SqlExpr) -> Result<(), Refusal> {
        if let SqlExpr::FloatLit { value, .. } = f {
            w.append(&crate::java::double_literal(value.value()));
            return Ok(());
        }
        w.append("CAST(").expr(self, f, 0)?.append(" AS DOUBLE)");
        Ok(())
    }

    /// splitPart over the list encoding: `list_extract(list_filter(string_split(s, t), lambda x: x <> ''), p)`.
    fn split_part_call(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        use crate::build::{call, derived, lambda, string_lit};
        let parts = call(SqlFn::Split, vec![arg(a, 0)?.clone(), arg(a, 1)?.clone()]);
        let non_empty = call(
            SqlFn::ListFilter,
            vec![
                parts,
                lambda(&["x"], call(SqlFn::NotEqual, vec![derived(None, "x"), string_lit("")])),
            ],
        );
        self.expr(w, &call(SqlFn::ListGet, vec![non_empty, arg(a, 2)?.clone()]), 0)
    }

    /// DuckDB's own json_type names.
    fn json_kind_name(&self, kind: JsonKind) -> Result<String, Refusal> {
        Ok(match kind {
            JsonKind::Object => "OBJECT",
            JsonKind::Array => "ARRAY",
            JsonKind::Null => "NULL",
            JsonKind::String => "VARCHAR",
            JsonKind::Integer => "BIGINT",
            JsonKind::UnsignedInteger => "UBIGINT",
            JsonKind::Float => "DOUBLE",
            JsonKind::Boolean => "BOOLEAN",
        }
        .to_owned())
    }

    /// A DATE is `DATE`; no other type's name is compared.
    fn typeof_name(&self, scalar: Scalar) -> Result<String, Refusal> {
        if scalar == Scalar::Date {
            return Ok("DATE".to_owned());
        }
        Err(Refusal::capability(format!(
            "a TYPEOF compared with {scalar}'s name reached DuckDB"
        )))
    }

    /// Measured on DuckDB 1.4: the standard spellings of the store writes.
    fn insert_select(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        ansi::standard_insert_select(self, dml)
    }

    fn update(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        ansi::standard_update(self, dml)
    }

    fn delete_where(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        ansi::standard_delete_where(self, dml)
    }

    fn merge(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        ansi::standard_merge(self, dml)
    }

    fn variant_of(&self, w: &mut SqlWriter, value: crate::writer::Piece<'_>) -> Result<(), Refusal> {
        self.grid_variant_of(w, value)
    }

    fn array_of_cells(&self, w: &mut SqlWriter, cell: crate::writer::Piece<'_>) -> Result<(), Refusal> {
        self.grid_array_of_cells(w, cell)
    }

    /// Measured on DuckDB 1.5.6.0 (main's S3c, 2026-10-30).
    fn writes_grid_reports(&self) -> bool {
        true
    }

    /// DuckDB's own reader over the runner's copy, its path the one `?` (main's A3): strict -- no detection, the header
    /// read and dropped, each column named and text (the INSERT casts each cell into its column), a record of another
    /// width refused (`strict_mode`), an empty or quoted empty cell NULL -- in the declared delimiter and quote, a quote
    /// doubled within a quoted cell; a record as long as the load admits a file (`max_line_size`, the load's size
    /// limit) and its read buffer the same size (main's PR #95 fix, 2026-11-12).
    fn csv_load(&self, load: &SqlDml) -> Result<crate::dialect::CsvLoad, Refusal> {
        // its raises sites of the load's one table (main's phase D Phase 2)
        ansi::collecting_sites(self, || self.csv_statements(load), |l, sites| Ok(l.with_sites(sites)))
    }
}

/// The labels a select writes, as DuckDB reads them (a delimited one by its body): its aliases, a column's own label, a
/// star's columns; and how many per-key names it writes (`_pk<n>_<stem>`, the key's place the runner's, so any name
/// with the per-key prefix may be one of them) (Java's `DuckDb.Labels`, main's #150).
struct Labels {
    names: Vec<String>,
    per_key: usize,
}

impl Labels {
    /// How many of these labels `name` matches, as DuckDB matches an ORDER BY name: without regard to case (Java's
    /// folding is at least as wide as DuckDB's, so it errs toward more matches, and the expression).
    fn matching(&self, name: &str) -> usize {
        let same = self
            .names
            .iter()
            .filter(|n| crate::java::equals_ignore_case(name, n))
            .count();
        if crate::java::starts_with_ignore_case(name, ansi::PER_KEY_PREFIX) {
            same + self.per_key
        } else {
            same
        }
    }
}

/// Whether `e` holds a `toMany(@Variant)` check anywhere in its tree, through the one structural contract every walker
/// shares (`children`): the one value `variant_elements` binds once (Java's `holdsACheck`, main's #150).
fn holds_a_check(e: &SqlExpr) -> bool {
    if let SqlExpr::Call {
        r#fn: SqlFn::VariantElements,
        ..
    } = e
    {
        return true;
    }
    crate::typing::any_child(e, holds_a_check)
}

impl DuckDb {
    /// `s`'s labels ([`Labels`]); `None` where one is not known here: a star over a source that declares no columns, a
    /// value with no label of lite's (the database's own label is its text) (Java's `labelsWritten`, main's #150).
    fn labels_written(&self, s: &SqlSelect) -> Result<Option<Labels>, Refusal> {
        let mut names = Vec::new();
        let mut per_key = 0;
        for p in &s.projections {
            let implicit = if p.alias.is_none() {
                self.implicit_label(p)?
            } else {
                None
            };
            if p.out.as_ref().is_some_and(|o| o.origin == Origin::PerKey)
                || matches!(&p.expr, SqlExpr::Column(c) if c.origin == Some(Origin::PerKey))
            {
                per_key += 1;
            } else if let Some(alias) = &p.alias {
                names.push(self.label_read(&self.alias_ident(alias)));
            } else if let Some(implicit) = implicit {
                names.push(self.label_read(&implicit));
            } else if let SqlExpr::Column(c) = &p.expr {
                names.push(self.label_read(&self.column_name(c)?));
            } else if let SqlExpr::Star { table, .. } | SqlExpr::StarExcept { table, .. } = &p.expr {
                let except: &[String] = match &p.expr {
                    SqlExpr::StarExcept { except, .. } => except,
                    _ => &[],
                };
                let mut spelled = Vec::new();
                if !ansi::starred(&s.from, table.as_deref(), except, false, &mut spelled)? {
                    return Ok(None);
                }
                for sp in &spelled {
                    let alias = sp
                        .alias
                        .as_deref()
                        .ok_or_else(|| Refusal::null_pointer("a starred projection without its alias"))?;
                    names.push(self.label_read(&self.alias_ident(alias)));
                }
            } else {
                return Ok(None);
            }
        }
        Ok(Some(Labels { names, per_key }))
    }

    /// A written identifier as DuckDB reads it: a delimited one's body, its doubled quotes single (Java's `labelRead`).
    fn label_read(&self, written: &str) -> String {
        let quote = self.lexicon().quote_char();
        if ansi::quoted_identifier(written, quote) {
            let q = quote.to_string();
            let body = &written[quote.len_utf8()..written.len() - quote.len_utf8()];
            body.replace(&format!("{q}{q}"), &q)
        } else {
            written.to_owned()
        }
    }

    /// `k` written by the name of the one projection that IS it (`order_by_keys`), else as it is (Java's
    /// `byOutputName`).
    fn by_output_name<'a>(
        &self,
        s: &SqlSelect,
        k: &'a lite_sql::SortKey,
        labels: Option<&Labels>,
    ) -> Result<Cow<'a, lite_sql::SortKey>, Refusal> {
        let Some(labels) = labels else {
            return Ok(Cow::Borrowed(k));
        };
        if matches!(
            k.expr,
            SqlExpr::Column(_) | SqlExpr::IntLit { .. } | SqlExpr::StringLit { .. }
        ) {
            return Ok(Cow::Borrowed(k));
        }
        let mut only: Option<&Projection> = None;
        for p in &s.projections {
            if p.expr == k.expr {
                if only.is_some() {
                    return Ok(Cow::Borrowed(k));
                }
                only = Some(p);
            }
        }
        let Some(only) = only else {
            return Ok(Cow::Borrowed(k));
        };
        let Some(alias) = &only.alias else {
            return Ok(Cow::Borrowed(k));
        };
        if only.out.as_ref().is_some_and(|o| o.origin == Origin::PerKey) {
            return Ok(Cow::Borrowed(k));
        }
        let by_name = Column {
            table: None,
            name: alias.clone(),
            r#type: TypeFact::Unknown,
            origin: Some(Origin::Derived),
        };
        let written = self.column_ref(&by_name)?;
        if written != self.alias_ident(alias) || labels.matching(&self.label_read(&written)) != 1 {
            return Ok(Cow::Borrowed(k));
        }
        Ok(Cow::Owned(crate::build::sort_key(
            SqlExpr::Column(by_name),
            k.ascending,
            k.null_order,
            k.output_name.clone(),
        )))
    }
}

impl DuckDb {
    /// Java's `csvStatements`: the load's statements, its sites not yet attached.
    fn csv_statements(&self, load: &SqlDml) -> Result<crate::dialect::CsvLoad, Refusal> {
        let l = ansi::load_csv(load)?;
        let mut columns = Vec::with_capacity(l.columns.len());
        for i in 0..l.columns.len() {
            columns.push(format!("{}: 'VARCHAR'", self.string_lit(&format!("c{i}"))?));
        }
        let delimiter = self.string_lit(&l.delimiter.to_string())?;
        let quote = self.string_lit(&l.quote.to_string())?;
        let size = i64::from(l.size_limit_megabytes) * 1024 * 1024;
        crate::dialect::CsvLoad::new(
            vec![format!(
                "{} SELECT * FROM read_csv(?, header = true, delim = {delimiter}, quote = {quote}, escape = {quote}, \
                 auto_detect = false, strict_mode = true, nullstr = '', max_line_size = {size}, buffer_size = {size}, \
                 columns = {{{}}})",
                ansi::csv_insert_into(self, load)?,
                columns.join(", ")
            )],
            Vec::new(),
        )
    }
}

/// The days DuckDB's `TIMESTAMP_NS` holds, whole (Java's `FIRST_NANOS_DAY`, `DAY_PAST_NANOS`; measured on 1.5.6,
/// 2026-11-22).
const FIRST_NANOS_DAY: &str = "1677-09-22";
const DAY_PAST_NANOS: &str = "2262-04-11";

impl DuckDb {
    /// `writer.function(name, args)`: this database's plain spelling of a call.
    fn plain(&self, w: &mut SqlWriter, name: &str, args: &[SqlExpr]) -> Result<(), Refusal> {
        w.function(self, name, args)?;
        Ok(())
    }
}

// ==================================================================
// DuckDB's `SqlDialect`: the renders as its renderer writes them, and what DuckDb.java overrides of the interface
// ==================================================================

/// DuckDB's own name for an in-memory database: a connection's path (`jdbc:duckdb::memory:`) and an `ATTACH`'s.
pub const IN_MEMORY: &str = ":memory:";

/// Every canonical DuckDB type (`duckdb_types().logical_type`) a Database declares, and how (Java's `CATALOG_TYPES`, in
/// its order). DECIMAL is declared from its precision and scale; a canonical type is here, in [`CATALOG_REFUSED`], or
/// DECIMAL.
pub fn catalog_types() -> Vec<(&'static str, CatalogType)> {
    // a type Pure cannot name is declared OTHER: a Pure String, read as its text wherever it is referenced
    let other = || CatalogType::as_stored("OTHER");
    // nested: a Variant as stored
    let variant = || CatalogType::as_stored("SEMISTRUCTURED");
    vec![
        ("VARCHAR", CatalogType::as_stored("VARCHAR(4096)")),
        ("BOOLEAN", CatalogType::as_stored("BIT")),
        ("TINYINT", CatalogType::as_stored("TINYINT")),
        ("SMALLINT", CatalogType::as_stored("SMALLINT")),
        ("INTEGER", CatalogType::as_stored("INTEGER")),
        ("BIGINT", CatalogType::as_stored("BIGINT")),
        // an unsigned or 128-bit integer holds values its signed width cannot: the next width, or exact decimals
        ("UTINYINT", CatalogType::as_stored("SMALLINT")),
        ("USMALLINT", CatalogType::as_stored("INTEGER")),
        ("UINTEGER", CatalogType::as_stored("BIGINT")),
        (
            "UBIGINT",
            CatalogType::converted("DECIMAL(20,0)", "CAST(%s AS DECIMAL(20,0))"),
        ),
        (
            "HUGEINT",
            CatalogType::converted("DECIMAL(38,0)", "CAST(%s AS DECIMAL(38,0))"),
        ),
        ("FLOAT", CatalogType::as_stored("REAL")),
        ("DOUBLE", CatalogType::as_stored("DOUBLE")),
        ("DATE", CatalogType::as_stored("DATE")),
        ("TIMESTAMP", CatalogType::as_stored("TIMESTAMP")),
        ("TIMESTAMP_S", CatalogType::as_stored("TIMESTAMP")),
        ("TIMESTAMP_MS", CatalogType::as_stored("TIMESTAMP")),
        ("TIMESTAMP_NS", CatalogType::as_stored("TIMESTAMP")),
        // a zoned timestamp is its UTC instant: read in place under the UTC session, a copy holds its UTC wall time
        (
            "TIMESTAMP WITH TIME ZONE",
            CatalogType::copy_converted("TIMESTAMP", "CAST(timezone('UTC', %s) AS TIMESTAMP)"),
        ),
        ("TIME", other()),
        ("TIME WITH TIME ZONE", other()),
        ("UUID", other()),
        ("INTERVAL", other()),
        ("BIT", other()),
        ("BIGNUM", other()),
        ("ENUM", other()),
        ("STRUCT", variant()),
        ("LIST", variant()),
        ("MAP", variant()),
        ("UNION", variant()),
        ("ARRAY", variant()),
        // bytes: the column is left out, by name, and the table still opens
        ("BLOB", CatalogType::left_out("bytes: no Pure Database type holds them")),
    ]
}

/// Canonical types refused, each with its reason (Java's `CATALOG_REFUSED`).
pub const CATALOG_REFUSED: &[(&str, &str)] = &[
    ("GEOMETRY", "a spatial value: no Pure Database type holds it"),
    ("UHUGEINT", "not yet decided"),
    ("TIME_NS", "not yet decided"),
    ("VARIANT", "not yet decided"),
    ("NULL", "a column of no type"),
    ("TYPE", "a type, not a value"),
];

/// DuckDB's catalog decisions as one [`CatalogRules`] (Java's `CATALOG_RULES`): JSON, an alias of VARCHAR, known by its
/// alias name as a Variant; an unsized DECIMAL refused.
pub static CATALOG_RULES: LazyLock<CatalogRules> = LazyLock::new(|| CatalogRules {
    database: "DuckDB",
    types: catalog_types(),
    aliases: vec![("JSON", CatalogType::as_stored("SEMISTRUCTURED"))],
    refused: CATALOG_REFUSED.to_vec(),
    decimal: "DECIMAL",
    unsized_decimal: None,
});

/// The question every reader asks DuckDB's catalog for a table's columns (Java's `CATALOG_COLUMNS_SQL`: its text
/// block's common indentation stripped, no newline last), `{schema}` and `{table}` filled with string literals.
pub const CATALOG_COLUMNS_SQL: &str = "SELECT c.column_name, c.data_type, t.logical_type, c.numeric_precision, \
c.numeric_scale, NOT c.is_nullable AS not_null
FROM duckdb_columns() c
LEFT JOIN (SELECT DISTINCT type_oid, logical_type FROM duckdb_types()
           WHERE internal AND type_oid IS NOT NULL) t ON t.type_oid = c.data_type_id
WHERE c.database_name = current_database() AND c.schema_name = {schema} AND c.table_name = {table}
ORDER BY c.column_index";

impl DuckDb {
    /// `to_json(value)` (main's S3c, 2026-10-30): a raw grid's cell carried as DuckDB's JSON.
    fn grid_variant_of(&self, w: &mut SqlWriter, value: crate::writer::Piece<'_>) -> Result<(), Refusal> {
        w.append("to_json(").piece(value)?.append(")");
        Ok(())
    }

    /// A list literal, `[c1, c2, ...]` (main's S3c, 2026-10-30).
    fn grid_array_of_cells(&self, w: &mut SqlWriter, cell: crate::writer::Piece<'_>) -> Result<(), Refusal> {
        w.append("[");
        w.region("", ", ", None, |w| {
            cell(w)?;
            Ok(())
        })?;
        w.append("]");
        Ok(())
    }
}

impl crate::dialect::SqlDialect for DuckDb {
    fn passed(&self, query: SqlQuery) -> Result<SqlQuery, Refusal> {
        ansi::passed(self, query)
    }

    fn passed_audited(&self, query: SqlQuery) -> Result<SqlQuery, Refusal> {
        ansi::passed_audited(self, query)
    }

    /// The payload bound as one parameter, split by the database (main's JSON pass, 2026-11-11).
    fn deliver(&self, payload: &crate::dialect::DataPayload) -> Result<SqlSource, Refusal> {
        Ok(payload.bound())
    }

    /// 6 digits of a second (main's DuckDb.java at 4dfbb5b76, merged 2026-11-23).
    fn timestamp_column_digits(&self) -> i32 {
        6
    }

    /// 9: its TIMESTAMP_NS keeps nanoseconds (main's DuckDb.java at `2a35b99442`, ruling 7).
    fn finest_timestamp_digits(&self) -> i32 {
        9
    }

    /// None: its errors carry a raise's text (main's DuckDb.java at 4dfbb5b76, merged 2026-11-23).
    fn raise_read_back(&self) -> Option<crate::dialect::RaiseReadBack> {
        None
    }

    /// None the database must have that a session statement cannot set (main's DuckDb.java at 4dfbb5b76, merged 2026-11-23).
    fn database_settings(&self) -> Option<crate::dialect::DatabaseSettings> {
        None
    }

    fn dialect_name(&self) -> &'static str {
        AnsiSqlRenderer::simple_name(self)
    }

    fn render(&self, query: SqlQuery) -> Result<String, Refusal> {
        AnsiSqlRenderer::render(self, query)
    }

    fn render_inline(&self, query: SqlQuery) -> Result<String, Refusal> {
        ansi::render_inline(self, query)
    }

    fn render_statement(&self, query: SqlQuery) -> Result<RenderedStatement, Refusal> {
        AnsiSqlRenderer::render_statement(self, query)
    }

    fn render_ddl(&self, ddl: &SqlDdl) -> Result<String, Refusal> {
        AnsiSqlRenderer::render_ddl(self, ddl)
    }

    fn render_dml(&self, dml: &SqlDml) -> Result<String, Refusal> {
        AnsiSqlRenderer::render_dml(self, dml)
    }

    fn render_dml_statement(&self, dml: &SqlDml) -> Result<RenderedStatement, Refusal> {
        AnsiSqlRenderer::render_dml_statement(self, dml)
    }

    fn csv_load(&self, load: &SqlDml) -> Result<crate::dialect::CsvLoad, Refusal> {
        AnsiSqlRenderer::csv_load(self, load)
    }

    fn stored_name(&self, name: &str, declared_quoted: bool) -> String {
        AnsiSqlRenderer::stored_name(self, name, declared_quoted)
    }

    fn physical_name(&self, name: &str) -> String {
        AnsiSqlRenderer::physical_name(self, name)
    }

    fn insert_column_name(&self, name: &str, declared_quoted: bool) -> String {
        AnsiSqlRenderer::insert_column_name(self, name, declared_quoted)
    }

    fn reads_stored(&self, t: &ColumnType) -> bool {
        <DuckDb as AnsiSqlRenderer>::reads_stored(t)
    }

    fn table_name_spelled(&self, name: &str, quoting: lite_sql::NameQuoting) -> String {
        AnsiSqlRenderer::table_name(self, name, quoting)
    }

    /// An embedded engine.
    fn in_process(&self) -> bool {
        true
    }

    /// Written beside this dialect ([`DuckDbHostOperations`]).
    fn host_operations(&self) -> Box<dyn HostOperations> {
        Box::new(DuckDbHostOperations)
    }

    /// DuckDB's own name for an in-memory database: legend-engine's DuckDB opens `jdbc:duckdb:<path>`.
    fn in_memory_path(&self) -> Option<String> {
        Some(IN_MEMORY.to_owned())
    }

    /// DuckDB sessions pin UTC: the driver's Timestamps are wall-preserving under it.
    fn session_setup(&self) -> Vec<String> {
        vec!["SET TimeZone='UTC'".to_owned()]
    }

    /// One thread for a test plan's session, so a test body's outcome is one on every run (`main`'s DuckDb.java,
    /// G10, merged 2026-11-30).
    fn test_session_setup(&self) -> Vec<String> {
        vec!["SET threads TO 1".to_owned()]
    }

    /// An effect segment runs as one transaction: DuckDB's DDL is transactional.
    fn script(&self, statements: &[String]) -> String {
        // each statement ended by one `;` (main's #153: terminatedEach, never `;;`)
        format!(
            "BEGIN TRANSACTION;\n{}\nCOMMIT;",
            crate::dialect::terminated_each(statements)
        )
    }

    fn script_abort(&self) -> Option<String> {
        Some("ROLLBACK".to_owned())
    }

    /// A DuckDB column, from its structured catalog ([`CATALOG_RULES`]).
    fn catalog_type(&self, column: &CatalogColumn) -> Result<CatalogType, Refusal> {
        CATALOG_RULES.type_of(column)
    }

    /// DuckDB matches a name case-insensitively, so a bare declaration reaches every catalog name.
    fn bare_name_reaches(&self, catalog_name: &str) -> Result<bool, Refusal> {
        let _ = catalog_name;
        Ok(true)
    }

    /// DuckDB's star modifier, `* REPLACE (<conversion> AS "<column>", ...)`.
    fn copy_select_list(&self, conversions: &[Conversion]) -> Result<String, Refusal> {
        if conversions.is_empty() {
            return Ok("*".to_owned());
        }
        let items: Vec<String> = conversions
            .iter()
            .map(|c| format!("{} AS {}", c.sql, sql_ident(&c.column)))
            .collect();
        Ok(format!("* REPLACE ({})", items.join(", ")))
    }

    /// [`CATALOG_COLUMNS_SQL`], each placeholder filled by its place in the template, so a name holding `{table}`
    /// stays a name.
    fn catalog_columns_query(&self, schema: &str, table: &str) -> Result<String, Refusal> {
        const SCHEMA: &str = "{schema}";
        const TABLE: &str = "{table}";
        let (s, t) = match (CATALOG_COLUMNS_SQL.find(SCHEMA), CATALOG_COLUMNS_SQL.find(TABLE)) {
            (Some(s), Some(t)) => (s, t),
            _ => {
                return Err(Refusal::illegal_state(
                    "the catalog question's template names no {schema} or {table}",
                ));
            }
        };
        Ok(format!(
            "{}{}{}{}{}",
            &CATALOG_COLUMNS_SQL[..s],
            self.string_lit(schema)?,
            &CATALOG_COLUMNS_SQL[s + SCHEMA.len()..t],
            self.string_lit(table)?,
            &CATALOG_COLUMNS_SQL[t + TABLE.len()..]
        ))
    }

    /// Measured 2026-10-20: setTransactionIsolation refused, every transaction a snapshot.
    fn keys_snapshot(&self) -> Result<KeysSnapshot, Refusal> {
        Ok(KeysSnapshot::Transaction)
    }

    /// Measured 2026-10-20: 70,000 columns answered, no limit met.
    fn result_column_limit(&self) -> Result<Option<i32>, Refusal> {
        Ok(None)
    }
}
