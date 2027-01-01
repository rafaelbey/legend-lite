// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.validation;

import static com.legend.validation.DataQualityQuery.code;
import static com.legend.validation.DataQualityQuery.columns;
import static com.legend.validation.DataQualityQuery.name;
import static com.legend.validation.DataQualityQuery.none;

import com.legend.base.Nullable;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.error.LakehouseFeature;
import com.legend.error.NotImplementedException;
import com.legend.protocol.Protocol;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.validation.DataQualityQuery.Asked;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A comparison of two relations as the query that answers it. The rows of both are counted by their keys and by a digest of
 * what is compared ({@link RowDigest}), and what the two sides hold a different number of times is a break: nothing is
 * joined, so a key may be missing, and a row that one side holds twice is seen. A row that is on one side only is shown
 * beside a row of its key that is on the other only, in the order of their digests, as a row that changed.
 */
final class ComparisonQuery {

    /** What a row is counted by beside its keys: its digest. */
    private static final String BY = "DQ_BY";
    private static final String NTH = "DQ_NTH";
    /** What the query names itself: no column that is compared may have one of these names. */
    private static final List<String> OWN = List.of(BY, NTH, "DQ_ON", "DQ_ALONE", "ROWS_SOURCE", "ROWS_TARGET");

    /** One of the two: its query, that one's columns, and the column of it that holds a row's digest already, if the rule
     *  names one. */
    private record Side(String suffix, String query, List<Type.Column> columns, @Nullable String digest) {

        String rows() {
            return "ROWS" + suffix;
        }

        boolean has(String column) {
            return columns.stream().anyMatch(c -> c.name().equals(column));
        }

        Type typeOf(String column) {
            return columns.stream().filter(c -> c.name().equals(column)).findFirst().orElseThrow().type();
        }
    }

    /** A column of the answer, {@code side}'s {@code name}: what its rows have in {@code of}, empty where it has none. */
    private record Told(String name, String of, Type type, Side side) {

        String column() {
            return name + side.suffix();
        }

        String value() {
            return DataQualityQuery.name(column()) + ": x|if($x." + side.rows() + " > 0, |$x." + DataQualityQuery.name(of) + ", |"
                    + none(type) + ")";
        }
    }

    private final Protocol.PDataQualityRelationComparison rule;
    private final Side source;
    private final Side target;

    private ComparisonQuery(Protocol.PDataQualityRelationComparison rule, SpecCompiler specs) {
        this.rule = rule;
        this.source = side("_SOURCE", rule.source(), rule.strategy().sourceHashColumn(), specs);
        this.target = side("_TARGET", rule.target(), rule.strategy().targetHashColumn(), specs);
    }

    static Asked of(Protocol.PDataQualityRelationComparison rule, long rows, SpecCompiler specs) {
        if (Boolean.TRUE.equals(rule.strategy().aggregatedHash())) {
            throw new NotImplementedException(LakehouseFeature.DATA_QUALITY, "the data quality rule '" + rule.qualifiedName()
                    + "' digests a group of rows as one (aggregatedHash), and lite runs none of those yet");
        }
        return new Asked("{|" + new ComparisonQuery(rule, specs).asked(rows) + "}", List.of(rule.name()), null, null);
    }

    private Side side(String suffix, LambdaFunction query, @Nullable String digest, SpecCompiler specs) {
        DataQualityQuery.refuseParameters(rule.qualifiedName(), query);
        return new Side(suffix, code(query.body().get(0)), DataQualityQuery.columnsOf(specs.typeQueryBody(query).getLast()
                .info()), digest == null || digest.strip().isEmpty() ? null : digest);
    }

    private String asked(long rows) {
        if (rows == 0) {
            return DataQualityQuery.counted(rule.name(), breaks(List.of(), List.of()));
        }
        List<Told> named = Stream.concat(both().map(s -> new Told(s.digest() == null ? "DIGEST" : s.digest(), BY, s.digest() == null
                ? Type.Primitive.STRING : s.typeOf(s.digest()), s)), rule.keys().stream().flatMap(k -> both().map(s -> new Told(k, k,
                        typeOf(k, s), s)))).toList();
        List<Told> values = both().flatMap(s -> shown(s).stream()).distinct().flatMap(c -> both().filter(s -> shown(s).contains(c))
                .map(s -> new Told(c, isDigested() ? c : c + s.suffix(), typeOf(c, s), s))).toList();
        List<String> answer = Stream.of(named.stream().map(Told::column), both().map(Side::rows), values.stream().map(Told::column),
                Stream.of(DataQualityQuery.RULE, DataQualityQuery.ID, DataQualityQuery.COUNT)).flatMap(n -> n).toList();
        once(answer);
        return DataQualityQuery.named(breaks(named, values), rule.name(), named.stream().map(t -> new Type.Column(t.column(), t
                .type(), Multiplicity.Bounded.ZERO_ONE)).toList(), rows) + "->select(" + columns(answer.stream()) + ")";
    }

    private void once(List<String> names) {
        Map<String, String> seen = new HashMap<>();
        for (String name : names) {
            String before = seen.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
            if (before != null) {
                throw DataQualityQuery.oneName(rule.qualifiedName(), before, name);
            }
        }
    }

    // ---- the breaks

    /** A row for each break: how many rows each side has of it, and what is told of it, {@code named} of its digest and its
     *  keys and {@code values} of what is compared. */
    private String breaks(List<Told> named, List<Told> values) {
        Set<String> once = new HashSet<>();
        List<Told> held = values.stream().filter(t -> once.add(t.of())).toList();
        String rows = half(source, held) + "->concatenate(" + half(target, held) + ")";
        boolean several = !isDigested() && !held.isEmpty();
        if (several) {
            // a digest that is not lite's may stand for several rows: of a side's, the first by its values is told, whole
            rows = nth(rows, List.of(BY, source.rows()), held.stream().map(Told::of).toList());
        }
        String apart = rows + "->groupBy(" + byKeyAnd(BY) + ", ~[" + totals(held.stream().map(t -> name(t.of()) + ": x|" + (several
                ? "if($x." + NTH + " == 1, |$x." + name(t.of()) + ", |" + none(t.type()) + ")" : "$x." + name(t.of()))))
                + "])->filter(row|$row.ROWS_SOURCE != $row.ROWS_TARGET)";
        List<Told> told = Stream.concat(named.stream(), values.stream()).toList();
        if (rule.keys().isEmpty()) {
            return apart + "->project(~[" + Stream.concat(both().map(s -> s.rows() + ": x|$x." + s.rows()), told.stream().map(
                    Told::value)).collect(Collectors.joining(", ")) + "])";
        }
        // of one key, the first row that is on the source's side only beside the first on the target's only, and so on
        String on = apart + "->extend(~DQ_ON: row|if($row.ROWS_SOURCE == 0, |2, |if($row.ROWS_TARGET == 0, |1, |0)))";
        return nth(on, List.of("DQ_ON"), List.of(BY)) + "->extend(~DQ_ALONE: row|min($row.DQ_ON, 1))->groupBy(" + byKeyAnd(
                "DQ_ALONE", NTH) + ", ~[" + totals(told.stream().map(Told::value)) + "])";
    }

    /** {@code of}'s rows by their keys and their digest, and with what is {@code held} of them: each one row of its own side,
     *  and none of the other. */
    private String half(Side of, List<Told> held) {
        List<String> read = Stream.concat(rule.keys().stream(), of.digest() == null ? compared().stream() : held.stream().filter(
                t -> t.side() == of).map(Told::name)).distinct().toList();
        once(Stream.of(read.stream(), OWN.stream(), isDigested() ? Stream.<String>of() : held.stream().map(Told::of)).flatMap(
                n -> n).toList());
        String rows = of.query() + "->project(~[" + Stream.concat(read.stream().map(c -> name(c) + ": x|" + valueOf(c, of)), of
                .digest() == null ? Stream.of() : Stream.of(BY + ": x|$x." + name(of.digest()))).collect(Collectors.joining(", "))
                + "])";
        if (of.digest() == null) {
            rows = RowDigest.with(rows, read.stream().map(c -> new Type.Column(c, typeOf(c, of), Multiplicity.Bounded.ZERO_ONE))
                    .toList(), Map.of(), BY);
        }
        Stream<String> apart = isDigested() ? Stream.of() : held.stream().map(t -> name(t.of()) + ": row|" + (t.side() == of
                ? "$row." + name(t.name()) : none(t.type())));
        return rows + "->extend(~[" + Stream.concat(both().map(s -> s.rows() + ": row|" + (s == of ? 1 : 0)), apart).collect(
                Collectors.joining(", ")) + "])->select(" + byKeyAnd(Stream.concat(Stream.of(BY, source.rows(), target.rows()),
                        held.stream().map(Told::of)).toArray(String[]::new)) + ")";
    }

    /** {@code rows}, each with its place among those of its keys and {@code group}, in the order of {@code by}. */
    private String nth(String rows, List<String> group, List<String> by) {
        return rows + "->extend(over(" + byKeyAnd(group.toArray(String[]::new)) + ", [" + by.stream().map(c -> "~" + name(c)
                + "->ascending()").collect(Collectors.joining(", ")) + "]), ~" + NTH + ": {p,w,r|$p->rowNumber($r)})";
    }

    /** Of a group: how many rows each side has, and of each of {@code values} the greatest, which is the only one. */
    private String totals(Stream<String> values) {
        return Stream.concat(both().map(s -> s.rows() + ": x|$x." + s.rows() + " : y|$y->sum()"), values.map(v -> v
                + " : y|$y->max()")).collect(Collectors.joining(", "));
    }

    private String byKeyAnd(String... more) {
        return columns(Stream.concat(rule.keys().stream(), Stream.of(more)));
    }

    // ---- what is compared, and what is shown

    private Stream<Side> both() {
        return Stream.of(source, target);
    }

    /** Whether both sides' digests are worked out here, so that the rows of one hold one value in each column. */
    private boolean isDigested() {
        return source.digest() == null && target.digest() == null;
    }

    /** What is compared where a digest is worked out: the columns the rule names, or every one of a side, which is missing on
     *  the other where that has none of its name. */
    private List<String> compared() {
        return !rule.columnsToCompare().isEmpty() ? rule.columnsToCompare() : both().filter(s -> s.digest() == null).flatMap(s ->
                s.columns().stream()).map(Type.Column::name).distinct().toList();
    }

    /** What a break shows of {@code side} beside its keys: what is compared, or, where a digest of the rule's own is, the
     *  columns that the rule names. */
    private List<String> shown(Side side) {
        return side.digest() != null && rule.columnsToCompare().isEmpty() ? List.of() : compared().stream().filter(c ->
                side.has(c) && !rule.keys().contains(c) && !c.equals(side.digest())).toList();
    }

    /** The value a row of {@code side} has in {@code column}: a number that the two sides may keep in two sizes, at the
     *  wider scale. */
    private String valueOf(String column, Side side) {
        if (!side.has(column)) {
            return none(typeOf(column, side));
        }
        Integer places = places(column);
        return "$x." + name(column) + (places == null ? "" : "->map(v|$v + 0." + "0".repeat(places) + "D)");
    }

    /** The type of {@code column} in {@code side}'s rows, the other's where it has none of its name. */
    private Type typeOf(String column, Side side) {
        return places(column) != null ? Type.Primitive.DECIMAL : (side.has(column) ? side : side == source ? target : source)
                .typeOf(column);
    }

    /** How many decimal places both sides' {@code column} is brought to, which leaves it no size of either's; null where they
     *  keep it alike, and where a digest of the rule's own stands for it. A decimal that states no places may have as many as
     *  lite carries. */
    private @Nullable Integer places(String column) {
        if (!source.has(column) || !target.has(column) || !isDigested() && !rule.keys().contains(column)) {
            return null;
        }
        Type here = source.typeOf(column);
        Type there = target.typeOf(column);
        Integer ofHere = placesOf(here);
        Integer ofThere = placesOf(there);
        return ofHere == null || ofThere == null || here.equals(there) && here != Type.Primitive.DECIMAL ? null
                : Integer.valueOf(Math.max(ofHere, ofThere));
    }

    private static @Nullable Integer placesOf(Type type) {
        return switch (type) {
            case Type.PrecisionDecimal d -> d.scale();
            case Type.Primitive p when p == Type.Primitive.INTEGER -> 0;
            case Type.Primitive p when p == Type.Primitive.DECIMAL -> Type.PrecisionDecimal.DEFAULT_DECIMAL.scale();
            default -> null;
        };
    }
}
