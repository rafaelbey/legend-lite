package normbench;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): the 2026-12-16 record's NormBench with, added: the route
 * {@code check} (lite's own {@code /api/lite/v1/model/check} on the text, every relational set typed); the mode
 * {@code alloc} (each run's allocated bytes, exact, by the thread's counter); {@code phases} timing the read as the
 * routes read today (the cursor over the text) with each phase's allocated bytes and the whole compile checks of both
 * editions; {@code scan} (the JSON read in layers: a bare scan, every key and string read, the records, a plain
 * {@code charAt} loop); {@code chars} (loops over the text's characters). The spike2 mode is dropped (its hook is gone).
 * 2026-12-20, added: the route {@code lcall} (lambdaReturnType of a lambda that calls one of the model's own
 * functions); the modes {@code verify-tables} (a model's tables answered when asked against the whole tables built
 * over the same declarations: every id's declaration and row, every name's overloads) and {@code tables} (their
 * build timed after a compile).
 *
 * From RECORD (2026-12-16, docs/records/normalizer-on-demand-2026-12-16): the normalizer program's timings on the JVM,
 * built only by the scratch targets the record's README names, never by the repository's build. Modes:
 * {@code make-pmcd <model.pure> <pmcd.json> <lambda text> <lambda.json>} writes the PMCD and a lambda's JSON;
 * {@code route|answer|profile <model.pure> <pmcd.json> <lambda.json> <route> <reps> [<out.jfr>]} times, prints or
 * profiles one pure/v1 route (compile, text, j2g, ltype, rtype) through EdgeBoundary.pureV1; {@code phases} times the
 * phases A to F; {@code kinds <edition>} times each body check by its synthesized kind over a fresh model each round;
 * {@code census} counts the class mappings by shape and times their checks; {@code e6} times E.6 by kind and checks
 * that it changes no lifted derived property or constraint; {@code show <regex>} prints the synthesized functions
 * whose name matches; {@code probe <model.pure>...} answers where each probe model's error is raised; {@code spike2
 * <model.pure>...} runs the re-expansion comparison of the record's spike 2 (it needs that spike's scratch hook in
 * MappingNormalizer, never committed).
 */
public final class NormBench {
    private NormBench() {
    }

    static Object sink;

    static final String CALL = "{\"_type\":\"lambda\",\"body\":[{\"_type\":\"func\",\"function\":\"core_fx::convert\","
            + "\"parameters\":[{\"_type\":\"float\",\"value\":100.0},{\"_type\":\"float\",\"value\":1.25}]}],\"parameters\":[]}";

    static String route(String name, String pmcd, String text, String relLambda) {
        return switch (name) {
            case "compile" -> ask("compilation/compile", "", pmcd);
            case "text" -> ask("compilation/compile", "", "{\"_type\":\"text\",\"code\":" + ("\"" + com.legend.json.Json.escape(text) + "\"") + "}");
            case "j2g" -> ask("grammar/jsonToGrammar/model", "renderStyle=STANDARD", pmcd);
            case "ltype" -> ask("compilation/lambdaReturnType", "",
                    "{\"model\":" + pmcd + ",\"lambda\":{\"_type\":\"lambda\",\"body\":[{\"_type\":\"integer\",\"value\":1}],\"parameters\":[]}}");
            case "rtype" -> ask("compilation/lambdaRelationType", "", "{\"model\":" + pmcd + ",\"lambda\":" + relLambda + "}");
            // a Studio lambda that calls one of the model's own functions: the model's function tables are asked
            case "lcall" -> ask("compilation/lambdaReturnType", "", "{\"model\":" + pmcd + ",\"lambda\":" + CALL + "}");
            case "check" -> lite("model/check", "{\"model\":\"" + com.legend.json.Json.escape(text) + "\"}");
            default -> throw new IllegalArgumentException(name);
        };
    }

    static String lite(String path, String body) {
        com.legend.server.LiteV1Api.Answer a = com.legend.edge.wasm.EdgeBoundary.pureV1("/api/lite/v1/" + path, "", body);
        return a.status() + "\n" + a.json();
    }

    static String ask(String path, String query, String body) {
        com.legend.server.LiteV1Api.Answer a = com.legend.edge.wasm.EdgeBoundary.pureV1("/api/pure/v1/" + path, query, body);
        return a.status() + "\n" + a.json();
    }

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        if (mode.equals("make-pmcd")) {
            String text = Files.readString(Path.of(args[1]), StandardCharsets.UTF_8);
            String pmcd = com.legend.parser.PmcdParser.parseDocument(text, false);
            Files.writeString(Path.of(args[2]), pmcd, StandardCharsets.UTF_8);
            String lambda = com.legend.Compiler.parseQueryJson(args[3]);
            Files.writeString(Path.of(args[4]), lambda, StandardCharsets.UTF_8);
            System.out.println("pmcd " + pmcd.length() + " chars; lambda " + lambda);
            return;
        }
        if (mode.equals("probe")) {
            for (int i = 1; i < args.length; i++) {
                String code = Files.readString(Path.of(args[i]), StandardCharsets.UTF_8);
                String model = "{\"_type\":\"text\",\"code\":\"" + com.legend.json.Json.escape(code) + "\"}";
                System.out.println("=== " + args[i]);
                try {
                    com.legend.Compiler.compileModel(code);
                    System.out.println("  compileModel (A-F): OK");
                } catch (RuntimeException e) {
                    System.out.println("  compileModel (A-F): " + e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).split("\n")[0]);
                }
                var fs = com.legend.Compiler.compileFailures(code, com.legend.compiler.spec.edition.Edition.LITE);
                System.out.println("  compileFailures: " + fs.size() + (fs.isEmpty() ? "" : " first: " + String.valueOf(fs.get(0).getMessage()).split("\n")[0]));
                System.out.println("  engine compile: " + ask("compilation/compile", "", model).replace("\n", " ").substring(0, Math.min(260, ask("compilation/compile", "", model).length())));
                String lt = ask("compilation/lambdaReturnType", "", "{\"model\":" + model + ",\"lambda\":{\"_type\":\"lambda\",\"body\":[{\"_type\":\"integer\",\"value\":1}],\"parameters\":[]}}");
                System.out.println("  engine lambdaReturnType: " + lt.replace("\n", " ").substring(0, Math.min(260, lt.length())));
            }
            return;
        }
        String text = Files.readString(Path.of(args[1]), StandardCharsets.UTF_8);
        String pmcd = Files.readString(Path.of(args[2]), StandardCharsets.UTF_8);
        String rel = Files.readString(Path.of(args[3]), StandardCharsets.UTF_8);
        String name = args[4];
        int reps = Integer.parseInt(args[5]);
        if (mode.equals("answer")) {
            String a = route(name, pmcd, text, rel);
            System.out.println(a.length() > 2000 ? a.substring(0, 2000) + "... (" + a.length() + " chars)" : a);
            return;
        }
        if (mode.equals("verify-tables")) {
            var records = com.legend.protocol.ModelReader.read(pmcd);
            var ctx = com.legend.Compiler.compileModel(records);
            com.legend.compiler.ModelBuilder index = ctx.index().orElseThrow();
            var eagerDecl = com.legend.platform.DeclarationTable.of(java.util.stream.Stream.concat(
                    com.legend.builtin.Pure.all().stream(), index.functionsSoFar()).toList());
            var eagerImpl = com.legend.platform.ImplementationTable.build(eagerDecl,
                    com.legend.lowering.PlatformRegistrations.current());
            var lazyDecl = ctx.declarations();
            var lazyImpl = ctx.implementations();
            int ids = 0, declDiff = 0, rowDiff = 0, fqns = 0, atDiff = 0;
            java.util.Set<String> names = new java.util.LinkedHashSet<>();
            for (var id : eagerDecl.ids()) {
                ids++;
                var e = eagerDecl.get(id);
                names.add(e.qualifiedName());
                if (lazyDecl.get(id) != e) { declDiff++; if (declDiff < 5) System.out.println("DECL DIFFERS " + id); }
                var er = eagerImpl.of(id);
                var lr = lazyImpl.of(id);
                if (!java.util.Objects.equals(er, lr)) { rowDiff++; if (rowDiff < 5) System.out.println("ROW DIFFERS " + id + ": " + er + " | " + lr); }
            }
            for (String n : names) {
                fqns++;
                var e = eagerDecl.at(n);
                var l = lazyDecl.at(n);
                boolean same = e.size() == l.size();
                for (int i = 0; same && i < e.size(); i++) same = e.get(i) == l.get(i);
                if (!same) { atDiff++; if (atDiff < 5) System.out.println("AT DIFFERS " + n + ": " + e.size() + " | " + l.size()); }
            }
            // ids no declaration has: asked of both, both null
            int absent = 0;
            for (String q : java.util.List.of("meta::pure::functions::nope_String_1__String_1_", "x::y_Integer_1_")) {
                if (lazyDecl.get(new com.legend.model.FunctionId(q)) != null || lazyImpl.of(new com.legend.model.FunctionId(q)) != null) absent++;
            }
            System.out.println("ids " + ids + ", declarations differing " + declDiff + ", rows differing " + rowDiff
                    + "; names " + fqns + ", overload lists differing " + atDiff + "; absent ids answered " + absent);
            return;
        }
        if (mode.equals("tables")) {
            var records = com.legend.protocol.ModelReader.read(pmcd);
            int warm = reps / 2;
            double d = 0, im = 0, sig = 0;
            for (int i = 0; i < reps; i++) {
                var ctx = com.legend.Compiler.compileModel(records);
                long t0 = System.nanoTime();
                sink = ctx.declarations();
                long t1 = System.nanoTime();
                sink = ctx.implementations();
                long t2 = System.nanoTime();
                // the platform's natives' typed signatures, compiled for this model (findFunction per catalog FQN)
                java.util.Set<String> fqns = new java.util.LinkedHashSet<>();
                for (var n : com.legend.builtin.Pure.all()) fqns.add(n.qualifiedName());
                for (String f : fqns) sink = ctx.findFunction(f);
                long t3 = System.nanoTime();
                if (i >= warm) { d += (t1 - t0) / 1e6; im += (t2 - t1) / 1e6; sig += (t3 - t2) / 1e6; }
            }
            int m = reps - warm;
            System.out.printf("declarations %.2f ms, implementations %.2f ms, every native's signature %.2f ms (a model's first asks)%n", d / m, im / m, sig / m);
            return;
        }
        if (mode.equals("chars")) {
            int warm = reps / 2;
            double[] a = new double[5];
            for (int i = 0; i < reps; i++) {
                if (i == warm) java.util.Arrays.fill(a, 0);
                long t0 = System.nanoTime();
                int n = 0; int len = pmcd.length();
                for (int k = 0; k < len; k++) n += pmcd.charAt(k);
                sink = n;
                long t1 = System.nanoTime();
                char[] arr = pmcd.toCharArray();
                long t2 = System.nanoTime();
                n = 0;
                for (int k = 0; k < arr.length; k++) n += arr[k];
                sink = n;
                long t3 = System.nanoTime();
                a[0] += (t1 - t0) / 1e6; a[1] += (t2 - t1) / 1e6; a[2] += (t3 - t2) / 1e6;
            }
            int m = reps - warm;
            System.out.printf("charAt loop %.1f ms; toCharArray %.1f ms; char[] loop %.1f ms%n", a[0] / m, a[1] / m, a[2] / m);
            return;
        }
        if (mode.equals("scan")) {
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
            System.out.printf("skip (scan only) %.1f ms; walk (keys and strings read) %.1f ms; ModelReader.read %.1f ms; charAt loop %.1f ms%n",
                    a[0] / m, a[1] / m, a[2] / m, a[3] / m);
            return;
        }
        if (mode.equals("alloc")) {
            for (int i = 0; i < reps; i++) {
                long b0 = MX.getCurrentThreadAllocatedBytes();
                long t = System.nanoTime();
                sink = route(name, pmcd, text, rel);
                System.out.printf("%s run %d: %.1f ms, %.1f MB allocated%n", name, i, (System.nanoTime() - t) / 1e6, (MX.getCurrentThreadAllocatedBytes() - b0) / 1e6);
            }
            return;
        }
        if (mode.equals("route")) {
            double[] ms = new double[reps];
            for (int i = 0; i < reps; i++) {
                long t = System.nanoTime();
                sink = route(name, pmcd, text, rel);
                ms[i] = (System.nanoTime() - t) / 1e6;
            }
            report(name, ms);
            return;
        }
        if (mode.equals("profile")) {
            for (int i = 0; i < 20; i++) {
                sink = route(name, pmcd, text, rel);
            }
            jdk.jfr.Recording r = new jdk.jfr.Recording();
            r.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(1));
            r.enable("jdk.ObjectAllocationSample").with("throttle", "1000/s");
            r.enable("jdk.GarbageCollection");
            r.start();
            double[] ms = new double[reps];
            for (int i = 0; i < reps; i++) {
                long t = System.nanoTime();
                sink = route(name, pmcd, text, rel);
                ms[i] = (System.nanoTime() - t) / 1e6;
            }
            r.stop();
            r.dump(Path.of(args[6]));
            report(name, ms);
            return;
        }
        if (mode.equals("show")) {
            var records = com.legend.protocol.ModelReader.read((com.legend.json.Json.Obj) com.legend.json.Json.parse(pmcd, new com.legend.json.Json.Config(4096)));
            com.legend.compiler.NameUniverse boot;
            {
                java.util.Set<String> out = new java.util.HashSet<>(com.legend.builtin.SystemMetamodel.elementFqns());
                out.addAll(com.legend.builtin.Prelude.elementFqns());
                boot = com.legend.compiler.NameUniverse.indexed(java.util.Collections.unmodifiableSet(out));
            }
            var parsed = com.legend.door.Parse.model(records);
            var resolved = com.legend.compiler.NameResolver.resolveAlongside(parsed, boot, null);
            var adopted = com.legend.compiler.KnowledgeLayer.adoptAssociationQualifiedProperties(resolved, null);
            var index = com.legend.compiler.ModelBuilder.from(adopted);
            var norm = com.legend.normalizer.ModelNormalizer.normalize(adopted, index, null);
            java.util.Map<String, int[]> counts = new java.util.TreeMap<>();
            long nodes = 0;
            for (var el : norm.elements()) {
                if (el instanceof com.legend.model.FunctionDefinition fd && fd.synthesizedFrom() != null) {
                    String k = kindOf(fd.qualifiedName());
                    counts.computeIfAbsent(k, x -> new int[1])[0]++;
                    if (fd.qualifiedName().matches(name)) {
                        System.out.println("function " + fd.qualifiedName() + "(" + fd.parameters() + "): " + fd.returnType() + " " + fd.returnMultiplicity());
                        for (var st : fd.body()) {
                            System.out.println("   " + com.legend.protocol.PureComposer.valueSpecification(st, com.legend.protocol.PureComposer.Style.PRETTY));
                        }
                    }
                }
            }
            System.out.println("elements " + norm.elements().size() + " synthesized by kind " + counts.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()[0]).toList());
            return;
        }
        if (mode.equals("census")) {
            census(pmcd, reps);
            return;
        }
        if (mode.equals("e6")) {
            e6(pmcd, reps);
            return;
        }
        if (mode.equals("phases")) {
            phases(pmcd, text, reps);
            return;
        }
        if (mode.equals("kinds")) {
            kinds(pmcd, reps, name);
            return;
        }
        throw new IllegalArgumentException(mode);
    }

    static double[] acc = new double[16];
    static String[] accName = new String[16];

    /** every key and string read through the cursor, nothing built: the scanner and its string table alone */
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

    static double[] bytes = new double[16];
    static final com.sun.management.ThreadMXBean MX = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();

    static <T> T t(int slot, String n, java.util.function.Supplier<T> s) {
        long b0 = MX.getCurrentThreadAllocatedBytes();
        long t0 = System.nanoTime();
        T v = s.get();
        acc[slot] += (System.nanoTime() - t0) / 1e6;
        bytes[slot] += MX.getCurrentThreadAllocatedBytes() - b0;
        accName[slot] = n;
        return v;
    }

    static void phases(String pmcd, String text, int reps) {
        com.legend.compiler.NameUniverse boot;
        {
            java.util.Set<String> out = new java.util.HashSet<>(com.legend.builtin.SystemMetamodel.elementFqns());
            out.addAll(com.legend.builtin.Prelude.elementFqns());
            boot = com.legend.compiler.NameUniverse.indexed(java.util.Collections.unmodifiableSet(out));
        }
        int warm = reps / 2;
        for (int i = 0; i < reps; i++) {
            if (i == warm) {
                java.util.Arrays.fill(acc, 0);
                java.util.Arrays.fill(bytes, 0);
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
            sink = t(8, "compileFailures(records, ENGINE) A-F+check", () -> com.legend.Compiler.compileFailures(records, com.legend.compiler.spec.edition.Edition.ENGINE));
            sink = t(9, "compileFailures(text, LITE) A-F+check", () -> com.legend.Compiler.compileFailures(text, com.legend.compiler.spec.edition.Edition.LITE));
        }
        for (int k = 0; k < 10; k++) {
            System.out.printf("%-44s %8.1f ms/run %8.1f MB/run%n", accName[k], acc[k] / (reps - warm), bytes[k] / 1e6 / (reps - warm));
        }
    }

    static String plainness(com.legend.model.ClassMapping cm) {
        if (!(cm instanceof com.legend.model.ClassMapping.Relational r)) {
            return cm.getClass().getSimpleName();
        }
        if (r.filter() != null || r.distinct() || !r.groupBy().isEmpty() || r.sourceUrl() != null || r.aggregation() != null) {
            return "relational+clauses";
        }
        boolean joins = false, enums = false;
        for (var pm : r.propertyMappings()) {
            if (pm instanceof com.legend.model.PropertyMapping.Join || pm instanceof com.legend.model.PropertyMapping.JoinTerminalColumn) {
                joins = true;
            } else if (pm instanceof com.legend.model.PropertyMapping.EnumeratedColumn) {
                enums = true;
            } else if (!(pm instanceof com.legend.model.PropertyMapping.Column)) {
                return "relational+" + pm.getClass().getSimpleName();
            }
        }
        if (r.extendsSetId() != null) return "relational-extends" + (joins ? "+joins" : "");
        return joins ? "relational-joins" : enums ? "relational-columns+enums" : "relational-columns-only";
    }

    static void census(String pmcd, int reps) {
        var records = com.legend.protocol.ModelReader.read((com.legend.json.Json.Obj) com.legend.json.Json.parse(pmcd, new com.legend.json.Json.Config(4096)));
        var parsed = com.legend.door.Parse.model(records);
        java.util.Map<String, String> plain = new java.util.HashMap<>();
        java.util.Map<String, int[]> census = new java.util.TreeMap<>();
        java.util.Map<String, int[]> pmKinds = new java.util.TreeMap<>();
        int mappings = 0, assocMappings = 0;
        for (var el : parsed.elements()) {
            if (el instanceof com.legend.model.LegacyMappingDefinition md) {
                mappings++;
                assocMappings += md.associationMappings().size();
                for (var cm : md.classMappings()) {
                    String k = plainness(cm);
                    census.computeIfAbsent(k, x -> new int[1])[0]++;
                    String fqn = com.legend.compiler.SynthFqn.mappingClass(md.qualifiedName(), cm.className());
                    plain.put(fqn, k);
                    if (cm.setId() != null) {
                        plain.put(com.legend.compiler.SynthFqn.mappingClassSet(md.qualifiedName(), cm.className(), cm.setId()), k);
                    }
                    if (cm instanceof com.legend.model.ClassMapping.Relational r) {
                        for (var pm : r.propertyMappings()) {
                            pmKinds.computeIfAbsent(pm.getClass().getSimpleName(), x -> new int[1])[0]++;
                        }
                    }
                }
            }
        }
        System.out.println("mappings " + mappings + ", association mappings " + assocMappings);
        census.forEach((k, v) -> System.out.println("  class mappings " + k + ": " + v[0]));
        pmKinds.forEach((k, v) -> System.out.println("  property mappings " + k + ": " + v[0]));
        java.util.Map<String, double[]> byPlain = new java.util.TreeMap<>();
        java.util.Map<String, int[]> nByPlain = new java.util.TreeMap<>();
        int warm = reps / 2;
        for (int i = 0; i < reps; i++) {
            var ctx = com.legend.Compiler.compileModel(records);
            var specs = new com.legend.compiler.spec.SpecCompiler(ctx, com.legend.compiler.spec.edition.Edition.LITE);
            for (String fqn : new java.util.TreeSet<>(ctx.functionFqns())) {
                if (!fqn.contains("$class$")) continue;
                for (var tf : ctx.findFunction(fqn)) {
                    String k = plain.getOrDefault(fqn, "unmatched");
                    long t0 = System.nanoTime();
                    try {
                        specs.compile(tf);
                    } catch (RuntimeException e) {
                        k = k + "(refused)";
                    }
                    double ms = (System.nanoTime() - t0) / 1e6;
                    if (i >= warm) byPlain.computeIfAbsent(k, x -> new double[1])[0] += ms;
                    if (i == 0) nByPlain.computeIfAbsent(k, x -> new int[1])[0]++;
                }
            }
        }
        byPlain.forEach((k, v) -> System.out.printf("  $class$ bodies %-34s %5d  %8.2f ms/run%n", k, nByPlain.get(k)[0], v[0] / (reps - warm)));
    }

    static void e6(String pmcd, int reps) {
        var records = com.legend.protocol.ModelReader.read((com.legend.json.Json.Obj) com.legend.json.Json.parse(pmcd, new com.legend.json.Json.Config(4096)));
        com.legend.compiler.NameUniverse boot;
        {
            java.util.Set<String> out = new java.util.HashSet<>(com.legend.builtin.SystemMetamodel.elementFqns());
            out.addAll(com.legend.builtin.Prelude.elementFqns());
            boot = com.legend.compiler.NameUniverse.indexed(java.util.Collections.unmodifiableSet(out));
        }
        var parsed = com.legend.door.Parse.model(records);
        var resolved = com.legend.compiler.NameResolver.resolveAlongside(parsed, boot, null);
        var adopted = com.legend.compiler.KnowledgeLayer.adoptAssociationQualifiedProperties(resolved, null);
        var index = com.legend.compiler.ModelBuilder.from(adopted);
        var norm = com.legend.normalizer.ModelNormalizer.normalize(adopted, index, null);
        java.util.Set<String> names = new java.util.HashSet<>();
        for (var e : norm.elements()) names.add(e.qualifiedName());
        var universe = com.legend.compiler.NameUniverse.union(com.legend.compiler.NameResolver.platformUniverse(),
                com.legend.compiler.NameUniverse.indexed(java.util.Collections.unmodifiableSet(names)));
        var none = new com.legend.model.ImportScope.Builder().build();
        {
            int props = 0, propChanged = 0, cons = 0, consChanged = 0;
            for (var el : adopted.elements()) {
                if (!(el instanceof com.legend.model.ClassDefinition cd)) continue;
                var scope = adopted.elementImports().getOrDefault(cd.qualifiedName(), none);
                for (var dp : cd.derivedProperties()) {
                    if (!(dp.realization() instanceof com.legend.protocol.Realization.Inline)) continue;
                    var fd = com.legend.compiler.DerivedProps.lift(cd, dp);
                    props++;
                    for (var st : fd.body()) {
                        if (!com.legend.compiler.NameResolver.resolveQueryIn(st, scope, universe).equals(st)) { propChanged++; break; }
                    }
                }
                for (var c : cd.constraints()) {
                    cons++;
                    if (!com.legend.compiler.NameResolver.resolveQueryIn(c.expression(), scope, universe).equals(c.expression())) consChanged++;
                }
            }
            System.out.println("pre-E.6 lifted derived properties " + props + ", changed by E.6: " + propChanged + "; constraints " + cons + ", changed: " + consChanged);
        }
        java.util.Map<String, double[]> ms = new java.util.TreeMap<>();
        java.util.Map<String, int[]> changed = new java.util.TreeMap<>();
        int warm = reps / 2;
        for (int i = 0; i < reps; i++) {
            for (var el : norm.elements()) {
                if (!(el instanceof com.legend.model.FunctionDefinition fd) || fd.synthesizedFrom() == null) continue;
                String hat = fd.synthesizedFrom().hat().name();
                var scope = adopted.elementImports().getOrDefault(fd.synthesizedFrom().ownerFqn(), none);
                long t0 = System.nanoTime();
                int ch = 0;
                for (var st : fd.body()) {
                    var r = com.legend.compiler.NameResolver.resolveQueryIn(st, scope, universe);
                    if (!r.equals(st)) ch++;
                }
                double d = (System.nanoTime() - t0) / 1e6;
                if (i >= warm) ms.computeIfAbsent(hat, x -> new double[1])[0] += d;
                if (i == 0) {
                    int[] c = changed.computeIfAbsent(hat, x -> new int[2]);
                    c[0]++;
                    if (ch > 0) c[1]++;
                }
            }
        }
        ms.forEach((k, v) -> System.out.printf("E.6 %-16s %5d functions, %5d changed by resolution, %7.2f ms/run%n", k, changed.get(k)[0], changed.get(k)[1], v[0] / (reps - warm)));
    }

    static String kindOf(String fqn) {
        int d = fqn.indexOf('$');
        if (d < 0) return "user";
        int e = fqn.indexOf('$', d + 1);
        return e < 0 ? fqn.substring(d + 1) : fqn.substring(d + 1, e);
    }

    static void kinds(String pmcd, int reps, String edition) {
        var records = com.legend.protocol.ModelReader.read((com.legend.json.Json.Obj) com.legend.json.Json.parse(pmcd, new com.legend.json.Json.Config(4096)));
        var ed = edition.equals("engine") ? com.legend.compiler.spec.edition.Edition.ENGINE : com.legend.compiler.spec.edition.Edition.LITE;
        java.util.Map<String, double[]> byKind = new java.util.TreeMap<>();
        java.util.Map<String, int[]> counts = new java.util.TreeMap<>();
        java.util.Map<String, long[]> statements = new java.util.TreeMap<>();
        int warm = reps / 2;
        for (int i = 0; i < reps; i++) {
            var ctx = com.legend.Compiler.compileModel(records);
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
        for (var e : byKind.entrySet()) {
            int[] c = counts.get(e.getKey());
            System.out.printf("%-14s %5d ok %4d refused  %8.2f ms/run%n", e.getKey(), c[0], c[1], e.getValue()[0] / (reps - warm));
        }
    }

    static void report(String name, double[] ms) {
        // the median of the second half (warm)
        double[] warm = Arrays.copyOfRange(ms, ms.length / 2, ms.length);
        Arrays.sort(warm);
        StringBuilder all = new StringBuilder();
        for (double m : ms) {
            all.append(Math.round(m)).append(' ');
        }
        System.out.println(name + " warm median " + Math.round(warm[warm.length / 2]) + " ms, min " + Math.round(warm[0])
                + " ms  [" + all.toString().trim() + "]");
    }
}
