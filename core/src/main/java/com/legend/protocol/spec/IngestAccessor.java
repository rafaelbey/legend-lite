// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol.spec;

import java.util.Objects;

/**
 * An ingest's dataset read as a relation, {@code #I{ingest.DATASET}#}, or what stands beside its rows, {@code
 * #I{ingest.DATASET|metadata}#} (docs/designs/2026-12-22-lakehouse-end-to-end.md, step 1). The wire shape is
 * legend-studio's ({@code V1_IngestDefinitionAccessor}, read at {@code d0dd7ee}): a {@code classInstance} of type
 * {@code I} whose value holds {@code path}, the ingest's full name then the dataset's, {@code metadata} and {@code
 * accessorQualifier}. The pinned legend-engine 4.145.0 reads no such accessor (register: ingest-accessor).
 *
 * <p>The compiler types it as a read of the dataset's table ({@code compiler.spec.IngestReads}).
 *
 * @param ingest    the ingest's name as written; its full name once the name resolver has run
 * @param dataset   the dataset's name
 * @param qualifier what is read of the dataset, or null for its rows
 * @param pos       the whole literal's span
 */
public record IngestAccessor(String ingest, String dataset, @com.legend.base.Nullable Qualifier qualifier,
        @com.legend.base.Nullable com.legend.protocol.SourceInfo pos) implements ValueSpecification {

    public IngestAccessor {
        Objects.requireNonNull(ingest, "ingest");
        Objects.requireNonNull(dataset, "dataset");
    }

    /** What an accessor reads of its dataset in place of its rows: legend-studio's {@code
     *  V1_IngestAccessorQualifier}. */
    public enum Qualifier {
        METADATA("metadata"),
        INCOMING("incoming"),
        MILESTONED("milestoned"),
        INCOMING_MILESTONED("incomingMilestoned");

        private final String word;

        Qualifier(String word) {
            this.word = word;
        }

        /** The word it is written with, in the text and on the wire. */
        public String word() {
            return word;
        }

        /** The qualifier {@code word} writes; any other word refused, the four named. */
        public static Qualifier of(String word) {
            java.util.List<String> words = new java.util.ArrayList<>();
            for (Qualifier q : values()) {
                if (q.word.equals(word)) {
                    return q;
                }
                words.add(q.word);
            }
            throw new IllegalArgumentException("'" + word + "' is not what an ingest accessor reads of a dataset: it"
                    + " reads its rows, or one of " + String.join(", ", words));
        }
    }

    /** A lambda that reads {@code dataset} of {@code ingest}: what a compile types of a materialized view, so it finds
     *  what a query's read of the view would. */
    public static LambdaFunction reading(String ingest, String dataset) {
        return new LambdaFunction(java.util.List.of(), java.util.List.of(new IngestAccessor(ingest, dataset, null, null)),
                null);
    }

    /** This read with the ingest's name {@code fullName} (the name resolver's rewrite). */
    public IngestAccessor withIngest(String fullName) {
        return fullName.equals(ingest) ? this : new IngestAccessor(fullName, dataset, qualifier, pos);
    }

    /** Position is excluded from equality, as on every value specification ({@code ValueSpecEqualityTest}). */
    @Override
    public boolean equals(Object o) {
        return o instanceof IngestAccessor other && ingest.equals(other.ingest())
                && dataset.equals(other.dataset()) && qualifier == other.qualifier();
    }

    @Override
    public int hashCode() {
        return Objects.hash(ingest, dataset, qualifier);
    }
}
