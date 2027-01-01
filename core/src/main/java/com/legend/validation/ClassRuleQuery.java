// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.validation;

import static com.legend.validation.DataQualityQuery.code;

import com.legend.compiler.SynthFqn;
import com.legend.compiler.element.HeldConstraint;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.Temporal;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.ConstraintReads;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.LakehouseFeature;
import com.legend.error.NotImplementedException;
import com.legend.model.DataSpaceDefinition;
import com.legend.model.FunctionBody;
import com.legend.protocol.Protocol;
import com.legend.protocol.spec.GraphFetchLiteral;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.validation.DataQualityQuery.Asked;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A data quality rule on a class, as its queries: the objects that break one of the constraints it names, each with its
 * defects, and how many break each. An object shows what the rule's tree asks for and what those constraints read of it.
 */
final class ClassRuleQuery {

    private final Protocol.PDataQualityValidation rule;
    private final SpecCompiler specs;
    /** A query's statements with everything they call written out in them. */
    private final Function<String, List<TypedSpec>> inlined;

    private ClassRuleQuery(Protocol.PDataQualityValidation rule, SpecCompiler specs, Function<String, List<TypedSpec>> inlined) {
        this.rule = rule;
        this.specs = specs;
        this.inlined = inlined;
    }

    static Asked of(Protocol.PDataQualityValidation rule, long rows, SpecCompiler specs, Function<String, List<TypedSpec>> inlined) {
        return new ClassRuleQuery(rule, specs, inlined).asked(rows);
    }

    private Asked asked(long rows) {
        String subject = rule.fetched().className();
        if (Temporal.strategyOf(specs.ctx(), subject) != null) {
            throw new NotImplementedException(LakehouseFeature.DATA_QUALITY, "the data quality rule '" + rule.qualifiedName()
                    + "' is on '" + subject + "', whose objects are asked for at a date, and lite runs none of those yet");
        }
        List<HeldConstraint> held = HeldConstraint.of(subject, specs.ctx());
        List<Named> named = rule.validationTree().constraints().stream().map(n -> new Named(n, held.stream().filter(c -> c
                .constraint().name().equals(n)).toList())).toList();
        Place at = place();
        // a query names no deployment: it is run on one, and names its mapping
        String from = specs.ctx().findDeployment(at.runtime).isPresent() ? "->withMapping(" + at.mapping + ")"
                : "->from(" + at.mapping + ", " + at.runtime + ")";
        String all = subject + ".all()" + (rule.filter() == null ? "" : "->filter(" + only(rule.filter(), subject) + ")");
        String counts = named.stream().map(n -> DataQualityQuery.counted(n.name(), all + "->filter(this|" + broken(n)
                + ")->project(~[BROKEN: this|1])")).reduce(DataQualityQuery::then).map(q -> "{|" + q + from + "}").orElse(null);
        List<String> names = named.stream().map(Named::name).toList();
        if (rows == 0) {
            if (counts == null) {
                throw new IllegalArgumentException("the data quality rule '" + rule.qualifiedName() + "' names no constraint of"
                        + " '" + subject + "', so there is nothing to count");
            }
            return new Asked(counts, names, null, at.runtime);
        }
        String tree = code(shown(subject, named));
        String objects = "{|" + all + (named.isEmpty() ? "" : "->filter(this|" + named.stream().map(this::broken)
                .collect(Collectors.joining(" || ")) + ")") + "->take(" + rows + ")->graphFetchChecked(" + tree
                + ")->serialize(" + tree + ")" + from + "}";
        return new Asked(objects, names, counts, at.runtime);
    }

    /** The rule's filter as {@code filter} takes one: an object whose Boolean is missing does not pass. */
    private String only(LambdaFunction filter, String subject) {
        boolean always = filter.body().size() == 1 && Multiplicity.Bounded.ONE.equals(specs.typeExpression(filter.body().get(0),
                Map.of(filter.parameters().get(0).name(), ExprType.one(new Type.ClassType(subject)))).info().multiplicity());
        return always ? code(filter) : "this|(" + code(filter) + ")->eval($this) == true";
    }

    /** A name the rule asks for: the constraint of that name, or each one, where the class and one above it both have one. */
    private record Named(String name, List<HeldConstraint> held) {
    }

    /** That {@code this} breaks what {@code named} is: one of them is false, or cannot be told for a value that is missing. */
    private String broken(Named named) {
        return named.held().stream().map(c -> "if(" + predicate(c) + ", |false, |true)").collect(Collectors.joining(" || "));
    }

    private String predicate(HeldConstraint held) {
        return ofThis(held.constraint().predicateFqn(), SynthFqn.constraint(held.definer(), held.constraint().name()));
    }

    /** What {@code function}, a constraint's or its message's, gives for {@code this}: by the code that its class holds, as
     *  the function {@code written}, or by the function that it names. */
    private String ofThis(String function, String written) {
        return function.equals(written) ? code(((FunctionBody.Statements) specs.ctx().findFunction(function).get(0).body()
                .orElseThrow()).statements().getLast()) : function + "($this)";
    }

    /** The rule's tree, and beside it what {@code named} read: of a derived property, what that reads. */
    private GraphFetchLiteral shown(String subject, List<Named> named) {
        List<String> values = new ArrayList<>();
        for (HeldConstraint c : named.stream().flatMap(n -> n.held().stream()).toList()) {
            values.add(predicate(c));
            c.constraint().messageFqn().ifPresent(m -> values.add(ofThis(m, SynthFqn.constraintMsg(c.definer(),
                    c.constraint().name()))));
        }
        List<TypedSpec> read = values.stream().flatMap(v -> inlined.apply("{this: " + subject + "[1]|" + v + "}").stream())
                .toList();
        GraphFetchLiteral tree = rule.fetched();
        for (List<String> path : ConstraintReads.of("this", read).paths()) {
            tree = tree.with(path);
        }
        return tree;
    }

    /** The mapping and the runtime a rule runs on. */
    private record Place(String mapping, String runtime) {
    }

    private Place place() {
        if (rule.onMappingAndRuntime()) {
            return new Place(rule.contextPath(), rule.contextSecond());
        }
        ModelContext model = specs.ctx();
        DataSpaceDefinition.ExecutionContext context = model.findDataSpace(rule.contextPath()).orElseThrow()
                .executionContexts().stream().filter(c -> c.name().equals(rule.contextSecond())).findFirst().orElseThrow();
        String mapping = context.mapping();
        String runtime = context.defaultRuntime();
        if (mapping == null || runtime == null) {
            throw new IllegalArgumentException("the data quality rule '" + rule.qualifiedName() + "' runs in the context '"
                    + context.name() + "' of '" + rule.contextPath() + "', which names no "
                    + (mapping == null ? "mapping" : "runtime"));
        }
        return new Place(mapping, runtime);
    }
}
