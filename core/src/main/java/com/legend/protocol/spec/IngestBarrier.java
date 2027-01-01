// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol.spec;

import com.legend.protocol.Multiplicity;
import com.legend.protocol.TypeExpression;

import java.util.List;

/**
 * An ingest's barrier as its ingest writes it, {@code {latest | ...}}
 * (docs/designs/2026-12-24-materialized-views-and-availability.md, step 4), and as it is typed: its one parameter with
 * the type of what it is given, a row for each other ingest its ingest's views read. One that has landed nothing has no
 * batch, and is not new.
 */
public final class IngestBarrier {

    private IngestBarrier() {
    }

    public static final String INGEST_PATH = "ingest_path";
    public static final String BATCH_ID = "batch_id";
    public static final String BATCH_ATTRIBUTES = "batch_attributes";
    public static final String COMPLETED = "ingest_completed_ts_utc";
    public static final String LAST_BATCH_ID = "last_batch_id";
    public static final String IS_NEW = "is_new";

    /** {@code barrier} with its parameter's type written. */
    public static LambdaFunction typed(LambdaFunction barrier) {
        Multiplicity one = Multiplicity.Concrete.PURE_ONE;
        Multiplicity maybe = Multiplicity.Concrete.ZERO_ONE;
        TypeExpression rows = new TypeExpression.Generic("meta::pure::metamodel::relation::Relation", List.of(
                new TypeExpression.RelationType(List.of(
                        new TypeExpression.Column(INGEST_PATH, TypeExpression.nameRef("String"), one),
                        new TypeExpression.Column(BATCH_ID, TypeExpression.nameRef("Integer"), maybe),
                        new TypeExpression.Column(BATCH_ATTRIBUTES, TypeExpression.nameRef(
                                "meta::pure::metamodel::variant::Variant"), maybe),
                        new TypeExpression.Column(COMPLETED, TypeExpression.nameRef("DateTime"), maybe),
                        new TypeExpression.Column(LAST_BATCH_ID, TypeExpression.nameRef("Integer"), maybe),
                        new TypeExpression.Column(IS_NEW, TypeExpression.nameRef("Boolean"), one)))));
        return new LambdaFunction(List.of(new Variable(barrier.parameters().getFirst().name(), rows, one)), barrier.body());
    }

    /** {@code barrier}'s body as a query of no parameter: what it reads its parameter by is bound before it. */
    public static LambdaFunction unbound(LambdaFunction barrier) {
        return new LambdaFunction(List.of(), barrier.body());
    }
}
