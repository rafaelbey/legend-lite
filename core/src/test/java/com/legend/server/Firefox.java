// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import com.legend.testing.Runfile;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** A PERSON'S BROWSER: Mozilla's Firefox with no window, driven over HTTP by its own driver (geckodriver, W3C WebDriver), in
 *  the environment of the person signed in. */
final class Firefox implements AutoCloseable {

    /** How long a page's script may take to answer. */
    private static final Duration SCRIPT = Duration.ofMinutes(4);

    private final HttpClient client = HttpClient.newHttpClient();
    private final Process driver;
    private final String at;
    private final String session;

    /** {@code settings}: its profile's, as a company sets them. */
    Firefox(Path tmp, Map<String, String> person, Map<String, Object> settings) throws Exception {
        Path home = Files.createTempDirectory(tmp, "firefox");
        int port;
        try (ServerSocket s = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            port = s.getLocalPort();
        }
        Path log = home.resolve("driver.log");
        ProcessBuilder b = new ProcessBuilder(Runfile.property("geckodriver").toRealPath().toString(), "--port",
                String.valueOf(port), "--profile-root", home.toString()).redirectErrorStream(true)
                .redirectOutput(log.toFile());
        b.environment().putAll(person);
        b.environment().put("HOME", home.toString());
        driver = b.start();
        at = "http://127.0.0.1:" + port;
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!Files.readString(log).contains("Listening on")) {
            if (!driver.isAlive() || System.nanoTime() - end > 0) {
                driver.destroyForcibly();
                throw new IllegalStateException("geckodriver: " + Files.readString(log));
            }
            Thread.sleep(20);
        }
        Map<String, Object> options = Map.of("binary", Runfile.property("firefox").toRealPath().toString(), "args",
                List.of("-headless"), "prefs", settings);
        try {
            session = ((Json.Obj) ask("/session", Map.of("capabilities", Map.of("alwaysMatch",
                    Map.of("moz:firefoxOptions", options, "timeouts", Map.of("script", SCRIPT.toMillis())))))).getString(
                            "sessionId");
        } catch (IllegalStateException | java.io.IOException e) {
            driver.destroyForcibly();
            throw new IllegalStateException("Firefox did not start: " + Files.readString(log), e);
        }
    }

    private Json.Node ask(String path, Map<String, Object> request) throws Exception {
        HttpResponse<String> answer = client.send(HttpRequest.newBuilder(URI.create(at + path))
                .timeout(SCRIPT.plusSeconds(30)).POST(HttpRequest.BodyPublishers.ofString(Json.toCompact(request))).build(),
                HttpResponse.BodyHandlers.ofString());
        if (answer.statusCode() != 200) {
            throw new IllegalStateException(path + ": " + answer.body());
        }
        return ((Json.Obj) Json.parse(answer.body())).get("value");
    }

    void open(String url) throws Exception {
        ask("/session/" + session + "/url", Map.of("url", url));
    }

    /** The answer the page now open reads when it posts {@code body} to {@code url}, its status and its text; or the
     *  browser's own refusal to send it or to let the page read it. */
    String post(String url, String body, String contentType) throws Exception {
        return script("""
                const [url, body, type, done] = arguments;
                fetch(url, {method: 'POST', body, headers: {'Content-Type': type}, credentials: 'include'})
                    .then(async answer => done(answer.status + '\\n' + await answer.text()), refused => done(String(refused)));
                """, url, body, contentType);
    }

    /** The text {@code script} answers with in the page now open: it is given {@code args}, and last a function to answer
     *  by. */
    String script(String script, String... args) throws Exception {
        return ((Json.Str) ask("/session/" + session + "/execute/async",
                Map.of("args", List.of(args), "script", script))).value();
    }

    @Override
    public void close() throws Exception {
        try {
            client.send(HttpRequest.newBuilder(URI.create(at + "/session/" + session)).DELETE().build(),
                    HttpResponse.BodyHandlers.discarding());
        } finally {
            driver.destroy();
            if (!driver.waitFor(10, TimeUnit.SECONDS)) {
                driver.destroyForcibly();
            }
            client.close();
        }
    }
}
