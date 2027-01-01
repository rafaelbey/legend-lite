// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.caller.Caller;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.DataStores;
import com.legend.planner.DeploymentCommand;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * THE FILES PEOPLE SENT TO THE SERVER FOR THEIR LOADS, each by the SHA-256 of its bytes and its sender's alone
 * (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, step 10). One serves one run: the run takes it, and it is gone
 * when the run ends. One no run takes is gone once it has been here for as long as a file {@code lasts}, and all are when the
 * server stops.
 */
final class SentFiles implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(Transport.REQUESTS);

    private record Key(String sender, String digest) {
    }

    private record Kept(Path file, Instant until) {
    }

    private final Duration lasts;
    private final Map<Key, Kept> kept = new ConcurrentHashMap<>();

    SentFiles(Duration lasts) {
        this.lasts = lasts;
    }

    /** {@code bytes} kept as {@code who}'s, in place of the same sent before; not where they are not those of the SHA-256
     *  {@code digest}. */
    boolean keep(Caller who, String digest, InputStream bytes) throws IOException {
        // a temporary file is the server's own user's alone to read
        Path file = Files.createTempFile("legend-lite-sent", null);
        boolean its = false;
        try {
            MessageDigest read = DataStores.sha256();
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(file), read)) {
                bytes.transferTo(out);
            }
            its = HexFormat.of().formatHex(read.digest()).equals(digest);
        } finally {
            if (!its) {
                delete(file);
            }
        }
        if (its) {
            Key key = new Key(sender(who), digest);
            Kept now = new Kept(file, Instant.now().plus(lasts));
            Kept before = kept.put(key, now);
            if (before != null) {
                delete(before.file());
            }
            CompletableFuture.delayedExecutor(lasts.toMillis(), TimeUnit.MILLISECONDS).execute(() -> {
                if (kept.remove(key, now)) {
                    delete(file);
                }
            });
        }
        return its;
    }

    /** The files {@code command} delivers, taken from those {@code who} sent, for one run of it: one they did not send, or
     *  sent too long ago, is refused by name. */
    Taken take(Caller who, DeploymentCommand command) {
        Map<String, Path> taken = new LinkedHashMap<>();
        if (command instanceof DeploymentCommand.Load load) {
            Map<Key, LiteV1Api.MalformedRequest> wanted = new LinkedHashMap<>();
            load.files().forEach((dataset, files) -> files.forEach(file -> {
                if (file instanceof DeploymentCommand.DatasetFile.AsText text) {
                    throw new LiteV1Api.MalformedRequest("the file " + text.ref().name() + " of " + dataset + " names a folder,"
                            + " which one that a page sends its database itself does: this server is sent its bytes");
                }
                if (file instanceof DeploymentCommand.DatasetFile.Handed handed) {
                    DataRef ref = handed.ref();
                    wanted.put(new Key(sender(who), ref.digest()), new LiteV1Api.MalformedRequest("the file " + ref.name()
                            + " of " + dataset + " is not here: send it first (PUT " + LegendHttpServer.FILES + ref.digest()
                            + "), once for each load of it"));
                }
            }));
            // none is taken where one is not here
            wanted.forEach((key, notHere) -> {
                Kept its = kept.get(key);
                if (its == null || its.until().isBefore(Instant.now())) {
                    throw notHere;
                }
            });
            try {
                wanted.forEach((key, notHere) -> {
                    Kept its = kept.remove(key);
                    if (its == null) {
                        throw notHere;
                    }
                    taken.put(key.digest(), its.file());
                });
            } catch (LiteV1Api.MalformedRequest e) {
                new Taken(taken).close();
                throw e;
            }
        }
        return new Taken(taken);
    }

    private static String sender(Caller who) {
        return java.util.Objects.requireNonNull(who.sender(), "a file is kept for somebody");
    }

    /** What one run took: gone when it is closed. */
    record Taken(Map<String, Path> files) implements AutoCloseable {

        DataStores stores() {
            return DataStores.files(files);
        }

        @Override
        public void close() {
            files.values().forEach(SentFiles::delete);
        }
    }

    private static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "a file sent for a load could not be deleted, " + file + ": " + e);
        }
    }

    @Override
    public void close() {
        kept.values().forEach(each -> delete(each.file()));
        kept.clear();
    }
}
