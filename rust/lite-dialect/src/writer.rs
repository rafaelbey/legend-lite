// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! Java's `SqlWriter`, THE ONE PLACE A DIALECT WRITES SQL: text in order, each bound parameter recorded where its
//! placeholder is written, and the per-key regions. Java's writer holds its dialect's `expr` as a callback; here the
//! dialect is passed to the writer's expression methods (`w.expr(d, e, 0)?` is Java's `writer.expr(e, 0)`), so a
//! sub-expression is still written in place, in the dialect's spelling, its parameters bound where they land.

use crate::refusal::Refusal;
use crate::renderer::AnsiSqlRenderer;
use crate::statement::{Bind, Binding, Region, RenderedStatement, list_text, utf16_len};
use lite_sql::SqlExpr;

/// A piece of SQL that writes itself (Java's `SqlWriter.Piece`): written where a helper writes it, as often as it
/// does, its parameters with it.
pub type Piece<'a> = &'a dyn Fn(&mut SqlWriter) -> Result<(), Refusal>;

/// THE MOST A JAVA `StringBuilder` HOLDS, which is the most SQL text main's Java can write: main's writer is one
/// `StringBuilder` (`SqlWriter.sql`), and past its limit main ends with a `java.lang.OutOfMemoryError` (MEASURED on
/// main's jars, JDK 25.0.4, one char at a time: `rust/oracles/mir/SizeMain.java`, docs/rust-port/SQL_FUZZ.md "The
/// writer's cap"). Two tiers, as the JDK's builder has: a text of Latin-1 alone is held a byte a char, a text with
/// any character above U+00FF two bytes a char. The numbers are the LARGEST text main was seen to answer, in chars
/// (UTF-16 units): this writer refuses a text of one char more, and no shorter one.
pub const JAVA_TEXT_MAX_LATIN1: usize = 2_147_483_645;
pub const JAVA_TEXT_MAX_UTF16: usize = 1_073_741_822;

/// THE CAP'S REFUSAL: main's `java.lang.OutOfMemoryError` where its `StringBuilder` holds no more, in this writer's
/// words -- `most` chars, of a text `wide` (a character above U+00FF) or of Latin-1 alone. [`SqlWriter::within`]'s
/// once the text has grown there; also a bound's that proves, before a text is written, that it is longer than the
/// larger limit (`texts::CanonNest`: the same class and the same words as the text written to the cap would end in).
pub(crate) fn text_past_the_cap(most: usize, wide: bool) -> Refusal {
    Refusal::out_of_memory(format!(
        "the SQL text is longer than the {most} chars a Java StringBuilder holds{}",
        if wide {
            " (a text with a character above U+00FF: two bytes a char)"
        } else {
            " (a text of Latin-1 alone: a byte a char)"
        }
    ))
}

/// A statement being written.
#[derive(Debug)]
pub struct SqlWriter {
    sql: String,
    binds: Vec<Bind>,
    regions: Vec<Region>,
    /// the per-key region being written (none, or the one: a region holds no other)
    open: Vec<OpenRegion>,
    /// how deep the writer is inside an argument the database evaluates when it plans
    planned: usize,
    /// `sql`'s length in UTF-16 units up to `counted` bytes (Java's positions are UTF-16 indexes)
    counted: usize,
    counted16: usize,
    /// THE CAP (the constants above). `watch`: the length of `sql` in bytes up to which the text cannot be past
    /// either limit (UTF-8 bytes are never fewer than UTF-16 units), so that a write costs one comparison; past it
    /// `held` counts what Java's builder would hold -- `capped16` units over the first `capped` bytes, `wide` once
    /// a character above U+00FF was written -- and `over` is set, the text kept no longer, when main's would end.
    watch: usize,
    capped: usize,
    capped16: usize,
    wide: bool,
    over: bool,
    /// the two limits (the constants; smaller in this file's own tests, which cannot write 2 GiB a case)
    most_latin1: usize,
    most_utf16: usize,
}

impl Default for SqlWriter {
    fn default() -> SqlWriter {
        SqlWriter {
            sql: String::new(),
            binds: Vec::new(),
            regions: Vec::new(),
            open: Vec::new(),
            planned: 0,
            counted: 0,
            counted16: 0,
            watch: JAVA_TEXT_MAX_UTF16,
            capped: 0,
            capped16: 0,
            wide: false,
            over: false,
            most_latin1: JAVA_TEXT_MAX_LATIN1,
            most_utf16: JAVA_TEXT_MAX_UTF16,
        }
    }
}

#[derive(Debug)]
struct OpenRegion {
    start: usize,
    first_bind: usize,
    counters: Vec<usize>,
}

impl SqlWriter {
    pub fn new() -> SqlWriter {
        SqlWriter::default()
    }

    /// The writer of a whole statement: its text's first buffer holds a short statement (256 bytes), which is then
    /// ONE allocation where the text grew from 8 bytes by doubling (six for 200 bytes, each a copy). The text and
    /// everything asked of it are `new()`'s.
    pub(crate) fn statement() -> SqlWriter {
        SqlWriter {
            sql: String::with_capacity(256),
            ..SqlWriter::default()
        }
    }

    /// The text written so far.
    pub fn sql(&self) -> &str {
        &self.sql
    }

    pub fn append(&mut self, text: &str) -> &mut SqlWriter {
        self.sql.push_str(text);
        if self.sql.len() > self.watch {
            self.held();
        }
        self
    }

    /// ONE append, its text written by `write` straight onto the statement's: what `append` of the string `write`
    /// would have made gives, the cap asked once after it as `append` asks (so the text the cap reads at a time is
    /// the same), and no string made. `write` only adds to the text.
    pub(crate) fn append_with(&mut self, write: impl FnOnce(&mut String)) -> &mut SqlWriter {
        let before = self.sql.len();
        write(&mut self.sql);
        debug_assert!(self.sql.len() >= before);
        if self.sql.len() > self.watch {
            self.held();
        }
        self
    }

    pub fn push(&mut self, c: char) -> &mut SqlWriter {
        self.sql.push(c);
        if self.sql.len() > self.watch {
            self.held();
        }
        self
    }

    /// Java's `append(long)`.
    pub fn append_long(&mut self, n: i64) -> &mut SqlWriter {
        self.append(&n.to_string())
    }

    /// The text grew past `watch`: what Java's `StringBuilder` would hold of it, and whether it still could.
    #[cold]
    #[inline(never)]
    fn held(&mut self) {
        if self.over {
            // main's writer ended at the limit: nothing more is kept
            self.sql.truncate(self.capped);
            self.counted = self.counted.min(self.capped);
            return;
        }
        for c in self.sql[self.capped..].chars() {
            self.capped16 += c.len_utf16();
            self.wide |= c > '\u{ff}';
        }
        self.capped = self.sql.len();
        let most = if self.wide {
            self.most_utf16
        } else {
            self.most_latin1
        };
        if self.capped16 > most {
            self.over = true;
            self.watch = 0;
        } else if self.capped16 > self.most_utf16 {
            // a Latin-1 text longer than a UTF-16 builder holds: the next character above U+00FF ends it
            self.watch = self.capped;
        } else {
            // a byte more is a unit more at most
            self.watch = self.capped + (self.most_utf16 - self.capped16);
        }
    }

    /// Main's `java.lang.OutOfMemoryError` where its `StringBuilder` could hold no more: refused here, the text
    /// growing no further (a crash of main's as a proper error: rust/oracles/mir/listed-differences.tsv). Asked
    /// wherever the writer hands back a `Result` and at the renderer's `expr`, so that the walk ends with the text.
    pub fn within(&self) -> Result<(), Refusal> {
        if self.over {
            return Err(text_past_the_cap(
                if self.wide {
                    self.most_utf16
                } else {
                    self.most_latin1
                },
                self.wide,
            ));
        }
        Ok(())
    }

    /// A text of `chars` chars at the least is about to be written here (`what` says of what): refused, before any of
    /// it is written, where no Java `StringBuilder` holds as much -- the refusal [`SqlWriter::within`] would give
    /// once the text had grown there, main's `java.lang.OutOfMemoryError` at any heap.
    pub fn holds(&self, chars: u64, what: impl FnOnce() -> String) -> Result<(), Refusal> {
        if chars > self.most_latin1 as u64 {
            return Err(Refusal::out_of_memory(format!(
                "{} is longer than the {} chars a Java StringBuilder holds",
                what(),
                self.most_latin1
            )));
        }
        Ok(())
    }

    /// The text's bytes so far, and whether it is still all kept (the cap not met): a span's ends.
    pub fn span(&self) -> (usize, bool) {
        (self.sql.len(), !self.over)
    }

    /// The UTF-16 units written since `from` bytes (Java's chars of that span).
    pub fn units_since(&self, from: usize) -> usize {
        utf16_len(&self.sql[from..])
    }

    /// Writes `e` here, in `d`'s spelling, at `parent_prec` (Java's `writer.expr(e, parentPrec)`).
    pub fn expr<D: AnsiSqlRenderer>(
        &mut self,
        d: &D,
        e: &SqlExpr,
        parent_prec: i32,
    ) -> Result<&mut SqlWriter, Refusal> {
        self.within()?;
        d.expr(self, e, parent_prec)?;
        Ok(self)
    }

    /// Writes the expressions joined by `separator`, each at `parent_prec`.
    pub fn join_exprs<D: AnsiSqlRenderer>(
        &mut self,
        d: &D,
        es: &[SqlExpr],
        separator: &str,
        parent_prec: i32,
    ) -> Result<&mut SqlWriter, Refusal> {
        for (i, e) in es.iter().enumerate() {
            if i > 0 {
                self.append(separator);
            }
            self.within()?;
            d.expr(self, e, parent_prec)?;
        }
        Ok(self)
    }

    /// Writes the expressions, comma-separated.
    pub fn list<D: AnsiSqlRenderer>(&mut self, d: &D, es: &[SqlExpr]) -> Result<&mut SqlWriter, Refusal> {
        self.join_exprs(d, es, ", ", 0)
    }

    /// Writes `name(args...)`, the arguments comma-separated.
    pub fn function<D: AnsiSqlRenderer>(
        &mut self,
        d: &D,
        name: &str,
        args: &[SqlExpr],
    ) -> Result<&mut SqlWriter, Refusal> {
        self.append(name).append("(").list(d, args)?.append(")");
        Ok(self)
    }

    /// Writes each item as `each` writes it, joined by `separator`.
    pub fn join<T>(
        &mut self,
        items: &[T],
        separator: &str,
        mut each: impl FnMut(&mut SqlWriter, &T) -> Result<(), Refusal>,
    ) -> Result<&mut SqlWriter, Refusal> {
        for (i, item) in items.iter().enumerate() {
            if i > 0 {
                self.append(separator);
            }
            self.within()?;
            each(self, item)?;
        }
        Ok(self)
    }

    /// Writes `piece` here.
    pub fn piece(&mut self, piece: Piece<'_>) -> Result<&mut SqlWriter, Refusal> {
        self.within()?;
        piece(self)?;
        Ok(self)
    }

    /// Writes `piece` as an argument the database evaluates when it plans.
    pub fn planned(&mut self, piece: Piece<'_>) -> Result<&mut SqlWriter, Refusal> {
        self.within()?;
        self.planned += 1;
        let written = piece(self);
        self.planned -= 1;
        written?;
        Ok(self)
    }

    /// Whether the writer is inside an argument the database evaluates when it plans.
    pub fn in_planned(&self) -> bool {
        self.planned > 0
    }

    /// Writes a placeholder and records the parameter it binds, at this place in the statement.
    pub fn bind(&mut self, bind: Bind) -> &mut SqlWriter {
        self.bind_as("?", bind)
    }

    /// Writes `placeholder` as this parameter's place and records the bind (a target whose statement is not SQL).
    pub fn bind_as(&mut self, placeholder: &str, bind: Bind) -> &mut SqlWriter {
        self.append(placeholder);
        self.binds.push(bind);
        self
    }

    /// How many parameters are bound so far.
    pub fn bound(&self) -> usize {
        self.binds.len()
    }

    /// How many of the parameters bound so far are the plan's own, a key's cell not counted (Java's
    /// `boundParameters`, main's C checkpoint of 2026-11-12): the place, among them, the next one takes (MongoDb names
    /// its pipeline variable by it).
    pub fn bound_parameters(&self) -> usize {
        self.binds
            .iter()
            .filter(|b| !matches!(b.binding, Binding::Key { .. }))
            .count()
    }

    /// Whether a per-key region is being written (Java's `inRegion`): its text is copied once per key at run.
    pub fn in_region(&self) -> bool {
        !self.open.is_empty()
    }

    /// The text's length so far in UTF-16 units: Java's `sql.length()`.
    fn position(&mut self) -> usize {
        self.counted16 += utf16_len(&self.sql[self.counted..]);
        self.counted = self.sql.len();
        self.counted16
    }

    /// Writes `body` as a per-key region: text the runner writes once per key, `lead` before the first copy and
    /// `separator` between copies, `empty` in its place with no key (the statement refused when that is absent).
    pub fn region(
        &mut self,
        lead: &str,
        separator: &str,
        empty: Option<&str>,
        body: impl FnOnce(&mut SqlWriter) -> Result<(), Refusal>,
    ) -> Result<&mut SqlWriter, Refusal> {
        if !self.open.is_empty() {
            return Err(Refusal::illegal_state("a per-key region inside another per-key region"));
        }
        let start = self.position();
        self.open.push(OpenRegion {
            start,
            first_bind: self.binds.len(),
            counters: Vec::new(),
        });
        body(self)?;
        let r = self.open.pop().expect("the region pushed above");
        let end = self.position();
        let region = Region::new(
            r.start,
            end,
            lead.to_owned(),
            separator.to_owned(),
            empty.map(str::to_owned),
            r.first_bind,
            self.binds.len() - r.first_bind,
            r.counters,
        )?;
        self.regions.push(region);
        Ok(self)
    }

    /// The key's position in the probe, written here in each copy of the per-key region being written.
    pub fn counter(&mut self) -> Result<&mut SqlWriter, Refusal> {
        if self.open.is_empty() {
            return Err(Refusal::illegal_state(
                "a per-key name outside a per-key region: no key to name it by",
            ));
        }
        let at = self.position();
        self.open.last_mut().expect("checked above").counters.push(at);
        Ok(self)
    }

    /// A placeholder binding the probe row's `cell` of each copy's key; refused outside a per-key region.
    pub fn bind_key(&mut self, cell: i32) -> Result<&mut SqlWriter, Refusal> {
        self.bind_key_as("?", cell)
    }

    /// `bind_key` with the placeholder spelled in the target's own language.
    pub fn bind_key_as(&mut self, placeholder: &str, cell: i32) -> Result<&mut SqlWriter, Refusal> {
        if self.open.is_empty() {
            return Err(Refusal::illegal_state(
                "a key's cell outside a per-key region: no key to bind",
            ));
        }
        self.append(placeholder);
        self.binds.push(Bind {
            parameter: String::new(),
            binding: Binding::key(cell)?,
        });
        Ok(self)
    }

    /// The statement written, with its parameters in placeholder order.
    pub fn into_statement(self) -> Result<RenderedStatement, Refusal> {
        self.within()?;
        RenderedStatement::new(self.sql, self.binds, self.regions)
    }

    /// The text written, for a caller that takes SQL as text: refused when a parameter was bound or a region written.
    pub fn into_text(self) -> Result<String, Refusal> {
        self.within()?;
        if !self.regions.is_empty() {
            return Err(Refusal::illegal_state(
                "a statement with per-key regions was asked for as text: render it as a statement, which the runner \
                 writes once per key",
            ));
        }
        if !self.binds.is_empty() {
            return Err(Refusal::illegal_state(format!(
                "a statement with bound parameters {} was asked for as text: render it as a statement",
                list_text(&self.binds)
            )));
        }
        Ok(self.sql)
    }
}

#[cfg(test)]
mod cap_tests {
    //! THE WRITER'S CAP at limits small enough to write (the real ones are 1 GiB and 2 GiB of text a case; they are
    //! run whole by `tests/dialect_text_cap.rs`). The tiers are the JDK's: Latin-1 is every char up to U+00FF, held
    //! a byte each whatever its UTF-8 length here; one char above it makes the text two bytes a char; the count is
    //! in UTF-16 units, so a char outside the BMP is two.
    use super::*;

    fn writer(latin1: usize, utf16: usize) -> SqlWriter {
        SqlWriter {
            watch: utf16,
            most_latin1: latin1,
            most_utf16: utf16,
            ..SqlWriter::default()
        }
    }

    fn refused(w: &SqlWriter) -> Option<String> {
        w.within().err().map(|r| {
            assert_eq!(r.class, Refusal::OUT_OF_MEMORY);
            r.message
        })
    }

    #[test]
    fn a_latin1_text_is_held_to_the_latin1_limit_and_not_a_char_more() {
        for c in ["a", "\u{e9}", "\u{ff}"] {
            let mut w = writer(20, 10);
            for _ in 0..20 {
                w.append(c);
            }
            assert_eq!(refused(&w), None, "{c:?}: 20 chars of Latin-1 are held (main answers them)");
            assert_eq!(w.sql().chars().count(), 20);
            w.append(c);
            let m = refused(&w).expect("21 chars are one more than main's builder holds");
            assert!(m.contains("the 20 chars") && m.contains("Latin-1 alone"), "{m}");
        }
    }

    #[test]
    fn a_text_with_a_char_above_u00ff_is_held_to_the_utf16_limit() {
        // U+0100 is the first char the JDK's builder inflates for
        let mut w = writer(20, 10);
        w.append("\u{100}");
        for _ in 0..9 {
            w.append("a");
        }
        assert_eq!(refused(&w), None, "10 units are held");
        w.push('a');
        let m = refused(&w).expect("11 units");
        assert!(m.contains("the 10 chars") && m.contains("above U+00FF"), "{m}");
    }

    #[test]
    fn a_char_outside_the_bmp_counts_two_units() {
        let mut w = writer(20, 10);
        for _ in 0..5 {
            w.append("\u{1f600}");
        }
        assert_eq!(refused(&w), None, "5 surrogate pairs are 10 units: held");
        let mut w = writer(20, 10);
        for _ in 0..4 {
            w.append("\u{1f600}");
        }
        w.append("ab");
        assert_eq!(refused(&w), None);
        w.append("\u{1f600}");
        assert!(refused(&w).is_some(), "12 units");
    }

    #[test]
    fn a_wide_char_after_more_latin1_than_a_utf16_builder_holds_ends_the_text() {
        // main's builder inflates to two bytes a char at the first char above U+00FF: past the UTF-16 limit that
        // array cannot be made
        let mut w = writer(20, 10);
        for _ in 0..11 {
            w.append("\u{e9}");
        }
        assert_eq!(refused(&w), None, "11 chars of Latin-1");
        w.append("\u{100}");
        let m = refused(&w).expect("inflation of 12 chars");
        assert!(m.contains("the 10 chars"), "{m}");
        // and one that arrives in time is held with the rest
        let mut w = writer(20, 10);
        for _ in 0..9 {
            w.append("\u{ff}");
        }
        w.append("\u{100}");
        assert_eq!(refused(&w), None, "10 units, one of them wide");
    }

    #[test]
    fn a_refused_text_grows_no_further_and_its_positions_stay_inside_it() {
        let mut w = writer(20, 10);
        for _ in 0..40 {
            w.append("abc");
        }
        assert!(refused(&w).is_some());
        assert!(w.sql().len() <= 23, "the text is kept no longer: {} bytes", w.sql().len());
        let _ = w.position();
    }

    #[test]
    fn one_long_write_is_counted_like_many_short_ones() {
        let mut w = writer(20, 10);
        w.append(&"a".repeat(20));
        assert_eq!(refused(&w), None);
        let mut w = writer(20, 10);
        w.append(&"a".repeat(21));
        assert!(refused(&w).is_some());
        let mut w = writer(20, 10);
        w.append(&format!("{}\u{100}", "a".repeat(10)));
        assert!(refused(&w).is_some(), "11 units with a wide char");
    }
}
