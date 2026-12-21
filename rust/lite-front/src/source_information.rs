// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! core/'s `com.legend.protocol.SourceInformation.stripAll`, ported: protocol JSON without source information, as the
//! product's doors answer it when asked for none (`PmcdParser.parseDocument(text, false)`, `SpecParser.lambdaJson(text,
//! false)`). Until the merge of main at `8d6bc27c5` this module ported `SourceInformation.withoutSpans` (docs/rust-port/
//! PHASE2.md §4 step 5): legend-engine's form, which keeps the spans of the five values its walker parses through a span
//! context of its own; main's J35 of the edge audit (`bf5746af7b`, `3671cc6596`) made the product's form `stripAll` and
//! moved `withoutSpans` to the edge (`edge.EngineSpans`, Java: no Rust door answers legend-engine's form), so the cut went
//! with it (the refreeze helper, stage B part B3, 2026-12-01).

const QUOTE: u16 = b'"' as u16;
const BACKSLASH: u16 = b'\\' as u16;

fn is_space(c: u16) -> bool {
    c == u16::from(b' ') || c == u16::from(b'\t') || c == u16::from(b'\r') || c == u16::from(b'\n')
}

/// A span member: `sourceInformation`, or a named one (`classSourceInformation`, ...).
fn is_span(key: &[u16]) -> bool {
    let named = |s: &str| key.iter().copied().eq(s.bytes().map(u16::from));
    let suffix = "SourceInformation";
    named("sourceInformation")
        || (key.len() >= suffix.len()
            && key[key.len() - suffix.len()..]
                .iter()
                .copied()
                .eq(suffix.bytes().map(u16::from)))
}

/// core/'s `com.legend.protocol.SourceInformation.stripAll`, ported (main's J35 of the edge audit, `bf5746af7b`, merged
/// at `8d6bc27c5`; the refreeze helper, stage B part B3, 2026-12-01): the product's JSON without source information --
/// EVERY `sourceInformation` and named `...SourceInformation` member dropped, the engine's kept spans included (those are
/// the edge's form, `edge.EngineSpans.withoutSpans`). Not a cut but Java's parse and rewrite:
/// `Json.toCompact(strip(Json.parse(json, new Json.Config(4096)), true))` -- an object's member written again keeps its
/// first place and takes its last value (`LinkedHashMap.put`: the `_type` the emitter writes twice is written once), an
/// integer is written back from its value (`-0` as `0`), any other number as its token, and a string escaped by
/// `Json.escapeTo`'s table with lowercase hex. A JSON that `Json.parse` refuses (its nesting past 4096) is
/// `IllegalArgumentException`'s message, `<what> at line L col C`.
pub fn strip_all(json: &[u16]) -> Result<Vec<u16>, String> {
    let mut p = Parser {
        src: json,
        pos: 0,
        depth: 0,
    };
    p.skip_ws();
    let value = p.value()?;
    p.skip_ws();
    if p.pos < json.len() {
        return Err(p.error("Unexpected trailing content"));
    }
    let mut out: Vec<u16> = Vec::with_capacity(json.len());
    write(&value, &mut out);
    Ok(out)
}

/// `Json.Config`'s depth for `stripAll`.
const STRIP_DEPTH: usize = 4096;

/// A parsed JSON value, as `Json.Node` holds what `stripAll` writes back: an object's members in first-written order (a
/// member written again replaces its value in place), the spans already dropped; a number as its written form.
enum Value {
    Object(Vec<(Vec<u16>, Value)>),
    Array(Vec<Value>),
    Str(Vec<u16>),
    Number(Vec<u16>),
    Literal(&'static str),
}

/// `Json.Parser` over a Java string's UTF-16 units, dropping the spans as it builds (`strip(node, true)`).
struct Parser<'a> {
    src: &'a [u16],
    pos: usize,
    depth: usize,
}

fn unit(c: char) -> u16 {
    c as u16
}

impl Parser<'_> {
    fn peek(&self) -> u16 {
        self.src.get(self.pos).copied().unwrap_or(0)
    }

    fn skip_ws(&mut self) {
        while self.pos < self.src.len() && is_space(self.src[self.pos]) {
            self.pos += 1;
        }
    }

    /// `IllegalArgumentException(msg + " at line " + line + " col " + col)`, the place counted over the units before
    /// `pos`.
    fn error(&self, msg: &str) -> String {
        let (mut line, mut col) = (1, 1);
        for &c in &self.src[..self.pos.min(self.src.len())] {
            if c == unit('\n') {
                line += 1;
                col = 1;
            } else {
                col += 1;
            }
        }
        format!("{msg} at line {line} col {col}")
    }

    fn expect(&mut self, c: char) -> Result<(), String> {
        if self.pos >= self.src.len() || self.src[self.pos] != unit(c) {
            return Err(self.error(&format!("Expected '{c}'")));
        }
        self.pos += 1;
        Ok(())
    }

    fn next(&mut self) -> Result<u16, String> {
        if self.pos >= self.src.len() {
            return Err(self.error("Unexpected end of input"));
        }
        self.pos += 1;
        Ok(self.src[self.pos - 1])
    }

    fn value(&mut self) -> Result<Value, String> {
        crate::stack::check();
        self.skip_ws();
        if self.pos >= self.src.len() {
            return Err(self.error("Unexpected end of input"));
        }
        let c = self.src[self.pos];
        if c == unit('{') {
            self.object()
        } else if c == unit('[') {
            self.array()
        } else if c == QUOTE {
            Ok(Value::Str(self.string()?))
        } else if c == unit('t') || c == unit('f') {
            self.literal(&["true", "false"], "Expected boolean literal")
        } else if c == unit('n') {
            self.literal(&["null"], "Expected null literal")
        } else {
            self.number()
        }
    }

    fn enter(&mut self) -> Result<(), String> {
        self.depth += 1;
        if self.depth > STRIP_DEPTH {
            return Err(self.error(&format!("Nesting depth exceeds limit of {STRIP_DEPTH}")));
        }
        Ok(())
    }

    fn object(&mut self) -> Result<Value, String> {
        crate::stack::check();
        self.expect('{')?;
        self.enter()?;
        let mut members: Vec<(Vec<u16>, Value)> = Vec::new();
        self.skip_ws();
        if self.peek() == unit('}') {
            self.pos += 1;
            self.depth -= 1;
            return Ok(Value::Object(members));
        }
        loop {
            self.skip_ws();
            let key = self.string()?;
            self.skip_ws();
            self.expect(':')?;
            let value = self.value()?;
            if !is_span(&key) {
                match members.iter_mut().find(|(k, _)| *k == key) {
                    Some(member) => member.1 = value,
                    None => members.push((key, value)),
                }
            }
            self.skip_ws();
            let c = self.next()?;
            if c == unit(',') {
                continue;
            }
            if c == unit('}') {
                self.depth -= 1;
                return Ok(Value::Object(members));
            }
            return Err(self.error("Expected ',' or '}' in object"));
        }
    }

    fn array(&mut self) -> Result<Value, String> {
        crate::stack::check();
        self.expect('[')?;
        self.enter()?;
        let mut items = Vec::new();
        self.skip_ws();
        if self.peek() == unit(']') {
            self.pos += 1;
            self.depth -= 1;
            return Ok(Value::Array(items));
        }
        loop {
            items.push(self.value()?);
            self.skip_ws();
            let c = self.next()?;
            if c == unit(',') {
                continue;
            }
            if c == unit(']') {
                self.depth -= 1;
                return Ok(Value::Array(items));
            }
            return Err(self.error("Expected ',' or ']' in array"));
        }
    }

    /// A string's units, its escapes read (`\uXXXX` as one unit, as `(char) Integer.parseInt(hex, 16)` reads it).
    fn string(&mut self) -> Result<Vec<u16>, String> {
        self.expect('"')?;
        let mut out = Vec::new();
        while self.pos < self.src.len() {
            let c = self.src[self.pos];
            self.pos += 1;
            if c == QUOTE {
                return Ok(out);
            }
            if c == BACKSLASH {
                if self.pos >= self.src.len() {
                    return Err(self.error("Bad escape at end of string"));
                }
                let e = self.src[self.pos];
                self.pos += 1;
                let named = [
                    ('"', '"'),
                    ('\\', '\\'),
                    ('/', '/'),
                    ('n', '\n'),
                    ('r', '\r'),
                    ('t', '\t'),
                    ('b', '\u{8}'),
                    ('f', '\u{c}'),
                ];
                if let Some(&(_, to)) = named.iter().find(|(from, _)| unit(*from) == e) {
                    out.push(unit(to));
                } else if e == unit('u') {
                    if self.pos + 4 > self.src.len() {
                        return Err(self.error("Bad unicode escape"));
                    }
                    out.push(hex_unit(&self.src[self.pos..self.pos + 4])?);
                    self.pos += 4;
                } else {
                    return Err(self.error(&format!("Invalid escape: \\{}", String::from_utf16_lossy(&[e]))));
                }
            } else if c < 0x20 {
                return Err(self.error(&format!("Unescaped control character in string: 0x{c:x}")));
            } else {
                out.push(c);
            }
        }
        Err(self.error("Unterminated string"))
    }

    fn literal(&mut self, words: &[&'static str], refusal: &str) -> Result<Value, String> {
        for &w in words {
            let n = w.len();
            if self.src.len() >= self.pos + n
                && self.src[self.pos..self.pos + n]
                    .iter()
                    .copied()
                    .eq(w.bytes().map(u16::from))
            {
                self.pos += n;
                return Ok(Value::Literal(w));
            }
        }
        Err(self.error(refusal))
    }

    /// RFC 8259's number, as `Json.Parser.parseNumber` reads it; written back as `writeNode` writes the `Num`: an
    /// integer from its value (`Long.toString`, or a past-a-long integer's `BigDecimal.toString`: its digits, so only
    /// `-0` changes), a fraction or exponent as its token.
    fn number(&mut self) -> Result<Value, String> {
        let digit = |c: u16| (unit('0')..=unit('9')).contains(&c);
        let start = self.pos;
        if self.peek() == unit('-') {
            self.pos += 1;
        }
        if self.pos >= self.src.len() {
            return Err(self.error("Invalid number: expected digit"));
        }
        let first = self.src[self.pos];
        if first == unit('0') {
            self.pos += 1;
            if self.pos < self.src.len() && digit(self.src[self.pos]) {
                return Err(self.error("Leading zeros are not permitted in JSON numbers"));
            }
        } else if digit(first) {
            while self.pos < self.src.len() && digit(self.src[self.pos]) {
                self.pos += 1;
            }
        } else {
            return Err(self.error(&format!(
                "Invalid number: expected digit, got '{}'",
                String::from_utf16_lossy(&[first])
            )));
        }
        let mut float = false;
        if self.peek() == unit('.') {
            float = true;
            self.pos += 1;
            if self.pos >= self.src.len() || !digit(self.src[self.pos]) {
                return Err(self.error("Number fraction requires at least one digit after '.'"));
            }
            while self.pos < self.src.len() && digit(self.src[self.pos]) {
                self.pos += 1;
            }
        }
        if self.peek() == unit('e') || self.peek() == unit('E') {
            float = true;
            self.pos += 1;
            if self.peek() == unit('+') || self.peek() == unit('-') {
                self.pos += 1;
            }
            if self.pos >= self.src.len() || !digit(self.src[self.pos]) {
                return Err(self.error("Number exponent requires at least one digit"));
            }
            while self.pos < self.src.len() && digit(self.src[self.pos]) {
                self.pos += 1;
            }
        }
        let token = &self.src[start..self.pos];
        if !float && token == [unit('-'), unit('0')] {
            return Ok(Value::Number(vec![unit('0')]));
        }
        Ok(Value::Number(token.to_vec()))
    }
}

/// `(char) Integer.parseInt(hex, 16)`: a sign allowed, the value's low 16 bits; `NumberFormatException`'s message
/// otherwise (an `IllegalArgumentException`).
fn hex_unit(hex: &[u16]) -> Result<u16, String> {
    let text = String::from_utf16_lossy(hex);
    let (negative, digits) = match text.strip_prefix('-') {
        Some(rest) => (true, rest),
        None => (false, text.strip_prefix('+').unwrap_or(&text)),
    };
    match u32::from_str_radix(digits, 16) {
        Ok(v) if !digits.is_empty() && !digits.starts_with(['+', '-']) => {
            let v = if negative { (v as i32).wrapping_neg() } else { v as i32 };
            Ok(v as u16)
        }
        _ => Err(format!("For input string: \"{text}\" under radix 16")),
    }
}

/// `Json.toCompact`'s writer over a stripped value.
fn write(value: &Value, out: &mut Vec<u16>) {
    crate::stack::check();
    match value {
        Value::Object(members) => {
            out.push(unit('{'));
            for (i, (key, v)) in members.iter().enumerate() {
                if i > 0 {
                    out.push(unit(','));
                }
                write_string(key, out);
                out.push(unit(':'));
                write(v, out);
            }
            out.push(unit('}'));
        }
        Value::Array(items) => {
            out.push(unit('['));
            for (i, v) in items.iter().enumerate() {
                if i > 0 {
                    out.push(unit(','));
                }
                write(v, out);
            }
            out.push(unit(']'));
        }
        Value::Str(s) => write_string(s, out),
        Value::Number(token) => out.extend_from_slice(token),
        Value::Literal(w) => out.extend(w.bytes().map(u16::from)),
    }
}

/// `Json.escapeTo(out, s, false)` between quotes: quote, backslash and the named controls escaped, every other control
/// as a lowercase `\u00xx`, every other unit as it is (a lone surrogate too).
fn write_string(s: &[u16], out: &mut Vec<u16>) {
    out.push(QUOTE);
    for &c in s {
        let named = match c {
            0x22 => Some('"'),
            0x5C => Some('\\'),
            0x0A => Some('n'),
            0x0D => Some('r'),
            0x09 => Some('t'),
            0x08 => Some('b'),
            0x0C => Some('f'),
            _ => None,
        };
        if let Some(n) = named {
            out.push(BACKSLASH);
            out.push(unit(n));
        } else if c < 0x20 {
            out.extend(format!("\\u{c:04x}").encode_utf16());
        } else {
            out.push(c);
        }
    }
    out.push(QUOTE);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn strip(s: &str) -> String {
        String::from_utf16(&strip_all(&s.encode_utf16().collect::<Vec<u16>>()).unwrap()).unwrap()
    }

    #[test]
    fn strip_all_drops_every_span_and_rewrites_as_java_does() {
        // the engine's kept spans go too (an equalTo's expected)
        assert_eq!(
            strip(
                r#"{"_type":"equalTo","expected":{"_type":"s","sourceInformation":{"x":1}},"sourceInformation":{"y":2}}"#
            ),
            r#"{"_type":"equalTo","expected":{"_type":"s"}}"#
        );
        assert_eq!(strip(r#"{"b":2,"classSourceInformation":null}"#), r#"{"b":2}"#);
        // a member written twice: its first place, its last value
        assert_eq!(
            strip(r#"{"_type":"r","x":1,"_type":"q","sourceInformation":{"a":1},"subTrees":[]}"#),
            r#"{"_type":"q","x":1,"subTrees":[]}"#
        );
        // -0 is written from its value; a fraction or exponent as its token; escapes by Json's table
        assert_eq!(
            strip(r#"[-0,1.0E10,-0.0,"a\u001Fb\/c\u00e9"]"#),
            "[0,1.0E10,-0.0,\"a\\u001fb/c\u{e9}\"]"
        );
        // nesting past 4096 is IllegalArgumentException's message (on a big stack, as the doors call it)
        let deep: Vec<u16> = ("[".repeat(4097) + &"]".repeat(4097)).encode_utf16().collect();
        let answer = std::thread::Builder::new()
            .stack_size(1 << 28)
            .spawn(move || strip_all(&deep))
            .unwrap()
            .join()
            .unwrap();
        assert_eq!(
            answer,
            Err("Nesting depth exceeds limit of 4096 at line 1 col 4098".to_owned())
        );
    }
}
