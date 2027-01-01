// RECORD (docs/records/mapping-compile-2026-12-25): the JVM half of bench.sh and bench-json.sh.
import java.nio.file.*; import java.util.*;
/** One build of lite, one door, one model, in a process of its own: OneCheck <lite|engine> <model> <runs>. Each run's text
 *  differs by a comment; the first half of the runs warms up. */
public final class OneCheck {
    static String quote(String s) { StringBuilder b = new StringBuilder(s.length() + s.length() / 16).append('"'); for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); switch (c) { case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\"); case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t"); default -> { if (c < 32) b.append(String.format("\\u%04x", (int) c)); else b.append(c); } } } return b.append('"').toString(); }
    /** The model's JSON with the run's number in its section index's name: a text of the run's own, the same model. */
    static String ofRun(String json, int r) { String head = "\"_type\":\"sectionIndex\",\"name\":\"SectionIndex"; int at = json.indexOf(head) + head.length(); return json.substring(0, at) + r + json.substring(at); }
    public static void main(String[] a) throws Exception {
        String text = Files.readString(Path.of(a[1])); int runs = Integer.parseInt(a[2]); double[] ms = new double[runs]; String[] last = new String[1];
        Thread t = new Thread(null, () -> { for (int r = 0; r < runs; r++) { String run = a[0].equals("json") ? "" : quote(text + "\n// run " + r + "\n");
            String body = a[0].equals("json") ? ofRun(text, r) : a[0].equals("lite") ? "{\"model\":" + run + "}" : "{\"_type\":\"text\",\"code\":" + run + "}"; long at = System.nanoTime();
            last[0] = a[0].equals("lite") ? planner.Boundary.modelCheck(body) : String.valueOf(com.legend.edge.wasm.EdgeBoundary.pureV1("/api/pure/v1/compilation/compile", "", body));
            ms[r] = (System.nanoTime() - at) / 1e6; } }, "check", 512L << 20);
        t.start(); t.join(); double first = ms[0]; double[] s = Arrays.copyOfRange(ms, runs / 2, runs); Arrays.sort(s);
        System.out.printf(Locale.ROOT, "median %.1f fastest %.1f first %.0f answer %d %s%n", s[s.length / 2], s[0], first, last[0].length(), last[0].substring(0, Math.min(240, last[0].length())).replace('\n', ' '));
    }
}
