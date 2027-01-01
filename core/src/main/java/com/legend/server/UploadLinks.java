// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.base.Nullable;
import com.legend.caller.Caller;
import com.legend.json.Json;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * THE LINKS BY WHICH A PAGE SENDS FILES TO S3 FOR A LOAD ({@code --uploads FILE};
 * docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, step 10). One takes one file, by its size and the SHA-256 of its
 * bytes, once, within five minutes. The key they are signed with is to put files into one folder of one bucket and to do nothing
 * else.
 */
final class UploadLinks {

    private static final Duration LASTS = Duration.ofMinutes(5);

    private final Path file;
    private final Clock clock;

    private UploadLinks(Path file, Clock clock) {
        this.file = file;
        this.clock = clock;
    }

    /** Links to the folder that {@code file} says ({@link S3Folder#saidIn}); none for null. */
    static @Nullable UploadLinks in(@Nullable String file, Clock clock) {
        if (file == null) {
            return null;
        }
        Path said = Path.of(file).toAbsolutePath();
        S3Folder.saidIn(said);
        return new UploadLinks(said, clock);
    }

    /** {@code who}'s folder, and the ONE place that decides it: one of their own inside {@code everybodys}, so that a private
     *  one is a grant and a setting. */
    private static S3Folder folderOf(Caller who, S3Folder everybodys) {
        return everybodys.in(plain(who.principal()));
    }

    /** {@code deployment/link}'s answer: the link by which {@code who} sends the file their request names, the headers to send
     *  with it, and the address of it for a load, another each time. */
    String answer(String body, Caller who) {
        LiteV1Api.Request in = LiteV1Api.read(body, "a deployment/link request", Set.of(), "name", "size", "digest");
        String name = LiteV1Api.text(in, "name");
        long size = LiteV1Api.whole(in, "size");
        String digest = LiteV1Api.text(in, "digest");
        if (name.isEmpty() || name.chars().anyMatch(c -> c == '/' || c == '\\' || c < ' ') || name.matches("[.]{1,2}")) {
            throw new LiteV1Api.MalformedRequest("a file's name is one, with no folder: '" + name + "' is not");
        }
        if (size < 0) {
            throw new LiteV1Api.MalformedRequest("a file's size is how many bytes it has, not " + size);
        }
        if (!digest.matches("[0-9a-f]{64}")) {
            throw new LiteV1Api.MalformedRequest("a file's digest is the SHA-256 of its bytes, in lowercase hex, not '" + digest + "'");
        }
        Instant now = clock.instant();
        // drawn by lot, not by the time alone: a page asks for all of a load's links at once, and may give two datasets one file
        String alone = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS", Locale.ROOT).withZone(ZoneOffset.UTC).format(now) + "-"
                + HexFormat.of().toHexDigits(new SecureRandom().nextLong());
        // the file read anew, so that a key put in the place of another signs the next link
        S3Folder folder = folderOf(who, S3Folder.saidIn(file)).in(alone);
        Map<String, String> headers = new TreeMap<>(Map.of("if-none-match", "*", "x-amz-checksum-sha256",
                Base64.getEncoder().encodeToString(HexFormat.of().parseHex(digest))));
        // signed beside them, and not among what a page is to send: a browser says a body's size by itself
        Map<String, String> signed = new TreeMap<>(headers);
        signed.put("content-length", String.valueOf(size));
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("link", folder.link(plain(name), signed, LASTS, now));
        link.put("headers", headers);
        link.put("address", folder.address() + "/" + plain(name));
        return Json.toCompact(link);
    }

    /** {@code name} as one name in an address, no two alike: a letter, a digit and {@code ._-() } as they are, and any other
     *  character, one an address gives a meaning of its own among them, by its code. */
    private static String plain(String name) {
        StringBuilder out = new StringBuilder();
        for (byte b : name.getBytes(StandardCharsets.UTF_8)) {
            out.append(b > 0 && (Character.isLetterOrDigit(b) || "._-() ".indexOf(b) >= 0) ? String.valueOf((char) b)
                    : "=" + HexFormat.of().withUpperCase().toHexDigits(b));
        }
        return out.toString();
    }
}
