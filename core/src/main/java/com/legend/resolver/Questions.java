// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.base.Nullable;
import com.legend.builtin.Comparisons;
import com.legend.builtin.NativeFn;
import com.legend.builtin.Pure;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.Literals;
import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedCDecimal;
import com.legend.compiler.spec.typed.TypedCFloat;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedConcatenate;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedDistinct;
import com.legend.compiler.spec.typed.TypedDrop;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedJoin;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedLimit;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedMilestonedAccess;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSerialize;
import com.legend.compiler.spec.typed.TypedSlice;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedSubQuery;
import com.legend.compiler.spec.typed.TypedSubst;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.CatalogFeature;
import com.legend.error.NotImplementedException;
import com.legend.model.FunctionId;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The questions a query asks about other objects than its own row's: how many there are, whether there is one, the
 * greatest of their values. Each is a query of its own over the objects the row leads to, so it is taken out of the
 * row's expressions here, before the row's joins are planned, and planned by the resolver as any query is
 * ({@link QuestionPlanner}). What stays on the row is what a joined row answers: a value of an object a to-one
 * path leads to, and a value for each object of a to-many one. A function of such an object is applied only where the
 * object is there.
 */
final class Questions {

    private final ModelContext ctx;
    private final Callees callees;
    private final Set<String> placesAround;

    /** {@code placesAround}: the names of the places in the questions around the one being asked. */
    Questions(ModelContext ctx, Callees callees, Set<String> placesAround) {
        this.ctx = ctx;
        this.callees = callees;
        this.placesAround = placesAround;
    }

    /** The places in a question where values of the row it is asked of go, each by a name neither the question nor one
     *  around it uses: two questions alike but for their variables' names have the same. */
    static final class Places {

        private final Set<String> used = new LinkedHashSet<>();
        private final List<String> names;
        private final List<TypedSpec> reads;

        private Places(TypedSpec question, List<String> names, List<TypedSpec> reads, Set<String> around) {
            variables(question, used);
            used.addAll(around);
            this.names = new ArrayList<>(names);
            this.reads = new ArrayList<>(reads);
        }

        static Places in(TypedSpec question, Set<String> around) {
            return new Places(question, List.of(), List.of(), around);
        }

        static Places of(TypedSubQuery q, Set<String> around) {
            return new Places(q.query(), q.holes(), q.reads(), around);
        }

        List<String> names() {
            return names;
        }

        /** What the row is read for, a read for each place. */
        List<TypedSpec> reads() {
            return List.copyOf(reads);
        }

        /** The place of {@code read}. */
        TypedSpec of(TypedSpec read) {
            int same = reads.indexOf(read);
            if (same < 0) {
                same = reads.size();
                int n = 0;
                while (!used.add("_q" + n)) {
                    n++;
                }
                names.add("_q" + n);
                reads.add(read);
            }
            return new TypedVariable(names.get(same), read.info());
        }

        /** The question {@code planned} is, asked of {@code row}. */
        TypedSubQuery question(String row, TypedSpec planned, ExprType info) {
            return new TypedSubQuery(row, planned, names, reads, info);
        }

        /** The variables {@code n} reads or gives a name, into {@code out}. */
        static void variables(TypedSpec n, Set<String> out) {
            if (n instanceof TypedVariable v) {
                out.add(v.name());
            }
            if (n instanceof TypedLambda l) {
                out.addAll(l.parameters());
            }
            n.children().forEach(c -> variables(c, out));
        }
    }

    /**
     * {@code chain} with each question its lambdas ask taken out. {@code enclosing}: the variables the enclosing
     * queries' rows are read through.
     */
    TypedSpec taken(TypedSpec chain, Set<String> enclosing) {
        if (chain instanceof TypedLambda || chain.children().isEmpty()) {
            // a function a program holds as data
            return chain;
        }
        TypedSpec source = chain.children().get(0);
        return chain.mapChildren(c -> {
            if (c == source) {
                return taken(c, enclosing);
            }
            return c instanceof TypedLambda f && f.parameters().size() == 1 && ofOneObject(f) ? ofEach(f, enclosing) : c;
        });
    }

    /** {@code written}, a function of one object, with each question it asks taken out. */
    TypedLambda ofEach(TypedLambda written, Set<String> enclosing) {
        TypedLambda l = apart(written, enclosing);
        return (TypedLambda) l.mapChildren(b -> of(ofTheOne(b), Set.of(l.parameters().get(0)), enclosing));
    }

    /** {@code n}, each function it maps over one object that is there applied to it: a list it leads to is then read as
     *  any other of that object's. One value of such an object, where filters keep it, is its value where they do. */
    private TypedSpec ofTheOne(TypedSpec n) {
        return n.rewriteNodes(c -> true, c -> c instanceof TypedMap m && isThere(m.source()) && ofEachObject(m)
                ? applied(m.mapper(), m.source()) : whereKept(c));
    }

    private TypedSpec whereKept(TypedSpec value) {
        if (Type.asClassType(value.info().type()) instanceof Type.ClassType || !isOne(value)) {
            return value;
        }
        TypedSpec cur = value;
        while (!isThere(cur)) {
            TypedSpec from = cur.children().get(0);
            if (cur instanceof TypedFilter kept && isThere(from)) {
                return new TypedIf(applied(kept.predicate(), from), ofTheOne(unfiltered(value, kept)), Optional.empty(),
                        new ExprType(value.info().type(), Multiplicity.Bounded.ZERO_ONE));
            }
            cur = from;
        }
        return value;
    }

    /** Whether {@code n} is read of an object there by steps to one value or object each, whatever its type says of what
     *  a filter on the way leaves out. */
    private boolean isOne(TypedSpec n) {
        return switch (n) {
            case TypedFilter f -> f.predicate().body().size() == 1 && isOne(f.source());
            case TypedMap m -> isOne(m.source()) && ofEachObject(m) && !stepped(m).isMany();
            default -> isThere(n) || isRead(n) && isOne(readOf(n)) && !stepped(n).isMany();
        };
    }

    /** How many values or objects the step {@code n} leads to from one. */
    private Multiplicity stepped(TypedSpec n) {
        return n instanceof TypedMap m ? m.mapper().body().get(0).info().multiplicity()
                : n instanceof TypedMilestonedAccess versions && versions.sweep() ? Multiplicity.Bounded.ZERO_MANY
                : isRead(n) ? declared(n) : Multiplicity.Bounded.ZERO_ONE;
    }

    /** {@code n}, read of what {@code kept} keeps, read of the object itself, and typed as it then is. */
    private TypedSpec unfiltered(TypedSpec n, TypedFilter kept) {
        if (n == kept) {
            return kept.source();
        }
        TypedSpec from = n.children().get(0);
        TypedSpec of = unfiltered(from, kept);
        TypedSpec read = replaced(n, from, of);
        return n instanceof TypedFilter || of.info().multiplicity().isMany() ? read
                : read.withInfo(new ExprType(n.info().type(), Multiplicity.Bounded.ONE.equals(of.info().multiplicity())
                        ? stepped(n) : Multiplicity.Bounded.ZERO_ONE));
    }

    /** Whether {@code n} is an object a row is, or is made of. */
    private static boolean isThere(TypedSpec n) {
        return n instanceof TypedVariable v && Multiplicity.Bounded.ONE.equals(v.info().multiplicity())
                && Type.asClassType(v.info().type()) instanceof Type.ClassType;
    }

    /** {@code l}, its parameter under a name no row of {@code enclosing} is read by. */
    private static TypedLambda apart(TypedLambda l, Set<String> enclosing) {
        String own = l.parameters().get(0);
        if (!enclosing.contains(own)) {
            return l;
        }
        Set<String> used = new LinkedHashSet<>(enclosing);
        Places.variables(l, used);
        int n = 1;
        while (used.contains(own + n)) {
            n++;
        }
        TypedVariable each = new TypedVariable(own + n, ExprType.one(l.functionType().params().get(0).type()));
        return new TypedLambda(List.of(each.name()), l.body().stream().map(b -> TypedSubst.apply(b, Map.of(own, each)))
                .toList(), l.info());
    }

    private static boolean ofOneObject(TypedLambda l) {
        Type.Param p = l.functionType().params().get(0);
        return Type.asClassType(p.type()) instanceof Type.ClassType && Multiplicity.Bounded.ONE.equals(p.multiplicity());
    }

    /** {@code row}: the variables of this query's own row, its parameter's and those of the objects joined to it. */
    private TypedSpec of(TypedSpec n, Set<String> row, Set<String> enclosing) {
        if (n instanceof TypedSubQuery) {
            return n;
        }
        if (n instanceof TypedLambda l) {
            return l.parameters().isEmpty() ? l.mapChildren(c -> of(c, row, enclosing)) : l;
        }
        if (n instanceof TypedNativeCall c && asks(c)) {
            if (ofItself(c) instanceof TypedSpec own) {
                return of(own, row, enclosing);
            }
            TypedSpec list = listOf(c);
            TypedSpec value = theOneOf(list);
            TypedSpec any = value == null && inAnyOrder(c) ? unsorted(list) : list;
            TypedSpec plain = value != null ? askedOf(c, value) : any == list ? c : replaced(c, list, any);
            if (plain != c) {
                return of(plain, row, enclosing);
            }
            TypedSpec ofEach = ofEachList(c, union(row, enclosing));
            if (ofEach != null) {
                return of(ofEach, row, enclosing);
            }
        }
        if (asks(n)) {
            Set<String> hops = rowsOf(listOf(n), union(row, enclosing));
            if (hops.size() == 1 && !onTheRow(n, row)) {
                return asked(n, hops.iterator().next(), row, enclosing);
            }
        }
        if (n instanceof TypedMap m && ofEachObject(m) && hopOf(m.source(), row) != null) {
            Set<String> joined = union(row, Set.of(m.mapper().parameters().get(0)));
            return new TypedMap(of(m.source(), row, enclosing),
                    (TypedLambda) m.mapper().mapChildren(c -> of(c, joined, enclosing)), m.info());
        }
        if (n instanceof TypedFilter f && ofOneObject(f.predicate()) && hopOf(f, row) != null) {
            TypedSpec source = of(f.source(), row, enclosing);
            Set<String> each = union(row, new LinkedHashSet<>(f.predicate().parameters()));
            return f.mapChildren(c -> c == f.source() ? source : c.mapChildren(b -> of(b, each, enclosing)));
        }
        return n.mapChildren(c -> of(c, row, enclosing));
    }

    static boolean ofEachObject(TypedMap m) {
        return m.mapper().parameters().size() == 1 && m.mapper().body().size() == 1
                && Type.asClassType(m.source().info().type()) instanceof Type.ClassType;
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> both = new LinkedHashSet<>(a);
        both.addAll(b);
        return both;
    }

    /** {@code value}, a function of an object, where {@code there} says it is there; nothing where it is not. */
    TypedSpec whereThere(TypedSpec there, TypedSpec value) {
        Multiplicity held = value.info().multiplicity() instanceof Multiplicity.Bounded b
                ? new Multiplicity.Bounded(0, b.upper()) : value.info().multiplicity();
        return new TypedIf(there, value, Optional.empty(), new ExprType(value.info().type(), held));
    }

    private static boolean isWhereThere(TypedSpec value) {
        return value instanceof TypedIf there && there.elseBranch().isEmpty();
    }

    /** Whether {@code value}, one or none, is one. */
    TypedSpec held(TypedSpec value) {
        return new TypedNativeCall(callees.of(Pure.IS_NOT_EMPTY__ANY_0_1), List.of(value),
                ExprType.one(Type.Primitive.BOOLEAN));
    }

    /** Whether {@code n} answers a question about the whole of a list: a call that takes a list and gives one value, or
     *  the graph of a list's objects. */
    static boolean asks(TypedSpec n) {
        return n instanceof TypedSerialize || n instanceof TypedNativeCall c && listAt(c) >= 0;
    }

    static TypedSpec listOf(TypedSpec question) {
        return question instanceof TypedNativeCall c ? c.args().get(listAt(c)) : StoreResolver.serializedChain(question);
    }

    /** Which argument of {@code c} is the list it asks about; -1 where it asks nothing. Whether a value of a list equals
     *  another, and that a list is one value long, the row the list is joined to says itself. */
    private static int listAt(TypedNativeCall c) {
        var id = c.callee().id();
        if (Pure.AT_COLLECTION_IS_EMPTY.contains(id) || Pure.AT_COLLECTION_IS_NOT_EMPTY.contains(id)) {
            return 0;
        }
        if (c.info().multiplicity().isMany() || Type.asClassType(c.info().type()) instanceof Type.ClassType
                || PlatformTypes.isValueCarrier(c.info().type())
                || Comparisons.EQUAL.contains(id) || Comparisons.EQ.contains(id)
                || Pure.isToOneCall(c.callee().qualifiedName())) {
            return -1;
        }
        for (int i = 0; i < c.args().size(); i++) {
            if (c.callee().parameters().get(i).multiplicity().isMany()) {
                return i;
            }
        }
        return -1;
    }

    /** {@code c}, a question about lists joined together, as what the question about each of them comes to: one is there
     *  where one of them has one, all hold where all of each do, and there are as many as they have. Null where it is a
     *  question of another kind, or about one list. */
    private @Nullable TypedSpec ofEachList(TypedNativeCall c, Set<String> rows) {
        List<TypedSpec> lists = joined(listOf(c));
        if (lists.size() < 2 || lists.stream().allMatch(l -> hopOf(l, rows) == null)) {
            return null;
        }
        var id = c.callee().id();
        List<TypedSpec> each = lists.stream().map(l -> (TypedSpec) c.withChildren(
                c.args().stream().map(a -> a == listOf(c) ? l : a).toList())).toList();
        if (Pure.AT_COLLECTION_SIZE.contains(id) || Pure.AT_COLLECTION_COUNT.contains(id)) {
            return new TypedNativeCall(callees.of(Pure.PLUS__INTEGER_MANY), List.of(new TypedCollection(each,
                    new ExprType(c.info().type(), new Multiplicity.Bounded(each.size(), each.size())))), c.info());
        }
        boolean all = Pure.AT_COLLECTION_FOR_ALL.contains(id) || Pure.AT_COLLECTION_IS_EMPTY.contains(id);
        return !all && !isExistence(id) ? null : each.stream().reduce((a, b) -> new TypedNativeCall(
                callees.of(all ? Pure.AND__BOOLEAN_1__BOOLEAN_1 : Pure.OR__BOOLEAN_1__BOOLEAN_1), List.of(a, b),
                c.info())).orElseThrow();
    }

    /** Whether {@code question} has one answer whatever the order of its list. */
    static boolean inAnyOrder(TypedNativeCall question) {
        var id = question.callee().id();
        return isExistence(id) || Pure.AT_COLLECTION_FOR_ALL.contains(id) || Pure.AT_COLLECTION_IS_EMPTY.contains(id)
                || CorrelatedSubselects.isCountFamily(question);
    }

    /** {@code list} without the sorts that say no more than the order of what is in it. */
    private static TypedSpec unsorted(TypedSpec list) {
        TypedSpec from = stepFrom(list);
        if (from == null || list instanceof TypedLimit || list instanceof TypedDrop || list instanceof TypedSlice
                || list instanceof TypedNativeCall c && (ClassSorts.isFirstLike(c) || Anchors.isStaticAt(c))) {
            return list;
        }
        TypedSpec any = unsorted(from);
        return list instanceof TypedSortBy || list instanceof TypedNativeCall s && (ClassSorts.classSortOf(s) != null
                || Pure.AT_COLLECTION_SORT.contains(s.callee().id())) ? any
                : any == from ? list : replaced(list, from, any);
    }

    /** Whether {@code question} is answered the same of a row however many times the row is there. */
    static boolean isWhether(TypedSpec question) {
        return question instanceof TypedNativeCall c && (isExistence(c.callee().id())
                || Pure.AT_COLLECTION_FOR_ALL.contains(c.callee().id())
                || Pure.AT_COLLECTION_IS_EMPTY.contains(c.callee().id()));
    }

    /** Whether {@code question} is whether a list has one, any or of a kind. */
    private static boolean isExistence(FunctionId question) {
        return Comparisons.CONTAINS.contains(question) || Comparisons.IN.contains(question)
                || Pure.AT_COLLECTION_EXISTS.contains(question) || Pure.AT_COLLECTION_IS_NOT_EMPTY.contains(question);
    }

    /** The rows of {@code rows} the lists {@code list} is made of lead from; none where one of them leads from none. */
    private static Set<String> rowsOf(TypedSpec list, Set<String> rows) {
        Set<String> out = new LinkedHashSet<>();
        for (TypedSpec l : sources(list)) {
            TypedSpec hop = hopOf(l, rows);
            if (hop == null) {
                return Set.of();
            }
            out.add(rowOf(hop));
        }
        return out;
    }

    /** The lists {@code list} is made of: itself, or those it joins. */
    static List<TypedSpec> sources(TypedSpec list) {
        for (TypedSpec cur = list; cur != null; cur = stepFrom(cur)) {
            if (cur instanceof TypedNativeCall c && Pure.AT_COLLECTION_CONCATENATE.contains(c.callee().id())) {
                return c.args().stream().flatMap(a -> sources(a).stream()).toList();
            }
        }
        return List.of(list);
    }

    /** The lists {@code list} joins, each with the steps taken of every one of them; {@code list} alone where it is no
     *  lists joined, or a step is of all of them together. */
    private static List<TypedSpec> joined(TypedSpec list) {
        return joinsLists(withinEach(list)) instanceof TypedNativeCall c
                ? c.args().stream().flatMap(a -> joined(a).stream()).toList() : List.of(list);
    }

    private static @Nullable TypedNativeCall joinsLists(TypedSpec list) {
        return list instanceof TypedNativeCall c && Pure.AT_COLLECTION_CONCATENATE.contains(c.callee().id()) ? c : null;
    }

    /** {@code list}, each step it takes of the elements of lists joined together taken in each of the lists. */
    private static TypedSpec withinEach(TypedSpec list) {
        if (joinsLists(list) instanceof TypedNativeCall c) {
            return c.mapChildren(Questions::withinEach);
        }
        TypedSpec from = stepFrom(list);
        if (from == null) {
            return list;
        }
        TypedSpec within = withinEach(from);
        if (joinsLists(within) instanceof TypedNativeCall c
                && (isRead(list) || list instanceof TypedMap || list instanceof TypedFilter)) {
            return new TypedNativeCall(c.callee(), c.args().stream().map(a -> withinEach(replaced(list, from, a)))
                    .toList(), list.info());
        }
        return within == from ? list : replaced(list, from, within);
    }

    /** The first step {@code list} takes from a row of {@code rows}, to other objects or to a list of values; null where
     *  it takes none. */
    static @Nullable TypedSpec hopOf(TypedSpec list, Set<String> rows) {
        TypedSpec cur = list;
        while (true) {
            TypedSpec from = stepFrom(cur);
            if (from == null) {
                return null;
            }
            if (from instanceof TypedVariable v && rows.contains(v.name())) {
                return isRead(cur) && (Type.asClassType(cur.info().type()) instanceof Type.ClassType
                        || cur.info().multiplicity().isMany()) ? cur : null;
            }
            cur = from;
        }
    }

    /** The list {@code n} is made from, itself a list of objects or of their values; null for any other expression. */
    static @Nullable TypedSpec stepFrom(TypedSpec n) {
        return switch (n) {
            case TypedPropertyAccess pa -> pa.source();
            case TypedMilestonedAccess ma -> ma.source();
            case TypedMap m -> m.source();
            case TypedFilter f -> f.source();
            case TypedSortBy s -> s.source();
            case TypedLimit l -> l.source();
            case TypedDrop d -> d.source();
            case TypedSlice s -> s.source();
            case TypedDistinct d -> d.source();
            case TypedCast c -> c.source();
            case TypedNativeCall c when keepsTheList(c) -> c.args().get(0);
            default -> null;
        };
    }

    private static String rowOf(TypedSpec hop) {
        return ((TypedVariable) readOf(hop)).name();
    }

    /** Whether {@code n}, or a step it is made by, is a list. */
    static boolean isThroughAList(TypedSpec n) {
        for (TypedSpec at = n; at != null && !(at instanceof TypedVariable); at = stepFrom(at)) {
            if (at.info().multiplicity().isMany()) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code n} reads a property of an object. */
    static boolean isRead(TypedSpec n) {
        return n instanceof TypedPropertyAccess || n instanceof TypedMilestonedAccess;
    }

    /** The object the read {@code n} is of. */
    static TypedSpec readOf(TypedSpec n) {
        return n instanceof TypedPropertyAccess pa ? pa.source() : ((TypedMilestonedAccess) n).source();
    }

    /** The property the read {@code n} is of. */
    static String propertyOf(TypedSpec n) {
        return n instanceof TypedPropertyAccess pa ? pa.property() : ((TypedMilestonedAccess) n).property();
    }

    /** The steps {@code list} is made by, from the row {@code of} on. */
    static List<TypedSpec> stepsOf(TypedSpec list, String of) {
        java.util.LinkedList<TypedSpec> steps = new java.util.LinkedList<>();
        for (TypedSpec cur = list; cur != null && !(cur instanceof TypedVariable v && v.name().equals(of));
                cur = stepFrom(cur)) {
            steps.addFirst(cur);
        }
        return steps;
    }

    private static boolean keepsTheList(TypedNativeCall c) {
        return !c.args().isEmpty() && (StoreResolver.isClassToOne(c) || ClassSorts.isFirstLike(c)
                || NativeFn.SubtypeForm.isDowncast(c.callee().id())
                || Anchors.isStaticAt(c) || Pipelines.isClassDistinct(c) || ClassSorts.classSortOf(c) != null
                || Pure.AT_COLLECTION_SORT.contains(c.callee().id())
                || Pure.AT_COLLECTION_DISTINCT.contains(c.callee().id()));
    }

    /** Whether the row, joined to what the list of {@code q} leads to, answers it: one asked of the value at the end of
     *  a plain to-one path. */
    private static boolean onTheRow(TypedSpec q, Set<String> rows) {
        TypedSpec list = listOf(q);
        return !(Type.asClassType(list.info().type()) instanceof Type.ClassType)
                && rows.stream().anyMatch(r -> Substitution.pathOf(list, r) != null) && toOne(list);
    }

    /** What {@code question}, asked of the row's own object or of what filters keep of it, comes to: what it answers of
     *  one object where they keep it, and of none where one does not. Null where it asks of others, or something else. */
    private @Nullable TypedSpec ofItself(TypedNativeCall question) {
        FunctionId id = question.callee().id();
        boolean all = Pure.AT_COLLECTION_FOR_ALL.contains(id);
        boolean such = all || Pure.AT_COLLECTION_EXISTS.contains(id);
        boolean none = all || Pure.AT_COLLECTION_IS_EMPTY.contains(id);
        boolean size = Pure.AT_COLLECTION_SIZE.contains(id) || Pure.AT_COLLECTION_COUNT.contains(id);
        if (!such && !none && !size && !Pure.AT_COLLECTION_IS_NOT_EMPTY.contains(id)) {
            return null;
        }
        if (!isOfTheRow(listOf(question))) {
            return null;
        }
        List<TypedSpec> where = new ArrayList<>();
        TypedSpec object = listOf(question);
        while (object instanceof TypedFilter f) {
            where.add(0, f.predicate());
            object = f.source();
        }
        if (such) {
            where.add(question.args().get(1));
        }
        TypedSpec itself = object;
        TypedSpec holds = where.stream().map(l -> {
            TypedSpec of = applied((TypedLambda) l, itself);
            return all && l == question.args().get(1) ? notSo(of) : of;
        }).reduce((a, b) -> new TypedNativeCall(callees.and(), List.of(a, b), ExprType.one(Type.Primitive.BOOLEAN)))
                .orElse(null);
        TypedSpec one = size ? number(1, question.info()) : bool(!none);
        return holds == null ? one : new TypedIf(holds, one, Optional.of(size ? number(0, question.info()) : bool(none)),
                question.info());
    }

    /** Whether {@code list} is the row's own object, or what filters keep of it. */
    static boolean isOfTheRow(TypedSpec list) {
        return list instanceof TypedFilter f ? f.predicate().body().size() == 1 && isOfTheRow(f.source()) : isThere(list);
    }

    /** The value {@code list}, made of a written value or of the one at the end of a plain to-one path, is, or none;
     *  null for any other list. */
    private @Nullable TypedSpec theOneOf(TypedSpec list) {
        if (Type.asClassType(list.info().type()) instanceof Type.ClassType) {
            return null;
        }
        if (!list.info().multiplicity().isMany()
                && (toOne(list) || isWhereThere(list) || Literals.isConstant(list, List.of()))) {
            return list;
        }
        return switch (list) {
            case TypedFilter f when theOneOf(f.source()) instanceof TypedSpec value ->
                    whereThere(holds(f.predicate(), value, false), value);
            case TypedMap m when !m.mapper().body().get(0).info().multiplicity().isMany()
                    && theOneOf(m.source()) instanceof TypedSpec value ->
                    whereThere(held(value), applied(m.mapper(), value));
            case TypedNativeCall c when isOfOneItself(c.callee().id()) -> theOneOf(c.args().get(0));
            default -> null;
        };
    }

    /** Whether the function {@code id} of a list of one value is that value. */
    private static boolean isOfOneItself(FunctionId id) {
        return Pure.AT_COLLECTION_SORT.contains(id) || Pure.AT_COLLECTION_DISTINCT.contains(id)
                || Pure.AT_COLLECTION_REMOVE_DUPLICATES.contains(id) || Pure.AT_COLLECTION_REVERSE.contains(id);
    }

    /** {@code q}, a question of a list, asked of the one value the list is, or none. */
    private TypedSpec askedOf(TypedNativeCall q, TypedSpec value) {
        var id = q.callee().id();
        if (Pure.AT_COLLECTION_EXISTS.contains(id) || Pure.AT_COLLECTION_FOR_ALL.contains(id)) {
            boolean all = Pure.AT_COLLECTION_FOR_ALL.contains(id);
            TypedSpec one = holds((TypedLambda) q.args().get(1), value, all);
            return all ? notSo(one) : one;
        }
        TypedSpec list = listOf(q);
        return Pure.AT_COLLECTION_COUNT.contains(id)
                ? new TypedNativeCall(callees.of(Pure.SIZE__ANY_MANY), List.of(value), q.info())
                : q.mapChildren(a -> a == list ? value : a);
    }

    /** {@code l} of {@code value}, one there. */
    static TypedSpec applied(TypedLambda l, TypedSpec value) {
        return TypedSubst.apply(l.body().get(0), Map.of(l.parameters().get(0), one(value)));
    }

    private static boolean toOne(TypedSpec path) {
        return switch (path) {
            case TypedVariable v -> true;
            case TypedPropertyAccess pa -> !pa.info().multiplicity().isMany() && toOne(pa.source());
            case TypedMilestonedAccess ma -> !ma.info().multiplicity().isMany() && toOne(ma.source());
            case TypedNativeCall c when StoreResolver.isClassToOne(c) -> toOne(c.args().get(0));
            case TypedMap m -> toOne(m.source()) && toOne(m.mapper().body().get(0));
            default -> false;
        };
    }

    /** The question {@code q} about the objects {@code of} leads to, the row's own values it reads taken out. */
    private TypedSpec asked(TypedSpec q, String of, Set<String> row, Set<String> enclosing) {
        Places places = Places.in(q, placesAround);
        TypedSpec list = listOf(q);
        TypedSpec open = q instanceof TypedSerialize ? replaced(q, list, openedList(withinEach(list), row, places))
                : q.mapChildren(c -> c == list ? openedList(withinEach(c), row, places)
                        : opened(c, row, Set.of(), places));
        TypedSubQuery asked = places.question(of, open, q.info());
        return asked.mapChildren(r -> of(r, row, enclosing));
    }

    /** {@code list} opened but for the steps it takes. */
    private TypedSpec openedList(TypedSpec list, Set<String> row, Places places) {
        if (list instanceof TypedNativeCall c && Pure.AT_COLLECTION_CONCATENATE.contains(c.callee().id())) {
            return c.mapChildren(l -> openedList(l, row, places));
        }
        TypedSpec from = stepFrom(list);
        return from == null ? list : list.mapChildren(c -> c == from ? openedList(c, row, places)
                : opened(c, row, Set.of(), places));
    }

    /** {@code n}, each value of the row alone in it, and each value the question around this one has a place for, left
     *  as a place to be filled. */
    private TypedSpec opened(TypedSpec n, Set<String> row, Set<String> bound, Places places) {
        if (n instanceof TypedLambda l) {
            return l.mapChildren(c -> opened(c, row, union(bound, new LinkedHashSet<>(l.parameters())), places));
        }
        boolean given = n instanceof TypedVariable v ? !bound.contains(v.name())
                : row.stream().anyMatch(r -> readsVar(n, r)) && bound.stream().noneMatch(b -> readsVar(n, b));
        if (given && oneValue(n)) {
            return places.of(n);
        }
        return n.mapChildren(c -> opened(c, row, bound, places));
    }

    private static boolean oneValue(TypedSpec n) {
        return n.info().multiplicity() instanceof Multiplicity.Bounded b && b.upper() != null && b.upper() == 1
                && (n.info().type() instanceof Type.Primitive || n.info().type() instanceof Type.EnumType);
    }

    /** The objects of other rows than its own {@code l} reads values of, or asks of. */
    static List<TypedVariable> objectsRead(TypedLambda l) {
        List<TypedVariable> out = new ArrayList<>();
        l.body().forEach(b -> objectsRead(b, new LinkedHashSet<>(l.parameters()), out));
        return out;
    }

    private static void objectsRead(TypedSpec n, Set<String> bound, List<TypedVariable> out) {
        if (n instanceof TypedVariable v && !bound.contains(v.name()) && !out.contains(v)
                && Type.asClassType(v.info().type()) instanceof Type.ClassType) {
            out.add(v);
        }
        if (n instanceof TypedSubQuery q) {
            objectsRead(q.query(), bound, out);
        }
        Set<String> within = n instanceof TypedLambda l ? union(bound, new LinkedHashSet<>(l.parameters())) : bound;
        n.children().forEach(c -> objectsRead(c, within, out));
    }

    /** What {@code n} reads: its parts, and of a question the objects its lists are read of. */
    static List<TypedSpec> readBy(TypedSpec n) {
        if (!(n instanceof TypedSubQuery q)) {
            return n.children();
        }
        List<TypedSpec> out = new ArrayList<>(q.reads());
        listsReadOf(q.query(), Set.of(), out);
        return out;
    }

    private static void listsReadOf(TypedSpec n, Set<String> bound, List<TypedSpec> out) {
        if (isRead(n) && n.info().multiplicity().isMany() && isLedTo(readOf(n), bound)) {
            out.add(readOf(n));
        }
        Set<String> within = n instanceof TypedLambda l ? union(bound, new LinkedHashSet<>(l.parameters())) : bound;
        n.children().forEach(c -> listsReadOf(c, within, out));
    }

    /** Whether steps to one object each lead to {@code n} from an object other than those {@code bound}. */
    private static boolean isLedTo(TypedSpec n, Set<String> bound) {
        TypedSpec from = n;
        while (isRead(from) && !from.info().multiplicity().isMany()
                || from instanceof TypedNativeCall c && StoreResolver.isClassToOne(c)) {
            from = Objects.requireNonNull(stepFrom(from));
        }
        return from != n && from instanceof TypedVariable v && !bound.contains(v.name());
    }

    static boolean readsVar(TypedSpec n, String var) {
        if (n instanceof TypedVariable v) {
            return v.name().equals(var);
        }
        if (n instanceof TypedLambda l && l.parameters().contains(var)) {
            return false;
        }
        return n.children().stream().anyMatch(c -> readsVar(c, var));
    }

    /** {@code resolved}, the values each question in it reads of its row put in their places, the innermost question
     *  first: it may read a place of the one around it. */
    static TypedSpec placed(TypedSpec resolved) {
        return resolved.rewriteNodes(n -> true, n -> n instanceof TypedSubQuery q
                ? new TypedSubQuery(q.of(), placed(q.query()), q.holes(), q.reads(), q.info()).filled() : n);
    }

    /** {@code planned}, each value of the row still read in it left as a place to be filled. */
    TypedSpec closed(TypedSpec planned, Set<String> row, Places places) {
        if (planned instanceof TypedLambda l && l.parameters().stream().anyMatch(row::contains)) {
            Set<String> seen = new LinkedHashSet<>(row);
            l.parameters().forEach(seen::remove);
            return l.mapChildren(c -> closed(c, seen, places));
        }
        if (planned instanceof TypedPropertyAccess && row.stream().anyMatch(r -> Substitution.pathOf(planned, r) != null)) {
            return places.of(planned);
        }
        if (planned instanceof TypedVariable v && row.contains(v.name())) {
            throw new NotImplementedException(CatalogFeature.FUNCTION_OVER_A_LIST, "a question about other objects"
                    + " reads the object it is asked of as a whole, not a value of it: not supported yet");
        }
        return planned.mapChildren(c -> closed(c, row, places));
    }

    /** {@code planned}, the rows a join widens kept, and sorted, above it and not below: a condition that reads the row a
     *  question is asked of is then the question's own, where every database reads that row, and so is the order. */
    static TypedSpec keptAbove(TypedSpec planned) {
        TypedSpec n = planned.mapChildren(Questions::keptAbove);
        if (!(n instanceof TypedJoin j) || !keepsEachLeftRow(j)) {
            return n;
        }
        return switch (j.left()) {
            case TypedFilter kept -> kept.rebuilt(keptAbove(joined(j, kept.source())), ofTheRows(kept.predicate(), j),
                    j.info());
            case TypedSortBy sorted -> new TypedSortBy(keptAbove(joined(j, sorted.source())), ofTheRows(sorted.key(), j),
                    sorted.ascending(), sorted.keyAlias(), j.info());
            default -> n;
        };
    }

    private static TypedJoin joined(TypedJoin j, TypedSpec left) {
        return new TypedJoin(left, j.right(), j.kind(), j.condition(), j.prefix(), j.frameName(), j.info(),
                j.userCondition());
    }

    /** {@code l}, a function of a row of the left side of {@code j}, of a row of {@code j}. */
    private static TypedLambda ofTheRows(TypedLambda l, TypedJoin j) {
        TypedVariable row = new TypedVariable(l.parameters().get(0),
                ExprType.one(Type.requireRelationSchema(j.info().type())));
        return new TypedLambda(List.of(row.name()), l.body().stream().map(b -> TypedSubst.apply(b, Map.of(row.name(), row)))
                .toList(), ExprType.one(new Type.FunctionType(List.of(new Type.Param(row.info().type(),
                        Multiplicity.Bounded.ONE)), l.functionType().result())));
    }

    /** Whether a row of the left side of {@code j} is in it, once or more, or is left out for want of a row to join. */
    private static boolean keepsEachLeftRow(TypedJoin j) {
        return j.kind().equals(AssociationJoins.leftKind()) || j.kind().equals(AssociationJoins.innerKind());
    }

    /** {@code answered}, a list reduced to one value, as the aggregate of the rows it is planned as. */
    static TypedSpec reduced(TypedSpec answered) {
        if (!(answered instanceof TypedNativeCall c) || c.args().isEmpty()
                || !(rowsOf(c.args().get(0)) instanceof TypedSpec values)) {
            return answered;
        }
        boolean sorted = sorted(c.args().get(0));
        boolean anyOne = Pure.AT_COLLECTION_FIRST.contains(c.callee().id()) && !sorted && !holds(values, Questions::orders);
        if (!anyOne && !com.legend.compiler.element.Reducers.isDemandReducer(c.callee())
                || Pure.AT_STRING_JOIN_STRINGS.contains(c.callee().id()) && !sorted
                        && holds(values, r -> losesOrder(r) && holds(r, Questions::sorts))) {
            return answered;
        }
        if (CorrelatedSubselects.isCountFamily(c) && values == c.args().get(0)) {
            return answered;
        }
        Type.RelationType rows = Type.requireRelationSchema(values.info().type());
        Type.Column value = rows.columns().get(0);
        ExprType one = new ExprType(value.type(), value.multiplicity());
        TypedLambda map = new TypedLambda(List.of("_v"), List.of(new TypedPropertyAccess(
                new TypedVariable("_v", ExprType.one(rows)), value.name(), one)), ExprType.one(new Type.FunctionType(
                        List.of(new Type.Param(rows, Multiplicity.Bounded.ONE)),
                        new Type.Param(value.type(), value.multiplicity()))));
        List<TypedSpec> args = new ArrayList<>(c.args());
        args.set(0, new TypedVariable("_vs", new ExprType(value.type(), Multiplicity.Bounded.ZERO_MANY)));
        TypedLambda reduce = new TypedLambda(List.of("_vs"), List.of(c.withChildren(args)), ExprType.one(
                new Type.FunctionType(List.of(new Type.Param(value.type(), Multiplicity.Bounded.ZERO_MANY)),
                        new Type.Param(c.info().type(), c.info().multiplicity()))));
        return new com.legend.compiler.spec.typed.TypedAggregate(values, List.of(new TypedAggCol("agg", map, reduce,
                sorted ? List.of(new TypedAggCol.AggOrder(map, true, null)) : List.of())),
                new ExprType(Type.relation(new Type.RelationType(List.of(
                        new Type.Column("agg", c.info().type(), c.info().multiplicity())))), c.info().multiplicity()));
    }

    /** The rows {@code values} are, one each and in any order; null where they are no rows. */
    private static @Nullable TypedSpec rowsOf(TypedSpec values) {
        if (Type.relationSchema(values.info().type()) instanceof Type.RelationType rows) {
            return rows.columns().size() == 1 ? values : null;
        }
        if (!(values instanceof TypedNativeCall c) || c.args().isEmpty()
                || !(rowsOf(c.args().get(0)) instanceof TypedSpec rows)) {
            return null;
        }
        if (Pure.AT_COLLECTION_CONCATENATE.contains(c.callee().id())) {
            return rowsOf(c.args().get(1)) instanceof TypedSpec others ? new TypedConcatenate(
                    inTheirOrder(rows, c.args().get(0)), inTheirOrder(others, c.args().get(1)),
                    TypedConcatenate.Of.COLLECTIONS,
                    TypedConcatenate.unionInfo(rows, others, rows.info().multiplicity())) : null;
        }
        return Pipelines.isClassDistinct(c) ? new TypedDistinct(rows, List.of(), rows.info())
                : c.args().size() == 1 && Pure.AT_COLLECTION_SORT.contains(c.callee().id()) ? rows : null;
    }

    /** The rows {@code values} are, one each, in their order; null where they are no rows. */
    static @Nullable TypedSpec inOrder(TypedSpec values) {
        return rowsOf(values) instanceof TypedSpec rows ? inTheirOrder(rows, values) : null;
    }

    /** {@code rows}, those of {@code values}, in the order of their values where those are sorted. */
    private static TypedSpec inTheirOrder(TypedSpec rows, TypedSpec values) {
        return !sorted(values) ? rows : new com.legend.compiler.spec.typed.TypedSort(rows,
                List.of(new com.legend.compiler.spec.typed.TypedSort.TypedSortKey(
                        Type.requireRelationSchema(rows.info().type()).columns().get(0).name(), true, null)), rows.info());
    }

    /** Whether {@code values} are in the order of their values. */
    private static boolean sorted(TypedSpec values) {
        return values instanceof TypedNativeCall c && c.args().size() == 1
                && (Pure.AT_COLLECTION_SORT.contains(c.callee().id()) || sorted(c.args().get(0)));
    }

    private static boolean sorts(TypedSpec rows) {
        return rows instanceof com.legend.compiler.spec.typed.TypedSort
                || rows instanceof com.legend.compiler.spec.typed.TypedSortBy;
    }

    /** Whether {@code rows} are not in the order the rows they are of have. */
    private static boolean losesOrder(TypedSpec rows) {
        return rows instanceof TypedDistinct || rows instanceof TypedConcatenate;
    }

    /** Whether which of {@code rows} is first is told by more than the tables they are read from. */
    private static boolean orders(TypedSpec rows) {
        return sorts(rows) || rows instanceof TypedConcatenate;
    }

    /** Whether {@code rows}, or rows they are read from, are {@code such}. */
    private static boolean holds(TypedSpec rows, java.util.function.Predicate<TypedSpec> such) {
        return such.test(rows) || rows.children().stream().anyMatch(c -> c.info().type() instanceof Type of
                && Type.relationSchema(of) != null && holds(c, such));
    }

    /** The conditions {@code n} holds where all of them do. */
    static List<TypedSpec> conjuncts(TypedSpec n) {
        return n instanceof TypedNativeCall c && c.args().size() == 2 && Pure.AT_BOOLEAN_AND.contains(c.callee().id())
                ? c.args().stream().flatMap(a -> conjuncts(a).stream()).toList() : List.of(n);
    }

    /** {@code n}, each read of {@code property} of {@code var} in it replaced by {@code by}. */
    static TypedSpec ofRead(TypedSpec n, String var, String property, TypedSpec by) {
        return n instanceof TypedPropertyAccess pa && pa.property().equals(property)
                && pa.source() instanceof TypedVariable v && v.name().equals(var) ? by
                : n.mapChildren(c -> ofRead(c, var, property, by));
    }

    /** {@code n}, {@code from} within it replaced. */
    static TypedSpec replaced(TypedSpec n, TypedSpec from, TypedSpec by) {
        return n == from ? by : n.mapChildren(c -> replaced(c, from, by));
    }

    /** {@code q} as a query the resolver takes: whether one is found, all are or one is there is whether, of the objects
     *  it is asked of, any are left. */
    TypedSpec asClassQuery(TypedSpec q) {
        if (!asks(q)) {
            return q;
        }
        if (!(q instanceof TypedNativeCall c)) {
            // where each object has one, the list says so: no object without a value is looked for
            return replaced(q, listOf(q), valuesOf(listOf(q)) instanceof Values v
                    && Multiplicity.Bounded.ONE.equals(v.value().info().multiplicity()) ? v.list(listOf(q).info())
                    : ofObjects(listOf(q)));
        }
        var id = c.callee().id();
        boolean all = Pure.AT_COLLECTION_FOR_ALL.contains(id);
        boolean none = all || Pure.AT_COLLECTION_IS_EMPTY.contains(id);
        boolean member = Comparisons.CONTAINS.contains(id) || Comparisons.IN.contains(id);
        TypedLambda each = c.args().size() == 2 && c.args().get(1) instanceof TypedLambda l ? l : null;
        if (!none && !isExistence(id)) {
            return replaced(c, listOf(c), ofObjects(listOf(c)));
        }
        TypedSpec left = objectsWhere(listOf(c), value -> {
            if (value.info().multiplicity().isMany()) {
                TypedSpec same = c.withChildren(c.args().stream().map(a -> a == listOf(c) ? value : a).toList());
                return none ? notSo(same) : same;
            }
            if (member) {
                TypedSpec other = c.args().get(1 - c.args().indexOf(listOf(c)));
                return new TypedNativeCall(callees.equalityOf(id), List.of(one(value), one(other)), c.info());
            }
            if (each == null) {
                return held(value);
            }
            return holds(each, value, all);
        });
        if (left == null && each != null) {
            left = new TypedFilter(listOf(c), all ? (TypedLambda) each.mapChildren(this::notSo) : each,
                    listOf(c).info(), TypedFilter.Stamp.NONE);
        }
        return left == null ? q : new TypedNativeCall(callees.of(none ? Pure.IS_EMPTY__T_MANY : Pure.IS_NOT_EMPTY__ANY_MANY),
                List.of(left), c.info());
    }

    /** Whether {@code condition} holds, or does not, of {@code value}, one or none. */
    private TypedSpec holds(TypedLambda condition, TypedSpec value, boolean not) {
        TypedSpec of = applied(condition, value);
        TypedSpec kept = not ? notSo(of) : of;
        return Multiplicity.Bounded.ONE.equals(value.info().multiplicity()) ? kept
                : new TypedNativeCall(callees.and(), List.of(held(value), kept), ExprType.one(Type.Primitive.BOOLEAN));
    }

    /** Whether {@code condition} is not so; a comparison with a sum of no values, which has no value, is not. */
    private TypedSpec notSo(TypedSpec condition) {
        return condition.anyNode(n -> n instanceof TypedNativeCall c && asks(c)
                && Multiplicity.Bounded.ONE.equals(c.info().multiplicity())
                && com.legend.compiler.element.Reducers.isDemandReducer(c.callee())
                && CorrelatedSubselects.emptyGroupValue(c) == null)
                ? new TypedIf(condition, bool(false), Optional.of(bool(true)), condition.info())
                : new TypedNativeCall(callees.of(Pure.NOT__BOOLEAN_1), List.of(condition), condition.info());
    }

    private static TypedSpec bool(boolean value) {
        return new com.legend.compiler.spec.typed.TypedCBoolean(value, ExprType.one(Type.Primitive.BOOLEAN));
    }

    /** What Pure answers {@code question} of no values; null where that is no value. */
    static @Nullable TypedSpec ofNoValues(TypedNativeCall question, ModelContext ctx) {
        FunctionId id = question.callee().id();
        ExprType one = ExprType.one(question.info().type());
        if (Pure.AT_COLLECTION_AND.contains(id) || Pure.AT_COLLECTION_OR.contains(id)) {
            return bool(Pure.AT_COLLECTION_AND.contains(id));
        }
        if (Pure.AT_STRING_JOIN_STRINGS.contains(id) && question.args().size() == 4) {
            // the prefix and the suffix
            return new TypedNativeCall(GraphEmission.stringPlusCallee(ctx), List.of(new TypedCollection(
                    List.of(question.args().get(1), question.args().get(3)),
                    new ExprType(Type.Primitive.STRING, new Multiplicity.Bounded(2, 2)), false)), one);
        }
        if (Pure.AT_STRING_JOIN_STRINGS.contains(id) || Pure.AT_STRING_PLUS.contains(id)) {
            return new TypedCString("", one);
        }
        boolean times = Pure.AT_MATH_TIMES.contains(id);
        return times || Pure.AT_MATH_SUM.contains(id) || Pure.AT_MATH_PLUS.contains(id) ? number(times ? 1 : 0, one)
                : CorrelatedSubselects.emptyGroupValue(question);
    }

    private static TypedSpec number(long value, ExprType as) {
        return as.type() == Type.Primitive.FLOAT ? new TypedCFloat(value, null, as)
                : as.type() == Type.Primitive.DECIMAL ? new TypedCDecimal(java.math.BigDecimal.valueOf(value), as)
                : new TypedCInteger(value, as);
    }

    /** {@code answer}, a question's, {@code none} where the database answers no value. */
    static TypedSpec orOfNone(TypedSpec answer, @Nullable TypedSpec none, Callees callees) {
        return none == null ? answer : new TypedNativeCall(callees.coalesce(), List.of(answer, none), answer.info());
    }

    /** {@code value}, where it is one. */
    private static TypedSpec one(TypedSpec value) {
        return value.withInfo(new ExprType(value.info().type(), Multiplicity.Bounded.ONE));
    }

    /** How many values the property {@code read} reads has in one object. */
    private Multiplicity declared(TypedSpec read) {
        return Type.asClassType(readOf(read).info().type()) instanceof Type.ClassType of
                ? ctx.findProperty(of.fqn(), propertyOf(read)).map(com.legend.compiler.element.Property::multiplicity)
                        .orElse(read.info().multiplicity()) : read.info().multiplicity();
    }

    /** The objects {@code values} are read of, those whose value {@code kept} says; null where they are no values read
     *  of objects. */
    private @Nullable TypedSpec objectsWhere(TypedSpec values, UnaryOperator<TypedSpec> kept) {
        return valuesOf(values) instanceof Values v ? v.where(kept.apply(v.value())).objects() : null;
    }

    /** {@code list}, a filter or a function of values read of objects as one of the objects. */
    private TypedSpec ofObjects(TypedSpec list) {
        return (list instanceof TypedFilter || list instanceof TypedMap) && valuesOf(list) instanceof Values v
                ? v.list(list.info()) : stepFrom(list) instanceof TypedSpec from
                        ? replaced(list, from, ofObjects(from)) : list;
    }

    /** {@code value} of {@code each} of {@code objects}. */
    private record Values(TypedSpec objects, TypedVariable each, TypedSpec value) {

        Values where(TypedSpec kept) {
            return new Values(new TypedFilter(objects, ofEach(kept), objects.info(), TypedFilter.Stamp.NONE), each, value);
        }

        TypedSpec list(ExprType info) {
            return new TypedMap(objects, ofEach(value), info);
        }

        private TypedLambda ofEach(TypedSpec body) {
            return new TypedLambda(List.of(each.name()), List.of(body), ExprType.one(new Type.FunctionType(
                    List.of(new Type.Param(each.info().type(), Multiplicity.Bounded.ONE)),
                    new Type.Param(body.info().type(), body.info().multiplicity()))));
        }
    }

    /** The values {@code list} is of, one or none of each of some objects; null where it is no such list. */
    private @Nullable Values valuesOf(TypedSpec list) {
        if (Type.asClassType(list.info().type()) instanceof Type.ClassType) {
            return null;
        }
        if (list instanceof TypedPropertyAccess pa) {
            TypedVariable each = each(pa.source());
            return each == null ? null : new Values(pa.source(), each,
                    new TypedPropertyAccess(each, pa.property(), new ExprType(pa.info().type(), declared(pa))));
        }
        TypedLambda of = list instanceof TypedMap m ? m.mapper() : list instanceof TypedFilter f ? f.predicate() : null;
        if (of == null || of.parameters().size() != 1 || of.body().size() != 1) {
            return null;
        }
        TypedSpec source = Objects.requireNonNull(stepFrom(list));
        if (list instanceof TypedMap && each(source) instanceof TypedVariable each) {
            return new Values(source, each, applied(of, each));
        }
        Values from = valuesOf(source);
        if (from == null || from.value().info().multiplicity().isMany()) {
            return null;
        }
        return list instanceof TypedFilter ? from.where(holds(of, from.value(), false))
                : new Values(from.objects(), from.each(), whereThere(held(from.value()), applied(of, from.value())));
    }

    /** One of {@code objects}; null where they are none. */
    private static @Nullable TypedVariable each(TypedSpec objects) {
        return Type.asClassType(objects.info().type()) instanceof Type.ClassType
                ? new TypedVariable("_o", new ExprType(objects.info().type(), Multiplicity.Bounded.ONE)) : null;
    }
}
