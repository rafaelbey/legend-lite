# lists.py: the lists sheet. No mapping under test: a list of a person (its orders, their parts) written every usual
# way, and read every usual way, over tables (T) and over JSON records through a one-to-one mapping (J). The oracle is
# Pure itself, run over the same people in memory. Writes lists.q, lists/<Row>.pure and lists.cells.json.
import json, os
from grid import DIRTY, PEOPLE, SRC, DB, LOW, records, seed, inst
HERE = os.path.dirname(os.path.abspath(__file__)) + '/'

# name, in plain words, the list of $s, its values' type, a value some list holds, whether its order is stated
EXPRS = [
 ('Step', "the values of a list's objects", '$s.orders.item', 's', "'pen'", False),
 ('StepNum', "the numbers of a list's objects", '$s.orders.qty', 'i', '30', False),
 ('Lacking', 'a value some objects lack', '$s.orders.note', 's', "'red'", False),
 ('Filtered', 'a filtered list', '$s.orders->filter(o|$o.qty > 1).item', 's', "'pen'", False),
 ('FilteredNone', 'a filter nothing passes', '$s.orders->filter(o|$o.qty > 100).item', 's', "'pen'", False),
 ('FilterLacks', 'a filter on a value some lack', '$s.orders->filter(o|$o.note->isEmpty()).item', 's', "'ink'", False),
 ('FilterHop', 'a filter through an object', "$s.orders->filter(o|$o.maker.name == 'Bic').item", 's', "'pen'", False),
 ('FilterHas', 'a filter on whether an object is there', '$s.orders->filter(o|$o.maker->isNotEmpty()).item', 's', "'cup'", False),
 ('FilterOwner', 'a filter that reads the owner', '$s.orders->filter(o|$o.qty > $s.id).item', 's', "'cup'", False),
 ('Mapped', 'a function of each item', "$s.orders->map(o|$o.item + '!')", 's', "'pen!'", False),
 ('MappedOwner', 'a function of each item and the owner', "$s.orders->map(o|$o.item + ':' + $s.first)", 's', "'pen:Ann'", False),
 ('MappedNum', 'arithmetic on each item', '$s.orders.qty->map(q|$q * 2)', 'i', '60', False),
 ('TwoSteps', 'through a list to an object', '$s.orders.maker.name', 's', "'Bic'", False),
 ('ListInList', 'a list inside a list', '$s.orders.parts.name', 's', "'lid'", False),
 ('InnerWithOuter', 'each inner item with its outer one', "$s.orders->map(o|$o.parts->map(p|$o.item + ':' + $p.name))", 's', "'cup:lid'", False),
 ('InnerSize', "a question of each item's own list", '$s.orders->map(o|$o.parts->size())', 'i', '2', False),
 ('InnerFilter', 'items kept by their own list', '$s.orders->filter(o|$o.parts->isNotEmpty()).item', 's', "'cup'", False),
 ('Sorted', 'a sorted list', '$s.orders->sortBy(o|$o.qty).item', 's', "'pen'", True),
 ('SortedFirst', 'the first of a sorted list', '$s.orders->sortBy(o|$o.qty)->first().item', 's', "'ink'", True),
 ('Cut', 'the top one of a sorted list', '$s.orders->sortBy(o|-$o.qty)->take(1).item', 's', "'pen'", True),
 ('Dropped', 'a sorted list without its first', '$s.orders->sortBy(o|$o.qty)->drop(1).item', 's', "'pen'", True),
 ('Distinct', 'a list without repeats', '$s.orders->map(o|$o.qty > 0)->distinct()', 'b', 'true', False),
 ('Again', 'the list read again for each item', '$s.orders->map(o|$s.orders->size())', 'i', '2', False),
 ('AgainItems', "the list's values read again for each item", '$s.orders->map(o|$s.orders.item)', 's', "'pen'", False),
 ('AgainNums', "the list's numbers read again for each item", '$s.orders->map(o|$s.orders.qty)', 'i', '30', False),
 ('AgainFiltered', 'the list read again and filtered, for each item', '$s.orders->map(o|$s.orders->filter(z|$z.qty > 1).item)', 's', "'pen'", False),
 ('AgainKept', 'items kept by a value of the whole list', '$s.orders->filter(o|$o.qty == $s.orders.qty->max()).item', 's', "'pen'", False),
 ('AgainAfterFilter', 'the list read again for each item a filter keeps', '$s.orders->filter(z|$z.qty > 1)->map(o|$s.orders.item)', 's', "'pen'", False),
 ('Under', 'a list under a condition', 'if($s.id > 2, |$s.orders.item, |[])', 's', "'cup'", False),
 ('TwoLists', 'two lists put together', '$s.orders.item->concatenate($s.orders.note)', 's', "'red'", False),
 ('WithOwner', "a list and a value of the owner's", '$s.orders.item->concatenate($s.first)', 's', "'Bob'", False),
 ('Written', 'a list written in the query', '[$s.first, $s.last]', 's', "'Ray'", False),
 ('One', 'an object that may not be there', '$s.firm.name', 's', "'Bolt'", False),
]

# the list as the query's own rows: name, in plain words, the query's start, the same over people in memory, the
# class its rows are of, whether the order is stated
STEPS = [
 ('RowsStep', 'the orders of every person', 'ask::S.all().orders', 'ask::people().orders', 'SO', False),
 ('RowsStepFilter', 'the orders, filtered', 'ask::S.all().orders->filter(o|$o.qty > 1)', 'ask::people().orders->filter(o|$o.qty > 1)', 'SO', False),
 ('RowsFilterStep', 'the orders of some people', 'ask::S.all()->filter(s|$s.id > 1).orders', 'ask::people()->filter(s|$s.id > 1).orders', 'SO', False),
 ('RowsMap', 'the orders, by a map', 'ask::S.all()->map(s|$s.orders)', 'ask::people()->map(s|$s.orders)', 'SO', False),
 ('RowsStepStep', 'the parts of the orders', 'ask::S.all().orders.parts', 'ask::people().orders.parts', 'SP', False),
 ('RowsStepOne', 'the makers of the orders', 'ask::S.all().orders.maker', 'ask::people().orders.maker', 'SM', False),
 ('RowsSortStep', 'the orders of people in a stated order', 'ask::S.all()->filter(s|$s.id > 2)->sortBy(s|-$s.id).orders',
  'ask::people()->filter(s|$s.id > 2)->sortBy(s|-$s.id).orders', 'SO', True),
 ('RowsCutStep', 'the orders of the first two people', 'ask::S.all()->sortBy(s|$s.id)->take(2).orders',
  'ask::people()->sortBy(s|$s.id)->take(2).orders', 'SO', False),
 ('RowsStepCut', 'the two smallest orders', 'ask::S.all().orders->sortBy(o|$o.qty)->take(2)',
  'ask::people().orders->sortBy(o|$o.qty)->take(2)', 'SO', True),
 ('RowsStepFirst', 'the largest order', 'ask::S.all().orders->sortBy(o|-$o.qty)->first()',
  'ask::people().orders->sortBy(o|-$o.qty)->first()', 'SO', True),
 ('RowsStepDrop', 'the orders but the smallest', 'ask::S.all().orders->sortBy(o|$o.qty)->drop(1)',
  'ask::people().orders->sortBy(o|$o.qty)->drop(1)', 'SO', True),
]
NAME = {'SO': 'item', 'SP': 'name', 'SM': 'name'}


def ways(e):
    """(way, lite's query, Pure's function body, kind of answer, ordered)."""
    name, _, L, t, lit, ordered = e
    k = "'[' + $s.id->toString() + ', ' + "
    out = [('col', "ask::S.all()->project([s|$s.id, s|%s], ['k', 'v'])" % L,
            'ask::people()->map(s|ask::col($s.id, %s))' % L, 'rows', False),
           ('size', "ask::S.all()->project([s|$s.id, s|%s->size()], ['k', 'n'])" % L,
            "ask::people()->map(s|%s%s->size()->toString() + ']')" % (k, L), 'rows', False)]
    if t == 's':
        out.append(('joined', "ask::S.all()->project([s|$s.id, s|%s->joinStrings(',')], ['k', 'v'])" % L,
                    "ask::people()->map(s|%s%s->joinStrings(',') + ']')" % (k, L), 'joined', ordered))
    if t == 'i':
        out.append(('sum', "ask::S.all()->project([s|$s.id, s|%s->sum()], ['k', 'v'])" % L,
                    "ask::people()->map(s|%s%s->sum()->toString() + ']')" % (k, L), 'rows', False))
    for way, cond in (('none', '%s->isEmpty()' % L), ('holds', '%s->exists(v|$v == %s)' % (L, lit)),
                      ('several', '%s->size() > 1' % L)):
        out.append((way, "ask::S.all()->filter(s|%s)->project([s|$s.id], ['k'])" % cond,
                    'ask::people()->filter(s|%s)->map(s|$s.id->toString())' % cond, 'keys', False))
    out.append(('twice', "ask::S.all()->project([s|$s.id, s|%s->size(), s|%s->isEmpty()], ['k', 'n', 'e'])" % (L, L),
                "ask::people()->map(s|%s%s->size()->toString() + ', ' + %s->isEmpty()->toString() + ']')" % (k, L, L),
                'rows', False))
    out.append(('grouped', "ask::S.all()->groupBy([s|%s->size()], [agg(s|$s.id, y|$y->count())], ['n', 'c'])" % L,
                "ask::people()->map(s|%s->size())->distinct()->map(n|'[' + $n->toString() + ', ' + "
                "ask::people()->filter(s|%s->size() == $n)->size()->toString() + ']')" % (L, L), 'rows', False))
    return out


def step_ways(st):
    name, _, q, p, cls, ordered = st
    n = NAME[cls]
    out = [('rows', "%s->project([o|$o.%s], ['v'])" % (q, n), '%s->map(o|$o.%s)' % (p, n), 'keys', ordered)]
    if cls == 'SO':
        out.append(('rowsList', "%s->project([o|$o.item, o|$o.parts.name], ['v', 'p'])" % q,
                    "%s->map(o|if($o.parts->isEmpty(), |'[' + $o.item + ', null]', |$o.parts->map(p|'[' + $o.item + ', ' + $p.name + ']')))" % p,
                    'rows', False))
        out.append(('rowsOne', "%s->project([o|$o.item, o|$o.maker.name], ['v', 'm'])" % q,
                    "%s->map(o|'[' + $o.item + ', ' + if($o.maker->isEmpty(), |'null', |$o.maker->toOne().name) + ']')" % p,
                    'rows', False))
        out.append(('rowsSize', "%s->project([o|$o.item, o|$o.parts->size()], ['v', 'n'])" % q,
                    "%s->map(o|'[' + $o.item + ', ' + $o.parts->size()->toString() + ']')" % p, 'rows', False))
    return out


RAW = SRC.replace('ask::S', 'ask::R')
ONE = ('*ask::S: Pure { ~src ask::R id: $src.id, first: $src.first, last: $src.last, firm: $src.firm, orders: $src.orders }\n'
       '  *ask::SF: Pure { ~src ask::RF name: $src.name, city: $src.city }\n'
       '  *ask::SO: Pure { ~src ask::RO id: $src.id, item: $src.item, qty: $src.qty, note: $src.note, maker: $src.maker, parts: $src.parts }\n'
       '  *ask::SM: Pure { ~src ask::RM name: $src.name }\n'
       '  *ask::SP: Pure { ~src ask::RP name: $src.name }')
CONN = 'RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }'


def lite(cells, people=PEOPLE, to='lists.q'):
    out = ['The lists sheet: a list of a person written every usual way and read every usual way, over tables (T) and '
           'over records through a one-to-one mapping (J).']
    out += seed('T', people)
    out += ['@@model T', '###Pure', SRC, '###Mapping', 'Mapping ask::M\n(\n%s)' % LOW, '###Relational', DB, '###Connection', CONN,
            '###Runtime', 'Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ] ]; }']
    out += ['@@model J', '###Pure', SRC + RAW, '###Mapping', 'Mapping ask::M\n(\n  %s\n)' % ONE, '###Relational', 'Database ask::DB ()',
            '###Connection', CONN, '###Runtime',
            "Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: [ json: #{ JsonModelConnection "
            "{ class: ask::R; url: 'data:application/json,%s'; } }# ] ]; }" % records(people)]
    for m in 'TJ':
        for c in cells:
            out += ['@@q %s %s%s ask::RT' % (m, c['row'], c['way']), c['lite']]
    open(HERE + to, 'w').write('\n'.join(out) + '\n')


HEAD = ('###Pure\nimport ask::*;\n' + SRC + '\n'
        "function ask::col(k: Integer[1], v: Any[*]): String[*] { if($v->isEmpty(), |'[' + $k->toString() + ', null]', "
        "|$v->map(x|'[' + $k->toString() + ', ' + $x->toString() + ']')) }\n")


def pure(cells):
    os.makedirs(HERE + 'lists', exist_ok=True)
    for f in os.listdir(HERE + 'lists'):
        os.remove(HERE + 'lists/' + f)
    people = ',\n  '.join(inst('S', p, dict(firm='SF', orders='SO', maker='SM', parts='SP')) for p in PEOPLE)
    head = HEAD + 'function ask::people(): ask::S[*] { [\n  %s ] }\n' % people
    rows = {}
    for c in cells:
        rows.setdefault(c['row'], []).append(c)
    for row, cs in rows.items():
        body = head + ''.join('function ask::q_%s_%s(): String[*] { %s }\n' % (row, c['way'], c['pure']) for c in cs)
        open(HERE + 'lists/' + row + '.pure', 'w').write(body)


if __name__ == '__main__':
    cells = []
    for e in EXPRS:
        for way, q, p, kind, ordered in ways(e):
            cells.append(dict(row=e[0], what=e[1], text=e[2], way=way, lite=q, pure=p, kind=kind, ordered=ordered))
    for st in STEPS:
        for way, q, p, kind, ordered in step_ways(st):
            cells.append(dict(row=st[0], what=st[1], text=st[2], way=way, lite=q, pure=p, kind=kind, ordered=ordered))
    lite(cells); lite(cells, DIRTY, 'lists.dirty.q'); pure(cells)
    json.dump(cells, open(HERE + 'lists.cells.json', 'w'), indent=1)
    print(len(EXPRS) + len(STEPS), 'rows,', len(cells), "cells,", 2 * len(cells), "questions of lite's")
