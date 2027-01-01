// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.base.Nullable;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedAccessPointRead;
import com.legend.compiler.spec.typed.TypedCDate;
import com.legend.compiler.spec.typed.TypedCLatestDate;
import com.legend.compiler.spec.typed.TypedDeployedRead;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedJoin;
import com.legend.compiler.spec.typed.TypedJoinSlot;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedRawSqlRelation;
import com.legend.compiler.spec.typed.TypedSelect;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.compiler.spec.typed.TypedUserCall;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.error.LakehouseFeature;
import com.legend.error.NotImplementedException;
import com.legend.model.DatabaseDefinition;
import com.legend.model.IngestDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * The rows of a class that are read from an ingest's datasets, at the dates the class is asked with
 * (docs/designs/2026-12-26-bitemporal-milestoning.md, "A class"; register: lakehouse-dated-classes). A dataset counts in
 * batches, so a processing date is applied where the dataset is read, inside whatever the class is mapped to: a filter
 * over a function's rows would come after the function's own {@code latest()} had left out what was open then.
 */
public final class DatedReads {

    private DatedReads() {
    }

    /** A dataset that {@code rows}, a class's or a joined table's, are read from; null where they are of other tables
     *  alone. A table joined to them by the mapping is no part of them: it has dates of its own. */
    public static @Nullable TypedTableReference dataset(ModelContext model, TypedSpec rows) {
        TypedTableReference[] found = new TypedTableReference[1];
        eachTable(rows, table -> {
            if (found[0] == null && dates(model, table).filter(kept -> kept.batches() != null).isPresent()) {
                found[0] = table;
            }
            return table;
        });
        return found[0];
    }

    /** The dataset ({@link #dataset}) of {@code rows} that are asked at a date, {@code now} where it is {@code %latest}.
     *  Refused by name where a data product's rows are among them as they are deployed: no date can be asked inside a view,
     *  and one that is passed over would give the rows of another day. One whose rows are those known now is asked for
     *  them. */
    public static @Nullable TypedTableReference asked(ModelContext model, TypedSpec rows, boolean now) {
        eachRead(rows, read -> {
            if (read instanceof TypedDeployedRead product && product.dates() != TypedDeployedRead.Dates.ANY
                    && !(now && product.dates() == TypedDeployedRead.Dates.LATEST)) {
                throw new NotImplementedException(LakehouseFeature.READING_THE_PAST, "a class with a date is not read yet from "
                        + product.accessPoint() + ", which " + product.deployment() + " deploys: its rows are those its own"
                        + " function gives, whatever date the class is asked with. " + (product.dates() == TypedDeployedRead.Dates.LATEST
                                ? "They are those known now, so ask a class with a processing date alone, with %latest; or give"
                                : "Give") + " the access point a parameter for the date, or map the class to it without one");
            }
            return read;
        });
        return dataset(model, rows);
    }

    /** Whether {@code rows} are read, some of them, as a data product is deployed. */
    public static boolean ofAProduct(TypedSpec rows) {
        boolean[] found = new boolean[1];
        eachRead(rows, read -> {
            found[0] |= read instanceof TypedDeployedRead;
            return read;
        });
        return found[0];
    }

    /** Whether {@code body}, a function's standing on the tables it reads, gives the same rows where each dataset it reads
     *  is read as it is known now ({@link #known} at {@code %latest}): each goes through {@code latest()}, with nothing but
     *  filters and a choice of columns between them. Where that is not seen, it does not. */
    public static boolean asKnownNow(ModelContext model, List<TypedSpec> body) {
        return body.stream().allMatch(of -> asKnownNow(model, of, false));
    }

    private static boolean asKnownNow(ModelContext model, TypedSpec of, boolean open) {
        return switch (of) {
            case TypedTableReference table -> open && (table.versions() == TypedTableReference.Versions.NOW
                    || table.historyOf() == null && table.versions() == null) && table.incoming() == null && dataset(model, table) != null;
            case TypedFilter filter -> asKnownNow(model, filter.source(), open || IngestReads.keepsTheOpen(filter.predicate()))
                    && asKnownNow(model, filter.predicate(), false);
            case TypedSelect select -> asKnownNow(model, select.source(), open);
            case TypedVariable variable -> true;
            // what stands on no table yet, and a text: what they read is not seen here
            case TypedGetAll rows -> false;
            case TypedUserCall call -> false;
            case TypedAccessPointRead read -> false;
            case TypedRawSqlRelation text -> false;
            default -> (!of.children().isEmpty() || Type.relationSchema(of.info().type()) == null)
                    && of.children().stream().allMatch(child -> asKnownNow(model, child, false));
        };
    }

    /** Whether {@code dataset}'s rows say the dates they hold for. */
    public static boolean keepsBusinessDates(ModelContext model, TypedTableReference dataset) {
        return dates(model, dataset).filter(kept -> kept.business() != null).isPresent();
    }

    /** {@code rows}, where they are a dataset's that keeps business dates and is not read at a date yet, as they are known
     *  now: what holds on a day is asked of what is known, so of no row a batch has closed. Any others as they are. */
    public static TypedSpec settled(ModelContext model, TypedSpec rows) {
        TypedTableReference dataset = dataset(model, rows);
        return dataset == null || dataset.dated() || !keepsBusinessDates(model, dataset) ? rows
                : eachDataset(model, rows, table -> IngestReads.knownNow(model, table), other -> other);
    }

    /** {@code rows}, each dataset among them that is read at no date yet asked for every version it keeps. Refused where a
     *  data product's rows are among them ({@link #asked}). */
    public static TypedSpec everyVersion(ModelContext model, TypedSpec rows) {
        asked(model, rows, false);
        return eachDataset(model, rows, table -> table.historyOf() != null || table.versions() != null ? table
                : table.asking(TypedTableReference.Versions.EVERY), other -> other);
    }

    /** The dates {@code table} keeps: those it declares, or a materialized view's, which is no table a mapping names and
     *  is read inside a function. Whoever dates a read asks here: the model's own answer knows of no view, and a date
     *  asked of one would be passed over without a word. */
    public static Optional<DatabaseDefinition.TableDefinition.Milestoning> dates(ModelContext model,
            TypedTableReference table) {
        Optional<IngestDefinition.View> view = model.findIngestView(table.store(), table.table());
        return view.isEmpty() ? model.findTableMilestoning(table.store(), table.table()) : Optional.of(view.get().ingest()
                .keepsBusinessDates(view.get().dataset()) ? IngestDefinition.KEPT_BY_BOTH : IngestDefinition.KEPT_BY_BATCH);
    }

    /** {@code rows}, read from a dataset or as a data product is deployed, as they were known at {@code date}; {@code
     *  other}: how any other table among them is read then. */
    public static TypedSpec known(ModelContext model, TypedSpec rows, TypedSpec date, UnaryOperator<TypedSpec> other) {
        if (date instanceof TypedCLatestDate || dataset(model, rows) == null) {
            return eachDataset(model, rows, table -> IngestReads.knownNow(model, table), other);
        }
        TypedSpec by = oneDate(rows, date);
        return eachDataset(model, rows, table -> IngestReads.known(model, table, by), other);
    }

    /** {@code rows}, read from a dataset: each version known at some time from {@code start} to {@code end}. */
    public static TypedSpec knownBetween(ModelContext model, TypedSpec rows, TypedSpec start, TypedSpec end,
            UnaryOperator<TypedSpec> other) {
        TypedSpec from = oneDate(rows, start);
        TypedSpec to = oneDate(rows, end);
        return eachDataset(model, rows, table -> IngestReads.knownBetween(model, table, from, to), other);
    }

    /** The refusal of a business date asked of {@code dataset}. */
    public static NotImplementedException keepsNoBusinessDate(TypedTableReference dataset, String of) {
        return new NotImplementedException(LakehouseFeature.READING_THE_PAST, "'" + of + "' is asked with a business date,"
                + " and " + named(dataset) + " keeps none: it keeps when each row was known, so a class over it is"
                + " <<temporal.processingtemporal>>, or has no dates");
    }

    /** The refusal of a processing date of {@code dataset} that another row gives, or a list of dates. */
    public static NotImplementedException manyDates(TypedTableReference dataset) {
        return new NotImplementedException(LakehouseFeature.READING_THE_PAST, "a processing date that is each row's own"
                + " is not read yet from " + named(dataset) + ": its batch is looked up once a query, so give one date for"
                + " all of them (a date, %latest, or a parameter)");
    }

    /** The refusal of the times a row of {@code dataset} was known from and until ({@code milestoning.in}, {@code .out},
     *  or its own {@code processingDate} among every version). */
    public static NotImplementedException noTimesOfItsOwn(String of, String read) {
        return new NotImplementedException(LakehouseFeature.READING_THE_PAST, "'" + read + "' of '" + of + "' is not read"
                + " yet: its rows are a dataset's, which keeps the numbers of the batches a row came in with and stood until,"
                + " LAKE_IN_ID and LAKE_OUT_ID, and no times");
    }

    /** What stands for the column of a time a row was known from or until where its table keeps batches: no column's name. */
    public static final String NO_TIME = "";

    private static TypedSpec oneDate(TypedSpec rows, TypedSpec date) {
        if (date instanceof TypedCDate written && written.value().strictDatePart() == null) {
            throw new NotImplementedException(LakehouseFeature.READING_THE_PAST, "the processing date %"
                    + written.value().canonicalText() + " names no day: a dataset is read as it was known at a day or a"
                    + " time");
        }
        if (date.anyNode(n -> n instanceof TypedPropertyAccess)) {
            TypedTableReference[] of = new TypedTableReference[1];
            eachTable(rows, table -> {
                of[0] = of[0] == null ? table : of[0];
                return table;
            });
            throw manyDates(of[0]);
        }
        return date;
    }

    private static String named(TypedTableReference dataset) {
        return "the dataset " + dataset.table() + " of " + dataset.store();
    }

    private static TypedSpec eachDataset(ModelContext model, TypedSpec rows, Function<TypedTableReference, TypedSpec> its,
            UnaryOperator<TypedSpec> other) {
        return eachTable(rows, table -> dataset(model, table) == null ? other.apply(table) : its.apply(table));
    }

    private static TypedSpec eachTable(TypedSpec rows, Function<TypedTableReference, TypedSpec> read) {
        return eachRead(rows, of -> of instanceof TypedTableReference table ? read.apply(table) : of);
    }

    private static TypedSpec eachRead(TypedSpec rows, UnaryOperator<TypedSpec> read) {
        return switch (rows) {
            case TypedTableReference table -> read.apply(table);
            case TypedDeployedRead product -> read.apply(product);
            // what the mapping joins to the rows, and not a function's own join
            case TypedJoin join when !join.userCondition() -> first(join, read);
            case TypedJoinSlot slot -> first(slot, read);
            case TypedNavigate step -> first(step, read);
            default -> rows.mapChildren(child -> eachRead(child, read));
        };
    }

    private static TypedSpec first(TypedSpec step, UnaryOperator<TypedSpec> read) {
        List<TypedSpec> of = new ArrayList<>(step.children());
        of.set(0, eachRead(of.getFirst(), read));
        return step.withChildren(of);
    }
}
