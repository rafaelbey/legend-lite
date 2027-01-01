package com.legend.model;

import java.util.Objects;

/**
 * A parsed {@code Persistence} element &mdash; a service-fed persistence
 * pipeline. Top-level keys typed; the deep sub-DSLs (trigger body,
 * persister, output targets, notifier, tests) ride as raw source. Nothing
 * in legend-lite executes persistence; the record exists so
 * {@code ###Persistence} sections parse to typed, indexed elements.
 */
public record PersistenceDefinition(
        String qualifiedName,
        @com.legend.base.Nullable String doc,
        @com.legend.base.Nullable String triggerSource,
        @com.legend.base.Nullable String service,
        @com.legend.base.Nullable String persisterSource,
        @com.legend.base.Nullable String serviceOutputTargetsSource,
        @com.legend.base.Nullable String notifierSource,
        @com.legend.base.Nullable String testsSource,
        /** the element as its protocol writes it, its names resolved (phase D): what the model's checks read
         *  (legend-engine's rules of a persistence); null where none was read */
        com.legend.protocol.Protocol.@com.legend.base.Nullable PPersistence protocol) implements PackageableElement {

    public PersistenceDefinition {
        Objects.requireNonNull(qualifiedName, "Qualified name cannot be null");
    }

    /** A persistence with no protocol record. */
    public PersistenceDefinition(String qualifiedName, @com.legend.base.Nullable String doc,
            @com.legend.base.Nullable String triggerSource, @com.legend.base.Nullable String service,
            @com.legend.base.Nullable String persisterSource, @com.legend.base.Nullable String serviceOutputTargetsSource,
            @com.legend.base.Nullable String notifierSource, @com.legend.base.Nullable String testsSource) {
        this(qualifiedName, doc, triggerSource, service, persisterSource, serviceOutputTargetsSource, notifierSource,
                testsSource, null);
    }
}
