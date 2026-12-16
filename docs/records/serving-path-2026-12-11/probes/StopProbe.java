// RECORD (2026-12-12): the program of the second audit of steps 1 and 2 (PR #270), kept as the auditor wrote it
//   (HOMEWORK.md, section 16): the shipped server's stop, as it is reached. Scratch, not built by Bazel:
//   javac -cp server_deploy.jar -d out StopProbe.java; java -cp server_deploy.jar:out StopProbe <stop wait, s>
//   [uninterruptible]; POST /run to the port it prints; kill -TERM the JVM; read its standard error.
import com.legend.server.Transport;
import com.legend.server.jetty.JettyTransport;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;

/** The production stop path, replicated: a transport started, a handler inside that computes (blocked, not reading),
 *  the stop called from a JVM shutdown hook as LegendHttpServer.serve registers it. */
public class StopProbe {
    public static void main(String[] args) throws Exception {
        boolean uninterruptible = args.length > 1 && args[1].equals("uninterruptible");
        // as com.legend.server.jetty.Main does through Logs.oneLine(): one line a record
        System.setProperty("java.util.logging.SimpleFormatter.format", "%1$tFT%1$tT.%1$tL%1$tz %4$s %3$s: %5$s%6$s%n");
        Transport.Limits limits = new Transport.Limits(2, 2, 1 << 20, Duration.ofSeconds(Integer.parseInt(args[0])));
        Transport t = JettyTransport.MAKER.at(new Transport.Listen(InetAddress.getLoopbackAddress(), 0,
                Duration.ofSeconds(20), limits)).bind(exchange -> {
            if (exchange.path().startsWith("/health")) { exchange.whole(200, "ok".getBytes()); return; }
            long until = System.nanoTime() + 60_000_000_000L;
            while (System.nanoTime() < until) {
                try { Thread.sleep(100); } catch (InterruptedException e) {
                    if (!uninterruptible) { System.err.println("PROBE handler interrupted"); throw new java.io.IOException("interrupted"); }
                }
            }
            exchange.whole(200, "done".getBytes());
        }, List.of("/run"), List.of("/health"));
        t.start();
        System.out.println("PORT " + t.port());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            long t0 = System.nanoTime();
            try { t.stop(); System.err.println("PROBE hook: stop() returned after ms=" + (System.nanoTime() - t0) / 1_000_000); }
            catch (Throwable x) { System.err.println("PROBE hook: stop() THREW after ms=" + (System.nanoTime() - t0) / 1_000_000 + " " + x); }
        }));
        Thread.sleep(Long.MAX_VALUE);
    }
}
