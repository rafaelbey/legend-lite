// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.database.Databases;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code meta::legend::lite::erf} computed by each test lane's database. */
class ErfIntegrationTest extends AbstractDatabaseTest {

    @BeforeEach
    void setUp() throws SQLException {
        connection = backend().openSession();
    }

    @AfterEach
    void tearDown() throws SQLException {
        if (connection != null) {
            connection.close();
        }
    }

    private Object value(String query) {
        return executeRelation(query).rows().get(0).get(0);
    }

    /** The answers of a query of {@code id} and one value more, in the order of {@code id}. */
    private List<Object> values(String query) {
        return executeRelation(query + "->sort(ascending(~id))").rows().stream().map(r -> r.get(1)).toList();
    }

    private static void near(double expected, Object actual, double tolerance, String what) {
        assertEquals(expected, ((Number) actual).doubleValue(), tolerance, what);
    }

    /** erf by Simpson's rule: within a unit or two of the last place. */
    private static double erf(double x) {
        int n = 4000;
        double h = x / n;
        double sum = 1.0 + Math.exp(-x * x);
        double comp = 0.0;
        for (int i = 1; i < n; i++) {
            double t = i * h;
            double term = (i % 2 == 0 ? 2.0 : 4.0) * Math.exp(-t * t) - comp;
            double next = sum + term;
            comp = (next - sum) - term;
            sum = next;
        }
        return (2.0 / Math.sqrt(Math.PI)) * (h / 3.0) * sum;
    }

    @Test
    void itsValuesAtTheSeamsOfTheFormulaAndBeyond() {
        double[][] cases = {
                {0.0, 0.0}, {0.3, 0.3286267594591274}, {0.46875, 0.49261347321793797}, {0.5, 0.5204998778130465},
                {0.84374, 0.76722012418324059}, {0.84375, 0.76722566123234159}, {0.84376, 0.76723119818800578},
                {-0.46875, -0.49261347321793797}, {-0.84375, -0.76722566123234159}, {-0.5, -0.5204998778130465},
                {3.999, 0.9999999844552505}, {4.0, 0.9999999845827421}, {4.001, 0.9999999847092178},
                {-3.999, -0.9999999844552505}, {-4.0, -0.9999999845827421}, {-4.001, -0.9999999847092178},
                {4.5, 0.9999999998033839}, {5.0, 0.9999999999984626}, {-5.0, -0.9999999999984626},
                {5.9, 0.9999999999999999}, {5.999, 1.0}, {6.0, 1.0}, {-6.0, -1.0}, {27.0, 1.0}, {-30.0, -1.0},
        };
        for (double[] c : cases) {
            near(c[1], value("|erf(" + c[0] + ")"), Math.abs(c[0]) < 5.99 ? 2.0 * Math.ulp(c[1]) : 0.0, "erf(" + c[0] + ")");
        }
        // it does not step down where one piece gives way to the other
        List<Object> seam = values("|#TDS{id, x\n1, 0.8437499999999999\n2, 0.8437500000000001}#->extend(~e: r|erf($r.x))"
                + "->select(~[id, e])");
        assertTrue(((Number) seam.get(0)).doubleValue() <= ((Number) seam.get(1)).doubleValue(), seam.toString());
        // near zero every digit is kept
        for (double tiny : new double[]{1.0e-20, -1.0e-20, 1.0e-8, -1.0e-8}) {
            double expected = (2.0 / Math.sqrt(Math.PI)) * tiny * (1.0 - (tiny * tiny) / 3.0);
            near(expected, value("|erf(" + tiny + ")"), Math.abs(expected) * 1e-14, "erf(" + tiny + ")");
        }
    }

    @Test
    void itsValuesFromMinusSevenToSeven() {
        String ids = IntStream.rangeClosed(-140, 140).mapToObj(String::valueOf).collect(Collectors.joining("\n"));
        List<Object> actual = values("|#TDS{id\n" + ids + "}#->extend(~e: r|erf($r.id * 0.05))->select(~[id, e])");
        for (int i = -140; i <= 140; i++) {
            near(erf(i * 0.05), actual.get(i + 140), 1e-15, "erf(" + i * 0.05 + ")");
        }
    }

    @Test
    void itTakesEveryKindOfNumberAndGivesAFloat() {
        near(0.8427007929497149, value("|erf(1)"), 2.0 * Math.ulp(0.8427007929497149), "of an Integer");
        near(0.5204998778130465, value("|erf(0.5d)"), 2.0 * Math.ulp(0.5204998778130465), "of a Decimal");
        assertEquals(1.0, assertInstanceOf(Double.class, value("|erf(6.5)")));
        assertEquals(Boolean.TRUE, value("|erf(6.5) == 1.0"));
        assertEquals(Boolean.FALSE, value("|erf(6.5) < 1.0"));
        assertEquals(Boolean.TRUE, value("|erf(-6.5) == -1.0"));
    }

    @Test
    void itTakesWhatOtherStepsAndFunctionsCompute() {
        setupDatabase();
        List<Double> ages = executeRelation("|#>{store::PersonDatabase.T_PERSON}#->select(~[ID, AGE_VAL])->sort(ascending(~ID))")
                .rows().stream().map(r -> ((Number) r.get(1)).doubleValue()).toList();
        String people = "|#>{store::PersonDatabase.T_PERSON}#->rename(~ID, ~id)";
        String shown = "->select(~[id, e])";
        for (String query : List.of(
                people + "->extend(~e: r|erf(($r.AGE_VAL - 45) / 10.0))" + shown,
                people + "->extend(~z: r|($r.AGE_VAL - 45) / 10.0)->extend(~e: r|erf($r.z))" + shown,
                people + "->select(~[id, AGE_VAL])->extend(~z: r|($r.AGE_VAL - 45) / 10.0)->distinct()->extend(~e: r|erf($r.z))"
                        + shown,
                people + "->groupBy(~[id], ~[e: r|erf(($r.AGE_VAL - 45) / 10.0):y|$y->sum()])")) {
            List<Object> actual = values(query);
            assertEquals(ages.size(), actual.size(), query);
            for (int i = 0; i < ages.size(); i++) {
                near(erf((ages.get(i) - 45.0) / 10.0), actual.get(i), 1e-15, query);
            }
        }
        // a window's value, in its own step and in the next
        String window = "|#TDS{grp, id\n1, 10\n1, 20\n2, 30}#->extend(over(~grp, ~id->ascending()), ~[%s])";
        for (String query : List.of(
                window.formatted("e: {p,w,r|erf($p->rowNumber($r))}") + shown,
                window.formatted("n: {p,w,r|$p->rowNumber($r)}") + "->extend(~e: r|erf($r.n))" + shown)) {
            List<Object> actual = values(query);
            near(0.8427007929497149, actual.get(0), 1e-15, query);
            near(0.9953222650189527, actual.get(1), 1e-15, query);
            near(0.8427007929497149, actual.get(2), 1e-15, query);
        }
        // a let's
        near(0.5204998778130465, value("|let x = erf(0.5); $x + 0.0;"), 1e-15, "a let");
        // its own
        near(0.538328931891944, value("|erf(erf(0.5))"), 2.0 * Math.ulp(0.538328931891944), "of its own value");
        near(0.5535293109128793, value("|erf(erf(erf(0.5)))"), 2.0 * Math.ulp(0.5535293109128793), "of that one's");
        // in a filter
        assertEquals(List.of(1L), executeRelation("|#TDS{id, x\n1, 6.5\n2, 0.5}#->filter(r|erf($r.x) == 1.0)->select(~[id])")
                .rows().stream().map(r -> ((Number) r.get(0)).longValue()).toList());
    }

    /** A draw made in the step before is one value, however often the formula reads it: one of the row's own, one of a
     *  union's branch, or one of a query. */
    @Test
    void itTakesARandomDrawOfTheStepBefore() {
        String ids = "#TDS{id\n" + IntStream.range(0, 64).mapToObj(String::valueOf).collect(Collectors.joining("\n")) + "}#";
        String drawn = ids + "->extend(~u: r|random())";
        for (String step : List.of(drawn, drawn + "->concatenate(" + drawn + ")",
                ids + "->extend(~u: r|" + drawn + "->map(q|$q.u)->max()->toOne())")) {
            var rows = executeRelation("|" + step + "->extend(~e: r|erf($r.u))->select(~[id, u, e])").rows();
            assertEquals(step.contains("concatenate") ? 128 : 64, rows.size());
            for (var r : rows) {
                near(erf(((Number) r.get(1)).doubleValue()), r.get(2), 1e-15, "erf(" + r.get(1) + ")");
            }
        }
    }

    @Test
    void itTakesAValueThatReadsAQuery() {
        String sum = "#TDS{k\n1\n2\n3}#->map(q|$q.k * 0.1)->sum()";
        for (String query : List.of("|erf(" + sum + ")", "{|let z = " + sum + "; erf($z);}")) {
            near(erf(0.6), executeRelation(query).rows().getFirst().getFirst(), 1e-15, query);
        }
        for (var r : executeRelation("|#TDS{id\n1\n2}#->extend(~e: r|erf(" + sum + " - $r.id))").rows()) {
            near(erf(0.6 - ((Number) r.get(0)).doubleValue()), r.get(1), 1e-15, "beside its row");
        }
    }

    /** A stored Float, empty in the first row, and the same in single precision: erf is of the value the column holds. */
    @Test
    void itTakesAStoredColumnOfEitherPrecision() throws Exception {
        Double[] xs = {null, -30.0, -4.5, -2.0, -0.5, -0.3, 0.0, 0.3, 0.46875, 0.5, 2.0, 2.7, 4.0, 4.5, 27.0};
        StringBuilder csv = new StringBuilder("default\\nT_ERF_X\\nID,X,S\\n");
        for (int i = 0; i < xs.length; i++) {
            String x = xs[i] == null ? "" : String.valueOf(xs[i]);
            csv.append(i).append(',').append(x).append(',').append(x).append("\\n");
        }
        String model = """
                ###Relational
                Database erf::Db
                (
                   Table T_ERF_X ( ID INT PRIMARY KEY, X FLOAT, S REAL )
                )
                ###Connection
                RelationalDatabaseConnection erf::Conn
                {
                   store: erf::Db;
                   type: %s;
                   specification: LocalH2
                   {
                      testDataSetupCSV: '%s';
                   };
                   auth: DefaultH2;
                }
                ###Runtime
                Runtime erf::Rt
                {
                   mappings: [ ];
                   connections: [ erf::Db: [ environment: erf::Conn ] ];
                }
                """.formatted(backend().type(), csv);
        try (var session = backend().openSession()) {
            var rows = Lean.run(model,
                    "#>{erf::Db.T_ERF_X}#->extend(~[s: r | $r.S->toOne() * 1.0, e: r | $r.X->toOne()->erf(),"
                            + " f: r | $r.S->toOne()->erf()])->select(~[ID, s, e, f])->sort(ascending(~ID))",
                    "erf::Rt", session).rows();
            assertEquals(xs.length, rows.size());
            assertNull(rows.get(0).get(2));
            assertNull(rows.get(0).get(3));
            for (int i = 1; i < xs.length; i++) {
                double single = ((Number) rows.get(i).get(1)).doubleValue();
                boolean far = Math.abs(xs[i]) >= 27.0;
                near(far ? Math.signum(xs[i]) : erf(xs[i]), rows.get(i).get(2), 1e-15, "erf(" + xs[i] + ")");
                near(far ? Math.signum(xs[i]) : erf(single), rows.get(i).get(3), 1e-15, "erf(" + single + ")");
            }
        }
    }

    @Test
    void itsLimitsAreItsValuesAtTheInfinitiesAndNothingOverflows() {
        assertEquals(0.0, Math.abs(((Number) value("|erf(-0.0)")).doubleValue()));
        assertEquals(List.of(1.0, -1.0), values("|#TDS{id, x\n1, 1.0e200\n2, -1.0e200}#->extend(~e: r|erf($r.x))->select(~[id, e])"));
        assertEquals(List.of(1.0, -1.0), values("|#TDS{id, s\n1, Infinity\n2, -Infinity}#->extend(~x: r|$r.s->parseFloat())"
                + "->extend(~e: r|erf($r.x))->select(~[id, e])"));
    }

    /**
     * A NaN the database computes itself (Infinity - Infinity), read from a column: erf of it is NaN where the database
     * holds one, and no value, never a number, where its arithmetic gives none. The text 'NaN' is refused before erf is
     * reached by a database that holds none.
     */
    @Test
    void ofANaNItIsANaN() {
        var rows = executeRelation("|#TDS{id, s\n1, Infinity\n2, -Infinity}#->extend(~x: r|$r.s->parseFloat())"
                + "->extend(~n: r|$r.x - $r.x)->extend(~e: r|erf($r.n))->select(~[id, n, e])").rows();
        assertEquals(2, rows.size());
        for (var r : rows) {
            backend().holdsNaN().ifPresent(holds -> assertEquals(holds, r.get(1) != null, "whether it holds a NaN"));
            if (r.get(1) == null) {
                assertNull(r.get(2));
            } else {
                assertTrue(Double.isNaN(((Number) r.get(1)).doubleValue()), rows.toString());
                assertTrue(r.get(2) != null && Double.isNaN(((Number) r.get(2)).doubleValue()), rows.toString());
            }
        }
        try {
            assertTrue(Double.isNaN(((Number) values("|#TDS{id, s\n1, NaN}#->extend(~x: r|$r.s->parseFloat())"
                    + "->extend(~e: r|erf($r.x))->select(~[id, e])").get(0)).doubleValue()));
        } catch (RuntimeException refused) {
            assertTrue(backend().type() != Databases.PLATFORM, "the platform's own database holds a NaN");
            assertTrue(String.valueOf(refused.getMessage()).contains("NaN"), String.valueOf(refused.getMessage()));
        }
    }
}
