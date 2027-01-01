import jdk.jfr.consumer.*;
import java.nio.file.*;
import java.util.*;

/** RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): for samples whose leaf matches a regex, the chains of its callers up to a depth, counted:
 *  {@code java JfrCallers.java <file.jfr> <leaf regex> <depth> <top> [phase regex]}. */
public class JfrCallers {
    public static void main(String[] a) throws Exception {
        Path f = Path.of(a[0]);
        String leaf = a[1];
        int depth = Integer.parseInt(a[2]);
        int top = Integer.parseInt(a[3]);
        String phase = a.length > 4 ? a[4] : null;
        Map<String, Integer> chains = new HashMap<>();
        int total = 0, hit = 0;
        try (RecordingFile rf = new RecordingFile(f)) {
            while (rf.hasMoreEvents()) {
                RecordedEvent e = rf.readEvent();
                if (!e.getEventType().getName().equals("jdk.ExecutionSample")) continue;
                RecordedThread t = e.getThread("sampledThread");
                if (t == null || !"main".equals(t.getJavaName())) continue;
                RecordedStackTrace st = e.getStackTrace();
                if (st == null) continue;
                total++;
                List<RecordedFrame> frames = st.getFrames();
                List<String> names = new ArrayList<>();
                for (RecordedFrame fr : frames) names.add(fr.getMethod().getType().getName() + "::" + fr.getMethod().getName());
                if (!names.get(0).matches(leaf)) continue;
                if (phase != null && names.stream().noneMatch(n -> n.matches(phase))) continue;
                hit++;
                StringBuilder sb = new StringBuilder();
                int d = 0;
                for (int i = 1; i < names.size() && d < depth; i++) {
                    String n = names.get(i);
                    if (n.contains("$$Lambda") || n.startsWith("java.util.stream.")) continue;
                    sb.append(d == 0 ? "" : " <- ").append(n.replaceAll("^.*\\.", ""));
                    d++;
                }
                chains.merge(sb.toString(), 1, Integer::sum);
            }
        }
        System.out.printf("samples %d, leaf matched %d (%.1f%%)%n", total, hit, 100.0 * hit / total);
        List<Map.Entry<String, Integer>> l = new ArrayList<>(chains.entrySet());
        l.sort((x, y) -> y.getValue() - x.getValue());
        for (int i = 0; i < Math.min(top, l.size()); i++) {
            System.out.printf("%6.2f%%  %s%n", 100.0 * l.get(i).getValue() / total, l.get(i).getKey());
        }
    }
}
