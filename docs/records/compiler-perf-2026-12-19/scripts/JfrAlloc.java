import jdk.jfr.consumer.*;
import java.nio.file.*;
import java.util.*;

/** RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): allocation (jdk.ObjectAllocationSample's weight) by phase -- the innermost frame matching a
 *  phase regex -- and by the first lite frame, main thread: {@code java JfrAlloc.java <file.jfr> <top>}. */
public class JfrAlloc {
    static final String[][] PHASES = {
        {"read JSON -> records", ".*protocol\\.ModelReader::read"},
        {"text parse", ".*door\\.ModelFromText::parse"},
        {"door records->model", ".*door\\.Parse::model"},
        {"name resolution", ".*NameResolver::resolveAlongside"},
        {"normalize (E)", ".*ModelNormalizer::normalize"},
        {"F", ".*PureModelContext::from"},
        {"body checks", ".*SpecCompiler::checkEveryBody"},
        {"lambda typed", ".*EngineComparisons::query"},
        {"jsonToGrammar", ".*ModelComposer::model"},
    };
    public static void main(String[] a) throws Exception {
        Path f = Path.of(a[0]);
        int top = Integer.parseInt(a[1]);
        Map<String, Long> byPhase = new LinkedHashMap<>(), bySite = new HashMap<>(), byType = new HashMap<>();
        long total = 0;
        try (RecordingFile rf = new RecordingFile(f)) {
            while (rf.hasMoreEvents()) {
                RecordedEvent e = rf.readEvent();
                if (!e.getEventType().getName().equals("jdk.ObjectAllocationSample")) continue;
                RecordedThread t = e.getThread("eventThread");
                if (t == null || !"main".equals(t.getJavaName())) continue;
                long w = e.getLong("weight");
                total += w;
                RecordedStackTrace st = e.getStackTrace();
                String phase = "other", site = "?";
                if (st != null) {
                    List<RecordedFrame> frames = st.getFrames();
                    outer:
                    for (RecordedFrame fr : frames) {
                        String n = fr.getMethod().getType().getName() + "::" + fr.getMethod().getName();
                        for (String[] p : PHASES) if (n.matches(p[1])) { phase = p[0]; break outer; }
                    }
                    for (RecordedFrame fr : frames) {
                        String n = fr.getMethod().getType().getName() + "::" + fr.getMethod().getName();
                        if (n.startsWith("com.legend.") && !n.contains("$$Lambda") && !n.contains("lambda$")) { site = n; break; }
                    }
                }
                byPhase.merge(phase, w, Long::sum);
                bySite.merge(site, w, Long::sum);
                RecordedClass c = e.getClass("objectClass");
                byType.merge(c == null ? "?" : c.getName(), w, Long::sum);
            }
        }
        System.out.printf("allocated (sampled weight) %.0f MB%n", total / 1e6);
        final long T = total;
        byPhase.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue(), x.getValue()))
            .forEach(en -> System.out.printf("%6.1f%%  %8.1f MB  %s%n", 100.0 * en.getValue() / T, en.getValue() / 1e6, en.getKey()));
        System.out.println("--- sites (first lite frame)");
        bySite.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue(), x.getValue())).limit(top)
            .forEach(en -> System.out.printf("%6.1f%%  %s%n", 100.0 * en.getValue() / T, en.getKey()));
        System.out.println("--- types");
        byType.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue(), x.getValue())).limit(top)
            .forEach(en -> System.out.printf("%6.1f%%  %s%n", 100.0 * en.getValue() / T, en.getKey()));
    }
}
