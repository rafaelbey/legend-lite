// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.error.DataError;
import com.legend.model.ConnectionDefinition.DatabaseType;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link HistoryLoads} on a DuckDB file. */
class HistoryLoadsDuckDbTest extends HistoryLoads {

    private int databases;

    @Override
    boolean readsAnyHeader() {
        return false;
    }

    @Override
    DatabaseType type() {
        return DatabaseType.DuckDB;
    }

    @Override
    Db database() {
        return new Db("type: DuckDB; specification: DuckDB { path: '" + dir.resolve("history-" + ++databases + ".duckdb")
                .toString().replace('\\', '/') + "'; }; auth: Test;", null);
    }

    @Override
    List<String> lasting(Project p) {
        return p.rows("SELECT * FROM (SELECT 'schema' AS k, schema_name AS s, schema_name AS n FROM duckdb_schemas() WHERE NOT internal"
                + " AND database_name = current_database() UNION ALL SELECT 'table', schema_name, table_name || ' ' || sql FROM"
                + " duckdb_tables() WHERE NOT internal AND NOT temporary UNION ALL SELECT 'view', schema_name, view_name || ' ' ||"
                + " sql FROM duckdb_views() WHERE NOT internal AND NOT temporary UNION ALL SELECT 'index', schema_name, index_name"
                + " FROM duckdb_indexes() UNION ALL SELECT 'sequence', schema_name, sequence_name FROM duckdb_sequences() WHERE NOT"
                + " temporary UNION ALL SELECT 'type', schema_name, type_name FROM duckdb_types() WHERE NOT internal AND"
                + " database_name = current_database() UNION ALL SELECT 'function', schema_name, function_name FROM"
                + " duckdb_functions() WHERE NOT internal) ORDER BY ALL");
    }

    @Override
    void landed(int loads) {
        assertTrue(loads >= 1, "one of them at least");
    }

    @Override
    boolean readsPastAByteOrderMark() {
        return true;
    }

    @Override
    boolean keepsADocumentsText() {
        return true;
    }

    @Override
    boolean takesALooseDocument() {
        return true;
    }

    @Override
    boolean holdsRowsToAKey() {
        return false;
    }

    @Test
    void itsReaderTakesTheReadersOwn() throws Exception {
        for (var file : READERS_OWN.entrySet()) {
            assertEquals(file.getValue(), readersOwn(file.getKey()), file.getKey());
        }
    }

    /** A table that keeps history has no index of its key, and is told by its key all the same: a file with one key
     *  twice is refused by its name, and a model with another key too. One made before, with an index, loads as it did. */
    @Test
    void aTableKeepsItsKeyWithoutAnIndexOfIt() throws Exception {
        String t = "[ T( ID: Varchar(8)[1], P: Varchar(8)[1], N: BigInt ) pk=[ ID ]; ]";
        String milestoned = "Delta<" + HEADED + "> writeMode=BatchMilestoned";
        Db db = database();
        Project p = new Project(db, "t::Feed", milestoned, t, "");
        String header = "ID,P,N\n";
        p.load(null, "T", header + "a,x,1\nb,x,2\n");
        String indexes = "SELECT count(*) FROM duckdb_constraints() WHERE table_name = 'T' AND constraint_type = 'PRIMARY KEY'";
        assertEquals(List.of("0"), p.rows(indexes));
        String twice = refused("a key twice", () -> p.load(null, "T", header + "c,x,1\nc,y,2\n"));
        assertTrue(twice.contains("two of its rows have the same ID"), twice);
        String other = refused("another key", () -> new Project(db, "t::Feed", milestoned, t.replace("pk=[ ID ]",
                "pk=[ ID, P ]"), "").load(null, "T", header + "a,x,1\n"));
        assertTrue(other.contains("the table T has another key than ID, P, which the model declares"), other);
        p.change("CREATE TABLE before (id VARCHAR, p VARCHAR NOT NULL, n BIGINT, lake_digest VARCHAR NOT NULL, lake_in_id BIGINT,"
                + " lake_out_id BIGINT NOT NULL, PRIMARY KEY (id, lake_in_id), CHECK (n > 0))");
        p.change("INSERT INTO before SELECT * FROM t");
        p.change("DROP TABLE t");
        p.change("ALTER TABLE before RENAME TO \"T\"");
        assertEquals(List.of("T,2,false,2,1,1,0"), p.load(null, "T", header + "a,x,3\nc,x,4\n"));
        assertEquals(List.of("1"), p.rows(indexes));
        assertEquals(List.of("a,1", "a,3", "b,2", "c,4"), p.rows("SELECT id, n FROM t ORDER BY 1, 2"));
    }

    @Test
    void aTablesKeyIsToldByItsColumnsNames() throws Exception {
        aKeyIsToldByItsColumnsNames();
    }

    @Test
    void everyReadOfADocumentReadsItsJson() throws Exception {
        aDocumentIsReadAsItsJson();
    }

    /** A document read of a JSON file is kept as its file writes it, without the spaces between its parts. Its JSON
     *  functions would write a number again as a double does, so a line's texts and numbers are tagged before they
     *  read it: a number keeps its digits, and no text of the file is taken for a tag, whatever it holds. */
    @Test
    void aDocumentOfAJsonFileIsKeptAsItsFileWritesIt() throws Exception {
        List<String> documents = List.of(
                "{\"y\":12345678901234567.89,\"z\":1.10,\"w\":[0.30000000000000004,1e3,\"1.50\",-0.0,1E+2]}",
                "1.10", "-5", "true", "\"\"", "\"s\"", "\"n\"", "\"n1.5\"", "\"name\"", "\"say \\\"no\\\" 12 \\\\\"",
                "\"\\u0001\\u0002true\"", "[\"\\u0001\\u00025\"]", "{\"a\":\"say \\\"\\u0001\\u0002hi\"}",
                "\"\\u0002\\u0003\\u0004\"", "[1,2.50,{\"k 1.5\":\"v\",\"n\":null,\"s\":true,\"\":\"\"}]",
                "{\"a\":[1.10,{\"b\":[2.20,{\"c\":3.30}]}]}", "[1.0,\"s1.0\",\"n1.0\"]", "{\"x\":1,\"x\":2.50}");
        StringBuilder file = new StringBuilder();
        for (int i = 0; i < documents.size(); i++) {
            file.append("{\"ID\": ").append(i).append(", \"DOC\": ").append(documents.get(i)).append(" }\n");
        }
        Project p = new Project(database(), "t::Documents", "JSON", "[ DOCUMENTS( ID: BigInt[1], DOC: Variant ); ]");
        p.load(null, "DOCUMENTS", file.toString());
        assertEquals(documents, p.rows("SELECT CAST(doc AS VARCHAR) FROM documents ORDER BY id"));
    }

    /** Its JSON functions read a comma after an object's last member, and its reader of text leaves a byte-order mark
     *  out; any other line that is no JSON object is refused by the file's name, and one with a name twice, of which
     *  its JSON functions would read the first. They are asked the line's own names: one twice inside a member is as
     *  its file writes it. */
    @Test
    void itsReaderTakesSomeOfTheJsonReadersOwn() throws Exception {
        for (var file : JSON_READERS_OWN.entrySet()) {
            if (file.getKey().contains(",}") || file.getKey().startsWith("\uFEFF")) {
                assertEquals(file.getValue(), jsonReadersOwn(file.getKey()), file.getKey());
            } else {
                String said = String.valueOf(assertThrows(DataError.class, () -> jsonReadersOwn(file.getKey()), file.getKey())
                        .getMessage());
                assertTrue(said.startsWith("the file 'T-") && withoutItsRow(said).contains(": one of its lines is not one JSON object"), said);
            }
        }
        for (String file : JSON_NAMES_TWICE) {
            String said = String.valueOf(assertThrows(DataError.class, () -> jsonReadersOwn(file), file).getMessage());
            assertTrue(said.startsWith("the file 'T-") && withoutItsRow(said).contains(": one of its lines is not one JSON object, or has a"
                    + " name twice"), said);
        }
        assertEquals(List.of("a,1"), jsonReadersOwn(JSON_NAME_TWICE_WITHIN));
        assertEquals(List.of("a,10000000000000000"), jsonReadersOwn(JSON_EXPONENT));
        // it reads a whole number's column by nineteen digits past the point, and as a double
        assertEquals(List.of("a,1"), jsonReadersOwn(JSON_FRACTION));
        assertEquals(List.of("a,1"), jsonReadersOwn(JSON_FRACTION_WITH_EXPONENT));
        for (String file : JSON_TINY) {
            assertEquals(List.of("a,0"), jsonReadersOwn(file), file);
        }
        // a decimal is read by its digits, however it is written
        for (var file : JSON_DECIMALS_NO_DOUBLE_KEEPS.entrySet()) {
            assertEquals(List.of(file.getValue()), jsonDecimals(file.getKey()), file.getKey());
        }
        assertEquals(1, jsonReadersOwn(JSON_NOTHING_IN_A_TEXT).size());
    }

    /** Its reader of CSV passes by an empty line without a word: the line of a row of such a file is not known, so its row is
     *  told, and called that. */
    @Test
    void aRowOfAFileWithAnEmptyLineIsToldByItsRow() throws Exception {
        for (String headed : List.of("CSV(parseHeader=true)", "CSV")) {
            Project p = new Project(database(), "t::One", "Delta<" + headed + "> writeMode=AppendOnly", "[ T( ID: Varchar(3)[1], N:"
                    + " BigInt ); ]", "");
            String said = refused("after an empty line", () -> p.load(null, "T", (headed.equals("CSV") ? "" : "ID,N\n")
                    + "a,1\n\nb,x\n"));
            assertTrue(said.contains(headed.equals("CSV") ? ".csv', row 2: its column N" : ".csv', row 3, its header counted: its"
                    + " column N"), said);
        }
    }

    /** A row that its reader cannot read is told by its line after empty lines too, whichever way lines end. */
    @Test
    void aRowOfAnotherWidthAfterEmptyLinesIsToldByItsLine() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt[1], N: BigInt ); ]");
        for (String end : List.of("\n", "\r\n", "\r")) {
            for (int empty = 0; empty < 4; empty++) {
                String file = "ID,N\n1,1\n" + "\n".repeat(empty) + "3\n4,4\n";
                int line = 3 + empty;
                String said = refused("a short row", () -> p.load(null, "T", file.replace("\n", end)));
                assertTrue(said.contains(".csv', line " + line + ": it has more values than the header"), end.length() + ", " + said);
            }
        }
        String said = refused("no number", () -> p.load(null, "T", "ID,N\r1,1\r2,x\r"));
        assertTrue(said.contains(".csv', line 3: its column N"), said);
        // a line break inside a value ends a line where it is a line feed, and not where it is a carriage return alone
        Project texts = new Project(database(), "t::One", "[ T( ID: BigInt[1], NAME: String, N: BigInt ); ]");
        for (String within : List.of("\n", "\r", "\r\n")) {
            for (String end : List.of("\n", "\r\n", "\r")) {
                String top = "ID,NAME,N\n1,\"p|q \"\"r\"\"\",1\n".replace("\n", end).replace("|", within);
                String at = ".csv', line " + (within.contains("\n") ? 4 : 3) + ": ";
                String width = refused("a short row", () -> texts.load(null, "T", top + "3" + end));
                assertTrue(width.contains(at + "it has more values than the header"), width);
                String wrong = refused("no number", () -> texts.load(null, "T", top + "3,x,y" + end));
                assertTrue(wrong.contains(at + "its column N"), wrong);
            }
        }
    }

    /** Its reader finds no rows, without an error, in a file whose header has a line break of another kind than its lines end in:
     *  lite's reading of the header refuses it, where a file may be empty too. */
    @Test
    void aHeaderWhoseLineBreakIsOfAnotherKindIsRefused() throws Exception {
        Project p = new Project(database(), "t::One", "Snapshot<" + HEADED + "> writeMode=BatchMilestoned", "[ T( ID: BigInt[1], N: BigInt )"
                + " pk=[ ID ]; ]", "");
        p.load(null, "T", "ID,N\n1,1\n");
        List<String> kinds = List.of("\n", "\r\n", "\r");
        for (String end : kinds) {
            for (String within : kinds) {
                String file = "ID,N,\"a|b\"\n1,2,\"x\"\n".replace("\n", end).replace("|", within);
                if (end.equals(within)) {
                    p.load("breaks " + kinds.indexOf(end), "T", file);
                    assertEquals(List.of("1,2"), p.rows("SELECT id, n FROM t WHERE lake_out_id = 999999999"));
                    p.load("again " + kinds.indexOf(end), "T", "ID,N\n1,1\n");
                    continue;
                }
                String said = refused(file, () -> p.loadMaybeEmpty(null, "T", file));
                assertTrue(said.contains(".csv' has a line break in the name of a column, and its lines end in another kind"), said);
            }
        }
        assertEquals(List.of("1,1"), p.rows("SELECT id, n FROM t WHERE lake_out_id = 999999999"));
    }

    /** Its reader of Parquet files takes two columns whose names differ only in their case for one name, and gives the
     *  second another: a file whose column of the dataset's name comes second has not that column, to it. */
    @Test
    void aParquetColumnNamedInAnotherCaseBeforeItsDatasetsHidesIt() throws Exception {
        String said = refused("a name in another case, first", this::aColumnsNameInAnotherCaseBeforeIt);
        assertTrue(said.contains("the file 'other-case-before.parquet' has no column ID that holds a text, which the model"
                + " declares"), said);
    }

    /** Its reader of Parquet files gives the second of two columns of one name another name. So a file with a column of
     *  its dataset's name twice is asked of its own names, and refused by its name and the column's; and a dataset's
     *  column that is in the file only as the reader's name for another is one the file has not. */
    @Test
    void aParquetColumnsNameTwiceIsRefused() throws Exception {
        String said = refused("a name twice", () -> aColumnsNameTwice(database(), 0, "Parquet", "twice"));
        assertTrue(said.contains("the file 'twice.parquet' has two columns named N"), said);
        // the second of the two a structure's
        said = refused("a name twice", () -> aColumnsNameTwice(database(), 1, "Parquet", "twice-nested"));
        assertTrue(said.contains("the file 'twice-nested.parquet' has two columns named N"), said);
        said = refused("a name its reader gives", this::aColumnNamedAsAReaderNamesAnother);
        assertTrue(said.contains("the file 'renamed.parquet' has no column n_1: say that it may be missing"), said);
    }

    @Nested
    @Tag("milestoned")
    class BusinessDates extends HistoryBusinessDates {
        BusinessDates() {
            super(HistoryLoadsDuckDbTest.this);
        }
    }

    @Nested
    @Tag("made-up")
    class MadeUp extends HistoryMadeUp {
        MadeUp() {
            super(HistoryLoadsDuckDbTest.this, 40);
        }
    }

    @Nested
    @Tag("desk")
    class Desk extends HistoryDesk {
        Desk() {
            super(HistoryLoadsDuckDbTest.this, 8);
        }
    }

    /** {@inheritDoc} A text's column has no length here. */
    @Override
    boolean tellsALongerTextApart() {
        return false;
    }
}
