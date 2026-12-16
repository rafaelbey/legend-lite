package com.legend.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.testing.Runfile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Phase 5.1's spike (2026-12-16, never merged): a streamed result's chunks through DuckDB's own Arrow export. */
class DuckArrowTest {

    @BeforeAll
    static void load() {
        Duck.load(Runfile.property("legend.duckdb.library.rlocation"));
    }

    /** Each column's format is what the export writes; each buffer holds the values, in Arrow's layout. */
    @Test
    void aStreamedResultsChunksAreDuckDbsArrowExport() throws Exception {
        try (DuckDatabase db = DuckDatabase.memory(Map.of()); DuckConnection c = db.connect()) {
            c.run("CREATE TABLE t AS SELECT range::BIGINT AS id, 'n' || range::VARCHAR AS name,"
                    + " (range / 7)::DECIMAL(18,2) AS amount,"
                    + " TIMESTAMP '2024-01-01 00:00:00' + INTERVAL (range) SECOND AS ts,"
                    + " CASE WHEN range % 10 = 0 THEN NULL ELSE (range % 1000)::INTEGER END AS bucket,"
                    + " range % 2 = 0 AS even, range / 4.0 AS quarter, DATE '2024-01-01' + range::INTEGER AS day"
                    + " FROM range(5000)");
            try (DuckStatement s = c.prepare("SELECT id, name, amount, ts, bucket, even, quarter, day FROM t ORDER BY id");
                    DuckResult r = s.stream()) {
                assertEquals(List.of("l", "u", "d:18,2,128", "tsu:", "i", "b", "g", "tdD"), DuckArrow.formats(r));
                List<Integer> sizes = new ArrayList<>();
                long[] next = {0};
                DuckArrow.read(r, chunk -> {
                    int n = chunk.rows();
                    sizes.add(n);
                    assertEquals(8, chunk.width());
                    ByteBuffer ids = chunk.buffer(0, 1, 8L * n);
                    assertNotNull(ids);
                    // DuckDB writes a validity bitmap even where nothing is null (measured 2026-12-16): its null count
                    // says so, every bit of the rows set
                    assertEquals(0, chunk.nullCount(0));
                    ByteBuffer idValid = chunk.buffer(0, 0, (n + 7) / 8);
                    for (int i = 0; idValid != null && i < n; i++) {
                        assertTrue((idValid.get(i >>> 3) & (1 << (i & 7))) != 0);
                    }
                    ByteBuffer offsets = chunk.buffer(1, 1, 4L * (n + 1));
                    assertNotNull(offsets);
                    ByteBuffer text = chunk.buffer(1, 2, offsets.getInt(4 * n));
                    assertNotNull(text);
                    ByteBuffer buckets = chunk.buffer(4, 1, 4L * n);
                    ByteBuffer valid = chunk.buffer(4, 0, (n + 7) / 8);
                    assertNotNull(buckets);
                    assertNotNull(valid);
                    long first = next[0];
                    long nulls = 0;
                    for (long id = first; id < first + n; id++) {
                        nulls += id % 10 == 0 ? 1 : 0;
                    }
                    assertEquals(nulls, chunk.nullCount(4));
                    for (int i = 0; i < n; i++) {
                        long id = next[0]++;
                        assertEquals(id, ids.getLong(8 * i));
                        int from = offsets.getInt(4 * i);
                        byte[] name = new byte[offsets.getInt(4 * (i + 1)) - from];
                        text.get(from, name);
                        assertEquals("n" + id, new String(name, StandardCharsets.UTF_8));
                        boolean isValid = (valid.get(i >>> 3) & (1 << (i & 7))) != 0;
                        assertEquals(id % 10 != 0, isValid, "row " + id);
                        if (isValid) {
                            assertEquals(id % 1000, buckets.getInt(4 * i));
                        }
                    }
                });
                assertEquals(5000, next[0]);
                assertTrue(sizes.stream().allMatch(k -> k <= 2048), "chunks of at most a vector: " + sizes);
            }
        }
    }
}
