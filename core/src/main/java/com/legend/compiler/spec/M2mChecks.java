package com.legend.compiler.spec;

import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.MappingExpansion;

import java.util.List;

/**
 * An M2M mapping's property mappings checked by one rule on every edition (docs/records/m2m-one-pass-2026-12-21.md):
 * each expression, typed with {@code $src} the set's source class, is of each type the mapping's record names for it
 * ({@link MappingExpansion#propertyTypings}) or a subtype of it, and the property's multiplicity subsumes its own. A
 * supertype's value is a narrowing, written explicitly ({@code ->cast(@T)}) or refused: legend-engine compiles it and
 * then cannot run it or reads a null (register m2m-narrowing-refused); legend-pure refuses it. legend-pure's own rule
 * on its edition: a value handed on to another set is of that set's source class itself. Each value is checked once,
 * where it is typed (the one pass): a set the compile check types has its values checked by the constructor's own
 * check and its handed-on values at their casts ({@link #handedOn}, from the type-checker); a set the typer refused or
 * lite cannot expand has each property's expression typed here, as a program of its own ({@link #check}).
 */
final class M2mChecks {

    private M2mChecks() {
    }

    /** Refuse the mapping's first property that breaks the rule, its refusal the mapping's, each property judged on
     *  its own ({@link SpecCompiler#program}: one the check sets aside hides no other), over the sets the compile
     *  check did not type cleanly ({@code typedWithoutRefusal}: of a function's path, whether it typed it with
     *  nothing refused; a set it typed was checked there, each value as the type-checker typed it, one pass:
     *  {@link #handedOn}). {@code engineOnlyToo}: whether this edition holds the cases legend-pure compiles, and with
     *  them legend-engine's rule of a milestoned association end ({@code ends}, the compile check's). */
    static void check(MappingExpansion record, SpecCompiler specs, boolean engineOnlyToo, MilestonedEndChecks ends,
            java.util.function.Predicate<String> typedWithoutRefusal) {
        for (MappingExpansion.PropertyTyping typing : record.propertyTypings(typedWithoutRefusal)) {
            if (typing.engineOnly() && !engineOnlyToo) {
                continue;
            }
            // each property's expression a program of its own (SpecCompiler.program)
            specs.program(() -> property(record, typing, specs, engineOnlyToo, ends));
        }
    }

    /** The rule over one of {@code record}'s property mappings, its expression typed as a program of its own. */
    private static void property(MappingExpansion record, MappingExpansion.PropertyTyping typing, SpecCompiler specs,
            boolean engineOnlyToo, MilestonedEndChecks ends) {
        ExprType typed;
        try {
            List<com.legend.compiler.spec.typed.TypedSpec> body = specs.typeProgram(typing.program());
            typed = body.get(body.size() - 1).info();
            if (engineOnlyToo) {
                // legend-engine's refusal of a milestoned association end read with no date
                ends.check(body);
            }
        } catch (LegendCompileException e) {
            throw ModelException.attributed(e, record.mappingFqn());
        }
        String actual = rawPath(typed.type());
        for (String expected : typing.types()) {
            refuse(record.mappingFqn(), typing.property(), actual, primitiveName(expected), typing.engineOnly(),
                    engineOnlyToo, specs.ctx());
        }
        Multiplicity declared = Multiplicity.from(typing.multiplicity());
        if (declared instanceof Multiplicity.Bounded d && typed.multiplicity() instanceof Multiplicity.Bounded a
                && !(a.lower() >= d.lower() && (d.upper() == null || (a.upper() != null
                        && a.upper() <= d.upper())))) {
            throw new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.M2M_PROPERTY_MULTIPLICITY,
                    List.of(record.mappingFqn(), typing.property(), d.text(), a.text()), record.mappingFqn());
        }
    }

    /** A value a model-to-model line hands on to a set: the line's {@code property} of {@code mapping}, and the classes
     *  the set builds from. {@code union}: the set is one of several. */
    record Handoff(String mapping, String property, List<String> sourceClasses, boolean union) {
        Handoff {
            sourceClasses = List.copyOf(sourceClasses);
        }
    }

    /** Whether {@code mistake} is of a value's type, which this rule refuses, and not one the load met. */
    static boolean ofAValue(ModelException mistake) {
        CompileKind kind = mistake.kind();
        return kind == CompileKind.M2M_PROPERTY_TYPE || kind == CompileKind.M2M_PROPERTY_MULTIPLICITY
                || kind == CompileKind.M2M_PROPERTY_NARROWING || kind == CompileKind.M2M_PROPERTY_NOT_THE_SOURCE;
    }

    /** A value an M2M line hands on to another set, checked where the type-checker types it (the one pass: its
     *  multiplicity the constructor's own check holds): {@code value} its type, {@code engineRules} whether this
     *  edition holds legend-engine's own checks (a union's members), else legend-pure's edition, which holds its
     *  exact source class. */
    static void handedOn(Handoff handoff, Type value, boolean engineRules,
            com.legend.compiler.element.ModelContext ctx) {
        String actual = rawPath(value);
        for (String expected : handoff.sourceClasses()) {
            refuse(handoff.mapping(), handoff.property(), actual, primitiveName(expected), handoff.union(),
                    engineRules, ctx);
        }
    }

    /** The one rule (docs/records/m2m-one-pass-2026-12-21.md): {@code actual}, a value's type, is {@code expected}
     *  or a subtype of it, on every edition; a supertype's value is a narrowing, written explicitly ({@code
     *  ->cast(@T)}): legend-engine compiles it, then cannot run it or reads a null; legend-pure refuses it. {@code
     *  engineOnly}: legend-engine's own checks, which legend-pure does not make, held where {@code engineRules}: a
     *  union's members (a dispatch by each value's class the mapping declares: a superclass's value handed to a union
     *  of its subclasses' sets is no hidden narrowing, legend-engine's testOperationWithSubtype) and an enumeration
     *  mapping's source values, by its rule (the expected type, a subtype or a supertype). On legend-pure's edition
     *  ({@code !engineRules}), its own: a value handed on to another set is of that set's source class itself. */
    private static void refuse(String mapping, String property, @com.legend.base.Nullable String actual,
            String expected, boolean engineOnly, boolean engineRules, com.legend.compiler.element.ModelContext ctx) {
        if (actual == null || actual.equals(expected)) {
            return;
        }
        CompileKind refused = null;
        if (engineOnly) {
            if (engineRules && !subtype(actual, expected, ctx) && !subtype(expected, actual, ctx)) {
                refused = CompileKind.M2M_PROPERTY_TYPE;
            }
        } else if (!engineRules && ctx.findClass(expected).isPresent()) {
            throw new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.M2M_PROPERTY_NOT_THE_SOURCE,
                    List.of(mapping, property, expected, actual), mapping);
        } else if (subtype(expected, actual, ctx)) {
            refused = CompileKind.M2M_PROPERTY_NARROWING;
        } else if (!subtype(actual, expected, ctx)) {
            refused = CompileKind.M2M_PROPERTY_TYPE;
        }
        if (refused != null) {
            throw new ModelException(LegendCompileException.Phase.MAPPING, refused,
                    List.of(mapping, property, actual, expected), mapping);
        }
    }

    /** A type's raw path as legend-engine's getTypeFullPath prints it: a primitive by its name, a class or an
     *  enumeration by its path; null for a type no path names (a function, a relation). */
    private static @com.legend.base.Nullable String rawPath(Type t) {
        return switch (t) {
            case Type.Primitive p -> p.typeName();
            case Type.ClassType c -> primitiveName(c.fqn());
            case Type.EnumType e -> e.fqn();
            case Type.GenericType g -> primitiveName(g.rawFqn());
            default -> null;
        };
    }

    /** A primitive's path as its name (legend-engine prints {@code String}, never its package); any other path, and a
     *  bare name, as it is: one lookup by the declaration's path and no string built (asked of every value handed on,
     *  the one pass's hot path). */
    private static String primitiveName(String path) {
        Type.Primitive declared = Type.Primitive.findByFqn(path).orElse(null);
        return declared != null && declared.qualifiedName().equals(path) ? declared.typeName() : path;
    }

    /** The primitive named {@code name}, or null. */
    private static Type.@com.legend.base.Nullable Primitive primitive(String name) {
        for (Type.Primitive p : Type.Primitive.values()) {
            if (p.typeName().equals(name)) {
                return p;
            }
        }
        return null;
    }

    /** Pure's generalizations among the primitives: each number is a Number, each date a Date. */
    private static boolean primitiveSubtype(Type.Primitive child, Type.Primitive parent) {
        return child == parent
                || parent == Type.Primitive.NUMBER && child.isNumeric()
                || parent == Type.Primitive.DATE && (child == Type.Primitive.STRICT_DATE
                        || child == Type.Primitive.DATE_TIME || child == Type.Primitive.LATEST_DATE);
    }

    /** Whether {@code child} is {@code parent} or a subtype of it (Pure's Type.subTypeOf: a primitive's
     *  generalizations, a class's, Any above all and Nil below). */
    private static boolean subtype(String child, String parent, com.legend.compiler.element.ModelContext ctx) {
        if ("Any".equals(parent) || PlatformTypes.ANY.equals(parent) || "Nil".equals(child)
                || PlatformTypes.NIL.equals(child)) {
            return true;
        }
        Type.Primitive c = primitive(child);
        Type.Primitive p = primitive(parent);
        if (c != null && p != null) {
            return primitiveSubtype(c, p);
        }
        return c == null && p == null && ctx.isSubtype(child, parent);
    }
}
