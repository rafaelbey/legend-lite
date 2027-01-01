package com.legend.lowering;

import com.legend.base.Nullable;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import java.util.ArrayList;
import java.util.List;

/**
 * An AND or an OR read as a value, written so that no side is worked out once the sides before it have decided it.
 *
 * <p>Pure reads the sides in order and stops at the one that decides. A database does so only where the AND or the OR
 * is a test (a filter's, a join's, a CASE's WHEN); as a value (a column, an argument, under a NOT, a lambda's body) it
 * may work out every side, so a side that can raise raises for a row an earlier side had refused. SQL promises an
 * order in one place, a CASE's tests: such an AND or OR is written as one. Where no later side can raise it stays as
 * it is.
 *
 * <p>The CASE gives what the AND or the OR gives on every row, a side that is NULL included: only when a side is
 * worked out changes.
 */
final class SidesInOrder implements LetBinding.Walk {

    private static final SidesInOrder NO_KEYS = new SidesInOrder(List.of());

    /** The keys of the groups being read, as they came. */
    private final List<SqlExpr> keys;

    private SidesInOrder(List<SqlExpr> keys) {
        this.keys = keys;
    }

    static SqlQuery of(SqlQuery q) {
        return LetBinding.map(q, NO_KEYS);
    }

    @Override
    public LetBinding.Walk grouped(List<SqlExpr> keys) {
        return keys.isEmpty() ? NO_KEYS : new SidesInOrder(keys.stream().map(SidesInOrder::bare).toList());
    }

    /** {@code e}, a value: null where its children are walked as values. */
    @Override
    public @Nullable SqlExpr value(SqlExpr e) {
        return switch (e) {
            case SqlExpr.Call c when c.fn() == SqlFn.AND || c.fn() == SqlFn.OR -> {
                List<SqlExpr> sides = new ArrayList<>();
                sides(c.fn(), c, sides);
                yield inOrder(c, sides);
            }
            case SqlExpr.Case c -> {
                List<SqlExpr.Case.When> whens = c.whens().stream()
                        .map(w -> new SqlExpr.Case.When(test(w.condition()), asValue(w.then()))).toList();
                yield new SqlExpr.Case(whens, c.otherwise() == null ? null : asValue(c.otherwise()), c.reason());
            }
            default -> null;
        };
    }

    /** {@code e}, a test: its AND's and its OR's sides are tests too, and anything else in it is a value. A copy of a
     *  group key is the key, written as the key is: a database finds a key by how it is written. */
    @Override
    public SqlExpr test(SqlExpr e) {
        if (keys.contains(bare(e))) {
            return asValue(e);
        }
        if (e instanceof SqlExpr.Call c && (c.fn() == SqlFn.AND || c.fn() == SqlFn.OR)) {
            List<SqlExpr> sides = c.args().stream().map(this::test).toList();
            return sides.equals(c.args()) ? c : new SqlExpr.Call(c.fn(), sides);
        }
        return asValue(e);
    }

    private static SqlExpr bare(SqlExpr e) {
        SqlExpr in = e;
        while (in instanceof SqlExpr.Group g) {
            in = g.inner();
        }
        return in;
    }

    /** The sides of {@code e}, a chain of {@code fn} however its pairs are nested, each as a value, in the order
     *  written: a chain read pair by pair would write a guard twice at every pair, each time with every pair inside
     *  it. */
    private void sides(SqlFn fn, SqlExpr e, List<SqlExpr> to) {
        if (bare(e) instanceof SqlExpr.Call c && c.fn() == fn) {
            c.args().forEach(a -> sides(fn, a, to));
        } else {
            to.add(asValue(e));
        }
    }

    private SqlExpr asValue(SqlExpr e) {
        return LetBinding.mapExpr(e, this);
    }

    /** {@code c}, a chain of ANDs or of ORs whose sides are {@code sides}, with each run of sides before one that can
     *  raise as the test of a CASE around the rest; as it is written where no side after the first can raise. */
    private SqlExpr inOrder(SqlExpr.Call c, List<SqlExpr> sides) {
        SqlFn fn = c.fn();
        int last = sides.size() - 1;
        while (last > 0 && !LetBinding.canRaise(sides.get(last))) {
            last--;
        }
        if (last == 0) {
            List<SqlExpr> own = c.args().stream().map(this::asValue).toList();
            return own.equals(c.args()) ? c : new SqlExpr.Call(fn, own);
        }
        SqlExpr rest = join(fn, sides.subList(last, sides.size()));
        int i = last - 1;
        while (i >= 0) {
            int from = i;
            while (from > 0 && !LetBinding.canRaise(sides.get(from)) && !LetBinding.canRaise(sides.get(from - 1))) {
                from--;
            }
            SqlExpr guard = join(fn, sides.subList(from, i + 1));
            rest = neverNull(guard) ? decided(fn, guard, rest) : new SqlExpr.Case(List.of(new SqlExpr.Case.When(
                    fn == SqlFn.AND ? SqlExpr.Call.of(SqlFn.NOT, guard) : guard, new SqlExpr.BoolLit(fn == SqlFn.OR))),
                    join(fn, List.of(guard, rest)), SqlExpr.Reason.OPERATOR);
            i = from - 1;
        }
        return rest;
    }

    /** {@code guard}, which is never NULL, read once: the rest where it does not decide. */
    private static SqlExpr decided(SqlFn fn, SqlExpr guard, SqlExpr rest) {
        return fn == SqlFn.AND
                ? new SqlExpr.Case(List.of(new SqlExpr.Case.When(guard, rest)), new SqlExpr.BoolLit(false),
                        SqlExpr.Reason.OPERATOR)
                : new SqlExpr.Case(List.of(new SqlExpr.Case.When(guard, new SqlExpr.BoolLit(true))), rest,
                        SqlExpr.Reason.OPERATOR);
    }

    /** Whether {@code e} is TRUE or FALSE on every row by its own form: a test of a NULL, and an AND, an OR or a NOT
     *  of such tests. */
    private static boolean neverNull(SqlExpr e) {
        return switch (e) {
            case SqlExpr.Group g -> neverNull(g.inner());
            case SqlExpr.BoolLit b -> true;
            case SqlExpr.Call c when c.fn() == SqlFn.IS_NULL || c.fn() == SqlFn.IS_NOT_NULL -> true;
            case SqlExpr.Call c when c.fn() == SqlFn.AND || c.fn() == SqlFn.OR || c.fn() == SqlFn.NOT ->
                    c.args().stream().allMatch(SidesInOrder::neverNull);
            default -> false;
        };
    }

    private static SqlExpr join(SqlFn fn, List<SqlExpr> sides) {
        if (sides.size() == 1) {
            return sides.get(0);
        }
        List<SqlExpr> flat = new ArrayList<>();
        for (SqlExpr s : sides) {
            if (s instanceof SqlExpr.Call c && c.fn() == fn) {
                flat.addAll(c.args());
            } else {
                flat.add(s);
            }
        }
        return new SqlExpr.Call(fn, flat);
    }
}
