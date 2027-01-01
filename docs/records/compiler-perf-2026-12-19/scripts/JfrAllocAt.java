import jdk.jfr.consumer.*;
import java.nio.file.*;
import java.util.*;

/** RECORD (2026-12-19, docs/records/compiler-perf-2026-12-19): allocation samples whose stack has a frame matching a regex: count, weight, object class, and the top 4
 *  frames: {@code java JfrAllocAt.java <file.jfr> <frame regex> <top>}. */
public class JfrAllocAt {
    public static void main(String[] a) throws Exception {
        Map<String, long[]> by = new HashMap<>();
        try (RecordingFile rf = new RecordingFile(Path.of(a[0]))) {
            while (rf.hasMoreEvents()) {
                RecordedEvent e = rf.readEvent();
                if (!e.getEventType().getName().equals("jdk.ObjectAllocationSample")) continue;
                RecordedStackTrace st = e.getStackTrace();
                if (st == null) continue;
                List<RecordedFrame> frames = st.getFrames();
                boolean hit = false;
                for (RecordedFrame fr : frames) if ((fr.getMethod().getType().getName() + "::" + fr.getMethod().getName()).matches(a[1])) hit = true;
                if (!hit) continue;
                StringBuilder sb = new StringBuilder(e.getClass("objectClass").getName());
                for (int i = 0; i < Math.min(5, frames.size()); i++) sb.append(" <- ").append(frames.get(i).getMethod().getName()).append(":").append(frames.get(i).getLineNumber());
                long[] v = by.computeIfAbsent(sb.toString(), k -> new long[2]);
                v[0]++; v[1] += e.getLong("weight");
            }
        }
        by.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[1], x.getValue()[1])).limit(Integer.parseInt(a[2]))
            .forEach(en -> System.out.printf("%6d samples %8.1f MB  %s%n", en.getValue()[0], en.getValue()[1] / 1e6, en.getKey()));
    }
}
