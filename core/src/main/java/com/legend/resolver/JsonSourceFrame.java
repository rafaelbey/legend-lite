// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.base.Nullable;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.Property;
import com.legend.compiler.element.TypedClass;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedCollectionRelation;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedDistinct;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedJoinSlot;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedProject;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSourceUrl;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTypeRef;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.NotImplementedException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * THE JSON SOURCE FRAME (XStore leg §1, re-platformed by JAVA_EVICTION_PLAN
 * E3; onto the load by B2a, 2026-11-11, docs/DATA_DELIVERY_DESIGN_2026_11_10.md
 * §5): a {@code JsonModelConnection(class=C, url='data:application/json,…')}
 * realizes as the payload's {@code data:} source relation -- one row per
 * record holding its raw JSON text and its place ({@link TypedSourceUrl#ORDINAL});
 * the planner cuts the payload into its records and its database's dialect
 * reads them in the statement itself, one bound parameter or its own rows
 * ({@code planner.DataSources}; the JSON pass, 2026-11-11). The DATABASE does all
 * reading (every property binds as a typed variant extraction over the
 * {@code data} cell: registered {@code get} + the {@code to(@T)} cast +
 * {@code toOne}). The CLASS DECLARATION is the schema (model-driven DDL
 * discipline). An object, or a list of them, that a record holds under a
 * class-typed property is a frame of its own, one row an object ({@link #held}),
 * and the property a step to it as a mapping's join is, so whatever reads a join
 * reads it.
 */
final class JsonSourceFrame {

    /** The hidden row-identity column (never a binding). */
    static final String FRAME_ORDINAL = com.legend.compiler.spec.typed.TypedSourceUrl.ORDINAL;

    private JsonSourceFrame() {
    }

    /** {@code ${var}} URL-template substitution from the let env (the
     * engine binds url parameters from in-scope query lets); a var whose
     * let is not a string LITERAL stays verbatim — its row is textual and
     * downstream filters treat it as data (loud divergence, never crash). */
    static Map<String, String> substituteUrlParams(Map<String, String> urls,
            Map<String, TypedSpec> letBindings) {
        Map<String, String> out = new LinkedHashMap<>();
        for (var e : urls.entrySet()) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\\$\\{(\\w+)\\}").matcher(e.getValue());
            // StringBuffer, not StringBuilder: the StringBuilder overloads
            // of Matcher.appendReplacement/appendTail are Java 9 additions
            // that TeaVM's class library does not carry, and the planner
            // has to survive an ahead-of-time compile to WebAssembly. The
            // synchronisation costs nothing on a local that never escapes.
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                TypedSpec b = letBindings.get(m.group(1));
                m.appendReplacement(sb,
                        java.util.regex.Matcher.quoteReplacement(
                                b instanceof TypedCString cs
                                        ? cs.value() : m.group(0)));
            }
            m.appendTail(sb);
            out.put(e.getKey(), sb.toString());
        }
        return out;
    }

    /** What the id of a document's rows starts with, and what stands before each part that follows: the mapping whose
     *  sets read the document, then the class and the property that hold the objects, and so on down. */
    private static final String DOCUMENT = "json";
    private static final String OF = "\u0000";

    /** The id of a document's records, as the sets of {@code mappingFqn} read them: none a mapping can write. */
    static String records(String mappingFqn) {
        return DOCUMENT + OF + mappingFqn;
    }

    /** What stands, after the mapping, before the set whose rows hold the document in a column of theirs. */
    private static final String IN = "\u0004";

    /** The id of the rows of the set {@code setId} of {@code mappingFqn}, as what holds the documents in their
     *  columns. */
    private static String rows(String mappingFqn, String setId) {
        return records(mappingFqn) + IN + setId;
    }

    /** The mapping whose sets read the document that {@code setId} names rows of; null where it names no document's. */
    static @Nullable String mappingOf(@Nullable String setId) {
        if (setId == null || !setId.startsWith(DOCUMENT + OF)) {
            return null;
        }
        String mapping = setId.split(OF, 3)[1];
        return mapping.contains(IN) ? mapping.substring(0, mapping.indexOf(IN)) : mapping;
    }

    /** The set whose rows hold, in a column, the document that {@code id} names rows of; null where a connection gives
     *  it. */
    static @Nullable String setOf(String id) {
        String mapping = id.split(OF, 3)[1];
        return mapping.contains(IN) ? mapping.substring(mapping.indexOf(IN) + IN.length()) : null;
    }

    /** The step from a record to itself, an object as those it holds are. */
    private static final RowReads.Step ITSELF = new RowReads.Step("", false);

    /** What holds the objects {@code id} names, those at {@code step} of the objects {@code setId} names. */
    record Holder(String setId, String classFqn, RowReads.Step step) {

        private String id() {
            return setId + OF + classFqn + OF + (step.one() ? RowReads.ONE : "") + step.property();
        }

        /** Null where {@code id} names a document's own records. */
        static @Nullable Holder of(String id) {
            int property = id.lastIndexOf(OF);
            int cls = id.lastIndexOf(OF, property - 1);
            if (cls < 0) {
                return null;
            }
            boolean one = id.startsWith(RowReads.ONE, property + 1);
            return new Holder(id.substring(0, cls), id.substring(cls + 1, property),
                    new RowReads.Step(id.substring(property + 1 + (one ? RowReads.ONE.length() : 0)), one));
        }
    }

    private static final Type VARIANT = new Type.ClassType(PlatformTypes.VARIANT);

    /** A row's own JSON. */
    private static final String DATA = "data";
    /** Where a value stands among those its record holds under a property. */
    private static final String PLACE = "u_frame_at";
    /** What the columns that say which record holds a row's object start with. */
    private static final String KEY = "u_frame_of_";
    /** A value of a list. */
    private static final String VALUE = "u_frame_value";

    /** {@code classFqn}'s frame over the JSON connection's {@code url}, a
     *  {@code data:} payload or a file: its source relation, each class
     *  property a typed read of a record's {@code data} cell. */
    static ClassSource frame(ModelContext ctx, String mappingFqn,
            String classFqn, String url, StoreResolver.Context context) {
        if (!url.startsWith("data:application/json,") && !url.startsWith("file:")) {
            throw new NotImplementedException("JsonModelConnection url for '"
                    + classFqn + "' is not a data:application/json literal or a file —"
                    + " remote/parameterized sources are not supported yet");
        }
        if (ctx.findClass(classFqn).isEmpty()) {
            throw new IllegalStateException("resolver bug: JSON-sourced class '"
                    + classFqn + "' unknown to the model");
        }
        // one row per record: its RAW TEXT, a Variant cell the database parses,
        // and the HIDDEN ROW ORDINAL, its place in the document: what a record
        // holds is rows of their own that find it by it. Not a class
        // property: excluded from bindings, so no serialize leaf or query
        // read ever sees it. A payload's records are the planner's cut
        // (DataSources), loaded by the plan: never rows in the statement.
        Type.RelationType row = new Type.RelationType(List.of(new Type.Column(DATA, VARIANT, Multiplicity.Bounded.ONE),
                new Type.Column(FRAME_ORDINAL, Type.Primitive.INTEGER, Multiplicity.Bounded.ONE)));
        return source(ctx, mappingFqn, classFqn, records(mappingFqn), new TypedSourceUrl(url,
                ExprType.one(Type.relation(row)), true), context);
    }

    /** What a record of a JSON connection says of itself, read of the row {@code rowVar}, one of {@code rows}: its place
     *  among the connection's records, from one, and its own text. Nothing where the rows are not a connection's
     *  records. */
    static Map<String, TypedSpec> ofItself(ModelContext ctx, TypedSpec rows, String rowVar) {
        TypedSpec from = rows;
        while (!from.children().isEmpty()) {
            from = from.children().get(0);
        }
        Type.RelationType type = Type.requireRelationSchema(rows.info().type());
        TypedVariable row = new TypedVariable(rowVar, ExprType.one(type));
        List<Type.Column> columns = type.columns();
        Type.Column data = columns.stream().filter(c -> c.name().equals(DATA)).findFirst().orElse(null);
        Type.Column place = columns.stream().filter(c -> c.name().equals(FRAME_ORDINAL)).findFirst().orElse(null);
        if (!(from instanceof TypedSourceUrl json) || !json.records() || data == null || place == null) {
            return Map.of();
        }
        ExprType whole = ExprType.one(Type.Primitive.INTEGER);
        Map<String, TypedSpec> out = new LinkedHashMap<>();
        out.put("number", new TypedNativeCall(new Callees(ctx).of(com.legend.builtin.Pure.PLUS__INTEGER_MANY),
                List.of(new TypedCollection(List.of(column(row, place), new TypedCInteger(1L, whole)),
                        new ExprType(Type.Primitive.INTEGER, new Multiplicity.Bounded(2, 2)))), whole));
        out.put("record", found(ctx, row, data));
        return out;
    }

    /** The columns that together say which object of a document each of {@code rows} is; none where they are rows of no
     *  document. */
    static List<Type.Column> keys(TypedSpec rows) {
        return !ofADocument(rows) ? List.of() : Type.requireRelationSchema(rows.info().type()).columns().stream()
                .filter(c -> c.name().equals(FRAME_ORDINAL) || c.name().equals(PLACE) || c.name().startsWith(KEY))
                .toList();
    }

    /** The columns that say, in turn, where what each of {@code rows} is made of stands in its document: a join gives
     *  those of its right side a prefix. None where the rows start at a table, whose order is its own. */
    static List<Type.Column> places(TypedSpec rows) {
        return !ofADocument(rows) ? List.of() : places(Type.requireRelationSchema(rows.info().type()));
    }

    static List<Type.Column> places(Type.RelationType row) {
        return row.columns().stream().filter(c -> c.name().endsWith(FRAME_ORDINAL) || c.name().endsWith(PLACE))
                .toList();
    }

    /** Whether {@code rows} are those of what a JSON document holds: a connection's, or one in a table's column, whose
     *  rows say which of the table's theirs is. */
    static boolean ofADocument(TypedSpec rows) {
        TypedSpec from = rows;
        while (!from.children().isEmpty()) {
            from = from.children().get(0);
        }
        return from instanceof TypedSourceUrl json && json.records()
                || Type.relationSchema(rows.info().type()) instanceof Type.RelationType row
                        && row.columns().stream().anyMatch(c -> c.name().startsWith(KEY));
    }

    /** The properties of {@code classFqn} whose values a record holds: those it stores, and those an association gives
     *  it, or a class it extends, that {@code mappingFqn} does not map. */
    private static List<Property> properties(ModelContext ctx, String mappingFqn, String classFqn) {
        List<Property> out = new ArrayList<>(ctx.storedProperties(classFqn));
        var mapped = ctx.findMapping(mappingFqn).orElseThrow().withIncludes(ctx::findMapping);
        for (TypedClass declaring : ctx.lineage(classFqn)) {
            for (String name : ctx.associationProperties(declaring.qualifiedName())) {
                String of = ctx.findAssociationOf(declaring.qualifiedName(), name).orElseThrow().qualifiedName();
                if (out.stream().noneMatch(p -> p.name().equals(name))
                        && mapped.stream().allMatch(m -> m.associationBinding(of) == null)) {
                    ctx.findProperty(classFqn, name).ifPresent(out::add);
                }
            }
        }
        return out;
    }

    /** Whether a record of {@code classFqn}, read in {@code mappingFqn}, holds the values of {@code property}. */
    static boolean holds(ModelContext ctx, String mappingFqn, String classFqn, String property) {
        return properties(ctx, mappingFqn, classFqn).stream().anyMatch(p -> p.name().equals(property));
    }

    /** The class of the objects {@code p} leads to; null where its values are plain. */
    private static Type.@Nullable ClassType objects(Property p) {
        return Type.asClassType(p.type()) instanceof Type.ClassType of && !PlatformTypes.isVariant(of) ? of : null;
    }

    /** The frame of the objects {@code of}'s records hold at {@code step}, one row an object: its own JSON, its
     *  record's keys, and in a list its place there. Of a step held to one, a row a record: what is there is asked where
     *  it is read. */
    static ClassSource held(ModelContext ctx, ClassSource of, RowReads.Step step) {
        TypedSpec records = of.pipeline();
        while (records instanceof TypedNavigate || records instanceof TypedJoinSlot) {
            records = records.children().get(0);
        }
        String setId = Objects.requireNonNull(of.setId());
        if (step.equals(ITSELF)) {
            TypedVariable r = new TypedVariable("r_record", ExprType.one(Type.requireRelationSchema(records.info().type())));
            return source(ctx, of.mappingFqn(), of.classFqn(), new Holder(setId, of.classFqn(), step).id(), keyed(records,
                    r, keys(records), DATA, record(ctx, setId, data(r)), null), of.context());
        }
        Property p = properties(ctx, of.mappingFqn(), of.classFqn()).stream().filter(q -> q.name().equals(step.property()))
                .findFirst().orElseThrow();
        return source(ctx, of.mappingFqn(), Objects.requireNonNull(objects(p)).fqn(),
                new Holder(setId, of.classFqn(), step).id(), step.one() ? under(ctx, setId, records, p)
                        : p.multiplicity().isMany() ? each(ctx, setId, records, p, DATA, VARIANT)
                        : alone(ctx, setId, records, p), of.context());
    }

    /** The id of the objects that the rows of {@code table}, a set's own, hold in a column as {@code property}. */
    static String inColumn(ClassSource table, String property) {
        return new Holder(rows(table.mappingFqn(), Objects.requireNonNull(table.setId())), table.classFqn(),
                new RowReads.Step(property, false)).id();
    }

    /** Whether {@code holder}'s objects are a table's rows, which hold a document in a column. */
    static boolean isRows(Holder holder) {
        return Holder.of(holder.setId()) == null && setOf(holder.setId()) != null;
    }

    /** The frame of the objects, of the class {@code of}, that the rows of {@code table} hold as {@code property}: a
     *  row for each of the table's whose column holds an object, {@code document} its JSON, found by the table's
     *  {@code key}. Where the key is the column itself, a row for each document that the column holds, found by its
     *  text: rows that hold the same one find the one record. */
    static ClassSource ofColumn(ModelContext ctx, ClassSource table, String property, Type.ClassType of,
            TypedSpec document, List<Type.Column> key) {
        TypedSpec rows = table.pipeline();
        while (rows instanceof TypedNavigate || rows instanceof TypedJoinSlot) {
            rows = rows.children().get(0);
        }
        TypedVariable r = new TypedVariable(table.rowVar(), ExprType.one(Type.requireRelationSchema(rows.info().type())));
        TypedSpec objects = new TypedFilter(rows, lambda(List.of(r), isObject(ctx, document)), rows.info(),
                TypedFilter.Stamp.NONE);
        return source(ctx, table.mappingFqn(), of.fqn(), inColumn(table, property), !isItself(key)
                ? keyed(objects, r, key, DATA, document.withInfo(ExprType.one(VARIANT)), null)
                : ofTheirTexts(ctx, objects, r, key.get(0)), table.context());
    }

    /** Whether rows are found by {@code key}, a document they hold, for want of a key of their own. */
    private static boolean isItself(List<Type.Column> key) {
        return key.size() == 1 && PlatformTypes.isVariant(key.get(0).type());
    }

    /** A record for each document that {@code rows} hold in {@code column}: its text, and the document read of it. */
    private static TypedSpec ofTheirTexts(ModelContext ctx, TypedSpec rows, TypedVariable row, Type.Column column) {
        Type.RelationType held = held(new Type.Column(DATA, VARIANT, Multiplicity.Bounded.ONE), List.of(column), false);
        Type.Column text = held.columns().get(1);
        ExprType texts = ExprType.one(Type.relation(new Type.RelationType(List.of(text))));
        TypedSpec each = new TypedDistinct(new TypedProject(rows, List.of(new TypedFuncCol(text.name(),
                lambda(List.of(row), found(ctx, row, column)), null)), texts), List.of(), texts);
        TypedVariable t = new TypedVariable("r_text", ExprType.one(Type.requireRelationSchema(texts.type())));
        return new TypedProject(each, List.of(
                new TypedFuncCol(DATA, lambda(List.of(t), new TypedNativeCall(fn(ctx,
                        "meta::pure::functions::variant::convert::fromJson", 1), List.of(column(t, text)),
                        ExprType.one(VARIANT))), null),
                new TypedFuncCol(text.name(), lambda(List.of(t), column(t, text)), null)),
                ExprType.one(Type.relation(held)));
    }

    /** {@code rows}, a table's with the {@code key}, each led under {@code slot} to the object, of the class
     *  {@code of}, that {@code id} names: the one its column holds. The row stays as it is. */
    static TypedSpec toColumn(ModelContext ctx, TypedSpec rows, String slot, Type.ClassType of, String id,
            List<Type.Column> key) {
        return new TypedNavigate(rows, Optional.of(slot), new TypedGetAll(of.fqn(), List.of(), false, false,
                new ExprType(of, Multiplicity.Bounded.ZERO_MANY), id), ofItsRecord(ctx, Type.requireRelationSchema(
                        rows.info().type()), key, held(new Type.Column(DATA, VARIANT, Multiplicity.Bounded.ONE), key,
                                false)), TypedNavigate.Form.PRE_MAP, rows.info());
    }

    /** What the JSON {@code document}, an object of {@code classFqn}, holds at the end of {@code path}. */
    static TypedSpec in(ModelContext ctx, String classFqn, TypedSpec document, List<RowReads.Step> path) {
        return behind(ctx, classFqn, document, path, true);
    }

    /** The JSON of the object that {@code row}, one of the set {@code setId}'s, is. */
    private static TypedSpec record(ModelContext ctx, String setId, TypedSpec data) {
        Holder holder = Holder.of(setId);
        return holder == null || !holder.step().one() ? data
                : valuesIn(ctx, data, VARIANT, Multiplicity.Bounded.ONE);
    }

    /** What each of {@code records} holds under {@code p}, whatever it is. */
    private static TypedSpec under(ModelContext ctx, String setId, TypedSpec records, Property p) {
        TypedVariable r = new TypedVariable("r_record", ExprType.one(Type.requireRelationSchema(records.info().type())));
        return keyed(records, r, keys(records), DATA, get(ctx, record(ctx, setId, data(r)), p.name()), null);
    }

    /** What {@code records} hold under {@code p}, a list, a row a value: it, as {@code type}, in the column
     *  {@code name}, its record's keys, and its place there. */
    private static TypedSpec each(ModelContext ctx, String setId, TypedSpec records, Property p, String name, Type type) {
        Type.RelationType record = Type.requireRelationSchema(records.info().type());
        TypedVariable r = new TypedVariable("r_record", ExprType.one(record));
        Type.Column value = new Type.Column(VALUE, type, Multiplicity.Bounded.ONE);
        Type.Column at = new Type.Column("u_frame_nth", Type.Primitive.INTEGER, Multiplicity.Bounded.ONE);
        List<Type.Column> beside = new ArrayList<>(record.columns());
        beside.addAll(List.of(value, at));
        TypedSpec rows = new TypedNativeCall(fn(ctx, "meta::pure::functions::relation::lateral", 2), List.of(records,
                lambda(List.of(r), new TypedCollectionRelation(valuesIn(ctx, get(ctx, record(ctx, setId, data(r)), p.name()), type,
                        p.multiplicity()), value.name(), at.name(), ExprType.one(Type.relation(new Type.RelationType(
                                List.of(value, at))))))), ExprType.one(Type.relation(new Type.RelationType(beside))));
        TypedVariable h = new TypedVariable("r_held", ExprType.one(new Type.RelationType(beside)));
        return keyed(rows, h, keys(records), name, column(h, value), column(h, at));
    }

    /** The object each of {@code records} holds as {@code p}, where it holds one: the record's own row, with no list to
     *  read. */
    private static TypedSpec alone(ModelContext ctx, String setId, TypedSpec records, Property p) {
        TypedVariable r = new TypedVariable("r_record", ExprType.one(Type.requireRelationSchema(records.info().type())));
        TypedSpec held = get(ctx, record(ctx, setId, data(r)), p.name());
        if (setOf(setId) != null) {
            // a column's is asked nothing, as a read of the column itself asks nothing: a row where it is an object
            return keyed(new TypedFilter(records, lambda(List.of(r), isObject(ctx, held)), records.info(),
                    TypedFilter.Stamp.NONE), r, keys(records), DATA, held.withInfo(ExprType.one(VARIANT)), null);
        }
        TypedSpec rows = keyed(records, r, keys(records), DATA, valuesIn(ctx, held, VARIANT, p.multiplicity()), null);
        if (Multiplicity.Bounded.ONE.equals(p.multiplicity())) {
            return rows;
        }
        TypedVariable h = new TypedVariable("r_held", ExprType.one(Type.requireRelationSchema(rows.info().type())));
        return new TypedFilter(rows, lambda(List.of(h), new TypedNativeCall(new Callees(ctx).isNotEmpty(),
                List.of(new TypedPropertyAccess(h, DATA, new ExprType(VARIANT, p.multiplicity()))),
                ExprType.one(Type.Primitive.BOOLEAN))), rows.info(), TypedFilter.Stamp.NONE);
    }

    /** Whether {@code json} is an object. */
    private static TypedSpec isObject(ModelContext ctx, TypedSpec json) {
        Callees callees = new Callees(ctx);
        return new TypedNativeCall(Objects.requireNonNull(callees.equal()), List.of(new TypedNativeCall(
                callees.of(com.legend.builtin.Pure.IS_KIND__VARIANT_0_1__STRING_1), List.of(json, new TypedCString("map",
                        ExprType.one(Type.Primitive.STRING))), new ExprType(Type.Primitive.BOOLEAN,
                                Multiplicity.Bounded.ZERO_ONE)), new com.legend.compiler.spec.typed.TypedCBoolean(true,
                                        ExprType.one(Type.Primitive.BOOLEAN))), ExprType.one(Type.Primitive.BOOLEAN));
    }

    /** {@code rows}, {@code row} one of them, as {@code value} in the column {@code name}, their record's {@code keys},
     *  and where they are a list's their place {@code at} in it. */
    private static TypedSpec keyed(TypedSpec rows, TypedVariable row, List<Type.Column> keys, String name,
            TypedSpec value, @Nullable TypedSpec at) {
        Type.RelationType held = held(new Type.Column(name, value.info().type(), value.info().multiplicity()), keys,
                at != null);
        List<TypedSpec> cells = new ArrayList<>(List.of(value));
        keys.forEach(k -> cells.add(column(row, k)));
        if (at != null) {
            cells.add(at);
        }
        List<TypedFuncCol> columns = new ArrayList<>();
        for (TypedSpec cell : cells) {
            columns.add(new TypedFuncCol(held.columns().get(columns.size()).name(), lambda(List.of(row), cell), null));
        }
        return new TypedProject(rows, columns, ExprType.one(Type.relation(held)));
    }

    /** The row of a {@code value} that a record with {@code keys} holds, in a list where {@code listed}. */
    private static Type.RelationType held(Type.Column value, List<Type.Column> keys, boolean listed) {
        List<Type.Column> out = new ArrayList<>(List.of(value));
        keys.forEach(k -> out.add(new Type.Column(KEY + (out.size() - 1),
                PlatformTypes.isVariant(k.type()) ? Type.Primitive.STRING : k.type(), k.multiplicity())));
        if (listed) {
            out.add(new Type.Column(PLACE, Type.Primitive.INTEGER, Multiplicity.Bounded.ONE));
        }
        return new Type.RelationType(out);
    }

    /** {@code classFqn} read of {@code rows}, each one's {@code data} its record's JSON. A plain value is a read of the
     *  cell, and so is a list of them in a document's own record. The values of any other list, and the objects a record
     *  holds, are rows of their own that find it by its keys: a list joined as a table's is, objects a step to their
     *  frame. */
    private static ClassSource source(ModelContext ctx, String mappingFqn, String classFqn, String setId, TypedSpec rows,
            StoreResolver.Context context) {
        Type.RelationType record = Type.requireRelationSchema(rows.info().type());
        List<Type.Column> keys = keys(rows);
        List<Type.Column> columns = new ArrayList<>(record.columns());
        TypedSpec pipeline = rows;
        Map<String, Function<TypedVariable, TypedSpec>> reads = new LinkedHashMap<>();
        Map<String, String> ones = new LinkedHashMap<>();
        for (Property p : properties(ctx, mappingFqn, classFqn)) {
            Type.ClassType of = objects(p);
            boolean list = of == null && p.multiplicity().isMany() && !(rows instanceof TypedSourceUrl);
            if (of == null && !list) {
                reads.put(p.name(), row -> inPlace(ctx, record(ctx, setId, data(row)), p, setOf(setId) != null));
                continue;
            }
            String slot = free(p.name(), columns);
            if (of == null) {
                TypedSpec values = each(ctx, setId, rows, p, VALUE, p.type());
                Type.RelationType held = Type.requireRelationSchema(values.info().type());
                Type.Column step = new Type.Column(slot, held, Multiplicity.Bounded.ONE);
                columns.add(step);
                pipeline = new TypedJoinSlot(pipeline, slot, values, ofItsRecord(ctx, record, keys, held),
                        ExprType.one(Type.relation(new Type.RelationType(columns))));
                reads.put(p.name(), row -> new TypedPropertyAccess(column(row, step), VALUE,
                        new ExprType(p.type(), Multiplicity.Bounded.ZERO_ONE)));
            } else {
                Type.Column step = new Type.Column(slot, of, Multiplicity.Bounded.ONE);
                pipeline = navigate(pipeline, columns, step, new Holder(setId, classFqn,
                        new RowReads.Step(p.name(), false)), ofItsRecord(ctx, record, keys, held(new Type.Column(DATA,
                                VARIANT, Multiplicity.Bounded.ONE), keys, p.multiplicity().isMany())));
                reads.put(p.name(), row -> column(row, step));
                if (setOf(setId) != null && !p.multiplicity().isMany()) {
                    ones.put(p.name(), step.name());
                    continue;
                }
                Type.Column one = new Type.Column(free(p.name(), columns), of, Multiplicity.Bounded.ONE);
                pipeline = navigate(pipeline, columns, one, new Holder(setId, classFqn,
                        new RowReads.Step(p.name(), true)), ofItsRecord(ctx, record, keys, held(new Type.Column(DATA,
                                VARIANT, Multiplicity.Bounded.ZERO_ONE), keys, false)));
                ones.put(p.name(), one.name());
            }
        }
        if (reads.isEmpty()) {
            throw new NotImplementedException("JSON-sourced class '" + classFqn
                    + "' declares no properties — nothing to realize");
        }
        Type.Column itself = new Type.Column(free("itself", columns), new Type.ClassType(classFqn), Multiplicity.Bounded.ONE);
        pipeline = navigate(pipeline, columns, itself, new Holder(setId, classFqn, ITSELF), ofItsRecord(ctx, record,
                keys, held(new Type.Column(DATA, VARIANT, Multiplicity.Bounded.ONE), keys, false)));
        Type.RelationType row = new Type.RelationType(columns);
        TypedVariable each = new TypedVariable("src_json", ExprType.one(row));
        Map<String, TypedSpec> bindings = new LinkedHashMap<>();
        reads.forEach((property, read) -> bindings.put(property, read.apply(each)));
        return new ClassSource(mappingFqn, classFqn, setId, pipeline, each.name(), new RowReads(bindings, each.name(),
                row, "", (cells, path) -> path.isEmpty() ? cells.apply(itself.name())
                        : path.size() == 1 && ones.get(path.get(0).property()) instanceof String one
                        ? cells.apply(one) : behind(ctx, classFqn, record(ctx, setId, cells.apply(DATA)), path,
                                setOf(setId) != null)), row, false, context);
    }

    /** What a record says its class by. */
    private static final String CLASS = "@type";

    /** What a row of {@code of}, an object of a document, holds as one of {@code below}, a class under its own: each
     *  plain value the class stores, and as {@code witness} a value where the record says it is of the class or of
     *  one under it. A record says a class under its own by its path, or by its name where no other class under its
     *  own has that name; with a name that several have, it is refused in legend-engine's words. Null where the rows
     *  are no document's, or the class is not under theirs. */
    static @Nullable Map<String, TypedSpec> as(ModelContext ctx, ClassSource of, String below, String witness) {
        String setId = of.setId();
        if (setId == null || mappingOf(setId) == null || !ctx.subtree(of.classFqn()).contains(below)) {
            return null;
        }
        TypedVariable row = new TypedVariable(of.rowVar(), ExprType.one(of.rowType()));
        TypedSpec json = record(ctx, setId, data(row));
        boolean records = Holder.of(setId) == null && setOf(setId) == null;
        Map<String, TypedSpec> out = new LinkedHashMap<>();
        for (Property p : properties(ctx, of.mappingFqn(), below)) {
            if (objects(p) == null && (records || !p.multiplicity().isMany())) {
                out.put(p.name(), inPlace(ctx, json, p, setOf(setId) != null));
            }
        }
        Map<String, List<String>> named = new java.util.TreeMap<>();
        for (String c : ctx.subtree(of.classFqn())) {
            named.computeIfAbsent(ChainDispatch.nameOf(c), n -> new ArrayList<>()).add(c);
        }
        java.util.Set<String> names = new java.util.TreeSet<>();
        for (String c : java.util.stream.Stream.concat(java.util.stream.Stream.of(below), ctx.subtree(below).stream())
                .toList()) {
            names.add(c);
            if (named.getOrDefault(ChainDispatch.nameOf(c), List.of()).size() == 1) {
                names.add(ChainDispatch.nameOf(c));
            }
        }
        ExprType text = ExprType.one(Type.Primitive.STRING);
        ExprType flag = ExprType.one(Type.Primitive.BOOLEAN);
        ExprType maybe = new ExprType(Type.Primitive.BOOLEAN, Multiplicity.Bounded.ZERO_ONE);
        TypedSpec said = new TypedCast(get(ctx, json, CLASS), Type.Primitive.STRING,
                new ExprType(Type.Primitive.STRING, Multiplicity.Bounded.ZERO_ONE), TypedCast.PURE_CAST);
        TypedSpec is = new com.legend.compiler.spec.typed.TypedIf(oneOf(ctx, said, names),
                new com.legend.compiler.spec.typed.TypedCBoolean(true, flag), Optional.empty(), maybe);
        for (Map.Entry<String, List<String>> several : named.entrySet()) {
            if (several.getValue().size() > 1) {
                TypedSpec raise = new TypedNativeCall(new Callees(ctx).fail(), List.of(new TypedCString(
                        "multiple class matches [" + several.getValue().stream().sorted()
                                .collect(java.util.stream.Collectors.joining(", ")) + "] for " + several.getKey(), text)),
                        flag);
                is = new com.legend.compiler.spec.typed.TypedIf(oneOf(ctx, said, List.of(several.getKey())), raise,
                        Optional.of(is), maybe);
            }
        }
        out.put(witness, is);
        return out;
    }

    /** Whether {@code text} is one of {@code names}. */
    private static TypedSpec oneOf(ModelContext ctx, TypedSpec text, java.util.Collection<String> names) {
        ExprType one = ExprType.one(Type.Primitive.STRING);
        TypedFunction in = ctx.findFunction("meta::pure::functions::collection::in").stream()
                .filter(f -> f.parameters().size() == 2
                        && f.parameters().get(0).multiplicity().equals(Multiplicity.Bounded.ZERO_ONE))
                .findFirst().orElseThrow();
        return new TypedNativeCall(in, List.of(text, new TypedCollection(
                names.stream().<TypedSpec>map(n -> new TypedCString(n, one)).toList(),
                new ExprType(Type.Primitive.STRING, new Multiplicity.Bounded(names.size(), names.size())))),
                ExprType.one(Type.Primitive.BOOLEAN));
    }

    private static String free(String name, List<Type.Column> columns) {
        return columns.stream().anyMatch(c -> c.name().equals(name)) ? free(name + "_", columns) : name;
    }

    /** {@code rows}, those of {@code columns}, each led to the objects that {@code holder} names by {@code step}, a
     *  column more. */
    private static TypedSpec navigate(TypedSpec rows, List<Type.Column> columns, Type.Column step, Holder holder,
            TypedLambda on) {
        columns.add(step);
        return new TypedNavigate(rows, Optional.of(step.name()), new TypedGetAll(((Type.ClassType) step.type()).fqn(),
                List.of(), false, false, new ExprType(step.type(), Multiplicity.Bounded.ZERO_MANY), holder.id()), on,
                TypedNavigate.Form.PRE_MAP, ExprType.one(Type.relation(new Type.RelationType(columns))));
    }

    /** Whether a record of {@code classFqn} holds all that {@code path} leads through: no step of it is one that
     *  {@code mappingFqn} maps an association for. */
    static boolean holds(ModelContext ctx, String mappingFqn, String classFqn, List<RowReads.Step> path) {
        String at = classFqn;
        for (RowReads.Step step : path) {
            Property p = at == null ? null : properties(ctx, mappingFqn, at).stream()
                    .filter(q -> q.name().equals(step.property())).findFirst().orElse(null);
            if (p == null) {
                return false;
            }
            Type.ClassType of = objects(p);
            at = of == null ? null : of.fqn();
        }
        return true;
    }

    /** What {@code json}, a record of {@code classFqn}, holds at the end of {@code path}: plain values, one list where a
     *  step of it leads to many. {@code column}: whether a table's column holds the record. */
    private static TypedSpec behind(ModelContext ctx, String classFqn, TypedSpec json, List<RowReads.Step> path,
            boolean column) {
        TypedSpec read = null;
        for (int i = 0; i < path.size(); i++) {
            RowReads.Step step = path.get(i);
            if (step.one() && i < path.size() - 1 && read != null && read.info().multiplicity().isMany()) {
                throw new NotImplementedException(com.legend.error.CatalogFeature.M2M_TRANSFORM_OVER_TO_MANY, "toOne() of the '"
                        + step.property() + "' of several objects of a JSON document is not supported yet");
            }
            read = read == null ? inPlace(ctx, json, ctx.findProperty(classFqn, step.property()).orElseThrow(), column)
                    : SourceQueries.walked(ctx, read, List.of(new RowReads.Step(step.property(), false)));
            read = step.one() ? one(ctx, read) : read;
        }
        return Objects.requireNonNull(read);
    }

    /** {@code value}, held to one by {@code toOne()}. */
    static TypedSpec one(ModelContext ctx, TypedSpec value) {
        return new TypedNativeCall(new Callees(ctx).of(com.legend.builtin.Pure.TO_ONE__T_MANY), List.of(value),
                ExprType.one(value.info().type()));
    }

    /** What makes a row {@code held} one of the {@code record}'s, whose keys are {@code keys}. */
    private static TypedLambda ofItsRecord(ModelContext ctx, Type.RelationType record, List<Type.Column> keys,
            Type.RelationType held) {
        Callees callees = new Callees(ctx);
        TypedVariable r = new TypedVariable("r_record", ExprType.one(record));
        TypedVariable h = new TypedVariable("r_held", ExprType.one(held));
        TypedSpec on = null;
        for (int i = 0; i < keys.size(); i++) {
            TypedSpec same = new TypedNativeCall(Objects.requireNonNull(callees.equal()), List.of(
                    found(ctx, r, keys.get(i)), column(h, held.columns().get(i + 1))),
                    ExprType.one(Type.Primitive.BOOLEAN));
            on = on == null ? same : new TypedNativeCall(callees.and(), List.of(on, same),
                    ExprType.one(Type.Primitive.BOOLEAN));
        }
        return lambda(List.of(r, h), Objects.requireNonNull(on));
    }

    /** What the record {@code json} holds under {@code p}. {@code column}: whether a table's column holds the record,
     *  whose objects are asked nothing, as those a program converts. */
    private static TypedSpec inPlace(ModelContext ctx, TypedSpec json, Property p, boolean column) {
        TypedSpec v = get(ctx, json, p.name());
        boolean object = objects(p) != null;
        if (p.multiplicity().isMany() && !object || isDate(p.type())) {
            v = valuesIn(ctx, v, p.type(), p.multiplicity().isMany() ? p.multiplicity() : Multiplicity.Bounded.ZERO_ONE);
        } else if (!PlatformTypes.isVariant(p.type())) {
            // the platform's own to(@T) seam: -> becomes ->> + CAST
            v = new TypedCast(v, p.type(), new ExprType(p.type(), object ? p.multiplicity()
                    : Multiplicity.Bounded.ZERO_ONE), object && column && !p.multiplicity().isMany()
                            ? com.legend.builtin.Pure.AT_VARIANT_CONVERT_TO.get(0) : TypedCast.PURE_CAST);
        }
        // conform to the declared [1] BY EMISSION (toOne erases
        // value-wise in SQL — an absent key stays a NULL cell)
        return !Multiplicity.Bounded.ONE.equals(p.multiplicity()) || object ? v : new TypedNativeCall(
                fn(ctx, com.legend.builtin.Pure.Lite.TRUST_ONE, 1), List.of(v), ExprType.one(p.type()));
    }

    /** The property whose list of plain values {@code read} reads of its record's cell; null where it reads none. */
    static @Nullable String listRead(TypedSpec read) {
        return read instanceof TypedNativeCall c && com.legend.builtin.Pure.AT_LEGEND_LITE_VALUES_IN
                .contains(c.callee().id()) && c.info().multiplicity().isMany()
                && c.args().get(0) instanceof TypedNativeCall get && get.args().get(1) instanceof TypedCString key
                        ? key.value() : null;
    }

    private static boolean isDate(Type type) {
        return type == Type.Primitive.DATE || type == Type.Primitive.DATE_TIME;
    }

    /** The document's reader of a property's values ({@code Pure.Lite.VALUES_IN}). */
    private static TypedSpec valuesIn(ModelContext ctx, TypedSpec json, Type type, Multiplicity size) {
        Type any = new Type.ClassType(PlatformTypes.ANY);
        return new TypedNativeCall(fn(ctx, com.legend.builtin.Pure.Lite.VALUES_IN, 3),
                List.of(json, new TypedTypeRef(type, ExprType.one(type)),
                        new TypedTypeRef(any, new ExprType(any, size))), new ExprType(type, size));
    }

    private static TypedSpec data(TypedVariable row) {
        return new TypedPropertyAccess(row, DATA, ExprType.one(VARIANT));
    }

    /** What {@code row} is found by in its {@code column}: a document, which nothing compares, by its text. */
    private static TypedSpec found(ModelContext ctx, TypedVariable row, Type.Column column) {
        TypedSpec read = column(row, column);
        return !PlatformTypes.isVariant(column.type()) ? read : new TypedNativeCall(fn(ctx,
                "meta::pure::functions::string::toString", 1), List.of(read),
                new ExprType(Type.Primitive.STRING, column.multiplicity()));
    }

    private static TypedSpec column(TypedVariable row, Type.Column column) {
        return new TypedPropertyAccess(row, column.name(), new ExprType(column.type(), column.multiplicity()));
    }

    /** What the record {@code json} holds under {@code key}. */
    private static TypedSpec get(ModelContext ctx, TypedSpec json, String key) {
        // the STRING-key overload (real get.pure has two 2-arg forms:
        // String key and Integer index — audit slice 2 registered both)
        TypedFunction getFn = ctx.findFunction(com.legend.builtin.NativeFn.ResolverForm.VARIANT_GET.fqn())
                .stream()
                .filter(f -> f.parameters().size() == 2
                        && f.parameters().get(1).type() == Type.Primitive.STRING)
                .findFirst().orElseThrow(() -> new IllegalStateException(
                        "resolver bug: the String-key variant get overload"
                        + " is not in the catalog"));
        return new TypedNativeCall(getFn, List.of(json, new TypedCString(key, ExprType.one(Type.Primitive.STRING))),
                new ExprType(VARIANT, Multiplicity.Bounded.ZERO_ONE));
    }

    private static TypedLambda lambda(List<TypedVariable> over, TypedSpec body) {
        return new TypedLambda(over.stream().map(TypedVariable::name).toList(), List.of(body),
                ExprType.one(new Type.FunctionType(
                        over.stream().map(v -> new Type.Param(v.info().type(), v.info().multiplicity())).toList(),
                        new Type.Param(body.info().type(), body.info().multiplicity()))));
    }

    private static TypedFunction fn(ModelContext ctx, String fqn, int arity) {
        List<TypedFunction> fns = ctx.findFunction(fqn).stream()
                .filter(f -> f.parameters().size() == arity).toList();
        if (fns.size() != 1) {
            throw new IllegalStateException("resolver bug: expected exactly"
                    + " one " + arity + "-arg '" + fqn + "' in the catalog,"
                    + " found " + fns.size());
        }
        return fns.get(0);
    }

    /** ONE from()-scope entry (StoreResolver.fromContext): the re-scoped
     * Context; the runtime rides ALONGSIDE an explicit mapping (a
     * self-sourced M2M's upstream dispatch needs the candidate set). */
    static StoreResolver.Context fromContext(
            com.legend.compiler.spec.typed.TypedFrom fr,
            StoreResolver.Context outer,
            java.util.Map<String, com.legend.compiler.spec.typed.TypedSpec>
                    letBindings) {
        if (fr.runtimeValue() != null) {
            throw com.legend.compiler.spec.typed.ExecutionContext.notKnown(fr.runtimeValue());
        }
        return scoped(fr, outer, letBindings).withExecutedExtent(fr.executedExtent())
                .withExtentFrame(fr.extentFrame());
    }

    /** {@code outer} as {@code fr} says otherwise. A runtime it names, declared or written as a value, stands alone:
     *  no model connection of the enclosing context's is read under it. */
    private static StoreResolver.Context scoped(com.legend.compiler.spec.typed.TypedFrom fr,
            StoreResolver.Context outer, Map<String, TypedSpec> letBindings) {
        Map<String, String> json = fr.jsonSources();
        boolean ownRuntime = json != null || fr.runtime().isPresent();
        if (!ownRuntime && fr.chainMappings() == null && fr.mapping().isEmpty()) {
            return outer;
        }
        return new StoreResolver.Context(
                fr.mapping().isPresent() ? fr.mapping().get().fullPath()
                        : fr.runtime().isPresent() ? null : outer.explicitMapping(),
                fr.runtime().isPresent() ? fr.runtime().get().fullPath() : outer.runtimeFqn(),
                ownRuntime || fr.chainMappings() != null ? fr.chainMappings() : outer.chainMappings(),
                json != null ? substituteUrlParams(json, letBindings) : ownRuntime ? null : outer.jsonSources(), null)
                .withAlone(outer.alone());
    }
}
