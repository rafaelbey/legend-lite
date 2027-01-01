package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * A set lite cannot write has no rows, so what its mapping declares of them, its key, is no answer about the rows of
 * another set of its class, though it is written before that one.
 */
class SetWithoutRowsTest {

    private static final String MODEL = """
            Class w::Person { name: String[1]; }
            ###Relational
            Database w::DB ( Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(200)) )
            ###Connection
            RelationalDatabaseConnection w::Conn { store: w::DB; type: DuckDB;
              specification: DuckDB { path: ''; }; auth: Test; }
            ###Runtime
            Runtime w::RT { mappings: [w::M]; connections: [w::DB: [c: w::Conn]]; }
            ###Mapping
            Mapping w::M
            (
              w::Person[q]: Relational { ~distinct ~primaryKey ([w::DB] PERSON.NAME) ~mainTable [w::DB] PERSON }
              *w::Person[p]: Relational { ~mainTable [w::DB] PERSON name: [w::DB] PERSON.NAME }
            )
            """;

    @Test
    void theKeyOfAReferenceIsTheRowsOwn() {
        assertEquals(List.of(), Compiler.compileErrors(MODEL), "a set lite cannot write is no mistake of the model's");
        String sql = Compiler.query(Compiler.compileModel(MODEL), "|w::Person.all()->graphFetch(#{w::Person{name}}#)"
                + "->serialize(#{w::Person{name}}#, meta::pure::graphFetch::execution::alloyConfig("
                + "false, false, false, false, true))->from(w::M, w::RT)").plan("w::RT").toString();
        assertTrue(Pattern.compile("pk\\$_0\\W+CAST\\(t0\\.ID ").matcher(sql).find(), sql);
    }
}
