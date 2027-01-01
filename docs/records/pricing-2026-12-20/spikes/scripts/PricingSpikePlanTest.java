package com.legend.integration;

import com.legend.Compiler;
import com.legend.executionplan.ExecutionPlan;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Plans each Pure query in the folder SPIKE_PURE (name.pure, its first line naming the spike whose tables it reads) and
 *  writes lite's SQL beside it (name.sql), or why lite refused it (name.err). Runs nothing on a database. */
class PricingSpikePlanTest {
    private static String withRuntime(String store, TestBackend b) {
        return store + """
                ###Connection
                RelationalDatabaseConnection e::Conn
                {
                  store: e::DB;
                  %s
                }
                ###Runtime
                Runtime e::RT { mappings: [ ]; connections: [ e::DB: [ c: e::Conn ] ]; }
                """.formatted(b.connectionBody());
    }

    @Test
    void plan() throws Exception {
        TestBackend b = TestBackends.platform();
        Path dir = Path.of(System.getenv("SPIKE_PURE"));
        List<Path> files;
        try (var s = Files.list(dir)) {
            files = s.filter(p -> p.toString().endsWith(".pure")).sorted().toList();
        }
        for (Path p : files) {
            String text = Files.readString(p);
            String head = text.lines().findFirst().orElseThrow();
            String store = head.contains("trees") ? PricingSpikeHwTest.STORE : head.contains("paths") ? PricingSpikeMcTest.MODEL
                    : head.contains("rates") ? PricingSpikeLrTest.STORE : head.contains("options") ? PricingSpikeOptTest.store() : null;
            String base = p.toString().replace(".pure", "");
            Files.deleteIfExists(Path.of(base + ".err"));
            long t0 = System.nanoTime();
            try {
                ExecutionPlan plan = Compiler.query(Compiler.compileModel(withRuntime(store, b)),
                        text.substring(head.length()).replace("@CALENDARS@", PricingSpikeLrTest.libCal())
                                .replace("@CURVES@", PricingSpikeLrTest.libCurve())).executionPlan("e::RT");
                Files.writeString(Path.of(base + ".sql"), plan.answerSql().statement());
                System.out.printf("PLAN %s: %d characters of SQL in %d ms%n", p.getFileName(), plan.answerSql().statement().length(),
                        (System.nanoTime() - t0) / 1000000);
            } catch (Throwable t) {
                Files.writeString(Path.of(base + ".err"), String.valueOf(t));
                System.out.println("PLAN " + p.getFileName() + ": REFUSED: " + String.valueOf(t).lines().limit(3).toList());
            }
        }
    }
}
