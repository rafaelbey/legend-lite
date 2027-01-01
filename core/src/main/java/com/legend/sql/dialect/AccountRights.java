// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * THE RIGHTS THAT EACH ACCOUNT NEEDS ON ONE DATABASE, each with the statement that gives it there
 * (docs/designs/2026-12-28-who-makes-and-who-loads.md, point 6): the account that gives them, the one that deploys, each that
 * lands an ingest, and each that reads a data product. A statement here is a text for whoever gives rights: no plan holds one,
 * and nothing of lite's sends one. An account that has one list and no more can do what the list is for and nothing else.
 */
public abstract class AccountRights {

    final AnsiSqlRenderer dialect;

    AccountRights(AnsiSqlRenderer dialect) {
        this.dialect = dialect;
    }

    /** What a statement does with the rows of a table. */
    public enum Use {
        READS("SELECT"), ADDS("INSERT"), CHANGES("UPDATE");

        final String right;

        Use(String right) {
            this.right = right;
        }
    }

    private static Set<Use> inOrder(Set<Use> uses) {
        return uses.isEmpty() ? Set.of() : java.util.Collections.unmodifiableSet(EnumSet.copyOf(uses));
    }

    /** One right: what it is on, which it is, why the account needs it, and the statement that gives it. */
    public record Right(String object, String right, String why, String statement) {
    }

    /** A table that a load or a refresh asks for, what it does with the rows of it, none among that, and what it is to it. */
    public record Used(BatchLanding.Deployed table, Set<Use> uses, String what) {
        public Used {
            uses = inOrder(uses);
        }
    }

    /** A deployment, by its name, on its {@code database}, its statements run by {@code warehouse} where a database has such:
     *  the {@code tables} and the views and functions {@code made} there, and what those who land its ingests do with its
     *  tables, all of them together. */
    public record Whole(String name, String database, @Nullable String warehouse, BatchLanding on,
            List<BatchLanding.Deployed> tables, List<DeployedViews.Made> made, Set<Use> uses) {
        public Whole {
            tables = List.copyOf(tables);
            made = List.copyOf(made);
            uses = inOrder(uses);
        }

        /** What the account that gives rights does, by which a list is headed and its statements name it. */
        public String giver() {
            return "gives rights on " + name;
        }

        /** What the account that deploys does. */
        public String deployer() {
            return "deploys " + name;
        }
    }

    /** Where the name of the account that {@code does} so goes in a statement. */
    static String named(String does) {
        return "<" + does + ">";
    }

    /** The database as a person is told of it. */
    public abstract String place(Whole of);

    /** Who runs the statements of {@link #gives}. */
    public static final String ADMINISTRATOR = "an administrator of the database";

    /** Whether whoever gives rights gives the deploying account its own too; else an administrator does. */
    public abstract boolean givesTheDeployer();

    /** What the account that gives rights needs to give those below. */
    public abstract List<Right> gives(Whole of);

    /** What the account that deploys {@code of} needs before its first deploy. */
    public abstract List<Right> deploys(Whole of);

    /** What whoever gives the rights of {@link #gives} is told besides, each a sentence without its end. */
    public abstract List<String> giversNotes(Whole of);

    /** And of {@link #deploys}. {@code untold}: what a deploy is refused with whose views the database tells no reader, null
     *  where none asks who reads it. */
    public abstract List<String> deployersNotes(Whole of, @Nullable String untold);

    /** And of {@link #lands}, where that account loads files. */
    public abstract List<String> loadersNotes();

    /** What the account that {@code does} land an ingest needs, once a deploy has made {@code tables}. */
    public abstract List<Right> lands(Whole of, String does, List<Used> tables);

    /** What the account that {@code does} read a data product needs, once a deploy has made it as {@code made}. */
    public abstract List<Right> reads(Whole of, String does, List<DeployedViews.Made> made);

    // ---- what the databases share

    /** The schema {@code table} is in, as its statements write it. */
    final String schemaOf(Whole of, BatchLanding.Deployed table) {
        String schema = table.table().schema();
        return schema == null ? defaultSchema(of) : dialect.storedName(schema, table.table().quoting().schema());
    }

    /** The one that is there whoever deploys. */
    final String defaultSchema(Whole of) {
        return dialect.storedName(java.util.Objects.requireNonNull(of.on().defaultSchema()), false);
    }

    final String schemaOf(DeployedViews.Made made) {
        return dialect.storedName(made.schema(), false);
    }

    /** The schemas that hold {@code of}'s tables, each once. */
    final List<String> schemasOfTables(Whole of) {
        return once(of.tables().stream().map(t -> schemaOf(of, t)));
    }

    /** Every schema of {@code of}'s but the one that is there whoever deploys. */
    final List<String> itsOwnSchemas(Whole of) {
        return once(Stream.concat(schemasOfTables(of).stream(), of.made().stream().map(this::schemaOf)).filter(s -> !s.equals(
                defaultSchema(of))));
    }

    final boolean landsInTheDefault(Whole of) {
        return schemasOfTables(of).contains(defaultSchema(of));
    }

    static List<String> once(Stream<String> all) {
        return new ArrayList<>(all.collect(Collectors.toCollection(LinkedHashSet::new)));
    }

    final String tableName(Whole of, BatchLanding.Deployed table) {
        return schemaOf(of, table) + "." + dialect.storedName(table.table().table(), table.table().quoting().table());
    }

    /** {@code uses}' rights, in one order. */
    static String rights(Set<Use> uses) {
        return Stream.of(Use.values()).filter(uses::contains).map(u -> u.right).collect(Collectors.joining(", "));
    }

    static List<DeployedViews.Made> functions(List<DeployedViews.Made> made) {
        return made.stream().filter(m -> m.parameters() != null).toList();
    }

    static List<DeployedViews.Made> views(List<DeployedViews.Made> made) {
        return made.stream().filter(m -> m.parameters() == null).toList();
    }

    static String paths(List<DeployedViews.Made> made) {
        return made.stream().map(DeployedViews.Made::path).collect(Collectors.joining(", "));
    }

    /** {@code made} as a right on it names it: a function with the types of its parameters. */
    final String called(DeployedViews.Made made) {
        return dialect.keptName(made.schema(), made.name()) + (made.parameters() == null ? "" : java.util.Objects.requireNonNull(
                made.parameters()).stream().map(p -> dialect.argumentType(p.type())).collect(Collectors.joining(", ", "(", ")")));
    }
}
