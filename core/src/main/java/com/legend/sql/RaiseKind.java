// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

/**
 * THE KINDS OF A PRODUCT RAISE (phase D's D1.1; the user's ruling of 2026-11-10, docs/DATA_DELIVERY_DESIGN_2026_11_10.md
 * §6.1: "a product error is its kind plus where it happened: a fixed text known at planning, never the value"): what a
 * statement's guard refuses, one closed list. A raise's message is a {@link SqlExpr.RaiseText} of one of these; the
 * product writes the kind's name behind its {@link #MARK} (its where went with BE's item 2), the compatibility edge legend-pure's sentence
 * from the kind and its operands. The product's WORDING of each is the error layer's {@code com.legend.error.ErrorKind}
 * (its sentence, held equal by name, both ways, by {@code ErrorKind}'s test), applied where exec reads the raise back
 * ({@code exec.RaisedErrors}), never SQL.
 */
public enum RaiseKind {
    DIVIDE_BY_ZERO,
    SHIFT_OUT_OF_RANGE,
    DATE_PART_ABSENT,
    INDEX_OUT_OF_BOUNDS,
    INSERT_OUT_OF_BOUNDS,
    SQRT_OF_NEGATIVE,
    /** acos or asin of a value outside [-1, 1] (the user's ruling of 2026-11-25, register S119 reopened for these two:
     *  raised, as legend-pure does). */
    INVERSE_TRIG_OUT_OF_DOMAIN,
    /** log of a value at or below 0 (the user, 2026-12-12, on the review of the SQL's guards: "yes check add"): raised,
     *  as legend-pure's interpreter does, where a database answers -inf or NaN or refuses in words of its own. */
    LOG_OUT_OF_DOMAIN,
    SIZE_NOT_MULTIPLICITY,
    SLICE_BOUNDS_INVERTED,
    DATE_COMPONENT_INVALID,
    CAST_IMPOSSIBLE,
    /** A value whose run-time type is not the one a chain step needs (the resolver's run-time dispatch; W5, 2026-11-16). */
    INSTANCE_NOT_OF,
    /** A value no arm of a match accepts (W7, 2026-11-16): the value's type, and the arms' types where the resolver's
     *  run-time dispatch read them. */
    MATCH_FAILURE,
    RANGE_STEP_ZERO,
    // (CONSTRAINT_UNEVALUABLE: no raise kind since B2b's S7a, 2026-11-25 -- a checked graph's unevaluable constraint is
    // a defect's text in a successful answer, never raised; ErrorKind keeps its sentence, as CONSTRAINT_VIOLATED's)
    LIST_LENGTHS_DIFFER,
    MAP_KEYS_MISALIGNED,
    MAP_KEY_NULL,
    MAP_KEYS_NOT_UNIQUE,
    TEXT_NOT_INTEGER,
    /** Text that is not a Float, read as one (parseFloat; Phase 8, 2026-11-16). */
    TEXT_NOT_FLOAT,
    TEXT_NOT_DATE,
    /** Lite's refusals of a value a database cannot hold (S138, S181, a load's width), each its own kind with its facts
     *  the operands (stage B's BE-P, 2026-11-21: until then VALUE_NOT_HELD, FRACTION_NOT_KEPT and CSV_TOO_WIDE, whose
     *  operand was the place's prose). */
    INVERSE_TRIG_NAN,
    PARSED_NAN_NOT_HELD,
    NOT_FINITE_NOT_HELD,
    DATE_PAST_YEARS,
    DATE_OUTSIDE_YEARS,
    INTEGER_PAST_64_BITS,
    MIXED_RANK_INEXACT,
    PARAMETER_FRACTION_NOT_KEPT,
    /** An argument of a deployed function that is no value of its parameter's enumeration. Operands: the parameter, the
     *  enumeration, its values. */
    PARAMETER_NOT_OF_ENUMERATION,
    /** An argument of a deployed function that is a list of fewer values than its parameter takes, or no value where it takes
     *  one. Operands: the parameter, and for a list how many it takes at least. */
    PARAMETER_OF_TOO_FEW,
    SECOND_FRACTION_NOT_KEPT,
    /** A date's text in a JSON document with a digit of a second the database would cut (S181). */
    TEXT_FRACTION_NOT_KEPT,
    /** A date-time an assert compares that the database holds no instant for (S181 and S399; the user's rule of
     *  2026-11-22: a date-time is compared at every digit it carries where the database holds it, refused where it
     *  cannot -- never cut, never rounded): its text has a nonzero digit of a second past the ones the database reads,
     *  or, compared to the nanosecond, it is outside the days the database's nanosecond timestamp holds. */
    JUDGED_INSTANT_NOT_HELD,
    /** A value typed Any an assert compares holding a JSON object or array, which the database judge reads by no typed
     *  value (item 3's S4, 2026-11-22: its JSON text is never compared). */
    JUDGED_TREE_NOT_TYPED,
    CSV_TOO_WIDE,
    /** A table that a deploy, a load or a refresh finds with a column the model does not declare. Operand: the table. */
    TABLE_NOT_AS_DECLARED,
    /** One whose column has another type than the model declares. Operands: the table, the column, the type declared. */
    TABLE_COLUMN_OF_ANOTHER_TYPE,
    /** One that has not a column the model declares. Operands: the table and the column, where no deploy adds it, since it is
     *  required; and the deployment, where one does. */
    TABLE_WITHOUT_A_COLUMN,
    /** One with another key than the model's. Operands: the table, the key declared; the table alone where that is none. */
    TABLE_KEYED_OTHERWISE,
    /** One that has not the columns lite keeps by the model's write mode, or has another's. Operand: the table. */
    TABLE_KEPT_OTHERWISE,
    /** A table a load or a refresh needs that no deploy has made. Operands: its ingest, the table, the deployment. */
    TABLE_NOT_DEPLOYED,
    /** A table a load would keep as an Iceberg one that is there already and is none. Operand: the table. */
    TABLE_NOT_ICEBERG,
    /** A delivered file whose header is not its dataset's columns. Operands: the file, those columns. */
    FILE_HEADER_DIFFERS,
    /** A delivered file that has not one of its dataset's columns by its name, or has it holding another kind of value.
     *  Operands: the file, the declared column it has not and what such a column holds. */
    FILE_NOT_AS_DECLARED,
    FILE_NOT_WHOLE,
    /** A delivered file whose header has a line break in a name, and whose lines end in another, which its database's reader
     *  cannot read. Operand: the file. */
    FILE_HEADER_BREAKS_OTHERWISE,
    /** A delivered file with two columns of the name of one of its dataset's. Operands: the file, the column. */
    FILE_COLUMN_TWICE,
    /** A delivered file's row with more values than its header has, or fewer. Operand: the file. */
    FILE_ROW_WIDTH_DIFFERS,
    /** A delivered JSON file's line that is not one JSON object, or is one with two members of one name. Operand: the
     *  file. */
    FILE_LINE_NOT_AN_OBJECT,
    /** A delivered JSON file's line with no value for a column that must have one. Operands: the file, the column. */
    FILE_VALUE_MISSING,
    /** A delivered file's value that is no whole number of its column's size. Operands: the file, the column. */
    FILE_NUMBER_NOT_WHOLE,
    /** A delivered file's date or time that is not written as its ingest says, or a value a file of typed values holds
     *  that is not written as its column keeps one. Operands: the file, the column, how it says. */
    FILE_DATE_WRITTEN_OTHERWISE,
    /** A delivered file's text that its column cannot hold. Operands: the file, the column, the most characters it
     *  holds. */
    FILE_TEXT_TOO_LONG,
    /** A delivered file's value, in a column of documents, that its database keeps no document of: no JSON, or a number
     *  of more digits than a double keeps. Operands: the file, the column. */
    FILE_DOCUMENT_NOT_KEPT,
    /** A delivered file with one key in two of its rows. Operands: the file, the key's columns. */
    FILE_KEY_TWICE,
    /** A delivered file that gives both dates of its rows, one of whose ends no later than it starts. Operands: the file,
     *  the key's columns. */
    FILE_PERIOD_BACKWARDS,
    /** A delivered file that gives both dates of its rows, after which two of one key would hold on one day. Operands: the
     *  file, the key's columns. */
    FILE_PERIODS_OVERLAP,
    /** A delivery's file named by its address, and none there. Operand: the address. */
    FILE_NOT_THERE,
    /** A delivery's file named by its address, whose bytes there changed while it was read. Operand: the address. */
    FILE_REPLACED,
    /** A time zone an ingest names that the database has not. Operand: the zone. */
    TIME_ZONE_NOT_KNOWN,
    /** A table a load lands in that holds another ingest's rows, or rows of no batch it knows of. Operands: the table, and
     *  for the second where its batches are recorded. */
    TABLE_OF_ANOTHER_INGEST,
    /** A load or a refresh of a table whose periods were landed from files that say their dates another way. Operand: the
     *  table. */
    PERIODS_LANDED_OTHERWISE,
    /** A load whose request has landed with other files. Operand: the request's id. */
    REQUEST_LANDED_OTHERWISE,
    /** A load whose request has landed with other batch attributes, or none, or some where it has none. Operand: the
     *  request's id. */
    REQUEST_LANDED_WITH_OTHER_ATTRIBUTES,
    /** A refresh whose ingest's barrier does not hold. Operands: the ingest, those its views read. */
    BARRIER_DOES_NOT_HOLD,
    /** A delivery's file of no rows, whose load does not say that it may be. Operands: the file, its dataset. */
    FILE_EMPTY,
    /** Two files of one delivery of a dataset that are the same file, and have rows. Operands: the two, and the dataset. */
    FILE_GIVEN_TWICE,
    /** Two files of a delivery that have rows of one key. Operands: the two, each one of them all, and the key's
     *  columns. */
    FILES_KEY_TWICE,
    /** A delivery's files that have another number of rows than their sender says. Operands: the dataset, how many were
     *  sent, and, counted ({@link #counts}), how many there are. */
    FILES_ROWS_DIFFER,
    /** A file with no column of a name that its dataset has, whose load does not say that it may be missing. Operands: the
     *  file, the columns. */
    FILE_COLUMN_MISSING,
    /** The same of several files that lack the same columns. Operands: the files, the columns. */
    FILES_COLUMN_MISSING,
    /** A file with no column of a name that its dataset has, a value of which every row has. Operands: the file, the columns. */
    FILE_COLUMN_NEEDED,
    /** A request that landed before, when its files were read of other columns than now. Operand: its id. */
    REQUEST_READ_OTHERWISE,
    /** A file, sent with no id, that landed before in a table that only grows. Operands: the file, the dataset. */
    FILE_LANDED_ALREADY,
    /** A view that gives no rows, whose refresh does not say that it may; or, with its day's column, a file of no rows of
     *  a dataset whose rows alone say their day. Operand: the dataset. */
    SNAPSHOT_EMPTY,
    /** A snapshot that would leave less than its ingest keeps of the rows its table has now, whose load does not say that
     *  it may. Operands: its dataset, the share, its partitions' columns where it has any, and two counts
     *  ({@link #counts}): the rows it would leave, and those it would replace. */
    SNAPSHOT_TOO_SMALL,
    /** A milestoned dataset's file, sent with no id, that landed before, its rows or how the model reads it changed since.
     *  Operand: the dataset. */
    FILE_LANDED_BEFORE,
    /** A view or a function a deploy would make, where one of its name is that lite did not deploy for its access point.
     *  Operands: the access point, and the name. */
    DEPLOYED_NAME_TAKEN,
    /** A view where a function is deployed, or the other way. Operands: the access point, its name, what takes it
     *  away, what is there, and what the model has. */
    DEPLOYED_KIND_CHANGED,
    /** A deployed function that would take other parameters. Operands: the access point, its name, what takes it
     *  away. */
    DEPLOYED_PARAMETERS_CHANGED,
    /** A deployed view or function that has one of the model's columns with another type. Operands: the access point, its
     *  name, what takes it away, the column. */
    DEPLOYED_COLUMN_CHANGED,
    /** A deployed view or function with a column that the model has none of. Which, only the database knows. Operands: the
     *  access point, its name, what takes it away, the columns the model gives. */
    DEPLOYED_COLUMN_LOST,
    /** A function that an earlier lite deployed, which its database does not turn into one of today's. Operands: the access
     *  point, its name. */
    DEPLOYED_FORM_OLD,
    /** A deploy of functions where everybody may call each one it makes. Operand: their access points. */
    FUNCTIONS_ARE_EVERYBODYS,
    /** A statement refused because what it reads as it is deployed is not there: told by the database's own code, never
     *  raised ({@code sql.dialect.RaiseSite#codes}), as the three after it. Operands: the access points, each with its
     *  name in the database, the deployment, and last the database's words, which the run has. */
    PRODUCT_NOT_DEPLOYED,
    /** The same, because the reader may not read it. */
    PRODUCT_NOT_ALLOWED,
    /** The same, where the database tells a reader not which of the two. */
    PRODUCT_NOT_FOUND,
    /** A statement refused with one of those codes that reads or writes something else too, which it may be about. */
    PRODUCT_AMONG_OTHERS,
    /** A refresh whose views read two states of another team's access point. Operands: the access point, the ingest. */
    PRODUCT_MOVED,
    /** The same, moved by the refresh itself. Operands: the access point, this team's own that it stands on as it is deployed,
     *  the ingest. */
    PRODUCT_STANDS_ON,
    /** A deploy that would have an access point stand on itself, through other teams' products. Operands: the access point,
     *  the one of another team it reads. */
    PRODUCT_CIRCLE,
    /** A deploy of views or functions that ask who reads them, where the database tells a view no user. Operand: their
     *  access points. */
    READER_UNKNOWN,
    /** A materialized view's function's rows with one key in two of them, where the database holds no table to its key.
     *  Operands: the view, the key's columns. */
    VIEW_KEY_TWICE,
    /** A value a materialized view's function gives that the view's table would not keep as it is: its column's type
     *  would round or cut it. Operands: the view, the column, the column's type. */
    VIEW_VALUE_CHANGED,
    /** A window frame whose computed start comes after its end (merged with #81's frame guard, 2026-11-14). */
    WINDOW_FRAME_INVERTED,
    /** A window frame's computed offset that is negative or empty (S170; merged with #81's frame guard,
     *  2026-11-14). */
    WINDOW_FRAME_OFFSET_INVALID,
    /** A {@code substring} whose start is below 0, whose end is past the text's length, or whose end comes before its
     *  start (A3 of the compatibility program, 2026-11-19; register S383): legend-pure raises there (Java's
     *  {@code String.substring}), and so does the product, in the database. Operands: the start, the end, the length. */
    SUBSTRING_OUT_OF_RANGE,
    /** An assert in a function's body that fails with no message of its caller's (item 3's S6, the user's Q-S6 of
     *  2026-11-22, "all yes"): its condition's kind -- {@code assert}, {@code assertTrue}, {@code fail()} and the guards
     *  whose own sentence needs values the raise cannot carry ({@code assertEquals}, {@code assertNotEquals},
     *  {@code assertEmpty}: a raise carries planned facts, never a value the database computed). No operand. */
    ASSERT_TRUE,
    /** {@code assertFalse} in a body, failing with no message of its caller's. No operand. */
    ASSERT_FALSE,
    /** {@code assertNotEmpty} in a body, failing with no message of its caller's. No operand. */
    ASSERT_NOT_EMPTY,
    /** {@code fail(message)}: the user's own message, the one operand the product writes. */
    USER_FAIL;

    /** U+001C (file separator): the mark a product raise's text opens with, before its kind's name, so a user's
     *  {@code fail} text spelled as a kind's name is never read as that kind (the D part 1 audit's nit and S4,
     *  2026-11-15; the second mark, before a where, went with the where, stage B's BE item 2, 2026-11-21). exec reads it
     *  ({@code exec.RaisedErrors}). */
    public static final char MARK = '\u001c';

    /** What a raise SITE's token opens with (phase D's Phase 2, raises as SITES, 2026-11-16): the {@link #MARK}, then
     *  {@code LG#}, then the site's number in its statement's table ({@code sql.dialect.RaiseSite}); the statement raises
     *  the token alone. The mark opens it so a user's {@code fail} text spelled {@code LG#1} is never read as a site
     *  (the D part 1 audit's S4: the mark exists for that). */
    public static final String TOKEN = MARK + "LG#";

    /** The text a statement raises for its site {@code n}: the mark, then {@code LG#<n>}. */
    public static String token(int n) {
        return TOKEN + n;
    }

    /** How many of a raise's {@code operands}, its last ones, the database counts as it raises and sends behind its site's
     *  token: whole numbers, no row's data; how many rows there are, or where in its file one is, where what reads the
     *  file knows it. A raise sends no other value the database computed (register S389), and no other kind sends any. */
    public int counts(int operands) {
        Integer facts = OF_A_ROW.get(this);
        return facts != null ? operands > facts ? 1 : 0 : this == FILES_ROWS_DIFFER ? 1 : this == SNAPSHOT_TOO_SMALL ? 2 : 0;
    }

    /** Whether it is a refusal of one row of a file. */
    public boolean ofARow() {
        return OF_A_ROW.containsKey(this);
    }

    /** How many facts a refusal of one row of a file has, but where it is. */
    private static final java.util.Map<RaiseKind, Integer> OF_A_ROW = java.util.Map.of(FILE_ROW_WIDTH_DIFFERS, 1,
            FILE_LINE_NOT_AN_OBJECT, 1, FILE_VALUE_MISSING, 2, FILE_NUMBER_NOT_WHOLE, 2, FILE_DOCUMENT_NOT_KEPT, 2,
            FILE_DATE_WRITTEN_OTHERWISE, 3, FILE_TEXT_TOO_LONG, 3);

    /** What parts the counts a raise sends from its token and from one another. */
    public static final char COUNT = ',';

    private static final java.util.regex.Pattern SENT = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(
            TOKEN) + "[1-9][0-9]{0,8}(?:" + COUNT + "[0-9]{1,18})*");

    /** What a raise's text says: the site its token names, and the numbers behind it. */
    public record Sent(int site, java.util.List<Long> numbers) {
        public Sent {
            numbers = java.util.List.copyOf(numbers);
        }
    }

    /** {@code text} read as a site's token and its counts; null where it is none (the mark, {@code LG#}, digits and
     *  counts, nothing else: a user's {@code LG#1}, unmarked, is no token). */
    public static @com.legend.base.Nullable Sent sent(String text) {
        if (!SENT.matcher(text).matches()) {
            return null;
        }
        java.util.List<String> all = java.util.List.of(text.substring(TOKEN.length()).split(String.valueOf(COUNT)));
        return new Sent(Integer.parseInt(all.getFirst()), all.stream().skip(1).map(Long::valueOf).toList());
    }
}
