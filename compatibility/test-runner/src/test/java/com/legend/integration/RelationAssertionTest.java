// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.Compiler;
import com.legend.compat.ServiceTestRunner;
import com.legend.testing.LaneFloor;
import com.legend.testing.Own;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A {@code Relation #{ ... }#} assertion's rows are the answer's, in any order, each cell read by its column's type; a
 *  legacy TDS states no types, so {@code 007} is read as a number there and is no String's. The verdicts are
 *  legend-engine's. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class RelationAssertionTest {

    private static final String MODEL = """
            ###Pure
            Class ra::P { code: String[1]; qty: Integer[0..1]; price: Float[0..1]; flag: Boolean[0..1]; day: StrictDate[0..1]; note: String[0..1]; }
            function ra::rows(): meta::pure::metamodel::relation::Relation<(code:String, qty:Integer, price:Float, flag:Boolean, day:StrictDate, note:String)>[1]
            { ra::P.all()->project(~[code: p|$p.code, qty: p|$p.qty, price: p|$p.price, flag: p|$p.flag, day: p|$p.day, note: p|$p.note])->from(ra::M, ra::RT) }
            { s
              (
                ra::DB: ra::Rows;
                all | rows() => Relation #{ code, qty, price, flag, day, note
                  007, 3, 1.50, true, 2024-01-02, "a, b"
                  8, null, 2, false, null, null; }#;
                turned | rows() => Relation #{ flag, code, qty, price, day, note
                  false, 8, , 2.0, , 
                  true, 007, 3, 1.5, 2024-01-02, "a, b"; }#;
                float | rows() => Relation #{ code, qty, price, flag, day, note
                  007, 3.0, 1.5, true, 2024-01-02, "a, b"
                  8, null, 2, false, null, null; }#;
                fewer | rows() => Relation #{ code, qty, price, flag, day, note
                  007, 3, 1.5, true, 2024-01-02, "a, b"; }#;
                narrow | rows() => Relation #{ code
                  007
                  8; }#;
                between | rows() => Relation #{ code, qty, price, flag, day, note
                  007, 3, 1.5, true, 2024-01-02, "a, b"

                  8, null, 2, false, null, null; }#;
                first | rows() => Relation #{ code, qty, price, flag, day, note

                  007, 3, 1.5, true, 2024-01-02, "a, b"
                  8, null, 2, false, null, null; }#;
                closed | rows() => Relation #{ code, qty, price, flag, day, note
                  007, 3, 1.5, true, 2024-01-02, "a, b"
                  8, null, 2, false, null, null
                  ; }#;
                last | rows() => Relation #{ code, qty, price, flag, day, note
                  007, 3, 1.5, true, 2024-01-02, "a, b"
                  8, null, 2, false, null, null

                  ; }#;
                wrong | rows() => Relation #{ code, qty, price, flag, day, note
                  007, 4, 1.5, true, 2024-01-02, "a, b"
                  8, null, 2, false, null, null; }#;
              )
            }
            function ra::codes(): meta::pure::tds::TabularDataSet[1]
            { ra::P.all()->project([p|$p.code, p|$p.note], ['code','note'])->from(ra::M, ra::RT) }
            { s
              (
                ra::DB: ra::Rows;
                padded | codes() => Relation #{ code, note
                  007, "a, b"
                  8, null; }#;
              )
            }
            function ra::notes(): meta::pure::tds::TabularDataSet[1]
            { ra::P.all()->project([p|$p.note], ['note'])->from(ra::M, ra::RT) }
            { s
              (
                ra::DB: ra::Rows;
                text | notes() => Relation #{ note
                  null
                  "a, b"; }#;
                blank | notes() => Relation #{ note

                  "a, b"; }#;
                closed | notes() => Relation #{ note
                  null
                  "a, b"
                  ; }#;
              )
            }
            function ra::longs(): meta::pure::metamodel::relation::Relation<(n:Integer, price:Float)>[1]
            { ra::P.all()->filter(p|$p.code == '007')->project(~[n: p|1234567890123456789, price: p|$p.price])->from(ra::M, ra::RT) }
            { s
              (
                ra::DB: ra::Rows;
                same | longs() => Relation #{ n, price
                  1234567890123456789, 1.5; }#;
                spelled | longs() => Relation #{ n, price
                  +0001234567890123456789, 1.5d; }#;
                near | longs() => Relation #{ n, price
                  1234567890123456788, 1.5; }#;
              )
            }
            function ra::untyped(): meta::pure::tds::TabularDataSet[1]
            { ra::P.all()->filter(p|$p.code == '007')->project([p|1234567890123456789], ['n'])->from(ra::M, ra::RT) }
            { s
              (
                ra::DB: ra::Rows;
                same | untyped() => Relation #{ n
                  1234567890123456789; }#;
                near | untyped() => Relation #{ n
                  1234567890123456788; }#;
              )
            }
            function ra::json(): String[1] { '[{"a":1}]' }
            { s
              (
                same | json() => Relation #{ a
                  1; }#;
                wrong | json() => Relation #{ a
                  2; }#;
              )
            }
            ###Service
            Service ra::Served
            {
              pattern: '/served'; documentation: '';
              execution: Single { query: |ra::P.all()->project(~[code: p|$p.code, qty: p|$p.qty]); mapping: ra::M; runtime: ra::RT; }
              testSuites:
              [
                s
                (
                  ra::DB: Reference #{ ra::Rows }#;
                  plain => Relation #{ code, qty
                    007, 3
                    8, null; }#;
                  raw : RAW => Relation #{ code, qty
                    007, 3
                    8, null; }#;
                  objects : PURE_TDSOBJECT => Relation #{ code, qty
                    007, 3
                    8, null; }#;
                )
              ]
            }
            Service ra::Fetched
            {
              pattern: '/fetched'; documentation: '';
              execution: Single { query: |ra::P.all()->graphFetch(#{ra::P{qty, note}}#)->serialize(#{ra::P{qty, note}}#); mapping: ra::M; runtime: ra::RT; }
              testSuites:
              [
                s
                (
                  ra::DB: Reference #{ ra::Rows }#;
                  plain => Relation #{ qty, note
                    3, "a, b"
                    null, null; }#;
                )
              ]
            }
            ###Relational
            Database ra::DB ( Table P (CODE VARCHAR(20) PRIMARY KEY, QTY INTEGER, PRICE DOUBLE, FLAG BIT, DAY DATE, NOTE VARCHAR(20)) )
            ###Data
            Data ra::Rows { Relational #{ default.P: 'CODE,QTY,PRICE,FLAG,DAY,NOTE\\n007,3,1.5,true,2024-01-02,"a, b"\\n8,,2,false,,\\n'; }# }
            ###Mapping
            Mapping ra::M ( *ra::P: Relational { ~mainTable [ra::DB] P code: [ra::DB] P.CODE, qty: [ra::DB] P.QTY, price: [ra::DB] P.PRICE, flag: [ra::DB] P.FLAG, day: [ra::DB] P.DAY, note: [ra::DB] P.NOTE }
              testSuites:
              [
                s:
                {
                  function: |ra::P.all()->project(~[code: p|$p.code, qty: p|$p.qty]);
                  tests:
                  [
                    same: { data: [ ra::DB: Reference #{ ra::Rows }# ]; asserts: [ a: Relation #{ code, qty
                      007, 3
                      8, null; }# ]; },
                    wrong: { data: [ ra::DB: Reference #{ ra::Rows }# ]; asserts: [ a: Relation #{ code, qty
                      007, 4
                      8, null; }# ]; }
                  ];
                }
              ]
            )
            ###Connection
            RelationalDatabaseConnection ra::C { store: ra::DB; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            ###Runtime
            Runtime ra::RT { mappings: [ ra::M ]; connections: [ ra::DB: [ c: ra::C ] ]; }
            """;

    @Test
    void theRowsAreTheAnswers() {
        try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(MODEL),
                () -> ServiceSessions.of(LaneFloor.backend()), ServiceTestRunner.Sessions.SHARED,
                LaneFloor.backend().type())) {
            assertEquals(List.of("rows.all PASS", "rows.turned PASS", "rows.float FAIL", "rows.fewer FAIL",
                    "rows.narrow FAIL", "rows.between FAIL", "rows.first FAIL", "rows.closed PASS", "rows.last FAIL",
                    "rows.wrong FAIL", "codes.padded FAIL", "notes.text PASS", "notes.blank PASS", "notes.closed PASS",
                    "longs.same PASS", "longs.spelled PASS", "longs.near FAIL", "untyped.same PASS", "untyped.near FAIL",
                    "json.same PASS", "json.wrong FAIL", "Served.plain PASS", "Served.raw PASS", "Served.objects PASS",
                    "Fetched.plain FAIL: the answer is no table", "M.same PASS", "M.wrong FAIL"),
                    Own.model(MODEL).elements().stream().flatMap(e -> runner.run(e).stream())
                            .map(r -> r.testable().substring(4) + "." + r.testId() + " " + r.status()
                                    + (r.pass() || r.reason().contains(": $") ? "" : ": " + r.reason().substring(r.reason().indexOf(": ") + 2)))
                            .toList());
        }
    }

    private static final String CELL = """
            ###Pure
            function rb::json(): String[1] { '[{"a":"x"}]' }
            { s
              (
                t | json() => Relation #{ a
                  THE_CELL; }#;
              )
            }
            """;

    /** Refused by name: legend-engine's CSV reader looks past such a cell. */
    @Test
    void aBackslashOrAnOpenQuoteIsRefused() {
        for (String cell : List.of("a\\b", "\"a\"b")) {
            String model = CELL.replace("THE_CELL", cell);
            try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(model),
                    () -> ServiceSessions.of(LaneFloor.backend()), ServiceTestRunner.Sessions.SHARED,
                    LaneFloor.backend().type())) {
                assertEquals(List.of("FAIL refused by name: assertion 'default': the cell " + cell
                        + ", with a backslash or an open quote, is not judged by this runner"),
                        Own.model(model).elements().stream().flatMap(e -> runner.run(e).stream())
                                .map(r -> r.status() + " " + r.reason()).toList());
            }
        }
    }
}
