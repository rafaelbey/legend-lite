// RECORD (docs/records/mapping-compile-2026-12-25): legend-engine's half of bench-json.sh, on the class path of //tools/engine-runner:compile_all_bench.
import com.fasterxml.jackson.databind.ObjectMapper; import java.nio.file.*; import java.util.*;
import org.finos.legend.engine.language.pure.compiler.Compiler; import org.finos.legend.engine.language.pure.grammar.from.PureGrammarParser;
import org.finos.legend.engine.protocol.pure.v1.PureProtocolObjectMapperFactory; import org.finos.legend.engine.protocol.pure.v1.model.context.*;
import org.finos.legend.engine.shared.core.ObjectMapperFactory; import org.finos.legend.engine.shared.core.deployment.DeploymentMode;
/** legend-engine on a model in JSON, as its server takes one: write <model.pure> <out.json> (its own parser and its server's mapper, no source
 *  information), or time <model.json> <runs>: the JSON read by the server's mapper, then compiled. The run's number goes into the section index's name. */
public final class EngineJson {
    static final ObjectMapper MAPPER = ObjectMapperFactory.withStandardConfigurations(PureProtocolObjectMapperFactory.withPureProtocolExtensions(new ObjectMapper()));
    static String ofRun(String json, int r) { String head = "\"_type\":\"sectionIndex\",\"name\":\"SectionIndex"; int at = json.indexOf(head) + head.length(); return json.substring(0, at) + r + json.substring(at); }
    public static void main(String[] a) throws Exception {
        if (a[0].equals("write")) { PureModelContextData d = PureGrammarParser.newInstance().parseModel(Files.readString(Path.of(a[1])), "", 0, 0, false); String j = MAPPER.writeValueAsString(d); Files.writeString(Path.of(a[2]), j); System.out.println("WROTE " + j.length() + " chars, " + d.getElements().size() + " elements, source information " + j.contains("\"sourceInformation\"") + ", starts " + j.substring(0, 60)); return; }
        String json = Files.readString(Path.of(a[1])); int runs = Integer.parseInt(a[2]); double[] read = new double[runs], comp = new double[runs]; String error = "";
        for (int r = 0; r < runs; r++) { String run = ofRun(json, r); long t0 = System.nanoTime(); PureModelContext c = MAPPER.readValue(run, PureModelContext.class); long t1 = System.nanoTime(); try { Compiler.compile((PureModelContextData) c, DeploymentMode.TEST, null); } catch (RuntimeException e) { error = String.valueOf(e.getMessage()); } long t2 = System.nanoTime(); read[r] = (t1 - t0) / 1e6; comp[r] = (t2 - t1) / 1e6; }
        double[] all = new double[runs]; for (int r = 0; r < runs; r++) all[r] = read[r] + comp[r];
        System.out.printf(Locale.ROOT, "median %.1f fastest %.1f first %.0f read %.1f compile %.1f %s%n", med(all, runs / 2), min(all, runs / 2), all[0], med(read, runs / 2), med(comp, runs / 2), error.isEmpty() ? "ok" : "ERR " + error);
        System.exit(0);
    }
    static double med(double[] v, int from) { double[] s = Arrays.copyOfRange(v, from, v.length); Arrays.sort(s); return s[s.length / 2]; }
    static double min(double[] v, int from) { double[] s = Arrays.copyOfRange(v, from, v.length); Arrays.sort(s); return s[0]; }
}
