package com.legend.compiler.spec;

import com.legend.builtin.EngineHandlers;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.TypedClass;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.protocol.spec.AppliedFunction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * legend-engine's overloads of a function that the platform does not carry, matched to a call no overload the platform
 * carries accepts ({@link EngineHandlers#undeclaredAt}). Where one of them takes the call's arguments, the call may be
 * valid in legend-engine, and lite cannot type it because it does not carry that overload yet: lite's gap, never the
 * model's error (the ruling {@code docs/decisions/check-what-is-asked.md}: lite's own gaps fail no compile, in any
 * edition, and the first query that reaches one is refused). Where none takes them, the refusal stands: the call is
 * wrong in legend-engine too.
 *
 * <p>An argument fits a parameter as the id writes it: its type, or one of its supertypes, written as an id writes a
 * type ({@link com.legend.model.SignatureMangle#typeSegment}), is the parameter's (a type parameter's letter, and
 * {@code Any}, take any type); a lambda or a column spec written in place takes a function's or a column spec's type,
 * which the overload would give it; its multiplicity lies within the parameter's. A registry id names a type by its
 * simple name alone, and legend-engine's handlers match an argument to it by that name too ({@code Handlers.java}:
 * {@code typeOne(ps.get(0), "Integer")} for {@code dayOfWeek_Integer_1__DayOfWeek_1_}, {@code
 * "TabularDataSet".equals(ps.get(0)._genericType()._rawType()._name())} for TDS functions): the same rule, never a
 * lookup of an element by its simple name. Until 2026-12-21 the gap was decided by the name and the arity alone: an
 * undeclared overload beside a declared one ({@code dayOfWeek(Integer)} beside {@code dayOfWeek(Date)}) was never
 * asked, and a call of the wrong types to a function lite lacks was taken for the gap (PR #407's third audit, its
 * must-fix A' and should-fix S2).
 *
 * <p>The registry is asked only where the call's own binding fails: no overload the platform carries at the call's
 * arity and shapes, or none whose parameters its values fit. Never where a candidate fails typing a lambda it is
 * handed: that error is the lambda's own, the model's or lite's (PR #407's fourth audit, its must-fix M4).
 */
final class UpstreamOverloads {

    private UpstreamOverloads() {
    }

    /** An argument as matching reads it: its type and multiplicity, or a function value written in place (a lambda, a
     *  column spec), which the overload it is passed to types. */
    record Arg(@com.legend.base.Nullable ExprType typed) {
        static Arg of(ExprType typed) {
            return new Arg(typed);
        }

        static final Arg WRITTEN_FUNCTION = new Arg(null);
    }

    /** The parameter types a function value written in place takes: a function's and a column spec's. */
    private static final Set<String> FUNCTION_TYPES = Set.of("Function", "FunctionDefinition", "LambdaFunction",
            "ColSpec", "ColSpecArray", "FuncColSpec", "FuncColSpecArray", "AggColSpec", "AggColSpecArray");

    /** The ids of legend-engine's overloads of {@code af}'s function, at its arity, the platform does not carry and
     *  {@code args} fit; empty: none. */
    static List<String> accepting(ModelContext ctx, String function, List<Arg> args) {
        List<String> out = new ArrayList<>();
        for (EngineHandlers.Undeclared u : EngineHandlers.undeclaredAt(function, args.size())) {
            boolean fits = true;
            for (int i = 0; i < args.size() && fits; i++) {
                fits = fits(ctx, u.parameters().get(i), args.get(i));
            }
            if (fits) {
                out.add(u.id());
            }
        }
        return out;
    }

    /** {@code refusal}, unless legend-engine has an overload of {@code function} the platform does not carry and
     *  {@code args} fit: then lite's gap. The gap carries no cause: the compile check reads a chain's innermost
     *  classified cause, and the refusal beneath is the very error this decides is none. */
    static RuntimeException refusalOrGap(ModelContext ctx, String function, List<Arg> args,
            RuntimeException refusal) {
        List<String> upstream = accepting(ctx, function, args);
        if (upstream.isEmpty()) {
            return refusal;
        }
        return new com.legend.error.NotImplementedException("'" + function + "' with " + args.size()
                + " argument(s) is legend-engine's " + String.join(", ", upstream)
                + ", which the platform does not carry yet");
    }

    private static boolean fits(ModelContext ctx, EngineHandlers.Parameter p, Arg arg) {
        boolean anyType = p.type().length() == 1 && Character.isUpperCase(p.type().charAt(0))
                || p.type().equals("Any");
        if (arg.typed() == null) {
            return anyType || FUNCTION_TYPES.contains(p.type());
        }
        Set<String> names = namesOf(ctx, arg.typed().type());
        return (anyType || names.contains(NIL_FITS_ALL) || names.contains(p.type()))
                && multiplicityFits(p, arg.typed().multiplicity());
    }

    private static boolean multiplicityFits(EngineHandlers.Parameter p, Multiplicity m) {
        if (p.anyMultiplicity()) {
            return true;
        }
        if (!(m instanceof Multiplicity.Bounded b)) {
            // a multiplicity parameter's argument: only a parameter that takes any fits it for certain
            return p.lower() == 0 && p.upper() == null;
        }
        if (b.lower() < p.lower()) {
            return false;
        }
        Integer upper = p.upper();
        return upper == null || b.upper() != null && b.upper() <= upper;
    }

    /** {@code t} and every type above it, each written as an id writes a type. */
    private static Set<String> namesOf(ModelContext ctx, Type t) {
        Set<String> names = new HashSet<>();
        names.add("Any");
        switch (t) {
            case Type.Primitive p -> {
                names.add(p.typeName());
                if (p.isNumeric() && p != Type.Primitive.NUMBER) {
                    names.add("Number");
                }
                if (p == Type.Primitive.STRICT_DATE || p == Type.Primitive.DATE_TIME
                        || p == Type.Primitive.LATEST_DATE) {
                    names.add("Date");
                }
            }
            case Type.PrecisionDecimal d -> {
                names.add("Decimal");
                names.add("Number");
            }
            case Type.ClassType c -> classNames(ctx, c.fqn(), names);
            case Type.EnumType e -> {
                names.add(com.legend.model.SignatureMangle.typeSegment(e.fqn()));
                names.add("Enum");
            }
            case Type.GenericType g -> {
                classNames(ctx, g.rawFqn(), names);
                if (Type.isLegacyTds(g)) {
                    // a legacy TDS is a table in lite (the TDS erasure's Model B): a Relation's names too
                    classNames(ctx, com.legend.compiler.element.type.PlatformTypes.RELATION, names);
                }
            }
            case Type.RelationType r -> names.add("Relation");
            case Type.FunctionType f -> {
                names.add("Function");
                names.add("FunctionDefinition");
                names.add("LambdaFunction");
            }
            case Type.TypeVar v -> { }
            case Type.SchemaAlgebra a -> names.add("Relation");
        }
        return names;
    }

    /** Into {@code names}, the class {@code fqn} and every class above it, each written as an id writes a type; for the
     *  bottom type, {@code Nil}, every name (the empty collection fits any parameter). */
    private static void classNames(ModelContext ctx, String fqn, Set<String> names) {
        Deque<String> work = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        work.add(fqn);
        while (!work.isEmpty()) {
            String f = work.poll();
            if (!seen.add(f)) {
                continue;
            }
            names.add(com.legend.model.SignatureMangle.typeSegment(f));
            work.addAll(ctx.findClass(f).map(TypedClass::superClassFqns).orElse(List.of()));
        }
        if (fqn.equals(PlatformTypes.NIL)) {
            names.add(NIL_FITS_ALL);
        }
    }

    /** The mark {@link #namesOf} leaves for the bottom type, which fits every parameter type. */
    private static final String NIL_FITS_ALL = "\u0000Nil";

}
