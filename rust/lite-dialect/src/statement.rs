// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `RenderedStatement` and its records: a statement's SQL text, its bound parameters in placeholder order, and
//! its per-key regions. Every position is Java's -- a UTF-16 index into the text -- and every record's `Display` is
//! Java's record `toString` (`Bind[parameter=age, binding=One[nullType=BIGINT, asText=null, declared=null]]`), which refusal messages
//! embed and the golden dump records. The type hole the runner wrote a placeholder's type into went with main's P4
//! (`4793298ba`, merged 2026-11-23): a placeholder is typed by its parameter's declared type when it is written.
//! Main's statement also carries its raise SITES (phase D's Phase 2, raises as sites, merged 2026-11-30 at
//! `8d6bc27c5`): each token `LG#<n>` its text can raise is site `n`, numbered 1..k as the render wrote them.

use crate::refusal::Refusal;
use lite_sql::{DeclaredKind, RaiseKind, SqlExpr};
use std::collections::BTreeMap;
use std::fmt;

/// A statement as a dialect renders it for execution with bound values (Java's `RenderedStatement`).
#[derive(Debug, Clone, PartialEq)]
pub struct RenderedStatement {
    pub sql: String,
    pub binds: Vec<Bind>,
    pub regions: Vec<Region>,
    /// the raise sites the render wrote into it, numbered 1..k as written (Java's `sites`)
    pub sites: Vec<RaiseSite>,
    /// Java's `alone` (main's `e1ec68ff6f`; stage R, T4): what it is sent beside where it goes alone
    /// (`SqlDialect.renderAlone`) -- each setting its request gives, by name, in order; none where it does not.
    pub alone: Option<Vec<(String, String)>>,
}

impl RenderedStatement {
    /// Java's constructor of a statement as a writer wrote it (no sites: the render that returns it adds them,
    /// `raising`), with its check: the regions as `Region.check` holds them.
    pub fn new(sql: String, binds: Vec<Bind>, regions: Vec<Region>) -> Result<RenderedStatement, Refusal> {
        Region::check(utf16_len(&sql), &binds, &regions)?;
        Ok(RenderedStatement {
            sql,
            binds,
            regions,
            sites: Vec::new(),
            alone: None,
        })
    }

    /// A statement with no bound parameter and no region.
    pub fn plain(sql: String) -> RenderedStatement {
        RenderedStatement {
            sql,
            binds: Vec::new(),
            regions: Vec::new(),
            sites: Vec::new(),
            alone: None,
        }
    }

    /// Java's `raising`: this statement with the raise sites its render wrote, each numbered as written (1..k, Java's
    /// canonical constructor's check); a statement given sites twice is refused by name (its numbering is its
    /// render's, once).
    pub fn raising(self, written: Vec<RaiseSite>) -> Result<RenderedStatement, Refusal> {
        if !self.sites.is_empty() && !written.is_empty() {
            return Err(Refusal::illegal_state(format!(
                "a statement's raise sites are numbered by its one render, and this one already holds {}",
                self.sites.len()
            )));
        }
        let sites = if self.sites.is_empty() { written } else { self.sites };
        for (i, s) in sites.iter().enumerate() {
            if usize::try_from(s.n).ok() != Some(i + 1) {
                return Err(Refusal::illegal_argument(format!(
                    "a statement's raise sites are numbered 1..k in order: site {} at {}",
                    s.n,
                    i + 1
                )));
            }
        }
        Ok(RenderedStatement { sites, ..self })
    }

    /// Java's `alone(beside)`: this statement, going alone beside those settings -- with the canonical constructor's
    /// check: a statement that goes alone holds every value it reads.
    pub fn alone(self, beside: Vec<(String, String)>) -> Result<RenderedStatement, Refusal> {
        if !self.binds.is_empty() || !self.regions.is_empty() {
            return Err(Refusal::illegal_argument(format!(
                "a statement that goes alone holds every value it reads, and this one is handed {} and written per \
                 key {} times",
                self.binds.len(),
                self.regions.len()
            )));
        }
        Ok(RenderedStatement {
            alone: Some(beside),
            ..self
        })
    }
}

/// ONE RAISE SITE OF A STATEMENT (Java's `RaiseSite`, main's phase D Phase 2, merged 2026-11-30): the `n`th raise the
/// dialect wrote into a statement, numbered as written; its text raises the bare token `LG#<n>` and the site carries
/// what it means -- its kind and the operands its raise was built from. A site carries no words.
#[derive(Debug, Clone, PartialEq)]
pub struct RaiseSite {
    pub n: i32,
    pub kind: RaiseKind,
    pub operands: Vec<SqlExpr>,
    /// Java's `among` (main's at `e1ec68ff6f`; stage R, T5): as the raise's own (`SqlExpr.RaiseText.among`) -- what
    /// an operand is one of, by the operand's place from 0, in the order of the places (Java's `TreeMap`).
    pub among: BTreeMap<i32, Vec<String>>,
    /// Java's `codes` (main's at `e1ec68ff6f`): where the statement raises no token for the site, what the database
    /// refuses the statement with. Main writes them for what a statement reads as it is DEPLOYED alone
    /// (`AnsiSqlRenderer.refusals`), which this library does not read (area `deployed-read`, the owner's ruling 72):
    /// always empty here.
    pub codes: Vec<String>,
}

impl RaiseSite {
    /// Java's constructor, with its checks: numbered from 1, and never a user's fail (which raises its own message).
    pub fn new(n: i32, kind: RaiseKind, operands: Vec<SqlExpr>) -> Result<RaiseSite, Refusal> {
        if n < 1 {
            return Err(Refusal::illegal_argument(format!(
                "a raise site is numbered from 1: {n}"
            )));
        }
        if kind == RaiseKind::UserFail {
            return Err(Refusal::illegal_argument(
                "a user's fail raises its own message, never a site's token".to_owned(),
            ));
        }
        Ok(RaiseSite {
            n,
            kind,
            operands,
            among: BTreeMap::new(),
            codes: Vec::new(),
        })
    }

    /// Java's canonical constructor: the site with what its operands are among and the database's own codes.
    pub fn with(
        n: i32,
        kind: RaiseKind,
        operands: Vec<SqlExpr>,
        among: BTreeMap<i32, Vec<String>>,
        codes: Vec<String>,
    ) -> Result<RaiseSite, Refusal> {
        Ok(RaiseSite {
            among,
            codes,
            ..RaiseSite::new(n, kind, operands)?
        })
    }
}

impl fmt::Display for RaiseSite {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        // (Java's record text at `e1ec68ff6f`: a `TreeMap`'s `{k=[a, b], ...}` and a list's `[a, b]`)
        let among: Vec<String> = self
            .among
            .iter()
            .map(|(operand, texts)| format!("{operand}=[{}]", texts.join(", ")))
            .collect();
        write!(
            f,
            "RaiseSite[n={}, kind={}, operands={}, among={{{}}}, codes=[{}]]",
            self.n,
            self.kind,
            crate::mongodb::java_text::exprs(&self.operands),
            among.join(", "),
            self.codes.join(", ")
        )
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
    One {
        null_type: String,
        as_text: Option<AsText>,
        /// Java's `declared` (main's at `e1ec68ff6f`; stage R, T5): the parameter's kind where each database types
        /// it by that (`SqlExpr.PlanParam.declared`), else none.
        declared: Option<DeclaredKind>,
    },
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
            Binding::One {
                null_type,
                as_text,
                declared,
            } => {
                write!(
                    f,
                    "One[nullType={null_type}, asText={}, declared={}]",
                    nullable(as_text),
                    nullable(declared)
                )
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
