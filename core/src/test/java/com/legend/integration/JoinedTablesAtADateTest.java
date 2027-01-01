// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.Lean;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A value read from a table of its own is that table's at the date of the object it belongs to. Every such value here
 * ends in the year it holds in, 20 or 21, and {@code %20} and {@code %21} stand for a date in each. The answers are
 * legend-engine 4.145.0's.
 */
class JoinedTablesAtADateTest extends AbstractDatabaseTest {

    private static final String MODEL = """
            ###Pure
            Class t::Maker { name: String[1]; aliases: String[*]; towns: t::Town[*]; }
            Class t::Town { name: String[1]; marks: String[*]; }
            Class <<temporal.businesstemporal>> t::Prod { name: String[1]; tags: String[*]; kind: String[0..1]; box: t::Box[0..1]; linked: t::Box[0..1]; emb: t::Emb[0..1]; und: t::Und[0..1];
              partsAt(on: StrictDate[1]) { $this.parts($on) }: t::Part[*]; }
            Class <<temporal.businesstemporal>> t::Part { name: String[1]; labels: String[*]; kind: String[0..1]; }
            Class <<temporal.businesstemporal>> t::Box { name: String[1]; labels: String[*]; kind: String[0..1]; }
            Class <<temporal.businesstemporal>> t::Emb { kind: String[0..1]; labels: String[*]; sub: t::Sub[0..1]; }
            Class <<temporal.businesstemporal>> t::Sub { kind: String[0..1]; }
            Class t::Und { kind: String[0..1]; labels: String[*]; }
            Association t::MakerProd { maker: t::Maker[0..1]; prods: t::Prod[*]; }
            Association t::ProdPart { whole: t::Prod[0..1]; parts: t::Part[*]; }
            Class <<temporal.businesstemporal>> t::TProd { name: String[1]; tags: String[*]; pieces: t::TPart[*]; }
            Class <<temporal.businesstemporal>> t::TPart { name: String[1]; labels: String[*]; kind: String[0..1]; }
            ###Relational
            Database t::DB
            (
              Table MAKER (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))
              Table TOWN (ID INTEGER PRIMARY KEY, MAKER INTEGER, NAME VARCHAR(20))
              Table PROD (milestoning(business(BUS_FROM=FROM_Z, BUS_THRU=THRU_Z)) ID INTEGER, MAKER INTEGER, BOX INTEGER, NAME VARCHAR(20), FROM_Z DATE, THRU_Z DATE)
              Table PART (milestoning(business(BUS_FROM=FROM_Z, BUS_THRU=THRU_Z)) ID INTEGER, PROD INTEGER, NAME VARCHAR(20), FROM_Z DATE, THRU_Z DATE)
              Table BOX (milestoning(business(BUS_FROM=FROM_Z, BUS_THRU=THRU_Z)) ID INTEGER, NAME VARCHAR(20), FROM_Z DATE, THRU_Z DATE)
              Table LINK (milestoning(business(BUS_FROM=FROM_Z, BUS_THRU=THRU_Z)) PROD INTEGER, BOX INTEGER, FROM_Z DATE, THRU_Z DATE)
              Table TAG (milestoning(business(BUS_FROM=FROM_Z, BUS_THRU=THRU_Z)) OWNER INTEGER, WORD VARCHAR(20), FROM_Z DATE, THRU_Z DATE)
              Table KIND (milestoning(business(BUS_FROM=FROM_Z, BUS_THRU=THRU_Z)) OWNER INTEGER, WORD VARCHAR(20), FROM_Z DATE, THRU_Z DATE)
              Join MAKER_TOWN(MAKER.ID = TOWN.MAKER)
              Join MAKER_PROD(MAKER.ID = PROD.MAKER)
              Join PROD_PART(PROD.ID = PART.PROD)
              Join PROD_BOX(PROD.BOX = BOX.ID)
              Join PROD_LINK(PROD.ID = LINK.PROD)
              Join LINK_BOX(LINK.BOX = BOX.ID)
              Join MAKER_TAG(MAKER.ID = TAG.OWNER)
              Join TOWN_TAG(TOWN.ID = TAG.OWNER)
              Join PROD_TAG(PROD.ID = TAG.OWNER)
              Join PROD_KIND(PROD.ID = KIND.OWNER)
              Join PART_TAG(PART.ID = TAG.OWNER)
              Join PART_KIND(PART.ID = KIND.OWNER)
              Join BOX_TAG(BOX.ID = TAG.OWNER)
              Join BOX_KIND(BOX.ID = KIND.OWNER)
            )
            ###Mapping
            Mapping t::M
            (
              *t::Maker[m]: Relational { ~mainTable [t::DB]MAKER name: [t::DB]MAKER.NAME, aliases: [t::DB]@MAKER_TAG | [t::DB]TAG.WORD, towns[t]: [t::DB]@MAKER_TOWN }
              *t::Town[t]: Relational { ~mainTable [t::DB]TOWN name: [t::DB]TOWN.NAME, marks: [t::DB]@TOWN_TAG | [t::DB]TAG.WORD }
              *t::Prod[p]: Relational
              {
                ~mainTable [t::DB]PROD
                name: [t::DB]PROD.NAME,
                tags: [t::DB]@PROD_TAG | [t::DB]TAG.WORD,
                kind: [t::DB]@PROD_KIND | [t::DB]KIND.WORD,
                box[b]: [t::DB]@PROD_BOX,
                linked[b]: [t::DB]@PROD_LINK > [t::DB]@LINK_BOX,
                emb ( kind: [t::DB]@PROD_KIND | [t::DB]KIND.WORD, labels: [t::DB]@PROD_TAG | [t::DB]TAG.WORD, sub ( kind: [t::DB]@PROD_KIND | [t::DB]KIND.WORD ) ),
                und ( kind: [t::DB]@PROD_KIND | [t::DB]KIND.WORD, labels: [t::DB]@PROD_TAG | [t::DB]TAG.WORD )
              }
              *t::Part[a]: Relational { ~mainTable [t::DB]PART name: [t::DB]PART.NAME, labels: [t::DB]@PART_TAG | [t::DB]TAG.WORD, kind: [t::DB]@PART_KIND | [t::DB]KIND.WORD }
              *t::Box[b]: Relational { ~mainTable [t::DB]BOX name: [t::DB]BOX.NAME, labels: [t::DB]@BOX_TAG | [t::DB]TAG.WORD, kind: [t::DB]@BOX_KIND | [t::DB]KIND.WORD }
              t::MakerProd: Relational { AssociationMapping ( maker[p, m]: [t::DB]@MAKER_PROD, prods[m, p]: [t::DB]@MAKER_PROD ) }
              t::ProdPart: Relational { AssociationMapping ( whole[a, p]: [t::DB]@PROD_PART, parts[p, a]: [t::DB]@PROD_PART ) }
              *t::TProd[tp]: Pure { ~src t::Prod name: $src.name, tags: $src.tags, pieces[ta]: $src.parts }
              *t::TPart[ta]: Pure { ~src t::Part name: $src.name, labels: $src.labels, kind: $src.kind }
            )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

    @BeforeEach
    void setUp() {
        connection = backend().openSession();
        try (Fixture f = Fixture.on(connection)) {
            f.seed(Compiler.parseModel(MODEL).elements(), Map.of(
                    "MAKER", List.of(List.of("5", "Mo")),
                    "TOWN", List.of(List.of("6", "5", "Oslo")),
                    "PROD", List.of(List.of("1", "5", "3", "prod", "2020-01-01", "9999-12-31")),
                    "PART", eachYear("2", "1", "part"),
                    "BOX", eachYear(eachYear("3", "box"), eachYear("4", "crate")),
                    "LINK", List.of(List.of("1", "3", "2020-01-01", "2021-01-01"),
                            List.of("1", "4", "2021-01-01", "9999-12-31")),
                    "TAG", eachYear(eachYear("1", "t"), eachYear("2", "l"), eachYear("3", "b"), eachYear("4", "c"),
                            eachYear("5", "a"), eachYear("6", "m")),
                    "KIND", eachYear(eachYear("1", "k"), eachYear("2", "p"), eachYear("3", "x"), eachYear("4", "y"))));
        }
    }

    /** A row of {@code cells} in each year, the last ending in the year. */
    private static List<List<String>> eachYear(String... cells) {
        List<List<String>> rows = new ArrayList<>();
        for (String[] year : new String[][] {{"20", "2020-01-01", "2021-01-01"}, {"21", "2021-01-01", "9999-12-31"}}) {
            List<String> row = new ArrayList<>(List.of(cells));
            row.set(cells.length - 1, cells[cells.length - 1] + year[0]);
            row.addAll(List.of(year[1], year[2]));
            rows.add(row);
        }
        return rows;
    }

    @SafeVarargs
    private static List<List<String>> eachYear(List<List<String>>... owners) {
        return java.util.Arrays.stream(owners).flatMap(List::stream).toList();
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    private Lean.Result run(String query) {
        return Lean.run(MODEL, query.replace("%20)", "%2020-06-01)").replace("%21)", "%2021-06-01)"), "t::RT",
                connection);
    }

    /** The rows of {@code from}, {@code columns} read of each. */
    private String rows(String from, String... columns) {
        List<String> named = new ArrayList<>();
        for (String column : columns) {
            named.add("c" + named.size() + ": x|$x." + column);
        }
        return run(from + "->project(~[" + String.join(", ", named) + "])").rows().toString();
    }

    /** The objects of {@code all}, {@code tree} read of each: a list in the order of its values. */
    private String fetched(String all, String tree) {
        String root = "#{" + all.substring(0, all.indexOf(".all(")) + "{" + tree + "}}#";
        return run("|" + all + "->graphFetch(" + root + ")->serialize(" + root + ")").jsonInAnyOrder()
                .replace("\"", "").replace("%2020-06-01", "%20").replace("%2021-06-01", "%21");
    }

    @Test
    @DisplayName("a fetched object's values are those at its date, the nearest one stated")
    void anObjectOfAFetch() {
        assertEquals("[{name:prod,kind:k20,tags:[t20]}]", fetched("t::Prod.all(%20)", "name,tags,kind"));
        assertEquals("[{prods(%20):[{kind:k20,tags:[t20],parts(%20):[{name:part20,kind:p20,labels:[l20]}]}]}]",
                fetched("t::Maker.all()", "prods(%20){tags,kind,parts{name,labels,kind}}"));
        assertEquals("[{prods(%20):[{tags:[t20],parts(%21):[{name:part21,kind:p21,labels:[l21]}]}]}]",
                fetched("t::Maker.all()", "prods(%20){tags,parts(%21){name,labels,kind}}"));
        assertEquals("[{name:prod,box(%21):{name:box21,kind:x21,labels:[b21]}}]",
                fetched("t::Prod.all(%20)", "name,box(%21){name,labels,kind}"));
    }

    @Test
    @DisplayName("an object without a date has every value of a list, and is one object")
    void anObjectWithoutADate() {
        assertEquals("[{name:Mo,aliases:[a20,a21]}]", fetched("t::Maker.all()", "name,aliases"));
        assertEquals("[{towns:[{name:Oslo,marks:[m20,m21]}]}]", fetched("t::Maker.all()", "towns{name,marks}"));
        assertEquals("[{prodsAllVersions:[{name:prod,tags:[t20,t21]}]}]",
                fetched("t::Maker.all()", "prodsAllVersions{name,tags}"));
        assertEquals("[{partsAt(%21):[{name:part21,labels:[l20,l21]}]}]",
                fetched("t::Prod.all(%20)", "partsAt(%21){name,labels}"));
    }

    @Test
    @DisplayName("a model-to-model object's values are those at its date")
    void aModelToModelObject() {
        assertEquals("[{name:prod,tags:[t20],pieces(%20):[{name:part20,kind:p20,labels:[l20]}]}]",
                fetched("t::TProd.all(%20)", "name,tags,pieces{name,labels,kind}"));
    }

    @Test
    @DisplayName("a value read through a property is that at the property's date, and is one value")
    void aValueOfARow() {
        assertEquals("[[k20]]", rows("t::Maker.all()", "prods(%20).kind"));
        assertEquals("[[1]]", rows("t::Maker.all()", "prods(%20).kind->count()"));
        assertEquals("[[l21]]", rows("t::Maker.all()", "prods(%20).parts(%21).labels"));
        assertEquals("[[p21]]", rows("t::Prod.all(%20)", "parts(%21).kind"));
    }

    @Test
    @DisplayName("one property read at two dates gives the values of each")
    void onePropertyAtTwoDates() {
        assertEquals("[[p20, p21]]", rows("t::Prod.all(%20)", "parts.kind", "parts(%21).kind"));
        assertEquals("[[x20, x21]]", rows("t::Maker.all()", "prods(%20).box.kind", "prods(%20).box(%21).kind"));
        assertEquals("[[box20, crate21]]", rows("t::Prod.all(%20)", "linked.name", "linked(%21).name"));
    }

    @Test
    @DisplayName("a table on the way to an object is read at the object's date")
    void anObjectThroughALinkTable() {
        assertEquals("[[crate21]]", rows("t::Prod.all(%20)", "linked(%21).name"));
        assertEquals("[{name:prod,linked(%21):{name:crate21,labels:[c21]}}]",
                fetched("t::Prod.all(%20)", "name,linked(%21){name,labels}"));
        assertEquals("[{prods(%21):[{linked(%21):{name:crate21,kind:y21}}]}]",
                fetched("t::Maker.all()", "prods(%21){linked{name,kind}}"));
    }

    @Test
    @DisplayName("an embedded object's values are those at its date, or its owner's where it has none")
    void anEmbeddedObject() {
        assertEquals("[[k21]]", rows("t::Prod.all(%20)", "emb(%21).kind"));
        assertEquals("[[k21]]", rows("t::Prod.all(%20)", "emb(%21).sub.kind"));
        assertEquals("[[k21]]", rows("t::Maker.all()", "prods(%20).emb(%21).kind"));
        assertEquals("[[k20]]", rows("t::Prod.all(%20)", "und.kind"));
        assertEquals("[[k20]]", rows("t::Maker.all()", "prods(%20).und.kind"));
        assertEquals("[{name:prod,emb(%21):{kind:k21,labels:[t21],sub(%21):{kind:k21}}}]",
                fetched("t::Prod.all(%20)", "name,emb(%21){kind,labels,sub{kind}}"));
        assertEquals("[{prods(%20):[{emb(%21):{kind:k21,labels:[t21]}}]}]",
                fetched("t::Maker.all()", "prods(%20){emb(%21){kind,labels}}"));
        assertEquals("[{name:prod,und:{kind:k20,labels:[t20,t21]}}]",
                fetched("t::Prod.all(%20)", "name,und{kind,labels}"));
    }

    @Test
    @DisplayName("a filter reads what a column does")
    void aFilter() {
        String prod = "t::Prod.all(%20)->filter(p|$p.";
        String maker = "t::Maker.all()->filter(m|$m.";
        for (String kept : List.of(prod + "parts(%21)->exists(x|$x.kind == 'p21'))",
                maker + "prods(%20)->exists(x|$x.kind == 'k20'))",
                prod + "linked(%21)->exists(b|$b.name == 'crate21'))", prod + "emb(%21).kind == 'k21')")) {
            assertEquals(1, run(kept + "->project(~[n: x|$x.name])").rowCount(), kept);
        }
        for (String none : List.of(prod + "parts(%21)->exists(x|$x.kind == 'p20'))",
                maker + "prods(%20)->exists(x|$x.kind == 'k21'))",
                prod + "linked(%21)->exists(b|$b.name == 'box21'))", prod + "emb(%21).kind == 'k20')")) {
            assertEquals(0, run(none + "->project(~[n: x|$x.name])").rowCount(), none);
        }
    }

    @Test
    @DisplayName("what one join would answer wrongly is refused")
    void refused() {
        assertTrue(assertThrows(NotImplementedException.class, () -> rows("t::Prod.all(%20)", "kind", "emb(%21).kind"))
                .getMessage().contains("'emb.kind' reads a table joined at one milestoning date"));
        assertTrue(assertThrows(NotImplementedException.class,
                () -> fetched("t::Prod.all(%20)", "name,linkedAllVersions{name}")).getMessage()
                .contains("navigation 'linked' to several versions"));
    }
}
