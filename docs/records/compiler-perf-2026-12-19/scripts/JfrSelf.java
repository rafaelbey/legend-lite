import jdk.jfr.consumer.*;
import java.nio.file.*;
import java.util.*;

/** RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): self time by method on the main thread, optionally only for samples whose stack contains a
 *  frame matching a regex (a phase): {@code java JfrSelf.java <file.jfr> <top> [phase regex]}. */
public class JfrSelf {
    public static void main(String[] a) throws Exception {
        Path f = Path.of(a[0]);
        int top = Integer.parseInt(a[1]);
        String phase = a.length > 2 ? a[2] : null;
        Map<String, Integer> self = new HashMap<>();
        int total = 0, inPhase = 0;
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
                if (phase != null) {
                    boolean in = false;
                    for (RecordedFrame fr : frames) {
                        RecordedMethod m = fr.getMethod();
                        if ((m.getType().getName() + "::" + m.getName()).matches(phase)) { in = true; break; }
                    }
                    if (!in) continue;
                }
                inPhase++;
                RecordedMethod m = frames.get(0).getMethod();
                self.merge(m.getType().getName() + "::" + m.getName(), 1, Integer::sum);
            }
        }
        System.out.printf("samples %d, in phase %d (%.1f%%)%n", total, inPhase, 100.0 * inPhase / total);
        List<Map.Entry<String, Integer>> l = new ArrayList<>(self.entrySet());
        l.sort((x, y) -> y.getValue() - x.getValue());
        for (int i = 0; i < Math.min(top, l.size()); i++) {
            System.out.printf("%6.1f%% of route %6.1f%% of phase  %s%n", 100.0 * l.get(i).getValue() / total,
                    100.0 * l.get(i).getValue() / inPhase, l.get(i).getKey());
        }
    }
}
