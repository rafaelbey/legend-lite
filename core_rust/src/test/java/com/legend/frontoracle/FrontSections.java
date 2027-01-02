// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.frontoracle;

import com.legend.json.Json;
import com.legend.parser.ParseException;
import com.legend.parser.PmcdParser;
import com.legend.protocol.Protocol;
import com.legend.protocol.SourceInfo;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * THE SECTIONS DOOR'S ANSWERS (the Rust port's stage G, step G5, round 2: the parser gate's items 1 and 2): every
 * question of a front question set that carries the ask {@code ["pmcd","LEGEND_ENGINE"]} asked of
 * {@link PmcdParser#parseSections(String)} -- the entry main's suite calls beside the model door, at the engine's
 * dialect -- and its answer's canonical form hashed: one line per such question, in the question file's order,
 * {@code the question's sha, the form's SHA-256, A or E} (rust/oracles/front/sections.tsv.zst and
 * suite-sections.tsv.zst, MANIFEST.tsv; {@code //rust/lite-front:front_parser_differential_test}'s {@code sections}
 * cases hold the Rust door {@code lite_front::probes::sections} to them).
 *
 * <p>The form is made of main's {@code List<DocSection>} alone: {@code A}, then per section a line
 * {@code S, the parser name, the imports, the span} and per element of the section a line {@code E, the path (null
 * where the engine's walkers register none), the element} -- each field in the record codec ({@link RecordCodec}; an
 * element tagged, as {@code Protocol.Element} is sealed), tab separated; a {@code DocElement}'s {@code kind} is its
 * element's class or the dumper fails. An error is {@link FrontAnswers#canonical}'s {@code E} line. Hashed as the
 * string's UTF-16 units, little-endian.
 *
 * <p>A tool, run on the class path whose answers are wanted: main's jars (the flag {@code //core_rust:swap} unset) for
 * the frozen file, the overlay ahead of them for what the shim's callers receive.
 *
 * <pre>java -Xss512m -cp CLASSPATH com.legend.frontoracle.FrontSections QUESTIONS.jsonl OUT.tsv [FORMS_DIR sha...]</pre>
 * With {@code FORMS_DIR} and question shas, each named question's whole form is written there as
 * {@code sections.LEGEND_ENGINE.<sha>.java.txt} (the evidence of a listed difference).
 */
public final class FrontSections {

    private FrontSections() {
    }

    public static void main(String[] args) throws Exception {
        Path questions = Path.of(args[0]);
        Path out = Path.of(args[1]);
        Path forms = args.length > 2 ? Path.of(args[2]) : null;
        Set<String> shown = new HashSet<>(List.of(args).subList(Math.min(3, args.length), args.length));
        Exception[] failed = new Exception[1];
        // the codec recurses through deep records: the whole pass on one deep-stack thread
        Thread t = new Thread(null, () -> {
            try {
                run(questions, out, forms, shown);
            } catch (Exception e) {
                failed[0] = e;
            } catch (Error e) {
                // an Error on the worker (RecordCodec.Unwritable; a stack overflow outside an ask) ends the run as a
                // failure too: before stage R the thread died and main exited 0 over a cut-short file
                e.printStackTrace();
                failed[0] = new IllegalStateException("the run died on " + e, e);
            }
        }, "front-sections", 1L << 30);
        t.start();
        t.join();
        if (failed[0] != null) {
            throw failed[0];
        }
    }

    private static void run(Path questions, Path out, Path forms, Set<String> shown) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        RecordCodec codec = new RecordCodec();
        long asked = 0;
        long answered = 0;
        try (BufferedReader in = Files.newBufferedReader(questions, StandardCharsets.UTF_8);
                BufferedWriter w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                Json.Obj o = (Json.Obj) Json.parse(line);
                boolean ask = false;
                for (Json.Node a : ((Json.Arr) o.get("asks")).items()) {
                    List<Json.Node> pair = ((Json.Arr) a).items();
                    ask |= ((Json.Str) pair.get(0)).value().equals("pmcd")
                            && ((Json.Str) pair.get(1)).value().equals("LEGEND_ENGINE");
                }
                if (!ask) {
                    continue;
                }
                String sha = ((Json.Str) o.get("sha")).value();
                String form = form(((Json.Str) o.get("text")).value(), codec);
                asked++;
                boolean a = form.startsWith("A\n");
                answered += a ? 1 : 0;
                w.write(sha + "\t" + HexFormat.of().formatHex(md.digest(form.getBytes(StandardCharsets.UTF_16LE)))
                        + "\t" + (a ? "A" : "E") + "\n");
                if (forms != null && shown.contains(sha)) {
                    Files.writeString(forms.resolve("sections.LEGEND_ENGINE." + sha + ".java.txt"), form,
                            StandardCharsets.UTF_8);
                }
            }
        }
        System.out.printf("[front-sections] %d questions asked of PmcdParser.parseSections (%s): %d answered, %d"
                + " refused%n", asked, PmcdParser.class.getProtectionDomain().getCodeSource().getLocation(), answered,
                asked - answered);
    }

    /** {@code text}'s answer at the sections door, in the canonical form. */
    static String form(String text, RecordCodec codec) {
        List<PmcdParser.DocSection> sections;
        try {
            sections = PmcdParser.parseSections(text);
        } catch (RuntimeException e) {
            String position = e instanceof ParseException pe ? pe.line() + "\t" + pe.column() : "\t";
            return "E\t" + e.getClass().getName() + "\t" + position + "\t"
                    + (e.getMessage() == null ? "null" : e.getMessage());
        }
        Type strings;
        try {
            strings = PmcdParser.DocSection.class.getMethod("imports").getGenericReturnType();
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
        StringBuilder b = new StringBuilder("A\n");
        for (PmcdParser.DocSection s : sections) {
            b.append("S\t").append(codec.write(s.parserName(), String.class)).append('\t')
                    .append(codec.write(s.imports(), strings)).append('\t')
                    .append(codec.write(s.span(), SourceInfo.class)).append('\n');
            for (PmcdParser.DocElement e : s.elements()) {
                if (e.kind() != e.element().getClass()) {
                    throw new IllegalStateException("a DocElement of kind " + e.kind() + " holds a "
                            + e.element().getClass());
                }
                b.append("E\t").append(codec.write(e.path(), String.class)).append('\t')
                        .append(codec.write(e.element(), Protocol.Element.class)).append('\n');
            }
        }
        return b.toString();
    }
}
