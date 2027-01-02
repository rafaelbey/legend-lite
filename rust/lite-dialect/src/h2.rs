// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `H2` (`core/src/main/java/com/legend/sql/dialect/H2.java`), the H2 execution dialect: the base renderer
//! plus executable SQL for lite's ONE H2, 2.5.252 -- native QUALIFY, no LATERAL (the collection carrier rides JSON),
//! typed-JSON navigation (`(j)."field"`, `(j)[i]` one-based), case-sensitive names (a derived label quoted always, a
//! physical name as the DDL spelled it) -- and, as its [`crate::SqlDialect`], its session facts.
//!
//! Until `main`'s 2026-11-05 (merged 2026-11-10) a second dialect, `H2Modern` (`extends H2`, chosen for a server of 2.3
//! and later), spelled the navigation and H2 refused it; `main` folded its overrides into H2 (`variantGet`,
//! `structLit`, `structGet`, LIST_LENGTH by `CARDINALITY`, the navigation cast) and deleted it with every plan's server
//! versions (register S141), so this struct is H2 alone.

use crate::ansi::{self, part};
use crate::catalog::{self, TypeCode, Types};
use crate::dialect::KeysSnapshot;
use crate::h2_passes::h2_passes;
use crate::java::{sql_type_text, type_fact_text};
use crate::refusal::{Refusal, arg};
use crate::renderer::{AnsiSqlRenderer, AnsiState, Lexicon, PlanParam};
use crate::rewriter::SqlRewriter;
use crate::statement::RenderedStatement;
use crate::writer::SqlWriter;
use lite_sql::{
    AggFn, Bound, Column, ColumnKind, ColumnType, DateFmt, DateFmtPart, DatePart, DeclaredKind, JsonKind, NameQuoting,
    NullOrder, Origin, OutputCol, Projection, Reducer, Scalar, SortKey, SqlDdl, SqlDml, SqlExpr, SqlFn, SqlQuery,
    SqlSelect, SqlSource, SqlType, StructField, StructLitField, TypeFact,
};
use std::sync::LazyLock;

/// The H2 dialect: one per render, as Java's `new H2()` or `new H2(settings)`.
#[derive(Debug)]
pub struct H2 {
    ansi: AnsiState,
    /// The settings this H2 was made with, its connection's data (Java's `H2(List<Setting>)`, main's P8 and L6,
    /// 2026-12-02/03, merged at `2a35b99442`, the owner's ruling 54): the product's ([`PRODUCT_SETTINGS`]) unless the
    /// seam's spec states others (legend-engine's door states legend-engine's, `MODE=LEGACY` and
    /// `DEFAULT_NULL_ORDERING=HIGH`).
    settings: Vec<(String, String)>,
}

impl Default for H2 {
    fn default() -> H2 {
        H2 {
            ansi: AnsiState::default(),
            settings: PRODUCT_SETTINGS
                .iter()
                .map(|(n, v)| ((*n).to_owned(), (*v).to_owned()))
                .collect(),
        }
    }
}

impl H2 {
    /// Java's `new H2()`: the product's H2 ([`PRODUCT_SETTINGS`]).
    pub fn new() -> H2 {
        H2::default()
    }

    /// Java's `new H2(settings)`: H2 on a database with `settings`, each a name and its value -- refused, as Java's
    /// `DatabaseSettings` refuses it, where it names none.
    pub fn with_settings(settings: Vec<(String, String)>) -> Result<H2, Refusal> {
        if settings.is_empty() {
            return Err(Refusal::illegal_argument(
                "a database's settings name at least one setting",
            ));
        }
        Ok(H2 {
            settings,
            ..H2::default()
        })
    }
}

/// Java's `H2.CAPS`: no native lists, no correlated explosion (the only probed backend without it), JSON
/// constructors only.
pub const CAPS: crate::carrier::Caps = crate::carrier::Caps {
    native_lists: false,
    correlated_explode: false,
    json_carrier: false,
    native_full_outer: false,
};

/// H2 2.1.214's reserved words, the engine's own list (h2Extension2_1_214.pure:180-192): Java's `ENGINE_LEXICON`, the
/// golden text channel's set, in its order.
pub const ENGINE_RESERVED: &[&str] = &[
    "all",
    "and",
    "array",
    "as",
    "between",
    "case",
    "check",
    "constraint",
    "cross",
    "current_catalog",
    "current_date",
    "current_schema",
    "current_time",
    "current_timestamp",
    "current_user",
    "distinct",
    "except",
    "exists",
    "false",
    "fetch",
    "for",
    "foreign",
    "from",
    "full",
    "group",
    "having",
    "if",
    "in",
    "inner",
    "intersect",
    "interval",
    "is",
    "join",
    "left",
    "like",
    "limit",
    "localtime",
    "localtimestamp",
    "minus",
    "natural",
    "not",
    "null",
    "offset",
    "on",
    "or",
    "order",
    "primary",
    "qualify",
    "row",
    "rownum",
    "select",
    "table",
    "true",
    "union",
    "unique",
    "unknown",
    "using",
    "values",
    "where",
    "window",
    "with",
    "_rowid_",
    "both",
    "groups",
    "ilike",
    "leading",
    "over",
    "partition",
    "range",
    "regexp",
    "rows",
    "top",
    "trailing",
];

/// Stock H2 2.1.214's execution lexicon (Java's `H2.LEXICON`): the engine's list plus the word the stock parser
/// rejects in alias position that the engine's laxer fork omits (`AS right`).
static LEXICON: LazyLock<Lexicon> = LazyLock::new(|| {
    let mut words = ENGINE_RESERVED.to_vec();
    words.push("right");
    Lexicon::new('"', &words)
});

/// H2's catalog names a column's type by its own name (`CHARACTER VARYING`, `DOUBLE PRECISION`) and keeps the declared
/// one beside it: its JDBC driver reads the code by the declared name where there is one and reports a DECIMAL by that
/// name (Java's `H2.CATALOG_GRID_TYPES`; measured 2026-10-16 against `DatabaseMetaData.getColumns` on H2 2.1.214).
static CATALOG_GRID_TYPES: Types = Types {
    type_name: "CASE WHEN declared_data_type = 'DECIMAL' THEN 'DECIMAL' ELSE data_type END",
    type_key: "COALESCE(declared_data_type, data_type)",
    codes: &[
        ("INTEGER", TypeCode::Integer),
        ("CHARACTER VARYING", TypeCode::Varchar),
        ("BIGINT", TypeCode::Bigint),
        ("SMALLINT", TypeCode::Smallint),
        ("TINYINT", TypeCode::Tinyint),
        ("DOUBLE PRECISION", TypeCode::Double),
        ("FLOAT", TypeCode::Float),
        ("REAL", TypeCode::Real),
        ("DECIMAL", TypeCode::Decimal),
        ("NUMERIC", TypeCode::Numeric),
        ("DATE", TypeCode::Date),
        ("TIMESTAMP", TypeCode::Timestamp),
        ("BOOLEAN", TypeCode::Boolean),
        ("CHARACTER", TypeCode::Char),
        ("TIME", TypeCode::Time),
        ("TIMESTAMP WITH TIME ZONE", TypeCode::TimestampWithTimezone),
        ("BINARY VARYING", TypeCode::Varbinary),
        ("BINARY", TypeCode::Binary),
    ],
};

/// A date part as H2's `extract` and `DATEDIFF` name it (and, lower-cased, its `date_trunc`).
fn date_part(p: DatePart) -> Result<&'static str, Refusal> {
    Ok(match p {
        DatePart::Year => "YEAR",
        DatePart::Quarter => "QUARTER",
        DatePart::Month => "MONTH",
        DatePart::Week => "WEEK",
        DatePart::Day => "DAY",
        DatePart::Hour => "HOUR",
        DatePart::Minute => "MINUTE",
        DatePart::Second => "SECOND",
        DatePart::Millisecond => "MILLISECOND",
        DatePart::Microsecond => "MICROSECOND",
        DatePart::Nanosecond => {
            return Err(Refusal::capability(
                "a nanosecond part has no measured H2 spelling (the Cypher island's nanosecond leg is DuckDB's)",
            ));
        }
        DatePart::DayOfYear => "DOY",
        DatePart::IsoDayOfWeek => "ISODOW",
    })
}

/// A DurationUnit's part as H2's `dateadd` unit keyword (the engine's `mapToDBUnitType`).
fn date_unit(unit: DatePart) -> Result<&'static str, Refusal> {
    Ok(match unit {
        DatePart::Year => "YEAR",
        DatePart::Month => "MONTH",
        DatePart::Week => "WEEK",
        DatePart::Day => "DAY",
        DatePart::Hour => "HOUR",
        DatePart::Minute => "MINUTE",
        DatePart::Second => "SECOND",
        DatePart::Millisecond => "MILLISECOND",
        DatePart::Microsecond => "MICROSECOND",
        DatePart::Quarter | DatePart::Nanosecond | DatePart::DayOfYear | DatePart::IsoDayOfWeek => {
            return Err(Refusal::capability(format!(
                "interval unit '{unit}' reached a dialect without a dateadd unit"
            )));
        }
    })
}

/// H2's window-frame interval: the SQL standard's quoted singular form (`INTERVAL '3' DAY`); weeks are 7-day
/// multiples.
fn h2_interval(n: i64, unit: &str) -> String {
    let u = unit.to_uppercase();
    if u == "WEEKS" || u == "WEEK" {
        return format!("INTERVAL '{}' DAY", n.wrapping_mul(7));
    }
    let singular = u.strip_suffix('S').unwrap_or(&u);
    format!("INTERVAL '{n}' {singular}")
}

/// A value whose node shape is boolean (Java's `booleanShaped`): a literal, EXISTS, membership, a comparison, logic, a
/// null test.
fn boolean_shaped(e: &SqlExpr) -> bool {
    match e {
        SqlExpr::BoolLit { .. } | SqlExpr::Exists { .. } | SqlExpr::Membership { .. } => true,
        SqlExpr::Group { inner, .. } => boolean_shaped(inner),
        SqlExpr::Call { r#fn, .. } => matches!(
            r#fn,
            SqlFn::And
                | SqlFn::Or
                | SqlFn::Not
                | SqlFn::Xor
                | SqlFn::Equal
                | SqlFn::NotEqual
                | SqlFn::Less
                | SqlFn::LessEqual
                | SqlFn::Greater
                | SqlFn::GreaterEqual
                | SqlFn::IsNull
                | SqlFn::IsNotNull
                | SqlFn::In
                | SqlFn::IsDistinctFrom
                | SqlFn::NullSafeEqual
                | SqlFn::NullSafeNotEqual
                | SqlFn::StartsWith
                | SqlFn::EndsWith
        ),
        _ => false,
    }
}

/// `[A-Za-z_][A-Za-z0-9_$]*`, the whole part (Java's `String.matches`).
fn bare_part(part: &str) -> bool {
    let mut bytes = part.bytes();
    match bytes.next() {
        Some(b) if b.is_ascii_alphabetic() || b == b'_' => {
            bytes.all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'$')
        }
        _ => false,
    }
}

/// A string's UTF-16 length (Java's `String.length()`).
fn utf16_len(s: &str) -> usize {
    s.encode_utf16().count()
}

impl H2 {
    /// A stored name as the DDL spelled it: pre-quoted as it is, else bare unless it is no plain word or a reserved one.
    fn exec_part(&self, part: &str) -> String {
        // the one check, as alias_ident asks it (main's C4 audit, 2026-11-13: a quote inside walked out)
        if ansi::quoted_identifier(part, '"') {
            return part.to_owned();
        }
        if freed_by_the_engine(part) {
            // H2's own keyword the engine's session frees: the upper-case identifier H2 makes of it bare
            return self.delimited(&part.to_uppercase());
        }
        if !bare_part(part) || self.lexicon().is_reserved(&part.to_lowercase()) {
            // delimited, its quotes doubled
            return self.delimited(part);
        }
        part.to_owned()
    }

    /// `writer.function(name, args)`: this database's plain spelling of a call.
    fn plain(&self, w: &mut SqlWriter, name: &str, args: &[SqlExpr]) -> Result<(), Refusal> {
        w.function(self, name, args)?;
        Ok(())
    }

    /// `RAWTOHEX(HASH('<algorithm>', x))`: a string's digest in lower-case hex.
    fn digest(&self, w: &mut SqlWriter, algorithm: &str, a: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("RAWTOHEX(HASH('")
            .append(algorithm)
            .append("', ")
            .expr(self, arg(a, 0)?, 0)?
            .append("))");
        Ok(())
    }

    /// format(template, args...) over a literal template: H2 has no printf, so the template is a concatenation.
    fn format_arm(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        if let Some(SqlExpr::StringLit { value, .. }) = a.first() {
            return self.format_as_concat(w, value, &a[1..]);
        }
        self.plain(w, "printf", a)
    }

    /// bool = text: a parseable literal becomes the boolean it names; anything else falls through.
    fn equal_arm(&self, w: &mut SqlWriter, a: &[SqlExpr], parent_prec: i32) -> Result<(), Refusal> {
        if a.len() == 2 {
            for i in 0..2 {
                if boolean_shaped(&a[i])
                    && let SqlExpr::StringLit { value, .. } = &a[1 - i]
                {
                    let b = match value.to_lowercase().as_str() {
                        "true" | "t" | "1" | "yes" | "y" => Some(true),
                        "false" | "f" | "0" | "no" | "n" => Some(false),
                        _ => None,
                    };
                    if let Some(b) = b {
                        w.append("(")
                            .expr(self, &a[i], 4)?
                            .append(" = ")
                            .append(if b { "TRUE" } else { "FALSE" });
                        w.append(")");
                        return Ok(());
                    }
                }
            }
        }
        ansi::infix(self, w, SqlFn::Equal, a, parent_prec)
    }

    /// DuckDB's time_bucket with its origins (1970-01-01; weeks the Monday 1969-12-29), which H2 has no function for
    /// (Java's `timeBucket`, main's #212, merged 2026-12-16 at `5947f98e7b`): a fixed unit floors the microseconds since
    /// the origin to the bucket's multiple (a floored modulo); months and years the month index since 1970-01. Only an
    /// integer LITERAL quantity of at least 1 is spelled, and a unit from YEARS down to SECONDS; any other refused by
    /// name.
    fn time_bucket(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        let unit = part(arg(a, 0)?)?;
        let n = arg(a, 1)?;
        let SqlExpr::IntLit { value: q, .. } = n else {
            return Err(Refusal::capability(
                "a time bucket of a quantity that is not an integer literal reached H2: its spelling takes an integer \
                 literal quantity of at least 1 (Pure raises \"Unsupported duration quantity\" below 1, which the \
                 floored modulo would answer)",
            ));
        };
        if *q < 1 {
            return Err(Refusal::capability(format!(
                "a time bucket of quantity {q} reached H2: Pure's timeBucket takes a quantity of at least 1 \
                 (\"Unsupported duration quantity\")"
            )));
        }
        if matches!(unit, DatePart::Millisecond | DatePart::Microsecond) {
            return Err(Refusal::capability(format!(
                "a {unit} time bucket reached H2: Pure's timeBucket takes YEARS down to SECONDS (\"Unsupported \
                 duration unit\"; PR #212's third audit, 2026-12-11)"
            )));
        }
        let t = arg(a, 2)?;
        if let Some(micros) = bucket_micros(unit) {
            let origin = if unit == DatePart::Week {
                "TIMESTAMP '1969-12-29 00:00:00'"
            } else {
                "TIMESTAMP '1970-01-01 00:00:00'"
            };
            let size = |v: &mut SqlWriter| -> Result<(), Refusal> {
                v.append("(CAST(")
                    .expr(self, n, 0)?
                    .append(&format!(" AS BIGINT) * {micros})"));
                Ok(())
            };
            let m = |v: &mut SqlWriter| -> Result<(), Refusal> {
                v.append(&format!("DATEDIFF(MICROSECOND, {origin}, "))
                    .expr(self, t, 0)?
                    .append(")");
                Ok(())
            };
            w.append("DATEADD(MICROSECOND, ")
                .piece(&m)?
                .append(" - MOD(MOD(")
                .piece(&m)?
                .append(", ")
                .piece(&size)?
                .append(") + ")
                .piece(&size)?
                .append(", ")
                .piece(&size)?
                .append(&format!("), {origin})"));
            return Ok(());
        }
        let months = match unit {
            DatePart::Month => 1,
            DatePart::Year => 12,
            _ => 0,
        };
        if months == 0 {
            return Err(Refusal::capability(format!("a {unit} time bucket has no H2 spelling")));
        }
        let k = |v: &mut SqlWriter| -> Result<(), Refusal> {
            v.append("((EXTRACT(YEAR FROM ")
                .expr(self, t, 0)?
                .append(") - 1970) * 12 + EXTRACT(MONTH FROM ")
                .expr(self, t, 0)?
                .append(") - 1)");
            Ok(())
        };
        let size = |v: &mut SqlWriter| -> Result<(), Refusal> {
            v.append("(CAST(")
                .expr(self, n, 0)?
                .append(&format!(" AS BIGINT) * {months})"));
            Ok(())
        };
        w.append("DATEADD(MONTH, ")
            .piece(&k)?
            .append(" - MOD(MOD(")
            .piece(&k)?
            .append(", ")
            .piece(&size)?
            .append(") + ")
            .piece(&size)?
            .append(", ")
            .piece(&size)?
            .append("), TIMESTAMP '1970-01-01 00:00:00')");
        Ok(())
    }

    /// `maxBy`/`minBy` (SQL's ARG_MAX/ARG_MIN, which H2 has neither of; Java's `argExtreme`, main's #212, merged
    /// 2026-12-16 at `5947f98e7b`): the value at the first place of the group's values ordered by the key, the rows whose
    /// key or value is NULL left out; over a window, the window's `OVER` on the array's aggregate, inside its first
    /// place's read.
    fn arg_extreme(
        &self,
        w: &mut SqlWriter,
        direction: &str,
        r: &Reducer,
        window: Option<(&[SqlExpr], &[SortKey], Option<&lite_sql::Frame>)>,
    ) -> Result<(), Refusal> {
        if r.args.len() != 2 || r.distinct || !r.order_by.is_empty() {
            return Err(Refusal::capability(format!("{} of this shape reached H2", r.r#fn)));
        }
        w.append("ARRAY_GET(ARRAY_AGG(")
            .expr(self, &r.args[0], 0)?
            .append(" ORDER BY ")
            .expr(self, &r.args[1], 0)?
            .append(direction)
            .append(") FILTER (WHERE ")
            .expr(self, &r.args[1], 4)?
            .append(" IS NOT NULL AND ")
            .expr(self, &r.args[0], 4)?
            .append(" IS NOT NULL)");
        if let Some((partition_by, order_by, frame)) = window {
            ansi::over(self, w, partition_by, order_by, frame)?;
        }
        w.append(", 1)");
        Ok(())
    }

    /// date_diff: `DATEDIFF(UNIT, a, b)`.
    fn date_diff_arm(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("DATEDIFF(")
            .append(date_part(part(arg(a, 0)?)?)?)
            .append(", ")
            .expr(self, arg(a, 1)?, 0)?;
        w.append(", ").expr(self, arg(a, 2)?, 0)?.append(")");
        Ok(())
    }

    /// split_part over a literal one-character separator and a literal positive index: a separator-count guard and
    /// a `REGEXP_REPLACE` with the separator `\Q...\E`-quoted.
    fn split_part_arm(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        if let SqlExpr::StringLit { value: sep, .. } = arg(a, 1)?
            && utf16_len(sep) == 1
            && let SqlExpr::IntLit { value: ix, .. } = arg(a, 2)?
            && *ix >= 1
        {
            let sep_lit = self.string_lit(sep)?;
            let q = format!("\\Q{sep}\\E");
            let cls = format!("[^{q}]*");
            let pat = self.string_lit(&format!("^(?:{cls}{q}){{{}}}({cls}).*$", ix - 1))?;
            w.append("CASE WHEN (CHAR_LENGTH(")
                .expr(self, &a[0], 0)?
                .append(") - CHAR_LENGTH(REPLACE(");
            w.expr(self, &a[0], 0)?
                .append(", ")
                .append(&sep_lit)
                .append(", ''))) < ")
                .append_long(ix - 1);
            w.append(" THEN '' ELSE REGEXP_REPLACE(")
                .expr(self, &a[0], 0)?
                .append(", ")
                .append(&pat);
            w.append(", '$1') END");
            return Ok(());
        }
        self.plain(w, "split_part", a)
    }

    /// regexp_extract(s, p[, g]): `COALESCE(REGEXP_SUBSTR(s, p, 1, 1, NULL, g), '')`.
    fn regexp_extract_arm(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        if a.len() == 2 || a.len() == 3 {
            w.append("COALESCE(REGEXP_SUBSTR(")
                .expr(self, &a[0], 0)?
                .append(", ")
                .expr(self, &a[1], 0)?;
            w.append(", 1, 1, NULL, ");
            if a.len() == 3 {
                w.expr(self, &a[2], 0)?;
            } else {
                w.append("0");
            }
            w.append("), '')");
            return Ok(());
        }
        self.plain(w, "regexp_extract", a)
    }

    /// The REGEXP_FULL_MATCH arm: `REGEXP_LIKE` anchored `^(?:p)$`.
    fn regexp_full_match(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("REGEXP_LIKE(").expr(self, arg(a, 0)?, 0)?.append(", ");
        match arg(a, 1)? {
            SqlExpr::StringLit { value, .. } => {
                let lit = self.string_lit(&format!("^(?:{value})$"))?;
                w.append(&lit);
            }
            other => {
                w.append("CONCAT('^(?:', ").expr(self, other, 0)?.append(", ')$')");
            }
        }
        w.append(")");
        Ok(())
    }

    /// The ERROR arm: `SIGNAL('45000', ...)`, the message in the U+001F provenance sentinel.
    fn error_arm(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("SIGNAL('45000', CHAR(31) || ");
        if a.len() > 1 {
            w.expr(self, &a[1], 0)?.append(" || CHAR(30) || ");
        }
        w.append("(").expr(self, arg(a, 0)?, 0)?.append(") || CHAR(31))");
        Ok(())
    }

    /// `format` with a literal template as `||` concatenation, each `%d` / `%s` slot cast to VARCHAR.
    fn format_as_concat(&self, w: &mut SqlWriter, template: &str, args: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("(");
        let mut text = String::new();
        let mut slot = 0;
        let mut first = true;
        let mut chars = template.chars();
        while let Some(ch) = chars.next() {
            if ch != '%' {
                text.push(ch);
                continue;
            }
            let Some(spec) = chars.next() else {
                return Err(Refusal::capability(
                    "format template ends in a bare '%' — no H2 spelling",
                ));
            };
            if spec == '%' {
                text.push('%');
                continue;
            }
            if spec != 'd' && spec != 's' {
                return Err(Refusal::capability(format!(
                    "format specifier '%{spec}' reached H2, which has no printf — only %d / %s concatenate"
                )));
            }
            if slot >= args.len() {
                return Err(Refusal::capability("format template has more slots than arguments"));
            }
            if !text.is_empty() {
                w.append(if first { "" } else { " || " })
                    .append("'")
                    .append(&text.replace('\'', "''"))
                    .append("'");
                first = false;
                text.clear();
            }
            w.append(if first { "" } else { " || " })
                .append("CAST(")
                .expr(self, &args[slot], 0)?
                .append(" AS VARCHAR)");
            slot += 1;
            first = false;
        }
        if !text.is_empty() || first {
            w.append(if first { "" } else { " || " })
                .append("'")
                .append(&text.replace('\'', "''"))
                .append("'");
        }
        w.append(")");
        Ok(())
    }

    /// An aggregate by its name; an ordered one pins the reference NULL placement too.
    fn h2_aggregate(&self, w: &mut SqlWriter, name: &str, r: &Reducer) -> Result<(), Refusal> {
        if r.order_by.is_empty() {
            return ansi::aggregate(self, w, name, r);
        }
        w.append(name)
            .append("(")
            .append(if r.distinct { "DISTINCT " } else { "" });
        if r.args.is_empty() {
            w.append("*");
        } else {
            w.list(self, &r.args)?;
        }
        w.append(" ORDER BY ").join(&r.order_by, ", ", |w, k| {
            w.expr(self, &k.expr, 0)?
                .append(if k.ascending { " ASC" } else { " DESC" });
            w.append(match k.null_order {
                None if k.ascending => " NULLS LAST",
                None => " NULLS FIRST",
                Some(NullOrder::NullsFirst) => " NULLS FIRST",
                Some(NullOrder::NullsLast) => " NULLS LAST",
            });
            Ok(())
        })?;
        w.append(")");
        Ok(())
    }

    /// Pure's first() over a group: H2 2.1.214 has no ANY_VALUE, so a comparable scalar takes MIN; a JSON or array
    /// carrier is refused.
    fn any_value(&self, w: &mut SqlWriter, r: &Reducer) -> Result<(), Refusal> {
        let a = arg(&r.args, 0)?;
        if let TypeFact::Typed {
            r#type: SqlType::Scalar(sc),
            ..
        } = a.r#type()
            && *sc != Scalar::Json
        {
            w.append("MIN(").expr(self, a, 0)?.append(")");
            return Ok(());
        }
        let what = match a.r#type() {
            TypeFact::Typed { r#type, .. } => sql_type_text(r#type),
            other => type_fact_text(other),
        };
        Err(Refusal::capability(format!(
            "first() over a group of {what} values has no H2 spelling: this H2 has no ANY_VALUE and MIN needs a \
             comparable scalar"
        )))
    }

    /// `name(level) WITHIN GROUP (ORDER BY value[ DESC])`.
    fn percentile(&self, w: &mut SqlWriter, name: &str, r: &Reducer) -> Result<(), Refusal> {
        let desc = r.order_by.first().is_some_and(|k| !k.ascending);
        w.append(name)
            .append("(")
            .expr(self, arg(&r.args, 1)?, 0)?
            .append(") WITHIN GROUP (ORDER BY ");
        w.expr(self, arg(&r.args, 0)?, 0)?
            .append(if desc { " DESC" } else { "" })
            .append(")");
        Ok(())
    }

    /// A list of the group's values: `JSON_ARRAYAGG(x[ ORDER BY keys] NULL ON NULL)`. H2 2.5.252 rewrites an ORDERED
    /// `JSON_ARRAYAGG` nested in a derived table with its null clause before its `ORDER BY` and then refuses its own
    /// text, so an ordered list of a value the typing proves never NULL is written with no null clause (main's item 3
    /// S4, `ce1c25387d`, merged 2026-11-30); every other list keeps NULL ON NULL.
    fn list_of_values(&self, w: &mut SqlWriter, r: &Reducer) -> Result<(), Refusal> {
        let value = arg(&r.args, 0)?;
        let never_null = !r.order_by.is_empty() && matches!(value.r#type(), TypeFact::Typed { nullable: false, .. });
        w.append("JSON_ARRAYAGG(").expr(self, value, 0)?;
        if !r.order_by.is_empty() {
            // a key with no null order written explicitly, as every sort key is (`sort_key`: NULL the largest), never
            // left to the session's default ordering, which differs by connection (main's #153, the second independent
            // audit of 2026-12-03, F9: legend-engine's door's H2 sessions order NULL high, lite's low)
            w.append(" ORDER BY ")
                .join(&r.order_by, ", ", |w, k: &SortKey| self.sort_key(w, k))?;
        }
        w.append(if never_null { ")" } else { " NULL ON NULL)" });
        Ok(())
    }

    /// A cast TO JSON is the parse intent: `JSON '...'` for a literal, `(x FORMAT JSON)` for dynamic text, a typed
    /// NULL SQL's NULL.
    fn json_parse_cast(&self, w: &mut SqlWriter, value: &SqlExpr) -> Result<(), Refusal> {
        match value {
            SqlExpr::StringLit { value, .. } => {
                let lit = self.string_lit(value)?;
                w.append("JSON ").append(&lit);
            }
            SqlExpr::NullLit { .. } => {
                w.append("CAST(NULL AS JSON)");
            }
            other => {
                w.append("(").expr(self, other, 0)?.append(" FORMAT JSON)");
            }
        }
        Ok(())
    }

    /// translate, where H2's means the same: both literals, `to` at least as long as `from`; refused otherwise.
    fn translate(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        if let SqlExpr::StringLit { value: from, .. } = arg(a, 1)?
            && let SqlExpr::StringLit { value: to, .. } = arg(a, 2)?
            && to.chars().count() >= from.chars().count()
        {
            return self.plain(w, "translate", a);
        }
        Err(Refusal::capability(
            "TRANSLATE reached H2 with a to shorter than its from, or either not a literal: H2's TRANSLATE keeps the \
             characters translate removes",
        ))
    }

    /// A parameter's cast type: its type's, a date-time's to the nanosecond.
    fn parameter_type_name(&self, t: &SqlType) -> Result<String, Refusal> {
        if *t == SqlType::Scalar(Scalar::Timestamp) {
            return Ok("TIMESTAMP(9)".to_owned());
        }
        ansi::cast_type_name(self, t)
    }

    /// LIST_LENGTH: `CARDINALITY` counts a JSON array's elements (probed: 3 for `'[1,2,3]'`); an Array-typed cast over the
    /// list only re-types it and is unwrapped. Java's `IllegalArgumentException` for any other arity.
    fn list_length(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        if a.len() != 1 {
            return Err(Refusal::illegal_argument(format!(
                "LIST_LENGTH takes one list, given {}",
                a.len()
            )));
        }
        let mut x = &a[0];
        if let SqlExpr::Cast {
            value,
            target: SqlType::Array { .. },
            ..
        } = x
        {
            x = value;
        }
        w.append("CARDINALITY(").expr(self, x, 0)?.append(")");
        Ok(())
    }

    /// The `REGEXP_REPLACE` arm of the call switch (Java's `regexpReplace`, main's ec5b7bc13d, 2268ca7387, 820b1d8b7d and
    /// c9a3a1a4b4, merged 2026-12-02): the call's options are DuckDB's, as every dialect reads them -- `'g'` every
    /// match, `'i'` and `'c'` the case. H2's `REGEXP_REPLACE` is Java's `String.replaceAll` and takes the case as its own
    /// flags (`'i'`, `'c'`). The first match alone is written as MariaDB's arm writes it: the pattern anchored after the
    /// shortest prefix, `^([\s\S]*?)(pattern)`, replaced by the prefix (`$1`) and the replacement with its group
    /// references moved by two, a digit that begins the replacement escaped so it joins no group number -- a literal
    /// pattern and replacement; a group past 7, a named group in the replacement and a back-reference inside the
    /// pattern refused by name. Read by UTF-16 unit, a digit as Java's `Character.isDigit` says.
    fn regexp_replace(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        let mut options: Vec<u16> = Vec::new();
        if a.len() > 3 {
            let SqlExpr::StringLit { value, .. } = &a[3] else {
                return Err(Refusal::capability(
                    "regexp_replace options that are no literal reached H2",
                ));
            };
            options = value.encode_utf16().collect();
        }
        let mut global = false;
        let mut flags = "";
        for o in options {
            match o {
                0x67 => global = true,
                0x69 => flags = "i",
                0x63 => flags = "c",
                other => {
                    return Err(Refusal::capability(format!(
                        "regexp_replace option '{}' reached H2",
                        String::from_utf16_lossy(&[other])
                    )));
                }
            }
        }
        let is_digit = |u: u16| lite_javacompat::character::is_digit(u);
        if !global {
            let no_literal = || {
                Refusal::capability(
                    "a regexp_replace of the first match alone, its pattern or replacement no literal, reached H2, \
                     whose REGEXP_REPLACE replaces every match",
                )
            };
            // Java's `!(a.get(1) instanceof StringLit) || !(a.get(2) instanceof StringLit)`: the replacement is read
            // only where the pattern is a literal
            let SqlExpr::StringLit { value: pattern, .. } = arg(a, 1)? else {
                return Err(no_literal());
            };
            let SqlExpr::StringLit { value: replacement, .. } = arg(a, 2)? else {
                return Err(no_literal());
            };
            let p: Vec<u16> = pattern.encode_utf16().collect();
            let mut i = 0;
            while i + 1 < p.len() {
                if p[i] == u16::from(b'\\') {
                    if is_digit(p[i + 1]) {
                        return Err(Refusal::capability(
                            "a regexp_replace of the first match alone whose pattern holds a back-reference reached H2",
                        ));
                    }
                    i += 1;
                }
                i += 1;
            }
            let r: Vec<u16> = replacement.encode_utf16().collect();
            let mut moved: Vec<u16> = "$1".encode_utf16().collect();
            if !r.is_empty() && is_digit(r[0]) {
                // a digit right after $1 would read as part of its group number
                moved.push(u16::from(b'\\'));
            }
            let mut i = 0;
            while i < r.len() {
                let ch = r[i];
                if ch == u16::from(b'\\') && i + 1 < r.len() {
                    i += 1;
                    moved.push(ch);
                    moved.push(r[i]);
                } else if ch == u16::from(b'$') && i + 1 < r.len() && is_digit(r[i + 1]) {
                    i += 1;
                    // Java's `r.charAt(i) - '0'`: a digit of another script reads past nine
                    let k = i32::from(r[i]) - i32::from(b'0');
                    if k + 2 > 9 || (i + 1 < r.len() && is_digit(r[i + 1])) {
                        return Err(Refusal::capability(format!(
                            "regexp_replace of group {k} (first match only) reached H2"
                        )));
                    }
                    moved.push(u16::from(b'$'));
                    moved.extend(format!("{}", k + 2).encode_utf16());
                } else if ch == u16::from(b'$') {
                    return Err(Refusal::capability(
                        "regexp_replace's named group (first match only) reached H2",
                    ));
                } else {
                    moved.push(ch);
                }
                i += 1;
            }
            let anchored = crate::build::string_lit(&format!("^([\\s\\S]*?)({pattern})"));
            let moved = crate::build::string_lit(&String::from_utf16_lossy(&moved));
            w.append("REGEXP_REPLACE(")
                .expr(self, arg(a, 0)?, 0)?
                .append(", ")
                .expr(self, &anchored, 0)?
                .append(", ")
                .expr(self, &moved, 0)?;
            if !flags.is_empty() {
                w.append(&format!(", '{flags}'"));
            }
            w.append(")");
            return Ok(());
        }
        w.append("REGEXP_REPLACE(")
            .expr(self, arg(a, 0)?, 0)?
            .append(", ")
            .expr(self, arg(a, 1)?, 0)?
            .append(", ")
            .expr(self, arg(a, 2)?, 0)?;
        if !flags.is_empty() {
            w.append(&format!(", '{flags}'"));
        }
        w.append(")");
        Ok(())
    }

    /// `JSON_TYPE`: H2 has no `json_type`; its kind read from the SQL standard's `IS JSON` predicates and the value's
    /// text (`CAST` to VARCHAR keeps the JSON spelling), named as [`AnsiSqlRenderer::json_kind_name`] names it -- probed
    /// on 2.5.252 over every kind. SQL's NULL answers NULL, as DuckDB's does (main's H2.jsonType, 2026-11-05).
    fn json_type(&self, w: &mut SqlWriter, x: &SqlExpr) -> Result<(), Refusal> {
        let name = |kind: JsonKind| -> Result<String, Refusal> { self.string_lit(&self.json_kind_name(kind)?) };
        w.append("(CASE WHEN (")
            .expr(self, x, 0)?
            .append(") IS NULL THEN NULL WHEN (");
        w.expr(self, x, 0)?
            .append(") IS JSON OBJECT THEN ")
            .append(&name(JsonKind::Object)?);
        w.append(" WHEN (")
            .expr(self, x, 0)?
            .append(") IS JSON ARRAY THEN ")
            .append(&name(JsonKind::Array)?);
        w.append(" WHEN CAST((")
            .expr(self, x, 0)?
            .append(") AS VARCHAR) = 'null' THEN ");
        w.append(&name(JsonKind::Null)?);
        w.append(" WHEN CAST((")
            .expr(self, x, 0)?
            .append(") AS VARCHAR) IN ('true', 'false') THEN ");
        w.append(&name(JsonKind::Boolean)?);
        w.append(" WHEN CAST((")
            .expr(self, x, 0)?
            .append(") AS VARCHAR) LIKE '\"%' THEN ");
        w.append(&name(JsonKind::String)?);
        w.append(" WHEN REGEXP_LIKE(CAST((")
            .expr(self, x, 0)?
            .append(") AS VARCHAR), '^-?[0-9]+$') THEN ");
        w.append(&name(JsonKind::Integer)?);
        w.append(" ELSE ").append(&name(JsonKind::Float)?).append(" END)");
        Ok(())
    }

    /// `ASIN` and `ACOS`: NaN outside the domain, as the engine's H2 answers; the function reads its argument CLAMPED to
    /// the domain (H2 folds a constant inside a CASE's untaken branch too, and raises on `acos(2.0)` there), and an
    /// absent argument stays absent (NULL fails the BETWEEN and falls through to NULL) -- main's H2.domainGuarded,
    /// 2026-11-06.
    /// `ASIN_IN_DOMAIN` and `ACOS_IN_DOMAIN` (main's `inverseTrig`): within the domain by the statement's own guard, the
    /// function over its argument clamped all the same, because H2 folds a constant inside a CASE's untaken branch too.
    fn inverse_trig_in_domain(&self, w: &mut SqlWriter, f: &str, a: &[SqlExpr]) -> Result<(), Refusal> {
        w.append(f)
            .append("(LEAST(GREATEST(")
            .expr(self, arg(a, 0)?, 0)?
            .append(", -1), 1))");
        Ok(())
    }

    fn domain_guarded(&self, w: &mut SqlWriter, f: &str, a: &[SqlExpr]) -> Result<(), Refusal> {
        let x = arg(a, 0)?;
        w.append("(CASE WHEN (")
            .expr(self, x, 0)?
            .append(") BETWEEN -1 AND 1 THEN ")
            .append(f);
        w.append("(LEAST(GREATEST(")
            .expr(self, x, 0)?
            .append(", -1), 1)) WHEN (");
        w.expr(self, x, 0)?
            .append(") IS NOT NULL THEN CAST('NaN' AS DOUBLE PRECISION) END)");
        Ok(())
    }
}

/// Java's `admitted`: the text a parse's grammar admitted, else NULL -- H2 folds a cast of a constant when it PREPARES the
/// statement, in a CASE arm never taken too, so the conversion is written over this.
fn admitted(
    d: &H2,
    w: &mut SqlWriter,
    x: &SqlExpr,
    matches: &dyn Fn(&mut SqlWriter) -> Result<(), Refusal>,
) -> Result<(), Refusal> {
    w.append("CASE WHEN ");
    matches(w)?;
    w.append(" THEN ").expr(d, x, 0)?.append(" END");
    Ok(())
}

impl AnsiSqlRenderer for H2 {
    /// A parseFloat (main's Phase 8): legend-pure's grammar in Java regex (`\p{Space}` for the POSIX class REGEXP_LIKE
    /// does not read), the trailing f stripped from the admitted text before H2's cast, which holds NaN and Infinity.
    fn parse_float(&self, w: &mut SqlWriter, value: &SqlExpr, target: &SqlType) -> Result<(), Refusal> {
        let _ = target;
        let grammar = ansi::FLOAT_GRAMMAR.replace("[[:space:]]", "\\p{Space}");
        let matches = |w: &mut SqlWriter| -> Result<(), Refusal> {
            w.append("REGEXP_LIKE(")
                .expr(self, value, 0)?
                .append(&format!(", '{grammar}')"));
            Ok(())
        };
        ansi::guarded_parse_float(self, w, value, &matches, &|w| {
            w.append("CAST(TRIM(REGEXP_REPLACE(");
            admitted(self, w, value, &matches)?;
            w.append(", '[fF]\\p{Space}*$', '')) AS DOUBLE PRECISION)");
            Ok(())
        })
    }
    /// A Float's text (Java's `floatToText`, main's S311): the value's six-decimal DECIMAL text, trimmed; H2's NaN and
    /// infinities, which no DECIMAL holds, as its own text of them, Java's.
    fn float_to_text(&self, w: &mut SqlWriter, x: &SqlExpr) -> Result<(), Refusal> {
        w.append("CASE WHEN ABS(")
            .expr(self, x, 0)?
            .append(") > 1.7976931348623157E308 THEN CAST(")
            .expr(self, x, 0)?
            .append(" AS VARCHAR) ELSE ");
        ansi::trimmed_six(w, "rtrim", |w| {
            w.append("CAST(CAST(")
                .expr(self, x, 0)?
                .append(" AS DECIMAL(1000, 6)) AS VARCHAR)");
            Ok(())
        })?;
        w.append(" END");
        Ok(())
    }
    fn lexicon(&self) -> &Lexicon {
        &LEXICON
    }

    /// A Float literal is the double (main's S20): H2 reads an exponent literal as a DECFLOAT and a plain one as a
    /// NUMERIC, so the double's digits cast; a negative zero cast from its text.
    fn float_literal(&self, v: f64) -> Result<String, Refusal> {
        if v == 0.0 && v.is_sign_negative() {
            return Ok("CAST('-0.0' AS DOUBLE PRECISION)".to_owned());
        }
        if v.is_finite() {
            return Ok(format!(
                "CAST({} AS DOUBLE PRECISION)",
                lite_javacompat::double_to_string(v)
            ));
        }
        ansi::float_literal(v)
    }

    fn ansi_state(&self) -> &AnsiState {
        &self.ansi
    }

    fn simple_name(&self) -> &'static str {
        "H2"
    }

    /// A list's elements with their places: a literal's rows, each value as written (Java's `listElementsSource`,
    /// main's #179, merged 2026-12-16 at `5947f98e7b`); a list that is no literal refused by name.
    fn list_elements_source(&self, w: &mut SqlWriter, le: &lite_sql::ListElements) -> Result<(), Refusal> {
        ansi::literal_rows_source(self, w, le)
    }

    /// maxBy and minBy as windows (Java's `windowCall`, main's #212, merged 2026-12-16 at `5947f98e7b`): `arg_extreme`'s
    /// read of the first place wraps the aggregate, so the window is written inside it.
    fn window_call(
        &self,
        w: &mut SqlWriter,
        r#fn: &lite_sql::SqlAgg,
        partition_by: &[SqlExpr],
        order_by: &[SortKey],
        frame: Option<&lite_sql::Frame>,
    ) -> Result<(), Refusal> {
        if let lite_sql::SqlAgg::Reducer(r) = r#fn {
            if r.r#fn == AggFn::ArgMax {
                return self.arg_extreme(w, " DESC", r, Some((partition_by, order_by, frame)));
            }
            if r.r#fn == AggFn::ArgMin {
                return self.arg_extreme(w, " ASC", r, Some((partition_by, order_by, frame)));
            }
        }
        ansi::window_call(self, w, r#fn, partition_by, order_by, frame)
    }

    fn product(&self) -> &'static str {
        "H2"
    }

    /// The carrier strategies, the lateral rewrites (H2 2.1 has no LATERAL), AVG delivered as DOUBLE, and the
    /// references spelled by their sources last.
    fn passes(&self) -> Vec<Box<dyn SqlRewriter>> {
        h2_passes(self.supports_qualify())
    }

    /// Every scalar type's name, a refusal where it has none.
    fn scalar_type_name(&self, s: Scalar) -> Result<String, Refusal> {
        Ok(match s {
            Scalar::Boolean => "BOOLEAN",
            Scalar::Integer => "INTEGER",
            Scalar::Bigint => "BIGINT",
            // main's #197 (merged 2026-12-16 at `5947f98e7b`): HUGEINT's own 39 digits (a Pure Integer runs to 2^127 - 1)
            Scalar::Hugeint => "NUMERIC(39)",
            Scalar::Double => "DOUBLE PRECISION",
            Scalar::Varchar | Scalar::TemporalText => "VARCHAR",
            Scalar::Date => "DATE",
            Scalar::Timestamp => "TIMESTAMP",
            // H2 names a zoned timestamp so, to the nanosecond as its TIMESTAMP(9) is (main's A6: "TIMESTAMPTZ" is no
            // H2 type)
            Scalar::Timestamptz => "TIMESTAMP(9) WITH TIME ZONE",
            Scalar::Json => "JSON",
            // to the nanosecond: H2's TIME keeps no fraction of a second by default
            Scalar::Time => "TIME(9)",
            Scalar::DecimalText => {
                return Err(Refusal::illegal_state(format!(
                    "{s} cast reached a dialect without {s} support"
                )));
            }
        }
        .to_owned())
    }

    /// No STRUCT type here: a struct cast is refused.
    fn struct_type_name(&self, fields: &[StructField]) -> Result<String, Refusal> {
        let _ = fields;
        Err(Refusal::capability(
            "a STRUCT type reached a dialect without struct support",
        ))
    }

    fn supports_qualify(&self) -> bool {
        true
    }

    /// Native QUALIFY.
    fn append_qualify(&self, w: &mut SqlWriter, s: &SqlSelect, depth: usize) -> Result<(), Refusal> {
        self.nl(w, depth);
        let Some(q) = &s.qualify else {
            return Err(Refusal::null_pointer("appendQualify without a qualify clause"));
        };
        w.append("QUALIFY ").expr(self, q, 0)?;
        Ok(())
    }

    /// A schema-qualified name spells each part as its DDL did: a declared-quoted part delimited, a bare one by the
    /// reference rule.
    fn table_name(&self, name: &str, quoting: NameQuoting) -> String {
        match name.find('.') {
            Some(dot) if dot > 0 => {
                let (schema, table) = (&name[..dot], &name[dot + 1..]);
                let s = if quoting.schema {
                    self.delimited(schema)
                } else {
                    self.exec_part(schema)
                };
                let t = if quoting.table {
                    self.delimited(table)
                } else {
                    self.exec_part(table)
                };
                format!("{s}.{t}")
            }
            _ => ansi::table_name(self, name, quoting),
        }
    }

    /// EXCEPT names are derived labels of the framed source: the alias rule.
    fn star_except_name(&self, name: &str) -> String {
        self.alias_ident(name)
    }

    /// H2 keeps the SQL standard's `information_schema`.
    fn catalog(&self, w: &mut SqlWriter, catalog: &SqlSource) -> Result<(), Refusal> {
        catalog::write(self, w, catalog, &CATALOG_GRID_TYPES)
    }

    /// The standard spelling; a program's staged rows a local, transactional table dropped on commit.
    fn temp_table_as(&self, dml: &SqlDml) -> Result<SqlWriter, Refusal> {
        if matches!(dml, SqlDml::CreateTempTableAs { staged: true, .. }) {
            return ansi::create_temporary_table_as(
                self,
                dml,
                false,
                "CREATE LOCAL TEMPORARY TABLE ",
                " ON COMMIT DROP TRANSACTIONAL",
            );
        }
        ansi::create_temporary_table_as(self, dml, false, "CREATE TEMPORARY TABLE ", "")
    }

    /// A column the source declares PHYSICAL (a `data:` payload's rows, `inline_rows`: its queries read the element
    /// bare, as a table's column) is spelled as a reference to it is, so the case-sensitive session names one column
    /// (Java's `valuesColumn`, main's JSON pass, 2026-11-11).
    fn values_column(&self, columns: &[String], outputs: &[OutputCol], i: usize) -> String {
        let name = &columns[i];
        if outputs.iter().any(|o| o.name == *name && o.origin == Origin::Physical) {
            self.exec_part(name)
        } else {
            self.alias_ident(name)
        }
    }

    /// Aliases and every derived label quote unconditionally: a quoted declaration is its own spelling only when its
    /// interior holds its quote doubled (main's C4 audit, 2026-11-13); anything else delimited whole.
    fn alias_ident(&self, name: &str) -> String {
        if ansi::quoted_identifier(name, '"') {
            return name.to_owned();
        }
        self.delimited(name)
    }

    /// A name H2 reserves that the engine's session frees, quoted as the upper-case identifier H2 makes of it bare
    /// ([`FREED_BY_THE_ENGINE`], main's J22); any other as the base spells it.
    fn ident(&self, name: &str) -> String {
        if freed_by_the_engine(name) {
            return self.delimited(&name.to_uppercase());
        }
        ansi::ident(self, name)
    }

    /// An alias-less projection labels explicitly from its declared output; stars and output-less projections pass
    /// labels through.
    fn projection(&self, w: &mut SqlWriter, p: &Projection) -> Result<(), Refusal> {
        match (&p.alias, &p.out) {
            (None, Some(out)) => {
                w.expr(self, &p.expr, 0)?.append(" AS ");
                let label = self.alias_ident(&out.name);
                w.append(&label);
                Ok(())
            }
            _ => ansi::projection(self, w, p),
        }
    }

    /// The origin-driven reference rule: DERIVED spells as its definition, PHYSICAL as the DDL spelled it; an
    /// origin-less reference is refused.
    fn column_name(&self, c: &Column) -> Result<String, Refusal> {
        let Some(origin) = c.origin else {
            return Err(Refusal::capability(format!(
                "origin-less column reference reached the case-sensitive H2 renderer: {}{} — stamp the construction \
                 site (Column.derived/physical or an OutputCol door)",
                c.table.as_ref().map_or(String::new(), |t| format!("{t}.")),
                c.name
            )));
        };
        Ok(match origin {
            Origin::Derived => self.alias_ident(&c.name),
            // declared quoted: delimited, its case kept
            Origin::PhysicalQuoted => self.delimited(&c.name),
            Origin::Physical => self.exec_part(&c.name),
            Origin::PerKey => {
                return Err(Refusal::illegal_state(format!(
                    "a per-key name '{}' spelled without its key's position: the expression writer writes it inside \
                     its per-key region",
                    c.name
                )));
            }
        })
    }

    /// A stored name as this dialect's queries reference a physical column or table part.
    fn physical_name(&self, name: &str) -> String {
        self.exec_part(name)
    }

    /// A store column's declared type as H2 spells it in DDL.
    fn ddl_type(&self, t: &ColumnType) -> Result<String, Refusal> {
        Ok(match t {
            ColumnType::Plain { kind } => match kind {
                ColumnKind::Bigint => "BIGINT",
                ColumnKind::Smallint => "SMALLINT",
                ColumnKind::Tinyint => "TINYINT",
                ColumnKind::Integer => "INTEGER",
                ColumnKind::Float => "FLOAT",
                ColumnKind::Double => "DOUBLE",
                ColumnKind::Real => "REAL",
                ColumnKind::Bit => "BIT",
                ColumnKind::Timestamp => "TIMESTAMP",
                ColumnKind::Date => "DATE",
                // a fraction of a second kept, as the cast's
                ColumnKind::Time => "TIME(9)",
                ColumnKind::TimestampNs | ColumnKind::TimestampFinest => "TIMESTAMP(9)",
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

    /// Every placeholder written typed, as H2 types a parameter when it prepares the statement: a parameter of a
    /// declared kind cast to its declared kind's fixed type ([`AnsiSqlRenderer::parameter_type`]: D1, P4), any other to
    /// its type (a date-time to the nanosecond).
    fn placeholder(&self, w: &mut SqlWriter, p: &PlanParam<'_>) -> Result<(), Refusal> {
        if p.declared.is_some() {
            return ansi::placeholder(self, w, p);
        }
        let TypeFact::Typed { r#type, .. } = p.r#type else {
            return Err(Refusal::capability(format!(
                "plan parameter '{}' has no type and is not typed by its value, and H2 types a parameter when it \
                 prepares the statement: not bound on H2",
                p.name
            )));
        };
        let bind = ansi::scalar_bind(p)?;
        w.append("CAST(").bind(bind).append(" AS ");
        let t = self.parameter_type_name(r#type)?;
        w.append(&t).append(")");
        Ok(())
    }

    /// H2 types a placeholder when it prepares it, so each declared kind is cast to the closest fixed type (main's D1,
    /// P4): a Float `FLOAT`, a Decimal and a Number `DECFLOAT`, a Date and a DateTime a `TIMESTAMP(9)`, bound as text.
    fn parameter_type(&self, kind: DeclaredKind) -> Result<Option<ansi::ParameterType>, Refusal> {
        Ok(Some(match kind {
            DeclaredKind::Float => ansi::ParameterType::bare("FLOAT"),
            DeclaredKind::Decimal | DeclaredKind::Number => ansi::ParameterType::bare("DECFLOAT"),
            DeclaredKind::Date | DeclaredKind::DateTime => ansi::ParameterType::text("TIMESTAMP(9)", None),
        }))
    }

    /// 9: its `TIMESTAMP '...'` literal keeps the digits it is written with, nine at most (main's S181, A7).
    fn literal_fraction_digits(&self) -> i32 {
        9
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
            F::AcosInDomain => self.inverse_trig_in_domain(w, "acos", a),
            F::AsinInDomain => self.inverse_trig_in_domain(w, "asin", a),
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
            F::SameInOrder | F::SameInAnyOrder => ansi::null_safe(self, w, f, a),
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
            // (a landing's, written for DuckDB alone), LIST_HOLDS_OTHER (a function's list: no
            // statement's), JSON_DATE_TIME (expanded by the base renderer's pass, which is not replayed yet); CLOCK is
            // beside NOW
            F::Erf => Err(ansi::expanded_first(f)),
            F::AskedBefore => Err(ansi::asked_nothing_before()),
            F::ListHoldsOther => Err(ansi::of_a_given_list(self)),
            F::JsonDateTime => Err(crate::refusal::json_date_time_not_expanded()),
            // main's (d8276418e): this database compares texts by their code points already, so the order key is the text
            F::BinaryCollate => {
                w.expr(self, arg(a, 0)?, parent_prec)?;
                Ok(())
            }
            // main's H2 (a58084cd9): its number printer, the leading zero before a fraction written back (its DECFLOAT's VARCHAR
            // cast writes 1E+2)
            F::DecimalToText => {
                w.append("REGEXP_REPLACE(TO_CHAR(")
                    .expr(self, arg(a, 0)?, 0)?
                    .append("), '^(-?)\\.', '$10.')");
                Ok(())
            }
            F::Format => self.format_arm(w, a),
            F::Equal => self.equal_arm(w, a, parent_prec),
            F::DateDiff => self.date_diff_arm(w, a),
            F::SplitPart => self.split_part_arm(w, a),
            F::RegexpExtract => self.regexp_extract_arm(w, a),
            // ---- this dialect's own spellings
            // integer division: `//` is a line comment on H2; its `/` over integers is integer division
            F::IntDivide => {
                w.append("CAST(")
                    .expr(self, arg(a, 0)?, 6)?
                    .append(" / ")
                    .expr(self, arg(a, 1)?, 6)?;
                w.append(" AS BIGINT)");
                Ok(())
            }
            // date arithmetic: dateadd(UNIT, n, d)
            F::AddInterval | F::AddIntervalTemporal => {
                w.append("dateadd(")
                    .append(date_unit(part(arg(a, 0)?)?)?)
                    .append(", ")
                    .expr(self, arg(a, 1)?, 0)?;
                w.append(", ").expr(self, arg(a, 2)?, 0)?.append(")");
                Ok(())
            }
            // the SQL standard's extract(UNIT FROM x)
            F::Extract => {
                w.append("extract(")
                    .append(date_part(part(arg(a, 0)?)?)?)
                    .append(" FROM ")
                    .expr(self, arg(a, 1)?, 0)?;
                w.append(")");
                Ok(())
            }
            // no starts_with: LEFT/CHAR_LENGTH equality
            F::StartsWith => {
                w.append("(LEFT(")
                    .expr(self, arg(a, 0)?, 0)?
                    .append(", CHAR_LENGTH(")
                    .expr(self, arg(a, 1)?, 0)?;
                w.append(")) = ").expr(self, arg(a, 1)?, 0)?.append(")");
                Ok(())
            }
            // strpos: LOCATE with its arguments swapped
            F::Strpos => {
                w.append("LOCATE(")
                    .expr(self, arg(a, 1)?, 0)?
                    .append(", ")
                    .expr(self, arg(a, 0)?, 0)?
                    .append(")");
                Ok(())
            }
            // ends_with: the RIGHT/CHAR_LENGTH twin
            F::EndsWith => {
                w.append("(RIGHT(")
                    .expr(self, arg(a, 0)?, 0)?
                    .append(", CHAR_LENGTH(")
                    .expr(self, arg(a, 1)?, 0)?;
                w.append(")) = ").expr(self, arg(a, 1)?, 0)?.append(")");
                Ok(())
            }
            // boolean text: H2's CAST prints 'TRUE', the reference 'true'
            F::BoolToText => {
                w.append("CASE WHEN ")
                    .expr(self, arg(a, 0)?, 0)?
                    .append(" THEN 'true' WHEN NOT ");
                w.expr(self, arg(a, 0)?, 0)?.append(" THEN 'false' END");
                Ok(())
            }
            F::RegexpFullMatch => self.regexp_full_match(w, a),
            F::Error => self.error_arm(w, a),
            // epoch seconds with the fraction, and its millisecond scaling
            F::EpochSeconds => {
                w.append("EXTRACT(EPOCH FROM ").expr(self, arg(a, 0)?, 0)?.append(")");
                Ok(())
            }
            F::EpochNs | F::FromEpochNs => Err(Refusal::capability(
                "a nanosecond epoch: H2 keeps microseconds (the Cypher island's nanosecond leg is DuckDB's)",
            )),
            F::EpochMs => {
                w.append("CAST(EXTRACT(EPOCH FROM ")
                    .expr(self, arg(a, 0)?, 0)?
                    .append(") * 1000 AS BIGINT)");
                Ok(())
            }
            // ---- the ANSI operators
            F::And
            | F::Or
            | F::NotEqual
            | F::Less
            | F::LessEqual
            | F::Greater
            | F::GreaterEqual
            | F::Plus
            | F::Minus
            | F::Times => ansi::infix(self, w, f, a, parent_prec),
            // ---- the shared spellings
            F::Not => ansi::not_prefix(self, w, a, parent_prec),
            F::Divide => ansi::divide_as_doubles(self, w, a),
            F::Mod => ansi::mod_floored(self, w, a),
            F::Rem => ansi::mod_truncated(self, w, a),
            F::Negate => ansi::negation(self, w, a),
            F::IsNull => ansi::is_null_test(self, w, a),
            F::IsNotNull => ansi::is_not_null_test(self, w, a),
            F::In => ansi::in_list(self, w, a, parent_prec),
            // parseInteger, guarded; the cast reads the text the grammar admitted alone (main's Phase 8)
            F::ParseInt => {
                let x = arg(a, 0)?;
                let matches = |w: &mut SqlWriter| -> Result<(), Refusal> {
                    w.append("REGEXP_LIKE(").expr(self, x, 0)?.append(", '^[+-]?[0-9]+$')");
                    Ok(())
                };
                ansi::guarded_parse_int(self, w, x, &matches, &|w| {
                    w.append("CAST(");
                    admitted(self, w, x, &matches)?;
                    w.append(" AS BIGINT)");
                    Ok(())
                })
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
            F::Lpad => ansi::pad_with_space(self, w, "lpad", a),
            F::Rpad => ansi::pad_with_space(self, w, "rpad", a),
            F::UcFirst => ansi::first_char_cased(self, w, "upper", a, parent_prec),
            F::LcFirst => ansi::first_char_cased(self, w, "lower", a, parent_prec),
            F::Guid => {
                w.append("CAST(uuid() AS VARCHAR)");
                Ok(())
            }
            F::Random => {
                w.append("RAND()");
                Ok(())
            }
            F::Today => {
                w.append("current_date");
                Ok(())
            }
            F::Now | F::Clock => {
                w.append("now()");
                Ok(())
            }
            F::DateTruncDay => ansi::cast_as(self, w, arg(a, 0)?, "DATE"),
            // a week starts on Monday, Pure's: H2's 'week' starts on the session locale's first day, Sunday under en_US;
            // its 'iso_week' starts on Monday (main's track A5, 2026-11-19)
            F::DateTrunc => {
                let p = part(arg(a, 0)?)?;
                let name = if p == DatePart::Week {
                    "iso_week".to_owned()
                } else {
                    date_part(p)?.to_lowercase()
                };
                let spelled = self.string_lit(&name)?;
                ansi::date_trunc_date_grained(self, w, a, &spelled)
            }
            F::CurrentUserFn => {
                w.append("current_user");
                Ok(())
            }
            F::IsDistinctFrom | F::NullSafeNotEqual => ansi::distinct_from(self, w, a),
            F::NullSafeEqual => ansi::not_distinct_from(self, w, a),
            F::ParseDate => ansi::cast_as(self, w, arg(a, 0)?, "TIMESTAMP"),
            // Pure's divide-with-scale is HALF_UP: plain ROUND
            F::RoundHalfUp => self.plain(w, "ROUND", a),
            // ---- the hooks: this dialect's own (or the base's refusal)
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
            F::Length => self.plain(w, "length", a),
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
            // outside [-1, 1] the engine's H2 (2.1.214) answers NaN and H2 2.5 raises, as DuckDB does: the domain
            // guarded, the engine's answer
            F::Asin => self.domain_guarded(w, "asin", a),
            F::Acos => self.domain_guarded(w, "acos", a),
            F::Atan => self.plain(w, "atan", a),
            F::Atan2 => self.plain(w, "atan2", a),
            F::Sinh => self.plain(w, "sinh", a),
            F::Cosh => self.plain(w, "cosh", a),
            F::Tanh => self.plain(w, "tanh", a),
            F::RegexpExtractAll => self.plain(w, "regexp_extract_all", a),
            // Java's `regexpReplace` (main's ec5b7bc13d .. c9a3a1a4b4, merged 2026-12-02): the options read as DuckDB's
            F::RegexpReplace => self.regexp_replace(w, a),
            F::MapFromLists => self.plain(w, "map", a),
            F::MapFromEntries => self.plain(w, "map_from_entries", a),
            F::MapExtract => self.plain(w, "map_extract", a),
            F::MapKeys => self.plain(w, "map_keys", a),
            F::MapValues => self.plain(w, "map_values", a),
            F::MapConcat => self.plain(w, "map_concat", a),
            F::Substring => self.plain(w, "substr", a),
            F::Matches => self.plain(w, "regexp_like", a),
            F::Left => self.plain(w, "left", a),
            F::Right => self.plain(w, "right", a),
            F::Trim => self.plain(w, "trim", a),
            F::Ltrim => self.plain(w, "ltrim", a),
            F::Rtrim => self.plain(w, "rtrim", a),
            F::Replace => self.plain(w, "replace", a),
            F::Translate => self.translate(w, a),
            F::Split => self.plain(w, "string_split", a),
            F::ReverseString => self.plain(w, "reverse", a),
            F::AsciiCode => self.plain(w, "ascii", a),
            F::Chr => self.plain(w, "chr", a),
            F::Levenshtein => self.plain(w, "levenshtein", a),
            // H2 has no md5/sha1/sha256: its HASH digests, RAWTOHEX spells the digest in lower-case hex
            F::Md5 => self.digest(w, "MD5", a),
            F::Sha1 => self.digest(w, "SHA-1", a),
            F::Sha256 => self.digest(w, "SHA-256", a),
            F::MakeDate => self.plain(w, "make_date", a),
            // DuckDB's timezone(zone, t), which H2 lacks (main's S3, A6): an instant becomes the zone's wall time, its
            // text in the zone's own offset read back as a plain timestamp; a plain value is read as a wall time in
            // the zone, its text (read as a timestamp first, so a date's has its time) with the zone's name, cast to an
            // instant
            F::Timezone if ansi::zoned_instant(arg(a, 1)?) => {
                w.append("CAST(FORMATDATETIME((")
                    .expr(self, arg(a, 1)?, 0)?
                    .append(") AT TIME ZONE ")
                    .expr(self, arg(a, 0)?, 0)?
                    .append(", 'yyyy-MM-dd HH:mm:ss.SSSSSSSSS') AS TIMESTAMP(9))");
                Ok(())
            }
            F::Timezone => {
                w.append("CAST(CONCAT(CAST(CAST(")
                    .expr(self, arg(a, 1)?, 0)?
                    .append(" AS TIMESTAMP(9)) AS VARCHAR), ' ', ")
                    .expr(self, arg(a, 0)?, 0)?
                    .append(") AS TIMESTAMP(9) WITH TIME ZONE)");
                Ok(())
            }
            // H2 adds a date and a time to a timestamp
            F::DateAtTime => ansi::op(w, parent_prec, &|w| {
                w.expr(self, arg(a, 0)?, 5)?.append(" + ").expr(self, arg(a, 1)?, 6)?;
                Ok(())
            }),
            F::FromEpochSeconds => self.plain(w, "to_timestamp", a),
            F::Dayname => self.plain(w, "dayname", a),
            F::Monthname => self.plain(w, "monthname", a),
            F::Cot => self.plain(w, "cot", a),
            F::Radians => self.plain(w, "radians", a),
            F::Degrees => self.plain(w, "degrees", a),
            F::RepeatStr => self.plain(w, "repeat", a),
            F::JaroWinkler => self.plain(w, "jaro_winkler_similarity", a),
            F::ListLength => self.list_length(w, a),
            F::Strftime => self.plain(w, "formatdatetime", a),
            F::Strptime => self.plain(w, "parsedatetime", a),
            F::JsonType => self.json_type(w, arg(a, 0)?),
            F::JsonArrayLength => self.plain(w, "json_array_length", a),
            F::JsonPretty => self.plain(w, "json_pretty", a),
            // refused by name: H2 cannot run DuckDB's spelling
            F::JsonMergePatch => Err(Refusal::capability(
                "a JSON merge reached H2, which has no json_merge_patch()",
            )),
            F::BitNot => Err(Refusal::capability("bitNot reached H2, which has no xor()")),
            F::MapEmpty => Err(Refusal::capability("an empty map reached H2, which has no map type")),
            F::EncodeBase64 => Err(Refusal::capability("encodeBase64 reached H2, which has no to_base64()")),
            F::MakeTimestamp => Err(Refusal::capability(
                "a date-time constructor reached H2, which has no make_timestamp()",
            )),
            F::FromEpochMs => Err(Refusal::capability(
                "a date from epoch milliseconds reached H2, which has no epoch_ms()",
            )),
            F::DecodeBase64 => Err(Refusal::capability(
                "decodeBase64 reached H2, which has no from_base64()",
            )),
            // main's #212 (merged 2026-12-16 at `5947f98e7b`): DuckDB's time_bucket spelled with its origins
            F::TimeBucket => self.time_bucket(w, a),
        }
    }

    /// Window-frame interval bounds in the SQL standard's quoted singular form.
    fn bound(&self, b: &Bound) -> Result<String, Refusal> {
        Ok(match b {
            Bound::IntervalPreceding { n, unit } => format!("{} PRECEDING", h2_interval(*n, unit)),
            Bound::IntervalFollowing { n, unit } => format!("{} FOLLOWING", h2_interval(*n, unit)),
            other => ansi::bound(self, other)?,
        })
    }

    /// Collection values ride the JSON carrier: `JSON_ARRAY(e1, ..., eN NULL ON NULL)`.
    fn array_lit(&self, w: &mut SqlWriter, elements: &[SqlExpr]) -> Result<(), Refusal> {
        if elements.is_empty() {
            w.append("JSON_ARRAY()");
            return Ok(());
        }
        w.append("JSON_ARRAY(").list(self, elements)?.append(" NULL ON NULL)");
        Ok(())
    }

    /// Scalar to variant JSON: `CAST(x AS JSON)`.
    fn variant_construct(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("CAST(").expr(self, arg(a, 0)?, 0)?.append(" AS JSON)");
        Ok(())
    }

    /// `SELECT * EXCEPT (...)`.
    fn star_except_keyword(&self) -> Result<String, Refusal> {
        Ok("EXCEPT".to_owned())
    }

    /// H2's row-order pseudo-column.
    fn row_order_column(&self) -> Result<String, Refusal> {
        Ok("_ROWID_".to_owned())
    }

    /// FORMATDATETIME's java.time patterns; literal text quoted always.
    fn format_text(&self, parts: &[DateFmt]) -> Result<String, Refusal> {
        let mut out = String::new();
        for p in parts {
            match p {
                DateFmt::Text { s } => {
                    out.push('\'');
                    out.push_str(&s.replace('\'', "''"));
                    out.push('\'');
                }
                DateFmt::Part(part) => out.push_str(match part {
                    DateFmtPart::Year4 => "yyyy",
                    DateFmtPart::Month2 => "MM",
                    DateFmtPart::Day2 => "dd",
                    DateFmtPart::Hour2 => "HH",
                    DateFmtPart::Min2 => "mm",
                    DateFmtPart::Sec2 => "ss",
                    DateFmtPart::SubsecMicro => "SSSSSS",
                    // nine-digit fractional seconds: java.time nanos
                    DateFmtPart::SubsecNano => "nnnnnnnnn",
                    // java.time has no trim-zeros token
                    DateFmtPart::SubsecMin => {
                        return Err(Refusal::capability(
                            "minimal-fraction date format reached a dialect without a trim-zeros token",
                        ));
                    }
                    DateFmtPart::MonthAbbrev => "MMM",
                    DateFmtPart::MonthName => "MMMM",
                    DateFmtPart::WeekdayName => "EEEE",
                    DateFmtPart::Hour12 => "hh",
                    DateFmtPart::Hour12Nopad => "h",
                    DateFmtPart::Ampm => "a",
                }),
            }
        }
        Ok(out)
    }

    /// H2's aggregates: the inverse-distribution percentiles WITHIN GROUP, a list of values on the JSON carrier, an
    /// ordered aggregate's NULL placement explicit.
    fn reducer(&self, w: &mut SqlWriter, r: &Reducer) -> Result<(), Refusal> {
        match r.r#fn {
            AggFn::Sum => self.h2_aggregate(w, "SUM", r),
            AggFn::Count => self.h2_aggregate(w, "COUNT", r),
            AggFn::Avg => self.h2_aggregate(w, "AVG", r),
            AggFn::Min => self.h2_aggregate(w, "MIN", r),
            AggFn::Max => self.h2_aggregate(w, "MAX", r),
            // Pure's first() over a group is ANY non-empty value: a comparable scalar takes MIN
            AggFn::AnyValue => {
                if r.args.len() == 1 && !r.distinct && r.order_by.is_empty() {
                    self.any_value(w, r)
                } else {
                    self.h2_aggregate(w, "ANY_VALUE", r)
                }
            }
            AggFn::StddevSamp => self.h2_aggregate(w, "STDDEV_SAMP", r),
            AggFn::StddevPop => self.h2_aggregate(w, "STDDEV_POP", r),
            AggFn::VarSamp => self.h2_aggregate(w, "VAR_SAMP", r),
            AggFn::VarPop => self.h2_aggregate(w, "VAR_POP", r),
            AggFn::Median => self.h2_aggregate(w, "MEDIAN", r),
            AggFn::Mode => self.h2_aggregate(w, "MODE", r),
            AggFn::StringAgg => self.h2_aggregate(w, "STRING_AGG", r),
            AggFn::List => {
                if r.args.len() == 1 && !r.distinct {
                    self.list_of_values(w, r)
                } else {
                    self.h2_aggregate(w, "LIST", r)
                }
            }
            // the reducer's single order key is the within-group order (a descending percentile); none = ascending
            AggFn::QuantileCont => {
                if within_group_shaped(r) {
                    self.percentile(w, "PERCENTILE_CONT", r)
                } else {
                    self.h2_aggregate(w, "QUANTILE_CONT", r)
                }
            }
            AggFn::QuantileDisc => {
                if within_group_shaped(r) {
                    self.percentile(w, "PERCENTILE_DISC", r)
                } else {
                    self.h2_aggregate(w, "QUANTILE_DISC", r)
                }
            }
            AggFn::Corr => self.h2_aggregate(w, "CORR", r),
            AggFn::CovarSamp => self.h2_aggregate(w, "COVAR_SAMP", r),
            AggFn::CovarPop => self.h2_aggregate(w, "COVAR_POP", r),
            // main's #212 (merged 2026-12-16 at `5947f98e7b`): H2 has neither ARG_MAX nor ARG_MIN
            AggFn::ArgMax => self.arg_extreme(w, " DESC", r, None),
            AggFn::ArgMin => self.arg_extreme(w, " ASC", r, None),
            AggFn::BoolAnd => self.h2_aggregate(w, "BOOL_AND", r),
            AggFn::BoolOr => self.h2_aggregate(w, "BOOL_OR", r),
            AggFn::Variance => self.h2_aggregate(w, "VARIANCE", r),
            AggFn::Stddev => self.h2_aggregate(w, "STDDEV", r),
            AggFn::Wavg | AggFn::HashList | AggFn::IsDistinctMark | AggFn::UniqueValueOnly => {
                Err(ansi::lowering_marker(r))
            }
            // a window function is a ranking or value function, never an aggregate (window_call writes it)
            // an exponential moving average (main's EMA at e1ec68ff6f): no spelling here, as main's own arm says
            AggFn::Ema => Err(ansi::unspelled_aggregate(self, r)),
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
            | AggFn::NthValue => Err(ansi::window_function(r)),
        }
    }

    /// Banker's ROUND: an exact .5 fraction steers to the even integer of the scaled value, anything else is plain
    /// ROUND.
    fn round_half_even(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        let p = |w: &mut SqlWriter| -> Result<(), Refusal> {
            if a.len() == 1 {
                w.append("1");
            } else {
                w.append("POWER(10, ").expr(self, arg(a, 1)?, 0)?.append(")");
            }
            Ok(())
        };
        let scaled = |w: &mut SqlWriter| -> Result<(), Refusal> {
            w.append("(")
                .expr(self, arg(a, 0)?, 6)?
                .append(" * ")
                .piece(&p)?
                .append(")");
            Ok(())
        };
        w.append("(CASE WHEN ")
            .piece(&scaled)?
            .append(" - FLOOR(")
            .piece(&scaled)?
            .append(") = 0.5");
        w.append(" THEN (CASE WHEN MOD(CAST(FLOOR(")
            .piece(&scaled)?
            .append(") AS BIGINT), 2) = 0 THEN FLOOR(");
        w.piece(&scaled)?
            .append(") ELSE FLOOR(")
            .piece(&scaled)?
            .append(") + 1 END)")
            .append(" ELSE ROUND(");
        w.piece(&scaled)?.append(") END / ").piece(&p)?.append(")");
        Ok(())
    }

    /// The SQL standard's constructors: `JSON_ARRAY(...)`.
    fn json_array(&self, w: &mut SqlWriter, elements: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("JSON_ARRAY(").list(self, elements)?.append(")");
        Ok(())
    }

    /// `JSON_OBJECT('k': v, ...)`: the list alternates key and value (an odd last one is left out).
    fn json_object(&self, w: &mut SqlWriter, kv: &[SqlExpr]) -> Result<(), Refusal> {
        w.append("JSON_OBJECT(");
        let mut i = 0;
        while i + 1 < kv.len() {
            if i > 0 {
                w.append(", ");
            }
            w.expr(self, &kv[i], 0)?.append(": ").expr(self, &kv[i + 1], 0)?;
            i += 2;
        }
        w.push(')');
        Ok(())
    }

    /// `COALESCE(JSON_ARRAYAGG(v ORDER BY ...), JSON '[]')`: the empty array over zero rows.
    fn json_array_agg(&self, w: &mut SqlWriter, value: &SqlExpr, order_keys: &[SortKey]) -> Result<(), Refusal> {
        w.append("COALESCE(JSON_ARRAYAGG(").expr(self, value, 0)?;
        if !order_keys.is_empty() {
            w.append(" ORDER BY ")
                .join(order_keys, ", ", |w, k| ansi::aggregate_order_key(self, w, k))?;
        }
        w.append("), JSON '[]')");
        Ok(())
    }

    /// A cast to JSON parses; a boolean cast to text spells the reference's `true`/`false`; then (H2Modern's until 2026-11-05) a scalar
    /// cast over a navigation extracts the text and strips its JSON quoting.
    /// Not a navigation's: H2 holds it as JSON (Java's `judgesAsHeld`, main's register S399).
    fn judges_as_held(&self, value: &SqlExpr, target: &SqlType, reason: lite_sql::Reason) -> bool {
        ansi::judges_as_held(value, target, reason) && !navigation(value)
    }

    /// A judge's instant written as its text (register S399; S181, the user's rule of 2026-11-22; Java's
    /// `variantAwareCast`'s judged arm): read as a TIMESTAMP(9), every digit a literal here keeps -- H2's cast to
    /// TIMESTAMP rounds a seventh -- and a text with a nonzero digit past the ninth refused, never rounded; a field of a
    /// struct H2 carries as JSON read as its text first.
    fn judged_cast(
        &self,
        w: &mut SqlWriter,
        value: &SqlExpr,
        target: &SqlType,
        reason: lite_sql::Reason,
    ) -> Result<(), Refusal> {
        if *target != SqlType::Scalar(Scalar::Timestamp) {
            return self.variant_aware_cast(w, value, target, false);
        }
        let v = if navigation(value) {
            crate::build::cast_reason(value.clone(), SqlType::Scalar(Scalar::Varchar), lite_sql::Reason::Judge)
        } else {
            value.clone()
        };
        let _ = reason;
        let pattern = ansi::digit_past(9);
        ansi::judged_text(
            self,
            w,
            &v,
            9,
            &|w: &mut SqlWriter| {
                w.append("REGEXP_LIKE(")
                    .expr(self, &v, 0)?
                    .append(&format!(", '{pattern}')"));
                Ok(())
            },
            &|w: &mut SqlWriter| {
                w.append("CAST(").expr(self, &v, 0)?.append(" AS TIMESTAMP(9))");
                Ok(())
            },
        )
    }

    fn variant_aware_cast(
        &self,
        w: &mut SqlWriter,
        value: &SqlExpr,
        target: &SqlType,
        conform: bool,
    ) -> Result<(), Refusal> {
        // the EMPTY list given its element type: H2 carries a list as JSON, which has no element type to cast to -- the
        // list as it is written (main's step 6B, slice 6: CAST(JSON_ARRAY() AS BIGINT[]) was a syntax error)
        if matches!(target, SqlType::Array { .. })
            && matches!(value, SqlExpr::ArrayLit { elements, .. } if elements.is_empty())
        {
            return self.expr(w, value, 0);
        }
        // a double's Float literal is H2's double already (float_literal: CAST(x AS DOUBLE PRECISION)): its cast to a
        // double is the identity, never written again (main's S20 waste look)
        if *target == SqlType::Scalar(Scalar::Double)
            && let SqlExpr::FloatLit { value: f, .. } = value
            && value.is_double_float_lit()
            && f.value().is_finite()
        {
            return self.expr(w, value, 0);
        }
        if *target == SqlType::Scalar(Scalar::Json) {
            return self.json_parse_cast(w, value);
        }
        // a scalar cast over a navigation extracts TEXT first: H2 rejects JSON -> number/boolean casts outright and its
        // VARCHAR cast is the value's JSON text (probed). A JSON STRING is that text unquoted and unescaped: H2
        // normalizes a string when it parses it, so its text escapes only a quote, a backslash and a control character,
        // each of which STRINGDECODE reads back exactly (main's JSON pass 4, d3f418abd, measured on 2.5.252: until then
        // TRIM stripped the quotes and kept every escape). A number or a boolean is its text; a JSON null SQL's NULL; a
        // decimal target takes the text as a scalar one does
        let navigation = matches!(
            value,
            SqlExpr::Call {
                r#fn: SqlFn::VariantGet | SqlFn::VariantElements,
                ..
            }
        ) || matches!(value, SqlExpr::StructGet { .. });
        // a value typed JSON -- a variant, an Any's carrier -- read as a number, a decimal or a Boolean the same way: H2
        // refuses the direct cast (main's audit of 2026-11-22); its VARCHAR cast stays the JSON text, the variant's
        let json_value = matches!(
            value.r#type(),
            TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Json),
                ..
            }
        ) && *target != SqlType::Scalar(Scalar::Varchar);
        if (navigation || json_value) && matches!(target, SqlType::Scalar(_) | SqlType::Decimal { .. }) {
            w.append("CAST(CASE WHEN CAST(")
                .expr(self, value, 0)?
                .append(" AS VARCHAR) LIKE '\"%' THEN STRINGDECODE(SUBSTRING(CAST(")
                .expr(self, value, 0)?
                .append(" AS VARCHAR), 2, LENGTH(CAST(")
                .expr(self, value, 0)?
                .append(" AS VARCHAR)) - 2)) ELSE NULLIF(CAST(")
                .expr(self, value, 0)?
                .append(" AS VARCHAR), 'null') END AS ");
            let t = ansi::cast_type_name(self, target)?;
            w.append(&t).append(")");
            return Ok(());
        }
        // a value whose type fact is BOOLEAN takes the reference spelling too, not only a boolean-shaped one
        let boolean_fact = matches!(
            value.r#type(),
            TypeFact::Typed {
                r#type: SqlType::Scalar(Scalar::Boolean),
                ..
            }
        );
        if *target == SqlType::Scalar(Scalar::Varchar) && (boolean_fact || boolean_shaped(value)) {
            w.append("CASE WHEN ")
                .expr(self, value, 0)?
                .append(" THEN 'true' WHEN NOT ")
                .expr(self, value, 0)?;
            w.append(" THEN 'false' END");
            return Ok(());
        }
        ansi::variant_aware_cast(self, w, value, target, conform)
    }

    /// Pure's splitPart with the engine's meaning: the part-th maximal run of non-separator characters,
    /// `REGEXP_SUBSTR(s, '[^...]+', 1, part)`, each separator character written `\x{h...}`.
    fn split_part_call(&self, w: &mut SqlWriter, a: &[SqlExpr]) -> Result<(), Refusal> {
        let sep = match arg(a, 1)? {
            SqlExpr::StringLit { value, .. } if !value.is_empty() => value,
            _ => {
                return Err(Refusal::capability(
                    "splitPart on H2 needs a literal, non-empty separator",
                ));
            }
        };
        let mut cls = String::from("[^");
        for c in sep.chars() {
            cls.push_str(&format!("\\x{{{:x}}}", u32::from(c)));
        }
        cls.push_str("]+");
        let lit = self.string_lit(&cls)?;
        w.append("REGEXP_SUBSTR(")
            .expr(self, arg(a, 0)?, 0)?
            .append(", ")
            .append(&lit)
            .append(", 1, ");
        w.expr(self, arg(a, 2)?, 0)?.append(")");
        Ok(())
    }

    /// Its JSON_TYPE answers DuckDB's names.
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
            "a TYPEOF compared with {scalar}'s name reached H2"
        )))
    }

    /// `(x)."key"` for a literal key, `(x)[i+1]` for a literal index (one-based); a dynamic key has no spelling (field
    /// access is an identifier) and meets the base renderer's wall.
    fn variant_get(&self, w: &mut SqlWriter, args: &[SqlExpr]) -> Result<(), Refusal> {
        match arg(args, 1)? {
            // the root is the value itself (a Variant read as its text; main's item 3 S4: until 2026-11-22 the field
            // "$", which H2 reads as no member)
            SqlExpr::StringLit { value: key, .. } if key == "$" => {
                w.append("(").expr(self, &args[0], 0)?.append(")");
                return Ok(());
            }
            SqlExpr::StringLit { value: key, .. } => {
                w.append("(")
                    .expr(self, &args[0], 7)?
                    .append(").\"")
                    .append(&key.replace('"', "\"\""))
                    .append("\"");
                return Ok(());
            }
            SqlExpr::IntLit { value: ix, .. } => {
                w.append("(")
                    .expr(self, &args[0], 7)?
                    .append(")[")
                    .append_long(ix.wrapping_add(1))
                    .append("]");
                return Ok(());
            }
            _ => {}
        }
        ansi::variant_get(self, w, args)
    }

    /// A struct value rides the JSON-object carrier: a literal is `JSON_OBJECT` (canonical field order).
    fn struct_lit(&self, w: &mut SqlWriter, fields: &[StructLitField]) -> Result<(), Refusal> {
        w.append("JSON_OBJECT(").join(fields, ", ", |w, f| {
            let name = self.string_lit(&f.name)?;
            w.append(&name).append(": ").expr(self, &f.value, 0)?;
            Ok(())
        })?;
        w.append(")");
        Ok(())
    }

    /// A field read is navigation, `(x)."field"`.
    fn struct_get(&self, w: &mut SqlWriter, source: &SqlExpr, field: &str, _type: &TypeFact) -> Result<(), Refusal> {
        w.append("(")
            .expr(self, source, 7)?
            .append(").\"")
            .append(&field.replace('"', "\"\""))
            .append("\"");
        Ok(())
    }

    /// Measured on H2 2.x: the standard spellings of the store writes.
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

    /// `CAST(value AS JSON)` (main's S3c, 2026-10-30).
    fn variant_of(&self, w: &mut SqlWriter, value: crate::writer::Piece<'_>) -> Result<(), Refusal> {
        w.append("CAST(").piece(value)?.append(" AS JSON)");
        Ok(())
    }

    /// `JSON_ARRAY(c1, c2, ... NULL ON NULL)`, as a list literal is written (measured on 2.1.214: `[1,"a"]`).
    fn array_of_cells(&self, w: &mut SqlWriter, cell: crate::writer::Piece<'_>) -> Result<(), Refusal> {
        w.append("JSON_ARRAY(");
        w.region("", ", ", None, |w| {
            cell(w)?;
            Ok(())
        })?;
        w.append(" NULL ON NULL)");
        Ok(())
    }

    /// Measured on H2 2.1.214 (main's S3c, 2026-10-30).
    fn writes_grid_reports(&self) -> bool {
        true
    }

    /// The runner streams the cells, one row's insert each (main's 2026-11-09): H2's `CSVREAD` takes no bound path,
    /// and a path written into the statement is a machine's path in the plan.
    /// H2's own reader, `CSVREAD`, over the runner's copy (main's A3): the copy's path bound to a session variable
    /// first (`SET @legend_csv = ?`), then read in the declared delimiter and quote, a quote doubled within a quoted cell,
    /// every cell's text kept whole, the columns named so the header is skipped unread whatever its width, an empty cell
    /// NULL; each cell cast into its column by the INSERT. One column more than the table's: a record with a cell there
    /// is refused in the database. A delimiter or a quote that is white space is refused by name.
    fn csv_load(&self, load: &SqlDml) -> Result<crate::dialect::CsvLoad, Refusal> {
        // its record check's raise a site of the load's one table (main's phase D Phase 2)
        ansi::collecting_sites(self, || self.csv_statements(load), |l, sites| Ok(l.with_sites(sites)))
    }
}

impl H2 {
    /// Java's `csvStatements`: the load's statements, its sites not yet attached.
    fn csv_statements(&self, load: &SqlDml) -> Result<crate::dialect::CsvLoad, Refusal> {
        let l = ansi::load_csv(load)?;
        for c in [l.delimiter, l.quote] {
            let mut units = [0u16; 2];
            if c.encode_utf16(&mut units)
                .iter()
                .any(|u| lite_javacompat::character::is_whitespace(*u))
            {
                return Err(Refusal::capability(
                    "a CSV file whose delimiter or quote is white space: H2's CSVREAD takes none in its options",
                ));
            }
        }
        let width = l.columns.len();
        // the names are split by the field separator (measured on 2.5.252: 'C0,C1,C2' under ';' is one column)
        let names = (0..=width)
            .map(|i| format!("C{i}"))
            .collect::<Vec<_>>()
            .join(&l.delimiter.to_string());
        let options = format!(
            "charset=UTF-8 fieldSeparator={} fieldDelimiter={} escape={} preserveWhitespace=true",
            l.delimiter, l.quote, l.quote
        );
        crate::dialect::CsvLoad::new(
            vec![
                "SET @legend_csv = ?".to_owned(),
                format!(
                    "{} SELECT {} FROM (SELECT * FROM CSVREAD(@legend_csv, {}, {}) OFFSET 1 ROW) AS x WHERE {}",
                    ansi::csv_insert_into(self, load)?,
                    ansi::csv_cells(width),
                    self.string_lit(&names)?,
                    self.string_lit(&options)?,
                    ansi::csv_record_check(self, width)?
                ),
            ],
            // the session keeps no path of the runner's copy once the load has read it or failed to: run on every exit
            vec!["SET @legend_csv = NULL".to_owned()],
        )
    }
}

#[cfg(test)]
mod tests;

/// Java's `navigation`: a variant's or a struct's field read, which H2 holds as JSON.
fn navigation(v: &SqlExpr) -> bool {
    matches!(
        v,
        SqlExpr::Call {
            r#fn: SqlFn::VariantGet | SqlFn::VariantElements,
            ..
        } | SqlExpr::StructGet { .. }
    )
}

/// A percentile H2 writes WITHIN GROUP: a value and a level, at most one order key.
fn within_group_shaped(r: &Reducer) -> bool {
    r.args.len() == 2 && !r.distinct && r.order_by.len() <= 1
}

// ==================================================================
// H2's `SqlDialect`: the renders as its renderer writes them, and what H2.java overrides of the
// interface
// ==================================================================

impl crate::dialect::SqlDialect for H2 {
    fn passed(&self, query: SqlQuery) -> Result<SqlQuery, Refusal> {
        ansi::passed(self, query)
    }

    fn passed_audited(&self, query: SqlQuery) -> Result<SqlQuery, Refusal> {
        ansi::passed_audited(self, query)
    }

    /// H2's non-keywords (Java's `H2.SESSION_SETUP`, main's J22).
    fn session_setup(&self) -> Vec<String> {
        session_setup()
    }

    /// The statement's own rows (main's JSON pass, 2026-11-11): H2 refuses an array parameter of more than 65,536
    /// elements, so a payload is not bound here.
    fn deliver(&self, payload: &crate::dialect::DataPayload) -> Result<SqlSource, Refusal> {
        crate::dialect::inline_rows(payload)
    }

    /// 6 digits of a second (main's H2.java at 4dfbb5b76, merged 2026-11-23).
    fn timestamp_column_digits(&self) -> i32 {
        6
    }

    /// 9: its TIMESTAMP(9) keeps nanoseconds (main's H2.java at `2a35b99442`, ruling 7).
    fn finest_timestamp_digits(&self) -> i32 {
        9
    }

    /// None: its errors carry a raise's text (main's H2.java at 4dfbb5b76, merged 2026-11-23).
    fn raise_read_back(&self) -> Option<crate::dialect::RaiseReadBack> {
        None
    }

    /// The settings this H2 was made with, its connection's data (main's `H2.databaseSettings`, L6, 2026-12-03, merged
    /// at `2a35b99442`): the product's H2's own defaults, `MODE=REGULAR` and `DEFAULT_NULL_ORDERING=LOW` (the audit's
    /// J22 RULED 2026-11-17), or those the seam's spec states. (Until the merge a two-form kind, the edge's
    /// legend-engine's settings read from the upstream style.)
    fn database_settings(&self) -> Option<crate::dialect::DatabaseSettings> {
        Some(crate::h2::database_settings(&self.settings))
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
        <H2 as AnsiSqlRenderer>::reads_stored(t)
    }

    fn table_name_spelled(&self, name: &str, quoting: NameQuoting) -> String {
        AnsiSqlRenderer::table_name(self, name, quoting)
    }

    /// An embedded engine.
    fn in_process(&self) -> bool {
        true
    }

    /// Its staged table is dropped on commit: a `DROP TABLE` would commit the program's transaction.
    fn drops_staged_tables_with_their_transaction(&self) -> bool {
        true
    }

    /// Measured 2026-10-20 (2.1.214): REPEATABLE READ accepted.
    fn keys_snapshot(&self) -> Result<KeysSnapshot, Refusal> {
        Ok(KeysSnapshot::RepeatableRead)
    }

    /// Measured 2026-10-20 (2.1.214): 16,384 columns.
    fn result_column_limit(&self) -> Result<Option<i32>, Refusal> {
        Ok(Some(16384))
    }

    /// No native dynamic PIVOT: the two-phase staticization pre-pass pins the key values.
    fn needs_static_pivot(&self) -> bool {
        true
    }
}

/// The product's H2 settings (Java's `ProductDatabaseSettings.REQUIRED`, the audit's J22, RULED by the user 2026-11-17;
/// merged 2026-11-30 at `8d6bc27c5`): H2's own defaults, what a bare 2.5.252 database answers; the null placement is
/// written on every sort key, as on every other database.
pub const PRODUCT_SETTINGS: &[(&str, &str)] = &[("MODE", "REGULAR"), ("DEFAULT_NULL_ORDERING", "LOW")];

// (ENGINE_SETTINGS, legend-engine's H2 settings: the door's data since the merge of main at 2a35b99442 -- main's
// edge.PureText.ENGINE_CONNECTION_DATA, made into `new H2(List<Setting>)` and sent as the seam spec's `settings`)

/// The words H2 2.x reserves that legend-engine's own H2 session frees (Java's `H2.NON_KEYWORDS`: H2Manager's list,
/// 4.145.0, main's J22), so a golden replayed here reads as it did in the engine's run.
pub const NON_KEYWORDS: &str = "ANY,ASYMMETRIC,AUTHORIZATION,CAST,CURRENT_PATH,CURRENT_ROLE,DAY,DEFAULT,ELSE,END,HOUR,KEY,\
                                MINUTE,MONTH,SECOND,SESSION_USER,SET,SOME,SYMMETRIC,SYSTEM_USER,TO,UESCAPE,USER,VALUE,\
                                WHEN,YEAR,OVER";

/// H2's session statement (Java's `H2.SESSION_SETUP`): the engine's non-keywords, set on every connection (a session's
/// setting; measured on 2.5.252: it commits no open transaction).
pub(crate) fn session_setup() -> Vec<String> {
    vec![format!("SET NON_KEYWORDS {NON_KEYWORDS}")]
}

/// H2 2.5.252's own keywords that the engine's list ([`ENGINE_RESERVED`]) leaves bare (Java's `FREED_BY_THE_ENGINE`):
/// exactly the engine's [`NON_KEYWORDS`] but `OVER`, which that list quotes, lower case and sorted. A bare name that is
/// one of these is quoted in upper case -- the identifier H2 makes of the bare name -- so a session without the
/// engine's non-keywords parses it too (main's third re-audit, MUST-FIX 2(c), 2026-11-12).
pub static FREED_BY_THE_ENGINE: LazyLock<Vec<String>> = LazyLock::new(|| {
    let mut words: Vec<String> = NON_KEYWORDS
        .split(',')
        .map(str::to_lowercase)
        .filter(|w| !ENGINE_RESERVED.contains(&w.as_str()))
        .collect();
    words.sort();
    words.dedup();
    words
});

/// `name` is a plain name H2 reserves and the engine's session frees (Java's `freedByTheEngine`).
///
/// A bare part is ASCII, so its lowercase is its bytes' own, compared where they are against the list (lowercase,
/// sorted and without repeats as [`FREED_BY_THE_ENGINE`] makes it): no lowercase copy of the name made -- one was
/// made for EVERY word of the list at every name written.
fn freed_by_the_engine(name: &str) -> bool {
    bare_part(name)
        && FREED_BY_THE_ENGINE
            .binary_search_by(|w| w.bytes().cmp(name.bytes().map(|b| b.to_ascii_lowercase())))
            .is_ok()
}

/// Java's `H2.settings(required)`: `required` with the statement answering each of them the database does NOT have,
/// as one text (`NAME=VALUE`, by name; `NAME=(not reported)` for one it does not report at all): none where it has them
/// all.
pub(crate) fn database_settings(required: &[(String, String)]) -> crate::dialect::DatabaseSettings {
    let required = required.to_vec();
    let mut sql = String::from("SELECT R.SETTING || '=' || COALESCE(S.SETTING_VALUE, '(not reported)') FROM (VALUES ");
    for (i, (name, value)) in required.iter().enumerate() {
        if i > 0 {
            sql.push_str(", ");
        }
        sql.push_str(&format!("('{name}', '{value}')"));
    }
    sql.push_str(
        ") AS R(SETTING, REQUIRED) LEFT JOIN INFORMATION_SCHEMA.SETTINGS S ON S.SETTING_NAME = R.SETTING WHERE \
         S.SETTING_VALUE IS NULL OR S.SETTING_VALUE <> R.REQUIRED ORDER BY R.SETTING",
    );
    crate::dialect::DatabaseSettings {
        required,
        read_back: sql,
    }
}

/// A fixed-length unit's length in microseconds, from a week down to a second (Java's `bucketMicros`, main's #212,
/// merged 2026-12-16 at `5947f98e7b`); none for a calendar one, and for one below a second.
fn bucket_micros(unit: DatePart) -> Option<i64> {
    match unit {
        DatePart::Week => Some(7 * 86_400_000_000),
        DatePart::Day => Some(86_400_000_000),
        DatePart::Hour => Some(3_600_000_000),
        DatePart::Minute => Some(60_000_000),
        DatePart::Second => Some(1_000_000),
        DatePart::Year
        | DatePart::Quarter
        | DatePart::Month
        | DatePart::Millisecond
        | DatePart::Microsecond
        | DatePart::Nanosecond
        | DatePart::DayOfYear
        | DatePart::IsoDayOfWeek => None,
    }
}
