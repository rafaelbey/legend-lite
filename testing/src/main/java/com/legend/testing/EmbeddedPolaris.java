// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A real Apache Polaris, a catalog of Iceberg tables, for a test JVM, as {@link EmbeddedTrino} is a Trino: the pinned
 * server Bazel unpacked ({@code @embedded_polaris}, tools/polaris/polaris.bzl), started once per JVM on this JVM's Java at
 * a free loopback port, all it knows in its memory, and stopped when the JVM exits. A test gives it
 * {@code -Dembedded.polaris.root=$(rlocationpath @embedded_polaris//:polaris/POLARIS_ROOT)} and asks for {@link #shared()}.
 */
public final class EmbeddedPolaris {

    /** Who signs in to it: a server of this JVM's own, gone when it ends. */
    public static final String ID = "root";
    public static final String SECRET = "localonly";

    private static final Pattern LISTENING = Pattern.compile("Listening on: (http://127\\.0\\.0\\.1:[0-9]+)\\.");

    private final String address;

    private EmbeddedPolaris(String address) {
        this.address = address;
    }

    /** The one server, started by the first test that asks; where it does not start, no other test tries again. */
    private static final class Shared {
        static final EmbeddedPolaris SERVER = start();
    }

    /** This JVM's server, started on first use and stopped at exit. */
    public static EmbeddedPolaris shared() {
        return Shared.SERVER;
    }

    /** {@code http://127.0.0.1:<port>/api}. */
    public String api() {
        return address + "/api";
    }

    /** The server for a test in another language: its {@link #api()} in one line, and the server until its input ends. */
    public static void main(String[] none) throws IOException {
        System.out.println(shared().api());
        System.in.transferTo(java.io.OutputStream.nullOutputStream());
    }

    private static EmbeddedPolaris start() {
        try {
            Path server = Runfile.property("embedded.polaris.root").toRealPath().resolveSibling("server");
            Path data = Files.createTempDirectory("polaris");
            Path log = data.resolve("server.log");
            ProcessBuilder program = new ProcessBuilder(List.of(Path.of(System.getProperty("java.home"), "bin", "java")
                            .toString(), "-Xmx512m",
                    // it serves a test for a minute or two: compiled quickly, not well
                    "-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC",
                    // a port the system picks, which its log then says
                    "-Dquarkus.http.host=127.0.0.1", "-Dquarkus.http.port=0", "-Dquarkus.management.host=127.0.0.1",
                    "-Dquarkus.management.port=0",
                    "-Dquarkus.log.file.enable=false", "-Dquarkus.http.access-log.enabled=false", "-Dquarkus.log.level=WARN",
                    "-Dquarkus.log.category.\"io.quarkus\".level=INFO",
                    "-Dpolaris.persistence.type=in-memory",
                    "-Dpolaris.features.\"ALLOW_INSECURE_STORAGE_TYPES\"=true",
                    "-Dpolaris.features.\"SUPPORTED_CATALOG_STORAGE_TYPES\"=[\"FILE\"]",
                    "-Dpolaris.readiness.ignore-severe-issues=true",
                    "-jar", server.resolve("quarkus-run.jar").toString()))
                    .directory(data.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
            program.environment().remove("JAVA_TOOL_OPTIONS");
            program.environment().put("POLARIS_BOOTSTRAP_CREDENTIALS", "POLARIS," + ID + "," + SECRET);
            Process running = program.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> stop(running), "embedded-polaris-stop"));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
            while (System.nanoTime() < deadline) {
                String said = Files.readString(log, StandardCharsets.UTF_8);
                Matcher at = LISTENING.matcher(said);
                if (at.find()) {
                    return new EmbeddedPolaris(at.group(1));
                }
                if (running.waitFor(100, TimeUnit.MILLISECONDS)) {
                    throw new IllegalStateException("Polaris exited " + running.exitValue() + " before it started:\n" + said);
                }
            }
            throw new IllegalStateException("Polaris did not start in 120 s:\n" + Files.readString(log, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Polaris did not start: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted waiting for Polaris", e);
        }
    }

    private static void stop(Process running) {
        running.destroy();
        try {
            if (!running.waitFor(10, TimeUnit.SECONDS)) {
                running.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running.destroyForcibly();
        }
    }
}
