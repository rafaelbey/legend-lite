// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.element;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.RelationalArrayRules;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.DatabaseDefinition;
import com.legend.model.DatabaseDefinition.ViewDefinition;
import com.legend.model.FilterMapping;
import com.legend.model.FilterPointer;
import com.legend.model.JoinChainElement;
import com.legend.model.RelationalOperation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A VIEW'S RECORD: the view as its database writes it, read once, before anything translates it. THE one owner of a
 * view's own errors, the ones both upstream compilers refuse whether a mapping or a query reads the view or not
 * (legend-engine's HelperRelationalBuilder.processDatabaseViewSecondPass and legend-pure's ViewProcessing.processView
 * at the pins, and 65 views run through both, 2026-12-19 and 2026-12-20:
 * docs/records/normalizer-on-demand-2026-12-16/probes/engine-compile-tests/view-rules.tsv):
 * <ol>
 *   <li>every column mapping, a name's later mappings among them: the tables and columns it names, the joins it
 *       navigates, legend-engine's rules of an array operation;</li>
 *   <li>the ONE root table ({@link #mainTable});</li>
 *   <li>every group-by key, as a column mapping;</li>
 *   <li>the filter, in the database that is to declare it, and each join it is reached through
 *       ({@link #filter}).</li>
 * </ol>
 * The order is legend-engine's, step by step; inside one operation lite checks its names before its array rules,
 * where legend-engine reports whichever its one walk meets first. Then, for a view that has none of these, the one
 * error of a view that legend-engine raises only when a query runs: a filter that reads a table the view does not
 * join ({@link #tableNotJoined}), which fails no build (check what is asked, the user, 2026-12-20).
 *
 * <p>The view's lift (E.5, {@code normalizer.LiftedViews}) reads the record first and translates a view only when it
 * passes, taking the root table and the filter from here: what the lift then cannot write is a gap of lite's, which
 * fails no build (views follow the edition, the user, 2026-12-19). Until 2026-12-20 the lift found these errors as it
 * translated, so a shape lite cannot write, met first, hid every error after it, and a name the lift never read (a
 * filter reached through joins) was never checked (the second audit of PR #386, M1 and S1); until 2026-12-21 so did
 * the filter's unjoined table (the third audit, S1).
 *
 * <p>{@link #tableOfAnotherDatabase} is legend-pure's rule alone, held by the compile check on its edition and on
 * lite's.
 */
public final class ViewRecord {

    private ViewRecord() {
    }

    /** A table or a view a column reads: the definition itself is its identity, as the upstream compilers compare
     *  the relations they resolved (two schemas may each declare a table of one name), or, where the model declares
     *  none so spelled, the database and the spelling. {@code database} is the one that declares it, null where
     *  none does. */
    private record Relation(Object identity, String name, @Nullable String database, String spelling) {
    }

    /** What a view that passes its record resolved to: the root table as its reference spells it; the filter's
     *  definition, null when the view writes none; and the error of the model that legend-engine raises only when a
     *  query runs ({@link #tableNotJoined}), null when the view has none. The lift translates from the first two; the
     *  third, where there is one, is the view's wall in place of a lift, which fails no build. */
    public record Checked(String mainTable, DatabaseDefinition.@Nullable FilterDefinition filter,
            @Nullable ModelException raisedAtRun) {
    }

    /** The view's own errors, the first as the class comment orders them, of the view {@code owner} names (its
     *  database and its spelling); what the view resolved to when it has none. */
    public static Checked check(ModelBuilder model, ModelBuilder.ViewLift owner, ViewDefinition view) {
        String dbFqn = owner.ownerDb();
        DatabaseDefinition db = model.findDatabase(dbFqn).orElseThrow(() -> new ModelException(
                LegendCompileException.Phase.MODEL, CompileKind.MISSING, List.of("database", dbFqn)));
        String site = "view '" + view.name() + "'";
        for (List<ViewDefinition.ViewColumnMapping> columns : List.of(view.columnMappings(), view.repeated())) {
            for (ViewDefinition.ViewColumnMapping column : columns) {
                operation(db, model, column.expression(), site);
            }
        }
        Relation root = root(model, dbFqn, view);
        for (RelationalOperation key : view.groupByColumns()) {
            operation(db, model, key, site);
        }
        DatabaseDefinition.FilterDefinition filter = filter(model, dbFqn, view);
        return new Checked(root.spelling(), filter,
                filter == null ? null : tableNotJoined(model, owner, view, root, filter));
    }

    /** One operation a view writes: its tables and columns, the joins it navigates, the array rules. */
    private static void operation(DatabaseDefinition db, ModelBuilder model, RelationalOperation op, String site) {
        ModelIntegrity.checkStoreRefs(db, model, op, site);
        for (RelationalOperation o : op.descendants()) {
            if (o instanceof RelationalOperation.JoinNavigation nav) {
                String navDb = databaseOf(nav.databaseName(), db.qualifiedName());
                for (JoinChainElement hop : nav.chain()) {
                    join(model, databaseOf(hop.databaseName(), navDb), hop.joinName());
                }
            }
        }
        RelationalArrayRules.check(op, db.qualifiedName(), model);
    }

    /**
     * THE view's root table, as both upstream compilers find it (their {@code findMainTable}, one algorithm): each
     * column mapping, a name's later ones among them, names at most one root, and the view's root is the one table
     * they name between them.
     * <ul>
     *   <li>a column names its table;</li>
     *   <li>a column reached through joins names the table its chain starts from, walked back from the column's own
     *       table one join at a time, each time to the join's other table;</li>
     *   <li>a function call, a comparison, a logical operation, a null test or a group names the root of its
     *       arguments when they name exactly one between them, counting a table once for each argument that names
     *       it: {@code concat(T.A, T2.B)} names none, and neither does {@code concat(T.A, T.B)};</li>
     *   <li>a literal, a list, a lambda and a join's {@code {target}} name none.</li>
     * </ul>
     * No root at all, or more than one, is the view's error. Returns the root as the reference that named it spells
     * it ({@code T}, {@code SCHEMA.T}), which is what the lift and the lineage name it by.
     */
    public static String mainTable(ModelBuilder model, String dbFqn, ViewDefinition view) {
        return root(model, dbFqn, view).spelling();
    }

    /** {@link #mainTable}'s root itself: the definition found, and the reference's spelling. */
    private static Relation root(ModelBuilder model, String dbFqn, ViewDefinition view) {
        List<Relation> roots = new ArrayList<>();
        for (List<ViewDefinition.ViewColumnMapping> columns : List.of(view.columnMappings(), view.repeated())) {
            for (ViewDefinition.ViewColumnMapping column : columns) {
                List<@Nullable Relation> tables = tablesRootFirst(model, dbFqn, column.expression());
                Relation root = tables.isEmpty() ? null : tables.get(0);
                if (root != null && roots.stream().noneMatch(r -> r.identity() == root.identity())) {
                    roots.add(root);
                }
            }
        }
        if (roots.isEmpty()) {
            throw new ModelException(LegendCompileException.Phase.MODEL, CompileKind.VIEW_NO_MAIN_TABLE,
                    List.of(view.name()));
        }
        if (roots.size() > 1) {
            throw new ModelException(LegendCompileException.Phase.MODEL, CompileKind.VIEW_MAIN_TABLES,
                    List.of(view.name(), String.join(",", roots.stream().map(Relation::name).sorted().toList())));
        }
        return roots.get(0);
    }

    /**
     * The view's filter as a database declares it; null when the view writes none. Looked for in the database the
     * view names for it, the view's own where it names none, and the databases that one includes; then each join the
     * filter is reached through, in the order legend-engine reads them (the filter first). Both upstream compilers
     * refuse a filter or a join no database declares; a filter reached through joins was checked by nothing until
     * 2026-12-20.
     */
    public static DatabaseDefinition.@Nullable FilterDefinition filter(ModelBuilder model, String dbFqn,
            ViewDefinition view) {
        FilterMapping mapping = view.filter();
        if (mapping == null) {
            return null;
        }
        String filterDb = filterDatabase(mapping, dbFqn);
        String name = mapping.filter().name();
        DatabaseDefinition.FilterDefinition found = model.findFilter(filterDb, name).orElseThrow(
                () -> new ModelException(LegendCompileException.Phase.MODEL, CompileKind.VIEW_FILTER_MISSING,
                        List.of(name, com.legend.protocol.Protocol.splitFqn(filterDb)[1])));
        if (mapping instanceof FilterMapping.JoinMediated through) {
            String sourceDb = databaseOf(through.sourceDb(), dbFqn);
            for (JoinChainElement hop : through.joins()) {
                join(model, databaseOf(hop.databaseName(), sourceDb), hop.joinName());
            }
        }
        return found;
    }

    /** The database a view's filter is looked for in: the one its pointer names, the view's own where it names
     *  none. */
    private static String filterDatabase(FilterMapping mapping, String dbFqn) {
        return switch (mapping.filter()) {
            case FilterPointer.Cross cross -> cross.db();
            case FilterPointer.Local local -> dbFqn;
        };
    }

    /**
     * A view whose filter reads a table the view does not join: the error of the model that legend-engine raises only
     * when a query runs ("T2 not found in unionBase, root, subselect", 4.145.0, run 2026-12-20), so it fails no build
     * and stays the view's wall (check what is asked, the user, 2026-12-20: lite's edition refuses it at compile, and
     * every edition the first query that reads the view). Null when the filter reads no such table.
     *
     * <p>A table is named as legend-engine names the tables of a view's filter: by its {@linkplain #plainName plain
     * name}, with no schema and no database ({@link #readOnTheTable}), so a filter on {@code S.T}, or on another
     * database's {@code T}, reads the root of a view on {@code T}. The view joins its root and every table a join it
     * navigates reaches, in a column (each name's first mapping, the columns the view's rows carry) or a group-by key
     * ({@link #reached}). Until 2026-12-21 the record compared the tables' definitions and refused such a filter,
     * which legend-engine reads on the root (the fourth audit of PR #386, M1). Read here, before the lift, so no shape
     * lite cannot write hides it: until 2026-12-21 the lift decided it after it had written the columns' joins, and a
     * join to a view lite cannot lift yet ended it first (the third audit, S1).
     *
     * <p>A filter reached through joins reads the table its joins end at, and no other, the root among them ("T not
     * found in unionBase, root, ...", 4.145.0): legend-engine re-aliases its condition to that table alone.
     *
     * <p>Left to the lift, a shape lite cannot write yet: a filter whose condition navigates a join.
     */
    private static @Nullable ModelException tableNotJoined(ModelBuilder model, ModelBuilder.ViewLift owner,
            ViewDefinition view, Relation root, DatabaseDefinition.FilterDefinition filter) {
        FilterMapping mapping = java.util.Objects.requireNonNull(view.filter(),
                "a filter's definition found for a view that writes no filter");
        if (filter.condition().navigatesJoin()) {
            return null;
        }
        String dbFqn = owner.ownerDb();
        Set<String> joined = new HashSet<>();
        Relation from = root;
        CompileKind notRead = CompileKind.VIEW_TABLE_NOT_JOINED;
        if (mapping instanceof FilterMapping.JoinMediated through) {
            List<@Nullable Relation> reached = reachedBy(model, databaseOf(through.sourceDb(), dbFqn), root,
                    through.joins());
            from = reached.isEmpty() ? null : reached.get(reached.size() - 1);
            notRead = CompileKind.VIEW_FILTER_TABLE_NOT_ITS_JOINS;
            if (from == null) {
                return null;
            }
        } else {
            for (ViewDefinition.ViewColumnMapping column : view.columnMappings()) {
                reached(model, dbFqn, root, column.expression(), joined);
            }
            for (RelationalOperation key : view.groupByColumns()) {
                reached(model, dbFqn, root, key, joined);
            }
        }
        joined.add(plainName(from.spelling()));
        for (RelationalOperation o : filter.condition().descendants()) {
            if (o instanceof RelationalOperation.ColumnRef read && !joined.contains(plainName(read.table()))) {
                return new ModelException(LegendCompileException.Phase.MODEL, notRead,
                        List.of(owner.spelling(), com.legend.compiler.KnowledgeLayer.canonicalTable(read.table()),
                                from.spelling()), dbFqn);
            }
        }
        return null;
    }

    /**
     * Into {@code sink}, the {@linkplain #plainName plain name} of every table a join {@code op} navigates reaches: a
     * navigation's chain walked from {@code start}, a hop at a time to its join's table that is not the one before
     * it ({@link #otherSide}), and a navigation inside its terminal walked from where that chain ends, the table its
     * terminal reads (as {@link #tablesRootFirst} reads it back): T3 of {@code @T_T2 | concat(T2.LABEL, @T2_T3 |
     * T3.LABEL)} is reached from T2. Until 2026-12-21 every navigation was walked from the view's root, so such an
     * inner join named a table the view reaches as one it does not join (the fourth audit of PR #386, S1), and then
     * such a view's filter went unchecked (the fifth audit, M1).
     */
    private static void reached(ModelBuilder model, String db, @Nullable Relation start, RelationalOperation op,
            Set<String> sink) {
        if (op instanceof RelationalOperation.JoinNavigation nav) {
            String navDb = databaseOf(nav.databaseName(), db);
            Relation table = start;
            for (Relation next : reachedBy(model, navDb, start, nav.chain())) {
                table = next;
                if (table != null) {
                    sink.add(plainName(table.spelling()));
                }
            }
            if (nav.terminal() != null) {
                reached(model, navDb, table, nav.terminal(), sink);
            }
            return;
        }
        for (RelationalOperation child : op.children()) {
            reached(model, db, start, child, sink);
        }
    }

    /** The table each join of {@code chain}, walked from {@code start}, reaches; null for a join of no table. */
    private static List<@Nullable Relation> reachedBy(ModelBuilder model, String db, @Nullable Relation start,
            List<JoinChainElement> chain) {
        List<@Nullable Relation> out = new ArrayList<>();
        Relation table = start;
        for (JoinChainElement hop : chain) {
            String hopDb = databaseOf(hop.databaseName(), db);
            table = otherSide(model, hopDb, join(model, hopDb, hop.joinName()), table);
            out.add(table);
        }
        return out;
    }

    /**
     * A filter as legend-engine reads it: a column whose table's {@linkplain #plainName plain name} is that of the
     * table the filter is on (a direct filter's root, the end of the joins another goes through) is read on that
     * table, whatever schema or database it names. legend-engine re-aliases the filter's
     * operation to the root by the root table's name (pureToSQLQuery.pure's applyTypeFilter at the pin, 4.145.0:
     * {@code OldAliasToNewAlias(first=$lastNode.alias.relation->cast(@Table).name, ...)}), and reprocessAliases takes
     * a column whose alias has that name ({@code $o.first == $c.alias.name}); a column's alias is named by its table
     * as written, schema apart (RelationalParseTreeWalker: {@code tableAlias = tablePtr.table};
     * HelperRelationalBuilder: the alias's {@code _name}). A join navigation is left as written, as reprocessAliases
     * leaves one. The lift reads the filter through this, so it reads what {@link #tableNotJoined} counts as the root
     * (until 2026-12-21 it read a table by its spelling: the fourth audit of PR #386, M1).
     */
    public static RelationalOperation readOnTheTable(RelationalOperation condition, String rootSpelling) {
        if (condition instanceof RelationalOperation.ColumnRef column) {
            boolean onTheRoot = namesTheTable(column, rootSpelling);
            boolean spelledSo = column.databaseName() == null && column.table().equals(rootSpelling);
            return onTheRoot && !spelledSo ? new RelationalOperation.ColumnRef(null, rootSpelling, column.column())
                    : column;
        }
        if (condition instanceof RelationalOperation.JoinNavigation) {
            return condition;
        }
        return condition.mapChildren(child -> readOnTheTable(child, rootSpelling));
    }

    /** Whether {@code op} is a column of the table {@code spelling} names, by its {@linkplain #plainName plain name}. */
    public static boolean namesTheTable(RelationalOperation op, String spelling) {
        return op instanceof RelationalOperation.ColumnRef column
                && plainName(column.table()).equals(plainName(spelling));
    }

    /** A table's plain name, as legend-engine names the table of a view filter's column and the root it is read on:
     *  the name as written, with no schema ({@code T} for {@code S.T}, {@code default.T} and {@code T}) and no
     *  database. */
    private static String plainName(String spelling) {
        return simple(spelling);
    }

    /**
     * legend-pure's rule of a view's tables, its edition's and lite's: every table a column names (the root-first
     * list {@link #mainTable} reads) is declared by the view's database or one it includes, and a join's {@code
     * {target}}, which has no table, is none of them (ViewProcessing.validateColumnReferencesOnlyReferToOneDB;
     * legend-engine keeps the check as a TODO and compiles such a view). The refusal, or null. A table the model
     * does not declare is not this rule's to refuse.
     */
    public static @Nullable ModelException tableOfAnotherDatabase(ModelBuilder model, String dbFqn,
            ViewDefinition view) {
        Set<String> owning = new HashSet<>();
        includeClosure(model, dbFqn, owning);
        for (List<ViewDefinition.ViewColumnMapping> columns : List.of(view.columnMappings(), view.repeated())) {
            for (ViewDefinition.ViewColumnMapping column : columns) {
                for (Relation table : tablesRootFirst(model, dbFqn, column.expression())) {
                    if (table == null || table.database() != null && !owning.contains(table.database())) {
                        return new ModelException(LegendCompileException.Phase.MODEL,
                                CompileKind.VIEW_TABLE_OF_ANOTHER_DATABASE,
                                List.of(view.name(), dbFqn, table == null ? "null" : table.name()), dbFqn);
                    }
                }
            }
        }
        return null;
    }

    private static void includeClosure(ModelBuilder model, String dbFqn, Set<String> sink) {
        if (sink.add(dbFqn)) {
            model.findDatabase(dbFqn).ifPresent(db -> db.includes().forEach(inc -> includeClosure(model, inc, sink)));
        }
    }

    /** The tables {@code op} names, its root first: the upstream compilers' {@code findAllTablesRootFirst}. A null
     *  entry is a join's {@code {target}}, or the table of a navigation whose column names none. */
    private static List<@Nullable Relation> tablesRootFirst(ModelBuilder model, String db, RelationalOperation op) {
        List<@Nullable Relation> out = new ArrayList<>();
        switch (op) {
            case RelationalOperation.ColumnRef column ->
                    out.add(relation(model, databaseOf(column.databaseName(), db), column.table()));
            case RelationalOperation.TargetColumnRef target -> out.add(null);
            case RelationalOperation.JoinNavigation nav -> {
                String navDb = databaseOf(nav.databaseName(), db);
                Relation table = null;
                if (nav.terminal() != null) {
                    List<@Nullable Relation> terminal = tablesRootFirst(model, navDb, nav.terminal());
                    table = terminal.isEmpty() ? null : terminal.get(0);
                }
                List<@Nullable Relation> walk = new ArrayList<>();
                walk.add(table);
                for (int i = nav.chain().size() - 1; i >= 0; i--) {
                    JoinChainElement hop = nav.chain().get(i);
                    String hopDb = databaseOf(hop.databaseName(), navDb);
                    table = otherSide(model, hopDb, join(model, hopDb, hop.joinName()), table);
                    walk.add(table);
                }
                Collections.reverse(walk);
                out.addAll(walk);
            }
            case RelationalOperation.FunctionCall call -> ofArguments(model, db, op, out);
            case RelationalOperation.Comparison comparison -> ofArguments(model, db, op, out);
            case RelationalOperation.BooleanOp logical -> ofArguments(model, db, op, out);
            case RelationalOperation.IsNull test -> ofArguments(model, db, op, out);
            case RelationalOperation.IsNotNull test -> ofArguments(model, db, op, out);
            case RelationalOperation.Group group -> ofArguments(model, db, op, out);
            case RelationalOperation.Literal literal -> { }
            case RelationalOperation.ArrayLiteral list -> { }
            case RelationalOperation.Lambda lambda -> { }
            case RelationalOperation.LambdaParam parameter -> { }
        }
        // distinct, the first of each kept
        List<@Nullable Relation> distinct = new ArrayList<>(out.size());
        for (Relation r : out) {
            if (distinct.stream().noneMatch(d -> same(d, r))) {
                distinct.add(r);
            }
        }
        return distinct;
    }

    /** A function's root: its arguments' tables, when there is exactly one between them. */
    private static void ofArguments(ModelBuilder model, String db, RelationalOperation op,
            List<@Nullable Relation> out) {
        List<@Nullable Relation> named = new ArrayList<>();
        for (RelationalOperation argument : op.children()) {
            named.addAll(tablesRootFirst(model, db, argument));
        }
        if (named.size() == 1) {
            out.add(named.get(0));
        }
    }

    /** The table of {@code join} that is not {@code table}: the first its condition names unless that is {@code
     *  table}, then the second, which in a self join is the same table (the upstream walk's {@code target != first ?
     *  first : second} over the join's tables in the order its condition names them). */
    private static @Nullable Relation otherSide(ModelBuilder model, String joinDb,
            DatabaseDefinition.JoinDefinition join, @Nullable Relation table) {
        List<Relation> sides = new ArrayList<>(2);
        sides(model, joinDb, join.operation(), sides);
        if (sides.isEmpty()) {
            // a join of no table is the database's own error, refused where its joins are checked
            return null;
        }
        Relation first = sides.get(0);
        return !same(table, first) ? first : sides.size() > 1 ? sides.get(1) : first;
    }

    /** The tables a join's condition names, in the order it names them, outside any navigation in it. */
    private static void sides(ModelBuilder model, String db, RelationalOperation op, List<Relation> sink) {
        if (op instanceof RelationalOperation.ColumnRef column) {
            Relation side = relation(model, databaseOf(column.databaseName(), db), column.table());
            if (sink.stream().noneMatch(s -> s.identity() == side.identity())) {
                sink.add(side);
            }
        } else if (!(op instanceof RelationalOperation.JoinNavigation)) {
            for (RelationalOperation child : op.children()) {
                sides(model, db, child, sink);
            }
        }
    }

    private static boolean same(@Nullable Relation a, @Nullable Relation b) {
        return a == null ? b == null : b != null && a.identity() == b.identity();
    }

    private static Relation relation(ModelBuilder model, String db, String spelling) {
        var table = model.findTableDefinition(db, spelling);
        if (table.isPresent()) {
            return new Relation(table.get(), simple(table.get().name()), tableOwner(model, db, spelling,
                    new HashSet<>()), spelling);
        }
        var view = model.findView(db, spelling);
        if (view.isPresent()) {
            return new Relation(view.get(), simple(view.get().name()),
                    model.viewLift(db, spelling).map(ModelBuilder.ViewLift::ownerDb).orElse(null), spelling);
        }
        return new Relation((db + "|" + spelling).intern(), simple(spelling), null, spelling);
    }

    /** The database of {@code db}'s include closure that itself declares the table, own first. */
    private static @Nullable String tableOwner(ModelBuilder model, String db, String spelling, Set<String> seen) {
        if (!seen.add(db)) {
            return null;
        }
        if (model.findOwnTableDefinition(db, spelling).isPresent()) {
            return db;
        }
        DatabaseDefinition definition = model.findDatabase(db).orElse(null);
        if (definition != null) {
            for (String include : definition.includes()) {
                String owner = tableOwner(model, include, spelling, seen);
                if (owner != null) {
                    return owner;
                }
            }
        }
        return null;
    }

    private static DatabaseDefinition.JoinDefinition join(ModelBuilder model, String db, String name) {
        return model.findJoin(db, name).orElseThrow(() -> new ModelException(LegendCompileException.Phase.MODEL,
                CompileKind.VIEW_JOIN_MISSING, List.of(name, com.legend.protocol.Protocol.splitFqn(db)[1])));
    }

    private static String databaseOf(@Nullable String written, String enclosing) {
        return written != null && !written.isEmpty() ? written : enclosing;
    }

    private static String simple(String name) {
        return name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : name;
    }
}
