// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The expression parser (core/'s `com.legend.parser.SpecParser`, with what it reaches: `NumberLiterals`,
//! `IslandScan`, `QuotedSpecParser`'s folds, `protocol.CaretSpecials`, `TdsLiteral.of`, `AppliedFunction
//! .tableReference`), held to the Java parser's every answer by `front_parser_differential_test`
//! (docs/rust-port/PHASE2.md §4 step 3).
//!
//! Its levels are Java's: [`SpecParser::parse_combined_expression`] (the engine's combined loop over boolean and
//! arithmetic parts, folded by [`crate::operator_parts`] with its accumulator-threading quirks), then
//! [`SpecParser::parse_expression`] (the postfix loop and one trailing `==`/`!=`), then
//! [`SpecParser::parse_unary_and_primary`]. Each error is the exception Java throws, by class and message, a
//! `ParseException` at Java's position; the two places Java recovers from one (`tryTypedColSpec`, the quoted tree's
//! `parseTree`) recover from a `ParseException` alone, as Java's `catch (ParseException e)` does.
//!
//! The quoted grammar (`compileLegendGrammar('...')`) folds its payload with the model parser
//! (`QuotedSpecParser.foldGrammar` re-enters `PmcdParser`, here [`crate::model_parser::parse`]).

// The generated records hold their record-typed list elements boxed (`Vec<Box<T>>`), so the readers build that.
#![allow(clippy::vec_box)]

use crate::cursor::{
    Cursor, ElementCursor, R, is_fqn_segment_token, is_identifier_token, place_at, refused_at, throw_at,
};
use crate::doors::{Answer, Dialect, JavaError};
use crate::jcat;
use crate::jnum::{parse_double, parse_long};
use crate::jtypes::{BigDecimal, JStr, JValue};
use crate::lexer::{TokenStream, TokenType, tokenize};
use crate::nodes::{
    IntoList, Span, applied, applied_full, boxed, collection, concrete, cstring, infix, lambda, list_of, name_ref,
    property, ptr, variable, vs_fn, vs_var,
};
use crate::operator_parts::{ArithPart, BoolPart, arithmetic_part, boolean_part};
use crate::records::{
    AppliedFunction, CBoolean, CByteArray, CDate, CDecimal, CFloat, CInteger, CLatestDate, CString, CTime, ColSpec,
    ColSpecArray, ColumnInstance, Element, EnumValue, GqlIsland, GraphFetchLiteral, GraphFetchLiteralNode,
    GraphFetchLiteralSubTypeNode, IslandLanguage, KeyExpression, LambdaFunction, Multiplicity, NewInstance,
    NewInstanceCast, NewInstanceKeyBinding, PStereotype, PTaggedValue, PathLiteral, PathLiteralPathArg,
    PathLiteralPathArgCollectionArg, PathLiteralPathArgDateArg, PathLiteralPathArgEnumArg, PathLiteralPathArgIntArg,
    PathLiteralPathArgLatest, PathLiteralPathArgStrArg, PathLiteralSegment, QuotedGrammarCall, QuotedTreeCall,
    SourceInfo, SqlIsland, TdsLiteral, TypeAnnotation, TypeAnnotationMultiplicityRef, TypeAnnotationNamed,
    TypeAnnotationRelationShape, TypeAnnotationRelationShapeColumn, TypeAnnotationWildcard, TypeExpression,
    TypeExpressionGeneric, ValueSpecification, Variable,
};
use crate::temporal::{TemporalError, parse_date, parse_time};
use crate::ustr::{
    self, ends_with, eq, index_of, index_of_units, last_index_of, last_index_of_str, starts_with, strip, trim, u,
};
use lite_javacompat::character::{is_digit, is_letter, is_letter_or_digit, is_whitespace};
use std::collections::HashMap;
use std::iter::once;
use std::sync::Arc;

use TokenType as T;
use ValueSpecification as VS;

/// `SpecParser.parse(source, dialect)`: lexed, one program line, the whole input consumed.
pub fn parse(text: &[u16], dialect: Dialect) -> Answer<ValueSpecification> {
    let tokens = tokenize(text);
    parse_tokens(&tokens, dialect)
}

/// `SpecParser.parse(tokens, dialect)`: a stream (or a slice of a larger file's) as one value specification.
pub fn parse_tokens(tokens: &TokenStream<'_>, dialect: Dialect) -> Answer<ValueSpecification> {
    SpecParser::new(tokens, JStr::default(), dialect, false).whole_line()
}

/// `SpecParser.parseTestValue(tokens, dialect)` (main at `e1ec68ff6f`, `SpecParser.java:312-394`; stage R, T1): a
/// test's value, the whole of `tokens`, as the grammar's `primitiveValue` has it -- a literal, a signed number (ONE
/// literal), an enumeration's value, `toBytes('...')`, or a list of those. The engine's grammar reads nothing else
/// there and refuses at the token where the value stopped; lite's and the platform's read any expression, from the
/// stream's first token again. What the value's own readers raise passes at every dialect.
pub fn parse_test_value_tokens(tokens: &TokenStream<'_>, dialect: Dialect) -> Answer<ValueSpecification> {
    crate::stack::check();
    let mut parser = SpecParser::new(tokens, JStr::default(), dialect, false);
    if let Some(value) = parser.primitive_value()?
        && parser.at_end()
    {
        return Ok(value);
    }
    if dialect.refuses_lite_extensions() {
        return Err(parser.error(jcat!(
            "a test's value is a literal, an enumeration's value or a list of them: unexpected ",
            parser.safe_text()
        )));
    }
    parse_tokens(tokens, dialect)
}

/// `SpecParser.parseLambda(source, dialect)`: at `dialect` (the level its door names: main's J21 of the edge audit,
/// 2026-11-17, merged 2026-11-30 at `8d6bc27c5`, stage B -- the product's lambda door reads lite's one grammar, the
/// level-less door legend-engine's); a text that is not a lambda becomes a parameterless one spanning all its tokens.
pub fn parse_lambda(text: &[u16], dialect: Dialect) -> Answer<LambdaFunction> {
    crate::stack::check();
    let tokens = tokenize(text);
    let mut parser = SpecParser::new(&tokens, JStr::default(), dialect, false);
    parser.lambda_text = true;
    match parser.whole_line()? {
        // the answer's own node, just built: a move, not a copy
        VS::LambdaFunction(lf) => Ok(Arc::unwrap_or_clone(lf)),
        v => Ok(lambda([], [v], parser.span(0, parser.pos - 1))),
    }
}

/// Where the engine's navigation grammar stops in a `#/.../#` literal (`DIVIDE genericType (propertyWithParameters)* (name)?`,
/// the type a `path? identifier`, a segment a word with an optional balanced argument list): the offset into the literal, none
/// when it reads to the closing `#` (the user's ruling 18 of 2026-11-09, docs/rust-port/PHASE2.md section 6).
fn path_literal_stop(text: &[u16]) -> Option<usize> {
    crate::stack::check();
    let end = text.len() - 1;
    let word = |c: u16| c < 128 && ((c as u8).is_ascii_alphanumeric() || c == ch(b'_') || c == ch(b'$'));
    let blank = |c: u16| c == ch(b' ') || c == ch(b'\t') || c == ch(b'\n') || c == ch(b'\r');
    let mut p = 2;
    let skip = |p: &mut usize| {
        while *p < end && blank(text[*p]) {
            *p += 1;
        }
    };
    let read_word = |p: &mut usize| {
        let from = *p;
        if *p < end && text[*p] == ch(b'\'') {
            *p += 1;
            while *p < end && text[*p] != ch(b'\'') {
                *p += 1;
            }
            if *p < end {
                *p += 1;
                return true;
            }
            *p = from;
            return false;
        }
        while *p < end && word(text[*p]) {
            *p += 1;
        }
        *p > from
    };
    loop {
        skip(&mut p);
        if !read_word(&mut p) {
            return Some(p);
        }
        skip(&mut p);
        if p + 1 < end && text[p] == ch(b':') && text[p + 1] == ch(b':') {
            p += 2;
            continue;
        }
        break;
    }
    loop {
        skip(&mut p);
        if p >= end {
            return None;
        }
        if text[p] == ch(b'!') {
            p += 1;
            skip(&mut p);
            if !read_word(&mut p) {
                return Some(p);
            }
            skip(&mut p);
            return (p < end).then_some(p);
        }
        if text[p] != ch(b'/') {
            return Some(p);
        }
        p += 1;
        skip(&mut p);
        if !read_word(&mut p) {
            return Some(p);
        }
        skip(&mut p);
        if p < end && text[p] == ch(b'(') {
            let mut depth = 0;
            while p < end {
                if text[p] == ch(b'(') {
                    depth += 1;
                } else if text[p] == ch(b')') {
                    depth -= 1;
                    if depth == 0 {
                        p += 1;
                        break;
                    }
                }
                p += 1;
            }
        }
    }
}

/// `SpecParser.parseCodeBlock(source, dialect)`: a `;`-separated block, the whole input consumed.
pub fn parse_code_block(text: &[u16], dialect: Dialect) -> Answer<Vec<ValueSpecification>> {
    let tokens = tokenize(text);
    parse_code_block_tokens(&tokens, JStr::default(), dialect)
}

/// `SpecParser.parseCodeBlock(tokens, spanSourceId, dialect)`.
pub fn parse_code_block_tokens(
    tokens: &TokenStream<'_>,
    span_source_id: JStr,
    dialect: Dialect,
) -> Answer<Vec<ValueSpecification>> {
    code_block(SpecParser::new(tokens, span_source_id, dialect, false))
}

/// `SpecParser.parseInstanceData`: a model store's instances, read as legend-engine's model-data walker reads them.
pub fn parse_instance_data(
    tokens: &TokenStream<'_>,
    span_source_id: JStr,
    dialect: Dialect,
) -> Answer<Vec<ValueSpecification>> {
    code_block(SpecParser::new(tokens, span_source_id, dialect, true))
}

fn code_block(mut parser: SpecParser<'_, '_>) -> Answer<Vec<ValueSpecification>> {
    crate::stack::check();
    let stmts = parser.parse_code_block_until(None)?;
    if !parser.at_end() {
        return Err(parser.error(jcat!(
            "trailing tokens after code block: ",
            parser.peek(),
            " ('",
            parser.safe_text(),
            "')"
        )));
    }
    Ok(stmts)
}

/// The parser's state: its cursor, its dialect level, the let-bound string constants in scope (innermost last; a
/// `None` value is Java's `SHADOW`, a name bound to no constant), and the statement owing its sequence a `;`.
pub struct SpecParser<'t, 's> {
    tokens: &'t TokenStream<'s>,
    pos: usize,
    dialect: Dialect,
    span_source_id: JStr,
    instance_data: bool,
    const_strings: Vec<HashMap<Vec<u16>, Option<Vec<u16>>>>,
    owing_statement: Option<usize>,
    /// The text is a `lambda` door's: the engine's wrapper writes its closing token on the line below it.
    lambda_text: bool,
}

impl<'s> Cursor<'s> for SpecParser<'_, 's> {
    fn reads_an_expression(&self) -> bool {
        true
    }

    fn tokens(&self) -> &TokenStream<'s> {
        self.tokens
    }
    fn pos(&self) -> usize {
        self.pos
    }
    fn set_pos(&mut self, pos: usize) {
        self.pos = pos;
    }
    fn dialect(&self) -> Dialect {
        self.dialect
    }
    fn span_source_id(&self) -> JStr {
        self.span_source_id.clone()
    }
}

/// What stops main's accessor recognizer (`parseAccessor`): an `IllegalArgumentException`, which its caller places
/// with the island's words, or anything else thrown, which passes as it is.
enum AccessorStop {
    IllegalArgument(JStr),
    Thrown(JavaError),
}

/// `AccessPointValues.refused(text, from)`: the text at `from`, to the next comma, is no value.
fn access_point_refused(text: &[u16], from: usize) -> AccessorStop {
    let end = text[from..]
        .iter()
        .position(|&c| c == ch(b','))
        .map_or(text.len(), |p| from + p);
    AccessorStop::IllegalArgument(jcat!(
        "'",
        strip(&text[from..end]),
        "' is not a value: write a literal (%2026-12-22, 'C1', 5, true), a variable ($day), an enumeration's value \
         (a::Side.BUY) or a list of these ([1, 2])"
    ))
}

/// What `IslandScan.scanScalar` read.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum ScalarKind {
    Skip,
    Latest,
    Date,
    Int,
    Numericish,
    String,
    Bool,
    Var,
    Enum,
    Other,
}

/// `IslandScan.Scalar`: the kind's strings (`a`, `b`), an integer's value, the inclusive span `s..=e` and where the
/// caller resumes.
struct Scalar {
    kind: ScalarKind,
    a: Vec<u16>,
    b: Vec<u16>,
    int_value: i64,
    s: isize,
    e: isize,
    next: isize,
}

impl Scalar {
    fn of(kind: ScalarKind, a: &[u16], b: &[u16], int_value: i64, s: isize, e: isize, next: isize) -> Scalar {
        Scalar {
            kind,
            a: a.to_vec(),
            b: b.to_vec(),
            int_value,
            s,
            e,
            next,
        }
    }
}

/// One of the combined loop's two threaded results: still the loop's first expression, or a part's node.
enum Acc {
    Expr,
    Node(ValueSpecification),
}

fn is_arithmetic_op(t: TokenType) -> bool {
    matches!(
        t,
        T::PLUS
            | T::MINUS
            | T::STAR
            | T::DIVIDE
            | T::LESS_THAN
            | T::LESS_OR_EQUAL
            | T::GREATER_THAN
            | T::GREATER_OR_EQUAL
    )
}

fn opens_milestoning_literal(t: TokenType) -> bool {
    t == T::LATEST_DATE || t == T::DATE || t == T::DOLLAR
}

fn is_lambda_body_terminator(t: TokenType) -> bool {
    t == T::PAREN_CLOSE || t == T::COMMA || t == T::BRACKET_CLOSE || t == T::BRACE_CLOSE
}

fn ch(b: u8) -> u16 {
    u16::from(b)
}

fn is_quoted(raw: &[u16]) -> bool {
    raw.len() >= 2 && raw[0] == ch(b'\'') && raw[raw.len() - 1] == ch(b'\'')
}

/// `Protocol.unquotePath`, its short unicode escape PARITY row 9's refusal.
fn unquoted(path: &[u16]) -> R<JStr> {
    crate::cursor::unquote_path_iae(path).map(JStr)
}

/// Whether a number's exponent letter comes straight after a point (`1.ed`, `1.e+d`).
fn point_before_exponent(text: &[u16]) -> bool {
    match text.iter().position(|&c| c == ch(b'e') || c == ch(b'E')) {
        Some(e) => e > 0 && text[e - 1] == ch(b'.'),
        None => false,
    }
}

impl<'t, 's> SpecParser<'t, 's> {
    fn new(tokens: &'t TokenStream<'s>, span_source_id: JStr, dialect: Dialect, instance_data: bool) -> Self {
        crate::stack::check();
        SpecParser {
            tokens,
            pos: 0,
            dialect,
            span_source_id,
            instance_data,
            const_strings: vec![HashMap::new()],
            owing_statement: None,
            lambda_text: false,
        }
    }

    /// `constString(name)`: the innermost scope's binding wins; a shadow binds no constant.
    fn const_string(&self, name: &[u16]) -> Option<Vec<u16>> {
        for scope in self.const_strings.iter().rev() {
            if let Some(v) = scope.get(name) {
                return v.clone();
            }
        }
        None
    }

    fn push_const_scope(&mut self, params: &[Variable]) {
        let mut scope = HashMap::new();
        for p in params {
            scope.insert(p.name.0.clone(), None);
        }
        self.const_strings.push(scope);
    }

    /// `primitiveValue()`: the value at the cursor; `None` where there is none, the cursor at the token that is not
    /// its.
    fn primitive_value(&mut self) -> R<Option<ValueSpecification>> {
        crate::stack::check();
        let open = self.pos;
        if !self.match_tok(T::BRACKET_OPEN)? {
            return self.primitive_value_atomic();
        }
        let mut values = Vec::new();
        if !self.match_tok(T::BRACKET_CLOSE)? {
            loop {
                match self.primitive_value_atomic()? {
                    Some(value) => values.push(value),
                    None => return Ok(None),
                }
                if !self.match_tok(T::COMMA)? {
                    break;
                }
            }
            if !self.match_tok(T::BRACKET_CLOSE)? {
                return Ok(None);
            }
        }
        Ok(Some(collection(values, self.span(open, self.pos - 1))))
    }

    /// `primitiveValueAtomic()`: a literal, a signed integer or float as one literal, or a named value.
    fn primitive_value_atomic(&mut self) -> R<Option<ValueSpecification>> {
        crate::stack::check();
        if self.at_end() {
            return Ok(None);
        }
        let from = self.pos;
        Ok(Some(match self.peek() {
            T::INTEGER => VS::CInteger(Arc::new(self.parse_integer()?)),
            T::FLOAT => self.parse_float()?,
            T::DECIMAL => VS::CDecimal(Arc::new(self.parse_decimal()?)),
            T::STRING => VS::CString(Arc::new(self.parse_string()?)),
            T::DOC_STRING => self.parse_doc_string()?,
            T::TRUE => self.consume_boolean(true),
            T::FALSE => self.consume_boolean(false),
            T::DATE => self.parse_date_or_date_time()?,
            T::STRICTTIME => self.parse_strict_time()?,
            sign @ (T::MINUS | T::PLUS) => {
                self.pos += 1;
                let number = match self.peek() {
                    _ if self.at_end() => return Ok(None),
                    T::INTEGER => VS::CInteger(Arc::new(self.parse_integer()?)),
                    T::FLOAT => self.parse_float()?,
                    _ => return Ok(None),
                };
                signed_literal(number, sign == T::MINUS, self.span(from, self.pos - 1))
            }
            _ => return self.named_primitive_value(),
        }))
    }

    /// `namedPrimitiveValue()`: `toBytes('...')` (the string's UTF-8 in Base64, spanning the call), or an
    /// enumeration's value (`my::E.A`, the wire's `enumValue` node: no span of the enumeration alone); `None` where
    /// neither stands.
    fn named_primitive_value(&mut self) -> R<Option<ValueSpecification>> {
        crate::stack::check();
        let from = self.pos;
        if !is_fqn_segment_token(self.peek()) {
            return Ok(None);
        }
        if eq(&self.safe_text(), "toBytes") && self.peek_at(1) == T::PAREN_OPEN {
            self.pos += 2;
            let decoded = self.consume_string_literal("toBytes")?;
            self.expect(T::PAREN_CLOSE)?;
            return Ok(Some(VS::CByteArray(Arc::new(CByteArray {
                value: JStr::from(crate::jtypes::base64_of_utf8(&decoded)),
                pos: self.span(from, self.pos - 1),
            }))));
        }
        let enumeration = unquoted(&self.parse_qualified_name()?)?;
        if !self.match_tok(T::DOT)? {
            return Ok(None);
        }
        let value = JStr(self.parse_identifier()?);
        Ok(Some(VS::EnumValue(Arc::new(EnumValue {
            full_path: enumeration,
            value,
            enumeration_pos: None,
            pos: self.span(from, self.pos - 1),
            node: true,
        }))))
    }

    fn whole_line(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let result = self.parse_program_line()?;
        if !self.at_end() {
            return Err(self.error(jcat!(
                "trailing tokens after expression: ",
                self.peek(),
                " ('",
                self.safe_text(),
                "')"
            )));
        }
        Ok(result)
    }

    // -------------------------------------------------------------------- statements

    /// One statement: a `let` (only here) or a combined expression.
    fn parse_program_line(&mut self) -> R<ValueSpecification> {
        if !self.at_end() && self.peek() == T::LET {
            return self.parse_let_expression().map(vs_fn);
        }
        self.parse_combined_expression()
    }

    /// `let name = value` as `letFunction(CString(name), value)`, spanning the statement; a value that folds to a
    /// string constant recorded in the innermost scope.
    fn parse_let_expression(&mut self) -> R<AppliedFunction> {
        crate::stack::check();
        let let_tok = self.pos;
        self.pos += 1;
        let var_name: Vec<u16> = if !self.at_end() && self.peek() == T::STRING {
            self.parse_string()?.value.0
        } else if !self.at_end() && is_fqn_segment_token(self.peek()) {
            let n = self.text().to_vec();
            self.pos += 1;
            n
        } else {
            return Err(self.error_str("expected variable name after 'let'"));
        };
        self.expect_with(T::EQUAL, || jcat!("expected '=' after 'let ", var_name, "'"))?;
        let value = self.parse_combined_expression()?;
        let constant = fold_string_concat(&value, &|n: &[u16]| self.const_string(n));
        self.const_strings
            .last_mut()
            .expect("a scope is always open")
            .insert(var_name.clone(), constant);
        Ok(applied(
            JStr::from("letFunction"),
            [cstring(JStr(var_name), None), value],
            self.span(let_tok, self.pos - 1),
        ))
    }

    /// `parseCodeBlockUntil(terminator)`: statements to the terminator (not consumed) or the end; a lone statement's
    /// `;` optional, a multi-statement body's every one required.
    fn parse_code_block_until(&mut self, terminator: Option<TokenType>) -> R<Vec<ValueSpecification>> {
        crate::stack::check();
        let mut stmts = Vec::new();
        if self.at_terminator(terminator) {
            return Ok(stmts);
        }
        let mut last_terminated = false;
        let enclosing = self.owing_statement;
        self.owing_statement = None; // the first statement's ';' is optional
        let r = self.code_block_statements(terminator, &mut stmts, &mut last_terminated);
        self.owing_statement = enclosing;
        r?;
        if stmts.len() > 1 && !last_terminated && self.at_terminator(terminator) {
            return Err(self.error_str("Unexpected token"));
        }
        Ok(stmts)
    }

    fn code_block_statements(
        &mut self,
        terminator: Option<TokenType>,
        stmts: &mut Vec<ValueSpecification>,
        last_terminated: &mut bool,
    ) -> R<()> {
        crate::stack::check();
        stmts.push(self.parse_program_line()?);
        while !self.at_end() && self.peek() == T::SEMI_COLON {
            self.pos += 1;
            *last_terminated = true;
            if self.at_terminator(terminator) {
                break;
            }
            self.owing_statement = Some(self.pos); // a later statement: its ';' is required
            stmts.push(self.parse_program_line()?);
            *last_terminated = false;
        }
        Ok(())
    }

    fn at_terminator(&self, terminator: Option<TokenType>) -> bool {
        if self.at_end() {
            return true;
        }
        terminator.is_some_and(|t| self.peek() == t)
    }

    // -------------------------------------------------------------------- operators

    /// The engine's `combinedExpression` loop.
    fn parse_combined_expression(&mut self) -> R<ValueSpecification> {
        let e = self.parse_expression()?;
        self.parse_combined_parts(e)
    }

    /// The combined expression's parts after its first expression: same-kind parts accumulate and flush when the
    /// other kind (or the end) arrives, each group folding over the OTHER kind's latest result.
    fn parse_combined_parts(&mut self, expr: ValueSpecification) -> R<ValueSpecification> {
        crate::stack::check();
        let mut first = Some(expr);
        let mut arth: Vec<ArithPart> = Vec::new();
        let mut bools: Vec<BoolPart> = Vec::new();
        let mut bool_result = Acc::Expr;
        let mut arith_result = Acc::Expr;
        let take = |acc: Acc, first: &mut Option<ValueSpecification>| match acc {
            Acc::Expr => first.take().expect("the first expression is folded once"),
            Acc::Node(v) => v,
        };
        while !self.at_end() {
            let t = self.peek();
            if is_arithmetic_op(t) {
                if !bools.is_empty() {
                    let input = take(std::mem::replace(&mut arith_result, Acc::Expr), &mut first);
                    bool_result = Acc::Node(vs_fn(boolean_part(std::mem::take(&mut bools), input)));
                }
                arth.push(self.parse_arithmetic_part_context()?);
            } else if t == T::AND || t == T::OR {
                if !arth.is_empty() {
                    let input = take(std::mem::replace(&mut bool_result, Acc::Expr), &mut first);
                    arith_result = Acc::Node(vs_fn(arithmetic_part(std::mem::take(&mut arth), input)));
                }
                bools.push(self.parse_boolean_part_context()?);
            } else {
                break;
            }
        }
        if !arth.is_empty() {
            return Ok(vs_fn(arithmetic_part(arth, take(bool_result, &mut first))));
        }
        if !bools.is_empty() {
            return Ok(vs_fn(boolean_part(bools, take(arith_result, &mut first))));
        }
        Ok(first.expect("no part folded the first expression"))
    }

    /// The postfix loop (`.`, `->`, `[`), then one `==`/`!=`/`<>`.
    fn parse_expression(&mut self) -> R<ValueSpecification> {
        let _level = self.descend();
        let mut expr = self.parse_unary_and_primary()?;
        while !self.at_end() {
            match self.peek() {
                T::DOT => expr = self.parse_dot_postfix(expr)?,
                T::ARROW => expr = vs_fn(self.parse_arrow_postfix(expr)?),
                T::BRACKET_OPEN => expr = self.parse_bracket_postfix(expr)?,
                _ => break,
            }
        }
        if !self.at_end() {
            let t = self.peek();
            if t == T::NOT_EQUAL && self.dialect.refuses_platform_dialect() {
                return Err(self.error_str("Unexpected token '<>'"));
            }
            if t == T::TEST_EQUAL || t == T::TEST_NOT_EQUAL || t == T::NOT_EQUAL {
                let op_tok = self.pos;
                self.pos += 1;
                let right = self.parse_combined_arithmetic_only()?;
                let eq = infix(JStr::from("equal"), [expr, right], self.span(op_tok, op_tok));
                expr = if t == T::TEST_EQUAL {
                    vs_fn(eq)
                } else {
                    vs_fn(infix(JStr::from("not"), [vs_fn(eq)], self.span(op_tok, op_tok)))
                };
            }
        }
        Ok(expr)
    }

    /// One unary prefix (`!`, `-`, `+`) over a postfix-aware operand, or a primary.
    fn parse_unary_and_primary(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        if !self.at_end() {
            let t = self.peek();
            if t == T::NOT {
                let not_tok = self.pos;
                self.pos += 1;
                let operand = self.parse_expression()?;
                return Ok(vs_fn(applied(
                    JStr::from("not"),
                    [operand],
                    self.span(not_tok, self.pos - 1),
                )));
            }
            if t == T::MINUS {
                let op_tok = self.pos;
                self.pos += 1;
                if self.instance_data && self.peek_is_number() {
                    let n = self.parse_number()?;
                    return Ok(signed_literal(n, true, self.span(op_tok, self.pos - 1)));
                }
                // -5 RomanLength~Pes: the sign belongs to the unit literal's number
                if self.peek_is_number() && self.unit_path_end(self.pos + 1).is_some() {
                    let n = self.parse_number()?;
                    return self.unit_literal(vs_fn(infix(JStr::from("minus"), [n], self.span(op_tok, op_tok))));
                }
                let operand = self.parse_expression()?;
                return Ok(vs_fn(infix(JStr::from("minus"), [operand], self.span(op_tok, op_tok))));
            }
            if t == T::PLUS {
                let op_tok = self.pos;
                self.pos += 1;
                if self.instance_data && self.peek_is_number() {
                    let n = self.parse_number()?;
                    return Ok(signed_literal(n, false, self.span(op_tok, self.pos - 1)));
                }
                let operand = self.parse_expression()?;
                return Ok(vs_fn(infix(JStr::from("plus"), [operand], self.span(op_tok, op_tok))));
            }
        }
        self.parse_primary()
    }

    fn peek_is_number(&self) -> bool {
        matches!(self.peek(), T::INTEGER | T::FLOAT | T::DECIMAL)
    }

    /// The number at the cursor: an integer, a float or a decimal.
    fn parse_number(&mut self) -> R<ValueSpecification> {
        match self.peek() {
            T::INTEGER => self.parse_integer().map(|c| VS::CInteger(Arc::new(c))),
            T::FLOAT => self.parse_float(),
            _ => self.parse_decimal().map(|c| VS::CDecimal(Arc::new(c))),
        }
    }

    /// `combinedArithmeticOnly`: an `==`/`!=` right side, no boolean parts.
    fn parse_combined_arithmetic_only(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let expr = self.parse_expression()?;
        let mut parts = Vec::new();
        while !self.at_end() && is_arithmetic_op(self.peek()) {
            parts.push(self.parse_arithmetic_part_context()?);
        }
        Ok(if parts.is_empty() {
            expr
        } else {
            vs_fn(arithmetic_part(parts, expr))
        })
    }

    fn parse_arithmetic_part_context(&mut self) -> R<ArithPart> {
        crate::stack::check();
        let op = self.peek();
        let first_op = self.pos;
        let function = match op {
            T::PLUS => "plus",
            T::MINUS => "minus",
            T::STAR => "times",
            T::DIVIDE => "divide",
            T::LESS_THAN => "lessThan",
            T::LESS_OR_EQUAL => "lessThanEqual",
            T::GREATER_THAN => "greaterThan",
            T::GREATER_OR_EQUAL => "greaterThanEqual",
            // both callers test `is_arithmetic_op(self.peek())` first: these eight tokens
            _ => unreachable!("parseArithmeticPartContext on a token is_arithmetic_op refuses"),
        };
        if matches!(
            op,
            T::LESS_THAN | T::LESS_OR_EQUAL | T::GREATER_THAN | T::GREATER_OR_EQUAL
        ) {
            self.pos += 1;
            let rhs = self.parse_expression()?;
            return Ok(ArithPart {
                function,
                comparison: true,
                operands: vec![rhs],
                ctx_span: self.span(first_op, self.pos - 1),
            });
        }
        // a same-op run: greedy, one context
        let mut operands = Vec::new();
        while !self.at_end() && self.peek() == op {
            self.pos += 1;
            operands.push(self.parse_expression()?);
        }
        Ok(ArithPart {
            function,
            comparison: false,
            operands,
            ctx_span: self.span(first_op, self.pos - 1),
        })
    }

    fn parse_boolean_part_context(&mut self) -> R<BoolPart> {
        crate::stack::check();
        let function = if self.peek() == T::AND { "and" } else { "or" };
        let op_tok = self.pos;
        self.pos += 1;
        let operand = self.parse_expression()?;
        Ok(BoolPart {
            function,
            operand,
            op_span: self.span(op_tok, op_tok),
        })
    }

    // -------------------------------------------------------------------- primaries

    fn parse_primary(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        if self.at_end() {
            return Err(self.error_str("expected expression, got end of input"));
        }
        let t = self.peek();
        match t {
            T::INTEGER => {
                let n = self.parse_integer()?;
                self.unit_literal(VS::CInteger(Arc::new(n)))
            }
            T::FLOAT => {
                let n = self.parse_float()?;
                self.unit_literal(n)
            }
            T::DECIMAL => {
                let n = self.parse_decimal()?;
                self.unit_literal(VS::CDecimal(Arc::new(n)))
            }
            // a quoted name starts an expression when a call or path follows ('abs'($x), 'pkg'::f)
            T::STRING => {
                if self.peek_at(1) == T::PAREN_OPEN || self.peek_at(1) == T::PATH_SEPARATOR {
                    self.parse_qualified_name_start()
                } else {
                    self.parse_string().map(|c| VS::CString(Arc::new(c)))
                }
            }
            T::DOC_STRING => self.parse_doc_string(),
            T::TRUE => Ok(self.consume_boolean(true)),
            T::FALSE => Ok(self.consume_boolean(false)),
            T::DATE => self.parse_date_or_date_time(),
            T::STRICTTIME => self.parse_strict_time(),
            T::LATEST_DATE => {
                if self.dialect.holds_to_the_engines_walk() && !self.at_a_property_argument() {
                    return Err(self.unexpected());
                }
                Ok(self.parse_latest_date())
            }
            T::DOLLAR => self.parse_variable().map(vs_var),
            T::BRACKET_OPEN => self.parse_collection(),
            T::PAREN_OPEN => self.parse_parenthesised(),
            T::NEW_SYMBOL => self.parse_new_instance(),
            T::BRACE_OPEN => self.parse_lambda_function().map(|l| VS::LambdaFunction(Arc::new(l))),
            T::PIPE => self.parse_lambda_pipe().map(|l| VS::LambdaFunction(Arc::new(l))),
            T::TILDE => self.parse_column_builders().map(VS::ColumnInstance),
            // a fused mapping command token in expression position is an ordinary colspec of its name
            T::DISTINCT_CMD | T::FILTER_CMD | T::GROUP_BY_CMD | T::MAIN_TABLE_CMD | T::PRIMARY_KEY_CMD | T::SRC_CMD => {
                self.parse_tilde_command_col_spec()
                    .map(|c| VS::ColumnInstance(ColumnInstance::ColSpec(Arc::new(c))))
            }
            T::AT => self.parse_type_annotation().map(VS::TypeAnnotation),
            T::TDS_LITERAL => self.parse_tds_literal(),
            T::PATH_LITERAL => self.parse_island(Self::parse_path_literal),
            T::ISLAND_OPEN => self.parse_island(Self::parse_dsl),
            _ => {
                if is_identifier_token(t) {
                    // single-param shorthand 'x | body' (never across '::')
                    if self.pos + 1 < self.tokens.count() && self.tokens.ty(self.pos + 1) == T::PIPE {
                        return self
                            .parse_single_param_lambda()
                            .map(|l| VS::LambdaFunction(Arc::new(l)));
                    }
                    // typed 'x: Type[mult] | body', committed only when the whole pattern is there
                    if self.pos + 1 < self.tokens.count()
                        && self.tokens.ty(self.pos + 1) == T::COLON
                        && self.looks_like_typed_lambda_param()?
                    {
                        return self
                            .parse_single_param_lambda()
                            .map(|l| VS::LambdaFunction(Arc::new(l)));
                    }
                    return self.parse_qualified_name_start();
                }
                // a bare '::' in value position: the root package; as a caller ('::.all()') the engine's refusal
                if t == T::PATH_SEPARATOR {
                    self.advance()?;
                    if !self.at_end() && self.peek() == T::DOT {
                        return Err(self.error_str("Expected a non-empty function caller"));
                    }
                    return Ok(ptr(JStr::from("::"), self.span(self.pos - 1, self.pos - 1)));
                }
                Err(self.error(jcat!(
                    "unsupported expression token: ",
                    t,
                    " ('",
                    self.safe_text(),
                    "')"
                )))
            }
        }
    }

    // -------------------------------------------------------------------- number literals (NumberLiterals)

    /// `NumberLiterals.integer`: a long when it fits, else a `BigInteger` -- a lite extension the engine's dialect
    /// refuses.
    fn parse_integer(&mut self) -> R<CInteger> {
        crate::stack::check();
        let tok = self.pos;
        self.pos += 1;
        let text = self.tokens.text(tok);
        let span = self.span(tok, tok);
        match parse_long(text) {
            Ok(v) => Ok(CInteger {
                value: JValue::Long(v),
                pos: span,
            }),
            Err(_) => {
                if self.dialect.reads_for_syntax() {
                    return Ok(CInteger {
                        value: JValue::Long(0),
                        pos: span,
                    });
                }
                if self.dialect.refuses_lite_extensions() {
                    return Err(throw_at(self.tokens, tok, jcat!("Unexpected token '", text, "'")));
                }
                // new BigInteger(text): an INTEGER token's ASCII digits, its leading zeros not printed
                let digits = String::from_utf16_lossy(text);
                let trimmed = digits.trim_start_matches('0');
                Ok(CInteger {
                    value: JValue::BigInteger(if trimmed.is_empty() {
                        "0".to_owned()
                    } else {
                        trimmed.to_owned()
                    }),
                    pos: span,
                })
            }
        }
    }

    /// A number whose exponent has no digits, refused at the exponent's letter (PARITY row 8), `1.ed` and its kin at every
    /// dialect (the user's ruling 11 of 2026-11-09, corrected in docs/rust-port/PHASE2.md section 6: the engine reads `1`,
    /// `.` and a name). `1.e+` with nothing after its sign is one the engine refuses too, at the sign, which is the place
    /// at the engine's dialect.
    fn refused_number(&self, tok: usize) -> JavaError {
        crate::stack::check();
        let text = self.tokens.text(tok);
        if self.dialect.refuses_lite_extensions()
            && point_before_exponent(text)
            && matches!(text.last(), Some(&c) if c == ch(b'+') || c == ch(b'-'))
        {
            let sign = self.tokens.start(tok) + text.len() - 1;
            return JavaError::parse(
                jcat!("Unexpected token '", &text[text.len() - 1..], "'"),
                self.tokens.line_of(sign) as i32,
                self.tokens.column_of(sign) as i32,
            )
            .as_refusal();
        }
        crate::cursor::refused_exponent(self.tokens, tok)
    }

    /// `NumberLiterals.floating`: a float, the double, on every dialect -- main's register S20 (`62e87db69`, Phase 5b,
    /// 2026-11-17; merged 2026-11-30 at `8d6bc27c5`, stage B): lite's and the platform's dialects no longer keep the
    /// exact digits a double loses; an infinite double too, as main reads it (ruling 11's refusal at those dialects undone
    /// by stage J, rulings 59-62).
    fn parse_float(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let tok = self.pos;
        self.pos += 1;
        let mut text = self.tokens.text(tok);
        let span = self.span(tok, tok);
        if let Some(&last) = text.last()
            && (last == ch(b'f') || last == ch(b'F'))
        {
            text = &text[..text.len() - 1];
        }
        let d = match parse_double(text) {
            Ok(d) => d,
            Err(_) => return Err(self.refused_number(tok)),
        };
        Ok(VS::CFloat(Arc::new(CFloat {
            value: d,
            exact: None,
            pos: span,
        })))
    }

    /// `NumberLiterals.decimal`: the `d`/`D` suffix dropped, the rest a `BigDecimal`.
    fn parse_decimal(&mut self) -> R<CDecimal> {
        crate::stack::check();
        let tok = self.pos;
        self.pos += 1;
        let mut text = self.tokens.text(tok);
        if let Some(&last) = text.last()
            && (last == ch(b'd') || last == ch(b'D'))
        {
            text = &text[..text.len() - 1];
        }
        let value = match BigDecimal::parse_units(text) {
            Ok(value) => value,
            // an exponent past an int: the engine's `new BigDecimal` raises it uncaught too, so its section catch-all
            // answers (PARITY row 8), in the JDK's words
            Err(Some(message)) => {
                let at = place_at(self.tokens, tok);
                return Err(JavaError::refused_at_section(message, at));
            }
            Err(None) => return Err(self.refused_number(tok)),
        };
        Ok(CDecimal {
            value,
            pos: self.span(tok, tok),
        })
    }

    // -------------------------------------------------------------------- strings, booleans, temporals

    /// A STRING token: quotes stripped, escapes resolved by THE escape table; the span includes the quotes.
    fn parse_string(&mut self) -> R<CString> {
        crate::stack::check();
        let raw = self.text();
        if !is_quoted(raw) {
            return Err(self.error_str("malformed string literal: missing surrounding quotes"));
        }
        let unescaped = self.unescape_body(&raw[1..raw.len() - 1], "string literal")?;
        let tok = self.pos;
        self.pos += 1;
        Ok(CString {
            value: JStr(unescaped),
            pos: self.span(tok, tok),
            multi_line: false,
        })
    }

    /// A `'''...'''` literal in expression position: the text-block value, the single-line span, multi-line.
    fn parse_doc_string(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let tok = self.pos;
        let raw = self.text();
        self.pos += 1;
        let at = place_at(self.tokens, tok);
        let value = crate::cursor::doc_string_value(raw, at)?;
        Ok(VS::CString(Arc::new(CString {
            value: JStr(value),
            pos: self.span(tok, tok),
            multi_line: true,
        })))
    }

    fn consume_boolean(&mut self, value: bool) -> ValueSpecification {
        crate::stack::check();
        let tok = self.pos;
        self.pos += 1;
        VS::CBoolean(Arc::new(CBoolean {
            value,
            pos: self.span(tok, tok),
        }))
    }

    /// A DATE token: `PureDateLiteral.parse`, validated but at the engine's dialect, which (like its lexer) also
    /// refuses a `Z` zone.
    fn parse_date_or_date_time(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let raw = self.text();
        if raw.is_empty() || raw[0] != ch(b'%') {
            return Err(self.error_str("malformed date literal: expected leading '%'"));
        }
        let value = &raw[1..];
        let date_pos = self.pos;
        self.pos += 1;
        if self.dialect.refuses_platform_dialect() && value.contains(&ch(b'Z')) {
            return Err(self.error(jcat!("Unexpected token '%", value, "'")));
        }
        match parse_date(value, !self.dialect.refuses_lite_extensions()) {
            Ok(d) => Ok(VS::CDate(Arc::new(CDate {
                value: d,
                written: Some(JStr::from(value)),
                pos: self.span(date_pos, date_pos),
            }))),
            Err(TemporalError::IllegalArgument(m)) => Err(throw_at(
                self.tokens,
                date_pos,
                jcat!("invalid date literal '%", value, "': ", m),
            )),
            // deliberately stricter than the engine, which keeps the text (the user's ruling 11 of 2026-11-09,
            // docs/rust-port/PHASE2.md section 6; PARITY row 3, register S1323)
            Err(TemporalError::DateTime(m)) => Err(refused_at(
                self.tokens,
                date_pos,
                jcat!("invalid date literal '%", value, "': ", m),
            )),
            Err(TemporalError::IllegalState(m)) => unreachable!("{}", m.lossy()),
        }
    }

    /// A STRICTTIME token: an out-of-range time carries its raw text, unvalidated (the engine parses it).
    fn parse_strict_time(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let raw = self.text();
        if raw.is_empty() || raw[0] != ch(b'%') {
            return Err(self.error_str("malformed time literal: expected leading '%'"));
        }
        let time_pos = self.pos;
        self.pos += 1;
        let value = &raw[1..];
        let parsed = match parse_time(value) {
            Ok(t) => Some(t),
            Err(TemporalError::IllegalArgument(_)) => None,
            Err(e @ (TemporalError::DateTime(_) | TemporalError::IllegalState(_))) => {
                unreachable!("a time literal has no date or zone to shift: {e:?}")
            }
        };
        Ok(VS::CTime(Arc::new(CTime {
            value: parsed,
            written: Some(JStr::from(value)),
            pos: self.span(time_pos, time_pos),
        })))
    }

    /// Whether the token at the cursor is in the argument list of a `.property(...)` (the one place the engine's grammar
    /// admits `%latest` outside `.all(...)`: `functionExpressionLatestMilestoningDateParameter`).
    fn at_a_property_argument(&self) -> bool {
        let ty = |i: usize| self.tokens.ty(i);
        let mut p = self.pos;
        while p >= 2 && ty(p - 1) == T::COMMA && ty(p - 2) == T::LATEST_DATE {
            p -= 2;
        }
        p >= 3 && ty(p - 1) == T::PAREN_OPEN && is_identifier_token(ty(p - 2)) && ty(p - 3) == T::DOT
    }

    fn parse_latest_date(&mut self) -> ValueSpecification {
        let tok = self.pos;
        self.pos += 1;
        VS::CLatestDate(Arc::new(CLatestDate {
            pos: self.span(tok, tok),
        }))
    }

    /// `$name`, `$'quoted name'` decoded as `let 'quoted name'` binds it; the span covers the dollar.
    fn parse_variable(&mut self) -> R<Variable> {
        crate::stack::check();
        let dollar_tok = self.pos;
        self.pos += 1;
        if !is_identifier_token(self.peek()) {
            return Err(self.error_str("expected identifier after '$' to form a variable reference"));
        }
        let name = if self.peek() == T::STRING {
            self.unquote_and_unescape(self.text())?
        } else {
            self.text().to_vec()
        };
        self.pos += 1;
        Ok(Variable {
            name: JStr(name),
            r#type: None,
            multiplicity: None,
            pos: self.span(dollar_tok, self.pos - 1),
        })
    }

    // -------------------------------------------------------------------- collections and grouping

    fn parse_collection(&mut self) -> R<ValueSpecification> {
        let open = self.pos;
        self.pos += 1;
        self.parse_collection_body(open)
    }

    /// `[...]`: no trailing comma; the platform's range literals `[start:stop(:step)]` and `[:stop]` as `range(...)`;
    /// the stricter dialects reading each element as an `expression` (no top-level operator parts).
    fn parse_collection_body(&mut self, open: usize) -> R<ValueSpecification> {
        crate::stack::check();
        let mut values = Vec::new();
        if !self.at_end() && self.peek() == T::BRACKET_CLOSE {
            self.pos += 1;
            return Ok(collection(values, self.span(open, self.pos - 1)));
        }
        let platform = !self.dialect.refuses_platform_dialect();
        if platform && self.peek() == T::COLON {
            self.pos += 1; // the [:stop] form, start 0
            let stop = self.parse_combined_expression()?;
            self.expect_msg(T::BRACKET_CLOSE, "expected ']' to close range literal")?;
            let zero = VS::CInteger(Arc::new(CInteger {
                value: JValue::Long(0),
                pos: None,
            }));
            return Ok(vs_fn(infix(
                JStr::from("range"),
                [zero, stop],
                self.span(open, self.pos - 1),
            )));
        }
        values.push(if platform {
            self.parse_combined_expression()?
        } else {
            self.parse_expression()?
        });
        if platform && self.peek() == T::COLON {
            self.pos += 1; // [start:stop(:step)]
            // the start, the stop and a step if any: the list built straight in, its length known
            let start = values.pop().expect("the start");
            let stop = self.parse_combined_expression()?;
            let step = if self.peek() == T::COLON {
                self.pos += 1;
                Some(self.parse_combined_expression()?)
            } else {
                None
            };
            self.expect_msg(T::BRACKET_CLOSE, "expected ']' to close range literal")?;
            let span = self.span(open, self.pos - 1);
            return Ok(vs_fn(match step {
                None => infix(JStr::from("range"), [start, stop], span),
                Some(step) => infix(JStr::from("range"), [start, stop, step], span),
            }));
        }
        while !self.at_end() && self.peek() == T::COMMA {
            self.pos += 1;
            if !self.at_end() && self.peek() == T::BRACKET_CLOSE {
                return Err(self.error_str("trailing comma in collection literal"));
            }
            values.push(if platform {
                self.parse_combined_expression()?
            } else {
                self.parse_expression()?
            });
        }
        self.expect_msg(T::BRACKET_CLOSE, "expected ']' to close collection literal")?;
        Ok(collection(values, self.span(open, self.pos - 1)))
    }

    /// `(expr)`: no node -- a call inside is marked grouped (the wire's flatten boundary).
    fn parse_parenthesised(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        self.pos += 1;
        let inner = self.parse_combined_expression()?;
        self.expect_msg(T::PAREN_CLOSE, "expected ')' to close parenthesised expression")?;
        Ok(match inner {
            VS::AppliedFunction(mut af) => {
                // the call is marked after it is built (its `)` is read after it): the node the line above parsed,
                // held nowhere else yet, so the one handle to it is this one
                Arc::get_mut(&mut af).expect("a call just parsed is unshared").grouped = true;
                VS::AppliedFunction(af)
            }
            other => other,
        })
    }

    // -------------------------------------------------------------------- qualified-name primaries

    /// `5 RomanLength~Pes`: a number followed by a unit path is `newUnit(RomanLength~Pes, 5)`, a legend-pure form
    /// the engine's dialect refuses.
    fn unit_literal(&mut self, number: ValueSpecification) -> R<ValueSpecification> {
        crate::stack::check();
        if self.unit_path_end(self.pos).is_none() {
            return Ok(number);
        }
        if self.dialect.refuses_lite_extensions() {
            return Err(throw_at(
                self.tokens,
                self.pos,
                JStr::from("Unit instance not supported"),
            ));
        }
        let unit = self.parse_qualified_name_start()?;
        Ok(vs_fn(applied(JStr::from("newUnit"), [unit, number], None)))
    }

    /// An identifier-starting primary: a unit name, the `.all()` family, a call (with the quoted folds), or an
    /// element pointer.
    fn parse_qualified_name_start(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let fqn_start = self.pos;
        // unquoted at every qualified-name start, not a call's name alone (main at e1ec68ff6f, SpecParser.java:1329;
        // item S2 of stage R): an enumeration's, a class reference's, a unit's quoted segment too
        let mut fqn = unquoted(&self.parse_qualified_name()?)
            .map_err(|e| e.held_at(place_at(self.tokens, fqn_start)))?
            .0;
        if !self.at_end()
            && self.peek() == T::TILDE
            && self.pos + 1 < self.tokens.count()
            && is_fqn_segment_token(self.tokens.ty(self.pos + 1))
        {
            self.pos += 1;
            let unit = self.text();
            self.pos += 1;
            fqn.push(ch(b'~'));
            fqn.extend_from_slice(unit);
        }
        let fqn_end = self.pos - 1;
        if self.dialect.holds_to_the_engines_walk() && fqn.contains(&ch(b'~')) && self.peek() == T::PAREN_OPEN {
            return Err(self.section_refusal(jcat!("a unit is not a function: '", fqn, "'")));
        }
        if !self.at_end() && self.peek() == T::DOT {
            let saved = self.pos;
            self.pos += 1;
            if !self.at_end() {
                let t = self.peek();
                // the all-call families commit only when '(' follows (an enum value named 'all' is a member)
                let called = self.peek_at(1) == T::PAREN_OPEN;
                if t == T::ALL && called {
                    self.pos += 1;
                    let span = self.span(fqn_start, fqn_end);
                    return self.parse_all_call(fqn, saved, span).map(vs_fn);
                }
                if t == T::ALL_VERSIONS_IN_RANGE && called {
                    self.pos += 1;
                    let span = self.span(fqn_start, fqn_end);
                    return self.parse_all_versions_in_range_call(fqn, saved, span).map(vs_fn);
                }
                if t == T::ALL_VERSIONS {
                    // allVersions is legal without parentheses
                    self.pos += 1;
                    let span = self.span(fqn_start, fqn_end);
                    return self.parse_all_versions_call(fqn, saved, span).map(vs_fn);
                }
            }
            self.pos = saved;
        }
        if !self.at_end() && self.peek() == T::PAREN_OPEN {
            let args = self.parse_arg_list()?;
            // one node, which a quoted form's original aliases as Java's does
            let call = Arc::new(applied(JStr(fqn), args, self.span(fqn_start, fqn_end)));
            if let Some(folded) = self.fold_tree(&call)? {
                return Ok(folded);
            }
            if let Some(folded) = self.fold_grammar(&call)? {
                return Ok(folded);
            }
            return Ok(VS::AppliedFunction(call));
        }
        Ok(ptr(JStr(fqn), self.span(fqn_start, fqn_end)))
    }

    /// `Class.all(...)`: milestoning literals as `getAll` spanning `.all(...)`; a non-literal first argument the
    /// engine's property-call form.
    fn parse_all_call(&mut self, fqn: Vec<u16>, dot_tok: usize, fqn_span: Span) -> R<AppliedFunction> {
        crate::stack::check();
        let name_tok = self.pos - 1;
        self.expect_msg(T::PAREN_OPEN, "expected '(' after '.all'")?;
        let class = ptr(JStr(fqn), fqn_span);
        if !self.at_end() && self.peek() != T::PAREN_CLOSE && !opens_milestoning_literal(self.peek()) {
            return self.property_form_call("all", name_tok, vec![class]);
        }
        // the class and none, one or two milestoning dates: the list built straight in, its length known
        let mut dates = [None, None];
        if !self.at_end() && self.peek() != T::PAREN_CLOSE {
            dates[0] = Some(self.parse_milestoning_expression()?);
            if !self.at_end() && self.peek() == T::COMMA {
                self.pos += 1;
                dates[1] = Some(self.parse_milestoning_expression()?);
            }
        }
        self.expect_msg(T::PAREN_CLOSE, "expected ')' to close '.all(...)'")?;
        let span = self.span(dot_tok, self.pos - 1);
        Ok(match dates {
            [None, _] => applied(JStr::from("getAll"), [class], span),
            [Some(d), None] => applied(JStr::from("getAll"), [class, d], span),
            [Some(d), Some(e)] => applied(JStr::from("getAll"), [class, d, e], span),
        })
    }

    /// The engine's property-call form of `all`/`allVersionsInRange` with general arguments, spanning the name.
    fn property_form_call(
        &mut self,
        name: &str,
        name_tok: usize,
        mut args: Vec<ValueSpecification>,
    ) -> R<AppliedFunction> {
        crate::stack::check();
        while !self.at_end() && self.peek() != T::PAREN_CLOSE {
            args.push(self.parse_combined_expression()?);
            if !self.match_tok(T::COMMA)? {
                break;
            }
        }
        self.expect_with(T::PAREN_CLOSE, || jcat!("expected ')' to close '.", name, "(...)'"))?;
        Ok(applied_full(
            JStr::from(name),
            args,
            self.span(name_tok, name_tok),
            true,
            false,
            false,
            false,
        ))
    }

    fn parse_all_versions_call(&mut self, fqn: Vec<u16>, dot_tok: usize, fqn_span: Span) -> R<AppliedFunction> {
        crate::stack::check();
        self.expect_msg(T::PAREN_OPEN, "expected '(' after '.allVersions'")?;
        self.expect_msg(T::PAREN_CLOSE, "'.allVersions()' takes no arguments")?;
        Ok(applied(
            JStr::from("getAllVersions"),
            [ptr(JStr(fqn), fqn_span)],
            self.span(dot_tok, self.pos - 1),
        ))
    }

    fn parse_all_versions_in_range_call(
        &mut self,
        fqn: Vec<u16>,
        dot_tok: usize,
        fqn_span: Span,
    ) -> R<AppliedFunction> {
        crate::stack::check();
        let name_tok = self.pos - 1;
        let args_start = self.pos;
        self.expect_msg(T::PAREN_OPEN, "expected '(' after '.allVersionsInRange'")?;
        if !self.at_end() && !opens_milestoning_literal(self.peek()) {
            return self.property_form_call("allVersionsInRange", name_tok, vec![ptr(JStr(fqn), fqn_span)]);
        }
        let start = self.parse_milestoning_expression()?;
        self.expect_msg(
            T::COMMA,
            "expected ',' between range endpoints in '.allVersionsInRange'",
        )?;
        let end = self.parse_milestoning_expression()?;
        self.expect_msg(T::PAREN_CLOSE, "expected ')' to close '.allVersionsInRange(...)'")?;
        if self.dialect.refuses_platform_dialect() {
            return Err(self.error(jcat!(
                ".allVersionsInRange",
                self.compact_text(args_start, self.pos - 1),
                " is not supported"
            )));
        }
        Ok(applied(
            JStr::from("getAllVersionsInRange"),
            [ptr(JStr(fqn), fqn_span), start, end],
            self.span(dot_tok, self.pos - 1),
        ))
    }

    /// A milestoning argument after a literal first one: `%latest`, a date or a variable.
    fn parse_milestoning_expression(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        if self.at_end() {
            return Err(self.error_str("expected milestoning expression (%date, %latest, or $variable)"));
        }
        let t = self.peek();
        match t {
            T::LATEST_DATE => Ok(self.parse_latest_date()),
            T::DATE => self.parse_date_or_date_time(),
            T::DOLLAR => self.parse_variable().map(vs_var),
            _ => Err(self.error(jcat!(
                "expected milestoning expression (%date, %latest, or $variable), got ",
                t,
                " ('",
                self.safe_text(),
                "')"
            ))),
        }
    }

    // -------------------------------------------------------------------- postfix

    /// `.prop`, `.prop(args)` (a property call spanning the name; `$x.f()` IS `$x.f` but at the platform's
    /// dialect), `Enum.VALUE` on an element pointer.
    fn parse_dot_postfix(&mut self, receiver: ValueSpecification) -> R<ValueSpecification> {
        crate::stack::check();
        self.pos += 1;
        if self.at_end() {
            return Err(self.error_str("expected property name after '.'"));
        }
        let name_start = self.pos;
        let name = JStr(self.read_property_name()?);
        let name_end = self.pos - 1;
        if !self.at_end() && self.peek() == T::PAREN_OPEN {
            let args = self.parse_arg_list()?;
            if args.is_empty() && self.dialect.refuses_platform_dialect() {
                return Ok(property(receiver, name, self.span(name_start, name_end)));
            }
            // the receiver and the arguments, straight into the call's list, its length known
            let params = list_of(once(receiver).chain(args));
            return Ok(vs_fn(applied_full(
                name,
                params,
                self.span(name_start, name_end),
                true,
                false,
                false,
                false,
            )));
        }
        if let VS::PackageableElementPtr(p) = receiver {
            // the receiver just parsed: its parts moved, not copied
            let p = Arc::unwrap_or_clone(p);
            let node = p.pos.is_none();
            return Ok(VS::EnumValue(Arc::new(EnumValue {
                full_path: p.full_path,
                value: name,
                enumeration_pos: p.pos,
                pos: self.span(name_start, name_end),
                node,
            })));
        }
        Ok(property(receiver, name, self.span(name_start, name_end)))
    }

    /// A property name: a quoted string (decoded) or an identifier.
    fn read_property_name(&mut self) -> R<Vec<u16>> {
        crate::stack::check();
        let t = self.peek();
        if t == T::STRING {
            let raw = self.text();
            if !is_quoted(raw) {
                return Err(self.error_str("malformed quoted property: missing surrounding quotes"));
            }
            let name = self.unescape_body(&raw[1..raw.len() - 1], "string literal")?;
            self.pos += 1;
            return Ok(name);
        }
        if is_identifier_token(t) {
            let name = self.text().to_vec();
            self.pos += 1;
            return Ok(name);
        }
        Err(self.error_str("expected property name (identifier or 'quoted name') after '.'"))
    }

    /// `receiver->fn(args)`: the receiver the first parameter, the span the name, the name unquoted.
    fn parse_arrow_postfix(&mut self, receiver: ValueSpecification) -> R<AppliedFunction> {
        crate::stack::check();
        self.pos += 1;
        let fn_start = self.pos;
        let f = self.parse_qualified_name()?;
        let fn_end = self.pos - 1;
        if self.peek() != T::PAREN_OPEN {
            return Err(self.error(jcat!("expected '(' after arrow-call function name '", f, "'")));
        }
        let args = self.parse_arg_list()?;
        // the receiver and the arguments, straight into the call's list, its length known
        let params = list_of(once(receiver).chain(args));
        Ok(applied(
            unquoted(&f).map_err(|e| e.held_at(place_at(self.tokens, fn_start)))?,
            params,
            self.span(fn_start, fn_end),
        ))
    }

    /// `(args)`: no trailing comma.
    fn parse_arg_list(&mut self) -> R<Vec<ValueSpecification>> {
        crate::stack::check();
        self.pos += 1;
        let mut args = Vec::new();
        if !self.at_end() && self.peek() == T::PAREN_CLOSE {
            self.pos += 1;
            return Ok(args);
        }
        args.push(self.parse_combined_expression()?);
        while !self.at_end() && self.peek() == T::COMMA {
            self.pos += 1;
            if !self.at_end() && self.peek() == T::PAREN_CLOSE {
                return Err(self.error_str("trailing comma in argument list"));
            }
            args.push(self.parse_combined_expression()?);
        }
        self.expect_msg(T::PAREN_CLOSE, "expected ')' to close argument list")?;
        Ok(args)
    }

    /// `$x[0]` (`at`) and `$x['key']` (a property): the platform's m3 indexing.
    fn parse_bracket_postfix(&mut self, receiver: ValueSpecification) -> R<ValueSpecification> {
        crate::stack::check();
        if self.dialect.refuses_platform_dialect() {
            return Err(self.error_str("Bracket operation is not supported"));
        }
        self.pos += 1;
        if self.at_end() {
            return Err(self.error_str("expected integer or string inside '[...]' index"));
        }
        let t = self.peek();
        let result = if t == T::INTEGER {
            let index = self.parse_integer()?;
            vs_fn(applied(
                JStr::from("at"),
                [receiver, VS::CInteger(Arc::new(index))],
                None,
            ))
        } else if t == T::STRING {
            let key = self.parse_string()?;
            property(receiver, key.value, None)
        } else {
            return Err(self.error(jcat!(
                "expected integer or string inside '[...]' index, got ",
                t,
                " ('",
                self.safe_text(),
                "')"
            )));
        };
        self.expect_msg(T::BRACKET_CLOSE, "expected ']' to close bracket-index expression")?;
        Ok(result)
    }

    // -------------------------------------------------------------------- new instances

    /// `^Class<T>(k = v, ...)`, `^$x(...)`, `^Class($src)`: as `new(receiver, NewInstance)`; at the engine's and
    /// lite's dialects the caret specials' calls (`pair`, `col`, `tds::func`).
    fn parse_new_instance(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        self.pos += 1;
        let receiver;
        let class_name: Vec<u16>;
        let mut type_args: Vec<TypeExpression> = Vec::new();
        let mut type_mult_args: Vec<JStr> = Vec::new();
        if !self.at_end() && self.peek() == T::DOLLAR {
            if self.dialect.refuses_lite_extensions() {
                return Err(self.error_str("copy-with-update (^$var) is not supported"));
            }
            self.pos += 1;
            if !is_fqn_segment_token(self.peek()) {
                return Err(self.error_str("expected variable name after '^$' in copy-with-update"));
            }
            let var_name = self.text();
            self.pos += 1;
            receiver = vs_var(variable(JStr::from(var_name)));
            class_name = Vec::new();
        } else {
            let cn_start = self.pos;
            // a new instance's class, unquoted (main at e1ec68ff6f, SpecParser.java:1781; item S3 of stage R)
            class_name = unquoted(&self.parse_qualified_name()?)
                .map_err(|e| e.held_at(place_at(self.tokens, cn_start)))?
                .0;
            let cn_end = self.pos - 1;
            if !self.at_end() && self.peek() == T::LESS_THAN {
                type_args = self.parse_type_arguments(&mut type_mult_args)?;
            }
            receiver = ptr(JStr(class_name.clone()), self.span(cn_start, cn_end));
            // ^X(10)(text = ...): type-variable values, parsed and not carried
            if !self.dialect.refuses_platform_dialect()
                && !self.at_end()
                && self.peek() == T::PAREN_OPEN
                && self.paren_group_followed_by_paren()
            {
                self.pos += 1;
                while !self.at_end() && self.peek() != T::PAREN_CLOSE {
                    self.parse_combined_expression()?;
                    if !self.at_end() && self.peek() == T::COMMA {
                        self.pos += 1;
                    }
                }
                self.expect_msg(T::PAREN_CLOSE, "expected ')' to close type-variable values")?;
            }
        }
        // old pure's named form '^Person klp (...)': the name parses and drops
        if !self.at_end() && is_fqn_segment_token(self.peek()) && self.peek_at(1) == T::PAREN_OPEN {
            self.pos += 1;
        }
        self.expect_msg(
            T::PAREN_OPEN,
            "expected '(' after class name or $variable in ^NewInstance",
        )?;
        let mut properties: Vec<Box<NewInstanceKeyBinding>> = Vec::new();
        if !self.at_end() && self.peek() == T::PAREN_CLOSE {
            self.pos += 1;
            return self.wrap_new_instance(receiver, class_name, type_args, type_mult_args, properties);
        }
        // a positional cast ^Class($src): a body that does not start with a binding's name
        if !class_name.is_empty()
            && !is_fqn_segment_token(self.peek())
            && !(self.peek() == T::STRING
                && self.pos + 1 < self.tokens.count()
                && self.tokens.ty(self.pos + 1) == T::EQUAL)
        {
            let first = self.pos;
            let src = self.parse_combined_expression()?;
            // refused where the engine stops, at its dialect (the user's ruling 16 of 2026-11-09,
            // docs/rust-port/PHASE2.md section 6; PARITY row 69), when that is not the token the parser stops at
            if !self.at_end() && self.peek() != T::PAREN_CLOSE && self.dialect.places_as_the_engine() {
                let stop = self.positional_cast_stop(first);
                if stop != self.pos {
                    return Err(self.refused_positional_cast(stop, &class_name).placed());
                }
            }
            self.expect_with(T::PAREN_CLOSE, || {
                jcat!("expected ')' to close ^", class_name, "($src) positional cast")
            })?;
            if self.dialect.holds_to_the_engines_walk() {
                let stop = self.positional_cast_stop(first);
                return Err(self.refused_positional_cast(stop, &class_name));
            }
            let cast = NewInstanceCast {
                class_name: JStr(class_name),
                type_arguments: type_args.into_list(),
                src,
            };
            return Ok(vs_fn(applied(
                JStr::from("new"),
                [receiver, VS::NewInstanceCast(Arc::new(cast))],
                None,
            )));
        }
        self.parse_and_put_key_expression(&mut properties)?;
        while !self.at_end() && self.peek() == T::COMMA {
            self.pos += 1;
            if !self.at_end() && self.peek() == T::PAREN_CLOSE {
                return Err(self.error_str("trailing comma in ^NewInstance binding list"));
            }
            self.parse_and_put_key_expression(&mut properties)?;
        }
        self.expect_msg(T::PAREN_CLOSE, "expected ')' to close ^NewInstance")?;
        self.wrap_new_instance(receiver, class_name, type_args, type_mult_args, properties)
    }

    /// Where legend-engine's grammar stops in a positional cast from its first argument's token (the user's rulings 12 and
    /// 16 of 2026-11-09; PARITY row 69). It reads literals, signed or not and separated by commas, as the type's variable
    /// values and wants the properties' `(` after the group: past the group's `)` when literals fill it, else at the token
    /// that is no literal or comma. A string before a `+` is a key's `+=`, so it stops at what follows the `+`. Anything
    /// else is refused where it starts, past a sign.
    fn positional_cast_stop(&self, first: usize) -> usize {
        let ty = |t: usize| (t < self.tokens.count()).then(|| self.tokens.ty(t));
        // past one literal from `t`, or the token it is not
        let past_literal = |t: usize| match ty(t) {
            Some(T::PLUS | T::MINUS) => match ty(t + 1) {
                Some(T::INTEGER | T::FLOAT | T::DECIMAL) => Ok(t + 2),
                _ => Err(t + 1),
            },
            Some(T::STRING | T::TRUE | T::FALSE | T::INTEGER | T::FLOAT | T::DECIMAL | T::DATE | T::STRICTTIME) => {
                Ok(t + 1)
            }
            _ => Err(t),
        };
        if ty(first) == Some(T::STRING) && ty(first + 1) == Some(T::PLUS) {
            return first + 2;
        }
        let mut t = match past_literal(first) {
            Ok(past) => past,
            Err(stop) => return stop,
        };
        while ty(t) == Some(T::COMMA) {
            t = match past_literal(t + 1) {
                Ok(past) => past,
                Err(stop) => return stop,
            };
        }
        if ty(t) == Some(T::PAREN_CLOSE) { t + 1 } else { t }
    }

    /// A positional cast refused at the token `at` ([`Self::positional_cast_stop`]).
    fn refused_positional_cast(&self, at: usize, class_name: &[u16]) -> JavaError {
        crate::stack::check();
        let message = jcat!(
            "a positional cast ^",
            class_name,
            "(value) is not supported in Legend Engine"
        );
        if at < self.tokens.count() {
            return refused_at(self.tokens, at, message);
        }
        self.refused_past_the_slice(message)
    }

    /// A refusal at the token after this parser's last: a body's slice ends before the `}` that closes it, a `lambda`
    /// door's text before the token the engine's wrapper writes on the line below it, an expression door's before the
    /// `;` the engine's reader writes after it.
    fn refused_past_the_slice(&self, message: JStr) -> JavaError {
        crate::stack::check();
        let source = self.tokens.source();
        let mut i = self.tokens.end(self.tokens.count() - 1);
        while i < source.len() && is_whitespace(source[i]) {
            i += 1;
        }
        if i < source.len() {
            return JavaError::parse(message, self.tokens.line_of(i) as i32, self.tokens.column_of(i) as i32)
                .as_refusal();
        }
        let line = self.tokens.line_of(source.len()) as i32;
        if self.lambda_text {
            return JavaError::parse(message, line + 1, 1).as_refusal();
        }
        JavaError::parse(message, line, self.tokens.column_of(source.len()) as i32).as_refusal()
    }

    fn wrap_new_instance(
        &self,
        receiver: ValueSpecification,
        class_name: Vec<u16>,
        type_args: Vec<TypeExpression>,
        type_mult_args: Vec<JStr>,
        properties: Vec<Box<NewInstanceKeyBinding>>,
    ) -> R<ValueSpecification> {
        crate::stack::check();
        let ni = NewInstance {
            class_name: JStr(class_name),
            type_arguments: type_args.into_list(),
            type_multiplicity_arguments: type_mult_args.into_list(),
            properties: properties.into_list(),
        };
        if self.dialect.refuses_platform_dialect() && matches!(receiver, VS::PackageableElementPtr(_)) {
            match caret_special(&ni) {
                Ok(Some(special)) => return Ok(vs_fn(special)),
                Ok(None) => {}
                Err(missing_key) => return Err(self.error(missing_key)),
            }
        }
        Ok(vs_fn(applied(
            JStr::from("new"),
            [receiver, VS::NewInstance(Arc::new(ni))],
            None,
        )))
    }

    /// One `key (= | +=) value` binding, appended (duplicates kept). A quoted key keeps its raw spelling; a dotted
    /// key joins its segments. The engine's dialect keys by the first segment and reads `+=` as `=`.
    fn parse_and_put_key_expression(&mut self, properties: &mut Vec<Box<NewInstanceKeyBinding>>) -> R<()> {
        crate::stack::check();
        if self.peek() == T::STRING && self.pos + 1 < self.tokens.count() && self.tokens.ty(self.pos + 1) == T::EQUAL {
            let key = self.text();
            self.pos += 2;
            let value_tok = self.pos;
            let value = self.parse_key_value()?;
            if self.instance_data && self.dialect.refuses_lite_extensions() {
                self.require_data_value(&value, value_tok)?;
            }
            properties.push(Box::new(NewInstanceKeyBinding {
                key: JStr::from(key),
                expression: Box::new(KeyExpression {
                    value,
                    is_add: false,
                    is_local: false,
                }),
            }));
            return Ok(());
        }
        if !is_fqn_segment_token(self.peek()) {
            return Err(self.error_str("expected property name in ^NewInstance binding"));
        }
        let mut key: Vec<u16> = self.text().to_vec();
        self.pos += 1;
        while self.pos + 1 < self.tokens.count()
            && self.peek() == T::DOT
            && is_fqn_segment_token(self.tokens.ty(self.pos + 1))
        {
            self.pos += 1;
            key.push(ch(b'.'));
            key.extend_from_slice(self.text());
            self.pos += 1;
        }
        let mut is_add = false;
        if !self.at_end() && self.peek() == T::PLUS {
            is_add = true;
            self.pos += 1;
        }
        self.expect_with(T::EQUAL, || {
            jcat!(
                "expected '",
                if is_add { "+=" } else { "=" },
                "' after property name '",
                key,
                "' in ^NewInstance binding"
            )
        })?;
        if self.instance_data && is_add {
            return Err(self.error(jcat!(
                "'+=' is not model store data's: a data instance binds '",
                key,
                "' with '='"
            )));
        }
        if self.instance_data && self.dialect.refuses_lite_extensions() && key.contains(&ch(b'.')) {
            return Err(self.error(jcat!("a dotted key is not model store data's: '", key, "'")));
        }
        let value_tok = self.pos;
        let value = self.parse_key_value()?;
        if self.instance_data && self.dialect.refuses_lite_extensions() {
            self.require_data_value(&value, value_tok)?;
        }
        if self.dialect.refuses_lite_extensions() && !self.instance_data {
            if let Some(dot) = index_of(&key, ch(b'.'), 0) {
                key.truncate(dot);
            }
            is_add = false;
        }
        properties.push(Box::new(NewInstanceKeyBinding {
            key: JStr(key),
            expression: Box::new(KeyExpression {
                value,
                is_add,
                is_local: false,
            }),
        }));
        Ok(())
    }

    /// A model store data binding's value at the engine's dialect: a literal, an instance, an enumeration value, or a
    /// list of them.
    fn require_data_value(&self, value: &ValueSpecification, value_tok: usize) -> R<()> {
        crate::stack::check();
        let atoms: Vec<&ValueSpecification> = match value {
            VS::PureCollection(c) if self.tokens.ty(value_tok) == T::BRACKET_OPEN => c.values.iter().collect(),
            v => vec![v],
        };
        for a in atoms {
            let atomic = match a {
                VS::CString(_)
                | VS::CInteger(_)
                | VS::CFloat(_)
                | VS::CDecimal(_)
                | VS::CBoolean(_)
                | VS::CDate(_)
                | VS::CTime(_)
                | VS::EnumValue(_) => true,
                VS::AppliedProperty(p) => matches!(p.receiver, VS::PackageableElementPtr(_)),
                VS::AppliedFunction(f) => f.parameters.len() == 2 && matches!(f.parameters[1], VS::NewInstance(_)),
                _ => false,
            };
            if !atomic {
                return Err(JavaError::parse(
                    JStr::from(
                        "model store data takes a literal, an instance or an enumeration value (or a list of them), \
                         as legend-engine's data grammar reads it",
                    ),
                    self.tokens.start_line(value_tok) as i32,
                    self.tokens.start_column(value_tok) as i32,
                ));
            }
        }
        Ok(())
    }

    /// A binding's value: the engine's walker keeps the first `expression` of the right side; lite's dialect what was
    /// written. The rest is parsed either way.
    fn parse_key_value(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let first = self.parse_expression()?;
        if self.dialect.refuses_lite_extensions() && !self.instance_data {
            let kept = first.clone();
            self.parse_combined_parts(first)?;
            return Ok(kept);
        }
        self.parse_combined_parts(first)
    }

    /// `<T1, T2|m>` after a class name or an annotation's type: types, then multiplicity arguments.
    fn parse_type_arguments(&mut self, mult_args_out: &mut Vec<JStr>) -> R<Vec<TypeExpression>> {
        crate::stack::check();
        self.pos += 1;
        let mut args = Vec::new();
        if !self.at_end() && self.peek() == T::GREATER_THAN {
            self.pos += 1;
            return Ok(args);
        }
        if !self.at_end() && self.peek() == T::PIPE {
            self.pos += 1;
            mult_args_out.push(JStr(self.parse_multiplicity_argument_text()?));
            while !self.at_end() && self.peek() == T::COMMA {
                self.pos += 1;
                mult_args_out.push(JStr(self.parse_multiplicity_argument_text()?));
            }
            self.expect_msg(T::GREATER_THAN, "expected '>' to close type arguments")?;
            return Ok(args);
        }
        args.push(self.parse_type()?);
        while !self.at_end() && self.peek() == T::COMMA {
            self.pos += 1;
            args.push(self.parse_type()?);
        }
        if !self.at_end() && self.peek() == T::PIPE {
            self.pos += 1;
            mult_args_out.push(JStr(self.parse_multiplicity_argument_text()?));
            while !self.at_end() && self.peek() == T::COMMA {
                self.pos += 1;
                mult_args_out.push(JStr(self.parse_multiplicity_argument_text()?));
            }
        }
        self.expect_msg(T::GREATER_THAN, "expected '>' to close type arguments")?;
        Ok(args)
    }

    // -------------------------------------------------------------------- lambdas

    /// `{p, q | body}`: a code block body in its own constant scope, the parameters shadowing; spanning pipe..body end.
    fn parse_lambda_function(&mut self) -> R<LambdaFunction> {
        crate::stack::check();
        self.pos += 1;
        let mut params = Vec::new();
        if !self.at_end() && self.peek() != T::PIPE {
            params.push(self.parse_lambda_param()?);
            while !self.at_end() && self.peek() == T::COMMA {
                self.pos += 1;
                params.push(self.parse_lambda_param()?);
            }
        }
        let pipe_tok = self.pos;
        self.expect_msg(T::PIPE, "expected '|' to separate lambda parameters from body")?;
        self.push_const_scope(&params);
        let body = self.parse_code_block_until(Some(T::BRACE_CLOSE));
        self.const_strings.pop();
        let body = body?;
        if body.is_empty() {
            return Err(self.error_str("lambda body must contain at least one statement"));
        }
        let body_end = self.pos - 1;
        self.expect_msg(T::BRACE_CLOSE, "expected '}' to close lambda")?;
        Ok(lambda(params, body, self.span(pipe_tok, body_end)))
    }

    /// `name` (no span) or `name: Type[mult]` (spanning the declaration).
    fn parse_lambda_param(&mut self) -> R<Variable> {
        crate::stack::check();
        if !is_fqn_segment_token(self.peek()) {
            return Err(self.error_str("expected lambda parameter name"));
        }
        let name_tok = self.pos;
        let name = JStr::from(self.text());
        self.pos += 1;
        if self.peek() != T::COLON {
            return Ok(variable(name));
        }
        self.advance()?;
        let t = self.parse_type()?;
        let m = self.parse_multiplicity()?;
        Ok(Variable {
            name,
            r#type: Some(t),
            multiplicity: Some(m),
            pos: self.span(name_tok, self.pos - 1),
        })
    }

    /// `x | body` / `x: T[m] | body`: a brace-less code block body (no constant scope of its own).
    fn parse_single_param_lambda(&mut self) -> R<LambdaFunction> {
        crate::stack::check();
        let param = self.parse_lambda_param()?;
        let pipe_tok = self.pos;
        self.expect_msg(T::PIPE, "expected '|' after shorthand lambda parameter")?;
        let mut body = vec![self.parse_program_line()?];
        self.read_brace_less_block(&mut body)?;
        Ok(lambda([param], body, self.span(pipe_tok, self.pos - 1)))
    }

    /// Whether `x: Type[mult] |` stands at the cursor (the cursor restored either way).
    fn looks_like_typed_lambda_param(&mut self) -> R<bool> {
        let saved = self.pos;
        let r = self.typed_lambda_param_ahead();
        self.pos = saved;
        r
    }

    fn typed_lambda_param_ahead(&mut self) -> R<bool> {
        crate::stack::check();
        if !is_fqn_segment_token(self.peek()) {
            return Ok(false);
        }
        self.pos += 1;
        if self.peek() != T::COLON {
            return Ok(false);
        }
        self.advance()?;
        if !self.skip_type_for_lookahead() {
            return Ok(false);
        }
        if !self.at_end() && self.peek() == T::BRACKET_OPEN && !self.skip_multiplicity_for_lookahead()? {
            return Ok(false);
        }
        Ok(!self.at_end() && self.peek() == T::PIPE)
    }

    fn skip_type_for_lookahead(&mut self) -> bool {
        crate::stack::check();
        if self.peek() == T::PAREN_OPEN {
            return self.skip_balanced_for_lookahead(T::PAREN_OPEN, T::PAREN_CLOSE);
        }
        if self.peek() == T::BRACE_OPEN {
            return self.skip_balanced_for_lookahead(T::BRACE_OPEN, T::BRACE_CLOSE);
        }
        if !is_fqn_segment_token(self.peek()) {
            return false;
        }
        self.pos += 1;
        while !self.at_end() && self.peek() == T::PATH_SEPARATOR {
            self.pos += 1;
            if !is_fqn_segment_token(self.peek()) {
                return false;
            }
            self.pos += 1;
        }
        if !self.at_end() && self.peek() == T::LESS_THAN {
            let mut depth = 1;
            self.pos += 1;
            while !self.at_end() && depth > 0 {
                let t = self.peek();
                if t == T::LESS_THAN {
                    depth += 1;
                }
                if t == T::GREATER_THAN {
                    depth -= 1;
                }
                self.pos += 1;
            }
            if depth != 0 {
                return false;
            }
        }
        true
    }

    fn skip_balanced_for_lookahead(&mut self, open: TokenType, close: TokenType) -> bool {
        crate::stack::check();
        let mut depth = 1;
        self.pos += 1;
        while !self.at_end() && depth > 0 {
            let t = self.peek();
            if t == open {
                depth += 1;
            }
            if t == close {
                depth -= 1;
            }
            self.pos += 1;
        }
        depth == 0
    }

    fn skip_multiplicity_for_lookahead(&mut self) -> R<bool> {
        crate::stack::check();
        if self.peek() != T::BRACKET_OPEN {
            return Ok(false);
        }
        self.advance()?;
        while !self.at_end() && self.peek() != T::BRACKET_CLOSE {
            self.pos += 1;
        }
        if self.at_end() {
            return Ok(false);
        }
        self.pos += 1;
        Ok(true)
    }

    /// `| body`: a brace-less code block in its own (empty) constant scope.
    fn parse_lambda_pipe(&mut self) -> R<LambdaFunction> {
        crate::stack::check();
        let pipe_tok = self.pos;
        self.pos += 1;
        let mut body = Vec::new();
        self.push_const_scope(&[]);
        let r = self.brace_less_body(&mut body);
        self.const_strings.pop();
        r?;
        Ok(lambda([], body, self.span(pipe_tok, self.pos - 1)))
    }

    fn brace_less_body(&mut self, body: &mut Vec<ValueSpecification>) -> R<()> {
        body.push(self.parse_program_line()?);
        self.read_brace_less_block(body)
    }

    /// The rest of a brace-less lambda's body: a `;` after its first statement is the block's, with the statements
    /// after it, unless the enclosing statement sequence is owed it ([`Self::end_line_owed`]).
    fn read_brace_less_block(&mut self, body: &mut Vec<ValueSpecification>) -> R<()> {
        crate::stack::check();
        if self.at_end() || self.peek() != T::SEMI_COLON || self.end_line_owed() {
            return Ok(());
        }
        self.pos += 1; // the first statement's optional ';'
        let enclosing = self.owing_statement;
        let r = self.brace_less_statements(body);
        self.owing_statement = enclosing;
        r
    }

    fn brace_less_statements(&mut self, body: &mut Vec<ValueSpecification>) -> R<()> {
        crate::stack::check();
        while !self.at_end() && !is_lambda_body_terminator(self.peek()) {
            self.owing_statement = Some(self.pos); // a later statement: its ';' is required
            body.push(self.parse_program_line()?);
            if self.at_end() || self.peek() != T::SEMI_COLON {
                return Err(self.error_str(
                    "expected ';' after statement in a multi-statement lambda body (real Pure requires it)",
                ));
            }
            self.pos += 1;
        }
        Ok(())
    }

    /// Whether the `;` at the cursor is owed to the enclosing statement sequence: past its first statement, every
    /// bracket opened since that statement began closed.
    fn end_line_owed(&self) -> bool {
        let Some(owing) = self.owing_statement else {
            return false;
        };
        let mut depth = 0i64;
        for k in owing..self.pos {
            match self.tokens.ty(k) {
                T::PAREN_OPEN | T::BRACKET_OPEN | T::BRACE_OPEN => depth += 1,
                T::PAREN_CLOSE | T::BRACKET_CLOSE | T::BRACE_CLOSE => depth -= 1,
                _ => {}
            }
        }
        depth == 0
    }

    // -------------------------------------------------------------------- column builders

    /// A fused mapping command token (`~filter`, ...) read as a colspec of the command's name, anchored one column
    /// right of the tilde.
    fn parse_tilde_command_col_spec(&mut self) -> R<ColSpec> {
        let name = self.text()[1..].to_vec();
        let cmd_tok = self.pos;
        self.pos += 1;
        self.parse_col_spec_tail(name, cmd_tok, 1, Vec::new(), Vec::new())
    }

    fn parse_column_builders(&mut self) -> R<ColumnInstance> {
        crate::stack::check();
        self.pos += 1;
        if !self.at_end() && self.peek() == T::BRACKET_OPEN {
            return self
                .parse_col_spec_array()
                .map(|a| ColumnInstance::ColSpecArray(Arc::new(a)));
        }
        self.parse_one_col_spec().map(|c| ColumnInstance::ColSpec(Arc::new(c)))
    }

    /// `~name`, `~'quoted'`, with leading `<<stereotypes>>`/`{tagged values}` read by the element grammar at this
    /// dialect, the span then starting at the first annotation.
    fn parse_one_col_spec(&mut self) -> R<ColSpec> {
        crate::stack::check();
        if self.at_end() {
            return Err(self.error_str("expected column name after '~'"));
        }
        let mut annot_start = None;
        let mut stereotypes: Vec<Box<PStereotype>> = Vec::new();
        let mut tagged_values: Vec<Box<PTaggedValue>> = Vec::new();
        if (self.peek() == T::LESS_THAN && self.peek_at(1) == T::LESS_THAN)
            || (self.peek() == T::BRACE_OPEN && self.looks_like_tagged_values())
        {
            annot_start = Some(self.pos);
            let mut sub = ElementCursor::at(self.tokens, self.pos, self.dialect);
            stereotypes = sub.parse_stereotypes()?;
            tagged_values = sub.parse_tagged_values()?;
            self.pos = sub.pos();
        }
        let name_tok_idx = annot_start.unwrap_or(self.pos);
        let name_tok = self.peek();
        let name = if name_tok == T::STRING {
            let raw = self.text();
            if !is_quoted(raw) {
                return Err(self.error_str("malformed quoted column name: missing surrounding quotes"));
            }
            let n = self.unescape_body(&raw[1..raw.len() - 1], "string literal")?;
            self.pos += 1;
            n
        } else if is_fqn_segment_token(name_tok) {
            let n = self.text().to_vec();
            self.pos += 1;
            n
        } else {
            return Err(self.error_str("expected column name after '~'"));
        };
        self.parse_col_spec_tail(name, name_tok_idx, 0, stereotypes, tagged_values)
    }

    /// After a colspec's name: the typed attempt (`~name:Type[m]`, accepted only when a terminator follows), else
    /// one or two lambdas; the span anchored at the name, through a function's body end.
    fn parse_col_spec_tail(
        &mut self,
        name: Vec<u16>,
        name_tok_idx: usize,
        start_col_shift: i32,
        stereotypes: Vec<Box<PStereotype>>,
        tagged_values: Vec<Box<PTaggedValue>>,
    ) -> R<ColSpec> {
        crate::stack::check();
        let mut function1: Option<LambdaFunction> = None;
        let mut function2: Option<LambdaFunction> = None;
        if !self.at_end() && self.peek() == T::COLON {
            self.pos += 1;
            let colon_mark = self.pos;
            if self.looks_like_column_type() {
                if let Some((col_type, col_mult)) = self.try_typed_col_spec()? {
                    return Ok(ColSpec {
                        name: JStr(name),
                        function1: None,
                        function2: None,
                        alias: None,
                        args: crate::nodes::empty(),
                        qualified: false,
                        pos: self.col_spec_span(name_tok_idx, self.pos - 1, start_col_shift),
                        col_type: Some(col_type),
                        col_type_mult: col_mult,
                        stereotypes: stereotypes.into_list(),
                        tagged_values: tagged_values.into_list(),
                    });
                }
                self.pos = colon_mark;
            }
            function1 = Some(self.parse_column_lambda()?);
            if !self.at_end() && self.peek() == T::COLON {
                self.pos += 1;
                function2 = Some(self.parse_column_lambda()?);
            }
        }
        // a bare spec spans its name through its last token too (main at e1ec68ff6f, SpecParser.java:2521; item S4)
        let pos = self.col_spec_span(name_tok_idx, self.pos - 1, start_col_shift);
        Ok(ColSpec {
            name: JStr(name),
            function1: function1.map(Arc::new),
            function2: function2.map(Arc::new),
            alias: None,
            args: crate::nodes::empty(),
            qualified: false,
            pos,
            col_type: None,
            col_type_mult: None,
            stereotypes: stereotypes.into_list(),
            tagged_values: tagged_values.into_list(),
        })
    }

    fn col_spec_span(&self, from: usize, to: usize, start_col_shift: i32) -> Span {
        let mut s = self.span_of(from, to);
        s.start_column += start_col_shift;
        boxed(s)
    }

    /// A `{` opening tagged values (`{profile.tag='v'}`) rather than a lambda: an identifier path then `.`.
    fn looks_like_tagged_values(&self) -> bool {
        let ts = self.tokens;
        let mut k = self.pos + 1;
        if k >= ts.count() || !is_fqn_segment_token(ts.ty(k)) {
            return false;
        }
        k += 1;
        while k + 1 < ts.count() && ts.ty(k) == T::PATH_SEPARATOR && is_fqn_segment_token(ts.ty(k + 1)) {
            k += 2;
        }
        k < ts.count() && ts.ty(k) == T::DOT
    }

    /// The cheap pre-check: do the tokens after `:` spell `FQN (<...>)? ((...))? ([mult])?` and then a terminator?
    fn looks_like_column_type(&self) -> bool {
        let ts = self.tokens;
        let n = ts.count();
        let mut k = self.pos;
        if k >= n || !is_fqn_segment_token(ts.ty(k)) {
            return false;
        }
        k += 1;
        while k + 1 < n && ts.ty(k) == T::PATH_SEPARATOR && is_fqn_segment_token(ts.ty(k + 1)) {
            k += 2;
        }
        for (open, close) in [
            (T::LESS_THAN, T::GREATER_THAN),
            (T::PAREN_OPEN, T::PAREN_CLOSE),
            (T::BRACKET_OPEN, T::BRACKET_CLOSE),
        ] {
            if k < n && ts.ty(k) == open {
                let mut depth = 1;
                k += 1;
                while k < n && depth > 0 {
                    let t = ts.ty(k);
                    if t == open {
                        depth += 1;
                    } else if t == close {
                        depth -= 1;
                    }
                    k += 1;
                }
            }
        }
        if k >= n {
            return true;
        }
        matches!(
            ts.ty(k),
            T::COMMA | T::BRACKET_CLOSE | T::SEMI_COLON | T::PAREN_CLOSE | T::BRACE_CLOSE
        )
    }

    /// `tryTypedColSpec`: a type and an optional multiplicity followed by a terminator, or nothing (a
    /// `ParseException` on the way is nothing; the caller restores the cursor).
    fn try_typed_col_spec(&mut self) -> R<Option<(TypeExpression, Option<Multiplicity>)>> {
        crate::stack::check();
        let attempt = (|| -> R<(TypeExpression, Option<Multiplicity>)> {
            let col_type = self.parse_type()?;
            let col_mult = if !self.at_end() && self.peek() == T::BRACKET_OPEN {
                Some(self.parse_multiplicity()?)
            } else {
                None
            };
            Ok((col_type, col_mult))
        })();
        match attempt {
            Ok(typed) => {
                if self.at_end()
                    || matches!(
                        self.peek(),
                        T::COMMA | T::BRACKET_CLOSE | T::SEMI_COLON | T::PAREN_CLOSE | T::BRACE_CLOSE
                    )
                {
                    Ok(Some(typed))
                } else {
                    Ok(None)
                }
            }
            Err(e) if e.is_parse_exception() => Ok(None),
            Err(e) => Err(e),
        }
    }

    fn parse_col_spec_array(&mut self) -> R<ColSpecArray> {
        crate::stack::check();
        let open = self.pos;
        self.pos += 1;
        let mut specs = Vec::new();
        if !self.at_end() && self.peek() == T::BRACKET_CLOSE {
            self.pos += 1;
            return Ok(ColSpecArray {
                col_specs: specs.into_list(),
                pos: self.span(open, self.pos - 1),
            });
        }
        specs.push(Arc::new(self.parse_one_col_spec()?));
        while !self.at_end() && self.peek() == T::COMMA {
            self.pos += 1;
            if !self.at_end() && self.peek() == T::BRACKET_CLOSE {
                return Err(self.error_str("trailing comma in ColSpec array"));
            }
            specs.push(Arc::new(self.parse_one_col_spec()?));
        }
        self.expect_msg(T::BRACKET_CLOSE, "expected ']' to close ColSpec array")?;
        Ok(ColSpecArray {
            col_specs: specs.into_list(),
            pos: self.span(open, self.pos - 1),
        })
    }

    /// A lambda after a colspec's `:` -- the four lambda forms, else a general expression as a parameterless thunk.
    fn parse_column_lambda(&mut self) -> R<LambdaFunction> {
        crate::stack::check();
        if self.at_end() {
            return Err(self.error_str("expected lambda after ':' in column spec"));
        }
        let t = self.peek();
        if t == T::PIPE {
            return self.parse_lambda_pipe();
        }
        if t == T::BRACE_OPEN {
            return self.parse_lambda_function();
        }
        if is_identifier_token(t) {
            if self.pos + 1 < self.tokens.count() && self.tokens.ty(self.pos + 1) == T::PIPE {
                return self.parse_single_param_lambda();
            }
            if self.pos + 1 < self.tokens.count()
                && self.tokens.ty(self.pos + 1) == T::COLON
                && self.looks_like_typed_lambda_param()?
            {
                return self.parse_single_param_lambda();
            }
        }
        let body = self.parse_combined_expression()?;
        Ok(lambda([], [body], None))
    }

    // -------------------------------------------------------------------- type annotations

    /// `@Type`, `@Type<args>`, `@Varchar(200)`, `@Mass~Kilogram`, `@Relation<(...)>`, `@(...)`, the platform's `@[m]`.
    fn parse_type_annotation(&mut self) -> R<TypeAnnotation> {
        crate::stack::check();
        let at_tok = self.pos;
        self.pos += 1;
        let platform = !self.dialect.refuses_platform_dialect();
        if platform && !self.at_end() && self.peek() == T::BRACKET_OPEN {
            let multiplicity = self.parse_multiplicity()?;
            return Ok(TypeAnnotation::TypeAnnotationMultiplicityRef(Arc::new(
                TypeAnnotationMultiplicityRef {
                    multiplicity,
                    pos: self.span(at_tok, self.pos - 1),
                },
            )));
        }
        if !self.at_end() && self.peek() == T::PAREN_OPEN {
            let open = self.pos;
            let columns = self.parse_relation_shape()?;
            self.refuse_wildcard_columns(open, None)?;
            return Ok(TypeAnnotation::TypeAnnotationRelationShape(Arc::new(
                TypeAnnotationRelationShape {
                    columns: columns.into_list(),
                    spelled_name: None,
                    type_span: self.span(at_tok, self.pos - 1),
                    pos: self.span(at_tok, self.pos - 1),
                },
            )));
        }
        if !is_fqn_segment_token(self.peek()) {
            return Err(self.error_str("expected type name after '@'"));
        }
        let name_start = self.pos;
        let mut name = self.parse_qualified_name()?;
        if !self.at_end()
            && self.peek() == T::TILDE
            && self.pos + 1 < self.tokens.count()
            && is_fqn_segment_token(self.tokens.ty(self.pos + 1))
        {
            self.pos += 1;
            name.push(ch(b'~'));
            name.extend_from_slice(self.text());
            self.pos += 1;
        }
        if spelled_relation(&name)
            && !self.at_end()
            && self.peek() == T::LESS_THAN
            && self.pos + 1 < self.tokens.count()
            && self.tokens.ty(self.pos + 1) == T::PAREN_OPEN
        {
            let less_than = self.pos;
            self.pos += 1;
            let columns = self.parse_relation_shape()?;
            if self.dialect.holds_to_the_engines_walk() && columns.is_empty() {
                return Err(refused_at(self.tokens, less_than, JStr::from("Unexpected token '<'")));
            }
            self.refuse_wildcard_columns(less_than + 1, Some(less_than))?;
            self.expect_msg(T::GREATER_THAN, "expected '>' to close @Relation type annotation")?;
            return Ok(TypeAnnotation::TypeAnnotationRelationShape(Arc::new(
                TypeAnnotationRelationShape {
                    columns: columns.into_list(),
                    spelled_name: Some(JStr(name)),
                    type_span: self.span(name_start, self.pos - 1),
                    pos: self.span(at_tok, self.pos - 1),
                },
            )));
        }
        if !self.at_end() && self.peek() == T::PAREN_OPEN {
            let tvv = self.parse_type_variable_values()?;
            let t = TypeExpression::TypeExpressionGeneric(Box::new(TypeExpressionGeneric {
                name: JStr(name),
                arguments: Vec::new(),
                multiplicity_arguments: Vec::new(),
                type_variable_values: tvv,
                pos: self.span(name_start, self.pos - 1),
            }));
            return Ok(named(t, self.span(at_tok, self.pos - 1)));
        }
        let t = if !self.at_end() && self.peek() == T::LESS_THAN {
            let mut mult = Vec::new();
            let args = self.parse_type_arguments(&mut mult)?;
            TypeExpression::TypeExpressionGeneric(Box::new(TypeExpressionGeneric {
                name: JStr(name),
                arguments: args,
                multiplicity_arguments: mult,
                type_variable_values: Vec::new(),
                pos: self.span(name_start, self.pos - 1),
            }))
        } else {
            name_ref(JStr(name), self.span(name_start, self.pos - 1))
        };
        Ok(named(t, self.span(at_tok, self.pos - 1)))
    }

    /// A wildcard column legend-engine's grammar has no rule for (the user's ruling 12 of 2026-11-09; PARITY row 69),
    /// in the columns from token `from`: at its `?`, or at the `<` of a spelled `@Relation<(...)>`, which its grammar
    /// admits only for columns it can read.
    fn refuse_wildcard_columns(&self, from: usize, spelled_at: Option<usize>) -> R<()> {
        crate::stack::check();
        if !self.dialect.holds_to_the_engines_walk() {
            return Ok(());
        }
        match (from..self.pos).find(|&t| self.tokens.ty(t) == T::QUESTION) {
            Some(question) => {
                let at = spelled_at.unwrap_or(question);
                Err(refused_at(
                    self.tokens,
                    at,
                    jcat!("Unexpected token '", self.tokens.text(at), "'"),
                ))
            }
            None => Ok(()),
        }
    }

    /// `(col:Type, ...)` of a relation-shape annotation: the cursor on `(`, left past `)`.
    fn parse_relation_shape(&mut self) -> R<Vec<Box<TypeAnnotationRelationShapeColumn>>> {
        crate::stack::check();
        self.pos += 1;
        let mut columns = Vec::new();
        if !self.at_end() && self.peek() != T::PAREN_CLOSE {
            columns.push(Box::new(self.parse_shape_column()?));
            while !self.at_end() && self.peek() == T::COMMA {
                self.pos += 1;
                if !self.at_end() && self.peek() == T::PAREN_CLOSE {
                    return Err(self.error_str("trailing comma in @Relation columns"));
                }
                columns.push(Box::new(self.parse_shape_column()?));
            }
        }
        self.expect_msg(T::PAREN_CLOSE, "expected ')' to close @Relation columns")?;
        Ok(columns)
    }

    /// One `(name | 'quoted' | ?) : (Type | ?) [mult]?` column (`SpecParser.parseRelationColumn`): `[0..1]`
    /// undeclared.
    fn parse_shape_column(&mut self) -> R<TypeAnnotationRelationShapeColumn> {
        crate::stack::check();
        if self.at_end() {
            return Err(self.error_str("expected column name or '?' inside @Relation"));
        }
        let name_tok = self.peek();
        let name_tok_idx = self.pos;
        let name = if name_tok == T::QUESTION {
            self.pos += 1;
            None
        } else if name_tok == T::STRING {
            let raw = self.text();
            if !is_quoted(raw) {
                return Err(self.error_str("malformed quoted column name inside @Relation"));
            }
            let n = self.unescape_body(&raw[1..raw.len() - 1], "string literal")?;
            self.pos += 1;
            Some(JStr(n))
        } else if is_fqn_segment_token(name_tok) {
            let n = JStr::from(self.text());
            self.pos += 1;
            Some(n)
        } else {
            return Err(self.error(jcat!("expected column name or '?' inside @Relation, got ", name_tok)));
        };
        self.expect_msg(T::COLON, "expected ':' after column name inside @Relation")?;
        let r#type = if !self.at_end() && self.peek() == T::QUESTION {
            self.pos += 1;
            TypeAnnotation::TypeAnnotationWildcard(Arc::new(TypeAnnotationWildcard {}))
        } else {
            named(self.parse_type()?, None)
        };
        let multiplicity = if !self.at_end() && self.peek() == T::BRACKET_OPEN {
            self.parse_multiplicity()?
        } else {
            concrete(0, Some(1))
        };
        Ok(TypeAnnotationRelationShapeColumn {
            name,
            r#type,
            multiplicity,
            pos: self.span(name_tok_idx, self.pos - 1),
        })
    }

    // -------------------------------------------------------------------- path literals

    /// `#/Type/prop1/prop2(args)!alias#`: its segments with their offsets into the literal, the navigation lambda
    /// it means, a dated segment's arguments re-parsed as `|arg` expressions and scanned charwise for the wire.
    fn parse_path_literal(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let text = self.text();
        let lit_tok = self.pos;
        self.pos += 1;
        // `#/` as the last token, no closing `#` to cut: the engine refuses at the literal (PARITY row 84)
        if text.len() < 3 {
            return Err(throw_at(self.tokens, lit_tok, jcat!("Unexpected token '", text, "'")).as_refusal());
        }
        let inner = ustr::substring(text, 2, text.len() as isize - 1)?;
        let segs = split_char(inner, ch(b'/'));
        if self.dialect.holds_to_the_engines_walk()
            && let Some(at) = path_literal_stop(text)
        {
            let line_starts: Vec<i32> = text
                .iter()
                .enumerate()
                .filter(|&(_, &c)| c == ch(b'\n'))
                .map(|(k, _)| k as i32 + 1)
                .collect();
            let (line, column) = crate::protocol::island_place(
                &line_starts,
                text.len() as i32,
                &self.span_of(lit_tok, lit_tok),
                at as i32 - 1,
            );
            return Err(JavaError::parse(JStr::from("Unexpected token"), line, column).as_refusal());
        }
        // the TYPE segment is a well-formed qualified name: no single or triple colons
        {
            let tseg = strip(&segs[0]);
            let mut colons = 0;
            for (ci, &c) in tseg.iter().enumerate() {
                if c == ch(b':') {
                    colons += 1;
                    if colons > 2 || ci == 0 || ci == tseg.len() - 1 {
                        return Err(self.error_str("Unexpected token"));
                    }
                } else {
                    if colons == 1 {
                        return Err(self.error_str("Unexpected token"));
                    }
                    colons = 0;
                }
            }
            if colons == 1 {
                return Err(self.error_str("Unexpected token"));
            }
        }
        let line_starts: Vec<i32> = text
            .iter()
            .enumerate()
            .filter(|&(_, &c)| c == ch(b'\n'))
            .map(|(k, _)| k as i32 + 1)
            .collect();
        let mut pieces: Vec<Box<PathLiteralSegment>> = Vec::new();
        let mut has_dated = false;
        let mut cursor: isize = 2; // the current segment's first char within the literal
        let mut body = vs_var(variable(JStr::from("_path")));
        let mut alias: Option<JStr> = None;
        for i in 1..segs.len() {
            cursor += segs[i - 1].len() as isize + 1;
            let raw_seg: &[u16] = &segs[i];
            let mut seg: &[u16] = strip(raw_seg);
            let lead =
                index_of_units(raw_seg, if seg.is_empty() { &[] } else { &seg[..1] }, 0).map_or(-1, |v| v as isize);
            // the LAST segment may carry '!alias'
            if let Some(bang) = index_of(seg, ch(b'!'), 0)
                && i == segs.len() - 1
                && bang > 0
                && is_word(&seg[..bang])
                && is_word(&seg[bang + 1..])
            {
                alias = Some(JStr::from(&seg[bang + 1..]));
                seg = &seg[..bang];
            }
            let open = index_of(seg, ch(b'('), 0);
            let is_dated_seg = open.is_some_and(|o| {
                o > 0 && ends_with(seg, ")") && is_word(&seg[..o]) && index_of(seg, ch(b')'), 0) == Some(seg.len() - 1)
            });
            let inner_end = |s: &[u16]| (cursor + lead + s.len() as isize - 1) as i32;
            if is_dated_seg {
                let o = open.expect("a dated segment has its '('");
                if strip(&seg[o + 1..seg.len() - 1]).is_empty() && self.dialect.refuses_platform_dialect() {
                    // prop(): at the engine's and lite's dialects the property itself
                    let name = JStr::from(&seg[..o]);
                    pieces.push(Box::new(PathLiteralSegment {
                        name: name.clone(),
                        inner_start: cursor as i32,
                        inner_end: inner_end(seg),
                        args: Vec::new(),
                        unsupported_arg: false,
                    }));
                    body = property(body, name, None);
                    continue;
                }
                // the argument scan indexes rawSeg, which starts at the cursor
                let from = index_of(raw_seg, ch(b'('), 0).map_or(-1, |v| v as isize) + 1;
                let to = last_index_of(raw_seg, ch(b')')).map_or(-1, |v| v as isize);
                // the engine re-lexes the literal, a first line's columns shifted by its own; every door at its dialect
                // refuses what its grammar stops at (the user's rulings 12 and 16 of 2026-11-09,
                // docs/rust-port/PHASE2.md section 6; PARITY row 81)
                if self.dialect.holds_to_the_engines_walk()
                    && let Some(at) = path_args_refused(raw_seg, from, to, false)
                {
                    let (line, column) = crate::protocol::island_place(
                        &line_starts,
                        text.len() as i32,
                        &self.span_of(lit_tok, lit_tok),
                        (cursor + at) as i32 - 1,
                    );
                    return Err(JavaError::parse(
                        JStr::from("this argument of a dated path segment is not supported in Legend Engine"),
                        line,
                        column,
                    )
                    .as_refusal());
                }
                let dated_name = JStr::from(&seg[..o]);
                let dated_args = &seg[o + 1..seg.len() - 1];
                has_dated = true;
                let mut args = vec![body];
                for arg in split_top_level(dated_args) {
                    let stripped = strip(&arg);
                    let mut src = u("|");
                    src.extend_from_slice(stripped);
                    let parsed = parse(&src, self.dialect.quoted())?;
                    args.push(match parsed {
                        VS::LambdaFunction(lf) if lf.body.len() == 1 => {
                            lf.body.first().cloned().expect("a one-statement body")
                        }
                        _ => vs_var(variable(JStr::from(stripped))),
                    });
                }
                let mut wire_args = Vec::new();
                let mut unsupported = false;
                self.scan_path_args(raw_seg, from, to, cursor, &mut wire_args, &mut unsupported, false)?;
                pieces.push(Box::new(PathLiteralSegment {
                    name: dated_name.clone(),
                    inner_start: cursor as i32,
                    inner_end: inner_end(seg),
                    args: wire_args,
                    unsupported_arg: unsupported,
                }));
                body = vs_fn(applied(dated_name, args, None));
                continue;
            }
            if !is_word(seg) {
                return Err(self.error(jcat!(
                    "navigation path segment '",
                    seg,
                    "' uses an unsupported path feature (only plain property segments desugar): ",
                    text
                )));
            }
            pieces.push(Box::new(PathLiteralSegment {
                name: JStr::from(seg),
                inner_start: cursor as i32,
                inner_end: inner_end(seg),
                args: Vec::new(),
                unsupported_arg: false,
            }));
            body = property(body, JStr::from(seg), None);
        }
        let start_type = JStr::from(strip(&segs[0]));
        let param = Variable {
            name: JStr::from("_path"),
            r#type: Some(name_ref(start_type.clone(), None)),
            multiplicity: None,
            pos: None,
        };
        let desugared = lambda([param], [body], None);
        Ok(VS::PathLiteral(Arc::new(PathLiteral {
            start_type,
            segments: pieces.into_list(),
            desugared: Arc::new(desugared),
            alias,
            has_dated_segment: has_dated,
            pos: self.span(lit_tok, lit_tok),
            literal_length: text.len() as i32,
            line_starts: line_starts.into_list(),
        })))
    }

    /// A dated segment's argument list `raw_seg[from, to)` scanned charwise; a collection recurses one level; a kind
    /// with no probed wire shape marks the literal unsupported.
    #[allow(clippy::too_many_arguments)]
    fn scan_path_args(
        &self,
        raw_seg: &[u16],
        from: isize,
        to: isize,
        base: isize,
        out: &mut Vec<PathLiteralPathArg>,
        unsupported: &mut bool,
        in_collection: bool,
    ) -> R<()> {
        crate::stack::check();
        let mut i = from;
        while i < to && i >= 0 {
            let c = raw_seg[i as usize];
            if is_whitespace(c) || c == ch(b',') {
                i += 1;
                continue;
            }
            if c == ch(b'[') && !in_collection {
                let close = matching_bracket(raw_seg, i, to);
                if close < 0 {
                    *unsupported = true;
                    return Ok(());
                }
                let mut elems = Vec::new();
                self.scan_path_args(raw_seg, i + 1, close, base, &mut elems, unsupported, true)?;
                out.push(PathLiteralPathArg::PathLiteralPathArgCollectionArg(Box::new(
                    PathLiteralPathArgCollectionArg { elements: elems },
                )));
                i = close + 1;
                continue;
            }
            let sc = self.scan_scalar(raw_seg, i, to)?;
            let (s, e) = ((base + sc.s) as i32, (base + sc.e) as i32);
            match sc.kind {
                ScalarKind::Skip => {}
                ScalarKind::Latest => out.push(PathLiteralPathArg::PathLiteralPathArgLatest(Box::new(
                    PathLiteralPathArgLatest { start: s, end: e },
                ))),
                ScalarKind::Date => {
                    if is_date_body(&sc.a) {
                        out.push(PathLiteralPathArg::PathLiteralPathArgDateArg(Box::new(
                            PathLiteralPathArgDateArg {
                                value: JStr(sc.a.clone()),
                                start: s,
                                end: e,
                            },
                        )));
                    } else {
                        *unsupported = true;
                    }
                }
                ScalarKind::Int => out.push(PathLiteralPathArg::PathLiteralPathArgIntArg(Box::new(
                    PathLiteralPathArgIntArg {
                        value: sc.int_value,
                        start: s,
                        end: e,
                    },
                ))),
                ScalarKind::String => out.push(PathLiteralPathArg::PathLiteralPathArgStrArg(Box::new(
                    PathLiteralPathArgStrArg {
                        value: JStr(sc.a.clone()),
                        start: s,
                        end: e,
                    },
                ))),
                ScalarKind::Enum => out.push(PathLiteralPathArg::PathLiteralPathArgEnumArg(Box::new(
                    PathLiteralPathArgEnumArg {
                        full_path: JStr(sc.a.clone()),
                        value: JStr(sc.b.clone()),
                    },
                ))),
                ScalarKind::Numericish | ScalarKind::Bool | ScalarKind::Var | ScalarKind::Other => *unsupported = true,
            }
            i = sc.next;
        }
        Ok(())
    }

    /// `IslandScan.scanScalar`: THE one scalar reader for island argument text, this parser its error anchor.
    fn scan_scalar(&self, src: &[u16], i: isize, limit: isize) -> R<Scalar> {
        crate::stack::check();
        let at = |k: isize| src[k as usize];
        let c = at(i);
        if c == ch(b'/') && i + 1 < limit && at(i + 1) == ch(b'/') {
            let mut k = i;
            while k < limit && at(k) != ch(b'\n') {
                k += 1;
            }
            return Ok(Scalar::of(ScalarKind::Skip, &[], &[], 0, i, k, k));
        }
        if c == ch(b'%') {
            let mut k = i + 1;
            while k < limit && (is_letter_or_digit(at(k)) || u("-T:.Z+").contains(&at(k))) {
                k += 1;
            }
            let body = &src[(i + 1) as usize..k as usize];
            if body.is_empty() {
                return Ok(Scalar::of(ScalarKind::Other, &[], &[], 0, i, i, i + 1));
            }
            let kind = if eq(body, "latest") {
                ScalarKind::Latest
            } else {
                ScalarKind::Date
            };
            return Ok(Scalar::of(kind, body, &src[i as usize..k as usize], 0, i, k - 1, k));
        }
        if is_digit(c) {
            let mut k = i;
            while k < limit && is_digit(at(k)) {
                k += 1;
            }
            if k < limit && (at(k) == ch(b'.') || is_graph_ident_char(at(k))) {
                // a float/decimal/suffixed lexeme, consumed whole -- an exponent's sign with it: `1.0E-4` is one number
                // (main at e1ec68ff6f, `IslandScan.java:71-76`; item S8 of stage R)
                while k < limit
                    && (at(k) == ch(b'.')
                        || is_graph_ident_char(at(k))
                        || (at(k) == ch(b'+') || at(k) == ch(b'-')) && (at(k - 1) == ch(b'e') || at(k - 1) == ch(b'E')))
                {
                    k += 1;
                }
                return Ok(Scalar::of(
                    ScalarKind::Numericish,
                    &src[i as usize..k as usize],
                    &[],
                    0,
                    i,
                    k - 1,
                    k,
                ));
            }
            let digits = &src[i as usize..k as usize];
            let int_val =
                parse_long(digits).map_err(|_| self.error(jcat!("integer literal out of range: '", digits, "'")))?;
            return Ok(Scalar::of(ScalarKind::Int, &[], &[], int_val, i, k - 1, k));
        }
        if c == ch(b'\'') {
            let close = closing_quote(src, i + 1, limit);
            if close < 0 {
                return Ok(Scalar::of(ScalarKind::Other, &[], &[], 0, i, limit - 1, limit));
            }
            let value = self.unescape_body(&src[(i + 1) as usize..close as usize], "string literal")?;
            return Ok(Scalar::of(ScalarKind::String, &value, &[], 0, i, close, close + 1));
        }
        if c == ch(b'$') {
            let mut k = i + 1;
            while k < limit && is_graph_ident_char(at(k)) {
                k += 1;
            }
            if k == i + 1 {
                return Ok(Scalar::of(ScalarKind::Other, &[], &[], 0, i, i, i + 1));
            }
            return Ok(Scalar::of(
                ScalarKind::Var,
                &src[(i + 1) as usize..k as usize],
                &[],
                0,
                i + 1,
                k - 1,
                k,
            ));
        }
        if is_letter(c) || c == ch(b'_') {
            let mut k = i;
            while k < limit && (is_graph_ident_char(at(k)) || at(k) == ch(b':')) {
                k += 1;
            }
            let word = &src[i as usize..k as usize];
            if eq(word, "true") || eq(word, "false") {
                let v = if eq(word, "true") { 1 } else { 0 };
                return Ok(Scalar::of(ScalarKind::Bool, word, &[], v, i, k - 1, k));
            }
            if k < limit && at(k) == ch(b'.') {
                let vs = k + 1;
                let mut ve = vs;
                while ve < limit && is_graph_ident_char(at(ve)) {
                    ve += 1;
                }
                if ve > vs {
                    return Ok(Scalar::of(
                        ScalarKind::Enum,
                        word,
                        &src[vs as usize..ve as usize],
                        0,
                        i,
                        ve - 1,
                        ve,
                    ));
                }
            }
            return Ok(Scalar::of(ScalarKind::Other, word, &[], 0, i, k - 1, k));
        }
        Ok(Scalar::of(ScalarKind::Other, &[], &[], 0, i, i, i + 1))
    }

    // -------------------------------------------------------------------- TDS literals

    /// `#TDS{...}#` (the engine's form) or the brace-less `#TDS ... #` (legend-pure's, refused at the engine's
    /// dialect): its untrimmed table as `meta::legend::lite::tds('TDS', table)`.
    fn parse_tds_literal(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let raw = self.text();
        let tok = self.pos;
        self.pos += 1;
        let braced = starts_with(raw, "#TDS{") && ends_with(raw, "}#");
        if !braced && starts_with(raw, "#TDS{") {
            return Err(self.error_str("unterminated #TDS{ literal: no }# closes it"));
        }
        if !braced && self.dialect.refuses_lite_extensions() {
            return Err(self.error_str("brace-less #TDS literal is not supported"));
        }
        let len = raw.len() as isize;
        let inner = if braced {
            ustr::substring(raw, 5, len - 2)?
        } else {
            ustr::substring(raw, 4, if ends_with(raw, "#") { len - 1 } else { len })?
        };
        let tds_string = JStr::from(inner);
        let desugared = applied(
            JStr::from("meta::legend::lite::tds"),
            [cstring(JStr::from("TDS"), None), cstring(tds_string.clone(), None)],
            None,
        );
        Ok(VS::TdsLiteral(Arc::new(TdsLiteral {
            tds_string,
            desugared: Arc::new(desugared),
            pos: self.span(tok, tok),
        })))
    }

    // -------------------------------------------------------------------- DSL islands

    /// An island: legend-engine's section parse takes it whole, its walk reads it.
    fn parse_island(&mut self, read: fn(&mut Self) -> R<ValueSpecification>) -> R<ValueSpecification> {
        crate::stack::check();
        let answer = read(self);
        let last = self.pos - 1;
        let closed = match self.tokens.ty(last) {
            T::ISLAND_END => true,
            T::PATH_LITERAL => self.tokens.text(last).len() > 2,
            _ => false,
        };
        match answer {
            Err(_) if closed && self.dialect.reads_for_syntax() => Ok(vs_var(variable(JStr::default()))),
            answer => answer,
        }
    }

    /// `#{...}#` (a graph-fetch tree), `#>{...}#` (a table reference), a query-text island of a language of
    /// [`IslandLanguage`]'s (`#SQL{...}#`, lite's `#IQ{...}#`, `#Cypher{...}#` and `#TS{...}#`), `#GQL{...}#`, the
    /// platform's legacy `#Class{...}#`: the content collected to the island's `}#` (nested islands kept inside).
    fn parse_dsl(&mut self) -> R<ValueSpecification> {
        crate::stack::check();
        let island_start = self.pos;
        let island_open = self.text();
        self.pos += 1;
        let dsl_type = &island_open[1..island_open.len() - 1];
        let mut content: Vec<u16> = Vec::new();
        let mut depth = 0;
        while !self.at_end() {
            let t = self.peek();
            if t == T::ISLAND_OPEN || t == T::ISLAND_START {
                depth += 1;
                content.extend_from_slice(self.text());
            } else if t == T::ISLAND_END {
                if depth == 0 {
                    self.pos += 1;
                    break;
                }
                depth -= 1;
                content.extend_from_slice(self.text());
            } else if t == T::ISLAND_BRACE_OPEN {
                content.push(ch(b'{'));
            } else if t == T::ISLAND_BRACE_CLOSE {
                content.push(ch(b'}'));
            } else {
                content.extend_from_slice(self.text());
            }
            self.pos += 1;
        }
        if let Some(language) = IslandLanguage::named(dsl_type) {
            return self.query_island(language, dsl_type, content, island_start);
        }
        if dsl_type.is_empty() {
            // the tree is the source between the opener '#{' and the closer '}#'
            let (from, to) = (self.tokens.end(island_start), self.tokens.start(self.pos - 1));
            return self
                .parse_graph_fetch_tree(from, to, island_start)
                .map(|g| VS::GraphFetchLiteral(Arc::new(g)));
        }
        if eq(dsl_type, ">") {
            let content_text = trim(&content);
            let span = self.span_of(island_start, self.pos - 1);
            return self.parse_table_reference(content_text, span).map(vs_fn);
        }
        if eq(dsl_type, "GQL") {
            // parsed from the raw source slice, laid at the opener's end
            let ts = self.tokens;
            let src = ustr::substring(
                ts.source(),
                ts.end(island_start) as isize,
                ts.start(self.pos - 1) as isize,
            )?;
            let document = crate::gql::parse_document(
                src,
                ts.end_line(island_start) as i32,
                ts.end_column(island_start) as i32 + 1,
            )?;
            return Ok(VS::GqlIsland(Arc::new(GqlIsland {
                document: Box::new(document),
                pos: self.span(island_start, self.pos - 1),
            })));
        }
        if eq(dsl_type, "P") || eq(dsl_type, "I") {
            return self.accessor_island(dsl_type, &content, island_start);
        }
        // the platform's legacy graph-fetch spelling puts the root class in the island kind
        if !self.dialect.refuses_platform_dialect() && is_type_name_shaped(dsl_type) {
            let (from, to) = (self.tokens.start(island_start) + 1, self.tokens.start(self.pos - 1) + 1);
            return self
                .parse_graph_fetch_tree(from, to, island_start)
                .map(|g| VS::GraphFetchLiteral(Arc::new(g)));
        }
        Err(self.error(jcat!("unknown DSL island type: '#", dsl_type, "{'")))
    }

    /// `#P{...}#` and `#I{...}#` (main e1ec68ff6f's arm of `parseDsl`, `SpecParser.java:3430-3451`; stage R, step R2).
    /// Main reads `#P{product.accessPoint(values)}#` as a `DataProductAccessor` and `#I{ingest.DATASET | qualifier}#` as an
    /// `IngestAccessor`, at EVERY dialect. Under the parser swap an accessor is REFUSED (ruling 71, area `accessor`):
    /// exactly where main's recognizer ([`Self::accessor_read`], `parseAccessor`) builds one, at the island's first
    /// token. Everywhere else this is main: an `IllegalArgumentException` inside the recognizer is main's placed "the
    /// access point read ..." error; content that is no such read is legend-pure's legacy graph fetch rooted at a class
    /// named `P` or `I` at the platform's dialect (`#P{name}#`, as before), and main's new words at the others.
    fn accessor_island(&mut self, dsl_type: &[u16], content: &[u16], island_start: usize) -> R<ValueSpecification> {
        crate::stack::check();
        let product = eq(dsl_type, "P");
        let content_text = trim(content);
        let span = self.span_of(island_start, self.pos - 1);
        match self.accessor_read(product, content, self.tokens.end(island_start)) {
            Err(AccessorStop::IllegalArgument(m)) => {
                return Err(JavaError::parse(
                    jcat!(
                        "the ",
                        if product { "access point" } else { "dataset" },
                        " read '#",
                        dsl_type,
                        "{",
                        content_text,
                        "}#': ",
                        m
                    ),
                    span.start_line,
                    span.start_column,
                ));
            }
            Err(AccessorStop::Thrown(e)) => return Err(e),
            // main builds an accessor here: the one place the refusal fires
            Ok(true) => {
                return Err(crate::swap_refusal::refusal(
                    if product {
                        "the read of a data product's access point, #P{product.accessPoint}#,"
                    } else {
                        "the read of an ingest's dataset, #I{ingest.DATASET}#,"
                    },
                    crate::swap_refusal::Area::Accessor,
                    span.start_line,
                    span.start_column,
                ));
            }
            Ok(false) => {}
        }
        if !self.dialect.refuses_platform_dialect() {
            let (from, to) = (self.tokens.start(island_start) + 1, self.tokens.start(self.pos - 1) + 1);
            return self
                .parse_graph_fetch_tree(from, to, island_start)
                .map(|g| VS::GraphFetchLiteral(Arc::new(g)));
        }
        Err(throw_at(
            self.tokens,
            island_start,
            jcat!(
                "'#",
                dsl_type,
                "{",
                content_text,
                "}#' is no ",
                if product {
                    "access point's read: a data product's access point is read as #P{product.accessPoint}#"
                } else {
                    "dataset's read: an ingest's dataset is read as #I{ingest.DATASET}#"
                },
                ", a name that is no identifier quoted"
            ),
        ))
    }

    /// `parseAccessor(product, text, from, span)`, as a recognizer: whether main BUILDS an accessor of the content
    /// `text`, at `from` in the source (`Ok(false)` where main answers null: the content is no such read). An element's
    /// name, a `.`, the name of what is read of it; then for a product nothing or `( values )`
    /// ([`Self::access_point_values`]), for an ingest nothing or `| word` (`IngestAccessor.Qualifier.of`).
    fn accessor_read(&self, product: bool, text: &[u16], from: usize) -> Result<bool, AccessorStop> {
        crate::stack::check();
        let Ok(inner_tokens) = self.tokens.lex_range(from, from + text.len()) else {
            return Err(AccessorStop::Thrown(JavaError::java(
                "java.lang.IndexOutOfBoundsException",
                JStr::from(format!("lexRange({from}, {}) outside the source", from + text.len())),
            )));
        };
        let mut inner = SpecParser::new(&inner_tokens, self.span_source_id.clone(), self.dialect, false);
        if !is_identifier_token(inner.peek()) {
            return Ok(false);
        }
        let name = inner.parse_qualified_name().map_err(AccessorStop::Thrown)?;
        crate::escapes::unquote_path(&name).map_err(|m| AccessorStop::IllegalArgument(JStr::from(m)))?;
        if inner.peek() != T::DOT || !is_identifier_token(inner.peek_at(1)) {
            return Ok(false);
        }
        inner.advance().map_err(AccessorStop::Thrown)?;
        inner.parse_identifier().map_err(AccessorStop::Thrown)?;
        let rest = strip(&text[inner.tokens.end(inner.pos - 1) - from..]);
        if product {
            if rest.is_empty() {
                return Ok(true);
            }
            if !(rest[0] == ch(b'(') && rest[rest.len() - 1] == ch(b')')) {
                return Ok(false);
            }
            self.access_point_values(&rest[1..rest.len() - 1])?;
            return Ok(true);
        }
        if rest.is_empty() {
            return Ok(true);
        }
        if rest[0] != ch(b'|') {
            return Ok(false);
        }
        let word = strip(&rest[1..]);
        const WORDS: [&str; 4] = ["metadata", "incoming", "milestoned", "incomingMilestoned"];
        if WORDS.iter().any(|w| eq(word, w)) {
            return Ok(true);
        }
        Err(AccessorStop::IllegalArgument(jcat!(
            "'",
            word,
            "' is not what an ingest accessor reads of a dataset: it reads its rows, or one of ",
            WORDS.join(", ").as_str()
        )))
    }

    /// `AccessPointValues.list(brackets)`, as a check: the values between an access point's brackets each a literal,
    /// a variable, an enumeration's value or a list of these; anything else main's `IllegalArgumentException`, by its
    /// words. (The values themselves are not built: the accessor that would hold them is refused under the swap.)
    fn access_point_values(&self, text: &[u16]) -> Result<(), AccessorStop> {
        self.access_point_list(text, 0, false).map(|_| ())
    }

    /// `AccessPointValues.readList`: the values at `from`, separated by commas, to the text's end or, `inner` a list,
    /// its `]`; where they end.
    fn access_point_list(&self, text: &[u16], from: usize, inner: bool) -> Result<usize, AccessorStop> {
        crate::stack::check();
        let ends = |at: usize| -> Result<bool, AccessorStop> {
            if inner && at == text.len() {
                return Err(AccessorStop::IllegalArgument(JStr::from(
                    "a list of values is not closed",
                )));
            }
            Ok(at == text.len() || inner && text[at] == ch(b']'))
        };
        let skip_blanks = |from: usize| {
            let mut at = from;
            while at < text.len() && is_whitespace(text[at]) {
                at += 1;
            }
            at
        };
        let mut at = skip_blanks(from);
        while !ends(at)? {
            let value = at;
            at = skip_blanks(self.access_point_value(text, value, inner)?);
            if ends(at)? {
                break;
            }
            if text[at] != ch(b',') {
                return Err(access_point_refused(text, value));
            }
            at = skip_blanks(at + 1);
            if ends(at)? {
                return Err(access_point_refused(text, at));
            }
        }
        Ok(at)
    }

    /// `AccessPointValues.readValue`: the value at `from`; where it ends.
    fn access_point_value(&self, text: &[u16], from: usize, inner: bool) -> Result<usize, AccessorStop> {
        crate::stack::check();
        if !inner && text[from] == ch(b'[') {
            return Ok(self.access_point_list(text, from + 1, true)? + 1);
        }
        let negative = text[from] == ch(b'-');
        let at = if negative { from + 1 } else { from };
        if at == text.len() {
            return Err(access_point_refused(text, from));
        }
        // `IslandScan.scanScalar`'s two IllegalArgumentExceptions, by their words (this crate's scanner places them
        // at its parser instead: its callers' rule, items.tsv S5)
        let limit = text.len() as isize;
        if is_digit(text[at]) {
            let mut k = at;
            while k < text.len() && is_digit(text[k]) {
                k += 1;
            }
            let lexeme = k < text.len() && (text[k] == ch(b'.') || is_graph_ident_char(text[k]));
            if !lexeme && parse_long(&text[at..k]).is_err() {
                return Err(AccessorStop::IllegalArgument(jcat!(
                    "integer literal out of range: '",
                    &text[at..k],
                    "'"
                )));
            }
        } else if text[at] == ch(b'\'') {
            let close = closing_quote(text, at as isize + 1, limit);
            if close >= 0
                && let Err(m) = crate::escapes::unescape_java_like(&text[at + 1..close as usize])
            {
                return Err(AccessorStop::IllegalArgument(jcat!("malformed string literal: ", m)));
            }
        }
        let mut s = self
            .scan_scalar(text, at as isize, limit)
            .map_err(AccessorStop::Thrown)?;
        if s.kind == ScalarKind::Numericish {
            // main e1ec68ff6f's scan takes an exponent's sign (`1.0E-4` is one number: IslandScan.java:73-74, items.tsv
            // S8). This crate's scanner is still the pin's there (S8 is R3's, for the path literals it also serves),
            // so the number is read on here as main's one loop reads it: the refusal fires where main builds
            let mut k = s.next as usize;
            while k < text.len()
                && (text[k] == ch(b'.')
                    || is_graph_ident_char(text[k])
                    || ((text[k] == ch(b'+') || text[k] == ch(b'-'))
                        && (text[k - 1] == ch(b'e') || text[k - 1] == ch(b'E'))))
            {
                k += 1;
            }
            s.a = text[at..k].to_vec();
            s.next = k as isize;
        }
        if negative && s.kind != ScalarKind::Int && s.kind != ScalarKind::Numericish {
            return Err(access_point_refused(text, from));
        }
        match s.kind {
            ScalarKind::Int
            | ScalarKind::String
            | ScalarKind::Bool
            | ScalarKind::Latest
            | ScalarKind::Var
            | ScalarKind::Enum => {}
            ScalarKind::Numericish => {
                // `number(text, from, digits)`: a Float, or with `D` a Decimal; a NumberFormatException is no value
                let mut digits: Vec<u16> = if negative { vec![ch(b'-')] } else { Vec::new() };
                digits.extend_from_slice(&s.a);
                let decimal = matches!(digits.last(), Some(&c) if c == ch(b'D') || c == ch(b'd'));
                let big = if decimal {
                    &digits[..digits.len() - 1]
                } else {
                    &digits[..]
                };
                if BigDecimal::parse_units(big).is_err() || (!decimal && parse_double(&digits).is_err()) {
                    return Err(access_point_refused(text, from));
                }
            }
            ScalarKind::Date => {
                let read = if s.a.contains(&ch(b':')) && !s.a.contains(&ch(b'-')) {
                    parse_time(&s.a).map(|_| ())
                } else {
                    parse_date(&s.a, true).map(|_| ())
                };
                match read {
                    Ok(()) => {}
                    Err(TemporalError::IllegalArgument(m)) => return Err(AccessorStop::IllegalArgument(m)),
                    Err(TemporalError::DateTime(m)) => {
                        return Err(AccessorStop::Thrown(JavaError::java("java.time.DateTimeException", m)));
                    }
                    Err(TemporalError::IllegalState(m)) => {
                        return Err(AccessorStop::Thrown(JavaError::java(
                            "java.lang.IllegalStateException",
                            m,
                        )));
                    }
                }
            }
            ScalarKind::Skip | ScalarKind::Other => return Err(access_point_refused(text, from)),
        }
        Ok(s.next as usize)
    }

    /// A query-text island (`#SQL{...}#`, `#IQ{...}#`, `#IQ:<profile>{...}#`, `#Cypher{...}#`, `#TS{...}#`): its
    /// language's facts are [`IslandLanguage`]'s, its text untrimmed. A lite extension is refused at the engine's
    /// dialect as any unknown island type; a profile outside the language's closed set is refused by name.
    fn query_island(
        &self,
        language: IslandLanguage,
        dsl_type: &[u16],
        text: Vec<u16>,
        island_start: usize,
    ) -> R<ValueSpecification> {
        crate::stack::check();
        if language.lite_extension() && self.dialect.refuses_lite_extensions() {
            return Err(self.error(jcat!("unknown DSL island type: '#", dsl_type, "{'")));
        }
        let profile = language.profile_of(dsl_type);
        if let Some(p) = profile
            && let Some(unknown) = language.unknown_profile(p)
        {
            return Err(throw_at(self.tokens, island_start, unknown));
        }
        Ok(VS::SqlIsland(Arc::new(SqlIsland {
            sql: JStr(text),
            pos: self.span(island_start, self.pos - 1),
            language,
            profile: profile.map(JStr::from),
        })))
    }

    /// `#>{db::path.TABLE}#` as `tableReference(db, 'schema.TABLE')`, split at the first dot after the `::` path; a
    /// store alone legal. A damaged island's junk is the engine's `Unexpected token`.
    fn parse_table_reference(&self, content: &[u16], span: SourceInfo) -> R<AppliedFunction> {
        crate::stack::check();
        // one of `()|;={}` or a line break (compared as units: no string is built to look a unit up in)
        if content
            .iter()
            .any(|&c| matches!(c, 0x28 | 0x29 | 0x7C | 0x3B | 0x3D | 0x7B | 0x7D | 0x0A))
        {
            return Err(JavaError::parse(
                JStr::from("Unexpected token"),
                span.start_line,
                span.start_column,
            ));
        }
        let path_end = last_index_of_str(content, "::");
        let dot = index_of(content, ch(b'.'), path_end.map_or(0, |p| p + 2));
        let (db, rest) = match dot {
            None => (content, None),
            Some(d) => (&content[..d], Some(&content[d + 1..])),
        };
        // the database and the table if named: the list built straight in, its length known
        let database = ptr(JStr::from(db), None);
        let params = match rest {
            None => [database].into_list(),
            Some(r) => [database, cstring(JStr::from(r), None)].into_list(),
        };
        Ok(applied_full(
            JStr::from("tableReference"),
            params,
            boxed(span),
            false,
            false,
            false,
            true,
        ))
    }

    /// A graph-fetch tree: its source slice re-lexed in place (absolute spans) and read by a parser of its own.
    fn parse_graph_fetch_tree(&self, from: usize, to: usize, island_start: usize) -> R<GraphFetchLiteral> {
        crate::stack::check();
        // `#{` as the last token: an empty tree, past the end (the raw `lexRange` refusal until 2026-11-09, ruling 4 of
        // docs/rust-port/PHASE2.md section 6; PARITY row 83)
        if from > to {
            return Err(throw_at(
                self.tokens,
                island_start,
                JStr::from("Graph fetch tree must not be empty"),
            )
            .as_refusal());
        }
        let inner_tokens = self
            .tokens
            .lex_range(from, to)
            .expect("an island's content lies inside its source");
        if inner_tokens.count() == 0 {
            return Err(JavaError::parse(
                JStr::from("Graph fetch tree must not be empty"),
                self.tokens.start_line(island_start) as i32,
                self.tokens.start_column(island_start) as i32,
            ));
        }
        let mut inner = SpecParser::new(&inner_tokens, self.span_source_id.clone(), self.dialect, false);
        let name_start = inner.pos;
        let class_name = inner.parse_qualified_name()?;
        let name_pos = inner.span(name_start, inner.pos - 1);
        let mut sub_types = Vec::new();
        let nodes = inner.parse_graph_definition(Some(&mut sub_types))?;
        if !inner.at_end() {
            return Err(inner.error(jcat!(
                "trailing content after graph-fetch tree: '",
                inner.safe_text(),
                "'"
            )));
        }
        Ok(GraphFetchLiteral {
            class_name: JStr(class_name),
            sub_trees: nodes.into_list(),
            sub_type_trees: sub_types.into_list(),
            pos: name_pos,
        })
    }

    /// `{ entry (, entry)* }`: the property nodes; root-level `->subType(@X) {...}` entries to `sub_types` (none
    /// below the root). A trailing comma the platform's alone.
    fn parse_graph_definition(
        &mut self,
        mut sub_types: Option<&mut Vec<Box<GraphFetchLiteralSubTypeNode>>>,
    ) -> R<Vec<Box<GraphFetchLiteralNode>>> {
        let _level = self.descend();
        self.expect_msg(T::BRACE_OPEN, "expected '{' to open graph-fetch body")?;
        let mut nodes = Vec::new();
        let mut any = false;
        if !self.at_end() && self.peek() != T::BRACE_CLOSE {
            self.parse_graph_entry(&mut nodes, sub_types.as_deref_mut())?;
            any = true;
            while !self.at_end() && self.peek() == T::COMMA {
                self.pos += 1;
                if !self.at_end() && self.peek() == T::BRACE_CLOSE {
                    if self.dialect.refuses_platform_dialect() {
                        return Err(self.error_str("Unexpected token '}'"));
                    }
                    break;
                }
                self.parse_graph_entry(&mut nodes, sub_types.as_deref_mut())?;
            }
        }
        if !any && self.dialect.refuses_platform_dialect() {
            return Err(self.error_str("Unexpected token '}'"));
        }
        self.expect_msg(T::BRACE_CLOSE, "expected '}' to close graph-fetch body")?;
        Ok(nodes)
    }

    fn parse_graph_entry(
        &mut self,
        nodes: &mut Vec<Box<GraphFetchLiteralNode>>,
        sub_types: Option<&mut Vec<Box<GraphFetchLiteralSubTypeNode>>>,
    ) -> R<()> {
        crate::stack::check();
        if self.at_sub_type_arrow() {
            let Some(sub_types) = sub_types else {
                return Err(JavaError::parse_unplaced(JStr::from(
                    "->subType() is supported only at root level",
                )));
            };
            let (class_name, pos) = self.parse_sub_type_view()?;
            let body = if !self.at_end() && self.peek() == T::BRACE_OPEN {
                self.parse_graph_definition(None)?
            } else {
                Vec::new()
            };
            if body.is_empty() {
                return Err(JavaError::parse_unplaced(JStr::from(
                    "a ->subType() body must not be empty",
                )));
            }
            sub_types.push(Box::new(GraphFetchLiteralSubTypeNode {
                sub_type_class: class_name,
                pos,
                sub_trees: body,
            }));
            return Ok(());
        }
        let mut alias = None;
        if self.pos + 1 < self.tokens.count() && self.peek() == T::STRING && self.tokens.ty(self.pos + 1) == T::COLON {
            // the alias keeps its raw body: the engine's quote strip is naked
            let raw = self.text();
            alias = Some(JStr::from(if raw.len() >= 2 { &raw[1..raw.len() - 1] } else { raw }));
            self.pos += 2;
        }
        if !is_fqn_segment_token(self.peek()) {
            return Err(self.error_str("expected property name in graph-fetch path"));
        }
        let prop = JStr::from(self.text());
        let name_pos = self.span(self.pos, self.pos);
        self.pos += 1;
        let mut args = Vec::new();
        if !self.at_end() && self.peek() == T::PAREN_OPEN {
            let open = self.pos;
            args = self.parse_arg_list()?;
            let mut t = open;
            while t < self.pos && self.dialect.refuses_lite_extensions() {
                if self.tokens.ty(t) == T::LATEST_DATE {
                    return Err(throw_at(
                        self.tokens,
                        t,
                        JStr::from("%latest as a graph fetch argument is not supported in Legend Engine"),
                    ));
                }
                t += 1;
            }
            // an argument the engine's grammar has no rule for, at every door at the engine's dialect (the user's rulings 13
            // and 16 of 2026-11-09, docs/rust-port/PHASE2.md section 6; PARITY row 63)
            if self.dialect.holds_to_the_engines_walk() {
                let first_argument = place_at(self.tokens, open + 1);
                if let Some(refusal) = args
                    .iter()
                    .find_map(|a| crate::protocol::graph_fetch_argument_refused(a, first_argument))
                {
                    return Err(refusal);
                }
            }
        }
        let sub_type = if self.at_sub_type_arrow() {
            Some(self.parse_sub_type_view()?.0)
        } else {
            None
        };
        let children = if !self.at_end() && self.peek() == T::BRACE_OPEN {
            self.parse_graph_definition(None)?
        } else {
            Vec::new()
        };
        nodes.push(Box::new(GraphFetchLiteralNode {
            property: prop,
            pos: name_pos,
            parameters: args,
            alias,
            sub_type,
            sub_trees: children,
        }));
        Ok(())
    }

    fn at_sub_type_arrow(&self) -> bool {
        !self.at_end()
            && self.peek() == T::ARROW
            && self.pos + 1 < self.tokens.count()
            && is_fqn_segment_token(self.tokens.ty(self.pos + 1))
            && eq(self.tokens.text(self.pos + 1), "subType")
    }

    /// `->subType(@X)`: the class as written, spanning the name without the `@`.
    fn parse_sub_type_view(&mut self) -> R<(JStr, Span)> {
        crate::stack::check();
        self.pos += 2;
        self.expect_msg(T::PAREN_OPEN, "expected '(' after ->subType")?;
        self.expect_msg(T::AT, "expected '@' in ->subType(@Type)")?;
        let class_start = self.pos;
        let sub_class = self.parse_qualified_name()?;
        let class_pos = self.span(class_start, self.pos - 1);
        self.expect_msg(T::PAREN_CLOSE, "expected ')' after ->subType type")?;
        Ok((JStr(sub_class), class_pos))
    }

    // -------------------------------------------------------------------- the quoted folds (QuotedSpecParser)

    /// `QuotedSpecParser.fold`: `compileLegendValueSpecification('<tree literal>')` (a literal, a `+` chain, or a
    /// let-bound constant in scope) parsed here, at this parse's dialect, into the two-faced `QuotedTreeCall`.
    fn fold_tree(&self, call: &Arc<AppliedFunction>) -> R<Option<ValueSpecification>> {
        crate::stack::check();
        if !(call.function == "compileLegendValueSpecification"
            || call.function == "meta::legend::compileLegendValueSpecification")
            || call.parameters.len() != 1
        {
            return Ok(None);
        }
        let Some(src) = fold_string_concat(&call.parameters[0], &|n: &[u16]| self.const_string(n)) else {
            return Ok(None);
        };
        let tree = match parse(trim(&src), self.dialect.quoted()) {
            Ok(v @ VS::GraphFetchLiteral(_)) => v,
            Ok(_) => return Ok(None),
            Err(e) if e.is_parse_exception() => return Ok(None),
            Err(e) => return Err(e),
        };
        Ok(Some(VS::QuotedTreeCall(Arc::new(QuotedTreeCall {
            original: Arc::clone(call),
            tree,
            pos: call.pos.clone(),
        }))))
    }

    /// `QuotedSpecParser.foldGrammar`: `compileLegendGrammar('<payload>')` (a literal, a `+` chain, or a let-bound
    /// constant in scope) whose payload parses, at the host parse's own level (main's J21 of the edge audit, 2026-11-17,
    /// merged 2026-11-30 at `8d6bc27c5`, stage B: the product has one grammar; a string's text, so at the engine's
    /// dialect the quoted level, [`Dialect::quoted`]), as functions only: the two-faced `QuotedGrammarCall`, each function
    /// as its lambda (its declared parameters, its body). A payload the model parser refuses with a `ParseException`, or
    /// one declaring anything else, leaves the plain call.
    fn fold_grammar(&self, call: &Arc<AppliedFunction>) -> R<Option<ValueSpecification>> {
        crate::stack::check();
        if !(call.function == "compileLegendGrammar" || call.function == "meta::legend::compileLegendGrammar")
            || call.parameters.len() != 1
        {
            return Ok(None);
        }
        let Some(src) = fold_string_concat(&call.parameters[0], &|n: &[u16]| self.const_string(n)) else {
            return Ok(None);
        };
        let parsed = match crate::model_parser::parse(&src, self.dialect.quoted()) {
            Ok(p) => p,
            Err(e) if e.is_parse_exception() => return Ok(None),
            Err(e) => return Err(e),
        };
        let mut functions = Vec::new();
        for el in parsed.model.elements {
            match el {
                Element::PSectionIndex(_) => continue,
                Element::PFunction(fd) => {
                    let fd = *fd;
                    let parameters = list_of(fd.parameters.into_iter().map(|p| {
                        Arc::new(Variable {
                            name: p.name,
                            r#type: Some(p.r#type),
                            multiplicity: Some(p.multiplicity),
                            pos: None,
                        })
                    }));
                    functions.push(Arc::new(LambdaFunction {
                        parameters,
                        body: fd.body.into_list(),
                        pos: None,
                    }));
                }
                _ => return Ok(None),
            }
        }
        if functions.is_empty() {
            return Ok(None);
        }
        Ok(Some(VS::QuotedGrammarCall(Arc::new(QuotedGrammarCall {
            original: Arc::clone(call),
            functions: functions.into_list(),
            pos: call.pos.clone(),
        }))))
    }
}

/// `QuotedSpecParser.foldStringConcat`: a literal string, a variable the constants resolve, or a `plus` chain of
/// them (its collection flattened one level); else none.
fn fold_string_concat(v: &ValueSpecification, constants: &dyn Fn(&[u16]) -> Option<Vec<u16>>) -> Option<Vec<u16>> {
    crate::stack::check();
    match v {
        VS::CString(cs) => Some(cs.value.0.clone()),
        VS::Variable(var) => constants(&var.name.0),
        VS::AppliedFunction(pf) if pf.function == "plus" || pf.function == "meta::pure::functions::math::plus" => {
            let mut sb = Vec::new();
            for p in pf.parameters.iter() {
                if let VS::PureCollection(pc) = p {
                    for e in pc.values.iter() {
                        sb.extend(fold_string_concat(e, constants)?);
                    }
                    continue;
                }
                sb.extend(fold_string_concat(p, constants)?);
            }
            Some(sb)
        }
        _ => None,
    }
}

/// `CaretSpecials.call`: the call the engine writes for `^Pair`, `^BasicColumnSpecification`, `^TdsOlapRank`, its
/// keys in their order; a missing required key the `UnsupportedOperationException` message the parser rethrows.
pub(crate) fn caret_special(ni: &NewInstance) -> Result<Option<AppliedFunction>, JStr> {
    crate::stack::check();
    let spelled = &ni.class_name;
    let (function, keys, drop_missing): (&str, &[&str], bool) =
        if *spelled == "Pair" || *spelled == "meta::pure::functions::collection::Pair" {
            ("meta::pure::functions::collection::pair", &["first", "second"], false)
        } else if *spelled == "BasicColumnSpecification" || *spelled == "meta::pure::tds::BasicColumnSpecification" {
            ("meta::pure::tds::col", &["func", "name", "documentation"], true)
        } else if *spelled == "TdsOlapRank" || *spelled == "meta::pure::tds::TdsOlapRank" {
            ("meta::pure::tds::func", &["func"], false)
        } else {
            return Ok(None);
        };
    let mut params = Vec::with_capacity(keys.len());
    for key in keys {
        match ni.properties.iter().find(|b| b.key == *key) {
            Some(b) => params.push(b.expression.value.clone()),
            None if drop_missing => continue,
            None => {
                return Err(jcat!(
                    "no rule for a caret special missing key '",
                    key,
                    "' (at ",
                    spelled,
                    ")"
                ));
            }
        }
    }
    Ok(Some(applied(JStr::from(function), params, None)))
}

/// `signedLiteral`: a model store's signed number as one literal -- an integer that fits a long a long, a float its
/// exact digits negated too.
fn signed_literal(n: ValueSpecification, negative: bool, span: Span) -> ValueSpecification {
    // the literal just built: its parts moved, not copied
    match n {
        VS::CInteger(c) => {
            let value = match (Arc::unwrap_or_clone(c).value, negative) {
                (v, false) => v,
                (JValue::Long(v), true) => {
                    if v == i64::MIN {
                        JValue::BigInteger("9223372036854775808".to_owned())
                    } else {
                        JValue::Long(-v)
                    }
                }
                (JValue::BigInteger(d), true) => {
                    if d == "9223372036854775808" {
                        JValue::Long(i64::MIN)
                    } else if let Some(pos) = d.strip_prefix('-') {
                        JValue::BigInteger(pos.to_owned())
                    } else {
                        JValue::BigInteger(format!("-{d}"))
                    }
                }
                (other, true) => other,
            };
            VS::CInteger(Arc::new(CInteger { value, pos: span }))
        }
        VS::CFloat(c) => {
            let c = Arc::unwrap_or_clone(c);
            VS::CFloat(Arc::new(CFloat {
                value: if negative { -c.value } else { c.value },
                exact: match c.exact {
                    Some(e) if negative => Some(e.negate()),
                    e => e,
                },
                pos: span,
            }))
        }
        VS::CDecimal(c) => {
            let c = Arc::unwrap_or_clone(c);
            VS::CDecimal(Arc::new(CDecimal {
                value: if negative { c.value.negate() } else { c.value },
                pos: span,
            }))
        }
        // both callers hand it what parse_number built, one of the three above
        other => unreachable!("a number literal is an integer, a float or a decimal: {other:?}"),
    }
}

fn named(t: TypeExpression, pos: Span) -> TypeAnnotation {
    TypeAnnotation::TypeAnnotationNamed(Arc::new(TypeAnnotationNamed { r#type: t, pos }))
}

/// `TypeAnnotation.RelationShape.spelledRelation`: the simple name `Relation`.
fn spelled_relation(name: &[u16]) -> bool {
    match last_index_of_str(name, "::") {
        None => eq(name, "Relation"),
        Some(cut) => eq(&name[cut + 2..], "Relation"),
    }
}

/// A legacy island kind: a possibly qualified type name.
fn is_type_name_shaped(s: &[u16]) -> bool {
    if s.is_empty() || !(is_letter(s[0]) || s[0] == ch(b'_')) {
        return false;
    }
    s[1..]
        .iter()
        .all(|&c| is_letter_or_digit(c) || c == ch(b'_') || c == ch(b':'))
}

/// Every char in the date-literal class `[0-9T:.Z+-]`, non-empty.
fn is_date_body(s: &[u16]) -> bool {
    !s.is_empty() && s.iter().all(|&c| is_digit(c) || u("T:.Z+-").contains(&c))
}

/// Where legend-engine's grammar stops in a dated segment's arguments `raw[from, to)` (`None`: it reads them all): an
/// argument is a date, `%latest`, a string, a number signed or not, a float's suffix included, `name.value`, or at the
/// top level a collection of those. Read from the engine's parser, argument by argument (PARITY row 81).
fn path_args_refused(raw: &[u16], from: isize, to: isize, in_collection: bool) -> Option<isize> {
    crate::stack::check();
    let skip = |mut k: isize| {
        while k < to && is_whitespace(raw[k as usize]) {
            k += 1;
        }
        k
    };
    let mut i = skip(from);
    while i < to {
        let end = if raw[i as usize] == ch(b'[') && !in_collection {
            let close = matching_bracket(raw, i, to);
            let inner_end = if close < 0 { to } else { close };
            if let Some(refused) = path_args_refused(raw, i + 1, inner_end, true) {
                return Some(refused);
            }
            if close < 0 {
                return Some(to);
            }
            close + 1
        } else {
            match path_arg_end(raw, i, to) {
                Ok(end) => end,
                Err(refused) => return Some(skip(refused)),
            }
        };
        i = skip(end);
        if i >= to {
            return None;
        }
        if raw[i as usize] != ch(b',') {
            return Some(i);
        }
        i = skip(i + 1);
        if i >= to {
            return Some(to);
        }
    }
    None
}

/// One dated-segment argument at `raw[i]`: where it ends, or where the engine stops reading it.
fn path_arg_end(raw: &[u16], i: isize, to: isize) -> Result<isize, isize> {
    let at = |k: isize| if k < to { raw[k as usize] } else { 0 };
    let digits = |mut k: isize| {
        while is_digit(at(k)) {
            k += 1;
        }
        k
    };
    let c = at(i);
    if c == ch(b'\'') {
        return match closing_quote(raw, i + 1, to) {
            close if close < 0 => Err(i),
            close => Ok(close + 1),
        };
    }
    if c == ch(b'%') {
        if starts_with(&raw[(i + 1) as usize..to as usize], "latest") {
            return Ok(i + 7);
        }
        // a date alone: `%` and no digits, or digits before a `:` (a time), is one token the grammar has no rule for
        let hours = digits(i + 1);
        if !(is_digit(at(i + 1)) || at(i + 1) == ch(b'-')) || at(hours) == ch(b':') {
            return Err(i);
        }
        let mut k = i + 1;
        while is_letter_or_digit(at(k)) || u("-T:.Z+").contains(&at(k)) {
            k += 1;
        }
        return Ok(k);
    }
    let unsigned = i + isize::from(c == ch(b'+') || c == ch(b'-'));
    if is_digit(at(unsigned)) || (at(unsigned) == ch(b'.') && is_digit(at(unsigned + 1))) {
        let whole = digits(unsigned);
        if at(whole) != ch(b'.') && is_graph_ident_char(at(whole)) {
            // a word that starts with digits: the engine stops at what follows it, a sign at the letter
            return Err(if unsigned > i { whole } else { word_end(raw, whole, to) });
        }
        let mut k = whole;
        // `1.` is an integer and a point to the engine's lexer: it stops at the point
        if at(k) == ch(b'.') && !is_digit(at(k + 1)) {
            return Ok(k);
        }
        if at(k) == ch(b'.') {
            k = digits(k + 1);
            if at(k) == ch(b'e') || at(k) == ch(b'E') {
                let sign = usize::from(at(k + 1) == ch(b'+') || at(k + 1) == ch(b'-')) as isize;
                k = digits(k + 1 + sign);
            }
        }
        return match at(k) {
            // a decimal: one token, refused where it starts; after a sign the engine's number ends at the letter
            d if d == ch(b'd') || d == ch(b'D') => Err(if unsigned > i { k } else { i }),
            f if f == ch(b'f') || f == ch(b'F') => Ok(k + 1),
            _ => Ok(k),
        };
    }
    if is_letter(c) || c == ch(b'_') {
        let k = word_end(raw, i, to);
        // `name.value`, with blanks around the point if the text has them
        let blanks = |mut b: isize| {
            while is_whitespace(at(b)) {
                b += 1;
            }
            b
        };
        let point = blanks(k);
        if at(point) == ch(b'.') {
            let value = blanks(point + 1);
            return if is_graph_ident_char(at(value)) {
                Ok(word_end(raw, value, to))
            } else {
                Err(value)
            };
        }
        return Err(k);
    }
    Err(i)
}

/// Past a run of word characters.
fn word_end(raw: &[u16], mut k: isize, to: isize) -> isize {
    while k < to && is_graph_ident_char(raw[k as usize]) {
        k += 1;
    }
    k
}

/// Every char word-class (`\w`: a letter, a digit, `_`), non-empty.
fn is_word(s: &[u16]) -> bool {
    !s.is_empty() && s.iter().all(|&c| is_letter_or_digit(c) || c == ch(b'_'))
}

fn is_graph_ident_char(c: u16) -> bool {
    is_letter_or_digit(c) || c == ch(b'_')
}

/// The closing quote from `from`, honouring backslash escapes; -1 before `limit`.
fn closing_quote(src: &[u16], from: isize, limit: isize) -> isize {
    let mut k = from;
    while k < limit {
        let qc = src[k as usize];
        if qc == ch(b'\\') {
            k += 1;
        } else if qc == ch(b'\'') {
            return k;
        }
        k += 1;
    }
    -1
}

/// Split on every `sep` outside a quoted string (trailing empties kept).
fn split_char(s: &[u16], sep: u16) -> Vec<Vec<u16>> {
    let mut out = Vec::new();
    let mut start = 0;
    let mut in_quote = false;
    let mut i = 0;
    while i <= s.len() {
        if i == s.len() {
            out.push(s[start..].to_vec());
            break;
        }
        let c = s[i];
        if in_quote && c == ch(b'\\') {
            i += 1;
        } else if c == ch(b'\'') {
            in_quote = !in_quote;
        } else if c == sep && !in_quote {
            out.push(s[start..i].to_vec());
            start = i + 1;
        }
        i += 1;
    }
    out
}

/// Split on top-level commas only (bracket-, paren- and quote-aware); empty pieces dropped.
fn split_top_level(s: &[u16]) -> Vec<Vec<u16>> {
    let mut out = Vec::new();
    let mut depth = 0i64;
    let mut start = 0;
    let mut in_quote = false;
    let mut i = 0;
    while i <= s.len() {
        let c = if i < s.len() { s[i] } else { ch(b',') };
        if in_quote && i < s.len() {
            if c == ch(b'\\') {
                i += 1;
            } else if c == ch(b'\'') {
                in_quote = false;
            }
            i += 1;
            continue;
        }
        if c == ch(b'\'') {
            in_quote = true;
        } else if c == ch(b'[') || c == ch(b'(') {
            depth += 1;
        } else if c == ch(b']') || c == ch(b')') {
            depth -= 1;
        } else if c == ch(b',') && depth == 0 {
            let piece = strip(&s[start.min(s.len())..i.min(s.len())]);
            if !piece.is_empty() {
                out.push(piece.to_vec());
            }
            start = i + 1;
        }
        i += 1;
    }
    out
}

/// The `]` closing the `[` at `open`, before `limit`; -1 when none.
fn matching_bracket(s: &[u16], open: isize, limit: isize) -> isize {
    let mut depth = 0;
    let mut i = open;
    while i < limit {
        let c = s[i as usize];
        if c == ch(b'[') {
            depth += 1;
        } else if c == ch(b']') {
            depth -= 1;
            if depth == 0 {
                return i;
            }
        }
        i += 1;
    }
    -1
}

#[cfg(test)]
mod tests {
    use super::*;

    fn form(text: &str, dialect: Dialect) -> String {
        String::from_utf16_lossy(&crate::doors::answer_form("spec", dialect, &u(text)))
    }

    #[test]
    fn the_engine_s_operator_shapes() {
        let f = form("1 < 2 + 3 * 4", Dialect::LegendLite);
        assert!(
            f.starts_with("A\t{\"@\":\"protocol.spec.AppliedFunction\",\"function\":\"lessThan\""),
            "{f}"
        );
        let f = form("$x.a->filter(p | $p.b == 1)", Dialect::LegendEngine);
        assert!(f.starts_with("A\t"), "{f}");
        let f = form("1 +", Dialect::LegendLite);
        assert_eq!(
            f,
            "E\tcom.legend.parser.ParseException\t1\t4\t[1:4] expected expression, got end of input"
        );
    }
}
