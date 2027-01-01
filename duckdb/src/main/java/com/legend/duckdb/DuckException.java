package com.legend.duckdb;

/** A statement DuckDB refused or failed: its message, and DuckDB's kind for it (duckdb_error_type). The warehouse's
 *  until the serving path's step 8 (8c, PR #276), the binding's since. */
public final class DuckException extends Exception {

    /** How DuckDB's words begin where a transaction met another's change: to the same row, to the same table or name
     *  in the catalog, or a key the other took. */
    private static final java.util.List<String> CLASHES = java.util.List.of("Conflict on ", "Transaction conflict: ",
            "Catalog write-write conflict ", "Attempting to modify table ",
            "PRIMARY KEY or UNIQUE constraint violation: ");

    private final int kind;

    public DuckException(int kind, String message) {
        super(message);
        this.kind = kind;
    }

    /** A statement stopped before it began (a cancel or a timeout while it waited). */
    public static DuckException cancelledBeforeStart() {
        return new DuckException(Duck.ERROR_INTERRUPT, "INTERRUPT Error: cancelled before start");
    }

    /** A statement DuckDB could not parse. A statement refused while it was prepared carries no kind, only DuckDB's
     *  message, which leads with it ({@code Parser Error: ...}). */
    public boolean parse() {
        return kind == Duck.ERROR_PARSER || leadsWith("Parser Error");
    }

    /** A binder or catalog error: the statement names something that is not there. */
    public boolean bind() {
        return kind == Duck.ERROR_BINDER || kind == Duck.ERROR_CATALOG
                || leadsWith("Binder Error") || leadsWith("Catalog Error");
    }

    /** A transaction refused only because another changed the same thing first. DuckDB's kind does not say it alone: a
     *  failed COMMIT carries that kind whatever failed it, a log it cannot write too, and names its cause only in its
     *  words. So the words are read, and any not known here are no clash. */
    public boolean clash() {
        String words = String.valueOf(getMessage());
        // a catalog's answer that another has made the table first, as it is made or as that is committed
        boolean made = words.contains("(Conflict_409)") && words.contains("AlreadyExistsException");
        if (kind != Duck.ERROR_TRANSACTION) {
            return made && leadsWith("HTTP Error: ");
        }
        String cause = after("Failed to commit: ", after("TransactionContext Error: ", words));
        // and that a table is no longer as this transaction read it, in the catalog's words or, where it has another column, DuckDB's
        return CLASHES.stream().anyMatch(cause::startsWith) || cause.startsWith("Failed to commit Iceberg transaction: ")
                && (made || cause.contains("(Conflict_409)") && cause.contains("CommitFailedException")
                        || cause.contains(" changed incompatibly while retrying commit"));
    }

    private static String after(String lead, String words) {
        return words.startsWith(lead) ? words.substring(lead.length()) : words;
    }

    private boolean leadsWith(String kindName) {
        return String.valueOf(getMessage()).startsWith(kindName);
    }

    /** DuckDB's kind for the failure ({@code duckdb_error_type}); 0 where DuckDB gave none (a refusal while
     *  preparing). */
    public int kind() {
        return kind;
    }

    public boolean interrupted() {
        return kind == Duck.ERROR_INTERRUPT;
    }
}
