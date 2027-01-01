// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedAccessPointRead;
import com.legend.compiler.spec.typed.TypedDeployedRead;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedSort;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.TypeInferenceException;
import com.legend.model.DataProductDefinition;
import com.legend.protocol.Protocol;
import com.legend.protocol.spec.DataProductAccessor;
import com.legend.protocol.spec.Variable;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlType;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code #P{product.accessPoint}#}, a data product's access point read as a relation
 * (docs/designs/2026-12-18-querying-data-products.md, item 1): the product found by its full name, the access point
 * by its id in any of its groups ({@link #find}); its function typed by the typer at each read, as a
 * function's body is typed on demand (AGENTS.md invariant 6; {@code Typer.readFunction}); and the read made of
 * it ({@link #read}): that function applied to the read's values, which phase G&frac12; inlines as it inlines any call
 * ({@link TypedAccessPointRead}), its type the function's relation type. What the function reads
 * ({@code #>{db.table}#} over the ingest's database) lowers as it does in any query.
 */
public final class AccessPointReads {

    /** What answers an access point that a planned statement reads: the planner's ({@code planner.DataProducts.served}). */
    @FunctionalInterface
    public interface Served {
        /** What stands in {@code read}'s place: a read of what is deployed for it; null: its function, inlined. One that
         *  the statement's runtime does not serve is refused by name. {@code dated}: its rows are those of a class with
         *  dates. */
        @com.legend.base.Nullable TypedSpec served(TypedAccessPointRead read, boolean dated);
    }

    /**
     * What a deployment makes for an access point, as a read of it needs it said: its names there, what its text asks and
     * shows, and the order its rows are asked for in again.
     *
     * @param asksItsReader {@link TypedDeployedRead#asksItsReader}
     * @param asKnownNow    whether its rows are those its datasets have as they are known now
     * @param taken         {@link TypedDeployedRead#taken}
     * @param order         the columns it shows that its function sorts by; none where it sorts by none of them
     * @param rows          its rows' type, with the columns its function's own type may leave unsaid; null where nothing is
     *                      planned over it
     */
    public record Deployed(String schema, String name, boolean asksItsReader, boolean asKnownNow, List<SqlType> taken,
            List<OutputCol> columns, List<TypedSort.TypedSortKey> order, @com.legend.base.Nullable ExprType rows) {
    }

    private AccessPointReads() {
    }

    /** {@code read} answered by what {@code deployment} makes for its access point. */
    public static TypedSpec asDeployed(TypedAccessPointRead read, String deployment, Deployed made) {
        ExprType rows = made.rows() != null ? made.rows() : read.info();
        TypedSpec its = new TypedDeployedRead(read.product() + "." + read.accessPoint(), deployment, made.schema(), made.name(),
                made.asksItsReader(), made.asKnownNow() ? TypedDeployedRead.Dates.LATEST : TypedDeployedRead.Dates.NONE,
                made.taken(), read.values(), made.columns(), rows);
        return made.order().isEmpty() ? its : new TypedSort(its, made.order(), rows);
    }

    /** {@code read} as one that what lies behind it is not asked of: nothing plans a statement over it. */
    public static TypedSpec elsewhere(TypedAccessPointRead read) {
        return new TypedDeployedRead(read.product() + "." + read.accessPoint(), "", "", "", false, TypedDeployedRead.Dates.ANY,
                read.values().stream().<SqlType>map(v -> SqlType.Scalar.VARCHAR).toList(), read.values(), List.of(),
                read.info());
    }

    /** The access point's name as a refusal says it: {@code product.accessPoint}. */
    static String name(DataProductAccessor read) {
        return read.product() + "." + read.accessPoint();
    }

    /** The access point {@code read} names, refused by name where {@link #lookup} names a problem. */
    static Protocol.PLakehouseAccessPoint find(ModelContext ctx, DataProductAccessor read) {
        Found found = lookup(ctx, read);
        Protocol.PLakehouseAccessPoint point = found.point();
        if (point == null) {
            throw new TypeInferenceException(java.util.Objects.requireNonNull(found.problem()));
        }
        return point;
    }

    /** What is said of {@code name}, {@code what} it is (an access point, a view), that reads itself by {@code path}. */
    public static String itself(String what, String name, List<String> path) {
        return "the " + what + " " + name + " reads itself (" + String.join(" -> ", path) + "): " + (what.startsWith("a")
                ? "an " : "a ") + what + "'s function cannot read its own " + what;
    }

    /** What {@link #lookup} found: the access point, or the problem that names why there is none. */
    public record Found(Protocol.@com.legend.base.Nullable PLakehouseAccessPoint point,
            @com.legend.base.Nullable String problem) {
    }

    /** The access point {@code read} names, looked up the one way a query's read and a deployment's scan
     *  ({@code planner.DataProducts}) both take: an unknown product, an unknown access point (naming the product's), an
     *  id two groups hold (naming both) and another number of values than its function takes (naming its parameters)
     *  each a problem named. */
    public static Found lookup(ModelContext ctx, DataProductAccessor read) {
        java.util.Optional<DataProductDefinition> product = ctx.findDataProduct(read.product());
        if (product.isEmpty()) {
            return new Found(null, "#P{" + name(read) + "}# reads the data product " + read.product()
                    + ", which the model does not declare");
        }
        Protocol.PLakehouseAccessPoint point = null;
        String group = null;
        List<String> ids = new ArrayList<>();
        for (Protocol.PAccessPointGroup g : product.get().dataProduct().accessPointGroups()) {
            for (Protocol.PLakehouseAccessPoint ap : g.accessPoints()) {
                ids.add(ap.id());
                if (!ap.id().equals(read.accessPoint())) {
                    continue;
                }
                if (point != null) {
                    return new Found(null, "the data product " + read.product() + " holds two access points '"
                            + read.accessPoint() + "', in its groups '" + group + "' and '" + g.id() + "': #P{"
                            + name(read) + "}# names no one access point");
                }
                point = ap;
                group = g.id();
            }
        }
        if (point == null) {
            return new Found(null, "the data product " + read.product() + " has no access point '"
                    + read.accessPoint() + "': its access points are " + ids);
        }
        List<String> parameters = point.func().parameters().stream().map(Variable::name).toList();
        if (parameters.size() != read.values().size()) {
            return new Found(null, "the access point " + name(read) + " takes " + counted(parameters.size())
                    + (parameters.isEmpty() ? "" : " (" + String.join(", ", parameters) + ")") + ", and it is read with "
                    + counted(read.values().size()) + ": write a value for each parameter, in brackets after its name");
        }
        return new Found(point, null);
    }

    private static String counted(int values) {
        return values == 0 ? "no values" : values == 1 ? "1 value" : values + " values";
    }

    /** The function of an access point or of a materialized view ({@code what}), {@code body} typed over
     *  {@code parameters}: one returning other than a relation is refused. */
    static TypedLambda function(List<String> names, List<Type.Param> parameters, TypedSpec body, String what) {
        if (!Type.isRelation(body.info().type())) {
            throw new TypeInferenceException("its function returns " + body.info().type().typeName()
                    + ", not a relation: " + (what.startsWith("a") ? "an " : "a ") + what + " is read as a relation");
        }
        return new TypedLambda(names, List.of(body), ExprType.one(new Type.FunctionType(parameters,
                new Type.Param(body.info().type(), body.info().multiplicity()))));
    }

    /** The names of what a deploy makes beside a product's access points: when each was refreshed, from what, and each time. */
    private static final List<String> OF_LITES_OWN = List.of("refreshed", "refreshed_from", "refreshes");

    /** The names of the access points beside {@code path}, its own among them. */
    private static java.util.stream.Stream<String> ids(ModelContext ctx, String path) {
        return ctx.findDataProduct(path.substring(0, path.lastIndexOf('.'))).orElseThrow().dataProduct().accessPointGroups().stream()
                .flatMap(g -> g.accessPoints().stream()).map(Protocol.PLakehouseAccessPoint::id);
    }

    /** How the name ends of the view that a deploy makes beside an access point, which says which state it is in: the access
     *  point's own name before it. */
    public static final String STATE = "_refreshed";

    /** Holds {@code read}, the access point {@code path}'s as typed, to what {@code deployment} can deploy: people read its
     *  columns by name, so each is known before its rows are, and no two are one name to a database, which reads a name in
     *  any case. One whose columns lite does not tell ({@link #tellsColumns}) is a deploy's to refuse. */
    public static void deployed(SpecCompiler specs, String path, String deployment, TypedSpec read) {
        String deploys = ", and the deployment " + deployment + " deploys it: ";
        String id = path.substring(path.lastIndexOf('.') + 1);
        if (OF_LITES_OWN.contains(id.toLowerCase(java.util.Locale.ROOT))) {
            throw new TypeInferenceException("the access point " + path + " has the name of a view that legend-lite makes beside a"
                    + " product's access points (" + String.join(", ", OF_LITES_OWN) + ")" + deploys + "give it another name");
        }
        String beside = id.toLowerCase(java.util.Locale.ROOT).endsWith(STATE) ? id.substring(0, id.length() - STATE.length()) : "";
        ids(specs.ctx(), path).filter(beside::equalsIgnoreCase).findFirst().ifPresent(other -> {
            throw new TypeInferenceException("the access point " + path + " has the name of the view that legend-lite makes beside "
                    + other + ", to say which state that is in" + deploys + "give it another name");
        });
        Type.RelationType rows = columns(specs, read);
        if (rows == null) {
            return;
        }
        if (!rows.dynamicColumns().isEmpty()) {
            throw new TypeInferenceException("the access point " + path + " has columns that only its rows can name" + deploys
                    + "write the values of its pivot, as in pivot(~A, ['x', 'y'], ...), so that its columns are fixed");
        }
        java.util.Map<String, String> seen = new java.util.HashMap<>();
        for (Type.Column c : rows.columns()) {
            String other = seen.putIfAbsent(c.name().toLowerCase(java.util.Locale.ROOT), c.name());
            if (other != null) {
                throw new TypeInferenceException("the access point " + path + " has two columns that are one name to a database, "
                        + other + " and " + c.name() + deploys + "give one of them another name");
            }
        }
    }

    /** Whether lite tells the columns of {@code read}, as {@link #deployed} is given it: not where it does more with the rows
     *  of a function that says of them only {@code Relation<Any>}. */
    public static boolean tellsColumns(SpecCompiler specs, TypedSpec read) {
        return columns(specs, read) != null;
    }

    /** The columns of {@code read}'s rows ({@link #rows}), or null where lite does not tell them. */
    private static Type.@com.legend.base.Nullable RelationType columns(SpecCompiler specs, TypedSpec read) {
        return Type.relationSchema(rows(specs, read).type());
    }

    /** The type of {@code read}'s rows: its own, or that of what a function it is alone gives, where its own says only {@code
     *  Relation<Any>}. */
    public static ExprType rows(SpecCompiler specs, TypedSpec read) {
        return Type.relationSchema(read.info().type()) != null ? read.info() : inlined(specs, List.of(read)).getLast().info();
    }

    /** {@code body} with each call in it inlined, and in the place of each access point it reads that one's function. */
    static List<TypedSpec> inlined(SpecCompiler specs, List<TypedSpec> body) {
        return new UserCallInliner(specs, null, (inner, dated) -> null).inlineBody(body);
    }

    /** The read of {@code point}: its {@code function} applied to {@code values}. */
    static TypedSpec read(DataProductAccessor read, Protocol.PLakehouseAccessPoint point, TypedLambda function,
            List<TypedSpec> values) {
        return new TypedAccessPointRead(read.product(), read.accessPoint(), point.targetEnvironment(), function,
                values, function.body().get(0).info());
    }
}
