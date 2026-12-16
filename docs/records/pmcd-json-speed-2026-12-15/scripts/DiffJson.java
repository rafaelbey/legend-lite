import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

/**
 * RECORD (2026-12-15, docs/records/pmcd-json-speed-2026-12-15): the JSON parser at main e8998ac9 (package oldjson)
 * against this change's, on every .json file under a directory and its truncations, one-character edits and insertions,
 * 300,000 random small documents and targeted cases: the same compact text, or the same refusal (its class and
 * message), in every case. Run from the repository's root, in an empty directory d:
 *   mkdir -p d/src/oldjson d/src/com/legend/json d/src/com/legend/base
 *   git show e8998ac9:json/src/main/java/com/legend/json/Json.java \
 *     | sed 's/^package com.legend.json;/package oldjson;/' > d/src/oldjson/Json.java
 *   cp json/src/main/java/com/legend/json/Json.java d/src/com/legend/json/
 *   cp base/src/main/java/com/legend/base/Nullable.java d/src/com/legend/base/
 *   cp docs/records/pmcd-json-speed-2026-12-15/scripts/DiffJson.java d/src/
 *   javac -d d/out $(find d/src -name '*.java') && java -cp d/out DiffJson <directory>
 */
public class DiffJson {
    static String oldParse(String s, int depth) {
        try { return "OK " + oldjson.Json.toCompact(oldjson.Json.parse(s, new oldjson.Json.Config(depth))); }
        catch (RuntimeException e) { return "ERR " + e.getClass().getName() + ": " + e.getMessage(); }
    }
    static String newParse(String s, int depth) {
        try { return "OK " + com.legend.json.Json.toCompact(com.legend.json.Json.parse(s, new com.legend.json.Json.Config(depth))); }
        catch (RuntimeException e) { return "ERR " + e.getClass().getName() + ": " + e.getMessage(); }
    }
    static int cases, diffs;
    static void check(String what, String s, int depth) {
        cases++;
        String a = oldParse(s, depth), b = newParse(s, depth);
        if (!a.equals(b)) {
            if (diffs++ < 15) {
                System.out.println("DIFF " + what + "\n  input: " + (s.length() > 200 ? s.substring(0, 200) + "..." : s)
                        + "\n  old: " + (a.length() > 300 ? a.substring(0, 300) : a) + "\n  new: " + (b.length() > 300 ? b.substring(0, 300) : b));
            }
        }
    }
    public static void main(String[] args) throws Exception {
        List<Path> files;
        try (Stream<Path> w = Files.walk(Path.of(args[0]))) {
            files = w.filter(p -> p.toString().endsWith(".json") && !p.toString().contains("/bazel-") && !p.toString().contains("/node_modules/") && !p.toString().contains("/.git/"))
                    .filter(Files::isRegularFile).collect(Collectors.toList());
        }
        Random rnd = new Random(42);
        String alphabet = "{}[]:,\"\\/ \t\n\r0123456789-+.eEtrufalsn\u0000\u001f\u00e9\u0663\u2028abcxyz";
        for (Path f : files) {
            String s;
            try { s = Files.readString(f, StandardCharsets.UTF_8); } catch (Exception e) { continue; }
            check(f.toString(), s, 4096);
            check(f + " depth64", s, 64);
            // mutations: truncations and single-character edits
            int n = Math.min(s.length(), 20000);
            for (int k = 0; k < 40 && n > 0; k++) {
                String t = s.substring(0, rnd.nextInt(n + 1));
                check(f + " trunc", t, 4096);
                int at = rnd.nextInt(n);
                char c = alphabet.charAt(rnd.nextInt(alphabet.length()));
                String m = s.substring(0, at) + c + s.substring(at + 1, Math.min(s.length(), n));
                check(f + " edit@" + at, m, 4096);
                String ins = s.substring(0, at) + c + s.substring(at, Math.min(s.length(), n));
                check(f + " ins@" + at, ins, 4096);
            }
        }
        // random small documents, valid and not
        for (int k = 0; k < 300000; k++) {
            StringBuilder b = new StringBuilder();
            int len = rnd.nextInt(30);
            for (int i = 0; i < len; i++) b.append(alphabet.charAt(rnd.nextInt(alphabet.length())));
            check("random", b.toString(), 8);
        }
        // targeted: escapes, unicode, numbers, duplicates, deep nesting, long strings, many distinct keys
        String[] targeted = {
            "\"a\\u0041\\n\\\"b\"", "\"\\u+041\"", "\"\\u-041\"", "\"\\uZZZZ\"", "\"\\u00\"", "\"abc", "\"a\\", "\"a\u0001\"",
            "{\"a\":1,\"a\":2,\"b\":3}", "{\"x\":{\"a\":1},\"x\":[1,2]}", "[1,2,3,4,5,6,7]", "[[],[[]],{}]", "{}", "[]", " [ ] ", "{ }",
            "-0", "0", "-0.0", "1e5", "1E+5", "1.5e-3", "01", "-", "-a", "1.", "1e", "123456789012345678", "-123456789012345678",
            "1234567890123456789", "9223372036854775807", "9223372036854775808", "-9223372036854775808", "-9223372036854775809",
            "18446744073709551614", "1\u0663", "\u0663", "0\u0663", "1.\u0663", "1e\u0663", "true", "false", "null", "tru", "nul", "[true,false,null]",
            "{\"" + "k".repeat(70) + "\":\"" + "v".repeat(70) + "\"}", "[" + "[".repeat(70) + "]".repeat(70) + "]",
        };
        for (String t : targeted) { check("targeted", t, 64); check("targeted depth3", t, 3); }
        StringBuilder many = new StringBuilder("{");
        for (int i = 0; i < 20000; i++) { if (i > 0) many.append(','); many.append("\"key").append(i).append("\":\"val").append(i % 7000).append('"'); }
        many.append('}');
        check("many distinct keys", many.toString(), 64);
        System.out.println("files " + files.size() + ", cases " + cases + ", diffs " + diffs);
    }
}
