package pmcdbench;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): Bench's phases on the JVM. */
public final class BenchJvm {
    private BenchJvm() {
    }

    public static void main(String[] args) throws Exception {
        String pmcd = Files.readString(Path.of(args[0]), StandardCharsets.UTF_8);
        int reps = Integer.parseInt(args[1]);
        String which = args[2];
        // a JIT's warm-up, then the measured rounds
        Bench.phases(pmcd, Math.max(2, reps), which);
        System.out.print(Bench.phases(pmcd, reps, which));
    }
}
