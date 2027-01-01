package com.legend.compiler.spec;

import java.io.PrintStream;

/**
 * RECORD (docs/records/mapping-compile-2026-12-25): Relation sets and lines read through a JSON Binding, good and
 * refused, and under classes whose superclass the model lacks; {@link Fingerprint} writes what a build answers of
 * each.
 */
final class RelationSetProbe {

    private RelationSetProbe() {
    }

    static final String PURE = """
            ###Pure
            Enum p::Kind { A, B }
            Class p::Addr ADDR_EXT { city: String[0..1]; zip: String[0..1]; }
            Class p::Body BODY_EXT { ref: String[0..1]; qty: Integer[0..1]; }
            Class p::Other { id: Integer[1]; label: String[0..1]; }
            Class p::Firm FIRM_EXT { id: Integer[1]; name: String[0..1]; kind: p::Kind[0..1]; addr: p::Addr[0..1]; body: p::Body[0..1]; other: p::Other[0..1]; }
            function p::firms(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{p::DB.FIRM}# }
            function p::others(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{p::DB.FIRM}# }
            function p::withArg(x: Integer[1]): meta::pure::metamodel::relation::Relation<Any>[1] { #>{p::DB.FIRM}# }

            ###ExternalFormat
            Binding p::Json { contentType: 'application/json'; modelIncludes: [ p ]; }
            Binding p::Xml { contentType: 'application/xml'; modelIncludes: [ p ]; }

            ###Relational
            Database p::DB ( Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), KIND VARCHAR(10), CITY VARCHAR(100), ZIP VARCHAR(10), DOC SEMISTRUCTURED, LABEL VARCHAR(10)) )

            ###Mapping
            Mapping p::M
            (
              p::Kind: EnumerationMapping KM { A: ['a'], B: ['b'] }
              FIRM_SET
              *p::Other[other]: Relation
              {
                ~func p::others():Relation<Any>[1]
                id: ID,
                label: LABEL
              }
            )
            """;

    static String relation(String func, String lines) {
        return "*p::Firm[firm]: Relation\n  {\n    ~func " + func + "\n    " + lines + "\n  }";
    }

    static String relational(String lines) {
        return "*p::Firm[firm]: Relational\n  {\n    ~mainTable [p::DB] FIRM\n    " + lines + "\n  }";
    }

    static void answers(PrintStream to) {
        String f = "p::firms():Relation<Any>[1]";
        String[][] sets = {
            {"good", relation(f, "id: ID, name: NAME, kind: EnumerationMapping KM: KIND, addr ( city: CITY, zip: ZIP ), body: Binding p::Json: DOC, other () Inline[other]")},
            {"plain", relation(f, "id: ID, name: NAME")},
            {"enum-unknown", relation(f, "id: ID, kind: EnumerationMapping NOPE: KIND")},
            {"inline-unknown", relation(f, "id: ID, other () Inline[nope]")},
            {"inline-self", relation(f, "id: ID, other () Inline[firm]")},
            {"embedded-unknown-property", relation(f, "id: ID, nope ( city: CITY )")},
            {"embedded-primitive", relation(f, "id: ID, name ( city: CITY )")},
            {"embedded-primitive-bound", relation(f, "id: ID, name ( x: Binding p::Json: DOC )")},
            {"embedded-bound", relation(f, "id: ID, addr ( city: Binding p::Json: DOC )")},
            {"binding-unknown", relation(f, "id: ID, body: Binding p::Nope: DOC")},
            {"binding-xml", relation(f, "id: ID, body: Binding p::Xml: DOC")},
            {"binding-primitive", relation(f, "id: ID, name: Binding p::Json: DOC")},
            {"binding-enum", relation(f, "id: ID, body: EnumerationMapping KM: Binding p::Json: DOC")},
            {"binding-enum-unknown", relation(f, "id: ID, body: EnumerationMapping NOPE: Binding p::Json: DOC")},
            {"property-unknown", relation(f, "id: ID, nope: NAME")},
            {"property-twice", relation(f, "id: ID, name: NAME, name: CITY")},
            {"local", relation(f, "id: ID, +loc: String[1]: NAME")},
            {"column-unknown", relation(f, "id: ID, name: NOPE")},
            {"func-unknown", relation("p::nope():Relation<Any>[1]", "id: ID")},
            {"func-with-arg", relation("p::withArg(Integer[1]):Relation<Any>[1]", "id: ID")},
            {"func-bare", relation("p::firms", "id: ID, name: NAME")},
            {"rel-good", relational("id: [p::DB] FIRM.ID, name: [p::DB] FIRM.NAME, body: Binding p::Json : [p::DB] FIRM.DOC")},
            {"rel-binding-xml", relational("id: [p::DB] FIRM.ID, body: Binding p::Xml : [p::DB] FIRM.DOC")},
            {"rel-binding-primitive", relational("id: [p::DB] FIRM.ID, name: Binding p::Json : [p::DB] FIRM.DOC")},
            {"rel-embedded-bound", relational("id: [p::DB] FIRM.ID, addr ( city: Binding p::Json : [p::DB] FIRM.DOC )")},
            {"rel-binding-unknown", relational("id: [p::DB] FIRM.ID, body: Binding p::Nope : [p::DB] FIRM.DOC")},
        };
        String[][] classes = {
            {"", "", "", ""},
            {"firm-super-missing", " extends p::Missing", "", ""},
            {"body-super-missing", "", " extends p::Missing", ""},
            {"addr-super-missing", "", "", " extends p::Missing"},
            {"firm-and-body-super-missing", " extends p::MissingA", " extends p::MissingB", ""},
        };
        for (String[] cls : classes) {
            for (String[] set : sets) {
                if (!cls[0].isEmpty() && !(set[0].equals("good") || set[0].equals("plain") || set[0].equals("rel-good")
                        || set[0].equals("embedded-bound") || set[0].equals("binding-enum-unknown"))) {
                    continue;
                }
                String text = PURE.replace("FIRM_EXT", cls[1]).replace("BODY_EXT", cls[2]).replace("ADDR_EXT", cls[3])
                        .replace("FIRM_SET", set[1]);
                to.println("== " + set[0] + (cls[0].isEmpty() ? "" : " / " + cls[0]));
                Fingerprint.answer(text, to);
            }
        }
    }
}
