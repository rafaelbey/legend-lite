import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * RECORD (docs/records/mapping-compile-2026-12-25): a model check of two builds of the compiler, timed in one JVM, one
 * run of each in turn. {@code Paired <class path A> <class path B> <model> <engine|lite> <pairs>}: each build has its
 * own class loader, so its own compiled code; which of the two runs first changes with each pair, and the first half
 * of the pairs warms both up. Each run's text differs by a comment, so nothing held from one answers the next.
 */
public final class Paired {

    private Paired() {
    }

    private record Build(Method check, Object edition, ClassLoader loader) {
        static Build of(String classPath, String door) throws Exception {
            List<URL> urls = new ArrayList<>();
            for (String entry : classPath.split(":")) {
                if (!entry.isEmpty()) {
                    urls.add(Path.of(entry).toUri().toURL());
                }
            }
            ClassLoader loader = new URLClassLoader(urls.toArray(new URL[0]), ClassLoader.getPlatformClassLoader());
            Class<?> edition = loader.loadClass("com.legend.compiler.spec.edition.Edition");
            Object of = edition.getField(door.equals("engine") ? "ENGINE" : "LITE").get(null);
            return new Build(loader.loadClass("com.legend.Compiler").getMethod("compileFailures", String.class,
                    edition), of, loader);
        }

        double millis(String text) throws Exception {
            // an edition's rows are found as services, by the thread's loader
            Thread.currentThread().setContextClassLoader(loader);
            long from = System.nanoTime();
            check.invoke(null, text, edition);
            return (System.nanoTime() - from) / 1e6;
        }
    }

    public static void main(String[] args) throws Exception {
        Build a = Build.of(args[0], args[3]);
        Build b = Build.of(args[1], args[3]);
        String text = Files.readString(Path.of(args[2]));
        int pairs = Integer.parseInt(args[4]);
        double[] ofA = new double[pairs];
        double[] ofB = new double[pairs];
        for (int i = 0; i < pairs; i++) {
            String run = text + "\n// run " + i + "\n";
            if (i % 2 == 0) {
                ofA[i] = a.millis(run);
                ofB[i] = b.millis(run);
            } else {
                ofB[i] = b.millis(run);
                ofA[i] = a.millis(run);
            }
        }
        int from = pairs / 2;
        double[] ratios = new double[pairs - from];
        int faster = 0;
        for (int i = from; i < pairs; i++) {
            ratios[i - from] = ofB[i] / ofA[i];
            faster += ofB[i] < ofA[i] ? 1 : 0;
        }
        System.out.printf("median %.1f against %.1f ms; of a pair %+.1f%%; the second faster in %d of %d%n",
                median(ofA, from), median(ofB, from), (median(ratios, 0) - 1) * 100, faster, ratios.length);
    }

    private static double median(double[] of, int from) {
        double[] sorted = Arrays.copyOfRange(of, from, of.length);
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }
}
