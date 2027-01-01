// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler;

import com.legend.model.DatabaseDefinition;

import java.util.Optional;

/**
 * THE store lookups every reader of store facts shares &mdash; the model
 * index answers them ({@code ModelBuilder}, the normalizer's view of the
 * model) and the compile context relays them ({@link ModelContext}). All
 * three are INCLUDE-CLOSURE aware: an including database resolves the
 * included database's tables and views, own first.
 */
public interface StoreLookups {

    /** The full store definition of {@code dbFqn}. */
    Optional<DatabaseDefinition> findDatabase(@com.legend.base.Nullable String dbFqn);

    /** The TABLE {@code name} ({@code T} or {@code SCHEMA.T}) reached from
     *  {@code dbFqn}, with its declared columns. */
    Optional<DatabaseDefinition.TableDefinition> findTableDefinition(String dbFqn, String name);

    /** The TABLE {@code name} declared in {@code dbFqn} ITSELF (its
     *  includes not consulted) — which database OWNS a table. */
    Optional<DatabaseDefinition.TableDefinition> findOwnTableDefinition(String dbFqn, String name);

    /** The VIEW {@code name} ({@code V} or {@code SCHEMA.V}) reached from {@code dbFqn}. */
    Optional<DatabaseDefinition.ViewDefinition> findView(String dbFqn, String name);

    /** The ingest named {@code fqn}, where the model declares one: its datasets are known as it is declared, before
     *  its database is made. */
    Optional<com.legend.model.IngestDefinition> findIngest(String fqn);

    /**
     * THE ONE ORDER A NAME IS LOOKED UP IN: the store that has {@code name} ({@code T} or {@code SCHEMA.T}) as a read of
     * {@code dbFqn} finds it. {@code dbFqn} itself first, then the stores it includes, each with what it includes before
     * the next, in their order. A database has the tables it declares; an ingest has every dataset it declares, a
     * materialized view among them, which has no table in its database, so a view is found exactly where a table of its
     * ingest would be. {@link #findTableDefinition} is the owner's own table, so every fact read off a table, a query's
     * read and a mapping's alike, and every question of whose a dataset is, asks this: none finds another store's table
     * of the same name past a view.
     */
    default Optional<String> findDatasetOwner(String dbFqn, String name) {
        return Optional.ofNullable(datasetOwner(dbFqn, name, new java.util.HashSet<>()));
    }

    private @com.legend.base.Nullable String datasetOwner(String dbFqn, String name, java.util.Set<String> seen) {
        if (!seen.add(dbFqn)) {
            return null;
        }
        if (findOwnTableDefinition(dbFqn, name).isPresent() || findIngest(dbFqn).filter(ingest -> ingest.makes(name))
                .isPresent()) {
            return dbFqn;
        }
        for (String included : findDatabase(dbFqn).map(DatabaseDefinition::includes).orElse(java.util.List.of())) {
            String owner = datasetOwner(included, name, seen);
            if (owner != null) {
                return owner;
            }
        }
        return null;
    }

    /** Whether an ingest makes the table {@code name} as a read of {@code dbFqn} finds it ({@link #findDatasetOwner}):
     *  a dataset of its own, a view among them, or of the first store it includes that has the name. */
    default boolean ingestMakes(String dbFqn, String name) {
        return findDatasetOwner(dbFqn, name).flatMap(this::findIngest).isPresent();
    }
}
