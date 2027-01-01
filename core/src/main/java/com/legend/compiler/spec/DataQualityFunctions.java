// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.compiler.NameResolver;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.TypeInferenceException;
import com.legend.platform.CoreFn;
import com.legend.protocol.spec.AppliedFunction;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * What a data quality rule is written with, legend-engine's functions of {@code meta::external::dataquality}: each is
 * typed as the calls its body makes there, over arguments its signature has checked, so nothing after the typer knows
 * them. A row whose column has no value is one of {@code rowsWithEmptyColumn}'s alone: every other one tells rows apart
 * by the value they have.
 */
final class DataQualityFunctions {

    /** The row of a filter written here: a name no code can write. */
    private static final String ROW = "__dq_row";

    private DataQualityFunctions() {
    }

    static TypedSpec check(Typer t, CoreFn function, AppliedFunction af, Env env) {
        Application a = t.checkGeneric(af, env);
        return switch (function) {
            case RELATION_EMPTY -> rows(t, a, "equal", ZERO, env);
            case RELATION_NOT_EMPTY -> rows(t, a, "greaterThan", ZERO, env);
            case ROW_COUNT_EQUAL -> rows(t, a, "equal", a.args().get(1), env);
            case ROW_COUNT_GREATER_THAN -> rows(t, a, "greaterThan", a.args().get(1), env);
            case ROW_COUNT_GREATER_THAN_EQUAL -> rows(t, a, "greaterThanEqual", a.args().get(1), env);
            case ROW_COUNT_LOWER_THAN -> rows(t, a, "lessThan", a.args().get(1), env);
            case ROW_COUNT_LOWER_THAN_EQUAL -> rows(t, a, "lessThanEqual", a.args().get(1), env);
            case ROWS_WITH_EMPTY_COLUMN -> where(t, a, c -> call(t, env, "isEmpty", c));
            case ROWS_WITH_NON_EMPTY_COLUMN -> where(t, a, c -> call(t, env, "isNotEmpty", c));
            case ROWS_WITH_NEGATIVE_VALUE -> where(t, a, c -> call(t, env, "lessThan", c, ZERO));
            case ROWS_WITH_VALUE_OUTSIDE_RANGE -> where(t, a, c -> call(t, env, "or",
                    call(t, env, "lessThan", c, a.args().get(2)), call(t, env, "greaterThan", c, a.args().get(3))));
            case ROWS_WITH_COLUMN_LONGER_THAN -> where(t, a, c -> call(t, env, "greaterThan",
                    call(t, env, "length", one(t, c, env)), a.args().get(2)));
            case ROWS_WITH_COLUMN_DIFFERS_FROM_PATTERN -> where(t, a, c -> call(t, env, "not",
                    call(t, env, "matches", one(t, c, env), a.args().get(2))));
            case ASSERT_RELATION_EMPTY -> call(t, env, "assert", rows(t, a, "equal", ZERO, env), call(t, env,
                    "toString", SelectChecker.of(application(t, "select", a.args().get(0), a.args().get(1)))));
            case ASSERT_RELATION_NOT_EMPTY -> call(t, env, "assert", rows(t, a, "greaterThan", ZERO, env));
            default -> throw new IllegalStateException(function + " is no function of a data quality rule");
        };
    }

    private static final TypedSpec ZERO = new TypedCInteger(0L, ExprType.one(Type.Primitive.INTEGER));

    /** The relation's number of rows, compared with {@code number}. */
    private static TypedSpec rows(Typer t, Application a, String comparison, TypedSpec number, Env env) {
        return call(t, env, comparison, call(t, env, "size", a.args().get(0)), number);
    }

    /** The relation's rows of which {@code holds}, asked of the column the call names. */
    private static TypedSpec where(Typer t, Application a, UnaryOperator<TypedSpec> holds) {
        TypedSpec relation = a.args().get(0);
        Type.RelationType row = Type.relationSchema(relation.info().type());
        if (row == null) {
            throw new TypeInferenceException("'" + a.chosen().qualifiedName() + "' reads a column of its relation, and"
                    + " the columns of a " + relation.info().type().typeName() + " are not known");
        }
        TypedSpec column = t.rowColumn(new TypedVariable(ROW, ExprType.one(row)), row, Args.colSpecName(a.args().get(1)));
        ExprType yes = ExprType.one(Type.Primitive.BOOLEAN);
        return new TypedFilter(relation, new TypedLambda(List.of(ROW), List.of(holds.apply(column)), ExprType.one(
                new Type.FunctionType(List.of(new Type.Param(row, Multiplicity.Bounded.ONE)),
                        new Type.Param(yes.type(), yes.multiplicity())))), a.out(), TypedFilter.Stamp.NONE);
    }

    /** {@code column} where its function takes one value; a row without one is no row the function is true of. */
    private static TypedSpec one(Typer t, TypedSpec column, Env env) {
        return column.info().multiplicity().equals(Multiplicity.Bounded.ONE) ? column : call(t, env, "toOne", column);
    }

    /** The platform's function {@code name} called over {@code arguments}, typed already, its overload and what the
     *  code's edition means by it chosen as a written call's are. */
    private static TypedSpec call(Typer t, Env env, String name, TypedSpec... arguments) {
        return t.applied(application(t, name, arguments), env);
    }

    private static Application application(Typer t, String name, TypedSpec... arguments) {
        NameResolver.CallNames named = NameResolver.builtCallNames(name, arguments.length);
        return t.checkGenericTyped(named.function(), named.referents(), List.of(arguments));
    }
}
