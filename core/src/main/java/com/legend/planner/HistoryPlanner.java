// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.TypedQuery;
import com.legend.base.Nullable;
import com.legend.cache.Hash;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.LandedViews;
import com.legend.compiler.spec.ViewReads;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedDeployedRead;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.database.Databases;
import com.legend.error.LakehouseFeature;
import com.legend.error.LegendCompileException;
import com.legend.error.NotImplementedException;
import com.legend.executionplan.Connection;
import com.legend.executionplan.ConnectionSpecification;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.ExecutionPlan;
import com.legend.json.Json;
import com.legend.lowering.EqSame;
import com.legend.model.ConnectionDefinition;
import com.legend.model.IngestDefinition;
import com.legend.plan.PlanColumns;
import com.legend.planner.DeploymentCommand.DatasetFile;
import com.legend.protocol.IngestWords;
import com.legend.protocol.Protocol;
import com.legend.setup.Ddl;
import com.legend.setup.LoadSteps;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.TypeFact;
import com.legend.sql.dialect.AccountRights;
import com.legend.sql.dialect.BatchLanding;
import com.legend.sql.dialect.DeployedViews;
import com.legend.sql.dialect.HostOperation;
import com.legend.sql.dialect.LandingInOneText;
import com.legend.sql.dialect.LandingInSteps;
import com.legend.sql.dialect.SqlDialect;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * THE PLAN THAT LANDS ONE BATCH OF AN INGEST on its deployment's history target
 * (docs/designs/2026-12-22-lakehouse-end-to-end.md, step 2): each dataset's file into its table, in one transaction, so
 * the batch lands whole or not at all. Its number is one past the ingest's last, which {@link #LOCK} keeps; a row for
 * each dataset in {@link #METADATA} records it, and the plan answers what they say. A request that has landed lands
 * nothing again, and is answered with the batch it was. SQL and data only: each file is named by its digest, and the
 * runner is handed the files beside the plan ({@code exec.ProductRun#run}); or by its address, and its database reads it
 * there by itself.
 */
public final class HistoryPlanner {

    /** Lite's own two tables on a history target: each ingest's last batch number, and a row for each dataset in each
     *  batch, with the columns legend-engine's loader records one by. */
    static final String LOCK = "batch_lock";
    static final String METADATA = IngestDefinition.BATCH_RECORDS.name();

    /** What lite adds to a batch's row: whose rows its table holds, and the dataset by its own name. */
    private static final String INGEST = IngestDefinition.RECORDED_INGEST;
    private static final String DATASET = IngestDefinition.RECORDED_DATASET;
    /** And how a file of it says the dates its rows hold for, where they do ({@link Timeline#way}). */
    private static final String PERIODS = "periods";
    /** The member of an additional_metadata that says a table's key, as {@link Batch#keyText} writes it: of one in a
     *  catalog, which keeps none. */
    private static final String KEY = "key";

    /** The longest request id {@link #METADATA} keeps: a SHA-256 in hex, as legend-engine's. */
    private static final int REQUEST_ID = 64;

    /** A dataset's file in its row of {@link #METADATA}, beside the names legend-engine's loader writes there: its
     *  SHA-256. */
    private static final String FILE_DIGEST = "file_digest";

    /** In place of its SHA-256, where nobody here has read the file: the checksum its database finds it to have. */
    private static final String FILE_CHECKSUM = "file_checksum";

    /** How the model had a milestoned dataset's file read ({@link Landing#read}), beside its digest: read another way, the
     *  same file says other rows. */
    private static final String FILE_READ = "file_read";

    /** The SHA-256 of what a batch says of itself ({@link BatchDocument}), which its request again must say. */
    private static final String ATTRIBUTES_DIGEST = "batch_attributes_digest";

    /** The columns of a delivery's files that its dataset has not, their names one after another. */
    private static final String NOT_READ = "columns_not_read";
    /** What a column of a file's that has no name is called there. */
    private static final String NO_NAME = "(no name)";

    /** Which of a delivery's files name the field that marks a row deleted on no line, in words. */
    private static final String NO_DELETES = "no_deletes";

    /** The account that landed a delivery, as its database names whoever asks. */
    private static final String LOADED_BY = "loaded_by";

    /** Which file of its delivery a staged row came in, from 1: a column of the session's own. */
    private static final String FILE = "__file";

    /** The day a delivery says its rows are of, beside its file's digest, where they say none: the same file of another
     *  day is another. */
    private static final String FILE_DAY = "file_day";

    /** A view's row of {@link #METADATA} says what its batch was computed from, where a file's says its file and how
     *  it was read: its function, by the SHA-256 of the statement that answers its rows; how its rows are landed, as one
     *  text; and the batch read of each ingest. */
    private static final String FUNCTION = "function";
    private static final String LANDED = "landed";
    private static final String READ = "read";
    private static final String OTHER = "other_";

    /** Whether a view's batch landed with its ingest's barrier not asked, by the word of whoever refreshed it. */
    private static final String BARRIER_IGNORED = "barrier_ignored";

    /** The tables of the session's own that the datasets' files are read into, each by its number after this. */
    private static final String STAGED = "__landed_";

    /** Where a row stands among its key's by their version, the highest first: a column of the session's own. */
    private static final String HIGHEST = "__highest";

    private HistoryPlanner() {
    }

    /** The plan that lands {@code files} -- all of a delivery, those of each dataset {@code deployment} lands of {@code
     *  ingest} by its name -- as the ingest's next batch. {@code rows}: how many rows a dataset's files were sent with, all
     *  together, where the sender says it; others are refused. {@code mayBeEmpty}: the datasets whose file may have no rows, or a snapshot
     *  fewer than its ingest keeps, which is refused of any other. {@code request}: the caller's id for this delivery, or null for
     *  the SHA-256 of its files' digests; one that has landed lands nothing, and one that landed with other files is
     *  refused. With none of the caller's, so is a milestoned dataset's file that landed before and whose rows, or whose
     *  reading, have changed since. Refused by name where the deployment cannot land it or a file is missing. */
    public static ExecutionPlan load(ModelContext ctx, String deployment, String ingest, Map<String, List<DatasetFile>> files,
            Map<String, Long> rows, Set<String> mayBeEmpty, @Nullable String request) {
        return load(ctx, deployment, new DeploymentCommand.Load(ingest, files, rows, mayBeEmpty, request, null));
    }

    /** Whether {@code deployment}'s database reads a delivery faster where no row's place is told. */
    static boolean readsByRow(ModelContext ctx, String deployment) {
        return landing(ctx, deployment) instanceof LandingInSteps;
    }

    /** {@link #load(ModelContext, String, String, Map, Map, Set, String)}, its batch saying its attributes of itself ({@link
     *  BatchDocument}): the same request again with others is refused. */
    static ExecutionPlan load(ModelContext ctx, String deployment, DeploymentCommand.Load load) {
        return ExecutionPlan.writing(List.of(), loading(ctx, deployment, load, () -> BatchDocument.of(ctx, load.ingest(),
                load.attributes(), "a load")).sequence());
    }

    /** {@code says}: what the batch says of itself, asked for once the deployment is known to land the ingest. */
    private static Batch loading(ModelContext ctx, String deployment, DeploymentCommand.Load load,
            java.util.function.Supplier<@Nullable BatchDocument> says) {
        String ingest = load.ingest();
        Map<String, List<DatasetFile>> files = load.files();
        Map<String, Long> rows = load.rows();
        Set<String> mayBeEmpty = load.mayBeEmpty();
        String request = load.request();
        ConnectionDefinition connection = DeploymentPlanner.history(ctx, deployment);
        List<String> datasets = DeploymentPlanner.landed(ctx, deployment).datasets().stream()
                .filter(d -> d.ingest().equals(ingest)).map(DataProducts.Dataset::name).toList();
        if (datasets.isEmpty()) {
            throw new IllegalArgumentException("the deployment " + deployment + " lands no dataset of " + ingest);
        }
        if (!files.keySet().equals(new LinkedHashSet<>(datasets)) || files.values().stream().anyMatch(List::isEmpty)) {
            throw new IllegalArgumentException("a load of " + ingest + " takes a file, or more, for each dataset the deployment "
                    + deployment + " lands of it, " + datasets + ", and was given " + files.entrySet().stream().filter(e ->
                            !e.getValue().isEmpty()).map(Map.Entry::getKey).toList());
        }
        if (!datasets.containsAll(rows.keySet())) {
            throw new IllegalArgumentException("a load of " + ingest + " lands " + datasets + ", and was told how many rows "
                    + rows.keySet() + " have");
        }
        if (!datasets.containsAll(mayBeEmpty)) {
            throw new IllegalArgumentException("a load of " + ingest + " lands " + datasets + ", and was told that "
                    + mayBeEmpty + " may be empty");
        }
        if (request != null && (request.strip().isEmpty() || request.length() > REQUEST_ID)) {
            throw new IllegalArgumentException("a load's request id is 1 to " + REQUEST_ID + " characters: '" + request
                    + "'");
        }
        IngestDefinition declared = ctx.findIngest(ingest).orElseThrow();
        SqlDialect dialect = Databases.dialect(connection.databaseType());
        BatchLanding on = landing(ctx, deployment);
        boolean straight = !(on instanceof LandingInOneText text) || text.readsIntoATable();
        String kind = Objects.requireNonNull(Objects.requireNonNull(declared.ingest().readMode()).formatType());
        BatchLanding.Layout layout = kind.equals("CSV") ? WrittenLayout.of(declared) : null;
        BatchDocument document = says.get();
        List<Landing> landings = new ArrayList<>();
        for (Protocol.PIngestDataset d : declared.ingest().datasets()) {
            if (datasets.contains(d.name())) {
                SqlDdl.CreateTable table = declared(ctx, on, declared, d);
                Cleaning cleaning = cleaning(d);
                Map<String, BatchLanding.Written> dates = kind.equals("Parquet") ? Map.of() : WrittenTimes.of(declared, table,
                        on);
                List<DatasetFile> its = Objects.requireNonNull(files.get(d.name()));
                if (its.size() > 1 && !on.cleansADelivery()) {
                    throw new IllegalArgumentException("a load was given " + its.size() + " files of " + d.name()
                            + ", which lite does not land together on a " + connection.databaseType()
                            + " database yet: give it one");
                }
                Set<String> addresses = new HashSet<>();
                for (DatasetFile file : its) {
                    if (file instanceof DatasetFile.Located located && !addresses.add(name(located))) {
                        throw new IllegalArgumentException("a load was given the file of " + d.name() + " at " + name(located)
                                + " twice");
                    }
                }
                Change change = change(declared, d, mayBeEmpty.contains(d.name()), dated(declared, d, document));
                String staged = STAGED + (landings.size() + 1);
                List<Source.Delivered> read = new ArrayList<>();
                for (String as : told(its)) {
                    DatasetFile file = its.get(read.size());
                    if (kind.equals("Parquet") && noByte(file)) {
                        throw new IllegalArgumentException("the file '" + as + "' is not a whole Parquet file: it has no bytes");
                    }
                    BatchLanding.Delivered delivered = layout != null
                            ? new BatchLanding.Delivered.Csv(BatchLanding.Named.of(as), layout, header(file, layout, on),
                                    dates, cleaning.trim())
                            : kind.equals("JSON") ? new BatchLanding.Delivered.Json(BatchLanding.Named.of(as), dates,
                                    unnamed(load.mayBeMissing(), table, change), deleted(change, undeclared(table, change)
                                            ? new BatchLanding.Unread(unmarked(staged), read.size() + 1) : null), cleaning.trim())
                                    : new BatchLanding.Delivered.Parquet(BatchLanding.Named.of(as), Objects.requireNonNull(
                                            declared.ingest().readMode().format()).scanned().useVectorizedScanner(),
                                            load.mayBeMissing(), new BatchLanding.Unread(unread(staged), read.size() + 1),
                                            cleaning.trim());
                    DataRef.Format format = layout != null ? new DataRef.Csv(layout.delimiter(), layout.quote(),
                            layout.escape(), layout.named(), layout.named() ? 0 : layout.header()) : kind.equals("JSON")
                                    ? file instanceof DatasetFile.Handed ? LINES : DataRef.Json.RECORDS
                                    : DataRef.Parquet.PARQUET;
                    String unread = file instanceof DatasetFile.Located located ? unread(located, format,
                            connection.databaseType(), request) : null;
                    if (unread != null) {
                        throw new IllegalArgumentException("the file of " + d.name() + " is at " + name(file) + ", " + unread);
                    }
                    read.add(new Source.Delivered(delivered, written(file, format, kind), format,
                            file instanceof DatasetFile.AsText text ? put(text, format, connection.databaseType()) : null));
                }
                Function<Source, Landing> landing = from -> new Landing(table, Own.of(on, ingest), tableOf(declared, d, on,
                        connection), staged, from, change, d.storageLayoutClusterColumns(), straight, cleaning, load.mayBeMissing(), rows.get(d.name()));
                landings.add(landing.apply(read.size() == 1 ? read.getFirst() : new Source.Files(IntStream.rangeClosed(1,
                        read.size()).mapToObj(i -> landing.apply(read.get(i - 1)).part(i)).toList())));
            }
        }
        mayBeMissing(ingest, landings, load.mayBeMissing());
        landings.forEach(l -> l.files().forEach(HistoryPlanner::namedOnce));
        // each file with its table, sorted: the order the model writes its datasets in is no part of a delivery; and with
        // the columns that are not read, so that it lands again once its model has them
        String id = request != null ? request : Hash.ofUtf8(String.join("\n", landings.stream().flatMap(l -> l.files()
                .stream()).map(l -> Objects.requireNonNull(l.sha256()) + " " + l.name() + (l.day() == null ? "" : " " + l.day())
                        + FileColumns.notRead(l).stream().map(c -> " -" + c).collect(Collectors.joining())).sorted().toList())).hex();
        Asked.Delivery delivery = new Asked.Delivery(deployment, ingest, landings, document,
                WrittenTimes.zones(declared), id, request != null, declared.ingest().batchAttributesType() != null, load.byRow());
        ExecutionPlan.Target target = Targets.landing(new ExecutionPlan.Database.Declared(ConnectionPlans.ofHistory(ctx,
                deployment), null), dialect);
        return switch (on) {
            case LandingInSteps landing -> new InSteps(delivery, landing, dialect, target);
            case LandingInOneText landing -> new InOneText(delivery, landing, dialect, target, null);
        };
    }

    /** The table of the session's own that says which columns of the files staged in {@code staged} are not read, where only
     *  their database finds it out. */
    private static SqlDdl.CreateTable unread(String staged) {
        return Batch.temporary(staged + "_unread", BatchLanding.UNREAD);
    }

    /** The columns that no line of a JSON file need name: {@code mayBeMissing}, and the field that marks a row deleted where
     *  {@code table} has no such column, since a file that names it on no line deletes nothing. */
    private static Set<String> unnamed(Set<String> mayBeMissing, SqlDdl.CreateTable table, Change change) {
        return !undeclared(table, change) ? mayBeMissing : Stream.concat(mayBeMissing.stream(), Stream.of(Objects.requireNonNull(
                ((Change.Milestoned) change).deletes()).deleteField())).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Whether the field that marks a file's row deleted is no column of {@code table}. */
    private static boolean undeclared(SqlDdl.CreateTable table, Change change) {
        Protocol.PIngestDeleteIndicator deletes = change instanceof Change.Milestoned m ? m.deletes() : null;
        return deletes != null && table.columns().stream().noneMatch(c -> c.name().equals(deletes.deleteField()));
    }

    /** The table of the session's own that says which JSON files staged in {@code staged} mark no row deleted. */
    private static SqlDdl.CreateTable unmarked(String staged) {
        return Batch.temporary(staged + "_unmarked", BatchLanding.UNREAD);
    }

    /** What marks a file's row deleted, whose rows change a table as {@code change} says. */
    private static BatchLanding.@Nullable Deleted deleted(Change change, BatchLanding.@Nullable Unread unnamed) {
        return change instanceof Change.Milestoned m && m.deletes() != null ? new BatchLanding.Deleted(m.deletes()
                .deleteField(), m.deletes().deleteValues(), unnamed) : null;
    }

    /** The names of {@code file}'s cells, by its first line; null where nobody has read that line, where it is no header, or
     *  where the database reads a file by its model's order alone. */
    private static @Nullable List<String> header(DatasetFile file, BatchLanding.Layout layout, BatchLanding on) {
        String line = file.firstLine();
        return line == null || !layout.named() || !on.readsByName() ? null : CsvHeader.names(line, layout);
    }

    /** {@code columns}, which a load says may be missing, refused where none of its datasets has one, and where every row has a
     *  value of it. */
    private static void mayBeMissing(String ingest, List<Landing> landings, Set<String> columns) {
        for (String column : columns) {
            List<SqlDdl.Column> its = landings.stream().flatMap(l -> l.brought().stream()).filter(c -> c.name().equals(column))
                    .toList();
            if (its.isEmpty()) {
                throw new IllegalArgumentException("a load of " + ingest + " was told that the column " + column
                        + " may be missing, and none of its datasets has it");
            }
            if (its.stream().allMatch(FileColumns::needed)) {
                throw new IllegalArgumentException("a load of " + ingest + " was told that the column " + column
                        + " may be missing, and the model says that every row has it");
            }
        }
    }

    /** {@code file}, refused where two of its cells have the name of one column. */
    private static void namedOnce(Landing file) {
        List<String> header = FileColumns.header(file);
        for (SqlDdl.Column c : header == null ? List.<SqlDdl.Column>of() : file.brought()) {
            if (java.util.Collections.frequency(header, c.name()) > 1) {
                throw new IllegalArgumentException("the file '" + file.delivered().name().only() + "' names its column "
                        + c.name() + " twice");
            }
        }
    }

    /** What {@code file} is called: its name, or the address it is at. */
    private static String name(DatasetFile file) {
        return switch (file) {
            case DatasetFile.Handed handed -> handed.ref().name();
            case DatasetFile.AsText text -> text.ref().name();
            case DatasetFile.Located located -> located.at().url();
        };
    }

    /** What each of {@code files} is told by: its name, and where another of them has that name, its place among them. */
    private static List<String> told(List<DatasetFile> files) {
        List<String> names = files.stream().map(HistoryPlanner::name).toList();
        return IntStream.range(0, names.size()).mapToObj(i -> java.util.Collections.frequency(names, names.get(i)) == 1
                ? names.get(i) : names.get(i) + " (" + (i + 1) + ")").toList();
    }

    /** {@code file} holds nothing. A text one, not the header its ingest has read: its rows are none, whatever its layout, so it
     *  is neither sent nor read. */
    private static boolean noByte(DatasetFile file) {
        return file instanceof DatasetFile.Handed handed && handed.ref().size() == 0;
    }

    /** The table of {@code d}, a dataset of {@code ingest}, as its model declares it and {@code on} keeps it. */
    private static SqlDdl.CreateTable declared(ModelContext ctx, BatchLanding on, IngestDefinition ingest,
            Protocol.PIngestDataset d) {
        return on.keeping(Ddl.createTable(ctx.findOwnTableDefinition(ingest.qualifiedName(), d.name()).orElseThrow(),
                ingest.ingest().datasetGroup()), ingest.finest(d));
    }

    /** What an ingest keeps on a history target: its datasets' tables and its views', and lite's own beside them; and how each
     *  of its views that its model has changed since it was last refreshed is told. */
    record Tables(List<Kept> kept, List<BatchLanding.Deployed> own, List<DeployedViews.Behind> behind) {
    }

    /** Where the batches of a dataset are recorded, and the name they are recorded by. */
    record Recorded(SqlDdl.CreateTable records, String name) {
    }

    /** Where {@code deployment} records the batches of {@code dataset}. */
    static Recorded recorded(ModelContext ctx, String deployment, DataProducts.Dataset dataset) {
        BatchLanding on = landing(ctx, deployment);
        IngestDefinition of = ctx.findIngest(dataset.ingest()).orElseThrow();
        SqlDdl.CreateTable beside = on.keeping(new SqlDdl.CreateTable(of.ingest().datasetGroup(), LOCK, NameQuoting.BARE,
                List.of(), false, true), Set.of());
        return new Recorded(Batch.metadata(beside, Own.of(on, dataset.ingest())), tableOf(of, of.dataset(dataset.name())
                .orElseThrow(), on, DeploymentPlanner.history(ctx, deployment)));
    }

    /** Whether a refresh lands a view by {@code on}. */
    static boolean landsViews(BatchLanding on) {
        return switch (on) {
            case LandingInSteps steps -> true;
            case LandingInOneText text -> text.landsViews();
        };
    }

    /** What {@code work} makes of {@code view}. A view that lite plans no refresh of has no table to make, and is refused
     *  by its name, as what is wrong with its model where that is why. */
    private static <T> T named(String view, ConnectionDefinition on, java.util.function.Supplier<T> work) {
        try {
            return work.get();
        } catch (NotImplementedException | IllegalArgumentException | IllegalStateException refused) {
            String said = "the view " + view + " is not landed on " + on.databaseType() + ": " + refused.getMessage();
            throw refused instanceof IllegalArgumentException ? new IllegalArgumentException(said, refused)
                    : new NotImplementedException(said, refused);
        }
    }

    /** What each ingest that {@code deployment} lands keeps on its history target: every dataset, and every view a refresh
     *  lands there. */
    static List<Tables> tables(ModelContext ctx, String deployment) {
        ConnectionDefinition connection = DeploymentPlanner.history(ctx, deployment);
        SqlDialect dialect = Databases.dialect(connection.databaseType());
        BatchLanding on = landing(ctx, deployment);
        DeploymentPlanner.Landed landed = DeploymentPlanner.landed(ctx, deployment);
        boolean views = landsViews(on);
        List<Tables> all = new ArrayList<>();
        for (String name : Stream.concat(landed.datasets().stream(), views ? landed.views().stream() : Stream.of()).map(
                DataProducts.Dataset::ingest).collect(Collectors.toCollection(LinkedHashSet::new))) {
            IngestDefinition ingest = ctx.findIngest(name).orElseThrow();
            Reads reads = new Reads(ctx.onHistoryOf(deployment), deployment, name, connection, dialect);
            Places places = reads.places;
            List<Kept> kept = new ArrayList<>();
            List<DeployedViews.Behind> behind = new ArrayList<>();
            boolean says = false;
            for (Protocol.PIngestDataset d : ingest.ingest().datasets()) {
                DataProducts.Dataset its = new DataProducts.Dataset(name, d.name());
                if (landed.datasets().contains(its)) {
                    kept.add(reads.kept(ingest, d));
                    says |= ingest.keepsBusinessDates(d) && new Dated(ingest.businessDates(d), null, says(ingest)).keepsDays();
                } else if (views && landed.views().contains(its)) {
                    IngestDefinition.View of = new IngestDefinition.View(ingest, d);
                    readsNoRowsOfItsOwn(ctx, deployment, of);
                    // as a refresh plans it, in the order of its ingest's, so that both write one text of its function
                    Landing view = named(name + "." + d.name(), connection, () -> reads.landing(of, STAGED, true,
                            new LinkedHashSet<>()));
                    kept.add(reads.kept(ingest, d, view));
                    behind.add(new DeployedViews.Behind(name + "." + d.name(), reads.changes.contains(d.name()),
                            Batch.changed(kept.getLast(), view)));
                    says |= view.dated() != null && view.dated().keepsDays();
                }
            }
            ingest.checkKept(ctx::isView, reads.changes);
            Own own = Own.of(on, name);
            SqlDdl.CreateTable beside = kept.getFirst().table();
            List<BatchLanding.Deployed> its = new ArrayList<>(List.of(turns(on, places.lock(beside, name)),
                    new BatchLanding.Deployed.Own(Batch.metadata(beside, own))));
            if (says) {
                its.add(new BatchLanding.Deployed.Own(Batch.own(beside, own.said(), Timeline.saidColumns())));
            }
            all.add(new Tables(kept, its, behind));
        }
        return all;
    }

    /** {@code lock}, where an ingest's batches take their turns, as {@code on} has it made. */
    private static BatchLanding.Deployed turns(BatchLanding on, SqlDdl.CreateTable lock) {
        return switch (on) {
            case LandingInSteps steps -> new BatchLanding.Deployed.Own(lock);
            case LandingInOneText text -> new BatchLanding.Deployed.Turns(lock);
        };
    }

    /** How a JSON file's bytes are sent: as lines, each whole, which a file of one value a line is. A JSON text holds
     *  the character that would part two values only where it is no JSON. */
    private static final DataRef.Csv LINES = new DataRef.Csv('\u0001', null, null, false, 0);

    /** {@code given}, its bytes read in the {@code format} its ingest says, whose files are of {@code kind}. A reference
     *  that calls its file a CSV one is whoever names the file's, who has not read the model; one that calls it another
     *  kind than its ingest's is refused. */
    private static DatasetFile written(DatasetFile given, DataRef.Format format, String kind) {
        return switch (given) {
            case DatasetFile.Handed handed -> new DatasetFile.Handed(written(handed.ref(), format, kind), handed.firstLine());
            case DatasetFile.AsText text -> new DatasetFile.AsText(written(text.ref(), format, kind), text.folder(), text.firstLine());
            case DatasetFile.Located located -> located;
        };
    }

    private static DataRef written(DataRef file, DataRef.Format format, String kind) {
        if (!(file.format() instanceof DataRef.Csv) && !file.format().equals(format)) {
            throw new IllegalArgumentException("the file " + file.name() + " is " + file.format().getClass().getSimpleName()
                    + ": its ingest's files are " + kind + " ones");
        }
        return new DataRef(file.namespace(), file.name(), file.digest(), file.size(), format);
    }

    /** Where a database of {@code type} writes {@code file} of a statement's text; refused by name where it writes none, or
     *  not this one. */
    private static LandingInOneText.Put put(DatasetFile.AsText file, DataRef.Format format,
            ConnectionDefinition.DatabaseType type) {
        LandingInOneText.Put put = landingOn(type) instanceof LandingInOneText text ? text.put(file.folder(), file.ref().name())
                : null;
        if (put == null) {
            throw new IllegalArgumentException("the file " + file.ref().name() + " is sent as a statement's text, of which a "
                    + type + " database writes no file");
        }
        String not = format instanceof DataRef.Parquet ? "is a Parquet file, whose bytes are no text"
                : ((LandingInOneText) landingOn(type)).notPut(file.ref().size());
        if (not != null) {
            throw new IllegalArgumentException("the file " + file.ref().name() + " " + not + ". Load it by the address " + type
                    + " reads it at, from the command line or Python, or give the page a link to send it by");
        }
        return put;
    }

    /** Why no database of {@code type} is told to read {@code file} by itself, as the end of a sentence that says where it
     *  is; or null. Lite does not see such a file: it checks none of its lines, and cannot tell it from another. Whoever
     *  sent one for this load has checked them, and says which it is. */
    private static @Nullable String unread(DatasetFile.Located file, DataRef.Format format,
            ConnectionDefinition.DatabaseType type, @Nullable String request) {
        String not = landingOn(type).notRead(file.at().url());
        if (not != null) {
            return "and on a " + type + " database " + not;
        }
        if (file.sent() && !landingOn(type).takesAway()) {
            return "and no load on a " + type + " database takes its file away as it ends, so none is sent there for it alone";
        }
        if (!file.sent() && format instanceof DataRef.Csv csv && (csv.escape() != null || csv.skipped() > 0)) {
            return "and its format " + (csv.escape() != null ? "names an escape character (escapeCharacter)"
                    : "leaves out lines at its top (headerRowsToSkipCount)") + ": legend-lite checks the lines of such a file"
                    + " itself, so the load is given the file, not its address";
        }
        return request == null && file.digest() == null ? "which legend-lite does not read itself: the load needs an id of its"
                + " own (request), since nothing else tells one delivery from another" : null;
    }

    /** Whether {@code ingest}'s files are of {@code kind}. */
    private static boolean files(IngestDefinition ingest, String kind) {
        Protocol.PIngestReadMode read = ingest.ingest().readMode();
        return read != null && kind.equals(read.formatType());
    }

    /** How a dataset's delivery is cleaned as it lands, by its preprocessors: whether rows {@code alike} in every column
     *  are one row; the column whose highest value says which of a key's rows is taken, or null; whether such a row is
     *  taken only where that value is higher than its key's kept row has; and the whitespace its texts are read without. */
    private record Cleaning(boolean alike, @Nullable String version, boolean increasing, BatchLanding.Trim trim) {

        /** A view's: its rows are what its function gives. */
        static final Cleaning NONE = new Cleaning(false, null, false, BatchLanding.Trim.NONE);

        /** Whether it takes some of a file's rows and leaves others. */
        boolean ofRows() {
            return alike || version != null;
        }

        boolean any() {
            return ofRows() || trim.leading() || trim.trailing();
        }
    }

    /** Whether {@code d} names a setting that cleans a delivery: any of its preprocessors but the one that says how a
     *  snapshot lands. One that says too little to clean anything is named all the same. */
    static boolean cleaned(Protocol.PIngestDataset d) {
        return d.preprocessors().stream().anyMatch(p -> !(p instanceof Protocol.PIngestOverwriteOnSnapshot));
    }

    private static Cleaning cleaning(Protocol.PIngestDataset d) {
        Protocol.PIngestTakeMaxVersionFieldRecord highest = d.preprocessors().stream()
                .filter(Protocol.PIngestTakeMaxVersionFieldRecord.class::isInstance)
                .map(Protocol.PIngestTakeMaxVersionFieldRecord.class::cast).findFirst().orElse(null);
        return new Cleaning(d.preprocessors().stream().anyMatch(
                Protocol.PIngestFilterOutExactDuplicateRecords.class::isInstance), highest == null ? null
                        : highest.versionField(), highest != null && highest.requireIncreasingVersion(),
                new BatchLanding.Trim(d.preprocessors().stream().anyMatch(
                        Protocol.PIngestTrimLeadingWhitespace.class::isInstance), d.preprocessors().stream().anyMatch(
                                Protocol.PIngestTrimTrailingWhitespace.class::isInstance)));
    }

    /**
     * The plan that lands {@code ingest}'s materialized views on {@code deployment}'s history target as the ingest's next
     * batch (docs/designs/2026-12-24-materialized-views-and-availability.md, step 2): a view is a dataset whose rows the
     * database computes, so its function's statement stands where a file's rows stand, and everything after is a load's.
     * Each view reads every ingest as of a batch: another's last, held as the refresh begins; its own as this batch
     * leaves it, a view after the views it reads. Its record says the function, how its rows are landed and the batches
     * read, and a refresh that would compute every view as its last record says lands nothing. {@code mayBeEmpty}: the views
     * whose function may give no rows, or fewer than their ingest keeps, which is refused of any other.
     */
    public static ExecutionPlan refresh(ModelContext ctx, String deployment, String ingest, Set<String> mayBeEmpty) {
        return refresh(ctx, deployment, ingest, mayBeEmpty, null, DeploymentCommand.AtItsBarrier.REFUSED);
    }

    /** {@link #refresh(ModelContext, String, String, Set)}, its batch, where it lands one, saying {@code attributes} of
     *  itself ({@link BatchDocument}); {@code barrier}: what it does where its ingest's does not hold. */
    static ExecutionPlan refresh(ModelContext ctx, String deployment, String ingest, Set<String> mayBeEmpty,
            Json.@Nullable Obj attributes, DeploymentCommand.AtItsBarrier barrier) {
        try (var planning = com.legend.base.RunScope.plans("a refresh")) {
            return ExecutionPlan.writing(List.of(), refreshing(ctx, deployment, ingest, mayBeEmpty, attributes, barrier)
                    .sequence());
        }
    }

    private static Batch refreshing(ModelContext ctx, String deployment, String ingest, Set<String> mayBeEmpty,
            Json.@Nullable Obj attributes, DeploymentCommand.AtItsBarrier atItsBarrier) {
        ConnectionDefinition connection = DeploymentPlanner.history(ctx, deployment);
        List<String> views = DeploymentPlanner.landed(ctx, deployment).views().stream().filter(d -> d.ingest().equals(ingest))
                .map(DataProducts.Dataset::name).toList();
        if (views.isEmpty()) {
            throw new IllegalArgumentException("the deployment " + deployment + " lands no materialized view of " + ingest
                    + ": a refresh lands an ingest's views, and a load its other datasets");
        }
        if (!views.containsAll(mayBeEmpty)) {
            throw new IllegalArgumentException("a refresh of " + ingest + " lands " + views + ", and was told that "
                    + mayBeEmpty + " may be empty");
        }
        SqlDialect dialect = Databases.dialect(connection.databaseType());
        BatchLanding on = landing(ctx, deployment);
        InNames names = switch (on) {
            case LandingInSteps steps -> null;
            case LandingInOneText text -> {
                if (!text.landsViews()) {
                    throw new NotImplementedException(LakehouseFeature.MATERIALIZED_VIEWS, "the deployment " + deployment
                            + " keeps its history on " + connection.databaseType() + ", where a refresh does not land views yet");
                }
                yield new InNames();
            }
        };
        // the deployment's own tables are read where their history is, whatever live target it has beside it
        Reads reads = new Reads(ctx.onHistoryOf(deployment), deployment, ingest, connection, dialect, names == null
                ? InSteps.places(on) : names);
        IngestDefinition declared = ctx.findIngest(ingest).orElseThrow();
        Map<String, Landing> made = new LinkedHashMap<>();
        Map<String, Set<String>> after = new LinkedHashMap<>();
        for (Protocol.PIngestDataset d : declared.ingest().datasets()) {
            if (views.contains(d.name())) {
                Set<String> read = new LinkedHashSet<>();
                IngestDefinition.View view = new IngestDefinition.View(declared, d);
                readsNoRowsOfItsOwn(ctx, deployment, view);
                made.put(d.name(), reads.landing(view, STAGED + (made.size() + 1), mayBeEmpty.contains(d.name()), read));
                // one that this refresh lands moves what another team works out over it
                read.addAll(DataProducts.throughOthers(ctx, deployment, view));
                after.put(d.name(), read);
            }
        }
        declared.checkKept(ctx::isView, reads.changes);
        // each view after the views of this refresh that it reads
        List<Landing> ordered = new ArrayList<>();
        List<Integer> follows = new ArrayList<>();
        Set<String> placed = new LinkedHashSet<>();
        Predicate<String> next = name -> !placed.contains(name) && placed.containsAll(Objects.requireNonNull(
                after.get(name)));
        BiConsumer<String, Landing> place = (name, view) -> {
            placed.add(name);
            // one that reads another team follows every view before it: what that team has deployed since may stand on one, and
            // what two views read of other teams is held to one state
            follows.add(view.others().isEmpty() ? Objects.requireNonNull(after.get(name)).stream().map(made::get).mapToInt(l ->
                    ordered.indexOf(l) + 1).max().orElse(0) : ordered.size());
            ordered.add(view);
        };
        while (placed.size() < made.size()) {
            int before = placed.size();
            // one that reads another team waits for every view that does not: what that team has deployed since may stand on one
            made.forEach((name, view) -> {
                if (view.others().isEmpty() && next.test(name)) {
                    place.accept(name, view);
                }
            });
            if (placed.size() == before) {
                made.entrySet().stream().filter(e -> next.test(e.getKey())).findFirst().ifPresent(e -> place.accept(e.getKey(), e
                        .getValue()));
            }
            if (placed.size() == before) {
                throw new IllegalStateException("the views of " + ingest + " read each other in a loop, which is refused"
                        + " before they are landed: " + after);
            }
        }
        ExecutionPlan.Target target = Targets.landing(new ExecutionPlan.Database.Declared(ConnectionPlans.ofHistory(ctx,
                deployment), null), dialect);
        boolean ignored = atItsBarrier == DeploymentCommand.AtItsBarrier.IGNORES;
        if (ignored && declared.ingest().barrier() == null) {
            throw new IllegalArgumentException("a refresh of " + ingest + " was told to ignore its barrier,"
                    + " and it has none");
        }
        Map<String, IngestBarrier.Feed> feeds = new LinkedHashMap<>();
        reads.held.forEach((i, h) -> feeds.put(i, new IngestBarrier.Feed(h.ingest(), h.metadata(), reads.places.batch(
                h.ingest()))));
        // one that a run goes on to waits too while a view it reads, of another ingest that may itself wait, has not landed
        List<IngestBarrier.First> first = new ArrayList<>();
        if (atItsBarrier == DeploymentCommand.AtItsBarrier.WAITS) {
            AutoTrigger.Reads read = AutoTrigger.Reads.of(ctx, deployment);
            Set<String> mayWait = read.mayWait(ctx);
            for (DataProducts.Dataset v : read.views().getOrDefault(ingest, Set.of())) {
                if (!v.ingest().equals(ingest) && mayWait.contains(v.ingest())) {
                    IngestDefinition of = ctx.findIngest(v.ingest()).orElseThrow();
                    first.add(new IngestBarrier.First(v.ingest() + "." + v.name(), tableOf(of, of.dataset(v.name())
                            .orElseThrow(), on, connection), Objects.requireNonNull(feeds.get(v.ingest()))));
                }
            }
        }
        IngestBarrier barrier = null;
        if (!ignored && (declared.ingest().barrier() != null || !first.isEmpty())) {
            barrier = IngestBarrier.of(ctx, deployment, declared, atItsBarrier, List.copyOf(feeds.values()), first,
                    Batch.metadata(ordered.getFirst()), ordered.stream().map(Landing::name).toList());
        }
        Asked.Refresh refresh = new Asked.Refresh(deployment, ingest, ordered, follows, BatchDocument.of(ctx, ingest, attributes,
                "a refresh"), barrier, ignored, List.copyOf(reads.held.values()), List.copyOf(reads.read.values()), others(ctx,
                        deployment, ordered), ordered.stream().filter(l -> !l.others().isEmpty()).count() < 2 ? Map.of()
                                : AccessPointPlanner.over(ctx, deployment, ingest));
        return switch (on) {
            case LandingInSteps steps -> new InSteps(refresh, steps, dialect, target);
            case LandingInOneText text -> new InOneText(refresh, text, dialect, target, names);
        };
    }

    /** What a load of {@code ingest}'s files and a refresh of its views, those that {@code deployment} lands, do with the rows of
     *  each table that they need: told from the statements they are planned with. No file is there to be loaded: which it is, and
     *  the day it is of, change none of that. */
    static List<AccountRights.Used> uses(ModelContext ctx, String deployment, String ingest) {
        DeploymentPlanner.Landed landed = DeploymentPlanner.landed(ctx, deployment);
        IngestDefinition declared = ctx.findIngest(ingest).orElseThrow();
        BatchLanding on = landing(ctx, deployment);
        SqlDialect dialect = Databases.dialect(DeploymentPlanner.history(ctx, deployment).databaseType());
        List<Batch> batches = new ArrayList<>();
        Map<String, List<DatasetFile>> files = new LinkedHashMap<>();
        Map<String, Object> days = new LinkedHashMap<>();
        for (Protocol.PIngestDataset d : declared.ingest().datasets()) {
            if (landed.datasets().contains(new DataProducts.Dataset(ingest, d.name()))) {
                // of some bytes: one of none is not read
                files.put(d.name(), List.of(new DatasetFile.Handed(new DataRef(DataRef.Namespace.HOST, d.name(), "0".repeat(64), 1,
                        DataRef.Csv.DEFAULT))));
                if (declared.keepsBusinessDates(d) && declared.businessDates(d).ofTheBatch()) {
                    days.put(declared.businessDates(d).from(), "2000-01-01");
                }
            }
        }
        if (!files.isEmpty()) {
            batches.add(loading(ctx, deployment, new DeploymentCommand.Load(ingest, files, Map.of(), Set.of(), null, null), () -> days.isEmpty() ? null
                    : new BatchDocument(Json.toCompact(days))));
        }
        if (landed.views().stream().anyMatch(v -> v.ingest().equals(ingest))) {
            batches.add(refreshing(ctx, deployment, ingest, Set.of(), null, DeploymentCommand.AtItsBarrier.REFUSED));
            if (declared.autoTriggers()) {
                batches.add(refreshing(ctx, deployment, ingest, Set.of(), null, DeploymentCommand.AtItsBarrier.WAITS));
            }
        }
        Map<String, BatchLanding.Needed> needs = new LinkedHashMap<>();
        Map<BatchLanding.Needed, Set<AccountRights.Use>> uses = new LinkedHashMap<>();
        for (Batch batch : batches) {
            batch.sequence();
            for (BatchLanding.Needed needed : batch.needs(on)) {
                SqlDdl.CreateTable t = needed.what().table();
                String place = place(on, dialect, new TableUses.Named(t.schema(), t.table(), t.quoting()));
                uses.computeIfAbsent(needs.computeIfAbsent(place, p -> needed), n -> new LinkedHashSet<>());
            }
            batch.uses.all().forEach((table, its) -> {
                BatchLanding.Needed needed = needs.get(place(on, dialect, table));
                if (needed != null) {
                    Objects.requireNonNull(uses.get(needed)).addAll(its);
                } else if (table.schema() != null || !table.table().startsWith("__")) {
                    // neither one that a deploy makes nor one of the session's own
                    throw new IllegalStateException("a batch of " + ingest + " names the table " + table.table()
                            + " and does not ask for it");
                }
            });
        }
        return uses.entrySet().stream().map(e -> new AccountRights.Used(e.getKey().what(), e.getValue(), said(on, ingest, e.getKey(),
                e.getValue().contains(AccountRights.Use.ADDS)))).toList();
    }

    /** What {@code needed} is to whoever lands {@code ingest}: {@code landed}, a table that they add rows to. */
    private static String said(BatchLanding on, String ingest, BatchLanding.Needed needed, boolean landed) {
        String table = needed.what().table().table();
        boolean its = needed.ingest().equals(ingest);
        String whose = its ? "its" : needed.ingest() + "'s";
        Own own = Own.of(on, needed.ingest());
        return needed.what() instanceof BatchLanding.Deployed.Rows ? landed ? "what it lands" : "what its views read" + (its ? ""
                : " of " + needed.ingest())
                : table.equals(own.records()) ? "the record of " + whose + " batches"
                : table.equals(own.said()) ? "the days that " + whose + " batches said something for"
                : "the number of " + whose + " last batch";
    }

    /** Where {@code table} is, the same for every way that a statement names it. */
    private static String place(BatchLanding on, SqlDialect dialect, TableUses.Named table) {
        return (table.schema() == null ? dialect.storedName(Objects.requireNonNull(on.defaultSchema()), false)
                : dialect.storedName(table.schema(), table.quoting().schema())) + "." + dialect.storedName(table.table(),
                        table.quoting().table());
    }

    /** What is asked before a refresh of {@code views} works anything out: whether what they read of other teams is there and may be
     *  read, says its state, and stands on nothing that stands on them. */
    private static List<SqlSelect> others(ModelContext ctx, String deployment, List<Landing> views) {
        Set<OthersRead> read = views.stream().flatMap(l -> l.others().stream()).collect(Collectors.toCollection(LinkedHashSet::new));
        if (read.isEmpty()) {
            return List.of();
        }
        Map<OthersRead, List<String>> readers = AccessPointPlanner.others(ctx, deployment);
        return Stream.concat(views.stream().flatMap(l -> OthersRead.tried(((Source.View) l.from()).rows()).stream()).collect(Collectors.toCollection(LinkedHashSet::new)).stream(), read
                .stream().flatMap(o -> Stream.concat(Stream.of(o.asked()), readers.getOrDefault(o, List.of()).stream().map(
                        o::closes)))).toList();
    }

    /** Refuses {@code view} where its rows would be computed from rows of its own, on any target ({@link
     *  DataProducts#loop}). */
    static void readsNoRowsOfItsOwn(ModelContext ctx, String deployment, IngestDefinition.View view) {
        String loop = DataProducts.loop(ctx, deployment, view);
        if (loop != null) {
            throw new IllegalArgumentException(loop);
        }
    }

    /** {@code rows}, a view's statement, held to what rows computed once and kept can be, on any target: whatever its
     *  function is written with, it asks the database for no clock, no reader and no value drawn afresh, since
     *  {@code again} (what the target would then do) would give other rows. */
    static void keptAgain(String where, SqlQuery rows, String again) {
        asksNothingElse(rows, asks -> asks.refusal(where, again));
    }

    /** {@code rows} asks the database for no clock, no reader and no value drawn afresh; refused as {@code refusal} words
     *  what it asks. */
    static void asksNothingElse(SqlQuery rows, java.util.function.Function<LandedViews.Afresh, String> refusal) {
        LandedViews.Afresh asks = asks(rows);
        if (asks != null) {
            throw new IllegalArgumentException(refusal.apply(asks));
        }
    }

    /** The first thing that {@code rows} asks the database for afresh, or null. */
    static LandedViews.@Nullable Afresh asks(SqlQuery rows) {
        LandedViews.@Nullable Afresh[] first = new LandedViews.Afresh[1];
        new com.legend.sql.SqlRewriter() {
            @Override
            protected SqlExpr expr(SqlExpr e) {
                if (first[0] == null && e instanceof SqlExpr.Call call) {
                    SqlFn fn = call.fn();
                    first[0] = fn == SqlFn.TODAY ? LandedViews.Afresh.DATE
                            : fn == SqlFn.NOW || fn == SqlFn.CLOCK ? LandedViews.Afresh.TIME
                            : fn == SqlFn.CURRENT_USER_FN ? LandedViews.Afresh.READER
                            : fn.drawsAfresh() ? LandedViews.Afresh.DRAW : null;
                }
                return e;
            }
        }.rewrite(rows);
        return first[0];
    }

    /** The first thing that what {@code others} stand for asks the database for afresh, as they are deployed, and what they
     *  read of other teams in turn; with the access point that asks it. Null where none does. */
    private static Map.@Nullable Entry<String, LandedViews.Afresh> asks(ModelContext ctx, List<OthersRead> others,
            Set<String> entered) {
        for (OthersRead other : others) {
            if (!entered.add(other.accessPoint())) {
                continue;
            }
            AccessPointPlanner.Asks its = AccessPointPlanner.asks(ctx, other.accessPoint(), other.deployment());
            if (its.afresh() != null) {
                return Map.entry(other.accessPoint(), its.afresh());
            }
            Map.Entry<String, LandedViews.Afresh> further = asks(ctx, its.reads(), entered);
            if (further != null) {
                return further;
            }
        }
        return null;
    }

    /** What asks whether what {@code deployment}'s views read of other teams is there and may be read ({@link OthersRead#tried}). */
    static List<SqlSelect> readsOfOthers(ModelContext ctx, String deployment) {
        List<SqlSelect> all = new ArrayList<>();
        ConnectionDefinition connection = DeploymentPlanner.history(ctx, deployment);
        for (DataProducts.Dataset landed : DeploymentPlanner.landed(ctx, deployment).views()) {
            IngestDefinition.View view = ctx.findIngestView(landed.ingest(), landed.name()).orElseThrow();
            if (!DataProducts.whole(ctx, deployment, view).products().isEmpty()) {
                all.addAll(OthersRead.tried(new Reads(ctx.onHistoryOf(deployment), deployment, landed.ingest(), connection, Databases
                        .dialect(connection.databaseType())).answer(view, table -> { }).rows()));
            }
        }
        return all;
    }

    /** The refusal of what {@code view} asks of its database afresh, itself or in what it reads of another team, as a deploy of
     *  {@code deployment} lands it ({@link LandedViews.Asked}): told from the statement it is landed by, planned as a deploy plans it. Null too where nothing tells it, which is the
     *  deploy's to say: the deployment's history target keeps no history, or the view has no such statement. */
    public static @Nullable String viewAsks(ModelContext ctx, String deployment, IngestDefinition.View view) {
        try (var planning = com.legend.base.RunScope.plans("what a view asks of its database")) {
            Lands on = ctx.derived(KnownLands.class, c -> new KnownLands()).of.computeIfAbsent(deployment, d -> {
                ModelContext its = ctx.onHistoryOf(d);
                return new Lands(DeploymentPlanner.history(its, d), its);
            });
            Reads reads = new Reads(on.model(), deployment, view.ingest().qualifiedName(), on.connection(),
                    Databases.dialect(on.connection().databaseType()));
            return reads.afresh(view, reads.answer(view, table -> { }));
        } catch (LegendCompileException | NotImplementedException | IllegalArgumentException | IllegalStateException refused) {
            return null;
        }
    }

    /** Where a deployment keeps the history of what it lands, and the model as it is read there. */
    private record Lands(ConnectionDefinition connection, ModelContext model) {
    }

    /** That of each deployment asked of so far. */
    private static final class KnownLands {
        private final Map<String, Lands> of = new java.util.concurrent.ConcurrentHashMap<>();
    }

    /** Why a query on {@code deployment} does not find the materialized view {@code view} where it runs, or null where
     *  it is landed there: by a refresh on a history target; on a live one by a host's loads or by the server's own
     *  plan, which land what the view's plans do not refuse. */
    static @Nullable String viewsUnread(ModelContext ctx, String deployment, DataProducts.Dataset view) {
        Protocol.PDeployment d = ctx.findDeployment(deployment).orElseThrow().deployment();
        if (d.live() != null) {
            String unlanded = DeploymentPlanner.unlandedView(ctx, deployment, view);
            return unlanded == null ? null : "its live target cannot land (" + unlanded + ")";
        }
        IngestDefinition ingest = ctx.findIngest(view.ingest()).orElseThrow();
        List<String> unmade = DataProducts.whole(ctx, deployment, new IngestDefinition.View(ingest, ingest.dataset(view.name())
                .orElseThrow())).unlanded();
        if (!unmade.isEmpty()) {
            return "reads " + String.join(" and ", unmade);
        }
        ConnectionDefinition.DatabaseType type = ctx.findConnection(Objects.requireNonNull(d.history()).connection())
                .orElseThrow().databaseType();
        return switch (landingOn(type)) {
            case LandingInSteps steps -> null;
            case LandingInOneText text -> text.landsViews() ? null : "a refresh does not land on " + type + " yet";
        };
    }

    /** Where the statements of a batch that {@code on} lands find what is held. */
    private static Places places(BatchLanding on) {
        return switch (on) {
            case LandingInSteps steps -> InSteps.places(on);
            case LandingInOneText text -> new InNames();
        };
    }

    /** What a refresh's views read, gathered as each view's statement is planned: the other ingests, and the tables that
     *  are not the views' own. */
    private static final class Reads {

        private final ModelContext ctx;
        private final String deployment;
        private final String ingest;
        private final ConnectionDefinition connection;
        private final ConnectionDefinition.DatabaseType type;
        private final SqlDialect dialect;
        private final Places places;
        private final BatchLanding on;
        final Map<String, Held> held = new LinkedHashMap<>();
        final Map<String, Kept> read = new LinkedHashMap<>();
        /** The columns kept to the nanosecond ({@link FinestTimes}), by the table they are of as a statement names it. */
        private final Map<String, Set<String>> finest = new HashMap<>();
        /** The views whose functions read the batches they have not read yet. */
        final Set<String> changes = new LinkedHashSet<>();

        Reads(ModelContext ctx, String deployment, String ingest, ConnectionDefinition connection, SqlDialect dialect,
                Places places) {
            this.places = places;
            this.ctx = ctx;
            this.deployment = deployment;
            this.ingest = ingest;
            this.connection = connection;
            this.type = connection.databaseType();
            this.dialect = dialect;
            this.on = HistoryPlanner.landing(ctx, deployment);
        }

        private static void refuse(@Nullable String why) {
            if (why != null) {
                throw new IllegalArgumentException(why);
            }
        }

        Reads(ModelContext ctx, String deployment, String ingest, ConnectionDefinition connection, SqlDialect dialect) {
            this(ctx, deployment, ingest, connection, dialect, places(HistoryPlanner.landing(ctx, deployment)));
        }

        /** What a view's function answers where a batch lands it: its statement, the plan's answer, whether it reads the
         *  batches it has not read yet (it then gives a delta, as a Delta file does), the ingests it reads, and what it does
         *  of other teams' products. */
        private record Answer(SqlQuery rows, ExecutionPlan.TdsResult answered, boolean incremental, Set<String> ingests,
                List<OthersRead> others) {
        }

        /** {@code view}'s function on the tables it reads, each as of the batch held for its ingest and each told to {@code
         *  reading}. */
        Answer answer(IngestDefinition.View view, java.util.function.Consumer<TypedTableReference> reading) {
            Protocol.PIngestDataset d = view.dataset();
            TypedQuery query = Compiler.queryResolved(ctx, view.function());
            refuse(LandedViews.besides(view, query.body()));
            Set<String> ingests = new LinkedHashSet<>();
            Map<String, OthersRead> others = new LinkedHashMap<>();
            boolean[] incremental = new boolean[1];
            SqlDdl.CreateTable recorded = Batch.metadata(on.keeping(Ddl.createTable(IngestDefinition.table(d.name(), List.of(),
                    d.primaryKey(), view.ingest().milestoned(d), false), view.ingest().ingest().datasetGroup()), Set.of()),
                    Own.of(on, view.ingest().qualifiedName()));
            String name = tableOf(view.ingest(), d, on, connection);
            PlanMaker.Read planned = PlanMaker.read(query, deployment, Set.of(), false, function -> {
                incremental[0] = ViewReads.incremental(function.getFirst());
                refuse(LandedViews.unlandedAs(view, incremental[0]));
                TypedSpec asOf = ViewReads.landed(ctx, view, function.getFirst(), of -> {
                    ingests.add(of);
                    return places.batch(of.equals(view.ingest().qualifiedName()) ? null : of);
                }, of -> places.lastRead(recorded, name, of));
                asOf.eachNode(n -> {
                    if (n instanceof TypedTableReference table) {
                        reading.accept(table);
                    } else if (n instanceof TypedDeployedRead product) {
                        OthersRead its = OthersRead.of(product);
                        others.putIfAbsent(its.accessPoint(), its);
                    }
                });
                return List.of(asOf);
            });
            SqlQuery rows = planned.statement();
            if (rows == null || !(planned.plan().root() instanceof ExecutionPlan.TdsResult answered)) {
                throw new NotImplementedException(LakehouseFeature.MATERIALIZED_VIEWS, "the view " + view.name() + "'s function is"
                        + " not read by one statement on " + type + ", so a refresh does not land it so far");
            }
            return new Answer(rows, answered, incremental[0], ingests, List.copyOf(others.values()));
        }

        /** The refusal of what {@code view}'s rows ask the database for afresh, or what stands behind them of other teams'
         *  products does; null where nothing does. */
        @Nullable String afresh(IngestDefinition.View view, Answer answer) {
            LandedViews.Afresh own = asks(answer.rows());
            if (own != null) {
                return own.refusal("the view " + view.name(), LandedViews.AGAIN);
            }
            Map.Entry<String, LandedViews.Afresh> behind = asks(ctx, answer.others(), new LinkedHashSet<>());
            return behind == null ? null : behind.getValue().refusal("the view " + view.name() + " reads " + behind.getKey()
                    + " of another team, and that access point", LandedViews.AGAIN);
        }

        /** {@code view} as a batch lands it, staged in {@code staged}: its function's statement, each dataset read as of
         *  the batch held for its ingest, and its table, of the columns that statement answers. {@code after}: the views
         *  of its own ingest it reads. */
        Landing landing(IngestDefinition.View view, String staged, boolean mayBeEmpty, Set<String> after) {
            Protocol.PIngestDataset d = view.dataset();
            String mode = view.ingest().writeModeOf(d);
            boolean milestoned = view.ingest().milestoned(d);
            IngestDefinition.BusinessDates holds = view.ingest().keepsBusinessDates(d) ? view.ingest().businessDatesOfAView(d)
                    : null;
            Answer answer = answer(view, table -> reading(view, table, after));
            SqlQuery rows = answer.rows();
            List<ExecutionPlan.Column> columns = answer.answered().columns();
            if (answer.incremental()) {
                changes.add(d.name());
            }
            refuse(afresh(view, answer));
            SqlDdl.CreateTable table = table(view, columns, rows, milestoned);
            Change change;
            // its key and its write mode, which its table was made with, then what a refresh alone reads
            List<Object> landed = new ArrayList<>(List.of(d.primaryKey(), mode, d.ingestPartitionColumns()));
            if (!answer.incremental()) {
                // its function gives every row it holds: of every day, where its rows say theirs
                Change.Milestoned snapshot = Change.Milestoned.snapshot(view.ingest(), d, mayBeEmpty, holds == null ? null
                        : new Dated(holds, null, Timeline.Says.EVERYTHING));
                landed.add(snapshot.overwrite());
                change = snapshot;
            } else {
                refuse(LandedViews.unmarked(view, columns.stream().map(ExecutionPlan.Column::name).toList()));
                Protocol.PIngestDeleteIndicator deletes = LandedViews.marks(view);
                landed.add("incoming");
                landed.add(deletes == null ? List.of() : List.of(deletes.deleteField(), deletes.deleteValues()));
                change = milestoned ? Change.Milestoned.delta(d, deletes, true, holds == null ? null
                        : new Dated(holds, null, Timeline.Says.CHANGES)) : new Change.Append(true);
            }
            if (holds != null) {
                landed.add(Arrays.asList("dated", holds.from(), holds.thru(), holds.joined(), holds.never()));
            }
            return new Landing(table, Own.of(on, view.ingest().qualifiedName()), tableOf(view.ingest(), d, on, connection), staged,
                    new Source.View(rows, Hash.ofUtf8(dialect.renderStatement(rows).sql()).hex(), Json.toCompact(landed),
                            List.copyOf(answer.ingests()), answer.others()), change, d.storageLayoutClusterColumns(), true,
                    Cleaning.NONE, Set.of(), null);
        }

        /** {@code table}, which {@code view}'s function reads: a view of this refresh, read after it has landed; or a
         *  table that is there before it, its ingest's last batch held where it is another's. */
        private void reading(IngestDefinition.View view, TypedTableReference table, Set<String> after) {
            DataProducts.Dataset dataset = Objects.requireNonNull(DataProducts.datasetOf(ctx, table));
            IngestDefinition of = ctx.findIngest(dataset.ingest()).orElseThrow();
            Protocol.PIngestDataset d = of.ingest().datasets().stream().filter(x -> x.name().equals(dataset.name()))
                    .findFirst().orElseThrow();
            boolean own = dataset.ingest().equals(ingest);
            Kept kept;
            if (!ctx.isView(d)) {
                kept = kept(of, d);
            } else if (own) {
                if (dataset.name().equals(view.dataset().name())) {
                    throw new IllegalStateException(view.name() + " reads itself, which is refused before it is landed");
                }
                after.add(dataset.name());
                if (on.keepsFinerTimes()) {
                    finest.put(table.table(), FinestTimes.of(elsewhere(of, d).table()));
                }
                return;
            } else {
                kept = kept(of, d, elsewhere(of, d));
            }
            finest.put(table.table(), FinestTimes.of(kept.table()));
            read.putIfAbsent(kept.name(), kept);
            if (!own) {
                held.putIfAbsent(dataset.ingest(), new Held(dataset.ingest(), places.lock(kept.table(), dataset.ingest()),
                        kept.records()));
            }
        }

        /** {@code d} of {@code of}, no view, as its loads keep it. */
        Kept kept(IngestDefinition of, Protocol.PIngestDataset d) {
            SqlDdl.CreateTable declared = declared(ctx, on, of, d);
            return kept(of, d, declared, HistoryPlanner.laid(declared, change(of, d, false, null),
                    d.storageLayoutClusterColumns()), false);
        }

        /** The view {@code d} of {@code of}, landed as {@code view}, as its refreshes keep it. */
        Kept kept(IngestDefinition of, Protocol.PIngestDataset d, Landing view) {
            return kept(of, d, view.table(), view.laid(), true);
        }

        private Kept kept(IngestDefinition of, Protocol.PIngestDataset d, SqlDdl.CreateTable declared,
                List<BatchLanding.Part> laid, boolean computed) {
            boolean milestoned = of.milestoned(d);
            return new Kept(of.qualifiedName(), Batch.kept(declared, milestoned), tableOf(of, d, on, connection),
                    Batch.metadata(declared, Own.of(on, of.qualifiedName())), laid, milestoned ? openRows(declared) : null,
                    computed);
        }

        /** The view {@code d} of {@code of} as a refresh of its own lands it: its table is its own function's columns. */
        Landing elsewhere(IngestDefinition of, Protocol.PIngestDataset d) {
            return new Reads(ctx, deployment, of.qualifiedName(), connection, dialect, places.blank()).landing(
                    new IngestDefinition.View(of, d), STAGED, true, new LinkedHashSet<>());
        }

        /** {@code view}'s table ({@link HistoryPlanner#viewTable}), as this refresh's database keeps it. */
        private SqlDdl.CreateTable table(IngestDefinition.View view, List<ExecutionPlan.Column> columns, SqlQuery rows,
                boolean milestoned) {
            Protocol.PIngestDataset d = view.dataset();
            IngestDefinition.BusinessDates holds = view.ingest().keepsBusinessDates(d) ? view.ingest().businessDatesOfAView(d)
                    : null;
            return on.keeping(viewTable(view, columns, rows, milestoned, on.longestName(), type.toString()), FinestTimes.of(
                    rows, finest).stream().filter(c -> holds == null || !holds.names(c)).collect(Collectors.toSet()));
        }
    }

    /** The type a table keeps {@code of}'s column of {@code type} in; one no dataset's table has is refused by name. */
    static SqlDdl.ColumnType keptAs(String of, String column, SqlType type) {
        SqlDdl.ColumnType.Kind kind = switch (type) {
            case SqlType.Scalar s -> switch (s) {
                case BOOLEAN -> SqlDdl.ColumnType.Kind.BIT;
                case INTEGER -> SqlDdl.ColumnType.Kind.INTEGER;
                // a whole number is kept as every dataset's Integer is: one past 64 bits, a sum's, is refused by the
                // database as its batch lands
                case BIGINT, HUGEINT -> SqlDdl.ColumnType.Kind.BIGINT;
                case DOUBLE -> SqlDdl.ColumnType.Kind.DOUBLE;
                case VARCHAR -> SqlDdl.ColumnType.Kind.VARCHAR;
                case DATE -> SqlDdl.ColumnType.Kind.DATE;
                case TIMESTAMP -> SqlDdl.ColumnType.Kind.TIMESTAMP;
                case JSON -> SqlDdl.ColumnType.Kind.JSON;
                case TIMESTAMPTZ, TIME, TEMPORAL_TEXT, DECIMAL_TEXT -> null;
            };
            case SqlType.Decimal dec -> null;
            case SqlType.Array a -> null;
            case SqlType.Map m -> null;
            case SqlType.Struct st -> null;
            case SqlType.Tagged t -> null;
        };
        if (type instanceof SqlType.Decimal dec) {
            return new SqlDdl.ColumnType.Scaled("DECIMAL", dec.precision(), dec.scale());
        }
        if (kind == null) {
            throw new NotImplementedException(LakehouseFeature.MATERIALIZED_VIEWS, LandedViews.unkept(of, column, type));
        }
        return new SqlDdl.ColumnType.Plain(kind);
    }

    /** {@code view}'s table: the columns its statement answers, each in the type its plan gives it, those of its key
     *  its key's, then the columns its batch milestoning adds. {@code longest}: the longest name its database,
     *  {@code database} by name, keeps whole, in bytes. */
    static SqlDdl.CreateTable viewTable(IngestDefinition.View view, List<ExecutionPlan.Column> columns, SqlQuery rows,
            boolean milestoned, int longest, String database) {
        Protocol.PIngestDataset d = view.dataset();
        IngestDefinition.BusinessDates holds = view.ingest().keepsBusinessDates(d) ? view.ingest().businessDatesOfAView(d) : null;
        List<String> keyOf = holds == null ? d.primaryKey() : d.primaryKey().stream().filter(k -> !holds.names(k)).toList();
        List<SqlDdl.Column> all = new ArrayList<>();
        Set<String> named = new LinkedHashSet<>();
        for (int i = 0; i < columns.size(); i++) {
            ExecutionPlan.Column c = columns.get(i);
            // a column's name is held as a dataset's written column's is
            String cut = cut(c.name(), longest, database);
            String unkept = cut != null ? cut : LandedViews.taken(view, c.name(), named);
            if (unkept != null) {
                throw new IllegalArgumentException("the view " + view.name() + "'s function gives a column that "
                        + unkept);
            }
            boolean key = keyOf.contains(c.name());
            all.add(new SqlDdl.Column(c.name(), false, c.store() != null ? c.store() : keptAs("the view " + view.name(),
                    c.name(), rows.outputs().get(i).type()), key || c.multiplicity().lower() == 1, key));
        }
        SqlDdl.CreateTable more = Ddl.createTable(IngestDefinition.table(d.name(), List.of(), keyOf, milestoned,
                holds != null), view.ingest().ingest().datasetGroup());
        all.addAll(more.columns());
        return new SqlDdl.CreateTable(more.schema(), more.table(), more.quoting(), all, false);
    }

    /** A dataset's table as the model declares it, lite's {@code beside} it, the name {@link #METADATA} records it by
     *  ({@link #tableOf}), the name of what its rows are staged in, where its rows of this batch come from, what they do to the rows it keeps, the columns
     *  the model has it sorted by, whether its database reads a file {@code straight} into a table it keeps, how a
     *  delivery is cleaned (a view's rows are cleaned by nothing), the columns that a file of it may lack, and how many rows its files were {@code sent} with,
     *  where the sender says it. */
    private record Landing(SqlDdl.CreateTable table, Own beside, String name, String staged, Source from, Change change,
            List<String> order, boolean straight, Cleaning cleaning, Set<String> mayBeMissing, @Nullable Long sentWith,
            @Nullable Integer place) {

        Landing(SqlDdl.CreateTable table, Own beside, String name, String staged, Source from, Change change,
                List<String> order, boolean straight, Cleaning cleaning, Set<String> mayBeMissing, @Nullable Long sentWith) {
            this(table, beside, name, staged, from, change, order, straight, cleaning, mayBeMissing, sentWith, null);
        }

        /** This, of one file, as the one at {@code place} among its dataset's. */
        Landing part(int place) {
            return new Landing(table, beside, name, staged, from, change, order, straight, cleaning, mayBeMissing, null,
                    place);
        }

        /** What it reads of other teams' products. */
        List<OthersRead> others() {
            return from instanceof Source.View view ? view.others() : List.of();
        }

        /** Each file of a delivery, as what one of it alone would be; none of a view's. */
        List<Landing> files() {
            return switch (from) {
                case Source.Files all -> all.each();
                case Source.Delivered one -> List.of(this);
                case Source.View view -> List.of();
            };
        }

        private Source.Delivered one() {
            return (Source.Delivered) from;
        }

        /** How its ingest has its one file read. */
        BatchLanding.Delivered delivered() {
            return one().read();
        }

        /** The one file its rows are in. */
        DatasetFile file() {
            return one().file();
        }

        /** That file's SHA-256, or null where nobody here has read it. */
        @Nullable String sha256() {
            return switch (file()) {
                case DatasetFile.Handed handed -> handed.ref().digest();
                case DatasetFile.AsText text -> text.ref().digest();
                case DatasetFile.Located located -> located.digest();
            };
        }

        /** What writes that file of a statement's text. */
        LandingInOneText.Put put() {
            return Objects.requireNonNull(one().put());
        }

        /** That file, as a batch of one text has it. */
        LandingInOneText.Sent sent() {
            return switch (file()) {
                case DatasetFile.Handed handed -> new LandingInOneText.Sent(gathered(), place, delivered(), brought(), null, false);
                case DatasetFile.AsText text -> new LandingInOneText.Sent(gathered(), place, delivered(), brought(), put().at(), true);
                case DatasetFile.Located located -> new LandingInOneText.Sent(gathered(), place, delivered(), brought(),
                        new HostOperation.Location.Url(located.at().url()), located.sent());
            };
        }

        /** What its row of {@link #METADATA} tells its files from any others by, each a name and the value of it: the
         *  SHA-256 of each that somebody here has read, in their own order, so that the same files in another are the same;
         *  and the checksum of each other, in the order of their addresses. One after another, as one text: a file's own
         *  is in it wherever it was one of several. */
        Map<String, SqlExpr> told() {
            Map<String, SqlExpr> told = new LinkedHashMap<>();
            List<Landing> each = files().stream().sorted(java.util.Comparator.comparing(f -> Objects.requireNonNullElse(
                    f.sha256(), HistoryPlanner.name(f.file())))).toList();
            List<String> known = each.stream().map(Landing::sha256).filter(Objects::nonNull).toList();
            if (!known.isEmpty()) {
                told.put(FILE_DIGEST, Batch.text(String.join(" ", known)));
            }
            each.stream().filter(f -> f.sha256() == null).map(f -> (SqlExpr) f.sent().checksum()).reduce((a, b) -> SqlExpr.Call.of(SqlFn.CONCAT, a, Batch.text(" "), b))
                    .ifPresent(all -> told.put(FILE_CHECKSUM, all));
            return told;
        }

        /** The name of what its rows are in as they came: of one file among several, a table of its own. */
        String arrived() {
            return place == null ? gathered() : staged + "_f" + place;
        }

        /** The name of what its dataset's rows are in as they came: where they are cleaned, a table they are taken from on their
         *  way to {@link #staged}. */
        String gathered() {
            return cleaning.ofRows() ? staged + "_all" : staged;
        }

        /** What it stages, as columns of a table of the session's own that names each as written and has no key: a key
         *  two of a file's rows have is refused by name, not by the table. Of several files, which one each row is of too. */
        List<SqlDdl.Column> waiting() {
            Stream<SqlDdl.Column> all = digest() == null ? brought().stream() : Stream.concat(brought().stream(),
                    Stream.of(Objects.requireNonNull(digest()).column()));
            Stream<SqlDdl.Column> waiting = all.map(c -> new SqlDdl.Column(c.name(), true, c.type(), c.notNull(), false));
            return (from instanceof Source.Files ? Stream.concat(waiting, Stream.of(new SqlDdl.Column(FILE, true,
                    new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.INTEGER), true, false))) : waiting).toList();
        }

        /** The dataset's own columns. */
        List<SqlDdl.Column> own() {
            return table.columns().stream().filter(c -> change instanceof Change.Append
                    || !IngestWords.MILESTONES.contains(c.name()) && (dated() == null || !IngestWords.HOLDS.contains(
                            c.name()))).toList();
        }

        /** How its rows say the dates they hold for; null where they say none. */
        @Nullable Dated dated() {
            return change instanceof Change.Milestoned m ? m.dated() : null;
        }

        /** The day its delivery says its rows are of; null where they say their own. */
        @Nullable String day() {
            Dated dated = dated();
            return dated == null ? null : dated.day();
        }

        /** What tells a row of its file from any other: its key, and the date it starts on where a row says one. */
        List<SqlDdl.Column> once() {
            Dated dated = dated();
            return dated == null || dated.day() != null ? key() : own().stream().filter(c -> c.primaryKey() || c.name().equals(
                    dated.holds().from())).toList();
        }

        /** What it changes among the periods its table keeps. */
        Timeline timeline(@Nullable SqlExpr earliest) {
            return timeline(earliest, Batch.read(Batch.temporary(staged, List.of()), "s"));
        }

        Timeline timeline(@Nullable SqlExpr earliest, SqlSource rows) {
            Change.Milestoned m = (Change.Milestoned) change;
            Dated dated = Objects.requireNonNull(m.dated());
            return new Timeline(Batch.kept(this), name, rows, own(), key(),
                    dated.holds(), dated.day(), m.deletes(), dated.keepsDays() ? Batch.said(this) : null, dated.says(),
                    scope(m), earliest);
        }

        /** What its files bring: its own columns, and last the field that marks a row deleted, where that is none of them.
         *  A row it marks may bring its key alone, and with it its version where the highest of a key's is taken, which
         *  a row that has none cannot be told from: what another lacks is refused as it is added. */
        List<SqlDdl.Column> brought() {
            List<String> once = once().stream().map(SqlDdl.Column::name).toList();
            if (!(change instanceof Change.Milestoned m) || m.deletes() == null) {
                return own().stream().map(c -> new SqlDdl.Column(c.name(), c.declaredQuoted(), c.type(), c.notNull(),
                        once.contains(c.name()))).toList();
            }
            String field = m.deletes().deleteField();
            Stream<SqlDdl.Column> its = own().stream().map(c -> new SqlDdl.Column(c.name(), c.declaredQuoted(), c.type(),
                    once.contains(c.name()) || c.name().equals(cleaning.version()), once.contains(c.name())));
            return (own().stream().anyMatch(c -> c.name().equals(field)) ? its : Stream.concat(its, Stream.of(
                    new SqlDdl.Column(field, true, new SqlDdl.ColumnType.Plain(SqlDdl.ColumnType.Kind.VARCHAR), false,
                            false)))).toList();
        }

        List<SqlDdl.Column> key() {
            return own().stream().filter(SqlDdl.Column::primaryKey).toList();
        }

        /** The columns its file is all there is within. */
        List<SqlDdl.Column> scope(Change.Milestoned m) {
            return own().stream().filter(c -> m.scope().contains(c.name())).toList();
        }

        BatchLanding.@Nullable Digest digest() {
            return change.compares() ? new BatchLanding.Digest(column(IngestWords.LAKE_DIGEST), compared()) : null;
        }

        /** The columns that say whether two rows are alike: all but the dates they hold for, which are compared as dates. */
        private List<SqlDdl.Column> compared() {
            Dated dated = dated();
            return dated == null ? own() : own().stream().filter(c -> !c.name().equals(dated.holds().from()) && !c.name()
                    .equals(dated.holds().thru())).toList();
        }

        /** Its file's rows wait in the session, to be compared with those its table keeps or to be put in order, or since
         *  its database reads none straight into a table it keeps. */
        boolean waits() {
            return change.compares() || !order.isEmpty() || !straight || cleaning.ofRows() || isNothing()
                    || from instanceof Source.Files || place != null || !others().isEmpty();
        }

        /** It is a file of no bytes. */
        boolean isNothing() {
            return from instanceof Source.Delivered d && noByte(d.file());
        }

        /** What its table is kept sorted by: what the model says, a time by its day; or else, where its rows are compared, its
         *  partitions and when each row ended. */
        List<BatchLanding.Part> laid() {
            return HistoryPlanner.laid(table, change, order);
        }

        BatchLanding.OpenRows open() {
            return openRows(table);
        }

        /** How the model has its file read, as one text: within which columns the file is all there is, what marks a row of
         *  it deleted, how each date and time is written, and how the file is laid out, where its format says. Its columns
         *  are its table's: other ones are refused. */
        String read(Change.Milestoned m) {
            if (from instanceof Source.Files all) {
                return all.each().getFirst().read(m);
            }
            List<Object> read = new ArrayList<>(List.of(m.scope()));
            if (m.deletes() != null) {
                read.add(List.of(m.deletes().deleteField(), m.deletes().deleteValues()));
            }
            Dated dated = m.dated();
            if (dated != null) {
                read.add(Arrays.asList("dated", dated.says().name(), dated.holds().from(), dated.holds().thru(),
                        dated.holds().joined(), dated.holds().never()));
            }
            if (cleaning.any()) {
                read.add(Arrays.asList("cleaned", cleaning.alike(), cleaning.version(), cleaning.increasing(),
                        cleaning.trim().leading(), cleaning.trim().trailing()));
            }
            if (!(delivered() instanceof BatchLanding.Delivered.Csv csv)) {
                return Json.toCompact(read);
            }
            csv.dates().forEach((column, its) -> read.add(Arrays.asList(column, its.format() == null ? null : its.words(),
                    its.zone())));
            BatchLanding.Layout layout = csv.layout();
            if (!layout.equals(WrittenLayout.HEADED)) {
                read.add(Arrays.asList(String.valueOf(layout.delimiter()), layout.quote() == null ? null
                        : String.valueOf(layout.quote()), layout.escape() == null ? null : String.valueOf(layout.escape()),
                        layout.header(), layout.named()));
            }
            return Json.toCompact(read);
        }

        /** A column of its table, by its name. */
        SqlDdl.Column column(String name) {
            return table.columns().stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
        }
    }

    /** Which columns the files of a landing have, beside those of their dataset. */
    private static final class FileColumns {

        private FileColumns() {
        }

        /** Every row a file brings has a value of {@code column}. */
        static boolean needed(SqlDdl.Column column) {
            return column.notNull() || column.primaryKey();
        }

        /** The names of the cells of {@code l}'s one file, or null where they are not known. */
        static @Nullable List<String> header(Landing l) {
            return !l.isNothing() && l.from() instanceof Source.Delivered d && d.read() instanceof BatchLanding.Delivered.Csv csv
                    ? csv.header() : null;
        }

        /** The columns that {@code l}'s one file is known to lack. */
        static List<SqlDdl.Column> missing(Landing l) {
            List<String> header = header(l);
            return header == null ? List.of() : l.brought().stream().filter(c -> !header.contains(c.name())).toList();
        }

        /** The columns that {@code l}'s files are known to have, and its dataset has not. */
        static List<String> notRead(Landing l) {
            List<String> brought = l.brought().stream().map(SqlDdl.Column::name).toList();
            return l.files().stream().map(FileColumns::header).filter(Objects::nonNull).flatMap(List::stream).filter(c ->
                    !brought.contains(c)).map(c -> c.isEmpty() ? NO_NAME : c).distinct().toList();
        }

        /** The database finds out which columns {@code l}'s files have, as it reads them. */
        static boolean foundOut(Landing l) {
            return l.files().stream().anyMatch(f -> !f.isNothing() && f.delivered() instanceof BatchLanding.Delivered.Parquet);
        }

        /** The table that says which of {@code l}'s files mark no row deleted, or null where none is asked. */
        static SqlDdl.@Nullable CreateTable unmarked(Landing l) {
            return l.files().stream().filter(f -> !f.isNothing()).map(f -> f.delivered() instanceof BatchLanding.Delivered.Json
                    json && json.deleted() != null && json.deleted().unnamed() != null ? json.deleted().unnamed().table() : null)
                    .filter(Objects::nonNull).findFirst().orElse(null);
        }

        /** The tables of the session's own that the database tells either in. */
        static List<SqlDdl.CreateTable> told(Landing l) {
            return Stream.of(foundOut(l) ? unread(l.staged()) : null, unmarked(l)).filter(Objects::nonNull).toList();
        }
    }

    /** What {@code table}, changed as {@code change} says, is kept sorted by: the columns of {@code order}, where the
     *  model names any, a time by its day; or else, where its rows are compared, its partitions and when each row ended. */
    private static List<BatchLanding.Part> laid(SqlDdl.CreateTable table, Change change, List<String> order) {
        Function<String, SqlDdl.Column> column = name -> table.columns().stream().filter(c -> c.name().equals(name))
                .findFirst().orElseThrow();
        if (!order.isEmpty()) {
            return order.stream().map(column).map(c -> new BatchLanding.Part(c, WrittenTimes.time(c))).toList();
        }
        if (change instanceof Change.Milestoned m && openRows(table).until() != null) {
            // what has no end lies together whatever its partition: it is what the next batch closes
            return Stream.concat(Stream.of(IngestWords.LAKE_OUT_ID, IngestWords.LAKE_THRU), m.partitions().stream()).map(c ->
                    new BatchLanding.Part(column.apply(c), false)).toList();
        }
        return change instanceof Change.Milestoned m && m.compares() ? Stream.concat(m.partitions().stream(), Stream.of(
                IngestWords.LAKE_OUT_ID)).map(c -> new BatchLanding.Part(column.apply(c), false)).toList() : List.of();
    }

    /** How a milestoned table tells its current rows: by its key, and the column no batch has closed them in. */
    private static BatchLanding.OpenRows openRows(SqlDdl.CreateTable table) {
        // the last column a table that keeps business dates has: a dataset of any other may have one of the name
        SqlDdl.Column last = table.columns().getLast();
        SqlDdl.Column until = last.name().equals(IngestWords.LAKE_THRU) ? last : null;
        return new BatchLanding.OpenRows(table.columns().stream().filter(c -> c.primaryKey()
                && !IngestWords.MILESTONES.contains(c.name()) && (until == null || !IngestWords.HOLDS.contains(c.name())))
                .toList(), table.columns().stream().filter(c -> c.name().equals(IngestWords.LAKE_OUT_ID)).findFirst()
                .orElseThrow(), IngestWords.OPEN_BATCH_ID, until);
    }

    /** Where a landing's rows of a batch come from. */
    private sealed interface Source {

        /** A delivered file: how its ingest has it {@code read}, the file, the {@code format} it is in, and what writes it
         *  where it is sent as a text, or null. */
        record Delivered(BatchLanding.Delivered read, DatasetFile file, DataRef.Format format,
                LandingInOneText.@Nullable Put put) implements Source {
        }

        /** A dataset's files, two or more: each read into a table of its own, then all of them gathered. */
        record Files(List<Landing> each) implements Source {
            public Files {
                each = List.copyOf(each);
            }
        }

        /** A view's function: {@code rows}, the statement that answers its rows, each dataset it reads as it was at the
         *  batch the refresh holds for the dataset's ingest; {@code function}, the SHA-256 of that statement's text;
         *  {@code landed}, how its rows are landed, as one text: its key, its write mode, its partitions and whether a
         *  snapshot overwrites; {@code reads}, the ingests it reads, the view's own among them where it reads it; and
         *  {@code others}, what it reads of other teams' products. */
        record View(SqlQuery rows, String function, String landed, List<String> reads, List<OthersRead> others)
                implements Source {
            public View {
                reads = List.copyOf(reads);
                others = List.copyOf(others);
            }
        }
    }

    /** How a dataset's rows say the dates they hold for, and the {@code day} its delivery says they are of where they say
     *  none. {@code says}: what a file is of its table. */
    private record Dated(IngestDefinition.BusinessDates holds, @Nullable String day, Timeline.Says says) {

        /** Whether the days something was said for are kept beside them. */
        boolean keepsDays() {
            return switch (says) {
                case CHANGES -> holds.thru() == null;
                case DAYS -> true;
                case EVERYTHING -> false;
            };
        }
    }

    /** What a file of {@code ingest} is of its table. */
    private static Timeline.Says says(IngestDefinition ingest) {
        return switch (Objects.requireNonNull(ingest.ingest().readMode()).kind()) {
            case "Snapshot" -> Timeline.Says.DAYS;
            case "TemporalSnapshot" -> Timeline.Says.EVERYTHING;
            default -> Timeline.Says.CHANGES;
        };
    }

    private static @Nullable Dated dated(IngestDefinition ingest, Protocol.PIngestDataset d, @Nullable BatchDocument document) {
        if (!ingest.keepsBusinessDates(d)) {
            return null;
        }
        IngestDefinition.BusinessDates holds = ingest.businessDates(d);
        Timeline.Says says = says(ingest);
        if (!holds.ofTheBatch()) {
            return new Dated(holds, null, says);
        }
        if (document == null) {
            throw new IllegalArgumentException("a load of " + ingest.qualifiedName() + " says no day: the rows of " + d.name()
                    + " are of the " + holds.from() + " of the batch attributes given with it, as {\"" + holds.from()
                    + "\": \"2026-11-05\"}");
        }
        return new Dated(holds, ((Json.Str) ((Json.Obj) Json.parse(document.text())).get(holds.from())).value(), says);
    }

    /** What a batch does to the rows its table keeps. */
    private sealed interface Change {

        /** Whether it compares its rows with those kept, by a digest of each. */
        boolean compares();

        /** Whether what it brings may have no rows: a view's that gives only what is new; and a file's that its load or its
         *  ingest says may be empty. */
        boolean mayBeEmpty();

        /** Whether a file of {@code d} may have no rows. {@code told}: this one may. */
        static boolean mayBeEmpty(IngestDefinition ingest, Protocol.PIngestDataset d, boolean told) {
            Integer keeps = ingest.keepsAtLeast(d);
            return told || keeps != null && keeps == 0;
        }

        /** It adds its own and changes none. */
        record Append(boolean mayBeEmpty) implements Change {
            @Override
            public boolean compares() {
                return false;
            }
        }

        /** It is all there is within its {@code scope}: a snapshot's, each of its partitions it has a row in, or the whole
         *  table where it has none; a delta's, each key it has a row of. The open rows there that it does not hold just as
         *  they are are closed, and what it holds beside the others is added. {@code overwrite}: every open row there is
         *  closed and every one of its own added, none compared. {@code deletes}: what marks a row as one it does not
         *  hold, or null. {@code dated}: how its rows say the dates they hold for, or null where they hold while they are
         *  current. {@code partitions}: the columns its dataset is partitioned by. {@code keeps}: the least share, in
         *  percent, of the open rows there that it leaves open, 0 where nothing says one. */
        record Milestoned(List<String> partitions, List<String> scope, boolean overwrite,
                Protocol.@Nullable PIngestDeleteIndicator deletes, boolean mayBeEmpty, int keeps, @Nullable Dated dated)
                implements Change {
            @Override
            public boolean compares() {
                return !overwrite;
            }

            /** A snapshot of {@code d}, all there is within each of its partitions. {@code told}: this one may leave no row,
             *  or fewer than its ingest keeps, whatever the ingest says of others. */
            static Milestoned snapshot(IngestDefinition ingest, Protocol.PIngestDataset d, boolean told,
                    @Nullable Dated dated) {
                Integer keeps = ingest.keepsAtLeast(d);
                return new Milestoned(d.ingestPartitionColumns(), d.ingestPartitionColumns(), d.preprocessors().stream()
                        .anyMatch(Protocol.PIngestOverwriteOnSnapshot.class::isInstance), null, Change.mayBeEmpty(ingest, d,
                        told), told || keeps == null ? 0 : keeps, dated);
            }

            /** What says only what changed, each row told by the key of {@code d}. */
            static Milestoned delta(Protocol.PIngestDataset d, Protocol.@Nullable PIngestDeleteIndicator deletes,
                    boolean mayBeEmpty, @Nullable Dated dated) {
                return new Milestoned(d.ingestPartitionColumns(), dated == null ? d.primaryKey() : d.primaryKey()
                        .stream().filter(k -> !dated.holds().names(k)).toList(), false, deletes, mayBeEmpty, 0, dated);
            }
        }
    }

    private static Change change(IngestDefinition ingest, Protocol.PIngestDataset d, boolean mayBeEmpty,
            @Nullable Dated dated) {
        if (appended(ingest, d)) {
            return new Change.Append(Change.mayBeEmpty(ingest, d, mayBeEmpty));
        }
        Protocol.PIngestReadMode read = Objects.requireNonNull(ingest.ingest().readMode());
        return snapshot(read) ? Change.Milestoned.snapshot(ingest, d, mayBeEmpty, dated)
                : Change.Milestoned.delta(d, read.deleteIndicator(), Change.mayBeEmpty(ingest, d, mayBeEmpty), dated);
    }

    private static boolean appended(IngestDefinition ingest, Protocol.PIngestDataset d) {
        return "append_only".equals(ingest.writeModeOf(d));
    }

    private static boolean snapshot(Protocol.PIngestReadMode read) {
        return !read.kind().equals("Delta");
    }

    /** Whether lite lands batches on a database of {@code type}. */
    static boolean landsOn(ConnectionDefinition.DatabaseType type) {
        return Databases.implemented().contains(type) && Databases.dialect(type).batchLanding() != null;
    }

    /** The one name of the table {@code d} of {@code ingest} is kept in where {@code on} lands it, which
     *  {@link #METADATA} records it by: after its dataset group's, unless that is the schema a bare name is in anyway;
     *  in lower case, since a database reads a bare name in any. */
    static String tableOf(IngestDefinition ingest, Protocol.PIngestDataset d, BatchLanding on, ConnectionDefinition connection) {
        String group = ingest.ingest().datasetGroup();
        String bare = on.defaultSchema();
        if (bare == null) {
            bare = ConnectionSpecification.defaultSchema(ConnectionPlans.of(connection).specification());
        }
        return (group == null || group.equalsIgnoreCase(bare) ? d.name() : group + "." + d.name()).toLowerCase(Locale.ROOT);
    }

    /** How {@code deployment}'s history target lands a batch, in the tables it says it keeps. */
    static BatchLanding landing(ModelContext ctx, String deployment) {
        return landing(ctx, Objects.requireNonNull(ctx.findDeployment(deployment).orElseThrow().deployment().history()));
    }

    /** How {@code history} lands a batch, in the tables it says it keeps. */
    static BatchLanding landing(ModelContext ctx, Protocol.PDeploymentTarget history) {
        SqlDialect dialect = Databases.dialect(ctx.findConnection(history.connection()).orElseThrow().databaseType());
        Connection.Catalog in = ConnectionPlans.catalog(ctx, history);
        if (in != null) {
            return Objects.requireNonNull(dialect.landingInACatalog()).apply(new NameQuoting.Catalog(in.name(),
                    Objects.requireNonNull(history.catalog()).namespace()));
        }
        return Objects.requireNonNull(history.format() == Protocol.PTableFormat.ICEBERG ? dialect.icebergLanding()
                : dialect.batchLanding());
    }

    /** {@code t}, a read of a dataset's table or of the record of its batches, as what {@code on} lands is named: itself
     *  where the names the model says are those of its connection's own database. */
    static TypedTableReference named(ModelContext ctx, BatchLanding on, TypedTableReference t) {
        NameQuoting.Catalog in = on.catalog();
        if (in == null || t.store().equals(com.legend.builtin.SystemMetamodel.STORE_FQN)) {
            return t;
        }
        String table = t.table();
        String of = t.historyOf();
        if (of != null && !of.equals(table)) {
            String ingest = Objects.requireNonNull(DataProducts.datasetOf(ctx, t.connectedStore(), of)).ingest();
            table = table.substring(0, table.lastIndexOf('.') + 1) + Own.of(on, ingest).records();
        }
        return t.keptIn(in, table);
    }

    /**
     * A QUESTION'S TABLES EACH AS OF THE LAST BATCH OF ITS INGEST, asked ahead of it, where a statement looks its tables up
     * one by one ({@link BatchLanding#asking}): a load that lands meanwhile would show in one of them and not in another. A
     * question of one table is asked nothing first, since a statement reads one table whole. {@code on}: what the question is
     * asked on. A view or a function, which whoever reads it asks nothing first, looks them up in its own text
     * ({@link #inItsText}).
     */
    static final class LastBatches implements java.util.function.UnaryOperator<List<TypedSpec>> {

        private final ModelContext ctx;
        private final java.util.function.Supplier<@Nullable String> on;
        private final boolean ahead;
        private final List<String> before = new ArrayList<>();

        LastBatches(ModelContext ctx, java.util.function.Supplier<@Nullable String> on) {
            this(ctx, on, true);
        }

        private LastBatches(ModelContext ctx, java.util.function.Supplier<@Nullable String> on, boolean ahead) {
            this.ctx = ctx;
            this.on = on;
            this.ahead = ahead;
        }

        /** The same of what {@code deployment} makes of a query, a text that every session reads: each last batch is looked up
         *  where it is read, so a load that lands at that moment can show in one table and not in another. */
        static LastBatches inItsText(ModelContext ctx, String deployment) {
            return new LastBatches(ctx, () -> deployment, false);
        }

        /** The statements that ask them, in the order they are sent; none before a question is read, nor where it needs none. */
        List<String> before() {
            return before;
        }

        @Override
        public List<TypedSpec> apply(List<TypedSpec> question) {
            String asked = on.get();
            Protocol.PDeployment deployment = asked == null ? null : ctx.findDeployment(asked).map(d -> d.deployment()).orElse(
                    null);
            if (deployment == null || deployment.live() != null || deployment.history() == null) {
                return question;
            }
            BatchLanding landing = HistoryPlanner.landing(ctx, deployment.history());
            if (landing.catalog() == null) {
                return question;
            }
            Map<String, TypedTableReference> tables = new LinkedHashMap<>();
            Map<String, TypedTableReference> ingests = new LinkedHashMap<>();
            for (TypedTableReference t : CrossStoreGuard.tables(question)) {
                DataProducts.Dataset of = DataProducts.datasetOf(ctx, t);
                if (of == null || t.incoming() != null) {
                    // refused by name once the question is held to what the deployment keeps
                    return question;
                }
                tables.put(named(ctx, landing, t).table().toLowerCase(Locale.ROOT), t);
                ingests.putIfAbsent(of.ingest(), t);
            }
            if (tables.size() < 2) {
                return question;
            }
            if (!ahead) {
                return question.stream().map(q -> ViewReads.asOf(ctx, q, of -> last(landing, of))).toList();
            }
            List<String> order = viewsFirst(ingests.keySet());
            for (String ingest : order) {
                before.add(landing.asking(before.size() + 1, last(landing, ingest)));
            }
            return question.stream().map(q -> ViewReads.asOf(ctx, q, of -> Batch.select(new SqlSource.Dual(), null, List.of(
                    Batch.value("batch_id", SqlType.Scalar.BIGINT, SqlExpr.Call.of(SqlFn.ASKED_BEFORE, new SqlExpr.IntLit(
                            order.indexOf(of) + 1))))))).toList();
        }

        /** The last batch of {@code ingest}, as its lock says it: its number and its rows land in one commit. */
        private SqlQuery last(BatchLanding landing, String ingest) {
            IngestDefinition of = ctx.findIngest(ingest).orElseThrow();
            SqlDdl.CreateTable beside = landing.keeping(new SqlDdl.CreateTable(of.ingest().datasetGroup(), LOCK,
                    NameQuoting.BARE, List.of(), false, true), Set.of());
            SqlDdl.CreateTable lock = InSteps.places(landing).lock(beside, ingest);
            return Batch.select(Batch.read(lock, "l"), EqSame.ofThePlansOwn(Batch.column("l", "ingest"), Batch.text(ingest)),
                    List.of(Batch.value("batch_id", SqlType.Scalar.BIGINT, Batch.column("l", "batch_id"))));
        }

        /** {@code read}, each ingest whose views are worked out from another's tables before that other: a view then holds
         *  no batch later than the one its source is read as of. */
        private List<String> viewsFirst(Set<String> read) {
            Set<String> sourcesFirst = new LinkedHashSet<>();
            Set<String> begun = new HashSet<>();
            read.forEach(ingest -> sources(ingest, begun, sourcesFirst));
            return sourcesFirst.stream().filter(read::contains).toList().reversed();
        }

        private void sources(String ingest, Set<String> begun, Set<String> sourcesFirst) {
            if (begun.add(ingest)) {
                IngestDefinition of = ctx.findIngest(ingest).orElseThrow();
                of.ingest().datasets().stream().filter(ctx::isView).flatMap(d -> DataProducts.whole(ctx,
                        Objects.requireNonNull(on.get()), new IngestDefinition.View(of, d)).datasets().stream()).forEach(source -> sources(source.ingest(), begun,
                                sourcesFirst));
                sourcesFirst.add(ingest);
            }
        }
    }

    static BatchLanding landingOn(ConnectionDefinition.DatabaseType type) {
        return Objects.requireNonNull(Databases.dialect(type).batchLanding());
    }

    /** Why {@code d} of {@code ingest} cannot be kept on a history target of {@code type} yet, whose batches {@code on} lands;
     *  or null. */
    static @Nullable String unkept(IngestDefinition ingest, Protocol.PIngestDataset d, BatchLanding on,
            ConnectionDefinition.DatabaseType type) {
        Protocol.PIngestReadMode read = ingest.ingest().readMode();
        boolean appended = appended(ingest, d);
        if (appended && read != null && snapshot(read)) {
            return "is appended from snapshots, each the whole set: a snapshot keeps its history in a dataset declared"
                    + " BatchMilestoned (writeMode=BatchMilestoned)";
        }
        if (!appended && !ingest.milestoned(d) || read == null
                || !files(ingest, "CSV") && !files(ingest, "Parquet") && !files(ingest, "JSON")
                || ingest.ingest().schedule() != null || !(d.source() instanceof Protocol.PIngestColumns columns)) {
            return "is not one a history target lands so far: CSV, Parquet or JSON files (Delta<CSV>, Snapshot<Parquet>),"
                    + " appended or milestoned (writeMode=AppendOnly, writeMode=BatchMilestoned), with its columns written out";
        }
        if (ingest.keepsBusinessDates(d)) {
            if (!on.keepsBusinessDates()) {
                return "keeps business dates, which lite does not land on a " + type + " database";
            }
        }
        String none = on.noParquet();
        if (files(ingest, "Parquet") && none != null) {
            return "is delivered as Parquet files, " + none;
        }
        if (files(ingest, "JSON") && !on.readsJson()) {
            return "is delivered as JSON files, which lite does not land on a " + type + " database yet";
        }
        if (Boolean.TRUE.equals(Objects.requireNonNull(read.format()).scanned().replaceInvalidCharacters())) {
            return "says replaceInvalidCharacters=true: a file with bytes that are no UTF-8 text is refused, and none of them"
                    + " is replaced";
        }
        Cleaning cleaning = cleaning(d);
        if (cleaned(d) && !on.cleansADelivery()) {
            return "has its deliveries cleaned (preprocessors=[ ... ]), which lite does not do on a " + type
                    + " database yet";
        }
        if (d.preprocessors().stream().anyMatch(Protocol.PIngestTakeMaxVersionFieldRecord.class::isInstance)) {
            String highest = "says " + IngestWords.TAKE_MAX_VERSION_FIELD_RECORD;
            if (cleaning.version() == null) {
                return highest + " and no versionField: which column says a row's version is not public";
            }
            if (d.primaryKey().isEmpty()) {
                return highest + " and names no key (pk=[ ... ]): the highest version is each key's";
            }
            if (cleaning.increasing() && (appended || snapshot(read))) {
                return highest + " with requireIncreasingVersion=true, which only an incremental dataset takes (Delta<...>,"
                        + " writeMode=BatchMilestoned): " + (appended ? "an appended one keeps every row, and has no one"
                                + " row of a key to be higher than" : "a snapshot is the whole set, each row its key's own");
            }
            if (cleaning.increasing() && ingest.keepsBusinessDates(d)) {
                return highest + " with requireIncreasingVersion=true, and keeps business dates: lite does not compare a"
                        + " version with those kept of a day yet";
            }
        }
        List<String> own = columns.columns().stream().map(com.legend.protocol.TypeExpression.Column::name).toList();
        String field = read.deleteIndicator() == null ? null : read.deleteIndicator().deleteField();
        for (String column : own) {
            if (field != null && !own.contains(field) && column.equalsIgnoreCase(field)) {
                return "has no column '" + field + "', the field its ingest's delete indicator reads, but " + column
                        + ", the same name to a database: write the field as the column is";
            }
        }
        List<String> names = Stream.concat(own.stream(), field == null ? Stream.of() : Stream.of(field)).toList();
        List<String> added = appended ? IngestWords.BATCHES : !ingest.keepsBusinessDates(d) ? IngestWords.MILESTONES
                : Stream.concat(IngestWords.MILESTONES.stream(), IngestWords.HOLDS.stream()).toList();
        for (String name : names) {
            if (added.stream().anyMatch(name::equalsIgnoreCase)) {
                return "declares the column " + name + ", which its history adds";
            }
        }
        if (on instanceof LandingInOneText text) {
            for (String name : names) {
                if (text.namesItsOwn(name)) {
                    return "declares the column " + name + ", which a load's own statements on a " + type
                            + " database would read for a name of theirs";
                }
            }
        }
        return unnamed(ingest, d, on, type, names);
    }

    /** Why {@code d}, a materialized view of {@code ingest}, cannot be kept on a history target of {@code type}, or
     *  null: what {@link #unkept} asks of a dataset's table that a view's declaration answers, and that it names no
     *  setting that cleans a delivery, which a view is not. What its function's columns are asked, a refresh asks when
     *  it is planned ({@link Reads}). */
    static @Nullable String unkeptView(IngestDefinition ingest, Protocol.PIngestDataset d, BatchLanding on,
            ConnectionDefinition.DatabaseType type) {
        if (cleaned(d)) {
            return "has its rows cleaned (preprocessors=[ ... ]), which a refresh does not do yet: a view's rows are what"
                    + " its function gives";
        }
        if (ingest.keepsBusinessDates(d) && !on.keepsBusinessDates()) {
            return "keeps business dates, which lite does not land on a " + type + " database";
        }
        return unnamed(ingest, d, on, type, Stream.of(d.primaryKey(), d.ingestPartitionColumns(),
                d.storageLayoutClusterColumns()).flatMap(List::stream).toList());
    }

    /** Why the table of {@code d}, a dataset or a view, cannot be told from another on a history target of {@code type},
     *  or null: a name the database cuts, {@code columns} among them, a table of lite's own, or a partition its key does
     *  not hold. */
    private static @Nullable String unnamed(IngestDefinition ingest, Protocol.PIngestDataset d, BatchLanding on,
            ConnectionDefinition.DatabaseType type, List<String> columns) {
        Own own = Own.of(on, ingest.qualifiedName());
        for (String name : Stream.concat(Stream.of(Objects.requireNonNullElse(ingest.ingest().datasetGroup(), ""),
                d.name(), own.lock()), columns.stream()).toList()) {
            String cut = cut(name, type);
            if (cut != null) {
                return cut;
            }
        }
        if (Stream.of(own.lock(), own.records(), own.said()).anyMatch(d.name()::equalsIgnoreCase)) {
            return "is named as a table of lite's own on a history target";
        }
        return IngestPlanner.unlanded(ingest, d, d.primaryKey());
    }

    /** Why {@code name} is not one a database of {@code type} keeps whole, or null. */
    private static @Nullable String cut(String name, ConnectionDefinition.DatabaseType type) {
        return cut(name, landingOn(type).longestName(), type.toString());
    }

    private static @Nullable String cut(String name, int longest, String database) {
        return name.getBytes(StandardCharsets.UTF_8).length <= longest ? null : "has the name " + name + ", of which a "
                + database + " database keeps the first " + longest + " bytes: two such names could be one there";
    }

    /** What lite's own tables beside an ingest's are called: what its batches take their turns at, the record of them, and
     *  the days something was said for. */
    private record Own(String lock, String records, String said) {

        /** Those beside {@code ingest}'s tables where {@code on} lands them: one of each for all the ingests of a schema, but
         *  for a table a change of whose rows is a change of the whole table, which each has to itself. */
        static Own of(BatchLanding on, String ingest) {
            String its = its(ingest);
            if (on.catalog() != null) {
                // as its tables' own are, which are found there in lower case alone
                String lower = its.toLowerCase(Locale.ROOT);
                return new Own(LOCK + lower, METADATA + lower, Timeline.SAID + lower);
            }
            return switch (on) {
                case LandingInOneText text -> new Own(LOCK + its, METADATA, Timeline.SAID);
                case LandingInSteps steps -> new Own(LOCK, METADATA, Timeline.SAID);
            };
        }

        /** What tells a table that {@code ingest} has to itself from another's. */
        static String its(String ingest) {
            return "_" + ingest.replace("::", "__");
        }
    }

    /** What a batch is asked to land of an ingest: a delivery's files, or its views. */
    private sealed interface Asked {

        String deployment();

        String ingest();

        List<Landing> landings();

        /** What the batch says of itself, or null. */
        @Nullable BatchDocument document();

        /** A delivery: the clocks its files are written by, the request they come with, the caller's own or not, and whether
         *  its ingest {@code documents} its batches: the request again is then held to the document it landed with. {@code
         *  byRow}: a refusal of a row says which it is. */
        record Delivery(String deployment, String ingest, List<Landing> landings, @Nullable BatchDocument document,
                List<String> zones, String request, boolean callersId, boolean documents, boolean byRow) implements Asked {
        }

        /** A refresh of the ingest's views, each after the views it reads: {@code after}, how many of the first {@code
         *  landings} it is to follow. {@code held}: the other ingests they read,
         *  each one's last batch held for the whole refresh. {@code barrier}: what is asked before any lands, or null where
         *  the ingest has none or the refresh {@code ignoresItsBarrier}. {@code read}: the tables they read beside the views';
         *  {@code others}: what is asked first of what they read of other teams. {@code shared}: the views each access point of
         *  this team stands on, where another team that a view reads may stand on it. */
        record Refresh(String deployment, String ingest, List<Landing> landings, List<Integer> after, @Nullable BatchDocument document,
                @Nullable IngestBarrier barrier, boolean ignoresItsBarrier, List<Held> held, List<Kept> read, List<SqlSelect> others,
                Map<String, Set<String>> shared) implements Asked {
        }
    }

    /** Another ingest a refresh reads: the table whose row says its last batch, and the record of its batches, which
     *  says the time of each batch a view reads the incoming rows of. */
    private record Held(String ingest, SqlDdl.CreateTable lock, SqlDdl.CreateTable metadata) {
    }

    /** A table of {@code ingest}'s, as its history target keeps it; {@code name}, what {@code records}, its ingest's record,
     *  calls it; {@code laid}: what it is kept sorted by; {@code open}: how its current rows are told, or null; {@code
     *  computed}: whether it is a view's. */
    record Kept(String ingest, SqlDdl.CreateTable table, String name, SqlDdl.CreateTable records, List<BatchLanding.Part> laid,
            BatchLanding.@Nullable OpenRows open, boolean computed) {
        Kept {
            laid = List.copyOf(laid);
        }

        BatchLanding.Deployed.Rows deployed() {
            List<String> all = table.columns().stream().map(SqlDdl.Column::name).toList();
            int added = open == null ? IngestWords.BATCHES.size() : IngestWords.MILESTONES.size() + (all.getLast().equals(
                    IngestWords.LAKE_OUT_ID) ? 0 : IngestWords.HOLDS.size());
            List<String> declared = all.subList(0, all.size() - added);
            return new BatchLanding.Deployed.Rows(table, laid, open, computed, Stream.concat(IngestWords.MILESTONES.stream(),
                    IngestWords.HOLDS.stream()).filter(its -> declared.stream().noneMatch(its::equalsIgnoreCase)).toList());
        }
    }

    /** How a refresh's statements read the batches it holds for all it does, as its database's batch keeps them. */
    private abstract static class Places {

        /** The statement that answers the batch a view's function reads the ingest {@code of} as of: its last, held
         *  as the refresh begins; this batch where {@code of} is null, the ingest's own. */
        abstract SqlSelect batch(@Nullable String of);

        /** The statement that answers the batch of the ingest {@code of} that the view recorded as {@code view} in
         *  {@code metadata} last read ({@link Batch#lastRead}). */
        abstract SqlSelect lastRead(SqlDdl.CreateTable metadata, String view, String of);

        /** The table that says the last batch of {@code ingest}, which makes {@code beside}. */
        abstract SqlDdl.CreateTable lock(SqlDdl.CreateTable beside, String ingest);

        /** Places of this kind that hold nothing yet. */
        abstract Places blank();
    }

    /** {@link Places} as names of a batch's one text, each read once as its turn begins: every statement after reads
     *  the same batch, whatever lands meanwhile. */
    private static final class InNames extends Places {

        private final Map<String, SqlExpr.PlanParam> held = new LinkedHashMap<>();
        final List<LandingInOneText.Act.Held> read = new ArrayList<>();

        /** The name the last batch of {@code of}, another ingest, is held by. */
        SqlExpr.PlanParam held(String of) {
            SqlExpr.PlanParam as = held.get(of);
            if (as == null) {
                as = named("h" + (held.size() + 1));
                held.put(of, as);
            }
            return as;
        }

        @Override
        SqlSelect batch(@Nullable String of) {
            return said(of == null ? LandingInOneText.NUMBER : held(of));
        }

        @Override
        SqlSelect lastRead(SqlDdl.CreateTable metadata, String view, String of) {
            SqlExpr.PlanParam as = named("r" + (read.size() + 1));
            read.add(new LandingInOneText.Act.Held(as, Batch.lastRead(metadata, view, of)));
            return said(as);
        }

        @Override
        SqlDdl.CreateTable lock(SqlDdl.CreateTable beside, String ingest) {
            return Batch.own(beside, LOCK + Own.its(ingest), List.of(Batch.LAST));
        }

        @Override
        Places blank() {
            return new InNames();
        }

        static SqlExpr.PlanParam named(String name) {
            return new SqlExpr.PlanParam(name, SqlExpr.PlanParam.ValueType.OTHER, true, new TypeFact.Typed(
                    SqlType.Scalar.BIGINT, true), null);
        }

        private static SqlSelect said(SqlExpr number) {
            return Batch.select(new SqlSource.Dual(), null, List.of(Batch.value("batch_id", SqlType.Scalar.BIGINT, number)));
        }
    }

    /** One batch: the trees of what it asks, changes and answers, however its database takes them. */
    abstract static class Batch {

        final String ingest;
        final List<Landing> landings;
        final Asked asked;
        final SqlDialect dialect;
        final ExecutionPlan.Target target;
        final SqlDdl.CreateTable lock;
        final SqlDdl.CreateTable metadata;
        /** What is sent once it has landed, each by itself. */
        final List<ExecutionPlan.Sequence.Joining> after = new ArrayList<>();
        /** What its steps do with each table they name, once they are written. */
        final TableUses uses = new TableUses();

        Batch(Asked asked, SqlDialect dialect, ExecutionPlan.Target target, List<SqlDdl.Column> locked) {
            this.ingest = asked.ingest();
            this.landings = asked.landings();
            this.asked = asked;
            this.dialect = dialect;
            this.target = target;
            Landing beside = landings.getFirst();
            this.lock = own(beside.table(), beside.beside().lock(), locked);
            this.metadata = metadata(beside);
        }

        /** Its plan. */
        final ExecutionPlan.Sequence sequence() {
            List<ExecutionPlan.Node> steps = new ArrayList<>();
            if (asked instanceof Asked.Refresh r) {
                r.others().forEach(q -> steps.add(new ExecutionPlan.Check(PlanMaker.sql(q, dialect, target))));
            }
            steps.addAll(steps());
            return new ExecutionPlan.Sequence(List.of(), steps, after);
        }

        /** Whether one of its views reads another team's product. */
        final boolean readsOthers() {
            return landings.stream().anyMatch(l -> !l.others().isEmpty());
        }

        /** What {@code l}'s rows, staged in {@code table}, say of what they were read from of other teams put by, and
         *  nothing landed where that is two states of one thing. */
        final void sayOthers(Landing l, String table) {
            List<OthersRead> others = askedOf(l);
            if (!others.isEmpty()) {
                OthersRead.kept(l.name(), table, others).forEach(this::write);
                refuse(Stream.concat(others.stream().flatMap(o -> landedSince(l, o).map(shared -> o.movedWith(shared, ingest))), others
                        .stream().map(o -> o.refused(ingest))).toList());
            }
        }

        /** This team's access points over a view that landed after {@code other} was read first: its model did not say that
         *  {@code other} stands on one, or that view had come before. */
        private Stream<String> landedSince(Landing l, OthersRead other) {
            Set<String> since = landings.subList(0, landings.indexOf(l)).stream().dropWhile(before -> !before.others().contains(other))
                    .skip(1).map(before -> before.table().table()).collect(Collectors.toCollection(LinkedHashSet::new));
            return asked instanceof Asked.Refresh r ? r.shared().entrySet().stream().filter(e -> e.getValue().stream().anyMatch(
                    since::contains)).map(Map.Entry::getKey) : Stream.of();
        }

        /** The state of what is asked for as {@code l}'s rows are read: what they are read from of other teams, and what the views
         *  before it were, so that all of a refresh is of one state of them all. */
        final List<OthersRead> askedOf(Landing l) {
            return l.others().isEmpty() ? List.of() : Stream.concat(l.others().stream(), landings.subList(0, landings.indexOf(l))
                    .stream().flatMap(before -> before.others().stream())).collect(Collectors.toCollection(LinkedHashSet::new)).stream().toList();
        }

        /** The tables it needs, each once, which a deploy makes: the datasets' and the views' first, since one of those is
         *  what a person knows. */
        final List<BatchLanding.Needed> needs(BatchLanding on) {
            Map<SqlDdl.CreateTable, BatchLanding.Needed> all = new LinkedHashMap<>();
            java.util.function.BiConsumer<BatchLanding.Deployed, String> needs = (what, of) -> all.putIfAbsent(what.table(),
                    new BatchLanding.Needed(what, of, asked.deployment()));
            landings.forEach(l -> needs.accept(asKept(l).deployed(), ingest));
            if (asked instanceof Asked.Refresh r) {
                r.read().forEach(k -> needs.accept(k.deployed(), k.ingest()));
            }
            needs.accept(turns(on, lock), ingest);
            needs.accept(new BatchLanding.Deployed.Own(metadata), ingest);
            said().ifPresent(said -> needs.accept(new BatchLanding.Deployed.Own(said), ingest));
            if (asked instanceof Asked.Refresh r) {
                for (Held h : r.held()) {
                    needs.accept(turns(on, h.lock()), h.ingest());
                    needs.accept(new BatchLanding.Deployed.Own(h.metadata()), h.ingest());
                }
            }
            return List.copyOf(all.values());
        }

        /** {@code l}'s table as it keeps its rows. */
        final Kept asKept(Landing l) {
            return new Kept(ingest, kept(l), l.name(), metadata, l.laid(), l.change() instanceof Change.Append ? null : l.open(),
                    l.from() instanceof Source.View);
        }

        /** Its steps, in order. */
        abstract List<ExecutionPlan.Node> steps();

        /** The rows {@code l}'s file brought, as {@code s}, each column by its name in the file. */
        abstract SqlSource staged(Landing l);

        /** {@code rows}, each where this batch's {@link #number} can be read beside it: none where it has none. */
        abstract SqlSource beside(SqlSource rows);

        /** This batch's number, beside a row. */
        abstract SqlExpr number();

        /** The batch before this one, in a change that has no row beside it. */
        abstract SqlExpr before();

        /** This batch has a number: its request has not landed, or one of its views is no longer as its last batch left
         *  it. */
        abstract SqlExpr numbered();

        /** The last batch {@code of}, an ingest a refresh reads, had landed as the refresh began: this ingest's own, or
         *  another's, held for the whole refresh. */
        abstract SqlExpr lastBatch(String of);

        /** This refresh would land a batch, and its ingest's barrier does not hold: none lands. */
        abstract SqlExpr waits();

        /** The refresh's barrier, or null where nothing asks one. */
        final @Nullable IngestBarrier barrier() {
            return asked instanceof Asked.Refresh r ? r.barrier() : null;
        }

        /** The batch a refresh reads {@code of}'s datasets as of, beside a row: this batch for the ingest's own, which
         *  only this batch can change meanwhile; another's as {@link #lastBatch}. */
        abstract SqlExpr batchRead(String of);

        /** What this batch does to {@code l}'s table, counted. */
        abstract Counts counts(Landing l);

        abstract void write(SqlDml statement);

        /** {@code rows} put into a table that the batch's datasets share: nothing the batch does after reads them there. */
        void addToShared(SqlDml.InsertSelect rows) {
            write(rows);
        }

        /** Nothing lands where {@code query} raises. */
        abstract void ask(SqlSelect query);

        /** Nothing lands where one of {@code why} holds. */
        final void refuse(List<SqlExpr.Case.When> why) {
            if (!why.isEmpty()) {
                ask(select(new SqlSource.Dual(), null, List.of(value("refused", SqlType.Scalar.VARCHAR, new SqlExpr.Case(why,
                        null, SqlExpr.Reason.RAISE)))));
            }
        }

        /** Why the batch cannot land where it would, or as the request it is. */
        final Stream<SqlExpr.Case.When> misplaced() {
            Stream<SqlExpr.Case.When> anothers = landings.stream().flatMap(this::notItsOwn);
            return switch (asked) {
                case Asked.Delivery d -> Stream.concat(Stream.concat(anothers, d.callersId() || landings.stream().anyMatch(FileColumns::foundOut) ? Stream.of(landedOtherwise(d),
                        readOtherwise(d)) : Stream.of(landedOtherwise(d))),
                        d.documents() ? Stream.of(saidOtherwise(d)) : Stream.of());
                case Asked.Refresh r -> anothers;
            };
        }

        /** Nothing is read of {@code l} where a file of its has no column that each of its rows needs. */
        final void needs(Landing l) {
            refuse(l.files().stream().flatMap(f -> {
                String names = FileColumns.missing(f).stream().filter(FileColumns::needed).map(SqlDdl.Column::name).collect(
                        Collectors.joining(", "));
                return names.isEmpty() ? Stream.<SqlExpr.Case.When>of() : Stream.of(new SqlExpr.Case.When(new SqlExpr.BoolLit(
                        true), SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.FILE_COLUMN_NEEDED, List.of(text(
                                f.delivered().name().only()), text(names))))));
            }).toList());
        }

        /** A file of {@code l}'s lacks a column, and the load does not say that it may: with it, each other that lacks the same. */
        final Stream<SqlExpr.Case.When> missing(Landing l) {
            Map<String, List<String>> lack = new LinkedHashMap<>();
            for (Landing f : l.files()) {
                String columns = FileColumns.missing(f).stream().map(SqlDdl.Column::name).filter(c -> !l.mayBeMissing()
                        .contains(c)).collect(Collectors.joining(", "));
                if (!columns.isEmpty()) {
                    lack.computeIfAbsent(columns, c -> new ArrayList<>()).add(f.delivered().name().only());
                }
            }
            return lack.entrySet().stream().map(e -> {
                boolean one = e.getValue().size() == 1;
                return new SqlExpr.Case.When(numbered(), SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(one
                        ? RaiseKind.FILE_COLUMN_MISSING : RaiseKind.FILES_COLUMN_MISSING, List.of(text(one ? e.getValue()
                                .getFirst() : inTurn(e.getValue())), text(e.getKey())))));
            });
        }

        /** {@code names} in quotes, one after another. */
        private static String inTurn(List<String> names) {
            List<String> all = names.stream().map(n -> "'" + n + "'").toList();
            return String.join(", ", all.subList(0, all.size() - 1)) + " and " + all.getLast();
        }

        /** Why {@code l}'s files cannot land again, each asked by itself. A view's rows are its function's over the batches it reads: the same
         *  again lands nothing, and nothing old comes late. */
        final Stream<SqlExpr.Case.When> again(Landing l) {
            return switch (asked) {
                case Asked.Delivery d -> d.callersId() ? Stream.of() : l.files().stream().flatMap(f -> switch (f.change()) {
                    case Change.Milestoned m -> changedSince(f, m);
                    case Change.Append a -> Stream.of(landedAlready(f));
                });
                case Asked.Refresh r -> Stream.of();
            };
        }

        /** Nothing is left for this batch to land: its request has landed; or each of its views is as its last batch
         *  left it, computed by the function it has now, landed as it is now, from the batches this refresh would
         *  read. */
        final SqlExpr landedAlready() {
            return switch (asked) {
                case Asked.Delivery d -> landed(d, named());
                case Asked.Refresh r -> landings.stream().map(this::current).reduce(Batch::and).orElseThrow();
            };
        }

        /** The query that answers a row where the last batch of {@code view}, whose table is {@code kept}, was computed by
         *  another function than it has now, or landed otherwise. */
        static SqlSelect changed(Kept kept, Landing view) {
            Source.View its = (Source.View) view.from();
            return select(new SqlSource.Subselect(select(read(kept.records(), "m"), is("table_name", kept.name()), computedBy())
                    .withOrderBy(List.of(SqlSelect.SortKey.desc(column("m", "table_batch_id")))).withLimit(1L), "f", null), not(
                            isComputedBy(its)), List.of(one()));
        }

        /** What a view's record says it was computed by, and how it was landed. */
        private static List<SqlSelect.Projection> computedBy() {
            return Stream.of(FUNCTION, LANDED).map(said -> value(said, SqlType.Scalar.VARCHAR, member("batch_source_info", said)))
                    .toList();
        }

        /** The record {@code f} says so of {@code view} as it is now. */
        private static SqlExpr isComputedBy(Source.View view) {
            return and(EqSame.ofThePlansOwn(inner("f", FUNCTION), text(view.function())), EqSame.ofThePlansOwn(inner("f", LANDED),
                    text(view.landed())));
        }

        /** {@code l}, a view, is as its last batch left it. */
        private SqlExpr current(Landing l) {
            Source.View view = (Source.View) l.from();
            List<SqlSelect.Projection> said = new ArrayList<>(computedBy());
            SqlExpr same = isComputedBy(view);
            for (int i = 0; i < view.reads().size(); i++) {
                said.add(value(READ + i, SqlType.Scalar.BIGINT, recordedRead(view.reads().get(i))));
                same = and(same, EqSame.ofThePlansOwn(inner("f", READ + i), lastBatch(view.reads().get(i))));
            }
            for (int i = 0; i < view.others().size(); i++) {
                OthersRead other = view.others().get(i);
                said.add(value(OTHER + i, SqlType.Scalar.BIGINT, recordedOther(other.accessPoint(), "number", SqlType.Scalar.BIGINT)));
                said.add(value(OTHER + "digest_" + i, SqlType.Scalar.VARCHAR, recordedOther(other.accessPoint(), "digest",
                        SqlType.Scalar.VARCHAR)));
                same = and(same, and(EqSame.ofThePlansOwn(inner("f", OTHER + i), other.now("number")), EqSame.ofThePlansOwn(
                        inner("f", OTHER + "digest_" + i), other.now("digest"))));
            }
            return new SqlExpr.Exists(select(new SqlSource.Subselect(select(read(metadata, "m"), is("table_name", l.name()),
                    said).withOrderBy(List.of(SqlSelect.SortKey.desc(column("m", "table_batch_id")))).withLimit(1L), "f",
                    null), same, List.of(one())));
        }

        /** The batch the row {@code m} of {@link #METADATA} says its view read of the ingest {@code of}. */
        /** The statement that answers the batch of the ingest {@code of} that the view recorded as {@code name} in
         *  {@code metadata} last read: what its newest record that names the ingest says, since a view's function may
         *  leave an ingest and read it again; 0 where no record of it names the ingest. */
        static SqlSelect lastRead(SqlDdl.CreateTable metadata, String name, String of) {
            SqlSelect last = select(read(metadata, "m"), and(is("table_name", name), SqlExpr.Call.of(SqlFn.IS_NOT_NULL,
                    recordedRead(of))), List.of(value("batch_id",
                    SqlType.Scalar.BIGINT, recordedRead(of)))).withOrderBy(List.of(SqlSelect.SortKey.desc(column("m",
                            "table_batch_id")))).withLimit(1L);
            return select(new SqlSource.Dual(), null, List.of(value("batch_id", SqlType.Scalar.BIGINT, SqlExpr.Call.of(
                    SqlFn.COALESCE, new SqlExpr.ScalarSubquery(last), none()))));
        }

        /** What the row {@code m} of {@link #METADATA} says its view read {@code accessPoint}, another team's, as. */
        static SqlExpr recordedOther(String accessPoint, String column, SqlType type) {
            return new SqlExpr.Cast(SqlExpr.Call.of(SqlFn.VARIANT_GET, SqlExpr.Call.of(SqlFn.VARIANT_GET, SqlExpr.Call.of(
                    SqlFn.VARIANT_GET, SqlExpr.Column.of("m", "batch_source_info", SqlType.Scalar.JSON, false,
                            OutputCol.Origin.PHYSICAL), text(READ)), text(accessPoint)), text(column)), type,
                    SqlExpr.Reason.CARRIER);
        }

        static SqlExpr recordedRead(String of) {
            return new SqlExpr.Cast(SqlExpr.Call.of(SqlFn.VARIANT_GET, SqlExpr.Call.of(SqlFn.VARIANT_GET, SqlExpr.Column.of(
                    "m", "batch_source_info", SqlType.Scalar.JSON, false, OutputCol.Origin.PHYSICAL), text(READ)), text(of)),
                    SqlType.Scalar.BIGINT, SqlExpr.Reason.CARRIER);
        }

        /** {@code l} has no rows, and was not said to have none; a view whose ingest keeps a share of its rows is asked by
         *  {@link #keep}. */
        final Stream<SqlExpr.Case.When> empty(Landing l) {
            Dated dated = l.dated();
            if (dated != null && dated.says() == Timeline.Says.DAYS && dated.day() == null && l.timeline(null).scope().isEmpty()) {
                SqlExpr.Case.When ofNoDay = new SqlExpr.Case.When(and(numbered(), not(hasRows(l))), SqlExpr.Call.of(SqlFn.ERROR,
                        new SqlExpr.RaiseText(RaiseKind.SNAPSHOT_EMPTY, List.of(text(l.table().table()), text(
                                dated.holds().from())))));
                return Stream.concat(Stream.of(ofNoDay), l.files().size() > 1 ? eachEmpty(l) : Stream.of());
            }
            return eachEmpty(l);
        }

        private Stream<SqlExpr.Case.When> eachEmpty(Landing l) {
            Stream<Landing> asked = l.change().mayBeEmpty() ? Stream.of() : l.from() instanceof Source.View
                    ? keepsAShare(l) ? Stream.of() : Stream.of(l) : l.files().stream();
            return asked.map(f -> new SqlExpr.Case.When(and(numbered(), not(hasRows(f))), isEmpty(f)));
        }

        /** Asked of {@code l}'s rows as they came: cleaning may leave none of a file's. */
        private SqlExpr hasRows(Landing l) {
            return new SqlExpr.Exists(select(arrived(l), null, List.of(one())));
        }

        /** Two of {@code l}'s files are one, which has rows: they would land twice, or be refused for a key they share. */
        final Stream<SqlExpr.Case.When> givenTwice(Landing l) {
            Map<String, Landing> given = new HashMap<>();
            return l.files().stream().flatMap(f -> {
                Landing same = f.sha256() == null ? null : given.putIfAbsent(f.sha256(), f);
                return same == null ? Stream.of() : Stream.of(new SqlExpr.Case.When(and(numbered(), hasRows(f)),
                        SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.FILE_GIVEN_TWICE, List.of(text(
                                same.delivered().name().only()), text(f.delivered().name().only()), text(l.table().table()))))));
            });
        }

        /** Nothing lands where {@code l}'s files have another number of rows, as they came, than they were sent with. */
        final void asSent(Landing l) {
            if (l.sentWith() == null) {
                return;
            }
            SqlExpr has = inner("c", "n");
            ask(select(tally("c", arrived(l), null, List.of(counted("n"))), and(numbered(),
                    not(EqSame.ofThePlansOwn(has, new SqlExpr.IntLit(l.sentWith())))), List.of(value("refused",
                            SqlType.Scalar.VARCHAR, SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(
                                    RaiseKind.FILES_ROWS_DIFFER, List.of(text(l.table().table()), text(String.valueOf(
                                            l.sentWith())), has)))))));
        }

        /** {@code l}'s files, each in a table of its own, put into the one their rows are landed from. */
        final void gather(Landing l) {
            make(temporary(l.arrived(), l.waiting()));
            List<String> names = l.waiting().stream().map(SqlDdl.Column::name).toList();
            for (Landing f : l.files()) {
                write(new SqlDml.InsertSelect(null, l.arrived(), NameQuoting.BARE, names, new LinkedHashSet<>(names), select(
                        staged(f), null, names.stream().map(n -> new SqlSelect.Projection(n.equals(FILE) ? new SqlExpr.IntLit(
                                Objects.requireNonNull(f.place())) : staged(n), n, null)).toList())));
            }
        }

        /** Nothing lands where two rows of {@code l}'s files have one key: in two of them, or in one, told as where it is
         *  alone. */
        final void twiceAmong(Landing l) {
            if (!(l.from() instanceof Source.Files all) || l.key().isEmpty()) {
                return;
            }
            SqlSelect twice = select(staged(l), null, List.of(ofFiles("a", SqlAgg.Fn.MIN), ofFiles("b", SqlAgg.Fn.MAX)))
                    .withGroupBy(l.once().stream().map(c -> staged(c.name())).toList()).withHaving(SqlExpr.Call.of(
                            SqlFn.GREATER, new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(), false, List.of()),
                            new SqlExpr.IntLit(1)));
            SqlSource first = new SqlSource.Subselect(select(new SqlSource.Subselect(twice, "w", null), null, Stream.of("a", "b")
                    .map(n -> value(n, SqlType.Scalar.BIGINT, inner("w", n))).toList()).withOrderBy(List.of(
                            SqlSelect.SortKey.asc(inner("w", "a")), SqlSelect.SortKey.asc(inner("w", "b")))).withLimit(1L), "k",
                    null);
            SqlExpr key = text(keyed(l));
            List<String> names = all.each().stream().map(f -> f.delivered().name().only()).toList();
            List<SqlExpr.Case.When> why = new ArrayList<>();
            for (Landing f : all.each()) {
                why.add(new SqlExpr.Case.When(and(EqSame.ofThePlansOwn(inner("k", "a"), inner("k", "b")),
                        EqSame.ofThePlansOwn(inner("k", "a"), new SqlExpr.IntLit(Objects.requireNonNull(f.place())))),
                        SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.FILE_KEY_TWICE, List.of(text(
                                f.delivered().name().only()), key)))));
            }
            why.add(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.LESS, inner("k", "a"), inner("k", "b")), SqlExpr.Call.of(
                    SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.FILES_KEY_TWICE, List.of(inner("k", "a"), inner("k", "b"),
                            key), Map.of(0, names, 1, names)))));
            ask(select(first, null, List.of(value("refused", SqlType.Scalar.VARCHAR, new SqlExpr.Case(why, null,
                    SqlExpr.Reason.RAISE)))));
        }

        private static SqlSelect.Projection ofFiles(String as, SqlAgg.Fn which) {
            return value(as, SqlType.Scalar.BIGINT, new SqlAgg.Reducer(which, List.of(staged(FILE)), false, List.of()));
        }

        /** The columns of {@code l} that one of its rows has to itself, in words. */
        private static String keyed(Landing l) {
            return l.once().stream().map(SqlDdl.Column::name).collect(Collectors.joining(", "));
        }

        private static boolean keepsAShare(Landing l) {
            return l.change() instanceof Change.Milestoned m && !m.mayBeEmpty() && m.keeps() > 0;
        }

        private static SqlExpr isEmpty(Landing l) {
            SqlExpr dataset = text(l.table().table());
            return switch (l.from()) {
                case Source.Delivered file -> SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.FILE_EMPTY, List.of(
                        text(file.read().name().only()), dataset)));
                case Source.View view -> SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.SNAPSHOT_EMPTY, List.of(
                        dataset)));
                case Source.Files all -> throw new IllegalStateException("each file is asked by itself");
            };
        }

        /** Nothing lands where {@code l}'s snapshot leaves less than its ingest keeps of the rows open in its scope, or,
         *  where none is, a view gives no row: each side counted once. A file of no rows is refused by {@link #empty}. */
        final void keep(Landing l) {
            if (!keepsAShare(l)) {
                return;
            }
            Change.Milestoned m = (Change.Milestoned) l.change();
            SqlExpr leaves = inner("c", "n");
            SqlExpr has = inner("k", "n");
            List<SqlExpr> said = new ArrayList<>(List.of(text(l.table().table()), text(m.keeps() + "%")));
            if (!m.scope().isEmpty()) {
                said.add(text(String.join(", ", m.scope())));
            }
            said.addAll(List.of(leaves, has));
            SqlExpr small = SqlExpr.Call.of(SqlFn.LESS, SqlExpr.Call.of(SqlFn.TIMES, leaves, new SqlExpr.IntLit(100)),
                    SqlExpr.Call.of(SqlFn.TIMES, has, new SqlExpr.IntLit(m.keeps())));
            // a file of a day is asked of what is known of its day; any other, of all there is now
            Dated dated = l.dated();
            SqlSource left = dated != null && dated.says() == Timeline.Says.EVERYTHING ? timeline(l).periodsOfTheFile(null)
                    : staged(l);
            SqlSource kept = dated != null && dated.says() == Timeline.Says.DAYS
                    ? tally("k", timeline(l).holding(), null, List.of(counted("n")))
                    : tally("k", read(kept(l), "t"), inScope(l, m, openBefore(l)), List.of(counted("n")));
            List<SqlExpr.Case.When> why = new ArrayList<>(List.of(new SqlExpr.Case.When(small, SqlExpr.Call.of(SqlFn.ERROR,
                    new SqlExpr.RaiseText(RaiseKind.SNAPSHOT_TOO_SMALL, said)))));
            if (l.from() instanceof Source.View) {
                why.add(new SqlExpr.Case.When(EqSame.ofThePlansOwn(leaves, none()), isEmpty(l)));
            }
            ask(select(cross(tally("c", left, null, List.of(counted("n"))), kept), numbered(), List.of(value("refused",
                    SqlType.Scalar.VARCHAR, new SqlExpr.Case(why, null, SqlExpr.Reason.RAISE)))));
        }

        /** The kept row {@code t} is one no batch has ended, and was there before this one. */
        SqlExpr openBefore(Landing l) {
            return open();
        }

        /** {@link #METADATA} says that {@code l}'s table holds another ingest's rows, or does not say whose; or the table
         *  holds rows of which it says nothing: numbered from the first, this ingest's batches would be taken for theirs. */
        private Stream<SqlExpr.Case.When> notItsOwn(Landing l) {
            SqlExpr whose = SqlExpr.Call.of(SqlFn.COALESCE, member("additional_metadata", INGEST), text(""));
            SqlExpr anothers = new SqlExpr.Exists(select(read(metadata, "m"), and(is("table_name", l.name()),
                    not(EqSame.ofThePlansOwn(whose, text(ingest)))), List.of(one())));
            SqlExpr nobodys = and(new SqlExpr.Exists(select(read(kept(l), "t"), null, List.of(one()))), not(
                    new SqlExpr.Exists(select(read(metadata, "m"), is("table_name", l.name()), List.of(one())))));
            String recorded = metadata.schema() == null ? metadata.table() : metadata.schema() + "." + metadata.table();
            // each way remembers what it needs of what it was told, and no more
            Stream<SqlExpr.Case.When> anotherWay = l.dated() == null ? Stream.of() : Stream.of(new SqlExpr.Case.When(
                    new SqlExpr.Exists(select(read(metadata, "m"), and(is("table_name", l.name()), not(EqSame.ofThePlansOwn(
                            SqlExpr.Call.of(SqlFn.COALESCE, member("additional_metadata", PERIODS), text("")), text(
                                    l.timeline(null).way())))), List.of(one()))), SqlExpr.Call.of(SqlFn.ERROR,
                                            new SqlExpr.RaiseText(RaiseKind.PERIODS_LANDED_OTHERWISE, List.of(text(
                                                    l.table().table()))))));
            return Stream.concat(Stream.of(new SqlExpr.Case.When(anothers, SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(
                    RaiseKind.TABLE_OF_ANOTHER_INGEST, List.of(text(l.name()))))), new SqlExpr.Case.When(nobodys,
                            SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.TABLE_OF_ANOTHER_INGEST, List.of(
                                    text(l.name()), text(recorded)))))), anotherWay);
        }

        /** This request has landed, and not with these files: one of another dataset, or another file of one of these. */
        private SqlExpr.Case.When landedOtherwise(Asked.Delivery d) {
            SqlExpr these = landings.stream().map(l -> landed(d, itsFiles(l))).reduce(Batch::and).orElseThrow();
            return new SqlExpr.Case.When(and(landed(d, named()), not(these)), SqlExpr.Call.of(SqlFn.ERROR,
                    new SqlExpr.RaiseText(RaiseKind.REQUEST_LANDED_OTHERWISE, List.of(text(d.request())))));
        }

        /** This request has landed, of files of which a column was not read that is read now. */
        private SqlExpr.Case.When readOtherwise(Asked.Delivery d) {
            SqlExpr unread = member("batch_source_info", NOT_READ);
            return new SqlExpr.Case.When(landed(d, landings.stream().map(l -> and(is("table_name", l.name()), and(
                    SqlExpr.Call.of(SqlFn.IS_NOT_NULL, unread), not(EqSame.ofThePlansOwn(unread, SqlExpr.Call.of(SqlFn.COALESCE,
                            notRead(l), text(""))))))).reduce(
                            Batch::or).orElseThrow()), SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(
                                    RaiseKind.REQUEST_READ_OTHERWISE, List.of(text(d.request())))));
        }

        /** The columns of {@code l}'s files that are not read, as its record has them; null where every one is read. */
        private static SqlExpr notRead(Landing l) {
            if (!FileColumns.foundOut(l)) {
                return FileColumns.notRead(l).isEmpty() ? new SqlExpr.Cast(new SqlExpr.NullLit(), SqlType.Scalar.VARCHAR,
                        SqlExpr.Reason.CARRIER) : text(String.join(", ", FileColumns.notRead(l)));
            }
            SqlSelect once = select(read(unread(l.staged()), "u"), null, List.of(value("name", SqlType.Scalar.VARCHAR, column(
                    "u", "name")), value("place", SqlType.Scalar.BIGINT, new SqlAgg.Reducer(SqlAgg.Fn.MIN, List.of(column("u",
                            "place")), false, List.of())), value("i", SqlType.Scalar.BIGINT, new SqlAgg.Reducer(SqlAgg.Fn.MIN,
                                    List.of(column("u", "i")), false, List.of())))).withGroupBy(List.of(column("u", "name")));
            return new SqlExpr.ScalarSubquery(select(new SqlSource.Subselect(once, "u", null), null, List.of(value("names",
                    SqlType.Scalar.VARCHAR, new SqlAgg.Reducer(SqlAgg.Fn.STRING_AGG, List.of(new SqlExpr.Case(List.of(new SqlExpr.Case.When(
                            EqSame.ofThePlansOwn(inner("u", "name"), text("")), text(NO_NAME))), inner("u", "name"),
                            SqlExpr.Reason.OPERATOR), text(", ")),
                            false, List.of(SqlSelect.SortKey.asc(inner("u", "place")), SqlSelect.SortKey.asc(inner("u",
                                    "i"))))))));
        }

        /** Which of {@code l}'s files, by {@code unmarked}, name the field that marks a row deleted on no line, in words; null
         *  where each names it. */
        private static SqlExpr noDeletes(Landing l, SqlDdl.CreateTable unmarked) {
            String field = Objects.requireNonNull(((Change.Milestoned) l.change()).deletes()).deleteField();
            List<SqlExpr.Case.When> whose = IntStream.range(0, l.files().size()).filter(i -> !l.files().get(i).isNothing())
                    .mapToObj(i -> new SqlExpr.Case.When(EqSame.ofThePlansOwn(column("u", "place"), new SqlExpr.IntLit(i + 1)),
                            text("the file '" + l.files().get(i).delivered().name().only() + "' has no field " + field))).toList();
            return new SqlExpr.ScalarSubquery(select(read(unmarked, "u"), null, List.of(value("files", SqlType.Scalar.VARCHAR,
                    new SqlAgg.Reducer(SqlAgg.Fn.STRING_AGG, List.of(new SqlExpr.Case(whose, null, SqlExpr.Reason.OPERATOR),
                            text("; ")), false, List.of(SqlSelect.SortKey.asc(column("u", "place"))))))));
        }

        /** This request has landed, and its batch did not say of itself what this delivery says of it. */
        private SqlExpr.Case.When saidOtherwise(Asked.Delivery d) {
            SqlExpr said = EqSame.ofThePlansOwn(SqlExpr.Call.of(SqlFn.COALESCE, member("batch_source_info",
                    ATTRIBUTES_DIGEST), text("")), text(d.document() == null ? "" : d.document().digest()));
            return new SqlExpr.Case.When(landed(d, and(named(), not(said))), SqlExpr.Call.of(SqlFn.ERROR,
                    new SqlExpr.RaiseText(RaiseKind.REQUEST_LANDED_WITH_OTHER_ATTRIBUTES, List.of(text(d.request())))));
        }

        /** The row {@code m} of {@link #METADATA} says that {@code l}'s files landed in its table, and no other with them. */
        private static SqlExpr itsFiles(Landing l) {
            return ofTheDay(l, l.told().entrySet().stream().map(told -> EqSame.ofThePlansOwn(member("batch_source_info",
                    told.getKey()), told.getValue())).reduce(Batch::and).orElseThrow());
        }

        /** The same of {@code l}'s one file, alone or among others. */
        private static SqlExpr itsFile(Landing l) {
            Map.Entry<String, SqlExpr> told = l.told().entrySet().iterator().next();
            return ofTheDay(l, SqlExpr.Call.of(SqlFn.GREATER, SqlExpr.Call.of(SqlFn.STRPOS, member("batch_source_info",
                    told.getKey()), told.getValue()), none()));
        }

        private static SqlExpr ofTheDay(Landing l, SqlExpr files) {
            SqlExpr its = and(is("table_name", l.name()), files);
            String day = l.day();
            return day == null ? its : and(its, EqSame.ofThePlansOwn(member("batch_source_info", FILE_DAY), text(day)));
        }

        /** Whether a batch of {@code d}'s request has a row in {@link #METADATA} where {@code also}. */
        private SqlExpr landed(Asked.Delivery d, SqlExpr also) {
            return new SqlExpr.Exists(select(read(metadata, "m"), and(is("ingest_request_id", d.request()), also),
                    List.of(one())));
        }

        /** The rows of {@link #METADATA} of this batch's datasets: a request's id is another batch's too where it lands
         *  other datasets. */
        final SqlExpr named() {
            return landings.stream().map(l -> is("table_name", l.name())).reduce(Batch::or).orElseThrow();
        }

        /** The table of the session's own that what {@code l} changes is worked out in. */
        static SqlDdl.CreateTable changed(Landing l) {
            return l.timeline(null).changed(l.staged() + "_changes");
        }

        /** The date {@code l}'s file begins at, where the batch holds it; null where each statement asks the file. */
        @Nullable SqlExpr earliest(Landing l) {
            return null;
        }

        private Timeline timeline(Landing l) {
            return l.timeline(earliest(l), staged(l));
        }

        /** {@code temporary}, a table of the session's own, has just been filled. */
        void filled(SqlDdl.CreateTable temporary) {
        }

        /** {@code l}'s periods put among those its table keeps: what changes is worked out once, into {@code changed}, and
         *  then closed, added and counted. */
        final void time(Landing l, SqlDdl.CreateTable changed) {
            Timeline timeline = timeline(l);
            boolean asWritten = timeline.holds().thru() != null;
            if (asWritten) {
                refuse(List.of(new SqlExpr.Case.When(timeline.backwards(), raised(RaiseKind.FILE_PERIOD_BACKWARDS, l))));
            }
            write(timeline.changes(changed, numbered()));
            filled(changed);
            write(timeline.close(changed, before()));
            write(timeline.add(beside(read(changed, "c")), number()));
            if (asWritten && timeline.holds().checked()) {
                refuse(List.of(new SqlExpr.Case.When(timeline.overlap(changed), raised(RaiseKind.FILE_PERIODS_OVERLAP, l))));
            }
            SqlDml.InsertSelect says = timeline.says(this::beside, number());
            if (says != null) {
                addToShared(says);
            }
            record(l);
        }

        private static SqlExpr raised(RaiseKind why, Landing l) {
            String whose = switch (l.from()) {
                case Source.Delivered file -> "the file '" + file.read().name().only() + "'";
                case Source.Files all -> "the files of " + l.table().table();
                case Source.View view -> "the view " + l.table().table();
            };
            return SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(why, List.of(text(whose), text(
                    l.key().stream().map(SqlDdl.Column::name).collect(Collectors.joining(", "))))));
        }

        /** What this batch did to {@code l}'s periods: one added where none was, one put in the place of another, and one that
         *  is gone. */
        final Counts ofPeriods(Landing l) {
            SqlExpr adds = Timeline.adds("c");
            SqlExpr closes = Timeline.closes("c");
            SqlSource did = tally("k", read(changed(l), "c"), null, List.of(counted("added",
                    oneWhere(and(adds, not(closes)))), counted("again", oneWhere(and(adds, closes))), counted("gone", oneWhere(
                            and(closes, not(adds))))));
            return new Counts(cross(tally("c", staged(l), null, List.of(counted("n"))), did), inner("c", "n"), inner("k",
                    "added"), inner("k", "again"), inner("k", "gone"));
        }

        /** {@code l}'s rows put with those its table keeps, where the batch has read them beside it. */
        final void merge(Landing l) {
            switch (l.change()) {
                case Change.Append a -> add(l, null);
                case Change.Milestoned m -> {
                    close(l, m, open());
                    add(l, !m.compares() ? null : held(m, not(new SqlExpr.Exists(select(read(kept(l), "t"), and(
                            among(l, l.key(), open()), same(leftOpenBy(l))), List.of(one()))))));
                }
            }
        }

        /** What an open row of {@code l}'s table shares with a staged one that is not to be added beside it, where the rows
         *  the batch ends are closed by now: its key. */
        List<SqlDdl.Column> leftOpenBy(Landing l) {
            return l.key();
        }

        /** The staged rows added to {@code l}'s table where {@code where}, each this batch's and open. */
        private void add(Landing l, @Nullable SqlExpr where) {
            List<SqlSelect.Projection> values = Stream.concat(l.own().stream().map(c -> new SqlSelect.Projection(
                    staged(c.name()), c.name(), null)), added(l).stream()).toList();
            write(new SqlDml.InsertSelect(l.table().schema(), l.table().table(), l.table().quoting(), values.stream().map(
                    SqlSelect.Projection::outputName).toList(), new LinkedHashSet<>(l.own().stream().filter(
                            SqlDdl.Column::declaredQuoted).map(SqlDdl.Column::name).toList()),
                    select(beside(staged(l)), where, values).withOrderBy(inOrder(l))));
        }

        /** The order the rows a batch adds to {@code l}'s table arrive in. */
        List<SqlSelect.SortKey> inOrder(Landing l) {
            return List.of();
        }

        /** What a row this batch adds to {@code l}'s table has after its own columns. */
        final List<SqlSelect.Projection> added(Landing l) {
            List<SqlSelect.Projection> values = new ArrayList<>();
            if (l.change() instanceof Change.Milestoned) {
                values.add(value(IngestWords.LAKE_DIGEST, SqlType.Scalar.VARCHAR, l.change().compares()
                        ? staged(IngestWords.LAKE_DIGEST) : text("")));
            }
            values.add(value(IngestWords.LAKE_IN_ID, SqlType.Scalar.BIGINT, number()));
            values.add(value(IngestWords.LAKE_OUT_ID, SqlType.Scalar.BIGINT, new SqlExpr.IntLit(
                    IngestWords.OPEN_BATCH_ID)));
            return values;
        }

        /** The rows {@code open} is true of that the staged ones end, closed at the batch before this one: of those in its
         *  scope, each that the batch does not hold just as it is, or, where it overwrites, every one. */
        final void close(Landing l, Change.Milestoned m, SqlExpr open) {
            SqlExpr ended = inScope(l, m, open);
            if (m.compares()) {
                ended = and(ended, not(isStaged(l, held(m, same(Stream.concat(l.key().stream(), Stream.of(l.column(
                        IngestWords.LAKE_DIGEST))).toList())))));
            }
            write(new SqlDml.Update(l.table().schema(), l.table().table(), l.table().quoting(), "t", Map.of(), List.of(
                    new SqlDml.Update.Assignment(IngestWords.LAKE_OUT_ID, false, before())), and(numbered(), ended)));
        }

        /** {@code row} is true of the kept row {@code t}, which is in the batch's scope. */
        final SqlExpr inScope(Landing l, Change.Milestoned m, SqlExpr row) {
            return m.scope().isEmpty() ? row : and(among(l, l.scope(m), row), isStaged(l, same(l.scope(m))));
        }

        /** {@code row} is true of the kept row {@code t}, which has each of the {@code shared} columns as some row of
         *  {@code l}'s file has it: said beside what says it already where the database looks through all the others
         *  otherwise. */
        final SqlExpr among(Landing l, List<SqlDdl.Column> shared, SqlExpr row) {
            return among(l, shared, row, staged(l));
        }

        /** {@link #among(Landing, List, SqlExpr)}, the file's rows read from {@code rows}. */
        SqlExpr among(Landing l, List<SqlDdl.Column> shared, SqlExpr row, SqlSource rows) {
            return row;
        }

        /** Every row of {@code l} as it came, as {@code s}: where its rows are cleaned on their way to be staged, what they are
         *  taken from; and else the staged ones, wherever its database has those. One file's of several are never cleaned by themselves. */
        final SqlSource arrived(Landing l) {
            return l.cleaning().ofRows() && l.place() == null ? read(temporary(l.arrived(), List.of()), "s") : staged(l);
        }

        /** {@code l}'s staged rows made of those that arrived: each once where rows the same in every column are one row; of
         *  a key's rows the one of the highest version; and, where a version must increase, none whose key's kept row has
         *  one as high, but a row marked deleted. Two rows of a key with the same highest version both wait, and are refused
         *  as any key twice is. The table they wait in is there already ({@link #waiting}). */
        final void clean(Landing l) {
            Cleaning cleaning = l.cleaning();
            List<String> names = l.waiting().stream().map(SqlDdl.Column::name).toList();
            List<SqlSelect.Projection> columns = names.stream().map(n -> new SqlSelect.Projection(staged(n), n, null))
                    .toList();
            boolean several = l.from() instanceof Source.Files;
            SqlSource came = arrived(l);
            if (several && cleaning.alike()) {
                // rows the same in every column are one whichever files they are of, and that one is the first file's
                came = new SqlSource.Subselect(select(came, null, columns.stream().map(c -> FILE.equals(c.outputName())
                        ? ofFiles(FILE, SqlAgg.Fn.MIN) : c).toList()).withGroupBy(names.stream().filter(n -> !n.equals(FILE)).map(
                                Batch::staged).toList()), "s", null);
            }
            SqlSelect rows = select(came, null, columns);
            String version = cleaning.version();
            if (version == null) {
                rows = several ? rows : rows.withDistinct();
            } else {
                SqlSelect ranked = select(came, null, Stream.concat(columns.stream(), Stream.of(value(HIGHEST,
                        SqlType.Scalar.BIGINT, new SqlExpr.WindowCall(new SqlAgg.RankingFn(SqlAgg.Fn.DENSE_RANK, List.of()),
                                l.once().stream().map(k -> staged(k.name())).toList(), List.of(new SqlSelect.SortKey(
                                        staged(version), false, null, null)), null)))).toList());
                SqlExpr taken = EqSame.ofThePlansOwn(staged(HIGHEST), new SqlExpr.IntLit(1));
                if (cleaning.increasing()) {
                    SqlDdl.Column kept = l.column(version);
                    SqlExpr higher = not(new SqlExpr.Exists(select(read(kept(l), "t"), and(and(among(l, l.key(), open(),
                            arrived(l)), same(l.key())), SqlExpr.Call.of(SqlFn.GREATER_EQUAL, SqlExpr.Column.physical("t",
                                    kept.name(), kept.declaredQuoted()), staged(version))), List.of(one()))));
                    // a row marked deleted ends its key's row whatever its version: one sent again with its mark deletes
                    taken = and(taken, l.change() instanceof Change.Milestoned m && m.deletes() != null
                            ? or(marked(m.deletes()), higher) : higher);
                }
                rows = select(new SqlSource.Subselect(cleaning.alike() && !several ? ranked.withDistinct() : ranked, "s", null), taken,
                        columns);
            }
            write(new SqlDml.InsertSelect(null, l.staged(), NameQuoting.BARE, names, new LinkedHashSet<>(names), rows));
        }

        /** The table {@code l}'s cleaned rows wait in, made as its file is read: before the batch takes its turn, since on
         *  one database the making of a table ends a transaction, and a batch refused after it would keep its number. */
        final void waiting(Landing l) {
            make(temporary(l.staged(), l.waiting()));
        }

        /** A table of the session's own, made. */
        abstract void make(SqlDdl.CreateTable table);

        /** {@code l}'s one file, or its function's rows, have one key in two of them ({@link #twiceAmong}, of several). */
        final Stream<SqlExpr.Case.When> twice(Landing l) {
            if (l.key().isEmpty() || l.from() instanceof Source.Files) {
                return Stream.of();
            }
            SqlSelect twice = select(staged(l), null, List.of(one())).withGroupBy(l.once().stream().map(c -> staged(c.name()))
                    .toList()).withHaving(SqlExpr.Call.of(SqlFn.GREATER, new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(), false,
                            List.of()), new SqlExpr.IntLit(1)));
            // whose rows they are: the file's, by its name; a view's, by its table's
            RaiseKind kind = l.from() instanceof Source.View ? RaiseKind.VIEW_KEY_TWICE : RaiseKind.FILE_KEY_TWICE;
            String whose = l.from() instanceof Source.View ? l.table().table() : l.delivered().name().only();
            return Stream.of(new SqlExpr.Case.When(new SqlExpr.Exists(twice), SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(
                    kind, List.of(text(whose), text(keyed(l)))))));
        }

        /** {@code counts}, with what {@code l}'s file brought counted of the rows that arrived, where they are cleaned: a
         *  delivery brought every row its file has. */
        private Counts ofTheFile(Landing l, Counts counts) {
            return !l.cleaning().ofRows() ? counts : new Counts(cross(counts.from(), tally("f", arrived(l), null,
                    List.of(counted("n")))), inner("f", "n"), counts.inserted(), counts.updated(), counts.terminated());
        }

        /** {@code row} is true of the staged row {@code s}, which is not marked deleted. */
        static SqlExpr held(Change.Milestoned m, SqlExpr row) {
            return m.deletes() == null ? row : and(row, not(marked(m.deletes())));
        }

        /** The staged row {@code s} is marked deleted: its field is one of the values, each read as one of the field's
         *  type. */
        static SqlExpr marked(Protocol.PIngestDeleteIndicator deletes) {
            return SqlExpr.Call.of(SqlFn.COALESCE, deletes.deleteValues().stream().map(v -> EqSame.ofThePlansOwn(staged(
                    deletes.deleteField()), text(v))).reduce(Batch::or).orElseThrow(), new SqlExpr.BoolLit(false));
        }

        /** {@code l}'s file landed before, and a batch since the last time has added or ended a row in its scope: it does not
         *  say whether it comes late or the data has gone back to it. Or its delivery would land nothing, and the model had
         *  it read another way that last time: its rows are not what it says now. Two questions, as not every database asks
         *  one of another table's rows under an "or". */
        private Stream<SqlExpr.Case.When> changedSince(Landing l, Change.Milestoned m) {
            SqlExpr batch = inner("f", "batch");
            SqlExpr added = SqlExpr.Call.of(SqlFn.GREATER, column("t", IngestWords.LAKE_IN_ID), batch);
            SqlExpr ended = and(SqlExpr.Call.of(SqlFn.GREATER_EQUAL, column("t", IngestWords.LAKE_OUT_ID), batch),
                    not(open()));
            SqlExpr readOtherwise = and(not(numbered()), not(EqSame.ofThePlansOwn(inner("f", FILE_READ), text(l.read(m)))));
            Stream<SqlSelect> itsRows = m.dated() == null ? changed(l, m, or(added, ended)) : Stream.of(select(last(l),
                    timeline(l).saysOtherwise(), List.of(one())));
            return Stream.concat(itsRows, Stream.of(select(last(l), readOtherwise, List.of(one()))))
                    .map(q -> new SqlExpr.Case.When(new SqlExpr.Exists(q), SqlExpr.Call.of(SqlFn.ERROR,
                            new SqlExpr.RaiseText(RaiseKind.FILE_LANDED_BEFORE, List.of(text(l.table().table()))))));
        }

        /** {@code l}'s one file, which has rows, landed before in a table that keeps every row of every batch. */
        private SqlExpr.Case.When landedAlready(Landing l) {
            return new SqlExpr.Case.When(and(and(numbered(), hasRows(l)), new SqlExpr.Exists(select(read(metadata, "m"),
                    itsFile(l), List.of(one())))), SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(
                            RaiseKind.FILE_LANDED_ALREADY, List.of(text(l.delivered().name().only()), text(l.table().table())))));
        }

        /** The batch {@code l}'s one file landed in last, as {@code f}. */
        final SqlSource last(Landing l, SqlSelect.Projection... more) {
            return new SqlSource.Subselect(select(read(metadata, "m"), itsFile(l), Stream.concat(Stream.of(value("batch",
                    SqlType.Scalar.BIGINT, column("m", "table_batch_id")), value(FILE_READ, SqlType.Scalar.VARCHAR,
                            member("batch_source_info", FILE_READ))), Stream.of(more)).toList()).withOrderBy(List.of(
                                    SqlSelect.SortKey.desc(column("m", "table_batch_id")))).withLimit(1L), "f", null);
        }

        /** Whether {@code since} is true, after the batch {@link #last}, of a row {@code t} in the scope of {@code l}'s
         *  file: questions, each asked by itself. */
        Stream<SqlSelect> changed(Landing l, Change.Milestoned m, SqlExpr since) {
            return Stream.of(select(cross(last(l), read(kept(l), "t")), inScope(l, m, since), List.of(one())));
        }

        /** The kept row {@code t} is one no batch has ended. */
        static SqlExpr open() {
            return EqSame.ofThePlansOwn(column("t", IngestWords.LAKE_OUT_ID), new SqlExpr.IntLit(IngestWords.OPEN_BATCH_ID));
        }

        /** The kept row {@code t} of {@code l}'s table has a staged one {@code s} where {@code where}. */
        private SqlExpr isStaged(Landing l, SqlExpr where) {
            return new SqlExpr.Exists(select(staged(l), where, List.of(one())));
        }

        /** The staged row {@code s} and the kept one {@code t} have the same {@code columns}, none ever null. */
        static SqlExpr same(List<SqlDdl.Column> columns) {
            return columns.stream().map(c -> EqSame.ofThePlansOwn(staged(c.name()), SqlExpr.Column.physical("t", c.name(),
                    c.declaredQuoted()))).reduce(Batch::and).orElseThrow();
        }

        /** A staged row's column: every database's staging keeps the name's case. */
        static SqlExpr staged(String name) {
            return SqlExpr.Column.physical("s", name, true);
        }

        /** What a batch did to a dataset's table, as legend-engine's loader counts it: the rows its file {@code brought}; a
         *  row whose key it holds again is updated, unless it is just as it was; any other it ends is terminated; the rest of
         *  what it holds is inserted. Each reads the one row of {@code from}. */
        record Counts(SqlSource from, SqlExpr brought, SqlExpr inserted, SqlExpr updated, SqlExpr terminated) {
        }

        /** What this batch will do to {@code l}'s table, counted before the change, from the open rows in its scope and the
         *  staged ones, so a long history costs nothing. */
        final Counts before(Landing l) {
            List<SqlSelect.Projection> brought = new ArrayList<>(List.of(counted("n")));
            SqlExpr n = inner("c", "n");
            if (!(l.change() instanceof Change.Milestoned m)) {
                return new Counts(tally("c", staged(l), null, brought), n, n, none(), none());
            }
            SqlExpr again = inner("k", "again");
            SqlExpr updated = again;
            SqlExpr held = n;
            List<SqlSelect.Projection> kept = new ArrayList<>(List.of(counted("kept"), counted("again", staged(
                    l.key().getFirst().name()))));
            if (m.compares()) {
                kept.add(counted("same", oneWhere(same(List.of(l.column(IngestWords.LAKE_DIGEST))))));
                updated = minus(again, inner("k", "same"));
            }
            if (m.deletes() != null) {
                brought.add(counted("held", oneWhere(not(marked(m.deletes())))));
                held = inner("c", "held");
            }
            SqlSource changes = tally("k", new SqlSource.Join(read(kept(l), "t"), staged(l), SqlSource.Join.Kind.LEFT,
                    held(m, same(l.key()))), inScope(l, m, open()), kept);
            return new Counts(cross(tally("c", staged(l), null, brought), changes), n, minus(held, again), updated,
                    minus(inner("k", "kept"), again));
        }

        /** What a delivery's row of {@link #METADATA} says of {@code l}'s files, as members of an object, put into {@code
         *  said}: their names as they were given, what tells them from others, and who asked. */
        private static void delivered(Landing l, List<SqlExpr> said) {
            said.addAll(List.of(text("file_paths"), new SqlExpr.JsonArray(l.files().stream().map(f -> text(name(f.file())))
                    .toList())));
            l.told().forEach((name, value) -> said.addAll(List.of(text(name), value)));
            said.addAll(List.of(text(LOADED_BY), SqlExpr.Call.of(SqlFn.CURRENT_USER_FN)));
            if (FileColumns.foundOut(l) || !FileColumns.notRead(l).isEmpty()) {
                said.addAll(List.of(text(NOT_READ), notRead(l)));
            }
            SqlDdl.CreateTable unmarked = FileColumns.unmarked(l);
            if (unmarked != null) {
                said.addAll(List.of(text(NO_DELETES), noDeletes(l, unmarked)));
            }
            if (l.change() instanceof Change.Milestoned m) {
                said.addAll(List.of(text(FILE_READ), text(l.read(m))));
            }
            if (l.day() != null) {
                said.addAll(List.of(text(FILE_DAY), text(l.day())));
            }
        }

        /** The dataset's row of this batch: what its rows came from, a file or a function over the batches it read. */
        final void record(Landing l) {
            List<SqlExpr> file = new ArrayList<>();
            switch (l.from()) {
                case Source.Delivered one -> delivered(l, file);
                case Source.Files all -> delivered(l, file);
                case Source.View v -> {
                    file.addAll(List.of(text(FUNCTION), text(v.function()), text(LANDED), text(v.landed()), text(READ),
                            new SqlExpr.JsonObject(Stream.concat(v.reads().stream().flatMap(of -> Stream.of(text(of),
                                    batchRead(of))), v.others().stream().flatMap(o -> Stream.of(text(o.accessPoint()),
                                            new SqlExpr.JsonObject(List.of(text("number"), o.read(l.name(), "number"),
                                                    text("digest"), o.read(l.name(), "digest")))))).toList())));
                    if (asked instanceof Asked.Refresh r && r.ignoresItsBarrier()) {
                        file.addAll(List.of(text(BARRIER_IGNORED), new SqlExpr.BoolLit(true)));
                    }
                }
            }
            List<SqlExpr> more = new ArrayList<>(List.of(text(INGEST), text(ingest), text(DATASET), text(l.table().table())));
            if (l.dated() != null) {
                more.addAll(List.of(text(PERIODS), text(l.timeline(null).way())));
            }
            if (lock.quoting().in() != null) {
                more.addAll(List.of(text(KEY), text(keyText(keyOf(kept(l))))));
            }
            BatchDocument document = asked.document();
            if (document != null) {
                file.addAll(List.of(text(ATTRIBUTES_DIGEST), text(document.digest())));
                more.addAll(List.of(text(IngestDefinition.RECORDED_ATTRIBUTES), new SqlExpr.Cast(text(document.text()),
                        SqlType.Scalar.JSON, SqlExpr.Reason.CARRIER)));
            }
            // a delivery's request; a refresh has none, what it lands being told by its function and what it read
            SqlExpr request = switch (asked) {
                case Asked.Delivery d -> text(d.request());
                case Asked.Refresh r -> new SqlExpr.Cast(new SqlExpr.NullLit(), SqlType.Scalar.VARCHAR, SqlExpr.Reason.CARRIER);
            };
            Counts counts = ofTheFile(l, counts(l));
            List<SqlSelect.Projection> row = List.of(
                    value("table_name", SqlType.Scalar.VARCHAR, text(l.name())),
                    value("batch_start_ts_utc", SqlType.Scalar.TIMESTAMP, time()),
                    value("batch_end_ts_utc", SqlType.Scalar.TIMESTAMP, time()),
                    value("batch_status", SqlType.Scalar.VARCHAR, text("DONE")),
                    value("table_batch_id", SqlType.Scalar.BIGINT, number()),
                    value("ingest_request_id", SqlType.Scalar.VARCHAR, request),
                    value("batch_source_info", SqlType.Scalar.JSON, new SqlExpr.JsonObject(file)),
                    value("additional_metadata", SqlType.Scalar.JSON, new SqlExpr.JsonObject(more)),
                    value("batch_statistics", SqlType.Scalar.JSON, new SqlExpr.JsonObject(List.of(
                            text("incomingRecordCount"), counts.brought(), text("rowsInserted"), counts.inserted(),
                            text("rowsUpdated"), counts.updated(), text("rowsDeleted"), none(), text("rowsTerminated"),
                            counts.terminated()))));
            addToShared(new SqlDml.InsertSelect(metadata.schema(), metadata.table(), metadata.quoting(), row.stream().map(
                    SqlSelect.Projection::outputName).toList(), Set.of(), select(timed(beside(counts.from())), null, row)));
        }

        static SqlExpr none() {
            return new SqlExpr.IntLit(0);
        }

        /** One past the last number in the row {@code l} of {@link #lock}. */
        static SqlExpr next() {
            return SqlExpr.Call.of(SqlFn.PLUS, column("l", "batch_id"), new SqlExpr.IntLit(1));
        }

        static SqlExpr minus(SqlExpr a, SqlExpr b) {
            return SqlExpr.Call.of(SqlFn.MINUS, a, b);
        }

        /** One where {@code where}, else null. */
        static SqlExpr oneWhere(SqlExpr where) {
            return new SqlExpr.Case(List.of(new SqlExpr.Case.When(where, new SqlExpr.IntLit(1))), null,
                    SqlExpr.Reason.OPERATOR);
        }

        /** One row: {@code counts} of the rows of {@code from} where {@code where}. */
        static SqlSource tally(String alias, SqlSource from, @Nullable SqlExpr where, List<SqlSelect.Projection> counts) {
            return new SqlSource.Subselect(select(from, where, counts), alias, null);
        }

        /** How many rows there are, or, of {@code what}, how many have one. */
        static SqlSelect.Projection counted(String name, SqlExpr... what) {
            return value(name, SqlType.Scalar.BIGINT, new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(what), false, List.of()));
        }

        /** What this request's batch did, a row for each dataset, read back from {@link #METADATA}: this one, or the
         *  one that landed it before. A refresh answers each view's last batch, this one or the one it was left at, and
         *  the batch that one read of each ingest. */
        final SqlSelect answer() {
            List<SqlSelect.Projection> did = new ArrayList<>(List.of(
                    value("dataset", SqlType.Scalar.VARCHAR, member("additional_metadata", DATASET)),
                    value("batch", SqlType.Scalar.BIGINT, column("m", "table_batch_id")),
                    value("already_landed", SqlType.Scalar.BOOLEAN, not(numbered())),
                    statistic("incoming", "incomingRecordCount"),
                    statistic("inserted", "rowsInserted"),
                    statistic("updated", "rowsUpdated"),
                    statistic("terminated", "rowsTerminated")));
            SqlExpr its = switch (asked) {
                case Asked.Delivery d -> {
                    if (landings.stream().anyMatch(l -> FileColumns.foundOut(l) || !FileColumns.notRead(l).isEmpty())) {
                        did.add(value("not_read", SqlType.Scalar.VARCHAR, member("batch_source_info", NOT_READ)));
                    }
                    if (landings.stream().anyMatch(l -> FileColumns.unmarked(l) != null)) {
                        did.add(value("no_deletes", SqlType.Scalar.VARCHAR, member("batch_source_info", NO_DELETES)));
                    }
                    yield is("ingest_request_id", d.request());
                }
                case Asked.Refresh r -> {
                    did.add(value(READ, SqlType.Scalar.VARCHAR, new SqlExpr.Case(landings.stream().map(l ->
                            new SqlExpr.Case.When(is("table_name", l.name()), readSaid((Source.View) l.from()))).toList(), null,
                            SqlExpr.Reason.OPERATOR)));
                    yield EqSame.ofThePlansOwn(column("m", "table_batch_id"), new SqlExpr.ScalarSubquery(select(read(metadata,
                            "x"), EqSame.ofThePlansOwn(column("x", "table_name"), column("m", "table_name")), List.of(value(
                                    "last", SqlType.Scalar.BIGINT, new SqlAgg.Reducer(SqlAgg.Fn.MAX, List.of(column("x",
                                            "table_batch_id")), false, List.of()))))));
                }
            };
            SqlSelect landed = select(read(metadata, "m"), and(its, named()), did);
            IngestBarrier barrier = barrier();
            return barrier == null || barrier.atItsBarrier() != DeploymentCommand.AtItsBarrier.WAITS
                    ? landed.withOrderBy(List.of(SqlSelect.SortKey.asc(column("m", "table_name"))))
                    : barrier.answer(landed, waits());
        }

        /** What the row {@code m} of {@link #METADATA} says {@code view}'s batch read, as one text: each ingest and its
         *  batch, {@code md::Ticks 3, md::Views 2}. */
        private static SqlExpr readSaid(Source.View view) {
            List<SqlExpr> said = new ArrayList<>();
            for (String of : view.reads()) {
                said.add(text((said.isEmpty() ? "" : ", ") + of + " "));
                said.add(new SqlExpr.Cast(recordedRead(of), SqlType.Scalar.VARCHAR, SqlExpr.Reason.OPERATOR));
            }
            for (OthersRead other : view.others()) {
                said.add(text((said.isEmpty() ? "" : ", ") + other.accessPoint() + " "));
                said.add(new SqlExpr.Cast(recordedOther(other.accessPoint(), "number", SqlType.Scalar.BIGINT),
                        SqlType.Scalar.VARCHAR, SqlExpr.Reason.OPERATOR));
            }
            return said.isEmpty() ? text("") : SqlExpr.Call.of(SqlFn.CONCAT, said.toArray(SqlExpr[]::new));
        }

        /** The step whose rows are {@link #answer}'s, which {@code sql} gives. */
        static ExecutionPlan.Node answering(SqlSelect answer, ExecutionPlan.Sql sql) {
            // a refresh that waits answers what its views wait for, and says nothing of a view
            boolean waits = answer.outputs().getLast().name().equals(IngestBarrier.WAITS_FOR);
            Type.RelationType schema = new Type.RelationType(answer.outputs().stream().map(c -> new Type.Column(c.name(),
                    c.type() == SqlType.Scalar.VARCHAR ? Type.Primitive.STRING
                            : c.type() == SqlType.Scalar.BOOLEAN ? Type.Primitive.BOOLEAN : Type.Primitive.INTEGER,
                    waits ? Multiplicity.Bounded.ZERO_ONE : Multiplicity.Bounded.ONE)).toList());
            ExecutionPlan.TdsResult.Shape rows = ExecutionPlan.TdsResult.Shape.RELATION;
            return new ExecutionPlan.TdsResult(rows, PlanColumns.of(schema, answer, rows), sql);
        }

        private static SqlSelect.Projection statistic(String name, String statistic) {
            return value(name, SqlType.Scalar.BIGINT, statistic(statistic));
        }

        static SqlExpr statistic(String name) {
            return member("batch_statistics", name, SqlType.Scalar.BIGINT);
        }

        static SqlExpr member(String column, String name) {
            return member(column, name, SqlType.Scalar.VARCHAR);
        }

        /** The member {@code name} of a JSON column of {@link #METADATA}. */
        private static SqlExpr member(String column, String name, SqlType type) {
            return new SqlExpr.Cast(SqlExpr.Call.of(SqlFn.VARIANT_GET, SqlExpr.Column.of("m", column,
                    SqlType.Scalar.JSON, false, OutputCol.Origin.PHYSICAL), text(name)), type, SqlExpr.Reason.CARRIER);
        }

        // ---- the tables

        /** The schema {@code table} is in, or null where its name says none: a catalog has none until one is made. */
        static SqlDdl.@Nullable CreateSchema schemaOf(SqlDdl.CreateTable table) {
            NameQuoting.Catalog in = table.quoting().in();
            String schema = table.schema() != null ? table.schema() : in == null ? null : in.schema();
            return schema == null ? null : new SqlDdl.CreateSchema(schema, table.quoting().schema(), true, in);
        }

        static final SqlDdl.Column LAST = new SqlDdl.Column("batch_id", false, plain(SqlDdl.ColumnType.Kind.BIGINT), true,
                false);

        static SqlDdl.CreateTable metadata(Landing beside) {
            return metadata(beside.table(), beside.beside());
        }

        static SqlDdl.CreateTable metadata(SqlDdl.CreateTable beside, Own own) {
            return own(beside, own.records(), IngestDefinition.BATCH_RECORDS.columns().stream().map(c -> declared(c.name(),
                    com.legend.compiler.element.StoreCompiler.declaredType(c.dataType()), c.primaryKey())).toList());
        }

        /** The table of the days something was said for ({@link Timeline#SAID}), beside {@code l}'s. */
        static SqlDdl.CreateTable said(Landing l) {
            return own(l.table(), l.beside().said(), Timeline.saidColumns());
        }

        /** {@link #said(Landing)}, where one of its datasets has any such day. */
        final Optional<SqlDdl.CreateTable> said() {
            return landings.stream().filter(l -> l.dated() != null).map(l -> l.timeline(null).said()).filter(Objects::nonNull)
                    .findFirst();
        }

        /** {@code table} as a person is told of it. */
        static String written(SqlDdl.CreateTable table) {
            return table.schema() == null ? table.table() : table.schema() + "." + table.table();
        }

        /** A table of lite's own, in the schema of the ingest's tables, {@code beside} one of them: who may write there may
         *  load the ingest. */
        static SqlDdl.CreateTable own(SqlDdl.CreateTable beside, String name, List<SqlDdl.Column> columns) {
            return new SqlDdl.CreateTable(beside.schema(), name, new NameQuoting(beside.quoting().schema(), false,
                    beside.quoting().in()), columns, false, true);
        }

        /** {@code l}'s table as its rows are kept: a milestoned one as the model declares it, every version of a key
         *  beside the others; an appended one with the batch each row came in and the one it went out in after its own
         *  columns, so that one rule reads any table as of a batch, and no key, since a later batch may bring one again. */
        static SqlDdl.CreateTable kept(Landing l) {
            return kept(l.table(), l.change() instanceof Change.Milestoned);
        }

        /** {@link #kept(Landing)}, of {@code table} as the model declares it. */
        static SqlDdl.CreateTable kept(SqlDdl.CreateTable table, boolean milestoned) {
            if (milestoned) {
                return new SqlDdl.CreateTable(table.schema(), table.table(), table.quoting(), table.columns(), false, true);
            }
            List<SqlDdl.Column> columns = new ArrayList<>(table.columns().stream().map(c -> new SqlDdl.Column(c.name(),
                    c.declaredQuoted(), c.type(), c.notNull() || c.primaryKey(), false)).toList());
            for (String batch : IngestWords.BATCHES) {
                columns.add(new SqlDdl.Column(batch, false, plain(SqlDdl.ColumnType.Kind.BIGINT), true, false));
            }
            return new SqlDdl.CreateTable(table.schema(), table.table(), table.quoting(), columns, false, true);
        }

        /** A table of the session's own, by a name of lite's: one made from the dataset's could be longer than a database
         *  keeps. */
        static SqlDdl.CreateTable temporary(String name, List<SqlDdl.Column> columns) {
            return new SqlDdl.CreateTable(null, name, NameQuoting.BARE, columns, true);
        }

        /** The columns of {@code kept}'s key. */
        static List<SqlDdl.Column> keyOf(SqlDdl.CreateTable kept) {
            return kept.columns().stream().filter(SqlDdl.Column::primaryKey).toList();
        }

        /** What stands between two columns of a key's text. */
        static final String BETWEEN = ", ";

        /** The key of {@code columns} as one text, which is another's only where the two are one key: its columns in one
         *  order, each as {@link #inAKey} writes it. */
        static String keyText(List<SqlDdl.Column> columns) {
            return columns.stream().map(Batch::inAKey).sorted().collect(Collectors.joining(BETWEEN));
        }

        /** {@code column}'s name in a key's text: in small letters, since a database takes it in either case, and in quotes,
         *  one within it written twice, so that no name reads as two or as a part of another. */
        static String inAKey(SqlDdl.Column column) {
            return '"' + column.name().toLowerCase(Locale.ROOT).replace("\"", "\"\"") + '"';
        }

        static SqlDdl.Column declared(String name, SqlDdl.ColumnType type, boolean key) {
            return new SqlDdl.Column(name, false, type, key, key);
        }

        static SqlDdl.ColumnType plain(SqlDdl.ColumnType.Kind kind) {
            return new SqlDdl.ColumnType.Plain(kind);
        }

        // ---- the trees

        static SqlSource read(SqlDdl.CreateTable t, String alias) {
            return new SqlSource.Table(t.schema() == null ? t.table() : t.schema() + "." + t.table(), alias, List.of(), false,
                    Map.of(), t.quoting());
        }

        static SqlSource cross(SqlSource a, SqlSource b) {
            return new SqlSource.Join(a, b, SqlSource.Join.Kind.CROSS, null);
        }

        static SqlExpr is(String column, String text) {
            return EqSame.ofThePlansOwn(column("m", column), text(text));
        }

        static SqlSelect select(SqlSource from, @Nullable SqlExpr where, List<SqlSelect.Projection> values) {
            return new SqlSelect(values, false, from, where, List.of(), null, null, List.of(), null, null,
                    values.stream().map(SqlSelect.Projection::out).filter(Objects::nonNull).toList());
        }

        static SqlSelect.Projection value(String name, SqlType type, SqlExpr value) {
            return new SqlSelect.Projection(value, name, new OutputCol(name, type, false));
        }

        static SqlExpr column(String alias, String name) {
            return SqlExpr.Column.physical(alias, name);
        }

        /** A column of the inner query {@code alias}. */
        static SqlExpr inner(String alias, String name) {
            return SqlExpr.Column.derived(alias, name);
        }

        static SqlExpr text(String text) {
            return new SqlExpr.StringLit(text);
        }

        /** {@code rows}, each where {@link #time} can be read beside it. */
        SqlSource timed(SqlSource rows) {
            return rows;
        }

        /** When this batch is recorded: after every earlier batch of its ingest was, since each waits for the one before. */
        SqlExpr time() {
            return SqlExpr.Call.of(SqlFn.CLOCK);
        }

        static SqlExpr not(SqlExpr e) {
            return SqlExpr.Call.of(SqlFn.NOT, e);
        }

        static SqlExpr and(SqlExpr a, SqlExpr b) {
            return SqlExpr.Call.of(SqlFn.AND, a, b);
        }

        static SqlExpr or(SqlExpr a, SqlExpr b) {
            return SqlExpr.Call.of(SqlFn.OR, a, b);
        }

        static SqlSelect.Projection one() {
            return value("one", SqlType.Scalar.BIGINT, new SqlExpr.IntLit(1));
        }
    }

    /** A batch sent a statement at a time, all in one transaction of the program's. */
    static final class InSteps extends Batch {

        /** This batch's number, in a table of the session's own: one row, or none where its request has landed. Every
         *  row a batch writes takes its number from here, so a request that comes again writes none. */
        private static final String NUMBER = "__batch";

        private final LandingInSteps landing;
        private final List<ExecutionPlan.Node> steps = new ArrayList<>();

        /** The last batch of each other ingest a refresh reads, in a table of the session's own: read once, under the
         *  lock, and held for the whole refresh, whatever lands meanwhile. */
        private static final String HELD = "__read";

        /** The number a refresh would have, in a table of the session's own, where its ingest has a barrier: one row, or
         *  none where its views are current. */
        private static final String BEHIND = "__behind";

        /** A view's function's rows, in a table of the session's own, before they are staged as its table's types. */
        private static final String ROWS = "__rows";

        private static final List<SqlDdl.Column> LOCKED = List.of(declared("ingest", plain(SqlDdl.ColumnType.Kind.VARCHAR),
                true), LAST);

        /** {@link Places} as tables: of the session's own, and the one an ingest's last batch is in where {@code on} lands
         *  it. */
        static Places places(BatchLanding on) {
            return new Places() {
                @Override
                SqlSelect batch(@Nullable String of) {
                    return batchHeld(of);
                }

                @Override
                SqlSelect lastRead(SqlDdl.CreateTable metadata, String view, String of) {
                    return Batch.lastRead(metadata, view, of);
                }

                @Override
                SqlDdl.CreateTable lock(SqlDdl.CreateTable beside, String ingest) {
                    return Batch.own(beside, Own.of(on, ingest).lock(), LOCKED);
                }

                @Override
                Places blank() {
                    return this;
                }
            };
        }

        InSteps(Asked asked, LandingInSteps landing, SqlDialect dialect, ExecutionPlan.Target target) {
            super(asked, dialect, target, LOCKED);
            this.landing = landing;
        }

        /** The statement that answers the batch a refresh's statement reads an ingest as of: {@code of}'s last, as
         *  {@link #HELD} holds it; this batch where {@code of} is null, the ingest's own. */
        static SqlSelect batchHeld(@Nullable String of) {
            return of == null ? select(batch(), null, List.of(value("batch_id", SqlType.Scalar.BIGINT, column("b",
                    "batch_id")))) : select(read(temporary(HELD, List.of()), "r"), EqSame.ofThePlansOwn(column("r", "ingest"),
                            text(of)), List.of(value("batch_id", SqlType.Scalar.BIGINT, column("r", "batch_id"))));
        }

        @Override
        List<ExecutionPlan.Node> steps() {
            landing.locks(ingest).forEach(s -> effect("a lock", s));
            steps.add(new ExecutionPlan.Check(PlanMaker.sql(landing.asksFor(needs(landing)), dialect, target)));
            switch (asked) {
                case Asked.Delivery d -> {
                    if (!d.zones().isEmpty()) {
                        steps.add(new ExecutionPlan.Check(PlanMaker.sql(landing.known(d.zones()), dialect, target)));
                    }
                    landings.forEach(this::needs);
                    landings.forEach(this::read);
                    landings.forEach(l -> asDeclared(asKept(l)));
                    takeNumber();
                    landings.forEach(this::land);
                }
                case Asked.Refresh r -> {
                    landings.forEach(l -> asDeclared(asKept(l)));
                    r.read().forEach(this::asDeclared);
                    hold(r);
                    if (readsOthers()) {
                        ddl(OthersRead.READ);
                    }
                    takeNumber();
                    for (Landing l : landings) {
                        compute(l, (Source.View) l.from());
                        land(l);
                    }
                }
            }
            SqlSelect answer = answer();
            uses.of(answer);
            steps.add(answering(answer, PlanMaker.sql(answer, dialect, target)));
            drop(NUMBER);
            if (asked instanceof Asked.Refresh) {
                drop(HELD);
            }
            if (readsOthers()) {
                drop(OthersRead.TABLE);
            }
            if (barrier() != null) {
                drop(BEHIND);
            }
            Stream.of(Stream.of(lock, metadata), said().stream(), landings.stream().map(Batch::kept)).flatMap(s -> s)
                    .forEach(this::joinAfter);
            return steps;
        }

        /** The small files of {@code changed} joined once the batch has landed, where its database leaves that to lite. */
        private void joinAfter(SqlDdl.CreateTable changed) {
            String joining = landing.joining(changed);
            if (joining != null) {
                after.add(new ExecutionPlan.Sequence.Joining(written(changed), new ExecutionPlan.Effect(PlanMaker.text(
                        "small files joined", joining, target), null)));
            }
        }

        /** {@code kept} refused where its columns or its key are not its model's. */
        private void asDeclared(Kept kept) {
            SqlDdl.CreateTable model = modelOf(kept);
            effect("a table's making", landing.modelled(model));
            steps.addAll(asDeclared(landing, dialect, target, kept, model, asked.deployment()));
        }

        /** An empty table of the session's own with the columns of {@code kept}, for {@link #asDeclared}. */
        static SqlDdl.CreateTable modelOf(Kept kept) {
            return temporary("__made", kept.table().columns());
        }

        /** The steps that refuse {@code kept} where it is not as the model declares it ({@link BatchLanding#asDeclared}), last
         *  for what {@code deployment}'s deploy would mend; {@code model} is made by then and goes. */
        static List<ExecutionPlan.Node> asDeclared(LandingInSteps landing, SqlDialect dialect, ExecutionPlan.Target target,
                Kept kept, SqlDdl.CreateTable model, @Nullable String deployment) {
            List<ExecutionPlan.Node> steps = new ArrayList<>();
            if (landing.catalog() != null) {
                steps.add(new ExecutionPlan.Check(PlanMaker.sql(landing.asDeclared(kept.deployed(), model, null), dialect,
                        target)));
                steps.add(new ExecutionPlan.Check(PlanMaker.sql(keyedOtherwise(kept), dialect, target)));
            }
            steps.add(new ExecutionPlan.Check(PlanMaker.sql(landing.asDeclared(kept.deployed(), model, deployment), dialect,
                    target)));
            steps.add(new ExecutionPlan.Effect(PlanMaker.dropping(dialect, model.table(), target), null));
            return steps;
        }

        /** What raises where the last batch of {@code its} table was landed by another key than its own: a table in a catalog
         *  keeps none, and so its record says it ({@link #keyText}). */
        static SqlSelect keyedOtherwise(Kept its) {
            List<SqlDdl.Column> key = keyOf(its.table());
            SqlSource last = new SqlSource.Subselect(select(read(its.records(), "m"), is("table_name", its.name()), List.of(value(KEY,
                    SqlType.Scalar.VARCHAR, SqlExpr.Call.of(SqlFn.COALESCE, member("additional_metadata", KEY), text("")))))
                            .withOrderBy(List.of(SqlSelect.SortKey.desc(column("m", "table_batch_id")))).withLimit(1L), "f", null);
            List<String> ours = its.deployed().ours();
            List<SqlExpr> facts = Stream.of(written(its.table()), key.stream().map(SqlDdl.Column::name).filter(c -> !ours.contains(
                    c)).collect(Collectors.joining(", "))).filter(f -> !f.isEmpty()).map(Batch::text).toList();
            return select(last, not(EqSame.ofThePlansOwn(column("f", KEY), text(keyText(key)))), List.of(value("refused",
                    SqlType.Scalar.VARCHAR, SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.TABLE_KEYED_OTHERWISE,
                            facts)))));
        }

        /** The last batch of each other ingest the views read, held in {@link #HELD}: none yet where it has landed
         *  none. */
        private void hold(Asked.Refresh r) {
            ddl(temporary(HELD, LOCKED));
            for (Held h : r.held()) {
                write(new SqlDml.InsertSelect(null, HELD, NameQuoting.BARE, List.of("ingest", "batch_id"), Set.of(), select(
                        new SqlSource.Dual(), null, List.of(value("ingest", SqlType.Scalar.VARCHAR, text(h.ingest())), value(
                                "batch_id", SqlType.Scalar.BIGINT, SqlExpr.Call.of(SqlFn.COALESCE, new SqlExpr.ScalarSubquery(
                                        select(read(h.lock(), "l"), EqSame.ofThePlansOwn(column("l", "ingest"), text(
                                                h.ingest())), List.of(value("batch_id", SqlType.Scalar.BIGINT, column("l",
                                                        "batch_id"))))), none()))))));
            }
        }

        /** {@code l}'s function's rows staged, as a file's are read: none where the refresh lands nothing. */
        private void compute(Landing l, Source.View view) {
            List<OthersRead> others = askedOf(l);
            SqlQuery rows = others.isEmpty() ? view.rows() : OthersRead.staged(view.rows(), l.own(), others);
            write(new SqlDml.CreateTempTableAs(ROWS, SqlSelect.starOf(new SqlSource.Subselect(rows, "f", null))
                    .withWhere(numbered()), Stream.concat(l.own().stream(), others.isEmpty() ? Stream.of()
                            : OthersRead.beside(others).stream()).map(SqlDdl.Column::name).toList(), false));
            sayOthers(l, ROWS);
            landing.staged(temporary(l.staged(), staging(l)), l.change().compares() ? l.digest() : null, temporary(ROWS,
                    l.own()), l.table().table()).forEach(s -> steps.add(new ExecutionPlan.Effect(PlanMaker.sql(s, dialect,
                            target), null)));
            drop(ROWS);
        }

        @Override
        SqlExpr lastBatch(String of) {
            return new SqlExpr.ScalarSubquery(of.equals(ingest) ? select(read(lock, "l"), ofIngest(), List.of(value(
                    "batch_id", SqlType.Scalar.BIGINT, column("l", "batch_id")))) : batchHeld(of));
        }

        @Override
        SqlExpr batchRead(String of) {
            return of.equals(ingest) ? number() : new SqlExpr.ScalarSubquery(batchHeld(of));
        }

        /** The ingest's next number, taken in its row of {@link #LOCK} and held in {@link #NUMBER}, where this request has
         *  not landed. */
        private void takeNumber() {
            write(new SqlDml.InsertSelect(lock.schema(), lock.table(), lock.quoting(), List.of("ingest", "batch_id"), Set.of(),
                    select(new SqlSource.Dual(), not(new SqlExpr.Exists(select(read(lock, "l"), ofIngest(),
                            List.of(one())))), List.of(value("ingest", SqlType.Scalar.VARCHAR, text(ingest)),
                                    value("batch_id", SqlType.Scalar.BIGINT, none())))));
            refuse(misplaced().toList());
            IngestBarrier barrier = barrier();
            write(new SqlDml.CreateTempTableAs(barrier == null ? NUMBER : BEHIND, select(read(lock, "l"), and(ofIngest(),
                    not(landedAlready())), List.of(value("batch_id", SqlType.Scalar.BIGINT, next())))));
            if (barrier != null) {
                // asked of the row BEHIND has: where it has none, the views are current, nothing is asked. Its limit says
                // that it has one at most, which a database that has not counted a new table's rows does not know
                SqlSource behind = new SqlSource.Subselect(select(read(temporary(BEHIND, List.of()), "q"), null, List.of(value(
                        "batch_id", SqlType.Scalar.BIGINT, column("q", "batch_id")))).withLimit(1L), "q", null);
                write(new SqlDml.CreateTempTableAs(NUMBER, select(behind, barrier.holds(inner("q", "batch_id")), List.of(value(
                        "batch_id", SqlType.Scalar.BIGINT, inner("q", "batch_id"))))));
                if (barrier.atItsBarrier() == DeploymentCommand.AtItsBarrier.REFUSED) {
                    refuse(List.of(barrier.refused(waits())));
                }
            }
            write(new SqlDml.Update(lock.schema(), lock.table(), lock.quoting(), "l", Map.of(), List.of(
                    new SqlDml.Update.Assignment("batch_id", false, next())), and(ofIngest(), numbered())));
        }

        @Override
        SqlExpr waits() {
            return and(not(numbered()), new SqlExpr.Exists(select(read(temporary(BEHIND, List.of()), "q"), null, List.of(
                    one()))));
        }

        private SqlExpr ofIngest() {
            return EqSame.ofThePlansOwn(column("l", "ingest"), text(ingest));
        }

        /** {@code l}'s files read into a table of the session's own. */
        private void read(Landing l) {
            if (l.place() == null) {
                FileColumns.told(l).forEach(this::make);
            }
            if (l.from() instanceof Source.Files all) {
                all.each().forEach(this::read);
                gather(l);
                if (l.cleaning().ofRows()) {
                    waiting(l);
                }
                return;
            }
            if (l.isNothing()) {
                make(temporary(l.arrived(), l.waiting()));
                if (l.cleaning().ofRows() && l.place() == null) {
                    waiting(l);
                }
                return;
            }
            // rows that are cleaned arrive in a table with no key: a key two of them have is no error there
            List<SqlDdl.Column> columns = l.cleaning().ofRows() ? l.brought().stream().map(c -> new SqlDdl.Column(c.name(),
                    c.declaredQuoted(), c.type(), c.notNull(), false)).toList() : staging(l);
            // no database that is sent a batch in steps reads a file by itself
            DataRef file = ((DatasetFile.Handed) l.file()).ref();
            steps.add(LoadPlanner.load(ExecutionPlan.Load.Cadence.AT_STEP, LoadSteps.delivered(file, landing.staging(
                    temporary(l.arrived(), columns), l.change().compares() ? l.digest() : null, asked instanceof Asked.Delivery d && d.byRow()
                            ? landing.byRow(l.delivered()) : l.delivered())), target));
            if (l.cleaning().ofRows() && l.place() == null) {
                waiting(l);
            }
        }

        /** The columns {@code l}'s rows are staged in: its key's sure to hold a value, and an index of it where the
         *  database keeps one, but of one file among several, whose keys are asked of all of them together. */
        private List<SqlDdl.Column> staging(Landing l) {
            return landing.indexesAKey() && l.place() == null ? l.brought() : l.brought().stream().map(c -> new SqlDdl.Column(c.name(),
                    c.declaredQuoted(), c.type(), c.notNull() || c.primaryKey(), false)).toList();
        }

        /** {@code l}'s staged rows put with those its table keeps. */
        private void land(Landing l) {
            if (l.cleaning().ofRows()) {
                clean(l);
            }
            if (l.cleaning().ofRows() || !landing.indexesAKey()) {
                refuse(twice(l).toList());
            }
            refuse(Stream.of(empty(l), missing(l), givenTwice(l), again(l)).flatMap(s -> s).toList());
            twiceAmong(l);
            asSent(l);
            if (l.files().size() > 1) {
                l.files().forEach(f -> drop(f.arrived()));
            }
            keep(l);
            if (l.dated() != null) {
                time(l);
            } else {
                record(l);
                merge(l);
            }
            FileColumns.told(l).forEach(t -> drop(t.table()));
            drop(l.staged());
            if (l.cleaning().ofRows()) {
                drop(l.arrived());
            }
        }

        /** {@code l}'s periods put among those its table keeps, what changes in a table of the session's own. */
        private void time(Landing l) {
            SqlDdl.CreateTable changed = changed(l);
            settle(l.staged());
            make(changed);
            time(l, changed);
            drop(changed.table());
        }

        @Override
        void filled(SqlDdl.CreateTable temporary) {
            settle(temporary.table());
        }

        /** {@code temporary}, just filled, told to the database where it does not count such a table's rows by itself. */
        private void settle(String temporary) {
            landing.counted(temporary(temporary, List.of())).forEach(s -> effect("a table's counting", s));
        }

        @Override
        void make(SqlDdl.CreateTable table) {
            ddl(table);
        }

        @Override
        SqlSource staged(Landing l) {
            return read(temporary(l.place() == null ? l.staged() : l.arrived(), List.of()), "s");
        }

        private static SqlSource batch() {
            return read(temporary(NUMBER, List.of()), "b");
        }

        @Override
        SqlSource beside(SqlSource rows) {
            return cross(rows, batch());
        }

        /** {@inheritDoc} A clock read twice in one statement answers two times: it is read once. */
        @Override
        SqlSource timed(SqlSource rows) {
            return cross(rows, new SqlSource.Subselect(select(new SqlSource.Dual(), null, List.of(value("at",
                    SqlType.Scalar.TIMESTAMP, super.time()))), "w", null));
        }

        @Override
        SqlExpr time() {
            return inner("w", "at");
        }

        @Override
        SqlExpr number() {
            return column("b", "batch_id");
        }

        @Override
        SqlExpr before() {
            return new SqlExpr.ScalarSubquery(select(batch(), null, List.of(value("batch_id", SqlType.Scalar.BIGINT,
                    minus(number(), new SqlExpr.IntLit(1))))));
        }

        @Override
        SqlExpr numbered() {
            return new SqlExpr.Exists(select(batch(), null, List.of(one())));
        }

        @Override
        Counts counts(Landing l) {
            if (l.dated() == null) {
                return before(l);
            }
            return ofPeriods(l);
        }

        private void ddl(SqlDdl statement) {
            effect("a table's making", dialect.render(statement));
        }

        private void drop(String temporary) {
            steps.add(new ExecutionPlan.Effect(PlanMaker.dropping(dialect, temporary, target), null));
        }

        private void effect(String what, String statement) {
            steps.add(new ExecutionPlan.Effect(PlanMaker.text(what, statement, target), null));
        }

        @Override
        void write(SqlDml statement) {
            uses.of(statement);
            steps.add(new ExecutionPlan.Update(PlanMaker.sql(statement, dialect, target), null));
        }

        @Override
        void ask(SqlSelect query) {
            uses.of(query);
            steps.add(new ExecutionPlan.Check(PlanMaker.sql(query, dialect, target)));
        }
    }

    /** A batch sent as one text, after its files. A file that is not compared with the rows its table keeps is read straight
     *  into that table: its rows are then those of this batch. */
    private static final class InOneText extends Batch {

        private final LandingInOneText landing;
        private final List<ExecutionPlan.Node> steps = new ArrayList<>();
        private final List<LandingInOneText.Act> acts = new ArrayList<>();
        private final List<LandingInOneText.Lane> lanes = new ArrayList<>();
        private final List<SqlDml.InsertSelect> shared = new ArrayList<>();

        /** What a refresh holds, by the names its text reads it by; null for a delivery. */
        private final @Nullable InNames names;

        InOneText(Asked asked, LandingInOneText landing, SqlDialect dialect, ExecutionPlan.Target target,
                @Nullable InNames names) {
            super(asked, dialect, target, List.of(LAST));
            this.landing = landing;
            this.names = names;
        }

        /** {@inheritDoc} Its turn is taken as this is asked: the ingest's own last batch is the one before it. */
        @Override
        SqlExpr lastBatch(String of) {
            return of.equals(ingest) ? new SqlExpr.ScalarSubquery(select(read(lock, "l"), null, List.of(value("batch_id",
                    SqlType.Scalar.BIGINT, minus(column("l", "batch_id"), new SqlExpr.IntLit(1)))))) : held(of);
        }

        @Override
        SqlExpr batchRead(String of) {
            return of.equals(ingest) ? number() : held(of);
        }

        /** Whether the views are not current, by its name in the text. */
        private static final SqlExpr.PlanParam BEHIND = InNames.named("b");

        private static SqlSelect zeroOrOne(SqlExpr where) {
            return select(new SqlSource.Dual(), null, List.of(value("one", SqlType.Scalar.BIGINT, new SqlExpr.Case(List.of(
                    new SqlExpr.Case.When(where, new SqlExpr.IntLit(1))), none(), SqlExpr.Reason.OPERATOR))));
        }

        /** Whether the refresh waits, by its name in the text: worked out once, in the batch's turn, which it is asked of
         *  after too. */
        private static final SqlExpr.PlanParam WAITS = InNames.named("w");

        @Override
        SqlExpr waits() {
            return EqSame.ofThePlansOwn(WAITS, new SqlExpr.IntLit(1));
        }

        private SqlExpr held(String of) {
            return Objects.requireNonNull(names).held(of);
        }

        @Override
        List<ExecutionPlan.Node> steps() {
            LoadSteps.Builder entering = new LoadSteps.Builder();
            List<LandingInOneText.Act.Held> held = new ArrayList<>();
            List<LandingInOneText.Lane> before;
            List<LandingInOneText.Lane> asked;
            switch (this.asked) {
                case Asked.Delivery d -> {
                    List<Landing> sent = landings.stream().flatMap(l -> l.files().stream()).filter(l -> !l.isNothing()).toList();
                    List<LoadSteps> files = sent.stream().map(l -> switch (l.file()) {
                        case DatasetFile.Handed handed -> LoadSteps.sent(handed.ref(), landing.place(l.sent()));
                        case DatasetFile.AsText text -> LoadSteps.text(text.ref(), l.put().statement(), l.put().away());
                        case DatasetFile.Located located -> LoadSteps.located(located.at().url(), located.digest(),
                                l.one().format());
                    }).toList();
                    enters(sent.stream().map(Landing::sent).toList(), entering);
                    files.forEach(entering::add);
                    if (!d.zones().isEmpty()) {
                        acts.add(new LandingInOneText.Act.Zones(d.zones()));
                    }
                    lane(0);
                    sent.stream().filter(l -> l.sent().at() != null).forEach(l -> acts.add(new LandingInOneText.Act.Found(l.sent())));
                    lane(lanes.size());
                    int found = sent.stream().anyMatch(l -> l.sent().at() != null) ? lanes.size() : 0;
                    landings.forEach(l -> {
                        needs(l);
                        lane(found);
                    });
                    landings.forEach(l -> {
                        read(l);
                        lane(found);
                    });
                    before = gathered();
                    landings.forEach(l -> {
                        // in the batch's turn: a version that must increase is asked of the rows the table keeps then
                        if (l.cleaning().ofRows()) {
                            clean(l);
                            refuse(twice(l).toList());
                        }
                        refuse(Stream.of(l.waits() ? empty(l) : Stream.<SqlExpr.Case.When>of(), missing(l), givenTwice(l),
                                askedOnceRead(l) ? Stream.<SqlExpr.Case.When>of() : again(l)).flatMap(s -> s).toList());
                        if (l.waits()) {
                            twiceAmong(l);
                            asSent(l);
                            keep(l);
                        }
                        lane(0);
                    });
                    asked = gathered();
                    landings.stream().filter(l -> earliest(l) != null).forEach(l -> held.add(new LandingInOneText.Act.Held(
                            began(l), l.timeline(null).begins(arrived(l)))));
                }
                case Asked.Refresh r -> {
                    enters(List.of(), entering);
                    for (Held h : r.held()) {
                        held.add(new LandingInOneText.Act.Held(Objects.requireNonNull(names).held(h.ingest()), select(read(
                                h.lock(), "l"), null, List.of(value("batch_id", SqlType.Scalar.BIGINT, column("l",
                                        "batch_id"))))));
                    }
                    // making a table ends a transaction: each view's is made before the batch's begins
                    landings.forEach(l -> {
                        if (l.waits()) {
                            acts.add(new LandingInOneText.Act.Waiting(waitingFor(l), l.digest()));
                        }
                        if (l.dated() != null) {
                            make(changed(l));
                        }
                        lane(0);
                    });
                    if (readsOthers()) {
                        make(OthersRead.READ);
                        lane(0);
                    }
                    held.addAll(Objects.requireNonNull(names).read);
                    if (r.barrier() != null) {
                        // whether it is behind first, and the barrier asked only then
                        held.add(new LandingInOneText.Act.Held(BEHIND, zeroOrOne(not(landedAlready()))));
                        held.add(new LandingInOneText.Act.Held(WAITS, zeroOrOne(not(r.barrier().holds(null))), BEHIND));
                    }
                    before = gathered();
                    asked = List.of();
                }
            }
            // the lanes that the first landings are in, by how many those are
            int[] in = new int[landings.size() + 1];
            for (int i = 0; i < landings.size(); i++) {
                Landing l = landings.get(i);
                int after = in[this.asked instanceof Asked.Refresh r ? r.after().get(i) : 0];
                if (!l.others().isEmpty() && !shared.isEmpty()) {
                    // what it reads of another team may stand on a view that landed before it, by that view's batch as it is
                    // recorded: so that is recorded first
                    recorded().forEach(this::write);
                    shared.clear();
                    lane(lanes.size());
                    after = lanes.size();
                }
                land(l);
                lane(after);
                in[i + 1] = lanes.size();
            }

            IngestBarrier barrier = barrier();
            SqlDml turn = new SqlDml.Update(lock.schema(), lock.table(), lock.quoting(), "l", Map.of(), List.of(
                    new SqlDml.Update.Assignment("batch_id", false, next())), null);
            SqlSelect number = select(read(lock, "l"), null, List.of(value("batch_id", SqlType.Scalar.BIGINT, new SqlExpr.Case(
                    Stream.concat(Stream.concat(misplaced(), barrier == null ? Stream.of() : Stream.of(barrier.atItsBarrier()
                            == DeploymentCommand.AtItsBarrier.REFUSED ? barrier.refused(waits())
                                    : new SqlExpr.Case.When(waits(), new SqlExpr.Cast(new SqlExpr.NullLit(),
                                            SqlType.Scalar.BIGINT, SqlExpr.Reason.CARRIER)))), Stream.of(
                                                    new SqlExpr.Case.When(not(landedAlready()), column("l", "batch_id"))))
                            .toList(), null, SqlExpr.Reason.RAISE))));
            SqlSelect answer = answer();
            LoadSteps sent = entering.build();
            if (!sent.isEmpty()) {
                steps.add(LoadPlanner.load(ExecutionPlan.Load.Cadence.AT_STEP, sent, target));
            }
            LandingInOneText.Batch whole = new LandingInOneText.Batch(before, turn, held, number, asked, gathered(), recorded(),
                    answer);
            uses.of(whole);
            steps.add(answering(answer, PlanMaker.sql(landing.whole(whole), dialect, target)));
            return steps;
        }

        /** The session put where the batch's tables are, and in it the places {@code files} are sent to; then each table it
         *  needs asked for. A table whose name says no schema is read where the session is: it is where such tables are kept
         *  where a refresh reads one, wherever its own ingest's are. */
        private void enters(List<LandingInOneText.Sent> files, LoadSteps.Builder entering) {
            List<BatchLanding.Needed> needs = needs(landing);
            BatchLanding.Needed in = needs.stream().anyMatch(n -> n.what().table().schema() == null) ? null : needs.getFirst();
            for (com.legend.sql.dialect.RenderedStatement s : landing.enters(in, files)) {
                if (s.sites().isEmpty()) {
                    entering.statement(s.sql());
                } else {
                    steps.add(new ExecutionPlan.Check(PlanMaker.sql(s, dialect, target)));
                }
            }
            needs.forEach(n -> {
                acts.add(new LandingInOneText.Act.There(n));
                lane(0);
            });
        }

        /** The table of the session's own that {@code l}'s rows wait in, each column named as it is written. */
        private SqlDdl.CreateTable waitingFor(Landing l) {
            List<OthersRead> others = askedOf(l);
            // the row that stands for none has nothing in any of them
            return temporary(l.staged(), Stream.concat(l.brought().stream().map(c -> new SqlDdl.Column(c.name(), true, c.type(),
                    others.isEmpty() && (c.primaryKey() || c.notNull()), false)), others.isEmpty() ? Stream.of()
                            : OthersRead.beside(others).stream()).toList());
        }

        /** What has been added to {@link #acts} since the last lane, as one that waits for the first {@code after}. */
        private void lane(int after) {
            if (!acts.isEmpty()) {
                lanes.add(new LandingInOneText.Lane(acts, after));
                acts.clear();
            }
        }

        /** The lanes since it was last asked. */
        private List<LandingInOneText.Lane> gathered() {
            List<LandingInOneText.Lane> all = List.copyOf(lanes);
            lanes.clear();
            return all;
        }

        /** What is added to each table that the datasets share, as one statement: two at once would wait for each other, or
         *  fail. */
        private List<SqlDml.InsertSelect> recorded() {
            return shared.stream().collect(Collectors.groupingBy(SqlDml.InsertSelect::table, LinkedHashMap::new, Collectors
                    .toList())).values().stream().map(all -> {
                        SqlDml.InsertSelect one = all.getFirst();
                        return all.size() == 1 ? one : new SqlDml.InsertSelect(one.schema(), one.table(), one.quoting(),
                                one.columns(), one.quotedColumns(), SqlUnion.ofBranches(all.stream().map(
                                        SqlDml.InsertSelect::query).toList(), true));
                    }).toList();
        }

        @Override
        void make(SqlDdl.CreateTable table) {
            acts.add(new LandingInOneText.Act.Own(table));
        }

        /** {@code l}'s files checked, and their rows read into the session where they wait there. */
        private void read(Landing l) {
            if (l.place() == null) {
                FileColumns.told(l).forEach(this::make);
            }
            if (l.from() instanceof Source.Files all) {
                together(l, all.each());
                return;
            }
            if (l.isNothing()) {
                make(temporary(l.arrived(), l.waiting()));
                if (l.cleaning().ofRows()) {
                    waiting(l);
                }
                if (l.dated() != null) {
                    make(changed(l));
                }
                return;
            }
            if (l.delivered() instanceof BatchLanding.Delivered.Parquet || l.delivered() instanceof BatchLanding.Delivered.Json
                    || l.delivered() instanceof BatchLanding.Delivered.Csv csv && csv.layout().named()) {
                acts.add(new LandingInOneText.Act.Header(l.sent()));
            }
            if (l.waits()) {
                acts.add(new LandingInOneText.Act.Staged(l.sent(), l.digest()));
                if (!l.cleaning().ofRows()) {
                    refuse(twice(l).toList());
                } else if (l.place() == null) {
                    waiting(l);
                }
            }
            if (l.dated() != null && l.place() == null) {
                make(changed(l));
            }
        }

        /** {@code l}'s {@code files} checked, and read at once into the one table their rows are landed from. */
        private void together(Landing l, List<Landing> files) {
            List<Landing> read = files.stream().filter(f -> !f.isNothing()).toList();
            for (Landing f : read) {
                if (f.delivered() instanceof BatchLanding.Delivered.Parquet) {
                    acts.add(new LandingInOneText.Act.Header(f.sent()));
                }
            }
            if (read.isEmpty()) {
                make(temporary(l.arrived(), l.waiting()));
            } else {
                BatchLanding.Named any = new BatchLanding.Named(files.stream().map(f -> f.delivered().name().only()).toList(),
                        LandingInOneText.Act.Together.ROW);
                acts.add(new LandingInOneText.Act.Together(read.stream().map(Landing::sent).toList(), read.getFirst().delivered()
                        .named(any), temporary(l.arrived(), l.waiting()), l.digest(), FILE));
            }
            if (l.cleaning().ofRows()) {
                waiting(l);
            }
            if (l.dated() != null) {
                make(changed(l));
            }
        }

        /** {@inheritDoc} Its value: the database then leaves alone what ends before it, which it cannot tell of a query's. */
        @Override
        @Nullable SqlExpr earliest(Landing l) {
            return l.dated() == null || l.day() != null || l.from() instanceof Source.View ? null : began(l);
        }

        private static SqlExpr.PlanParam began(Landing l) {
            return new SqlExpr.PlanParam(l.staged() + "_from", SqlExpr.PlanParam.ValueType.OTHER, true, new TypeFact.Typed(
                    SqlType.Scalar.TIMESTAMP, true), null);
        }

        /** Whether {@code l} landed before is asked once its rows are in its table: it is of a file that has some, and one
         *  read straight there has not been read before. */
        private static boolean askedOnceRead(Landing l) {
            return !l.waits() && l.from() instanceof Source.Delivered && l.change() instanceof Change.Append;
        }

        /** {@code l}'s rows of this batch put with those its table keeps: a view's as its function gives them now, after
         *  the views it reads have landed. */
        private void land(Landing l) {
            if (landing.countsBefore()) {
                record(l);
                merge(l);
                return;
            }
            if (l.waits()) {
                if (l.from() instanceof Source.View view) {
                    SqlDdl.CreateTable waiting = waitingFor(l);
                    acts.add(new LandingInOneText.Act.Computed(l.table().table(), l.others().isEmpty() ? view.rows()
                            : OthersRead.staged(view.rows(), l.own(), askedOf(l)), waiting, waiting.columns(), l.digest(),
                            List.of()));
                    sayOthers(l, l.staged());
                    refuse(Stream.concat(twice(l), empty(l)).toList());
                    keep(l);
                }
                if (l.dated() != null) {
                    time(l, changed(l));
                    return;
                }
                merge(l);
            } else {
                acts.add(switch (l.from()) {
                    case Source.Delivered file -> new LandingInOneText.Act.Copied(l.sent(), kept(l), added(l));
                    case Source.Files all -> throw new IllegalStateException("several files wait to be gathered");
                    case Source.View view -> new LandingInOneText.Act.Computed(l.table().table(), view.rows(), kept(l),
                            l.own(), null, added(l));
                });
                refuse(Stream.of(twice(l), empty(l), askedOnceRead(l) ? again(l) : Stream.<SqlExpr.Case.When>of()).flatMap(
                        s -> s).toList());
                asSent(l);
                keep(l);
                if (l.change() instanceof Change.Milestoned m) {
                    close(l, m, openBefore(l));
                }
            }
            record(l);
        }

        @Override
        SqlSource staged(Landing l) {
            if (l.place() != null) {
                SqlSource all = read(temporary(l.gathered(), List.of()), "s");
                return new SqlSource.Subselect(select(all, EqSame.ofThePlansOwn(staged(FILE), new SqlExpr.IntLit(l.place())),
                        l.waiting().stream().map(c -> new SqlSelect.Projection(staged(c.name()), c.name(), null)).toList()), "s",
                        null);
            }
            return l.waits() ? read(temporary(l.staged(), List.of()), "s") : its(l);
        }

        /** {@inheritDoc} A file read straight into its table has put this batch's own rows there, open too. */
        @Override
        SqlExpr openBefore(Landing l) {
            return l.waits() ? open() : and(open(), SqlExpr.Call.of(SqlFn.LESS, column("t", IngestWords.LAKE_IN_ID),
                    number()));
        }

        /** The rows this batch has added to {@code l}'s table, as {@code s}. */
        private SqlSource its(Landing l) {
            return rows(l, EqSame.ofThePlansOwn(column("x", IngestWords.LAKE_IN_ID), number()));
        }

        /** The rows of {@code l}'s table where {@code where}, as {@code s}: each of its own columns by its name in a file, and
         *  the batch it came in. */
        private static SqlSource rows(Landing l, @Nullable SqlExpr where) {
            return new SqlSource.Subselect(select(read(kept(l), "x"), where, Stream.concat(l.own().stream().map(c ->
                    new SqlSelect.Projection(SqlExpr.Column.physical("x", c.name(), c.declaredQuoted()), c.name(), null)),
                    Stream.of(value(IngestWords.LAKE_IN_ID, SqlType.Scalar.BIGINT, column("x", IngestWords.LAKE_IN_ID))))
                    .toList()), "s", null);
        }

        /** {@inheritDoc} A file read straight into its table has not been read as this is asked. The rows its last batch wrote
         *  tell its scope where they are all it brought; where that one compared them and left some as they were, theirs may
         *  be any. */
        @Override
        Stream<SqlSelect> changed(Landing l, Change.Milestoned m, SqlExpr since) {
            if (l.waits() || m.scope().isEmpty()) {
                return super.changed(l, m, since);
            }
            SqlExpr wrote = new SqlExpr.Exists(select(rows(l, null), and(EqSame.ofThePlansOwn(staged(IngestWords.LAKE_IN_ID),
                    inner("f", "batch")), same(l.scope(m))), List.of(one())));
            SqlSource last = last(l, value("left", SqlType.Scalar.BIGINT, minus(minus(statistic("incomingRecordCount"),
                    statistic("rowsInserted")), statistic("rowsUpdated"))));
            return Stream.of(select(cross(last(l), read(kept(l), "t")), and(since, wrote), List.of(one())),
                    select(cross(last, read(kept(l), "t")), and(since, SqlExpr.Call.of(SqlFn.GREATER, inner("f", "left"),
                            none())), List.of(one())));
        }

        /** {@inheritDoc} Where they are closed by the same statement they are open still as it asks: one stays so whose digest
         *  is the staged row's too. */
        @Override
        List<SqlDdl.Column> leftOpenBy(Landing l) {
            return !landing.changesATableAtOnce() ? super.leftOpenBy(l) : Stream.concat(l.key().stream(), Stream.of(l.column(
                    IngestWords.LAKE_DIGEST))).toList();
        }

        /** {@inheritDoc} What the table is sorted by of them, each by itself: it tells the database what files of its own to
         *  leave alone. */
        @Override
        SqlExpr among(Landing l, List<SqlDdl.Column> shared, SqlExpr row, SqlSource rows) {
            return l.laid().stream().filter(p -> shared.contains(p.column())).map(p -> EqSame.ofThePlansOwn(its(p,
                    SqlExpr.Column.physical("t", p.column().name(), p.column().declaredQuoted())), select(rows, null,
                            List.of(new SqlSelect.Projection(its(p, staged(p.column().name())), p.column().name(), null)))))
                    .reduce(row, Batch::and);
        }

        /** {@inheritDoc} As its model has the table sorted, a day's by the time itself last: a file of the database's own
         *  then holds a few of the values, not some of every one. */
        @Override
        List<SqlSelect.SortKey> inOrder(Landing l) {
            List<BatchLanding.Part> by = l.order().isEmpty() ? List.of() : l.laid();
            return Stream.concat(by.stream().map(p -> its(p, staged(p.column().name()))), by.stream().filter(
                    BatchLanding.Part::day).map(p -> staged(p.column().name()))).map(SqlSelect.SortKey::asc).toList();
        }

        private static SqlExpr its(BatchLanding.Part part, SqlExpr value) {
            return part.day() ? new SqlExpr.Cast(value, SqlType.Scalar.DATE, SqlExpr.Reason.OPERATOR) : value;
        }

        @Override
        SqlSource beside(SqlSource rows) {
            return rows;
        }

        @Override
        SqlExpr number() {
            return LandingInOneText.NUMBER;
        }

        @Override
        SqlExpr before() {
            return minus(number(), new SqlExpr.IntLit(1));
        }

        @Override
        SqlExpr numbered() {
            return SqlExpr.Call.of(SqlFn.IS_NOT_NULL, number());
        }

        /** {@inheritDoc} Counted after the change, by what this batch wrote: its number on each row it added, and the one before
         *  on each it ended; or before it, where its database says so ({@link LandingInOneText#countsBefore}). */
        @Override
        Counts counts(Landing l) {
            if (l.dated() != null) {
                return ofPeriods(l);
            }
            if (landing.countsBefore()) {
                return before(l);
            }
            SqlSource brought = tally("c", staged(l), null, List.of(counted("n")));
            SqlExpr n = inner("c", "n");
            if (l.change() instanceof Change.Append) {
                return new Counts(brought, n, n, none(), none());
            }
            SqlSource added = tally("a", its(l), null, List.of(counted("n")));
            SqlSource ended = tally("e", new SqlSource.Join(read(kept(l), "t"), its(l), SqlSource.Join.Kind.LEFT, same(l.key())),
                    EqSame.ofThePlansOwn(column("t", IngestWords.LAKE_OUT_ID), before()), List.of(counted("n"),
                            counted("again", staged(l.key().getFirst().name()))));
            SqlExpr again = inner("e", "again");
            return new Counts(cross(cross(brought, added), ended), n, minus(inner("a", "n"), again), again,
                    minus(inner("e", "n"), again));
        }

        @Override
        void write(SqlDml statement) {
            acts.add(new LandingInOneText.Act.Changed(statement));
        }

        /** {@inheritDoc} Where the database counts what is done, once all of it is. */
        @Override
        void addToShared(SqlDml.InsertSelect rows) {
            if (landing.countsBefore()) {
                write(rows);
            } else {
                shared.add(rows);
            }
        }

        @Override
        void ask(SqlSelect query) {
            acts.add(new LandingInOneText.Act.Asked(query));
        }
    }
}
