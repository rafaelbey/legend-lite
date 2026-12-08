// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The Java library behaviour the renderers' text carries (docs/rust-port/TRIAGE.md B and C): `BigDecimal`'s plain
//! text, the numeric charter's Float spelling (`SqlTyping.floatDecimal`), record `toString`s that refusal messages
//! embed, `Character.isWhitespace`, and `String.split`'s dropped trailing empties.

use crate::refusal::Refusal;
use lite_sql::{ColumnType, OutputCol, SqlExpr, SqlType, TypeFact};

/// `new BigDecimal(text).toPlainString()`, `text` in `BigDecimal`'s grammar (lite-sql keeps a BigDecimal as the
/// text `BigDecimal.toString` wrote, which may carry an exponent: `1E+3`, `1.5E-7`).
pub fn big_decimal_plain(text: &str) -> String {
    let (negative, unsigned) = match text.as_bytes().first() {
        Some(b'-') => (true, &text[1..]),
        Some(b'+') => (false, &text[1..]),
        _ => (false, text),
    };
    let (significand, exponent) = match unsigned.find(['e', 'E']) {
        Some(i) => (&unsigned[..i], unsigned[i + 1..].parse::<i64>().unwrap_or(0)),
        None => (unsigned, 0),
    };
    let (int, frac) = significand.split_once('.').unwrap_or((significand, ""));
    let digits = format!("{int}{frac}");
    let digits = digits.trim_start_matches('0');
    let digits = if digits.is_empty() { "0" } else { digits };
    plain(negative && digits != "0", digits, frac.len() as i64 - exponent)
}

/// A BigDecimal's plain text from its unscaled digits (no leading zero but a lone `0`) and its scale.
pub fn plain(negative: bool, digits: &str, scale: i64) -> String {
    let sign = if negative { "-" } else { "" };
    if scale == 0 {
        return format!("{sign}{digits}");
    }
    if scale < 0 {
        if digits == "0" {
            return "0".to_owned();
        }
        return format!("{sign}{digits}{}", "0".repeat((-scale) as usize));
    }
    let scale = scale as usize;
    if digits.len() > scale {
        let point = digits.len() - scale;
        format!("{sign}{}.{}", &digits[..point], &digits[point..])
    } else {
        format!("{sign}0.{}{digits}", "0".repeat(scale - digits.len()))
    }
}

/// `SqlTyping.floatDecimal(v)`'s plain text: a Float's plain digits (a point always present), or none for an extreme
/// magnitude (at least 10^15, or below 10^-6 and not zero). Java's `BigDecimal.valueOf(NaN)` refuses NaN, in JDK 25's
/// words (main's answers at `8d6bc27c5`).
pub fn float_decimal(v: f64) -> Result<Option<String>, Refusal> {
    let a = v.abs();
    if a >= 1e15 || (a > 0.0 && a < 1e-6) {
        return Ok(None);
    }
    if v.is_nan() {
        return Err(Refusal {
            class: Refusal::NUMBER_FORMAT,
            message: "Infinite or NaN".to_owned(),
        });
    }
    let s = big_decimal_plain(&lite_javacompat::double_to_string(v));
    Ok(Some(if s.contains('.') { s } else { s + ".0" }))
}

/// `AnsiSqlRenderer.plainFloat`: the numeric charter's Rule 1 -- plain digits, or an extreme magnitude in
/// `Double.toString`'s exponent form; a negative zero keeps its sign as a double literal, `-0.0E0` (main's at
/// `8d6bc27c5`: BigDecimal has no -0).
pub fn plain_float(v: f64) -> Result<String, Refusal> {
    if v == 0.0 && v.is_sign_negative() {
        return Ok("-0.0E0".to_owned());
    }
    Ok(float_decimal(v)?.unwrap_or_else(|| lite_javacompat::double_to_string(v)))
}

/// `AnsiSqlRenderer.doubleLiteral` (main's S20): the double's shortest digits (`Double.toString`) in exponent form.
pub fn double_literal(v: f64) -> String {
    let s = lite_javacompat::double_to_string(v);
    if s.contains('E') { s } else { s + "E0" }
}

/// `SqlType`'s `toString` (an enum constant's name, a record's `Name[component=value, ...]`).
pub fn sql_type_text(t: &SqlType) -> String {
    match t {
        SqlType::Scalar(s) => s.as_str().to_owned(),
        SqlType::Decimal { precision, scale } => format!("Decimal[precision={precision}, scale={scale}]"),
        SqlType::Array { element } => format!("Array[element={}]", sql_type_text(element)),
        SqlType::Map { key, value } => format!("Map[key={}, value={}]", sql_type_text(key), sql_type_text(value)),
        SqlType::Struct { fields } => {
            let fs: Vec<String> = fields
                .iter()
                .map(|f| format!("Field[name={}, type={}]", f.name, sql_type_text(&f.r#type)))
                .collect();
            format!("Struct[fields=[{}]]", fs.join(", "))
        }
        SqlType::Tagged { slots } => {
            let ss: Vec<String> = slots
                .iter()
                .map(|s| format!("Slot[kind={}, type={}]", s.kind, sql_type_text(&s.r#type)))
                .collect();
            format!("Tagged[slots=[{}]]", ss.join(", "))
        }
    }
}

/// `TypeFact`'s `toString`: `Typed[type=<type>, nullable=<b>]`, or a constant record's `Bottom[]`, `Raises[]`,
/// `Unknown[]`.
pub fn type_fact_text(f: &TypeFact) -> String {
    match f {
        TypeFact::Typed { r#type, nullable } => format!("Typed[type={}, nullable={nullable}]", sql_type_text(r#type)),
        TypeFact::Bottom => "Bottom[]".to_owned(),
        TypeFact::Raises => "Raises[]".to_owned(),
        TypeFact::Unknown => "Unknown[]".to_owned(),
    }
}

/// `OutputCol`'s record `toString`.
pub fn output_col_text(o: &OutputCol) -> String {
    format!(
        "OutputCol[name={}, type={}, nullable={}, origin={}]",
        o.name,
        sql_type_text(&o.r#type),
        o.nullable,
        o.origin
    )
}

/// A list of `OutputCol`s as Java's `List.toString` writes it.
pub fn output_cols_text(os: &[OutputCol]) -> String {
    let parts: Vec<String> = os.iter().map(output_col_text).collect();
    format!("[{}]", parts.join(", "))
}

/// `SqlDdl.ColumnType`'s record `toString`.
pub fn column_type_text(t: &ColumnType) -> String {
    match t {
        ColumnType::Plain { kind } => format!("Plain[kind={kind}]"),
        ColumnType::Sized { kind, size } => format!("Sized[kind={kind}, size={size}]"),
        ColumnType::Scaled { kind, precision, scale } => {
            format!("Scaled[kind={kind}, precision={precision}, scale={scale}]")
        }
    }
}

/// The simple name of the Java record a node is (`getClass().getSimpleName()`).
pub fn simple_name(e: &SqlExpr) -> &'static str {
    match e {
        SqlExpr::RowOrder { .. } => "RowOrder",
        SqlExpr::StoredRead { .. } => "StoredRead",
        SqlExpr::ReduceCollection { .. } => "ReduceCollection",
        SqlExpr::Membership { .. } => "Membership",
        SqlExpr::Column(_) => "Column",
        SqlExpr::StarExcept { .. } => "StarExcept",
        SqlExpr::Star { .. } => "Star",
        SqlExpr::StringLit { .. } => "StringLit",
        SqlExpr::IntLit { .. } => "IntLit",
        SqlExpr::FloatLit { .. } => "FloatLit",
        SqlExpr::DecimalLit { .. } => "DecimalLit",
        SqlExpr::BoolLit { .. } => "BoolLit",
        SqlExpr::NullLit { .. } => "NullLit",
        SqlExpr::DateLit { .. } => "DateLit",
        SqlExpr::Group { .. } => "Group",
        SqlExpr::KeyCell { .. } => "KeyCell",
        SqlExpr::PlanParam { .. } => "PlanParam",
        SqlExpr::FormatLit { .. } => "FormatLit",
        SqlExpr::DatePartLit { .. } => "DatePartLit",
        SqlExpr::JsonKindLit { .. } => "JsonKindLit",
        SqlExpr::TypeNameLit { .. } => "TypeNameLit",
        SqlExpr::TimestampLit { .. } => "TimestampLit",
        SqlExpr::TimeLit { .. } => "TimeLit",
        SqlExpr::OrderedListAgg { .. } => "OrderedListAgg",
        SqlExpr::ArrayLit { .. } => "ArrayLit",
        SqlExpr::StructLit { .. } => "StructLit",
        SqlExpr::StructGet { .. } => "StructGet",
        SqlExpr::Call { .. } => "Call",
        SqlExpr::Case { .. } => "Case",
        SqlExpr::Exists { .. } => "Exists",
        SqlExpr::InSubquery { .. } => "InSubquery",
        SqlExpr::CheckedDefects { .. } => "CheckedDefects",
        SqlExpr::CheckedChildValue { .. } => "CheckedChildValue",
        SqlExpr::Quantified { .. } => "Quantified",
        SqlExpr::ScalarSubquery { .. } => "ScalarSubquery",
        SqlExpr::CheckedOne { .. } => "CheckedOne",
        SqlExpr::CompactList { .. } => "CompactList",
        SqlExpr::RaiseText { .. } => "RaiseText",
        SqlExpr::Tagged { .. } => "Tagged",
        SqlExpr::TaggedList { .. } => "TaggedList",
        SqlExpr::JsonObject { .. } => "JsonObject",
        SqlExpr::JsonArray { .. } => "JsonArray",
        SqlExpr::JsonArrayAgg { .. } => "JsonArrayAgg",
        SqlExpr::WindowCall { .. } => "WindowCall",
        SqlExpr::Lambda(_) => "Lambda",
        SqlExpr::Cast { .. } => "Cast",
        SqlExpr::FoldCall { .. } => "FoldCall",
        SqlExpr::Reducer(_) => "Reducer",
    }
}

/// An expression as a refusal message names it. Java writes the record's whole `toString`; this writes its simple
/// name, and a call its function (the messages that embed a node are the lowering's bugs, never in the dump).
pub fn expr_text(e: &SqlExpr) -> String {
    match e {
        SqlExpr::Call { r#fn, .. } => format!("Call[fn={fn}, ...]"),
        other => format!("{}[...]", simple_name(other)),
    }
}

/// Java's `Character.isWhitespace`, as the build JDK answers it (`lite_javacompat::character`). No code point past the
/// BMP is whitespace, so a `char` answers as each of its UTF-16 units does under Java's `charAt`.
pub fn is_java_whitespace(c: char) -> bool {
    lite_javacompat::character::is_whitespace(c)
}

/// Java's `String.strip()`: `Character.isWhitespace` trimmed from both ends.
pub fn strip(s: &str) -> &str {
    s.trim_matches(is_java_whitespace)
}

/// Java's `String.trim()`: every character at or below U+0020 trimmed from both ends (not `strip`'s whitespace).
pub fn trim(s: &str) -> &str {
    s.trim_matches(|c: char| c <= ' ')
}

/// Java's `s.split(sep)` for a one-character literal separator: trailing empty strings dropped, and the whole string
/// when the separator is not in it.
pub fn split(s: &str, sep: char) -> Vec<&str> {
    if !s.contains(sep) {
        return vec![s];
    }
    let mut parts: Vec<&str> = s.split(sep).collect();
    while parts.last() == Some(&"") {
        parts.pop();
    }
    parts
}

/// Java's `String.equalsIgnoreCase`: as long (in UTF-16 units), and each character equal, equal upper-cased, or equal
/// lower-cased after upper-casing (`Character.toUpperCase`, `Character.toLowerCase`: a character's own one-character
/// mapping, a character whose full mapping is longer keeping itself, as Java's does).
pub fn equals_ignore_case(a: &str, b: &str) -> bool {
    a.encode_utf16().count() == b.encode_utf16().count()
        && a.chars().zip(b.chars()).all(|(x, y)| char_equals_ignore_case(x, y))
}

/// Java's `s.regionMatches(true, 0, prefix, 0, prefix.length())`: `s` starts with `prefix`, its characters compared as
/// [`equals_ignore_case`] compares them.
pub fn starts_with_ignore_case(s: &str, prefix: &str) -> bool {
    s.chars().count() >= prefix.chars().count()
        && prefix
            .chars()
            .zip(s.chars())
            .all(|(x, y)| char_equals_ignore_case(x, y))
}

fn char_equals_ignore_case(x: char, y: char) -> bool {
    if x == y {
        return true;
    }
    let (ux, uy) = (one_char(x, x.to_uppercase()), one_char(y, y.to_uppercase()));
    ux == uy || one_char(ux, ux.to_lowercase()) == one_char(uy, uy.to_lowercase())
}

/// A case mapping's one character, or `c` itself where the mapping writes more than one.
fn one_char(c: char, mut mapped: impl Iterator<Item = char>) -> char {
    match (mapped.next(), mapped.next()) {
        (Some(m), None) => m,
        _ => c,
    }
}

/// Java's `String.hashCode()`: `s[0]*31^(n-1) + ... + s[n-1]` over the UTF-16 code units, wrapping.
pub fn string_hash(s: &str) -> i32 {
    s.encode_utf16()
        .fold(0i32, |h, u| h.wrapping_mul(31).wrapping_add(i32::from(u)))
}

/// The order a `java.util.HashMap<String, V>` built by putting `keys` in turn (a repeated key kept where it first
/// went) iterates them: by bucket under the final table size (16, doubled whenever the size passes three quarters of
/// it), a bucket's keys in insertion order (`resize` splits a bucket keeping its order). A bucket of eight or more
/// keys is a tree in Java, whose iteration this does not model.
pub fn hash_map_order<S: AsRef<str>>(keys: &[S]) -> Vec<&str> {
    let mut distinct: Vec<&str> = Vec::new();
    for k in keys {
        if !distinct.contains(&k.as_ref()) {
            distinct.push(k.as_ref());
        }
    }
    let mut capacity: usize = 16;
    while distinct.len() > capacity * 3 / 4 {
        capacity *= 2;
    }
    let bucket = |k: &str| {
        let h = string_hash(k) as u32;
        ((h ^ (h >> 16)) as usize) & (capacity - 1)
    };
    let mut ordered: Vec<(usize, usize, &str)> = distinct.iter().enumerate().map(|(i, k)| (bucket(k), i, *k)).collect();
    ordered.sort();
    ordered.into_iter().map(|(_, _, k)| k).collect()
}
