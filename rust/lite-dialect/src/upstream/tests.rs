// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The upstream style's own hooks, held to main's Java (`edge.PureText` at `f9d7c7c530`: SQLite's decimal arithmetic
//! and H2's settings).

use super::{Style, h2_settings, refuses_decimal_arithmetic, styled};
use crate::{AnsiSqlRenderer, DuckDb, H2, Sqlite};

#[test]
fn the_style_is_the_dialects_own_and_moves_sqlites_arithmetic_and_h2s_settings() {
    // (the print forms, float_to_text, MongoDB's date format and DuckDB's scan order went with main's step 8 and B9,
    // merged 2026-12-02: ruling 52)
    assert!(refuses_decimal_arithmetic(&Sqlite::new()));
    assert!(!refuses_decimal_arithmetic(&styled(Sqlite::new(), Style::Upstream)));
    const PRODUCT: &[(&str, &str)] = &[("MODE", "REGULAR")];
    assert_eq!(h2_settings(&H2::new(), PRODUCT), PRODUCT);
    assert_eq!(
        h2_settings(&styled(H2::new(), Style::Upstream), PRODUCT),
        [("MODE", "LEGACY"), ("DEFAULT_NULL_ORDERING", "HIGH")]
    );
    let up = styled(DuckDb::new(), Style::Upstream);
    assert_eq!(up.ansi_state().style.get(), Style::Upstream);
    assert_eq!(DuckDb::new().ansi_state().style.get(), Style::Product);
}
