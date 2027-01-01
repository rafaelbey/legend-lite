// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.base.Nullable;
import com.legend.base.RunScope;
import com.legend.compiler.element.ModelContext;
import com.legend.database.Databases;
import com.legend.error.ErrorKind;
import com.legend.model.ConnectionDefinition;
import com.legend.sql.dialect.AccountRights;
import com.legend.sql.dialect.BatchLanding;
import com.legend.sql.dialect.DeployedViews;
import com.legend.sql.dialect.SqlDialect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * THE RIGHTS THAT EACH ACCOUNT OF A DEPLOYMENT NEEDS (docs/designs/2026-12-28-who-makes-and-who-loads.md, point 6), worked out
 * from the model with nothing deployed and no database asked: a list for the account that gives the others theirs, for the one
 * that deploys, for each that lands an ingest and for each that reads a data product. The tables, the views and the functions
 * are those of the deploy's own plan, and what a load or a refresh does with a table is told from its own statements. What it
 * answers is text for whoever gives rights in the database: it is no plan, and nothing of lite's runs a statement of it.
 *
 * @param says     what the lists are, and who runs them; or why there are none
 * @param accounts each account's list, in the order in which they are given
 */
public record NeededRights(String says, List<Account> accounts) {

    public NeededRights {
        accounts = List.copyOf(accounts);
    }

    /** One account's: what it {@code does}, which is also its place in the statements, between {@code <} and {@code >}; who
     *  gives it its rights, and when; what they are told besides; and the rights. */
    public record Account(String does, String by, String when, List<String> notes, List<AccountRights.Right> rights) {
        public Account {
            notes = List.copyOf(notes);
            rights = List.copyOf(rights);
        }
    }

    private static final String BEFORE = "before the first deploy, and before a later one that this list has a new line for";
    private static final String AFTER = "after the first deploy, which makes what it names, and after a later one that this list"
            + " has a new line for";

    /** What the accounts of {@code deployment} need. Refused by name where a deploy of it would be. */
    public static NeededRights of(ModelContext ctx, String deployment) {
        try (var planning = RunScope.plans("the rights a deployment needs")) {
            return listed(ctx, deployment);
        }
    }

    private static NeededRights listed(ModelContext ctx, String deployment) {
        ConnectionDefinition connection = DeploymentPlanner.history(ctx, deployment);
        SqlDialect dialect = Databases.dialect(connection.databaseType());
        BatchLanding on = HistoryPlanner.landing(ctx, deployment);
        if (!dialect.hasAccounts()) {
            return new NeededRights(connection.databaseType() + " has no accounts: whoever may open its file may deploy, load and"
                    + " read, and there is no right to give." + (on.catalog() == null ? "" : " The catalog that its Iceberg tables"
                            + " are in has rights of its own, which legend-lite does not list yet."), List.of());
        }
        AccountRights rights = dialect.accountRights();
        if (rights == null) {
            return new NeededRights("legend-lite does not list the rights that accounts need on " + connection.databaseType()
                    + " yet.", List.of());
        }
        List<HistoryPlanner.Tables> kept = HistoryPlanner.tables(ctx, deployment);
        List<DeployedViews.Made> made = AccessPointPlanner.points(ctx, deployment).made();
        Map<String, List<AccountRights.Used>> landed = new LinkedHashMap<>();
        for (HistoryPlanner.Tables t : kept) {
            String ingest = t.kept().getFirst().ingest();
            landed.put(ingest, HistoryPlanner.uses(ctx, deployment, ingest));
        }
        String database = connection.specification().database();
        if (database == null) {
            throw new IllegalArgumentException("the connection " + connection.qualifiedName() + " does not say which database it"
                    + " is of, so no right on it can be written");
        }
        Set<BatchLanding.Deployed> tables = new LinkedHashSet<>();
        for (HistoryPlanner.Tables t : kept) {
            t.kept().forEach(k -> tables.add(k.deployed()));
            tables.addAll(t.own());
        }
        AccountRights.Whole whole = new AccountRights.Whole(deployment, database, connection.specification().runsOn(), on,
                List.copyOf(tables), made, landed.values().stream().flatMap(List::stream).flatMap(u -> u.uses().stream()).collect(
                        Collectors.toSet()));
        List<DataProducts.Dataset> views = List.copyOf(DeploymentPlanner.landed(ctx, deployment).views());
        Set<OthersRead> others = AccessPointPlanner.others(ctx, deployment).keySet();
        List<Account> accounts = new ArrayList<>();
        accounts.add(new Account(whole.giver(), AccountRights.ADMINISTRATOR, BEFORE, rights.giversNotes(whole), rights.gives(whole)));
        accounts.add(new Account(whole.deployer(), rights.givesTheDeployer() ? whole.giver() : AccountRights.ADMINISTRATOR, BEFORE,
                Stream.concat(rights.deployersNotes(whole, untold(made)).stream(), ofOthers(others.stream()).stream()).toList(),
                rights.deploys(whole)));
        for (HistoryPlanner.Tables t : kept) {
            String ingest = t.kept().getFirst().ingest();
            Set<Boolean> computed = t.kept().stream().map(HistoryPlanner.Kept::computed).collect(Collectors.toSet());
            String does = (computed.size() > 1 ? "loads and refreshes " : computed.contains(true) ? "refreshes " : "loads ") + ingest;
            List<String> notes = new ArrayList<>(goesOn(ctx, deployment, ingest, computed));
            if (computed.contains(false)) {
                notes.addAll(rights.loadersNotes());
            }
            Set<String> read = views.stream().filter(v -> v.ingest().equals(ingest)).flatMap(v -> DataProducts.whole(ctx, deployment,
                    ctx.findIngestView(ingest, v.name()).orElseThrow()).products().stream()).collect(Collectors.toSet());
            notes.addAll(ofOthers(others.stream().filter(o -> read.contains(o.accessPoint()))));
            accounts.add(new Account(does, whole.giver(), AFTER, notes, rights.lands(whole, does, java.util.Objects.requireNonNull(
                    landed.get(ingest)))));
        }
        made.stream().collect(Collectors.groupingBy(NeededRights::reads, LinkedHashMap::new, Collectors.toList())).forEach((does,
                its) -> accounts.add(new Account(does, whole.giver(), AFTER, List.of(), rights.reads(whole, does, its))));
        return new NeededRights("The rights that the accounts of " + deployment + " need on " + rights.place(whole) + ". legend-lite"
                + " gives nobody a right: it runs none of these statements, not here and not in a deploy, a load or a refresh."
                + " Whoever each list names runs it in that database, when it says, and may run it again. Where an account's"
                + " name goes, a statement says between < and > what the account does.", accounts);
    }

    private static @Nullable String untold(List<DeployedViews.Made> made) {
        List<DeployedViews.Made> asking = DeployedViews.askingTheirReader(made);
        return asking.isEmpty() ? null : ErrorKind.READER_UNKNOWN.sentence(List.of(asking.stream().map(DeployedViews.Made::path)
                .collect(Collectors.joining(", "))));
    }

    /** What the account that may read {@code made} does. */
    private static String reads(DeployedViews.Made made) {
        return "reads " + made.path().substring(0, made.path().lastIndexOf('.'));
    }

    /** What an account that reads {@code others}, of other teams' products, needs besides, which those teams' lists have. */
    private static List<String> ofOthers(Stream<OthersRead> others) {
        return List.copyOf(others.map(o -> "It reads the data product " + o.accessPoint().substring(0, o.accessPoint().lastIndexOf('.'))
                + ", which another deployment makes, " + o.deployment() + ": it needs the list of whoever reads that product too,"
                + " among the rights of " + o.deployment() + ", from whoever gives those").collect(Collectors.toCollection(LinkedHashSet::new)));
    }

    /** What a load of {@code ingest}, or a refresh of it, goes on to as the same account. */
    private static List<String> goesOn(ModelContext ctx, String deployment, String ingest, Set<Boolean> computed) {
        Set<String> after = new LinkedHashSet<>();
        for (boolean refreshed : computed) {
            AutoTrigger.next(ctx, deployment, ingest, refreshed, null).commands().forEach(f -> after.add(f.name()));
        }
        after.remove(ingest);
        return after.isEmpty() ? List.of() : List.of("What it lands is followed by a refresh of " + String.join(", ", after)
                + ", as the same account (autoTrigger=true): it needs the list of whoever refreshes "
                + (after.size() == 1 ? "that" : "each of those") + " too, or the refresh is refused and what it landed stays");
    }

    /** All of it as one text: a script's comments, and the statements. */
    public String script() {
        StringBuilder all = new StringBuilder();
        comment(all, says);
        for (Account a : accounts) {
            all.append('\n');
            comment(all, "The account that " + a.does() + ". Run by " + (a.by().equals(AccountRights.ADMINISTRATOR) ? a.by()
                    : "the account that " + a.by()) + ", " + a.when() + ".");
            a.notes().forEach(n -> comment(all, "Note: " + n + "."));
            for (AccountRights.Right r : a.rights()) {
                all.append(r.statement()).append(";  -- ").append(r.why()).append('\n');
            }
        }
        return all.toString();
    }

    private static final int WIDTH = 120;

    /** {@code text} as comments of whole words. */
    private static void comment(StringBuilder all, String text) {
        StringBuilder line = new StringBuilder("--");
        for (String word : text.split(" ")) {
            if (line.length() + 1 + word.length() > WIDTH) {
                all.append(line).append('\n');
                line = new StringBuilder("--");
            }
            line.append(' ').append(word);
        }
        all.append(line).append('\n');
    }
}
