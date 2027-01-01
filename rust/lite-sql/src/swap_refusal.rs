// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE PLACED REFUSALS OF THE SQL SELECTION, and the LOUD TEMPORARIES of the resync (stage R, 2027-01-01;
//! docs/rust-port/PHASE3_SHIM_DESIGN.md section 10, rulings 71 and 72). Main at e1ec68ff6f has six areas this layer
//! does not: the Deephaven dialect, the landing of batches, the deployed views (ruling 71), the account rights, the
//! read of a deployed source and the named rendering (ruling 72). The owner's rulings: the swap under Java is
//! temporary and never a production state, so each is REFUSED under it, in one wording, and listed, not ported;
//! main's Java answers with the flag unset.
//!
//! One wording, one place on each side: `<what> is not in the Rust SQL layer yet: refused under the swap [<area>]
//! (--//core_rust:swap; ruling <n>); main's Java answers it with the flag unset` -- here for what the MIR's reader
//! meets (the sources `held` and `deployed`), and in Java `com.legend.ffi.LiteSwapRefusal` for what the shadows meet.
//! The token `refused under the swap [<area>]` is what the census greps: byte-exact ([`tests`]); lite-front's
//! `swap_refusal` is the parser selection's twin.
//!
//! A reader's error is a message alone ([`lite_json::Error`]); the seam tells a placed refusal by [`is_refusal`] and
//! answers it as Java's `com.legend.error.NotImplementedException` (lite-dialect `seam::json`), the class main's own
//! callers catch for a database that is not implemented.

use lite_json::Error;

/// An area of the SQL selection's refusals: its census token's name and the ruling that refuses it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Area {
    /// Main's Deephaven dialect and what only it builds (ruling 71).
    Deephaven,
    /// The landing of batches: `batchLanding`, `icebergLanding`, `landingInACatalog`, `signsIn` (ruling 71).
    Landing,
    /// The views and functions lite deploys: `deployedViews`, `ofAFunction`, the kept texts (ruling 71).
    DeployedViews,
    /// The rights an account needs: `hasAccounts`, `accountRights` (ruling 72).
    AccountRights,
    /// A query's read of a deployed source, `SqlSource.Deployed` (ruling 72).
    DeployedRead,
    /// A statement rendered again with each value named once, `renderNamed` (ruling 72).
    NamedRendering,
}

impl Area {
    /// Every area, in the rulings' order.
    pub const ALL: [Area; 6] = [
        Area::Deephaven,
        Area::Landing,
        Area::DeployedViews,
        Area::AccountRights,
        Area::DeployedRead,
        Area::NamedRendering,
    ];

    /// The area's name inside the census token's brackets.
    pub fn name(self) -> &'static str {
        match self {
            Area::Deephaven => "deephaven",
            Area::Landing => "landing",
            Area::DeployedViews => "deployed-views",
            Area::AccountRights => "account-rights",
            Area::DeployedRead => "deployed-read",
            Area::NamedRendering => "named-rendering",
        }
    }

    /// The owner's ruling that refuses it.
    pub fn ruling(self) -> u32 {
        match self {
            Area::Deephaven | Area::Landing | Area::DeployedViews => 71,
            Area::AccountRights | Area::DeployedRead | Area::NamedRendering => 72,
        }
    }
}

/// What every placed refusal of either selection holds, before its area.
pub const TOKEN: &str = "refused under the swap [";

/// The refusal's words: `what` (what was asked, as a reader would name it), then the one wording.
pub fn message(what: &str, area: Area) -> String {
    format!(
        "{what} is not in the Rust SQL layer yet: refused under the swap [{}] (--//core_rust:swap; ruling {}); main's \
         Java answers it with the flag unset",
        area.name(),
        area.ruling()
    )
}

/// The placed refusal as the reader's error.
pub fn refusal(what: &str, area: Area) -> Error {
    Error(message(what, area))
}

/// Whether `e` is a placed refusal under the swap (the seam answers it as Java's `NotImplementedException`).
pub fn is_refusal(e: &Error) -> bool {
    e.0.contains(TOKEN)
}

/// A LOUD TEMPORARY (stage R, step R2): `key`, a key main's MirJson writes since e1ec68ff6f that this reader would
/// otherwise drop without a word. Step R3's replay reads it and this error goes.
pub fn not_replayed(key: &str) -> Error {
    Error(format!("{key} is not replayed yet (stage R, R3)"))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The wording is the one rulings 71 and 72 fix (stageR/helpers2/COMMON.md), and the census token is byte-exact
    /// per area.
    #[test]
    fn the_wording_and_the_census_token_are_the_ruled_ones() {
        assert_eq!(
            message("a read of a deployed view or function", Area::DeployedRead),
            "a read of a deployed view or function is not in the Rust SQL layer yet: refused under the swap \
             [deployed-read] (--//core_rust:swap; ruling 72); main's Java answers it with the flag unset"
        );
        let tokens: Vec<String> = Area::ALL
            .iter()
            .map(|a| format!("refused under the swap [{}] (--//core_rust:swap; ruling {})", a.name(), a.ruling()))
            .collect();
        assert_eq!(
            tokens,
            [
                "refused under the swap [deephaven] (--//core_rust:swap; ruling 71)",
                "refused under the swap [landing] (--//core_rust:swap; ruling 71)",
                "refused under the swap [deployed-views] (--//core_rust:swap; ruling 71)",
                "refused under the swap [account-rights] (--//core_rust:swap; ruling 72)",
                "refused under the swap [deployed-read] (--//core_rust:swap; ruling 72)",
                "refused under the swap [named-rendering] (--//core_rust:swap; ruling 72)",
            ]
        );
        for a in Area::ALL {
            assert!(is_refusal(&refusal("x", a)));
            assert!(message("x", a).contains(&format!("{TOKEN}{}]", a.name())));
        }
        assert!(!is_refusal(&Error("unknown source tag 'nope'".to_owned())));
        assert!(!is_refusal(&not_replayed("quoting.in")));
        assert_eq!(not_replayed("quoting.in").0, "quoting.in is not replayed yet (stage R, R3)");
    }
}
