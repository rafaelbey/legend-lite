import com.legend.Compiler; import com.legend.compiler.element.ModelContext;
import java.nio.file.*; import java.util.*;

/** AB <model.pure> <runtime> <queries.tsv> <warm s> <measure s>: plans the file's queries round-robin; prints the mean ms of each and of all. */
public class AB {
    public static void main(String[] a) throws Exception {
        ModelContext ctx = Compiler.compileModel(Files.readString(Path.of(a[0])));
        List<String> qs = new ArrayList<>(), names = new ArrayList<>();
        for (String l : Files.readAllLines(Path.of(a[2]))) { String[] p = l.split("\t", 3); names.add(p[0]); qs.add(p[2]); }
        long end = System.nanoTime() + Long.parseLong(a[3]) * 1_000_000_000L;
        while (System.nanoTime() < end) { for (String q : qs) { Compiler.query(ctx, q).plan(a[1]); } }
        long[] ns = new long[qs.size()]; int rounds = 0; end = System.nanoTime() + Long.parseLong(a[4]) * 1_000_000_000L;
        while (System.nanoTime() < end) {
            for (int i = 0; i < qs.size(); i++) { long t = System.nanoTime(); Compiler.query(ctx, qs.get(i)).plan(a[1]); ns[i] += System.nanoTime() - t; }
            rounds++;
        }
        StringBuilder b = new StringBuilder(); double all = 0;
        for (int i = 0; i < qs.size(); i++) { double ms = ns[i] / 1e6 / rounds; all += ms; b.append(String.format("%.3f\t", ms)); }
        System.out.println(String.format("%.3f\t", all / qs.size()) + b);
    }
}
