package com.legend.exec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.duckdb.DuckChunk;
import com.legend.duckdb.DuckConnection;
import com.legend.duckdb.DuckDatabase;
import com.legend.duckdb.DuckResult;
import com.legend.duckdb.DuckStatement;
import com.legend.duckdb.DuckVector;
import com.legend.executionplan.ExecutionPlan;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The two layouts DuckDB's vectors may hold that no statement tried hands (the audit of PR #317, S4, 2026-12-15):
 * lists that stand apart in their child vector, and a null struct over a field that is not null. The whole read
 * takes neither: it reads such rows a cell at a time, as their carriers. Each is made here from a real chunk
 * rewritten in place (the vector's own memory, reached by reflection: the binding offers no write), and the read
 * must answer what the rewritten chunk says and nothing else.
 */
final class DuckDbCarriedLayoutsTest {

    /** The binding is used here beneath a session, so the library is loaded as the product's sessions load it. */
    @BeforeAll
    static void load() {
        DuckDbConnector.library();
    }

    /** A vector's memory: its values ({@code data}) or its null mask ({@code validity}). */
    private static MemorySegment memory(DuckVector v, String field) throws Exception {
        java.lang.reflect.Field f = DuckVector.class.getDeclaredField(field);
        f.setAccessible(true);
        return (MemorySegment) f.get(v);
    }

    /** {@code chunk}'s rows as the session's read fills a batch from it, one batch for the chunk. */
    private static List<List<Object>> read(DuckResult result, DuckChunk chunk, List<ExecutionPlan.Column> columns)
            throws Exception {
        DuckDbDecode.Reader reader = new DuckDbDecode.Reader(columns, columns, result.columns(),
                DuckDbConnector.INSTANCE.decoding());
        List<List<Object>> out = new ArrayList<>();
        try (var run = com.legend.base.RunScope.enter()) {
            reader.batches(chunk, chunk.size(), batch -> {
                for (int r = 0; r < batch.size(); r++) {
                    out.add(new ArrayList<>(batch.row(r)));
                }
            }, com.legend.base.RunScope.control());
        }
        return out;
    }

    @Test
    void listsThatStandApartAreReadAsTheVectorNamesThem() throws Exception {
        List<ExecutionPlan.Column> columns = List.of(JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>"));
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect();
                DuckStatement s = c.prepare("SELECT [i, i + 10] AS l FROM range(4) t(i)");
                DuckResult r = s.execute(); DuckChunk chunk = r.next()) {
            assertNotNull(chunk);
            assertEquals(4, chunk.size());
            DuckVector lists = chunk.vector(0);
            // as DuckDB hands them: one after another, read whole
            assertEquals(8, lists.listElements(0, 4));
            List<List<Object>> whole = read(r, chunk, columns);
            assertEquals(4, whole.size());
            // rows 1 and 2 trade their elements' places: the lists now stand apart
            MemorySegment data = memory(lists, "data");
            long second = data.get(ValueLayout.JAVA_LONG_UNALIGNED, 16L);
            long third = data.get(ValueLayout.JAVA_LONG_UNALIGNED, 32L);
            data.set(ValueLayout.JAVA_LONG_UNALIGNED, 16L, third);
            data.set(ValueLayout.JAVA_LONG_UNALIGNED, 32L, second);
            assertTrue(lists.listElements(0, 4) < 0, "the rewritten lists stand apart");
            assertEquals(List.of(whole.get(0), whole.get(2), whole.get(1), whole.get(3)), read(r, chunk, columns));
        }
    }

    @Test
    void aNullStructOverAFieldThatIsNotNullIsReadNull() throws Exception {
        List<ExecutionPlan.Column> columns = List.of(
                JdbcDecodeCases.opt("s", "t::P", "STRUCT<name VARCHAR, age BIGINT>"));
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect();
                DuckStatement s = c.prepare("SELECT CASE WHEN i = 3 THEN NULL ELSE {'name': 'name-' || i, 'age': i}"
                        + " END AS s FROM range(4) t(i)");
                DuckResult r = s.execute(); DuckChunk chunk = r.next()) {
            assertNotNull(chunk);
            assertEquals(4, chunk.size());
            DuckVector struct = chunk.vector(0);
            // as DuckDB hands it: the null struct's fields are null, read whole
            assertFalse(struct.valid(3));
            assertFalse(struct.structChild(0).valid(3));
            List<List<Object>> whole = read(r, chunk, columns);
            assertEquals(4, whole.size());
            assertNotNull(whole.get(1).get(0));
            assertNull(whole.get(3).get(0));
            // row 1's struct is made null, its fields left as they stand
            MemorySegment validity = memory(struct, "validity");
            validity.set(ValueLayout.JAVA_LONG_UNALIGNED, 0L,
                    validity.get(ValueLayout.JAVA_LONG_UNALIGNED, 0L) & ~(1L << 1));
            assertFalse(struct.valid(1));
            assertTrue(struct.structChild(0).valid(1), "the null struct's field is not null");
            List<List<Object>> carried = read(r, chunk, columns);
            assertEquals(whole.get(0), carried.get(0));
            assertNull(carried.get(1).get(0));
            assertEquals(whole.get(2), carried.get(2));
            assertNull(carried.get(3).get(0));
        }
    }
}
