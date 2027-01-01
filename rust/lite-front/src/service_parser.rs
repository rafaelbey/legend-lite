// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! `###Service` (core/'s `parser.section.ServiceSectionGrammar`, docs/rust-port/PHASE2.md §4 step 4c): `Service` and
//! `ExecutionEnvironment` elements -- the decorated envelope, pattern, title, owners and ownership, the MCP server,
//! documentation, auto-activation, post-validations, the Single and Multi executions (a query to its top-level `;`, a
//! mapping, a runtime pointer or an embedded runtime island read by the Runtime grammar re-lexed), the legacy `test:`
//! block (its parameter values in the engine's primitive-value grammar, signed literals folded) and the test suites
//! (the keyed form and 4.138's compact one, their data and assertions read by the Data and Mapping grammars at the
//! host's position). The platform dialect's headerless `Service` comes here too (`PmcdParser`'s site 15).
//!
//! Java's answers reproduced, quirks included: a `Service` admits no documentation literal; a duplicate key is refused
//! after its `:`, at the element; a query or an assertion that is no lambda is wrapped as a parameterless one with no
//! span; folding a signed literal rebuilds every node above it as Java's `withChildren` does (a lambda's and a
//! property access's span dropped, a column spec's decorations dropped).

// The generated records hold their record-typed list elements boxed (`Vec<Box<T>>`), so the readers build that.
#![allow(clippy::vec_box)]

use crate::cursor::{Cursor, ElementCursor, R, is_identifier_token, throw_at, ty_or_slack, unquote_path_iae};
use crate::jcat;
use crate::jtypes::JStr;
use crate::lexer::TokenType;
use crate::mapping_parser::MappingCursor;
use crate::nodes::{Span, applied, boxed, vs_fn};
use crate::protocol::qualified_name;
use crate::records::{
    Element, LambdaFunction, PEmbeddedDataValue, PEmbeddedRuntime, PExecutionEnvironment, PExecutionParameters,
    PKeyedExecution, PLegacyServiceTest, PLegacyServiceTestPKeyedLegacyTest, PLegacyServiceTestPLegacyAssert,
    PMultiExecution, PMultiKeyedExecution, PPointer, PPostValidation, PPostValidationAssertion, PRuntimeComponents,
    PService, PServiceExecution, PServiceTestSuite, PServiceTestSuitePResolverData, PServiceTestSuitePSuiteConnData,
    PServiceTestSuitePSuiteData, PServiceTestSuitePSuiteParam, PServiceTestSuitePSuiteTest, PSingleExecution,
    PTestAssertion, SourceInfo, ValueSpecification,
};
use crate::runtime_parser::parse_embedded_body;
use crate::sections::{Head, as_lambda, boolean_value, head, scan_island, split_last, string_value};
use crate::spec_parser::{parse_test_value_tokens, parse_tokens};
use crate::ustr::{eq, u};
use std::collections::HashSet;
use std::sync::Arc;

use TokenType as T;
use ValueSpecification as VS;

fn opens(t: TokenType) -> bool {
    matches!(t, T::PAREN_OPEN | T::BRACE_OPEN | T::BRACKET_OPEN)
}

fn closes(t: TokenType) -> bool {
    matches!(t, T::PAREN_CLOSE | T::BRACE_CLOSE | T::BRACKET_CLOSE)
}

fn key_name(key: &[u16]) -> String {
    String::from_utf16_lossy(key)
}

fn string<'s>(c: &mut impl Cursor<'s>) -> R<JStr> {
    Ok(JStr(string_value(c)?))
}

/// `SpecParser.parse(tokens.slice(from, to), dialect)`.
fn slice_spec<'s>(c: &impl Cursor<'s>, from: usize, to: usize) -> R<ValueSpecification> {
    parse_tokens(&c.tokens().slice(from, to), c.dialect())
}

/// `ServiceSectionGrammar.parseOne` / `parseElement`: a `Service` or an `ExecutionEnvironment`, and the path the
/// section index lists it under.
pub fn parse_element(c: &mut ElementCursor<'_, '_>) -> R<(Element, Vec<u16>)> {
    crate::stack::check();
    // by the keyword past the documentation before it (main at e1ec68ff6f, `ServiceSectionGrammar.java:61-69`; item
    // K1 of stage R)
    let kind = crate::sections::kind(c);
    if eq(&kind, "Service") {
        let s = parse_service(c)?;
        let path = qualified_name(&s.pkg.0, &s.name.0);
        return Ok((Element::PService(Box::new(s)), path));
    }
    if eq(&kind, "ExecutionEnvironment") {
        let e = parse_execution_environment(c)?;
        let path = qualified_name(&e.pkg.0, &e.name.0);
        return Ok((Element::PExecutionEnvironment(Box::new(e)), path));
    }
    Err(c.error(jcat!("unsupported ###Service element: ", kind)))
}

/// `isPlainIdentifier`: `[a-zA-Z_][a-zA-Z0-9_]*` (Java's `Character.isLetter(h) && h < 128`, and `isLetterOrDigit`).
fn is_plain_identifier(s: &[u16]) -> bool {
    let ascii = |c: u16| (c < 128).then_some(c as u8);
    let Some(&h) = s.first() else { return false };
    if !ascii(h).is_some_and(|b| b.is_ascii_alphabetic()) && h != u16::from(b'_') {
        return false;
    }
    s[1..]
        .iter()
        .all(|&ch| ascii(ch).is_some_and(|b| b.is_ascii_alphanumeric() || b == b'_'))
}

/// `parseService`: `Service <<...>> {...} qn { key: value; ... }` -- `execution`, `pattern` and `documentation`
/// required, each key once (refused at the element).
fn parse_service<'s>(c: &mut impl Cursor<'s>) -> R<PService> {
    crate::stack::check();
    let Head {
        decl_start,
        dec,
        pkg,
        name,
    } = head(c, "Service", true)?;
    let qn = qualified_name(&pkg, &name);
    c.expect(T::BRACE_OPEN)?;
    let mut pattern = None;
    let mut title = None;
    let mut owners = Vec::new();
    let mut ownership_kind = None;
    let mut ownership_id = None;
    let mut ownership_users = None;
    let mut mcp_server = None;
    let mut documentation = None;
    let mut auto_activate = false;
    let mut execution = None;
    let mut test = None;
    let mut test_suites = None;
    let mut post_validations = None;
    let mut seen: HashSet<Vec<u16>> = HashSet::new();
    while !c.at_end() && c.peek() != T::BRACE_CLOSE {
        let key = c.parse_identifier()?;
        c.expect(T::COLON)?;
        if !seen.insert(key.clone()) {
            return Err(throw_at(
                c.tokens(),
                decl_start,
                jcat!("Field '", key, "' should be specified only once"),
            ));
        }
        match key_name(&key).as_str() {
            "pattern" => {
                pattern = Some(string(c)?);
                c.expect(T::SEMI_COLON)?;
            }
            "title" => {
                title = Some(string(c)?);
                c.expect(T::SEMI_COLON)?;
            }
            "ownership" => {
                // `DID { identifier: '...' }` or `UserList { users: [...] }`: the kind pairs with its key
                let kind = c.parse_identifier()?;
                let did = eq(&kind, "DID");
                if !did && !eq(&kind, "UserList") {
                    return Err(c.error(jcat!("unknown ownership kind: ", kind)));
                }
                ownership_kind = Some(JStr(kind));
                c.expect(T::BRACE_OPEN)?;
                let ik = c.parse_identifier()?;
                c.expect(T::COLON)?;
                if eq(&ik, "identifier") && did {
                    ownership_id = Some(string(c)?);
                } else if eq(&ik, "users") && !did {
                    let mut users = Vec::new();
                    c.expect(T::BRACKET_OPEN)?;
                    while c.peek() != T::BRACKET_CLOSE && !c.at_end() {
                        users.push(string(c)?);
                        c.list_comma()?;
                    }
                    c.expect(T::BRACKET_CLOSE)?;
                    ownership_users = Some(users);
                } else {
                    return Err(c.error(jcat!("unknown ownership key: ", ik)));
                }
                c.match_tok(T::SEMI_COLON)?;
                c.expect(T::BRACE_CLOSE)?;
                c.expect(T::SEMI_COLON)?;
            }
            "mcpServer" => {
                let m = c.parse_identifier()?;
                if !is_plain_identifier(&m) {
                    return Err(c.error_str("Service mcpServer should be a valid identifier ([a-zA-Z_][a-zA-Z0-9_]*)"));
                }
                mcp_server = Some(JStr(m));
                c.expect(T::SEMI_COLON)?;
            }
            "postValidations" => {
                let mut list = Vec::new();
                c.expect(T::BRACKET_OPEN)?;
                while c.peek() != T::BRACKET_CLOSE && !c.at_end() {
                    list.push(Box::new(parse_post_validation(c)?));
                    c.list_comma()?;
                }
                c.expect(T::BRACKET_CLOSE)?;
                c.match_tok(T::SEMI_COLON)?;
                post_validations = Some(list);
            }
            "documentation" => {
                documentation = Some(string(c)?);
                c.expect(T::SEMI_COLON)?;
            }
            "autoActivateUpdates" => {
                auto_activate = boolean_value(c)?;
                c.expect(T::SEMI_COLON)?;
            }
            "owners" => {
                c.expect(T::BRACKET_OPEN)?;
                while c.peek() != T::BRACKET_CLOSE && !c.at_end() {
                    owners.push(string(c)?);
                    c.list_comma()?;
                }
                c.expect(T::BRACKET_CLOSE)?;
                c.expect(T::SEMI_COLON)?;
            }
            "execution" => execution = Some(parse_execution(c, &qn)?),
            "test" => test = Some(Box::new(parse_legacy_test(c)?)),
            "testSuites" => {
                test_suites = Some(parse_test_suites(c)?);
                c.match_tok(T::SEMI_COLON)?;
            }
            _ => return Err(c.error(jcat!("unknown key '", key, "' inside Service '", qn, "'"))),
        }
    }
    c.expect(T::BRACE_CLOSE)?;
    let Some(execution) = execution else {
        return Err(throw_at(
            c.tokens(),
            decl_start,
            JStr::from("Field 'execution' is required"),
        ));
    };
    if pattern.is_none() {
        return Err(throw_at(
            c.tokens(),
            decl_start,
            JStr::from("Field 'pattern' is required"),
        ));
    }
    if documentation.is_none() {
        return Err(throw_at(
            c.tokens(),
            decl_start,
            JStr::from("Field 'documentation' is required"),
        ));
    }
    Ok(PService {
        pkg: JStr(pkg),
        name: JStr(name),
        stereotypes: dec.stereotypes,
        tagged_values: dec.tagged_values,
        pattern,
        title,
        owners,
        ownership_kind,
        ownership_id,
        ownership_users,
        mcp_server,
        documentation,
        auto_activate_updates: auto_activate,
        execution,
        test,
        test_suites,
        post_validations,
        source_information: c.span(decl_start, c.pos() - 1),
    })
}

/// `legacyParamValue(c, from)`: one legacy-test parameter's value, the tokens `[from, cursor)` -- a test's value
/// (`SpecParser.parseTestValue`), or `list([...])`, the list call over one (the emitter wraps the marker, its span the
/// whole call's). Main at e1ec68ff6f, `ServiceSectionGrammar.java:246-258` (item V1 of stage R): the grammar's
/// `primitiveValue` reads signed literals, enumeration values and `toBytes('..')` itself.
fn legacy_param_value<'s>(c: &impl Cursor<'s>, from: usize) -> R<ValueSpecification> {
    crate::stack::check();
    let ts = c.tokens();
    let pos = c.pos();
    let from_text: &[u16] = if from < ts.count() { ts.text(from) } else { &[] };
    if is_identifier_token(ty_or_slack(ts, from))
        && eq(from_text, "list")
        && from + 1 < pos
        && ts.ty(from + 1) == T::PAREN_OPEN
        && ts.ty(pos - 1) == T::PAREN_CLOSE
    {
        let inner = parse_test_value_tokens(&ts.slice(from + 2, pos - 1), c.dialect())?;
        return Ok(vs_fn(applied(JStr::from("list"), [inner], c.span(from, pos - 1))));
    }
    parse_test_value_tokens(&ts.slice(from, pos), c.dialect())
}

/// A depth-aware value scan's end (the parameter lists'): the first `,` or `]` (`stop_close`) at depth 0, the opening
/// and closing brackets counted after the test.
fn scan_param<'s>(c: &mut impl Cursor<'s>, stops: &[TokenType]) -> R<()> {
    crate::stack::check();
    let mut d = 0i64;
    while !c.at_end() {
        let tk = c.peek();
        if d == 0 && stops.contains(&tk) {
            break;
        }
        if opens(tk) {
            d += 1;
        } else if closes(tk) {
            d -= 1;
        }
        c.advance()?;
    }
    Ok(())
}

/// `parsePostValidation`: `{ description: '..'; params: [..]; assertions: [ id: <lambda>; ... ]; }`, all three
/// required; an assertion's span (and its lambda's end) through its `;`.
fn parse_post_validation<'s>(c: &mut impl Cursor<'s>) -> R<PPostValidation> {
    crate::stack::check();
    let e_s = c.pos();
    c.expect(T::BRACE_OPEN)?;
    let mut description = None;
    let mut params = Vec::new();
    let mut assertions = Vec::new();
    let mut seen: HashSet<Vec<u16>> = HashSet::new();
    while !c.at_end() && c.peek() != T::BRACE_CLOSE {
        let key = c.parse_identifier()?;
        c.expect(T::COLON)?;
        if !seen.insert(key.clone()) {
            return Err(c.error(jcat!("Field '", key, "' should be specified only once")));
        }
        match key_name(&key).as_str() {
            "description" => {
                description = Some(string(c)?);
                c.expect(T::SEMI_COLON)?;
            }
            "params" => {
                c.expect(T::BRACKET_OPEN)?;
                while c.peek() != T::BRACKET_CLOSE && !c.at_end() {
                    let p_s = c.pos();
                    scan_param(c, &[T::COMMA, T::BRACKET_CLOSE])?;
                    // the wire's parameters are lambdas: a value written alone is one of no parameters, no span
                    // (main at e1ec68ff6f, `ServiceSectionGrammar.java:312-315`; item V2 of stage R)
                    params.push(as_lambda(slice_spec(c, p_s, c.pos())?));
                    c.list_comma()?;
                }
                c.expect(T::BRACKET_CLOSE)?;
                c.expect(T::SEMI_COLON)?;
            }
            "assertions" => {
                c.expect(T::BRACKET_OPEN)?;
                while c.peek() != T::BRACKET_CLOSE && !c.at_end() {
                    let a_s = c.pos();
                    let id = c.parse_identifier()?;
                    c.expect(T::COLON)?;
                    let ls = c.pos();
                    // an assertion ends at the list's ',' or ']', or at a ';', which is the lambda's own
                    scan_param(c, &[T::SEMI_COLON, T::BRACKET_CLOSE, T::COMMA])?;
                    c.match_tok(T::SEMI_COLON)?;
                    let parsed = slice_spec(c, ls, c.pos())?;
                    let extended = c.span_of(a_s, c.pos() - 1);
                    // a lambda's span runs on through the assertion's end: the lambda rebuilt with it
                    let lambda = match parsed {
                        VS::LambdaFunction(lf) if lf.pos.is_some() => {
                            let pos = lf.pos.as_deref().map(|lp| SourceInfo {
                                end_line: extended.end_line,
                                end_column: extended.end_column,
                                ..lp.clone()
                            });
                            VS::LambdaFunction(Arc::new({
                                let mut whole = LambdaFunction::clone(&lf);
                                whole.pos = pos.map(Box::new);
                                whole
                            }))
                        }
                        other => other,
                    };
                    assertions.push(Box::new(PPostValidationAssertion {
                        id: JStr(id),
                        assertion: lambda,
                        source_information: boxed(extended),
                    }));
                    c.list_comma()?;
                }
                c.expect(T::BRACKET_CLOSE)?;
                c.expect(T::SEMI_COLON)?;
            }
            _ => return Err(c.error(jcat!("unknown postValidation key: ", key))),
        }
    }
    let close = c.pos();
    c.expect(T::BRACE_CLOSE)?;
    let Some(description) = description else {
        return Err(throw_at(c.tokens(), e_s, JStr::from("Field 'description' is required")));
    };
    if !seen.contains(&u("params")) {
        return Err(throw_at(c.tokens(), e_s, JStr::from("Field 'params' is required")));
    }
    if !seen.contains(&u("assertions")) {
        return Err(throw_at(c.tokens(), e_s, JStr::from("Field 'assertions' is required")));
    }
    Ok(PPostValidation {
        description,
        parameters: params,
        assertions,
        source_information: c.span(e_s, close),
    })
}

/// `parseLegacyBody`: a legacy test's `data:` and `asserts: [ { [params], <assertion> }, ... ];`, a duplicate refused
/// at the entry; the data, if spelled.
fn parse_legacy_body<'s>(
    c: &mut impl Cursor<'s>,
    asserts: &mut Vec<Box<PLegacyServiceTestPLegacyAssert>>,
    entry_anchor: usize,
) -> R<Option<JStr>> {
    crate::stack::check();
    let mut data = None;
    let mut seen: HashSet<Vec<u16>> = HashSet::new();
    while !c.at_end() && c.peek() != T::BRACE_CLOSE {
        let key = c.parse_identifier()?;
        c.expect(T::COLON)?;
        if !seen.insert(key.clone()) {
            return Err(throw_at(
                c.tokens(),
                entry_anchor,
                jcat!("Field '", key, "' should be specified only once"),
            ));
        }
        if eq(&key, "data") {
            data = Some(string(c)?);
            c.expect(T::SEMI_COLON)?;
        } else if eq(&key, "asserts") {
            c.expect(T::BRACKET_OPEN)?;
            while c.peek() != T::BRACKET_CLOSE {
                let a_s = c.pos();
                c.expect(T::BRACE_OPEN)?;
                c.expect(T::BRACKET_OPEN)?;
                let mut param_values = Vec::new();
                while c.peek() != T::BRACKET_CLOSE && !c.at_end() {
                    let pv_s = c.pos();
                    scan_param(c, &[T::COMMA, T::BRACKET_CLOSE])?;
                    param_values.push(legacy_param_value(c, pv_s)?);
                    c.list_comma()?;
                }
                c.expect(T::BRACKET_CLOSE)?;
                c.expect(T::COMMA)?;
                let ls = c.pos();
                let mut d = 0i64;
                while !c.at_end() {
                    let tk = c.peek();
                    if opens(tk) {
                        d += 1;
                    } else if closes(tk) {
                        d -= 1;
                    }
                    if tk == T::BRACE_CLOSE && d < 0 {
                        break;
                    }
                    c.advance()?;
                }
                let assertion = as_lambda(slice_spec(c, ls, c.pos())?);
                c.expect(T::BRACE_CLOSE)?;
                asserts.push(Box::new(PLegacyServiceTestPLegacyAssert {
                    parameters_values: param_values,
                    assertion,
                    source_information: c.span(a_s, c.pos() - 1),
                }));
                if !c.match_list_comma()? {
                    break;
                }
            }
            c.expect(T::BRACKET_CLOSE)?;
            c.expect(T::SEMI_COLON)?;
        } else {
            return Err(c.error(jcat!("unknown legacy test key '", key, "'")));
        }
    }
    Ok(data)
}

/// `parseTestSuites`: `[ id: { data?; tests }, ... ]` or 4.138's compact `id 'doc'? ( ... )`.
fn parse_test_suites<'s>(c: &mut impl Cursor<'s>) -> R<Vec<Box<PServiceTestSuite>>> {
    crate::stack::check();
    let mut out = Vec::new();
    c.expect(T::BRACKET_OPEN)?;
    while !c.at_end() && c.peek() != T::BRACKET_CLOSE {
        let ss = c.pos();
        let id = c.parse_identifier()?;
        if c.peek() == T::STRING || c.peek() == T::PAREN_OPEN {
            out.push(Box::new(parse_compact_suite(c, ss, id)?));
            c.list_comma()?;
            continue;
        }
        c.expect(T::COLON)?;
        c.expect(T::BRACE_OPEN)?;
        let mut data = None;
        let mut tests = Vec::new();
        let mut tests_spelled = false;
        let mut seen: HashSet<Vec<u16>> = HashSet::new();
        while !c.at_end() && c.peek() != T::BRACE_CLOSE {
            let key_start = c.pos();
            let key = c.parse_identifier()?;
            c.expect(T::COLON)?;
            if !seen.insert(key.clone()) {
                return Err(c.error(jcat!("Field '", key, "' should be specified only once")));
            }
            if eq(&key, "data") {
                data = Some(Box::new(parse_suite_data(c, key_start)?));
            } else if eq(&key, "tests") {
                tests_spelled = true;
                parse_suite_tests(c, &mut tests)?;
            } else {
                return Err(c.error(jcat!("unknown testSuite key '", key, "'")));
            }
        }
        c.expect(T::BRACE_CLOSE)?;
        if !tests_spelled {
            return Err(throw_at(c.tokens(), ss, JStr::from("Field 'tests' is required")));
        }
        out.push(Box::new(PServiceTestSuite {
            id: JStr(id),
            doc: None,
            test_data: data,
            tests,
            source_information: c.span(ss, c.pos() - 1),
        }));
        c.list_comma()?;
    }
    c.expect(T::BRACKET_CLOSE)?;
    Ok(out)
}

/// `MappingProtocolParser.parseEmbeddedValueAt(host)`: one embedded-data value at the host's position.
pub(crate) fn embedded_value_at<'s>(host: &mut impl Cursor<'s>) -> R<PEmbeddedDataValue> {
    crate::stack::check();
    let (v, end) = {
        let mut p = MappingCursor::at(host.tokens(), host.pos(), host.dialect());
        (p.parse_embedded_value()?, p.pos)
    };
    host.set_pos(end);
    Ok(v)
}

/// `MappingProtocolParser.parseTestAssertionAt(host)`: `id: <assertion>` at the host's position.
pub(crate) fn test_assertion_at<'s>(host: &mut impl Cursor<'s>) -> R<PTestAssertion> {
    crate::stack::check();
    let (v, end) = {
        let mut p = MappingCursor::at(host.tokens(), host.pos(), host.dialect());
        (p.parse_test_assertion()?, p.pos)
    };
    host.set_pos(end);
    Ok(v)
}

/// `MappingProtocolParser.parseDefaultAssertionAt(host)`: a compact assertion value, its id `default`.
fn default_assertion_at<'s>(host: &mut impl Cursor<'s>) -> R<PTestAssertion> {
    crate::stack::check();
    let (v, end) = {
        let mut p = MappingCursor::at(host.tokens(), host.pos(), host.dialect());
        (p.assertion_value(u("default"))?, p.pos)
    };
    host.set_pos(end);
    Ok(v)
}

/// A suite parameter list's values: `name = <a test's value>`, the value to the next `,` (depth at most 0) or the
/// list's own close (`close`, depth below 0).
fn suite_params<'s>(c: &mut impl Cursor<'s>, close: TokenType) -> R<Vec<Box<PServiceTestSuitePSuiteParam>>> {
    crate::stack::check();
    let mut parameters = Vec::new();
    while c.peek() != close {
        let pn = c.parse_identifier()?;
        c.expect(T::EQUAL)?;
        let vs = c.pos();
        let mut d = 0i64;
        while !c.at_end() {
            let tk = c.peek();
            if opens(tk) {
                d += 1;
            } else if closes(tk) {
                d -= 1;
            }
            if (tk == T::COMMA && d <= 0) || (tk == close && d < 0) {
                break;
            }
            c.advance()?;
        }
        let value = parse_test_value_tokens(&c.tokens().slice(vs, c.pos()), c.dialect())?;
        parameters.push(Box::new(PServiceTestSuitePSuiteParam { name: JStr(pn), value }));
        c.list_comma()?;
    }
    Ok(parameters)
}

/// `parseCompactSuite`: `id 'doc'? ( (path; | path: Kind #{...}#;)* (testId 'doc'? (params)? [keys]? (: fmt)? =>
/// <expected>;)* )` -- a `path;` a reference resolver, `path: ...` a base one, each test one `default` assertion; the
/// suite data's span from the suite's doc string.
fn parse_compact_suite<'s>(c: &mut impl Cursor<'s>, ss: usize, id: Vec<u16>) -> R<PServiceTestSuite> {
    crate::stack::check();
    let mut doc = None;
    let doc_tok = c.pos();
    if c.peek() == T::STRING {
        doc = Some(string(c)?);
    }
    c.expect(T::PAREN_OPEN)?;
    let mut resolvers = Vec::new();
    let mut tests = Vec::new();
    while !c.at_end() && c.peek() != T::PAREN_CLOSE {
        let es = c.pos();
        let name = unquote_path_iae(&c.parse_qualified_name()?)?;
        let name_end = c.pos() - 1;
        if c.peek() == T::SEMI_COLON {
            c.advance()?;
            // a resolver's span ends before its ';'
            resolvers.push(Box::new(PServiceTestSuitePResolverData {
                data: None,
                element_path: JStr(name),
                element_source_information: c.span(es, name_end),
                source_information: c.span(es, c.pos() - 2),
            }));
        } else if c.peek() == T::COLON && !(is_identifier_token(c.peek_at(1)) && c.peek_at(2) == T::EQUAL) {
            // `path: Kind #{...}#;` a base resolver; `id : FMT => ...` a test spelling its serialization format
            c.advance()?;
            let v = embedded_value_at(c)?;
            c.expect(T::SEMI_COLON)?;
            resolvers.push(Box::new(PServiceTestSuitePResolverData {
                data: Some(v),
                element_path: JStr(name),
                element_source_information: c.span(es, name_end),
                source_information: c.span(es, c.pos() - 2),
            }));
        } else {
            let mut tdoc = None;
            if c.peek() == T::STRING {
                tdoc = Some(string(c)?);
            }
            let mut parameters = None;
            if c.peek() == T::PAREN_OPEN {
                c.advance()?;
                parameters = Some(suite_params(c, T::PAREN_CLOSE)?);
                c.expect(T::PAREN_CLOSE)?;
            }
            let mut keys = Vec::new();
            if c.peek() == T::BRACKET_OPEN {
                c.advance()?;
                while c.peek() != T::BRACKET_CLOSE {
                    keys.push(string(c)?);
                    if !c.match_list_comma()? {
                        break;
                    }
                }
                c.expect(T::BRACKET_CLOSE)?;
            }
            let mut fmt = None;
            if c.match_tok(T::COLON)? {
                fmt = Some(JStr(c.parse_identifier()?));
            }
            c.expect(T::EQUAL)?;
            c.expect(T::GREATER_THAN)?;
            let a = default_assertion_at(c)?;
            c.match_tok(T::SEMI_COLON)?;
            tests.push(Box::new(PServiceTestSuitePSuiteTest {
                id: JStr(name),
                doc: tdoc,
                serialization_format: fmt,
                keys,
                parameters,
                assertions: vec![Box::new(a)],
                source_information: c.span(es, c.pos() - 1),
            }));
        }
    }
    let close = c.pos();
    c.expect(T::PAREN_CLOSE)?;
    let test_data = if resolvers.is_empty() {
        None
    } else {
        Some(Box::new(PServiceTestSuitePSuiteData {
            connections_test_data: Vec::new(),
            service_test_data: Some(resolvers),
            source_information: c.span(doc_tok, close),
        }))
    };
    Ok(PServiceTestSuite {
        id: JStr(id),
        doc,
        test_data,
        tests,
        source_information: c.span(ss, close),
    })
}

/// `parseSuiteData`: `[ connections: [ id: <embedded value>, ... ] ]`, its span the `data` key through the close.
fn parse_suite_data<'s>(c: &mut impl Cursor<'s>, key_start: usize) -> R<PServiceTestSuitePSuiteData> {
    crate::stack::check();
    c.expect(T::BRACKET_OPEN)?;
    let mut conns = Vec::new();
    let mut connections_spelled = false;
    while !c.at_end() && c.peek() != T::BRACKET_CLOSE {
        let k = c.parse_identifier()?;
        c.expect(T::COLON)?;
        if !eq(&k, "connections") {
            return Err(c.error(jcat!("unknown suite data key '", k, "'")));
        }
        if connections_spelled {
            return Err(throw_at(
                c.tokens(),
                key_start,
                JStr::from("Field 'connections' should be specified only once"),
            ));
        }
        connections_spelled = true;
        c.expect(T::BRACKET_OPEN)?;
        while !c.at_end() && c.peek() != T::BRACKET_CLOSE {
            let cs = c.pos();
            let cid = unquote_path_iae(&c.parse_qualified_name()?)?;
            c.expect(T::COLON)?;
            let data = embedded_value_at(c)?;
            conns.push(Box::new(PServiceTestSuitePSuiteConnData {
                id: JStr(cid),
                data,
                source_information: c.span(cs, c.pos() - 1),
            }));
            c.list_comma()?;
        }
        c.expect(T::BRACKET_CLOSE)?;
    }
    c.expect(T::BRACKET_CLOSE)?;
    Ok(PServiceTestSuitePSuiteData {
        connections_test_data: conns,
        service_test_data: None,
        source_information: c.span(key_start, c.pos() - 1),
    })
}

/// `parseSuiteTests`: `[ id: { serializationFormat?; keys?; parameters?; asserts: [...] }, ... ]`, `asserts`
/// required.
fn parse_suite_tests<'s>(c: &mut impl Cursor<'s>, out: &mut Vec<Box<PServiceTestSuitePSuiteTest>>) -> R<()> {
    crate::stack::check();
    c.expect(T::BRACKET_OPEN)?;
    while !c.at_end() && c.peek() != T::BRACKET_CLOSE {
        let ts = c.pos();
        let id = c.parse_identifier()?;
        c.expect(T::COLON)?;
        c.expect(T::BRACE_OPEN)?;
        let mut serialization_format = None;
        let mut keys = Vec::new();
        let mut parameters = None;
        let mut asserts = Vec::new();
        let mut asserts_spelled = false;
        let mut seen: HashSet<Vec<u16>> = HashSet::new();
        while !c.at_end() && c.peek() != T::BRACE_CLOSE {
            let key = c.parse_identifier()?;
            c.expect(T::COLON)?;
            if !seen.insert(key.clone()) {
                return Err(c.error(jcat!("Field '", key, "' should be specified only once")));
            }
            match key_name(&key).as_str() {
                "serializationFormat" => {
                    serialization_format = Some(JStr(c.parse_identifier()?));
                    c.expect(T::SEMI_COLON)?;
                }
                "keys" => {
                    c.expect(T::BRACKET_OPEN)?;
                    if c.peek() == T::BRACKET_CLOSE {
                        // the engine's keys list takes at least one entry
                        return Err(c.error_str("Unexpected token ']'"));
                    }
                    while c.peek() != T::BRACKET_CLOSE {
                        keys.push(string(c)?);
                        if !c.match_list_comma()? {
                            break;
                        }
                    }
                    c.expect(T::BRACKET_CLOSE)?;
                    c.match_tok(T::SEMI_COLON)?;
                }
                "parameters" => {
                    c.expect(T::BRACKET_OPEN)?;
                    parameters = Some(suite_params(c, T::BRACKET_CLOSE)?);
                    c.expect(T::BRACKET_CLOSE)?;
                    c.match_tok(T::SEMI_COLON)?;
                }
                "asserts" => {
                    asserts_spelled = true;
                    c.expect(T::BRACKET_OPEN)?;
                    while !c.at_end() && c.peek() != T::BRACKET_CLOSE {
                        asserts.push(Box::new(test_assertion_at(c)?));
                        c.list_comma()?;
                    }
                    c.expect(T::BRACKET_CLOSE)?;
                }
                _ => return Err(c.error(jcat!("unknown suite test key '", key, "'"))),
            }
        }
        c.expect(T::BRACE_CLOSE)?;
        if !asserts_spelled {
            return Err(throw_at(c.tokens(), ts, JStr::from("Field 'asserts' is required")));
        }
        out.push(Box::new(PServiceTestSuitePSuiteTest {
            id: JStr(id),
            doc: None,
            serialization_format,
            keys,
            parameters,
            assertions: asserts,
            source_information: c.span(ts, c.pos() - 1),
        }));
        c.list_comma()?;
    }
    c.expect(T::BRACKET_CLOSE)
}

/// `parseLegacyTest`: `test: Single { data; asserts }` or `test: Multi { tests['KEY']: { data; asserts }, ... }`.
fn parse_legacy_test<'s>(c: &mut impl Cursor<'s>) -> R<PLegacyServiceTest> {
    crate::stack::check();
    let start = c.pos();
    let kind = c.parse_identifier()?;
    if eq(&kind, "Multi") {
        c.expect(T::BRACE_OPEN)?;
        let mut keyed = Vec::new();
        while !c.at_end() && c.peek() != T::BRACE_CLOSE {
            let es = c.pos();
            let tk = c.parse_identifier()?;
            if !eq(&tk, "tests") {
                return Err(c.error(jcat!("unknown Multi test key '", tk, "'")));
            }
            c.expect(T::BRACKET_OPEN)?;
            let key_value = string(c)?;
            c.expect(T::BRACKET_CLOSE)?;
            c.expect(T::COLON)?;
            c.expect(T::BRACE_OPEN)?;
            let mut ka = Vec::new();
            let kd = parse_legacy_body(c, &mut ka, es)?;
            c.expect(T::BRACE_CLOSE)?;
            c.match_tok(T::SEMI_COLON)?;
            let Some(kd) = kd else {
                return Err(throw_at(
                    c.tokens(),
                    es,
                    jcat!("Multi test '", key_value, "' needs data"),
                ));
            };
            keyed.push(Box::new(PLegacyServiceTestPKeyedLegacyTest {
                key: key_value,
                data: kd,
                asserts: ka,
                source_information: c.span(es, c.pos() - 1),
            }));
            c.match_tok(T::COMMA)?;
        }
        c.expect(T::BRACE_CLOSE)?;
        c.match_tok(T::SEMI_COLON)?;
        return Ok(PLegacyServiceTest {
            kind: JStr::from("Multi"),
            data: None,
            asserts: Vec::new(),
            keyed_tests: keyed,
            source_information: c.span(start, c.pos() - 1),
        });
    }
    if !eq(&kind, "Single") {
        return Err(c.error(jcat!("unsupported legacy test kind: ", kind)));
    }
    c.expect(T::BRACE_OPEN)?;
    let mut asserts = Vec::new();
    let data = parse_legacy_body(c, &mut asserts, start)?;
    c.expect(T::BRACE_CLOSE)?;
    c.match_tok(T::SEMI_COLON)?;
    let Some(data) = data else {
        return Err(throw_at(c.tokens(), start, JStr::from("legacy test needs data")));
    };
    Ok(PLegacyServiceTest {
        kind: JStr::from("Single"),
        data: Some(data),
        asserts,
        keyed_tests: Vec::new(),
        source_information: c.span(start, c.pos() - 1),
    })
}

/// A runtime value: an embedded `#{ ... }#` island or a pointer and its span.
type RuntimeValue = (Option<JStr>, Span, Option<Box<PEmbeddedRuntime>>);

fn runtime_value<'s>(c: &mut impl Cursor<'s>) -> R<RuntimeValue> {
    crate::stack::check();
    if c.peek() == T::ISLAND_OPEN {
        return Ok((None, None, Some(Box::new(parse_embedded_runtime(c)?))));
    }
    let rs = c.pos();
    let runtime = unquote_path_iae(&c.parse_qualified_name()?)?;
    Ok((Some(JStr(runtime)), c.span(rs, c.pos() - 1), None))
}

/// `parseExecution`: `Single { query; mapping?; runtime?; }` (mapping and runtime together or not at all) or `Multi {
/// query; key?; executions['K']: {...}, ... }`, each key once (refused at the execution).
fn parse_execution<'s>(c: &mut impl Cursor<'s>, qn: &[u16]) -> R<PServiceExecution> {
    crate::stack::check();
    let exec_start = c.pos();
    let kind = c.parse_identifier()?;
    if eq(&kind, "Single") {
        c.expect(T::BRACE_OPEN)?;
        let mut query = None;
        let (mut mapping, mut mapping_span) = (None, None);
        let (mut runtime, mut runtime_span, mut embedded) = (None, None, None);
        let mut seen: HashSet<Vec<u16>> = HashSet::new();
        while !c.at_end() && c.peek() != T::BRACE_CLOSE {
            let key = c.parse_identifier()?;
            c.expect(T::COLON)?;
            if !seen.insert(key.clone()) {
                return Err(throw_at(
                    c.tokens(),
                    exec_start,
                    jcat!("Field '", key, "' should be specified only once"),
                ));
            }
            match key_name(&key).as_str() {
                "query" => query = Some(parse_query(c, qn)?),
                "mapping" => {
                    let ms = c.pos();
                    mapping = Some(JStr(unquote_path_iae(&c.parse_qualified_name()?)?));
                    mapping_span = c.span(ms, c.pos() - 1);
                    c.expect(T::SEMI_COLON)?;
                }
                "runtime" => {
                    (runtime, runtime_span, embedded) = runtime_value(c)?;
                    c.expect(T::SEMI_COLON)?;
                }
                _ => return Err(c.error(jcat!("unknown key '", key, "' inside Service.execution"))),
            }
        }
        c.expect(T::BRACE_CLOSE)?;
        let Some(query) = query else {
            return Err(throw_at(
                c.tokens(),
                exec_start,
                JStr::from("Field 'query' is required"),
            ));
        };
        let has_mapping = mapping.is_some();
        let has_runtime = runtime.is_some() || embedded.is_some();
        if has_mapping && !has_runtime {
            return Err(throw_at(
                c.tokens(),
                exec_start,
                JStr::from("Field 'runtime' is required"),
            ));
        }
        if has_runtime && !has_mapping {
            return Err(throw_at(
                c.tokens(),
                exec_start,
                JStr::from("Field 'mapping' is required"),
            ));
        }
        return Ok(PServiceExecution::PSingleExecution(Box::new(PSingleExecution {
            query,
            mapping,
            mapping_span,
            runtime,
            runtime_span,
            embedded_runtime: embedded,
            source_information: c.span(exec_start, c.pos() - 1),
        })));
    }
    if eq(&kind, "Multi") {
        c.expect(T::BRACE_OPEN)?;
        let mut query = None;
        let mut execution_key = None;
        let mut executions: Option<Vec<Box<PKeyedExecution>>> = None;
        let mut seen: HashSet<Vec<u16>> = HashSet::new();
        while !c.at_end() && c.peek() != T::BRACE_CLOSE {
            let key_tok = c.pos();
            let key = c.parse_identifier()?;
            let is_executions = eq(&key, "executions");
            if !is_executions && !seen.insert(key.clone()) {
                return Err(throw_at(
                    c.tokens(),
                    exec_start,
                    jcat!("Field '", key, "' should be specified only once"),
                ));
            }
            if is_executions {
                // `executions['QA']: { mapping; runtime; }`, its span from the key
                c.expect(T::BRACKET_OPEN)?;
                let key_value = string_value(c)?;
                c.expect(T::BRACKET_CLOSE)?;
                c.expect(T::COLON)?;
                let body = parse_keyed_body(c, &key_value, key_tok, true)?;
                executions.get_or_insert_with(Vec::new).push(Box::new(body));
                c.match_tok(T::COMMA)?;
                continue;
            }
            c.expect(T::COLON)?;
            if eq(&key, "query") {
                query = Some(parse_query(c, qn)?);
            } else if eq(&key, "key") {
                execution_key = Some(string(c)?);
                c.expect(T::SEMI_COLON)?;
            } else {
                return Err(c.error(jcat!("unknown key '", key, "' inside Service.execution Multi")));
            }
        }
        c.expect(T::BRACE_CLOSE)?;
        let Some(query) = query else {
            return Err(throw_at(
                c.tokens(),
                exec_start,
                JStr::from("Field 'query' is required"),
            ));
        };
        if executions.as_ref().is_some_and(|e| !e.is_empty()) && execution_key.is_none() {
            return Err(throw_at(c.tokens(), exec_start, JStr::from("Field 'key' is required")));
        }
        return Ok(PServiceExecution::PMultiExecution(Box::new(PMultiExecution {
            query,
            execution_key,
            executions,
            source_information: c.span(exec_start, c.pos() - 1),
        })));
    }
    Err(c.error(jcat!(
        "unsupported execution kind: ",
        kind,
        " (expected Single or Multi)"
    )))
}

/// `parseKeyedBody(c, keyValue, start, requireRuntime)`: one keyed environment `{ mapping; runtime |
/// runtimeComponents; }` -- mapping first, runtime required in a Multi service's, runtime or its components required in
/// an execution environment's (refused at the close).
fn parse_keyed_body<'s>(
    c: &mut impl Cursor<'s>,
    key_value: &[u16],
    start: usize,
    require_runtime: bool,
) -> R<PKeyedExecution> {
    crate::stack::check();
    if key_value.contains(&u16::from(b' ')) {
        return Err(throw_at(
            c.tokens(),
            start,
            jcat!("Execution param key cannot contain spaces. Invalid Key: ", key_value),
        ));
    }
    c.expect(T::BRACE_OPEN)?;
    let (mut mapping, mut mapping_span) = (None, None);
    let (mut runtime, mut runtime_span, mut embedded) = (None, None, None);
    let mut runtime_components = None;
    let mut seen: HashSet<Vec<u16>> = HashSet::new();
    while !c.at_end() && c.peek() != T::BRACE_CLOSE {
        let key = c.parse_identifier()?;
        c.expect(T::COLON)?;
        if !seen.insert(key.clone()) {
            return Err(throw_at(
                c.tokens(),
                start,
                jcat!("Field '", key, "' should be specified only once"),
            ));
        }
        match key_name(&key).as_str() {
            "mapping" => {
                if runtime.is_some() || embedded.is_some() {
                    // the grammar fixes mapping before runtime
                    return Err(c.error_str("Unexpected token 'mapping'"));
                }
                let ms = c.pos();
                mapping = Some(JStr(unquote_path_iae(&c.parse_qualified_name()?)?));
                mapping_span = c.span(ms, c.pos() - 1);
            }
            "runtime" => (runtime, runtime_span, embedded) = runtime_value(c)?,
            "runtimeComponents" => {
                runtime_components = Some(Box::new(parse_runtime_components(c)?));
                continue;
            }
            _ => return Err(c.error(jcat!("unknown key '", key, "' inside keyed execution"))),
        }
        c.expect(T::SEMI_COLON)?;
    }
    c.expect(T::BRACE_CLOSE)?;
    if mapping.is_none() {
        return Err(throw_at(c.tokens(), start, JStr::from("Field 'mapping' is required")));
    }
    if require_runtime && runtime.is_none() && embedded.is_none() {
        return Err(throw_at(c.tokens(), start, JStr::from("Field 'runtime' is required")));
    }
    if runtime.is_none() && embedded.is_none() && runtime_components.is_none() {
        return Err(throw_at(c.tokens(), c.pos() - 1, JStr::from("Unexpected token '}'")));
    }
    Ok(PKeyedExecution {
        key_value: JStr(key_value.to_vec()),
        mapping,
        mapping_span,
        runtime,
        runtime_span,
        embedded_runtime: embedded,
        runtime_components,
        source_information: c.span(start, c.pos() - 1),
    })
}

/// `runtimeComponents: { class; binding; runtime; }` -- spans the key through the `;`; each required (refused at the
/// cursor, after the close).
fn parse_runtime_components<'s>(c: &mut impl Cursor<'s>) -> R<PRuntimeComponents> {
    crate::stack::check();
    c.expect(T::BRACE_OPEN)?;
    let (mut clazz, mut binding, mut rc_runtime) = (None, None, None);
    while !c.at_end() && c.peek() != T::BRACE_CLOSE {
        let rk_s = c.pos();
        let rk = c.parse_identifier()?;
        c.expect(T::COLON)?;
        let path = unquote_path_iae(&c.parse_qualified_name()?)?;
        c.expect(T::SEMI_COLON)?;
        let span = c.span(rk_s, c.pos() - 1);
        let pointer = |kind: &str, path: Vec<u16>, span: Span| {
            Box::new(PPointer {
                r#type: JStr::from(kind),
                path: JStr(path),
                source_information: span,
            })
        };
        match key_name(&rk).as_str() {
            "class" => clazz = Some(pointer("CLASS", path, span)),
            "binding" => binding = Some(pointer("BINDING", path, span)),
            "runtime" => rc_runtime = Some((JStr(path), span)),
            _ => return Err(c.error(jcat!("unknown runtimeComponents key: ", rk))),
        }
    }
    c.expect(T::BRACE_CLOSE)?;
    let Some(binding) = binding else {
        return Err(c.error_str("Field 'binding' is required"));
    };
    let Some(clazz) = clazz else {
        return Err(c.error_str("Field 'class' is required"));
    };
    let Some((runtime, runtime_span)) = rc_runtime else {
        return Err(c.error_str("Field 'runtime' is required"));
    };
    Ok(PRuntimeComponents {
        binding,
        clazz,
        runtime,
        runtime_span,
    })
}

/// `parseEmbeddedRuntime`: an anonymous runtime island read by the Runtime grammar's body loop, re-lexed; an island
/// open at the end of the input refused there (PARITY row 35).
fn parse_embedded_runtime<'s>(c: &mut impl Cursor<'s>) -> R<PEmbeddedRuntime> {
    crate::stack::check();
    let (emb_start, end) = scan_island(c)?;
    let emb = c.reconstruct_text(emb_start, end);
    if emb_start >= c.tokens().count() {
        return Err(crate::cursor::refused_at_eof(
            c.tokens(),
            jcat!("expected ", T::ISLAND_END, " but found EOF ('<EOF>')"),
        ));
    }
    let base_line = c.tokens().start_line(emb_start) as i32;
    let base_column = c.tokens().start_column(emb_start) as i32;
    let value = parse_embedded_body(&emb, base_line, base_column, c.dialect())?;
    c.expect(T::ISLAND_END)?;
    Ok(value)
}

/// `parseQuery`: the expression to the next top-level `;` (every bracket kind counted), its leading `|` kept, as a
/// lambda; an empty one refused.
fn parse_query<'s>(c: &mut impl Cursor<'s>, qn: &[u16]) -> R<ValueSpecification> {
    crate::stack::check();
    let bs = c.pos();
    let mut d = 0i64;
    while !c.at_end() {
        let tk = c.peek();
        if opens(tk) {
            d += 1;
        } else if closes(tk) {
            d -= 1;
        }
        if tk == T::SEMI_COLON && d <= 0 {
            break;
        }
        c.advance()?;
    }
    if c.pos() == bs {
        return Err(c.error(jcat!("empty query expression in Service '", qn, "'")));
    }
    let v = slice_spec(c, bs, c.pos())?;
    c.expect(T::SEMI_COLON)?;
    Ok(as_lambda(v))
}

/// `parseExecutionEnvironment`: `ExecutionEnvironment qn { executions: [ KEY: {...}, KEY: [ sub: {...}, ...], ...]; }`
/// (`###HostedService`'s `ExecutionEnvironment` too, through `activator_parser`).
pub fn parse_execution_environment<'s>(c: &mut impl Cursor<'s>) -> R<PExecutionEnvironment> {
    crate::stack::check();
    let decl_start = c.pos();
    c.advance()?;
    let qn = unquote_path_iae(&c.parse_qualified_name()?)?;
    let (pkg, name) = split_last(&qn);
    c.expect(T::BRACE_OPEN)?;
    let mut executions = Vec::new();
    while !c.at_end() && c.peek() != T::BRACE_CLOSE {
        let key = c.parse_identifier()?;
        c.expect(T::COLON)?;
        if !eq(&key, "executions") {
            return Err(c.error(jcat!("unknown key '", key, "' inside ExecutionEnvironment '", qn, "'")));
        }
        c.expect(T::BRACKET_OPEN)?;
        while c.peek() != T::BRACKET_CLOSE && !c.at_end() {
            let key_tok = c.pos();
            let key_value = c.parse_identifier()?;
            c.expect(T::COLON)?;
            if c.peek() == T::BRACKET_OPEN {
                c.advance()?;
                let mut singles = Vec::new();
                while c.peek() != T::BRACKET_CLOSE && !c.at_end() {
                    let sub_tok = c.pos();
                    let sub_key = c.parse_identifier()?;
                    c.expect(T::COLON)?;
                    singles.push(Box::new(parse_keyed_body(c, &sub_key, sub_tok, false)?));
                    c.list_comma()?;
                }
                c.expect(T::BRACKET_CLOSE)?;
                executions.push(PExecutionParameters::PMultiKeyedExecution(Box::new(
                    PMultiKeyedExecution {
                        master_key: JStr(key_value),
                        singles,
                    },
                )));
            } else {
                executions.push(PExecutionParameters::PKeyedExecution(Box::new(parse_keyed_body(
                    c, &key_value, key_tok, false,
                )?)));
            }
            c.list_comma()?;
        }
        c.expect(T::BRACKET_CLOSE)?;
        c.match_tok(T::SEMI_COLON)?;
    }
    c.expect(T::BRACE_CLOSE)?;
    Ok(PExecutionEnvironment {
        pkg: JStr(pkg),
        name: JStr(name),
        executions,
        source_information: c.span(decl_start, c.pos() - 1),
    })
}

#[cfg(test)]
mod tests {
    use crate::doors::Dialect;
    use crate::jtypes::JValue;
    use crate::model_parser::parse;
    use crate::records::{Element, PServiceExecution, ValueSpecification as VS};
    use crate::ustr::u;

    const HEAD: &str = "###Service\nService s::S\n{\n  pattern: '/p';\n  documentation: 'd';\n";
    const EXEC: &str = "  execution: Single\n  {\n    query: |1;\n    mapping: m::M;\n    runtime: r::R;\n  }\n";

    fn service(text: &str) -> crate::records::PService {
        let parsed = parse(&u(text), Dialect::LegendLite).expect("parses");
        match parsed.model.elements.into_iter().next() {
            Some(Element::PService(s)) => *s,
            other => panic!("a service, not {other:?}"),
        }
    }

    #[test]
    fn a_legacy_tests_parameter_is_a_tests_value() {
        // main at e1ec68ff6f (item V1 of stage R): `SpecParser.parseTestValue`, the grammar's `primitiveValue` -- a
        // signed literal is the literal (past a long, the big integer itself: nothing folds, nothing wraps), and what
        // is no primitive value is the expression as it is read (legend-lite's dialect), its span kept
        let text = format!(
            "{HEAD}{EXEC}  test: Single\n  {{\n    data: 'x';\n    asserts: [ {{ [ [-99999999999999999999, -1], {{x|[-1]}}, list([-2]) ], |true }} ];\n  }}\n}}\n"
        );
        let s = service(&text);
        let params = &s.test.expect("a legacy test").asserts[0].parameters_values;
        let VS::PureCollection(pc) = &params[0] else {
            panic!("a collection")
        };
        let VS::CInteger(ci) = &pc.values[0] else {
            panic!("the signed literal")
        };
        assert_eq!(ci.value, JValue::BigInteger("-99999999999999999999".to_owned()));
        let VS::CInteger(ci) = &pc.values[1] else {
            panic!("the signed literal")
        };
        assert_eq!(ci.value, JValue::Long(-1));
        let VS::LambdaFunction(lf) = &params[1] else {
            panic!("a lambda")
        };
        assert!(lf.pos.is_some(), "the expression as it is read");
        let VS::AppliedFunction(list) = &params[2] else {
            panic!("the list marker")
        };
        assert_eq!(list.function.lossy(), "list");
        // the engine's dialect: what is no primitive value is refused
        let text = text.replace("-99999999999999999999, ", "");
        let e = parse(&u(&text), Dialect::LegendEngine).unwrap_err();
        assert!(
            e.message
                .as_ref()
                .expect("a message")
                .lossy()
                .contains("a test's value is a literal, an enumeration's value or a list of them"),
            "{e:?}"
        );
    }

    #[test]
    fn an_unterminated_embedded_runtime_is_refused_at_the_end_of_the_input() {
        let text = format!("{HEAD}  execution: Single {{ query: |1; mapping: m::M; runtime: #{{");
        let e = parse(&u(&text), Dialect::LegendLite).unwrap_err().placed();
        assert!(e.is_parse_exception(), "{e:?}");
        assert_eq!(e.position, Some((6, 60)));
        assert_eq!(
            e.message.expect("a message").lossy(),
            "[6:60] expected ISLAND_END but found EOF ('<EOF>')"
        );
        let empty = format!("{HEAD}  execution: Single {{ query: |1; mapping: m::M; runtime: #{{ }}#; }}\n}}\n");
        let e = parse(&u(&empty), Dialect::LegendLite).unwrap_err();
        assert_eq!(
            (e.message.expect("a message").lossy().as_str(), e.position),
            ("Embedded runtime must not be empty", Some((0, 0)))
        );
    }

    #[test]
    fn a_service_admits_no_documentation_and_wraps_a_bare_query() {
        let e = parse(
            &u("###Service\n'''\n  doc\n  ''' Service s::S\n{\n}\n"),
            Dialect::LegendLite,
        )
        .unwrap_err();
        assert_eq!(e.position, Some((2, 1)));
        let s = service(&format!("{HEAD}  execution: Single {{ query: 1 + 2; }}\n}}\n"));
        let PServiceExecution::PSingleExecution(single) = &s.execution else {
            panic!("a single execution")
        };
        let VS::LambdaFunction(lf) = &single.query else {
            panic!("a lambda")
        };
        assert!(
            lf.pos.is_none() && lf.parameters.is_empty(),
            "a bare query is a span-less parameterless lambda"
        );
    }
}
