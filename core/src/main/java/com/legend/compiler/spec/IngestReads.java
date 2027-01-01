// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.base.Nullable;
import com.legend.builtin.Pure;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.StoreCompiler;
import com.legend.compiler.element.TypedTable;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.FreeVars;
import com.legend.compiler.spec.typed.TypedAccessPointRead;
import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedAggregate;
import com.legend.compiler.spec.typed.TypedCDate;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedCString;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedEnumValue;
import com.legend.compiler.spec.typed.TypedExtend;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedJoin;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedRename;
import com.legend.compiler.spec.typed.TypedSelect;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.compiler.spec.typed.TypedUserCall;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.LakehouseFeature;
import com.legend.error.NotImplementedException;
import com.legend.error.TypeInferenceException;
import com.legend.model.DatabaseDefinition;
import com.legend.model.IngestDefinition;
import com.legend.model.NativeFunctionDefinition;
import com.legend.protocol.IngestWords;
import com.legend.protocol.Protocol;
import com.legend.protocol.PureComposer;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.IngestAccessor;
import com.legend.values.PureDateLiteral;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * An ingest's dataset read as a relation, {@code #I{ingest.DATASET}#}; the current rows of a relation that keeps
 * versions, {@code ->latest()}; the record of a dataset's batches, {@code #I{ingest.DATASET|metadata}#}; and a
 * dataset's rows as they were at a batch, {@code ->forVectorJSON(...)} (docs/designs/2026-12-22-lakehouse-end-to-end.md,
 * steps 1 and 2; register: ingest-accessor, lakehouse-latest, lakehouse-for-vector-json). None is typed by rules of its
 * own: the read is a read of the table the ingest makes, so it answers what {@code #>{ingest.DATASET}#} does, every
 * version the database keeps with the columns its write mode adds; the others are filters on the columns a batch
 * writes.
 */
final class IngestReads {

    private IngestReads() {
    }

    /** {@code read} as the read of its dataset's table that it is typed from, in the schema the ingest's dataset group
     *  names; an ingest or a dataset the model does not have, and what lite does not read of a dataset yet, refused by
     *  name. */
    static AppliedFunction table(ModelContext model, IngestAccessor read) {
        String written = PureComposer.valueSpecification(read, PureComposer.Style.STANDARD);
        IngestDefinition ingest = model.findIngest(read.ingest()).orElseThrow(() -> new TypeInferenceException(
                written + " reads the ingest " + read.ingest() + ", which the model does not declare"));
        List<String> datasets = ingest.ingest().datasets().stream().map(d -> d.name()).toList();
        if (!datasets.contains(read.dataset())) {
            throw new TypeInferenceException("the ingest " + read.ingest() + " has no dataset '" + read.dataset()
                    + "': its datasets are " + datasets);
        }
        String group = ingest.ingest().datasetGroup();
        return Calls.tableReference(read.ingest(), group == null ? read.dataset() : group + "." + read.dataset(),
                read.pos());
    }

    /** What {@code read} reads of its dataset, {@code rows} the read of the dataset's table: the rows, the record of
     *  its batches, or the rows of the batches a materialized view has not read yet. */
    static TypedSpec of(ModelContext model, IngestAccessor read, TypedSpec rows) {
        IngestAccessor.Qualifier of = read.qualifier();
        if (of == IngestAccessor.Qualifier.METADATA) {
            return batchRecords(model, model.findIngest(read.ingest()).orElseThrow(), read.dataset(),
                    (TypedTableReference) rows);
        }
        if (of == IngestAccessor.Qualifier.INCOMING || of == IngestAccessor.Qualifier.INCOMING_MILESTONED) {
            return incoming(read, (TypedTableReference) rows, of == IngestAccessor.Qualifier.INCOMING);
        }
        // legend-studio types a dataset's milestoned rows as its rows, and lite keeps one table a dataset
        return rows;
    }

    /** The rows of the batches of {@code rows}' dataset that a materialized view has not read yet. {@code appended}:
     *  as they were appended, the dataset's own columns, its digest where it keeps one, then the batch each came in and
     *  that batch's time; else as a plain read of the dataset types them. Which batches those are is a refresh's to say
     *  ({@link #asOf}), so the read is only marked here. */
    private static TypedSpec incoming(IngestAccessor read, TypedTableReference rows, boolean appended) {
        Type.RelationType row = Type.relationSchema(rows.info().type());
        if (row == null || !appended) {
            return rows.readingIncoming(rows.info(), TypedTableReference.Incoming.MILESTONED);
        }
        List<Type.Column> added = appendedColumns();
        List<Type.Column> columns = new ArrayList<>();
        for (Type.Column c : row.columns()) {
            if (added.stream().anyMatch(a -> a.name().equalsIgnoreCase(c.name()))) {
                throw new TypeInferenceException(PureComposer.valueSpecification(read, PureComposer.Style.STANDARD)
                        + " reads the dataset " + read.dataset() + " of " + read.ingest() + ", which declares the column "
                        + c.name() + ": its incoming rows have one of that name, the batch each came in or its time");
            }
            if (!IngestWords.BATCHES.contains(c.name())) {
                columns.add(c);
            }
        }
        columns.addAll(added);
        return rows.readingIncoming(new ExprType(new Type.GenericType(PlatformTypes.RELATION_STORE_ACCESSOR,
                List.of(new Type.RelationType(columns))), rows.info().multiplicity()),
                TypedTableReference.Incoming.APPENDED);
    }

    /** What a dataset's rows have after its own columns where they are read as they were appended: the batch each came
     *  in, and that batch's time as the record of batches keeps it. */
    private static List<Type.Column> appendedColumns() {
        Type.Column time = recordsTable().rows().columns().stream().filter(c -> c.name().equals(BATCH_TIME)).findFirst()
                .orElseThrow();
        return List.of(new Type.Column(IngestWords.LAKE_BATCH_ID, Type.Primitive.INTEGER, Multiplicity.Bounded.ONE),
                new Type.Column(IngestWords.LAKE_APPEND_TIME, time.type(), Multiplicity.Bounded.ONE));
    }

    /** The columns of the record of batches that say a batch's number and its time: each is written with every batch. */
    private static final String BATCH_NUMBER = "table_batch_id";
    private static final String BATCH_TIME = "batch_end_ts_utc";

    /** The record of batches as a refresh reads it for a row's batch: its number and its time sure to hold a value,
     *  which every batch writes; every other column as legend-studio types it, none of them sure to. */
    private static TypedTable recordsTable() {
        DatabaseDefinition.TableDefinition record = IngestDefinition.BATCH_RECORDS;
        return StoreCompiler.table(new DatabaseDefinition.TableDefinition(record.name(), record.columns().stream().map(c ->
                new DatabaseDefinition.ColumnDefinition(c.name(), c.dataType(), c.name().equals(BATCH_NUMBER)
                        || c.name().equals(BATCH_TIME), false)).toList()));
    }

    /** The rows of the record of batches that are of {@code rows}' dataset: every column of the record, none of them
     *  sure to hold a value, as legend-studio types them. */
    private static TypedSpec batchRecords(ModelContext model, IngestDefinition ingest, String dataset,
            TypedTableReference rows) {
        DatabaseDefinition.TableDefinition record = IngestDefinition.BATCH_RECORDS;
        return batchRecords(model, ingest, dataset, rows, StoreCompiler.table(new DatabaseDefinition.TableDefinition(
                record.name(), record.columns().stream().map(c -> new DatabaseDefinition.ColumnDefinition(c.name(),
                        c.dataType(), false, false)).toList())));
    }

    /** {@link #batchRecords(ModelContext, IngestDefinition, String, TypedTableReference)}, the record typed as
     *  {@code typed} types it. */
    private static TypedSpec batchRecords(ModelContext model, IngestDefinition ingest, String dataset,
            TypedTableReference rows, TypedTable typed) {
        TypedTableReference table = records(ingest, rows, typed);
        TypedVariable r = new TypedVariable("r", ExprType.one(typed.rows()));
        return filter(table, typed.rows(), new TypedNativeCall(CallNodes.platformFunction(model,
                Pure.AND__BOOLEAN_1__BOOLEAN_1), List.of(recorded(model, r, IngestDefinition.RECORDED_INGEST,
                        ingest.qualifiedName()), recorded(model, r, IngestDefinition.RECORDED_DATASET, dataset)),
                ExprType.one(Type.Primitive.BOOLEAN), null));
    }

    /** The record of batches that sits beside {@code rows}' table, a dataset's of {@code ingest}, typed as {@code typed}
     *  types it. */
    private static TypedTableReference records(IngestDefinition ingest, TypedTableReference rows, TypedTable typed) {
        String record = IngestDefinition.BATCH_RECORDS.name();
        String group = ingest.ingest().datasetGroup();
        return new TypedTableReference(rows.store(), group == null ? record : group + "." + record, new ExprType(
                new Type.GenericType(PlatformTypes.RELATION_STORE_ACCESSOR, List.of(typed.rows())),
                rows.info().multiplicity()), true, null, typed.quotedColumns(), false, typed.storedTypes(), false,
                rows.quotedSchema(), List.of(), rows.connectedStore(), rows.table());
    }

    /** Whether the batch record {@code r} says that its table holds {@code value}'s rows: {@code
     *  $r.additional_metadata->get(member)->to(@String) == value}. */
    private static TypedSpec recorded(ModelContext model, TypedVariable r, String member, String value) {
        ExprType text = ExprType.one(Type.Primitive.STRING);
        ExprType document = new ExprType(new Type.ClassType(PlatformTypes.VARIANT), Multiplicity.Bounded.ZERO_ONE);
        TypedSpec said = new TypedNativeCall(CallNodes.platformFunction(model, Pure.GET__VARIANT_0_1__STRING_1),
                List.of(new TypedPropertyAccess(r, "additional_metadata", document), new TypedCString(member, text)),
                document, null);
        TypedSpec name = new TypedCast(said, text.type(), new ExprType(text.type(), Multiplicity.Bounded.ZERO_ONE),
                com.legend.model.FunctionId.of(Pure.TO__VARIANT_0_1__T_0_1));
        return new TypedNativeCall(CallNodes.platformFunction(model, Pure.EQUAL__ANY_MANY__ANY_MANY),
                List.of(name, new TypedCString(value, text)), ExprType.one(Type.Primitive.BOOLEAN), null);
    }

    /** {@code relation}'s rows of which {@code keeps} holds, {@code keeps} written over the row {@code r}. */
    private static TypedFilter filter(TypedSpec relation, Type.RelationType row, TypedSpec keeps) {
        ExprType yes = ExprType.one(Type.Primitive.BOOLEAN);
        return new TypedFilter(relation, new TypedLambda(List.of("r"), List.of(keeps), ExprType.one(
                new Type.FunctionType(List.of(new Type.Param(row, Multiplicity.Bounded.ONE)),
                        new Type.Param(yes.type(), yes.multiplicity())))),
                ExprType.one(Type.relation(row)), TypedFilter.Stamp.NONE);
    }

    /** {@code relation->latest()}: the filter {@code LAKE_OUT_ID == 999999999}. A relation whose columns are not known,
     *  or that has no such column, or one that is no Integer, is refused by name. */
    static TypedSpec latest(Typer t, AppliedFunction af, Env env) {
        Application a = t.checkGeneric(af, env);
        TypedSpec relation = a.args().get(0);
        String keeps = "latest() keeps the rows whose " + IngestWords.LAKE_OUT_ID + " is " + IngestWords.OPEN_BATCH_ID
                + ": ";
        Type.RelationType row = Type.relationSchema(relation.info().type());
        if (row == null) {
            throw new TypeInferenceException(keeps + "the columns of a " + relation.info().type().typeName()
                    + " are not known");
        }
        ExprType integer = ExprType.one(Type.Primitive.INTEGER);
        ExprType yes = ExprType.one(Type.Primitive.BOOLEAN);
        TypedSpec closedBy;
        try {
            closedBy = t.rowColumn(new TypedVariable("r", ExprType.one(row)), row, IngestWords.LAKE_OUT_ID);
            t.fits(IngestWords.LAKE_OUT_ID, new ExprType(integer.type(), Multiplicity.Bounded.ZERO_ONE),
                    closedBy.info());
        } catch (TypeInferenceException e) {
            throw new TypeInferenceException(keeps + e.getMessage(), e);
        }
        TypedSpec open = new TypedNativeCall(CallNodes.platformFunction(t.model(), Pure.EQUAL__ANY_MANY__ANY_MANY),
                List.of(closedBy, new TypedCInteger(IngestWords.OPEN_BATCH_ID, integer)), yes, af.pos());
        return new TypedFilter(relation, new TypedLambda(List.of("r"), List.of(open), ExprType.one(
                new Type.FunctionType(List.of(new Type.Param(row, Multiplicity.Bounded.ONE)),
                        new Type.Param(yes.type(), yes.multiplicity())))),
                a.out(), TypedFilter.Stamp.NONE);
    }

    /** {@code relation->asOf(%2026-11-25)}: the rows that hold on that day, as known now: {@code LAKE_FROM} is no later,
     *  {@code LAKE_THRU} is after it, and no batch has closed them; {@code %latest}: those of them with no end. A relation that keeps no such dates is refused by
     *  name. */
    static TypedSpec holding(Typer t, AppliedFunction af, Env env) {
        Application a = t.checkGeneric(af, env);
        TypedSpec relation = a.args().get(0);
        TypedSpec day = a.args().get(1);
        Type.RelationType row = Type.relationSchema(relation.info().type());
        String keeps = "asOf(...) keeps the rows that hold on a day, by " + IngestWords.LAKE_FROM + " and "
                + IngestWords.LAKE_THRU + ", of a dataset that keeps business dates"
                + " (writeMode=BatchMilestonedBusinessTemporal): ";
        if (row == null) {
            throw new TypeInferenceException(keeps + "the columns of a " + relation.info().type().typeName()
                    + " are not known");
        }
        for (String column : List.of(IngestWords.LAKE_OUT_ID, IngestWords.LAKE_FROM, IngestWords.LAKE_THRU)) {
            Type type = column.equals(IngestWords.LAKE_OUT_ID) ? Type.Primitive.INTEGER : Type.Primitive.DATE_TIME;
            if (row.columns().stream().noneMatch(c -> c.name().equals(column) && c.type().equals(type))) {
                throw new TypeInferenceException(keeps + "this relation has no column " + column + " that is "
                        + type.typeName() + ", but " + row.columns().stream().map(Type.Column::name).toList());
            }
        }
        if (day instanceof TypedCDate written && written.value().strictDatePart() == null) {
            throw new TypeInferenceException("asOf(...) takes a day or a time, as %2026-11-25, or %latest for the rows with"
                    + " no end: %" + written.value().canonicalText() + " names no day");
        }
        ExprType yes = ExprType.one(Type.Primitive.BOOLEAN);
        ExprType time = ExprType.one(Type.Primitive.DATE_TIME);
        ExprType integer = ExprType.one(Type.Primitive.INTEGER);
        TypedVariable r = new TypedVariable("r", ExprType.one(row));
        TypedSpec open = new TypedNativeCall(CallNodes.platformFunction(t.model(), Pure.EQUAL__ANY_MANY__ANY_MANY), List.of(
                new TypedPropertyAccess(r, IngestWords.LAKE_OUT_ID, integer), new TypedCInteger(IngestWords.OPEN_BATCH_ID,
                        integer)), yes, null);
        TypedPropertyAccess thru = new TypedPropertyAccess(r, IngestWords.LAKE_THRU, time);
        var and = CallNodes.platformFunction(t.model(), Pure.AND__BOOLEAN_1__BOOLEAN_1);
        TypedSpec holds;
        if (day.info().type() == Type.Primitive.LATEST_DATE) {
            holds = new TypedNativeCall(CallNodes.platformFunction(t.model(), Pure.EQUAL__ANY_MANY__ANY_MANY), List.of(thru,
                    new TypedCDate(PureDateLiteral.parse(IngestDefinition.NO_END), time)), yes, af.pos());
        } else {
            TypedSpec begun = new TypedNativeCall(CallNodes.platformFunction(t.model(), Pure.LESS_THAN_EQUAL__DATE_1__DATE_1),
                    List.of(new TypedPropertyAccess(r, IngestWords.LAKE_FROM, time), day), yes, null);
            TypedSpec lasts = new TypedNativeCall(CallNodes.platformFunction(t.model(), Pure.GREATER_THAN__DATE_1__DATE_1),
                    List.of(thru, day), yes, null);
            holds = new TypedNativeCall(and, List.of(begun, lasts), yes, af.pos());
        }
        return filter(relation, row, new TypedNativeCall(and, List.of(open, holds), yes, null));
    }

    // ---- as of a batch

    /** {@code relation->forVectorJSON('{"pkg__Ingest": {"batchId": 102}}')}: the relation with each dataset it reads
     *  as it was at the batch the vector gives its ingest. The vector is read where it is written. */
    static TypedSpec forVector(Typer t, AppliedFunction af, Env env) {
        Application a = t.checkGeneric(af, env);
        if (!(a.args().get(1) instanceof TypedCString written)) {
            throw new NotImplementedException(LakehouseFeature.READING_THE_PAST, "forVectorJSON reads the batches where"
                    + " they are written, a string in the query: a vector that is worked out, or held in a variable, is"
                    + " not read yet");
        }
        Map<String, Long> batches = vector(written.value());
        ModelContext model = t.model();
        return asOf(model, a.args().get(0), ingest -> {
            String key = ingest.replace("::", "__");
            Long batch = batches.get(key);
            if (batch == null) {
                throw new TypeInferenceException("forVectorJSON's vector names no batch of the ingest " + ingest
                        + ", which its relation reads: it names " + batches.keySet() + ", and " + ingest + " is written \""
                        + key + "\"");
            }
            return new TypedCInteger(batch, ExprType.one(Type.Primitive.INTEGER));
        });
    }

    /** The batch a vector gives each ingest, by the ingest's name as the vector writes it. */
    private static Map<String, Long> vector(String written) {
        String shape = "forVectorJSON's vector is a JSON object that gives each ingest its batch, {\"pkg__Ingest\":"
                + " {\"batchId\": 102}}: ";
        if (!TdsChecker.isValidJson(written)) {
            throw new TypeInferenceException(shape + "'" + written + "' is not JSON");
        }
        if (!(com.legend.sql.Json.parse(written) instanceof Map<?, ?> ingests)) {
            throw new TypeInferenceException(shape + "'" + written + "' is no object");
        }
        Map<String, Long> batches = new LinkedHashMap<>();
        for (Map.Entry<?, ?> ingest : ingests.entrySet()) {
            if (!(ingest.getValue() instanceof Map<?, ?> at) || at.size() != 1
                    || !(at.get("batchId") instanceof Long batch)) {
                throw new TypeInferenceException(shape + "what it gives \"" + ingest.getKey() + "\" is not {\"batchId\":"
                        + " a whole number}");
            }
            if (batch < 1 || batch >= IngestWords.OPEN_BATCH_ID) {
                throw new TypeInferenceException("forVectorJSON's vector gives \"" + ingest.getKey() + "\" the batch "
                        + batch + ": an ingest's batches are numbered from 1, and " + IngestWords.OPEN_BATCH_ID
                        + " marks a row no batch has closed");
            }
            batches.put(String.valueOf(ingest.getKey()), batch);
        }
        return batches;
    }

    /** The batch to read an ingest's datasets at, by the ingest's full name: one Integer, a number written in the query
     *  or a value its plan holds; an ingest it has none for is its to refuse. */
    @FunctionalInterface
    interface BatchOf {
        TypedSpec of(String ingest);
    }

    /**
     * THE RULE THAT READS A TABLE AS OF A BATCH: {@code relation} with each dataset's table it reads replaced by the
     * rows that were current at {@code batch} of its ingest, {@code LAKE_IN_ID <= batch} and {@code LAKE_OUT_ID >=
     * batch}, on a milestoned table and an appended one alike. An appended dataset's read shows neither column, so its
     * table is read here as a history target keeps it, the two after its own, and its own are then selected. A
     * milestoned dataset's read shows both, each as it stood at the batch: every row current then was open, so its
     * {@code LAKE_OUT_ID} reads {@code 999999999} whatever batch has closed it since, and {@code latest()} over the
     * read keeps every row of it.
     *
     * <p>Only a read written in {@code relation} is reached. What could bring rows, or a value worked out of rows, from
     * elsewhere is refused by name: a function of the model, a data product's access point, a class, a table no ingest
     * makes, a read that is of history already, and every variable made outside {@code relation}, whatever it holds.
     */
    static TypedSpec asOf(ModelContext model, TypedSpec relation, BatchOf batch) {
        Set<String> outside = FreeVars.of(relation);
        if (!outside.isEmpty()) {
            throw unreached("$" + outside.iterator().next() + " was made outside it, and what it holds was not read as of"
                    + " the batch");
        }
        return reached(model, relation, batch);
    }

    /** The refusal of {@code what}, which a read as of a batch does not see into. */
    private static NotImplementedException unreached(String what) {
        return new NotImplementedException(LakehouseFeature.READING_THE_PAST, "forVectorJSON reads each dataset as it"
                + " was at a batch where the read is written in its relation, #I{ingest.DATASET}#: " + what
                + ": apply forVectorJSON to the dataset's read itself, and write the rest after it");
    }

    private static TypedSpec reached(ModelContext model, TypedSpec n, BatchOf batch) {
        return switch (n) {
            case TypedTableReference table -> asOf(model, table, batch, null);
            case TypedUserCall call -> throw unreached("what the function " + call.callee().qualifiedName()
                    + " reads is not reached");
            case TypedAccessPointRead point -> throw unreached("what the access point " + point.product() + "."
                    + point.accessPoint() + " reads is not reached");
            case TypedGetAll all -> throw unreached("the class " + all.classFqn()
                    + " is read through its mapping, which is not reached");
            default -> n.mapChildren(child -> reached(model, child, batch));
        };
    }

    /**
     * EVERY TABLE A MATERIALIZED VIEW'S FUNCTION READS, HELD TO A BATCH: {@code resolved}, the function once each class
     * it reads stands in it as the tables the class is mapped to, with each table as of {@code batch} of its ingest, so
     * that a batch of the view worked out again is the same rows. A read that says nothing of versions, the function's
     * own or a class's, is of the rows current at the batch, and so is a class's read of what is known now; a class's
     * read at a date looks its batch up among those up to the held one; any other read of a dataset's history is of the
     * table as it stood; and the record of batches is of those up to it, or, of the view's {@code own} ingest, of those
     * before it: its own is recorded after its rows. (A question's is read so too, where it is told its batches first; it is
     * no view, and has no {@code own}.) A read of the batches the view has not read yet ({@code |incoming})
     * is of those after the batch that {@code after} gives the ingest.
     */
    static TypedSpec held(ModelContext model, TypedSpec resolved, @Nullable String own, BatchOf batch, BatchOf after) {
        return resolved.rewriteNodes(n -> true, n -> n instanceof TypedTableReference table
                ? held(model, table, own, batch, after) : n);
    }

    private static TypedSpec held(ModelContext model, TypedTableReference table, @Nullable String own, BatchOf batch,
            BatchOf after) {
        TypedTableReference.Versions asked = table.versions();
        if (table.historyOf() == null && asked == null) {
            return asOf(model, table, batch, after);
        }
        String dataset = table.historyOf() == null ? table.table() : table.historyOf();
        IngestDefinition ingest = model.findDatasetOwner(table.connectedStore(), dataset).flatMap(model::findIngest)
                .orElseThrow();
        Type.RelationType row = Type.requireRelationSchema(table.info().type());
        TypedVariable r = new TypedVariable("r", ExprType.one(row));
        if (!dataset.equals(table.table())) {
            return filter(table, row, compared(model, ingest.qualifiedName().equals(own) ? Pure.LESS_THAN__NUMBER_1__NUMBER_1
                    : Pure.LESS_THAN_EQUAL__NUMBER_1__NUMBER_1, r, BATCH_NUMBER, batch.of(ingest.qualifiedName())));
        }
        if (asked == TypedTableReference.Versions.AT_A_DATE) {
            return table;
        }
        boolean milestoned = ingest.milestoned(ingest.dataset(dataset).orElseThrow());
        if (table.historyOf() == null && !milestoned) {
            // an appended table closes no row
            return asOf(model, table, batch, after);
        }
        TypedSpec at = batch.of(ingest.qualifiedName());
        TypedFilter then = asked == TypedTableReference.Versions.NOW ? filter(table, row, current(model, row, at))
                : filter(table.readingHistoryOf(dataset), row, compared(model, Pure.LESS_THAN_EQUAL__NUMBER_1__NUMBER_1, r,
                        IngestWords.LAKE_IN_ID, at));
        return !milestoned ? then : asked == TypedTableReference.Versions.NOW ? open(then, row)
                : asItStood(model, then, row, at);
    }

    /** {@code table}, a dataset's, as of {@code batch} of its ingest; or, where it reads the batches a view has not
     *  read yet, those after {@code after}'s and up to {@code batch}'s. */
    private static TypedSpec asOf(ModelContext model, TypedTableReference table, BatchOf batch,
            @Nullable BatchOf after) {
        String name = "the table " + table.table() + " of " + table.store();
        if (table.historyOf() != null) {
            throw new TypeInferenceException("forVectorJSON's relation reads " + name + ", which is a dataset's history"
                    + " already: a read is as of one batch, and the record of a dataset's batches is not read as of one");
        }
        // the store that has the name, a materialized view found where a table of its ingest would be
        IngestDefinition ingest = model.findDatasetOwner(table.connectedStore(), table.table()).flatMap(model::findIngest)
                .orElse(null);
        Protocol.PIngestDataset declared = ingest == null ? null : ingest.dataset(table.table()).orElse(null);
        Type.RelationType row = Type.relationSchema(table.info().type());
        if (ingest == null || declared == null || row == null || table.call()) {
            throw new TypeInferenceException("forVectorJSON's relation reads " + name + ", which no ingest makes: it has"
                    + " no batches to be read as of");
        }
        TypedSpec at = batch.of(ingest.qualifiedName());
        if (table.incoming() != null) {
            if (after == null) {
                throw new TypeInferenceException("forVectorJSON's relation reads " + name + " by the batches a"
                        + " materialized view has not read yet (|incoming), which are no rows as of a batch");
            }
            return incoming(model, table, ingest, declared, row, after.of(ingest.qualifiedName()), at);
        }
        TypedTableReference kept = kept(table, ingest, declared, row);
        Type.RelationType keptRow = Type.requireRelationSchema(kept.info().type());
        return shown(filter(kept, keptRow, current(model, keptRow, at)), row);
    }

    /** {@code table}, the read of {@code dataset} of {@code ingest} that shows {@code row}, as a history target keeps it:
     *  the two batch columns after the dataset's own. */
    private static TypedTableReference kept(TypedTableReference table, IngestDefinition ingest,
            Protocol.PIngestDataset dataset, Type.RelationType row) {
        if (ingest.milestoned(dataset)) {
            return table.readingHistoryOf(table.table());
        }
        // an appended table has no key there, since a later batch may bring one again
        List<Type.Column> kept = new ArrayList<>(row.columns());
        Map<String, com.legend.sql.SqlDdl.ColumnType> stored = new LinkedHashMap<>(table.storedTypes());
        for (String column : IngestWords.BATCHES) {
            if (row.columns().stream().anyMatch(c -> c.name().equalsIgnoreCase(column))) {
                throw new TypeInferenceException("the dataset " + dataset.name() + " of " + ingest.qualifiedName()
                        + ", read as it was at a batch, declares the column " + column + ": its history adds one of that"
                        + " name");
            }
            kept.add(new Type.Column(column, Type.Primitive.INTEGER, Multiplicity.Bounded.ONE));
            stored.put(column, new com.legend.sql.SqlDdl.ColumnType.Plain(com.legend.sql.SqlDdl.ColumnType.Kind.BIGINT));
        }
        return new TypedTableReference(table.store(), table.table(), new ExprType(
                new Type.GenericType(PlatformTypes.RELATION_STORE_ACCESSOR, List.of(new Type.RelationType(kept))),
                table.info().multiplicity()), table.accessor(), table.frame(), table.quotedColumns(), false, stored,
                table.quotedTable(), table.quotedSchema(), List.of(), table.connectedStore(), table.table());
    }

    /** {@code rows}, of a table as {@link #kept} reads it, with the columns of {@code row}, its dataset's plain read; a
     *  milestoned dataset's each open, as it was when it was current. */
    private static TypedSpec shown(TypedFilter rows, Type.RelationType row) {
        boolean milestoned = row.columns().size() == Type.requireRelationSchema(rows.info().type()).columns().size();
        if (!milestoned) {
            return new TypedSelect(rows, row.columns().stream().map(Type.Column::name).toList(), ExprType.one(
                    Type.relation(row)));
        }
        return open(rows, row);
    }

    // ---- at a date a class is asked with (docs/designs/2026-12-26-bitemporal-milestoning.md)

    /** {@code table}, a dataset's, as it was known at a date: at the last batch its ingest had recorded by then, none of
     *  its rows before the first. */
    static TypedSpec known(ModelContext model, TypedTableReference table, TypedSpec date) {
        return asked(model, table, TypedTableReference.Versions.AT_A_DATE, (of, row) -> current(model, row, recordedBy(
                model, table, of, date)));
    }

    /** {@code table}, a dataset's, as it is known now: its rows that no batch has closed. */
    static TypedSpec knownNow(ModelContext model, TypedTableReference table) {
        ExprType integer = ExprType.one(Type.Primitive.INTEGER);
        return asked(model, table, TypedTableReference.Versions.NOW, (of, row) -> new TypedNativeCall(
                CallNodes.platformFunction(model, Pure.EQUAL__ANY_MANY__ANY_MANY), List.of(new TypedPropertyAccess(
                        new TypedVariable("r", ExprType.one(row)), IngestWords.LAKE_OUT_ID, integer), new TypedCInteger(
                                IngestWords.OPEN_BATCH_ID, integer)), ExprType.one(Type.Primitive.BOOLEAN), null));
    }

    /** Whether {@code predicate} keeps no row that a batch has closed: what {@code latest()} asks, or {@code asOf}, which asks
     *  it first. */
    static boolean keepsTheOpen(TypedLambda predicate) {
        return predicate.body().size() == 1 && keepsTheOpen(predicate.body().getFirst(), predicate.parameters().getFirst());
    }

    private static boolean keepsTheOpen(TypedSpec holds, String row) {
        if (!(holds instanceof TypedNativeCall call)) {
            return false;
        }
        com.legend.model.FunctionId asks = call.callee().id();
        if (asks.equals(com.legend.model.FunctionId.of(Pure.AND__BOOLEAN_1__BOOLEAN_1))) {
            return call.args().stream().anyMatch(each -> keepsTheOpen(each, row));
        }
        return asks.equals(com.legend.model.FunctionId.of(Pure.EQUAL__ANY_MANY__ANY_MANY))
                && call.args().get(0) instanceof TypedPropertyAccess read && read.property().equals(IngestWords.LAKE_OUT_ID)
                && read.source() instanceof TypedVariable of && of.name().equals(row)
                && call.args().get(1) instanceof TypedCInteger open && open.value().longValue() == IngestWords.OPEN_BATCH_ID;
    }

    /** {@code table}, a dataset's: each version known at some time from {@code start} to {@code end}. */
    static TypedSpec knownBetween(ModelContext model, TypedTableReference table, TypedSpec start, TypedSpec end) {
        return asked(model, table, TypedTableReference.Versions.AT_A_DATE, (of, row) -> stood(model, row, recordedBy(
                model, table, of, end), recordedBy(model, table, of, start)));
    }

    /** {@code table}'s rows that {@code keeps} holds of, the {@code versions} a class asks for, each shown as it then
     *  stood, which is open: a {@code latest()} over them is of the time asked, so it keeps every one. */
    private static TypedSpec asked(ModelContext model, TypedTableReference table, TypedTableReference.Versions versions,
            java.util.function.BiFunction<Dataset, Type.RelationType, TypedSpec> keeps) {
        Dataset of = dataset(model, table);
        TypedTableReference kept = kept(table, of.ingest(), of.declared(), of.row()).asking(versions);
        Type.RelationType row = Type.requireRelationSchema(kept.info().type());
        return shown(filter(kept, row, keeps.apply(of, row)), of.row());
    }

    /** A dataset a class's rows are read from: its ingest, what declares it, and the row its plain read shows. */
    private record Dataset(IngestDefinition ingest, Protocol.PIngestDataset declared, Type.RelationType row) {
    }

    private static Dataset dataset(ModelContext model, TypedTableReference table) {
        String name = "the dataset " + table.table() + " of " + table.store();
        if (table.historyOf() != null || table.incoming() != null) {
            throw new NotImplementedException(LakehouseFeature.READING_THE_PAST, "a class is asked with a processing date,"
                    + " and what it is mapped to reads " + name + (table.incoming() != null
                            ? " by the batches a view has not read yet" : " as of a batch, or the record of its batches")
                    + ": read the dataset plainly there, and the class's date says as of when");
        }
        IngestDefinition ingest = model.findDatasetOwner(table.store(), table.table()).flatMap(model::findIngest)
                .orElseThrow(() -> new IllegalStateException(name + " keeps batches, and no ingest makes it"));
        return new Dataset(ingest, ingest.dataset(table.table()).orElseThrow(), Type.requireRelationSchema(
                table.info().type()));
    }

    /** The last batch of {@code of}'s ingest that its record says was there at {@code date}, 0 where none was: a date
     *  with no time is its midnight, and a batch's time is in UTC. Every dataset of an ingest has the same. */
    private static TypedSpec recordedBy(ModelContext model, TypedTableReference table, Dataset of, TypedSpec date) {
        ExprType yes = ExprType.one(Type.Primitive.BOOLEAN);
        ExprType integer = ExprType.one(Type.Primitive.INTEGER);
        TypedTable record = recordsTable();
        TypedTableReference records = records(of.ingest(), table, record).asking(TypedTableReference.Versions.AT_A_DATE);
        Type.RelationType row = record.rows();
        TypedVariable r = new TypedVariable("r", ExprType.one(row));
        TypedSpec by = new TypedNativeCall(CallNodes.platformFunction(model, Pure.LESS_THAN_EQUAL__DATE_1__DATE_1),
                List.of(new TypedPropertyAccess(r, BATCH_TIME, ExprType.one(row.columns().stream().filter(c -> c.name()
                        .equals(BATCH_TIME)).findFirst().orElseThrow().type())), date), yes, null);
        TypedSpec told = filter(records, row, new TypedNativeCall(CallNodes.platformFunction(model,
                Pure.AND__BOOLEAN_1__BOOLEAN_1), List.of(recorded(model, r, IngestDefinition.RECORDED_INGEST,
                        of.ingest().qualifiedName()), by), yes, null));
        // the 0 inside the lookup: around it, Snowflake reads every file of the table, where it passes over those the
        // batch leaves out once it has looked the batch up
        TypedVariable numbers = new TypedVariable("y", new ExprType(integer.type(), Multiplicity.Bounded.ZERO_MANY));
        TypedSpec last = new TypedNativeCall(CallNodes.platformFunction(model, Pure.COALESCE__T_0_1__T_1), List.of(
                new TypedNativeCall(CallNodes.platformFunction(model, Pure.MAX__INTEGER_MANY), List.of(numbers),
                        new ExprType(integer.type(), Multiplicity.Bounded.ZERO_ONE), null), new TypedCInteger(0L, integer)),
                integer, null);
        TypedLambda ofAll = new TypedLambda(List.of("y"), List.of(last), ExprType.one(new Type.FunctionType(List.of(
                new Type.Param(integer.type(), Multiplicity.Bounded.ZERO_MANY)), new Type.Param(integer.type(),
                        integer.multiplicity()))));
        return new TypedAggregate(told, List.of(new TypedAggCol(BATCH_NUMBER, valueOf(row, new TypedPropertyAccess(r,
                BATCH_NUMBER, integer), integer), ofAll, List.of())), ExprType.one(Type.relation(new Type.RelationType(
                        List.of(new Type.Column(BATCH_NUMBER, integer.type(), integer.multiplicity()))))));
    }

    /** {@code table}, a marked read of the incoming rows of {@code dataset} of {@code ingest}, which shows the row
     *  {@code shown}: the rows that came in after the batch {@code after} and no later than {@code upTo}, each as its
     *  batch brought it. The table is read as a history target keeps it, the two batch columns after its own. Read as
     *  they were appended, each has the batch it came in and that batch's time, from the record of the dataset's
     *  batches; read as milestoned, a milestoned dataset's rows show the batch that closed each as it stood at
     *  {@code upTo}, since a later batch may have closed one meanwhile. */
    private static TypedSpec incoming(ModelContext model, TypedTableReference table, IngestDefinition ingest,
            Protocol.PIngestDataset dataset, Type.RelationType shown, TypedSpec after, TypedSpec upTo) {
        boolean appended = table.incoming() == TypedTableReference.Incoming.APPENDED;
        boolean milestoned = ingest.milestoned(dataset);
        ExprType integer = ExprType.one(Type.Primitive.INTEGER);
        ExprType yes = ExprType.one(Type.Primitive.BOOLEAN);
        // what the read shows but the two columns that it adds at its end, or that a batch does by their names
        List<Type.Column> own = appended ? shown.columns().subList(0, shown.columns().size() - 2) : !milestoned
                ? shown.columns() : shown.columns().stream().filter(c -> !IngestWords.BATCHES.contains(c.name())).toList();
        List<String> names = shown.columns().stream().map(Type.Column::name).toList();
        List<Type.Column> kept = new ArrayList<>(own);
        Map<String, com.legend.sql.SqlDdl.ColumnType> stored = new LinkedHashMap<>(table.storedTypes());
        for (String column : IngestWords.BATCHES) {
            if (own.stream().anyMatch(c -> c.name().equalsIgnoreCase(column))) {
                throw new TypeInferenceException("the dataset " + dataset.name() + " of " + ingest.qualifiedName()
                        + " declares the column " + column + ": its history adds one of that name, so its incoming rows"
                        + " are not read");
            }
            kept.add(new Type.Column(column, Type.Primitive.INTEGER, Multiplicity.Bounded.ONE));
            stored.put(column, new com.legend.sql.SqlDdl.ColumnType.Plain(com.legend.sql.SqlDdl.ColumnType.Kind.BIGINT));
        }
        Type.RelationType keptRow = new Type.RelationType(kept);
        TypedTableReference history = new TypedTableReference(table.store(), table.table(), new ExprType(
                new Type.GenericType(PlatformTypes.RELATION_STORE_ACCESSOR, List.of(keptRow)),
                table.info().multiplicity()), table.accessor(), table.frame(), table.quotedColumns(), false, stored,
                table.quotedTable(), table.quotedSchema(), List.of(), table.connectedStore(), table.table());
        TypedVariable r = new TypedVariable("r", ExprType.one(keptRow));
        TypedFilter window = filter(history, keptRow, new TypedNativeCall(CallNodes.platformFunction(model,
                Pure.AND__BOOLEAN_1__BOOLEAN_1), List.of(compared(model, Pure.GREATER_THAN__NUMBER_1__NUMBER_1, r,
                        IngestWords.LAKE_IN_ID, after), compared(model, Pure.LESS_THAN_EQUAL__NUMBER_1__NUMBER_1, r,
                                IngestWords.LAKE_IN_ID, upTo)), yes, null));
        if (!appended && !milestoned) {
            return new TypedSelect(window, names, ExprType.one(Type.relation(shown)));
        }
        if (!appended) {
            TypedSpec then = asItStood(model, window, keptRow, upTo);
            return names.equals(kept.stream().map(Type.Column::name).toList()) ? then
                    : new TypedSelect(then, names, ExprType.one(Type.relation(shown)));
        }
        // each batch's number and time, named as the incoming rows have them, which no dataset's column is
        TypedTable record = recordsTable();
        Type.RelationType recordRow = record.rows();
        List<Type.Column> added = appendedColumns();
        TypedVariable b = new TypedVariable("r", ExprType.one(recordRow));
        List<Type.Column> named = new ArrayList<>(recordRow.columns());
        named.addAll(added);
        ExprType time = ExprType.one(added.get(1).type());
        TypedSpec batches = new TypedSelect(new TypedExtend(batchRecords(model, ingest, dataset.name(), table, record),
                List.of(new TypedFuncCol(IngestWords.LAKE_BATCH_ID, valueOf(recordRow, new TypedPropertyAccess(b,
                        BATCH_NUMBER, integer), integer)), new TypedFuncCol(IngestWords.LAKE_APPEND_TIME, valueOf(recordRow,
                                new TypedPropertyAccess(b, BATCH_TIME, time), time))), ExprType.one(Type.relation(
                                        new Type.RelationType(named)))), added.stream().map(Type.Column::name).toList(),
                ExprType.one(Type.relation(new Type.RelationType(added))));
        Type.RelationType batchRow = new Type.RelationType(added);
        TypedLambda sameBatch = new TypedLambda(List.of("a", "b"), List.of(new TypedNativeCall(CallNodes.platformFunction(
                model, Pure.EQUAL__ANY_MANY__ANY_MANY), List.of(new TypedPropertyAccess(new TypedVariable("a", ExprType.one(
                        keptRow)), IngestWords.LAKE_IN_ID, integer), new TypedPropertyAccess(new TypedVariable("b",
                                ExprType.one(batchRow)), IngestWords.LAKE_BATCH_ID, integer)), yes, null)), ExprType.one(
                                        new Type.FunctionType(List.of(new Type.Param(keptRow, Multiplicity.Bounded.ONE),
                                                new Type.Param(batchRow, Multiplicity.Bounded.ONE)), new Type.Param(
                                                        yes.type(), yes.multiplicity()))));
        List<Type.Column> joined = new ArrayList<>(kept);
        joined.addAll(added);
        String kinds = "meta::pure::functions::relation::JoinKind";
        return new TypedSelect(new TypedJoin(window, batches, new TypedEnumValue(kinds, "INNER", ExprType.one(
                new Type.EnumType(kinds))), sameBatch, java.util.Optional.empty(), null, ExprType.one(Type.relation(
                        new Type.RelationType(joined))), false), names, ExprType.one(Type.relation(shown)));
    }

    /** {@code rows}, a milestoned table's of {@code row}, each with the batch that closed it as it stood at {@code upTo}:
     *  one that a later batch has closed since was open. */
    private static TypedSpec asItStood(ModelContext model, TypedFilter rows, Type.RelationType row, TypedSpec upTo) {
        ExprType integer = ExprType.one(Type.Primitive.INTEGER);
        // a name no column of the row has, for the closing batch as it stood, until it takes the column's own
        String stood = IngestWords.LAKE_OUT_ID;
        do {
            stood += "_";
        } while (row.columns().stream().map(Type.Column::name).anyMatch(stood::equalsIgnoreCase));
        TypedVariable r = new TypedVariable("r", ExprType.one(row));
        TypedSpec closed = new TypedIf(compared(model, Pure.GREATER_THAN_EQUAL__NUMBER_1__NUMBER_1, r,
                IngestWords.LAKE_OUT_ID, upTo), new TypedCInteger(IngestWords.OPEN_BATCH_ID, integer),
                java.util.Optional.of(new TypedPropertyAccess(r, IngestWords.LAKE_OUT_ID, integer)), integer);
        Type.Column added = new Type.Column(stood, Type.Primitive.INTEGER, Multiplicity.Bounded.ONE);
        List<Type.Column> with = new ArrayList<>(row.columns());
        with.add(added);
        List<Type.Column> chosen = row.columns().stream().map(c -> c.name().equals(IngestWords.LAKE_OUT_ID) ? added : c)
                .toList();
        return new TypedRename(new TypedSelect(new TypedExtend(rows, List.of(new TypedFuncCol(stood, valueOf(row, closed,
                integer))), ExprType.one(Type.relation(new Type.RelationType(with)))), chosen.stream().map(
                        Type.Column::name).toList(), ExprType.one(Type.relation(new Type.RelationType(chosen)))), List.of(
                                new TypedRename.ColRename(stood, IngestWords.LAKE_OUT_ID)), ExprType.one(Type.relation(row)));
    }

    /** The function of one row of {@code row} that gives {@code value}, of the type {@code of}. */
    private static TypedLambda valueOf(Type.RelationType row, TypedSpec value, ExprType of) {
        return new TypedLambda(List.of("r"), List.of(value), ExprType.one(new Type.FunctionType(List.of(new Type.Param(row,
                Multiplicity.Bounded.ONE)), new Type.Param(of.type(), of.multiplicity()))));
    }

    /** {@code current}, a milestoned table's rows that were current at a batch, each shown open, as it then was: the
     *  column a later batch closes a row by is the open batch's number in its place. */
    private static TypedSpec open(TypedFilter current, Type.RelationType row) {
        ExprType integer = ExprType.one(Type.Primitive.INTEGER);
        Type.RelationType others = new Type.RelationType(row.columns().stream().filter(c -> !c.name().equals(
                IngestWords.LAKE_OUT_ID)).toList());
        if (others.columns().size() != row.columns().size() - 1) {
            throw new IllegalStateException("a milestoned table has a column " + IngestWords.LAKE_OUT_ID + ": "
                    + row.columns());
        }
        TypedLambda stillOpen = new TypedLambda(List.of("r"), List.of(new TypedCInteger(IngestWords.OPEN_BATCH_ID,
                integer)), ExprType.one(new Type.FunctionType(List.of(new Type.Param(others, Multiplicity.Bounded.ONE)),
                        new Type.Param(integer.type(), integer.multiplicity()))));
        TypedSpec shown = new TypedExtend(new TypedSelect(current, others.columns().stream().map(Type.Column::name).toList(),
                ExprType.one(Type.relation(others))), List.of(new TypedFuncCol(IngestWords.LAKE_OUT_ID, stillOpen)),
                ExprType.one(Type.relation(row.columns().getLast().name().equals(IngestWords.LAKE_OUT_ID) ? row
                        : new Type.RelationType(java.util.stream.Stream.concat(others.columns().stream(), row.columns().stream()
                                .filter(c -> c.name().equals(IngestWords.LAKE_OUT_ID))).toList()))));
        // a table that keeps business dates has two columns after it: each in its own place again
        return row.columns().getLast().name().equals(IngestWords.LAKE_OUT_ID) ? shown : new TypedSelect(shown,
                row.columns().stream().map(Type.Column::name).toList(), ExprType.one(Type.relation(row)));
    }

    /** Whether the row {@code r} was current at {@code batch}: it had come in, and no batch before had closed it. */
    private static TypedSpec current(ModelContext model, Type.RelationType row, TypedSpec batch) {
        return stood(model, row, batch, batch);
    }

    /** Whether the row {@code r} had come in by {@code cameBy}, and still stood at {@code stoodAt}. */
    private static TypedSpec stood(ModelContext model, Type.RelationType row, TypedSpec cameBy, TypedSpec stoodAt) {
        ExprType yes = ExprType.one(Type.Primitive.BOOLEAN);
        TypedVariable r = new TypedVariable("r", ExprType.one(row));
        TypedSpec cameIn = compared(model, Pure.LESS_THAN_EQUAL__NUMBER_1__NUMBER_1, r, IngestWords.LAKE_IN_ID, cameBy);
        TypedSpec notClosed = compared(model, Pure.GREATER_THAN_EQUAL__NUMBER_1__NUMBER_1, r, IngestWords.LAKE_OUT_ID,
                stoodAt);
        return new TypedNativeCall(CallNodes.platformFunction(model, Pure.AND__BOOLEAN_1__BOOLEAN_1),
                List.of(cameIn, notClosed), yes, null);
    }

    private static TypedSpec compared(ModelContext model, NativeFunctionDefinition by, TypedVariable r, String column,
            TypedSpec batch) {
        return new TypedNativeCall(CallNodes.platformFunction(model, by), List.of(new TypedPropertyAccess(r, column,
                ExprType.one(Type.Primitive.INTEGER)), batch), ExprType.one(Type.Primitive.BOOLEAN), null);
    }
}
