// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The escape table (core/'s `protocol.Escapes.unescapeJavaLike`, commons-text `unescapeJava` semantics: octal,
//! `\uXXXX` with extra `u`s, the control table, drop-backslash for anything else) and the quoted-path decoder that
//! uses it (`Protocol.unquotePath`).

use crate::jnum::digit;

/// The `IllegalArgumentException` a short unicode escape raises.
pub const SHORT_UNICODE_ESCAPE: &str = "Less than 4 hex digits in unicode escape";

/// Java's `Escapes.unescapeJavaLike`: decoded, or the `IllegalArgumentException` message of a unicode escape with
/// fewer than four hex digits. A lone trailing backslash drops.
pub fn unescape_java_like(s: &[u16]) -> Result<Vec<u16>, &'static str> {
    let n = s.len();
    let Some(first) = find_backslash(s) else {
        return Ok(s.to_vec());
    };
    let mut sb: Vec<u16> = Vec::with_capacity(n);
    sb.extend_from_slice(&s[..first]);
    let mut i = first;
    let is_octal = |c: u16| (u16::from(b'0')..=u16::from(b'7')).contains(&c);
    // `s[i]` is a backslash at the head of each turn: what it escapes is decoded, then the run to the next one is
    // copied whole (a string of test data is mostly such runs)
    while i < n {
        if i + 1 >= n {
            // a lone trailing backslash drops
            break;
        }
        let esc = s[i + 1];
        if is_octal(esc) {
            // octal, 1-3 digits, at most \377
            let mut k = i + 1;
            let mut val: u32 = 0;
            let max = if esc <= u16::from(b'3') { 3 } else { 2 };
            while k < n && k - i <= max && is_octal(s[k]) {
                val = val * 8 + u32::from(s[k] - u16::from(b'0'));
                k += 1;
            }
            sb.push(val as u16);
            i = copy_run(s, k, &mut sb);
            continue;
        }
        if esc == u16::from(b'u') {
            // backslash-u+XXXX, extra u's legal
            let mut k = i + 2;
            while k < n && s[k] == u16::from(b'u') {
                k += 1;
            }
            if k + 4 <= n {
                let mut val: u32 = 0;
                let mut ok = true;
                for h in 0..4 {
                    match digit(s[k + h], 16) {
                        Some(d) => val = val * 16 + d,
                        None => {
                            ok = false;
                            break;
                        }
                    }
                }
                if ok {
                    sb.push(val as u16);
                    i = copy_run(s, k + 4, &mut sb);
                    continue;
                }
            }
            return Err(SHORT_UNICODE_ESCAPE);
        }
        sb.push(match esc {
            0x6E => 0x0A, // n
            0x74 => 0x09, // t
            0x72 => 0x0D, // r
            0x62 => 0x08, // b
            0x66 => 0x0C, // f
            _ => esc,     // \' \" \\ and drop-backslash
        });
        i = copy_run(s, i + 2, &mut sb);
    }
    Ok(sb)
}

/// The units of `s` from `from` to the next backslash (or the end) appended to `sb`: where that backslash is, or
/// the length.
fn copy_run(s: &[u16], from: usize, sb: &mut Vec<u16>) -> usize {
    let to = find_backslash(&s[from..]).map_or(s.len(), |at| from + at);
    sb.extend_from_slice(&s[from..to]);
    to
}

/// Whether `body`'s last backslash escapes nothing (Java's walk: two units at a backslash, one at any other, ends
/// past the end). `first` is where its first backslash is.
pub fn escapes_its_end(body: &[u16], first: usize) -> bool {
    // each backslash and what it escapes, then on to the next
    let mut i = first;
    while i < body.len() {
        i += 2;
        i += body
            .get(i..)
            .map_or(0, |rest| find_backslash(rest).unwrap_or(rest.len()));
    }
    i > body.len()
}

/// Where the first backslash of `s` is: eight units at a time (one test a chunk: most hold none), then the unit.
pub fn find_backslash(s: &[u16]) -> Option<usize> {
    const BS: u16 = b'\\' as u16;
    let mut chunks = s.chunks_exact(8);
    let mut at = 0;
    for chunk in &mut chunks {
        if chunk.iter().fold(false, |any, &c| any | (c == BS)) {
            break;
        }
        at += 8;
    }
    s[at..].iter().position(|&c| c == BS).map(|i| at + i)
}

/// Java's `Protocol.unquotePath` (`unquoteSegments`): each quoted `::` segment of a path unquoted and unescaped, the
/// segment boundaries quote-aware; a path with no quote as it is.
pub fn unquote_path(path: &[u16]) -> Result<Vec<u16>, &'static str> {
    let quote = u16::from(b'\'');
    let colon = u16::from(b':');
    if !path.contains(&quote) {
        return Ok(path.to_vec());
    }
    let mut out: Vec<u16> = Vec::new();
    let mut in_quote = false;
    let mut start = 0usize;
    let mut i = 0usize;
    while i <= path.len() {
        let at_sep = !in_quote && i + 1 < path.len() && path[i] == colon && path[i + 1] == colon;
        if i == path.len() || at_sep {
            if start > 0 {
                out.extend_from_slice(&[colon, colon]);
            }
            let s = &path[start..i];
            if s.len() >= 2 && s[0] == quote && s[s.len() - 1] == quote {
                out.extend(unescape_java_like(&s[1..s.len() - 1])?);
            } else {
                out.extend_from_slice(s);
            }
            if i == path.len() {
                break;
            }
            i += 1; // past the second ':'
            start = i + 1;
            i += 1;
            continue;
        }
        let c = path[i];
        if in_quote && c == u16::from(b'\\') {
            i += 1;
        } else if c == quote {
            in_quote = !in_quote;
        }
        i += 1;
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ustr::u;

    #[test]
    fn escapes_decode_as_commons_text_does() {
        assert_eq!(unescape_java_like(&u(r"aAb\101\n\q")), Ok(u("aAbA\nq")));
        assert_eq!(unescape_java_like(&u(r"x\u12")), Err(SHORT_UNICODE_ESCAPE));
        assert_eq!(unescape_java_like(&u("x\\")), Ok(u("x")));
        assert_eq!(unquote_path(&u("test::'p a c k'::A")), Ok(u("test::p a c k::A")));
        assert_eq!(unquote_path(&u(r"'b\'c'")), Ok(u("b'c")));
    }

    /// The decoder as it was written first, a unit at a time: what the run-copying one is held to.
    fn unit_by_unit(s: &[u16]) -> Result<Vec<u16>, &'static str> {
        let bs = u16::from(b'\\');
        let mut sb: Vec<u16> = Vec::new();
        let n = s.len();
        let mut i = 0;
        let is_octal = |c: u16| (u16::from(b'0')..=u16::from(b'7')).contains(&c);
        while i < n {
            let c = s[i];
            if c != bs || i + 1 >= n {
                if c != bs {
                    sb.push(c);
                }
                i += 1;
                continue;
            }
            let esc = s[i + 1];
            if is_octal(esc) {
                let mut k = i + 1;
                let mut val: u32 = 0;
                let max = if esc <= u16::from(b'3') { 3 } else { 2 };
                while k < n && k - i <= max && is_octal(s[k]) {
                    val = val * 8 + u32::from(s[k] - u16::from(b'0'));
                    k += 1;
                }
                sb.push(val as u16);
                i = k;
                continue;
            }
            if esc == u16::from(b'u') {
                let mut k = i + 2;
                while k < n && s[k] == u16::from(b'u') {
                    k += 1;
                }
                if k + 4 <= n {
                    let hex: Option<Vec<u32>> = (0..4).map(|h| digit(s[k + h], 16)).collect();
                    if let Some(hex) = hex {
                        sb.push(hex.iter().fold(0, |v, d| v * 16 + d) as u16);
                        i = k + 4;
                        continue;
                    }
                }
                return Err(SHORT_UNICODE_ESCAPE);
            }
            sb.push(match esc {
                0x6E => 0x0A,
                0x74 => 0x09,
                0x72 => 0x0D,
                0x62 => 0x08,
                0x66 => 0x0C,
                _ => esc,
            });
            i += 2;
        }
        Ok(sb)
    }

    #[test]
    fn a_string_copied_by_runs_decodes_as_one_read_a_unit_at_a_time() {
        // every string of up to 7 units over an alphabet that makes every escape and every broken one, then long
        // random ones (runs across the eight-unit chunks, a backslash at each place in a chunk and at the end)
        let alphabet: Vec<u16> = u("\\u0a7n9'");
        let mut checked = 0u32;
        for len in 0..=7u32 {
            for code in 0..(alphabet.len() as u32).pow(len) {
                let mut c = code;
                let s: Vec<u16> = (0..len)
                    .map(|_| {
                        let unit = alphabet[c as usize % alphabet.len()];
                        c /= alphabet.len() as u32;
                        unit
                    })
                    .collect();
                assert_eq!(
                    unescape_java_like(&s),
                    unit_by_unit(&s),
                    "{:?}",
                    String::from_utf16_lossy(&s)
                );
                assert_eq!(find_backslash(&s), s.iter().position(|&c| c == 0x5C));
                if let Some(first) = find_backslash(&s) {
                    let mut i = 0;
                    while i < s.len() {
                        i += if s[i] == 0x5C { 2 } else { 1 };
                    }
                    assert_eq!(
                        escapes_its_end(&s, first),
                        i > s.len(),
                        "{:?}",
                        String::from_utf16_lossy(&s)
                    );
                }
                checked += 1;
            }
        }
        assert!(checked > 2_000_000);
        let mut x = 0x9E37_79B9_7F4A_7C15u64;
        for round in 0..20_000 {
            let len = (round % 97) + (round % 5) * 40;
            let s: Vec<u16> = (0..len)
                .map(|_| {
                    x ^= x << 13;
                    x ^= x >> 7;
                    x ^= x << 17;
                    match x % 23 {
                        0 => 0x5C,
                        1 => u16::from(b'u'),
                        2 => u16::from(b'3'),
                        3 => 0xD83D,
                        _ => 0x61 + (x >> 8) as u16 % 26,
                    }
                })
                .collect();
            assert_eq!(
                unescape_java_like(&s),
                unit_by_unit(&s),
                "{:?}",
                String::from_utf16_lossy(&s)
            );
            assert_eq!(find_backslash(&s), s.iter().position(|&c| c == 0x5C));
        }
    }
}
