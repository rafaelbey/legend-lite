// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.edge;

import com.legend.compiler.element.ModelContext;
import com.legend.error.NotImplementedException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The execution-context reader's refusal of a connection's quoteIdentifiers it cannot read statically (the owner's ruling
 * 42, ASK 12; register row S1008), where legend-engine's plan text reads it: the edge's styles, since main's product door
 * refuses the plan-text facet (S309) and pure/v1's door the plan-text functions (moved here from
 * compiler.spec.ContextReadingRefusalsTest 2026-11-30, at the merge of main at 8d6bc27c5; its model the same).
 */
class ContextReadingAtTheEdgeTest {

    private static final String MODEL = """
            ###Pure
            import t::a::*;
            import t::b::*;
            Class t::Auth extends meta::pure::alloy::connections::alloy::authentication::AuthenticationStrategy {}
            Class t::P { name: String[1]; }
            Class t::S { name: String[1]; }
            function t::setupText(): String[1] { 'insert into T (ID) values (1)' }
            function t::csvText(): String[1] { 'default\\nT\\nID\\n1\\n' }
            function t::url(): String[1] { 'data:application/json,{"name":"a"}' }
            function t::rtF(): meta::core::runtime::Runtime[1] { ^meta::core::runtime::Runtime(connectionStores=^meta::core::runtime::ConnectionStore(element=t::Db, connection=^meta::external::store::relational::runtime::RelationalDatabaseConnection(type=meta::relational::runtime::DatabaseType.H2, datasourceSpecification=^meta::pure::alloy::connections::alloy::specification::LocalH2DatasourceSpecification(testDataSetupSqls=t::setupText()), authenticationStrategy=^t::Auth()))) }
            function t::rtCsvF(): meta::core::runtime::Runtime[1] { ^meta::core::runtime::Runtime(connectionStores=^meta::core::runtime::ConnectionStore(element=t::Db, connection=^meta::external::store::relational::runtime::RelationalDatabaseConnection(type=meta::relational::runtime::DatabaseType.H2, datasourceSpecification=^meta::pure::alloy::connections::alloy::specification::LocalH2DatasourceSpecification(testDataSetupCsv=t::csvText()), authenticationStrategy=^t::Auth()))) }
            function t::d0(): meta::core::runtime::Runtime[1] { t::d1() }
            function t::d1(): meta::core::runtime::Runtime[1] { t::d2() }
            function t::d2(): meta::core::runtime::Runtime[1] { t::d3() }
            function t::d3(): meta::core::runtime::Runtime[1] { ^meta::core::runtime::Runtime(connectionStores=^meta::core::runtime::ConnectionStore(element=t::Db, connection=^meta::external::store::relational::runtime::RelationalDatabaseConnection(type=meta::relational::runtime::DatabaseType.H2, datasourceSpecification=^meta::pure::alloy::connections::alloy::specification::LocalH2DatasourceSpecification(testDataSetupSqls='insert into T (ID) values (1)'), authenticationStrategy=^t::Auth()))) }
            function t::e0(): meta::core::runtime::Runtime[1] { t::e1() }
            function t::e1(): meta::core::runtime::Runtime[1] { t::e2() }
            function t::e2(): meta::core::runtime::Runtime[1] { t::e3() }
            function t::e3(): meta::core::runtime::Runtime[1] { t::e4() }
            function t::e4(): meta::core::runtime::Runtime[1] { ^meta::core::runtime::Runtime(connectionStores=^meta::core::runtime::ConnectionStore(element=t::Db, connection=^meta::external::store::relational::runtime::RelationalDatabaseConnection(type=meta::relational::runtime::DatabaseType.H2, datasourceSpecification=^meta::pure::alloy::connections::alloy::specification::LocalH2DatasourceSpecification(testDataSetupSqls='insert into T (ID) values (1)'), authenticationStrategy=^t::Auth()))) }
            function t::a::conn(x: Integer[1]): meta::core::runtime::Runtime[1] { ^meta::core::runtime::Runtime(connectionStores=^meta::core::runtime::ConnectionStore(element=t::Db, connection=^meta::external::store::relational::runtime::RelationalDatabaseConnection(type=meta::relational::runtime::DatabaseType.H2, datasourceSpecification=^meta::pure::alloy::connections::alloy::specification::LocalH2DatasourceSpecification(testDataSetupSqls='insert into T (ID) values (1)'), authenticationStrategy=^t::Auth()))) }
            function t::b::conn(x: String[1]): meta::core::runtime::Runtime[1] { ^meta::core::runtime::Runtime(connectionStores=^meta::core::runtime::ConnectionStore(element=t::Db, connection=^meta::external::store::relational::runtime::RelationalDatabaseConnection(type=meta::relational::runtime::DatabaseType.H2, datasourceSpecification=^meta::pure::alloy::connections::alloy::specification::LocalH2DatasourceSpecification(), authenticationStrategy=^t::Auth()))) }
            function t::a::only(x: Integer[1]): meta::core::runtime::Runtime[1] { ^meta::core::runtime::Runtime(connectionStores=^meta::core::runtime::ConnectionStore(element=t::Db, connection=^meta::external::store::relational::runtime::RelationalDatabaseConnection(type=meta::relational::runtime::DatabaseType.H2, datasourceSpecification=^meta::pure::alloy::connections::alloy::specification::LocalH2DatasourceSpecification(testDataSetupSqls='insert into T (ID) values (1)'), authenticationStrategy=^t::Auth()))) }
            function t::c::multi(): meta::core::runtime::Runtime[1] { conn(1) }
            function t::c::single(): meta::core::runtime::Runtime[1] { only(1) }
            ###Relational
            Database t::Db ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(20)) )
            ###Mapping
            Mapping t::M ( t::P: Relational { ~mainTable [t::Db]T name: [t::Db]T.NAME } )
            ###Connection
            RelationalDatabaseConnection t::Conn { store: t::Db; type: H2; specification: LocalH2 { }; auth: DefaultH2; }
            ###Runtime
            Runtime t::R { mappings: [t::M]; connections: [ t::Db: [ c: t::Conn ] ]; }
            """;

    private static final ModelContext CTX = com.legend.Compiler.compileModel(MODEL);

    @Test
    @DisplayName("a computed quoteIdentifiers is refused where the plan text reads it, never assumed false")
    void aComputedQuoteIdentifiersIsRefusedWhereItIsRead() {
        com.legend.TypedQuery computed = PureComparisons.asPures(com.legend.Compiler.query(CTX, "meta::pure::executionPlan::executionPlan(|t::P.all()->project([x|$x.name], ['n']), t::M, ^meta::core"
                + "::runtime::Runtime(connectionStores=^meta::core::runtime::ConnectionStore(element=t::Db, connection="
                + "^meta::external::store::relational::runtime::RelationalDatabaseConnection(type=meta::relational::run"
                + "time::DatabaseType.H2, datasourceSpecification=^meta::pure::alloy::connections::alloy::specification"
                + "::LocalH2DatasourceSpecification(), authenticationStrategy=^t::Auth(), quoteIdentifiers=today() > %2"
                + "020-01-01))), [])->meta::pure::executionPlan::toString::planToString([])"));
        assertEquals("String[1]", computed.resultType().type().typeName() + computed.resultType().multiplicity().text());
        assertTrue(assertThrows(NotImplementedException.class,
                () -> computed.executionPlan("t::R", java.util.Set.of(), PureText.UPSTREAM)).getMessage()
                .startsWith("the connection's quoteIdentifiers is not statically readable"));
        assertDoesNotThrow(() -> PureComparisons.asPures(com.legend.Compiler.query(CTX, "meta::pure::executionPlan::executionPlan(|t::P.all()->project([x|$x.name], ['n']), t::M, ^meta::core"
                + "::runtime::Runtime(connectionStores=^meta::core::runtime::ConnectionStore(element=t::Db, connection="
                + "^meta::external::store::relational::runtime::RelationalDatabaseConnection(type=meta::relational::run"
                + "time::DatabaseType.H2, datasourceSpecification=^meta::pure::alloy::connections::alloy::specification"
                + "::LocalH2DatasourceSpecification(), authenticationStrategy=^t::Auth(), quoteIdentifiers=true))), [])"
                + "->meta::pure::executionPlan::toString::planToString([])"))
                .executionPlan("t::R", java.util.Set.of(), PureText.UPSTREAM));
    }
}
