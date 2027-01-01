// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.error;

/**
 * THE KIND OF A PRODUCT ERROR RAISED IN A STATEMENT, AND ITS SENTENCE (phase D's D1.1): the error layer's own
 * vocabulary, beside the typed error ({@link DataError#kind}) -- exec parses a raise into its kind and decides nothing
 * more. One name for each of the plan's raise kinds ({@code sql.RaiseKind}, the MIR's bare enum: the two held equal by
 * name, both ways, by {@code ErrorKindTest}).
 *
 * <p>ONE CATALOG, ITS WORDS UPSTREAM'S (the user's ruling of 2026-11-21 ~02:40, replacing Q6 of 2026-11-10's "the
 * product's own wording"): a kind's sentence is legend-pure's (or legend-engine's) wherever upstream has one, the
 * values in it the site's operands as the kind's {@link Form} prints them -- a literal as the program wrote it, a value
 * only the database computed {@code <computed>} (D1, register S389; the SQL never reads it back, the lean-SQL rule).
 * Every audience says the same words: lite's API, the hosts (generated from these forms), legend-pure's PCT and
 * legend-engine's door (which adds its own {@code Raised:} wrapper). Lite's own words only where upstream has none:
 * {@code INSERT_OUT_OF_BOUNDS}, {@code LIST_LENGTHS_DIFFER}, the S170 window frame, and the refusals of a value a
 * database cannot hold (S138, S181, a load's width): each its own kind and sentence, its facts the operands -- a
 * database's name, a function's, a count (stage B's BE-P, 2026-11-21: until then three kinds whose operand was the
 * place's prose). And an in-body assert's failure ({@code ASSERT_TRUE}, {@code ASSERT_FALSE}, {@code ASSERT_NOT_EMPTY}):
 * the assert catalog's own sentences where legend-pure says "Assert failed" (item 3's S6; the user's Q15 = A, lite's
 * assert-failure words on every route, and the tenet of 2026-11-23: lite's own where it is better, the compatibility
 * edge re-spelling upstream's only where a test needs it).
 */
public enum ErrorKind implements ErrorCode {
    /** rem's and quotient's, the dividend its operand (legend-pure's CompiledSupport); Integer / Integer's, no operand:
     *  the interpreter's BigDecimal. */
    DIVIDE_BY_ZERO(Form.of(0, "Division by zero"), Form.any("Cannot divide %1$s by zero")),
    /** legend-engine's bitShiftLeft/Right.pure. */
    SHIFT_OUT_OF_RANGE(Form.any("Unsupported number of bits to shift - max bits allowed is 62")),
    /** [the part's label, the date]: legend-pure's date part accessors. */
    DATE_PART_ABSENT(Form.any("Cannot get %1$s for %2$s", Slot.TEXT, Slot.DATE)),
    /** [the offset, the size]: legend-pure's {@code at} native. */
    INDEX_OUT_OF_BOUNDS(Form.any("The system is trying to get an element at offset %1$s where the collection is of"
            + " size %2$s")),
    /** Lite's own (no upstream text: the D0 inventory's 1.6), as PCT's expected failures pin it. */
    INSERT_OUT_OF_BOUNDS(Form.any("add(set, index, value): index out of bounds")),
    /** [the value]: legend-pure's, the value as Pure prints a Float (K2). */
    SQRT_OF_NEGATIVE(Form.any("Unable to compute sqrt of %1$s", Slot.FLOAT)),
    /** [the function (acos, asin), the value]: legend-pure's, the value as Pure prints a Float. */
    INVERSE_TRIG_OUT_OF_DOMAIN(Form.any("Unable to compute %1$s of %2$s", Slot.TEXT, Slot.FLOAT)),
    /** No operand: legend-pure's interpreter's (Log.java: a result that is infinite or NaN raises). */
    LOG_OUT_OF_DOMAIN(Form.of(0, "The log result overflows Java's Double.MAX_VALUE")),
    /** [the bound] (a size known empty) or [the bound, the size]: legend-pure's toOne/cast. */
    SIZE_NOT_MULTIPLICITY(Form.of(1, "Cannot cast a collection of size 0 to multiplicity %1$s"),
            Form.any("Cannot cast a collection of size %2$s to multiplicity %1$s")),
    /** [low, high]: legend-pure's slice. */
    SLICE_BOUNDS_INVERTED(Form.any("The low bound (%1$s) can't be higher than the high bound (%2$s) in a slice"
            + " operation")),
    /** [day, year, month, day] its attempted date (the month unpadded), or [the component, its literal] (a
     *  fractional second's whole part, as legend-pure validates it): legend-pure's date(). */
    DATE_COMPONENT_INVALID(Form.of(4, "Invalid day: %2$s-%3$s-%4$s"),
            Form.any("Invalid %1$s: %2$s", Slot.TEXT, Slot.WHOLE)),
    /** [the row's class's name, the target's]: legend-pure's cast; the row's class {@code <computed>} where the
     *  database alone knows it (a root with mapped subtypes; S389). */
    CAST_IMPOSSIBLE(Form.any("Cast exception: %1$s cannot be cast to %2$s")),
    /** [the value's run-time class's name -- {@code <computed>} where only the database knows it, a class with
     *  subclasses (S389) -- the needed class's]: legend-pure's cast (Cast.java's sentence of a failed
     *  cast, the classes' names as GenericType.print writes them; the BE audit 2's S2, 2026-11-21: until then "is not
     *  a", which neither upstream says; the audit 3's M3: the names, until then the paths). */
    INSTANCE_NOT_OF(Form.any("Cast exception: %1$s cannot be cast to %2$s")),
    /** [the value as legend-pure prints it (CompiledSupport.matchFailure: "42 instanceOf Integer", a collection's
     *  "[..., ...]"; a value no plan holds {@code <computed>}), the arms]: legend-pure's where no branch takes the value
     *  (no arms named; the BE audit 3's M4, 2026-11-21: until then its type and multiplicity); the resolver's
     *  run-time dispatch, its arms named, where the value is the row only the database held, so legend-pure's
     *  sentence prints it {@code <computed>} (D1, register S389; the BE audit 2's S9, 2026-11-21: until then lite's own
     *  "no arm of [...] accepts the row's run-time type", where upstream has a sentence). */
    MATCH_FAILURE(Form.whenEmpty(1, "Match failure: %1$s"),
            Form.any("Match failure: <computed>")),
    /** legend-pure's Range native. */
    RANGE_STEP_ZERO(Form.any("range step must not be 0")),
    /** [the constraint's id]: legend-engine's. */
    CONSTRAINT_UNEVALUABLE(Form.any("Unable to evaluate constraint [%1$s]: data not available - check your mappings")),
    /** [the constraint's id, its class's simple name]: legend-pure's (DefaultConstraintHandler.java:90,
     *  {@code "Constraint :[" + ruleId + "] violated in the Class " + constraintClass.getName()}), legend-engine's alike
     *  (stage B's B2b S3, 2026-11-24; the user's ruling of 2026-11-24, "keep errors close to pure when cheap/fast": until
     *  then the resolver wrote legend-engine's sentence as a literal, GraphEmission's constMsgCol). A checked graph's
     *  defect text, written by the lowering as data in the answer, never raised: no {@code sql.RaiseKind}
     *  ({@link #isRaise}). */
    CONSTRAINT_VIOLATED(Form.any("Constraint :[%1$s] violated in the Class %2$s")),
    /** [the native's name]: lite's own (no upstream text). */
    LIST_LENGTHS_DIFFER(Form.any("%1$s: the two value lists differ in length")),
    /** legend-pure has none (its maps take any key); legend-engine's on its reference database, DuckDB's own words,
     *  which lite raises on every database (the D0 inventory's K3). */
    MAP_KEYS_MISALIGNED(Form.any("The map key list does not align with the map value list.")),
    MAP_KEY_NULL(Form.any("Map keys can not be NULL.")),
    MAP_KEYS_NOT_UNIQUE(Form.any("Map keys must be unique.")),
    /** [the text]: legend-engine's on its reference database, DuckDB's cast errors (legend-pure's are Java's own
     *  NumberFormatException text), which lite raises on every database. */
    TEXT_NOT_INTEGER(Form.any("Could not convert string '%1$s' to INT64")),
    TEXT_NOT_FLOAT(Form.any("Could not convert string '%1$s' to DOUBLE")),
    TEXT_NOT_DATE(Form.any("Could not parse '%1$s' as a date")),
    /** [the function (acos, asin)]: lite's own (S138: the database holds no NaN, the engine's answer). */
    INVERSE_TRIG_NAN(Form.of(1, "%1$s of a value outside [-1, 1] is NaN, which this database cannot hold")),
    /** Lite's own (S138), parseFloat of the text NaN. */
    PARSED_NAN_NOT_HELD(Form.of(0, "parseFloat of NaN is NaN, which this database cannot hold")),
    /** [the database]: lite's own (S138), a text read as a Float that is NaN or an infinity (the BE audit 2's S7,
     *  2026-11-21: until then the place alone, "NaN or an infinity"). */
    NOT_FINITE_NOT_HELD(Form.of(1, "NaN or an infinity has no %1$s value")),
    /** [the last year, the database] or [the first year, the last, the database]: lite's own, a date the arithmetic
     *  carries past the years the database holds. */
    DATE_PAST_YEARS(Form.of(2, "a date past the year %1$s has no %2$s value"),
            Form.of(3, "a date past the years %1$s-%2$s has no %3$s value")),
    /** [the first year, the last, the database]: lite's own, a date outside the years a database holds, which clamps
     *  one to the end it passed (ClickHouse). */
    DATE_OUTSIDE_YEARS(Form.of(3, "a date outside the years %1$s to %2$s has no %3$s value (it clamps one to the end it"
            + " passed)")),
    /** [the database]: lite's own, an Integer past 64 bits. */
    INTEGER_PAST_64_BITS(Form.of(1, "an integer past 64 bits has no %1$s value")),
    /** Lite's own: a mixed list's DOUBLE rank of an Integer beyond 2^53. */
    MIXED_RANK_INEXACT(Form.of(0, "an Integer beyond 2^53 in a mixed list's order: its DOUBLE rank does not hold it"
            + " exactly (refused until the kinds-kept carrier ranks numbers exactly)")),
    /** [Date or DateTime, the parameter's name, the database, the digits it keeps]: lite's own (S181, never cut;
     *  the unnamed form went 2026-11-21, the BE audit 4's M1: every site names its parameter). */
    PARAMETER_FRACTION_NOT_KEPT(Form.of(4, "the %1$s parameter '%2$s' has more fraction digits than %3$s keeps (%4$s):"
            + " refused, never cut (S181)")),
    /** [the parameter's name, the enumeration, its values]: lite's own. */
    PARAMETER_NOT_OF_ENUMERATION(Form.of(3, "what is given for %1$s is not a value of %2$s [%3$s]")),
    /** [the parameter's name, how many values it takes at least], or [its name] where it takes one: lite's own. */
    PARAMETER_OF_TOO_FEW(Form.of(1, "no value is given for %1$s, which takes one"),
            Form.of(2, "too few values are given for %1$s, which takes at least %2$s")),
    /** [the second, the digits kept]: lite's own (S181), a date()'s fractional second. */
    SECOND_FRACTION_NOT_KEPT(Form.of(2, "the second %1$s has more than %2$s fraction digits, which a date()'s fractional"
            + " second keeps: refused, never cut (S181)")),
    /** [the text, the database, the digits it keeps]: lite's own (S181), a date in a JSON document. */
    TEXT_FRACTION_NOT_KEPT(Form.of(3, "the date '%1$s' has more fraction digits than %2$s keeps (%3$s): refused, never"
            + " cut (S181)")),
    /** [the database, the digits it reads], or [the database, the first day, the last day] it holds to the
     *  nanosecond: lite's own (S181, S399), a date-time an assert compares. */
    JUDGED_INSTANT_NOT_HELD(Form.of(2, "a date-time an assert compares has more fraction digits than %1$s reads in it"
            + " (%2$s): refused, never cut (S181)"), Form.of(3, "a date-time an assert compares to the nanosecond is"
            + " outside the days %1$s holds to the nanosecond (%2$s to %3$s): refused (S181)")),
    /** []: lite's own, an Any value an assert compares that holds a JSON object or array. */
    JUDGED_TREE_NOT_TYPED(Form.of(0, "an Any value an assert compares holds a JSON object or array, which the database"
            + " judge compares by no typed value: refused")),
    /** [the table's column count]: lite's own, a CSV record wider than its table (a load). */
    CSV_TOO_WIDE(Form.of(1, "a record of the CSV file has more cells than its table's %1$s column(s)")),
    /** [the table]: lite's own, as each of the four after it is. */
    TABLE_NOT_AS_DECLARED(Form.of(1, "the table %1$s has a column the model does not declare: a table keeps every column, so"
            + " declare it again" + ErrorKind.OR_ANOTHER_TABLE)),
    /** [the table, the column, the type declared]. */
    TABLE_COLUMN_OF_ANOTHER_TYPE(Form.of(3, "the table %1$s has a column %2$s of another type than %3$s, which the model"
            + " declares: a column keeps its type, so declare that one, or a new column")),
    /** [the table, the column], or [the table, the column, the deployment]. */
    TABLE_WITHOUT_A_COLUMN(Form.of(2, "the table %1$s has no column %2$s, which the model declares required: declare it"
            + " optional ([0..1]), since the rows already there have nothing in it"),
            Form.of(3, "the table %1$s has no column %2$s, which the model declares: deploy %3$s first")),
    /** [the table], or [the table, the key declared]. */
    TABLE_KEYED_OTHERWISE(Form.of(1, "the table %1$s has a key, and the model declares none: a table keeps its key, so declare"
            + " that one" + ErrorKind.OR_ANOTHER_TABLE),
            Form.of(2, "the table %1$s has another key than %2$s, which the model declares: a table keeps its key, so declare"
                    + " that one" + ErrorKind.OR_ANOTHER_TABLE)),
    /** [the table]. */
    TABLE_KEPT_OTHERWISE(Form.of(1, "the table %1$s is kept by another write mode than the one the model declares: a table keeps"
            + " its write mode, so declare that one" + ErrorKind.OR_ANOTHER_TABLE)),
    /** [the ingest, the table, the deployment]: lite's own. */
    TABLE_NOT_DEPLOYED(Form.of(3, "%1$s has no table %2$s yet: deploy %3$s first")),
    /** [the table]: lite's own. */
    TABLE_NOT_ICEBERG(Form.of(1, "the table %1$s is there already and is no Iceberg table, and its deployment says 'as Iceberg':"
            + " a table is never turned into one, so give the ingest a dataset group of its own (datasetGroup=...)")),
    /** [the file, the columns]: lite's own. */
    FILE_HEADER_DIFFERS(Form.of(2, "the file '%1$s': its header is not the columns the model declares, in order: %2$s")),
    /** [the file, the column, what it holds]: lite's own. */
    FILE_NOT_AS_DECLARED(Form.of(3, "the file '%1$s' has no column %2$s that holds %3$s, which the model declares")),
    /** [the file]: lite's own. */
    FILE_NOT_WHOLE(Form.of(1, "the file '%1$s' is not a whole Parquet file")),
    /** [the file]: lite's own, of a database whose reader finds no end of such a header. */
    FILE_HEADER_BREAKS_OTHERWISE(Form.of(1, "the file '%1$s' has a line break in the name of a column, and its lines end in another"
            + " kind of line break, which its database cannot read: write the names of its columns on one line")),
    /** [the file, the column]: lite's own. */
    FILE_COLUMN_TWICE(Form.of(2, "the file '%1$s' has two columns named %2$s")),
    /** [the file]; of a row whose place is known, the forms of {@link #ofARow} too: lite's own, as of the six after it. */
    FILE_ROW_WIDTH_DIFFERS(ofARow(1, "one of its rows has more values than its header, or fewer",
            "it has more values than the header, or fewer")),
    /** [the file]. */
    FILE_LINE_NOT_AN_OBJECT(ofARow(1, "one of its lines is not one JSON object, or has a name twice",
            "it is not one JSON object, or has a name twice")),
    /** [the file, the column]. */
    FILE_VALUE_MISSING(ofARow(2, "one of its lines has no value in its column %2$s, which must have one",
            "it has no value in its column %2$s, which must have one")),
    /** [the file, the column]. */
    FILE_NUMBER_NOT_WHOLE(ofARow(2, "a value in its column %2$s is not a whole number the column holds",
            "its column %2$s is not a whole number the column holds")),
    /** [the file, the column, the format]. */
    FILE_DATE_WRITTEN_OTHERWISE(ofARow(3, "a value in its column %2$s is not written as %3$s",
            "its column %2$s is not written as %3$s")),
    /** [the file, the column, the characters]. */
    FILE_TEXT_TOO_LONG(ofARow(3, "a text in its column %2$s has more than %3$s characters",
            "the text in its column %2$s has more than %3$s characters")),
    /** [the file, the column]. */
    FILE_DOCUMENT_NOT_KEPT(ofARow(2, "a value in its column %2$s is not JSON, or has a number of more digits than a double keeps",
            "its column %2$s is not JSON, or has a number of more digits than a double keeps")),
    /** [the file, the key's columns]: lite's own. */
    FILE_KEY_TWICE(Form.of(2, "the file '%1$s': two of its rows have the same %2$s")),
    /** [the file, the key's columns]: lite's own. */
    FILE_PERIOD_BACKWARDS(Form.of(2, "%1$s: a row of some %2$s ends on the day it starts or before it")),
    /** [the file, the key's columns]: lite's own. */
    FILE_PERIODS_OVERLAP(Form.of(2, "%1$s: two rows of one %2$s would hold on the same day, among its own or beside"
            + " those kept: send the one that ends sooner with its new end")),
    /** [the address]: lite's own. */
    FILE_NOT_THERE(Form.of(1, "there is no file at '%1$s'")),
    /** [the address]: lite's own. */
    FILE_REPLACED(Form.of(1, "the file '%1$s' was replaced while it was read: load it again")),
    /** [the zone]: lite's own. */
    TIME_ZONE_NOT_KNOWN(Form.of(1, "the database has no time zone named %1$s")),
    /** [the table], or [the table, where its batches would be recorded]: lite's own. */
    TABLE_OF_ANOTHER_INGEST(Form.of(1, "the table %1$s holds another ingest's rows: give this one a dataset group of its"
            + " own (datasetGroup=...)"),
            Form.of(2, "the table %1$s holds rows that no batch in %2$s brought")),
    /** [the table]: lite's own. */
    PERIODS_LANDED_OTHERWISE(Form.of(1, "the periods %1$s keeps were landed while its model said their dates another way (its"
            + " read mode, partitions, coalesceTimelineMode, or one date or both), and do not say enough for this one: land it as a"
            + " dataset of another name")),
    /** [the request's id]: lite's own. */
    REQUEST_LANDED_OTHERWISE(Form.of(1, "the request %1$s has landed with other files: another delivery needs an id of"
            + " its own")),
    /** [the request's id]: lite's own. */
    REQUEST_LANDED_WITH_OTHER_ATTRIBUTES(Form.of(1, "the request %1$s has landed with other batch attributes, and a batch's"
            + " record is never changed: a delivery that is new needs an id of its own (%2$s)").by(Way.REQUEST, 0)),
    /** [the ingest, those its views read]: lite's own. */
    BARRIER_DOES_NOT_HOLD(Form.of(2, "the views of %1$s wait, and none is refreshed: their barrier does not hold over the"
            + " last batches of %2$s (%3$s refreshes them all the same)").by(Way.IGNORE_BARRIER, 0)),
    /** [the file, the dataset]: lite's own. */
    FILE_EMPTY(Form.of(2, "the file '%1$s' is empty: say that it may be (%3$s)").by(Way.MAY_BE_EMPTY, 1)),
    /** [the file, the other, the dataset]: lite's own. */
    FILE_GIVEN_TWICE(Form.of(3, "the files '%1$s' and '%2$s' of %3$s are the same file: give it once")),
    /** [the file, the other, the key's columns]: lite's own. */
    FILES_KEY_TWICE(Form.of(3, "the files '%1$s' and '%2$s' have rows with the same %3$s")),
    /** [the dataset, the rows sent, the rows there are]: lite's own. */
    FILES_ROWS_DIFFER(Form.of(3, "the files of %1$s have %3$s rows, and %2$s were sent")),
    /** [the file, the columns]: lite's own. */
    FILE_COLUMN_MISSING(Form.of(2, "the file '%1$s' has no column %2$s: say that it may be missing (%3$s)").by(
            Way.MAY_BE_MISSING, 1)),
    /** [the files, each in quotes, the columns]: lite's own. */
    FILES_COLUMN_MISSING(Form.of(2, "the files %1$s have no column %2$s: say that it may be missing (%3$s)").by(
            Way.MAY_BE_MISSING, 1)),
    /** [the file, the columns]: lite's own. */
    FILE_COLUMN_NEEDED(Form.of(2, "the file '%1$s' has no column %2$s, which the model says every row has")),
    /** [the request's id]: lite's own. */
    REQUEST_READ_OTHERWISE(Form.of(1, "the request %1$s has landed, and the model reads more of its files' columns now: to land"
            + " them again, give them an id of their own (%2$s)").by(Way.REQUEST, 0)),
    /** [the file, the dataset]: lite's own. */
    FILE_LANDED_ALREADY(Form.of(2, "the file '%1$s' landed before, and %2$s only grows, so its rows would be there twice: to"
            + " land it again, give it an id of its own (%3$s)").by(Way.REQUEST, 1)),
    /** [the dataset]: lite's own. */
    SNAPSHOT_EMPTY(Form.of(1, "the snapshot of %1$s is empty: say that it may be (%2$s)").by(Way.MAY_BE_EMPTY, 0),
            Form.of(2, "the snapshot of %1$s is empty, and only its rows say its day (%2$s): a day with nothing in it lands"
                    + " where the delivery says the day (batchAttributesType)")),
    /** [the dataset, the share its ingest keeps, the rows it would leave, those it has], or, of a partitioned one, [the
     *  dataset, the share, its partitions' columns, the rows it would leave, those its partitions have]: lite's own. */
    SNAPSHOT_TOO_SMALL(Form.of(4, "the snapshot of %1$s would leave %3$s of the %4$s rows it has now, and its ingest keeps at"
            + " least %2$s: say that it may (%5$s)").by(Way.MAY_BE_EMPTY, 0),
            Form.of(5, "the snapshot of %1$s would leave %4$s of the %5$s rows that the partitions it replaces (by %3$s)"
                    + " have now, and its ingest keeps at least %2$s: say that it may (%6$s)").by(Way.MAY_BE_EMPTY, 0)),
    /** [the dataset]: lite's own. */
    FILE_LANDED_BEFORE(Form.of(1, "the file for %1$s landed before, and its rows or how it is read have changed since: to land"
            + " it again, give it an id of its own (%2$s)").by(Way.REQUEST, 0)),
    /** [the access point, the name]: lite's own. */
    DEPLOYED_NAME_TAKEN(Form.of(2, "the access point %1$s is deployed as %2$s, and something of that name is there that"
            + " legend-lite did not deploy for it: it is left as it was")),
    /** [the access point, the name, what takes it away, what is there, what the model has]: lite's own. */
    DEPLOYED_KIND_CHANGED(Form.of(5, "the access point %1$s is deployed as %2$s, a %4$s, and would be a %5$s"
            + ErrorKind.ONLY_GROWS)),
    /** [the access point, the name, what takes it away]: lite's own. */
    DEPLOYED_PARAMETERS_CHANGED(Form.of(3, "the access point %1$s is deployed as %2$s with other parameters"
            + ErrorKind.ONLY_GROWS)),
    /** [the access point, the name, what takes it away, the column]: lite's own. */
    DEPLOYED_COLUMN_CHANGED(Form.of(4, "the access point %1$s is deployed as %2$s, where %4$s has another type"
            + ErrorKind.ONLY_GROWS)),
    /** [the access point, the name, what takes it away, the columns the model gives]: lite's own. */
    DEPLOYED_COLUMN_LOST(Form.of(4, "the access point %1$s is deployed as %2$s with a column that the model does not give any"
            + " more (it gives %4$s)" + ErrorKind.ONLY_GROWS)),
    /** [the access point, the name, what takes away every function of its deployment]: lite's own. */
    DEPLOYED_FORM_OLD(Form.of(3, "the access point %1$s is deployed as %2$s by an earlier legend-lite, in a form that the"
            + " database turns into no other: have %3$s run, which is every function of this deployment, and deploy again:"
            + " whoever reads one loses it, until they are given the right again")),
    /** [the access points]: lite's own. */
    FUNCTIONS_ARE_EVERYBODYS(Form.of(1, "everybody may call each new function of the account that deploys here, so none is"
            + " made (%1$s): an administrator runs ALTER DEFAULT PRIVILEGES FOR ROLE <that account> REVOKE EXECUTE ON"
            + " FUNCTIONS FROM PUBLIC in this database, once")),
    /** [the access points and their names in the database, the deployment, the database's words]: lite's own. */
    PRODUCT_NOT_DEPLOYED(Form.of(3, "%1$s is not there as this model has it: deploy %2$s first. The database says: %3$s")),
    /** As {@link #PRODUCT_NOT_DEPLOYED}'s. */
    PRODUCT_NOT_ALLOWED(Form.of(3, "this account may not read %1$s: ask for access to it. The database says: %3$s")),
    /** As {@link #PRODUCT_NOT_DEPLOYED}'s. */
    PRODUCT_NOT_FOUND(Form.of(3, "%1$s is not there as this model has it, or this account may not read it: deploy %2$s"
            + " first, or ask for access to it. The database says: %3$s")),
    /** As {@link #PRODUCT_NOT_DEPLOYED}'s. */
    PRODUCT_AMONG_OTHERS(Form.of(3, "the database refused a statement that reads %1$s and something else: one of them is not"
            + " there as this model has it (deploy %2$s first, and read what its answer says of it), or this account may not use it"
            + " (ask for access to it). The database says: %3$s")),
    /** [the access point, the ingest]: lite's own. */
    PRODUCT_MOVED(Form.of(2, "%1$s changed while %2$s was refreshed: refresh it again")),
    /** [the access point, this team's own that it stands on, the ingest]: lite's own. */
    PRODUCT_STANDS_ON(Form.of(3, "%1$s stands on %2$s as it is deployed, and this model does not say so: refresh %3$s by a model that"
            + " has %1$s as it is deployed")),
    /** [the access point, the one of another team it reads]: lite's own. */
    PRODUCT_CIRCLE(Form.of(2, "%1$s reads %2$s, which stands on %1$s")),
    /** [the access points]: lite's own. */
    READER_UNKNOWN(Form.of(1, "the database tells a view no user here, so an access point that asks who reads it would"
            + " answer nobody's rows (%1$s): none is deployed")),
    /** [the view, the key's columns]: lite's own. */
    VIEW_KEY_TWICE(Form.of(2, "the view %1$s: two of its function's rows have the same %2$s")),
    /** [the view, the column, the column's type]: lite's own. */
    VIEW_VALUE_CHANGED(Form.of(3, "the view %1$s: its function gives a value in the column %2$s that its table, which keeps"
            + " the column as %3$s, would change")),
    /** legend-engine's rows()/_range() assert, verbatim (#81's frame guard). */
    WINDOW_FRAME_INVERTED(Form.any("Invalid window frame boundary - lower bound of window frame cannot be greater than"
            + " the upper bound!")),
    /** Lite's own (S170). */
    WINDOW_FRAME_OFFSET_INVALID(Form.any("Invalid window frame boundary - a window frame bound written -(n) is n before"
            + " the current row and any other n after it, so a computed n must be neither negative nor empty"
            + " (docs/SEMANTICS_REGISTER.md S170)")),
    /** [the start, the end, the length]: legend-pure's String.substring raise, Java's own words (S383). */
    SUBSTRING_OUT_OF_RANGE(Form.any("Range [%1$s, %2$s) out of bounds for length %3$s")),
    /** An in-body assert's failure with no message of its caller's (item 3's S6): the one catalog's sentence of the
     *  assert's kind (lite's words, the user's Q15 = A and Q-S6 -- one catalog for an assert's failure wherever it
     *  fails). No values: a raise carries facts fixed at planning, never a value the database computed. */
    ASSERT_TRUE(Form.of(0, AssertKind.TRUE.template())),
    /** {@code assertFalse}'s, as {@link #ASSERT_TRUE}. */
    ASSERT_FALSE(Form.of(0, AssertKind.FALSE.template())),
    /** {@code assertNotEmpty}'s, as {@link #ASSERT_TRUE}. */
    ASSERT_NOT_EMPTY(Form.of(0, AssertKind.NOT_EMPTY.template())),
    /** {@code fail(message)}: the user's own message is the error's text. ({@code fail()} with none raises
     *  {@link #ASSERT_TRUE} since item 3's S6; the bare form stays for a plan that names the kind with no operand.) */
    USER_FAIL(Form.of(0, "fail"), Form.any("fail: %1$s")),
    /** A failure the database raised with no site of lite's (phase D's Phase 2, item 4, 2026-11-16; the user's ruling:
     *  "I'm good with database only giving the database message too"): its message is the database's own, verbatim,
     *  carried as the database's ({@link DataError#databaseMessage}), its SQLSTATE where the driver gives one. Not a
     *  raise kind: no statement writes it. */
    DATABASE_ERROR(Form.of(0, "the database refused the statement"),
            Form.any("the database refused the statement: %1$s")),
    /** A session that could not be opened, or a connection lost (a driver's SQLSTATE class 08): the database's own
     *  message, as {@link #DATABASE_ERROR}'s. Not a raise kind. */
    CONNECTION_ERROR(Form.of(0, "the connection to the database failed"),
            Form.any("the connection to the database failed: %1$s")),
    /** A load's file larger than the load admits (J25 of the edge audit, 2026-11-17): [the file, its bytes, its
     *  characters, the limit in megabytes], legend-pure's CsvReader.readCsv words ({@link Form#fileSize}: the text's
     *  length in megabytes to two places). The run refuses it before any statement reads it. Not a raise kind. */
    FILE_TOO_LARGE(Form.fileSize()),
    /** A load's statement the database refused: [the table it fills, the database's own message], lite's own words
     *  (docs/DATA_DELIVERY_DESIGN_2026_11_10.md §3 rule 5: a refusal names its data). Not a raise kind (stage B's BE,
     *  2026-11-21: until then the plan carried "the data of the table ..." as a load step's prose). */
    LOAD_REFUSED(Form.of(2, "the data of the table %1$s: %2$s")),
    /** A statement binding a data: payload the database refused: [the payload digest's head, its characters, the
     *  database's own message], lite's own words (the B checkpoint's tenets audit, LOW 4). Not a raise kind (stage B's
     *  BE, 2026-11-21: until then the plan carried the payload's label as prose). */
    PAYLOAD_REFUSED(Form.of(3, "the statement reading the data: payload %1$s (%2$s characters) was refused: %3$s"));

    /** How a form prints one value of a site's operands (the site's record's values are these prints). */
    public enum Slot {
        /** As the program wrote it: a text itself, an Integer's digits, a Float as Pure prints one, a Decimal's plain
         *  digits, a Boolean's word, a date's ISO text. */
        TEXT,
        /** A date literal at the precision it was written, {@code +0000} from a minute on (legend-pure's
         *  DateFormat.append); any other value as {@link #TEXT}. */
        DATE,
        /** A number as Pure prints a Float (an Integer's too: {@code 4.0}); any other value as {@link #TEXT}. */
        FLOAT,
        /** A number's whole part, truncated toward zero, as legend-pure's date() validates a fractional second
         *  ({@code second.intValue()}; the BE audit 2's S2, 2026-11-21: until then its plain digits); any other as
         *  {@link #TEXT}. */
        WHOLE
    }

    /**
     * One of a kind's sentences: chosen by the number of values (any, where {@code arity} is negative) and, where
     * {@code emptySlot} is not negative, by that value being empty; the first form of the kind that takes the values
     * says them. {@code template} is a format over the values, positional ({@code %1$s}, ...); {@code slots} how each is
     * printed ({@link Slot#TEXT} past the last). {@code way}: what goes on in spite of it, or null, which the template says
     * past its values, of the value {@code of}, from 0.
     */
    public record Form(int arity, int emptySlot, String template, java.util.List<Slot> slots, Shape shape,
            @com.legend.base.Nullable Way way, int of) {

        /** How a form says its values. */
        public enum Shape {
            /** {@code template} over the values. */
            TEMPLATE,
            /** A load's file larger than its limit: [the file, bytes, characters, limit in megabytes]. */
            FILE_SIZE
        }

        public Form {
            slots = java.util.List.copyOf(slots);
        }

        static Form of(int arity, String template, Slot... slots) {
            return new Form(arity, -1, template, java.util.List.of(slots), Shape.TEMPLATE, null, 0);
        }

        static Form any(String template, Slot... slots) {
            return of(-1, template, slots);
        }

        static Form whenEmpty(int slot, String template, Slot... slots) {
            return new Form(-1, slot, template, java.util.List.of(slots), Shape.TEMPLATE, null, 0);
        }

        static Form fileSize() {
            return new Form(4, -1, "Unable to read the CSV file '%1$s' Execution error at ??, \"File is too large, file"
                    + " was %2$s Mb, limit is %3$s Mb\"", java.util.List.of(), Shape.FILE_SIZE, null, 0);
        }

        Form by(Way way, int of) {
            return new Form(arity, emptySlot, template, slots, shape, way, of);
        }

        /** How value {@code i} is printed. */
        public Slot slot(int i) {
            return i < slots.size() ? slots.get(i) : Slot.TEXT;
        }

        boolean takes(int size, java.util.function.IntPredicate empty) {
            return (arity < 0 || arity == size) && size + (way == null ? 0 : 1) >= named()
                    && (emptySlot < 0 || emptySlot < size && empty.test(emptySlot));
        }

        /** The values the template names: its highest {@code %n$s} (the BE audit 2's S5, 2026-11-21: a site with fewer
         *  operands is no form's, refused by name, never a format's own error). */
        int named() {
            int n = 0;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("%(\\d+)\\$s").matcher(template);
            while (m.find()) {
                n = Math.max(n, Integer.parseInt(m.group(1)));
            }
            return n;
        }

        String say(java.util.List<String> values) {
            return switch (shape) {
                case TEMPLATE -> String.format(java.util.Locale.ROOT, template, (way == null ? values : java.util.stream.Stream
                        .concat(values.stream(), java.util.stream.Stream.of(way.member(values.get(of)))).toList())
                                .toArray());
                case FILE_SIZE -> String.format(java.util.Locale.ROOT, template, values.get(0),
                        String.format(java.util.Locale.ROOT, "%.2f",
                                Long.parseLong(values.get(2)) * 1.0 / (1024 * 1024L)), values.get(3));
            };
        }
    }

    /** Whether the kind is the database's own failure ({@link #DATABASE_ERROR}, {@link #CONNECTION_ERROR}), never a
     *  raise a statement writes. */
    public boolean isDatabases() {
        return this == DATABASE_ERROR || this == CONNECTION_ERROR;
    }

    /** Whether a statement raises the kind, or the database's own code tells it ({@code sql.RaiseKind} names it): every kind but the database's own
     *  failures, a load's refused file ({@link #FILE_TOO_LARGE}, refused by the run before a statement), a load's or
     *  a payload's statement the database refused ({@link #LOAD_REFUSED}, {@link #PAYLOAD_REFUSED}: its words around
     *  the database's) and a checked graph's violated or unevaluable constraint ({@link #CONSTRAINT_VIOLATED},
     *  {@link #CONSTRAINT_UNEVALUABLE}: its defect text, data in an answer; the latter since B2b's S7a, 2026-11-25). */
    public boolean isRaise() {
        return !isDatabases() && this != FILE_TOO_LARGE && this != LOAD_REFUSED && this != PAYLOAD_REFUSED
                && this != CONSTRAINT_VIOLATED && this != CONSTRAINT_UNEVALUABLE;
    }

    /** How the refusal of a table's change that no deploy makes ends. */
    private static final String OR_ANOTHER_TABLE = ", or give the dataset another name, which makes a new table";

    /** How the refusal of a deployed view's or function's change ends, its third value the statements that take it away. */
    private static final String ONLY_GROWS = ": a deployed data product only gains columns, so leave this one as it is and"
            + " make the change in a new access point beside it, or, if nobody uses it yet, have %3$s run and deploy again:"
            + " whoever reads it loses it";

    /** A value the database computed and no plan holds, as every audience prints it (D1, register S389). */
    public static final String COMPUTED = "<computed>";

    /** The forms of a refusal of one row of a file, of {@code facts} values, the file first: {@code some}, where its place is not
     *  known; and {@code its} with the place after them. The place is the line of the file it begins on, the first 1; or, where a
     *  line is not known, how many lines the file's header is, nothing where it has none, and then which row it is, the header
     *  counted. */
    private static Form[] ofARow(int facts, String some, String its) {
        String file = "the file '%1$s'";
        return new Form[] {Form.of(facts, file + ": " + some),
                Form.of(facts + 1, file + ", line %" + (facts + 1) + "$s: " + its),
                new Form(facts + 2, facts, file + ", row %" + (facts + 2) + "$s: " + its, java.util.List.of(), Form.Shape.TEMPLATE,
                        null, 0),
                Form.of(facts + 2, file + ", row %" + (facts + 2) + "$s, its header counted: " + its)};
    }

    private final java.util.List<Form> forms;

    ErrorKind(Form... forms) {
        this.forms = java.util.List.of(forms);
    }

    /** The kind's forms, in the order they are tried (the hosts' tables are generated from them). */
    public java.util.List<Form> forms() {
        return forms;
    }

    /** The form that says {@code size} values, {@code empty} telling which are empty; refused by name where none does
     *  (a site built otherwise than its kind's sentence reads it: a defect of the site). */
    public Form form(int size, java.util.function.IntPredicate empty) {
        for (Form f : forms) {
            if (f.takes(size, empty)) {
                return f;
            }
        }
        throw new IllegalStateException("no sentence of " + name() + " says " + size + " values");
    }

    @Override
    public String family() {
        return "run";
    }

    /** The kind's sentence over {@code values}, each printed as its form's slot says. */
    @Override
    public String sentence(java.util.List<String> values) {
        return form(values.size(), i -> values.get(i).isEmpty()).say(values);
    }
}
