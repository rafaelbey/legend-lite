// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;

import java.util.List;
import java.util.stream.Collectors;

/** A {@link BatchLanding} whose batch is sent a statement at a time, in one transaction the program holds: the database's
 *  answers come fast, and a table made in a transaction goes with it. */
public abstract non-sealed class LandingInSteps extends BatchLanding {

    LandingInSteps(AnsiSqlRenderer dialect) {
        super(dialect);
    }

    /** The statements a batch sends first: a second load of {@code ingest} waits there for the first to end. None where the
     *  database itself refuses the second load. */
    public abstract List<String> locks(String ingest);

    /** The statements a deploy sends first: a second one waits there for the first to end. None where the database itself
     *  refuses the second. */
    public abstract List<String> locksADeploy();

    /** The statement that raises where one of {@code needed} is missing, the first of them named. */
    public final RenderedStatement asksFor(List<Needed> needed) {
        return dialect.collectingRaises(() -> new RenderedStatement("SELECT CASE" + needed.stream().map(n -> " WHEN NOT "
                + isThere(n.what().table()) + " THEN " + undeployed(n)).collect(Collectors.joining()) + " ELSE NULL END",
                List.of()));
    }

    /** The statements that ask what {@code asks} does of {@code table}, and raise as it does, but only where that is there: a
     *  statement that names a table which is not is refused before it is run. */
    public List<RenderedStatement> whereThere(SqlDdl.CreateTable table, RenderedStatement asks) {
        throw new IllegalStateException("a deploy makes every table before it asks for one");
    }

    /** Whether {@code table} is there. */
    abstract String isThere(SqlDdl.CreateTable table);

    /** The statement that raises where the database's own list has no time zone by a name in {@code zones}. A conversion
     *  does not ask it: Postgres makes a zone of its own of any letters with a number after them. */
    public final RenderedStatement known(List<String> zones) {
        return dialect.collectingRaises(() -> new RenderedStatement("SELECT CASE" + zones.stream().map(z ->
                " WHEN count(*) FILTER (WHERE name = " + literal(z) + ") = 0 THEN "
                        + raise(RaiseKind.TIME_ZONE_NOT_KNOWN, z)).collect(Collectors.joining())
                + " ELSE NULL END FROM pg_timezone_names()", List.of()));
    }

    /** The statement that makes {@code model}, an empty table of the session's own with the columns of one it keeps, for
     *  {@link #asDeclared}: the database then compares two tables of its own, and no type's spelling is read back. */
    public String modelled(SqlDdl.CreateTable model) {
        return dialect.render(model);
    }

    /** The statements by which a deploy makes {@code table} where it is missing, and {@code model} ({@link #modelled}).
     *  {@code open}: how a table that keeps a key's every version tells the current ones, or null. */
    public List<String> making(SqlDdl.CreateTable table, SqlDdl.CreateTable model, @Nullable OpenRows open) {
        return List.of(whereMissing(table), modelled(model));
    }

    /** The statements by which a deploy adds to each of {@code tables}, all there by then and as the model declares them, the
     *  columns of {@link Deployed.Rows#grows} that it lacks. A batch of {@code ingests} that is under way lands first, or the
     *  database refuses it whole. */
    public abstract List<String> growing(List<String> ingests, List<Deployed.Rows> tables);

    /** {@code c} as its table's making and its adding write it, but for whether it may be missing. */
    String typed(SqlDdl.Column c) {
        return dialect.ddlIdentifier(c.name(), c.declaredQuoted()) + " " + dialect.ddlType(c.type());
    }

    /** Whether a table made with a key keeps an index of it, by which the database itself refuses one key twice; else a
     *  batch asks its rows for one, and what a table keeps relies on that. */
    public boolean indexesAKey() {
        return true;
    }

    /** What is sent once {@code temporary}, a table of the session's own, is filled, before a batch reads it beside the
     *  rows a table keeps. None where the database knows how many rows it has. */
    public List<String> counted(SqlDdl.CreateTable temporary) {
        return List.of();
    }

    /** How {@code staged}, a table of the session's own, is made and filled from {@code file}: a header of its columns'
     *  names in their order, each value converted to its column's type, an empty cell NULL. A date or a time written
     *  otherwise than the file says is refused, and so is a text longer than its column. {@code digest}: one more column,
     *  after the file's, or null. */
    public abstract Staging staging(SqlDdl.CreateTable staged, @Nullable Digest digest, Delivered file);

    /** The statements that make {@code staged}, a table of the session's own, and fill it from {@code rows}, another of
     *  them that holds {@code view}'s columns by their names ({@link #typed}): made as {@link #staging} makes a file's, so
     *  one key in two of its rows is refused. {@code digest}: one more column, after them, or null. A view's rows are
     *  staged so, as a file's are read. */
    public abstract List<RenderedStatement> staged(SqlDdl.CreateTable staged, @Nullable Digest digest,
            SqlDdl.CreateTable rows, String view);

    /** {@code text}, a statement that raises nothing. */
    static RenderedStatement plain(String text) {
        return new RenderedStatement(text, List.of());
    }

    /** {@code rows}' rows, each value as its column of {@code staged} keeps it ({@link #keptAs}): what is compared is
     *  then what the table holds. */
    final String typed(SqlDdl.CreateTable staged, SqlDdl.CreateTable rows, String view) {
        return "SELECT " + staged.columns().stream().map(c -> keptAs(c, view) + " AS " + name(c)).collect(
                Collectors.joining(", ")) + " FROM " + named(rows);
    }

    /** A staged table's making and its filling. */
    public record Staging(List<String> make, Reading reading) {
        public Staging {
            make = List.copyOf(make);
        }
    }

    /** How the database reads the file. */
    public sealed interface Reading {

        /** By its own reader: each statement's one {@code ?} the path of a copy the runner keeps. */
        record AtItsPath(SqlDialect.CsvLoad load) implements Reading {
        }

        /** From its session: {@code statement}, then the file's bytes, then what makes of them what the table keeps, its
         *  raises {@code sites}. */
        record FromTheSession(String statement, List<String> then, List<RaiseSite> sites) implements Reading {
            public FromTheSession {
                then = List.copyOf(then);
                sites = List.copyOf(sites);
            }
        }
    }
}
