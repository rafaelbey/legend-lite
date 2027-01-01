// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.Compiler;
import com.legend.error.LegendCompileException;
import com.legend.javaclasses.JavaClassFiles;
import com.legend.javaclasses.JavaClassGenerator;
import com.legend.javaclasses.JavaClassOptions;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * {@code legend-lite generate-java}: Java classes from a model's classes and enumerations, written under a folder for
 * a person's own Java project. A build runs it as a step; {@code --check} makes it a build's test that the folder is
 * up to date.
 */
final class GenerateJavaCommand {

    static final int WRITTEN = 0;
    static final int REFUSED = 1;
    static final int NOT_UNDERSTOOD = 2;

    private static final String USAGE = """
            legend-lite generate-java --model PATH... --out FOLDER [--check] [--clean] [--config FILE] [OPTION VALUE]...
              --model PATH...   the model: .pure files, and folders whose .pure files are all read
              --out FOLDER      where the Java files go, each under its package's folders
              --check           write nothing; exit with 1 where the folder is not what would be written
              --clean           also remove the files written there before that are not written now
              --config FILE     options from a properties file (style=immutable); one on the command line overrides it
            Writes a file for each class and enumeration, and nothing at all where any class is refused. A file that is
            there and that this command did not write is never written over.
            Exits with 0 where the files are written (or, with --check, up to date), 1 where a class is refused, the
            model does not compile or the folder is not up to date, 2 where this command line is wrong.
            The options, each with its values and, in brackets, its value where nothing sets it:
            """;

    private GenerateJavaCommand() {
    }

    /** Whether {@code args} ask for Java classes: the command's word is the first. */
    static boolean asked(String[] args) {
        return args.length > 0 && args[0].equals("generate-java");
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        int code = NOT_UNDERSTOOD;
        String why;
        try {
            List<Path> models = new ArrayList<>();
            Map<String, String> settings = new LinkedHashMap<>();
            Map<String, String> fromFile = new LinkedHashMap<>();
            Path folder = null;
            boolean check = false;
            boolean clean = false;
            for (int i = 1; i < args.length; i++) {
                String arg = args[i];
                if (arg.equals("--help")) {
                    out.print(USAGE);
                    out.print(JavaClassOptions.help());
                    return WRITTEN;
                } else if (arg.equals("--check")) {
                    check = true;
                } else if (arg.equals("--clean")) {
                    clean = true;
                } else if (arg.equals("--model")) {
                    while (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                        models.add(Path.of(args[++i]));
                    }
                } else if (arg.startsWith("--") && i + 1 < args.length) {
                    String value = args[++i];
                    switch (arg) {
                        case "--out" -> folder = Path.of(value);
                        case "--config" -> fromFile.putAll(properties(Path.of(value)));
                        default -> settings.put(arg.substring(2), value);
                    }
                } else {
                    throw new IllegalArgumentException("'" + arg + "' is not understood");
                }
            }
            if (models.isEmpty() || folder == null) {
                throw new IllegalArgumentException("--model and --out are both needed");
            }
            fromFile.putAll(settings);
            JavaClassOptions options = JavaClassOptions.of(fromFile);
            code = REFUSED;
            Map<String, String> files = JavaClassGenerator.generate(Compiler.compileModel(sources(models)), options);
            JavaClassFiles.Outcome done = JavaClassFiles.write(folder, files, check, clean);
            out.println((check ? "would write " : "wrote ") + done.written().size() + ", unchanged "
                    + done.unchanged().size() + (check ? ", would remove " : ", removed ") + done.removed().size());
            if (check && !done.upToDate()) {
                done.written().forEach(path -> err.println("not up to date: " + path));
                done.removed().forEach(path -> err.println("no longer written: " + path));
                return REFUSED;
            }
            return WRITTEN;
        } catch (IOException | UncheckedIOException e) {
            why = e.toString();
        } catch (LegendCompileException | IllegalArgumentException e) {
            why = String.valueOf(e.getMessage());
        }
        err.println("ERROR: " + why + (code == NOT_UNDERSTOOD ? " (legend-lite generate-java --help)" : ""));
        return code;
    }

    private static Map<String, String> properties(Path file) throws IOException {
        Properties read = new Properties();
        try (Reader in = Files.newBufferedReader(file)) {
            read.load(in);
        }
        Map<String, String> out = new LinkedHashMap<>();
        read.stringPropertyNames().stream().sorted().forEach(name -> out.put(name, read.getProperty(name)));
        return out;
    }

    private static List<Compiler.ModelSource> sources(List<Path> models) throws IOException {
        List<Compiler.ModelSource> sources = new ArrayList<>();
        for (Path model : models) {
            if (Files.isDirectory(model)) {
                try (Stream<Path> all = Files.walk(model)) {
                    for (Path file : all.filter(p -> p.toString().endsWith(".pure")).sorted().toList()) {
                        sources.add(new Compiler.ModelSource(file.toString(), Files.readString(file)));
                    }
                }
            } else {
                sources.add(new Compiler.ModelSource(model.toString(), Files.readString(model)));
            }
        }
        return sources;
    }
}
