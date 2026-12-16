// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.exec.Sessions;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.testbackend.Fixture;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SqlFn#MD5}, {@link SqlFn#SHA1} and {@link SqlFn#SHA256} on the in-process databases (2026-10-16, the dialect
 * program's Phase 3): a string's digest in lower-case hex, the same on H2 (its {@code HASH}, which has no
 * {@code md5}/{@code sha1}/{@code sha256}) as on DuckDB, and as Java computes it.
 */
class DigestTest {

    private static SqlSelect digest(SqlFn fn, String s) {
        return SqlSelect.starOf(new SqlSource.Dual()).withProjections(List.of(new SqlSelect.Projection(
                SqlExpr.Call.of(fn, new SqlExpr.StringLit(s)), "v", null)));
    }

    @Test
    void theInProcessDatabasesDigestAsJavaDoes() throws Exception {
        Map<SqlFn, String> algorithms = Map.of(SqlFn.MD5, "MD5", SqlFn.SHA1, "SHA-1", SqlFn.SHA256, "SHA-256");
        for (var db : List.<Map.Entry<SqlDialect, com.legend.model.ConnectionDefinition.DatabaseType>>of(Map.entry(new DuckDb(), com.legend.model.ConnectionDefinition.DatabaseType.DuckDB),
                Map.entry(new H2(), com.legend.model.ConnectionDefinition.DatabaseType.H2))) {
            String name = db.getKey().getClass().getSimpleName();
            try (Sessions.Session c = com.legend.testbackend.TestBackends.bare(db.getValue()); Fixture st = Fixture.on(c)) {
                for (var a : algorithms.entrySet()) {
                    for (String s : List.of("Scott", "Firm X", "é ü")) {
                        assertEquals(java(a.getValue(), s), one(st, db.getKey().render(digest(a.getKey(), s))),
                                name + " " + a.getKey() + " " + s);
                    }
                }
            }
        }
    }

    /** A NULL's digest is NULL on each (the PR audit of 2026-10-16). */
    @Test
    void aNullsDigestIsNull() throws Exception {
        for (var db : List.<Map.Entry<SqlDialect, com.legend.model.ConnectionDefinition.DatabaseType>>of(Map.entry(new DuckDb(), com.legend.model.ConnectionDefinition.DatabaseType.DuckDB),
                Map.entry(new H2(), com.legend.model.ConnectionDefinition.DatabaseType.H2))) {
            try (Sessions.Session c = com.legend.testbackend.TestBackends.bare(db.getValue()); Fixture st = Fixture.on(c)) {
                for (SqlFn fn : List.of(SqlFn.MD5, SqlFn.SHA1, SqlFn.SHA256)) {
                    SqlSelect q = SqlSelect.starOf(new SqlSource.Dual()).withProjections(List.of(new SqlSelect.Projection(
                            SqlExpr.Call.of(fn, new SqlExpr.NullLit()), "v", null)));
                    assertEquals(null, one(st, db.getKey().render(q)), db.getKey().getClass().getSimpleName() + " " + fn);
                }
            }
        }
    }

    private static String java(String algorithm, String s) throws Exception {
        byte[] d = java.security.MessageDigest.getInstance(algorithm).digest(
                s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return java.util.HexFormat.of().formatHex(d);
    }

    private static Object one(Fixture st, String sql) throws Exception {
        try (Fixture.Read rs = st.read(sql)) {
            assertTrue(rs.next(), sql);
            return rs.value(1);
        }
    }
}
