// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The facts a literal's constructor computes for itself (Java's `SqlTyping.decimalLitType`, which `SqlExpr.FloatLit`'s
//! and `SqlExpr.DecimalLit`'s constructors read): here, beside the tree, because MirJson's reader builds a Float literal
//! as Java's constructor does (main's register S20, merged 2026-11-30 at `8d6bc27c5`: a `DOUBLE` fact is the target's
//! kind, any other the DECIMAL of the digits). Moved down from lite-dialect's `typing.rs`, which re-exports them.

use crate::mir::{BigDecimal, SqlType, TypeFact};
use crate::names::Scalar;

fn typed(t: SqlType) -> TypeFact {
    TypeFact::Typed {
        r#type: t,
        nullable: false,
    }
}

/// `SqlTyping.decimalLitType`, over `BigDecimal`'s text: typed as the emission -- a fractional literal its rendered
/// digits, a scale-0 one by magnitude.
pub fn decimal_lit_type(v: &BigDecimal) -> TypeFact {
    decimal_text_type(v.as_str())
}

/// `decimalLitType(BigDecimal.valueOf(v))`, the fact of a Float literal, over `Double.toString`'s text of `v` (which
/// `BigDecimal.valueOf` reads). A NaN or an infinity has none (Java's `BigDecimal.valueOf` refuses it).
pub fn float_lit_type(double_text: &str) -> TypeFact {
    if double_text.contains(['N', 'I']) {
        return TypeFact::Unknown;
    }
    decimal_text_type(double_text)
}

fn decimal_text_type(text: &str) -> TypeFact {
    let (negative, mut digits, mut scale) = unscaled(text);
    if scale < 0 {
        // setScale(0)
        if digits != "0" {
            digits.push_str(&"0".repeat((-scale) as usize));
        }
        scale = 0;
    }
    let precision = digits.len() as i64;
    if scale > 0 {
        let rendered = (precision - scale).max(1) + scale;
        if rendered > 38 {
            return typed(SqlType::Scalar(Scalar::Double));
        }
        return typed(SqlType::Decimal {
            precision: rendered as i32,
            scale: scale as i32,
        });
    }
    let bits = bit_length(negative, &digits);
    if bits >= 128 {
        return typed(SqlType::Scalar(Scalar::Double));
    }
    if bits >= 64 {
        return typed(SqlType::Scalar(Scalar::Hugeint));
    }
    typed(SqlType::Decimal {
        precision: precision.max(1) as i32,
        scale: 0,
    })
}

/// A BigDecimal's text read as its sign, its unscaled digits (no leading zero but a lone `0`) and its scale.
pub fn unscaled(text: &str) -> (bool, String, i64) {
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
    let joined = format!("{int}{frac}");
    let trimmed = joined.trim_start_matches('0');
    let digits = if trimmed.is_empty() {
        "0".to_owned()
    } else {
        trimmed.to_owned()
    };
    let negative = negative && digits != "0";
    (negative, digits, frac.len() as i64 - exponent)
}

/// `BigInteger.bitLength()` of the integer whose sign and decimal digits these are: the bits of its minimal two's
/// complement form, the sign bit excluded.
fn bit_length(negative: bool, digits: &str) -> u32 {
    if digits.len() > 39 {
        return 200;
    }
    let Ok(m) = digits.parse::<u128>() else {
        return 200;
    };
    // a negative n's bit length is that of -n - 1
    let m = if negative { m - 1 } else { m };
    128 - m.leading_zeros()
}
