// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.tools.deps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.testing.Runfile;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

/** KERBEROS STAYS WHERE A QUERY RUNS, as the build resolves it: no form the compiler ships in reaches a person's ticket or
 *  what opens a session with it, and nothing shipped carries Apache Kerby. */
class KerberosClosureTest {

    private static List<String> closure(String property) throws IOException {
        return Files.readAllLines(Runfile.property(property)).stream().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }

    private static List<String> kerby(List<String> labels) {
        return labels.stream().filter(l -> l.matches(".*\\+(ker(b|by)_\\w+|mit_kerberos|kerberos_postgres)//.*")).toList();
    }

    /** The tests' own libraries, the login servers and the Snowflake token service among them, and that service's page. */
    private static List<String> tests(List<String> labels) {
        return labels.stream().filter(l -> l.startsWith("//testing:") || l.startsWith("//testing/")
                || l.contains("snowflake_exchange") || l.contains("snowflake-exchange")).toList();
    }

    @Test
    void noCompilerReachesIt() throws IOException {
        List<String> labels = closure("closure.compilers");
        assertTrue(labels.contains("//core:planner"), "the query is not looking: " + labels.size() + " labels");
        assertEquals(List.of(), labels.stream().filter(l -> l.equals("//core:caller") || l.equals("//core:exec")
                || l.contains("com/legend/caller/")).toList(), "the compiler reaches a person's ticket");
        assertEquals(List.of(), kerby(labels), "the compiler reaches Apache Kerby");
        assertEquals(List.of(), tests(labels), "the compiler reaches what is the tests' alone");
    }

    @Test
    void theServerReachesTheTicketAndNoKerby() throws IOException {
        List<String> labels = closure("closure.server");
        assertTrue(labels.contains("//core:caller") && labels.contains("//core:exec"),
                "the query is not looking: " + labels.size() + " labels");
        assertEquals(List.of(), kerby(labels), "the shipped server carries Apache Kerby, the tests' alone");
        assertEquals(List.of(), tests(labels), "the shipped server carries what is the tests' alone");
    }

    /** The jars' labels are the ones looked for. */
    @Test
    void theLookFindsAJarOfKerbys() {
        assertEquals(1, kerby(List.of("@@+product_jars+kerb_core//jar:jar")).size());
        assertEquals(1, kerby(List.of("@@+product_jars+kerby_asn1//jar:jar")).size());
        assertEquals(1, kerby(List.of("@@+mit_kerberos+mit_kerberos//:mit/usr/sbin/krb5kdc")).size());
        assertEquals(2, tests(List.of("//testing:snowflake_exchange", "//engine-client:snowflake_exchange_page",
                "//engine-client:doors")).size());
    }
}
