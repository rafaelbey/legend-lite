// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! `Subsumed` (the platform's decisions on engine programs whose value no code here needs) and `TdsLegacy` (the legacy
//! TDS vocabulary the typer recognizes by its spelled name).

use lite_front::jtypes::JStr;
use lite_front::records as p;

/// `Subsumed`: an engine program whose value is never needed here, with where upstream defines it and why.
#[allow(non_camel_case_types)]
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Subsumed {
    CREATE_DB_CONFIG,
    RELATIONAL_EXTENSIONS,
}

impl Subsumed {
    /// Java's `values()`.
    pub const VALUES: [Subsumed; 2] = [Subsumed::CREATE_DB_CONFIG, Subsumed::RELATIONAL_EXTENSIONS];

    /// Java's `name()`.
    pub fn name(self) -> &'static str {
        match self {
            Subsumed::CREATE_DB_CONFIG => "CREATE_DB_CONFIG",
            Subsumed::RELATIONAL_EXTENSIONS => "RELATIONAL_EXTENSIONS",
        }
    }

    pub fn fqn(self) -> &'static str {
        match self {
            Subsumed::CREATE_DB_CONFIG => "meta::relational::functions::sqlQueryToString::createDbConfig",
            Subsumed::RELATIONAL_EXTENSIONS => "meta::relational::extension::relationalExtensions",
        }
    }

    pub fn engine_file(self) -> &'static str {
        match self {
            Subsumed::CREATE_DB_CONFIG => concat!(
                "legend-engine-xts-relationalStore/legend-engine-xt-relationalStore-generation/",
                "legend-engine-xt-relationalStore-pure/legend-engine-xt-relationalStore-core-pure/",
                "src/main/resources/core_relational/relational/sqlQueryToString/dbExtension.pure"
            ),
            Subsumed::RELATIONAL_EXTENSIONS => concat!(
                "legend-engine-xts-relationalStore/legend-engine-xt-relationalStore-generation/",
                "legend-engine-xt-relationalStore-pure/legend-engine-xt-relationalStore-core-pure/",
                "src/main/resources/core_relational/relational/extensions/extension.pure"
            ),
        }
    }

    pub fn from_line(self) -> i32 {
        match self {
            Subsumed::CREATE_DB_CONFIG => 241,
            Subsumed::RELATIONAL_EXTENSIONS => 62,
        }
    }

    pub fn to_line(self) -> i32 {
        match self {
            Subsumed::CREATE_DB_CONFIG => 262,
            Subsumed::RELATIONAL_EXTENSIONS => 65,
        }
    }

    pub fn reason(self) -> &'static str {
        match self {
            Subsumed::CREATE_DB_CONFIG => concat!(
                "the engine's Pure SQL printer config; its body reads loadDbExtension (the reflective",
                " extension registry) and this platform's compiler is the printer — no code",
                " here consumes a DbConfig value"
            ),
            Subsumed::RELATIONAL_EXTENSIONS => concat!(
                "the engine's extension registry (routing, plan-generation and SQL-printing hooks);",
                " this platform is its own extensions and no arm reads an Extension value"
            ),
        }
    }

    /// `Subsumed.of(calleeFqn)`.
    pub fn of(callee_fqn: Option<&str>) -> Option<Subsumed> {
        let fqn = callee_fqn?;
        Subsumed::VALUES.into_iter().find(|s| s.fqn() == fqn)
    }
}

/// `TdsLegacy`: the legacy TDS functions (and the OLAP ranking ones) the typer recognizes by name.
#[allow(non_camel_case_types)]
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum TdsLegacy {
    AGG,
    COL,
    FUNC,
    WINDOW,
    COLUMN_BY_NAME,
    COLUMN_VALUES,
    OLAP_GROUP_BY,
    PROJECT,
    PROJECT_WITH_COLUMN_SUBSET,
    RENAME_COLUMN,
    RENAME_COLUMNS,
    RESTRICT,
    RESTRICT_DISTINCT,
    TDS_ROWS,
    OLAP_RANK,
    OLAP_DENSE_RANK,
    OLAP_ROW_NUMBER,
    OLAP_AVERAGE_RANK,
}

impl TdsLegacy {
    /// Java's `values()` with each member's name and FQN, in declaration order.
    pub const ROWS: [(TdsLegacy, &'static str, &'static str); 18] = [
        (TdsLegacy::AGG, "AGG", "meta::pure::tds::agg"),
        (TdsLegacy::COL, "COL", "meta::pure::tds::col"),
        (TdsLegacy::FUNC, "FUNC", "meta::pure::tds::func"),
        (TdsLegacy::WINDOW, "WINDOW", "meta::pure::tds::window"),
        (
            TdsLegacy::COLUMN_BY_NAME,
            "COLUMN_BY_NAME",
            "meta::pure::tds::columnByName",
        ),
        (
            TdsLegacy::COLUMN_VALUES,
            "COLUMN_VALUES",
            "meta::pure::tds::columnValues",
        ),
        (
            TdsLegacy::OLAP_GROUP_BY,
            "OLAP_GROUP_BY",
            "meta::pure::tds::olapGroupBy",
        ),
        (TdsLegacy::PROJECT, "PROJECT", "meta::pure::tds::project"),
        (
            TdsLegacy::PROJECT_WITH_COLUMN_SUBSET,
            "PROJECT_WITH_COLUMN_SUBSET",
            "meta::pure::tds::projectWithColumnSubset",
        ),
        (
            TdsLegacy::RENAME_COLUMN,
            "RENAME_COLUMN",
            "meta::pure::tds::renameColumn",
        ),
        (
            TdsLegacy::RENAME_COLUMNS,
            "RENAME_COLUMNS",
            "meta::pure::tds::renameColumns",
        ),
        (TdsLegacy::RESTRICT, "RESTRICT", "meta::pure::tds::restrict"),
        (
            TdsLegacy::RESTRICT_DISTINCT,
            "RESTRICT_DISTINCT",
            "meta::pure::tds::restrictDistinct",
        ),
        (TdsLegacy::TDS_ROWS, "TDS_ROWS", "meta::pure::tds::tdsRows"),
        (
            TdsLegacy::OLAP_RANK,
            "OLAP_RANK",
            "meta::pure::functions::math::olap::rank",
        ),
        (
            TdsLegacy::OLAP_DENSE_RANK,
            "OLAP_DENSE_RANK",
            "meta::pure::functions::math::olap::denseRank",
        ),
        (
            TdsLegacy::OLAP_ROW_NUMBER,
            "OLAP_ROW_NUMBER",
            "meta::pure::functions::math::olap::rowNumber",
        ),
        (
            TdsLegacy::OLAP_AVERAGE_RANK,
            "OLAP_AVERAGE_RANK",
            "meta::pure::functions::math::olap::averageRank",
        ),
    ];

    fn row(self) -> &'static (TdsLegacy, &'static str, &'static str) {
        &TdsLegacy::ROWS[self as usize]
    }

    /// Java's `name()`.
    pub fn name(self) -> &'static str {
        self.row().1
    }

    pub fn fqn(self) -> &'static str {
        self.row().2
    }

    /// The bare name: the FQN's last segment.
    pub fn bare(self) -> &'static str {
        let f = self.fqn();
        &f[f.rfind("::").map_or(0, |i| i + 2)..]
    }

    /// `TdsLegacy.names(af)` (main e1ec68ff6f): whether a call names any of these functions -- what [`Self::matches`]
    /// asks of one, asked of them all at once.
    pub fn names(af: &p::AppliedFunction) -> bool {
        TdsLegacy::names_of(&af.function, &af.referents)
    }

    /// `TdsLegacy.names(name, referents)`: [`Self::names`] of a call known by its names alone. Java asks two sets
    /// (`FQNS`, `BARES`); the eighteen members are compared here.
    pub fn names_of(name: &JStr, referents: &[JStr]) -> bool {
        let fqn = |n: &JStr| TdsLegacy::ROWS.iter().any(|(_, _, f)| *n == *f);
        if fqn(name) {
            return true;
        }
        if referents.is_empty() {
            return TdsLegacy::ROWS.iter().any(|(m, _, _)| *name == m.bare());
        }
        referents.iter().any(fqn)
    }

    /// `matches(af)`: the call spells the FQN, or (with no referents) the bare name, or its referents include the FQN.
    pub fn matches(self, af: &p::AppliedFunction) -> bool {
        self.matches_names(&af.function, &af.referents)
    }

    /// [`Self::matches`] of a call known by its names alone.
    fn matches_names(self, name: &JStr, referents: &[JStr]) -> bool {
        if *name == self.fqn() {
            return true;
        }
        if referents.is_empty() {
            *name == self.bare()
        } else {
            referents.iter().any(|r| *r == self.fqn())
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Main's `NativeFunctionTest.aCallNamesALegacyTdsFunctionExactlyWhereOneOfThemMatchesIt` (e1ec68ff6f), over
    /// the calls' names.
    #[test]
    fn a_call_names_a_legacy_tds_function_exactly_where_one_of_them_matches_it() {
        let j = |s: &str| JStr::from(s);
        let mut calls: Vec<(JStr, Vec<JStr>)> = Vec::new();
        for (each, _, _) in TdsLegacy::ROWS {
            let other = format!("other::{}", each.bare());
            // its full name; its bare name with nothing recorded; a bare name the resolver recorded it for
            calls.push((j(each.fqn()), vec![]));
            calls.push((j(each.bare()), vec![]));
            calls.push((j(each.bare()), vec![j(&other), j(each.fqn())]));
            // a bare name recorded for another function alone; another function's full name
            calls.push((j(each.bare()), vec![j(&other)]));
            calls.push((j(&other), vec![]));
        }
        calls.push((j("meta::pure::functions::boolean::equal"), vec![]));
        calls.push((j("equal"), vec![]));
        let mut named = 0;
        for (name, referents) in &calls {
            let one = TdsLegacy::ROWS
                .iter()
                .any(|(each, _, _)| each.matches_names(name, referents));
            assert_eq!(one, TdsLegacy::names_of(name, referents), "{name:?} {referents:?}");
            named += usize::from(one);
        }
        assert_eq!(3 * TdsLegacy::ROWS.len(), named);
    }
}
