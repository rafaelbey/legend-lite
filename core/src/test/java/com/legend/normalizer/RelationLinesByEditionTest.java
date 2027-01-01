// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A relation function's line is held to its property's multiplicity in every edition ({@code compiler.spec.RelationLines}), by the
 *  typing of its set's function. */
class RelationLinesByEditionTest {

    /** {@code BOOK} and {@code QTY} may hold none; the others may not. */
    private static final String MODEL = """
            Enum m::Side { BUY, SELL }
            Class m::Desk { name: String[1]; alias: String[0..1]; }
            Class m::Note { text: String[1]; }
            Class m::Trade { id: Integer[1]; book: String[0..1]; qty: Integer[0..1]; side: m::Side[1]; live: Boolean[1];
              desk: m::Desk[1]; note: m::Note[1]; tags: String[*]; }
            function m::trades(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{m::DB.TRADE}# }
            ###ExternalFormat
            Binding m::Json { contentType: 'application/json'; modelIncludes: [ m::Note ]; }
            Binding m::Flat { contentType: 'text/csv'; modelIncludes: [ m::Note ]; }
            ###Relational
            Database m::DB
            (
              Table TRADE (ID INTEGER PRIMARY KEY, BOOK VARCHAR(10), QTY INTEGER, SIDE VARCHAR(4) NOT NULL,
                DESK VARCHAR(10) NOT NULL, NOTE VARCHAR(200) NOT NULL)
            )
            ###Mapping
            Mapping m::M
            (
              m::Side: EnumerationMapping S { BUY: 'B', SELL: 'S' }
              *m::Trade[t]: Relation
              {
                ~func m::trades():Relation<Any>[1]
                id: ID,
                book: BOOK,
                qty: $src.QTY,
                side: EnumerationMapping S: SIDE,
                live: if($src.ID > 1, |'true', |'false'),
                desk ( name: DESK, alias: BOOK ),
                note: Binding m::Json: NOTE,
                tags: BOOK
              }
            )
            """;

    @Test
    void aLineOfEachKindThatFits() {
        assertEquals(List.of(), failures("id: ID", "id: ID"));
        assertEquals(List.of(), failures("m::Json: NOTE", "m::Flat: NOTE"));
    }

    @Test
    void aLineThatMayReadNoneForAPropertyThatTakesOne() {
        for (List<String> line : List.of(
                List.of("id: ID", "id: QTY", "id"),
                List.of("id: ID", "id: $src.QTY", "id"),
                List.of("side: EnumerationMapping S: SIDE", "side: EnumerationMapping S: BOOK", "side"),
                List.of("desk ( name: DESK", "desk ( name: BOOK", "name"),
                List.of("m::Json: NOTE", "m::Json: BOOK", "note"),
                List.of("m::Json: NOTE", "m::Flat: BOOK", "note"))) {
            assertEquals(List.of(refusal(line.get(2))), failures(line.get(0), line.get(1)), line.get(1));
        }
    }

    @Test
    void theFirstOfTheLinesIsTheRefusal() {
        assertEquals(List.of(refusal("name")), failures("desk ( name: DESK, alias: BOOK ),\n    note: Binding m::Json: NOTE",
                "desk ( name: BOOK, alias: BOOK ),\n    note: Binding m::Flat: BOOK"));
    }

    /** What does not type is its set's function's to refuse, and hides no other line's refusal. */
    @Test
    void aLineThatDoesNotTypeHidesNoOther() {
        List<String> said = failures("book: BOOK", "book: NOPE");
        assertEquals(1, said.size(), said.toString());
        List<String> both = failures("id: ID,\n    book: BOOK", "id: QTY,\n    book: NOPE");
        assertEquals(2, both.size(), both.toString());
        assertTrue(both.contains(refusal("id")), both.toString());
        // the one line nothing else reads
        List<String> unread = failures("m::Json: NOTE", "m::Flat: NOPE");
        assertEquals(1, unread.size(), unread.toString());
        assertTrue(unread.get(0).contains("NOPE"), unread.toString());
    }

    private static String refusal(String property) {
        return "Multiplicity Error: The property '" + property + "' has a multiplicity range of [1] when the given "
                + "expression has a multiplicity range of [0..1]";
    }

    /** What every edition says of the model with {@code line} written as {@code instead}. */
    private static List<String> failures(String line, String instead) {
        assertTrue(MODEL.contains(line), line);
        String model = MODEL.replace(line, instead);
        List<String> lite = failures(model, Edition.LITE);
        assertEquals(lite, failures(model, Edition.PURE), instead);
        assertEquals(lite, failures(model, Edition.ENGINE), instead);
        return lite;
    }

    private static List<String> failures(String model, Edition edition) {
        return Compiler.compileFailures(model, edition).stream().map(RuntimeException::getMessage).toList();
    }
}
