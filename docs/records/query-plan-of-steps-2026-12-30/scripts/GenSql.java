import com.legend.Compiler; import java.nio.file.*;
/** GenSql <model> <runtime> <queries.tsv> <out dir>: writes each line's SQL to <out dir>/<line no>.sql, or its refusal to .err. */
public class GenSql { public static void main(String[] a) throws Exception {
    var ctx = Compiler.compileModel(Files.readString(Path.of(a[0]))); Files.createDirectories(Path.of(a[3])); int i = 0;
    for (String l : Files.readAllLines(Path.of(a[2]))) { String[] p = l.split("\t", 3); i++;
        try { Files.writeString(Path.of(a[3], i + ".sql"), Compiler.query(ctx, p[2]).plan(a[1]).sql()); }
        catch (Throwable t) { Files.writeString(Path.of(a[3], i + ".err"), String.valueOf(t)); } }
} }
