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

    static long walk(com.legend.json.JsonCursor c) {
        long n = 0;
        switch (c.kind()) {
            case com.legend.json.JsonCursor.OBJECT -> {
                c.enterObject();
                for (String k; (k = c.nextKey()) != null; ) {
                    n += k.length();
                    n += walk(c);
                }
            }
            case com.legend.json.JsonCursor.ARRAY -> {
                c.enterArray();
                while (c.nextItem()) n += walk(c);
            }
            case com.legend.json.JsonCursor.STRING -> n += c.string().length();
            case com.legend.json.JsonCursor.NUMBER -> n += c.number().longValue();
            case com.legend.json.JsonCursor.TRUE, com.legend.json.JsonCursor.FALSE -> n += c.bool() ? 1 : 0;
            default -> c.nul();
        }
        return n;
    }

    static int sumCharAt(String s) {
        int n = 0;
        int len = s.length();
        for (int k = 0; k < len; k++) n += s.charAt(k);
        return n;
    }

    static int sumArray(char[] a) {
        int n = 0;
        for (int k = 0; k < a.length; k++) n += a[k];
        return n;
    }

    /** a field-held position, as the parser's loops read it */
    static final class Pos {
        final String src;
        final int end;
        int pos;
        Pos(String src) { this.src = src; this.end = src.length(); }
        int sum() {
            int n = 0;
            while (pos < end) { n += src.charAt(pos); pos++; }
            return n;
        }
    }

    /** loops over the PMCD's characters: String.charAt with the length hoisted, a char[] copy then its loop, the copy
     *  alone, and a field-held position as the parser has it */
    @JSExport
    public static String chars(String pmcd, int reps) {
        int warm = reps / 2;
        double[] a = new double[5];
        for (int i = 0; i < reps; i++) {
            if (i == warm) java.util.Arrays.fill(a, 0);
            long t0 = System.nanoTime();
            sink = sumCharAt(pmcd);
            long t1 = System.nanoTime();
            char[] arr = pmcd.toCharArray();
            long t2 = System.nanoTime();
            sink = sumArray(arr);
            long t3 = System.nanoTime();
            sink = new Pos(pmcd).sum();
            long t4 = System.nanoTime();
            char[] bulk = new char[pmcd.length()];
            pmcd.getChars(0, pmcd.length(), bulk, 0);
            long t5 = System.nanoTime();
            a[0] += (t1 - t0) / 1e6; a[1] += (t2 - t1) / 1e6; a[2] += (t3 - t2) / 1e6; a[3] += (t4 - t3) / 1e6;
            a[4] += (t5 - t4) / 1e6;
            sink = bulk;
        }
        int m = reps - warm;
        return "charAt loop (length hoisted, int) " + fmt(a[0] / m) + " ms; toCharArray " + fmt(a[1] / m)
                + " ms; char[] loop " + fmt(a[2] / m) + " ms; field-held position loop " + fmt(a[3] / m)
                + " ms; new char[] + getChars " + fmt(a[4] / m) + " ms";
    }

    /** the declaration and implementation tables a model builds at its first typed call, timed after its compile */
    @JSExport
    public static String tables(String pmcd, int reps) {
        var records = com.legend.protocol.ModelReader.read(pmcd);
        int warm = reps / 2;
        double d = 0, im = 0;
        for (int i = 0; i < reps; i++) {
            var ctx = com.legend.Compiler.compileModel(records);
            long t0 = System.nanoTime();
            sink = ctx.declarations();
            long t1 = System.nanoTime();
            sink = ctx.implementations();
            long t2 = System.nanoTime();
            if (i >= warm) { d += (t1 - t0) / 1e6; im += (t2 - t1) / 1e6; }
        }
        int m = reps - warm;
        return "declarations " + fmt(d / m) + " ms, implementations " + fmt(im / m) + " ms";
    }

    /** the JSON read in layers: a bare scan, every key and string read, the records, and a plain charAt loop */
    @JSExport
    public static String scan(String pmcd, int reps) {
        com.legend.json.Json.Config cfg = new com.legend.json.Json.Config(4096);
        int warm = reps / 2;
        double[] a = new double[4];
        for (int i = 0; i < reps; i++) {
            if (i == warm) java.util.Arrays.fill(a, 0);
            long t0 = System.nanoTime();
            com.legend.json.JsonCursor c = com.legend.json.JsonCursor.of(pmcd, cfg);
            c.skip();
            long t1 = System.nanoTime();
            sink = walk(com.legend.json.JsonCursor.of(pmcd, cfg));
            long t2 = System.nanoTime();
            sink = com.legend.protocol.ModelReader.read(pmcd);
            long t3 = System.nanoTime();
            long n = 0;
            for (int k = 0; k < pmcd.length(); k++) n += pmcd.charAt(k);
            sink = n;
            long t4 = System.nanoTime();
            a[0] += (t1 - t0) / 1e6; a[1] += (t2 - t1) / 1e6; a[2] += (t3 - t2) / 1e6; a[3] += (t4 - t3) / 1e6;
        }
        int m = reps - warm;
        return "skip (scan only) " + fmt(a[0] / m) + " ms; walk (keys and strings read) " + fmt(a[1] / m)
                + " ms; ModelReader.read " + fmt(a[2] / m) + " ms; charAt loop " + fmt(a[3] / m) + " ms";
    }

    /** SCRATCH (2026-12-20, the bound-model spike): today's middle and the binder, each iteration on the same input;
     *  the warm half's mean. Phase F and the gate by subtraction: compileModel(records) less the door through E. */
    @JSExport
    public static String bindspike(String pmcd, int reps) {
        com.legend.compiler.NameUniverse boot = boot();
        int warm = reps / 2;
        double[] a = new double[12];
        String[] nm = {"today: door Parse.model", "today: NameResolver", "today: KnowledgeLayer.adopt",
                "today: ModelBuilder.from (index)", "today: E (ModelNormalizer.normalize)",
                "today: compileModel(records) door..F whole", "bind: declare (ids)",
                "bind: classes (supers, types, ends, members, signatures)", "bind: stores (scopes, columns; joins/views/filters)",
                "bind: mappings (sets, properties, columns, joins)"};
        for (int i = 0; i < reps; i++) {
            if (i == warm) {
                java.util.Arrays.fill(a, 0);
            }
            var records = com.legend.protocol.ModelReader.read(pmcd);
            long t0 = System.nanoTime();
            var parsed = com.legend.door.Parse.model(records);
            long t1 = System.nanoTime();
            var resolved = com.legend.compiler.NameResolver.resolveAlongside(parsed, boot, null);
            long t2 = System.nanoTime();
            var adopted = com.legend.compiler.KnowledgeLayer.adoptAssociationQualifiedProperties(resolved, null);
            long t3 = System.nanoTime();
            var index = com.legend.compiler.ModelBuilder.from(adopted);
            long t4 = System.nanoTime();
            sink = com.legend.normalizer.ModelNormalizer.normalize(adopted, index, null);
            long t5 = System.nanoTime();
            sink = com.legend.Compiler.compileModel(records);
            long t6 = System.nanoTime();
            var parsed2 = com.legend.door.Parse.model(records);
            java.util.List<com.legend.model.PackageableElement> els = parsed2.elements();
            Bind b = new Bind();
            long u0 = System.nanoTime();
            b.declare(els);
            long u1 = System.nanoTime();
            b.bindClasses();
            b.buildNatives();
            b.bindSignatures(els);
            long u2 = System.nanoTime();
            b.bindStores();
            long u3 = System.nanoTime();
            b.bindMappings();
            long u4 = System.nanoTime();
            sink = b;
            a[0] += (t1 - t0) / 1e6; a[1] += (t2 - t1) / 1e6; a[2] += (t3 - t2) / 1e6; a[3] += (t4 - t3) / 1e6;
            a[4] += (t5 - t4) / 1e6; a[5] += (t6 - t5) / 1e6; a[6] += (u1 - u0) / 1e6; a[7] += (u2 - u1) / 1e6;
            a[8] += (u3 - u2) / 1e6; a[9] += (u4 - u3) / 1e6;
        }
        int m = reps - warm;
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 10; k++) {
            sb.append(pad(nm[k], 58)).append(fmt(a[k] / m)).append(" ms\n");
        }
        double nrToE = (a[1] + a[2] + a[3] + a[4]) / m;
        double fGate = (a[5] - a[0] - a[1] - a[2] - a[3] - a[4]) / m;
        double bind = (a[6] + a[7] + a[8] + a[9]) / m;
        sb.append(pad("today: F and the gate (whole - door..E)", 58)).append(fmt(fGate)).append(" ms\n");
        sb.append(pad("today: NR + adopt + index + E", 58)).append(fmt(nrToE)).append(" ms\n");
        sb.append(pad("today: after the door to F (whole - door)", 58)).append(fmt((a[5] - a[0]) / m)).append(" ms\n");
        sb.append(pad("bind: all four steps", 58)).append(fmt(bind)).append(" ms\n");
        return sb.toString();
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
            sink = t(0, "(Json.parse, not on the route)", () -> com.legend.json.Json.parse(pmcd, new com.legend.json.Json.Config(4096)));
            var records = t(1, "ModelReader.read(text) cursor", () -> com.legend.protocol.ModelReader.read(pmcd));
            var parsed = t(2, "door Parse.model", () -> com.legend.door.Parse.model(records));
            var resolved = t(3, "NameResolver.resolveAlongside", () -> com.legend.compiler.NameResolver.resolveAlongside(parsed, boot, null));
            var adopted = t(4, "KnowledgeLayer.adopt", () -> com.legend.compiler.KnowledgeLayer.adoptAssociationQualifiedProperties(resolved, null));
            var index = t(5, "ModelBuilder.from", () -> com.legend.compiler.ModelBuilder.from(adopted));
            var norm = t(6, "ModelNormalizer.normalize (E)", () -> com.legend.normalizer.ModelNormalizer.normalize(adopted, index, null));
            sink = norm;
            sink = t(7, "Compiler.compileModel(records) A-F", () -> com.legend.Compiler.compileModel(records));
            sink = t(8, "compileFailures(records, ENGINE)", () -> com.legend.Compiler.compileFailures(records, com.legend.compiler.spec.edition.Edition.ENGINE));
        }
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 9; k++) {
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
