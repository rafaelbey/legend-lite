import com.legend.Compiler; import com.legend.compiler.spec.typed.DirectPlan; import java.nio.file.*; import java.util.*;
/** DirectBench <model> <runtime> <queries.tsv> <out dir> [rounds]: each query's SQL, then the time of each stage's two ways. */
public class DirectBench { public static void main(String[] a) throws Exception {
    var ctx = Compiler.compileModel(Files.readString(Path.of(a[0]))); Files.createDirectories(Path.of(a[3]));
    int rounds = a.length > 4 ? Integer.parseInt(a[4]) : 0; int i = 0;
    for (String l : Files.readAllLines(Path.of(a[2]))) { String[] p = l.split("\t", 3); i++;
        try { DirectPlan.COUNT[0] = 0; String sql = Compiler.query(ctx, p[2]).plan(a[1]).sql(); Files.writeString(Path.of(a[3], i + ".sql"), sql);
            String how = DirectPlan.COUNT[0] > 0 ? "facts" : "tree";
            if (rounds == 0) { System.out.println(p[0] + "\t" + how); continue; }
            for (int r = 0; r < rounds; r++) Compiler.query(ctx, p[2]).plan(a[1]);
            Arrays.fill(DirectPlan.NANOS, 0); Arrays.fill(DirectPlan.LOWER, 0); DirectPlan.COUNT[0] = 0; long t0 = System.nanoTime();
            for (int r = 0; r < rounds; r++) Compiler.query(ctx, p[2]).plan(a[1]);
            double whole = (System.nanoTime() - t0) / 1e3 / rounds; int n = Math.max(1, DirectPlan.COUNT[0]);
            System.out.printf("%s\t%s\twhole plan %.0f us\tclass to table: stage %.0f us, facts %.0f us\tsteps: from tree %.0f us, from facts %.0f us%n",
                p[0], how, whole, DirectPlan.NANOS[0] / 1e3 / n, DirectPlan.NANOS[1] / 1e3 / n, DirectPlan.LOWER[0] / 1e3 / n, DirectPlan.LOWER[1] / 1e3 / n); }
        catch (Throwable t) { Files.writeString(Path.of(a[3], i + ".err"), String.valueOf(t)); System.out.println(p[0] + "\tERROR " + String.valueOf(t).replaceAll("\\s+", " ").substring(0, Math.min(200, String.valueOf(t).length()))); } }
} }
