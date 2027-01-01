// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.legend.error.CatalogFeature;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@code whenSubType(@Sub)} over stored objects reads the subtype's own properties, absent on an object of another
 *  type: Pure's answer, and what {@code subType(@Sub)} answers there. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class WhenSubTypeIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class w::Vehicle { k: Integer[1]; label: String[0..1]; }
            Class w::Car extends w::Vehicle { doors: Integer[0..1]; engine: w::Engine[0..1]; }
            Class w::Engine { power: Integer[0..1]; }
            Class w::Plain { k: Integer[1]; }
            Class w::Marked extends w::Plain { mark: Integer[0..1]; }
            Class w::Flagged extends w::Marked { }
            Class w::Box { id: Integer[1]; items: w::Plain[*]; first: w::Plain[0..1]; }
            Class w::Truck extends w::Vehicle { payload: Integer[0..1]; }
            Class w::Garage { id: Integer[1]; vehicles: w::Vehicle[*]; }
            ###Relational
            Database w::DB
            (
              Table CAR (K INTEGER PRIMARY KEY, LABEL VARCHAR(9), DOORS INTEGER, GID INTEGER, POWER INTEGER)
              Table ONE (K INTEGER PRIMARY KEY, KIND VARCHAR(1), MARK INTEGER, BID INTEGER)
              Table BOX (ID INTEGER PRIMARY KEY, FIRSTK INTEGER)
              Join BoxItems(BOX.ID = ONE.BID) Join BoxFirst(BOX.FIRSTK = ONE.K)
              Filter Marked(ONE.KIND = 'M')
              Table TRUCK (K INTEGER PRIMARY KEY, LABEL VARCHAR(9), PAYLOAD INTEGER, GID INTEGER)
              Table GARAGE (ID INTEGER PRIMARY KEY)
              Join GC(GARAGE.ID = CAR.GID) Join GT(GARAGE.ID = TRUCK.GID)
            )
            ###Mapping
            Mapping w::Base
            (
              *w::Plain[plain]: Relational { ~mainTable [w::DB] ONE k: [w::DB] ONE.K }
              *w::Box[box]: Relational { ~mainTable [w::DB] BOX id: [w::DB] BOX.ID, items[plain]: [w::DB] @BoxItems, first[plain]: [w::DB] @BoxFirst }
            )
            Mapping w::M
            (
              include mapping w::Base
              *w::Car[car]: Relational { ~mainTable [w::DB] CAR k: [w::DB] CAR.K, label: [w::DB] CAR.LABEL, doors: [w::DB] CAR.DOORS,
                engine ( power: [w::DB] CAR.POWER ) }
              *w::Marked[marked]: Relational { ~filter [w::DB] Marked ~mainTable [w::DB] ONE k: [w::DB] ONE.K, mark: [w::DB] ONE.MARK }
              *w::Flagged[flagged]: Relational { ~filter [w::DB] Marked ~mainTable [w::DB] ONE k: [w::DB] ONE.K, mark: [w::DB] ONE.MARK }
              *w::Truck[truck]: Relational { ~mainTable [w::DB] TRUCK k: [w::DB] TRUCK.K, label: [w::DB] TRUCK.LABEL, payload: [w::DB] TRUCK.PAYLOAD }
              *w::Vehicle[root]: Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }
              *w::Garage[g]: Relational { ~mainTable [w::DB] GARAGE id: [w::DB] GARAGE.ID, vehicles[car]: [w::DB] @GC, vehicles[truck]: [w::DB] @GT }
            )
            ###Connection
            RelationalDatabaseConnection w::C
            {
              store: w::DB; type: H2; auth: DefaultH2;
              specification: LocalH2 { testDataSetupCSV: 'default\\nCAR\\nK,LABEL,DOORS,GID,POWER\\n1,c1,2,10,90\\n2,c2,4,10,\\n3,,,20,\\n-\\ndefault\\nONE\\nK,KIND,MARK,BID\\n1,M,5,1\\n2,P,9,1\\n-\\ndefault\\nBOX\\nID,FIRSTK\\n1,2\\n-\\ndefault\\nTRUCK\\nK,LABEL,PAYLOAD,GID\\n7,t7,900,10\\n8,t8,,30\\n-\\ndefault\\nGARAGE\\nID\\n10\\n20\\n30\\n40\\n-'; };
            }
            ###Runtime
            Runtime w::R { mappings: [ w::M ]; connections: [ w::DB: [ c: w::C ] ]; }
            """;

    private static List<String> rows(String query) {
        try (Sessions.Session session = LaneFloor.backend().openSession()) {
            return Lean.established(MODEL.replace("type: H2;", "type: " + LaneFloor.backend().type() + ";"), query, "w::R", session)
                    .rows().stream().map(String::valueOf).sorted().toList();
        }
    }

    /** Each query with {@code whenSubType} and with {@code subType}: the rows legend-engine answers for both. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "w::Vehicle.all()->project([x~$x.k, x~$x->F(@w::Car).doors], ['k', 'd'])           | [1, 2];[2, 4];[3, null];[7, null];[8, null]",
            "w::Vehicle.all()->project(#[k:x~$x.k, d:x~$x->F(@w::Car).doors])                  | [1, 2];[2, 4];[3, null];[7, null];[8, null]",
            "w::Vehicle.all()->project([x~$x.k, x~$x->F(@w::Truck).label, x~$x->F(@w::Truck).payload], ['k', 'l', 'p']) | [1, null, null];[2, null, null];[3, null, null];[7, t7, 900];[8, t8, null]",
            "w::Vehicle.all()->project([x~$x.k, x~$x->F(@w::Vehicle).label], ['k', 'l'])       | [1, c1];[2, c2];[3, null];[7, t7];[8, t8]",
            "w::Vehicle.all()->filter(x~$x->F(@w::Car).doors > 2)->project([x~$x.k], ['k'])    | [2]",
            "w::Vehicle.all()->filter(x~$x->F(@w::Car).doors->isEmpty())->project([x~$x.k], ['k']) | [3];[7];[8]",
            "w::Vehicle.all()->groupBy([x~$x->F(@w::Car).doors->isNotEmpty()], [agg(x~$x.k, y~$y->count())], ['c', 'n']) | [false, 3];[true, 2]",
            "w::Garage.all()->project([g~$g.id, g~$g.vehicles->F(@w::Car).doors], ['id', 'd']) | [10, 2];[10, 4];[20, null];[30, null];[40, null]",
            "w::Garage.all()->project([g~$g.id, g~$g.vehicles->F(@w::Truck).payload->sum()], ['id', 'p']) | [10, 900];[20, null];[30, null];[40, null]",
            "w::Garage.all()->filter(g~$g.vehicles->F(@w::Car)->exists(c~$c.doors > 2))->project([g~$g.id], ['id']) | [10]",
            "w::Garage.all()->filter(g~$g.vehicles->F(@w::Truck)->isNotEmpty())->project([g~$g.id], ['id']) | [10];[30]",
            "w::Garage.all()->project([g~$g.id, g~$g.vehicles->F(@w::Car).engine.power], ['id', 'p']) | [10, 90];[10, null];[20, null];[30, null];[40, null]"})
    void aSubtypesPropertyIsAbsentOnAnObjectOfAnotherType(String query, String rows) {
        String written = "|" + query.replace('~', '|').replace("#[", "~[");
        assertEquals(List.of(rows.split(";")), rows(written.replace("->F(", "->whenSubType(")));
        assertEquals(List.of(rows.split(";")), rows(written.replace("->F(", "->subType(")));
    }

    /** {@code Marked} is mapped over the rows {@code Plain} is, by a filter of its own, and {@code Plain}'s set comes
     *  from an included mapping; {@code Flagged} over {@code Marked}'s in one mapping. No row of the superclass says
     *  whether it is one of the subclass's, and legend-engine reads the mark of every row. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "w::Plain.all()->project([x~$x.k, x~$x->whenSubType(@w::Marked).mark], ['k', 'm'])",
            "w::Plain.all()->filter(x~$x->whenSubType(@w::Marked).mark > 6)->project([x~$x.k], ['k'])",
            "w::Box.all()->project([b~$b.id, b~$b.items->whenSubType(@w::Marked).mark], ['id', 'm'])",
            "w::Box.all()->project([b~$b.id, b~$b.first->whenSubType(@w::Marked).mark], ['id', 'm'])",
            "w::Box.all()->filter(b~$b.items->exists(i~$i->whenSubType(@w::Marked).mark > 6))->project([b~$b.id], ['id'])",
            "w::Marked.all()->project([x~$x.k, x~$x->whenSubType(@w::Flagged).mark], ['k', 'm'])"})
    void aTypeTheRowsDoNotSayIsRefused(String query) {
        assertEquals(CatalogFeature.POLYMORPHIC_QUERY, NotImplementedException.featureOf(
                assertThrows(NotImplementedException.class, () -> rows("|" + query.replace('~', '|')))));
    }
}
