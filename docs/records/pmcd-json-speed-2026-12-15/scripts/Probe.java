package probe;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.teavm.jso.JSExport;

/**
 * RECORD (2026-12-16, docs/records/pmcd-json-speed-2026-12-15, round 2): what {@code String.equals} costs in a
 * WebAssembly module (TeaVM 0.15.0), and what a map lookup by a distinct equal key costs; and whether a string built
 * at run time, or handed in from JavaScript, is the literal once interned ({@link #internCheck}'s bits). Built by
 * TeaVM's compile tool ({@code //tools/teavm:compile}, {@code probe.Probe} its entry) from this class alone, against
 * the class library with lite's corrections ({@code //third_party/teavm_classlib:fixes}): once without the corrected
 * {@code TString} ("stock"), once with it first on the class path ("fast"); run by probe.mjs.
 */
public final class Probe {
    private Probe() {
    }

    private static Object sink;

    /** 1 when a string built from characters, interned, is the literal "_type" itself (and so on, bitwise). */
    @JSExport
    public static int internCheck(String fromJs) {
        int r = 0;
        String built = new String(new char[] {'_', 't', 'y', 'p', 'e'});
        if (built.intern() == "_type") r |= 1;
        if (fromJs.intern() == "_type") r |= 2;
        String later = new String(new char[] {'p', 'r', 'o', 'b', 'e', 'X'});
        String li = later.intern();
        if (li == later) r |= 4;           // a new string interned is itself
        if ("probeX" == li) r |= 8;        // ... and a literal of it used after is the same instance
        if (built != "_type") r |= 16;     // the built one is a distinct instance
        return r;
    }

    private static String make(int len, char last) {
        char[] c = new char[len];
        for (int i = 0; i < len; i++) c[i] = (char) ('a' + (i % 26));
        c[len - 1] = last;
        return new String(c);
    }

    /** n equals of two distinct equal strings of len characters; the ms. */
    @JSExport
    public static double timeEquals(int n, int len, int identical) {
        String a = make(len, 'z');
        String b = identical != 0 ? a : make(len, 'z');
        int hits = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            if (a.equals(b)) hits++;
        }
        long t1 = System.nanoTime();
        sink = hits;
        return (t1 - t0) / 1e6;
    }

    /** n lookups in a map of 12 keys, by a distinct equal key or by the key itself; the ms. */
    @JSExport
    public static double timeMapGet(int n, int identical, int linked) {
        String[] keys = {"_type", "name", "package", "properties", "multiplicity", "genericType", "rawType",
            "fullPath", "lowerBound", "upperBound", "stereotypes", "taggedValues"};
        Map<String, Object> m = linked != 0 ? new LinkedHashMap<>() : new HashMap<>();
        for (String k : keys) m.put(new String(k.toCharArray()), k);
        String[] probes = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            probes[i] = identical != 0 ? findKey(m, keys[i]) : keys[i];
        }
        int hits = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            if (m.get(probes[i % probes.length]) != null) hits++;
        }
        long t1 = System.nanoTime();
        sink = hits;
        return (t1 - t0) / 1e6;
    }

    private static String findKey(Map<String, Object> m, String k) {
        for (String key : m.keySet()) if (key.equals(k)) return key;
        throw new IllegalStateException(k);
    }

    /** n interns of one of 17 thousand distinct strings (each made once); the ms. */
    @JSExport
    public static double timeIntern(int distinct) {
        String[] s = new String[distinct];
        for (int i = 0; i < distinct; i++) s[i] = ("model::pkg" + (i % 97) + "::Class" + i);
        long t0 = System.nanoTime();
        int h = 0;
        for (int i = 0; i < distinct; i++) h += s[i].intern().length();
        long t1 = System.nanoTime();
        sink = h;
        return (t1 - t0) / 1e6;
    }

    public static void main(String[] args) {
    }
}
