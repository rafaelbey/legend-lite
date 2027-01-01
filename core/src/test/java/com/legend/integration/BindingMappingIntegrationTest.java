// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A property of a class read out of one column through a JSON {@code Binding}. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class BindingMappingIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Enum b::Side { BUY, SELL }
            Class b::Deal { id: Integer[1]; body: b::Body[0..1]; note: b::Note[0..1]; }
            Class b::Base { ref: String[0..1]; }
            Class b::Body extends b::Base
            {
              qty: Integer[0..1]; px: Float[0..1]; live: Boolean[0..1]; must: String[1]; side: b::Side[0..1];
              dates: b::Dates[0..1]; tags: String[*]; legs: b::Leg[*]; parent: b::Body[0..1];
              refUpper() { $this.ref->toOne()->toUpper() }: String[1];
            }
            Class b::Dates { trade: StrictDate[0..1]; stamp: DateTime[0..1]; }
            Class b::Leg { hop: String[0..1]; }
            Class b::Note { text: String[0..1]; }
            Class b::Book { id: Integer[1]; deals: b::Deal[*]; first: b::Body[0..1]; }

            ###ExternalFormat
            Binding b::Json { contentType: 'application/json'; modelIncludes: [ b ]; }
            Binding b::Xml { contentType: 'application/xml'; modelIncludes: [ b ]; }

            ###Relational
            Database b::DB
            (
              Table DEAL (ID INTEGER PRIMARY KEY, BOOK INTEGER, DOC SEMISTRUCTURED, NOTE VARCHAR(200))
              Table BOOK (ID INTEGER PRIMARY KEY)
              Join BookDeal(BOOK.ID = DEAL.BOOK)
            )

            ###Mapping
            Mapping b::M
            (
              *b::Deal: Relational
              {
                ~mainTable [b::DB] DEAL
                id: [b::DB] DEAL.ID,
                body: Binding b::Json : [b::DB] DEAL.DOC,
                note: Binding b::Json : [b::DB] DEAL.NOTE
              }
              *b::Book: Relational
              {
                ~mainTable [b::DB] BOOK
                id: [b::DB] BOOK.ID,
                deals: [b::DB] @BookDeal,
                first: Binding b::Json : [b::DB] @BookDeal | DEAL.DOC
              }
            )

            ###Connection
            RelationalDatabaseConnection b::Conn { store: b::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime b::RT { mappings: [ b::M ]; connections: [ b::DB: [ c: b::Conn ] ]; }
            """;

    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "DEAL", List.of(
                    java.util.Arrays.asList("1", "1", """
                            {"ref": "A-1", "qty": 7, "px": 1.5, "live": true, "must": "x", "side": "BUY",
                             "dates": {"trade": "2024-06-03", "stamp": "2024-06-03T09:30:15"}, "tags": ["p", "q"],
                             "legs": [{"hop": "H1"}, {"hop": "H2"}]}""", "{\"text\": \"hello\"}"),
                    java.util.Arrays.asList("2", "1", "{\"ref\": null, \"qty\": 0, \"live\": false, \"dates\": {}}", "{}"),
                    java.util.Arrays.asList("3", "2", null, null)),
            "BOOK", List.of(List.of("1"), List.of("2"), List.of("3")));

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture s = Fixture.on(connection)) {
            s.seed(com.legend.Compiler.parseModel(MODEL).elements(), ROWS);
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    private List<List<Object>> rows(String model, String query) {
        return Lean.run(model, query, "b::RT", connection).rows();
    }

    private String answer(String query) {
        return rows(MODEL, query).toString();
    }

    private String refusal(String model, String query) {
        return String.valueOf(assertThrows(RuntimeException.class, () -> rows(model, query), query).getMessage());
    }

    @Test
    @DisplayName("reads a document's keys, a nested object's too, and nothing where the document or the key is absent")
    void readsTheDocumentsKeys() {
        assertEquals("[[1, 7, 1.5, true, x], [2, 0, null, false, null], [3, null, null, null, null]]", answer(
                "b::Deal.all()->sortBy(d|$d.id)->project([d|$d.id, d|$d.body.qty, d|$d.body.px, d|$d.body.live,"
                        + " d|$d.body.must], ['id', 'qty', 'px', 'live', 'must'])"));
        assertEquals("[[1, 2024-06-03, hello], [2, null, null], [3, null, null]]", answer(
                "b::Deal.all()->sortBy(d|$d.id)->project([d|$d.id, d|$d.body.dates.trade, d|$d.note.text],"
                        + " ['id', 'trade', 'text'])"));
    }

    @Test
    @DisplayName("reads an inherited key, a key's JSON null as absent, and a derived property over them")
    void readsAnInheritedKey() {
        assertEquals("[[1, A-1, A-1, false], [2, null, null, true], [3, null, null, true]]", answer(
                "b::Deal.all()->sortBy(d|$d.id)->project([d|$d.id, d|$d.body.ref, d|$d.body.refUpper,"
                        + " d|$d.body.ref->isEmpty()], ['id', 'ref', 'upper', 'none'])"));
    }

    @Test
    @DisplayName("filters, groups and joins on what the document holds")
    void filtersOnTheDocument() {
        assertEquals("[[1]]", answer(
                "b::Deal.all()->filter(d|$d.body.dates.trade == %2024-06-03)->project([d|$d.id], ['id'])"));
        assertEquals("[[2], [3]]", answer(
                "b::Deal.all()->filter(d|!($d.body.qty == 7))->sortBy(d|$d.id)->project([d|$d.id], ['id'])"));
        assertEquals("[[1]]", answer(
                "b::Book.all()->filter(k|$k.deals->exists(d|$d.body.qty == 7))->project([k|$k.id], ['id'])"));
        assertEquals("[[1, 1, 7], [1, 2, 0], [2, 3, null], [3, null, null]]", answer(
                "b::Book.all()->project([k|$k.id, k|$k.deals.id, k|$k.deals.body.qty], ['book', 'deal', 'qty'])"
                        + "->sort([asc('book'), asc('deal')])"));
        assertEquals("[[1, 0], [1, 7], [2, null], [3, null]]", answer(
                "b::Book.all()->project([k|$k.id, k|$k.first.qty], ['book', 'qty'])->sort([asc('book'), asc('qty')])"));
    }

    @Test
    @DisplayName("a relation function's column is read as a table's is")
    void readsARelationFunctionsColumn() {
        String model = MODEL.replace("###Mapping\n", "###Pure\nfunction b::deals():"
                        + " meta::pure::metamodel::relation::Relation<Any>[1] { #>{b::DB.DEAL}# }\n\n###Mapping\n")
                .replace("""
                          *b::Deal: Relational
                          {
                            ~mainTable [b::DB] DEAL
                            id: [b::DB] DEAL.ID,
                            body: Binding b::Json : [b::DB] DEAL.DOC,
                            note: Binding b::Json : [b::DB] DEAL.NOTE
                          }
                        """, """
                          *b::Deal: Relation
                          {
                            ~func b::deals():Relation<Any>[1]
                            id: ID,
                            body: Binding b::Json : DOC,
                            note: Binding b::Json : NOTE
                          }
                        """).replace("deals: [b::DB] @BookDeal,\n", "");
        assertTrue(model.contains("~func b::deals()"));
        assertEquals("[[1, 7, 2024-06-03, hello], [2, 0, null, null], [3, null, null, null]]", rows(model,
                "b::Deal.all()->sortBy(d|$d.id)->project([d|$d.id, d|$d.body.qty, d|$d.body.dates.trade,"
                        + " d|$d.note.text], ['id', 'qty', 'trade', 'text'])").toString());
    }

    @Test
    @DisplayName("a set that removes duplicates removes them by the document's column")
    void readsUnderADistinct() {
        String model = MODEL.replace("~mainTable [b::DB] DEAL\n", "~distinct\n    ~mainTable [b::DB] DEAL\n");
        assertTrue(model.contains("~distinct"));
        assertEquals("[[1, 7], [2, 0], [3, null]]", rows(model, "b::Deal.all()->project([d|$d.id, d|$d.body.qty],"
                + " ['id', 'qty'])->sort(asc('id'))").toString());
    }

    @Test
    @DisplayName("whether a document's object is there is asked of the document, not answered as an embedded one's")
    void asksWhetherItIsThere() {
        // of the three deals: a document with dates, one with an empty object for them, and none
        assertEquals("[[1, false, false], [2, false, false], [3, true, true]]", answer("b::Deal.all()->project([d|$d.id,"
                + " d|$d.body.dates->isEmpty(), d|$d.body->isEmpty()], ['id', 'none', 'nobody'])->sort(asc('id'))"));
        assertEquals("[[3]]", answer("b::Deal.all()->filter(d|$d.body.dates->isEmpty())->project([d|$d.id], ['id'])"));
        assertEquals("[]", answer("b::Deal.all()->filter(d|$d.body->exists(b|$b.qty->isEmpty()))"
                + "->project([d|$d.id], ['id'])"));
    }

    @Test
    @DisplayName("whether it is there is refused behind another class's objects, and so is a fetch of it")
    void refusesWhetherItIsThereBehindObjects() {
        for (String query : List.of(
                "b::Book.all()->filter(k|$k.deals->exists(d|$d.body.dates->isEmpty()))->project([k|$k.id], ['id'])",
                "b::Deal.all()->graphFetch(#{b::Deal{id, body{qty}}}#)->serialize(#{b::Deal{id, body{qty}}}#)",
                "b::Book.all()->graphFetch(#{b::Book{id, deals{body{qty}}}}#)"
                        + "->serialize(#{b::Book{id, deals{body{qty}}}}#)")) {
            assertTrue(refusal(MODEL, query).contains("is read through a Binding"), query);
        }
    }

    @Test
    @DisplayName("what the set's own object leaves out is read of the document: an enumeration, a class inside itself")
    void readsWhatItsOwnObjectLeavesOut() {
        assertEquals("[[1, BUY, null], [2, null, null], [3, null, null]]", answer("b::Deal.all()->project([d|$d.id,"
                + " d|$d.body.side, d|$d.body.parent.ref], ['id', 'side', 'ref'])->sort(asc('id'))"));
    }

    @Test
    @DisplayName("a list of a document's values, and one of its objects, has a row for each")
    void readsItsLists() {
        assertEquals("[[1, p], [1, q], [2, null], [3, null]]", answer("b::Deal.all()->project([d|$d.id, d|$d.body.tags],"
                + " ['id', 'v'])->sort([asc('id'), asc('v')])"));
        assertEquals("[[1, H1], [1, H2], [2, null], [3, null]]", answer("b::Deal.all()->project([d|$d.id,"
                + " d|$d.body.legs.hop], ['id', 'v'])->sort([asc('id'), asc('v')])"));
    }

    @Test
    @DisplayName("a format but JSON is refused")
    void refusesAFormatButJson() {
        assertTrue(refusal(MODEL.replace("note: Binding b::Json", "note: Binding b::Xml"),
                "b::Deal.all()->project([d|$d.note.text], ['v'])").contains("'note' of class 'b::Deal' is not mapped"));
    }

    @Test
    @DisplayName("a union's sets are read through their Bindings, and whether the object is there is refused")
    void readsUnderAUnion() {
        String union = MODEL.replace("  *b::Deal: Relational\n", "  *b::Deal[u]: Operation {"
                + " meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(d1, d2) }\n"
                + "  b::Deal[d2]: Relational { ~mainTable [b::DB] DEAL id: [b::DB] DEAL.ID,"
                + " body: Binding b::Json : [b::DB] DEAL.DOC }\n  b::Deal[d1]: Relational\n");
        assertEquals("[[1, 7, 2024-06-03], [1, 7, 2024-06-03], [2, 0, null], [2, 0, null], [3, null, null],"
                + " [3, null, null]]", rows(union, "b::Deal.all()->project([d|$d.id, d|$d.body.qty,"
                        + " d|$d.body.dates.trade], ['id', 'qty', 'trade'])->sort(asc('id'))").toString());
        for (String query : List.of(
                "b::Deal.all()->filter(d|$d.body.dates->isEmpty())->project([d|$d.id], ['id'])",
                "b::Deal.all()->filter(d|$d.body->exists(b|$b.qty->isEmpty()))->project([d|$d.id], ['id'])",
                "b::Deal.all()->graphFetch(#{b::Deal{id, body{qty}}}#)->serialize(#{b::Deal{id, body{qty}}}#)")) {
            assertTrue(refusal(union, query).contains("is read through a Binding"), query);
        }
    }

    @Test
    @DisplayName("a model-to-model property reads a key of its source's document")
    void readsFromAModelToModelMapping() {
        String model = MODEL.replace("###Mapping\n", "###Pure\nClass b::Flat { id: Integer[1]; qty: Integer[0..1]; }\n\n"
                + "###Mapping\n").replace("  *b::Book: Relational\n",
                "  *b::Flat: Pure { ~src b::Deal id: $src.id, qty: $src.body.qty }\n  *b::Book: Relational\n");
        assertEquals("[[1, 7], [2, 0], [3, null]]", rows(model,
                "b::Flat.all()->project([f|$f.id, f|$f.qty], ['id', 'qty'])->sort(asc('id'))").toString());
    }

    private static String composed(String line) {
        return MODEL.replace("###Mapping\n", "###Pure\nClass b::Flat { id: Integer[1]; e: Boolean[0..1];"
                + " qty: Integer[0..1]; }\n\n###Mapping\n").replace("  *b::Book: Relational\n",
                "  *b::Flat: Pure { ~src b::Deal " + line + " qty: $src.body.qty }\n  *b::Book: Relational\n");
    }

    @Test
    @DisplayName("a model-to-model line asks whether the document's object is there, or one that it holds")
    void asksWhetherItIsThereInAModelToModelMapping() {
        // of the three deals: a document with dates, one with an empty object for them, and none
        Map<String, List<Boolean>> asked = new java.util.LinkedHashMap<>();
        asked.put("$src.body->isEmpty()", List.of(false, false, true));
        asked.put("$src.note->isEmpty()", List.of(false, false, true));
        asked.put("$src.body.dates->isEmpty()", List.of(false, false, true));
        asked.put("$src.body.dates->isNotEmpty()", List.of(true, true, false));
        asked.put("$src.body.dates->size() == 0", List.of(false, false, true));
        asked.put("$src.body->toOne().dates->isEmpty()", List.of(false, false, true));
        asked.put("if($src.body.dates->isEmpty(), |true, |false)", List.of(false, false, true));
        asked.put("$src.body->exists(b|$b.qty->isEmpty())", List.of(false, false, false));
        asked.forEach((ask, said) -> {
            String line = composed("id: $src.id, e: " + ask + ",");
            List<String> cells = new java.util.ArrayList<>();
            List<String> kept = new java.util.ArrayList<>();
            List<String> fetched = new java.util.ArrayList<>();
            for (int deal = 1; deal <= 3; deal++) {
                cells.add("[" + deal + ", " + said.get(deal - 1) + "]");
                fetched.add("[{\"id\":" + deal + ",\"e\":" + said.get(deal - 1) + "}]");
                if (said.get(deal - 1)) {
                    kept.add("[" + deal + "]");
                }
            }
            assertEquals(cells.toString(), rows(line,
                    "b::Flat.all()->project([f|$f.id, f|$f.e], ['id', 'e'])->sort(asc('id'))").toString(), ask);
            assertEquals(kept.toString(), rows(line, "b::Flat.all()->filter(f|$f.e->toOne())->project([f|$f.id], ['id'])"
                    + "->sort(asc('id'))").toString(), ask);
            assertEquals(fetched, rows(line, "b::Flat.all()->graphFetch(#{b::Flat{id, e}}#)->serialize(#{b::Flat{id, e}}#)")
                    .stream().map(Object::toString).sorted().toList(), ask);
            assertEquals("[[1, 7], [2, 0], [3, null]]", rows(line,
                    "b::Flat.all()->project([f|$f.id, f|$f.qty], ['id', 'qty'])->sort(asc('id'))").toString(), ask);
        });
        for (String filter : List.of("$src.body->isEmpty()", "$src.body.dates->isEmpty()")) {
            assertEquals("[[3]]", rows(composed("~filter " + filter + " id: $src.id,"),
                    "b::Flat.all()->project([f|$f.id], ['id'])").toString(), filter);
        }
        // a key of it is asked as any value is
        assertEquals("[[1, false], [2, false], [3, true]]", rows(composed("id: $src.id, e: $src.body.qty->isEmpty(),"),
                "b::Flat.all()->project([f|$f.id, f|$f.e], ['id', 'e'])->sort(asc('id'))").toString());
        assertEquals("[[2]]", rows(composed("~filter $src.body.qty == 0 id: $src.id,"),
                "b::Flat.all()->project([f|$f.id], ['id'])").toString());
    }

    @Test
    @DisplayName("a property a subclass declares again is the subclass's: a to-many one is a list, not read as its base's")
    void aPropertyDeclaredAgainIsTheSubclasss() {
        String model = MODEL.replace("Class b::Base { ref: String[0..1]; }",
                "Class b::Base { ref: String[0..1]; tags: String[0..1]; }");
        assertEquals("[[1, p], [1, q], [2, null], [3, null]]", rows(model, "b::Deal.all()->project([d|$d.id,"
                + " d|$d.body.tags], ['id', 'v'])->sort([asc('id'), asc('v')])").toString());
    }
}
