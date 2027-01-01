package com.legend.compiler.spec;

import com.legend.compiler.ModelBuilder;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.Type;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.ClassMapping;
import com.legend.model.LegacyMappingDefinition;

import java.util.List;

/**
 * A relation-function set's rules that type a value, held by the type-checker's compile check
 * ({@link SpecCompiler#checkEveryBody}): its primary key as legend-engine's third pass checks it
 * (ClassMappingThirdPassBuilder at the pin: each column the set's {@code ~primaryKey} names is one its function's
 * relation returns, its function typed), then what the writing of its function found of its lines ({@link
 * RelationLines}). The set's other rules are the model's ({@code ModelIntegrity}).
 */
final class RelationFunctionChecks {

    private RelationFunctionChecks() {
    }

    /** Refuse {@code md}'s first relation-function set whose primary key names a column its relation lacks, then its
     *  first property whose line's multiplicity the property's does not subsume. {@code functions}: those of the
     *  mapping's functions at a path that this check types. */
    static void check(LegacyMappingDefinition md, @com.legend.base.Nullable com.legend.model.MappingExpansion record,
            ModelBuilder model, SpecCompiler specs, java.util.function.Function<String, List<TypedFunction>> functions) {
        for (ClassMapping cm : md.classMappings()) {
            if (cm instanceof ClassMapping.RelationFunction rf && !rf.primaryKey().isEmpty()) {
                // each set's key, and each property below, a program of its own (SpecCompiler.program)
                specs.program(() -> primaryKey(rf, md, model, specs));
            }
        }
        if (record == null) {
            return;
        }
        for (String path : record.relationFunctions()) {
            for (TypedFunction set : functions.apply(path)) {
                RelationLines lines = specs.relationLines(set);
                if (lines != null) {
                    lines.rules().forEach(specs::program);
                }
            }
        }
    }

    /** Each column {@code rf}'s {@code ~primaryKey} names is one its function's relation returns, its function typed
     *  (legend-engine's ClassMappingThirdPassBuilder). */
    private static void primaryKey(ClassMapping.RelationFunction rf, LegacyMappingDefinition md, ModelBuilder model,
            SpecCompiler specs) {
        List<Type.Column> columns;
        String functionName;
        try {
            if (rf.funcRef() == null) {
                List<com.legend.compiler.spec.typed.TypedSpec> body =
                        specs.typeQueryBody(java.util.Objects.requireNonNull(rf.inlineSource()));
                columns = columns(body.get(body.size() - 1).info().type());
                functionName = "";
            } else {
                TypedFunction fn = function(rf.funcRef(), model, specs);
                if (fn == null) {
                    // a function the model lacks: the model's own refusal
                    return;
                }
                List<com.legend.compiler.spec.typed.TypedSpec> body = specs.compile(fn).body();
                columns = columns(body.get(body.size() - 1).info().type());
                functionName = com.legend.protocol.Protocol.splitFqn(fn.qualifiedName())[1];
            }
        } catch (LegendCompileException e) {
            // the function's own refusal, which the compile check reports at the function
            return;
        }
        String id = com.legend.model.SetId.of(rf);
        if (columns.isEmpty()) {
            throw new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.RELATION_FUNCTION_NO_COLUMNS,
                    List.of(functionName), md.qualifiedName());
        }
        for (String key : rf.primaryKey()) {
            if (columns.stream().noneMatch(c -> c.name().equals(key))) {
                throw new ModelException(LegendCompileException.Phase.MAPPING,
                        CompileKind.RELATION_FUNCTION_PRIMARY_KEY, List.of(key, id, md.qualifiedName(),
                                String.join(", ", columns.stream().map(Type.Column::name).toList())),
                        md.qualifiedName());
            }
        }
    }

    /** The function {@code ref} names, by path or by signature id, or null. */
    private static @com.legend.base.Nullable TypedFunction function(String ref, ModelBuilder model,
            SpecCompiler specs) {
        List<com.legend.model.Function> found = model.findFunction(ref);
        if (found.isEmpty()) {
            found = model.findFunctionById(ref);
        }
        if (found.size() != 1) {
            return null;
        }
        com.legend.model.Function definition = found.get(0);
        for (TypedFunction tf : specs.ctx().findFunction(definition.qualifiedName())) {
            if (tf.definition() == definition) {
                return tf;
            }
        }
        return null;
    }

    /** A relation type's columns; none for any other type. */
    private static List<Type.Column> columns(Type t) {
        if (t instanceof Type.GenericType g && g.arguments().size() == 1
                && g.arguments().get(0) instanceof Type.RelationType r) {
            return r.columns();
        }
        return t instanceof Type.RelationType r ? r.columns() : List.of();
    }
}
