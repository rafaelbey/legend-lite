package com.legend.exec;

import java.lang.foreign.MemorySegment;
import java.util.Locale;
import java.util.Set;

/**
 * A logical type's name, spelled as DuckDB's JDBC driver reports it
 * ({@code getColumnTypeName}): DuckDB's own type grammar, which the API
 * carries and {@code DuckType} parses. The C API has no function for it, so it
 * is read off the type through its accessors; a STRUCT field name is quoted by
 * DuckDB's rule (KeywordHelper::WriteOptionallyQuoted, capitals allowed), with
 * DuckDB's own keyword list ({@code duckdb_keywords()}).
 */
final class DuckCTypeNames {

    private DuckCTypeNames() {
    }

    /** The name; a type outside DuckDB's usual grammar (never one the API carries) is {@code TYPE<id>}. */
    static String of(DuckC d, MemorySegment type, Set<String> keywords) {
        return of(d, type, keywords, true);
    }

    /**
     * {@code top}: a result column's own type. DuckDB's driver names a top-level ENUM just {@code ENUM},
     * and a nested one with its values, {@code ENUM('sad', 'ok')} (measured).
     */
    private static String of(DuckC d, MemorySegment type, Set<String> keywords, boolean top) {
        try {
            int id = (int) d.typeId.invokeExact(type);
            return switch (id) {
                case DuckC.BOOLEAN -> "BOOLEAN";
                case DuckC.TINYINT -> "TINYINT";
                case DuckC.SMALLINT -> "SMALLINT";
                case DuckC.INTEGER -> "INTEGER";
                case DuckC.BIGINT -> "BIGINT";
                case DuckC.UTINYINT -> "UTINYINT";
                case DuckC.USMALLINT -> "USMALLINT";
                case DuckC.UINTEGER -> "UINTEGER";
                case DuckC.UBIGINT -> "UBIGINT";
                case DuckC.HUGEINT_T -> "HUGEINT";
                case DuckC.UHUGEINT -> "UHUGEINT";
                case DuckC.FLOAT -> "FLOAT";
                case DuckC.DOUBLE -> "DOUBLE";
                case DuckC.DECIMAL_T -> "DECIMAL(" + Byte.toUnsignedInt((byte) d.decimalWidth.invokeExact(type)) + ","
                        + Byte.toUnsignedInt((byte) d.decimalScale.invokeExact(type)) + ")";
                case DuckC.VARCHAR -> alias(d, type).equals("JSON") ? "JSON" : "VARCHAR";
                case DuckC.BLOB -> "BLOB";
                case DuckC.UUID -> "UUID";
                case DuckC.INTERVAL_T -> "INTERVAL";
                case DuckC.ENUM -> top ? "ENUM" : enumValues(d, type);
                case DuckC.DATE -> "DATE";
                case DuckC.TIME -> "TIME";
                case DuckC.TIMESTAMP -> "TIMESTAMP";
                case DuckC.TIMESTAMP_S -> "TIMESTAMP_S";
                case DuckC.TIMESTAMP_MS -> "TIMESTAMP_MS";
                case DuckC.TIMESTAMP_NS -> "TIMESTAMP_NS";
                case DuckC.TIMESTAMP_TZ -> "TIMESTAMP WITH TIME ZONE";
                case DuckC.TIME_TZ -> "TIME WITH TIME ZONE";
                case DuckC.BIT -> "BIT";
                case DuckC.UNION -> "UNION";
                case DuckC.LIST -> child(d, (MemorySegment) d.listChild.invokeExact(type), keywords) + "[]";
                case DuckC.ARRAY -> child(d, (MemorySegment) d.arrayChild.invokeExact(type), keywords)
                        + "[" + (long) d.arraySize.invokeExact(type) + "]";
                case DuckC.MAP -> "MAP(" + child(d, (MemorySegment) d.mapKey.invokeExact(type), keywords) + ", "
                        + child(d, (MemorySegment) d.mapValue.invokeExact(type), keywords) + ")";
                case DuckC.STRUCT -> {
                    long n = (long) d.structCount.invokeExact(type);
                    StringBuilder sb = new StringBuilder("STRUCT(");
                    for (long i = 0; i < n; i++) {
                        if (i > 0) sb.append(", ");
                        sb.append(quoted(d.owned((MemorySegment) d.structName.invokeExact(type, i)), keywords))
                                .append(' ')
                                .append(child(d, (MemorySegment) d.structType.invokeExact(type, i), keywords));
                    }
                    yield sb.append(')').toString();
                }
                default -> "TYPE" + id;
            };
        } catch (Throwable t) {
            throw DuckC.fail(t);
        }
    }

    /** A child type's name; the child handle is DuckDB's to destroy, here. */
    private static String child(DuckC d, MemorySegment type, Set<String> keywords) throws Throwable {
        try {
            return of(d, type, keywords, false);
        } finally {
            try (java.lang.foreign.Arena a = java.lang.foreign.Arena.ofConfined()) {
                MemorySegment p = a.allocate(java.lang.foreign.ValueLayout.ADDRESS);
                p.set(java.lang.foreign.ValueLayout.ADDRESS, 0, type);
                d.destroyLogicalType.invokeExact(p);
            }
        }
    }

    /** ENUM('a', 'b'): each value quoted, a quote inside doubled. */
    private static String enumValues(DuckC d, MemorySegment type) throws Throwable {
        long n = Integer.toUnsignedLong((int) d.enumSize.invokeExact(type));
        StringBuilder sb = new StringBuilder("ENUM(");
        for (long i = 0; i < n; i++) {
            if (i > 0) sb.append(", ");
            sb.append('\'').append(d.owned((MemorySegment) d.enumValue.invokeExact(type, i)).replace("'", "''")).append('\'');
        }
        return sb.append(')').toString();
    }

    private static String alias(DuckC d, MemorySegment type) throws Throwable {
        MemorySegment a = (MemorySegment) d.alias.invokeExact(type);
        return a.equals(MemorySegment.NULL) ? "" : d.owned(a);
    }

    /** DuckDB's rule: quote unless letters, digits (not first) and underscores, and not a keyword. */
    static String quoted(String name, Set<String> keywords) {
        boolean plain = true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || (i > 0 && c >= '0' && c <= '9');
            if (!ok) {
                plain = false;
                break;
            }
        }
        if (plain && !keywords.contains(name.toLowerCase(Locale.ROOT))) return name;
        return '"' + name.replace("\"", "\"\"") + '"';
    }
}
