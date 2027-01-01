// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `SnowflakeLoneStatements` (main's `e1ec68ff6f`; stage R, T4, the owner's ruling 72: ported): WHICH OF
//! SNOWFLAKE'S STATEMENTS GO ALONE -- those that a session with every setting another way answers as one of lite's
//! does, so that a request need not set its session up first. They hold the forms such a session was seen to read
//! ([`FORMS`]), written as any session reads them (`AnsiSqlRenderer::any_session`), and no two names that are one
//! where a session tells no case apart, which Snowflake refuses there as ambiguous.
//!
//! Also here, with them: the texts of a date, a date-time and a time of day as a statement that goes alone writes
//! them (Java's `Snowflake.dateLit`, `timestampLit`, `timeLit` and their `plain*` questions).
//!
//! What cannot be met here: a `SqlSource.Deployed` (Java's `inCapitals(dialect.keptName(...))`) is refused by this
//! library's reader before any render (area `deployed-read`, ruling 72), so no tree holds one.

use super::Snowflake;
use crate::ansi;
use crate::refusal::Refusal;
use crate::renderer::AnsiSqlRenderer;
use crate::rewriter::{SqlRewriter, rewrite_mut};
use crate::statement_forms::{NamedForms, StatementForms};
use lite_sql::{Origin, Scalar, SqlExpr, SqlFn, SqlQuery, SqlSource, SqlType, TypeFact};
use std::collections::HashMap;

/// Java's `SnowflakeLoneStatements.FORMS`: the forms such a session was seen to read as one of lite's does. Any other
/// statement is sent after its session's settings. Each by Java's name for it, in Java's order.
pub(super) static FORMS: NamedForms = NamedForms {
    functions: &[
        "AND",
        "OR",
        "NOT",
        "EQUAL",
        "NULL_SAFE_EQUAL",
        "NULL_SAFE_NOT_EQUAL",
        "LESS",
        "LESS_EQUAL",
        "GREATER",
        "GREATER_EQUAL",
        "IN",
        "IS_NULL",
        "IS_NOT_NULL",
        "COALESCE",
        "ERROR",
        "PLUS",
        "MINUS",
        "TIMES",
        "DIVIDE",
        "INT_DIVIDE",
        "MOD",
        "REM",
        "ABS",
        "ROUND",
        "CEILING",
        "FLOOR",
        "SQRT",
        "POW",
        "EXP",
        "LN",
        "LOG10",
        "SIGN",
        "CONCAT",
        "LENGTH",
        "UPPER",
        "LOWER",
        "SUBSTRING",
        "TRIM",
        "REPLACE",
        "STARTS_WITH",
        "ENDS_WITH",
        "STRPOS",
        "REVERSE_STRING",
        "LPAD",
        "RPAD",
        "BOOL_TO_TEXT",
        "DECIMAL_TO_TEXT",
        "FLOAT_TO_TEXT",
        "DATETIME_TO_TEXT",
        "STRFTIME",
        "TODAY",
        "NOW",
        "EXTRACT",
        "DATE_TRUNC",
        "DATE_TRUNC_DAY",
        "ADD_INTERVAL",
        "DATE_DIFF",
        "TIME_BUCKET",
        "EPOCH_MS",
        "MAKE_DATE",
        "MAKE_TIMESTAMP",
        "VARIANT_GET",
        "PARSE_INT",
        "RTRIM",
        "LTRIM",
        "LEFT",
        "RIGHT",
        "PURE_SPLIT_PART",
        "REPEAT_STR",
        "UC_FIRST",
        "LC_FIRST",
        "ASCII_CODE",
        "CHR",
        "SIN",
        "COS",
        "TAN",
        "ATAN",
        "ATAN2",
        "COT",
        "SINH",
        "COSH",
        "TANH",
        "CBRT",
        "DEGREES",
        "RADIANS",
        "PI",
        "BIT_AND",
        "BIT_OR",
        "BIT_XOR",
        "BIT_NOT",
        "BIT_SHIFT_LEFT",
        "BIT_SHIFT_RIGHT",
        "GREATEST",
        "LEAST",
        "ADD_INTERVAL_TEMPORAL",
        "ENCODE_BASE64",
        "DECODE_BASE64",
        "ASIN_IN_DOMAIN",
        "ACOS_IN_DOMAIN",
        "CURRENT_USER_FN",
        "FORMAT",
        "LEVENSHTEIN",
        "JARO_WINKLER",
        "MATCHES",
        "REGEXP_FULL_MATCH",
        "REGEXP_REPLACE",
        "HASH",
        "MD5",
        "SHA1",
        "SHA256",
        "SPLIT",
        "LIST_GET",
        "LIST_LENGTH",
        "LIST_SLICE",
        "LIST_MIN",
        "LIST_MAX",
        "LIST_SUM",
        "LIST_AVG",
        "REGEXP_EXTRACT",
        "REGEXP_EXTRACT_ALL",
        "RANDOM",
        "GUID",
    ],
    aggregates: &[
        "COUNT",
        "SUM",
        "AVG",
        "MIN",
        "MAX",
        "MEDIAN",
        "QUANTILE_CONT",
        "QUANTILE_DISC",
        "STDDEV_SAMP",
        "STDDEV_POP",
        "VAR_SAMP",
        "VAR_POP",
        "CORR",
        "COVAR_SAMP",
        "COVAR_POP",
        "ARG_MAX",
        "ARG_MIN",
        "STRING_AGG",
        "MODE",
    ],
    kinds: &[
        "Column",
        "Star",
        "Call",
        "Case",
        "Cast",
        "PlanParam",
        "Reducer",
        "RaiseText",
        "IntLit",
        "FloatLit",
        "DecimalLit",
        "StringLit",
        "BoolLit",
        "DateLit",
        "TimestampLit",
        "DatePartLit",
        "FormatLit",
        "NullLit",
        "WindowCall",
        "Exists",
        "InSubquery",
        "ScalarSubquery",
        "Membership",
        "ArrayLit",
        "Group",
        "CompactList",
        "CheckedOne",
        "ReduceCollection",
    ],
    casts: &[
        "BIGINT to DOUBLE",
        "BIGINT to VARCHAR",
        "BIGINT to BIGINT",
        "DOUBLE to BIGINT",
        "DOUBLE to DOUBLE",
        "Decimal to VARCHAR",
        "VARCHAR to VARCHAR",
        "VARCHAR to BOOLEAN",
        "DATE to VARCHAR",
        "TIMESTAMP to VARCHAR",
        "TIMESTAMP to DATE",
        "JSON to DOUBLE",
        "JSON to VARCHAR",
        "HUGEINT to VARCHAR",
        "BIGINT to Decimal",
        "DOUBLE to Decimal",
        "Decimal to DOUBLE",
        "VARCHAR to DOUBLE",
        "VARCHAR to Decimal",
        "a ROUND to Decimal",
        "a ROUND to BIGINT",
        "HUGEINT to HUGEINT",
        "Decimal to Decimal",
    ],
    units: &[
        "EXTRACT by YEAR",
        "EXTRACT by QUARTER",
        "EXTRACT by MONTH",
        "EXTRACT by WEEK",
        "EXTRACT by DAY",
        "EXTRACT by DAY_OF_YEAR",
        "EXTRACT by ISO_DAY_OF_WEEK",
        "EXTRACT by HOUR",
        "EXTRACT by MINUTE",
        "EXTRACT by SECOND",
        "DATE_TRUNC by YEAR",
        "DATE_TRUNC by QUARTER",
        "DATE_TRUNC by MONTH",
        "DATE_TRUNC by WEEK",
        "DATE_TRUNC by DAY",
        "ADD_INTERVAL_TEMPORAL by DAY",
        "ADD_INTERVAL by YEAR",
        "ADD_INTERVAL by MONTH",
        "ADD_INTERVAL by WEEK",
        "ADD_INTERVAL by DAY",
        "ADD_INTERVAL by HOUR",
        "ADD_INTERVAL by MINUTE",
        "ADD_INTERVAL by SECOND",
        "ADD_INTERVAL by MILLISECOND",
        "DATE_DIFF by YEAR",
        "DATE_DIFF by MONTH",
        "DATE_DIFF by DAY",
        "TIME_BUCKET by DAY",
        "TIME_BUCKET by HOUR",
        "TIME_BUCKET by MINUTE",
    ],
    shapes: &[
        "a Table",
        "a Deployed",
        "a Subselect",
        "a WITH",
        "a Cte",
        "a table of written texts and whole numbers",
        "a Join INNER",
        "a Join LEFT",
        "a Join RIGHT",
        "a Join FULL",
        "a Join ASOF_LEFT",
        "a Pivot",
        "a union of all rows",
        "distinct rows",
        "a group",
        "a filter of groups",
        "a filter of a window",
        "a sort",
        "a limit",
        "an offset",
        "an ordered QUANTILE_CONT",
        "COUNT over a window",
        "SUM over a window",
        "AVG over a window",
        "MIN over a window",
        "MAX over a window",
        "STDDEV_SAMP over a window",
        "STDDEV_POP over a window",
        "VAR_SAMP over a window",
        "VAR_POP over a window",
        "CORR over a window",
        "COVAR_SAMP over a window",
        "COVAR_POP over a window",
        "STRING_AGG over a window",
        "MEDIAN over a window",
        "MODE over a window",
        "QUANTILE_CONT over a window",
        "QUANTILE_DISC over a window",
        "ROW_NUMBER over a window",
        "RANK over a window",
        "DENSE_RANK over a window",
        "PERCENT_RANK over a window",
        "CUME_DIST over a window",
        "NTILE over a window",
        "LAG over a window",
        "LEAD over a window",
        "FIRST_VALUE over a window",
        "LAST_VALUE over a window",
        "NTH_VALUE over a window",
        "a window framed by ROWS of a number",
        "a window framed by ROWS",
        "a window framed by RANGE of a number",
        "a window framed by RANGE of DAYS",
        "a window framed by RANGE of WEEKS",
        "a window framed by RANGE of MONTHS",
        "a window framed by RANGE of YEARS",
        "a given list counted",
        "a given list held to written texts",
    ],
};

/// Java's `COMPARES`: where a text beside a date is read as one, by the format its session has.
const COMPARES: &[SqlFn] = &[
    SqlFn::Equal,
    SqlFn::NotEqual,
    SqlFn::NullSafeEqual,
    SqlFn::NullSafeNotEqual,
    SqlFn::Less,
    SqlFn::LessEqual,
    SqlFn::Greater,
    SqlFn::GreaterEqual,
    SqlFn::In,
    SqlFn::Coalesce,
];

/// Java's `SnowflakeLoneStatements.keptBy(written, dialect)`: what keeps `written`, a query after `dialect`'s passes,
/// from going alone, each in words -- nothing where it goes. The walks hand every node back: `written` is as it was.
/// (Main asks only whether the answer is empty. Where several nodes hold one list of arms or of arguments, the
/// rewriter's walk reads it as it does for a pass, so a reason may stand here fewer times than in Java's list; it
/// stands at least once wherever it stands there.)
pub(super) fn kept_by(written: &mut SqlQuery, dialect: &Snowflake) -> Result<Vec<String>, Refusal> {
    let mut out = StatementForms::of(written)?.beyond(&FORMS);
    for c in ansi::query_outputs(written) {
        if !matches!(c.r#type, SqlType::Decimal { .. })
            && (!matches!(c.r#type, SqlType::Scalar(_)) || c.r#type == SqlType::Scalar(Scalar::Json))
        {
            out.push(format!("a document answered, {}", c.name));
        }
    }
    let mut kept = Kept {
        out,
        sources: HashMap::new(),
        dialect,
    };
    rewrite_mut(&mut kept, written)?;
    Ok(kept.out)
}

/// The hooks of `keptBy`'s walk (Java's anonymous `SqlRewriter`).
struct Kept<'a> {
    out: Vec<String>,
    /// Java's `sources`: each source's alias by its capitals, over the whole statement
    sources: HashMap<String, String>,
    dialect: &'a Snowflake,
}

impl Kept<'_> {
    /// Java's `inCapitals(name)`.
    fn in_capitals(&mut self, name: &str) {
        if name != name.to_uppercase() {
            self.out
                .push(format!("the name {name}, which a session may read in capitals"));
        }
    }
}

/// Java's `apart(names, name)`: two names that are one where a session tells no case apart.
fn apart(out: &mut Vec<String>, names: &mut HashMap<String, String>, name: &str) {
    match names.entry(name.to_uppercase()) {
        std::collections::hash_map::Entry::Vacant(v) => {
            v.insert(name.to_owned());
        }
        std::collections::hash_map::Entry::Occupied(other) => {
            let other = other.get();
            if other != name {
                out.push(format!("the names {other} and {name}, which a session may read as one"));
            }
        }
    }
}

/// Java's `is(e, type)`.
fn is(e: &SqlExpr, scalar: Scalar) -> bool {
    matches!(e.r#type(), TypeFact::Typed { r#type, .. } if *r#type == SqlType::Scalar(scalar))
}

/// Java's `AnsiSqlRenderer.inASessionsZone(e)`: whether `e` is an instant, which each session reads in its own time
/// zone.
pub(crate) fn in_a_sessions_zone(e: &SqlExpr) -> bool {
    is(e, Scalar::Timestamptz)
}

impl SqlRewriter for Kept<'_> {
    fn name(&self) -> &'static str {
        "SnowflakeLoneStatements"
    }

    fn select(&mut self, q: &mut SqlQuery) -> Result<bool, Refusal> {
        if let SqlQuery::Select(s) = &*q {
            let mut labels = HashMap::new();
            for c in &s.outputs {
                apart(&mut self.out, &mut labels, &c.name);
            }
        }
        Ok(false)
    }

    fn source(&mut self, s: &mut SqlSource) -> Result<bool, Refusal> {
        let s = &*s;
        if let SqlSource::Table {
            name, call, quoting, ..
        } = s
        {
            if *call {
                self.out.push("a table that a function makes".to_owned());
            }
            let spelled = AnsiSqlRenderer::table_name(self.dialect, name, *quoting);
            self.in_capitals(&spelled);
        }
        if let SqlSource::Values { outputs, .. } = s {
            self.out.push("a table written in it".to_owned());
            let mut columns = HashMap::new();
            for c in outputs {
                apart(&mut self.out, &mut columns, &c.name);
            }
        }
        if !matches!(s, SqlSource::Join { .. } | SqlSource::Dual) {
            let alias = crate::typing::source_alias(s)?;
            apart(&mut self.out, &mut self.sources, alias);
        }
        Ok(false)
    }

    fn expr(&mut self, e: &mut SqlExpr) -> Result<bool, Refusal> {
        let e = &*e;
        if in_a_sessions_zone(e) {
            self.out.push("an instant".to_owned());
        }
        match e {
            SqlExpr::PlanParam { .. } => self.out.push("a value handed to it".to_owned()),
            SqlExpr::Column(c) if matches!(c.origin, Some(Origin::Physical | Origin::PhysicalQuoted)) => {
                let spelled = AnsiSqlRenderer::column_name(self.dialect, c)?;
                self.in_capitals(&spelled);
            }
            SqlExpr::DateLit { iso, .. } if !plain_date(iso) => self.out.push(format!("the date {iso}")),
            SqlExpr::TimestampLit { iso, .. } if !plain_date_time(iso) => {
                self.out.push(format!("the date-time {iso}"));
            }
            SqlExpr::Call { r#fn, args, .. } if COMPARES.contains(r#fn) || *r#fn == SqlFn::DecimalToText => {
                if args.iter().any(|a| matches!(a.r#type(), TypeFact::Unknown)) {
                    self.out.push("a value of no known type".to_owned());
                }
                if args.iter().any(|a| is(a, Scalar::Varchar))
                    && args.iter().any(|a| is(a, Scalar::Date) || is(a, Scalar::Timestamp))
                {
                    self.out.push("a text beside a date".to_owned());
                }
            }
            _ => {}
        }
        Ok(false)
    }
}

// ==================================================================
// A date's, a date-time's and a time's text, as a statement that goes alone writes it
// ==================================================================

/// `Character.isDigit` of one UTF-16 unit, as Java's `charAt` hands it (a surrogate is no digit).
fn digit(unit: u16) -> bool {
    lite_javacompat::character::is_digit(u32::from(unit))
}

/// Java's `Snowflake.plain(text, shape)`: whether `text` begins as `shape` says, a `d` a digit and a `?` any
/// character, and holds after it nothing, or a point and one to nine digits. Positions are Java's (UTF-16 units).
fn plain(text: &[u16], shape: &str) -> bool {
    let shape = shape.as_bytes();
    if text.len() < shape.len() {
        return false;
    }
    for (i, c) in shape.iter().enumerate() {
        let fits = match c {
            b'd' => digit(text[i]),
            b'?' => true,
            other => u16::from(*other) == text[i],
        };
        if !fits {
            return false;
        }
    }
    let fraction = &text[shape.len()..];
    fraction.is_empty()
        || (fraction.len() >= 2
            && fraction.len() <= 10
            && fraction[0] == u16::from(b'.')
            && fraction[1..].iter().all(|u| digit(*u)))
}

const DATE_TIME: &str = "dddd-dd-dd?dd:dd:dd";
const DATE: &str = "dddd-dd-dd";
const TIME: &str = "dd:dd:dd";

fn units(text: &str) -> Vec<u16> {
    text.encode_utf16().collect()
}

/// Java's `Snowflake.plainDateTime(iso)`: whether a date-time's text is one this dialect writes with its format.
pub(super) fn plain_date_time(iso: &str) -> bool {
    let iso = units(iso);
    plain(&iso, DATE_TIME) && (iso[10] == u16::from(b'T') || iso[10] == u16::from(b' '))
}

/// Java's `Snowflake.plainDate(iso)`: whether a date's text is one this dialect writes with its format.
pub(super) fn plain_date(iso: &str) -> bool {
    let iso = units(iso);
    plain(&iso, DATE) && iso.len() == 10
}

/// Java's `nineDigits(time)`: `time` with the digits of its fraction, where it has one, made nine by zeros, which are
/// no digit of it. (Asked of a text [`plain`] passed: its fraction is one to nine digits.)
fn nine_digits(time: &[u16]) -> String {
    let mut out = String::from_utf16_lossy(time);
    if let Some(point) = time.iter().position(|u| *u == u16::from(b'.')) {
        let digits = time.len() - point - 1;
        out.push_str(&"0".repeat(9usize.saturating_sub(digits)));
    }
    out
}

impl Snowflake {
    /// Java's `timestampLit` in a text any session reads: the type by its own name and the text with its format (a
    /// session may map TIMESTAMP to another type, and reads a date-time's text by a format of its own); `None` where
    /// the base's literal stands (no stranger reads it, or the text is not one this dialect writes with its format).
    pub(super) fn any_sessions_timestamp(&self, iso: &str) -> Result<Option<String>, Refusal> {
        if !self.any_session() || !plain_date_time(iso) {
            return Ok(None);
        }
        let iso = units(iso);
        let text = format!("{} {}", String::from_utf16_lossy(&iso[..10]), nine_digits(&iso[11..]));
        Ok(Some(format!(
            "TO_TIMESTAMP_NTZ({}, 'YYYY-MM-DD HH24:MI:SS{}')",
            self.string_lit(&text)?,
            if iso.len() > 19 { ".FF9" } else { "" }
        )))
    }

    /// Java's `dateLit` in a text any session reads: with its format (a session reads a date's text by its own).
    pub(super) fn any_sessions_date(&self, iso: &str) -> Result<Option<String>, Refusal> {
        if !self.any_session() || !plain_date(iso) {
            return Ok(None);
        }
        Ok(Some(format!("TO_DATE({}, 'YYYY-MM-DD')", self.string_lit(iso)?)))
    }

    /// Java's `timeLit` in a text any session reads: with its format (a session reads a time's text by its own).
    pub(super) fn any_sessions_time(&self, iso: &str) -> Result<Option<String>, Refusal> {
        let text = units(iso);
        if !self.any_session() || !plain(&text, TIME) {
            return Ok(None);
        }
        Ok(Some(format!(
            "TO_TIME({}, 'HH24:MI:SS{}')",
            self.string_lit(&nine_digits(&text))?,
            if text.len() > 8 { ".FF9" } else { "" }
        )))
    }
}

#[cfg(test)]
#[path = "lone_tests.rs"]
mod tests;
