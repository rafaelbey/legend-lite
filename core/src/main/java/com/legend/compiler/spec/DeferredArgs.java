package com.legend.compiler.spec;

import com.legend.platform.CoreFn;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.Type;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.ColSpec;
import com.legend.protocol.spec.ColSpecArray;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;
import java.util.List;

/**
 * DEFERRED ARGUMENTS — the arguments whose typing waits for the enclosing
 * overload to be chosen (bidirectional inference, §3.4): lambdas, colspecs
 * carrying lambdas, and {@code over(...)} windows (real pure binds their
 * {@code T} from the enclosing relation, never from the window's own
 * arguments). The syntactic-shape prefilter that narrows the candidates
 * before any deferred slot is typed lives here too (split out of Typer at
 * its 3,500-line guard, batch 5).
 */
final class DeferredArgs {

    private DeferredArgs() {
    }

    /** An argument whose typing must wait for the chosen signature: a lambda, or a
     * colspec carrying one. An EMPTY colspec array also defers — its flavor
     * (plain/Func/Agg) is nominal-only and the chosen parameter decides it
     * (legacy groupBy([], aggs, ids): a global aggregate's keys). */
    static boolean deferredArg(ValueSpecification p) {
        return p instanceof LambdaFunction
                || isLambdaCollection(p)
                // an over(...) window: its T is bound by no argument — real
                // pure infers it from the enclosing extend's relation, so it
                // types AFTER the enclosing overload is chosen, against the
                // expected _Window<T>
                || isOverCall(p)
                || (p instanceof ColSpec cs && cs.function1() != null)
                || (p instanceof ColSpecArray arr
                        && (arr.colSpecs().isEmpty()
                                || arr.colSpecs().stream()
                                        .anyMatch(c -> c.function1() != null)));
    }

    /** An {@code over(...)} window-building call (CoreFn.OVER), typed like a
     *  lambda: after the enclosing overload is chosen. */
    static boolean isOverCall(ValueSpecification p) {
        return p instanceof AppliedFunction af
                && com.legend.compiler.ResolvedNames.form(af).orElse(null) == CoreFn.OVER;
    }

    /** A NON-EMPTY collection literal of lambdas — {@code filter([t|...])} /
     * {@code project([t|...x, t|...y], names)}: pure's [f] ≡ f value
     * semantics in call position; each element types against the chosen
     * signature's function parameter. */
    static boolean isLambdaCollection(ValueSpecification p) {
        return p instanceof PureCollection pc && !pc.values().isEmpty()
                && pc.values().stream().allMatch(v -> v instanceof LambdaFunction);
    }

    /**
     * Prefilter candidates by the <em>shape</em> of the arguments typed after the overload is chosen (engine
     * dispatches its colspec overloads the same way): a function needs a function-typed parameter; {@code ~a:x|…}
     * needs {@code FuncColSpec} (or {@code AggColSpec} when it carries a reducer); the array forms need the
     * {@code …Array} classes. Value-argument scoring cannot see this, since those arguments are not yet typed.
     */
    static boolean shapesMatch(Typer t, TypedFunction c, List<Part.@com.legend.base.Nullable Slot> slots) {
        for (int i = 0; i < slots.size(); i++) {
            Part.Slot slot = slots.get(i);
            if (slot == null) {
                continue;
            }
            Type pt = c.parameters().get(i).type();
            boolean ok = switch (slot) {
                // a function that types itself (no parameter, or each annotated) also matches a bare type variable:
                // it types alone and the variable binds to its function type
                // (evaluateAndDeactivate<T|m>(var:T[m]) over {|...})
                case Part.Lambda lambda -> t.isFunctionTyped(pt)
                        || ((pt instanceof Type.TypeVar || com.legend.compiler.element.type.PlatformTypes.isAny(pt))
                                && lambda.selfTypable());
                // so does a list of them, and an Any parameter takes it (upstream's size(Any[*]) over functions)
                case Part.Lambdas lambdas -> (pt instanceof Type.TypeVar
                        || com.legend.compiler.element.type.PlatformTypes.isAny(pt))
                        && lambdas.each().stream().allMatch(Part.Lambda::selfTypable) || t.isFunctionTyped(pt);
                case Part.Window window ->
                        Typer.genericRawIs(pt, com.legend.compiler.element.type.PlatformTypes.WINDOW);
                case Part.Columns one when !one.array() -> Typer.genericRawIs(pt, one.reduces()
                        ? com.legend.compiler.element.type.PlatformTypes.AGG_COL_SPEC
                        : com.legend.compiler.element.type.PlatformTypes.FUNC_COL_SPEC);
                case Part.Columns none when none.columns().isEmpty() ->
                        Typer.genericRawIs(pt, com.legend.compiler.element.type.PlatformTypes.COL_SPEC_ARRAY)
                                || Typer.genericRawIs(pt, com.legend.compiler.element.type.PlatformTypes.FUNC_COL_SPEC_ARRAY)
                                || Typer.genericRawIs(pt, com.legend.compiler.element.type.PlatformTypes.AGG_COL_SPEC_ARRAY);
                case Part.Columns list -> Typer.genericRawIs(pt, list.reduces()
                        ? com.legend.compiler.element.type.PlatformTypes.AGG_COL_SPEC_ARRAY
                        : com.legend.compiler.element.type.PlatformTypes.FUNC_COL_SPEC_ARRAY);
            };
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /** A lambda literal that can type WITHOUT an expected signature:
     * zero-arg, or every parameter annotated (Typer's standalone arm). */
    static boolean selfTypable(LambdaFunction lf) {
        return lf.parameters().isEmpty()
                || lf.parameters().stream().allMatch(pv -> pv.type() != null);
    }

}
