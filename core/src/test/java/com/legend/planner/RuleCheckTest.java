// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.NotImplementedException;
import org.junit.jupiter.api.Test;

/** A data quality rule as the query that answers it: the Pure of it, and what lite does not write yet, refused by name.
 *  What it answers is {@code integration.DataQualityRuleRunTest}'s, {@code integration.DataQualityClassRuleRunTest}'s and
 *  {@code integration.DataQualityComparisonRunTest}'s; where it runs, {@code server.CheckCommandTest}'s and the API's own
 *  cases'. */
class RuleCheckTest {

    private static final String MODEL = """
            ###Pure
            Class t::Trade [ positive: $this.qty > 0, small: t::small ] { id: Integer[1]; qty: Integer[0..1]; }
            function t::small(t: t::Trade[1]): Boolean[1] { $t.qty->toOne() < 100 }
            Class <<temporal.businesstemporal>> t::Position [ positive: $this.qty > 0 ] { qty: Integer[1]; }
            ###Relational
            Database t::DB
            (
              Table TRADE (ID INTEGER PRIMARY KEY, QTY INTEGER)
              Table SCAN (ID INTEGER PRIMARY KEY, PAGE VARBINARY(20))
              Table TALLY (ID INTEGER PRIMARY KEY, COUNT VARCHAR(20))
              Table BATCH (ID INTEGER PRIMARY KEY, DEFECT_COUNT INTEGER)
              Table SUMMED (ID INTEGER PRIMARY KEY, DIGEST VARCHAR(20))
              Table COUNTED (ID INTEGER PRIMARY KEY, rows_source INTEGER)
              Table SMALL (ID INTEGER PRIMARY KEY, qty INTEGER, count INTEGER, defect_count INTEGER)
            )
            ###Mapping
            Mapping t::M ( t::Trade: Relational { ~mainTable [t::DB] TRADE id: [t::DB] TRADE.ID, qty: [t::DB] TRADE.QTY } )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            Runtime t::Other { mappings: []; connections: [ t::DB: [ c: t::C ] ]; }
            ###DataQualityValidation
            DataQualityRelationValidation t::Rows
            {
              query: |#>{t::DB.TRADE}#->from(t::RT);
              validations: [
                { name: 'positive'; assertion: r|$r.QTY > 0; type: ROW_LEVEL; },
                { name: 'counted'; assertion: rel|$rel->rowsWithEmptyColumn(~QTY)->assertRelationEmpty(~[ID]); },
                { name: 'some'; assertion: rel|$rel->assertRelationNotEmpty(); }
              ];
            }
            DataQualityRelationValidation t::OfADay
            {
              query: {least: Integer[1]|#>{t::DB.TRADE}#->filter(r|$r.ID > $least)->from(t::RT)};
              validations: [ { name: 'positive'; assertion: r|$r.QTY > 0; type: ROW_LEVEL; } ];
            }
            DataQualityRelationValidation t::Pages
            {
              query: |#>{t::DB.SCAN}#->from(t::RT);
              validations: [ { name: 'paged'; assertion: r|$r.PAGE->isNotEmpty(); type: ROW_LEVEL; } ];
            }
            DataQualityRelationValidation t::Tallies
            {
              query: |#>{t::DB.TALLY}#->from(t::RT);
              validations: [
                { name: 'told'; assertion: r|$r.COUNT->isNotEmpty(); type: ROW_LEVEL; },
                { name: 'some'; assertion: rel|$rel->assertRelationNotEmpty(); }
              ];
            }
            DataQualityRelationValidation t::Totals
            {
              query: |#>{t::DB.TRADE}#->from(t::RT);
              validations: [
                { name: 'each'; assertion: rel|$rel->rowsWithNegativeValue(~QTY)->assertRelationEmpty(~[ID, QTY]); },
                { name: 'shares'; assertion: rel|$rel->extend(~HALF: r|$r.QTY->toOne() / 2)->select(~[ID, HALF])->rename(~HALF, ~QTY)
                    ->assertRelationEmpty(~[ID, QTY]); }
              ];
            }
            DataQualityRelationValidation t::Batches
            {
              query: |#>{t::DB.BATCH}#->from(t::RT);
              validations: [ { name: 'clean'; assertion: r|$r.DEFECT_COUNT == 0; type: ROW_LEVEL; } ];
            }
            DataQualityRelationValidation t::Smalls
            {
              query: |#>{t::DB.SMALL}#->select(~[ID, count])->from(t::RT);
              validations: [
                { name: 'some'; assertion: r|$r.count > 0; type: ROW_LEVEL; },
                { name: 'any'; assertion: rel|$rel->assertRelationNotEmpty(); }
              ];
            }
            DataQualityRelationValidation t::SmallBatches
            {
              query: |#>{t::DB.SMALL}#->from(t::RT);
              validations: [ { name: 'clean'; assertion: r|$r.defect_count == 0; type: ROW_LEVEL; } ];
            }
            DataQualityValidation t::Objects
            {
              context: fromMappingAndRuntime(t::M, t::RT);
              filter: t: t::Trade[1]|$t.id > 2;
              validationTree: $[ t::Trade<positive, small>{ id } ]$;
            }
            DataQualityValidation t::Positions
            {
              context: fromMappingAndRuntime(t::M, t::RT);
              validationTree: $[ t::Position<positive>{ qty } ]$;
            }
            DataQualityRelationComparison t::Copy
            {
              source: |#>{t::DB.TRADE}#->from(t::RT);
              target: |#>{t::DB.TRADE}#->filter(r|$r.ID > 0);
              keys: [ID];
              strategy: MD5Hash;
            }
            DataQualityRelationComparison t::Apart
            {
              source: |#>{t::DB.TRADE}#->from(t::RT);
              target: |#>{t::DB.TRADE}#->from(t::Other);
              keys: [ID];
              strategy: MD5Hash;
            }
            DataQualityRelationComparison t::Grouped
            {
              source: |#>{t::DB.TRADE}#->from(t::RT);
              target: |#>{t::DB.TRADE}#->from(t::RT);
              keys: [ID];
              strategy: MD5Hash { aggregatedHash: true; };
            }
            DataQualityRelationComparison t::Since
            {
              source: |#>{t::DB.TRADE}#->from(t::RT);
              target: {least: Integer[1]|#>{t::DB.TRADE}#->filter(r|$r.ID > $least)->from(t::RT)};
              keys: [ID];
              strategy: MD5Hash;
            }
            DataQualityRelationComparison t::Scans
            {
              source: |#>{t::DB.SCAN}#->from(t::RT);
              target: |#>{t::DB.SCAN}#->from(t::RT);
              keys: [ID];
              strategy: MD5Hash;
            }
            DataQualityRelationComparison t::Cases
            {
              source: |#>{t::DB.TRADE}#->from(t::RT);
              target: |#>{t::DB.SMALL}#->select(~[ID, qty])->from(t::RT);
              keys: [ID];
              strategy: MD5Hash;
            }
            DataQualityRelationComparison t::Counts
            {
              source: |#>{t::DB.COUNTED}#->from(t::RT);
              target: |#>{t::DB.COUNTED}#->from(t::RT);
              keys: [ID];
              strategy: MD5Hash;
            }
            DataQualityRelationComparison t::Sums
            {
              source: |#>{t::DB.SUMMED}#->from(t::RT);
              target: |#>{t::DB.SUMMED}#->from(t::RT);
              keys: [ID];
              strategy: MD5Hash;
            }
            """;

    private static RuleCheck asked(String rule, long rows) {
        return RuleCheck.of(Compiler.compileModel(MODEL), rule, rows, null);
    }

    @Test
    void aRulesCountsAreOneQuery() {
        assertEquals("""
                {|let rel = #>{t::DB.TRADE}#->from(t::RT); \
                $rel->filter(r|if($r.QTY->meta::pure::functions::boolean::greaterThan(0), |false, |true))\
                ->aggregate(~DEFECT_COUNT: x|1 : y|$y->size())->extend(~DQ_RULE_NAME: row|'positive')\
                ->select(~[DQ_RULE_NAME, DEFECT_COUNT])\
                ->concatenate($rel->rowsWithEmptyColumn(~QTY)->select(~[ID])\
                ->aggregate(~DEFECT_COUNT: x|1 : y|$y->size())->extend(~DQ_RULE_NAME: row|'counted')\
                ->select(~[DQ_RULE_NAME, DEFECT_COUNT]))\
                ->concatenate($rel->aggregate(~COUNT: x|1 : y|$y->size())->filter(row|$row.COUNT == 0)\
                ->aggregate(~DEFECT_COUNT: x|1 : y|$y->size())->extend(~DQ_RULE_NAME: row|'some')\
                ->select(~[DQ_RULE_NAME, DEFECT_COUNT]));}""", asked("t::Rows", 0).query());
    }

    /** Counted before they are cut, digested after; each validation's rows with every column any of them shows. */
    @Test
    void itsRowsAreOneQueryToo() {
        assertEquals("""
                {|let rel = #>{t::DB.TRADE}#->from(t::RT); \
                $rel->filter(r|if($r.QTY->meta::pure::functions::boolean::greaterThan(0), |false, |true))\
                ->extend(~DEFECT_COUNT: x|1 : y|$y->size())->limit(5)->extend(~DQ_RULE_NAME: row|'positive')\
                ->extend(~DQ_LOGICAL_DEFECT_ID: row|meta::pure::functions::hash::hash(\
                '~DQ_RULE_NAME~positive' + if($row.ID->isEmpty(), |'', |'~ID~' + $row.ID->toOne()->toString())\
                 + if($row.QTY->isEmpty(), |'', |'~QTY~' + $row.QTY->toOne()->toString()), MD5))\
                ->extend(~[COUNT: row|NONE])\
                ->select(~[COUNT, DEFECT_COUNT, DQ_LOGICAL_DEFECT_ID, DQ_RULE_NAME, ID, QTY])\
                ->concatenate($rel->rowsWithEmptyColumn(~QTY)->select(~[ID])\
                ->extend(~DEFECT_COUNT: x|1 : y|$y->size())->limit(5)->extend(~DQ_RULE_NAME: row|'counted')\
                ->extend(~DQ_LOGICAL_DEFECT_ID: row|meta::pure::functions::hash::hash(\
                '~DQ_RULE_NAME~counted' + if($row.ID->isEmpty(), |'', |'~ID~' + $row.ID->toOne()->toString()), MD5))\
                ->extend(~[COUNT: row|NONE, QTY: row|NONE])\
                ->select(~[COUNT, DEFECT_COUNT, DQ_LOGICAL_DEFECT_ID, DQ_RULE_NAME, ID, QTY]))\
                ->concatenate($rel->aggregate(~COUNT: x|1 : y|$y->size())->filter(row|$row.COUNT == 0)\
                ->extend(~DEFECT_COUNT: x|1 : y|$y->size())->limit(5)->extend(~DQ_RULE_NAME: row|'some')\
                ->extend(~DQ_LOGICAL_DEFECT_ID: row|meta::pure::functions::hash::hash(\
                if($row.COUNT->isEmpty(), |'', |'~COUNT~' + $row.COUNT->toOne()->toString()) + '~DQ_RULE_NAME~some', MD5))\
                ->extend(~[ID: row|NONE, QTY: row|NONE])\
                ->select(~[COUNT, DEFECT_COUNT, DQ_LOGICAL_DEFECT_ID, DQ_RULE_NAME, ID, QTY]));}"""
                .replace(", MD5)", ", meta::pure::functions::hash::HashType.MD5)")
                .replace("NONE", "[]->cast(@meta::pure::metamodel::type::Integer)")
                .replaceAll("~([A-Z_]+)~", "\\\\u001E\\\\u001F\\\\u001D$1\\\\u001E\\\\u001F\\\\u001D"),
                asked("t::Rows", 5).query());
    }

    /** A rule on a class is two: its objects, with what its constraints read of them, and its counts. */
    @Test
    void aRuleOnAClassIsItsObjectsAndItsCounts() {
        String all = "t::Trade.all()->filter(t: t::Trade[1]|$t.id->meta::pure::functions::boolean::greaterThan(2))";
        String positive = "if($this.qty->meta::pure::functions::boolean::greaterThan(0), |false, |true)";
        String small = "if(t::small($this), |false, |true)";
        RuleCheck shown = asked("t::Objects", 5);
        assertEquals("{|" + all + "->filter(this|" + positive + " || " + small + ")->take(5)"
                + "->graphFetchChecked(#{t::Trade{id,qty}}#)->serialize(#{t::Trade{id,qty}}#)->from(t::M, t::RT)}", shown.query());
        String counted = "->project(~[BROKEN: this|1])->aggregate(~DEFECT_COUNT: x|1 : y|$y->size())->extend(~DQ_RULE_NAME: row|'";
        String counts = "{|" + all + "->filter(this|" + positive + ")" + counted + "positive')->select(~[DQ_RULE_NAME, DEFECT_COUNT])"
                + "->concatenate(" + all + "->filter(this|" + small + ")" + counted + "small')"
                + "->select(~[DQ_RULE_NAME, DEFECT_COUNT]))->from(t::M, t::RT)}";
        assertEquals(counts, shown.counts());
        assertEquals(new RuleCheck(counts, java.util.List.of("positive", "small"), null, "t::RT"), asked("t::Objects", 0));
    }

    /** Nothing is joined: the rows of both sides are counted by their key and their digest, and of one key a row that is on
     *  one side only is one break with one that is on the other's. The place one side names is both sides'. */
    @Test
    void aComparisonIsOneQuery() {
        String half = "->project(~[ID: x|$x.ID, QTY: x|$x.QTY])->extend(~DQ_BY: row|meta::pure::functions::hash::hash("
                + "if($row.ID->isEmpty(), |'', |'^ID^' + $row.ID->toOne()->toString()) + if($row.QTY->isEmpty(), |'', |'^QTY^'"
                + " + $row.QTY->toOne()->toString()), meta::pure::functions::hash::HashType.MD5))->extend(~[";
        String rest = "])->select(~[ID, DQ_BY, ROWS_SOURCE, ROWS_TARGET])";
        String totals = "ROWS_SOURCE: x|$x.ROWS_SOURCE : y|$y->sum(), ROWS_TARGET: x|$x.ROWS_TARGET : y|$y->sum()])";
        assertEquals(new RuleCheck("{|#>{t::DB.TRADE}#->from(t::RT)" + (half + "ROWS_SOURCE: row|1, ROWS_TARGET: row|0" + rest
                + "->concatenate(#>{t::DB.TRADE}#->filter(r|$r.ID->meta::pure::functions::boolean::greaterThan(0))" + half
                + "ROWS_SOURCE: row|0, ROWS_TARGET: row|1" + rest).replace("^", "\\u001E\\u001F\\u001D") + ")->groupBy(~[ID, DQ_BY], ~["
                + totals + "->filter(row|$row.ROWS_SOURCE != $row.ROWS_TARGET)"
                + "->extend(~DQ_ON: row|if($row.ROWS_SOURCE == 0, |2, |if($row.ROWS_TARGET == 0, |1, |0)))"
                + "->extend(over(~[ID, DQ_ON], [~DQ_BY->ascending()]), ~DQ_NTH: {p,w,r|$p->rowNumber($r)})"
                + "->extend(~DQ_ALONE: row|min($row.DQ_ON, 1))->groupBy(~[ID, DQ_ALONE, DQ_NTH], ~[" + totals
                + "->aggregate(~DEFECT_COUNT: x|1 : y|$y->size())->extend(~DQ_RULE_NAME: row|'Copy')->select(~[DQ_RULE_NAME,"
                + " DEFECT_COUNT])}", java.util.List.of("Copy"), null, "t::RT"), asked("t::Copy", 0));
    }

    @Test
    void whatIsNotWrittenYetIsRefusedByName() {
        for (String[] refused : new String[][] {{"t::OfADay", "takes parameters"}, {"t::Pages", "the column 'PAGE' is Binary"},
                {"t::Positions", "whose objects are asked for at a date"}, {"t::Apart", "run on 't::RT' and on 't::Other'"},
                {"t::Grouped", "digests a group of rows as one (aggregatedHash)"}, {"t::Since", "takes parameters"},
                {"t::Scans", "the column 'PAGE' is Binary"}, {"t::Sums", "has two columns 'DIGEST_SOURCE'"},
                {"t::Counts", "has the columns 'rows_source' and 'ROWS_SOURCE', one name to a database that takes no notice of"},
                {"t::Cases", "has the columns 'QTY' and 'qty'"}, {"t::Smalls", "has the columns 'count' and 'COUNT'"},
                {"t::SmallBatches", "shows a column 'defect_count', and its answer has one of that name"},
                {"t::Tallies", "show a column 'COUNT', one of String and one of Integer"},
                {"t::Totals", "show a column 'QTY', one of Integer and one of Float"},
                {"t::Batches", "shows a column 'DEFECT_COUNT', and its answer has one of that name"}}) {
            String why = assertThrows(NotImplementedException.class, () -> asked(refused[0], 5), refused[0]).getMessage();
            assertTrue(why.contains(refused[1]), why);
        }
        // where no row is shown nothing digests a Binary value, and no two columns meet
        assertEquals(java.util.List.of("paged"), asked("t::Pages", 0).rules());
        for (String counted : new String[] {"t::Tallies", "t::Totals", "t::Batches"}) {
            Compiler.query(Compiler.compileModel(MODEL), asked(counted, 0).query()).plan("t::RT");
        }
    }
}
