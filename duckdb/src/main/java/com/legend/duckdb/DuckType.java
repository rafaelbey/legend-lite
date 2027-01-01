package com.legend.duckdb;

import static java.lang.foreign.ValueLayout.ADDRESS;

import com.legend.base.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/**
 * A DuckDB logical type, read whole into Java once ({@code duckdb_logical_type} and its children, each destroyed as it
 * is read): its type id ({@link Duck}'s constants), its alias (JSON is a VARCHAR aliased {@code JSON}), a decimal's
 * width, scale and the integer it is stored as, an enum's dictionary and the integer it is stored as, a list's or an
 * array's element (and an array's size), a map's key and value, a struct's fields. A value with no native handle: it
 * outlives the result it was read from.
 */
public record DuckType(int id, @Nullable String alias, int width, int scale, int internal,
        List<String> dictionary, @Nullable DuckType element, long size, List<Field> fields) {

    /** A struct's field: its name and type (a map's two are {@code key} and {@code value}). */
    public record Field(String name, DuckType type) {
    }

    public DuckType {
        dictionary = List.copyOf(dictionary);
        fields = List.copyOf(fields);
    }

    /** Whether this is a JSON value: a VARCHAR DuckDB names {@code JSON}. */
    public boolean json() {
        return id == Duck.VARCHAR && "JSON".equals(alias);
    }

    /** The type {@code handle} names, read whole; the handle is the caller's (not destroyed here). */
    static DuckType read(MemorySegment handle) {
        Duck d = Duck.api();
        try {
            int id = (int) d.typeId.invokeExact(handle);
            MemorySegment aliased = (MemorySegment) d.alias.invokeExact(handle);
            String alias = aliased.equals(MemorySegment.NULL) ? null : d.owned(aliased);
            int width = 0;
            int scale = 0;
            int internal = 0;
            List<String> dictionary = List.of();
            DuckType element = null;
            long size = 0;
            List<Field> fields = List.of();
            switch (id) {
                case Duck.DECIMAL_T -> {
                    width = Byte.toUnsignedInt((byte) d.decimalWidth.invokeExact(handle));
                    scale = Byte.toUnsignedInt((byte) d.decimalScale.invokeExact(handle));
                    internal = (int) d.decimalInternalType.invokeExact(handle);
                }
                case Duck.ENUM -> {
                    internal = (int) d.enumInternalType.invokeExact(handle);
                    int n = (int) d.enumSize.invokeExact(handle);
                    List<String> words = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        MemorySegment word = (MemorySegment) d.enumValue.invokeExact(handle, (long) i);
                        words.add(d.owned(word));
                    }
                    dictionary = words;
                }
                case Duck.LIST -> element = child((MemorySegment) d.listChild.invokeExact(handle));
                case Duck.ARRAY -> {
                    element = child((MemorySegment) d.arrayChild.invokeExact(handle));
                    size = (long) d.arraySize.invokeExact(handle);
                }
                case Duck.MAP -> fields = List.of(
                        new Field("key", child((MemorySegment) d.mapKey.invokeExact(handle))),
                        new Field("value", child((MemorySegment) d.mapValue.invokeExact(handle))));
                case Duck.STRUCT -> {
                    long n = (long) d.structCount.invokeExact(handle);
                    List<Field> out = new ArrayList<>((int) n);
                    for (long i = 0; i < n; i++) {
                        String name = d.owned((MemorySegment) d.structName.invokeExact(handle, i));
                        out.add(new Field(name, child((MemorySegment) d.structType.invokeExact(handle, i))));
                    }
                    fields = out;
                }
                default -> {
                }
            }
            return new DuckType(id, alias, width, scale, internal, dictionary, element, size, fields);
        } catch (Throwable t) {
            throw Duck.fail(t);
        }
    }

    /** A child type DuckDB handed the caller: read, then destroyed. */
    private static DuckType child(MemorySegment handle) throws Throwable {
        try {
            return read(handle);
        } finally {
            destroy(handle);
        }
    }

    /** {@code duckdb_destroy_logical_type} of {@code handle}. */
    static void destroy(MemorySegment handle) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment p = a.allocate(ADDRESS);
            p.set(ADDRESS, 0, handle);
            Duck.api().destroyLogicalType.invokeExact(p);
        }
    }

    /** DuckDB's name for the type, as its SQL writes it ({@code BIGINT}, {@code DECIMAL(18,3)}, {@code INTEGER[]},
     *  {@code STRUCT(a INTEGER)}, {@code JSON}): what a column's reported type is named. */
    public String sqlName() {
        if (alias != null && !alias.isEmpty()) {
            return alias;
        }
        return switch (id) {
            case Duck.BOOLEAN -> "BOOLEAN";
            case Duck.TINYINT -> "TINYINT";
            case Duck.SMALLINT -> "SMALLINT";
            case Duck.INTEGER -> "INTEGER";
            case Duck.BIGINT -> "BIGINT";
            case Duck.UTINYINT -> "UTINYINT";
            case Duck.USMALLINT -> "USMALLINT";
            case Duck.UINTEGER -> "UINTEGER";
            case Duck.UBIGINT -> "UBIGINT";
            case Duck.FLOAT -> "FLOAT";
            case Duck.DOUBLE -> "DOUBLE";
            case Duck.TIMESTAMP -> "TIMESTAMP";
            case Duck.DATE -> "DATE";
            case Duck.TIME -> "TIME";
            case Duck.INTERVAL_T -> "INTERVAL";
            case Duck.HUGEINT_T -> "HUGEINT";
            case Duck.UHUGEINT -> "UHUGEINT";
            case Duck.VARCHAR -> "VARCHAR";
            case Duck.BLOB -> "BLOB";
            case Duck.DECIMAL_T -> "DECIMAL(" + width + "," + scale + ")";
            case Duck.TIMESTAMP_S -> "TIMESTAMP_S";
            case Duck.TIMESTAMP_MS -> "TIMESTAMP_MS";
            case Duck.TIMESTAMP_NS -> "TIMESTAMP_NS";
            case Duck.ENUM -> "ENUM";
            case Duck.LIST -> java.util.Objects.requireNonNull(element).sqlName() + "[]";
            case Duck.ARRAY -> java.util.Objects.requireNonNull(element).sqlName() + "[" + size + "]";
            case Duck.STRUCT -> {
                // a struct whose fields have no names is DuckDB 2's TUPLE, written by its fields' types alone (a row
                // (1, 'a') is TUPLE(INTEGER, VARCHAR); measured 2.0.1, 2026-12-20)
                boolean tuple = !fields.isEmpty() && fields.stream().allMatch(f -> f.name().isEmpty());
                StringBuilder b = new StringBuilder(tuple ? "TUPLE(" : "STRUCT(");
                for (int i = 0; i < fields.size(); i++) {
                    if (i > 0) {
                        b.append(", ");
                    }
                    if (!tuple) {
                        b.append(quoted(fields.get(i).name())).append(' ');
                    }
                    b.append(fields.get(i).type().sqlName());
                }
                yield b.append(')').toString();
            }
            case Duck.MAP -> "MAP(" + fields.get(0).type().sqlName() + ", " + fields.get(1).type().sqlName() + ")";
            case Duck.UUID -> "UUID";
            case Duck.UNION -> "UNION";
            case Duck.BIT -> "BIT";
            case Duck.TIME_TZ -> "TIME WITH TIME ZONE";
            case Duck.TIMESTAMP_TZ -> "TIMESTAMP WITH TIME ZONE";
            case Duck.BIGNUM -> "BIGNUM";
            case Duck.TIME_NS -> "TIME_NS";
            case Duck.GEOMETRY -> "GEOMETRY";
            case Duck.VARIANT -> "VARIANT";
            // an all-NULL column's type since DuckDB 2 (1.5 typed it INTEGER), quoted as DuckDB writes it: NULL is a
            // keyword ("NULL"[] for a list of them, STRUCT(a "NULL") for a struct's field; measured 2.0.1, 2026-12-20)
            case Duck.SQLNULL -> "\"NULL\"";
            case Duck.TIMESTAMP_TZ_NS -> "TIMESTAMPTZ_NS";
            // no name made up for a type this binding does not know (the audit of PR #316, 2026-12-15: "TYPE35"
            // was BIGNUM's): the ids above are every one DuckDB 2.0.1 answers a column in
            default -> throw new IllegalStateException("DuckDB's type id " + id + " is not one this binding names"
                    + " (Duck's duckdb_type ids): name it in DuckType.sqlName before a column of it is read");
        };
    }

    /** A struct field's name as DuckDB writes it in a type: bare where it is a plain lower-case word, else quoted. */
    private static String quoted(String name) {
        return name.matches("[a-z_][a-z0-9_]*") ? name : "\"" + name.replace("\"", "\"\"") + "\"";
    }
}
