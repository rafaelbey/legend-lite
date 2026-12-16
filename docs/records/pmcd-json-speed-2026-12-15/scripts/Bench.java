package pmcdbench;

import com.legend.json.Json;
import com.legend.protocol.ModelReader;
import com.legend.protocol.Protocol;
import com.legend.protocol.ProtocolUpgrade;
import org.teavm.jso.JSExport;

import java.util.Arrays;
import java.util.function.Supplier;

/** RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): the PMCD JSON path's phases timed, in the
 *  module and on the JVM. Built only by the scratch targets the record's README names, never by the repository's
 *  build. */
public final class Bench {

    private Bench() {
    }

    private static final Json.Config DEEP = new Json.Config(4096);

    private static Object sink;

    private static String time(String name, int reps, Supplier<Object> run) {
        double[] ms = new double[reps];
        for (int i = 0; i < reps; i++) {
            long t = System.nanoTime();
            sink = run.get();
            ms[i] = (System.nanoTime() - t) / 1e6;
        }
        double[] sorted = ms.clone();
        Arrays.sort(sorted);
        StringBuilder all = new StringBuilder();
        for (double m : ms) {
            all.append(Math.round(m)).append(' ');
        }
        return pad(name) + " min " + Math.round(sorted[0]) + " ms, median " + Math.round(sorted[reps / 2])
                + " ms   [" + all.toString().trim() + "]\n";
    }

    private static String pad(String s) {
        StringBuilder b = new StringBuilder(s);
        while (b.length() < 18) {
            b.append(' ');
        }
        return b.toString();
    }

    /** The phases of reading and compiling {@code pmcd} (a PureModelContextData's JSON). */
    @JSExport
    public static String phases(String pmcd, int reps, String which) {
        StringBuilder out = new StringBuilder();
        Json.Node parsed = Json.parse(pmcd, DEEP);
        Protocol.PureModelContextData model = ModelReader.read(parsed);
        if (which.contains("parse")) {
            out.append(time("Json.parse", reps, () -> Json.parse(pmcd, DEEP)));
        }
        if (which.contains("upgrade")) {
            out.append(time("upgrade", reps, () -> ProtocolUpgrade.upgrade(parsed)));
        }
        if (which.contains("read")) {
            out.append(time("ModelReader.read", reps, () -> ModelReader.read(parsed)));
        }
        if (which.contains("both")) {
            out.append(time("parse+read", reps, () -> ModelReader.read(Json.parse(pmcd, DEEP))));
        }
        if (which.contains("model")) {
            out.append(time("compileModel", reps, () -> com.legend.Compiler.compileModel(model)));
        }
        if (which.contains("failures")) {
            out.append(time("compileFailures", reps, () -> com.legend.Compiler.compileFailures(model,
                    com.legend.compiler.spec.edition.Edition.ENGINE)));
        }
        if (which.contains("compose")) {
            out.append(time("compose", reps, () -> com.legend.protocol.ModelComposer.model(model,
                    com.legend.protocol.PureComposer.Style.STANDARD)));
        }
        return out.toString();
    }

    /** TeaVM's entry point: nothing on load. */
    public static void main(String[] args) {
    }
}
