import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Asks lite each question of a file and prints {@code <model>/<name> = <the rows, or !! the error>} ({@code !!!} where
 *  the error is none of lite's own: lite broke); ask.sh runs it. The
 *  file is as core's worked answers are, with no answers: `@@seed <model>` (rows `TABLE|value|...`), `@@model <model>`,
 *  `@@q <model> <name> <runtime>`. A name that ends in SQL prints the plan too, one that ends in TRACE where it failed.
 *  With ROWS set, the rows are printed as a worked answer has them, sorted as text, with its value between them. */
public final class Ask {

    public static void main(String[] args) throws Exception {
        Map<String, String> models = new LinkedHashMap<>();
        Map<String, Map<String, List<List<String>>>> seeds = new LinkedHashMap<>();
        List<String[]> questions = new ArrayList<>();
        for (String part : ("\n" + Files.readString(Path.of(args[0]))).split("\n@@")) {
            int end = part.indexOf('\n');
            String[] head = (end < 0 ? part : part.substring(0, end)).trim().split(" +");
            String body = end < 0 ? "" : part.substring(end + 1);
            switch (head[0]) {
                case "model" -> models.put(head[1], body);
                case "seed" -> seeds.put(head[1], rows(body));
                case "q" -> questions.add(new String[] {head[1], head[2], head[3], body.trim()});
                default -> { }
            }
        }
        String open = null;
        String seedFailed = null;
        Sessions.Session session = null;
        for (String[] q : questions) {
            String model = models.get(q[0]);
            if (!q[0].equals(open)) {
                if (session != null) {
                    session.close();
                }
                session = LaneFloor.backend().openSession();
                open = q[0];
                seedFailed = null;
                if (seeds.containsKey(open)) {
                    try {
                        String store = model.substring(model.indexOf("###Relational"));
                        int next = store.indexOf("###", 5);
                        try (Fixture tables = Fixture.on(session)) {
                            tables.seed(Compiler.parseModel(next < 0 ? store : store.substring(0, next)).elements(),
                                    seeds.get(open));
                        }
                    } catch (Throwable t) {
                        seedFailed = "!! SEED " + t.getClass().getSimpleName() + ": "
                                + String.valueOf(t.getMessage()).replaceAll("\\s+", " ");
                    }
                }
            }
            if (seedFailed != null) {
                System.out.println(q[0] + "/" + q[1] + " = " + seedFailed);
                continue;
            }
            String said;
            try {
                List<List<Object>> rows = Lean.run(model, q[3], q[2], session).rows();
                said = System.getenv("ROWS") == null ? rows.toString()
                        : String.join(System.getenv("ROWS"), rows.stream().map(Object::toString).sorted().toList());
            } catch (Throwable t) {
                // lite's own word that it does not do this, or anything else: lite broke
                boolean itsOwn = t instanceof com.legend.error.LegendError
                        || t instanceof com.legend.error.NotImplementedException
                        || t instanceof com.legend.sql.DialectCapability;
                said = (itsOwn ? "!! " : "!!! ") + t.getClass().getSimpleName() + ": "
                        + String.valueOf(t.getMessage()).replaceAll("\\s+", " ");
                if (q[1].endsWith("TRACE")) {
                    said += " at " + Arrays.stream(t.getStackTrace()).limit(30)
                            .map(e -> e.getFileName() + ":" + e.getLineNumber()).toList();
                }
            }
            System.out.println(q[0] + "/" + q[1] + " = " + said);
            if (q[1].endsWith("SQL")) {
                try {
                    System.out.println("  " + Compiler.query(Compiler.compileModel(model), q[3]).plan(q[2]));
                } catch (Throwable t) {
                    System.out.println("  no plan: " + t);
                }
            }
        }
        System.exit(0);
    }

    private static Map<String, List<List<String>>> rows(String body) {
        Map<String, List<List<String>>> out = new LinkedHashMap<>();
        for (String line : body.split("\n")) {
            if (!line.isBlank()) {
                String[] cells = line.split("\\|", -1);
                List<List<String>> table = out.computeIfAbsent(cells[0].trim(), t -> new ArrayList<>());
                if (cells.length > 1) {
                    table.add(Arrays.stream(cells).skip(1).map(String::trim).map(c -> c.equals("null") ? null : c).toList());
                }
            }
        }
        return out;
    }
}
