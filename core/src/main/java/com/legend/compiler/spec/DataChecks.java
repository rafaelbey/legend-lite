package com.legend.compiler.spec;

import com.legend.compiler.ModelBuilder;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Type;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.DataDefinition;
import com.legend.protocol.Protocol;
import com.legend.protocol.spec.PackageableElementPtr;

import java.util.List;

/**
 * The rule of a data element that types a value, legend-engine's (EmbeddedDataCompilerHelper at the pin; legend-pure
 * has no data element, so every edition holds it), held by the type-checker's compile check
 * ({@link SpecCompiler#checkEveryBody}); the data element's other rules are the model's ({@code ModelIntegrity}). A
 * model store's instances are typed, and their type is the class written for them: the class itself (legend-engine
 * compares the collection's type with the class, and asks of a subclass whether its generalizations hold the class,
 * which compares a generalization with a class and never holds), or a data element of external format data the
 * instances name.
 */
final class DataChecks {

    private DataChecks() {
    }

    /** Refuse {@code dd} where this rule refuses it. */
    static void check(DataDefinition dd, ModelBuilder model, SpecCompiler specs) {
        Protocol.PEmbeddedDataValue value = dd.body().value();
        if (value != null) {
            run(dd.qualifiedName(), value, model, specs);
        }
    }

    private static void run(String element, Protocol.PEmbeddedDataValue value, ModelBuilder model, SpecCompiler specs) {
        if (!(value instanceof Protocol.PModelStoreData store)) {
            return;
        }
        for (Protocol.PModelData data : store.modelData()) {
            switch (data) {
                case Protocol.PModelEmbeddedData embedded -> run(element, embedded.data(), model, specs);
                case Protocol.PModelInstanceData instances -> {
                    if (instances.instances() instanceof PackageableElementPtr ptr && model.findData(ptr.fullPath())
                            .map(d -> d.body().value() instanceof Protocol.PExternalFormatData).orElse(false)) {
                        continue;
                    }
                    // each instances' program judged on its own (SpecCompiler.program)
                    specs.program(() -> {
                        List<com.legend.compiler.spec.typed.TypedSpec> typed =
                                specs.typeWritten(element, instances.instances(), java.util.Map.of());
                        ExprType type = typed.get(typed.size() - 1).info();
                        if (!type.type().equals(new Type.ClassType(instances.model()))) {
                            throw new ModelException(LegendCompileException.Phase.TYPE,
                                    CompileKind.DATA_MODEL_INSTANCES_TYPE, List.of(instances.model()));
                        }
                    });
                }
            }
        }
    }
}
