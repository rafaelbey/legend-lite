import jdk.jfr.consumer.*;
import java.nio.file.*;
import java.util.*;

/** RECORD (2026-12-16, docs/records/normalizer-on-demand-2026-12-16): inclusive and self shares per method of a JFR
 *  file's execution samples on the main thread (NormBench's profile mode writes the file). Run with the JDK that wrote
 *  it: {@code java JfrIncl.java <file.jfr> <top N> [name regex]}. */
public class JfrIncl {
    public static void main(String[] a) throws Exception {
        Path f = Path.of(a[0]);
        int top = Integer.parseInt(a[1]);
        String only = a.length > 2 ? a[2] : "";
        Map<String, Integer> incl = new HashMap<>(), self = new HashMap<>();
        int total = 0;
        try (RecordingFile rf = new RecordingFile(f)) {
            while (rf.hasMoreEvents()) {
                RecordedEvent e = rf.readEvent();
                if (!e.getEventType().getName().equals("jdk.ExecutionSample")) continue;
                RecordedThread t = e.getThread("sampledThread");
                if (t == null || !"main".equals(t.getJavaName())) continue;
                RecordedStackTrace st = e.getStackTrace();
                if (st == null) continue;
                total++;
                Set<String> seen = new HashSet<>();
                List<RecordedFrame> frames = st.getFrames();
                for (int i = 0; i < frames.size(); i++) {
                    RecordedMethod m = frames.get(i).getMethod();
                    String n = m.getType().getName() + "::" + m.getName();
                    if (i == 0) self.merge(n, 1, Integer::sum);
                    if (seen.add(n)) incl.merge(n, 1, Integer::sum);
                }
            }
        }
        System.out.println("samples " + total);
        final int T = total;
        List<Map.Entry<String, Integer>> l = new ArrayList<>(incl.entrySet());
        l.sort((x, y) -> y.getValue() - x.getValue());
        int k = 0;
        for (var en : l) {
            if (!only.isEmpty() && !en.getKey().matches(only)) continue;
            if (k++ >= top) break;
            System.out.printf("%6.1f%% incl %6.1f%% self  %s%n", 100.0 * en.getValue() / T,
                    100.0 * self.getOrDefault(en.getKey(), 0) / T, en.getKey());
        }
    }
}
