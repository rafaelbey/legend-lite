// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The upstream style's own hooks, held to main's Java (`edge.PureText` at `f9d7c7c530`: SQLite's decimal arithmetic;
//! H2's settings are its data since the merge of main at `2a35b99442`, held in the seam's tests).

use super::{Style, refuses_decimal_arithmetic, styled};
use crate::{AnsiSqlRenderer, DuckDb, Sqlite};

#[test]
fn the_style_is_the_dialects_own_and_moves_sqlites_arithmetic() {
    // (the print forms, float_to_text, MongoDB's date format and DuckDB's scan order went with main's step 8 and B9,
    // merged 2026-12-02: ruling 52; H2's settings with main's L6, merged at 2a35b99442: the seam spec's data)
    assert!(refuses_decimal_arithmetic(&Sqlite::new()));
    assert!(!refuses_decimal_arithmetic(&styled(Sqlite::new(), Style::Upstream)));
    let up = styled(DuckDb::new(), Style::Upstream);
    assert_eq!(up.ansi_state().style.get(), Style::Upstream);
    assert_eq!(DuckDb::new().ansi_state().style.get(), Style::Product);
}
