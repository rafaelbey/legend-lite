// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** {@link AccountRights} on Postgres, where a thing's owner alone gives rights on it, or one whom that owner's defaults name:
 *  an administrator names whoever gives rights in the deploying account's defaults, once, before it makes anything. */
final class PostgresAccountRights extends AccountRights {

    PostgresAccountRights(Postgres dialect) {
        super(dialect);
    }

    @Override
    public String place(Whole of) {
        return "the Postgres database " + database(of);
    }

    @Override
    public boolean givesTheDeployer() {
        return false;
    }

    /** A connection names its database in its very letters. */
    private String database(Whole of) {
        String name = of.database();
        return dialect.storedName(name, !name.equals(name.toLowerCase(Locale.ROOT)));
    }

    @Override
    public List<Right> gives(Whole of) {
        List<Right> all = new ArrayList<>();
        String to = named(of.giver());
        all.add(onTheDatabase(of, "CONNECT", to, true, "to sign in, and to let the others in"));
        if (!of.uses().isEmpty()) {
            all.add(onTheDatabase(of, "TEMPORARY", to, true, "to let whoever loads have tables of their session's own"));
        }
        if (landsInTheDefault(of)) {
            all.add(onASchema(defaultSchema(of), "USAGE", to, true, "to let the others find what is in it"));
        }
        if (!itsOwnSchemas(of).isEmpty()) {
            all.add(ofItsOwn(of, "SCHEMAS", "USAGE"));
        }
        Set<Use> uses = EnumSet.noneOf(Use.class);
        uses.addAll(of.uses());
        if (!views(of.made()).isEmpty()) {
            uses.add(Use.READS);
        }
        if (!uses.isEmpty()) {
            all.add(ofItsOwn(of, "TABLES", rights(uses)));
        }
        if (!functions(of.made()).isEmpty()) {
            all.add(ofItsOwn(of, "FUNCTIONS", "EXECUTE"));
        }
        return all;
    }

    private static Right ofItsOwn(Whole of, String things, String right) {
        return new Right("the " + things.toLowerCase(Locale.ROOT) + " that the deploying account makes", right + ", to give on",
                "to give it on, which only the deploying account could otherwise, as their owner" + (things.equals("TABLES")
                        ? "; a view is a table here" : ""),
                "ALTER DEFAULT PRIVILEGES FOR ROLE " + named(of.deployer()) + " GRANT " + right + " ON " + things + " TO "
                        + named(of.giver()) + " WITH GRANT OPTION");
    }

    @Override
    public List<Right> deploys(Whole of) {
        List<Right> all = new ArrayList<>();
        String to = named(of.deployer());
        List<String> own = itsOwnSchemas(of);
        List<DeployedViews.Made> functions = functions(of.made());
        all.add(onTheDatabase(of, "CONNECT", to, false, "to sign in"));
        if (!own.isEmpty()) {
            all.add(onTheDatabase(of, "CREATE", to, false, "to make its schemas: " + String.join(", ", own)));
        }
        if (!of.tables().isEmpty()) {
            all.add(onTheDatabase(of, "TEMPORARY", to, false, "to compare each table with the model's, in one of its session's"
                    + " own"));
        }
        if (landsInTheDefault(of)) {
            all.add(onASchema(defaultSchema(of), "USAGE, CREATE", to, false, "to make the tables of ingests that name no"
                    + " schema (datasetGroup)"));
        }
        if (!functions.isEmpty()) {
            all.add(new Right("the functions that it makes", "EXECUTE, taken from everybody", "Postgres lets everybody call a new"
                    + " function, and a deploy makes none while it does: " + paths(functions), "ALTER DEFAULT PRIVILEGES FOR ROLE "
                            + to + " REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC"));
        }
        return all;
    }

    /** {@inheritDoc} A default holds for what is made after it. */
    @Override
    public List<String> giversNotes(Whole of) {
        return List.of("Postgres lets everybody sign in to a database and have temporary tables there (CONNECT, TEMPORARY) until an"
                + " administrator takes that from PUBLIC. Where nobody has, the lines that give them, here and below, change"
                + " nothing", "The defaults name what the deploying account makes from then on. Where it has made something"
                + " before, that account or an administrator gives the rights on it");
    }

    @Override
    public List<String> deployersNotes(Whole of, @Nullable String untold) {
        return List.of();
    }

    @Override
    public List<String> loadersNotes() {
        return List.of();
    }

    /** {@inheritDoc} One that is only asked for is looked up in the catalog, which everybody may read. */
    @Override
    public List<Right> lands(Whole of, String does, List<Used> tables) {
        List<Right> all = new ArrayList<>();
        String to = named(does);
        all.add(onTheDatabase(of, "CONNECT", to, false, "to sign in"));
        all.add(onTheDatabase(of, "TEMPORARY", to, false, "to read what lands into tables of its session's own first"));
        for (String schema : once(tables.stream().map(t -> schemaOf(of, t.table())))) {
            all.add(onASchema(schema, "USAGE", to, false, "to find the tables below"));
        }
        for (Used t : tables) {
            if (!t.uses().isEmpty()) {
                String name = tableName(of, t.table());
                all.add(new Right("table " + name, rights(t.uses()), t.what(), "GRANT " + rights(t.uses()) + " ON " + name
                        + " TO " + to));
            }
        }
        return all;
    }

    @Override
    public List<Right> reads(Whole of, String does, List<DeployedViews.Made> made) {
        List<Right> all = new ArrayList<>();
        String to = named(does);
        all.add(onTheDatabase(of, "CONNECT", to, false, "to sign in"));
        for (String schema : once(made.stream().map(this::schemaOf))) {
            all.add(onASchema(schema, "USAGE", to, false, "to find what is in it"));
        }
        for (DeployedViews.Made m : made) {
            boolean view = m.parameters() == null;
            all.add(new Right(m.kind() + " " + called(m), view ? "SELECT" : "EXECUTE", m.path(), "GRANT " + (view ? "SELECT ON "
                    : "EXECUTE ON FUNCTION ") + called(m) + " TO " + to));
        }
        return all;
    }

    private Right onTheDatabase(Whole of, String right, String to, boolean gives, String why) {
        return new Right("database " + database(of), right + (gives ? ", to give on" : ""), why, "GRANT " + right + " ON DATABASE "
                        + database(of) + " TO " + to + (gives ? " WITH GRANT OPTION" : ""));
    }

    private static Right onASchema(String schema, String right, String to, boolean gives, String why) {
        return new Right("schema " + schema, right + (gives ? ", to give on" : ""), why, "GRANT " + right + " ON SCHEMA " + schema
                + " TO " + to + (gives ? " WITH GRANT OPTION" : ""));
    }
}
