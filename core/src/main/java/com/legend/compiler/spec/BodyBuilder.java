// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.base.Nullable;
import com.legend.builtin.NativeFn;
import com.legend.builtin.Pure;
import com.legend.compiler.NameResolver;
import com.legend.compiler.ResolvedNames;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.Evaluation;
import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedCBoolean;
import com.legend.compiler.spec.typed.TypedCFloat;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedExtend;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedGroupBy;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedRefusal;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedUserCall;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.NotImplementedException;
import com.legend.error.TypeInferenceException;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.ClassDefinition;
import com.legend.platform.CoreFn;
import com.legend.protocol.Multiplicity;
import com.legend.protocol.TypeExpression;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import static com.legend.compiler.element.type.Multiplicity.Bounded.ONE;
import static com.legend.compiler.element.type.Multiplicity.Bounded.ZERO_MANY;

/**
 * What the body of a function a mapping generates is written with ({@link BodyWriter}): one operation for each thing a
 * body can hold, given parts that are typed and answering what it makes of them, typed by the one rule of its kind.
 *
 * <p>The writing hands on what an operation answers and never looks inside it. A function of a row is given as one, and
 * is asked once, of a row whose type is known.
 */
public final class BodyBuilder {

    private final Typer t;
    /** The function's own scope: its parameters. The rows that a function written here reads are no part of it. */
    private final Env env;
    private final @Nullable Left before;
    private final java.util.function.Consumer<Left> left;

    /** What the writing of one body leaves for those written after it ({@link BodyWriter#after}), or for a rule the
     *  body answers ({@link #condition}): {@code parts}, its writer's own, and what was noted of the body they are
     *  of. */
    record Left(Object parts, Set<BodyNote> notes) {
    }

    /** For a body no other is written after. */
    BodyBuilder(Typer t, Env env) {
        this(t, env, null, parts -> { });
    }

    /** {@code before}: what the body this one is written after left; {@code left}: takes what this one leaves. */
    BodyBuilder(Typer t, Env env, @Nullable Left before, java.util.function.Consumer<Left> left) {
        this.t = t;
        this.env = env;
        this.before = before;
        this.left = left;
        if (before != null) {
            before.notes().forEach(t::note);
        }
    }

    /** What the body this one is written after left; null where it is written after none, or nothing was left. */
    public @Nullable Object before() {
        return before == null ? null : before.parts();
    }

    /** Leaves {@code parts}, now written, for the bodies written after this one or for a rule this one answers. */
    public void leave(Object parts) {
        left.accept(new Left(parts, t.notes()));
    }

    /** Takes what is found of the lines of a relation-function set of {@code mapping}, now to be written. */
    public RelationLines relationLines(String mapping) {
        RelationLines lines = new RelationLines(mapping);
        leave(lines);
        return lines;
    }

    // =====================================================================
    //  Rows
    // =====================================================================

    /** The rows of {@code store}'s {@code table}. */
    public TypedSpec table(String store, String table) {
        return TableReferenceChecker.check(t, TableReferenceChecker.named(store, null, table));
    }

    /** Every instance of {@code classFqn}. */
    public TypedSpec extent(String classFqn) {
        TypedSpec extent = GetAllChecker.extent(t, classFqn);
        return extent != null ? extent : GetAllChecker.of(applied("getAll", t.classReference(classFqn)));
    }

    /** What the generated function {@code fqn} answers: a set's instances, a view's rows. */
    public TypedSpec function(String fqn) {
        return exact(fqn);
    }

    /** The rows, or the values, that {@code condition} keeps. */
    public TypedSpec filter(TypedSpec rows, String row, UnaryOperator<TypedSpec> condition) {
        TypedVariable each = each(rows, row);
        TypedLambda holds = holds(List.of(each), condition.apply(each));
        return new TypedFilter(rows, holds, each.info().type() instanceof Type.RelationType of
                ? ExprType.one(Type.relation(of)) : new ExprType(rows.info().type(), ZERO_MANY), TypedFilter.Stamp.NONE);
    }

    /** What {@code value} answers for each. */
    public TypedSpec map(TypedSpec rows, String row, UnaryOperator<TypedSpec> value) {
        TypedVariable each = each(rows, row);
        TypedSpec made = value.apply(each);
        return each.info().type() instanceof Type.RelationType || rows.info().multiplicity().equals(ZERO_MANY)
                ? MapChecker.ofRows(rows, function(each, made))
                : MapChecker.of(t, applied("map", List.of(rows), new Part.Lambda(1, false, BodyBuilder::untyped,
                        against(List.of(each), made))));
    }

    /** The rows made of {@code columns}. */
    public TypedSpec project(TypedSpec rows, String row, Function<TypedSpec, List<Column>> columns) {
        return ProjectChecker.of(applied("project", List.of(rows), columns(rows, row, columns)), Map.of());
    }

    /** The rows with {@code columns} beside their own. */
    public TypedSpec extend(TypedSpec rows, String row, Function<TypedSpec, List<Column>> columns) {
        Application extended = applied("extend", List.of(rows), columns(rows, row, columns));
        return new TypedExtend(extended.args().get(0), Args.funcCols(extended.args().get(1)), extended.out());
    }

    /** The rows' {@code columns} alone. */
    public TypedSpec select(TypedSpec rows, List<String> columns) {
        return SelectChecker.of(applied("select", rows, t.colSpecsNamed(columns, at -> false)));
    }

    /** Each row once. */
    public TypedSpec distinct(TypedSpec rows) {
        return DistinctChecker.of(t, applied("distinct", rows));
    }

    /** The rows told apart by {@code columns}. */
    public TypedSpec distinct(TypedSpec rows, List<String> columns) {
        return DistinctChecker.of(t, applied("distinct", rows, t.colSpecsNamed(columns, at -> false)));
    }

    /** The rows of both. */
    public TypedSpec concatenate(TypedSpec first, TypedSpec second) {
        return call("concatenate", first, second);
    }

    /** One row for each group of the rows that agree on {@code keys}: its keys, then what the group holds beside
     *  them. */
    public TypedSpec groupBy(TypedSpec rows, String row, Function<TypedSpec, Grouping> grouping) {
        TypedVariable each = rowOf(rows, row);
        Grouping written = grouping.apply(each);
        List<Type.Column> held = new ArrayList<>(written.keys().size());
        List<TypedGroupBy.GroupKey> by = new ArrayList<>(written.keys().size());
        Set<String> seen = new HashSet<>();
        for (Column key : written.keys()) {
            Overloads.requireOnce(seen, key.name());
            by.add(new TypedGroupBy.GroupKey(key.name(), Optional.of(function(each, key.value()))));
            held.add(holding(key.name(), key.value()));
        }
        List<Type.Column> made = new ArrayList<>(written.aggregates().size());
        List<TypedAggCol> reduced = new ArrayList<>(written.aggregates().size());
        seen.clear();
        for (Aggregate aggregate : written.aggregates()) {
            Overloads.requireOnce(seen, aggregate.name());
            TypedVariable taken = taken(aggregate);
            TypedSpec one = aggregate.reduced().apply(taken);
            reduced.add(new TypedAggCol(aggregate.name(), function(each, aggregate.of()),
                    t.functionOf(List.of(taken), one, Overloads.AT_MOST_ONE), List.of()));
            made.add(holding(aggregate.name(), one));
        }
        return new TypedGroupBy(rows, by, reduced, ExprType.one(Type.relation(InferenceKernel.union(
                new Type.RelationType(held), new Type.RelationType(made)))));
    }

    /** One row for all the rows. */
    public TypedSpec aggregate(TypedSpec rows, String row, Function<TypedSpec, List<Aggregate>> aggregates) {
        TypedVariable each = rowOf(rows, row);
        List<Part.Column> parts = new ArrayList<>();
        for (Aggregate aggregate : aggregates.apply(each)) {
            TypedVariable taken = taken(aggregate);
            parts.add(new Part.Column(aggregate.name(), against(List.of(each), aggregate.of()),
                    against(List.of(taken), aggregate.reduced().apply(taken))));
        }
        return AggregateChecker.of(applied("aggregate", List.of(rows), listed(parts)));
    }

    /**
     * The rows with the row of {@code joined} each meets beside them, under the name {@code slot}.
     *
     * @param frame the name the joined rows are read under in the database, where it is not their own
     */
    public TypedSpec join(TypedSpec rows, String slot, @Nullable String frame, TypedSpec joined,
            BinaryOperator<TypedSpec> on) {
        return JoinChecker.beside(rows, slot, frame, joined, over("s", "t", on));
    }

    /**
     * The rows with the instances of {@code classFqn} each is linked to beside them, under the name {@code slot}.
     *
     * @param through the rows {@code classFqn}'s instances are made of
     * @param setId the set they are made by, where it is not the class's own
     */
    public TypedSpec navigate(TypedSpec rows, String slot, String classFqn, TypedSpec through,
            BinaryOperator<TypedSpec> on, @Nullable String setId) {
        return NavigateChecker.linked(rows, slot, null, setId, extent(classFqn), through, over("s", "t", on));
    }

    /** {@link #navigate} to the instances of several sets, each by a route of its own. */
    public TypedSpec navigate(TypedSpec rows, String slot, String classFqn, List<Route> routes) {
        Type.RelationType row = InferenceKernel.rowOf(rows);
        // every condition first: what lite cannot write of one refuses the link, a set that is not there the function
        List<TypedLambda> conditions = new ArrayList<>(routes.size());
        for (Route route : routes) {
            conditions.add(over("s", "t", route.on()).over(row, InferenceKernel.rowOf(route.through())));
        }
        List<NavigateChecker.Way> ways = new ArrayList<>(routes.size());
        for (int i = 0; i < routes.size(); i++) {
            Route route = routes.get(i);
            // the set a way goes to, named by its function: no evaluation of it, so none to tell from another
            TypedSpec set = plain(route.function(), List.of(), List.of());
            ways.add(new NavigateChecker.Way(set, route.through(), conditions.get(i)));
        }
        return NavigateChecker.linkedBy(t, rows, slot, null, extent(classFqn), ways);
    }

    /**
     * What the function of an association over tables says: which rows of {@code firstRows}, of the end the function's
     * first parameter is, go with which of {@code secondRows}.
     */
    public TypedSpec linked(TypedSpec firstRows, TypedSpec secondRows, BinaryOperator<TypedSpec> on) {
        List<TypedSpec> args = List.of(parameter("a"), parameter("b"), firstRows, secondRows,
                over("srcRow", "tgtRow", on).over(InferenceKernel.rowOf(firstRows), InferenceKernel.rowOf(secondRows)));
        TypedFunction association = t.functionCandidates(Pure.Lite.LEGACY_ASSOC_PREDICATE, List.of()).get(0);
        return t.applied(new Application(association, args, ExprType.one(Type.Primitive.BOOLEAN)), env);
    }

    /** A column of rows being made. */
    public record Column(String name, TypedSpec value) {
    }

    /** A column of a group: what it takes of each row, and what it makes of what it took. */
    public record Aggregate(String name, TypedSpec of, UnaryOperator<TypedSpec> reduced) {
    }

    /** What rows are grouped by, and what each group holds beside it. */
    public record Grouping(List<Column> keys, List<Aggregate> aggregates) {
    }

    /**
     * A way to the instances one set makes, of {@link #navigate(TypedSpec, String, String, List)}.
     *
     * @param function the set's function
     * @param through the rows its instances are made of
     */
    public record Route(String function, TypedSpec through, BinaryOperator<TypedSpec> on) {
    }

    // =====================================================================
    //  Values
    // =====================================================================

    /** A parameter of the function. */
    public TypedSpec parameter(String name) {
        return new TypedVariable(name, env.lookup(name).orElseThrow(
                () -> new IllegalStateException("a generated function has no parameter '" + name + "'")));
    }

    /** {@code from}'s column, slot or property {@code name}. */
    public TypedSpec read(TypedSpec from, String name) {
        return t.memberOf(from, name);
    }

    /** The property {@code name} that the set {@code object} is of maps for itself alone, declared of {@code type} and
     *  {@code multiplicity}. */
    public TypedSpec ownRead(TypedSpec object, String name, TypeExpression type, Multiplicity multiplicity) {
        return new TypedPropertyAccess(object, name, t.declared(type, multiplicity));
    }

    /** {@code value}, taken as exactly one. */
    public TypedSpec one(TypedSpec value) {
        return t.trusted(value);
    }

    public TypedSpec text(String value) {
        return new TypedCString(value, ExprType.one(Type.Primitive.STRING));
    }

    public TypedSpec whole(Number value) {
        return new TypedCInteger(value, ExprType.one(Type.Primitive.INTEGER));
    }

    public TypedSpec real(double value) {
        return new TypedCFloat(value, null, ExprType.one(Type.Primitive.FLOAT));
    }

    public TypedSpec truth(boolean value) {
        return new TypedCBoolean(value, ExprType.one(Type.Primitive.BOOLEAN));
    }

    /** The value {@code value} of the enumeration {@code enumFqn}. */
    public TypedSpec enumValue(String enumFqn, String value) {
        return t.enumValue(enumFqn, value);
    }

    /** No value. */
    public TypedSpec none() {
        return many(List.of());
    }

    public TypedSpec many(List<TypedSpec> values) {
        return t.collectionOf(values.size(), values::get);
    }

    /** A platform function by its bare name. */
    public TypedSpec call(String name, TypedSpec... args) {
        return call(name, List.of(args));
    }

    public TypedSpec call(String name, List<TypedSpec> args) {
        NameResolver.CallNames named = NameResolver.builtCallNames(name, args.size());
        return among(named.function(), named.referents(), args);
    }

    /** The function {@code fqn}. */
    public TypedSpec exact(String fqn, TypedSpec... args) {
        return exact(fqn, List.of(args));
    }

    public TypedSpec exact(String fqn, List<TypedSpec> args) {
        return among(fqn, List.of(), args);
    }

    /** The function {@code name} means here, one of {@code candidates}. */
    public TypedSpec among(String name, List<String> candidates, List<TypedSpec> args) {
        Optional<CoreFn> form = ResolvedNames.form(name, candidates);
        TypedSpec value = form.isPresent() ? form(form.get(), name, candidates, args) : plain(name, candidates, args);
        // each call of a function of the model is an evaluation of its own
        return value instanceof TypedUserCall call && call.origin() == null ? call.withOrigin(new Object()) : value;
    }

    /** An operator between {@code operands}, one of {@code candidates}. */
    public TypedSpec runAmong(String operator, List<String> candidates, List<TypedSpec> operands) {
        return among(operator, candidates, List.of(many(operands)));
    }

    /** An operator between {@code operands}, by its bare name. */
    public TypedSpec run(String operator, TypedSpec... operands) {
        return run(operator, List.of(operands));
    }

    public TypedSpec run(String operator, List<TypedSpec> operands) {
        return call(operator, many(operands));
    }

    /** {@code then} where {@code condition} holds, else {@code otherwise}. */
    public TypedSpec choice(TypedSpec condition, TypedSpec then, TypedSpec otherwise) {
        NameResolver.CallNames named = NameResolver.builtCallNames("if", 3);
        return IfChecker.of(t, IfChecker.condition(t, condition,
                t.functionCandidates(named.function(), named.referents())), then, Optional.of(otherwise));
    }

    /** {@link #choice}, which raises {@code message} where {@code condition} is not; {@code instance}: a value of the
     *  type it would have. */
    public TypedSpec choiceOrRaise(TypedSpec condition, TypedSpec then, String message, TypedSpec instance) {
        return choice(condition, then, java.util.Objects.requireNonNull(IfChecker.failThenValue(
                List.of(call("fail", text(message)), instance)), "a failure and then a value"));
    }

    /** {@code value} cast to {@code type}. */
    public TypedSpec cast(TypedSpec value, String type) {
        return call("cast", value, type(type));
    }

    /** The document {@code value} read as one {@code type}. */
    public TypedSpec to(TypedSpec value, String type) {
        return call("to", value, type(type));
    }

    /** The document {@code value} read as several of {@code type}. */
    public TypedSpec toMany(TypedSpec value, String type) {
        return call(CoreFn.TO_MANY.parseName(), value, type(type));
    }

    /** {@code value} converted to {@code type}, as its property declares it. */
    public TypedSpec convertedAsDeclared(TypedSpec value, String type) {
        return exact(Pure.Lite.CAST_AS_DECLARED, value, type(type));
    }

    /** {@code value} converted to a text, as its property declares it. */
    public TypedSpec textAsDeclared(TypedSpec value) {
        return exact(Pure.Lite.CAST_AS_DECLARED, value);
    }

    /** {@code value} taken as of {@code type}, as its property declares it; nothing is converted. */
    public TypedSpec takenAsDeclared(TypedSpec value, String type) {
        return exact(Pure.Lite.TYPE_AS_DECLARED, value, type(type));
    }

    /** {@code value} taken as a text, as its property declares it; nothing is converted. */
    public TypedSpec takenAsText(TypedSpec value) {
        return exact(Pure.Lite.TYPE_AS_DECLARED, value);
    }

    /** {@code value} read as the document it holds. */
    public TypedSpec document(TypedSpec value) {
        return exact(Pure.Lite.CAST_AS_DECLARED, value, t.typeRef(PlatformTypes.VARIANT));
    }

    private TypedSpec type(String name) {
        return t.typeRef(NameResolver.builtTypeName(name));
    }

    /** An expression a person wrote, which reads {@code rows} by the names they have. */
    public TypedSpec written(ValueSpecification written, TypedSpec... rows) {
        return written(written, reading(rows));
    }

    /** An expression a person wrote, where its variables stand for {@code views}. */
    public TypedSpec written(ValueSpecification written, Map<String, RowView> views) {
        Env scope = env;
        for (RowView view : views.values()) {
            if (view.row() instanceof TypedVariable row && scope.lookup(row.name()).isEmpty()) {
                scope = scope.with(row.name(), row.info());
            }
        }
        for (Map.Entry<String, RowView> view : views.entrySet()) {
            scope = scope.withView(view.getKey(), view.getValue().row().info(), view.getValue());
        }
        return written(written, scope);
    }

    /** {@link #written} of a condition; {@code notOne} is what is said of one that does not give one Boolean. */
    public TypedSpec condition(ValueSpecification written, Map<String, RowView> views,
            Supplier<? extends RuntimeException> notOne) {
        TypedSpec holds = written(written, views);
        if (!holds.info().equals(ExprType.one(Type.Primitive.BOOLEAN))) {
            throw notOne.get();
        }
        return holds;
    }

    private TypedSpec written(ValueSpecification written, Env scope) {
        return t.typeBody(written, scope, Expected.infer());
    }

    /** The function's scope with {@code rows} in it. */
    private Env reading(TypedSpec... rows) {
        Env scope = env;
        for (TypedSpec each : rows) {
            if (each instanceof TypedVariable row) {
                scope = scope.with(row.name(), row.info());
            }
        }
        return scope;
    }

    /**
     * {@code value} handed to the set {@code setId}, which builds an instance of {@code classFqn} from it, for
     * {@code property} of {@code mapping}. {@code given}: the classes the set builds from, by which the value is
     * checked, none where that is not known; {@code union}: the set is one of several.
     */
    public TypedSpec handed(TypedSpec value, String classFqn, String setId, String mapping, String property,
            List<String> given, boolean union) {
        return t.cast(classFqn, value, setId,
                given.isEmpty() ? null : new M2mChecks.Handoff(mapping, property, given, union));
    }

    /** A call of the language form {@code form}, by the form's rule where values alone are what it takes. */
    private TypedSpec form(CoreFn form, String name, List<String> candidates, List<TypedSpec> args) {
        int n = args.size();
        return switch (form) {
            case TYPE_AS_DECLARED, CAST_AS_DECLARED ->
                    t.asDeclared(name, t.checkGenericTyped(name, candidates, args), null);
            case CAST, TO, TO_MANY -> t.cast(t.checkGenericTyped(name, candidates, args), name, null);
            case CONCATENATE -> n != 2 ? plain(name, candidates, args)
                    : ConcatenateChecker.of(t, args.get(0), args.get(1),
                            both -> t.checkGenericTyped(name, candidates, both));
            case GET_ALL -> GetAllChecker.of(t.checkGenericTyped(name, candidates, args));
            // a limit of no bound is what it limits
            case LIMIT, TAKE -> n == 2 && args.get(1) instanceof TypedCollection bound && bound.elements().isEmpty()
                    ? args.get(0) : SlicingChecker.of(t, form, t.checkGenericTyped(name, candidates, args));
            case DROP, SLICE -> SlicingChecker.of(t, form, t.checkGenericTyped(name, candidates, args));
            case SELECT -> SelectChecker.of(t.checkGenericTyped(name, candidates, args));
            case DISTINCT -> DistinctChecker.of(t, ResolvedNames.full(name) ? applied("distinct", args)
                    : t.checkGenericTyped(name, candidates, args));
            case ASC -> SortChecker.sortInfo(t.checkGenericTyped(name, candidates, args), true);
            case DESC -> SortChecker.sortInfo(t.checkGenericTyped(name, candidates, args), false);
            case SORT_BY -> SortChecker.sortBy(t.checkGenericTyped(name, candidates, args), true, null);
            case SORT_BY_REVERSED -> SortChecker.sortBy(t.checkGenericTyped(name, candidates, args), false, null);
            case LET -> throw LetChecker.malformed(n);
            case SOURCE_URL -> throw SourceUrlChecker.noUrl();
            case TABLE_REFERENCE, IF, NEW, FILTER, MAP, LEGACY_NAVIGATE, GROUP_BY, AGGREGATE, EXTEND, PROJECT, JOIN,
                    DEACTIVATE, GET_RELATIONAL_CSV_DATA, GENERATE_TEST_DATA, GENERATE_SEED_DATA_STRING,
                    PLAN_TEST_DATA_GENERATION, MAY_EXECUTE_ALLOY_TEST, MAY_EXECUTE_LEGEND_TEST, VALIDATE, TABLE_TO_TDS,
                    SORT, RENAME, EMPTY_FIRST, EMPTY_LAST, WITHOUT, READ, LATEST, AS_OF, FOR_VECTOR_JSON,
                    GROUP_BY_WITH_WINDOW_SUBSET, AS_OF_JOIN, MATCH, EVAL, TDS, FLATTEN, PIVOT, COLUMNS,
                    TO_JSON, TDS_TO_JSON_KV, GET_ALL_FOR_EACH_DATE, GET_ALL_VERSIONS,
                    GET_ALL_VERSIONS_IN_RANGE, FROM, WRITE, DELETE, UPDATE, MERGE, FOLD, NAVIGATE, ROUTE, INLINE_VIEW,
                    RECURSE, STAGE, IS_DISTINCT, GRAPH_FETCH, GRAPH_FETCH_CHECKED, SERIALIZE, OVER,
                    RELATION_EMPTY, RELATION_NOT_EMPTY, ROW_COUNT_EQUAL, ROW_COUNT_GREATER_THAN, ROW_COUNT_GREATER_THAN_EQUAL,
                    ROW_COUNT_LOWER_THAN, ROW_COUNT_LOWER_THAN_EQUAL, ROWS_WITH_EMPTY_COLUMN, ROWS_WITH_NON_EMPTY_COLUMN,
                    ROWS_WITH_NEGATIVE_VALUE, ROWS_WITH_VALUE_OUTSIDE_RANGE, ROWS_WITH_COLUMN_LONGER_THAN,
                    ROWS_WITH_COLUMN_DIFFERS_FROM_PATTERN, ASSERT_RELATION_EMPTY, ASSERT_RELATION_NOT_EMPTY ->
                    plain(name, candidates, args);
        };
    }

    /** A call of a function: its overload chosen from its arguments, and applied to them. */
    private TypedSpec plain(String name, List<String> candidates, List<TypedSpec> args) {
        Application a = t.checkGenericTyped(name, candidates, args);
        TypedFunction chosen = a.chosen();
        return NativeFn.TyperForm.of(chosen.id()).orElse(null) == NativeFn.TyperForm.UNION ? union(a)
                : t.applied(a, env);
    }

    /** {@code union(first, others)}, applied as {@code a}: the distinct values of all, {@code others} one of them or
     *  a list of them. */
    private TypedSpec union(Application a) {
        TypedSpec all = a.args().get(0);
        for (TypedSpec other : a.args().get(1) instanceof TypedCollection list ? list.elements()
                : List.of(a.args().get(1))) {
            all = ConcatenateChecker.of(t, all, other, both -> t.checkGenericTyped(
                    Pure.CONCATENATE__T_MANY__T_MANY.qualifiedName(), List.of(), both));
        }
        return DistinctChecker.of(t, t.checkGenericTyped(Pure.DISTINCT__T_MANY.qualifiedName(), List.of(),
                List.of(all)));
    }

    // =====================================================================
    //  Instances
    // =====================================================================

    /**
     * What a line gives its property: its value, or the refusal of it, which the instance raises where it takes the
     * property.
     *
     * @param local whether the property is the mapping's own, not the class's
     * @param given the value, as the property declares it
     * @param asItIs the value before it was taken as the property declares it
     * @param shown the expression a person wrote, which a refusal of the value shows; null where lite wrote it
     * @param held whether an instance holds the value already, for the same property
     */
    public record Field(String name, boolean local, @Nullable TypedSpec given, @Nullable TypedSpec asItIs,
            @Nullable RuntimeException refusal, @Nullable ValueSpecification shown, boolean held) {

        private Field(String name, boolean local, @Nullable TypedSpec given, @Nullable TypedSpec asItIs,
                @Nullable RuntimeException refusal, @Nullable ValueSpecification shown) {
            this(name, local, given, asItIs, refusal, shown, false);
        }

        /** Whether lite does not support the line. */
        public boolean refused() {
            return refusal instanceof UnsupportedMappingException;
        }

        TypedSpec value() {
            if (given == null) {
                throw refusal != null ? refusal : new IllegalStateException("a line of neither a value nor a refusal");
            }
            return given;
        }
    }

    /**
     * What {@code value} writes for the property {@code name}.
     *
     * @param stored the property as its class declares it, for a value that is to be as declared; null for one taken as
     *        it is written
     */
    public Field field(String name, boolean local, ClassDefinition.@Nullable PropertyDefinition stored,
            Supplier<TypedSpec> value) {
        return line(name, local, null, value, written -> asDeclared(written, stored, unread(written),
                takenAsItIs(written)));
    }

    /** What {@code expression}, which a person wrote and which reads {@code row}, gives the property {@code name}. */
    public Field fieldAsWritten(String name, boolean local, ClassDefinition.@Nullable PropertyDefinition stored,
            ValueSpecification expression, TypedSpec row) {
        AppliedFunction call = expression instanceof AppliedFunction applied ? applied : null;
        boolean unread = call != null && NativeFn.RowGetter.GET.property().equals(call.function());
        boolean takenAsItIs = call != null && takenAsItIs(call.function(), call.referents());
        return stored != null && (unread && primitive(stored) != null || !takenAsItIs && exactlyOne(stored))
                ? line(name, local, null, () -> written(expression, row),
                        value -> asDeclared(value, stored, unread, takenAsItIs))
                : line(name, local, expression, () -> t.synthRecordField(t.takenUp(expression), reading(row)),
                        value -> value);
    }

    private static Field line(String name, boolean local, @Nullable ValueSpecification shown,
            Supplier<TypedSpec> value, UnaryOperator<TypedSpec> asDeclared) {
        try {
            TypedSpec written = value.get();
            return new Field(name, local, asDeclared.apply(written), written, null, shown);
        } catch (TypeInferenceException | NotImplementedException refusal) {
            return new Field(name, local, null, null, refusal, shown);
        }
    }

    /** The property {@code name}, whose line lite does not support. */
    public Field refused(String name, boolean local, UnsupportedMappingException gap) {
        return new Field(name, local, null, null, gap, null);
    }

    /** An instance of {@code classFqn}. */
    public TypedSpec instance(String classFqn, Collection<Field> fields) {
        return instance(classFqn, fields, List.of());
    }

    /** An instance of {@code classFqn}; {@code again} holds what a second line gives a property that takes one, which is
     *  bound as it is: a function that leaves no property refused ({@link Env#leaves}) is refused whole for one the
     *  property cannot hold. */
    public TypedSpec instance(String classFqn, Collection<Field> fields, Collection<Field> again) {
        if (JsonChecker.isArray(t, classFqn)) {
            TypedSpec elements = fields.stream().filter(field -> field.name().equals("values")).findFirst()
                    .map(Field::value).orElseGet(this::none);
            return JsonChecker.arrayOf(elements, this);
        }
        List<Field> lines = new ArrayList<>(fields);
        for (Field line : again) {
            lines.add(line.given() == null ? line : new Field(line.name(), line.local(), line.asItIs(), line.asItIs(),
                    null, line.shown()));
        }
        return NewChecker.of(t, classFqn, lines, env);
    }

    /** The instances of a set: {@code all}, the body of its function. */
    public static final class Instances {
        private final TypedSpec all;
        private final @Nullable TypedNewInstance each;
        private final Set<String> twice;
        private final int lines;

        private Instances(TypedSpec all, @Nullable TypedNewInstance each, Lines written) {
            this.all = all;
            this.each = each;
            this.twice = written.again().isEmpty() ? Set.of() : written.again().stream().map(Field::name)
                    .collect(java.util.stream.Collectors.toSet());
            this.lines = written.fields().size();
        }

        /** Whether each instance holds what the set's lines give and nothing else, none of it refused. */
        public boolean asWritten() {
            return each != null && twice.isEmpty() && each.properties().size() == lines
                    && each.properties().values().stream().noneMatch(value -> value instanceof TypedRefusal);
        }

        public TypedSpec all() {
            return all;
        }

        /** What {@code line} gives its property, as each instance holds it, for an instance of a class that has the same
         *  property; null where the property is refused, or given twice. */
        public @Nullable Field held(Field line) {
            TypedSpec value = each == null || line.given() == null || twice.contains(line.name()) ? null
                    : each.properties().get(line.name());
            return value != line.given() || value == null ? null
                    : new Field(line.name(), line.local(), value, value, null, null, true);
        }
    }

    /** The instances of a set, one of {@code classFqn} for each of {@code rows}. */
    public Instances set(String classFqn, TypedSpec rows, String row, Function<TypedSpec, Lines> lines) {
        TypedVariable each = rowOf(classFqn, rows, row);
        Lines written = lines.apply(each);
        TypedSpec instance = instance(classFqn, written.fields(), written.again());
        return new Instances(MapChecker.ofRows(rows, function(each, instance)),
                instance instanceof TypedNewInstance made ? made : null, written);
    }

    /** The same where each holds what each of {@code like} holds ({@link Instances#asWritten}): {@code rows} are of one
     *  type with those of {@code like}, and the two classes declare the properties alike. */
    public TypedSpec set(String classFqn, TypedSpec rows, String row, Instances like) {
        return MapChecker.ofRows(rows, function(rowOf(classFqn, rows, row),
                NewChecker.like(t, classFqn, java.util.Objects.requireNonNull(like.each), env)));
    }

    private static TypedVariable rowOf(String classFqn, TypedSpec rows, String row) {
        Type.RelationType of = Type.relationSchema(rows.info().type());
        if (of == null) {
            throw new TypeInferenceException("the set of '" + classFqn + "' maps the rows of a relation, and its rows"
                    + " are " + rows.info().type().typeName());
        }
        return new TypedVariable(row, ExprType.one(of));
    }

    /** What a set's lines give its properties; {@code again} as in {@link #instance}. */
    public record Lines(Collection<Field> fields, Collection<Field> again) {
    }

    private static final Set<String> PRIMITIVES = Set.of("Integer", "String", "Float", "Boolean", "Decimal", "Number",
            "StrictDate", "DateTime", "Date");
    private static final String PLATFORM_TYPES = "meta::pure::metamodel::type::";

    /** {@code value} as its property declares it: a document's field with no type stated ({@code unread}) read as the
     *  declared type, and one value where the property takes exactly one. */
    private TypedSpec asDeclared(TypedSpec value, ClassDefinition.@Nullable PropertyDefinition stored, boolean unread,
            boolean takenAsItIs) {
        if (stored == null) {
            return value;
        }
        String primitive = unread ? primitive(stored) : null;
        TypedSpec read = primitive != null ? to(value, primitive) : value;
        return exactlyOne(stored) && !takenAsItIs ? one(read) : read;
    }

    private static boolean exactlyOne(ClassDefinition.PropertyDefinition stored) {
        return stored.multiplicity() instanceof Multiplicity.Concrete m && m.lowerBound() == 1
                && Integer.valueOf(1).equals(m.upperBound());
    }

    private static @Nullable String primitive(ClassDefinition.PropertyDefinition stored) {
        return stored.type() instanceof TypeExpression.NameRef of ? primitive(of.name()) : null;
    }

    /** The platform's primitive {@code name} names, by its simple name: its name alone or the platform's path, so that a
     *  person's own {@code model::Integer} is none. */
    public static @Nullable String primitive(String name) {
        String simple = name.startsWith(PLATFORM_TYPES) ? name.substring(PLATFORM_TYPES.length()) : name;
        return PRIMITIVES.contains(simple) ? simple : null;
    }

    /** Whether {@code value} is a document's field with no type stated. */
    private static boolean unread(TypedSpec value) {
        return value instanceof TypedNativeCall call && NativeFn.ResolverForm.of(call.callee().id())
                .filter(form -> form == NativeFn.ResolverForm.VARIANT_GET).isPresent();
    }

    /** Whether {@code value} is an instance, or one beside a link to another, which a property that takes exactly one
     *  takes as it is. */
    private static boolean takenAsItIs(TypedSpec value) {
        return value instanceof TypedNewInstance || value instanceof TypedNativeCall call
                && call.callee().qualifiedName().equals(Pure.Lite.OTHERWISE);
    }

    /** The same of a call a person wrote. */
    private static boolean takenAsItIs(String function, List<String> referents) {
        return ResolvedNames.form(function, referents).filter(form -> form == CoreFn.NAVIGATE).isPresent()
                || function.equals(Pure.Lite.LEGACY_NAVIGATE)
                || function.equals(Pure.Lite.OTHERWISE)
                || function.equals(AppliedFunction.NEW);
    }

    // =====================================================================
    //  Parts of a call
    // =====================================================================

    /** The overload of the platform's {@code name} that takes {@code args}, applied to them. */
    private Application applied(String name, TypedSpec... args) {
        return applied(name, List.of(args));
    }

    private Application applied(String name, List<TypedSpec> args) {
        NameResolver.CallNames named = NameResolver.builtCallNames(name, args.size());
        return t.checkGenericTyped(named.function(), named.referents(), args);
    }

    /** The overload of the platform's {@code name} that takes {@code values} and then {@code last}. */
    private Application applied(String name, List<TypedSpec> values, Part.Slot last) {
        NameResolver.CallNames named = NameResolver.builtCallNames(name, values.size() + 1);
        return t.checkWith(named.function(), named.referents(), values, last);
    }

    /** The variable {@code name} that is each of {@code rows}, or of the values they are. */
    private static TypedVariable each(TypedSpec rows, String name) {
        Type.RelationType row = Type.relationSchema(rows.info().type());
        return new TypedVariable(name, ExprType.one(row != null ? row : rows.info().type()));
    }

    /** The variable {@code name} that is each of {@code rows}, a relation's. */
    private static TypedVariable rowOf(TypedSpec rows, String name) {
        return new TypedVariable(name, ExprType.one(InferenceKernel.rowOf(rows)));
    }

    /** What an aggregate reduces: the values it took of the rows. */
    private static TypedVariable taken(Aggregate aggregate) {
        return new TypedVariable("vals", new ExprType(aggregate.of().info().type(), ZERO_MANY));
    }

    /** The column {@code name} that holds {@code value}. */
    private static Type.Column holding(String name, TypedSpec value) {
        return new Type.Column(name, value.info().type(), value.info().multiplicity());
    }

    /** The function of {@code row} that answers {@code value}, whatever that is. */
    private static TypedLambda function(TypedVariable row, TypedSpec value) {
        return Overloads.lambda(List.of(row.name()), List.of(Overloads.one(row.info().type())), List.of(value));
    }

    /** The function of {@code rows} that answers whether {@code condition}. */
    private TypedLambda holds(List<TypedVariable> rows, TypedSpec condition) {
        return t.functionOf(rows, condition, Overloads.HOLDS);
    }

    /** {@code on}, a condition over a row of each of two relations, by the names {@code first} and {@code second}. */
    private Overloads.On over(String first, String second, BinaryOperator<TypedSpec> on) {
        return (left, right) -> {
            TypedVariable l = new TypedVariable(first, ExprType.one(left));
            TypedVariable r = new TypedVariable(second, ExprType.one(right));
            return holds(List.of(l, r), on.apply(l, r));
        };
    }

    /** The function of {@code parameters} that answers {@code value}, as an overload that takes one is given it. */
    private Part.Function against(List<TypedVariable> parameters, TypedSpec value) {
        return (declared, solved) -> t.functionOf(parameters, value, declared, solved);
    }

    private Part.Slot columns(TypedSpec rows, String row, Function<TypedSpec, List<Column>> columns) {
        TypedVariable each = rowOf(rows, row);
        List<Part.Column> parts = new ArrayList<>();
        for (Column column : columns.apply(each)) {
            parts.add(new Part.Column(column.name(), against(List.of(each), column.value()), null));
        }
        return listed(parts);
    }

    private static Part.Slot listed(List<Part.Column> columns) {
        return new Part.Columns(columns, true, BodyBuilder::untyped);
    }

    /** What a function, or columns that state functions, are where no overload gives them a type. */
    private static TypedSpec untyped() {
        throw new IllegalStateException("a function of a mapping's stands where nothing takes one");
    }
}
