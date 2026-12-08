// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The upstream style, held to main's Java (`edge.PureText` at `2a35b99442` keeps no hook: SQLite's decimal arithmetic
//! is refused at every door since main's L4, H2's settings are its data since main's L6, held in the seam's tests).

use super::{Style, styled};
use crate::{AnsiSqlRenderer, DuckDb};

#[test]
fn the_style_is_the_dialects_own() {
    // (the print forms, float_to_text, MongoDB's date format and DuckDB's scan order went with main's step 8 and B9,
    // merged 2026-12-02: ruling 52; H2's settings with main's L6 and SQLite's REAL arithmetic with main's L4, merged at
    // 2a35b99442: the seam spec's data, and the product's refusal)
    let up = styled(DuckDb::new(), Style::Upstream);
    assert_eq!(up.ansi_state().style.get(), Style::Upstream);
    assert_eq!(DuckDb::new().ansi_state().style.get(), Style::Product);
}
