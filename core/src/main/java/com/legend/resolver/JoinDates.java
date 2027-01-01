// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.base.Nullable;
import com.legend.compiler.element.MilestoningStrategy;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedJoinSlot;
import com.legend.compiler.spec.typed.TypedNavigate;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.NotImplementedException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The dates of what is joined onto a row, by the prefix each join's columns carry. {@code tables}: the dates of the
 * row's own tables; {@code joined}: those of the tables that belong to another object, one embedded in the row's or
 * one it goes on to; {@code hops}: its navigations; {@code chain}: the hop the row hangs off, whose join takes the
 * window of a date read from the outer row, null at the root; {@code settled}: the prefixes of what is joined at its
 * dates already.
 */
record JoinDates(TemporalContext tables, Map<String, TemporalContext> joined, Map<String, Hop> hops,
        @Nullable String chain, Set<Optional<String>> settled) {

    /** A navigation: its step's alias, the class it goes to, and the chain its dates are keyed by. */
    record Hop(String alias, String classFqn, String chain) {}

    /** The dates of the table joined under {@code prefix}. */
    TemporalContext at(Optional<String> prefix) {
        return prefix.map(p -> joined.getOrDefault(p, tables)).orElse(tables);
    }

    /**
     * The dates of what is joined onto a row of {@code cs} for {@code reads}, the values taken off it by path, and
     * {@code hops}, its navigations: the path of each by its join's alias. {@code prefixes}: the prefix each join got,
     * where it is not its alias.
     */
    static JoinDates of(TemporalFrame temporal, ClassSource cs, @Nullable String chain, TemporalContext tables,
            Collection<List<String>> reads, Map<String, String> hops, Map<String, String> prefixes) {
        Map<String, TemporalContext> byAlias = tablesOf(temporal, cs, chain, tables, reads);
        Map<String, Hop> byPrefix = new LinkedHashMap<>();
        Pipelines.navSteps(cs.pipeline()).forEach((alias, step) -> {
            if (step.target() instanceof TypedGetAll to) {
                String hop = hops.getOrDefault(alias, alias);
                byPrefix.put(prefixes.getOrDefault(alias, alias + "_"),
                        new Hop(alias, to.classFqn(), under(chain, hop)));
                if (hops.containsKey(alias)) {
                    between(temporal, cs, chain, tables, hop, step).forEach((table, dates) ->
                            put(temporal, cs, table, dates, under(chain, hop), byAlias));
                }
            }
        });
        Map<String, TemporalContext> joined = new LinkedHashMap<>();
        byAlias.forEach((alias, dates) -> joined.put(prefixes.getOrDefault(alias, alias + "_"), dates));
        return new JoinDates(tables, joined, byPrefix, chain, chain == null ? temporal.settled() : Set.of());
    }

    /** The tables that {@code reads} are read through, by the join's alias, each with the dates of the object whose value
     * it holds. A path that others go on from is on the way to them, and reads nothing itself. */
    static Map<String, TemporalContext> tablesOf(TemporalFrame temporal, ClassSource cs, @Nullable String chain,
            TemporalContext tables, Collection<List<String>> reads) {
        Map<String, TemporalContext> out = new LinkedHashMap<>();
        Set<String> aliases = Pipelines.slotAliases(cs.pipeline());
        if (!aliases.isEmpty()) {
            Set<List<String>> onTheWay = new HashSet<>();
            for (List<String> read : reads) {
                for (int i = 1; i < read.size(); i++) {
                    onTheWay.add(read.subList(0, i));
                }
            }
            for (List<String> read : reads) {
                TypedSpec value = cs.bindings().get(SyntheticHeads.realHead(read.get(0)));
                if (value != null && !onTheWay.contains(read)) {
                    tablesOf(temporal, cs, value, under(chain, read.get(0)), read.subList(1, read.size()), tables,
                            aliases, out);
                }
            }
        }
        return out;
    }

    private static void tablesOf(TemporalFrame temporal, ClassSource cs, TypedSpec value, String chain,
            List<String> rest, TemporalContext tables, Set<String> aliases, Map<String, TemporalContext> out) {
        TypedNewInstance object = Substitution.embeddedPartialOf(value);
        if (object == null) {
            Set<String> read = new LinkedHashSet<>();
            CorrelatedSubselects.collectAliasReads(value, cs.rowVar(), aliases, read);
            for (String alias : Pipelines.closeOverConditions(cs.pipeline(), read)) {
                put(temporal, cs, alias, tables, chain, out);
            }
            return;
        }
        TemporalContext own = temporal.embeddedTables(chain, object.classFqn(), tables);
        TypedSpec next = rest.isEmpty() ? null : object.properties().get(SyntheticHeads.realHead(rest.get(0)));
        if (next != null) {
            tablesOf(temporal, cs, next, under(chain, rest.get(0)), rest.subList(1, rest.size()), own, aliases, out);
            return;
        }
        var otherwise = rest.isEmpty() ? null : Substitution.otherwiseOf(value);
        if (otherwise != null) {
            tablesOf(temporal, cs, otherwise.args().get(1), chain, rest, tables, aliases, out);
            return;
        }
        object.properties().forEach((property, of) ->
                tablesOf(temporal, cs, of, under(chain, property), List.of(), own, aliases, out));
    }

    /** Dates a table that {@code hop}, a navigation of {@code cs}'s row to a {@code classFqn}, goes through before its
     * target ({@code @A > @B}): at the date it states, else at that of the object it is a property of. */
    static UnaryOperator<TypedSpec> between(TemporalFrame temporal, ClassSource cs, @Nullable String chain,
            TemporalContext tables, String hop, String classFqn) {
        return table -> !temporal.isMilestoned(table) ? table : temporal.stampByOwnBlocks(table, temporal.onTheWay(
                under(chain, hop), classFqn, ownerOf(temporal, cs, chain, tables, hop)), under(chain, hop));
    }

    /** The dates of those tables that {@code step}, the join of {@code hop}, reads off the row, by their joins' aliases. */
    static Map<String, TemporalContext> between(TemporalFrame temporal, ClassSource cs, @Nullable String chain,
            TemporalContext tables, String hop, TypedNavigate step) {
        Map<String, TemporalContext> out = new LinkedHashMap<>();
        Map<String, TypedJoinSlot> joins = Pipelines.joinSlots(cs.pipeline());
        for (String alias : Pipelines.slotAliases(cs.pipeline())) {
            TypedJoinSlot join = joins.get(alias);
            if ((join == null || temporal.isMilestoned(join.target())) && step.predicate().body().stream().anyMatch(
                    b -> Pipelines.referencesAliasOn(b, step.predicate().parameters().get(0), Set.of(alias)))) {
                out.put(alias, temporal.onTheWay(under(chain, hop), ((TypedGetAll) step.target()).classFqn(),
                        ownerOf(temporal, cs, chain, tables, hop)));
            }
        }
        return out;
    }

    /** The dates of the object {@code hop} is a property of: the row's ({@code tables}), or one embedded in it. */
    private static TemporalContext ownerOf(TemporalFrame temporal, ClassSource cs, @Nullable String chain,
            TemporalContext tables, String hop) {
        TemporalContext owner = tables;
        Map<String, TypedSpec> values = cs.bindings();
        String[] path = hop.split("\\.");
        for (int i = 0; i + 1 < path.length; i++) {
            TypedNewInstance object = Substitution.embeddedPartialOf(values.get(SyntheticHeads.realHead(path[i])));
            if (object == null) {
                return owner;
            }
            owner = temporal.embeddedTables(under(chain, String.join(".", List.of(path).subList(0, i + 1))),
                    object.classFqn(), owner);
            values = object.properties();
        }
        return owner;
    }

    private static void put(TemporalFrame temporal, ClassSource cs, String alias, TemporalContext dates, String read,
            Map<String, TemporalContext> out) {
        TemporalContext before = out.putIfAbsent(alias, dates);
        if (before == null || before.equals(dates)) {
            return;
        }
        TypedJoinSlot join = Pipelines.joinSlots(cs.pipeline()).get(alias);
        if (join == null || List.of(MilestoningStrategy.PROCESSING, MilestoningStrategy.BUSINESS).stream()
                .anyMatch(dimension -> temporal.tableHasBlock(join.target(), dimension)
                        && !before.of(dimension).equals(dates.of(dimension)))) {
            throw new NotImplementedException("'" + String.join(".", Arrays.stream(read.split("\\."))
                    .map(SyntheticHeads::displayName).toList()) + "' reads a table joined at one milestoning date, which"
                    + " this query reads at another too: not supported yet");
        }
    }

    private static String under(@Nullable String chain, String property) {
        return chain == null ? property : chain + "." + property;
    }
}
