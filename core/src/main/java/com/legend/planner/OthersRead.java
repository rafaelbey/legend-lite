// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.base.Nullable;
import com.legend.compiler.spec.typed.TypedDeployedRead;
import com.legend.lowering.EqSame;
import com.legend.planner.HistoryPlanner.InSteps;
import com.legend.sql.OutputCol;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.NameQuoting;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * AN ACCESS POINT OF ANOTHER TEAM'S PRODUCT THAT A MATERIALIZED VIEW READS: which state of it the view's rows are of, by the
 * row of the view of its state ({@link RefreshedView#STATE}) (docs/designs/2026-12-29-teams-use-each-others-models.md). What the
 * other team lands meanwhile is not this refresh's to hold back, so that row is read by the one statement that reads the
 * rows, and a database answers one statement of one moment. {@code schema}: what the product is deployed in.
 */
record OthersRead(String accessPoint, String deployment, String schema) {

    /** What each view of a refresh read of other teams, in a table of the session's own. */
    static final String TABLE = "__others";

    static final SqlDdl.CreateTable READ = InSteps.temporary(TABLE, List.of(
            InSteps.declared("view_name", InSteps.plain(SqlDdl.ColumnType.Kind.VARCHAR), false),
            InSteps.declared("access_point", InSteps.plain(SqlDdl.ColumnType.Kind.VARCHAR), false),
            InSteps.declared("number", InSteps.plain(SqlDdl.ColumnType.Kind.BIGINT), false),
            InSteps.declared("digest", InSteps.plain(SqlDdl.ColumnType.Kind.VARCHAR), false)));

    /** Whether a row is the function's: where it gives none, one stands for what was read all the same. */
    private static final String GIVEN = "__given";

    static OthersRead of(TypedDeployedRead read) {
        return new OthersRead(read.accessPoint(), read.deployment(), read.schema());
    }

    /** Those that {@code text} reads. */
    static List<OthersRead> of(SqlQuery text) {
        List<OthersRead> all = new ArrayList<>();
        new SqlRewriter() {
            @Override
            protected SqlSource source(SqlSource s) {
                if (s instanceof SqlSource.Deployed d) {
                    all.add(new OthersRead(d.accessPoint(), d.deployment(), d.schema()));
                }
                return s;
            }
        }.rewrite(text);
        return all;
    }

    /** What is asked by itself before anything is made or worked out, so that a refusal is of this alone: whether its state is
     *  there, and may be read. */
    SqlSelect asked() {
        return InSteps.select(theirs(), null, List.of(InSteps.one())).withLimit(0L);
    }

    /** What refuses the deploy of {@code reader}, an access point that reads it, where its product says that it stands on
     *  that: no one team's model has to have the whole circle. */
    SqlSelect closes(String reader) {
        return InSteps.select(new SqlSource.Dual(), null, List.of(InSteps.value("refused", SqlType.Scalar.VARCHAR,
                new SqlExpr.Case(List.of(new SqlExpr.Case.When(standsOn(reader), raised(RaiseKind.PRODUCT_CIRCLE, reader, accessPoint))),
                        null, SqlExpr.Reason.RAISE))));
    }

    /** Its state, as its team deployed that beside it. */
    private SqlSource theirs() {
        String name = accessPoint.substring(accessPoint.lastIndexOf('.') + 1) + RefreshedView.STATE;
        return new SqlSource.Deployed(accessPoint + RefreshedView.STATE, deployment, schema, name, false, List.of(), "o",
                RefreshedView.OF_ONE.stream().map(c -> new OutputCol(c.name(), c.type(), true, OutputCol.Origin.PHYSICAL)).toList());
    }

    /** What its team says of it now in {@code column}. */
    SqlExpr now(String column) {
        return new SqlExpr.ScalarSubquery(InSteps.select(theirs(), RefreshedView.ITSELF, List.of(InSteps.value(column,
                RefreshedView.typeOf(column), InSteps.column("o", column)))));
    }

    /** What {@code text} reads of other teams, each asked for the columns it is read for and for no row, so that what is not there
     *  or may not be read is refused by its name before anything is worked out. */
    static List<SqlSelect> tried(SqlQuery text) {
        Map<List<String>, SqlSelect> all = new LinkedHashMap<>();
        Map<SqlSource.Deployed, Set<String>> read = new IdentityHashMap<>();
        List<SqlSource.Deployed> met = new ArrayList<>();
        new SqlRewriter() {
            private final Deque<Map<String, SqlSource.Deployed>> reach = new ArrayDeque<>();

            @Override
            protected SqlSelect enter(SqlSelect s) {
                Map<String, SqlSource.Deployed> here = new HashMap<>();
                named(s.from(), here);
                reach.push(here);
                return s;
            }

            @Override
            protected SqlQuery select(SqlSelect s) {
                reach.pop();
                return s;
            }

            private void named(SqlSource of, Map<String, SqlSource.Deployed> here) {
                if (of instanceof SqlSource.Join j) {
                    named(j.left(), here);
                    named(j.right(), here);
                } else if (of instanceof SqlSource.Deployed d) {
                    here.put(d.alias(), d);
                    read.put(d, new LinkedHashSet<>());
                    met.add(d);
                }
            }

            @Override
            protected SqlExpr expr(SqlExpr e) {
                if (e instanceof SqlExpr.Column c) {
                    reach.stream().map(here -> here.get(c.table())).filter(Objects::nonNull).findFirst().map(read::get)
                            .ifPresent(its -> its.add(c.name()));
                } else if (e instanceof SqlExpr.Star star) {
                    whole(star.table(), List.of());
                } else if (e instanceof SqlExpr.StarExcept star) {
                    whole(star.table(), star.except());
                }
                return e;
            }

            private void whole(@Nullable String alias, List<String> except) {
                reach.stream().flatMap(here -> here.values().stream()).filter(d -> alias == null || alias.equals(d.alias())).forEach(
                        d -> d.outputs().stream().map(OutputCol::name).filter(c -> !except.contains(c)).forEach(c ->
                                Objects.requireNonNull(read.get(d)).add(c)));
            }
        }.rewrite(text);
        for (SqlSource.Deployed d : met) {
            List<OutputCol> columns = d.outputs().stream().filter(o -> Objects.requireNonNull(read.get(d)).contains(o.name())).toList();
            SqlSource its = new SqlSource.Deployed(d.accessPoint(), d.deployment(), d.schema(), d.name(), d.asksItsReader(), d.arguments()
                    .stream().map(a -> new SqlSource.Deployed.Argument(new SqlExpr.NullLit(), a.type())).toList(), "o", d.outputs());
            all.putIfAbsent(Stream.concat(Stream.of(d.schema(), d.name()), columns.stream().map(OutputCol::name)).toList(),
                    InSteps.select(its, null, columns.isEmpty() ? List.of(InSteps.one()) : columns.stream().map(o -> InSteps.value(o
                            .name(), o.type(), InSteps.column("o", o.name()))).toList()).withLimit(0L));
        }
        return List.copyOf(all.values());
    }

    /** {@code rows}, whose columns are {@code own}, each with what its {@code others} say then: {@link #beside}'s columns
     *  after its own. */
    static SqlQuery staged(SqlQuery rows, List<SqlDdl.Column> own, List<OthersRead> others) {
        List<SqlSelect.Projection> said = new ArrayList<>();
        for (int i = 0; i < others.size(); i++) {
            said.add(InSteps.value(number(i), SqlType.Scalar.BIGINT, others.get(i).now("number")));
            said.add(InSteps.value(digest(i), SqlType.Scalar.VARCHAR, others.get(i).now("digest")));
        }
        List<SqlSelect.Projection> all = new ArrayList<>();
        List<OutputCol> given = rows.outputs();
        for (int i = 0; i < own.size(); i++) {
            all.add(InSteps.value(own.get(i).name(), given.get(i).type(), InSteps.inner("f", given.get(i).name())));
        }
        for (int i = 0; i < others.size(); i++) {
            all.add(InSteps.value(number(i), SqlType.Scalar.BIGINT, InSteps.inner("n", number(i))));
            all.add(InSteps.value(digest(i), SqlType.Scalar.VARCHAR, InSteps.inner("n", digest(i))));
        }
        all.add(InSteps.value(GIVEN, SqlType.Scalar.BIGINT, InSteps.inner("f", GIVEN)));
        SqlSource marked = new SqlSource.Subselect(InSteps.select(new SqlSource.Subselect(rows, "g", null), null, Stream.concat(
                given.stream().map(c -> InSteps.value(c.name(), c.type(), SqlExpr.Column.of("g", c))), Stream.of(
                        InSteps.value(GIVEN, SqlType.Scalar.BIGINT, new SqlExpr.IntLit(1)))).toList()), "f", null);
        return InSteps.select(new SqlSource.Join(new SqlSource.Subselect(InSteps.select(new SqlSource.Dual(), null, said), "n",
                null), marked, SqlSource.Join.Kind.LEFT, new SqlExpr.BoolLit(true)), null, all);
    }

    /** The columns of {@link #staged} after the view's own. */
    static List<SqlDdl.Column> beside(List<OthersRead> others) {
        List<SqlDdl.Column> all = new ArrayList<>();
        for (int i = 0; i < others.size(); i++) {
            all.add(InSteps.declared(number(i), InSteps.plain(SqlDdl.ColumnType.Kind.BIGINT), false));
            all.add(InSteps.declared(digest(i), InSteps.plain(SqlDdl.ColumnType.Kind.VARCHAR), false));
        }
        all.add(InSteps.declared(GIVEN, InSteps.plain(SqlDdl.ColumnType.Kind.BIGINT), false));
        return all;
    }

    /** What puts what {@code view}'s rows, staged in {@code table}, say of {@code others} into {@link #READ}, and leaves the
     *  view's own rows there. */
    static List<SqlDml> kept(String view, String table, List<OthersRead> others) {
        List<SqlDml> all = new ArrayList<>();
        for (int i = 0; i < others.size(); i++) {
            all.add(new SqlDml.InsertSelect(null, TABLE, NameQuoting.BARE, READ.columns().stream().map(SqlDdl.Column::name)
                    .toList(), Set.of(), InSteps.select(InSteps.read(InSteps.temporary(table, List.of()), "s"), null, List.of(
                            InSteps.value("view_name", SqlType.Scalar.VARCHAR, InSteps.text(view)),
                            InSteps.value("access_point", SqlType.Scalar.VARCHAR, InSteps.text(others.get(i).accessPoint())),
                            InSteps.value("number", SqlType.Scalar.BIGINT, InSteps.column("s", number(i))),
                            InSteps.value("digest", SqlType.Scalar.VARCHAR, InSteps.column("s", digest(i))))).withLimit(1L)));
        }
        all.add(new SqlDml.DeleteWhere(null, table, NameQuoting.BARE, "s", Map.of(), SqlExpr.Call.of(SqlFn.IS_NULL,
                InSteps.column("s", GIVEN))));
        return all;
    }

    /** What the rows of {@code view} were read with, as {@link #READ} says it. */
    SqlExpr read(String view, String column) {
        return new SqlExpr.ScalarSubquery(InSteps.select(InSteps.read(READ, "q"), InSteps.and(EqSame.ofThePlansOwn(InSteps.column(
                "q", "view_name"), InSteps.text(view)), its("q")), List.of(InSteps.value(column, RefreshedView.typeOf(column),
                        InSteps.column("q", column)))));
    }

    /** Why nothing lands: two views of this refresh, one of which may stand on the other, were read as it was in two states. */
    SqlExpr.Case.When refused(String ingest) {
        return new SqlExpr.Case.When(moved(), raised(RaiseKind.PRODUCT_MOVED, accessPoint, ingest));
    }

    /** {@link #refused} where what moved it is this refresh, by {@code shared}, an access point of this team that it stands on:
     *  it would again each time. */
    SqlExpr.Case.When movedWith(String shared, String ingest) {
        return new SqlExpr.Case.When(InSteps.and(moved(), standsOn(shared)), raised(RaiseKind.PRODUCT_STANDS_ON, accessPoint, shared,
                ingest));
    }

    private SqlExpr standsOn(String another) {
        return new SqlExpr.Exists(InSteps.select(theirs(), InSteps.and(RefreshedView.ANOTHER, EqSame.ofThePlansOwn(InSteps.column("o",
                "access_point"), InSteps.text(another))), List.of(InSteps.one())));
    }

    private SqlExpr moved() {
        SqlExpr other = InSteps.and(InSteps.and(its("q"), its("p")), InSteps.or(InSteps.not(EqSame.ofThePlansOwn(InSteps.column(
                "q", "number"), InSteps.column("p", "number"))), InSteps.not(EqSame.ofThePlansOwn(InSteps.column("q", "digest"),
                        InSteps.column("p", "digest")))));
        return new SqlExpr.Exists(InSteps.select(InSteps.cross(InSteps.read(READ, "q"), InSteps.read(READ, "p")), other, List.of(
                InSteps.one())));
    }

    private static SqlExpr raised(RaiseKind kind, String... facts) {
        return SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(kind, Stream.of(facts).map(InSteps::text).toList()));
    }

    private SqlExpr its(String alias) {
        return EqSame.ofThePlansOwn(InSteps.column(alias, "access_point"), InSteps.text(accessPoint));
    }

    private static String number(int i) {
        return "__number_" + (i + 1);
    }

    private static String digest(int i) {
        return "__digest_" + (i + 1);
    }
}
