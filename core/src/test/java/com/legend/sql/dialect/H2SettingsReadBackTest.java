// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * H2'S SETTINGS READ-BACK ANSWERS EVERY REQUIRED SETTING THE DATABASE DOES NOT HAVE (the C final audit's J4,
 * 2026-11-12): one it has with another value, and one it does not report at all -- until then the read-back answered
 * only a setting reported with another value, so a required setting the database did not report passed.
 */
class H2SettingsReadBackTest {

    private static List<String> answers(Connection c, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    @Test
    void aSettingTheDatabaseDoesNotReportIsAnswered_asOneWithAnotherValueIs() throws Exception {
        SqlDialect.DatabaseSettings settings = differing(List.of(new SqlDialect.Setting("MODE", "LEGACY"),
                new SqlDialect.Setting("DEFAULT_NULL_ORDERING", "HIGH"), new SqlDialect.Setting("NO_SUCH", "X")));
        // the dialect's own is main's statement over the product's two settings, H2's defaults (the Rust library's H2;
        // main's J22 of 2026-11-17, merged 2026-11-30: until then MODE=LEGACY, DEFAULT_NULL_ORDERING=HIGH)
        assertEquals(differing(List.of(new SqlDialect.Setting("MODE", "REGULAR"),
                new SqlDialect.Setting("DEFAULT_NULL_ORDERING", "LOW"))), new H2().databaseSettings());
        try (Connection made = DriverManager.getConnection("jdbc:h2:mem:readback_made;MODE=LEGACY;"
                + "DEFAULT_NULL_ORDERING=HIGH", "sa", "");
                Connection bare = DriverManager.getConnection("jdbc:h2:mem:readback_bare", "sa", "")) {
            assertEquals(List.of("NO_SUCH=(not reported)"), answers(made, settings.readBack()));
            assertEquals(List.of("DEFAULT_NULL_ORDERING=LOW", "MODE=REGULAR", "NO_SUCH=(not reported)"),
                    answers(bare, settings.readBack()));
        }
        // the product dialect's own, H2's defaults (the audit's J22, 2026-11-17): none where the database has both
        try (Connection made = DriverManager.getConnection("jdbc:h2:mem:readback_dialect;MODE=REGULAR;"
                + "DEFAULT_NULL_ORDERING=LOW", "sa", "")) {
            assertEquals(List.of(), answers(made, new H2().databaseSettings().readBack()));
        }
    }

    /** main's {@code H2.settings} at {@code 8d6bc27c5} ({@code H2.differing} at {@code 4dfbb5b76}), as it builds the
     *  statement (the port's H2 is the Rust library's, whose Java class has no builder: the merge of main, 2026-11-23):
     *  each required setting the database has otherwise, {@code NAME=VALUE}, or {@code NAME=(not reported)}, by name. */
    private static SqlDialect.DatabaseSettings differing(List<SqlDialect.Setting> required) {
        StringBuilder sql = new StringBuilder("SELECT R.SETTING || '=' || COALESCE(S.SETTING_VALUE, '(not reported)')"
                + " FROM (VALUES ");
        for (int i = 0; i < required.size(); i++) {
            sql.append(i > 0 ? ", " : "").append("('").append(required.get(i).name()).append("', '")
                    .append(required.get(i).value()).append("')");
        }
        return new SqlDialect.DatabaseSettings(required, sql.append(") AS R(SETTING, REQUIRED) LEFT JOIN"
                + " INFORMATION_SCHEMA.SETTINGS S ON S.SETTING_NAME = R.SETTING WHERE S.SETTING_VALUE IS NULL OR"
                + " S.SETTING_VALUE <> R.REQUIRED ORDER BY R.SETTING").toString());
    }
}
