// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Lite's canonical text of a Float (`FLOAT_SHORTEST_TEXT`, Java's `FloatShortestText.of`, main's at `8d6bc27c5`,
//! renamed from FloatPrintText), as SQL over the database's text of the double: the tree the renderer's arm writes
//! (`AnsiSqlRenderer.floatShortestTextByCast`). The first Float pass of a dialect that does not spell the call itself
//! (`FloatShortestText.Expansion`, [`crate::passes`]) builds the same tree before every other pass sees the
//! statement. (FloatCanonText, a Float's literal spelling, went with FLOAT_CANON on main, `8a718b128`.) Every node it
//! builds is a print's (`Reason.PRINT`).

use crate::build::{call, case_reason, cast_reason, float_lit, int_lit, string_lit, when};
use lite_sql::{Reason, Scalar, SqlExpr, SqlFn, SqlType};

fn varchar() -> SqlType {
    SqlType::Scalar(Scalar::Varchar)
}

fn cast(v: SqlExpr, t: SqlType) -> SqlExpr {
    cast_reason(v, t, Reason::Print)
}

fn case(whens: Vec<lite_sql::When>, otherwise: Option<SqlExpr>) -> SqlExpr {
    case_reason(whens, otherwise, Reason::Print)
}

/// Lite's canonical text of the double `x`, as SQL over its text (`FloatShortestText.of`).
pub fn print_of(x: SqlExpr) -> SqlExpr {
    let s = cast(x.clone(), varchar());
    print(x, s)
}

/// Lite's canonical text of the double `x` whose text is `s` (`FloatShortestText.print`).
pub fn print(x: SqlExpr, s: SqlExpr) -> SqlExpr {
    let has_exp = call(
        SqlFn::Greater,
        vec![
            call(
                SqlFn::Strpos,
                vec![call(SqlFn::Lower, vec![s.clone()]), string_lit("e")],
            ),
            int_lit(0),
        ],
    );
    let fraction_free = call(
        SqlFn::And,
        vec![
            call(SqlFn::Equal, vec![x.clone(), call(SqlFn::FloorRaw, vec![x.clone()])]),
            call(SqlFn::Less, vec![call(SqlFn::Abs, vec![x.clone()]), float_lit(1e38)]),
        ],
    );
    let in_range = call(
        SqlFn::And,
        vec![
            call(
                SqlFn::GreaterEqual,
                vec![call(SqlFn::Abs, vec![x.clone()]), float_lit(1e-17)],
            ),
            call(
                SqlFn::Less,
                vec![call(SqlFn::Abs, vec![x.clone()]), float_lit(9.007199254740992e15)],
            ),
        ],
    );
    let int_plain = call(
        SqlFn::Concat,
        vec![
            cast(
                cast(
                    only_where(fraction_free.clone(), x.clone()),
                    SqlType::Scalar(Scalar::Hugeint),
                ),
                varchar(),
            ),
            string_lit(".0"),
        ],
    );
    let plain = call(
        SqlFn::Rtrim,
        vec![
            cast(
                cast(
                    only_where(in_range.clone(), x),
                    SqlType::Decimal {
                        precision: 38,
                        scale: 18,
                    },
                ),
                varchar(),
            ),
            string_lit("0"),
        ],
    );
    let fixed = case(
        vec![when(
            call(SqlFn::EndsWith, vec![plain.clone(), string_lit(".")]),
            call(SqlFn::Concat, vec![plain.clone(), string_lit("0")]),
        )],
        Some(plain),
    );
    let bare = call(
        SqlFn::And,
        vec![
            call(SqlFn::Not, vec![has_exp.clone()]),
            call(
                SqlFn::Equal,
                vec![call(SqlFn::Strpos, vec![s.clone(), string_lit(".")]), int_lit(0)],
            ),
        ],
    );
    let mut whens = non_finite(&s);
    whens.push(when(call(SqlFn::And, vec![has_exp.clone(), fraction_free]), int_plain));
    whens.push(when(call(SqlFn::And, vec![has_exp, in_range]), fixed));
    whens.push(when(bare, call(SqlFn::Concat, vec![s.clone(), string_lit(".0")])));
    case(whens, Some(s))
}

/// `x` where `guard` holds, else NULL.
fn only_where(guard: SqlExpr, x: SqlExpr) -> SqlExpr {
    case(vec![when(guard, x)], None)
}

/// The text of a double that is no number, by Java's names (`NaN`, `Infinity`, `-Infinity`).
fn non_finite(s: &SqlExpr) -> Vec<lite_sql::When> {
    let lower = call(SqlFn::Lower, vec![s.clone()]);
    vec![
        when(
            call(SqlFn::In, vec![lower.clone(), string_lit("nan"), string_lit("-nan")]),
            string_lit("NaN"),
        ),
        when(
            call(
                SqlFn::In,
                vec![
                    lower.clone(),
                    string_lit("inf"),
                    string_lit("+inf"),
                    string_lit("infinity"),
                ],
            ),
            string_lit("Infinity"),
        ),
        when(
            call(SqlFn::In, vec![lower, string_lit("-inf"), string_lit("-infinity")]),
            string_lit("-Infinity"),
        ),
    ]
}
