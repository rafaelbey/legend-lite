// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.testbackend;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A test's JDBC connection that counts every row the product fetches on it: each {@code ResultSet.next()} that answers
 * a row, of every result its statements return. The streaming test's recorder (in that test's own file until phase
 * 4.4, 2026-12-15: a test holds a session, and its backend counts, {@link TestSessions#countingRows}).
 */
public final class RowCountingConnection {
    private RowCountingConnection() {
    }

    /** {@code inner}, with every ResultSet its statements return counting its next() calls into {@code fetched}. */
    public static Connection wrap(Connection inner, AtomicInteger fetched) {
        return (Connection) Proxy.newProxyInstance(RowCountingConnection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, m, args) -> {
                    Object r = invoke(inner, m, args);
                    if (r instanceof PreparedStatement ps) {
                        return wrapStatement(ps, PreparedStatement.class, fetched);
                    }
                    if (r instanceof Statement st) {
                        return wrapStatement(st, Statement.class, fetched);
                    }
                    return r;
                });
    }

    private static <S extends Statement> S wrapStatement(S inner, Class<S> type, AtomicInteger fetched) {
        return type.cast(Proxy.newProxyInstance(RowCountingConnection.class.getClassLoader(),
                new Class<?>[] {type}, (proxy, m, args) -> {
                    Object r = invoke(inner, m, args);
                    if (r instanceof ResultSet rs) {
                        return Proxy.newProxyInstance(RowCountingConnection.class.getClassLoader(),
                                new Class<?>[] {ResultSet.class}, (p2, m2, a2) -> {
                                    Object v = invoke(rs, m2, a2);
                                    if (m2.getName().equals("next") && Boolean.TRUE.equals(v)) {
                                        fetched.incrementAndGet();
                                    }
                                    return v;
                                });
                    }
                    return r;
                }));
    }

    private static Object invoke(Object target, Method m, Object[] args) throws Throwable {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
