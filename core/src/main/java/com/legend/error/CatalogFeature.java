// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.error;

/**
 * A feature of legend-engine's that lite refuses somewhere, by its id in the parity catalog
 * ({@code scripts/corpus/parity/features.tsv}): what a refusal says it is of, beside its words. A feature is here when a
 * refusal names it ({@link NotImplementedException}); {@code //scripts/corpus:refusals_test} holds each id to the catalog.
 */
public enum CatalogFeature {
    BINDING("a9-binding-transformer"),
    DATED_NAVIGATION("m3-dated-navigation"),
    DYNAFUNCTION("a3-dynafunction"),
    FILTER("b2-filter"),
    FILTER_VIA_JOIN("b3-filter-via-join"),
    GROUP_BY("b5-groupby"),
    M2M_COMPLEX_PROPERTY("m5-m2m-complex-property-passthrough"),
    M2M_DERIVED_SOURCE_PROPERTY("m5-m2m-derived-source-property"),
    M2M_ENUMERATION("m5-m2m-enumeration-transform"),
    M2M_NESTED_SET("m5-m2m-nested-set"),
    M2M_TARGET_INSTANTIATION("m5-m2m-target-instantiation"),
    M2M_TRANSFORM("m5-m2m-transform"),
    M2M_TRANSFORM_OVER_TO_MANY("m5-m2m-transform-over-a-to-many"),
    DERIVED_PROPERTY("q-derived-property"),
    GRAPH_FETCH("q-graph-fetch"),
    QUERY_GROUP_BY("q-groupby"),
    PROJECTION("q-projection"),
    QUERY_FILTER("q-query-filter"),
    AGGREGATE_IN_GROUP_BY("q4-aggregate-in-a-groupby"),
    FUNCTION_OVER_A_LIST("q4-function-over-a-list"),
    SEVERAL_SETS("u2-router-union"),
    MERGE("u4-merge-operation"),
    POLYMORPHIC_QUERY("u9-polymorphic-query-subtype-over-inheritance"),
    EXECUTION_ENVIRONMENT("v8-execution-environment-by-key");

    private final String id;

    CatalogFeature(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }
}
