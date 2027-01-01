// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.error;

/**
 * A part of the Lakehouse that lite does not build whole yet, coarse, by the step of the program's page that owns it
 * ({@code docs/designs/2026-12-22-lakehouse-end-to-end.md}): what a refusal there says it is of
 * ({@link NotImplementedException}). None is an id of the parity catalog, and nothing of the corpus reads this: no
 * test of legend-engine's reaches the Lakehouse, so no row of the parity program groups by one
 * ({@link CatalogFeature} is that catalog's).
 */
public enum LakehouseFeature {
    /** Step 1: {@code #I{}} and {@code #P{}} read where a query, a mapping or a class is written. */
    READS,
    /** Step 2: a batch landed as history by the {@code load} command. */
    HISTORY_LOADS,
    /** Step 2: a dataset's rows as of a batch, and the record of its batches. */
    READING_THE_PAST,
    /** Step 2: the kinds of file a batch comes in, and how a file is cleaned. */
    FILE_SETTINGS,
    /** Step 3: an access point deployed as a view, or as a function where it takes parameters. */
    VIEWS_AND_FUNCTIONS,
    /** Step 4. */
    MATERIALIZED_VIEWS,
    /** Step 7: a data quality rule run. */
    DATA_QUALITY
}
