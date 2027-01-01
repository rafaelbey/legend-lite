// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.builtin.DynaFn;
import com.legend.builtin.Pure;
import com.legend.error.CatalogFeature;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.ClassMapping;
import com.legend.model.DatabaseDefinition;
import com.legend.model.PropertyMapping;
import com.legend.model.RelationalOperation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;

/**
 * ~groupBy synthesis (doc §5.3.5) + stage 2: class-typed Join PMs on a
 * grouped set navigate the GROUPED relation on its key columns. Split
 * from MappingNormalizer (file-size seam, audit-19 window).
 */
final class GroupBySynthesis {

    private GroupBySynthesis() {
    }

    /** The columns of the grouped row: each key's, by its place, and the one each property's line reads. */
    record Columns(List<String> keys, Map<String, String> read) {
    }

    /** The first line that is a key's operation names its column, and every other line that is reads the same one; an
     *  aggregate has a column of its own name. A line that is neither a key nor an aggregate has none: legend-engine
     *  compiles the mapping, and a query that reads the property fails; here the typer refuses the property. */
    static Columns columnsOf(ClassMapping.Relational rcm) {
        List<RelationalOperation> keyOps = rcm.groupBy();
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (PropertyMapping pm : rcm.propertyMappings()) {
            names.add(pm.propertyName());
        }
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < keyOps.size(); i++) {
            String base = keyBaseName(keyOps.get(i));
            keys.add(fresh(base != null ? "k" + i + "__" + base : "k" + i, names));
        }
        Set<Integer> named = new HashSet<>();
        Map<String, String> read = new LinkedHashMap<>();
        for (PropertyMapping pm : rcm.propertyMappings()) {
            if (isAggregatePm(pm)) {
                read.put(pm.propertyName(), pm.propertyName());
                continue;
            }
            RelationalOperation line = pm instanceof PropertyMapping.Join ? null : pmAsRelationalOp(pm);
            int key = -1;
            for (int i = 0; line != null && i < keyOps.size(); i++) {
                if (groupByOpsMatch(line, keyOps.get(i)) && (key < 0 || named.contains(key) && !named.contains(i))) {
                    key = i;
                }
            }
            if (key >= 0) {
                if (named.add(key)) {
                    keys.set(key, pm.propertyName());
                }
                read.put(pm.propertyName(), keys.get(key));
            }
        }
        return new Columns(keys, read);
    }

    /**
     * The grouped relation's OUTPUT name for each ColumnRef ~groupBy key
     * of the main table — the SAME naming applyGroupBy projects (a key a
     * non-aggregate PM claims takes the PM's name; unclaimed keys are
     * {@code k<i>__<base>}). Only plain column keys are navigable.
     */
    static Map<String, String> groupedKeyColumnNames(
            ClassMapping.Relational rcm, String mainTable) {
        List<RelationalOperation> keyOps = rcm.groupBy();
        List<String> keyNames = columnsOf(rcm).keys();
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < keyOps.size(); i++) {
            if (keyOps.get(i) instanceof RelationalOperation.ColumnRef cr
                    && (cr.table() == null || cr.table().equals(mainTable))) {
                out.put(cr.column(), keyNames.get(i));
            }
        }
        return out;
    }

    /** The condition {@code on} of a link of a grouped set, over the grouped rows: a column of the set's {@code table}
     *  is read by the name its key has in them. Each is one ({@link #requireKeys}). */
    static RelationalOperation overKeys(RelationalOperation on, String table, Map<String, String> keys) {
        return on instanceof RelationalOperation.ColumnRef c && isOf(c, table)
                ? new RelationalOperation.ColumnRef(c.databaseName(), c.table(),
                        Objects.requireNonNull(keys.get(c.column()), "a key of the group"))
                : on.mapChildren(o -> overKeys(o, table, keys));
    }

    /** The refusal of the link {@code property} of a grouped set, which is not one join to one set. */
    static UnsupportedMappingException notOneLink(String property, ResolvedMapping md) {
        return new UnsupportedMappingException("~groupBy Join PM '" + property
                + "' did not emit a single navigate step; mapping=" + md.qualifiedName());
    }

    /** Refuses the link {@code property} of a grouped set, on the condition {@code on}, unless every column that reads
     *  of the set's {@code table} is a key: the grouped rows hold no other. */
    static void requireKeys(RelationalOperation on, String table, Map<String, String> keys, String property,
            ResolvedMapping md) {
        if (on instanceof RelationalOperation.ColumnRef c && isOf(c, table) && !keys.containsKey(c.column())) {
            throw new UnsupportedMappingException("~groupBy Join PM '" + property + "' joins on column '" + c.column()
                    + "', which is not a ~groupBy key — a grouped set cannot be navigated on a non-key; mapping="
                    + md.qualifiedName());
        }
        on.mapChildren(o -> {
            requireKeys(o, table, keys, property, md);
            return o;
        });
    }

    private static boolean isOf(RelationalOperation.ColumnRef column, String table) {
        return MappingNormalizer.canonicalTable(column.table()).equals(table);
    }

    /** {@code source} grouped by the set's keys, with a column for each aggregate. {@code unwritten} is told of a line
     *  lite cannot write over a group, whose property has no column. */
    static TypedSpec applyGroupBy(Pipeline p, ClassMapping.Relational rcm, ResolvedMapping md,
                                BiConsumer<PropertyMapping, UnsupportedMappingException> unwritten) {
        Columns columns = columnsOf(rcm);
        p.groupedColumns.putAll(columns.read());
        List<PropertyMapping> aggPms = new ArrayList<>();
        for (PropertyMapping pm : rcm.propertyMappings()) {
            if (isAggregatePm(pm)) {
                aggPms.add(pm);
            } else if (!(pm instanceof PropertyMapping.Join) && pmAsRelationalOp(pm) == null) {
                unwritten.accept(pm, new UnsupportedMappingException(
                        CatalogFeature.GROUP_BY, "PropertyMapping '" + pm.getClass().getSimpleName()
                      + "' for property '" + pm.propertyName()
                      + "' is not supported under ~groupBy (only a column, an expression, a join's column, an "
                      + "enumeration of one, and an aggregate are). Mapping=" + md.qualifiedName()));
            }
        }
        // the mapped TABLE's rows are grouped by key EXPRESSIONS: the
        // internal-desugar identity (Pure.Lite.GROUP_BY_COMPUTED_KEYS —
        // upstream's relation groupBy takes bare column names; batch 5 leg 5d)
        return p.b.groupBy(p.rows(), "row", row -> {
            RelOpTranslator over = p.over(row);
            List<BodyBuilder.Column> keys = new ArrayList<>(rcm.groupBy().size());
            for (int i = 0; i < rcm.groupBy().size(); i++) {
                keys.add(new BodyBuilder.Column(columns.keys().get(i), over.translate(rcm.groupBy().get(i))));
            }
            List<BodyBuilder.Aggregate> aggregates = new ArrayList<>(aggPms.size());
            for (PropertyMapping pm : aggPms) {
                try {
                    aggregates.add(aggregate(p.b, pm.propertyName(), (RelationalOperation.FunctionCall)
                            Objects.requireNonNull(pmAsRelationalOp(pm)), over, false));
                } catch (UnsupportedMappingException gap) {
                    unwritten.accept(pm, gap);
                }
            }
            return new BodyBuilder.Grouping(keys, aggregates);
        });
    }

    /** The aggregate column {@code name}: the value of each row that {@code call} reduces, and the reduction, which the
     *  dynafunction's pure passthrough makes. A {@code distinct} the call takes is of the group's values, no row's;
     *  what it takes besides is the same for every row. {@code one}: the column is declared {@code [1]}. */
    private static BodyBuilder.Aggregate aggregate(BodyBuilder b, String name, RelationalOperation.FunctionCall call,
            RelOpTranslator over, boolean one) {
        RelationalOperation of = call.args().get(0);
        boolean distinct = of instanceof RelationalOperation.FunctionCall inner && isDistinct(inner);
        if (distinct) {
            of = ((RelationalOperation.FunctionCall) of).args().get(0);
        }
        if (isDistinct(call) || aggregates(of)) {
            throw new UnsupportedMappingException(CatalogFeature.GROUP_BY, "column '" + name + "' "
                    + (isDistinct(call) ? "is the distinct values of a group, which no function reduces to one"
                            : "aggregates an aggregate") + ": not supported yet");
        }
        List<TypedSpec> besides = new ArrayList<>(call.args().size() - 1);
        for (RelationalOperation beside : call.args().subList(1, call.args().size())) {
            if (readsARow(beside)) {
                throw new UnsupportedMappingException(CatalogFeature.GROUP_BY, "column '" + name + "' aggregates two"
                        + " columns together ('" + call.name() + "'): not supported yet");
            }
            besides.add(over.translate(beside));
        }
        return new BodyBuilder.Aggregate(name, over.translate(of), values -> {
            List<TypedSpec> taken = new ArrayList<>(call.args().size());
            taken.add(distinct ? b.distinct(values) : values);
            taken.addAll(besides);
            TypedSpec reduced = b.call(RelOpTranslator.dynaFnName(call), taken);
            return one ? b.one(reduced) : reduced;
        });
    }

    private static boolean isDistinct(RelationalOperation.FunctionCall call) {
        return call.args().size() == 1 && RelOpTranslator.dyna(call) == DynaFn.DISTINCT;
    }

    private static boolean readsARow(RelationalOperation op) {
        for (RelationalOperation part : op.descendants()) {
            if (part instanceof RelationalOperation.ColumnRef || part instanceof RelationalOperation.JoinNavigation) {
                return true;
            }
        }
        return false;
    }

    /** Whether each row of a view is of a group of its table's rows: it has keys, or a column aggregates without. */
    static boolean groups(DatabaseDefinition.ViewDefinition view) {
        if (!view.groupByColumns().isEmpty()) {
            return true;
        }
        for (DatabaseDefinition.ViewDefinition.ViewColumnMapping column : view.columnMappings()) {
            if (!(column.expression() instanceof RelationalOperation.ColumnRef) && aggregates(column.expression())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The rows of a view that {@link #groups}, of {@code source}'s: by the view's keys, or all as one group. A key and
     * a reduction are columns of the grouped relation. A column worked out from them, {@code plus(max(T.X), 1)}, is
     * projected over it, as SQL computes it from the group. A column that reads a row's value and no aggregate, in a
     * view with keys, is any row's of the group, as H2 1.x answers it. {@code ones}: the columns declared {@code [1]}.
     */
    static TypedSpec viewRows(Pipeline vp, TypedSpec source, java.util.function.Function<TypedSpec, RelOpTranslator> reading,
            DatabaseDefinition.ViewDefinition view, String viewName, Set<String> ones) {
        BodyBuilder b = vp.b;
        List<DatabaseDefinition.ViewDefinition.ViewColumnMapping> columns = view.columnMappings();
        List<RelationalOperation> keys = view.groupByColumns();
        // the columns worked out from a group's keys and reductions, as read from the grouped relation
        RelationalOperation[] workedOut = new RelationalOperation[columns.size()];
        boolean[] projected = {false};
        java.util.function.Function<TypedSpec, BodyBuilder.Grouping> grouping = row -> {
            RelOpTranslator over = reading.apply(row);
            Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (DatabaseDefinition.ViewDefinition.ViewColumnMapping column : columns) {
                names.add(column.name());
            }
            String[] keyNames = new String[keys.size()];
            List<BodyBuilder.Column> keyCols = new ArrayList<>();
            List<BodyBuilder.Aggregate> aggregates = new ArrayList<>();
            for (int i = 0; i < columns.size(); i++) {
                String name = columns.get(i).name();
                RelationalOperation op = columns.get(i).expression();
                if (op instanceof RelationalOperation.FunctionCall call
                        && (reducesRows(call) || !keys.isEmpty() && isGroupReducer(call) && !aggregates(call))) {
                    aggregates.add(aggregate(b, name, call, over, ones.contains(name)));
                    continue;
                }
                int key = 0;
                while (key < keyNames.length && !(keyNames[key] == null && groupByOpsMatch(op, keys.get(key)))) {
                    key++;
                }
                if (key == keyNames.length && (keys.isEmpty() || aggregates(op))) {
                    workedOut[i] = op;
                    projected[0] = true;
                    continue;
                }
                TypedSpec value = over.value(op);
                if (key < keyNames.length) {
                    keyNames[key] = name;
                    keyCols.add(new BodyBuilder.Column(name, ViewRelation.declaredOne(b, ones, name, value)));
                } else if (RelOpTranslator.isNull(op)) {
                    // absent in every row: one more key that parts no group
                    keyCols.add(new BodyBuilder.Column(name, value));
                } else {
                    aggregates.add(new BodyBuilder.Aggregate(name, value,
                            values -> ViewRelation.declaredOne(b, ones, name, b.call("first", values))));
                }
            }
            for (int i = 0; i < keyNames.length; i++) {
                if (keyNames[i] == null) {
                    // a key the view does not show: the grouping stays exact, and rows that differ in it alone are the
                    // view's own, which its ~distinct makes one
                    String name = fresh("k" + i, names);
                    keyNames[i] = name;
                    keyCols.add(new BodyBuilder.Column(name, over.translate(keys.get(i))));
                    projected[0] |= view.distinct();
                }
            }
            for (int i = 0; i < workedOut.length; i++) {
                RelationalOperation op = workedOut[i];
                if (op != null) {
                    workedOut[i] = overGroup(op, columns.get(i).name(), viewName, keys, keyNames, call -> {
                        String own = fresh("a" + aggregates.size(), names);
                        aggregates.add(aggregate(b, own, call, over, false));
                        return own;
                    });
                }
            }
            return new BodyBuilder.Grouping(keyCols, aggregates);
        };
        // grouped by key EXPRESSIONS: the internal-desugar identity, as a set's rows are ({@link #applyGroupBy})
        TypedSpec rows = keys.isEmpty() ? b.aggregate(source, "vr", row -> grouping.apply(row).aggregates())
                : b.groupBy(source, "vr", grouping);
        if (!projected[0]) {
            return rows;
        }
        return b.project(rows, "vd", group -> {
            RelOpTranslator over = new RelOpTranslator(b, Map.of(viewName, group), null, group,
                    RelOpTranslator.PipelineView.outside(false, vp.names));
            List<BodyBuilder.Column> shown = new ArrayList<>(columns.size());
            for (int i = 0; i < workedOut.length; i++) {
                String name = columns.get(i).name();
                shown.add(new BodyBuilder.Column(name, workedOut[i] == null ? b.read(group, name)
                        : ViewRelation.declaredOne(b, ones, name, over.value(workedOut[i]))));
            }
            return shown;
        });
    }

    /** {@code name}, or the first like it that none of {@code taken} is, compared as a database does: {@code A1} and
     *  {@code a1} are one name. */
    private static String fresh(String name, Set<String> taken) {
        String own = name;
        while (!taken.add(own)) {
            own += "_";
        }
        return own;
    }

    /** {@code op} over the rows of a group: each part the group has a value of, a key or a reduction, is the column of
     *  the grouped relation that holds it. */
    private static RelationalOperation overGroup(RelationalOperation op, String column, String view,
            List<RelationalOperation> keys, String[] keyNames,
            java.util.function.Function<RelationalOperation.FunctionCall, String> reduction) {
        for (int i = 0; i < keyNames.length; i++) {
            if (groupByOpsMatch(op, keys.get(i))) {
                return new RelationalOperation.ColumnRef(null, view, keyNames[i]);
            }
        }
        if (op instanceof RelationalOperation.FunctionCall call && reducesRows(call)) {
            return new RelationalOperation.ColumnRef(null, view, reduction.apply(call));
        }
        if (op instanceof RelationalOperation.ColumnRef || op instanceof RelationalOperation.JoinNavigation) {
            throw new UnsupportedMappingException(CatalogFeature.GROUP_BY, "column '" + column + "' of view '" + view
                    + "' reads a row's value where the view's rows are groups: it is neither aggregated nor one of the"
                    + " view's ~groupBy columns, so a group has no one value of it");
        }
        return op.mapChildren(x -> overGroup(x, column, view, keys, keyNames, reduction));
    }

    /**
     * Is this mapping/view column expression a REDUCTION of the group — a
     * one-argument call of an engine dynafunction that passes through to a
     * pure function consuming a COLLECTION ({@code sum(Number[*])},
     * {@code count(Any[*])}, {@code average}, {@code min}/{@code max},
     * {@code first} …)? The engine itself decides nothing here (it emits the
     * SQL verbatim and the database aggregates); this platform's {@code ~groupBy}
     * decomposition needs the fact, and reads it from the two registries — the
     * dynafunction registry for the name, the catalog for the shape — instead of
     * a hand list (the 2026-09-11 audit found that list carrying {@code avg} and
     * {@code stdDev}, neither an engine dynafunction).
     */
    static boolean isGroupReducer(RelationalOperation.FunctionCall fc) {
        return fc.args().size() == 1 && DynaFn.of(fc.name()).filter(GroupBySynthesis::takesACollection).isPresent();
    }

    /** What the engine writes over one row's values, though the Pure function of the name takes a collection. */
    private static final Set<DynaFn> OF_ONE_ROW = Set.of(DynaFn.AND, DynaFn.CAST, DynaFn.CONTAINS, DynaFn.EQUAL,
            DynaFn.EXISTS, DynaFn.GREATEST, DynaFn.HASH_CODE, DynaFn.IS_EMPTY, DynaFn.IS_NOT_EMPTY, DynaFn.LEAST,
            DynaFn.MINUS, DynaFn.OR, DynaFn.PLUS, DynaFn.TIMES, DynaFn.TO_ONE, DynaFn.TO_VARIANT);

    /**
     * Whether {@code op} holds, at any depth, a call the database reduces rows by ({@code sum(T.X)},
     * {@code joinStrings(T.X, ',')}): its value is then no one row's, in a view with a {@code ~groupBy} or without.
     */
    static boolean aggregates(RelationalOperation op) {
        for (RelationalOperation part : op.descendants()) {
            if (part instanceof RelationalOperation.FunctionCall call && reducesRows(call)) {
                return true;
            }
        }
        return false;
    }

    /** {@code max} of one value is the group's, of two the greater of a row's; of a written array, that array's. */
    private static boolean reducesRows(RelationalOperation.FunctionCall call) {
        List<RelationalOperation> args = call.args();
        if (!args.isEmpty() && args.get(0) instanceof RelationalOperation.ArrayLiteral) {
            return false;
        }
        return DynaFn.of(call.name()).filter(fn -> takesACollection(fn) && !OF_ONE_ROW.contains(fn)
                && !(args.size() > 1 && (fn == DynaFn.MAX || fn == DynaFn.MIN))).isPresent();
    }

    private static boolean takesACollection(DynaFn fn) {
        if (fn.resolution() != DynaFn.Resolution.PURE) {
            return false;
        }
        for (String fqn : fn.fqns()) {
            for (var native_ : Pure.nativeFunctionsAt(fqn)) {
                if (!native_.parameters().isEmpty()
                        && isCollection(native_.parameters().get(0).multiplicity())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isCollection(com.legend.protocol.Multiplicity m) {
        return !(m instanceof com.legend.protocol.Multiplicity.Concrete c)
                || c.upperBound() == null || c.upperBound() > 1;
    }


    static boolean isAggregatePm(PropertyMapping pm) {
        return pmAsRelationalOp(pm) instanceof RelationalOperation.FunctionCall fc && isGroupReducer(fc);
    }

    static @com.legend.base.Nullable RelationalOperation pmAsRelationalOp(PropertyMapping pm) {
        if (pm instanceof PropertyMapping.Column col) {
            return new RelationalOperation.ColumnRef(col.database(), col.table(), col.column());
        }
        if (pm instanceof PropertyMapping.Expression expr) {
            return expr.expression();
        }
        // an enumeration's line is its code here: a group is of a code, decoded above the grouping
        if (pm instanceof PropertyMapping.EnumeratedColumn col) {
            return new RelationalOperation.ColumnRef(col.database(), col.table(), col.column());
        }
        if (pm instanceof PropertyMapping.EnumeratedExpression expr) {
            return expr.expression();
        }
        if (pm instanceof PropertyMapping.JoinTerminalColumn jtc) {
            return new RelationalOperation.JoinNavigation(jtc.database(),
                    jtc.joins(), jtc.terminalColumn());
        }
        return null;
    }

    /**
     * Structural equality MODULO the database qualifier: a PM rewritten
     * through a view carries the mapping's db FQN while the view's own
     * ~groupBy keys parse unqualified — same table+column IS the same key.
     */
    static boolean groupByOpsMatch(RelationalOperation a, RelationalOperation b) {
        if (a instanceof RelationalOperation.ColumnRef ca
                && b instanceof RelationalOperation.ColumnRef cb) {
            // The qualifier is ignored only when ONE side lacks it (the
            // view-rewrite stamps the mapping's db onto PMs while view keys
            // parse unqualified); two EXPLICIT different dbs never match
            // (same-named tables across included dbs; audit).
            boolean dbOk = ca.databaseName() == null || cb.databaseName() == null
                    || ca.databaseName().equals(cb.databaseName());
            return dbOk && Objects.equals(ca.table(), cb.table())
                    && Objects.equals(ca.column(), cb.column());
        }
        return Objects.equals(a, b);
    }

    static @com.legend.base.Nullable String keyBaseName(RelationalOperation op) {
        if (op instanceof RelationalOperation.ColumnRef cr) return cr.column();
        if (op instanceof RelationalOperation.TargetColumnRef tr) return tr.column();
        return null;
    }
}
