package com.legend.tools.deps;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.testing.Runfile;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * DUCKDB'S BINDING STANDS ON //base ALONE (the serving path's step 8, 8c, PR #276). {@code //duckdb} is DuckDB's C API
 * through java.lang.foreign, the one binding the warehouse's server and core's DuckDB sessions both call: it reaches
 * neither of them, and no DuckDB jar (its native library is loaded from a path, {@code //duckdb:library}). The closure
 * is Bazel's own answer (a genquery in this package, NullAway subtracted as for the framer's).
 */
class DuckBindingClosureTest {

    @Test
    void theBindingStandsOnBaseAlone() throws IOException {
        List<String> deps = Files.readAllLines(Runfile.property("closure.duckdb_closure")).stream()
                .filter(l -> !l.isBlank()).sorted().toList();
        assertEquals(List.of("//base:base", "//duckdb:duckdb"), deps,
                "DuckDB's binding reaches a library beyond //base: the warehouse's server and core both stand on it");
    }
}
