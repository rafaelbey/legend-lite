// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.caller.Caller;
import com.legend.json.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The links that lite's server gives, held to the one AWS publishes, and whose folder each is for. */
class UploadLinksTest {

    private static final Instant THEN = Instant.parse("2013-05-24T00:00:00Z");
    private static final String SECRET = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY";
    private static final Caller ALICE = Caller.unproven("alice@LITE.TEST", "it was not handed on");

    @TempDir
    Path dir;

    private UploadLinks links(String... lines) throws IOException {
        return Objects.requireNonNull(UploadLinks.in(Files.writeString(dir.resolve("uploads"), String.join("\n", lines))
                .toString(), Clock.fixed(THEN, ZoneOffset.UTC)));
    }

    private static final String[] SAID = {"bucket = b", "region = us-east-2", "folder = callers", "address = @LANDING",
            "keyId = AKIAIOSFODNN7EXAMPLE", "secretKey = " + SECRET};

    private static String asked(String name, String digest) {
        return Json.toCompact(Map.of("name", name, "size", 3, "digest", digest));
    }

    /** Amazon S3 API Reference, "Authenticating Requests: Using Query Parameters (AWS Signature Version 4)". */
    @Test
    void aLinkIsSignedAsAwsSignsItsOwnExample() {
        assertEquals("https://examplebucket.s3.amazonaws.com/test.txt?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential="
                + "AKIAIOSFODNN7EXAMPLE%2F20130524%2Fus-east-1%2Fs3%2Faws4_request&X-Amz-Date=20130524T000000Z&X-Amz-Expires=86400&X-Amz-SignedHeaders=host"
                + "&X-Amz-Signature=aeeed9bbccd4d02ee5c0109b86d86835f995330da4c265957d157751f604d404",
                new S3Folder.Key("us-east-1", "AKIAIOSFODNN7EXAMPLE", SECRET, null).link("GET",
                        "examplebucket.s3.amazonaws.com", "test.txt", Map.of(), Duration.ofDays(1), THEN));
    }

    /** The same link as the signer's of datacube/test/file-chosen/on-s3.mjs, written apart from this one, in which S3 itself is
     *  sent files by the links that {@link UploadLinks} gives. */
    @Test
    void aLinkThatTakesAFileSignsWhatIsSentWithIt() {
        assertEquals("https://b.s3.us-east-2.amazonaws.com/callers/x/notes%20%281%29.csv?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential="
                + "AKIAIOSFODNN7EXAMPLE%2F20130524%2Fus-east-2%2Fs3%2Faws4_request&X-Amz-Date=20130524T000000Z&X-Amz-Expires=300"
                + "&X-Amz-Security-Token=a%2B%2F%3D&X-Amz-SignedHeaders=content-length%3Bhost%3Bif-none-match"
                + "%3Bx-amz-checksum-sha256&X-Amz-Signature="
                + "d4147d6fd3214518d06df915b62f0badbeea38da502c9069b3fe6cfa35f42cff", new S3Folder.Key("us-east-2",
                        "AKIAIOSFODNN7EXAMPLE", SECRET, "a+/=").link("PUT", "b.s3.us-east-2.amazonaws.com",
                                "callers/x/notes (1).csv", Map.of("content-length", "3", "if-none-match", "*",
                                        "x-amz-checksum-sha256", "abc="),
                                Duration.ofMinutes(5), THEN));
    }

    @Test
    void eachCallersFilesGoIntoAFolderOfTheirOwn() throws Exception {
        UploadLinks links = links(SAID);
        String digest = "0123456789abcdef".repeat(4);
        Json.Obj hers = Json.parseObject(links.answer(asked("notes (1).csv", digest), ALICE));
        Matcher at = Pattern.compile("@LANDING/alice=40LITE\\.TEST/(20130524T000000000-[0-9a-f]{16})/notes \\(1\\)\\.csv").matcher(
                hers.getString("address"));
        assertTrue(at.matches(), hers.getString("address"));
        assertTrue(hers.getString("link").startsWith("https://b.s3.us-east-2.amazonaws.com/callers/alice%3D40LITE.TEST/" + at.group(1)
                + "/notes%20%281%29.csv?"), hers.getString("link"));
        assertNotEquals(hers.getString("address"), Json.parseObject(links.answer(asked("notes (1).csv", digest), ALICE)).getString(
                "address"), "the same file at the same moment, for another dataset");
        assertTrue(hers.getString("link").contains("&X-Amz-Expires=300&X-Amz-SignedHeaders=content-length%3Bhost%3Bif-none-match"
                + "%3Bx-amz-checksum-sha256&"), hers.getString("link"));
        assertEquals("{\"if-none-match\":\"*\",\"x-amz-checksum-sha256\":\"ASNFZ4mrze8BI0VniavN7wEjRWeJq83vASNFZ4mrze8=\"}",
                Json.toCompact(hers.get("headers")));
        assertTrue(Json.parseObject(links.answer(asked("what?'s \u00e9.csv", digest), ALICE)).getString("address").endsWith(
                "/what=3F=27s =C3=A9.csv"), "a name whose every character is itself in an address");
        String his = Json.parseObject(links.answer(asked("notes (1).csv", digest), Caller.unproven("alice=40LITE.TEST",
                "it was not handed on"))).getString("address");
        assertTrue(his.startsWith("@LANDING/alice=3D40LITE.TEST/"), "no two people's folder is one: " + his);
        for (String name : new String[] {"", "..", "a/b.csv", "a\\b.csv", "a\nb.csv"}) {
            assertThrows(LiteV1Api.MalformedRequest.class, () -> links.answer(asked(name, digest), ALICE), name);
        }
        assertThrows(LiteV1Api.MalformedRequest.class, () -> links.answer(asked("a.csv", "0123"), ALICE));
        for (Object size : new Object[] {-1, 1.5, "3"}) {
            assertThrows(LiteV1Api.MalformedRequest.class, () -> links.answer(Json.toCompact(Map.of("name", "a.csv", "size", size,
                    "digest", digest)), ALICE), String.valueOf(size));
        }
    }

    /** What the file says is read for each link, and nothing it holds is said to anybody. */
    @Test
    void aKeyPutInTheOthersPlaceSignsTheNextLink() throws Exception {
        UploadLinks links = links(SAID);
        String first = links.answer(asked("a.csv", "0".repeat(64)), ALICE);
        String[] another = SAID.clone();
        another[5] = "secretKey = another";
        links(another);
        String second = links.answer(asked("a.csv", "0".repeat(64)), ALICE);
        assertFalse(first.equals(second));
        assertFalse((first + links + S3Folder.saidIn(dir.resolve("uploads"))).contains(SECRET));
        assertFalse((second + S3Folder.saidIn(dir.resolve("uploads"))).contains("another"));
        assertEquals("the file --uploads names does not say its region", assertThrows(IllegalArgumentException.class,
                () -> links("bucket = b", "folder = f", "address = @s", "secretKey = " + SECRET)).getMessage());
        // a line that is a secret alone, its name left out, is a name to who reads the file
        String[] more = Arrays.copyOf(SAID, 7);
        more[6] = SECRET;
        assertEquals("the file --uploads names says more than this server reads: bucket, region, folder, address, keyId,"
                + " secretKey and, where the key has one, sessionToken", assertThrows(IllegalArgumentException.class, () ->
                        links(more)).getMessage());
        for (int i : new int[] {2, 3}) {
            String[] slashed = SAID.clone();
            slashed[i] += "/";
            assertTrue(assertThrows(IllegalArgumentException.class, () -> links(slashed)).getMessage().contains(SAID[i].replaceAll(
                    " = .*", "") + " with a / before or after it"));
        }
        assertThrows(IllegalArgumentException.class, () -> UploadLinks.in(dir.resolve("none").toString(), Clock.systemUTC()));
    }
}
