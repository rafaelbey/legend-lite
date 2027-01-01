// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.edge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.error.MissingParameters;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.testing.Platform;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** {@link ExecuteInputs#boundParameters}: which parameters a lambda may be bound without a value for. */
class ExecuteInputsTest {

    private static LambdaFunction lambda(String text) {
        return (LambdaFunction) Platform.spec(text);
    }

    /** The parameter a let statement names, and whether its value is an empty collection cast to a type. */
    private static String let(ValueSpecification statement) {
        AppliedFunction let = (AppliedFunction) statement;
        assertEquals("letFunction", let.function());
        String name = ((CString) let.parameters().get(0)).value();
        boolean empty = let.parameters().get(1) instanceof AppliedFunction cast && cast.function().equals("cast")
                && cast.parameters().get(0) instanceof PureCollection c && c.values().isEmpty();
        return name + (empty ? " = empty" : " = a value");
    }

    @Test
    void aParameterThatMayBeEmptyAndHasNoValueIsEmpty() {
        LambdaFunction bound = ExecuteInputs.boundParameters(
                lambda("{p: String[0..1], ns: Integer[*]|$p->size() + $ns->size()}"), Map.of());
        assertTrue(bound.parameters().isEmpty());
        assertEquals(3, bound.body().size());
        assertEquals("p = empty", let(bound.body().get(0)));
        assertEquals("ns = empty", let(bound.body().get(1)));
    }

    @Test
    void aValueGivenIsBound_whetherOrNotTheParameterMayBeEmpty() {
        Supplier<ValueSpecification> a = () -> new AppliedFunction("letFunction",
                List.of(new CString("p"), new CString("a")));
        LambdaFunction bound = ExecuteInputs.boundParameters(lambda("{p: String[0..1]|$p->size()}"), Map.of("p", a));
        assertEquals(2, bound.body().size());
        assertEquals("p = a value", let(bound.body().get(0)));
    }

    @Test
    void onlyAParameterThatMustHaveAValueIsRefusedForHavingNone() {
        MissingParameters e = assertThrows(MissingParameters.class, () -> ExecuteInputs.boundParameters(
                lambda("{n: Integer[1], p: String[0..1], ns: Integer[1..*]|$n}"), Map.of()));
        assertEquals(List.of("n:Integer[1]", "ns:Integer[1..*]"), e.missing());
    }
}
