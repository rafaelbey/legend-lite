// RECORD (docs/records/mapping-compile-2026-12-25): what one compile does, counted and not timed; the same on every run.
import java.lang.classfile.*;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.*;
import java.lang.instrument.*;
import java.nio.file.*;
import java.security.ProtectionDomain;
import java.util.*;

/**
 * The bytes one compile allocates, how often each method of com.legend's is entered, and how often one of them calls
 * each method of the platform's. Two builds that differ by less than a timing can tell are told apart here.
 *
 * <pre>
 *   J=&lt;a JDK 24 or later&gt;/bin; CP=&lt;a build's classes, its resources and its jars, as OneCheck's&gt;
 *   mkdir out; $J/javac -cp "$CP" -d out Work.java; printf 'Premain-Class: Work\n' &gt; m; $J/jar cfm work.jar m -C out .
 *   $J/java -Xint -Xmx3g -Xss512m -javaagent:work.jar -cp "work.jar:$CP" Work count &lt;json|lite&gt; &lt;model&gt; a.txt
 *   $J/java -cp work.jar Work compare a.txt b.txt [rows]
 * </pre>
 * -Xint: the optimizer leaves out allocations the browser's does not.
 */
public final class Work {
    /** The counters, an entry a name of {@link #IDS}. */
    public static final long[] N = new long[400_000];
    private static final Map<String, Integer> IDS = new LinkedHashMap<>();

    public static void hit(int id) {
        N[id]++;
    }

    private static synchronized int id(String name) {
        return IDS.computeIfAbsent(name, k -> IDS.size());
    }

    public static void premain(String args, Instrumentation inst) {
        ClassDesc self = ClassDesc.of("Work");
        MethodTypeDesc hit = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int);
        ClassFile file = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                ClassHierarchyResolver.ofResourceParsing(ClassLoader.getSystemClassLoader()).cached()));
        inst.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader l, String name, Class<?> c, ProtectionDomain d, byte[] bytes) {
                if (name == null || !name.startsWith("com/legend/")) {
                    return null;
                }
                String simple = name.substring(name.lastIndexOf('/') + 1);
                return file.transformClass(file.parse(bytes), (builder, element) -> {
                    if (!(element instanceof MethodModel method) || method.code().isEmpty()) {
                        builder.with(element);
                        return;
                    }
                    int own = id("own " + simple + "." + method.methodName().stringValue());
                    builder.transformMethod(method, MethodTransform.transformingCode(new CodeTransform() {
                        @Override public void atStart(CodeBuilder b) {
                            b.loadConstant(own).invokestatic(self, "hit", hit);
                        }

                        @Override public void accept(CodeBuilder b, CodeElement e) {
                            if (e instanceof InvokeInstruction call && call.owner().asInternalName().startsWith("java/")) {
                                String owner = call.owner().asInternalName();
                                b.loadConstant(id("java " + owner.substring(owner.lastIndexOf('/') + 1) + "."
                                        + call.name().stringValue())).invokestatic(self, "hit", hit);
                            }
                            b.with(e);
                        }
                    }));
                });
            }
        });
    }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("compare")) {
            compare(read(a[1]), read(a[2]), a.length > 3 ? Integer.parseInt(a[3]) : 20);
            return;
        }
        String text = Files.readString(Path.of(a[2]));
        boolean json = a[1].equals("json");
        String body = json ? text : "{\"model\":" + quote(text) + "}";
        var thread = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long bytes = 0;
        for (int run = 0; run < 2; run++) {     // the first loads what every compile shares
            Arrays.fill(N, 0);
            long at = thread.getCurrentThreadAllocatedBytes();
            if (json) {
                com.legend.edge.wasm.EdgeBoundary.pureV1("/api/pure/v1/compilation/compile", "", body);
            } else {
                planner.Boundary.modelCheck(body);
            }
            bytes = thread.getCurrentThreadAllocatedBytes() - at;
        }
        List<String> out = new ArrayList<>(List.of("bytes allocated\t" + bytes));
        IDS.forEach((name, id) -> {
            if (N[id] > 0) {
                out.add(name + "\t" + N[id]);
            }
        });
        Files.write(Path.of(a[3]), out);
        total(read(a[3]));
    }

    private static Map<String, Long> read(String file) throws Exception {
        Map<String, Long> out = new TreeMap<>();
        for (String line : Files.readAllLines(Path.of(file))) {
            out.put(line.substring(0, line.indexOf('\t')), Long.parseLong(line.substring(line.indexOf('\t') + 1)));
        }
        return out;
    }

    private static long sum(Map<String, Long> counts, String kind) {
        return counts.entrySet().stream().filter(e -> e.getKey().startsWith(kind)).mapToLong(Map.Entry::getValue).sum();
    }

    private static void total(Map<String, Long> counts) {
        System.out.printf(Locale.ROOT, "%,d bytes, %,d calls of com.legend's, %,d of the platform's%n",
                counts.get("bytes allocated"), sum(counts, "own "), sum(counts, "java "));
    }

    /** What the second does more or less often than the first, the furthest first. */
    private static void compare(Map<String, Long> first, Map<String, Long> second, int rows) {
        total(first);
        total(second);
        Set<String> names = new TreeSet<>(first.keySet());
        names.addAll(second.keySet());
        for (String kind : List.of("own ", "java ")) {
            names.stream().filter(n -> n.startsWith(kind))
                    .sorted(Comparator.comparingLong(n -> -Math.abs(second.getOrDefault(n, 0L) - first.getOrDefault(n, 0L))))
                    .limit(rows).forEach(n -> System.out.printf(Locale.ROOT, "%+,12d  %,11d -> %,11d  %s%n",
                            second.getOrDefault(n, 0L) - first.getOrDefault(n, 0L), first.getOrDefault(n, 0L),
                            second.getOrDefault(n, 0L), n));
        }
    }

    private static String quote(String text) {
        StringBuilder out = new StringBuilder(text.length() + text.length() / 16).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"', '\\' -> out.append('\\').append(c);
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> out.append(c);
            }
        }
        return out.append('"').toString();
    }
}
