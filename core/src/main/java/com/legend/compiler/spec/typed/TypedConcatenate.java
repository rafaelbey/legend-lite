package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;

import java.util.ArrayList;
import java.util.List;

/**
 * A type-checked relation {@code concatenate} (SQL {@code UNION ALL}) &mdash;
 * {@code concatenate<T>(rel1, rel2):Relation<T>[1]}: both sides must carry the
 * <em>same</em> schema (the shared {@code T} enforces it in unification).
 *
 * @param left  the first relation
 * @param right the second relation
 * @param of    what is put together, and so in what order the rows come
 * @param info  the shared schema
 */
public record TypedConcatenate(TypedSpec left, TypedSpec right, Of of, ExprType info) implements TypedSpec {

    public enum Of {
        /** Two collections: the left's, then the right's, each in the order it has. */
        COLLECTIONS,
        /** Two relations: SQL's {@code UNION ALL}, in no order; a text joined over them reads the left's first. */
        RELATIONS,
        /** A mapping's sets, which nothing wrote in an order. */
        SETS
    }

    @Override
    public List<TypedSpec> children() {
        return List.of(left, right);
    }

    @Override
    public TypedSpec withChildren(java.util.List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, 2, "TypedConcatenate");
        return new TypedConcatenate(kids.get(0), kids.get(1), of, info);
    }
    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedConcatenate(left, right, of, info);
    }

    /**
     * The info of a concatenate of {@code left} and {@code right} at {@code m}: when both are relations, the
     * left's carrier and names, with each common column's type one that holds both sides' ({@link #united}) and its stamp
     * the union of both (a column beyond the common prefix keeps the left's, as the arity rule in {@code
     * ConcatenateChecker} says); otherwise the
     * left's type. Every builder of a relation concatenate takes it, the typer's and the resolver's rebuilds
     * alike: until 2026-10-14 each took one side's schema whole, stamps included, so a NULL-constant first
     * branch ({@code []->cast(@String)}, [0..0]) stamped the united column always-empty and an enclosing test
     * of it folded away (the tenth line's find, from both islands). A legacy TDS's concatenate is a legacy TDS
     * (the left's carrier, {@code TabularDataSet<schema>}, as legend-engine's {@code concatenate(TabularDataSet,
     * TabularDataSet):TabularDataSet}): until 2026-12-21 the union dropped the TDS, and a chained TDS concatenate
     * was read as two Relations (PR #407's third audit, its must-fix C).
     */
    public static ExprType unionInfo(TypedSpec left, TypedSpec right, Multiplicity m) {
        Type leftType = left.info().type();
        Type.RelationType ls = Type.relationSchema(leftType);
        Type.RelationType rs = Type.relationSchema(right.info().type());
        if (ls == null || rs == null) {
            return new ExprType(leftType, m);
        }
        int common = Math.min(ls.columns().size(), rs.columns().size());
        List<Type.Column> cols = new ArrayList<>();
        for (int i = 0; i < ls.columns().size(); i++) {
            Type.Column lc = ls.columns().get(i);
            cols.add(i < common
                    ? new Type.Column(lc.name(), united(lc.type(), rs.columns().get(i).type()),
                            Multiplicity.union(lc.multiplicity(), rs.columns().get(i).multiplicity()))
                    : lc);
        }
        if (!(leftType instanceof Type.GenericType g)) {
            // relationSchema reads the schema out of a carrier GenericType and nothing else
            throw new IllegalStateException("a relation type that is no carrier: " + leftType.typeName());
        }
        return new ExprType(new Type.GenericType(g.rawFqn(),
                List.of(new Type.RelationType(cols, ls.dynamicColumns())), g.multArguments()), m);
    }

    /** The type of a column that holds values of {@code left} and of {@code right}. Of two numbers it is the wider kind, in
     *  which a database puts both: a Number, a Float, a Decimal, an Integer. A decimal has the digits of each, or where the
     *  digits of one are not said, the left's. Of any other two it is the left's. */
    private static Type united(Type left, Type right) {
        if (left.equals(right) || !isNumber(left) || !isNumber(right)) {
            return left;
        }
        for (Type.Primitive wider : List.of(Type.Primitive.NUMBER, Type.Primitive.FLOAT)) {
            if (left == wider || right == wider) {
                return wider;
            }
        }
        if (left == Type.Primitive.DECIMAL || right == Type.Primitive.DECIMAL) {
            return left == Type.Primitive.INTEGER ? right : left;
        }
        int scale = Math.max(scale(left), scale(right));
        return new Type.PrecisionDecimal(Math.min(Type.PrecisionDecimal.MAX_PRECISION, Math.max(whole(left), whole(right))
                + scale), scale);
    }

    private static boolean isNumber(Type t) {
        return t instanceof Type.PrecisionDecimal || t instanceof Type.Primitive p && p.isNumeric();
    }

    private static int scale(Type t) {
        return t instanceof Type.PrecisionDecimal d ? d.scale() : 0;
    }

    /** How many digits stand before the point: of an Integer, those of sixty-four bits. */
    private static int whole(Type t) {
        return t instanceof Type.PrecisionDecimal d ? d.precision() - d.scale() : 19;
    }
}
