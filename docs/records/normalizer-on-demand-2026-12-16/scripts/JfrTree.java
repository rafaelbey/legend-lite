import jdk.jfr.consumer.*;
import java.nio.file.*;
import java.util.*;

/** RECORD (2026-12-16, docs/records/normalizer-on-demand-2026-12-16): a call tree from a JFR file's execution samples
 *  on the main thread, rooted at the first frame matching a regex, to a depth, above a share of ALL main-thread
 *  samples; lambdas and stream plumbing folded away with "fold".
 *  {@code java JfrTree.java <file.jfr> <root regex> <depth> <min %> [fold]} */
public class JfrTree {
    static final class Node {
        final String name; int n; final Map<String, Node> kids = new LinkedHashMap<>();
        Node(String name) { this.name = name; }
        Node kid(String k) { return kids.computeIfAbsent(k, Node::new); }
    }

    static boolean plumbing(String n) {
        return n.startsWith("java.util.stream.") || n.contains("$$Lambda") || n.contains("::lambda$")
                || n.startsWith("java.util.Iterator::") || n.startsWith("java.util.Spliterators")
                || n.startsWith("java.util.ArrayList::forEach") || n.startsWith("java.lang.Iterable::forEach")
                || n.startsWith("java.util.Collections$UnmodifiableCollection::forEach");
    }

    public static void main(String[] a) throws Exception {
        Path f = Path.of(a[0]);
        String root = a[1];
        int depth = Integer.parseInt(a[2]);
        double min = Double.parseDouble(a[3]);
        boolean fold = a.length > 4 && a[4].equals("fold");
        Node top = new Node("ROOT");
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
                List<RecordedFrame> frames = st.getFrames();
                List<String> names = new ArrayList<>();
                for (int i = frames.size() - 1; i >= 0; i--) {
                    RecordedMethod m = frames.get(i).getMethod();
                    names.add(m.getType().getName() + "::" + m.getName());
                }
                int start = -1;
                for (int i = 0; i < names.size(); i++) {
                    if (names.get(i).matches(root)) { start = i; break; }
                }
                if (start < 0) continue;
                Node cur = top.kid(names.get(start));
                cur.n++;
                String prev = names.get(start);
                for (int i = start + 1; i < names.size(); i++) {
                    String n = names.get(i);
                    if (fold && plumbing(n)) continue;
                    if (n.equals(prev)) continue;   // direct recursion folded
                    cur = cur.kid(n);
                    cur.n++;
                    prev = n;
                }
            }
        }
        System.out.println("main-thread samples " + total);
        for (Node n : top.kids.values()) print(n, 0, depth, min, total);
    }

    static void print(Node n, int d, int depth, double min, int total) {
        double pct = 100.0 * n.n / total;
        if (pct < min) return;
        System.out.printf("%s%5.1f%%  %s%n", "  ".repeat(d), pct, n.name);
        if (d + 1 >= depth) return;
        List<Node> ks = new ArrayList<>(n.kids.values());
        ks.sort((x, y) -> y.n - x.n);
        for (Node k : ks) print(k, d + 1, depth, min, total);
    }
}
