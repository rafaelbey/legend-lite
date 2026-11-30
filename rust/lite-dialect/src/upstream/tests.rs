// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The upstream style's own pieces, held to main's Java (`edge.PurePrintForms`, `result.CellText.carriedFloat`,
//! `BigDecimal.toString`) on values whose answers main gives.

use super::{FloatLiteral, Style, big_decimal_text, carried_float, float_of, styled};
use crate::build::{float_lit, string_lit};
use crate::{AnsiSqlRenderer, DuckDb, H2};
use lite_sql::{Reason, SqlExpr, SqlType};

#[test]
fn legend_pures_print_of_a_double_is_carried_floats() {
    // Double.toString where it has no exponent; else its plain digits, trailing zeros gone, a point always
    assert_eq!(carried_float(1.5), "1.5");
    assert_eq!(carried_float(0.001), "0.001");
    assert_eq!(carried_float(1.3421e-8), "0.000000013421");
    assert_eq!(carried_float(1.0e-7), "0.0000001");
    assert_eq!(carried_float(1.0e7), "10000000.0");
    assert_eq!(carried_float(1.2345e20), "123450000000000000000.0");
    assert_eq!(carried_float(-2.5e-4), "-0.00025");
}

#[test]
fn a_big_decimals_text_is_scientific_below_an_adjusted_exponent_of_minus_six() {
    assert_eq!(big_decimal_text("0.000000013421"), "1.3421E-8");
    assert_eq!(big_decimal_text("0.0000001"), "1E-7");
    assert_eq!(big_decimal_text("0.000001"), "0.000001");
    assert_eq!(big_decimal_text("-0.00000015"), "-1.5E-7");
    assert_eq!(big_decimal_text("10000000.0"), "10000000.0");
    assert_eq!(big_decimal_text("-0.0"), "0.0");
    assert_eq!(big_decimal_text("0.5"), "0.5");
}

#[test]
fn a_float_literals_text_is_the_databases_cast_of_legend_pures_print() {
    let lit = float_lit(1.3421e-8);
    let SqlExpr::Cast {
        value, target, reason, ..
    } = float_of(lit.clone(), FloatLiteral::PrintBare)
    else {
        panic!("a cast")
    };
    assert_eq!(
        (target, reason),
        (SqlType::Scalar(lite_sql::Scalar::Varchar), Reason::User)
    );
    assert!(
        matches!(value.as_ref(), SqlExpr::DecimalLit { value, .. } if value.as_str() == "1.3421E-8"),
        "{value:?}"
    );
    // H2's processor casts the print to its FLOAT (a double)
    let SqlExpr::Cast { value, .. } = float_of(lit, FloatLiteral::PrintAsFloat) else {
        panic!("a cast")
    };
    assert!(
        matches!(
            value.as_ref(),
            SqlExpr::Cast {
                reason: Reason::Declared,
                ..
            }
        ),
        "{value:?}"
    );
    // a non-finite literal and any other operand as they are
    let inf = float_lit(f64::INFINITY);
    let SqlExpr::Cast { value, .. } = float_of(inf.clone(), FloatLiteral::PrintBare) else {
        panic!("a cast")
    };
    assert_eq!(*value, inf);
    let s = string_lit("x");
    let SqlExpr::Cast { value, .. } = float_of(s.clone(), FloatLiteral::PrintBare) else {
        panic!("a cast")
    };
    assert_eq!(*value, s);
}

#[test]
fn the_style_is_the_dialects_own_and_the_product_has_none_of_its_passes() {
    let upstream = |engine_scan_order| Style::Upstream { engine_scan_order };
    assert!(super::spelling_passes(&DuckDb::new()).is_empty());
    let up = styled(DuckDb::new(), upstream(false));
    let names: Vec<&str> = super::spelling_passes(&up).iter().map(|p| p.name()).collect();
    assert_eq!(names, ["PurePrintForms", "PurePrintForms.TdsNullCells"]);
    assert_eq!(
        super::float_literal(&styled(H2::new(), upstream(false))),
        FloatLiteral::PrintAsFloat
    );
    assert_eq!(super::float_literal(&up), FloatLiteral::PrintBare);
    assert!(!super::engine_scan_order(&up));
    assert!(super::engine_scan_order(&styled(DuckDb::new(), upstream(true))));
    assert_eq!(up.ansi_state().style.get(), upstream(false));
}
