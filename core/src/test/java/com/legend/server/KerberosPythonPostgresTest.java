// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.testing.EmbeddedKerberosPostgres;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PYTHON THROUGH LITE'S SERVER, SIGNED IN BY KERBEROS (docs/designs/2026-12-26-query-from-anywhere.md, step 4): a company's
 * login server, its Postgres and lite's server, and Python's own tests of it (python/tests/test_server_kerberos.py) run at
 * the machine of a person who signed in with {@code kinit}.
 */
class KerberosPythonPostgresTest {

    @Test
    void asThePeopleWhoAsk() throws Exception {
        Path tmp = Path.of(System.getenv("TEST_TMPDIR"));
        try (EmbeddedKerberosPostgres realm = new EmbeddedKerberosPostgres(tmp)) {
            realm.change("CREATE ROLE alice LOGIN", "CREATE ROLE bob LOGIN");
            Served.Carried lite = Served.on(LegendHttpServer.LITE, LegendHttpServer.NO_SOURCES,
                    Transport.Listen.DEFAULT_STALL, Transport.Listen.DEFAULT_KEEP_ALIVE,
                    new Transport.Limits(4, 4, 64L << 20, Duration.ofSeconds(1), Duration.ofMinutes(1)),
                    LegendHttpServer.BUSY_WAIT, realm.keytab());
            lite.server().start();
            try {
                Map<String, String> person = new HashMap<>(realm.atTheirMachine("alice"));
                person.put("BOBS_TICKETS", realm.atTheirMachine("bob").get("KRB5CCNAME"));
                person.put("LITE_ADDRESS", "http://localhost:" + lite.transport().port());
                person.put("LITE_POSTGRES_PORT", String.valueOf(realm.port()));
                person.put("RUNFILES_DIR", System.getenv("TEST_SRCDIR"));
                person.put("NO_PROXY", "localhost,127.0.0.1");
                Path said = tmp.resolve("python.log");
                ProcessBuilder b = new ProcessBuilder(Runfile.property("python.program").toString(), "test_server_kerberos")
                        .redirectErrorStream(true).redirectOutput(said.toFile());
                b.environment().putAll(person);
                // this test's own list of its runfiles, which another program's library would read before that folder
                b.environment().keySet().removeAll(java.util.Set.of("RUNFILES_MANIFEST_FILE", "RUNFILES_MANIFEST_ONLY"));
                Process python = b.start();
                boolean ended = python.waitFor(4, TimeUnit.MINUTES);
                python.destroyForcibly();
                assertTrue(ended && python.exitValue() == 0, () -> read(said));
            } finally {
                lite.server().stop();
            }
            assertEquals(0, realm.sessions());
        }
    }

    private static String read(Path log) {
        try {
            return Files.readString(log);
        } catch (java.io.IOException e) {
            return e.toString();
        }
    }
}
