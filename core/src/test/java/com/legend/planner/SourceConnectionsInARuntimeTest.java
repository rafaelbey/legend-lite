// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.database.Target;
import com.legend.error.ModelException;
import com.legend.error.NotImplementedException;
import com.legend.model.ConnectionDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A CONNECTION NO QUERY RUNS ON, IN A RUNTIME (a topic store's brokers here; a drop location and a simulated source
 * take the same path, {@code Databases.answersQueries}). A runtime may bind one beside a database: the query's target
 * is decided among the connections that answer queries ({@code Compiler.executesOn}), and a query that reads the store
 * bound to the source is refused by name ({@link CrossStoreGuard}), never sent to the other store's database (PR #339's
 * audit, 2026-12-18: it was, and answered a DuckDB table of the topic's name). A runtime of sources alone names them.
 */
class SourceConnectionsInARuntimeTest {

    private static final ModelContext CTX = Compiler.compileModel("""
            ###Relational
            Database x::DB ( Table TRADES ( ID INTEGER PRIMARY KEY, NAME VARCHAR(20) ) )
            ###Relational
            Database x::Topics ( Table TRADES ( ID INTEGER PRIMARY KEY, NAME VARCHAR(20) ) )
            ###Connection
            RelationalDatabaseConnection x::C1 { store: x::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Connection
            RelationalDatabaseConnection x::K
            {
              store: x::Topics;
              type: Kafka;
              specification: Kafka { bootstrapServers: 'k1:9092'; };
              auth: Test;
            }
            ###Runtime
            Runtime x::Beside { mappings: []; connections: [ x::DB: [ c: x::C1 ], x::Topics: [ k: x::K ] ]; }
            ###Runtime
            Runtime x::Only { mappings: []; connections: [ x::Topics: [ k: x::K ] ]; }
            ###Connection
            RelationalDatabaseConnection x::Mixed
            {
              store: x::DB;
              type: DuckDB;
              specification: Kafka { bootstrapServers: 'k1:9092'; };
              auth: Test;
            }
            ###Connection
            RelationalDatabaseConnection x::Bare { store: x::Topics; type: Kafka; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime x::WithMixed { mappings: []; connections: [ x::DB: [ c: x::Mixed ] ]; }
            ###Runtime
            Runtime x::WithBare { mappings: []; connections: [ x::DB: [ c: x::C1 ], x::Topics: [ k: x::Bare ] ]; }
            """);

    @Test
    void theTargetIsDecidedAmongTheConnectionsThatAnswerQueries() {
        Target.Declared target = assertInstanceOf(Target.Declared.class, Compiler.executesOn(CTX, "x::Beside"));
        assertEquals(CTX.findConnection("x::C1").orElseThrow().databaseType(), target.type());
        assertEquals(List.of("x::C1"), target.connections().stream().map(ConnectionDefinition::qualifiedName).toList());
        String sql = Compiler.query(CTX, "|#>{x::DB.TRADES}#->select(~[ID, NAME])").plan("x::Beside").sql();
        assertTrue(sql.contains("TRADES"), sql);
    }

    @Test
    void aQueryThatReadsTheSourcesStoreIsRefusedByName() {
        NotImplementedException refused = assertThrows(NotImplementedException.class,
                () -> Compiler.query(CTX, "|#>{x::Topics.TRADES}#->select(~[ID, NAME])").plan("x::Beside"));
        assertEquals("the query reads x::Topics, which runtime 'x::Beside' binds to connection 'x::K', a Kafka"
                + " connection: no query runs on it (its rows are queried where an ingest lands them)",
                refused.getMessage());
    }

    /** A model can write a database's type with a source's specification, and a source's type with a database's: each
     *  is refused by name where the runtime's connections are first read (PR #339's audit: the first was a raw error
     *  from the plan's copy, the second was read as a source with nothing said). */
    @Test
    void aSourcesTypeAndItsSpecificationGoTogether() {
        ModelException mixed = assertThrows(ModelException.class, () -> Compiler.executesOn(CTX, "x::WithMixed"));
        assertTrue(mixed.getMessage().contains("connection 'x::Mixed' is declared 'type: DuckDB' with a Kafka"
                + " specification: a Kafka specification is a 'type: Kafka' connection's (where an ingest's rows come"
                + " from; no query runs on it)"), mixed.getMessage());
        ModelException bare = assertThrows(ModelException.class,
                () -> Compiler.query(CTX, "|#>{x::DB.TRADES}#->select(~[ID, NAME])").plan("x::WithBare"));
        assertTrue(bare.getMessage().contains("connection 'x::Bare' is declared 'type: Kafka' with another kind's"
                + " specification: a 'type: Kafka' connection takes a Kafka specification"), bare.getMessage());
    }

    @Test
    void aRuntimeOfSourcesAloneNamesThem() {
        NotImplementedException none = assertThrows(NotImplementedException.class,
                () -> Compiler.executesOn(CTX, "x::Only"));
        assertEquals("runtime 'x::Only' binds no connection a query runs on: {x::K=Kafka} are where an ingest's rows"
                + " come from, never a query's target", none.getMessage());
    }
}
