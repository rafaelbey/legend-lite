// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.compiler;

import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.CleanSheetMappingDefinition;
import com.legend.model.DataProductDefinition;
import com.legend.model.DataSpaceDefinition;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingInclude;
import com.legend.model.PackageableElement;
import com.legend.model.ParsedModel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * {@code include dataspace x::Space} IN A MAPPING: the mapping of the data space's default execution context is
 * included (legend-engine's DataSpaceIncludedMappingHandler, read at its master and run on the engine runner at the
 * pin, 2026-12-20). A mapping that includes a data space depends on another model's classes as that model publishes
 * them, never on the mapping behind them by name.
 *
 * <p>Resolved here, after the names and before the model is indexed: each include of a data space becomes an include
 * of that mapping, in its place, so every reader of a mapping's includes after the index (the closures, the store
 * substitutions, the graph) reads a mapping include. A mapping that includes a data space and the mapping behind it
 * is then refused as legend-engine refuses it ("Duplicated mapping include", run 2026-12-20). The data space is read
 * by its full path as written: legend-engine resolves no import for it.
 */
public final class DataSpaceIncludes {

    private DataSpaceIncludes() {
    }

    /**
     * A model's mappings with every include of a data space read as an include of the mapping the data space names,
     * and the includes refused, each attributed to its mapping, in the model's order. A refused include is left out of
     * its mapping, so nothing after this step reads an include the strict build refuses: a strict build throws the
     * first refusal ({@link #raise}); a module build walls the mapping with it and reads the mapping without that
     * include, so the module reports the refusal and a use of the mapping finds none of what the include would have
     * brought (PR #413's second review, 2026-12-21: an include kept as a plain include of its path was read whenever
     * the path named a mapping, and one listed twice was an include listed twice).
     */
    public record Resolved(ParsedModel model, List<ModelException> refused) {

        public Resolved {
            refused = List.copyOf(refused);
        }

        /**
         * The refusals raised: the first thrown where {@code wallSink} is null, else each one's mapping walled with
         * its first reason. Raised after lite's check for a name defined twice, as legend-engine raises them after
         * its own ({@code PureModel}; lite's gate log of 2026-10-11 keeps that order).
         */
        public void raise(@com.legend.base.Nullable Map<String, String> wallSink) {
            for (ModelException e : refused) {
                if (wallSink == null) {
                    throw e;
                }
                wallSink.putIfAbsent(java.util.Objects.requireNonNull(e.element(), "attributed"),
                        String.valueOf(e.getMessage()).split("\n")[0]);
            }
        }
    }

    /**
     * {@code parsed} with every include of a data space replaced by an include of the mapping it names ({@code parsed}
     * itself when no mapping includes one), and the includes refused. {@code below}: the elements of a library the
     * model is compiled over, whose data spaces a mapping of the model may include.
     */
    public static Resolved resolve(ParsedModel parsed, List<PackageableElement> below) {
        if (parsed.elements().stream().noneMatch(el -> namesDataSpace(includesOf(el)))) {
            return new Resolved(parsed, List.of());
        }
        Map<String, PackageableElement> byPath = new HashMap<>();
        for (PackageableElement el : parsed.elements()) {
            byPath.putIfAbsent(el.qualifiedName(), el);
        }
        for (PackageableElement el : below) {
            byPath.putIfAbsent(el.qualifiedName(), el);
        }
        List<PackageableElement> out = new ArrayList<>(parsed.elements().size());
        List<ModelException> refused = new ArrayList<>();
        for (PackageableElement el : parsed.elements()) {
            List<MappingInclude> includes = includesOf(el);
            if (!namesDataSpace(includes)) {
                out.add(el);
                continue;
            }
            List<MappingInclude> resolved = new ArrayList<>(includes.size());
            for (MappingInclude inc : includes) {
                if (!inc.namesDataSpace()) {
                    resolved.add(inc);
                    continue;
                }
                try {
                    resolved.add(new MappingInclude(mappingOf(inc.mappingPath(), byPath), List.of()));
                } catch (ModelException e) {
                    // left out: see Resolved
                    refused.add(e.element() != null ? e : ModelException.attributed(e, el.qualifiedName()));
                }
            }
            out.add(switch (el) {
                case LegacyMappingDefinition md -> new LegacyMappingDefinition(md.qualifiedName(), resolved,
                        md.classMappings(), md.associationMappings(), md.enumerationMappings(), md.writtenSets());
                case CleanSheetMappingDefinition md -> new CleanSheetMappingDefinition(md.qualifiedName(), resolved,
                        md.classBindings(), md.associationBindings(), md.enumerationMappings());
                default -> throw new IllegalStateException("only a mapping includes: " + el.qualifiedName());
            });
        }
        return new Resolved(new ParsedModel(out, parsed.imports(), parsed.source(), parsed.elementOffsets(),
                parsed.elementImports(), parsed.elementSources(), parsed.unclaimedSections(), parsed.elementSpans()),
                refused);
    }

    /**
     * The mapping a mapping provider names: its data product's model access group the one key names
     * (docs/DEPLOYMENT_DESIGN_2026_11_14.md §7). The data space's own check reads it ({@code ModelIntegrity}), and an
     * include of a data space whose default context names a provider.
     */
    public static String providedMapping(DataSpaceDefinition.MappingProvider p,
            Function<String, Optional<DataProductDefinition>> products) {
        DataProductDefinition product = products.apply(p.element()).orElseThrow(() ->
                new ModelException(LegendCompileException.Phase.MODEL, CompileKind.MISSING,
                        List.of("data product", p.element())));
        if (p.keys().size() != 1) {
            throw new ModelException(LegendCompileException.Phase.MODEL, "the mapping provider " + p.element()
                    + " names " + p.keys().size() + " groups: lite reads one model access group's mapping");
        }
        String mapping = product.mappingOf(p.keys().get(0));
        if (mapping == null) {
            throw new ModelException(LegendCompileException.Phase.MODEL,
                    "the data product " + p.element() + " has no model access group '" + p.keys().get(0) + "'");
        }
        return mapping;
    }

    /** The mapping {@code include dataspace path} includes: its default execution context's, named or provided. */
    private static String mappingOf(String path, Map<String, PackageableElement> byPath) {
        PackageableElement el = byPath.get(path);
        if (el == null) {
            throw new ModelException(LegendCompileException.Phase.MODEL, CompileKind.MISSING,
                    List.of("the packageable element", path));
        }
        if (!(el instanceof DataSpaceDefinition ds)) {
            throw new ModelException(LegendCompileException.Phase.MODEL,
                    CompileKind.DATA_SPACE_INCLUDE_NOT_A_DATA_SPACE, List.of(path));
        }
        String name = ds.defaultExecutionContext();
        if (name == null) {
            throw new ModelException(LegendCompileException.Phase.MODEL, CompileKind.DATA_SPACE_INCLUDE_NO_DEFAULT,
                    List.of(path));
        }
        DataSpaceDefinition.ExecutionContext context = ds.executionContexts().stream()
                .filter(c -> c.name().equals(name)).findFirst()
                .orElseThrow(() -> new ModelException(LegendCompileException.Phase.MODEL,
                        CompileKind.DATA_SPACE_DEFAULT_CONTEXT_UNKNOWN, List.of(name, path)));
        return mappingOf(ds, context, product ->
                byPath.get(product) instanceof DataProductDefinition dp ? Optional.of(dp) : Optional.empty());
    }

    /** The mapping {@code context} of {@code space} names, or its data product's. */
    public static String mappingOf(DataSpaceDefinition space, DataSpaceDefinition.ExecutionContext context,
            Function<String, Optional<DataProductDefinition>> products) {
        if (context.mapping() != null) {
            return context.mapping();
        }
        if (context.mappingProvider() != null) {
            return providedMapping(context.mappingProvider(), products);
        }
        throw new ModelException(LegendCompileException.Phase.MODEL, CompileKind.DATA_SPACE_CONTEXT_NO_MAPPING,
                List.of(context.name(), space.qualifiedName()));
    }

    private static List<MappingInclude> includesOf(PackageableElement el) {
        return switch (el) {
            case LegacyMappingDefinition md -> md.includes();
            case CleanSheetMappingDefinition md -> md.includes();
            default -> List.of();
        };
    }

    private static boolean namesDataSpace(List<MappingInclude> includes) {
        return includes.stream().anyMatch(MappingInclude::namesDataSpace);
    }
}
