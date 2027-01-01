// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.base.Nullable;
import com.legend.executionplan.DataStores;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.Reader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * A FOLDER OF AN S3 BUCKET THAT FILES ARE SENT TO: the bucket, the folder in it, the {@code address} a database reads that
 * folder at, and the key its links are signed with. Whoever has the key, or a link, can send by it: neither is in a log or an
 * error.
 */
record S3Folder(String bucket, String folder, String address, Key key) {

    /** The one that {@code file} says, a line {@code name = value} for each; refused by name where it does not say it all, or
     *  says what is not read. What is refused may be told to whoever asked for a link, so it holds nothing of the file's and
     *  not where it is. */
    static S3Folder saidIn(Path file) {
        Properties all = new Properties();
        try (Reader in = Files.newBufferedReader(file)) {
            all.load(in);
        } catch (IOException e) {
            throw new IllegalArgumentException("the file --uploads names is not there, or not one this server may read");
        }
        S3Folder said = new S3Folder(one(all, "bucket"), path(all, "folder"), path(all, "address"), new Key(one(all, "region"),
                one(all, "keyId"), one(all, "secretKey"), (String) all.remove("sessionToken")));
        if (!all.isEmpty()) {
            throw new IllegalArgumentException("the file --uploads names says more than this server reads: bucket, region,"
                    + " folder, address, keyId, secretKey and, where the key has one, sessionToken");
        }
        return said;
    }

    private static String one(Properties all, String name) {
        String said = (String) all.remove(name);
        if (said == null || said.strip().isEmpty()) {
            throw new IllegalArgumentException("the file --uploads names does not say its " + name);
        }
        return said.strip();
    }

    /** One that names of its own follow after a {@code /}: with another at its end, S3 and the database would read two places. */
    private static String path(Properties all, String name) {
        String said = one(all, name);
        if (said.startsWith("/") || said.endsWith("/")) {
            throw new IllegalArgumentException("the file --uploads names says its " + name + " with a / before or after it, which"
                    + " it is to have none of");
        }
        return said;
    }

    /** The folder {@code name} in this one. */
    S3Folder in(String name) {
        return new S3Folder(bucket, folder + "/" + name, address + "/" + name, key);
    }

    /** The link that puts a file into this folder as {@code name}, sent with {@code headers}, for {@code lasts} from
     *  {@code now}. */
    String link(String name, Map<String, String> headers, Duration lasts, Instant now) {
        return key.link("PUT", bucket + ".s3." + key.region() + ".amazonaws.com", folder + "/" + name, headers, lasts, now);
    }

    /** A key of AWS's; {@code token}: what one that ends comes with. */
    record Key(String region, String id, String secret, @Nullable String token) {

        private static final String HMAC = "HmacSHA256";

        /** The link that does {@code method} on {@code file} of {@code host}: AWS's Signature Version 4, in the link's
         *  query. */
        String link(String method, String host, String file, Map<String, String> headers, Duration lasts, Instant now) {
            String at = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC).format(now);
            String scope = at.substring(0, 8) + "/" + region + "/s3/aws4_request";
            SortedMap<String, String> sent = new TreeMap<>(headers);
            sent.put("host", host);
            String names = String.join(";", sent.keySet());
            SortedMap<String, String> asked = new TreeMap<>(Map.of("X-Amz-Algorithm", "AWS4-HMAC-SHA256", "X-Amz-Credential",
                    id + "/" + scope, "X-Amz-Date", at, "X-Amz-Expires", String.valueOf(lasts.toSeconds()), "X-Amz-SignedHeaders",
                    names));
            if (token != null) {
                asked.put("X-Amz-Security-Token", token.strip());
            }
            String path = "/" + Arrays.stream(file.split("/", -1)).map(Key::encoded).collect(Collectors.joining("/"));
            String query = asked.entrySet().stream().map(e -> e.getKey() + "=" + encoded(e.getValue())).collect(
                    Collectors.joining("&"));
            String request = method + "\n" + path + "\n" + query + "\n" + sent.entrySet().stream().map(e -> e.getKey() + ":"
                    + e.getValue() + "\n").collect(Collectors.joining()) + "\n" + names + "\nUNSIGNED-PAYLOAD";
            byte[] key = ("AWS4" + secret).getBytes(StandardCharsets.UTF_8);
            for (String part : scope.split("/")) {
                key = hmac(key, part);
            }
            return "https://" + host + path + "?" + query + "&X-Amz-Signature=" + HexFormat.of().formatHex(hmac(key,
                    "AWS4-HMAC-SHA256\n" + at + "\n" + scope + "\n" + HexFormat.of().formatHex(DataStores.sha256().digest(
                            request.getBytes(StandardCharsets.UTF_8)))));
        }

        /** As a link writes it: every character but a letter, a digit and {@code -._~} by its bytes. */
        private static String encoded(String text) {
            return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
        }

        private static byte[] hmac(byte[] key, String text) {
            try {
                Mac mac = Mac.getInstance(HMAC);
                mac.init(new SecretKeySpec(key, HMAC));
                return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("every Java has " + HMAC, e);
            }
        }

        @Override
        public String toString() {
            return "a key";
        }
    }
}
