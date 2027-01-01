// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The lexer (core/'s `com.legend.lexer`, ported: `Lexer`, `TokenStream`, `TokenType`), over a text's UTF-16 units
//! as Java's indexes a `String` (docs/rust-port/PHASE2.md §3): every offset is a `char` index, every span column a
//! count of them, an error column a count of code points. The scan rules are Java's line for line, its quirks
//! included -- the bounds of a range scan (`lexRange`), the one lookahead that reads past them (`}#` in a braced TDS
//! literal), the JDK's `Character` predicates where Java calls them (`lite_javacompat::character`, the JDK's table).
//! Held to Java's every token stream by `front_lexer_differential_test`.

use lite_javacompat::character::{is_digit, is_letter_or_digit, is_whitespace};
use std::cell::{Cell, OnceCell};
use std::rc::Rc;

macro_rules! token_types {
    ($($name:ident),* $(,)?) => {
        /// A token's classification, in Java's `TokenType` order (an ordinal is Java's ordinal).
        #[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
        #[repr(u16)]
        #[allow(non_camel_case_types, clippy::upper_case_acronyms)]
        pub enum TokenType { $($name),* }

        impl TokenType {
            /// Every type, by ordinal.
            pub const ALL: &'static [TokenType] = &[$(TokenType::$name),*];

            /// Every type, by ordinal, under a name no type has (the variant `ALL` hides the constant above).
            pub const BY_ORDINAL: &'static [TokenType] = &[$(TokenType::$name),*];

            /// Java's name for the type.
            pub fn name(self) -> &'static str {
                match self { $(TokenType::$name => stringify!($name)),* }
            }
        }
    };
}

token_types! {
    STRING, BOOLEAN, TRUE, FALSE, INTEGER, FLOAT, DECIMAL, DATE, STRICTTIME, LATEST_DATE, QUOTED_STRING, DOC_STRING,
    AND, OR, NOT, COMMA, EQUAL, TEST_EQUAL, TEST_NOT_EQUAL, ARROW, BRACE_OPEN, BRACE_CLOSE, BRACKET_OPEN,
    BRACKET_CLOSE, PAREN_OPEN, PAREN_CLOSE, COLON, DOT, DOLLAR, DOT_DOT, SEMI_COLON, NEW_SYMBOL, PIPE, TILDE, SUBSET,
    QUESTION, AT, PLUS, STAR, MINUS, DIVIDE, LESS_THAN, LESS_OR_EQUAL, GREATER_THAN, GREATER_OR_EQUAL, NOT_EQUAL,
    PATH_SEPARATOR, ALL, LET, ALL_VERSIONS, ALL_VERSIONS_IN_RANGE, IMPORT, CLASS, ASSOCIATION, PROFILE, ENUM,
    FUNCTION, EXTENDS, STEREOTYPES, TAGS, NATIVE, AS, MAPPING, INCLUDE, MAPPING_TESTABLE_SUITES, MAPPING_TESTS_QUERY,
    SERVICE, SERVICE_PATTERN, SERVICE_OWNERS, SERVICE_DOCUMENTATION, SERVICE_AUTO_ACTIVATE_UPDATES, SERVICE_EXEC,
    SERVICE_SINGLE, SERVICE_MAPPING, SERVICE_RUNTIME, RUNTIME, SINGLE_CONNECTION_RUNTIME, MAPPINGS, CONNECTIONS,
    CONNECTION, DATABASE, TABLE, SCHEMA, VIEW, FILTER, MULTIGRAIN_FILTER, JOIN, FILTER_CMD, DISTINCT_CMD,
    GROUP_BY_CMD, MAIN_TABLE_CMD, PRIMARY_KEY_CMD, SRC_CMD, TARGET, PRIMARY_KEY, NOT_NULL, IS_NULL, IS_NOT_NULL,
    RELATIONAL_AND, RELATIONAL_OR, RELATIONAL, PURE_MAPPING, ASSOCIATION_MAPPING, ENUMERATION_MAPPING, OTHERWISE,
    INLINE, RELATIONAL_DATABASE_CONNECTION, STORE, TYPE, RELATIONAL_DATASOURCE_SPEC, RELATIONAL_AUTH_STRATEGY, H2,
    ISLAND_OPEN, ISLAND_START, ISLAND_HASH, ISLAND_CONTENT, INVALID, ISLAND_END, ISLAND_BRACE_OPEN,
    ISLAND_BRACE_CLOSE, TDS_LITERAL, PATH_LITERAL, VALID_STRING, EOF,
}

use TokenType as T;

/// The longest word the lexer knows by name (a keyword, a tilde command): a longer identifier is none of them.
const WORD: usize = 32;

/// A table of words, as a function over the word's ASCII bytes (a match on byte strings compiles to a decision on
/// the length and then the bytes: no decoded `String`, no comparison with every word in turn) and, for the tests,
/// the list of them.
macro_rules! words {
    ($(#[$doc:meta])* fn $name:ident, $all:ident: $($text:literal => $ty:ident),* $(,)?) => {
        $(#[$doc])*
        fn $name(text: &[u8]) -> Option<TokenType> {
            Some(match text {
                $($text => T::$ty,)*
                _ => return None,
            })
        }

        #[allow(dead_code)]
        const $all: &[&[u8]] = &[$($text),*];
    };
}

/// By an identifier's first byte, the lengths of the words that start with it (bit `n`: a word of `n` bytes) -- the
/// keywords and the heads of the multi-word tokens (`PRIMARY KEY`, `NOT NULL`, `is [not] null`): an identifier of no
/// such first byte and length is a plain one, with no copy and no lookup. Nearly every identifier of a text is.
const WORD_SHAPES: [u32; 128] = {
    let mut shapes = [0u32; 128];
    let mut i = 0;
    while i < KEYWORDS.len() {
        let word = KEYWORDS[i];
        shapes[word[0] as usize] |= 1 << word.len();
        i += 1;
    }
    shapes[b'P' as usize] |= 1 << "PRIMARY".len();
    shapes[b'N' as usize] |= 1 << "NOT".len();
    shapes[b'i' as usize] |= 1 << "is".len();
    shapes
};

words! {
    /// The keywords: Java's `KEYWORDS` map, an identifier that is one of these lexes to its type.
    fn keyword, KEYWORDS:
    b"all" => ALL,
    b"let" => LET,
    b"allVersions" => ALL_VERSIONS,
    b"allVersionsInRange" => ALL_VERSIONS_IN_RANGE,
    b"import" => IMPORT,
    b"Class" => CLASS,
    b"Association" => ASSOCIATION,
    b"Profile" => PROFILE,
    b"Enum" => ENUM,
    b"function" => FUNCTION,
    b"extends" => EXTENDS,
    b"stereotypes" => STEREOTYPES,
    b"tags" => TAGS,
    b"native" => NATIVE,
    b"as" => AS,
    b"true" => TRUE,
    b"false" => FALSE,
    b"Mapping" => MAPPING,
    b"include" => INCLUDE,
    b"testSuites" => MAPPING_TESTABLE_SUITES,
    b"query" => MAPPING_TESTS_QUERY,
    b"Service" => SERVICE,
    b"pattern" => SERVICE_PATTERN,
    b"owners" => SERVICE_OWNERS,
    b"documentation" => SERVICE_DOCUMENTATION,
    b"autoActivateUpdates" => SERVICE_AUTO_ACTIVATE_UPDATES,
    b"execution" => SERVICE_EXEC,
    b"Single" => SERVICE_SINGLE,
    b"mapping" => SERVICE_MAPPING,
    b"runtime" => SERVICE_RUNTIME,
    b"Runtime" => RUNTIME,
    b"SingleConnectionRuntime" => SINGLE_CONNECTION_RUNTIME,
    b"mappings" => MAPPINGS,
    b"connections" => CONNECTIONS,
    b"connection" => CONNECTION,
    b"Database" => DATABASE,
    b"Table" => TABLE,
    b"Schema" => SCHEMA,
    b"View" => VIEW,
    b"Filter" => FILTER,
    b"MultiGrainFilter" => MULTIGRAIN_FILTER,
    b"Join" => JOIN,
    b"and" => RELATIONAL_AND,
    b"or" => RELATIONAL_OR,
    b"Relational" => RELATIONAL,
    b"Pure" => PURE_MAPPING,
    b"AssociationMapping" => ASSOCIATION_MAPPING,
    b"EnumerationMapping" => ENUMERATION_MAPPING,
    b"Otherwise" => OTHERWISE,
    b"Inline" => INLINE,
    b"RelationalDatabaseConnection" => RELATIONAL_DATABASE_CONNECTION,
    b"store" => STORE,
    b"type" => TYPE,
    b"specification" => RELATIONAL_DATASOURCE_SPEC,
    b"auth" => RELATIONAL_AUTH_STRATEGY,
    b"H2" => H2,
}

words! {
    /// Java's `TILDE_COMMANDS`.
    fn tilde_command, TILDE_COMMANDS:
    b"~filter" => FILTER_CMD,
    b"~distinct" => DISTINCT_CMD,
    b"~groupBy" => GROUP_BY_CMD,
    b"~mainTable" => MAIN_TABLE_CMD,
    b"~primaryKey" => PRIMARY_KEY_CMD,
    b"~src" => SRC_CMD,
}

/// The section kinds whose content the lexer understands (Java's `LEXABLE_SECTIONS`); any other kind is an opaque
/// DSL its content raw-skips to the next header.
pub const LEXABLE_SECTIONS: &[&str] = &[
    "Pure",
    "Mapping",
    "Relational",
    "Connection",
    "Runtime",
    "Data",
    "Service",
    "DataSpace",
    "Persistence",
    "Snowflake",
    "ExternalFormat",
    "FileGeneration",
    "MemSql",
    "BigQuery",
    "HostedService",
    "FunctionJar",
    "Text",
    "GenerationSpecification",
    "DataQualityValidation",
    "ServiceStore",
    "MongoDB",
    "Deephaven",
    "Elasticsearch",
    "QueryPostProcessor",
    // main e1ec68ff6f (`Lexer.java:352`, 24 -> 26): main lexes both sections' content. The walk REFUSES the two
    // sections under the swap (rulings 71; model_parser.rs, `registered`); the lexer follows main all the same, so a
    // header inside their content, the token door and the engine dialect's refusal read the text as main does
    "Lakehouse",
    "DataProduct",
];

/// Every `###Section` header the lexer saw (Java's `TokenStream.SectionHeader`): its name, where the name starts,
/// where its content begins, and the non-comment residue after the name on the header line, if any (with its
/// 1-based line and column, counted in UTF-16 units; `-1` without one).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SectionHeader {
    pub name: Vec<u16>,
    pub name_offset: usize,
    pub content_start_offset: usize,
    pub residue_token: Option<Vec<u16>>,
    pub residue_line: i32,
    pub residue_col: i32,
}

/// A section whose content the lexer raw-skipped as opaque (Java's `TokenStream.SkippedSection`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SkippedSection {
    pub name: Vec<u16>,
    pub name_offset: usize,
    pub start_offset: usize,
    pub end_offset: usize,
}

/// One token: its type and its `[start, end)` offsets into the source. Twelve bytes: the offsets are held as `u32`
/// (a Java `String` indexes with an `int`; [`tokenize_range`] and [`Token::new`] refuse a longer source), where two
/// `usize` made a token twenty-four -- 1.54 times the bytes Java's lexer allocates for a large text.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Token {
    pub ty: TokenType,
    start: u32,
    end: u32,
}

impl Token {
    /// A token of `[start, end)`. Panics when an offset is past `u32::MAX` (no text Java can hold is that long).
    pub fn new(ty: TokenType, start: usize, end: usize) -> Token {
        let narrow = |offset: usize| u32::try_from(offset).expect("a token offset within u32");
        Token {
            ty,
            start: narrow(start),
            end: narrow(end),
        }
    }

    pub fn start(&self) -> usize {
        self.start as usize
    }

    pub fn end(&self) -> usize {
        self.end as usize
    }
}

/// The lexer's result (Java's `TokenStream`): the tokens over a borrowed source, the section headers and skipped
/// sections, and the positions -- the line index and each token's span, built once on first use, as Java's are.
#[derive(Debug)]
pub struct TokenStream<'a> {
    source: &'a [u16],
    /// The lexed tokens, shared by every slice of the stream, and this stream's window `[lo, hi)` of them (a whole
    /// stream's: all). A slice copied its tokens and both section lists, name by name, for every expression body a
    /// model text's elements hand to the expression parser.
    all: Rc<Vec<Token>>,
    lo: usize,
    hi: usize,
    pub section_headers: Rc<Vec<SectionHeader>>,
    pub skipped_sections: Rc<Vec<SkippedSection>>,
    /// Where this stream's input ends, one past its last character, trailing blanks and line breaks counted: a whole
    /// text's length, a range's end. `None` for a window that stops short of its stream's last token, whose end is no
    /// end of the input (the user's ruling 18 of 2026-11-09, docs/rust-port/PHASE2.md section 6).
    input_end: Option<usize>,
    /// How many lines above its place every position of this stream is reported (Java's `linesUp`, main at
    /// `e1ec68ff6f`): 0 but for a range upstream reads from a line above the one its text starts on -- an
    /// aggregate's lambda, read from the line of its `~modelOperation` ([`TokenStream::lex_range_up`]). Lines only:
    /// a column is the source's own.
    lines_up: usize,
    line_index: OnceCell<Rc<LineIndex>>,
    /// The line the last [`TokenStream::line_of`] answered (0-based): a position's line and column are asked as a
    /// pair, and a parse asks them in the text's order, so the next ask is most often of the same line.
    last_line: Cell<usize>,
    positions: OnceCell<Vec<[u32; 4]>>,
}

/// A source's line index (Java's `lineStarts`), with what a column needs beside it: built in one pass over the source,
/// once, and shared by every slice and range of the stream.
#[derive(Debug)]
struct LineIndex {
    /// The offset at which each line starts.
    starts: Vec<usize>,
    /// The offset of every surrogate PAIR's high unit (a high surrogate with a low one right after it), ascending:
    /// what [`code_point_count`] counts once. Empty for a text of the basic plane, which is nearly every text.
    pairs: Vec<usize>,
}

impl LineIndex {
    fn of(source: &[u16]) -> LineIndex {
        let mut starts = vec![0];
        let mut pairs = Vec::new();
        let mut unit = |i: usize, c: u16| {
            if c == u16::from(b'\n') {
                starts.push(i + 1);
            } else if is_high_surrogate(c) && source.get(i + 1).is_some_and(|&d| is_low_surrogate(d)) {
                pairs.push(i);
            }
        };
        // eight units at a time: most hold neither a line break nor a surrogate, and are passed over in one
        // comparison of the eight (a unit-by-unit scan was 5-8% of a model text's parse, stage G5's profile)
        let mut at = 0;
        let (chunks, rest) = source.as_chunks::<8>();
        for chunk in chunks {
            let any = chunk
                .iter()
                .fold(false, |any, &c| any | (c == u16::from(b'\n')) | (c & 0xF800 == 0xD800));
            if any {
                for (k, &c) in chunk.iter().enumerate() {
                    unit(at + k, c);
                }
            }
            at += 8;
        }
        for (k, &c) in rest.iter().enumerate() {
            unit(at + k, c);
        }
        LineIndex { starts, pairs }
    }

    /// [`code_point_count`]`(source, begin, end)` without the scan: the units, less one for every pair that lies
    /// whole in `[begin, end)` (a pair `end` cuts counts its high unit alone there, as a scan that stops at `end`
    /// does; a pair is always a high unit and the low one after it, wherever a scan starts).
    fn code_point_count(&self, begin: usize, end: usize) -> usize {
        if self.pairs.is_empty() {
            return end - begin;
        }
        let from = self.pairs.partition_point(|&p| p < begin);
        let to = self.pairs.partition_point(|&p| p + 1 < end);
        (end - begin) - to.saturating_sub(from)
    }
}

impl<'a> TokenStream<'a> {
    /// The source the offsets index.
    pub fn source(&self) -> &'a [u16] {
        self.source
    }

    /// Where this stream's input ends, if it runs to the end of one (see the field).
    pub fn input_end(&self) -> Option<usize> {
        self.input_end
    }

    pub fn count(&self) -> usize {
        self.hi - self.lo
    }

    pub fn tokens(&self) -> &[Token] {
        &self.all[self.lo..self.hi]
    }

    pub fn ty(&self, i: usize) -> TokenType {
        self.tokens()[i].ty
    }

    pub fn start(&self, i: usize) -> usize {
        self.tokens()[i].start()
    }

    pub fn end(&self, i: usize) -> usize {
        self.tokens()[i].end()
    }

    /// The token's verbatim text, as UTF-16 units.
    pub fn text(&self, i: usize) -> &'a [u16] {
        let t = self.tokens()[i];
        &self.source[t.start()..t.end()]
    }

    /// Offsets at which each line starts (Java's `lineStarts`): over the whole source, whatever range was lexed.
    fn line_starts(&self) -> &[usize] {
        &self.shared_line_index().starts
    }

    /// The line index, built once and shared by every slice of this stream (Java's slices share the parent's).
    fn shared_line_index(&self) -> &Rc<LineIndex> {
        self.line_index.get_or_init(|| Rc::new(LineIndex::of(self.source)))
    }

    /// 1-based line of a source offset (Java's `lineOf`: a binary search over the line index), reported
    /// [`TokenStream::lines_up`] lines above its place.
    pub fn line_of(&self, offset: usize) -> usize {
        self.line_index_of(offset) + 1 - self.lines_up
    }

    /// The lines every position is reported above its place (Java's `linesUp`).
    pub fn lines_up(&self) -> usize {
        self.lines_up
    }

    /// Which line of the source holds `offset`, the first being 0 (Java's `lineIndex`).
    fn line_index_of(&self, offset: usize) -> usize {
        let ls = self.line_starts();
        // the line last answered, when the offset is on it still: the search's own answer, without the search
        let last = self.last_line.get();
        if ls[last] <= offset && ls.get(last + 1).is_none_or(|&next| offset < next) {
            return last;
        }
        let (mut lo, mut hi) = (0usize, ls.len() - 1);
        while lo < hi {
            let mid = (lo + hi + 1) >> 1;
            if ls[mid] <= offset {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        self.last_line.set(lo);
        lo
    }

    /// 1-based column of a source offset in CODE POINTS (Java's `columnOf`: `codePointCount(lineStart, offset) + 1`,
    /// a surrogate pair one column, a lone surrogate one each) -- the column an error names.
    pub fn column_of(&self, offset: usize) -> usize {
        let line_start = self.line_starts()[self.line_index_of(offset)];
        if offset > self.source.len() {
            // no offset of a text: the scan itself answers (it stops the parse, as it always has)
            return code_point_count(self.source, line_start, offset) + 1;
        }
        // not a scan from the line's start at every ask: a text of one long line asked the column of each of its
        // tokens made the parse quadratic (25% of the large model texts' parse, stage G5's profile)
        self.shared_line_index().code_point_count(line_start, offset) + 1
    }

    /// Each token's start line, start column, end line and end column (Java's `tokenPositions`): 1-based, columns
    /// in UTF-16 units, the end column inclusive (the last character's, an empty token's its start's).
    fn positions(&self) -> &[[u32; 4]] {
        self.positions.get_or_init(|| {
            let ls = self.line_starts();
            let tokens = self.tokens();
            let n = tokens.len();
            let mut out = Vec::with_capacity(n);
            let mut line = if n > 0 {
                self.line_index_of(tokens[0].start())
            } else {
                0
            };
            let up = self.lines_up;
            for t in tokens {
                let (s, end) = (t.start(), t.end());
                while line + 1 < ls.len() && ls[line + 1] <= s {
                    line += 1;
                }
                let sl = line + 1 - up;
                let sc = s - ls[line] + 1;
                // Java: Math.max(s, ends[i] - 1), in ints (an end of 0 gives -1, below any start)
                let e = if end == 0 { s } else { s.max(end - 1) };
                let mut eline = line;
                while eline + 1 < ls.len() && ls[eline + 1] <= e {
                    eline += 1;
                }
                // a line, a column: at most the source's length and one, which is within u32 (`tokenize_range`)
                out.push([
                    sl as u32,
                    sc as u32,
                    (eline + 1 - up) as u32,
                    (e - ls[eline] + 1) as u32,
                ]);
            }
            out
        })
    }

    pub fn start_line(&self, i: usize) -> usize {
        self.positions()[i][0] as usize
    }

    pub fn start_column(&self, i: usize) -> usize {
        self.positions()[i][1] as usize
    }

    pub fn end_line(&self, i: usize) -> usize {
        self.positions()[i][2] as usize
    }

    pub fn end_column(&self, i: usize) -> usize {
        self.positions()[i][3] as usize
    }

    /// The tokens `[from, to)` of this stream as a stream of their own (Java's `slice`): a window over the same file,
    /// its offsets the source's, its section headers and skipped sections the file's, its line index this stream's.
    pub fn slice(&self, from: usize, to: usize) -> TokenStream<'a> {
        assert!(
            from <= to && to <= self.count(),
            "slice({from}, {to}) out of bounds for count={}",
            self.count()
        );
        let line_index = OnceCell::new();
        let _ = line_index.set(Rc::clone(self.shared_line_index()));
        TokenStream {
            source: self.source,
            all: Rc::clone(&self.all),
            lo: self.lo + from,
            hi: self.lo + to,
            section_headers: Rc::clone(&self.section_headers),
            skipped_sections: Rc::clone(&self.skipped_sections),
            input_end: if to == self.count() { self.input_end } else { None },
            lines_up: self.lines_up,
            line_index,
            last_line: Cell::new(0),
            positions: OnceCell::new(),
        }
    }

    /// A stream over tokens its caller lexed (the shim's: main's Java `TokenStream`, whole or a `slice` of a file's,
    /// handed to `SpecParser`'s token entries): the tokens as given, over the whole source their offsets index. It
    /// carries no section header and no skipped section (an expression's parse reads neither), and it is a WINDOW
    /// ([`TokenStream::input_end`] is `None`): Java's stream does not say whether it runs to the end of its input, and
    /// an error past a window's last token is placed where Java's own cursor places it, at that token's end.
    ///
    /// `lines_up` is Java's `linesUp` of the stream (main at `e1ec68ff6f`: a range lexed with a line shift, an
    /// aggregate's lambda), which the caller holds to the line its first token stands on: no line is reported above
    /// the first.
    pub fn of_tokens(source: &'a [u16], tokens: Vec<Token>, lines_up: usize) -> TokenStream<'a> {
        assert!(
            source.len() < u32::MAX as usize,
            "a source of u32::MAX UTF-16 units or more: longer than any Java String"
        );
        TokenStream {
            source,
            lo: 0,
            hi: tokens.len(),
            all: Rc::new(tokens),
            section_headers: Rc::new(Vec::new()),
            skipped_sections: Rc::new(Vec::new()),
            input_end: None,
            lines_up,
            line_index: OnceCell::new(),
            last_line: Cell::new(0),
            positions: OnceCell::new(),
        }
    }

    /// The 1-based line on which the enclosing `###name` section's content begins, or `-1` when `offset` precedes
    /// every header of that name (Java's `sectionContentLine`).
    pub fn section_content_line(&self, name: &str, offset: usize) -> i64 {
        let mut best: Option<usize> = None;
        for h in self.section_headers.iter() {
            if crate::ustr::eq(&h.name, name) && h.name_offset < offset {
                best = Some(h.content_start_offset);
            }
        }
        best.map_or(-1, |b| self.line_of(b) as i64)
    }

    /// The characters `[from, to)` of this stream's source lexed again in normal mode (Java's `lexRange`): an
    /// island's content, its offsets the source's own, its line index this stream's, shared.
    pub fn lex_range(&self, from: usize, to: usize) -> Result<TokenStream<'a>, String> {
        self.lex_range_up(from, to, 0)
    }

    /// [`TokenStream::lex_range`] with every position reported `lines_up` lines above its place, on top of this
    /// stream's own shift (Java's `lexRange(from, to, linesUp)`, main at `e1ec68ff6f`): a range upstream reads from a
    /// line above the one its text starts on. The caller's shift is at most the lines between that line and the
    /// range's own, so no line is reported above the first.
    pub fn lex_range_up(&self, from: usize, to: usize, lines_up: usize) -> Result<TokenStream<'a>, String> {
        if to > self.source.len() || from > to {
            return Err(format!("lexRange({from}, {to}) outside the source"));
        }
        let mut s = tokenize_range(self.source, from, to);
        s.lines_up = self.lines_up + lines_up;
        let _ = s.line_index.set(Rc::clone(self.shared_line_index()));
        Ok(s)
    }
}

/// Java's `String.codePointCount(begin, end)`: a high surrogate followed by a low one counts once.
pub fn code_point_count(s: &[u16], begin: usize, end: usize) -> usize {
    let mut n = 0;
    let mut i = begin;
    while i < end {
        if is_high_surrogate(s[i]) && i + 1 < end && is_low_surrogate(s[i + 1]) {
            i += 2;
        } else {
            i += 1;
        }
        n += 1;
    }
    n
}

fn is_high_surrogate(c: u16) -> bool {
    (0xD800..=0xDBFF).contains(&c)
}

fn is_low_surrogate(c: u16) -> bool {
    (0xDC00..=0xDFFF).contains(&c)
}

/// Lex a whole source (Java's `Lexer.tokenize`).
pub fn tokenize(source: &[u16]) -> TokenStream<'_> {
    tokenize_range(source, 0, source.len())
}

/// Lex `source`'s characters `[from, to)` only, every offset the source's own (Java's `Lexer.tokenizeRange`).
pub fn tokenize_range(source: &[u16], from: usize, to: usize) -> TokenStream<'_> {
    // a token holds its offsets as u32, and a line or a column is at most the length and one
    assert!(
        source.len() < u32::MAX as usize,
        "a source of u32::MAX UTF-16 units or more: longer than any Java String"
    );
    let mut lexer = Lexer {
        source,
        length: to,
        pos: from,
        island_depth: 0,
        tokens: Vec::with_capacity(((to - from) / 3).max(16)),
        section_headers: Vec::new(),
        skipped_sections: Vec::new(),
    };
    lexer.run();
    TokenStream {
        source,
        lo: 0,
        hi: lexer.tokens.len(),
        all: Rc::new(lexer.tokens),
        section_headers: Rc::new(lexer.section_headers),
        skipped_sections: Rc::new(lexer.skipped_sections),
        input_end: Some(to),
        lines_up: 0,
        line_index: OnceCell::new(),
        last_line: Cell::new(0),
        positions: OnceCell::new(),
    }
}

struct Lexer<'a> {
    source: &'a [u16],
    /// The scan's end (Java's `length`): the source's length, or a range's end.
    length: usize,
    pos: usize,
    island_depth: i32,
    tokens: Vec<Token>,
    section_headers: Vec<SectionHeader>,
    skipped_sections: Vec<SkippedSection>,
}

fn is_ident_start(c: u16) -> bool {
    matches!(c, 0x41..=0x5A | 0x61..=0x7A | 0x5F | 0x30..=0x39)
}

/// How many units at the head of `units` are none of `a`, `b` and `c`: eight at a time (one test a chunk: a string,
/// a comment or an island's content is mostly plain runs), then the unit.
#[inline(always)]
fn plain_run(units: &[u16], a: u16, b: u16, c: u16) -> usize {
    let mut at = 0;
    for chunk in units.as_chunks::<8>().0 {
        if chunk.iter().fold(false, |any, &x| any | (x == a) | (x == b) | (x == c)) {
            break;
        }
        at += 8;
    }
    at + units[at..].iter().take_while(|&&x| x != a && x != b && x != c).count()
}

fn is_ident_part(c: u16) -> bool {
    matches!(c, 0x41..=0x5A | 0x61..=0x7A | 0x30..=0x39 | 0x5F | 0x24)
}

const fn u(c: char) -> u16 {
    c as u16
}

impl<'a> Lexer<'a> {
    fn at(&self, i: usize) -> u16 {
        self.source[i]
    }

    /// Java's `source.startsWith(prefix, offset)`, over the WHOLE source (not the range's bound).
    fn starts_with(&self, offset: usize, prefix: &str) -> bool {
        // unit by unit, no copy of the prefix (a `{` asks this of `{target}`, a `%` of `latest`, a TDS scan of `}#`
        // at every unit)
        for (at, unit) in (offset..).zip(prefix.encode_utf16()) {
            if self.source.get(at) != Some(&unit) {
                return false;
            }
        }
        true
    }

    /// The units `[from, to)` -- an identifier's or a tilde word's, ASCII by the scan that found them -- as bytes in
    /// `buf`, for the word tables; `None` when longer than any word they hold. No `String` is decoded: the lexer
    /// decoded one for every identifier of a text (14% of a large text's lex, stage G5's profile).
    fn word<'b>(&self, from: usize, to: usize, buf: &'b mut [u8; WORD]) -> Option<&'b [u8]> {
        let units = &self.source[from..to];
        if units.len() > WORD {
            return None;
        }
        for (b, &c) in buf.iter_mut().zip(units) {
            *b = c as u8;
        }
        Some(&buf[..units.len()])
    }

    fn run(&mut self) {
        while self.pos < self.length {
            if self.island_depth > 0 {
                self.scan_island_token();
            } else {
                self.scan_normal_token();
            }
        }
    }

    fn emit(&mut self, ty: TokenType, start: usize, end: usize) {
        // within u32: `tokenize_range` refused a longer source
        self.tokens.push(Token {
            ty,
            start: start as u32,
            end: end as u32,
        });
    }

    fn scan_normal_token(&mut self) {
        let c = self.at(self.pos);
        if c == u(' ') || c == u('\t') || c == u('\r') || c == u('\n') {
            self.skip_whitespace();
            return;
        }
        // a letter or an underscore: most tokens, so asked before Java's chain of rarer tests below, none of which
        // such a unit passes (a digit is not asked here: it is a number before it is an identifier's start)
        if matches!(c, 0x41..=0x5A | 0x61..=0x7A | 0x5F) {
            self.scan_identifier_or_keyword();
            return;
        }
        if c == u('/') {
            if self.pos + 1 < self.length {
                let c2 = self.at(self.pos + 1);
                if c2 == u('/') {
                    self.skip_line_comment();
                    return;
                }
                if c2 == u('*') {
                    self.skip_block_comment();
                    return;
                }
            }
            self.emit(T::DIVIDE, self.pos, self.pos + 1);
            self.pos += 1;
            return;
        }
        if c == u('#') && self.at_section_boundary(self.pos) {
            self.skip_section_header();
            return;
        }
        if c == u('\'') {
            self.scan_string_literal();
            return;
        }
        if c == u('"') {
            self.scan_quoted_string();
            return;
        }
        if c == u('%') {
            self.scan_percent();
            return;
        }
        if c == u('#') {
            self.scan_hash();
            return;
        }
        if c == u('~') {
            self.scan_tilde();
            return;
        }
        if c == u('-') {
            self.scan_minus_or_arrow();
            return;
        }
        if (u('0')..=u('9')).contains(&c) {
            self.scan_numeric_literal();
            return;
        }
        if is_ident_start(c) {
            self.scan_identifier_or_keyword();
            return;
        }
        if c == u('?') && self.pos + 1 < self.length && self.at(self.pos + 1) == u('[') {
            self.scan_file_name();
            return;
        }
        if self.scan_multi_char_punct(c) {
            return;
        }
        self.scan_single_char_punct(c);
    }

    /// A LINE-ANCHORED `###` at `p` (Java's `atSectionBoundary`): `p == 0` is the source's start, not a range's.
    fn at_section_boundary(&self, p: usize) -> bool {
        p + 2 < self.length
            && self.at(p) == u('#')
            && self.at(p + 1) == u('#')
            && self.at(p + 2) == u('#')
            && (p == 0 || self.at(p - 1) == u('\n'))
    }

    fn skip_whitespace(&mut self) {
        while self.pos < self.length {
            let c = self.at(self.pos);
            if c == u(' ') || c == u('\t') || c == u('\r') || c == u('\n') {
                self.pos += 1;
            } else {
                break;
            }
        }
    }

    fn skip_line_comment(&mut self) {
        self.pos += 2;
        self.pos += plain_run(&self.source[self.pos..self.length], 0x0A, 0x0A, 0x0A);
        if self.pos < self.length {
            self.pos += 1;
        }
    }

    fn skip_block_comment(&mut self) {
        let start = self.pos;
        self.pos += 2;
        while self.pos < self.length {
            if self.at_section_boundary(self.pos) {
                self.emit(T::INVALID, start, self.pos);
                return;
            }
            if self.at(self.pos) == u('*') && self.pos + 1 < self.length && self.at(self.pos + 1) == u('/') {
                self.pos += 2;
                return;
            }
            self.pos += 1;
        }
        self.emit(T::INVALID, start, self.pos);
    }

    fn skip_section_header(&mut self) {
        let name_start = self.pos + 3;
        let mut name_end = name_start;
        while name_end < self.length && is_letter_or_digit(self.at(name_end)) {
            name_end += 1;
        }
        let kind: Vec<u16> = self.source[name_start..name_end].to_vec();
        while self.pos < self.length && self.at(self.pos) != u('\n') {
            self.pos += 1;
        }
        if self.pos < self.length {
            self.pos += 1;
        }
        // HEADER-LINE RESIDUE (Java: source.indexOf('\n', nameEnd) over the whole source, clamped to the scan's end)
        let mut residue = None;
        let mut r_line = -1;
        let mut r_col = -1;
        let mut line_end = self.source[name_end.min(self.source.len())..]
            .iter()
            .position(|&c| c == u('\n'))
            .map(|p| name_end + p)
            .unwrap_or(usize::MAX);
        if line_end != usize::MAX && line_end > self.length {
            line_end = self.length;
        }
        if line_end == usize::MAX {
            line_end = self.length;
        }
        let mut r = name_end;
        while r < line_end && (self.at(r) == u(' ') || self.at(r) == u('\t') || self.at(r) == u('\r')) {
            r += 1;
        }
        let comment = r + 1 < line_end && self.at(r) == u('/') && self.at(r + 1) == u('/');
        if r < line_end && !comment {
            let mut we = r;
            while we < line_end && !is_whitespace(self.at(we)) {
                we += 1;
            }
            residue = Some(self.source[r..we].to_vec());
            r_line = 1;
            r_col = 1;
            for k in 0..r {
                if self.at(k) == u('\n') {
                    r_line += 1;
                    r_col = 1;
                } else {
                    r_col += 1;
                }
            }
        }
        self.section_headers.push(SectionHeader {
            name: kind.clone(),
            name_offset: name_start,
            content_start_offset: self.pos,
            residue_token: residue,
            residue_line: r_line,
            residue_col: r_col,
        });
        if !kind.is_empty() && !LEXABLE_SECTIONS.iter().any(|name| crate::ustr::eq(&kind, name)) {
            let skip_start = self.pos;
            while self.pos < self.length {
                if self.at(self.pos) == u('#')
                    && self.pos + 3 <= self.length
                    && self.starts_with(self.pos, "###")
                    && (self.pos == 0 || self.at(self.pos - 1) == u('\n'))
                {
                    break;
                }
                self.pos += 1;
            }
            self.skipped_sections.push(SkippedSection {
                name: kind,
                name_offset: name_start,
                start_offset: skip_start,
                end_offset: self.pos,
            });
        }
    }

    fn skip_whitespace_only(&mut self) {
        self.skip_whitespace();
    }

    fn scan_string_literal(&mut self) {
        let start = self.pos;
        if self.pos + 2 < self.length && self.at(self.pos + 1) == u('\'') && self.at(self.pos + 2) == u('\'') {
            self.pos += 3;
            // a section's header ends it (Java's loop asks `atSectionBoundary` at every unit; only a `#` can be one)
            while self.pos < self.length {
                let c = self.at(self.pos);
                if c == u('#') && self.at_section_boundary(self.pos) {
                    break;
                }
                if c == u('\'')
                    && self.pos + 2 < self.length
                    && self.at(self.pos + 1) == u('\'')
                    && self.at(self.pos + 2) == u('\'')
                {
                    self.pos += 3;
                    self.emit(T::DOC_STRING, start, self.pos);
                    return;
                }
                self.pos += 1;
            }
            self.emit(T::DOC_STRING, start, self.pos);
            return;
        }
        self.pos += 1;
        while self.pos < self.length {
            // the plain run first: the unit after it is a backslash, the quote, a `#`, or the end
            self.pos += plain_run(&self.source[self.pos..self.length], 0x5C, 0x27, 0x23);
            if self.pos >= self.length {
                break;
            }
            let c = self.at(self.pos);
            if c == u('\\') {
                self.pos = (self.pos + 2).min(self.length);
            } else if c == u('\'') {
                self.pos += 1;
                self.emit(T::STRING, start, self.pos);
                return;
            } else if c == u('#') && self.at_section_boundary(self.pos) {
                break;
            } else {
                self.pos += 1;
            }
        }
        self.emit(T::STRING, start, self.pos);
    }

    fn scan_quoted_string(&mut self) {
        let start = self.pos;
        self.pos += 1;
        while self.pos < self.length {
            self.pos += plain_run(&self.source[self.pos..self.length], 0x5C, 0x22, 0x23);
            if self.pos >= self.length {
                break;
            }
            let c = self.at(self.pos);
            if c == u('\\') {
                self.pos = (self.pos + 2).min(self.length);
            } else if c == u('"') {
                self.pos += 1;
                self.emit(T::QUOTED_STRING, start, self.pos);
                return;
            } else if c == u('#') && self.at_section_boundary(self.pos) {
                break;
            } else {
                self.pos += 1;
            }
        }
        self.emit(T::QUOTED_STRING, start, self.pos);
    }

    fn is_ascii_digit_at(&self, i: usize) -> bool {
        (u('0')..=u('9')).contains(&self.at(i))
    }

    fn scan_numeric_literal(&mut self) {
        let start = self.pos;
        while self.pos < self.length && self.is_ascii_digit_at(self.pos) {
            self.pos += 1;
        }
        if self.pos < self.length
            && self.at(self.pos) == u('.')
            && self.pos + 1 < self.length
            && self.at(self.pos + 1) != u('.')
        {
            self.pos += 1;
            while self.pos < self.length && self.is_ascii_digit_at(self.pos) {
                self.pos += 1;
            }
            self.scan_exponent();
            if self.pos < self.length && (self.at(self.pos) == u('d') || self.at(self.pos) == u('D')) {
                self.pos += 1;
                self.emit(T::DECIMAL, start, self.pos);
                return;
            }
            if self.pos < self.length && (self.at(self.pos) == u('f') || self.at(self.pos) == u('F')) {
                self.pos += 1;
            }
            self.emit(T::FLOAT, start, self.pos);
            return;
        }
        if self.pos < self.length
            && (self.at(self.pos) == u('e') || self.at(self.pos) == u('E'))
            && self.pos + 1 < self.length
            && (is_digit(self.at(self.pos + 1))
                || ((self.at(self.pos + 1) == u('+') || self.at(self.pos + 1) == u('-'))
                    && self.pos + 2 < self.length
                    && is_digit(self.at(self.pos + 2))))
        {
            self.scan_exponent();
            if self.pos < self.length && (self.at(self.pos) == u('d') || self.at(self.pos) == u('D')) {
                self.pos += 1;
                self.emit(T::DECIMAL, start, self.pos);
                return;
            }
            if self.pos < self.length && (self.at(self.pos) == u('f') || self.at(self.pos) == u('F')) {
                self.pos += 1;
            }
            self.emit(T::FLOAT, start, self.pos);
            return;
        }
        if self.pos < self.length && (self.at(self.pos) == u('d') || self.at(self.pos) == u('D')) {
            self.pos += 1;
            self.emit(T::DECIMAL, start, self.pos);
            return;
        }
        self.emit(T::INTEGER, start, self.pos);
    }

    fn scan_exponent(&mut self) {
        if self.pos < self.length && (self.at(self.pos) == u('e') || self.at(self.pos) == u('E')) {
            self.pos += 1;
            if self.pos < self.length && (self.at(self.pos) == u('+') || self.at(self.pos) == u('-')) {
                self.pos += 1;
            }
            while self.pos < self.length && self.is_ascii_digit_at(self.pos) {
                self.pos += 1;
            }
        }
    }

    fn scan_percent(&mut self) {
        let start = self.pos;
        self.pos += 1;
        if self.pos >= self.length {
            self.emit(T::INVALID, start, self.pos);
            return;
        }
        if self.pos + 6 <= self.length
            && self.starts_with(self.pos, "latest")
            && (self.pos + 6 >= self.length || !is_ident_part(self.at(self.pos + 6)))
        {
            self.pos += 6;
            self.emit(T::LATEST_DATE, start, self.pos);
            return;
        }
        let mut next = self.at(self.pos);
        if next == u('-') && self.pos + 1 < self.length && self.is_ascii_digit_at(self.pos + 1) {
            self.pos += 1;
            next = self.at(self.pos);
        }
        if (u('0')..=u('9')).contains(&next) {
            let mut has_dash = false;
            let mut has_colon = false;
            let mut scan = self.pos;
            while scan < self.length {
                let sc = self.at(scan);
                if (u('0')..=u('9')).contains(&sc) {
                    scan += 1;
                    continue;
                }
                if sc == u('-') {
                    if scan + 1 < self.length && self.at(scan + 1) == u('>') {
                        break;
                    }
                    has_dash = true;
                    scan += 1;
                    continue;
                }
                if sc == u(':') {
                    has_colon = true;
                    scan += 1;
                    continue;
                }
                if sc == u('T') || sc == u('.') {
                    scan += 1;
                    continue;
                }
                if sc == u('+') && scan > self.pos {
                    scan += 1;
                    continue;
                }
                if sc == u('Z') && (scan + 1 >= self.length || !is_letter_or_digit(self.at(scan + 1))) {
                    scan += 1;
                    break;
                }
                break;
            }
            self.pos = scan;
            let ty = if has_colon && !has_dash { T::STRICTTIME } else { T::DATE };
            self.emit(ty, start, self.pos);
            return;
        }
        self.pos = start + 1;
        self.emit(T::INVALID, start, self.pos);
    }

    fn scan_hash(&mut self) {
        let start = self.pos;
        if self.pos + 3 < self.length && self.starts_with(self.pos + 1, "TDS") {
            let braced = self.pos + 4 < self.length && self.at(self.pos + 4) == u('{');
            self.pos += 1;
            if braced {
                while self.pos < self.length && !self.starts_with(self.pos, "}#") && !self.at_section_boundary(self.pos)
                {
                    self.pos += 1;
                }
                if self.pos < self.length && self.starts_with(self.pos, "}#") {
                    self.pos += 2;
                }
            } else {
                while self.pos < self.length && self.at(self.pos) != u('#') && !self.at_section_boundary(self.pos) {
                    self.pos += 1;
                }
                if self.pos < self.length && self.at(self.pos) == u('#') {
                    self.pos += 1;
                }
            }
            self.emit(T::TDS_LITERAL, start, self.pos);
            return;
        }
        if self.pos + 1 < self.length && self.at(self.pos + 1) == u('/') {
            self.pos += 1;
            while self.pos < self.length && self.at(self.pos) != u('#') && !self.at_section_boundary(self.pos) {
                self.pos += 1;
            }
            if self.pos < self.length && self.at(self.pos) == u('#') {
                self.pos += 1;
            }
            self.emit(T::PATH_LITERAL, start, self.pos);
            return;
        }
        self.pos += 1;
        while self.pos < self.length && self.at(self.pos) != u('{') && self.at(self.pos) != u('#') {
            self.pos += 1;
        }
        if self.pos < self.length && self.at(self.pos) == u('{') {
            self.pos += 1;
            self.emit(T::ISLAND_OPEN, start, self.pos);
            self.island_depth += 1;
            return;
        }
        self.emit(T::INVALID, start, self.pos);
    }

    fn scan_tilde(&mut self) {
        let start = self.pos;
        if self.pos + 1 < self.length && is_ident_start(self.at(self.pos + 1)) {
            let mut id_end = self.pos + 1;
            while id_end < self.length && is_ident_part(self.at(id_end)) {
                id_end += 1;
            }
            let mut buf = [0u8; WORD];
            if let Some(ty) = self.word(start, id_end, &mut buf).and_then(tilde_command) {
                self.pos = id_end;
                self.emit(ty, start, self.pos);
                return;
            }
        }
        self.emit(T::TILDE, self.pos, self.pos + 1);
        self.pos += 1;
    }

    fn scan_minus_or_arrow(&mut self) {
        if self.pos + 1 < self.length && self.at(self.pos + 1) == u('>') {
            self.emit(T::ARROW, self.pos, self.pos + 2);
            self.pos += 2;
            return;
        }
        self.emit(T::MINUS, self.pos, self.pos + 1);
        self.pos += 1;
    }

    fn scan_brace_open(&mut self) {
        if self.pos + 7 < self.length && self.starts_with(self.pos, "{target}") {
            self.emit(T::TARGET, self.pos, self.pos + 8);
            self.pos += 8;
            return;
        }
        self.emit(T::BRACE_OPEN, self.pos, self.pos + 1);
        self.pos += 1;
    }

    fn scan_file_name(&mut self) {
        let start = self.pos;
        self.pos += 2;
        while self.pos < self.length {
            let c = self.at(self.pos);
            if is_letter_or_digit(c) || c == u('_') || c == u('.') || c == u('/') {
                self.pos += 1;
            } else {
                break;
            }
        }
        self.emit(T::INVALID, start, self.pos);
    }

    fn scan_identifier_or_keyword(&mut self) {
        let start = self.pos;
        self.pos += 1;
        while self.pos < self.length && is_ident_part(self.at(self.pos)) {
            self.pos += 1;
        }
        // an identifier's first unit is ASCII, by the scan that came here
        let (first, n) = (self.source[start] as usize & 127, self.pos - start);
        if n >= WORD || WORD_SHAPES[first] & (1 << n) == 0 {
            self.emit(T::VALID_STRING, start, self.pos);
            return;
        }
        let mut buf = [0u8; WORD];
        let Some(text) = self.word(start, self.pos, &mut buf) else {
            self.emit(T::VALID_STRING, start, self.pos);
            return;
        };
        if self.check_multi_word_token(text, start) {
            return;
        }
        let ty = keyword(text).unwrap_or(T::VALID_STRING);
        self.emit(ty, start, self.pos);
    }

    /// `word` at `pos`, not followed by an identifier character (Java: `pos + n <= length && startsWith(word, pos)
    /// && (pos + n >= length || !isIdentPart(charAt(pos + n)))`).
    fn word_at(&self, word: &str) -> bool {
        let n = word.len();
        self.pos + n <= self.length
            && self.starts_with(self.pos, word)
            && (self.pos + n >= self.length || !is_ident_part(self.at(self.pos + n)))
    }

    fn check_multi_word_token(&mut self, text: &[u8], start: usize) -> bool {
        match text {
            b"PRIMARY" => {
                let saved = self.pos;
                self.skip_whitespace_only();
                if self.word_at("KEY") {
                    self.pos += 3;
                    self.emit(T::PRIMARY_KEY, start, self.pos);
                    return true;
                }
                self.pos = saved;
            }
            b"NOT" => {
                let saved = self.pos;
                self.skip_whitespace_only();
                if self.word_at("NULL") {
                    self.pos += 4;
                    self.emit(T::NOT_NULL, start, self.pos);
                    return true;
                }
                self.pos = saved;
            }
            b"is" => {
                let saved = self.pos;
                self.skip_whitespace_only();
                if self.word_at("not") {
                    self.pos += 3;
                    self.skip_whitespace_only();
                    if self.word_at("null") {
                        self.pos += 4;
                        self.emit(T::IS_NOT_NULL, start, self.pos);
                        return true;
                    }
                    self.pos = saved;
                } else if self.word_at("null") {
                    self.pos += 4;
                    self.emit(T::IS_NULL, start, self.pos);
                    return true;
                } else {
                    self.pos = saved;
                }
            }
            _ => {}
        }
        false
    }

    fn scan_multi_char_punct(&mut self, c: u16) -> bool {
        let next = |s: &Self, ch: char| s.pos + 1 < s.length && s.at(s.pos + 1) == u(ch);
        if c == u(':') {
            if next(self, ':') {
                self.emit(T::PATH_SEPARATOR, self.pos, self.pos + 2);
                self.pos += 2;
                return true;
            }
            self.emit(T::COLON, self.pos, self.pos + 1);
            self.pos += 1;
            return true;
        }
        if c == u('.') && next(self, '.') {
            self.emit(T::DOT_DOT, self.pos, self.pos + 2);
            self.pos += 2;
            return true;
        }
        if c == u('.') && self.pos + 1 < self.length && self.is_ascii_digit_at(self.pos + 1) {
            self.scan_numeric_literal();
            return true;
        }
        if c == u('&') && next(self, '&') {
            self.emit(T::AND, self.pos, self.pos + 2);
            self.pos += 2;
            return true;
        }
        if c == u('|') && next(self, '|') {
            self.emit(T::OR, self.pos, self.pos + 2);
            self.pos += 2;
            return true;
        }
        if c == u('=') && next(self, '=') {
            self.emit(T::TEST_EQUAL, self.pos, self.pos + 2);
            self.pos += 2;
            return true;
        }
        if c == u('!') && next(self, '=') {
            self.emit(T::TEST_NOT_EQUAL, self.pos, self.pos + 2);
            self.pos += 2;
            return true;
        }
        if c == u('<') {
            if self.pos + 1 < self.length {
                let c2 = self.at(self.pos + 1);
                if c2 == u('=') {
                    self.emit(T::LESS_OR_EQUAL, self.pos, self.pos + 2);
                    self.pos += 2;
                    return true;
                }
                if c2 == u('>') {
                    self.emit(T::NOT_EQUAL, self.pos, self.pos + 2);
                    self.pos += 2;
                    return true;
                }
            }
            self.emit(T::LESS_THAN, self.pos, self.pos + 1);
            self.pos += 1;
            return true;
        }
        if c == u('>') {
            if next(self, '=') {
                self.emit(T::GREATER_OR_EQUAL, self.pos, self.pos + 2);
                self.pos += 2;
                return true;
            }
            self.emit(T::GREATER_THAN, self.pos, self.pos + 1);
            self.pos += 1;
            return true;
        }
        false
    }

    fn scan_single_char_punct(&mut self, c: u16) {
        let ty = match char::from_u32(u32::from(c)) {
            Some('{') => {
                self.scan_brace_open();
                return;
            }
            Some('}') => T::BRACE_CLOSE,
            Some('(') => T::PAREN_OPEN,
            Some(')') => T::PAREN_CLOSE,
            Some('[') => T::BRACKET_OPEN,
            Some(']') => T::BRACKET_CLOSE,
            Some(',') => T::COMMA,
            Some('=') => T::EQUAL,
            Some(';') => T::SEMI_COLON,
            Some('.') => T::DOT,
            Some('$') => T::DOLLAR,
            Some('^') => T::NEW_SYMBOL,
            Some('|') => T::PIPE,
            Some('@') => T::AT,
            Some('+') => T::PLUS,
            Some('*') => T::STAR,
            Some('!') => T::NOT,
            Some('?') => T::QUESTION,
            Some('\u{2286}') => T::SUBSET,
            _ => T::INVALID,
        };
        self.emit(ty, self.pos, self.pos + 1);
        self.pos += 1;
    }

    fn scan_island_token(&mut self) {
        let c = self.at(self.pos);
        if c == u('}') && self.pos + 1 < self.length && self.at(self.pos + 1) == u('#') {
            self.emit(T::ISLAND_END, self.pos, self.pos + 2);
            self.pos += 2;
            self.island_depth -= 1;
            return;
        }
        if c == u('}') {
            self.emit(T::ISLAND_BRACE_CLOSE, self.pos, self.pos + 1);
            self.pos += 1;
            return;
        }
        if c == u('#') && self.pos + 1 < self.length && self.at(self.pos + 1) == u('{') {
            self.emit(T::ISLAND_START, self.pos, self.pos + 2);
            self.pos += 2;
            self.island_depth += 1;
            return;
        }
        if c == u('#') {
            self.emit(T::ISLAND_HASH, self.pos, self.pos + 1);
            self.pos += 1;
            return;
        }
        if c == u('{') {
            self.emit(T::ISLAND_BRACE_OPEN, self.pos, self.pos + 1);
            self.pos += 1;
            return;
        }
        let start = self.pos;
        // (Java's loop asks `atSectionBoundary` first at every unit: a boundary is a `#`, which ends the run anyway)
        self.pos += plain_run(&self.source[self.pos..self.length], 0x7B, 0x7D, 0x23);
        if self.pos > start {
            self.emit(T::ISLAND_CONTENT, start, self.pos);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn units(s: &str) -> Vec<u16> {
        s.encode_utf16().collect()
    }

    #[test]
    fn an_error_column_counts_code_points_and_a_span_column_utf16_units() {
        // 'a😀b' then x, then y on line 2: the emoji is one code point, two UTF-16 units
        let src = units("'a\u{1F600}b' x\ny");
        let ts = tokenize(&src);
        assert_eq!(ts.ty(0), T::STRING);
        assert_eq!(ts.ty(1), T::VALID_STRING);
        // x starts at unit 7: span column 8, error column 7 (the pair is one column there)
        assert_eq!(ts.start(1), 7);
        assert_eq!(ts.start_column(1), 8);
        assert_eq!(ts.column_of(ts.start(1)), 7);
        assert_eq!((ts.start_line(2), ts.start_column(2)), (2, 1));
    }

    #[test]
    fn a_section_header_ends_an_open_string_and_no_other_hash_does() {
        // an open string, doc string, quoted string and island: each ends where a line-anchored `###` starts
        for (open, ty) in [
            ("'abc # d ## e", T::STRING),
            ("'''doc # ' '' x", T::DOC_STRING),
            ("\"q # \\\" r", T::QUOTED_STRING),
            ("#{ a # b", T::ISLAND_OPEN),
        ] {
            let text = format!("{open}\n###Pure\nx");
            let src = units(&text);
            let ts = tokenize(&src);
            let cut = text.find("\n###").unwrap() + 1;
            assert_eq!(ts.ty(0), ty, "{text:?}");
            let last_before = (0..ts.count()).rev().find(|&i| ts.start(i) < cut).unwrap();
            assert_eq!(ts.end(last_before), cut, "{text:?}: the open token ends at the header");
        }
        // a `#`, a `##`, and a `###` that is not at a line's start, are the string's
        for whole in [
            "'a#b'",
            "'a\n##b'",
            "'a ###Pure b'",
            "\"a\n#\n## ###\"",
            "'''a ### b\n## c'''",
        ] {
            let src = units(whole);
            let ts = tokenize(&src);
            assert_eq!((ts.count(), ts.end(0)), (1, src.len()), "{whole:?}");
        }
    }

    #[test]
    fn a_plain_run_ends_at_the_first_of_its_three_units_wherever_it_lies() {
        // the run's definition, a unit at a time, at every length and every place of a stop across the 8-unit chunks
        for len in 0..40usize {
            for stop_at in 0..=len {
                for stop in [0x5Cu16, 0x27, 0x23] {
                    let mut text = vec![u16::from(b'a'); len];
                    if stop_at < len {
                        text[stop_at] = stop;
                    }
                    let want = text
                        .iter()
                        .take_while(|&&x| x != 0x5C && x != 0x27 && x != 0x23)
                        .count();
                    assert_eq!(
                        plain_run(&text, 0x5C, 0x27, 0x23),
                        want,
                        "{len} units, a stop at {stop_at}"
                    );
                }
            }
        }
        // and the tokens of a string, a quoted string, a comment and an island with their ends at every such place
        for pad in 1..20usize {
            let fill = "x".repeat(pad);
            let text = format!(
                "'{fill}\\'{fill}#{fill}' \"{fill}\\\"{fill}\" //{fill}\n#{{{fill}{{{fill}}}{fill}#{fill}}}# y"
            );
            let src = units(&text);
            let ts = tokenize(&src);
            let got: Vec<(TokenType, usize)> = (0..ts.count()).map(|i| (ts.ty(i), ts.end(i) - ts.start(i))).collect();
            let want = vec![
                (T::STRING, 3 * pad + 5),
                (T::QUOTED_STRING, 2 * pad + 4),
                (T::ISLAND_OPEN, 2),
                (T::ISLAND_CONTENT, pad),
                (T::ISLAND_BRACE_OPEN, 1),
                (T::ISLAND_CONTENT, pad),
                (T::ISLAND_BRACE_CLOSE, 1),
                (T::ISLAND_CONTENT, pad),
                (T::ISLAND_HASH, 1),
                (T::ISLAND_CONTENT, pad),
                (T::ISLAND_END, 2),
                (T::VALID_STRING, 1),
            ];
            assert_eq!(got, want, "{text:?}");
        }
    }

    #[test]
    fn a_lone_surrogate_is_one_unit_and_one_code_point() {
        let src = vec![
            u16::from(b'\''),
            0xD800,
            u16::from(b'\''),
            u16::from(b' '),
            u16::from(b'z'),
        ];
        let ts = tokenize(&src);
        assert_eq!(ts.ty(0), T::STRING);
        assert_eq!(ts.end(0), 3);
        assert_eq!(code_point_count(&src, 0, 3), 3);
        assert_eq!(ts.column_of(4), 5);
        // in punctuation position, a lone surrogate lexes INVALID, one unit
        let lone = [0xDC00];
        let alone = tokenize(&lone);
        assert_eq!((alone.ty(0), alone.start(0), alone.end(0)), (T::INVALID, 0, 1));
    }

    #[test]
    fn a_column_is_the_scan_s_count_at_every_offset() {
        // pairs, lone surrogates of both kinds, a pair cut by a line break's neighbours, a low before a high, a
        // high at the very end: the index's count is `code_point_count` from the line's start, offset by offset,
        // asked in order, in reverse and across lines (the line memo)
        let texts: Vec<Vec<u16>> = vec![
            units("a\u{1F600}b\n\u{1F600}\u{1F600}x\ny"),
            vec![
                0xD83D, 0xDE00, 0xD83D, 0x0A, 0xDE00, 0xDE00, 0xD83D, 0xD83D, 0xDE00, 0x41, 0xD83D,
            ],
            vec![0xDE00, 0xD83D, 0x0A, 0x0A, 0xD83D, 0xDE00],
            units("plain\nlines only\n\n"),
            Vec::new(),
        ];
        for src in &texts {
            let ts = tokenize(src);
            let want = |offset: usize| {
                let line_start = (0..offset).rev().find(|&i| src[i] == 0x0A).map_or(0, |i| i + 1);
                code_point_count(src, line_start, offset) + 1
            };
            for offset in (0..=src.len()).chain((0..=src.len()).rev()) {
                assert_eq!(ts.column_of(offset), want(offset), "offset {offset} of {src:?}");
                let line = 1 + src[..offset].iter().filter(|&&c| c == 0x0A).count();
                assert_eq!(ts.line_of(offset), line, "offset {offset} of {src:?}");
            }
            for offset in [0, src.len(), src.len() / 2, 1.min(src.len()), src.len()] {
                assert_eq!(ts.column_of(offset), want(offset));
            }
        }
    }

    #[test]
    fn every_word_the_lexer_knows_fits_the_word_buffer_and_lexes_to_its_type() {
        for (table, lookup) in [
            (KEYWORDS, keyword as fn(&[u8]) -> Option<TokenType>),
            (TILDE_COMMANDS, tilde_command),
        ] {
            for word in table {
                assert!(
                    word.len() <= WORD,
                    "{:?} is longer than the word buffer",
                    std::str::from_utf8(word)
                );
                let ty = lookup(word).expect("a word of its own table");
                let src: Vec<u16> = word.iter().map(|&b| u16::from(b)).collect();
                let ts = tokenize(&src);
                assert_eq!(
                    (ts.count(), ts.ty(0), ts.end(0)),
                    (1, ty, src.len()),
                    "{:?}",
                    std::str::from_utf8(word)
                );
                // one more identifier character and it is a plain identifier (a tilde word: a tilde and one)
                let mut longer = src.clone();
                longer.push(u16::from(b'_'));
                let ts = tokenize(&longer);
                assert_ne!(ts.ty(0), ty);
            }
        }
        // an identifier longer than every word
        let long = units(&"a".repeat(WORD + 1));
        let ts = tokenize(&long);
        assert_eq!((ts.count(), ts.ty(0), ts.end(0)), (1, T::VALID_STRING, WORD + 1));
        let exact = units(&"a".repeat(WORD));
        assert_eq!(tokenize(&exact).ty(0), T::VALID_STRING);
        // the multi-word tokens, whose heads are no keywords, and their heads alone
        for (text, ty, count) in [
            ("PRIMARY KEY", T::PRIMARY_KEY, 1),
            ("NOT  NULL", T::NOT_NULL, 1),
            ("is null", T::IS_NULL, 1),
            ("is not\tnull", T::IS_NOT_NULL, 1),
            ("PRIMARY x", T::VALID_STRING, 2),
            ("NOT x", T::VALID_STRING, 2),
            ("is x", T::VALID_STRING, 2),
            ("is not x", T::VALID_STRING, 3),
        ] {
            let src = units(text);
            let ts = tokenize(&src);
            assert_eq!((ts.ty(0), ts.count()), (ty, count), "{text}");
        }
        // every shape a word has is in the table, and the table holds no bit past the word buffer
        for word in KEYWORDS {
            assert_ne!(WORD_SHAPES[word[0] as usize] & (1 << word.len()), 0);
        }
    }

    #[test]
    fn a_slice_is_a_window_of_its_stream_and_a_slice_of_a_slice_of_the_window() {
        let src = units("###Pure\nClass a::B { x: Integer[1]; }\n###Mapping\nMapping a::M ()");
        let ts = tokenize(&src);
        let n = ts.count();
        let slice = ts.slice(2, n - 1);
        assert_eq!(slice.count(), n - 3);
        assert_eq!(slice.tokens(), &ts.tokens()[2..n - 1]);
        assert_eq!(slice.input_end(), None);
        assert_eq!(ts.slice(2, n).input_end(), ts.input_end());
        for i in 0..slice.count() {
            assert_eq!(
                (slice.ty(i), slice.start(i), slice.end(i)),
                (ts.ty(i + 2), ts.start(i + 2), ts.end(i + 2))
            );
            assert_eq!(slice.text(i), ts.text(i + 2));
            assert_eq!(
                (
                    slice.start_line(i),
                    slice.start_column(i),
                    slice.end_line(i),
                    slice.end_column(i)
                ),
                (
                    ts.start_line(i + 2),
                    ts.start_column(i + 2),
                    ts.end_line(i + 2),
                    ts.end_column(i + 2)
                )
            );
        }
        let inner = slice.slice(1, 4);
        assert_eq!(inner.tokens(), &ts.tokens()[3..6]);
        assert_eq!(inner.slice(3, 3).count(), 0);
        assert_eq!(slice.slice(0, slice.count()).input_end(), None);
        assert_eq!(
            (slice.section_headers.len(), slice.skipped_sections.len()),
            (ts.section_headers.len(), 0)
        );
        assert_eq!(slice.section_headers, ts.section_headers);
    }

    #[test]
    fn a_range_scan_keeps_the_source_offsets() {
        let src = units("Class a::B { x: Integer[1]; }");
        let ts = tokenize(&src);
        let inner = ts.lex_range(13, 26).unwrap();
        assert_eq!(inner.ty(0), T::VALID_STRING);
        assert_eq!(inner.start(0), 13);
        assert!(ts.lex_range(5, 400).is_err());
    }
}
