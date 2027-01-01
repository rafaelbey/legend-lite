package com.legend.integration;

import com.legend.Compiler;
import com.legend.executionplan.ExecutionPlan;
import org.junit.jupiter.api.Test;

import java.util.Locale;

/** SPIKE (2026-12-21, not for main): which spike queries lite plans for a target, without a server: each spike's
 *  queries compiled for Deephaven (its table operations) and for ClickHouse (SQL), each answered PLANNED with its
 *  size or REFUSED with lite's own first line. It reports; it asserts nothing. */
class PricingSpikeTargetsTest {

    static final String DEEPHAVEN = "type: Deephaven;\n  specification: Deephaven { host: 'localhost'; port: 10000;"
            + " useTls: false; };\n  auth: PreSharedKey { keyVaultReference: 'deephaven.psk'; };";
    static final String CLICKHOUSE = "type: ClickHouse;\n  specification: Static { name: 'default'; host: '127.0.0.1';"
            + " port: 8123; };\n  auth: Test;";

    static String runtime(String store, String body) {
        return store + """
                ###Connection
                RelationalDatabaseConnection e::Conn
                {
                  store: e::DB;
                  %s
                }
                ###Runtime
                Runtime e::RT { mappings: [ ]; connections: [ e::DB: [ c: e::Conn ] ]; }
                """.formatted(body);
    }

    static String field(Class<?> c, String name) throws Exception {
        java.lang.reflect.Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return (String) f.get(null);
    }

    static void probe(String target, String label, String model, java.util.concurrent.Callable<String> query) {
        String what;
        try {
            com.legend.compiler.element.ModelContext ctx = Compiler.compileModel(model);
            ExecutionPlan plan = Compiler.query(ctx, query.call()).executionPlan("e::RT");
            what = "PLANNED, " + plan.answerSql().statement().length() + " chars";
        } catch (Throwable t) {
            String m = String.valueOf(t.getMessage());
            what = "REFUSED: " + t.getClass().getSimpleName() + ": " + m.lines().findFirst().orElse("").strip();
        }
        System.out.printf(Locale.ROOT, "SPIKE TARGET %s %-32s %s%n", target, label, what);
    }

    @Test
    void spike() throws Exception {
        String lrKnots = PricingSpikeLrTest.firstKnots;
        String treeStore = field(PricingSpikeTreeTest.class, "STORE");
        String hwStore = field(PricingSpikeHwTest.class, "STORE");
        String mcModel = field(PricingSpikeMcTest.class, "MODEL");
        String only = System.getenv("SPIKE_TARGETS");
        for (String[] t : new String[][] {{"Deephaven", DEEPHAVEN}, {"ClickHouse", CLICKHOUSE}}) {
            if (only != null && !only.contains(t[0])) {
                continue;
            }
            String target = t[0];
            String body = t[1];
            probe(target, "1A tree, CRR 100 steps", runtime(treeStore, body), () -> PricingSpikeTreeTest.crr(100, false));
            probe(target, "1B tree, Hull-White 60 steps", runtime(hwStore, body), () -> PricingSpikeHwTest.hwFast(60));
            probe(target, "2 Monte Carlo, European", runtime(mcModel, body), () -> PricingSpikeMcTest.european(1000, true));
            probe(target, "2 Monte Carlo, Asian", runtime(mcModel, body), () -> PricingSpikeMcTest.asian(1000, true));
            PricingSpikeLrTest.firstKnots = lrKnots;
            String lr = runtime(PricingSpikeLrTest.STORE, body);
            probe(target, "3 linear rates, coupons", lr, PricingSpikeLrTest::couponsQuery);
            probe(target, "3 linear rates, NPVs", lr, PricingSpikeLrTest::npvQuery);
            probe(target, "3 risk, scenarios", lr, PricingSpikeLrTest::riskQuery);
            probe(target, "3 risk, exact deltas", lr, PricingSpikeLrTest::deltaQuery);
            String opt = PricingSpikeOptTest.model(body);
            probe(target, "4 options, FX", opt, PricingSpikeOptTest::npvQuery);
            probe(target, "4 options, caplets", opt, PricingSpikeOptTest::capletQuery);
            probe(target, "4 options, swaptions", opt, PricingSpikeOptTest::swaptionQuery);
            PricingSpikeLrTest.firstKnots = PricingSpikeCurveTest.FIRST_KNOTS;
            String curve = PricingSpikeCurveTest.model(body);
            probe(target, "5 curves, bootstrap", curve, PricingSpikeCurveTest::bootQuery);
            probe(target, "5 curves, quote deltas", curve, PricingSpikeCurveTest::qdeltaQuery);
            PricingSpikeLrTest.firstKnots = lrKnots;
        }
    }
}
