// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** {@link AccountRights} on Snowflake, where the account of each is a role, and a schema "with managed access" leaves the giving
 *  of rights in it to the role that owns it, whoever owns what is in it: whoever gives rights makes the schemas. */
final class SnowflakeAccountRights extends AccountRights {

    SnowflakeAccountRights(Snowflake dialect) {
        super(dialect);
    }

    @Override
    public String place(Whole of) {
        return "the Snowflake database " + database(of);
    }

    @Override
    public boolean givesTheDeployer() {
        return true;
    }

    /** A connection names its database and its warehouse in any case. */
    private String database(Whole of) {
        return dialect.storedName(of.database(), false);
    }

    @Override
    public List<Right> gives(Whole of) {
        String to = named(of.giver());
        List<Right> all = entering(of, to, true, "to let the others use it");
        if (!itsOwnSchemas(of).isEmpty()) {
            all.add(new Right("database " + database(of), "CREATE SCHEMA", "to make the deployment's schemas, and so to be who"
                    + " gives rights in them", "GRANT CREATE SCHEMA ON DATABASE " + database(of) + " TO ROLE " + to));
        }
        return all;
    }

    @Override
    public List<Right> deploys(Whole of) {
        String to = named(of.deployer());
        List<Right> all = entering(of, to, false, null);
        for (String schema : itsOwnSchemas(of)) {
            all.add(new Right("schema " + in(of, schema), "made by whoever gives rights", "its owner alone gives rights in it, and"
                    + " the deploying account none", "CREATE SCHEMA IF NOT EXISTS " + in(of, schema) + " WITH MANAGED ACCESS"));
        }
        for (String schema : once(Stream.concat(landsInTheDefault(of) ? Stream.of(defaultSchema(of)) : Stream.of(), itsOwnSchemas(
                of).stream()))) {
            List<String> makes = new ArrayList<>(List.of("USAGE"));
            makes.addAll(once(of.tables().stream().filter(t -> schemaOf(of, t).equals(schema)).map(t -> "CREATE " + of.on()
                    .kindOf(t))));
            List<DeployedViews.Made> made = of.made().stream().filter(m -> schemaOf(m).equals(schema)).toList();
            if (!views(made).isEmpty()) {
                makes.add("CREATE VIEW");
            }
            if (!functions(made).isEmpty()) {
                makes.add("CREATE FUNCTION");
            }
            String rights = String.join(", ", makes);
            all.add(new Right("schema " + in(of, schema), rights, "to make what the deployment has there, which it then owns",
                    "GRANT " + rights + " ON SCHEMA " + in(of, schema) + " TO ROLE " + to));
        }
        return all;
    }

    @Override
    public List<String> giversNotes(Whole of) {
        return List.of();
    }

    /** {@inheritDoc} What is another's to give, and what is given only where an account needs it. */
    @Override
    public List<String> deployersNotes(Whole of, @Nullable String untold) {
        List<String> all = new ArrayList<>();
        if (!itsOwnSchemas(of).isEmpty()) {
            all.add("A schema that is there already is left as it is. One that an earlier deploy made is the deploying account's,"
                    + " which gives the rights in it until it is made over to whoever gives rights here, with managed access");
        }
        if (landsInTheDefault(of)) {
            all.add("An ingest that names no schema (datasetGroup) keeps its tables in " + in(of, defaultSchema(of))
                    + ", which was there before: whoever owns that schema runs what is given in it. Where it is not one with"
                    + " managed access, the deploying account can give rights on its tables too");
        }
        if (of.on() instanceof SnowflakeIcebergLanding) {
            all.add("Where the database keeps its Iceberg tables in an external volume, whoever made the volume gives the"
                    + " deploying account USAGE on it");
        }
        if (untold != null) {
            all.add("Where a deploy is refused with \"" + untold + "\", this Snowflake account tells a view its reader only"
                    + " if the role that owns the view may read sessions: an account administrator decides whether to give the"
                    + " deploying account READ SESSION on the account");
        }
        return all;
    }

    /** {@inheritDoc} A model names no stage: a load is told of one, by the address of its file. */
    @Override
    public List<String> loadersNotes() {
        return List.of("A load that is told where a file is (--address, addresses= in Python, a page's link) has Snowflake read it"
                + " there as this account. Where that is on a stage, whoever gives rights on the stage gives this account USAGE on"
                + " an external one or READ on an internal one, and USAGE on its schema and its database where they are not"
                + " those below");
    }

    /** {@inheritDoc} One that is only asked for is described, which takes some right on it: the one that shows no row. */
    @Override
    public List<Right> lands(Whole of, String does, List<Used> tables) {
        String to = named(does);
        List<Right> all = entering(of, to, false, null);
        for (String schema : once(tables.stream().map(t -> schemaOf(of, t.table())))) {
            all.add(entering(of, schema, to, "to find the tables below"));
        }
        for (Used t : tables) {
            String rights = t.uses().isEmpty() ? "REFERENCES" : rights(t.uses());
            String kind = of.on().kindOf(t.table());
            String name = database(of) + "." + tableName(of, t.table());
            all.add(new Right(kind.toLowerCase(java.util.Locale.ROOT) + " " + name, rights, t.what(), "GRANT " + rights + " ON "
                    + kind + " " + name + " TO ROLE " + to));
        }
        return all;
    }

    @Override
    public List<Right> reads(Whole of, String does, List<DeployedViews.Made> made) {
        String to = named(does);
        List<Right> all = entering(of, to, false, null);
        for (String schema : once(made.stream().map(this::schemaOf))) {
            all.add(entering(of, schema, to, "to find what is in it"));
        }
        for (DeployedViews.Made m : made) {
            String name = database(of) + "." + called(m);
            boolean view = m.parameters() == null;
            all.add(new Right(m.kind() + " " + name, view ? "SELECT" : "USAGE", m.path(), "GRANT " + (view ? "SELECT ON VIEW "
                    : "USAGE ON FUNCTION ") + name + " TO ROLE " + to));
        }
        return all;
    }

    private String in(Whole of, String schema) {
        return database(of) + "." + schema;
    }

    private Right entering(Whole of, String schema, String to, String why) {
        return new Right("schema " + in(of, schema), "USAGE", why, "GRANT USAGE ON SCHEMA " + in(of, schema) + " TO ROLE " + to);
    }

    /** The warehouse, where a connection names one, and the database, for the role {@code to}. */
    private List<Right> entering(Whole of, String to, boolean gives, @Nullable String why) {
        List<Right> all = new ArrayList<>();
        String option = gives ? " WITH GRANT OPTION" : "";
        String right = "USAGE" + (gives ? ", to give on" : "");
        if (of.warehouse() != null) {
            String warehouse = dialect.storedName(of.warehouse(), false);
            all.add(new Right("warehouse " + warehouse, right, why == null ? "to run its statements" : why,
                    "GRANT USAGE ON WAREHOUSE " + warehouse + " TO ROLE " + to + option));
        }
        all.add(new Right("database " + database(of), right, why == null ? "to find its schemas" : why, "GRANT USAGE ON DATABASE "
                + database(of) + " TO ROLE " + to + option));
        return all;
    }
}
