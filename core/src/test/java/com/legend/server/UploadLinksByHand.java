// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.caller.Caller;
import com.legend.json.Json;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

/**
 * THE LINKS LITE'S SERVER GIVES, WITHOUT THE SERVER, for the one trip through S3 itself, by hand
 * (datacube/test/file-chosen/on-s3.mjs): each line of its input a file as {@code deployment/link}'s request says it and how many
 * seconds ago it was asked for, and each line of its output what somebody the server knows is answered. Its argument is the file
 * of {@code --uploads}.
 */
final class UploadLinksByHand {

    private UploadLinksByHand() {
    }

    public static void main(String[] args) throws IOException {
        Caller alice = Caller.unproven("alice@LITE.TEST", "it was not handed on");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            Json.Obj asked = Json.parseObject(line);
            Clock then = Clock.offset(Clock.systemUTC(), Duration.ofSeconds(-asked.getLong("ago")));
            System.out.println(Objects.requireNonNull(UploadLinks.in(args[0], then)).answer(Json.toCompact(asked.get("file")), alice));
        }
    }
}
