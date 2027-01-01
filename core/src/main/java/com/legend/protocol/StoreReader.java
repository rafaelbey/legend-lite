// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;
import com.legend.json.JsonCursor;
import com.legend.protocol.Protocol.PRelOp;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.legend.protocol.DomainReader.orEmpty;

/**
 * The relational store read back -- the mirror of {@link ProtocolEmitter}'s {@code relational} (the
 * {@code ###Relational} Database), its schemas, tables, views, joins, filters and milestoning, the
 * relational OPERATION trees ({@code relOp}) mappings share, and the {@code relationalMapper}
 * ({@code ###QueryPostProcessor}). Keys the emitter writes only when non-empty read back empty when absent. Each
 * object is one switch over its fields ({@link Fields}).
 */
final class StoreReader {

    private StoreReader() {
    }

    static Protocol.Element database(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PPointer> includedStores = null;
        List<Protocol.PIncludedStoreSpec> specs = null;
        List<Protocol.PDbSchema> schemas = null;
        List<Protocol.PDbJoin> joins = null;
        List<Protocol.PDbFilter> filters = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                // a list older JSON leaves out is empty, as the engine's Database and Store start it
                case "includedStores" -> includedStores = w.list(c -> DomainReader.pointer(c, "STORE"));
                case "includedStoreSpecifications" -> {
                    specs = w.objects("included store specification", StoreReader::includedStoreSpec);
                    if (specs.isEmpty()) {
                        throw Fields.refuse("an empty includedStoreSpecifications (the wire omits it)");
                    }
                }
                case "schemas" -> schemas = w.objects("schema", StoreReader::schema);
                case "joins" -> joins = w.objects("join", StoreReader::join);
                case "filters" -> filters = w.list(StoreReader::filter);
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = w.nonEmpty(DomainReader.taggedValues(w));
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDatabase(w.need(pkg, "package"), w.need(name, "name"), orEmpty(includedStores),
                orEmpty(specs), orEmpty(schemas), orEmpty(joins), orEmpty(filters), orEmpty(stereotypes),
                orEmpty(taggedValues), pos);
    }

    private static Protocol.PDbFilter filter(JsonCursor c) {
        Fields f = Fields.open(c, "filter");
        String type = f.type();
        if (type == null) {
            throw f.refuseHere("a filter without its _type");
        }
        return f.read(x -> {
            String name = null;
            PRelOp operation = null;
            SourceInfo pos = null;
            for (String k; (k = x.next()) != null; ) {
                switch (k) {
                    case "name" -> name = x.str();
                    case "operation" -> operation = relOp(x.value());
                    case "sourceInformation" -> pos = x.span();
                    default -> throw x.unknown();
                }
            }
            return new Protocol.PDbFilter(type, x.need(name, "name"), x.need(operation, "operation"), pos);
        });
    }

    /** {@code include <storeType> <path>}: the pointer and the entry share one span. */
    private static Protocol.PIncludedStoreSpec includedStoreSpec(Fields s) {
        String path = null;
        SourceInfo inner = null;
        boolean pointer = false;
        String storeType = null;
        SourceInfo outer = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "packageableElementPointer" -> {
                    PathAndSpan p = s.obj(StoreReader::pathAndSpan);
                    path = p.path();
                    inner = p.pos();
                    pointer = true;
                }
                case "storeType" -> storeType = s.str();
                case "sourceInformation" -> outer = s.span();
                default -> throw s.unknown();
            }
        }
        s.need(pointer, "packageableElementPointer");
        sameSpan(inner, outer, "included store specification");
        return new Protocol.PIncludedStoreSpec(java.util.Objects.requireNonNull(path), s.need(storeType, "storeType"),
                outer);
    }

    private record PathAndSpan(String path, @com.legend.base.Nullable SourceInfo pos) {
    }

    private static PathAndSpan pathAndSpan(Fields p) {
        String path = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "path" -> path = p.str();
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new PathAndSpan(p.need(path, "path"), pos);
    }

    static void sameSpan(@com.legend.base.Nullable SourceInfo a, @com.legend.base.Nullable SourceInfo b,
            String what) {
        if (!java.util.Objects.equals(a, b)) {
            throw Fields.refuse(what + ": two spans the emitter writes from one (" + a + ", " + b + ")");
        }
    }

    private static Protocol.PDbJoin join(Fields j) {
        String name = null;
        PRelOp operation = null;
        SourceInfo pos = null;
        for (String k; (k = j.next()) != null; ) {
            switch (k) {
                case "name" -> name = j.str();
                case "operation" -> operation = relOp(j.value());
                case "sourceInformation" -> pos = j.span();
                default -> throw j.unknown();
            }
        }
        return new Protocol.PDbJoin(j.need(name, "name"), j.need(operation, "operation"), pos);
    }

    /** A list older JSON leaves out is empty where the engine's {@code Schema} and {@code Table} start it empty. */
    private static Protocol.PDbSchema schema(Fields s) {
        String name = null;
        List<Protocol.PDbTable> tables = null;
        List<Protocol.PDbView> views = null;
        List<Protocol.PDbTable> functions = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "name" -> name = s.str();
                case "tables" -> tables = s.objects("table", StoreReader::table);
                case "views" -> views = s.objects("view", StoreReader::view);
                case "tabularFunctions" -> functions = s.objects("tabular function", StoreReader::tabularFunction);
                case "stereotypes" -> stereotypes = s.nonEmpty(DomainReader.stereotypes(s));
                case "taggedValues" -> taggedValues = s.nonEmpty(DomainReader.taggedValues(s));
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PDbSchema(s.need(name, "name"), orEmpty(tables), orEmpty(views), orEmpty(functions),
                orEmpty(stereotypes), orEmpty(taggedValues), pos);
    }

    private static Protocol.PDbTable table(Fields t) {
        String name = null;
        List<Protocol.PDbColumn> columns = null;
        List<Protocol.PMilestoning> milestoning = null;
        List<String> primaryKey = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "name" -> name = t.str();
                case "columns" -> columns = t.objects("column", StoreReader::column);
                case "milestoning" -> milestoning = t.list(StoreReader::milestoning);
                case "primaryKey" -> primaryKey = t.strings();
                case "stereotypes" -> stereotypes = t.nonEmpty(DomainReader.stereotypes(t));
                case "taggedValues" -> taggedValues = t.nonEmpty(DomainReader.taggedValues(t));
                case "sourceInformation" -> pos = t.span();
                default -> throw t.unknown();
            }
        }
        return new Protocol.PDbTable(t.need(name, "name"), orEmpty(columns), orEmpty(milestoning),
                orEmpty(primaryKey), orEmpty(stereotypes), orEmpty(taggedValues), pos);
    }

    /** A tabular function's slim wire: columns, name and span only. */
    private static Protocol.PDbTable tabularFunction(Fields t) {
        String name = null;
        List<Protocol.PDbColumn> columns = null;
        SourceInfo pos = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "name" -> name = t.str();
                case "columns" -> columns = t.objects("column", StoreReader::column);
                case "sourceInformation" -> pos = t.span();
                default -> throw t.unknown();
            }
        }
        return new Protocol.PDbTable(t.need(name, "name"), t.need(columns, "columns"), List.of(), List.of(),
                List.of(), List.of(), pos);
    }

    private static Protocol.PDbColumn column(Fields c) {
        String name = null;
        Protocol.PDbType type = null;
        boolean nullable = false;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "name" -> name = c.str();
                case "type" -> type = c.obj(StoreReader::columnType);
                // nullable left out, or written null, is false: the engine's Column holds a primitive boolean
                case "nullable" -> nullable = !c.nullValue() && c.bool();
                case "stereotypes" -> stereotypes = c.nonEmpty(DomainReader.stereotypes(c));
                case "taggedValues" -> taggedValues = c.nonEmpty(DomainReader.taggedValues(c));
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        return new Protocol.PDbColumn(c.need(name, "name"), nullable, c.need(type, "type"), orEmpty(stereotypes),
                orEmpty(taggedValues), pos);
    }

    private static Protocol.PDbType columnType(Fields t) {
        String kind = t.type();
        if (kind == null) {
            throw t.refuseHere("a column type without its _type");
        }
        Long size = null;
        Long precision = null;
        Long scale = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "size" -> size = t.lng();
                case "precision" -> precision = t.lng();
                case "scale" -> scale = t.lng();
                default -> throw t.unknown();
            }
        }
        return new Protocol.PDbType(kind, size, precision, scale);
    }

    private static Protocol.PMilestoning milestoning(JsonCursor c) {
        Fields m = Fields.open(c, "milestoning");
        String type = m.type();
        boolean business = "businessMilestoning".equals(type);
        boolean processing = "processingMilestoning".equals(type);
        boolean snapshot = "businessSnapshotMilestoning".equals(type) || "processingSnapshotMilestoning".equals(type);
        if (!business && !processing && !snapshot) {
            throw m.refuseHere("no reader rule for milestoning _type '" + type + "'");
        }
        return m.read(x -> {
            String from = null;
            String thru = null;
            Boolean inclusive = null;
            Protocol.PDateTimeLit infinity = null;
            String snapshotDate = null;
            SourceInfo pos = null;
            String fromKey = business ? "from" : "in";
            String thruKey = business ? "thru" : "out";
            String inclusiveKey = business ? "thruIsInclusive" : "outIsInclusive";
            for (String k; (k = x.next()) != null; ) {
                if (k.equals("sourceInformation")) {
                    pos = x.span();
                } else if (snapshot && k.equals("snapshotDate")) {
                    snapshotDate = x.str();
                } else if (!snapshot && k.equals(fromKey)) {
                    from = x.str();
                } else if (!snapshot && k.equals(thruKey)) {
                    thru = x.str();
                } else if (!snapshot && k.equals(inclusiveKey)) {
                    inclusive = x.bool();
                } else if (!snapshot && k.equals("infinityDate")) {
                    infinity = x.obj(StoreReader::infinity);
                } else {
                    throw x.unknown();
                }
            }
            if (business) {
                return new Protocol.PBusinessMilestoning(x.need(from, "from"), x.need(thru, "thru"),
                        x.need(inclusive, "thruIsInclusive"), infinity, pos);
            }
            if (processing) {
                return new Protocol.PProcessingMilestoning(x.need(from, "in"), x.need(thru, "out"),
                        x.need(inclusive, "outIsInclusive"), infinity, pos);
            }
            String date = x.need(snapshotDate, "snapshotDate");
            return "businessSnapshotMilestoning".equals(type) ? new Protocol.PBusinessSnapshotMilestoning(date, pos)
                    : new Protocol.PProcessingSnapshotMilestoning(date, pos);
        });
    }

    /** The optional infinity date: {@code dateTime} when the value has a time part, else {@code strictDate}. */
    private static Protocol.PDateTimeLit infinity(Fields d) {
        String type = d.type();
        String value = null;
        SourceInfo pos = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "value" -> value = d.str();
                case "sourceInformation" -> pos = d.span();
                default -> throw d.unknown();
            }
        }
        Protocol.PDateTimeLit lit = new Protocol.PDateTimeLit(d.need(value, "value"), pos);
        if (!lit.wireType().equals(type)) {
            throw Fields.refuse("an infinity date '" + lit.value() + "' tagged " + type);
        }
        return lit;
    }

    private static Protocol.PDbView view(Fields v) {
        Protocol.PViewFilter filter = null;
        String name = null;
        List<Protocol.PViewColumnMapping> columns = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        Boolean distinct = null;
        List<PRelOp> groupBy = null;
        List<String> primaryKey = null;
        SourceInfo pos = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "filter" -> filter = v.obj(StoreReader::viewFilter);
                case "name" -> name = v.str();
                // a list older JSON leaves out is empty, as the engine's View starts it
                case "columnMappings" -> columns = v.objects("view column mapping", StoreReader::viewColumn);
                case "stereotypes" -> stereotypes = v.nonEmpty(DomainReader.stereotypes(v));
                case "taggedValues" -> taggedValues = v.nonEmpty(DomainReader.taggedValues(v));
                case "distinct" -> distinct = v.bool();
                case "groupBy" -> groupBy = v.list(StoreReader::relOp);
                case "primaryKey" -> primaryKey = v.strings();
                case "sourceInformation" -> pos = v.span();
                default -> throw v.unknown();
            }
        }
        return new Protocol.PDbView(v.need(name, "name"), orEmpty(columns), orEmpty(stereotypes),
                orEmpty(taggedValues), v.need(distinct, "distinct"), filter, orEmpty(groupBy), orEmpty(primaryKey),
                pos);
    }

    private static Protocol.PViewFilter viewFilter(Fields f) {
        FilterPtr ptr = null;
        List<Protocol.PJoinPtr> joins = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "filter" -> ptr = f.obj(StoreReader::filterPointer);
                case "joins" -> joins = f.list(StoreReader::joinPtr);
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        FilterPtr p = f.need(ptr, "filter");
        return new Protocol.PViewFilter(p.db(), p.name(), orEmpty(joins), pos);
    }

    /** A view filter's pointer: its database (or none) and its name. */
    private record FilterPtr(@com.legend.base.Nullable String db, String name) {
    }

    private static FilterPtr filterPointer(Fields p) {
        String db = null;
        String name = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "db" -> db = p.str();
                case "name" -> name = p.str();
                default -> throw p.unknown();
            }
        }
        return new FilterPtr(db, p.need(name, "name"));
    }

    private static Protocol.PViewColumnMapping viewColumn(Fields c) {
        String name = null;
        PRelOp operation = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "name" -> name = c.str();
                case "operation" -> operation = relOp(c.value());
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        return new Protocol.PViewColumnMapping(c.need(name, "name"), c.need(operation, "operation"), pos);
    }

    // ---------------------------------------------------------------------
    // Relational operations
    // ---------------------------------------------------------------------

    /** The reader rule for each relational-operation {@code _type}. */
    private static final Map<String, Function<Fields, PRelOp>> REL_OPS = Map.of(
            "relationalLambda", StoreReader::relationalLambda,
            "lambdaParameter", StoreReader::lambdaParameter,
            "dynaFunc", StoreReader::dynaFunc,
            "column", StoreReader::columnRef,
            "elemtWithJoins", StoreReader::elemtWithJoins,
            "literalList", StoreReader::literalList,
            "literal", StoreReader::literal);

    /** A relational operation, the cursor at it. */
    static PRelOp relOp(JsonCursor c) {
        Fields w = Fields.open(c, "relational operation");
        return w.read(REL_OPS, w.type(), "relational operation");
    }

    private static PRelOp relationalLambda(Fields w) {
        List<String> names = null;
        PRelOp body = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "parameterNames" -> names = w.strings();
                case "body" -> body = relOp(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PRelLambda(w.need(names, "parameterNames"), w.need(body, "body"), pos);
    }

    private static PRelOp lambdaParameter(Fields w) {
        String name = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PLambdaParam(w.need(name, "name"), pos);
    }

    private static PRelOp dynaFunc(Fields w) {
        String name = null;
        List<PRelOp> params = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "funcName" -> name = w.str();
                case "parameters" -> {
                    // read here, not through Fields.list and a method reference: two stack frames fewer a level of
                    // nesting (PR #322's second audit, S1)
                    JsonCursor c = w.array();
                    params = new ArrayList<>(4);
                    while (c.nextItem()) {
                        params.add(relOp(c));
                    }
                }
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDynaFunc(w.need(name, "funcName"), w.need(params, "parameters"), pos);
    }

    private static PRelOp columnRef(Fields w) {
        String column = null;
        Protocol.PTablePtr table = null;
        String alias = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "column" -> column = w.str();
                case "table" -> table = tablePtr(w.value());
                case "tableAlias" -> alias = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PColumnRef(w.need(column, "column"), w.need(table, "table"), w.need(alias, "tableAlias"),
                pos);
    }

    private static PRelOp elemtWithJoins(Fields w) {
        List<Protocol.PJoinPtr> joins = null;
        PRelOp element = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "joins" -> joins = w.list(StoreReader::joinPtr);
                case "relationalElement" -> element = relOp(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PElemtWithJoins(w.need(joins, "joins"), element, pos);
    }

    private static PRelOp literalList(Fields w) {
        List<PRelOp> values = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "values" -> values = w.objects("literal list item", StoreReader::listItem);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PRelLiteralList(w.need(values, "values"), pos);
    }

    private static PRelOp literal(Fields w) {
        Object value = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "value" -> value = literalValue(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PRelLiteral(w.need(value, "value"), pos);
    }

    /**
     * One element of a {@code literalList}: a {@code literal} wrapper whose {@code value} is the element
     * itself, written WITHOUT a {@code _type} (the engine's {@code Object}-typed field): its kind is told
     * by the field only that kind has.
     */
    private static PRelOp listItem(Fields wrapper) {
        wrapper.type("literal");
        PRelOp value = null;
        for (String k; (k = wrapper.next()) != null; ) {
            if (k.equals("value")) {
                Fields v = Fields.open(wrapper.value(), "literal list value");
                String kind = untypedKind(v.keysAhead());
                value = v.read(REL_OPS, kind, "untyped literal list value");
            } else {
                throw wrapper.unknown();
            }
        }
        return wrapper.need(value, "value");
    }

    private static @com.legend.base.Nullable String untypedKind(Set<String> v) {
        return v.contains("funcName") ? "dynaFunc" : v.contains("column") ? "column"
                : v.contains("joins") ? "elemtWithJoins" : v.contains("values") ? "literalList"
                : v.contains("body") ? "relationalLambda" : v.contains("name") ? "lambdaParameter"
                : v.contains("value") ? "literal" : null;
    }

    /** A literal's value, the cursor at it: a string, or a number kept as the parser holds it (a long, else a double). */
    private static Object literalValue(JsonCursor c) {
        int at = c.offset();
        if (c.kind() == JsonCursor.STRING) {
            return c.string();
        }
        if (c.kind() == JsonCursor.NUMBER) {
            Json.Num n = c.number();
            if (n.isInteger()) {
                return n.longValue();
            }
            // any spelling of the number (1.50, 1e3): the engine reads the Double and writes and prints it back as
            // Java spells it (1.5, 1000.0), as lite does
            return n.token() != null ? Double.parseDouble(n.token()) : n.doubleValue();
        }
        throw Fields.refuseAt("a relational literal that is neither a string nor a number: " + Fields.abbreviate(c), c,
                at);
    }

    /**
     * {@code {"_type":"Table", [database, mainTableDb,] schema, sourceInformation, table}}, the cursor at it. Older JSON
     * (the engine's Pure-side serializer) spells its {@code _type} {@code "table"} and may give the {@code database}
     * alone; the engine keeps both as written ({@code TablePtr} is a plain object) and its mapping compile reads
     * neither the spelling nor a missing {@code mainTableDb}. A {@code mainTableDb} alone does not compile there
     * ("Can't resolve from 'null' path"): refused.
     */
    static Protocol.PTablePtr tablePtr(JsonCursor c) {
        return Fields.open(c, "table pointer").read(t -> {
            String type = t.type();
            if (type == null) {
                throw t.refuseHere(t.where() + " has no '_type'");
            }
            if (!type.equals("Table") && !type.equals("table")) {
                throw Fields.refuse("table pointer._type is '" + type + "': 'Table', or the older 'table'");
            }
            String db = null;
            String mainDb = null;
            String schema = null;
            String table = null;
            SourceInfo pos = null;
            for (String k; (k = t.next()) != null; ) {
                switch (k) {
                    case "database" -> db = t.str();
                    case "mainTableDb" -> mainDb = t.str();
                    case "schema" -> schema = t.str();
                    case "table" -> table = t.str();
                    case "sourceInformation" -> pos = t.span();
                    default -> throw t.unknown();
                }
            }
            if (db == null && mainDb != null) {
                throw Fields.refuse("a table pointer with a mainTableDb and no database: the engine cannot resolve it");
            }
            return new Protocol.PTablePtr(db, mainDb, t.need(schema, "schema"), t.need(table, "table"), pos,
                    type.equals("Table") ? null : type);
        });
    }

    /** A join pointer, the cursor at it. */
    static Protocol.PJoinPtr joinPtr(JsonCursor c) {
        return Fields.open(c, "join pointer").read(j -> {
            String db = null;
            String joinType = null;
            String name = null;
            SourceInfo pos = null;
            for (String k; (k = j.next()) != null; ) {
                switch (k) {
                    case "db" -> db = j.str();
                    case "joinType" -> joinType = j.str();
                    case "name" -> name = j.str();
                    case "sourceInformation" -> pos = j.span();
                    default -> throw j.unknown();
                }
            }
            return new Protocol.PJoinPtr(db, joinType, j.need(name, "name"), pos);
        });
    }

    // ---------------------------------------------------------------------
    // ###QueryPostProcessor
    // ---------------------------------------------------------------------

    static Protocol.Element relationalMapper(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PDatabaseMapper> databases = null;
        List<Protocol.PSchemaMapper2> schemas = null;
        List<Protocol.PTableMapper2> tables = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "databaseMappers" -> databases = w.objects("database mapper", StoreReader::databaseMapper);
                case "schemaMappers" -> schemas = w.objects("schema mapper", StoreReader::schemaMapper);
                case "tableMappers" -> tables = w.objects("table mapper", StoreReader::tableMapper);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PRelationalMapper(w.need(pkg, "package"), w.need(name, "name"),
                w.need(databases, "databaseMappers"), w.need(schemas, "schemaMappers"),
                w.need(tables, "tableMappers"), pos);
    }

    private static Protocol.PDatabaseMapper databaseMapper(Fields d) {
        String name = null;
        List<Protocol.PSchemaPointer> schemas = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "databaseName" -> name = d.str();
                case "schemas" -> schemas = d.objects("schema pointer", StoreReader::schemaPointer);
                default -> throw d.unknown();
            }
        }
        return new Protocol.PDatabaseMapper(d.need(name, "databaseName"), d.need(schemas, "schemas"));
    }

    private static Protocol.PSchemaMapper2 schemaMapper(Fields s) {
        Protocol.PSchemaPointer from = null;
        String to = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "from" -> from = Fields.open(s.value(), "schema pointer").read(StoreReader::schemaPointer);
                case "to" -> to = s.str();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PSchemaMapper2(s.need(from, "from"), s.need(to, "to"));
    }

    private static Protocol.PTableMapper2 tableMapper(Fields t) {
        Protocol.PTablePointer2 from = null;
        String to = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "from" -> from = t.obj(StoreReader::tablePointer);
                case "to" -> to = t.str();
                default -> throw t.unknown();
            }
        }
        return new Protocol.PTableMapper2(t.need(from, "from"), t.need(to, "to"));
    }

    private static Protocol.PTablePointer2 tablePointer(Fields from) {
        from.type("Table");
        String database = null;
        String schema = null;
        String table = null;
        SourceInfo pos = null;
        for (String k; (k = from.next()) != null; ) {
            switch (k) {
                case "database" -> database = from.str();
                case "schema" -> schema = from.str();
                case "table" -> table = from.str();
                case "sourceInformation" -> pos = from.span();
                default -> throw from.unknown();
            }
        }
        return new Protocol.PTablePointer2(from.need(database, "database"), from.need(schema, "schema"),
                from.need(table, "table"), pos);
    }

    private static Protocol.PSchemaPointer schemaPointer(Fields s) {
        s.type("Schema");
        String database = null;
        String schema = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "database" -> database = s.str();
                case "schema" -> schema = s.str();
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PSchemaPointer(s.need(database, "database"), s.need(schema, "schema"), pos);
    }
}
