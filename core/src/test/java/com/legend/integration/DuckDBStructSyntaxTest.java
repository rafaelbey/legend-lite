package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class DuckDBStructSyntaxTest {
    
    @Test
    void testJsonStyleStruct() throws Exception {
        try (Sessions.Session conn = TestBackends.bare(DatabaseType.DuckDB); Fixture stmt = Fixture.on(conn)) {

            // Test JSON-style: {'key': 'value'} (the struct's fields read by their names: a session's raw grid
            // names no Pure type for a STRUCT column; until 2026-12-15 the driver's java.sql.Struct was read)
            Fixture.Read rs = stmt.read(
                "SELECT details.name, details.age FROM (VALUES ({'name': 'Alice', 'age': 30})) AS t(details)"
            );
            assertTrue(rs.next());
            assertEquals(java.util.List.of("Alice", 30L), java.util.List.of(rs.text(1), rs.integer(2)));
        }
    }
    
    @Test
    void testSimpleValuesWithColumns() throws Exception {
        try (Sessions.Session conn = TestBackends.bare(DatabaseType.DuckDB); Fixture stmt = Fixture.on(conn)) {

            // Test simple VALUES with named columns
            Fixture.Read rs = stmt.read(
                "SELECT * FROM (VALUES ('Alice', 30), ('Bob', 25)) AS t(name, age)"
            );
            assertTrue(rs.next());
            assertEquals("Alice", rs.text("name"));
            assertEquals(30, rs.integer("age"));
        }
    }
}
