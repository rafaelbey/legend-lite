// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE PLACED REFUSALS OF THE PARSER SELECTION (stage R, 2027-01-01; docs/rust-port/PHASE3_SHIM_DESIGN.md section 10,
//! rulings 71 and 72). Main at e1ec68ff6f reads four things this crate does not: the `###Lakehouse` and
//! `###DataProduct` sections, the accessor islands `#P{product.accessPoint(values)}#` / `#I{ingest.DATASET |
//! qualifier}#`, and the new `###Connection` kinds (database types `Deephaven`, `Kafka`, `Files`; datasource specs
//! `Deephaven`, `Kafka`, `Files`, `Simulated`, `Iceberg`; auth `PreSharedKey`). The owner's rulings: the swap under
//! Java is temporary and never a production state, so each is REFUSED under it -- a `ParseException` placed at the
//! construct's first token, in one wording -- and listed, not ported; main's Java answers with the flag unset.
//!
//! One wording, one place: `<what> is not in the Rust parser yet: refused under the swap [<area>]
//! (--//core_rust:swap; ruling <n>); main's Java answers it with the flag unset`. The token `refused under the swap
//! [<area>]` is what the census greps: byte-exact ([`tests`]). The SQL selection's refusals (Java and lite-dialect)
//! use the same shape with `SQL layer`.

use crate::doors::JavaError;
use crate::jtypes::JStr;

/// An area of the parser selection's refusals: its census token's name and the ruling that refuses it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Area {
    /// A section named `###Lakehouse` (ruling 71).
    LakehouseSection,
    /// A section named `###DataProduct` (ruling 71).
    DataProductSection,
    /// An accessor island, `#P{product.accessPoint(values)}#` or `#I{ingest.DATASET | qualifier}#` (ruling 71).
    Accessor,
    /// A `###Connection` kind new at main e1ec68ff6f (ruling 72).
    ConnectionKind,
}

impl Area {
    /// The area's name inside the census token's brackets.
    pub fn name(self) -> &'static str {
        match self {
            Area::LakehouseSection => "lakehouse-section",
            Area::DataProductSection => "dataproduct-section",
            Area::Accessor => "accessor",
            Area::ConnectionKind => "connection-kind",
        }
    }

    /// The owner's ruling that refuses it.
    pub fn ruling(self) -> u32 {
        match self {
            Area::LakehouseSection | Area::DataProductSection | Area::Accessor => 71,
            Area::ConnectionKind => 72,
        }
    }
}

/// The refusal's words: `what` (what the text holds, as a reader would name it), then the one wording.
pub fn message(what: &str, area: Area) -> JStr {
    JStr::from(
        format!(
            "{what} is not in the Rust parser yet: refused under the swap [{}] (--//core_rust:swap; ruling {}); main's \
             Java answers it with the flag unset",
            area.name(),
            area.ruling()
        )
        .as_str(),
    )
}

/// The placed refusal: a `ParseException` at `line`:`column` (1-based: the construct's first token).
pub fn refusal(what: &str, area: Area, line: i32, column: i32) -> JavaError {
    JavaError::parse(message(what, area), line, column)
}

/// What an emitter or a walk answers for a record only a refused construct builds: this crate's parser never makes
/// one (the text is refused first), so reaching it is a bug here, said loudly in Java's own class for one, never a
/// guessed JSON.
pub fn never_built(record: &str, area: Area) -> JavaError {
    JavaError::java(
        "java.lang.IllegalStateException",
        JStr::from(
            format!(
                "a {record} reached the Rust parser's own code, which never builds one: what would build it is \
                 refused under the swap [{}] (ruling {})",
                area.name(),
                area.ruling()
            )
            .as_str(),
        ),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The wording is the one rulings 71 and 72 fix (stageR/helpers2/COMMON.md), and the census token is byte-exact
    /// per area.
    #[test]
    fn the_wording_and_the_census_token_are_byte_exact() {
        let e = refusal("a ###Lakehouse section", Area::LakehouseSection, 3, 1);
        assert_eq!(e.class, crate::doors::PARSE_EXCEPTION);
        assert_eq!(e.position, Some((3, 1)));
        assert_eq!(
            e.message.unwrap().lossy(),
            "[3:1] a ###Lakehouse section is not in the Rust parser yet: refused under the swap [lakehouse-section] \
             (--//core_rust:swap; ruling 71); main's Java answers it with the flag unset"
        );
        for (area, token) in [
            (
                Area::LakehouseSection,
                "refused under the swap [lakehouse-section] (--//core_rust:swap; ruling 71)",
            ),
            (
                Area::DataProductSection,
                "refused under the swap [dataproduct-section] (--//core_rust:swap; ruling 71)",
            ),
            (
                Area::Accessor,
                "refused under the swap [accessor] (--//core_rust:swap; ruling 71)",
            ),
            (
                Area::ConnectionKind,
                "refused under the swap [connection-kind] (--//core_rust:swap; ruling 72)",
            ),
        ] {
            assert!(message("x", area).lossy().contains(token), "{area:?}");
        }
    }

    // ---------------------------------------------------------------- the four placed refusals, at the doors
    //
    // Each refused construct at each dialect main e1ec68ff6f reads it at; at the others, main's own answer; what was
    // accepted before, still accepted. (Main's side of each: PmcdParser.java:259-262 and SectionGrammarRegistry.java:
    // 71-77; SpecParser.java:3430-3451 and :3488-3517; ConnectionSectionGrammar.java, LITE_DATABASE_TYPES and the
    // parse*Spec / parsePreSharedKeyAuth heads.)

    use crate::doors::{Dialect, JavaError, pmcd, spec};
    use crate::ustr::u;

    const ENGINE: Dialect = Dialect::LegendEngine;
    const LITE: Dialect = Dialect::LegendLite;
    const PLATFORM: Dialect = Dialect::LegendPlatform;
    const ALL: [Dialect; 3] = [ENGINE, LITE, PLATFORM];

    fn model(text: &str, d: Dialect) -> Result<(), JavaError> {
        pmcd(&u(text), d, &[]).parsed.map(|_| ())
    }

    fn expression(text: &str, d: Dialect) -> Result<(), JavaError> {
        spec(&u(text), d).map(|_| ())
    }

    /// A `ParseException` at `place` whose message is `[line:column] ` and `words`.
    #[track_caller]
    fn thrown(answer: Result<(), JavaError>, place: (i32, i32), words: &str) {
        let e = answer.expect_err(words);
        assert!(e.is_parse_exception(), "{e:?}");
        assert_eq!(e.position, Some(place), "{e:?}");
        assert_eq!(
            e.message.map(|m| m.lossy()),
            Some(format!("[{}:{}] {words}", place.0, place.1))
        );
    }

    /// The placed refusal of `area` at `place`: `what`, then the one wording.
    #[track_caller]
    fn refused(answer: Result<(), JavaError>, place: (i32, i32), what: &str, area: Area) {
        thrown(answer, place, &message(what, area).lossy());
    }

    #[test]
    fn a_lakehouse_or_data_product_section_is_refused_where_main_reads_it() {
        let lakehouse = "Class a::A {}\n###Lakehouse\nIngest a::I {}\n";
        let product = "###DataProduct\nDataProduct a::P {}\n###Pure\nClass a::A {}\n";
        for d in [LITE, PLATFORM] {
            refused(
                model(lakehouse, d),
                (2, 4),
                "the ###Lakehouse section",
                Area::LakehouseSection,
            );
            refused(
                model(product, d),
                (1, 4),
                "the ###DataProduct section",
                Area::DataProductSection,
            );
        }
        // the engine's dialect never asks the registry: main's own refusal of an unknown section, at its content
        thrown(
            model(lakehouse, ENGINE),
            (3, 1),
            "'Lakehouse' is not a known section parser",
        );
        thrown(
            model(product, ENGINE),
            (2, 1),
            "'DataProduct' is not a known section parser",
        );
        // the lexer reads both sections' content as main's does (Lexer.java:352, the lexable set 24 -> 26): neither
        // is raw-skipped any more, an unknown one still is
        assert!(crate::lexer::tokenize(&u(lakehouse)).skipped_sections.is_empty());
        assert!(crate::lexer::tokenize(&u(product)).skipped_sections.is_empty());
        assert_eq!(crate::lexer::tokenize(&u("###Toy\nx\n")).skipped_sections.len(), 1);
        // an unknown section keeps its answers: refused by name at lite's, recorded unclaimed at the platform's
        thrown(
            model("###Toy\nx\n", LITE),
            (1, 4),
            "'Toy' is not a known section parser",
        );
        thrown(
            model("###Toy\nx\n", ENGINE),
            (2, 1),
            "'Toy' is not a known section parser",
        );
        assert!(model("###Toy\nx\n", PLATFORM).is_ok());
        // both are registered, lexable, in main's order (SectionGrammarRegistry.build): after Persistence
        let built = crate::probes::built_in_sections();
        let at = built
            .iter()
            .position(|(n, _)| *n == "Persistence")
            .expect("Persistence");
        assert_eq!(&built[at + 1..at + 3], [("Lakehouse", true), ("DataProduct", true)]);
    }

    #[test]
    fn an_accessor_is_refused_exactly_where_main_builds_one() {
        const P: &str = "the read of a data product's access point, #P{product.accessPoint}#,";
        const I: &str = "the read of an ingest's dataset, #I{ingest.DATASET}#,";
        for d in ALL {
            for text in [
                "#P{a::Prod.point}#",
                "#P{a::Prod.'my point'}#",
                "#P{a::Prod.point()}#",
                "#P{ a::Prod.point(%2026-12-22, 'C1', [1, 2], $day, a::Side.BUY, -5, 1.5, 2.5D, true, %latest) }#",
                // an exponent's sign is part of the number, as main's scan has it (IslandScan.java:73-74)
                "#P{a::Prod.point(1.0E-4, -2.5e+3, [1E-2])}#",
                "#P{a::Prod.point}#->filter(x | $x.a == 1)",
            ] {
                refused(expression(text, d), (1, 1), P, Area::Accessor);
            }
            for text in [
                "#I{a::Ing.DS}#",
                "#I{a::Ing.DS | metadata}#",
                "#I{a::Ing.DS|incoming}#",
                "#I{a::Ing.DS | milestoned}#",
                "#I{a::Ing.DS | incomingMilestoned}#",
            ] {
                refused(expression(text, d), (1, 1), I, Area::Accessor);
            }
            // at the island's first token, wherever it stands
            refused(expression("1 + #I{a::Ing.DS}#->size()", d), (1, 5), I, Area::Accessor);
            // an IllegalArgumentException inside main's recognizer: main's placed words, not the refusal
            thrown(
                expression("#I{a::Ing.DS | rows}#", d),
                (1, 1),
                "the dataset read '#I{a::Ing.DS | rows}#': 'rows' is not what an ingest accessor reads of a dataset: \
                 it reads its rows, or one of metadata, incoming, milestoned, incomingMilestoned",
            );
            const NO_VALUE: &str = "is not a value: write a literal (%2026-12-22, 'C1', 5, true), a variable ($day), \
                                    an enumeration's value (a::Side.BUY) or a list of these ([1, 2])";
            for (values, stop) in [
                ("foo", format!("'foo' {NO_VALUE}")),
                ("1,", format!("'' {NO_VALUE}")),
                ("1 2", format!("'1 2' {NO_VALUE}")),
                ("-'a', 2", format!("'-'a'' {NO_VALUE}")),
                ("[[1]]", format!("'[1]]' {NO_VALUE}")),
                ("1.5.5", format!("'1.5.5' {NO_VALUE}")),
                ("1.0E-", format!("'1.0E-' {NO_VALUE}")),
                ("5-3", format!("'5-3' {NO_VALUE}")),
                ("[1, 2", "a list of values is not closed".to_owned()),
                (
                    "99999999999999999999",
                    "integer literal out of range: '99999999999999999999'".to_owned(),
                ),
                ("%2026-13-45", "Invalid month: 13".to_owned()),
            ] {
                let text = format!("#P{{a::Prod.point({values})}}#");
                thrown(
                    expression(&text, d),
                    (1, 1),
                    &format!("the access point read '{text}': {stop}"),
                );
            }
        }
    }

    #[test]
    fn content_that_is_no_accessor_follows_main() {
        // legend-pure's legacy graph fetch rooted at a class named P or I: the platform's dialect reads it as before
        for text in ["#P{name}#", "#I{name}#", "#P{name, other{deep}}#"] {
            assert!(expression(text, PLATFORM).is_ok(), "{text}");
        }
        // the other dialects: main's new words, at the island (they were "unknown DSL island type: '#P{'" at the pin)
        for d in [ENGINE, LITE] {
            thrown(
                expression("#P{name}#", d),
                (1, 1),
                "'#P{name}#' is no access point's read: a data product's access point is read as \
                 #P{product.accessPoint}#, a name that is no identifier quoted",
            );
            thrown(
                expression("#I{name}#", d),
                (1, 1),
                "'#I{name}#' is no dataset's read: an ingest's dataset is read as #I{ingest.DATASET}#, a name that is \
                 no identifier quoted",
            );
            // a name, a dot and a name, then what is neither brackets nor a bar: no read either
            thrown(
                expression("#P{a.b extra}#", d),
                (1, 1),
                "'#P{a.b extra}#' is no access point's read: a data product's access point is read as \
                 #P{product.accessPoint}#, a name that is no identifier quoted",
            );
            thrown(
                expression("#I{a.b(1)}#", d),
                (1, 1),
                "'#I{a.b(1)}#' is no dataset's read: an ingest's dataset is read as #I{ingest.DATASET}#, a name that \
                 is no identifier quoted",
            );
            // any other island kind is untouched
            thrown(expression("#Q{name}#", d), (1, 10), "unknown DSL island type: '#Q{'");
        }
        assert!(expression("#Q{name}#", PLATFORM).is_ok());
        assert!(ALL.iter().all(|d| expression("#>{a::DB.T}#", *d).is_ok()));
        assert!(ALL.iter().all(|d| expression("#{a::A{name}}#", *d).is_ok()));
    }

    #[test]
    fn a_connection_kind_new_on_main_is_refused_where_main_reads_it() {
        let connection = |ty: &str, specification: &str, auth: &str| {
            format!(
                "###Connection\nRelationalDatabaseConnection a::C\n{{\n  store: a::DB;\n  type: {ty};\n  \
                 specification: {specification};\n  auth: {auth};\n}}\n"
            )
        };
        const H2: &str = "LocalH2 { }";
        for kind in ["Deephaven", "Kafka", "Files", "Simulated", "Iceberg"] {
            let typed = connection(kind, H2, "DefaultH2");
            let specified = connection("H2", &format!("{kind} {{ }}"), "DefaultH2");
            for d in [LITE, PLATFORM] {
                refused(
                    model(&typed, d),
                    (5, 9),
                    &format!("the database type {kind}"),
                    Area::ConnectionKind,
                );
                refused(
                    model(&specified, d),
                    (6, 18),
                    &format!("the datasource specification {kind}"),
                    Area::ConnectionKind,
                );
            }
            // the engine's dialect: main's own refusals of a lite extension
            thrown(
                model(&typed, ENGINE),
                (5, 9),
                &format!("Unknown database type '{kind}'"),
            );
            thrown(
                model(&specified, ENGINE),
                (6, 19 + kind.len() as i32),
                &format!("unsupported datasource specification: {kind}"),
            );
        }
        let keyed = connection("H2", H2, "PreSharedKey { keyVaultReference: 'k'; }");
        for d in [LITE, PLATFORM] {
            refused(
                model(&keyed, d),
                (7, 9),
                "the authentication strategy PreSharedKey",
                Area::ConnectionKind,
            );
        }
        thrown(
            model(&keyed, ENGINE),
            (7, 22),
            "unsupported auth strategy: PreSharedKey",
        );
        // accepted before, accepted still: the engine's kinds at every dialect, lite's older ones at lite's and the
        // platform's; an unknown kind keeps main's words
        let h2 = connection("H2", H2, "DefaultH2");
        assert!(ALL.iter().all(|d| model(&h2, *d).is_ok()));
        let sqlite = connection("SQLite", "SQLite { path: 'p'; }", "DefaultH2");
        assert!(model(&sqlite, LITE).is_ok() && model(&sqlite, PLATFORM).is_ok());
        thrown(model(&sqlite, ENGINE), (5, 9), "Unknown database type 'SQLite'");
        for d in ALL {
            thrown(
                model(&connection("Nope", H2, "DefaultH2"), d),
                (5, 9),
                "Unknown database type 'Nope'",
            );
            thrown(
                model(&connection("H2", "Nope { }", "DefaultH2"), d),
                (6, 23),
                "unsupported datasource specification: Nope (corpus-censused shapes only)",
            );
            thrown(
                model(&connection("H2", H2, "Nope { }"), d),
                (7, 14),
                "unsupported auth strategy: Nope (corpus-censused shapes only)",
            );
        }
    }
}
