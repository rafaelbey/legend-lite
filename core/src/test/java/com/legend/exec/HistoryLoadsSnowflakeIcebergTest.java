// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** {@link HistoryLoadsSnowflakeTest}, every table a load keeps an Iceberg one. */
class HistoryLoadsSnowflakeIcebergTest extends HistoryLoadsSnowflakeTest {

    @Override
    String tables() {
        return " as Iceberg";
    }

    @Override
    boolean holdsATableToItsKey() {
        return true;
    }

    @Override
    boolean holdsATextToItsLength() {
        return false;
    }

    /** {@inheritDoc} A load's turns are taken in an ordinary one. */
    @Override
    List<String> kinds() {
        return List.of("TABLE", "ICEBERG TABLE");
    }

    /** {@inheritDoc} Iceberg counts a time's nanoseconds from 1970 in a whole number of 64 bits. */
    @Override
    String lastTime() {
        return "2262-04-11 23:47:16.854775807";
    }

    @Override
    String firstTime() {
        return "1677-09-21 00:12:43.145224193";
    }

    @Override
    String timesKept() {
        return "a time from " + firstTime() + " to " + lastTime();
    }

    @Override
    String ofEveryYear() {
        return "DateTime";
    }

    /** Every table a load keeps rows in is an Iceberg one, of the batches too. One that is there already as an ordinary
     *  table is refused by its name, and is left as it is. */
    @Test
    void aTableThereAlreadyThatIsNoIcebergOneIsRefused() throws Exception {
        Db database = database();
        new Project(database, "t::Two", "[ U( ID: BigInt ); ]").load(null, "U", "ID\n1\n");
        Project p = new Project(database, "t::One", "[ T( ID: BigInt, N: BigInt ) pk=[ ID ]; ]");
        p.change("CREATE TABLE t (id BIGINT, n BIGINT)");
        String said = refused("an ordinary table", () -> p.load(null, "T", "ID,N\n1,2\n"));
        assertTrue(said.contains("is there already and is no Iceberg table, and its deployment says 'as Iceberg'"), said);
        assertEquals(List.of("0"), p.rows("SELECT count(*) FROM t"));
        p.change("DROP TABLE t");
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", "ID,N\n1,2\n"));
        assertEquals(List.of("BATCH_METADATA,YES", "T,YES", "U,YES"), p.rows("SELECT table_name, is_iceberg FROM"
                + " INFORMATION_SCHEMA.TABLES WHERE table_schema = CURRENT_SCHEMA() AND table_name IN ('T', 'U',"
                + " 'BATCH_METADATA') ORDER BY 1"));
    }

    /** A {@code Timestamp} keeps nanoseconds and the years that a count of them reaches; a {@code DateTime} keeps
     *  microseconds and every year. What a column does not keep is refused, never cut. */
    @Test
    void aTimeItsColumnDoesNotKeepIsRefused() throws Exception {
        Project p = new Project(database(), "t::One", "[ T( ID: BigInt, AT: Timestamp, SEEN: DateTime ); ]");
        for (String row : List.of("1,2262-04-11 23:47:16.854775808,", "1,1677-09-21 00:12:43.145224192,", "1,9999-12-31,")) {
            String said = refused(row, () -> p.load(null, "T", "ID,AT,SEEN\n" + row + "\n"));
            assertTrue(said.contains("its column AT") && said.contains("2262-04-11 23:47:16.854775807"), said);
        }
        String finer = refused("a finer DateTime", () -> p.load(null, "T", "ID,AT,SEEN\n1,,2026-12-22 09:00:00.1234567\n"));
        assertTrue(finer.contains("its column SEEN") && finer.contains("at most six digits of a second"), finer);
        p.load(null, "T", "ID,AT,SEEN\n1,1677-09-21 00:12:43.145224193,0001-01-01\n2,2026-12-22 09:00:00.123456789,"
                + "9999-12-31 23:59:59.999999\n");
        assertEquals(List.of("1,1677-09-21 00:12:43.145224193,0001-01-01 00:00:00", "2,2026-12-22 09:00:00.123456789,"
                + "9999-12-31 23:59:59.999999"), p.rows("SELECT id, CAST(t.at AS VARCHAR), CAST(seen AS VARCHAR) FROM t ORDER BY id"));
    }

    /** A view's column keeps nanoseconds where it may hold a {@code Timestamp}'s time, and every year where such a time only
     *  chooses its value. One that may hold both is refused where a year is past the nanoseconds'. */
    @Test
    void aViewsTimeKeepsWhatTheOneItHoldsDoes() throws Exception {
        String next = "|#I{t::Feed.T}#->extend(over(~ID, ~AT->ascending()), ~[NEXT: {p,w,r|$p->lead($r).%s}])->extend(~[ENDS: "
                + "r|if($r.NEXT->isEmpty(), |%%9999-12-31T00:00:00, |$r.NEXT->toOne())])->select(~[ID, AT, ENDS])";
        Declared feed = new Declared("t::Feed", "Delta<" + HEADED + "> writeMode=AppendOnly",
                "[ T( ID: BigInt[1], AT: Timestamp[1], UNTIL: DateTime ) pk=[ ID, AT ]; ]");
        Project p = new Project(database(), List.of(feed, new Declared("t::Views", "", "[ V( " + next.formatted("UNTIL")
                + " ) pk=[ ID, AT ] writeMode=BatchMilestoned; ]"), new Declared("t::Mixed", "", "[ M( " + next.formatted("AT")
                + " ) pk=[ ID, AT ] writeMode=BatchMilestoned; ]")), "");
        p.loadOf("t::Feed", "T", "ID,AT,UNTIL\n1,2026-12-22 09:00:00.123456788,\n1,2026-12-22 09:00:00.123456789,2300-01-01\n");
        p.refresh("t::Views");
        assertEquals(List.of("1,2026-12-22 09:00:00.123456788,2300-01-01 00:00:00", "1,2026-12-22 09:00:00.123456789,9999-12-31 00:00:00"),
                p.rows("SELECT id, CAST(v.at AS VARCHAR), CAST(ends AS VARCHAR) FROM v ORDER BY 2"));
        String said = refused("both kinds in a column", () -> p.refresh("t::Mixed"));
        assertTrue(said.contains("the column ENDS") && said.contains("to " + lastTime()), said);
    }

    /** A business date is kept beside lite's own start and end, which name every year: with microseconds, so that a finer
     *  one is refused and never cut. */
    @Test
    void aBusinessDateFinerThanItsColumnIsRefused() throws Exception {
        Project p = new Project(database(), "t::One", "Delta<CSV> businessTemporalField=AS_OF"
                + " writeMode=BatchMilestonedBusinessTemporal", "[ T( ID: BigInt[1], AS_OF: Timestamp[1], N: BigInt ) pk=[ ID ]; ]", "");
        String said = refused("a finer business date", () -> p.load(null, "T", "1,2026-12-22 09:00:00.123456789,1\n"));
        assertTrue(said.contains("its column AS_OF") && said.contains("at most six digits of a second"), said);
        assertEquals(List.of("T,1,false,1,1,0,0"), p.load(null, "T", "1,2026-12-22 09:00:00.123456,1\n"));
        assertEquals(List.of("1,2026-12-22 09:00:00.123456"), p.rows("SELECT id, CAST(lake_from AS VARCHAR) FROM t"));
    }

    /** {@inheritDoc} A text's column has no length here. */
    @Override
    boolean tellsALongerTextApart() {
        return false;
    }
}
