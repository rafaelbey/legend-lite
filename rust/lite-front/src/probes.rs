// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! What `//parser-equivalence`'s gate tests asked of the Java lexer's and parser's internals, answered by this crate
//! (docs/rust-port/PHASE2.md §2, the `//parser-equivalence` row; step 6a): once the Java lexer and parser are deleted
//! (step 6b) the tests judge the Rust parser through these, through the shim's `lite_front` doors of the same names
//! (`com.legend.parser.RustParsers`). Each is the Java the test called, ported: its order, its sites and its first
//! error are Java's.
//!
//! - [`section_headers`]: `Lexer.tokenize(text).sectionHeaders()`, each header's name and content offset
//!   (`Sectionize.plan`, which places the engine's `###` headers in a sectionless snippet);
//! - [`element_sites`]: every top-level declaration (`ElementParser.topLevelIndexes`) parsed where it stands
//!   (`ElementParser.at` and the kind's reader) -- the strict drop-in surface's second half
//!   (`RejectionParityTest.parseLegendEngine`);
//! - [`database_sites`]: every `Database` a site scan finds, parsed (`DatabaseProtocolParser.parse`) and emitted
//!   (`ProtocolEmitter.emitElement`) -- `ViewFilterParityTest`'s byte parity;
//! - [`known_sections`]: the sections the model parser reads with a grammar of its own -- `SectionGrammarRegistry`'s
//!   built-in half (`SurfaceCensusTest`).
//!
//! What main's own callers ask of the shadows of `PmcdParser`, `SectionGrammarRegistry` and `SpecParser` beyond the
//! doors (stage G, step G5: under `--//core_rust:swap=//core_rust:parser` main's bytecode links against main's class
//! shapes, and each member answers from here):
//!
//! - [`sections`]: `PmcdParser.parseSections(text)` -- the records and each section's element paths;
//! - [`built_in_sections`]: `SectionGrammarRegistry.all()`'s built-in half, in main's registration order, each with its
//!   grammar's `lexable()`;
//! - [`token_entry`]: `SpecParser`'s five entries over a caller's `TokenStream` (`parse`, `parseTestValue`,
//!   `parseCodeBlock` twice, `parseInstanceData`), which main's `ElementParser`, `MappingProtocolParser` and section grammars call with a
//!   slice of a file's tokens -- the tokens as Java lexed them, read by this crate's expression parser.
//!
//! And one the prelude's generator asks (step 6b; spec/src/gen's `PreludeGenerator`, a build action that cut each
//! declaration's verbatim text with the Java lexer and `ElementParser.at`):
//!
//! - [`declaration_extents`]: every top-level declaration at its brace depth 0, its kind and its extent -- from its
//!   first token to where its kind's reader leaves the cursor.

use crate::cursor::ElementCursor;
use crate::database_parser::parse_database;
use crate::doors::{Answer, Dialect, JavaError};
use crate::emitter::emit_element;
use crate::jcat;
use crate::jtypes::JStr;
use crate::lexer::{LEXABLE_SECTIONS, Token, TokenStream, TokenType, tokenize};
use crate::protocol::qualified_name;
use crate::records::{Element, PmcdParserParsed, ValueSpecification};

use TokenType as T;

/// `Lexer.tokenize(text).sectionHeaders()`: every `###Section` header the lexer saw, in order -- its name, and the
/// offset (a UTF-16 index) its content starts at.
pub fn section_headers(text: &[u16]) -> Vec<(Vec<u16>, usize)> {
    tokenize(text)
        .section_headers
        .iter()
        .map(|h| (h.name.clone(), h.content_start_offset))
        .collect()
}

/// `ElementParser.topLevelIndexes(ts, marker)`: the indexes of `marker` tokens at bracket, brace and paren depth 0
/// where a declaration can start -- at the stream's start, after a block's `}` or after a `;` -- and not the first
/// segment of a path (`function::x`): keywords are legal identifiers in Pure.
pub fn top_level_indexes(ts: &TokenStream<'_>, marker: TokenType) -> Vec<usize> {
    let mut out = Vec::new();
    let mut depth: i64 = 0;
    for i in 0..ts.count() {
        let t = ts.ty(i);
        match t {
            T::BRACE_OPEN | T::BRACKET_OPEN | T::PAREN_OPEN => depth += 1,
            T::BRACE_CLOSE | T::BRACKET_CLOSE | T::PAREN_CLOSE => depth -= 1,
            _ => {
                if depth == 0
                    && t == marker
                    && (i == 0 || ts.ty(i - 1) == T::BRACE_CLOSE || ts.ty(i - 1) == T::SEMI_COLON)
                    && (i + 1 >= ts.count() || ts.ty(i + 1) != T::PATH_SEPARATOR)
                {
                    out.push(i);
                }
            }
        }
    }
    out
}

/// The strict drop-in surface's element sites (`RejectionParityTest.parseLegendEngine`, after the whole text's
/// parse): every top-level `Class`, `Enum`, `Profile`, `Association` and `function` -- the kinds in that order, each
/// kind's sites in token order ([`top_level_indexes`]) -- parsed where it stands in the whole text's stream
/// (`ElementParser.at(tokens, i, dialect)`) by its kind's reader: `parseClassDefinition(false)`,
/// `parseEnumDefinition`, `parseProfileDefinition`, `parseAssociationDefinition`, `parseFunctionProtocol`. How many
/// sites were parsed, or the first one's error. On the caller's thread, which needs a big stack
/// (`doors::PARSE_STACK`).
pub fn element_sites(text: &[u16], dialect: Dialect) -> Answer<usize> {
    crate::stack::guarded(|| element_sites_walk(text, dialect).map_err(JavaError::placed), Err)
}

fn element_sites_walk(text: &[u16], dialect: Dialect) -> Answer<usize> {
    let ts = tokenize(text);
    let mut parsed = 0;
    for marker in [T::CLASS, T::ENUM, T::PROFILE, T::ASSOCIATION, T::FUNCTION] {
        for i in top_level_indexes(&ts, marker) {
            let mut p = ElementCursor::at(&ts, i, dialect);
            match marker {
                T::CLASS => drop(p.parse_class_definition(false)?),
                T::ENUM => drop(p.parse_enum_definition()?),
                T::PROFILE => drop(p.parse_profile_definition()?),
                T::ASSOCIATION => drop(p.parse_association_definition()?),
                _ => drop(p.parse_function_protocol()?),
            }
            parsed += 1;
        }
    }
    Ok(parsed)
}

/// `ViewFilterParityTest`'s Database sites: every `Database` token at the stream's start or after a `)`, `}` or `;`,
/// in token order, parsed where it stands (`DatabaseProtocolParser.parse(tokens, i, dialect)`) and emitted as
/// legend-engine's element JSON (`ProtocolEmitter.emitElement`): each one's qualified name and JSON (a Java string's
/// UTF-16 units), or the first error -- the parser's, or the emitter's refusal. On the caller's thread, which needs a
/// big stack (`doors::PARSE_STACK`).
pub fn database_sites(text: &[u16], dialect: Dialect) -> Answer<Vec<(Vec<u16>, Vec<u16>)>> {
    crate::stack::guarded(|| database_sites_walk(text, dialect).map_err(JavaError::placed), Err)
}

fn database_sites_walk(text: &[u16], dialect: Dialect) -> Answer<Vec<(Vec<u16>, Vec<u16>)>> {
    let ts = tokenize(text);
    let mut out = Vec::new();
    for i in 0..ts.count() {
        if ts.ty(i) != T::DATABASE {
            continue;
        }
        if i > 0 && !matches!(ts.ty(i - 1), T::PAREN_CLOSE | T::BRACE_CLOSE | T::SEMI_COLON) {
            continue;
        }
        let (db, _) = parse_database(&ts, i, dialect)?;
        let name = qualified_name(&db.pkg.0, &db.name.0);
        let json = emit_element(&Element::PDatabase(Box::new(db)))?;
        out.push((name, json));
    }
    Ok(out)
}

/// The sections the model parser reads with a grammar of its own, whatever the dialect: `SectionGrammarRegistry`'s
/// built-in half (`SectionGrammarRegistry.all()` less the overlays the ServiceLoader registers, which stay Java's) --
/// the sections the walk routes itself, then the tail grammars'.
pub fn known_sections() -> Vec<&'static str> {
    crate::model_parser::known_sections()
}

/// A top-level declaration [`declaration_extents`] found: its head's kind -- `Class`, `Enum`, `Profile`, `function`
/// or `native function` -- and its extent, `text[start, end)` in UTF-16 units: from its first token (its
/// documentation literal, when one comes first) to the end of the last token its kind's reader consumed.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DeclarationExtent {
    pub kind: &'static str,
    pub start: usize,
    pub end: usize,
}

/// The prelude generator's cut (spec/src/gen's `PreludeGenerator`: its `functionsIn` brace scan, and its
/// `declarationText`, which parsed a class, an enumeration or a profile where it starts with `ElementParser.at`): every
/// declaration in the whole text's tokens, in token order, at brace depth 0 (braces counted, nothing else) and at a
/// declaration's position -- the stream's first token, or right after a `;` or a `}`, a documentation literal before
/// its head passing the position on and starting the declaration. Its head:
///
/// - `native function`: sliced to its `;` (`native function` with no `;` after it is an `IllegalStateException`), the
///   scan going on after the `;`;
/// - `function`: read by `parseFunctionProtocol`, the scan going on at the next token, as the generator's did (inside
///   the declaration nothing is at depth 0 and a declaration's position);
/// - `Class`, `Enum`, `Profile`, not followed by `::` (keywords are legal identifiers in Pure): read by
///   `parseClassDefinition(false)`, `parseEnumDefinition`, `parseProfileDefinition`.
///
/// Each read at `dialect` where it stands (`ElementParser.at(tokens, i, dialect)`); the first reader's error is the
/// answer. On the caller's thread, which needs a big stack (`doors::PARSE_STACK`).
pub fn declaration_extents(text: &[u16], dialect: Dialect) -> Answer<Vec<DeclarationExtent>> {
    crate::stack::guarded(
        || declaration_extents_walk(text, dialect).map_err(JavaError::placed),
        Err,
    )
}

fn declaration_extents_walk(text: &[u16], dialect: Dialect) -> Answer<Vec<DeclarationExtent>> {
    let ts = tokenize(text);
    let n = ts.count();
    let mut out = Vec::new();
    let mut depth: i64 = 0;
    let mut k = 0;
    while k < n {
        let t = ts.ty(k);
        if t == T::BRACE_OPEN {
            depth += 1;
        } else if t == T::BRACE_CLOSE {
            depth -= 1;
        }
        let decl = if k > 0 && ts.ty(k - 1) == T::DOC_STRING {
            k - 1
        } else {
            k
        };
        let at_start = decl == 0 || matches!(ts.ty(decl - 1), T::SEMI_COLON | T::BRACE_CLOSE);
        if depth != 0 || !at_start {
            k += 1;
            continue;
        }
        if t == T::NATIVE && k + 1 < n && ts.ty(k + 1) == T::FUNCTION {
            let mut semi = k + 1;
            while semi < n && ts.ty(semi) != T::SEMI_COLON {
                semi += 1;
            }
            if semi >= n {
                return Err(JavaError::java(
                    "java.lang.IllegalStateException",
                    jcat!("a native declaration without ';' at token ", k),
                ));
            }
            out.push(DeclarationExtent {
                kind: "native function",
                start: ts.start(decl),
                end: ts.end(semi),
            });
            k = semi + 1;
            continue;
        }
        let path_next = k + 1 < n && ts.ty(k + 1) == T::PATH_SEPARATOR;
        let kind = match t {
            T::FUNCTION => "function",
            T::CLASS if !path_next => "Class",
            T::ENUM if !path_next => "Enum",
            T::PROFILE if !path_next => "Profile",
            _ => {
                k += 1;
                continue;
            }
        };
        let mut p = ElementCursor::at(&ts, decl, dialect);
        match t {
            T::CLASS => drop(p.parse_class_definition(false)?),
            T::ENUM => drop(p.parse_enum_definition()?),
            T::PROFILE => drop(p.parse_profile_definition()?),
            _ => drop(p.parse_function_protocol()?),
        }
        out.push(DeclarationExtent {
            kind,
            start: ts.start(decl),
            end: ts.end(p.pos - 1),
        });
        k += 1;
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ustr::u;

    /// A stream packed as the shim packs it ([`unpack_tokens`]).
    fn packed(tokens: &[Token], span: &str, source: &[u16]) -> Vec<u16> {
        packed_up(tokens, span, source, 0)
    }

    /// [`packed`], the stream's positions `lines_up` lines above their place.
    fn packed_up(tokens: &[Token], span: &str, source: &[u16], lines_up: usize) -> Vec<u16> {
        let mut header = format!("{} {} {lines_up}", tokens.len(), span.encode_utf16().count());
        for t in tokens {
            header.push_str(&format!(" {} {} {}", t.ty as u16, t.start(), t.end()));
        }
        header.push('\n');
        header.push_str(span);
        let mut out: Vec<u16> = header.encode_utf16().collect();
        out.extend_from_slice(source);
        out
    }

    #[test]
    fn the_built_in_sections_are_the_known_sections_in_mains_registration_order() {
        let built = built_in_sections();
        let mut names: Vec<&str> = built.iter().map(|(n, _)| *n).collect();
        assert_eq!(&names[..4], ["Pure", "Mapping", "Relational", "Data"]);
        assert_eq!(names.last(), Some(&"Diagram"));
        let mut known = known_sections();
        names.sort_unstable();
        known.sort_unstable();
        assert_eq!(
            names, known,
            "the registry's built-in half is the sections the walk reads itself"
        );
        // lexable() is the lexer's own list: the raw Diagram section is not on it
        for (name, lexable) in built {
            assert_eq!(lexable, LEXABLE_SECTIONS.contains(&name), "{name}");
        }
        assert!(!built_in_sections().iter().any(|(n, l)| *n == "Diagram" && *l));
    }

    #[test]
    fn sections_cut_the_flat_records_by_each_sections_paths() {
        let text = u(
            "Class a::A {}\n###Relational\nDatabase a::D ()\n###Pure\nEnum a::E { X }\nClass a::A {}\nClass a::A {}\n",
        );
        let (parsed, paths) = sections(&text, Dialect::LegendEngine).expect("the text parses");
        let shown: Vec<Vec<String>> = paths
            .iter()
            .map(|s| {
                s.iter()
                    .map(|p| p.as_ref().map_or("null".to_owned(), JStr::lossy))
                    .collect()
            })
            .collect();
        // a path twice in a section is listed twice here (the section index lists it once)
        assert_eq!(shown, [vec!["a::A"], vec!["a::D"], vec!["a::E", "a::A", "a::A"]]);
        assert_eq!(
            paths.iter().map(Vec::len).sum::<usize>() + 1,
            parsed.model.elements.len()
        );
        // the door's error is the model door's
        let refused = sections(&u("Class a::A {"), Dialect::LegendEngine).expect_err("an open class");
        assert_eq!(
            Err(refused),
            crate::doors::pmcd(&u("Class a::A {"), Dialect::LegendEngine, &[])
                .parsed
                .map(|_| ())
        );
    }

    #[test]
    fn a_token_entry_reads_a_callers_tokens_as_the_text_doors_read_the_text() {
        let text = u("let x = 1 + 2; $x->toString();");
        let ts = tokenize(&text);
        let wire = packed(ts.tokens(), "", &text);
        let (tokens, span, source, up) = unpack_tokens(&wire).expect("the packing");
        assert_eq!(source, &text[..]);
        let block = token_entry(source, tokens, up, span, Dialect::LegendEngine, TokenEntry::Block).expect("a block");
        assert_eq!(
            block,
            crate::spec_parser::parse_code_block(&text, Dialect::LegendEngine).expect("a block")
        );

        // a slice of a file's tokens, as main's ElementParser hands a body over: the offsets are the file's
        let file = u("function a::f(): Integer[1]\n{\n  1 + 2\n}\n");
        let ts = tokenize(&file);
        let open = ts
            .tokens()
            .iter()
            .position(|t| t.ty == T::BRACE_OPEN)
            .expect("the body opens");
        let close = ts
            .tokens()
            .iter()
            .rposition(|t| t.ty == T::BRACE_CLOSE)
            .expect("the body closes");
        let body: Vec<Token> = ts.tokens()[open + 1..close].to_vec();
        assert_eq!(body.len(), 3);
        let wire = packed(&body, "", &file);
        let (tokens, span, source, up) = unpack_tokens(&wire).expect("the packing");
        let one =
            token_entry(source, tokens, up, span, Dialect::LegendEngine, TokenEntry::Spec).expect("an expression");
        assert_eq!(
            one,
            vec![crate::spec_parser::parse_tokens(&ts.slice(open + 1, close), Dialect::LegendEngine).expect("it")]
        );
    }

    #[test]
    fn a_token_entrys_error_is_placed_as_mains_cursor_places_it() {
        // past a window's last token: at that token's end (TokenStreamCursor.throwAt), not one past the input
        let text = u("1 +   ");
        let ts = tokenize(&text);
        let wire = packed(ts.tokens(), "", &text);
        let (tokens, span, source, up) = unpack_tokens(&wire).expect("the packing");
        let e =
            token_entry(source, tokens, up, span, Dialect::LegendEngine, TokenEntry::Spec).expect_err("an open sum");
        assert!(e.is_parse_exception(), "{e:?}");
        assert_eq!(e.position, Some((1, 4)), "{e:?}");
    }

    /// The texts main's `SpecParser` answers with a raw JDK exception, at its text door and its token entries alike
    /// (measured on main's jars, 2026-12-21: `DateTimeException`, `NumberFormatException`,
    /// `IllegalArgumentException`, `StringIndexOutOfBoundsException`, `IndexOutOfBoundsException`, at every dialect):
    /// PARITY rows 3, 6, 8, 9, 83, 84, 86. `ParserShadowMembersTest` holds the same list through the hand-off.
    const MAIN_CRASHES_ON: [&str; 17] = [
        "%2024-02-30T10:00+0500",
        "%2023-02-29T10:30+0100",
        "@Varchar(99999999999999999999)",
        "1.5ed",
        "1.5e+d",
        "1.5ef",
        "1.5e",
        "1.5e99999999999d",
        "1.ed",
        "1.e+",
        "1.e",
        "'x\\u12'::f()",
        "'''\\u12'''",
        "'''\nDo",
        "'''",
        "#{",
        "#/",
    ];

    #[test]
    fn a_token_entry_places_every_refusal_of_what_main_crashes_on_as_the_text_door_does() {
        for t in MAIN_CRASHES_ON {
            let text = u(t);
            let ts = tokenize(&text);
            for dialect in [Dialect::LegendEngine, Dialect::LegendLite, Dialect::LegendPlatform] {
                let door = crate::doors::spec(&text, dialect).expect_err("the text door refuses it");
                assert!(door.is_parse_exception() && door.position.is_some(), "{t}: {door:?}");
                for entry in [TokenEntry::Spec, TokenEntry::Block, TokenEntry::InstanceData] {
                    let e = token_entry(&text, ts.tokens().to_vec(), 0, JStr::default(), dialect, entry)
                        .expect_err("a refusal");
                    assert_eq!(e, door, "{t}: {entry:?} at {dialect:?}");
                }
            }
        }
    }

    #[test]
    fn a_token_entry_refuses_an_impossible_date_with_a_zone_as_the_text_door_does() {
        // PARITY row 3: main's token entries let a raw java.time.DateTimeException out; every entry answers the
        // placed ParseException the text door answers, at the literal -- in a window, at the literal's place in the
        // window's whole source
        let date = "%2024-02-30T10:00+0500";
        let text = u(date);
        let ts = tokenize(&text);
        for dialect in [Dialect::LegendEngine, Dialect::LegendLite, Dialect::LegendPlatform] {
            let door = crate::doors::spec(&text, dialect).expect_err("the text door refuses it");
            assert!(door.is_parse_exception(), "{door:?}");
            assert_eq!(door.position, Some((1, 1)), "{door:?}");
            for entry in [TokenEntry::Spec, TokenEntry::Block, TokenEntry::InstanceData] {
                let wire = packed(ts.tokens(), "", &text);
                let (tokens, span, source, up) = unpack_tokens(&wire).expect("the packing");
                let e = token_entry(source, tokens, up, span, dialect, entry).expect_err("an impossible date");
                assert_eq!(e, door, "{entry:?} at {dialect:?}");
            }
        }
        // a window: the tokens of the literal alone, their offsets the file's
        let file = u(&format!("function a::f(): Any[1]\n{{\n  {date}\n}}"));
        let fts = tokenize(&file);
        let at = fts
            .tokens()
            .iter()
            .position(|t| file[t.start()..t.end()] == text[..])
            .expect("the literal's token");
        let window = &fts.tokens()[at..at + 1];
        let wire = packed(window, "", &file);
        let (tokens, span, source, up) = unpack_tokens(&wire).expect("the packing");
        let e = token_entry(source, tokens, up, span, Dialect::LegendEngine, TokenEntry::Spec).expect_err("the date");
        assert!(e.is_parse_exception(), "{e:?}");
        assert_eq!(e.position, Some((3, 3)), "{e:?}");
    }

    /// The test-value entry's answer for a whole text's stream.
    fn test_value(text: &str, dialect: Dialect) -> Answer<ValueSpecification> {
        let text = u(text);
        let ts = tokenize(&text);
        token_entry(
            &text,
            ts.tokens().to_vec(),
            0,
            JStr::default(),
            dialect,
            TokenEntry::TestValue,
        )
        .map(|mut vs| vs.remove(0))
    }

    #[test]
    fn a_tests_value_is_the_grammars_primitive_value() {
        use crate::records::ValueSpecification as VS;
        let all = [Dialect::LegendEngine, Dialect::LegendLite, Dialect::LegendPlatform];
        for dialect in all {
            // a signed number is ONE literal, its span the sign through the digits
            match test_value("-3", dialect).expect("a signed integer") {
                VS::CInteger(c) => {
                    assert_eq!(c.value, crate::jtypes::JValue::Long(-3));
                    let p = c.pos.as_ref().expect("a span");
                    assert_eq!((p.start_column, p.end_column), (1, 2));
                }
                other => panic!("{other:?}"),
            }
            assert!(matches!(test_value("+2.5", dialect), Ok(VS::CFloat(c)) if c.value == 2.5));
            // an enumeration's value is the wire's node: the enumeration has no span of its own
            match test_value("my::'E e'.A", dialect).expect("an enumeration's value") {
                VS::EnumValue(e) => {
                    assert_eq!(
                        (e.full_path.lossy().as_str(), e.value.lossy().as_str()),
                        ("my::E e", "A")
                    );
                    assert!(e.node && e.enumeration_pos.is_none());
                    let p = e.pos.as_ref().expect("a span");
                    assert_eq!((p.start_column, p.end_column), (1, 11));
                }
                other => panic!("{other:?}"),
            }
            match test_value("toBytes('ab')", dialect).expect("bytes") {
                VS::CByteArray(b) => assert_eq!(b.value.lossy(), "YWI="),
                other => panic!("{other:?}"),
            }
            match test_value("[1, -2, 'a', true, %2020-01-01, E.A]", dialect).expect("a list") {
                VS::PureCollection(c) => {
                    assert_eq!(c.values.len(), 6);
                    assert!(matches!(&c.values[1], VS::CInteger(i) if i.value == crate::jtypes::JValue::Long(-2)));
                    assert!(matches!(&c.values[5], VS::EnumValue(e) if e.node));
                }
                other => panic!("{other:?}"),
            }
            assert!(matches!(test_value("[]", dialect), Ok(VS::PureCollection(c)) if c.values.is_empty()));
            // what the value's own readers raise passes at every dialect: no fallback reads it as an expression
            let e = test_value("toBytes(1)", dialect).expect_err("no string");
            let words = e.message.as_ref().expect("a message").lossy();
            assert!(words.contains("expected a string literal for toBytes"), "{e:?}");
        }
        // anything else: the engine's grammar refuses at the token where the value stopped, in main's words
        for (text, at, what) in [
            ("1 + 2", (1, 3), "+"),
            ("-1d", (1, 2), "1d"),
            ("[1, [2]]", (1, 5), "["),
            ("[1, 2", (1, 6), "<EOF>"),
            ("a::f()", (1, 5), "("),
            ("$x", (1, 1), "$"),
        ] {
            let e = test_value(text, Dialect::LegendEngine).expect_err(text);
            assert!(e.is_parse_exception(), "{text}: {e:?}");
            let words = e.message.as_ref().expect("a message").lossy();
            assert!(
                words.ends_with(&format!(
                    "a test's value is a literal, an enumeration's value or a list of them: unexpected {what}"
                )),
                "{text}: {words}"
            );
            assert_eq!(e.position, Some(at), "{text}: {e:?}");
            // lite's and the platform's read any expression there, from the first token again
            for dialect in [Dialect::LegendLite, Dialect::LegendPlatform] {
                let t = u(text);
                assert_eq!(
                    test_value(text, dialect).map_err(JavaError::placed),
                    crate::spec_parser::parse_tokens(
                        &TokenStream::of_tokens(&t, tokenize(&t).tokens().to_vec(), 0),
                        dialect
                    )
                    .map_err(JavaError::placed),
                    "{text} at {dialect:?}"
                );
            }
        }
    }

    #[test]
    fn a_shifted_stream_reports_its_lines_above_their_place() {
        // main's MappingProtocolParser.parseAggLambda: the lambda lexed where it stands, its lines `linesUp` above
        let file = u("~modelOperation:\n\n{\n  x | $x.a + }\n");
        let fts = tokenize(&file);
        let from = fts
            .tokens()
            .iter()
            .position(|t| t.ty == T::VALID_STRING && t.end() - t.start() == 1)
            .expect("x");
        let to = fts.tokens().iter().rposition(|t| t.ty == T::PLUS).expect("the sum");
        let window = &fts.tokens()[from..to];
        for (up, line) in [(0usize, 4), (2, 2), (3, 1)] {
            let wire = packed_up(window, "", &file, up);
            let (tokens, span, source, shift) = unpack_tokens(&wire).expect("the packing");
            assert_eq!(shift, up);
            let vs =
                token_entry(source, tokens, shift, span, Dialect::LegendEngine, TokenEntry::Block).expect("a lambda");
            let crate::records::ValueSpecification::LambdaFunction(l) = &vs[0] else {
                panic!("{vs:?}")
            };
            let p = l.pos.as_ref().expect("a span");
            assert_eq!((p.start_line, p.start_column, p.end_line), (line, 5, line), "up {up}");
            // an error's line is shifted as a span's is; its column is the source's own
            let open = &fts.tokens()[from..to + 1];
            let wire = packed_up(open, "", &file, up);
            let (tokens, span, source, shift) = unpack_tokens(&wire).expect("the packing");
            let e = token_entry(source, tokens, shift, span, Dialect::LegendEngine, TokenEntry::Block)
                .expect_err("an open sum");
            assert_eq!(e.position, Some((line, 13)), "up {up}: {e:?}");
        }
        assert!(
            unpack_tokens(&packed_up(window, "", &file, 4)).is_err(),
            "above the first line"
        );
    }

    #[test]
    fn a_packing_that_is_wrong_is_refused_by_what_is_wrong() {
        assert!(unpack_tokens(&u("1 0 0 0 0 1")).is_err(), "no header line");
        assert!(unpack_tokens(&u("1 0 0 0 0\nx")).is_err(), "a triple short");
        assert!(unpack_tokens(&u("1 0 0 99999 0 1\nx")).is_err(), "no such ordinal");
        assert!(unpack_tokens(&u("1 0 0 0 0 5\nx")).is_err(), "a token past the source");
        assert!(unpack_tokens(&u("0 3 0\nx")).is_err(), "a span source id past the text");
        assert!(
            unpack_tokens(&u("0 0\nx")).is_err(),
            "the header of before the line shift"
        );
        assert!(
            unpack_tokens(&u("1 0 1 0 0 1\nx")).is_err(),
            "a shift above the first line"
        );
        assert!(
            unpack_tokens(&u("1 0 2 0 2 3\n\n\nx")).is_ok(),
            "a shift to the first line"
        );
        let empty = u("0 2 0\nidx");
        let (tokens, span, source, _) = unpack_tokens(&empty).expect("an empty stream");
        assert!(tokens.is_empty());
        assert_eq!((span.lossy().as_str(), source), ("id", &u("x")[..]));
    }

    fn names(v: &[(Vec<u16>, usize)]) -> Vec<(String, usize)> {
        v.iter().map(|(n, o)| (String::from_utf16_lossy(n), *o)).collect()
    }

    #[test]
    fn section_headers_name_each_header_and_where_its_content_starts() {
        let text = u("Class a::A {}\n###Relational\nDatabase a::D ()\n###Pure\nEnum a::E { X }\n");
        // a content starts after its header's line
        assert_eq!(
            names(&section_headers(&text)),
            vec![("Relational".to_owned(), 28), ("Pure".to_owned(), 53)]
        );
        assert!(section_headers(&u("Class a::A {}")).is_empty());
    }

    #[test]
    fn a_marker_is_a_declaration_only_where_one_can_start() {
        // the first `function` starts the stream; the one inside the class's braces is nested; `function::x` after the
        // class's `}` is a path; the last follows a `;`
        let text = u(
            "function a::f(): Integer[1] { 1 }\nClass a::A { function: String[1]; }\nfunction::x;\n\
                      function a::g(): Integer[1] { 2 }",
        );
        let ts = tokenize(&text);
        let sites = top_level_indexes(&ts, T::FUNCTION);
        assert_eq!(sites.len(), 2, "{sites:?}");
        assert_eq!(sites[0], 0);
        assert_eq!(ts.ty(sites[1] - 1), T::SEMI_COLON);
        assert_eq!(top_level_indexes(&ts, T::CLASS).len(), 1);
    }

    #[test]
    fn element_sites_parse_each_declaration_and_answer_the_first_error() {
        let ok = u("Class a::A { x: String[1]; }\nEnum a::E { X, Y }\nfunction a::f(): Integer[1] { 1 }");
        assert_eq!(element_sites(&ok, Dialect::LegendEngine), Ok(3));
        // the class's type parameter is the engine's refusal, the lite dialect's extension
        let generic = u("Class a::A<T> { x: T[1]; }");
        let e = element_sites(&generic, Dialect::LegendEngine).unwrap_err();
        assert!(e.is_parse_exception(), "{e:?}");
        assert_eq!(element_sites(&generic, Dialect::LegendLite), Ok(1));
        // classes are read before enumerations: the bad enumeration after a bad class does not answer
        let two = u("Enum a::E { X Y }\nClass a::A { x String[1]; }");
        let first = element_sites(&two, Dialect::LegendEngine).unwrap_err();
        assert_eq!(first.position.map(|p| p.0), Some(2), "{first:?}");
    }

    #[test]
    fn database_sites_answer_each_database_and_its_json() {
        let text = u("###Relational\nDatabase a::D ( Table T ( id INTEGER ) )\nDatabase b::E ( )\n");
        let sites = database_sites(&text, Dialect::LegendEngine).unwrap();
        let names: Vec<String> = sites.iter().map(|(n, _)| String::from_utf16_lossy(n)).collect();
        assert_eq!(names, vec!["a::D", "b::E"]);
        assert!(String::from_utf16_lossy(&sites[0].1).starts_with("{\"_type\":\"relational\""));
        // a Database word inside a body is no site
        assert!(
            database_sites(&u("Class a::A { x: Database[1]; }"), Dialect::LegendEngine)
                .unwrap()
                .is_empty()
        );
    }

    fn extents(text: &str) -> Vec<(&'static str, String)> {
        let units = u(text);
        declaration_extents(&units, Dialect::LegendPlatform)
            .unwrap()
            .into_iter()
            .map(|d| (d.kind, String::from_utf16_lossy(&units[d.start..d.end])))
            .collect()
    }

    #[test]
    fn a_declaration_s_extent_runs_from_its_first_token_to_where_its_reader_stops() {
        let text = "import a::*;\n\
                    Class <<doc.deprecated>> {doc.doc = 'x'} a::A extends B\n[ c: $this.x > 0 ]\n{ x: Integer[1]; }\n\
                    '''\nthe doc\n''' Enum a::E { X, Y }\n\
                    Profile a::P { stereotypes: [s]; tags: [t]; }\n\
                    native function a::n(x: String[1]): String[1];\n\
                    function <<test.Test>> a::f(): Integer[1] { 1 }\n{ suite ( t | f() => 1; ) }\n\
                    '''\ndoc\n''' function a::g(): Integer[1] { let x = {| 2}; $x->eval(); }";
        assert_eq!(
            extents(text),
            vec![
                (
                    "Class",
                    "Class <<doc.deprecated>> {doc.doc = 'x'} a::A extends B\n[ c: $this.x > 0 ]\n{ x: Integer[1]; }"
                        .to_owned()
                ),
                ("Enum", "'''\nthe doc\n''' Enum a::E { X, Y }".to_owned()),
                ("Profile", "Profile a::P { stereotypes: [s]; tags: [t]; }".to_owned()),
                (
                    "native function",
                    "native function a::n(x: String[1]): String[1];".to_owned()
                ),
                (
                    "function",
                    "function <<test.Test>> a::f(): Integer[1] { 1 }\n{ suite ( t | f() => 1; ) }".to_owned()
                ),
                (
                    "function",
                    "'''\ndoc\n''' function a::g(): Integer[1] { let x = {| 2}; $x->eval(); }".to_owned()
                ),
            ]
        );
    }

    #[test]
    fn a_head_is_a_declaration_only_at_brace_depth_zero_and_a_declaration_s_position() {
        // a property named `function` and a profile's `Class` stereotype sit inside braces; `Class` as a type name
        // follows a `:` -- none is a declaration; `Class::x` after a `;` is a path, not a class
        let text = "Class a::A { function: String[1]; }\nProfile a::P { stereotypes: [Class]; }\n\
                    function a::f(c: Class<Any>[1]): Integer[1] { 1 }\nClass::x;";
        let found: Vec<&str> = extents(text).into_iter().map(|(k, _)| k).collect();
        assert_eq!(found, vec!["Class", "Profile", "function"]);
        // a section's header lexes to nothing: a declaration after a block ends' `}` is one, whatever the header
        assert_eq!(extents("Class a::A {}\n###Pure\nClass a::B {}").len(), 2);
    }

    #[test]
    fn a_reader_s_error_and_an_unterminated_native_are_the_answer() {
        let bad = u("Class a::A { x String[1]; }");
        let e = declaration_extents(&bad, Dialect::LegendPlatform).unwrap_err();
        assert!(e.is_parse_exception(), "{e:?}");
        let open = u("native function a::n(): String[1]");
        let e = declaration_extents(&open, Dialect::LegendPlatform).unwrap_err();
        assert_eq!(e.class, "java.lang.IllegalStateException");
        assert_eq!(
            e.message.map(|m| String::from_utf16_lossy(m.units())).as_deref(),
            Some("a native declaration without ';' at token 0")
        );
    }

    #[test]
    fn known_sections_are_the_registry_s_built_in_half() {
        let known = known_sections();
        // 25 the walk reads itself, and main e1ec68ff6f's two registered grammars the walk refuses under the swap
        // (###Lakehouse, ###DataProduct: model_parser.rs, SWAP_REFUSED_SECTIONS)
        assert_eq!(known.len(), 27, "{known:?}");
        for s in [
            "Pure",
            "Mapping",
            "Relational",
            "Data",
            "Connection",
            "Runtime",
            "Service",
            "Diagram",
            "Text",
        ] {
            assert!(known.contains(&s), "{s}");
        }
        assert!(!known.contains(&"Toy"));
    }
}

/// `PmcdParser.parseSections(text)` at `dialect` (main's entry is the engine's): the records `PmcdParser.parse` answers
/// -- every element in section order, then the section index -- and, for each section of that index in order, the
/// path of every element it parsed (`DocElement.path`; `None` where the engine's walkers register null), from which
/// the shim cuts the flat elements back into main's `DocSection`s. No overlay grammar is registered: at the engine's
/// dialect the walk refuses an unknown section before any is consulted. The error is the model door's.
pub fn sections(text: &[u16], dialect: Dialect) -> Answer<(PmcdParserParsed, Vec<Vec<Option<JStr>>>)> {
    crate::model_parser::parse_with_section_paths(text, dialect).map_err(JavaError::placed)
}

/// `SectionGrammarRegistry.build()`'s built-in registrations, in main's order (the map `all()` answers is a
/// `LinkedHashMap`): the four stand-ins, the real grammars, the activator family, the tail grammars, `Diagram`.
const REGISTRY_ORDER: &[&str] = &[
    "Pure",
    "Mapping",
    "Relational",
    "Data",
    "Connection",
    "Runtime",
    "Service",
    "QueryPostProcessor",
    "DataSpace",
    "Persistence",
    // main e1ec68ff6f: registered here, lexable; the walk refuses both under the swap (ruling 71)
    "Lakehouse",
    "DataProduct",
    "Snowflake",
    "MemSql",
    "BigQuery",
    "HostedService",
    "FunctionJar",
    "Text",
    "GenerationSpecification",
    "FileGeneration",
    "Deephaven",
    "MongoDB",
    "DataQualityValidation",
    "Elasticsearch",
    "ExternalFormat",
    "ServiceStore",
    "Diagram",
];

/// `SectionGrammarRegistry.all()`'s built-in half: each section the walk reads with a grammar of its own
/// ([`known_sections`]), in main's registration order, with its grammar's `lexable()` -- whether the lexer reads the
/// section's content ([`LEXABLE_SECTIONS`]; main's `LexerRegistryAgreementTest` holds the two equal).
pub fn built_in_sections() -> Vec<(&'static str, bool)> {
    REGISTRY_ORDER
        .iter()
        .map(|&name| (name, LEXABLE_SECTIONS.contains(&name)))
        .collect()
}

/// Which of `SpecParser`'s token entries a call is.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TokenEntry {
    /// `SpecParser.parse(tokens, dialect)`: one value specification.
    Spec,
    /// `SpecParser.parseCodeBlock(tokens, spanSourceId, dialect)`.
    Block,
    /// `SpecParser.parseInstanceData(tokens, spanSourceId, dialect)`.
    InstanceData,
    /// `SpecParser.parseTestValue(tokens, dialect)` (main at `e1ec68ff6f`; stage R, T1): a test's value, the
    /// grammar's `primitiveValue`.
    TestValue,
}

/// A caller's token stream as the shim packs it into a door's text: a header line of decimal numbers separated by
/// single spaces -- the token count `n`, the length of the span source id in UTF-16 units, the stream's line shift
/// (Java's `linesUp`, main at `e1ec68ff6f`: the lines every position is reported above its place; 0 but for a range
/// lexed with a shift, an aggregate's lambda), then `n` triples of a token's type ordinal (Java's
/// `TokenType.ordinal()`, this crate's [`TokenType::BY_ORDINAL`] index), start and end offsets -- a line feed, the
/// span source id, and the stream's whole source. The tokens, the span source id, the source and the line shift; or
/// what is wrong with the packing.
pub fn unpack_tokens(packed: &[u16]) -> Result<(Vec<Token>, JStr, &[u16], usize), String> {
    let line_end = packed
        .iter()
        .position(|&c| c == u16::from(b'\n'))
        .ok_or("the packed tokens have no header line")?;
    let mut numbers = Vec::new();
    for field in packed[..line_end].split(|&c| c == u16::from(b' ')) {
        let mut n: usize = 0;
        if field.is_empty() {
            return Err("an empty number in the packed tokens' header".to_owned());
        }
        for &c in field {
            let digit = (c as u32).wrapping_sub(u32::from(b'0'));
            if digit > 9 {
                return Err("the packed tokens' header holds a character that is no digit".to_owned());
            }
            n = n
                .checked_mul(10)
                .and_then(|n| n.checked_add(digit as usize))
                .ok_or("a number of the packed tokens' header overflows")?;
        }
        numbers.push(n);
    }
    if numbers.len() < 3 || numbers.len() != 3 + 3 * numbers[0] {
        return Err("the packed tokens' header does not hold its count's triples".to_owned());
    }
    let rest = &packed[line_end + 1..];
    if numbers[1] > rest.len() {
        return Err("the packed tokens' span source id runs past the text".to_owned());
    }
    let (span, source) = rest.split_at(numbers[1]);
    let mut tokens = Vec::with_capacity(numbers[0]);
    // (the header's check above: the triples are whole)
    for t in numbers[3..].as_chunks::<3>().0 {
        let ty = *TokenType::BY_ORDINAL
            .get(t[0])
            .ok_or_else(|| format!("no token type has the ordinal {}", t[0]))?;
        if t[1] > t[2] || t[2] > source.len() || t[2] > u32::MAX as usize {
            return Err(format!(
                "a token [{}, {}) outside its source of {}",
                t[1],
                t[2],
                source.len()
            ));
        }
        tokens.push(Token::new(ty, t[1], t[2]));
    }
    // no line is reported above the first: the shift is at most the line breaks before the stream's first token (an
    // empty stream's: before the source's end, where a refusal of it is placed)
    let lines_up = numbers[2];
    let first = tokens.first().map_or(source.len(), Token::start);
    let lines_above = source[..first].iter().filter(|&&c| c == u16::from(b'\n')).count();
    if lines_up > lines_above {
        return Err(format!(
            "a line shift of {lines_up} over a stream that starts {lines_above} lines down"
        ));
    }
    Ok((tokens, JStr(span.to_vec()), source, lines_up))
}

/// One of `SpecParser`'s token entries: the tokens a Java caller lexed ([`TokenStream::of_tokens`]: a window over the
/// source their offsets index), read by the expression parser exactly as the model walk reads an element's body --
/// `SpecParser.parse(tokens, dialect)` as a one-statement list. The error is the one the text doors answer
/// ([`JavaError::placed`]): a `ParseException` where Java raises one, and a refusal of what Java answers with a raw
/// JDK exception (PARITY row 3: an impossible date with a zone, main's `java.time.DateTimeException`; and rows 6, 8,
/// 9, 83, 84 and 86, main's `NumberFormatException`, `IllegalArgumentException` and index exceptions) PLACED as the
/// `ParseException` `SpecParser.parse(String)` gives for the same text (the coordinator's call 3 on the parser gate,
/// 2026-12-21; crash-to-error differences, listed in rust/lite-front/PARITY.md under its table). No caller of main's
/// recovers from a `ParseException` around a token entry (measured at main's pin 5947f98e7b: `ElementParser`,
/// `MappingProtocolParser`, the section grammars and the ide package hold no such catch; spec's `PreludeGenerator`
/// rethrows it as an `IllegalStateException`), so no text main crashes on becomes one a caller reads on.
pub fn token_entry(
    source: &[u16],
    tokens: Vec<Token>,
    lines_up: usize,
    span_source_id: JStr,
    dialect: Dialect,
    entry: TokenEntry,
) -> Answer<Vec<ValueSpecification>> {
    let stream = TokenStream::of_tokens(source, tokens, lines_up);
    match entry {
        TokenEntry::Spec => crate::spec_parser::parse_tokens(&stream, dialect).map(|v| vec![v]),
        TokenEntry::TestValue => crate::spec_parser::parse_test_value_tokens(&stream, dialect).map(|v| vec![v]),
        TokenEntry::Block => crate::spec_parser::parse_code_block_tokens(&stream, span_source_id, dialect),
        TokenEntry::InstanceData => crate::spec_parser::parse_instance_data(&stream, span_source_id, dialect),
    }
    .map_err(JavaError::placed)
}
