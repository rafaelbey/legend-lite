// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

/**
 * The words of an ingest ({@link Protocol.PIngest}) that the grammar, the JSON reader and the printer share: the write
 * modes as written and as the wire spells them, and the shapes of the values written as strings -- a time of day, a
 * time zone, an ISO 8601 duration, an application directory id. Checked by shape only: a named zone's existence is
 * the runner's to check, where it runs (TeaVM's planner carries no zone database).
 */
public final class IngestWords {

    private IngestWords() {
    }

    /** The write modes, written and on the wire: Legend's three, the wire's values legend-studio's
     *  {@code V1_WriteModeType}. */
    private static final java.util.Map<String, String> WRITE_MODES = java.util.Map.of(
            "AppendOnly", "append_only",
            "BatchMilestoned", "batch_milestoned",
            "BatchMilestonedBusinessTemporal", IngestWords.BUSINESS_TEMPORAL);

    /** Lite's retired write mode, written and on the wire, refused by name with its replacement. */
    public static final String RETIRED_LATEST_BY_KEY = "a dataset kept latest by key is BatchMilestoned"
            + " (batch_milestoned, every version kept), its latest rows LAKE_OUT_ID = " + 999_999_999L
            + " (docs/DEPLOYMENT_DESIGN_2026_11_14.md §5): LatestByKey is retired";

    /** The read mode words, written and on the wire: Legend's ({@code V1_IngestReadModeType}). */
    public static final java.util.List<String> READ_MODES = java.util.List.of("Snapshot", "Delta",
            "TemporalSnapshot");

    /** The message formats, written and on the wire: Legend's ({@code V1_IngestMessageFormatType}). */
    public static final java.util.List<String> FORMATS = java.util.List.of("CSV", "Parquet", "JSON", "Avro");

    /** What a CSV format says of its layout, written and on the wire: Legend's ({@code V1_IngestCsvMessageFormat}). */
    public static final java.util.List<String> CSV_SETTINGS = java.util.List.of("fieldDelimiter", "recordDelimiter",
            "headerRowsToSkipCount", "parseHeader", "quoteCharacter", "escapeCharacter", "replaceInvalidCharacters",
            "columnOverrides");

    /** The spec's CSV settings lite does not read yet, each refused by name where it is said. */
    public static final java.util.List<String> CSV_SETTINGS_UNREAD = java.util.List.of("timeFormat",
            "escapeUnquotedField", "preserveEmptyString", "emptyStringAsNullForNonStringType");

    /** A preprocessor's word, written and on the wire: Legend's ({@code V1_IngestPreprocessorType}). */
    public static final String OVERWRITE_ON_SNAPSHOT = "OverwriteOnSnapshot";
    public static final String FILTER_OUT_EXACT_DUPLICATE_RECORDS = "FilterOutExactDuplicateRecords";
    public static final String TAKE_MAX_VERSION_FIELD_RECORD = "TakeMaxVersionFieldRecord";
    public static final String TRIM_LEADING_WHITESPACE = "TrimLeadingWhitespace";
    public static final String TRIM_TRAILING_WHITESPACE = "TrimTrailingWhitespace";

    /** The preprocessors lite reads, as a refusal lists them. */
    public static final java.util.List<String> PREPROCESSORS = java.util.List.of(OVERWRITE_ON_SNAPSHOT,
            FILTER_OUT_EXACT_DUPLICATE_RECORDS, TAKE_MAX_VERSION_FIELD_RECORD, TRIM_LEADING_WHITESPACE,
            TRIM_TRAILING_WHITESPACE);

    /** The spec's preprocessor lite does not read yet, refused by name where it is said. */
    public static final String PREPROCESSOR_UNREAD = "IncludeInZOutZTimestamp";

    /** The word of a preprocessor, written and on the wire. */
    public static String wordOf(Protocol.PIngestPreprocessor preprocessor) {
        return switch (preprocessor) {
            case Protocol.PIngestOverwriteOnSnapshot o -> OVERWRITE_ON_SNAPSHOT;
            case Protocol.PIngestFilterOutExactDuplicateRecords f -> FILTER_OUT_EXACT_DUPLICATE_RECORDS;
            case Protocol.PIngestTakeMaxVersionFieldRecord t -> TAKE_MAX_VERSION_FIELD_RECORD;
            case Protocol.PIngestTrimLeadingWhitespace t -> TRIM_LEADING_WHITESPACE;
            case Protocol.PIngestTrimTrailingWhitespace t -> TRIM_TRAILING_WHITESPACE;
        };
    }

    /** Lite's retired read modes, each refused by name with its replacement. */
    public static final java.util.Map<String, String> RETIRED_READ_MODES = java.util.Map.of(
            "Stream", "a stream is Delta<JSON> (or Delta<Avro>), its datasets reading a topic store's tables or"
                    + " delivered to the ingest's own topic (docs/DEPLOYMENT_DESIGN_2026_11_14.md §5): Stream is"
                    + " retired",
            "Pull", "a pull is Snapshot with schedule=Daily(...) or schedule=Every(...), its datasets queries of"
                    + " another store (docs/DEPLOYMENT_DESIGN_2026_11_14.md §5): Pull<...> is retired");

    /** The open version's batch id: upstream's infinite batch id (legend-engine's persistence component,
     *  {@code InfiniteBatchIdValueVisitor.INFINITE_BATCH_ID}; legend-studio's lakehouse Cube round trip reads the
     *  current rows by it). */
    public static final long OPEN_BATCH_ID = 999_999_999L;

    /** The columns a batch milestoned dataset lands with after its own, in upstream's order and types (legend-studio
     *  {@code CubeIngest.engine-roundtrip-test.ts}: VARCHAR(64) and two BIGINTs, none null). */
    public static final String LAKE_DIGEST = "LAKE_DIGEST";
    public static final String LAKE_IN_ID = "LAKE_IN_ID";
    public static final String LAKE_OUT_ID = "LAKE_OUT_ID";
    public static final java.util.List<String> MILESTONES = java.util.List.of(LAKE_DIGEST, LAKE_IN_ID, LAKE_OUT_ID);

    /** The write mode, on the wire, of a dataset whose rows also say the dates they hold for. */
    public static final String BUSINESS_TEMPORAL = "batch_milestoned_business_temporal";

    /** The two columns that write mode lands with after {@link #MILESTONES}: a row holds from the first up to, and not
     *  on, the second. */
    public static final String LAKE_FROM = "LAKE_FROM";
    public static final String LAKE_THRU = "LAKE_THRU";
    public static final java.util.List<String> HOLDS = java.util.List.of(LAKE_FROM, LAKE_THRU);

    /** Whether days on which nothing changed are joined, written and on the wire ({@code coalesceTimelineMode}). */
    public static final String COALESCE = "CoalesceTimeline";
    public static final java.util.List<String> COALESCE_MODES = java.util.List.of(COALESCE, "NonCoalesceTimeline");

    /** After a dataset's own columns in its incoming rows, as a materialized view reads them: the batch each came in
     *  (legend-studio's {@code EmbeddedCube.test.tsx} reads it by this name). */
    public static final String LAKE_BATCH_ID = "LAKE_BATCH_ID";

    /** After {@link #LAKE_BATCH_ID}: the time of that batch. */
    public static final String LAKE_APPEND_TIME = "LAKE_APPEND_TIME";

    /** Those of them that a history target keeps of an appended dataset's rows too. */
    public static final java.util.List<String> BATCHES = java.util.List.of(LAKE_IN_ID, LAKE_OUT_ID);

    /** The wire's value of a written write mode, null for a word that is none. */
    public static @com.legend.base.Nullable String writeModeWire(String word) {
        return WRITE_MODES.get(word);
    }

    /** The written word of a wire write mode, null for a value that is none. */
    public static @com.legend.base.Nullable String writeModeWord(String wire) {
        for (java.util.Map.Entry<String, String> m : WRITE_MODES.entrySet()) {
            if (m.getValue().equals(wire)) {
                return m.getKey();
            }
        }
        return null;
    }

    /** {@code HH:MM}, a 24-hour time of day. */
    public static boolean isTimeOfDay(String s) {
        if (s.length() != 5 || s.charAt(2) != ':' || !digits(s.substring(0, 2)) || !digits(s.substring(3))) {
            return false;
        }
        return Integer.parseInt(s.substring(0, 2)) < 24 && Integer.parseInt(s.substring(3)) < 60;
    }

    /** {@code UTC}, or an IANA name: {@code Area/Location}, letters, digits, {@code _ + -} in each part. */
    public static boolean isZone(String s) {
        if (s.equals("UTC")) {
            return true;
        }
        // character by character: each part between '/' non-empty, at least two parts
        int parts = 1;
        int partLength = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '/') {
                if (partLength == 0) {
                    return false;
                }
                parts++;
                partLength = 0;
            } else if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '+' || ch == '-') {
                partLength++;
            } else {
                return false;
            }
        }
        return parts >= 2 && partLength > 0;
    }

    /** An ISO 8601 duration of days and time: {@code P1D}, {@code PT15M}, {@code PT8H}, {@code PT1H30M},
     *  {@code PT0.5S}; at least one part, none empty. */
    public static boolean isDuration(String s) {
        if (!s.startsWith("P") || s.length() < 3) {
            return false;
        }
        int i = 1;
        boolean any = false;
        int days = s.indexOf('D');
        int t = s.indexOf('T');
        if (days > 0 && (t < 0 || days < t)) {
            if (!digits(s.substring(1, days))) {
                return false;
            }
            any = true;
            i = days + 1;
        }
        if (i == s.length()) {
            return any;
        }
        if (s.charAt(i) != 'T' || i + 1 == s.length()) {
            return false;
        }
        i++;
        String[] units = {"H", "M", "S"};
        int u = 0;
        while (i < s.length()) {
            int j = i;
            while (j < s.length() && (Character.isDigit(s.charAt(j)) || s.charAt(j) == '.')) {
                j++;
            }
            if (j == i || j == s.length()) {
                return false;
            }
            String unit = String.valueOf(s.charAt(j));
            while (u < units.length && !units[u].equals(unit)) {
                u++;
            }
            if (u == units.length) {
                return false;
            }
            String number = s.substring(i, j);
            if (number.indexOf('.') >= 0 && (!unit.equals("S") || number.startsWith(".") || number.endsWith(".")
                    || number.indexOf('.') != number.lastIndexOf('.'))) {
                return false;
            }
            u++;
            any = true;
            i = j + 1;
        }
        return any;
    }

    /** An application directory id: digits, no sign, no leading zero. */
    public static boolean isAppDirId(String s) {
        return digits(s) && (s.length() == 1 || s.charAt(0) != '0') && s.length() <= 18;
    }

    private static boolean digits(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }
}
