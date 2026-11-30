// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `EqualityFacts`: THE EQUALITY RULE'S FACTS ABOUT TYPES, STATED ONCE (main's one-equality plan, phase 3,
//! 2026-11-29; register S127 as amended on main 2026-11-27, taken by the owner's ruling 48; replayed at the merge of
//! main at 8d6bc27c5, stage B, 2026-11-30). The type-checker, the planner, the lowering and the test checker ask these
//! questions here; none keeps a statement of its own. A fact holds no SQL.

use crate::platform::is_any;
use crate::primitive::Primitive;
use crate::ty::Type;

/// `exactNumber(t)`: an Integer, or a Decimal at any scale -- ONE family, equal by their value; a Float is another, and
/// never equals either.
pub fn exact_number(t: Type<'_>) -> bool {
    matches!(
        t,
        Type::Primitive(Primitive::Integer | Primitive::Decimal) | Type::PrecisionDecimal(_)
    )
}

/// `numberPlace(t)`: a number type's place among equal values -- an exact number (0) before a Float (1); -1 for a type
/// that is no number.
pub fn number_place(t: Type<'_>) -> i32 {
    if exact_number(t) {
        0
    } else if t == Type::Primitive(Primitive::Float) {
        1
    } else {
        -1
    }
}

/// `aDate(t)`: a date of any kind -- a day, a date-time, or the abstract Date.
pub fn a_date(t: Type<'_>) -> bool {
    matches!(
        t,
        Type::Primitive(Primitive::Date | Primitive::StrictDate | Primitive::DateTime)
    )
}

/// `declaredOpen(t)`: a type its author declared open -- any number, any date, anything: its values are compared by the
/// types they hold when the query runs.
pub fn declared_open(t: Type<'_>) -> bool {
    matches!(t, Type::Primitive(Primitive::Number | Primitive::Date)) || is_any(t)
}

/// `castNeverFails(from, to)`: whether a cast from `from` to the abstract `to` can never fail -- an upcast (any value
/// to Any, a number to Number, a date to Date), or a source typed only when the query runs (Any). Only such a cast is
/// read through to the value it was written over; a cast that CAN fail (a day to Number) keeps its raise.
pub fn cast_never_fails(from: Type<'_>, to: Type<'_>) -> bool {
    let class_any = |t: Type<'_>| matches!(t, Type::ClassType(_)) && is_any(t);
    if class_any(to) || class_any(from) {
        return matches!(to, Type::ClassType(_)) || matches!(to, Type::Primitive(Primitive::Number | Primitive::Date));
    }
    to == Type::Primitive(Primitive::Number)
        && (matches!(from, Type::PrecisionDecimal(_)) || matches!(from, Type::Primitive(p) if p.is_numeric()))
        || to == Type::Primitive(Primitive::Date)
            && matches!(
                from,
                Type::Primitive(Primitive::Date | Primitive::StrictDate | Primitive::DateTime)
            )
}
