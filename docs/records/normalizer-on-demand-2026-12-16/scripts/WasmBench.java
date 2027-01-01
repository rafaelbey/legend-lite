package normbenchwasm;

import org.teavm.jso.JSExport;

/** RECORD (2026-12-16, docs/records/normalizer-on-demand-2026-12-16): the phases and each body check by kind, timed
 *  inside a WebAssembly module of their own (the scratch target the record's README names; run by wbench.mjs). */
public final class WasmBench {
    private WasmBench() {
    }

    static Object sink;
    static double[] acc = new double[16];
    static String[] accName = new String[16];

    static <T> T t(int slot, String n, java.util.function.Supplier<T> s) {
        long t0 = System.nanoTime();
        T v = s.get();
        acc[slot] += (System.nanoTime() - t0) / 1e6;
        accName[slot] = n;
        return v;
    }

    static com.legend.compiler.NameUniverse boot() {
        java.util.Set<String> out = new java.util.HashSet<>(com.legend.builtin.SystemMetamodel.elementFqns());
        out.addAll(com.legend.builtin.Prelude.elementFqns());
        return com.legend.compiler.NameUniverse.indexed(java.util.Collections.unmodifiableSet(out));
    }

    @JSExport
    public static String phases(String pmcd, int reps) {
        com.legend.compiler.NameUniverse boot = boot();
        int warm = reps / 2;
        java.util.Arrays.fill(acc, 0);
        for (int i = 0; i < reps; i++) {
            if (i == warm) {
                java.util.Arrays.fill(acc, 0);
            }
            var json = t(0, "Json.parse", () -> com.legend.json.Json.parse(pmcd, new com.legend.json.Json.Config(4096)));
            var records = t(1, "ModelReader.read", () -> com.legend.protocol.ModelReader.read((com.legend.json.Json.Obj) json));
            var parsed = t(2, "door Parse.model", () -> com.legend.door.Parse.model(records));
            var resolved = t(3, "NameResolver.resolveAlongside", () -> com.legend.compiler.NameResolver.resolveAlongside(parsed, boot, null));
            var adopted = t(4, "KnowledgeLayer.adopt", () -> com.legend.compiler.KnowledgeLayer.adoptAssociationQualifiedProperties(resolved, null));
            var index = t(5, "ModelBuilder.from", () -> com.legend.compiler.ModelBuilder.from(adopted));
            var norm = t(6, "ModelNormalizer.normalize (E)", () -> com.legend.normalizer.ModelNormalizer.normalize(adopted, index, null));
            sink = norm;
            sink = t(7, "Compiler.compileModel(records) A-F", () -> com.legend.Compiler.compileModel(records));
        }
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 8; k++) {
            sb.append(pad(accName[k], 40)).append(fmt(acc[k] / (reps - warm))).append(" ms/run\n");
        }
        return sb.toString();
    }

    static String fmt(double d) {
        return Long.toString(Math.round(d * 10) / 10) + "." + Long.toString(Math.round(d * 10) % 10);
    }

    static String pad(String s, int n) {
        StringBuilder b = new StringBuilder(s);
        while (b.length() < n) b.append(' ');
        return b.toString();
    }

    static String kindOf(String fqn) {
        int d = fqn.indexOf('$');
        if (d < 0) return "user";
        int e = fqn.indexOf('$', d + 1);
        return e < 0 ? fqn.substring(d + 1) : fqn.substring(d + 1, e);
    }

    @JSExport
    public static String kinds(String pmcd, int reps, String edition) {
        var records = com.legend.protocol.ModelReader.read((com.legend.json.Json.Obj) com.legend.json.Json.parse(pmcd, new com.legend.json.Json.Config(4096)));
        var ed = edition.equals("engine") ? com.legend.compiler.spec.edition.Edition.ENGINE : com.legend.compiler.spec.edition.Edition.LITE;
        java.util.Map<String, double[]> byKind = new java.util.TreeMap<>();
        java.util.Map<String, int[]> counts = new java.util.TreeMap<>();
        double ctxMs = 0;
        int warm = reps / 2;
        for (int i = 0; i < reps; i++) {
            long c0 = System.nanoTime();
            var ctx = com.legend.Compiler.compileModel(records);
            if (i >= warm) ctxMs += (System.nanoTime() - c0) / 1e6;
            var specs = new com.legend.compiler.spec.SpecCompiler(ctx, ed);
            for (String fqn : new java.util.TreeSet<>(ctx.functionFqns())) {
                if (fqn.startsWith("meta::")) continue;
                java.util.List<com.legend.compiler.element.TypedFunction> overloads;
                try {
                    overloads = ctx.findFunction(fqn);
                } catch (RuntimeException e) {
                    continue;
                }
                for (var tf : overloads) {
                    if (tf.body().isEmpty() || com.legend.compiler.spec.RelationGenerics.of(tf)) continue;
                    String k = kindOf(fqn);
                    long t0 = System.nanoTime();
                    boolean ok = true;
                    try {
                        specs.compile(tf);
                    } catch (RuntimeException e) {
                        ok = false;
                    }
                    double ms = (System.nanoTime() - t0) / 1e6;
                    if (i >= warm) {
                        byKind.computeIfAbsent(k, x -> new double[1])[0] += ms;
                    }
                    if (i == 0) {
                        int[] c = counts.computeIfAbsent(k, x -> new int[2]);
                        c[ok ? 0 : 1]++;
                    }
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("compileModel A-F ").append(fmt(ctxMs / (reps - warm))).append(" ms/run\n");
        for (var e : byKind.entrySet()) {
            int[] c = counts.get(e.getKey());
            sb.append(pad(e.getKey(), 14)).append(c[0] + " ok " + c[1] + " refused " + fmt(e.getValue()[0] / (reps - warm)) + " ms/run").append('\n');
        }
        return sb.toString();
    }

    public static void main(String[] args) {
    }
}
