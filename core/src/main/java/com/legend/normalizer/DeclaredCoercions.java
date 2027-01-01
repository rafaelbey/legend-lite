// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.BodyBuilder;
import com.legend.compiler.RelationalKinds;

import com.legend.model.DatabaseDefinition;
import com.legend.compiler.spec.typed.TypedSpec;

import java.util.Set;

/**
 * The DECLARED-KIND coercion family &mdash; the property&harr;column
 * pairing seam of the legacy mapping lane: each read of a mapped column
 * conforms (or type-asserts) to the owning class property's DECLARED
 * platform kind. Split from {@link MappingNormalizer} at the shape
 * limit; this seam is also where {@link RequiredNullableCensus} watches
 * the pairing (each hook fires BEFORE the kind checks' early returns, so
 * the census sees every pairing, not just kind-mismatched ones).
 */
final class DeclaredCoercions {

    private DeclaredCoercions() {
    }

    /**
     * Engine semantics for EXPRESSION property mappings: the dynafunction's
     * result coerces to the property's declared type at the SQL boundary
     * (abs(...) types Number, the property says Float — the engine compiles
     * and the database delivers the declared kind; Boolean covers the
     * corpus's own {@code case(equal(col,'Y'), 'true', 'false')} idiom on a
     * Boolean[1] property). NUMERIC/temporal/Boolean declared types wrap in
     * cast(@Declared); everything else passes through untouched so genuine
     * kind errors stay loud.
     *
     * <p>DELIBERATE divergence (audit 19 F6): the engine's runtime rule for
     * declared-Boolean strings is {@code Boolean.parseBoolean} — 'Y' maps
     * to FALSE, silently. Our SQL cast ERRORS on such strings instead:
     * loud beats silently-different, and the corpus only ever feeds
     * 'true'/'false' (where the two agree).
     */
    static TypedSpec coerceToDeclaredNumeric(BodyBuilder b, TypedSpec value, @com.legend.base.Nullable Held held) {
        String simple = held == null ? null : held.kind();
        if (simple == null || !Set.of("Float", "Integer", "Decimal",
                "Number", "DateTime", "StrictDate", "Date", "Boolean")
                        .contains(simple)) {
            return value;
        }
        // a WIRE coercion (the engine runtime converts on the wire and
        // its SQL/plan text never spells it) — castAsDeclared casts at
        // execution, reads bare in the engine-text funnel
        return b.convertedAsDeclared(value, simple);
    }

    /** A join's terminal column read as its declared property: when the
     * column's physical kind differs from the declared platform kind,
     * {@code typeAsDeclared(read, @Declared)}, the TYPE-ONLY assertion (no
     * SQL), for every declared kind but String; matching kinds pass through
     * untouched. A String
     * property over a join's column of another kind is typeAsDeclared(read),
     * its String target's own overload: the text by a cast in lite's and
     * legend-pure's editions (ruling 1), the type alone in legend-engine's,
     * whose own SQL reads the column bare there (testUnionForSQLQueryMerging's
     * golden; the confirming audit's S4, RULINGS item 17). The normalizer
     * reads no edition. */
    static TypedSpec declaredAssertion(BodyBuilder b, TypedSpec read, @com.legend.base.Nullable Held held,
            DatabaseDefinition.@com.legend.base.Nullable RelationColumn terminal) {
        String declared = held == null ? null : held.kind();
        if (declared == null) {
            return read;
        }
        String colKind = terminal instanceof DatabaseDefinition.ColumnDefinition cd ? kind(cd.dataType()) : null;
        if (colKind == null || colKind.equals(declared)) {
            return read;
        }
        if ("String".equals(declared)) {
            // a String property over a join's column of another kind: typeAsDeclared(read), its String target, which
            // the code's edition gives its function (the confirming audit's S4; RULINGS item 17)
            return b.takenAsText(read);
        }
        return b.takenAsDeclared(read, declared);
    }

    /** The platform kind a column of the {@code stored} type holds. */
    static String kind(com.legend.model.RelationalDataType stored) {
        return RelationalKinds.pureKindOf(stored);
    }

    /**
     * A plain column PM whose PHYSICAL kind disagrees with the declared
     * property type casts at the boundary ({@code id: String[1]} over an
     * INTEGER column — engine relational execution coerces to the property
     * type on the wire). Matching kinds and subsuming declarations
     * ({@code Number} over any numeric, {@code Date} over any temporal)
     * emit NO cast; unknown columns and non-primitive declarations pass
     * through (the type checker stays the loud arbiter).
     */
    static TypedSpec coerceColumnToDeclared(BodyBuilder b, TypedSpec read, @com.legend.base.Nullable Held held,
            DatabaseDefinition.@com.legend.base.Nullable RelationColumn stored, LiftedViews views) {
        String declared = held == null ? null : held.kind();
        if (declared == null) {
            return read;
        }
        // scope-block columns carry no [db] — skip (checker stays loud).
        // The column's kind resolves THROUGH a view (its column expression's
        // inferred SQL type — the engine's inferRelationalType), so a
        // Float property over `HIGHEST_RATE: max(DECIMAL col)` meets the
        // same Decimal → Float coercion a table column does (ledger F-AB).
        String colKind = switch (stored) {
            case null -> null;
            case DatabaseDefinition.ColumnDefinition cd -> kind(cd.dataType());
            case DatabaseDefinition.ViewDefinition.ViewColumnMapping view -> views.kind(view);
        };
        if (colKind == null || colKind.equals(declared)) {
            return read;
        }
        // Only conversions the engine's runtime transformer actually
        // performs (Boolean, Date-family) or that are lossless (*->String,
        // DATE widening to DateTime) may cast. NUMERIC declared-vs-column
        // mismatches are IDENTITY in the engine (SetImplTransformers passes
        // numerics through untouched; audit 19 F7) — they get the TYPE-ONLY
        // assertion (typeAsDeclared, no SQL cast): the declared kind drives
        // result typing, the database delivers the raw value. Anything else
        // falls through uncast and the type checker stays the loud arbiter.
        // String-declared over a mismatched column is castAsDeclared(value),
        // the String target's own function, which the code's edition gives
        // its cast (CastChecker.declaredText: the text by a cast in lite's
        // and legend-pure's, the WIRE coercion in legend-engine's; the
        // honest-verdicts build, 2026-12-05). Boolean-declared over a
        // mismatched column is the generic castAsDeclared, the WIRE
        // coercion in every edition (the runtime converts on the wire)
        if ("String".equals(declared)) {
            return b.textAsDeclared(read);
        }
        if ("Boolean".equals(declared)) {
            return b.convertedAsDeclared(read, declared);
        }
        boolean cast = switch (declared) {
            case "DateTime" -> "StrictDate".equals(colKind);
            default -> false;
        };
        if (cast) {
            return b.cast(read, declared);
        }
        Set<String> numeric = Set.of("Float", "Decimal", "Integer", "Number");
        if (numeric.contains(declared) && numeric.contains(colKind)) {
            // T4 attempt 2 (charter §4bR/§4bZ): a CONCRETE Float contract
            // over a DECIMAL/NUMERIC column CONVERTS — and the conversion
            // lowers to SQL (tenet #1), never decode-by-label. Engine
            // receipt (§4bZ homework — a DESIGNED feature, the dataType
            // test names its properties decimalAsFloat/numericAsFloat):
            // BOTH engine runtimes flatten DECIMAL wires to Float AT THE
            // JDBC FETCH (interpreted ExecuteInDb:81 Types.DECIMAL->Float;
            // compiled ResultSetValueHandlers getBigDecimal().doubleValue())
            // — we lower that same conversion into the SQL instead of the
            // host. Float over an INTEGER-family column stays IDENTITY —
            // reference receipt (this slice's own first sweep): the
            // validation showcase golden prints the raw 'Quantity not in
            // range: 1000000' (Float-declared quantity over an INT column,
            // toString computed IN SQL); the engine has NO int->float
            // fetch rule, so emission there would invent semantics — those
            // rows belong to the carry-through tolerance (§4bZ plan).
            // Abstract Number (identity carrier — castErasure reference)
            // and Integer-declared likewise stay type-only assertions.
            // NUMERIC CHARTER Rule 1 + 2 (docs/NUMERIC_CHARTER_2026_09_17.md):
            // a Float property over a DECIMAL column is a TYPE assertion, never
            // a read-time cast — the engine reads the cell by its JDBC kind
            // and its numeric transformers are the identity; the value stays
            // DECIMAL in SQL, the declared kind converts ONCE at the root
            // select (Rule 2). (Retired: castAsDeclared → DOUBLE at the read,
            // fc2fe6bd3 — double arithmetic over the column:
            // 0.8499999999999943 for 0.85.)
            return b.takenAsDeclared(read, declared);
        }
        // a NUMERIC property over a VARCHAR column parses by EMISSION —
        // the engine's H2 reader converts numeric strings at read
        // (multigrain ACCOUNT_NUM); DuckDB needs the explicit parse
        if (numeric.contains(declared) && "String".equals(colKind)) {
            String parseFn = switch (declared) {
                case "Integer" -> "parseInteger";
                case "Float", "Number" -> "parseFloat";
                case "Decimal" -> "parseDecimal";
                default -> null;
            };
            if (parseFn != null) {
                // parse natives are strict String[1]; the column read is
                // SQL-lane [0..1] — the toOne trust wrap (audit slice 2)
                return b.call(parseFn, b.one(read));
            }
        }
        return read;
    }
}
