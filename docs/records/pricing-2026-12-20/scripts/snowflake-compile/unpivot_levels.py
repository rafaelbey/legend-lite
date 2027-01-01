"""Lite's Snowflake SQL with one UNPIVOT of a constant beside each level that has a column of N nodes or more, written
out, which the level above reads more than once. usage: unpivot_levels.py N out_dir in.sql...   (sqlglot)"""
import os, sys
import sqlglot
from sqlglot import exp

sys.setrecursionlimit(1000000)
LIMIT, OUT = int(sys.argv[1]), sys.argv[2]


class Levels:
    def __init__(self, tree):
        self.count, self.reads_of = 0, {}
        for t in tree.find_all(exp.Table):
            self.reads_of[t.name] = self.reads_of.get(t.name, 0) + 1

    def written_out(self, e, sizes):
        return sum(sizes.get((n.table, n.name), sizes.get(('', n.name), 1)) if isinstance(n, exp.Column) else 1
                   for n in e.walk())

    def keep(self, node, names):
        self.count += 1
        k, cols = self.count, ', '.join('"__s"."%s" AS "%s"' % (n, n) for n in names)
        node.set('this', sqlglot.parse_one(
            'SELECT %s FROM (SELECT %s, 1 AS "__d%d" FROM (%s) AS "__s") UNPIVOT ("__o%d" FOR "__c%d" IN ("__d%d"))' % (
                ', '.join('"%s"' % n for n in names), cols, k, node.this.sql(dialect='snowflake'), k, k, k),
            read='snowflake'))

    def visit(self, q, ctes):
        """The written-out size of each of the query's columns, its levels kept on the way up."""
        w = q.args.get('with_') or q.args.get('with')
        if w is not None:
            ctes = dict(ctes)
            for c in w.expressions:  # a CTE read twice is no longer written back
                sizes = self.visit(c.this, ctes)
                ctes[c.alias] = {k: 1 if self.reads_of.get(c.alias, 0) > 1 else v for k, v in sizes.items()}
        if isinstance(q, exp.Subquery):
            return self.visit(q.this, ctes)
        if isinstance(q, exp.SetOperation):
            a, b = self.visit(q.left, ctes), self.visit(q.right, ctes)
            return {k: x + y for (k, x), y in zip(a.items(), list(b.values()))}
        reads = {}
        for c in q.find_all(exp.Column):
            if c.find_ancestor(exp.Select) is q:
                reads[(c.table, c.name)] = reads.get((c.table, c.name), 0) + 1
        frm, src = q.args.get('from_') or q.args.get('from'), {}
        for node in ([frm.this] if frm is not None else []) + [j.this for j in (q.args.get('joins') or [])]:
            if isinstance(node, exp.Subquery):
                sizes = self.visit(node.this, ctes)
                if '*' not in sizes and any(reads.get((node.alias_or_name, c), 0) > 1 and v >= LIMIT
                                            for c, v in sizes.items()):
                    self.keep(node, list(sizes))
                    sizes = dict.fromkeys(sizes, 1)
            elif isinstance(node, exp.Table) and node.name in ctes:
                sizes = ctes[node.name]
            else:
                continue
            src.update({(node.alias_or_name, c): v for c, v in sizes.items()})
        return {p.alias_or_name: self.written_out(p.this if isinstance(p, exp.Alias) else p, src) for p in q.expressions}


os.makedirs(OUT, exist_ok=True)
for f in sys.argv[3:]:
    text = open(f).read()
    tree = sqlglot.parse_one(text, read='snowflake')
    levels = Levels(tree)
    levels.visit(tree, {})
    open(os.path.join(OUT, os.path.basename(f)), 'w').write(tree.sql(dialect='snowflake') if levels.count else text)
    print('%-32s %3d levels kept' % (os.path.basename(f), levels.count))
