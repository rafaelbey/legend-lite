package bindspike;

import com.legend.compiler.KnowledgeLayer;
import com.legend.compiler.ModelBuilder;
import com.legend.model.ParsedModel;
import com.legend.protocol.TypeExpression;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * SCRATCH, never committed (2026-12-20): times the bound-model binder against today's middle on the same model.
 * {@code bind <pmcd> <warm> <runs>}, {@code today <pmcd> <warm> <runs>}, {@code verify <pmcd>}.
 */
public final class BindSpike {
    static final com.sun.management.ThreadMXBean MX =
            (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
    static Object sink;

    static final String[] NAMES = new String[16];
    static double[][] ms;
    static double[][] mb;
    static int run;

    interface Step<T> {
        T get() throws Exception;
    }

    static <T> T t(int slot, String name, Step<T> s) throws Exception {
        NAMES[slot] = name;
        long b0 = MX.getCurrentThreadAllocatedBytes();
        long t0 = System.nanoTime();
        T v = s.get();
        long t1 = System.nanoTime();
        long b1 = MX.getCurrentThreadAllocatedBytes();
        if (run >= 0) {
            ms[slot][run] = (t1 - t0) / 1e6;
            mb[slot][run] = (b1 - b0) / 1e6;
        }
        return v;
    }

    static double median(double[] a) {
        double[] c = a.clone();
        Arrays.sort(c);
        return c.length % 2 == 1 ? c[c.length / 2] : (c[c.length / 2 - 1] + c[c.length / 2]) / 2;
    }

    static com.legend.compiler.NameUniverse boot() {
        java.util.Set<String> out = new java.util.HashSet<>(com.legend.builtin.SystemMetamodel.elementFqns());
        out.addAll(com.legend.builtin.Prelude.elementFqns());
        return com.legend.compiler.NameUniverse.indexed(java.util.Collections.unmodifiableSet(out));
    }

    public static void main(String[] a) throws Exception {
        String mode = a[0];
        String pmcd = Files.readString(Path.of(a[1]), StandardCharsets.UTF_8);
        if (mode.equals("verify")) {
            verify(pmcd);
            return;
        }
        int warm = Integer.parseInt(a[2]);
        int runs = Integer.parseInt(a[3]);
        ms = new double[16][runs];
        mb = new double[16][runs];
        com.legend.compiler.NameUniverse boot = boot();
        // reflection into the normalizer's package-private steps, for today's E split
        Class<?> lv = Class.forName("com.legend.normalizer.LiftedViews");
        var lvNew = lv.getDeclaredConstructor(ParsedModel.class, ModelBuilder.class);
        lvNew.setAccessible(true);
        var liftAll = lv.getDeclaredMethod("liftAll", java.util.Map.class);
        liftAll.setAccessible(true);
        var stores = Class.forName("com.legend.normalizer.StoreSubstitutionRewrite")
                .getDeclaredMethod("resolveAllStores", java.util.List.class, ModelBuilder.class);
        stores.setAccessible(true);
        var prePass = Class.forName("com.legend.normalizer.MappingPrePass")
                .getDeclaredMethod("run", ParsedModel.class, ModelBuilder.class, java.util.Map.class, lv);
        prePass.setAccessible(true);
        int top = 0;
        for (int i = -warm; i < runs; i++) {
            run = i;
            var records = com.legend.protocol.ModelReader.read(pmcd);
            if (mode.equals("bind")) {
                ParsedModel parsed = com.legend.door.Parse.model(records);
                Bind b = new Bind();
                java.util.List<com.legend.model.PackageableElement> els = parsed.elements();
                t(0, "bind: declare (ids)", () -> {
                    b.declare(els);
                    return b;
                });
                t(1, "bind: classes (supers, types, ends, members, signatures)", () -> {
                    b.bindClasses();
                    b.buildNatives();
                    b.bindSignatures(els);
                    return b;
                });
                t(2, "bind: stores (scopes, columns; joins/views/filters)", () -> {
                    b.bindStores();
                    return b;
                });
                t(3, "bind: mappings (sets, properties, columns, joins)", () -> {
                    b.bindMappings();
                    return b;
                });
                sink = b;
                top = 4;
            } else {
                var parsed = t(0, "today: door Parse.model", () -> com.legend.door.Parse.model(records));
                var resolved = t(1, "today: NameResolver", () ->
                        com.legend.compiler.NameResolver.resolveAlongside(parsed, boot, null));
                var adopted = t(2, "today: KnowledgeLayer.adopt", () ->
                        KnowledgeLayer.adoptAssociationQualifiedProperties(resolved, null));
                var index = t(3, "today: ModelBuilder.from (index)", () -> ModelBuilder.from(adopted));
                sink = t(4, "today: E whole (ModelNormalizer.normalize)", () ->
                        com.legend.normalizer.ModelNormalizer.normalize(adopted, index, null));
                // E split, on a fresh chain (its memos cold, as in E whole)
                var resolved2 = com.legend.compiler.NameResolver.resolveAlongside(parsed, boot, null);
                var adopted2 = KnowledgeLayer.adoptAssociationQualifiedProperties(resolved2, null);
                var index2 = ModelBuilder.from(adopted2);
                Object views = t(5, "today: E.views (LiftedViews)", () -> {
                    Object v = lvNew.newInstance(adopted2, index2);
                    liftAll.invoke(v, (Object) null);
                    return v;
                });
                java.util.List<com.legend.model.LegacyMappingDefinition> mds = new java.util.ArrayList<>();
                for (var el : adopted2.elements()) {
                    if (el instanceof com.legend.model.LegacyMappingDefinition md) {
                        mds.add(md);
                    }
                }
                sink = t(6, "today: E.stores (resolveAllStores)", () -> stores.invoke(null, mds, index2));
                sink = t(7, "today: E.prepass (MappingPrePass.run)", () -> prePass.invoke(null, adopted2, index2, null, views));
                sink = t(8, "today: compileModel(records) door..F whole", () -> com.legend.Compiler.compileModel(records));
                top = 9;
            }
        }
        System.out.printf("%s: %d warm-up runs, median of %d%n", mode, warm, runs);
        double sumMs = 0;
        double sumMb = 0;
        for (int k = 0; k < top; k++) {
            double m = median(ms[k]);
            double b = median(mb[k]);
            System.out.printf("  %-52s %8.2f ms %8.2f MB%n", NAMES[k], m, b);
            if (mode.equals("bind")) {
                sumMs += m;
                sumMb += b;
            }
        }
        if (mode.equals("bind")) {
            System.out.printf("  %-52s %8.2f ms %8.2f MB%n", "bind: all four steps (sum of medians)", sumMs, sumMb);
        } else {
            double e = median(ms[4]), door = median(ms[0]), nr = median(ms[1]), ad = median(ms[2]), ix = median(ms[3]),
                    whole = median(ms[8]);
            System.out.printf("  %-52s %8.2f ms%n", "today: E rest (whole - views - stores - prepass)",
                    e - median(ms[5]) - median(ms[6]) - median(ms[7]));
            System.out.printf("  %-52s %8.2f ms%n", "today: F and the gate (whole - door..E)", whole - door - nr - ad - ix - e);
            System.out.printf("  %-52s %8.2f ms %8.2f MB%n", "today: NR + adopt + index + E (sum of medians)",
                    nr + ad + ix + e, median(mb[1]) + median(mb[2]) + median(mb[3]) + median(mb[4]));
            System.out.printf("  %-52s %8.2f ms %8.2f MB%n", "today: after the door to F (whole - door)", whole - door,
                    median(mb[8]) - median(mb[0]));
        }
    }

    static void verify(String pmcd) {
        var records = com.legend.protocol.ModelReader.read(pmcd);
        ParsedModel parsed = com.legend.door.Parse.model(records);
        var resolved = com.legend.compiler.NameResolver.resolveAlongside(parsed, boot(), null);
        var adopted = KnowledgeLayer.adoptAssociationQualifiedProperties(resolved, null);
        ModelBuilder index = ModelBuilder.from(adopted);
        KnowledgeLayer kl = index.knowledge();
        Bind b = new Bind();
        java.util.TreeMap<String, int[]> mism = new java.util.TreeMap<>();
        java.util.List<String> examples = new java.util.ArrayList<>();
        int[] checked = new int[2];
        b.check = new Bind.Check() {
            @Override
            public void property(int owner, String property, Bind.Member bound) {
                checked[0]++;
                var cd = kl.classDef(b.fqn[owner]).orElse(null);
                TypeExpression today = kl.propertyType(cd, property);
                compare("mapping line's property", today, bound, b.fqn[owner] + "." + property);
            }

            @Override
            public void column(String db, String table, String column, com.legend.model.DatabaseDefinition.ColumnDefinition bound) {
                checked[1]++;
                var today = kl.column(db, table, column);
                if (today.isPresent() != (bound != null)) {
                    bump("column found or not", db + " " + table + "." + column + " today " + today.isPresent());
                } else if (bound != null && !today.get().equals(bound)) {
                    bump("column differs", db + " " + table + "." + column);
                }
            }

            void compare(String what, TypeExpression today, Bind.Member bound, String where) {
                if ((today == null) != (bound == null)) {
                    bump(what + ": found or not", where + " today " + today + " bound " + (bound == null ? null : bound.written));
                } else if (today != null) {
                    if (!java.util.Objects.equals(Bind.canonical(Bind.raw(today)), Bind.canonical(Bind.raw(bound.written)))) {
                        bump(what + ": type name differs", where + " today " + today + " bound " + bound.written);
                    }
                }
            }

            void bump(String k, String ex) {
                mism.computeIfAbsent(k, x -> new int[1])[0]++;
                if (examples.size() < 12) {
                    examples.add(k + ": " + ex);
                }
            }
        };
        b.bindAll(parsed.elements());
        // every member of every class's table against today's walk
        int memberChecks = 0;
        for (int c = 0; c < b.n; c++) {
            if (b.kind[c] != Bind.K_CLASS || b.members[c] == null) {
                continue;
            }
            var cd = kl.classDef(b.fqn[c]).orElse(null);
            var tbl = b.members[c];
            for (int i = 0; i < tbl.keys.length; i++) {
                if (tbl.keys[i] == null) {
                    continue;
                }
                memberChecks++;
                Bind.Member m = (Bind.Member) tbl.vals[i];
                TypeExpression today = kl.propertyType(cd, tbl.keys[i]);
                if (today == null) {
                    mism.computeIfAbsent("member table: today finds none", x -> new int[1])[0]++;
                    if (examples.size() < 12) {
                        examples.add("member today none: " + b.fqn[c] + "." + tbl.keys[i]);
                    }
                } else if (!java.util.Objects.equals(Bind.canonical(Bind.raw(today)), Bind.canonical(Bind.raw(m.written)))) {
                    mism.computeIfAbsent("member table: type name differs", x -> new int[1])[0]++;
                    if (examples.size() < 12) {
                        examples.add("member differs: " + b.fqn[c] + "." + tbl.keys[i] + " today " + today + " bound " + m.written);
                    }
                }
            }
            // a name no class declares: both must answer none
            if (kl.propertyType(cd, "zz__no_such_property") != null || tbl.get("zz__no_such_property") != null) {
                mism.computeIfAbsent("negative probe differs", x -> new int[1])[0]++;
            }
        }
        System.out.println(b.census());
        System.out.println("checked: " + memberChecks + " member-table entries against KnowledgeLayer.propertyType; "
                + checked[0] + " mapping property references; " + checked[1] + " column references against KnowledgeLayer.column");
        System.out.println("mismatches: " + (mism.isEmpty() ? "none" : ""));
        mism.forEach((k, v) -> System.out.println("  " + k + ": " + v[0]));
        examples.forEach(e -> System.out.println("    e.g. " + e));
        System.out.println("counts:");
        new java.util.TreeMap<>(b.counts).forEach((k, v) -> System.out.println("  " + k + ": " + v[0]));
    }
}
