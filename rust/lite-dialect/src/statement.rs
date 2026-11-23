// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `RenderedStatement` and its records: a statement's SQL text, its bound parameters in placeholder order, and
//! its per-key regions. Every position is Java's -- a UTF-16 index into the text -- and every record's `Display` is
//! Java's record `toString` (`Bind[parameter=age, binding=One[nullType=BIGINT, asText=null]]`), which refusal messages
//! embed and the golden dump records. The type hole the runner wrote a placeholder's type into went with main's P4
//! (`4793298ba`, merged 2026-11-23): a placeholder is typed by its parameter's declared type when it is written.

use crate::refusal::Refusal;
use std::fmt;

/// A statement as a dialect renders it for execution with bound values (Java's `RenderedStatement`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RenderedStatement {
    pub sql: String,
    pub binds: Vec<Bind>,
    pub regions: Vec<Region>,
}

impl RenderedStatement {
    /// Java's canonical constructor, with its check: the regions as `Region.check` holds them.
    pub fn new(sql: String, binds: Vec<Bind>, regions: Vec<Region>) -> Result<RenderedStatement, Refusal> {
        Region::check(utf16_len(&sql), &binds, &regions)?;
        Ok(RenderedStatement { sql, binds, regions })
    }

    /// A statement with no bound parameter and no region.
    pub fn plain(sql: String) -> RenderedStatement {
        RenderedStatement {
            sql,
            binds: Vec::new(),
            regions: Vec::new(),
        }
    }
}

/// The text's length as Java's `String.length()` counts it: UTF-16 units.
pub fn utf16_len(s: &str) -> usize {
    if s.is_ascii() {
        s.len()
    } else {
        s.encode_utf16().count()
    }
}

/// What one placeholder binds (Java's `RenderedStatement.Bind`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Bind {
    pub parameter: String,
    pub binding: Binding,
}

/// How a placeholder is bound (Java's `RenderedStatement.Binding`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Binding {
    /// One value; an absent one a null of `null_type` (a `java.sql.JDBCType`'s name). `as_text`: set where the
    /// placeholder is a date or date-time cast to the declared type's SQL type, which takes the value as its text (D1,
    /// P4).
    One { null_type: String, as_text: Option<AsText> },
    /// The parameter's whole list, as one array of `element_sql_type`; `fraction` the digits of a second its database
    /// keeps of a date's or date-time's element, none where it keeps every digit or the elements are no date (S181).
    Array {
        element_sql_type: String,
        fraction: Option<i32>,
    },
    /// A key's cell (a per-key region's placeholder).
    Key { cell: i32 },
    /// A live source's location as its model declares it (a `file:` URL), the runner's to bind as the path it admits
    /// (main's L6, 2026-11-10).
    Source { location: String },
    /// A `data:` payload's one JSON array, bound as its text to the placeholder of a statement that splits it itself
    /// (the dialect's `deliver`, main's 2026-11-11): the plan's value, never written into the statement.
    Payload { json: String },
}

impl Binding {
    /// Java's `new Binding.Key(cell)`, refused for a negative cell.
    pub fn key(cell: i32) -> Result<Binding, Refusal> {
        if cell < 0 {
            return Err(Refusal::illegal_argument(format!("a key's cell {cell}")));
        }
        Ok(Binding::Key { cell })
    }
}

/// A date or date-time value bound as its TEXT to a placeholder cast to its declared type's SQL type (Java's
/// `RenderedStatement.AsText`, main's P4): `fraction` the digits of a second the slot keeps, a value of more refused by
/// the statement's own raise, which the dialect writes around the placeholder (S181); none for all nine.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct AsText {
    pub fraction: Option<i32>,
}

impl AsText {
    /// Java's constructor: a fraction of 0 to 9 digits, or none.
    pub fn new(fraction: Option<i32>) -> Result<AsText, Refusal> {
        if let Some(f) = fraction
            && !(0..=9).contains(&f)
        {
            return Err(Refusal::illegal_argument(format!("a second's fraction of {f} digits")));
        }
        Ok(AsText { fraction })
    }
}

/// A run of the statement written once per key of its plan's keys probe (Java's `RenderedStatement.Region`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Region {
    pub start: usize,
    pub end: usize,
    pub lead: String,
    pub separator: String,
    pub empty: Option<String>,
    pub first_bind: usize,
    pub bind_count: usize,
    pub counters: Vec<usize>,
}

impl Region {
    /// Java's constructor, with its checks (positions are unsigned here, so only the ordering ones remain).
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        start: usize,
        end: usize,
        lead: String,
        separator: String,
        empty: Option<String>,
        first_bind: usize,
        bind_count: usize,
        counters: Vec<usize>,
    ) -> Result<Region, Refusal> {
        if end < start {
            return Err(Refusal::illegal_argument(format!("a per-key region [{start}, {end})")));
        }
        for &at in &counters {
            if at < start || at > end {
                return Err(Refusal::illegal_argument(format!(
                    "a key's position at {at} outside its region [{start}, {end})"
                )));
            }
        }
        Ok(Region {
            start,
            end,
            lead,
            separator,
            empty,
            first_bind,
            bind_count,
            counters,
        })
    }

    /// Java's `Region.check`: the regions in order within a statement of `length`, each one's placeholders among
    /// `binds`, and every key's cell bound inside one.
    pub fn check(length: usize, binds: &[Bind], regions: &[Region]) -> Result<(), Refusal> {
        let mut previous_end = 0;
        let mut previous_binds = 0;
        let mut in_region = vec![false; binds.len()];
        for r in regions {
            if r.start < previous_end || r.end > length {
                return Err(Refusal::illegal_argument(format!(
                    "per-key region [{}, {}) is not after the previous one ({previous_end}) within the statement \
                     ({length})",
                    r.start, r.end
                )));
            }
            if r.first_bind < previous_binds || r.first_bind + r.bind_count > binds.len() {
                return Err(Refusal::illegal_argument(format!(
                    "per-key region's placeholders {}..{} are not after the previous region's ({previous_binds}) \
                     among the statement's {}",
                    r.first_bind,
                    r.first_bind + r.bind_count,
                    binds.len()
                )));
            }
            for slot in &mut in_region[r.first_bind..r.first_bind + r.bind_count] {
                *slot = true;
            }
            previous_end = r.end;
            previous_binds = r.first_bind + r.bind_count;
        }
        for (i, b) in binds.iter().enumerate() {
            if matches!(b.binding, Binding::Key { .. }) && !in_region[i] {
                return Err(Refusal::illegal_argument(format!(
                    "placeholder {} binds a key's cell outside a per-key region: no key to bind",
                    i + 1
                )));
            }
        }
        Ok(())
    }
}

/// `[a, b]`: a Java `List`'s `toString`.
pub fn list_text<T: fmt::Display>(items: &[T]) -> String {
    let mut out = String::from("[");
    for (i, x) in items.iter().enumerate() {
        if i > 0 {
            out.push_str(", ");
        }
        out.push_str(&x.to_string());
    }
    out.push(']');
    out
}

fn nullable<T: fmt::Display>(x: &Option<T>) -> String {
    x.as_ref().map_or_else(|| "null".to_owned(), T::to_string)
}

impl fmt::Display for Bind {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "Bind[parameter={}, binding={}]", self.parameter, self.binding)
    }
}

impl fmt::Display for Binding {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Binding::One { null_type, as_text } => {
                write!(f, "One[nullType={null_type}, asText={}]", nullable(as_text))
            }
            Binding::Array {
                element_sql_type,
                fraction,
            } => write!(
                f,
                "Array[elementSqlType={element_sql_type}, fraction={}]",
                nullable(fraction)
            ),
            Binding::Key { cell } => write!(f, "Key[cell={cell}]"),
            Binding::Source { location } => write!(f, "Source[location={location}]"),
            Binding::Payload { json } => write!(f, "Payload[json={json}]"),
        }
    }
}

impl fmt::Display for AsText {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "AsText[fraction={}]", nullable(&self.fraction))
    }
}

impl fmt::Display for Region {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "Region[start={}, end={}, lead={}, separator={}, empty={}, firstBind={}, bindCount={}, counters={}]",
            self.start,
            self.end,
            self.lead,
            self.separator,
            nullable(&self.empty),
            self.first_bind,
            self.bind_count,
            list_text(&self.counters)
        )
    }
}
